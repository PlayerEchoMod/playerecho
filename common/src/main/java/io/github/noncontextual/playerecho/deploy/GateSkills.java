package io.github.noncontextual.playerecho.deploy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 门技能（ontology §9）：一支军队的出兵节奏，纯模型。时钟由调用方按 tick 给，世界只经 View 读各行在场 / 待命人数与突袭门的使用次数；
 * 返回要做的动作，由 boss/GateSkillRunner 执行。Bot 首领的军队每行剩余数有限（§9.1），真人首领自动化的军队无限、只有设了维持在场数的行参与（§9.4）。
 * 节奏参数全服统一（protocols_1217 §3）
 */
public final class GateSkills {
    public static final int REFILL_INTERVAL = 2400, RAID_COOLDOWN = 1200, RAID_BATCH_CAP = 18, RAID_BATCHES = 2,
            ANTI_AIR_OPEN = 200, ANTI_AIR_COOLDOWN = 200, RAID_MAX_GATES = 32;
    public static final double OVERFLOW = 1.5;
    public static final long INFINITE = Long.MAX_VALUE / 4;

    private GateSkills() {}

    public enum Skill {
        REFILL("refill"), POP_WAVE("popWave"), RAID("raid"), ANTI_AIR("antiAir");

        public final String key;

        Skill(String key) { this.key = key; }

        public static Skill of(String key) {
            for (Skill s : values()) if (s.key.equals(key)) return s;
            return null;
        }
    }

    public enum Deploy {
        SURGE, PAIRS;

        public static Deploy of(String key) {
            return "pairs".equals(key) ? PAIRS : SURGE;
        }

        public String key() { return name().toLowerCase(Locale.ROOT); }
    }

    /** 军队文件的 gateSkills（use / deploy / gates） */
    public record Config(Set<Skill> use, Deploy deploy, int gates) {
        public static final Config NONE = new Config(Set.of(), Deploy.SURGE, 6);

        public Config {
            use = use.isEmpty() ? Set.of() : Collections.unmodifiableSet(EnumSet.copyOf(use));
            gates = Math.clamp(gates, 1, 128);
        }

        public boolean uses(Skill s) { return use.contains(s); }

        /** 召唤时只生成在场 + 待命目标，其余留在剩余数里由维持补兵现生成（§9.1） */
        public boolean stages() { return uses(Skill.REFILL) || uses(Skill.POP_WAVE); }

        public static Config of(List<String> use, String deploy, int gates) {
            Set<Skill> set = EnumSet.noneOf(Skill.class);
            for (String k : use) if (Skill.of(k) != null) set.add(Skill.of(k));
            return new Config(set, Deploy.of(deploy), gates);
        }
    }

    /**
     * 编制的一个位置行：count = 总数（运行时剩余数的初值），field = 维持在场数，staged = 维持待命数覆盖（null = §9.4 公式）；
     * cap = 同时最多几名（在场 + 待命）：固定昵称的 Bot 只有 1 个名字，真人首领的无限军队也不能多要
     */
    public record RowDef(String id, int count, int field, Integer staged, int cap) {
        public RowDef(String id, int count, int field, Integer staged) {
            this(id, count, field, staged, Integer.MAX_VALUE);
        }
    }

    /** §9.4：待命目标 = min(剩余 − 在场, ⌈1.5 × 维持在场⌉ − 在场)，下限 0；override = 预设写的维持待命数（仍受剩余约束） */
    public static int stagedTarget(long remaining, int field, int maintain, Integer override) {
        long room = remaining - field;
        long want = override != null ? override : (long) Math.ceil(OVERFLOW * maintain) - field;
        return (int) Math.max(0, Math.min(room, want));
    }

    /** 召唤时一行生成多少：在场取维持数（不超过剩余），再加满在场后的待命目标 */
    public static int initial(int count, int maintain, Integer override) {
        int field = Math.min(count, maintain);
        return field + stagedTarget(count, field, maintain, override);
    }

