package io.github.noncontextual.playerecho.move;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FlightPlanAdmissionTest {
    @AfterEach
    void reset() {
        FlightPlanAdmission.clear();
    }

    @Test
    void abandonedHeadCannotBlockALiveRequestForTheWholeSetupWindow() {
        var a = new FlightPlanAdmission();
        var b = new FlightPlanAdmission();
        var abandoned = new FlightPlanAdmission();
        var cart = new FlightPlanAdmission();
        assertTrue(a.grant(null, 10));
        assertTrue(b.grant(null, 10));
        assertFalse(abandoned.grant(null, 10));
        assertFalse(cart.grant(null, 10));
        assertFalse(cart.grant(null, 11));
        assertFalse(a.grant(null, 11));
        assertFalse(a.grant(null, 12));
        assertTrue(cart.grant(null, 12));
        assertTrue(a.grant(null, 12));
        assertFalse(b.grant(null, 12));
    }
}
