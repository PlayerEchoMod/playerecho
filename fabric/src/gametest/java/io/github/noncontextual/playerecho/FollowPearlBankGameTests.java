package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.perception.PearlTeleports;
import io.github.noncontextual.playerecho.brain.skill.mace.FollowLift;
import io.github.noncontextual.playerecho.brain.core.PearlLanding;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

/** A follower can see the opposite bank and has a single pearl as its only crossing resource. */
public class FollowPearlBankGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_follow_direct_pearl_bank", structure="fakesoldiers-gametest:arena_open", maxTicks=700)
    public void followsOverAnOpenGapWithOnePearl(GameTestHelper ctx) {
        class Run implements LeaderPanelGameTests.Scenario {
            boolean spawned, equipped, sawProjectile, groundedThrow, arrived, insideAtTeleport;
            int initialTeleports, initialPearls, initialWind;
            double landingX, impactError=Double.NaN;
            PearlLanding accepted;

            void bank(int from,int to) {
                for(int x=from;x<=to;x++) for(int z=33;z<=47;z++)
                    ctx.setBlock(new BlockPos(x,9,z),Blocks.OBSIDIAN);
            }

            @Override public boolean tick(ServerPlayer leader,int tick) {
                var server=ctx.getLevel().getServer();
                var start=ctx.absoluteVec(new net.minecraft.world.phys.Vec3(17.5,10,40.5));
                var far=ctx.absoluteVec(new net.minecraft.world.phys.Vec3(40.5,10,40.5));
                if(!spawned) {
                    if(tick<3) return false;
                    SoldierGameTests.arena(ctx,32);
                    bank(8,19);
                    bank(33,58);
                    leader.snapTo(far);
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),start,-90,
                            TroopFixture.COMMANDER,leader.getUUID(),false),"spawn direct-pearl follower");
                    spawned=true;
                    return false;
                }
                var unit=NullArmy.units().values().stream().filter(u -> leader.getUUID().equals(u.owner)).findFirst().orElse(null);
                var actor=unit==null ? null : server.getPlayerList().getPlayer(unit.id);
                if(actor==null) return false;
                if(!equipped) {
                    actor.getInventory().clearContent();
                    actor.setItemSlot(EquipmentSlot.CHEST,ItemStack.EMPTY);
                    actor.getInventory().setItem(2,new ItemStack(Items.ENDER_PEARL));
                    for(String atom:new String[]{"pearlThrow","aim","quickSwap"})
                        unit.habits.profile().override("tier."+atom,3);
                    initialTeleports=PearlTeleports.count(unit.id);
                    initialPearls=actor.getStats().getValue(Stats.ITEM_USED.get(Items.ENDER_PEARL));
                    initialWind=actor.getStats().getValue(Stats.ITEM_USED.get(Items.WIND_CHARGE));
                    LeaderOrderGameTests.say(leader,"playerecho army order follow @all");
                    equipped=true;
                }
                var lift=BrainProbe.of(unit).legacy("shadow.mace.lift",FollowLift.class);
                if(lift.crossing() && accepted==null)
                    accepted=BrainProbe.of(unit).legacy("shadow.mace.lift.pearl.goal",PearlLanding.class);
                int pearls=actor.getStats().getValue(Stats.ITEM_USED.get(Items.ENDER_PEARL))-initialPearls;
                int winds=actor.getStats().getValue(Stats.ITEM_USED.get(Items.WIND_CHARGE))-initialWind;
                int teleports=PearlTeleports.count(unit.id)-initialTeleports;
                if(!sawProjectile && accepted!=null && !actor.getEnderPearls().isEmpty()) {
                    sawProjectile=true;
                    groundedThrow=actor.onGround() && actor.getX()<start.x+3;
                }
                if(teleports>0 && accepted!=null && Double.isNaN(impactError)) {
                    impactError=Math.hypot(actor.getX()-accepted.feet().x(),actor.getZ()-accepted.feet().z());
                    insideAtTeleport=accepted.coversFootprint(new Vec3(actor.getX(),accepted.feet().y(),actor.getZ()));
                }
                if(!arrived && teleports==1 && accepted!=null && insideAtTeleport
                        && accepted.coversFootprint(new Vec3(actor.getX(),actor.getY(),actor.getZ()))
                        && actor.onGround() && actor.getX()>=far.x-7.5 && Math.abs(actor.getY()-far.y)<.25 && !lift.active()) {
                    arrived=true;
                    landingX=actor.getX();
                    leader.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(55.5,10,40.5)));
                }
                boolean resumed=arrived && !lift.active() && actor.getX()>landingX+3
                        && actor.distanceTo(leader)<9 && actor.onGround();
                if(resumed || tick==580) {
                    String evidence="goal="+accepted+" projectile="+sawProjectile+" groundThrow="+groundedThrow
                            +" pearls="+pearls+" wind="+winds+" teleports="+teleports+" impactError="+impactError
                            +" insideAtTeleport="+insideAtTeleport+" arrived="+arrived+" resumed="+resumed+" alive="+actor.isAlive()+" misses="+lift.failures();
                    SoldierGameTests.log("AC-FOLLOW-DIRECT-PEARL %s",evidence);
                    ctx.assertTrue(sawProjectile && groundedThrow && pearls==1 && winds==0 && teleports==1
                            && arrived && resumed && actor.isAlive() && lift.failures()==0,evidence);
                    return true;
                }
                return false;
            }
        }
        LeaderPanelGameTests.run(ctx,"gt_directpearl",new Run());
    }

    /** W3-7/9：珍珠在途不占通道，掉血的兵在传送前就开吃 */
    @GameTest(environment="fakesoldiers-gametest:ac_follow_pearl_eat", structure="fakesoldiers-gametest:arena_open", maxTicks=700)
    public void eatsWhileItsPearlFlies(GameTestHelper ctx) {
        class Run implements LeaderPanelGameTests.Scenario {
            boolean spawned, equipped, hurt, ateInFlight;
            int initialTeleports, sentTick=-1, eatTick=-1;
            PearlLanding accepted;

            void bank(int from,int to) {
                for(int x=from;x<=to;x++) for(int z=33;z<=47;z++)
                    ctx.setBlock(new BlockPos(x,9,z),Blocks.OBSIDIAN);
            }

            @Override public boolean tick(ServerPlayer leader,int tick) {
                var server=ctx.getLevel().getServer();
                var start=ctx.absoluteVec(new net.minecraft.world.phys.Vec3(17.5,10,40.5));
                var far=ctx.absoluteVec(new net.minecraft.world.phys.Vec3(40.5,10,40.5));
                if(!spawned) {
                    if(tick<3) return false;
                    SoldierGameTests.arena(ctx,32);
                    bank(8,19);
                    bank(33,58);
                    leader.snapTo(far);
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),start,-90,
                            TroopFixture.COMMANDER,leader.getUUID(),false),"spawn direct-pearl follower");
                    spawned=true;
                    return false;
                }
                var unit=NullArmy.units().values().stream().filter(u -> leader.getUUID().equals(u.owner)).findFirst().orElse(null);
                var actor=unit==null ? null : server.getPlayerList().getPlayer(unit.id);
                if(actor==null) return false;
                if(!equipped) {
                    actor.getInventory().clearContent();
                    actor.setItemSlot(EquipmentSlot.CHEST,ItemStack.EMPTY);
                    actor.getInventory().setItem(2,new ItemStack(Items.ENDER_PEARL));
                    actor.getInventory().setItem(3,new ItemStack(Items.GOLDEN_APPLE,4));
                    for(String atom:new String[]{"pearlThrow","aim","quickSwap"})
                        unit.habits.profile().override("tier."+atom,3);
                    initialTeleports=PearlTeleports.count(unit.id);
                    LeaderOrderGameTests.say(leader,"playerecho army order follow @all");
                    equipped=true;
                }
                var lift=BrainProbe.of(unit).legacy("shadow.mace.lift",FollowLift.class);
                if(lift.crossing() && accepted==null)
                    accepted=BrainProbe.of(unit).legacy("shadow.mace.lift.pearl.goal",PearlLanding.class);
                int teleports=PearlTeleports.count(unit.id)-initialTeleports;
                if(!hurt && accepted!=null && !actor.getEnderPearls().isEmpty()) {
                    hurt=true;
                    sentTick=tick;
                    actor.setHealth(8);
                }
                if(hurt && teleports==0 && !ateInFlight && actor.isUsingItem() && actor.getUseItem().is(Items.GOLDEN_APPLE)) {
                    ateInFlight=true;
                    eatTick=tick;
                }
                if(teleports>0 || tick==580) {
                    String evidence="goal="+accepted+" sent="+sentTick+" eat="+eatTick+" ateInFlight="+ateInFlight+" teleports="+teleports
                            +" holdsBody="+lift.holdsBody()+" alive="+actor.isAlive();
                    SoldierGameTests.log("W3-PEARL-EAT %s",evidence);
                    ctx.assertTrue(hurt && ateInFlight && teleports==1 && actor.isAlive(),evidence);
                    return true;
                }
                return false;
            }
        }
        LeaderPanelGameTests.run(ctx,"gt_pearleat",new Run());
    }
}
