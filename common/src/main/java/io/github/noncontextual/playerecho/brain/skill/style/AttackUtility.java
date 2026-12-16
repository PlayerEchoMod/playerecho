package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Blast;
import io.github.noncontextual.playerecho.brain.core.BlastCost;
import io.github.noncontextual.playerecho.brain.core.BurstThreat;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.MovementPolicy;
import io.github.noncontextual.playerecho.brain.core.ShieldFront;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;

/**
 * 统一进攻效用函数（docs/design/unified_attack_utility_1209.md）：
 * 将近战、弓、弩、TNT 矿车、三叉戟、重锤/空战换算到同一物理货币——未来战术窗口 H = 40 tick 内的期望有效伤害，
 * 再经平滑幂次锐化为 CandidateSets 的 selectionFactor，消除 FIGHT 人工多层兜底与距离硬门错配（C1/C4/C6）。
 */
public final class AttackUtility {
    private AttackUtility() {}

    /** 统一战术评估窗口（tick，2.0 秒） */
    public static final double HORIZON = 40.0;
    /** 归一化基准伤害（窗口内 20 伤害 = 1.0 倍基准权重） */
    public static final double BASELINE = 20.0;
    /** 幂次锐化指数：压低显著劣势招式权重，保留势均力敌区间的性格偏好抽签 */
    public static final double SHARPEN = 2.5;
    /** 可行候选底权：确保唯一可行招式（如无远程追 20 格逃敌）仍能执行 */
    public static final double FLOOR = 0.01;

    private static final double DEFAULT_MELEE_DMG = 10.0;
    private static final double DEFAULT_MELEE_CD = 12.5;
    private static final double DEFAULT_BOW_DMG = 17.0;
    private static final double CROSSBOW_DMG = 13.0;
    /** 带烟火之星的烟花一发：5 + 2 × 星数，将军黑烟花 7 星（NullKits.blackRockets）；多发同 tick 受伤冷却只算一发 */
    private static final double ROCKET_DMG = 19.0;
    /** 自己在空中时弓 / 弩的命中率倍数（UTIL1211） */
    private static final double AIR_AIM = 0.5;
    private static final double TNT_CART_BURST_DMG = 42.0;
    private static final double TRIDENT_DMG = 10.5;
    private static final double MACE_AIR_BURST_DMG = 34.0;

    /** 目标朝我逼近的径向水平速度（格/tick；正 = 逼近，负 = 后撤） */
    public static double closingSpeed(Snapshot s) {
        var t = s == null ? null : s.target();
        if (t == null) return 0;
        double dx = s.self.pos.x() - t.pos.x();
        double dz = s.self.pos.z() - t.pos.z();
        double h = Math.hypot(dx, dz);
        if (h < 1e-4) return 0;
        return (t.estVel.x() * dx + t.estVel.z() * dz) / h;
    }

    /** 期望伤害 -> 平滑选择权重因子（单调递增、无硬门，最低 FLOOR） */
    public static double toWeight(double expectedDamage) {
        if (expectedDamage <= 0) return FLOOR;
        return Math.max(FLOOR, Math.pow(expectedDamage / BASELINE, SHARPEN));
    }

    /** 近战在窗口 H 内的期望有效伤害 */
    public static double meleeDamage(Snapshot s, double critRate) {
        if (s == null || s.target() == null) return 0;
        double closing = closingSpeed(s);
        double eta = SwitchCost.meleeEta(s, closing);
        if (!Double.isFinite(eta) || eta >= HORIZON) return 0;
        double dmg = s.inv.bestMeleeDmg > 0 ? s.inv.bestMeleeDmg : DEFAULT_MELEE_DMG;
        double cd = s.inv.bestMeleeCd > 0 ? s.inv.bestMeleeCd : DEFAULT_MELEE_CD;
        double hits = 1.0 + Math.max(0.0, HORIZON - eta) / cd;
        return dmg * (1.0 + 0.5 * critRate) * hits;
    }

    /** 追（CART1211）：到了以后近战窗口 H 内的伤害 × e^(−走到的 tick / H)，减去近战自己（含走近）已算到的；走不到（逃得比我快）为 0 */
    public static double chaseDamage(Snapshot s) {
        if (s == null || s.target() == null) return 0;
        double eta = SwitchCost.meleeEta(s, closingSpeed(s));
        if (!Double.isFinite(eta)) return 0;
        double dmg = s.inv.bestMeleeDmg > 0 ? s.inv.bestMeleeDmg : DEFAULT_MELEE_DMG;
        double cd = s.inv.bestMeleeCd > 0 ? s.inv.bestMeleeCd : DEFAULT_MELEE_CD;
        return Math.max(0, dmg * (1.0 + HORIZON / cd) * Math.exp(-eta / HORIZON) - meleeDamage(s, 0.25));
    }

