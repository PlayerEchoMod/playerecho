package io.github.noncontextual.playerecho.brain.core;

import java.util.Locale;

/** 需要（docs/design/brain_model.md §2、§9 N1）：每兵每刻只有一个当前需要 */
public enum Need {
    AVOID, HEAL, FIGHT, COMMAND, SUPPLY, IDLE;

    private final String key = name().toLowerCase(Locale.ROOT);

    /** needs.json 与习惯键 need.&lt;key&gt;.offset 里的名字 */
    public String key() {
        return key;
    }

    public static Need of(String key) {
        for (Need n : values()) if (n.key.equals(key)) return n;
        throw new IllegalArgumentException("unknown need " + key);
    }
}
