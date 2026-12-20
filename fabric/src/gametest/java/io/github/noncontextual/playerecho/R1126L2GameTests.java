package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.move.Navigator;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * R1126 L2（docs/waves/R1126.md，录像 2026-11-26 13:40 份）：H10 一格深的水洼出口全是一格高的水缝、H11 敌人 / 首领在深井壁的洞里、
 * H9 一群兵泡在深水柱底部、旁边半中间有岸、H6 背后是一口深水井时的撤退
 */
public class R1126L2GameTests {

    /** R1126 L3b：刚填好的水不流（见 docs/waves/R1126.md L3b 落地） */
    private static void still(GameTestHelper ctx, int x0, int y0, int z0, int x1, int y1, int z1) {
        BlockPos a = ctx.absolutePos(new BlockPos(x0, y0, z0)), b = ctx.absolutePos(new BlockPos(x1, y1, z1));
        ctx.getLevel().getFluidTicks().clearArea(net.minecraft.world.level.levelgen.structure.BoundingBox.fromCorners(a, b));
    }



    /** 拿走飞行物、珍珠、风弹 */
    private static void ground(ServerPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (ItemCaps.glider(s) || ItemCaps.flightFirework(s) || s.is(Items.FIREWORK_ROCKET) || s.is(Items.ENDER_PEARL) || s.is(Items.WIND_CHARGE))
                inv.setItem(i, ItemStack.EMPTY);
        }
        if (ItemCaps.glider(p.getItemBySlot(EquipmentSlot.CHEST))) p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
    }

    interface Tick {
        /** null = 继续；"" = 通过；其余 = 失败原因 */
        String at(List<ServerPlayer> us, long t);
    }

    /** 首领钉在 lead；兵按 at 出生，登记那一 tick 调 setup；之后每 tick 调 check */
    private static void run(GameTestHelper ctx, String tag, String leader, Vec3 lead, List<Vec3> at, java.util.function.Consumer<ServerPlayer> setup, Tick check) {
        GtFixtures.master(ctx, leader, lead);
        MinecraftServer server = ctx.getLevel().getServer();
        long[] st = {0, -1};
        ctx.failIfEver(() -> {
            if (st[0] == 3) return;
            ServerPlayer m = server.getPlayerList().getPlayerByName(leader);
            if (m == null) return;
            if (m.position().distanceToSqr(ctx.absoluteVec(lead)) > 1e-4) m.snapTo(ctx.absoluteVec(lead));
            if (st[0] == 0) {
                nameSeed(ctx, tag);
                for (Vec3 a : at) spawn(ctx, a, 0f, TroopFixture.SOLDIER, m.getUUID());
                st[0] = 1;
                return;
            }
            List<ServerPlayer> us = units(ctx);
            if (st[0] == 1) {
                if (us.size() < at.size()) return;
                for (ServerPlayer q : us) setup.accept(q);
                st[0] = 2;
                st[1] = ctx.getTick();
                return;
            }
            String v = check.at(us, ctx.getTick() - st[1]);
            if (v == null) return;
            st[0] = 3;
            TerrainFixture.enabled = true;
            GtFixtures.killMaster(ctx, leader);
            if (!v.isEmpty()) throw error(ctx, "%s", v);
            finish(ctx);
        });
    }

    /** 诊断：几处格子此刻的方块（看水有没有流进洞 / 隧道） */
    private static String cells(GameTestHelper ctx, int[]... at) {
        StringBuilder b = new StringBuilder();
        for (int[] a : at) {
            BlockState s = ctx.getLevel().getBlockState(ctx.absolutePos(new BlockPos(a[0], a[1], a[2])));
            b.append(' ').append(a[0]).append(',').append(a[1]).append(',').append(a[2]).append('=').append(s.getBlock().getDescriptionId().replace("block.minecraft.", ""))
                    .append(s.getFluidState().isEmpty() ? "" : "/" + s.getFluidState().getAmount());
        }
        return b.toString();
    }

    private static String fmt(Vec3 v) {
        return String.format(Locale.ROOT, "(%.1f,%.2f,%.1f)", v.x, v.y, v.z);
    }

    // ---------------- H10 ----------------

    /**
     * 石块 x 4..30、y 1..7、z 4..30。水洼 x 14..16、z 16..17：y 1 水（一格深，踩着底）、y 2 空气、y 3 石头顶（录像 (−36, 57, 288)：脚 57、头 58、顶 59）；
     * 唯一的水路是 z 15 那一排 y 1 的一格高水缝（上面 y 2 是石头），通到 z 12..14 的水柱（y 1..7，水面 y 7），水柱四周的岸 y 8。首领站在岸上。
     * 兵档 3（潜水者：规划里一格高的水缝是游泳格），带方块和镐。判：1500 tick 内上岸（脚 ≥ 7.9、着地、不在水里）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_r1126_puddle", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1700)
    public void ac_r1126_puddle_gap(GameTestHelper ctx) {
        String tag = "AC-R1126-H10 puddle";
        reset(ctx, 112610);
        arena(ctx, 14);
        GtFixtures.fillQuiet(ctx, 4, 1, 4, 30, 7, 30, Blocks.STONE.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 14, 1, 16, 16, 1, 17, Blocks.WATER.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 14, 2, 16, 16, 2, 17, Blocks.AIR.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 14, 1, 15, 16, 1, 15, Blocks.WATER.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 14, 1, 12, 16, 7, 14, Blocks.WATER.defaultBlockState());
        run(ctx, tag, "gt_m_r10", new Vec3(15.5, 8, 6.5), List.of(new Vec3(15.5, 1, 16.5)), q -> {
            ground(q);
            q.getInventory().add(new ItemStack(Items.NETHERITE_PICKAXE));
            q.getInventory().add(new ItemStack(Items.COBBLESTONE, 32));
            NullArmy.unitOf(q).nav().swim.tier(3);
        }, (us, t) -> {
            if (us.isEmpty()) return null;
            ServerPlayer q = us.getFirst();
            Navigator nav = NullArmy.unitOf(q).nav();
            Vec3 r = ctx.relativeVec(q.position());
            if (t % 50 == 0) log("%s t=%d pos=%s stuckReplans=%d %s", tag, t, fmt(r), nav.drops[4], nav.stepDebug());
            if (r.y >= 7.9 && q.onGround() && !q.isInWater()) {
                log("%s PASS t=%d pos=%s stuckReplans=%d", tag, t, fmt(r), nav.drops[4]);
                return "";
            }
            return t > 1500 ? String.format(Locale.ROOT, "%s: still in the puddle after %d ticks pos=%s stuckReplans=%d", tag, t, fmt(r), nav.drops[4]) : null;
        });
    }

    // ---------------- H11 ----------------

    /**
     * 石块 x 4..36、y 1..22、z 4..36。井 x 15..17、z 15..17、y 3..22 全是水（水面 y 22，19 格深）；井东壁上 x 18..22、z 14..18、y 9..11 一间洞（地 y 8），
     * 只连着井（y 9..11 那三层）。首领钉在洞里，兵从石块顶上井边出发，档 3、不带方块 / 镐 / 飞行物（只能游下去）。判：900 tick 内到首领 4 格内、脚在 y 12 以下、已出水着地
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_r1126_well_cave", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1100)
    public void ac_r1126_well_cave(GameTestHelper ctx) {
        String tag = "AC-R1126-H11 well cave";
        reset(ctx, 112611);
        arena(ctx, 30);
        TerrainFixture.enabled = false;
        GtFixtures.fillQuiet(ctx, 4, 1, 4, 36, 22, 36, Blocks.STONE.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 15, 3, 15, 17, 22, 17, Blocks.WATER.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 18, 9, 14, 22, 11, 18, Blocks.AIR.defaultBlockState());
        still(ctx, 4, 1, 4, 36, 23, 36);
        Vec3 lead = new Vec3(20.5, 9, 16.5);
        run(ctx, tag, "gt_m_r11", lead, List.of(new Vec3(16.5, 23, 11.5)), q -> {
            SwimGameTests.swimOnly(q);
            var inv = q.getInventory();
            for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).is(net.minecraft.tags.ItemTags.PICKAXES) || inv.getItem(i).is(net.minecraft.tags.ItemTags.SHOVELS)) inv.setItem(i, ItemStack.EMPTY);
            NullArmy.unitOf(q).nav().swim.tier(3);
        }, (us, t) -> {
            if (us.isEmpty()) return null;
            ServerPlayer q = us.getFirst();
            Vec3 r = ctx.relativeVec(q.position());
            if (t % 50 == 0) log("%s t=%d pos=%s air=%d swimming=%s %s cells%s", tag, t, fmt(r), q.getAirSupply(), q.isSwimming(), NullArmy.unitOf(q).nav().stepDebug(),
                    t % 200 == 0 ? cells(ctx, new int[]{18, 9, 16}, new int[]{18, 10, 16}, new int[]{19, 9, 16}, new int[]{20, 9, 16}) : "");
            if (t <= 900 && r.y < 12 && r.distanceTo(lead) <= 4 && q.onGround() && !q.isInWater()) {
                log("%s PASS t=%d pos=%s", tag, t, fmt(r));
                return "";
            }
            return t >= 900 ? String.format(Locale.ROOT, "%s: not on dry ground in the cave after %d ticks pos=%s", tag, t, fmt(r)) : null;
        });
    }

    // ---------------- H9 ----------------

    /**
     * 石块 x 4..40、y 1..26、z 4..40。水柱 x 20..21、z 20、y 2..26（水面 y 26）；西边 y 12..13 一条隧道 x 8..19（地 y 11）通到首领，东边 y 16..17 一段死胡同 x 22..25。
     * 6 名兵生在水柱底部 y 3..8（档 0–3 轮流）。录像：兵从水柱底 y 18 爬到顶上 y 45 的岸再下来（start = 柱顶，看不见半中间的岸）。
     * 判：900 tick 内全部着地、不在水里、离首领 8 格内；没有兵浮到柱顶（脚 ≥ 25.5）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_r1126_column_exit", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1100)
    public void ac_r1126_column_exit(GameTestHelper ctx) {
        String tag = "AC-R1126-H9 column";
        reset(ctx, 112609);
        arena(ctx, 34);
        TerrainFixture.enabled = false;
        GtFixtures.fillQuiet(ctx, 4, 1, 4, 40, 26, 40, Blocks.STONE.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 20, 2, 20, 21, 26, 20, Blocks.WATER.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 8, 12, 20, 19, 13, 20, Blocks.AIR.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 22, 16, 20, 25, 17, 20, Blocks.AIR.defaultBlockState());
        still(ctx, 4, 1, 4, 40, 27, 40);
        Vec3 lead = new Vec3(9.5, 12, 20.5);
        List<Vec3> at = new ArrayList<>();
        for (int i = 0; i < 6; i++) at.add(new Vec3(20.5 + i % 2, 3 + i, 20.5));
        int[] tier = {0};
        boolean[] topped = new boolean[1];
        run(ctx, tag, "gt_m_r09", lead, at, q -> {
            ground(q);
            NullArmy.unitOf(q).nav().swim.tier(tier[0]++ % 4);
        }, (us, t) -> {
            int dry = 0;
            StringBuilder s = new StringBuilder();
            for (ServerPlayer q : us) {
                Vec3 r = ctx.relativeVec(q.position());
                if (r.y >= 25.5) topped[0] = true;
                boolean ok = q.onGround() && !q.isInWater() && r.distanceTo(lead) <= 8;
                if (ok) dry++;
                s.append(' ').append(q.getName().getString()).append(fmt(r)).append(ok ? "ok" : "");
            }
            if (t % 50 == 0) log("%s t=%d dry=%d/%d topped=%s%s cells%s", tag, t, dry, us.size(), topped[0], s,
                    cells(ctx, new int[]{19, 12, 20}, new int[]{18, 12, 20}, new int[]{19, 13, 20}, new int[]{22, 16, 20}, new int[]{23, 16, 20}));
            if (topped[0]) return String.format(Locale.ROOT, "%s: a soldier swam up to the top of the column at t=%d:%s", tag, t, s);
            if (dry == us.size() && !us.isEmpty()) {
                log("%s PASS t=%d", tag, t);
                return "";
            }
            return t > 900 ? String.format(Locale.ROOT, "%s: %d/%d out next to the leader after %d ticks:%s", tag, dry, us.size(), t, s) : null;
        });
    }

    // ---------------- H6 ----------------

    /**
     * 平台 x 28..52、z 28..52 在 y 19（脚 20），平台下面是空的、地 y 0；平台上 x 38..42、z 33..37 开一口井，井底 y 1..2 是水（落差 18 格落水不伤）。
     * 兵站在 (40.5, 20, 40.5)，点燃的 TNT 在 +z 3 格（引信 60）：正后方（−z）2.5 格就是井，两侧平地。没有盾。3 次，判：一次也没掉进井里
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_r1126_retreat_well", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2000)
    public void ac_r1126_retreat_well(GameTestHelper ctx) {
        String tag = "AC-R1126-H6 retreat well";
        reset(ctx, 112606);
        arena(ctx, 26);
        GtFixtures.fillQuiet(ctx, 28, 19, 28, 52, 19, 52, Blocks.STONE.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 38, 19, 33, 42, 19, 37, Blocks.AIR.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 37, 1, 32, 43, 2, 38, Blocks.STONE.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 38, 1, 33, 42, 2, 37, Blocks.WATER.defaultBlockState());
        Vec3 home = new Vec3(40.5, 20, 40.5);
        spawn(ctx, home, 0f, TroopFixture.SOLDIER, null);
        BlastDefenceGameTests.listen();
        ServerPlayer[] bot = {null};
        int[] phase = {0}, age = {0}, trial = {0}, falls = {0};
        double[] minY = {Double.MAX_VALUE};
        Entity[] live = {null};
        StringBuilder per = new StringBuilder();
        ctx.failIfEver(() -> {
            if (trial[0] >= 3) return;
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            if (NullArmy.unitOf(p) == null || p.tickCount < 20) return;
            Vec3 h = ctx.absoluteVec(home);
            age[0]++;
            if (phase[0] == 0) {
                if (age[0] == 1) {
                    ground(p);
                    BlastDefenceGameTests.noShield(p);
                }
                BlastDefenceGameTests.prep(p, 3, false);
                p.snapTo(h.x, h.y, h.z, 0, 0);
                p.setYHeadRot(0);
                p.setDeltaMovement(Vec3.ZERO);
                if (age[0] >= 30) {
                    phase[0] = 1;
                    age[0] = 0;
                    minY[0] = Double.MAX_VALUE;
                    live[0] = BlastDefenceGameTests.tnt(ctx.getLevel(), h.add(0, 0, 3), 60);
                }
                return;
            }
            Vec3 r = ctx.relativeVec(p.position());
            minY[0] = Math.min(minY[0], r.y);
            if (phase[0] == 1) {
                if (live[0] != null && !live[0].isRemoved() && age[0] < 200) return;
                phase[0] = 2;
                age[0] = 0;
                return;
            }
            if (age[0] < 40 && minY[0] > 15) return;
            boolean fell = minY[0] <= 15;
            if (fell) falls[0]++;
            per.append(String.format(Locale.ROOT, " | trial %d minY %.1f end %s%s", trial[0], minY[0], fmt(r), fell ? " FELL" : ""));
            log("%s trial %d minY %.1f end %s fell=%s", tag, trial[0], minY[0], fmt(r), fell);
            trial[0]++;
            phase[0] = 0;
            age[0] = 0;
            if (trial[0] >= 3) {
                if (falls[0] > 0) throw error(ctx, "%s: fell into the well %d / 3:%s", tag, falls[0], per);
                log("%s PASS%s", tag, per);
                finish(ctx);
            }
        });
    }
}
