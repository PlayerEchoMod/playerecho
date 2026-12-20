package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.perception.Visibility;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;

/** Full army/selector/Brain/native-input paths. Only fixture enemies have disabled AI; the actor is never pinned or driven. */
public class FollowCombatScopeGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_follow_scope_view",structure="fakesoldiers-gametest:arena_open",maxTicks=90)
    public void realClientRenderSettingCapsScopeButCarpetPlaceholderDoesNot(GameTestHelper ctx){
        var server=ctx.getLevel().getServer();int saved=server.getPlayerList().getViewDistance();
        LeaderPanelGameTests.run(ctx,"gt_scope_view",(fake,tick)->{
            try{
                server.getPlayerList().setViewDistance(4);
                var options=net.minecraft.server.level.ClientInformation.createDefault();
                var real=new ServerPlayer(server,ctx.getLevel(),new com.mojang.authlib.GameProfile(new java.util.UUID(71,72),"gt_scope_real"),options);
                real.updateOptions(new net.minecraft.server.level.ClientInformation(options.language(),2,options.chatVisibility(),options.chatColors(),
                        options.modelCustomisation(),options.mainHand(),options.textFilteringEnabled(),options.allowsListing(),options.particleStatus()));
                ctx.assertTrue(Visibility.viewChunks(real,ctx.getLevel())==2,"real client render distance caps server distance");
                ctx.assertTrue(Visibility.viewChunks(fake,ctx.getLevel())==4,"Carpet placeholder2 is not a real client's render preference");
                return true;
            }finally{server.getPlayerList().setViewDistance(saved);}
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_follow_scope_relay",structure="fakesoldiers-gametest:arena_open",maxTicks=1100)
    public void monsterRelayStopsAtFollowBoundaryWithoutDefendOnly(GameTestHelper ctx){run(ctx,0);}

    @GameTest(environment="fakesoldiers-gametest:ac_follow_scope_attack",structure="fakesoldiers-gametest:arena_open",maxTicks=1100)
    public void explicitNamedAttackCanLeaveFollowRadiusThenReturnsWithoutAdoptingAnotherOutsideMob(GameTestHelper ctx){run(ctx,1);}

    @GameTest(environment="fakesoldiers-gametest:ac_follow_scope_hold",structure="fakesoldiers-gametest:arena_open",maxTicks=1100)
    public void distantHoldDestinationIsNotLimitedByPlayerRenderRadius(GameTestHelper ctx){run(ctx,2);}

    private static void run(GameTestHelper ctx,int mode){
        SoldierGameTests.reset(ctx,110380+mode);
        var server=ctx.getLevel().getServer();int savedView=server.getPlayerList().getViewDistance();
        String[] name={null},lastReason={"-"};int[] phase={0},settled={0},returnAt={-1};
        boolean[] returned={false},defenceHit={false},outsideAttack={false};
        double[] maxDistance={0};List<Husk> enemies=new ArrayList<>();Husk[] defence={null};
        LeaderPanelGameTests.run(ctx,"gt_follow_scope_"+mode,(leader,tick)->{
            try{
                ctx.assertTrue(tick<1000,"FOLLOW scope timeout phase="+phase[0]+" returned="+returned[0]+" defenceHit="+defenceHit[0]+" lastReturn="+lastReason[0]);
                if(phase[0]==0){
                    SoldierGameTests.arena(ctx,6);server.getPlayerList().setViewDistance(2);
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),ctx.absoluteVec(new Vec3(13.5,1,18.5)),-90,
                            TroopFixture.SOLDIER,leader.getUUID(),false,1),"spawn actual following soldier");
                    name[0]=BotSpawning.lastSpawned;phase[0]=1;return false;
                }
                var unit=NullArmy.units().get(name[0]);var actor=unit==null?null:server.getPlayerList().getPlayer(unit.id);
                if(actor==null||actor.tickCount<6||BrainProbe.of(unit).legacy("shadow",Soldier.class)==null||HostFetch.of(actor).busy())return false;
                if(phase[0]==1){
                    actor.getInventory().clearContent();actor.getInventory().setItem(0,new ItemStack(Items.NETHERITE_SWORD));
                    actor.getInventory().setSelectedSlot(0);actor.setItemInHand(InteractionHand.OFF_HAND,ItemStack.EMPTY);
                    ctx.assertTrue(Visibility.viewChunks(leader,ctx.getLevel())==2,"fake player must use actual server view, not its placeholder setting");
                    if(mode==0){for(int x:new int[]{20,26,32,38,44})enemies.add(mob(ctx,new Vec3(x+.5,1,18.5),4));}
                    else if(mode==1){
                        enemies.add(mob(ctx,new Vec3(44.5,1,18.5),8));enemies.add(mob(ctx,new Vec3(51.5,1,18.5),20));
                        var reply=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),LeaderDispatcher.Action.of("null","order","attack",enemies.getFirst().getStringUUID()).at("1"));
                        ctx.assertTrue(reply.ok(),"explicit attack accepted: "+reply.text());
                    }else{
                        var destination=ctx.absoluteVec(new Vec3(54.5,1,18.5));
                        var reply=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),LeaderDispatcher.Action.of("null","order","area",
                                SoldierGameTests.plain(destination.x),SoldierGameTests.plain(destination.y),SoldierGameTests.plain(destination.z)).at("1"));
                        ctx.assertTrue(reply.ok(),"distant hold accepted: "+reply.text());
                    }
                    phase[0]=2;return false;
                }
                double distance=Math.hypot(actor.getX()-leader.getX(),actor.getZ()-leader.getZ());maxDistance[0]=Math.max(maxDistance[0],distance);
                if(tick%50==0)ModLog.LOG.info("[follow-scope-native] mode={} t={} pos={} heard={} order={} target={} return={} bounded={} hp={} defenceHp={} input={}",
                        mode,tick,ctx.relativeVec(actor.position()),unit.orderHeard,BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class),unit.target==null?null:unit.target.getUUID(),unit.followCombat.returning(),unit.followCombat.bounded(),actor.getHealth(),defence[0]==null?null:defence[0].getHealth(),BotInput.of(actor).frame());
                ctx.assertTrue(actor.isAlive(),"real actor must remain alive");
                if(mode==2){
                    if(unit.orderHeard!=null&&"hold".equals(unit.orderHeard.order().type())){
                        ctx.assertTrue(!unit.followCombat.bounded(),"HOLD must not inherit FOLLOW render policy");
                        if(ctx.relativeVec(actor.position()).x>49){cleanup(server,savedView,enemies);return true;}
                    }
                    return false;
                }
                if(mode==0){
                    // v3_contracts §7 第 1 条：圈是唯一的追击上限，接力停在边界。11-07 作者裁定 B2：只自卫归队只在兵自己追出圈时开——
                    // 停在边界、挡掉圈外的下一只不算出界，打完圈内的按目标丢失照常回阵位（只自卫的回程见 chasingPastTheScopeReturnsDefendOnlyAndOnlyHitsBack）
                    ctx.assertTrue(distance<=25.6+.5,"autonomous relay exceeded FOLLOW render boundary: "+distance);
                    var leg=BrainProbe.of(unit).returns();
                    if(leg!=null&&leg.since()>=0)lastReason[0]=leg.reason()+"@"+leg.since();
                    if(leg!=null&&leg.defending())ctx.assertTrue(maxDistance[0]>25.6,
                            "defend-only return although the soldier never left the circle (leg "+leg+", maxDistance "+maxDistance[0]+")");
                    for(int i=3;i<enemies.size();i++)ctx.assertTrue(unit.target!=enemies.get(i),"a mob outside the circle was taken: "+i);
                    if(!returned[0]&&!enemies.get(0).isAlive()&&!enemies.get(1).isAlive()&&!enemies.get(2).isAlive()){returned[0]=true;returnAt[0]=tick;}
                }else{
                    if(distance>25.6&&unit.target==enemies.getFirst())outsideAttack[0]=true;
                    if(!enemies.getFirst().isAlive()){
                        ctx.assertTrue(unit.target!=enemies.get(1),"named ATTACK exemption must not transfer to the next outside mob");
                        if(BrainProbe.of(unit).legacy("view.attack()",java.util.UUID.class)==null)returned[0]=true;
                    }
                }
                boolean home=returned[0]&&!unit.followCombat.returning()&&BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class)!=null&&!BrainProbe.of(unit).legacy("order().move()",Boolean.class)
                        &&BrainProbe.of(unit).legacy("order().dest()",io.github.noncontextual.playerecho.brain.core.Vec3.class)!=null&&Math.hypot(actor.getX()-BrainProbe.of(unit).legacy("order().dest()",io.github.noncontextual.playerecho.brain.core.Vec3.class).x(),actor.getZ()-BrainProbe.of(unit).legacy("order().dest()",io.github.noncontextual.playerecho.brain.core.Vec3.class).z())<=unit.habits.profile().num("regroup.followRadius",2.5);
                settled[0]=home?settled[0]+1:0;
                if(settled[0]>=12){
                    ctx.assertTrue(mode==0||outsideAttack[0],"named target must actually be pursued beyond the automatic radius");
                    SoldierGameTests.log("AC-FOLLOW-SCOPE mode=%d maxDistance=%.3f returnAt=%d defenceHit=%s outsideAttack=%s",mode,maxDistance[0],returnAt[0],defenceHit[0],outsideAttack[0]);
                    cleanup(server,savedView,enemies);return true;
                }
                return false;
            }catch(RuntimeException failure){cleanup(server,savedView,enemies);throw failure;}
        });
    }
    /**
     * AC-RING-B2（11-07 作者裁定）：跟随的兵自己落到圈外（贴着靶子打时首领走开，兵离首领约 41 格 &gt; 视距 2 的 25.6）→ 打 → 执行命令记出界、只自卫回去；
     * 回程贴身打过它的尸壳被还手，没打过它的不取，需要从不为打；回到圈内 backInside（23.04）解除
     */
    @GameTest(environment="fakesoldiers-gametest:ac_follow_scope_chase_out",structure="fakesoldiers-gametest:arena_open",maxTicks=1300)
    public void chasingPastTheScopeReturnsDefendOnlyAndOnlyHitsBack(GameTestHelper ctx){
        SoldierGameTests.reset(ctx,110390);
        var server=ctx.getLevel().getServer();int savedView=server.getPlayerList().getViewDistance();
        String[] name={null};int[] phase={0},returnAt={-1};boolean[] defenceHit={false};
        List<Husk> enemies=new ArrayList<>();Husk[] quarry={null},defence={null},passer={null};
        LeaderPanelGameTests.run(ctx,"gt_follow_scope_chase",(leader,tick)->{
            try{
                ctx.assertTrue(tick<1200,"chase-out timeout phase="+phase[0]+" defenceHit="+defenceHit[0]);
                if(phase[0]==0){
                    SoldierGameTests.arena(ctx,6);server.getPlayerList().setViewDistance(2);
                    var at=ctx.absoluteVec(new Vec3(40.5,1,40.5));leader.teleportTo(at.x,at.y,at.z);
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),ctx.absoluteVec(new Vec3(43.5,1,48.5)),-90,
                            TroopFixture.SOLDIER,leader.getUUID(),false,1),"spawn actual following soldier");
                    name[0]=BotSpawning.lastSpawned;phase[0]=1;return false;
                }
                var unit=NullArmy.units().get(name[0]);var actor=unit==null?null:server.getPlayerList().getPlayer(unit.id);
                if(actor==null||actor.tickCount<6||BrainProbe.of(unit).legacy("shadow",Soldier.class)==null||HostFetch.of(actor).busy())return false;
                if(phase[0]==1){
                    actor.getInventory().clearContent();actor.getInventory().setItem(0,new ItemStack(Items.NETHERITE_SWORD));
                    actor.getInventory().setSelectedSlot(0);actor.setItemInHand(InteractionHand.OFF_HAND,ItemStack.EMPTY);
                    quarry[0]=mob(ctx,new Vec3(58.5,1,52.5),12);
                    quarry[0].getAttribute(Attributes.MAX_HEALTH).setBaseValue(200);quarry[0].setHealth(200);enemies.add(quarry[0]);
                    phase[0]=2;return false;
                }
                ctx.assertTrue(actor.isAlive(),"real actor must remain alive");
                double distance=Math.hypot(actor.getX()-leader.getX(),actor.getZ()-leader.getZ());
                var leg=BrainProbe.of(unit).returns();
                if(tick%20==0)ModLog.LOG.info("[follow-scope-chase] t={} phase={} pos={} leaderDist={} target={} leg={} need={}",tick,phase[0],ctx.relativeVec(actor.position()),
                        distance,unit.target==null?null:unit.target.getUUID(),leg,BrainProbe.of(unit).need());
                if(phase[0]==2){
                    // 兵贴上靶子在打：首领往反方向走开，兵自己落到圈外（追目标追出跟随范围的同一事实：兵在圈外）
                    if(unit.target==quarry[0]&&actor.distanceTo(quarry[0])<=4){
                        var at=ctx.absoluteVec(new Vec3(20.5,1,30.5));leader.teleportTo(at.x,at.y,at.z);phase[0]=3;
                    }
                    return false;
                }
                if(phase[0]==3){
                    if(leg!=null&&leg.defending()){
                        ctx.assertTrue(leg.reason()==io.github.noncontextual.playerecho.brain.core.ReturnCommitment.Reason.OUT_OF_SCOPE,"chased out of the circle: the return is out of scope, got "+leg);
                        returnAt[0]=tick;
                        var toward=leader.position().subtract(actor.position()).multiply(1,0,1).normalize();
                        var side=new Vec3(-toward.z,0,toward.x);
                        defence[0]=mob(ctx,ctx.relativeVec(actor.position().add(toward.scale(1.6))),12);enemies.add(defence[0]);
                        passer[0]=mob(ctx,ctx.relativeVec(actor.position().add(toward.scale(3.5)).add(side.scale(1.2))),12);enemies.add(passer[0]);
                        // 贴身攻击者真打兵一下（R3-6：只自卫只对近期打过我的），打完清掉击退
                        actor.hurtServer(ctx.getLevel(),ctx.getLevel().damageSources().mobAttack(defence[0]),1f);
                        actor.setDeltaMovement(Vec3.ZERO);actor.needsSync=true;
                        phase[0]=4;
                    }
                    return false;
                }
                if(defence[0].getHealth()<12)defenceHit[0]=true;
                if(unit.followCombat.returning()){
                    ctx.assertTrue(BrainProbe.of(unit).need()!=io.github.noncontextual.playerecho.brain.core.Need.FIGHT,"defend-only return: the need never becomes FIGHT (leg "+leg+")");
                    ctx.assertTrue(unit.target!=passer[0],"defend-only return took a mob that never hit it");
                    if(tick-returnAt[0]>100&&defence[0].isAlive())defence[0].discard();
                    return false;
                }
                double back=unit.followCombat.backInside();
                ctx.assertTrue(distance<=back+1.0,"released before being back inside: leaderDist "+distance+" backInside "+back);
                ctx.assertTrue(defenceHit[0],"the close attacker on the way back must be hit back");
                SoldierGameTests.log("AC-RING-B2 chase-out pass: defend-only from %d, released at %d at leaderDist %.1f (backInside %.2f)",returnAt[0],tick,distance,back);
                cleanup(server,savedView,enemies);return true;
            }catch(RuntimeException failure){cleanup(server,savedView,enemies);throw failure;}
        });
    }

    /**
     * AC-RING-B2（11-07 作者裁定）：视距 4（圈 51.2）、兵在离首领约 36 格处，四只尸壳在离首领 41–45 格（圈内），一只在 59 格（圈外、看得见）。
     * 改前：打死第一只时最近 20 tick 挡掉过圈外那只 → 出界归队、只还手，其余三只（不打人）没人打。判据：圈内的全打死，期间从不只自卫、从不取圈外那只
     */
    @GameTest(environment="fakesoldiers-gametest:ac_follow_scope_crowd",structure="fakesoldiers-gametest:arena_open",maxTicks=1000)
    public void crowdFortyBlocksOutKeepsFightingWithoutDefendOnly(GameTestHelper ctx){
        SoldierGameTests.reset(ctx,110391);
        var server=ctx.getLevel().getServer();int savedView=server.getPlayerList().getViewDistance();
        String[] name={null};int[] phase={0};
        List<Husk> crowd=new ArrayList<>(),enemies=new ArrayList<>();Husk[] bait={null};
        LeaderPanelGameTests.run(ctx,"gt_follow_scope_crowd",(leader,tick)->{
            try{
                ctx.assertTrue(tick<900,"crowd timeout: alive "+crowd.stream().filter(Husk::isAlive).count());
                if(phase[0]==0){
                    SoldierGameTests.arena(ctx,6);server.getPlayerList().setViewDistance(4);
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),ctx.absoluteVec(new Vec3(40.5,1,30.5)),-90,
                            TroopFixture.SOLDIER,leader.getUUID(),false,1),"spawn actual following soldier");
                    name[0]=BotSpawning.lastSpawned;phase[0]=1;return false;
                }
                var unit=NullArmy.units().get(name[0]);var actor=unit==null?null:server.getPlayerList().getPlayer(unit.id);
                if(actor==null||actor.tickCount<6||BrainProbe.of(unit).legacy("shadow",Soldier.class)==null||HostFetch.of(actor).busy())return false;
                if(phase[0]==1){
                    actor.getInventory().clearContent();actor.getInventory().setItem(0,new ItemStack(Items.NETHERITE_SWORD));
                    actor.getInventory().setSelectedSlot(0);actor.setItemInHand(InteractionHand.OFF_HAND,ItemStack.EMPTY);
                    for(Vec3 at:new Vec3[]{new Vec3(44.5,1,34.5),new Vec3(46.5,1,31.5),new Vec3(43.5,1,37.5),new Vec3(47.5,1,36.5)})crowd.add(mob(ctx,at,6));
                    enemies.addAll(crowd);
                    bait[0]=mob(ctx,new Vec3(58.5,1,44.5),6);enemies.add(bait[0]);
                    phase[0]=2;return false;
                }
                ctx.assertTrue(actor.isAlive(),"real actor must remain alive");
                double distance=Math.hypot(actor.getX()-leader.getX(),actor.getZ()-leader.getZ());
                var leg=BrainProbe.of(unit).returns();
                if(tick%20==0)ModLog.LOG.info("[follow-scope-crowd] t={} pos={} leaderDist={} target={} leg={} need={} alive={}",tick,ctx.relativeVec(actor.position()),
                        distance,unit.target==null?null:unit.target.getUUID(),leg,BrainProbe.of(unit).need(),crowd.stream().filter(Husk::isAlive).count());
                ctx.assertTrue(unit.target!=bait[0],"the mob outside the circle was taken");
                ctx.assertTrue(!unit.followCombat.returning(),"defend-only inside the circle with the crowd still there (leg "+leg+", leaderDist "+distance+")");
                if(crowd.stream().noneMatch(Husk::isAlive)){
                    SoldierGameTests.log("AC-RING-B2 crowd pass: all four killed by tick %d, never defend-only, leaderDist %.1f",tick,distance);
                    cleanup(server,savedView,enemies);return true;
                }
                return false;
            }catch(RuntimeException failure){cleanup(server,savedView,enemies);throw failure;}
        });
    }

    /** Read actual perception, the real slot's pending run and the previous native action report; never drives the actor. */
    private static void defenceDiagnostic(GameTestHelper ctx,ServerPlayer actor,BotUnit unit,Husk defence,int tick,int returnAt){
        var shadow=BrainProbe.of(unit).legacy("shadow",Soldier.class);var s=shadow.snap;var target=s.target();var main=shadow.engage;var run=main.current();var in=BotInput.of(actor);var report=BotInput.report(actor);
        var eye=actor.getEyePosition();var enemyEye=defence.getEyePosition();
        boolean screen=io.github.noncontextual.playerecho.brain.core.Notice.onScreen(new io.github.noncontextual.playerecho.brain.core.Vec3(eye.x,eye.y,eye.z),actor.getYRot(),actor.getXRot(),
                new io.github.noncontextual.playerecho.brain.core.Vec3(enemyEye.x,enemyEye.y,enemyEye.z),unit.noticeFov,unit.noticeFovV);
        var cross=Sight.crosshair(actor);int crossId=cross instanceof net.minecraft.world.phys.EntityHitResult hit?hit.getEntity().getId():-1;
        SoldierGameTests.log("FOLLOW-DEFENCE t=%d sinceReturn=%d server=%d snapshot=%d actualPos=%s actualVel=%s actualYaw=%.3f actualPitch=%.3f defence=%d defencePos=%s defenceHP=%.3f actualDist=%.3f actualReachSeen=%s actualLOS=%s actualDetectable=%s actualOnScreen=%s actualCrosshair=%s/%d selectedTarget=%s snapTarget=%d snapVisible=%s snapReach=%s snapCrosshair=%s snapDist=%.3f defendOnly=%s returning=%s fight=%s/%s gates=%s/%s order=%s",
                tick,tick-returnAt,ctx.getLevel().getServer().getTickCount(),s.tick,ctx.relativeVec(actor.position()),actor.getDeltaMovement(),actor.getYRot(),actor.getXRot(),defence.getId(),ctx.relativeVec(defence.position()),defence.getHealth(),actor.distanceTo(defence),Sight.inReachSeen(actor,defence,3),actor.hasLineOfSight(defence),Visibility.detectable(actor,defence),screen,cross.getType(),crossId,unit.target==null?null:unit.target.getId(),target==null?-1:target.id,target!=null&&target.visible,target!=null&&target.inReach,target!=null&&target.crosshair,target==null?Double.NaN:target.dist,unit.combatScope.combatDefendOnly(),unit.followCombat.returning(),s.fight.style,s.fight.phase,s.fight.melee(),s.fight.engage(),BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class));
        SoldierGameTests.log("FOLLOW-DEFENCE-ACTION t=%d run=%s started=%s planned=%s k=%s attackDenied=%s clicked=%s denials=%s picks=%s snapAttackProgress=%.4f snapAttackPerTick=%.5f sinceSwing=%d actualCooldown=%.4f slot=%d item=%s cursor=%s slotLock=%d reportAttack=%s swung=%s hitEntity=%s hitId=%d snapshotAttack=%s LOOK=%s MOVE=%s input=%s why=%s",
                tick,run==null?null:run.skill.id(),run==null?null:run.startTick,run==null?null:run.plannedAttack,run!=null&&run.has("k")?run.param("k"):null,run==null?null:run.attackDenied,
                BrainProbe.of(unit).legacy("shadow.engage.clicked",Boolean.class),BrainProbe.of(unit).legacy("shadow.engage.denials",Integer.class),main.picks(),s.self.attackProgress,s.self.attackPerTick,s.self.sinceSwing,actor.getAttackStrengthScale(.5f),actor.getInventory().getSelectedSlot(),actor.getMainHandItem(),actor.containerMenu.getCarried(),s.inv.slotLock,report.attack,report.swung,report.hitEntity,report.hitId,s.report.attack,in.lookBy,in.moveBy,in.frame(),io.github.noncontextual.playerecho.brain.BrainSystem.why(unit.id));
    }
    private static Husk mob(GameTestHelper ctx,Vec3 at,float health){
        var mob=ctx.spawn(EntityType.HUSK,at);mob.setNoAi(true);mob.setHealth(health);
        mob.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);return mob;
    }
    private static void cleanup(net.minecraft.server.MinecraftServer server,int view,List<Husk> enemies){
        for(var enemy:enemies)if(!enemy.isRemoved())enemy.discard();server.getPlayerList().setViewDistance(view);
    }
}
