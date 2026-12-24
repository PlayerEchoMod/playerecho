package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.HealingFood;
import io.github.noncontextual.playerecho.brain.core.Mechanics;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;

/**
 * UTIL1211 第 3 步（docs/design/utility_unify_1211.md §第 3 步）：打 / 回血 / 避险三个战斗需要在窗口 H 内的期望血量差（生命点），
 * 与进攻层同一货币。只读兵感知得到的：看得见的敌人的距离、手上武器类别、挥手节奏、朝向，自己的血量、吸收、护甲、身上的回血物
 */
public final class NeedValue {
    private NeedValue() {}

    public static final double H = AttackUtility.HORIZON;
    /** 对手跑近的速度（格/tick，疾跑） */
    static final double CLOSE_SPEED = 0.28;
    /** 近战触及（格） */
    static final double REACH = 3.0;
    /** 没看到挥手节奏时的出手间隔（tick） */
    static final double SWING = 12.5;
    /** 背对我（facingDot < FACING）的对手出手打折 */
    static final double FACING = 0.5, AWAY = 0.6;
    /** 弓弩：每 RANGED_PERIOD tick 一发，命中率 RANGED_HIT */
    static final double RANGED_PERIOD = 25, RANGED_HIT = 0.5, RANGED_DMG = 9;
    /** 避险时远程仍打中的份额；近战对手每人最多再挨 ESCAPE_HITS 下（正在挥的那一下，之后同速疾跑追不上） */
    static final double LEAK = 0.35, ESCAPE_HITS = 1;
    /** 死的代价（生命点）：失去的不只是这条命的血，还有之后整场的输出 */
    public static final double DEATH = 40;
    /** 致死概率 S 形的宽度（生命点）：伤害估计的误差量级 */
    static final double DEATH_SPREAD = 2;
    /** 对手主手武器类别的一下原始伤害（未过护甲；原版满蓄力，不计附魔）；null = 空手或看不出 */
    static double hit(String cls) {
        if (ranged(cls)) return RANGED_DMG;
        double d = Mechanics.baseDamage(cls);
        return d > 1 ? d : UNKNOWN_HIT;
    }

    /** 对手空手或看不出手上是什么时一下按几点估 */
    static final double UNKNOWN_HIT = 2;

    /** 窗口 H 内我挨的期望伤害（过护甲）：看得见或记得在哪的敌人逐个相加 */
    public static double incoming(Snapshot s) {
        return taken(s, false);
    }

    /** 避险时挨的：近战每人至多 ESCAPE_HITS 下，远程 × LEAK */
    public static double fleeing(Snapshot s) {
        return taken(s, true);
    }

    private static double taken(Snapshot s, boolean flee) {
        double sum = 0;
        for (Snapshot.EnemyView e : s.locatedEnemies()) {
            double n = hits(e);
            if (flee) n = ranged(e) ? n * LEAK : Math.min(n, ESCAPE_HITS);
            sum += DiveForecast.afterArmor(hit(weapon(e)), s.self.armor, s.self.toughness, 0, s.self.protEpf, s.self.resistance) * n;
        }
        return sum;
    }

    static boolean ranged(Snapshot.EnemyView e) {
        return ranged(weapon(e));
    }

    /** 看得见时手上的，看不见时最后看见的（HUM1223） */
    private static String weapon(Snapshot.EnemyView e) {
        return e.visible ? e.mainHandClass : e.lastMainClass;
    }

    static boolean ranged(String cls) {
        return "bow".equals(cls) || "crossbow".equals(cls);
    }

    /** 这名敌人窗口 H 内打中我的期望次数 */
    static double hits(Snapshot.EnemyView e) {
        double away = e.visible && e.facingDot < FACING ? AWAY : 1;
        if (ranged(e)) return H / RANGED_PERIOD * RANGED_HIT * away;
        double gap = Float.isFinite(e.swingInterval) && e.swingInterval > 0 ? e.swingInterval
                : weapon(e) == null ? SWING : Mechanics.attackCooldownTicks(weapon(e));
        double eta = Math.max(0, e.dist - REACH) / CLOSE_SPEED;
        return Math.max(0, H - eta) / Math.max(1, gap) * away;
    }

