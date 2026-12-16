package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.control.nav.*;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Optional local road improvements, executed through the same native placement input as navigation. */
public final class RoadWork {
    public enum Safety {
        SAFE(true, false), ORDER(false, false), ENEMIES(true, true), ORDER_AND_ENEMIES(false, true);

        final boolean casual;
        final boolean enemies;

        Safety(boolean casual, boolean enemies) {
            this.casual = casual;
            this.enemies = enemies;
        }
    }

    private final Navigator.Host host;
    private HabitView habits;
    private Rng rng;
    private RoadPlanner.Work work;
    private ServerLevel world;
    private Vec3 destination,lastPlaced,edge;
    private BlockPos anchor;
    private int jobs,presses;
    private java.util.UUID owner;
    private int deadline,next,initialBlocks;
    private boolean clicked,changed;
    final int[] completed=new int[3];

    RoadWork(Navigator.Host host) {
        this.host = host;
    }

    void configure(HabitView habits,Rng rng) {this.habits=habits;this.rng=rng;}
    boolean active() {return work!=null;}
    boolean due(int now) {return habits!=null && now>=next && (preference(RoadPlanner.Kind.LINK)>0||preference(RoadPlanner.Kind.WIDEN)>0||preference(RoadPlanner.Kind.ROUGH)>0);}
    void cancel() {
        if(work!=null && owner!=null)BridgeQueue.release(owner);
        work=null;world=null;destination=null;owner=null;clicked=false;edge=null;anchor=null;
    }
    String debug() {return "work="+work+" edge="+edge+" jobs="+jobs+" presses="+presses+" next="+next+" lastCancel="+lastCancel;}
    /** 诊断：最近一次放弃这份活的原因（road_rough 11-05：开过 1 次活、0 次按键就取消） */
    private String lastCancel="-";
    private void drop(String why,int now){lastCancel=why+"@"+now+(work==null?"":" "+work.kind());cancel();}
    boolean changed() {boolean result=changed;changed=false;return result;}
    private double preference(RoadPlanner.Kind kind) {
        return habits==null?0:Math.max(0,Math.min(1,habits.num("bridge."+switch(kind){case LINK->"link";case WIDEN->"widen";case ROUGH->"extra";},0)));
    }
    boolean tick(ServerPlayer p,Vec3 goal,boolean allowed,int reserve,boolean start,int now) {
        if(habits==null)return false;
        var w=p.level();var floor=p.blockPosition().below();
        Safety safety = host.roadSafety(p);
        boolean safe=allowed && safety.casual && host.placeAllowed(p) && p.onGround() && !p.isInWater()
                && !p.onClimbable() && !p.isFallFlying() && !p.isPassenger() && !p.isUsingItem() && p.hurtTime==0
                && p.getHealth()>=16 && Math.abs(goal.y-p.getY())<=1 && goal.distanceToSqr(p.position())>9
                && supported(p) && Math.abs(p.getY()-Math.rint(p.getY()))<0.01;
        if (safety.enemies) safe = false;
        if(work!=null && (!safe || world!=w || destination.distanceToSqr(goal)>9 || now>deadline
                || preference(work.kind())<=0 || io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p)<reserve)) {drop(!safe?"unsafe":world!=w?"world":destination.distanceToSqr(goal)>9?"goalMoved":now>deadline?"deadline v="+String.format(java.util.Locale.ROOT,"%.3f",p.getDeltaMovement().horizontalDistance()):"prefOrReserve",now);next=now+80;return false;}
        if(work==null && (!start || !safe || now<next || io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p)<=reserve
                || lastPlaced!=null && p.position().distanceToSqr(lastPlaced)<16))return false;
        var grid=new Surface(p, host);
        if(work==null) {
            next=now+80+rng.nextInt(81);
            double best=-1;
            for(var candidate:RoadPlanner.candidates(grid,p.getBlockX(),p.getBlockY(),p.getBlockZ())) {
                double chance=preference(candidate.kind());if(chance<=0||rng.nextDouble()>=chance)continue;
                var at=new BlockPos(candidate.x(),candidate.y(),candidate.z());
                if(BridgeQueue.claimedByOther(WorldScope.id(p),p.getUUID(),at.getX(),at.getY(),at.getZ(),now))continue;
                double benefit=switch(candidate.kind()){case LINK->3;case WIDEN->1;case ROUGH->0.3;};
                double score=benefit/(1+at.distSqr(p.blockPosition()))+rng.nextDouble()*.03;
                if(score>best){best=score;work=candidate;}
            }
            if(work==null)return false;
            world=w;destination=goal;owner=p.getUUID();deadline=now+48;initialBlocks=io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p);clicked=false;anchor=p.blockPosition();jobs++;
            if(work.kind()!=RoadPlanner.Kind.ROUGH){
                BlockPos support=null;double near=Double.POSITIVE_INFINITY;
                for(var direction:net.minecraft.core.Direction.Plane.HORIZONTAL){
                    var option=new BlockPos(work.x(),work.y(),work.z()).relative(direction);
                    if(!grid.floor(option.getX(),option.getY(),option.getZ())
                            || !PathSearch.directLine(grid.nav,io.github.noncontextual.playerecho.brain.data.NullTuning.get().nav,p.getX(),p.getBlockY(),p.getZ(),option.getX()+.5,p.getBlockY(),option.getZ()+.5))continue;
                    double distance=option.distSqr(p.blockPosition());if(distance<near){support=option;near=distance;}
                }
                if(support==null){drop("noSupport",now);return false;}
                edge=new Vec3(support.getX()+.5+(work.x()-support.getX())*.55,p.getY(),support.getZ()+.5+(work.z()-support.getZ())*.55);
            }
        }
        var at=new BlockPos(work.x(),work.y(),work.z());
        if(!w.getBlockState(at).isAir()) {
            if(clicked && w.getBlockState(at).isCollisionShapeFullBlock(w,at) && io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p)<initialBlocks) {
                completed[work.kind().ordinal()]++;changed=true;lastPlaced=p.position();
            }
            cancel();return changed;
        }
        if(io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p)<=reserve){drop("reserve",now);return false;}
        if(!RoadPlanner.valid(grid,work,anchor.getX(),anchor.getY(),anchor.getZ())
                || BridgeQueue.claimedByOther(WorldScope.id(p),p.getUUID(),at.getX(),at.getY(),at.getZ(),now)) {drop("invalidOrClaimed",now);return false;}
        BridgeQueue.claim(WorldScope.id(p),p.getUUID(),at.getX(),at.getY(),at.getZ(),p.getBlockX(),p.getBlockY(),p.getBlockZ(),now);
        var input=BotInput.of(p);input.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK,"roadWork",true);input.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SPRINT,"roadWork",false);
        if(edge!=null){
            input.bridgeEdge=true;input.edgeWork();
            double dx=edge.x-p.getX(),dz=edge.z-p.getZ();
            if(Math.hypot(dx,dz)>.06){BotInput.proposeSteer(p, "roadWork", new Vec3(dx,0,dz));Survival.holdBlocks(p);BotInput.proposeFace(p, "roadWork", Vec3.atCenterOf(at));return true;}
        }
        if(p.getDeltaMovement().horizontalDistanceSqr()<.0025 && Survival.place(p,at)){clicked=true;presses++;}
        return true;
    }

    private static boolean supported(ServerPlayer p) {
        var w=p.level();int y=p.getBlockY()-1;
        for(double x:new double[]{p.getX()-.29,p.getX()+.29})for(double z:new double[]{p.getZ()-.29,p.getZ()+.29}){
            var at=new BlockPos(Mth.floor(x),y,Mth.floor(z));if(w.getBlockState(at).isCollisionShapeFullBlock(w,at))return true;
        }
        return false;
    }

    private static final class Surface implements RoadPlanner.Grid {
        private final ServerPlayer p;
        private final ServerLevel w;
        private final Navigator.Host host;
        private final io.github.noncontextual.playerecho.brain.mech.McBlockGrid nav;
        Surface(ServerPlayer p, Navigator.Host host){this.p=p;this.host=host;w=p.level();nav=new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(p,pos->host.protectsBlock(w,pos),io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p));}
        @Override public boolean floor(int x,int y,int z){var at=new BlockPos(x,y,z);return Cell.floor(nav.cell(x,y,z)) && w.getBlockState(at).isCollisionShapeFullBlock(w,at) && w.getBlockEntity(at)==null;}
        @Override public boolean air(int x,int y,int z){var at=new BlockPos(x,y,z);return !host.protectsBlock(w,at)&&w.getBlockState(at).isAir()&&!Cell.has(nav.cell(x,y,z),Cell.UNLOADED);}
        @Override public boolean free(int x,int y,int z){
            if(!w.getEntities(p,new AABB(x,y,z,x+1,y+2,z+1)).isEmpty())return false;
            for(int a=x-1;a<=x+1;a++)for(int b=z-1;b<=z+1;b++)for(int c=y-1;c<=y+2;c++)
                if(Cell.has(nav.cell(a,c,b),Cell.AVOID|Cell.WATER|Cell.PORTAL|Cell.UNLOADED))return false;
            return true;
        }
    }
}
