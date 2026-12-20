package io.github.noncontextual.playerecho.boot;

import io.github.noncontextual.playerecho.deploy.DeploymentClaims;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.deploy.Staging;
import net.minecraft.server.level.ServerPlayer;

final class EquipmentRecoveryBindings implements EquipmentEscrow.RecoveryContext {
    @Override public String pendingLife(String name) { return StagedBots.pendingLife(name); }

    @Override public boolean hasUnit(ServerPlayer player) { return NullArmy.unitOf(player) != null; }

    @Override public void releaseDeployment(ServerPlayer player) { Staging.clearProtection(player); }

    @Override public String batchOwner(String task) { return DeploymentClaims.batchOwner(task); }

    @Override public boolean mayReclaim(ServerPlayer leader, ServerPlayer player, String owner) {
        return NullArmy.mayReclaimEquipment(leader, player, owner);
    }
}
