package io.github.noncontextual.playerecho.brain.mech;

import it.unimi.dsi.fastutil.Hash;
import it.unimi.dsi.fastutil.objects.Object2ByteOpenCustomHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SliceGeometryTest {
    private static final AABB BODY=new AABB(.2,.00001,.2,.8,1.8,.8);
    private static final class Live {
        double height;
        boolean clear;
        int heights,collisions;
    }
    private static double height(SliceGeometry memo,long key,Live live) {
        double cached=memo.stand(key);if(!Double.isNaN(cached))return cached;
        live.heights++;memo.rememberStand(key,live.height);return live.height;
    }
    private static boolean clear(SliceGeometry memo,AABB body,Live live) {
        int cached=memo.collision(body);if(cached!=0)return cached==1;
        live.collisions++;memo.rememberCollision(body,live.clear);return live.clear;
    }
    @Test void repeatedSynchronousQueriesMatchLiveValuesWhileReadingEachGeometryOnlyOnce() {
        var memo=new SliceGeometry();var live=new Live();live.height=0;live.clear=false;
        assertEquals(0,height(memo,1,live));assertEquals(0,height(memo,1,live));
        assertFalse(clear(memo,BODY,live));assertFalse(clear(memo,BODY,live));
        assertEquals(2,live.heights);assertEquals(2,live.collisions);
        memo.readOnly(()->{
            for(int i=0;i<100;i++){
                assertEquals(live.height,height(memo,1,live));
                assertEquals(live.clear,clear(memo,new AABB(.2,.00001,.2,.8,1.8,.8),live));
            }
            return null;
        });
        assertEquals(3,live.heights);assertEquals(3,live.collisions,"equal-valued Boxes must share a cached false result");
    }
    @Test void scopeExitSeesChangesWithoutWaitingForAnotherWorldTick() {
        var memo=new SliceGeometry();var live=new Live();
        memo.readOnly(()->{assertEquals(0,height(memo,8,live));assertFalse(clear(memo,BODY,live));return null;});
        live.height=.5;live.clear=true;
        memo.readOnly(()->{assertEquals(.5,height(memo,8,live));assertTrue(clear(memo,BODY,live));return null;});
        assertEquals(2,live.heights);assertEquals(2,live.collisions);
        assertTrue(Double.isNaN(memo.stand(8)));assertEquals(0,memo.collision(BODY));
    }
    @Test void nestedAndExceptionalCallsDoNotLoseTheOuterScopeOrLeakResultsAfterIt() {
        var memo=new SliceGeometry();var live=new Live();live.height=.25;live.clear=true;
        assertThrows(IllegalStateException.class,()->memo.readOnly(()->{
            assertEquals(.25,height(memo,1,live));assertTrue(clear(memo,BODY,live));
            assertThrows(IllegalArgumentException.class,()->memo.readOnly(()->{
                assertEquals(.25,height(memo,1,live));assertTrue(clear(memo,BODY,live));throw new IllegalArgumentException();
            }));
            assertEquals(.25,height(memo,1,live));assertTrue(clear(memo,BODY,live));
            assertEquals(1,live.heights);assertEquals(1,live.collisions);throw new IllegalStateException();
        }));
        live.height=.9375;live.clear=false;
        memo.readOnly(()->{assertEquals(.9375,height(memo,1,live));assertFalse(clear(memo,BODY,live));return null;});
        assertEquals(2,live.heights);assertEquals(2,live.collisions);
    }
    @Test void eachCacheStopsGrowingAt4096WithoutDroppingQueriesOrChangingTheirResults() {
        var memo=new SliceGeometry();var live=new Live();live.height=1.5;live.clear=true;
        memo.readOnly(()->{
            for(int i=0;i<4096;i++){
                assertEquals(1.5,height(memo,i,live));assertTrue(clear(memo,new AABB(i,0,0,i+1,1,1),live));
            }
            assertEquals(4096,live.heights);assertEquals(4096,live.collisions);
            height(memo,0,live);clear(memo,new AABB(0,0,0,1,1,1),live);
            assertEquals(4096,live.heights);assertEquals(4096,live.collisions);
            for(int i=0;i<2;i++){
                assertEquals(1.5,height(memo,4096,live));assertTrue(clear(memo,new AABB(4096,0,0,4097,1,1),live));
            }
            assertEquals(4098,live.heights);assertEquals(4098,live.collisions,"overflow keys must read through instead of expanding the memo");
            return null;
        });
        live.height=2;live.clear=false;
        memo.readOnly(()->{assertEquals(2,height(memo,0,live));assertFalse(clear(memo,new AABB(0,0,0,1,1,1),live));return null;});
        assertEquals(4099,live.heights);assertEquals(4099,live.collisions);
    }
    // DRAFTCOLUMN1228 Model only a full-cube floor and two air cells.
    private static int flatReads(SliceGeometry memo,AABB body) {
        int low=(int)Math.floor(body.minY)-1,high=(int)Math.floor(body.maxY),reads=0;
        assertTrue(memo.draftFloorBand(low,high));
        for(int x=(int)Math.floor(body.minX)-1;x<=(int)Math.floor(body.maxX)+1;x++)
            for(int z=(int)Math.floor(body.minZ)-1;z<=(int)Math.floor(body.maxZ)+1;z++){
                long key=BlockPos.asLong(x,low+1,z);
                assertFalse(CollisionGeometry.fullCubeIntersects(x,low,z,body));
                if(!memo.draftFloor(key)){memo.rememberDraftFloor(key);reads++;}
            }
        return reads;
    }
    @Test void draftFloorMatchesAllEightFlatSweepsAcrossChunkEdges() {
        var memo=new SliceGeometry();
        for(int origin:new int[]{-17,-1,15})memo.readOnly(()->{
            int reads=0;
            for(int x=origin-1;x<=origin+1;x++)for(int z=origin-1;z<=origin+1;z++){
                if(x==origin&&z==origin)continue;
                reads+=flatReads(memo,new AABB(x+.2,-63.99999,z+.2,x+.8,-62.2,z+.8));
                reads+=flatReads(memo,new AABB(Math.min(x,origin)+.2,-63.99999,Math.min(z,origin)+.2,
                        Math.max(x,origin)+.8,-62.2,Math.max(z,origin)+.8));
            }
            assertEquals(25,reads);
            assertEquals(0,flatReads(memo,new AABB(origin+.2,-63.875,origin+.2,origin+.8,-62.075,origin+.8)));
            assertFalse(memo.draftFloorBand(-65,-62),"the raised body reads a fourth layer");
            assertFalse(memo.draftFloor(BlockPos.asLong(origin,-63,origin)));
            return null;
        });
    }
    @Test void draftFloorIsIndependentOfWalkStandAndDangerAndDoesNotSurviveTheSlice() {
        var memo=new SliceGeometry(1,false);
        long key=BlockPos.asLong(15,64,0);
        memo.readOnly(()->{
            memo.rememberStandable(key,true);
            for(int d=0;d<4;d++)memo.rememberWalk(key,d,d%2==0);
            assertFalse(memo.draftFloor(key),"standable endpoints do not prove a clear sweep");
            memo.rememberDraftFloor(key);memo.rememberDanger(key,false);
            assertTrue(memo.draftFloor(key));assertEquals(1,memo.standable(key));assertEquals(2,memo.danger(key));
            for(int d=0;d<4;d++)assertEquals(d%2+1,memo.walk(key,d));
            memo.rememberDraftFloor(key+1);assertFalse(memo.draftFloor(key+1));
            return null;
        });
        memo.readOnly(()->{assertFalse(memo.draftFloor(key));return null;});
        var shared=new SliceGeometry(8,true);
        shared.readOnly(()->{assertFalse(shared.draftFloorBand(63,65));shared.rememberDraftFloor(key);assertFalse(shared.draftFloor(key));return null;});
    }

    private static final class CountingKeys implements Hash.Strategy<AABB> {
        final boolean mixed;
        long comparisons;
        CountingKeys(boolean mixed) {this.mixed=mixed;}
        @Override public int hashCode(AABB body) {return mixed?SliceGeometry.BOX_KEYS.hashCode(body):body==null?0:body.hashCode();}
        @Override public boolean equals(AABB a,AABB b) {comparisons++;return a==b||a!=null&&a.equals(b);}
    }
    private static AABB translatedBody(int ox,int oz,int x,int z,int shape) {
        return new AABB(ox+x+.2,1.00001,oz+z+.2,ox+x+(shape&1)+.8,2.8,oz+z+(shape>>>1)+.8);
    }
    @Test void translatedBodyAndSweepKeysKeepExactResultsWithoutLongEqualityProbeChains() {
        for(int[] origin:new int[][]{{0,0},{-10587333,4964595},{10587333,-4964595},{-29990000,29990000}}){
            var vanillaKeys=new CountingKeys(false);var mixedKeys=new CountingKeys(true);
            var vanilla=new Object2ByteOpenCustomHashMap<AABB>(4096,vanillaKeys);
            var mixed=new Object2ByteOpenCustomHashMap<AABB>(4096,mixedKeys);
            for(int x=0;x<32;x++)for(int z=0;z<32;z++)for(int shape=0;shape<4;shape++){
                AABB body=translatedBody(origin[0],origin[1],x,z,shape);
                byte value=(byte)(1+((x+z+shape)&1));vanilla.put(body,value);mixed.put(body,value);
            }
            for(int x=0;x<32;x++)for(int z=0;z<32;z++)for(int shape=0;shape<4;shape++){
                AABB equalCopy=translatedBody(origin[0],origin[1],x,z,shape);
                assertEquals(vanilla.getByte(equalCopy),mixed.getByte(equalCopy));
                assertEquals(1+((x+z+shape)&1),mixed.getByte(equalCopy));
            }
            assertEquals(4096,mixed.size());
            assertTrue(mixedKeys.comparisons<4096*10L,"bounded probe work for translated body and sweep keys");
            if(origin[0]!=0)assertTrue(mixedKeys.comparisons*10<vanillaKeys.comparisons,
                    "large-coordinate equality probes: old="+vanillaKeys.comparisons+" mixed="+mixedKeys.comparisons);
        }
    }
    @Test void customKeysPreserveBoxEqualityIncludingSignedZeroAndCanonicalNan() {
        AABB positive=new AABB(0.,0.,0.,1.,1.,1.);
        AABB negative=new AABB(-0.,0.,0.,1.,1.,1.);
        AABB nanA=new AABB(Double.longBitsToDouble(0x7ff8000000000001L),0,0,1,1,1);
        AABB nanB=new AABB(Double.longBitsToDouble(0x7ff8000000000002L),0,0,1,1,1);
        AABB[] boxes={positive,negative,nanA,nanB,null};
        for(AABB a:boxes)for(AABB b:boxes){
            boolean equal=a==b||a!=null&&a.equals(b);
            assertEquals(equal,SliceGeometry.BOX_KEYS.equals(a,b));
            if(equal)assertEquals(SliceGeometry.BOX_KEYS.hashCode(a),SliceGeometry.BOX_KEYS.hashCode(b));
        }
        assertNotEquals(positive,negative);assertEquals(nanA,nanB);
        var memo=new SliceGeometry();
        memo.readOnly(()->{
            memo.rememberCollision(positive,true);memo.rememberCollision(negative,false);memo.rememberCollision(nanA,false);
            assertEquals(1,memo.collision(positive));assertEquals(2,memo.collision(negative));assertEquals(2,memo.collision(nanB));
            return null;
        });
        assertEquals(0,memo.collision(nanB));
    }
    @Test void rawCoordinateLookupKeepsStoredKeysImmutableAcrossManyDifferentQueries() {
        var memo=new SliceGeometry();
        memo.readOnly(()->{
            for(int i=0;i<256;i++)memo.rememberCollision(new AABB(-10587333+i+.2,1.00001,4964595+.2,-10587333+i+.8,2.8,4964595+.8),(i&1)==0);
            for(int pass=0;pass<3;pass++)for(int i=255;i>=0;i--){
                assertEquals((i&1)==0?1:2,memo.collision(-10587333+i+.2,1.00001,4964595+.2,-10587333+i+.8,2.8,4964595+.8));
                assertEquals(0,memo.collision(-10587333+i+.2,1.00001,4964596+.2,-10587333+i+.8,2.8,4964596+.8));
                assertEquals((i&1)==0?1:2,memo.collision(new AABB(-10587333+i+.2,1.00001,4964595+.2,-10587333+i+.8,2.8,4964595+.8)));
            }
            return null;
        });
        assertEquals(0,memo.collision(-10587333+.2,1.00001,4964595+.2,-10587333+.8,2.8,4964595+.8));
        memo.readOnly(()->{assertEquals(0,memo.collision(-10587333+.2,1.00001,4964595+.2,-10587333+.8,2.8,4964595+.8));return null;});
    }
    @Test void rawQueryCanonicalizationMatchesTheActualBoxConstructorAndIeeeEquality() {
        double nanA=Double.longBitsToDouble(0x7ff8000000000001L),nanB=Double.longBitsToDouble(0x7ff8000000000002L);
        double[][] coordinates={{.2,.00001,.2,.8,1.8,.8},{.8,1.8,.8,.2,.00001,.2},
                {0,0,0,1,1,1},{-0.,0,0,1,1,1},{1,1,1,-0.,0,0},
                {nanA,0,0,1,1,1},{nanB,0,0,1,1,1},
                {Double.NEGATIVE_INFINITY,-1,-1,Double.POSITIVE_INFINITY,1,1}};
        var expected=new java.util.HashMap<AABB,Integer>();var memo=new SliceGeometry();
        memo.readOnly(()->{
            for(int i=0;i<coordinates.length;i++){
                double[] c=coordinates[i];AABB box=new AABB(c[0],c[1],c[2],c[3],c[4],c[5]);
                memo.rememberCollision(box,(i&1)==0);expected.put(box,(i&1)==0?1:2);
            }
            for(double[] c:coordinates){
                AABB box=new AABB(c[0],c[1],c[2],c[3],c[4],c[5]);
                assertEquals(expected.get(box).intValue(),memo.collision(c[0],c[1],c[2],c[3],c[4],c[5]));
                assertEquals(memo.collision(box),memo.collision(c[3],c[4],c[5],c[0],c[1],c[2]));
            }
            return null;
        });
    }
    @Test void rawQueriesKeepThe4096EntryBoundAndNestedExceptionalScopeLifetime() {
        var memo=new SliceGeometry();
        assertThrows(IllegalStateException.class,()->memo.readOnly(()->{
            for(int x=0;x<4096;x++)memo.rememberCollision(new AABB(x,0,0,x+1,1,1),true);
            memo.rememberCollision(new AABB(4096,0,0,4097,1,1),false);
            assertEquals(0,memo.collision(4096,0,0,4097,1,1));
            assertEquals(1,memo.collision(0,0,0,1,1,1));
            assertThrows(IllegalArgumentException.class,()->memo.readOnly(()->{
                assertEquals(1,memo.collision(4095,0,0,4096,1,1));throw new IllegalArgumentException();
            }));
            assertEquals(1,memo.collision(0,0,0,1,1,1));throw new IllegalStateException();
        }));
        assertEquals(0,memo.collision(0,0,0,1,1,1));
        memo.readOnly(()->{
            assertEquals(0,memo.collision(0,0,0,1,1,1));
            memo.rememberCollision(new AABB(0,0,0,1,1,1),false);assertEquals(2,memo.collision(0,0,0,1,1,1));return null;
        });
    }
}
