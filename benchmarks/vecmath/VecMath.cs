// C# the usual way for games: vectors are structs, so nothing is allocated.
using System;
using System.Diagnostics;

readonly struct V3 {
    public readonly float X, Y, Z;
    public V3(float x, float y, float z) { X = x; Y = y; Z = z; }
    public static V3 operator +(V3 a, V3 b) => new V3(a.X + b.X, a.Y + b.Y, a.Z + b.Z);
    public static V3 operator -(V3 a, V3 b) => new V3(a.X - b.X, a.Y - b.Y, a.Z - b.Z);
    public static V3 operator *(V3 a, float s) => new V3(a.X * s, a.Y * s, a.Z * s);
    public float Len() => MathF.Sqrt(X * X + Y * Y + Z * Z);
}
struct Body { public V3 Pos, Vel; }

static class Program {
    static float Step(ref Body b, V3 target) {
        V3 force = (target - b.Pos) * 0.5f;
        b.Vel = (b.Vel + force * 0.016f) * 0.99f;
        b.Pos = b.Pos + b.Vel * 0.016f;
        return (target - b.Pos).Len();
    }

    static double Frame(Body[] bodies, V3 target, double total) {
        for (int i = 0; i < bodies.Length; i++) total += Step(ref bodies[i], target);
        return total;
    }

    static void Main() {
        int n = 100000;
        var bodies = new Body[n];
        for (int i = 0; i < n; i++) bodies[i] = new Body { Pos = new V3(i % 100, (i * 3) % 100, (i * 7) % 100) };
        var target = new V3(50, 50, 50);
        var times = new long[600];
        double total = 0;
        for (int f = 0; f < 600; f++) {
            long t0 = Stopwatch.GetTimestamp();
            total = Frame(bodies, target, total);
            times[f] = (long)((Stopwatch.GetTimestamp() - t0) * (1e9 / Stopwatch.Frequency));
        }
        foreach (var t in times) Console.WriteLine(t);
        Console.WriteLine("check " + (long)total);
        Console.WriteLine("gc " + GC.CollectionCount(0));
    }
}
