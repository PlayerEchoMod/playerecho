package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.control.nav.NavBudget;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.MtGuard;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Prof;
import io.github.noncontextual.playerecho.brain.control.nav.NavProf;
import io.github.noncontextual.playerecho.brain.mt.BrainWorker;
import io.github.noncontextual.playerecho.brain.mt.Mt;
import io.github.noncontextual.playerecho.brain.perception.PlayerIndex;
import io.github.noncontextual.playerecho.brain.perception.SoundTape;
import io.github.noncontextual.playerecho.brain.perception.Visibility;
import io.github.noncontextual.playerecho.brain.perception.WorldTape;

import java.util.Arrays;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * 每 tick 入口（docs/SKILLS.md §2.1）：所有兵登记在同一张表里，按登记顺序提交 Brain，汇总分段计时。
 * 计时口径：每个服务端 tick 把所有兵的同一段加总，period 内按 tick 取均值 / p95 / 最大值，单位 µs。
 * nav 是寻路耗时（已含在 skills 里，不计入 total），nodes 是每 tick 展开的 A* 节点数（docs/NAVIGATION.md §7）。
 */
public final class BrainSystem {
    public static final int PERIOD = 400;
    private static final String[] PHASES = {"snapshot", "skills", "arbiter", "write"};

    private static final long[] cur = new long[PHASES.length];
    private static final long[][] period = new long[PERIOD][PHASES.length + 3];
    private static int curUnits, periodTicks, periodUnits;
    private static long denied, lodSkipped;
    /** LOD 降频（§2.5，perf_1106 P2）：-Dplayerecho.lod，生产默认开；GameTest 与单元测试的运行配置传 false（build.gradle），用例要开自己开 */
    public static final boolean LOD_DEFAULT = lodSwitch(SwitchRegistry.property("playerecho.lod"));
    /** 只在本次开服有效（AG1128 S-T7）：命令可切，不进存档，开服回到 LOD_DEFAULT */
    public static boolean lod = LOD_DEFAULT;

    static boolean lodSwitch(String property) {
        return !"false".equalsIgnoreCase(property);
    }

    /** Fabric GameTest records and restores this field. Production always uses attention tiers with LOD. */
    public static boolean engageTiers = true;
    /** GameTest 与压测可以模拟附近有真人。 */
    public static boolean lodFar = true;
    private static long lodT1, lodT2, tierNs, tierN;

    /** Brain.skip 在剖析开着时调：分档检查耗时、各原因的兵·tick、升档（按上一 tick 的档本该跳过、因满档当场决策） */
    static void tierCheck(long ns, io.github.noncontextual.playerecho.brain.core.Attention.Reason r, boolean skip, boolean upgrade) {
        tierNs += ns;
        tierN++;
        Prof.count(r.counter, 1);
        if (upgrade) Prof.count(r.upgrade, 1);
    }
    /** 决策记录（AC-CMD-1，只给 GameTest）：每名兵决策结束时调一次，参数 = 大脑、本兵本 tick（含准备阶段）抽随机数的次数；null = 不记 */
    public static java.util.function.ObjLongConsumer<Brain> recorder;
    /** 磁带 M 行（docs/design/melee_trace.md §2）：每名兵决策完、输入已交给宿主之后调一次（兵的 UUID、大脑）；null = 磁带关。实现自己吞异常 */
    public static java.util.function.BiConsumer<UUID, Brain> tape;

    /** MT：工作线程 join 之后，把它攒的剖析与计数加回（主线程调） */
    public static void drain(BrainWorker w) {
        w.drain((k, sum, n) -> add(Prof.PROF, k, sum, n), (k, sum, n) -> add(Prof.COUNTS, k, sum, n));
        StateProf.drain(w);
    }

    private static void add(Map<String, long[]> into, String key, long sum, long n) {
        long[] a = into.computeIfAbsent(key, k -> new long[2]);
        a[0] += sum;
        a[1] += n;
    }

    /** 已拆出技能分到通道的捆数 */
    private static final Map<String, Long> grants = new TreeMap<>();
    /** 假人 UUID -> 大脑；同名重生 UUID 不变，新登记直接顶替旧的 */
    private static final Map<UUID, Brain> BRAINS = new LinkedHashMap<>();

    private BrainSystem() {}

