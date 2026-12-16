package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.data.DistJson;
import java.util.TreeMap;

/** A separate stream keeps all previous movement and combat habits unchanged. */
public final class RoadDraw {
    public static final long SEED=0x70AD5L;
    private RoadDraw() {}
    public static HabitDraw.Result draw(HabitDraw.Result base,long seed) {
        var tree=base.profile().habitTree();
        if(!(tree.get("bridge") instanceof com.google.gson.JsonObject node)||!node.has("draw"))return base;
        var values=new TreeMap<>(base.drawn());
        for(var e:node.getAsJsonObject("draw").entrySet())if(DistJson.isDist(e.getValue())) {
            double value=DistJson.parse(Spread.apply(e.getValue(),Spread.of(base.profile()))).sample(HabitDraw.stream(seed^SEED,"bridge."+e.getKey()));
            node.addProperty(e.getKey(),value);values.put("bridge."+e.getKey(),value);
        }
        return new HabitDraw.Result(base.profile().withHabits(tree),values,base.labels());
    }
}
