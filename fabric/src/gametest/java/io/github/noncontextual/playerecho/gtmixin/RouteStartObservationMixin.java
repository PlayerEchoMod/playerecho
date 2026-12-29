package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.AirEscapeTransitionGameTests;
import io.github.noncontextual.playerecho.brain.SkillClaims;
import io.github.noncontextual.playerecho.brain.SkillGates;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value=SkillGates.class, remap=false)
abstract class RouteStartObservationMixin {
    @Unique private boolean routeResult(String branch, boolean result, SkillClaims.Plan plan) {
        SkillClaims.Decl decl = plan.decl();
        if (AirEscapeTransitionGameTests.tracingMountNeed!=null && decl.id().equals("escape"))
            ModLog.LOG.info("[route-start] need={} id={} {}={}",
                    AirEscapeTransitionGameTests.tracingMountNeed,decl.id(),branch,result);
        return result;
    }
    @ModifyExpressionValue(method="canStart", at=@At(value="INVOKE", target="Lio/github/noncontextual/playerecho/brain/SkillClaims$Plan;running(Lio/github/noncontextual/playerecho/brain/SkillClaims$Facts;)Z"))
    private boolean routeRunning(boolean r,@Local(argsOnly=true) SkillClaims.Plan plan) {return routeResult("running",r,plan);}

    @ModifyExpressionValue(method="canStart", at=@At(value="INVOKE", target="Lio/github/noncontextual/playerecho/brain/SkillGates;held(Lio/github/noncontextual/playerecho/brain/SkillClaims$Decl;)Z"))
    private boolean routeHeld(boolean r,@Local(argsOnly=true) SkillClaims.Plan plan) {return routeResult("held",r,plan);}

    @ModifyExpressionValue(method="canStart", at=@At(value="INVOKE", target="Lio/github/noncontextual/playerecho/brain/SkillClaims$Expr;eval(Lio/github/noncontextual/playerecho/brain/SkillClaims$Facts;)Z"))
    private boolean routeAlways(boolean r,@Local(argsOnly=true) SkillClaims.Plan plan) {return routeResult("always",r,plan);}

    @ModifyExpressionValue(method="canStart", at=@At(value="INVOKE", target="Lio/github/noncontextual/playerecho/brain/SkillClaims$Plan;derived(Lio/github/noncontextual/playerecho/brain/SkillClaims$Facts;Ljava/util/Set;)Z"))
    private boolean routeDerived(boolean r,@Local(argsOnly=true) SkillClaims.Plan plan) {return routeResult("derived",r,plan);}
}
