package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.brain.mech.ComponentWrites;
import net.minecraft.core.component.PatchedDataComponentMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 组件表写次数（ComponentWrites，docs/design/snapshot_on_demand.md S1）：每个改动入口开头的 onWrite 计一次 */
@Mixin(PatchedDataComponentMap.class)
public abstract class ComponentWritesMixin implements ComponentWrites {
    @Unique
    private int playerecho$writes;

    @Inject(method = "ensureMapOwnership", at = @At("HEAD"))
    private void playerecho$write(CallbackInfo ci) {
        playerecho$writes++;
    }

    @Override
    public int playerecho$writes() {
        return playerecho$writes;
    }
}
