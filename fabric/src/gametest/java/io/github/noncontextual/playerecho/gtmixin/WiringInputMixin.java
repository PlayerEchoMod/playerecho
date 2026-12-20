package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.GtInput;
import io.github.noncontextual.playerecho.brain.skill.reflex.BlastDefence;
import io.github.noncontextual.playerecho.brain.skill.reflex.MaceDefence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(targets = "io.github.noncontextual.playerecho.unit.SkillWiring", remap = false)
abstract class WiringInputMixin {
    @ModifyArg(method = "mounts", at = @At(value = "INVOKE", target =
            "Lio/github/noncontextual/playerecho/brain/skill/reflex/MaceDefence;<init>(" +
            "Lio/github/noncontextual/playerecho/brain/core/Dist;Ljava/util/function/IntUnaryOperator;" +
            "Lio/github/noncontextual/playerecho/brain/skill/TierTable;Lio/github/noncontextual/playerecho/brain/data/ResolvedProfile;" +
            "Lio/github/noncontextual/playerecho/brain/skill/reflex/MaceDefence$Listener;)V"), index = 4)
    private MaceDefence.Listener maceEvents(MaceDefence.Listener original) {
        return GtInput.maceDefenceLog;
    }

    @ModifyArg(method = "mounts", at = @At(value = "INVOKE", target =
            "Lio/github/noncontextual/playerecho/brain/skill/reflex/BlastDefence;<init>(" +
            "Lio/github/noncontextual/playerecho/brain/core/Dist;Ljava/util/function/IntUnaryOperator;" +
            "Lio/github/noncontextual/playerecho/brain/skill/TierTable;Ljava/util/function/Supplier;" +
            "Lio/github/noncontextual/playerecho/brain/skill/reflex/BlastDefence$Listener;)V"), index = 4)
    private BlastDefence.Listener blastEvents(BlastDefence.Listener original) {
        return GtInput.BLAST_LOG;
    }
}
