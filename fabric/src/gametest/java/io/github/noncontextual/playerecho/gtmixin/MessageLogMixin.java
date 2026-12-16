package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.MessageLog;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** AC-CMD-42：记录被跟踪的玩家收到的每条消息与 overlay 标志（只在 GameTest） */
@Mixin(ServerPlayer.class)
public abstract class MessageLogMixin {
    @Inject(method = "sendSystemMessage(Lnet/minecraft/network/chat/Component;Z)V", at = @At("HEAD"))
    private void fakesoldiers$log(Component message, boolean overlay, CallbackInfo ci) {
        MessageLog.record((ServerPlayer) (Object) this, message, overlay);
    }
}
