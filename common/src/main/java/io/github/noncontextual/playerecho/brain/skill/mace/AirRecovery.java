package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.flight.Recovery;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;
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
 * 不在滑翔（滑翔归 Descend / ElytraDive）、做失足自救选中的鞘翅或风弹；没接失足自救时自己比。
 */
public final class AirRecovery implements Skill {
    private static final Range NONE = new Range(0, 0);
    private final Recovery recovery;
    private final BooleanSupplier busy;
    private boolean running;
    private Object netLease;
    private BooleanSupplier flight = () -> false;

    public AirRecovery(TierTable tiers, BooleanSupplier busy) {
        this.recovery = new Recovery(tiers);
        this.busy = busy;
    }

    /** 航线还在飞：翅膀重新张开就交还给它，自救只管张开以前 */
    public AirRecovery flight(BooleanSupplier routing) {
        flight = routing;
        return this;
    }

    /**
     * 失足自救的让位（design/fall_rescue.md §5；士兵宿主接 Descend.airCall / airAnswer）：开始前问 call——null 照自己的顺序；NONE 先别开始（失足自救在选 / 在做）；
     * ELYTRA / WIND 是效用选中的那一种，只做它、做不做得了都回 answer
     */
    public interface Handoff {
        Recovery.Method call(Snapshot s);

        void answer(Snapshot s, boolean took);
    }

    private Handoff handoff;

    public AirRecovery handoff(Handoff h) {
        handoff = h;
        return this;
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

    @Override
    public boolean ownsCarrier(SkillContext c) {
        return running;
    }

    @Override
    public Set<Resource> held(Set<Resource> declared, Snapshot s) {
        return running && s != null && recovery.steering(s) ? MaceKit.STEERING : declared;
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
            Recovery.Method only = handoff == null ? null : handoff.call(s);
            if (only == Recovery.Method.NONE) return Status.RUNNING;
            if (only != null) {
                boolean took = recovery.begin(c, only) != Recovery.Method.NONE;
                handoff.answer(s, took);
                if (!took) return Status.RUNNING;
            } else if (recovery.begin(c) == Recovery.Method.NONE || recovery.handsOver()) return Status.RUNNING;
            running = true;
        }
        if (s.self.gliding && flight.getAsBoolean()) {
            running = false;
            return Status.RUNNING;
        }
        if (recovery.fallOver(s) || recovery.tick(r, c, out)) running = false;
        return Status.RUNNING;
    }
}
