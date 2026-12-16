package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.ResolvePrefixProbe;
import io.github.noncontextual.playerecho.brain.control.nav.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets="io.github.noncontextual.playerecho.move.Navigator",remap=false)
public abstract class ResolveInstallationMixin {
    // 规划字段在 PlanState（arch_split_0806 §2.4 第 3 步）：经 Navigator 的同名测试钩子读；resolve 采用路径经 PlanState.adopt
    @Shadow abstract PathSearch search();
    @Shadow @Final private PathFollow follow;
    @Unique private PathSearch.Goal playerecho$resolveTask;
    @Unique private boolean playerecho$resolveEdits;
    @Inject(method="resolve",at=@At("HEAD"),remap=false)
    private void begin(CallbackInfo ci){PathSearch search=search();playerecho$resolveTask=search==null?null:search.goal();playerecho$resolveEdits=search!=null&&search.edits();}
    @Inject(method="resolve",at=@At(value="INVOKE",target="Lio/github/noncontextual/playerecho/move/PlanState;adopt(Lio/github/noncontextual/playerecho/brain/control/nav/Path;Lio/github/noncontextual/playerecho/move/PlanState$Source;Lio/github/noncontextual/playerecho/brain/control/nav/PathSearch$Goal;Lio/github/noncontextual/playerecho/brain/control/nav/PathSearch$Goal;I)V"),remap=false)
    private void installing(@Coerce Object grid,ServerPlayer player,int x,int y,int z,LivingEntity target,boolean edits,int now,CallbackInfo ci){
        ResolvePrefixProbe.arm(follow,player,now,playerecho$resolveTask,playerecho$resolveEdits);
    }
}
