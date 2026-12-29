package io.github.noncontextual.playerecho.brain.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * docs/design/brain_model.md §9，docs/design/utility_1206.md §U1
 */
public final class NeedLayer {
    private static final Need[] NEEDS = Need.values();
    private static final String[] OFFSET = new String[NEEDS.length];

    static {
        for (Need n : NEEDS) OFFSET[n.ordinal()] = "need." + n.key() + ".offset";
    }

    @FunctionalInterface
    private interface Curve {
        double at(double x);
    }

    /** needs.json 解析结果（只读） */
    public static final class Table {
        final double[] base = new double[NEEDS.length];
        /** [标签下标][需要序号] */
        final double[][] weight = new double[SituationTags.TABLE.size()][NEEDS.length];
        final Curve[][] curves = new Curve[SituationTags.TABLE.size()][];
        boolean hasCurves;
        /** 每个需要的前提（标签位集，任一成立即可；0 = 恒成立） */
        final long[] requires = new long[NEEDS.length];
        /** 有估值就能参选的需要（needs.json valued）；requires 是另外的事实前提，和估值任一成立即可 */
        final boolean[] valued = new boolean[NEEDS.length];
        /** 不可行的冷却（tick，N2 实施细则）；needs.json 缺这个键时用 DEFAULT_INFEASIBLE_COOLDOWN */
        int infeasibleCooldown = DEFAULT_INFEASIBLE_COOLDOWN;
        /** 近似平手带（生命点，needs.json tieBand）：期望血量差比最优低不超过它的做法算平手，偏好只在这些里挑；缺键为 1 */
        double tieBand = 1;
        /** 偏好的使用代价上限（生命点，needs.json prefCost）：见 WeightedChoice.prefCost；缺键为 0 */
        double prefCost;

        private static volatile Table resource;

        /** classpath 上的 /fakesoldiers/needs.json，首次用到时读一次 */
        public static Table get() {
            Table t = resource;
            if (t != null) return t;
            synchronized (Table.class) {
                if (resource != null) return resource;
                try (InputStream in = NeedLayer.class.getResourceAsStream("/fakesoldiers/needs.json")) {
                    if (in == null) throw new IllegalStateException("needs.json missing");
                    return resource = parse(JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject());
                } catch (java.io.IOException e) {
                    throw new IllegalStateException("needs.json unreadable", e);
                }
            }
        }

        public static Table parse(JsonObject o) {
            Table t = new Table();
            if (o.has("infeasibleCooldown")) t.infeasibleCooldown = (int) Math.round(number(o.get("infeasibleCooldown"), "infeasibleCooldown"));
            if (t.infeasibleCooldown < 0) throw new IllegalArgumentException("needs.json: infeasibleCooldown must be >= 0");
            if (o.has("tieBand")) t.tieBand = number(o.get("tieBand"), "tieBand");
            if (t.tieBand < 0) throw new IllegalArgumentException("needs.json: tieBand must be >= 0");
            if (o.has("prefCost")) t.prefCost = number(o.get("prefCost"), "prefCost");
            if (t.prefCost < 0) throw new IllegalArgumentException("needs.json: prefCost must be >= 0");
            JsonObject needs = o.getAsJsonObject("needs");
            if (needs == null) throw new IllegalArgumentException("needs.json: needs missing");
            boolean[] seen = new boolean[NEEDS.length];
            for (Map.Entry<String, JsonElement> e : needs.entrySet()) {
                Need n = Need.of(e.getKey());
                JsonObject def = e.getValue().getAsJsonObject();
                seen[n.ordinal()] = true;
                t.base[n.ordinal()] = number(def.get("base"), "needs." + n.key() + ".base");
                if (def.has("requires")) for (JsonElement r : def.getAsJsonArray("requires")) t.requires[n.ordinal()] |= 1L << tag(r.getAsString());
                t.valued[n.ordinal()] = def.has("valued") && def.get("valued").getAsBoolean();
            }
            for (Need n : NEEDS) if (!seen[n.ordinal()]) throw new IllegalArgumentException("needs.json: need " + n.key() + " missing");
            JsonObject weights = o.getAsJsonObject("weights");
            if (weights != null) for (Map.Entry<String, JsonElement> row : weights.entrySet()) {
                int i = tag(row.getKey());
                for (Map.Entry<String, JsonElement> cell : row.getValue().getAsJsonObject().entrySet()) {
                    int n = Need.of(cell.getKey()).ordinal();
                    String where = "weights." + row.getKey() + "." + cell.getKey();
                    JsonElement value = cell.getValue();
                    if (value.isJsonObject() && value.getAsJsonObject().has("curve")) {
                        if (t.curves[i] == null) t.curves[i] = new Curve[NEEDS.length];
                        t.curves[i][n] = curve(value.getAsJsonObject(), where);
                        t.hasCurves = true;
                    } else t.weight[i][n] = number(value, where);
                }
            }
            return t;
        }

