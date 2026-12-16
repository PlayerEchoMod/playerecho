package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.SharedNavigationProbe;
import io.github.noncontextual.playerecho.brain.control.nav.NavBudget;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=NavBudget.class,remap=false)
public abstract class NavBudgetObservationMixin {
    @Inject(method="spend",at=@At("HEAD"),remap=false)
    private static void spent(java.util.UUID owner,int n,CallbackInfo ci){SharedNavigationProbe.spent(n);}
    @Inject(method="time",at=@At("HEAD"),remap=false)
    private static void timed(long nanos,CallbackInfo ci){SharedNavigationProbe.navigation(nanos);}
    // Only the 3-argument overload: grant(owner,p) and fair resume() delegate to it, so each grant is counted once.
    @Inject(method="grant(Ljava/util/UUID;Lio/github/noncontextual/playerecho/brain/data/NavParams;Z)I",at=@At("RETURN"),remap=false)
    private static void grant(CallbackInfoReturnable<Integer> ci){SharedNavigationProbe.grant(ci.getReturnValue());}
}
