package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.RawCollisionProbe;
import io.github.noncontextual.playerecho.brain.control.nav.*;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=Moves.class,remap=false)
public abstract class MovesKernelObservationMixin {
    @Inject(method="expand(Lio/github/noncontextual/playerecho/brain/control/nav/BlockGrid;Lio/github/noncontextual/playerecho/brain/data/NavParams;IIIZZJLio/github/noncontextual/playerecho/brain/control/nav/Moves$Style;Lio/github/noncontextual/playerecho/brain/control/nav/Moves$Sink;)V",at=@At("HEAD"),remap=false)
    private static void begin(BlockGrid grid,NavParams params,int x,int y,int z,boolean edits,boolean placed,long dug,Moves.Style style,Moves.Sink sink,CallbackInfo ci){RawCollisionProbe.movesBegin(edits);}
    @Inject(method="expand(Lio/github/noncontextual/playerecho/brain/control/nav/BlockGrid;Lio/github/noncontextual/playerecho/brain/data/NavParams;IIIZZJLio/github/noncontextual/playerecho/brain/control/nav/Moves$Style;Lio/github/noncontextual/playerecho/brain/control/nav/Moves$Sink;)V",at=@At("RETURN"),remap=false)
    private static void end(BlockGrid grid,NavParams params,int x,int y,int z,boolean edits,boolean placed,long dug,Moves.Style style,Moves.Sink sink,CallbackInfo ci){RawCollisionProbe.movesEnd();}
}
