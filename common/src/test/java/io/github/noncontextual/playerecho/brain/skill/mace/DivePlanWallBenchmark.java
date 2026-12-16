package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import java.util.List;
import java.lang.management.ManagementFactory;

/** Optional wall/allocation microbenchmark. No pass threshold, no native-world or cross-frame claim. */
public final class DivePlanWallBenchmark {
    private static volatile long consumed;
    private static long run(List<Snapshot> grid,boolean candidate,int count) {
        long value=0;
        for(int i=0;i<count;i++) {
            var s=grid.get((i*37)%grid.size());int boost=i%3==0?0:9,g=1+i%4;
            if(candidate) {var r=DivePlan.plan(s,g,i%5,boost,s.self.pitch,(i&1)==0?1:4);value^=Double.doubleToRawLongBits(r.score())+Double.doubleToRawLongBits(r.pitch())+r.swapIn();}
            else {var r=DivePlanReference.plan(s,g,i%5,boost,s.self.pitch,(i&1)==0?1:4);value^=Double.doubleToRawLongBits(r.score())+Double.doubleToRawLongBits(r.pitch())+r.swapIn();}
        }
        consumed=value;return value;
    }
    public static void main(String[] args) {
        int count=args.length==0?120:Integer.parseInt(args[0]);var grid=DivePlanExactTest.grid();
        for(int i=0;i<4;i++){run(grid,false,40);run(grid,true,40);}
        var bean=ManagementFactory.getThreadMXBean();var allocation=bean instanceof com.sun.management.ThreadMXBean a?a:null;
        if(allocation!=null&&allocation.isThreadAllocatedMemorySupported()&&!allocation.isThreadAllocatedMemoryEnabled())allocation.setThreadAllocatedMemoryEnabled(true);
        long id=Thread.currentThread().threadId();
        for(int group=0;group<4;group++)for(boolean candidate:new boolean[]{false,true,true,false}) {
            long bytes=allocation==null?-1:allocation.getThreadAllocatedBytes(id),cpu=bean.isCurrentThreadCpuTimeSupported()?bean.getCurrentThreadCpuTime():-1,start=System.nanoTime();
            long check=run(grid,candidate,count),wall=System.nanoTime()-start;
            long used=allocation==null?-1:allocation.getThreadAllocatedBytes(id)-bytes,elapsed=cpu<0?-1:bean.getCurrentThreadCpuTime()-cpu;
            System.out.printf(java.util.Locale.ROOT,"DIVE-PLAN-EXACT group=%d candidate=%s plans=%d wallNs=%d cpuNs=%d allocatedBytes=%d checksum=%016x%n",group,candidate,count,wall,elapsed,used,check);
        }
    }
}
