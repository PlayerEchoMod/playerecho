package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.data.NavParams;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;

/** Experimental far-task geometry hints. Every adoption is repriced in the borrower's current context. */
public final class SharedCorridors {
    public record Result(Path path,int expanded,double cost,double progress) {}
    private record Entry(String world,String faction,String owner,Path path,PathSearch.Goal goal,double sourceBaseCost,double sourceProgress,int at,long publication) {}
    private record Candidate(Entry entry,int join,double progress,double estimate) {}
    private static final int LIMIT=64,TTL=200,CANDIDATES=3,SOURCE_STEPS=4096;
    // Experimental eligibility gates, not a promise of global A* optimality.
    private static final double GOAL_NEAR=8,MIN_PROGRESS=16;
    // O11 第 2 批由 M0 移动意图的候选比较取代，暂不合并（docs/design/movement_fit_o11.md §2.7 M0）
    private static final double COST_GROWTH=io.github.noncontextual.playerecho.brain.control.route.RouteParams.CORRIDOR_COST_GROWTH,MAX_STRETCH=io.github.noncontextual.playerecho.brain.control.route.RouteParams.CORRIDOR_MAX_STRETCH;
    private final LinkedHashMap<String,Entry> entries=new LinkedHashMap<>();
    private int lastNow;
    private long publication;
    private boolean clock;

    /** cost/progress describe the FULL searched source chain; the stored prefix has no claimed exact source price. */
    public boolean offer(String world,String faction,String owner,Path path,PathSearch.Goal goal,Moves.Style style,double cost,int now) {
        expire(now);
        if(world==null||faction==null||owner==null||goal==null||style==null||path==null||path.complete()
                ||path.steps()==null||path.size()<2||path.size()>SOURCE_STEPS||!Double.isFinite(cost))return false;
        var first=path.get(0);var last=path.last();
        if(first==null||last==null)return false;
        if(distance(goal,first)<=2*PathSearch.SEGMENT||goal.reached(last.x(),last.y(),last.z()))return false;
        double progress=distance(goal,first)-distance(goal,last);
        if(progress<MIN_PROGRESS)return false;
        double base=cost;
        var copy=new ArrayList<Path.Step>(Math.min(64,path.size()));
        for(int i=0;i<path.size();i++){
            var step=path.get(i);
            if(step==null||step.kind()==null||step.edits()!=null&&step.edits().length!=0)return false;
            if(i==0){if(step.kind()!=Moves.Kind.START)return false;}
            else if(step.kind()!=Moves.Kind.WALK&&step.kind()!=Moves.Kind.ASCEND&&step.kind()!=Moves.Kind.DESCEND&&step.kind()!=Moves.Kind.CLIMB)return false;
            if(step.kind()==Moves.Kind.WALK)base-=style.noise(step.x(),step.z());
            if(i<64)copy.add(new Path.Step(step.x(),step.y(),step.z(),step.kind(),null));
        }
        if(!(base>0)||!Double.isFinite(base))return false;
        entries.remove(owner);
        entries.put(owner,new Entry(world,faction,owner,new Path(List.copyOf(copy),false),goal,base,progress,now,++publication));
        if(entries.size()>LIMIT)entries.remove(entries.keySet().iterator().next());
        return true;
    }

