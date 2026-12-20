package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.move.FlightRoutes;
import io.github.noncontextual.playerecho.input.InputSession;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** W3-8 */
public class CorridorGameTests {
    private static final Map<UUID, int[]> HITS = new ConcurrentHashMap<>();
    private static boolean registered;
    /** the test box sits under terrain (MOTION_BLOCKING top = box y + 65 on 11-21): the field is built H above it, under open sky, so the heightmap corridor is real */
    static final int H = 200;

    private static void register() {
        if (registered) return;
        registered = true;
        ServerLivingEntityEvents.AFTER_DAMAGE.register((victim, source, base, taken, blocked) -> {
            int[] n = HITS.get(victim.getUUID());
            if (n != null && source.is(DamageTypes.FLY_INTO_WALL)) {
                n[0]++; n[1] += Math.round(taken);
                SoldierGameTests.log("W3-WALL hit %s at=%s vel=%s taken=%.1f", victim.getName().getString(), victim.position(), victim.getDeltaMovement(), taken);
            }
        });
    }

    /**
     * W3-8 repro (replay rows2 r1 / r2): 68-block follow flight over flat ground, a 1-high kerb 10.5 blocks before the landing and a 20-high face
     * 6 blocks behind it. On 11-21 base the landing glide starts only at the approach point (16 out, 6 up) at cruise speed and overshoots into the face.
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_w3_wall_hedge", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1300)
    public void followFlightLandsShortOfAFaceBehindTheLeader(GameTestHelper ctx) {
        register();
        int[] phase = {0}, start = {0}, frames = {0}, stable = {0}, mine = new int[2];
        Vec3[] touchdown = {null};
        long[] reads = {0}, columns = {0};
        Vec3[] previous = {null};
        String[] route = {null};
        boolean oldTerrain = LeaderArmy.nul().terrain;
        LeaderPanelGameTests.run(ctx, "gt_w3_wall_hedge", (leader, tick) -> {
            try {
                var world = ctx.getLevel(); var server = world.getServer();
                Vec3 destination = ctx.absoluteVec(new Vec3(73.5, 1 + H, 40.5));
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    for (int x = 0; x < 80; x++) for (int z = 0; z < 80; z++) ctx.setBlock(new BlockPos(x, H, z), Blocks.STONE);
                    // 1-high kerb 10.5 before the landing (replay: most cruise hits are 0-2 block obstacles)
                    for (int z = 0; z < 80; z++) ctx.setBlock(new BlockPos(63, 1 + H, z), Blocks.STONE_BRICKS);
                    // building face 6 behind the landing (11-21 base: the landing glide from the approach point overshoots into it at hv 1.4, 9 hp, n = 2 / 2)
                    for (int z = 0; z < 80; z++) for (int y = 1; y <= 20; y++) ctx.setBlock(new BlockPos(79, y + H, z), Blocks.STONE_BRICKS);
                    LeaderArmy.nul().terrain = false;
                    if (Boolean.getBoolean("playerecho.debug")) InputSession.debug = true;
                    leader.teleportTo(world, destination.x, destination.y, destination.z, java.util.Set.of(), 90, 0, false);
                    ctx.assertTrue(GtFixtures.troop(world, ctx.absoluteVec(new Vec3(5.5, 1 + H, 40.5)), -90,
                            TroopFixture.COMMANDER, leader.getUUID(), false), "spawn real following unit");
                    phase[0] = 1; return false;
                }
                if (leader.position().distanceToSqr(destination) > .0001) leader.snapTo(destination);
                var unit = NullArmy.units().values().stream().filter(u -> leader.getUUID().equals(u.owner)).findFirst().orElse(null);
                if (unit == null) return false;
                var player = server.getPlayerList().getPlayer(unit.id);
                if (player == null) return false;
                if (phase[0] == 1) {
                    player.getInventory().clearContent();
                    player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                    player.getInventory().setItem(2, new ItemStack(Items.ELYTRA));
                    player.getInventory().setItem(3, new ItemStack(Items.FIREWORK_ROCKET, 64));
                    player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                    for (String atom : new String[]{"glide", "firework", "quickSwap", "armorSwap"}) unit.habits.profile().override("tier." + atom, 3);
                    unit.habits.profile().override("travel.preferFlight", 1000); unit.habits.profile().override("route.ELYTRA", 1000);
                    unit.habits.profile().override("travel.windLaunch", 0);
                    unit.habits.profile().override("idle.style", "stand");
                    HITS.put(player.getUUID(), mine);
                    start[0] = tick; previous[0] = player.position(); phase[0] = 2; return false;
                }
                ctx.assertTrue(player.isAlive(), "flight must not kill its unit");
                previous[0] = player.position();
                var lift = BrainProbe.of(unit).legacy("shadow.mace.lift", io.github.noncontextual.playerecho.brain.skill.mace.FollowLift.class);
                if (player.isFallFlying()) {
                    if (frames[0] == 0) { reads[0] = FlightRoutes.cellReads; columns[0] = FlightRoutes.corridorColumns; }
                    frames[0]++;
                }
                var snap = BrainProbe.of(unit).legacy("shadow.mace.snap", io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                if (route[0] == null && lift.active() && !snap.lift.route.isEmpty()) {
                    route[0] = snap.lift.route.stream().map(v -> String.format(java.util.Locale.ROOT, "(%.1f %.1f %.1f)",
                            ctx.relativeVec(new Vec3(v.x(), v.y(), v.z())).x, v.y() - ctx.absoluteVec(Vec3.ZERO).y - H, ctx.relativeVec(new Vec3(v.x(), v.y(), v.z())).z)).toList().toString();
                    var plan = snap.lift.plan;
                    SoldierGameTests.log("W3-WALL route %s plan=%s", route[0], plan == null ? null : plan.clearance() + " floors=" + plan.floors().stream()
                            .map(f -> java.util.Arrays.stream(f).mapToObj(v -> String.valueOf(Math.round(v - ctx.absoluteVec(Vec3.ZERO).y - H))).toList().toString()).toList()
                            + " top@(30,39)=" + (world.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, (int) Math.floor(ctx.absoluteVec(new Vec3(30, 0, 39)).x),
                            (int) Math.floor(ctx.absoluteVec(new Vec3(30, 0, 39)).z)) - ctx.absoluteVec(Vec3.ZERO).y - H));
                }
                int elapsed = tick - start[0];
                if (elapsed % 10 == 0 || player.isFallFlying() && elapsed % 2 == 0) SoldierGameTests.log("W3-WALL t=%d at=%s vel=%s pitch=%.0f glide=%s lift=%s fact=%s clear=%s plan=%s hits=%d why=%s", elapsed,
                        ctx.relativeVec(player.position()).subtract(0, H, 0), player.getDeltaMovement(), player.getXRot(), player.isFallFlying(), lift.state(), snap.lift.planFact, snap.lift.routeClear,
                        lift.flownPlan() != null, mine[0], unit.nav().flightPlanWhy());
                double distance = Math.hypot(player.getX() - destination.x, player.getZ() - destination.z);
                if (touchdown[0] == null && frames[0] > 10 && player.onGround()) {
                    touchdown[0] = ctx.relativeVec(player.position()).subtract(0, H, 0);
                    SoldierGameTests.log("W3-WALL touchdown %s dist=%.1f", touchdown[0], distance);
                }
                boolean landed = frames[0] > 10 && player.onGround() && !player.isFallFlying() && !lift.active() && Math.abs(player.getY() - destination.y) < .6 && distance < 7;
                stable[0] = landed ? stable[0] + 1 : 0;
                if (stable[0] >= 20 || elapsed >= 1000) {
                    long cells = FlightRoutes.cellReads - reads[0], cols = FlightRoutes.corridorColumns - columns[0];
                    SoldierGameTests.log("W3-WALL result arrived=%s touchdown=%s t=%d glideTicks=%d wallHits=%d wallHp=%d cellReads=%d (%.0f / s gliding) corridorColumns=%d route=%s",
                            stable[0] >= 20, touchdown[0], elapsed, frames[0], mine[0], mine[1], cells, frames[0] == 0 ? 0 : cells * 20.0 / frames[0], cols, route[0]);
                    ctx.assertTrue(frames[0] > 10, "the unit must actually fly: glide frames " + frames[0]);
                    ctx.assertTrue(mine[0] == 0, "fly_into_wall hits " + mine[0] + " (" + mine[1] + " hp)");
                    ctx.assertTrue(touchdown[0] != null && Math.abs(touchdown[0].y - 1) < .6 && Math.hypot(touchdown[0].x - 73.5, touchdown[0].z - 40.5) < 7,
                            "first touchdown by the leader on the field, not on / short of the kerb: " + touchdown[0]);
                    ctx.assertTrue(stable[0] >= 20, "did not land by the leader: dist=" + Math.round(distance) + " lift=" + lift.state());
                    LeaderArmy.nul().terrain = oldTerrain;
                    return true;
                }
                return false;
            } catch (RuntimeException error) { LeaderArmy.nul().terrain = oldTerrain; throw error; }
        });
    }
}
