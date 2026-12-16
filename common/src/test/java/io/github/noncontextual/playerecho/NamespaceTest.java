package io.github.noncontextual.playerecho;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AC-NAME-10：不进存档的玩家可见名字改到 playerecho 命名空间；源码里同样检查（Identifier 写在 mixin / StrikeJob 里，单测不加载它们） */
class NamespaceTest {
    @Test
    void acName10ResourcesUnderNewNamespace() throws Exception {
        ClassLoader cl = NamespaceTest.class.getClassLoader();
        assertNotNull(cl.getResource("assets/playerecho/textures/entity/null.png"));
        assertNotNull(cl.getResource("data/playerecho/tags/block/safe_floor.json"));
        assertNotNull(cl.getResource("assets/playerecho/lang/zh_cn.json"));
        assertNull(cl.getResource("assets/fakesoldiers/textures/entity/null.png"));
        assertNull(cl.getResource("data/fakesoldiers/tags/block/safe_floor.json"));
        String skin = Files.readString(Path.of("common/src/main/java/io/github/noncontextual/playerecho/mixin/client/DefaultSkinHelperMixin.java"));
        assertTrue(skin.contains("Identifier.fromNamespaceAndPath(\"playerecho\", \"entity/\" + l)"));
        String job = Files.readString(Path.of("common/src/main/java/io/github/noncontextual/playerecho/deploy/StrikeJob.java"));
        assertTrue(job.contains("Identifier.fromNamespaceAndPath(\"playerecho\", \"safe_floor\")"));
        assertFalse(job.contains("Identifier.fromNamespaceAndPath(\"fakesoldiers\""));
        String mod = Files.readString(Path.of("fabric/src/main/resources/fabric.mod.json"));
        assertTrue(mod.contains("\"id\": \"playerecho\"") && mod.contains("\"name\": \"PlayerEcho\""));
    }
}
