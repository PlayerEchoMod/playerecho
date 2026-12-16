package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.SharedNavigationProbe;
import io.github.noncontextual.playerecho.ReplanTriggerProbe;
import io.github.noncontextual.playerecho.SharedNavPublicationProbe;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=PathSearch.class,remap=false)
public abstract class PathSearchObservationMixin {
    @Unique private int playerecho$stage;
    @Unique private boolean playerecho$ended;
    @Inject(method="<init>(Lio/github/noncontextual/playerecho/brain/control/nav/BlockGrid;Lio/github/noncontextual/playerecho/brain/data/NavParams;IIILio/github/noncontextual/playerecho/brain/control/nav/PathSearch$Goal;ZLio/github/noncontextual/playerecho/brain/control/nav/Moves$Style;)V",at=@At("RETURN"),remap=false)
    private void created(BlockGrid grid,NavParams params,int x,int y,int z,PathSearch.Goal goal,boolean edits,Moves.Style style,org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        var normal=io.github.noncontextual.playerecho.brain.data.NullTuning.get().nav;
        playerecho$stage=edits?3:params.maxFall()>normal.maxFall()?2:params.searchNodes()>normal.searchNodes()||params.marginXZ()>normal.marginXZ()?1:0;
        SharedNavigationProbe.stageCreated(playerecho$stage);
        SharedNavigationProbe.query(x,z,goal.x(),goal.z(),style.seed());
        ReplanTriggerProbe.constructed(params,x,y,z,goal,edits,style);
    }
    @Unique private long playerecho$stepBegan;
    @Inject(method="step",at=@At("HEAD"),remap=false)
    private void before(CallbackInfoReturnable<Integer> ci){playerecho$stepBegan=SharedNavigationProbe.active==null?0:System.nanoTime();}
    @Inject(method="step",at=@At("RETURN"),remap=false)
    private void after(CallbackInfoReturnable<Integer> ci){
        if(playerecho$stepBegan==0)return;
        long nanos=System.nanoTime()-playerecho$stepBegan;
        SharedNavigationProbe.privateSearch(ci.getReturnValue(),nanos);
        var status=((PathSearch)(Object)this).status();
        int ended=!playerecho$ended&&status!=PathSearch.Status.RUNNING?status.ordinal():-1;
        SharedNavigationProbe.stageStep(playerecho$stage,ci.getReturnValue(),nanos,ended);
        if(ended>=0)playerecho$ended=true;
    }
    @Unique private long playerecho$pathBegan;
    @Inject(method="path",at=@At("HEAD"),remap=false)
    private void beforePath(CallbackInfoReturnable<Path> ci){playerecho$pathBegan=SharedNavigationProbe.active==null?0:System.nanoTime();}
    @Inject(method="path",at=@At("RETURN"),remap=false)
    private void afterPath(CallbackInfoReturnable<Path> ci){if(playerecho$pathBegan!=0)SharedNavPublicationProbe.pathBuilt(System.nanoTime()-playerecho$pathBegan,ci.getReturnValue().size());}
}
