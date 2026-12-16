package io.github.noncontextual.playerecho;

/** One-shot rejection of the exact actor's real teleport; never packaged in the mod. */
public final class EntryTransportFault {
    public static java.util.UUID rejectPlayer;
    public static boolean reject(java.util.UUID player) {
        if (!player.equals(rejectPlayer)) return false;
        rejectPlayer = null;
        return true;
    }
}
