package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Mechanics;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan;
import io.github.noncontextual.playerecho.brain.skill.melee.Footwork;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

import java.util.function.LongPredicate;
import java.util.function.Predicate;

/**
 * 防连击（pvp_skills_0806.md §4），只写 JUMP，珍珠交给现有珍珠逃生。
 * <ul>
 * <li>每挨一下给一次起跳机会。落地后（或给机会时已在地上）均匀等 0..hopDelayMax tick，每个周期以 hopSkip 跳过这一跳、重掷间隔
 *     （真人节奏，档 3 也保留）。到点再看值不值：他的下一刀要先于我的出手、并且落在这一跳的滞空里，跳起来才少挨；
 *     会不会误了自己的下一剑由 {@link Footwork#shouldHopAfterHit} 比。跳完冷却 jumpCooldown；挨打后 armTicks 还没跳成就作废。</li>
 * <li>每挨一下比一次留下和扔珍珠各剩多少血，走更划算才申请拉开。逃生接单时让出起跳，真正开始动作才保留 pearlCooldown。</li>
 * </ul>
 * 与 JumpReset 分工：JumpReset 在挨打之前预判起跳卸力；本反射在挨打之后。只看有没有看得见的目标，不看在做哪个需要；
 * 同一 tick 都要跳时一起按空格。状态在实例里（每兵一个实例）。
 */
public final class ComboBreak extends Reflex {
    public record Response(Predicate<SkillContext> request, LongPredicate started) {}

    private final Response response;
    private int jumpCd, pearlCd;
    private long requestedAt = Long.MIN_VALUE;
    /** 已给过起跳 / 珍珠机会的连击数 */
    private int jumpGiven, pearlGiven, priorHits;
    private long lastHit = Long.MIN_VALUE / 2;
    private boolean armed;
    /** 连跳节奏：本周期落地后要等的 tick、已在地上的 tick、本周期跳过；上一 tick 不在地上 */
    private int hopDelay, groundTicks;
    private boolean skipHop, drawn, airborne = true;
    private int jumps, pearls, skips;

    /** 一跳在空中几 tick */
    private static final int AIR = Primitives.jump(Double.POSITIVE_INFINITY).airTicks();

    public ComboBreak(Response response) {
        this.response = response;
    }

    @Override
    public String id() {
        return "comboBreak";
    }

    /** 申请起跳次数、珍珠逃生接下次数、跳过的周期数（单元、GameTest） */
    public int jumps() {
        return jumps;
    }

    public int pearls() {
        return pearls;
    }

    public int skips() {
        return skips;
    }

    /** 有待跳的机会（单元） */
    boolean armed() {
        return armed;
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        Snapshot.SelfView self = c.self();
        if (jumpCd > 0) jumpCd--;
        if (pearlCd > 0) pearlCd--;
        if (requestedAt != Long.MIN_VALUE && s.tick > requestedAt) {
            if (!response.started.test(requestedAt)) {
                pearlCd = 0;
                jumpGiven = 0; // 保留 pearlGiven，同一连击数只恢复起跳。
            }
            requestedAt = Long.MIN_VALUE;
        }
        int hits = self.hitsInRow;
        if (hits > priorHits) lastHit = s.tick;
        priorHits = hits;
        boolean grounded = self.onGround && !self.inWater && !self.climbing && !self.vehicle && !self.gliding;
        if (s.tick - lastHit > num(c.prof, id(), "armTicks")) armed = false;
        else if (hits > 0) {
            if (response != null && hits != pearlGiven && pearlCd == 0) {
                pearlGiven = hits;
                if (s.inv.has(ItemIds.PEARL) && self.cooldownTicks(ItemIds.PEARL) == 0 && leaveGain(s) > 0 && response.request.test(c)) {
                    requestedAt = s.tick;
                    pearls++;
                    pearlCd = (int) num(c.prof, id(), "pearlCooldown");
                    armed = false;
                    jumpGiven = hits;
                }
            }
            if (hits != jumpGiven && jumpCd == 0) {
                jumpGiven = hits;
                armed = true;
                // 给机会时已在地上：从这一 tick 起开一个周期
                if (grounded) restart();
            }
        }
        if (hits == 0) {
            jumpGiven = pearlGiven = 0;
            armed = false;
        }
        if (!grounded) {
            airborne = true;
            return Status.RUNNING;
        }
        if (airborne) {
            airborne = false;
            restart();
        }
        // 没有待跳时不掷签（不动这名兵的战斗随机流）
        if (!armed) {
            groundTicks++;
            return Status.RUNNING;
        }
        if (!drawn) draw(c);
        if (groundTicks++ < hopDelay) return Status.RUNNING;
        // 受击那一 tick 不跳：击退已经给了速度，下一 tick 多半已离地，按了也是空按
        Snapshot.EnemyView t = s.target();
        if (t == null || !t.visible || self.usingItem || self.freshHit) return Status.RUNNING;
        if (skipHop) {
            skips++;
            restart();
            return Status.RUNNING;
        }
        armed = false;
        jumpCd = (int) num(c.prof, id(), "jumpCooldown");
        if (hitFirst(s, t) && Footwork.shouldHopAfterHit(c)) {
            out.submit(Intent.of(r).put(Channel.JUMP, true));
            jumps++;
        }
        return Status.RUNNING;
    }

    /** 他的下一刀先于我的，且在这一跳的滞空里。距离两边一起缩短，算在两边 */
    private static boolean hitFirst(Snapshot s, Snapshot.EnemyView t) {
        int run = (int) Math.ceil(Math.max(0, t.dist - DiveForecast.REACH) * Primitives.SPRINT);
        int foe = Math.max(run, (int) Math.ceil(t.swingPeriod() - t.swingAgo - t.viewDelay));
        int mine = Math.max(run, Mechanics.ticksToReady(s.self.attackProgress, s.self.attackPerTick, ShieldUse.THREAT_COOLDOWN));
        return foe <= Math.min(AIR, mine);
    }

    /** 扔一发珍珠走（八个方向、飞几 tick 里最好的）比留下多剩多少血；真走哪条路、走不走得成由逃生那边比。连着没还上手，留下那一边打得出的伤害按已见次数往下估（Laplace 接续律） */
    private static double leaveGain(Snapshot s) {
        var t = s.target();
        if (t == null || !t.visible) return 0;
        double leave = Double.NEGATIVE_INFINITY;
        for (int fly = 5; fly < NeedValue.H; fly += 5) for (int k = 0; k < 8; k++) {
            Vec3 way = new Vec3(Math.sin(k * Math.PI / 4), 0, Math.cos(k * Math.PI / 4));
            double far = PearlPlan.distance(s, way, s.self.pos.y(), fly);
            if (far > 0) leave = Math.max(leave, NeedValue.travel(s, s.self.pos.add(way.scale(far)), fly, ItemIds.PEARL));
        }
        double stay = NeedValue.travel(s, s.self.pos, 0, null) + NeedValue.dealt(s) * 2 / (s.self.hitsInRow + 2);
        return leave - stay;
    }

    /** 从这一 tick 起开一个连跳周期（间隔与跳过到有待跳时再掷） */
    private void restart() {
        groundTicks = 0;
        drawn = false;
    }

    /** 掷本周期：间隔 0..hopDelayMax 均匀取整，以 hopSkip 跳过这一跳 */
    private void draw(SkillContext c) {
        drawn = true;
        hopDelay = c.rng.nextInt((int) num(c.prof, id(), "hopDelayMax") + 1);
        skipHop = c.rng.nextDouble() < num(c.prof, id(), "hopSkip");
    }
}
