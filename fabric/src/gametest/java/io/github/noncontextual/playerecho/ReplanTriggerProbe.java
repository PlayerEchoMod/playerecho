package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.brain.control.nav.*;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import net.minecraft.server.level.ServerPlayer;

/** Records real constructor sites/results. Does not plan, defer, invalidate, clear or change any navigation result. */
public final class ReplanTriggerProbe {
    private record Before(SharedNavPublicationProbe.Funnel owner,String stage,String actor,String world,PathSearch.Goal oldGoal,
                          PathSearch.Goal pendingGoal,int pendingExpanded,boolean replan,int why,boolean hasFollow,boolean complete,
                          boolean edited,Path.Step end,int remaining,int sincePlan,int now,int retryRemaining,int phase,int seq,String anchor) {}
    private static final class Actor {
        PathSearch.Goal goal;NavParams params;Moves.Style style;String world;int x,y,z,seq;boolean edits;
    }
    private static final class State {
        final long[] triggers=new long[10],phaseBuckets=new long[10],safetyWhy=new long[5];
        final LinkedHashMap<String,Actor> actors=new LinkedHashMap<>();
        final ArrayList<String> examples=new ArrayList<>();
        long constructions,unknownSites,overwrittenContext,sameInputQueries,sameCommandSequence,strictChanges,smallGoalShift,endpointStillAccepts;
        long pendingReplacementExpanded;
    }
    private static final LinkedHashMap<SharedNavPublicationProbe.Funnel,State> STATES=new LinkedHashMap<>();
    private static Before pending;
    private ReplanTriggerProbe() {}
    private static State state(SharedNavPublicationProbe.Funnel key){
        var s=STATES.computeIfAbsent(key,k->new State());if(STATES.size()>4)STATES.remove(STATES.keySet().iterator().next());return s;
    }
    public static void before(String stage,ServerPlayer player,PathSearch search,PathFollow follow,PathSearch.Goal goal,PathSearch.Goal asked,
                              boolean replan,int why,int lastSearch,int now,int retryAt,int phase,boolean edited){
        var work=SharedNavigationProbe.active;if(work==null){pending=null;return;}
        var s=state(work.publications);if(pending!=null)s.overwrittenContext++;
        var unit=NullArmy.unitOf(player);var view=unit==null?null:BrainProbe.of(unit).legacy("view",io.github.noncontextual.playerecho.brain.core.OrderView.class);
        var path=follow.path();
        pending=new Before(work.publications,stage,player.getUUID().toString(),WorldScope.id(player),asked!=null?asked:goal,
                search==null?null:search.goal(),search==null?0:search.expanded(),replan,why,path!=null,path!=null&&path.complete(),edited,
                path==null?null:path.last(),follow.remaining(),(int)Math.min(Integer.MAX_VALUE,(long)now-lastSearch),now,(int)Math.min(Integer.MAX_VALUE,Math.max(0L,(long)retryAt-now)),phase,
                view==null?-1:view.seq(),view==null?"-":view.anchor().name());
    }
    public static void constructed(NavParams params,int x,int y,int z,PathSearch.Goal goal,boolean edits,Moves.Style style){
        var b=pending;pending=null;var work=SharedNavigationProbe.active;if(work==null)return;
        var s=state(work.publications);s.constructions++;
        if(b==null||b.owner!=work.publications){s.unknownSites++;return;}
        int cause;
        if(b.stage.equals("resolve"))cause=8;
        else if(b.stage.equals("sideRoute"))cause=9;
        else if(b.pendingGoal!=null){cause=4;s.pendingReplacementExpanded+=b.pendingExpanded;}
        else if(b.replan)cause=b.why>=1&&b.why<=4?1:b.why==5?5:b.why==6?6:7;
        else if(!b.hasFollow)cause=0;
        else if(!b.complete&&b.remaining<=3)cause=2;
        else cause=3;
        if(cause==1&&b.why>=1&&b.why<=4)s.safetyWhy[b.why]++;
        s.triggers[cause]++;s.phaseBuckets[Math.floorMod(b.now,10)]++;
        var previous=s.actors.get(b.actor);boolean sameSeq=previous!=null&&previous.seq==b.seq;
        if(sameSeq)s.sameCommandSequence++;
        boolean sameInput=previous!=null&&previous.world.equals(b.world)&&previous.x==x&&previous.y==y&&previous.z==z
                &&previous.goal.equals(goal)&&previous.params.equals(params)&&previous.style.equals(style)&&previous.edits==edits;
        if(sameInput)s.sameInputQueries++;
        double delta=b.oldGoal==null?Double.NaN:Math.pow((double)goal.x()-b.oldGoal.x(),2)+Math.pow((double)goal.y()-b.oldGoal.y(),2)+Math.pow((double)goal.z()-b.oldGoal.z(),2);
        boolean strictChanged=b.oldGoal!=null&&goal.strict()!=b.oldGoal.strict();if(strictChanged)s.strictChanges++;
        if(b.oldGoal!=null&&!strictChanged&&delta<=4)s.smallGoalShift++;
        boolean endpoint=cause==3&&b.oldGoal!=null&&!edits&&!b.edited&&b.complete&&b.end!=null&&!strictChanged&&goal.reached(b.end.x(),b.end.y(),b.end.z());
        if(endpoint)s.endpointStillAccepts++;
        if(s.examples.size()<64)s.examples.add("t="+b.now+" actor="+b.actor+" stage="+b.stage+" cause="+cause+" why="+b.why+" old="+b.oldGoal+" next="+goal+" deltaSq="+delta+" strictChanged="+strictChanged
                +" seq="+b.seq+" anchor="+b.anchor+" sameSeq="+sameSeq+" sameInput="+sameInput+" sincePlan="+b.sincePlan+" remaining="+b.remaining+" pendingExpanded="+b.pendingExpanded+" oldEndAlreadyAccepts="+endpoint+" retryRemaining="+b.retryRemaining+" directPhase="+b.phase);
        var actor=new Actor();actor.goal=goal;actor.params=params;actor.style=style;actor.world=b.world;actor.x=x;actor.y=y;actor.z=z;actor.seq=b.seq;actor.edits=edits;
        s.actors.put(b.actor,actor);if(s.actors.size()>128)s.actors.remove(s.actors.keySet().iterator().next());
    }
    static void report(String tag,SharedNavPublicationProbe.Funnel key){
        var s=STATES.get(key);if(s==null)return;
        SoldierGameTests.log("AC-NAV-REPLAN %s actualConstructions=%d unknownConstructorSites=%d overwrittenContext=%d sameQueryInputs=%d sameCommandSequence=%d strictChanges=%d withinTwoBlockGoalShift=%d movedOldEndpointStillAccepts=%d discardedPendingExpanded=%d; same declared inputs do not prove unchanged world/material/reservations or waste",tag,
                s.constructions,s.unknownSites,s.overwrittenContext,s.sameInputQueries,s.sameCommandSequence,s.strictChanges,s.smallGoalShift,s.endpointStillAccepts,s.pendingReplacementExpanded);
        String[] safety={"-","deviation","invalidNextEdge","actionWatchdog","noApproachProgress"};
        for(int i=1;i<=4;i++)SoldierGameTests.log("AC-NAV-REPLAN-SAFETY %s why=%d label=%s actualConstructions=%d",tag,i,safety[i],s.safetyWhy[i]);
        String[] causes={"noRoute","safetyDeviationWatchdog","partialPrefetch","movedWithFollow","replaceRunningMoved","partialActuallyEnded","completeEndedOffTarget","otherReplan","resolveFallback","sideRoute"};
        for(int i=0;i<causes.length;i++)SoldierGameTests.log("AC-NAV-REPLAN %s cause=%s count=%d",tag,causes[i],s.triggers[i]);
        SoldierGameTests.log("AC-NAV-REPLAN %s constructionTickModulo10=%s",tag,java.util.Arrays.toString(s.phaseBuckets));
        for(var example:s.examples)SoldierGameTests.log("AC-NAV-REPLAN %s event=%s",tag,example);
    }
}