    /** 护甲与盾牌耐久磨损折算为生命点当量的系数（按原版下界合金甲含耐久 III / 盾 336 耐久标定：满甲 0.01、举盾 0.04） */
    static final double ARMOR_WEAR_SHARE = 0.01, SHIELD_WEAR_SHARE = 0.04;

    /** 对手护甲与盾牌耐久磨损的生命点当量（裸装未举盾为 0） */
    public static double durabilityWear(Snapshot.EnemyView t, double rawDamage) {
        if (t == null || rawDamage <= 0) return 0;
        double armor = t.armor > 0 ? rawDamage * ARMOR_WEAR_SHARE * Math.min(1.0, t.armor / 20.0) : 0;
        double shield = (t.blocking || t.raising) ? rawDamage * SHIELD_WEAR_SHARE : 0;
        return armor + shield;
    }

    /** 我在窗口 H 内对目标的期望伤害：近战（含走近）与追的较大者（进攻层同一口径），过目标看得见的护甲，并计入护甲/盾牌耐久磨损当量 */
    public static double dealt(Snapshot s) {
        Snapshot.EnemyView t = s.target();
        if (t == null) return 0;
        double melee = AttackUtility.meleeDamage(s, 0.25);
        double raw = Math.max(melee, melee + AttackUtility.chaseDamage(s));
        return dealt(t, raw, s.inv.bestMeleeDmg > 0 ? s.inv.bestMeleeDmg : 10);
    }

    public static double readyHit(Snapshot s) {
        Snapshot.EnemyView t = s.target();
        double per = s.inv.bestMeleeDmg;
        if (t == null || !t.visible || !t.inReach || s.self.usingItem || per <= 0
                || s.self.sinceSwing + 1 < s.self.attackPerTick) return 0;
        return dealt(t, per, per);
    }

    private static double dealt(Snapshot.EnemyView t, double raw, double per) {
        double hpDmg = raw * DiveForecast.afterArmor(per, t.armor, t.toughness, 0, 0, -1) / per;
        return hpDmg + durabilityWear(t, raw);
    }

    /** 每 tick 挨的期望伤害 */
    public static double rate(Snapshot s) {
        return incoming(s) / H;
    }

    /** 读条动作剩余 remainingTicks 时是否值得咬牙做完：未来挨的期望伤害 + 致死风险 < 完成收益 */
    public static boolean finishWorth(Snapshot s, int remainingTicks, double finishValue) {
        if (remainingTicks <= 0) return true;
        double taken = during(s, incoming(s), remainingTicks);
        double risk = DEATH * death(taken, s.self.hp + s.self.absorption);
        return taken + risk < finishValue;
    }

    /** 耗一件 item 的稀缺代价（生命点当量，ItemValue）；null = 不耗 */
    public static double cost(Snapshot s, String item) {
        return item == null ? 0 : io.github.noncontextual.playerecho.brain.core.ItemValue.consumeCost(item, Math.max(1, s.inv.count(item)));
    }

    /** 回血做法的期望血量差：窗口内到手的 gain − 忙着（吃 / 扔 / 拉开）的 busy tick 里挨的（含致死风险）− 耗的道具 */
    public static double heal(Snapshot s, double gain, double busy, double itemCost) {
        double taken = during(s, incoming(s), busy);
        return gain - taken - itemCost - DEATH * death(taken, s.self.hp + s.self.absorption);
    }

    /** 忙 busy tick 里挨的：每窗口 ordinary 按时间摊，与这段里会落下的重锤取大 */
    private static double during(Snapshot s, double ordinary, double busy) {
        return Math.max(ordinary * busy / H, smashDuring(s, busy));
    }

    /** 忙完 busy tick，窗口剩下的时间接着打出的伤害；out = 整个窗口的 */
    private static double rest(double out, double busy) {
        return out * Math.max(0, 1 - busy / H);
    }

    /** 留在战斗里：窗口内净得 net、挨 in、dies 的可能倒下，活下来再按 ehp 看胜负 */
    private static double stand(double net, double in, double dies, double ehp, double out, double foe) {
        return net - in - DEATH * dies + DEATH * (1 - dies) * (1 - 2 * lose(ehp, in, out, foe));
    }

    // MC1223
    public static double smashDuring(Snapshot s, double ticks) {
        return s.smashDue >= s.tick && s.smashDue - s.tick < ticks ? s.smashDamage : 0;
    }

