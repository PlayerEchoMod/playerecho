package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.animal.fish.AbstractFish;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Only the marked kit fish keeps its protection through bucket and entity saves. */
@Mixin(AbstractFish.class)
public abstract class FishBucketDataMixin {
    private static final String KEY = "playerecho_dry_fish";

    @Inject(method = "loadFromBucketTag", at = @At("TAIL"))
    private void playerecho$readBucket(CompoundTag data, CallbackInfo ci) {
        if (data.getBooleanOr(KEY, false)) {
            var fish = (AbstractFish) (Object) this;
            fish.addTag(KEY);
            fish.setInvulnerable(true);
        }
    }

    @Inject(method = "saveToBucketTag", at = @At("TAIL"))
    private void playerecho$writeBucket(ItemStack stack, CallbackInfo ci) {
        if (!((AbstractFish) (Object) this).getTags().contains(KEY)) return;
        CompoundTag data = stack.getOrDefault(DataComponents.BUCKET_ENTITY_DATA, CustomData.EMPTY).copyTag();
        data.putBoolean(KEY, true);
        data.putBoolean("Invulnerable", true);
        stack.set(DataComponents.BUCKET_ENTITY_DATA, CustomData.of(data));
        stack.remove(DataComponents.CUSTOM_NAME);
        ItemCaps.writeInitialLore.accept(ItemCaps.InitialLore.FISH, stack);
    }

    @Inject(method = "addAdditionalSaveData", at = @At("TAIL"))
    private void playerecho$save(ValueOutput view, CallbackInfo ci) {
        if (((AbstractFish) (Object) this).getTags().contains(KEY)) {
            view.putBoolean(KEY, true);
            view.putBoolean("Invulnerable", true);
        }
    }

    @Inject(method = "readAdditionalSaveData", at = @At("TAIL"))
    private void playerecho$load(ValueInput view, CallbackInfo ci) {
        var fish = (AbstractFish) (Object) this;
        if (view.getBooleanOr(KEY, false)) fish.addTag(KEY);
        if (fish.getTags().contains(KEY)) fish.setInvulnerable(true);
    }
}
