#!/usr/bin/env python3
"""check_examples: compile and run every program in examples/ and compare what happens with what is recorded.

    ./gradlew installDist                          build the compiler first
    python tools/check_examples.py                 check everything
    python tools/check_examples.py value_ ecs_     only the examples whose name contains one of these
    python tools/check_examples.py --update NAME   record what happens now as the expected result (read the diff before committing)

Recorded results are in examples/expected/<name>.txt: whether it compiled, what the compiler said, and for a program that ran, its exit code and output.
An example that must not compile is recorded the same way, so a changed or vanished error message is a failure too.

examples/expected/rules.json says what differs from "compile one file, run it, compare everything":
    "entries"  programs that are folders, or one source built more than once: {"name", "path", "flags", "command", "after"}
               "command": ["run"] goes through `hc run`; "after" is what follows the path (`--` and the program's arguments)
               "command": ["build"] goes through `hc build`, with the output folder in "after", and runs what is in that folder alone
    "rules"    by name: {"why", "flags", "compile_only", "ignore_output", "args", "sorted", "mask": [regex], "drop": [regex], "stdin", "run_in", "skip", "known_bug"}
               A "known_bug" records what happens today although it is wrong; each run lists them. Remove it when fixed.
    "data"     folders of examples/ that hold no program of their own

Each example gets a new folder under build/example-check/ holding it and the data folders, because the compiler writes classes into the folder it is run
in. The stdlib is the copy inside the installed compiler, so run `./gradlew installDist` after changing it too. Nothing is deleted;
`./gradlew clean` clears the old runs.
"""
import argparse
import concurrent.futures
import difflib
import json
import os
import re
import shutil
import subprocess
import sys
import time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
EXAMPLES = os.path.join(ROOT, "examples")
EXPECTED = os.path.join(EXAMPLES, "expected")
SOURCE_ENDINGS = (".hc", ".hotc")
TIMEOUT_SECONDS = 120


def load_rules():
    with open(os.path.join(EXPECTED, "rules.json"), encoding="utf-8") as f:
        return json.load(f)


def has_source(folder):
    return any(name.endswith(SOURCE_ENDINGS) for _, _, names in os.walk(folder) for name in names)


def discover(config):
    """Every program to check, and the folders nobody has said anything about."""
    entries = []
    for name in sorted(os.listdir(EXAMPLES)):
        if os.path.isfile(os.path.join(EXAMPLES, name)) and name.endswith(SOURCE_ENDINGS):
            entries.append({"name": name, "path": name})
    entries += config["entries"]
    covered = {e["path"].split("/")[0] for e in entries} | set(config["data"]) | {"expected"}
    unknown = [
        name for name in sorted(os.listdir(EXAMPLES))
        if os.path.isdir(os.path.join(EXAMPLES, name)) and name not in covered and has_source(os.path.join(EXAMPLES, name))
    ]
    return entries, unknown


def make_sandbox(box, entry, data):
    target = os.path.join(box, "examples")
    os.makedirs(target)
    for name in set(data) | {entry["path"].split("/")[0]}:
        source = os.path.join(EXAMPLES, name)
        if os.path.isdir(source):
            shutil.copytree(source, os.path.join(target, name))
        elif os.path.isfile(source):
            shutil.copy(source, target)


def launch(command, box, stdin):
    try:
        done = subprocess.run(command, cwd=box, input=stdin.encode("utf-8"), capture_output=True, timeout=TIMEOUT_SECONDS)
        return done.returncode, done.stdout, done.stderr
    except subprocess.TimeoutExpired as late:
        return "timed out", late.stdout or b"", late.stderr or b""


def tidy(raw, box, rule):
    """Output with what changes from run to run or machine to machine taken out."""
    text = raw.decode("utf-8", errors="replace").replace("\r\n", "\n")
    for spelling in (box, box.replace("\\", "/")):
        text = text.replace(spelling, "<dir>")
    lines = []
    for line in text.split("\n"):
        if line.startswith("wrote ") or re.match(r"^\s+(at |\.\.\. \d+ more)", line):
            continue
        line = re.sub(r"(?<=[\w$])@[0-9a-f]{5,8}\b", "@<hash>", line)
        if any(re.search(pattern, line) for pattern in rule.get("drop", [])):
            continue
        for pattern in rule.get("mask", []):
            line = re.sub(pattern, "<varies>", line)
        lines.append(line.rstrip())
    while lines and lines[-1] == "":
        lines.pop()
    return lines


