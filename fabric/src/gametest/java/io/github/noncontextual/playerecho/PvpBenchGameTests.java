package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.kits.McTiers;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.dev.BenchCalibration;
import io.github.noncontextual.playerecho.dev.BenchRecorder;
import io.github.noncontextual.playerecho.dev.BenchStats;
import io.github.noncontextual.playerecho.dev.PvpBench;
import io.github.noncontextual.playerecho.dev.TapeRecorder;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * PvP 评测台 · 兵对兵（docs/TODO.md「PvP 评测台」第①层，作者 11-05「生成 bot 和我打标准 kit pvp 然后逐步完善」）：
 * MCTiers 7 套标准 kit 各两组——两边都档 3（版本对照：新版 vs 旧版看 JSON）、档 3 对档 1（熟练度校验）；48×48 平地、屏障围栏，
 * 一对一，每组 N 局（默认 3；-Dplayerecho.benchRounds 或环境变量 PLAYERECHO_BENCH_ROUNDS），每局固定种子，一方死亡 / 超时结束。
 * 这是测量不是门槛，只断言两件：①每局都打起来、不卡（开打后或上一次打中后 STALL tick 内必有一方打中另一方，打在盾上也算）；
 * ②档 3 对档 1 时档 3 至少赢 ⌈2/3 · N⌉ 局（超时不算赢）。其余全部照记：每局一行 [bench]、每组一行汇总、写 run/bench/&lt;label&gt;.json。
 * 每组单独一个 environment = 单独一批：场上只有这两名兵（并发的组会互相看见对方的敌对队伍、也拖慢 tick）。
 * 两名兵走人物路径出兵（PvpBench.spawn）：独立、无首领、熟练度钉在本组的档、习惯照常按种子抽；各进一个敌对队伍并互相锁定。
 */
public class PvpBenchGameTests {
    static final int MAX_TICKS = 60000, STALL = 200, DEFAULT_ROUNDS = 3, DEFAULT_TIMEOUT = 3600;
    /** 每局除对打以外的开销上限（下线、复原场地、上线、上线保护） */
    static final int ROUND_OVERHEAD = 400;
    static final int JOIN_AGE = 80, JOIN_TIMEOUT = 600;
    static final String TEAM_A = "pb_a", TEAM_B = "pb_b";
    /** 场地：测试框里 [LO, HI] 见方的平地（y = 0 石头、上方 CLEAR 格清空），外圈 WALL 格高的屏障 */
    static final int LO = 16, HI = 63, WALL = 5, CLEAR = 16;
    static final Vec3 SPAWN_A = new Vec3(32.5, 1, 40.5), SPAWN_B = new Vec3(48.5, 1, 40.5);

    static int rounds() {
        return BenchStats.intSetting("playerecho.benchRounds", "PLAYERECHO_BENCH_ROUNDS", DEFAULT_ROUNDS);
    }

    /** 每局开一份决策磁带（-Dplayerecho.benchTape=1 / PLAYERECHO_BENCH_TAPE=1），默认关 */
    static boolean tapeAll() {
        return BenchStats.intSetting("playerecho.benchTape", "PLAYERECHO_BENCH_TAPE", 0) != 0;
    }

    /** 每局上限 tick（-Dplayerecho.benchTimeout / PLAYERECHO_BENCH_TIMEOUT），默认 3 分钟 */
    static int timeout() {
        return BenchStats.intSetting("playerecho.benchTimeout", "PLAYERECHO_BENCH_TIMEOUT", DEFAULT_TIMEOUT);
    }

    @GameTest(environment = "fakesoldiers-gametest:pvp_bench_mace_t3v3", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS)
    public void ac_bench_mace_t3v3(GameTestHelper ctx) {bench(ctx, "mace", 3, 3, 9101);}

    @GameTest(environment = "fakesoldiers-gametest:pvp_bench_mace_t3v1", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS)
    public void ac_bench_mace_t3v1(GameTestHelper ctx) {bench(ctx, "mace", 3, 1, 9151);}

