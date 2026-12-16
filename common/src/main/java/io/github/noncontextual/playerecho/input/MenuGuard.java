package io.github.noncontextual.playerecho.input;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BellBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CakeBlock;
import net.minecraft.world.level.block.ComparatorBlock;
import net.minecraft.world.level.block.DaylightDetectorBlock;
import net.minecraft.world.level.block.EnderChestBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.level.block.RepeaterBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 右键容器守卫的方块判定（first_principles_1104 S2-3，A12）：准星下的方块右键会不会被方块自己吃掉（开界面或切换状态）。
 * 口径取保守（宁可多按一次潜行，潜行右键在原版只跳过方块交互、手上的物品照用）：
 * ① 开界面：AbstractBlockState.createScreenHandlerFactory 非空——箱子、漏斗、熔炉、发射器、潜影盒这类方块实体容器，
 *   以及工作台、铁砧、织布机等无实体界面方块都走这条（服务端 onUse 打开的就是它给的工厂）；末影箱的界面在 onUse 里现做，单列。
 * ② 不开界面但 onUse 消费右键：门、活板门、栅栏门、按钮、床（原版标签），拉杆、音符盒、中继器、比较器、阳光探测器、钟、蛋糕。
 * 没有调 onUse 试探（它有副作用），也不靠反射看是否覆写了 onUse（运行时名字是 intermediary）。
 */
public final class MenuGuard {
    private MenuGuard() {}

    /** GameTest 用：当作守卫认不出来的方块（模组容器之类），用来复现误触界面（S2-6）；平时恒假 */
    public static volatile java.util.function.Predicate<BlockState> unknownForTests = st -> false;

    public static boolean interactive(Level w, BlockPos pos) {
        BlockState st = w.getBlockState(pos);
        if (st.isAir() || unknownForTests.test(st)) return false;
        Block b = st.getBlock();
        if (b instanceof EnderChestBlock || st.getMenuProvider(w, pos) != null) return true;
        return st.is(BlockTags.DOORS) || st.is(BlockTags.TRAPDOORS) || st.is(BlockTags.FENCE_GATES) || st.is(BlockTags.BUTTONS)
                || st.is(BlockTags.BEDS) || b instanceof LeverBlock || b instanceof NoteBlock || b instanceof RepeaterBlock
                || b instanceof ComparatorBlock || b instanceof DaylightDetectorBlock || b instanceof BellBlock || b instanceof CakeBlock;
    }

    /**
     * 右键意外打开过界面的方块（S2-3）记在兵的统一失败记忆（backoff_audit_1207 §6.9 a26）：MENU，键 = 方块格，前提 = 那一格此刻的方块状态，
     * menu.blockBan 作半衰期。记着的格右键加潜行；方块被换掉 / 改了状态即恢复普通右键
     */
    static void ban(InputHost.Unit u, ServerPlayer p, BlockPos pos, int now, int half) {
        if (half > 0) u.fails().record(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.MENU, pos.asLong(), premise(p, pos), now, half);
    }

    /** 这名兵此刻对 pos 还按误开过界面的方块处理（GameTest 也读） */
    public static boolean banned(ServerPlayer p, BlockPos pos, long now) {
        InputHost.Unit u = BotInput.host.unit(p);
        return u != null && !u.fails().worth(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.MENU, pos.asLong(), premise(p, pos), (int) now, io.github.noncontextual.playerecho.brain.core.AtomFailMemory.RETRY_COST);
    }

    /** 换世界：位置换了参照系 */
    static void forget(InputHost.Unit u) {
        if (u != null) u.fails().clear(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.MENU);
    }

    private static long premise(ServerPlayer p, BlockPos pos) {
        return Block.getId(p.level().getBlockState(pos));
    }
}
