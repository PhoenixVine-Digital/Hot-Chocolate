#!/usr/bin/env python3
"""hc_dev: the edit-and-see loop for a Hot Chocolate game.

    python HotChocolate/tools/hc_dev.py HarmonicFoundry            run the game, rebuild and restart it when a source file changes
    python HotChocolate/tools/hc_dev.py Marshmallow --env MARSHMALLOW_STARTER=1
    python HotChocolate/tools/hc_dev.py HarmonicFoundry --stdlib   also watch the engine's own stdlib (HotChocolate/stdlib) and rebuild it
    python HotChocolate/tools/hc_dev.py HarmonicFoundry --swap     swap changed function bodies into the running game instead of restarting (see below)
    python HotChocolate/tools/hc_dev.py HarmonicFoundry --hot      reload the code AND keep the game's state, no restart (see below)

What it does
  * watches `<project>/src/main/hc/**/*.hotc` (and, with --stdlib, `HotChocolate/stdlib/*.hotc`) for changes; waits for the editor to finish writing;
  * runs the project's Gradle build (`installDist`) and runs the game from a copy of what it installed. A build that fails prints its errors and leaves the game running as it was; a good one restarts the game;
  * the game is asked to quit the ordinary way (so it saves, like Foundry does when the player quits) through the file named by ENGINE_DEV_SIGNAL, and is killed only
    if it has not quit after 8 seconds;
  * the game runs with ENGINE_WATCH=1, so models, pictures and sounds that change on disk are read again without any restart;
  * type a line here and press Enter to send it to the game's console (`give stone 20`, `fx bloom 0.4`...); `r` restarts, `q` quits both.

--swap: the game is started with HotChocolate's hot reload agent (hotreload/HcHotReloadAgent.hotc, built into a jar on first use), which swaps the code of
changed functions into the running program when a rebuild finishes. It only changes the bodies of functions that are called again afterwards (a function called
every frame, a click handler): the frame loop inside `main` itself keeps running its old code until the program is restarted, and a change to the shape of
a struct or the signature of a function cannot be swapped at all. When the agent says it could not swap, this script restarts the game.

--hot: the game keeps running and keeps its state. The game's source is compiled twice, once as the program that is started (its engine, window and standard
library classes, kept for the whole run, in build/hot_shared) and once as a program called `game` in build/hot whose types and functions are loaded afresh by a
new class loader after each save, with the old state copied into the new classes field by field (HotChocolate's `hotstate`, see stdlib/README.md). The project
provides `game_init(eng) -> State`, `game_tick(s, eng)` and `game_exit(s, eng)` (see tools/hot_host.hotc, the program that is started), and may have a `hot.cfg`
next to `build.gradle.kts`: `title <text>`, `size <w> <h>`, `setup <fn>` (called before game_init), `keep_static <NAME>` (a global that carries across; repeatable).
What can change while it runs: any function, and the shape of the game's own structs and enums (a field added, removed or retyped; new enum variants at the END;
`@hot_reload struct S { f: T = default }` gives a new field its value). What needs a restart (the game says so, then type `r`): a change that makes the game use a
method of the standard library's generic containers (`Vec<Long>`...) the first build never used, anything in the engine or the standard library, and the types
held in a `static`, which are shared with the started program (they and their field types must be `pub`).
"""
import os
import re
import shutil
import subprocess
import sys
import tempfile
import threading
import time

HERE = os.path.dirname(os.path.abspath(__file__))
HC = os.path.normpath(os.path.join(HERE, '..'))
ROOT = os.path.normpath(os.path.join(HC, '..'))
GRADLEW = 'gradlew.bat' if os.name == 'nt' else './gradlew'


def gradle(project, *args, env=None):
    """runs Gradle and returns (returncode, output). The output goes to a file and stdin is closed: Gradle can start a background daemon that keeps a pipe open, and
    reading a pipe would then never end, and a client that reads a terminal's input can stall"""
    cmd = [os.path.join(project, GRADLEW)] + list(args)
    with tempfile.TemporaryFile(mode='w+') as out:
        r = subprocess.run(cmd, cwd=project, env=env, stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.STDOUT, text=True, shell=(os.name == 'nt'))
        out.seek(0)
        return r.returncode, out.read()


