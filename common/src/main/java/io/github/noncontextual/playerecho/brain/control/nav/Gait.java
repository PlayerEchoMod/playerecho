package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.DistJson;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.JsonReq;
import com.google.gson.JsonObject;

import java.util.HashMap;
import java.util.Map;

/**
 * 步态习惯（docs/NAVIGATION.md §5.1）：每兵一份的半马尔可夫链，决定赶路时走、疾跑还是疾跑跳。
 * 状态 WALK（不疾跑）/ SPRINT（疾跑不跳）/ CHAIN（疾跑跳，落地就想起跳）；每个状态驻留按本兵风格的分布抽（WALK、SPRINT 计着地 tick，
 * CHAIN 计起跳次数），驻留到期按当前情境的权重在其余状态里抽下一个；情境变了按新情境的权重重抽。
 * 硬限制只留真会出事的（{@link #clearAhead}：边、坑、危险格、门、水、撞墙）；其余（路直不直、朝向偏多少、头顶低不低）都是起跳概率的特征，
 * 按 logistic 算、带本兵的截距，所以同一处地形不同兵、不同时刻跳不跳不一样（2026-10-26 作者「用概率模型不要过于僵硬」）。
 * 头顶低（两格高的通道）跳起来撞头、滞空短、更快（{@link #clearAhead} 给 LOW）：会的兵（knows.headHitter）偏好在这里连跳，不会的很少跳。
 * 追击（目标在拉开）时另有留暴击：下落段按离目标的距离与接近速度的 logistic 和本兵 gait.chaseCrit 决定松不松疾跑。
 */
public final class Gait {
    public enum State { WALK, SPRINT, CHAIN }

    public enum Context {
        TRAVEL_NEAR("travelNear"), TRAVEL("travel"), COMBAT("combat"), CHASE("chase");

        final String key;

        Context(String key) {
            this.key = key;
        }
    }

    /**
     * 离目的地（加上它还会往前挪的距离）不到这么远不起跳，跳了会冲过站位（AC-HOME-1）：连跳一跳的距离（SprintJump.CHAIN ≈ 4.27）+ 余量 0.25（≈ 原手写的 4.5）。
     * 余量是沿用原值的 AI 助手 11-20 初值，待 O11 拟合；改成「一跳 + 落地滑到停」（≈ 4.9）时 ac_stance3_4_follow_player 稳定变红（兵站定后还在挪）
     */
    public static final double JUMP_REACH = SprintJump.CHAIN + 0.25;

    /**
     * 目的地还会往前挪的距离（格），同一口径 = 速度 × lookahead（near.leaderLookahead）：跟着在走的首领按首领水平速度，追打按目标离我而去的径向速度
     * （按看到的位置）。只取正部：首领站着、目标迎面来时为 0。追打原先恒 0，接近点（延迟视图）在 5 格上下就停跳平跑，追不上疾跑逃的人（A3，11-05 夜）
     */
    public static double tripAhead(boolean hasTarget, double radialSpeed, double leaderSpeed, double lookahead) {
        double v = hasTarget ? radialSpeed : leaderSpeed;
        return Double.isFinite(v) ? Math.max(0, v) * lookahead : 0;
    }

    /** 还有起跳的余地：到目的地的水平距离 + 它还会往前挪的距离 ≥ JUMP_REACH */
    public static boolean roomToJump(double destDist, double tripAhead) {
        return destDist + tripAhead >= JUMP_REACH;
    }

    /** 前方的起跳条件：BLOCKED = 不安全（硬限制）；OPEN = 头顶空；LOW = 头顶第二格是实心（撞头跳） */
    public enum Clearance { BLOCKED, OPEN, LOW }

    /** 一次起跳机会的特征：安全性与头顶、前方直路的格数、朝向与起跳方向的偏差（度） */
    public record Jump(Clearance clearance, double straight, double facingErr) {
        public static final Jump NONE = new Jump(Clearance.BLOCKED, 0, 180);
    }

