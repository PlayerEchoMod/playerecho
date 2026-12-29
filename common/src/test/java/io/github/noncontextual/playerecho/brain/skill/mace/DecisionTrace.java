package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.*;

import java.util.*;

/**
 * 决策 trace（AC-PARAM-12 ② 起用；第 ① 步的旧 / 新对照随旧路径在第 5 步末删，记录部分留给第 6 步改选招时前后对照）：
 * 一棵习惯树在同一组快照、同一随机流下过 param_layers §4.1 表里的决策入口，逐 tick 记候选集合、解析后权重（按位）、归一概率、选中项：
 * <ul>
 * <li>MainSlot 普通决策点：prefs.engage（128 种桶组合 × 两种可用集）→ 真实 Selector.select（带选项整数档，0.8.3 第 6 步）的 Trace；
 *     机会招 pCrit 按选招三步：低于其余可用招的最高档不启动，同档按 w / (w + 同档其余)；</li>
 * <li>EngageSlot 主选择：真实 EngageSlot.Candidate.weight 的每个候选 + 选项整数档；逃生做法（EscapeSlot.techniques）的可行性与 CandidateSets.weight（四种可用集 × 标签位全无 / 全有）；</li>
 * <li>AirEscape.begin：权重与选项档；WindLunge 起跳（真实 pickWind）的选中项；Descend 失足 / 虚空自救的偏好；</li>
 * <li>③④ 类（AirStrike 持来源武器 spearFall.hold）：读到的值。</li>
 * </ul>
 */
public final class DecisionTrace {
    private static final String[] ENGAGE = {"critTiming", "sprintHit", "plainHit", "axeBreak", "hitSelect", "pCrit", "backstab", "kbDisplacement", "hitBait"};
    private static final String[][] MACE = {{MaceAir.Lift.ELYTRA.key, "elytra"}, {MaceAir.Lift.WIND_HEIGHT.key, "windJump"}, {MaceAir.Lift.WIND_APPROACH.key, "windJump"},
            {MaceAir.Lift.WIND_MOVING.key, "windMoving"}, {MaceAir.Lift.PEARL.key, "pearlWind"},
            {"lungeChase", "lunge"}, {"windLunge:entry", "windLunge.entry"}, {"groundMelee", "ground"}, {"pursue", "mace.pursueWeight"}};
    /** Descend.RESCUE_KEYS / VOID_KEYS 的顺序 */
    private static final String[] RESCUE = {"steer", "water", "block", "wind", "elytra", "pearl"}, VOID = {"elytra", "pearl"};

    private DecisionTrace() {}

    private static String bits(double v) {
        return Long.toHexString(Double.doubleToRawLongBits(v));
    }

    public static List<String> trace(ResolvedProfile p, long seed) {
        List<String> out = new ArrayList<>();
        Rng rng = Rng.seeded(seed ^ 0x7124CEL);
        Snapshot s = new Snapshot();
        SkillContext c = new SkillContext(s, null, null, p, Purpose.ATTACK, rng);
        Map<String, Double> centre = p.prefCentre("engage");
        Map<String, Double> own = p.prefs("engage");
        StringBuilder engage = new StringBuilder("engage ");
        for (String k : ENGAGE) engage.append(k).append('=').append(bits(own.getOrDefault(k, 0.0))).append('/').append(bits(centre.getOrDefault(k, 0.0)))
                .append('@').append(Proficiency.optionTier(p, k)).append(';');
        out.add(engage.toString());
        // EngageSlot 主选择与逃生入口
        Fake pearl = new Fake("escape:windPearl"), lunge = new Fake("escape:windLunge");
        var actions = new MaceAir(t -> ContentRegistry.get().skill("mace").tier(String.valueOf(t)));
        var moves = new HashMap<String, Skill>();
        for (var lift : MaceAir.Lift.values()) moves.put(lift.key, actions.entry(lift));
        moves.put("lungeChase", new LungeChase(null));
        moves.put("windLunge:entry", new WindLunge(null, WindLunge.Kind.ENTRY));
        var esc = new io.github.noncontextual.playerecho.brain.skill.escape.EscapeSlot(null).add(pearl, () -> true).add(lunge, () -> true);
        Map<String, Double> prefs = p.prefs("mace");
        StringBuilder mace = new StringBuilder("mace ");
        for (String[] m : MACE) {
            var candidate = new EngageSlot.Candidate(m[0], moves.get(m[0]), m[0].equals("groundMelee") ? "mace.opener.ground" : m[1]);
            mace.append(m[0]).append('=').append(bits(candidate.weight(p, prefs))).append('@').append(Proficiency.optionTier(p, m[0])).append(';');
        }
        out.add(mace.toString());
        for (int mask = 0; mask < 4; mask++) {
            pearl.ok = (mask & 1) == 0;
            lunge.ok = (mask & 2) == 0;
            StringBuilder sb = new StringBuilder("escapePick ").append(mask).append(' ');
            for (Skill k : esc.techniques()) for (long tags : new long[]{0, -1L})
                sb.append(k.id()).append(k.feasible(c) ? '+' : '-').append(bits(io.github.noncontextual.playerecho.brain.skill.Skill.weight(k, p, tags))).append(';');
            out.add(sb.toString());
        }
        // AirEscape.begin（同 AirEscape 的权重式）
        double eat = p.num("airEat.glide", Double.NaN);
        double[] air = !Double.isNaN(eat) ? new double[]{p.num("airEscape.glide", 0.6) * eat, p.num("airEscape.pearl", 0.4) * (1 - eat)}
                : new double[]{p.num("airEscape.glide", 0.6), p.num("airEscape.pearl", 0.4)};
        out.add("airEscape " + bits(air[0]) + '@' + tier(p, "glide") + ';' + bits(air[1]) + '@' + tier(p, "pearlThrow"));
        // Descend 失足 / 虚空自救：只记偏好；效用比较要下落快照，在 DescendTest / VoidRescueTest 测
        for (var t : Map.of("fallRescue", RESCUE, "voidRescue", VOID).entrySet())
            for (double w : io.github.noncontextual.playerecho.brain.skill.mobility.Descend.prefs(p, t.getKey(), t.getValue())) out.add(t.getKey() + ' ' + bits(w));
        // WindLunge 起跳
        StringBuilder wl = new StringBuilder("windLunge ");
        for (int d = 0; d < 20; d++) wl.append(WindLunge.pickWind(p, d % 4 != 0, rng)).append(',');
        out.add(wl.toString());
        // ③④ 类：只读习惯
        StringBuilder rest = new StringBuilder("hold ");
        for (String k : new String[]{"spear", "sword", "axe", "mace"}) rest.append(k).append('=').append(bits(p.num("spearFall.hold." + k, -1))).append(';');
        out.add(rest.toString());
        return out;
    }

    private static int tier(ResolvedProfile p, String atom) {
        return (int) Math.max(0, Math.min(3, p.num("tier." + atom, 0)));
    }

    private static final class Fake implements DecisionEntryTest.FixtureMove {
        final String id;
        boolean ok = true;
        Fake(String id) { this.id = id; }
        public String id() { return id; }
        public Set<Purpose> purposes() { return Set.of(Purpose.ESCAPE); }
        public boolean ready(SkillContext c) { return ok; }
        public double suitability(SkillContext c) { return 1; }
        public SkillRun start(SkillContext c) { throw new UnsupportedOperationException(); }
        public Interruptibility interruptibility(SkillRun r) { return Interruptibility.ANY; }
        public Status tick(SkillRun r, SkillContext c, IntentSink out) { return Status.SUCCESS; }
    }
}
