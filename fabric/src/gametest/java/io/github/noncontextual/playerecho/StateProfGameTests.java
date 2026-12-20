package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.dev.PerfTicks;
import io.github.noncontextual.playerecho.dev.StateProfRecorder;
import io.github.noncontextual.playerecho.dev.TickProf;

import io.github.noncontextual.playerecho.brain.StateProf;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.phys.Vec3;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 状态画像（design/state_profile.md §4）：小规模交战手动开 / 关后文件存在、K 行兵·tick 总数 = T 行运行 + 跳过之和（AC-PERF-STATE-1）；
 * 开 / 关交替的同场大脑耗时对照（AC-PERF-STATE-3，照报）。夹具同 ac_perf_1：n 名兵（前 20 名指挥官，其余士兵）围成半径 8 的圈跟一名 Carpet 假人，
 * h 只会动、高血的尸壳在半径 16 处（血量每 tick 回满，兵血量 ≤ 3 时回满，负载保持「在打」）
 */
public class StateProfGameTests {
    /** phase(t)：全部兵上线后第 t tick 调一次，返回 true = 结束 */
    private interface Phase {
        boolean at(long t) throws IOException;
    }

    private static void fight(GameTestHelper ctx, long seed, String owner, int n, int h, Phase phase) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.arena(ctx, 20);
        MinecraftServer server = ctx.getLevel().getServer();
        Vec3 abs = ctx.absoluteVec(new Vec3(40.5, 1, 40.5));
        GtBots.spawn(server, owner, abs, 0, 0, ctx.getLevel().dimension().identifier());
        List<Husk> foes = new ArrayList<>();
        long[] t0 = {-1};
        boolean[] spawned = {false}, done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            boolean end;
            try {
                ServerPlayer m = server.getPlayerList().getPlayerByName(owner);
                if (m == null) return;
                if (!spawned[0]) {
                    spawned[0] = true;
                    for (int k = 0; k < n; k++) {
                        double a = k * Math.PI * 2 / n;
                        SoldierGameTests.spawn(ctx, new Vec3(40.5 + Math.cos(a) * 8, 1, 40.5 + Math.sin(a) * 8), 0f, rank(k), m.getUUID());
                    }
                    for (int k = 0; k < h; k++) {
                        double a = k * Math.PI * 2 / h;
                        Husk f = ctx.spawn(EntityType.HUSK, new Vec3(40.5 + Math.cos(a) * 16, 1, 40.5 + Math.sin(a) * 16));
                        f.setPersistenceRequired();
                        f.setSilent(true);
                        f.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                        f.setHealth(1024);
                        f.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(48);
                        foes.add(f);
                    }
                    return;
                }
                for (Husk f : foes) f.setHealth(1024);
                for (BotUnit s : NullArmy.soldiers()) {
                    ServerPlayer p = server.getPlayerList().getPlayer(s.id);
                    if (p != null && p.isAlive() && p.getHealth() <= 3) p.setHealth(20);
                }
                if (t0[0] < 0) {
                    if (NullArmy.soldiers().size() < n && ctx.getTick() < 600) return;
                    t0[0] = ctx.getTick();
                }
                end = phase.at(ctx.getTick() - t0[0]);
            } catch (IOException e) {
                cleanup(ctx, owner, foes, done);
                throw SoldierGameTests.error(ctx, "stateprof io %s", e);
            } catch (RuntimeException | AssertionError e) {
                cleanup(ctx, owner, foes, done);
                throw e;
            }
            if (!end) return;
            cleanup(ctx, owner, foes, done);
            SoldierGameTests.finish(ctx);
        });
    }

    /** 指挥官最多 26 名（A–Z）：超出 20 名的出士兵 */
    private static TroopFixture rank(int k) {
        return k < 20 ? TroopFixture.COMMANDER : TroopFixture.SOLDIER;
    }

    /** 结束或失败：记录器关、尸壳与 Carpet 假人清掉、本世界的兵解散（失败时不把夹具留给后面的测试） */
    private static void cleanup(GameTestHelper ctx, String owner, List<Husk> foes, boolean[] done) {
        done[0] = true;
        StateProf.selfTime = false;
        if (StateProf.on) StateProf.manualOff();
        for (Husk f : foes) f.discard();
        MinecraftServer server = ctx.getLevel().getServer();
        if (server.getPlayerList().getPlayerByName(owner) != null) GtBots.kill(server, owner);
        Dismissal.dismissWhere(server, q -> q.level() == ctx.getLevel());
    }

    /**
     * AC-PERF-STATE-1：12 名指挥官对 4 只尸壳，LOD 开（有跳过的兵），上线 100 tick 后手动开 300 tick 再关：CSV 与 JSON 都在，
     * K 行兵·tick 总数 = T 行 运行 + 跳过 之和，T 行 tick 数之和 = 300；K 行 motion 为 glide / airfight 的兵·tick = T 行 air 之和；role 全是指挥官的 Bot
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_stateprof_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void ac_stateprof_1_file(GameTestHelper ctx) {
        Path[] before = {null};
        fight(ctx, 8121, "gt_sp_one", 12, 4, t -> {
            if (t == 0) io.github.noncontextual.playerecho.brain.BrainSystem.lod = true;
            if (t == 100) {
                before[0] = StateProfRecorder.lastCsv;
                ctx.assertTrue(StateProf.manualOn(), "recorder was already on");
            }
            if (t < 400) return false;
            StateProfRecorder.off();
            Path csv = StateProfRecorder.lastCsv;
            ctx.assertTrue(csv != null && csv != before[0] && Files.exists(csv), "csv written: " + csv);
            Path json = csv.resolveSibling(csv.getFileName().toString().replace(".csv", ".json"));
            ctx.assertTrue(Files.exists(json), "json written: " + json);
            long kTicks = 0, kRun = 0, kAir = 0, tRun = 0, tSkip = 0, tTicks = 0, tAir = 0, fight = 0, noRole = 0;
            java.util.Map<String, Long> motion = new java.util.TreeMap<>(), role = new java.util.TreeMap<>();
            int keys = 0;
            String[] kh = null, th = null;
            for (String line : Files.readAllLines(csv)) {
                String[] c = line.split(",");
                if (c[0].equals("#K")) kh = c;
                else if (c[0].equals("#T")) th = c;
                else if (c[0].equals("K")) {
                    long n = Long.parseLong(c[col(kh, "ticks")]);
                    kTicks += n;
                    if (c[col(kh, "lod")].equals("run")) kRun += n;
                    if (c[col(kh, "need")].equals("FIGHT")) fight += n;
                    String mo = c[col(kh, "motion")], ro = c[col(kh, "role")];
                    motion.merge(mo, n, Long::sum);
                    role.merge(ro, n, Long::sum);
                    if (mo.equals("glide") || mo.equals("airfight")) kAir += n;
                    if (ro.equals("-")) noRole += n;
                    keys++;
                } else if (c[0].equals("T")) {
                    tTicks += Long.parseLong(c[col(th, "ticks")]);
                    tRun += Long.parseLong(c[col(th, "run")]);
                    tSkip += Long.parseLong(c[col(th, "skip")]);
                    tAir += Long.parseLong(c[col(th, "air")]);
                }
            }
            SoldierGameTests.log("AC-PERF-STATE-1: %s keys=%d unitTicks K=%d (run %d) T run+skip=%d+%d ticks=%d fight=%.1f%% air K=%d T=%d motion=%s role=%s", csv.getFileName(),
                    keys, kTicks, kRun, tRun, tSkip, tTicks, kTicks == 0 ? 0 : 100.0 * fight / kTicks, kAir, tAir, motion, role);
            ctx.assertTrue(kTicks > 0, "no K rows");
            ctx.assertTrue(kTicks == tRun + tSkip, "K unit-ticks " + kTicks + " != T run+skip " + (tRun + tSkip));
            ctx.assertTrue(kRun == tRun, "K run " + kRun + " != T run " + tRun);
            ctx.assertTrue(tTicks == 300, "T ticks " + tTicks + " != 300");
            ctx.assertTrue(kAir == tAir, "K glide+airfight " + kAir + " != T air " + tAir);
            ctx.assertTrue(noRole == 0 && role.keySet().stream().allMatch(r -> r.equals(TroopFixture.COMMANDER.bot)), "role from the host: " + role);
            ctx.assertTrue(java.util.Set.of("ground", "jump", "glide", "airfight").containsAll(motion.keySet()), "motion values " + motion);
            return true;
        });
    }

    /**
     * AC-PERF-TICK-1（整 tick 画像，design/tick_profile.md §7）：同 AC-PERF-STATE-1 的仗，状态画像手动开 300 tick 再关，整 tick 画像跟着开关：
     * tickprof_&lt;同一时间戳&gt;.csv / .json 都在；W 行 tick 数 290–300；嵌套关系 period ≥ loop ≥ tick ≥ worlds ≥ world、entities ≥ ent_soldier ≥ s_playertick；
     * 每 tick 兵的实体 tick 次数 = 在场兵数（1–12）、兵的追踪器每 tick 各一次；大脑列 > 0；JSON 里大脑回调（PlayerEcho 的 END 监听）有耗时，核心列不在 silent 里
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_tickprof_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void ac_tickprof_1_file(GameTestHelper ctx) {
        fight(ctx, 8123, "gt_tp_one", 12, 4, t -> {
            if (t == 100) ctx.assertTrue(StateProf.manualOn(), "recorder was already on");
            if (t == 110) ctx.assertTrue(TickProf.on || !TickProf.ENABLED, "tick profile did not follow the state profile");
            if (t < 400) return false;
            StateProfRecorder.off();
            ctx.assertTrue(!TickProf.on, "tick profile still on after the state profile closed");
            Path sp = StateProfRecorder.lastCsv;
            Path csv = sp.resolveSibling(sp.getFileName().toString().replaceFirst("^stateprof_", "tickprof_"));
            Path json = csv.resolveSibling(csv.getFileName().toString().replace(".csv", ".json"));
            try {
                ctx.assertTrue(Files.exists(csv) && Files.exists(json), "tickprof files next to " + sp);
                String[] wh = null;
                double ticks = 0;
                java.util.Map<String, Double> sum = new java.util.HashMap<>();
                for (String line : Files.readAllLines(csv)) {
                    String[] c = line.split(",");
                    if (c[0].equals("#W")) wh = c;
                    else if (c[0].equals("W")) {
                        double n = Double.parseDouble(c[col(wh, "ticks")]);
                        ticks += n;
                        for (int i = 1; i < c.length; i++) sum.merge(wh[i], Double.parseDouble(c[i]) * n, Double::sum);
                    }
                }
                final double tk = ticks;
                java.util.function.Function<String, Double> m = k -> sum.getOrDefault(k, 0.0) / Math.max(1, tk);
                SoldierGameTests.log("AC-PERF-TICK-1: %s ticks=%.0f ms/tick period %.2f loop %.2f tick %.2f worlds %.2f world %.2f entities %.2f ent_soldier %.2f"
                                + " s_playertick %.2f s_move %.3f trk_soldier %.3f end_cb %.2f brain %.2f between %.2f self %.3f; per tick soldiers' entity ticks %.2f trackers %.2f",
                        csv.getFileName(), tk, m.apply("period_ms"), m.apply("loop_ms"), m.apply("tick_ms"), m.apply("worlds_ms"), m.apply("world_ms"),
                        m.apply("entities_ms"), m.apply("ent_soldier_ms"), m.apply("s_playertick_ms"), m.apply("s_move_ms"), m.apply("trk_soldier_ms"),
                        m.apply("end_cb_ms"), m.apply("brain_ms"), m.apply("between_ms"), m.apply("self_ms"), m.apply("n_ent_soldier"), m.apply("n_trk_soldier"));
                ctx.assertTrue(tk >= 290 && tk <= 300, "W ticks " + tk);
                double eps = 1e-3;
                ctx.assertTrue(m.apply("period_ms") + eps >= m.apply("loop_ms") && m.apply("loop_ms") + eps >= m.apply("tick_ms")
                        && m.apply("tick_ms") + eps >= m.apply("worlds_ms") && m.apply("worlds_ms") + eps >= m.apply("world_ms"), "period >= loop >= tick >= worlds >= world");
                ctx.assertTrue(m.apply("entities_ms") + eps >= m.apply("ent_soldier_ms") && m.apply("ent_soldier_ms") + eps >= m.apply("s_playertick_ms")
                        && m.apply("s_playertick_ms") > 0, "entities >= ent_soldier >= s_playertick > 0");
                ctx.assertTrue(m.apply("n_ent_soldier") >= 1 && m.apply("n_ent_soldier") <= 12.01, "soldier entity ticks per tick " + m.apply("n_ent_soldier"));
                ctx.assertTrue(Math.abs(m.apply("n_trk_soldier") - m.apply("n_ent_soldier")) < 0.5, "one tracker tick per soldier");
                ctx.assertTrue(m.apply("brain_ms") > 0 && m.apply("end_cb_ms") + eps >= m.apply("brain_ms"), "brain inside end_cb");
                com.google.gson.JsonObject j = com.google.gson.JsonParser.parseString(Files.readString(json)).getAsJsonObject();
                java.util.Set<String> silent = new java.util.HashSet<>();
                j.getAsJsonArray("silent").forEach(e -> silent.add(e.getAsString()));
                for (String core : List.of("loop", "tick", "worlds", "world", "chunkmgr", "tracking", "entities", "ent_soldier", "s_playertick", "s_move", "trk_soldier",
                        "end_cb", "brain", "sched", "tickchunks"))
                    ctx.assertTrue(!silent.contains(core), "column never fired: " + core + " (silent " + silent + ")");
                boolean brainListener = false;
                for (var e : j.getAsJsonArray("listeners")) {
                    var o = e.getAsJsonObject();
                    if (o.get("listener").getAsString().startsWith("end:PlayerEcho#") && o.get("msPerTick").getAsDouble() > 0) brainListener = true;
                }
                ctx.assertTrue(brainListener, "no timed PlayerEcho END listener: " + j.getAsJsonArray("listeners"));
            } catch (java.io.IOException e) {
                throw SoldierGameTests.error(ctx, "tickprof io %s", e);
            }
            return true;
        });
    }

    private static int col(String[] head, String name) {
        for (int i = 0; i < head.length; i++) if (head[i].equals(name)) return i;
        throw new IllegalStateException("no column " + name);
    }

    /**
     * AC-PERF-STATE-3（照报）：20 名指挥官 + 20 名士兵对 10 只尸壳，上线 200 tick 后 12 段 × 100 tick，记录器按 开 关 关 开 开 关 关 开 开 关 关 开 交替（ABBA，抵消负载漂移）；
     * 每段的大脑耗时 = PlayerEcho 包 BrainSystem.tick 的墙钟（PerfTicks.brainNanos）之和。照报开 / 关两组的 ms / tick 与比值（同一场仗的负载起伏会盖过
     * 记录器开销），另报记录器自己的 record() 耗时（StateProf.selfTime，前后各读一次时钟）占开着各段大脑耗时的比例；各段写的文件删掉
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_stateprof_2", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400, required = false)
    public void ac_stateprof_2_overhead(GameTestHelper ctx) {
        final int warm = 200, block = 100, blocks = 12;
        boolean[] on = {true, false, false, true, true, false, false, true, true, false, false, true};
        long[] ns = new long[blocks];
        long[] mark = {0};
        fight(ctx, 8122, "gt_sp_two", 40, 10, t -> {
            if (t < warm) return false;
            if (t == warm) {
                StateProf.selfTime = true;
                StateProf.selfNs = 0;
            }
            long k = (t - warm) / block, r = (t - warm) % block;
            if (r == 0) {
                // 本次回调读到的 brainNanos 含上一 tick 的大脑；新一段从本 tick 的大脑起
                if (k > 0) {
                    ns[(int) k - 1] = PerfTicks.brainNanos - mark[0];
                    if (on[(int) k - 1]) drop(StateProfRecorder.off());
                }
                if (k == blocks) {
                    double onSum = 0, offSum = 0;
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < blocks; i++) {
                        sb.append(String.format(Locale.ROOT, " %s=%.3f", on[i] ? "on" : "off", ns[i] / 1e6 / block));
                        if (on[i]) onSum += ns[i];
                        else offSum += ns[i];
                    }
                    StateProf.selfTime = false;
                    SoldierGameTests.log("AC-PERF-STATE-3: %d units, brain ms/tick on %.3f off %.3f ratio %.4f (on/off %+.2f%%); recorder's own record() %.4f ms/tick = %.2f%% of on-block brain time; blocks:%s",
                            NullArmy.soldiers().size(), onSum / 6e6 / block, offSum / 6e6 / block, onSum / offSum, 100 * (onSum / offSum - 1),
                            StateProf.selfNs / 6e6 / block, 100.0 * StateProf.selfNs / onSum, sb);
                    return true;
                }
                mark[0] = PerfTicks.brainNanos;
                if (on[(int) k]) StateProf.manualOn();
            }
            return false;
        });
    }

    /** 对照段的文件不留 */
    private static void drop(String reply) {
        Path csv = StateProfRecorder.lastCsv;
        SoldierGameTests.log("AC-PERF-STATE-3 block %s", reply);
        if (csv == null) return;
        try {
            Files.deleteIfExists(csv);
            Files.deleteIfExists(csv.resolveSibling(csv.getFileName().toString().replace(".csv", ".json")));
        } catch (IOException ignored) {
        }
    }
}
