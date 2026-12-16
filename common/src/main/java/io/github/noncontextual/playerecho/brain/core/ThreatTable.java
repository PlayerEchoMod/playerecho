package io.github.noncontextual.playerecho.brain.core;

import java.util.HashMap;
import java.util.Map;
import java.util.function.IntPredicate;
import java.util.function.IntToDoubleFunction;

/**
 * 仇恨表（design/threat_1201.md）：每兵一份，记每个敌人打我造成的仇恨，按半衰期衰减。
 * 交战中只有另一名敌人的仇恨明显压过当前目标（贴身 1.1 倍、远处 1.3 倍，同开源 MMO 仇恨管理的换目标阈值）且距上次换目标满保持期才换。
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
        if (current < 0 || sinceSwitch < p.hold()) return -1;
        prune(tick);
        double base = Math.max(value(current, tick), p.engaged());
        int best = -1;
        double bestValue = 0;
        for (int id : threat.keySet()) {
            if (id == current) continue;
            double v = value(id, tick);
            double ratio = dist.applyAsDouble(id) <= p.reach() ? p.meleeRatio() : p.rangedRatio();
            if (v > base * ratio && (v > bestValue || v == bestValue && id < best) && legal.test(id)) {
                best = id;
                bestValue = v;
            }
        }
        return best;
    }

    private void prune(long tick) {
        threat.entrySet().removeIf(e -> value(e.getKey(), tick) < 0.05);
    }

    public void clear() {
        threat.clear();
    }
}
