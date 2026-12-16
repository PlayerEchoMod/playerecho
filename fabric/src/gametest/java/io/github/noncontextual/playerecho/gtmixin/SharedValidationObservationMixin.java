package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.SharedNavigationProbe;
import io.github.noncontextual.playerecho.brain.control.nav.SharedRouteValidation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=SharedRouteValidation.class,remap=false)
public abstract class SharedValidationObservationMixin {
    @Inject(method="validate(Lio/github/noncontextual/playerecho/brain/control/nav/BlockGrid;Lio/github/noncontextual/playerecho/brain/data/NavParams;Lio/github/noncontextual/playerecho/brain/control/nav/Moves$Style;Lio/github/noncontextual/playerecho/brain/control/nav/Path;)Lio/github/noncontextual/playerecho/brain/control/nav/SharedRouteValidation$Result;",at=@At("HEAD"),require=0,remap=false)
    private static void beforeValidate(CallbackInfoReturnable<?> ci){SharedNavigationProbe.validationBegin(0);}
    @Inject(method="validate(Lio/github/noncontextual/playerecho/brain/control/nav/BlockGrid;Lio/github/noncontextual/playerecho/brain/data/NavParams;Lio/github/noncontextual/playerecho/brain/control/nav/Moves$Style;Lio/github/noncontextual/playerecho/brain/control/nav/Path;)Lio/github/noncontextual/playerecho/brain/control/nav/SharedRouteValidation$Result;",at=@At("RETURN"),require=0,remap=false)
    private static void afterValidate(CallbackInfoReturnable<?> ci){SharedNavigationProbe.validationEnd(0);}
    @Inject(method="validateSegment(Lio/github/noncontextual/playerecho/brain/control/nav/BlockGrid;Lio/github/noncontextual/playerecho/brain/data/NavParams;Lio/github/noncontextual/playerecho/brain/control/nav/Moves$Style;Lio/github/noncontextual/playerecho/brain/control/nav/Path;)Lio/github/noncontextual/playerecho/brain/control/nav/SharedRouteValidation$Result;",at=@At("HEAD"),require=0,remap=false)
    private static void beforeSegment(CallbackInfoReturnable<?> ci){SharedNavigationProbe.validationBegin(1);}
    @Inject(method="validateSegment(Lio/github/noncontextual/playerecho/brain/control/nav/BlockGrid;Lio/github/noncontextual/playerecho/brain/data/NavParams;Lio/github/noncontextual/playerecho/brain/control/nav/Moves$Style;Lio/github/noncontextual/playerecho/brain/control/nav/Path;)Lio/github/noncontextual/playerecho/brain/control/nav/SharedRouteValidation$Result;",at=@At("RETURN"),require=0,remap=false)
    private static void afterSegment(CallbackInfoReturnable<?> ci){SharedNavigationProbe.validationEnd(1);}
}
