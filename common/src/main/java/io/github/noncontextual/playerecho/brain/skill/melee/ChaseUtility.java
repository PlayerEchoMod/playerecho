package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.core.DebugCat;
import io.github.noncontextual.playerecho.brain.core.Mechanics;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.MoveGuard;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;

/**
 * 追打效用（docs/design/chase_utility.md §3）：对手在触及内后退时，疾跑一击 / 地面一击 / 跳劈各自的 U = m − λL + B − τ/C，单位「一下满蓄力伤害」。
 * 纯函数，不读世界；地形只来自快照的 pushEdge / pushDrop。
 */
public final class ChaseUtility {
    public enum Option { SPRINT, GROUND, CRIT }

    public static boolean enabled() {
        return true;
    }

    /** 原版：基础击退、疾跑附加击退、攻击者疾跑一击后的水平速度倍数、地面击退后 vy 上限、实体触及、摔伤起算格数、玩家满血 */
    static final double BASE_KB = 0.4, SPRINT_KB = 0.5, ATTACKER_SLOW = 0.6, KB_VY = 0.4, REACH = 3.0, SAFE_FALL = 3, LETHAL = 20;
    static final double GROUND_FR = MoveGuard.SLIP * MoveGuard.DRAG_XZ, AIR_FR = MoveGuard.DRAG_XZ;
    /** 击退前后对比的模拟长度（tick）：落地后 ~10 tick 内速度差已衰减到 1e-3 以下 */
    static final int SIM = 40;
    static final int CRIT_FROM = Footwork.OPEN.critFrom();

    /**
     * @param reachDist 眼到对手碰撞箱的距离；flee 对手沿 兵→对手 的速度（格 / tick，后退为正）；self 兵自己沿同一方向的速度；
     * due 离出手点的 tick；cooldown 满冷却 tick；pushEdge 对手沿该方向到会摔那一列的距离（没有 = +∞）；pushDrop 那一列的落差（虚空 / 岩浆 = +∞）
     */
    public record Situation(double reachDist, double flee, double self, int due, int cooldown, boolean targetOnGround, double targetVy,
                            double pushEdge, double pushDrop) {}

    /** 本兵习惯 crit.chase.*（defaults.json）：λ、视野 H（tick）、推下去值几下 E */
    public record Params(double weight, double horizon, double edgeHits) {
        public static Params of(HabitView h) {
            return new Params(h.need("crit.chase.weight"), h.need("crit.chase.horizon"), h.need("crit.chase.edgeHits"));
        }
    }

    private ChaseUtility() {}

    static double[] strengths(Option o) {
        return o == Option.SPRINT ? new double[]{BASE_KB, SPRINT_KB} : new double[]{BASE_KB};
    }

    /** 挨这一下比不挨多被推开的水平距离（格，沿 兵→对手）：对手保持逃跑输入，稳态速度 = flee（§3 第 2 条） */
    public static double knockGap(double flee, boolean onGround, double vy0, double... strengths) {
        double v = flee, vy = onGround ? 0 : vy0;
        for (double s : strengths) {
            v = v / 2 + s;
            if (onGround) vy = Math.min(KB_VY, vy / 2 + s);
        }
        double aG = flee * (1 - GROUND_FR), aA = flee * (1 - AIR_FR), x = 0, y = 0;
        boolean air = !onGround || vy > 0;
        for (int i = 0; i < SIM; i++) {
            x += v;
            if (air) {
                y += vy;
                vy = (vy - MoveGuard.GRAVITY) * MoveGuard.DRAG_Y;
                if (y <= 0) air = false;
                v = v * AIR_FR + aA;
            } else v = v * GROUND_FR + aG;
        }
        return x - flee * SIM;
    }

    static int strikeTick(Option o, Situation s) {
        return o == Option.CRIT ? Math.max(s.due, CRIT_FROM) : Math.max(0, s.due);
    }

    /** 一个候选的各项（chase_utility §3）：伤害倍数 m、追击代价 L（乘 λ 前）、地形收益 B、出手 tick τ、合计 U */
    public record Terms(double m, double l, double b, int tau, double u) {}

    /** 出手时够不着（g &gt; 3.0）= 这一下打不出：m = 0、没有击退，只剩等的 τ 与按 g 追回的代价 */
    public static Terms terms(Option o, Situation s, Params p) {
        int c = Math.max(1, s.cooldown);
        int tau = strikeTick(o, s);
        double wait = (double) tau / c;
        double g = (Double.isNaN(s.reachDist) ? REACH : s.reachDist) + (s.flee - s.self) * tau;
        boolean lands = g <= REACH;
        double k = lands ? knockGap(s.flee, s.targetOnGround, s.targetVy, strengths(o)) : 0;
        double m = !lands ? 0 : o == Option.CRIT ? Footwork.CRIT_MULT : 1;
        if (s.pushEdge < Double.POSITIVE_INFINITY) {
            double fall = Double.isInfinite(s.pushDrop) ? LETHAL : Math.max(0, s.pushDrop - SAFE_FALL);
            double reach = s.pushEdge <= 0 ? 1 : Math.min(1, Math.max(0, k) / s.pushEdge);
            double b = p.edgeHits * reach * Math.min(1, fall / LETHAL);
            return new Terms(m, 0, b, tau, m + b - wait);
        }
        double own = lands && o == Option.SPRINT ? (1 - ATTACKER_SLOW) * Math.max(0, s.self) / (1 - GROUND_FR) : 0;
        double close = Primitives.RUN - s.flee;
        double need = Math.max(0, g + k + own - REACH);
        double t = need <= 0 ? 0 : close <= 0 ? p.horizon : Math.min(p.horizon, need / close);
        double l = Math.max(0, t - c) / c;
        return new Terms(m, l, 0, tau, m - p.weight * l - wait);
    }

