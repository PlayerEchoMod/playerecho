package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.dev.ItemSourceTrace;

import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Rng;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.Locale;
import java.util.Random;
import java.util.UUID;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * AC-PICKUP-COMMANDED-1（作者 11-12「执行跟随 / 归队类命令、方块还够用的兵不去捡方块；闲着或快用完时再捡」）：
 * 首领站在 10 格高石柱顶上，1 名兵在地上跟随，柱脚散着 10 个方块掉落物（每个 2 块圆石，离兵爬的那一侧 ≥ 3 格，不会顺路被原版自动捡起）。
 * 方块够用（40 块）：全程捡东西当主技能的 tick = 0，并爬到首领同层；方块不够（8 块）：会去捡；闲着（首领在地上、兵已站定）带 40 块：照旧去捡。
 * 另有一条观察（不判过）：20 兵跟随站在 12 格柱顶的首领，按调用栈数掉落物从哪来（ItemSourceTrace）
 */
public class PickupCommandedGameTests {


    /** 背包里的可放方块只留 n 块（放在第一格方块格；没有方块格放进格 8） */
    private static void blocks(ServerPlayer p, int n) {
        var inv = p.getInventory();
        int at = -1;
        for (int i = 0; i < 36; i++)
            if (ItemCaps.block(inv.getItem(i))) {
                if (at < 0) at = i;
                inv.setItem(i, ItemStack.EMPTY);
            }
        if (at < 0) at = 8;
        if (n > 0) inv.setItem(at, new ItemStack(Items.COBBLESTONE, n));
    }

    /** 10 个方块掉落物（每个 2 块圆石），按给定相对坐标放、无初速、无捡起延迟 */
    private static void scatter(GameTestHelper ctx, double[][] at) {
        for (double[] a : at) {
            Vec3 w = ctx.absoluteVec(new Vec3(a[0], 1.1, a[1]));
            ItemEntity e = new ItemEntity(ctx.getLevel(), w.x, w.y, w.z, new ItemStack(Items.COBBLESTONE, 2));
            e.setDeltaMovement(Vec3.ZERO);
            e.setPickUpDelay(0);
            ctx.getLevel().addFreshEntity(e);
        }
    }

    /** 柱脚西侧两列（x 37.5 / 38.5，z 36.5–44.5 隔一格）：兵从东边来、在柱子东侧垫柱，离这些掉落物 ≥ 3 格 */
    private static final double[][] FOOT = {{37.5, 36.5}, {37.5, 38.5}, {37.5, 40.5}, {37.5, 42.5}, {37.5, 44.5},
            {38.5, 37.5}, {38.5, 39.5}, {38.5, 41.5}, {38.5, 43.5}, {38.5, 45.5}};

