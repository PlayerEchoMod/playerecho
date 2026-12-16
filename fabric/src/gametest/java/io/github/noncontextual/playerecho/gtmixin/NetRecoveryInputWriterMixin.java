package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.NetRecoveryFlightProbe;
import io.github.noncontextual.playerecho.brain.core.Intent;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observe actual resolved body owners after the production InputWriter; no synthetic grant or ACK. */
@Mixin(targets="io.github.noncontextual.playerecho.input.InputWriter",remap=false)
public abstract class NetRecoveryInputWriterMixin {
    @Inject(method="write",at=@At("RETURN"),remap=false)
    private static void afterWrite(ServerPlayer actor,@Coerce Object input,List<Intent> granted,Map<?,?> actions,CallbackInfo ci){
        NetRecoveryFlightProbe.inputsWritten(actor,granted);
    }
}
