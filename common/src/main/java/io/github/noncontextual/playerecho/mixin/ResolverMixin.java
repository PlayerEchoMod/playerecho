package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.army.NullIds;
import com.mojang.authlib.GameProfile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;
import java.util.UUID;

/** Carpet 生成假人时按 UUID 解析档案（Download 线程）；能本地答复的（NULL / Wraith、离线 v3 UUID）不去问 sessionserver，见 NullIds.localProfile */
@Mixin(targets = "net.minecraft.server.players.ProfileResolver$Cached")
public abstract class ResolverMixin {
    @Inject(method = "fetchById", at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$nullProfile(UUID id, CallbackInfoReturnable<Optional<GameProfile>> cir) {
        Optional<GameProfile> p = NullIds.localProfile(id);
        if (p != null) cir.setReturnValue(p);
    }
}
