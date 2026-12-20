package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.kits.McTiers;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.move.SwimControl;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.dev.PvpBench;
import io.github.noncontextual.playerecho.brain.control.nav.Swim;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BubbleColumnBlock;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * 游泳（docs/design/swimming.md §7，AC-SWIM-*）：疾跑游泳过运河、潜到池底再上来、从桥下 / 冰下 / 一格高的缝钻过去、游上瀑布与上升气泡柱、
 * 比一口气长的水下通道不进、运河里对打、饿了照旧漂过去。每个场景数溺水伤害（SwimControl.drownEvents，必须为 0）。
 * 开关关（-Pswim=false）时需要潜水的场景只记一行就结束（W1 本来就过不去）。
 */
public class SwimGameTests {
    // ---------------- 夹具 ----------------

    /** 过水只能游：拿走飞行物、珍珠、风弹、能放的方块（不能垫柱 / 搭路绕开水） */
    static void swimOnly(ServerPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (ItemCaps.glider(s) || ItemCaps.flightFirework(s) || s.is(Items.FIREWORK_ROCKET) || s.is(Items.ENDER_PEARL) || s.is(Items.WIND_CHARGE)
                    || s.getItem() instanceof BlockItem) inv.setItem(i, ItemStack.EMPTY);
        }
        if (ItemCaps.glider(p.getItemBySlot(EquipmentSlot.CHEST))) p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
    }

    private static Navigator nav(ServerPlayer p) {
        return NullArmy.unitOf(p).nav();
    }

    /** 一名兵在一个场景里的记录 */
    static final class Run {
        final String tag;
        long t0 = -1, wetAt = -1, dryAt = -1;
        int minAir = 300, drown0, swim0, float0;
        boolean spawned;
        String failed;

        Run(String tag) {
            this.tag = tag;
            drown0 = SwimControl.drownEvents;
        }

        int drowned() {
            return SwimControl.drownEvents - drown0;
        }
    }

    private static net.minecraft.gametest.framework.GameTestAssertException fail(GameTestHelper ctx, Run r, String master, String msg) {
        if (r.failed == null) {
            r.failed = msg;
            TerrainFixture.enabled = true;
            if (master != null) GtFixtures.killMaster(ctx, master);
        }
        return error(ctx, "%s", r.failed);
    }

    private static void pass(GameTestHelper ctx, String master) {
        TerrainFixture.enabled = true;
        if (master != null) GtFixtures.killMaster(ctx, master);
        finish(ctx);
    }

    /** 开关关：需要潜水的场景不跑（W1 本来就过不去），记一行就结束 */
    private static boolean skipWhenOff(GameTestHelper ctx, String tag) {
        if (Swim.ON) return false;
        log("%s skipped: -Dplayerecho.swim=false (W1 floats, cannot dive)", tag);
        ctx.succeed();
        return true;
    }

    // ---------------- AC-SWIM-1 运河：疾跑游泳比漂着快 ----------------

    /** 运河（同 ac_water_surface_canal）：岸 y 1..3、水 x 36..41（6 宽）y 1..3（3 深），首领在东岸；两名兵在西岸，A 档 3、B 档 0（漂着划） */
    @GameTest(environment = "fakesoldiers-gametest:ac_swim_canal", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000)
    public void ac_swim_canal(GameTestHelper ctx) {
        canalCross(ctx, "AC-SWIM-1 canal", "gt_m_sw1", new int[]{3, 0}, false);
    }

    /** AC-SWIM-8：饱食度 6（原版不能疾跑）的档 3 兵退回漂着划，照样过河 */
    @GameTest(environment = "fakesoldiers-gametest:ac_swim_hungry", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000)
    public void ac_swim_hungry(GameTestHelper ctx) {
        canalCross(ctx, "AC-SWIM-8 hungry", "gt_m_sw8", new int[]{3}, true);
    }

    /**
     * 作者 11-20 游泳手法：「一次是我进入两格深然后切换成疾跑游泳姿态…游的地方一格浅的时候，尽量不要碰到池底（会导致站起来）」。
     * 3 格宽的水渠沿 x，先游过 15 格两格深水，再游过 6 格一格深水，最后游过 15 格两格深水上东岸（站高 y 3）。
     * 判：档 3 的兵在浅段中间的 tick 里潜泳姿态（isSwimming）≥ 90 %，记下水里用时（与改前比）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_swim_canal", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000)
    public void ac_swim_shallow_keep(GameTestHelper ctx) {
        String tag = "AC-SWIM-SHALLOW", name = "gt_m_swsh";
        reset(ctx, 12131);
        arena(ctx, 20);
        TerrainFixture.enabled = false;
        int westWater = 18, shallow = westWater + 15, deepAgain = shallow + 6, eastBank = deepAgain + 15;
        GtFixtures.fillQuiet(ctx, 1, 1, 39, westWater - 1, 2, 41, Blocks.STONE.defaultBlockState());
        // 西岸和水渠用墙封住以防绕路。东岸留出首领周围 12 格的跟随站位，避免把寻路目标选到墙外。
        GtFixtures.fillQuiet(ctx, eastBank, 1, 27, 79, 2, 53, Blocks.STONE.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 1, 1, 38, eastBank - 1, 6, 38, Blocks.BEDROCK.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 1, 1, 42, eastBank - 1, 6, 42, Blocks.BEDROCK.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 1, 1, 39, 1, 6, 41, Blocks.BEDROCK.defaultBlockState());
        GtFixtures.fillQuiet(ctx, westWater, 1, 39, eastBank - 1, 2, 41, Blocks.WATER.defaultBlockState());
        GtFixtures.fillQuiet(ctx, shallow, 1, 39, deepAgain - 1, 1, 41, Blocks.STONE.defaultBlockState());
        Vec3 lead = new Vec3(67.5, 3, 40.5);
        GtFixtures.master(ctx, name, lead);
        MinecraftServer server = ctx.getLevel().getServer();
        Run r = new Run(tag);
        boolean[] spawned = {false};
        int[] n = new int[2];
        ctx.failIfEver(() -> {
            if (r.failed != null) throw error(ctx, "%s", r.failed);
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (spawned[0]) throw fail(ctx, r, name, tag + ": leader left");
                return;
            }
            if (m.position().distanceToSqr(ctx.absoluteVec(lead)) > 1e-4) m.snapTo(ctx.absoluteVec(lead));
            if (!spawned[0]) {
                long s = salted(tag.hashCode());
                BotUnit.testSeed = s;
                io.github.noncontextual.playerecho.brain.core.GlobalRng.set(io.github.noncontextual.playerecho.brain.core.Rng.of(new java.util.Random(s)));
                spawn(ctx, new Vec3(westWater - 3.5, 3, 40.5), -90f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            List<ServerPlayer> us = units(ctx);
            if (us.isEmpty()) return;
            ServerPlayer q = us.getFirst();
            if (r.t0 < 0) {
                swimOnly(q);
                nav(q).swim.tier(3);
                r.t0 = ctx.getTick();
            }
            long t = ctx.getTick() - r.t0;
            if (r.drowned() > 0) throw fail(ctx, r, name, tag + ": drowning damage at t=" + t);
            Vec3 rel = ctx.relativeVec(q.position());
            if (q.isInWater() && r.wetAt < 0) r.wetAt = t;
            if (rel.x >= shallow + .5 && rel.x <= deepAgain - 1.5 && q.isInWater()) {
                n[0]++;
                if (q.isSwimming()) n[1]++;
            }
            if (Boolean.getBoolean("playerecho.gtSwimTrace") && q.isInWater())
                log("%s trace t=%d pos=(%.2f,%.2f,%.2f) v=(%.3f,%.3f) pitch=%.0f swim=%s sprint=%s ground=%s by=%s", tag, t, rel.x, rel.y, rel.z, q.getDeltaMovement().x, q.getDeltaMovement().y,
                        q.getXRot(), q.isSwimming(), q.isSprinting(), q.onGround(), BotInput.of(q).moveBy);
            if (r.wetAt >= 0 && rel.x >= eastBank && q.onGround() && !q.isInWater()) {
                double share = n[0] == 0 ? 0 : n[1] / (double) n[0];
                log("%s: water %d ticks (in %d, out %d), shallow ticks %d, in the swim pose %d (%.2f)", tag, t - r.wetAt, r.wetAt, t, n[0], n[1], share);
                if (n[0] == 0 || share < 0.9) throw fail(ctx, r, name, String.format(Locale.ROOT, "%s: swim pose on the 1-deep stretch %d / %d (%.2f) < 0.9", tag, n[1], n[0], share));
                pass(ctx, name);
                return;
            }
            if (t > 900) throw fail(ctx, r, name, tag + ": not across at t=" + t + " pos=" + rel);
        });
    }

    private void canalCross(GameTestHelper ctx, String tag, String name, int[] tiers, boolean hungry) {
        reset(ctx, 12101 + tag.hashCode());
        arena(ctx, 20);
        TerrainFixture.enabled = false;
        int x0 = 1, z0 = 1, x1 = 77, z1 = 77, bank = 3;
        GtFixtures.fillQuiet(ctx, x0, 1, z0, x1, bank, z1, Blocks.STONE.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 35, 1, z0, 42, bank + 3, z0, Blocks.BEDROCK.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 35, 1, z1, 42, bank + 3, z1, Blocks.BEDROCK.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 36, 1, z0 + 1, 41, bank, z1 - 1, Blocks.WATER.defaultBlockState());
        Vec3 lead = new Vec3(52.5, bank + 1, 40.5);
        GtFixtures.master(ctx, name, lead);
        MinecraftServer server = ctx.getLevel().getServer();
        int n = tiers.length;
        Run[] runs = new Run[n];
        UUID[] ids = new UUID[n];
        for (int i = 0; i < n; i++) runs[i] = new Run(tag + " tier " + tiers[i]);
        boolean[] spawned = {false};
        long[] t0 = {-1};
        ctx.failIfEver(() -> {
            for (Run r : runs) if (r.failed != null) throw error(ctx, "%s", r.failed);
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (spawned[0]) throw fail(ctx, runs[0], name, tag + ": leader left");
                return;
            }
            if (m.position().distanceToSqr(ctx.absoluteVec(lead)) > 1e-4) m.snapTo(ctx.absoluteVec(lead));
            if (!spawned[0]) {
                for (int i = 0; i < n; i++) spawn(ctx, new Vec3(26.5, bank + 1, n == 1 ? 40.5 : 37.5 + 6 * i), -90f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            List<ServerPlayer> us = units(ctx);
            if (us.size() < n) return;
            us.sort(java.util.Comparator.comparingDouble(p -> ctx.relativeVec(p.position()).z));
            if (t0[0] < 0) {
                for (int i = 0; i < n; i++) {
                    ServerPlayer q = us.get(i);
                    swimOnly(q);
                    nav(q).swim.tier(tiers[i]);
                    ids[i] = q.getUUID();
                    runs[i].swim0 = nav(q).swim.swimTicks;
                    runs[i].float0 = nav(q).swim.floatTicks;
                }
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            boolean all = true;
            for (int i = 0; i < n; i++) {
                ServerPlayer q = null;
                for (ServerPlayer u : us) if (u.getUUID().equals(ids[i])) q = u;
                Run r = runs[i];
                if (q == null) throw fail(ctx, r, name, r.tag + ": soldier gone at t=" + t);
                if (hungry) q.getFoodData().setFoodLevel(6);
                r.minAir = Math.min(r.minAir, q.getAirSupply());
                if (r.drowned() > 0) throw fail(ctx, r, name, r.tag + ": drowning damage at t=" + t);
                Vec3 rel = ctx.relativeVec(q.position());
                if (q.isInWater() && r.wetAt < 0) r.wetAt = t;
                if (r.dryAt < 0 && r.wetAt >= 0 && rel.x >= 42.5 && q.onGround() && !q.isInWater()) r.dryAt = t;
                if (r.dryAt < 0) all = false;
                if (t % 50 == 0) log("%s t=%d pos=%s wet=%d swim=%d float=%d air=%d", r.tag, t, rel, r.wetAt, nav(q).swim.swimTicks - r.swim0,
                        nav(q).swim.floatTicks - r.float0, q.getAirSupply());
            }
            if (all) {
                StringBuilder sb = new StringBuilder(tag + " PASS");
                for (int i = 0; i < n; i++) {
                    ServerPlayer q = null;
                    for (ServerPlayer u : us) if (u.getUUID().equals(ids[i])) q = u;
                    Run r = runs[i];
                    sb.append(String.format(Locale.ROOT, " | tier %d: water %d ticks (in %d, out %d) swimTicks %d floatTicks %d minAir %d",
                            tiers[i], r.dryAt - r.wetAt, r.wetAt, r.dryAt, nav(q).swim.swimTicks - r.swim0, nav(q).swim.floatTicks - r.float0, r.minAir));
                }
                log("%s", sb);
                if (n == 2 && runs[0].dryAt - runs[0].wetAt >= runs[1].dryAt - runs[1].wetAt)
                    throw fail(ctx, runs[0], name, tag + ": swimming (" + (runs[0].dryAt - runs[0].wetAt) + " ticks) not faster than floating (" + (runs[1].dryAt - runs[1].wetAt) + ")");
                if (hungry) {
                    ServerPlayer q = us.getFirst();
                    if (nav(q).swim.swimTicks - runs[0].swim0 > 0) throw fail(ctx, runs[0], name, tag + ": swam in the swim pose while unable to sprint");
                }
                pass(ctx, name);
                return;
            }
            if (t > 800) throw fail(ctx, runs[0], name, tag + ": not across after 800 ticks");
        });
    }

    // ---------------- W1（作者 11-20 录像诊断）：有方块也游过去，不在水上搭桥 ----------------

    /**
     * 湖 x 30..57、z 25..55、水 y 1..3；两岸都高出水面两格（脚高 6，同高：作者录像里那种一路搭过去的桥），东岸临水一道两级台阶（x 58 顶 y 3、x 59 顶 y 4）游上岸。
     * 兵带 64 块圆石、没有飞行物和珍珠，首领在东岸。直线 x 25..48 有 19 / 24 格下面是水：改前 voidAhead 当悬空、跳过只走路那一轮，
     * 兵直接在水上搭桥；改后应当跳下去游过去，湖面上空 y 4..5 一块都不放。
     * 首领先站在西岸兵旁边，兵换好物品 20 tick 后才挪到东岸（第一次跑兵在拿到圆石之前就搜好了路，测不到）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_swim_not_bridge", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void ac_swim_not_bridge(GameTestHelper ctx) {
        String tag = "AC-SWIM-NOBRIDGE", name = "gt_m_swnb";
        reset(ctx, 12111);
        arena(ctx, 20);
        TerrainFixture.enabled = true; // 许放块：测的就是有块时选不选搭桥
        GtFixtures.fillQuiet(ctx, 1, 1, 1, 77, 3, 77, Blocks.STONE.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 1, 4, 1, 29, 5, 77, Blocks.STONE.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 59, 4, 1, 59, 4, 77, Blocks.STONE.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 60, 4, 1, 77, 5, 77, Blocks.STONE.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 30, 1, 25, 57, 3, 55, Blocks.WATER.defaultBlockState());
        Vec3 lead = new Vec3(66.5, 6, 40.5), west = new Vec3(20.5, 6, 40.5);
        GtFixtures.master(ctx, name, west);
        MinecraftServer server = ctx.getLevel().getServer();
        Run r = new Run(tag);
        int[] wet = {0};
        ctx.failIfEver(() -> {
            if (r.failed != null) throw error(ctx, "%s", r.failed);
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (r.spawned) throw fail(ctx, r, name, tag + ": leader left");
                return;
            }
            Vec3 at = r.t0 >= 0 && ctx.getTick() - r.t0 >= 20 ? lead : west;
            if (m.position().distanceToSqr(ctx.absoluteVec(at)) > 1e-4) m.snapTo(ctx.absoluteVec(at));
            if (!r.spawned) {
                spawn(ctx, new Vec3(24.5, 6, 40.5), -90f, TroopFixture.SOLDIER, m.getUUID());
                r.spawned = true;
                return;
            }
            var us = units(ctx);
            if (us.isEmpty()) return;
            ServerPlayer q = us.getFirst();
            if (r.t0 < 0) {
                swimOnly(q);
                q.getInventory().setItem(8, new ItemStack(Items.COBBLESTONE, 64));
                nav(q).swim.tier(3);
                r.t0 = ctx.getTick();
            }
            long t = ctx.getTick() - r.t0;
            if (r.drowned() > 0) throw fail(ctx, r, name, tag + ": drowning damage at t=" + t);
            if (q.isInWater()) wet[0]++;
            // 改前：带改地形的搜索给出一条 30 块的桥（NavTrace：E FOUND … places=30），兵站上桥头才被看门狗丢掉、掉进水里游过去——看路的种类，不只看放没放块
            String kind = nav(q).pathKind();
            if (kind.equals("edit") || kind.equals("partialEdit"))
                throw fail(ctx, r, name, String.format(Locale.ROOT, "%s: planned a bridge over the water (kind=%s) at t=%d pos=%s", tag, kind, t, ctx.relativeVec(q.position())));
            if (t % 5 == 0) for (int x = 30; x <= 57; x++) for (int y = 4; y <= 5; y++) for (int z = 25; z <= 55; z++)
                if (!ctx.getLevel().getBlockState(ctx.absolutePos(new BlockPos(x, y, z))).isAir())
                    throw fail(ctx, r, name, String.format(Locale.ROOT, "%s: placed a block over the water at (%d,%d,%d) t=%d kind=%s", tag, x, y, z, t, nav(q).pathKind()));
            Vec3 rel = ctx.relativeVec(q.position());
            if (t % 50 == 0) log("%s t=%d pos=%s wet=%d step=%s kind=%s", tag, t, rel, wet[0], nav(q).stepDebug(), nav(q).pathKind());
            if (rel.x > lead.x - 9 && Math.hypot(rel.x - lead.x, rel.z - lead.z) <= 9 && q.onGround() && !q.isInWater()) {
                if (wet[0] == 0) throw fail(ctx, r, name, tag + ": arrived without touching the water");
                log("%s PASS t=%d wetTicks=%d", tag, t, wet[0]);
                pass(ctx, name);
                return;
            }
            if (t > 1000) throw fail(ctx, r, name, String.format(Locale.ROOT, "%s: not across after 1000 ticks: pos=%s step=%s kind=%s", tag, rel, nav(q).stepDebug(), nav(q).pathKind()));
        });
    }

    // ---------------- 封闭水域：两个平台，中间只能从水里过 ----------------

    /**
     * 封闭水池（x 22..56、z 32..48、水 y 1..3，四周石墙到 y 12，没有陆路），西平台 x 24..27（兵）、东岸 x 42..56（首领），中间 x = 38 一道石墙 y 3..12：
     * 墙底贴着水面，墙下 y 1..2 两格是水（桥面压在水上）。variant：deck = 如上；gap = 墙下再堵 y 1，只留 y 2 一格高的缝；
     * ice = 去掉墙下段，x 33..39 的水面 y 3 换成冰，冰上 x 38 仍有墙（7 格长的冰下水路，东边 x 40..41 留出水面好出来）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_swim_deck", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void ac_swim_under_deck(GameTestHelper ctx) {
        lagoon(ctx, "deck");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_swim_gap", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void ac_swim_one_high_gap(GameTestHelper ctx) {
        lagoon(ctx, "gap");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_swim_ice", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void ac_swim_under_ice(GameTestHelper ctx) {
        lagoon(ctx, "ice");
    }

    private void lagoon(GameTestHelper ctx, String variant) {
        String tag = "AC-SWIM-3 " + variant;
        if (skipWhenOff(ctx, tag)) return;
        reset(ctx, 12103 + variant.hashCode());
        arena(ctx, 20);
        TerrainFixture.enabled = false;
        GtFixtures.fillQuiet(ctx, 20, 1, 30, 58, 12, 50, Blocks.STONE.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 22, 4, 32, 56, 12, 48, Blocks.AIR.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 22, 1, 32, 56, 3, 48, Blocks.WATER.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 24, 1, 38, 27, 3, 42, Blocks.STONE.defaultBlockState());
        // 东边 x 42..56 整片是岸（首领的跟随阵位约 7 格，落在岸上；第一次跑东平台只有 6 × 5，阵位落在水里，兵游到阵位就停在水里）
        GtFixtures.fillQuiet(ctx, 42, 1, 32, 56, 3, 48, Blocks.STONE.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 38, 4, 32, 38, 12, 48, Blocks.STONE.defaultBlockState());
        switch (variant) {
            case "deck" -> GtFixtures.fillQuiet(ctx, 38, 3, 32, 38, 3, 48, Blocks.STONE.defaultBlockState());
            case "gap" -> {
                GtFixtures.fillQuiet(ctx, 38, 3, 32, 38, 3, 48, Blocks.STONE.defaultBlockState());
                GtFixtures.fillQuiet(ctx, 38, 1, 32, 38, 1, 48, Blocks.STONE.defaultBlockState());
            }
            default -> GtFixtures.fillQuiet(ctx, 33, 3, 32, 39, 3, 48, Blocks.ICE.defaultBlockState());
        }
        crossTo(ctx, tag, "gt_m_sw3" + variant.charAt(0), new Vec3(25.5, 4, 40.5), new Vec3(51.5, 4, 40.5), 900, variant.equals("gap") ? 38 : -1, 0);
    }

    /**
     * 兵从 start 出发、首领站在 lead：到首领 9 格内（跟随阵位约 7 格）、x &gt; 首领 x − 9 且站在地上算到。全程不许受溺水伤害。gapX ≥ 0：经过 x = gapX 那一列时兵必须是潜泳姿态（一格高的缝）
     */
    private void crossTo(GameTestHelper ctx, String tag, String name, Vec3 start, Vec3 lead, int limit, int gapX, long readyTick) {
        GtFixtures.master(ctx, name, lead);
        MinecraftServer server = ctx.getLevel().getServer();
        Run r = new Run(tag);
        int[] gap = {0, 0};
        ctx.failIfEver(() -> {
            if (r.failed != null) throw error(ctx, "%s", r.failed);
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (r.spawned) throw fail(ctx, r, name, tag + ": leader left");
                return;
            }
            if (m.position().distanceToSqr(ctx.absoluteVec(lead)) > 1e-4) m.snapTo(ctx.absoluteVec(lead));
            if (!r.spawned) {
                if (ctx.getTick() < readyTick) return;
                spawn(ctx, start, -90f, TroopFixture.SOLDIER, m.getUUID());
                r.spawned = true;
                return;
            }
            var us = units(ctx);
            if (us.isEmpty()) return;
            ServerPlayer q = us.getFirst();
            if (r.t0 < 0) {
                swimOnly(q);
                nav(q).swim.tier(3);
                r.swim0 = nav(q).swim.swimTicks;
                r.t0 = ctx.getTick();
            }
            long t = ctx.getTick() - r.t0;
            r.minAir = Math.min(r.minAir, q.getAirSupply());
            if (r.drowned() > 0) throw fail(ctx, r, name, tag + ": drowning damage at t=" + t + " pos=" + ctx.relativeVec(q.position()));
            Vec3 rel = ctx.relativeVec(q.position());
            if (gapX >= 0 && Math.floor(rel.x) == gapX) {
                gap[0]++;
                if (q.isVisuallySwimming()) gap[1]++;
            }
            if (t % 50 == 0) log("%s t=%d pos=%s air=%d swimming=%s pose=%s swim=%d step=%s kind=%s", tag, t, rel, q.getAirSupply(), q.isSwimming(), q.getPose(),
                    nav(q).swim.swimTicks - r.swim0, nav(q).stepDebug(), nav(q).pathKind());
            boolean there = rel.x > lead.x - 9 && Math.hypot(rel.x - lead.x, rel.z - lead.z) <= 9 && q.onGround() && !q.isInWater();
            if (there) {
                if (gapX >= 0 && gap[1] == 0) throw fail(ctx, r, name, tag + ": passed the gap column without the swim pose (" + gap[0] + " ticks there)");
                log("%s PASS t=%d minAir=%d swimTicks=%d surfacings=%d topUps=%d gapTicks=%d/%d", tag, t, r.minAir, nav(q).swim.swimTicks - r.swim0,
                        nav(q).swim.surfacings, nav(q).swim.topUps, gap[1], gap[0]);
                pass(ctx, name);
                return;
            }
            if (t > limit) throw fail(ctx, r, name, String.format(Locale.ROOT, "%s: not there after %d ticks: pos=%s air=%d step=%s kind=%s", tag, limit, rel, q.getAirSupply(),
                    nav(q).stepDebug(), nav(q).pathKind()));
        });
    }

    // ---------------- AC-SWIM-4 瀑布 / 上升气泡柱 ----------------

    /**
     * 下层：岸 y 1..3、池 x 22..42（+ x 43, z 40 一格）z 32..48 水 y 1..3；上层台地 x 43..58 y 4..9（脚高 10），台地上的池 x 44..45、z 39..41、水 y 8..9；
     * x 43、z 40 一口 1 × 1 的竖井 y 4..9 连着上下两池（四面石头）。waterfall：竖井顶 y 9 一格水源，往下流成瀑布；bubble：竖井整列水源、底下灵魂沙（上升气泡柱）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_swim_waterfall", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void ac_swim_waterfall(GameTestHelper ctx) {
        shaft(ctx, "waterfall");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_swim_bubble", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void ac_swim_bubble_column(GameTestHelper ctx) {
        shaft(ctx, "bubble");
    }

    private void shaft(GameTestHelper ctx, String variant) {
        String tag = "AC-SWIM-4 " + variant;
        if (skipWhenOff(ctx, tag)) return;
        reset(ctx, 12104 + variant.hashCode());
        arena(ctx, 24);
        TerrainFixture.enabled = false;
        GtFixtures.fillQuiet(ctx, 20, 1, 30, 58, 3, 50, Blocks.STONE.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 22, 1, 32, 42, 3, 48, Blocks.WATER.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 43, 4, 30, 58, 9, 50, Blocks.STONE.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 42, 4, 39, 42, 9, 41, Blocks.STONE.defaultBlockState());
        // 上池只有 2 × 3（第一次跑 7 × 9，阵位落在上池水里）
        GtFixtures.fillQuiet(ctx, 44, 8, 39, 45, 9, 41, Blocks.WATER.defaultBlockState());
        if (variant.equals("bubble")) {
            ctx.setBlock(new BlockPos(43, 0, 40), Blocks.SOUL_SAND);
            GtFixtures.fillQuiet(ctx, 43, 1, 40, 43, 9, 40, Blocks.BUBBLE_COLUMN.defaultBlockState().setValue(BubbleColumnBlock.DRAG_DOWN, false));
        } else {
            GtFixtures.fillQuiet(ctx, 43, 1, 40, 43, 3, 40, Blocks.WATER.defaultBlockState());
            GtFixtures.fillQuiet(ctx, 43, 4, 40, 43, 8, 40, Blocks.AIR.defaultBlockState());
            ctx.setBlock(new BlockPos(43, 9, 40), Blocks.WATER);
        }
        // 兵等 80 tick 再出：瀑布流到底 / 气泡柱成形
        crossTo(ctx, tag, "gt_m_sw4" + variant.charAt(0), new Vec3(21.5, 4, 40.5), new Vec3(54.5, 10, 40.5), 1200, -1, ctx.getTick() + 80);
    }

    // ---------------- AC-SWIM-5 比一口气长的水下通道 ----------------

    /**
     * 两个封闭的池（西 x 2..8、东 x 69..75，z 37..43，水 y 1..3，四周石墙到 y 12），只由一条 60 格长、一格见方、整段被盖住的水下通道（x 9..68、y 2、z 40）连着。
     * 60 格疾跑游泳约 336 tick &gt; 一口气 300：没有水下呼吸的兵不进（进去不超过 3 格），600 tick 内不受溺水伤害；水下呼吸 III 的兵游过去（到东池、眼睛出水）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_swim_tunnel", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_swim_tunnel_too_long(GameTestHelper ctx) {
        tunnel(ctx, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_swim_tunnel_resp", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void ac_swim_tunnel_respiration(GameTestHelper ctx) {
        tunnel(ctx, true);
    }

    private void tunnel(GameTestHelper ctx, boolean respiration) {
        String tag = "AC-SWIM-5 tunnel" + (respiration ? " respiration" : "");
        if (skipWhenOff(ctx, tag)) return;
        reset(ctx, respiration ? 12115 : 12105);
        arena(ctx, 20);
        TerrainFixture.enabled = false;
        GtFixtures.fillQuiet(ctx, 0, 1, 34, 78, 12, 46, Blocks.STONE.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 2, 1, 37, 8, 3, 43, Blocks.WATER.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 2, 4, 37, 8, 12, 43, Blocks.AIR.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 69, 1, 37, 75, 3, 43, Blocks.WATER.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 69, 4, 37, 75, 12, 43, Blocks.AIR.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 9, 2, 40, 68, 2, 40, Blocks.WATER.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 2, 1, 38, 3, 3, 42, Blocks.STONE.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 73, 1, 38, 75, 3, 42, Blocks.STONE.defaultBlockState());
        Vec3 start = new Vec3(2.5, 4, 40.5), lead = new Vec3(74.5, 4, 40.5);
        String name = "gt_m_sw5" + (respiration ? "r" : "n");
        GtFixtures.master(ctx, name, lead);
        MinecraftServer server = ctx.getLevel().getServer();
        Run r = new Run(tag);
        double[] deepest = {0};
        ctx.failIfEver(() -> {
            if (r.failed != null) throw error(ctx, "%s", r.failed);
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (r.spawned) throw fail(ctx, r, name, tag + ": leader left");
                return;
            }
            if (m.position().distanceToSqr(ctx.absoluteVec(lead)) > 1e-4) m.snapTo(ctx.absoluteVec(lead));
            if (!r.spawned) {
                spawn(ctx, start, -90f, TroopFixture.SOLDIER, m.getUUID());
                r.spawned = true;
                return;
            }
            var us = units(ctx);
            if (us.isEmpty()) return;
            ServerPlayer q = us.getFirst();
            if (r.t0 < 0) {
                swimOnly(q);
                nav(q).swim.tier(3);
                if (respiration) {
                    ItemStack helmet = new ItemStack(Items.NETHERITE_HELMET);
                    helmet.enchant(ctx.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                            .getOrThrow(net.minecraft.world.item.enchantment.Enchantments.RESPIRATION), 3);
                    q.setItemSlot(EquipmentSlot.HEAD, helmet);
                }
                r.t0 = ctx.getTick();
            }
            long t = ctx.getTick() - r.t0;
            r.minAir = Math.min(r.minAir, q.getAirSupply());
            Vec3 rel = ctx.relativeVec(q.position());
            if (rel.x >= 9 && rel.x < 69) deepest[0] = Math.max(deepest[0], rel.x - 9);
            if (r.drowned() > 0) throw fail(ctx, r, name, tag + ": drowning damage at t=" + t + " pos=" + rel);
            if (t % 50 == 0) log("%s t=%d pos=%s air=%d into=%.1f swimming=%s step=%s kind=%s", tag, t, rel, q.getAirSupply(), deepest[0], q.isSwimming(),
                    nav(q).stepDebug(), nav(q).pathKind());
            if (!respiration) {
                if (deepest[0] > 3) throw fail(ctx, r, name, String.format(Locale.ROOT, "%s: entered the tunnel %.1f blocks without the air for it (t=%d air=%d)", tag, deepest[0], t, q.getAirSupply()));
                if (t >= 600) {
                    log("%s PASS t=%d into=%.1f minAir=%d", tag, t, deepest[0], r.minAir);
                    pass(ctx, name);
                }
                return;
            }
            // 过了通道、到了东池、眼睛出水（东池很小，首领的跟随阵位可能落在东池水里，不要求上岸：11-12 第 6 次跑兵到了东池、停在水里的阵位上）
            if (rel.x >= 69 && !q.isUnderWater()) {
                log("%s PASS t=%d minAir=%d swimTicks=%d", tag, t, r.minAir, nav(q).swim.swimTicks);
                pass(ctx, name);
                return;
            }
            if (t > 1200) throw fail(ctx, r, name, String.format(Locale.ROOT, "%s: not through after 1200 ticks: pos=%s air=%d into=%.1f", tag, rel, q.getAirSupply(), deepest[0]));
        });
    }

    // ---------------- AC-SWIM-2 池底：潜下去打、再上来 ----------------

    /** 岸 y 1..6（脚高 7），7 × 7 的池 x 37..43、z 37..43、水 y 1..6（6 深），池底中间一个不动的尸壳；兵出生在池沿、看得见池底，200 tick 内选中靶子、选中后 60 tick 内下水。兵打中它 3 下后靶子撤掉，兵要回到岸上；全程不受溺水伤害 */
    @GameTest(environment = "fakesoldiers-gametest:ac_swim_pool", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void ac_swim_pool_bottom(GameTestHelper ctx) {
        String tag = "AC-SWIM-2 pool";
        if (skipWhenOff(ctx, tag)) return;
        reset(ctx, 12102);
        arena(ctx, 20);
        TerrainFixture.enabled = false;
        GtFixtures.fillQuiet(ctx, 20, 1, 30, 58, 6, 50, Blocks.STONE.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 37, 1, 37, 43, 6, 43, Blocks.WATER.defaultBlockState());
        // 兵出生在池边（x 36 是池沿那一列）、面朝池子：从这里看得见池底的靶子。v3-int3 门红（4ze0）：原来兵在 x 33.5 出生、跟随站到 (34.7, 7, 42.8)，
        // 池沿挡住看池底的视线（LosCache 700 tick 全是看不见），兵从没选中靶子；分支上那次是闲逛走到池边才看见（约 t 380）
        Vec3 lead = new Vec3(31.5, 7, 40.5), start = new Vec3(36.5, 7, 40.5);
        String name = "gt_m_sw2";
        GtFixtures.master(ctx, name, lead);
        MinecraftServer server = ctx.getLevel().getServer();
        Husk husk = dummy(ctx, new Vec3(40.5, 1, 40.5));
        Run r = new Run(tag);
        long[] firstHit = {-1}, gone = {-1}, seenAt = {-1}, wetAt = {-1}, swimAt = {-1};
        int[] hits0 = {-1};
        ctx.failIfEver(() -> {
            if (r.failed != null) throw error(ctx, "%s", r.failed);
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (r.spawned) throw fail(ctx, r, name, tag + ": leader left");
                return;
            }
            if (m.position().distanceToSqr(ctx.absoluteVec(lead)) > 1e-4) m.snapTo(ctx.absoluteVec(lead));
            if (!r.spawned) {
                spawn(ctx, start, -90f, TroopFixture.SOLDIER, m.getUUID());
                r.spawned = true;
                return;
            }
            var us = units(ctx);
            if (us.isEmpty()) return;
            ServerPlayer q = us.getFirst();
            if (r.t0 < 0) {
                swimOnly(q);
                nav(q).swim.tier(3);
                // 仅设置初始视角，后续选敌、下潜和返岸由 Bot 自己完成。
                q.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, husk.getEyePosition());
                hits0[0] = Hits.count(q, husk);
                r.t0 = ctx.getTick();
            }
            long t = ctx.getTick() - r.t0;
            r.minAir = Math.min(r.minAir, q.getAirSupply());
            Vec3 rel = ctx.relativeVec(q.position());
            if (r.drowned() > 0) throw fail(ctx, r, name, tag + ": drowning damage at t=" + t + " pos=" + rel);
            int hits = Hits.count(q, husk) - hits0[0];
            if (hits > 0 && firstHit[0] < 0) firstHit[0] = t;
            if (t % 50 == 0) log("%s t=%d pos=%s air=%d hits=%d swimming=%s swim=%d surfacings=%d", tag, t, rel, q.getAirSupply(), hits, q.isSwimming(),
                    nav(q).swim.swimTicks, nav(q).swim.surfacings);
            BotInput in = BotInput.of(q);
            if (in.aim != null && !Double.isFinite(in.aim.errorYaw()))
                throw fail(ctx, r, name, tag + ": non-finite aim state at t=" + t);
            // 看见靶子（目标层选中它）的 tick、之后第一次碰水与第一次潜泳姿态的 tick（4ze0：从看见到下水要在 DIVE_AFTER_SEEN 内）
            if (seenAt[0] < 0 && NullArmy.unitOf(q).targeting.current() == husk.getId()) seenAt[0] = t;
            if (seenAt[0] >= 0 && wetAt[0] < 0 && q.isInWater()) wetAt[0] = t;
            if (seenAt[0] >= 0 && swimAt[0] < 0 && q.isSwimming()) swimAt[0] = t;
            if (seenAt[0] < 0 && t > SEE_WITHIN) throw fail(ctx, r, name, String.format(Locale.ROOT, "%s: target not taken within %d ticks (pos=%s)", tag, SEE_WITHIN, rel));
            if (seenAt[0] >= 0 && wetAt[0] < 0 && t - seenAt[0] > DIVE_AFTER_SEEN)
                throw fail(ctx, r, name, String.format(Locale.ROOT, "%s: took the target at t=%d but not in the water %d ticks later (pos=%s)", tag, seenAt[0], DIVE_AFTER_SEEN, rel));
            if (gone[0] < 0 && (hits >= 3 || firstHit[0] >= 0 && t - firstHit[0] > 300)) {
                husk.discard();
                gone[0] = t;
                log("%s target removed t=%d hits=%d firstHit=%d minAir=%d", tag, t, hits, firstHit[0], r.minAir);
            }
            if (gone[0] >= 0 && q.onGround() && !q.isInWater() && rel.y >= 6.9) {
                log("%s PASS t=%d seen=%d inWater=%d (+%d) swimPose=%d firstHit=%d hits=%d back on land %d ticks after the target went, minAir=%d surfacings=%d swimTicks=%d",
                        tag, t, seenAt[0], wetAt[0], wetAt[0] - seenAt[0], swimAt[0], firstHit[0], hits, t - gone[0], r.minAir, nav(q).swim.surfacings, nav(q).swim.swimTicks);
                pass(ctx, name);
                return;
            }
            if (gone[0] < 0 && t > 700) throw fail(ctx, r, name, String.format(Locale.ROOT, "%s: hits %d after 700 ticks (pos=%s air=%d)", tag, hits, rel, q.getAirSupply()));
            if (gone[0] >= 0 && t - gone[0] > 500) throw fail(ctx, r, name, String.format(Locale.ROOT, "%s: not back on land 500 ticks after the target went (pos=%s air=%d)", tag, rel, q.getAirSupply()));
        });
    }

    /** AC-SWIM-2：出生后多少 tick 内要选中池底的靶子；选中后多少 tick 内要下水 */
    static final int SEE_WITHIN = 200, DIVE_AFTER_SEEN = 60;

    /** 谁打中了谁几下（AFTER_DAMAGE，攻击者 → 受害者） */
    static final class Hits {
        private static final java.util.Map<Long, Integer> COUNT = new java.util.HashMap<>();
        private static boolean registered;

        static synchronized void register() {
            if (registered) return;
            registered = true;
            ServerLivingEntityEvents.AFTER_DAMAGE.register((e, src, base, taken, blocked) -> {
                Entity a = src.getEntity();
                if (a == null || a == e) return;
                COUNT.merge(key(a, e), 1, Integer::sum);
            });
        }

        static long key(Entity a, Entity v) {
            return (long) a.getId() << 32 | (v.getId() & 0xFFFFFFFFL);
        }

        static int count(Entity a, Entity v) {
            register();
            return COUNT.getOrDefault(key(a, v), 0);
        }
    }

    /** 涉水接近岸上的敌人：看敌人、走出水、实际打中，三个条件都要满足。 */
    @GameTest(environment = "fakesoldiers-gametest:ac_swim_fight_shore", structure = "fakesoldiers-gametest:arena_open", maxTicks = 600)
    public void ac_swim_fight_shore(GameTestHelper ctx) {
        reset(ctx, 12137);
        arena(ctx, 20);
        MinecraftServer server = ctx.getLevel().getServer();
        GtFixtures.fillQuiet(ctx, 20, 1, 30, 60, 3, 50, Blocks.STONE.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 25, 3, 31, 39, 3, 49, Blocks.WATER.defaultBlockState());
        Husk enemy = LeaderOrderGameTests.calm(ctx, net.minecraft.world.entity.EntityType.HUSK, new Vec3(44.5, 4, 41.5));
        String name = "SwShore";
        var src = server.createCommandSourceStack().withSuppressedOutput();
        ctx.assertTrue(PvpBench.spawn(src, ctx.getLevel(), ctx.absoluteVec(new Vec3(32.5, 3, 40.5)), -90f,
                name, McTiers.kitId("sword"), 3), "spawn refused " + name);
        int[] sample = new int[2];
        long[] start = {-1};
        Hits.register();
        ctx.failIfEver(() -> {
            ServerPlayer bot = PvpBench.online(server, name);
            if (bot == null || bot.tickCount < PvpBenchGameTests.JOIN_AGE || start[0] == -2) return;
            if (start[0] < 0) {
                swimOnly(bot);
                PvpBench.configure(bot, null, enemy.getUUID());
                PvpBench.release(bot);
                start[0] = ctx.getTick();
                return;
            }
            var in = BotInput.of(bot);
            if (bot.isInWater() && !bot.isUnderWater() && !bot.isSwimming() && !in.swimDriven && bot.getDeltaMovement().horizontalDistance() > 0.01) {
                sample[0]++;
                Vec3 toward = enemy.getEyePosition().subtract(bot.getEyePosition()).normalize();
                if ("aimTrack".equals(in.lookBy) && bot.getLookAngle().dot(toward) > 0.94) sample[1]++;
            }
            long t = ctx.getTick() - start[0];
            boolean hit = Hits.count(bot, enemy) > 0;
            if (!hit && t < 400) return;
            boolean ashore = !bot.isInWater() && ctx.relativeVec(bot.position()).x >= 40;
            log("AC-SWIM-SHORE t=%d wetMoving=%d tracking=%d ashore=%s hit=%s", t, sample[0], sample[1], ashore, hit);
            start[0] = -2;
            PvpBench.dismiss(server, name);
            enemy.discard();
            ctx.assertTrue(sample[1] >= 3, "no sustained tracking during wet approach: " + sample[1] + "/" + sample[0]);
            ctx.assertTrue(ashore && hit, "failed to leave water and land a hit");
            finish(ctx);
        });
    }

    // ---------------- AC-SWIM-7 运河里对打（对照：同样的夹具在平地上） ----------------

    /** 兵对兵（PvpBench 出兵、sword kit、档 3 对档 3，互为敌对队伍互相锁定）：canal = 20 宽 3 深的水里，两名都在水面出生、相距 10 格；land = 同位置平地。记 600 tick 的命中 */
    @GameTest(environment = "fakesoldiers-gametest:ac_swim_fight_canal", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void ac_swim_fight_canal(GameTestHelper ctx) {
        fight(ctx, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_swim_fight_land", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void ac_swim_fight_land(GameTestHelper ctx) {
        fight(ctx, false);
    }

    /** 作者 12-01 截图「这俩人互相绕圈圈好久没出手」：Saparata（剑 + 双盾）对 NULL 兵（剑盾），浅水与陆地 */
    @GameTest(environment = "fakesoldiers-gametest:ac_shield_duel_shallow", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_shield_duel_shallow(GameTestHelper ctx) {
        fight(ctx, true, 1, "person:Saparata.cinder_leader", "troop:null_soldier.spoke", 1200, "AC-SHIELD-DUEL shallow");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_shield_duel_land", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_shield_duel_land(GameTestHelper ctx) {
        fight(ctx, false, 1, "person:Saparata.cinder_leader", "troop:null_soldier.spoke", 1200, "AC-SHIELD-DUEL land");
    }

    /**
     * 12-01 录像：Saparata（斧）对 NULL 兵（斧），两边都没举盾，在浅水里贴脸站了 ~16.8 s 没出手。同上两套 kit，量"手拿斧、目标 3.5 格内没举盾、自己没挥手"的最长连续 tick
     * 与"两边都在 3 格内、都没举盾、谁都没挥手"的最长连续 tick；后者 &gt; 100 tick 判红。磁带写 BenchStats.dir()/axe_standoff_&lt;水/陆&gt;.csv
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_axe_standoff_shallow", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_axe_standoff_shallow(GameTestHelper ctx) {
        fight(ctx, true, 1, "person:Saparata.cinder_leader", "troop:null_soldier.spoke", 1200, "AC-AXE-STANDOFF shallow");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_axe_standoff_land", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_axe_standoff_land(GameTestHelper ctx) {
        fight(ctx, false, 1, "person:Saparata.cinder_leader", "troop:null_soldier.spoke", 1200, "AC-AXE-STANDOFF land");
    }

    /** 录像里两人脚下 y 在 61.2–61.8 之间起伏、不着地（2 格以上深水里踩水，不是游泳姿态）：2 格深与 3 格深 */
    @GameTest(environment = "fakesoldiers-gametest:ac_axe_standoff_wade", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_axe_standoff_wade(GameTestHelper ctx) {
        fight(ctx, true, 2, "person:Saparata.cinder_leader", "troop:null_soldier.spoke", 1200, "AC-AXE-STANDOFF wade");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_axe_standoff_deep", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_axe_standoff_deep(GameTestHelper ctx) {
        fight(ctx, true, 3, "person:Saparata.cinder_leader", "troop:null_soldier.spoke", 1200, "AC-AXE-STANDOFF deep");
    }

    static final String TEAM_A = "sw_a", TEAM_B = "sw_b";
    static final int FIGHT_TICKS = 600;
    static final int AXE_STANDOFF_MAX = 100;

    private void fight(GameTestHelper ctx, boolean water) {
        fight(ctx, water, 3, McTiers.kitId("sword"), McTiers.kitId("sword"), FIGHT_TICKS, "AC-SWIM-7 " + (water ? "canal" : "land"));
    }

    private void fight(GameTestHelper ctx, boolean water, int depth, String kitA, String kitB, int fightTicks, String tag) {
        boolean shallow = depth < 3;
        reset(ctx, water ? 12107 : 12117);
        arena(ctx, 20);
        MinecraftServer server = ctx.getLevel().getServer();
        GtFixtures.fillQuiet(ctx, 20, 1, 30, 60, 3, 50, Blocks.STONE.defaultBlockState());
        if (water) GtFixtures.fillQuiet(ctx, 30, 4 - depth, 30, 50, 3, 50, Blocks.WATER.defaultBlockState());
        Vec3 a = new Vec3(35.5, water && !shallow ? 3.2 : 4, 40.5), b = new Vec3(45.5, water && !shallow ? 3.2 : 4, 40.5);
        PvpBench.team(server, TEAM_A, ChatFormatting.RED);
        PvpBench.team(server, TEAM_B, ChatFormatting.BLUE);
        GtFixtures.enemyTeam(TEAM_A, true);
        GtFixtures.enemyTeam(TEAM_B, true);
        String na = water ? "SwFcA" : "SwFlA", nb = water ? "SwFcB" : "SwFlB";
        var src = server.createCommandSourceStack().withSuppressedOutput();
        ctx.assertTrue(PvpBench.spawn(src, ctx.getLevel(), ctx.absoluteVec(a), -90f, na, kitA, 3), "spawn refused " + na);
        ctx.assertTrue(PvpBench.spawn(src, ctx.getLevel(), ctx.absoluteVec(b), 90f, nb, kitB, 3), "spawn refused " + nb);
        ServerPlayer[] bots = new ServerPlayer[2];
        long[] st = {0, -1};
        int[] h0 = new int[2], drown0 = {SwimControl.drownEvents};
        int[] wetTicks = {0}, flips = {0, 0}, blockTicks = {0, 0}, gap = {0, 0, 0};
        // 斧僵持：{A 手拿斧空等当前, A 最长, B 当前, B 最长, 互不出手当前, 互不出手最长, 最长那段的结束 tick}；swung = 上一 tick 的 {swinging, swingTime}
        int[] axeIdle = new int[7], swung = new int[4];
        boolean standoff = tag.startsWith("AC-AXE-STANDOFF");
        net.minecraft.world.entity.Pose[] pose = new net.minecraft.world.entity.Pose[2];
        ctx.failIfEver(() -> {
            if (st[0] == 2) return;
            for (int i = 0; i < 2; i++) if (bots[i] == null) bots[i] = PvpBench.online(server, i == 0 ? na : nb);
            if (bots[0] == null || bots[1] == null) return;
            if (st[0] == 0) {
                if (st[1] < 0) {
                    PvpBench.configure(bots[0], TEAM_A, bots[1].getUUID());
                    PvpBench.configure(bots[1], TEAM_B, bots[0].getUUID());
                    st[1] = 0;
                }
                if (bots[0].tickCount < PvpBenchGameTests.JOIN_AGE || bots[1].tickCount < PvpBenchGameTests.JOIN_AGE) return;
                PvpBench.release(bots[0]);
                PvpBench.release(bots[1]);
                h0[0] = Hits.count(bots[0], bots[1]);
                h0[1] = Hits.count(bots[1], bots[0]);
                if (standoff) try {
                    java.nio.file.Path dir = io.github.noncontextual.playerecho.dev.BenchStats.dir();
                    io.github.noncontextual.playerecho.dev.TapeRecorder.startAuto(dir.resolve("axe_standoff_" + (water ? "d" + depth : "land") + ".csv"));
                    log("%s tape ids A=%d B=%d", tag, bots[0].getId(), bots[1].getId());
                } catch (java.io.IOException e) {
                    throw new IllegalStateException(e);
                }
                st[0] = 1;
                st[1] = ctx.getTick();
                return;
            }
            long t = ctx.getTick() - st[1];
            if (bots[0].isInWater() || bots[1].isInWater()) wetTicks[0]++;
            // 作者 12-01「水里的战斗在游泳姿态和普通姿态切换太频闪」：数姿态切换次数
            for (int i = 0; i < 2; i++) {
                var now = bots[i].getPose();
                if (pose[i] != null && now != pose[i]) {
                    flips[i]++;
                    var in = io.github.noncontextual.playerecho.input.BotInput.of(bots[i]);
                    log("%s FLIP %s %s->%s moveBy=%s swimDriven=%s sprint=%s clientSprint=%s underwater=%s eyeInWater=%s primary=%s", tag, i == 0 ? "A" : "B", pose[i], now,
                            in == null ? "-" : in.moveBy, in != null && in.swimDriven, in != null && in.sprint, io.github.noncontextual.playerecho.input.BotInput.clientSprinting(bots[i]),
                            bots[i].isUnderWater(), bots[i].isEyeInFluid(net.minecraft.tags.FluidTags.WATER),
                            io.github.noncontextual.playerecho.army.NullArmy.unitOf(bots[i]) == null ? "-" : BrainProbe.of(io.github.noncontextual.playerecho.army.NullArmy.unitOf(bots[i])).primarySkill());
                }
                pose[i] = now;
            }
            int ha = Hits.count(bots[0], bots[1]) - h0[0], hb = Hits.count(bots[1], bots[0]) - h0[1];
            for (int i = 0; i < 2; i++) if (bots[i].isBlocking()) blockTicks[i]++;
            boolean[] sw = new boolean[2];
            for (int i = 0; i < 2; i++) {
                sw[i] = bots[i].swinging && (swung[2 * i] == 0 || bots[i].swingTime < swung[2 * i + 1]);
                swung[2 * i] = bots[i].swinging ? 1 : 0;
                swung[2 * i + 1] = bots[i].swingTime;
            }
            double d = bots[0].distanceTo(bots[1]);
            for (int i = 0; i < 2; i++) {
                boolean idle = bots[i].getMainHandItem().getItem() instanceof net.minecraft.world.item.AxeItem && d <= 3.5 && !bots[1 - i].isBlocking() && !sw[i];
                axeIdle[2 * i] = idle ? axeIdle[2 * i] + 1 : 0;
                if (axeIdle[2 * i] == 40) log("%s AXE-IDLE %s t=%d dist=%.2f primary=%s atk=%.2f wet=%s", tag, i == 0 ? "A" : "B", t, d,
                        io.github.noncontextual.playerecho.army.NullArmy.unitOf(bots[i]) == null ? "-" : BrainProbe.of(io.github.noncontextual.playerecho.army.NullArmy.unitOf(bots[i])).primarySkill(),
                        bots[i].getAttackStrengthScale(0.5f), bots[i].isInWater());
                if (axeIdle[2 * i] > 0 && axeIdle[2 * i] % 50 == 0) {
                    var u = io.github.noncontextual.playerecho.army.NullArmy.unitOf(bots[i]);
                    var sh = u == null ? null : u.shadow;
                    var sn = sh == null ? null : sh.snap;
                    log("%s AXE-DIAG %s t=%d phase=%s style=%s engage=%s ground=%s inWater=%s chaseCrit=%s", tag, i == 0 ? "A" : "B", t, sn == null ? "-" : sn.fight.phase,
                            sn == null ? "-" : sn.fight.style, sh == null || sh.engage == null ? "-" : sh.engage.currentKey(), bots[i].onGround(), bots[i].isInWater(), sn != null && sn.host.chaseCrit);
                    var tr = sh == null || sh.engage == null ? null : sh.engage.selector().lastTrace();
                    if (tr != null) log("%s AXE-SEL %s age=%d chosen=%s rows=%s", tag, i == 0 ? "A" : "B", sn == null ? -1 : sn.tick - tr.tick(), tr.chosen(), tr.rows());
                }
                axeIdle[2 * i + 1] = Math.max(axeIdle[2 * i + 1], axeIdle[2 * i]);
            }
            boolean mutual = d <= 3.0 && !bots[0].isBlocking() && !bots[1].isBlocking() && !sw[0] && !sw[1];
            axeIdle[4] = mutual ? axeIdle[4] + 1 : 0;
            if (axeIdle[4] > axeIdle[5]) { axeIdle[5] = axeIdle[4]; axeIdle[6] = (int) t; }
            // gap = {上次有人打中的 tick, 最长空档, 上一 tick 的总命中}
            if (ha + hb != gap[2]) { gap[2] = ha + hb; gap[0] = (int) t; }
            gap[1] = Math.max(gap[1], (int) t - gap[0]);
            if (t % 100 == 0) log("%s t=%d A=%s B=%s hits A->B %d B->A %d swimming %s/%s", tag, t, ctx.relativeVec(bots[0].position()), ctx.relativeVec(bots[1].position()),
                    ha, hb, bots[0].isSwimming(), bots[1].isSwimming());
            boolean dead = !bots[0].isAlive() || !bots[1].isAlive();
            if (t >= fightTicks || dead) {
                st[0] = 2;
                double per = 100.0 * (ha + hb) / Math.max(1, t);
                log("%s RESULT ticks=%d hits A->B %d B->A %d = %.1f hits / 100 ticks, ticks with someone in water %d, drowning %d, swim pose ticks A %d B %d, pose flips A %d B %d, longest no-hit gap %d, blocking ticks A %d B %d, dist %.1f",
                        tag, t, ha, hb, per, wetTicks[0], SwimControl.drownEvents - drown0[0], nav(bots[0]).swim.swimTicks, nav(bots[1]).swim.swimTicks, flips[0], flips[1], gap[1], blockTicks[0], blockTicks[1], bots[0].distanceTo(bots[1]));
                GtFixtures.enemyTeam(TEAM_A, false);
                GtFixtures.enemyTeam(TEAM_B, false);
                PvpBench.dismiss(server, na);
                PvpBench.dismiss(server, nb);
                if (standoff) {
                    io.github.noncontextual.playerecho.dev.TapeRecorder.stopAuto();
                    log("%s STANDOFF longest axe-idle A %d B %d, longest mutual no-swing within 3 blocks %d (ending t=%d)", tag, axeIdle[1], axeIdle[3], axeIdle[5], axeIdle[6]);
                    if (axeIdle[5] > AXE_STANDOFF_MAX) throw error(ctx, "%s: %d ticks within 3 blocks with nobody blocking and nobody swinging (max %d)", tag, axeIdle[5], AXE_STANDOFF_MAX);
                }
                if (SwimControl.drownEvents - drown0[0] > 0) throw error(ctx, "%s: drowning damage", tag);
                if (tag.startsWith("AC-SWIM-7") && water && (ha == 0 || hb == 0)) throw error(ctx, "%s: no exchange of hits in %d ticks (A->B %d, B->A %d)", tag, t, ha, hb);
                finish(ctx);
            }
        });
    }
}
