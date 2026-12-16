package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.kits.PlayerNames;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * GameTest 传给 army / spawn / spawnMapBot / fake 的假人名字面量不超过玩家名上限：超长的名字上线时被 PlayerNames.available 截到 16 位，
 * 按原名 getPlayerByName 永远找不到（REL1207「合入后核实」：ac_layer_stand_boxed 的 leader did not join）
 */
class GameTestNamesTest {
    static final Path SRC = Path.of("fabric/src/gametest/java");
    static final Pattern NAME = Pattern.compile("\\b(army|spawn|spawnMapBot|fake)\\s*\\(\\s*ctx\\s*,\\s*(?:-?\\d+L?\\s*,\\s*)?\"([^\"\\n]+)\"");

    @Test void fakePlayerNameLiteralsFitThePlayerNameLimit() throws IOException {
        List<String> bad = new ArrayList<>();
        int seen = 0;
        try (Stream<Path> fs = Files.walk(SRC)) {
            for (Path f : (Iterable<Path>) fs.filter(x -> x.toString().endsWith(".java"))::iterator) {
                String t = Files.readString(f, StandardCharsets.UTF_8);
                for (Matcher m = NAME.matcher(t); m.find(); seen++)
                    if (m.group(2).length() > PlayerNames.MAX_LENGTH)
                        bad.add(f.getFileName() + ":" + (t.substring(0, m.start()).split("\n", -1).length) + " " + m.group(1) + " \"" + m.group(2) + "\"");
            }
        }
        assertTrue(seen > 50, "scanner found only " + seen + " name literals; pattern out of date?");
        assertTrue(bad.isEmpty(), "fake player names longer than " + PlayerNames.MAX_LENGTH + ": " + bad);
    }
}
