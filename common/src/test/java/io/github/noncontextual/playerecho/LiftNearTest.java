package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.move.LiftProbe;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import net.minecraft.core.BlockPos;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P4 L1（perf_p4.md §3.12）：LiftProbe.goal 的分散项只用离首领格 RADIUS + 4 格内（逐轴）的站位登记，min(spread, 4) 与改前逐个遍历全部登记逐次相同。
 * 候选格都在首领格切比雪夫 RADIUS 内（platform 的宽度优先只收这些格，LiftProbe.java platform）。参照 = 改前的内层循环原样（old）。
 * 不是缓存：others 每次调用现建，没有 L-099 意义上原地会变的输入；登记移动 = 下一次调用的新集合，用例里每组重抽
 */
class LiftNearTest {
    /** 改前：for (o : others) spread = min(spread, hypot(o − c)); 记分用 min(spread, 4) */
    static double old(Set<BlockPos> others, BlockPos c) {
        double spread = Double.POSITIVE_INFINITY;
        for (BlockPos o : others) spread = Math.min(spread, Math.hypot(o.getX() - c.getX(), o.getZ() - c.getZ()));
        return Math.min(spread, 4);
    }

    @Test
    void nearClaimsGiveTheSameCappedSpread() {
        Random r = new Random(0x11f7L);
        int checked = 0, capped = 0, filtered = 0;
        for (int trial = 0; trial < 4_000; trial++) {
            BlockPos lc = new BlockPos(r.nextInt(2001) - 1000, r.nextInt(200), r.nextInt(2001) - 1000);
            Set<BlockPos> others = new HashSet<>();
            int n = r.nextInt(40);
            // 登记散在首领格周围 ±(RADIUS + 12)：一部分在筛选边界附近
            int span = LiftProbe.RADIUS + 12;
            for (int i = 0; i < n; i++)
                others.add(new BlockPos(lc.getX() + r.nextInt(2 * span + 1) - span, lc.getY() + r.nextInt(7) - 3, lc.getZ() + r.nextInt(2 * span + 1) - span));
            var near = LiftProbe.near(others, lc);
            filtered += others.size() - near.size();
            for (int k = 0; k < 4; k++) {
                BlockPos c = lc.offset(r.nextInt(2 * LiftProbe.RADIUS + 1) - LiftProbe.RADIUS, 0, r.nextInt(2 * LiftProbe.RADIUS + 1) - LiftProbe.RADIUS);
                double want = old(others, c), got = LiftProbe.cappedSpread(near, c);
                assertEquals(0, Double.compare(want, got), lc + " " + c + " " + others);
                assertEquals(0, Double.compare(want, LiftProbe.cappedSpread(others, c)), "unfiltered path");
                if (want == 4) capped++;
                checked++;
            }
        }
        assertTrue(checked >= 10_000);
        assertTrue(capped > 1000 && filtered > 1000, "cases hit both the cap and the filter: " + capped + " " + filtered);
    }
}