    /** 一种风格：各状态的驻留分布与各情境的下一状态权重 */
    public record Style(Dist[] dwell, double[][] w) {
        static Style parse(JsonObject o) {
            Dist[] dwell = new Dist[State.values().length];
            JsonObject d = o.getAsJsonObject("dwell");
            for (State s : State.values()) dwell[s.ordinal()] = DistJson.parse(d.get(s.name()));
            double[][] w = new double[Context.values().length][State.values().length];
            JsonObject ws = o.getAsJsonObject("w");
            for (Context c : Context.values()) {
                JsonObject row = ws.getAsJsonObject(c.key);
                for (State s : State.values()) w[c.ordinal()][s.ordinal()] = row.get(s.name()).getAsDouble();
            }
            return new Style(dwell, w);
        }
    }

    /** 起跳 logistic：b0 + 本兵截距 + straight × min(直路格数, straightCap) − facing × 偏差 / 10° + 头顶低时 headKnow / headNot */
    public record JumpModel(double b0, double straight, double straightCap, double facing, double headKnow, double headNot) {}

    /** skills/gait.json 的全部参数 */
    public record Params(Map<String, Style> styles, double[] chaseDwellScale, double chaseEnter, double chaseExit, double smoothing,
                         double chaseSlope, double chaseRate, double critSlope, double critClosing, double critHazard, double nearScale,
                         double leaderLookahead, JumpModel jump, int aheadBlocks, int stallTicks,
                         /** 4x 场景加权：各情境下乘在所有风格的权重和驻留上的倍率 [情境][状态]、对峙距离与对峙时 CHAIN 倍率 */
                         double[][] scenario, double faceoff, double faceoffChain) {
        private static final JsonObject MISSING_SCENARIO = JsonReq.resource("/fakesoldiers/skills/gait.json").getAsJsonObject("missingScenario");

        public static Params parse(JsonObject skill) {
            Map<String, Style> styles = new HashMap<>();
            JsonObject so = skill.getAsJsonObject("styles");
            for (String k : so.keySet()) styles.put(k, Style.parse(so.getAsJsonObject(k)));
            JsonObject ch = skill.getAsJsonObject("chase"), sf = skill.getAsJsonObject("safety"), jm = skill.getAsJsonObject("jumpModel");
            double[] scale = new double[State.values().length];
            for (State s : State.values()) scale[s.ordinal()] = ch.getAsJsonObject("dwellScale").get(s.name()).getAsDouble();
            JumpModel jump = new JumpModel(jm.get("b0").getAsDouble(), jm.get("straight").getAsDouble(), jm.get("straightCap").getAsDouble(),
                    jm.get("facing").getAsDouble(), jm.get("headKnow").getAsDouble(), jm.get("headNot").getAsDouble());
            JsonObject scenario = JsonReq.object(skill, "scenario");
            return new Params(styles, scale, ch.get("enter").getAsDouble(), ch.get("exit").getAsDouble(), ch.get("smoothing").getAsDouble(),
                    ch.get("slope").getAsDouble(), ch.get("rate").getAsDouble(), ch.get("critSlope").getAsDouble(), ch.get("critClosing").getAsDouble(),
                    ch.get("critHazard").getAsDouble(), skill.getAsJsonObject("near").get("scale").getAsDouble(),
                    skill.getAsJsonObject("near").get("leaderLookahead").getAsDouble(), jump,
                    sf.get("aheadBlocks").getAsInt(), sf.get("stallTicks").getAsInt(), scenario(skill),
                    JsonReq.required(scenario, MISSING_SCENARIO, "faceoff"), JsonReq.required(scenario, MISSING_SCENARIO, "faceoffChain"));
        }

        private static double[][] scenario(JsonObject skill) {
            double[][] m = new double[Context.values().length][State.values().length];
            JsonObject o = skill.getAsJsonObject("scenario");
            for (Context c : Context.values()) {
                JsonObject row = o == null || !o.has(c.key) ? null : o.getAsJsonObject(c.key);
                for (State s : State.values()) m[c.ordinal()][s.ordinal()] = row == null || !row.has(s.name()) ? 1 : row.get(s.name()).getAsDouble();
            }
            return m;
        }
    }

