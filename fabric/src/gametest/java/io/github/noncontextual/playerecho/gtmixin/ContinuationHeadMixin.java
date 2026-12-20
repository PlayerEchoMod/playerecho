package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.ContinuationHeadProbe;
import io.github.noncontextual.playerecho.brain.control.InventoryScreen;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observes the actual input gates; never changes their answer or actor physics. */
@Mixin(targets="io.github.noncontextual.playerecho.input.InputTick",remap=false)
public abstract class ContinuationHeadMixin {
    @Inject(method="head",at=@At("HEAD"),remap=false)
    private static void before(ServerPlayer p,@Coerce Object input,CallbackInfo ci){ContinuationHeadProbe.begin(p);}
    @Redirect(method="applyHeadMovement",at=@At(value="INVOKE",target="Lio/github/noncontextual/playerecho/brain/control/InventoryScreen;looks(Lio/github/noncontextual/playerecho/brain/control/InventoryScreen$Phase;)Z"),remap=false)
    private static boolean looks(InventoryScreen.Phase phase, ServerPlayer p, @Coerce Object input, int now, InventoryScreen.Phase headPhase) {
        boolean allowed = InventoryScreen.looks(phase);
        ContinuationHeadProbe.looks(p, allowed);
        return allowed;
    }

    @Redirect(method="applyHeadActions",at=@At(value="INVOKE",target="Lio/github/noncontextual/playerecho/brain/control/InventoryScreen;moves(Lio/github/noncontextual/playerecho/brain/control/InventoryScreen$Phase;)Z"),remap=false)
    private static boolean actionMoves(InventoryScreen.Phase phase, ServerPlayer p, @Coerce Object input, int now) {
        return observeMoves(phase, p);
    }

    @Redirect(method="applyHeadMovement",at=@At(value="INVOKE",target="Lio/github/noncontextual/playerecho/brain/control/InventoryScreen;moves(Lio/github/noncontextual/playerecho/brain/control/InventoryScreen$Phase;)Z"),remap=false)
    private static boolean moves(InventoryScreen.Phase phase, ServerPlayer p, @Coerce Object input, int now, InventoryScreen.Phase headPhase) {
        return observeMoves(phase, p);
    }

    @Unique
    private static boolean observeMoves(InventoryScreen.Phase phase, ServerPlayer p) {
        boolean allowed = InventoryScreen.moves(phase);
        ContinuationHeadProbe.moves(p, allowed);
        return allowed;
    }

    @Inject(method="head",at=@At("RETURN"),remap=false)
    private static void after(ServerPlayer p,@Coerce Object input,CallbackInfo ci){ContinuationHeadProbe.finish(p,input);}
}
