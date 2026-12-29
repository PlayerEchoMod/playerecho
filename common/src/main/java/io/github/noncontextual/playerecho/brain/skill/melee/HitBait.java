package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.Knockback;
import io.github.noncontextual.playerecho.brain.core.Mechanics;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.AttackAtom;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.Triggers;

/**
 * 诱刀（docs/SKILLS.md §4.7 HitBait，techniques #45）：刚出过手时面朝对手按 S 退到他触及外，对着他点空挥一下（准星超出 3.0 = 点空，
 * 挥手动画对手看得见，服务端冷却清零），再在出手时刻 W 进场、准星在目标上出手。运行中离开触及也继续（§6.6）。
 * 阶段存在 SkillRun 参数里：0 BACK、1 已发出点空等回报、2 PUNISH。
 */
public final class HitBait extends TechniqueSkill implements ChaseUtility.Action {
    private static final String PHASE = "phase", BACK_TICKS = "backTicks", BAIT_TICK = "baitTick", RESPONDED = "responded",
            DENIED_MARK = "deniedMark", DENIALS = "denials", RETRIED = "retried";
    private static final int BACK = 0, CONFIRM = 1, PUNISH = 2;
    static final int MAX_BACK = 8, MAX_TICKS = 40, RESPONSE_WINDOW = 15;
    static final double BAIT_RANGE = 4.5, REACH = 3.0;

    public HitBait(ProfParams aim, TierTable tiers, Triggers log, SprintHit sprint) {
        super(aim, tiers, 1, log, sprint);
    }

    @Override
    public String id() {
        return "hitBait";
    }

    @Override
    public boolean continuesOutsideReach() {
        return true;
    }

    @Override
    public boolean ready(SkillContext c) {
        return capable(c) && c.target().visible;
    }

    // MELEEBID1228
    @Override
    public double bid(ChaseUtility.Prepared p, SkillContext c) {
        var t = c.target();
        var s = p.situation();
        var path = Exchange.motion(c.snap, t);
        int ready = -1, open = 0;
        double outward = opponentReach(c), advance = 0, v = s.self();
        for (int tick = 0; ; tick++) {
            double moved = path.x - advance, gap = s.reachDist() + moved, other = outward + moved;
            if (ready < 0) {
                if (gap > REACH && other > REACH && t.dist + moved <= BAIT_RANGE)
                    ready = tick + Mechanics.ticksToReady(0, c.self().attackPerTick, readyAt(c));
                else if (tick >= MAX_BACK) ready = Math.max(tick, s.due());
            }
            if (tick >= MAX_TICKS || ready >= 0 && tick >= ready && gap <= REACH) {
                var at = new ChaseUtility.Approach(s, tick, gap, path.x, v, path.grounded, open, 0);
                return p.strike(ChaseUtility.Option.GROUND, tick, at, 0);
            }
            if (tick >= s.answerAt() && Exchange.reaches(t, other)) open++;
            if (tick >= s.webTicks()) path.advance(path.floor(s.pushEdge(), s.pushDrop()));
            int move = ready < 0 ? -1 : tick + 1 >= ready && gap > REACH ? 1 : 0;
            v += move * (1 - Knockback.GROUND_DRAG) / Primitives.WALK;
            advance += v;
            v *= Knockback.GROUND_DRAG;
        }
    }