    /** 补兵与图腾弹出波开几座：两人一座，不超过军队文件的 gates */
    public static int waveGates(int most, int bots) {
        return Math.clamp((bots + 1) / 2, 1, Math.max(1, most));
    }

    // GROUP1226
    public static final double RAID_SPREAD = 0.3, RAID_AIR = 0.35;

    /** 突袭每批开几座：两人一座，上下浮动 RAID_SPREAD（roll 0–1）；1–RAID_MAX_GATES */
    public static int raidGates(int travellers, double roll) {
        return Math.clamp(Math.round((travellers + 1) / 2 * (1 - RAID_SPREAD + 2 * RAID_SPREAD * roll)), 1, RAID_MAX_GATES);
    }

    /** 世界此刻：各行在场（生存、活着、不在待命）与待命（含已排队待生成的）人数，突袭门批次被 Bot 用过几次 */
    public interface View {
        int field(String row);

        int staged(String row);

        default int raidUses(int batch) { return 0; }
    }

    public sealed interface Action {
        /** 现生成 n 名进待命（名字、皮肤、熟练度此时才抽） */
        record Stage(String row, int n) implements Action {}

        /** 从待命出门：行 → 人数；pop = 图腾弹出波 */
        record Wave(Map<String, Integer> rows, boolean pop) implements Action {}

        /** 突袭：两批门（Bot 一侧 a、目标一侧 b），不出兵 */
        record Raid(int a, int b) implements Action {}

        record CloseRaid(int batch) implements Action {}

        /** 防空门：一座，不出兵，ANTI_AIR_OPEN tick 后由 CloseAntiAir 关 */
        record AntiAir(int gate) implements Action {}

        record CloseAntiAir(int gate) implements Action {}

        /** 首领死亡：这一行的待命全部退场（不算阵亡） */
        record Exit(String row, int n) implements Action {}

        /** 首领已死、各行剩余都到 0：军队消失 */
        record Disband() implements Action {}
    }

    public static final class Row {
        public final String id;
        /** 维持在场数；−1 = 这一行不参与维持补兵（真人首领没设的行） */
        final int maintain;
        final Integer staged;
        final int cap;
        /** 编制这一行的总数（模板 count）；剩余 = 总数 − 阵亡，首领死后冻结为在场人数 */
        final long total;
        long remaining;

        Row(String id, int maintain, Integer staged, long remaining, int cap) {
            this.id = id;
            this.maintain = maintain;
            this.staged = staged;
            this.remaining = remaining;
            this.total = remaining;
            this.cap = cap;
        }

        boolean active() { return maintain >= 0; }
    }

    public static final class Army {
        final Config config;
        final Map<String, Row> rows = new LinkedHashMap<>();
        private boolean leaderAlive = true, disbanded, finite;
        private int refillAt, raidAt, antiAirAt, nextBatch = 1, nextGate = 1;
        /** 开着的突袭批次 → 开的 tick，按开的先后 */
        private final Map<Integer, Integer> raids = new LinkedHashMap<>();
        private final Map<Integer, Integer> antiAirClose = new LinkedHashMap<>();

        private Army(Config config, int now) {
            this.config = config;
            refillAt = now + REFILL_INTERVAL;
        }

        /** Bot 首领：剩余数初值取总数 count，维持在场取 field */
        public static Army bot(Config config, List<RowDef> defs, int now) {
            Army a = new Army(config, now);
            a.finite = true;
            a.join(defs);
            return a;
        }

        /** 同一支军队的另一份编制（一次召唤的第二队起，§9：门技能状态按军队一份）：行并进来，行号由调用方保证不重 */
        public void join(List<RowDef> defs) {
            for (RowDef d : defs) rows.put(d.id(), new Row(d.id(), Math.min(d.field(), d.count()), d.staged(), d.count(), d.cap()));
        }

