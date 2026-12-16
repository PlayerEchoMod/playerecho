package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.animal.fish.Salmon;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Salmon.class)
public abstract class SalmonBucketDataMixin {
    /** Salmon replaces bucket data after FishEntity's implementation to add its size. */
    @Inject(method = "saveToBucketTag", at = @At("TAIL"))
    private void playerecho$keepDryFish(ItemStack stack, CallbackInfo ci) {
        if (!((Salmon) (Object) this).getTags().contains("playerecho_dry_fish")) return;
        CompoundTag data = stack.getOrDefault(DataComponents.BUCKET_ENTITY_DATA, CustomData.EMPTY).copyTag();
        data.putBoolean("playerecho_dry_fish", true);
        data.putBoolean("Invulnerable", true);
        stack.set(DataComponents.BUCKET_ENTITY_DATA, CustomData.of(data));
        stack.remove(DataComponents.CUSTOM_NAME);
        ItemCaps.writeInitialLore.accept(ItemCaps.InitialLore.FISH, stack);
    }
}
