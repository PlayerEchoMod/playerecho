package io.github.noncontextual.playerecho.brain.assign;

import java.util.Map;
import java.util.TreeMap;

/** 作者 11-14「小动作更少」「幅度为十分之一」：只解析一次，不抽随机数，不改变其他习惯的随机流。 */
final class IdleFidgetDraw {
    private IdleFidgetDraw() {}

    static HabitDraw.Result apply(HabitDraw.Result base) {
        double scale = base.profile().prefs("idleFidget", Map.of()).getOrDefault("frequency", 1.0);
        if (scale == 1) return base;
        var tree = base.profile().habitTree();
        tree.getAsJsonObject("idle").addProperty("fidgetScale", scale);
        var profile = base.profile().withHabits(tree);
        var drawn = new TreeMap<>(base.drawn());
        // 举盾与站定后自行换站位在其他模块消费，在每兵抽完之后统一缩放。
        for (String key : new String[]{"idle.shieldLove", "home.relocate.stand", "home.relocate.lookAround", "home.relocate.walk", "home.relocate.fidget"}) {
            double value = profile.num(key, 0) * scale;
            profile.set(key, value);
            if (drawn.containsKey(key)) drawn.put(key, value);
        }
        return new HabitDraw.Result(profile, drawn, base.labels());
    }
}