    /** The shared grant covers all candidates together. A null path means ordinary A* must remain available. */
    public Result borrow(BlockGrid grid,NavParams params,Moves.Style style,String world,String faction,String requester,
                         int x,int y,int z,PathSearch.Goal goal,int now,int grant) {
        return borrow(grid,params,style,world,faction,requester,x,y,z,goal,now,grant,null);
    }
    /** rejectedGeometry was actually invalidated in this same synchronous world slice, not merely over grant. */
    public Result borrow(BlockGrid grid,NavParams params,Moves.Style style,String world,String faction,String requester,
                         int x,int y,int z,PathSearch.Goal goal,int now,int grant,Path rejectedGeometry) {
        return borrowAfter(grid,params,style,world,faction,requester,x,y,z,goal,now,grant,rejectedGeometry,Long.MIN_VALUE);
    }
    /** Only hints published since this caller's last opportunity; old matching hints are not retried for unrelated publications. */
    public Result borrowAfter(BlockGrid grid,NavParams params,Moves.Style style,String world,String faction,String requester,
                              int x,int y,int z,PathSearch.Goal goal,int now,int grant,Path rejectedGeometry,long afterPublication) {
        expire(now);
        if(grid==null||params==null||style==null||world==null||faction==null||requester==null||goal==null||grant<=0)
            return new Result(null,0,0,0);
        double startDistance=Math.hypot((double)goal.x()-x,(double)goal.z()-z);
        if(startDistance<=2*PathSearch.SEGMENT)return new Result(null,0,0,0);
        var candidates=new ArrayList<Candidate>();
        for(var entry:entries.values()){
            if(entry.publication<=afterPublication)continue;
            var candidate=candidate(entry,world,faction,requester,x,y,z,goal,params.progressMin());
            if(candidate!=null)candidates.add(candidate);
        }
        // Cheap geometric ordering keeps at most three repricing attempts bounded; seed is stable across ticks.
        candidates.sort(Comparator.comparingDouble(Candidate::estimate)
                .thenComparingLong(c->fingerprint(c.entry.path)^style.seed()));
        int expanded=0,attempted=0;Result best=null;double bestScore=Double.POSITIVE_INFINITY;
        var seen=new java.util.HashSet<List<Path.Step>>();
        if(rejectedGeometry!=null)seen.add(rejectedGeometry.steps());
        for(var candidate:candidates){
            var saved=candidate.entry.path;
            var steps=new ArrayList<Path.Step>();
            steps.add(new Path.Step(x,y,z,Moves.Kind.START,null));
            steps.addAll(saved.steps().subList(candidate.join+1,saved.size()));
            var path=new Path(List.copyOf(steps),false);
            if(!seen.add(path.steps()))continue;
            if(attempted>=CANDIDATES)break;
            if(path.size()-1>grant-expanded)continue;
            attempted++;
            var checked=price(grid,params,style,path);expanded+=checked.expanded;
            // Price this saved prefix against the original FULL corridor's average, never a fake prefix g.
            // The second bound rejects long loops even when the publisher already paid their cost.
            if(checked.path==null||checked.baseCost/candidate.progress>candidate.entry.sourceBaseCost/candidate.entry.sourceProgress*COST_GROWTH
                    ||checked.baseCost/candidate.progress>MAX_STRETCH*Moves.SPRINT)continue;
            double score=checked.cost/candidate.progress;
            if(score<bestScore){bestScore=score;best=new Result(path,0,checked.cost,candidate.progress);}
        }
        return best==null?new Result(null,expanded,0,0):new Result(best.path,expanded,best.cost,best.progress);
    }
    /** Check metadata and exact entry before registering a NavBudget searcher on a miss. */
    public boolean hasCandidate(String world,String faction,String requester,int x,int y,int z,PathSearch.Goal goal,NavParams params,int now){
        expire(now);
        if(world==null||faction==null||requester==null||goal==null||params==null)return false;
        for(var entry:entries.values())if(candidate(entry,world,faction,requester,x,y,z,goal,params.progressMin())!=null)return true;
        return false;
    }
    public long publication(){return publication;}
    public boolean hasCandidateAfter(String world,String faction,String requester,int x,int y,int z,PathSearch.Goal goal,NavParams params,int now,long afterPublication){
        expire(now);
        if(world==null||faction==null||requester==null||goal==null||params==null)return false;
        for(var entry:entries.values())if(entry.publication>afterPublication&&candidate(entry,world,faction,requester,x,y,z,goal,params.progressMin())!=null)return true;
        return false;
    }
    private static Candidate candidate(Entry entry,String world,String faction,String requester,int x,int y,int z,PathSearch.Goal goal,double progressMin){
        double startDistance=Math.hypot((double)goal.x()-x,(double)goal.z()-z);
        if(startDistance<=2*PathSearch.SEGMENT||entry.owner.equals(requester)||!entry.world.equals(world)||!entry.faction.equals(faction)
                ||entry.goal.y()!=goal.y()||Math.hypot((double)entry.goal.x()-goal.x(),(double)entry.goal.z()-goal.z())>GOAL_NEAR)return null;
        var end=entry.path.last();
        if(goal.reached(end.x(),end.y(),end.z()))return null;
        double progress=startDistance-distance(goal,end);
        if(progress<Math.max(MIN_PROGRESS,progressMin))return null;
        // Exact supported entry only: there is no hidden connector search or historical-start teleport.
        for(int i=entry.path.size()-2;i>=0;i--){
            var step=entry.path.get(i);
            if(step.x()==x&&step.y()==y&&step.z()==z)return new Candidate(entry,i,progress,(entry.path.size()-i-1)/progress);
        }
        return null;
    }
    private record Price(Path path,int expanded,double cost,double baseCost) {}
    private static final class Match implements Moves.Sink {
        Path.Step to;double cost;
        public void edge(int x,int y,int z,double value,Moves.Kind kind,long[] edits){
            if(x==to.x()&&y==to.y()&&z==to.z()&&kind==to.kind()&&(edits==null||edits.length==0))cost=Math.min(cost,value);
        }
    }
    private static Price price(BlockGrid grid,NavParams params,Moves.Style style,Path path){
        var start=path.get(0);
        if(!Moves.standable(grid,start.x(),start.y(),start.z())||grid.terminal(start.x(),start.y(),start.z()))return new Price(null,0,0,0);
        var match=new Match();int expanded=0;double cost=0,base=0;
        for(int i=1;i<path.size();i++){
            var from=path.get(i-1);var to=path.get(i);
            if(grid.terminal(from.x(),from.y(),from.z())||grid.terminal(to.x(),to.y(),to.z())||grid.reserved(to.x(),to.z())
                    ||Moves.danger(grid,to.x(),to.y(),to.z()))return new Price(null,expanded,0,0);
            match.to=to;match.cost=Double.POSITIVE_INFINITY;expanded++;
            Moves.expand(grid,params,from.x(),from.y(),from.z(),false,false,style,match);
            double edge=match.cost+grid.heightCost(to.y());
            if(!Double.isFinite(edge)||edge<0)return new Price(null,expanded,0,0);
            base+=edge;cost+=edge+(to.kind()==Moves.Kind.WALK?style.noise(to.x(),to.z()):0);
        }
        return new Price(path,expanded,cost,base);
    }
    private static double distance(PathSearch.Goal goal,Path.Step step){return Math.hypot((double)goal.x()-step.x(),(double)goal.z()-step.z());}
    private static long fingerprint(Path path){
        long hash=1;
        for(var step:path.steps())hash=31*hash+Moves.pack(step.x(),step.y(),step.z());
        return hash;
    }
    private void expire(int now){
        if(clock&&now<lastNow)entries.clear();
        entries.values().removeIf(entry->(long)now-entry.at>=TTL);
        lastNow=now;clock=true;
    }
    public int size(){return entries.size();}
    public void clear(){entries.clear();clock=false;}
}
