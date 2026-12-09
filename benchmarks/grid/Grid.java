// Java the usual way: a list of boxed Integers per cell.
import java.util.ArrayList;

public class Grid {
    static int cellOf(int x, int y) { return (x * 64 / 1000) + (y * 64 / 1000) * 64; }

    static long frame(int[] xs, int[] ys, ArrayList<Integer>[] cells) {
        int n = xs.length;
        long found = 0;
        for (ArrayList<Integer> cell : cells) cell.clear();
        for (int i = 0; i < n; i++) {
            xs[i] = (xs[i] + i % 7 + 1) % 1000;
            ys[i] = (ys[i] + i % 5 + 1) % 1000;
            cells[cellOf(xs[i], ys[i])].add(i);
        }
        for (int i = 0; i < n; i++) {
            for (int j : cells[cellOf(xs[i], ys[i])]) {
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
        @SuppressWarnings("unchecked") ArrayList<Integer>[] cells = new ArrayList[4096];
        for (int c = 0; c < 4096; c++) cells[c] = new ArrayList<>();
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
