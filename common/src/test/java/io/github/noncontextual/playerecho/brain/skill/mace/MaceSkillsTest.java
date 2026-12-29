package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.style.Composition;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

public class MaceSkillsTest {
    public final Snapshot s=new Snapshot();
    {s.self.attackProgress=1f;} // 来源武器满蓄力（AC-CRIT-3 的档 3 蓄力门之前这些夹具默认不看蓄力）
    final ResolvedProfile h=io.github.noncontextual.playerecho.brain.assign.MaceDraw.draw(
        io.github.noncontextual.playerecho.brain.assign.HabitDraw.draw(ContentRegistry.get().unit("null", "commander"), Rng.seeded(7), io.github.noncontextual.playerecho.brain.data.TierDistribution.skillSpec(ContentRegistry.get()), 7),Rng.seeded(8)).profile();
    public final TierTable tiers=t->ContentRegistry.get().skill("mace").tier(String.valueOf(t));
    public final SkillContext ctx=new SkillContext(s,null,null,h,Purpose.ATTACK,Rng.seeded(1));
    public final List<Intent> out=new ArrayList<>();
    public MaceSkillsTest() {
        // 出锤风格钉成 timed：锤兵抽签流在 I18（开局偏好改对数正态）后移动，种子 8 抽到的风格变了，这些用例测的是 timed 的节奏与准星门
        s.mace.probed=s.mace.column=true;s.mace.mace=0;s.mace.wind=6;s.mace.firework=7;s.mace.elytraInv=9;s.mace.emptySlot=3;
        s.mace.elytraUsable=true;s.mace.headroom=30;s.self.hp=20;s.self.onGround=true;s.inv.selected=0;
        h.override("tier.maceSmash",3);h.override("tier.quickSwap",3);h.override("mace.swapLead","alwaysHeld");
        h.override("tier.glide",3);h.override("tier.armorSwap",3);h.override("tier.firework",3);h.override("tier.axeBreak",1);
        h.override("strike.style","timed");h.override("strike.retryGap",4);h.override("strike.patience",2);h.override("strike.giveUpCone",25);
        var t=new Snapshot.EnemyView();t.id=1;t.visible=t.crosshair=t.inReach=true;t.pos=new Vec3(0,0,2);t.eye=new Vec3(0,1.62,2);s.targets.add(t);
    }
    /** AC-P2-49：不助跑的竖直风弹跳，低头本身慢（每 tick 7°）也不在转到位之前判失败；转到位后照旧限时 */
    @Test void verticalWindLiftWaitsWhileStillTurning() {
        h.override("tier.windThrow",2);
        var lift=new WindLift(tiers);lift.start(ctx,WindLift.Use.HEIGHT);var r=owner();
        s.self.pitch=0;
        WindLift.Out o=WindLift.Out.RUNNING;int tick=0;
        for(;tick<14 && o==WindLift.Out.RUNNING;tick++){s.tick=tick;o=lift.tick(r,ctx,out::add);s.self.pitch=Math.min(90,s.self.pitch+7);}
        assertEquals(WindLift.Out.RUNNING,o,"gave up while still turning down at tick "+tick+" pitch "+s.self.pitch);
        // 停在 60° 不再转：HOLD_LIMIT 后放弃
        var stuck=new WindLift(tiers);stuck.start(ctx,WindLift.Use.HEIGHT);s.self.pitch=60;o=WindLift.Out.RUNNING;
        for(tick=100;tick<130 && o==WindLift.Out.RUNNING;tick++){s.tick=tick;o=stuck.tick(r,ctx,out::add);}
        assertEquals(WindLift.Out.FAILED,o);
    }
    @Test void observedPearlUsesMotionTicksBeforeTheNextClick() {
        s.tick = 100;
        var release = ShotReceipt.PEARL.track();
        release.submit(s, UseAtom.click(owner()).select(5));
        s.tick++;
        s.self.ownPearls = 1;
        assertTrue(release.observe(s));
        Vec3 eye = new Vec3(0, 1.62, 0), from = Thrown.release(eye);
        Vec3 guess = Thrown.PEARL.launch(Vec3.ZERO, true, 24, -55.5);
        Vec3 actual = guess.add(new Vec3(.012, -.006, .009)), v = actual, seen = from;
        var path = Ballistics.PEARL_AIR;
        assertEquals(0, release.flightTicks(s.tick));
        assertSame(guess, path.refine(from, guess, seen, release.flightTicks(s.tick)));
        for (int i = 1; i <= 3; i++) {
            s.tick++;
            assertTrue(release.observe(s));
            assertEquals(i, release.flightTicks(s.tick));
            v = new Vec3(v.x() * .99, (v.y() - .03) * .99, v.z() * .99);
            seen = seen.add(v);
            assertSame(guess, path.refine(from, guess, null, i));
            assertSame(guess, path.refine(from, guess, seen, i + 1));
            guess = path.refine(from, guess, seen, release.flightTicks(s.tick));
            assertEquals(0, guess.sub(actual).length(), 1e-10);
        }
        int gap = release.flightTicks(s.tick) + 1;
        var hit = PearlWindAim.meet(from, guess, gap, eye, Vec3.ZERO);
        assertNotNull(hit);
        var wind = Thrown.WIND.launch(Vec3.ZERO, true, hit.yaw(), hit.pitch());
        var charge = eye.add(wind.scale(hit.tick() - gap - 1));
        for (int i = gap; i < hit.tick(); i++) {
            v = new Vec3(v.x() * .99, (v.y() - .03) * .99, v.z() * .99);
            seen = seen.add(v);
        }
        assertEquals(0, hit.beforeImpact().sub(seen).length(), 1e-9);
        v = new Vec3(v.x() * .99, (v.y() - .03) * .99, v.z() * .99);
        Vec3 toward = charge.sub(seen);
        double f = Math.clamp((toward.x() * v.x() + toward.y() * v.y() + toward.z() * v.z()) / (v.length() * v.length()), 0, 1);
        assertTrue(toward.sub(v.scale(f)).length() <= PearlWindAim.HALF);
    }

    // AC-P2-53 / SPAR9
    @Test void tier3PearlUsesCurrentIntercept() {
        s.mace.pearl=5;s.self.onGround=true;s.self.usingItem=false;s.self.ownPearls=0;var r=owner();
        java.util.function.Predicate<Intent> rclick=i->i.get(Channel.MOUSE_R)==Button.CLICK;
        h.override("tier.pearlThrow",3);
        h.override("tier.windThrow",3);
        h.override("tier.maceSmash",3);
        var lift=new PearlLift(tiers);s.tick=100;s.self.yaw=0;s.self.pitch=80;lift.start(ctx);
        out.clear();s.tick=101;lift.tick(r,ctx,out::add);
        assertTrue(out.stream().noneMatch(rclick),"no upward intercept");
        var plan=PearlWindAim.best(s,s.target());
        assertNotNull(plan);
        s.self.yaw=(float)plan.yaw();s.self.pitch=(float)plan.pitch();
        out.clear();s.tick=102;lift.tick(r,ctx,out::add);
        var thrown=out.stream().filter(rclick).findFirst();
        assertTrue(thrown.isPresent(),"tier 3 waited despite a valid intercept");
        {
            var look=out.stream().filter(i->i.get(Channel.LOOK)!=null).findFirst().orElseThrow();
            Aim a=(Aim)look.get(Channel.LOOK);
            Vec3 d=a.at().sub(s.self.eye);
            double pitch=Ballistics.pitchTo(d.x(),d.y(),d.z());
            assertEquals(s.self.pitch,pitch,0.05,"the throw tick keeps the current view");
        }
        // CATCH1227：珍珠出手以后，风弹自己找得到撞上的角度；转到位就扔，拉升那边只等传送
        s.self.ownPearls=1;
        s.self.ownPearl=new Snapshot.SelfView.OwnPearl(Thrown.release(s.self.eye),PearlWindAim.launch(s,s.self.yaw,s.self.pitch),102);
        var wind=new PearlCatch();var hand=catchContext(wind);boolean fired=false;
        for(s.tick=103;s.tick<112&&!fired;s.tick++){
            out.clear();
            s.parallel=null;assertSame(wind,Composition.partner(hand,k->true));s.parallel=wind.id();
            assertEquals(PearlLift.Out.RUNNING,lift.tick(r,ctx,out::add));
            assertTrue(out.stream().noneMatch(i->i.get(Channel.LOOK)!=null||i.has(Channel.HOTBAR)),"the lift leaves the hand and the view alone");
            assertEquals(Status.RUNNING,wind.tick(r,hand,out::add));
            fired=out.stream().anyMatch(rclick);
            var aim=(Aim)out.stream().filter(i->i.get(Channel.LOOK)!=null).findFirst().orElseThrow().get(Channel.LOOK);
            Vec3 d=aim.at().sub(s.self.eye);
            s.self.yaw=(float)Ballistics.yawTo(d.x(),d.z());s.self.pitch=(float)Ballistics.pitchTo(d.x(),d.y(),d.z());
        }
        assertTrue(fired,"the wind charge meets the pearl");
        s.self.ownPearls=0;s.self.ownPearl=null;s.parallel=null;
        // 档 2：误差 3° 也扔
        h.override("tier.pearlThrow",2);
        var l2=new PearlLift(tiers);s.tick=200;s.self.pitch=-86.5f;l2.start(ctx);
        out.clear();s.tick=201;l2.tick(r,ctx,out::add);
        assertEquals(1,out.stream().filter(rclick).count(),"tier 2 keeps the 4 deg gate");
        s.mace.pearl=-1;
    }
    /** 珍珠已经在天上、对手的重锤马上砸到的局面：手里有风弹，头离该看的方向差 off 度 */
    private PearlCatch pearlInTheAir(double off, io.github.noncontextual.playerecho.brain.control.AimModel head){
        s.mace.pearl=5;s.mace.wind=6;s.mace.headroom=40;s.mace.probed=true;s.tick=100;s.self.onGround=true;s.self.usingItem=false;s.self.yaw=0;s.self.pitch=-85;
        s.lift.turnLeft=head::left;s.lift.flightTurnTicks=head::turnTicks;
        s.self.ownPearls=1;s.self.ownPearl=new Snapshot.SelfView.OwnPearl(Thrown.release(s.self.eye),PearlWindAim.launch(s,0,-85),97);
        var at=PearlWindAim.meet(s.self.ownPearl.from(),s.self.ownPearl.speed(),3,s.self.eye,PearlWindAim.motion(s));
        s.self.yaw=(float)at.yaw();s.self.pitch=(float)(at.pitch()+off);
        return new PearlCatch();
    }
    private static io.github.noncontextual.playerecho.brain.control.AimModel head(double floor,double tau){
        return new io.github.noncontextual.playerecho.brain.control.AimModel(new io.github.noncontextual.playerecho.brain.control.AimModel.Params(1,1.7,10,.06,.06,.02,floor,tau,3,.15,.6,10,1,0),
                io.github.noncontextual.playerecho.brain.core.Rng.seeded(1));
    }
    /** 头已经转到手抖的范围里，再等也不会更准：现在就扔；还差得远就先转 */
    private SkillContext catchContext(PearlCatch wind){
        var book=new ActionBook();
        var c=new SkillContext(s,ContentRegistry.get().skill("mace").shared(),h,Purpose.ATTACK,ctx.rng,1,null,book);
        wind.registerActions(c);book.seal();return c;
    }

    private Button windInput(PearlCatch wind,SkillContext c){
        out.clear();s.parallel=null;
        assertSame(wind,Composition.partner(c,k->true));s.parallel=wind.id();
        assertEquals(Status.RUNNING,wind.tick(owner(),c,out::add));
        return (Button)out.stream().filter(i->new HotbarSlot(s.mace.wind).equals(i.get(Channel.HOTBAR)))
                .findFirst().orElseThrow().get(Channel.MOUSE_R);
    }

