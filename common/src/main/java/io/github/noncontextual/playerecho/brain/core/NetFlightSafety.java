package io.github.noncontextual.playerecho.brain.core;

/** Bounded, action-free prediction; a blocked forecast never authorizes another rocket. */
public final class NetFlightSafety {
    private NetFlightSafety() {}
    public static final int TICKS = 6, MAX_SAMPLES = 54;
    public static final double DISTANCE = 24, SPACING = .5;
    public enum Cell { CLEAR, LAND, BLOCK }
    @FunctionalInterface public interface Probe { Cell at(Vec3 pos); }
    public enum End { CLEAR, BLOCKED, UNKNOWN_BUDGET }
    public record Forecast(End end, int samples, double distance) {
        public boolean clear() { return end == End.CLEAR; }
    }

    public record Course(double yaw, double pitch, boolean rocket) {}
    /**
     * 末地打龙时的守候（只在龙看得见时用，ElytraNet.steer）：离提示 holdRadius 格内绕着守、外面朝提示飞，高度这一次兜底定一次；等大脑接手衔接俯冲。
     * 不是落地办法：落地一律走 NetPilot（这条原来也给普通兜底用，追一个落不了的点、绕着首领转圈，作者 11-14 录像 13_42）
     */
    public static Course standoff(Vec3 body, Vec3 hint, double cruiseY, double horizontalSpeed, double holdRadius) {
        double dx=hint.x()-body.x(), dz=hint.z()-body.z(), h=Math.hypot(dx,dz), climb=cruiseY-body.y();
        double yaw=Ballistics.yawTo(dx, dz);
        boolean circle=holdRadius>0 && h<holdRadius;
        if(circle) yaw+=90;
        double pitch=circle ? climb>2?-20:8 : Math.max(-30,Math.min(8,Math.toDegrees(Math.atan2(-climb,Math.max(8,h)))));
        return new Course(yaw,pitch,climb>2 || !circle&&h>8&&horizontalSpeed<.8);
    }

    public static Forecast forecast(Vec3 pos, Vec3 velocity, double yaw, double pitch, int boost, Probe probe) {
        return forecast(pos, velocity, yaw, pitch, boost, 0, probe);
    }

    public static Forecast forecast(Vec3 pos, Vec3 velocity, double yaw, double pitch, int boost, int coast, Probe probe) {
        Vec3 look = Ballistics.direction(yaw, pitch);
        double[] v = {velocity.x(), velocity.y(), velocity.z()};
        int samples = 0;
        double distance = 0;
        for (int tick = 0; tick < TICKS; tick++) {
            Ballistics.glideStep(v, look);
            Vec3 delta = new Vec3(v[0], v[1], v[2]);
            double len = delta.length();
            if (!Double.isFinite(len)) return new Forecast(End.BLOCKED, samples, distance);
            double allowed = Math.min(len, DISTANCE - distance);
            int n = Math.max(1, (int)Math.ceil(allowed / SPACING));
            for (int i = 1; i <= n; i++) {
                if (samples == MAX_SAMPLES) return new Forecast(End.UNKNOWN_BUDGET, samples, distance);
                Cell cell = probe.at(pos.add(delta.scale(len == 0 ? 0 : allowed / len * i / n)));
                samples++;
                if (cell == Cell.LAND) return new Forecast(End.CLEAR, samples, distance + allowed * i / n);
                if (cell == Cell.BLOCK) return new Forecast(End.BLOCKED, samples, distance + allowed * i / n);
            }
            distance += allowed;
            if (distance >= DISTANCE) return new Forecast(tick == TICKS - 1 && allowed == len
                    ? End.CLEAR : End.UNKNOWN_BUDGET, samples, distance);
            pos = pos.add(delta);
            // Normal same-world own rockets tick after the player's glide movement; their impulse affects the next position step.
            Ballistics.carryFirework(v, look, tick + 1 - coast, boost);
        }
        return new Forecast(End.CLEAR, samples, distance);
    }
}
