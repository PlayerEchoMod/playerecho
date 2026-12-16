package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.GtInput;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.skill.reflex.BlastDefence;
import io.github.noncontextual.playerecho.brain.skill.reflex.MaceDefence;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.SoldierHost;
import java.util.List;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SoldierHost.Soldier.class, remap = false)
abstract class SoldierInputMixin {
    @Shadow @Final private BotUnit u;

    @Inject(method = "write", at = @At(value = "INVOKE", target = "Lio/github/noncontextual/playerecho/unit/SoldierHost$Soldier;observesMace()Z"))
    private void grants(List<Intent> granted, CallbackInfo ci) {
        GtInput.granted(u, granted);
    }

    @ModifyArg(method = "skills", at = @At(value = "INVOKE", target =
            "Lio/github/noncontextual/playerecho/brain/skill/reflex/MaceDefence;<init>(" +
            "Lio/github/noncontextual/playerecho/brain/core/Dist;Ljava/util/function/IntUnaryOperator;" +
            "Lio/github/noncontextual/playerecho/brain/skill/TierTable;Lio/github/noncontextual/playerecho/brain/data/ResolvedProfile;" +
            "Lio/github/noncontextual/playerecho/brain/skill/reflex/MaceDefence$Listener;)V"), index = 4)
    private MaceDefence.Listener maceEvents(MaceDefence.Listener original) {
        return GtInput.maceDefenceLog;
    }

    @ModifyArg(method = "skills", at = @At(value = "INVOKE", target =
            "Lio/github/noncontextual/playerecho/brain/skill/reflex/BlastDefence;<init>(" +
            "Lio/github/noncontextual/playerecho/brain/core/Dist;Ljava/util/function/IntUnaryOperator;" +
            "Lio/github/noncontextual/playerecho/brain/skill/TierTable;Ljava/util/function/Supplier;" +
            "Lio/github/noncontextual/playerecho/brain/skill/reflex/BlastDefence$Listener;)V"), index = 4)
    private BlastDefence.Listener blastEvents(BlastDefence.Listener original) {
        return GtInput.BLAST_LOG;
    }
}
