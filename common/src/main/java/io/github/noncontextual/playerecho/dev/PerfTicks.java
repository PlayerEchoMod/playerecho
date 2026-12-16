package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import io.github.noncontextual.playerecho.brain.core.Prof;

/**
 * 地图性能跑测（tools/perf/run-mapperf.ps1）：dev ticktimes 记每个服务端 tick 从 START_SERVER_TICK 最早一刻到 END_SERVER_TICK 最后一刻的纳秒
 * （含世界 tick 与所有 END 回调里的兵决策，不含 tick 间的睡眠）；mark 切阶段，stop 写 CSV 并按阶段打 p50/p95/p99/max/>50ms。
 * dev profile：开关 BrainSystem 分项剖析，dump 按耗时排序写日志一行与 CSV。
 */
public final class PerfTicks {
    private PerfTicks() {}

    private static final long SLOW_NS = 50_000_000L;
    private static boolean active;
    private static String stage = "all";
    private static long start = -1;
    private static long[] nanos = new long[4096];
    private static int[] ticks = new int[4096];
    private static final List<String> stages = new ArrayList<>();
    private static int[] stageOf = new int[4096];
    private static int size;
    /** 逐 tick 归因（尖峰是谁花的）：大脑整段墙钟（PlayerEcho 包 BrainSystem.tick）与几项剖析分项的本 tick 增量；分项要 dev profile on */
    public static long brainNanos;

    public static void recordBrainNanos(long nanos) {
        brainNanos += nanos;
    }
    private static final String[] SECTIONS = {"nav:search", "nav:moveTo", "snapshot:Soldier", "nav:trail", "nav:direct"};
    private static long[][] parts = new long[SECTIONS.length + 1][4096];
    private static final long[] lastPart = new long[SECTIONS.length];

    private static long section(String key) {
        long[] a = io.github.noncontextual.playerecho.brain.core.Prof.PROF.get(key);
        return a == null ? 0 : a[0];
    }

    public static void register() {
        Hooks.TICK_START.register(Hooks.Phase.FIRST, s -> {
            if (active) {
                start = System.nanoTime();
                brainNanos = 0;
                for (int k = 0; k < SECTIONS.length; k++) lastPart[k] = section(SECTIONS[k]);
            }
        });
        Hooks.TICK_END.register(Hooks.Phase.LAST, s -> {
            if (!active || start < 0) return;
            long ns = System.nanoTime() - start;
            start = -1;
            if (size == nanos.length) {
                nanos = Arrays.copyOf(nanos, size * 2);
                ticks = Arrays.copyOf(ticks, size * 2);
                stageOf = Arrays.copyOf(stageOf, size * 2);
                for (int k = 0; k < parts.length; k++) parts[k] = Arrays.copyOf(parts[k], size * 2);
            }
            parts[0][size] = brainNanos;
            for (int k = 0; k < SECTIONS.length; k++) parts[k + 1][size] = section(SECTIONS[k]) - lastPart[k];
            nanos[size] = ns;
            ticks[size] = s.getTickCount();
            stageOf[size] = stages.indexOf(stage);
            size++;
        });
    }

    static String start() {
        size = 0;
        stages.clear();
        stage = "all";
        stages.add(stage);
        start = -1;
        active = true;
        return "[perf] ticktimes start";
    }

    public static String mark(String label) {
        if (!active) return "[perf] ticktimes 没在记（先 start）";
        stage = label;
        if (!stages.contains(label)) stages.add(label);
        return "[perf] ticktimes 阶段 = " + label;
    }

