package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.ItemAttack;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Mechanics;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.ShieldFront;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.core.WeaponProfile;
import io.github.noncontextual.playerecho.brain.data.Perfect;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

import java.util.Map;

/**
 * 完全体的贴身出手，结构出自 GPT Astra（arena.astra.Exchange v5）：蓄力还差几 tick 时起跳，空中松疾跑，下落再砍；被连打就直压上去还手。
 * 用哪件、多早起跳、砍完要不要让开，都从那件东西的属性算（WeaponProfile），不看它叫什么；空手也是一件。
 * 带着锤、长矛、三叉戟、盾、弓弩的还不归这里
 */
public final class ItemExchange extends MeleeSkill {
    /** 接手时换上的走位习惯（arena.astra.Astra），放手时还原 */
    private static final java.util.List<Map.Entry<String, Double>> HABITS = java.util.List.of(Map.entry("jumpReset.use", 1.0), Map.entry("keepRange.use", 0.0), Map.entry("strafe.adTap.use", 0.0),
            Map.entry("strafe.keepDistance.0", 1.65), Map.entry("strafe.keepDistance.1", 2.25), Map.entry("style.crit", 3.0), Map.entry("style.knock", 0.35));
    private static final String[] OTHERS = {ItemIds.MACE, ItemIds.SPEAR, ItemIds.SHIELD, ItemIds.BOW, ItemIds.CROSSBOW, ItemIds.TRIDENT};

    private final ResolvedProfile profile;
    private final Map<String, Double> own = new java.util.TreeMap<>();
    private static final Primitives.Jump JUMP = Primitives.jump(Double.POSITIVE_INFINITY);
    /** 起跳后正落在暴击窗口中间那一 tick：蓄力还差这么多就可以跳 */
    public static final int MIDFALL = JUMP.critFrom() + (JUMP.critTicks() - 1) / 2;

    private long jumpAt = Long.MIN_VALUE / 2, stepUntil = Long.MIN_VALUE;
    private int side;

    ItemExchange(ProfParams aim, ResolvedProfile profile) {
        super(aim);
        this.profile = profile;
    }

    @Override public String id() { return "itemExchange"; }
    @Override public boolean ready(SkillContext c) { return true; }

    /** 这名兵的近身归不归这里管；换手时顺带换习惯 */
    boolean takes(Snapshot s) {
        boolean mine = Perfect.on(profile) && s.inv.weapons != null;
        for (String other : OTHERS) mine = mine && s.inv.where(other) == Snapshot.Where.NONE;
        if (mine && own.isEmpty()) HABITS.forEach(h -> {
            own.put(h.getKey(), profile.required(h.getKey()));
            profile.override(h.getKey(), h.getValue());
        });
        else if (!mine && !own.isEmpty()) {
            own.forEach(profile::override);
            own.clear();
        }
        return mine;
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        observeAttack(c);
        Snapshot s = c.snap;
        var me = s.self;
        var t = s.target();
        if (t == null || !t.visible || !s.fight.melee() || s.fight.retreat() || me.gliding || me.usingItem) return Status.RUNNING;
        if (!t.inReach && t.dist > 6) return Status.RUNNING;

        int slot = pick(s, t);
        Object item = key(s, slot);
        boolean held = slot == s.inv.selected;
        int due = Math.max(Mechanics.ticksToReady(me.attackProgress, me.attackPerTick, 1), immune(s, t));
        boolean counter = held && !s.combatDefendOnly && me.hitsInRow > 0
                && (me.hurtTime > 0 || me.hitsInRow >= 2) && t.hurtTime <= Math.max(3, t.viewDelay)
                && (!t.inReach || t.reachDist >= 2.35 || me.hitsInRow >= 2);
        if (t.allyInCrosshair) {
            if (!s.crowd.moving() && !s.combatDefendOnly) {
                if (s.tick >= stepUntil) {
                    side = c.rng.nextBoolean() ? 1 : -1;
                    stepUntil = s.tick + 6;
                }
                out.submit(Intent.of(r).subPriority(1).put(Channel.MOVE_PLANAR, new Move(0, side)));
            }
        } else if (counter && (!t.inReach || t.reachDist >= 2.35) && t.dist <= 4.5) {
            // 这时为了跳劈松键，对方就能一直把我挡在触及外
            if (!me.wallAhead && !s.crowd.moving() && !me.inWater && !me.climbing && !me.vehicle) {
                var toward = t.pos.sub(me.pos);
                Intent close = Intent.of(r).subPriority(1).put(Channel.MOVE_PLANAR, new Steer(toward.x(), toward.z()));
                if (me.canSprint) close.put(Channel.SPRINT, true);
                out.submit(close);
            }
        } else if (held) footwork(r, s, t, s.inv.weapons[slot], due, out);
        if (!s.fight.engage()) return Status.RUNNING;

        trackTarget(r, c, out);
        var breaker = opened(s, t) ? null : Arms.breaker(s, c.habit);
        if (breaker != null && breaker.slot() < 9 && ItemAttack.aimed(t)) {
            hit(r, c, Arms.key(s, breaker), out, Button.CLICK, ItemAttack.Basis.CROSSHAIR, 0);
            return Status.RUNNING;
        }
        if (!t.allyInCrosshair && held && ItemAttack.aimed(t)) {
            boolean charged = me.attackProgress > 0.9f && t.crosshair;
            boolean lastChance = charged && lastChance(t.reachDist, me.fallDistance, me.vel.y());
            if (counter && charged || (due == 0 || lastChance) && !waitForHit(me, t)) {
                hit(r, c, item, out, Button.CLICK, ItemAttack.Basis.CROSSHAIR, 0);
                return Status.RUNNING;
            }
        }
        hold(r, item, out);
        return Status.RUNNING;
    }

