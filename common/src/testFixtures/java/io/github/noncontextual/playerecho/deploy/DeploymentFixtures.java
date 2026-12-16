package io.github.noncontextual.playerecho.deploy;

import com.google.gson.JsonObject;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

public final class DeploymentFixtures {
    private DeploymentFixtures() {}

    public static boolean reserved(JsonObject root, DeploymentClaims.Unit unit, int squadSlots) {
        return conflict(root, Set.of(unit), "", "", squadSlots) != null;
    }

    public static String lastSettled(UUID owner) {
        return GenerationCommit.SETTLED.get(owner);
    }

    public static String abort() {
        if (NullStrike.job == null) return "没有开着的门";
        return NullStrike.close(NullStrike.job);
    }

    public static boolean paused() {
        return NullStrike.job != null && NullStrike.job.paused();
    }

    public static void replaceSettings(ServerPlayer p, StrikeSettings s) {
        NullStrike.editSettings(p, s, List.of(), () -> {}, () -> {});
    }

    public static boolean sending() {
        return PearlDeployment.bindings().entrySet().stream().anyMatch(e -> e.getValue() instanceof JsonObject b
                && b.get("state") instanceof com.google.gson.JsonPrimitive state && state.isString() && state.getAsString().equals("sending"));
    }

    public static boolean refreshOrbital(ItemStack stack) { return PearlRodStorage.refreshItems(null, stack); }

    public static boolean active() {
        for (var row : StealthDeployment.batches().entrySet()) if (row.getValue() instanceof JsonObject record
                && PearlRecord.text(record, "kind").equals("stealth")
                && !record.has("interrupted")
                && StealthDeployment.LIVE.contains(PearlRecord.text(record, "state"))) return true;
        return false;
    }

    public static int deployableCount(MinecraftServer server, java.util.Set<Integer> squads) {
        return StrikeJob.deployableCount(server, NullStrike.gateRoster.root(), squads);
    }

    public static boolean importantFrameCell(int along, int up) {
        boolean side = along == -2 || along == 1, edge = up == 0 || up == 4;
        return !(side && edge);
    }

    public static DeploymentClaims.Claim conflict(JsonObject root, Set<DeploymentClaims.Unit> units, String exceptKind, String exceptId, int squadSlots) {
        for (DeploymentClaims.Claim claim : DeploymentClaims.read(root, squadSlots)) if (units.contains(claim.unit())
                && !(claim.kind().equals(exceptKind) && claim.id().equals(exceptId))) return claim;
        return null;
    }
}
