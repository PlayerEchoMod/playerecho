package io.github.noncontextual.playerecho.brain.skill.command;

import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.Status;

/**
 * 在阵位附近闲着（brain_v3_target §3 follow() 行「漫步」，legacy_migration S1 闲置候选）：停顿判据（Pause.of，宿主写进 Snapshot.idle）是「闲着」时接活，
 * 写停顿给宿主；走动、环顾、仪式由 Idle 姿态做（取代旧 Survival.wander）。有意站着：不持有腿，不进推进契约
 */
public final class Wander extends CommandSkill {
    public Wander(CommandCommon common) {
        super(common);
    }

    @Override
    public String id() {
        return "wander";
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
        return n == Need.COMMAND ? WANDER_COMMAND : WANDER;
    }

    @Override
    public boolean ready(SkillContext c) {
        return c.snap.idle.on && !c.snap.idle.lookOnly;
    }

    @Override
    Status body(IntentOwner o, SkillContext c, IntentSink out) {
        nav.pause(Pause.WANDER, "wander");
        return Status.RUNNING;
    }
}
