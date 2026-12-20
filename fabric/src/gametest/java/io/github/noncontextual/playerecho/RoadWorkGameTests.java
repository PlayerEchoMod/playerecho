package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.LeaderDraws;
import io.github.noncontextual.playerecho.kits.NullKits;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.control.nav.RoadPlanner;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import static io.github.noncontextual.playerecho.SoldierGameTests.*;

public class RoadWorkGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_road_link",structure="fakesoldiers-gametest:arena_open",maxTicks=1600)
    public void link(GameTestHelper ctx){run(ctx,RoadPlanner.Kind.LINK,false,64);}
    @GameTest(environment="fakesoldiers-gametest:ac_road_widen",structure="fakesoldiers-gametest:arena_open",maxTicks=1600)
    public void widen(GameTestHelper ctx){run(ctx,RoadPlanner.Kind.WIDEN,false,64);}
    @GameTest(environment="fakesoldiers-gametest:ac_road_rough",structure="fakesoldiers-gametest:arena_open",maxTicks=1600)
    public void rough(GameTestHelper ctx){run(ctx,RoadPlanner.Kind.ROUGH,false,64);}
    @GameTest(environment="fakesoldiers-gametest:ac_road_off",structure="fakesoldiers-gametest:arena_open",maxTicks=1600)
    public void off(GameTestHelper ctx){run(ctx,RoadPlanner.Kind.WIDEN,true,64);}
    @GameTest(environment="fakesoldiers-gametest:ac_road_reserve",structure="fakesoldiers-gametest:arena_open",maxTicks=1600)
    public void reserve(GameTestHelper ctx){run(ctx,RoadPlanner.Kind.WIDEN,false,8);}

    @GameTest(environment="fakesoldiers-gametest:ac_road_last_spare",structure="fakesoldiers-gametest:arena_open",maxTicks=1600)
    public void lastSpare(GameTestHelper ctx){run(ctx,RoadPlanner.Kind.WIDEN,false,9);}

    /**
     * AC-ROAD-ORDER-1（作者 11-08）：随手放方块只在自由活动 / 跟随首领时做。起伏偏好钉 1、平地满是可起伏的宽路：驻扎到 20 格外，听到后 600 tick 一块不放；
     * 再改自由活动，900 tick 内放出至少一块（实际耗材）
     */
    @GameTest(environment="fakesoldiers-gametest:ac_road_order",structure="fakesoldiers-gametest:arena_open",maxTicks=2400)
    public void orderGate(GameTestHelper ctx){
        var server=ctx.getLevel().getServer();
        int[] stage={0};long[] mark={0};int[] blocks={0};double[] nearest={Double.MAX_VALUE};
        Vec3 holdAt=ctx.absoluteVec(new Vec3(40.5,1,44.5)),freeAt=ctx.absoluteVec(new Vec3(22.5,1,44.5));
        LeaderOrderGameTests.army(ctx,110399,"gt_road_ord_lead",1,(lead,t)->{
            var us=LeaderOrderGameTests.units(server);if(us.isEmpty())return false;
            var p=us.getFirst();var u=NullArmy.unitOf(p);
            int built=Arrays.stream(u.nav().roadCounts()).sum(),have=p.getInventory().countItem(Items.COBBLESTONE);
            switch(stage[0]){
                case 0->{
                    var h=habits(p);h.override("bridge.link",0);h.override("bridge.widen",0);h.override("bridge.extra",1);
                    h.override("idle.shieldLove",0);h.override("idle.social.punchRate",0);
                    p.getInventory().clearContent();p.getInventory().setItem(NullKits.BLOCK_SLOT,new ItemStack(Items.COBBLESTONE,64));
                    var r=LeaderOrderGameTests.say(lead,String.format(Locale.ROOT,"playerecho army order area %.3f %.3f %.3f",holdAt.x,holdAt.y,holdAt.z));
                    ctx.assertTrue(r.result()==1,"AC-ROAD-ORDER-1: order area "+r.text());
                    blocks[0]=64;stage[0]=1;mark[0]=t;
                }
                case 1->{
                    ctx.assertTrue(built==0&&have==blocks[0],"AC-ROAD-ORDER-1 ①: a 驻扎 soldier placed optional blocks: counts="+Arrays.toString(u.nav().roadCounts())+" cobble="+have+" "+u.nav().roadDebug());
                    nearest[0]=Math.min(nearest[0],LeaderOrderGameTests.horiz(p.position(),holdAt));
                    if(t-mark[0]<600+LeaderDraws.HEAR_MAX)return false;
                    ctx.assertTrue(nearest[0]<=3,"AC-ROAD-ORDER-1 ①: the soldier never walked to its hold point (nearest "+nearest[0]+"), no opportunity was tested");
                    log("AC-ROAD-ORDER-1 ① pass: 驻扎 walked to its point and idled %d ticks, 0 optional blocks",t-mark[0]);
                    var r=LeaderOrderGameTests.say(lead,String.format(Locale.ROOT,"playerecho army order area %.3f %.3f %.3f 20",freeAt.x,freeAt.y,freeAt.z));
                    ctx.assertTrue(r.result()==1,"AC-ROAD-ORDER-1: order area 20 "+r.text());
                    stage[0]=2;mark[0]=t;
                }
                case 2->{
                    if(built>0){
                        ctx.assertTrue(have<blocks[0],"AC-ROAD-ORDER-1 ②: optional block counted without using material");
                        log("AC-ROAD-ORDER-1 ② pass: 自由活动 placed %d optional blocks %d ticks after the order",built,t-mark[0]);
                        return true;
                    }
                    ctx.assertTrue(t-mark[0]<=900+LeaderDraws.HEAR_MAX,"AC-ROAD-ORDER-1 ②: 自由活动 placed no optional block in 900 ticks: "+u.nav().roadDebug());
                }
                default->{}
            }
            return false;
        });
    }

    private static void run(GameTestHelper ctx,RoadPlanner.Kind kind,boolean off,int count) {
        reset(ctx,110307+kind.ordinal());arena(ctx,16);
        for(int x=18;x<=55;x++)for(int z=kind==RoadPlanner.Kind.ROUGH?36:40;z<=(kind==RoadPlanner.Kind.ROUGH?44:40);z++)ctx.setBlock(new BlockPos(x,8,z),Blocks.STONE);
        if(kind==RoadPlanner.Kind.LINK)for(int x=18;x<=55;x++)ctx.setBlock(new BlockPos(x,8,42),Blocks.STONE);
        for(int x=52;x<=55;x++)for(int z=41;z<=43;z++)ctx.setBlock(new BlockPos(x,8,z),Blocks.STONE);
        String name="gt_road_"+(off?"off":count<=8?"low":count==9?"nine":kind.name().toLowerCase(Locale.ROOT));var server=ctx.getLevel().getServer();
        Vec3 goal=new Vec3(53.1,9,42.1);CritFixGameTests.spawn(ctx,name,goal,0);
        boolean[] spawned={false};UUID[] actor={null},follower={null};long[] start={-1};boolean scarce=count<=8;boolean[] touched={false};int[] trace={0};
        ctx.failIfEver(()->{
            var master=server.getPlayerList().getPlayerByName(name);if(master==null)return;
            if(!spawned[0]){spawn(ctx,new Vec3(22.5,9,40.5),270,TroopFixture.SOLDIER,master.getUUID());spawned[0]=true;return;}
            var us=units(ctx);if(actor[0]==null&&us.isEmpty())return;
            if(actor[0]==null){var p=us.getFirst();actor[0]=p.getUUID();start[0]=ctx.getTick();
                var h=habits(p);h.override("bridge.link",kind==RoadPlanner.Kind.LINK?1:0);h.override("bridge.widen",kind==RoadPlanner.Kind.WIDEN?1:0);h.override("bridge.extra",kind==RoadPlanner.Kind.ROUGH?1:0);
                h.override("idle.shieldLove",0);h.override("idle.social.punchRate",0);
                // 阵型恒为各自为战（preview.17，作者 11-05 确认）：站位在首领周围 2–12 格随机方位；钉 2 格，让兵真的走到首领身边、沿途有开活机会
                GtFixtures.followRadius(p, 2.0);
                p.getInventory().clearContent();p.getInventory().setItem(NullKits.BLOCK_SLOT,new ItemStack(Items.COBBLESTONE,count));
                if(off){LeaderArmy.nul().members.put(p.getName().getString().toLowerCase(Locale.ROOT),1);LeaderArmy.nul().terrain=false;}
                return;}
            var p=server.getPlayerList().getPlayer(actor[0]);ctx.assertTrue(p!=null,"builder must remain online");
            ctx.assertTrue(p.getY()>=ctx.absoluteVec(new Vec3(0,8,0)).y,"road worker fell from the existing road");
            var u=NullArmy.unitOf(p);int built=u.nav().roadCounts()[kind.ordinal()];long tick=ctx.getTick()-start[0];
            if(tick%200==0)log("AC-ROAD %s t=%d p=%s masterY=%.1f counts=%s %s",kind,tick,ctx.relativeVec(p.position()),ctx.relativeVec(master.position()).y,Arrays.toString(u.nav().roadCounts()),u.nav().roadDebug());
            if((off||scarce)&&tick>500){ctx.assertTrue(built==0&&p.getInventory().countItem(Items.COBBLESTONE)==count,"disabled or reserved materials must not build optional blocks");
                CritFixGameTests.kill(ctx,name);finish(ctx);return;}
            if(!off&&!scarce&&built>0&&ctx.relativeVec(p.position()).x>47&&follower[0]==null){
                int used=count-p.getInventory().countItem(Items.COBBLESTONE);ctx.assertTrue(used>=built&&used<=count-8,"actual construction must consume material and retain reserve");
                Vec3 spawnAt=new Vec3(22.5,9,40.5);
                if(kind==RoadPlanner.Kind.LINK){
                    BlockPos connector=null;
                    for(int x=18;x<=51;x++)if(ctx.getLevel().getBlockState(ctx.absolutePos(new BlockPos(x,8,41))).is(Blocks.COBBLESTONE)){connector=new BlockPos(x,8,41);break;}
                    ctx.assertTrue(connector!=null,"link must create an actual floor between the roads");
                    spawnAt=new Vec3(connector.getX()+.5,9,40.5);
                    double mx=connector.getX()+.5-1.6;
                    for(int x=(int)Math.floor(mx)-3;x<=(int)Math.floor(mx)+4;x++)for(int z=43;z<=50;z++)ctx.setBlock(new BlockPos(x,8,z),Blocks.STONE);
                    master.snapTo(ctx.absoluteVec(new Vec3(mx,9,49.1)));
                }
                spawn(ctx,spawnAt,270,TroopFixture.SOLDIER,master.getUUID());follower[0]=new UUID(0,0);return;
            }
            if(follower[0]!=null){
                for(var q:units(ctx))if(!q.getUUID().equals(actor[0])){
                    if(!q.getUUID().equals(follower[0])){follower[0]=q.getUUID();q.getInventory().clearContent();NullArmy.unitOf(q).nav().gait(null);}
                    var h=habits(q);h.override("bridge.link",0);h.override("bridge.widen",0);h.override("bridge.extra",0);
                    if(tick%200==0)log("AC-ROAD FOLLOW %s p=%s touched=%s idle=%s",kind,ctx.relativeVec(q.position()),touched[0],BrainProbe.of(NullArmy.unitOf(q)).legacy("shadow.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class)==null?"?":BrainProbe.of(NullArmy.unitOf(q)).legacy("shadow.snap.idle.on",Boolean.class));
                    if(kind==RoadPlanner.Kind.LINK && trace[0]++<65)log("AC-ROAD WALK t=%d p=%s ground=%s below=%s jump=%s pathJump=%s nav=%s",tick,ctx.relativeVec(q.position()),q.onGround(),ctx.getLevel().getBlockState(q.blockPosition().below()).getBlock(),BotInput.of(q).jump,BotInput.of(q).leg,NullArmy.unitOf(q).nav().pathKind());
                    var body=q.getBoundingBox();double gap=ctx.absoluteVec(new Vec3(0,0,41)).z;
                    if(q.onGround() && body.minZ>gap+.001 && body.maxZ<gap+1-.001
                            && Math.abs(q.getY()-ctx.absoluteVec(new Vec3(0,9,0)).y)<.02)
                        for(int x=(int)Math.floor(body.minX+.001);x<=(int)Math.floor(body.maxX-.001);x++)
                            touched[0]|=ctx.getLevel().getBlockState(new BlockPos(x,q.getBlockY()-1,(int)Math.floor(gap))).is(Blocks.COBBLESTONE);
                    var rel=ctx.relativeVec(q.position());
                    if(kind==RoadPlanner.Kind.LINK?rel.z>41.8&&touched[0]:rel.x>47){
                        log("AC-ROAD %s built=%d used=%d actor/follower traversed; new connector touched=%s",kind,built,count-p.getInventory().countItem(Items.COBBLESTONE),touched[0]);
                        CritFixGameTests.kill(ctx,name);finish(ctx);return;
                    }
                }
            }
            if(tick>1300){log("AC-ROAD %s timeout built=%s blocks=%d actor=%s nav=%s",kind,Arrays.toString(u.nav().roadCounts()),p.getInventory().countItem(Items.COBBLESTONE),ctx.relativeVec(p.position()),u.nav().pathKind());throw error(ctx,"road opportunity did not complete and reach destination");}
        });
    }
}
