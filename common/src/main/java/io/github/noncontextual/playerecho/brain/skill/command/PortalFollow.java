package io.github.noncontextual.playerecho.brain.skill.command;

import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.Status;

/**
 * 跟首领过门（AC-PORTAL-1，brain_v3_target §3 follow() 行「过门」）：首领过了门、轮到自己出发（PortalFollow 的错开）时走进同一扇门，进了门框站着等原版传送。
 * 只有领袖锚点跟过门（R16），追猎与装备托管中不跟——这些由宿主的 portalGate 给 null。出门（leavePortal）归载体车道，不在这里。
 * 兜底层 1：门边平台之后、跟随起飞与赶路之前（原路由顺序）；闲置下站在门里由站住（Stand）接
 */
public final class PortalFollow extends CommandSkill {
    public PortalFollow(CommandCommon common) {
        super(common);
    }

    @Override
    public String id() {
        return "portalFollow";
    }

    @Override
    public int fallback(Need n) {
        return PORTAL;
    }

    @Override
    public boolean ready(SkillContext c) {
        return commanded(c.snap.command) && nav.portalGate() != null;
    }

    @Override
    Status body(IntentOwner o, SkillContext c, IntentSink out) {
        Vec3 gate = nav.portalGate();
        if (gate == null) return Status.FAILURE;
        if (nav.insidePortal()) nav.pause(Pause.NONE, "portal");
        else nav.enterPortal(o, gate);
        return Status.RUNNING;
    }
}