    static String stop(MinecraftServer server) {
        if (!active) return "[perf] ticktimes 没在记";
        active = false;
        start = -1;
        List<String> csv = new ArrayList<>(size + 1);
        csv.add("tick,stage,nanos,brain," + String.join(",", SECTIONS));
        for (int i = 0; i < size; i++) {
            StringBuilder r = new StringBuilder().append(ticks[i]).append(',').append(stages.get(stageOf[i])).append(',').append(nanos[i]);
            for (long[] part : parts) r.append(',').append(part[i]);
            csv.add(r.toString());
        }
        Path out = server.getServerDirectory().resolve("perf_ticktimes.csv");
        String err = write(out, csv);
        Map<String, long[]> by = new LinkedHashMap<>();
        for (String st : stages) {
            int n = 0;
            for (int i = 0; i < size; i++) if (stages.get(stageOf[i]).equals(st)) n++;
            if (n == 0) continue;
            long[] a = new long[n];
            int k = 0;
            for (int i = 0; i < size; i++) if (stages.get(stageOf[i]).equals(st)) a[k++] = nanos[i];
            by.put(st, a);
        }
        by.put("total", Arrays.copyOf(nanos, size));
        StringBuilder b = new StringBuilder("[perf] ticktimes ").append(size).append(" ticks -> ").append(out.toAbsolutePath());
        if (err != null) b.append("（写 CSV 失败：").append(err).append("）");
        for (Map.Entry<String, long[]> e : by.entrySet()) {
            long[] a = e.getValue();
            if (a.length == 0) continue;
            Arrays.sort(a);
            long slow = Arrays.stream(a).filter(v -> v > SLOW_NS).count();
            b.append(String.format(Locale.ROOT, " | %s n=%d p50=%.2fms p95=%.2fms p99=%.2fms max=%.2fms mean=%.2fms >50ms=%d",
                    e.getKey(), a.length, ms(pct(a, 0.50)), ms(pct(a, 0.95)), ms(pct(a, 0.99)), ms(a[a.length - 1]),
                    ms(Arrays.stream(a).sum() / a.length), slow));
        }
        String msg = b.toString();
        ModLog.LOG.info(msg);
        return msg;
    }

    public static String profile(boolean on) {
        if (on) {
            Prof.PROF.clear();
            Prof.COUNTS.clear();
            io.github.noncontextual.playerecho.brain.control.nav.NavProf.clear();
        }
        Prof.profile = on;
        return "[perf] brain profile " + (on ? "on（已清零）" : "off");
    }

    public static String dump(MinecraftServer server, String label) {
        List<Map.Entry<String, long[]>> rows = new ArrayList<>();
        Prof.PROF.forEach((k, v) -> rows.add(Map.entry(k, v.clone())));
        rows.sort((x, y) -> Long.compare(y.getValue()[0], x.getValue()[0]));
        List<String> csv = new ArrayList<>(rows.size() + 1);
        csv.add("section,nanos,calls");
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, long[]> e : rows) {
            csv.add(e.getKey() + "," + e.getValue()[0] + "," + e.getValue()[1]);
            b.append(String.format(Locale.ROOT, " | %s %.1fms/%d", e.getKey(), ms(e.getValue()[0]), e.getValue()[1]));
        }
        Path out = server.getServerDirectory().resolve(label == null ? "perf_profile.csv" : "perf_profile_" + label + ".csv");
        String err = write(out, csv);
        // P4-0 计数器（perf_p4.md §4）：键 累计/次数=均值，放在分段前面；另写 perf_counters_<label>.csv
        List<Map.Entry<String, long[]>> counts = new ArrayList<>();
        Prof.COUNTS.forEach((k, v) -> counts.add(Map.entry(k, v.clone())));
        counts.sort(Map.Entry.comparingByKey());
        StringBuilder c = new StringBuilder();
        List<String> ccsv = new ArrayList<>(counts.size() + 1);
        ccsv.add("counter,sum,samples");
        for (Map.Entry<String, long[]> e : counts) {
            long sum = e.getValue()[0], n = e.getValue()[1];
            ccsv.add(e.getKey() + "," + sum + "," + n);
            c.append(String.format(Locale.ROOT, " | %s %d/%d=%.2f", e.getKey(), sum, n, n == 0 ? 0.0 : (double) sum / n));
        }
        if (!counts.isEmpty()) {
            String cerr = write(server.getServerDirectory().resolve(label == null ? "perf_counters.csv" : "perf_counters_" + label + ".csv"), ccsv);
            if (err == null) err = cerr;
        }
        String msg = "[perf] brain profile dump " + (label == null ? "" : label + " ") + rows.size() + " sections -> " + out.toAbsolutePath()
                + (err == null ? "" : "（写 CSV 失败：" + err + "）") + (counts.isEmpty() ? "" : " || counters" + c + " ||") + b;
        ModLog.LOG.info(msg);
        return "[perf] brain profile dump " + rows.size() + " sections -> " + out.getFileName() + (err == null ? "" : "（写 CSV 失败）");
    }

    private static String write(Path out, List<String> lines) {
        try {
            Files.write(out, lines, StandardCharsets.UTF_8);
            return null;
        } catch (IOException e) {
            ModLog.LOG.warn("[perf] write {} failed", out, e);
            return e.getMessage();
        }
    }

    private static long pct(long[] sorted, double q) {
        int i = (int) Math.ceil(q * sorted.length) - 1;
        return sorted[Math.max(0, Math.min(sorted.length - 1, i))];
    }

    private static double ms(long ns) {
        return ns / 1e6;
    }
}
