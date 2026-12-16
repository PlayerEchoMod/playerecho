package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class IdleShieldDrawTest {
    @Test void appendPreservesEveryEarlierHabitAndProducesLongTailPersonalities() {
        var profile=ContentRegistry.get().unit("null",null);
        var oldTree=profile.habitTree();oldTree.getAsJsonObject("idle").remove("draw");
        int zeros=0;double max=0;List<Double> values=new ArrayList<>();
        for(int seed=0;seed<500;seed++) {
            var base=GaitDraw.draw(new HabitDraw.Result(profile.withHabits(oldTree),Map.of(),Map.of()),Rng.seeded(seed));
            var with=GaitDraw.draw(new HabitDraw.Result(profile,Map.of(),Map.of()),Rng.seeded(seed));
            var earlier=new TreeMap<>(with.drawn());earlier.remove("idle.shieldLove");earlier.remove("idle.shieldSeed");
            assertEquals(base.drawn(),earlier);assertEquals(base.labels(),with.labels());
            double rate=with.drawn().get("idle.shieldLove");if(rate==0)zeros++;else values.add(rate);max=Math.max(max,rate);
        }
        Collections.sort(values);double median=values.get(values.size()/2);
        assertTrue(zeros>30 && zeros<130,"some soldiers should never fidget with their shield");
        assertTrue(max>=median*8,"the population must contain enthusiastic outliers");
    }
}
