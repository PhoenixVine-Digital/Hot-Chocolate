// C# the usual way for games: an array of structs.
using System;
using System.Diagnostics;

struct P { public float X, Y, Vx, Vy; }

static class Program {
    static void Step(ref P p) {
        p.X += p.Vx * 0.016f;
        p.Y += p.Vy * 0.016f;
        if (p.X < 0 || p.X > 1000) p.Vx = -p.Vx;
        if (p.Y < 0 || p.Y > 1000) p.Vy = -p.Vy;
    }

    static void Frame(P[] ps) {
        for (int i = 0; i < ps.Length; i++) Step(ref ps[i]);
    }

    static void Main() {
        int n = 200000;
        var ps = new P[n];
        for (int i = 0; i < n; i++) ps[i] = new P { X = i % 1000, Y = (i * 7) % 1000, Vx = ((i % 13) - 6) * 10.0f, Vy = ((i % 11) - 5) * 10.0f };
        var times = new long[600];
        for (int f = 0; f < 600; f++) {
            long t0 = Stopwatch.GetTimestamp();
            Frame(ps);
            times[f] = (long)((Stopwatch.GetTimestamp() - t0) * (1e9 / Stopwatch.Frequency));
        }
        foreach (var t in times) Console.WriteLine(t);
        double sum = 0;
        foreach (var p in ps) sum += (double)(p.X + p.Y);
        Console.WriteLine("check " + (long)sum);
        Console.WriteLine("gc " + GC.CollectionCount(0));
    }
}
