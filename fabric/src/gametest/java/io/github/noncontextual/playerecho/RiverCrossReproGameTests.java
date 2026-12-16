package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.EnumMap;
import java.util.Set;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * Diagnostic reproduction for group N21 / AC-FLIGHT-WATER-1 (TODO 4zal: _________ neither flies nor swims across a river). A real _________
 * (preset:person:_________, travel.preferFlight 1, builtin kit) on the west bank of a 14-wide, 3-deep channel, the leader on the east bank 30 blocks
 * away, FOLLOW issued through the leader dispatcher, army terrain edits off (no bridging / pillaring: the only ways over are flying or swimming).
 * Logs every tick the follow takeoff decision (shadow.liftTrace: requested, why not, fly / walk weights, route plan result), nav state and the
 * ground path (logged whenever it changes: steps by kind, complete), water contact, applied keys (jump held in water) and position; run with
 * -PgtDebug=1 (liftTrace and the [lift] / [nav] lines are debug-only). Asserts the unit stands on the far bank within LIMIT ticks.
 * Variant: elytra, rockets, pearls and wind charges removed, so the only way across is swimming.
 */
public class RiverCrossReproGameTests {
    /** channel x range (relative, inclusive), bank top block y, water y 1..WATER_TOP */
    /**
     * WATER_TOP = BANK：水面与岸同一层（自然河道）。改前水只到 BANK − 1，对岸沿高出水面 1.1 格：原版玩家从水里上不去（贴墙按住前进 + 跳 97 tick，脚最高 4.09，
     * 沿顶 5.0；出水加速要抬高 0.6 后不碰墙），寻路也没有出水的边——游泳那一例怎么修都过不了
     */
    static final int WEST = 22, EAST = 35, BANK = 4, WATER_TOP = BANK, WALL = 20;
    static final Vec3 START = new Vec3(14.5, BANK + 1, 40.5), LEADER = new Vec3(44.5, BANK + 1, 40.5);

