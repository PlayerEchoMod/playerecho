package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.army.TroopFixture;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 首领 NULL 图腾爆后谁留下（TODO 4zac，作者 11-07：Wraith 同 _slicee）：看 Bot 的 tokenBound（ontology §6），不再看兵种表 */
class NullTotemSurvivalTest {
    private static boolean bound(String ref) { return PresetCatalog.bots().get(ref).traits().tokenBound(); }

    @Test void onlyWraithAmongGenericTroopsSurvives() {
        for (TroopFixture rank : TroopFixture.values()) assertEquals(!rank.wraith(), bound(rank.bot), rank.key);
        for (String era : new String[]{"soldier", "general", "commander"}) assertTrue(bound("preset:troop:null_" + era + ".jamato"), era);
    }

    @Test void personsFollowTheirBot() {
        assertFalse(bound("preset:person:slicee.null"));
        assertTrue(bound("preset:person:underscore.null"));
    }

    @Test void otherArmiesAreNotBound() {
        assertFalse(bound("preset:troop:law_grunt.lettuce"));
        assertFalse(bound("preset:troop:nether_soldier.clown"));
    }
}
