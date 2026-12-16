package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 听觉关掉（docs/design/hearing_off.md §6）：Ear 开着时与搬出前的 BotUnit.listenSounds 逐 tick 相同（送达、估计位置、两条随机流的抽数）；
 * 关着时不取录像带、不走声音、不抽数，听到过的全清，「本 tick 听到 / 听到过」都为假
 */
class EarTest {
    private static final Hearing.Params P = new Hearing.Params(0.02, 0.1, 6, 0.8, 0.3, 0.25);
    private static final int SELF = 1, KEEP = 60;

    /** 搬出前的 BotUnit.listenSounds（字段换成局部状态，世界查询换成 enemy 谓词），原样作对照 */
    private static final class Reference {
        long soundsPolled = Long.MIN_VALUE;
        final List<Hearing.Heard> hearQueue = new ArrayList<>();
        final Map<Integer, Hearing.Heard> heard = new HashMap<>();
        final Set<Integer> heardNow = new HashSet<>();

        /** 本次送达条数（原来每条送达记一次 HumanStats SOUND） */
        int delivered;

        void listenSounds(List<Hearing.Sound> tape, int now, Vec3 ear, float yaw, Rng judge, Rng memoryRng) {
            heardNow.clear();
            delivered = 0;
            if (soundsPolled != Long.MIN_VALUE) {
                List<Hearing.Sound> soundsBuf = since(tape, soundsPolled);
                for (Hearing.Sound snd : soundsBuf) {
                    if (snd.emitter() == SELF) continue;
                    if (!Hearing.audible(snd, ear, P)) continue;
                    if (!enemy(snd.emitter())) continue;
                    Hearing.Heard h = Hearing.perceive(snd, ear, yaw, judgeTicks(judge), P, memoryRng);
                    if (h != null) hearQueue.add(h);
                }
            }
            soundsPolled = now;
            for (java.util.Iterator<Hearing.Heard> it = hearQueue.iterator(); it.hasNext(); ) {
                Hearing.Heard h = it.next();
                if (h.due() > now) continue;
                it.remove();
                heard.put(h.emitter(), h);
                heardNow.add(h.emitter());
                delivered++;
            }
            heard.values().removeIf(h -> now - h.due() > KEEP);
        }

        void idle(int now) {
            heardNow.clear();
            soundsPolled = now;
        }
    }

    private static boolean enemy(int id) {
        return id % 2 == 0;
    }

    private static int judgeTicks(Rng r) {
        return (int) Math.max(0, Math.round(2 + r.nextGaussian() * 2));
    }

    private static List<Hearing.Sound> since(List<Hearing.Sound> tape, long after) {
        List<Hearing.Sound> out = new ArrayList<>();
        for (Hearing.Sound s : tape) if (s.tick() > after) out.add(s);
        return out;
    }

    /** 计数的随机流：抽数可比 */
    private static final class Counting implements Rng {
        final Rng in;
        long n;

        Counting(long seed) {
            in = Rng.of(new SplittableRandom(seed));
        }

        public double nextDouble() { n++; return in.nextDouble(); }
        public float nextFloat() { n++; return in.nextFloat(); }
        public int nextInt(int bound) { n++; return in.nextInt(bound); }
        public long nextLong() { n++; return in.nextLong(); }
        public boolean nextBoolean() { n++; return in.nextBoolean(); }
        public double nextGaussian() { n++; return in.nextGaussian(); }
    }

    private static List<Hearing.Sound> stream(Random r, int ticks) {
        List<Hearing.Sound> out = new ArrayList<>();
        for (int t = 0; t < ticks; t++) {
            int k = r.nextInt(4);
            for (int i = 0; i < k; i++) {
                int emitter = r.nextInt(6);
                float vol = r.nextDouble() < 0.5 ? 0.15f : 1f;
                out.add(new Hearing.Sound(t, emitter, r.nextGaussian() * 12, 1.6 + r.nextGaussian() * 2, r.nextGaussian() * 12, vol, 16f));
            }
        }
        return out;
    }

