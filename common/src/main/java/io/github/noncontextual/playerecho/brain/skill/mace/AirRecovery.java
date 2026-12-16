package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.flight.Recovery;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;

import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * 落地保护（docs/MACE.md §4.9，band ESCAPE 的常驻技能）：在空中、没有锤技能在管这段空中（宿主给的 busy 为假：没被打上天之外的技能接手）、
 * 不在滑翔（滑翔归 Descend / ElytraDive）、按 Recovery.expectedDamage 预计落地伤害 ≥ 习惯 recover.minDamage 时，按 Recovery 的顺序取做法。
 */
public final class AirRecovery implements Skill {
    private static final Range NONE = new Range(0, 0);
    private final Recovery recovery;
    private final BooleanSupplier busy;
    private boolean running;
    private Object netLease;

    public AirRecovery(TierTable tiers, BooleanSupplier busy) {
        this.recovery = new Recovery(tiers);
        this.busy = busy;
    }

    @Override
    public String id() {
        return "airRecovery";
    }

    @Override
    public Set<Purpose> purposes() {
        return Set.of(Purpose.ESCAPE);
    }

    @Override
    public boolean ready(SkillContext c) {
        return true;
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
        throw new UnsupportedOperationException("AirRecovery is mounted, not started");
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return running ? Interruptibility.NEVER : Interruptibility.ANY;
    }

    public boolean active() {
        return running;
    }

    /** 推进契约判卡死：这一次恢复结束（接网租约归 ElytraNet，不动） */
    @Override
    public void forceEnd(io.github.noncontextual.playerecho.brain.core.Snapshot s) {
        running = false;
    }

    /** Suspended recovery retains provenance, but is not an active competing input owner. */
    public boolean owned(){return running||netLease!=null;}

    public boolean yieldToNet(Object lease,Snapshot s,boolean confirmedInputs){
        if(lease==null||!confirmedInputs||!running||netLease!=null||s.self.onGround||s.self.inWater||!s.self.gliding||!s.mace.wearingElytra
                ||!s.mace.elytraUsable||s.self.usingItem||s.mace.inventoryBusy||!s.inv.cursorEmpty||s.inv.slotLock!=0)return false;
        netLease=lease;running=false;return true;
    }

    /** No new begin/draw: a failed native owner returns the remaining original attempt budget. */
    public void finishNetLease(Object lease,boolean resume){
        if(netLease!=lease)return;
        netLease=null;
        if(resume){recovery.resumeControl();running=true;}
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        if(netLease!=null)return Status.RUNNING;
        if (!running) {
            if (busy.getAsBoolean() || s.self.onGround || s.self.inWater || s.self.gliding || !s.mace.probed || s.self.vel.y() >= 0) return Status.RUNNING;
            // 往虚空掉归 Descend 的虚空自救（朝记得的落脚点飞回，AC-END-1..19）：这里只减落地伤害、不朝落脚点飞，原来抢先穿鞘翅展开，
            // 展开后推演不再报虚空、Descend 不接手，兵滑进虚空（11-16 全量回归 AC-END-14 三档 0 / 10）
            if (s.descend.voidFall) return Status.RUNNING;
            double min = c.habit.required("recover.minDamage");
            if (Recovery.expectedDamage(s) < min) return Status.RUNNING;
            if (recovery.begin(c, min) == Recovery.Method.NONE) return Status.RUNNING;
            running = true;
        }
        if (recovery.tick(r, c, out)) running = false;
        return Status.RUNNING;
    }
}
