package io.github.noncontextual.playerecho.world;

import org.junit.jupiter.api.Test;

import java.util.List;
import net.minecraft.core.BlockPos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** AC-LAW-1：锤 bot 下落窗口的 6 条命令改读 fall_distance；位置或原文不符都不动 */
class LawFightPatchesTest {
    private static final List<Object[]> FALL = List.of(
            new Object[]{new BlockPos(-169, -46, -2395), "FlameFrags"},
            new Object[]{new BlockPos(-127, -46, -2373), "MinuteTech"},
            new Object[]{new BlockPos(-199, -46, -2345), "Marlowww"},
            new Object[]{new BlockPos(-200, -46, -2344), "LettuceK"},
            new Object[]{new BlockPos(-169, -45, -2346), "Wemmbu"},
            new Object[]{new BlockPos(-142, -46, -2342), "Jaden_MAN"});

    @Test
    void fallWindowCommandsReadTheCurrentKey() {
        for (Object[] f : FALL) {
            BlockPos pos = (BlockPos) f[0];
            String bot = (String) f[1];
            String from = "/execute as " + bot + " store result score @s Falling run data get entity @s FallDistance";
            assertEquals("/execute as " + bot + " store result score @s Falling run data get entity @s fall_distance", LawFightPatches.rewrite(pos, from), bot);
            // 改过的不再动
            assertNull(LawFightPatches.rewrite(pos, LawFightPatches.rewrite(pos, from)), bot);
            // 别处的同文、同处的别文都不动
            assertNull(LawFightPatches.rewrite(pos.above(), from), bot);
            assertNull(LawFightPatches.rewrite(pos, from + " "), bot);
        }
    }

    @Test
    void stabCommandUsesTheNewRoot() {
        BlockPos pos = new BlockPos(-188, -45, -2392);
        assertEquals("playerecho dev stab FlameFrags", LawFightPatches.rewrite(pos, "execute at FlameFrags run tp FlameFrags ^ ^1 ^6"));
        assertEquals(FALL.size() + 2, LawFightPatches.PATCHES.size());
        // 已改写的不重复改（AC-CMD-11）
        assertNull(LawFightPatches.rewrite(pos, "playerecho dev stab FlameFrags"));
    }
}
