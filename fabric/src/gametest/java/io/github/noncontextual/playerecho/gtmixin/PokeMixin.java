package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.GtInput;
import io.github.noncontextual.playerecho.unit.IdleFacts;
import io.github.noncontextual.playerecho.unit.BotUnit;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = IdleFacts.class, remap = false)
abstract class PokeMixin {
    @Inject(method = "poke", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/world/entity/player/Player;getMainHandItem()Lnet/minecraft/world/item/ItemStack;"))
    private static void count(Player attacker, Entity target, CallbackInfo ci) {
        GtInput.hits(BotUnit.directory.id(target.getUUID())).record(attacker.getMainHandItem().isEmpty());
    }
}
