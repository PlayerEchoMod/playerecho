package io.github.noncontextual.playerecho.brain.skill.idle;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class IdleShieldTest {
    private static final class Unit {
        final Snapshot s = new Snapshot();
        final IdleShield shield = new IdleShield(Idle.Params.load().shield());
        final List<Intent> out = new ArrayList<>();
        final SkillContext c;
        final SkillRun run;
        Unit(double rate) {
            s.idle.on = true; s.idle.spot = Vec3.ZERO;
            s.self.onGround = true; s.self.hp = 20; s.self.food = 20;
            s.inv.offhand = "minecraft:shield"; s.inv.idleShieldSafe = true;
            c = new SkillContext(s,null,null,IdleChainTest.habit(Map.of("idle.shieldLove",rate,"idle.shieldSeed",104)),null,Rng.seeded(73));
            run = new Idle().start(c);
        }
        void tick(long tick, Intent conflict) {
            s.tick=tick;out.clear();IntentSink sink=shield.begin(out::add);
            if(conflict!=null)sink.submit(conflict);
            shield.finish(run,c);
        }
        boolean hold() {return out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.HOLD && i.passiveShield);}
        void nativeUse() {
            if(hold()){s.self.usingItem=true;s.self.activeItem="minecraft:shield";}
            else{s.self.usingItem=false;s.self.activeItem=null;}
        }
    }

    @Test void pulsesHaveRealReleaseGapsAndDoNotDrawFromTheOriginalStream() {
        var u=new Unit(90);int starts=0,stops=0,held=0;boolean before=false;
        for(int tick=0;tick<600;tick++) {
            u.tick(tick,null);boolean now=u.hold();
            if(now&&!before)starts++;if(!now&&before)stops++;
            held+=now?1:0;before=now;u.nativeUse();
        }
        assertTrue(starts>=4 && stops>=3,"must actually alternate hold/release");
        assertTrue(held<500,"must not hold permanently");
        assertEquals(Rng.seeded(73).nextLong(),u.c.rng.nextLong(),"original random stream stays untouched");
    }

    @Test void mechanismAndSafetyGatesPreventEveryNewHold() {
        List<java.util.function.Consumer<Snapshot>> gates=List.of(
                s->s.idle.on=false,s->s.idle.lookOnly=true,s->s.idle.enemyNear=true,
                s->s.inv.idleShieldSafe=false,s->s.inv.slotLock=1,s->s.self.onGround=false,
                s->s.self.inWater=true,s->s.self.gliding=true,s->s.self.vehicle=true,
                s->s.self.hurtTime=1,s->s.self.hp=10,s->s.self.food=19,
                s->s.self.vel=new Vec3(.1,0,0),s->{s.self.usingItem=true;s.self.activeItem="minecraft:apple";});
        for(var gate:gates){var u=new Unit(120);gate.accept(u.s);
            for(int tick=0;tick<600;tick++){u.tick(tick,null);assertFalse(u.hold());}}
        var never=new Unit(0);for(int tick=0;tick<600;tick++){never.tick(tick,null);assertFalse(never.hold());}
    }

    @Test void otherIdleActionsStopOurShieldBeforeChangingUseAndCombatReceivesNoRelease() {
        for(Channel channel:List.of(Channel.MOVE_PLANAR,Channel.HOTBAR,Channel.MOUSE_L,Channel.MOUSE_R)) {
            var u=new Unit(120);int tick=0;
            while(tick<600){u.tick(tick++,null);u.nativeUse();if(u.hold())break;}
            assertTrue(u.hold());
            Object value=switch(channel){case MOVE_PLANAR->new Steer(1,0);case HOTBAR->new HotbarSlot(2);case MOUSE_L->Button.CLICK;default->Button.HOLD;};
            var other=Intent.of(u.run).put(channel,value);u.tick(tick,other);
            assertFalse(u.hold());assertTrue(u.out.contains(other),"original engine output is preserved");
            assertTrue(u.out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.RELEASE && i.subPriority()>other.subPriority()));
        }
        var u=new Unit(120);int tick=0;while(tick<600){u.tick(tick++,null);u.nativeUse();if(u.hold())break;}
        u.s.idle.on=false;u.tick(tick,null);
        assertTrue(u.out.isEmpty(),"combat ShieldUse must be free to hold instead of receiving our COMMAND release");
    }

    @Test void bothIdleEnginesReachTheSharedShieldSubstate() {
        for(String engine:List.of("chain","compose")) {
            var h=IdleChainTest.habit(Map.of("idle.engine",engine,"idle.compose.engagement","afk",
                    "idle.social.punchRate",0,"idle.shieldLove",90,"idle.shieldSeed",104));
            var u=new IdleChainTest.Unit(h,74,20);u.s.inv.idleShieldSafe=true;u.s.inv.offhand="minecraft:shield";
            int holds=0;
            for(int tick=0;tick<2000;tick++){u.tick(tick);boolean holding=u.out.stream().anyMatch(i->i.passiveShield);
                holds+=holding?1:0;u.s.self.usingItem=holding;u.s.self.activeItem=holding?"minecraft:shield":null;}
            assertTrue(holds>0,engine+" never requested a guarded shield hold");
        }
    }
}
