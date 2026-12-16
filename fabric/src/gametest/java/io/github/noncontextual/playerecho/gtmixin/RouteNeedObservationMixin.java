package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.AirEscapeTransitionGameTests;
import io.github.noncontextual.playerecho.brain.Brain;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import java.util.List;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=Brain.class, remap=false)
abstract class RouteNeedObservationMixin {
    @Shadow Snapshot snap;
    @Shadow @Final private List<SkillRun> runs;
    @Unique private Need tracedNeed;

    @Inject(method="infeasible", at=@At("HEAD"))
    private void routeBegin(Need n, CallbackInfoReturnable<String> ci) {
        tracedNeed = AirEscapeTransitionGameTests.traceMounts(snap) && (n==Need.AVOID || n==Need.HEAL) ? n : null;
        AirEscapeTransitionGameTests.tracingMountNeed=tracedNeed;
    }

    @Inject(method="infeasible", at=@At("RETURN"))
    private void routeEnd(Need n, CallbackInfoReturnable<String> ci) {
        tracedNeed = null;
        AirEscapeTransitionGameTests.tracingMountNeed=null;
    }

    @ModifyExpressionValue(method="infeasible", at=@At(value="INVOKE", target="Ljava/util/function/BooleanSupplier;getAsBoolean()Z"))
    private boolean routeMountGate(boolean result, @Local(ordinal=0) int mount) {
        if(tracedNeed!=null) ModLog.LOG.info("[route-mount] snap={} need={} mount={} gate={}",snap.tick,tracedNeed,runs.get(mount).skill.id(),result);
        return result;
    }

    @ModifyExpressionValue(method="infeasible", at=@At(value="INVOKE", target="Lio/github/noncontextual/playerecho/brain/CandidateSets;viable(Lio/github/noncontextual/playerecho/brain/skill/Skill;Lio/github/noncontextual/playerecho/brain/core/Need;Lio/github/noncontextual/playerecho/brain/data/HabitView;JLjava/util/function/BooleanSupplier;)Z"))
    private boolean routeCandidate(boolean result, @Local Skill candidate) {
        if(tracedNeed!=null) ModLog.LOG.info("[route-mount] snap={} need={} candidate={} viable={}",snap.tick,tracedNeed,candidate.id(),result);
        return result;
    }

    @ModifyExpressionValue(method="offerWhy", at=@At(value="INVOKE", target="Lio/github/noncontextual/playerecho/brain/skill/Skill;feasible(Lio/github/noncontextual/playerecho/brain/skill/SkillContext;Lio/github/noncontextual/playerecho/brain/core/Need;)Z"))
    private boolean routeSkill(boolean result, @Local(argsOnly=true) Skill candidate) {
        if(tracedNeed!=null) ModLog.LOG.info("[route-mount] snap={} need={} candidate={} skillFeasible={}",snap.tick,tracedNeed,candidate.id(),result);
        return result;
    }
}
