package io.github.noncontextual.playerecho.brain.skill.command;

import io.github.noncontextual.playerecho.brain.core.CommandMode;
import io.github.noncontextual.playerecho.brain.core.CommandParams;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.Status;

/**
 * 归队（brain_v3_target §3 follow() 行「归队」，v3_contracts §7）：命令 REGROUP = 需要层换到执行命令时开的那一段（ReturnCommitment，原因 outOfScope /
 * targetLost / leaderLeftWorld）。停顿中（刚打完，regroup.delay）原地只环顾不走（SKILLS §4.7 Idle；停顿中需要多半是闲置，由站住接），停顿结束赶路回阵位
 * （homing 到站位由命令层的站位给；牵引区出界回区心）。归队途中只自卫 = 公共部分里组合的攻击原子（CommandCommon.defend，停顿中也打），走路不停；
 * 需要仍是执行命令（hasTarget 不算只自卫的目标）
 */
public final class Regroup extends CommandSkill {
    public Regroup(CommandCommon common) {
        super(common);
    }

    @Override
    public String id() {
        return "regroup";
    }

    @Override
    public int fallback(Need n) {
        return TRAVEL;
    }

    @Override
    public boolean ready(SkillContext c) {
        CommandParams k = c.snap.command;
        return k.mode() == CommandMode.REGROUP && k.anchor() != null;
    }

    @Override
    Status body(IntentOwner o, SkillContext c, IntentSink out) {
        CommandParams k = c.snap.command;
        if (k.paused()) {
            nav.pause(Pause.LOOK, "pause");
            return Status.RUNNING;
        }
        return walk(o, c, k.anchor());
    }
}
