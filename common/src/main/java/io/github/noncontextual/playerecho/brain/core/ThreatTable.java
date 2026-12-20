package io.github.noncontextual.playerecho.brain.core;

import java.util.HashMap;
import java.util.Map;
import java.util.function.IntPredicate;
import java.util.function.IntToDoubleFunction;

/**
 * 仇恨表（design/threat_1201.md）：每兵一份，记每个敌人打我造成的仇恨，按半衰期衰减。
 * 交战中按威胁效用换目标（T1218）：效用 = max(仇恨, engaged × 近身度)（近身度：reach 内 1，外面 reach / 距离），
 * 当前目标同样算；另一名的效用明显压过当前（贴身 1.1 倍、远处 1.3 倍）且距上次换目标满保持期才换。
 */
public final class ThreatTable {
    /** perDamage = 每点伤害的仇恨；perHit = 每次命中另加；engaged = 当前目标的保底仇恨；halfLife / hold 以 tick 计 */
    public record Params(double perDamage, double perHit, double engaged, double meleeRatio, double rangedRatio, double reach,
                         int halfLife, int hold) {
        /** 从习惯 target.threat.&lt;键&gt; 读 */
        public static Params read(java.util.function.ToDoubleFunction<String> habit) {
            return new Params(habit.applyAsDouble("perDamage"), habit.applyAsDouble("perHit"), habit.applyAsDouble("engaged"), habit.applyAsDouble("meleeRatio"),
                    habit.applyAsDouble("rangedRatio"), habit.applyAsDouble("reach"), (int) habit.applyAsDouble("halfLife"), (int) habit.applyAsDouble("hold"));
        }
    }

    private record Entry(double value, long tick) {}

    private final Map<Integer, Entry> threat = new HashMap<>();
    private final Params p;

    public ThreatTable(Params p) {
        this.p = p;
    }

    public void hit(int attacker, double damage, long tick) {
        if (attacker < 0) return;
        double add = p.perHit() + Math.max(0, damage) * p.perDamage();
        threat.put(attacker, new Entry(value(attacker, tick) + add, tick));
    }

    public double value(int id, long tick) {
        Entry e = threat.get(id);
        if (e == null) return 0;
        return e.value() * Math.pow(0.5, Math.max(0, tick - e.tick()) / (double) Math.max(1, p.halfLife()));
    }

    /**
     * 应改打的敌人，没有为 −1。current = 当前目标；sinceSwitch = 距上次换目标的 tick；dist = 到各敌人的距离；
     * legal = 宿主的合法 / 可交战判定（不放行的不考虑）
     */
    public int challenger(int current, long tick, long sinceSwitch, IntToDoubleFunction dist, IntPredicate legal) {
        return challenger(current, tick, sinceSwitch, dist, legal, -1);
    }

    /** extra = 没打过我、但宿主这一拍看见的最近合法敌人（−1 = 没有），和仇恨表里的一起比效用 */
    public int challenger(int current, long tick, long sinceSwitch, IntToDoubleFunction dist, IntPredicate legal, int extra) {
        if (current < 0 || sinceSwitch < p.hold()) return -1;
        prune(tick);
        double base = utility(current, tick, dist.applyAsDouble(current));
        int best = -1;
        double bestValue = 0;
        for (int id : threat.keySet()) {
            if (id == current) continue;
            double d = dist.applyAsDouble(id), v = utility(id, tick, d);
            double ratio = d <= p.reach() ? p.meleeRatio() : p.rangedRatio();
            if (v > base * ratio && (v > bestValue || v == bestValue && id < best) && legal.test(id)) {
                best = id;
                bestValue = v;
            }
        }
        if (extra >= 0 && extra != current && !threat.containsKey(extra)) {
            double d = dist.applyAsDouble(extra), v = utility(extra, tick, d);
            if (v > base * (d <= p.reach() ? p.meleeRatio() : p.rangedRatio()) && v > bestValue && legal.test(extra)) best = extra;
        }
        return best;
    }

    /** 威胁效用：max(仇恨, engaged × 近身度) */
    public double utility(int id, long tick, double dist) {
        double close = !Double.isFinite(dist) ? 0 : dist <= p.reach() ? 1 : p.reach() / dist;
        return Math.max(value(id, tick), p.engaged() * close);
    }

    private void prune(long tick) {
        threat.entrySet().removeIf(e -> value(e.getKey(), tick) < 0.05);
    }

    public void clear() {
        threat.clear();
    }
}
