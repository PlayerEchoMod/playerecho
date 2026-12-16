package io.github.noncontextual.playerecho.brain.perception;

import org.junit.jupiter.api.Test;

import java.util.Random;
import net.minecraft.world.phys.Vec3;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P4 X1（perf_p4.md §3.8）：WorldTape.clientPos 按录像带记忆后与改前逐次相同。改前（old）原样：第一次 at() 登记 / 续期 / 补记本 tick 帧，之后每个
 * at() 只取帧；改后先做同一次登记，再按 Track.clientPos 取（记忆命中或重算）。两条录像带吃同一串操作，一条走 old、一条走记忆，逐次比较位置与录像带状态。
 * L-099 原地会变的输入逐条造：①实体年龄（发包相位）同一 tick 内变化；②录像带新记一帧（newest 变）；③录像带丢掉重建（clear / 过期 = 新 Track）；
 * ④追踪间隔（实体种类不变，但键里有，换着给）；⑤同一 tick 用别的 tick 读（latest 在 END 与下一 tick HEAD 之间）；⑥中间缺帧（有的 tick 没记）
 */
class ClientPosMemoTest {
    @Test
    void pendingRingOverwriteLeavesPublishedFrameUntouched() {
        var track = new WorldTape.Track();
        track.put(1, 11, 12, 13);
        long next = 1 + WorldTape.SIZE;
        var pending = new WorldTape.Track(track, next);
        pending.put(next, 21, 22, 23);
        assertEquals(1L, track.frame(1).tick);
        assertEquals(11d, track.frame(1).x);
        assertEquals(next, pending.frame(next).tick);
        assertEquals(21d, pending.frame(next).x);
    }
    /** 改前 at() 的取帧 + 登记（实体换成「此刻位置」cur） */
    static WorldTape.Frame oldAt(WorldTape.Track tr, double[] cur, long tick, long frame) {
        tr.lastRead = tick;
        tr.put(tick, cur[0], cur[1], cur[2]);
        long f = Math.max(Math.min(frame, tr.newest), Math.max(tr.first, tr.newest - WorldTape.SIZE + 1));
        for (long g = f, lo = Math.max(tr.first, tr.newest - WorldTape.SIZE + 1); g >= lo; g--) {
            WorldTape.Frame fr = tr.ring[(int) Math.floorMod(g, WorldTape.SIZE)];
            if (fr.tick == g) return fr;
        }
        return tr.ring[(int) Math.floorMod(Math.max(tr.first, tr.newest - WorldTape.SIZE + 1), WorldTape.SIZE)];
    }

    /** 改前 clientPos 原样（at 换成 oldAt） */
    static Vec3 old(WorldTape.Track tr, double[] cur, long tick, int interval, long age) {
        long agePhase = age - tick;
        WorldTape.Frame f0 = oldAt(tr, cur, tick, tick - 8);
        double x = f0.x, y = f0.y, z = f0.z, tx = x, ty = y, tz = z;
        int step = 0;
        for (long u = tick - 8 + 1; u <= tick; u++) {
            long sent = u - 1;
            if (Math.floorMod(sent + agePhase, interval) == 0) {
                WorldTape.Frame r = oldAt(tr, cur, tick, sent);
                if (r.x != tx || r.y != ty || r.z != tz) {
                    tx = r.x;
                    ty = r.y;
                    tz = r.z;
                    step = 3;
                }
            }
            if (step > 0) {
                x += (tx - x) / step;
                y += (ty - y) / step;
                z += (tz - z) / step;
                step--;
            }
        }
        return new Vec3(x, y, z);
    }

    /** 改后：同一次登记（WorldTape.clientPos 里 touch 那一段），再按记忆取 */
    static Vec3 memo(WorldTape.Track tr, double[] cur, long tick, int interval, long age) {
        tr.lastRead = tick;
        tr.put(tick, cur[0], cur[1], cur[2]);
        return tr.clientPos(tick, age - tick, interval);
    }

    @Test
    void memoMatchesRecomputationUnderEveryInPlaceChange() {
        Random r = new Random(0xc11e7L);
        int checked = 0, hits = 0;
        for (int run = 0; run < 300; run++) {
            WorldTape.Track a = new WorldTape.Track(), b = new WorldTape.Track();
            double[] cur = {r.nextInt(100), 64, r.nextInt(100)};
            long tick = 1000 + r.nextInt(1000), age = r.nextInt(500);
            int interval = 1 + r.nextInt(3);
            for (int t = 0; t < 120; t++) {
                // END 记帧：多数 tick 记，偶尔漏记（中间缺帧 ⑥）
                if (r.nextInt(10) != 0) {
                    a.put(tick, cur[0], cur[1], cur[2]);
                    b.put(tick, cur[0], cur[1], cur[2]);
                }
                if (r.nextInt(40) == 0) {
                    // ③ 录像带丢掉重建
                    a = new WorldTape.Track();
                    b = new WorldTape.Track();
                }
                int reads = r.nextInt(5);
                for (int k = 0; k < reads; k++) {
                    int op = r.nextInt(10);
                    if (op == 0) age++; // ①
                    if (op == 1) interval = 1 + r.nextInt(4); // ④
                    long at = op == 2 ? tick - 1 : op == 3 ? tick + 1 : tick; // ⑤（+1 = 先被别人按下一 tick 读，newest 前移 ②）
                    Vec3 want = old(a, cur, at, interval, age);
                    boolean hit = b.memoValid(at, age - at, interval);
                    Vec3 got = memo(b, cur, at, interval, age);
                    assertEquals(want.x, got.x, 0.0);
                    assertEquals(want.y, got.y, 0.0);
                    assertEquals(want.z, got.z, 0.0);
                    assertEquals(a.newest, b.newest);
                    assertEquals(a.first, b.first);
                    assertEquals(a.lastRead, b.lastRead);
                    if (hit) hits++;
                    checked++;
                }
                // 实体移动：一半 tick 不动（插值器「位置没变不发包」那一支）
                if (r.nextBoolean()) {
                    cur[0] += r.nextDouble() - 0.5;
                    cur[2] += r.nextDouble() - 0.5;
                    if (r.nextInt(8) == 0) cur[1] += r.nextInt(3) - 1;
                }
                tick++;
                age++;
            }
        }
        assertTrue(checked >= 10_000, "checked " + checked);
        assertTrue(hits > 1_000, "memo hits " + hits);
    }
}
