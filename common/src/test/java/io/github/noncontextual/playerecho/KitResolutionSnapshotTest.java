package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.KitRandom;
import io.github.noncontextual.playerecho.kits.KitFiles;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIssue;
import io.github.noncontextual.playerecho.kits.PresetDefs;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 每名内置 Bot 领到哪几套 kit 与权重，每套 kit 的版本与内容指纹，逐行与 arch/kit_resolution_snapshot.tsv 比。
 * 指纹变了而版本没加 1，存档里没改过的旧覆盖不会换新；故意改数据时重写基线
 */
class KitResolutionSnapshotTest {
    static List<String> rows() throws Exception {
        List<String> out = new ArrayList<>();
        var kits = new TreeSet<String>();
        for (String ref : new TreeSet<>(PresetCatalog.bots().keySet())) {
            var bot = PresetCatalog.bots().get(ref);
            var labels = Players.player(null, ref).kit().labels();
            var weights = PresetDefs.candidates("kit", bot.kit()).stream().filter(c -> c.weight() > 0).toList();
            List<String> choice = new ArrayList<>();
            for (int i = 0; i < labels.size(); i++) choice.add(labels.get(i) + "@" + weights.get(i).weight());
            out.add("bot/" + ref + "\tkit\t" + String.join(",", choice) + " preview=" + bot.previewKit());
            kits.addAll(labels);
        }
        for (String id : Kits.allBuiltinIds()) {
            var leaderOf = FactionDefs.leaderKitOwner(id);
            out.add("kit/" + id + "\tversion=" + Kits.builtinVersion(id) + " sha=" + sha(KitFiles.text(id)) + " random=" + KitRandom.binding(new JsonObject(), id)
                    + " tokenOnly=" + KitIssue.isTokenOnlyKit(id) + " leaderOf=" + (leaderOf == null ? "-" : leaderOf.faction() + "/" + leaderOf.id())
                    + (kits.contains(id) ? "" : " unused"));
        }
        out.sort(null);
        return out;
    }

    static String sha(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))).substring(0, 16);
    }

    @Test
    void kitResolutionMatchesSnapshot() throws Exception {
        List<String> now = rows();
        Path out = Path.of("build/arch/kit_resolution_snapshot.tsv");
        Files.createDirectories(out.getParent());
        Files.write(out, now, StandardCharsets.UTF_8);
        List<String> base;
        try (var in = KitResolutionSnapshotTest.class.getResourceAsStream("/arch/kit_resolution_snapshot.tsv")) {
            base = in == null ? List.of() : new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
        assertEquals(String.join("\n", base), String.join("\n", now),
                "kit changed; if intended, bump version in kits/index.json and copy " + out.toAbsolutePath() + " to common/src/test/resources/arch/kit_resolution_snapshot.tsv");
    }
}
