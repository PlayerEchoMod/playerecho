package io.github.noncontextual.playerecho.brain.core;

import java.util.function.IntSupplier;

/** 5b 的局部事件状态机；只接收宿主已经感知的位置，不读其他兵的大脑。 */
public final class CrowdRule {
    public record Mate(int id, Vec3 pos, float yaw) {}
    private int target = -1, mate = -1, side, remaining;
    private boolean armed = true, pending, crosshair;
    private long due, until;

    // BotUnit still samples and releases ring waits. Only side steps are scheduled.
    public boolean waiting() { return false; }
    public int mate() { return pending || remaining > 0 ? mate : -1; }
    public double queryRadius() { return remaining > 0 ? 1.6 : 1; }
    public boolean needsMate(long tick) { return pending || remaining > 0 || tick >= until; }

    public void target(int id) {
        if (target == id) return;
        target = id;
        pending = false;
        remaining = side = 0;
        armed = true;
    }

    public void release() {}

    public static boolean sameTarget(Vec3 self, Vec3 enemy, Mate m) {
        if (m == null || Math.abs(m.pos.y() - self.y()) >= 1.5 || io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(self, m.pos) >= 1) return false;
        double dx = enemy.x() - m.pos.x(), dz = enemy.z() - m.pos.z(), d = Math.hypot(dx, dz);
        double yaw = Math.toRadians(m.yaw);
        return d > 0 && d <= 4.5 && (-Math.sin(yaw) * dx + Math.cos(yaw) * dz) / d >= Math.cos(Math.PI / 4);
    }

    /** 每事件只抽一次，反应到期复核原队友；阻挡准星单独复核，不要求攻击同一目标。 */
    public void spacing(long tick, Vec3 self, Vec3 enemy, boolean eligible, boolean blocked, Mate near,
                        HabitNumbers h, IntSupplier judge, Rng rng, Snapshot.CrowdView out) {
        out.sideStep = out.sideTicks = 0;
        if (!eligible) {
            pending = false;
            remaining = 0;
            armed = true;
            return;
        }
        if (remaining > 0) {
            if (!crosshair && (near == null || near.id != mate || io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(self, near.pos) >= 1.6)) finish(tick, rng);
            else {
                out.sideStep = side;
                out.sideTicks = remaining--;
                if (remaining == 0) finish(tick, rng);
                return;
            }
        }
        if (pending) {
            boolean valid = crosshair ? blocked : near != null && near.id == mate && io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(self, near.pos) < 1;
            if (!valid) pending = false;
            else if (tick >= due) {
                pending = false;
                // 反应期间双方可能已经交错，执行时按当前看见的位置选远离的一侧。
                side = direction(self, enemy, crosshair ? null : near, h.required("strafe.leftBias"), rng);
                remaining = 4 + rng.nextInt(7);
                out.sideStep = side;
                out.sideTicks = remaining--;
                return;
            }
            if (pending) return;
        }
        // 不应期宿主不查询队友；没有样本不能当成事件消失。
        if (tick < until) return;
        boolean event = blocked || sameTarget(self, enemy, near);
        if (!event) armed = true;
        if (!event || !armed) return;
        armed = false;
        if (rng.nextDouble() >= h.num("crowd.spaceUse", 0)) return;
        crosshair = blocked;
        mate = near == null ? -1 : near.id;
        due = tick + 1 + Math.max(0, judge.getAsInt());
        pending = true;
    }

    private void finish(long tick, Rng rng) {
        remaining = 0;
        until = tick + 10 + rng.nextInt(21);
    }

    public static int direction(Vec3 self, Vec3 enemy, Mate mate, double leftBias, Rng rng) {
        double tx = enemy.x() - self.x(), tz = enemy.z() - self.z();
        if (mate != null) {
            double mx = mate.pos.x() - self.x(), mz = mate.pos.z() - self.z();
            double dot = (tx * mx + tz * mz) / Math.max(1e-9, Math.hypot(tx, tz) * Math.hypot(mx, mz));
            double cross = -tz * mx + tx * mz;
            if (dot < Math.cos(Math.toRadians(20)) && Math.abs(cross) > 1e-9) return cross > 0 ? -1 : 1;
        }
        // side 是沿 (-target.z, target.x) 的符号；原版 yaw=0 朝 +z 时，左是 +x，所以左取 -1。
        return rng.nextDouble() < leftBias ? -1 : 1;
    }
}
