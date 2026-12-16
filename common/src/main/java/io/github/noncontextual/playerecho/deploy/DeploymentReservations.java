package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.world.WorldState;
import java.util.Locale;

public final class DeploymentReservations {
    private static long cachedRevision = -1;
    private static int cachedTick;
    private static java.util.Map<DeploymentClaims.Unit, java.util.List<DeploymentClaims.Claim>> index;

    private static java.util.function.Function<String, String> lifeOf;

    private static int squadSlots;

    public static void wireRoster(java.util.function.Function<String, String> life, int slots) {
        lifeOf = life;
        squadSlots = slots;
    }

    private DeploymentReservations() {}

    public static void invalidate() { index = null; }

    private static java.util.Map<DeploymentClaims.Unit, java.util.List<DeploymentClaims.Claim>> index() {
        long revision = WorldState.documentViewRevision();
        int tick = WorldState.server() == null ? 0 : WorldState.server().getTickCount();
        if (index == null || cachedRevision != revision || cachedTick != tick) {
            var next = new java.util.HashMap<DeploymentClaims.Unit, java.util.List<DeploymentClaims.Claim>>();
            for (var claim : DeploymentClaims.readCurrent(squadSlots)) next.computeIfAbsent(claim.unit(), key -> new java.util.ArrayList<>()).add(claim);
            index = next; cachedRevision = revision; cachedTick = tick;
        }
        return index;
    }

    public static boolean reserved(String name) {
        String life = lifeOf.apply(name);
        return life != null && index().containsKey(new DeploymentClaims.Unit(name.toLowerCase(Locale.ROOT), life));
    }
}