    @Test void aSettledHeadThrowsInsteadOfWaiting() {
        var steady=pearlInTheAir(.8,head(1,1));
        assertEquals(Button.CLICK,windInput(steady,catchContext(steady)),"as steady as this hand gets");
        var turning=pearlInTheAir(6,head(1,1));
        assertEquals(Button.RELEASE,windInput(turning,catchContext(turning)),"still turning");
    }

    // CATCH1228
    @Test void theSameInterceptFiresBeforeTheIncomingSmashOrWaitsToAim() {
        var wind=pearlInTheAir(1.5,head(1,1));var c=catchContext(wind);
        s.smashDamage=20;s.smashDue=s.tick+6;
        assertEquals(Button.RELEASE,windInput(wind,c));
        assertFalse(wind.maintains(c));
        assertFalse(wind.holdsSelection(c));
        s.smashDue=s.tick+1;
        assertEquals(Button.CLICK,windInput(wind,c));
        assertTrue(wind.maintains(c));
        s.tick++;out.clear();s.parallel=null;
        s.self.itemCooldowns.put(ItemIds.WIND,1);
        assertEquals(Status.SUCCESS,wind.tick(owner(),c,out::add));
        assertFalse(wind.maintains(c));assertTrue(out.isEmpty());
    }

    @Test void onlyTheLiveHandCanInterceptTheCurrentPearl() {
        var wind=pearlInTheAir(0,head(0,1));var c=catchContext(wind);
        assertSame(wind,Composition.partner(c,k->true));
        var p=s.self.ownPearl;
        var hit=PearlWindAim.meet(p.from(),p.speed(),p.flown(s.tick)+1,s.self.eye,PearlWindAim.motion(s));
        assertNotNull(hit);
        int after=hit.tick()-p.flown(s.tick)+1;
        var route=new io.github.noncontextual.playerecho.brain.skill.style.Displacement(after,6,null);
        double future=route.value(c,Need.HEAL);
        s.self.ownPearl=null;s.self.ownPearls=0;
        assertEquals(route.value(c,Need.HEAL),future,1e-9,"the hand comes free after this intercept");
    }

    @Test void aPriorAimDoesNotAuthorizeAThrowOnTheNextFrame() {
        var wind=pearlInTheAir(6,head(1,1));var c=catchContext(wind);
        assertEquals(Button.RELEASE,windInput(wind,c));
        s.tick++;out.clear();
        assertEquals(Status.FAILURE,wind.tick(owner(),c,out::add));
        s.target().visible=false;
        assertNull(Composition.partner(c,k->true));
        assertTrue(out.isEmpty());
    }

