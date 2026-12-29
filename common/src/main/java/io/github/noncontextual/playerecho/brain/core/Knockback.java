package io.github.noncontextual.playerecho.brain.core;

/** REACH1226 */
public final class Knockback {
    public static final double GROUND_DRAG = MoveGuard.SLIP * MoveGuard.DRAG_XZ;
    private static final double LIFT = 0.4;
    private final double input;
    private double wall, base, moved, vx, vy;
    public double x, y;
    public boolean grounded;

    public Knockback(double velocity, double vertical, double input, double wall, boolean grounded) {
        this.vx = velocity;
        this.vy = vertical;
        this.input = input;
        this.wall = wall;
        this.grounded = grounded;
    }

    /** height = 起步时脚离地多高 */
    public Knockback(double velocity, double vertical, double input, double wall, double height) {
        this(velocity, vertical, input, wall, height <= 0);
        base = -Math.max(0, height);
    }

    private static double push(double speed, double impulse) {
        return speed / 2 + impulse;
    }

    private static double lift(double vertical, double strength) {
        return Math.min(LIFT, push(vertical, strength));
    }

    public void hit(double strength) {
        vx = push(vx, strength);
        if (grounded) vy = lift(vy, strength);
    }

    // RESETSTEP1228
    public static Vec3 groundHit(Vec3 v, double dx, double dz, double strength) {
        return new Vec3(push(v.x(), dx * strength), lift(v.y(), strength), push(v.z(), dz * strength));
    }

    /** 从平地上被打起来、竖直速度减到 vy 时脚离地多高 */
    public static double risen(double vy) {
        double height = 0;
        for (double v = LIFT; v > vy + 1e-6; v = Ballistics.nextFallVy(v)) height += v;
        return Math.max(0, height);
    }

    public double nextX() { return Math.min(wall, x + vx); }

    public double speed() { return nextX() - x; }

    /** 往后 ticks tick 他会挪多远：身上那股劲滑完，加上自己走的 */
    public double drift(int ticks) {
        double left = vx - input, far = input * ticks;
        if (!grounded) {
            int air = Math.min(ticks, Ballistics.ticksToLand(Math.max(height(), 1e-6), vy));
            far += left * Ballistics.airDrift(air);
            left *= Math.pow(Ballistics.AIR_DRAG, air);
            ticks -= air;
        }
        return Math.min(wall - x, far + left * (1 - Math.pow(GROUND_DRAG, ticks)) / (1 - GROUND_DRAG));
    }

    public double height() { return y - base; }

    /** edge 从最初的位置量；过了 edge 就掉进 drop 深的那一列，没过还是脚下这块地 */
    public double floor(double edge, double drop) { return moved + nextX() >= edge || y < base ? -drop : 0; }

    /** 从此刻重新量起 */
    public Knockback here() {
        moved += x;
        wall -= x;
        base -= y;
        x = y = 0;
        return this;
    }

    public void advance(double floor) {
        double drag = grounded ? GROUND_DRAG : Ballistics.AIR_DRAG;
        double next = nextX();
        if (next == wall) vx = 0;
        x = next;
        y += vy;
        grounded = y <= base + floor && vy <= 0;
        if (grounded) y = base + floor;
        vy = grounded ? 0 : Ballistics.nextFallVy(vy);
        vx = input + (vx - input) * drag;
    }
}
