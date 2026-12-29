package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.dev.PvpBench;
import io.github.noncontextual.playerecho.kits.McTiers;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.unit.UnitFixtures;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.LeaderDraws;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.CalloutAnswer;
import io.github.noncontextual.playerecho.brain.core.SimpleTargetPolicy;
import io.github.noncontextual.playerecho.brain.skill.mace.FlightContinuation;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Real army/commands/actors/terrain. No selector, Snapshot, actor position or native input is patched. */
public class SimpleTargetGameTests {
    /** 烟花推进平飞的水平速度上限（原版稳态约 1.7 格/tick），留一点余量 */
    private static final double ELYTRA_CRUISE=1.8;
    private static BotUnit unit(GameTestHelper ctx) {
        ctx.assertTrue(NullArmy.soldiers().size()==1,"fixture requires exactly one real soldier");
        return NullArmy.soldiers().iterator().next();
    }
    private static ServerPlayer actor(GameTestHelper ctx,BotUnit unit) {
        var actor=ctx.getLevel().getServer().getPlayerList().getPlayer(unit.id);
        ctx.assertTrue(actor!=null&&actor.isAlive(),"actual native actor must remain alive");return actor;
    }
    private static Husk dummy(GameTestHelper ctx,Vec3 absolute) {
        var target=SoldierGameTests.dummy(ctx,ctx.relativeVec(absolute));target.setSilent(true);return target;
    }
    private static void hold(GameTestHelper ctx,ServerPlayer leader,ServerPlayer actor) {
        var at=actor.position();var receipt=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),
                LeaderDispatcher.Action.of("null","order","area",java.math.BigDecimal.valueOf(at.x).toPlainString(),java.math.BigDecimal.valueOf(at.y).toPlainString(),java.math.BigDecimal.valueOf(at.z).toPlainString()).at("all"));
        ctx.assertTrue(receipt.ok(),"real HOLD accepted: "+receipt.text());
    }
    private static void attack(GameTestHelper ctx,ServerPlayer leader,Husk target) {
        var receipt=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),LeaderDispatcher.Action.of("null","order","attack",target.getStringUUID()).at("all"));
        ctx.assertTrue(receipt.ok(),"real explicit attack accepted: "+receipt.text());
    }
    @GameTest(environment="fakesoldiers-gametest:ac_simple_target_blocked",structure="fakesoldiers-gametest:arena_open",maxTicks=700)
    public void fourHiddenNearestDoNotStarveFifthAndRetainedTargetUsesLastKnownPosition(GameTestHelper ctx) {
        int[] stage={0},began={0},retained={0},hiddenFrames={0};var hidden=new ArrayList<Husk>();Husk[] visible={null},closer={null};
        Vec3[] fix={null};
        LeaderOrderGameTests.army(ctx,11040501,"gt_simple_block",1,(leader,tick)->{
            var u=unit(ctx);var actor=actor(ctx,u);var world=ctx.getLevel();
            ctx.assertTrue(tick<580,"simple blocked/memory native timeout stage="+stage[0]);
            if(stage[0]==0) {
                hold(ctx,leader,actor);var feet=actor.blockPosition();
                for(int dx=-4;dx<=4;dx++)for(int dz=-8;dz<=-2;dz++)for(int dy=0;dy<=7;dy++)
                    if(dx==-4||dx==4||dz==-8||dz==-2||dy==7)world.setBlock(feet.offset(dx,dy,dz),Blocks.BEDROCK.defaultBlockState(),3);
                for(int i=0;i<4;i++)hidden.add(dummy(ctx,new Vec3(feet.getX()-.5+i,feet.getY(),feet.getZ()-4.5)));
                visible[0]=dummy(ctx,actor.position().add(10,0,0));
                for(var h:hidden)ctx.assertTrue(!actor.hasLineOfSight(h)&&actor.distanceTo(h)<actor.distanceTo(visible[0]),"four actual closer enemies must be behind the sealed real wall");
                ctx.assertTrue(actor.hasLineOfSight(visible[0]),"fifth enemy must be actually visible");stage[0]=1;began[0]=tick.intValue();return false;
            }
            for(var h:hidden)ctx.assertTrue(u.target!=h,"sealed unseen enemy cannot be newly acquired");
            if(stage[0]==1) {
                if(u.target!=visible[0]){ctx.assertTrue(tick-began[0]<120,"four blocked enemies starved the fifth visible one");return false;}
                ctx.assertTrue(u.targeting.lastAcquiredSource()==SimpleTargetPolicy.Source.NEAREST,"actual acquisition must use nearest source");
                closer[0]=dummy(ctx,actor.position().add(0,0,2));stage[0]=2;began[0]=tick.intValue();return false;
            }
            if(stage[0]==2) {
                ctx.assertTrue(u.target==visible[0],"valid previous target must win over a newly closer enemy");retained[0]++;
                if(tick-began[0]<8)return false;
                closer[0].discard();fix[0]=visible[0].position();
                int x=(int)Math.floor((actor.getX()+fix[0].x)*.5),z=actor.getBlockZ(),y=actor.getBlockY();
                for(int dz=-12;dz<=12;dz++)for(int dy=0;dy<=8;dy++)world.setBlock(new BlockPos(x,y+dy,z+dz),Blocks.BEDROCK.defaultBlockState(),3);
                visible[0].teleportTo(fix[0].x,fix[0].y,fix[0].z+5); // Only the enemy moves behind the new wall.
                ctx.assertTrue(!actor.hasLineOfSight(visible[0]),"memory control must actually hide the moved enemy");stage[0]=3;began[0]=tick.intValue();return false;
            }
            if(!actor.hasLineOfSight(visible[0])&&u.target==visible[0]&&u.memory.known()) {
                var belief=u.memory.belief(world.getServer().getTickCount());
                ctx.assertTrue(Math.hypot(belief.x()-fix[0].x,belief.z()-fix[0].z)<.6,"retained hidden pursuit must use known position rather than the enemy's new hidden coordinates");hiddenFrames[0]++;
            }
            if(tick-began[0]>=10) {
                ctx.assertTrue(retained[0]>=8&&hiddenFrames[0]>=3,"must observe actual retained and hidden-memory native frames");
                for(var h:hidden)h.discard();visible[0].discard();return true;
            }
            return false;
        });
    }
    @GameTest(environment="fakesoldiers-gametest:ac_simple_target_invalid",structure="fakesoldiers-gametest:arena_open",maxTicks=650)
    public void realSpectatorAndDeadTargetAreReleasedWithoutAdoptingNonHostileMob(GameTestHelper ctx) {
        int[] stage={0},mark={0};Husk[] replacement={null};
        LeaderOrderGameTests.army(ctx,11040502,"gt_simple_valid",1,(leader,tick)->{
            var u=unit(ctx);var actor=actor(ctx,u);ctx.assertTrue(tick<540,"invalid-target native timeout stage="+stage[0]);
            var enemy=LeaderOrderGameTests.fake(ctx,"gt_simple_enemy",ctx.relativeVec(actor.position().add(3,0,0)),true);
            if(enemy==null||enemy.tickCount<3)return false;
            if(stage[0]==0){hold(ctx,leader,actor);stage[0]=1;mark[0]=tick.intValue();}
            if(stage[0]==1) {
                if(u.target!=enemy){ctx.assertTrue(tick-mark[0]<100,"actual enemy player positive control was never acquired");return false;}
                enemy.setGameMode(GameType.SPECTATOR);
                var cow=ctx.spawn(EntityType.COW,ctx.relativeVec(actor.position().add(0,0,2)));cow.setNoAi(true);cow.setSilent(true);
                ctx.assertTrue(!CalloutAnswer.enemyOf(actor,cow),"default active-target config must reject the nonhostile cow");
                replacement[0]=dummy(ctx,actor.position().add(6,0,0));stage[0]=2;mark[0]=tick.intValue();return false;
            }
            if(stage[0]==2) {
                ctx.assertTrue(u.target!=enemy,"a native spectator cannot remain a target");
                if(u.target!=replacement[0]){ctx.assertTrue(tick-mark[0]<80,"live visible replacement was not acquired");return false;}
                replacement[0].discard();stage[0]=3;mark[0]=tick.intValue();return false;
            }
            ctx.assertTrue(u.target!=enemy&&u.target!=replacement[0],"spectator and removed target must not remain selected");
            if(tick-mark[0]>=20){ctx.assertTrue(u.target==null&&u.targeting.current()<0,"nonhostile mob is not a replacement enemy");return true;}return false;
        });
    }
    @GameTest(environment="fakesoldiers-gametest:ac_simple_target_explicit",structure="fakesoldiers-gametest:arena_escape",maxTicks=850)
    public void visibleFarExplicitCommandPreemptsBusyPreviousTargetWithoutAProbabilityRoll(GameTestHelper ctx) {
        int[] stage={0},mark={0};Husk[] old={null},far={null};List<BlockPos> screen=new ArrayList<>();
        LeaderOrderGameTests.army(ctx,11040503,"gt_simple_order",1,(leader,tick)->{
            var u=unit(ctx);var actor=actor(ctx,u);ctx.assertTrue(tick<720,"explicit-target timeout stage="+stage[0]);
            if(stage[0]==0){hold(ctx,leader,actor);old[0]=dummy(ctx,actor.position().add(2,0,0));far[0]=dummy(ctx,actor.position().add(70,0,0));stage[0]=1;mark[0]=tick.intValue();return false;}
            if(stage[0]==1) {
                if(u.target!=old[0]){ctx.assertTrue(tick-mark[0]<100,"busy previous target positive control not acquired");return false;}
                ctx.assertTrue(actor.distanceTo(old[0])<=BotUnit.BUSY_WITHIN&&actor.distanceTo(far[0])>16,"fixture requires busy previous and far explicit target");
                int x=(int)Math.floor((actor.getX()+far[0].getX())*.5),y=actor.getBlockY(),z=actor.getBlockZ();
                for(int dz=-8;dz<=8;dz++)for(int dy=0;dy<=9;dy++){var at=new BlockPos(x,y+dy,z+dz);screen.add(at);ctx.getLevel().setBlock(at,Blocks.BEDROCK.defaultBlockState(),3);}
                ctx.assertTrue(!actor.hasLineOfSight(far[0]),"explicit target must first be genuinely unknown behind terrain");
                attack(ctx,leader,far[0]);stage[0]=2;mark[0]=tick.intValue();return false;
            }
            if(stage[0]==2){
                ctx.assertTrue(u.target!=far[0]&&!actor.hasLineOfSight(far[0]),"explicit command cannot acquire its wall-hidden target without legal sight");
                if(tick-mark[0]<20)return false;
                for(var at:screen)ctx.getLevel().setBlock(at,Blocks.AIR.defaultBlockState(),3);
                ctx.assertTrue(actor.hasLineOfSight(far[0])&&actor.distanceTo(old[0])<=BotUnit.BUSY_WITHIN,"real screen removal must expose far command while previous fight remains busy");
                stage[0]=3;mark[0]=tick.intValue();return false;
            }
            if(u.target==far[0]) {
                ctx.assertTrue(UnitFixtures.attackSeen(u)&&UnitFixtures.meleeRoll(u)==1&&u.targeting.source()==SimpleTargetPolicy.Source.EXPLICIT,"real seen command must use explicit source and preempt rather than finish old fight");
                old[0].discard();far[0].discard();return true;
            }
            ctx.assertTrue(tick-mark[0]<160,"explicit visible target never preempted busy target");return false;
        });
    }
    @GameTest(environment="fakesoldiers-gametest:ac_simple_target_air_owner",structure="fakesoldiers-gametest:arena_escape",maxTicks=1000)
    public void explicitAttackDuringRealFlightKeepsBodyControllerAndOriginalEpisodeLimit(GameTestHelper ctx) {
        int[] phase={0},mark={0},airFrames={0};boolean[] landed={false};String[] name={null},life={null};long[] started={0};Husk[] target={null};Vec3[] previous={null};
        long seed=11040504;Long oldSeed=BotUnit.testSeed;
        LeaderPanelGameTests.run(ctx,"gt_simple_air",(leader,tick)->{
            try{
                var world=ctx.getLevel();var server=world.getServer();ctx.assertTrue(tick<900,"air-owner native timeout phase="+phase[0]);
                if(phase[0]==0){
                    for(int x=1;x<=210;x++)for(int z=24;z<=60;z++){ctx.setBlock(new BlockPos(x,0,z),Blocks.STONE);for(int y=1;y<=42;y++)ctx.setBlock(new BlockPos(x,y,z),Blocks.AIR);}
                    var end=ctx.absoluteVec(new Vec3(180.5,1,40.5));leader.teleportTo(world,end.x,end.y,end.z,Set.of(),90,0,false);
                    BotUnit.testSeed=seed;var rng=io.github.noncontextual.playerecho.brain.core.GlobalRng.get();io.github.noncontextual.playerecho.brain.core.GlobalRng.set(io.github.noncontextual.playerecho.brain.core.Rng.seeded(seed));
                    try{ctx.assertTrue(GtFixtures.troop(world,ctx.absoluteVec(new Vec3(20.5,1,40.5)),-90,TroopFixture.COMMANDER,leader.getUUID(),false),"real ordinary flight actor spawn");}finally{io.github.noncontextual.playerecho.brain.core.GlobalRng.set(rng);}
                    name[0]=BotSpawning.lastSpawned;phase[0]=1;return false;
                }
                var u=NullArmy.units().get(name[0]);var actor=server.getPlayerList().getPlayerByName(name[0]);
                if(phase[0]>1)ctx.assertTrue(u!=null&&actor!=null,"actual airborne body/life disappeared");
                if(u==null||actor==null||actor.tickCount<3)return false;
                if(phase[0]==1){
                    actor.getInventory().clearContent();actor.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.NETHERITE_CHESTPLATE));actor.setItemSlot(EquipmentSlot.OFFHAND,ItemStack.EMPTY);
                    actor.getInventory().setItem(0,new ItemStack(Items.NETHERITE_SWORD));actor.getInventory().setItem(2,new ItemStack(Items.ELYTRA));actor.getInventory().setItem(3,new ItemStack(Items.FIREWORK_ROCKET,64));actor.getInventory().setItem(4,new ItemStack(Items.COOKED_BEEF,64));
                    for(String atom:new String[]{"glide","firework","quickSwap","armorSwap"})u.habits.profile().override("tier."+atom,3);
                    u.habits.profile().override("travel.preferFlight", 1000);u.habits.profile().override("route.ELYTRA", 1000);u.habits.profile().override("travel.windLaunch",0);
                    ctx.assertTrue(LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),LeaderDispatcher.Action.of("null","order","follow").at("all")).ok(),"real distant FOLLOW accepted");
                    life[0]=u.incarnation;previous[0]=actor.position();phase[0]=2;return false;
                }
                ctx.assertTrue(actor.isAlive()&&life[0].equals(u.incarnation)&&actor.position().distanceTo(previous[0])<6,"native actor/life and continuous motion retained");previous[0]=actor.position();
                var pack=BrainProbe.of(u).legacy("shadow.mace",MacePack.class);var cont=BrainProbe.of(u).legacy("shadow.mace.continuation",FlightContinuation.class);
                if(phase[0]==2){
                    if(!actor.isFallFlying()||actor.getY()<ctx.absolutePos(BlockPos.ZERO).getY()+4||!pack.lift.bodyActive())return false;
                    started[0]=BrainProbe.of(u).legacy("shadow.mace.lift.started",Long.class);
                    // 靶子放在听令延迟内飞不到的前方（R5-3）：兵在空中听到命令时靶子仍在前面、看得见，不会先飞过靶子落地再找
                    var direction=actor.getLookAngle().multiply(1,0,1).normalize();target[0]=dummy(ctx,actor.position().add(direction.scale(ELYTRA_CRUISE*LeaderDraws.HEAR_MAX+4)));target[0].setNoGravity(true);
                    attack(ctx,leader,target[0]);phase[0]=3;mark[0]=tick;return false;
                }
                // 归属只考下令时那一段飞行：phase 3 后第一次着地即结束，之后的地面起跳不是这次空中段（R5-3）
                if(actor.onGround()||actor.isInWater())landed[0]=true;
                if(!landed[0]){
                    airFrames[0]++;
                    ctx.assertTrue(pack.lift.bodyActive()||cont.active()||pack.slot.airRunning()||pack.recovery.active()||pack.descend.active(),"explicit selection cannot abandon the real airborne body owner");
                    if(pack.lift.bodyActive())ctx.assertTrue(BrainProbe.of(u).legacy("shadow.mace.lift.started",Long.class)==started[0],"target change cannot reset original FollowLift start");
                    if(cont.active())ctx.assertTrue(BrainProbe.of(u).legacy("shadow.mace.continuation.deadline",Long.class)<=started[0]+300,"handoff cannot renew original episode deadline");
                }
                if(u.target==target[0]&&tick-mark[0]>=12){ctx.assertTrue(airFrames[0]>=4&&u.targeting.source()==SimpleTargetPolicy.Source.EXPLICIT,"real explicit target acquired while continuing observed physical air frames");target[0].discard();BotUnit.testSeed=oldSeed;return true;}
                ctx.assertTrue(tick-mark[0]<120,"explicit command was not acquired during flight");return false;
            }catch(RuntimeException|Error e){BotUnit.testSeed=oldSeed;throw e;}
        });
    }


    @GameTest(environment = "fakesoldiers-gametest:ac_melee_choice", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void meleeChoice(GameTestHelper ctx) {
        LeaderOrderGameTests.rounds(ctx, 6, r -> 291200L + r, r -> "gt_foe_l" + r, new TroopFixture[0], r -> {
            boolean split = r < 3;
            String[] names = {"gt_pick" + r, "gt_busy" + r, "gt_free" + r, "gt_mate" + r};
            Vec3[] feet = {new Vec3(40.5, 1, 40.5), new Vec3(40, 1, split ? 43 : 53),
                    new Vec3(41.4, 1, 43), new Vec3(38.5, 1, 40.5)};
            ServerPlayer[] bots = new ServerPlayer[split ? 4 : 3];
            int[] stage = {0};
            long[] start = {0};
            return (leader, tick) -> {
                var level = ctx.getLevel();
                if (stage[0] == 0) {
                    for (int i = 0; i < bots.length; i++) {
                        var src = i == 0 || i == 3 ? leader.createCommandSourceStack() : level.getServer().createCommandSourceStack();
                        ctx.assertTrue(PvpBench.spawn(src, level, ctx.absoluteVec(feet[i]), i == 0 || i == 3 ? 0 : 180,
                                names[i], McTiers.kitId("sword"), 3), "出兵失败");
                    }
                    stage[0]++;
                    return false;
                }
                if (stage[0] == 1) {
                    for (int i = 0; i < bots.length; i++) {
                        bots[i] = PvpBench.online(level.getServer(), names[i]);
                        if (bots[i] == null || bots[i].tickCount < PvpBenchGameTests.JOIN_AGE) return false;
                    }
                    PvpBench.team(level.getServer(), PvpBenchGameTests.TEAM_B, net.minecraft.ChatFormatting.BLUE);
                    PvpBench.configure(bots[1], PvpBenchGameTests.TEAM_B, null);
                    PvpBench.configure(bots[2], PvpBenchGameTests.TEAM_B, null);
                    PvpBench.release(bots[1]);
                    PvpBench.release(bots[2]);
                    bots[1].addTag("sr.enemy");
                    if (split) {
                        bots[2].addTag("sr.enemy");
                        PvpBench.configure(bots[3], null, bots[1].getUUID());
                        PvpBench.release(bots[3]);
                    } else PvpBench.release(bots[0]);
                    stage[0]++;
                    start[0] = tick;
                    return false;
                }
                var actor = bots[0];
                var u = NullArmy.unitOf(actor);
                ctx.assertTrue(tick - start[0] < 80, "选敌超时 " + r + " " + stage[0]);
                if (stage[0] == 2) {
                    if (NullArmy.unitOf(split ? bots[3] : actor).target != bots[1]) return false;
                    if (split) PvpBench.release(actor);
                    else {
                        bots[2].addTag("sr.enemy");
                        ctx.assertTrue(bots[2].hasLineOfSight(actor) && bots[2].distanceTo(actor) <= 3, "近战攻击者必须能命中");
                        float hp = actor.getHealth();
                        bots[2].attack(actor);
                        ctx.assertTrue(actor.getHealth() < hp, "未造成近战伤害");
                    }
                    stage[0]++;
                    start[0] = tick;
                    return false;
                }
                if (split && u.target == null) return false;
                ctx.assertTrue(u.target == bots[2], split ? "应优先选择无人接战的对手" : "应在受击后首个决策刻转向近身攻击者");
                if (split) ctx.assertTrue(NullArmy.unitOf(bots[3]).target == bots[1], "显式目标必须保留");
                SoldierGameTests.log("[melee-choice] seed=%d scene=%s picked=other ticks=%d source=%s", 291200 + r,
                        split ? "split" : "counter", tick - start[0], u.targeting.source());
                return true;
            };
        });
    }
}
