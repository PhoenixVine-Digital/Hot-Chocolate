// Java the usual way: an array of objects.
public class Particles {
    static final class P { float x, y, vx, vy; P(float x, float y, float vx, float vy) { this.x = x; this.y = y; this.vx = vx; this.vy = vy; } }

    static void step(P p) {
        p.x += p.vx * 0.016f;
        p.y += p.vy * 0.016f;
        if (p.x < 0 || p.x > 1000) p.vx = -p.vx;
        if (p.y < 0 || p.y > 1000) p.vy = -p.vy;
    }

    static void frame(P[] ps) {
        for (int i = 0; i < ps.length; i++) step(ps[i]);
    }

    public static void main(String[] args) {
        int n = 200000;
        P[] ps = new P[n];
        for (int i = 0; i < n; i++) ps[i] = new P(i % 1000, (i * 7) % 1000, ((i % 13) - 6) * 10.0f, ((i % 11) - 5) * 10.0f);
        long[] times = new long[600];
        for (int f = 0; f < 600; f++) {
            long t0 = System.nanoTime();
            frame(ps);
            times[f] = System.nanoTime() - t0;
        }
        for (long t : times) System.out.println(t);
        double sum = 0;
        for (P p : ps) sum += (double) (p.x + p.y);
        System.out.println("check " + (long) sum);
    }
}
