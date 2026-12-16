package io.github.noncontextual.playerecho.mixin.client;

import io.github.noncontextual.playerecho.world.ManagedProfile;
import io.github.noncontextual.playerecho.army.BotNames;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerTabOverlay.class)
public abstract class PlayerListNameMixin {
    @Inject(method="getNameForDisplay",at=@At("RETURN"),cancellable=true)
    private void playerecho$plainManagedTabName(PlayerInfo entry,CallbackInfoReturnable<Component> cir) {
        if(ManagedProfile.marked(entry.getProfile()))cir.setReturnValue(BotNames.display(entry.getProfile(),cir.getReturnValue()));
    }
}
