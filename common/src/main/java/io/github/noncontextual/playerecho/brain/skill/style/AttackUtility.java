package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.control.VolleyRisk;
import io.github.noncontextual.playerecho.brain.skill.style.WeaponTrace.Projectile;
import io.github.noncontextual.playerecho.brain.control.ShotLaunch;
import io.github.noncontextual.playerecho.brain.core.ArrowProfile;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Blast;
import io.github.noncontextual.playerecho.brain.core.TrialGround;
import io.github.noncontextual.playerecho.brain.core.BurstThreat;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.MovementPolicy;
import io.github.noncontextual.playerecho.brain.core.ShieldFront;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.WeaponProfile;

/**
 * 「打」的各招值多少（docs/design/utility_unify_1211.md「打的十二个做法」）：近战、弓、弩、TNT 矿车、三叉戟、重锤都报同一种分——
 * 窗口 H = 40 tick 里过了护甲多打的 − 多挨的 − 耗材，生命点。各招的 Skill.value 只从这里和 NeedValue 取数
 */
public final class AttackUtility {
    private AttackUtility() {}

    /** 统一战术评估窗口（tick，2.0 秒） */
    public static final double HORIZON = 40.0;

    static final double CRIT_RATE = 0.25;
    private static final double DEFAULT_MELEE_CD = 12.5;
    private static final double DEFAULT_BOW_DMG = 17.0;
    // SHOTPACE1227
    private static final double CROSSBOW_DMG = 9, CROSSBOW_EVERY = 36, BOW_EVERY = 32;

    private static double every(Snapshot s, double fastest, double usual) {
        return Math.max(fastest, s.shotEvery > 0 ? s.shotEvery : usual);
    }

    /** 带烟火之星的烟花一发：5 + 2 × 星数，将军黑烟花 7 星（NullKits.blackRockets）；多发同 tick 受伤冷却只算一发 */
    private static final double ROCKET_DMG = 19.0;
    /** 自己在空中时弓 / 弩的命中率倍数（UTIL1211） */
    private static final double AIR_AIM = 0.5;
    /** 原版 ThrownTrident.onHitEntity */
    private static final double TRIDENT_DMG = 8;
    private static final double MACE_AIR_BURST_DMG = 34.0;

    /** 目标朝我逼近的径向水平速度（格/tick；正 = 逼近，负 = 后撤） */
    public static double closingSpeed(Snapshot s) {
        return s == null ? 0 : closingSpeed(s, s.target());
    }

    static double closingSpeed(Snapshot s, Snapshot.EnemyView t) {
        if (t == null) return 0;
        double dx = s.self.pos.x() - t.pos.x();
        double dz = s.self.pos.z() - t.pos.z();
        double h = Math.hypot(dx, dz);
        if (h < 1e-4) return 0;
        return (t.estVel.x() * dx + t.estVel.z() * dz) / h;
    }

    // WINDOW1227
    static double meleeRate(Snapshot s) {
        return meleeRate(s, null);
    }

    /** 打 t 每 tick 打中几刀：打过他就按打他的命中率 */
    static double meleeRate(Snapshot s, Snapshot.EnemyView t) {
        var arm = SwitchCost.arm(s);
        double cd = arm != null ? arm.cooldown() : s.inv.bestMeleeCd > 0 ? s.inv.bestMeleeCd : DEFAULT_MELEE_CD, pace = t != null && t.pace > 0 ? t.pace : s.meleePace;
        return pace > 0 ? Math.min(pace, 1 / cd) : 1 / cd;
    }

    /** 跑速乘上 1 + run 以后每 tick 打中几刀：比武器冷却慢出来的那段是在追人 */
    static double meleeRate(Snapshot s, double run) {
        double every = 1 / meleeRate(s), cd = s.inv.bestMeleeCd > 0 ? s.inv.bestMeleeCd : DEFAULT_MELEE_CD;
        double ready = Math.min(every, cd);
        return 1 / (ready + (every - ready) / Math.max(0.05, 1 + run));
    }

    static double meleePower(Snapshot s) {
        var arm = SwitchCost.arm(s);
        if (arm != null) return arm.damage();
        return s.inv.bestMeleeDmg > 0 ? s.inv.bestMeleeDmg : io.github.noncontextual.playerecho.brain.core.Mechanics.baseDamage(s.self.mainHandClass);
    }

