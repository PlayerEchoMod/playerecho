package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.PostureCommands;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** W5-MACE-2：面板按生效的设置判默认；存档照整条记录存，记着的朝向对象不丢 */
class CeremonyDefaultSitesTest {
    @AfterEach
    void clean() { LeaderArmy.clearAll(); OrderFixtures.reset(); }

    @Test
    void rememberedFaceTargetIsHiddenInTheListButSurvivesTheSave() {
        var army = LeaderArmy.nul();
        Ceremony remembered = Ceremony.DEFAULT.withFaceBlock(new Ceremony.Block(1, 2, 3));
        java.util.Arrays.fill(army.ceremonies, remembered);
        assertEquals("各编队都是默认", PostureCommands.ceremonyShow(army));
        var saved = army.file.json();
        java.util.Arrays.fill(army.ceremonies, Ceremony.DEFAULT);
        army.file.read(saved);
        assertEquals(remembered, army.ceremony(0), "switching facing back to BLOCK must still find the block");
        java.util.Arrays.fill(army.ceremonies, remembered.withFacing(Ceremony.Facing.BLOCK));
        assertNotEquals("各编队都是默认", PostureCommands.ceremonyShow(army));
    }
}
