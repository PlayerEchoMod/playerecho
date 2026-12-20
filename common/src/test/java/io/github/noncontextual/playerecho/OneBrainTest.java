package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.Soldier;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AC-BRAIN-1 一类单位一个宿主（一套大脑 S5，design/one_brain.md §5）：宿主要游戏实体，单元里起不来，按源码结构查。
 */
class OneBrainTest {
    private static final Path MAIN = Path.of("common/src/main/java/io/github/noncontextual/playerecho");

    /** 实现 UnitHost 的具体单位宿主只有一个（Soldier）；SoldierHost 本身是抽象基类 */
    @Test
    void oneUnitHost() throws Exception {
        List<String> hosts = new ArrayList<>();
        Pattern decl = Pattern.compile("(?:^|\\n)\\s*((?:public |private |protected |static |final |abstract )*)(?:class|record|enum)\\s+(\\w+)[^{]*?\\b(?:implements|extends)\\s+[^{]*?\\b(UnitHost|SoldierHost)\\b(?!\\.)");
        try (Stream<Path> files = Files.walk(MAIN)) {
            for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java"))::iterator) {
                Matcher m = decl.matcher(Files.readString(f));
                while (m.find()) if (!m.group(1).contains("abstract")) hosts.add(f.getFileName() + ":" + m.group(2));
            }
        }
        assertEquals(List.of("Soldier.java:Soldier"), hosts, "concrete unit hosts");
    }

    /** MaceHost（宿主语义）、MaceSenses、Follow、SoldierHost.Mace、MaceFighter 单位类不存在 */
    @Test
    void oldHostsGone() throws Exception {
        assertFalse(Files.exists(MAIN.resolve("MaceHost.java")), "MaceHost");
        assertFalse(Files.exists(MAIN.resolve("MaceFighter.java")), "MaceFighter");
        assertFalse(Files.exists(MAIN.resolve("MaceSenses.java")), "MaceSenses");
        assertFalse(Files.exists(MAIN.resolve("brain/skill/mobility/Follow.java")), "Follow");
        String ls = Files.readString(MAIN.resolve("unit/SoldierHost.java")) + Files.readString(MAIN.resolve("unit/Soldier.java"));
        assertFalse(Pattern.compile("class\\s+Mace\\b").matcher(ls).find(), "SoldierHost.Mace");
        // 锤战包不是宿主：不建快照、不写键、不带自己的随机流
        String pack = Files.readString(MAIN.resolve("unit/MacePack.java"));
        assertFalse(pack.contains("implements UnitHost") || pack.contains("extends SoldierHost"), "MacePack is not a host");
        for (String s : new String[]{"new SnapshotBuilder", "Rng.seeded", "InputWriter.write", "void snapshot(", "void write("})
            assertFalse(pack.contains(s), "MacePack has host part: " + s);
    }

    /** BotUnit.brain() 不按 rank 选宿主 */
    @Test
    void brainDoesNotBranchOnRank() throws Exception {
        String ns = Files.readString(MAIN.resolve("unit/BotUnit.java"));
        int at = ns.indexOf("Brain brain(");
        assertTrue(at >= 0, "BotUnit.brain");
        String body = ns.substring(at, ns.indexOf("\n    }", at));
        assertFalse(body.contains("rank") || body.contains("?"), "brain() branches: " + body);
        assertEquals(1, body.split("new Soldier\\(", -1).length - 1, "brain() builds the soldier host once");
    }
}