    public static double utility(Option o, Situation s, Params p) {
        return terms(o, s, p).u();
    }

    private static boolean usable(Option o, boolean sprint, boolean ground, boolean crit) {
        return o == Option.SPRINT ? sprint : o == Option.GROUND ? ground : crit;
    }

    /** 能用的候选里 U 最高的（同分按 CRIT、GROUND、SPRINT 的顺序，即击退少的先）；一个都不能用为 null */
    public static Option best(Situation s, Params p, boolean sprint, boolean ground, boolean crit) {
        return best(sprint, ground, crit, o -> utility(o, s, p));
    }

    private static Option best(boolean sprint, boolean ground, boolean crit, java.util.function.ToDoubleFunction<Option> value) {
        Option pick = null;
        double top = Double.NEGATIVE_INFINITY;
        for (Option o : new Option[]{Option.CRIT, Option.GROUND, Option.SPRINT}) {
            if (!usable(o, sprint, ground, crit)) continue;
            double u = value.applyAsDouble(o);
            if (u > top) {
                top = u;
                pick = o;
            }
        }
        return pick;
    }

    /** MainSlot 出手候选的键（engage 偏好表） */
    public static String key(Option o) {
        return switch (o) {
            case SPRINT -> "sprintHit";
            case GROUND -> "plainHit";
            case CRIT -> "critTiming";
        };
    }

    /** 追打那一格（对手在触及内、在退）的局面；不是这一格为 null */
    public static Situation situation(SkillContext c) {
        Snapshot.EnemyView t = c.target();
        if (t == null || !t.inReach) return null;
        Snapshot.SelfView s = c.self();
        Vec3 away = t.pos.sub(s.pos);
        double h = Math.hypot(away.x(), away.z());
        if (h < 1e-6) return null;
        double retreat = (t.lead().x() * away.x() + t.lead().z() * away.z()) / h;
        if (retreat <= 0) return null;
        return new Situation(t.reachDist, retreat, (s.vel.x() * away.x() + s.vel.z() * away.z()) / h, MeleeSkill.ticksToReady(c),
                Mechanics.ticksToReady(0f, s.attackPerTick, 1.0f), t.onGround, t.lead().y(), t.pushEdge, t.pushDrop);
    }

    public record Prepared(Situation situation, double sprint, double ground, double crit) {
        private double value(Option option) {
            return switch (option) {
                case SPRINT -> sprint;
                case GROUND -> ground;
                case CRIT -> crit;
            };
        }
    }

    public static Prepared prepare(SkillContext c) {
        if (!enabled() || DebugCat.CHASE.on) return null;
        Situation s = situation(c);
        if (s == null) return null;
        Params p = Params.of(c.habit);
        return new Prepared(s, utility(Option.SPRINT, s, p), utility(Option.GROUND, s, p), utility(Option.CRIT, s, p));
    }

    public static String choose(SkillContext c, java.util.function.Predicate<String> available, Prepared prepared) {
        Situation st = situation(c);
        if (st == null) return null;
        Snapshot.SelfView s = c.self();
        boolean sprint = available.test(key(Option.SPRINT)) && s.canSprint && !s.usingItem, ground = available.test(key(Option.GROUND)),
                crit = available.test(key(Option.CRIT));
        if ((sprint ? 1 : 0) + (ground ? 1 : 0) + (crit ? 1 : 0) < 2) return null;
        if (prepared != null && st.equals(prepared.situation()) && !DebugCat.CHASE.on) {
            Option pick = best(sprint, ground, crit, prepared::value);
            return pick == null ? null : key(pick);
        }
        Params p = Params.of(c.habit);
        Option pick = best(st, p, sprint, ground, crit);
        if (DebugCat.CHASE.on) {
            StringBuilder b = new StringBuilder();
            for (Option o : Option.values()) {
                if (!usable(o, sprint, ground, crit)) continue;
                Terms t = terms(o, st, p);
                b.append(String.format(java.util.Locale.ROOT, " %s[m=%.2f L=%.2f B=%.2f tau=%d U=%.2f]", o, t.m(), t.l(), t.b(), t.tau(), t.u()));
            }
            ModLog.LOG.info("[chase] t{} reach={} flee={} self={} due={} C={} edge={} drop={}{} -> {}", c.snap.tick,
                    String.format(java.util.Locale.ROOT, "%.2f", st.reachDist()), String.format(java.util.Locale.ROOT, "%.3f", st.flee()),
                    String.format(java.util.Locale.ROOT, "%.3f", st.self()), st.due(), st.cooldown(), st.pushEdge(), st.pushDrop(), b, pick);
        }
        return pick == null ? null : key(pick);
    }
}