        private static int tag(String id) {
            int i = SituationTags.index(id);
            if (i < 0) throw new IllegalArgumentException("needs.json: unknown situation tag " + id);
            return i;
        }

        private static Curve curve(JsonObject o, String where) {
            JsonElement type = o.get("curve");
            if (!type.isJsonPrimitive() || !type.getAsJsonPrimitive().isString())
                throw new IllegalArgumentException("needs.json: " + where + ".curve must be a string");
            return switch (type.getAsString()) {
                case "linear" -> {
                    double x0 = number(o.get("x0"), where + ".x0"), x1 = number(o.get("x1"), where + ".x1");
                    double y0 = number(o.get("y0"), where + ".y0"), y1 = number(o.get("y1"), where + ".y1");
                    if (x0 == x1) throw new IllegalArgumentException("needs.json: " + where + " requires distinct x0 and x1");
                    yield x -> {
                        double t = (x - x0) / (x1 - x0);
                        if (t <= 0) return y0;
                        if (t >= 1) return y1;
                        return (1 - t) * y0 + t * y1;
                    };
                }
                case "logistic" -> {
                    double midpoint = number(o.get("midpoint"), where + ".midpoint");
                    double slope = number(o.get("slope"), where + ".slope");
                    double max = number(o.get("max"), where + ".max");
                    yield x -> max / (1 + Math.exp(-slope * (x - midpoint)));
                }
                default -> throw new IllegalArgumentException("needs.json: " + where + ".curve unknown: " + type);
            };
        }

        /** 数，或 {value, status, evidence} 叶子 */
        private static double number(JsonElement e, String where) {
            if (e != null && e.isJsonObject()) e = e.getAsJsonObject().get("value");
            if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException("needs.json: " + where + " must be a number");
            double v = e.getAsDouble();
            if (!Double.isFinite(v)) throw new IllegalArgumentException("needs.json: " + where + " not finite");
            return v;
        }

        public double tieBand() {
            return tieBand;
        }

        public double prefCost() {
            return prefCost;
        }

        public int infeasibleCooldown() {
            return infeasibleCooldown;
        }
    }

    /** needs.json 没写 infeasibleCooldown 时的冷却 */
    public static final int DEFAULT_INFEASIBLE_COOLDOWN = 20;
    /** 可行的结果缓存几 tick（N2 实施细则） */
    public static final int FEASIBLE_CACHE = 4;

    /** 可行性（brain_model §10 第 1 条）：这个需要现在有没有服务它的挂载做得了；null = 可行，否则 = 不可行的原因 */
    @FunctionalInterface
    public interface Feasibility {
        String infeasible(Need n);

        /**
         * 紧接着一次判不可行的 infeasible(n) 调用：技能报的「何时再可行」（tick，v3.1 §2.4 M1-c）；不可行缓存到这一 tick，
         * 不按固定 infeasibleCooldown。≤ 当前 tick（默认 -1）= 不知道，用固定冷却
         */
        default long againAt(Need n) {
            return -1;
        }
    }

