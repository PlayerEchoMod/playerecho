package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.SoldierNavHost;
import io.github.noncontextual.playerecho.move.AllyBlocks;
import io.github.noncontextual.playerecho.move.ClimbSlots;
import io.github.noncontextual.playerecho.move.ColumnClimb;
import io.github.noncontextual.playerecho.move.PlanState;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.brain.control.nav.ClimbColumns;
import io.github.noncontextual.playerecho.brain.control.route.Reservations;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.IntFunction;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/**
 * 爬回去（docs/design/climb_back.md）：首领沿一条悬空的路（高 H 格，3 格宽）走，兵在地面上、离路水平 20–40 格。
 * 每 100 tick 报：到了路那一层的人数（脚高与路面同层、着地、和路面相连）、脚高分布、[stall]（跟随被推进契约硬结束）次数、搭上去名额的得失、回退链各段起了几次。
 * 判：带够方块（默认 kit）时第 1,200 tick ≥ 80 % 到了路那一层、[stall] 0；方块不够（gtClimbBlocks 小于高差）时 [stall] 0、最后 400 tick 每名挪动 &lt; 3 格（在下面站着等，不乱走、不挖）、
 * 每名都给首领报过一次「路径丢失」、都站在路边 7 格内、没有一名是「排队」。同时在垫的两名身体不挨着（按真实位置判）。
 * 变体：WATER = 路下一圈 1 格深的水（每根列脚都过水，没有能用的列）；LID = 首领站着不动，第一名垫到 8 格以上时在它头顶压一块基岩 240 tick 再拿走。
 * 只量不判时（_measure）只照报
 */
public class ClimbBackGameTests {

    enum Variant { PLAIN, WATER, LID }

    /** 只量不判（基线与对照）：-Dplayerecho.gtClimbN / gtClimbH / gtClimbBlocks / gtClimbStill / gtClimbVariant=PLAIN|WATER|LID */
    @GameTest(environment = "fakesoldiers-gametest:ac_climb_back_measure", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1700, required = false)
    public void ac_climb_back_measure(GameTestHelper ctx) {
        scene(ctx, "AC-CLIMB-BACK-M", "gt_m_cbm", Integer.getInteger("playerecho.gtClimbN", 20), Integer.getInteger("playerecho.gtClimbBlocks", -1), false,
                Variant.valueOf(System.getProperty("playerecho.gtClimbVariant", "PLAIN")));
    }

    /** 带够方块：第 1,200 tick ≥ 80 % 到了路那一层，[stall] 0 */
    @GameTest(environment = "fakesoldiers-gametest:ac_climb_back", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1700)
    public void ac_climb_back(GameTestHelper ctx) {
        scene(ctx, "AC-CLIMB-BACK", "gt_m_cb", 20, -1, true, Variant.PLAIN);
    }

    /** 方块不够（16 块，高差 40）：不起搜索循环、走到路边站着等（最后 400 tick 挪动 &lt; 3 格），[stall] 0，每名给首领报一次 */
    @GameTest(environment = "fakesoldiers-gametest:ac_climb_short", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1700)
    public void ac_climb_short(GameTestHelper ctx) {
        scene(ctx, "AC-CLIMB-SHORT", "gt_m_cs", 12, 16, true, Variant.PLAIN);
    }

    /** 路下一圈都是水、方块够：没有能用的列 = 做不到（每名报首领一次、站着等、[stall] 0），不是排队排到首领走远（复核 F1） */
    @GameTest(environment = "fakesoldiers-gametest:ac_climb_water", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1700)
    public void ac_climb_water(GameTestHelper ctx) {
        scene(ctx, "AC-CLIMB-WATER", "gt_m_cw", 8, -1, true, Variant.WATER);
    }

