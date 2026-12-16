package io.github.noncontextual.playerecho.brain.skill.command;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.CommandMode;
import io.github.noncontextual.playerecho.brain.core.CommandParams;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.Continuation;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

import java.util.Set;

/**
 * 指令技能（v3_contracts §1.7，legacy_migration S1）：执行命令 / 闲置的正式候选，读 Snapshot.command，经 NavPort（宿主 NavService）移动。
 * 每 tick 先做公共部分（CommandCommon.prelude），再做本技能的事。兜底层（fallback）复现原路由顺序：门边平台 0 &lt; 过门 1 &lt; 跟随起飞 2 &lt; 按命令模式互斥的
 * 跟随 / 移动到 / 归队 3；闲置下门边平台 0 &lt; 站住 1 &lt; 漫步 2。
 * 赶路（{@link #walk}）的技能是腿（LEGS）的正式持有者（SkillClaims holds，legacy_migration「AI 助手定（工程）」）：脱困在赶路体内；搭桥中段报承诺；
 * 寻路器故意等（桥头排队、等让路）登记为推进（progress 的 STEP）；换到回血 / 避险 / 补给、新动作还没占腿的过渡 tick 继续走（裁决 2，续做 MAINTAIN），
 * 新动作开始由打断表挂起它，或仲裁把腿给了别人就停
 */
public abstract class CommandSkill implements Skill {
    private static final Range ANY = new Range(0, Double.MAX_VALUE);
    /** 原路由顺序（兜底层，CandidateSets 只在最低的有可行候选的一层里抽） */
    static final int RING = 0, PORTAL = 1, LIFT = 2, TRAVEL = 3, STAND = 1, WANDER = 2;
    /** 执行命令下的站住 / 漫步（站位命令本身就是执行命令的内容，S0 旧命令段在这个需要下照跑漫步 / 原地看；AC-M2-6）：赶路之后 */
    static final int STAND_COMMAND = 4, WANDER_COMMAND = 5;

    protected final CommandCommon common;
    protected final NavPort nav;
    /** 上一次本技能动腿（赶路）的 tick：腿的占用、搭桥承诺、过渡续做只认真在走的那一个 */
    private long movedAt = Long.MIN_VALUE / 2;
    /** 过渡续做中仲裁把腿给了别人（本技能的移动被拒）：不再续做，直到再被选中 */
    private boolean legsLost;
    /** 推进契约的自报进度：寻路器故意等的 tick 各记一步 */
    private long steps;

    protected CommandSkill(CommandCommon common) {
        this.common = common;
        this.nav = common.nav;
    }

    @Override
    public Need serves() {
        return Need.COMMAND;
    }

    @Override
    public Set<Purpose> purposes() {
        return Set.of(Purpose.TRAVEL);
    }

    @Override
    public double suitability(SkillContext c) {
        return 1;
    }

    @Override
    public Range effectiveRange(SkillContext c) {
        return ANY;
    }

    @Override
    public boolean countsForNear() {
        return false;
    }

    @Override
    public SkillRun start(SkillContext c) {
        return new SkillRun(this, Purpose.TRAVEL, Band.COMMAND, c.regOrder, c.snap.tick, null);
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        if (chosen(c)) legsLost = false;
        if (nav.leavingPortal()) return Status.RUNNING;
        if (common.prelude(r, c.snap, out)) return Status.RUNNING;
        // 应呼救（first_principles_1104 C9）：远的先跑过去，不管本技能的命令（跟随 / 驻扎 / 巡逻 / 自由活动一样，作者 11-07）；只自卫时不应
        Vec3 run = c.snap.targetFacts.defendOnly() ? null : nav.calloutRun();
        if (run != null) return answer(r, c, run);
        // 命令已不归本技能（到站转闲置、换了模式）：续做 / 承诺不再替旧命令走路（S0 旧命令段按当 tick 的命令走，当场换分支；AC-HOME-3）
        if (!ready(c)) return Status.FAILURE;
        return body(r, c, out);
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return Interruptibility.ANY;
    }

