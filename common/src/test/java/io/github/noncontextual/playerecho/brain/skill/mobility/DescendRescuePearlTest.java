package io.github.noncontextual.playerecho.brain.skill.mobility;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 作者 11-20：掉进虚空的救命珍珠不看 pearl.minHpAfter，扔完剩血 > 0 就扔 */
class DescendRescuePearlTest {
    static Snapshot hp(float hp) {
        Snapshot s = new Snapshot();
        s.self.hp = hp;
        return s;
    }

    @Test
    void sevenHpSoldierPearlsBackFromTheVoid() {
        Snapshot s = hp(7);
        assertTrue(s.self.hp - Descend.pearlDamage(s.descend) < 6, "before: the 6-HP floor refused this rescue");
        assertTrue(Descend.rescuePearlHp(s, s.descend));
    }

    @Test
    void onlyACertainDeathFromThePearlRefuses() {
        assertTrue(Descend.rescuePearlHp(hp(5.5f), hp(5.5f).descend));
        assertFalse(Descend.rescuePearlHp(hp(5), hp(5).descend), "5 damage at 5 HP kills");
    }
}
