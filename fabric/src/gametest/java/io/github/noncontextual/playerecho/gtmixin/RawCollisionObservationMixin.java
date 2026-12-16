package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.RawCollisionProbe;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=McBlockGrid.class,remap=false)
public abstract class RawCollisionObservationMixin {
    @Shadow @Final private ServerLevel w;
    @Shadow @Final private ServerPlayer player;
    @Shadow private long[] plannedBreaks;
    @Shadow @Final private LongSet openPortal;
    @Unique private RawCollisionProbe.Raw playerecho$raw;
    @Inject(method="liveCollisionClear(Lnet/minecraft/world/phys/AABB;)Z",at=@At("HEAD"),remap=false)
    private void begin(AABB box,CallbackInfoReturnable<Boolean> ci){
        if(playerecho$raw!=null)throw new IllegalStateException("raw collision observer reentry");
        playerecho$raw=RawCollisionProbe.rawBegin(w,player,w.getServer().getTickCount(),box,plannedBreaks,openPortal);
    }
    @Inject(method="liveCollisionClear(Lnet/minecraft/world/phys/AABB;)Z",at=@At("RETURN"),remap=false)
    private void end(AABB box,CallbackInfoReturnable<Boolean> ci){var token=playerecho$raw;playerecho$raw=null;RawCollisionProbe.rawEnd(token,ci.getReturnValue());}
}
