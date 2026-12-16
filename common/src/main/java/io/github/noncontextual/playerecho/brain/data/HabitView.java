package io.github.noncontextual.playerecho.brain.data;

import io.github.noncontextual.playerecho.brain.core.HabitNumbers;
import io.github.noncontextual.playerecho.brain.core.Dist;

/** 习惯参数，已按 kit / 武器 / 情境桶解析（docs/SKILLS.md §8.1–8.2）；路径如 "spacing.hitDistance" */
public interface HabitView extends HabitNumbers {
    String str(String path, String fallback);

    /** 数据文件里必有的数值习惯（代码不留同值兜底，param_layers §10.2）；缺了抛 IllegalStateException */
    default double need(String path) {
        double v = num(path, Double.NaN);
        if (Double.isNaN(v)) throw new IllegalStateException("missing habit " + path);
        return v;
    }

    /** 写成分布的习惯叶子（§10.2 写法；数字当 Fixed）；没有该字段返回 null */
    default Dist dist(String path) {
        return null;
    }
}
