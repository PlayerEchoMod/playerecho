package io.github.noncontextual.playerecho.brain.skill.mobility;

import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

import java.util.Set;

/**
 * 出传送门（载体车道，s2_design S2a / 职责表 A11）：身体站在门框里就往最近的出口走，任何需要下都跑（挂载角色 BACKGROUND）。走法是宿主寻路器的
 * Navigator.leavePortal（经 segment 交意图）；出门那一 tick 宿主记下 leftPortalAt：同 tick 稍后的指令技能读 leavingPortal 不动（B8），
 * 持腿的事实（SkillClaims PORTAL_EXIT）让旧近战段这一 tick 不跑（同改前 act 出门后当 tick 返回）
 */
public final class PortalExit implements Skill {
    /** 宿主一侧：这一 tick 在出门（已写下走路按键）返回 true */
    @FunctionalInterface
    public interface Port {
        boolean leave(IntentOwner owner);
    }

    private final Port port;

    public PortalExit(Port port) {
        this.port = port;
    }

    @Override public String id() { return "portalExit"; }
    @Override public Set<Purpose> purposes() { return Set.of(); }
    @Override public boolean ready(SkillContext c) { return true; }
    @Override public double suitability(SkillContext c) { return 1; }
    @Override public Range effectiveRange(SkillContext c) { return new Range(0, 0); }
    @Override public boolean countsForNear() { return false; }
    @Override public SkillRun start(SkillContext c) { throw new UnsupportedOperationException("mounted"); }
    @Override public Interruptibility interruptibility(SkillRun r) { return Interruptibility.ANY; }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        port.leave(r);
        return Status.RUNNING;
    }
}
