package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.DebugCat;
import io.github.noncontextual.playerecho.input.BotInput;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.Locale;

/**
 * 偏离路线诊断（TR1208 F3，debug 类别 nav；每兵一份，挂在 Navigator 上）：记上 TICKS tick 的按键、写移动键的一方、速度、推出 / 受伤；
 * 看门狗判偏离（why=1）时把这一串和当下的实体重叠、水流接在 [nav] follow asks to replan 行尾。类别关着时什么都不做
 */
public final class OffPathDiag {
    static final int TICKS = 10;

    private record Tick(int now, int forward, int strafe, boolean sprint, boolean jump, boolean sneak, String by, float yaw,
                        double vx, double vz, int pushes, int hurt, boolean water, String lookBy, float want, String jumpWhy) {}

    private final ArrayDeque<Tick> q = new ArrayDeque<>();

    /** 上一 tick 结算完的输入与速度（NullArmy 每 tick 在 BotInput.release 之前调） */
    public void sample(ServerPlayer p) {
        if (!DebugCat.NAV.on) return;
        BotInput in = BotInput.of(p);
        Vec3 v = p.getDeltaMovement();
        if (q.size() >= TICKS) q.removeFirst();
        q.addLast(new Tick(p.tickCount, in.forward, in.strafe, in.sprint, in.jump, in.sneak, in.moveBy, in.yaw, v.x, v.z, in.pushes, p.hurtTime, p.isInWater(),
                in.look ? in.lookBy : "noLook", in.wantYaw, in.jump && in.jumpWhy != null ? in.jumpWhy.name() : ""));
    }

    /** 行尾附加段；类别关着 = 空串 */
    public String text(ServerPlayer p, Path.Step next) {
        if (!DebugCat.NAV.on) return "";
        StringBuilder b = new StringBuilder();
        Vec3 v = p.getDeltaMovement();
        double ax = next.x() + 0.5 - p.getX(), az = next.z() + 0.5 - p.getZ();
        b.append(String.format(Locale.ROOT, " | dev v=%.3f,%.3f spd=%.3f aimYaw=%.0f velYaw=%.0f",
                v.x, v.z, Math.hypot(v.x, v.z), yaw(ax, az), yaw(v.x, v.z)));
        int overlap = p.level().getEntities(p, p.getBoundingBox().inflate(0.05), e -> e.isPushable() && !e.isSpectator()).size();
        BlockPos at = p.blockPosition();
        Vec3 flow = p.level().getFluidState(at).getFlow(p.level(), at);
        b.append(String.format(Locale.ROOT, " overlap=%d flow=%.2f,%.2f", overlap, flow.x, flow.z));
        int lastPush = -1, lastHurt = -1, lastWater = -1, pushesWas = Integer.MIN_VALUE;
        for (Tick t : q) {
            if (pushesWas != Integer.MIN_VALUE && t.pushes > pushesWas) lastPush = t.now;
            pushesWas = t.pushes;
            if (t.hurt >= 9) lastHurt = t.now;
            if (t.water) lastWater = t.now;
        }
        b.append(" ago push=").append(ago(p, lastPush)).append(" hurt=").append(ago(p, lastHurt)).append(" water=").append(ago(p, lastWater));
        if (!q.isEmpty()) {
            b.append(" keys");
            for (Tick t : q) {
                b.append(String.format(Locale.ROOT, " [%d %s%s%s%s%s %s y%.0f v%.0f@%.2f w%.0f:%s%s]", t.now - p.tickCount, key(t.forward, "W", "S"), key(t.strafe, "A", "D"),
                        t.sprint ? "R" : "", t.jump ? "J" : "", t.sneak ? "N" : "", t.by == null ? "-" : t.by, t.yaw, yaw(t.vx, t.vz), Math.hypot(t.vx, t.vz),
                        t.want, t.lookBy, t.jumpWhy.isEmpty() ? "" : " j:" + t.jumpWhy));
            }
        }
        return b.toString();
    }

    private static String ago(ServerPlayer p, int tick) {
        return tick < 0 ? "-" : Integer.toString(p.tickCount - tick);
    }

    private static String key(int v, String pos, String neg) {
        return v > 0 ? pos : v < 0 ? neg : "";
    }

    private static double yaw(double dx, double dz) {
        return Ballistics.yawTo(dx, dz);
    }
}
