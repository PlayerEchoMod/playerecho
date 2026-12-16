package io.github.noncontextual.playerecho.brain.core;

import java.util.HashMap;
import java.util.Map;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.function.IntPredicate;
import java.util.function.IntSupplier;

/** Explicit hunt, retained viable combat, then nearest legally perceived acquisition. */
public final class SimpleTargetPolicy {
    /** Source labels remain stable for saved diagnostics; they do not rank acquisition. */
    public enum Source { EXPLICIT, HIT_BY, XHAIR, RETAINED, LEADER, CALLOUT, NEAREST, NONE, GROUND_FIRST }
    public record Choice(int id,Source source) {}
    public record Candidate(int id,double distanceSquared,Source source) {}
    /** Small union of event and bounded spatial candidates; no source can spend rays before a nearer candidate. */
    public static final class Candidates {
        private final List<Candidate> ordered=new ArrayList<>();
        public void offer(int id,double distanceSquared,Source source) {
            if(id<0||!Double.isFinite(distanceSquared)||distanceSquared<0)return;
            for(int i=0;i<ordered.size();i++)if(ordered.get(i).id()==id){
                if(ordered.get(i).distanceSquared()<=distanceSquared)return;
                ordered.remove(i);break;
            }
            Candidate c=new Candidate(id,distanceSquared,source);
            int at=0;while(at<ordered.size()&&compare(ordered.get(at).distanceSquared(),ordered.get(at).id(),distanceSquared,id)<0)at++;
            ordered.add(at,c);
        }
        public int size(){return ordered.size();}
        public Candidate get(int index){return ordered.get(index);}
    }
    /** Only an otherwise valid, temporarily restricted current target receives this grace. */
    public static final class AirHold {
        public static final int TICKS=100;
        private int target=-1;
        private long since;
        public boolean retain(int id,long tick,boolean restricted) {
            if(id<0||!restricted){target=-1;return id>=0;}
            if(target!=id){target=id;since=tick;}
            return tick-since<TICKS;
        }
        public void reset(){target=-1;}
    }
    public final AirHold airHold=new AirHold();
    public int selectNearest(long tick,IntSupplier explicit,IntPredicate retained,Supplier<Choice> acquisition) {
        Choice choice=chooseNearest(explicit,()->current>=0&&retained.test(current)?current:-1,acquisition);
        return commit(tick,choice,null);
    }
    /** A hunt lock belongs only to the last committed explicit selection. */
    public boolean hunt(int id, boolean fresh, boolean allowed, java.util.function.BooleanSupplier lost) {
        return allowed && (fresh || source == Source.EXPLICIT && id == current && !lost.getAsBoolean());
    }