    /** 本技能这一 tick 的事（公共部分已做）；FAILURE = 这一 tick 没活 */
    abstract Status body(IntentOwner o, SkillContext c, IntentSink out);

    /** 有命令且不是交战（交战时命令不占通道） */
    static boolean commanded(CommandParams k) {
        return k.mode() != CommandMode.NONE && k.mode() != CommandMode.ATTACK;
    }

    /** 赶路去阵位，起步延迟中原地只环顾（旧 follow 的 move / start 两支） */
    Status travelOrStart(IntentOwner o, SkillContext c) {
        CommandParams k = c.snap.command;
        if (k.starting()) {
            nav.pause(Pause.LOOK, "start");
            return Status.RUNNING;
        }
        return walk(o, c, k.anchor());
    }

    /**
     * 赶路：身体卡住先脱困（朝阵位；只自卫时照常，裁决 8），否则按命令赶路；记下动腿与故意等。
     * 寻路器的完整路已走到头（按它的目标半径到了）而命令层还没收工（到站口径不同，如巡逻 3D 1 格）：照旧每 tick 交目的地，但不算动腿——
     * 不持腿 / 视角、不进推进契约（同漫步的有意站着）；改前每 100 tick 判一次停挂、停挂 200 tick，循环不止（[stall] … follow=0/1 next=-）
     */
    Status walk(IntentOwner o, SkillContext c, Vec3 dest) {
        if (dest == null) return Status.FAILURE;
        if (nav.waiting()) steps++;
        if (common.unstuck(o, c.snap)) {
            movedAt = c.snap.tick;
            return Status.RUNNING;
        }
        nav.travel(o, dest, true);
        if (!nav.pathSpent()) movedAt = c.snap.tick;
        return Status.RUNNING;
    }

    /** 应呼救跑过去：同赶路记动腿与故意等，卡住朝那边脱困 */
    Status answer(IntentOwner o, SkillContext c, Vec3 dest) {
        movedAt = c.snap.tick;
        if (nav.waiting()) steps++;
        if (nav.unstick(o, dest)) return Status.RUNNING;
        nav.run(o, dest);
        return Status.RUNNING;
    }

    /** 本技能这一 tick 或上一 tick 动过腿（SkillClaims holds 的事实：持有 LEGS / LOOK） */
    public boolean moving(long tick) {
        return movedAt >= tick - 1;
    }

    /** 赶路被门挡住（腿 / 视角被吃、补给、整理背包占着）只是暂时的：门只管开始，不让执行命令判不可行（不吃需要层 20 tick 不可行冷却，AC-LEASH patrol / hold） */
    @Override
    public boolean gateOnlyStarts() {
        return true;
    }

    @Override
    public long progress() {
        return steps;
    }

    @Override
    public void forceEnd(Snapshot s) {
        movedAt = Long.MIN_VALUE / 2;
        legsLost = false;
    }

    @Override
    public void denied(SkillRun r, Intent i) {
        Skill.super.denied(r, i);
        if (i.has(Channel.MOVE_PLANAR)) legsLost = true;
    }

    /** 搭桥中段是承诺锁（N3 §2.2，原挂在旧命令段）：只算真在走的那一个；搭路改飞要起飞时不锁（作者 2026-11-17，AC-FLIGHT-BRIDGE-1） */
    @Override
    public double commitment(SkillContext c) {
        return moving(c.snap.tick) && ready(c) && nav.bridging() && !c.snap.lift.overBridge ? io.github.noncontextual.playerecho.brain.core.Commitment.of(c.habit, "bridge", "bridge") : 0;
    }

    /** 过渡 tick 继续原来的移动（裁决 2）：上一 tick 还在走、需要换到回血 / 避险 / 补给、腿还没被拿走 */
    @Override
    public Continuation continues(SkillContext c) {
        Need n = c.snap.need;
        if ((n == Need.HEAL || n == Need.AVOID || n == Need.SUPPLY) && moving(c.snap.tick) && !legsLost && ready(c)) return Continuation.MAINTAIN;
        return Skill.super.continues(c);
    }
}
