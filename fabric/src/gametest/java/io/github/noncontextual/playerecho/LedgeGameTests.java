package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputTick;
import io.github.noncontextual.playerecho.input.LedgeGuard;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/**
 * 起跳闸（docs/design/ledge_guard.md）：录像 15_22_21 屋顶上的场面缩小版。离地 36 格、3 格宽的屋顶条，两侧都是致命落差，中间有 1 / 2 / 1 格的缺口；
 * 首领沿条来回走（钉住位置，每 tick 0.26 格 ≈ 原版疾跑，-Dplayerecho.gtLedgeSpeed 可改），一群兵跟着。判：下落 ≥ 10 格的次数 = 0，
 * 且跟得上：三个缺口每个都有兵到过对面、2 格的那个缺口对面到过 ≥ GAP2_MIN 名、首领 8 格内（在屋顶上）的采样占比 ≥ NEAR_MIN
 *（评审 11-14：只判下落时"不跳、一直潜行"的实现也能过；-Dplayerecho.ledgeGate=hold 就是这样的对照，必须红）。照报起跳按来源的计数、闸拦下的次数、
 * 到过最远一侧又回到起点一侧的人数（种子间 1–29，太散，不判）
 */
public class LedgeGameTests {
    static final int H = 36;
    /**
     * 跟随下限（AI 助手代定，按 11-14 实测，design §8）：2 格缺口对面到过的人数各种子 37–45、hold 对照 0；8 格内占比各种子 46–64%、hold 对照 40.7%
     *（这一项分不开，只作"整群卡死"的粗线）
     */
    static final double NEAR_MIN = 35;
    static final int GAP2_MIN = 20;

