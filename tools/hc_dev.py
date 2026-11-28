#!/usr/bin/env python3
"""hc_dev: the edit-and-see loop for a Hot Chocolate game.

    python HotChocolate/tools/hc_dev.py HarmonicFoundry            run the game, rebuild and restart it when a source file changes
    python HotChocolate/tools/hc_dev.py Marshmallow --env MARSHMALLOW_STARTER=1
    python HotChocolate/tools/hc_dev.py HarmonicFoundry --stdlib   also watch the engine's own stdlib (HotChocolate/stdlib) and rebuild it
    python HotChocolate/tools/hc_dev.py HarmonicFoundry --swap     swap changed function bodies into the running game instead of restarting (see below)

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
"""
import os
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
