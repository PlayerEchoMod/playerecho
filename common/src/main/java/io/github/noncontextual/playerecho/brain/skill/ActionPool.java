package io.github.noncontextual.playerecho.brain.skill;

import io.github.noncontextual.playerecho.brain.core.NeedLayer;
import io.github.noncontextual.playerecho.brain.core.Selector;
import io.github.noncontextual.playerecho.brain.core.WeightedChoice;
import io.github.noncontextual.playerecho.brain.data.HabitCentre;
import io.github.noncontextual.playerecho.brain.data.HabitView;

import java.util.*;
import java.util.function.*;

/** COMPOSE1227 */
public final class ActionPool<E extends ActionPool.Entry> {
    public interface Entry {
        String key();
        Skill skill();
        default boolean watched() { return false; }
        default boolean opens(SkillContext c) { return false; }
        default double value(SkillContext c) { return skill().value(c); }
        default SkillContext context(SkillContext parent, int order) { return parent; }
    }

    private final List<E> entries;
    private final List<Skill> skills;
    private final Map<String, Integer> index;
    private final int[] edges, regular, signals;
    private final boolean[] seen, active;
    private final double[] weights;
    private double[] values, pref, ref;
    private HabitView habit;
    private HabitCentre centre;

    public ActionPool(List<E> items) {
        entries = List.copyOf(items);
        int n = entries.size();
        var keys = new HashMap<String, Integer>(n);
        var members = new ArrayList<Skill>(n);
        int[] edge = new int[n], normal = new int[n], watch = new int[n];
        int a = 0, b = 0, d = 0;
        for (int i = 0; i < n; i++) {
            E e = entries.get(i);
            if (keys.put(e.key(), i) != null) throw new IllegalArgumentException("duplicate action " + e.key());
            members.add(e.skill());
            if (e.watched()) watch[d++] = i;
            if (e.skill().opportunistic()) edge[a++] = i;
            else normal[b++] = i;
        }
        index = Map.copyOf(keys);
        skills = List.copyOf(members);
        signals = Arrays.copyOf(watch, d);
        edges = Arrays.copyOf(edge, a);
        regular = Arrays.copyOf(normal, b);
        seen = new boolean[n];
        active = new boolean[n];
        weights = new double[n];
    }

    public List<Skill> skills() { return skills; }
    public E get(String key) { return key == null ? null : at(index.getOrDefault(key, -1)); }
    public E first(Class<? extends Skill> type) {
        for (E e : entries) if (type.isInstance(e.skill())) return e;
        return null;
    }
    public Map<String, Double> uniform(Class<? extends Skill> type) {
        var included = new HashMap<String, Double>();
        for (E e : entries) if (type.isInstance(e.skill())) included.put(e.key(), 1.0);
        return Map.copyOf(included);
    }
    public void watch(SkillContext c) {
        for (int i = 0; i < skills.size(); i++) skills.get(i).watch(c);
    }
    public void reset() { Arrays.fill(seen, false); }
    public boolean changed(SkillContext c) {
        boolean opened = false;
        for (int i : signals) {
            boolean now = entries.get(i).opens(c);
            opened |= now && !seen[i];
            seen[i] = now;
        }
        return opened;
    }

    public boolean anyReady(SkillContext c) {
        for (int i = 0; i < skills.size(); i++) if (skills.get(i).ready(c)) return true;
        return false;
    }

    public E chosen(SkillContext c) {
        E primary = get(c.snap.primary);
        return primary == null ? get(c.snap.parallel) : primary;
    }

    public boolean any(Predicate<E> eligible) {
        for (int i = 0; i < entries.size(); i++) if (eligible.test(entries.get(i))) return true;
        return false;
    }
    public record Winner(Skill skill, double value) {}

    public Winner bestPositive(ToDoubleFunction<E> score) {
        E pick = null;
        double best = 0;
        for (int i = 0; i < entries.size(); i++) {
            E e = entries.get(i);
            double value = score.applyAsDouble(e);
            if (value > best) {
                best = value;
                pick = e;
            }
        }
        return pick == null ? null : new Winner(pick.skill(), best);
    }
    public double max(ToDoubleFunction<E> score) {
        double best = 0;
        for (int i = 0; i < entries.size(); i++) best = Math.max(best, score.applyAsDouble(entries.get(i)));
        return best;
    }
    public long retryAt(SkillContext c) {
        long next = -1;
        for (int i = 0; i < skills.size(); i++) {
            long t = skills.get(i).feasibleAgainAt(c);
            if (t > c.snap.tick && (next < 0 || t < next)) next = t;
        }
        return next;
    }