    // FOLLOWHIT1228
    static double strikeAfter(Snapshot s, Footing.Scene scene, int ready, double min, double max,
                              double hit, double cooldown, WeaponProfile.Kinetic charge) {
        var foe = s.target();
        for (int tick = Math.max(scene.at(), ready); tick < HORIZON; ) {
            var prediction = Footing.forecast(s.self.pos, foe, tick, scene);
            var point = Snapshot.EnemyView.boxPoint(s.self.eye, prediction.feet(), foe.height(),
                    prediction.webFeet(), prediction.webHead());
            var delta = point.sub(s.self.eye);
            double horizontal = delta.horizontalLength(), walk = Primitives.RUN * tick;
            double gap = Math.hypot(Math.max(0, horizontal - walk), delta.y()) - max;
            if (min > 0) gap = Math.max(gap, min - Math.hypot(horizontal + walk + 2 * Ballistics.BODY_HALF_WIDTH, delta.y()));
            if (gap > 0) {
                tick += Math.max(1, (int) Math.ceil(gap / Primitives.RUN));
                continue;
            }
            if (!prediction.exposed()) return 0;
            if (charge != null) {
                var aim = delta.scale(1 / Math.max(1e-6, delta.length()));
                double speed = WeaponProfile.forward(s.mace.velocity, aim);
                double closing = speed - WeaponProfile.forward(foe.lead(), aim) * scene.mobility(tick, prediction);
                hit = foe.meleeTaken(charge.harm(tick - scene.busy(), speed, Math.max(0, closing)), 0);
            }
            if (!prediction.handsBusy() && (foe.blocking || foe.raising)) hit *= 1 - ShieldFront.COVER;
            else if (!prediction.handsBusy() && !foe.eating) {
                double counter = foe.blowAgainst(s.self);
                hit -= counter * Math.min(1, NeedValue.hits(foe) * cooldown / NeedValue.H);
            }
            return Math.max(0, hit) * (1 - tick / HORIZON);
        }
        return 0;
    }

    /**
     * 走过去砍值多少，各招共用这一份底：到手以后一个窗口打出的 × e^(−走到的 tick / H)，盾朝着我举着时挡下一半，
     * 减去因为我凑上去、比等他过来早挨的。他逃得比我快为 0
     */
    public static double ground(Snapshot s) {
        var t = s.target();
        if (t == null) return 0;
        if (t.visible && NeedValue.crossing(s, t)) return NeedValue.beaten(s, NeedValue.dealt(s));
        double eta = SwitchCost.meleeEta(s, closingSpeed(s));
        if (!Double.isFinite(eta)) return 0;
        double share = Math.exp(-eta / HORIZON), open = ShieldFront.raisedAt(t, s.self.pos) ? 1 - ShieldFront.COVER : 1;
        double dealt = NeedValue.beaten(s, NeedValue.pace(s, t) * HORIZON * share * open);
        double sooner = NeedValue.contactRate(s, t) * HORIZON * (share - Math.exp(-NeedValue.arrival(t) / HORIZON));
        if (sooner <= 0) return dealt;
        double all = NeedValue.during(s, HORIZON);
        return dealt - NeedValue.loss(s, all + sooner) + NeedValue.loss(s, all);
    }

    /** 手占住 busy tick 少砍掉多少 */
    public static double missed(Snapshot s, double busy) {
        var out = NeedValue.output(s);
        return out.value(0) - out.value(busy);
    }

