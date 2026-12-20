package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.ElytraNet;
import io.github.noncontextual.playerecho.unit.LeaderDraws;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.move.NavGeometry;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.input.BotInput;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * AC-FOLLOW-CMD-1（0.8.2-int，作者 10-31「为啥我感觉指挥官跟随我很迟钝」「我走到他面前晃悠都不理我」）：指挥官跟随首领与士兵一样跟手。
 * 首领（假人，测试逐 tick 按路线传送）走一段带转弯、绕一堵墙的路，4 名士兵 + 4 名指挥官跟随；逐 tick 记每名兵到首领的距离、速度，指挥官另记命令段计划走了哪一支（S2 起同士兵）
 * （逐 tick 明细写进运行目录 followcmd_*.csv）。比两组的起步延迟、跟随中距离、首领停下后追到 7 格内的时间（中位 / p90）。
 */
public class FollowCmdGameTests {
    /** 首领疾跑速度（格 / tick，原版疾跑 5.612 m/s）、步行 */
    static final double SPRINT = 0.2806, WALK = 0.2158;
    /** 判"在走"：水平位移 > 0.1 格 / tick 连续 3 tick；"追到"：水平距离 ≤ 7 */
    static final double MOVING = 0.1, CAUGHT = 7;

    /** 首领路线：一段一段（终点、速度、走完后停多少 tick） */
    record Leg(Vec3 to, double speed, int pause) {}

    static final class Unit {
        final UUID id;
        final String name;
        final boolean cmd;
        final List<double[]> pos = new ArrayList<>();

        Unit(UUID id, String name, boolean cmd) {
            this.id = id;
            this.name = name;
            this.cmd = cmd;
        }

        double speed(int i) {
            if (i <= 0 || i >= pos.size()) return 0;
            return Math.hypot(pos.get(i)[0] - pos.get(i - 1)[0], pos.get(i)[1] - pos.get(i - 1)[1]);
        }
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_follow_cmd_a", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_follow_cmd_1_route_a(GameTestHelper ctx) {
        route(ctx, 8201, "a");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_follow_cmd_b", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_follow_cmd_1_route_b(GameTestHelper ctx) {
        route(ctx, 8202, "b");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_follow_cmd_c", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_follow_cmd_1_route_c(GameTestHelper ctx) {
        route(ctx, 8203, "c");
    }

    /**
     * 路线：起点 (15.5, 15.5)，东 43 格 → 北 19 格（绕过 z = 24 的墙东端）→ 西 36 格（墙另一侧，留在墙南面的兵看不见首领），每段后停 100 tick、最后停 200。
     * 断言（AI 助手代定）：①指挥官起步延迟中位 ≤ 士兵中位 + 10 tick；②跟随中距离中位 ≤ 士兵中位 × 1.25 + 1；③墙段（第 3 段）指挥官追到 7 格内的比例 ≥ 士兵比例 − 0.25，
     * 且每名指挥官第 3 段都走了（位移 ≥ 15 格）
     */
    private void route(GameTestHelper ctx, long seed, String tag) {
        SoldierGameTests.reset(ctx, seed);
        legacy();
        SoldierGameTests.arena(ctx, 6);
        for (int x = 8; x <= 50; x++) for (int y = 1; y <= 4; y++) ctx.setBlock(new BlockPos(x, y, 24), Blocks.STONE);
        Vec3 start = new Vec3(15.5, 1, 15.5);
        List<Leg> legs = List.of(new Leg(new Vec3(58.5, 1, 15.5), SPRINT, 100), new Leg(new Vec3(58.5, 1, 34.5), SPRINT, 100),
                new Leg(new Vec3(22.5, 1, 34.5), SPRINT, 200));
        run(ctx, "gt_m_fc" + tag, start, 4, legs, 300, "route_" + tag, true, null);
    }