    /** 本 tick 切换的原因（N3 §2.3 need_transitions 的 cause）：旧需要前提失效 / 被判不可行 / 被急迫度超过（含承诺锁） */
    public enum Cause {
        SATISFIED, INFEASIBLE, OUTRANKED;

        private final String key = name().toLowerCase(java.util.Locale.ROOT);

        public static Cause of(String key) {
            for (Cause c : values()) if (c.key.equals(key)) return c;
            throw new IllegalArgumentException("unknown cause " + key);
        }
    }

    /**
     * 致死预测（brain_model §5 第 1 行；brain_v3_target §2.4）：切到避险时不计承诺。反射不在这里——反射车道不进需要竞争
     * （REFLEX 挂载不受门控，承诺不计入锁，Brain.lock）
     */
    private static final long VOID = 1L << SituationTags.index("voidOrLethalFall");
    private static final long TRAPPED = 1L << SituationTags.index("trapped");

    /**
     * 交战姿态与移动命令对需要的限制（stance_v3 §2 §3，作者 11-07）：停火 = 不躲不撤（避险只在预测致死 / 被困时成立；回血 = 吃喝 / 图腾照常）；
     * 坚守原地 = 不逃（避险只在预测致死时成立）、不补给（要走去拿）；被推离站点时也不打，只执行命令走回去
     */
    public static boolean postureAllows(Need n, long tags, boolean ceasefire, boolean stand, boolean standAway) {
        if (n == Need.AVOID && (ceasefire && (tags & (VOID | TRAPPED)) == 0 || stand && (tags & VOID) == 0)) return false;
        if (stand && n == Need.SUPPLY) return false;
        return !(standAway && n == Need.FIGHT);
    }

    private final Table table;
    /** 不许切入的行（need_transitions.json fate = deny，fix-designs B3）：当前需要下 when 成立时 to 不参选 */
    private final NeedTransitions transitions = NeedTransitions.get();
    /** 每个需要读的情境位：前提 ∪ 权重非零的标签（不可行缓存的失效键） */
    private final long[] relevant = new long[NEEDS.length];
    private Need current, previous;
    private Cause cause;
    private long since;
    private long lastDwell = -1;
    /** 本 tick 被可行性压成 0 的需要 */
    private final boolean[] zeroed = new boolean[NEEDS.length];
    /** 可行性缓存：结果有效到哪个 tick（不含），可行与否，不可行的原因（失败记忆） */
    private final long[] feasibleUntil = new long[NEEDS.length];
    private final boolean[] feasible = new boolean[NEEDS.length];
    private final String[] infeasibleReason = new String[NEEDS.length];
    /**
     * 不可行缓存的失效键（fix-designs D1）：判不可行那一刻该需要的情境位、快捷栏 + 副手物品签名、当前目标 id、整点血量；冷却内任一变了就重问，
     * 不变才沿用冷却（改前局面变了也要等满冷却：网、无道具拉开、补给回血顺序都栽在这）
     */
    private final long[] keyTags = new long[NEEDS.length], keyItems = new long[NEEDS.length];
    private final int[] keyTarget = new int[NEEDS.length], keyHp = new int[NEEDS.length];
    private boolean vehicle, mountedFire;
    private final boolean[] keyGround = new boolean[NEEDS.length];

    public NeedLayer() {
        this(Table.get());
    }

    public NeedLayer(Table table) {
        this.table = table;
        for (int n = 0; n < NEEDS.length; n++) {
            relevant[n] = table.requires[n];
            for (int i = 0; i < table.weight.length; i++)
                if (table.weight[i][n] != 0 || table.curves[i] != null && table.curves[i][n] != null) relevant[n] |= 1L << i;
        }
    }

