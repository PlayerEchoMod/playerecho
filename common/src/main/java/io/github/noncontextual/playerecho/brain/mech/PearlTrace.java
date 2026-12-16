package io.github.noncontextual.playerecho.brain.mech;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 诊断（BF1129 #1，DebugCat.PEARL；EnderPearlEntityMixin 只在类别开着时调）：玩家（士兵）扔出的真珍珠——出手 [pearl-release]（实际出手点 / 速度、
 * 按扔的人朝向的模型模拟、按实际出手点速度的原版顺序模拟）、换维度 [pearl-portal]（换之前最后的位置）、命中 [pearl-hit]
 */
public final class PearlTrace {
    private record Flight(String owner, String dim, Vec3 last, long born) {}

    private static final Map<UUID, Flight> FLIGHTS = new HashMap<>();
    private static final int KEEP = 400;

    private PearlTrace() {}

    public static void tick(ThrownEnderpearl e) {
        if (!(e.getOwner() instanceof ServerPlayer p)) return;
        long now = e.level().getServer() == null ? 0 : e.level().getServer().getTickCount();
        String dim = WorldScope.id(e.level());
        Vec3 at = new Vec3(e.getX(), e.getY(), e.getZ());
        Flight f = FLIGHTS.get(e.getUUID());
        if (f == null) {
            if (FLIGHTS.size() > 256) FLIGHTS.values().removeIf(x -> now - x.born() > KEEP);
            FLIGHTS.put(e.getUUID(), new Flight(p.getName().getString(), dim, at, now));
            release(p, e, at, now);
            return;
        }
        if (!f.dim().equals(dim))
            ModLog.LOG.info(String.format(Locale.ROOT, "[pearl-portal] %s t%d age=%d from=%s %.2f,%.2f,%.2f to=%s %.2f,%.2f,%.2f",
                    f.owner(), now, now - f.born(), f.dim(), f.last().x(), f.last().y(), f.last().z(), dim, at.x(), at.y(), at.z()));
        FLIGHTS.put(e.getUUID(), new Flight(f.owner(), dim, at, f.born()));
    }

    public static void hit(ThrownEnderpearl e, HitResult hit) {
        Flight f = FLIGHTS.remove(e.getUUID());
        if (f == null) return;
        long now = e.level().getServer() == null ? 0 : e.level().getServer().getTickCount();
        String what = hit instanceof EntityHitResult eh ? "entity " + eh.getEntity().getName().getString() : hit.getType().name().toLowerCase(Locale.ROOT);
        var l = hit.getLocation();
        ModLog.LOG.info(String.format(Locale.ROOT, "[pearl-hit] %s t%d age=%d dim=%s %s at=%.2f,%.2f,%.2f", f.owner(), now, now - f.born(),
                WorldScope.id(e.level()), what, l.x, l.y, l.z));
    }

    private static void release(ServerPlayer p, ThrownEnderpearl e, Vec3 at, long now) {
        var mv = p.getKnownMovement();
        var dv = e.getDeltaMovement();
        Vec3 eye = new Vec3(p.getX(), p.getEyeY(), p.getZ()), self = new Vec3(mv.x, mv.y, mv.z), v = new Vec3(dv.x, dv.y, dv.z);
        PearlTerrain t = new PearlTerrain(() -> p);
        PearlPlan.Flight model = PearlPlan.fly(PearlPlan.release(eye), PearlPlan.launch(self, p.onGround(), p.getYRot(), p.getXRot()), Double.NaN, List.of(), t);
        PearlPlan.Flight actual = PearlPlan.fly(at, v, Double.NaN, List.of(), t);
        ModLog.LOG.info(String.format(Locale.ROOT,
                "[pearl-release] %s t%d at=%.2f,%.2f,%.2f v=%.3f,%.3f,%.3f eye=%.2f,%.2f,%.2f self=%.3f,%.3f,%.3f ground=%s yaw=%.1f pitch=%.1f model=%s actualSim=%s",
                p.getName().getString(), now, at.x(), at.y(), at.z(), v.x(), v.y(), v.z(), eye.x(), eye.y(), eye.z(), self.x(), self.y(), self.z(),
                p.onGround(), p.getYRot(), p.getXRot(), describe(model), describe(actual)));
    }

    private static String describe(PearlPlan.Flight f) {
        Vec3 at = f.end();
        return String.format(Locale.ROOT, "%s@%.2f,%.2f,%.2f/%d", f.kind(), at.x(), at.y(), at.z(), f.ticks());
    }

    /** 停服清 */
    public static void clear() {
        FLIGHTS.clear();
    }
}
