package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.control.nav.MiningChoice;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Hands;
import io.github.noncontextual.playerecho.input.HostFetch;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

public final class MiningInput {
    private MiningInput() {}

    /**
     * 挖掘对准点：方块实际轮廓的中心，不是格中心（TODO 4zal：0.8.9 实机 14:52 CwDPYUcqsL8sc 挖下半砖 tuff_brick_slab，瞄格中心 y + 0.5 正好在半砖顶面上，
     * 准星 1 tick 后就擦过去，挖掘原子 notBroken）；轮廓为空时退回格中心
     */
    public static Vec3 aim(net.minecraft.world.level.Level w, BlockPos at) {
        var shape = w.getBlockState(at).getShape(w, at);
        return shape.isEmpty() ? Vec3.atCenterOf(at) : shape.bounds().getCenter().add(at.getX(), at.getY(), at.getZ());
    }

    /** 挖 state 用哪一格：快捷栏最快的拿在手上并返回格号；背包里更快的那件正在取上来时返回 −1（这一 tick 不按左键，E1） */
    public static int selectTool(ServerPlayer p, BlockState state, int now) {
        var inv = p.getInventory();
        java.util.function.IntToDoubleFunction progress = i -> ItemCaps.digSpeed(p, inv.getItem(i), state);
        var hotbar = MiningChoice.best(inv.getSelectedSlot(), 9, 0, progress);
        int best = hotbar.slot() < 0 ? inv.getSelectedSlot() : hotbar.slot();
        // 背包主区里算上取物开销（inv.fetchTicks）还更快的工具：请求取物（HostFetch → Fetch，hotbar_v2 §2）；取来的那把挖完 20 tick 没再挖换回原物
        int fetch = HostFetch.fetchTicks(p);
        var all = MiningChoice.best(best, 36, fetch, progress);
        HostFetch host = HostFetch.of(p);
        if (all.slot() >= 9) {
            ItemStack wanted = inv.getItem(all.slot()).copy();
            host.want(it -> ItemStack.isSameItemSameComponents(it, wanted), "tool", now);
            if (MiningChoice.waitForTool(host.busy(), host.toolWait(now), fetch)) return -1;
        } else host.toolWait(Integer.MIN_VALUE);
        Hands.hold(p, "nav", best);
        host.mined(best, now);
        return best;
    }
}
