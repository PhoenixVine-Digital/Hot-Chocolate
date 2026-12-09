// Java the usual way: an immutable vector record, one new object per operation.
public class VecMath {
    record V3(float x, float y, float z) {
        V3 add(V3 b) { return new V3(x + b.x, y + b.y, z + b.z); }
        V3 sub(V3 b) { return new V3(x - b.x, y - b.y, z - b.z); }
        V3 scale(float s) { return new V3(x * s, y * s, z * s); }
        float len() { return (float) Math.sqrt(x * x + y * y + z * z); }
    }
    static final class Body { V3 pos, vel; Body(V3 p, V3 v) { pos = p; vel = v; } }

    static float step(Body b, V3 target) {
        V3 force = target.sub(b.pos).scale(0.5f);
        b.vel = b.vel.add(force.scale(0.016f)).scale(0.99f);
        b.pos = b.pos.add(b.vel.scale(0.016f));
        return target.sub(b.pos).len();
    }

    static double frame(Body[] bodies, V3 target, double total) {
        for (int i = 0; i < bodies.length; i++) total += step(bodies[i], target);
        return total;
    }

    public static void main(String[] args) {
        int n = 100000;
        Body[] bodies = new Body[n];
        for (int i = 0; i < n; i++) bodies[i] = new Body(new V3(i % 100, (i * 3) % 100, (i * 7) % 100), new V3(0, 0, 0));
        V3 target = new V3(50, 50, 50);
        long[] times = new long[600];
        double total = 0;
        for (int f = 0; f < 600; f++) {
            long t0 = System.nanoTime();
            total = frame(bodies, target, total);
            times[f] = System.nanoTime() - t0;
        }
        for (long t : times) System.out.println(t);
        System.out.println("check " + (long) total);
    }
}