    /**
     * -Dplayerecho.gtLedgeN（默认 45）名兵；-Dplayerecho.gtLedgeTicks（默认 1200）。兵出在条的前段（每格一名，3 格宽），首领第 60 tick 起来回走。
     * 下落 = 脚比屋顶面低 10 格以上（回到屋顶面再算下一次）；死在半空 / 落地的也在过线那一刻计上
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_ledge_roof", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_ledge_roof_strip(GameTestHelper ctx) {
        reset(ctx, 9611);
        arena(ctx, H + 8);
        MinecraftServer server = ctx.getLevel().getServer();
        net.minecraft.world.phys.AABB tb = ctx.getRelativeBounds();
        final int cx = (int) Math.floor((tb.minX + tb.maxX) / 2), cz = (int) Math.floor((tb.minZ + tb.maxZ) / 2);
        final int x0 = cx - 22, x1 = cx + 22, n = Integer.getInteger("playerecho.gtLedgeN", 45), ticks = Integer.getInteger("playerecho.gtLedgeTicks", 1200);
        for (int x = x0; x <= x1; x++) for (int z = cz - 1; z <= cz + 1; z++) ctx.setBlock(new BlockPos(x, H, z), Blocks.STONE);
        // 缺口：1 格、2 格、1 格（整条宽）
        for (int x : new int[]{x0 + 16, x0 + 26, x0 + 27, x0 + 36}) for (int z = cz - 1; z <= cz + 1; z++) ctx.setBlock(new BlockPos(x, H, z), Blocks.AIR);
        final double lo = x0 + 1.5, hi = x1 - 1.5, speed = Double.parseDouble(System.getProperty("playerecho.gtLedgeSpeed", "0.26"));
        String leader = "gt_m_ledge", tag = "AC-LEDGE-ROOF";
        GtFixtures.master(ctx, leader, new Vec3(lo, H + 1, cz + 0.5), -90f);
        LedgeGuard.resetStats();
        io.github.noncontextual.playerecho.brain.control.nav.JumpSim.checks = io.github.noncontextual.playerecho.brain.control.nav.JumpSim.sims = io.github.noncontextual.playerecho.brain.control.nav.JumpSim.nanos = 0;
        LedgeGuard.TRACE = Boolean.parseBoolean(System.getProperty("playerecho.gtLedgeTrace", "true"));
        boolean[] spawned = {false};
        long[] t0 = {-1};
        Map<UUID, Boolean> below = new HashMap<>();
        int[] falls = {0};
        StringBuilder fallLog = new StringBuilder();
        long[] near = {0}, nearN = {0};
        // 每名兵在屋顶上到过的最远处（相对 x0）；到过最后一个缺口对面之后又回到第一个缺口之前的兵
        Map<UUID, Double> far = new HashMap<>();
        java.util.Set<UUID> back = new java.util.HashSet<>();
        final double[] beyond = {17.5, 28.5, 37.5};
        String[] failed = {null};
        log(tag + " strip x=%d..%d z=%d±1 H=%d gaps at +16, +26..27, +36; n=%d ticks=%d gate act=%s", x0, x1, cz, H, n, ticks, LedgeGuard.ACT);
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName(leader);
            if (m == null) {
                if (spawned[0]) throw error(ctx, tag + ": leader left");
                return;
            }
            m.setInvulnerable(true);
            long t = t0[0] < 0 ? 0 : ctx.getTick() - t0[0];
            // 首领：第 60 tick 起在 lo..hi 之间来回走（三角波）
            double span = hi - lo, s = Math.max(0, t - 60) * speed, ph = s % (2 * span);
            double lx = lo + (ph <= span ? ph : 2 * span - ph);
            Vec3 at = ctx.absoluteVec(new Vec3(lx, H + 1, cz + 0.5));
            if (m.position().distanceToSqr(at) > 1e-6) m.snapTo(at);
            m.setOnGround(true);
            if (!spawned[0]) {
                if (ctx.getTick() < 5) return;
                GlobalRng.set(Rng.of(new Random(salted("ac_ledge_roof_strip".hashCode()))));
                for (int k = 0; k < n; k++) spawn(ctx, new Vec3(x0 + 0.5 + k / 3, H + 1, cz - 1 + k % 3 + 0.5), -90f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            var us = units(ctx);
            if (t0[0] < 0) {
                if (us.size() < n) return;
                t0[0] = ctx.getTick();
                return;
            }
            for (ServerPlayer q : us) {
                double ry = ctx.relativeVec(q.position()).y;
                UUID id = q.getUUID();
                if (ry >= H + 0.5) below.put(id, false);
                else if (ry < H + 1 - 10 && !Boolean.TRUE.equals(below.get(id))) {
                    below.put(id, true);
                    falls[0]++;
                    Vec3 r = ctx.relativeVec(q.position());
                    if (fallLog.length() < 3000) fallLog.append(String.format(Locale.ROOT, " [%s t%d at %.1f,%.1f]", q.getName().getString(), t, r.x - x0, r.z - cz));
                }
                if (ry >= H + 0.5) {
                    double rx = ctx.relativeVec(q.position()).x - x0, f = far.merge(id, rx, Math::max);
                    if (f >= beyond[2] && rx < 15.5) back.add(id);
                }
                if (t % 20 == 0) {
                    nearN[0]++;
                    if (Math.abs(q.getX() - m.getX()) <= 8 && ry >= H + 0.5) near[0]++;
                }
            }
            if (t % 200 == 0) {
                int alive = us.size(), onRoof = 0, jumps = 0;
                for (ServerPlayer q : us) {
                    if (ctx.relativeVec(q.position()).y >= H + 0.5) onRoof++;
                    jumps += BotInput.of(q).ledge.takeoffs;
                }
                log(tag + " t=%d leaderX=%.0f: falls>=10 %d, alive %d/%d, on the roof %d, takeoffs %d, within 8 of the leader (on the roof) %.1f%% of samples", t, lx - x0, falls[0], alive, n, onRoof,
                        jumps, 100.0 * near[0] / Math.max(1, nearN[0]));
            }
            if (t < ticks) return;
            int[] crossed = new int[beyond.length];
            for (double f : far.values()) for (int i = 0; i < beyond.length; i++) if (f >= beyond[i]) crossed[i]++;
            double nearPct = 100.0 * near[0] / Math.max(1, nearN[0]);
            int minCross = Math.min(crossed[0], Math.min(crossed[1], crossed[2]));
            log(tag + " end: falls>=10 %d, within 8 %.1f%%, crossed gaps %d / %d / %d, back over all three %d (of %d)%s",
                    falls[0], nearPct, crossed[0], crossed[1], crossed[2], back.size(), n, fallLog);
            log(tag + " ledge: %s", LedgeGuard.report());
            log(tag + " jumpSim: checks=%d sims=%d total=%.1f ms over %d ticks = %.3f ms/tick, %.1f us/check", io.github.noncontextual.playerecho.brain.control.nav.JumpSim.checks, io.github.noncontextual.playerecho.brain.control.nav.JumpSim.sims, io.github.noncontextual.playerecho.brain.control.nav.JumpSim.nanos / 1e6, ticks,
                    io.github.noncontextual.playerecho.brain.control.nav.JumpSim.nanos / 1e6 / ticks, io.github.noncontextual.playerecho.brain.control.nav.JumpSim.nanos / 1e3 / Math.max(1, io.github.noncontextual.playerecho.brain.control.nav.JumpSim.checks));
            LedgeGuard.TRACE = false;
            String bad = falls[0] != 0 ? String.format(Locale.ROOT, "%d falls >= 10 blocks:%s", falls[0], fallLog)
                    : nearPct < NEAR_MIN ? String.format(Locale.ROOT, "only %.1f%% of samples within 8 of the leader (line %.0f%%)", nearPct, NEAR_MIN)
                    : minCross < 1 || crossed[1] < GAP2_MIN ? String.format(Locale.ROOT, "gaps crossed by %d / %d / %d soldiers (every gap >= 1, the 2-wide one >= %d)", crossed[0], crossed[1], crossed[2], GAP2_MIN) : null;
            if (bad != null) {
                failed[0] = tag + ": " + bad;
                GtFixtures.killMaster(ctx, leader);
                throw error(ctx, "%s", failed[0]);
            }
            GtFixtures.killMaster(ctx, leader);
            finish(ctx);
        });
    }

    /**
     * 垫高这一步里只有起跳 / 放块与潜行对中是边缘作业（ledge_guard §2，评审 11-14）：走向柱列、半空往回拉是普通移动，照 FREE 过后果检查与靠边保护。
     * 离地 H 格、3 格宽的屋顶条一头接着 4 格高的台子，首领站在台上，一群兵从条上跟过去、到墙根垫方块上台；条两侧是致命落差，墙根三列柱子有两列挨着悬崖。
     * 判：垫高这一步里在地上、不潜行、按着前进的 tick（只会是走向柱列那一支）声明的意图都不是 EDGE_WORK；≥ 4 名兵真的垫过高；到台上的兵 ≥ PILLAR_UP_MIN 名。
     * 下落 ≥ 10 格只照报不判：改前（8e926f93）与改后各跑 5–6 次都是约每两次一次（柱顶 / 墙根上台阶跳在空中被挤出去），这一条不是本测试改的东西，
     * 判了就是一个一半时间红的门（design §8、§10）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_ledge_pillar_walk", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_ledge_pillar_walk(GameTestHelper ctx) {
        reset(ctx, 9612);
        arena(ctx, H + 12);
        MinecraftServer server = ctx.getLevel().getServer();
        net.minecraft.world.phys.AABB tb = ctx.getRelativeBounds();
        final int cx = (int) Math.floor((tb.minX + tb.maxX) / 2), cz = (int) Math.floor((tb.minZ + tb.maxZ) / 2);
        final int n = Integer.getInteger("playerecho.gtLedgePillarN", 8), ticks = Integer.getInteger("playerecho.gtLedgeTicks", 1200);
        for (int x = cx - 14; x <= cx + 1; x++) for (int z = cz - 1; z <= cz + 1; z++) ctx.setBlock(new BlockPos(x, H, z), Blocks.STONE);
        for (int x = cx + 2; x <= cx + 8; x++) for (int z = cz - 3; z <= cz + 3; z++) for (int y = H; y <= H + 4; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
        String leader = "gt_m_ledgep", tag = "AC-LEDGE-PILLAR";
        GtFixtures.master(ctx, leader, new Vec3(cx + 5.5, H + 5, cz + 0.5), -90f);
        LedgeGuard.resetStats();
        LedgeGuard.TRACE = Boolean.parseBoolean(System.getProperty("playerecho.gtLedgeTrace", "true"));
        boolean[] spawned = {false};
        long[] t0 = {-1};
        Map<UUID, Boolean> below = new HashMap<>();
        java.util.Set<UUID> up = new java.util.HashSet<>(), pillared = new java.util.HashSet<>();
        int[] falls = {0}, walkEdge = {0}, walkTicks = {0}, pillarTicks = {0};
        StringBuilder notes = new StringBuilder();
        String[] failed = {null};
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName(leader);
            if (m == null) {
                if (spawned[0]) throw error(ctx, tag + ": leader left");
                return;
            }
            m.setInvulnerable(true);
            Vec3 at = ctx.absoluteVec(new Vec3(cx + 5.5, H + 5, cz + 0.5));
            if (m.position().distanceToSqr(at) > 1e-6) m.snapTo(at);
            m.setOnGround(true);
            if (!spawned[0]) {
                if (ctx.getTick() < 5) return;
                GlobalRng.set(Rng.of(new Random(salted("ac_ledge_pillar_walk".hashCode()))));
                for (int k = 0; k < n; k++) spawn(ctx, new Vec3(cx - 13.5 + k / 3, H + 1, cz - 1 + k % 3 + 0.5), -90f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            var us = units(ctx);
            if (t0[0] < 0) {
                if (us.size() < n) return;
                t0[0] = ctx.getTick();
                return;
            }
            long t = ctx.getTick() - t0[0];
            for (ServerPlayer q : us) {
                double ry = ctx.relativeVec(q.position()).y;
                UUID id = q.getUUID();
                BotInput in = BotInput.of(q);
                if (in.pillarJump) {
                    pillarTicks[0]++;
                    pillared.add(id);
                    if (q.onGround() && q.getLastClientInput().forward() && !q.getLastClientInput().shift()) {
                        walkTicks[0]++;
                        if (in.ledge.legNow == LedgeGuard.Leg.EDGE_WORK && walkEdge[0]++ < 8)
                            notes.append(String.format(Locale.ROOT, " [%s t%d walk-to-column declared EDGE_WORK]", q.getName().getString(), t));
                    }
                }
                if (ry >= H + 4.5 && q.onGround()) up.add(id);
                if (ry >= H + 0.5) below.put(id, false);
                else if (ry < H + 1 - 10 && !Boolean.TRUE.equals(below.get(id))) {
                    below.put(id, true);
                    falls[0]++;
                    Vec3 r = ctx.relativeVec(q.position());
                    if (notes.length() < 3000) notes.append(String.format(Locale.ROOT, " [%s fell t%d at %.1f,%.1f]", q.getName().getString(), t, r.x - cx, r.z - cz));
                }
            }
            if (t % 200 == 0) log(tag + " t=%d: up %d/%d, pillar ticks %d (soldiers %d), walk-to-column ticks %d (EDGE_WORK %d), falls %d", t, up.size(), n,
                    pillarTicks[0], pillared.size(), walkTicks[0], walkEdge[0], falls[0]);
            if (t < ticks && up.size() < n) return;
            log(tag + " end t=%d: up %d/%d, pillar ticks %d (soldiers %d), walk-to-column ticks %d (EDGE_WORK %d), falls>=10 %d%s", t, up.size(), n,
                    pillarTicks[0], pillared.size(), walkTicks[0], walkEdge[0], falls[0], notes);
            log(tag + " ledge: %s", LedgeGuard.report());
            LedgeGuard.TRACE = false;
            String bad = walkEdge[0] != 0 ? walkEdge[0] + " walk-to-column ticks declared EDGE_WORK (bypassing the consequence check and edge sneak)"
                    : pillared.size() < 4 ? "only " + pillared.size() + " soldiers pillared: the scene did not exercise the PILLAR step"
                    : up.size() < PILLAR_UP_MIN ? "only " + up.size() + "/" + n + " got onto the platform (line " + PILLAR_UP_MIN + ")" : null;
            if (bad != null) {
                failed[0] = tag + ": " + bad + notes;
                GtFixtures.killMaster(ctx, leader);
                throw error(ctx, "%s", failed[0]);
            }
            GtFixtures.killMaster(ctx, leader);
            finish(ctx);
        });
    }

    /**
     * ac_ledge_pillar_walk 到台上的下限（AI 助手代定，design §8）：改前各种子 6–7 / 8、改后 4–8 / 8；没上去的是跟随在条上站定（[stall] follow held），
     * 不是垫高本身，所以只作"整群上不去"的粗线
     */
    static final int PILLAR_UP_MIN = 3;

