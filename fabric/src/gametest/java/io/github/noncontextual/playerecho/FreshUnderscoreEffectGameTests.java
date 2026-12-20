package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.deploy.GlideCall;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.mech.MaceProbe;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.phys.Vec3;
import java.util.Set;
import java.util.UUID;

/** Real Carpet login/save/logout and actual effects; no fabricated snapshots, playerdata or actor relocation. */
public class FreshUnderscoreEffectGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_underscore_fresh_effect",structure="fakesoldiers-gametest:arena_open",maxTicks=700)
    public void freshLifeLoadsSameUuidButDropsOldInvisibilityAndKeepsSpeed(GameTestHelper ctx) { run(ctx,true); }

    @GameTest(environment="fakesoldiers-gametest:ac_underscore_recall_effect",structure="fakesoldiers-gametest:arena_open",maxTicks=700)
    public void existingGlideRecallAndRejectedDuplicateSpawnPreserveDeliberateEffects(GameTestHelper ctx) { run(ctx,false); }

    private static void run(GameTestHelper ctx,boolean fresh) {
        Long oldSeed=BotUnit.testSeed;long seed=fresh?11030471L:11030472L;
        int[] phase={0},at={0},callDuration={0};String[] firstLife={null},activeLife={null};UUID[] id={null};
        Vec3[] previous={null};
        Runnable restore=()->BotUnit.testSeed=oldSeed;
        LeaderPanelGameTests.run(ctx,fresh?"gt_fresh_effect":"gt_recall_effect",(leader,tick)->{
            try {
                var world=ctx.getLevel();var server=world.getServer();
                var destination=ctx.absoluteVec(new Vec3(73.5,1,40.5));
                var source=ctx.absoluteVec(new Vec3(5.5,1,40.5));
                ctx.assertTrue(tick<650,"native effect lifecycle fixture exceeded its bounded action window");
                if(phase[0]==0) {
                    if(tick<3)return false;
                    SoldierGameTests.arena(ctx,42);
                    leader.teleportTo(world,destination.x,destination.y,destination.z,Set.of(),90,0,false);
                    BotUnit.testSeed=seed;
                    ctx.assertTrue(GtFixtures.spawn(world,source,-90,
                            GtFixtures.UNDERSCORE,leader.getUUID(),true,-1),"spawn the real canonical role through Carpet");
                    phase[0]=1;return false;
                }
                if(phase[0]==2) {
                    if(server.getPlayerList().getPlayerByName(GtFixtures.UNDERSCORE.nick())!=null)return false;
                    ctx.assertTrue(!NullArmy.units().containsKey(GtFixtures.UNDERSCORE.nick()),"withdrawal must remove original role before fresh spawn");
                    ctx.assertTrue(GtFixtures.spawn(world,source,-90,
                            GtFixtures.UNDERSCORE,leader.getUUID(),true,-1),"request a genuinely new life after native logout");
                    phase[0]=3;return false;
                }
                var unit=NullArmy.units().get(GtFixtures.UNDERSCORE.nick());
                var actor=server.getPlayerList().getPlayerByName(GtFixtures.UNDERSCORE.nick());
                if(phase[0]>=4)ctx.assertTrue(unit!=null&&actor!=null,"existing-life effect owner disappeared");
                if(unit==null||actor==null||actor.tickCount<3)return false;
                ctx.assertTrue(unit.spec.placement().matches(GtFixtures.UNDERSCORE.row(), GtFixtures.UNDERSCORE.bot(), leader.getUUID(), false)
                        &&TroopFixture.of(unit)==null,"both lives use the underscore Bot and its account treatment");
                if(phase[0]==1) {
                    ctx.assertTrue(unit.habits.profile().num("invisibility.renew",-1)==0,"underscore never borrows Wraith entry/renew");
                    for(String atom:new String[]{"glide","firework","quickSwap","armorSwap"})unit.habits.profile().override("tier."+atom,3);
                    unit.habits.profile().override("travel.windLaunch",0);
                    id[0]=unit.id;firstLife[0]=activeLife[0]=unit.incarnation;
                    actor.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY,5000));
                    actor.addEffect(new MobEffectInstance(MobEffects.SPEED,5000));
                    var invis=actor.getEffect(MobEffects.INVISIBILITY);var speed=actor.getEffect(MobEffects.SPEED);
                    int duration=invis.getDuration();
                    ctx.assertTrue(!GtFixtures.spawn(world,source,-90,
                            GtFixtures.UNDERSCORE,leader.getUUID(),false,-1),"an existing actor must reject duplicate generation");
                    ctx.assertTrue(NullArmy.units().get(GtFixtures.UNDERSCORE.nick())==unit&&firstLife[0].equals(unit.incarnation)
                            &&StagedBots.pendingLife(GtFixtures.UNDERSCORE.nick())==null,"rejected spawn cannot create a new life/pending request");
                    ctx.assertTrue(actor.getEffect(MobEffects.INVISIBILITY)==invis&&invis.getDuration()==duration
                            &&actor.getEffect(MobEffects.SPEED)==speed,"failed spawn cannot alter the old actor's deliberate effects");
                    if(fresh) {
                        ctx.assertTrue(!EquipmentEscrow.held(actor)&&EquipmentEscrow.recovery(actor).isEmpty(),"no escrow recovery may confound the fresh-generation reset");
                        server.getPlayerList().saveAll();
                        var saved=server.getPlayerList().loadPlayerData(actor.nameAndId()).orElseThrow();
                        var effects=saved.get("active_effects");
                        ctx.assertTrue(effects!=null&&effects.toString().contains("minecraft:invisibility")&&effects.toString().contains("minecraft:speed"),"real UUID playerdata must actually contain both effects before logout");
                        int squad=LeaderArmy.nul().squadOf(GtFixtures.UNDERSCORE.nick());
                        Dismissal.withdraw(server, LeaderArmy.nul(), Set.of(squad));phase[0]=2;at[0]=tick;return false;
                    }
                    phase[0]=4;at[0]=tick;return false;
                }
                if(phase[0]==3) {
                    ctx.assertTrue(id[0].equals(unit.id)&&!firstLife[0].equals(unit.incarnation),"real playerdata reload must reuse UUID while issuing a different life");
                    ctx.assertTrue(!actor.hasEffect(MobEffects.INVISIBILITY),"new canonical role life must discard the loaded previous-life invisibility");
                    ctx.assertTrue(actor.hasEffect(MobEffects.SPEED),"new-life cleanup must preserve the unrelated saved native effect");
                    ctx.assertTrue(!EquipmentEscrow.held(actor)&&EquipmentEscrow.recovery(actor).isEmpty(),"the new-life result cannot be credited to escrow recovery");
                    SoldierGameTests.log("AC-FRESH-EFFECT PASS uuid=%s oldLife=%s newLife=%s invis=false speed=%d",id[0],firstLife[0],unit.incarnation,actor.getEffect(MobEffects.SPEED).getDuration());
                    restore.run();return true;
                }
                ctx.assertTrue(id[0].equals(unit.id)&&activeLife[0].equals(unit.incarnation)&&actor.isAlive(),"recall retains the same living body/life");
                if(phase[0]==4) {
                    var items=new MaceView();new MaceProbe().fill(items,actor,actor.getMainHandItem(),false);
                    ctx.assertTrue(tick-at[0]<250,"existing actor must establish its real default flight equipment");
                    if(!actor.onGround()||(!items.wearingElytra&&items.elytraHotbar<0)||!items.elytraUsable||items.fireworks<1)return false;
                    var invis=actor.getEffect(MobEffects.INVISIBILITY);ctx.assertTrue(invis!=null,"deliberate effect must survive equipment preparation");
                    callDuration[0]=invis.getDuration();previous[0]=actor.position();
                    String result=GlideCall.start(leader, ContentRegistry.NULL);
                    ctx.assertTrue(result.startsWith("已召来")&&GlideCall.caller(unit,actor)==leader,"start actual existing-body recall: "+result);
                    ctx.assertTrue(actor.getEffect(MobEffects.INVISIBILITY)==invis&&invis.getDuration()==callDuration[0],"actual recall acceptance must not strip or renew a legal effect");
                    phase[0]=5;at[0]=tick;return false;
                }
                ctx.assertTrue(actor.position().distanceTo(previous[0])<6,"existing recall must use native continuous actor movement");previous[0]=actor.position();
                var effect=actor.getEffect(MobEffects.INVISIBILITY);
                ctx.assertTrue(effect!=null&&effect.getDuration()>0&&effect.getDuration()<=callDuration[0]&&actor.hasEffect(MobEffects.SPEED),"accepted recall must preserve deliberate effects with natural duration decay");
                if(tick-at[0]>=30) {
                    SoldierGameTests.log("AC-RECALL-EFFECT PASS uuid=%s life=%s durationBefore=%d durationAfter=%d glide=%s",id[0],activeLife[0],callDuration[0],effect.getDuration(),actor.isFallFlying());
                    restore.run();return true;
                }
                return false;
            } catch(RuntimeException|Error failure) {restore.run();throw failure;}
        });
    }
}
