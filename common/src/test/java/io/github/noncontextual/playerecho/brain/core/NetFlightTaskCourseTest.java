package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 末地打龙的守候（NetFlightSafety.standoff）：只在龙看得见时用；普通兜底的落地走 NetPilot（NetPilotTest） */
class NetFlightTaskCourseTest {
    @Test void confirmedNearbyDragonKeepsStandoffWhileWaitingForTheRealReceiver() {
        var c=NetFlightSafety.standoff(new Vec3(72,94,40),new Vec3(100,88,40),94,1,32);
        assertEquals(0,c.yaw(),.000001);assertEquals(8,c.pitch());assertFalse(c.rocket());
    }
}
