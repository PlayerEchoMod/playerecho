package io.github.noncontextual.playerecho;

import java.util.IdentityHashMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import net.minecraft.world.phys.AABB;

/** Counts existing calls only. Coordinate repeats are opportunities, never cache eligibility. */
public final class RawCollisionProbe {
    private static final int CAP=4096,DEPTH=8;
    private static final boolean ENABLED=Boolean.parseBoolean(System.getProperty("playerecho.gt.rawCollisionProbe","true"));
    private record Key(long ax,long ay,long az,long bx,long by,long bz) {
        static Key of(AABB b){return new Key(Double.doubleToRawLongBits(b.minX),Double.doubleToRawLongBits(b.minY),Double.doubleToRawLongBits(b.minZ),Double.doubleToRawLongBits(b.maxX),Double.doubleToRawLongBits(b.maxY),Double.doubleToRawLongBits(b.maxZ));}
    }
    private record Seen(Object actor,Object breaks,Object portals,boolean result,boolean noEdit) {}
    public static final class Raw {
        private final State state;private final Object world,actor,breaks,portals;private final Key key;
        private final boolean noEdit,sample,aligned;private final long began;private final int phase,lane;
        private Raw(State s,Object world,Object actor,Object breaks,Object portals,Key key,boolean noEdit,int phase,boolean sample,boolean aligned,int lane){this.state=s;this.world=world;this.actor=actor;this.breaks=breaks;this.portals=portals;this.key=key;this.noEdit=noEdit;this.phase=phase;this.sample=sample;this.aligned=aligned;this.lane=lane;began=sample||aligned?System.nanoTime():0;}
    }
    private static final class State {
        int tick=Integer.MIN_VALUE,firstTick=Integer.MIN_VALUE,keys,moveDepth,privateDepth;
        final IdentityHashMap<Object,HashMap<Key,Seen>> worlds=new IdentityHashMap<>();
        final boolean[] noEdit=new boolean[DEPTH];final int[] moveLane=new int[DEPTH];final long[] moveStart=new long[DEPTH],relaxWithin=new long[DEPTH];
        final long[][] lanes=new long[4][10];
        long rawCalls,rawEnds,rawSamples,rawNs,rawNoEdit,unique,sameActor,crossActor,crossNoEdit,crossContextDifferent,crossResultDifferent,sameResultDifferent,overflow,unknown;
        long moveBegins,moveEnds,moveSamples,moveNs,moveRelaxNs,moveRawNs,relaxCalls,relaxSamples,relaxNs,noiseCalls,noiseSamples,noiseNs;
        long underflow,depthOverflow,openBoundaries;
        long hintChecks,hintHits,hintStale,blockChecks;
        final long[][] phase=new long[3][4];
    }
    private static final LinkedHashMap<SharedNavPublicationProbe.Funnel,State> STATES=new LinkedHashMap<>();
    private RawCollisionProbe() {}
    private static State active(){var w=SharedNavigationProbe.active;if(!ENABLED||w==null)return null;var s=STATES.computeIfAbsent(w.publications,k->new State());if(STATES.size()>4)STATES.remove(STATES.keySet().iterator().next());return s;}
    public record WitnessCounts(long checks,long hits,long stale,long blockChecks) {}
    public static void witnessBegin(){var s=active();if(s!=null)s.hintChecks++;}
    public static void witnessEnd(boolean blocked){var s=active();if(s!=null){if(blocked)s.hintHits++;else s.hintStale++;}}
    public static void blockCheck(){var s=active();if(s!=null)s.blockChecks++;}
    static WitnessCounts witnessCounts(){var s=active();return s==null?new WitnessCounts(0,0,0,0):new WitnessCounts(s.hintChecks,s.hintHits,s.hintStale,s.blockChecks);}
    public static void privateBegin(){var s=active();if(s!=null)s.privateDepth++;}
    public static void privateEnd(){var s=active();if(s!=null){if(s.privateDepth<=0)s.underflow++;else s.privateDepth--;}}
    public static void movesBegin(boolean edits){var s=active();if(s==null)return;s.moveBegins++;int d=s.moveDepth++;if(d>=DEPTH){s.depthOverflow++;return;}s.noEdit[d]=!edits;s.moveLane[d]=SharedNavigationProbe.active.validationDepth>0?2:s.privateDepth>0?(edits?1:0):3;s.lanes[s.moveLane[d]][0]++;s.relaxWithin[d]=0;s.moveStart[d]=(s.moveBegins&15)==1?System.nanoTime():0;}
    public static void movesEnd(){long ended=System.nanoTime();var s=active();if(s==null)return;s.moveEnds++;if(s.moveDepth<=0){s.underflow++;return;}int d=--s.moveDepth;if(d>=DEPTH)return;if(s.moveStart[d]!=0){long ns=ended-s.moveStart[d];s.moveSamples++;s.moveNs+=ns;s.moveRelaxNs+=s.relaxWithin[d];var lane=s.lanes[s.moveLane[d]];lane[1]++;lane[2]+=ns;lane[3]+=s.relaxWithin[d];}s.moveStart[d]=0;}
    public static long relaxBegin(){var s=active();if(s==null)return 0;s.relaxCalls++;int d=s.moveDepth-1;return d>=0&&d<DEPTH&&s.moveStart[d]!=0?System.nanoTime():0;}
    public static void relaxEnd(long began){if(began==0)return;long ended=System.nanoTime();var s=active();if(s==null)return;long ns=ended-began;s.relaxSamples++;s.relaxNs+=ns;int d=s.moveDepth-1;if(d>=0&&d<DEPTH)s.relaxWithin[d]+=ns;else s.underflow++;}
    public static long noiseBegin(){var s=active();if(s==null)return 0;s.noiseCalls++;return (s.noiseCalls&15)==1?System.nanoTime():0;}
    public static void noiseEnd(long began){if(began==0)return;long ended=System.nanoTime();var s=active();if(s!=null){s.noiseSamples++;s.noiseNs+=ended-began;int d=s.moveDepth-1;var lane=s.lanes[d>=0&&d<DEPTH?s.moveLane[d]:3];lane[6]++;lane[7]+=ended-began;}}
    public static Raw rawBegin(Object world,Object actor,int tick,AABB box,Object breaks,Object portals){
        var s=active();if(s==null)return null;s.rawCalls++;
        if(s.tick!=tick){s.worlds.clear();s.keys=0;s.tick=tick;}
        if(s.firstTick==Integer.MIN_VALUE)s.firstTick=tick;
        int phase=tick-s.firstTick<200?0:tick-s.firstTick<500?1:2;s.phase[phase][0]++;
        boolean plain=s.privateDepth>0&&SharedNavigationProbe.active.validationDepth==0&&s.moveDepth>0&&s.moveDepth<=DEPTH&&s.noEdit[s.moveDepth-1];if(plain)s.rawNoEdit++;
        int d=s.moveDepth-1;boolean aligned=d>=0&&d<DEPTH&&s.moveStart[d]!=0;
        return new Raw(s,world,actor,breaks,portals,Key.of(box),plain,phase,(s.rawCalls&15)==1,aligned,d>=0&&d<DEPTH?s.moveLane[d]:3);
    }
    public static void rawEnd(Raw r,boolean result){
        if(r==null)return;long ended=r.began==0?0:System.nanoTime();var s=r.state;s.rawEnds++;
        if(r.began!=0){long ns=ended-r.began;var lane=s.lanes[r.lane];if(r.sample){s.rawSamples++;s.rawNs+=ns;lane[4]++;lane[5]+=ns;}if(r.aligned){s.moveRawNs+=ns;lane[8]++;lane[9]+=ns;}}
        if(r.world==null||r.actor==null){s.unknown++;return;}
        var map=s.worlds.get(r.world);if(map==null){if(s.keys>=CAP){s.overflow++;return;}map=new HashMap<>();s.worlds.put(r.world,map);}
        var old=map.get(r.key);
        if(old==null){if(s.keys>=CAP){s.overflow++;return;}map.put(r.key,new Seen(r.actor,r.breaks,r.portals,result,r.noEdit));s.keys++;s.unique++;s.phase[r.phase][1]++;return;}
        if(old.actor==r.actor){s.sameActor++;if(old.result!=result)s.sameResultDifferent++;return;}
        s.crossActor++;s.phase[r.phase][2]++;if(old.noEdit&&r.noEdit)s.crossNoEdit++;
        if(old.breaks!=r.breaks||old.portals!=r.portals)s.crossContextDifferent++;
        if(old.result!=result){s.crossResultDifferent++;s.phase[r.phase][3]++;}
    }
    static void report(String tag,SharedNavPublicationProbe.Funnel key){
        var s=STATES.get(key);if(s==null){SoldierGameTests.log("AC-NAV-RAW-COLLISION %s enabled=%s noObservedCalls=true",tag,ENABLED);return;}
        if(s.moveDepth!=0||s.privateDepth!=0)s.openBoundaries++;
        SoldierGameTests.log("AC-NAV-WITNESS %s hintChecks=%d hintHits=%d hintStale=%d liveBlockChecks=%d; same active funnel, every actual callback counted, hit includes conservative unknown-chunk blocking, stale falls back to full scan, baseline without candidate methods has zero hooks; counts are not CPU savings",tag,s.hintChecks,s.hintHits,s.hintStale,s.blockChecks);
        SoldierGameTests.log("AC-NAV-RAW-COLLISION %s calls=%d ends=%d privateNoEditCalls=%d uniqueTickWorldBoxes=%d sameActorAgainstFirst=%d crossActorAgainstFirst=%d crossActorBothPrivateNoEdit=%d crossActorOverlayReferenceDiff=%d crossActorReturnDiff=%d sameActorReturnDiff=%d overflow=%d unknownActorWorld=%d samples=%d sampleWallNs=%d moveBegins=%d moveEnds=%d moveDepth=%d privateDepth=%d underflow=%d depthOverflow=%d openBoundaries=%d; exact raw double bits, first-observation comparisons, per-tick cap4096, repeats are not safe cache hits; differences may include same-tick world changes",tag,s.rawCalls,s.rawEnds,s.rawNoEdit,s.unique,s.sameActor,s.crossActor,s.crossNoEdit,s.crossContextDifferent,s.crossResultDifferent,s.sameResultDifferent,s.overflow,s.unknown,s.rawSamples,s.rawNs,s.moveBegins,s.moveEnds,s.moveDepth,s.privateDepth,s.underflow,s.depthOverflow,s.openBoundaries);
        SoldierGameTests.log("AC-NAV-KERNEL-COST %s movesSamples=%d movesInclusiveSampleNs=%d movesRelaxCallbackSampleNs=%d movesExclusiveEstimateNs=%d allRawNsInsideSampledMoves=%d relaxCalls=%d relaxSamples=%d relaxSampleNs=%d noiseCalls=%d noiseSamples=%d noiseSampleNs=%d; every16 Moves sampled, all nested raw and relax timed within those same Moves; global raw/noise also independently sampled; aligned fractions describe instrumented intervals, not production CPU savings",tag,s.moveSamples,s.moveNs,s.moveRelaxNs,Math.max(0,s.moveNs-s.moveRelaxNs),s.moveRawNs,s.relaxCalls,s.relaxSamples,s.relaxNs,s.noiseCalls,s.noiseSamples,s.noiseNs);
        for(int i=0;i<3;i++)SoldierGameTests.log("AC-NAV-RAW-COLLISION %s phase=%d calls=%d unique=%d crossActorAgainstFirst=%d crossActorReturnDiff=%d; phase starts at first observed raw call, 1..200/201..500/501+ ticks",tag,i,s.phase[i][0],s.phase[i][1],s.phase[i][2],s.phase[i][3]);
        String[] names={"privateNoEdit","privateEdit","sharedValidation","other"};
        for(int i=0;i<4;i++){var lane=s.lanes[i];SoldierGameTests.log("AC-NAV-KERNEL-COST %s lane=%s expandCalls=%d expandSamples=%d inclusiveSampleNs=%d relaxSampleNs=%d exclusiveEstimateNs=%d rawSamples=%d rawSampleNs=%d noiseSamples=%d noiseSampleNs=%d alignedRawCalls=%d alignedRawNs=%d; alignedRaw and relax share sampled Moves intervals; independent raw/noise samples are not directly subtractable",tag,names[i],lane[0],lane[1],lane[2],lane[3],Math.max(0,lane[2]-lane[3]),lane[4],lane[5],lane[6],lane[7],lane[8],lane[9]);if(lane[9]+lane[3]>lane[2])throw new IllegalStateException("aligned raw/relax exceed enclosing sampled Moves interval");}
        if(s.rawCalls!=s.rawEnds||s.moveBegins!=s.moveEnds||s.moveDepth!=0||s.privateDepth!=0||s.underflow!=0||s.depthOverflow!=0||s.unknown!=0)throw new IllegalStateException("raw collision observer lifecycle unhealthy");
        STATES.remove(key);
    }
}
