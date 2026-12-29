package io.github.noncontextual.playerecho.brain.mech;

import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ShortOpenHashMap;
import it.unimi.dsi.fastutil.Hash;
import it.unimi.dsi.fastutil.objects.Object2ByteOpenCustomHashMap;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;

/**
 * Geometry memo. A slice instance is cleared when its read-only slice ends. A shared instance (one per world,
 * {@link McBlockGrid}) lives across slices and ticks, bucketed by the 16³ section of each entry's anchor corner; a block
 * change drops only the buckets whose entries can read that block ({@link #invalidate}), instead of the former
 * ten-tick / every-own-edit full clear that made the next tick's searches start cold (11-04 P4).
 * Every entry reads blocks only inside [anchor, anchor + REACH] on each axis: node / stand entries keyed at (x, y, z)
 * anchor at (x, y, z) - NODE_MARGIN and read x-1..x+2, y-1..y+2, z-2..z+2 (standY of both walk ends plus the swept
 * body); collision entries anchor at the live scan's lower corner and are not shared when the scan exceeds REACH.
 */
final class SliceGeometry {
    static final int REACH = 8, NODE_MARGIN = 2;
    private static final double COORD_LIMIT = 1 << 25;
    private static final long NONE = Long.MIN_VALUE;
    private final int limit;
    private final boolean shared;
    private final Bucket local = new Bucket();
    private Long2ObjectOpenHashMap<Bucket> sections;
    private int size;
    private long lastKey = NONE;
    private Bucket last;

    private static final class Bucket {
        Long2DoubleOpenHashMap stands;
        Long2ShortOpenHashMap nodes;
        Object2ByteOpenCustomHashMap<Object> collisions;
        int size() {return (stands == null ? 0 : stands.size()) + (nodes == null ? 0 : nodes.size()) + (collisions == null ? 0 : collisions.size());}
        void clear() {if(stands!=null)stands.clear();if(collisions!=null)collisions.clear();if(nodes!=null)nodes.clear();}
    }

    SliceGeometry() {this(4096,false);}
    SliceGeometry(int limit,boolean shared) {this.limit=limit;this.shared=shared;}

    void clear() {
        local.clear();
        if(sections!=null)sections.clear();
        size=0;lastKey=NONE;last=null;
    }

    /** Shared only: block (x, y, z) changed; drop every bucket whose anchor lies in [p - REACH, p] on all axes */
    void invalidate(int x,int y,int z) {
        if(sections==null||sections.isEmpty())return;
        // 节点 / 站高条目按格记，键 (kx, ky, kz) 只读 kx-1..kx+2、ky-1..ky+2、kz-2..kz+2（类注释）：能读到 (x, y, z) 的键在
        // x-2..x+1、y-2..y+1、z-2..z+2 里；各放宽一格逐键删。以前丢整个 16³ 桶（最多 8 个），40 兵同时搭路时每 tick 都有方块变化，
        // 共享记忆等于一直是冷的，搜索每个节点都现读世界（作者 11-13 三版录像：0.9.x 每 tick 约 190 ms）
        for(int kx=x-3;kx<=x+3;kx++)for(int ky=y-3;ky<=y+2;ky++)for(int kz=z-3;kz<=z+3;kz++){
            long key=BlockPos.asLong(kx,ky,kz);
            Bucket b=sections.get(nodeSection(key));
            if(b==null)continue;
            if(b.nodes!=null&&b.nodes.containsKey(key)){b.nodes.remove(key);size--;}
            if(b.stands!=null&&b.stands.containsKey(key)){b.stands.remove(key);size--;}
        }
        // 碰撞条目按盒子记、枚举不出键：能读到这一格的锚点桶里的碰撞表整张丢（节点表留着，寻路主要查节点表）
        for(int sx=(x-REACH)>>4;sx<=x>>4;sx++)for(int sy=(y-REACH)>>4;sy<=y>>4;sy++)for(int sz=(z-REACH)>>4;sz<=z>>4;sz++){
            Bucket b=sections.get(SectionCells.section(sx,sy,sz));
            if(b==null||b.collisions==null)continue;
            size-=b.collisions.size();
            b.collisions.clear();
        }
    }

    void dropSection(long key) {
        if(sections==null)return;
        Bucket b=sections.remove(key);
        if(b!=null)size-=b.size();
        if(key==lastKey){lastKey=NONE;last=null;}
    }

    int sharedSize() {return size;}

    private static long nodeSection(long key) {
        return SectionCells.section((BlockPos.getX(key)-NODE_MARGIN)>>4,(BlockPos.getY(key)-NODE_MARGIN)>>4,
                (BlockPos.getZ(key)-NODE_MARGIN)>>4);
    }