def snapshot(dirs):
    """{path: mtime} of every .hotc file under the directories"""
    seen = {}
    for d in dirs:
        for base, _, files in os.walk(d):
            for f in files:
                if f.endswith('.hotc'):
                    p = os.path.join(base, f)
                    try:
                        seen[p] = os.stat(p).st_mtime_ns
                    except OSError:
                        pass
    return seen


def say(text):
    print('[hc_dev %s] %s' % (time.strftime('%H:%M:%S'), text), flush=True)


class Game:
    def __init__(self, project, extra_env, swap_jar):
        self.project = project
        self.extra_env = extra_env
        self.swap_jar = swap_jar
        self.proc = None
        self.signal = os.path.join(tempfile.gettempdir(), 'hc_dev_signal_%d.txt' % os.getpid())
        self.needs_restart = False
        self.run_dir = None

    def start(self):
        self.cleanup()
        env = dict(os.environ)
        env.update({'ENGINE_WATCH': '1', 'ENGINE_DEV_SIGNAL': self.signal})
        env.update(self.extra_env)
        # the game runs from a copy of the installed program (build/install/<name>), so a rebuild can replace the original while it runs (Gradle's own `run` would
        # hold the project locked, and a jar in use cannot be replaced on Windows)
        install_root = os.path.join(self.project, 'build', 'install')
        name = os.listdir(install_root)[0]
        self.run_dir = tempfile.mkdtemp(prefix='hc_dev_run_')
        shutil.copytree(os.path.join(install_root, name), os.path.join(self.run_dir, name))
        script = os.path.join(self.run_dir, name, 'bin', name + ('.bat' if os.name == 'nt' else ''))
        if self.swap_jar:
            classes = os.path.join(self.project, 'build', 'hc-classes')
            env['JAVA_OPTS'] = '-javaagent:%s=%s' % (self.swap_jar, classes)
        self.needs_restart = False
        self.proc = subprocess.Popen([script], cwd=self.project, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, shell=(os.name == 'nt'))
        threading.Thread(target=self.pump, args=(self.proc,), daemon=True).start()
        say('game started')

    def start_hot(self):
        self.needs_restart = False
        self.proc = self.hot.start(self.hot_env, self.signal)
        threading.Thread(target=self.pump, args=(self.proc,), daemon=True).start()
        say('game started')

    def pump(self, proc):
        for line in proc.stdout:
            line = line.rstrip()
            if line.startswith('warning:'):
                continue
            print('  | ' + line, flush=True)
            if "restart needed" in line:
                self.needs_restart = True

    def alive(self):
        return self.proc is not None and self.proc.poll() is None

    def send(self, line):
        """a line for the game's console (or `quit`), through the signal file"""
        with open(self.signal, 'a') as f:
            f.write(line + '\n')

    def stop(self):
        if not self.alive():
            return
        self.send('quit')
        for _ in range(80):
            if not self.alive():
                return
            time.sleep(0.1)
        say('the game did not quit by itself: stopping it')
        if os.name == 'nt':
            subprocess.run(['taskkill', '/F', '/T', '/PID', str(self.proc.pid)], capture_output=True)
        else:
            self.proc.kill()
        self.proc.wait()

    def cleanup(self):
        if self.run_dir:
            shutil.rmtree(self.run_dir, ignore_errors=True)
            self.run_dir = None


def build_swap_agent():
    """the hot reload agent as a jar (built once, next to the script)"""
    jar = os.path.join(HERE, 'hc-hotreload-agent.jar')
    src = os.path.join(HC, 'hotreload', 'HcHotReloadAgent.hotc')
    if os.path.exists(jar) and os.stat(jar).st_mtime >= os.stat(src).st_mtime:
        return jar
    say('building the hot reload agent...')
    work = tempfile.mkdtemp(prefix='hc_agent_')
    lib = os.path.join(HC, 'build', 'install', 'hotchocolate', 'lib')
    cp = os.pathsep.join([os.path.join(lib, '*')])
    r = subprocess.run(['java', '-cp', cp, 'SelfhostCLI', src], cwd=work, capture_output=True, text=True)
    classes = [f for f in os.listdir(work) if f.endswith('.class')]
    if not classes:
        say('could not build the agent:\n' + r.stdout[-800:] + r.stderr[-800:])
        return None
    with open(os.path.join(work, 'MANIFEST.MF'), 'w') as f:
        f.write('Manifest-Version: 1.0\nPremain-Class: HcHotReloadAgent\nCan-Redefine-Classes: true\n')
    r = subprocess.run(['jar', '--create', '--file', jar, '--manifest', 'MANIFEST.MF'] + classes, cwd=work, capture_output=True, text=True)
    if r.returncode != 0:
        say('could not make the agent jar: ' + r.stderr[-400:])
        return None
    return jar