    /** 本 tick 的按键 */
    public static final class Out {
        public boolean sprint, jump;
    }

    private final Params p;
    private final HabitView habit;
    private final Rng rng;
    private final Out out = new Out();
    private State state;
    private Context ctx;
    /** 当前状态还剩的驻留：WALK / SPRINT 是着地 tick，CHAIN 是起跳次数 */
    private double left;
    private int stall;
    /** 追击判定：径向速度的指数平滑与当前是否在追 */
    private double radial;
    private boolean chasing;
    /** 这一趟赶路（没有目标）抽的近 / 远分界：nearness &gt; tripU 时算近（每趟一个，分界距离因此是随机的） */
    private double tripU = Double.NaN;
    /** 有目标、没在追、离目标不到 faceoff 格：对峙（4x：对峙时不跳） */
    private boolean faceoff;
    /** 本次腾空已决定松疾跑（落地清掉）；上一次掷留暴击签的 tick */
    private boolean critSet;
    private long lastCritTick = Long.MIN_VALUE;
    /** 拟人统计：起跳次数、留暴击次数、撞头跳次数 */
    private int jumps, critSetups, headJumps;

    public Gait(Params p, HabitView habit, Rng rng) {
        this.p = p;
        this.habit = habit;
        this.rng = rng;
    }

    public State state() {
        return state;
    }

    public Context context() {
        return ctx;
    }

    public int critSetups() {
        return critSetups;
    }

    /** 松了疾跑、等着在下落段出手暴击（落地后调用方应视为 false） */
    public boolean critSet() {
        return critSet;
    }

    /** 取消本次腾空的留暴击（宿主不让留暴击时，如 4i 超车途中）：下一 tick 起照常疾跑 */
    public void cancelCrit() {
        critSet = false;
    }

    /** 宿主每 tick 报一次是否着地（路径跟随不一定每 tick 调 tick）：落地就结束这次腾空的留暴击 */
    public void ground(boolean onGround) {
        if (onGround) critSet = false;
    }

    /** 上次用的风格名：习惯被改了（调试命令、GameTest）就按新风格重进当前情境 */
    private String styleName;

    private Style style() {
        Style s = p.styles.get(habit.str("gait.style", "mixed"));
        return s != null ? s : p.styles.get("mixed");
    }

    static double logistic(double x) {
        return 1 / (1 + Math.exp(-x));
    }

    /**
     * 本 tick 的情境。hasTarget = 在追打目标；destDist = 离目的地的水平距离；radialSpeed = 目标离我而去的速度（格 / tick，按看到的位置，
     * 没有目标时忽略）。
     * 近 / 远：nearness = logistic((walkWithin − destDist) / near.scale)，每趟赶路抽一个 tripU，nearness 超过它就算近——分界距离围绕本兵 walkWithin 随机。
     * 追击：径向速度指数平滑后，每 tick 以 rate × logistic((r − enter) / slope) 的概率开始追、以 rate × logistic((exit − r) / slope) 的概率不追了
     */
    /** 新的一趟赶路（宿主在兵停下过一阵、或目的地换了之后调）：近 / 远门槛重抽（二审 #5） */
    public void newTrip() {
        tripU = Double.NaN;
    }

    public Context context(boolean hasTarget, double destDist, double radialSpeed) {
        return context(hasTarget, destDist, radialSpeed, 0);
    }

