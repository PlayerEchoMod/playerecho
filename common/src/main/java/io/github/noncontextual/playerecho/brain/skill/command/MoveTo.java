package io.github.noncontextual.playerecho.brain.skill.command;

import io.github.noncontextual.playerecho.brain.core.CommandMode;
import io.github.noncontextual.playerecho.brain.core.CommandParams;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.Status;

/**
 * 移动到点（brain_v3_target §3 follow() 行「移动到」）：命令 MOVE_TO（驻扎 / 集合点、每兵站格、就地点、追猎搜索点）或 PATROL（巡逻当前路点）时走过去，
 * 起步延迟中原地只环顾。站定后命令层给 HOLD / WANDER，归漫步
 */
public final class MoveTo extends CommandSkill {
    public MoveTo(CommandCommon common) {
        super(common);
    }

    @Override
    public String id() {
        return "moveTo";
    }

    @Override
    public int fallback(Need n) {
        return TRAVEL;
    }

    @Override
    public boolean ready(SkillContext c) {
        CommandParams k = c.snap.command;
        return (k.mode() == CommandMode.MOVE_TO || k.mode() == CommandMode.PATROL) && k.anchor() != null;
    }

    @Override
    Status body(IntentOwner o, SkillContext c, IntentSink out) {
        return travelOrStart(o, c);
    }
}
