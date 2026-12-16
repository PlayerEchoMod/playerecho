package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputObserver;

import io.github.noncontextual.playerecho.brain.skill.reflex.JumpReset;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

public final class InputDiagnostics implements InputObserver {
    @Override
    public String itemSource() {
        return ItemSourceTrace.on ? ItemSourceTrace.caller() : null;
    }

    @Override
    public void criticalAttack(ServerPlayer player, Entity target, String source) {
        CritAudit.beforeAttack(player, target, source);
    }

    @Override
    public void flick(ServerPlayer player, Entity target) {
        HumanStats.flick(player, target);
    }

    @Override
    public boolean beforeAttack(ServerPlayer player, Entity target) {
        return HumanStats.beforeAttack(player, target);
    }

    @Override
    public void afterAttack(ServerPlayer player, boolean sprintHit) {
        HumanStats.afterAttack(player, sprintHit);
    }

    @Override
    public void swing(ServerPlayer player) {
        HumanStats.swing(player);
    }

    @Override
    public void headBeforeActions(ServerPlayer player, boolean jump, boolean bySkill, JumpReset.Outcome outcome) {
        HumanStats.headBeforeActions(player, jump, bySkill, outcome);
    }

    @Override
    public void headAfterActions(ServerPlayer player, String mainItem) {
        HumanStats.headAfterActions(player, mainItem);
    }

    @Override
    public void afterMove(ServerPlayer player) {
        HumanStats.afterMove(player);
    }

    @Override
    public void physicsHead(ServerPlayer player, BotInput input) {
        PhysicsAudit.head(player, input);
    }

    @Override
    public void physicsItems(ServerPlayer player, BotInput input, String when) {
        PhysicsAudit.items(player, input, when);
    }

    @Override
    public void physicsArm(BotInput input) {
        PhysicsAudit.arm(input);
    }

    @Override
    public void physicsSprint(ServerPlayer player, BotInput input) {
        PhysicsAudit.sprint(player, input);
    }

    @Override
    public void physicsTail(ServerPlayer player, BotInput input) {
        PhysicsAudit.tail(player, input);
    }

    @Override
    public void physicsSprintSent(ServerPlayer player, BotInput input) {
        PhysicsAudit.sprintSent(player, input);
    }

    @Override
    public long startTiming() {
        return TickProf.t0();
    }

    @Override
    public void timed(Phase phase, long start, boolean count) {
        int column = switch (phase) {
            case S_IN_IDLE -> TickProf.S_IN_IDLE;
            case IN_ELYTRA -> TickProf.IN_ELYTRA;
            case IN_AUDIT -> TickProf.IN_AUDIT;
            case IN_EDGE -> TickProf.IN_EDGE;
            case IN_GUARD -> TickProf.IN_GUARD;
            case IN_PUSH -> TickProf.IN_PUSH;
            case IN_SEND -> TickProf.IN_SEND;
        };
        if (count) TickProf.add(column, start);
        else TickProf.addTime(column, start);
    }
}
