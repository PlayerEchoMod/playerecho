package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.SharedNavPublicationProbe;
import io.github.noncontextual.playerecho.brain.control.nav.*;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets="io.github.noncontextual.playerecho.move.Navigator",remap=false)
public abstract class SharedPublicationNavigatorMixin {
    @Shadow @Final private PathFollow follow;
    // 规划字段在 PlanState（arch_split_0806 §2.4 第 3 步）：经 Navigator 的同名测试钩子读
    @Shadow abstract PathSearch search();
    @Shadow abstract boolean searchWide();
    @Shadow abstract boolean searchEmergency();
    @Shadow abstract int searchFall();
    @Shadow abstract int lastSearch();
    @Shadow abstract int stuckSince();
    @Shadow abstract int giveUpUntil();
    @Shadow abstract PathSearch.Goal goal();
    @Shadow abstract PathSearch.Goal asked();
    @Shadow abstract Vec3 waitPos();
    // 侧路 / 共享路状态在 SideRoute / SharedRouting（§2.4 第 4 步）
    @Shadow abstract boolean sidePending();
    @Shadow abstract int sharedRetryAt();
    @Unique private PathSearch playerecho$pendingBefore;
    @Unique private int playerecho$expandedBefore,playerecho$lastSearchBefore,playerecho$stuckBefore,playerecho$giveUpBefore;
    @Unique private boolean playerecho$hadFollowBefore,playerecho$wasRunningBefore;
    @Unique private Vec3 playerecho$waitBefore;
    @Shadow private String sharedFaction(ServerPlayer player){throw new AssertionError();}
    @Shadow abstract boolean bridging(int now);
    @Inject(method="advanceSearch",at=@At(value="INVOKE",target="Lio/github/noncontextual/playerecho/brain/control/nav/PathSearch;step(I)I"),remap=false)
    private void beforePrivate(McBlockGrid grid, ServerPlayer player, int x, int y, int z, PathSearch.Goal want,
                               LivingEntity target, boolean exact, boolean edits, int now, CallbackInfo ci){
        SharedNavPublicationProbe.privateStep(player,search(),follow,searchWide(),searchFall(),searchEmergency(),sidePending(),bridging(now),target!=null,sharedFaction(player),now,sharedRetryAt());
    }
    @Inject(method="tryInFlightCorridor",at=@At("HEAD"),require=0,remap=false)
    private void opportunityBefore(CallbackInfoReturnable<Boolean> ci){
        PathSearch search=search();
        playerecho$pendingBefore=search;playerecho$expandedBefore=search==null?0:search.expanded();
        playerecho$wasRunningBefore=search!=null&&search.status()==PathSearch.Status.RUNNING;
        playerecho$hadFollowBefore=follow.path()!=null;
        playerecho$lastSearchBefore=lastSearch();playerecho$stuckBefore=stuckSince();playerecho$giveUpBefore=giveUpUntil();playerecho$waitBefore=waitPos();
    }
    @Inject(method="tryInFlightCorridor",at=@At("RETURN"),require=0,remap=false)
    private void opportunity(CallbackInfoReturnable<Boolean> ci){
        boolean adopted=ci.getReturnValue();
        boolean invariant=!adopted||playerecho$pendingBefore!=null&&playerecho$wasRunningBefore&&!playerecho$hadFollowBefore
                &&search()==null&&follow.path()!=null&&!follow.path().complete()
                &&playerecho$pendingBefore.goal().equals(goal())&&playerecho$pendingBefore.goal().equals(asked())
                &&lastSearch()==playerecho$lastSearchBefore&&stuckSince()==playerecho$stuckBefore&&giveUpUntil()==playerecho$giveUpBefore&&waitPos()==playerecho$waitBefore;
        SharedNavPublicationProbe.opportunity(adopted,playerecho$expandedBefore>0,invariant);
    }
}