    // CHAIN1223
    public static double exposureCost(Snapshot s, double ticks, double ordinary) {
        double hit = Math.max(ordinary, smashDuring(s, ticks));
        double hp = s.self.hp + s.self.absorption;
        if (lethalBefore(s, ticks)) return Double.POSITIVE_INFINITY;
        return hit + DEATH * (death(hit, hp) - death(0, hp));
    }

    public static boolean lethalBefore(Snapshot s, double ticks) {
        double hit = smashDuring(s, ticks);
        return hit > 0 && hit >= s.self.hp + s.self.absorption;
    }

    public static boolean lethalDuringMeal(Snapshot s) {
        return lethalBefore(s, healDelay(s));
    }

    private static int healDelay(Snapshot s) {
        return s.self.activeConsumable ? Math.max(0, s.self.useLeft) : HealingFood.EAT_TICKS;
    }

    public static boolean finishHeal(Snapshot s, boolean splash) {
        int busy = splash ? (int) THROW_TICKS : healDelay(s);
        return finishWorth(s, busy, splash ? splashGain(s) : HealingFood.healGain(s));
    }

    /** 原地吃金苹果 */
    public static double eatHere(Snapshot s) {
        return heal(s, HealingFood.mealValue(s, H), HealingFood.EAT_TICKS, cost(s, io.github.noncontextual.playerecho.brain.core.ItemIds.GOLDEN_APPLE)) + rest(dealt(s), HealingFood.EAT_TICKS);
    }

    /**
     * 先拉开（exposure tick、耗 item）再回血：拉开后不再挨打，吃金苹果到手的按晚到手打折（HUM1223），喷治疗药是落地那一下；
     * 只算身上真有的那种（两种都有取较好的，拉开后回血层按同一估值再挑），都没有就只剩拉开的代价
     */
    public static double gapThenEat(Snapshot s, double exposure, String item) {
        double v = heal(s, 0, exposure, cost(s, item)), out = dealt(s), trip = exposure + Displacement.SAFE_GAP / CLOSE_SPEED;
        if (HealingFood.healPays(s))
            v = Math.max(v, heal(s, HealingFood.mealValue(s, H) * H / (H + Math.max(0, exposure)), exposure, cost(s, item) + cost(s, io.github.noncontextual.playerecho.brain.core.ItemIds.GOLDEN_APPLE)) + rest(out, trip + HealingFood.EAT_TICKS));
        if (s.buff.hasHealing(s.inv)) v = Math.max(v, heal(s, splashGain(s), exposure + SPLASH_TICKS, cost(s, item) + splashCost(s)) + rest(out, trip + SPLASH_TICKS));
        return v;
    }

    /** 喷溅治疗 II 脚下一瓶回的血；从换药、低头到加血的 tick；药已在手上时低头扔到落地的 tick */
    static final double SPLASH_HEAL = io.github.noncontextual.playerecho.brain.core.StyleDrift.SPLASH_HEAL, SPLASH_TICKS = 10, THROW_TICKS = 4;

    /** 喷治疗药 */
    public static double splashHeal(Snapshot s) {
        return heal(s, splashGain(s), SPLASH_TICKS, splashCost(s)) + rest(dealt(s), SPLASH_TICKS);
    }

    private static double splashGain(Snapshot s) {
        return Math.min(Math.max(0, s.self.maxHp - s.self.hp), SPLASH_HEAL);
    }

    private static double splashCost(Snapshot s) {
        return io.github.noncontextual.playerecho.brain.core.ItemValue.consumeCost("potion", Math.max(1, s.inv.count(Snapshot.BuffView.HEALING)));
    }

    /** 避险做法的期望血量差：拉开前还在挨打的 exposure tick（含致死风险）+ 耗的道具 */
    public static double escape(Snapshot s, double exposure, String item) {
        double taken = rate(s) * exposure;
        return -taken - cost(s, item) - DEATH * death(taken, s.self.hp + s.self.absorption);
    }

    /**
     * 一直打下去我先倒的概率（UTIL1211 3e）：双方按窗口里的掉血速度各自还撑多久，lose = 对手撑的 / (我撑的 + 对手撑的)。
     * 只看 H 内会不会死的话势均力敌时「打」恒不亏、避险恒亏（utility_unify_1211.md 3e）
     */
    public static double lose(double ehp, double in, double dealt, double foe) {
        if (in <= 1e-6) return 0;
        double mine = ehp / in, theirs = dealt <= 1e-6 ? Double.POSITIVE_INFINITY : foe / dealt;
        return Double.isInfinite(theirs) ? 1 : theirs / (mine + theirs);
    }