    /**
     * 求本 tick 的标签、急迫度与当前需要，写进 s.needTags / s.needUrgency（前提不成立为 -∞）/ s.need。
     * h = 本兵习惯（need.&lt;id&gt;.offset；null = 偏移 0）
     */
    public Need update(Snapshot s, SituationTags.Context c, HabitNumbers h, long tick) {
        return update(s, c, h, tick, null);
    }

    /**
     * 同上；f ≠ null 时（N2 门控开）有效急迫度 = 急迫度 × 可行：只对按急迫度排进前二的需要问 f，可行缓存 FEASIBLE_CACHE tick，
     * 不可行记下原因并冷却到 f.againAt 报的 tick（没报则 infeasibleCooldown tick；冷却内局面键——该需要的情境位、快捷栏 / 副手物品、当前目标、整点血量——不变就不再问、按不可行算，变了即重问）。f = null 与 N1 完全相同
     */
    public Need update(Snapshot s, SituationTags.Context c, HabitNumbers h, long tick, Feasibility f) {
        return update(s, c, h, tick, f, 0);
    }

    /**
     * N3 §2.2，utility_1206 §U1.3。lock 为运行中技能报的最大承诺。
     */
    public Need update(Snapshot s, SituationTags.Context c, HabitNumbers h, long tick, Feasibility f, double lock) {
        long tags = SituationTags.eval(s, c);
        score(table, transitions, current, tags, s.situationState.values(), s.needValue, s.ceasefire, s.stand, s.standAway, h, null, s.needUrgency);
        rank(s.needValue, tags, s.needUrgency);
        return resolve(s, tick, f, lock, tags, s.needValue);
    }

    /** docs/design/perf_parallel_decide.md P02, S09 */
    public Scoring prepare(Snapshot s, SituationTags.Context c, HabitNumbers h) {
        long tags = SituationTags.eval(s, c);
        double[] bases = new double[NEEDS.length];
        for (int n = 0; n < NEEDS.length; n++) bases[n] = base(table, h, n);
        double[] values = table.hasCurves ? s.situationState.values().clone() : null;
        return new Scoring(table, transitions, current, tags, values, s.ceasefire, s.stand, s.standAway, bases, s.needValue.clone());
    }

    public static final class Scoring {
        private final Table table;
        private final NeedTransitions transitions;
        private final Need current;
        private final long tags;
        private final double[] values;
        private final boolean ceasefire, stand, standAway;
        private final double[] bases, value;

        private Scoring(Table table, NeedTransitions transitions, Need current, long tags, double[] values, boolean ceasefire,
                        boolean stand, boolean standAway, double[] bases, double[] value) {
            this.table = table;
            this.transitions = transitions;
            this.current = current;
            this.tags = tags;
            this.values = values;
            this.ceasefire = ceasefire;
            this.stand = stand;
            this.standAway = standAway;
            this.bases = bases;
            this.value = value;
        }

        public Scores compute() {
            double[] urgency = new double[NEEDS.length];
            score(table, transitions, current, tags, values, value, ceasefire, stand, standAway, null, bases, urgency);
            rank(value, tags, urgency);
            return new Scores(tags, urgency, value);
        }
    }

    public static final class Scores {
        private final long tags;
        private final double[] urgency, value;

        private Scores(long tags, double[] urgency, double[] value) {
            this.tags = tags;
            this.urgency = urgency;
            this.value = value;
        }
    }

    public Need finish(Snapshot s, long tick, Feasibility f, double lock, Scores scores) {
        System.arraycopy(scores.urgency, 0, s.needUrgency, 0, NEEDS.length);
        return resolve(s, tick, f, lock, scores.tags, scores.value);
    }

    private static double base(Table table, HabitNumbers h, int n) {
        return table.base[n] + (h == null ? 0 : h.num(OFFSET[n], 0));
    }

