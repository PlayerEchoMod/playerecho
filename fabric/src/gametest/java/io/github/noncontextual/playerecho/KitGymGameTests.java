package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.EntryFixtures;
import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.Styles;
import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.GtBot;
import io.github.noncontextual.playerecho.kits.McTiers;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.NullIds;
import io.github.noncontextual.playerecho.dev.BenchRecorder;
import io.github.noncontextual.playerecho.dev.BenchStats;
import io.github.noncontextual.playerecho.dev.PvpBench;
import io.github.noncontextual.playerecho.unit.BotUnit;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.ChatFormatting;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * GYM1211 对打训练场（docs/design/kit_gym_1211.md）：常驻一个 GameTest，从 &lt;gym&gt;/jobs/*.json 按文件名顺序取一局，加速跑完写
 * &lt;gym&gt;/results/&lt;id&gt;.json；有 &lt;gym&gt;/STOP 或空闲满 5 分钟（墙钟；加速下 tick 不可比）收工。gym 目录 = -Dplayerecho.gym（默认运行目录下 build/gym）。
 * 只用 -PgametestFilter 单独跑（required = false）；一轮最多 60000 tick，serve.sh 循环重开
 */
public class KitGymGameTests {
    static final int STAGGER = 10, JOIN_AGE = 80, JOIN_TIMEOUT_MS = 20_000, IDLE_MS = 5 * 60_000, MAX_TICKS = GameTestLimits.GYM_MAX_TICKS, RETIRE = MAX_TICKS - 4_000;
    static final String TEAM_A = "gym_a", TEAM_B = "gym_b";
    static final Vec3 SPAWN_A = new Vec3(32.5, 1, 40.5), SPAWN_B = new Vec3(48.5, 1, 40.5);
    static final Gson GSON = new Gson();
    /**
     * 真人约束（作者 12-11）：感知、反应、注意、记忆、瞄准与熟练度是固定输入，job 不得覆盖（优化器调掉它们就会学出超人）。
     * 以这些前缀开头的键出现在 habitsA/B 或 pinA/B 里，这一局直接回 error
     */
    static final List<String> HUMAN_LIMITS = List.of("tier.", "view.", "aim.", "memory.", "reaction", "refractory", "hear", "crowd.", "mistake.", "ear.");

    record Job(String id, String kitA, String kitB, int tier, Map<String, JsonElement> habitsA, Map<String, JsonElement> habitsB, long seed,
               int round, int stall, Map<String, Double> pinA, Map<String, Double> pinB, boolean swapSpawn, int behindAt, double behindDist, int tierB) {
        // TIERX1213
        int tierOf(int side) {
            return side == 1 && tierB > 0 ? tierB : tier;
        }
    }

    /** 反应性扰动（docs/design/kit_gym_1211.md §4）：开打 behindAt tick 后把 B 瞬移到 A 身后 behindDist 格，量 A 视线转到 B 的 REACT_DEG 内要几 tick */
    static final double REACT_DEG = 20;

