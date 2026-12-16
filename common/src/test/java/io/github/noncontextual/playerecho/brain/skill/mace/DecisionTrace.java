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
 * <li>MainSlot 普通决策点：prefs.engage（128 种桶组合 × 两种可用集 × 漂移 0 / 0.5）→ StyleDrift.weigh → 真实 Selector.select（带选项整数档，0.8.3 第 6 步）的 Trace；
 *     机会招 pCrit 按选招三步：低于其余可用招的最高档不启动，同档按 w / (w + 同档其余)；</li>
 * <li>EngageSlot 主选择：真实 EngageSlot.weight 的每个候选（被击增益 0 / 1）+ 选项整数档 + TierPick；逃生做法（EscapeSlot.techniques）的可行性与 CandidateSets.weight（四种可用集 × 标签位全无 / 全有）；</li>
 * <li>AirEscape.begin、Descend 失足 / 虚空自救、WindLunge 起跳（真实 pickWind）：选项档、TierPick 三步后的概率与选中项（每种可用集）；</li>
 * <li>③④ 类（AirStrike 持来源武器 spearFall.hold、下高处顺序 descend.order）：读到的值。</li>
 * </ul>
 */
public final class DecisionTrace {
    private static final String[] ENGAGE = {"critTiming", "sprintHit", "plainHit", "axeBreak", "hitSelect", "pCrit", "backstab", "kbDisplacement", "hitBait"};
    private static final String[][] MACE = {{MaceAir.Lift.ELYTRA.key, "elytra"}, {MaceAir.Lift.WIND_HEIGHT.key, "windJump"}, {MaceAir.Lift.WIND_APPROACH.key, "windJump"},
            {MaceAir.Lift.WIND_MOVING.key, "windMoving"}, {MaceAir.Lift.PEARL.key, "pearlWind"}, {MaceAir.Lift.PEARL_ANGLED.key, "pearlWindAngled"},
            {"lungeChase", "lunge"}, {"windLunge:entry", "windLunge.entry"}, {"groundMelee", "ground"}, {"pursue", "mace.pursueWeight"}};
    /** Descend.RESCUE_KEYS / VOID_KEYS 的顺序 */
    private static final String[] RESCUE = {"steer", "water", "block", "wind", "elytra", "pearl"}, VOID = {"elytra", "pearl"};

    private DecisionTrace() {}

    /** 偏好表 when 条件用到的桶变量全组合 × 4 种手持（32 × 4 = 128 组） */
    public static List<Map<String, Object>> buckets() {
        List<Map<String, Object>> out = new ArrayList<>();
        String[] weapons = {"sword", "axe", "mace", "hand"};
        for (int m = 0; m < 32; m++) for (String w : weapons) {
            Map<String, Object> b = new HashMap<>();
            b.put("targetBlocking", (m & 1) != 0);
            b.put("airborne", (m & 2) != 0);
            b.put("chaseCrit", (m & 4) != 0);
            b.put("cutOffFront", (m & 8) != 0);
            b.put("encircleOut", (m & 16) != 0);
            b.put("weapon", w);
            b.put("kitClass", w.equals("mace") ? "mace" : "sword");
            out.add(b);
        }
        return out;
    }

    private static String bits(double v) {
        return Long.toHexString(Double.doubleToRawLongBits(v));
    }

