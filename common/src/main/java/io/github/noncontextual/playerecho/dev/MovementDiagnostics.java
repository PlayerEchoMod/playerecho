package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.unit.SoldierHost;

import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.mobility.Descend;
import io.github.noncontextual.playerecho.brain.skill.reflex.JumpReset;
import io.github.noncontextual.playerecho.brain.skill.sustain.Eat;
import net.minecraft.server.level.ServerPlayer;

import java.util.function.Supplier;

public final class MovementDiagnostics implements SoldierHost.Observer {
    @Override public boolean trackSnapshots() { return SnapChange.ON; }

    @Override public long[] initialSnapshot() { return SnapChange.fresh(); }

    @Override public void snapshot(Snapshot snapshot, long[] previous, boolean first) {
        SnapChange.observe(snapshot, previous, first);
    }

    @Override public Descend.Listener descent(Supplier<ServerPlayer> player) {
        return new DescendLog(player);
    }

    @Override public void jrDrawn(ServerPlayer player, JumpReset.Outcome outcome) {
        HumanStats.jrDrawn(player, outcome);
    }

    @Override public void eatStarted(ServerPlayer player, Purpose purpose, float health, double distance) {
        HumanStats.eatStarted(player, purpose, health, distance);
    }

    @Override public void eatEnded(ServerPlayer player, Purpose purpose, Eat.Outcome outcome, float health, int left, int elapsed, double distance) {
        HumanStats.eatEnded(player, purpose, outcome, health, left, elapsed, distance);
    }

    @Override public void eatHeld(ServerPlayer player, boolean moved) {
        HumanStats.eatHeld(player, moved);
    }

    @Override public void healTick(ServerPlayer player, boolean healing, float health, float absorption, int apples) {
        HumanStats.healTick(player, healing, health, absorption, apples);
    }
}
