package io.github.noncontextual.playerecho;

/** Test-only, one-shot rejection of a chosen synchronous write in a deployment transaction. */
public final class StealthSaveFault {
    private static int remaining;
    private StealthSaveFault() {}
    static void arm(int writes) { remaining = writes; }
    public static boolean reject() { return remaining > 0 && --remaining == 0; }
}
