// Java tuned by hand: no vector objects at all.
public class VecMathArrays {
    public static void main(String[] args) {
        int n = 100000;
        float[] p = new float[n * 3], v = new float[n * 3];
        for (int i = 0; i < n; i++) { p[i * 3] = i % 100; p[i * 3 + 1] = (i * 3) % 100; p[i * 3 + 2] = (i * 7) % 100; }
        long[] times = new long[600];
        double total = 0;
        for (int f = 0; f < 600; f++) {
            long t0 = System.nanoTime();
            total = frame(p, v, total);
            times[f] = System.nanoTime() - t0;
        }
        for (long t : times) System.out.println(t);
        System.out.println("check " + (long) total);
    }

    static double frame(float[] p, float[] v, double total) {
        for (int i = 0; i < p.length; i += 3) total += step(p, v, i);
        return total;
    }

    static float step(float[] p, float[] v, int at) {
        float sq = 0;
        for (int k = 0; k < 3; k++) {
            float force = (50 - p[at + k]) * 0.5f;
            v[at + k] = (v[at + k] + force * 0.016f) * 0.99f;
            p[at + k] += v[at + k] * 0.016f;
            float left = 50 - p[at + k];
            sq += left * left;
        }
        return (float) Math.sqrt(sq);
    }
}