    public static double chaseFactor(Snapshot s) {
        return toWeight(chaseDamage(s));
    }


    /** 近战族 selectionFactor（knock/crit 并行时传 share=0.5 避免近战总权重相对单条目远程被双倍计数） */
    public static double meleeFactor(Snapshot s, double critRate, double share) {
        return toWeight(meleeDamage(s, critRate)) * share;
    }

    /** 弓在窗口 H 内的期望有效伤害（乘上既有 OpenRisk 暴露折扣 keep） */
    public static double bowDamage(Snapshot s, double shotInTicks, double periodTicks, double openKeep) {
        var t = s == null ? null : s.target();
        if (t == null || openKeep <= 0) return 0;
        if (shotInTicks >= HORIZON) return 0;
        double hitProb = BOW.hit(t.dist);
        if (ShieldFront.raisedAt(t, s.self.pos)) hitProb *= BOW.shield();
        if (!s.self.onGround) hitProb *= AIR_AIM; // UTIL1211
        double dmg = s.inv.bowPowerDmg > 0 ? s.inv.bowPowerDmg : DEFAULT_BOW_DMG;
        double shots = 1.0 + Math.max(0.0, HORIZON - shotInTicks) / Math.max(8.0, periodTicks);
        return hitProb * dmg * shots * openKeep + antiMace(s, BOW) * openKeep;
    }

    /** 弓 selectionFactor：保持 openKeep == 0 时严格为 0，其余经统一期望伤害锐化 */
    public static double bowFactor(Snapshot s, double shotInTicks, double periodTicks, double openKeep) {
        if (openKeep <= 0) return 0;
        return toWeight(bowDamage(s, shotInTicks, periodTicks, openKeep));
    }

    /** 弩在窗口 H 内的期望有效伤害（已装填瞬间出手 vs 未装填重装暴露惩罚） */
    public static double crossbowDamage(Snapshot s) {
        var t = s == null ? null : s.target();
        if (t == null) return 0;
        boolean loaded = s.host.shooterTicks == 0;
        double firstShot = s.host.shooterTicks == Integer.MAX_VALUE ? 20.0 : Math.max(2, s.host.shooterTicks);
        double period = 24.0;
        double hitProb = CROSSBOW.hit(t.dist);
        if (ShieldFront.raisedAt(t, s.self.pos)) hitProb *= CROSSBOW.shield();
        if (!s.self.onGround) hitProb *= AIR_AIM;
        double risk = BurstThreat.openRisk(s, loaded ? 4 : 18, 0, Primitives.HURT_TICKS);
        double exposure = loaded ? Math.max(0.55, 1.0 - 0.35 * risk) : Math.max(0.15, 1.0 - 0.75 * risk);
        double shots = 1.0 + Math.max(0.0, HORIZON - firstShot) / period;
        double per = s.inv.has(ItemIds.BLAST_ROCKET) ? ROCKET_DMG : CROSSBOW_DMG;
        return hitProb * per * shots * exposure + antiMace(s, CROSSBOW) * exposure;
    }

    /**
     * 缓降箭射中在空中拿锤的人 = 免掉一次重锤爆发（CART1211）：身上有缓降箭时，
     * 看得见的空中锤手里取命中率最高的那个，价值 MACE_AIR_BURST_DMG × 命中率；命中率口径同调用方
     */
    /** 一把远程武器的命中率曲线：free 格内为 base，之后每格降 drop，不低于 floor；对方举盾朝我再乘 shield（C4：本武器的主射与反锤箭共用这一条） */
    record Aim(double base, double drop, double free, double floor, double shield) {
        double hit(double d) {
            return Math.clamp(base - drop * Math.max(0.0, d - free), floor, base);
        }
    }

    static final Aim BOW = new Aim(0.92, 0.012, 10.0, 0.35, 0.35), CROSSBOW = new Aim(0.94, 0.010, 8.0, 0.40, 0.40);

