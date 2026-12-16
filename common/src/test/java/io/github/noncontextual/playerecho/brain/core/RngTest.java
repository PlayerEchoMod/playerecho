package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class RngTest {
    @Test
    void decisionCursorMatchesSplittableRandomAndDiscardsStaleDraws() {
        var ref = new java.util.SplittableRandom(242L);
        var live = (DecisionRng) DecisionRng.seeded(242L);
        for (int i = 0; i < 1000; i++) {
            var draft = live.fork();
            assertEquals(ref.nextDouble(), draft.nextDouble());
            assertEquals(ref.nextInt((1 << 30) + 1), draft.nextInt((1 << 30) + 1));
            assertEquals(ref.nextLong(), draft.nextLong());
            assertEquals(ref.nextBoolean(), draft.nextBoolean());
            assertEquals(ref.nextFloat(), draft.nextFloat());
            assertEquals(ref.nextGaussian(), draft.nextGaussian());
            assertTrue(live.commit(draft));
            var stale = live.fork();
            stale.nextDouble();
            assertEquals(ref.nextLong(), live.nextLong());
            assertFalse(live.commit(stale));
        }
    }
    @AfterEach
    void resetGlobal() {
        GlobalRng.stopRecording();
        GlobalRng.set(Rng.of(new Random()));
    }

    /** 同种子下 Rng.of(Random) 与直接调用 java.util.Random 逐值相同（各方法消耗的位数不同，混合调用也要对齐） */
    @Test
    void ofRandomMatchesJavaUtilRandom() {
        Random ref = new Random(12345);
        Rng rng = Rng.of(new Random(12345));
        for (int i = 0; i < 1000; i++) {
            assertEquals(ref.nextInt(40), rng.nextInt(40));
            assertEquals(ref.nextDouble(), rng.nextDouble());
            assertEquals(ref.nextBoolean(), rng.nextBoolean());
            assertEquals(ref.nextFloat(), rng.nextFloat());
            assertEquals(ref.nextLong(), rng.nextLong());
            assertEquals(ref.nextGaussian(), rng.nextGaussian());
        }
    }

    @Test
    void recordingKeepsValuesAndCallSites() {
        Rng plain = Rng.seeded(9);
        RecordingRng rec = new RecordingRng(Rng.seeded(9));
        int a = rec.nextInt(10);
        double b = rec.nextDouble();
        boolean c = rec.nextBoolean();
        assertEquals(plain.nextInt(10), a);
        assertEquals(plain.nextDouble(), b);
        assertEquals(plain.nextBoolean(), c);

        List<RecordingRng.Call> calls = rec.calls();
        assertEquals(3, calls.size());
        assertEquals("nextInt(10)", calls.get(0).op());
        assertEquals(a, calls.get(0).value());
        assertEquals(b, calls.get(1).value());
        assertEquals(c, calls.get(2).value());
        String prefix = RngTest.class.getName() + ".recordingKeepsValuesAndCallSites:";
        for (RecordingRng.Call call : calls) assertTrue(call.site().startsWith(prefix), call.site());
        assertNotEquals(calls.get(0).site(), calls.get(1).site());
    }

    @Test
    void globalInstanceFollowsInjectedTarget() {
        GlobalRng.set(Rng.seeded(3));
        Rng ref = Rng.seeded(3);
        Rng shared = GlobalRng.INSTANCE;
        assertEquals(ref.nextInt(100), shared.nextInt(100));

        RecordingRng rec = GlobalRng.startRecording();
        assertSame(rec, GlobalRng.startRecording());
        assertEquals(ref.nextDouble(), shared.nextDouble());
        assertEquals(1, rec.calls().size());
        assertTrue(rec.calls().get(0).site().startsWith(RngTest.class.getName() + "."), rec.calls().get(0).site());

        assertSame(rec, GlobalRng.stopRecording());
        assertNull(GlobalRng.stopRecording());
        assertEquals(ref.nextLong(), shared.nextLong());
        assertEquals(1, rec.calls().size());
    }
}
