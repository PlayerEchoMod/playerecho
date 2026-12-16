package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

import java.util.Set;

/** 有界的纯横移，不选站位；与出手按键互不占用通道。 */
public final class Crowd implements Skill {
    private static final Range NONE = new Range(0, 0);

    @Override
    public String id() {
        return "crowd";
    }

    @Override
    public Set<Purpose> purposes() {
        return Set.of();
    }

    @Override
    public boolean ready(SkillContext c) {
        // R6-3 补挂进注册表后它是服务打的 NEED 挂载，没声明做法时 ready 算进「打可行」（Brain.infeasible，N2）：只在有看得见的目标、近战族打法在近战阶段时可行
        Snapshot.EnemyView t = c.snap.target();
        return t != null && t.visible && c.snap.fight.melee();
    }

    @Override
    public double suitability(SkillContext c) {
        return 1;
    }

    @Override
    public Range effectiveRange(SkillContext c) {
        return NONE;
    }

    @Override
    public boolean countsForNear() {
        return false;
    }

    @Override
    public SkillRun start(SkillContext c) {
        return new SkillRun(this, null, Band.MAIN, c.regOrder, c.snap.tick, null);
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return Interruptibility.ANY;
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        Snapshot.EnemyView t = s.target();
        // 4l：占包围方位的整段不横移（那是包围自己的走位，AC-ENC-6）
        if (t == null || !t.visible || !s.fight.melee() || s.fight.retreat() || s.encircle.encircling || s.encircle.flanking) return Status.RUNNING;
        if (!s.crowd.moving()) return Status.RUNNING;
        int dir = s.crowd.sideStep;
        Vec3 to = t.pos.sub(s.self.pos);
        double d = Math.hypot(to.x(), to.z());
        if (d < 1e-9) return Status.RUNNING;
        out.submit(Intent.of(r).subPriority(1).put(Channel.MOVE_PLANAR, new Steer(-to.z() / d * dir, to.x() / d * dir)));
        return Status.RUNNING;
    }
}
