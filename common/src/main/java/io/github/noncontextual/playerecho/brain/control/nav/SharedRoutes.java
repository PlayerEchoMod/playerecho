package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.data.NavParams;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** Bounded, session-local route hints; borrowing does not establish that the terrain is still valid. */
public final class SharedRoutes {
    public record Borrowed(String owner,Path path) {}
    private record SegmentKey(PathSearch.Goal goal,NavParams params,Moves.Style style) {}
    private record Entry(String world,String faction,String owner,Path path,int at,SegmentKey segment) {}
    private static final int LIMIT=64,TTL=200;
    private final LinkedHashMap<String,Entry> routes=new LinkedHashMap<>();
    private int lastNow;
    private boolean clock;

    public boolean offer(String world,String faction,String owner,Path path,int now) {
        expire(now);
        if(world==null||faction==null||owner==null||!SharedRouteValidation.shareable(path))return false;
        var copy=new ArrayList<Path.Step>(path.size());
        for(var s:path.steps())copy.add(new Path.Step(s.x(),s.y(),s.z(),s.kind(),null));
        routes.remove(owner);
        routes.put(owner,new Entry(world,faction,owner,new Path(List.copyOf(copy),true),now,null));
        if(routes.size()>LIMIT)routes.remove(routes.keySet().iterator().next());
        publication++;
        return true;
    }
    public Borrowed borrow(String world,String faction,String requester,int x,int y,int z,PathSearch.Goal goal,int now) {
        expire(now);
        if(world==null||faction==null||requester==null||goal==null)return null;
        Entry best=null;int join=-1,length=Integer.MAX_VALUE;
        for(var entry:routes.values()){
            if(entry.segment!=null||entry.owner.equals(requester)||!entry.world.equals(world)||!entry.faction.equals(faction))continue;
            var path=entry.path;var end=path.last();if(!goal.reached(end.x(),end.y(),end.z()))continue;
            for(int i=path.size()-2;i>=0;i--){
                var step=path.get(i);
                if(step.x()!=x||step.y()!=y||step.z()!=z)continue;
                int remaining=path.size()-i;
                if(remaining<=length){best=entry;join=i;length=remaining;}
                break;
            }
        }
        if(best==null)return null;
        var suffix=new ArrayList<Path.Step>(length);var start=best.path.get(join);
        suffix.add(new Path.Step(start.x(),start.y(),start.z(),Moves.Kind.START,null));
        suffix.addAll(best.path.steps().subList(join+1,best.path.size()));
        return new Borrowed(best.owner,new Path(List.copyOf(suffix),true));
    }
    private static SegmentKey segmentKey(PathSearch.Goal goal,NavParams params,Moves.Style style) {
        if(goal==null||params==null||style==null)return null;
        // An inactive noise seed has no route preference; active stable noise must match exactly.
        if(style.jitter()<=0)style=new Moves.Style(style.place(),style.climb(),style.dig(),style.parkour(),style.jitter(),0,style.slip());
        return new SegmentKey(goal,params,style);
    }
    /** Shares only a bounded prefix of an already searched, non-edit partial route. */
    public boolean offerSegment(String world,String faction,String owner,Path path,PathSearch.Goal goal,
                                NavParams params,Moves.Style style,int now) {
        expire(now);
        SegmentKey key=segmentKey(goal,params,style);
        if(world==null||faction==null||owner==null||key==null||path==null||path.complete()||path.steps()==null||path.size()<2)return false;
        var prefix=new Path(path.steps().subList(0,Math.min(64,path.size())),false);
        if(!SharedRouteValidation.segmentShape(prefix))return false;
        var first=prefix.get(0);var last=prefix.last();
        if(goal.reached(last.x(),last.y(),last.z())||Math.hypot(goal.x()-first.x(),goal.z()-first.z())<=PathSearch.SEGMENT)return false;
        var copy=new ArrayList<Path.Step>(prefix.size());
        for(var step:prefix.steps())copy.add(new Path.Step(step.x(),step.y(),step.z(),step.kind(),null));
        routes.remove(owner);
        routes.put(owner,new Entry(world,faction,owner,new Path(List.copyOf(copy),false),now,key));
        if(routes.size()>LIMIT)routes.remove(routes.keySet().iterator().next());
        publication++;
        return true;
    }
    public Borrowed borrowSegment(String world,String faction,String requester,int x,int y,int z,PathSearch.Goal goal,
                                  NavParams params,Moves.Style style,int now) {
        expire(now);
        SegmentKey key=segmentKey(goal,params,style);
        if(world==null||faction==null||requester==null||key==null)return null;
        Entry best=null;int join=-1,length=Integer.MAX_VALUE;
        for(var entry:routes.values()){
            if(!key.equals(entry.segment)||entry.owner.equals(requester)||!entry.world.equals(world)||!entry.faction.equals(faction))continue;
            for(int i=entry.path.size()-2;i>=0;i--){
                var step=entry.path.get(i);
                if(step.x()!=x||step.y()!=y||step.z()!=z)continue;
                int remaining=entry.path.size()-i;
                if(remaining<=length){best=entry;join=i;length=remaining;}
                break;
            }
        }
        if(best==null)return null;
        var suffix=new ArrayList<Path.Step>(length);var first=best.path.get(join);
        suffix.add(new Path.Step(first.x(),first.y(),first.z(),Moves.Kind.START,null));
        suffix.addAll(best.path.steps().subList(join+1,best.path.size()));
        return new Borrowed(best.owner,new Path(List.copyOf(suffix),false));
    }
    private void expire(int now) {
        if(clock&&now<lastNow)routes.clear();
        routes.values().removeIf(entry->(long)now-entry.at>=TTL);
        lastNow=now;clock=true;
    }
    public int size(){return routes.size();}
    /** 发布计数（同 SharedCorridors.publication）：借不到的兵按它判「有新路了」（backoff_audit_1207 §6.9 a32） */
    public long publication(){return publication;}
    private long publication;
    public void clear(){routes.clear();clock=false;}
}