    public static List<UUID> decisionRoster() {
        MtGuard.check("BrainSystem.decisionRoster");
        return List.copyOf(BRAINS.keySet());
    }

    /** phase：本兵错相相位（BotUnit.phase），LOD 跳帧按它错开 */
    public static void add(UUID id, Brain b, int phase) {
        add(id, b);
        b.phase = Math.floorMod(phase, 4);
    }

    public static void add(UUID id, Brain b) {
        b.phase = id.hashCode() & 3;
        b.mt.salt = (id.hashCode() >>> 8) & 3;
        BRAINS.remove(id);
        BRAINS.put(id, b);
    }

    /** 诊断：这名兵在不在大脑注册表里（why 区分「没有大脑」与「还没决策过」，HOLD-CMD-1 11-05） */
    public static boolean registered(UUID id) { return BRAINS.containsKey(id); }

    /** 这名兵上一次决策的诊断（docs/COMMANDS.md §3）；没有大脑或还没决策过为 null */
    public static Brain.Why why(UUID id) {
        Brain b = BRAINS.get(id);
        return b == null ? null : b.why();
    }

    /** 这名兵的战中风格漂移状态（GameTest 读）；没有大脑为 null */
    public static io.github.noncontextual.playerecho.brain.core.StyleDrift drift(UUID id) {
        Brain b = BRAINS.get(id);
        return b == null ? null : b.drift();
    }

    /** 这名兵的需要层失败记忆（GameTest 读，N3 AC-N3-3）：n 最近被判不可行的原因，冷却内有效；没有大脑或可行为 null */
    public static String needInfeasible(UUID id, io.github.noncontextual.playerecho.brain.core.Need n) {
        Brain b = BRAINS.get(id);
        return b == null ? null : b.infeasibleReason(n);
    }

    public static String hostName(UUID id) {
        Brain b = BRAINS.get(id);
        return b == null ? null : b.host.getClass().getSimpleName();
    }

    public static void remove(UUID id) {
        Brain old = BRAINS.remove(id);
        if (old != null) old.host.removed();
        if (old != null) Digest.forget(old);
    }

    /** 服务器停止：注销所有大脑，统计一并清零，免得混进下一个存档的汇总 */
    public static void clear() {
        BRAINS.clear();
        NavBudget.reset();
        NavProf.clear();
        WorldTape.clear();
        SoundTape.clear();
        io.github.noncontextual.playerecho.brain.perception.LosCache.clear();
        io.github.noncontextual.playerecho.brain.perception.Visibility.clear();
        io.github.noncontextual.playerecho.brain.perception.PlayerIndex.clear();
        io.github.noncontextual.playerecho.brain.perception.MobIndex.clear();
        reset();
        io.github.noncontextual.playerecho.brain.mt.ChunkView.clear();
        Digest.clearRuntime();
        Arrays.fill(cur, 0);
        curUnits = periodTicks = periodUnits = 0;
    }

    private record Pending(UUID id, Brain brain, Brain.Prepared preparation, long snapshotNs, long snapshotDraws,
                           long draws, long navNs) {
        DecisionResult compute(long tick, boolean speculate) {
            try {
                var prep = preparation == null ? brain.prepareStagedTick(tick, snapshotNs, snapshotDraws) : preparation;
                return new DecisionResult(prep, prep.work().compute(speculate), null);
            } catch (MtGuard.Violation violation) {
                throw violation;
            } catch (RuntimeException ex) {
                return new DecisionResult(null, null, ex);
            }
        }
    }

    private record DecisionResult(Brain.Prepared preparation, Brain.FrameResult values, RuntimeException failure) {}

    private record SnapshotJob(UUID id, Brain brain, BrainHost.SnapshotWork work, Brain.Prepared immediate,
                               long elapsed, long snapshotDraws, long draws, long navNs) {
        SnapshotResult compute() {
            if (work == null) return new SnapshotResult(0, null);
            long start = System.nanoTime();
            try {
                work.build();
                return new SnapshotResult(System.nanoTime() - start, null);
            } catch (MtGuard.Violation ex) {
                throw ex;
            } catch (RuntimeException ex) {
                return new SnapshotResult(0, ex);
            }
        }
    }

    private record SnapshotResult(long elapsed, RuntimeException failure) {}

