package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class RoadDrawTest {
    @Test void separateRoadStreamPreservesEveryEarlierValueAndSupportsDifferentInclinations() {
        var profile=ContentRegistry.get().unit("null",null);int link=0,widen=0,extra=0;
        for(int seed=0;seed<200;seed++) {
            var earlier=GaitDraw.draw(HabitDraw.draw(profile,Rng.seeded(seed)),Rng.seeded(seed+5));
            var after=RoadDraw.draw(earlier,seed);var old=new TreeMap<>(after.drawn());
            for(String key:List.of("link","widen","extra")) {
                double v=after.profile().num("bridge."+key,-1);assertTrue(v>=0&&v<=1);
                old.remove("bridge."+key);
            }
            assertEquals(earlier.drawn(),old);assertEquals(earlier.labels(),after.labels());
            if(after.profile().num("bridge.link",0)>0)link++;if(after.profile().num("bridge.widen",0)>0)widen++;if(after.profile().num("bridge.extra",0)>0)extra++;
        }
        assertTrue(link>50&&link<195&&widen>50&&widen<190&&extra>10&&extra<100);
    }
}