# ---- --hot ----

def hot_config(project):
    """settings from <project>/hot.cfg as environment variables for the host"""
    env = {}
    keep, setup = [], []
    path = os.path.join(project, 'hot.cfg')
    if os.path.exists(path):
        with open(path, encoding='utf-8') as f:
            for line in f:
                line = line.strip()
                if not line or line.startswith('#'):
                    continue
                word, _, rest = line.partition(' ')
                rest = rest.strip()
                if word == 'title':
                    env['HOT_TITLE'] = rest
                elif word == 'size':
                    w, _, h = rest.partition(' ')
                    env['HOT_WIDTH'], env['HOT_HEIGHT'] = w.strip(), h.strip()
                elif word == 'setup':
                    setup.append(rest)
                elif word == 'keep_static':
                    keep.append(rest)
    if keep:
        env['HOT_KEEP'] = ','.join(keep)
    if setup:
        env['HOT_SETUP'] = ','.join(setup)
    return env


class HotBuild:
    def __init__(self, project):
        self.project = project
        self.src = os.path.join(project, 'src', 'main', 'hc')
        self.build = os.path.join(project, 'build')
        self.install = os.path.join(project, 'build', 'install')

    def libs(self, for_run=False):
        name = os.listdir(self.install)[0]
        out = []
        bases = [os.path.join(self.install, name, 'lib')]
        if not for_run:
            bases.insert(0, os.path.join(HC, 'build', 'install', 'hotchocolate', 'lib'))
        for base in bases:
            if os.path.isdir(base):
                for f in sorted(os.listdir(base)):
                    if f.endswith('.jar') and not (for_run and f == name + '.jar'):
                        out.append(os.path.join(base, f))
        return out

    def compile_hc(self, source, cwd):
        """compiles a .hotc file or folder with the self-hosted compiler into cwd (it writes every class it makes there); (ok, output)"""
        os.makedirs(cwd, exist_ok=True)
        r = subprocess.run(['java', '-cp', os.pathsep.join(self.libs()), 'SelfhostCLI', source], cwd=cwd, capture_output=True, text=True)
        return r.returncode == 0 and 'wrote ' in r.stdout and not r.stderr.strip().startswith('Exception'), (r.stdout + r.stderr)

    def sources_text(self):
        text = ''
        for f in sorted(os.listdir(self.src)):
            if f.endswith('.hotc'):
                with open(os.path.join(self.src, f), encoding='utf-8') as h:
                    text += h.read() + '\n'
        return text

    def split_shared(self):
        """build/hot_all (the whole program) minus the game's own types is the part the started program keeps: build/hot_shared. A type held in a global is needed
        by the program's own class, so it stays shared (with the types in its fields); it has to be `pub` for the reloaded code to reach it."""
        text = self.sources_text()
        types = set(re.findall(r'^(?:pub\s+)?(?:struct|enum)\s+(\w+)', text, re.M))
        bodies = {}
        for m in re.finditer(r'^(?:pub\s+)?(?:struct|enum)\s+(\w+)[^{]*\{(.*?)^\}', text, re.M | re.S):
            bodies[m.group(1)] = set(re.findall(r'\w+', m.group(2))) & types
        keep = set()
        for m in re.finditer(r'^(?:pub\s+)?static\s+\w+\s*:\s*([^=]+)=', text, re.M):
            keep |= set(re.findall(r'\w+', m.group(1))) & types
        todo = list(keep)
        while todo:
            t = todo.pop()
            for u in bodies.get(t, ()):
                if u not in keep:
                    keep.add(u)
                    todo.append(u)
        reload_types = types - keep
        shared = os.path.join(self.build, 'hot_shared')
        shutil.rmtree(shared, ignore_errors=True)
        os.makedirs(shared)
        for f in os.listdir(os.path.join(self.build, 'hot_all')):
            if f.endswith('.class') and not any(t in reload_types for t in f[:-6].split('$')):
                shutil.copy(os.path.join(self.build, 'hot_all', f), shared)
        return len(reload_types), sorted(keep)

    def sync_game_sources(self):
        """the reloaded program is the same sources under the name `game` (its class of functions is named after its folder)"""
        dest = os.path.join(self.build, 'hot_src', 'game')
        shutil.rmtree(dest, ignore_errors=True)
        os.makedirs(dest)
        for f in os.listdir(self.src):
            if f.endswith('.hotc'):
                shutil.copy(os.path.join(self.src, f), dest)
        return dest

    def rebuild_game(self):
        """compiles into a folder of its own and only replaces build/hot when that worked: the compiler writes a class as soon as it has made it, so a program with a mistake
        that is only found late (a struct literal missing a field) would leave a half-written build/hot for the running game to load"""
        stage = os.path.join(self.build, 'hot_next')
        shutil.rmtree(stage, ignore_errors=True)
        ok, out = self.compile_hc(self.sync_game_sources(), stage)
        if not ok:
            shutil.rmtree(stage, ignore_errors=True)
            return False, out
        live = os.path.join(self.build, 'hot')
        os.makedirs(live, exist_ok=True)
        for f in os.listdir(live):
            if f.endswith('.class'):
                os.remove(os.path.join(live, f))
        for f in os.listdir(stage):
            shutil.copy(os.path.join(stage, f), live)
        shutil.rmtree(stage, ignore_errors=True)
        return True, out

    def first_build(self):
        """everything the started program needs; False (after printing why) if it did not build"""
        for d in ('hot_all', 'hot', 'hot_host'):
            shutil.rmtree(os.path.join(self.build, d), ignore_errors=True)
        say('building the program that is started ...')
        ok, out = self.compile_hc(self.src, os.path.join(self.build, 'hot_all'))
        if not ok:
            print(out)
            return False
        n, keep = self.split_shared()
        say("%d of the game's types reload; shared with the started program because a global holds them: %s" % (n, ', '.join(keep) or 'none'))
        ok, out = self.compile_hc(os.path.join(HERE, 'hot_host.hotc'), os.path.join(self.build, 'hot_host'))
        if not ok:
            print(out)
            return False
        say('building the reloadable game ...')
        ok, out = self.rebuild_game()
        if not ok:
            print(out)
            return False
        return True

    def start(self, env, signal):
        cp = os.pathsep.join([os.path.join(self.build, 'hot_shared'), os.path.join(self.build, 'hot_host')] + self.libs(for_run=True))
        env = dict(env)
        env['ENGINE_DEV_SIGNAL'] = signal
        proc = subprocess.Popen(['java', '-cp', cp, 'hot_host'], cwd=self.project, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        return proc


def hot_main(project, extra_env, dirs):
    if not os.path.isdir(os.path.join(project, 'src', 'main', 'hc')):
        say('%s has no src/main/hc' % project)
        return 1
    say('building %s...' % os.path.basename(project))
    code, text = gradle(project, 'installDist', '-q')
    if code != 0:
        say('the first build failed:\n' + text[-3000:])
        return 1
    hb = HotBuild(project)
    if not hb.first_build():
        return 1
    env = dict(os.environ)
    env['ENGINE_WATCH'] = '1'
    env.update(hot_config(project))
    env.update(extra_env)
    game = Game(project, {}, None)
    game.hot = hb
    game.hot_env = env
    game.start_hot()
    commands = []

    def reader():
        for line in sys.stdin:
            commands.append(line.strip())
    threading.Thread(target=reader, daemon=True).start()
    say('save a file in src/main/hc to change the game while it runs; `r` restarts it (a full rebuild), `q` quits')
    seen = snapshot(dirs)
    changed_at = None
    try:
        while True:
            time.sleep(0.25)
            while commands:
                c = commands.pop(0)
                if c == 'q':
                    raise KeyboardInterrupt
                if c == 'r':
                    game.stop()
                    if hb.first_build():
                        game.start_hot()
                elif c:
                    game.send(c)
            now = snapshot(dirs)
            if now != seen:
                seen = now
                changed_at = time.time()
                continue
            if changed_at is not None and time.time() - changed_at > 0.5:
                changed_at = None
                say('change seen, building ...')
                ok, out = hb.rebuild_game()
                if ok:
                    say('built; the game picks it up in a moment')
                else:
                    print('\n'.join(l for l in out.splitlines() if not l.startswith('\tat ') and l.strip()))
                    say('the build failed; the game keeps running the last good code')
            if not game.alive() and changed_at is None:
                say('the game has ended (exit code %s); type r to run it again, or q to quit' % game.proc.returncode)
                while not game.alive() and not commands:
                    time.sleep(0.3)
    except KeyboardInterrupt:
        pass
    say('stopping')
    game.stop()
    game.cleanup()
    return 0


def main():
    args = sys.argv[1:]
    if not args or args[0].startswith('-'):
        print(__doc__)
        return 1
    project = os.path.abspath(args[0]) if os.path.isdir(args[0]) else os.path.join(ROOT, args[0])
    extra_env = {}
    watch_stdlib = '--stdlib' in args
    swap = '--swap' in args
    i = 1
    while i < len(args):
        if args[i] == '--env' and i + 1 < len(args):
            k, _, v = args[i + 1].partition('=')
            extra_env[k] = v
            i += 1
        i += 1
    if not os.path.isdir(os.path.join(project, 'src', 'main', 'hc')):
        say('%s has no src/main/hc' % project)
        return 1
    dirs = [os.path.join(project, 'src', 'main', 'hc')]
    if watch_stdlib:
        dirs.append(os.path.join(HC, 'stdlib'))
    if '--hot' in args:
        if watch_stdlib or swap:
            say('--hot cannot be combined with --stdlib or --swap (a change to the standard library needs a restart)')
            return 1
        return hot_main(project, extra_env, dirs)
    jar = build_swap_agent() if swap else None
    if swap and not jar:
        return 1

    say('building %s...' % os.path.basename(project))
    t0 = time.time()
    code, text = gradle(project, 'installDist', '-q')
    if code != 0:
        say('the first build failed:\n' + text[-3000:])
        return 1
    say('built in %.1f s' % (time.time() - t0))
    game = Game(project, extra_env, jar)
    game.start()

    commands = []

    def reader():
        for line in sys.stdin:
            commands.append(line.strip())
    threading.Thread(target=reader, daemon=True).start()

    seen = snapshot(dirs)
    changed_at = None
    try:
        while True:
            time.sleep(0.25)
            while commands:
                c = commands.pop(0)
                if c == 'q':
                    raise KeyboardInterrupt
                if c == 'r':
                    game.stop()
                    game.start()
                elif c:
                    game.send(c)
            now = snapshot(dirs)
            if now != seen:
                seen = now
                changed_at = time.time()
                continue
            if changed_at is not None and time.time() - changed_at > 0.5:
                changed_at = None
                say('changed: rebuilding...')
                t0 = time.time()
                if watch_stdlib:
                    code, text = gradle(HC, 'installDist', '-q')
                    if code != 0:
                        say('the engine did not build:\n' + text[-3000:])
                        continue
                code, text = gradle(project, 'installDist', '-q')
                if code != 0:
                    errors = [l for l in text.splitlines() if l.strip() and not l.startswith('warning:')]
                    say('build FAILED (the game keeps running):\n' + '\n'.join(errors[:25]))
                    continue
                say('built in %.1f s' % (time.time() - t0))
                if swap and game.alive() and not game.needs_restart:
                    time.sleep(1.0)
                    if not game.needs_restart:
                        say('swapped into the running game (if it could be)')
                        continue
                game.stop()
                game.start()
            elif swap and game.needs_restart:
                say('a change could not be swapped in: restarting')
                game.stop()
                game.start()
            if not game.alive() and changed_at is None:
                say('the game has ended; press Enter after typing r to run it again, or q to quit')
                while not game.alive() and not commands:
                    time.sleep(0.3)
    except KeyboardInterrupt:
        pass
    say('stopping')
    game.stop()
    game.cleanup()
    return 0


if __name__ == '__main__':
    sys.exit(main())
