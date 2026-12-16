package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.NullIds;
import io.github.noncontextual.playerecho.army.PerfNoTrack;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** perf_1106 P1：开关默认开，只有显式 false 关；关着时不读兵的状态 */
class PerfNoTrackTest {
    @Test
    void switchDefaultsOnAndOnlyExplicitFalseTurnsItOff() {
        assertTrue(PerfNoTrack.enabled(null));
        assertTrue(PerfNoTrack.enabled("true"));
        assertTrue(PerfNoTrack.enabled(""));
        assertFalse(PerfNoTrack.enabled("false"));
        assertFalse(PerfNoTrack.enabled("FALSE"));
    }

    @Test
    void offNeverSkipsAndDoesNotTouchThePlayer() {
        boolean old = PerfNoTrack.on;
        try {
            PerfNoTrack.on = false;
            assertFalse(PerfNoTrack.skip(null));
        } finally {
            PerfNoTrack.on = old;
        }
    }

    @Test
    void waypointReceiverSwitchIsIndependentAndOffNeverSkips() {
        boolean old = PerfNoTrack.on, oldRx = PerfNoTrack.noWaypointRx;
        try {
            PerfNoTrack.on = true;
            PerfNoTrack.noWaypointRx = false;
            assertFalse(PerfNoTrack.skipWaypointReceiver(null));
        } finally {
            PerfNoTrack.on = old;
            PerfNoTrack.noWaypointRx = oldRx;
        }
    }

    @Test
    void waypointSourceSwitchIsIndependentAndNonPlayersAreNeverSkipped() {
        boolean old = PerfNoTrack.on, oldTx = PerfNoTrack.noWaypointTx;
        try {
            PerfNoTrack.on = true;
            PerfNoTrack.noWaypointTx = true;
            assertFalse(PerfNoTrack.skipWaypointSource(null));
            assertFalse(PerfNoTrack.skipWaypointSource("not a player"));
            PerfNoTrack.noWaypointTx = false;
            assertFalse(PerfNoTrack.skipWaypointSource(null));
        } finally {
            PerfNoTrack.on = old;
            PerfNoTrack.noWaypointTx = oldTx;
        }
    }

    @Test
    void soldierIdentityCoversNullWraithAndRegisteredOfflineUnitsButNeverRealPlayers() {
        UUID nul = new UUID(NullIds.PREFIX << 32 | 0x1234L, 42L);
        UUID wraith = new UUID(NullIds.WRAITH_PREFIX << 32 | 0x1234L, 42L);
        UUID person = offline("_slicee_idtest");
        UUID real = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
        assertEquals(4, real.version());
        assertEquals(3, person.version());

        assertTrue(PerfNoTrack.soldierIdentity(true, nul));
        assertTrue(PerfNoTrack.soldierIdentity(true, wraith));
        // 离线 UUID 的人物 / 重锤手：BotProfiles.precache 登记之后才算（出兵命令之前）
        assertFalse(PerfNoTrack.soldierIdentity(true, person));
        NullIds.markOurs(person);
        assertTrue(PerfNoTrack.soldierIdentity(true, person));
        // 别人的假人（地图 bot、VexBot）：v4 / 未登记的离线 UUID
        assertFalse(PerfNoTrack.soldierIdentity(true, real));
        assertFalse(PerfNoTrack.soldierIdentity(true, offline("Steve_idtest")));
        // 真人：UUID 撞上也不算（离线服真人用同一种离线 UUID）
        assertFalse(PerfNoTrack.soldierIdentity(false, real));
        assertFalse(PerfNoTrack.soldierIdentity(false, person));
        assertFalse(PerfNoTrack.soldierIdentity(false, nul));
        assertFalse(PerfNoTrack.soldierIdentity(true, null));
    }

    @Test
    void markOursDoesNotStoreNullOrWraithIds() {
        UUID nul = new UUID(NullIds.PREFIX << 32 | 0x77L, 7L);
        NullIds.markOurs(nul);
        NullIds.markOurs(null);
        assertTrue(NullIds.ours(nul));
        assertFalse(NullIds.ours(null));
    }

    private static UUID offline(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