    /** 挨 taken 时这条命没了的概率（平滑） */
    public static double death(double taken, double ehp) {
        return 1 / (1 + Math.exp(-(taken - ehp) / DEATH_SPREAD));
    }

    /**
     * 写 s.needValue：FIGHT / HEAL / AVOID 三格为窗口 H 内期望血量差（生命点）− DEATH × 窗口内致死概率 + 活过窗口后留在战斗里的胜负
     * （打 / 吃完接着打：DEATH × (1 − die) × (1 − 2·lose)；拉开（吃完）再回来：同式取 max(0, ·)，划不来就不回来），其余为 NaN。HEAL 只在身上有划算的回血物时估值（修甲之类的 HEAL 不在这一口径里，NaN = 照标签分）
     */
    public static void fill(Snapshot s) {
        double[] v = s.needValue;
        java.util.Arrays.fill(v, Double.NaN);
        double ordinary = incoming(s);
        double in = Math.max(ordinary, smashDuring(s, H));
        double away = fleeing(s), ehp = s.self.hp + s.self.absorption + (s.buff.healInFlight ? splashGain(s) : 0), die = death(in, ehp), out = dealt(s), foe = s.foeEhp;
        // 死了的那部分窗口打不出伤害：按一半算（平均死在窗口中间）
        v[Need.FIGHT.ordinal()] = stand(out * (1 - 0.5 * die), in, die, ehp, out, foe);
        boolean heals = HealingFood.healPays(s), splash = !s.buff.healInFlight && s.buff.hasHealing(s.inv);
        double gain = Math.max(heals ? HealingFood.mealValue(s, H) : 0, splash ? splashGain(s) : 0), dieAway = death(away, ehp);
        // 3g（utility_unify_1211.md）：拉开吃回 gain 后回不回来打由自己定，胜负项取 max(0, ·)
        v[Need.AVOID.ordinal()] = -away - DEATH * dieAway + DEATH * (1 - dieAway) * Math.max(0, 1 - 2 * lose(Math.max(0, ehp - away) + gain, in, out, foe));
        if (heals) {
            // HEALHYST1212（utility_unify_1211.md）：没在回血按窗口 H 内到手的算，在回血按这一口全部到手算
            double meal = HealingFood.mealValue(s, H), session = s.need == Need.HEAL ? HealingFood.healGain(s) : meal;
            // MC1223 C1
            int delay = healDelay(s);
            double before = during(s, ordinary, delay);
            // SPAR10
            double received = s.target() != null && s.target().knownMace
                    ? HealingFood.windowGain(s, H + HealingFood.EAT_TICKS - delay) : session;
            double dieEating = Math.max(death(before, ehp), death(in, ehp + received));
            // SPAR9
            if (s.target() != null && s.target().knownMace && s.self.onGround && !s.target().inReach) {
                double eta = SwitchCost.meleeEta(s, AttackUtility.closingSpeed(s));
                double lost = Math.min(1, Math.max(0, eta) / Math.max(1, delay));
                double safe = (1 - death(before, ehp)) * Math.max(0, session - before);
                v[Need.FIGHT.ordinal()] -= lost * safe * Math.min(1, session / Math.max(1, ehp));
            }
            double value = session - dieEating * Math.max(0, session - received);
            v[Need.HEAL.ordinal()] = stand(value + rest(out, delay) * (1 - 0.5 * dieEating), in, dieEating, ehp + value, out, foe);
        }
        if (splash) {
            // LOWHP1223：扔完这一瓶，窗口剩下的时间接着打
            double got = splashGain(s), before = during(s, ordinary, SPLASH_TICKS);
            double dies = Math.max(death(before, ehp), death(in, ehp + got));
            double value = stand(got - splashCost(s) + rest(out, SPLASH_TICKS) * (1 - 0.5 * dies), in, dies, ehp + got, out, foe);
            v[Need.HEAL.ordinal()] = heals ? Math.max(value, v[Need.HEAL.ordinal()]) : value;
        }
    }
}
