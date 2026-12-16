package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.control.nav.*;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import net.minecraft.server.level.ServerPlayer;

/** Diagnostic metadata ledger only. Does not call Moves, a search, a cache borrow, a grant or a world-cell query. */
public final class SharedNavPublicationProbe {
    private record Entry(String world,String faction,String owner,Path prefix,PathSearch.Goal goal,int at,long generation) {}
    private static final class Actor {long generation=-1;}
    public static final class Funnel {
        final LinkedHashMap<String,Entry> entries=new LinkedHashMap<>();
        final LinkedHashMap<String,Actor> actors=new LinkedHashMap<>();
        final ArrayList<String> examples=new ArrayList<>();
        final long[] actualReasons=new long[7],runningReasons=new long[7];
        long generation,corridorOffers,corridorAccepted,strictOffers,strictAccepted,actualRequests,actualMatches,predictionDisagreements;
        long newPublicationMetadataWallNanos;
        long actualMetadataWallNanos,corridorOfferWallNanos,strictOfferWallNanos,pathBuildWallNanos,pathBuildCalls,pathReturnedNodes;
        long opportunityCalls,opportunityAdoptions,opportunityMetadataCalls,opportunityMetadataMatches;
        long opportunityProgressAdoptions,opportunityInvariantViolations;
        long privateStepSnapshots,privateProgressSnapshots,contextRejected,samePublicationSkipped,runningScans,runningPotentialMatches;
        int firstPublication=-1,firstPrivate=-1,lastNow=Integer.MIN_VALUE;
    }
    private SharedNavPublicationProbe() {}
    private static Funnel active(){return SharedNavigationProbe.active==null?null:SharedNavigationProbe.active.publications;}
    private static void example(Funnel f,String value){if(f.examples.size()<48)f.examples.add(value);}
    private static void expire(Funnel f,int now){
        if(now<f.lastNow)f.entries.clear();
        f.entries.values().removeIf(e->(long)now-e.at>=200);f.lastNow=now;
    }
    public static void published(String world,String faction,String owner,Path path,PathSearch.Goal goal,int now,boolean accepted){
        var f=active();if(f==null)return;f.corridorOffers++;if(!accepted)return;
        expire(f,now);f.corridorAccepted++;f.generation++;
        if(f.firstPublication<0)f.firstPublication=now;
        var prefix=new Path(java.util.List.copyOf(path.steps().subList(0,Math.min(64,path.size()))),false);
        f.entries.remove(owner);f.entries.put(owner,new Entry(world,faction,owner,prefix,goal,now,f.generation));
        if(f.entries.size()>64)f.entries.remove(f.entries.keySet().iterator().next());
        example(f,"published t="+now+" generation="+f.generation+" owner="+owner+" goal="+goal+" sourceNodes="+path.size()+" prefixEnd="+prefix.last());
    }
    public static void strictPublished(String owner,PathSearch.Goal goal,int now,boolean accepted){
        var f=active();if(f==null)return;f.strictOffers++;if(accepted)f.strictAccepted++;
        if(accepted)example(f,"strictPublished t="+now+" owner="+owner+" goal="+goal);
    }
    public static void cleared(){var f=active();if(f!=null){f.entries.clear();f.generation++;}}
    // Metadata-only post-call classification. Cross-check every actual hasCandidate result for ledger drift.
    // Reasons: near query, empty/expired cache, owner/world/faction, source goal, endpoint/progress, exact entry, match.
    private static int classify(Funnel f,String world,String faction,String requester,int x,int y,int z,PathSearch.Goal goal,double progressMin,int now,long afterGeneration){
        expire(f,now);
        double distance=Math.hypot((double)goal.x()-x,(double)goal.z()-z);
        if(distance<=2*PathSearch.SEGMENT)return 0;
        int reason=1;
        for(var e:f.entries.values()){
            if(e.generation<=afterGeneration)continue;
            reason=Math.max(reason,2);
            if(e.owner.equals(requester)||!e.world.equals(world)||!e.faction.equals(faction))continue;
            reason=Math.max(reason,3);
            if(e.goal.y()!=goal.y()||Math.hypot((double)e.goal.x()-goal.x(),(double)e.goal.z()-goal.z())>8)continue;
            reason=Math.max(reason,4);var end=e.prefix.last();
            if(goal.reached(end.x(),end.y(),end.z())||distance-Math.hypot((double)goal.x()-end.x(),(double)goal.z()-end.z())<Math.max(16,progressMin))continue;
            reason=Math.max(reason,5);
            for(int i=e.prefix.size()-2;i>=0;i--){var s=e.prefix.get(i);if(s.x()==x&&s.y()==y&&s.z()==z)return 6;}
        }
        return reason;
    }
    public static void actualRequest(String world,String faction,String requester,int x,int y,int z,PathSearch.Goal goal,NavParams params,int now,boolean actualMatch){
        var f=active();if(f==null)return;f.actualRequests++;if(actualMatch)f.actualMatches++;
        int reason=classify(f,world,faction,requester,x,y,z,goal,params.progressMin(),now,Long.MIN_VALUE);f.actualReasons[reason]++;
        if((reason==6)!=actualMatch)f.predictionDisagreements++;
        example(f,"actualRequest t="+now+" generation="+f.generation+" requester="+requester+" at="+x+","+y+","+z+" goal="+goal+" reason="+reason+" actualMatch="+actualMatch);
    }
    public static void privateStep(ServerPlayer player,PathSearch search,PathFollow follow,boolean wide,int fall,boolean emergency,boolean side,boolean bridging,boolean combat,String faction,int now,int retryAt){
        var f=active();if(f==null||search==null)return;f.privateStepSnapshots++;
        if(f.firstPrivate<0)f.firstPrivate=now;
        if(search.expanded()>0)f.privateProgressSnapshots++;
        if(search.status()!=PathSearch.Status.RUNNING||search.edits()||follow.path()!=null||wide||fall!=0||emergency||side||bridging||combat||!player.onGround()||faction==null){f.contextRejected++;return;}
        String owner=player.getUUID().toString();var actor=f.actors.computeIfAbsent(owner,k->new Actor());
        if(f.actors.size()>128)f.actors.remove(f.actors.keySet().iterator().next());
        if(actor.generation==f.generation){f.samePublicationSkipped++;return;}
        long previous=actor.generation;actor.generation=f.generation;f.runningScans++;
        var at=player.blockPosition();
        int reason=classify(f,WorldScope.id(player),faction,owner,at.getX(),at.getY(),at.getZ(),search.goal(),io.github.noncontextual.playerecho.brain.data.NullTuning.get().nav.progressMin(),now,previous);
        f.runningReasons[reason]++;
        if(reason==6){f.runningPotentialMatches++;example(f,"runningPotential t="+now+" generation="+f.generation+" owner="+owner+" privateExpanded="+search.expanded()+" at="+at+" goal="+search.goal()+" retryRemaining="+Math.max(0,retryAt-now));}
    }
    public static void newMetadataTime(long nanos){var f=active();if(f!=null)f.newPublicationMetadataWallNanos+=nanos;}
    public static void metadataTime(long nanos){var f=active();if(f!=null)f.actualMetadataWallNanos+=nanos;}
    public static void corridorOfferTime(long nanos){var f=active();if(f!=null)f.corridorOfferWallNanos+=nanos;}
    public static void strictOfferTime(long nanos){var f=active();if(f!=null)f.strictOfferWallNanos+=nanos;}
    public static void pathBuilt(long nanos,int nodes){var f=active();if(f!=null){f.pathBuildWallNanos+=nanos;f.pathBuildCalls++;f.pathReturnedNodes+=nodes;}}
    public static void opportunityMetadata(boolean match){var f=active();if(f!=null){f.opportunityMetadataCalls++;if(match)f.opportunityMetadataMatches++;}}
    public static void opportunity(boolean adopted,boolean progressed,boolean invariant){
        var f=active();if(f==null)return;f.opportunityCalls++;
        if(adopted){f.opportunityAdoptions++;if(progressed)f.opportunityProgressAdoptions++;if(!invariant)f.opportunityInvariantViolations++;}
    }
    static void report(String tag,Funnel f){
        ReplanTriggerProbe.report(tag,f);
        ResolvePrefixProbe.report(tag,f);
        RawCollisionProbe.report(tag,f);
        SoldierGameTests.log("AC-NAV-METADATA-COST %s actualMetadataWallNs=%d newPublicationMetadataWallNs=%d corridorOfferWallNs=%d strictOfferWallNs=%d pathBuildWallNs=%d pathBuildCalls=%d pathReturnedNodes=%d; wall intervals and actual returned-node allocation proxy, not alloc bytes or thread CPU",tag,f.actualMetadataWallNanos,f.newPublicationMetadataWallNanos,f.corridorOfferWallNanos,f.strictOfferWallNanos,f.pathBuildWallNanos,f.pathBuildCalls,f.pathReturnedNodes);
        SoldierGameTests.log("AC-NAV-OPPORTUNITY %s helperCalls=%d actualAdoptions=%d newPublicationMetadataCalls=%d newPublicationMetadataMatches=%d adoptionsAfterPrivateProgress=%d invariantViolations=%d",tag,f.opportunityCalls,f.opportunityAdoptions,f.opportunityMetadataCalls,f.opportunityMetadataMatches,f.opportunityProgressAdoptions,f.opportunityInvariantViolations);
        SoldierGameTests.log("AC-NAV-PUBLICATION %s corridorOfferCalls=%d corridorAccepted=%d strictOfferCalls=%d strictAccepted=%d actualRequests=%d actualMatches=%d ledgerDisagreements=%d privateStepSnapshots=%d privateProgressSnapshots=%d contextRejected=%d unchangedPublicationSkipped=%d runningMetadataScans=%d runningPotentialMatches=%d firstPrivateServerTick=%d firstPublicationServerTick=%d; diagnostic metadata ledger, potential is not validation/adoption",tag,
                f.corridorOffers,f.corridorAccepted,f.strictOffers,f.strictAccepted,f.actualRequests,f.actualMatches,f.predictionDisagreements,f.privateStepSnapshots,f.privateProgressSnapshots,f.contextRejected,f.samePublicationSkipped,f.runningScans,f.runningPotentialMatches,f.firstPrivate,f.firstPublication);
        String[] names={"nearQuery","emptyOrExpired","ownerWorldFaction","sourceGoal","endpointProgress","exactEntry","match"};
        for(int i=0;i<names.length;i++)SoldierGameTests.log("AC-NAV-PUBLICATION %s reason=%s actualRequests=%d runningSnapshots=%d",tag,names[i],f.actualReasons[i],f.runningReasons[i]);
        for(String example:f.examples)SoldierGameTests.log("AC-NAV-PUBLICATION %s event=%s",tag,example);
    }
}