    /**
     * 作者「我走到他面前晃悠都不理我」：首领在第一名指挥官面前 3 格左右横移 ±1.5 格（步行）200 tick，然后背向它步行走开 15 格、停 200 tick。
     * 断言（AI 助手代定）：走开后每名指挥官 100 tick 内起步，指挥官起步延迟中位 ≤ 士兵中位 + 10
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_follow_cmd_d", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2000)
    public void ac_follow_cmd_2_wobble(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 8204);
        legacy();
        SoldierGameTests.arena(ctx, 6);
        run(ctx, "gt_m_fcw", new Vec3(40.5, 1, 40.5), 4, null, 300, "wobble", false, new double[]{3, 1.5, 200, 15});
    }

    /**
     * legs = null 时按 wobble = {离指挥官距离, 横移幅度, 横移 tick, 走开距离} 现场生成路线（第 settle tick 时按第一名指挥官的位置与朝向）
     */
    private void run(GameTestHelper ctx, String name, Vec3 start, int each, List<Leg> legsIn, int settle, String tag, boolean route, double[] wobble) {
        MinecraftServer server = ctx.getLevel().getServer();
        Vec3 abs0 = ctx.absoluteVec(start);
        GtBots.spawn(server, name, abs0, 0, 0, ctx.getLevel().dimension().identifier());
        boolean[] spawned = {false};
        long[] t0 = {-1};
        List<Unit> units = new ArrayList<>();
        List<double[]> lead = new ArrayList<>();
        List<Vec3> path = new ArrayList<>();
        /** 路线上每段的起步 tick（相对 t0）与停下 tick */
        List<int[]> segs = new ArrayList<>();
        Map<String, Integer> whyCount = new TreeMap<>();
        StringBuilder csv = new StringBuilder("t,leg,unit,rank,x,z,dist,speed,why,fresh,station,stationGo,target,gates,look\n");
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) return;
            if (!spawned[0]) {
                for (int k = 0; k < each * 2; k++) {
                    double a = k * Math.PI * 2 / (each * 2);
                    SoldierGameTests.spawn(ctx, new Vec3(start.x + Math.cos(a) * 4, 1, start.z + Math.sin(a) * 4), 0f,
                            k % 2 == 0 ? TroopFixture.SOLDIER : TroopFixture.COMMANDER, m.getUUID());
                }
                spawned[0] = true;
                return;
            }
            if (t0[0] < 0) {
                int n = 0;
                for (BotUnit u : NullArmy.soldiers()) if (server.getPlayerList().getPlayer(u.id) != null) n++;
                if (n < each * 2) {
                    pin(m, ctx.absoluteVec(start), 0);
                    return;
                }
                for (BotUnit u : NullArmy.soldiers()) {
                    ServerPlayer q = server.getPlayerList().getPlayer(u.id);
                    if (q != null) units.add(new Unit(u.id, q.getName().getString(), TroopFixture.of(u) == TroopFixture.COMMANDER));
                }
                if (route) pairHomes(server, units, tag);
                t0[0] = ctx.getTick();
            }
            int t = (int) (ctx.getTick() - t0[0]);
            if (t == settle) {
                List<Leg> legs = legsIn;
                if (legs == null) {
                    Unit c0 = units.stream().filter(u -> u.cmd).findFirst().orElseThrow();
                    ServerPlayer cp = server.getPlayerList().getPlayer(c0.id);
                    Vec3 at = ctx.relativeVec(cp.position());
                    double yaw = Math.toRadians(cp.getYRot());
                    Vec3 fwd = new Vec3(-Math.sin(yaw), 0, Math.cos(yaw)), side = new Vec3(fwd.z, 0, -fwd.x);
                    Vec3 front = at.add(fwd.scale(wobble[0]));
                    front = new Vec3(Math.max(6, Math.min(74, front.x)), 1, Math.max(6, Math.min(74, front.z)));
                    List<Leg> w = new ArrayList<>();
                    w.add(new Leg(front, 10, 0));
                    int sweeps = (int) Math.round(wobble[2] * WALK / (2 * wobble[1]));
                    for (int k = 0; k < sweeps; k++) w.add(new Leg(front.add(side.scale(k % 2 == 0 ? wobble[1] : -wobble[1])), WALK, 0));
                    Vec3 away = front.add(fwd.scale(wobble[3]));
                    away = new Vec3(Math.max(4, Math.min(76, away.x)), 1, Math.max(4, Math.min(76, away.z)));
                    w.add(new Leg(away, WALK, 200));
                    legs = w;
                }
                Vec3 cur = ctx.relativeVec(m.position());
                int tick = settle;
                for (int i = 0; i < legs.size(); i++) {
                    Leg l = legs.get(i);
                    int n = Math.max(1, (int) Math.ceil(cur.distanceTo(l.to) / l.speed));
                    int s0 = tick;
                    for (int k = 1; k <= n; k++) path.add(cur.lerp(l.to, k / (double) n));
                    tick += n;
                    for (int k = 0; k < l.pause; k++) path.add(l.to);
                    // 横移段不算单独的"起步"：wobble 只统计最后走开那一段
                    if (route || i == legs.size() - 1) segs.add(new int[]{s0, tick, tick + l.pause});
                    tick += l.pause;
                    cur = l.to;
                }
            }
            Vec3 want = t >= settle && t - settle < path.size() ? path.get(t - settle) : t < settle ? start : path.isEmpty() ? start : path.get(path.size() - 1);
            Vec3 prev = ctx.relativeVec(m.position());
            float yaw = want.distanceToSqr(prev) > 1e-4 ? (float) Math.toDegrees(Math.atan2(-(want.x - prev.x), want.z - prev.z)) : m.getYRot();
            pin(m, ctx.absoluteVec(want), yaw);
            lead.add(new double[]{want.x, want.z});
            int leg = -1;
            for (int i = 0; i < segs.size(); i++) if (t >= segs.get(i)[0] && t < segs.get(i)[2]) leg = i;
            for (Unit u : units) {
                ServerPlayer q = server.getPlayerList().getPlayer(u.id);
                Vec3 r = q == null ? new Vec3(Double.NaN, 0, Double.NaN) : ctx.relativeVec(q.position());
                u.pos.add(new double[]{r.x, r.z});
                double dist = Math.hypot(r.x - want.x, r.z - want.z);
                if(q!=null && t>=settle-20 && t%5==0) {
                    var actor=NullArmy.unitOf(q);var in=BotInput.of(q);var shadow=actor==null?null:BrainProbe.of(actor).legacy("shadow",Soldier.class);
                    var order=actor==null?null:BrainProbe.of(actor).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);var why=io.github.noncontextual.playerecho.brain.BrainSystem.why(u.id);
                    SoldierGameTests.log("FOLLOW-WAKE trace route=%s t=%d server=%d leg=%d bot=%s rank=%s distLeader=%.3f pos=%s velocity=%s yaw=%.2f order=%s held=%s starting=%s homing=%s escrow=%s snapshotTick=%s branch=%s branchTick=%s moveOwner=%s lookOwner=%s keys=%d,%d jump=%s sprint=%s clientSprint=%s sustain=%s restock=%s invisibility=%s descend=%s escape=%s pearlEscape=%s maceOccupied=%s loadout=%s maceSustain=%s recovery=%s lift=%s target=%s brainPresent=%s brain=%s net=%s; sparse observations do not classify reaction or near-arrival as a failure",
                            tag,t,server.getTickCount(),leg,u.name,u.cmd?"COMMANDER":"SOLDIER",dist,r,q.getDeltaMovement(),q.getYRot(),order,actor!=null&&BrainProbe.of(actor).legacy("command.held()",Boolean.class),actor!=null&&BrainProbe.of(actor).legacy("command.starting()",Boolean.class),actor!=null&&BrainProbe.of(actor).legacy("command.homing()",Boolean.class),EquipmentEscrow.held(q),shadow==null||shadow.snap==null?null:shadow.snap.tick,actor==null?null:actor.followBranch,actor==null?null:actor.followBranchTick,in.moveBy,in.lookBy,in.forward,in.strafe,in.jump,in.sprint,BotInput.clientSprinting(q),shadow!=null&&shadow.sustain.active(),shadow!=null&&shadow.restock.active(),shadow!=null&&shadow.snap!=null&&shadow.invisibility.active(shadow.snap.tick),shadow!=null&&shadow.descend.active(),shadow!=null&&shadow.escape.busy(),shadow!=null&&shadow.pearlEscape.active(),shadow!=null&&shadow.mace.occupied(),shadow!=null&&shadow.mace.loadout.active(),shadow!=null&&shadow.snap!=null&&shadow.mace.sustain.active(shadow.snap.tick),shadow!=null&&shadow.mace.recovery.active(),shadow!=null&&shadow.mace.lift.active(),actor==null?null:actor.target,why!=null,why,ElytraNet.describe(q));
                }
                String diag = ",,,,,,,";
                if (u.cmd) {
                    MacePack h = MacePack.LIVE.get(u.id);
                    if (h != null && h.snap != null) {
                        var s = h.snap;
                        String why = h.followWhy();
                        boolean fresh = h.followWhyTick() == s.tick;
                        var o = h.shell == null ? null : h.shell.order();
                        if (t >= settle) whyCount.merge((leg < 0 ? "pre" : "leg" + leg) + ":" + (fresh ? why : "unticked"), 1, Integer::sum);
                        String gates = (h.loadout.active() ? "L" : "") + (h.busy() ? "S" : "") + (h.sustain.active(s.tick) ? "E" : "") + (h.descend.active() ? "D" : "")
                                + (h.recovery.active() ? "R" : "");
                        diag = String.format(Locale.ROOT, "%s,%b,%s,%b,%d,%s,%s", why, fresh,
                                o == null || o.dest() == null ? "-" : String.format(Locale.ROOT, "%.1f/%.1f", o.dest().x() - ctx.absoluteVec(Vec3.ZERO).x, o.dest().z() - ctx.absoluteVec(Vec3.ZERO).z),
                                o != null && o.move(), s.target() == null ? -1 : s.target().id, gates, h.lookOwner);
                    }
                }
                if (t >= settle - 20)
                    csv.append(String.format(Locale.ROOT, "%d,%d,%s,%s,%.2f,%.2f,%.2f,%.3f,%s\n", t, leg, u.name, u.cmd ? "C" : "S", r.x, r.z, dist, u.speed(u.pos.size() - 1), diag));
            }
            int end = settle + Math.max(1, path.size());
            if (t < end || path.isEmpty()) return;
            if (server.getPlayerList().getPlayerByName(name) != null) GtBots.kill(server, name);
            try {
                Path out = Path.of("followcmd_" + tag + ".csv");
                Files.writeString(out, csv);
            } catch (IOException ignored) {
            }
            Stats st = stats(units, lead, segs);
            SoldierGameTests.log("AC-FOLLOW-CMD %s: start latency C %s | S %s; trailing C %s | S %s; catch-up C %s | S %s; caught leg C %.2f S %.2f; never-started C %d S %d",
                    tag, q3(st.lat[1]), q3(st.lat[0]), q3(st.trail[1]), q3(st.trail[0]), q3(st.catchUp[1]), q3(st.catchUp[0]), st.caught[1], st.caught[0], st.never[1], st.never[0]);
            SoldierGameTests.log("AC-FOLLOW-CMD %s: commander follow branches %s", tag, whyCount);
            double lc = med(st.lat[1]), ls = med(st.lat[0]);
            ctx.assertTrue(lc <= ls + 10, "AC-FOLLOW-CMD-1 1: commander start-latency median " + lc + " > soldiers " + ls + " + 10");
            ctx.assertTrue(st.never[1] == 0, "AC-FOLLOW-CMD-1: " + st.never[1] + " commander leg starts never moved");
            if (route) {
                double tc = med(st.trail[1]), ts = med(st.trail[0]);
                ctx.assertTrue(tc <= ts * 1.25 + 1, "AC-FOLLOW-CMD-1 2: commander trailing median " + tc + " > soldiers " + ts + " x1.25 + 1");
                ctx.assertTrue(st.caught[1] >= st.caught[0] - 0.25, "AC-FOLLOW-CMD-1 3: occluded leg caught-up share commanders " + st.caught[1] + " soldiers " + st.caught[0]);
                ctx.assertTrue(st.lastLegMin >= 15, "AC-FOLLOW-CMD-1 3: a commander moved only " + st.lastLegMin + " blocks on the occluded leg");
            }
            SoldierGameTests.finish(ctx);
        });
    }

    /**
     * R3-12（AI 助手代定）：路线三项比的是军衔效应；站位半径（home.base + 出兵时抽的 home.extra，起步门槛 = 半径 × U(0.4, 0.6)）是每兵的抽签，
     * 本种子指挥官中位 6.93 vs 士兵 4.32，差距来自抽签不是军衔。按名字排序后士兵 i 与指挥官 i 成对用同一个 home.extra（偶数对取士兵的、奇数对取指挥官的，两条抽签流各占一半），
     * 改习惯后按本兵自己的习惯重算站位（BotUnit.home，其余键照本兵）交给 CommandLayer.homeForTests（站位在构造时定下，之后改习惯不起作用）。断言不改
     */
    private static void pairHomes(MinecraftServer server, List<Unit> units, String tag) {
        List<Unit> s = new ArrayList<>(), c = new ArrayList<>();
        for (Unit u : units) (u.cmd ? c : s).add(u);
        s.sort(java.util.Comparator.comparing((Unit u) -> u.name));
        c.sort(java.util.Comparator.comparing((Unit u) -> u.name));
        StringBuilder log = new StringBuilder();
        for (int i = 0; i < Math.min(s.size(), c.size()); i++) {
            BotUnit soldier = NullArmy.unitOf(server.getPlayerList().getPlayer(s.get(i).id)), commander = NullArmy.unitOf(server.getPlayerList().getPlayer(c.get(i).id));
            BotUnit from = i % 2 == 0 ? soldier : commander, to = i % 2 == 0 ? commander : soldier;
            double extra = from.habits.profile().num("home.extra", 3.2);
            to.habits.profile().override("home.extra", extra);
            to.command.homeForTests(BotUnit.home(to.habits.profile()));
            log.append(String.format(Locale.ROOT, " %s+%s=%.2f", s.get(i).name, c.get(i).name, extra));
        }
        SoldierGameTests.log("AC-FOLLOW-CMD %s: paired home.extra%s", tag, log);
    }

    private static void pin(ServerPlayer m, Vec3 abs, float yaw) {
        m.snapTo(abs);
        m.setDeltaMovement(Vec3.ZERO);
        m.setYRot(yaw);
        m.setYHeadRot(yaw);
        m.setYBodyRot(yaw);
    }

    /** [0] = 士兵、[1] = 指挥官 */
    static final class Stats {
        @SuppressWarnings("unchecked")
        final List<Double>[] lat = new List[]{new ArrayList<>(), new ArrayList<>()}, trail = new List[]{new ArrayList<>(), new ArrayList<>()},
                catchUp = new List[]{new ArrayList<>(), new ArrayList<>()};
        final double[] caught = new double[2];
        final int[] never = new int[2];
        double lastLegMin = Double.POSITIVE_INFINITY;
    }

    static Stats stats(List<Unit> units, List<double[]> lead, List<int[]> segs) {
        Stats st = new Stats();
        int[] caughtN = new int[2], caughtD = new int[2];
        for (Unit u : units) {
            int g = u.cmd ? 1 : 0;
            for (int si = 0; si < segs.size(); si++) {
                int[] s = segs.get(si);
                int lat = -1;
                for (int t = s[0]; t + 2 < s[2] && t + 2 < u.pos.size(); t++)
                    if (u.speed(t) > MOVING && u.speed(t + 1) > MOVING && u.speed(t + 2) > MOVING) {
                        lat = t - s[0];
                        break;
                    }
                if (lat < 0) {
                    st.never[g]++;
                    lat = s[2] - s[0];
                }
                st.lat[g].add((double) lat);
                for (int t = s[0]; t < s[1] && t < u.pos.size(); t++) st.trail[g].add(dist(u.pos.get(t), lead.get(t)));
                int cu = -1;
                for (int t = s[1]; t < s[2] && t < u.pos.size(); t++)
                    if (dist(u.pos.get(t), lead.get(t)) <= CAUGHT) {
                        cu = t - s[1];
                        break;
                    }
                st.catchUp[g].add((double) (cu < 0 ? s[2] - s[1] : cu));
                if (si == segs.size() - 1) {
                    caughtD[g]++;
                    if (cu >= 0) caughtN[g]++;
                    if (u.cmd && s[0] < u.pos.size() && s[2] - 1 < u.pos.size())
                        st.lastLegMin = Math.min(st.lastLegMin, dist(u.pos.get(s[0]), u.pos.get(s[2] - 1)));
                }
            }
        }
        for (int g = 0; g < 2; g++) st.caught[g] = caughtN[g] / (double) Math.max(1, caughtD[g]);
        return st;
    }

    static double dist(double[] a, double[] b) {
        return Math.hypot(a[0] - b[0], a[1] - b[1]);
    }

    static double med(List<Double> xs) {
        if (xs.isEmpty()) return Double.NaN;
        List<Double> s = new ArrayList<>(xs);
        s.sort(null);
        return s.get(s.size() / 2);
    }

    static String q3(List<Double> xs) {
        if (xs.isEmpty()) return "-";
        List<Double> s = new ArrayList<>(xs);
        s.sort(null);
        return String.format(Locale.ROOT, "%.1f/%.1f/%.1f (n %d)", s.get((int) (0.1 * (s.size() - 1))), s.get(s.size() / 2), s.get((int) Math.ceil(0.9 * (s.size() - 1))), s.size());
    }
    // ---------------- AC-HOLD-CMD-1：指挥官执行驻扎目的地；「到不了」一条命令一次 ----------------

    /**
     * 作者 10-31「屏幕一直显示(第三队到不了，三人在原地驻扎)」：4 名指挥官（出生在领袖身前、背对领袖）。①驻扎到 30 格外可达的点：600 tick 内都走到自己的点 3 格内，
     * 期间没有「到不了」；②驻扎到封闭石室里的点：1200 tick 内「到不了」恰好 1 条（线 AI 助手代定）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_hold_cmd_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3600)
    public void ac_follow_cmd_3_hold_commanders(GameTestHelper ctx) {
        legacy();
        MinecraftServer server = ctx.getLevel().getServer();
        long[] mark = {0};
        int[] stage = {0}, barFrom = {0};
        List<String> fails = new ArrayList<>();
        TroopFixture[] ranks = new TroopFixture[4];
        java.util.Arrays.fill(ranks, TroopFixture.COMMANDER);
        LeaderOrderGameTests.army(ctx, 8211, "gt_hc1_lead", ranks, (p, t) -> {
            switch (stage[0]) {
                case 0 -> {
                    if (t < 60) return false;
                    Vec3 R = ctx.absoluteVec(new Vec3(10.5, 1, 40.5));
                    barFrom[0] = GtEvents.notifications.size();
                    var r = LeaderOrderGameTests.say(p, String.format(Locale.ROOT, "playerecho army order area %.1f %.1f %.1f @all", R.x, R.y, R.z));
                    ctx.assertTrue(r.result() == 1, "AC-HOLD-CMD-1: " + r.text());
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    int in = 0;
                    List<String> far = new ArrayList<>();
                    for (ServerPlayer q : LeaderOrderGameTests.units(server)) {
                        UnitOrders.Pts pts = LeaderOrderGameTests.army().points.get(q.getName().getString().toLowerCase(Locale.ROOT));
                        double d = pts == null || pts.slot == null ? 99 : LeaderOrderGameTests.horiz(q.position(), LeaderOrderGameTests.v(pts.slot));
                        if (d <= LeaderArmy.HOLD_ARRIVE) in++;
                        else far.add(String.format(Locale.ROOT, "%s %.1f %s", q.getName().getString(), d, MacePack.LIVE.get(q.getUUID()) == null ? "-" : MacePack.LIVE.get(q.getUUID()).followWhy()));
                    }
                    // 修之前的对照要看到到期后的「到不了」：没到齐就等满 900 tick（TRAVEL_TIMEOUT 600 + 300）再判
                    if (in < 4 && t - mark[0] < 900) return false;
                    SoldierGameTests.log("AC-HOLD-CMD-1 1: %d/4 commanders at their hold points after %d ticks; far %s; unreachable notices %s", in, t - mark[0], far, unreach(barFrom[0]));
                    if (!(in == 4 && t - mark[0] <= 600)) fails.add("1: " + in + "/4 commanders reached their hold points, " + (t - mark[0]) + " ticks: " + far);
                    if (!unreach(barFrom[0]).isEmpty()) fails.add("1: unreachable notice for a reachable point " + unreach(barFrom[0]));
                    // 作者自查用的 /playerecho unit <名字> why：锤兵宿主要给出跟随一支、首领、站位、命令、空闲几行
                    String who = LeaderOrderGameTests.units(server).get(0).getName().getString();
                    var why = CommandGameTests.run(server.createCommandSourceStack(), "playerecho unit " + who + " why");
                    String out = String.join(" | ", why.out().strings());
                    SoldierGameTests.log("AC-HOLD-CMD-1 why: %s", out);
                    if (why.result() != 1 || !out.contains("跟随：") || !out.contains("站位：") || !out.contains("命令：")) fails.add("why output " + out);
                    for (int x = 50; x <= 76; x++) for (int y = 1; y <= 6; y++) for (int z = 50; z <= 76; z++)
                        if (x == 50 || x == 76 || y == 6 || z == 50 || z == 76) ctx.setBlock(new BlockPos(x, y, z), Blocks.BEDROCK.defaultBlockState());
                    Vec3 R = ctx.absoluteVec(new Vec3(63.5, 1, 63.5));
                    var r = LeaderOrderGameTests.say(p, String.format(Locale.ROOT, "playerecho army order area %.1f %.1f %.1f @all", R.x, R.y, R.z));
                    ctx.assertTrue(r.result() == 1, "AC-HOLD-CMD-1 2: " + r.text());
                    barFrom[0] = GtEvents.notifications.size();
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    if (t - mark[0] < 1200) return false;
                    List<String> u = unreach(barFrom[0]);
                    SoldierGameTests.log("AC-HOLD-CMD-1 2: unreachable notices over 1200 ticks %s", u);
                    if (u.size() != 1) fails.add("2: unreachable notices " + u);
                    ctx.assertTrue(fails.isEmpty(), "AC-HOLD-CMD-1 " + fails);
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    private static List<String> unreach(int from) {
        List<String> u = new ArrayList<>();
        for (String l : GtEvents.notifications.subList(Math.min(from, GtEvents.notifications.size()), GtEvents.notifications.size())) if (l.contains("到不了")) u.add(l);
        return u;
    }

    /** 对照：HOLD_CELLS_OFF=1 用修之前的驻扎阵位（FOLLOW_LEGACY_GATE 对照随 Follow 的站位分支在 S2 删除） */
    private static void legacy() {
    }

    // ---------------- AC-HOLD-SPREAD-1：多人驻扎不挤 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_hold_spread_a", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void ac_follow_cmd_4_spread_flat8(GameTestHelper ctx) {
        spread(ctx, 8221, 8, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_hold_spread_b", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void ac_follow_cmd_4_spread_flat16(GameTestHelper ctx) {
        spread(ctx, 8222, 16, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_hold_spread_c", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void ac_follow_cmd_4_spread_plat8(GameTestHelper ctx) {
        spread(ctx, 8223, 8, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_hold_spread_d", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void ac_follow_cmd_4_spread_plat16(GameTestHelper ctx) {
        spread(ctx, 8224, 16, true);
    }

    /**
     * 作者 10-31「多人队伍驻扎的话会拥挤」：n 名士兵驻扎（平地：16 格外的点；台子：高 4 格的 7 × 7 台子中央，兵先放到台面上，一侧有 1 格宽台阶下到地面），下令后第 500–1100 tick 每 10 tick 采样。
     * 断言（AI 助手代定）：①最近队友水平距离中位 ≥ 1.5；②两两 &lt; 1.0 格的占比 ≤ 0.05；③着地站在过不了落点检查的格（会摔的边上）的兵-采样 = 0（台子）；
     * ④不在路上的兵离自己的站格 ≤ 1.0 格的占比 ≥ 0.9
     */
    private void spread(GameTestHelper ctx, long seed, int n, boolean platform) {
        legacy();
        MinecraftServer server = ctx.getLevel().getServer();
        long[] mark = {0};
        int[] stage = {0}, pairs = {0, 0}, edge = {0}, own = {0, 0};
        List<Double> near = new ArrayList<>();
        Map<String, Long> arrivedAt = new java.util.HashMap<>();
        java.util.Set<String> left = new java.util.HashSet<>();
        Vec3 dest = platform ? new Vec3(40.5, 5, 50.5) : new Vec3(40.5, 1, 50.5);
        LeaderOrderGameTests.army(ctx, seed, "gt_hs_lead" + n + (platform ? "p" : "f"), n, (p, t) -> {
            switch (stage[0]) {
                case 0 -> {
                    if (platform && t == 1) {
                        for (int x = 37; x <= 43; x++) for (int z = 47; z <= 53; z++) for (int y = 1; y <= 4; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE.defaultBlockState());
                        for (int k = 1; k <= 4; k++) for (int y = 1; y <= k; y++) ctx.setBlock(new BlockPos(40, y, 42 + k), Blocks.STONE.defaultBlockState());
                    }
                    if (t < (platform ? 22 : 60)) return false;
                    if (t == (platform ? 22 : 60)) {
                        Vec3 R = ctx.absoluteVec(dest);
                        var r = LeaderOrderGameTests.say(p, String.format(Locale.ROOT, "playerecho army order area %.1f %.1f %.1f @all", R.x, R.y, R.z));
                        ctx.assertTrue(r.result() == 1, "AC-HOLD-SPREAD-1: " + r.text());
                    }
                    // 台子场景测的是台面上的挤与边，不测爬台阶：兵在地面上听完驻扎令（听到延迟 ≤ LeaderDraws.HEAR_MAX）再放到台面内 5 × 5 上，从这时起算。
                    // 原来先放上台再下令，没听到的兵按跟随我往台下的领袖走上台阶，整轮里有兵在台阶边超时（11-01 R3）
                    if (platform && t < 22 + LeaderDraws.HEAR_MAX + 1) return false;
                    if (platform) {
                        int i = 0;
                        for (ServerPlayer q : LeaderOrderGameTests.units(server)) {
                            Vec3 at = ctx.absoluteVec(new Vec3(38.5 + i % 5, 5, 48.5 + (i / 5) % 5));
                            q.teleportTo(at.x, at.y, at.z);
                            i++;
                        }
                    }
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    long dt = t - mark[0];
                    // 诊断：到过站格（≤ 1 格）的兵第一次离站格 > 3 格时记一行
                    for (ServerPlayer q : LeaderOrderGameTests.units(server)) {
                        UnitOrders.Pts pts = LeaderOrderGameTests.army().points.get(q.getName().getString().toLowerCase(Locale.ROOT));
                        if (pts == null || pts.slot == null) continue;
                        double d = LeaderOrderGameTests.horiz(q.position(), LeaderOrderGameTests.v(pts.slot));
                        String k = q.getName().getString();
                        if (d <= 1) arrivedAt.putIfAbsent(k, dt);
                        else if (d > 3 && arrivedAt.containsKey(k) && left.add(k)) {
                            BotUnit u = NullArmy.unitOf(q);
                            Vec3 at = ctx.relativeVec(q.position()), sl = ctx.relativeVec(LeaderOrderGameTests.v(pts.slot));
                            SoldierGameTests.log("AC-HOLD-SPREAD-1 left %s dt %d (arrived %d): at %.1f,%.1f,%.1f slot %.1f,%.1f,%.1f travel %b order %s target %s idle %b",
                                    k, dt, arrivedAt.get(k), at.x, at.y, at.z, sl.x, sl.y, sl.z, pts.travel, BrainProbe.of(u).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class), u.target == null ? "-" : u.target.getName().getString(), u.idleGate);
                        }
                    }
                    if (dt >= 500 && dt % 10 == 0) {
                        List<ServerPlayer> us = LeaderOrderGameTests.units(server);
                        for (ServerPlayer q : us) {
                            double best = Double.POSITIVE_INFINITY;
                            for (ServerPlayer o : us) if (o != q) best = Math.min(best, Math.hypot(q.getX() - o.getX(), q.getZ() - o.getZ()));
                            near.add(best);
                            UnitOrders.Pts pts = LeaderOrderGameTests.army().points.get(q.getName().getString().toLowerCase(Locale.ROOT));
                            if (pts != null && pts.slot != null && !pts.travel) {
                                own[1]++;
                                if (LeaderOrderGameTests.horiz(q.position(), LeaderOrderGameTests.v(pts.slot)) <= 1.0) own[0]++;
                            }
                            if (platform && pts != null && !pts.travel && q.onGround() && !NavGeometry.safeSpot(new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(q, b -> false, false), q.getX(), q.getY(), q.getZ())) {
                                if (edge[0]++ < 6) {
                                    BotUnit u = NullArmy.unitOf(q);
                                    Vec3 at = ctx.relativeVec(q.position()), sl = ctx.relativeVec(LeaderOrderGameTests.v(pts.slot));
                                    SoldierGameTests.log("AC-HOLD-SPREAD-1 unsafe %s dt %d: at %.2f,%.2f,%.2f slot %.1f,%.1f,%.1f order %s idle %b holdCell %b",
                                            q.getName().getString(), dt, at.x, at.y, at.z, sl.x, sl.y, sl.z, BrainProbe.of(u).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class), u.idleGate, u.holdSpot.holdCell);
                                }
                            }
                        }
                        for (int i = 0; i < us.size(); i++)
                            for (int j = i + 1; j < us.size(); j++) {
                                pairs[1]++;
                                if (Math.hypot(us.get(i).getX() - us.get(j).getX(), us.get(i).getZ() - us.get(j).getZ()) < 1.0) pairs[0]++;
                            }
                    }
                    if (dt < 1100) return false;
                    double nm = med(near), pr = pairs[0] / (double) Math.max(1, pairs[1]), ow = own[0] / (double) Math.max(1, own[1]);
                    SoldierGameTests.log("AC-HOLD-SPREAD-1 n=%d %s cells=%b: nearest-mate %s; pairs<1.0 %.3f (n %d); on unsafe cell %d; within 1.0 of own cell %.2f (n %d)",
                            n, platform ? "platform" : "flat", true, q3(near), pr, pairs[1], edge[0], ow, own[1]);
                    StringBuilder who = new StringBuilder();
                    for (ServerPlayer q : LeaderOrderGameTests.units(server)) {
                        UnitOrders.Pts pts = LeaderOrderGameTests.army().points.get(q.getName().getString().toLowerCase(Locale.ROOT));
                        Vec3 at = ctx.relativeVec(q.position());
                        Vec3 sl = pts == null || pts.slot == null ? null : ctx.relativeVec(LeaderOrderGameTests.v(pts.slot));
                        who.append(String.format(Locale.ROOT, " [%.1f,%.1f,%.1f slot %s%s]", at.x, at.y, at.z,
                                sl == null ? "-" : String.format(Locale.ROOT, "%.1f,%.1f,%.1f", sl.x, sl.y, sl.z), pts != null && pts.travel ? " travel" : ""));
                    }
                    SoldierGameTests.log("AC-HOLD-SPREAD-1 n=%d %s end:%s", n, platform ? "platform" : "flat", who);
                    ctx.assertTrue(nm >= 1.5, "AC-HOLD-SPREAD-1 1: nearest-mate median " + nm);
                    ctx.assertTrue(pr <= 0.05, "AC-HOLD-SPREAD-1 2: close-pair share " + pr);
                    ctx.assertTrue(edge[0] == 0, "AC-HOLD-SPREAD-1 3: " + edge[0] + " unit-samples on unsafe cells");
                    ctx.assertTrue(ow >= 0.9, "AC-HOLD-SPREAD-1 4: within 1 block of own cell " + ow);
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    /** Actual columns retain their default kit/flight/idle behavior; only the leader follows the scripted test route. */
    @GameTest(environment="fakesoldiers-gametest:ac_follow_restart_roles",structure="fakesoldiers-gametest:arena_open",maxTicks=1500)
    public void actualRoleColumnsWakeAcrossWalkingSprintingTurnsAndRestarts(GameTestHelper ctx) {
        int[] phase={0},epoch={-1};
        var ids=new ArrayList<UUID>();var starts=new LinkedHashMap<UUID,Vec3>();
        var taskSeen=new LinkedHashMap<UUID,boolean[]>();var motionAt=new LinkedHashMap<UUID,int[]>();
        int slow=(int)Math.ceil(20/WALK),fast=(int)Math.ceil(20/SPRINT),again=(int)Math.ceil(15/WALK);
        int[] begin={300,300+slow+120,300+slow+120+fast+150};
        int finish=begin[2]+again+200;
        LeaderPanelGameTests.run(ctx,"gt_restart_roles",(leader,tick)->{
            var server=ctx.getLevel().getServer();
            if(phase[0]==0) {
                if(tick<3)return false;
                SoldierGameTests.arena(ctx,6);
                pin(leader,ctx.absoluteVec(new Vec3(40.5,1,40.5)),0);
                SoldierGameTests.spawn(ctx,new Vec3(37.5,1,38.5),0,TroopFixture.SOLDIER,leader.getUUID());
                SoldierGameTests.spawn(ctx,new Vec3(40.5,1,38.5),0,TroopFixture.COMMANDER,leader.getUUID());
                SoldierGameTests.spawn(ctx,new Vec3(43.5,1,38.5),0,TroopFixture.WRAITH,leader.getUUID());
                ctx.assertTrue(GtFixtures.spawn(ctx.getLevel(),ctx.absoluteVec(new Vec3(43.5,1,42.5)),0,GtFixtures.UNDERSCORE,leader.getUUID(),false,-1),"spawn actual underscore column");
                phase[0]=1;return false;
            }
            if(epoch[0]<0) {
                var actors=SoldierGameTests.units(ctx);
                if(actors.size()<4)return false;
                ctx.assertTrue(actors.size()==4,"exact four-role cohort");
                for(var actor:actors){ids.add(actor.getUUID());taskSeen.put(actor.getUUID(),new boolean[3]);motionAt.put(actor.getUUID(),new int[]{-1,-1,-1});}
                epoch[0]=tick;
            }
            int t=tick-epoch[0],leg=t<begin[0]?-1:t<begin[1]?0:t<begin[2]?1:2;
            Vec3 wanted=new Vec3(40.5,1,40.5);
            if(leg==0)wanted=wanted.add(Math.min(20,(t-begin[0])*WALK),0,0);
            if(leg==1)wanted=new Vec3(60.5,1,40.5+Math.min(20,(t-begin[1])*SPRINT));
            if(leg==2)wanted=new Vec3(60.5-Math.min(15,(t-begin[2])*WALK),1,60.5);
            Vec3 previous=ctx.relativeVec(leader.position());
            float yaw=wanted.distanceToSqr(previous)<1e-8?leader.getYRot():(float)Math.toDegrees(Math.atan2(-(wanted.x-previous.x),wanted.z-previous.z));
            pin(leader,ctx.absoluteVec(wanted),yaw);
            for(var id:ids) {
                var player=server.getPlayerList().getPlayer(id);ctx.assertTrue(player!=null,"role cannot disappear during ordinary follow");
                var unit=NullArmy.unitOf(player);var in=BotInput.of(player);var order=BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);
                ctx.assertTrue(unit.target==null,"empty flat field must remain a follow scenario");
                if(leg>=0) {
                    if(t==begin[leg])starts.put(id,player.position());
                    if(order!=null&&order.move())taskSeen.get(id)[leg]=true;
                    Vec3 start=starts.get(id);
                    if(start!=null&&taskSeen.get(id)[leg]&&Math.hypot(player.getX()-start.x,player.getZ()-start.z)>=.3&&motionAt.get(id)[leg]<0)motionAt.get(id)[leg]=t-begin[leg];
                    if(t==begin[leg]+100)ctx.assertTrue(motionAt.get(id)[leg]>=0,"existing100tick walk-away wake gate failed for "+player.getName().getString()+" leg "+leg+" order="+order);
                }
                if(t%10==0) {
                    var sh=BrainProbe.of(unit).legacy("shadow",Soldier.class);var why=io.github.noncontextual.playerecho.brain.BrainSystem.why(id);
                    SoldierGameTests.log("FOLLOW-ROLES t=%d leg=%d bot=%s rank=%s person=%s server=%d snapshot=%s branch=%s branchTick=%d held=%s starting=%s homing=%s escrow=%s order=%s pos=%s velocity=%s moveOwner=%s lookOwner=%s keys=%d,%d sustain=%s restock=%s descend=%s recovery=%s lift=%s whyPresent=%s why=%s",
                            t,leg,player.getName().getString(),TroopFixture.of(unit),unit.spec,server.getTickCount(),sh==null||sh.snap==null?null:sh.snap.tick,unit.followBranch,unit.followBranchTick,BrainProbe.of(unit).legacy("command.held()",Boolean.class),BrainProbe.of(unit).legacy("command.starting()",Boolean.class),BrainProbe.of(unit).legacy("command.homing()",Boolean.class),EquipmentEscrow.held(player),order,ctx.relativeVec(player.position()),player.getDeltaMovement(),in.moveBy,in.lookBy,in.forward,in.strafe,sh!=null&&sh.sustain.active(),sh!=null&&sh.restock.active(),sh!=null&&sh.descend.active(),sh!=null&&sh.mace.recovery.active(),sh!=null&&sh.mace.lift.active(),why!=null,why);
                }
                if(t>=finish) {
                    ctx.assertTrue(order!=null&&order.dest()!=null,"final actual assigned follow spot");
                    double off=Math.hypot(player.getX()-order.dest().x(),player.getZ()-order.dest().z());
                    ctx.assertTrue(off<=4,"existing C7-4 assigned-slot4 gate after200tick final stop: "+player.getName().getString()+" off="+off);
                    SoldierGameTests.log("FOLLOW-ROLES end bot=%s actualWakeLatencies=%s assignedSpotDistance=%.3f; near-range stationary behavior was not a failure",player.getName().getString(),java.util.Arrays.toString(motionAt.get(id)),off);
                }
            }
            return t>=finish;
        });
    }
}
