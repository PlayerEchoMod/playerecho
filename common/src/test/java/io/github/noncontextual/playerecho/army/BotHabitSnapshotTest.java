package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.Difficulty;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 每名内置 Bot × 3 个固定种子出生后的整棵习惯树、抽值与打法 prefs，逐行与 arch/bot_habit_snapshot.tsv 比（工程守则第 8 条：
 * 改阵营文件或打法表牵连到哪些 Bot，这里逐名亮红）。故意改数据时重写基线（失败信息给出写到 build/arch/ 的今天全量）
 */
class BotHabitSnapshotTest {
    static final int SEEDS = 3;

    static List<String> rows() throws Exception {
        return rows(false);
    }

    /** raw = 不取摘要，整段原文（改键时把旧基线按 key_map 翻译后逐行比对用，写到 build/arch/，不入库） */
    static List<String> rows(boolean raw) throws Exception {
        List<String> out = new ArrayList<>();
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        for (String ref : new TreeSet<>(PresetCatalog.bots().keySet()))
            for (int i = 0; i < SEEDS; i++) {
                GlobalRng.set(Rng.of(new Random(0x5EEDL + i)));
                var p = Players.player(null, ref).select(ref, "Snap" + i, null, null, null, null, 0);
                UnitSpec spec = Players.resolve(p, Players.Entries.NONE, n -> false, s -> false, Difficulty.Preset.VETERAN);
                var r = Players.resolveHabits(spec, new UUID(0x5EEDL, i), 0, null);
                String text = sorted(r.profile().habitTree()) + "|" + new TreeMap<>(r.drawn()) + "|" + new TreeMap<>(r.labels()) + "|" + new TreeMap<>(spec.prefs()) + "|" + spec.actions();
                out.add(ref + "/" + i + "\t" + (raw ? text : HexFormat.of().formatHex(md.digest(text.getBytes(StandardCharsets.UTF_8))).substring(0, 24)));
            }
        return out;
    }

    /** 键按字典序重排：Map.copyOf / Set.of 的遍历顺序每个 JVM 不同，只比内容 */
    static com.google.gson.JsonElement sorted(com.google.gson.JsonElement e) {
        if (e instanceof com.google.gson.JsonObject o) {
            var out = new com.google.gson.JsonObject();
            new TreeMap<>(o.asMap()).forEach((k, v) -> out.add(k, sorted(v)));
            return out;
        }
        if (e instanceof com.google.gson.JsonArray a) {
            var out = new com.google.gson.JsonArray();
            a.forEach(v -> out.add(sorted(v)));
            return out;
        }
        return e;
    }

    @Test
    void bornHabitsMatchSnapshot() throws Exception {
        List<String> now = rows();
        Path out = Path.of("build/arch/bot_habit_snapshot.tsv");
        Files.createDirectories(out.getParent());
        Files.write(out, now, StandardCharsets.UTF_8);
        Files.write(out.resolveSibling("bot_habit_raw.tsv"), rows(true), StandardCharsets.UTF_8);
        List<String> base;
        try (var in = BotHabitSnapshotTest.class.getResourceAsStream("/arch/bot_habit_snapshot.tsv")) {
            base = in == null ? List.of() : new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
        assertEquals(String.join("\n", base), String.join("\n", now),
                "built-in Bot habits changed; if intended, copy " + out.toAbsolutePath() + " to common/src/test/resources/arch/bot_habit_snapshot.tsv");
    }
}
