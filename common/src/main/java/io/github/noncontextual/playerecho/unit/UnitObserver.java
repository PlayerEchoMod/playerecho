package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

import java.util.UUID;

public interface UnitObserver {
    public enum Cmd { SHOUT, HEARD, SEEN, CALLOUT_ADOPT, LEADER_ACQUIRE, SOUND, SOUND_ACQUIRE }

    public void move(ServerPlayer player, boolean calm, boolean idle, boolean chase, boolean critArmed, int critSetups, String gaitStyle, String idleStyle, int[] idleCounts);
    public void end(ServerPlayer player);
    public void note(ServerPlayer player, String tag, String message);
    public void selected(ServerPlayer player, int target, String change);
    public void acquired(ServerPlayer player, double distance, int source);
    public void commandEvent(ServerPlayer player, Cmd event);
    public void regroup(ServerPlayer player, CommandLayer.Regroup regroup);
    boolean scanEnabled();
    public void threatCandidates(BotUnit unit, ServerPlayer player, long now);
    public void select(String branch, int offered, int rays, int visTests, long ns, boolean changed, double distance, String source);
    double distance(ServerPlayer player, LivingEntity target);
    public void sounds(int total, int audible, long ns);
    public void soundsOff();
    public void offered(double distance);
    public void threatSet(UUID id, Snapshot snapshot);
}
