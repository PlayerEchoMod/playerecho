package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class SpatialGridSparseTest {
    /** Frozen pre-optimization query, including signed-cell traversal and strict vertical boundary. */
    private static final class Reference {
        final Map<Long,List<SpatialGrid.Entry<Integer>>> cells=new HashMap<>();
        void add(int id,double x,double y,double z){
            cells.computeIfAbsent(key(cell(x),cell(z)),k->new ArrayList<>()).add(new SpatialGrid.Entry<>(id,x,y,z,id));
        }
        void clear(){cells.clear();}
        List<SpatialGrid.Entry<Integer>> query(double x,double y,double z,double r,double height,boolean horizontal){
            var out=new ArrayList<SpatialGrid.Entry<Integer>>();double r2=r*r;
            for(int cx=cell(x-r);cx<=cell(x+r);cx++)for(int cz=cell(z-r);cz<=cell(z+r);cz++){
                var column=cells.get(key(cx,cz));if(column==null)continue;
                for(var e:column){double dx=e.x()-x,dy=e.y()-y,dz=e.z()-z;
                    if(Math.abs(dy)<height&&dx*dx+dz*dz+(horizontal?0:dy*dy)<=r2)out.add(e);
                }
            }
            return out;
        }
        static int cell(double x){return Math.floorDiv((int)Math.floor(x),SpatialGrid.CELL);}
        static long key(int x,int z){return ((long)x<<32)^(z&0xffffffffL);}
        static long probes(double x,double z,double r){return ((long)cell(x+r)-cell(x-r)+1)*((long)cell(z+r)-cell(z-r)+1);}
    }
    private static void add(SpatialGrid g,Reference ref,int id,double x,double y,double z){g.add(id,x,y,z,id);ref.add(id,x,y,z);}
    private static long same(SpatialGrid g,Reference ref,double x,double y,double z,double r,double h,boolean horizontal){
        var actual=new ArrayList<SpatialGrid.Entry<Integer>>();long probes=g.<Integer>queryColumns(x,y,z,r,h,horizontal,actual::add);
        assertEquals(ref.query(x,y,z,r,h,horizontal),actual,"ordered entry sequence must match the old query");
        var publicOut=new ArrayList<SpatialGrid.Entry<Integer>>();
        if(horizontal)g.<Integer>queryHorizontal(x,y,z,r,h,publicOut::add);else g.<Integer>query(x,y,z,r,publicOut::add);
        assertEquals(actual,publicOut);return probes;
    }

    @Test void sparseSignedCellsKeepCxThenCzThenInsertionOrderIncludingDuplicateIds(){
        var g=new SpatialGrid();var ref=new Reference();
        double[][] at={{16,0,16},{-16,0,16},{0,0,0},{-16,0,-16},{16,0,-16},{-.001,0,-.001},{-16,0,-15}};
        for(int i=0;i<at.length;i++)add(g,ref,i,at[i][0],at[i][1],at[i][2]);
        add(g,ref,0,-16,0,-16);
        assertTrue(same(g,ref,0,0,0,144,Double.POSITIVE_INFINITY,false)<361);
        var first=new ArrayList<SpatialGrid.Entry<Integer>>();g.<Integer>query(0,0,0,144,first::add);
        var repeated=new ArrayList<SpatialGrid.Entry<Integer>>();g.<Integer>query(0,0,0,144,repeated::add);
        for(int i=0;i<first.size();i++)assertSame(first.get(i),repeated.get(i),"cached columns retain original entry objects");
    }

    @Test void radiusCellAndStrictHeightBoundariesMatchForSphereAndCylinder(){
        var g=new SpatialGrid();var ref=new Reference();int id=0;
        for(double x:new double[]{-32,-16,-.001,0,16,32})for(double y:new double[]{-2,-1,0,1,2})
            for(double z:new double[]{-16,0,16})add(g,ref,id++,x,y,z);
        for(double r:new double[]{0,1,16,32,144})for(double y:new double[]{-1,0,1}){
            same(g,ref,0,y,0,r,Double.POSITIVE_INFINITY,false);
            for(double height:new double[]{0,1,2,Double.POSITIVE_INFINITY})same(g,ref,0,y,0,r,height,true);
        }
    }

    @Test void denseSmallQueriesKeepTheOriginalLookupPath(){
        var g=new SpatialGrid();var ref=new Reference();int id=0;
        for(int x=-8;x<=8;x++)for(int z=-8;z<=8;z++)add(g,ref,id++,x*16,0,z*16);
        for(double r:new double[]{0,1,16,32})assertEquals(Reference.probes(0,0,r),same(g,ref,0,0,0,r,Double.POSITIVE_INFINITY,false));
    }

    @Test void cachedColumnsObserveSameColumnAppendsNewColumnsAndActualClearRebuildMovement(){
        var g=new SpatialGrid();var ref=new Reference();add(g,ref,1,0,0,0);same(g,ref,0,0,0,144,Double.POSITIVE_INFINITY,false);
        add(g,ref,2,1,0,1);same(g,ref,0,0,0,144,Double.POSITIVE_INFINITY,false);
        add(g,ref,3,-17,0,-17);same(g,ref,0,0,0,144,Double.POSITIVE_INFINITY,false);
        g.clear();ref.clear();assertEquals(0,g.size());assertEquals(0,same(g,ref,0,0,0,144,Double.POSITIVE_INFINITY,false));
        add(g,ref,2,80,4,80);assertEquals(1,g.size());same(g,ref,0,0,0,144,Double.POSITIVE_INFINITY,false);
    }

    @Test void independentWorldGridsAndRepeatedSameTickReadsDoNotShareOrInvalidateEachOther(){
        var a=new SpatialGrid();var ar=new Reference();var b=new SpatialGrid();var br=new Reference();
        add(a,ar,1,-16,0,0);add(b,br,1,16,0,0);
        for(int i=0;i<20;i++){same(a,ar,0,0,0,144,Double.POSITIVE_INFINITY,false);same(b,br,0,0,0,144,Double.POSITIVE_INFINITY,false);}
        a.clear();ar.clear();add(a,ar,2,1000,0,1000);
        same(a,ar,0,0,0,144,Double.POSITIVE_INFINITY,false);same(b,br,0,0,0,144,Double.POSITIVE_INFINITY,false);
    }

    @Test void movingAddedAndRemovedActorsMatchAcrossManyRebuiltIndexVersions(){
        var random=new Random(1104);var g=new SpatialGrid();var ref=new Reference();
        for(int tick=0;tick<40;tick++){
            g.clear();ref.clear();int count=40+random.nextInt(61);
            for(int id=0;id<count;id++)add(g,ref,id,random.nextDouble()*512-256,random.nextDouble()*40-20,random.nextDouble()*512-256);
            for(int query=0;query<30;query++){
                double x=random.nextDouble()*256-128,z=random.nextDouble()*256-128,y=random.nextDouble()*20-10;
                double r=new double[]{3.3,16,32,144,240}[query%5];boolean horizontal=(query&1)==0;
                same(g,ref,x,y,z,r,horizontal?4:Double.POSITIVE_INFINITY,horizontal);
            }
        }
    }

    @Test void reentrantColumnChangesResumeTheOriginalLoopCursorRatherThanAStaleCachedList(){
        var g=new SpatialGrid();g.add(1,-64,0,-64,1);g.add(2,64,0,64,2);
        var seen=new ArrayList<Integer>();
        g.query(0,0,0,144,e->{seen.add(e.id());if(e.id()==1){
            g.add(3,-48,0,-48,3);
            g.query(0,0,0,144,nested->{}); // A nested read may rebuild the cache before the outer read resumes.
        }});
        assertEquals(List.of(1,3,2),seen,"new future columns must be visible at the old dense-loop cursor");
        g.clear();g.add(1,-64,0,-64,1);g.add(4,-63,0,-63,4);g.add(2,64,0,64,2);seen.clear();
        g.query(0,0,0,144,e->{seen.add(e.id());if(e.id()==1){g.clear();g.add(5,64,0,64,5);}});
        assertEquals(List.of(1,4,5),seen,"clear does not erase the old list currently being visited, but replaces future columns");
    }

    @Test void fixedFiftyBotMatricesReduceColumnProbesWithoutChangingAnyOrderedResult(){
        for(int targets:new int[]{1,10,50}){
            var g=new SpatialGrid();var ref=new Reference();
            for(int id=0;id<50;id++)add(g,ref,id,(id%10)*2,0,(id/10)*2);
            for(int id=0;id<targets;id++)add(g,ref,1000+id,64+(id%10)*2,0,(id/10)*2);
            long oldProbes=0,newProbes=0;
            for(int id=0;id<50;id++){
                double x=(id%10)*2,z=(id/10)*2;
                oldProbes+=Reference.probes(x,z,144);newProbes+=same(g,ref,x,0,z,144,Double.POSITIVE_INFINITY,false);
            }
            assertEquals(18050,oldProbes);assertEquals(targets==1?150:200,newProbes);
            System.out.printf("SPATIAL-SPARSE bots=50 targets=%d radius=144 oldColumns=%d newColumns=%d orderedMatches=50%n",targets,oldProbes,newProbes);
        }
    }
}
