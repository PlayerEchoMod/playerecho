package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.SkillClaims.Resource;
import io.github.noncontextual.playerecho.brain.core.MountRole;
import io.github.noncontextual.playerecho.brain.core.Need;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * M0 探针（brain_v3_target §5 M0 ②、§8 复审实验 4）：只在 debug 类别 m0 时开（GameTest：GTJVM=-Dplayerecho.debug=m0），
 * 生产不开。每兵每个决策 tick 记当前需要、LEGS / CARRIER / LOOK 由哪个技能持有（SkillClaims 的 holds 表）、该技能服务哪个需要（挂载角色：
 * NEED 类写需要，其余写角色种类，宿主事实写 host）；「持有者服务的需要 ≠ 当前需要」按（当前需要, 持有技能）分组计数。
 * 每 EVERY tick 与关服时打一份 [holder-probe] 汇总，打完清零。只读，不改任何行为
 */
public final class HolderProbe {
    public static final boolean ON = io.github.noncontextual.playerecho.brain.core.DebugCat.M0.on;
    public static final long EVERY = 6000;
    public static final Resource[] RESOURCES = {Resource.LEGS, Resource.CARRIER, Resource.LOOK};

    /** 兵 × 决策 tick 数 */
    private static final AtomicLong unitTicks = new AtomicLong();
    /** 每种资源：有人持有的 tick、持有者不服务当前需要的 tick */
    private static final AtomicLong[] held = counters(), mismatched = counters();
    /** "当前需要 <- 持有技能[服务]" → 各资源的不一致 tick（下标同 RESOURCES） */
    private static final Map<String, long[]> groups = new ConcurrentHashMap<>();
    private static long lastDump = Long.MIN_VALUE;

    private HolderProbe() {}

    private static AtomicLong[] counters() {
        AtomicLong[] a = new AtomicLong[RESOURCES.length];
        for (int i = 0; i < a.length; i++) a[i] = new AtomicLong();
        return a;
    }

    /**
     * 持有技能键（SkillClaims 的 holds 键，如 slot、sustain、melee）→ 它服务什么（多个挂载用 | 连）：NEED 类挂载写需要键，
     * 其余写角色种类（carrier、reflex、background……）；同一实例挂几处（锤列 Engage 平时 / 逃生）的标签都列上
     */
    public static Map<String, String> served(SkillRegistry r) {
        Map<String, TreeSet<String>> acc = new HashMap<>();
        for (SkillRegistry.Entry e : r.ordered()) {
            SkillClaims.Decl d = e.decl();
            if (d == null) continue;
            MountRole role = e.role();
            TreeSet<String> labels = acc.computeIfAbsent(d.skill(), k -> new TreeSet<>());
            if (role == null) labels.add("unmapped");
            else if (role.kind() == MountRole.Kind.NEED) for (Need n : role.needs()) labels.add(n.key());
            else labels.add(role.kind().name().toLowerCase(java.util.Locale.ROOT));
        }
        Map<String, String> out = new HashMap<>();
        acc.forEach((k, v) -> out.put(k, String.join("|", v)));
        return out;
    }

    public static void unitTick() {
        unitTicks.incrementAndGet();
    }

    /** 本 tick 资源 r 由 skill 持有，它服务 served（served() 的标签；宿主事实为 host） */
    public static void hold(Need need, Resource r, String skill, String served) {
        int i = java.util.Arrays.asList(RESOURCES).indexOf(r);
        if (i < 0 || need == null) return;
        held[i].incrementAndGet();
        for (String s : served.split("\\|")) if (s.equals(need.key())) return;
        mismatched[i].incrementAndGet();
        groups.computeIfAbsent(need.key() + " <- " + skill + "[" + served + "]", k -> new long[RESOURCES.length])[i]++;
    }

    /** 每个服务端 tick（END_SERVER_TICK）：满 EVERY tick 打一份汇总 */
    public static void tick(long serverTick) {
        if (!ON) return;
        if (lastDump == Long.MIN_VALUE) lastDump = serverTick;
        else if (serverTick - lastDump >= EVERY) {
            dump("every " + EVERY);
            lastDump = serverTick;
        }
    }

    /** 打一份 [holder-probe] 汇总并清零；没开或没数据不打 */
    public static void dump(String why) {
        if (!ON || unitTicks.get() == 0) return;
        StringBuilder head = new StringBuilder();
        for (int i = 0; i < RESOURCES.length; i++) {
            long h = held[i].get(), m = mismatched[i].get();
            head.append(' ').append(RESOURCES[i]).append(" held=").append(h).append(" mismatch=").append(m)
                    .append(String.format(java.util.Locale.ROOT, " (%.1f%%)", h == 0 ? 0 : 100.0 * m / h));
        }
        ModLog.LOG.info("[holder-probe] {} unitTicks={}{}", why, unitTicks.get(), head);
        List<Map.Entry<String, long[]>> rows = new ArrayList<>(groups.entrySet());
        rows.sort((a, b) -> Long.compare(sum(b.getValue()), sum(a.getValue())));
        for (Map.Entry<String, long[]> e : rows) {
            long[] v = e.getValue();
            ModLog.LOG.info("[holder-probe]   {} LEGS={} CARRIER={} LOOK={}", e.getKey(), v[0], v[1], v[2]);
        }
        unitTicks.set(0);
        for (int i = 0; i < RESOURCES.length; i++) {
            held[i].set(0);
            mismatched[i].set(0);
        }
        groups.clear();
    }

    private static long sum(long[] v) {
        long s = 0;
        for (long x : v) s += x;
        return s;
    }
}