    public E byValue(SkillContext c, BiPredicate<E, SkillContext> eligible) {
        int n = entries.size();
        if (n == 0) return null;
        if (values == null) {
            values = new double[n];
            pref = new double[n];
            ref = new double[n];
        }
        if (centre == null || habit != c.habit) centre = new HabitCentre(habit = c.habit);
        Arrays.fill(active, false);
        for (int i = 0; i < n; i++) {
            E entry = entries.get(i);
            Skill k = entry.skill();
            int tier = k.tier(habit);
            double tag = k.tagWeight(c.snap.needTags);
            if (tier <= 0 || tag <= 0 || !eligible.test(entry, c)) continue;
            values[i] = entry.value(c);
            if (!Double.isFinite(values[i])) continue;
            active[i] = true;
            pref[i] = k.preference(habit);
            ref[i] = k.preference(centre);
            weights[i] = Math.max(0, pref[i]) * Skill.tierFactor(tier) * tag;
        }
        var table = NeedLayer.Table.get();
        WeightedChoice.prefCost(values, active, pref, ref, table.prefCost());
        int i = WeightedChoice.nearTie(values, weights, active, table.tieBand(), c.rng);
        return i < 0 ? null : entries.get(i);
    }

    /** 各招和「留在原地打」（= 0）比多值多少，先扣不顺手的使用代价，近似平手才按偏好抽；末位 = 留在原地 */
    public interface Worth<E> {
        boolean include(E e);
        double share(E e);
        double value(E e);
        double stay();
    }

    private double[] bids, shares;
    private boolean[] open;
    private double lead = Double.NaN;

    /** 上一次比出来最好的那招比留在原地多值多少；没有为 NaN */
    public double lead() { return lead; }

    public int compare(SkillContext c, Worth<E> worth) {
        weigh(c, worth);
        return WeightedChoice.nearTie(bids, shares, open, NeedLayer.Table.get().tieBand(), c.rng);
    }

    public void weigh(SkillContext c, Worth<E> worth) {
        int n = entries.size();
        if (bids == null) {
            bids = new double[n + 1];
            shares = new double[n + 1];
            open = new boolean[n + 1];
        }
        boolean offered = false;
        lead = Double.NaN;
        double top = shares[n] = worth.stay();
        for (int i = 0; i < n; i++) {
            var e = entries.get(i);
            open[i] = false;
            if (!worth.include(e) || !e.skill().ready(c) || !((shares[i] = worth.share(e)) > 0)) continue;
            bids[i] = worth.value(e);
            if (Double.isNaN(bids[i])) continue;
            open[i] = offered = true;
            lead = Double.isNaN(lead) ? bids[i] : Math.max(lead, bids[i]);
            top = Math.max(top, shares[i]);
        }
        bids[n] = 0;
        open[n] = offered || shares[n] > 0;
        double cost = NeedLayer.Table.get().prefCost();
        for (int i = 0; i <= n; i++) if (open[i]) bids[i] -= WeightedChoice.prefCost(shares[i], top, cost);
    }

    public String bids() {
        var text = new StringBuilder();
        for (int i = 0; bids != null && i < bids.length; i++) if (open[i])
            text.append(i < entries.size() ? entries.get(i).key() : "stay").append('=').append(Math.round(10 * bids[i]) / 10.0).append(' ');
        return text.toString().trim();
    }

    public E at(int i) { return i < 0 || i >= entries.size() ? null : entries.get(i); }

    /** 一次出手比较里各招的净生命点；NaN = 估不出来，只按偏好参加平手 */
    public interface Utility {
        double value(Skill action, SkillContext c);
    }

