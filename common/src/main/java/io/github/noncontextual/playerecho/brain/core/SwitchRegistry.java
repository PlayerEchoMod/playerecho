package io.github.noncontextual.playerecho.brain.core;

/**
 * JVM property access. Keys and their consumers are recorded in arch/switches.tsv.
 * Older experiment instructions still name options that no longer affect a run:
 * navWalkRejoin, navWaterSurface, navRetarget and navWaitQueue use the standard navigation rules.
 * Landing prediction includes walls (voidWalls, maceLanding), with combat recovery (maceFightLanding)
 * and short-hop landings (landZone). Interception (elytraSpearIntercept) and client interpolation
 * caching (perfClientPosMemo) are always active. SwordEdge options (swordEdge) now follow skill tiers.
 */
public final class SwitchRegistry {
    private SwitchRegistry() {}

    public static String property(String key) {
        return System.getProperty(key);
    }

    public static String property(String key, String fallback) {
        return System.getProperty(key, fallback);
    }
}
