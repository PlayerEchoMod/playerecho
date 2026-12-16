package io.github.noncontextual.playerecho.deploy;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** gate_network_1210 §12.1 #1、#2：批次的网络开关落盘，首领个人目的地读写 */
class GateNetworkSaveTest {
    private static JsonObject json(String s) { return JsonParser.parseString(s).getAsJsonObject(); }

    @Test
    void networkFlagRoundTripsAndDefaultsOn() {
        assertTrue(GateSave.network(json("{\"network\":true}")));
        assertFalse(GateSave.network(json("{\"network\":false}")), "关了网络 = 普通地狱门，跨重启保留");
        assertTrue(GateSave.network(json("{}")), "缺字段按缺省开");
    }

    @Test
    void personalDestinationRoundTrips() {
        for (GateRoute r : new GateRoute[]{GateRoute.RANDOM, GateRoute.group(Set.of(3, 1)), GateRoute.track("Saparata")})
            assertEquals(r, GateRoute.read(json(r.json().toString())), r.label());
    }

    @Test
    void shortLabelForMainPage() {
        assertEquals("随机", GateRoute.RANDOM.shortLabel());
        assertEquals("第 1、3 批", GateRoute.group(Set.of(3, 1)).shortLabel());
        assertEquals("跟踪 Saparata", GateRoute.track("Saparata").shortLabel());
    }

    @Test
    void unreadableDestinationFallsBackToRandom() {
        assertEquals(GateRoute.RANDOM, GateRoute.read(json("{\"mode\":\"TRACK\"}")));
        assertEquals(GateRoute.RANDOM, GateRoute.read(json("{\"mode\":\"GROUP\",\"batches\":[]}")));
        assertEquals(GateRoute.RANDOM, GateRoute.read(null));
    }
}
