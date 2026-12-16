package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.kits.McTiers;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.dev.PvpBench;
import io.github.noncontextual.playerecho.brain.Digest;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.mt.Mt;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.ChatFormatting;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 确定性（docs/design/determinism.md §6，AC-DETERMINISM-1）：同一个种子的剑斗在同一个 JVM 里打两遍，两遍每名兵每次决策的摘要
 * （Digest 的 D 行：需要、情境、赢家、授予、抽数次数 | 目标、命令、输入帧、动作、位置原始位、寻路剩余）必须逐行相同。
 * 两遍之间对象的身份哈希、实体 id、服务器 tick 都不同，所以这条测试同时守「决策不读身份哈希顺序 / 实体 id」。
 * 不用两块场地同时打：兵的种子由名字（UUID）定，两块场地的兵名字不同就不是同一局。为了同一局：
 * 两遍用同一对名字、同一块场地；出兵 tick 对齐到第一遍出兵 tick 的 PERIOD 倍数之后（按绝对 tick 取模的周期——选目标 4 / 20、
 * 掉落物 10、岩浆 4、视线缓存 40、错相 SPAN 60——都整除 600）；每遍重置错相计数、全局随机源、兵种子、原版随机源计数器（DeterministicSeeds）。
 * 上线到放开固定 RELEASE_AT tick（不按上线时刻算），上线早晚不同会在摘要里显出来。
 */
public class DeterminismGameTests {
    static final int PERIOD = 600, RELEASE_AT = 160, JOIN_BY = RELEASE_AT - PvpBenchGameTests.JOIN_AGE, FIGHT = 400;
    static final int MAX_TICKS = 3000;
    static final long SEED = 9551;
    static final String TEAM_A = "det_a", TEAM_B = "det_b";

    @GameTest(environment = "fakesoldiers-gametest:determinism_sword", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS)
    public void determinism_sword_duel_twice(GameTestHelper ctx) {
        duel(ctx, "sword", 3, 1, Mt.threads, Mt.threads);
    }

    @GameTest(environment = "fakesoldiers-gametest:determinism_threads", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS)
    public void determinism_sword_across_worker_counts(GameTestHelper ctx) {
        ctx.assertTrue(Mt.frame, "determinism across worker counts requires brainFrame");
        duel(ctx, "sword", 3, 1, 0, 1, Mt.effective(8));
    }

    private static void duel(GameTestHelper ctx, String kit, int tierA, int tierB, int... threads) {
        SoldierGameTests.reset(ctx, SEED);
        DeterministicSeeds.stop();
        MinecraftServer server = ctx.getLevel().getServer();
        String kitId = McTiers.kitId(kit);
        ctx.assertTrue(kitId != null, "unknown kit " + kit);
        PvpBenchGameTests.arena(ctx, true);
        PvpBench.team(server, TEAM_A, ChatFormatting.RED);
        PvpBench.team(server, TEAM_B, ChatFormatting.BLUE);
        GtFixtures.enemyTeam(TEAM_A, true);
        GtFixtures.enemyTeam(TEAM_B, true);
        long seed = SoldierGameTests.salted(SEED);
        String[] names = {"DetSw" + tierA + tierB + "A", "DetSw" + tierA + tierB + "B"};
        ServerPlayer[] bots = new ServerPlayer[2];
        List<Map<String, List<String>>> caps = new ArrayList<>();
        List<String> joins = new ArrayList<>();
        // 阶段（0 等对齐出兵 / 1 等上线与放开 / 2 对打 / 3 等下线）、本阶段起点、第一遍出兵 tick、本遍已配置、两名的上线 tick
        long[] st = {0, ctx.getTick(), -1, 0, -1, -1};
        ctx.failIfEver(() -> {
            try {
                step(ctx, server, kitId, tierA, tierB, seed, names, bots, caps, joins, st, threads);
            } catch (RuntimeException | AssertionError e) {
                if (Digest.on) Digest.stopCapture();
                DeterministicSeeds.stop();
                throw e;
            }
        });
    }