    // EFFECT1227
    public record Shot(double release, double period, Projectile projectile, double damage, double keep, Aim aim, int duration,
                       Snapshot.Flight flight, ArrowProfile weapon) {
        public Shot(double release, double period, Projectile projectile, double damage, double keep, Aim aim, int duration) {
            this(release, period, projectile, damage, keep, aim, duration, null, null);
        }

        private double hit(Snapshot.EnemyView t) {
            return weapon == null ? t.meleeTaken(damage, 0) : damage;
        }

        private double chance(Snapshot s, double dist, double mobility, boolean shield, double flight) {
            double p = aim == null ? 1 : aim.hit(dist);
            if (aim != null) p = 1 - (1 - p) * mobility;
            if (shield && aim != null) p *= aim.shield;
            if (!s.self.onGround && aim != null) p *= AIR_AIM;
            if (projectile == Projectile.ROCKET && duration >= 0)
                p *= VolleyRisk.arrival(duration, flight);
            return p * keep;
        }

        public ActionEffect effect(Snapshot s, double at, double cost) {
            if (!Double.isFinite(at) || keep <= 0) return ActionEffect.NONE;
            var t = s.target();
            double harm = hit(t) * chance(s, t.dist, 1, false, at - release);
            if (harm <= 0) return ActionEffect.NONE;
            return new ActionEffect(Math.max(1, release), Math.max(1, at), 0, -harm, 0, cost);
        }

        private record Impact(double at, double hit) {}

        private Impact impact(Snapshot s, Footing.Scene scene) {
            var t = s.target();
            if (t == null || !t.visible || keep <= 0 || s.combatDefendOnly) return null;
            double fire = Math.max(scene.at(), scene.busy() + release);
            if (fire >= HORIZON) return null;
            var launch = Footing.forecast(s.self.pos, t, fire, scene);
            double distance = launch.feet().sub(s.self.pos).length();
            double at = fire + (flight == null ? distance / projectile.speed() : Math.ceil(flight.ticks()));
            if (at >= HORIZON) return null;
            var impact = Footing.forecast(s.self.pos, t, at, scene);
            if (!impact.exposed()) return null;
            boolean shield = !impact.handsBusy() && ShieldFront.raisedAt(t, s.self.pos);
            double mobility = scene.mobility(at, impact);
            if (t.fluid != null && at < t.fluid.remaining(t.pos, t.lead(), (int) HORIZON))
                mobility = Math.min(mobility, t.fluid.stride() / Primitives.RUN);
            return new Impact(at, chance(s, distance, mobility, shield, at - fire));
        }

        /** 第一发打中以后，窗口里还能再射几发 */
        private double later(Impact first) {
            return Math.max(0, (HORIZON - first.at) / period - 0.5);
        }

        private double volley(Snapshot s, Impact first) {
            var t = s.target();
            double ordinary = chance(s, t.dist, 1, ShieldFront.raisedAt(t, s.self.pos), t.dist / projectile.speed());
            return hit(t) * (first.hit + ordinary * later(first));
        }

        /** 一直站着射：第一发第几 tick 落到他身上，之后每 tick 打掉他多少 */
        double lands(Snapshot.EnemyView t) {
            return release + (flight == null ? t.dist / projectile.speed() : Math.ceil(flight.ticks()));
        }

        double rate(Snapshot s, Snapshot.EnemyView t) {
            return hit(t) * chance(s, t.dist, 1, ShieldFront.raisedAt(t, s.self.pos), t.dist / projectile.speed()) / period;
        }

        double volley(Snapshot s) {
            var first = impact(s, Footing.Scene.NOW);
            return first == null ? 0 : volley(s, first);
        }

        /** 站着射一个窗口值多少：手整窗都在弓弩上，不另算砍的；sure = 熟练度给的把握，cost = 一发的弹药 */
        public double worth(Snapshot s, double sure, double cost) {
            var first = impact(s, Footing.Scene.NOW);
            if (first == null) return 0;
            if (weapon != null) return ShotValue.plans(s, this, first.at, first.hit, cost).value();
            double spared = aim == null || projectile == Projectile.TRIDENT ? 0 : antiMace(s, aim) * keep;
            return NeedValue.beaten(s, sure * volley(s, first)) + sure * spared - cost * (1 + later(first));
        }

        double plannedDamage(Snapshot s) {
            var first = impact(s, Footing.Scene.NOW);
            return first == null ? 0 : ShotValue.plans(s, this, first.at, first.hit, ShotValue.cost(s, this)).dealt();
        }

        public double follow(Snapshot s, Footing.Scene scene) {
            var first = impact(s, scene);
            return first == null ? 0 : hit(s.target()) * first.hit * (1 - first.at / HORIZON);
        }
    }

    public static Shot bow(Snapshot s) {
        return predicted(s, s.target(), ShotValue.bowRelease(s), null, false);
    }

