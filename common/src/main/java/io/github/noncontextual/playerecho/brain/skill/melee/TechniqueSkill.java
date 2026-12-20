package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.Triggers;

/**
 * 1b 近战技巧的共用部分（docs/SKILLS.md §4.7）：档位读本兵习惯 tier.&lt;id&gt;（§8.6 过渡），低于 minTier 门控为假（档 0 = 不用这个技巧、照常出手）；
 * 只用剑、斧（快捷栏没有就门控为假）；触发记进本兵的 Triggers；疾跑中出手交给 SprintHit 的尾段重置。
 */
abstract class TechniqueSkill extends MeleeSkill {
    private final TierTable tiers;
    private final int minTier;
    protected final Triggers log;
    private final SprintHit sprint;

    protected TechniqueSkill(ProfParams aim, TierTable tiers, int minTier, Triggers log, SprintHit sprint) {
        super(aim);
        this.tiers = tiers;
        this.minTier = minTier;
        this.log = log;
        this.sprint = sprint;
    }

    /** 本兵这一技能的档；档案没写为 −1 */
    protected final int tier(SkillContext c) {
        return (int) c.habit.num("tier." + id(), -1);
    }

    /** 本档参数；档低于 minTier 或该档不会为 null */
    protected final ProfParams params(SkillContext c) {
        int t = tier(c);
        return t < minTier ? null : io.github.noncontextual.playerecho.brain.skill.TierLerp.at(tiers, c.habit.num("tier." + id(), -1));
    }

    /** 门控的共同部分：会（档够）、有目标、快捷栏有剑或斧 */
    protected final boolean capable(SkillContext c) {
        return params(c) != null && c.target() != null && weapon(c) != null;
    }

    protected final void count(String key) {
        if (log != null) log.count(key);
    }

    /** 出手捆的标签：MainSlot 确认执行后才计数 */
    protected final void tag(String key) {
        if (log != null) log.pending(key);
    }

    /** 出手 tick 在疾跑：命中后的重置照本兵习惯（与 SprintHit 同一个尾段） */
    protected final void afterClick(SkillContext c) {
        if (sprint != null && c.self().sprinting) sprint.startTail(c);
    }

    protected static void runKeys(SkillRun r, IntentSink out) {
        out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, new Move(1, 0)).put(Channel.SPRINT, true));
    }

    /** 冷却到 0.9 还要几 tick（技能不读 MainSlot 抽的 k 时用它推算出手时刻） */
    protected static int ticksTo09(Snapshot.SelfView s) {
        return io.github.noncontextual.playerecho.brain.core.Mechanics.ticksToReady(s.attackProgress, s.attackPerTick, 0.9f);
    }

    /** 当前朝向下"对手 → 我"相对对手头朝向的水平夹角（度，0 = 正对，180 = 正背后）；原版盾的判定量 */
    protected static double behindAngle(SkillContext c) {
        return io.github.noncontextual.playerecho.brain.core.ShieldFront.angle(c.target(), c.self().pos);
    }

    /** 对手眼睛到我碰撞箱（宽 0.6、高 1.8，站姿）的最近距离：对手够不够得着我 */
    protected static double opponentReach(SkillContext c) {
        Snapshot.EnemyView t = c.target();
        io.github.noncontextual.playerecho.brain.core.Vec3 p = c.self().pos;
        double x = Math.max(p.x() - 0.3, Math.min(p.x() + 0.3, t.eye.x()));
        double y = Math.max(p.y(), Math.min(p.y() + 1.8, t.eye.y()));
        double z = Math.max(p.z() - 0.3, Math.min(p.z() + 0.3, t.eye.z()));
        return Math.sqrt((x - t.eye.x()) * (x - t.eye.x()) + (y - t.eye.y()) * (y - t.eye.y()) + (z - t.eye.z()) * (z - t.eye.z()));
    }

    protected static void release(SkillRun r, IntentSink out) {
        out.submit(Intent.of(r).put(Channel.MOUSE_R, Button.RELEASE));
    }

    /** 这一 tick 就要出手：准星跟上目标；右键还按着（举盾 / 吃东西）就先松开，这一 tick 不出手，返回 false */
    protected final boolean readyToStrike(SkillRun r, SkillContext c, String weapon, IntentSink out) {
        r.plannedAttack = c.snap.tick;
        trackTarget(r, c, out);
        if (!c.self().usingItem) return true;
        hold(r, weapon, out);
        release(r, out);
        return false;
    }
}