    private static boolean recover(UUID id, Brain brain, RuntimeException failure) {
        BrainHost replacement = brain.host.recover(failure);
        if (replacement == null) return false;
        brain.replace(replacement);
        return true;
    }

    private static final class TickActivity {
        final StateProf.Session profile;
        final boolean watch;
        int run, skip, fight, air;
        long afterNs;

        TickActivity(StateProf.Session profile) {
            this.profile = profile;
            watch = profile != null || BRAINS.size() >= StateProf.MIN_UNITS;
        }

        void record(Brain b, boolean skipped, long navNs) {
            if (!watch) return;
            if (b.snap.need == Need.FIGHT) fight++;
            if (profile == null) return;
            if (StateProf.record(profile, b, skipped, navNs)) air++;
            if (skipped) skip++;
            else run++;
        }

        void committed(long tick, UUID id, Brain b, long drawStart, long navNs) {
            b.mt.lastDecided = tick;
            record(b, false, navNs);
            if (tape != null) tape.accept(id, b);
            long start = Prof.t0();
            after(b);
            if (recorder != null) recorder.accept(b, Rng.DRAWS[0] - drawStart);
            if (Digest.on) trace(b, Rng.DRAWS[0] - drawStart);
            if (Prof.profile) afterNs += System.nanoTime() - start;
        }
    }

    /** docs/design/perf_parallel_decide.md §1 */
    private static final class DecisionFrames {
        private final ArrayList<SnapshotJob> jobs;
        private final WorldTape.Batch tapeBatch;

        DecisionFrames(int size) {
            jobs = new ArrayList<>(size);
            tapeBatch = WorldTape.beginBatch();
        }

        void nextSoldier() {
            tapeBatch.nextSoldier();
        }

        void prepare(long tick, UUID id, Brain b, long draws, long nav0, StateProf.Session sp) {
            long start = System.nanoTime();
            long d0 = Rng.DRAWS[0];
            b.snap.frameAim = null;
            var work = b.host.prepareSnapshot(b.snap, tick);
            long nowDraws = Rng.DRAWS[0];
            if (work != null) {
                long elapsed = System.nanoTime() - start;
                if (Prof.profile) Prof.prof("sys:snapshotPrepare", elapsed);
                jobs.add(new SnapshotJob(id, b, work, null, elapsed, nowDraws - d0, nowDraws - draws,
                        sp == null ? 0 : NavBudget.nanos() - nav0));
            } else {
                var prepTime = Prof.t0();
                var preparation = b.prepareTick(tick, true);
                Prof.lap("sys:decisionPrepare", prepTime);
                jobs.add(new SnapshotJob(id, b, null, preparation, 0, 0, Rng.DRAWS[0] - draws,
                        sp == null ? 0 : NavBudget.nanos() - nav0));
            }
        }

        void commitAbortedTape() {
            tapeBatch.seal();
            tapeBatch.commit();
        }

        void finish(long tick, TickActivity activity) {
            tapeBatch.seal();
            var pending = finishSnapshots(tick, activity.profile);
            if (pending.isEmpty()) return;
            long start = Prof.t0();
            var pool = PlayerIndex.decisionPool();
            var calculated = pool == null ? pending.stream().map(p -> p.compute(tick, false)).toList()
                    : pool.mapDecisions(pending, p -> p.compute(tick, true));
            Prof.lap("sys:decisionValues", start);
            for (int i = 0; i < pending.size(); i++) {
                var p = pending.get(i);
                Brain b = p.brain;
                if (BRAINS.get(p.id) != b) continue;
                long draws = Rng.DRAWS[0] - p.draws;
                long nav0 = activity.profile == null ? 0 : NavBudget.nanos();
                start = Prof.t0();
                if (Digest.on) Digest.resume(b, tick);
                Visibility.decisionBegin();
                try {
                    try {
                        var result = calculated.get(i);
                        if (result.failure != null) throw result.failure;
                        b.finishTick(tick, cur, result.preparation, result.values);
                    } finally {
                        Visibility.decisionEnd();
                    }
                    Prof.lap("sys:decisionSerialSkills", start);
                    activity.committed(tick, p.id, b, draws,
                            activity.profile == null ? 0 : p.navNs + NavBudget.nanos() - nav0);
                } catch (RuntimeException ex) {
                    if (!recover(p.id, b, ex)) BRAINS.remove(p.id, b);
                } finally {
                    Digest.exit();
                }
            }
        }

