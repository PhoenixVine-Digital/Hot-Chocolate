// Java tuned by hand: one primitive array per field.
public class ParticlesArrays {
    public static void main(String[] args) {
        int n = 200000;
        float[] x = new float[n], y = new float[n], vx = new float[n], vy = new float[n];
        for (int i = 0; i < n; i++) {
            x[i] = i % 1000; y[i] = (i * 7) % 1000; vx[i] = ((i % 13) - 6) * 10.0f; vy[i] = ((i % 11) - 5) * 10.0f;
        }
        long[] times = new long[600];
        for (int f = 0; f < 600; f++) {
            long t0 = System.nanoTime();
            step(x, y, vx, vy);
            times[f] = System.nanoTime() - t0;
        }
        for (long t : times) System.out.println(t);
        double sum = 0;
        for (int i = 0; i < n; i++) sum += (double) (x[i] + y[i]);
        System.out.println("check " + (long) sum);
    }

    static void step(float[] x, float[] y, float[] vx, float[] vy) {
        for (int i = 0; i < x.length; i++) {
            x[i] += vx[i] * 0.016f;
            y[i] += vy[i] * 0.016f;
            if (x[i] < 0 || x[i] > 1000) vx[i] = -vx[i];
            if (y[i] < 0 || y[i] > 1000) vy[i] = -vy[i];
        }
    }
}