    @GameTest(environment = "fakesoldiers-gametest:ac_pickup_commanded_enough", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1100)
    public void ac_pickup_commanded_enough_blocks_climbs(GameTestHelper ctx) {
        climb(ctx, "AC-PICKUP-COMMANDED-1 enough", "gt_m_pick40", 41201, 40, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_pickup_commanded_low", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1100)
    public void ac_pickup_commanded_low_blocks_picks_up(GameTestHelper ctx) {
        climb(ctx, "AC-PICKUP-COMMANDED-1 low", "gt_m_pick8", 41202, 8, true);
    }

    /**
     * low = false：pickupNeeded 当主技能的 tick 必须为 0、900 tick 内爬到首领同层（脚高同层、着地、水平 ≤ 3 格）；
     * low = true：900 tick 内 pickupNeeded 当主技能且真捡到过（PickupNeeded.pickups() &gt; 0）
     */
    private void climb(GameTestHelper ctx, String ac, String leader, long seed, int blocks, boolean low) {
        reset(ctx, seed);
        arena(ctx, 20);
        MinecraftServer server = ctx.getLevel().getServer();
        for (int y = 1; y <= 10; y++) ctx.setBlock(new BlockPos(40, y, 40), Blocks.STONE);
        Vec3 top = new Vec3(40.5, 11, 40.5);
        GtFixtures.master(ctx, leader, top);
        boolean[] spawned = {false};
        long[] t0 = {-1}, arrived = {-1};
        int[] mainTicks = {0}, setup = {0}, switches = {0};
        Need[] last = {null};
        UUID[] id = {null};
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName(leader);
            if (m == null) {
                if (spawned[0]) throw error(ctx, "%s: leader left", ac);
                return;
            }
            if (m.position().distanceToSqr(ctx.absoluteVec(top)) > 1e-4) m.snapTo(ctx.absoluteVec(top));
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted(seed))));
                spawn(ctx, new Vec3(47.5, 1, 40.5), 90f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            if (id[0] == null) {
                ServerPlayer q = unit(ctx);
                if (q == null || NullArmy.unitOf(q) == null) return;
                id[0] = q.getUUID();
            }
            ServerPlayer p = server.getPlayerList().getPlayer(id[0]);
            BotUnit u = p == null ? null : NullArmy.unitOf(p);
            if (u == null) {
                failed[0] = ac + ": soldier left";
                GtFixtures.killMaster(ctx, leader);
                throw error(ctx, "%s", failed[0]);
            }
            if (t0[0] < 0) {
                GtFixtures.clearBuffSupplies(p);
                blocks(p, blocks);
                if (++setup[0] < 5) return;
                scatter(ctx, FOOT);
                t0[0] = ctx.getTick();
                return;
            }
            long t = ctx.getTick() - t0[0];
            BrainProbe b = BrainProbe.of(u);
            Need need = b.need();
            if (last[0] != null && need != last[0]) switches[0]++;
            last[0] = need;
            if ("pickupNeeded".equals(b.primarySkill()) && need == Need.SUPPLY) mainTicks[0]++;
            int ly = Mth.floor(m.getY() + 0.01), fy = Mth.floor(p.getY() + 0.01);
            if (arrived[0] < 0 && fy == ly && p.onGround() && Math.hypot(p.getX() - m.getX(), p.getZ() - m.getZ()) <= 3) arrived[0] = t;
            int picked = BrainProbe.of(u).legacy("shadow.pickup.pickups()", Integer.class);
            if (t % 50 == 0) log("%s t=%d need=%s primary=%s mainTicks=%d pickups=%d blocks=%d switches=%d arrived=%d at=%s", ac, t, need, b.primarySkill(),
                    mainTicks[0], picked, io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(p), switches[0], arrived[0], ctx.relativeVec(p.position()));
            boolean done = low ? mainTicks[0] > 0 && picked > 0 : arrived[0] >= 0;
            if (done || t >= 900) {
                log("%s end t=%d arrivedAt=%d mainTicks=%d pickups=%d blocks=%d needSwitches=%d", ac, t, arrived[0], mainTicks[0], picked, io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(p), switches[0]);
                String fail = low ? (done ? null : ac + ": did not pick up in 900 ticks (mainTicks " + mainTicks[0] + ", pickups " + picked + ")")
                        : mainTicks[0] != 0 ? ac + ": pickupNeeded was the main skill for " + mainTicks[0] + " ticks while following with enough blocks"
                        : arrived[0] < 0 ? ac + ": did not reach the leader's level in 900 ticks" : null;
                GtFixtures.killMaster(ctx, leader);
                if (fail != null) {
                    failed[0] = fail;
                    throw error(ctx, "%s", fail);
                }
                finish(ctx);
            }
        });
    }

    /** 闲着（首领在地上、兵已站定 40 tick、命令层不走）带 40 块方块，旁边 4–6 格散着方块掉落物：400 tick 内照旧当主技能去捡且捡到 */
    @GameTest(environment = "fakesoldiers-gametest:ac_pickup_commanded_idle", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1100)
    public void ac_pickup_commanded_idle_picks_up(GameTestHelper ctx) {
        String ac = "AC-PICKUP-COMMANDED-1 idle", leader = "gt_m_pickidle";
        long seed = 41203;
        reset(ctx, seed);
        arena(ctx, 10);
        MinecraftServer server = ctx.getLevel().getServer();
        Vec3 at = new Vec3(40.5, 1, 40.5);
        GtFixtures.master(ctx, leader, at);
        boolean[] spawned = {false};
        long[] t0 = {-1}, still = {0};
        int[] mainTicks = {0};
        UUID[] id = {null};
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName(leader);
            if (m == null) {
                if (spawned[0]) throw error(ctx, "%s: leader left", ac);
                return;
            }
            if (m.position().distanceToSqr(ctx.absoluteVec(at)) > 1e-4) m.snapTo(ctx.absoluteVec(at));
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted(seed))));
                spawn(ctx, new Vec3(43.5, 1, 40.5), 90f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            if (id[0] == null) {
                ServerPlayer q = unit(ctx);
                if (q == null || NullArmy.unitOf(q) == null) return;
                id[0] = q.getUUID();
            }
            ServerPlayer p = server.getPlayerList().getPlayer(id[0]);
            BotUnit u = p == null ? null : NullArmy.unitOf(p);
            if (u == null) {
                failed[0] = ac + ": soldier left";
                GtFixtures.killMaster(ctx, leader);
                throw error(ctx, "%s", failed[0]);
            }
            BrainProbe b = BrainProbe.of(u);
            if (t0[0] < 0) {
                blocks(p, 40);
                CommandLayer.Order o = b.legacy("order()", CommandLayer.Order.class);
                still[0] = o != null && !o.move() && p.onGround() ? still[0] + 1 : 0;
                if (still[0] < 40) {
                    if (ctx.getTick() > 600) {
                        failed[0] = ac + ": fixture: soldier never settled";
                        GtFixtures.killMaster(ctx, leader);
                        throw error(ctx, "%s", failed[0]);
                    }
                    return;
                }
                Vec3 r = ctx.relativeVec(p.position());
                double[][] near = new double[10][];
                for (int k = 0; k < 10; k++) {
                    double a = k * Math.PI * 2 / 10, d = 4 + k % 3;
                    near[k] = new double[]{Math.floor(r.x + Math.cos(a) * d) + 0.5, Math.floor(r.z + Math.sin(a) * d) + 0.5};
                }
                scatter(ctx, near);
                t0[0] = ctx.getTick();
                return;
            }
            long t = ctx.getTick() - t0[0];
            if ("pickupNeeded".equals(b.primarySkill()) && b.need() == Need.SUPPLY) mainTicks[0]++;
            int picked = b.legacy("shadow.pickup.pickups()", Integer.class);
            if (t % 50 == 0) log("%s t=%d need=%s primary=%s mainTicks=%d pickups=%d blocks=%d", ac, t, b.need(), b.primarySkill(), mainTicks[0], picked, io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(p));
            if (mainTicks[0] > 0 && picked > 0 || t >= 400) {
                log("%s end t=%d mainTicks=%d pickups=%d blocks=%d", ac, t, mainTicks[0], picked, io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(p));
                GtFixtures.killMaster(ctx, leader);
                if (picked == 0 || mainTicks[0] == 0) {
                    failed[0] = ac + ": idle soldier with 40 blocks did not pick up in 400 ticks (mainTicks " + mainTicks[0] + ", pickups " + picked + ")";
                    throw error(ctx, "%s", failed[0]);
                }
                finish(ctx);
            }
        });
    }

    /**
     * 观察（不判过）：20 兵在地上围一圈（半径 7）跟随站在 12 格石柱顶上的首领，1200 tick 里每个新生成的掉落物按调用栈归类计数（ItemSourceTrace），
     * 另报全体捡东西当主技能的兵 × tick 与 PickupNeeded 捡到的次数
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_pickup_drop_source", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1500, required = false)
    public void ac_pickup_drop_source_observation(GameTestHelper ctx) {
        String leader = "gt_m_pickobs";
        reset(ctx, 41204);
        arena(ctx, 30);
        MinecraftServer server = ctx.getLevel().getServer();
        for (int y = 1; y <= 12; y++) ctx.setBlock(new BlockPos(40, y, 40), Blocks.STONE);
        Vec3 top = new Vec3(40.5, 13, 40.5);
        GtFixtures.master(ctx, leader, top);
        final int n = 20;
        boolean[] spawned = {false};
        long[] t0 = {-1};
        int[] mainTicks = {0};
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(leader);
            if (m == null) {
                if (spawned[0]) throw error(ctx, "drop-source: leader left");
                return;
            }
            if (m.position().distanceToSqr(ctx.absoluteVec(top)) > 1e-4) m.snapTo(ctx.absoluteVec(top));
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted(41204))));
                for (int k = 0; k < n; k++) {
                    double a = k * Math.PI * 2 / n;
                    spawn(ctx, new Vec3(40.5 + Math.cos(a) * 7, 1, 40.5 + Math.sin(a) * 7), 0f, TroopFixture.SOLDIER, m.getUUID());
                }
                spawned[0] = true;
                return;
            }
            var us = units(ctx);
            if (t0[0] < 0) {
                if (us.size() < n) return;
                t0[0] = ctx.getTick();
                ItemSourceTrace.reset();
                ItemSourceTrace.on = true;
                // 自检：钩子真的在数（应记 1 个 stick，来源无本 mod 帧）
                Vec3 probe = ctx.absoluteVec(new Vec3(5.5, 1.1, 5.5));
                ctx.getLevel().addFreshEntity(new ItemEntity(ctx.getLevel(), probe.x, probe.y, probe.z, new ItemStack(Items.STICK)));
            }
            long t = ctx.getTick() - t0[0];
            int picked = 0, blocks = 0, top13 = 0;
            for (ServerPlayer q : us) {
                BotUnit u = NullArmy.unitOf(q);
                if (u == null) continue;
                BrainProbe b = BrainProbe.of(u);
                if ("pickupNeeded".equals(b.primarySkill()) && b.need() == Need.SUPPLY) mainTicks[0]++;
                picked += b.legacy("shadow.pickup.pickups()", Integer.class);
                blocks += io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(q);
                if (Mth.floor(q.getY() + 0.01) == Mth.floor(m.getY() + 0.01) && q.onGround()) top13++;
            }
            if (t % 200 == 0) log("PICKUP-DROP-SOURCE t=%d units=%d atTop=%d pickupMainUnitTicks=%d pickups=%d blocksHeld=%d", t, us.size(), top13, mainTicks[0], picked, blocks);
            if (t >= 1200) {
                ItemSourceTrace.on = false;
                log("PICKUP-DROP-SOURCE end units=%d atTop=%d pickupMainUnitTicks=%d pickups=%d blocksHeld=%d; item entities spawned by cause:%s", us.size(), top13,
                        mainTicks[0], picked, blocks, ItemSourceTrace.report());
                GtFixtures.killMaster(ctx, leader);
                finish(ctx);
            }
        });
    }
}
