package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.ItemAttack;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.Triggers;

/**
 * 挨打还手（design/sword_092.md D2，G3），机会候选（§6.5 E5）。每次挨打（freshHit）抽一次反应 d tick（档表 react），反应先于接手：
 * [挨打 + d, 挨打 + d + window) 内蓄力 ≥ 本兵 cooldownTarget、目标在触及内、没在用物品 → 可用；反应期间原技能照跑（它自己先出手了，蓄满就不再成立）。
 * 窗口里再挨打从新的那一下重新算。被抽中后准星对上就出手；能疾跑就按住 W + 疾跑（带得上击退就带，不为等疾跑续上而拖），
 * 在空中下落、没在疾跑时不按（原版出手就是暴击）；抽中起 giveUp tick 内没出手、或离开触及 → 失败。在跑的是攻击选择（hitSelect，有意等对手先打、挨打后它自己出手）时不抢
 */
public final class TradeHit extends TechniqueSkill implements ChaseUtility.Action {
    private long hitTick = Long.MIN_VALUE / 2, react;
    private long groundTick = Long.MIN_VALUE;
    private double groundY;

    public TradeHit(ProfParams aim, TierTable tiers, Triggers log, SprintHit sprint) {
        super(aim, tiers, 1, log, sprint);
    }

    @Override
    public String id() {
        return "tradeHit";
    }

    @Override
    public boolean opportunistic() {
        return true;
    }

    /** 离开触及要当 tick 判失败，不能停在 MainSlot 的触及外暂停里 */
    @Override
    public boolean continuesOutsideReach() {
        return true;
    }

    @Override
    public boolean defersTo(Skill running) {
        return running instanceof HitSelect;
    }

    /** 时机按反应，不抽 clickK */
    @Override
    protected boolean drawsClickK(SkillContext c) {
        return false;
    }

    @Override
    public boolean ready(SkillContext c) {
        if (!capable(c)) return false;
        Snapshot.SelfView s = c.self();
        if (s.onGround) {
            groundTick = c.snap.tick;
            groundY = s.pos.y();
        }
        // 每次挨打抽一次（同一 tick 多次被问只抽一次）
        if (s.freshHit && hitTick != c.snap.tick) {
            hitTick = c.snap.tick;
            react = Math.max(0, Math.round(params(c).dist("react").sample(c.rng)));
        }
        long since = c.snap.tick - hitTick - react;
        return since >= 0 && since < params(c).need("window") && s.attackProgress >= readyAt(c) && c.target().inReach && !s.usingItem;
    }

    /** 在空中下落、没在疾跑：原版这一下就是暴击，不按疾跑把它丢掉 */
    private static boolean critInHand(Snapshot.SelfView s) {
        return !s.onGround && s.fallDistance > 0 && !s.sprinting;
    }

    // OPEN1228
    private double floor(SkillContext c) {
        double floor = c.snap.mace.groundY;
        return !Double.isFinite(floor) && groundTick >= hitTick - 1 ? groundY : floor;
    }

    @Override
    public double bid(ChaseUtility.Prepared p, SkillContext c) {
        var me = c.self();
        var skill = params(c);
        if (skill == null) return Double.NaN;
        int wait = ChaseUtility.tradeWait(c, skill.need("giveUp"), floor(c));
        if (wait > 0) return p.strike(ChaseUtility.Option.CRIT, Math.max(wait, p.ready()), p.start(), 0);
        if (critInHand(me) && critCapable(me)) return p.crit();
        // 左键在这一拍的疾跑键生效之前结算。
        return me.sprinting ? p.sprint() : p.ground();
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        observeAttack(c);
        Object weapon = weapon(c);
        Snapshot.EnemyView t = c.target();
        if (t == null || weapon == null || !t.inReach || params(c) == null) return Status.FAILURE;
        Snapshot.SelfView s = c.self();
        double left = params(c).need("giveUp") - (c.snap.tick - r.startTick);
        if (left <= 0) return Status.FAILURE;
        // TRADE1228
        boolean aimed = aimed(r, c);
        int wait = aimed ? ChaseUtility.tradeWait(c, left, floor(c)) : 0;
        if (wait > 0) {
            r.plannedAttack = c.snap.tick + wait;
            out.submit(Intent.of(r).subPriority(1).put(Channel.MOVE_PLANAR, Move.NONE).put(Channel.SPRINT, false));
            trackTarget(r, c, out);
            hold(r, weapon, out);
            return Status.RUNNING;
        }
        if (s.canSprint && !s.usingItem && !critInHand(s)) runKeys(r, out);
        r.plannedAttack = IntentOwner.NO_PLAN;
        if (!aimed) {
            hold(r, weapon, out);
            return Status.RUNNING;
        }
        if (!readyToStrike(r, c, weapon, out)) return Status.RUNNING;
        if (!hit(r, c, weapon, out, io.github.noncontextual.playerecho.brain.core.Button.CLICK, ItemAttack.Basis.SEEN, 1)) {
            hold(r, weapon, out);
            return Status.RUNNING;
        }
        tag("tradeHit");
        afterClick(c);
        return Status.SUCCESS;
    }
}
