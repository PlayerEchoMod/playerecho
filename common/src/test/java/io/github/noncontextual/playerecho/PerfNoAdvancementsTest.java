package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.NullIds;
import io.github.noncontextual.playerecho.army.PerfNoAdvancements;
import io.github.noncontextual.playerecho.army.PerfNoTrack;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** perf_1106 P3c：兵的身份判据（PerfNoTrack.ourSoldier，与 P3b 共用；v3-p3b 的 PerfNoTrackTest 有同一组断言，合并时留一份）与 perfNoAdvancements 开关 */
class PerfNoAdvancementsTest {
    @Test
    void soldierIdentityCoversNullWraithAndRegisteredOfflineUnitsButNeverRealPlayers() {
        UUID nul = new UUID(NullIds.PREFIX << 32 | 0x1234L, 42L);
        UUID wraith = new UUID(NullIds.WRAITH_PREFIX << 32 | 0x1234L, 42L);
        UUID person = offline("_slicee_advtest");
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
        assertFalse(PerfNoTrack.soldierIdentity(true, offline("Steve_advtest")));
        // 真人：UUID 撞上也不算（离线服真人用同一种离线 UUID）
        assertFalse(PerfNoTrack.soldierIdentity(false, real));
        assertFalse(PerfNoTrack.soldierIdentity(false, person));
        assertFalse(PerfNoTrack.soldierIdentity(false, nul));
        assertFalse(PerfNoTrack.soldierIdentity(true, null));
    }

    @Test
    void switchDefaultsOnAndOffNeverSkips() {
        assertNull(System.getProperty("playerecho.perfNoAdvancements"));
        assertTrue(PerfNoAdvancements.on);
        boolean old = PerfNoAdvancements.on;
        try {
            assertFalse(PerfNoAdvancements.skip(null));
            PerfNoAdvancements.on = false;
            assertFalse(PerfNoAdvancements.skip(null));
        } finally {
            PerfNoAdvancements.on = old;
        }
    }

    private static UUID offline(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }
}
