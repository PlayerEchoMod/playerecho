package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.move.FlightRoutes;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import com.google.gson.JsonElement;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * AC-FLIGHT-BRIDGE-1（作者 2026-11-17「让他的优先度高于搭路，甚至十格都搭路」）：默认 NULL 指挥官（默认 kit 带鞘翅 + 烟花 + 末地石，travel.preferFlight 0）
 * 跟随首领，中间隔一道 10 格宽、13 格深的沟，首领在对岸同一层。带翼的飞过去、沟里不放一块；拿掉鞘翅的对照搭过去或扔珍珠过去（11-21，§9-6），不滑翔。地形权限开着。
 * 另一项：对岸低 3 格、沟 4 格宽，从沟沿不放烟花滑过去
 */
public class BridgeFlightGameTests {
    /** 沟：x GAP_X0..GAP_X1（相对坐标），整条 z，y −12..0 挖空 */
    static final int GAP_X0 = 12, GAP_X1 = 21;

    @GameTest(environment = "fakesoldiers-gametest:ac_flight_bridge_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000)
    public void ac_flight_bridge_1_flies_over_a_ten_block_gap(GameTestHelper ctx) { run(ctx, true, 0); }

    /** 对岸低 3 格、坑 4 格宽：不放烟花滑过去（纯滑翔航线） */
    @GameTest(environment = "fakesoldiers-gametest:ac_flight_bridge_1_downhill", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000)
    public void ac_flight_bridge_1_glides_down_without_rockets(GameTestHelper ctx) { run(ctx, true, 3); }

    @GameTest(environment = "fakesoldiers-gametest:ac_flight_bridge_1_no_wings", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1300)
    public void ac_flight_bridge_1_without_wings_still_bridges(GameTestHelper ctx) { run(ctx, false, 0); }

    private static void run(GameTestHelper ctx, boolean wings, int drop) {
        boolean oldTerrain = LeaderArmy.nul().terrain;
        Long oldSeed = BotUnit.testSeed;
        JsonElement oldOverride = WorldState.root().has(KitStore.KEY) ? WorldState.root().get(KitStore.KEY).deepCopy() : null;
        JsonElement oldEra = WorldState.root().has(LeaderArmy.PRESET_KEY) ? WorldState.root().get(LeaderArmy.PRESET_KEY).deepCopy() : null;
        Runnable restore = () -> {
            LeaderArmy.nul().terrain = oldTerrain; BotUnit.testSeed = oldSeed;
            if (oldOverride == null) WorldState.root().remove(KitStore.KEY); else WorldState.root().add(KitStore.KEY, oldOverride);
            if (oldEra == null) WorldState.root().remove(LeaderArmy.PRESET_KEY); else WorldState.root().add(LeaderArmy.PRESET_KEY, oldEra);
        };
        int[] phase = {0}, start = {0}, glide = {0}, stable = {0}, usedAt = {0}, rocketAt = {0}, flyFrom = {-1}, flyTo = {-1}, tpAt = {0};
        double[] apex = {Double.NEGATIVE_INFINITY}, beyond = {Double.NEGATIVE_INFINITY}, minHp = {Double.POSITIVE_INFINITY};
        String[] name = {null};
        Vec3[] previous = {null};
        String tag = !wings ? "no_wings" : drop > 0 ? "downhill" : "wings";
        LeaderPanelGameTests.run(ctx, "gt_bridge_fly_" + tag, (leader, tick) -> {
            try {
                var world = ctx.getLevel(); var server = world.getServer();
                Vec3 dest = ctx.absoluteVec(new Vec3(drop > 0 ? GAP_X0 + 7.5 : GAP_X1 + 5.5, 1 - drop, 40.5));
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    SoldierGameTests.arena(ctx, 42);
                    int far = drop > 0 ? GAP_X0 + 3 : GAP_X1;
                    for (int x = GAP_X0; x <= far; x++) for (int z = 0; z < 80; z++) for (int y = -12; y <= 0; y++)
                        world.setBlock(ctx.absolutePos(new BlockPos(x, y, z)), Blocks.AIR.defaultBlockState(), 3);
                    if (drop > 0) for (int x = far + 1; x < 80; x++) for (int z = 0; z < 80; z++) for (int y = -drop; y <= 0; y++)
                        world.setBlock(ctx.absolutePos(new BlockPos(x, y, z)), (y == -drop ? Blocks.STONE : Blocks.AIR).defaultBlockState(), 3);
                    KitStore.removeOverride(WorldState.root(), "troop:null_commander.spoke"); WorldState.root().remove(LeaderArmy.PRESET_KEY);
                    LeaderArmy.nul().terrain = true;
                    BotUnit.testSeed = 11171711L;
                    leader.teleportTo(world, dest.x, dest.y, dest.z, java.util.Set.of(), 90, 0, false);
                    var random = GlobalRng.get();
                    GlobalRng.set(Rng.seeded(11171711L));
                    try {
                        ctx.assertTrue(GtFixtures.troop(world, ctx.absoluteVec(new Vec3(GAP_X0 - 5.5, 1, 40.5)), -90,
                                TroopFixture.COMMANDER, leader.getUUID(), false), "spawn the real default NULL commander");
                    } finally { GlobalRng.set(random); }
                    name[0] = BotSpawning.lastSpawned; phase[0] = 1; return false;
                }
                if (leader.position().distanceToSqr(dest) > 1e-4) leader.snapTo(dest);
                var actor = server.getPlayerList().getPlayerByName(name[0]); var unit = NullArmy.units().get(name[0]);
                if (actor == null || unit == null) return false;
                if (phase[0] == 1) {
                    if (wings) {
                        ctx.assertTrue(actor.getInventory().countItem(Items.ELYTRA) > 0 && actor.getInventory().countItem(Items.FIREWORK_ROCKET) > 0, "default commander kit carries wings and rockets");
                    } else for (int i = 0; i < actor.getInventory().getContainerSize(); i++)
                        if (actor.getInventory().getItem(i).is(Items.ELYTRA)) actor.getInventory().setItem(i, ItemStack.EMPTY);
                    ctx.assertTrue(actor.getInventory().countItem(Items.END_STONE) >= 16, "default kit has bridge material");
                    for (String atom : new String[]{"glide", "firework"}) unit.habits.profile().override("tier." + atom, 3);
                    unit.habits.profile().override("travel.windLaunch", 0);
                    unit.habits.profile().override("idle.style", "stand");
                    ctx.assertTrue(unit.habits.profile().num("travel.preferFlight", 0) <= 0, "an ordinary commander: no flight preference");
                    var result = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "order", "follow").at("all"));
                    ctx.assertTrue(result.ok(), "follow order accepted: " + result.text());
                    usedAt[0] = used(actor, Items.END_STONE); rocketAt[0] = used(actor, Items.FIREWORK_ROCKET);
                    tpAt[0] = io.github.noncontextual.playerecho.brain.perception.PearlTeleports.count(unit.id);
                    if (Boolean.getBoolean("playerecho.debug")) InputSession.debug = true;
                    previous[0] = actor.position(); start[0] = tick; phase[0] = 2; return false;
                }
                int elapsed = tick - start[0];
                ctx.assertTrue(actor.isAlive(), "the unit must survive");
                // 末影珍珠的原版传送不算瞬移（作者 11-20 movement_fit_o11 §9-6：珍珠是正当的赶路手段）
                int pearlTps = io.github.noncontextual.playerecho.brain.perception.PearlTeleports.count(unit.id) - tpAt[0];
                ctx.assertTrue(previous[0].distanceTo(actor.position()) < 6 || pearlTps > 0, "native continuous movement only");
                previous[0] = actor.position();
                if (actor.isFallFlying()) glide[0]++;
                // 测量（作者 11-17 录像对照）：开翼后离地到再着地的 tick、在空中最远冲过首领多少格（沿 +x）、最低血量（含吸收）
                if (!actor.onGround() && flyFrom[0] < 0 && glide[0] > 0) flyFrom[0] = elapsed;
                if (flyFrom[0] >= 0 && flyTo[0] < 0 && actor.onGround()) flyTo[0] = elapsed;
                if (!actor.onGround()) beyond[0] = Math.max(beyond[0], ctx.relativeVec(actor.position()).x - ctx.relativeVec(dest).x);
                minHp[0] = Math.min(minHp[0], actor.getHealth() + actor.getAbsorptionAmount());
                int placed = gapBlocks(ctx, drop > 0 ? GAP_X0 + 3 : GAP_X1), rockets = used(actor, Items.FIREWORK_ROCKET) - rocketAt[0];
                Vec3 rel = ctx.relativeVec(actor.position());
                apex[0] = Math.max(apex[0], rel.y);
                if (elapsed % 20 == 0) {
                    var pack = BrainProbe.of(unit).legacy("shadow.mace", MacePack.class);
                    SoldierGameTests.log("AC-FLIGHT-BRIDGE-1 %s t=%d at=%s glide=%d gapBlocks=%d rockets=%d lift=%s nav=%s builds=%s why=%s",
                            tag, elapsed, rel, glide[0], placed, rockets, pack.lift.state(), unit.nav().stepDebug(), unit.nav().pathBuilds(server.getTickCount()),
                            unit.nav().flightPlanWhy());
                }
                if (wings) ctx.assertTrue(placed == 0, "with wings the gap must not be bridged: " + placed + " blocks at t=" + elapsed);
                boolean across = rel.x > (drop > 0 ? GAP_X0 + 4 : GAP_X1 + 1) && actor.onGround() && !actor.isFallFlying() && Math.abs(rel.y - (1 - drop)) < .6;
                stable[0] = across ? stable[0] + 1 : 0;
                if (stable[0] >= 20) {
                    if (drop > 0) ctx.assertTrue(rockets == 0, "downhill within glide reach: no rocket, used " + rockets);
                    // 作者 2026-11-17 下午：同层短坑是低弧线（改前一发三级烟花竖直冲到约 50 格高）；起飞面脚高 1
                    if (wings && drop == 0) ctx.assertTrue(apex[0] - 1 <= 10, "same-level 10-block gap: apex " + (apex[0] - 1) + " above the take-off floor");
                    if (wings) ctx.assertTrue(glide[0] > 5, "crossed by real flight: glide frames " + glide[0]);
                    // 没翼：搭过去或扔珍珠过去都行，不滑翔（11-21：原「必须搭」作废——作者 11-20 §9-6 珍珠进同一效用，过沟扔不扔由选路定）
                    else ctx.assertTrue((placed > 0 || pearlTps > 0) && glide[0] == 0, "without wings it bridges or pearls across: placed=" + placed + " pearlTeleports=" + pearlTps + " glide=" + glide[0]);
                    SoldierGameTests.log("AC-FLIGHT-BRIDGE-1 PASS %s t=%d glide=%d gapBlocks=%d rockets=%d pearlTeleports=%d endStoneUsed=%d apexAboveStart=%.1f beyondLeader=%.1f flight=%d..%d minHp=%.1f", tag, elapsed, glide[0], placed, rockets, pearlTps,
                            used(actor, Items.END_STONE) - usedAt[0], apex[0] - 1, beyond[0], flyFrom[0], flyTo[0], minHp[0]);
                    restore.run(); return true;
                }
                ctx.assertTrue(elapsed < (wings ? 900 : 1200), "did not cross: at=" + rel + " glide=" + glide[0] + " gapBlocks=" + placed);
                return false;
            } catch (RuntimeException ex) { restore.run(); throw ex; }
        });
    }

    // ---------------- AC-FLIGHT-BRIDGE-2（作者 2026-11-17 下午 Flashback 回放 Case A / B，「很近的距离鞘翅都不用」） ----------------

    /** Case A（10_39_30）：站在高处（y H）的地面上，坑沿是一道泥砖墙 + 地毯的栏杆（x 11），坑 20 深，首领在 26 格外、低 6 格的台子上 */
    @GameTest(environment = "fakesoldiers-gametest:ac_flight_bridge_2_railing", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000)
    public void ac_flight_bridge_2_railing_over_a_deep_pit(GameTestHelper ctx) {
        scene(ctx, "railing", c -> {
            for (int x = 0; x <= 11; x++) for (int z = 0; z < 80; z++) set(c, x, H, z, Blocks.STONE);
            for (int x = 34; x < 80; x++) for (int z = 0; z < 80; z++) set(c, x, H - 6, z, Blocks.STONE);
            for (int z = 0; z < 80; z++) { set(c, 11, H + 1, z, Blocks.MUD_BRICK_WALL); set(c, 11, H + 2, z, Blocks.WHITE_CARPET); }
        }, new Vec3(9.6, H + 1, 40.5), new Vec3(35.6, H - 5, 40.5), true, true,
                rel -> rel.x >= 34 && Math.abs(rel.y - (H - 5)) < .6, new int[]{12, 33, 1, H + 2}, 2, 10);
    }

    /** Case B（10_41_13）：1 格宽的台沿（x 10，高处 y H），西边一堵墙、头顶 11 格一层檐，东边往下 20 格才到场地底；首领在 14 格外、低 6 格的台子上；地形权限关（地面无路） */
    @GameTest(environment = "fakesoldiers-gametest:ac_flight_bridge_2_ledge", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000)
    public void ac_flight_bridge_2_ledge_over_void(GameTestHelper ctx) {
        scene(ctx, "ledge", c -> {
            for (int z = 25; z <= 55; z++) {
                set(c, 10, H, z, Blocks.STONE);
                for (int y = H; y <= H + 12; y++) set(c, 9, y, z, Blocks.STONE);
                for (int x = 8; x <= 12; x++) set(c, x, H + 12, z, Blocks.STONE);
            }
            for (int x = 22; x <= 30; x++) for (int z = 35; z <= 46; z++) set(c, x, H - 6, z, Blocks.STONE);
        }, new Vec3(10.5, H + 1, 40.5), new Vec3(24.5, H - 5, 40.5), true, false,
                rel -> rel.x >= 22 && rel.x <= 31 && Math.abs(rel.y - (H - 5)) < .6, new int[]{11, 21, 1, H + 2}, 0, 10);
    }

    /** 往下 12 格的坑（高处起飞、坑 20 深，对岸低 7 格）、身上一发烟花都没有、末影珍珠也拿掉（不让下高处的珍珠先跳）：从坑沿纯滑翔过去（改前 FollowLift.method 要烟花，没烟花根本不起飞） */
    @GameTest(environment = "fakesoldiers-gametest:ac_flight_bridge_2_no_rockets", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000)
    public void ac_flight_bridge_2_downhill_without_rockets(GameTestHelper ctx) {
        scene(ctx, "no_rockets", c -> {
            for (int x = 0; x < GAP_X0; x++) for (int z = 0; z < 80; z++) set(c, x, H, z, Blocks.STONE);
            for (int x = GAP_X0 + 11; x < 80; x++) for (int z = 0; z < 80; z++) set(c, x, H - 7, z, Blocks.STONE);
        }, new Vec3(GAP_X0 - 5.5, H + 1, 40.5), new Vec3(GAP_X0 + 14.5, H - 6, 40.5), false, true,
                rel -> rel.x >= GAP_X0 + 11 && Math.abs(rel.y - (H - 6)) < .6, new int[]{GAP_X0, GAP_X0 + 10, 1, H + 2}, 0, 10);
    }

    /** AC-FLIGHT-BRIDGE-2 的场景在场地里架高 H 格（测试结构底在世界底附近，往下挖 6 格就出了世界，11-17 第一版的「20 深坑」其实只有 5 格到基岩） */
    static final int H = 20;

    private static void set(GameTestHelper ctx, int x, int y, int z, net.minecraft.world.level.block.Block b) {
        ctx.getLevel().setBlock(ctx.absolutePos(new BlockPos(x, y, z)), b.defaultBlockState(), 3);
    }

    private static void dig(GameTestHelper ctx, int x0, int x1, int z0, int z1, int y0, int y1) {
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) for (int y = y0; y <= y1; y++) set(ctx, x, y, z, Blocks.AIR);
    }

    /**
     * 一个场景：默认 NULL 指挥官（preferFlight 0）跟随站在 leaderAt 的首领。rockets = 身上留不留烟花；terrain = 地形权限（关 = 地面无路）；
     * voidBox = 不许出现放下的方块的那片（x0, x1, y0, y1；z 20..60）；rocketsMax 最多用几发；apexMax 最高点最多高出起飞面几格。
     * 在 there 上站稳 20 tick 算过；日志记用了几发、最高点、最低血量
     */
    private static void scene(GameTestHelper ctx, String tag, java.util.function.Consumer<GameTestHelper> build, Vec3 botAt, Vec3 leaderAt, boolean rockets,
            boolean terrain, java.util.function.Predicate<Vec3> there, int[] voidBox, int rocketsMax, double apexMax) {
        boolean oldTerrain = LeaderArmy.nul().terrain;
        Long oldSeed = BotUnit.testSeed;
        JsonElement oldOverride = WorldState.root().has(KitStore.KEY) ? WorldState.root().get(KitStore.KEY).deepCopy() : null;
        JsonElement oldEra = WorldState.root().has(LeaderArmy.PRESET_KEY) ? WorldState.root().get(LeaderArmy.PRESET_KEY).deepCopy() : null;
        Runnable restore = () -> {
            LeaderArmy.nul().terrain = oldTerrain; BotUnit.testSeed = oldSeed;
            if (oldOverride == null) WorldState.root().remove(KitStore.KEY); else WorldState.root().add(KitStore.KEY, oldOverride);
            if (oldEra == null) WorldState.root().remove(LeaderArmy.PRESET_KEY); else WorldState.root().add(LeaderArmy.PRESET_KEY, oldEra);
        };
        int[] phase = {0}, start = {0}, glide = {0}, stable = {0}, rocketAt = {0};
        double[] apex = {Double.NEGATIVE_INFINITY}, minHp = {Double.POSITIVE_INFINITY};
        String[] name = {null};
        Vec3[] previous = {null};
        LeaderPanelGameTests.run(ctx, "gt_bridge2_" + tag, (leader, tick) -> {
            try {
                var world = ctx.getLevel(); var server = world.getServer();
                Vec3 dest = ctx.absoluteVec(leaderAt);
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    SoldierGameTests.arena(ctx, 42);
                    build.accept(ctx);
                    KitStore.removeOverride(WorldState.root(), "troop:null_commander.spoke"); WorldState.root().remove(LeaderArmy.PRESET_KEY);
                    LeaderArmy.nul().terrain = terrain;
                    BotUnit.testSeed = 11171711L;
                    leader.teleportTo(world, dest.x, dest.y, dest.z, java.util.Set.of(), 90, 0, false);
                    var random = GlobalRng.get();
                    GlobalRng.set(Rng.seeded(11171711L));
                    try {
                        ctx.assertTrue(GtFixtures.troop(world, ctx.absoluteVec(botAt), -90,
                                TroopFixture.COMMANDER, leader.getUUID(), false), "spawn the real default NULL commander");
                    } finally { GlobalRng.set(random); }
                    name[0] = BotSpawning.lastSpawned; phase[0] = 1; return false;
                }
                if (leader.position().distanceToSqr(dest) > 1e-4) leader.snapTo(dest);
                var actor = server.getPlayerList().getPlayerByName(name[0]); var unit = NullArmy.units().get(name[0]);
                if (actor == null || unit == null) return false;
                if (phase[0] == 1) {
                    ctx.assertTrue(actor.getInventory().countItem(Items.ELYTRA) > 0, "default commander kit carries wings");
                    if (!rockets) {
                        for (int i = 0; i < actor.getInventory().getContainerSize(); i++)
                            if (actor.getInventory().getItem(i).is(Items.FIREWORK_ROCKET)) actor.getInventory().setItem(i, ItemStack.EMPTY);
                        for (int i = 0; i < actor.getInventory().getContainerSize(); i++)
                            if (actor.getInventory().getItem(i).is(Items.ENDER_PEARL)) actor.getInventory().setItem(i, ItemStack.EMPTY);
                        ctx.assertTrue(actor.getInventory().countItem(Items.FIREWORK_ROCKET) == 0, "no rockets at all");
                    }
                    for (String atom : new String[]{"glide", "firework"}) unit.habits.profile().override("tier." + atom, 3);
                    unit.habits.profile().override("travel.windLaunch", 0);
                    unit.habits.profile().override("idle.style", "stand");
                    ctx.assertTrue(unit.habits.profile().num("travel.preferFlight", 0) <= 0, "an ordinary commander: no flight preference");
                    var result = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "order", "follow").at("all"));
                    ctx.assertTrue(result.ok(), "follow order accepted: " + result.text());
                    rocketAt[0] = used(actor, Items.FIREWORK_ROCKET);
                    // -PgtDebug：本场景的 [lift] / [nav] 行（GlobalSwitches 每批还原 InputSession.debug）
                    if (Boolean.getBoolean("playerecho.debug")) InputSession.debug = true;
                    previous[0] = actor.position(); start[0] = tick; phase[0] = 2; return false;
                }
                int elapsed = tick - start[0];
                ctx.assertTrue(actor.isAlive(), "the unit must survive");
                ctx.assertTrue(previous[0].distanceTo(actor.position()) < 6, "native continuous movement only: moved " + previous[0].distanceTo(actor.position()));
                previous[0] = actor.position();
                if (actor.isFallFlying()) glide[0]++;
                minHp[0] = Math.min(minHp[0], actor.getHealth());
                Vec3 rel = ctx.relativeVec(actor.position());
                apex[0] = Math.max(apex[0], rel.y);
                int placed = 0;
                for (int x = voidBox[0]; x <= voidBox[1]; x++) for (int z = 20; z <= 60; z++) for (int y = voidBox[2]; y <= voidBox[3]; y++) {
                    var b = world.getBlockState(ctx.absolutePos(new BlockPos(x, y, z)));
                    if (!b.isAir() && !b.is(Blocks.STONE) && !b.is(Blocks.MUD_BRICK_WALL) && !b.is(Blocks.WHITE_CARPET)) placed++;
                }
                int fired = used(actor, Items.FIREWORK_ROCKET) - rocketAt[0];
                if (InputSession.debug && "hop".equals(System.getProperty("playerecho.bf2trace", "hop")) && actor.onGround() && !"idle".equals(BrainProbe.of(unit).legacy("shadow.mace", MacePack.class).lift.state())) {
                    var in = BotInput.of(actor);
                    SoldierGameTests.log("AC-FLIGHT-BRIDGE-2 %s trace t=%d rel=%s fwd=%d jump=%s sneak=%s(%s) screen=%s moveBy=%s leg=%s vel=%s", tag, elapsed, rel, in.forward, in.jump,
                            in.sneak, actor.isShiftKeyDown(), actor.containerMenu != actor.inventoryMenu, in.moveBy, in.leg, actor.getDeltaMovement());
                }
                if (elapsed % 20 == 0) {
                    var pack = BrainProbe.of(unit).legacy("shadow.mace", MacePack.class);
                    SoldierGameTests.log("AC-FLIGHT-BRIDGE-2 %s t=%d at=%s glide=%d placed=%d rockets=%d apex=%.1f hp=%.1f lift=%s nav=%s builds=%s noRoad=%s descend=%s edge=%s why=%s",
                            tag, elapsed, rel, glide[0], placed, fired, apex[0] - botAt.y, actor.getHealth(), pack.lift.state(), unit.nav().stepDebug(),
                            unit.nav().pathBuilds(server.getTickCount()), unit.nav().noRoad(server.getTickCount()), unit.nav().descendWish.descendWanted(server.getTickCount(), actor),
                            FlightRoutes.atEdge(actor, new io.github.noncontextual.playerecho.brain.core.Vec3(dest.x, dest.y, dest.z)), unit.nav().flightPlanWhy());
                }
                ctx.assertTrue(placed == 0, "with wings the pit must not be bridged: " + placed + " blocks at t=" + elapsed);
                boolean arrived = there.test(rel) && actor.onGround() && !actor.isFallFlying();
                stable[0] = arrived ? stable[0] + 1 : 0;
                if (stable[0] >= 20) {
                    ctx.assertTrue(glide[0] > 5, "crossed by real flight: glide frames " + glide[0]);
                    ctx.assertTrue(fired <= rocketsMax, "rockets used " + fired + " > " + rocketsMax);
                    ctx.assertTrue(apex[0] - botAt.y <= apexMax, "apex " + (apex[0] - botAt.y) + " above the take-off floor > " + apexMax);
                    SoldierGameTests.log("AC-FLIGHT-BRIDGE-2 PASS %s t=%d glide=%d placed=%d rockets=%d apexAboveStart=%.1f minHp=%.1f", tag, elapsed, glide[0], placed, fired,
                            apex[0] - botAt.y, minHp[0]);
                    restore.run(); return true;
                }
                ctx.assertTrue(elapsed < 900, "did not arrive: at=" + rel + " glide=" + glide[0] + " placed=" + placed + " rockets=" + fired);
                return false;
            } catch (RuntimeException ex) { restore.run(); throw ex; }
        });
    }

    private static int gapBlocks(GameTestHelper ctx, int far) {
        int n = 0;
        for (int x = GAP_X0; x <= far; x++) for (int z = 20; z <= 60; z++) for (int y = -12; y <= 2; y++)
            if (!ctx.getLevel().getBlockState(ctx.absolutePos(new BlockPos(x, y, z))).isAir()) n++;
        return n;
    }

    private static int used(net.minecraft.server.level.ServerPlayer p, net.minecraft.world.item.Item item) {
        return p.getStats().getValue(Stats.ITEM_USED.get(item));
    }
}