    @Override
    public SkillRun start(SkillContext c) {
        SkillRun r = super.start(c);
        r.param(PHASE, BACK);
        r.param(BACK_TICKS, 0);
        return r;
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        observeAttack(c);
        Snapshot.EnemyView t = c.target();
        if (t == null || weapon(c) == null || c.snap.tick - r.startTick > MAX_TICKS) return Status.FAILURE;
        Snapshot.SelfView s = c.self();
        Object weapon = weapon(c);
        int phase = (int) r.param(PHASE);
        if (phase == CONFIRM) {
            // 上一 tick 交了点空。被仲裁拒了：这一步不前进（§6.6 I1），回到 BAIT 重发，连续被拒超过 MAX_DENIED 判 FAILURE
            if (r.attackDenied > r.param(DENIED_MARK)) {
                double d = (r.has(DENIALS) ? r.param(DENIALS) : 0) + 1;
                if (d > SkillRun.MAX_DENIED) return Status.FAILURE;
                r.param(DENIALS, d);
                r.param(PHASE, BACK);
                phase = BACK;
            } else if (c.snap.report.attack == Snapshot.Outcome.DROPPED_USING || c.snap.report.attack == Snapshot.Outcome.DROPPED_OTHER) {
                // 执行时被丢弃（还在用物品等）：重试一次，再丢就放弃诱刀
                if (!r.has(RETRIED)) {
                    r.param(RETRIED, 1);
                    r.param(PHASE, BACK);
                    phase = BACK;
                }
            }
        }
        if (phase == CONFIRM) {
            r.param(DENIALS, 0);
            // 回报 EXECUTED 且没打中实体 = 诱刀一次；打中了（对手恰好跨进）就是普通出手
            if (c.snap.report.attack == Snapshot.Outcome.EXECUTED && c.snap.report.hitEntity) {
                count("hitBait:hit");
                return Status.FAILURE;
            }
            if (c.snap.report.attack == Snapshot.Outcome.EXECUTED) {
                count("hitBait");
                r.param(BAIT_TICK, c.snap.tick);
            } else {
                count("hitBait:lost:" + c.snap.report.attack.name().toLowerCase());
            }
            phase = PUNISH;
            r.param(PHASE, PUNISH);
        }
        if (phase == BACK) {
            double backed = r.param(BACK_TICKS);
            // 点空要两边都出触及：我够不着他（准星落空 = 点空），他也够不着我（他眼睛到我碰撞箱 > 3.0，地形高低时两者不同）
            if (!t.inReach && opponentReach(c) > REACH && t.dist <= BAIT_RANGE && !s.usingItem) {
                out.submit(Intent.of(r).put(Channel.LOOK, new Aim(t.eye)));
                // subPriority 1：触及外旧接近段每 tick 写选格（MAIN、0、挂载在前），同 subPriority 会把这一捆整捆挤掉
                Intent it = AttackAtom.click(r).subPriority(1).hotbar(weapon);
                out.submit(it);
                count("hitBait:click");
                r.param(DENIED_MARK, r.attackDenied);
                r.param(PHASE, CONFIRM);
                r.plannedAttack = c.snap.tick;
                return Status.RUNNING;
            }
            if (backed >= MAX_BACK) {
                count("hitBait:skipped");
                r.param(PHASE, PUNISH);
            } else {
                r.param(BACK_TICKS, backed + 1);
                out.submit(Intent.of(r).put(Channel.LOOK, new Aim(t.eye)));
                out.submit(Intent.of(r).subPriority(1).put(Channel.MOVE_PLANAR, new Move(-1, 0)).put(Channel.SPRINT, false));
                hold(r, weapon, out);
                // 退的时候不举盾（举盾移动 ×0.2 退不出去）；与移动分两捆，REFLEX 举盾拿走右键时照样退
                out.submit(Intent.of(r).subPriority(1).put(Channel.MOUSE_R, Button.RELEASE));
                r.plannedAttack = IntentOwner.NO_PLAN;
                return Status.RUNNING;
            }
        }
        if (r.has(BAIT_TICK) && !r.has(RESPONDED) && t.swingAgo == 0 && c.snap.tick - r.param(BAIT_TICK) <= RESPONSE_WINDOW) {
            r.param(RESPONDED, 1);
            count("hitBait:response");
        }
        int due = ticksToClick(r, c);
        if (due > 0 || !t.inReach || !aimed(r, c)) {
            hold(r, weapon, out);
            if (due <= 1 && !t.inReach) out.submit(Intent.of(r).subPriority(1).put(Channel.MOVE_PLANAR, new Move(1, 0)).put(Channel.SPRINT, false));
            out.submit(Intent.of(r).put(Channel.LOOK, io.github.noncontextual.playerecho.brain.skill.melee.AimTrack.track(c, aimPoint(c), aim.need("leadTicks"))));
            r.plannedAttack = due > 0 ? c.snap.tick + due : IntentOwner.NO_PLAN;
            return Status.RUNNING;
        }
        if (!readyToStrike(r, c, weapon, out)) return Status.RUNNING;
        if (!click(r, c, weapon, out)) {
            hold(r, weapon, out);
            return Status.RUNNING;
        }
        tag("hitBait:punish");
        afterClick(c);
        return Status.SUCCESS;
    }
}