        /** 各行同时最多几名（RowDef.cap）；没写的行不限 */
        private final Map<String, Integer> caps = new LinkedHashMap<>();

        /** 真人首领自动化：剩余无限，maintain = 行 → 维持在场数（没设的行不写） */
        public static Army human(Config config, Map<String, Integer> maintain, int now) {
            return human(config, maintain, Map.of(), now);
        }

        /** caps = 行 → 同时最多几名（固定昵称行 1） */
        public static Army human(Config config, Map<String, Integer> maintain, Map<String, Integer> caps, int now) {
            Army a = new Army(config, now);
            a.caps.putAll(caps);
            a.maintain(maintain);
            return a;
        }

        /** 真人首领改了维持在场数：行按新表重建，剩余仍无限；有限军队（接手 Bot 首领的）不动 */
        public void maintain(Map<String, Integer> maintain) {
            if (finite) return;
            rows.clear();
            maintain.forEach((id, m) -> rows.put(id, new Row(id, Math.max(0, m), null, INFINITE, caps.getOrDefault(id, Integer.MAX_VALUE))));
        }

        public Config config() { return config; }

        public boolean finite() { return finite; }

        public boolean leaderAlive() { return leaderAlive; }

        public boolean disbanded() { return disbanded; }

        /** 运行时剩余（总数 − 阵亡；首领死后冻结为在场人数，之后只减）；真人首领的军队 = INFINITE */
        public long remaining(String row) {
            Row r = rows.get(row);
            return r == null ? 0 : r.remaining;
        }

        /** 这一行编制写的总数（count） */
        public long total(String row) {
            Row r = rows.get(row);
            return r == null ? 0 : r.total;
        }

        public int maintain(String row) {
            Row r = rows.get(row);
            return r == null ? -1 : r.maintain;
        }

        public List<String> rowIds() { return List.copyOf(rows.keySet()); }

        public int openRaids() { return raids.size(); }

        public int refillAt() { return refillAt; }

        /** 在场兵阵亡：剩余减 1（待命退场不走这里） */
        public void died(String row) {
            Row r = rows.get(row);
            if (r != null && r.remaining > 0 && r.remaining < INFINITE) r.remaining--;
        }

        /** 到点的防空门：调用方每 tick 问一次，按时关（不等名册扫描） */
        public List<Action> closeDue(int now) {
            if (antiAirClose.isEmpty()) return List.of();
            List<Action> out = new ArrayList<>();
            for (var e : List.copyOf(antiAirClose.entrySet()))
                if (now >= e.getValue()) {
                    antiAirClose.remove(e.getKey());
                    out.add(new Action.CloseAntiAir(e.getKey()));
                }
            return out;
        }

        /** 每 tick：首领活着时补待命、到间隔开补兵波；到点的防空门关掉；首领已死且剩余全为 0 时军队消失 */
        public List<Action> tick(int now, View v) {
            List<Action> out = new ArrayList<>(closeDue(now));
            if (disbanded) return out;
            if (!leaderAlive) {
                if (rows.values().stream().allMatch(r -> r.remaining <= 0)) {
                    disbanded = true;
                    out.add(new Action.Disband());
                }
                return out;
            }
            if (config.uses(Skill.REFILL) && now >= refillAt) {
                refillAt = now + REFILL_INTERVAL;
                Map<String, Integer> wave = new LinkedHashMap<>();
                for (Row r : rows.values()) {
                    if (!r.active()) continue;
                    int n = Math.min(r.maintain - v.field(r.id), v.staged(r.id));
                    if (n > 0) wave.put(r.id, n);
                }
                if (!wave.isEmpty()) out.add(new Action.Wave(Map.copyOf(wave), false));
            }
            // §9.1：Bot 首领的军队每行都维持待命（与门技能无关，总数里其余的是剩余数，用到时现生成）；真人首领只在补兵 / 弹出波要从待命出时维持
            if (finite || config.stages())
                for (Row r : rows.values()) {
                    if (!r.active()) continue;
                    int field = v.field(r.id), staged = v.staged(r.id);
                    int want = Math.min(stagedTarget(r.remaining, field, r.maintain, r.staged), r.cap - field) - staged;
                    // 待命 + 在场 ≤ 剩余：已在场的不会被挤掉，只是不再补
                    if (want > 0) out.add(new Action.Stage(r.id, want));
                }
            return out;
        }

