package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.Arbiter;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.ItemUse;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;


/** SHIELD1228 */
public final class ShieldUse implements Skill {
    /** COMPOSE1227 */
    private ItemUse raise;
    private long raiseTick = Long.MIN_VALUE / 2;
    /** 每次举盾抽一个按住时长（HUM1223）：下限 8 = 举满 5 tick 后至少再挡 3 */
    static final io.github.noncontextual.playerecho.brain.core.Dist HOLD = new io.github.noncontextual.playerecho.brain.core.Dist.Clamped(
            new io.github.noncontextual.playerecho.brain.core.Dist.Normal(10, 2, true), 8, Arbiter.SHIELD_HOLD_MAX);
    private int holdTicks = Arbiter.SHIELD_HOLD;
    /** 按满 shield.maxHold 放下后，这一 tick 之前不再举 */
    private long dropUntil = Long.MIN_VALUE;

    static final float THREAT_COOLDOWN = 0.9f;
    /** 按满 maxHold 后放下多久：对手看到放下（视延迟约 2–3 tick）后够它走完一次出手 */
    static final int DROP = 20;

    @Override
    public String id() {
        return "shieldUse";
    }

    @Override
    public boolean ready(SkillContext c) {
        return true;
    }

    @Override
    public SkillRun start(SkillContext c) {
        return new SkillRun(this, null, Band.PARALLEL, c.regOrder, c.snap.tick, null);
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        Snapshot.EnemyView t = s.target();
        if (!s.fight.engage() || t == null || s.self.usingItem && !ItemUse.raising(s.self) || ItemUse.blockPremise(s) != null) return Status.RUNNING;

        var contact = new ShieldContact(c, holdTicks);
        boolean timed = contact.first <= PRE_RAISE;
        boolean committed = r.has(REFLEX_UNTIL) && s.tick <= r.param(REFLEX_UNTIL);
        if (!timed && s.tick < dropUntil) return Status.RUNNING;
        if (!timed && !committed && s.self.usingItem && s.self.useTicks >= c.habit.required("shield.maxHold")) {
            dropUntil = s.tick + DROP;
            raise = null;
            return Status.RUNNING;
        }
        boolean fresh = raise == null || s.tick - raiseTick > 1;
        if (fresh && timed && contact.swing < contact.first - contact.up) return Status.RUNNING;
        double worth = contact.saved - contact.delayed(s);
        if (!(worth > 0 || committed && contact.saved == 0)) return Status.RUNNING;
        if (timed) r.param(REFLEX_UNTIL, Math.max(committed ? r.param(REFLEX_UNTIL) : 0, s.tick + contact.first + 2));
        boolean reflex = timed || committed;
        if (!reflex && s.parallel != null) return Status.RUNNING;
        if (fresh) {
            raise = ItemUse.block(null);
            holdTicks = (int) HOLD.sample(c.rng);
        }
        raiseTick = s.tick;
        Intent it = raise.tick(s, r, null, true);
        it.minHold = true;
        it.holdTicks = holdTicks;
        it.noTap = true;
        if (reflex) it.band(Band.REFLEX);
        out.submit(it);
        return Status.RUNNING;
    }

    private static final String REFLEX_UNTIL = "reflexUntil";

    double axeExchange(SkillContext c) {
        if (!ItemUse.raising(c.self()) || c.target() == null) return Double.NaN;
        for (var e : c.snap.visibleEnemies()) if (e.breaksShield()) {
            var contact = new ShieldContact(c, holdTicks);
            return contact.breaker ? contact.saved : 0;
        }
        return Double.NaN;
    }

    /** 预举窗口：举满 blockDelay（5 tick）+ 按下到原版开始用的链路约 2 tick + 余量 2 tick */
    static final int PRE_RAISE = 9;

    /**
     * 预判对手下一刀还有几 tick（看得见的挥手节奏，同 JumpReset：看到 ≥ 2 个间隔时 = 间隔指数平均 − (swingAgo + 1)，过了期按 0，过期超过 PRE_RAISE 为 −1）；
     * 节奏不够时推算冷却在 [0.9, 1) 记 1；都看不出为 −1
     */
    static int swingIn(Snapshot.EnemyView t) {
        if (t.swingIntervals >= 2 && !Float.isNaN(t.swingInterval)) {
            // swingAgo 从「看到」挥手算起；看到的那一帧比它真挥手晚 viewDelay − CLIENT_LAG tick，真实的下一刀相应早这么多
            int lag = (int) Math.max(0, Math.round(t.viewDelay - Snapshot.EnemyView.CLIENT_LAG));
            int d = Math.round(t.swingInterval) - (t.swingAgo + 1) - lag;
            // 过期太久 = 它在等、节奏断了：不再预判（否则一个不出手的对手会把兵一直压在盾后面）
            return d < -PRE_RAISE ? -1 : Math.max(0, d);
        }
        return t.estCooldown >= THREAT_COOLDOWN && t.estCooldown < 1f ? 1 : -1;
    }
}