    public static List<String> trace(ResolvedProfile p, long seed, List<Map<String, Object>> buckets) {
        List<String> out = new ArrayList<>();
        Rng rng = Rng.seeded(seed ^ 0x7124CEL);
        Snapshot s = new Snapshot();
        SkillContext c = new SkillContext(s, null, null, p, Purpose.ATTACK, rng);
        // MainSlot：普通决策点 + 机会招
        Selector.Params params = new Selector.Params(p.num("select.cutFrac", 0.25), p.num("select.commitment", 0.3), (int) p.num("select.failCooldown", 10), p.renorm("engage"), Proficiency.k(p));
        for (Map<String, Object> b : buckets) for (double ks : new double[]{0, 0.5}) {
            Map<String, Double> w = StyleDrift.weigh(p.prefs("engage", b), ks, p, "engage");
            for (int mask = 0; mask < 2; mask++) {
                List<Selector.Candidate> sc = new ArrayList<>();
                for (int k = 0; k < ENGAGE.length; k++) {
                    boolean ready = !ENGAGE[k].equals("pCrit") && !(mask == 1 && k == 0);
                    sc.add(Selector.Candidate.of(ENGAGE[k], ready, ready ? 1 : 0, w.getOrDefault(ENGAGE[k], 0.0), Proficiency.optionTier(p, ENGAGE[k])));
                }
                Selector sel = new Selector();
                Selector.Candidate pick = sel.select(s.tick++, sc, params, null, rng);
                StringBuilder sb = new StringBuilder("engage ").append(b).append(ks).append(mask).append(' ');
                for (Selector.Row r : sel.lastTrace().rows()) sb.append(r.key()).append(r.gate()).append(bits(r.weight())).append('/').append(bits(r.p())).append(';');
                out.add(sb.append(" -> ").append(pick == null ? "-" : pick.key()).toString());
            }
            double wk = w.getOrDefault("pCrit", 0.0), rest = 0;
            int tk = Proficiency.optionTier(p, "pCrit");
            boolean higher = false;
            for (String k : ENGAGE) {
                if (k.equals("pCrit") || w.getOrDefault(k, 0.0) <= 0) continue;
                int to = Proficiency.optionTier(p, k);
                if (to > tk) higher = true;
                else if (to == tk) rest += w.getOrDefault(k, 0.0);
            }
            double q = higher || wk <= 0 ? 0 : wk / (wk + rest);
            out.add("chance " + bits(wk) + " " + tk + (higher ? "<" : "=") + " " + bits(q) + " " + (rng.nextDouble() < q));
        }
        // EngageSlot 主选择与逃生入口
        Fake pearl = new Fake("escape:windPearl"), lunge = new Fake("escape:windLunge");
        EngageSlot slot = new EngageSlot(List.of(), new MaceAir(t -> ContentRegistry.get().skill("mace").tier(String.valueOf(t))), null, null);
        var esc = new io.github.noncontextual.playerecho.brain.skill.escape.EscapeSlot(null, () -> true).mace(new io.github.noncontextual.playerecho.brain.skill.escape.EscapeSlot.Candidate("escape:windPearl", pearl),
                new io.github.noncontextual.playerecho.brain.skill.escape.EscapeSlot.Candidate("escape:windLunge", lunge), () -> true);
        Map<String, Double> prefs = p.prefs("mace", Map.of());
        for (boolean struck : new boolean[]{false, true}) {
            double[] ws = new double[MACE.length];
            int[] tr = new int[MACE.length];
            boolean[] ok = new boolean[MACE.length];
            StringBuilder sb = new StringBuilder("mace ").append(struck).append(' ');
            for (int k = 0; k < MACE.length; k++) {
                ws[k] = slot.weight(MACE[k][0], MACE[k][1], c, prefs);
                tr[k] = Proficiency.optionTier(p, MACE[k][0]);
                ok[k] = true;
                sb.append(MACE[k][0]).append('=').append(bits(ws[k])).append('@').append(tr[k]).append(';');
            }
            for (int d = 0; d < 20; d++) sb.append(TierPick.pick(ws, ok, tr, Proficiency.k(p), rng)).append(',');
            out.add(sb.toString());
        }
        for (int mask = 0; mask < 4; mask++) {
            pearl.ok = (mask & 1) == 0;
            lunge.ok = (mask & 2) == 0;
            StringBuilder sb = new StringBuilder("escapePick ").append(mask).append(' ');
            for (Skill k : esc.techniques()) for (long tags : new long[]{0, -1L})
                sb.append(k.id()).append(k.feasible(c) ? '+' : '-').append(bits(io.github.noncontextual.playerecho.brain.skill.Skill.weight(k, p, tags))).append(';');
            out.add(sb.toString());
        }
        // AirEscape.begin（同 AirEscape 的权重式，0.8.3 起无档位乘数、按最高档筛）
        double eat = p.num("airEat.glide", Double.NaN);
        double[] air = !Double.isNaN(eat) ? new double[]{p.num("airEscape.glide", 0.6) * eat, p.num("airEscape.pearl", 0.4) * (1 - eat)}
                : new double[]{p.num("airEscape.glide", 0.6), p.num("airEscape.pearl", 0.4)};
        out.add(choice("airEscape", air, new int[]{tier(p, "glide"), tier(p, "pearlThrow")}, Proficiency.k(p), rng));
        // Descend 失足 / 虚空自救（同 Descend 的权重式与选项档）
        double[] fall = new double[RESCUE.length], voidW = new double[VOID.length];
        int[] fallT = new int[RESCUE.length], voidT = new int[VOID.length];
        String[] rescueKey = {"rescue:steer", "place", "place", "windThrow", "glide", "pearlThrow"}, voidKey = {"glide", "pearlThrow"};
        for (int k = 0; k < RESCUE.length; k++) {
            fall[k] = p.num("fallRescue.unit." + RESCUE[k], p.num("fallRescue.w." + RESCUE[k], 0));
            fallT[k] = Proficiency.optionTier(p, rescueKey[k]);
        }
        for (int k = 0; k < VOID.length; k++) {
            voidW[k] = p.num("voidRescue.unit." + VOID[k], p.num("voidRescue.w." + VOID[k], 1));
            voidT[k] = Proficiency.optionTier(p, voidKey[k]);
        }
        out.add(choice("fallRescue", fall, fallT, Proficiency.k(p), rng));
        out.add(choice("voidRescue", voidW, voidT, Proficiency.k(p), rng));
        // WindLunge 起跳
        StringBuilder wl = new StringBuilder("windLunge ");
        for (int d = 0; d < 20; d++) wl.append(WindLunge.pickWind(p, d % 4 != 0, rng)).append(',');
        out.add(wl.toString());
        // ③④ 类：只读习惯
        StringBuilder rest = new StringBuilder("hold ");
        for (String k : new String[]{"spear", "sword", "axe", "mace"}) rest.append(k).append('=').append(bits(p.num("spearFall.hold." + k, -1))).append(';');
        out.add(rest.append(" order ").append(p.str("descend.order", "-")).toString());
        return out;
    }

