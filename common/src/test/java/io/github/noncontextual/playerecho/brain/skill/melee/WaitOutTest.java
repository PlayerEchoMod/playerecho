package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.CommandMode;
import io.github.noncontextual.playerecho.brain.core.CommandParams;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.skill.Triggers;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WaitOutTest {
    private final Fix f = new Fix();
    private final Footwork foot = new Footwork(Rng.seeded(1),Rng.seeded(2));

    private void setup() {
        f.snap.tick = 100;
        f.snap.need = Need.FIGHT;
        f.target().id = 7;
        f.target().inReach = false;
        f.target().reachDist = 3.4;
        f.target().dist = 3.7;
        f.target().pos = new Vec3(0,0,3.7);
        f.target().eye = new Vec3(0,1.62,3.7);
        f.target().mainHandClass = "sword";
        f.target().swingInterval = 12.5f;
        f.target().swingSpread = 1;
        f.target().swingAgo = 12;
        f.snap.self.mainHandClass = "sword";
        f.habits.nums.put("tier.base",3.0);
        f.habits.nums.put("waitOut.use",1.0);
        foot.observeMelee(f.ctx(null),Footwork.CRIT);
        step(1,true);
    }

    private void step(int since, boolean swung) {
        f.next();
        f.snap.report.swung = swung;
        f.snap.self.sinceSwing = since;
        f.snap.self.attackProgress = (since+.5f)/12.5f;
        foot.observeMelee(f.ctx(null),Footwork.CRIT);
    }

    private boolean choose() { return foot.waitForOpening(f.snap,f.habits,false); }

    @Test void aDeclinedWindowIsNotRetriedAndANewSwingGetsAChoice() {
        setup();
        f.habits.nums.put("waitOut.use",0.0);
        assertFalse(choose());
        f.habits.nums.put("waitOut.use",1.0);
        step(2,false);
        assertFalse(choose());
        step(1,true);
        assertTrue(choose());
        assertEquals(f.snap.tick,foot.waitTick());
        foot.releaseWait();
        assertFalse(choose());
    }

    @Test void visibleClosingOrIncomingDamageEndsTheWindowImmediately() {
        setup();
        assertTrue(choose());
        step(2,false);
        f.target().estVel = new Vec3(0,0,-.3);
        assertFalse(choose());
        assertNotEquals(f.snap.tick,foot.waitTick());
        f.target().estVel = Vec3.ZERO;
        step(3,false);
        assertFalse(choose());
        step(1,true);
        assertTrue(choose());
        f.snap.self.hurtTime = 10;
        assertFalse(choose());
    }

    @Test void rangedUseCommittedAttacksUntrainedHandsAndOrdersKeepTheirLegs() {
        setup();
        for (String hand : new String[]{"bow","crossbow"}) {
            f.snap.self.mainHandClass = hand;
            assertFalse(choose());
        }
        f.snap.self.mainHandClass = "sword";
        f.snap.self.usingItem = true;
        assertFalse(choose());
        f.snap.self.usingItem = false;
        assertFalse(foot.waitForOpening(f.snap,f.habits,true));
        f.habits.nums.put("tier.base",0.0);
        assertFalse(choose());
        f.habits.nums.put("tier.base",3.0);
        assertTrue(choose());
        f.snap.command = new CommandParams(CommandMode.HOLD,null,2,"free",false,false);
        step(2,false);
        assertFalse(choose());
    }

    @Test void plainStrikeYieldsOnlyWhileHoldingItsAlreadySelectedWeapon() {
        setup();
        var c=f.ctx(Fix.AIM);
        var run=new PlainHit(Fix.AIM).start(c);
        run.plannedAttack=f.snap.tick+4;
        assertTrue(PlainHit.holdingOnly(run,f.snap,f.habits));
        f.snap.inv.selected=5;
        f.snap.self.mainHandClass=null;
        assertFalse(PlainHit.holdingOnly(run,f.snap,f.habits));
        f.snap.inv.slots.remove("#sword");
        f.snap.inv.selected=1;
        f.snap.self.mainHandClass="axe";
        assertTrue(PlainHit.holdingOnly(run,f.snap,f.habits));
        run.plannedAttack=f.snap.tick;
        assertFalse(PlainHit.holdingOnly(run,f.snap,f.habits));
    }

    @Test void carriedPearlsAndWindDoNotBlockWaitingButTheirMovementHasTheFrame() {
        setup();
        f.snap.mace.pearl = 1;
        f.snap.mace.wind = 2;
        f.snap.mace.airSkillActive = true;
        assertFalse(choose());
        f.snap.mace.airSkillActive = false;
        f.snap.web.trapped = true;
        assertFalse(choose());
        f.snap.web.trapped = false;
        assertTrue(choose());
        var owner = new Strafe().start(f.ctx(Fix.NONE));
        foot.waitOwner(owner);
        foot.flushWait(f.snap.tick,true,f);
        assertNull(f.with(Channel.MOVE_PLANAR));
        assertNotEquals(f.snap.tick,foot.waitTick());
        assertFalse(choose());
        step(1,true);
        assertTrue(choose());
        foot.waitOwner(owner);
        foot.flushWait(f.snap.tick,false,f);
        assertSame(owner,f.with(Channel.MOVE_PLANAR).owner());
        assertSame(io.github.noncontextual.playerecho.brain.core.Move.NONE,f.get(Channel.MOVE_PLANAR));
    }

    @Test void ordinarySpacingAndStrafeYieldUntilStandingStillWouldCostAHit() throws Exception {
        setup();
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        var range = new KeepRange(t -> reg.skill("keepRange").tier(String.valueOf(t)),new Triggers()).footwork(foot);
        var strafe = new Strafe().footwork(foot);
        f.habits.nums.put("tier.keepRange",3.0);
        f.habits.nums.put("keepRange.use",1.0);
        var c = f.ctx(Fix.NONE);
        var rangeRun = range.start(c);
        var strafeRun = strafe.start(c);
        assertTrue(choose());
        range.tick(rangeRun,c,f);
        strafe.tick(strafeRun,c,f);
        assertNull(f.with(Channel.MOVE_PLANAR));
        step(2,false);
        f.snap.self.hitsInRow = 4;
        assertTrue(choose(),"having been hit is not a reason; the next blow is");
        step(1,true);
        range.tick(rangeRun,c,f);
        step(2,false);
        f.target().estVel = new Vec3(0,0,-.3);
        assertFalse(choose());
        range.tick(rangeRun,c,f);
        assertNotNull(f.get(Channel.MOVE_PLANAR), "the legs move again");
    }
}
