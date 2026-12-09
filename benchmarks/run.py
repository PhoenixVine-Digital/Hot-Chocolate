"""Builds and times the benchmarks. Usage: python run.py [runtime] [startup] [compile] (default: all).

Needs the installed compiler (../gradlew installDist), a JDK (JAVA_HOME or --java), and the .NET SDK for the C# columns.
Everything is built under ./out, which can be deleted at any time.
"""
import json, os, re, shutil, statistics, subprocess, sys, time

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "out")
HC_LIB = os.path.join(HERE, "..", "build", "install", "hotchocolate", "lib", "*")
JDK = os.environ.get("BENCH_JDK", r"C:\Program Files\Eclipse Adoptium\jdk-21.0.8.9-hotspot")
JAVA = os.path.join(JDK, "bin", "java")
JAVAC = os.path.join(JDK, "bin", "javac")
DOTNET = shutil.which("dotnet")
RUNS = int(os.environ.get("BENCH_RUNS", "5"))
ENV = dict(os.environ, DOTNET_CLI_TELEMETRY_OPTOUT="1", DOTNET_NOLOGO="1")

CSPROJ = """<Project Sdk="Microsoft.NET.Sdk">
  <PropertyGroup><OutputType>Exe</OutputType><TargetFramework>net8.0</TargetFramework><AssemblyName>bench</AssemblyName></PropertyGroup>
</Project>
"""

BENCHES = {
    "particles": [("Hot Chocolate", "hc", "particles.hotc"), ("Hot Chocolate ECS", "hc", "particles_ecs.hotc"),
                  ("Java (objects)", "java", "Particles.java"), ("Java (arrays)", "java", "ParticlesArrays.java"),
                  ("C# (structs)", "cs", "Particles.cs")],
    "vecmath": [("Hot Chocolate", "hc", "vecmath.hotc"), ("Java (records)", "java", "VecMath.java"),
                ("Java (arrays)", "java", "VecMathArrays.java"), ("C# (structs)", "cs", "VecMath.cs")],
    "grid": [("Hot Chocolate", "hc", "grid.hotc"), ("Java (ArrayList)", "java", "Grid.java"),
             ("Java (int arrays)", "java", "GridArrays.java"), ("C# (List<int>)", "cs", "Grid.cs")],
}


def sh(cmd, cwd):
    done = subprocess.run(cmd, cwd=cwd, capture_output=True, text=True, env=ENV)
    if done.returncode != 0:
        sys.exit("failed: %s\n%s\n%s" % (" ".join(cmd), done.stdout[-3000:], done.stderr[-3000:]))
    return done.stdout


def timed(cmd, cwd):
    start = time.perf_counter()
    sh(cmd, cwd)
    return (time.perf_counter() - start) * 1000


def fresh(*parts):
    path = os.path.join(OUT, *parts)
    shutil.rmtree(path, ignore_errors=True)
    os.makedirs(path)
    return path


def build(kind, source, where):
    """Copies `source` into `where`, compiles it there, and returns the command that runs it."""
    name = os.path.splitext(os.path.basename(source))[0]
    shutil.copy(source, where)
    local = os.path.basename(source)
    if kind == "hc":
        sh([JAVA, "-cp", HC_LIB, "SelfhostCLI", local], where)
        return [JAVA, "-cp", ".", name]
    if kind == "java":
        sh([JAVAC, local], where)
        return [JAVA, "-cp", ".", name]
    with open(os.path.join(where, "bench.csproj"), "w") as f:
        f.write(CSPROJ)
    sh([DOTNET, "build", "-c", "Release", "-o", "bin_out"], where)
    return [DOTNET, os.path.join("bin_out", "bench.dll")]


def pct(values, p):
    ordered = sorted(values)
    return ordered[min(len(ordered) - 1, int(len(ordered) * p))]


def one_run(kind, cmd, where):
    log = os.path.join(where, "gc.log")
    if kind != "cs":
        cmd = [cmd[0], "-Xlog:gc:file=gc.log"] + cmd[1:]
    lines = sh(cmd, where).split()
    text = " ".join(lines)
    frames = [int(x) / 1e6 for x in lines[:600]]
    check = re.search(r"check (-?\d+)", text)
    gcs, pause = 0, None
    if kind == "cs":
        gcs = int(re.search(r"gc (\d+)", text).group(1))
    else:
        found = [float(m) for m in re.findall(r"Pause .*? (\d+\.\d+)ms", open(log).read())]
        gcs, pause = len(found), sum(found)
    steady = frames[120:]
    return {"median": statistics.median(steady), "p99": pct(steady, 0.99), "worst": max(steady),
            "warmup": sum(frames[:120]), "gcs": gcs, "pause": pause, "check": check.group(1) if check else None}


def runtime():
    results = {}
    for bench, variants in BENCHES.items():
        built = []
        for label, kind, file in variants:
            if kind == "cs" and not DOTNET:
                continue
            where = fresh(bench, os.path.splitext(file)[0] + "_" + kind)
            built.append((label, kind, build(kind, os.path.join(HERE, bench, file), where), where))
        runs = {label: [] for label, *_ in built}
        for _ in range(RUNS):  # interleaved, so a slow spell on the machine hits every variant
            for label, kind, cmd, where in built:
                runs[label].append(one_run(kind, cmd, where))
        results[bench] = {}
        print("\n== %s (ms per frame, median of %d runs)" % (bench, RUNS))
        print("%-20s %8s %8s %8s %10s %5s %9s  %s" % ("", "median", "p99", "worst", "warmup120", "GCs", "GC ms", "checksum"))
        for label, kind, *_ in built:
            r = runs[label]
            row = {k: statistics.median(x[k] for x in r) for k in ("median", "p99", "worst", "warmup", "gcs")}
            row["pause"] = None if r[0]["pause"] is None else statistics.median(x["pause"] for x in r)
            row["check"] = r[0]["check"]
            row["median_range"] = [min(x["median"] for x in r), max(x["median"] for x in r)]
            results[bench][label] = row
            print("%-20s %8.2f %8.2f %8.2f %10.0f %5d %9s  %s" % (label, row["median"], row["p99"], row["worst"], row["warmup"], row["gcs"],
                  "-" if row["pause"] is None else "%.0f" % row["pause"], row["check"]), flush=True)
    return results


