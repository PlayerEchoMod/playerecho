package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.ResolvePrefixProbe;
import io.github.noncontextual.playerecho.brain.control.nav.*;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=PathFollow.class,remap=false)
public abstract class ResolveFollowObservationMixin {
    @Shadow private Path path;
    @Shadow private int index;
    @Inject(method="set",at=@At("HEAD"),remap=false)
    private void installed(Path incoming,CallbackInfo ci){ResolvePrefixProbe.installed((PathFollow)(Object)this,incoming);}
    @Inject(method="clear",at=@At("HEAD"),remap=false)
    private void cleared(CallbackInfo ci){ResolvePrefixProbe.cleared((PathFollow)(Object)this);}
    @Inject(method="advance",at=@At("RETURN"),remap=false)
    private void observe(BlockGrid grid,NavParams params,PathFollow.Body body,PathFollow.Drive prepared,CallbackInfoReturnable<PathFollow.Drive> ci){
        double x=body.x(), y=body.y(), z=body.z();
        boolean ground=body.grounded(), water=body.water(), collided=body.collided();
        ResolvePrefixProbe.tick((PathFollow)(Object)this,path,index,grid,x,y,z,ground,water,ci.getReturnValue());
        var drive=ci.getReturnValue();
        if(ResolvePrefixProbe.debug()&&drive.climb)
            ModLog.LOG.info("[nav-ladder-drive] index={} pos={},{},{} jump={} forward={} aim={},{},{} next={}",index,x,y,z,drive.jump,drive.forward,drive.aimX,drive.aimY,drive.aimZ,path==null?null:path.get(Math.min(path.size()-1,index+1)));
        if(ResolvePrefixProbe.debug()&&drive.replan)
            ModLog.LOG.info("[nav-drive-replan] why={} index={} pos={},{},{} ground={} water={} collided={} aim={},{},{} action={} complete={} last={}",
                    drive.why,index,x,y,z,ground,water,collided,drive.aimX,drive.aimY,drive.aimZ,drive.action,path!=null&&path.complete(),path==null?null:path.last());
    }
}