    public static Shot bow(Snapshot s, double release, double period, double keep) {
        if (s.host.shots != null) return predicted(s, s.target(), release, null, false);
        double damage = s.inv.bowPowerDmg > 0 ? s.inv.bowPowerDmg : DEFAULT_BOW_DMG;
        return new Shot(release, every(s, Math.max(8, period), BOW_EVERY), Projectile.ARROW, damage, keep, BOW, -1);
    }

    static Shot crossbow(Snapshot s) {
        if (s.host.shots != null) return predicted(s, s.target(), s.host.shooterTicks, s.host.bolt, true);
        boolean loaded = s.host.shooterTicks == 0;
        double firstShot = s.host.shooterTicks == Integer.MAX_VALUE ? 20.0 : Math.max(2, s.host.shooterTicks);
        return crossbow(s, firstShot, loaded, s.inv.loaded());
    }

    public static Shot loaded(Snapshot s, Snapshot.Bolt bolt) {
        if (s.host.shots != null) return predicted(s, s.target(), 1, bolt, true);
        return crossbow(s, 0, true, bolt);
    }

    private static Shot predicted(Snapshot s, Snapshot.EnemyView foe, double release, Snapshot.Bolt bolt, boolean crossbow) {
        return predicted(s, foe, release, bolt, crossbow, s.host.shots);
    }

    static Shot candidate(Snapshot s, Snapshot.EnemyView foe, double release, Snapshot.Bolt bolt, boolean crossbow) {
        return predicted(s, foe, release, bolt, crossbow, ShotLaunch::initial);
    }

    private static Shot predicted(Snapshot s, Snapshot.EnemyView foe, double release, Snapshot.Bolt bolt,
                                  boolean crossbow, Snapshot.ShotPredictor predictor) {
        var weapon = bolt != null && bolt.profile() != null ? bolt.profile() : crossbow ? s.host.crossbow : s.host.bow;
        boolean rocket = bolt != null && bolt.rocket();
        var projectile = rocket ? Projectile.ROCKET : crossbow ? Projectile.BOLT : Projectile.ARROW;
        release = Math.max(release, ShieldFront.opening(s, foe, weapon));
        var flight = release >= HORIZON ? null : predictor.predict(s, foe, release, weapon, rocket);
        if (flight == null || bolt != null && !bolt.damaging())
            return new Shot(release, HORIZON, projectile, 0, 0, null, -1);
        double damage = rocket ? foe.meleeTaken(ROCKET_DMG, 0)
                : weapon.hit(foe, flight, crossbow ? Vec3.ZERO : s.bowLaunchMovement);
        // A bow fires on release. A crossbow needs a separate use after release.
        return new Shot(release, weapon.charge() + (crossbow ? 2 : 1), projectile, damage, flight.chance(), null,
                rocket ? bolt.flight() : -1, flight, weapon);
    }

    private static Shot crossbow(Snapshot s, double firstShot, boolean loaded, Snapshot.Bolt bolt) {
        double risk = BurstThreat.openRisk(s, loaded ? 4 : 18, 0, Primitives.HURT_TICKS);
        double exposure = loaded ? Math.max(0.55, 1.0 - 0.35 * risk) : Math.max(0.15, 1.0 - 0.75 * risk);
        boolean rocket = bolt != null ? bolt.rocket() : s.inv.has(ItemIds.BLAST_ROCKET);
        if (bolt != null && !bolt.damaging()) exposure = 0;
        return new Shot(firstShot, every(s, 24, CROSSBOW_EVERY), rocket ? Projectile.ROCKET : Projectile.BOLT,
                rocket ? ROCKET_DMG : CROSSBOW_DMG, exposure, CROSSBOW, bolt == null ? -1 : bolt.flight());
    }

    /**
     * 缓降箭射中在空中拿锤的人 = 免掉一次重锤爆发（CART1211）：身上有缓降箭时，
     * 看得见的空中锤手里取命中率最高的那个，价值 = 这一下过了我的护甲会打掉多少 × 命中率；命中率口径同调用方
     */
    /** 一把远程武器的命中率曲线：free 格内为 base，之后每格降 drop，不低于 floor；对方举盾朝我再乘 shield（C4：本武器的主射与反锤箭共用这一条） */
    public record Aim(double base, double drop, double free, double floor, double shield) {
        double hit(double d) {
            return Math.clamp(base - drop * Math.max(0.0, d - free), floor, base);
        }
    }

