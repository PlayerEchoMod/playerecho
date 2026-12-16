package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.CommanderLetters;
import io.github.noncontextual.playerecho.unit.UnitCap;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.Position;
import net.minecraft.server.level.ServerPlayer;

/**
 * 数量格数字键（design/ui_text_pass.md §30，作者 11-07）：光标停在人数格上按数字键 1–7 —— 原版发 SWAP、button 0–6 ——
 * 把人数直接设成 100–700；左右键 ±1、潜行 ±10 不变。设的值按 NULL 上限、指挥官字母上限收紧，收紧了要告诉领袖。
 */
public final class CountKeys {
    static final int KEYS = 7, PER_KEY = 100;
    static final String HINT = "数字键 1–7 设为 100–700";

    private CountKeys() {}

    public record Value(int value, String note) {}

    static Value adjust(ServerPlayer viewer, LeaderArmy target, Position row, boolean template, int step, int preset) {
        var era = target.era();
        var owner = viewer.getUUID();
        var effective = Positions.effectiveRow(owner, era, row);
        var bot = Players.bot(owner, Positions.ref(effective, era));
        if (bot != null && bot.nick() != null) return new Value(row.count() == 0 ? 1 : 0, "");
        if (preset < 0) return new Value(Math.clamp(row.count() + step, 0, UnitCap.MAX), "");
        int letters = !Positions.letters(owner, effective, era) ? -1 : template ? CommanderLetters.MAX : NullArmy.freeCommanderLetters(viewer.level().getServer());
        return clamp(preset, UnitCap.get(), letters, template ? "指挥官上限（A–Z）" : "指挥官空字母");
    }

    /** SWAP 的 button 是不是数字键 1–7（F 副手键是 40，8、9 不用） */
    public static boolean key(int button) {
        return button >= 0 && button < KEYS;
    }

    public static int wanted(int button) {
        return (button + 1) * PER_KEY;
    }

    /**
     * unitCap = 当前 NULL 上限；letters = 起名规则可用的字母数（其他规则传 −1）；lettersLabel = 说明里怎么称呼它。
     * note 为空 = 没收紧
     */
    public static Value clamp(int wanted, int unitCap, int letters, String lettersLabel) {
        int v = Math.min(wanted, unitCap);
        String why = v < wanted ? "NULL 上限 " + unitCap : "";
        if (letters >= 0 && v > letters) {
            v = letters;
            why = lettersLabel + " " + letters;
        }
        return new Value(v, why.isEmpty() ? "" : "按" + why + "收紧为 " + v + " 名（想设 " + wanted + "）");
    }
}
