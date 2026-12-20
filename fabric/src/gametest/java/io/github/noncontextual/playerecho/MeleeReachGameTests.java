package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.dev.BenchStats;
import io.github.noncontextual.playerecho.dev.TapeRecorder;
import io.github.noncontextual.playerecho.brain.skill.melee.Footwork;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/**
 * 群聊 #8「王牌 null 的攻击距离好像没 3 格」/ first_principles_1104 D4：一名士兵对一名来回走动（会退出触及）的敌方假人，
 * 记每次命中时的 眼睛→碰撞箱 距离（原版触及口径）与 中心水平距离（录像 hitDistance 口径）。
 * gated = 现行习惯（spacing.hitDistance 出手距离约束在）；ungated = 把 spacing.hitDistance 设到 99（约束失效），其余相同。
 * melee_edge_*（R4-10，AC-MELEE-EDGE-1 / 2）：按打法（击退流 / 暴击流）× 档分组，对手来回走或会还手，见 edge(...)。
 */
public class MeleeReachGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_melee_reach_gated", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400, required = false)
    public void melee_reach_gated(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return; run(ctx, false); }

    @GameTest(environment = "fakesoldiers-gametest:ac_melee_reach_ungated", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400, required = false)
    public void melee_reach_ungated(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return; run(ctx, true); }

    private static void run(GameTestHelper ctx, boolean ungated) {
        SoldierGameTests.reset(ctx, ungated ? 9402 : 9401);
        SoldierGameTests.arena(ctx, 3);
        var server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        if (board.getPlayerTeam("gt_law") == null) board.addPlayerTeam("gt_law");
        GtFixtures.enemyTeam("gt_law", true);
        String target = ungated ? "GtReachU" : "GtReachG";
        SoldierGameTests.spawn(ctx, new Vec3(30.5, 1, 40.5), -90f, TroopFixture.SOLDIER, null);
        CritFixGameTests.spawn(ctx, target, new Vec3(36.5, 1, 40.5), 90);
        ServerPlayer[] bot = {null};
        boolean[] ready = {false};
        long[] start = {-1};
        List<Double> eyeBox = new ArrayList<>(), center = new ArrayList<>();
        int[] lastHurt = {0}, ready2 = {0};
        Map<String, Integer> idle = new TreeMap<>();
        ctx.failIfEver(() -> {
            var t = server.getPlayerList().getPlayerByName(target);
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null || t == null || t.tickCount < 3) return;
            var p = bot[0];
            if (!ready[0]) {
                board.addPlayerToTeam(t.getScoreboardName(), board.getPlayerTeam("gt_law"));
                t.getInventory().clearContent();
                t.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                t.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                t.setHealth(1024);
                if (ungated) NullArmy.setHabit(p.getName().getString(), "spacing.hitDistance", "99");
                ready[0] = true;
                start[0] = ctx.getTick();
                return;
            }
            long age = ctx.getTick() - start[0];
            // Target really walks (Carpet move, vanilla physics; teleporting kept it "airborne" and faked pCrit waits):
            // backward / forward every 30 ticks, so it keeps leaving and re-entering reach like a spacing player.
            if (age % 30 == 0) CritFixGameTests.command(ctx, "player " + target + ((age / 30) % 2 == 0 ? " move backward" : " move forward"));
            if (age % 30 == 0) CritFixGameTests.command(ctx, "player " + target + " look at " + String.format(Locale.ROOT, "%.2f %.2f %.2f", p.getX(), p.getEyeY(), p.getZ()));
            if (age % 20 == 0) t.setHealth(1024);
            if (t.hurtTime > lastHurt[0] && t.getLastHurtByMob() == p) {
                Vec3 eye = p.getEyePosition();
                AABB b = t.getBoundingBox();
                double dx = Math.max(0, Math.max(b.minX - eye.x, eye.x - b.maxX)), dy = Math.max(0, Math.max(b.minY - eye.y, eye.y - b.maxY)),
                        dz = Math.max(0, Math.max(b.minZ - eye.z, eye.z - b.maxZ));
                eyeBox.add(Math.sqrt(dx * dx + dy * dy + dz * dz));
                center.add(Math.hypot(t.getX() - p.getX(), t.getZ() - p.getZ()));
            }
            lastHurt[0] = t.hurtTime;
            {
                Vec3 eye = p.getEyePosition();
                AABB b2 = t.getBoundingBox();
                double ex = Math.max(0, Math.max(b2.minX - eye.x, eye.x - b2.maxX)), ey = Math.max(0, Math.max(b2.minY - eye.y, eye.y - b2.maxY)),
                        ez = Math.max(0, Math.max(b2.minZ - eye.z, eye.z - b2.maxZ));
                if (p.getAttackStrengthScale(0.5f) >= 0.9f && Math.sqrt(ex * ex + ey * ey + ez * ez) <= 2.9 && t.hurtTime == 0) {
                    ready2[0]++;
                    var why = io.github.noncontextual.playerecho.brain.BrainSystem.why(p.getUUID());
                    idle.merge(why == null ? "noBrain" : why.situation() + "/" + why.winner() + (why.targetId() < 0 ? "/noTarget" : why.targetVisible() ? "" : "/unseen"), 1, Integer::sum);
                }
            }
            if (age < 1200) return;
            Collections.sort(eyeBox);
            Collections.sort(center);
            SoldierGameTests.log("MELEE-REACH %s hits=%d eyeBox p50=%.2f p90=%.2f max=%.2f | center p50=%.2f p90=%.2f max=%.2f | over2.6eye=%d",
                    ungated ? "ungated" : "gated", eyeBox.size(), q(eyeBox, .5), q(eyeBox, .9), q(eyeBox, 1), q(center, .5), q(center, .9), q(center, 1),
                    eyeBox.stream().filter(d -> d > 2.6).count());
            SoldierGameTests.log("MELEE-REACH %s readyNotHitTicks=%d by %s", ungated ? "ungated" : "gated", ready2[0], idle);
            CritFixGameTests.kill(ctx, target);
            SoldierGameTests.finish(ctx);
        });
    }

    // ---------------- R4-10 近战两种打法的走位（AC-MELEE-EDGE-1 / 2，design/v3_fixes_1105.md） ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_melee_edge_knock_t3_walk", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600, required = true)
    public void melee_edge_knock_t3_walk(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return; edge(ctx, Footwork.KNOCK, 3, false, 9411); }

    @GameTest(environment = "fakesoldiers-gametest:ac_melee_edge_knock_t3_fight", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600, required = true)
    public void melee_edge_knock_t3_fight(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return; edge(ctx, Footwork.KNOCK, 3, true, 9412); }

    @GameTest(environment = "fakesoldiers-gametest:ac_melee_edge_knock_t2_fight", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600, required = true)
    public void melee_edge_knock_t2_fight(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return; edge(ctx, Footwork.KNOCK, 2, true, 9413); }

    @GameTest(environment = "fakesoldiers-gametest:ac_melee_edge_knock_t1_fight", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600, required = true)
    public void melee_edge_knock_t1_fight(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return; edge(ctx, Footwork.KNOCK, 1, true, 9414); }

    @GameTest(environment = "fakesoldiers-gametest:ac_melee_edge_crit_t3_walk", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600, required = false)
    public void melee_edge_crit_t3_walk(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return; edge(ctx, Footwork.CRIT, 3, false, 9421); }

    @GameTest(environment = "fakesoldiers-gametest:ac_melee_edge_crit_t3_fight", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600, required = false)
    public void melee_edge_crit_t3_fight(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return; edge(ctx, Footwork.CRIT, 3, true, 9422); }

    @GameTest(environment = "fakesoldiers-gametest:ac_melee_edge_crit_t1_fight", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600, required = false)
    public void melee_edge_crit_t1_fight(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return; edge(ctx, Footwork.CRIT, 1, true, 9423); }

    /** engage 表里的出手候选：分组时只留本组的打法，其余权重钉 0（setPref 在桶之后覆盖） */
    private static final String[] HIT_SKILLS = {"critTiming", "sprintHit", "plainHit", "axeBreak", "hitSelect", "tradeHit", "pCrit", "backstab", "kbDisplacement", "hitBait"};
    /** 击退流各档 knock.edge 的中心（defaults.json knock.edge.byTier；最好的兵出兵时按档 3 抽，这里按组的档改） */
    private static final double[] EDGE = {2.4, 2.6, 2.75, 2.9};
    /** AC-1b-11 的出手带（录像 8 人出手距离中位，中心水平距离口径） */
    private static final double CRIT_LO = 1.47, CRIT_HI = 2.53;

    /**
     * 一名最好的兵（习惯取中心）只用一种打法（style），对一名敌方假人 60 s：walk = 来回走（每 30 tick 前进 / 后退，会退出触及）；
     * fight = 会还手（每 2 tick 看着兵、每 13 tick 空手打一下，前进 30 / 后退 20 tick 压过来；兵每 20 tick 回满血，免得转去回血）。
     * 出手距离按出手前一 tick 的几何（挨打那 tick 已带上击退）：眼→碰撞箱（原版触及口径）与中心水平距离（录像口径）。
     * 击退流的边缘口径同 inReach（design/v3_fixes_1105.md R4-10「边缘距离一律用 眼→碰撞箱（与 inReach 同口径）」）= 眼→兵的客户端画出来的碰撞箱
     * （Sight.seenBox，准星射线也打它）；服务端碰撞箱的距离只打日志：对手以走路速度迎面来时画出来的落后约 3 tick（0.65 格），原版准星打得到时服务端距离最多约 2.35。
     * 击退流：出手 眼→画出来的碰撞箱 p50 ∈ [edge − 0.15, 3.0]；冷却没到出手点（< 本兵 cooldownTarget）且在控距的 tick，同口径中位 ≥ edge。
     * 本组之外的打法偏好钉 0（style.knock / style.crit），走位跟打法走（S2b A35）。
     * 暴击流：出手中心水平距离 p50 ∈ AC-1b-11 出手带；起跳 ≥ 20 次时实际换边率与本兵 crit.sideSwitchP 差 ≤ 0.15。出手 ≥ 10 次
     */
    private static void edge(GameTestHelper ctx, String style, int tier, boolean fight, long seed) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.bestBot();
        SoldierGameTests.arena(ctx, 3);
        var server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        if (board.getPlayerTeam("gt_law") == null) board.addPlayerTeam("gt_law");
        GtFixtures.enemyTeam("gt_law", true);
        boolean knock = Footwork.KNOCK.equals(style);
        String target = "GtEdge" + (knock ? "K" : "C") + tier + (fight ? "F" : "W");
        String group = (knock ? "knock" : "crit") + " t" + tier + (fight ? " fight" : " walk");
        SoldierGameTests.spawn(ctx, new Vec3(30.5, 1, 40.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        boolean[] targetSpawned = {false};
        Footwork[] fw = {null};
        long[] start = {-1};
        int[] lastHurt = {0}, base = {0, 0};
        double[] habit = {Double.NaN, Double.NaN, 0.9}, prev = {Double.NaN, Double.NaN};
        List<Double> hitEye = new ArrayList<>(), hitCenter = new ArrayList<>(), waitEye = new ArrayList<>(), hitServer = new ArrayList<>();
        double[] prevServer = {Double.NaN};
        ctx.failIfEver(() -> {
            // 对手在兵上线之后才生成：两边都异步上线、先上线的先 tick，谁先 tick 决定击退落在兵这一步之前还是之后（acc091 对手先上线：
            // 兵一次都没看到 hurtTime 10、跳击退机会 0、冷却中距离中位 2.68；另外 23 次都是兵先上线，2.79–3.31）。判据按兵先 tick 标定，这里钉住顺序
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null) return;
            if (!targetSpawned[0]) {
                targetSpawned[0] = true;
                CritFixGameTests.spawn(ctx, target, new Vec3(36.5, 1, 40.5), 90);
                return;
            }
            var t = server.getPlayerList().getPlayerByName(target);
            if (t == null || t.tickCount < 3) return;
            var p = bot[0];
            if (start[0] < 0) {
                board.addPlayerToTeam(t.getScoreboardName(), board.getPlayerTeam("gt_law"));
                t.getInventory().clearContent();
                t.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                t.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                t.setHealth(1024);
                String name = p.getName().getString();
                for (String k : HIT_SKILLS) NullArmy.setPref(name, "engage", k, k.equals(style) ? 1 : 0);
                NullArmy.setHabit(name, knock ? "style.crit" : "style.knock", "0");
                NullArmy.setHabit(name, knock ? "tier.sprintReset" : "tier.jumpCrit", String.valueOf(tier));
                if (knock) NullArmy.setHabit(name, "knock.edge", String.valueOf(EDGE[tier]));
                // 换边率只量起跳换边：AD-tap 的快速换向另算（最好的兵本来就是 0）
                NullArmy.setHabit(name, "strafe.adTap.use", "0");
                var h = NullArmy.unitOf(p).habits.profile();
                habit[0] = h.num("knock.edge", Double.NaN);
                habit[1] = h.num("crit.sideSwitchP", Double.NaN);
                habit[2] = h.num("cooldownTarget", 0.9);
                fw[0] = BrainProbe.of(p).legacy("shadow.footwork", Footwork.class);
                base[0] = fw[0].jumps;
                base[1] = fw[0].switches;
                start[0] = ctx.getTick();
                // 决策磁带（pvp_092b E3：暴击流跳劈交出的命中里暴击占比；击退流逐 tick 的 rdist / 蓄力 / 走位赢家，red_ledger 查控距）；不要求 debug
                {
                    try {
                        TapeRecorder.startAuto(BenchStats.dir().resolve("edge_" + group.replace(' ', '_') + ".csv"));
                    } catch (java.io.IOException e) {
                        throw new IllegalStateException("edge tape", e);
                    }
                }
                return;
            }
            long age = ctx.getTick() - start[0];
            if (fight) {
                if (age % 2 == 0) CritFixGameTests.command(ctx, "player " + target + " look at " + String.format(Locale.ROOT, "%.2f %.2f %.2f", p.getX(), p.getEyeY(), p.getZ()));
                if (age % 50 == 0) CritFixGameTests.command(ctx, "player " + target + " move forward");
                if (age % 50 == 30) CritFixGameTests.command(ctx, "player " + target + " move backward");
                if (age % 13 == 0) CritFixGameTests.command(ctx, "player " + target + " attack once");
                if (age % 20 == 0) p.setHealth(p.getMaxHealth());
            } else {
                if (age % 30 == 0) CritFixGameTests.command(ctx, "player " + target + ((age / 30) % 2 == 0 ? " move backward" : " move forward"));
                if (age % 30 == 0) CritFixGameTests.command(ctx, "player " + target + " look at " + String.format(Locale.ROOT, "%.2f %.2f %.2f", p.getX(), p.getEyeY(), p.getZ()));
            }
            if (age % 20 == 0) t.setHealth(1024);
            double eye = eyeToBox(p.getEyePosition(), Sight.seenBox(p, t)), serverEye = eyeToBox(p.getEyePosition(), t.getBoundingBox()),
                    center = Math.hypot(t.getX() - p.getX(), t.getZ() - p.getZ());
            if (t.hurtTime > lastHurt[0] && t.getLastHurtByMob() == p && style.equals(fw[0].style()) && !Double.isNaN(prev[0])) {
                hitEye.add(prev[0]);
                hitCenter.add(prev[1]);
                hitServer.add(prevServer[0]);
            }
            lastHurt[0] = t.hurtTime;
            if (knock && fw[0].knock(server.getTickCount()) && p.getAttackStrengthScale(0.5f) < habit[2]) waitEye.add(eye);
            prev[0] = eye;
            prev[1] = center;
            prevServer[0] = serverEye;
            if (age < 1200) return;
            TapeRecorder.stopAuto();
            Collections.sort(hitEye);
            Collections.sort(hitCenter);
            Collections.sort(waitEye);
            Collections.sort(hitServer);
            int jumps = fw[0].jumps - base[0], switches = fw[0].switches - base[1];
            double rate = jumps == 0 ? Double.NaN : switches / (double) jumps;
            SoldierGameTests.log("MELEE-EDGE %s hits=%d eyeBox(seen) p50=%.2f p10=%.2f p90=%.2f | eyeBox(server) p50=%.2f p10=%.2f p90=%.2f | center p50=%.2f | edge=%.2f waitTicks=%d waitEye p50=%.2f | jumps=%d switches=%d rate=%.2f sideSwitchP=%.2f",
                    group, hitEye.size(), q(hitEye, .5), q(hitEye, .1), q(hitEye, .9), q(hitServer, .5), q(hitServer, .1), q(hitServer, .9), q(hitCenter, .5),
                    habit[0], waitEye.size(), q(waitEye, .5), jumps, switches, rate, habit[1]);
            CritFixGameTests.kill(ctx, target);
            if (hitEye.size() < 10) throw SoldierGameTests.error(ctx, "AC-MELEE-EDGE %s: only %d hits by %s", group, hitEye.size(), style);
            if (knock) {
                double p50 = q(hitEye, .5);
                if (p50 < habit[0] - 0.15 || p50 > 3.0)
                    throw SoldierGameTests.error(ctx, "AC-MELEE-EDGE-1 %s: hit eye-to-seen-box p50 %.2f outside [edge %.2f - 0.15, 3.0]", group, p50, habit[0]);
                if (waitEye.size() < 50 || q(waitEye, .5) < habit[0])
                    throw SoldierGameTests.error(ctx, "AC-MELEE-EDGE-1 %s: cooling-down eye-to-seen-box median %.2f (n %d) below edge %.2f", group, q(waitEye, .5), waitEye.size(), habit[0]);
            } else {
                double p50 = q(hitCenter, .5);
                if (p50 < CRIT_LO || p50 > CRIT_HI)
                    throw SoldierGameTests.error(ctx, "AC-MELEE-EDGE-2 %s: crit hit centre distance p50 %.2f outside the AC-1b-11 band [%.2f, %.2f]", group, p50, CRIT_LO, CRIT_HI);
                if (jumps < 20 || Math.abs(rate - habit[1]) > 0.15)
                    throw SoldierGameTests.error(ctx, "AC-MELEE-EDGE-2 %s: side switch rate %d / %d = %.2f vs crit.sideSwitchP %.2f (need n >= 20, |diff| <= 0.15)", group, switches, jumps, rate, habit[1]);
            }
            SoldierGameTests.finish(ctx);
        });
    }

    // ---------------- CH1129 追打效用（design/chase_utility.md §7） ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_chase_flee_flat", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1500, required = false)
    public void chase_flee_flat(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return; chase(ctx, false, 9431); }

    @GameTest(environment = "fakesoldiers-gametest:ac_chase_flee_edge", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1500, required = false)
    public void chase_flee_edge(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return; chase(ctx, true, 9432); }

    /** 台面高度（站在 y = PLAT + 1）、台面 x 范围（edge 组在 EDGE_X 断开，下面 PLAT 格空到地面 y = 0）、z 范围、假人退到 STOP_X 就停（只有击退能把它送下去） */
    private static final int PLAT = 12, PLAT_X0 = 4, PLAT_X1 = 76, EDGE_X = 40, PLAT_Z0 = 20, PLAT_Z1 = 60;
    private static final double STOP_X = 39;
    /** 假人后退 / 前进各 HALF tick（对称，不漂）；掉下台只算命中后 KNOCK_WINDOW tick 内的（击退送下去的） */
    private static final int HALF = 25, KNOCK_WINDOW = 40;

    /**
     * 最好的兵（偏好照默认）对 Carpet 假人 1200 tick：假人看着兵，后退 / 前进各 HALF tick，退到 x = STOP_X 停住。
     * 量：假人掉血总和、后退段两者中心水平距离、每次命中前一 tick 兵的状态（疾跑 / 下落不疾跑 = 暴击 / 其余），掉下台的次数（总数 / 命中后 KNOCK_WINDOW tick 内的；掉下去传回起点）。
     * 只记日志：通过线在 chase_utility.md §7，开关两臂 × 3 种子合并比
     */
    private static void chase(GameTestHelper ctx, boolean edge, long seed) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.bestBot();
        SoldierGameTests.arena(ctx, 3);
        for (int x = PLAT_X0; x < (edge ? EDGE_X : PLAT_X1); x++)
            for (int z = PLAT_Z0; z < PLAT_Z1; z++) ctx.setBlock(new net.minecraft.core.BlockPos(x, PLAT, z), net.minecraft.world.level.block.Blocks.STONE);
        var server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        if (board.getPlayerTeam("gt_law") == null) board.addPlayerTeam("gt_law");
        GtFixtures.enemyTeam("gt_law", true);
        String target = edge ? "GtChaseE" : "GtChaseF", group = (edge ? "edge " : "flat ") + (io.github.noncontextual.playerecho.brain.skill.melee.ChaseUtility.enabled() ? "on" : "off");
        Vec3 botAt = new Vec3(30.5, PLAT + 1, 40.5), targetAt = new Vec3(34.5, PLAT + 1, 40.5);
        SoldierGameTests.spawn(ctx, botAt, -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        boolean[] targetSpawned = {false};
        long[] start = {-1};
        int[] lastHurt = {0}, kinds = {0, 0, 0}, falls = {0, 0, 0};
        long[] lastHit = {Long.MIN_VALUE / 2};
        boolean[] prevSprint = {false}, prevCrit = {false};
        double[] dmg = {0}, prevH = {1024}, retreat = {0, 0};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null) return;
            if (!targetSpawned[0]) {
                targetSpawned[0] = true;
                CritFixGameTests.spawn(ctx, target, targetAt, 90);
                return;
            }
            var t = server.getPlayerList().getPlayerByName(target);
            if (t == null || t.tickCount < 3) return;
            var p = bot[0];
            if (start[0] < 0) {
                board.addPlayerToTeam(t.getScoreboardName(), board.getPlayerTeam("gt_law"));
                t.getInventory().clearContent();
                t.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                t.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                t.setHealth(1024);
                start[0] = ctx.getTick();
                return;
            }
            long age = ctx.getTick() - start[0];
            Vec3 tr = ctx.relativeVec(t.position()), br = ctx.relativeVec(p.position());
            if (tr.y < PLAT - 1) {
                falls[0]++;
                if (age - lastHit[0] <= KNOCK_WINDOW) falls[2]++;
                Vec3 a = ctx.absoluteVec(targetAt);
                CritFixGameTests.command(ctx, "player " + target + " stop");
                t.teleportTo(ctx.getLevel(), a.x, a.y, a.z, java.util.Set.of(), 90, 0, false);
                t.setDeltaMovement(Vec3.ZERO);
            }
            if (br.y < PLAT - 1) {
                falls[1]++;
                Vec3 a = ctx.absoluteVec(botAt);
                p.teleportTo(ctx.getLevel(), a.x, a.y, a.z, java.util.Set.of(), -90, 0, false);
            }
            boolean back = age % (2 * HALF) < HALF;
            if (age % (2 * HALF) == 0) CritFixGameTests.command(ctx, "player " + target + " move backward");
            if (age % (2 * HALF) == HALF) CritFixGameTests.command(ctx, "player " + target + " move forward");
            if (back && tr.x >= STOP_X) CritFixGameTests.command(ctx, "player " + target + " stop");
            if (age % 5 == 0) CritFixGameTests.command(ctx, "player " + target + " look at " + String.format(Locale.ROOT, "%.2f %.2f %.2f", p.getX(), p.getEyeY(), p.getZ()));
            float h = t.getHealth();
            dmg[0] += Math.max(0, prevH[0] - h);
            if (t.hurtTime > lastHurt[0] && t.getLastHurtByMob() == p) {
                kinds[prevCrit[0] ? 1 : prevSprint[0] ? 0 : 2]++;
                lastHit[0] = age;
            }
            lastHurt[0] = t.hurtTime;
            if (back) {
                retreat[0] += Math.hypot(t.getX() - p.getX(), t.getZ() - p.getZ());
                retreat[1]++;
            }
            if (age % 20 == 0) t.setHealth(1024);
            prevH[0] = t.getHealth();
            prevSprint[0] = p.isSprinting();
            prevCrit[0] = !p.onGround() && p.fallDistance > 0 && !p.isSprinting();
            if (age < 1200) return;
            int hits = kinds[0] + kinds[1] + kinds[2];
            SoldierGameTests.log("CHASE-FLEE %s dmg=%.1f hits=%d sprint=%d crit=%d ground=%d sprintShare=%.3f retreatDist=%.3f n=%d falls=%d knockFalls=%d botFalls=%d",
                    group, dmg[0], hits, kinds[0], kinds[1], kinds[2], hits == 0 ? Double.NaN : kinds[0] / (double) hits,
                    retreat[1] == 0 ? Double.NaN : retreat[0] / retreat[1], (int) retreat[1], falls[0], falls[2], falls[1]);
            CritFixGameTests.kill(ctx, target);
            if (hits < 10) throw SoldierGameTests.error(ctx, "CH1129 chase %s: only %d hits", group, hits);
            SoldierGameTests.finish(ctx);
        });
    }

    /** 眼睛到碰撞箱的最近距离：原版实体触及的口径 */
    private static double eyeToBox(Vec3 eye, AABB b) {
        double dx = Math.max(0, Math.max(b.minX - eye.x, eye.x - b.maxX)), dy = Math.max(0, Math.max(b.minY - eye.y, eye.y - b.maxY)),
                dz = Math.max(0, Math.max(b.minZ - eye.z, eye.z - b.maxZ));
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static double q(List<Double> v, double p) {
        return v.isEmpty() ? Double.NaN : v.get(Math.min(v.size() - 1, (int) Math.floor(p * (v.size() - 1))));
    }
}