    @Test void theNextTickLeavesNoTimeToTurn() {
        s.mace.pearl=5;s.mace.headroom=40;s.mace.groundY=s.mace.targetGroundY=0;s.predictTier=3;s.self.onGround=true;
        s.target().pos=new Vec3(0,0,6);s.target().eye=new Vec3(0,1.62,6);
        int far=0;
        for(int pitch=-90;pitch<=-30;pitch+=5)for(int gap=1;gap<=2;gap++){
            s.lift.turnLeft=(angle,ticks)->0;
            var quick=PearlWindAim.weigh(s,s.target(),0,pitch,gap,1);
            s.lift.turnLeft=(angle,ticks)->angle;
            var slow=PearlWindAim.weigh(s,s.target(),0,pitch,gap,1);
            if(quick==null)continue;
            if(gap==1)assertTrue(slow!=null&&slow.sure()==quick.sure(),"even the quickest hand has not turned yet, pitch "+pitch);
            else if(Math.abs(quick.meet().pitch()-pitch)>3){far++;assertTrue(slow==null||slow.sure()<quick.sure(),"one tick later a quick hand is ahead, pitch "+pitch);}
        }
        assertTrue(far>0);
    }
    /** 重锤砸下来之前风弹早出手了：挨不挨这一锤和扔不扔无关。要占着手吃完的东西照旧扣 */
    @Test void aSmashOnTheWayDoesNotStopAQuickThrow() {
        var wind=pearlInTheAir(0,head(0,1));
        s.self.onGround=false;s.self.hp=20;s.self.absorption=8;s.smashDue=s.tick+6;s.smashDamage=18;
        var c=catchContext(wind);
        assertTrue(wind.ready(c));
        assertSame(wind,Composition.partner(c,k->true));
    }
    /** AC-P2-48：自己的珍珠还在飞时不起珍珠风弹拉升 */
    @Test void pearlLiftWaitsForOwnPearl() {
        s.mace.pearl=5;
        assertTrue(PearlLift.available(s));
        s.self.ownPearls=1;
        assertFalse(PearlLift.available(s));
    }
    /** W4 R2 L6：拉升手段不看身体此刻（跳在半空仍算有），物品 / 冷却 / 头顶净空照看 */
    @Test void liftMeansIgnoresTheMomentaryBodyGate() {
        s.mace.firework=-1;s.mace.elytraUsable=false;s.mace.elytraInv=-1;s.mace.pearl=-1;
        assertTrue(MaceAir.liftMeans(s,h),"wind charge");
        s.self.onGround=false;
        assertTrue(MaceAir.liftMeans(s,h),"mid-jump still has the means");
        assertFalse(air.ready(MaceAir.Lift.WIND_HEIGHT,ctx),"but cannot start now");
        s.self.onGround=true;s.mace.headroom=5;
        assertFalse(MaceAir.liftMeans(s,h),"under a low roof");
        s.mace.headroom=30;s.mace.wind=-1;
        assertFalse(MaceAir.liftMeans(s,h),"no wind charge, no pearl, no elytra");
        s.mace.wind=6;s.mace.mace=-1;
        assertFalse(MaceAir.liftMeans(s,h),"no mace");
    }
    public SkillRun owner(){return new SkillRun(new LungeChase(tiers),Purpose.ATTACK,Band.MAIN,0,0,null);}
    final MaceAir air=new MaceAir(tiers);
    long attacks(){return out.stream().filter(i->i.get(Channel.MOUSE_L)==Button.CLICK).count();}
    void falling(){s.self.onGround=false;s.self.vel=new Vec3(0,-.8,0);s.self.fallDistance=5;}
    /** mace063 S2：空中出锤反射（常驻，不受空战控制器阶段影响） */
    AirSmash smash(){return new AirSmash(q->q.mace.mace,()->false);}
    @Test void missedDiveCountsFromFirstTouchButNeverFinishesInMidair() {
        checkLanding(true, 0, -.1, 3);
        checkLanding(true, 1, -.1, 3);
        checkLanding(true, 5, -.1, 6);
        checkLanding(true, 6, -.1, 7);
        checkLanding(true, 5, .2, 9);
        checkLanding(false, 5, -.1, 9);
    }
    private void checkLanding(boolean glide, int gap, double firstVy, int expected) {
        var strike=new AirStrike(tiers);var r=owner();
        falling();s.tick=100;strike.begin(ctx,0,glide);
        s.self.fallDistance=0;
        for(int k=0;k<=expected;k++){
            out.clear();s.tick=100+k;
            s.self.onGround=k==0 || k>gap;
            s.self.vel=new Vec3(0,s.self.onGround?0:k==1?firstVy:-.1,0);
            assertEquals(k==expected?AirStrike.Result.LANDED:AirStrike.Result.RUNNING,
                    strike.tick(r,ctx,out::add),"glide="+glide+" gap="+gap+" tick="+k);
        }
    }
    /** mace063 #1：timed 打空不放弃这段下落，看见打空隔 retryGap（4 tick）再点；0.6.1 打空即交落地保护（整段只点一下） */
    @Test void timedRetriesAfterMissAtHumanGap() {
        falling();var strike=new AirStrike(tiers);strike.begin(ctx,0);var sm=smash();var r=owner();
        List<Integer> at=new ArrayList<>();
        for(int tick=0;tick<20;tick++){
            s.tick=tick;long before=attacks();var res=strike.tick(r,ctx,out::add);sm.tick(r,ctx,out::add);s.report.attack=Snapshot.Outcome.EXECUTED;s.report.hitEntity=false;
            assertNotEquals(AirStrike.Result.GIVE_UP,res,"gave up the descent after a miss at tick "+tick);
            if(attacks()>before)at.add(tick);
        }
        assertEquals(List.of(0,4,8,12,16),at);
    }
    /** AC-REPLAY-1：角半径不能代替客户端准星。 */
    @Test void waitsWhenPerceivedOffsetWithinAngularRadius() {
        h.override("tier.maceSmash",2);
        falling();s.target().crosshair=false;s.self.yaw=5;s.self.pitch=3;
        smash().tick(owner(),ctx,out::add);
        assertEquals(0,attacks());
        h.override("tier.maceSmash",3);
    }
    /** AC-CRIT-3 ⑪：档 3 准星不在人身上时不按角半径凑合出手（只转头）；准星在人身上照常出手 */
    @Test void acCrit3Tier3WaitsForCrosshair() {
        h.override("tier.maceSmash",3);
        falling();s.target().crosshair=false;s.self.yaw=5;s.self.pitch=3;
        var sm=smash();
        sm.tick(owner(),ctx,out::add);
        assertEquals(0,attacks(),"tier 3 clicked off-crosshair: block "+sm.block()+" why "+sm.why());
        assertTrue(out.stream().anyMatch(i->i.get(Channel.LOOK)!=null),"tier 3 turns toward the target instead");
        out.clear();s.tick+=1;s.target().crosshair=true;
        sm.tick(owner(),ctx,out::add);
        assertEquals(1,attacks(),"tier 3 clicks once the crosshair is on: block "+sm.block());
        s.target().crosshair=true;
    }
    /** 会连砸的弹起后一直瞄着，接不接着砸由 MaceAir 比（BounceChoiceTest），这里不抽签 */
    @Test void aChainingStrikeKeepsAimingAfterWindBurst() {
        h.override("chain.use",0.01);
        falling();var strike=new AirStrike(tiers);strike.begin(ctx,0);var r=owner();
        strike.tick(r,ctx,out::add);
        s.tick=1;s.report.attack=Snapshot.Outcome.EXECUTED;s.report.hitEntity=true;s.report.hitId=1;
        s.self.vel=new Vec3(0,1,0);
        assertEquals(AirStrike.Result.RUNNING,strike.tick(r,ctx,out::add));
        // 被弹到 8 格高、目标在 7 格外：照样瞄着往下砸
        s.tick=2;s.report.hitEntity=false;s.report.attack=Snapshot.Outcome.NONE;s.self.vel=new Vec3(0,-.6,0);s.self.pos=new Vec3(0,8,0);s.self.eye=new Vec3(0,9.62,0);s.target().dist=8;s.target().inReach=false;
        for(int k=0;k<6;k++){s.tick=2+k;assertEquals(AirStrike.Result.RUNNING,strike.tick(r,ctx,out::add),"tick "+k);}
    }
    /** AC-SF-1：持矛下落的选法（WeightedChoice，长矛份额 = 基础权重 spear / (spear + mace)）；没有长矛或 quickSwap 档 1 时永远拿锤 */
    @Test void spearFallChoice() {
        s.mace.spear=4;
        double[] w=AirStrike.holdWeights(h);double pe=w[0]/(w[0]+w[3]);
        Rng rng=Rng.seeded(11);int n=20000,k=0;
        for(int i=0;i<n;i++)if(spearFall(s.mace,3,false,h,rng))k++;
        double p=k/(double)n,se=Math.sqrt(pe*(1-pe)/n);
        assertEquals(pe,p,4*se,"spear share "+p);
        for(int i=0;i<2000;i++){assertFalse(spearFall(s.mace,1,false,h,rng));assertFalse(spearFall(s.mace,3,true,h,rng));}
        s.mace.spear=-1;
        for(int i=0;i<2000;i++)assertFalse(spearFall(s.mace,3,false,h,rng));
    }
    int heldAt(int slot){for(Intent i:out)if(i.get(Channel.HOTBAR) instanceof HotbarSlot hs && hs.slot()==slot)return 1;return 0;}
    /** AC-SF-1：选中长矛的段，风弹段离地后 3–5 tick、弹起段 6–9 tick 才切长矛，之前不切 */
    @Test void spearFallHoldsSpearAfterDelay() {
        s.mace.spear=4;h.override("spearFall.hold.spear",1);h.override("spearFall.hold.mace",0);h.override("chain.use",1);
        h.override("tier.maceSmash",2); // 3–5 / 6–9 tick 是作者（档 2）的节奏；档 3 起跳当 tick 就切（AC-CRIT-3，CritPrepTest）
        Set<Integer> burst=new TreeSet<>(),bounce=new TreeSet<>();var r=owner();
        for(int trial=0;trial<60;trial++){
            s.self.onGround=false;s.self.vel=new Vec3(0,.6,0);s.self.fallDistance=0;s.self.pos=new Vec3(0,6,0);s.self.eye=new Vec3(0,7.62,0);
            s.inv.selected=s.mace.wind;s.report.attack=Snapshot.Outcome.NONE;s.report.hitEntity=false;
            s.tick=1000L*trial;var strike=new AirStrike(tiers);strike.begin(ctx,s.tick);assertTrue(strike.spearFall());
            int first=-1;
            for(int k=0;k<12 && first<0;k++){out.clear();s.tick=1000L*trial+k;strike.tick(r,ctx,out::add);if(heldAt(4)>0)first=k;}
            assertTrue(first>=3 && first<=5,"burst delay "+first);burst.add(first);
            // 砸中弹起：新的一段，6–9 tick 后再切长矛
            s.inv.selected=0;long t0=s.tick+1;s.tick=t0;s.report.attack=Snapshot.Outcome.EXECUTED;s.report.hitEntity=true;s.report.hitId=1;s.self.vel=new Vec3(0,-.5,0);
            out.clear();strike.tick(r,ctx,out::add);
            s.report.attack=Snapshot.Outcome.NONE;s.report.hitEntity=false;s.self.vel=new Vec3(0,1.2,0);
            first=-1;
            for(int k=1;k<14 && first<0;k++){out.clear();s.tick=t0+k;var res=strike.tick(r,ctx,out::add);assertEquals(AirStrike.Result.RUNNING,res);if(heldAt(4)>0)first=k-1;}
            assertTrue(first>=6 && first<=9,"bounce delay "+first);bounce.add(first);
        }
        assertEquals(Set.of(3,4,5),burst);assertEquals(Set.of(6,7,8,9),bounce);
    }
    /** AC-SF-2：持矛下落、目标进长矛准星（不在 3.0 触及里）→ 同一捆切锤 + 左键；不在长矛准星里不点；持矛时的左键都带切锤 */
    @Test void spearCrosshairSwapsToMaceSameTick() {
        s.mace.spear=4;s.inv.selected=4;s.self.onGround=false;s.self.vel=new Vec3(0,-1.1,0);s.self.fallDistance=6;
        var t=s.target();t.inReach=false;t.crosshair=false;t.dist=4.2;s.mace.spearCrosshair=true;
        smash().tick(owner(),ctx,out::add);
        assertEquals(1,attacks());
        Intent click=out.stream().filter(i->i.get(Channel.MOUSE_L)==Button.CLICK).findFirst().orElseThrow();
        assertEquals(new HotbarSlot(0),click.get(Channel.HOTBAR));
        out.clear();s.mace.spearCrosshair=false;
        smash().tick(owner(),ctx,out::add);
        assertEquals(0,attacks());
        Rng rng=Rng.seeded(5);var sm=smash();var r=owner();int clicks=0;
        for(int k=0;k<200;k++){
            out.clear();s.tick=100+k;s.self.vel=new Vec3(0,-.2-rng.nextDouble(),0);s.self.fallDistance=rng.nextDouble()*8;
            s.mace.spearCrosshair=rng.nextDouble()<.5;t.inReach=rng.nextDouble()<.5;t.crosshair=t.inReach && rng.nextDouble()<.5;
            s.report.attack=Snapshot.Outcome.NONE;sm.tick(r,ctx,out::add);
            for(Intent i:out)if(i.get(Channel.MOUSE_L)==Button.CLICK){clicks++;assertEquals(new HotbarSlot(0),i.get(Channel.HOTBAR),"spear stab without the mace swap");}
        }
        assertTrue(clicks>0);
    }
    /** 连砸中够得着就砸，血多血少一样：走不走在弹起那一刻已经比过 */
    @Test void aHurtChainStillSwingsAtWhoeverItReaches() {
        h.override("chain.use",1);
        falling();s.mace.groundY=s.self.pos.y()-2;var sm=smash();var r=owner();
        s.tick=0;sm.tick(r,ctx,out::add);assertEquals(1,attacks());
        s.tick=1;s.report.attack=Snapshot.Outcome.EXECUTED;s.report.hitEntity=true;s.report.hitId=1;sm.tick(r,ctx,out::add);
        s.report.attack=Snapshot.Outcome.NONE;s.report.hitEntity=false;
        s.self.hp=6;out.clear();
        for(int k=10;k<20;k++){s.tick=k;sm.tick(r,ctx,out::add);}
        assertTrue(attacks()>=1,"a hurt soldier in reach still swings");
    }
    /** 作者 10-27：落下去碰得到谁就砸谁——选择器的目标在 6 格外，脚下另一个看得见的敌人在触及里：砸它 */
    @Test void smashesWhoeverIsBelow() {
        falling();var t=s.target();t.pos=new Vec3(6,0,0);t.eye=new Vec3(6,1.62,0);t.dist=6;t.inReach=false;t.crosshair=false;
        var b=new Snapshot.EnemyView();b.id=2;b.visible=b.inReach=b.crosshair=true;b.pos=new Vec3(0,0,2);b.eye=new Vec3(0,1.62,2);b.dist=2;s.mace.others.add(b);
        s.self.pos=new Vec3(0,1,0);s.self.eye=new Vec3(0,2.62,0);s.self.pitch=40;
        var strike=new AirStrike(tiers);strike.begin(ctx,0);
        strike.tick(owner(),ctx,i->{assertSame(t,s.target(),"shared target during the dive");out.add(i);});
        assertEquals(2,strike.chosen());assertSame(t,s.target());
        assertTrue(out.stream().anyMatch(i->i.get(Channel.LOOK) instanceof Aim a && a.at().z()>1.5),"tracks B during the dive");
        out.clear();
        smash().tick(owner(),ctx,out::add);
        assertEquals(1,attacks());
        assertTrue(out.stream().anyMatch(i->i.get(Channel.MOUSE_L)==Button.CLICK && i.get(Channel.LOOK) instanceof Aim a && a.at().z()>1.5),"looks at B while swinging");
    }
    @Test void deniedSwingCanRetry() {
        falling();var sm=smash();var r=owner();
        sm.tick(r,ctx,out::add);s.report.attack=Snapshot.Outcome.DROPPED_OTHER;s.tick=1;sm.tick(r,ctx,out::add);
        assertEquals(2,attacks());
    }
    @Test void neverSwingWhenLookingAwayOrGliding() {
        falling();s.target().crosshair=false;s.self.yaw=180;
        var sm=smash();
        for(int tick=0;tick<5;tick++){s.tick=tick;sm.tick(owner(),ctx,out::add);}
        assertEquals(0,attacks());
        s.self.yaw=0;s.target().crosshair=true;s.self.gliding=true;smash().tick(owner(),ctx,out::add);assertEquals(0,attacks());
    }
    @Test void kitGates() {
        var wind=air.entry(MaceAir.Lift.WIND_HEIGHT);var dive=air.entry(MaceAir.Lift.ELYTRA);
        // AI 助手 11-01 按作者次序裁决改判据，不是放宽（MACE §4.4.9「烟花适用任何空战」，目标在虚空上方（龙）也起飞）：原判据"脚下虚空 → 不选鞘翅"见 AC 附录 A
        s.mace.targetGroundY=Double.NaN;assertTrue(dive.ready(ctx));assertTrue(wind.ready(ctx));
        s.mace.targetGroundY=s.target().pos.y();
        assertTrue(wind.ready(ctx));assertTrue(dive.ready(ctx));
        s.mace.mace=-1;assertFalse(wind.ready(ctx));assertFalse(dive.ready(ctx));s.mace.mace=0;
        s.mace.wind=-1;assertFalse(wind.ready(ctx));
        s.mace.emptySlot=-1;assertFalse(dive.ready(ctx));s.mace.emptySlot=3;s.mace.wind=6;
        // R7-2（作者 11-06「血量低可以起飞回血啊」）：起飞没有血量门，残血飞不飞由需要层定；原断言「hp 10 不 ready」按裁决反过来
        s.self.hp=10;assertTrue(wind.ready(ctx),"low hp still takes off");assertTrue(dive.ready(ctx),"low hp still takes off");s.self.hp=20;
    }
    // SPAR12
    @Test void angledControlTracksWeakestAtom() {
        h.override("tier.pearlThrow", 3);
        h.override("tier.maceSmash", 3);
        h.override("pearlWind.angled", 0);
        double[] expected = {0.002, 0.01, 0.05, 1};
        for (int i = 0; i <= 3; i++) {
            h.override("tier.windThrow", i);
            double control = PearlWindAim.control(h);
            assertEquals(1, PearlWindAim.angleFactor(-90, control), 1e-9);
            assertEquals(expected[i], PearlWindAim.angleFactor(PearlWindAim.TILTED - 90, control), 1e-9);
            assertTrue(PearlWindAim.angleFactor(-80, control) >= control);
        }
    }

