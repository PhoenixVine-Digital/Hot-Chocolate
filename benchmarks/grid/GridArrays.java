// Java tuned by hand: a growable int array per cell, no boxing.
import java.util.Arrays;

public class GridArrays {
    static final class Ints {
        int[] data = new int[0]; int len;
        void add(int v) { if (len == data.length) data = Arrays.copyOf(data, Math.max(4, len * 2)); data[len++] = v; }
    }
    static int cellOf(int x, int y) { return (x * 64 / 1000) + (y * 64 / 1000) * 64; }

    static long frame(int[] xs, int[] ys, Ints[] cells) {
        int n = xs.length;
        long found = 0;
        for (Ints cell : cells) cell.len = 0;
        for (int i = 0; i < n; i++) {
            xs[i] = (xs[i] + i % 7 + 1) % 1000;
            ys[i] = (ys[i] + i % 5 + 1) % 1000;
            cells[cellOf(xs[i], ys[i])].add(i);
        }
        for (int i = 0; i < n; i++) {
            Ints cell = cells[cellOf(xs[i], ys[i])];
            for (int k = 0; k < cell.len; k++) {
                int j = cell.data[k];
                int dx = xs[i] - xs[j], dy = ys[i] - ys[j];
                if (dx * dx + dy * dy < 64) found++;
            }
        }
        return found;
    }

    public static void main(String[] args) {
        int n = 50000;
        int[] xs = new int[n], ys = new int[n];
        for (int i = 0; i < n; i++) { xs[i] = (i * 37) % 1000; ys[i] = (i * 91 + i / 1000) % 1000; }
        Ints[] cells = new Ints[4096];
        for (int c = 0; c < 4096; c++) cells[c] = new Ints();
        long[] times = new long[600];
        long found = 0;
        for (int f = 0; f < 600; f++) {
            long t0 = System.nanoTime();
            found += frame(xs, ys, cells);
            times[f] = System.nanoTime() - t0;
        }
        for (long t : times) System.out.println(t);
        System.out.println("check " + found);
    }
}
