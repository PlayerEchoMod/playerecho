package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.brain.core.Snapshot;

/** Restricts source observations to the actual selected actor; never updates perception. */
public final class AirEscapeSourceProbe {
    public static BotUnit unit;
    public static boolean watching(Snapshot snapshot){return unit!=null&&BrainProbe.of(unit).legacy("shadow.mace.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class)==snapshot;}
    public static String nativeState(){
        var u=unit;if(u==null)return "none";
        return "life="+u.incarnation+" uuid="+u.id;
    }
}