    /** 垫到半路头顶被压住 240 tick：在自己的柱子上等、压的块拿走后接着垫到顶，不弃柱、不从柱子上下来（复核 F6） */
    @GameTest(environment = "fakesoldiers-gametest:ac_climb_lid", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1700)
    public void ac_climb_lid(GameTestHelper ctx) {
        scene(ctx, "AC-CLIMB-LID", "gt_m_cl", 4, -1, true, Variant.LID);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_climb_ally_lid", structure = "fakesoldiers-gametest:arena_open", maxTicks = 250)
    public void ac_climb_ally_lid(GameTestHelper ctx) {
        reset(ctx, 112902);
        arena(ctx, 16);
        GtFixtures.fillUpdate(ctx, 30, 10, 30, 34, 10, 34, Blocks.STONE);
        Vec3 lead = new Vec3(32.5, 11, 32.5);
        String leader = "gt_m_cal";
        GtFixtures.master(ctx, leader, lead);
        MinecraftServer server = ctx.getLevel().getServer();
        boolean[] spawned = {false}, checked = {false};
        ctx.failIfEver(() -> {
            if (checked[0]) return;
            ServerPlayer m = server.getPlayerList().getPlayerByName(leader);
            if (m == null) return;
            if (!spawned[0]) {
                for (Vec3 start : List.of(new Vec3(32.5, 1, 37.5), new Vec3(38.5, 1, 37.5))) {
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(start),
                            180f, TroopFixture.SOLDIER, m.getUUID(), true), "could not spawn a staged ally");
                }
                spawned[0] = true;
                return;
            }
            List<ServerPlayer> us = units(ctx);
            us.forEach(GtStaging::enablePhysics);
            if (us.size() != 2 || us.stream().anyMatch(p -> !p.onGround())) return;
            us.sort(java.util.Comparator.comparingDouble(ServerPlayer::getX));
            checked[0] = true;
            checkAllyLid(ctx, leader, lead, us.getFirst(), us.getLast());
        });
    }

    private static void checkAllyLid(GameTestHelper ctx, String leader, Vec3 lead, ServerPlayer climber, ServerPlayer builder) {
        setBlocks(climber, 32);
        var reservations = Reservations.get();
        String world = WorldScope.id(climber);
        PlanState plan = new PlanState();
        ColumnClimb climb = new ColumnClimb(plan);
        Vec3 dest = ctx.absoluteVec(lead);
        BlockPos leaderCell = BlockPos.containing(dest);
        IntFunction<ColumnClimb.Directive> drive = tick -> climb.drive(climber, dest, true, true, null, leaderCell, 3, false,
                () -> new McBlockGrid(climber, pos -> false, 32), tick);
        int now = ctx.getLevel().getServer().getTickCount();
        ClimbColumns.Column preferred = chooseAfterWalkMiss(ctx, climb, drive, now);
        BlockPos top = new BlockPos(preferred.x(), preferred.topY(), preferred.z());
        climb.reset();

        for (int dy = 0; dy <= 2; dy++) {
            reservations.planBridge(builder.getUUID(), world, new long[]{Reservations.pack(top.getX(), top.getY() + dy, top.getZ())});
            var alternative = chooseAfterWalkMiss(ctx, climb, drive, now);
            ctx.assertTrue(alternative.x() != preferred.x() || alternative.z() != preferred.z(),
                    "chose the preferred pillar with an ally bridge reservation at topY+" + dy);
            climb.reset();
        }
        reservations.planBridge(builder.getUUID(), null, null);
        var chosen = chooseAfterWalkMiss(ctx, climb, drive, now);
        ctx.assertTrue(chosen.equals(preferred), "clearing the reservation did not restore the preferred pillar");

        int feet = chosen.topY() - 2;
        for (int y = chosen.baseY(); y < feet; y++)
            ctx.getLevel().setBlockAndUpdate(new BlockPos(chosen.x(), y, chosen.z()), Blocks.COBBLESTONE.defaultBlockState());
        climber.snapTo(chosen.x() + 0.5, feet, chosen.z() + 0.5, 0f, 0f);
        climber.setOnGround(true);
        ctx.assertTrue(drive.apply(now).mode() == ColumnClimb.Mode.GO && climb.ascending() && plan.follow.path() != null,
                "climber did not start ascending its selected pillar");

        // BF1129 #2b
        BlockPos anchor = top.east();
        ctx.getLevel().setBlockAndUpdate(anchor, Blocks.STONE.defaultBlockState());
        builder.snapTo(anchor.getX() + 0.5, anchor.getY() + 1, anchor.getZ() + 0.5, 0f, 0f);
        var hit = new BlockHitResult(Vec3.atCenterOf(anchor).add(-0.5, 0, 0), Direction.WEST, anchor, false);
        builder.gameMode.useItemOn(builder, ctx.getLevel(), new ItemStack(Items.COBBLESTONE), InteractionHand.MAIN_HAND, hit);
        ctx.assertTrue(ctx.getLevel().getBlockState(top).is(Blocks.COBBLESTONE), "builder did not place the overhead block");
        AllyBlocks.placed(SoldierNavHost.NAVIGATION, builder, top, Blocks.COBBLESTONE, 1, now);
        ctx.assertTrue(!ClimbSlots.COLUMNS.free(world, builder.getUUID(), chosen.x(), chosen.z(), now), "climber did not claim its pillar");

        ctx.runAfterDelay(ColumnClimb.ASCEND_STALL, () -> {
            int tick = ctx.getLevel().getServer().getTickCount();
            ctx.assertTrue(climber.onGround() && climber.blockPosition().equals(top.below(2)),
                    "the held climber must remain on its pillar under the ally block: " + climber.position());
            ctx.assertTrue(drive.apply(tick).mode() == ColumnClimb.Mode.OFF && climb.phase() == ColumnClimb.Phase.YIELD,
                    "ally block did not hand climbing back to navigation: " + climb.debug());
            ctx.assertTrue(climb.column() == null && plan.follow.path() == null && !climb.deliberate()
                            && ClimbSlots.COLUMNS.free(world, builder.getUUID(), chosen.x(), chosen.z(), tick),
                    "YIELD retained a pillar claim, a pillar path, or a deliberate wait");
            log("AC-CLIMB-ALLY-LID skipped topY..topY+2 and yielded after the ally placed %s", ctx.relativePos(top));
            GtFixtures.killMaster(ctx, leader);
            finish(ctx);
        });
    }

    private static ClimbColumns.Column chooseAfterWalkMiss(GameTestHelper ctx, ColumnClimb climb,
                                                           IntFunction<ColumnClimb.Directive> drive, int now) {
        drive.apply(now);
        climb.walkMissed();
        drive.apply(now);
        ctx.assertTrue(climb.column() != null, "no pillar selected: " + climb.debug());
        return climb.column();
    }

    /**
     * 作者 11-20 录像 R95（峡谷底站了 589 tick，旁边有 19 步的步行出路）：首领站在 21 × 21、高 8 格的台子上，兵在台西 10 格的地上，只有 2 块（垫不上去），
     * 一开始没有走得上去的路 → 做不到、站着等。等了 20 tick 后在台子北边砌一道 9 格宽、每级 1 格的台阶（离兵十几格）：兵应当在 600 tick 内自己找到台阶走上台面。
     * 改前站着等只重选列、从不再试走路，永远站着
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_climb_wait_walk", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void ac_climb_wait_walk(GameTestHelper ctx) {
        String tag = "AC-CLIMB-WAIT-WALK", leader = "gt_m_cww";
        reset(ctx, 9317);
        arena(ctx, 20);
        MinecraftServer server = ctx.getLevel().getServer();
        for (int x = 30; x <= 50; x++) for (int z = 25; z <= 45; z++) for (int y = 1; y <= 8; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
        Vec3 lead = new Vec3(40.5, 9, 35.5);
        GtFixtures.master(ctx, leader, lead, -90f);
        boolean[] spawned = {false};
        long[] t0 = {-1}, heldSince = {-1}, built = {-1};
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(leader);
            if (m == null) return;
            m.snapTo(ctx.absoluteVec(lead));
            m.setOnGround(true);
            if (!spawned[0]) {
                spawn(ctx, new Vec3(20.5, 1, 35.5), -90f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            List<ServerPlayer> us = units(ctx);
            if (us.isEmpty()) return;
            ServerPlayer q = us.getFirst();
            var u = NullArmy.unitOf(q);
            if (t0[0] < 0) {
                SwimGameTests.swimOnly(q);
                q.getInventory().setItem(4, new ItemStack(Items.COBBLESTONE, 2));
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            Vec3 r = ctx.relativeVec(q.position());
            if (t % 50 == 0) log("%s t=%d pos=%s built=%d %s", tag, t, r, built[0], u == null ? "-" : u.nav().columnDebug());
            if (built[0] < 0) {
                if (u != null && u.nav().columnClimb().holding()) {
                    if (heldSince[0] < 0) heldSince[0] = t;
                } else heldSince[0] = -1;
                if (heldSince[0] >= 0 && t - heldSince[0] >= 20) {
                    // 台阶：x 31..39（9 格宽），z 24（顶 y 8）往北每格低一级到 z 17（顶 y 1）
                    for (int i = 0; i < 8; i++) for (int x = 31; x <= 39; x++) for (int y = 1; y <= 8 - i; y++) ctx.setBlock(new BlockPos(x, y, 24 - i), Blocks.STONE);
                    built[0] = t;
                    log("%s stairs built at t=%d, soldier at %s %s", tag, t, r, u.nav().columnDebug());
                }
                if (t > 500) {
                    GtFixtures.killMaster(ctx, leader);
                    throw error(ctx, "%s: setup: soldier never waited at the deck foot by t=%d (%s)", tag, t, u == null ? "-" : u.nav().columnDebug());
                }
                return;
            }
            if (r.y >= 8.9 && q.onGround()) {
                log("%s PASS: on the deck %d ticks after the stairs appeared (%s)", tag, t - built[0], u.nav().columnDebug());
                GtFixtures.killMaster(ctx, leader);
                finish(ctx);
                return;
            }
            if (t - built[0] > 600) {
                GtFixtures.killMaster(ctx, leader);
                throw error(ctx, "%s: still below the deck %d ticks after the stairs appeared: pos=%s %s", tag, t - built[0], r, u == null ? "-" : u.nav().columnDebug());
            }
        });
    }

    private static void scene(GameTestHelper ctx, String tag, String leader, int n, int blocks, boolean judge, Variant v) {
        reset(ctx, 9311);
        arena(ctx, 63);
        MinecraftServer server = ctx.getLevel().getServer();
        net.minecraft.world.phys.AABB tb = ctx.getRelativeBounds();
        final int H = Math.min(Integer.getInteger("playerecho.gtClimbH", 40), (int) tb.getYsize() - 8);
        final int x0 = 20, LEN = 40, rz = 14;
        // 路：H 层、3 格宽（z = rz-1 .. rz+1），x0 .. x0+LEN
        for (int x = x0; x <= x0 + LEN; x++) for (int dz = -1; dz <= 1; dz++) ctx.setBlock(new BlockPos(x, H, rz + dz), Blocks.STONE);
        // WATER：路下（路外 3 格内、比列能离路的 2 格多 1）脚高那一层全是水源，外面一圈石头围住不往外流
        if (v == Variant.WATER) for (int x = x0 - 4; x <= x0 + LEN + 4; x++) for (int z = rz - 6; z <= rz + 6; z++) {
            boolean rim = x == x0 - 4 || x == x0 + LEN + 4 || z == rz - 6 || z == rz + 6;
            ctx.setBlock(new BlockPos(x, 1, z), rim ? Blocks.STONE : Blocks.WATER);
        }
        final boolean still = Boolean.getBoolean("playerecho.gtClimbStill") || v == Variant.LID;
        GtEvents.notifyLogging = true;
        GtEvents.notifications.clear();
        // LID：压块的位置（绝对坐标）、压上的 tick、被压的那名与压上以后它到过的最高脚高
        BlockPos[] lid = {null};
        long[] lidAt = {-1};
        UUID[] lidOn = {null};
        double[] lidMax = {0};
        GtFixtures.master(ctx, leader, new Vec3(x0 + 0.5, H + 1, rz + 0.5), -90f);
        final boolean profWas = io.github.noncontextual.playerecho.brain.core.Prof.profile;
        io.github.noncontextual.playerecho.brain.core.Prof.profile = true;
        io.github.noncontextual.playerecho.brain.core.Prof.COUNTS.clear();
        boolean[] spawned = {false};
        long[] t0 = {-1};
        String[] failed = {null};
        Map<UUID, Boolean> held = new HashMap<>();
        Map<String, Integer> slotEvents = new TreeMap<>();
        Map<UUID, ArrayDeque<Vec3>> track = new HashMap<>();
        Map<UUID, Double> maxY = new HashMap<>();
        int[] base = {-1};
        log(tag + " road x=%d..%d z=%d±1 H=%d n=%d blocks=%d still=%s", x0, x0 + LEN, rz, H, n, blocks, still);
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(leader);
            if (m == null) return;
            if (!spawned[0]) {
                if (!m.onGround()) return;
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted("ac_climb_back".hashCode()))));
                for (int k = 0; k < n; k++) {
                    int sx = 22 + (k * 7) % 37, sz = rz + 20 + (k * 11) % 21;
                    spawn(ctx, new Vec3(sx + 0.5, 1, sz + 0.5), 180f, TroopFixture.SOLDIER, m.getUUID());
                }
                spawned[0] = true;
                return;
            }
            List<ServerPlayer> us = units(ctx);
            us.sort(java.util.Comparator.comparing(q -> q.getName().getString()));
            if (t0[0] < 0) {
                if (us.size() < n) return;
                t0[0] = ctx.getTick();
                StringBuilder inv = new StringBuilder();
                for (ServerPlayer q : us) {
                    if (blocks >= 0) setBlocks(q, blocks);
                    inv.append(' ').append(io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(q));
                }
                log(tag + " blocks per soldier:%s", inv);
            }
            long t = ctx.getTick() - t0[0];
            // 首领第 100 tick 起沿路慢慢走（0.08 格 / tick，走完 40 格约 500 tick），走到头站着；gtClimbStill 时一直站在起点
            double lx = x0 + 0.5 + (still ? 0 : Math.min(LEN, Math.max(0, t - 100) * 0.08));
            m.snapTo(ctx.absoluteVec(new Vec3(lx, H + 1, rz + 0.5)));
            m.setOnGround(true);
            for (ServerPlayer q : us) {
                UUID id = q.getUUID();
                boolean h = ClimbSlots.TABLE.holds(id);
                Boolean was = held.put(id, h);
                if (was != null && was != h) slotEvents.merge(h ? "grant" : "loss:" + ClimbSlots.TABLE.lastLoss(id), 1, Integer::sum);
                ArrayDeque<Vec3> tr = track.computeIfAbsent(id, k -> new ArrayDeque<>());
                if (t % 20 == 0) {
                    tr.add(ctx.relativeVec(q.position()));
                    if (tr.size() > 21) tr.poll();
                }
                maxY.merge(id, ctx.relativeVec(q.position()).y, Math::max);
            }
            if (v == Variant.LID) {
                if (lid[0] == null && lidAt[0] < 0) for (ServerPlayer q : us) {
                    var u = NullArmy.unitOf(q);
                    var col = u == null ? null : u.nav().columnClimb().column();
                    if (col == null || !u.nav().columnClimb().ascending() || !q.onGround() || ctx.relativeVec(q.position()).y < 9) continue;
                    lid[0] = new BlockPos(col.x(), Mth.floor(q.getY() + 0.01) + 2, col.z());
                    ctx.getLevel().setBlockAndUpdate(lid[0], Blocks.BEDROCK.defaultBlockState());
                    lidAt[0] = t;
                    lidOn[0] = q.getUUID();
                    lidMax[0] = ctx.relativeVec(q.position()).y;
                    log(tag + " lid on %s at t=%d over %s (rel y %.1f) %s", q.getName().getString(), t, ctx.relativePos(lid[0]), lidMax[0], u.nav().columnDebug());
                    break;
                }
                if (lid[0] != null && t - lidAt[0] >= 240) {
                    ctx.getLevel().setBlockAndUpdate(lid[0], Blocks.AIR.defaultBlockState());
                    log(tag + " lid off at t=%d", t);
                    lid[0] = null;
                }
                if (lidOn[0] != null) for (ServerPlayer q : us) {
                    if (!q.getUUID().equals(lidOn[0])) continue;
                    double y = ctx.relativeVec(q.position()).y;
                    lidMax[0] = Math.max(lidMax[0], y);
                    if (judge && y < lidMax[0] - 3.5 && y < H + 0.4) {
                        GtFixtures.killMaster(ctx, leader);
                        throw error(ctx, "%s: %s came down its pillar (y %.1f, was %.1f) at t=%d: %s", tag, q.getName().getString(), y, lidMax[0], t, NullArmy.unitOf(q).nav().columnDebug());
                    }
                }
            }
            // 同时在垫的两名身体不挨着（按真实位置：半空柱子段上、高差 < 3、脚下格不共边不共角）
            if (judge && t % 10 == 0) {
                String touch = ColumnClimbProbe.touching(ctx, us, 3, H + 0.4);
                if (touch != null) {
                    GtFixtures.killMaster(ctx, leader);
                    throw error(ctx, "%s: %s at t=%d", tag, touch, t);
                }
            }
            if (t % 100 != 0) return;
            // 路那一层：从路面出发、脚高 H+1 层上脚下有块、脚头两格空的 4 邻连通块（兵自己搭宽的台面、连上路的柱顶都算）
            Set<Long> deck = deck(ctx, x0, LEN, rz, H);
            int level = 0, stalls = 0, moving400 = 0, placed = 0;
            double[] ys = new double[us.size()];
            StringBuilder per = new StringBuilder();
            for (int i = 0; i < us.size(); i++) {
                ServerPlayer q = us.get(i);
                Vec3 r = ctx.relativeVec(q.position());
                ys[i] = r.y;
                // 在路那一层：脚高在路面上 0.4–3 格（台面上走动时会跳），脚下是与路面相连的台面
                boolean on = r.y >= H + 0.4 && r.y <= H + 3 && onDeck(q, ctx, deck, H + 1);
                if (on) level++;
                if (t == 1100 && Boolean.getBoolean("playerecho.gtLidDiag")) {
                    // 诊断（只在 -Dplayerecho.gtLidDiag=true）：t = 1100 时每名兵脚格周围 3 × 3 的台面归属与方块
                    int fx = Mth.floor(r.x), fz = Mth.floor(r.z);
                    StringBuilder dg = new StringBuilder();
                    for (int cx = fx - 1; cx <= fx + 1; cx++) for (int cz = fz - 1; cz <= fz + 1; cz++) {
                        dg.append(String.format(Locale.ROOT, " (%d,%d) deck=%s", cx, cz, deck.contains(BlockPos.asLong(cx, H + 1, cz))));
                        for (int yy = H - 1; yy <= H + 2; yy++) dg.append(" y").append(yy).append('=').append(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(ctx.getBlockState(new BlockPos(cx, yy, cz)).getBlock()).getPath());
                    }
                    var b0 = q.getBoundingBox();
                    log(tag + " diag t=%d %s rel=(%.3f,%.3f,%.3f) box x %.3f..%.3f z %.3f..%.3f onGround=%s col=%s |%s", t, q.getName().getString(), r.x, r.y, r.z,
                            ctx.relativeVec(new Vec3(b0.minX, 0, 0)).x, ctx.relativeVec(new Vec3(b0.maxX, 0, 0)).x, ctx.relativeVec(new Vec3(0, 0, b0.minZ)).z, ctx.relativeVec(new Vec3(0, 0, b0.maxZ)).z,
                            q.onGround(), NullArmy.unitOf(q) == null ? "-" : NullArmy.unitOf(q).nav().columnDebug(), dg);
                }
                long st = BrainProbe.of(q).stalls("follow");
                stalls += (int) st;
                ArrayDeque<Vec3> tr = track.get(q.getUUID());
                double span = 0;
                if (tr != null && tr.size() >= 21) for (Vec3 a : tr) span = Math.max(span, Math.hypot(a.x - r.x, a.z - r.z) + Math.abs(a.y - r.y));
                if (span >= 3) moving400++;
                if (t >= 1100 && per.length() < 3000) {
                    var u = NullArmy.unitOf(q);
                    per.append(String.format(Locale.ROOT, " [%s %.1f,%.1f,%.1f max %.0f blocks %d stall %d span400 %.1f %s slot=%s %s %s]", q.getName().getString(), r.x, r.y, r.z,
                            maxY.getOrDefault(q.getUUID(), 0.0), io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(q), st, span, on ? "LEVEL" : "below", ClimbSlots.TABLE.holds(q.getUUID()),
                            u == null ? "-" : u.nav().columnDebug(), u == null ? "-" : String.valueOf(BrainProbe.of(q).legacy("command.climbDebug()", String.class))));
                }
                // 最后 400 tick 里这 100 tick 挪了 1 格以上的兵：在做什么（主技能、攀爬阶段）
                if (t >= 800 && tr != null && tr.size() >= 6) {
                    Vec3 a5 = tr.toArray(new Vec3[0])[tr.size() - 6];
                    double mv = Math.hypot(a5.x - r.x, a5.z - r.z);
                    if (mv > 1) log(tag + " mover t=%d %s moved %.1f (%.1f,%.1f -> %.1f,%.1f) skill=%s column=%s cant=%s homing=%s blocked=%s %s", t, q.getName().getString(), mv, a5.x, a5.z, r.x, r.z,
                            BrainProbe.of(q).primarySkill(), NullArmy.unitOf(q) == null ? "-" : NullArmy.unitOf(q).nav().columnDebug(),
                            BrainProbe.of(q).legacy("command.returnTries.cantReturn()", Boolean.class), BrainProbe.of(q).legacy("command.homing()", Boolean.class),
                            NullArmy.unitOf(q).nav().returnBlocked(server.getTickCount()), BrainProbe.of(q).legacy("command.climbDebug()", String.class));
                }
            }
            int blocksNow = 0;
            for (int x = 2; x < 78; x++) for (int z = 2; z < 78; z++) for (int y = 1; y < Math.min(63, H + 4); y++) if (!ctx.getBlockState(new BlockPos(x, y, z)).isAir()) blocksNow++;
            if (base[0] < 0) base[0] = blocksNow;
            placed = blocksNow - base[0];
            java.util.Arrays.sort(ys);
            StringBuilder fb = new StringBuilder();
            for (var e : new TreeMap<>(io.github.noncontextual.playerecho.brain.core.Prof.COUNTS).entrySet())
                if (e.getKey().startsWith("nav:start:fallback") || e.getKey().startsWith("nav:climb:") || e.getKey().startsWith("nav:column:"))
                    fb.append(' ').append(e.getKey().replace("nav:start:", "")).append('=').append(e.getValue()[0]);
            log(tag + " t=%d leaderX=%.1f level %d/%d y p10/p50/p90 %.0f/%.0f/%.0f follow stalls %d moving(400t span>=3) %d placed %d slots %s |%s", t, lx - x0, level, us.size(),
                    ys.length == 0 ? 0 : ys[ys.length / 10], ys.length == 0 ? 0 : ys[ys.length / 2], ys.length == 0 ? 0 : ys[ys.length * 9 / 10], stalls, moving400, placed, slotEvents, fb);
            if (per.length() > 0) log(tag + " soldiers t=%d:%s", t, per);
            if (t < 1200) return;
            io.github.noncontextual.playerecho.brain.core.Prof.profile = profWas;
            GtFixtures.killMaster(ctx, leader);
            // 给首领报过「路径丢失」的兵、此刻还在排队的兵、离路（路面投影）水平超过 7 格的兵
            Set<String> noticed = new HashSet<>();
            for (String line : GtEvents.notifications) if (line.endsWith(" 路径丢失")) for (ServerPlayer q : us) if (line.contains("-" + q.getName().getString() + " ")) noticed.add(q.getName().getString());
            int queuedNow = 0, farFromRoad = 0;
            for (ServerPlayer q : us) {
                var u = NullArmy.unitOf(q);
                if (u != null && u.nav().columnClimb().queued()) queuedNow++;
                Vec3 r = ctx.relativeVec(q.position());
                double ox = Math.max(0, Math.max(x0 - r.x, r.x - (x0 + LEN + 1))), oz = Math.max(0, Math.max(rz - 1 - r.z, r.z - (rz + 2)));
                if (Math.hypot(ox, oz) > 7) farFromRoad++;
            }
            log(tag + " end: noticed %d/%d queued %d farFromRoad %d level %d stalls %d moving400 %d", noticed.size(), us.size(), queuedNow, farFromRoad, level, stalls, moving400);
            GtEvents.notifyLogging = false;
            if (judge) {
                boolean enough = v != Variant.WATER && (blocks < 0 || blocks >= H + 4);
                if (enough && level * 10 < us.size() * 8) throw error(ctx, "%s: %d/%d level with the road at t=1200 (need >= 80%%), follow stalls %d", tag, level, us.size(), stalls);
                if (v == Variant.LID && level < us.size()) throw error(ctx, "%s: %d/%d level with the road at t=1200 (lid scene needs all)", tag, level, us.size());
                if (stalls > 0) throw error(ctx, "%s: %d follow [stall] (need 0), level %d/%d", tag, stalls, level, us.size());
                if (!enough && moving400 > 0) throw error(ctx, "%s: %d soldiers moved >= 3 blocks in the last 400 ticks (should wait still at the foot)", tag, moving400);
                if (!enough && noticed.size() < us.size()) throw error(ctx, "%s: only %d/%d soldiers told the leader they cannot get up (%s)", tag, noticed.size(), us.size(), noticed);
                if (!enough && queuedNow > 0) throw error(ctx, "%s: %d soldiers still 'queued' for a column at t=1200 (none can ever free up)", tag, queuedNow);
                if (!enough && v == Variant.PLAIN && farFromRoad > 0) throw error(ctx, "%s: %d soldiers waiting more than 7 blocks from the road (should wait at the column foot)", tag, farFromRoad);
            }
            finish(ctx);
        });
    }

    /** 兵的方块换成 k 块圆石（放在原来第一格方块的位置），其余方块拿走 */
    private static void setBlocks(ServerPlayer q, int k) {
        var inv = q.getInventory();
        int first = -1;
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (ItemCaps.block(s)) {
                if (first < 0) first = i;
                inv.setItem(i, ItemStack.EMPTY);
            }
        }
        if (k > 0) inv.setItem(first < 0 ? 4 : first, new ItemStack(Items.COBBLESTONE, Math.min(64, k)));
        for (int left = k - 64, i = 27; left > 0 && i < 36; i++) if (inv.getItem(i).isEmpty()) {
            inv.setItem(i, new ItemStack(Items.COBBLESTONE, Math.min(64, left)));
            left -= 64;
        }
    }

    /** 路那一层（脚高 y = H+1）从路面出发的 4 邻连通块，限场内 */
    private static Set<Long> deck(GameTestHelper ctx, int x0, int len, int rz, int H) {
        Set<Long> seen = new HashSet<>();
        ArrayDeque<int[]> q = new ArrayDeque<>();
        for (int x = x0; x <= x0 + len; x++) for (int dz = -1; dz <= 1; dz++) if (seen.add(BlockPos.asLong(x, H + 1, rz + dz))) q.add(new int[]{x, rz + dz});
        int[][] d4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!q.isEmpty()) {
            int[] c = q.poll();
            for (int[] d : d4) {
                int x = c[0] + d[0], z = c[1] + d[1];
                if (x < 1 || x > 78 || z < 1 || z > 78) continue;
                long k = BlockPos.asLong(x, H + 1, z);
                if (seen.contains(k)) continue;
                if (ctx.getBlockState(new BlockPos(x, H, z)).isAir() || !ctx.getBlockState(new BlockPos(x, H + 1, z)).isAir()) continue;
                seen.add(k);
                q.add(new int[]{x, z});
            }
        }
        return seen;
    }

    private static boolean onDeck(ServerPlayer p, GameTestHelper ctx, Set<Long> deck, int y) {
        // 着地时角点往外放 1e-3 取格：站在台面边上、身体包围盒恰好贴齐台面那一格的边时，往里缩 1e-3 会落到台外那一格
        //（11-20 fix/hill-dig：一名兵脚踩路沿石头、着地、包围盒 x 19.400..20.000，被判成不在路面；基线同一名兵 19.402..20.002 判在。
        // 改用原版 supportingBlockPos 试过，这一名仍判不在）。贴着台面边、同高、着地 = 站在台面上
        if (p.onGround()) {
            var o = p.getBoundingBox();
            for (double x : new double[]{o.minX - 1e-3, o.maxX + 1e-3}) for (double z : new double[]{o.minZ - 1e-3, o.maxZ + 1e-3}) {
                Vec3 r = ctx.relativeVec(new Vec3(x, p.getY(), z));
                if (deck.contains(BlockPos.asLong(Mth.floor(r.x), y, Mth.floor(r.z)))) return true;
            }
        }
        var b = p.getBoundingBox();
        for (double x : new double[]{b.minX + 1e-3, b.maxX - 1e-3}) for (double z : new double[]{b.minZ + 1e-3, b.maxZ - 1e-3}) {
            Vec3 r = ctx.relativeVec(new Vec3(x, p.getY(), z));
            if (deck.contains(BlockPos.asLong(Mth.floor(r.x), y, Mth.floor(r.z)))) return true;
        }
        return false;
    }
}
