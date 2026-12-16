package io.github.noncontextual.playerecho;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GameTest 原点可到 ±1.5e7：Double.toString / String.valueOf(double) 在 |v| ≥ 1e7 时写成 "1.3558E7"，Brigadier 只读到 1.3558，
 * LeaderDispatcher.pt 拒掉剩下的 "E7"（「坐标不合法」；ac_portal_4_gateway「fixture could not issue stationing」、FollowCombatScope「distant hold accepted」）。
 * 拼进 LeaderDispatcher.Action 的坐标一律走 SoldierGameTests.plain（docs/design/red_ledger.md）
 */
class GameTestCoordinateFormatTest {
    private static final Pattern BAD = Pattern.compile("(Double\\.toString|String\\.valueOf)\\(\\s*[\\w.\\[\\]]*?(\\.[xyz]\\b|get[XYZ]\\(\\))");

    @Test
    void dispatcherCoordinatesAreNeverWrittenInExponentForm() throws IOException {
        Path root = Path.of("fabric/src/gametest/java");
        if (!Files.isDirectory(root)) return;
        List<String> hits = new ArrayList<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java"))::iterator) {
                List<String> lines = Files.readAllLines(f);
                for (int i = 0; i < lines.size(); i++)
                    if (BAD.matcher(lines.get(i)).find()) hits.add(root.relativize(f) + ":" + (i + 1) + ": " + lines.get(i).strip());
            }
        }
        assertTrue(hits.isEmpty(), "coordinates formatted with Double.toString / String.valueOf (use SoldierGameTests.plain):\n" + String.join("\n", hits));
    }
}