    static double antiMace(Snapshot s, Aim aim) {
        if (!s.inv.has(ItemIds.SLOWFALL_ARROW)) return 0;
        double best = 0;
        for (int i = 0, n = s.threats.size(); i < n; i++) {
            var th = s.threats.get(i);
            if (!th.visible || th.onGround || !th.maceRecent) continue;
            double d = th.pos.sub(s.self.pos).length();
            best = Math.max(best, aim.hit(d));
        }
        return MACE_AIR_BURST_DMG * best;
    }

    /** 弩 selectionFactor */
    public static double crossbowFactor(Snapshot s) {
        return toWeight(crossbowDamage(s));
    }

    /** TNT 矿车在窗口 H 内的期望爆发伤害；setupRange 外按走进去的 tick 折（CART1211） */
    public static double tntCartDamage(Snapshot s, double suitability, double setupRange) {
        if (s == null || suitability <= 0 || s.target() == null) return 0;
        var t = s.target();
        double gap = Math.max(0, Math.hypot(t.pos.x() - s.self.pos.x(), t.pos.z() - s.self.pos.z()) - setupRange)
                + Math.max(0, Math.abs(t.pos.y() - s.self.pos.y()) - SwitchCost.REACH_UP);
        double speed = SwitchCost.RUN + closingSpeed(s);
        double eta = gap <= 0 ? 0 : speed <= 0.05 ? Double.POSITIVE_INFINITY : gap / speed;
        if (s.routeEta < eta) eta = s.routeEta;
        if (eta >= HORIZON) return 0;
        return cartBurst(s, t.pos, suitability, eta);
    }

    /** 防锤反打按预测落点算，不把尚在高空的锤手当成需要走近的目标；对手踩网/进食减速时逃不出爆心，命中期望上浮。 */
    public static double cartBurst(Snapshot s, Vec3 at, double suitability, double eta) {
        double risk = BurstThreat.openRisk(s, 8, 0, Primitives.HURT_TICKS);
        double exposure = Math.max(0.45, 1.0 - 0.35 * risk);
        var t = s.target();
        double pinned = t != null && (t.webFeet || t.eating) ? 1.35 : 1.0;
        return TNT_CART_BURST_DMG * CART_TO_MODEL * suitability * exposure * pinned * Math.max(0, 1 - eta / HORIZON) * cartCrowd(s, at);
    }

    /**
     * CARTCAL1212（pvp_riptide_mace_cart.md）：矿车折到别的招式的口径（别的招式按每刀 / 每箭都中估，实打 ≈ 模型 × 0.3）
     */
    private static final double CART_TO_MODEL = 1 / 0.3;

    /** 矿车预射火箭轻拉（3–5 tick，取 4）的爆炸威力：原版 MinecartTNT.explode 4 + 1.5 × U × min(箭速, 5) 取均值 */
    private static final double CART_POWER = Blast.minecartPower(Ballistics.bowSpeed(4), Blast.U_MEAN);

    /**
     * CARTCROWD1212：落在目标脚下的一车还炸到几个敌人，按目标那一份折算（目标自己 = 1）：Σ 看得见的敌人 raw(离目标脚) / raw(0)。
     * 友伤不扣（pvp_riptide_mace_cart.md CARTCAL1212 / CARTUNIFY1212）
     */
    static double cartCrowd(Snapshot s, Vec3 at) {
        double one = Blast.raw(0, CART_POWER, 1), sum = 1;
        for (var e : s.visibleEnemies()) {
            if (e == s.target()) continue;
            sum += Blast.raw(e.pos.sub(at).length(), CART_POWER, 1) / one;
        }
        return sum;
    }

    /**
     * 顺手装填矿车弩（CARTLOAD1212，照 VexBot CrossbowChargeController：战斗中也逐把预装）：装好以后出车少等 loadTicks，
     * 按此刻出车的期望伤害折算；代价 = 装填期间近战够得着的那几 tick 打不出的伤害
     */
    public static double cartLoadDamage(Snapshot s, double suitability, double setupRange, double loadTicks) {
        double gain = tntCartDamage(s, suitability, setupRange) * loadTicks / HORIZON;
        if (gain <= 0) return 0;
        double eta = SwitchCost.meleeEta(s, closingSpeed(s));
        if (!Double.isFinite(eta) || eta >= loadTicks) return gain;
        double dmg = s.inv.bestMeleeDmg > 0 ? s.inv.bestMeleeDmg : DEFAULT_MELEE_DMG;
        double cd = s.inv.bestMeleeCd > 0 ? s.inv.bestMeleeCd : DEFAULT_MELEE_CD;
        return gain - dmg / cd * (loadTicks - eta);
    }