    static final Aim BOW = new Aim(0.92, 0.012, 10.0, 0.35, 0.35), CROSSBOW = new Aim(0.94, 0.010, 8.0, 0.40, 0.40);

    /** 他拿这件弓弩在 dist 格外每 tick 射中几发：和我射他同一条命中曲线、同一个射速 */
    static double shotRate(String weapon, double dist) {
        return "crossbow".equals(weapon) ? CROSSBOW.hit(dist) / CROSSBOW_EVERY : BOW.hit(dist) / BOW_EVERY;
    }

    static double antiMace(Snapshot s, Aim aim) {
        if (!s.inv.has(ItemIds.SLOWFALL_ARROW)) return 0;
        double best = 0;
        for (int i = 0, n = s.threats.size(); i < n; i++) {
            var th = s.threats.get(i);
            if (!th.visible || th.onGround || !th.mayMace) continue;
            double d = th.pos.sub(s.self.pos).length();
            best = Math.max(best, th.maceChance * aim.hit(d));
        }
        if (best <= 0) return 0;
        double hurt = DiveForecast.afterArmor(MACE_AIR_BURST_DMG, s.self.armor, s.self.toughness, 0, s.self.protEpf, s.self.resistance);
        return (NeedValue.loss(s, hurt) - NeedValue.loss(s, 0)) * best;
    }

    /** CARTBEAT1226 */
    public static double blastAhead(Snapshot s, TrialGround cover, Vec3 centre, double power, Vec3 stand, double ticks, double foresight, double notice) {
        var foe = s.target();
        if (foe == null) return 0;
        double seen = Math.min(ticks, foresight);
        var trade = BlastTrade.estimate(s, cover, centre, power, stand, seen, notice,
                new BlastTrade.Victim(foe.id, Footing.meet(s.self.pos, foe, seen, cover)));
        return blastAhead(s, trade, ticks);
    }

    /** CARTONE1227 */
    public static double blastAhead(Snapshot s, BlastTrade trade, double ticks) {
        var blast = trade.effect(ticks, ticks);
        return blast.attackValue(s) - missed(s, blast.handsFree());
    }

    /** 走到离目标 reach 格要几 tick */
    public static double walkIn(Snapshot s, double reach) {
        return SwitchCost.walkIn(s, reach, closingSpeed(s));
    }

    /**
     * 顺手装填矿车弩（CARTLOAD1212，照 VexBot CrossbowChargeController：战斗中也逐把预装）比接着砍多值多少：装好以后出车少等 loadTicks，
     * 按此刻出车多值的折算，减去还要装的 left tick 里少砍的。出车不划算时装了也白装
     */
    public static double loadAhead(Snapshot s, double ahead, double loadTicks, double left) {
        return (ahead > 0 ? ahead * loadTicks / HORIZON : ahead) - missed(s, left);
    }

    /** 射爆场上停着的 TNT 矿车（tnt_friendly_avoid_1210 §4.2）：拉弓 tick 数（箭速约 2，够 40 格抛射） */
    public static final int DETONATE_DRAW = 15;

    /** 射爆哪一辆、期望净伤害 */
    public record Detonation(int id, Vec3 pos, double damage) {}

    /** TRADE1226 */
    public static Detonation detonation(Snapshot s) {
        if (s == null || !s.canFireFlameArrow() || s.target() == null || s.blast.dormant.isEmpty()) return null;
        double power = Blast.minecartPower(Ballistics.bowSpeed(DETONATE_DRAW), Blast.U_MEAN);
        Detonation best = null;
        for (var c : s.blast.dormant) {
            double d = Vec3.horizontalDistance(s.self.pos, c.pos());
            double v = BOW.hit(d) * BlastTrade.estimate(s, TrialGround.EMPTY, c.pos(), power, s.self.pos, DETONATE_DRAW, BlastTrade.NOTICE, null).net();
            if (v > 0 && (best == null || v > best.damage())) best = new Detonation(c.id(), c.pos(), v);
        }
        return best;
    }

    /** 散布和弓一样（原版 inaccuracy 都是 1），共用弓的命中曲线 */
    public static Shot trident(double release, double period, double keep) {
        return new Shot(release, period, Projectile.TRIDENT, TRIDENT_DMG, keep, BOW, -1);
    }
}
