package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.skill.melee.Footwork;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.Locale;

/** Same-seed duel arms. The dummy moves using normal player inputs; recoil and return to reach are observed. */
public class MeleeWaitGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_melee_wait_off",structure="fakesoldiers-gametest:arena_open",maxTicks=1700)
    public void ac_melee_wait_off(GameTestHelper ctx) { if (!GtBots.requireCarpet(ctx)) return; new Duel(ctx,false,Loadout.PLAIN_AXE).run(); }

    @GameTest(environment="fakesoldiers-gametest:ac_melee_wait_on",structure="fakesoldiers-gametest:arena_open",maxTicks=1700)
    public void ac_melee_wait_on(GameTestHelper ctx) { if (!GtBots.requireCarpet(ctx)) return; new Duel(ctx,true,Loadout.PLAIN_AXE).run(); }

    @GameTest(environment="fakesoldiers-gametest:ac_melee_wait_sprint_sword",structure="fakesoldiers-gametest:arena_open",maxTicks=1700)
    public void ac_melee_wait_sprint_sword(GameTestHelper ctx) { if (!GtBots.requireCarpet(ctx)) return; new Duel(ctx,true,Loadout.SPRINT_SWORD).run(); }

    @GameTest(environment="fakesoldiers-gametest:ac_melee_wait_sword_on",structure="fakesoldiers-gametest:arena_open",maxTicks=1700)
    public void ac_melee_wait_sword_on(GameTestHelper ctx) { if (!GtBots.requireCarpet(ctx)) return; new Duel(ctx,true,Loadout.PLAIN_SWORD).run(); }

    @GameTest(environment="fakesoldiers-gametest:ac_melee_wait_sword_off",structure="fakesoldiers-gametest:arena_open",maxTicks=1700)
    public void ac_melee_wait_sword_off(GameTestHelper ctx) { if (!GtBots.requireCarpet(ctx)) return; new Duel(ctx,false,Loadout.PLAIN_SWORD).run(); }

    private enum Loadout { PLAIN_AXE, SPRINT_SWORD, PLAIN_SWORD }
    private static final String DUMMY="GtWaitDummy";

    private static final class Duel {
        final GameTestHelper ctx;
        final boolean enabled;
        final Loadout loadout;
        int recoilAt=-100, retreatBands, hitsAfterBand;
        boolean measuredBand, waitAfterBand;
        String previousMove;
        ServerPlayer actor;
        boolean issued, configured, sawOutside, sawWait, sawReleasedKeys, sawApproach, sawReturn;
        int start, lastHit=-1000, lastHurt, hits, coolingOutside, approaches, returns, selected, neutral, nativeNeutral, resumed;
        long previousDecision=Long.MIN_VALUE;
        double cooldownTarget;

        Duel(GameTestHelper ctx,boolean enabled,Loadout loadout) { this.ctx=ctx; this.enabled=enabled; this.loadout=loadout; }
        net.minecraft.world.item.Item weapon() { return loadout==Loadout.PLAIN_AXE ? Items.DIAMOND_AXE : Items.DIAMOND_SWORD; }

        void run() {
            SoldierGameTests.reset(ctx,9701);
            SoldierGameTests.arena(ctx,3);
            var board=ctx.getLevel().getServer().getScoreboard();
            if(board.getPlayerTeam("gt_law")==null) board.addPlayerTeam("gt_law");
            GtFixtures.enemyTeam("gt_law", true);
            SoldierGameTests.spawn(ctx,new Vec3(30.5,1,40.5),-90,TroopFixture.SOLDIER,null);
            ctx.failIfEver(()->{
                if(actor==null && (actor=SoldierGameTests.unit(ctx))==null) return;
                if(!issued) {
                    issued=true;
                    CritFixGameTests.spawn(ctx,DUMMY,new Vec3(36.5,1,40.5),90);
                    return;
                }
                var t=ctx.getLevel().getServer().getPlayerList().getPlayerByName(DUMMY);
                if(t==null || t.tickCount<3) return;
                if(!configured) {
                    board.addPlayerToTeam(t.getScoreboardName(),board.getPlayerTeam("gt_law"));
                    t.getInventory().clearContent();
                    t.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                    t.setHealth(1024);
                    actor.getInventory().clearContent();
                    actor.getInventory().setItem(actor.getInventory().getSelectedSlot(),new ItemStack(weapon()));
                    MeleeTier3GameTests.tier3(actor,"base","aim","swing","reaction","strafe","sprintReset","keepRange");
                    MeleeTier3GameTests.only(actor,loadout==Loadout.SPRINT_SWORD ? Footwork.KNOCK : "plainHit");
                    var h=NullArmy.unitOf(actor).habits.profile();
                    ctx.assertTrue(h.habit("waitOut")!=null,"missing wait preference");
                    h.set("waitOut.use",enabled?1.0:0.0);
                    h.set("style.crit",0.0);
                    if(loadout==Loadout.PLAIN_SWORD) {
                        // A grounded walker who strikes near the far end of the recorded native sword preferences.
                        h.override("gait.style","walk");
                        h.override("spacing.hitDistance",2.53);
                    }
                    cooldownTarget=h.num("cooldownTarget",.9);
                    configured=true;
                    start=(int)ctx.getTick();
                }
                int age=(int)ctx.getTick()-start;
                if(age%2==0) CritFixGameTests.command(ctx,String.format(Locale.ROOT,"player %s look at %.3f %.3f %.3f",DUMMY,actor.getX(),actor.getEyeY(),actor.getZ()));
                if(loadout!=Loadout.SPRINT_SWORD) moveOpponentAfterHit(t,age);
                else if(age%30==0) CritFixGameTests.command(ctx,"player "+DUMMY+(age%60==0?" move backward":" move forward"));
                if(age%40==0) t.setHealth(1024);
                sample(t,age);
                if(age<1440) return;
                SoldierGameTests.log("MELEE-WAIT enabled=%s seed=%d loadout=%s hits=%d coolingOutside=%d visibleApproaches=%d returns=%d selected=%d neutralWinner=%d nativeNeutral=%d resumedHit=%d",
                        enabled,SoldierGameTests.salted(9701),loadout,hits,coolingOutside,approaches,returns,selected,neutral,nativeNeutral,resumed);
                CritFixGameTests.kill(ctx,DUMMY);
                ctx.assertTrue(hits>1 && coolingOutside>0 && approaches>0 && returns>0,"duel must physically hit, leave reach during cooldown and regain reach");
                if(loadout!=Loadout.SPRINT_SWORD) {
                    SoldierGameTests.log("MELEE-WAIT-RETURN loadout=%s enabled=%s hurtThen3x=%d waitedAndHitAfterReturn=%d",
                            loadout,enabled,retreatBands,hitsAfterBand);
                    ctx.assertTrue(retreatBands>0,"opponent must physically leave reach into the three-block band after damage");
                    if(enabled) ctx.assertTrue(hitsAfterBand>0,"require recoil, a native-key wait, visible approach and another hit");
                }
                if(enabled && loadout!=Loadout.SPRINT_SWORD) ctx.assertTrue(selected>0 && neutral>0 && nativeNeutral>0 && resumed>0,
                        "selected short wait must win neutral MOVE, reach the native input, then yield to a real hit after the visible opponent returns");
                else if(!enabled) ctx.assertTrue(selected==0,"disabled preference must never select short wait");
                SoldierGameTests.finish(ctx);
            });
        }

        /** Only the opponent receives movement commands. Fresh damage starts its retreat. */
        void moveOpponentAfterHit(ServerPlayer target,int age) {
            boolean hit=target.hurtTime>lastHurt && target.getLastHurtByMob()==actor;
            double distance=Math.sqrt(target.getBoundingBox().distanceToSqr(actor.getEyePosition()));
            if(hit) {
                recoilAt=age;
                measuredBand=false;
            }
            int afterHit=age-recoilAt;
            if(afterHit>0 && afterHit<=12 && distance>3 && distance<4 && !measuredBand) {
                retreatBands++;
                measuredBand=true;
            }
            // Turn back as soon as the opponent clears reach. A fixed idle period can
            // let the attacker catch it before the delayed view shows any return.
            String move=afterHit<6 && !measuredBand ? "move backward" : distance>2.8 ? "move forward" : "stop";
            if(!move.equals(previousMove)) {
                CritFixGameTests.command(ctx,"player "+DUMMY+" "+move);
                previousMove=move;
            }
        }

        void sample(ServerPlayer t,int age) {
            var u=NullArmy.unitOf(actor);
            if(u.shadow==null || u.shadow.snap==null) return;
            var snap=u.shadow.snap;
            long tick=snap.tick;
            if(previousDecision==tick) return;
            previousDecision=tick;
            var e=snap.target();
            boolean actualHit=t.hurtTime>lastHurt && t.getLastHurtByMob()==actor;
            lastHurt=t.hurtTime;
            if(enabled && loadout==Loadout.PLAIN_SWORD && age<1440) {
                boolean granted=u.shadow.footwork!=null && u.shadow.footwork.waitTick()==tick;
                var v=e==null?null:snap.self.pos.sub(e.pos);
                double radial=e==null?0:(e.estVel.x()*v.x()+e.estVel.z()*v.z())/Math.max(.01,v.horizontalLength());
                SoldierGameTests.log("TRACE54 %d %d %.3f %.3f %.3f %s %s %s %s %s %s %s %s",age,age-recoilAt,
                        Math.sqrt(t.getBoundingBox().distanceToSqr(actor.getEyePosition())),e==null?-1:e.reachDist,radial,granted,actualHit,
                        sawOutside,sawWait,sawReleasedKeys,sawApproach,sawReturn,previousMove);
            }
            if(e==null || e.id!=t.getId() || !e.visible || !actor.getMainHandItem().is(weapon())) { sawOutside=sawWait=sawReleasedKeys=sawApproach=sawReturn=false; return; }
            if(actualHit) {
                hits++;
                if(sawWait && sawReleasedKeys && sawApproach && (sawReturn || e.inReach) && age-lastHit<=45) {
                    resumed++;
                    if(waitAfterBand) hitsAfterBand++;
                }
                waitAfterBand=false;
                lastHit=age;
                sawOutside=sawWait=sawReleasedKeys=sawApproach=sawReturn=false;
            }
            if(age-lastHit>45) { sawOutside=sawWait=sawReleasedKeys=sawApproach=sawReturn=false; }
            float cooldown=actor.getAttackStrengthScale(.5f);
            if(age-lastHit<=20 && !e.inReach && cooldown<cooldownTarget) { coolingOutside++; sawOutside=true; }
            if(u.shadow.footwork!=null && u.shadow.footwork.waitTick()==tick) {
                selected++;
                var in=BotInput.of(actor);
                ctx.assertTrue(!e.inReach && snap.self.attackProgress<cooldownTarget,"short wait persisted into a reachable or ready attack");
                if(("knockStyle".equals(in.moveBy) || "critStyle".equals(in.moveBy)) && in.forward==0 && in.strafe==0) {
                    neutral++;
                    if(sawOutside && !sawWait) {
                        sawWait=true;
                        waitAfterBand=measuredBand && age-recoilAt<=12;
                        sawApproach=false;
                    }
                    // TestContext observes the decision from END after the immediately following player HEAD.
                    var keys=actor.getLastClientInput();
                    if(BrainProbe.legacyOf(in,"headTick",Integer.class)==tick+1
                            && !keys.forward() && !keys.backward() && !keys.left() && !keys.right()) {
                        nativeNeutral++;
                        if(sawWait) sawReleasedKeys=true;
                    }
                }
            }
            if(sawOutside) {
                var toward=snap.self.pos.sub(e.pos);
                double radial=e.estVel.x()*toward.x()+e.estVel.z()*toward.z();
                if(radial>.03*Math.max(.01,toward.horizontalLength())) {
                    sawApproach=true;
                    approaches++;
                }
            }
            if(sawOutside && !sawReturn && e.inReach) { returns++; sawReturn=true; }
        }
    }
}
