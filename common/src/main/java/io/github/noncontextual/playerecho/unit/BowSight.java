package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.perception.PlayerIndex;
import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleFunction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;

/** One tick-bound, lazy view for an actual full-draw release candidate. */
final class BowSight implements DoubleFunction<Snapshot.BowView> {
    private ServerPlayer player;
    private BotUnit unit;
    private LivingEntity target;
    private Vec3 targetAt;
    private ServerLevel world;
    private long tick;
    private boolean visible;
    private Snapshot.BowView cached;

    void bind(Snapshot s, ServerPlayer p, BotUnit u, long now) {
        player = p; unit = u; target = u.target; world = p.level(); tick = now;
        visible = s.target() != null && s.target().visible;
        targetAt = visible ? s.target().pos : null;
        cached = null;
        s.bowLaunchMovement = Vec3.ZERO;
        if (p.isUsingItem() && (p.getUseItem().is(net.minecraft.world.item.Items.BOW)
                || io.github.noncontextual.playerecho.brain.mech.ItemCaps.trident(p.getUseItem()))) {
            var movement = launch(p);
            s.bowLaunchMovement = new Vec3(movement.x, movement.y, movement.z);
        }
        s.bowSight = this;
    }

    /** 原版 Projectile.shootFromRotation 加到箭和三叉戟上的射手移动（弩不加） */
    static net.minecraft.world.phys.Vec3 launch(ServerPlayer p) {
        var mv = p.getKnownMovement();
        return new net.minecraft.world.phys.Vec3(mv.x, p.onGround() ? 0 : mv.y, mv.z);
    }

    @Override public Snapshot.BowView apply(double range) {
        if (player == null || !visible || !WorldScope.same(player, world) || world.getServer().getTickCount() != tick
                || unit.target != target || target == null || !target.isAlive() || !WorldScope.same(target, world)) return Snapshot.BowView.STALE;
        if (cached != null) return cached;
        List<Snapshot.BodyBox> allies = new ArrayList<>();
        Vec3 eye = new Vec3(player.getX(), player.getEyeY(), player.getZ());
        double speed = io.github.noncontextual.playerecho.brain.mech.ItemCaps.trident(player.getUseItem())
                ? io.github.noncontextual.playerecho.brain.core.Ballistics.TRIDENT_THROW_SPEED
                : io.github.noncontextual.playerecho.brain.core.Ballistics.ARROW_SPEED;
        // The index may precede this body's movement; retain its existing two-block query allowance.
        PlayerIndex.query(world, player.getX(), player.getY(), player.getZ(), range + 2, e -> {
            if (!WorldScope.same(e, world) || e == player || e == target || !e.isAlive() || e.isSpectator() || !BotUnit.relations.friendly(player, unit, e) || unit.hostileTo(player, e)) return;
            // 不走 LosCache 的每 tick 视线预算：大乱战里预算早早用完，没射过线的自己人一律算看不见，误伤检查形同虚设（12-01 录像 31% 的箭中自己人）
            if (unit.vision.of(player, e)) allies.add(body(e.getBoundingBox().expandTowards(drift(e, eye, speed))));
        });
        AABB observedTarget = target.getBoundingBox().move(targetAt.x() - target.getX(), targetAt.y() - target.getY(), targetAt.z() - target.getZ());
        var movement = player.getKnownMovement();
        cached = new Snapshot.BowView(true, body(observedTarget), List.copyOf(allies), new Vec3(movement.x, movement.y, movement.z));
        return cached;
    }

    /** 自己人在箭飞到它那儿（加松手那一 tick）之前按看得见的速度走出的位移：贴着目标近战的人会横着走进弹道 */
    private static net.minecraft.world.phys.Vec3 drift(LivingEntity e, Vec3 eye, double speed) {
        var v = e.getKnownMovement().lengthSqr() > 1e-8 ? e.getKnownMovement() : e.getDeltaMovement();
        double ticks = Math.hypot(e.getX() - eye.x(), e.getZ() - eye.z()) / speed + 1;
        return new net.minecraft.world.phys.Vec3(v.x * ticks, e.onGround() ? 0 : v.y * ticks, v.z * ticks);
    }

    private static Snapshot.BodyBox body(AABB b) {
        return new Snapshot.BodyBox(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ);
    }
}
