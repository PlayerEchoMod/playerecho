package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.world.BotSaves;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.level.storage.PlayerDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 后台还没写完的 Bot 存档：读的人拿内存里那份，不读盘上的旧文件 */
@Mixin(PlayerDataStorage.class)
public abstract class PlayerDataPendingMixin {
    @Inject(method = "load(Lnet/minecraft/server/players/NameAndId;)Ljava/util/Optional;", at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$pending(NameAndId who, CallbackInfoReturnable<Optional<CompoundTag>> cir) {
        CompoundTag tag = BotSaves.pending(who.id());
        if (tag != null) cir.setReturnValue(Optional.of(tag));
    }
}