    /** TNT 矿车 selectionFactor */
    public static double tntCartFactor(Snapshot s, double suitability, double setupRange) {
        if (suitability <= 0) return 0;
        return toWeight(tntCartDamage(s, suitability, setupRange));
    }

    /** 射爆场上停着的 TNT 矿车（tnt_friendly_avoid_1210 §4.2）：拉弓 tick 数（箭速约 2，够 40 格抛射） */
    public static final int DETONATE_DRAW = 15;

    /** 射爆哪一辆、期望净伤害 */
    public record Detonation(int id, Vec3 pos, double damage) {}

    /**
     * 原版 MinecartTNT.hurtServer @0–54：着火的箭命中当场 explode(箭速²)，威力 4 + 1.5 × U × min(箭速, 5)，取均值。
     * 每辆：BlastCost 净值（可见敌 − λ × 自己）× 弓的命中率；队友只由 Port.safe 判会不会炸死（CARTUNIFY1212）。手段只判做不到（火焰弓与箭）。净值 ≤ 0 的车不是进攻选项（null）
     */
    public static Detonation detonation(Snapshot s) {
        if (s == null || s.target() == null || s.blast.dormant.isEmpty() || s.inv.arrows <= 0
                || !s.inv.slots.containsKey(ItemIds.FLAME_BOW) && !s.inv.packSlots.containsKey(ItemIds.FLAME_BOW)) return null;
        double power = Blast.minecartPower(Ballistics.bowSpeed(DETONATE_DRAW), Blast.U_MEAN);
        var enemies = s.visibleEnemies();
        int n = enemies.size() + 1;
        double[] xyz = new double[3 * n];
        int[] side = new int[n];
        int k = 0;
        for (var e : enemies) {
            k = put(xyz, side, k, e.pos, 1);
        }
        k = put(xyz, side, k, s.self.pos, -1);
        Detonation best = null;
        for (var c : s.blast.dormant) {
            double d = Vec3.horizontalDistance(s.self.pos, c.pos());
            double hit = Math.clamp(0.92 - 0.012 * Math.max(0.0, d - 10.0), 0.35, 0.92);
            double v = hit * BlastCost.net(c.pos().x(), c.pos().y(), c.pos().z(), power, 0, xyz, side, k);
            if (v > 0 && (best == null || v > best.damage())) best = new Detonation(c.id(), c.pos(), v);
        }
        return best;
    }

    private static int put(double[] xyz, int[] side, int k, Vec3 p, int sd) {
        xyz[3 * k] = p.x();
        xyz[3 * k + 1] = p.y();
        xyz[3 * k + 2] = p.z();
        side[k] = sd;
        return k + 1;
    }

    /** 三叉戟投掷在窗口 H 内的期望有效伤害 */
    public static double tridentDamage(Snapshot s, double suitability) {
        if (s == null || suitability <= 0) return 0;
        double shots = 1.0 + Math.max(0.0, HORIZON - 12.0) / 30.0;
        return TRIDENT_DMG * shots * suitability;
    }

    /** 三叉戟投掷 selectionFactor */
    public static double tridentFactor(Snapshot s, double suitability) {
        if (suitability <= 0) return 0;
        return toWeight(tridentDamage(s, suitability));
    }

    /** 重锤/空战入口（EngageSlot，含空战组与地面近战）的期望伤害 */
    public static double engageDamage(Snapshot s) {
        if (s == null || s.target() == null) return 0;
        double ground = meleeDamage(s, 0.25);
        double d = s.target().dist;
        // 空中或具备重锤/风弹/长矛突击条件时，4–20 格存在高爆发空战期望
        double air = 0;
        if (!s.self.onGround || s.self.gliding) {
            air = MACE_AIR_BURST_DMG;
        } else if (MovementPolicy.CombatRole.MACE_AIR.band.contains(d)) {
            double fit = Math.clamp(1.0 - Math.abs(d - MovementPolicy.CombatRole.MACE_AIR.band.ideal()) / 14.0, 0.25, 1.0);
            air = MACE_AIR_BURST_DMG * fit;
        }
        return Math.max(ground, air);
    }

    /** EngageSlot selectionFactor */
    public static double engageFactor(Snapshot s) {
        return toWeight(engageDamage(s));
    }
}
