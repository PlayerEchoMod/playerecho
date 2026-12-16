package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.brain.skill.reflex.JumpReset;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

public interface InputObserver {
    public enum Phase { S_IN_IDLE, IN_ELYTRA, IN_AUDIT, IN_EDGE, IN_GUARD, IN_PUSH, IN_SEND }

    String itemSource();
    void criticalAttack(ServerPlayer player, Entity target, String source);
    public void flick(ServerPlayer player, Entity target);
    public boolean beforeAttack(ServerPlayer player, Entity target);
    public void afterAttack(ServerPlayer player, boolean sprintHit);
    public void swing(ServerPlayer player);
    public void headBeforeActions(ServerPlayer player, boolean jump, boolean bySkill, JumpReset.Outcome outcome);
    public void headAfterActions(ServerPlayer player, String mainItem);
    public void afterMove(ServerPlayer player);
    void physicsHead(ServerPlayer player, BotInput input);
    void physicsItems(ServerPlayer player, BotInput input, String when);
    void physicsArm(BotInput input);
    void physicsSprint(ServerPlayer player, BotInput input);
    void physicsTail(ServerPlayer player, BotInput input);
    void physicsSprintSent(ServerPlayer player, BotInput input);
    long startTiming();
    void timed(Phase phase, long start, boolean count);
}
