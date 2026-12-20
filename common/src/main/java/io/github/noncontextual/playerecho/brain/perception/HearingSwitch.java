package io.github.noncontextual.playerecho.brain.perception;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;

/**
 * 听觉总开关（docs/design/hearing_off.md §8；作者 12-16「听觉默认打开，确保性能没问题」）。先后：测试覆盖 {@link #override} → JVM -Dplayerecho.hearing=true|false →
 * defaults.json 顶层 hearing.enabled（现为 true；缺这一段按 false）。关着时兵不听（BotUnit 走 Ear.off，不复制、不遍历声音、不抽数），
 * SoundTape 也不记（BrainSystem 每 tick 把 SoundTape.listening 置成 有兵 ∧ 开着）。小队喊话、首领命令不走这里（CallOut / 命令通道）
 */
public final class HearingSwitch {
    /** -Dplayerecho.hearing；不设或不是 true / false 为 null（按配置） */
    static final Boolean JVM = parse(SwitchRegistry.property("playerecho.hearing"));
    /** 测试覆盖：GameTest 在用例里设、GlobalSwitches 按批还原；单元测试自己 try / finally 还原。null = 不覆盖 */
    public static volatile Boolean override;

    private static volatile ContentRegistry loadedFrom;
    private static boolean config;

    private HearingSwitch() {}

    static Boolean parse(String v) {
        if ("true".equalsIgnoreCase(v)) return Boolean.TRUE;
        if ("false".equalsIgnoreCase(v)) return Boolean.FALSE;
        return null;
    }

    public static void clearRuntime() {
        override = null;
        loadedFrom = null;
    }

    public static boolean on() {
        Boolean o = override;
        if (o != null) return o;
        if (JVM != null) return JVM;
        ContentRegistry r = ContentRegistry.get();
        if (r != loadedFrom) {
            config = enabled(r);
            loadedFrom = r;
        }
        return config;
    }

    /** defaults.json 顶层 hearing.enabled；没有这一段或不是布尔为 false */
    static boolean enabled(ContentRegistry r) {
        var b = r.defaultsBlock("hearing");
        return b != null && b.has("enabled") && b.get("enabled").isJsonPrimitive() && b.getAsJsonPrimitive("enabled").isBoolean()
                && b.get("enabled").getAsBoolean();
    }
}