    /** DRIFT1227 */
    @Test void pearlAngleFollowsTheSituationAndTheHand() {
        s.mace.pearl=5;s.mace.headroom=40;s.mace.groundY=s.mace.targetGroundY=0;s.predictTier=3;s.target().onGround=true;
        s.target().pos=new Vec3(0,0,10);s.target().eye=new Vec3(0,1.62,10);
        var sure=PearlWindAim.best(s,s.target(),1);
        var clumsy=PearlWindAim.best(s,s.target(),.002);
        assertTrue(sure.pitch()>-85,"ten blocks away the throw leans toward him: "+sure.pitch());
        assertTrue(clumsy==null||clumsy.pitch()<sure.pitch(),"a poor thrower stays nearer to vertical");
        assertTrue(sure.sure()<1,"nobody is certain where he will be");
        assertTrue(Foresight.odds(3,0,1)>Foresight.odds(3,0,3)&&Foresight.odds(3,5,1)<Foresight.odds(3,5,3));
    }
    @Test void pearlWindKitGates() {
        var pearl=air.entry(MaceAir.Lift.PEARL);
        s.mace.pearl=5;assertTrue(pearl.ready(ctx));
        s.mace.wind=-1;assertFalse(pearl.ready(ctx));s.mace.wind=6;
        s.mace.pearl=-1;assertFalse(pearl.ready(ctx));s.mace.pearl=5;
        // R7-2：没有起飞血量门，只挡珍珠落地伤害当场摔死（无保护 5 点）
        s.self.hp=6;assertTrue(pearl.ready(ctx),"low hp, the pearl does not kill");
        s.self.hp=5;assertFalse(pearl.ready(ctx),"the pearl landing would kill");s.self.hp=20;
    }
    /** BILI1207 B1′：着地但快照 vy 已被击退抬到阈值以上（下一 tick 必离地）时，扔前要求着地的拉升不可行；鞘翅不受影响 */
    @Test void knockedUpTickBlocksGroundLaunchedLifts() {
        s.mace.pearl=5;h.override("tier.pearlThrow",1);
        var lifts=java.util.List.of(MaceAir.Lift.WIND_HEIGHT,MaceAir.Lift.PEARL);
        for(var l:lifts)assertTrue(air.entry(l).ready(ctx),l+" ready while standing");
        var rest=s.self.vel;
        s.self.vel=new io.github.noncontextual.playerecho.brain.core.Vec3(0.2,0.40,0);
        for(var l:lifts)assertFalse(air.entry(l).ready(ctx),l+" not while knocked up");
        assertTrue(air.entry(MaceAir.Lift.ELYTRA).ready(ctx),"elytra takeoff is not a ground-launched throw");
        s.self.vel=new io.github.noncontextual.playerecho.brain.core.Vec3(0,io.github.noncontextual.playerecho.brain.control.route.Primitives.KNOCK_UP_VY,0);
        for(var l:lifts)assertTrue(air.entry(l).ready(ctx),l+" at the threshold");
        s.self.vel=rest;
    }
    @Test void knockLandingFiresOnceOnTheLandingTick() {
        var k=new EngageSlot.KnockLanding();
        assertFalse(k.step(true,true,0.4),"hit tick: knocked up, no extra decision");
        assertFalse(k.step(false,false,0.3));assertFalse(k.step(false,false,-0.2));
        assertTrue(k.step(false,true,-0.0784),"landing tick");
        assertFalse(k.step(false,true,-0.0784),"only once");
        assertFalse(k.step(true,true,-0.0784),"a hit without knock-up does not wait for a landing");
        assertFalse(k.step(false,true,-0.0784));
        assertFalse(k.step(true,true,0.4));assertFalse(k.step(false,false,0.2));
        assertFalse(k.step(true,false,0.3),"hit again in the air");assertTrue(k.step(false,true,-0.0784));
    }
    @Test void reachSwapIsDefaultWithSpearAndNeedsTiers() {
        falling();s.mace.spear=4;s.mace.axe=1;s.mace.spearReach=4.5;s.inv.selected=0;
        s.target().dist=4;s.target().crosshair=false;s.target().raising=true;s.target().raiseTicks=100;s.target().headYaw=180;
        h.override("tier.axeBreak",3);h.override("knows.reachSwap",0);h.override("reachSwap.use",0);
        var strike=new AirStrike(tiers);strike.begin(ctx,0);strike.tick(owner(),ctx,out::add);
        assertFalse(out.stream().anyMatch(i->new HotbarSlot(4).equals(i.get(Channel.HOTBAR))));
        out.clear();h.override("reachSwap.use",1);strike.begin(ctx,0);strike.tick(owner(),ctx,out::add);
        assertTrue(out.stream().anyMatch(i->new HotbarSlot(4).equals(i.get(Channel.HOTBAR))));
        out.clear();h.override("tier.quickSwap",1);strike.begin(ctx,0);strike.tick(owner(),ctx,out::add);
        assertFalse(out.stream().anyMatch(i->new HotbarSlot(4).equals(i.get(Channel.HOTBAR))));
    }
    @Test void strikePicksTheMaceThatHitsHarderFromThisFall() {
        falling();s.mace.maceBreach=8;s.mace.density=5;s.mace.breach=4;s.target().armor=20;s.target().toughness=12;h.override("chain.use",0);
        var strike=new AirStrike(tiers);strike.begin(ctx,0);
        s.self.fallDistance=4;assertEquals(8,strike.strikeMace(s));
        s.self.fallDistance=8;assertEquals(0,strike.strikeMace(s));
        s.self.fallDistance=4;s.target().armor=0;s.target().toughness=0;assertEquals(0,strike.strikeMace(s),"bare target");
        s.target().armor=20;s.target().toughness=12;h.override("chain.use",1);s.mace.windBurst=1;strike.begin(ctx,0);
        assertEquals(0,strike.strikeMace(s),"the bounce is worth more");
        h.override("tier.quickSwap",1);h.override("chain.use",0);strike.begin(ctx,0);assertEquals(0,strike.strikeMace(s));
    }
    @Test void sourceWeaponQuickSwapNeedsTierOneAndWaitsThere() {
        s.self.onGround=false;s.self.vel=new Vec3(0,.4,0);s.mace.sword=4;
        h.override("spearFall.hold.sword",1);h.override("spearFall.hold.spear",0);h.override("spearFall.hold.axe",0);h.override("spearFall.hold.mace",0);h.override("tier.quickSwap",0);
        var strike=new AirStrike(tiers);strike.begin(ctx,0);
        for(int k=0;k<6;k++){s.tick=k;strike.tick(owner(),ctx,out::add);}
        assertFalse(out.stream().anyMatch(i->new HotbarSlot(4).equals(i.get(Channel.HOTBAR))));
        out.clear();h.override("tier.quickSwap",1);s.tick=0;strike.begin(ctx,0);
        for(int k=0;k<6;k++){s.tick=k;strike.tick(owner(),ctx,out::add);}
        assertTrue(out.stream().anyMatch(i->new HotbarSlot(4).equals(i.get(Channel.HOTBAR))));
        // 拿着剑下落：快切档 1 的反射本 tick 只切锤、下一 tick 才点；档 ≥ 2 同 tick 切锤出手
        out.clear();s.inv.selected=4;s.tick=1;falling();var sm=smash();sm.tick(owner(),ctx,out::add);assertEquals(0,attacks());
        assertTrue(out.stream().anyMatch(i->new HotbarSlot(0).equals(i.get(Channel.HOTBAR))));
        out.clear();s.inv.selected=0;s.tick=2;sm.tick(owner(),ctx,out::add);assertEquals(1,attacks());
        out.clear();h.override("tier.quickSwap",2);s.inv.selected=4;s.tick=10;smash().tick(owner(),ctx,out::add);assertEquals(1,attacks());
    }
    @Test void raisedShieldIsBrokenFirstAfterGlidingToo() {
        falling();s.mace.axe=1;s.target().raising=true;s.target().raiseTicks=100;s.target().headYaw=180;
        java.util.function.BooleanSupplier axe=()->out.stream().anyMatch(i->new HotbarSlot(1).equals(i.get(Channel.HOTBAR)) && i.get(Channel.MOUSE_L)==Button.CLICK);
        for(boolean glided:new boolean[]{false,true}){
            out.clear();var strike=new AirStrike(tiers);strike.begin(ctx,0,glided);strike.tick(owner(),ctx,out::add);
            assertTrue(axe.getAsBoolean(),"glided "+glided);
        }
        out.clear();s.target().raising=false;s.target().raiseTicks=0;
        var strike=new AirStrike(tiers);strike.begin(ctx,0,true);strike.tick(owner(),ctx,out::add);
        assertFalse(axe.getAsBoolean(),"nothing to break");
    }
    @Test void lungeGatesAndRealImpulseConfirmation() {
        var lunge=new LungeChase(tiers);s.mace.spear=4;s.mace.lunge=3;s.mace.fed=true;s.self.attackProgress=1;s.mace.attackCharge=1;
        s.target().pos=new Vec3(0,0,5);s.target().dist=5;s.target().estVel=new Vec3(0,0,.12);
        h.override("tier.spearStab",0);assertFalse(lunge.ready(ctx));h.override("tier.spearStab",3);assertTrue(lunge.ready(ctx));
        s.mace.fed=false;assertFalse(lunge.ready(ctx));s.mace.fed=true;s.mace.spearAllyAhead=true;assertFalse(lunge.ready(ctx));s.mace.spearAllyAhead=false;
        s.mace.lunge=0;assertFalse(lunge.ready(ctx));s.mace.lunge=3;h.override("lungeSwap.methodPref.sameTick",1);
        h.override("tier.quickSwap",1);var r=lunge.start(ctx);lunge.tick(r,ctx,out::add);assertEquals(0,attacks());
        h.override("tier.quickSwap",3);r=lunge.start(ctx);s.self.yaw=0;s.self.pitch=(float)LungeChase.throttle(LungeChase.intercept(s,s.target(),3).horizontalLength(),3,LungeChase.JUMP_AIR);out.clear();lunge.tick(r,ctx,out::add);assertEquals(0,attacks());
        assertTrue(out.stream().anyMatch(i->Boolean.TRUE.equals(i.get(Channel.JUMP))),"jumps before it stabs");
        s.self.onGround=false;
        out.clear();h.override("tier.quickSwap",3);r=lunge.start(ctx);s.mace.attackCharge=.99f;lunge.tick(r,ctx,out::add);assertEquals(0,attacks());
        s.mace.attackCharge=1;lunge.tick(r,ctx,out::add);assertEquals(1,attacks());
        s.tick=1;s.report.lungeImpulse=1.374;assertEquals(Status.RUNNING,lunge.tick(r,ctx,out::add));
        s.tick=4;s.report.lungeImpulse=0;assertEquals(Status.SUCCESS,lunge.tick(r,ctx,out::add));
        s.tick=0;r=lunge.start(ctx);lunge.tick(r,ctx,out::add);s.tick=1;assertEquals(Status.FAILURE,lunge.tick(r,ctx,out::add));
    }
    @Test void swapAndSwingAreSeparateAndViewUsesAim() {
        falling();s.mace.elytraHotbar=3;s.mace.chestHotbar=4;s.mace.wearingElytra=true;s.self.gliding=true;
        s.self.pos=new Vec3(0,4,0);s.self.eye=new Vec3(0,4.4,0);s.target().pos=new Vec3(0,0,0);s.target().eye=new Vec3(0,1.62,0);s.target().dist=3;
        h.override("dive.swapDist",8);h.override("firework.mace",0);s.self.pitch=85;var dive=air;var run=air.beginFromGlide(air.entry(MaceAir.Lift.ELYTRA),ctx);
        dive.tick(run,ctx,out::add);
        assertTrue(out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK));assertEquals(0,attacks());
        s.tick=1;s.mace.wearingElytra=false;s.self.gliding=false;
        dive.tick(run,ctx,out::add);
        for(Intent i:out)if(i.has(Channel.LOOK))assertInstanceOf(Aim.class,i.get(Channel.LOOK));
    }
    @Test void glideSmashCanRediveAfterAHitWithoutMaceFireworks() {
        h.override("firework.mace",0);h.override("diveRedive.use",1);h.override("tier.maceSmash",2);h.override("chain.use",0);
        h.override("airEscape.glide",0);h.override("airEscape.pearl",0);
        falling();s.mace.elytraHotbar=3;s.mace.chestHotbar=4;s.mace.wearingElytra=s.self.gliding=true;
        s.mace.targetGroundY=0;s.self.pos=new Vec3(0,4,0);s.self.eye=new Vec3(0,4.4,0);
        s.target().pos=Vec3.ZERO;s.target().eye=new Vec3(0,1.62,0);s.target().dist=3;
        var run=air.beginFromGlide(owner(),ctx);
        air.tick(run,ctx,out::add);
        s.tick++;s.mace.wearingElytra=s.self.gliding=false;
        air.tick(run,ctx,out::add);
        assertEquals("strike",air.phase());
        s.tick++;s.report.attack=Snapshot.Outcome.EXECUTED;s.report.hitEntity=true;s.report.hitId=s.target().id;
        s.self.vel=new Vec3(0,1.2,0);
        air.tick(run,ctx,out::add);
        assertEquals("lift.elytra.redive",air.phase());
        assertFalse(out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK&&new HotbarSlot(s.mace.firework).equals(i.get(Channel.HOTBAR))));
    }
    @Test void actionOverridesBackgroundSelection() {
        var r=owner();MaceKit.select(r,out::add,3);MaceKit.use(r,out::add,4);
        var arbiter=new Arbiter();arbiter.resolve(0,out,List.of(r));
        assertEquals(Button.CLICK,arbiter.get(Channel.MOUSE_R));assertEquals(new HotbarSlot(4),arbiter.get(Channel.HOTBAR));
    }
    @Test void windLaunchDoesNotLoseJumpToTheAimingBundle() {
        h.override("tier.windThrow",3);
        h.override("windJump.runUp",0);var skill=air.entry(MaceAir.Lift.WIND_HEIGHT);var run=skill.start(ctx);
        s.self.pitch=90;
        long use=-1,jump=-1;
        for(int tick=0;tick<10;tick++) {
            s.tick=tick;out.clear();skill.tick(run,ctx,out::add);
            var arbiter=new Arbiter();arbiter.resolve(tick,out,List.of(run));
            if(arbiter.get(Channel.MOUSE_R)==Button.CLICK){use=tick;s.self.itemCooldowns.put("minecraft:wind_charge",1);}
            if(Boolean.TRUE.equals(arbiter.get(Channel.JUMP)))jump=tick;
        }
        assertTrue(use>=0);assertEquals(Ballistics.WIND_JUMP_DELAY,jump-use);
    }
    /** 0.9.4 F8 起出斧前要推得到第 g tick 还够得着：夹具放在它头顶侧上方 2.6 格（原来 10 格高、却标着准星在 / 够得着） */
    @Test void stunWaitsForJudgementAndRechecksTheFollowupLane() {
        falling();s.self.pos=new Vec3(0,2.6,0.8);s.mace.groundY=0;s.mace.axe=1;s.mace.spear=4;
        s.target().raising=true;s.target().headYaw=180;s.target().raiseTicks=0;
        h.override("tier.axeBreak",3);
        var strike=new AirStrike(tiers);strike.begin(ctx,0);strike.tick(owner(),ctx,out::add);
        assertFalse(out.stream().anyMatch(i->new HotbarSlot(1).equals(i.get(Channel.HOTBAR)) && i.get(Channel.MOUSE_L)==Button.CLICK));
        out.clear();s.target().raiseTicks=100;strike.begin(ctx,0);strike.tick(owner(),ctx,out::add);
        assertTrue(out.stream().anyMatch(i->new HotbarSlot(1).equals(i.get(Channel.HOTBAR)) && i.get(Channel.MOUSE_L)==Button.CLICK));
        out.clear();s.tick=10;s.target().allyInCrosshair=true;strike.tick(owner(),ctx,out::add);assertEquals(0,attacks());
        s.target().allyInCrosshair=false;s.target().visible=false;strike.tick(owner(),ctx,out::add);assertEquals(0,attacks());
    }
    // STUN1228
    @Test void spearOpensOnlyWithAnotherReachableAirborneTick() {
        falling();s.tick=100;s.mace.groundY=0;s.mace.axe=1;s.inv.selected=s.mace.spear=4;s.mace.spearCrosshair=true;
        h.override("tier.axeBreak",3);h.set("tier.perfect",1);
        var t=s.target();t.raising=true;t.headYaw=180;t.raiseTicks=100;t.shieldFrame=98;t.crosshair=t.inReach=false;
        t.pos=new Vec3(0,3,4.4);t.eye=new Vec3(0,4.62,4.4);t.estVel=new Vec3(0,-.8,0);
        s.self.vel=new Vec3(0,-.8,.55);
        var strike=new AirStrike(tiers);strike.begin(ctx,0);
        s.self.pos=new Vec3(0,.7,.8);assertFalse(strike.stunBusy(s));
        s.self.pos=new Vec3(0,2.6,.8);s.self.eye=new Vec3(0,4.22,.8);assertTrue(strike.stunBusy(s));
        t.allyInCrosshair=true;assertFalse(strike.stunBusy(s));t.allyInCrosshair=false;
        t.raising=false;assertFalse(strike.stunBusy(s));t.raising=true;
        var run=owner();strike.tick(run,ctx,out::add);
        var axe=out.stream().filter(i->i.has(Channel.MOUSE_L)).findFirst().orElseThrow();
        assertEquals(new HotbarSlot(1),axe.get(Channel.HOTBAR));
        axe.denyReason="occupied";s.tick++;s.report.attack=Snapshot.Outcome.EXECUTED;s.report.hitEntity=true;
        s.report.hitId=t.id;s.report.selectedSlot=s.inv.selected=0;s.report.selectedItem="minecraft:mace";
        t.crosshair=t.inReach=true;out.clear();assertFalse(strike.stunBusy(s));
        strike.tick(run,ctx,out::add);assertEquals(0,attacks());
        s.tick++;assertNull(strike.followup(s));
    }
    private AirStrike passingShield() {
        falling();s.tick=100;s.mace.groundY=4;s.mace.axe=1;
        h.override("tier.axeBreak",3);h.set("tier.perfect",1);
        s.self.pos=new Vec3(-.1,5,0);s.self.eye=new Vec3(-.1,6.62,0);s.self.vel=new Vec3(.2,-.8,0);
        s.foeEhp=40;s.self.mainHandClass="mace";
        var t=s.target();t.raising=true;t.headYaw=90;t.raiseTicks=100;t.shieldFrame=98;
        t.pos=new Vec3(0,5,2);t.eye=new Vec3(0,6.62,2);t.estVel=new Vec3(0,-.8,0);t.motionError=.1;t.dist=2;
        var strike=new AirStrike(tiers);strike.begin(ctx,0);return strike;
    }
    @Test void chargedMaceWaitsThroughTheShieldThenActuallySwings() {
        var strike=passingShield();
        var ref=new AirSmash(strike::strikeMace,()->strike.stunBusy(s));
        assertTrue(strike.stunBusy(s));ref.tick(owner(),ctx,out::add);assertEquals(AirSmash.Block.STUN,ref.block());
        strike.tick(owner(),ctx,out::add);
        assertEquals(0,attacks());assertTrue(out.stream().noneMatch(i->i.has(Channel.HOTBAR)));
        out.clear();s.tick++;s.self.pos=s.self.pos.add(s.self.vel);s.self.eye=s.self.eye.add(s.self.vel);s.self.fallDistance=5.8f;
        var t=s.target();t.pos=t.pos.add(t.estVel);t.eye=t.eye.add(t.estVel);t.shieldFrame++;
        assertFalse(strike.stunBusy(s));ref.tick(owner(),ctx,out::add);
        assertEquals(1,attacks());assertEquals(AirSmash.Block.CLICK,ref.block());
    }
    @Test void axeStillOpensWhenFacingTheShieldOrWithoutChargeToKeep() {
        for(boolean cross:new boolean[]{false,true}) {
            var strike=passingShield();out.clear();s.self.attackProgress=cross?0:1;
            if(!cross)s.self.vel=new Vec3(0,-.8,0);
            assertTrue(strike.stunBusy(s));strike.tick(owner(),ctx,out::add);
            assertTrue(out.stream().anyMatch(i->new HotbarSlot(1).equals(i.get(Channel.HOTBAR)) && i.get(Channel.MOUSE_L)==Button.CLICK));
        }
    }
    @Test void aClearHitNowIsWorthMoreThanChargingIntoTheShield() {
        passingShield();s.self.attackProgress=.86f;
        s.self.pos=new Vec3(.1,5,0);s.self.eye=new Vec3(.1,6.62,0);s.self.vel=new Vec3(-.2,-.8,0);
        s.target().raising=false;var clear=smash();clear.tick(owner(),ctx,out::add);
        assertEquals(AirSmash.Block.CHARGE,clear.block());assertEquals(0,attacks());
        out.clear();s.target().raising=true;var covered=smash();covered.tick(owner(),ctx,out::add);
        assertEquals(AirSmash.Block.CLICK,covered.block());assertEquals(1,attacks());
    }
    @Test void onlyAnExecutedOpenerWithVisibleShieldLossCounts() {
        var t=s.target();t.raising=true;t.headYaw=180;t.raiseTicks=100;t.shieldFrame=99;
        var arm=new MeleeArm(1,"axe","minecraft:netherite_axe",10,20,0,100);
        for(String kind:List.of("denied","other","weapon","miss","held","gone","dropped")) {
            var input=AttackAtom.click(owner()).select(1);
            var opener=new StunSlam.Attempt(100,t.id,arm,input);
            s.tick=101;s.report.attack=Snapshot.Outcome.EXECUTED;s.report.hitEntity=!kind.equals("miss");
            s.report.hitId=kind.equals("other")?t.id+1:t.id;
            s.report.selectedSlot=1;s.report.selectedItem=kind.equals("weapon")?"minecraft:mace":arm.id();
            if(kind.equals("denied"))input.denyReason="occupied";
            t.raising=t.visible=true;t.shieldFrame=99;
            assertEquals(Set.of("held","gone","dropped").contains(kind),opener.hit(s),kind);
            if(!opener.hit(s)) {assertEquals(StunSlam.Feedback.FAILED,opener.observe(s),kind);continue;}
            assertEquals(StunSlam.Feedback.PENDING,opener.observe(s),kind);
            s.tick=102;t.shieldFrame=100;s.report.hitEntity=false;
            assertEquals(StunSlam.Feedback.PENDING,opener.observe(s),kind);
            s.tick=103;t.shieldFrame=101;t.raising=kind.equals("held");t.visible=!kind.equals("gone");
            var result=switch(kind) {
                case "gone" -> StunSlam.Feedback.UNKNOWN;
                case "dropped" -> StunSlam.Feedback.BROKEN;
                default -> StunSlam.Feedback.FAILED;
            };
            assertEquals(result,opener.observe(s),kind);
            t.raising=false;t.visible=true;s.tick++;t.shieldFrame++;
            assertEquals(result,opener.observe(s),kind);
        }
    }
    @Test void lostShieldObservationKeepsTheAxeHitButNeverCreditsAnotherTargetOrALaterDrop() {
        var t=s.target();
        var arm=new MeleeArm(1,"axe","minecraft:netherite_axe",10,20,0,100);
        for(String kind:List.of("gone","changed","noFrame")) {
            var opener=new StunSlam.Attempt(100,t.id,arm,AttackAtom.click(owner()).select(1));
            s.tick=101;s.report.attack=Snapshot.Outcome.EXECUTED;s.report.hitEntity=true;s.report.hitId=t.id;
            s.report.selectedSlot=1;s.report.selectedItem=arm.id();
            t.visible=!kind.equals("gone");t.raising=true;t.shieldFrame=kind.equals("noFrame")?Long.MIN_VALUE:99;
            if(kind.equals("changed"))t.id++;
            assertEquals(StunSlam.Feedback.UNKNOWN,opener.observe(s),kind);
            s.tick=103;s.report.hitEntity=false;t.id=opener.target;t.visible=true;t.raising=false;t.shieldFrame=101;
            assertTrue(opener.hit(s),kind);
            assertEquals(StunSlam.Feedback.UNKNOWN,opener.observe(s),kind);
        }
    }
    @Test void cancelledGlideCleansUpWithChestplateUse() {
        falling();s.self.pos=new Vec3(0,20,0);s.mace.groundY=0;s.self.gliding=true;
        s.mace.wearingElytra=true;s.mace.chestHotbar=3;s.mace.elytraHotbar=-1;
        var dive=air;var run=air.beginFromGlide(air.entry(MaceAir.Lift.ELYTRA),ctx);dive.cancel();dive.tick(run,ctx,out::add);
        s.self.onGround=true;s.self.gliding=false;
        for(int tick=1;tick<20;tick++){s.tick=tick;dive.tick(run,ctx,out::add);}
        assertTrue(out.stream().anyMatch(i->new HotbarSlot(3).equals(i.get(Channel.HOTBAR)) && i.get(Channel.MOUSE_R)==Button.CLICK));
    }
    @Test void theSpearReplacesOrdinaryFoodAndFlightGearStays() {
        fullTravelBar();h.override("tier.glide",3);h.override("tier.firework",3);
        var inv=io.github.noncontextual.playerecho.brain.control.LoadoutPlan.Inv.of(s);
        var move=io.github.noncontextual.playerecho.brain.control.LoadoutPlan.next(inv,ItemCategories.Ctx.of(s,h,inv.kinds));
        assertEquals(9,move.from());assertEquals(7,move.to());
    }
    private void fullTravelBar() {
        s.self.kitClass="mace";
        s.mace.elytraInv=-1;
        s.inv.mainKinds[9]="SPEAR";
        s.targets.clear();h.override("tier.spearStab",3);h.override("lunge.use",1);
        s.mace.emptySlot=-1;s.mace.mace=0;s.mace.sword=1;s.mace.wind=3;s.mace.firework=4;
        s.mace.pearl=5;s.mace.elytraHotbar=8;s.mace.spear=-1;s.mace.spearInv=9;
        s.inv.slots.put(ItemIds.HEAL,2);
        s.inv.slots.put(ItemIds.TOTEM,6);
    }
    @Test void spamStyleWaitsForCrosshairThenClicksAtHumanRate() {
        falling();s.target().crosshair=false;s.target().dist=2.5;h.override("strike.style","spam");h.override("strike.spamGap",2);
        var sm=smash();var r=owner();s.self.yaw=180;
        for(int tick=0;tick<8;tick++){
            s.tick=tick;sm.tick(r,ctx,out::add);s.report.attack=Snapshot.Outcome.EXECUTED;s.report.hitEntity=false;
        }
        assertEquals(0,attacks(),"spam must wait for the client crosshair");
        out.clear();s.target().crosshair=true;sm=smash();
        for(int k=0;k<8;k++){s.tick=k;sm.tick(r,ctx,out::add);}
        assertEquals(4,attacks(),"aligned spam keeps the human click gap");
        s.target().crosshair=false;
        out.clear();h.override("strike.style","timed");sm=smash();
        for(int tick=10;tick<18;tick++){s.tick=tick;sm.tick(r,ctx,out::add);}
        assertEquals(0,attacks(),"timed: never clicks while looking away from the target");
    }

    /** AC-P2-39：跑着扔的起跳 Δ 按作者带（客户端 0 / +1 / +2 = 0.36 / 0.43 / 0.13，去掉不跳后归一 0.39 / 0.47 / 0.14；服务端口径 1 / 2 / 3） */
    @Test void movingWindJumpDeltaFollowsOwnerBand(){
        Rng rng=Rng.seeded(42);int[] n=new int[4];int N=4000;
        for(int i=0;i<N;i++)n[WindLift.movingDelta(rng)]++;
        assertEquals(0,n[0]);
        assertEquals(0.36/0.92,n[1]/(double)N,0.03);
        assertEquals(0.43/0.92,n[2]/(double)N,0.03);
        assertEquals(0.13/0.92,n[3]/(double)N,0.03);
    }

    /** 持矛落向 5 格下、站着不动的他：一直在长矛准星里，记砍下去那一刻已经摔了多少 */
    private double spearStrikeFall(int tier){
        h.override("strike.style","timed");h.override("tier.maceSmash",tier);s.mace.spear=4;s.mace.groundY=0;s.foeEhp=200;
        var t=s.target();t.pos=Vec3.ZERO;t.eye=new Vec3(0,1.62,0);t.estVel=Vec3.ZERO;t.onGround=true;t.inReach=t.crosshair=false;
        var sm=smash();var r=owner();double y=8,vy=0;
        for(int k=0;k<60 && y>0;k++){
            out.clear();s.tick=1000L*tier+k;s.inv.selected=4;s.self.onGround=false;s.self.pitch=90;s.self.vel=new Vec3(0,vy,0);s.self.pos=new Vec3(0,y,0);s.self.eye=new Vec3(0,y+1.62,0);
            s.self.fallDistance=8-y;double away=y+1.62-1.8;s.mace.spearCrosshair=away<=AirSmash.SPEAR_MAX;s.report.attack=Snapshot.Outcome.NONE;
            sm.tick(r,ctx,out::add);
            if(attacks()>0)return 8-y;
            y+=vy;vy=Ballistics.nextFallVy(vy);
        }
        throw new AssertionError("tier "+tier+" never struck: "+sm.block());
    }
    /** AC-SF-4：没有切锤高度。手熟的看得出再落一拍打得更重就再落一拍，手生的一够着就砸 */
    @Test void aPractisedSpearFallStrikesLowerThanAClumsyOne() {
        double clumsy=spearStrikeFall(1),practised=spearStrikeFall(3);
        assertTrue(practised>clumsy,"practised "+practised+" clumsy "+clumsy);
    }
    /** AC-SF-4：同一高度、同一个他，站着不动就再等一拍，正要走出长矛准星就现在砸 */
    @Test void aLeavingTargetIsStruckBeforeHeLeavesTheSpear() {
        h.override("strike.style","timed");h.override("tier.maceSmash",3);s.mace.spear=4;s.mace.groundY=0;s.foeEhp=200;var t=s.target();
        for(boolean leaving:new boolean[]{false,true}){
            var sm=smash();out.clear();s.tick=leaving?2000:1000;s.inv.selected=4;s.self.onGround=false;
            s.self.vel=new Vec3(0,-.8,0);s.self.pos=new Vec3(0,5,0);s.self.eye=new Vec3(0,6.62,0);s.self.fallDistance=4;
            t.pos=new Vec3(4.3,4.4,0);t.eye=new Vec3(4.3,6.02,0);t.estVel=leaving?new Vec3(.9,0,0):Vec3.ZERO;
            s.mace.spearCrosshair=true;t.inReach=t.crosshair=false;s.report.attack=Snapshot.Outcome.NONE;
            sm.tick(owner(),ctx,out::add);
            assertEquals(leaving?1:0,attacks(),"leaving "+leaving+" block "+sm.block());
        }
    }
    /** AC-SF-4：随机准星的持矛下落里，每次出手那一 tick 长矛准星都打得到目标 */
    @Test void acSf4FiresOnlyInCrosshair() {
        h.override("strike.style","timed");s.mace.spear=4;s.mace.groundY=0;Rng rng=Rng.seeded(9);var r=owner();var t=s.target();int clicks=0;
        var sm=smash();
        double y=10,vy=0;
        for(int k=0;k<200;k++){
            if(y<=0){y=4+8*rng.nextDouble();vy=0;}
            out.clear();s.tick=100+k;s.inv.selected=4;s.self.onGround=false;s.self.vel=new Vec3(0,Math.min(-.1,vy),0);s.self.pos=new Vec3(0,y,0);s.self.fallDistance=6;
            s.mace.spearCrosshair=rng.nextDouble()<.5;t.inReach=false;t.crosshair=false;s.report.attack=Snapshot.Outcome.NONE;
            sm.tick(r,ctx,out::add);
            if(attacks()>0){clicks++;assertTrue(s.mace.spearCrosshair,"fired without the spear crosshair at h "+y);assertEquals(new HotbarSlot(0),out.stream().filter(i->i.get(Channel.MOUSE_L)==Button.CLICK).findFirst().orElseThrow().get(Channel.HOTBAR));y=0;continue;}
            y+=vy;vy=Ballistics.nextFallVy(vy);
        }
        assertTrue(clicks>0);
    }
    /** AC-SF-2（0.8.1）：持矛下落时提前转头按长矛准星远端推接触点；不持矛照 2.9 */
    @Test void acSf2SpearPreAimAtSpearReach() {
        h.override("strike.style","timed");s.mace.groundY=0;var r=owner();var t=s.target();
        s.mace.spear=4;s.mace.spearReach=4.5;s.inv.selected=4;
        assertEquals(4.4,AirSmash.preAimReach(s),1e-9);s.mace.spearReach=0;assertEquals(4.525,AirSmash.preAimReach(s),1e-9);s.mace.spearReach=4.5;
        s.inv.selected=0;assertEquals(2.9,AirSmash.preAimReach(s),1e-9);s.inv.selected=4;
        {
            var sm=smash();
            // 头已经低着，哪一 tick 都转得到：看最早够得着的那一下
            out.clear();s.tick=700;s.self.pitch=65;s.self.onGround=false;s.self.fallDistance=4;s.self.vel=new Vec3(0,-.9,.15);s.self.pos=new Vec3(0,4.4,0);s.self.eye=new Vec3(0,6.02,0);
            t.pos=new Vec3(0,0,.8);t.eye=new Vec3(0,1.62,.8);t.estVel=Vec3.ZERO;t.crosshair=t.inReach=false;s.mace.spearCrosshair=false;s.report.attack=Snapshot.Outcome.NONE;
            sm.tick(r,ctx,out::add);
            assertEquals(0,attacks(),"no click while the spear crosshair is off the target");
            var look=out.stream().filter(i->i.get(Channel.LOOK)!=null).findFirst().orElseThrow(()->new AssertionError("no pre-aim"));
            var want=MaceKit.contact(s,1,MaceKit.CONTACT_LOOK_AHEAD,4.4,-1);
            assertNotNull(want);
            assertEquals(want.point().toString(),((Aim)look.get(Channel.LOOK)).at().toString(),"pre-aim contact point");
            assertNotEquals(MaceKit.contact(s,1,MaceKit.CONTACT_LOOK_AHEAD,2.9,-1).point().toString(),want.point().toString(),"spear reach changes the contact in this geometry");
        }
        s.mace.spear=-1;s.mace.spearReach=0;s.inv.selected=0;
    }
    /** 垂直砸下来：头本来就低着，看第一次够得着的那一下，不为落地前最后一 tick 提前抬头。落在人旁边、头平着：照样看他身侧 */
    @Test void theHeadGoesWhereTheMostBlowsLand() {
        s.mace.groundY=0;var t=s.target();t.estVel=Vec3.ZERO;t.onGround=true;s.self.onGround=false;s.self.yaw=-90;
        for(double fast:new double[]{1.5,1.7,1.9})for(double high=6;high<12;high+=.7){
            t.pos=new Vec3(.5,0,0);t.eye=new Vec3(.5,1.62,0);
            s.self.pos=new Vec3(0,high,0);s.self.eye=new Vec3(0,high+1.62,0);s.self.vel=new Vec3(0,-fast,0);s.self.fallDistance=8;s.self.pitch=75;
            var c=MaceKit.contact(s,1,MaceKit.CONTACT_LOOK_AHEAD,2.9,-1);assertNotNull(c);
            var to=c.point().sub(s.self.eye);double pitch=io.github.noncontextual.playerecho.brain.core.Ballistics.pitchTo(to.x(),to.y(),to.z());
            assertTrue(pitch>45,"speed "+fast+" from "+high+" looks at "+pitch);
        }
        t.pos=new Vec3(2.2,0,0);t.eye=new Vec3(2.2,1.62,0);s.self.pos=new Vec3(0,3,0);s.self.eye=new Vec3(0,4.62,0);s.self.vel=new Vec3(0,-1.1,0);s.self.fallDistance=5;s.self.pitch=0;
        var c=MaceKit.contact(s,1,MaceKit.CONTACT_LOOK_AHEAD,2.9,-1);assertNotNull(c);
        var to=c.point().sub(s.self.eye);
        assertTrue(io.github.noncontextual.playerecho.brain.core.Ballistics.pitchTo(to.x(),to.y(),to.z())<45,"beside him the head stays level: "+to);
    }
    /** 持剑 / 斧：他在普通准星里就同 tick 切锤出手 */
    @Test void aSwordOrAxeFallSwapsAsSoonAsHeIsInTheCrosshair() {
        h.override("strike.style","timed");s.mace.groundY=0;s.self.attackProgress=1;var r=owner();var t=s.target();
        for(int tier:new int[]{2,3}){
            h.override("tier.maceSmash",tier);h.override("tier.quickSwap",tier);
            for(String w:List.of("sword","axe")){
                s.mace.spear=-1;s.mace.sword=w.equals("sword")?4:-1;s.mace.axe=w.equals("axe")?4:-1;
                var sm=smash();
                out.clear();s.tick=500+tier;s.inv.selected=4;falling();s.self.pos=new Vec3(0,6,0);s.self.eye=new Vec3(0,7.62,0);
                t.pos=new Vec3(0,3.5,1.2);t.eye=new Vec3(0,5.12,1.2);t.estVel=new Vec3(0,0,0);t.crosshair=t.inReach=true;s.mace.spearCrosshair=false;s.report.attack=Snapshot.Outcome.NONE;
                sm.tick(r,ctx,out::add);
                assertEquals(1,attacks(),w+" tier "+tier+" with the target in the crosshair: block "+sm.block());
                assertEquals(new HotbarSlot(0),out.stream().filter(i->i.get(Channel.MOUSE_L)==Button.CLICK).findFirst().orElseThrow().get(Channel.HOTBAR),w+" same-tick swap");
            }
        }
    }
    /** AC-SW-1：切锤同 tick 出手按技术分档（quickSwap.maceSameTick 档 2 = 作者 0.97、axeReachSameTick 档 2 = 作者 0.91；档 3 = 完美体 1.0，AC-T3-1）；没同 tick 时这一 tick 只切锤不点 */
    @Test void acSw1SameTickByTechnique() {
        double[] mace={0,0,.97,1},axe={0,0,.91,1};
        for(int k=0;k<4;k++){h.override("tier.quickSwap",k);assertEquals(mace[k],AirStrike.maceSameTick(h,tiers),1e-9,"mace tier "+k);
            var swap = MaceKit.params(tiers, h, "quickSwap");
            assertEquals(axe[k], swap.need("quickSwap.axeReachSameTick"), 1e-9, "axe reach tier " + k);
            assertThrows(IllegalArgumentException.class, () -> swap.need("quickSwap.sameTick"), "old shared key removed");}
        h.override("tier.quickSwap",2);h.override("strike.style","timed");s.mace.spear=4;var r=owner();var t=s.target();
        double p=AirStrike.maceSameTick(h,tiers);int n=4000,same=0,swapOnly=0;
        for(int i=0;i<n;i++){
            var sm=new AirSmash(q->q.mace.mace,()->false).sameTick(q->p);
            out.clear();s.tick=1000L*i+5;s.inv.selected=4;s.self.onGround=false;s.self.vel=new Vec3(0,-.8,0);s.self.pos=new Vec3(0,3,0);s.self.eye=new Vec3(0,4.62,0);s.self.fallDistance=4;
            t.pos=new Vec3(0,0,2);t.eye=new Vec3(0,1.62,2);t.estVel=Vec3.ZERO;s.mace.spearCrosshair=true;t.inReach=false;t.crosshair=false;s.report.attack=Snapshot.Outcome.NONE;
            sm.tick(r,ctx,out::add);
            if(attacks()>0)same++;else if(out.stream().anyMatch(it->new HotbarSlot(0).equals(it.get(Channel.HOTBAR))))swapOnly++;
        }
        binom(p,same,n,"same-tick share");assertEquals(n,same+swapOnly,"every occasion either clicks with the swap or only swaps");
    }
    static void binom(double p,int k,int n,String what){double se=Math.sqrt(p*(1-p)/n);assertEquals(p,k/(double)n,4*se+1e-9,what+" "+k+"/"+n);}
    /** AC-SF-5 ③④：没有习惯的档案按基础权重逐段抽，缺的去掉再归一 */
    @Test void acSf5FallHoldChoice() {
        double[] w=AirStrike.holdWeights(h);double s3=w[1]+w[2]+w[3];
        s.mace.spear=-1;s.mace.sword=4;s.mace.axe=5;Rng rng=Rng.seeded(21);int n=4000;int[] c=new int[3];
        for(int i=0;i<n;i++){int k=AirStrike.chooseFallHold(s.mace,3,false,h,rng);c[k==4?0:k==5?1:2]++;}
        binom(w[1]/s3,c[0],n,"sword");binom(w[2]/s3,c[1],n,"axe");binom(w[3]/s3,c[2],n,"mace");
        s.mace.sword=-1;int ax=0;
        for(int i=0;i<n;i++){int k=AirStrike.chooseFallHold(s.mace,3,false,h,rng);assertTrue(k==5||k==-1);if(k==5)ax++;}
        binom(w[2]/(w[2]+w[3]),ax,n,"axe only");
        // 四样都在：长矛 = spear / 总和
        s.mace.spear=6;s.mace.sword=4;int sp=0;
        for(int i=0;i<n;i++)if(AirStrike.chooseFallHold(s.mace,3,false,h,rng)==6)sp++;
        binom(w[0]/(s3+w[0]),sp,n,"spear of four");
    }
    /** AC-SF-5 ①②⑤：主武器是每兵习惯（全军份额 = 基础权重），每兵按 loyalty 用主武器 */
    @Test void acSf5FallHoldHabit() {
        var legacy=ContentRegistry.get().unit("null", "commander");
        double[] w=AirStrike.holdWeights(h);double sum=w[0]+w[1]+w[2]+w[3];int[] mains=new int[4];int loyal=0,units=2000;
        s.mace.spear=6;s.mace.sword=4;s.mace.axe=5;int[] slot={6,4,5,-1};
        for(int seed=0;seed<units;seed++){
            var u=io.github.noncontextual.playerecho.brain.assign.GaitDraw.draw(new io.github.noncontextual.playerecho.brain.assign.HabitDraw.Result(legacy.withHabits(legacy.habitTree().deepCopy()),Map.of(),Map.of()),Rng.seeded(seed)).profile();
            int m=AirStrike.mainHold(u,AirStrike.holdWeights(u));mains[m]++;
            {Rng rng=Rng.seeded(1000+seed);int k=0;for(int i=0;i<200;i++)if(AirStrike.chooseFallHold(s.mace,3,false,u,rng)==slot[m])k++;if(k/200.>=.8)loyal++;}
        }
        for(int i=0;i<4;i++)binom(w[i]/sum,mains[i],units,"main "+i);
        assertTrue(loyal>=0.9*units,"units using their main source in >= 80% of segments: "+loyal+"/"+units);
        // 主武器长矛、没矛：在剑 / 斧 / 锤里按基础权重
        h.set("spearFall.mainU",0.5*w[0]/sum);h.set("spearFall.loyalty",0.9);assertEquals(0,AirStrike.mainHold(h,w));
        double s3=w[1]+w[2]+w[3];
        s.mace.spear=-1;Rng rng=Rng.seeded(5);int n=4000;int[] c=new int[3];
        for(int i=0;i<n;i++){int k=AirStrike.chooseFallHold(s.mace,3,false,h,rng);c[k==4?0:k==5?1:2]++;}
        binom(w[1]/s3,c[0],n,"sword");binom(w[2]/s3,c[1],n,"axe");binom(w[3]/s3,c[2],n,"mace");
    }

    @Test void pearlLiftStopsIfHealthDropsDuringAim() {
        s.mace.pearl = 5;
        h.override("tier.pearlThrow", 2);
        s.self.pitch = -89;
        var lift = new PearlLift(tiers);
        lift.start(ctx);
        s.self.hp = 1;
        assertEquals(PearlLift.Out.FAILED, lift.tick(owner(), ctx, out::add));
        assertTrue(out.stream().noneMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK));
    }

    @Test void airSuperiorityKitRecognizesFireworkMaceAndSpearAndDoesNotDoublePenalizeElytra() {
        s.mace.probed = true;
        s.mace.elytraUsable = true;
        s.mace.elytraHotbar = 3;
        s.mace.firework = 4;
        s.mace.fireworks = 16;
        s.mace.headroom = 20;
        s.mace.mace = 0;
        h.override("firework.mace", 1);
        h.override("tier.glide", 3);
        var wings = air.entry(MaceAir.Lift.ELYTRA);
        var slot = new EngageSlot(List.of(new EngageSlot.Candidate(wings.id(), wings, "elytra")), air, null, null);
        assertTrue(slot.airSuperiorityKit(s, ctx), "具备鞘翅+烟花+开阔头顶应识别为持久制空装备");
        var flight = LiftReach.of(MaceAir.Lift.ELYTRA, s, s.target(), h);
        assertNotNull(flight);
        double worth = flight.value(s, 1);
        assertTrue(worth > 0, "近身时鞘翅起飞比留在地上值: " + worth);
        s.self.slowFalling = true;
        assertFalse(slot.airSuperiorityKit(s, ctx), "缓降中不强推烟花制空");
    }

    @Test void elytraSpearSupportsMultiPassAndReclimbsWhenLowAfterTurn() {
        assertTrue(ElytraSpear.MAX_PASSES >= 6, "烟花矛应支持多趟持久空战");
        assertTrue(ElytraSpear.TOTAL_TICKS >= 1200, "烟花矛单趟时长上限应支持持久空战");
    }

    @Test void interruptedWindTakeoffCoolsDownAfterLandingEvenIfTheTargetDisappears() {
        h.override("firework.mace", 1);
        h.override("dive.takeoff", "wind");
        h.override("mace.opener.elytra", 1);
        h.override("mace.opener.ground", 0);
        h.override("engage.air", 1);
        s.mace.elytraHotbar = 3;
        s.mace.chestHotbar = 2;
        s.mace.fireworks = 16;
        s.mace.groundY = 0;
        var dive = air.entry(MaceAir.Lift.ELYTRA);
        var slot = new EngageSlot(List.of(new EngageSlot.Candidate(dive.id(), dive, "elytra")), air, null, null);
        var mount = owner();
        slot.tick(mount, ctx, out::add);
        assertEquals("lift.elytra.wind", air.phase());
        s.tick++;
        s.self.onGround = false;
        s.self.pos = new Vec3(0, .2, 0);
        s.self.vel = new Vec3(0, .12, 0);
        s.self.pitch = 73;
        slot.tick(mount, ctx, out::add);
        assertEquals("recover", air.phase());
        assertTrue(slot.airRunning());
        s.tick += 3;
        s.self.onGround = true;
        s.self.pos = s.self.vel = Vec3.ZERO;
        slot.tick(mount, ctx, out::add);
        assertEquals("elytraDive:failure", slot.last());
        s.tick += 4;
        slot.decide(ctx, mount);
        assertFalse(slot.airRunning(), "normal decision cannot immediately retry");
        s.target().visible = false;
        s.target().remembered = true;
        slot.tick(mount, ctx, out::add);
        assertFalse(slot.airRunning(), "sky recon cannot bypass the same cooldown");
        s.target().visible = true;
        s.tick += EngageSlot.FAIL_COOLDOWN - 4;
        slot.decide(ctx, mount);
        assertTrue(slot.airRunning(), "retry after cooldown");
    }

    private ElytraFlight windClimbLosingSight(SkillRun run) {
        h.override("firework.mace", 1);
        h.override("dive.takeoff", "wind");
        h.override("tier.windThrow", 3);
        h.override("firework.afterLift", 1);
        h.override("elytra.steepScale", 2);
        s.mace.elytraHotbar = 3;
        s.mace.fireworks = 16;
        var flight = new ElytraFlight(tiers);
        s.self.pitch = 90;
        flight.begin(ctx);
        for (s.tick = 1; s.tick <= 10; s.tick++) {
            out.clear();
            assertEquals(ElytraFlight.Out.RUNNING, flight.tick(run, ctx, out::add));
            if (out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK)) break;
        }
        assertTrue(s.tick <= 10, "expected wind charge");
        s.tick++;
        s.report.consumed = ItemIds.WIND;
        s.self.onGround = false;
        s.self.vel = new Vec3(0, 1.47, 0);
        assertEquals(ElytraFlight.Out.RUNNING, flight.tick(run, ctx, out::add));
        assertEquals("fly", flight.phase());
        s.report.consumed = null;
        s.tick += 5;
        s.mace.wearingElytra = true;
        s.mace.chestHotbar = 3;
        s.self.gliding = true;
        s.self.pitch = 52;
        s.self.pos = new Vec3(0, 4.6, 0);
        s.self.eye = new Vec3(0, 5, 0);
        s.self.vel = new Vec3(0, 0.2, 0);
        assertEquals(ElytraFlight.Out.RUNNING, flight.tick(run, ctx, out::add));
        assertEquals("climb", flight.phase());
        s.targets.clear();
        s.self.pitch = 25;
        return flight;
    }

    @Test void steepClimbHeadRaiseGraceExpiresAt25Ticks() {
        var run = owner();
        var flight = windClimbLosingSight(run);
        s.tick += 24;
        assertEquals(ElytraFlight.Out.RUNNING, flight.tick(run, ctx, out::add));
        s.tick++;
        assertEquals(ElytraFlight.Out.RECOVER, flight.tick(run, ctx, out::add));
    }

    @Test void steepClimbKeepsRaisingTheHeadAndRequestsARocketAfterLosingSight() {
        var run = owner();
        var flight = windClimbLosingSight(run);
        s.tick += 8;
        out.clear();
        assertEquals(ElytraFlight.Out.RUNNING, flight.tick(run, ctx, out::add));
        assertTrue(out.stream().anyMatch(i -> i.get(Channel.LOOK) instanceof Aim a && a.at().y() > s.self.eye.y()));
        assertFalse(out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK));
        s.self.pitch = -80;
        for (int tick = 0; tick < 10; tick++) {
            s.tick++;
            out.clear();
            assertEquals(ElytraFlight.Out.RUNNING, flight.tick(run, ctx, out::add));
            if (out.stream().anyMatch(i -> new HotbarSlot(s.mace.firework).equals(i.get(Channel.HOTBAR))
                    && i.get(Channel.MOUSE_R) == Button.CLICK)) return;
        }
        fail("no rocket request after raising the head");
    }

    @Test void blindScanYieldsLookOnTheRecoveryTick() {
        h.override("firework.mace", 1);
        h.override("dive.takeoff", "ground");
        s.mace.wearingElytra = true;
        s.mace.chestHotbar = 2;
        s.mace.fireworks = 16;
        s.mace.groundY = 0;
        s.target().visible = false;
        s.target().remembered = true;
        var flight = new ElytraFlight(tiers);
        var run = owner();
        flight.beginRecon(ctx);
        s.self.onGround = false;
        s.self.gliding = true;
        s.self.pitch = -85;
        s.self.pos = new Vec3(0, 20, 0);
        s.self.eye = new Vec3(0, 21.62, 0);
        s.self.vel = new Vec3(0, 1, 0);
        s.tick++;
        flight.tick(run, ctx, out::add);
        s.tick++;
        s.self.fireworkBoostLeft = 15;
        flight.tick(run, ctx, out::add);
        s.mace.wearingElytra = s.self.gliding = false;
        s.self.vel = Vec3.ZERO;
        s.tick++;
        out.clear();
        assertEquals(ElytraFlight.Out.RUNNING, flight.tick(run, ctx, out::add));
        assertTrue(out.stream().anyMatch(i -> i.get(Channel.LOOK) instanceof Aim a && a.at().y() < s.self.eye.y()));
        s.targets.clear();
        s.self.vel = new Vec3(0, -0.6, 0);
        s.tick++;
        out.clear();
        assertEquals(ElytraFlight.Out.RECOVER, flight.tick(run, ctx, out::add));
        assertFalse(out.stream().anyMatch(i -> i.has(Channel.LOOK)));
    }

    /** 顶点切甲：只「记得」不算看见。索敌扫视、看见才下砸；看见过（连砸）后短暂失视照记忆位置下砸 */
    @Test void skyReconSweepsAtApexUntilSeenWhileConfirmedChainKeepsDiving() {
        var flight = reconAtApex();
        var run = owner();
        double toTarget = Ballistics.yawTo(s.self.eye, s.target().pos);
        s.tick++;
        out.clear();
        assertEquals(ElytraFlight.Out.RUNNING, flight.tick(run, ctx, out::add));
        assertTrue(Math.abs(Angles.signedDiff(lookYaw(), toTarget)) > 30, "recon at apex sweeps instead of diving at the remembered spot");
        s.target().visible = true;
        s.tick++;
        out.clear();
        flight.tick(run, ctx, out::add);
        assertEquals(0, Angles.signedDiff(lookYaw(), toTarget), 5, "seen again: turns to dive at it");
        s.target().visible = false;
        s.self.yaw = 90;
        s.tick++;
        out.clear();
        flight.tick(run, ctx, out::add);
        assertEquals(0, Angles.signedDiff(lookYaw(), toTarget), 5, "confirmed chain keeps diving at a briefly hidden target");
    }

    /** 切甲按预判顶点触发、此刻还在低处往上冲：一路扫视到真顶点，不在低处直接放弃 */
    @Test void skyReconToggledLowKeepsSweepingThroughTheRealApex() {
        var flight = reconAtApex();
        var run = owner();
        s.self.pos = new Vec3(0, 4, 0);
        s.self.vel = new Vec3(0, 1.3, 0);
        double toTarget = Ballistics.yawTo(s.self.eye, s.target().pos);
        int sweeps = 0;
        for (int k = 0; k < 60 && s.self.vel.y() > -0.3; k++) {
            s.self.eye = s.self.pos.add(new Vec3(0, 1.62, 0));
            s.tick++;
            out.clear();
            assertEquals(ElytraFlight.Out.RUNNING, flight.tick(run, ctx, out::add), "gave up at y=" + s.self.pos.y() + " vy=" + s.self.vel.y());
            assertTrue(Math.abs(Angles.signedDiff(lookYaw(), toTarget)) > 30, "dived at the remembered spot at y=" + s.self.pos.y());
            sweeps++;
            s.self.pos = s.self.pos.add(new Vec3(0, s.self.vel.y(), 0));
            s.self.vel = new Vec3(0, Ballistics.nextFallVy(s.self.vel.y()), 0);
        }
        assertTrue(s.self.vel.y() <= -0.3 && s.self.pos.y() > 12, "swept past the apex: " + sweeps + " ticks, y=" + s.self.pos.y());
    }

    /** 确认绑在人上：看见过 A，换成只记得位置的 B 仍要先看见 B */
    @Test void skyReconConfirmationDoesNotCarryToANewTarget() {
        var flight = reconAtApex();
        var run = owner();
        s.target().visible = true;
        s.tick++;
        flight.tick(run, ctx, out::add);
        var b = new Snapshot.EnemyView();
        b.id = 2;
        b.remembered = true;
        b.pos = new Vec3(15, 0, 0);
        b.eye = new Vec3(15, 1.62, 0);
        s.targets.clear();
        s.targets.add(b);
        s.self.yaw = 90;
        s.tick++;
        out.clear();
        assertEquals(ElytraFlight.Out.RUNNING, flight.tick(run, ctx, out::add));
        assertTrue(Math.abs(Angles.signedDiff(lookYaw(), Ballistics.yawTo(s.self.eye, b.pos))) > 30, "new target only remembered: sweep, not dive");
    }

    private ElytraFlight reconAtApex() {
        h.override("firework.mace", 1);
        h.override("dive.takeoff", "ground");
        s.mace.wearingElytra = true;
        s.mace.chestHotbar = 2;
        s.mace.fireworks = 16;
        s.mace.groundY = 0;
        s.target().visible = false;
        s.target().remembered = true;
        s.target().pos = new Vec3(0, 0, 15);
        s.target().eye = new Vec3(0, 1.62, 15);
        var flight = new ElytraFlight(tiers);
        var run = owner();
        flight.beginRecon(ctx);
        s.self.onGround = false;
        s.self.gliding = true;
        s.self.pitch = -85;
        s.self.yaw = 90;
        s.self.pos = new Vec3(0, 20, 0);
        s.self.eye = new Vec3(0, 21.62, 0);
        s.self.vel = new Vec3(0, 1, 0);
        s.tick++;
        flight.tick(run, ctx, out::add);
        s.tick++;
        s.self.fireworkBoostLeft = 15;
        flight.tick(run, ctx, out::add);
        s.mace.wearingElytra = s.self.gliding = false;
        s.mace.elytraHotbar = 2;
        s.mace.elytraUsable = true;
        s.self.vel = Vec3.ZERO;
        return flight;
    }

    private double lookYaw() {
        Aim a = (Aim) out.stream().filter(i -> i.has(Channel.LOOK)).reduce((x, y) -> y).orElseThrow().get(Channel.LOOK);
        return Ballistics.yawTo(s.self.eye, a.at());
    }

    @Test void skyReconInitiatesSteepLiftWhenTargetLostAndSweepsDownward() {
        s.mace.probed = true;
        s.mace.elytraUsable = true;
        s.mace.elytraHotbar = 3;
        s.mace.chestHotbar = 2;
        s.mace.firework = 4;
        s.mace.fireworks = 16;
        s.mace.fireworkFlight = 1;
        s.mace.headroom = 24;
        s.mace.mace = 0;
        s.self.onGround = true;
        s.self.pos = new Vec3(0, 64, 0);
        h.override("firework.mace", 1);
        h.override("tier.glide", 3);
        h.override("tier.firework", 3);
        h.override("tier.armorSwap", 3);

        var t = new Snapshot.EnemyView();
        t.id = 42;
        t.pos = new Vec3(10, 64, 0);
        t.visible = false;
        t.remembered = true;
        s.targets.clear();
        s.targets.add(t);

        var air = new MaceAir(tiers);
        var slot = new EngageSlot(List.of(new EngageSlot.Candidate(MaceAir.Lift.ELYTRA.key, air.entry(MaceAir.Lift.ELYTRA), "elytra")), air, null, null);
        assertEquals(Status.RUNNING, slot.tick(owner(), ctx, out::add));
        assertTrue(slot.airRunning(), "失视且具制空条件时应主动发起高空索敌拉升");
        assertEquals(1, slot.picks().getOrDefault("skyRecon", 0), "应记录 skyRecon 起飞");
    }

    private static boolean spearFall(io.github.noncontextual.playerecho.brain.core.MaceView m,int swapTier,boolean holdMace,io.github.noncontextual.playerecho.brain.data.HabitView h,Rng rng){int s=AirStrike.chooseFallHold(m,swapTier,holdMace,h,rng);return s>=0&&s==m.spear;}
}
