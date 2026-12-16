package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.function.IntPredicate;

import static org.junit.jupiter.api.Assertions.*;

/** AC-B1-10：连续视图延迟、事件锁存、注意到（docs/SKILLS.md §3.7.2） */
class ViewDelayTest {
    @Test
    void delayStaysInRangeAndFramesNeverGoBack() {
        ViewDelay v = new ViewDelay(2, new Dist.ExGaussian(2.5, 0.7, 1.3, 1, 8, true), 10);
        Rng rng = Rng.seeded(3);
        long last = Long.MIN_VALUE;
        int changes = 0, prevLag = -1;
        for (long t = 100; t < 5000; t++) {
            long f = v.frame(t, rng);
            int lag = v.lag(t);
            assertTrue(f >= last, "帧号单调");
            assertTrue(lag >= 0 && lag <= 10, "延迟 " + lag);
            if (t > 100 && (t - 100) % 10 == 0 && lag != prevLag) changes++;
            prevLag = lag;
            last = f;
        }
        assertTrue(changes > 50, "每 10 tick 重抽，延迟会变");
    }

    @Test
    void firstFrameIsDelayedByBasePlusSimple() {
        ViewDelay v = new ViewDelay(2, new Dist.Fixed(3), 10);
        assertEquals(95, v.frame(100, Rng.seeded(1)));
        assertEquals(5, v.lag(100));
        assertEquals(96, v.frame(101, Rng.seeded(1)));
    }

    @Test
    void latchDeliversAfterReactionOnce() {
        EventLatch l = new EventLatch();
        l.post(7, 100, 4);
        l.post(7, 101, 1);
        IntPredicate any = i -> true;
        for (long t = 100; t < 104; t++) assertEquals(-1, l.poll(t, any), "反应没走完");
        assertEquals(7, l.poll(104, any));
        assertEquals(-1, l.poll(105, any), "同一事件只送一次");
        l.post(8, 200, 0);
        assertEquals(-1, l.poll(200, i -> false), "不再是候选的到期项作废");
        assertFalse(l.pending(8));
    }

    @Test
    void noticeIsAFieldOfViewTest() {
        Vec3 me = new Vec3(0, 0, 0);
        assertTrue(Notice.inView(me, 0f, new Vec3(0, 0, 5), 60), "正前方（yaw 0 = +z）");
        assertTrue(Notice.inView(me, 0f, new Vec3(-4, 0, 5), 60), "左前约 39°（−x 是 yaw 90）");
        assertFalse(Notice.inView(me, 0f, new Vec3(0, 0, -5), 60), "身后");
        assertFalse(Notice.inView(me, 0f, new Vec3(-5, 0, 1), 60), "左侧约 79°");
        assertTrue(Notice.inView(me, 350f, new Vec3(1, 0, 5), 60), "跨 ±180 的角度");
    }
}