    /** 有失败记忆的一组动作：做得到的一起比净生命点，机会招由不可用变可用的那一 tick 也进来比 */
    public final class Opportunities {
        private final Selector selector = new Selector();
        private final SkillContext[] contexts = new SkillContext[entries.size()];
        private final boolean[] previous = new boolean[edges.length];
        private final int[] opened = new int[entries.size()];
        private final double[] bids = new double[entries.size()];
        private final double[] likes = new double[entries.size()], usual = new double[entries.size()];
        private SkillContext parent;
        private int order;
        private Map<String, Double> w, centre;

        public Selector selector() { return selector; }
        public SkillContext context(E e) { return contexts[index.get(e.key())]; }
        public void reset() {
            Arrays.fill(previous, false);
            Arrays.fill(seen, false);
        }

        /** weights = 本兵偏好（没列的招不参加），reference = 同一偏好在人群中心的值 */
        public void bind(SkillContext c, int regOrder, Map<String, Double> weights, Map<String, Double> reference) {
            if (parent != c || order != regOrder) {
                parent = c;
                order = regOrder;
                for (int i = 0; i < entries.size(); i++) contexts[i] = entries.get(i).context(c, order);
            }
            w = weights;
            centre = reference;
        }

        private boolean ready(int i) {
            String key = entries.get(i).key();
            return w.containsKey(key) && Proficiency.optionTier(parent.habit, key) > 0 && skills.get(i).ready(contexts[i])
                    && !selector.cooling(key, parent.snap.tick) && skills.get(i).suitability(contexts[i]) > 0;
        }

        /** 有没有被盯着的招（Entry.watched）刚由做不到变成做得到；每 tick 问一次 */
        public boolean answered() {
            boolean any = false;
            for (int i : signals) {
                boolean now = ready(i);
                any |= now && !seen[i];
                seen[i] = now;
            }
            return any;
        }

        // OPEN1228
        public int openings(E current, SkillRun run, boolean pending, boolean inReach) {
            int n = 0;
            for (int j = 0; j < edges.length; j++) {
                int i = edges[j];
                boolean now = ready(i);
                boolean just = now && !previous[j];
                previous[j] = now;
                if (!just) continue;
                E e = entries.get(i);
                if (run != null && (current == e || e.skill().defersTo(current.skill())
                        || pending || current.skill().interruptibility(run) != Interruptibility.ANY)) continue;
                if (!inReach && !e.skill().continuesOutsideReach()) continue;
                opened[n++] = i;
            }
            return n;
        }

        /** 前 n 项刚出现的机会和 running（没有就是照常能出的各招）比一次；选中的是 running 返回它自己。没有能出的为 null */
        public E pick(int n, E running, boolean inReach, Utility utility) {
            Arrays.fill(active, false);
            for (int j = 0; j < n; j++) active[opened[j]] = true;
            if (running != null) active[index.get(running.key())] = true;
            else if (inReach) for (int i : regular) active[i] = ready(i);
            price(utility);
            WeightedChoice.prefCost(bids, active, likes, usual, NeedLayer.Table.get().prefCost());
            int i = WeightedChoice.nearTie(bids, weights, active, NeedLayer.Table.get().tieBand(), parent.rng);
            return at(i);
        }

        /** 局面变了：此刻后果最好的那招，一样好就还是在跑的（没有在跑的为 null）；偏好只管开头怎么选，不拦换招 */
        public E better(E running, Utility utility) {
            int keep = running == null ? -1 : index.get(running.key());
            Arrays.fill(active, false);
            for (int i : regular) active[i] = i == keep || ready(i);
            if (keep >= 0) active[keep] = true;
            price(utility);
            int best = keep;
            for (int i = 0; i < bids.length; i++) if (active[i] && (best < 0 ? !Double.isNaN(bids[i]) : bids[i] > bids[best])) best = i;
            return at(best);
        }

        private void price(Utility utility) {
            for (int i = 0; i < bids.length; i++) {
                if (!active[i]) continue;
                String key = entries.get(i).key();
                likes[i] = w.getOrDefault(key, 0.0);
                usual[i] = centre.getOrDefault(key, 0.0);
                bids[i] = utility == null ? Double.NaN : utility.value(skills.get(i), contexts[i]);
                weights[i] = Math.max(0, likes[i]) * Skill.tierFactor(Proficiency.optionTier(parent.habit, key))
                        * selector.odds(key, parent.snap.tick);
            }
        }
    }
}
