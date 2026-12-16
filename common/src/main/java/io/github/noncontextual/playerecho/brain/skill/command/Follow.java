package io.github.noncontextual.playerecho.brain.skill.command;

import io.github.noncontextual.playerecho.brain.core.CommandMode;
import io.github.noncontextual.playerecho.brain.core.CommandParams;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.Status;

/**
 * 跟随首领（brain_v3_target §3 follow() 行）：命令 FOLLOW、有阵位时赶路去阵位——首领足迹、首领行程、接力目的地都在 NavPort.travel 里；
 * 起步延迟中原地只环顾（StartDelay 由命令层给 starting）。到了阵位不走时命令层给 WANDER，归漫步。飞上去归跟随起飞（FollowLift，兜底层更低）
 */
public final class Follow extends CommandSkill {
    public Follow(CommandCommon common) {
        super(common);
    }

    @Override
    public String id() {
        return "follow";
    }

    @Override
    public int fallback(Need n) {
        return TRAVEL;
    }

    @Override
    public boolean ready(SkillContext c) {
        CommandParams k = c.snap.command;
        return k.mode() == CommandMode.FOLLOW && k.anchor() != null;
    }

    @Override
    Status body(IntentOwner o, SkillContext c, IntentSink out) {
        return travelOrStart(o, c);
    }
}
