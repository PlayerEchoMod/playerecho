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
        /** 估值已经算过的标签（位集，needs.json valued）：参选的战斗需要都有估值时，避险不再加它的分 */
        long valued;
        double switchMargin;
        int minDwell;
        double commitBonus;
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
            t.switchMargin = number(o.get("switchMargin"), "switchMargin");
            t.minDwell = (int) Math.round(number(o.get("minDwell"), "minDwell"));
            t.commitBonus = o.has("commitBonus") ? number(o.get("commitBonus"), "commitBonus") : 0.3;
            if (t.switchMargin < 0 || t.minDwell < 0 || t.commitBonus < 0)
                throw new IllegalArgumentException("needs.json: switchMargin / minDwell / commitBonus must be >= 0");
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
            }
            for (Need n : NEEDS) if (!seen[n.ordinal()]) throw new IllegalArgumentException("needs.json: need " + n.key() + " missing");
            if (o.has("valued")) for (JsonElement r : o.getAsJsonArray("valued")) t.valued |= 1L << tag(r.getAsString());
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

        public double switchMargin() {
            return switchMargin;
        }

        public int minDwell() {
            return minDwell;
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
    /**
     * 立即反应的情境（fix-designs C1，utility_1206 §U1）：残血 / 被连击的新边沿响应不计随时间衰减的承诺加分。
     */
    private static final long REACT = 1L << SituationTags.index("lowHp") | 1L << SituationTags.index("comboed");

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
    /** 每个需要读的情境位：前提 ∪ 权重非零的标签（「引起」切换的判据、不可行缓存的失效键） */
    private final long[] relevant = new long[NEEDS.length];
    private Need current, previous;
    private Cause cause;
    private long since;
    private long lastDwell = -1;
    /** 上一 tick 与本 tick 的标签（同一 tick 重求不前移） */
    private long prevTags, lastTags, tagsTick = Long.MIN_VALUE;
    /** 本 tick 被可行性压成 0 的需要 */
    private final boolean[] zeroed = new boolean[NEEDS.length];
    /** 可行性缓存：结果有效到哪个 tick（不含），可行与否，不可行的原因（失败记忆） */
    private final long[] feasibleUntil = new long[NEEDS.length];
    private final boolean[] feasible = new boolean[NEEDS.length];
    private final String[] infeasibleReason = new String[NEEDS.length];
    /**
     * 不可行缓存的失效键（fix-designs D1）：判不可行那一刻该需要的情境位、快捷栏 + 副手物品签名、当前目标 id；冷却内任一变了就重问，
     * 不变才沿用冷却（改前局面变了也要等满冷却：网、无道具拉开、补给回血顺序都栽在这）
     */
    private final long[] keyTags = new long[NEEDS.length], keyItems = new long[NEEDS.length];
    private final int[] keyTarget = new int[NEEDS.length];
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
     * h = 本兵习惯（need.&lt;id&gt;.offset、need.switchMargin、need.minDwell、need.commitBonus；null 用表里的值、偏移 0）
     */
    public Need update(Snapshot s, SituationTags.Context c, HabitNumbers h, long tick) {
        return update(s, c, h, tick, null);
    }

    /**
     * 同上；f ≠ null 时（N2 门控开）有效急迫度 = 急迫度 × 可行：只对按急迫度排进前二的需要问 f，可行缓存 FEASIBLE_CACHE tick，
     * 不可行记下原因并冷却到 f.againAt 报的 tick（没报则 infeasibleCooldown tick；冷却内局面键——该需要的情境位、快捷栏 / 副手物品、当前目标——不变就不再问、按不可行算，变了即重问）。f = null 与 N1 完全相同
     */
    public Need update(Snapshot s, SituationTags.Context c, HabitNumbers h, long tick, Feasibility f) {
        return update(s, c, h, tick, f, 0);
    }

    /**
     * N3 §2.2，utility_1206 §U1.3。lock 为运行中技能报的最大承诺。
     */
    public Need update(Snapshot s, SituationTags.Context c, HabitNumbers h, long tick, Feasibility f, double lock) {
        long tags = SituationTags.eval(s, c);
        score(table, transitions, current, tags, s.situationState.values(), s.ceasefire, s.stand, s.standAway, h, null, s.needUrgency);
        rank(table, s.needValue, tags, s.needUrgency);
        return resolve(s, h, tick, f, lock, tags);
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
            score(table, transitions, current, tags, values, ceasefire, stand, standAway, null, bases, urgency);
            rank(table, value, tags, urgency);
            return new Scores(tags, urgency);
        }
    }

    public static final class Scores {
        private final long tags;
        private final double[] urgency;

        private Scores(long tags, double[] urgency) {
            this.tags = tags;
            this.urgency = urgency;
        }
    }

    public Need finish(Snapshot s, HabitNumbers h, long tick, Feasibility f, double lock, Scores scores) {
        System.arraycopy(scores.urgency, 0, s.needUrgency, 0, NEEDS.length);
        return resolve(s, h, tick, f, lock, scores.tags);
    }

    private static double base(Table table, HabitNumbers h, int n) {
        return table.base[n] + (h == null ? 0 : h.num(OFFSET[n], 0));
    }

    static void score(Table table, NeedTransitions transitions, Need current, long tags, double[] values,
                              boolean ceasefire, boolean stand, boolean standAway, HabitNumbers h, double[] bases, double[] u) {
        for (int n = 0; n < NEEDS.length; n++) {
            long req = table.requires[n];
            if (req != 0 && (tags & req) == 0 || !postureAllows(NEEDS[n], tags, ceasefire, stand, standAway)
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

    /** UTIL1211 第 3 步：期望血量差每差这么多生命点，急迫度差 1（= 进攻层 AttackUtility.BASELINE） */
    static final double VALUE_SCALE = 20;

    private static final Need[] COMBAT = {Need.FIGHT, Need.HEAL, Need.AVOID};

    /**
     * UTIL1211 第 3 步：参选的战斗需要（打 / 回血 / 避险，有估值；致死下落撑起的避险不算）不少于两个时，各自的标签分减去
     * 「比估值最高的差多少」/ VALUE_SCALE。标签分留着（3f，utility_unify_1211.md）：标签管的威胁（TNT、水晶、俯冲锤手、弓、被围）估值看不到；
     * 估值已经算过的（table.valued）避险不再加，参选的有一个没估值就照加（那一个只有标签分可比）
     */
    static void rank(Table table, double[] value, long tags, double[] u) {
        if (value == null) return;
        int n = 0;
        double best = Double.NEGATIVE_INFINITY;
        for (Need k : COMBAT) {
            if (!combat(k, value, tags, u)) continue;
            n++;
            best = Math.max(best, value[k.ordinal()]);
        }
        if (n < 2) return;
        boolean all = combat(Need.AVOID, value, tags, u);
        for (Need k : COMBAT) all &= u[k.ordinal()] == Double.NEGATIVE_INFINITY || combat(k, value, tags, u);
        if (all)
            for (long seen = tags & table.valued; seen != 0; seen &= seen - 1) u[Need.AVOID.ordinal()] -= table.weight[Long.numberOfTrailingZeros(seen)][Need.AVOID.ordinal()];
        for (Need k : COMBAT) if (combat(k, value, tags, u)) u[k.ordinal()] -= (best - value[k.ordinal()]) / VALUE_SCALE;
    }

    private static boolean combat(Need k, double[] value, long tags, double[] u) {
        int i = k.ordinal();
        return u[i] != Double.NEGATIVE_INFINITY && !Double.isNaN(value[i]) && !(k == Need.AVOID && (tags & VOID) != 0);
    }

    private Need resolve(Snapshot s, HabitNumbers h, long tick, Feasibility f, double lock, long tags) {
        if (tick != tagsTick) {
            prevTags = tagsTick == Long.MIN_VALUE ? tags : lastTags;
            tagsTick = tick;
        }
        lastTags = tags;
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
        }
        int best = -1;
        for (int n = 0; n < NEEDS.length; n++) if (u[n] != Double.NEGATIVE_INFINITY && (best < 0 || u[n] > u[best])) best = n;
        Need pick = best < 0 ? Need.IDLE : NEEDS[best];
        lastDwell = -1;
        if (current == null) {
            current = pick;
            since = tick;
        } else if (pick != current) {
            double cu = u[current.ordinal()];
            double margin = h == null ? table.switchMargin : h.num("need.switchMargin", table.switchMargin);
            int dwell = h == null ? table.minDwell : (int) Math.round(h.num("need.minDwell", table.minDwell));
            boolean lethal = pick == Need.AVOID && (tags & VOID) != 0;
            boolean react = (pick == Need.AVOID || pick == Need.HEAL) && (tags & ~prevTags & REACT & relevant[pick.ordinal()]) != 0;
            double bonus = h == null ? table.commitBonus : h.num("need.commitBonus", table.commitBonus);
            double commitment = !lethal && !react && dwell > 0
                    ? Math.max(0, bonus) * Math.clamp((double) (dwell - (tick - since)) / dwell, 0, 1) : 0;
            double hold = lethal ? 0 : Math.max(0, lock);
            // IDLE1210：当前需要经调度方回报确实抽不出主技能（reportNoPrimary）时不再要求切换余量与驻留承诺——否则别的需要都低于余量，
            // 兵就停在做不了的需要上。只认这一种：一般的不可行（短暂、可能下 tick 就好）照旧受余量约束，v19 全放开时打 → 闲置抖动、攻击减半
            if (zeroed[current.ordinal()] && NO_PRIMARY.equals(infeasibleReason[current.ordinal()])) margin = commitment = 0;
            if (cu == Double.NEGATIVE_INFINITY || u[pick.ordinal()] >= cu + margin + hold + commitment) {
                cause = cu == Double.NEGATIVE_INFINITY ? Cause.SATISFIED : zeroed[current.ordinal()] ? Cause.INFEASIBLE : Cause.OUTRANKED;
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
        if (tick < feasibleUntil[n] && (feasible[n] || keyTags[n] == (tags & relevant[n]) && keyItems[n] == items && keyTarget[n] == target && keyGround[n] == ground)) return feasible[n];
        String why = f.infeasible(NEEDS[n]);
        feasible[n] = why == null;
        infeasibleReason[n] = why;
        long again = why == null ? -1 : f.againAt(NEEDS[n]);
        feasibleUntil[n] = why == null ? tick + FEASIBLE_CACHE : again > tick ? again : tick + Math.max(1, table.infeasibleCooldown);
        keyTags[n] = tags & relevant[n];
        keyItems[n] = items;
        keyTarget[n] = target;
        keyGround[n] = ground;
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