        /** 首领用掉图腾：刷新维持补兵的冷却，立刻补到维持在场的 150%（从待命出，不现生成） */
        public List<Action> popWave(int now, View v) {
            if (!leaderAlive || disbanded || !config.uses(Skill.POP_WAVE)) return List.of();
            refillAt = now + REFILL_INTERVAL;
            Map<String, Integer> wave = new LinkedHashMap<>();
            for (Row r : rows.values()) {
                if (!r.active()) continue;
                int n = Math.min((int) Math.ceil(OVERFLOW * r.maintain) - v.field(r.id), v.staged(r.id));
                if (n > 0) wave.put(r.id, n);
            }
            return wave.isEmpty() ? List.of() : List.of(new Action.Wave(Map.copyOf(wave), true));
        }

        /** 突袭：冷却好了就开两批门；独立批次已到上限时先关被使用次数最少的（同次数关先开的） */
        public List<Action> raid(int now, View v) {
            if (!leaderAlive || disbanded || !config.uses(Skill.RAID) || now < raidAt) return List.of();
            List<Action> out = new ArrayList<>();
            while (raids.size() + RAID_BATCHES > RAID_BATCH_CAP) {
                Integer least = null;
                for (int id : raids.keySet()) if (least == null || v.raidUses(id) < v.raidUses(least)) least = id;
                raids.remove(least);
                out.add(new Action.CloseRaid(least));
            }
            int a = nextBatch++, b = nextBatch++;
            raids.put(a, now);
            raids.put(b, now);
            raidAt = now + RAID_COOLDOWN;
            out.add(new Action.Raid(a, b));
            return out;
        }

        /** 这一 tick 之前不突袭（测试与调试用：只看别的门技能时） */
        public void holdRaid(int until) {
            raidAt = Math.max(raidAt, until);
        }

        /** 突袭门那一批已经没了（开不出来、被拆）：腾出批次 */
        public void raidGone(int batch) {
            raids.remove(batch);
        }

        /** 防空门：不出 Bot、不占批次上限；开 ANTI_AIR_OPEN 后关，关后再冷却 ANTI_AIR_COOLDOWN */
        public List<Action> antiAir(int now) {
            if (!leaderAlive || disbanded || !config.uses(Skill.ANTI_AIR) || now < antiAirAt) return List.of();
            int id = nextGate++;
            antiAirClose.put(id, now + ANTI_AIR_OPEN);
            antiAirAt = now + ANTI_AIR_OPEN + ANTI_AIR_COOLDOWN;
            return List.of(new Action.AntiAir(id));
        }

        /** 首领死亡：待命全部退场，剩余改为此刻在场人数；之后只减不增（有限军队）。真人首领的无限军队只停下自动化 */
        public List<Action> leaderDied(View v) {
            if (!leaderAlive) return List.of();
            leaderAlive = false;
            List<Action> out = new ArrayList<>();
            for (Row r : rows.values()) {
                int staged = v.staged(r.id);
                if (staged > 0) out.add(new Action.Exit(r.id, staged));
                if (finite) r.remaining = Math.min(r.remaining, v.field(r.id));
            }
            return out;
        }

        /** 有人接过信物（真人捡起 Bot 首领掉的信物）：门技能恢复，剩余数照旧只减不增 */
        public void takenOver(int now) {
            if (disbanded) return;
            leaderAlive = true;
            refillAt = now + REFILL_INTERVAL;
        }
    }
}
