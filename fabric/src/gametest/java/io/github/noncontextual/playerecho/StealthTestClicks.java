package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

/** Tests use the existing native hand-swing packet route, never call requestReveal to fake a click. */
final class StealthTestClicks {
    private StealthTestClicks() {}
    static void arm(ServerPlayer owner) {
        owner.closeContainer();
        if (SpokeSupplies.markedHorn(owner.getMainHandItem())) return;
        ItemStack held = owner.getMainHandItem();
        int empty = java.util.stream.IntStream.range(9, 36).filter(i -> owner.getInventory().getItem(i).isEmpty()).findFirst().orElseThrow();
        owner.getInventory().setItem(empty, held);
        owner.setItemInHand(InteractionHand.MAIN_HAND, KitFind.leaderHorn(owner.level().getServer()));
    }
    static void reveal(ServerPlayer owner) {
        arm(owner);
        owner.connection.handleAnimate(new ServerboundSwingPacket(InteractionHand.MAIN_HAND));
    }
}