    @GameTest(environment = "fakesoldiers-gametest:pvp_bench_smp_t3v3", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS)
    public void ac_bench_smp_t3v3(GameTestHelper ctx) {bench(ctx, "smp", 3, 3, 9201);}

    @GameTest(environment = "fakesoldiers-gametest:pvp_bench_smp_t3v1", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS)
    public void ac_bench_smp_t3v1(GameTestHelper ctx) {bench(ctx, "smp", 3, 1, 9251);}

    @GameTest(environment = "fakesoldiers-gametest:pvp_bench_nethop_t3v3", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS)
    public void ac_bench_nethop_t3v3(GameTestHelper ctx) {bench(ctx, "nethop", 3, 3, 9301);}

    @GameTest(environment = "fakesoldiers-gametest:pvp_bench_nethop_t3v1", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS)
    public void ac_bench_nethop_t3v1(GameTestHelper ctx) {bench(ctx, "nethop", 3, 1, 9351);}

    @GameTest(environment = "fakesoldiers-gametest:pvp_bench_pot_t3v3", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS)
    public void ac_bench_pot_t3v3(GameTestHelper ctx) {bench(ctx, "pot", 3, 3, 9401);}

    @GameTest(environment = "fakesoldiers-gametest:pvp_bench_pot_t3v1", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS)
    public void ac_bench_pot_t3v1(GameTestHelper ctx) {bench(ctx, "pot", 3, 1, 9451);}

    @GameTest(environment = "fakesoldiers-gametest:pvp_bench_sword_t3v3", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS)
    public void ac_bench_sword_t3v3(GameTestHelper ctx) {bench(ctx, "sword", 3, 3, 9501);}

    @GameTest(environment = "fakesoldiers-gametest:pvp_bench_sword_t3v1", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS)
    public void ac_bench_sword_t3v1(GameTestHelper ctx) {bench(ctx, "sword", 3, 1, 9551);}

