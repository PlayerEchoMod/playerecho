package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.ReplanTriggerProbe;
import io.github.noncontextual.playerecho.brain.control.nav.*;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets="io.github.noncontextual.playerecho.move.Navigator",remap=false)
public abstract class ReplanConstructionMixin {
    @Shadow @Final private PathFollow follow;
    // 规划字段在 PlanState（arch_split_0806 §2.4 第 3 步）：经 Navigator 的同名测试钩子读
    @Shadow abstract PathSearch search();
    @Shadow abstract PathSearch.Goal goal();
    @Shadow abstract PathSearch.Goal asked();
    @Shadow abstract boolean replan();
    @Shadow abstract int replanWhy();
    @Shadow abstract int lastSearch();
    // 共享路状态在 SharedRouting（§2.4 第 4 步）
    @Shadow abstract int sharedRetryAt();
    @Shadow @Final private int phase;
    @Shadow private static boolean hasEdits(Path path){throw new AssertionError();}
    @Inject(method="startSearch",at=@At(value="INVOKE",target="Lio/github/noncontextual/playerecho/brain/control/nav/PathSearch;<init>(Lio/github/noncontextual/playerecho/brain/control/nav/BlockGrid;Lio/github/noncontextual/playerecho/brain/data/NavParams;IIILio/github/noncontextual/playerecho/brain/control/nav/PathSearch$Goal;ZLio/github/noncontextual/playerecho/brain/control/nav/Moves$Style;)V"),remap=false)
    private void tickSite(McBlockGrid grid, ServerPlayer player, int x, int y, int z, PathSearch.Goal want, LivingEntity target,
                          boolean editOk, boolean exact, Retarget.Action action, Path.Step aheadEnd, boolean partialEnd, int now, CallbackInfo ci){
        ReplanTriggerProbe.before("tick",player,search(),follow,goal(),asked(),replan(),replanWhy(),lastSearch(),now,sharedRetryAt(),phase,follow.path()!=null&&hasEdits(follow.path()));
    }

    @Inject(method="resolve",at=@At(value="INVOKE",target="Lio/github/noncontextual/playerecho/brain/control/nav/PathSearch;<init>(Lio/github/noncontextual/playerecho/brain/control/nav/BlockGrid;Lio/github/noncontextual/playerecho/brain/data/NavParams;IIILio/github/noncontextual/playerecho/brain/control/nav/PathSearch$Goal;ZLio/github/noncontextual/playerecho/brain/control/nav/Moves$Style;)V"),remap=false)
    private void resolveSite(@Coerce Object grid,ServerPlayer player,int x,int y,int z,LivingEntity target,boolean edits,int now,CallbackInfo ci){
        ReplanTriggerProbe.before("resolve",player,search(),follow,goal(),asked(),replan(),replanWhy(),lastSearch(),now,sharedRetryAt(),phase,follow.path()!=null&&hasEdits(follow.path()));
    }

    @Inject(method="trySideRoute",at=@At(value="INVOKE",target="Lio/github/noncontextual/playerecho/brain/control/nav/PathSearch;<init>(Lio/github/noncontextual/playerecho/brain/control/nav/BlockGrid;Lio/github/noncontextual/playerecho/brain/data/NavParams;IIILio/github/noncontextual/playerecho/brain/control/nav/PathSearch$Goal;ZLio/github/noncontextual/playerecho/brain/control/nav/Moves$Style;)V"),remap=false)
    private void sideRouteSite(ServerPlayer player,Path path,int entrance,int hit,int now,CallbackInfo ci){
        ReplanTriggerProbe.before("sideRoute",player,search(),follow,goal(),asked(),replan(),replanWhy(),lastSearch(),now,sharedRetryAt(),phase,follow.path()!=null&&hasEdits(follow.path()));
    }
}
