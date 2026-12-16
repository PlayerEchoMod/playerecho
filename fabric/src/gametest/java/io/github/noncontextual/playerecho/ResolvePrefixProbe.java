package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.control.nav.*;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;

/** First-follow-tick diagnostics only: no route replacement, Moves expansion, search or budget change. */
public final class ResolvePrefixProbe {
    public static boolean debug(){return InputSession.debug;}
    private record Arm(ServerPlayer player,Object world,int at,PathSearch.Goal task,boolean edits) {}
    private record Install(Arm arm,Path path) {}
    private static final class State {
        final IdentityHashMap<PathFollow,Arm> arms=new IdentityHashMap<>();
        final IdentityHashMap<PathFollow,Install> installed=new IdentityHashMap<>();
        final IdentityHashMap<PathFollow,Boolean> resolveOrigins=new IdentityHashMap<>();
        final ArrayList<String> examples=new ArrayList<>();
        long installs,firstTicks,firstWhy1,laterResolveWhy1,otherWhy1,clearedBefore,replacedBefore,dropped,identityMismatch;
        long groundedNoEdit,tooLong,worldMismatch,exactLaterNode,kindSteps,metadataSteps,freshSupportChecks,freshSupportWallNs,freshSupportedPotential,unsupportedGrid;
    }
    private static final LinkedHashMap<SharedNavPublicationProbe.Funnel,State> STATES=new LinkedHashMap<>();
    private ResolvePrefixProbe() {}
    private static State active(){
        var w=SharedNavigationProbe.active;if(w==null)return null;
        var s=STATES.computeIfAbsent(w.publications,k->new State());if(STATES.size()>4)STATES.remove(STATES.keySet().iterator().next());return s;
    }
    public static void arm(PathFollow follow,ServerPlayer player,int now,PathSearch.Goal task,boolean edits){
        var s=active();if(s==null)return;
        if(s.arms.size()>=128&&!s.arms.containsKey(follow)){s.arms.clear();s.dropped++;}
        s.arms.put(follow,new Arm(player,player.level(),now,task,edits));
    }
    public static void installed(PathFollow follow,Path path){
        var s=active();if(s==null)return;
        if(s.installed.remove(follow)!=null)s.replacedBefore++;
        var arm=s.arms.remove(follow);
        if(arm==null||path==null){s.resolveOrigins.remove(follow);return;}
        if(s.installed.size()>=128||s.resolveOrigins.size()>=128){s.installed.clear();s.resolveOrigins.clear();s.dropped++;}
        s.installed.put(follow,new Install(arm,path));s.resolveOrigins.put(follow,true);s.installs++;
    }
    public static void cleared(PathFollow follow){
        var s=active();if(s==null)return;if(s.installed.remove(follow)!=null)s.clearedBefore++;
        s.arms.remove(follow);s.resolveOrigins.remove(follow);
    }
    private static boolean plain(State state,Path path){
        for(var step:path.steps()){state.kindSteps++;if(step==null||step.kind()==null||step.edits()!=null&&step.edits().length!=0
                ||step.kind()!=Moves.Kind.START&&step.kind()!=Moves.Kind.WALK&&step.kind()!=Moves.Kind.ASCEND&&step.kind()!=Moves.Kind.DESCEND&&step.kind()!=Moves.Kind.CLIMB)return false;}
        return true;
    }
    public static void tick(PathFollow follow,Path current,int index,BlockGrid grid,double x,double y,double z,boolean ground,boolean water,PathFollow.Drive drive){
        var s=active();if(s==null)return;var install=s.installed.remove(follow);
        boolean why1=drive.replan&&drive.why==1;
        if(install==null){if(why1){if(s.resolveOrigins.containsKey(follow))s.laterResolveWhy1++;else s.otherWhy1++;}return;}
        s.firstTicks++;
        if(install.path!=current){s.identityMismatch++;return;}
        if(!why1)return;s.firstWhy1++;
        if(current.size()>4096){s.tooLong++;return;}
        if(!ground||water||install.arm.edits||!plain(s,current))return;s.groundedNoEdit++;
        if(install.arm.player.level()!=install.arm.world){s.worldMismatch++;return;}
        int cx=Mth.floor(x),cy=Mth.floor(y+.01),cz=Mth.floor(z),join=-1;
        for(int i=index+1;i<current.size();i++){
            s.metadataSteps++;var step=current.get(i);if(step.x()==cx&&step.y()==cy&&step.z()==cz){join=i;break;}
        }
        if(join<0)return;s.exactLaterNode++;
        if(!(grid instanceof McBlockGrid fresh)){s.unsupportedGrid++;return;}
        if(s.freshSupportChecks>=128){s.dropped++;return;}
        s.freshSupportChecks++;long began=System.nanoTime();
        boolean supported=fresh.freshCells(()->Moves.standable(fresh,cx,cy,cz)&&!fresh.terminal(cx,cy,cz));
        s.freshSupportWallNs+=System.nanoTime()-began;
        if(supported)s.freshSupportedPotential++;
        if(s.examples.size()<32)s.examples.add("actor="+install.arm.player.getName().getString()+" installedAt="+install.arm.at+" task="+install.arm.task+" oldStart="+current.get(0)
                +" actualCell="+cx+","+cy+","+cz+" followIndex="+index+" exactSuffixIndex="+join+" nodes="+current.size()+" complete="+current.complete()+" freshSupported="+supported);
    }
    static void report(String tag,SharedNavPublicationProbe.Funnel key){
        var s=STATES.get(key);if(s==null)return;
        SoldierGameTests.log("AC-NAV-RESOLVE-PREFIX %s resolveInstalls=%d firstFollowTicks=%d firstTickWhy1=%d laterResolveWhy1=%d otherOriginWhy1=%d clearedBeforeFirst=%d replacedBeforeFirst=%d pendingFirst=%d identityMismatch=%d groundedPlainFirstWhy1=%d exactLaterNodes=%d kindStepsVisited=%d metadataStepsVisited=%d freshSupportChecks=%d freshSupportWallNs=%d freshSupportedSuffixPotentials=%d over4096Skipped=%d worldMismatch=%d unsupportedGrid=%d dropped=%d; fresh support plus exact node only, whole suffix Moves not validated and no adoption attempted",tag,
                s.installs,s.firstTicks,s.firstWhy1,s.laterResolveWhy1,s.otherWhy1,s.clearedBefore,s.replacedBefore,s.installed.size(),s.identityMismatch,s.groundedNoEdit,s.exactLaterNode,s.kindSteps,s.metadataSteps,s.freshSupportChecks,s.freshSupportWallNs,s.freshSupportedPotential,s.tooLong,s.worldMismatch,s.unsupportedGrid,s.dropped);
        for(var row:s.examples)SoldierGameTests.log("AC-NAV-RESOLVE-PREFIX %s event=%s",tag,row);
    }
}