HELLO = {
    "hc": ("hello.hotc", 'fn main() { print("hi"); }\n'),
    "java": ("Hello.java", 'public class Hello { public static void main(String[] a) { System.out.println("hi"); } }\n'),
    "cs": ("Hello.cs", 'System.Console.WriteLine("hi");\n'),
}


def startup():
    print("\n== start to exit of hello world (ms, median of 15)")
    results = {}
    for kind, (file, text) in HELLO.items():
        if kind == "cs" and not DOTNET:
            continue
        where = fresh("startup", kind)
        src = os.path.join(OUT, "startup", file)
        with open(src, "w") as f:
            f.write(text)
        cmd = build(kind, src, where)
        results[kind] = statistics.median(timed(cmd, where) for _ in range(15))
        print("%-6s %7.0f" % (kind, results[kind]))
    return results


def generate(kind, units):
    """`units` copies of a small struct plus a function over it, the same in every language."""
    out = []
    for i in range(units):
        if kind == "hc":
            out.append("""struct S%d { a: Int, b: Int }
fn f%d(n: Int) -> Int {
    var s = S%d { a: n, b: %d };
    var t = 0;
    for i in 0..n {
        if i %% 2 == 0 { t = t + s.a * i; } else { t = t - s.b; }
    }
    return t + s.a;
}
""" % (i, i, i, i))
        elif kind == "java":
            out.append("""  static final class S%d { int a, b; S%d(int a, int b) { this.a = a; this.b = b; } }
  static int f%d(int n) {
    S%d s = new S%d(n, %d);
    int t = 0;
    for (int i = 0; i < n; i++) {
      if (i %% 2 == 0) { t = t + s.a * i; } else { t = t - s.b; }
    }
    return t + s.a;
  }
""" % (i, i, i, i, i, i))
        else:
            out.append("""  sealed class S%d { public int a, b; public S%d(int a, int b) { this.a = a; this.b = b; } }
  static int f%d(int n) {
    var s = new S%d(n, %d);
    int t = 0;
    for (int i = 0; i < n; i++) {
      if (i %% 2 == 0) { t = t + s.a * i; } else { t = t - s.b; }
    }
    return t + s.a;
  }
""" % (i, i, i, i, i))
    body = "".join(out)
    if kind == "hc":
        return "gen.hotc", body + "fn main() { print(f0(10)); }\n"
    if kind == "java":
        return "Gen.java", "public class Gen {\n" + body + "  public static void main(String[] a) { System.out.println(f0(10)); }\n}\n"
    return "Gen.cs", "static class Program {\n" + body + "  static void Main() { System.Console.WriteLine(f0(10)); }\n}\n"


def compile_command(kind, file):
    if kind == "hc":
        return [JAVA, "-cp", HC_LIB, "SelfhostCLI", file]
    if kind == "java":
        return [JAVAC, "-d", "classes", file]
    return [DOTNET, "build", "-c", "Release", "-o", "bin_out", "--no-incremental"]


def compile_times():
    print("\n== compile from a cold start (ms, median of 5)")
    results = {}
    for units in (1, 100, 500, 1500):
        for kind in ("hc", "java", "cs"):
            if kind == "cs" and not DOTNET:
                continue
            where = fresh("compile", "%s_%d" % (kind, units))
            file, text = generate(kind, units)
            with open(os.path.join(where, file), "w") as f:
                f.write(text)
            if kind == "cs":
                with open(os.path.join(where, "bench.csproj"), "w") as f:
                    f.write(CSPROJ)
                sh([DOTNET, "build", "-c", "Release", "-o", "bin_out"], where)  # restore once, not counted
            ms = statistics.median(timed(compile_command(kind, file), where) for _ in range(5))
            results["%s_%d" % (kind, units)] = {"ms": ms, "lines": text.count("\n")}
            print("%-6s %6d lines %8.0f" % (kind, text.count("\n"), ms), flush=True)
    for project in ("HarmonicFoundry", "Marshmallow", "PhoenixRising"):
        src = os.path.abspath(os.path.join(HERE, "..", "..", project, "src", "main", "hc"))
        if not os.path.isdir(src):
            continue
        lines = 0
        for root, _, files in os.walk(src):
            for name in files:
                if name.endswith((".hc", ".hotc")):
                    with open(os.path.join(root, name), "rb") as f:
                        lines += f.read().count(b"\n")
        where = fresh("compile", project)
        ms = statistics.median(timed([JAVA, "-cp", HC_LIB, "SelfhostCLI", src], where) for _ in range(5))
        results[project] = {"ms": ms, "lines": lines}
        print("%-16s %6d lines (without stdlib) %8.0f" % (project, lines, ms), flush=True)
    return results


if __name__ == "__main__":
    wanted = sys.argv[1:] or ["runtime", "startup", "compile"]
    os.makedirs(OUT, exist_ok=True)
    everything = {}
    if "runtime" in wanted:
        everything["runtime"] = runtime()
    if "startup" in wanted:
        everything["startup"] = startup()
    if "compile" in wanted:
        everything["compile"] = compile_times()
    with open(os.path.join(OUT, "results_%s.json" % "_".join(wanted)), "w") as f:
        json.dump(everything, f, indent=2)
