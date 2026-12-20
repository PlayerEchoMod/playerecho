package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.GtBot;
import io.github.noncontextual.playerecho.army.NullIds;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.dev.BenchRecorder;
import io.github.noncontextual.playerecho.dev.BenchStats;
import io.github.noncontextual.playerecho.dev.PvpBench;
import io.github.noncontextual.playerecho.dev.TapeRecorder;
import io.github.noncontextual.playerecho.unit.BotUnit;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.ChatFormatting;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * 两名锤兵对打的测量（docs/design/mace_mirror.md，AC-MACE-MIRROR-1）：评测台的锤 kit（tier:mace，MCTiers 标准锤装、带盾）、
 * 竖高围栏的平地（NullMirrorGameTests.arena，珍珠不出场），两名走人物路径出兵（PvpBench：独立、无首领、各进一个敌对队伍、互相锁定）。
 * 档位：tN 组把两名的熟练度都钉成 N（同评测台）；draw 组不钉（按 Bot 的熟练度抽签）。
 * 每局一个 environment，ROUND tick 或有人死亡结束，开磁带写 &lt;bench 目录&gt;/mace_mirror_&lt;组&gt;_r&lt;局&gt;.csv，
 * 离线用 tools/replay/mace_mirror.py 算僵持占局时（--near 8 = AC-MIRROR-1 口径；不加 = 任何距离）。
 * 不是门槛（required = false）：只断言夹具跑起来了（两名都上线、每名的 M 行数 = 它对打阶段存活的 tick 数 ±2）。
 */
public class MaceMirrorGameTests {
    static final int ROUND = 1200, MAX_TICKS = 3000, JOIN_AGE = 80, JOIN_TIMEOUT = 600;
    static final String TEAM_A = "mm_a", TEAM_B = "mm_b", KIT = "mctiers:mace.standard";
    static final Vec3 SPAWN_A = new Vec3(32.5, 1, 40.5), SPAWN_B = new Vec3(48.5, 1, 40.5);

