package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;

/** Synchronous test-only observation, filtered to the exact grid under test. */
public final class DirectLineSliceProbe {
    private static McBlockGrid active;
    private static int heights,collisions;
    public record Counts(int heights,int collisions) {}
    private DirectLineSliceProbe() {}
    public static void begin(McBlockGrid grid) {
        if(active!=null)throw new IllegalStateException("direct-line observer reentry");
        active=grid;heights=collisions=0;
    }
    public static void height(Object grid) {if(grid==active)heights++;}
    public static void collision(Object grid) {if(grid==active)collisions++;}
    public static Counts end() {var result=new Counts(heights,collisions);active=null;return result;}
}
