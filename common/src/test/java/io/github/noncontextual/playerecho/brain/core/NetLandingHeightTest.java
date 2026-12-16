package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NetLandingHeightTest {
    @Test void risingSelfRelativeSearchProjectionCannotRaiseTheIndependentHeardAltitude() {
        Vec3 heard=new Vec3(100,58,40);
        for(int ownY=90;ownY<=150;ownY+=10){
            var hint=NetLandingHint.height(new Vec3(100,ownY-6,40),heard,ownY);
            assertTrue(hint.known());assertEquals(58,hint.point().y());
        }
    }
    @Test void aBearingWithoutHeightKnowledgeDoesNotClaimASafeLandingHeight() {
        var hint=NetLandingHint.height(new Vec3(100,150,40),null,90);
        assertFalse(hint.known());assertEquals(90,hint.point().y());
    }
    @Test void planarProjectionIsPreservedWhileItsHeightComesFromIndependentKnowledge() {
        var hint=NetLandingHint.height(new Vec3(110,150,43),new Vec3(100,58,40),90);
        assertEquals(new Vec3(110,58,43),hint.point());
    }
    @Test void missingOrInvalidProjectionCannotBeUpgradedByAnUnrelatedHeight() {
        assertNull(NetLandingHint.height(null,new Vec3(100,58,40),90));
        assertNull(NetLandingHint.height(new Vec3(Double.NaN,90,0),new Vec3(100,58,40),90));
    }
}