def run_entry(entry, rule, compiler_cp, box, data):
    make_sandbox(box, entry, data)
    # the same text, clock and number format on every machine
    java = ["java", "-Dfile.encoding=UTF-8", "-Djava.awt.headless=true", "-Duser.timezone=UTC", "-Duser.language=en", "-Duser.country=US"]
    source = "examples/" + entry["path"]
    command = entry.get("command", [])
    code, out, err = launch(java + ["-cp", compiler_cp, "SelfhostCLI"] + rule.get("flags", []) + entry.get("flags", []) + command + [source] + entry.get("after", []), box, rule.get("stdin", "") if command else "")
    said = tidy(out + err, box, rule)
    written = re.findall(r"^wrote (.+?)\.class\r?$", out.decode("utf-8", errors="replace"), re.MULTILINE)
    if command == ["run"]:
        report = ["hc run: exit %s" % code]
    else:
        report = ["compile: " + ("ok" if code == 0 else "failed (%s)" % code)]
    ran = code == 0 and written and command in ([], ["build"]) and not rule.get("compile_only")
    if ran:
        main_class = written[-1]
        where = os.path.join(box, rule.get("run_in", ""))
        if command:
            # what `build` wrote has to run by itself, without the compiler beside it
            folder = entry["after"][0]
            main_class = main_class[len(folder) + 1:]
            classpath = os.path.join(os.path.relpath(box, where), folder)
        else:
            classpath = os.path.relpath(box, where) + os.pathsep + compiler_cp
        run_code, run_out, run_err = launch(java + ["-cp", classpath, main_class.replace("/", ".")] + rule.get("args", []), where, rule.get("stdin", ""))
        report.append("exit: %s" % run_code)
    if said and not (rule.get("ignore_output") and code == 0):
        report += ["--- compiler"] + said
    if ran and not rule.get("ignore_output"):
        for title, raw in (("--- stdout", run_out), ("--- stderr", run_err)):
            lines = tidy(raw, box, rule)
            if rule.get("sorted"):
                lines = sorted(lines)
            if lines:
                report += [title] + lines
    return "\n".join(report) + "\n"


def expected_path(entry):
    return os.path.join(EXPECTED, entry["name"].replace("/", "_") + ".txt")


def read_expected(entry):
    try:
        with open(expected_path(entry), encoding="utf-8") as f:
            return f.read()
    except FileNotFoundError:
        return None


def main():
    options = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    options.add_argument("only", nargs="*", help="check only the examples whose name contains one of these")
    options.add_argument("--update", action="store_true", help="record the results instead of comparing them")
    options.add_argument("--compiler", default=os.path.join(ROOT, "build", "install", "HotChocolate", "lib"), help="folder of the compiler's jars")
    options.add_argument("--jobs", type=int, default=max(1, (os.cpu_count() or 4) // 2), help="how many to run at once")
    args = options.parse_args()
    sys.stdout.reconfigure(errors="replace")  # a Windows console cannot print every character an example does

    if not os.path.isfile(os.path.join(args.compiler, "hotchocolate.jar")):
        sys.exit("no compiler in %s -- run `./gradlew installDist` first" % args.compiler)
    compiler_cp = os.path.join(os.path.abspath(args.compiler), "*")

    config = load_rules()
    entries, unknown = discover(config)
    problems = ["folder examples/%s has sources but rules.json neither runs it nor lists it as data" % n for n in unknown]
    names = {e["name"] for e in entries}
    problems += ["rules.json has a rule for '%s', which is not an example" % n for n in config["rules"] if n not in names]
    if args.only:
        entries = [e for e in entries if any(part in e["name"] for part in args.only)]
        if not entries:
            sys.exit("no example matches %s" % " ".join(args.only))
    else:
        recorded = {n[:-4] for n in os.listdir(EXPECTED) if n.endswith(".txt")}
        stale = recorded - {e["name"].replace("/", "_") for e in entries}
        problems += ["examples/expected/%s.txt has no example" % n for n in sorted(stale)]

    run_dir = os.path.join(ROOT, "build", "example-check", "%s-%d" % (time.strftime("%m%d-%H%M%S"), os.getpid()))
    os.makedirs(run_dir)

    # sandboxes are numbered, not named: Windows refuses paths over 260 characters
    boxes = {e["name"]: os.path.join(run_dir, str(i)) for i, e in enumerate(entries)}

    def one(entry):
        rule = config["rules"].get(entry["name"], {})
        if rule.get("skip"):
            return entry, None
        return entry, run_entry(entry, rule, compiler_cp, boxes[entry["name"]], config["data"])

    started = time.time()
    checked = skipped = failed = 0
    with concurrent.futures.ThreadPoolExecutor(max_workers=args.jobs) as pool:
        for entry, got in pool.map(one, entries):
            if got is None:
                skipped += 1
                continue
            checked += 1
            if args.update:
                if read_expected(entry) != got:
                    with open(expected_path(entry), "w", encoding="utf-8", newline="\n") as f:
                        f.write(got)
                    print("recorded " + entry["name"])
                continue
            want = read_expected(entry)
            if got == want:
                continue
            failed += 1
            where = os.path.relpath(boxes[entry["name"]], ROOT)
            if want is None:
                print("FAIL %s: nothing recorded yet (use --update once the result is right)" % entry["name"])
                continue
            print("FAIL %s   (ran in %s)" % (entry["name"], where))
            changes = list(difflib.unified_diff(want.splitlines(), got.splitlines(), "expected", "got", lineterm="", n=2))
            print("\n".join("    " + line for line in changes[:40]))

    for entry in entries:
        bug = config["rules"].get(entry["name"], {}).get("known_bug")
        if bug:
            print("known bug, %s: %s" % (entry["name"], bug))
    for problem in problems:
        print("FAIL " + problem)
    print("%d checked, %d skipped, %d failed in %.0f s   (output in %s)" % (checked, skipped, failed + len(problems), time.time() - started, os.path.relpath(run_dir, ROOT)))
    sys.exit(1 if failed or problems else 0)


if __name__ == "__main__":
    main()
