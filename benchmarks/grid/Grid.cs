// C# the usual way: List<int> per cell (no boxing in .NET).
using System;
using System.Collections.Generic;
using System.Diagnostics;

static class Program {
    static int CellOf(int x, int y) => (x * 64 / 1000) + (y * 64 / 1000) * 64;

    static long Frame(int[] xs, int[] ys, List<int>[] cells) {
        int n = xs.Length;
        long found = 0;
        foreach (var cell in cells) cell.Clear();
        for (int i = 0; i < n; i++) {
            xs[i] = (xs[i] + i % 7 + 1) % 1000;
            ys[i] = (ys[i] + i % 5 + 1) % 1000;
            cells[CellOf(xs[i], ys[i])].Add(i);
        }
        for (int i = 0; i < n; i++) {
            foreach (int j in cells[CellOf(xs[i], ys[i])]) {
                int dx = xs[i] - xs[j], dy = ys[i] - ys[j];
                if (dx * dx + dy * dy < 64) found++;
            }
        }
        return found;
    }

    static void Main() {
        int n = 50000;
        int[] xs = new int[n], ys = new int[n];
        for (int i = 0; i < n; i++) { xs[i] = (i * 37) % 1000; ys[i] = (i * 91 + i / 1000) % 1000; }
        var cells = new List<int>[4096];
        for (int c = 0; c < 4096; c++) cells[c] = new List<int>();
        var times = new long[600];
        long found = 0;
        for (int f = 0; f < 600; f++) {
            long t0 = Stopwatch.GetTimestamp();
            found += Frame(xs, ys, cells);
            times[f] = (long)((Stopwatch.GetTimestamp() - t0) * (1e9 / Stopwatch.Frequency));
        }
        foreach (var t in times) Console.WriteLine(t);
        Console.WriteLine("check " + found);
        Console.WriteLine("gc " + GC.CollectionCount(0));
    }
}