    @GameTest(environment = "fakesoldiers-gametest:mace_mirror_t3_r1", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void mace_mirror_t3_r1(GameTestHelper ctx) {round(ctx, "t3", 3, 9961, 1);}

    @GameTest(environment = "fakesoldiers-gametest:mace_mirror_t3_r2", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void mace_mirror_t3_r2(GameTestHelper ctx) {round(ctx, "t3", 3, 9961, 2);}

    @GameTest(environment = "fakesoldiers-gametest:mace_mirror_t3_r3", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void mace_mirror_t3_r3(GameTestHelper ctx) {round(ctx, "t3", 3, 9961, 3);}

    @GameTest(environment = "fakesoldiers-gametest:mace_mirror_t2_r1", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void mace_mirror_t2_r1(GameTestHelper ctx) {round(ctx, "t2", 2, 9971, 1);}

    @GameTest(environment = "fakesoldiers-gametest:mace_mirror_t2_r2", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void mace_mirror_t2_r2(GameTestHelper ctx) {round(ctx, "t2", 2, 9971, 2);}

    @GameTest(environment = "fakesoldiers-gametest:mace_mirror_t2_r3", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void mace_mirror_t2_r3(GameTestHelper ctx) {round(ctx, "t2", 2, 9971, 3);}

    @GameTest(environment = "fakesoldiers-gametest:mace_mirror_t1_r1", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void mace_mirror_t1_r1(GameTestHelper ctx) {round(ctx, "t1", 1, 9981, 1);}

    @GameTest(environment = "fakesoldiers-gametest:mace_mirror_t1_r2", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void mace_mirror_t1_r2(GameTestHelper ctx) {round(ctx, "t1", 1, 9981, 2);}

    @GameTest(environment = "fakesoldiers-gametest:mace_mirror_t1_r3", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void mace_mirror_t1_r3(GameTestHelper ctx) {round(ctx, "t1", 1, 9981, 3);}

    @GameTest(environment = "fakesoldiers-gametest:mace_mirror_draw_r1", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void mace_mirror_draw_r1(GameTestHelper ctx) {round(ctx, "draw", 0, 9991, 1);}

    @GameTest(environment = "fakesoldiers-gametest:mace_mirror_draw_r2", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void mace_mirror_draw_r2(GameTestHelper ctx) {round(ctx, "draw", 0, 9991, 2);}

    @GameTest(environment = "fakesoldiers-gametest:mace_mirror_draw_r3", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void mace_mirror_draw_r3(GameTestHelper ctx) {round(ctx, "draw", 0, 9991, 3);}

    /** 一局：tier = 0 不钉档（默认抽签）；种子 = base · 31 + 第几局（reset 再加盐） */
    private static void round(GameTestHelper ctx, String group, int tier, long base, int r) {
        SoldierGameTests.reset(ctx, base * 31 + r);
        MinecraftServer server = ctx.getLevel().getServer();
        NullMirrorGameTests.arena(ctx);
        PvpBenchGameTests.clearLoose(ctx);
        PvpBench.team(server, TEAM_A, ChatFormatting.RED);
        PvpBench.team(server, TEAM_B, ChatFormatting.BLUE);
        GtFixtures.enemyTeam(TEAM_A, true);
        GtFixtures.enemyTeam(TEAM_B, true);
        String label = "mace_mirror_" + group + "_r" + r;
        Path tape = BenchStats.dir().resolve(label + ".csv");
        String[] names = {"Mm" + group + r + "A", "Mm" + group + r + "B"};
        String style = SwitchRegistry.property("playerecho.benchProfile");
        long seed = SoldierGameTests.salted(base * 31 + r);
        BotUnit.testSeed = seed;
        io.github.noncontextual.playerecho.brain.core.GlobalRng.set(io.github.noncontextual.playerecho.brain.core.Rng.of(new java.util.Random(seed)));
        Vec3[] at = {SPAWN_A, SPAWN_B};
        float[] yaw = {-90f, 90f};
        for (int i = 0; i < 2; i++) {
            var bot = GtBot.select(null, Players.DEFAULT_BOT, names[i], KIT, style == null || style.isBlank() ? null : style, null, tier);
            ctx.assertTrue(bot.solo(ctx.getLevel(), ctx.absoluteVec(at[i]), yaw[i], true, NullIds::fresh),
                    "mace mirror spawn refused: " + names[i]);
        }
        ServerPlayer[] bots = new ServerPlayer[2];
        int[] ids = new int[2], alive = new int[2];
        BenchRecorder[] rec = {null};
        // 阶段（1 等上线 / 2 对打 / 3 收完）、进入本阶段的 tick、已配置
        long[] st = {1, ctx.getTick(), 0};
        ctx.failIfEver(() -> {
            long now = ctx.getTick();
            if (st[0] == 3) return;
            if (st[0] == 1) {
                ctx.assertTrue(now - st[1] < JOIN_TIMEOUT, "mace mirror bots did not join within " + JOIN_TIMEOUT + " ticks: " + names[0] + " / " + names[1]);
                for (int i = 0; i < 2; i++) if (bots[i] == null) bots[i] = PvpBench.online(server, names[i]);
                if (bots[0] == null || bots[1] == null) return;
                if (st[2] == 0) {
                    PvpBench.configure(bots[0], TEAM_A, bots[1].getUUID());
                    PvpBench.configure(bots[1], TEAM_B, bots[0].getUUID());
                    st[2] = 1;
                }
                if (bots[0].tickCount < JOIN_AGE || bots[1].tickCount < JOIN_AGE) return;
                for (ServerPlayer p : bots) PvpBench.release(p);
                rec[0] = new BenchRecorder(server, bots[0], new BenchStats.Side("A", names[0], tier, true), null,
                        bots[1], new BenchStats.Side("B", names[1], tier, true), null);
                try {
                    ctx.assertTrue(TapeRecorder.startAuto(tape), "another tape is recording; mace mirror tape not started");
                } catch (IOException e) {
                    throw new IllegalStateException("mace mirror tape " + tape, e);
                }
                for (int i = 0; i < 2; i++) ids[i] = bots[i].getId();
                st[0] = 2;
                st[1] = now;
            }
            for (int i = 0; i < 2; i++) if (bots[i].isAlive() && !bots[i].isRemoved()) alive[i]++;
            if (now == st[1]) return;
            String end = rec[0].end(ROUND, 0);
            if (end == null) return;
            TapeRecorder.stopAuto();
            BenchStats.Round round = rec[0].finish(end);
            st[0] = 3;
            int[] rows = mRows(tape, ids);
            SoldierGameTests.log("[mace-mirror] %s seed=%d end=%s win=%s ticks=%d firstHit=%d maxGap=%d mrows=%d/%d alive=%d/%d tape=%s",
                    label, seed, round.end, round.winner == null ? "-" : round.winner, round.ticks, round.firstDamage, round.maxGap,
                    rows[0], rows[1], alive[0], alive[1], tape);
            SoldierGameTests.log("[mace-mirror] %s %s", label, BenchStats.side(round.a));
            SoldierGameTests.log("[mace-mirror] %s %s", label, BenchStats.side(round.b));
            for (String n : names) PvpBench.dismiss(server, n);
            GtFixtures.enemyTeam(TEAM_A, false);
            GtFixtures.enemyTeam(TEAM_B, false);
            for (int i = 0; i < 2; i++)
                ctx.assertTrue(Math.abs(rows[i] - alive[i]) <= 2, String.format(Locale.ROOT, "%s: bot %c has %d M rows for %d alive ticks", label, (char) ('A' + i), rows[i], alive[i]));
            SoldierGameTests.finish(ctx);
        });
    }

    /** 磁带里两名兵各自的 M 行数 */
    private static int[] mRows(Path tape, int[] ids) {
        int[] rows = new int[2];
        try {
            for (String line : Files.readAllLines(tape)) {
                if (!line.startsWith("M,")) continue;
                int id = Integer.parseInt(line.split(",", 4)[2]);
                for (int i = 0; i < 2; i++) if (id == ids[i]) rows[i]++;
            }
        } catch (IOException e) {
            throw new IllegalStateException("mace mirror tape " + tape, e);
        }
        return rows;
    }
}