    private static void step(GameTestHelper ctx, MinecraftServer server, String kitId, int tierA, int tierB, long seed, String[] names,
                             ServerPlayer[] bots, List<Map<String, List<String>>> caps, List<String> joins, long[] st, int[] threads) {
        long now = ctx.getTick();
        if (st[0] == 4) return;
        if (st[0] == 0) {
            for (String n : names) if (server.getPlayerList().getPlayerByName(n) != null) return;
            if (st[2] >= 0 && (now - st[2]) % PERIOD != 0) return;
            if (st[2] < 0) st[2] = now;
            else PvpBenchGameTests.arena(ctx, false);
            PvpBenchGameTests.clearLoose(ctx);
            SoldierGameTests.forgetPlayerData(server);
            io.github.noncontextual.playerecho.brain.core.Stagger.reset();
            io.github.noncontextual.playerecho.brain.control.nav.NavBudget.reset();
            BotUnit.testSeed = seed;
            GlobalRng.set(Rng.of(new java.util.Random(seed)));
            DeterministicSeeds.start(seed);
            if (threads.length > 2) Mt.configure(Integer.toString(threads[caps.size()]), "false");
            Digest.capture();
            bots[0] = bots[1] = null;
            st[4] = st[5] = -1;
            var src = server.createCommandSourceStack().withSuppressedOutput();
            ctx.assertTrue(PvpBench.spawn(src, ctx.getLevel(), ctx.absoluteVec(PvpBenchGameTests.SPAWN_A), -90f, names[0], kitId, tierA), "spawn refused " + names[0]);
            ctx.assertTrue(PvpBench.spawn(src, ctx.getLevel(), ctx.absoluteVec(PvpBenchGameTests.SPAWN_B), 90f, names[1], kitId, tierB), "spawn refused " + names[1]);
            st[0] = 1;
            st[1] = now;
            st[3] = 0;
            return;
        }
        if (st[0] == 1) {
            long since = now - st[1];
            for (int i = 0; i < 2; i++)
                if (bots[i] == null && (bots[i] = PvpBench.online(server, names[i])) != null) st[4 + i] = since;
            if (bots[0] != null && bots[1] != null && st[3] == 0) {
                PvpBench.configure(bots[0], TEAM_A, bots[1].getUUID());
                PvpBench.configure(bots[1], TEAM_B, bots[0].getUUID());
                st[3] = 1;
            }
            if (since < RELEASE_AT) return;
            ctx.assertTrue(st[3] == 1 && st[4] <= JOIN_BY && st[5] <= JOIN_BY, String.format(Locale.ROOT,
                    "determinism round %d: bots online at +%d / +%d ticks after spawn, need <= %d", caps.size() + 1, st[4], st[5], JOIN_BY));
            joins.add("r" + (caps.size() + 1) + " workers=" + Mt.threads + " online +" + st[4] + "/+" + st[5]);
            PvpBench.release(bots[0]);
            PvpBench.release(bots[1]);
            st[0] = 2;
            st[1] = now;
            return;
        }
        if (st[0] == 2) {
            boolean dead = !bots[0].isAlive() || !bots[1].isAlive();
            if (now - st[1] < FIGHT && !dead) return;
            caps.add(Digest.stopCapture());
            DeterministicSeeds.stop();
            for (String n : names) PvpBench.dismiss(server, n);
            st[0] = 3;
            st[1] = now;
            return;
        }
        // 3：等两名下线（遣散后还在的 100 tick 后 Carpet kill），下一遍再按 PERIOD 对齐出兵
        boolean lingering = false;
        for (String n : names) {
            if (server.getPlayerList().getPlayerByName(n) == null) continue;
            lingering = true;
            if (now - st[1] == 100) GtBots.kill(server, n);
        }
        ctx.assertTrue(!lingering || now - st[1] < PvpBenchGameTests.JOIN_TIMEOUT, "determinism bots still online after dismiss");
        if (lingering) return;
        st[0] = caps.size() < threads.length ? 0 : 4;
        if (st[0] == 0) return;
        GtFixtures.enemyTeam(TEAM_A, false);
        GtFixtures.enemyTeam(TEAM_B, false);
        int referenceLines = lines(caps.getFirst());
        ctx.assertTrue(referenceLines > FIGHT, "determinism: too few digest lines " + referenceLines);
        for (int i = 1; i < caps.size(); i++) {
            String diff = firstDifference(caps.getFirst(), caps.get(i));
            SoldierGameTests.log("AC-DETERMINISM-1 %s %s: %s; units %s; lines %d / %d", kitId, joins.getFirst() + ", " + joins.get(i),
                    diff == null ? "identical" : "DIFFER", caps.getFirst().keySet(), referenceLines, lines(caps.get(i)));
            ctx.assertTrue(diff == null, "determinism: " + joins.getFirst() + " vs " + joins.get(i) + ": " + diff);
        }
        SoldierGameTests.finish(ctx);
    }

    static int lines(Map<String, List<String>> cap) {
        int n = 0;
        for (List<String> l : cap.values()) n += l.size();
        return n;
    }

    /** 两遍摘要的第一处不同（按兵名、行序）；相同为 null */
    static String firstDifference(Map<String, List<String>> a, Map<String, List<String>> b) {
        if (!a.keySet().equals(b.keySet())) return "units " + a.keySet() + " vs " + b.keySet();
        String best = null;
        long bestRel = Long.MAX_VALUE;
        for (String unit : a.keySet()) {
            List<String> x = a.get(unit), y = b.get(unit);
            for (int i = 0; i < Math.max(x.size(), y.size()); i++) {
                String p = i < x.size() ? x.get(i) : "<end>", q = i < y.size() ? y.get(i) : "<end>";
                if (Objects.equals(p, q)) continue;
                long rel = rel(i < x.size() ? p : q);
                if (rel < bestRel) {
                    bestRel = rel;
                    best = unit + " line " + i + ": [" + cut(p) + "] vs [" + cut(q) + "]";
                }
                break;
            }
        }
        return best;
    }

    private static long rel(String line) {
        String[] t = line.split(" ", 3);
        try {
            return t.length > 1 ? Long.parseLong(t[1]) : Long.MAX_VALUE;
        } catch (NumberFormatException e) {
            return Long.MAX_VALUE;
        }
    }

    private static String cut(String s) {
        return s.length() > 300 ? s.substring(0, 300) + "…" : s;
    }
}
