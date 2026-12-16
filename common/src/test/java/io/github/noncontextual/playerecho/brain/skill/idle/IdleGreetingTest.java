package io.github.noncontextual.playerecho.brain.skill.idle;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import java.util.*;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class IdleGreetingTest {
    private static final class Unit {
        final Snapshot s=new Snapshot();final IdleGreeting greeting=new IdleGreeting();final List<Intent> out=new ArrayList<>();
        final SkillContext c;final SkillRun run;
        Unit(){
            s.idle.on=true;s.idle.spot=Vec3.ZERO;s.self.onGround=true;s.self.hp=20;s.self.food=20;
            s.idle.greetingLeader=42;s.idle.greetingSelected=s.idle.greetingSafe=true;
            c=new SkillContext(s,null,null,IdleChainTest.habit(Map.of("idle.shieldSeed",104)),null,Rng.seeded(73));run=new Idle().start(c);
        }
        void event(long tick){s.idle.greetingAt=tick;s.idle.greetingSequence++;}
        void tick(long tick){tick(tick,true);}
        void tick(long tick,boolean quiet){s.tick=tick;out.clear();greeting.tick(run,c,out::add,quiet);}
        boolean held(){return out.stream().anyMatch(i->Boolean.TRUE.equals(i.get(Channel.SNEAK)));}
    }

    @Test void oneGestureWaitsFourToTenThenHoldsFourToEightAndExplicitlyReleases(){
        var u=new Unit();u.event(0);int first=-1,last=-1,released=-1;
        for(int t=0;t<40;t++){u.tick(t);if(u.held()){if(first<0)first=t;last=t;}else if(last>=0&&released<0){released=t;assertTrue(u.out.stream().anyMatch(i->Boolean.FALSE.equals(i.get(Channel.SNEAK))));}}
        assertTrue(first>=4&&first<=10,"personal reaction delay: "+first);
        assertTrue(last-first+1>=4&&last-first+1<=8,"one complete held phase");
        assertEquals(last+1,released);assertEquals(1,u.greeting.responses);assertFalse(u.greeting.active());
        assertEquals(Rng.seeded(73).nextLong(),u.c.rng.nextLong(),"greeting must not consume the old idle/combat random stream");
    }

    @Test void groundedVanillaGravityResidualAllowsReplyButUpwardImpulseAndAirCancel(){
        var grounded=new Unit();grounded.s.self.vel=new Vec3(0,-0.0784000015258789,0);grounded.event(0);
        for(int t=0;t<40;t++)grounded.tick(t);
        assertEquals(1,grounded.greeting.responses,"on-ground vanilla gravity residual is not actual falling");
        assertFalse(grounded.greeting.active());
        for(boolean airborne:List.of(false,true)){
            var blocked=new Unit();blocked.s.self.vel=new Vec3(0,airborne?-.0784000015258789:.06,0);blocked.s.self.onGround=!airborne;
            blocked.event(0);blocked.tick(0);assertFalse(blocked.greeting.active());assertTrue(blocked.out.isEmpty());
            var pending=new Unit();pending.event(0);pending.tick(0);assertTrue(pending.greeting.active());
            pending.s.self.vel=blocked.s.self.vel;pending.s.self.onGround=blocked.s.self.onGround;pending.tick(1);
            assertFalse(pending.greeting.active());assertTrue(pending.out.isEmpty(),"new upward/air movement must own its inputs");
        }
    }

    @Test void rapidAdditionalGesturesDoNotQueueAndCooldownDiscardsEarlyEvents(){
        var u=new Unit();u.event(0);int release=-1;
        for(int t=0;t<30;t++){if(t>0&&t<4)u.event(t);u.tick(t);if(u.greeting.responses==1&&!u.greeting.active()){release=t;break;}}
        assertTrue(release>0);assertEquals(1,u.greeting.responses);
        u.event(release+5);u.tick(release+5);
        for(int t=release+6;t<release+40;t++)u.tick(t);
        assertEquals(1,u.greeting.responses,"ignored gestures must not become a delayed queue");
        u.event(release+41);for(int t=release+41;t<release+70;t++)u.tick(t);
        assertEquals(2,u.greeting.responses,"a new full gesture after cooldown may receive one new reply");
    }

    @Test void allSafetyAndAddressingGatesRejectOrCancelWithoutTakingSneakFromANewAction(){
        List<Consumer<Snapshot>> gates=List.of(s->s.idle.greetingSelected=false,s->s.idle.greetingLeader=-1,s->s.idle.greetingSafe=false,
                s->s.idle.on=false,s->s.idle.lookOnly=true,s->s.host.marching=true,s->s.host.opening=true,s->s.idle.enemyNear=true,
                s->s.targets.add(new Snapshot.EnemyView()),s->s.self.onGround=false,s->s.self.sprinting=true,s->s.self.usingItem=true,
                s->s.self.inWater=true,s->s.self.gliding=true,s->s.self.climbing=true,s->s.self.vehicle=true,s->s.self.hurtTime=1,
                s->s.self.freshHit=true,s->s.hpLow=true,s->s.self.vel=new Vec3(.1,0,0),s->s.inv.slotLock=1,s->s.crowd.sideTicks=1,
                s->s.idle.spots=(x,y,z)->false,s->s.idle.spots=new Snapshot.IdleView.Spots(){public boolean safe(double x,double y,double z){return true;}public boolean perched(double x,double y,double z){return true;}});
        for(var gate:gates){
            var rejected=new Unit();rejected.event(0);gate.accept(rejected.s);rejected.tick(0);assertFalse(rejected.greeting.active());assertTrue(rejected.out.isEmpty());
            var pending=new Unit();pending.event(0);pending.tick(0);assertTrue(pending.greeting.active());gate.accept(pending.s);pending.tick(1);
            assertFalse(pending.greeting.active());assertTrue(pending.out.isEmpty(),"cancellation must not emit a release over new movement/skill SNEAK");
        }
        var busy=new Unit();busy.event(0);busy.tick(0,false);assertFalse(busy.greeting.active());
        var moving=new Unit();moving.event(0);int tick=0;while(tick<20){moving.tick(tick++);if(moving.held())break;}
        assertTrue(moving.held());moving.s.host.marching=true;moving.tick(tick);
        assertTrue(moving.out.isEmpty());assertFalse(moving.greeting.active());
    }

    @Test void changingLeaderCancelsPendingAndOldPersistentSignalsDoNotRestartIt(){
        var u=new Unit();u.event(0);u.tick(0);u.s.idle.greetingLeader=77;u.s.idle.greetingAt=Long.MIN_VALUE;u.tick(1);
        assertFalse(u.greeting.active());assertTrue(u.out.isEmpty());
        var old=new Unit();old.event(0);old.tick(20);assertFalse(old.greeting.active());
    }

    @Test void bothIdleEnginesUseTheCommonGreetingWithoutConcurrentIdleActions(){
        for(String engine:List.of("chain","compose")){
            var u=new IdleChainTest.Unit(IdleChainTest.habit(Map.of("idle.engine",engine,"idle.style","stand","idle.compose.engagement","afk",
                    "idle.social.punchRate",0,"idle.shieldLove",0,"idle.shieldSeed",104)),74,20);
            u.s.idle.greetingLeader=42;u.s.idle.greetingSelected=u.s.idle.greetingSafe=true;int first=-1;
            for(int t=0;t<1500;t++){
                if(t%100==20){u.s.idle.greetingSequence++;u.s.idle.greetingAt=t;}
                int before=u.idle.greetingResponses();u.tick(t);
                if(u.idle.greetingResponses()>before){first=t;assertTrue(u.out.stream().anyMatch(i->Boolean.TRUE.equals(i.get(Channel.SNEAK))));}
                if(first>=0&&t<first+4)for(Intent intent:u.out)assertEquals(Set.of(Channel.SNEAK),intent.channels(),"reply must own its small idle action window");
            }
            assertTrue(u.idle.greetingResponses()>0,engine+" did not enter the shared greeting state");
        }
    }
}
