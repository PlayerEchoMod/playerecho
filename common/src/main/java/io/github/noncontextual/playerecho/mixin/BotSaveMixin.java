package io.github.noncontextual.playerecho.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.noncontextual.playerecho.bot.BotPlayer;
import io.github.noncontextual.playerecho.world.BotSaves;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Bot 的存档走 BotSaves：下线时转 NBT 后后台写盘，自动保存分摊到后面的 tick */
@Mixin(PlayerList.class)
public abstract class BotSaveMixin {
    @WrapOperation(method = "remove", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/PlayerList;save(Lnet/minecraft/server/level/ServerPlayer;)V"))
    private void fakesoldiers$saveLeaving(PlayerList list, ServerPlayer player, Operation<Void> original) {
        if (player instanceof BotPlayer bot) BotSaves.save(bot);
        else original.call(list, player);
    }

    @WrapOperation(method = "saveAll", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/PlayerList;save(Lnet/minecraft/server/level/ServerPlayer;)V"))
    private void fakesoldiers$saveAll(PlayerList list, ServerPlayer player, Operation<Void> original) {
        if (player instanceof BotPlayer bot) BotSaves.due(bot);
        else original.call(list, player);
    }
}