        private List<Pending> finishSnapshots(long tick, StateProf.Session sp) {
            var pending = new ArrayList<Pending>(jobs.size());
            List<SnapshotResult> results;
            var pool = PlayerIndex.decisionPool();
            long start = Prof.t0();
            try {
                results = pool == null ? jobs.stream().map(SnapshotJob::compute).toList()
                        : pool.mapSnapshots(jobs, SnapshotJob::compute);
            } finally {
                Prof.lap("sys:snapshotBuild", start);
                start = Prof.t0();
                tapeBatch.commit();
                Prof.lap("sys:snapshotCommit", start);
            }
            for (int i = 0; i < jobs.size(); i++) {
                var job = jobs.get(i);
                if (job.work == null) {
                    pending.add(new Pending(job.id, job.brain, job.immediate, 0, 0, job.draws, job.navNs));
                    continue;
                }
                Brain b = job.brain;
                if (BRAINS.get(job.id) != b) continue;
                var result = results.get(i);
                if (Digest.on) Digest.resume(b, tick);
                Visibility.decisionBegin();
                long d0 = Rng.DRAWS[0];
                long nav0 = sp == null ? 0 : NavBudget.nanos();
                start = Prof.t0();
                try {
                    if (result.failure != null) throw result.failure;
                    long hostStarted = System.nanoTime();
                    job.work.commit();
                    long snapshotNs = job.elapsed + result.elapsed + System.nanoTime() - hostStarted;
                    b.profileSnapshot(snapshotNs);
                    long snapshotDraws = Digest.on ? job.snapshotDraws + Rng.DRAWS[0] - d0 : 0;
                    var preparation = Brain.healProbe == null ? null : b.prepareStagedTick(tick, snapshotNs, snapshotDraws);
                    pending.add(new Pending(job.id, b, preparation, snapshotNs, snapshotDraws,
                            job.draws + Rng.DRAWS[0] - d0,
                            job.navNs + (sp == null ? 0 : NavBudget.nanos() - nav0)));
                } catch (RuntimeException ex) {
                    if (!recover(job.id, b, ex)) BRAINS.remove(job.id, b);
                } finally {
                    Visibility.decisionEnd();
                    Digest.exit();
                    Prof.lap("sys:decisionPrepare", start);
                }
            }
            if (Prof.profile && pool != null) {
                long workerNs = 0;
                for (var result : results) workerNs += result.elapsed;
                Prof.prof("workers:snapshotTask", workerNs);
            }
            return pending;
        }
    }