    @GameTest(environment = "fakesoldiers-gametest:kit_gym", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void kit_gym_serve(GameTestHelper ctx) {
        Path gym = Path.of(System.getProperty("playerecho.gym", "build/gym"));
        Path jobs = gym.resolve("jobs"), results = gym.resolve("results");
        try {
            Files.createDirectories(jobs);
            Files.createDirectories(results);
        } catch (IOException e) {
            throw new IllegalStateException("gym dirs " + gym, e);
        }
        MinecraftServer server = ctx.getLevel().getServer();
        PvpBench.team(server, TEAM_A, ChatFormatting.RED);
        PvpBench.team(server, TEAM_B, ChatFormatting.BLUE);
        server.tickRateManager().requestGameToSprint(Integer.MAX_VALUE / 2);
        State st = new State();
        st.idleSince = System.currentTimeMillis();
        // 原版 failIfEver / onEachTick 给 [now, maxTicks) 每个 tick 登记一条，GameTestInfo 每 tick 遍历剩下的全部：
        // 上限 1e6 时服务器只剩约 77 tps（12-11 jstack）。改挂 END_SERVER_TICK，每 tick 一次
        if (!driverRegistered) {
            driverRegistered = true;
            net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(s -> {
                Runnable d = driver;
                if (d != null) d.run();
            });
        }
        driver = () -> {
            if (st.done) { driver = null; return; }
            try {
                step(ctx, server, jobs, results, gym, st);
            } catch (RuntimeException e) {
                SoldierGameTests.log("[gym] step threw %s", e);
                if (st.job != null) write(results, st.job.id(), error(st.job, "exception: " + e));
                cleanup(server, st);
            }
        };
    }

    private static boolean driverRegistered;
    private static volatile Runnable driver;

    static final class State {
        int phase; // 0 空闲 / 1 等上线 / 2 对打
        long phaseAt, idleSince, wallStart;
        int counter;
        final java.util.UUID owner = java.util.UUID.randomUUID();
        final int[] styles = new int[2];
        Job job;
        String jobText;
        String[] names;
        ServerPlayer[] bots = new ServerPlayer[2];
        BenchRecorder rec;
        boolean configured, done;
        boolean staggered;
        boolean[] released = new boolean[2];
        long perturbAt = -1, reactAt = -1;
        int[] stagger = new int[2];
    }

    private static void step(GameTestHelper ctx, MinecraftServer server, Path jobs, Path results, Path gym, State st) {
        if (st.done) return;
        long now = ctx.getTick();
        // 兜底：GameTest 60000 上限前把手上这局放回队列收工（12-11 等上线时撞上限，结果丢、客户端干等）
        if (st.phase != 0 && now > MAX_TICKS - 300) {
            try { Files.writeString(jobs.resolve(st.job.id() + ".json"), st.jobText, StandardCharsets.UTF_8); } catch (IOException ignored) {}
            cleanup(server, st);
            st.phase = 0;
            st.idleSince = 0;
            return;
        }
        if (st.phase == 0) {
            // GameTest 上限 60000 tick（GameTestLimits）：快到时空闲收工，serve.sh 重开一轮接着取
            if (Files.exists(gym.resolve("STOP")) || System.currentTimeMillis() - st.idleSince > IDLE_MS || now > RETIRE) {
                st.done = true;
                server.tickRateManager().stopSprinting();
                SoldierGameTests.log("[gym] stop after %d episodes (stop=%s idleMs=%d tick=%d)", st.counter, Files.exists(gym.resolve("STOP")), System.currentTimeMillis() - st.idleSince, now);
                SoldierGameTests.finish(ctx);
                return;
            }
            if (now % 5 != 0) return;
            Path next = next(jobs);
            if (next == null) return;
            Job job;
            String text;
            try {
                text = Files.readString(next, StandardCharsets.UTF_8);
                job = GSON.fromJson(text, Job.class);
                Files.delete(next);
            } catch (IOException | RuntimeException e) {
                SoldierGameTests.log("[gym] bad job %s: %s", next, e);
                try { Files.deleteIfExists(next); } catch (IOException ignored) {}
                return;
            }
            // 剩余 tick 不够一整局就先收工（serve.sh 重开），否则局在 GameTest 60000 上限处被截断、结果丢失、客户端干等
            if (now + Math.max(job.round(), 1200) + job.stall() + 2_000 > MAX_TICKS) {
                try { Files.writeString(next, text, StandardCharsets.UTF_8); } catch (IOException ignored) {}
                st.idleSince = 0;
                return;
            }
            String bad = humanLimit(job);
            if (bad != null) {
                write(results, job.id(), error(job, "human limit is not tunable: " + bad));
                return;
            }
            st.jobText = text;
            begin(ctx, job, st);
            return;
        }
        if (st.phase == 1) {
            // 出兵是异步的（墙钟秒级），冲刺下 600 tick 只有 1–2 s，按 tick 计会误判超时
            if (System.currentTimeMillis() - st.wallStart > JOIN_TIMEOUT_MS) {
                write(results, st.job.id(), error(st.job, "join timeout: " + joinState(server, st)));
                cleanup(server, st);
                st.idleSince = System.currentTimeMillis();
                return;
            }
            for (int i = 0; i < 2; i++) if (st.bots[i] == null) st.bots[i] = PvpBench.online(server, st.names[i]);
            if (st.bots[0] == null || st.bots[1] == null) return;
            if (!st.configured) {
                checkStyle(st.bots[0], st.job.habitsA());
                checkStyle(st.bots[1], st.job.habitsB());
                PvpBench.configure(st.bots[0], TEAM_A, st.bots[1].getUUID());
                PvpBench.configure(st.bots[1], TEAM_B, st.bots[0].getUUID());
                pin(st.bots[0], st.job.pinA());
                pin(st.bots[1], st.job.pinB());
                st.configured = true;
            }
            if (st.bots[0].tickCount < JOIN_AGE || st.bots[1].tickCount < JOIN_AGE) return;
            // 两边各晚 0..STAGGER tick 开打（按种子）：同 tick 放出、同 tick 进入攻击距离时服务器先结算先加入的那个，镜像局先手 14:6
            if (!st.staggered) {
                st.staggered = true;
                java.util.Random jr = new java.util.Random(st.job.seed() * 31 + 7);
                st.stagger[0] = jr.nextInt(STAGGER + 1);
                st.stagger[1] = jr.nextInt(STAGGER + 1);
                st.phaseAt = now;
            }
            for (int i = 0; i < 2; i++) if (!st.released[i] && now - st.phaseAt >= st.stagger[i]) {
                PvpBench.release(st.bots[i]);
                st.released[i] = true;
            }
            if (!st.released[0] || !st.released[1]) return;
            st.rec = new BenchRecorder(server, st.bots[0], new BenchStats.Side("A", st.names[0], st.job.tierOf(0), true), null,
                    st.bots[1], new BenchStats.Side("B", st.names[1], st.job.tierOf(1), true), null);
            st.phase = 2;
            st.phaseAt = now;
            return;
        }
        if (st.job.behindAt() > 0) perturb(st, now);
        String end = st.rec.end(st.job.round() > 0 ? st.job.round() : 1200, st.job.stall());
        if (end == null) return;
        BenchStats.Round r = st.rec.finish(end);
        JsonObject o = new JsonObject();
        o.addProperty("id", st.job.id());
        o.addProperty("end", r.end);
        o.addProperty("winner", r.winner == null ? "-" : r.winner);
        o.addProperty("ticks", r.ticks);
        o.addProperty("firstDamage", r.firstDamage);
        o.addProperty("wallMs", System.currentTimeMillis() - st.wallStart);
        if (st.job.behindAt() > 0) {
            o.addProperty("perturbed", st.perturbAt >= 0);
            o.addProperty("reactTicks", st.perturbAt >= 0 && st.reactAt >= 0 ? st.reactAt - st.perturbAt : -1);
        }
        o.add("a", side(r.a));
        o.add("b", side(r.b));
        write(results, st.job.id(), o);
        cleanup(server, st);
        st.idleSince = System.currentTimeMillis();
    }

    private static void begin(GameTestHelper ctx, Job job, State st) {
        st.counter++;
        st.job = job;
        st.wallStart = System.currentTimeMillis();
        SoldierGameTests.reset(ctx, job.seed());
        NullMirrorGameTests.arena(ctx);
        PvpBenchGameTests.clearLoose(ctx);
        GtFixtures.enemyTeam(TEAM_A, true);
        GtFixtures.enemyTeam(TEAM_B, true);
        String tag = Integer.toString(st.counter, 36);
        st.names = new String[]{"Gy" + tag + "A", "Gy" + tag + "B"};
        BotUnit.testSeed = job.seed();
        io.github.noncontextual.playerecho.brain.core.GlobalRng.set(io.github.noncontextual.playerecho.brain.core.Rng.of(new java.util.Random(job.seed())));
        String base = SwitchRegistry.property("playerecho.benchProfile");
        if (base == null || base.isBlank()) base = Players.player(st.owner, Players.DEFAULT_BOT).style();
        String[] kits = {kit(job.kitA()), kit(job.kitB())};
        // Validate both styles before registering either one or staging a pending join.
        var definitions = new Styles.Style[2];
        for (int i = 0; i < 2; i++) {
            var habits = i == 0 ? job.habitsA() : job.habitsB();
            if (habits != null && !habits.isEmpty())
                definitions[i] = new Styles.Style(st.names[i], null, base, habits, Map.of(), List.of());
        }
        Vec3[] at = {SPAWN_A, SPAWN_B};
        float[] yaw = {-90f, 90f};
        // swapSpawn：B 先出兵（服务器按加入顺序结算玩家，先加入的同 tick 先出手；镜像局用来量这个偏差）
        for (int k = 0; k < 2; k++) {
            int i = job.swapSpawn() ? 1 - k : k;
            String style = base;
            if (definitions[i] != null) {
                int no = EntryFixtures.add(st.owner, EntryStore.STYLES, definitions[i]);
                if (no == 0) throw new IllegalArgumentException("cannot register gym style based on " + base);
                st.styles[i] = no;
                style = PresetCatalog.CUSTOM + no;
            }
            var bot = GtBot.select(st.owner, Players.DEFAULT_BOT, st.names[i], kits[i], style, null, job.tierOf(i));
            if (!bot.solo(ctx.getLevel(), ctx.absoluteVec(at[i]), yaw[i], true, NullIds::fresh))
                throw new IllegalStateException("cannot stage " + st.names[i]);
        }
        st.bots = new ServerPlayer[2];
        st.configured = false;
        st.staggered = false;
        st.released[0] = st.released[1] = false;
        st.perturbAt = st.reactAt = -1;
        st.phase = 1;
        st.phaseAt = ctx.getTick();
    }

    /** Check the birth specification before any live pin can hide a missing style override. */
    private static void checkStyle(ServerPlayer player, Map<String, JsonElement> expected) {
        if (expected == null || expected.isEmpty()) return;
        var actual = NullArmy.unitOf(player).spec.habits();
        expected.forEach((key, value) -> {
            var got = actual.get(key);
            if (got == null || value.isJsonPrimitive() && (value.getAsJsonPrimitive().isNumber()
                    ? !Double.valueOf(value.getAsDouble()).equals(got) : !value.getAsString().equals(got)))
                throw new IllegalStateException(player.getScoreboardName() + " missing style override " + key + ": " + got);
        });
    }

    /** 出兵后才能改的习惯（构造里不读的键），走 profile().set */
    private static void pin(ServerPlayer p, Map<String, Double> m) {
        if (m == null || m.isEmpty()) return;
        var u = NullArmy.unitOf(p);
        if (u == null) return;
        m.forEach((k, v) -> u.habits.profile().set(k, v));
    }

    private static void cleanup(MinecraftServer server, State st) {
        if (st.names != null) for (String n : st.names) PvpBench.dismiss(server, n);
        for (int i = 0; i < st.styles.length; i++) {
            int no = st.styles[i];
            if (no != 0 && EntryFixtures.delete(st.owner, EntryStore.STYLES, no) != 0)
                SoldierGameTests.log("[gym] failed to remove style %s for %s", no, st.owner);
            st.styles[i] = 0;
        }
        GtFixtures.enemyTeam(TEAM_A, false);
        GtFixtures.enemyTeam(TEAM_B, false);
        st.phase = 0;
        st.rec = null;
        st.job = null;
    }

    private static void perturb(State st, long now) {
        ServerPlayer a = st.bots[0], b = st.bots[1];
        if (a == null || b == null || !a.isAlive() || !b.isAlive()) return;
        if (st.perturbAt < 0) {
            if (now - st.phaseAt < st.job.behindAt()) return;
            Vec3 look = a.getLookAngle();
            double h = Math.sqrt(look.x * look.x + look.z * look.z);
            if (h < 1e-3) return;
            double d = st.job.behindDist() > 0 ? st.job.behindDist() : 3;
            double x = a.getX() - look.x / h * d, z = a.getZ() - look.z / h * d;
            float yaw = (float) Math.toDegrees(Math.atan2(-(a.getX() - x), a.getZ() - z));
            b.teleportTo(b.level(), x, a.getY(), z, java.util.Set.of(), yaw, 0, false);
            st.perturbAt = now;
            return;
        }
        if (st.reactAt >= 0) return;
        Vec3 look = a.getLookAngle(), to = b.position().subtract(a.position());
        double hl = Math.sqrt(look.x * look.x + look.z * look.z), ht = Math.sqrt(to.x * to.x + to.z * to.z);
        if (hl < 1e-3 || ht < 1e-3) return;
        double cos = (look.x * to.x + look.z * to.z) / (hl * ht);
        if (cos >= Math.cos(Math.toRadians(REACT_DEG))) st.reactAt = now;
    }

    private static String joinState(MinecraftServer server, State st) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 2; i++) {
            ServerPlayer raw = io.github.noncontextual.playerecho.army.BotProfiles.online(server, st.names[i]);
            b.append(st.names[i]).append(raw == null ? "=offline" : NullArmy.unitOf(raw) == null ? "=noUnit" : "=age" + raw.tickCount + (raw.isAlive() ? "" : ",dead")).append(' ');
        }
        return b.append("configured=").append(st.configured).toString();
    }

    private static String humanLimit(Job j) {
        for (Map<String, ?> m : java.util.Arrays.asList(j.habitsA(), j.habitsB(), j.pinA(), j.pinB()))
            if (m != null) for (String k : m.keySet()) for (String p : HUMAN_LIMITS) if (k.startsWith(p)) return k;
        return null;
    }

    private static String kit(String k) {
        String id = McTiers.kitId(k);
        if (id == null) throw new IllegalArgumentException("unknown kit " + k);
        return id;
    }

    private static Path next(Path jobs) {
        try (Stream<Path> s = Files.list(jobs)) {
            return s.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().findFirst().orElse(null);
        } catch (IOException e) {
            return null;
        }
    }

    private static JsonObject side(BenchStats.Side s) {
        JsonObject o = new JsonObject();
        o.addProperty("dealt", s.dealt);
        o.addProperty("melee", s.meleeDealt);
        o.addProperty("ranged", s.rangedDealt);
        o.addProperty("taken", s.taken);
        o.addProperty("endHp", s.endHp);
        o.addProperty("swings", s.swings);
        o.addProperty("landed", s.landed);
        o.addProperty("onShield", s.onShield);
        o.addProperty("crits", s.crits);
        o.addProperty("comboMax", s.comboMax);
        o.addProperty("blocks", s.blocks);
        o.addProperty("escapes", s.escapes);
        o.addProperty("heals", s.heals);
        o.addProperty("died", s.died);
        o.addProperty("diedAt", s.diedAt);
        return o;
    }

    private static JsonObject error(Job j, String why) {
        JsonObject o = new JsonObject();
        o.addProperty("id", j.id());
        o.addProperty("end", "error");
        o.addProperty("error", why);
        return o;
    }

    private static void write(Path results, String id, JsonObject o) {
        try {
            Path tmp = results.resolve(id + ".tmp");
            Files.writeString(tmp, GSON.toJson(o), StandardCharsets.UTF_8);
            Files.move(tmp, results.resolve(id + ".json"), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            SoldierGameTests.log("[gym] write %s failed: %s", id, e);
        }
    }
}
