package io.github.noncontextual.playerecho;

import net.minecraft.core.UUIDUtil;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.unit.UnitFixtures;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.core.SimpleTargetPolicy;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * 一套大脑（design/one_brain.md §5）。AC-BRAIN-3（S2）：指挥官选目标走外壳 BotUnit.Targeting，吃首领先验与喊话。
 * ①首领打 A（3 个离首领同距的候选之一）：150 tick 内以 A 为目标的指挥官占比与同场士兵的占比之差 &lt; 0.25；
 * ②一名指挥官被石室里的 B 打中（知道 B），12 格内看不见 B 的指挥官在喊话延迟后转头看喊话位置，B 露头时经喊话（CALLOUT）以 B 为目标，露头之前不以 B 为目标
 */
public class BrainGameTests {
    /** 首领先验：8 名指挥官 + 8 名士兵跟随、主动交战，开场挪到首领身边 0.8 格的小圈上；A / B / C 离首领 12 格、相隔 120°；首领每 20 tick 左键 A 一次，记第 100–150 tick 每 tick 以 A 为目标的占比 */
    @GameTest(environment = "fakesoldiers-gametest:ac_brain_3a", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_brain_3a_leader_prior(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        TroopFixture[] ranks = new TroopFixture[16];
        for (int i = 0; i < ranks.length; i++) ranks[i] = i % 2 == 0 ? TroopFixture.COMMANDER : TroopFixture.SOLDIER;
        long[] t0 = {-1};
        Husk[] dummies = new Husk[3];
        Vec3[] center = {null};
        // [兵种][0 = 以 A 为目标的兵-tick，1 = 兵-tick]
        int[][] share = new int[2][2];
        Map<UUID, Integer> first = new HashMap<>();
        Map<UUID, SimpleTargetPolicy.Source> firstHow = new HashMap<>();
        int[] saw = new int[2];
        LeaderOrderGameTests.army(ctx, 30031, "gt_brain3a_lead", ranks, (p, t) -> {
            if (t < 80) return false;
            if (t0[0] < 0) {
                // 首领拿剑（信物放到第 9 格，仍是首领）：左键是普通攻击，不是攻击命令（AC-CMD-27）
                ItemStack totem = p.getMainHandItem().copy();
                p.getInventory().setItem(8, totem);
                p.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
                p.getInventory().setSelectedSlot(0);
                center[0] = ctx.relativeVec(p.position());
                // 兵全挪到首领身边 0.8 格的小圈上：各兵到 A / B / C 的距离差 ≤ 1.6 格，选谁只看先验与抽签，不看站位（指挥官与士兵的空闲站位不同）
                int[] placed = new int[2];
                for (BotUnit u : NullArmy.soldiers()) {
                    ServerPlayer q = server.getPlayerList().getPlayer(u.id);
                    // 两组交错等距，避免按 UUID 遍历时一组恰好都靠近 A。
                    int group = TroopFixture.of(u) == TroopFixture.COMMANDER ? 0 : 1;
                    double a = (2 * placed[group]++ + group) * Math.PI * 2 / ranks.length;
                    q.snapTo(p.position().add(Math.cos(a) * 0.8, 0, Math.sin(a) * 0.8));
                    q.setDeltaMovement(Vec3.ZERO);
                    q.setYRot((float)Math.toDegrees(a) - 90);
                    q.setXRot(0);
                }
                for (int k = 0; k < 3; k++) {
                    double a = Math.toRadians(90 + 120 * k);
                    dummies[k] = SoldierGameTests.dummy(ctx, center[0].add(Math.cos(a) * 12, 0, Math.sin(a) * 12));
                }
                t0[0] = t;
            }
            long k = t - t0[0];
            if (k % 20 == 0 && k <= 140) {
                // 走到 A 身边左键一下再回到原处（同一 tick 内，兵看到的首领位置不变；首领先验按兵当场看得见首领或 A 记下）
                Vec3 back = p.position();
                Vec3 a = dummies[0].position(), from = a.add(ctx.absoluteVec(center[0]).subtract(a).normalize().scale(2));
                p.snapTo(from);
                LeaderOrderGameTests.look(p, dummies[0].getEyePosition());
                LeaderOrderGameTests.attack(p, dummies[0]);
                p.snapTo(back);
                p.setDeltaMovement(Vec3.ZERO);
                int now = server.getTickCount();
                for (BotUnit u : NullArmy.soldiers()) if (u.calloutAnswer.sawRecently(false, dummies[0].getId(), now)) saw[TroopFixture.of(u) == TroopFixture.COMMANDER ? 0 : 1]++;
            }
            for (BotUnit u : NullArmy.soldiers()) {
                int r = TroopFixture.of(u) == TroopFixture.COMMANDER ? 0 : 1;
                if (u.target != null && !first.containsKey(u.id)) {
                    first.put(u.id, u.target == dummies[0] ? 0 : u.target == dummies[1] ? 1 : u.target == dummies[2] ? 2 : 3);
                    firstHow.put(u.id, u.targeting.lastAcquiredSource());
                }
                if (k >= 100) {
                    share[r][1]++;
                    if (u.target == dummies[0]) share[r][0]++;
                }
            }
            if (k < 150) return false;
            double c = share[0][1] == 0 ? 0 : (double) share[0][0] / share[0][1], s = share[1][1] == 0 ? 0 : (double) share[1][0] / share[1][1];
            int[][] firsts = new int[2][4];
            for (BotUnit u : NullArmy.soldiers()) if (first.containsKey(u.id)) firsts[TroopFixture.of(u) == TroopFixture.COMMANDER ? 0 : 1][first.get(u.id)]++;
            StringBuilder hows = new StringBuilder();
            for (BotUnit u : NullArmy.soldiers()) hows.append(TroopFixture.of(u) == TroopFixture.COMMANDER ? "C" : "S").append(first.getOrDefault(u.id, -1)).append(firstHow.get(u.id)).append(' ');
            SoldierGameTests.log("AC-BRAIN-3 ①: share targeting A over ticks 100-150 commanders %.3f (%d/%d) soldiers %.3f (%d/%d) diff %.3f; first target A/B/C/other C %s S %s; saw leader hit C %d S %d; %s",
                    c, share[0][0], share[0][1], s, share[1][0], share[1][1], Math.abs(c - s), java.util.Arrays.toString(firsts[0]), java.util.Arrays.toString(firsts[1]), saw[0], saw[1], hows);
            ctx.assertTrue(Math.abs(c - s) < 0.25, "AC-BRAIN-3 ①: commanders " + c + " vs soldiers " + s + " targeting the leader's target");
            for (Husk h : dummies) h.discard();
            return true;
        });
    }

    /**
     * 喊话：4 名指挥官跟随；B 关在首领前方 10 格的封闭石室里。离石室最近的指挥官 X 挨 B 一下（伤害来源 = B），其余 12 格内的指挥官都听到喊话（listening）
     * 且听到后 8 tick 时，把 B 挪到石室近侧墙外（视线通）：听到的指挥官 60 tick 内都以 B 为目标、获取来源 CALLOUT；挪出来之前没有一名以 B 为目标。
     * first_principles_1104 C9（作者 11-07）起喊话投给玩家视距 80% 内没有目标的兵，不再只到 12 格；本测试仍只数 12 格内的听众（都在圈内、都闲着），判据不变
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_brain_3b", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_brain_3b_callout(GameTestHelper ctx) {
        TroopFixture[] ranks = {TroopFixture.COMMANDER, TroopFixture.COMMANDER, TroopFixture.COMMANDER, TroopFixture.COMMANDER};
        int[] stage = {0};
        long[] mark = {0};
        Husk[] b = {null};
        BotUnit[] x = {null};
        Map<UUID, Long> heard = new LinkedHashMap<>();
        Map<UUID, SimpleTargetPolicy.Source> how = new HashMap<>();
        List<String> report = new ArrayList<>();
        LeaderOrderGameTests.army(ctx, 30032, "gt_brain3b_lead", ranks, (p, t) -> {
            MinecraftServer server = ctx.getLevel().getServer();
            switch (stage[0]) {
                case 0 -> {
                    if (t < 80) return false;
                    for (int xx = 37; xx <= 44; xx++) for (int y = 1; y <= 4; y++) for (int z = 31; z <= 37; z++)
                        if (xx == 37 || xx == 44 || y == 4 || z == 31 || z == 37) ctx.setBlock(new BlockPos(xx, y, z), Blocks.BEDROCK.defaultBlockState());
                    b[0] = SoldierGameTests.dummy(ctx, new Vec3(40.5, 1, 34.5));
                    // 不出声（同 AC-BRAIN-7 的尸壳）：尸壳的环境叫声隔墙也听得见，4c 听觉会把它当"听到的敌人"获取（SKILLS §3.8.3），
                    // 那就不是只靠喊话知道它了
                    b[0].setSilent(true);
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    if (t - mark[0] < 5) return false;
                    double best = Double.MAX_VALUE;
                    for (BotUnit u : NullArmy.soldiers()) {
                        ServerPlayer q = server.getPlayerList().getPlayer(u.id);
                        ctx.assertTrue(u.target != b[0], "AC-BRAIN-3 ②: a commander targets B before anyone knows it");
                        if (q.distanceTo(b[0]) < best) {
                            best = q.distanceTo(b[0]);
                            x[0] = u;
                        }
                    }
                    ServerPlayer xp = server.getPlayerList().getPlayer(x[0].id);
                    xp.hurtServer(ctx.getLevel(), xp.damageSources().mobAttack(b[0]), 1f);
                    report.add(String.format(java.util.Locale.ROOT, "X %s %.1f from B", xp.getName().getString(), best));
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    ServerPlayer xp = server.getPlayerList().getPlayer(x[0].id);
                    int listeners = 0;
                    for (BotUnit u : NullArmy.soldiers()) {
                        if (u == x[0]) continue;
                        ServerPlayer q = server.getPlayerList().getPlayer(u.id);
                        if (q.distanceTo(xp) > 12) continue;
                        listeners++;
                        ctx.assertTrue(!q.hasLineOfSight(b[0]), "AC-BRAIN-3 ②: " + q.getName().getString() + " can see B in the sealed room");
                        ctx.assertTrue(u.target != b[0], "AC-BRAIN-3 ②: " + q.getName().getString() + " targets B before seeing it (acquired " + u.targeting.lastAcquiredSource()
                                + ", X = " + xp.getName().getString() + "; " + (u.target == b[0] ? see3(u, q, b[0]) : "") + ")");
                        if (u.calloutAnswer.listeningCallout()) heard.putIfAbsent(u.id, t);
                    }
                    ctx.assertTrue(listeners > 0, "AC-BRAIN-3 ②: no commander within 12 blocks of X");
                    if (heard.size() < listeners || t - java.util.Collections.max(heard.values()) < 8) {
                        ctx.assertTrue(t - mark[0] < 120, "AC-BRAIN-3 ②: only " + heard.size() + "/" + listeners + " commanders heard X's callout");
                        return false;
                    }
                    for (Map.Entry<UUID, Long> e : heard.entrySet()) report.add("heard after " + (e.getValue() - mark[0]));
                    Vec3 out = ctx.absoluteVec(new Vec3(40.5, 1, 29.5));
                    b[0].teleportTo(out.x, out.y, out.z);
                    stage[0] = 3;
                    mark[0] = t;
                }
                case 3 -> {
                    int done = 0;
                    for (UUID id : heard.keySet()) {
                        BotUnit u = NullArmy.soldier(id);
                        if (u == null) continue;
                        if (u.target == b[0]) how.putIfAbsent(id, u.targeting.lastAcquiredSource());
                        if (how.containsKey(id)) done++;
                    }
                    if (done < heard.size()) {
                        ctx.assertTrue(t - mark[0] < 60, "AC-BRAIN-3 ②: only " + done + "/" + heard.size() + " listeners target B 60 ticks after it showed up");
                        return false;
                    }
                    report.add("acquired " + how.values());
                    SoldierGameTests.log("AC-BRAIN-3 ②: %s", report);
                    for (SimpleTargetPolicy.Source a : how.values())
                        ctx.assertTrue(a == SimpleTargetPolicy.Source.CALLOUT, "AC-BRAIN-3 ②: a listener acquired B by " + a + ", not the callout: " + how.values());
                    b[0].discard();
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    /** AC-BRAIN-3 ② 失败时的诊断：大脑那一侧的视线缓存与重射、名牌 / 发光、兵与 B 的位置 */
    private static String see3(BotUnit u, ServerPlayer q, Husk b) {
        return String.format(java.util.Locale.ROOT, "heard B %b; brain LOS %s; label %b glowing %b nameVisible %b team %s; unit eye %.2f %.2f %.2f, B eye %.2f %.2f %.2f",
                UnitFixtures.hears(u, b.getId()), io.github.noncontextual.playerecho.brain.perception.LosCache.explain(q, b),
                io.github.noncontextual.playerecho.brain.perception.Visibility.position(q, b, u.noticeFov, u.noticeFovV), b.isCurrentlyGlowing(), b.shouldShowName(),
                b.getTeam() == null ? "-" : b.getTeam().getName(), q.getEyePosition().x, q.getEyePosition().y, q.getEyePosition().z, b.getEyePosition().x, b.getEyePosition().y, b.getEyePosition().z);
    }

    /**
     * AC-BRAIN-7 追猎只知方向（REALISM 叙事例外第 16 行）：一名兵（士兵 / 指挥官各一场）跟随首领，追猎墙后 32 格外不出声的尸壳。
     * 墙在的前 60 tick：尸壳不是兵的目标（指挥官另查快照目标为空）；第 60 tick 拆墙，之后 200 tick 内兵以尸壳为目标。
     * 同一测试里按种子 = 原种子、+1、+2 顺序跑 3 场，方向的两条判据按 3 场的中位数判（AI 助手 11-01 改判据：单种子波动，按门审计 2 多回合点估计）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_brain_7s", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3600)
    public void ac_brain_7_hunt_soldier(GameTestHelper ctx) {
        hunt(ctx, TroopFixture.SOLDIER, 30071, "gt_brain7s_lead");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_brain_7c", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3600)
    public void ac_brain_7_hunt_commander(GameTestHelper ctx) {
        hunt(ctx, TroopFixture.COMMANDER, 30082, "gt_brain7c_lead");
    }

    private static final int HUNT_ROUNDS = 3;

    private static void hunt(GameTestHelper ctx, TroopFixture rank, long seed, String lead) {
        List<double[]> res = new ArrayList<>();
        LeaderOrderGameTests.rounds(ctx, HUNT_ROUNDS, k -> seed + k, k -> k == 0 ? lead : lead + k, new TroopFixture[]{rank}, k -> huntRound(ctx, rank, seed, k, res));
    }

    /** 第 round 场（种子 seed + round）；res 每场一行：方位估计误差中位、样本数、总位移格数、总位移夹角 */
    private static java.util.function.BiFunction<ServerPlayer, Long, Boolean> huntRound(GameTestHelper ctx, TroopFixture rank, long seed, int round, List<double[]> res) {
        MinecraftServer server = ctx.getLevel().getServer();
        int[] stage = {0};
        long[] mark = {0};
        Husk[] h = {null};
        List<Vec3> path = new ArrayList<>();
        List<Double> angles = new ArrayList<>(), toAnchor = new ArrayList<>(), belief = new ArrayList<>();
        double[] dist0 = {0};
        Map<String, Integer> plans = new java.util.TreeMap<>();
        return (p, t) -> {
            BotUnit u = NullArmy.soldiers().get(0);
            ServerPlayer q = server.getPlayerList().getPlayer(u.id);
            switch (stage[0]) {
                case 0 -> {
                    if (t < 40) return false;
                    for (int x = 38; x <= 42; x++) for (int z = 56; z <= 60; z++) for (int y = 1; y <= 4; y++) {
                        boolean wall = x == 38 || x == 42 || z == 56 || z == 60 || y == 4;
                        ctx.setBlock(new BlockPos(x, y, z), wall ? Blocks.BEDROCK.defaultBlockState() : Blocks.AIR.defaultBlockState());
                    }
                    h[0] = SoldierGameTests.dummy(ctx, new Vec3(40.5, 1, 58.5));
                    h[0].setSilent(true);
                    u.command.hunt(h[0].getUUID());
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    long k = t - mark[0];
                    ctx.assertTrue(u.target != h[0], "AC-BRAIN-7: " + rank + " targets the hidden hunt at tick " + k);
                    MacePack host = MacePack.LIVE.get(u.id);
                    if (host != null && host.snap != null && k > 1)
                        ctx.assertTrue(host.snap.target() == null || host.snap.target().id != h[0].getId(), "AC-BRAIN-7: hidden hunt in the commander's snapshot at tick " + k);
                    var why = io.github.noncontextual.playerecho.brain.BrainSystem.why(u.id);
                    String plan = host != null ? host.followWhy() : BrainProbe.of(u).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class) == null ? "-" : BrainProbe.of(u).legacy("order().move()",Boolean.class) ? "move" : "stay";
                    plans.merge(plan + "|" + (why == null ? "-" : why.winner()), 1, Integer::sum);
                    path.add(q.position());
                    if (System.getenv("BRAIN7_TRACE") != null) {
                        BotInput bi = BotInput.of(q);
                        Vec3 vv = q.getDeltaMovement();
                        double hb = u.huntTrail.huntBearing();
                        SoldierGameTests.log("B7T %s k %d yaw %.1f in.yaw %.1f look %b fwd %d str %d spr %b moveBy %s velYaw %.1f searchYaw %.1f lookFree %b march %b",
                                rank, k, net.minecraft.util.Mth.wrapDegrees(q.getYRot()), net.minecraft.util.Mth.wrapDegrees(bi.yaw), bi.look, bi.forward, bi.strafe, bi.sprint, bi.moveBy,
                                Math.toDegrees(Math.atan2(-vv.x, vv.z)), Double.isNaN(hb) ? Double.NaN : Math.toDegrees(hb) - 90, u.navLookFree(server.getTickCount()), u.marching);
                    }
                    if (path.size() > 5) {
                        Vec3 a = path.get(path.size() - 6), b = q.position(), d = b.subtract(a).multiply(1, 0, 1), want = h[0].position().subtract(b).multiply(1, 0, 1);
                        if (d.length() > 0.25) {
                            angles.add(Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, d.normalize().dot(want.normalize()))))));
                            double hb = u.huntTrail.huntBearing();
                            if (!Double.isNaN(hb)) {
                                Vec3 dir = new Vec3(Math.cos(hb), 0, Math.sin(hb));
                                toAnchor.add(Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, d.normalize().dot(dir))))));
                                belief.add(Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, dir.dot(want.normalize()))))));
                            }
                        }
                    }
                    if (k == 0) dist0[0] = q.position().distanceTo(h[0].position());
                    if (k < 60 || (k < 160 && (belief.size() < 10 || q.position().subtract(path.get(0)).horizontalDistance() < 8))) return false;
                    List<Double> sorted = new ArrayList<>(angles);
                    java.util.Collections.sort(sorted);
                    double med = sorted.isEmpty() ? 180 : sorted.get(sorted.size() / 2);
                    SoldierGameTests.log("AC-BRAIN-7 %s seed %d: moving samples %d, angle to true bearing median %.1f deg, moved %.1f blocks; DIAG heading vs own search bearing median %.1f, belief error median %.1f (n %d), distance %.1f -> %.1f; plan|winner %s",
                            rank, seed + round, sorted.size(), med, path.get(0).distanceTo(q.position()), mid(toAnchor), mid(belief), belief.size(), dist0[0], q.position().distanceTo(h[0].position()), plans);
                    // 判据（AI 助手 11-01 改判据，不是放宽；原文"每 5 tick 位移方向与真实方位夹角中位 < 30°"进 AC 附录 A）：分段走向把寻路折线（0° / 45° 两段）算进了"知不知道方向"，
                    // 改测两件事——知道的方向准不准（方位估计误差中位 < 15°，σ 10° 时理论中位约 6.7°），是不是朝那边去（60 tick 总位移与真实方位夹角 < 20°、至少 5 格）
                    Vec3 net = q.position().subtract(path.get(0)).multiply(1, 0, 1), wantNet = h[0].position().subtract(path.get(0)).multiply(1, 0, 1);
                    double netAngle = net.length() < 1e-6 ? 180 : Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, net.normalize().dot(wantNet.normalize())))));
                    SoldierGameTests.log("AC-BRAIN-7 %s seed %d: net displacement %.1f blocks at %.1f deg to the true bearing", rank, seed + round, net.length(), netAngle);
                    ctx.assertTrue(belief.size() >= 10, "AC-BRAIN-7: " + rank + " seed " + (seed + round) + " only " + belief.size() + " belief samples");
                    res.add(new double[]{mid(belief), belief.size(), net.length(), netAngle});
                    for (int x = 38; x <= 42; x++) for (int z = 56; z <= 60; z++) for (int y = 1; y <= 4; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState());
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    if (u.target != h[0]) {
                        ctx.assertTrue(t - mark[0] < 200, "AC-BRAIN-7: " + rank + " did not lock the hunt 200 ticks after it became visible");
                        return false;
                    }
                    SoldierGameTests.log("AC-BRAIN-7 %s seed %d: locked %d ticks after the wall came down", rank, seed + round, t - mark[0]);
                    h[0].discard();
                    if (round + 1 < HUNT_ROUNDS) return true;
                    List<Double> be = new ArrayList<>(), len = new ArrayList<>(), ang = new ArrayList<>();
                    for (double[] r : res) {
                        be.add(r[0]);
                        len.add(r[2]);
                        ang.add(r[3]);
                    }
                    SoldierGameTests.log("AC-BRAIN-7 %s over %d seeds: belief error %s median %.1f; net displacement %s median %.1f blocks; net angle %s median %.1f deg",
                            rank, res.size(), be, mid(be), len, mid(len), ang, mid(ang));
                    ctx.assertTrue(mid(be) < 15, "AC-BRAIN-7: " + rank + " belief error median of seeds " + be);
                    ctx.assertTrue(mid(len) >= 5 && mid(ang) < 20, "AC-BRAIN-7: " + rank + " net displacement medians of seeds " + len + " / " + ang + " deg");
                    return true;
                }
                default -> {
                }
            }
            return false;
        };
    }

    /** 起步：水平位移 > 0.1 格 / tick 连续 3 tick（同 FollowCmdGameTests） */
    static final double MOVING = 0.1;
    static final int START_WITHIN = 100;

    @GameTest(environment = "fakesoldiers-gametest:ac_brain_6", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void ac_brain_6(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 11016);
        SoldierGameTests.arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        // 墙：z = 40、x 20..60、高 4，兵在南面 z = 30.5，首领被挪到北面 z = 50.5（20 格、看不见），从墙两端绕得过去
        for (int x = 20; x <= 60; x++) for (int y = 1; y <= 4; y++) ctx.setBlock(new BlockPos(x, y, 40), Blocks.STONE);
        String lead = "gt_brain6_lead";
        Vec3 front = new Vec3(40.5, 1, 26.5), behind = new Vec3(40.5, 1, 50.5), at = new Vec3(40.5, 1, 30.5), far = new Vec3(70.5, 1, 70.5);
        Vec3 a0 = ctx.absoluteVec(front);
        GtBots.spawn(server, lead, a0, 180f, 0, ctx.getLevel().dimension().identifier());
        int[] stage = {0};
        long[] mark = {0};
        String[] name = {null, null};
        Husk[] dummy = {null};
        List<double[]> track = new ArrayList<>();
        int[] still = {0};
        Vec3[] last = {null};
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(lead);
            if (m == null) {
                ctx.assertTrue(ctx.getTick() < 200, "AC-BRAIN-6: leader did not join");
                return;
            }
            long t = ctx.getTick();
            switch (stage[0]) {
                case 0 -> {
                    dummy[0] = SoldierGameTests.dummy(ctx, far);
                    dummy[0].setInvulnerable(true);
                    for (int i = 0; i < 2; i++) {
                        name[i] = "GtFighter" + i;
                        var spec = UnitFixtures.solo(io.github.noncontextual.playerecho.army.EntryFixtures.preset("preset:person:slicee.null", name[i], null, null, 0));
                        var army = io.github.noncontextual.playerecho.army.LeaderArmy.nul();
                        var born = new io.github.noncontextual.playerecho.army.Players.Born(name[i], spec,
                                army.birth(), io.github.noncontextual.playerecho.world.SkinCards.Look.NONE);
                        var birth = BotSpawning.freeze(server, UUIDUtil.createOfflinePlayerUUID(name[i]), born);
                        ctx.assertTrue(BotSpawning.enlist(ctx.getLevel(), ctx.absoluteVec(i == 0 ? at : new Vec3(10.5, 1, 10.5)), 0f,
                                birth, new BotSpawning.Enlist(army, -1, i == 0 ? m.getUUID() : null, false, i == 0 ? null : dummy[0].getUUID())),
                                "AC-BRAIN-6: fighter refused " + i);
                    }
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    pin(m, ctx.absoluteVec(front));
                    ServerPlayer p = server.getPlayerList().getPlayerByName(name[0]), q = server.getPlayerList().getPlayerByName(name[1]);
                    if (p == null || q == null || ArmyFixtures.pendingFighters() > 0) {
                        ctx.assertTrue(t - mark[0] < 600, "AC-BRAIN-6: fighters did not join");
                        return;
                    }
                    // ① 外壳与规格
                    for (ServerPlayer x : List.of(p, q)) {
                        BotUnit u = NullArmy.unitOf(x);
                        ctx.assertTrue(u != null, "AC-BRAIN-6 ①: " + x.getName().getString() + " has no BotUnit shell");
                        ctx.assertTrue(u.spec != null && "preset:person:slicee.null".equals(u.spec.bot()) && u.standalone() && TroopFixture.of(u) == null
                                        && MacePack.LIVE.containsKey(u.id) && u.profile().equals("preset:person:slicee"),
                                "AC-BRAIN-6 ①: not a commander-brained fighter: spec " + u.spec + ", rank " + TroopFixture.of(u) + ", profile " + u.profile());
                        ctx.assertTrue(Dismissal.isFighter(x.getName().getString()) && !LeaderOrderGameTests.army().members.containsKey(x.getName().getString().toLowerCase(Locale.ROOT)),
                                "AC-BRAIN-6 ①: " + x.getName().getString() + " is not standalone or joined a squad");
                        ctx.assertTrue(x.getInventory().getItem(Math.max(0, UnitFixtures.weaponSlot(x))).is(Items.MACE), "AC-BRAIN-6 ①: no mace from null:slicee");
                    }
                    ctx.assertTrue(NullArmy.personCount() == 2 && NullArmy.count() == 0, "AC-BRAIN-6 ①: fighters " + NullArmy.personCount() + ", NULL cap count " + NullArmy.count());
                    if (t - mark[0] < 5) return;
                    // ② 无 owner：没有命令；hunt 进命令层（S3 起锤战组读的就是这一份，没有另一份副本）
                    BotUnit nq = NullArmy.unitOf(q);
                    ctx.assertTrue(BrainProbe.of(nq).legacy("view.none()",Boolean.class) && dummy[0].getUUID().equals(BrainProbe.of(nq).legacy("command.hunt()",java.util.UUID.class)),
                            "AC-BRAIN-6 ②: no-owner fighter view " + BrainProbe.of(nq).legacy("view.anchor()",io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.class) + ", hunt " + BrainProbe.of(nq).legacy("command.hunt()",java.util.UUID.class));
                    BotUnit np = NullArmy.unitOf(p);
                    ctx.assertTrue(BrainProbe.of(np).legacy("view.anchor()",io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.class) == io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.LEADER && BrainProbe.of(np).legacy("view.attack()",java.util.UUID.class) == null,
                            "AC-BRAIN-6 ③: owned fighter view " + BrainProbe.of(np).legacy("view.anchor()",io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.class));
                    GtBots.kill(server, name[1]);
                    dummy[0].discard();
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    // 首领站在身前，等它站定（至少 120 tick，之后连续 10 tick 水平位移 < 0.05），再挪到身后 20 格的墙北面
                    ServerPlayer p = server.getPlayerList().getPlayerByName(name[0]);
                    ctx.assertTrue(p != null, "AC-BRAIN-6 ③: fighter gone");
                    if (track.isEmpty()) {
                        Vec3 r0 = ctx.relativeVec(p.position());
                        still[0] = last[0] != null && Math.hypot(r0.x - last[0].x, r0.z - last[0].z) < 0.05 ? still[0] + 1 : 0;
                        last[0] = r0;
                        boolean ready = t - mark[0] >= 120 && still[0] >= 10;
                        ctx.assertTrue(ready || t - mark[0] < 600, "AC-BRAIN-6 ③: fighter never settled next to the leader");
                        pin(m, ctx.absoluteVec(ready ? behind : front));
                        if (!ready) return;
                    } else pin(m, ctx.absoluteVec(behind));
                    if (track.isEmpty()) {
                        ctx.assertTrue(!p.hasLineOfSight(m), "AC-BRAIN-6 ③: the wall does not hide the leader");
                        SoldierGameTests.log("AC-BRAIN-6: leader moved behind the wall, fighter at %s", ctx.relativeVec(p.position()));
                    }
                    Vec3 r = ctx.relativeVec(p.position());
                    track.add(new double[]{r.x, r.z});
                    int n = track.size();
                    int started = -1;
                    for (int i = 3; i < n; i++) {
                        boolean mv = true;
                        for (int k = 0; k < 3; k++)
                            mv &= Math.hypot(track.get(i - k)[0] - track.get(i - k - 1)[0], track.get(i - k)[1] - track.get(i - k - 1)[1]) > MOVING;
                        // 朝首领走：这 3 tick 到首领的水平距离在缩
                        Vec3 L = behind;
                        mv &= Math.hypot(track.get(i)[0] - L.x, track.get(i)[1] - L.z) < Math.hypot(track.get(i - 3)[0] - L.x, track.get(i - 3)[1] - L.z);
                        if (mv) {
                            started = i - 3;
                            break;
                        }
                    }
                    if (started >= 0) {
                        SoldierGameTests.log("AC-BRAIN-6 pass: %s (BotUnit, commander brain, spec fighter) started following the occluded leader after %d ticks",
                                name[0], started);
                        GtBots.kill(server, lead);
                        SoldierGameTests.finish(ctx);
                        stage[0] = 3;
                        return;
                    }
                    ctx.assertTrue(n <= START_WITHIN + 3, "AC-BRAIN-6 ③: fighter did not start following within " + START_WITHIN + " ticks (at " + r + ", "
                            + (MacePack.LIVE.get(p.getUUID()) == null ? "-" : MacePack.LIVE.get(p.getUUID()).followWhy()) + ")");
                }
                default -> {
                }
            }
        });
    }

    private static void pin(ServerPlayer m, Vec3 abs) {
        m.snapTo(abs);
        m.setDeltaMovement(Vec3.ZERO);
    }

    private static double mid(List<Double> xs) {
        if (xs.isEmpty()) return Double.NaN;
        List<Double> c = new ArrayList<>(xs);
        java.util.Collections.sort(c);
        return c.get(c.size() / 2);
    }
    /** 地面近战组的九个候选（Engage 地面组，design/one_brain.md §3） */
    static final java.util.Set<String> MELEE = java.util.Set.of("critTiming", "sprintHit", "plainHit", "axeBreak", "hitSelect", "tradeHit", "pCrit", "backstab", "kbDisplacement", "hitBait");

    /** 背包里所有锤换成空 */
    private static void dropMaces(ServerPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) if (ItemCaps.mace(inv.getItem(i))) inv.setItem(i, ItemStack.EMPTY);
    }

    /** 快捷栏第一个空格（没有就 8 号格） */
    private static int freeHotbar(ServerPlayer p) {
        for (int i = 0; i < 9; i++) if (p.getInventory().getItem(i).isEmpty()) return i;
        return 8;
    }

    /**
     * AC-BRAIN-4 能力按物品与档位（一套大脑 S4）：①士兵（rank SOLDIER）给重锤 + 风弹、风弹跳的两个关键原子（windThrow、maceSmash）档 3，对 22 格外静止靶 20 回合，
     * 至少 1 次风弹跳锤击；②同样的兵收走风弹，20 回合 0 次风弹跳；③指挥官换下锤（只留剑）：0 次空战入口（锤战包不登记、没有拉升），地面出手全部来自近战组
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_brain_4", structure = "fakesoldiers-gametest:arena_open", maxTicks = 24000)
    public void ac_brain_4(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 11041);
        SoldierGameTests.arena(ctx, 30);
        Husk target = SoldierGameTests.dummy(ctx, new Vec3(42.5, 1, 40.5));
        target.setSilent(true);
        target.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        int[] windSmash = {0}, windLift = {0}, noWindLift = {0}, round = {0};
        boolean[] wind = {true}, third = {false};
        // 测试里不能在每 tick 回调里再登记回调：三段一开始都登记，按阶段放行
        commanderWithoutMace(ctx, third);
        SoldierGameTests.MaceTrial trial = new SoldierGameTests.MaceTrial() {
            boolean lifted, smashed;

            public void arm(ServerPlayer p) {
                var inv = p.getInventory();
                if (!MacePack.carries(p)) inv.setItem(freeHotbar(p), new ItemStack(Items.MACE));
                if (wind[0] && SoldierGameTests.count(p, s -> s.is(Items.WIND_CHARGE)) == 0) inv.setItem(freeHotbar(p), new ItemStack(Items.WIND_CHARGE, 64));
            }

            public void configure(ServerPlayer p, MacePack host) {
                BotUnit u = NullArmy.unitOf(p);
                ctx.assertTrue(u != null && TroopFixture.of(u) == TroopFixture.SOLDIER, "AC-BRAIN-4: not a soldier");
                if (!wind[0]) {
                    var inv = p.getInventory();
                    for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).is(Items.WIND_CHARGE)) inv.setItem(i, ItemStack.EMPTY);
                }
                var h = host.habits.profile();
                h.override("tier.windThrow", 3);
                h.override("tier.maceSmash", 3);
                p.removeAllEffects();
            }

            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                if (UnitFixtures.state(host).startsWith("windJumpSmash")) lifted = true;
                if (SoldierGameTests.smashedBy(target, p)) {
                    target.setHealth(1024);
                    if (lifted) smashed = true;
                }
                if (smashed) return true;
                return age >= 299 ? Boolean.FALSE : null;
            }

            public void reset() {
                if (wind[0]) {
                    if (lifted) windLift[0]++;
                    if (smashed) windSmash[0]++;
                } else if (lifted) noWindLift[0]++;
                lifted = smashed = false;
                if (++round[0] == 20) {
                    SoldierGameTests.log("AC-BRAIN-4 ① soldier with mace + wind, windThrow / maceSmash tier 3: wind-jump rounds %d / 20, wind-jump smashes %d / 20", windLift[0], windSmash[0]);
                    ctx.assertTrue(windSmash[0] >= 1, "AC-BRAIN-4 ①: no wind-jump smash in 20 rounds (wind-jump rounds " + windLift[0] + ")");
                    wind[0] = false;
                }
            }
        };
        // ① 20 回合有风弹、② 20 回合收走风弹（同一组回合，第 21 回合起不给风弹）
        SoldierGameTests.maceTrials(ctx, new Vec3(20.5, 1, 40.5), 40, 300, TroopFixture.SOLDIER, trial, ok -> {
            SoldierGameTests.log("AC-BRAIN-4 ② same soldier, wind charges taken: wind-jump rounds %d / 20", noWindLift[0]);
            ctx.assertTrue(noWindLift[0] == 0, "AC-BRAIN-4 ②: wind-jumped without wind charges in " + noWindLift[0] + " rounds");
            target.discard();
            third[0] = true;
        });
    }

    /** AC-BRAIN-4 ③：指挥官只留剑，贴身靶 300 tick（go 置位后开始） */
    private static void commanderWithoutMace(GameTestHelper ctx, boolean[] go) {
        Husk[] tgt = {null};
        ServerPlayer[] bot = {null};
        long[] start = {-1};
        int[] lifts = {0}, live = {0};
        Map<String, Integer> clicks = new java.util.TreeMap<>();
        java.util.function.BiConsumer<UUID, String> probe = (id, owner) -> {
            if (bot[0] != null && id.equals(bot[0].getUUID())) clicks.merge(owner, 1, Integer::sum);
        };
        GtInput.clickProbes.add(probe);
        ctx.failIfEver(() -> {
            if (start[0] == -2 || !go[0]) return;
            if (tgt[0] == null) {
                tgt[0] = SoldierGameTests.dummy(ctx, new Vec3(22.5, 1, 40.5));
                tgt[0].setSilent(true);
                tgt[0].getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                SoldierGameTests.spawnHeld(ctx, new Vec3(20.5, 1, 40.5), -90, TroopFixture.COMMANDER, null);
                return;
            }
            Husk target = tgt[0];
            if (bot[0] == null) {
                ServerPlayer p = SoldierGameTests.unit(ctx);
                if (p == null || TroopFixture.of(NullArmy.unitOf(p)) != TroopFixture.COMMANDER) return;
                dropMaces(p);
                var inv = p.getInventory();
                if (SoldierGameTests.count(p, s -> s.is(Items.NETHERITE_SWORD) || s.is(Items.DIAMOND_SWORD)) == 0) inv.setItem(freeHotbar(p), new ItemStack(Items.NETHERITE_SWORD));
                p.removeAllEffects();
                bot[0] = p;
                start[0] = ctx.getTick();
                return;
            }
            ServerPlayer p = bot[0];
            long age = ctx.getTick() - start[0];
            if (MacePack.LIVE.containsKey(p.getUUID())) live[0]++;
            if (p.getY() - ctx.absoluteVec(Vec3.ZERO).y > 2.5) lifts[0]++;
            target.setHealth(1024);
            if (age < 300) return;
            GtInput.clickProbes.remove(probe);
            int total = clicks.values().stream().mapToInt(Integer::intValue).sum(), melee = 0;
            for (var e : clicks.entrySet()) if (MELEE.contains(e.getKey())) melee += e.getValue();
            SoldierGameTests.log("AC-BRAIN-4 ③ commander without mace: mace-pack ticks %d, airborne > 2.5 ticks %d, clicks %d (melee group %d) by owner %s", live[0], lifts[0], total, melee, clicks);
            ctx.assertTrue(live[0] == 0 && lifts[0] == 0, "AC-BRAIN-4 ③: air entry without a mace (pack ticks " + live[0] + ", airborne " + lifts[0] + ")");
            ctx.assertTrue(total >= 1 && melee == total, "AC-BRAIN-4 ③: clicks " + clicks + " not all from the melee group");
            start[0] = -2;
            target.discard();
            SoldierGameTests.finish(ctx);
        });
    }

    /**
     * AC-BRAIN-5 锤兵地面出手走近战招式（一套大脑 S4）：持锤指挥官（Engage 只开地面组：偏好表覆盖空战组 0、地面组 1）贴身打静止靶 600 tick，
     * 左键出手全部来自近战组候选，GroundMace 不存在；同档士兵（近战原子钉同一档）同样 600 tick，暴击时机 / 疾跑击的出现率照报（不设线）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_brain_5", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4000)
    public void ac_brain_5(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 11051);
        SoldierGameTests.arena(ctx, 6);
        boolean gone;
        try {
            Class.forName("io.github.noncontextual.playerecho.brain.skill.mace.GroundMace");
            gone = false;
        } catch (ClassNotFoundException e) {
            gone = true;
        }
        ctx.assertTrue(gone, "AC-BRAIN-5: GroundMace still exists");
        Map<String, Map<String, Integer>> byRank = new LinkedHashMap<>();
        boolean[] second = {false};
        closeFight(ctx, TroopFixture.COMMANDER, new Vec3(20.5, 1, 30.5), byRank, () -> true, () -> second[0] = true);
        closeFight(ctx, TroopFixture.SOLDIER, new Vec3(20.5, 1, 50.5), byRank, () -> second[0], () -> {
            Map<String, Integer> c = byRank.get("COMMANDER"), s = byRank.get("SOLDIER");
            int ct = c.values().stream().mapToInt(Integer::intValue).sum(), st = s.values().stream().mapToInt(Integer::intValue).sum();
            double cc = c.getOrDefault("critTiming", 0) / (double) Math.max(1, ct), cs = s.getOrDefault("critTiming", 0) / (double) Math.max(1, st);
            double sc = c.getOrDefault("sprintHit", 0) / (double) Math.max(1, ct), ss = s.getOrDefault("sprintHit", 0) / (double) Math.max(1, st);
            SoldierGameTests.log("AC-BRAIN-5: commander (mace, ground group only) clicks %d %s; soldier (same tiers) %d %s; critTiming share %.3f vs %.3f (diff %.3f), sprintHit share %.3f vs %.3f (diff %.3f)",
                    ct, c, st, s, cc, cs, cc - cs, sc, ss, sc - ss);
            int melee = 0;
            for (var e : c.entrySet()) if (MELEE.contains(e.getKey())) melee += e.getValue();
            ctx.assertTrue(ct >= 10 && melee == ct, "AC-BRAIN-5: commander clicks " + c + " not all from the melee group");
            SoldierGameTests.finish(ctx);
        });
    }

    /**
     * AC-HOTBAR-1 ③（作者录像 replay_2026-11-01c §3：指挥官站在龙息里每 20 tick 挨一下，挨打后主手切回锤、金苹果吃不完）：持锤指挥官 6 血、
     * 14 格外一只不动的尸壳，每 20 tick 以它的名义挨 2 点间接魔法伤害（带击退，原版挨打不打断进食）。300 tick 内至少吃完一个金苹果，两个技能互抢的频闪 = 0
     * （回满血后去打尸壳，鞘翅两段式 烟花 → 胸甲是同一技能自己的时间线，不算）；
     * 主手每次变化照报申请方（输入层记的技能 id）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_hotbar_1e_eat_hit", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void ac_hotbar_1_eat_hit(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 11081);
        SoldierGameTests.arena(ctx, 6);
        Vec3 at = new Vec3(20.5, 1, 30.5);
        Husk husk = SoldierGameTests.dummy(ctx, at.add(14, 0, 0));
        husk.setSilent(true);
        SoldierGameTests.spawnHeld(ctx, at, -90, TroopFixture.COMMANDER, null);
        ServerPlayer[] bot = {null};
        long[] start = {-1};
        int[] apples = {-1}, eaten = {0};
        String[] main = {null};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                ServerPlayer p = SoldierGameTests.unit(ctx);
                if (p == null || MacePack.LIVE.get(p.getUUID()) == null) return;
                bot[0] = p;
                start[0] = ctx.getTick();
                GtFixtures.clearBuffSupplies(p);
                p.setHealth(6);
                // 回满血后去打尸壳那段只走地面组（同 ac_brain_5 的覆盖）：空战段 elytraDive ↔ airSmash 的换格是另一对，不在这一条测的范围里
                var h = NullArmy.unitOf(p).habits.profile();
                for (String k : List.of("elytraDive", "windJumpSmash:height", "windJumpSmash:approach", "windJumpSmash:moving", "pearlWind:height", "pearlWind:approach",
                        "lungeChase", "windLunge:entry", "elytraSpear", "pursue"))
                    h.overridePref("mace", k, 0);
                h.overridePref("mace", "groundMelee", 1);
                return;
            }
            ServerPlayer p = bot[0];
            long t = ctx.getTick() - start[0];
            int n = p.getInventory().countItem(Items.GOLDEN_APPLE);
            if (apples[0] >= 0 && n < apples[0]) eaten[0] += apples[0] - n;
            apples[0] = n;
            String item = String.valueOf(p.getMainHandItem().getItem());
            if (!item.equals(main[0])) {
                SoldierGameTests.log("AC-HOTBAR-1 eat t=%d main %s -> %s by %s ground=%s using=%s hp=%.1f", t, main[0], item, BotInput.of(p).hotbar.lastBy(), p.onGround(), p.isUsingItem(), p.getHealth());
                main[0] = item;
            }
            if (t > 0 && t % 20 == 0) {
                p.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().indirectMagic(husk, husk), 2f);
                if (p.getHealth() < 3) p.setHealth(3);
            }
            if (t < 300) return;
            var a = BotInput.of(p).hotbar;
            SoldierGameTests.log("AC-HOTBAR-1 eat end: apples eaten %d, %s", eaten[0], a.summary());
            ctx.assertTrue(a.fights == 0, "AC-HOTBAR-1: " + a.fights + " two-skill hotbar flickers while eating under hits: " + a.summary());
            ctx.assertTrue(eaten[0] >= 1, "AC-HOTBAR-1: no golden apple finished in 300 ticks while hit every 20 ticks");
            husk.discard();
            SoldierGameTests.finish(ctx);
        });
    }

    /** 一名兵贴身打静止靶 600 tick，记左键出手按技能 id 计（指挥官的空战组被覆盖成 0，出手都在地面组的决策下） */
    private static void closeFight(GameTestHelper ctx, TroopFixture rank, Vec3 at, Map<String, Map<String, Integer>> out, java.util.function.BooleanSupplier go, Runnable then) {
        Husk[] tgt = {null};
        ServerPlayer[] bot = {null};
        long[] start = {-1};
        Map<String, Integer> clicks = new java.util.TreeMap<>();
        java.util.concurrent.atomic.AtomicReference<java.util.function.BiConsumer<UUID, String>> probe = new java.util.concurrent.atomic.AtomicReference<>();
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0] || !go.getAsBoolean()) return;
            if (tgt[0] == null) {
                tgt[0] = SoldierGameTests.dummy(ctx, at.add(2.5, 0, 0));
                tgt[0].setSilent(true);
                tgt[0].getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                SoldierGameTests.spawnHeld(ctx, at, -90, rank, null);
                return;
            }
            Husk target = tgt[0];
            if (bot[0] == null) {
                ServerPlayer p = null;
                for (ServerPlayer q : ctx.getLevel().players()) {
                    BotUnit u = NullArmy.unitOf(q);
                    if (u != null && TroopFixture.of(u) == rank && q.position().distanceTo(ctx.absoluteVec(at)) < 3) p = q;
                }
                if (p == null) return;
                SoldierGameTests.unit(ctx);
                BotUnit u = NullArmy.unitOf(p);
                u.command.hold(false);
                p.setInvulnerable(false);
                p.removeTag(StrikeJob.DEPLOY_TAG);
                p.removeAllEffects();
                var h = u.habits.profile();
                for (String atom : List.of("jumpCrit", "sprintReset", "swing", "aim", "hitSelect", "tradeHit", "pCrit", "kbDisplacement", "hitBait", "axeBreak", "backstab"))
                    h.override("tier." + atom, 2);
                if (rank == TroopFixture.COMMANDER) {
                    MacePack host = MacePack.LIVE.get(p.getUUID());
                    if (host == null) return;
                    host.bind(p, null);
                    for (String k : List.of("elytraDive", "windJumpSmash:height", "windJumpSmash:approach", "windJumpSmash:moving", "pearlWind:height", "pearlWind:approach",
                            "lungeChase", "windLunge:entry", "elytraSpear"))
                        h.overridePref("mace", k, 0);
                    // 只关空战组：pursue 是地面组远侧那一半（EngageSlot.decide：近 = groundMelee、远 = pursue，同组），也置 0 时兵被顶到 3.5 格外
                    // 决策点全零权重 = 空集、mode NONE，站着不再接近（11-05 门控开后 rng 路径变化把指挥官顶到 3.6 格，1 次出手）
                    h.overridePref("mace", "groundMelee", 1);
                }
                bot[0] = p;
                start[0] = ctx.getTick();
                ServerPlayer me = p;
                probe.set((id, owner) -> {
                    if (id.equals(me.getUUID())) clicks.merge(owner, 1, Integer::sum);
                });
                GtInput.clickProbes.add(probe.get());
                return;
            }
            target.setHealth(1024);
            if (ctx.getTick() - start[0] < 600) return;
            done[0] = true;
            GtInput.clickProbes.remove(probe.get());
            out.put(rank.name(), clicks);
            SoldierGameTests.hotbarSummary(ctx, "ac_brain_5_" + rank.name());
            UUID id = bot[0].getUUID();
            Dismissal.dismissWhere(ctx.getLevel().getServer(), q -> q.getUUID().equals(id));
            target.discard();
            then.run();
        });
    }
}
