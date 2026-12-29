package io.github.noncontextual.playerecho.brain.mech;

import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** P4: shared cell / geometry caches invalidated per 16³ section on block change instead of a ten-tick full clear. */
class SectionInvalidationTest {
    /** Toy world: solid blocks; standable = feet and head free, floor solid; body clear = no solid in the live scan range */
    private static final class World {
        final LongOpenHashSet solid=new LongOpenHashSet();
        int standReads,bodyReads;
        boolean solid(int x,int y,int z) {return solid.contains(BlockPos.asLong(x,y,z));}
        boolean standable(int x,int y,int z) {standReads++;return !solid(x,y,z)&&!solid(x,y+1,z)&&solid(x,y-1,z);}
        boolean clear(AABB body) {
            bodyReads++;
            for(int x=(int)Math.floor(body.minX)-1;x<=(int)Math.floor(body.maxX)+1;x++)
                for(int y=(int)Math.floor(body.minY)-1;y<=(int)Math.floor(body.maxY);y++)
                    for(int z=(int)Math.floor(body.minZ)-1;z<=(int)Math.floor(body.maxZ)+1;z++)
                        if(solid(x,y,z)&&body.intersects(x,y,z,x+1,y+1,z+1))return false;
            return true;
        }
    }
    /** The McBlockGrid pattern: ask the memo, read live on a miss and remember */
    private static boolean standable(SliceGeometry g,World w,int x,int y,int z) {
        long key=BlockPos.asLong(x,y,z);int cached=g.standable(key);
        if(cached!=0)return cached==1;
        boolean r=w.standable(x,y,z);g.rememberStandable(key,r);return r;
    }
    private static boolean clear(SliceGeometry g,World w,AABB body) {
        int cached=g.collision(body.minX,body.minY,body.minZ,body.maxX,body.maxY,body.maxZ);
        if(cached!=0)return cached==1;
        boolean r=w.clear(body);g.rememberCollision(body,r);return r;
    }
    private static AABB body(int x,int y,int z) {return new AABB(x+.2,y+1e-5,z+.2,x+.8,y+1.8,z+.8);}
    private static SliceGeometry shared() {return new SliceGeometry(1<<20,true);}

    /** 11-13：分类只看自己这一格，方块变化只把这一格标回未知（以前丢整段，大批兵同时搭路时共享分类一直是冷的） */
    @Test void changingOneCellForgetsOnlyThatCellsClassification() {
        var cells=new SectionCells(64);
        int[][] at={{1,1,1},{15,15,15},{5,5,6},{16,1,1},{-1,1,1},{1,17,1},{1,1,-1}};
        for(int[] p:at)cells.put(p[0],p[1],p[2],Cell.SOLID);
        cells.put(5,5,5,Cell.SOLID);
        assertEquals(5,cells.sections());
        cells.invalidate(5,5,5);
        assertEquals(0,cells.get(5,5,5),"the changed cell must be asked again");
        for(int i=0;i<at.length;i++)assertEquals(Cell.SOLID,cells.get(at[i][0],at[i][1],at[i][2]),"other cell "+i+" must still hit");
        assertEquals(5,cells.sections());
        cells.invalidate(100,5,5);
        assertEquals(5,cells.sections(),"a change in a section nobody classified creates nothing");
    }

    @Test void changingOneCellDropsOnlyGeometryThatCanReadItAndNeighborSectionsStillHit() {
        var g=shared();var w=new World();
        g.readOnly(()->{
            for(int x=-20;x<=40;x+=4)w.solid.add(BlockPos.asLong(x,4,4));
            for(int x=-20;x<=40;x+=4){standable(g,w,x,5,4);clear(g,w,body(x,5,4));}
            int stands=w.standReads,bodies=w.bodyReads;
            g.invalidate(5,5,4);
            for(int x=-20;x<=40;x+=4){standable(g,w,x,5,4);clear(g,w,body(x,5,4));}
            int restands=w.standReads-stands,rebodies=w.bodyReads-bodies;
            // 16 entries over four x-sections. Node entries are dropped by key (11-13): only keys within three cells of x=5 (x = 4, 8).
            // Collision entries cannot be enumerated by key: the anchor sections that can reach x=5 (-1 and 0, x = -12..16) drop their collision tables.
            assertEquals(2,restands,"only the node keys that can read x=5 recompute");
            assertEquals(8,rebodies,"only the two anchor sections that can reach x=5 recompute");
            int afterRefill=w.standReads+w.bodyReads;
            standable(g,w,40,5,4);clear(g,w,body(40,5,4));standable(g,w,-20,5,4);clear(g,w,body(-20,5,4));
            assertEquals(afterRefill,w.standReads+w.bodyReads,"far neighbor sections must still hit");
            return null;
        });
    }

