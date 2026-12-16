package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.brain.core.Rng;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** 指挥官名 ____X____，X ∈ A–Z，最多 26 名；字母用完就拒绝召唤，不退到数字名（作者 11-06 晚，TODO 23） */
public final class CommanderLetters {
    public static final int MAX = 26;
    public static final String FULL = "指挥官已满 " + MAX + " 名（A–Z），不能再召唤";

    private CommanderLetters() {}

    static String name(char letter) {
        return "____" + letter + "____";
    }

    /** taken：这个名字是否已被占（调用方按不分大小写判）；返回随机一个空字母的名字，26 个都占了返回 null */
    public static String pick(Predicate<String> taken, Rng rng) {
        List<String> free = free(taken);
        return free.isEmpty() ? null : free.get(rng.nextInt(free.size()));
    }

    /** 空字母的名字（按 A–Z 顺序）；不抽随机数，只问满不满时用它，不扰动全局随机序列 */
    public static List<String> free(Predicate<String> taken) {
        List<String> free = new ArrayList<>(MAX);
        for (char c = 'A'; c <= 'Z'; c++) if (!taken.test(name(c))) free.add(name(c));
        return free;
    }
}
