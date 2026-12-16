package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.army.TeamFriendlyFire;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerTeam.class)
public abstract class TeamVisibilityMixin {
    @Shadow private boolean seeFriendlyInvisibles;
    @Shadow private boolean allowFriendlyFire;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void playerecho$hideInvisibleTeammatesByDefault(Scoreboard scoreboard, String name, CallbackInfo ci) {
        seeFriendlyInvisibles = false;
        Boolean friendly=TeamFriendlyFire.defaultFor(scoreboard);
        if(friendly!=null)allowFriendlyFire=friendly;
    }
}
