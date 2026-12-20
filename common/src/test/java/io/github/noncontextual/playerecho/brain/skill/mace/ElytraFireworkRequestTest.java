package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/** Actual ElytraFlight outputs and real arbitration; native feedback is supplied separately from grants. */
class ElytraFireworkRequestTest {
    private static final int REPORT_WINDOW = 4;
    static final class CountingRng implements Rng {
        final Rng inner=Rng.seeded(52);int calls;
        public double nextDouble(){calls++;return inner.nextDouble();}public float nextFloat(){calls++;return inner.nextFloat();}
        public int nextInt(int n){calls++;return inner.nextInt(n);}public long nextLong(){calls++;return inner.nextLong();}
        public boolean nextBoolean(){calls++;return inner.nextBoolean();}public double nextGaussian(){calls++;return inner.nextGaussian();}
    }
    static final class Rig {
        final MaceSkillsTest f=new MaceSkillsTest();final CountingRng rng=new CountingRng();
        final ElytraFlight flight=new ElytraFlight(f.tiers);
        final SkillRun run=new SkillRun(new FollowLift(f.tiers,null),Purpose.APPROACH,Band.MAIN,0,0,Situation.IDLE);
        final SkillContext c=new SkillContext(f.s,null,null,f.h,Purpose.APPROACH,rng);
        ElytraFlight.Out status;
        final List<String> events=new ArrayList<>();
        Rig(){
            flight.listener((what,snapshot)->events.add(what));
            f.h.override("tier.glide",1);f.h.override("tier.firework",1);
            f.s.self.onGround=false;f.s.self.gliding=true;at(1,0);f.s.self.pitch=-60;
            f.h.override("firework.afterLift",1);f.h.override("elytra.steepScale",1);f.h.override("dive.boost.use",1);
            f.s.mace.wearingElytra=true;f.s.mace.chestHotbar=4;f.s.mace.fireworks=f.s.mace.rocketStock=64;
            var t=f.s.target();t.pos=new Vec3(50,0,0);t.eye=new Vec3(50,1.62,0);t.dist=50;
            flight.beginAirborne(c);
        }
        void at(double y,double vy){f.s.self.pos=new Vec3(0,y,0);f.s.self.eye=new Vec3(0,y+1.62,0);f.s.self.vel=new Vec3(.5,vy,0);}
        boolean chest(){return f.out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK&&new HotbarSlot(4).equals(i.get(Channel.HOTBAR)));}
        boolean click(){return f.out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK);}
        long tick(){long at=f.s.tick;f.out.clear();status=flight.tick(run,c,f.out::add);f.s.tick++;f.s.report.reset();return at;}
        long first(){for(int i=0;i<60;i++){long at=tick();if(click())return at;}throw new AssertionError("no first rocket request: "+events);}
    }
    private static void assertNoRocket(Rig r) {
        assertFalse(r.flight.fireworkRequest().pending(), r.events.toString());
        assertFalse(r.f.out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK
                && new HotbarSlot(r.f.s.mace.firework).equals(i.get(Channel.HOTBAR))), r.events.toString());
    }

    @Test void maceFireworksOffLeavesWindTakeoffButNotRocketTakeoff() {
        var f = new MaceSkillsTest();
        f.s.mace.wind = -1;
        assertTrue(ElytraFlight.takeoffStocked(f.s, f.ctx.habit));
        f.h.override("firework.mace", 0);
        assertFalse(ElytraFlight.takeoffStocked(f.s, f.ctx.habit));
        f.s.mace.wind = 6;
        assertTrue(ElytraFlight.takeoffStocked(f.s, f.ctx.habit));
        assertEquals(-1, ElytraFlight.flight(f.s, f.h));
    }

    @Test void maceFireworksOffNeverClimbsOnRockets() {
        var r = new Rig();
        r.f.h.override("firework.mace", 0);
        r.flight.beginAirborne(r.c);
        for (int i = 0; i < 40; i++) {
            r.tick();
            assertNoRocket(r);
            assertTrue(r.f.out.stream().anyMatch(x -> x.has(Channel.LOOK)));
        }
    }

    /** 烟花只用来赶路和起高的人：不换胸甲停住，不带着推进俯冲或换甲，够高了不再补 */
    @Test void travelOnlyFireworksNeverStallDiveOrTopUp() {
        var r = new Rig();
        r.at(8, 1.4);
        r.tick();
        assertTrue(r.chest(), "the usual flight stops on the chestplate: " + r.events);

        r = new Rig();
        r.f.h.override("elytra.steepScale", 0); r.f.h.override("firework.afterLift", 0); r.f.h.override("dive.boost.use", 0);
        r.flight.beginAirborne(r.c);
        r.at(8, 1.4);
        r.f.s.self.fireworkBoostLeft = 1;
        for (int i = 0; i < 6; i++) { r.tick(); assertEquals("coast", r.flight.phase()); assertFalse(r.chest()); }
        r.at(14, -.2);
        r.tick();
        assertEquals("coast", r.flight.phase(), "waits out the boost before diving");
        r.f.s.self.fireworkBoostLeft = 0;
        for (int i = 0; i < 40; i++) { r.at(14, -.2); r.tick(); assertNoRocket(r); }
        assertEquals("dive", r.flight.phase());
    }

    @Test void deniedUseWithSuccessfulLookAndMoveRetriesWithoutDependingOnWholeRunDenials(){
        var r=new Rig();long first=r.first();var intents=new ArrayList<>(r.f.out);
        IntentOwner blocker=new IntentOwner(){public Band band(){return Band.REFLEX;}public int regOrder(){return 0;}public void denied(Intent i){}};
        intents.add(Intent.of(blocker).put(Channel.HOTBAR,new HotbarSlot(2)).put(Channel.MOUSE_R,Button.RELEASE));
        var arb=new Arbiter();arb.resolve(first,intents,List.of(r.run,blocker));
        assertTrue(arb.granted().stream().anyMatch(i->i.owner()==r.run&&i.has(Channel.LOOK)));
        assertTrue(arb.granted().stream().anyMatch(i->i.owner()==r.run&&i.has(Channel.MOVE_PLANAR)));
        assertFalse(arb.granted().stream().anyMatch(i->i.owner()==r.run&&i.get(Channel.MOUSE_R)==Button.CLICK));
        r.run.deniedTicks=0; // A successful sibling intent may reset the run-level counter in normal scheduling.
        for(int i=1;i<REPORT_WINDOW;i++){r.tick();assertFalse(r.click());}
        assertEquals(first+REPORT_WINDOW,r.tick());assertTrue(r.click());assertFalse(r.flight.firedFirework());
    }
    @Test void aGrantedClickClearedBeforeNativeExecutionStillRetriesInsteadOfLockingForever(){
        var r=new Rig();long first=r.first();var arb=new Arbiter();arb.resolve(first,r.f.out,List.of(r.run));
        assertTrue(arb.granted().stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK));
        // Input-stage takeover clears that granted action: neither inventory nor propulsion reports an execution.
        for(int i=1;i<REPORT_WINDOW;i++){r.tick();assertFalse(r.click());}
        r.tick();assertTrue(r.click());assertFalse(r.flight.firedFirework());
    }
    @Test void consumptionThenDelayedBoostNeverDuplicatesAndNormalBoostEndDrawsItsGapOnlyOnce(){
        var r=new Rig();r.first();int before=r.rng.calls;
        r.f.s.report.consumed=ItemIds.ROCKET;r.f.s.mace.rocketStock=63;r.tick();assertTrue(r.flight.firedFirework());assertFalse(r.click());
        for(int i=0;i<10;i++){r.tick();assertFalse(r.click());assertEquals(before,r.rng.calls,"waiting for an executed rocket must not redraw gaps");}
        r.f.s.self.fireworkBoostLeft=1;for(int i=0;i<4;i++){r.tick();assertFalse(r.click());assertEquals(before,r.rng.calls);}
        r.f.s.self.fireworkBoostLeft=0;r.tick();int afterGap=r.rng.calls;assertTrue(afterGap>before,"boost ending samples the existing firework.gap");
        boolean next=r.click();for(int i=0;i<40&&!next;i++){r.tick();next=r.click();assertEquals(afterGap,r.rng.calls,"one sampled gap is held across decision frames");}
        assertTrue(next,"normal successful sequence must eventually request the next rocket");
    }
    @Test void phaseExitAndNewBeginCannotKeepTheOldRequestOrLongMaxGate(){
        var r=new Rig();r.first();var target=r.f.s.target();r.f.s.targets.clear();
        r.tick();assertEquals(ElytraFlight.Out.RUNNING,r.status,"raising the head may lose him for a moment");
        for(int i=0;i<30&&r.status==ElytraFlight.Out.RUNNING;i++)r.tick();assertEquals(ElytraFlight.Out.RECOVER,r.status);assertFalse(r.click());
        r.f.s.targets.add(target);r.flight.beginAirborne(r.c);r.first();assertTrue(r.click());
        r.flight.cancelFirework();r.flight.beginAirborne(r.c);r.first();assertTrue(r.click());
    }
}