    /**
     * leaderSpeed = 跟随时看到的首领水平速度（格 / tick）：跟一个在走的首领，路程不是到阵位这几格，而是首领还要走的那段——
     * 近 / 远按 destDist + leaderSpeed × near.leaderLookahead 判（4f：0.6.0 远路跟随时阵位一直只在几格外，几乎全按近距离走，疾跑腾空 0.034）
     */
    public Context context(boolean hasTarget, double destDist, double radialSpeed, double leaderSpeed) {
        if (!hasTarget) {
            radial = 0;
            chasing = false;
            if (Double.isNaN(tripU) || ctx == Context.COMBAT || ctx == Context.CHASE) tripU = rng.nextDouble();
            double trip = destDist + Math.max(0, leaderSpeed) * p.leaderLookahead;
            double near = logistic((habit.required("gait.walkWithin") - trip) / p.nearScale);
            return near > tripU ? Context.TRAVEL_NEAR : Context.TRAVEL;
        }
        tripU = Double.NaN;
        faceoff = destDist < p.faceoff;
        radial += p.smoothing * (radialSpeed - radial);
        double flip = chasing ? p.chaseRate * logistic((p.chaseExit - radial) / p.chaseSlope) : p.chaseRate * logistic((radial - p.chaseEnter) / p.chaseSlope);
        if (rng.nextDouble() < flip) chasing = !chasing;
        return chasing ? Context.CHASE : Context.COMBAT;
    }

    /**
     * 这一次起跳机会跳的概率（安全时）：logistic(b0 + 本兵 gait.jumpBias + straight × min(直路, cap) − facing × 偏差 / 10° + 头顶项)。
     * 头顶低（LOW）：会撞头跳的兵加 headKnow，不会的加 headNot（很少跳）
     */
    public double jumpProbability(Jump j) {
        if (j.clearance() == Clearance.BLOCKED) return 0;
        JumpModel m = p.jump;
        double x = m.b0() + habit.required("gait.jumpBias") + m.straight() * Math.min(j.straight(), m.straightCap()) - m.facing() * j.facingErr() / 10;
        if (j.clearance() == Clearance.LOW) x += knowsHeadHitter() ? m.headKnow() : m.headNot();
        return logistic(x);
    }

    public boolean knowsHeadHitter() {
        return habit.required("knows.headHitter") >= 0.5;
    }

    /**
     * 每个移动 tick 调一次。sprintAllowed = 调用方允许疾跑（没在用物品等）；j = 这一 tick 的起跳机会（不在地面或不安全时 BLOCKED）。
     * CHAIN：每个着地 tick 按 {@link #jumpProbability} 掷签；会撞头跳的兵在头顶低处疾跑时（SPRINT）也按同一概率跳。
     * 调试 / GameTest 可用 gait.force = WALK / SPRINT / CHAIN 钉住状态，CHAIN 钉住时安全就跳（测机制用）
     */
    public Out tick(Context c, boolean sprintAllowed, boolean onGround, Jump j) {
        out.sprint = out.jump = false;
        if (onGround) critSet = false;
        String st = habit.str("gait.style", "mixed");
        if (!st.equals(styleName)) {
            styleName = st;
            state = null;
        }
        String force = habit.str("gait.force", "");
        if (c != ctx || state == null) enter(c);
        if (onGround && left <= 0) next();
        boolean forced = false;
        if (!force.isEmpty()) {
            try {
                state = State.valueOf(force);
                forced = true;
            } catch (IllegalArgumentException ignored) {
            }
        }
        // 慢走时偶尔单跳（AC-COMP-3，TODO 4w F2）：走路（WALK 或不让疾跑）的每个着地 tick 以 compose.march.walkHop / 100 的概率起跳一次，
        // 不成串；起跳机会不安全不跳；对峙时 × faceoffChain
        if (onGround && (state == State.WALK || !sprintAllowed) && j.clearance() != Clearance.BLOCKED) {
            double hop = habit.required("compose.march.walkHop");
            if (hop > 0 && rng.nextDouble() < hop / 100 * (ctx == Context.COMBAT && faceoff ? p.faceoffChain : 1)) jump(j.clearance() == Clearance.LOW);
        }
        if (!sprintAllowed) return out;
        boolean low = j.clearance() == Clearance.LOW;
        switch (state) {
            case WALK -> {
                if (onGround) left--;
            }
            case SPRINT -> {
                out.sprint = !critSet;
                if (!onGround) break;
                left--;
                if (low && knowsHeadHitter() && !forced && rng.nextDouble() < jumpProbability(j)) jump(true);
            }
            case CHAIN -> {
                out.sprint = !critSet;
                if (!onGround) break;
                boolean safe = j.clearance() != Clearance.BLOCKED;
                // 对峙时连跳状态也很少真跳（4x：对峙不跳，起跳概率 × faceoffChain）
                double pj = jumpProbability(j) * (ctx == Context.COMBAT && faceoff ? p.faceoffChain : 1);
                if (safe && (forced || rng.nextDouble() < pj)) {
                    jump(low);
                    left--;
                    stall = 0;
                    // 不会撞头跳的兵撞了一次头就不连了（觉得白跳），结束这段连跳
                    if (low && !knowsHeadHitter() && !forced) left = 0;
                } else if (++stall >= p.stallTicks) {
                    left = 0;
                }
            }
        }
        return out;
    }

