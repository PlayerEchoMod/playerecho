package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.SharedNavigationProbe;
import io.github.noncontextual.playerecho.SharedNavPublicationProbe;
import io.github.noncontextual.playerecho.brain.control.nav.*;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=SharedRoutes.class,remap=false)
public abstract class SharedRoutesObservationMixin {
    @Unique private long playerecho$segmentOfferBegan;
    @Inject(method="offerSegment",at=@At("HEAD"),require=0,remap=false)
    private void beforePublished(CallbackInfoReturnable<Boolean> ci){playerecho$segmentOfferBegan=SharedNavigationProbe.active==null?0:System.nanoTime();}
    @Inject(method={"borrow","borrowSegment"},at=@At("RETURN"),require=0,remap=false)
    private void lookup(CallbackInfoReturnable<?> ci){SharedNavigationProbe.strictLookup(ci.getReturnValue()!=null);}
    @Inject(method="offerSegment",at=@At("RETURN"),require=0,remap=false)
    private void published(String world,String faction,String owner,Path path,PathSearch.Goal goal,NavParams params,Moves.Style style,int now,CallbackInfoReturnable<Boolean> ci){if(playerecho$segmentOfferBegan!=0)SharedNavPublicationProbe.strictOfferTime(System.nanoTime()-playerecho$segmentOfferBegan);SharedNavPublicationProbe.strictPublished(owner,goal,now,ci.getReturnValue());}
}
