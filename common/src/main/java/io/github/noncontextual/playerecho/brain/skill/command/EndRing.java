package io.github.noncontextual.playerecho.brain.skill.command;

import io.github.noncontextual.playerecho.brain.core.CommandParams;
import io.github.noncontextual.playerecho.brain.core.CommandMode;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

/**
 * 末地门边作战平台（end_campaign §2.6 第 1 条，brain_v3_target §3 ringStep 行）：跟随 / 归队的阵位在返回门收活范围内时领一段弧补环格，
 * 精确目标走上那一格（下面空着就搭）。同一格 ringStall tick 没搭上就对自己封掉（自己的停滞记账，与追龙那一支分开）。
 * 执行命令与闲置都进候选、兜底层最低（原路由里它在一切之前：站在门边不走的兵也补环格）；在公共部分之前（旧 ringStep 在收盾 / 足迹 / 听令之前），
 * 只自卫时不做。追龙时够不着龙的那一支仍在旧近战段（FIGHT，S2）
 */
public final class EndRing extends CommandSkill {
    /** 这一 tick 在搭的环格与开始搭它的 tick */
    private Vec3 cell;
    private long since;

    public EndRing(CommandCommon common) {
        super(common);
    }

    @Override
    public String id() {
        return "endRing";
    }

    @Override
    public boolean servesNeed(Need n) {
        return n == Need.COMMAND || n == Need.IDLE;
    }

    @Override
    public int fallback(Need n) {
        return RING;
    }

    @Override
    public boolean ready(SkillContext c) {
        CommandParams k = c.snap.command;
        return !c.snap.targetFacts.defendOnly() && commanded(k) && k.anchor() != null && nav.ringSite(k.anchor());
    }

    /** 坑底先上已有碗沿，抵沿后有环格要搭才可行。 */
    @Override
    public boolean feasible(SkillContext c) {
        return ready(c) && (entry(c) != null || nav.ringJob() != null);
    }

    private Vec3 entry(SkillContext c) {
        CommandParams k = c.snap.command;
        return k.mode() == CommandMode.HOLD || k.starting() || k.paused() ? null : nav.ringEntry();
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        if (nav.leavingPortal()) return Status.RUNNING;
        return body(r, c, out);
    }

    @Override
    Status body(IntentOwner o, SkillContext c, IntentSink out) {
        Vec3 entry = entry(c);
        if (entry != null) {
            cell = null;
            nav.lowerShield(o);
            nav.walkRingEntry(o, entry);
            return Status.RUNNING;
        }
        Vec3 job = nav.ringJob();
        long now = c.snap.tick;
        if (job == null) {
            cell = null;
            return Status.FAILURE;
        }
        if (!job.equals(cell)) {
            cell = job;
            since = now;
        } else if (now - since > nav.ringStall()) {
            nav.ringBan(job);
            cell = null;
            return Status.FAILURE;
        }
        nav.lowerShield(o);
        nav.buildTo(o, job);
        return Status.RUNNING;
    }

    /** 正在搭的环格（没有为 null；测试读） */
    public Vec3 cell() {
        return cell;
    }
}