    public int commit(long tick, Choice choice, TargetMemory memory) {
        rejected.values().removeIf(until->tick>=until);
        if (memory != null) memory.track(choice.id);
        if(choice.id>=0&&choice.id!=current){lastAcquiredSource=choice.source;lastAcquiredTick=tick;}
        if(choice.source!=Source.RETAINED||choice.id<0)airHold.reset();
        current=choice.id;source=choice.source;
        if(current>=0){near.reset();far.reset();}
        return current;
    }
    public static Choice chooseNearest(IntSupplier explicit,IntSupplier retained,Supplier<Choice> acquisition) {
        int id=explicit.getAsInt();if(id>=0)return new Choice(id,Source.EXPLICIT);
        id=retained.getAsInt();if(id>=0)return new Choice(id,Source.RETAINED);
        Choice picked=acquisition.get();return picked==null?new Choice(-1,Source.NONE):picked;
    }
    private static int compare(double a,int ai,double b,int bi){int c=Double.compare(a,b);return c!=0?c:Integer.compare(ai,bi);}
    private int current=-1;
    private final int rejectTicks;
    private final Map<Integer,Long> rejected=new HashMap<>();
    private final Scan near=new Scan(),far=new Scan();
    private Source source=Source.NONE,lastAcquiredSource=Source.NONE;
    private long lastAcquiredTick=Long.MIN_VALUE;
    public SimpleTargetPolicy(int rejectTicks) {this.rejectTicks=Math.max(1,rejectTicks);}
    public int current() {return current;}
    public Source source() {return source;}
    public Source lastAcquiredSource() {return lastAcquiredSource;}
    public long lastAcquiredTick() {return lastAcquiredTick;}
    public void relocated() {current=-1;source=lastAcquiredSource=Source.NONE;lastAcquiredTick=Long.MIN_VALUE;rejected.clear();near.reset();far.reset();airHold.reset();}
    public void rejectCurrent(long tick) {if(current>=0)rejected.put(current,tick+rejectTicks);}
    public boolean marked(int id,long tick) {return tick<rejected.getOrDefault(id,Long.MIN_VALUE);}
    public Scan scan(double radius) {return radius<=16?near:far;}
    public int select(long tick,IntSupplier explicit,IntPredicate retained,IntSupplier leader,IntSupplier nearest) {
        return select(tick,explicit,retained,leader,()->-1,nearest);
    }
    /** callout = 应呼救（兵挨打的小队喊话、首领挨打的自动呼救，C2 / C9）后亲眼看见的攻击者（first_principles_1104 C8：来源单列） */
    public int select(long tick,IntSupplier explicit,IntPredicate retained,IntSupplier leader,IntSupplier callout,IntSupplier nearest) {
        return select(tick,explicit,()->-1,()->-1,retained,leader,callout,nearest);
    }
    /** hitBy = 本 tick 送达的攻击者，xhair = 本 tick 掷中要换过去的、被自己左键打中的敌人（都没有为 −1；宿主已过滤当前目标与约束） */
    public int select(long tick,IntSupplier explicit,IntSupplier hitBy,IntSupplier xhair,IntPredicate retained,IntSupplier leader,IntSupplier callout,IntSupplier nearest) {
        return select(tick,explicit,hitBy,xhair,()->-1,retained,leader,callout,nearest);
    }
    /** groundFirst = 当前目标受限时本 tick 找到的不受限候选（宿主只在扫描 tick 找；没有为 −1） */
    public int select(long tick,IntSupplier explicit,IntSupplier hitBy,IntSupplier xhair,IntSupplier groundFirst,IntPredicate retained,IntSupplier leader,IntSupplier callout,IntSupplier nearest) {
        Choice choice=choose(explicit,hitBy,xhair,groundFirst,()->current>=0&&retained.test(current)?current:-1,leader,callout,nearest);
        return commit(tick,choice,null);
    }
    public static Choice choose(IntSupplier explicit,IntSupplier retained,IntSupplier leader,IntSupplier nearest) {
        return choose(explicit,retained,leader,()->-1,nearest);
    }
    public static Choice choose(IntSupplier explicit,IntSupplier retained,IntSupplier leader,IntSupplier callout,IntSupplier nearest) {
        return choose(explicit,()->-1,()->-1,retained,leader,callout,nearest);
    }
    public static Choice choose(IntSupplier explicit,IntSupplier hitBy,IntSupplier xhair,IntSupplier retained,IntSupplier leader,IntSupplier callout,IntSupplier nearest) {
        return choose(explicit,hitBy,xhair,()->-1,retained,leader,callout,nearest);
    }
    public static Choice choose(IntSupplier explicit,IntSupplier hitBy,IntSupplier xhair,IntSupplier groundFirst,IntSupplier retained,IntSupplier leader,IntSupplier callout,IntSupplier nearest) {
        int id=explicit.getAsInt();if(id>=0)return new Choice(id,Source.EXPLICIT);
        id=retained.getAsInt();if(id>=0)return new Choice(id,Source.RETAINED);
        id=hitBy.getAsInt();if(id>=0)return new Choice(id,Source.HIT_BY);
        id=xhair.getAsInt();if(id>=0)return new Choice(id,Source.XHAIR);
        id=groundFirst.getAsInt();if(id>=0)return new Choice(id,Source.GROUND_FIRST);
        id=leader.getAsInt();if(id>=0)return new Choice(id,Source.LEADER);
        id=callout.getAsInt();if(id>=0)return new Choice(id,Source.CALLOUT);
        id=nearest.getAsInt();return new Choice(id,id>=0?Source.NEAREST:Source.NONE);
    }
    /** Empty-target work only: nearby every4ticks; full acquisition range every20, deterministically staggered. */
    public static double scanRadius(long tick,int phase,double acquireRange) {
        if(!Double.isFinite(acquireRange)||acquireRange<=0)return 0;
        if(Math.floorMod(tick+phase,20)==0)return acquireRange;
        return Math.floorMod(tick+phase,4)==0?Math.min(16,acquireRange):0;
    }
    /** Nearest4 unexamined candidates, stable distance/id order, O(4N) work and O(4) storage.
     * Cursor advances only for examined candidates: blocked front entries cannot starve the fifth forever.
     * Legacy deferred / priority flags no longer alter distance order; viability is checked by the host. */
    public static final class Scan {
        public static final int CAP=4;
        private final int[] ids=new int[CAP];
        private final double[] distances=new double[CAP];
        private int count,cursorId=-1;
        private double limit,cursorDistance=-1;
        public void begin(double maxSquared) {
            count=0;limit=maxSquared;
        }
        public void reset() {cursorId=-1;cursorDistance=-1;count=0;}
        public int size() {return count;}
        public int id(int index) {return ids[index];}
        public void examined(int index) {
            // A receding target can keep a short tail non-empty forever.
            if(index+1==count&&count<CAP){reset();return;}
            cursorId=ids[index];cursorDistance=distances[index];
        }
        public double distanceSquared(int index){return distances[index];}
        public void offer(int id,double distanceSquared) {
            if(id<0||!Double.isFinite(distanceSquared)||distanceSquared<0||distanceSquared>limit)return;
            if(compare(distanceSquared,id,cursorDistance,cursorId)<=0)return;
            int at=0;while(at<count&&compare(distances[at],ids[at],distanceSquared,id)<0)at++;
            if(at==CAP||at<count&&ids[at]==id)return;
            for(int i=Math.min(count,CAP-1);i>at;i--){ids[i]=ids[i-1];distances[i]=distances[i-1];}
            ids[at]=id;distances[at]=distanceSquared;if(count<CAP)count++;
        }
        private static int compare(double a,int ai,double b,int bi) {int c=Double.compare(a,b);return c!=0?c:Integer.compare(ai,bi);}
    }
}
