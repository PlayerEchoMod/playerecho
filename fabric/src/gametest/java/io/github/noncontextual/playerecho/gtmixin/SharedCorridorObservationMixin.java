package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.SharedNavigationProbe;
import io.github.noncontextual.playerecho.SharedNavPublicationProbe;
import io.github.noncontextual.playerecho.brain.control.nav.*;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Optional target lets the same observer run on the pre-corridor control revision. */
@Pseudo
@Mixin(targets="io.github.noncontextual.playerecho.brain.control.nav.SharedCorridors",remap=false)
public abstract class SharedCorridorObservationMixin {
    @Unique private long playerecho$metadataBegan,playerecho$offerBegan;
    @Inject(method="hasCandidate",at=@At("HEAD"),require=0,remap=false)
    private void metadataBefore(CallbackInfoReturnable<Boolean> ci){playerecho$metadataBegan=SharedNavigationProbe.active==null?0:System.nanoTime();}
    @Inject(method="offer",at=@At("HEAD"),require=0,remap=false)
    private void offerBefore(CallbackInfoReturnable<Boolean> ci){playerecho$offerBegan=SharedNavigationProbe.active==null?0:System.nanoTime();}
    @Inject(method="hasCandidate",at=@At("RETURN"),require=0,remap=false)
    private void metadata(String world,String faction,String requester,int x,int y,int z,PathSearch.Goal goal,NavParams params,int now,CallbackInfoReturnable<Boolean> ci){
        if(playerecho$metadataBegan!=0)SharedNavPublicationProbe.metadataTime(System.nanoTime()-playerecho$metadataBegan);
        SharedNavigationProbe.corridorMetadata(ci.getReturnValue());
        SharedNavPublicationProbe.actualRequest(world,faction,requester,x,y,z,goal,params,now,ci.getReturnValue());
    }
    @Inject(method="offer",at=@At("RETURN"),require=0,remap=false)
    private void published(String world,String faction,String owner,Path path,PathSearch.Goal goal,Moves.Style style,double cost,int now,CallbackInfoReturnable<Boolean> ci){if(playerecho$offerBegan!=0)SharedNavPublicationProbe.corridorOfferTime(System.nanoTime()-playerecho$offerBegan);SharedNavPublicationProbe.published(world,faction,owner,path,goal,now,ci.getReturnValue());}
    @Inject(method="clear",at=@At("HEAD"),require=0,remap=false)
    private void cleared(CallbackInfo ci){SharedNavPublicationProbe.cleared();}
    @Inject(method="borrow(Lio/github/noncontextual/playerecho/brain/control/nav/BlockGrid;Lio/github/noncontextual/playerecho/brain/data/NavParams;Lio/github/noncontextual/playerecho/brain/control/nav/Moves$Style;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;IIILio/github/noncontextual/playerecho/brain/control/nav/PathSearch$Goal;II)Lio/github/noncontextual/playerecho/brain/control/nav/SharedCorridors$Result;",at=@At("HEAD"),require=0,remap=false)
    private void beforeShort(CallbackInfoReturnable<?> ci){SharedNavigationProbe.validationBegin(2);}
    @Inject(method="borrow(Lio/github/noncontextual/playerecho/brain/control/nav/BlockGrid;Lio/github/noncontextual/playerecho/brain/data/NavParams;Lio/github/noncontextual/playerecho/brain/control/nav/Moves$Style;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;IIILio/github/noncontextual/playerecho/brain/control/nav/PathSearch$Goal;II)Lio/github/noncontextual/playerecho/brain/control/nav/SharedCorridors$Result;",at=@At("RETURN"),require=0,remap=false)
    private void afterShort(CallbackInfoReturnable<?> ci){SharedNavigationProbe.validationEnd(2);}
    @Inject(method="borrow(Lio/github/noncontextual/playerecho/brain/control/nav/BlockGrid;Lio/github/noncontextual/playerecho/brain/data/NavParams;Lio/github/noncontextual/playerecho/brain/control/nav/Moves$Style;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;IIILio/github/noncontextual/playerecho/brain/control/nav/PathSearch$Goal;IILio/github/noncontextual/playerecho/brain/control/nav/Path;)Lio/github/noncontextual/playerecho/brain/control/nav/SharedCorridors$Result;",at=@At("HEAD"),require=0,remap=false)
    private void beforeFull(CallbackInfoReturnable<?> ci){SharedNavigationProbe.validationBegin(3);}
    @Inject(method="borrow(Lio/github/noncontextual/playerecho/brain/control/nav/BlockGrid;Lio/github/noncontextual/playerecho/brain/data/NavParams;Lio/github/noncontextual/playerecho/brain/control/nav/Moves$Style;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;IIILio/github/noncontextual/playerecho/brain/control/nav/PathSearch$Goal;IILio/github/noncontextual/playerecho/brain/control/nav/Path;)Lio/github/noncontextual/playerecho/brain/control/nav/SharedCorridors$Result;",at=@At("RETURN"),require=0,remap=false)
    private void afterFull(CallbackInfoReturnable<?> ci){SharedNavigationProbe.validationEnd(3);}
    @Unique private long playerecho$newMetadataBegan;
    @Inject(method="hasCandidateAfter(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;IIILio/github/noncontextual/playerecho/brain/control/nav/PathSearch$Goal;Lio/github/noncontextual/playerecho/brain/data/NavParams;IJ)Z",at=@At("HEAD"),require=0,remap=false)
    private void beforeOpportunityMetadata(CallbackInfoReturnable<Boolean> ci){playerecho$newMetadataBegan=SharedNavigationProbe.active==null?0:System.nanoTime();}
    @Inject(method="hasCandidateAfter(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;IIILio/github/noncontextual/playerecho/brain/control/nav/PathSearch$Goal;Lio/github/noncontextual/playerecho/brain/data/NavParams;IJ)Z",at=@At("RETURN"),require=0,remap=false)
    private void opportunityMetadata(CallbackInfoReturnable<Boolean> ci){
        if(playerecho$newMetadataBegan!=0)SharedNavPublicationProbe.newMetadataTime(System.nanoTime()-playerecho$newMetadataBegan);
        SharedNavPublicationProbe.opportunityMetadata(ci.getReturnValue());
    }
    // Same full-corridor timing family; optional API exists only in the next candidate.
    @Inject(method="borrowAfter",at=@At("HEAD"),require=0,remap=false)
    private void beforeAfter(CallbackInfoReturnable<?> ci){SharedNavigationProbe.validationBegin(3);}
    @Inject(method="borrowAfter",at=@At("RETURN"),require=0,remap=false)
    private void afterAfter(CallbackInfoReturnable<?> ci){SharedNavigationProbe.validationEnd(3);}
}
