package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.unit.UnitSpec;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One staging attempt. A cap is captured when the seat is refused, including pending reservations. */
public record StageResult(String name, Limit limit, int cap, String detail) {
    public enum Limit { UNITS, FIGHTERS, PERSONAL, LETTERS, CUSTOM }

    static StageResult success(String name) { return new StageResult(name, null, 0, null); }
    static StageResult refused(String reason) { return new StageResult(null, null, 0, reason); }
    static StageResult lettersFull() { return new StageResult(null, Limit.LETTERS, CommanderLetters.MAX, null); }

    static StageResult regular(int occupied, int cap) {
        return occupied < cap ? null : new StageResult(null, Limit.UNITS, cap, null);
    }

    static StageResult personal(String account, int room) {
        var person = account == null ? null : SquadPersons.byId(account);
        int cap = person == null ? NullArmy.MAX_FIGHTERS : person.cap();
        if (room > NullArmy.MAX_FIGHTERS - cap) return null;
        if (account != null && account.startsWith(UnitSpec.AUXILIARY_PREFIX))
            return new StageResult(null, Limit.PERSONAL, cap, null);
        String label = person == null ? "重锤手上限" : person.capLabel();
        Limit limit = switch (label) {
            case "重锤手上限" -> Limit.FIGHTERS;
            case "人物与重锤手上限" -> Limit.PERSONAL;
            default -> Limit.CUSTOM;
        };
        return new StageResult(null, limit, cap, label);
    }

    String message() {
        if (limit == null) return detail;
        Component text = switch (limit) {
            case UNITS -> Component.translatableWithFallback("playerecho.generation.unit_cap", "NULL 上限 %s 已满", cap);
            case FIGHTERS -> Component.translatableWithFallback("playerecho.generation.fighter_cap", "重锤手上限 %s 已满", cap);
            case PERSONAL -> Component.translatableWithFallback("playerecho.generation.personal_cap", "人物与重锤手上限 %s 已满", cap);
            case LETTERS -> Component.translatableWithFallback("playerecho.generation.letters", "指挥官已满 %s 名（A–Z），不能再召唤", cap);
            case CUSTOM -> Component.translatableWithFallback("playerecho.generation.cap", "%s %s 已满", detail, cap);
        };
        return text.getString();
    }

    static final class Row {
        final String label;
        final Map<StageResult, Integer> missing = new LinkedHashMap<>();
        int spawned;

        Row(String label) { this.label = label; }
    }

    /** Equal labels can refer to different positions, even in the same squad. */
    static final class Rows {
        final Map<String, Row> byKey = new LinkedHashMap<>();

        void add(Reinforcement.Step step, String label, StageResult result) {
            var row = byKey.computeIfAbsent(step.key(), key -> new Row(label));
            if (result.name() != null) row.spawned++;
            else row.missing.merge(result, 1, Integer::sum);
        }

        int spawned() { return byKey.values().stream().mapToInt(row -> row.spawned).sum(); }

        List<String> shortages() {
            List<String> notes = new ArrayList<>();
            byKey.forEach((key, row) -> row.missing.forEach((failure, count) ->
                    notes.add(Component.translatableWithFallback("playerecho.generation.shortage", "%s 缺 %s %s（%s）",
                            key, row.label, count, failure.message()).getString())));
            return notes;
        }
    }
}
