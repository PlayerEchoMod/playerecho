package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.world.ManagedProfile;
import io.github.noncontextual.playerecho.army.BotNames;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Strip only the marked bot's rendered name; its team and native username remain intact. */
@Mixin(Player.class)
public abstract class ManagedPlayerNameMixin {
    @Inject(method="getDisplayName",at=@At("RETURN"),cancellable=true)
    private void playerecho$plainManagedName(CallbackInfoReturnable<Component> cir) {
        var player=(Player)(Object)this;
        if(ManagedProfile.marked(player.getGameProfile()))cir.setReturnValue(BotNames.display(player.getGameProfile(),cir.getReturnValue()));
    }
}
