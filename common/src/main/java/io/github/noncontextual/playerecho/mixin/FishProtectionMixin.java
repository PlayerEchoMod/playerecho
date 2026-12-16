package io.github.noncontextual.playerecho.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.fish.AbstractFish;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Native Invulnerable exempts creative attacks; the marked kit fish also rejects those ordinary sources. */
@Mixin(LivingEntity.class)
public abstract class FishProtectionMixin {
    @Inject(method = "isInvulnerableTo", at = @At("HEAD"), cancellable = true)
    private void playerecho$protectMarkedFish(ServerLevel world, DamageSource source, CallbackInfoReturnable<Boolean> cir) {
        if (!((Object) this instanceof AbstractFish fish) || !fish.getTags().contains("playerecho_dry_fish")) return;
        if (!fish.isInvulnerable()) fish.setInvulnerable(true);
        // Preserve vanilla administrative/void cleanup, including /kill, instead of resurrecting entities.
        if (!source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) cir.setReturnValue(true);
    }
}
