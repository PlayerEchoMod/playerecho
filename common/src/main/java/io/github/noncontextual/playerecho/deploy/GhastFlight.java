package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.mech.StandingSite;
import io.github.noncontextual.playerecho.deploy.EntryRides.Rider;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.platform.Hooks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 骑快乐恶魂入场（design/soul_keepers_1220.md）：一只最多坐 4 人，由 0 号乘客按原版视角 + W 键驾驶快乐恶魂沿原版物理飞抵落点上方，
 * 到达后松开 W 悬停、乘客依次下车，最后恶魂自行漂离回收。途中由驾驶位操纵，其余乘客可射击（{@link EntryRides#riding}）；恶魂可被打落，乘客带缓降落地
 */
public final class GhastFlight {
    private static final String TAG = "playerecho_ghast_ride";
    private static final double SIZE = 4, STEP = 2, SIDE = 2.8;
    /** 悬停时脚底离落点的高度：先试最低的，被树或墙挡住再抬高 */
    private static final double[] HOVER = {2, 5, 8};
    private static final double[] REACH = {1, 0.7, 0.4, 0};
    /** 航线往旁边鼓出去多少（占航程的比例）；鼓不出去就直飞 */
    private static final double BOW = 0.3;
    private static final double BEND_REACH_SQ = 25, ARRIVE_REACH_SQ = 9;
    private static final int PAUSE = 8, STEP_OFF = 5, LEAVE_TICKS = 140;
    private static final int SAFE_DROP = 3, SLOW_FALL_TICKS = 100, STALL_TICKS = 100;

    /** 二次曲线：start 出发，朝 bend 拐，停在 hover */
    private record Route(Vec3 start, Vec3 bend, Vec3 hover) {
        double length() {
            return start.distanceTo(bend) + bend.distanceTo(hover);
        }
    }

    private static final class Flight {
        final HappyGhast ghast;
        final List<Rider> riders;
        final Route route;
        final int maxTicks;
        boolean passedBend, fallback;
        double bestDistance = Double.POSITIVE_INFINITY;
        int age, lastProgress, arrived = -1, leaving = -1;

        Vec3 waypoint() { return passedBend ? route.hover : route.bend; }

        boolean stalled() {
            double distance = ghast.position().distanceTo(waypoint());
            if (distance <= bestDistance - 0.5) {
                bestDistance = distance;
                lastProgress = age;
            }
            return age - lastProgress >= STALL_TICKS;
        }

        Flight(HappyGhast ghast, List<Rider> riders, Route route, double speed) {
            this.ghast = ghast;
            this.riders = riders;
            this.route = route;
            this.maxTicks = Math.max(400, (int) Math.ceil(route.length() / Math.max(0.1, speed) * 2.5));
        }
    }

    private static final List<Flight> FLIGHTS = new ArrayList<>();
    private static final Set<UUID> LIVE = new HashSet<>();

    private GhastFlight() {}

    public static void register() {
        Hooks.TICK_END.register(GhastFlight::tick);
        // 停服时没收掉的恶魂随区块或乘客存进了存档：读出来就删
        Hooks.ENTITY_LOAD.register((entity, world) -> {
            if (entity instanceof HappyGhast ghast && ghast.getTags().contains(TAG) && !LIVE.contains(ghast.getUUID())) ghast.discard();
        });
    }

    static boolean riding(ServerPlayer player) {
        return player.getVehicle() instanceof HappyGhast ghast && LIVE.contains(ghast.getUUID());
    }

    /** 0 号驾驶位乘客按原版视角 + W 键驾驶快乐恶魂飞向航点；到达后松手悬停 */
    static void drive(ServerPlayer player) {
        if (!(player.getVehicle() instanceof HappyGhast ghast) || ghast.getControllingPassenger() != player) return;
        for (Flight f : FLIGHTS) {
            if (f.ghast != ghast) continue;
            if (f.arrived >= 0 || f.fallback || f.leaving >= 0) return;
            Vec3 pos = ghast.position();
            Vec3 d = f.waypoint().subtract(pos);
            float yaw = heading(d, player.getYRot());
            float pitch = Mth.clamp((float) Ballistics.pitchTo(d.x, d.y, d.z), -75f, 75f);
            BotInput in = BotInput.of(player);
            in.proposeLook("ghast_pilot", true, yaw, pitch);
            in.proposeMove("ghast_pilot", 1, 0);
            return;
        }
    }

    /** 每只恶魂 ride.riders 人；飞不过来的（室内、洞里）直接落在自己的落点。返回到场人数 */
    static int send(ServerLevel world, Vec3 facing, List<Rider> riders, FactionDefs.GhastRide ride) {
        var rows = new ArrayList<>(riders);
        rows.sort(Comparator.comparingDouble(r -> Math.atan2(r.ground().z - facing.z, r.ground().x - facing.x)));
        int sent = 0, order = 0;
        for (int from = 0; from < rows.size(); from += ride.riders()) {
            var group = new ArrayList<>(rows.subList(from, Math.min(rows.size(), from + ride.riders())));
            sent += fly(world, facing, group, ride, order++);
        }
        return sent;
    }

    private static int fly(ServerLevel world, Vec3 facing, List<Rider> group, FactionDefs.GhastRide ride, int order) {
        Vec3 ground = group.getFirst().ground();
        float yaw = (float) Ballistics.yawTo(facing.x - ground.x, facing.z - ground.z, Ballistics.YawFormat.TELEPORT);
        Route route = route(world, ground, yaw, ride, order % 2 == 0 ? BOW : -BOW);
        HappyGhast ghast = route == null ? null : spawn(world, route, heading(route.bend.subtract(route.start), yaw), ride);
        int sent = 0;
        var aboard = new ArrayList<Rider>();
        for (Rider r : group) {
            Vec3 at = ghast == null ? r.ground() : route.start.add(0, SIZE, 0);
            if (!EntryActions.relocate(r.player(), world, at, yaw)) continue;
            EntryActions.conceal(r.player(), r.unit(), 0);
            EntryActions.leaveStaging(r.player(), r.unit());
            sent++;
            if (ghast == null) continue;
            if (r.player().startRiding(ghast, true, false)) aboard.add(r);
            else EntryRides.place(r, r.ground(), yaw);
        }
        if (ghast == null) return sent;
        if (aboard.isEmpty()) discard(ghast);
        else FLIGHTS.add(new Flight(ghast, aboard, route, ride.speed()));
        return sent;
    }

    /** 先试正后方，再左右让开；同一方向由远到近，最后是正上方。弯的飞不过来就试另一边，再试直的 */
    private static Route route(ServerLevel world, Vec3 ground, float yaw, FactionDefs.GhastRide ride, double bow) {
        for (double lift : HOVER) {
            Vec3 hover = ground.add(0, lift, 0);
            if (!fits(world, hover)) continue;
            for (double reach : REACH) for (int turn : new int[]{0, 45, -45, 90, -90}) {
                Vec3 back = Vec3.directionFromRotation(0, yaw + turn).scale(-ride.distance() * reach);
                Vec3 start = hover.add(back.x, ride.height(), back.z);
                for (double b : reach == 0 ? new double[]{0} : new double[]{bow, -bow, 0}) {
                    // 拐点偏低：先下降再平着滑到落点
                    Vec3 bend = hover.add(back.x / 2 - back.z * b, ride.height() * (b == 0 ? 0.5 : 0.2), back.z / 2 + back.x * b);
                    Route route = new Route(start, bend, hover);
                    if (clear(world, route)) return route;
                }
                if (reach == 0) break;
            }
        }
        return null;
    }

    private static boolean clear(ServerLevel world, Route route) {
        return clear(world, route.start, route.bend) && clear(world, route.bend, route.hover);
    }

    private static boolean clear(ServerLevel world, Vec3 from, Vec3 to) {
        int steps = Math.max(1, (int) Math.ceil(from.distanceTo(to) / STEP));
        for (int i = 0; i < steps; i++) if (!fits(world, from.lerp(to, (double) i / steps))) return false;
        return true;
    }

    private static boolean fits(ServerLevel world, Vec3 feet) {
        AABB box = new AABB(feet.x - SIZE / 2, feet.y, feet.z - SIZE / 2, feet.x + SIZE / 2, feet.y + SIZE + 2, feet.z + SIZE / 2);
        return box.maxY < world.getMaxY() && world.getWorldBorder().isWithinBounds(box)
                && world.hasChunksAt(BlockPos.containing(box.minX, box.minY, box.minZ), BlockPos.containing(box.maxX, box.maxY, box.maxZ))
                && world.noBlockCollision(null, box);
    }

    private static HappyGhast spawn(ServerLevel world, Route route, float yaw, FactionDefs.GhastRide ride) {
        var ghast = new HappyGhast(EntityType.HAPPY_GHAST, world);
        ghast.snapTo(route.start, yaw, 0);
        ghast.setPersistenceRequired();
        ghast.addTag(TAG);
        var harness = BuiltInRegistries.ITEM.getOptional(Identifier.parse(ride.harness())).map(ItemStack::new).orElse(ItemStack.EMPTY);
        ghast.setBodyArmorItem(harness);
        ghast.setDropChance(EquipmentSlot.BODY, 0);
        LIVE.add(ghast.getUUID());
        if (world.addFreshEntity(ghast)) return ghast;
        LIVE.remove(ghast.getUUID());
        return null;
    }

    private static float heading(Vec3 along, float otherwise) {
        return along.horizontalDistanceSqr() < 1e-6 ? otherwise : (float) Ballistics.yawTo(along.x, along.z, Ballistics.YawFormat.TELEPORT);
    }

    private static void tick(MinecraftServer server) {
        FLIGHTS.removeIf(GhastFlight::advance);
    }

    /** 返回 true = 这一趟结束 */
    private static boolean advance(Flight f) {
        HappyGhast ghast = f.ghast;
        f.age++;
        if (ghast.isRemoved() || !ghast.isAlive()) {
            for (Rider r : f.riders)
                if (r.player().isAlive()) r.player().addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, SLOW_FALL_TICKS));
            ghast.ejectPassengers();
            LIVE.remove(ghast.getUUID());
            return true;
        }
        if (f.leaving >= 0) {
            if (++f.leaving > LEAVE_TICKS) {
                discard(ghast);
                return true;
            }
            return false;
        }
        f.riders.removeIf(r -> !EntryRides.aboard(r, ghast));
        if (f.riders.isEmpty()) {
            f.leaving = 0;
            return false;
        }
        if (f.arrived < 0 && !f.fallback) {
            if (!f.passedBend && ghast.position().distanceToSqr(f.route.bend) <= BEND_REACH_SQ) {
                f.passedBend = true;
                f.bestDistance = Double.POSITIVE_INFINITY;
            }
            if (ghast.position().distanceToSqr(f.route.hover) <= ARRIVE_REACH_SQ) f.arrived = f.age;
            else f.fallback = f.age >= f.maxTicks || f.stalled();
        }
        if (f.fallback) unload(f, true);
        else if (f.arrived >= 0) {
            int waited = f.age - f.arrived - PAUSE;
            if (waited >= 0 && waited % STEP_OFF == 0) unload(f, false);
        }
        if (f.riders.isEmpty()) f.leaving = 0;
        return false;
    }

    /** 按当前座次从后往前下车。传送本身会解除骑乘，失败时保留座位重试。 */
    private static void unload(Flight f, boolean groundOnly) {
        var seats = f.ghast.getPassengers();
        f.riders.sort(Comparator.comparingInt(r -> seats.indexOf(r.player())));
        while (!f.riders.isEmpty()) {
            Rider r = f.riders.getLast();
            if (EntryRides.aboard(r, f.ghast)) {
                Vec3 spot = groundOnly ? null : stepOff(f.ghast, r.player(), seats.indexOf(r.player()));
                float yaw = r.player().getYRot();
                if ((spot == null || !EntryRides.place(r, spot, yaw)) && !EntryRides.place(r, r.ground(), yaw)) return;
            }
            f.riders.removeLast();
            if (!groundOnly) return;
        }
    }

    private static Vec3 stepOff(HappyGhast ghast, ServerPlayer player, int seat) {
        var world = (ServerLevel) ghast.level();
        for (int k = 0; k < 4; k++) {
            Vec3 side = ghast.position().add(Vec3.directionFromRotation(0, ghast.getYRot() + 90 * ((seat + k) % 4)).scale(SIDE));
            Vec3 spot = safeStep(world, player, side);
            if (spot != null) return spot;
        }
        return null;
    }

    private static Vec3 safeStep(ServerLevel world, ServerPlayer player, Vec3 side) {
        BlockPos column = BlockPos.containing(side);
        Vec3 spot = new Vec3(column.getX() + 0.5, side.y, column.getZ() + 0.5);
        AABB box = player.getDimensions(net.minecraft.world.entity.Pose.STANDING).makeBoundingBox(spot);
        if (!world.hasChunkAt(column) || !world.getWorldBorder().isWithinBounds(box)
                || box.maxY > world.getMaxY() || !world.noBlockCollision(null, box)) return null;
        BlockPos top = BlockPos.containing(spot.x, box.maxY, spot.z);
        int bottom = Math.max(world.getMinY(), Mth.ceil(spot.y - SAFE_DROP) - 1);
        for (BlockPos floor = top; floor.getY() >= bottom; floor = floor.below()) {
            var state = world.getBlockState(floor);
            if (StandingSite.danger(state)) return null;
            if (state.getCollisionShape(world, floor).isEmpty()) continue;
            Vec3 feet = StandingSite.stand(world, floor, player);
            return feet != null && feet.y <= spot.y && spot.y - feet.y <= SAFE_DROP ? spot : null;
        }
        return null;
    }

    private static void discard(HappyGhast ghast) {
        ghast.ejectPassengers();
        ghast.discard();
        LIVE.remove(ghast.getUUID());
    }

    /** 停服前放下乘客、收掉恶魂 */
    public static void runtimeStopping(MinecraftServer server) {
        for (Flight f : FLIGHTS) {
            unload(f, true);
            discard(f.ghast);
        }
        FLIGHTS.clear();
        LIVE.clear();
    }
}
