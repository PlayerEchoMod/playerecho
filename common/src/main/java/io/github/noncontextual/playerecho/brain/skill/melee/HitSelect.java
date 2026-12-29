package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Rng;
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
 * 攻击选择（docs/SKILLS.md §4.7 HitSelect，techniques #24）：冷却好了不先出手，按住 W + 疾跑等对手先打我；挨打后过 offset tick、
 * 准星在目标上就疾跑满蓄力出手，客户端自身水平速度 ×0.6（Mouse.click），受到的击退剩 60%。等 maxWait tick 没挨打就照常出手。
 * 等的这段主动不举盾：以 REFLEX、subPriority 1 申请松右键，压过 ShieldUse 在对手冷却将满时的 REFLEX 举盾（真人 hit-select 时不举盾）。
 */
public final class HitSelect extends TechniqueSkill implements ChaseUtility.Action {
    private static final String OFFSET = "offset", MAX_WAIT = "maxWait", HIT = "hit", WAITED = "waited", WTAP = "wtap", SIDE = "side";
    /** 到出手时刻后、出手前，准星一直不在目标上的放弃线 */
    private static final int GIVE_UP = 10;

    public HitSelect(ProfParams aim, TierTable tiers, Triggers log, SprintHit sprint) {
        super(aim, tiers, 2, log, sprint);
    }

    @Override
    public String id() {
        return "hitSelect";
    }

    @Override
    public boolean ready(SkillContext c) {
        return capable(c) && c.target().visible;
    }

    // MELEEBID1228
    @Override
    public double bid(ChaseUtility.Prepared p, SkillContext c) {
        var skill = params(c);
        int ready = p.ready(), limit = ready + (int) skill.need(MAX_WAIT), at = limit;
        int offset = (int) Math.max(0, Math.round(skill.dist(OFFSET).sample(Rng.Centre.RNG))), reply = -1;
        var me = c.self();
        var t = c.target();
        if (me.freshHit && ready == 0) at = offset;
        else if (p.situation().counter() > 0) {
            int beat = Exchange.answer(t, ready);
            double close = (me.canSprint ? Primitives.RUN : 1 / Primitives.WALK) - p.situation().flee();
            double gap = Math.max(0, opponentReach(c) - close * beat);
            if (beat < at && Exchange.reaches(t, gap)) reply = beat;
        }
        if (me.canSprint && !me.sprinting) at = Math.max(1, at);
        var hit = me.canSprint ? ChaseUtility.Option.SPRINT : ChaseUtility.Option.GROUND;
        double alone = p.strike(hit, at, p.start(), 0);
        if (reply < 0) return alone;
        // 先挨他这一刀再还手；他不打过来就白等到耐心用尽
        var after = ChaseUtility.struck(p, t, reply, 1 + offset);
        double swings = Exchange.swinging(t);
        return swings * (p.strike(hit, after.tick(), after, 0) - p.situation().counter()) + (1 - swings) * alone;
    }

    @Override
    public SkillRun start(SkillContext c) {
        SkillRun r = super.start(c);
        ProfParams p = params(c);
        r.param(OFFSET, Math.max(0, Math.round(p.dist(OFFSET).sample(c.rng))));
        r.param(MAX_WAIT, p.need(MAX_WAIT));
        r.param(SIDE, c.rng.nextBoolean() ? 1 : -1);
        return r;
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        observeAttack(c);
        if (c.target() == null || weapon(c) == null) return Status.FAILURE;
        Snapshot.SelfView s = c.self();
        Object weapon = weapon(c);
        int wtap = 3;
        int due = ticksToClick(r, c);
        if (due > 0) {
            hold(r, weapon, out);
            r.plannedAttack = c.snap.tick + due;
            if (s.canSprint && due <= wtap && !s.usingItem) runKeys(r, out);
            return Status.RUNNING;
        }
        // 到出手时刻：等对手先打我（时刻取决于对手，没有确定 eta，§5.5）
        r.plannedAttack = IntentOwner.NO_PLAN;
        double waited = r.has(WAITED) ? r.param(WAITED) : 0;
        r.param(WAITED, waited + 1);
        if (!r.has(HIT) && s.freshHit) r.param(HIT, c.snap.tick);
        boolean timeout = !r.has(HIT) && waited >= r.param(MAX_WAIT);
        if (!r.has(HIT) && !timeout || r.has(HIT) && c.snap.tick < r.param(HIT) + r.param(OFFSET)) {
            hold(r, weapon, out);
            // 等的时候 W + A/D 斜走：疾跑保持住，又不直往对手身上撞
            if (s.canSprint && !s.usingItem) {
                out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, new Move(1, (int) r.param(SIDE))).put(Channel.SPRINT, true));
            }
            out.submit(Intent.of(r).band(Band.REFLEX).subPriority(1).put(Channel.MOUSE_R, Button.RELEASE));
            return Status.RUNNING;
        }
        if (waited > r.param(MAX_WAIT) + GIVE_UP) return Status.FAILURE;
        if (!readyToStrike(r, c, weapon, out)) return Status.RUNNING;
        int pressed = r.has(WTAP) ? (int) r.param(WTAP) : 0;
        if (s.canSprint && !s.sprinting && pressed < wtap) {
            r.param(WTAP, pressed + 1);
            hold(r, weapon, out);
            runKeys(r, out);
            return Status.RUNNING;
        }
        if (!aimed(r, c)) {
            hold(r, weapon, out);
            return Status.RUNNING;
        }
        strike(r, c, weapon, out);
        tag(r.has(HIT) ? "hitSelect" : "hitSelect:timeout");
        afterClick(c);
        return Status.SUCCESS;
    }
}