    /** Exhaustive across section corners (positive and negative): every cell an entry reads must invalidate it */
    @Test void everyCellInAnEntrysLiveScanInvalidatesIt() {
        for(int ox:new int[]{0,-16,16})for(int oy:new int[]{0,-64})
            for(int lx=13;lx<=18;lx++)for(int ly=13;ly<=18;ly++){
                int x=ox+lx,y=oy+ly,z=ox+lx;
                AABB b=new AABB(x+.2,y+1e-5,z-1+.2,x+1+.8,y+1.8,z+.8);
                for(int px=(int)Math.floor(b.minX)-1;px<=(int)Math.floor(b.maxX)+1;px++)
                    for(int py=(int)Math.floor(b.minY)-1;py<=(int)Math.floor(b.maxY);py++)
                        for(int pz=(int)Math.floor(b.minZ)-1;pz<=(int)Math.floor(b.maxZ)+1;pz++){
                            var g=shared();int fx=px,fy=py,fz=pz;
                            g.readOnly(()->{
                                g.rememberCollision(b,true);g.rememberStand(BlockPos.asLong(x,y,z),y);
                                g.invalidate(fx,fy,fz);
                                assertEquals(0,g.collision(b),"collision entry must drop for change at "+fx+","+fy+","+fz);
                                return null;
                            });
                        }
                // node entries: key (x, y, z) reads x-1..x+2, y-1..y+2, z-2..z+2
                for(int px=x-1;px<=x+2;px++)for(int py=y-1;py<=y+2;py++)for(int pz=z-2;pz<=z+2;pz++){
                    var g=shared();int fx=px,fy=py,fz=pz;long key=BlockPos.asLong(x,y,z);
                    g.readOnly(()->{
                        g.rememberStandable(key,true);g.rememberWalk(key,1,true);g.rememberStand(key,y+.5);
                        g.invalidate(fx,fy,fz);
                        assertEquals(0,g.standable(key));assertEquals(0,g.walk(key,1));assertTrue(Double.isNaN(g.stand(key)));
                        return null;
                    });
                }
            }
    }

    @Test void afterAnInvalidatedChangeStandableAndCollisionAreRecomputedFromTheNewWorld() {
        var g=shared();var w=new World();
        w.solid.add(BlockPos.asLong(3,4,3));
        g.readOnly(()->{
            assertTrue(standable(g,w,3,5,3));assertTrue(clear(g,w,body(3,5,3)));
            int reads=w.standReads+w.bodyReads;
            assertTrue(standable(g,w,3,5,3));assertTrue(clear(g,w,body(3,5,3)));
            assertEquals(reads,w.standReads+w.bodyReads,"unchanged world must hit across slices");
            return null;
        });
        // A block appears at head height (someone else placed it): the mixin reports it, the next slice sees it.
        w.solid.add(BlockPos.asLong(3,6,3));g.invalidate(3,6,3);
        g.readOnly(()->{
            assertFalse(standable(g,w,3,5,3),"standable must follow the new head block");
            assertFalse(clear(g,w,body(3,5,3)),"collision must follow the new head block");
            return null;
        });
        // Floor removed (explosion): drop and recompute again.
        w.solid.remove(BlockPos.asLong(3,6,3));w.solid.remove(BlockPos.asLong(3,4,3));g.invalidate(3,4,3);g.invalidate(3,6,3);
        g.readOnly(()->{
            assertFalse(standable(g,w,3,5,3),"no floor any more");
            assertTrue(clear(g,w,body(3,5,3)));
            return null;
        });
    }

