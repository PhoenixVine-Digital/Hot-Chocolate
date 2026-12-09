# Benchmarks

Game-like workloads in Hot Chocolate, Java and C#, plus startup and compile times.

```powershell
python run.py
```

Run `..\gradlew installDist` first. `BENCH_JDK` picks the JDK (default: Temurin 21), `BENCH_RUNS` the number of runs per
variant (default 5). The C# columns need the .NET SDK and are skipped without it. Output goes to `out/`.

## Results, 2026-12-07

Ryzen 5 7530U laptop, 14 GB, Windows 11, JDK 21.0.8 (G1, default flags), .NET 8 target (Release, default GC).
Milliseconds per frame over frames 121-600; each figure is the median of 5 runs. All variants of a workload print the same
checksum.

### particles: 200,000 moving points

| | median | p99 | worst |
|---|---|---|---|
| Hot Chocolate | 0.32 | 0.59 | 0.71 |
| Hot Chocolate ECS | 0.47 | 1.32 | 2.32 |
| Java, objects | 0.32 | 0.54 | 0.65 |
| Java, primitive arrays | 0.31 | 0.47 | 0.66 |
| C#, structs | 0.32 | 0.56 | 0.68 |

### vecmath: 100,000 bodies, short-lived vectors

Measured later the same day, after `value struct`, with other programs running (the other workloads came out 15-30% slower
than their tables here at that time), so compare these rows with each other, not with the other tables.

| | median | p99 | worst | GCs |
|---|---|---|---|---|
| Hot Chocolate, `value struct V3` | 0.56 | 1.06 | 1.33 | 1 |
| Java, records | 2.21 | 6.66 | 7.74 | 14 |
| Java, primitive arrays | 0.52 | 0.84 | 0.93 | 0 |
| C#, structs | 0.69 | 1.16 | 1.58 | 0 |

The same source with and without the word `value`, run alternately 7 times: 2.51 ms and 14 collections without, 0.56 ms and
0 or 1 with, same checksum.

### vecarray: two arrays of 200,000 vectors, every element replaced each frame

`vecarray/vecarray.hotc`, run by hand (not part of `run.py`), alternating 7 times with a hand-written Java version on the
same machine with other programs running.

| | median | GCs |
|---|---|---|
| Hot Chocolate, `value struct V3` (flattened array) | 0.57 | 3 |
| Java, hand-flattened array class | 0.54 | 3 |
| Java, `record V3[]` | 2.80 | 16 |
| Hot Chocolate, plain `struct V3` | 3.14 | 17 |

### grid: spatial grid of 50,000 points rebuilt every frame

| | median | p99 | worst | GCs |
|---|---|---|---|---|
| Hot Chocolate `Vec<Int>` | 3.04 | 4.02 | 4.67 | 0 |
| Java, `ArrayList<Integer>` | 4.37 | 6.04 | 7.35 | 5 |
| Java, own int arrays | 3.01 | 4.59 | 6.57 | 0 |
| C#, `List<int>` | 5.32 | 8.22 | 8.50 | 0 |

### Hello world, start to exit (ms, median of 15)

Hot Chocolate 93, Java 93, C# 76.

### Compile from a cold start (ms, median of 5)

| lines | `hc` | `javac` | `dotnet build` |
|---|---|---|---|
| 10 | 266 | 548 | 1696 |
| 900 | 420 | 1023 | 1982 |
| 4,500 | 1002 | 1790 | 1949 |
| 13,500 | 2418 | 3152 | 2474 |

Real projects with `hc` (line counts leave out the stdlib they pull in): HarmonicFoundry, 4.0k lines, 2.5 s; Marshmallow,
10.9k lines, 2.9 s; PhoenixRising, 1.6k lines, 1.9 s.

`dotnet build` includes MSBuild and may reuse its compiler server, so it is not the C# compiler alone. The generated code
is many copies of one small struct and function, which says little about heavy generics.

## What the results mean

- Ordinary Hot Chocolate runs at Java's speed: it compiles to much the same bytecode for the same JVM.
- `Vec<Int>` holds unboxed ints, so it beats Java's `ArrayList<Integer>` without hand-written containers.
- Plain small structs are heap objects, as in Java, and code that makes many of them is several times slower than flat
  arrays. Declaring them `value struct` closes that gap here: a struct holding one stores its numbers itself, and the
  temporaries never leave their function, so the JVM does not allocate them.
- The ECS was 2.3x slower than a plain array of structs (0.74 ms): its loop re-read the storage per entity, and set and
  reset a "changed" flag for every component whether or not any system used `Changed`. It now takes 0.47 ms, about 1.5x
  the plain array. The remaining gap has not been profiled; components are separate objects, where the array version has one
  object per particle.
- The timings of the allocating versions swing a lot between runs.
- Arrays and `Vec` of a value struct are flattened too: one array per field, so storing a new value allocates nothing.

## Not measured

C++, Rust and Go (not installed), Unity's IL2CPP and Burst, rendering, a real game, other garbage collectors or JDKs,
`arena struct` (needs JDK 22+), and incremental or watch-mode compiles. These are small loops on one laptop: treat
differences under about 20% as noise.