    /**
     * 保命的潜行只有一条规则（ledge_guard §4，评审 11-14）：挂在悬崖列上（靠边姿态）与跳坑没过落点核对停在坑边（起跳闸 STOP）两种来源，
     * 在仪态"禁止主动潜行"（Crouch.OFF）下要么都按、要么都不按，由 LedgeGuard.SNEAK_OVER_CEREMONY 一处定。改前 STOP 的潜行被仪态清掉、挂边的不清。
     * 真兵、真仪态命令；每种设置下各驱动一 tick 输入层，看最终的原版移动包
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_ledge_sneak_ceremony", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void ac_ledge_sneak_ceremony(GameTestHelper ctx) {
        var army = LeaderArmy.nul();
        var old = army.ceremoniesCopy();
        var oldState = army.squads[Squad.POOL_SOLDIER].state;
        boolean oldOver = LedgeGuard.SNEAK_OVER_CEREMONY;
        int[] phase = {0};
        java.util.List<String> names = new java.util.ArrayList<>();
        java.util.List<BotUnit> units = new java.util.ArrayList<>();
        Runnable restore = () -> {
            LedgeGuard.SNEAK_OVER_CEREMONY = oldOver;
            army.ceremonies(old);
            army.squads[Squad.POOL_SOLDIER].state = oldState;
            WorldState.save();
        };
        // 塔：x 6..10、z 10..14、y 1..8（夹具清过的场地里，四周是平地），塔顶站人的脚高 9，四周落到地面 8 格（> maxFall）
        final int tx0 = 6, tx1 = 10, tz = 12, top = 9;
        LeaderPanelGameTests.run(ctx, "gt_ledge_sneak", (owner, tick) -> {
            try {
                ctx.assertTrue(tick < 280, "ledge sneak phase " + phase[0] + " must finish");
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    names.addAll(CeremonyOwnerRulingsGameTests.spawn(ctx, owner, 1));
                    phase[0] = 1;
                    return false;
                }
                var actors = CeremonyOwnerRulingsGameTests.actors(ctx, names, units);
                if (actors == null || tick < 60) return false;
                var p = actors.getFirst();
                var unit = units.getFirst();
                if (phase[0] == 1) {
                    for (int x = tx0; x <= tx1; x++) for (int z = tz - 2; z <= tz + 2; z++) for (int y = 1; y < top; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
                    army.squads[Squad.POOL_SOLDIER].state = new UnitOrders.State("ceasefire", new UnitOrders.Order("stand", null, null, 0), null);
                    CeremonyOwnerRulingsGameTests.ceremony(ctx, owner, "posture", Squad.token(LeaderArmy.ROOT_KEYED, Squad.POOL_SOLDIER), "crouch", "off");
                    phase[0] = 2;
                    return false;
                }
                if (unit.posture().crouch() != Ceremony.Crouch.OFF) return false;
                StringBuilder seen = new StringBuilder();
                for (boolean over : new boolean[]{true, false}) {
                    LedgeGuard.SNEAK_OVER_CEREMONY = over;
                    // 挂边：身体中心过了塔的西边 0.2 格（悬崖列上），碰撞箱还压着塔顶 0.1 格，不按键；带着朝外的余速要按潜行，站定了不按（EDGE1223）
                    var hang = drive(ctx, p, tx0 - 0.2, top, tz + 0.5, 90f, null, -0.15);
                    var still = drive(ctx, p, tx0 - 0.2, top, tz + 0.5, 90f, null, 0);
                    ctx.assertTrue(!still.shift(), "a bot at rest on an edge must not crouch");
                    // 跳坑停在坑边：中心离塔边 0.3 格、朝西（塔外），疾跑跳的计划落点在 5 格外的空中（偏 ±12° 都落到 8 格下的地面）
                    Vec3 land = ctx.absoluteVec(new Vec3(tx0 - 5.5, top, tz + 0.5));
                    var stop = drive(ctx, p, tx0 + 0.3, top, tz + 0.5, 90f, new io.github.noncontextual.playerecho.brain.core.Vec3(land.x, land.y, land.z), 0);
                    seen.append(String.format(Locale.ROOT, " over=%s: hang sneak=%s, leap-stop sneak=%s jump=%s forward=%s (%s);", over, hang.shift(), stop.shift(), stop.jump(), stop.forward(), last));
                    ctx.assertTrue(!stop.jump() && !stop.forward(), "a leap whose landing fails the check must not take off or run on:" + seen);
                    ctx.assertTrue(hang.shift() == over && stop.shift() == over,
                            "both safety sneaks must follow the one ceremony rule (SNEAK_OVER_CEREMONY=" + over + "):" + seen);
                }
                SoldierGameTests.log("AC-LEDGE-SNEAK-CEREMONY crouch=OFF%s", seen);
                restore.run();
                return true;
            } catch (RuntimeException | Error e) {
                restore.run();
                throw e;
            }
        });
    }

    /** 把兵放到 rel（脚高 y、朝 yaw、着地、水平速度 vx），驱动一 tick 输入层；leapTo != null 时这一 tick 按疾跑跳坑（声明 LEAVE path.leap 到 leapTo）。返回最终移动包 */
    private static net.minecraft.world.entity.player.Input drive(GameTestHelper ctx, ServerPlayer p, double x, double y, double z, float yaw, io.github.noncontextual.playerecho.brain.core.Vec3 leapTo, double vx) {
        var at = ctx.absoluteVec(new Vec3(x, y, z));
        p.teleportTo(ctx.getLevel(), at.x, at.y, at.z, java.util.Set.of(), yaw, 0, false);
        // 碰撞箱跟着位置走（后果检查与靠边姿态按碰撞箱取位置）
        p.snapTo(at);
        p.setDeltaMovement(new Vec3(vx, 0, 0));
        p.setOnGround(true);
        BotInput input = BotInput.of(p);
        input.release(p);
        if (leapTo != null) {
            input.forward = 1;
            input.sprint = true;
            input.jump = true;
            input.leap = true;
            input.leave(io.github.noncontextual.playerecho.brain.core.MoveGuard.Plan.path(leapTo, "path.leap"));
        }
        InputTick.beforeTick(p);
        var out = p.getLastClientInput();
        var b = p.getBoundingBox();
        last = String.format(Locale.ROOT, "leg=%s leap=%s gate ran=%s hit=%s held=%d box=%.2f,%.2f pos=%.2f,%.2f ground=%s",
                input.ledge.legNow, input.leap, input.ledge.gateRan, input.ledge.gateHit, input.ledge.holds, ctx.relativeVec(new Vec3((b.minX + b.maxX) / 2, b.minY, 0)).x,
                ctx.relativeVec(new Vec3(0, b.minY, 0)).y, ctx.relativeVec(p.position()).x, ctx.relativeVec(p.position()).y, p.onGround());
        InputTick.afterTick(p);
        return out;
    }

    /** drive 的诊断（最近一次） */
    private static String last = "";
}