    static void score(Table table, NeedTransitions transitions, Need current, long tags, double[] values, double[] worth,
                              boolean ceasefire, boolean stand, boolean standAway, HabitNumbers h, double[] bases, double[] u) {
        for (int n = 0; n < NEEDS.length; n++) {
            if (!open(table, n, tags, worth, current) || !postureAllows(NEEDS[n], tags, ceasefire, stand, standAway)
                    || current != null && NEEDS[n] != current && transitions.denies(current, NEEDS[n], tags)) {
                u[n] = Double.NEGATIVE_INFINITY;
                continue;
            }
            double v = bases == null ? base(table, h, n) : bases[n];
            for (long remaining = tags; remaining != 0; remaining &= remaining - 1) {
                int i = Long.numberOfTrailingZeros(remaining);
                Curve curve = table.curves[i] == null ? null : table.curves[i][n];
                v += curve == null ? table.weight[i][n] : curve.at(values[i]);
            }
            u[n] = v;
        }
    }

    /**
     * 能参选：事实前提成立，或者有估值而且比「手占着干别的」强。没得打、有命令在走时和赶路比，要多出一个近似平手带才停下
     */
    private static boolean open(Table table, int n, long tags, double[] worth, Need current) {
        long req = table.requires[n];
        if ((tags & req) != 0 || req == 0 && !table.valued[n]) return true;
        if (!table.valued[n] || Double.isNaN(worth[n])) return false;
        boolean ordered = (tags & table.requires[Need.FIGHT.ordinal()]) == 0 && (tags & table.requires[Need.COMMAND.ordinal()]) != 0;
        double band = ordered && NEEDS[n] != current ? table.tieBand : 0;
        return !(worth[n] - band <= (ordered ? obeying(worth) : worth[Need.SUPPLY.ordinal()]));
    }

    private static double obeying(double[] worth) {
        double own = worth[Need.COMMAND.ordinal()];
        return Double.isNaN(own) ? worth[Need.SUPPLY.ordinal()] : own;
    }

    /** 期望血量差每差这么多生命点，急迫度差 1 */
    public static final double VALUE_SCALE = 20;

    private static final Need[] PRICED = {Need.FIGHT, Need.HEAL, Need.AVOID, Need.SUPPLY};

    /** 打 / 回血 / 避险 / 补给用同一把尺：各减去「比估值最高的差多少」/ VALUE_SCALE；执行命令减去保命的差价 */
    static void rank(double[] value, long tags, double[] u) {
        double best = Double.NEGATIVE_INFINITY;
        for (Need k : PRICED) best = Math.max(best, worth(k, value, tags, u, Double.NEGATIVE_INFINITY));
        if (best == Double.NEGATIVE_INFINITY) return;
        u[Need.COMMAND.ordinal()] -= stake(value, tags, u, null) / VALUE_SCALE;
        for (Need k : PRICED) u[k.ordinal()] -= (best - worth(k, value, tags, u, best)) / VALUE_SCALE;
    }

    /** 命令让掉的是打，不是命：回血 / 避险比接着打（没得打就比赶路）强多少 */
    private static double stake(double[] value, long tags, double[] u, boolean[] out) {
        double live = Double.NEGATIVE_INFINITY;
        if (out == null || !out[Need.HEAL.ordinal()]) live = worth(Need.HEAL, value, tags, u, live);
        if (out == null || !out[Need.AVOID.ordinal()]) live = Math.max(live, worth(Need.AVOID, value, tags, u, Double.NEGATIVE_INFINITY));
        double over = live - worth(Need.FIGHT, value, tags, u, obeying(value));
        return over > 0 ? over : 0;
    }

    /** 参选的 k 值多少；自己没有估值的（补给、修甲、脱困）按手占着干别的算；没参选、致死下落的避险、没得比的为 none */
    private static double worth(Need k, double[] value, long tags, double[] u, double none) {
        if (u[k.ordinal()] == Double.NEGATIVE_INFINITY || k == Need.AVOID && (tags & VOID) != 0) return none;
        double own = value[k.ordinal()], other = value[Need.SUPPLY.ordinal()];
        return !Double.isNaN(own) ? own : Double.isNaN(other) ? none : other;
    }

