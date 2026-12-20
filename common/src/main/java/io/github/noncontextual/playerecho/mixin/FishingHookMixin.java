package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.army.Dismissal;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.EntityHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FishingHook.class)
public abstract class FishingHookMixin extends Projectile {
    @Unique private ItemStack playerecho$castRod = ItemStack.EMPTY;

    protected FishingHookMixin(EntityType<? extends Projectile> type, Level level) {
        super(type, level);
    }

    @Override
    public void applyOnProjectileSpawned(ServerLevel level, ItemStack rod) {
        super.applyOnProjectileSpawned(level, rod);
        playerecho$castRod = rod.copy();
    }

    @Inject(method = "onHitEntity", at = @At("RETURN"))
    private void playerecho$hooked(EntityHitResult hit, CallbackInfo ci) {
        FishingHook hook = (FishingHook) (Object) this;
        if (hook.getHookedIn() instanceof ServerPlayer target && target == hit.getEntity()
                && hook.getPlayerOwner() instanceof ServerPlayer holder
                && Dismissal.fishingHooked(holder, playerecho$castRod, target)) hook.discard();
    }
}
