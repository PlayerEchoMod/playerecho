package io.github.noncontextual.playerecho.brain.control.nav;

import java.util.*;

/** Local, observable improvements; execution and material accounting belong to the host. */
public final class RoadPlanner {
    public enum Kind { LINK, WIDEN, ROUGH }
    public record Work(Kind kind,int x,int y,int z) {}
    public interface Grid {
        boolean floor(int x,int y,int z);
        boolean air(int x,int y,int z);
        boolean free(int x,int y,int z);
    }
    private static final int[][] DIR={{1,0},{-1,0},{0,1},{0,-1}};
    private RoadPlanner() {}

    public static List<Work> candidates(Grid g,int x,int feetY,int z) {
        var out=new ArrayList<Work>();int y=feetY-1;
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++) {
            int distance=Math.abs(dx)+Math.abs(dz);if(distance==0||distance>2)continue;
            int a=x+dx,b=z+dz;
            if(!g.free(a,feetY,b))continue;
            Kind kind=floorKind(g,a,y,b);
            if(kind!=null)out.add(new Work(kind,a,y,b));
            if(rough(g,a,y,b))out.add(new Work(Kind.ROUGH,a,feetY,b));
        }
        return out;
    }
    public static boolean valid(Grid g,Work work,int x,int feetY,int z) {
        if(work==null||work.kind()==null)return false;
        long distance=Math.abs((long)work.x()-x)+Math.abs((long)work.z()-z);
        if(distance==0||distance>2||work.y()!=(work.kind()==Kind.ROUGH?feetY:feetY-1)
                ||!g.free(work.x(),feetY,work.z()))return false;
        return work.kind()==Kind.ROUGH?rough(g,work.x(),feetY-1,work.z())
                :floorKind(g,work.x(),feetY-1,work.z())==work.kind();
    }
    private static Kind floorKind(Grid g,int a,int y,int b) {
        if(!g.air(a,y,b)||!clear(g,a,y+1,b))return null;
        boolean widen=false;
        for(int[] d:DIR) {
            if(walk(g,a+d[0],y,b+d[1])&&walk(g,a-d[0],y,b-d[1])
                    &&!shortDetour(g,a+d[0],y,b+d[1],a-d[0],b-d[1]))return Kind.LINK;
            int rx=a+d[0],rz=b+d[1],px=-d[1],pz=d[0];
            if(!widen&&walk(g,rx,y,rz)&&walk(g,rx+px,y,rz+pz)&&walk(g,rx-px,y,rz-pz)
                    &&g.air(rx+d[0],y,rz+d[1])&&g.air(rx-d[0],y,rz-d[1]))widen=true;
        }
        return widen?Kind.WIDEN:null;
    }
    private static boolean rough(Grid g,int x,int y,int z) {
        return wide(g,x,y,z)&&clear(g,x,y+2,z);
    }
    private static boolean clear(Grid g,int x,int feetY,int z) {
        return g.air(x,feetY,z)&&g.air(x,feetY+1,z)&&g.air(x,feetY+2,z);
    }
    private static boolean walk(Grid g,int x,int y,int z) {return g.floor(x,y,z)&&clear(g,x,y+1,z);}
    private static boolean wide(Grid g,int x,int y,int z) {
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)if(!walk(g,x+dx,y,z+dz))return false;
        return true;
    }
    private static boolean shortDetour(Grid g,int sx,int y,int sz,int tx,int tz) {
        var queue=new ArrayDeque<int[]>();var seen=new HashSet<Long>();queue.add(new int[]{sx,sz,0});
        seen.add(io.github.noncontextual.playerecho.brain.core.CellKey.column(sx, sz));
        while(!queue.isEmpty()) {
            int[] n=queue.remove();
            if(n[0]==tx&&n[1]==tz)return true;if(n[2]>=4)continue;
            for(int[] d:DIR){
                int x=n[0]+d[0],z=n[1]+d[1];long key=io.github.noncontextual.playerecho.brain.core.CellKey.column(x, z);
                // This synchronous scan cannot observe terrain changes; test each cell once at its shortest depth.
                if(seen.add(key)&&walk(g,x,y,z))queue.add(new int[]{x,z,n[2]+1});
            }
        }
        return false;
    }
}