    @GameTest(environment = "fakesoldiers-gametest:ac_repro_river_fly", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void underscoreCrossesARiverToItsLeader(GameTestHelper ctx) {
        run(ctx, false, 600);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_repro_river_swim", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1300)
    public void underscoreWithoutFlightItemsSwimsTheRiver(GameTestHelper ctx) {
        run(ctx, true, 1000);
    }

    /**
     * AC-SWIM-AIR-1（TODO 4zal，协调者 11-07 晚）：对岸抬高 1 格（沿高出水面 1.1 格，原版爬不上去），兵从河中间的河底出发、没有飞行道具：
     * 不能淹死（全程 air > 0），最后站在某一边岸上（游回能上的近岸）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_repro_river_wall", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000)
    public void underscoreFacingAnUnclimbableBankSurfacesAndReturns(GameTestHelper ctx) {
        run(ctx, true, 700, true);
    }

    /** banks: stone y 1..BANK everywhere; channel: water y 1..WATER_TOP, air above; bedrock walls at both ends keep the water in and are too tall to walk over */
    static void river(GameTestHelper ctx) {
        river(ctx, false);
    }

    /** wall = 对岸（x > EAST）石头多垫 1 格，沿比水面高 1.1 格 */
    static void river(GameTestHelper ctx, boolean wall) {
        SoldierGameTests.arena(ctx, 42);
        var world = ctx.getLevel();
        var box = ctx.getRelativeBounds();
        int x0 = (int) Math.floor(box.minX), z0 = (int) Math.floor(box.minZ);
        int sx = (int) Math.round(box.getXsize()), sz = (int) Math.round(box.getZsize());
        for (int x = x0; x < x0 + sx; x++)
            for (int z = z0; z < z0 + sz; z++) {
                boolean channel = x >= WEST && x <= EAST;
                boolean end = z == z0 || z == z0 + sz - 1;
                for (int y = 1; y <= WALL; y++) {
                    var state = end && x >= WEST - 1 && x <= EAST + 1 ? Blocks.BEDROCK.defaultBlockState()
                            : y > BANK + (wall && x > EAST ? 1 : 0) ? null : !channel ? Blocks.STONE.defaultBlockState() : y <= WATER_TOP ? null : Blocks.AIR.defaultBlockState();
                    if (state != null) world.setBlock(ctx.absolutePos(new BlockPos(x, y, z)), state, Block.UPDATE_CLIENTS);
                }
            }
        for (int x = WEST; x <= EAST; x++)
            for (int z = z0 + 1; z < z0 + sz - 1; z++)
                for (int y = 1; y <= WATER_TOP; y++)
                    world.setBlock(ctx.absolutePos(new BlockPos(x, y, z)), Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
    }

    private static void run(GameTestHelper ctx, boolean noFlight, int limit) {
        run(ctx, noFlight, limit, false);
    }

    /** 河中间河底的出生点（unclimbable-wall 那一例） */
    static final Vec3 RIVERBED = new Vec3(29.5, 1, 40.5);

    private static void run(GameTestHelper ctx, boolean noFlight, int limit, boolean wall) {
        int[] minAir = {Integer.MAX_VALUE}, onBank = {0};
        boolean oldTerrain = LeaderArmy.nul().terrain, oldDebug = InputSession.debug;
        // liftTrace / [lift] / [nav] are debug-only and an earlier test can leave InputSession.debug off (GlobalSwitches): force it for the repro
        InputSession.debug = true;
        Runnable restore = () -> { LeaderArmy.nul().terrain = oldTerrain; InputSession.debug = oldDebug; };
        String tag0 = wall ? "REPRO-RIVER-WALL" : noFlight ? "REPRO-RIVER-SWIM" : "REPRO-RIVER-FLY";
        String name = GtFixtures.UNDERSCORE.nick();
        int[] phase = {0}, began = {0}, wet = {0}, wetJump = {0}, wetForward = {0}, glide = {0}, firstWet = {-1}, firstGlide = {-1}, paths = {0}, swimPaths = {0};
        double[] maxX = {-1};
        Object[] lastPath = {null};
        String[] lastTrace = {"-"};
        final String tagF = tag0;
        LeaderPanelGameTests.run(ctx, wall ? "gt_rp_river_wall" : noFlight ? "gt_rp_river_swim" : "gt_rp_river_fly", (leader, tick) -> {
            String tag = tagF;
            try {
                var world = ctx.getLevel();
                var server = world.getServer();
                Vec3 dest = ctx.absoluteVec(wall ? LEADER.add(0, 1, 0) : LEADER);
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    river(ctx, wall);
                    leader.teleportTo(world, dest.x, dest.y, dest.z, Set.of(), -90, 0, false);
                    LeaderArmy.nul().terrain = false;
                    ctx.assertTrue(GtFixtures.spawn(world, ctx.absoluteVec(wall ? RIVERBED : START), -90,
                            GtFixtures.UNDERSCORE, leader.getUUID(), false, -1), "spawn the real _________ through the normal person path");
                    phase[0] = 1;
                    return false;
                }
                if (leader.distanceToSqr(dest) > .0001) leader.snapTo(dest);
                var unit = NullArmy.units().get(name);
                var actor = server.getPlayerList().getPlayerByName(name);
                if (phase[0] == 2) ctx.assertTrue(unit != null && actor != null && actor.isAlive(), "_________ must stay alive and online");
                if (unit == null || actor == null || actor.tickCount < 3) return false;
                var habits = unit.habits.profile();
                if (phase[0] == 1) {
                    ctx.assertTrue(GtFixtures.UNDERSCORE.bot().equals(unit.spec.bot()), "fixture actor must be the canonical _________");
                    double glideTier = habits.num("tier.glide", 0), fwTier = habits.num("tier.firework", 0);
                    SoldierGameTests.log("%s spawned: preferFlight=%.2f windLaunch=%.2f groundElytra=%.2f tier.glide=%.2f tier.firework=%.2f chest=%s offhand=%s inv=%s",
                            tag, habits.num("travel.preferFlight", 0), habits.num("travel.windLaunch", 0), habits.num("equipment.groundElytra", 0), glideTier, fwTier,
                            SnapshotBuilder.id(actor.getItemBySlot(EquipmentSlot.CHEST)), SnapshotBuilder.id(actor.getOffhandItem()), inventory(actor));
                    if (noFlight) {
                        StringBuilder removed = new StringBuilder();
                        for (int i = 0; i < actor.getInventory().getContainerSize(); i++) {
                            ItemStack s = actor.getInventory().getItem(i);
                            if (ItemCaps.glider(s) || ItemCaps.flightFirework(s) || s.is(Items.FIREWORK_ROCKET) || s.is(Items.ENDER_PEARL) || s.is(Items.WIND_CHARGE)) {
                                removed.append(i).append(':').append(SnapshotBuilder.id(s)).append(' ');
                                actor.getInventory().setItem(i, ItemStack.EMPTY);
                            }
                        }
                        if (ItemCaps.glider(actor.getItemBySlot(EquipmentSlot.CHEST))) {
                            removed.append("chest:elytra ");
                            actor.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                        }
                        SoldierGameTests.log("%s variant: removed flight / pearl items %s", tag, removed.toString().trim());
                    } else if (glideTier < 1 || fwTier < 1) {
                        // the follow takeoff needs tier.glide and tier.firework >= 1; this repro is about the water decision, not the drawn tier
                        habits.override("tier.glide", Math.max(1, glideTier));
                        habits.override("tier.firework", Math.max(1, fwTier));
                        SoldierGameTests.log("%s fixture: drawn tiers below 1 raised to 1 (glide %.2f, firework %.2f)", tag, glideTier, fwTier);
                    }
                    habits.override("idle.style", "stand");
                    var receipt = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "order", "follow").at("all"));
                    ctx.assertTrue(receipt.ok(), "real FOLLOW accepted: " + receipt.text());
                    began[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                int elapsed = tick - began[0], now = server.getTickCount();
                var rel = ctx.relativeVec(actor.position());
                var nav = unit.nav();
                var in = BotInput.of(actor);
                var keys = actor.getLastClientInput();
                boolean water = actor.isInWater();
                maxX[0] = Math.max(maxX[0], rel.x);
                if (water) {
                    wet[0]++;
                    if (keys.jump()) wetJump[0]++;
                    if (keys.forward()) wetForward[0]++;
                    if (firstWet[0] < 0) firstWet[0] = elapsed;
                }
                if (actor.isFallFlying()) {
                    glide[0]++;
                    if (firstGlide[0] < 0) firstGlide[0] = elapsed;
                }
                Object pid = nav.pathId();
                if (pid != lastPath[0]) {
                    lastPath[0] = pid;
                    if (pid instanceof Path p) {
                        paths[0]++;
                        var kinds = new EnumMap<Moves.Kind, Integer>(Moves.Kind.class);
                        for (int i = 0; i < p.size(); i++) kinds.merge(p.get(i).kind(), 1, Integer::sum);
                        if (kinds.containsKey(Moves.Kind.SWIM)) swimPaths[0]++;
                        var last = p.get(p.size() - 1);
                        SoldierGameTests.log("%s t=%d path #%d steps=%d complete=%s kinds=%s end=%s", tag, elapsed, paths[0], p.size(), p.complete(), kinds,
                                ctx.relativePos(new BlockPos(last.x(), last.y(), last.z())));
                    } else SoldierGameTests.log("%s t=%d path none (direct or no path)", tag, elapsed);
                }
                var order = BrainProbe.of(unit).legacy("order()", CommandLayer.Order.class);
                String trace = unit.shadow == null ? "-" : unit.shadow.liftTrace;
                lastTrace[0] = trace;
                SoldierGameTests.log("%s t=%d pos=%.2f,%.2f,%.2f vel=%.3f,%.3f,%.3f ground=%s water=%s sub=%s swimming=%s glide=%s chest=%s keys=%s intent(fwd=%d jump=%s sprint=%s) applied=%d "
                                + "move=%s look=%s order=%s nav=%s rem=%d swims=%s blocked=%s unreachable=%s queued=%s climbing=%s lift[%s]",
                        tag, elapsed, rel.x, rel.y, rel.z, actor.getDeltaMovement().x, actor.getDeltaMovement().y, actor.getDeltaMovement().z, actor.onGround(), water,
                        actor.isUnderWater(), actor.isSwimming(), actor.isFallFlying(), SnapshotBuilder.id(actor.getItemBySlot(EquipmentSlot.CHEST)), keys,
                        in.forward, in.jump, in.sprint, in.appliedForward, in.moveBy, in.lookBy, order, nav.stepDebug(), nav.pathRemaining(), nav.pathSwims(),
                        nav.returnBlocked(now), nav.unreachable(now), nav.queued(now), nav.climbing(now), trace);
                if (wall) {
                    minAir[0] = Math.min(minAir[0], actor.getAirSupply());
                    ctx.assertTrue(actor.getAirSupply() > 0, tag + ": air ran out at t=" + elapsed + " pos=" + rel + " surfaceJumps=" + in.surfaceJumps);
                    // 站在岸顶上（碰撞箱压着岸沿也算，中心可以越出半格）、不在水里
                    boolean bank = rel.y >= BANK + 0.9 && actor.onGround() && !water;
                    onBank[0] = bank ? onBank[0] + 1 : 0;
                    if (onBank[0] >= 40) {
                        SoldierGameTests.log("%s PASS on a bank at t=%d pos=%s minAir=%d surfaceJumps=%d wet=%d", tag, elapsed, rel, minAir[0], in.surfaceJumps, wet[0]);
                        restore.run();
                        return true;
                    }
                    ctx.assertTrue(elapsed < limit, tag + ": not on a bank after " + limit + " ticks: pos=" + rel + " minAir=" + minAir[0] + " surfaceJumps=" + in.surfaceJumps
                            + " nav=" + nav.stepDebug() + " lift[" + lastTrace[0] + "]");
                    return false;
                }
                if (rel.x > EAST + 1 && rel.y >= BANK + 0.9 && actor.onGround() && !water) {
                    // 飞的那一例要真飞过去（AC-FLIGHT-WATER-1），游过去不算
                    ctx.assertTrue(noFlight || glide[0] > 0, tag + ": reached the far bank without flying (wet=" + wet[0] + ")");
                    SoldierGameTests.log("%s PASS on the far bank at t=%d pos=%s firstWet=%d wet=%d wetJump=%d firstGlide=%d glide=%d paths=%d swimPaths=%d",
                            tag, elapsed, rel, firstWet[0], wet[0], wetJump[0], firstGlide[0], glide[0], paths[0], swimPaths[0]);
                    restore.run();
                    return true;
                }
                ctx.assertTrue(elapsed < limit, tag + ": _________ did not reach the far bank in " + limit + " ticks: pos=" + rel + " maxX=" + Math.round(maxX[0] * 10) / 10.0
                        + " firstWet=" + firstWet[0] + " wetTicks=" + wet[0] + " wetJumpTicks=" + wetJump[0] + " wetForwardTicks=" + wetForward[0]
                        + " firstGlide=" + firstGlide[0] + " glideTicks=" + glide[0] + " paths=" + paths[0] + " swimPaths=" + swimPaths[0]
                        + " nav=" + nav.stepDebug() + " lift[" + lastTrace[0] + "]");
                return false;
            } catch (RuntimeException | Error failure) {
                restore.run();
                throw failure;
            }
        });
    }

    private static String inventory(ServerPlayer p) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 36; i++) {
            ItemStack s = p.getInventory().getItem(i);
            if (!s.isEmpty()) b.append(i).append(':').append(SnapshotBuilder.id(s).replace("minecraft:", "")).append('x').append(s.getCount()).append(' ');
        }
        return b.toString().trim();
    }
}
