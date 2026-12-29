package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.ArrowProfile;
import io.github.noncontextual.playerecho.brain.core.Foresight;
import io.github.noncontextual.playerecho.brain.core.MotionPath;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.Arbiter;
import io.github.noncontextual.playerecho.brain.core.BurstThreat;
import io.github.noncontextual.playerecho.brain.skill.MaceCounter;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.ItemUse;
import io.github.noncontextual.playerecho.brain.core.HealingFood;
import io.github.noncontextual.playerecho.brain.core.Mechanics;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.ShieldFront;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.SplashPath;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.StyleDrift;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.WebWindow;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.data.HabitView;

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
    /** 没量过他打中我几成、又背对我（facingDot < FACING）的对手出手打折 */
    static final double FACING = 0.5, AWAY = 0.6;
    /** 原版拉满弓的 tick */
    static final int DRAW = ArrowProfile.DRAW;
    /** 死的代价（生命点）：失去的不只是这条命的血，还有之后整场的输出 */
    public static final double DEATH = 40;
    /** 致死概率 S 形的宽度（生命点）：伤害估计的误差量级 */
    public static final double DEATH_SPREAD = 2;
    /** 没有架打的时候，一件事早到一 tick 值多少（没有数据，只用来在别的都一样时分先后） */
    public static final double IDLE = 0.01;
    /** 窗口 H 内我挨的期望伤害（过护甲）：看得见或记得在哪的敌人逐个相加 */
    public static double incoming(Snapshot s) {
        return contact(s, H);
    }

    // WINDOW1227
    /** 走开时这一窗挨的：近战的只到走脱为止，弓弩的一直射得到，越远越不准 */
    public static double fleeing(Snapshot s) {
        if (airborne(s)) return incoming(s);
        double away = 0;
        for (var e : s.locatedEnemies())
            away += !ranged(e) ? from(s, e, Displacement.WALK_EXPOSURE) : crossing(s, e) ? from(s, e, H)
                    : H * e.blowAgainst(s.self) * hitRate(e, e.dist + CLOSE_SPEED * H / 2);
        return away;
    }

    static boolean airborne(Snapshot s) {
        return s.self.gliding && !s.self.glideStalled && s.self.vel.lengthSqr() > 1e-6;
    }

    static boolean crossing(Snapshot s, Snapshot.EnemyView e) {
        return airborne(s) || e.visible && (e.gliding || !e.onGround && !s.self.onGround
                && s.self.vel.y() < 0 && e.estVel.y() < 0);
    }

    static double from(Snapshot s, Snapshot.EnemyView e, double until) {
        if (crossing(s, e))
            return Exposure.hurt(s, e, s.self.vel, 0, until, Snapshot.Armor.ZERO);
        if (e.visible && Double.isFinite(e.arrowAt)) return e.blowAgainst(s.self) * hits(e, 0, until);
        return contactRate(s, e) * Math.max(0, until - arrival(e));
    }

    static double contactRate(Snapshot s, Snapshot.EnemyView e) {
        return e.blowAgainst(s.self) * hitRate(e);
    }

    // ARENA1225
    public static double shield(Snapshot s) {
        double saved = raise(s, H), cd = s.inv.bestMeleeCd;
        double fit = cd <= 0 ? 1 : Math.clamp((cd - Arbiter.SHIELD_ROOM) / Arbiter.SHIELD_DELAY, 0, 1);
        return Math.max(0, Math.max(saved * fit, saved - dealt(s)));
    }

    // WINDOW1227
    public static double raise(Snapshot s, double hold) {
        return raise(s, hold, null);
    }

    // GUARD1228 续盾只算剩余窗口。当前朝向已知，起盾前的全局均值仍用 COVER。
    public static double raise(Snapshot s, double hold, java.util.function.ToIntFunction<Snapshot.EnemyView> swingIn) {
        boolean held = swingIn != null;
        int up = held ? ShieldFront.lead(s, 0) : Arbiter.SHIELD_DELAY;
        double down = Math.min(H, held ? Math.max(1, hold - s.self.useTicks) : hold);
        if (down <= up) return 0;
        double yaw = Math.toRadians(s.self.yaw);
        var front = held ? new ShieldFront.Cover(-Math.sin(yaw), Math.cos(yaw), up) : null;
        double saved = 0, breaks = 0, later = 0, lostShare = 0;
        boolean timedBreak = false;
        for (var e : s.locatedEnemies()) {
            if (e.visible && (e.raising || e.eating) && !e.swingDue()) continue;
            boolean facing = held && e.visible;
            if (facing && !front.blocks(e.pos.x() - s.self.pos.x(), e.pos.z() - s.self.pos.z(), up)) continue;
            double eta = arrival(e);
            int soon = facing ? swingIn.applyAsInt(e) : -1;
            boolean timed = soon >= eta;
            double landed = timed ? (soon >= up && soon <= down ? 1 : 0) : hits(e, up, down);
            if (e.breaksShield() && landed > 0) {
                breaks += landed;
                timedBreak |= timed;
                int ticks = e.visible ? e.breaks : e.lastBreaks;
                lostShare += landed * (held && ticks > 0 ? Math.min(1, ticks / Math.max(1, H - down)) : 1);
            }
            double blocked = (facing ? 1 : ShieldFront.COVER) * e.blowAgainst(s.self);
            saved += landed * blocked;
            if (down < H) later += hits(e, down, H) * blocked;
        }
        if (breaks == 0) return saved;
        double disabled = timedBreak ? 1 : -Math.expm1(-breaks);
        // 先挡住这一刀，再停用。只扣停用期间原本能挡住的伤害。
        double kept = saved * disabled / breaks;
        if (!held) return kept - later * disabled;
        return loss(s, saved) - loss(s, saved - kept) - later * disabled * lostShare / breaks;
    }

    static boolean ranged(Snapshot.EnemyView e) {
        return Mechanics.ranged(e.weaponClass());
    }

    /** ROOM1226 */
    static double arrival(Snapshot.EnemyView e) {
        if (e.visible && Double.isFinite(e.arrowAt)) return e.arrowAt;
        if (ranged(e)) return 0;
        double gap = Math.max(0, e.dist - e.maxReach());
        if (gap == 0 || !e.visible || !e.webFeet && !e.webHead) return gap / CLOSE_SPEED;
        double stuck = WebWindow.observed(e).ticks();
        double walk = Math.min(stuck, gap / WebWindow.SPEED);
        return walk + Math.max(0, gap - walk * WebWindow.SPEED) / CLOSE_SPEED;
    }

    /** 这名敌人窗口 H 内打中我的期望次数 */
    static double hits(Snapshot.EnemyView e) {
        return hits(e, 0, H);
    }

    private static double hits(Snapshot.EnemyView e, double start, double end) {
        if (e.visible && Double.isFinite(e.arrowAt)) {
            int period = ArrowProfile.arrowPeriod(e);
            return (ShotValue.hits(e.arrowAt, period, end) - ShotValue.hits(e.arrowAt, period, start)) * period * hitRate(e);
        }
        return Math.max(0, end - Math.max(start, arrival(e))) * hitRate(e);
    }

    static double hitRate(Snapshot.EnemyView e) {
        return hitRate(e, e.dist);
    }

    private static double hitRate(Snapshot.EnemyView e, double dist) {
        boolean known = !Double.isNaN(e.share);
        double away = known ? e.share : e.visible && e.facingDot < FACING ? AWAY : 1;
        if (e.visible && Double.isFinite(e.arrowAt))
            return away * ("crossbow".equals(e.weaponClass()) ? AttackUtility.CROSSBOW : AttackUtility.BOW).hit(dist) / ArrowProfile.arrowPeriod(e);
        if (ranged(e)) return away * AttackUtility.shotRate(e.weaponClass(), dist);
        if (known) return away / e.blowTicks();
        double gap = e.weaponClass() == null && !(e.swingInterval > 0) ? SWING : e.swingPeriod();
        return away / Math.max(1, gap);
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

    // WINDOW1227
    static double strike(Snapshot s, Snapshot.EnemyView t) {
        double raw = AttackUtility.meleePower(s);
        var arm = SwitchCost.arm(s);
        int breach = arm == null ? 0 : arm.breach();
        return (1 - AttackUtility.CRIT_RATE) * t.meleeTaken(raw, breach) + AttackUtility.CRIT_RATE * t.meleeTaken(1.5 * raw, breach);
    }

    record Output(double start, double damageRate, double wearRate, Snapshot moving, double contact, double period) {
        Output(double start, double damageRate, double wearRate, Snapshot moving, double contact) {
            this(start, damageRate, wearRate, moving, contact, 0);
        }
        static final Output NONE = new Output(H, 0, 0, null, 0);
        double ticks(double busy) {
            double from = Math.max(start, busy);
            if (from >= H) return 0;
            if (period > 0) return period * ShotValue.hits(from, period, H);
            return moving == null ? H - from : Math.max(0, contact - Exposure.attacks(moving, moving.target(), from));
        }
        double value(double busy) { return ticks(busy) * (damageRate + wearRate); }
        double damage() { return ticks(0) * damageRate; }
    }

    static Output output(Snapshot s) {
        var t = s.target();
        if (t == null) return Output.NONE;
        boolean moving = t.visible && crossing(s, t) && !ShotValue.comparing(s);
        double eta = moving ? SwitchCost.charge(s) : SwitchCost.meleeEta(s, AttackUtility.closingSpeed(s));
        if (!Double.isFinite(eta)) return Output.NONE;
        double period = s.host.shots != null && t.visible && !moving ? ShotValue.interval(s, t) : 0;
        double rate = period > 0 ? 1 / period : AttackUtility.meleeRate(s);
        double raw = AttackUtility.meleePower(s) * (1 + 0.5 * AttackUtility.CRIT_RATE);
        return new Output(eta, rate * strike(s, t), rate * durabilityWear(t, raw),
                moving ? s : null, moving ? Exposure.attacks(s, t, H) : 0, period);
    }

    /** 手上这会儿射得出去的弓弩；没有为 null */
    private static AttackUtility.Shot shot(Snapshot s) {
        if (s.self.gliding) return null;
        return s.host.shooterTicks != Integer.MAX_VALUE ? AttackUtility.crossbow(s)
                : s.inv.bowSlot >= 0 && s.inv.arrows > 0 && s.self.cooldownTicks(ItemIds.BOW) == 0
                ? AttackUtility.bow(s, ItemUse.remaining(s, s.inv.bowSlot, ItemIds.BOW, DRAW), DRAW, 1) : null;
    }

    /** 砍和站着射，这一窗打得多的那一路 */
    private static Output best(Snapshot s, Output melee) {
        var t = s.target();
        if (s.host.shots != null) {
            if (!ShotValue.comparing(s)) return melee;
            if (s.host.bow != null && s.self.cooldownTicks(ItemIds.BOW) == 0)
                melee = better(s, melee, AttackUtility.bow(s));
            if (s.host.crossbow != null) melee = better(s, melee, AttackUtility.crossbow(s));
            return melee;
        }
        var shot = t == null || !t.visible ? null : shot(s);
        if (shot == null) return melee;
        var fire = new Output(shot.lands(t), shot.rate(s, t), 0, null, 0);
        return fire.damage() > melee.damage() ? fire : melee;
    }

    private static Output better(Snapshot s, Output current, AttackUtility.Shot shot) {
        double dealt = shot.plannedDamage(s);
        double start = shot.lands(s.target());
        return dealt > current.damage() && start < H ? new Output(start, dealt / (H - start), 0, null, 0) : current;
    }

    /**
     * 接下来一窗去打 e 值多少（FOE1228）：转身、跑过去、武器冷却以后打掉的血，再加上打掉他几成、下一窗就少挨他几成。
     * dist = 挑人时把他当成在多远
     */
    public static double engage(Snapshot s, Snapshot.EnemyView e, double dist) {
        double face = Ballistics.yawTo(e.pos.x() - s.self.pos.x(), e.pos.z() - s.self.pos.z());
        int turn = Ballistics.turnTicks(s.lift.flightTurnTicks, Math.abs(Angles.wrap(face - s.self.yaw)));
        double dealt;
        if (s.host.shots != null && e.visible) {
            double walk = SwitchCost.walkIn(s, e, dist, 0, 0);
            double eta = Math.max(SwitchCost.charge(s), Math.max(turn, walk));
            dealt = strike(s, e) * ShotValue.hits(eta, ShotValue.interval(s, e), H);
        } else {
            double gap = Math.max(0, dist - REACH), speed = SwitchCost.RUN + AttackUtility.closingSpeed(s, e);
            double walk = gap == 0 ? 0 : speed <= 0 ? Double.POSITIVE_INFINITY : gap / speed;
            dealt = pace(s, e) * H * Math.exp(-Math.max(SwitchCost.charge(s), Math.max(turn, walk)) / H);
        }
        if (e.visible && s.host.shots != null && !s.self.gliding) {
            if (s.host.bow != null && s.self.cooldownTicks(ItemIds.BOW) == 0)
                dealt = Math.max(dealt, rangedDamage(s, e, turn, AttackUtility.candidate(s, e, ShotValue.bowRelease(s), null, false)));
            if (s.host.crossbow != null)
                dealt = Math.max(dealt, rangedDamage(s, e, turn, AttackUtility.candidate(s, e, s.host.shooterTicks, s.host.bolt, true)));
        } else if (e.visible) {
            var shot = shot(s);
            if (shot != null) dealt = Math.max(dealt, rangedDamage(s, e, turn, shot));
        }
        double hurt = contactRate(s, e) * H * Math.exp(-arrival(e) / H);
        return beaten(e.foeEhp, dealt) + Math.min(1, dealt / e.foeEhp) * hurt;
    }

    private static double rangedDamage(Snapshot s, Snapshot.EnemyView e, int turn, AttackUtility.Shot shot) {
        return shot.rate(s, e) * H * Math.exp(-Math.max(turn, shot.lands(e)) / H);
    }

    public static double dealt(Snapshot s) {
        return output(s).value(0);
    }

    // LANDING1228
    public static double arrivalExchange(Snapshot s, Vec3 feet, double arrival, double walk) {
        var t = s.target();
        double until = Math.min(H, walk - SwitchCost.REACH / SwitchCost.RUN);
        if (t == null || !t.visible || until <= arrival || s.ceasefire || s.combatDefendOnly) return 0;
        var eye = new Vec3(feet.x(), feet.y() + DiveForecast.EYE, feet.z());
        double first = Math.max(arrival, SwitchCost.charge(s));
        double reach = ShieldFront.raisedAt(t, feet) ? 0 : Exposure.attacks(t, eye, Vec3.ZERO, first, until);
        double hurt = 0;
        for (var e : s.visibleEnemies()) {
            double from = e.eating ? Math.max(arrival, HealingFood.EAT_TICKS - e.eatingTicks - e.viewDelay) : arrival;
            hurt += Exposure.later(s, e, feet, Vec3.ZERO, from, until, Snapshot.Armor.ZERO, DiveForecast.HEIGHT);
        }
        double damage = Ballistics.pearlDamage(s);
        return beaten(s, pace(s, t) * reach) - (loss(s, damage + hurt) - loss(s, damage));
    }

    /** CONTACT1228 */
    public static double smashGain(Snapshot s, Snapshot.EnemyView t, double fall, double delay, boolean stopSprint, int maceAt) {
        double damage = s.mace.smashAt(s.self, t, fall, delay, stopSprint, maceAt);
        return beaten(t == null || t == s.target() ? s.foeEhp : t.foeEhp, damage);
    }

    public static double afterGuard(Snapshot s, MotionPath path, int hit, Vec3 face, boolean main) {
        Vec3 d = face.sub(s.self.eye);
        // SHIELDRELEASE1228
        int free = hit + 2;
        int hand = s.inv.shieldHand;
        int maceAt = main ? free : 0;
        if (!main && hand >= 0 && hand != s.inv.selected)
            maceAt = hand == s.mace.mace || hand == s.mace.maceBreach ? 1 : free;
        return smashOpportunity(s, s.target(), path, hit, free, s.self.yaw, s.self.pitch,
                true, maceAt, Ballistics.yawTo(d.x(), d.z()));
    }

    public static double smashOpportunity(Snapshot s, Snapshot.EnemyView t, MotionPath path, int busy, int contactFrom,
                                          double yaw, double pitch, boolean stopSprint, int maceAt) {
        return smashOpportunity(s, t, path, busy, contactFrom, yaw, pitch, stopSprint, maceAt, Double.NaN);
    }

    private static double smashOpportunity(Snapshot s, Snapshot.EnemyView t, MotionPath path, int busy, int contactFrom,
                                           double yaw, double pitch, boolean stopSprint, int maceAt, double guard) {
        if (t == null || !t.visible || s.combatDefendOnly || s.mace.mace < 0 || s.self.slowFalling
                || s.need == Need.AVOID || s.need == Need.HEAL) return 0;
        double height = t.height(), drift = Foresight.drift(t);
        var body = MaceKit.TargetPath.of(s, t);
        for (int k = contactFrom; k < path.length(); k++) {
            double fall = path.smashFall(k);
            if (fall <= DiveForecast.MIN_FALL) continue;
            body.advance(t.displayDelay() + k);
            double x = path.x(k), y = path.y(k) + DiveForecast.EYE, z = path.z(k);
            double dist = DiveForecast.distanceSquared(x, y, z, body.x(), body.y(), body.z(), height, 0);
            if (dist > DiveForecast.REACH * DiveForecast.REACH) continue;
            Vec3 eye = new Vec3(x, y, z);
            if (!MaceKit.serverReach(s, t, k, eye, DiveForecast.REACH, body)) continue;
            Vec3 aim = t.boxPoint(eye, body.feet()).sub(eye);
            double atYaw = Ballistics.yawTo(aim.x(), aim.z());
            double angle = MaceKit.aimError(yaw, pitch, atYaw, Ballistics.pitchTo(aim.x(), aim.y(), aim.z()));
            int turn = Ballistics.turnTicks(s.lift.flightTurnTicks, angle);
            if (Double.isNaN(guard) ? turn > k - busy
                    : turn > k || ShieldFront.turn(guard, atYaw, s.lift.flightTurnTicks) > k - busy) continue;
            double dx = body.x() - x, dz = body.z() - z;
            double vertical = Math.max(body.y() - y, y - body.y() - height);
            double sure = Foresight.melee(dx, dz, vertical, 0, drift * (k + t.displayDelay()));
            return sure * smashGain(s, t, fall, k, stopSprint, maceAt) * H / (H + k);
        }
        return 0;
    }

    /** 够得到他时每 tick 打出的伤害 */
    public static double pace(Snapshot s, Snapshot.EnemyView t) {
        return AttackUtility.meleeRate(s, t) * strike(s, t);
    }

    /** 第 start tick 够到目标的话，这一架大概打到第几 tick：按我的伤害打空他；最少一个窗口 */
    static double fight(Snapshot s, double start) {
        var t = s.target();
        if (t == null || crossing(s, t)) return H;
        double rate = pace(s, t);
        return rate <= 0 || !Double.isFinite(start) ? H : Math.max(H, start + s.foeEhp / rate);
    }

    public static double readyHit(Snapshot s) {
        Snapshot.EnemyView t = s.target();
        double per = s.inv.bestMeleeDmg;
        if (t == null || !t.visible || !t.inReach || s.self.usingItem || per <= 0 || !SwitchCost.armed(s)
                || s.self.sinceSwing + 1 < s.self.attackPerTick) return 0;
        return t.meleeTaken(per, 0) + durabilityWear(t, per);
    }

    /** 每 tick 挨的期望伤害 */
    public static double rate(Snapshot s) {
        return incoming(s) / H;
    }

    /** 读条动作剩余 remainingTicks 时是否值得咬牙做完：未来挨的期望伤害 + 致死风险 < 完成收益 */
    public static boolean finishWorth(Snapshot s, int remainingTicks, double finishValue) {
        if (remainingTicks <= 0) return true;
        double taken = during(s, remainingTicks);
        double risk = DEATH * death(taken, s.self.hp + s.self.absorption);
        return taken + risk < finishValue;
    }

    /** 耗一件 item 的稀缺代价（生命点当量，ItemValue）；null = 不耗 */
    public static double cost(Snapshot s, String item) {
        return item == null ? 0 : io.github.noncontextual.playerecho.brain.core.ItemValue.consumeCost(item, Math.max(1, s.inv.count(item)));
    }

    /** 回血做法的期望血量差：窗口内到手的 gain − 忙着（吃 / 扔 / 拉开）的 busy tick 里挨的（含致死风险）− 耗的道具 */
    public static double heal(Snapshot s, double gain, double busy, double itemCost) {
        return gain - itemCost - loss(s, during(s, busy));
    }

    public static double loss(Snapshot s, double taken) {
        return ActionEffect.loss(taken, s.self.hp + s.self.absorption);
    }

    // EFFECT1227
    /** 占手 busy tick 换 gain 值多少：活着才拿得到，再减去这段时间会挨的、会死的、少打出去的 */
    public static double worth(Snapshot s, double gain, double busy) {
        double taken = during(s, busy), hp = s.self.hp + s.self.absorption;
        double dies = death(taken, hp) - death(0, hp);
        var out = output(s);
        return (1 - dies) * gain - taken - DEATH * dies - out.value(0) + out.value(busy);
    }

    /** 手占住 busy tick 要亏多少血 */
    public static double price(Snapshot s, double busy) {
        return -worth(s, 0, busy);
    }

    /**
     * 离地去砸一下，和这段时间留在地上打比，多值多少：两边都算到窗口 H，砸完接着在地上打。
     * exposed = 离地前还挨得着打的 tick，ticks = 第几 tick 砸到。离地前就会挨上他那一锤的，人被打飞，这趟算没成；
     * 头顶有锤手、还没判定他冲我来的，按他落到我身上的可能打折
     */
    public static double aloft(Snapshot s, double sure, double smash, double exposed, double ticks) {
        return aloft(s, sure, smash, exposed, ticks, null);
    }

    public static double aloft(Snapshot s, double sure, double smash, double exposed, double ticks, MaceCounter.Rise rise) {
        double down = Math.min(H, ticks), up = Math.min(down, exposed);
        if (smashDuring(s, up) > 0) sure = 0;
        else sure *= 1 - MaceCounter.Rise.exposure(s, rise, rise == null ? up : down);
        return lift(s, sure, smash, ticks, during(s, H), during(s, down), during(s, up));
    }

    /** 同上，但不管正朝我砸来的那一锤：防锤拿去和别的躲法比，那一锤由它自己算 */
    public static double aloftApart(Snapshot s, double sure, double smash, double exposed, double ticks) {
        double down = Math.min(H, ticks);
        return lift(s, sure, smash, ticks, contact(s, H), contact(s, down), contact(s, Math.min(down, exposed)));
    }

    private static double lift(Snapshot s, double sure, double smash, double ticks, double all, double before, double grounded) {
        var out = output(s);
        double rest = out.value(Math.min(H, ticks)), taken = Math.max(0, all - before) + grounded;
        double dealt = sure * beaten(s, smash + rest) + (1 - sure) * beaten(s, rest);
        return Math.min(1, H / Math.max(1, ticks)) * dealt - beaten(s, out.value(0)) - loss(s, taken) + loss(s, all);
    }

    /** 打掉 dealt 点值多少：打得死他的那份按一条命算，他手里有图腾也一样 */
    static double beaten(Snapshot s, double dealt) {
        return beaten(s.foeEhp, dealt);
    }

    public static double beaten(double hp, double dealt) {
        return Math.min(hp, dealt) + DEATH * (death(dealt, hp) - death(0, hp));
    }

    /** 早 ticks 够到目标值多少 */
    public static double sooner(Snapshot s, double ticks) {
        return Math.clamp(ticks, 0, H) * pace(s, s.target());
    }

    public static double during(Snapshot s, double busy) {
        return Math.max(contact(s, busy), smashDuring(s, busy));
    }

    private static double contact(Snapshot s, double busy) {
        double sum = 0;
        for (var e : s.locatedEnemies()) sum += from(s, e, busy);
        return sum;
    }

    /** 往命令的地方走，不是迎着这一窗够得到我的人 */
    private static boolean leaving(Snapshot s) {
        var to = s.command.anchor();
        if (!s.commandMove || to == null || s.command.paused()) return false;
        double x = to.x() - s.self.pos.x(), z = to.z() - s.self.pos.z();
        for (var e : s.locatedEnemies())
            if (arrival(e) < H && (e.pos.x() - s.self.pos.x()) * x + (e.pos.z() - s.self.pos.z()) * z > 0) return false;
        return true;
    }

    // MC1223
    public static double smashDuring(Snapshot s, double ticks) {
        return s.smashDue >= s.tick && s.smashDue - s.tick < ticks ? s.smashDamage : 0;
    }

    // CHAIN1223
    public static double exposureCost(Snapshot s, double ticks, double ordinary) {
        double hit = Math.max(ordinary, smashDuring(s, ticks));
        double hp = s.self.hp + s.self.absorption;
        return hit + DEATH * (death(hit, hp) - death(0, hp));
    }

    public static String healSelector(Snapshot s, HabitView h) {
        if (!s.inv.has(ItemIds.HEAL_ENCHANTED)) return ItemIds.HEAL;
        if (!s.inv.has(ItemIds.HEAL)) return ItemIds.HEAL_ENCHANTED;
        if (s.inv.slotOf(ItemIds.HEAL_ENCHANTED) < 0 || h == null) return ItemIds.HEAL;
        String habit = h.str("heal.enchantedApple", "save");
        if (!"emergency".equals(habit) && !"topUp".equals(habit)) return ItemIds.HEAL;
        if (!HealingFood.plain(s) || (s.escapeLow || s.self.hp + s.self.absorption <= h.required("retreatHp.enter"))
                && !HealingFood.buffed(s)) return ItemIds.HEAL_ENCHANTED;
        double risk = BurstThreat.openRisk(s, HealingFood.EAT_TICKS, 0,
                io.github.noncontextual.playerecho.brain.control.route.Primitives.HURT_TICKS);
        return HealingFood.preferEnchanted(s, habit, risk) ? ItemIds.HEAL_ENCHANTED : ItemIds.HEAL;
    }

    public static boolean finishHeal(Snapshot s, boolean splash) {
        int busy = splash ? (int) THROW_TICKS : HealingFood.remaining(s);
        return finishWorth(s, busy, splash ? splashGain(s, 0).net() : HealingFood.mealValue(s, H));
    }

    // EFFECT1227
    static ActionEffect meal(Snapshot s, double horizon) {
        double delay = HealingFood.remaining(s);
        String item = HealingFood.apple(s) == HealingFood.Kind.GOLDEN_APPLE ? ItemIds.GOLDEN_APPLE : ItemIds.ENCHANTED_APPLE;
        return new ActionEffect(delay, delay, HealingFood.windowGain(s, horizon), 0, 0, cost(s, item));
    }

    public static double eatHere(Snapshot s) {
        var bite = meal(s, H);
        return bite.value(s, during(s, bite.arrives()), output(s).value(bite.handsFree()))
                + HealingFood.mealValue(s, H) - bite.self();
    }

    public static double retreat(SkillContext c, Opening.Bid bid, Need need) {
        var s = c.snap;
        if (bid == null) return -loss(s, during(s, H));
        double taken = bid.after().loss();
        if (need != Need.HEAL) return -loss(s, taken);
        var step = bid.step();
        if (step == null) return -loss(s, taken);
        double gap = Math.max(0, step.back() - step.end()) * CLOSE_SPEED;
        return Composition.afterGap(c, step.end(), gap, taken, bid);
    }

    static double displaced(SkillContext c, Need need, ActionEffect move, double gap, double exposed,
                            Displacement.Motion motion) {
        double at = Math.max(exposed, Math.max(move.arrives(), move.handsFree()));
        double taken = (motion == null ? during(c.snap, exposed) : motion.hurt(c.snap, exposed)) - move.self();
        double best = need == Need.HEAL ? Composition.afterGap(c, at, gap, taken, null) : -loss(c.snap, taken);
        return best - move.cost();
    }

    public static double separation(Snapshot s, double delay, double prior, double gap) {
        double avoided = 0;
        if (gap <= prior || delay >= H) return 0;
        for (var e : s.locatedEnemies()) {
            if (ranged(e)) continue;
            double open = H - Math.max(delay, arrival(e));
            if (open > 0) avoided += contactRate(s, e) * (Math.min(open, gap / CLOSE_SPEED) - Math.min(open, prior / CLOSE_SPEED));
        }
        return avoided;
    }

    public static Vec3 glide(Snapshot s, double yaw, double pitch, int boost) {
        return Exposure.glide(s, yaw, pitch, boost);
    }

    public static double travel(Snapshot s, Vec3 end, double ticks, String item) {
        if (item == null && ticks > 0 && s.self.gliding) {
            var path = new Displacement.Motion(end.sub(s.self.pos).scale(1 / ticks), 0, Snapshot.Armor.ZERO, 0);
            return ActionEffect.item(s, ticks, ticks, null).value(s, path.hurt(s, H), 0);
        }
        double taken = 0, at = Math.min(H, ticks);
        for (var e : s.locatedEnemies()) {
            double first = arrival(e);
            double next = Math.max(first, at);
            if (!ranged(e)) {
                double delta = Math.max(0, end.sub(e.pos).length() - REACH)
                        - Math.max(0, s.self.pos.sub(e.pos).length() - REACH);
                next = Math.max(at, next + delta / CLOSE_SPEED);
            }
            double open = Math.max(0, at - first) + Math.max(0, H - next);
            taken += contactRate(s, e) * open;
        }
        var effect = ActionEffect.item(s, ticks, ticks, item);
        return effect.value(s, Math.max(taken, smashDuring(s, at)), 0);
    }

    static final double SPLASH_TICKS = 10, THROW_TICKS = 4;

    public static double splashHeal(Snapshot s) {
        var bottle = splashGain(s, 0);
        return bottle.value(s, during(s, bottle.arrives()), output(s).value(bottle.handsFree()));
    }

    static ActionEffect splashGain(Snapshot s, double gap) {
        return splashGain(s, gap, s.inv.slotOf(Snapshot.BuffView.HEALING) >= 0 ? 0 : s.inv.fetchTicks);
    }

    static ActionEffect splashGain(Snapshot s, double gap, int fetch) {
        boolean sent = gap == 0 && s.buff.healInFlight;
        var path = sent ? s.buff.pendingImpact : gap > 0 ? null : SplashPath.offer(s);
        if (!sent && gap == 0 && SplashPath.moving(s) && path == null) return ActionEffect.NONE;
        double power = sent ? s.buff.pendingPower : s.buff.healPower;
        Vec3 impact = path != null ? path.impact() : gap > 0 ? s.self.pos : s.self.pos.add(Mechanics.splashDrift(s, 90));
        double strength = path == null ? Mechanics.splashStrength(impact, s.self.pos, s.self.eye, 0) : path.strength();
        double self = restored(power, strength, s.self.maxHp - s.self.hp);
        double given = 0, target = 0;
        for (var e : s.locatedEnemies()) {
            double missing = StyleDrift.FULL_HP - (e == s.target() ? s.foeEhp : e.foeEhp);
            double received = path == null ? Mechanics.splashStrength(impact, e.pos, e.eye, gap) : path.on(e, sent ? s.buff.impactAge : 0);
            double amount = restored(power, received, missing);
            given += amount;
            if (e == s.target()) target = amount;
        }
        if (sent) {
            double left = Math.max(0, (path == null ? Mechanics.SPLASH_FALL : path.ticks()) - s.buff.impactAge);
            return new ActionEffect(0, left, self, target, given - target, 0);
        }
        return bottle(s, path, gap, fetch, Snapshot.BuffView.HEALING, self, target, given - target);
    }

    static ActionEffect bottle(Snapshot s, SplashPath.Hit path, double gap, int fetch, String selector,
                               double self, double target, double others) {
        double wait = Math.max(gap / CLOSE_SPEED, SwitchCost.meleeEta(s, AttackUtility.closingSpeed(s)));
        double flight = path == null ? Mechanics.SPLASH_FALL : path.ticks();
        double extra = Math.max(0, SwitchCost.SWAP + s.inv.bestMeleeCd - flight - wait);
        double aim = path == null ? SPLASH_TICKS - flight : path.aligned() ? THROW_TICKS
                : Math.max(THROW_TICKS, Math.ceil(Math.abs(path.pitch() - s.self.pitch) / Ballistics.PITCH_RATE));
        double cost = io.github.noncontextual.playerecho.brain.core.ItemValue.consumeCost("potion", Math.max(1, s.inv.count(selector)));
        return new ActionEffect(fetch + (path == null ? SPLASH_TICKS : aim) + extra,
                fetch + aim + flight, self, target, others, cost);
    }

    private static double restored(double power, double strength, double missing) {
        return Math.min(Math.max(0, missing), Math.round(power * strength));
    }

    // ARRIVAL1228. The observation already establishes survival at the start of the window.
    static double survival(double risk, double initial) {
        return risk <= initial ? 1 : (1 - risk) / (1 - initial);
    }

    /** 挨 taken 时这条命没了的概率（平滑） */
    public static double death(double taken, double ehp) {
        return 1 / (1 + Math.exp(-(taken - ehp) / DEATH_SPREAD));
    }

    /**
     * 写 s.needValue：这一窗打掉他的 − 自己挨的，谁可能倒下按 DEATH 算，两边一样；往后谁赢、他包里有多少都不猜。
     * 补给那一格 = 手占着干别的，回血和避险不比它强就不参选。执行命令那一格 = 赶路本身就在拉开，挨的比站着少；NaN = 和占着手一样。
     * 其余 NaN = 没这回事：没有划算的回血物，或拉开省不下什么
     */
    public static void fill(Snapshot s) {
        double[] v = s.needValue;
        java.util.Arrays.fill(v, Double.NaN);
        double in = during(s, H), away = fleeing(s);
        boolean heals = HealingFood.healPays(s);
        boolean splash = !s.buff.healInFlight && s.buff.hasHealing(s.inv)
                && (!SplashPath.moving(s) || SplashPath.offer(s) != null);
        ActionEffect bottle = splash || s.buff.healInFlight ? splashGain(s, 0) : null;
        ActionEffect bite = heals ? meal(s, H) : ActionEffect.NONE;
        if (s.target() == null && in <= 0) {
            v[Need.FIGHT.ordinal()] = v[Need.SUPPLY.ordinal()] = 0;
            v[Need.HEAL.ordinal()] = rest(s, heals ? bite : null, splash ? bottle : null);
            return;
        }
        double hp = s.self.hp + s.self.absorption, foe = s.foeEhp, pending = 0;
        if (s.buff.healInFlight && bottle.arrives() <= H) {
            if (during(s, bottle.arrives()) < hp) pending = bottle.self();
            hp += pending;
            foe += bottle.target();
        }
        // 只自卫赶路时本来就不出手，这一口不用拿出手去换，补上多少就赚多少
        boolean marching = s.targetFacts.defendOnly();
        Output out = marching ? Output.NONE : best(s, output(s));
        double ticks = out.ticks(0), dealt = ticks * out.damageRate, ordinary = contact(s, H), risk = falls(in, hp), wait = heals || splash ? 1 : risk;
        double trade = Math.min(foe, dealt) + ticks * out.wearRate, lost = Math.min(hp, in), fight = trade - lost + DEATH * falls(dealt, foe), heal = Double.NEGATIVE_INFINITY;
        if (heals) {
            double most = HealingFood.points(HealingFood.apple(s)), got = Math.clamp(HealingFood.missing(s, HealingFood.apple(s)) - pending, 0, most);
            double gift = free(s, out, bite) + got - most;
            heal = gift + (marching ? got : 0) - DEATH * falls(during(s, bite.arrives()), hp);
            wait = late(s, hp, foe, out, HealingFood.EAT_TICKS);
        }
        if (splash) {
            double got = Math.max(0, bottle.self() - pending), gift = free(s, out, bottle) + got - s.buff.healPower - bottle.target() - bottle.others();
            heal = Math.max(heal, gift + (marching ? got : 0) - DEATH * falls(during(s, bottle.arrives()), hp));
            wait = Math.min(wait, late(s, hp, foe, out, SPLASH_TICKS));
        }
        v[Need.FIGHT.ordinal()] = fight - DEATH * wait;
        v[Need.SUPPLY.ordinal()] = -lost - DEATH * Math.max(risk, wait);
        if (heals || splash) v[Need.HEAL.ordinal()] = fight + heal;
        else if (s.buff.healInFlight) v[Need.HEAL.ordinal()] = v[Need.FIGHT.ordinal()];
        if (in > 0 && (away < in || airborne(s))) {
            // 没东西可吃又不是在赶路，跑开还是这点血，躲得掉的只有正砸下来的那一锤
            double fall = DEATH * falls(heals || splash || marching ? away : Math.max(away, ordinary), hp);
            // 他会跟上来，该换的刀只是推后；赶路是真的走掉
            v[Need.AVOID.ordinal()] = -fall + (marching ? -Math.min(hp, away) : trade - Math.min(hp, away + ordinary));
            if (leaving(s)) v[Need.COMMAND.ordinal()] = -fall - Math.min(hp, away);
        }
    }

    /** 占手的时间早晚都要花，和接着打互相抵消；只有谁也没到跟前的那几 tick 是白赚的，锤子砸下来也算到了 */
    private static double free(Snapshot s, Output out, ActionEffect e) {
        if (s.target() == null) return 0;
        double alone = Math.min(arrival(s.target()), smashDuring(s, H) > 0 ? s.smashDue - s.tick : H);
        return Math.min(Math.min(e.handsFree(), out.start), alone) * out.damageRate;
    }

    /** 再换一下才用，lands tick 到手前倒下的可能：下一下是谁的看两边出手的快慢，我这一下能打倒他就不用吃了；到那时人在跟前 */
    private static double late(Snapshot s, double hp, double foe, Output out, double lands) {
        double hits = 0, harm = 0, blow = out.damageRate > 0 ? strike(s, s.target()) : 0;
        for (var o : s.locatedEnemies()) {
            hits += hitRate(o);
            harm += hitRate(o) * o.blowAgainst(s.self);
        }
        if (hits <= 0) return falls(during(s, lands), hp);
        double mine = blow > 0 ? out.damageRate / blow : 0, p = mine / (mine + hits), taken = Math.max(harm * lands, smashDuring(s, lands));
        return (foe <= blow ? 0 : p * falls(taken, hp)) + (1 - p) * falls(taken + harm / hits, hp);
    }

    /** 眼下还站着的人，挨 taken 会倒下的可能 */
    private static double falls(double taken, double life) {
        return 1 - survival(death(taken, life), death(0, life));
    }

    /** 没人打我、眼前也没人可打：补上缺的血，减掉这件东西和花掉的时间；吸收留到打起来再要 */
    private static double rest(Snapshot s, ActionEffect bite, ActionEffect bottle) {
        double eat = bite == null ? 0 : HealingFood.restored(s, HealingFood.apple(s), Double.MAX_VALUE) - bite.cost() - IDLE * bite.handsFree();
        double drink = bottle == null ? 0 : bottle.net() - IDLE * bottle.handsFree();
        return eat > 0 || drink > 0 ? Math.max(eat, drink) : Double.NaN;
    }
}