    /**
     * 拟真校准（design/sword_realism.md §5）：档 2 对档 3 参照兵，量各档对档 3 的胜率是否单调（档 3 &gt; 档 2 &gt; 档 1）与档 2 的剑斗画像
     * （开 -Dplayerecho.benchTape=1 每局一份磁带，tools/replay/tape_profile.py）。测量用：档 2 未必赢不过档 3，不是必过
     */
    @GameTest(environment = "fakesoldiers-gametest:pvp_bench_sword_t3v2", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void ac_bench_sword_t3v2(GameTestHelper ctx) {bench(ctx, "sword", 3, 2, 9571);}

    /**
     * 近战决策磁带验收（docs/design/melee_trace.md §5）：ac_bench_sword_t3v1 的第 1 局（同种子、同名字）打两遍，第一遍开磁带、第二遍关，
     * 两遍都开 InputSession.debug（磁带要它），只差磁带。断言：①开磁带那遍每名兵的 M 行数 = 它对打阶段存活的 tick 数（±2）；
     * ②两遍的胜负与结束方式一致（命中数只记日志不断言：同种子关 / 关磁带两遍的命中数也不同，11-11 对照 31/7 对 29/9、827 对 875 tick，
     * 评测台一局本身不可复现）；③每遍新旧伤害口径（BenchRecorder 结算路径 / 只按 AFTER_DAMAGE）的命中与挨打相等。
     * 磁带写 &lt;bench 目录&gt;/trace_sword_t3v1.csv，离线用 tools/replay/melee_trace.py 分桶
     */
    // BF1129 #4
    @GameTest(environment = "fakesoldiers-gametest:pvp_bench_sword_t3v1_trace", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS)
    public void ac_bench_sword_t3v1_trace(GameTestHelper ctx) {bench(ctx, "sword", 3, 1, 9551, true);}

    @GameTest(environment = "fakesoldiers-gametest:pvp_bench_axe_t3v3", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS)
    public void ac_bench_axe_t3v3(GameTestHelper ctx) {bench(ctx, "axe", 3, 3, 9601);}

    @GameTest(environment = "fakesoldiers-gametest:pvp_bench_axe_t3v1", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS)
    public void ac_bench_axe_t3v1(GameTestHelper ctx) {bench(ctx, "axe", 3, 1, 9651);}

    @GameTest(environment = "fakesoldiers-gametest:pvp_bench_uhc_t3v3", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS)
    public void ac_bench_uhc_t3v3(GameTestHelper ctx) {bench(ctx, "uhc", 3, 3, 9701);}

    @GameTest(environment = "fakesoldiers-gametest:pvp_bench_uhc_t3v1", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS)
    public void ac_bench_uhc_t3v1(GameTestHelper ctx) {bench(ctx, "uhc", 3, 1, 9751);}

    /** 一组：A = tierA、B = tierB；seed 定每局的种子（第 r 局 = salted(seed · 31 + r)） */
    private static void bench(GameTestHelper ctx, String kit, int tierA, int tierB, long seed) {
        bench(ctx, kit, tierA, tierB, seed, false);
    }

    /** trace：打两遍第 1 局，第一遍开磁带（见 ac_bench_sword_t3v1_trace） */
    private static void bench(GameTestHelper ctx, String kit, int tierA, int tierB, long seed, boolean trace) {
        SoldierGameTests.reset(ctx, seed);
        MinecraftServer server = ctx.getLevel().getServer();
        int rounds = trace ? 2 : rounds(), timeout = timeout();
        boolean oldDebug = InputSession.debug;
        if (trace) InputSession.debug = true;
        Path tape = BenchStats.dir().resolve("trace_" + kit + "_t" + tierA + "v" + tierB + ".csv");
        // 开磁带那遍：两名兵的实体 id、对打阶段存活的 tick 数
        int[] ids = new int[2], alive = new int[2];
        ctx.assertTrue(rounds >= 1 && timeout > STALL && (long) rounds * (timeout + ROUND_OVERHEAD) < MAX_TICKS,
                String.format(Locale.ROOT, "bench budget: rounds %d x (timeout %d + %d) must fit maxTicks %d", rounds, timeout, ROUND_OVERHEAD, MAX_TICKS));
        String kitId = McTiers.kitId(kit), variant = "t" + tierA + "v" + tierB;
        ctx.assertTrue(kitId != null, "unknown bench kit " + kit);
        arena(ctx, true);
        PvpBench.team(server, TEAM_A, ChatFormatting.RED);
        PvpBench.team(server, TEAM_B, ChatFormatting.BLUE);
        GtFixtures.enemyTeam(TEAM_A, true);
        GtFixtures.enemyTeam(TEAM_B, true);
        boolean mace = McTiers.mace(kitId);
        BenchCalibration calA = mace ? new BenchCalibration() : null, calB = mace ? new BenchCalibration() : null;
        List<BenchStats.Round> done = new ArrayList<>();
        String[] names = new String[2], profile = new String[1];
        ServerPlayer[] bots = new ServerPlayer[2];
        BenchRecorder[] rec = {null};
        // 阶段（0 出兵 / 1 等上线 / 2 对打）、进入本阶段的 tick、本局已配置、本局种子
        long[] st = {0, ctx.getTick(), 0, 0};
        ctx.failIfEver(() -> {
            long now = ctx.getTick();
            int r = done.size();
            if (r >= rounds) return;
            if (st[0] == 0) {
                // 上一局的兵下线后：复原场地、清掉地上的东西，按本局种子出兵
                if (now - st[1] < 10) return;
                boolean lingering = false;
                for (String n : names) {
                    if (n == null || server.getPlayerList().getPlayerByName(n) == null) continue;
                    lingering = true;
                    // 遣散后还在（死后没下线、遣散被装备托管挡住）：100 tick 后直接 Carpet kill
                    if (now - st[1] == 100) GtBots.kill(server, n);
                }
                if (lingering) {
                    ctx.assertTrue(now - st[1] < JOIN_TIMEOUT, "bench bots of the last round still online: " + names[0] + " / " + names[1]);
                    return;
                }
                if (r > 0) arena(ctx, false);
                clearLoose(ctx);
                int k = trace ? 0 : r;
                st[3] = SoldierGameTests.salted(seed * 31 + k);
                BotUnit.testSeed = st[3];
                GlobalRng.set(Rng.of(new java.util.Random(st[3])));
                names[0] = botName(kitId, k + 1, tierA, tierB, 'A');
                names[1] = botName(kitId, k + 1, tierA, tierB, 'B');
                bots[0] = bots[1] = null;
                var src = server.createCommandSourceStack().withSuppressedOutput();
                ctx.assertTrue(PvpBench.spawn(src, ctx.getLevel(), ctx.absoluteVec(SPAWN_A), -90f, names[0], kitId, tierA), "bench spawn refused: " + names[0]);
                ctx.assertTrue(PvpBench.spawn(src, ctx.getLevel(), ctx.absoluteVec(SPAWN_B), 90f, names[1], kitId, tierB), "bench spawn refused: " + names[1]);
                st[0] = 1;
                st[1] = now;
                st[2] = 0;
                return;
            }
            if (st[0] == 1) {
                ctx.assertTrue(now - st[1] < JOIN_TIMEOUT, "bench bots did not join within " + JOIN_TIMEOUT + " ticks: " + names[0] + " / " + names[1]);
                for (int i = 0; i < 2; i++) if (bots[i] == null) bots[i] = PvpBench.online(server, names[i]);
                if (bots[0] == null || bots[1] == null) return;
                if (st[2] == 0) {
                    profile[0] = io.github.noncontextual.playerecho.army.NullArmy.unitOf(bots[0]).spec.profile();
                    PvpBench.configure(bots[0], TEAM_A, bots[1].getUUID());
                    PvpBench.configure(bots[1], TEAM_B, bots[0].getUUID());
                    st[2] = 1;
                }
                // 原版上线保护过了、两名同一 tick 放开
                if (bots[0].tickCount < JOIN_AGE || bots[1].tickCount < JOIN_AGE) return;
                PvpBench.release(bots[0]);
                PvpBench.release(bots[1]);
                rec[0] = new BenchRecorder(server, bots[0], new BenchStats.Side("A", names[0], tierA, true), calA,
                        bots[1], new BenchStats.Side("B", names[1], tierB, true), calB);
                if (trace && r == 0) {
                    try {
                        java.nio.file.Files.createDirectories(tape.getParent());
                        TapeRecorder.start(tape);
                    } catch (java.io.IOException e) {
                        throw new IllegalStateException("tape " + tape, e);
                    }
                    for (int i = 0; i < 2; i++) ids[i] = bots[i].getId();
                } else if (!trace && tapeAll()) {
                    // 测量用（pvp_092b E3）：每局一份磁带，不要求 debug
                    try {
                        TapeRecorder.startAuto(BenchStats.dir().resolve("tape_" + McTiers.shortName(kitId) + "_" + variant + "_r" + (r + 1) + ".csv"));
                    } catch (java.io.IOException e) {
                        throw new IllegalStateException("bench tape", e);
                    }
                }
                st[0] = 2;
                st[1] = now;
            }
            if (trace && r == 0)
                for (int i = 0; i < 2; i++) if (bots[i].isAlive() && !bots[i].isRemoved()) alive[i]++;
            if (st[1] == now) return;
            String end = rec[0].end(timeout, STALL);
            if (end == null) return;
            if (trace && r == 0) TapeRecorder.stop();
            else if (!trace) TapeRecorder.stopAuto();
            BenchStats.Round round = rec[0].finish(end);
            round.kit = kitId;
            round.variant = variant;
            round.round = r + 1;
            round.rounds = rounds;
            round.seed = st[3];
            SoldierGameTests.log("%s", BenchStats.line(round));
            done.add(round);
            for (String n : names) PvpBench.dismiss(server, n);
            st[0] = 0;
            st[1] = now;
            if (done.size() < rounds) return;
            if (trace) {
                InputSession.debug = oldDebug;
                traced(ctx, tape, ids, alive, done);
            }
            report(ctx, kitId, variant + (trace ? "_trace" : ""), tierA, tierB, seed, timeout, done, calA, calB, profile[0]);
        });
    }

    /** ac_bench_sword_t3v1_trace 的三条断言（M 行数、开 / 关磁带一致、新旧伤害口径一致） */
    private static void traced(GameTestHelper ctx, Path tape, int[] ids, int[] alive, List<BenchStats.Round> done) {
        int[] rows = new int[2];
        try {
            for (String line : java.nio.file.Files.readAllLines(tape)) {
                if (!line.startsWith("M,")) continue;
                String[] f = line.split(",", -1);
                ctx.assertTrue(f.length == io.github.noncontextual.playerecho.brain.core.MeleeTrace.COLUMNS, "M row has " + f.length + " columns: " + line);
                int id = Integer.parseInt(f[2]);
                for (int i = 0; i < 2; i++) if (id == ids[i]) rows[i]++;
            }
        } catch (java.io.IOException e) {
            throw new IllegalStateException("tape " + tape, e);
        }
        SoldierGameTests.log("[trace] %s M rows A=%d B=%d, alive ticks A=%d B=%d", tape, rows[0], rows[1], alive[0], alive[1]);
        for (int i = 0; i < 2; i++)
            ctx.assertTrue(Math.abs(rows[i] - alive[i]) <= 2, String.format(Locale.ROOT, "trace: bot %c has %d M rows for %d alive ticks", (char) ('A' + i), rows[i], alive[i]));
        BenchStats.Round on = done.get(0), off = done.get(1);
        SoldierGameTests.log("[trace] tape on: winner %s end %s landed %d/%d ticks %d | tape off: winner %s end %s landed %d/%d ticks %d", on.winner, on.end,
                on.a.landed, on.b.landed, on.ticks, off.winner, off.end, off.a.landed, off.b.landed, off.ticks);
        ctx.assertTrue(java.util.Objects.equals(on.winner, off.winner) && on.end.equals(off.end),
                "trace: tape on / off rounds disagree: " + on.winner + " " + on.end + " / " + off.winner + " " + off.end);
        for (BenchStats.Round r : done)
            for (BenchStats.Side s : new BenchStats.Side[]{r.a, r.b}) {
                SoldierGameTests.log("[trace] r%d %s landed %d legacy %d taken %.3f legacy %.3f settled %d", r.round, s.role, s.landed, s.legacyLanded, s.taken, s.legacyTaken, s.settled);
                ctx.assertTrue(s.landed == s.legacyLanded && Math.abs(s.taken - s.legacyTaken) < 1e-6,
                        String.format(Locale.ROOT, "trace: r%d %s new vs AFTER_DAMAGE accounting differ: landed %d / %d, taken %.3f / %.3f",
                                r.round, s.role, s.landed, s.legacyLanded, s.taken, s.legacyTaken));
            }
    }

    /** 一组打完：汇总、写文件、断言、收尾 */
    private static void report(GameTestHelper ctx, String kitId, String variant, int tierA, int tierB, long seed, int timeout,
                               List<BenchStats.Round> done, BenchCalibration calA, BenchCalibration calB, String profile) {
        SoldierGameTests.log("%s", BenchStats.aggregate(kitId, variant, done));
        JsonObject meta = new JsonObject();
        meta.addProperty("kind", "botVsBot");
        meta.addProperty("kit", kitId);
        meta.addProperty("variant", variant);
        meta.addProperty("tierA", tierA);
        meta.addProperty("tierB", tierB);
        meta.addProperty("seed", seed);
        meta.addProperty("timeoutTicks", timeout);
        meta.addProperty("stallTicks", STALL);
        meta.addProperty("profileA", profile);
        JsonObject extra = null;
        if (calA != null) {
            extra = new JsonObject();
            JsonObject cal = new JsonObject();
            cal.add("A", calA.toJson());
            cal.add("B", calB.toJson());
            extra.add("calibration", cal);
            SoldierGameTests.log("%s", calA.summary("A t" + tierA));
            SoldierGameTests.log("%s", calB.summary("B t" + tierB));
            for (String line : calA.compare()) SoldierGameTests.log("%s", line);
        }
        Path f = BenchStats.write(BenchStats.labelPrefix() + "_" + McTiers.shortName(kitId) + "_" + variant, meta, done, extra);
        SoldierGameTests.log("[bench] %s %s wrote %s", McTiers.shortName(kitId), variant, f);
        GtFixtures.enemyTeam(TEAM_A, false);
        GtFixtures.enemyTeam(TEAM_B, false);
        List<String> stuck = new ArrayList<>();
        for (BenchStats.Round r : done)
            if ("stall".equals(r.end) || "left".equals(r.end)) stuck.add("r" + r.round + " " + r.end + " at " + r.ticks + " (last hits gap " + r.maxGap + ")");
        ctx.assertTrue(stuck.isEmpty(), "bench " + McTiers.shortName(kitId) + " " + variant + ": rounds did not finish by death / timeout: " + stuck);
        if (tierA != tierB && !variant.endsWith("_trace")) {
            int wins = BenchStats.wins(done, "A"), need = SoldierGameTests.lineNeed(2.0 / 3, done.size());
            ctx.assertTrue(wins >= need, String.format(Locale.ROOT, "bench %s %s: tier %d won %d / %d rounds, need %d",
                    McTiers.shortName(kitId), variant, tierA, wins, done.size(), need));
        }
        SoldierGameTests.finish(ctx);
    }

    /** Pb + kit 代号 + 第几局 + t + 两边档位 + A / B，例 PbSw2t31A（≤ 16 字符） */
    static String botName(String kitId, int round, int tierA, int tierB, char side) {
        return "Pb" + EquipmentFixtures.code(kitId) + round + "t" + tierA + tierB + side;
    }

    /** full：整个测试框铺地面；否则只复原场内（地面、清空上方）和围栏 */
    static void arena(GameTestHelper ctx, boolean full) {
        AABB b = ctx.getRelativeBounds();
        int sx = (int) Math.round(b.getXsize()), sz = (int) Math.round(b.getZsize());
        int x0 = (int) Math.floor(b.minX), z0 = (int) Math.floor(b.minZ);
        for (int x = x0; x < x0 + sx; x++) {
            for (int z = z0; z < z0 + sz; z++) {
                boolean inside = x >= LO && x <= HI && z >= LO && z <= HI;
                boolean wall = !inside && x >= LO - 1 && x <= HI + 1 && z >= LO - 1 && z <= HI + 1;
                if (!full && !inside && !wall) continue;
                ctx.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                if (inside) for (int y = 1; y < CLEAR; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.AIR);
                else if (wall) for (int y = 1; y <= WALL; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.BARRIER);
            }
        }
    }

    /** 地上的物品、经验球、飞行中的珍珠 / 药水 / 箭 / 风弹、药水云：上一局死掉的兵整包掉落，不能留给下一局捡 */
    static void clearLoose(GameTestHelper ctx) {
        for (Entity e : ctx.getLevel().getEntities((Entity) null, ctx.getBounds().inflate(16), x -> !(x instanceof Player))) e.discard();
    }
}