    /** 估值最高的那个做不了：剩下的改成和剩下里最高的比 */
    private void rebase(double[] value, long tags, double[] u) {
        double excluded = Double.NEGATIVE_INFINITY, remaining = Double.NEGATIVE_INFINITY;
        for (Need k : PRICED) {
            double v = worth(k, value, tags, u, Double.NEGATIVE_INFINITY);
            if (zeroed[k.ordinal()]) excluded = Math.max(excluded, v);
            else remaining = Math.max(remaining, v);
        }
        if (excluded == Double.NEGATIVE_INFINITY) return;
        u[Need.COMMAND.ordinal()] += (stake(value, tags, u, null) - stake(value, tags, u, zeroed)) / VALUE_SCALE;
        if (excluded <= remaining || remaining == Double.NEGATIVE_INFINITY) return;
        double refund = (excluded - remaining) / VALUE_SCALE;
        for (Need k : PRICED)
            if (!zeroed[k.ordinal()] && worth(k, value, tags, u, Double.NEGATIVE_INFINITY) > Double.NEGATIVE_INFINITY) u[k.ordinal()] += refund;
    }

    private Need resolve(Snapshot s, long tick, Feasibility f, double lock, long tags, double[] value) {
        if (vehicle != s.self.vehicle || mountedFire != s.self.mountedFire) {
            vehicle = s.self.vehicle;
            mountedFire = s.self.mountedFire;
            java.util.Arrays.fill(feasibleUntil, Long.MIN_VALUE);
        }
        java.util.Arrays.fill(zeroed, false);
        double[] u = s.needUrgency;
        // 可行性问询（Brain.infeasible 按本 tick 标签算候选权重，与抽签同一判据，R4-7）读本 tick 的标签
        s.needTags = tags;
        if (f != null) {
            int first = -1, second = -1;
            for (int n = 0; n < NEEDS.length; n++) {
                if (u[n] == Double.NEGATIVE_INFINITY) continue;
                if (first < 0 || u[n] > u[first]) {
                    second = first;
                    first = n;
                } else if (second < 0 || u[n] > u[second]) second = n;
            }
            if (first >= 0 && !feasible(first, f, tick, tags, s)) {
                u[first] = 0;
                zeroed[first] = true;
            }
            if (second >= 0 && !feasible(second, f, tick, tags, s)) {
                u[second] = 0;
                zeroed[second] = true;
            }
            // AVOID1212
            int c = current == null ? -1 : current.ordinal();
            if (c >= 0 && c != first && c != second && u[c] != Double.NEGATIVE_INFINITY && NO_PRIMARY.equals(infeasible(current, tick))) {
                u[c] = 0;
                zeroed[c] = true;
            }
            rebase(value, tags, u);
        }
        int best = -1;
        for (int n = 0; n < NEEDS.length; n++) if (u[n] != Double.NEGATIVE_INFINITY && (best < 0 || u[n] > u[best])) best = n;
        Need pick = best < 0 || zeroed[best] ? Need.IDLE : NEEDS[best];
        // 差不到近似平手带的不为它离开：先留当前的，其次留在打里
        // 该吃就吃：每次都差一点就接着打，累起来会带着苹果倒下
        double near = pick == Need.HEAL && !Double.isNaN(value[pick.ordinal()]) ? 0 : table.tieBand / VALUE_SCALE;
        if ((pick == Need.AVOID || pick == Need.HEAL) && pick != current && u[Need.FIGHT.ordinal()] > u[best] - near) pick = Need.FIGHT;
        lastDwell = -1;
        if (current == null) {
            current = pick;
            since = tick;
        } else if (pick != current) {
            int c = current.ordinal();
            boolean lethal = pick == Need.AVOID && (tags & VOID) != 0;
            double hold = lethal ? 0 : Math.max(0, lock);
            // IDLE1210：确实抽不出主技能（reportNoPrimary）的当前需要没有什么可留的；一般的不可行可能下 tick 就好，照旧要赢过平手带
            if (zeroed[c] && NO_PRIMARY.equals(infeasibleReason[c])) near = 0;
            if (u[c] == Double.NEGATIVE_INFINITY || u[pick.ordinal()] >= u[c] + near + hold) {
                cause = u[c] == Double.NEGATIVE_INFINITY ? Cause.SATISFIED : zeroed[c] ? Cause.INFEASIBLE : Cause.OUTRANKED;
                lastDwell = tick - since;
                previous = current;
                current = pick;
                since = tick;
            }
        }
        s.need = current;
        return current;
    }

