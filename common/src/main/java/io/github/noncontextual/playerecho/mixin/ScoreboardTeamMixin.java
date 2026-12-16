package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.world.TeamCache;
import net.minecraft.server.ServerScoreboard;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * perf P3a #3：服务端记分板改「谁在哪个队」的三处（1.21.11 只有这三处写 teamsByScoreHolder；clearTeam 与读档 addTeam 都经前两处）
 * 让 TeamCache 换代。客户端记分板不碰（只在服务端线程用）
 */
@Mixin(Scoreboard.class)
public abstract class ScoreboardTeamMixin {
    @Inject(method = "addPlayerToTeam", at = @At("HEAD"))
    private void fakesoldiers$join(String holder, PlayerTeam team, CallbackInfoReturnable<Boolean> cir) {
        if ((Object) this instanceof ServerScoreboard) TeamCache.changed();
    }

    @Inject(method = "removePlayerFromTeam(Ljava/lang/String;Lnet/minecraft/world/scores/PlayerTeam;)V", at = @At("HEAD"))
    private void fakesoldiers$leave(String holder, PlayerTeam team, CallbackInfo ci) {
        if ((Object) this instanceof ServerScoreboard) TeamCache.changed();
    }

    @Inject(method = "removePlayerTeam", at = @At("HEAD"))
    private void fakesoldiers$remove(PlayerTeam team, CallbackInfo ci) {
        if ((Object) this instanceof ServerScoreboard) TeamCache.changed();
    }
}
