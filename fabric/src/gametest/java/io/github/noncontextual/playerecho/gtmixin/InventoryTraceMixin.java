package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.MessageLog;
import io.github.noncontextual.playerecho.brain.mech.ClientInventory;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ClickType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Native click transcript for the autonomous recall regression only; never shipped. */
@Mixin(value = ClientInventory.class, remap = false)
public abstract class InventoryTraceMixin {
    @Inject(method = "click", at = @At("HEAD"), remap = false)
    private static void before(ServerPlayer player, int slot, int button, ClickType type, CallbackInfo ci) { trace("before", player, slot, button, type); }
    @Inject(method = "click", at = @At("RETURN"), remap = false)
    private static void after(ServerPlayer player, int slot, int button, ClickType type, CallbackInfo ci) { trace("after", player, slot, button, type); }
    private static void trace(String phase, ServerPlayer player, int slot, int button, ClickType type) {
        if (!MessageLog.tracking("gt_call_pack") || !player.getName().getString().equals("_________")) return;
        org.slf4j.LoggerFactory.getLogger("playerecho").info("[call-inventory] {} tick={} slot={} button={} type={} cursor={} source={} hot4={} hot7={} hot8={}",
                phase, player.level().getServer().getTickCount(), slot, button, type, player.containerMenu.getCarried(),
                player.containerMenu.isValidSlotIndex(slot) ? player.containerMenu.getSlot(slot).getItem() : "invalid",
                player.getInventory().getItem(4), player.getInventory().getItem(7), player.getInventory().getItem(8));
    }
}