    /** 快捷栏里接下来 WINDOW tick 打掉他最多血的那格：每下多疼、蓄多久、换过去要不要重新蓄；一样时不换手 */
    private static int pick(Snapshot s, Snapshot.EnemyView t) {
        int best = s.inv.selected;
        double top = -1;
        for (int k = 0; k < 9; k++) {
            int i = (s.inv.selected + k) % 9;
            var w = s.inv.weapons[i];
            double ready = k == 0 ? Mechanics.ticksToReady(s.self.attackProgress, s.self.attackPerTick, 1) : Arms.SWAP + w.cooldown();
            double burn = w.traits().fire() > 0 ? BURN : 0;
            double worth = (t.meleeTaken(w.damage(), 0) / period(w.cooldown()) + burn) * Math.max(0, Arms.WINDOW - ready);
            if (worth <= top + 1e-9) continue;
            top = worth;
            best = i;
        }
        return best;
    }

    /** 着火每秒掉 1 点，不吃护甲 */
    private static final double BURN = 1 / 20.0;

    /** 挨过一下的人 10 tick 内同样疼的打不进去，蓄得再快也只能这么密 */
    private static double period(double cooldown) {
        return Math.max(Primitives.HURT_TICKS, cooldown);
    }

    /** 我上一下打中以后，他还有几 tick 打不进去 */
    private static int immune(Snapshot s, Snapshot.EnemyView t) {
        return Math.max(0, Primitives.HURT_TICKS - 1 - Math.min(Primitives.HURT_TICKS, s.report.sinceHit(t.id)));
    }

    private static Object key(Snapshot s, int slot) {
        var arm = s.inv.arms[slot];
        return arm == null ? new HotbarSlot(slot) : Arms.key(s, arm);
    }

    /** 他的盾这一刻挡不住我：没举起来、没对着我，或者刚砍过还没看到结果 */
    private static boolean opened(Snapshot s, Snapshot.EnemyView t) {
        return !t.blocking && t.raiseTicks < Mechanics.SHIELD_DELAY - t.viewDelay || t.allyInCrosshair
                || !ShieldFront.inFront(t, s.self.pos) || s.report.sinceHit(t.id) <= t.viewDelay;
    }

    /** 已经能砍了还肯为暴击等几 tick：多打的血抵得过晚出手，还要算上等的时候先挨一下暴击就没了 */
    private static int patience(WeaponProfile w) {
        double gain = 0.5 * (w.damage() - w.traits().enchant()) / w.damage();
        int late = 0;
        while (late + 1 < JUMP.critFrom()
                && gain * (1 - Exchange.risk(late + 1, Snapshot.EnemyView.CLIENT_LAG)) > (late + 1) / period(w.cooldown())) late++;
        return late;
    }

    public static boolean lastChance(double reachDist, double fall, double vy) {
        return reachDist >= Range.MELEE_REACH - Primitives.RUN || fall > 0 && vy <= -0.25;
    }

    private static boolean waitForHit(Snapshot.SelfView me, Snapshot.EnemyView t) {
        if (!t.crosshair) return false;
        if (t.hurtTime > Math.max(3, t.viewDelay) && t.dist < 2.8) return true;
        if (me.onGround || me.inWater || me.climbing || me.blind || t.dist > 2.9) return false;
        if (me.fallDistance > 0) return me.sprinting && me.vel.y() > -0.25;
        return Mechanics.ticksToFall(me.vel.y(), me.fallDistance) <= 3;
    }

    private void footwork(SkillRun r, Snapshot s, Snapshot.EnemyView t, WeaponProfile w, int due, IntentSink out) {
        var me = s.self;
        if (me.inWater || me.climbing || me.blind || me.vehicle || s.combatDefendOnly) return;
        int soonest = earliestJump(w);
        boolean closing = !t.inReach && t.dist >= 4.2 && t.dist <= 5.6 && me.sprinting;
        if (me.onGround && s.tick - jumpAt >= 10 && !me.wallAhead && !t.raising
                && (due >= soonest && due <= MIDFALL && t.dist <= 4.2 || closing && due < soonest)) {
            out.submit(Intent.of(r).put(Channel.JUMP, true));
            jumpAt = s.tick;
        } else if (me.onGround && due > MIDFALL && t.inReach) {
            // 离能起跳还早：站着比让开多挨的刀更亏时让开
            double body = t.dist - t.reachDist;
            if (Exchange.step(s, due - MIDFALL, Range.MELEE_REACH + body, t.maxReach() + KeepRange.DEADBAND + body, 0) < 0) {
                var away = me.pos.sub(t.pos);
                out.submit(Intent.of(r).subPriority(1).put(Channel.MOVE_PLANAR, new Steer(away.x(), away.z())).put(Channel.SPRINT, false));
            }
        }
        if (brake(me, t, due)) {
            // 只松疾跑键，W 会一直按到出手，疾跑断不掉
            Intent stop = Intent.of(r).subPriority(1).put(Channel.SPRINT, false);
            if (me.sprinting) stop.put(Channel.MOVE_PLANAR, Move.NONE);
            out.submit(stop);
        }
    }

    public static boolean brake(Snapshot.SelfView me, Snapshot.EnemyView t, int due) {
        return brake(me.onGround, t.inReach, t.dist, due);
    }

    public static boolean brake(boolean ground, boolean reach, double distance, int due) {
        return !ground && due <= 4 && (reach || distance < 3.8);
    }

    public static int earliestJump(WeaponProfile w) {
        return JUMP.critFrom() - patience(w);
    }
}
