package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitObserver;

import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

import java.util.UUID;

public final class UnitDiagnostics implements UnitObserver {
    @Override
    public void move(ServerPlayer player, boolean calm, boolean idle, boolean chase, boolean critArmed, int critSetups, String gaitStyle, String idleStyle, int[] idleCounts) {
        HumanStats.move(player, calm, idle, chase, critArmed, critSetups, gaitStyle, idleStyle, idleCounts);
    }

    @Override
    public void end(ServerPlayer player) {
        HumanStats.end(player);
    }

    @Override
    public void note(ServerPlayer player, String tag, String message) {
        BotTrace.note(player, tag, message);
    }

    @Override
    public void selected(ServerPlayer player, int target, String change) {
        HumanStats.selected(player, target, change);
    }

    @Override
    public void acquired(ServerPlayer player, double distance, int source) {
        HumanStats.acquired(player, distance, source);
    }

    @Override
    public void commandEvent(ServerPlayer player, Cmd event) {
        HumanStats.commandEvent(player, event);
    }

    @Override
    public void regroup(ServerPlayer player, CommandLayer.Regroup regroup) {
        HumanStats.regroup(player, regroup);
    }

    @Override
    public boolean scanEnabled() {
        return ScanProbe.on();
    }

    @Override
    public void threatCandidates(BotUnit unit, ServerPlayer player, long now) {
        ScanProbe.threatCandidates(unit, player, now);
    }

    @Override
    public void select(String branch, int offered, int rays, int visTests, long ns, boolean changed, double distance, String source) {
        ScanProbe.select(branch, offered, rays, visTests, ns, changed, distance, source);
    }

    @Override
    public double distance(ServerPlayer player, LivingEntity target) {
        return ScanProbe.dist(player, target);
    }

    @Override
    public void sounds(int total, int audible, long ns) {
        ScanProbe.sounds(total, audible, ns);
    }

    @Override
    public void soundsOff() {
        ScanProbe.soundsOff();
    }

    @Override
    public void offered(double distance) {
        ScanProbe.offered(distance);
    }

    @Override
    public void threatSet(UUID id, Snapshot snapshot) {
        ScanProbe.threatSet(id, snapshot);
    }
}
