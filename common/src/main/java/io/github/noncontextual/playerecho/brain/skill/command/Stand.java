package io.github.noncontextual.playerecho.brain.skill.command;

import io.github.noncontextual.playerecho.brain.core.CommandMode;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.Status;

/**
 * 站住（legacy_migration S1 闲置候选，三处合成）：起步延迟与归队前的停顿原地只环顾（停顿判据 Pause.of 的「只环顾」，宿主写进 Snapshot.idle），
 * 进了门框站着等原版传送。兜底层在漫步之前；只自卫时公共部分照样还手（停顿中被贴身也打，v3_contracts §7 第 4 条）
 */
public final class Stand extends CommandSkill {
    public Stand(CommandCommon common) {
        super(common);
    }

    @Override
    public String id() {
        return "stand";
    }

    @Override
    public Need serves() {
        return Need.IDLE;
    }

    /** 闲置与执行命令都服务（执行命令下排在赶路之后：命令是站位 / 听令时由它接，legacy_migration S1 B3 缺口） */
    @Override
    public boolean servesNeed(Need n) {
        return n == Need.COMMAND || n == Need.IDLE;
    }

    @Override
    public int fallback(Need n) {
        return n == Need.COMMAND ? STAND_COMMAND : STAND;
    }

    /** 被困也算（legacy_migration S1 回归修复：脱困原在旧 act()，没目标就跑、不看有没有命令；闲置候选全不可行时没人脱困，AC-STUCK-2） */
    @Override
    public boolean ready(SkillContext c) {
        return c.snap.idle.lookOnly || inPortal(c) || nav.trapped() || listening(c);
    }

    /** 听到喊话站住、转头看喊话的位置（公共部分 prelude 做；S0 旧路由里听令在一切赶路之前，站位 / 闲着的兵也听，AC-BRAIN-3b）；只自卫时不听 */
    private boolean listening(SkillContext c) {
        return nav.callout() != null && !c.snap.targetFacts.defendOnly();
    }

    private boolean inPortal(SkillContext c) {
        return commanded(c.snap.command) && nav.portalGate() != null && nav.insidePortal();
    }

    @Override
    Status body(IntentOwner o, SkillContext c, IntentSink out) {
        if (common.unstuck(o, c.snap)) return Status.RUNNING;
        if (c.snap.idle.lookOnly) nav.pause(Pause.LOOK, c.snap.command.mode() == CommandMode.REGROUP ? "pause" : "start");
        else if (inPortal(c)) nav.pause(Pause.NONE, "portal");
        else if (listening(c)) return Status.RUNNING;
        else if (!nav.trapped()) return Status.FAILURE;
        return Status.RUNNING;
    }
}
