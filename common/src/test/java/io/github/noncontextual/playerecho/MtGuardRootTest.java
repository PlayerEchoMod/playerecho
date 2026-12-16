package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.move.PillarClaims;
import io.github.noncontextual.playerecho.brain.control.route.Reservations;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.world.TeamCache;

import io.github.noncontextual.playerecho.brain.mt.MtTestThreads;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 守卫（perf_mt.md §3.5）：队伍记忆与柱认领表的写入在 BrainWorker 上抛异常，主线程照常 */
class MtGuardRootTest {
    private static void guarded(String name, Runnable r) {
        Throwable t = MtTestThreads.onWorker(r);
        assertInstanceOf(IllegalStateException.class, t, name);
        assertTrue(t.getMessage().contains(name), t.getMessage());
    }

    @Test
    void teamMemoAndPillarClaimWritesRefuseWorkers() {
        UUID me = new UUID(1, 2);
        guarded("TeamCache.team", () -> TeamCache.team(null));
        guarded("Reservations.reserve", () -> Reservations.get().reserve(null, me, 0, 1));
        guarded("Reservations.holder", () -> Reservations.get().holder(null, 0));
        guarded("BotInput.of", () -> BotInput.of(me));
        guarded("PillarClaims.claim", () -> PillarClaims.claim("w", me, 1L, 0));
        guarded("PillarClaims.release", () -> PillarClaims.release(me));
        guarded("PillarClaims.clear", PillarClaims::clear);
        PillarClaims.claim("w", me, 1L, 0);
        assertTrue(PillarClaims.takenByOther("w", new UUID(3, 4), 1L, 1), "main thread claims as before");
        PillarClaims.clear();
    }
}