    private static int tier(ResolvedProfile p, String atom) {
        return (int) Math.max(0, Math.min(3, p.num("tier." + atom, 0)));
    }

    /** 每种可用集（逐个去掉一项、全可用）各记权重、档、三步后的概率与 10 次选中 */
    private static String choice(String tag, double[] w, int[] tier, double k, Rng rng) {
        StringBuilder sb = new StringBuilder(tag).append(' ');
        for (int i = 0; i < w.length; i++) sb.append(bits(w[i])).append('@').append(tier[i]).append(';');
        for (int drop = -1; drop < w.length; drop++) {
            boolean[] ok = new boolean[w.length];
            for (int i = 0; i < ok.length; i++) ok[i] = i != drop;
            sb.append(" |").append(drop).append(':');
            for (double q : TierPick.probabilities(w, ok, tier, k)) sb.append(bits(q)).append(';');
            for (int d = 0; d < 10; d++) sb.append(TierPick.pick(w, ok, tier, k, rng)).append(',');
        }
        return sb.toString();
    }

    private static final class Fake implements Skill {
        final String id;
        boolean ok = true;
        Fake(String id) { this.id = id; }
        public String id() { return id; }
        public Set<Purpose> purposes() { return Set.of(Purpose.ESCAPE); }
        public boolean ready(SkillContext c) { return ok; }
        public double suitability(SkillContext c) { return 1; }
        public Range effectiveRange(SkillContext c) { return new Range(0, 6); }
        public SkillRun start(SkillContext c) { throw new UnsupportedOperationException(); }
        public Interruptibility interruptibility(SkillRun r) { return Interruptibility.ANY; }
        public Status tick(SkillRun r, SkillContext c, IntentSink out) { return Status.SUCCESS; }
    }
}