    private boolean feasible(int n, Feasibility f, long tick, long tags, Snapshot s) {
        long items = items(s);
        int target = target(s);
        boolean ground = s.self.onGround;
        int hp = (int) (s.self.hp + s.self.absorption);
        if (tick < feasibleUntil[n] && (feasible[n] || keyTags[n] == (tags & relevant[n]) && keyItems[n] == items && keyTarget[n] == target && keyGround[n] == ground
                && keyHp[n] == hp)) return feasible[n];
        String why = f.infeasible(NEEDS[n]);
        feasible[n] = why == null;
        infeasibleReason[n] = why;
        long again = why == null ? -1 : f.againAt(NEEDS[n]);
        feasibleUntil[n] = why == null ? tick + FEASIBLE_CACHE : again > tick ? again : tick + Math.max(1, table.infeasibleCooldown);
        keyTags[n] = tags & relevant[n];
        keyItems[n] = items;
        keyTarget[n] = target;
        keyGround[n] = ground;
        keyHp[n] = hp;
        return feasible[n];
    }

    /** 快捷栏 9 格与副手的物品签名（只作缓存失效键，碰撞只会让冷却多沿用一次） */
    static long items(Snapshot s) {
        long h = java.util.Objects.hashCode(s.inv.offhand);
        for (String k : s.inv.hotbarItems) h = h * 31 + java.util.Objects.hashCode(k);
        return h;
    }

    private static int target(Snapshot s) {
        Snapshot.EnemyView t = s.target();
        return t == null ? -1 : t.id;
    }

    /** 失败记忆：这个需要最近一次被判不可行的原因（仍在冷却内才返回），否则 null */
    /**
     * 调度方回报（IDLE1210，docs/design/idle_no_primary_1210.md）：n 被判可行，但每个候选在抽签时都不可行、主技能持续为空——按不可行记，
     * 冷却 infeasibleCooldown tick；冷却内局面键不变就不再问，当前需要随即按 INFEASIBLE 让位
     */
    public static final String NO_PRIMARY = "noPrimary";

    public void reportNoPrimary(Need n, long tick) {
        int i = n.ordinal();
        feasible[i] = false;
        infeasibleReason[i] = NO_PRIMARY;
        feasibleUntil[i] = tick + Math.max(1, table.infeasibleCooldown);
    }

    public String infeasible(Need n, long tick) {
        int i = n.ordinal();
        return !feasible[i] && tick < feasibleUntil[i] ? infeasibleReason[i] : null;
    }

    public Need current() {
        return current;
    }

    /** 当前需要从哪个 tick 起 */
    public long since() {
        return since;
    }

    /** 本 tick 切换了：离开的是哪个需要、为什么（lastDwell ≥ 0 时有效） */
    public Need previous() {
        return previous;
    }

    public Cause cause() {
        return cause;
    }

    /** 本 tick 切换了：离开的那个需要保持了多少 tick；没切换为 -1 */
    public long lastDwell() {
        return lastDwell;
    }

    public Table table() {
        return table;
    }

    @Override
    public String toString() {
        return current + "@" + since;
    }
}