    private static long collisionSection(double minX,double minY,double minZ,double maxX,double maxY,double maxZ) {
        if(!(Math.abs(minX)<COORD_LIMIT&&Math.abs(minY)<COORD_LIMIT&&Math.abs(minZ)<COORD_LIMIT
                &&Math.abs(maxX)<COORD_LIMIT&&Math.abs(maxY)<COORD_LIMIT&&Math.abs(maxZ)<COORD_LIMIT))return NONE;
        // Same cells McBlockGrid.liveCollisionClear scans.
        int x0=(int)Math.floor(minX)-1,y0=(int)Math.floor(minY)-1,z0=(int)Math.floor(minZ)-1;
        int x1=(int)Math.floor(maxX)+1,y1=(int)Math.floor(maxY),z1=(int)Math.floor(maxZ)+1;
        if(x1-x0>REACH||y1-y0>REACH||z1-z0>REACH)return NONE;
        return SectionCells.section(x0>>4,y0>>4,z0>>4);
    }

    /** Slice-local: the one bucket. Shared: the anchor's bucket, created only when remembering */
    private Bucket bucket(long section,boolean create) {
        if(!shared)return local;
        if(section==NONE)return null;
        // Rare overflow: start over (a squad's working set is far smaller than the limit).
        if(create&&size>=limit)clear();
        if(section==lastKey)return last;
        Bucket b=sections==null?null:sections.get(section);
        if(b==null){
            if(!create)return null;
            if(sections==null)sections=new Long2ObjectOpenHashMap<>();
            b=new Bucket();sections.put(section,b);
        }
        lastKey=section;last=b;
        return b;
    }
    private boolean full(int mapSize) {return !shared&&mapSize>=limit;}

    // Box's 31-fold int hash clusters translated grid boxes at large world coordinates.
    // Canonical double bits preserve Box.equals' NaN and signed-zero semantics.
    static final Hash.Strategy<AABB> BOX_KEYS=new Hash.Strategy<>() {
        @Override public int hashCode(AABB body) {
            if(body==null)return 0;
            return hash(body.minX,body.minY,body.minZ,body.maxX,body.maxY,body.maxZ);
        }
        @Override public boolean equals(AABB a,AABB b) {return a==b||a!=null&&a.equals(b);}
    };
    private static int hash(double minX,double minY,double minZ,double maxX,double maxY,double maxZ) {
        long h=0x9e3779b97f4a7c15L;
        h=mix(h^Double.doubleToLongBits(minX));h=mix(h^Double.doubleToLongBits(minY));
        h=mix(h^Double.doubleToLongBits(minZ));h=mix(h^Double.doubleToLongBits(maxX));
        h=mix(h^Double.doubleToLongBits(maxY));h=mix(h^Double.doubleToLongBits(maxZ));
        return (int)(h^(h>>>32));
    }
    private static final class Query {
        double minX,minY,minZ,maxX,maxY,maxZ;
        void set(double x0,double y0,double z0,double x1,double y1,double z1) {
            minX=Math.min(x0,x1);minY=Math.min(y0,y1);minZ=Math.min(z0,z1);
            maxX=Math.max(x0,x1);maxY=Math.max(y0,y1);maxZ=Math.max(z0,z1);
        }
        boolean same(double x0,double y0,double z0,double x1,double y1,double z1) {
            return Double.compare(minX,x0)==0&&Double.compare(minY,y0)==0&&Double.compare(minZ,z0)==0
                    &&Double.compare(maxX,x1)==0&&Double.compare(maxY,y1)==0&&Double.compare(maxZ,z1)==0;
        }
    }
    // Only immutable Box instances are stored. The mutable per-slice query is lookup-only.
    private static final Hash.Strategy<Object> COLLISION_KEYS=new Hash.Strategy<>() {
        @Override public int hashCode(Object key) {
            if(key instanceof AABB box)return BOX_KEYS.hashCode(box);
            if(key==null)return 0;
            Query q=(Query)key;return hash(q.minX,q.minY,q.minZ,q.maxX,q.maxY,q.maxZ);
        }
        @Override public boolean equals(Object a,Object b) {
            if(a==b)return true;if(a==null||b==null)return false;
            if(a instanceof AABB box){
                if(b instanceof AABB other)return box.equals(other);
                return ((Query)b).same(box.minX,box.minY,box.minZ,box.maxX,box.maxY,box.maxZ);
            }
            Query q=(Query)a;
            if(b instanceof AABB box)return q.same(box.minX,box.minY,box.minZ,box.maxX,box.maxY,box.maxZ);
            Query other=(Query)b;return q.same(other.minX,other.minY,other.minZ,other.maxX,other.maxY,other.maxZ);
        }
    };
    private static long mix(long h) {
        h=(h^(h>>>33))*0xff51afd7ed558ccdL;
        h=(h^(h>>>33))*0xc4ceb9fe1a85ec53L;
        return h^(h>>>33);
    }
    private int depth;
    private Query query;

