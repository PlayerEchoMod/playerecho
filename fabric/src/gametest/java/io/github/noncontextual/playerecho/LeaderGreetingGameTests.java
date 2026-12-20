package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderGreeting;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.Formation;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.Comparator;
import java.util.Locale;
import java.util.UUID;
import static io.github.noncontextual.playerecho.SoldierGameTests.*;

public class LeaderGreetingGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_leader_greeting_chain",structure="fakesoldiers-gametest:arena",maxTicks=500)
    public void chainRepliesOnlyFromTheNearestActuallyFacedBot(GameTestHelper ctx){run(ctx,"chain",110327);}
    @GameTest(environment="fakesoldiers-gametest:ac_leader_greeting_compose",structure="fakesoldiers-gametest:arena",maxTicks=500)
    public void composeRepliesOnlyFromTheNearestActuallyFacedBot(GameTestHelper ctx){run(ctx,"compose",110328);}

    private static void run(GameTestHelper ctx,String engine,long seed){
        reset(ctx,seed);LeaderGreeting.clear();NullArmy.formation=Formation.FREE;
        String owner="gt_greet_"+engine,outsiderName="gt_go_"+engine;
        boolean[] spawned={false},scopeChecked={false};UUID[] near={null},far={null};String[] otherName={null};
        long[] phaseAt={-1},released={-1},first={-1},last={-1};int[] phase={0},quiet={0},baseline=new int[2];
        LeaderPanelGameTests.run(ctx,owner,(leader,tick)->{
            try {
            ctx.assertTrue(tick<400,"greeting fixture failed to become ready: phase="+phase[0]+" observer="+OrderFixtures.diagnostic());
            var server=ctx.getLevel().getServer();
            if(!spawned[0]){
                // Follow radius is pinned below; these are real independent actors, never moved by the fixture.
                Vec3 start=ctx.relativeVec(leader.position());
                spawn(ctx,start.add(0,0,2),180,TroopFixture.SOLDIER,leader.getUUID());
                spawn(ctx,start.add(0,0,2.8),180,TroopFixture.SOLDIER,leader.getUUID());
                spawned[0]=true;return false;
            }
            if(near[0]==null){
                var actors=units(ctx);if(actors.size()<2)return false;
                actors.sort(Comparator.comparingDouble(p->p.distanceTo(leader)));
                near[0]=actors.get(0).getUUID();far[0]=actors.get(1).getUUID();
                for(var p:actors){var h=habits(p);h.override("regroup.followRadius",100);h.override("idle.engine",engine);h.override("idle.style","stand");
                    h.override("idle.compose.engagement","afk");h.override("idle.social.punchRate",0);h.override("idle.shieldLove",0);
                    h.override("bridge.link",0);h.override("bridge.widen",0);h.override("bridge.extra",0);
                    p.getInventory().clearContent();p.getInventory().setItem(0,new ItemStack(Items.NETHERITE_SWORD));
                    p.getFoodData().setFoodLevel(20);p.getFoodData().setSaturation(20);NullArmy.unitOf(p).nav().gait(null);
                }
                // 站位半径钉住（近 2.0、远 3.5，不换位；问候只认 1–3 格内（GreetingTarget），站定误差约 0.3）：抽到的 home.extra 可达 10，"近"的兵会走到 12 格外、问候 3 格内无人（11-04）
                GtFixtures.followRadius(actors.get(0), 2.0);
                GtFixtures.followRadius(actors.get(1), 3.5);
                var at=ctx.relativeVec(leader.position()).add(0,0,1.2);
                CritFixGameTests.spawn(ctx,outsiderName,at,180);
                var nether=server.getLevel(Level.NETHER);ctx.assertTrue(nether!=null,"scope fixture needs a real second dimension");
                BlockPos floor=new BlockPos(200,200,200);nether.setBlockAndUpdate(floor,Blocks.STONE.defaultBlockState());
                ctx.assertTrue(GtFixtures.troop(nether,new Vec3(200.5,201,200.5),0,
                        TroopFixture.SOLDIER,leader.getUUID(),true),"cross-world fixture must actually spawn");
                otherName[0]=BotSpawning.lastSpawned;phaseAt[0]=tick;return false;
            }
            var a=server.getPlayerList().getPlayer(near[0]);var b=server.getPlayerList().getPlayer(far[0]);
            ctx.assertTrue(a!=null&&b!=null,"both greeting candidates remain online");
            var ua=NullArmy.unitOf(a);var ub=NullArmy.unitOf(b);
            if(tick%4==0 || phase[0]>=1 && tick-phaseAt[0]<3)
                diagnostic(engine,tick,phase[0],leader,a,ua);
            if(phase[0]==0){
                var outside=server.getPlayerList().getPlayerByName(outsiderName);var other=server.getPlayerList().getPlayerByName(otherName[0]);
                if(outside==null||other==null||NullArmy.unitOf(other)==null){
                    ctx.assertTrue(tick-phaseAt[0]<80,"scope actors did not become ready: outsider="+(outside!=null)+" other="+(other!=null));return false;
                }
                LeaderArmy.nul().members.put(outsiderName.toLowerCase(Locale.ROOT),1);
                boolean calm=leader.connection.hasClientLoaded()&&a.connection.hasClientLoaded()&&b.connection.hasClientLoaded()
                        &&a.onGround()&&b.onGround()&&!a.isShiftKeyDown()&&!b.isShiftKeyDown()&&!a.isUsingItem()&&!b.isUsingItem()
                        &&a.getDeltaMovement().horizontalDistance()<.02&&b.getDeltaMovement().horizontalDistance()<.02
                        &&BrainProbe.of(ua).legacy("shadow.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class)!=null&&BrainProbe.of(ub).legacy("shadow.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class)!=null&&BrainProbe.of(ua).legacy("shadow.snap.idle.on",Boolean.class)&&BrainProbe.of(ub).legacy("shadow.snap.idle.on",Boolean.class);
                quiet[0]=calm?quiet[0]+1:0;
                if(quiet[0]<5){ctx.assertTrue(tick-phaseAt[0]<250,"native candidates must settle without fixture teleports or frozen physics");return false;}
                baseline[0]=BrainProbe.of(ua).legacy("shadow.idle.greetingResponses()",Integer.class);baseline[1]=BrainProbe.of(ub).legacy("shadow.idle.greetingResponses()",Integer.class);
                // 两名兵会走到各自的站位（方位随机），站定后首领转头朝向近的那名再下蹲（问候 = 最近且被首领正面朝着的兵）
                double yawToA=Math.toDegrees(Math.atan2(-(a.getX()-leader.getX()),a.getZ()-leader.getZ()));
                leader.setYRot((float)yawToA);leader.setYHeadRot((float)yawToA);leader.setYBodyRot((float)yawToA);
                input(leader,true);phase[0]=1;phaseAt[0]=tick;return false;
            }
            if(phase[0]==1){
                if(tick-phaseAt[0]>=2)ctx.assertTrue(leader.isShiftKeyDown(),"real leader input packet must produce a held crouch");
                if(tick-phaseAt[0]>=2&&!scopeChecked[0]){
                    var outside=server.getPlayerList().getPlayerByName(outsiderName);var other=server.getPlayerList().getPlayerByName(otherName[0]);
                    var av=new Snapshot.IdleView();var bv=new Snapshot.IdleView();var ov=new Snapshot.IdleView();var cross=new Snapshot.IdleView();
                    LeaderGreeting.observe(a,av);int count=GtInput.greetingScans;LeaderGreeting.observe(b,bv);LeaderGreeting.observe(outside,ov);LeaderGreeting.observe(other,cross);
                    ctx.assertTrue(GtInput.greetingScans==count,"all requests in a tick must reuse the leader's one candidate scan");
                    ctx.assertTrue(av.greetingSelected&&!bv.greetingSelected&&!ov.greetingSelected&&!cross.greetingSelected,"actual closest same-world army bot only; map bots and other worlds cannot win"+String.format(java.util.Locale.ROOT," [dA=%.2f dB=%.2f sel=%s/%s/%s/%s]",a.distanceTo(leader),b.distanceTo(leader),av.greetingSelected,bv.greetingSelected,ov.greetingSelected,cross.greetingSelected));
                    scopeChecked[0]=true;
                }
                ctx.assertTrue(BrainProbe.of(ua).legacy("shadow.idle.greetingResponses()",Integer.class)==baseline[0]&&BrainProbe.of(ub).legacy("shadow.idle.greetingResponses()",Integer.class)==baseline[1],"holding the key must not mirror or trigger a response");
                if(tick-phaseAt[0]>=20){input(leader,false);released[0]=tick;phase[0]=2;}return false;
            }
            ctx.assertTrue(BrainProbe.of(ub).legacy("shadow.idle.greetingResponses()",Integer.class)==baseline[1],"farther bot must not join a group response");
            if(a.isShiftKeyDown()&&BrainProbe.of(ua).legacy("shadow.idle.greetingResponses()",Integer.class)>baseline[0]){if(first[0]<0)first[0]=tick;last[0]=tick;}
            if(first[0]>=0&&last[0]>=0&&!a.isShiftKeyDown()){
                ctx.assertTrue(first[0]-released[0]>=4&&first[0]-released[0]<=12,"actual native response follows the personal delay plus at most two input/pose ticks");
                ctx.assertTrue(last[0]-first[0]+1>=4&&last[0]-first[0]+1<=8,"actual bot must complete one four-to-eight-tick crouch then release");
                ctx.assertTrue(BrainProbe.of(ua).legacy("shadow.idle.greetingResponses()",Integer.class)==baseline[0]+1&&!b.isShiftKeyDown(),"only the addressed nearest bot physically responds once");
                log("AC-LEADER-GREETING %s native first=%d last=%d leaderRelease=%d closestOnly=true scans=%d",engine,first[0],last[0],released[0],GtInput.greetingScans);
                CritFixGameTests.kill(ctx,outsiderName);return true;
            }
            ctx.assertTrue(tick-released[0]<50,"nearest idle bot never completed its actual native greeting");return false;
            } catch(RuntimeException ex) { CritFixGameTests.kill(ctx,outsiderName); throw ex; }
        });
    }

    private static void diagnostic(String engine,int tick,int phase,ServerPlayer leader,ServerPlayer bot,BotUnit unit){
        Snapshot s=BrainProbe.of(unit).legacy("shadow.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);
        if(s==null){log("GREETING-STATE %s t=%d phase=%d snap=none",engine,tick,phase);return;}
        log("GREETING-STATE %s t=%d phase=%d leaderDown=%s %s snapTick=%d selected=%s leader=%d seq=%d eventAt=%d hostSafe=%s idle=%s spot=%s lookOnly=%s marching=%s opening=%s enemies=%d enemyNear=%s slotLock=%d ground=%s sprint=%s use=%s water=%s glide=%s climb=%s vehicle=%s hurt=%d freshHit=%s hpLow=%s vel=%s crowd=%d/%s safeSpot=%s perched=%s %s inputSneak=%s nativeSneak=%s responses=%d idleAction=%s",
                engine,tick,phase,leader.isShiftKeyDown(),OrderFixtures.diagnostic(),s.tick,s.idle.greetingSelected,s.idle.greetingLeader,s.idle.greetingSequence,s.idle.greetingAt,s.idle.greetingSafe,
                s.idle.on,s.idle.spot,s.idle.lookOnly,s.host.marching,s.host.opening,s.targets.size(),s.idle.enemyNear,s.inv.slotLock,
                s.self.onGround,s.self.sprinting,s.self.usingItem,s.self.inWater,s.self.gliding,s.self.climbing,s.self.vehicle,s.self.hurtTime,s.self.freshHit,s.hpLow,s.self.vel,
                s.crowd.sideTicks,s.crowd.ringWait,s.idle.safe(s.self.pos),s.idle.perched(s.self.pos),BrainProbe.of(unit).legacy("shadow.idle",io.github.noncontextual.playerecho.brain.skill.idle.Idle.class).greetingDiagnostic(s),BotInput.of(bot).sneak,bot.isShiftKeyDown(),BrainProbe.of(unit).legacy("shadow.idle.greetingResponses()",Integer.class),BrainProbe.of(unit).legacy("shadow.idle.debugState()",String.class));
    }

    private static void input(ServerPlayer leader,boolean sneak){
        leader.connection.handlePlayerInput(new ServerboundPlayerInputPacket(new Input(false,false,false,false,false,sneak,false)));
    }
}
