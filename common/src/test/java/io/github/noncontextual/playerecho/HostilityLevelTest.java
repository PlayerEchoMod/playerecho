package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.Hostility;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HostilityLevelTest {
    @Test void bothDirectionsOnlyCycleNeutralAndEnemy() {
        for(boolean back:new boolean[]{false,true}) {
            assertEquals(Hostility.Level.ENEMY,Hostility.Level.NEUTRAL.next(back));
            assertEquals(Hostility.Level.NEUTRAL,Hostility.Level.ENEMY.next(back));
        }
    }
}