    <T> T readOnly(Supplier<T> action) {
        depth++;
        try{return action.get();}
        finally{
            if(--depth==0&&!shared)clear();
        }
    }
    void enter() {depth++;}
    void exit() {if(--depth==0&&!shared)clear();}
    int danger(long key) {return node(key,1,2);}
    void rememberDanger(long key,boolean dangerous) {rememberNode(key,1,2,dangerous);}
    int standable(long key) {return node(key,4,8);}
    void rememberStandable(long key,boolean standable) {rememberNode(key,4,8,standable);}
    int walk(long key,int direction) {int known=1<<(4+2*direction);return node(key,known,known<<1);}
    void rememberWalk(long key,int direction,boolean clear) {int known=1<<(4+2*direction);rememberNode(key,known,known<<1,clear);}
    // DRAFTCOLUMN1228
    private static final int FLAT = 1 << 12;
    boolean draftFloorBand(int bottom,int top) {return !shared&&depth>0&&top==bottom+2;}
    boolean draftFloor(long key) {return !shared&&node(key,FLAT,FLAT)==1;}
    void rememberDraftFloor(long key) {if(!shared)rememberNode(key,FLAT,FLAT,true);}

    private int node(long key,int known,int value) {
        if(depth==0)return 0;
        Bucket b=bucket(shared?nodeSection(key):NONE,false);
        if(b==null||b.nodes==null)return 0;
        int flags=b.nodes.get(key);
        return (flags&known)==0?0:(flags&value)!=0?1:2;
    }
    private void rememberNode(long key,int known,int value,boolean yes) {
        if(depth==0)return;
        Bucket b=bucket(shared?nodeSection(key):NONE,true);
        if(b.nodes==null)b.nodes=new Long2ShortOpenHashMap();
        int flags=b.nodes.get(key);
        if(flags!=0||!full(b.nodes.size())){
            b.nodes.put(key,(short)((flags|known)&~value|(yes?value:0)));
            if(flags==0&&shared)size++;
        }
    }
    double stand(long key) {
        if(depth==0)return Double.NaN;
        Bucket b=bucket(shared?nodeSection(key):NONE,false);
        return b==null||b.stands==null?Double.NaN:b.stands.get(key);
    }
    void rememberStand(long key,double value) {
        if(depth==0)return;
        Bucket b=bucket(shared?nodeSection(key):NONE,true);
        if(b.stands==null){b.stands=new Long2DoubleOpenHashMap();b.stands.defaultReturnValue(Double.NaN);}
        if(full(b.stands.size()))return;
        int before=b.stands.size();b.stands.put(key,value);
        if(shared)size+=b.stands.size()-before;
    }
    int collision(AABB body) {
        if(depth==0)return 0;
        Bucket b=bucket(shared?collisionSection(body.minX,body.minY,body.minZ,body.maxX,body.maxY,body.maxZ):NONE,false);
        return b==null||b.collisions==null?0:b.collisions.getByte(body);
    }
    int collision(double x0,double y0,double z0,double x1,double y1,double z1) {
        if(depth==0)return 0;
        if(query==null)query=new Query();
        query.set(x0,y0,z0,x1,y1,z1);
        Bucket b=bucket(shared?collisionSection(query.minX,query.minY,query.minZ,query.maxX,query.maxY,query.maxZ):NONE,false);
        return b==null||b.collisions==null?0:b.collisions.getByte(query);
    }
    void rememberCollision(AABB body,boolean clear) {
        if(depth==0)return;
        long section=shared?collisionSection(body.minX,body.minY,body.minZ,body.maxX,body.maxY,body.maxZ):NONE;
        if(shared&&section==NONE)return;
        Bucket b=bucket(section,true);
        if(b.collisions==null)b.collisions=new Object2ByteOpenCustomHashMap<>(COLLISION_KEYS);
        if(full(b.collisions.size()))return;
        int before=b.collisions.size();b.collisions.put(body,(byte)(clear?1:2));
        if(shared)size+=b.collisions.size()-before;
    }
}
