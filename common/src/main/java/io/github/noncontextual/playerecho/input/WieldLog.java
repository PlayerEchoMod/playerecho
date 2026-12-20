package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.brain.control.ChannelArbiter;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.perception.ItemFacts;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * 左键因主手不对没出手（InputWriter.wields）：每兵一份。每 GAP tick 至多一行 [wield]，写要什么、手里是什么、
 * 这一 tick 快捷栏归谁、谁的选格提议被拒、持武器为什么没提（选格锁 / 快捷栏没有），区间内被吞的次数一并带上
 */
final class WieldLog {
    record Want(String what, Predicate<ItemStack> ok) {}

    static final Want ANY = new Want("any", s -> true);
    static final int GAP = 100;

    /** 本 tick proposeHold 没提选格的原因；每 tick 开头清 */
    String holdRefused;
    private long lastLine = Long.MIN_VALUE / 2;
    private int swallowed;
    int total;

    void swallowed(ServerPlayer p, BotInput in, String want) {
        swallowed++;
        total++;
        long now = p.level().getServer().getTickCount();
        if (now - lastLine < GAP) return;
        ModLog.LOG.info("[wield] {} t{} click not fired x{}: want={} held={} hotbarBy={} refused={} hold={} slotLock={} by {}",
                p.getName().getString(), now, swallowed, want, ItemFacts.id(p.getMainHandItem()), in.ch.by(ChannelArbiter.Ch.HOTBAR),
                in.ch.refused(ChannelArbiter.Ch.HOTBAR), holdRefused, in.slotLock, in.slotLockBy);
        swallowed = 0;
        lastLine = now;
    }
}