    @Test void draftReadersMatchPeekAcrossSectionEdgesAndUnknownCells() {
        var cells=new SectionCells(16);
        int[][] at={{-17,0,0},{-16,0,0},{-1,0,0},{0,0,0},{15,0,0},{16,0,0},{0,-1,0},{0,0,16}};
        for(int i=0;i<at.length;i++) {
            int[] p=at[i];
            cells.put(p[0],p[1],p[2],i%2==0 ? Cell.SOLID|Cell.UNBREAKABLE : Cell.WATER);
        }
        var a=cells.new DraftReader();
        var b=cells.new DraftReader();
        for(int[] p:at) {
            int x=p[0],y=p[1],z=p[2];
            assertEquals(cells.peek(x,y,z),a.peek(x,y,z));
            assertEquals(Cell.WATER,b.peek(0,0,0));
            assertEquals(0,a.peek(x,y+2,z));
            assertEquals(cells.peek(x,y,z),a.peek(x,y,z));
        }
        assertEquals(0,a.peek(100,0,0));
        assertEquals(0,a.peek(100,0,0));
    }

    @Test void draftReadsTheCurrentCellAndTheNextDraftStartsWithTheCurrentSection() {
        var cells=new SectionCells(1);
        cells.put(0,0,0,Cell.OPEN);
        var draft=cells.new DraftReader();
        assertEquals(Cell.OPEN,draft.peek(0,0,0));
        cells.invalidate(0,0,0);
        assertEquals(0,draft.peek(0,0,0));
        cells.put(0,0,0,Cell.DOOR);
        assertEquals(Cell.DOOR,draft.peek(0,0,0));
        cells.dropSection(SectionCells.section(0,0,0));
        cells.put(0,0,0,Cell.SOLID);
        assertEquals(Cell.SOLID,cells.new DraftReader().peek(0,0,0));
        cells.put(16,0,0,Cell.OPEN);
        assertEquals(0,cells.new DraftReader().peek(0,0,0));
    }

    @Test void unloadedIsNeverStoredInTheSharedClassification() {
        var cells=new SectionCells(64);
        cells.put(2,2,2,Cell.UNLOADED);
        assertEquals(0,cells.get(2,2,2),"UNLOADED must be asked again on the next query");
        assertEquals(0,cells.sections(),"UNLOADED must not even create a bucket");
        cells.put(2,2,2,Cell.SOLID);
        assertEquals(Cell.SOLID,cells.get(2,2,2),"once the chunk is loaded its real class is kept");
    }

    @Test void overflowStartsOverInsteadOfFreezingTheCache() {
        var cells=new SectionCells(4);
        for(int i=0;i<4;i++)cells.put(i*16,0,0,Cell.OPEN);
        cells.put(64,0,0,Cell.SOLID);
        assertEquals(1,cells.sections());assertEquals(Cell.SOLID,cells.get(64,0,0));assertEquals(0,cells.get(0,0,0));
        var g=new SliceGeometry(8,true);
        g.readOnly(()->{
            for(int i=0;i<8;i++)g.rememberStand(BlockPos.asLong(i*16,0,0),0);
            assertEquals(8,g.sharedSize());
            g.rememberStand(BlockPos.asLong(200,0,0),1);
            assertEquals(1,g.sharedSize());assertEquals(1,g.stand(BlockPos.asLong(200,0,0)));
            return null;
        });
    }

    @Test void sharedEntriesOutliveTheSliceButNotTheScopeDepthRule() {
        var g=shared();long key=BlockPos.asLong(1,2,3);
        g.readOnly(()->{g.rememberStandable(key,true);return null;});
        assertEquals(0,g.standable(key),"outside a read-only slice nothing is answered");
        g.readOnly(()->{assertEquals(1,g.standable(key),"a shared entry survives the slice end");return null;});
    }
}