    /** 每服务端 tick 一次。log：每 PERIOD tick 打一行 [brain] 汇总（InputSession.debug） */
    public static void tick(long tick, boolean log) {
        MtGuard.check("BrainSystem.tick");
        // 剖析分段（perf P3a #8）：sys:tick 是整个 BrainSystem.tick（外层），sys:* 其余各段与 Brain 里的 snapshot / brain / skill 段互不重叠
        final boolean pf = Prof.profile;
        long st = pf ? System.nanoTime() : 0, m = st;
        // 状态画像（state_profile.md）：关着时每兵只多一次局部布尔判断；兵数够自动开的门槛时才数交战的兵
        final StateProf.Session sp = StateProf.session();
        final long spStart = sp == null ? 0 : System.nanoTime();
        var activity = new TickActivity(sp);
        // B1a：先记下本 tick 结束时被观察实体的外观，兵读 t − d 帧（docs/SKILLS.md §3.7.1）
        WorldTape.record(tick);
        if (pf) m = lapAt("sys:worldTape", m);
        // 4c：有兵、且听觉开着才记声音（SoundTape 在 mixin 里每个声音都会被调到；听觉 11-12 起默认关，docs/design/hearing_off.md）
        SoundTape.listening = !BRAINS.isEmpty() && io.github.noncontextual.playerecho.brain.perception.HearingSwitch.on();
        io.github.noncontextual.playerecho.brain.perception.LosCache.beginTick(tick);
        if (pf) m = lapAt("sys:beginTick", m);
        // MT-0 预备阶段（perf_mt.md §3.1 第 1 步；brainThreads = 0 时不跑）：区块解析进 ChunkView、属性预调、预测键；只读，不改结果
        if (Mt.on) {
            fork(tick);
            if (pf) lapAt("sys:mtFork", m);
        }
        long prepNs = 0, lodNs = 0;
        var frames = !Mt.on && !BRAINS.isEmpty() ? new DecisionFrames(BRAINS.size()) : null;
        try {
            for (Iterator<Map.Entry<UUID, Brain>> it = BRAINS.entrySet().iterator(); it.hasNext(); ) {
                if (frames != null) frames.nextSoldier();
                var entry = it.next();
                Brain b = entry.getValue();
                try {
                    if (pf) m = System.nanoTime();
                    long draws = Rng.DRAWS[0];
                    BrainHost next = b.host.replacement();
                    if (next != b.host) {
                        b.replace(next);
                    }
                    BrainHost.Prep prep = b.host.prepare();
                    if (prep == BrainHost.Prep.GONE) {
                        Digest.forget(b);
                        it.remove();
                        continue;
                    }
                    if (prep == BrainHost.Prep.HOLD) {
                        continue;
                    }
                    if (pf) {
                        long n = System.nanoTime();
                        prepNs += n - m;
                        m = n;
                    }
                    if (b.skip(tick, lod)) {
                        b.host.backfill();
                        lodSkipped++;
                        if (b.attn.tier == 2) lodT1++;
                        else if (b.attn.tier == 3) lodT2++;
                        if (pf) lodNs += System.nanoTime() - m;
                        activity.record(b, true, 0);
                        continue;
                    }
                    if (Mt.on) Mt.enter(b.mt, tick);
                    long nav0 = sp == null ? 0 : NavBudget.nanos();
                    if (Digest.on) Digest.enter(b, b.host.name(), tick);
                    boolean staged = frames != null && b.host.frameDecisions();
                    Visibility.decisionBegin();
                    try {
                        if (!staged) b.tick(tick, cur, log);
                        else frames.prepare(tick, entry.getKey(), b, draws, nav0, sp);
                    } finally {
                        Visibility.decisionEnd();
                    }
                    if (staged) {
                        Digest.exit();
                        continue;
                    }
                    Mt.exit();
                    activity.committed(tick, entry.getKey(), b, draws, sp == null ? 0 : NavBudget.nanos() - nav0);
                    Digest.exit();
                } catch (RuntimeException ex) {
                    Mt.exit();
                    Digest.exit();
                    // 宿主能重建就换上新宿主继续跑（11-05 实机：一次异常就移出名单，身体在空中失控）；不能（短时间内连续出错）才注销
                    if (!recover(entry.getKey(), b, ex)) it.remove();
                }
            }
        } catch (RuntimeException | Error ex) {
            if (frames != null) frames.commitAbortedTape();
            throw ex;
        }
        if (frames != null) frames.finish(tick, activity);
        if (pf) {
            // sys:prepare 不含被 GONE / HOLD 提前移出的兵（很少）
            Prof.prof("sys:prepare", prepNs);
            Prof.prof("sys:lodBackfill", lodNs);
            // 分档检查（含在 sys:lodBackfill 与各兵决策之外的 skip 判定里）：累计 = 纳秒和，次数 = 检查次数，均值即每兵每次检查的成本
            if (tierN > 0) add(Prof.PROF, "lod:tierCheck", tierNs, tierN);
            tierNs = tierN = 0;
            // tick_profile.md §15 C：雾视距的决策内复用
            if (io.github.noncontextual.playerecho.brain.perception.Visibility.fogHits > 0) Prof.count("fog:hit", io.github.noncontextual.playerecho.brain.perception.Visibility.fogHits);
            if (io.github.noncontextual.playerecho.brain.perception.Visibility.fogMisses > 0) Prof.count("fog:miss", io.github.noncontextual.playerecho.brain.perception.Visibility.fogMisses);
            io.github.noncontextual.playerecho.brain.perception.Visibility.fogHits = io.github.noncontextual.playerecho.brain.perception.Visibility.fogMisses = 0;
            Prof.prof("sys:afterDecide", activity.afterNs);
            m = System.nanoTime();
        }
        long spNav = sp == null ? 0 : NavBudget.nanos();
        if (Digest.on) Digest.endTick(tick);
        endTick(tick, log);
        if (pf) {
            long n = System.nanoTime();
            Prof.prof("sys:endTick", n - m);
            Prof.prof("sys:tick", n - st);
        }
        StateProf.endTick(tick, sp, sp == null ? 0 : System.nanoTime() - spStart, spNav, BRAINS.size(), activity.run, activity.skip, activity.fight, activity.air);
    }

