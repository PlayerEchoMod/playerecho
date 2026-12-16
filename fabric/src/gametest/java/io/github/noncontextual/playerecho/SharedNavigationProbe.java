package io.github.noncontextual.playerecho;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;

/** GameTest-only observation of production calls; never drains NavBudget or changes an outcome. */
public final class SharedNavigationProbe {
    private static final ThreadMXBean CPU=ManagementFactory.getThreadMXBean();
    public static Work active;
    public static final class Work {
        public final SharedNavPublicationProbe.Funnel publications=new SharedNavPublicationProbe.Funnel();
        public long spent,privateExpanded,privateWallNanos,validationWallNanos,navigationWallNanos;
        public long strictLookups,strictHits,corridorMetadataCalls,corridorEligible,grants,zeroGrants;
        public long tickSpent,maxTickSpent,queries,farQueries;
        private boolean awaitingCorridorGrant;
        private long fundedCorridors;
        public final long[] seeds=new long[64];
        public int distinctSeeds;
        public final long[] stageCreated=new long[4],stageExpanded=new long[4],stageNanos=new long[4];
        public final long[][] stageEnded=new long[4][4];
        public int validationDepth,validationMaxDepth;
        public long validationBegan,validationBegins,validationEnds,validationIntervals,validationUnmatchedEnds,validationOpenBoundaries;
        public final long[] validationFamilyBegins=new long[4],validationFamilyEnds=new long[4];
    }
    private SharedNavigationProbe() {}
    public static long cpuTime() {
        return CPU.isCurrentThreadCpuTimeSupported()&&CPU.isThreadCpuTimeEnabled()?CPU.getCurrentThreadCpuTime():-1;
    }
    public static void query(int x,int z,int gx,int gz,long seed) {
        if(active==null)return;
        active.queries++;
        if(Math.hypot((double)gx-x,(double)gz-z)>80)active.farQueries++;
        for(int i=0;i<active.distinctSeeds;i++)if(active.seeds[i]==seed)return;
        if(active.distinctSeeds<active.seeds.length)active.seeds[active.distinctSeeds++]=seed;
    }
    public static void spent(int n) {if(active!=null){active.spent+=n;active.tickSpent+=n;}}
    public static void grant(int n) {
        var w=active;if(w==null)return;
        w.grants++;if(n==0)w.zeroGrants++;
        // SharedRouting 先查候选，再同步取额度。起步时额度为零会直接等下一轮，不进入 borrow。
        if(w.awaitingCorridorGrant&&n>0)w.fundedCorridors++;
        w.awaitingCorridorGrant=false;
    }
    public static void privateSearch(int expanded,long nanos) {if(active!=null){active.privateExpanded+=expanded;active.privateWallNanos+=nanos;}}
    public static void stageCreated(int stage){if(active!=null)active.stageCreated[stage]++;}
    public static void stageStep(int stage,int expanded,long nanos,int ended){
        var w=active;if(w==null)return;
        w.stageExpanded[stage]+=expanded;w.stageNanos[stage]+=nanos;
        if(ended>=0)w.stageEnded[stage][ended]++;
    }
    public static void navigation(long nanos) {if(active!=null)active.navigationWallNanos+=nanos;}
    public static void strictLookup(boolean hit) {if(active!=null){active.strictLookups++;if(hit)active.strictHits++;}}
    public static void corridorMetadata(boolean eligible) {
        var w=active;if(w==null)return;
        w.corridorMetadataCalls++;if(eligible)w.corridorEligible++;
        w.awaitingCorridorGrant=eligible;
    }
    // Explicit families: public strict validate, public segment validate, short corridor, full corridor.
    public static void validationBegin(int family) {
        var w=active;if(w==null)return;
        w.validationBegins++;w.validationFamilyBegins[family]++;
        if(w.validationDepth++==0)w.validationBegan=System.nanoTime();
        w.validationMaxDepth=Math.max(w.validationMaxDepth,w.validationDepth);
    }
    public static void validationEnd(int family) {
        var w=active;if(w==null)return;
        w.validationEnds++;w.validationFamilyEnds[family]++;
        if(w.validationDepth<=0){w.validationUnmatchedEnds++;return;}
        if(--w.validationDepth==0){w.validationWallNanos+=System.nanoTime()-w.validationBegan;w.validationIntervals++;}
    }
    static void checkValidationTick(Work w) {
        if(w.validationDepth!=0)w.validationOpenBoundaries++;
        if(w.validationDepth!=0||w.validationBegins!=w.validationEnds||w.validationUnmatchedEnds!=0)
            throw new IllegalStateException("validation timer is unbalanced at the synchronous tick boundary: "+validationHealth(w));
    }
    static void checkValidationWindow(Work w) {
        checkValidationTick(w);
        for(int i=0;i<w.validationFamilyBegins.length;i++)if(w.validationFamilyBegins[i]!=w.validationFamilyEnds[i])
            throw new IllegalStateException("validation timer family "+i+" is unbalanced: "+validationHealth(w));
        if(w.spent>w.privateExpanded&&(w.validationIntervals==0||w.validationWallNanos<=0))
            throw new IllegalStateException("actual validation expansions have no closed positive timing interval: "+validationHealth(w));
        // 每次有额度的起步和每次途中命中都必须经过完整的 borrowAfter。
        if(w.awaitingCorridorGrant||w.validationFamilyBegins[3]<w.fundedCorridors+w.publications.opportunityMetadataMatches)
            throw new IllegalStateException("corridor grant or validation timer missing: funded="+w.fundedCorridors+", inFlight="+w.publications.opportunityMetadataMatches+", "+validationHealth(w));
    }
    private static String validationHealth(Work w) {
        return "begins="+w.validationBegins+", ends="+w.validationEnds+", depth="+w.validationDepth+", unmatchedEnds="+w.validationUnmatchedEnds
                +", openBoundaries="+w.validationOpenBoundaries+", intervals="+w.validationIntervals+", nanos="+w.validationWallNanos
                +", familyBegins="+java.util.Arrays.toString(w.validationFamilyBegins)+", familyEnds="+java.util.Arrays.toString(w.validationFamilyEnds);
    }
    static void report(String tag,Work w,long cpuNanos) {
        if(java.util.Arrays.stream(w.stageExpanded).sum()!=w.privateExpanded||java.util.Arrays.stream(w.stageNanos).sum()!=w.privateWallNanos)
            throw new IllegalStateException("search stage counters do not conserve the observed private work");
        String[] stages={"walk","wideWalk","jump","edit"};
        for(int i=0;i<stages.length;i++)SoldierGameTests.log("AC-NAV-STAGE %s stage=%s created=%d expanded=%d wallNs=%d found=%d partial=%d exhausted=%d; observed production stages, unfinished work remains included",tag,
                stages[i],w.stageCreated[i],w.stageExpanded[i],w.stageNanos[i],w.stageEnded[i][1],w.stageEnded[i][2],w.stageEnded[i][3]);
        SharedNavPublicationProbe.report(tag,w.publications);
        SoldierGameTests.log("AC-NAV-VALIDATION %s validationBegins=%d validationEnds=%d validationIntervals=%d validationDepth=%d validationMaxDepth=%d validationUnmatchedEnds=%d validationOpenBoundaries=%d strictValidateBegins=%d strictValidateEnds=%d strictSegmentBegins=%d strictSegmentEnds=%d corridorShortBegins=%d corridorShortEnds=%d corridorFullBegins=%d corridorFullEnds=%d validationAndCorridorLookupWallNs=%d; descriptor-specific hooks, outermost synchronous interval counted once",tag,
                w.validationBegins,w.validationEnds,w.validationIntervals,w.validationDepth,w.validationMaxDepth,w.validationUnmatchedEnds,w.validationOpenBoundaries,
                w.validationFamilyBegins[0],w.validationFamilyEnds[0],w.validationFamilyBegins[1],w.validationFamilyEnds[1],
                w.validationFamilyBegins[2],w.validationFamilyEnds[2],w.validationFamilyBegins[3],w.validationFamilyEnds[3],w.validationWallNanos);
        SoldierGameTests.log("AC-NAV-WORK %s spentExpanded=%d privateExpanded=%d validationExpanded=%d privateWallNs=%d validationAndCorridorLookupWallNs=%d allNavigationWallNs=%d sampledServerThreadCpuNs=%d strictLookups=%d strictHits=%d corridorMetadataCalls=%d corridorEligible=%d grants=%d zeroGrants=%d maxTickSpent=%d actualQueries=%d actualFarQueries=%d distinctQueriedNoiseSeedsUpTo64=%d; actual production calls, validationExpanded=spent-private; CPU is START->END current server thread or -1 if unavailable",tag,
                w.spent,w.privateExpanded,w.spent-w.privateExpanded,w.privateWallNanos,w.validationWallNanos,w.navigationWallNanos,cpuNanos,
                w.strictLookups,w.strictHits,w.corridorMetadataCalls,w.corridorEligible,w.grants,w.zeroGrants,w.maxTickSpent,w.queries,w.farQueries,w.distinctSeeds);
    }
}