    private void jump(boolean low) {
        out.jump = true;
        jumps++;
        if (low) headJumps++;
    }

    /**
     * 追击时的留暴击（每个腾空 tick 调）：下落段（vy &lt; 0）每 tick 以 critHazard × gait.chaseCrit × logistic((本兵 critMargin − (dist − reach)) / critSlope
     * + critClosing × closing) 的概率决定松疾跑（closing = 我朝目标的速度 − 目标离我的速度，格 / tick），中了就从这一 tick 起松疾跑到落地。
     * 返回当前是否在留暴击
     */
    public boolean critRelease(Context c, boolean onGround, double vy, double targetDist, double reach, double closing, long tick) {
        // 同一 tick 只掷一次（宿主在近战分支前和走路时各调一次，二审 #4）
        if (tick == lastCritTick) return critSet && !onGround;
        lastCritTick = tick;
        if (onGround || c != Context.CHASE || critSet || vy >= 0 || !Double.isFinite(targetDist)) return critSet && !onGround;
        double q = logistic((habit.required("gait.critMargin") - (targetDist - reach)) / p.critSlope + p.critClosing * closing);
        if (rng.nextDouble() < p.critHazard * habit.required("gait.chaseCrit") * q) {
            critSet = true;
            critSetups++;
        }
        return critSet;
    }

    /** 进入情境：按该情境的权重抽状态（不排除当前状态） */
    private void enter(Context c) {
        ctx = c;
        state = pick(weights(), null);
        left = dwell(state);
        stall = 0;
    }

    /** 驻留到期：在其余状态里按当前情境的权重抽；其余权重全为 0 就留在原状态、重抽驻留 */
    private void next() {
        State n = pick(weights(), state);
        state = n != null ? n : state;
        left = dwell(state);
        stall = 0;
    }

    /**
     * 当前情境的下一状态权重 = 本兵风格的权重 × 场景倍率（4x，作者 10-28：追击 / 长路跟随几乎都跑跳，回阵位小挪、对峙不跳）；
     * 对峙（有目标、没在追、离目标 &lt; faceoff）时 CHAIN 再 × faceoffChain。同一倍率也乘在驻留上（dwell）：
     * 链是"到期在其余状态里抽"，只有两个非零状态时权重决定不了份额，份额主要由驻留长短定
     */
    private double[] weights() {
        double[] w = style().w()[ctx.ordinal()].clone();
        for (State s : State.values()) w[s.ordinal()] *= scenario(s);
        return w;
    }

    private double scenario(State s) {
        double m = p.scenario[ctx.ordinal()][s.ordinal()];
        return ctx == Context.COMBAT && faceoff && s == State.CHAIN ? m * p.faceoffChain : m;
    }

    private State pick(double[] w, State exclude) {
        double sum = 0;
        for (State s : State.values()) if (s != exclude) sum += w[s.ordinal()];
        if (sum <= 0) return exclude == null ? State.SPRINT : null;
        double r = rng.nextDouble() * sum;
        State last = null;
        for (State s : State.values()) {
            if (s == exclude || w[s.ordinal()] <= 0) continue;
            last = s;
            r -= w[s.ordinal()];
            if (r < 0) return s;
        }
        return last;
    }