    /**
     * MT-0 fork：上一 tick 决策过的兵（预计这 tick 也决策；LOD 跳过的猜错了只是白做）由宿主把要用的区块解析进 ChunkView、预调属性，
     * 在测量样本里的再按预计输入写各内核的键（MtSense）。宿主侧抛异常只算这名兵这次没预取
     */
    private static void fork(long tick) {
        boolean predict = Mt.predicting();
        for (Brain b : BRAINS.values()) {
            if (b.mt.lastDecided != tick - 1) continue;
            try {
                b.host.mtFork(b.mt, tick, predict && Mt.sampled(tick, b.mt.salt));
            } catch (RuntimeException ex) {
                if (Prof.profile) Prof.count("mt:fork:error", 1);
            }
        }
    }

    /** docs/design/determinism.md §3：一名兵决策完写一行（需要、主技能、授予、本 tick 抽数次数 | 宿主的输入帧与目标） */
    private static void trace(Brain b, long draws) {
        StringBuilder s = new StringBuilder(96).append(b.snap.need).append(' ').append(b.snap.situation).append(' ').append(b.winner()).append(' ');
        s.append(b.grants).append(" draws=").append(draws);
        Digest.decision(s.toString(), b.host.decisionDigest());
    }

    private static long lapAt(String key, long from) {
        long now = System.nanoTime();
        Prof.prof(key, now - from);
        return now;
    }

    /** 一名兵决策完的汇总（被拒捆数、已拆出技能的授予） */
    private static void after(Brain b) {
        curUnits++;
        denied += b.denied;
        for (String id : b.grants) grants.merge(id, 1L, Long::sum);
    }

    /** 本服务端 tick 的所有兵跑完后调用一次 */
    private static void endTick(long tick, boolean log) {
        long navNs = NavBudget.takeNanos(), navNodes = NavBudget.takeExpanded();
        if (Prof.profile && curUnits > 0) Prof.count("nav:nodes/tick", navNodes);
        NavProf.flushTickCounts(Prof.profile && curUnits > 0);
        if (Prof.profile) NavProf.endTick(tick);
        if (curUnits == 0) return;
        long[] row = period[periodTicks++];
        for (int i = 0; i < cur.length; i++) row[i] = cur[i];
        row[cur.length] = Arrays.stream(cur).sum();
        row[cur.length + 1] = navNs;
        row[cur.length + 2] = navNodes * 1000;
        Arrays.fill(cur, 0);
        periodUnits += curUnits;
        curUnits = 0;
        if (periodTicks < PERIOD) return;
        if (log) ModLog.LOG.info(report(tick));
        periodTicks = periodUnits = 0;
    }

    private static String report(long tick) {
        StringBuilder sb = new StringBuilder(String.format(Locale.ROOT, "[brain] tick=%d ticks=%d unitTicks=%d | µs/tick mean/p95/max",
                tick, periodTicks, periodUnits));
        long[] col = new long[periodTicks];
        for (int p = 0; p <= PHASES.length + 2; p++) {
            long sum = 0;
            for (int t = 0; t < periodTicks; t++) {
                col[t] = period[t][p];
                sum += col[t];
            }
            Arrays.sort(col);
            String name = p < PHASES.length ? PHASES[p] : p == PHASES.length ? "total" : p == PHASES.length + 1 ? "nav" : "nodes";
            sb.append(String.format(Locale.ROOT, " %s=%.1f/%.1f/%.1f", name,
                    sum / 1e3 / periodTicks, col[(int) Math.ceil(0.95 * periodTicks) - 1] / 1e3, col[periodTicks - 1] / 1e3));
        }
        return sb.toString();
    }

    /** 自上次 reset 以来的累计：被拒捆数、LOD 跳过、已拆出技能的授予 */
    public static String summary() {
        return String.format(Locale.ROOT, "[brain] denied=%d lodSkipped=%d lodT1=%d lodT2=%d grants=%s", denied, lodSkipped, lodT1, lodT2, grants);
    }

    public static void reset() {
        denied = lodSkipped = lodT1 = lodT2 = 0;
        grants.clear();
    }
}
