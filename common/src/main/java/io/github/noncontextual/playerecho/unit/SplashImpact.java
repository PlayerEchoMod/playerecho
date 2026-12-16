package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ThrowablePotionItem;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.WeakHashMap;

/** pvp_skills_0806 §1 */
public final class SplashImpact {
    private static final WeakHashMap<ServerPlayer, Forecast[]> FORECASTS = new WeakHashMap<>();
    private static final ArrayDeque<Request> PENDING = new ArrayDeque<>();
    private static final int PLANS_PER_TICK = 6;
    private record Request(WeakReference<ServerPlayer> player, Forecast forecast, boolean up) {}

    private static final class Forecast {
        long tick = Long.MIN_VALUE;
        boolean reachable, queued;
        net.minecraft.world.phys.Vec3 pos;
    }

    private SplashImpact() {}

    public static boolean canUse(ServerPlayer player, ItemStack stack) {
        if (!stack.is(Items.SPLASH_POTION) || !player.isInWater()) return true;
        if (SnapshotBuilder.buffPotion(stack) < 0 && !CeremonyItems.invisibilitySplash(stack)) return true;
        return reaches(player, player.getXRot());
    }

    static synchronized boolean canPlan(ServerPlayer player, boolean up, long tick, Vec3 pos) {
        var f = FORECASTS.computeIfAbsent(player, ignored -> new Forecast[]{new Forecast(), new Forecast()})[up ? 1 : 0];
        boolean nearby = f.pos != null && f.pos.distanceToSqr(pos.x(), pos.y(), pos.z()) < 0.25;
        if ((!nearby || tick - f.tick >= 8) && !f.queued) {
            f.queued = true;
            PENDING.addLast(new Request(new WeakReference<>(player), f, up));
        }
        return nearby && f.reachable;
    }

    public static synchronized void flush(MinecraftServer server) {
        for (int i = 0; i < PLANS_PER_TICK && !PENDING.isEmpty(); i++) {
            Request request = PENDING.removeFirst();
            Forecast f = request.forecast();
            f.queued = false;
            var player = request.player().get();
            if (player == null || player.isRemoved() || player.level().getServer() != server) continue;
            f.tick = server.getTickCount();
            f.pos = player.position();
            f.reachable = player.isInWater() && reaches(player, request.up() ? -90 : 90);
        }
    }

    private static boolean reaches(ServerPlayer player, float angle) {
        var world = player.level();
        net.minecraft.world.phys.Vec3 pos = player.getEyePosition().add(0, -0.1, 0);
        double pitch = Math.toRadians(angle), yaw = Math.toRadians(player.getYRot());
        double horizontal = Math.cos(pitch);
        net.minecraft.world.phys.Vec3 movement = player.getKnownMovement();
        net.minecraft.world.phys.Vec3 velocity = new net.minecraft.world.phys.Vec3(-Math.sin(yaw) * horizontal, -Math.sin(pitch - Math.toRadians(20)), Math.cos(yaw) * horizontal)
                .normalize().scale(ThrowablePotionItem.PROJECTILE_SHOOT_POWER).add(movement.x, player.onGround() ? 0 : movement.y, movement.z);
        AABB self = player.getBoundingBox();
        AABB area = self.inflate(5, 6, 5);
        var entities = world.getEntities(player, area.inflate(1), e -> e.canBeHitByProjectile() && e.getRootVehicle() != player.getRootVehicle());
        boolean leftOwner = false;
        for (int age = 0; age < 48; age++) {
            BlockPos cell = BlockPos.containing(pos);
            var fluid = world.getFluidState(cell);
            boolean wet = fluid.is(FluidTags.WATER) && pos.y < cell.getY() + fluid.getHeight(world, cell);
            velocity = velocity.add(0, -0.05, 0).scale(wet ? 0.8 : 0.99);
            net.minecraft.world.phys.Vec3 end = pos.add(velocity);
            var block = world.clip(new ClipContext(pos, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            net.minecraft.world.phys.Vec3 impact = block.getType() == HitResult.Type.BLOCK ? block.getLocation() : null;
            net.minecraft.world.phys.Vec3 limit = impact == null ? end : impact;
            double margin = Math.clamp((age - 2) / 20.0, 0, 0.3);
            for (Entity e : entities) {
                net.minecraft.world.phys.Vec3 hit = intersection(e.getBoundingBox().inflate(margin), pos, limit);
                if (hit != null) impact = limit = hit;
            }
            AABB bottle = EntityType.SPLASH_POTION.getDimensions().makeBoundingBox(pos);
            if (leftOwner) {
                net.minecraft.world.phys.Vec3 hit = intersection(self.inflate(margin), pos, limit);
                if (hit != null) return true;
            }
            if (impact != null) {
                AABB splash = EntityType.SPLASH_POTION.getDimensions().makeBoundingBox(impact);
                return splash.inflate(4, 2, 4).intersects(self) && splash.distanceToSqr(self.inflate(margin)) < 16;
            }
            leftOwner |= !bottle.expandTowards(velocity).inflate(1).intersects(self);
            if (!area.contains(end) || end.y + EntityType.SPLASH_POTION.getHeight() + 2 <= self.minY && velocity.y <= 0) return false;
            pos = end;
        }
        return false;
    }

    private static net.minecraft.world.phys.Vec3 intersection(AABB box, net.minecraft.world.phys.Vec3 from, net.minecraft.world.phys.Vec3 to) {
        return box.contains(from) ? from : box.clip(from, to).orElse(null);
    }

    /** 停服清（RuntimeState，AG1128 R6 S-T1） */
    public static void clear() {
        FORECASTS.clear();
        PENDING.clear();
    }
}
