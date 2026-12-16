package io.github.noncontextual.playerecho.brain.data;

import com.google.gson.JsonElement;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.core.Rng;

import java.util.List;
import java.util.function.Predicate;

/** 固定值或从一组里按权重抽（design/player_layer_1213.md §2b：固定 = 只有一项的 categorical）；JSON 写一个字符串或 DistJson categorical */
public record Choice(List<String> labels, Dist index) {
    public Choice {
        if (labels.isEmpty()) throw new IllegalArgumentException("choice: empty");
        labels = List.copyOf(labels);
    }

    public static Choice of(String v) {
        return v == null ? null : new Choice(List.of(v), new Dist.Fixed(0));
    }

    public static Choice parse(JsonElement e) {
        if (e.isJsonPrimitive()) return of(e.getAsString());
        if (!DistJson.isCategorical(e)) throw new IllegalArgumentException("choice: a string or a categorical");
        return new Choice(DistJson.labels(e.getAsJsonObject()), DistJson.parse(e));
    }

    public boolean fixed() {
        return labels.size() == 1;
    }

    public String draw(Rng rng) {
        return labels.get((int) index.sample(rng));
    }

    /** 尽量避开 avoid（同场不重复）：重抽至多 labels 个数次，都撞上取最后一次 */
    public String draw(Rng rng, Predicate<String> avoid) {
        String v = draw(rng);
        for (int i = 1; i < labels.size() && avoid.test(v); i++) v = draw(rng);
        return v;
    }
}
