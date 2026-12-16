package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.move.PillarClaims;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PillarClaimsTest {
    private static final String WORLD = "minecraft:overworld", OTHER = "twilightforest:twilight_forest";
    private static final UUID A = new UUID(1, 1), B = new UUID(2, 2), C = new UUID(3, 3);
    private static final long COL = PillarClaims.column(-12, 34), NEXT = PillarClaims.column(90, -123);

    @BeforeEach void reset() { PillarClaims.clear(); }
    @AfterEach void clear() { PillarClaims.clear(); }

    @Test void theSameColumnInTwoWorldsCanHaveIndependentOwners() {
        PillarClaims.claim(WORLD, A, COL, 100);
        assertFalse(PillarClaims.takenByOther(OTHER, B, COL, 100));
        PillarClaims.claim(OTHER, B, COL, 100);
        assertTrue(PillarClaims.takenByOther(WORLD, B, COL, 100));
        assertFalse(PillarClaims.takenByOther(WORLD, A, COL, 100));
        assertTrue(PillarClaims.takenByOther(OTHER, A, COL, 100));
        assertFalse(PillarClaims.takenByOther(OTHER, B, COL, 100));
    }

    @Test void anotherBuilderInTheSameWorldMustRespectTheClaim() {
        PillarClaims.claim(WORLD, A, COL, 100);
        assertTrue(PillarClaims.takenByOther(WORLD, B, COL, 100));
        assertTrue(PillarClaims.takenByOther(WORLD, C, COL, 100));
        assertFalse(PillarClaims.takenByOther(WORLD, A, COL, 100));
        assertFalse(PillarClaims.takenByOther(WORLD, B, NEXT, 100));
    }

    @Test void renewingAColumnExtendsTheLeaseAndExpiresOnlyAfterTwentyTicks() {
        PillarClaims.claim(WORLD, A, COL, 100);
        assertTrue(PillarClaims.takenByOther(WORLD, B, COL, 120));
        PillarClaims.claim(WORLD, A, COL, 120);
        assertTrue(PillarClaims.takenByOther(WORLD, B, COL, 140));
        assertFalse(PillarClaims.takenByOther(WORLD, B, COL, 141));
    }

    @Test void anOwnerMovingToAnotherWorldReleasesTheOldColumnEvenAtTheSameCoordinates() {
        PillarClaims.claim(WORLD, A, COL, 100);
        PillarClaims.claim(OTHER, A, COL, 101);
        assertFalse(PillarClaims.takenByOther(WORLD, B, COL, 101));
        assertTrue(PillarClaims.takenByOther(OTHER, B, COL, 101));
        PillarClaims.claim(OTHER, A, NEXT, 102);
        assertFalse(PillarClaims.takenByOther(OTHER, B, COL, 102));
        assertTrue(PillarClaims.takenByOther(OTHER, B, NEXT, 102));
    }

    @Test void releaseRemovesOnlyThatOwnersClaimInWhicheverWorldItOccupies() {
        PillarClaims.claim(WORLD, A, COL, 100);
        PillarClaims.claim(OTHER, B, COL, 100);
        PillarClaims.release(A);
        assertFalse(PillarClaims.takenByOther(WORLD, C, COL, 100));
        assertTrue(PillarClaims.takenByOther(OTHER, C, COL, 100));
        PillarClaims.release(B);
        assertFalse(PillarClaims.takenByOther(OTHER, C, COL, 100));
        PillarClaims.claim(OTHER, A, NEXT, 101);
        PillarClaims.release(A);
        assertFalse(PillarClaims.takenByOther(OTHER, C, NEXT, 101));
    }

    @Test void expiringOneWorldDoesNotRemoveTheOtherWorldsRenewedClaim() {
        PillarClaims.claim(WORLD, A, COL, 100);
        PillarClaims.claim(OTHER, B, COL, 110);
        assertFalse(PillarClaims.takenByOther(WORLD, C, COL, 121));
        assertTrue(PillarClaims.takenByOther(OTHER, C, COL, 121));
        PillarClaims.clear();
        assertFalse(PillarClaims.takenByOther(OTHER, C, COL, 121));
    }
}
