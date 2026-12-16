package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.move.LiftProbe;
import io.github.noncontextual.playerecho.brain.core.Hypot;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import net.minecraft.core.BlockPos;

import static org.junit.jupiter.api.Assertions.*;

/** P4c #1：LiftProbe.cappedSpread 跳过整数平方和 > 16 的登记后，min(spread, 4) 与改前循环（原样抄在这里）逐位相同，开关开 / 关各比一遍 */
class HypotSpreadTest {
    /** 改前 cappedSpread */
    static double oldSpread(List<BlockPos> others, BlockPos c) {
        double spread = Double.POSITIVE_INFINITY;
        for (BlockPos o : others) spread = Math.min(spread, Math.hypot(o.getX() - c.getX(), o.getZ() - c.getZ()));
        return Math.min(spread, 4);
    }

    @Test
    void cappedSpreadMatchesTheOldLoop() {
        boolean was = Hypot.on;
        Random rnd = new Random(0x4c3L);
        int capped = 0, under = 0;
        try {
            for (int i = 0; i < 20_000; i++) {
                BlockPos c = new BlockPos(rnd.nextInt(60_000_001) - 30_000_000, rnd.nextInt(300) - 64, rnd.nextInt(60_000_001) - 30_000_000);
                List<BlockPos> others = new ArrayList<>();
                int span = 1 + rnd.nextInt(rnd.nextBoolean() ? 6 : 40);
                for (int k = rnd.nextInt(12); k > 0; k--)
                    others.add(c.offset(rnd.nextInt(2 * span + 1) - span, rnd.nextInt(5) - 2, rnd.nextInt(2 * span + 1) - span));
                double want = oldSpread(others, c);
                Hypot.on = true;
                assertEquals(0, Double.compare(want, LiftProbe.cappedSpread(others, c)), c + " " + others);
                Hypot.on = false;
                assertEquals(0, Double.compare(want, LiftProbe.cappedSpread(others, c)));
                if (want == 4) capped++;
                else under++;
            }
        } finally {
            Hypot.on = was;
        }
        assertTrue(capped > 1000 && under > 1000, capped + " " + under);
    }

}