    @Test
    void onMatchesTheOldListenLoopTickForTick() {
        for (int seed = 0; seed < 40; seed++) {
            Random r = new Random(seed);
            List<Hearing.Sound> all = stream(r, 300);
            Reference ref = new Reference();
            Ear ear = new Ear();
            Counting judgeA = new Counting(seed * 31L), memA = new Counting(seed * 17L);
            Counting judgeB = new Counting(seed * 31L), memB = new Counting(seed * 17L);
            for (int t = 0; t < 300; t++) {
                final int now = t;
                List<Hearing.Sound> tape = new ArrayList<>();
                for (Hearing.Sound s : all) if (s.tick() <= now && s.tick() >= now - 8) tape.add(s);
                Vec3 at = new Vec3(r.nextGaussian(), 1.6, r.nextGaussian());
                float yaw = (float) (r.nextDouble() * 360 - 180);
                boolean wants = r.nextDouble() < 0.8;
                if (wants) {
                    ref.listenSounds(tape, now, at, yaw, judgeA, memA);
                    int delivered = ear.listen(now, (after, out) -> out.addAll(since(tape, after)), SELF, at, yaw, () -> judgeTicks(judgeB), P, KEEP, memB,
                            EarTest::enemy);
                    assertEquals(ref.delivered, delivered, "seed " + seed + " tick " + t + ": delivered");
                } else {
                    ref.idle(now);
                    ear.idle(now);
                }
                for (int id = 0; id < 6; id++) {
                    assertEquals(ref.heardNow.contains(id), ear.heardNow(id), "seed " + seed + " tick " + t + " id " + id + ": heard now");
                    assertEquals(ref.heard.containsKey(id), ear.has(id), "seed " + seed + " tick " + t + " id " + id + ": heard");
                    assertEquals(ref.heard.containsKey(id) ? ref.heard.get(id).at() : null, ear.at(id), "seed " + seed + " tick " + t + " id " + id + ": at");
                }
                assertEquals(ref.soundsPolled, ear.polled());
                assertEquals(ref.hearQueue.size(), ear.pending());
                assertEquals(judgeA.n, judgeB.n, "seed " + seed + " tick " + t + ": reaction draws");
                assertEquals(memA.n, memB.n, "seed " + seed + " tick " + t + ": memory-stream draws");
            }
            assertTrue(ear.walked() > 0, "seed " + seed + ": the stream was walked");
        }
    }

    @Test
    void offWalksNoSoundDrawsNothingAndHearsNothing() {
        List<Hearing.Sound> all = new ArrayList<>();
        // 敌人（id 2）每 tick 在 3 格外大声走：开着时一定听得到
        for (int t = 0; t < 200; t++) all.add(new Hearing.Sound(t, 2, 3, 1.6, 0, 1f, 16f));
        Ear ear = new Ear();
        Counting judge = new Counting(1), mem = new Counting(2);
        int[] tapeCalls = {0}, clock = {0};
        Ear.Tape tape = (after, out) -> {
            tapeCalls[0]++;
            for (Hearing.Sound s : all) if (s.tick() > after && s.tick() <= clock[0]) out.add(s);
        };
        Vec3 at = new Vec3(0, 1.6, 0);
        // 开着听 40 tick：听到过 2
        for (int t = 0; t < 40; t++) {
            clock[0] = t;
            ear.listen(t, tape, SELF, at, 0f, () -> judgeTicks(judge), P, KEEP, mem, EarTest::enemy);
        }
        assertTrue(ear.has(2), "precondition: heard the loud enemy while hearing was on");
        long polls = ear.polls(), walked = ear.walked(), calls = tapeCalls[0], dj = judge.n, dm = mem.n;
        assertTrue(walked > 0 && dm > 0);
        // 关掉：从这一 tick 起什么都没有
        for (int t = 40; t < 200; t++) {
            clock[0] = t;
            ear.off(t);
            assertFalse(ear.heardNow(2), "tick " + t + ": heard now with hearing off");
            assertFalse(ear.has(2), "tick " + t + ": still holding a heard position with hearing off");
            assertNull(ear.at(2));
            assertEquals(0, ear.pending());
        }
        assertEquals(polls, ear.polls(), "tape polled with hearing off");
        assertEquals(walked, ear.walked(), "sounds walked with hearing off");
        assertEquals(calls, tapeCalls[0], "tape called with hearing off");
        assertEquals(dj, judge.n, "reaction draws with hearing off");
        assertEquals(dm, mem.n, "memory-stream draws with hearing off");
    }

    @Test
    void reEnabledHearsOnlyFromTheSwitchOn() {
        List<Hearing.Sound> all = new ArrayList<>();
        for (int t = 0; t <= 50; t++) all.add(new Hearing.Sound(t, 2, 3, 1.6, 0, 1f, 16f));
        Ear ear = new Ear();
        List<Long> asked = new ArrayList<>();
        Ear.Tape tape = (after, out) -> {
            asked.add(after);
            for (Hearing.Sound s : all) if (s.tick() > after) out.add(s);
        };
        for (int t = 0; t < 50; t++) ear.off(t);
        assertEquals(0, ear.walked());
        Counting judge = new Counting(3), mem = new Counting(4);
        ear.listen(50, tape, SELF, new Vec3(0, 1.6, 0), 0f, () -> judgeTicks(judge), P, KEEP, mem, EarTest::enemy);
        assertEquals(List.of(49L), asked, "first poll after switching on reads only what came after the last off tick");
        assertEquals(1, ear.walked());
    }
}
