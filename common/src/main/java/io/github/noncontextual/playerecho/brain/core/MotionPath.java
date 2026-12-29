package io.github.noncontextual.playerecho.brain.core;

/** CONTACT1227 */
public final class MotionPath implements DiveForecast.Path {
    private static final int STRIDE = 5;
    private final double[] path;
    private final int length, rocketTicks;
    private final double initialFloor, initialFall;
    private double floor, ceiling;
    private final Vec3 start, velocity, initialLook;
    private final int initialBoost;
    private final boolean grounded;
    private final double[] v = new double[3];
    private double x, y, z, fall;
    private int tick, touchdown;
    private boolean ground, glide;
    private Vec3 drive, look;
    private int boostEnd;

    public MotionPath(Snapshot s, int horizon) {
        length = horizon + 1;
        path = new double[length * STRIDE];
        rocketTicks = Ballistics.fireworkLifeMin(s.mace.fireworkFlight);
        var me = s.self;
        start = me.pos;
        velocity = me.vel;
        grounded = me.onGround;
        initialFall = me.fallDistance;
        initialLook = me.gliding ? Ballistics.direction(me.yaw, me.pitch) : null;
        initialBoost = me.gliding ? me.fireworkBoostLeft : 0;
        initialFloor = DiveForecast.support(s);
        reset();
    }

    public MotionPath reset() {
        tick = 0;
        touchdown = length - 1;
        drive = null;
        look = initialLook;
        glide = look != null;
        boostEnd = initialBoost;
        ground = grounded;
        floor = initialFloor;
        ceiling = Double.POSITIVE_INFINITY;
        fall = initialFall;
        x = start.x();
        y = start.y();
        z = start.z();
        v[0] = velocity.x();
        v[1] = ground ? 0 : velocity.y();
        v[2] = velocity.z();
        save();
        return this;
    }

    @Override public int length() { return length; }
    @Override public double x(int k) { return path[k * STRIDE]; }
    @Override public double y(int k) { return path[k * STRIDE + 1]; }
    @Override public double z(int k) { return path[k * STRIDE + 2]; }
    @Override public double height(int k) { return path[k * STRIDE + 3]; }

    // LATEGUARD1228
    public int touchdown() { return touchdown; }

    public double smashFall(int k) { return path[k * STRIDE + 4]; }

    private void save() {
        int at = tick * STRIDE;
        path[at] = x;
        path[at + 1] = y;
        path[at + 2] = z;
        path[at + 3] = glide ? DiveForecast.GLIDE_HEIGHT : DiveForecast.HEIGHT;
        path[at + 4] = ground || glide || v[1] >= 0 ? 0 : fall;
    }

    public MotionPath until(int at) {
        while (tick < at && tick + 1 < length) {
            if (drive != null) {
                double accel = ground ? DiveForecast.SPRINT_ACCEL : Ballistics.AIR_ACCEL_SPRINT;
                v[0] += drive.x() * accel;
                v[2] += drive.z() * accel;
            }
            if (glide) Ballistics.glideStep(v, look);
            x += v[0];
            y += v[1];
            z += v[2];
            if (y > ceiling) {
                y = ceiling;
                v[1] = 0;
            }
            if (y <= floor && v[1] <= 0) {
                y = floor;
                if (!ground) touchdown = Math.min(touchdown, tick + 1);
                ground = true;
                glide = false;
                boostEnd = 0;
                v[1] = 0;
            }
            fall = ground || v[1] > 0 ? 0 : glide && v[1] > Ballistics.GLIDE_SAFE_VY ? 1 : fall - v[1];
            if (!ground && !glide) v[1] = Ballistics.nextFallVy(v[1]);
            double drag = ground ? DiveForecast.GROUND_DECAY : glide ? 1 : DiveForecast.DRAG_XZ;
            v[0] *= drag;
            v[2] *= drag;
            tick++;
            if (glide) Ballistics.carryFirework(v, look, tick, boostEnd);
            save();
        }
        return this;
    }

    public MotionPath drive(Vec3 direction) {
        drive = direction;
        return this;
    }

    public MotionPath push(Vec3 direction, double speed) {
        v[0] += direction.x() * speed;
        v[2] += direction.z() * speed;
        return this;
    }

    public MotionPath launch(double vy) {
        v[1] = vy;
        ground = false;
        return this;
    }

    public MotionPath impulse(int at, Vec3 feet, Vec3 speed) {
        arrive(at, feet, false);
        if (tick == at) {
            drive = null;
            glide = false;
            boostEnd = 0;
            v[0] = speed.x();
            v[1] = speed.y();
            v[2] = speed.z();
            save();
        }
        return this;
    }

    public MotionPath glide(Vec3 direction) {
        ground = false;
        glide = true;
        save();
        return turn(direction);
    }

    public MotionPath turn(Vec3 direction) {
        look = direction;
        return this;
    }

    // THRUST1228
    public MotionPath climb(Vec3 direction, int tail, double roof) {
        if (ground) return this;
        ceiling = Math.max(y, roof);
        boostEnd = Math.max(boostEnd, tick + tail);
        return glide(direction);
    }

    public void fold(double roof) {
        if (!glide) return;
        glide = false;
        boostEnd = 0;
        ceiling = roof;
        save();
    }

    public MotionPath boost(Vec3 direction) {
        if (ground) return this;
        boostEnd = Math.max(boostEnd, tick + rocketTicks);
        return glide(direction);
    }

    public MotionPath arrive(int at, Vec3 feet, double support) {
        arrive(at, feet, false);
        if (tick == at && Double.isFinite(support)) floor = support;
        return this;
    }

    public MotionPath arrive(int at, Vec3 feet, boolean landed) {
        until(at);
        if (tick != at) return this;
        ceiling = Double.POSITIVE_INFINITY;
        x = feet.x();
        y = feet.y();
        z = feet.z();
        // CONTACT1228
        fall = 0;
        ground = landed;
        if (touchdown == tick) touchdown = length - 1;
        if (landed) {
            touchdown = Math.min(touchdown, tick);
            glide = false;
            boostEnd = 0;
            drive = null;
            v[0] = v[1] = v[2] = 0;
        }
        save();
        return this;
    }

    public MotionPath finish() {
        return until(length - 1);
    }
}