    private double dwell(State s) {
        double scale = habit.required("gait.dwellScale") * (ctx == Context.CHASE ? p.chaseDwellScale[s.ordinal()] : 1) * scenario(s);
        return Math.max(1, Math.round(style().dwell()[s.ordinal()].sample(rng) * scale));
    }

    /**
     * 从 (px, py, pz) 沿水平方向 (dx, dz) 往前 blocks 格能不能安全地疾跑跳（docs/NAVIGATION.md §5.1）：身体中线和左右 0.3 格三条线上
     * 每半格取样。每格按起跳高度 y0：脚、头两格都能过（OPEN，且不是 LOW、门、水、慢速、危险、传送门）；头顶上方第二格空 → OPEN，
     * 是不危险的实心（天花板）→ LOW（撞头跳），是危险格 / 门 / 水 → BLOCKED；落脚处要么在 y0（脚下可站），要么往下 1 格（这一格的 y0 − 1 也空），
     * 合计只许下 1 格，更低（边、坑）就 BLOCKED；落脚格不紧挨危险格
     */
    public static Clearance clearAhead(BlockGrid g, double px, double py, double pz, double dx, double dz, int blocks) {
        double len = Math.hypot(dx, dz);
        if (len < 1e-6) return Clearance.BLOCKED;
        double ux = dx / len, uz = dz / len;
        int y0 = (int) Math.floor(py + 0.01);
        boolean low = false;
        for (int side = -1; side <= 1; side++) {
            double ox = px - uz * 0.3 * side, oz = pz + ux * 0.3 * side;
            boolean down = false;
            // 天花板只能从起跳处一直盖到某处为止（在通道里跳、跳出通道口都行）；起跳处头顶空、前方才开始有顶（跳起来会撞上顶的正面），
            // 或盖着、空了、又盖上，都不跳（二审 #2）
            boolean covered = false, opened = false;
            for (int i = 0; i <= blocks * 2; i++) {
                int x = (int) Math.floor(ox + ux * 0.5 * i), z = (int) Math.floor(oz + uz * 0.5 * i);
                if (!open(g, x, y0, z) || !open(g, x, y0 + 1, z)) return Clearance.BLOCKED;
                int ceil = g.cell(x, y0 + 2, z);
                if (!open(g, x, y0 + 2, z)) {
                    if (!ceilingOk(ceil)) return Clearance.BLOCKED;
                    if (i > 0 && !covered || opened) return Clearance.BLOCKED;
                    covered = true;
                    low = true;
                } else if (covered) {
                    opened = true;
                }
                if (!down && land(g, x, y0, z)) continue;
                // 往下 1 格：这一格起跳高度以下那一格也空，落脚在 y0 − 1
                if (open(g, x, y0 - 1, z) && land(g, x, y0 - 1, z)) {
                    down = true;
                    continue;
                }
                return Clearance.BLOCKED;
            }
        }
        return low ? Clearance.LOW : Clearance.OPEN;
    }

    /** 头顶的天花板撞上去无害：实心、不是危险格 / 传送门 / 门 / 水 / 未加载 */
    private static boolean ceilingOk(int c) {
        return Cell.has(c, Cell.SOLID | Cell.TALL | Cell.LOW) && !Cell.has(c, Cell.AVOID | Cell.PORTAL | Cell.DOOR | Cell.WATER | Cell.UNLOADED);
    }

    /** 落脚：脚下可站、站得住（脚、头能容身），不紧挨危险格 */
    private static boolean land(BlockGrid g, int x, int y, int z) {
        return Cell.floor(g.cell(x, y - 1, z)) && Moves.standable(g, x, y, z) && !Moves.danger(g, x, y, z);
    }

    /** 这一格身体能过：OPEN，且不是 LOW、门、水、慢速、危险、传送门、未加载 */
    private static boolean open(BlockGrid g, int x, int y, int z) {
        int c = g.cell(x, y, z);
        return Cell.has(c, Cell.OPEN) && !Cell.has(c, Cell.LOW | Cell.WATER | Cell.DOOR | Cell.SLOW | Cell.AVOID | Cell.PORTAL | Cell.UNLOADED);
    }
}
