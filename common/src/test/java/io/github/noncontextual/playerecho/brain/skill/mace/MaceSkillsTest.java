package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.*;
import io.github.noncontextual.playerecho.brain.skill.*;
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
        h.override("tier.maceSmash",3);h.override("tier.quickSwap",3);h.override("mace.minFall",1.51);h.override("mace.swapLead","alwaysHeld");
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
    /** AC-P2-53：档 3 竖直珍珠要视角停稳（误差 ≤ 0.5° 且上一 tick 起变化 < 0.3°）才扔，扔那一 tick 的视线停在当前视角；档 2 误差 3° 照扔 */
    @Test void acP2_53_tier3PearlWaitsForSettledView() {
        s.mace.pearl=5;s.self.onGround=true;s.self.usingItem=false;s.self.ownPearls=0;var r=owner();
        java.util.function.Predicate<Intent> rclick=i->i.get(Channel.MOUSE_R)==Button.CLICK;
        h.override("tier.pearlThrow",3);
        var lift=new PearlLift(tiers);s.tick=100;s.self.yaw=0;s.self.pitch=-88;lift.start(ctx,false);
        // 第 1 tick：误差 ≈ 1.5°（没到门），第 2 tick：误差 0.4° 但视角刚变了 1.1° → 不扔；第 3 tick：停住 → 扔
        out.clear();s.tick=101;lift.tick(r,ctx,out::add);assertEquals(0,out.stream().filter(rclick).count(),"tier 3 threw while 1.5 deg off");
        out.clear();s.tick=102;s.self.pitch=-89.1f;lift.tick(r,ctx,out::add);
        double target=-89.5;
        boolean close=Math.abs(s.self.pitch-target)<=0.5;
        assertEquals(0,out.stream().filter(rclick).count(),"tier 3 threw while the view was still moving (close "+close+")");
        out.clear();s.tick=103;lift.tick(r,ctx,out::add);
        // 目标俯仰带随机偏移（≥ −89.5）：停在 −89.1 时误差是否 ≤ 0.5 取决于抽签；循环停稳直到扔出，最多 5 tick
        for(int k=0;k<5 && out.stream().noneMatch(rclick);k++){s.self.pitch=Math.min(-89.0f,s.self.pitch);out.clear();s.tick++;lift.tick(r,ctx,out::add);}
        var thrown=out.stream().filter(rclick).findFirst();
        assertTrue(thrown.isPresent(),"tier 3 never threw once the view was still");
        {
            var look=out.stream().filter(i->i.get(Channel.LOOK)!=null).findFirst().orElseThrow();
            Aim a=(Aim)look.get(Channel.LOOK);
            Vec3 d=a.at().sub(s.self.eye);
            double pitch=Ballistics.pitchTo(d.x(),d.y(),d.z());
            assertEquals(s.self.pitch,pitch,0.05,"the throw tick keeps the current view");
        }
        // 档 2：误差 3° 也扔
        h.override("tier.pearlThrow",2);
        var l2=new PearlLift(tiers);s.tick=200;s.self.pitch=-86.5f;l2.start(ctx,false);
        out.clear();s.tick=201;l2.tick(r,ctx,out::add);
        assertEquals(1,out.stream().filter(rclick).count(),"tier 2 keeps the 4 deg gate");
        s.mace.pearl=-1;
    }
    /** AC-P2-48：自己的珍珠还在飞时不起珍珠风弹拉升 */
    @Test void pearlLiftWaitsForOwnPearl() {
        s.mace.pearl=5;
        assertTrue(PearlLift.available(s,false));
        s.self.ownPearls=1;
        assertFalse(PearlLift.available(s,false));assertFalse(PearlLift.available(s,true));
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
        falling();s.tick=100;strike.begin(ctx,0,glide,glide);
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
    /** mace063 #2：档 3 风爆弹起一定接着砸（chain.use 再小也接），弹起那段不判"够不着"；0.6.1 按 chain.use 抽签放弃 */
    @Test void tierThreeAlwaysChainsAfterWindBurst() {
        h.override("chain.use",0.01);
        falling();var strike=new AirStrike(tiers);strike.begin(ctx,0);var r=owner();
        strike.tick(r,ctx,out::add);
        s.tick=1;s.report.attack=Snapshot.Outcome.EXECUTED;s.report.hitEntity=true;s.report.hitId=1;
        s.self.vel=new Vec3(0,1,0);
        assertEquals(AirStrike.Result.RUNNING,strike.tick(r,ctx,out::add));
        // 被弹到 8 格高、目标在 7 格外：照样瞄着往下砸
        s.tick=2;s.report.hitEntity=false;s.report.attack=Snapshot.Outcome.NONE;s.self.vel=new Vec3(0,-.6,0);s.self.pos=new Vec3(0,8,0);s.self.eye=new Vec3(0,9.62,0);s.target().dist=8;s.target().inReach=false;
        for(int k=0;k<6;k++){s.tick=2+k;assertEquals(AirStrike.Result.RUNNING,strike.tick(r,ctx,out::add),"tick "+k);}
        assertEquals(0.25,AirStrike.chainChance(1,0),1e-9);assertEquals(0,AirStrike.chainChance(0,3),1e-9);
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
    /** AC-CHAIN-1：连砸中血低于门槛不再出锤，除非不砸就摔死；满血照砸 */
    @Test void lowHpChainStopsSmashing() {
        h.override("windJump.minHp",14);h.override("chain.use",1);
        falling();s.mace.groundY=s.self.pos.y()-2;var sm=smash();var r=owner();
        s.tick=0;sm.tick(r,ctx,out::add);assertEquals(1,attacks());
        s.tick=1;s.report.attack=Snapshot.Outcome.EXECUTED;s.report.hitEntity=true;s.report.hitId=1;sm.tick(r,ctx,out::add);
        s.report.attack=Snapshot.Outcome.NONE;s.report.hitEntity=false;
        s.self.hp=6;out.clear();
        for(int k=10;k<20;k++){s.tick=k;sm.tick(r,ctx,out::add);}
        assertEquals(0,attacks(),"low hp chain smash");
        assertEquals(AirSmash.Block.LOW_HP,sm.block());
        s.self.fallDistance=20;
        for(int k=20;k<25;k++){s.tick=k;sm.tick(r,ctx,out::add);}
        assertTrue(attacks()>=1,"lethal landing must still smash");
        out.clear();s.self.fallDistance=5;s.self.hp=20;
        for(int k=30;k<35;k++){s.tick=k;sm.tick(r,ctx,out::add);}
        assertTrue(attacks()>=1,"full hp chains");
    }
    /** 残血被风爆弹起：交给调用方空中逃生，不接着砸 */
    @Test void lowHpBounceAsksForEscape() {
        h.override("chain.use",1);h.override("windJump.minHp",14);
        falling();var strike=new AirStrike(tiers);strike.begin(ctx,0);var r=owner();
        strike.tick(r,ctx,out::add);
        s.tick=1;s.report.attack=Snapshot.Outcome.EXECUTED;s.report.hitEntity=true;s.report.hitId=1;s.self.hp=6;
        s.self.vel=new Vec3(0,1,0);
        assertEquals(AirStrike.Result.ESCAPE,strike.tick(r,ctx,out::add));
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
        // R7-2（作者 11-06「血量低可以起飞回血啊」）：起飞没有血量门，残血飞不飞由需要层定；原断言「hp 10 < windJump.minHp 14 不 ready」按裁决反过来
        h.override("windJump.minHp",14);s.self.hp=10;assertTrue(wind.ready(ctx),"low hp still takes off");assertTrue(dive.ready(ctx),"low hp still takes off");s.self.hp=20;
    }
    @Test void pearlWindKitAndAtomGates() {
        var vertical=air.entry(MaceAir.Lift.PEARL);var angled=air.entry(MaceAir.Lift.PEARL_ANGLED);
        s.mace.pearl=5;h.override("windJump.minHp",8);h.override("tier.pearlThrow",0);
        assertTrue(vertical.ready(ctx));assertFalse(angled.ready(ctx));
        h.override("tier.pearlThrow",1);assertTrue(angled.ready(ctx));
        s.mace.wind=-1;assertFalse(vertical.ready(ctx));s.mace.wind=6;
        s.mace.pearl=-1;assertFalse(angled.ready(ctx));s.mace.pearl=5;
        // R7-2：没有起飞血量门，只挡珍珠落地伤害当场摔死（无保护 5 点）
        h.override("windJump.minHp",14);s.self.hp=6;assertTrue(vertical.ready(ctx),"low hp, the pearl does not kill");
        s.self.hp=5;assertFalse(vertical.ready(ctx),"the pearl landing would kill");assertFalse(angled.ready(ctx));s.self.hp=20;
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
        h.override("tier.axeBreak",3);h.override("stunSlam.use",1);h.override("knows.reachSwap",0);h.override("reachSwap.use",0);
        var strike=new AirStrike(tiers);strike.begin(ctx,0);strike.tick(owner(),ctx,out::add);
        assertFalse(out.stream().anyMatch(i->new HotbarSlot(4).equals(i.get(Channel.HOTBAR))));
        out.clear();h.override("reachSwap.use",1);strike.begin(ctx,0);strike.tick(owner(),ctx,out::add);
        assertTrue(out.stream().anyMatch(i->new HotbarSlot(4).equals(i.get(Channel.HOTBAR))));
        out.clear();h.override("tier.quickSwap",1);strike.begin(ctx,0);strike.tick(owner(),ctx,out::add);
        assertFalse(out.stream().anyMatch(i->new HotbarSlot(4).equals(i.get(Channel.HOTBAR))));
    }
    @Test void attributeSwapUsesOtherActualMaceAndNeedsTierTwo() {
        falling();s.mace.maceBreach=8;s.inv.selected=0;h.override("attrSwap.use",1);
        var strike=new AirStrike(tiers);strike.begin(ctx,0);
        assertEquals(8,strike.strikeMace(s));
        s.inv.selected=8;strike.begin(ctx,0);assertEquals(0,strike.strikeMace(s));
        s.inv.selected=0;h.override("tier.quickSwap",1);strike.begin(ctx,0);assertEquals(0,strike.strikeMace(s));
    }
    /** R6-7：破甲锤只在背包主区也可行（hotbar_v2 §1）；用时先取上快捷栏（作者 11-06「要用时当场拿 1 tick」，空中同样），取到后命中那下切过去，一段只取一次 */
    @Test void attributeSwapFetchesABreachMaceFromThePack() {
        falling();h.override("attrSwap.use",1);h.override("stunSlam.use",0);
        s.mace.maceBreach=-1;s.mace.maceBreachInv=10;s.inv.mainKinds[0]="MACE";s.inv.mainKinds[10]="MACE";s.inv.selected=0;
        var strike=new AirStrike(tiers);strike.begin(ctx,0);
        assertEquals(0,strike.strikeMace(s),"not on the hotbar yet: main mace");
        s.tick=1;strike.tick(owner(),ctx,out::add);
        var fetch=out.stream().map(i->i.get(Channel.HOTBAR)).filter(o->o instanceof InvTxn).map(o->(InvTxn)o).findFirst().orElseThrow();
        assertEquals(List.of(InvOp.swapPlayer(10,3)),fetch.clicks(),"pack slot 10 -> first empty hotbar slot (fixture emptySlot=3)");
        fetch.finish(AtomResult.DONE);
        s.mace.maceBreach=3;s.mace.maceBreachInv=-1;
        out.clear();s.tick=2;strike.tick(owner(),ctx,out::add);
        assertFalse(out.stream().anyMatch(i->i.get(Channel.HOTBAR) instanceof InvTxn),"fetched once");
        assertEquals(3,strike.strikeMace(s));
        s.mace.maceBreach=-1;s.mace.maceBreachInv=10;h.override("tier.quickSwap",1);strike.begin(ctx,0);
        out.clear();s.tick=3;strike.tick(owner(),ctx,out::add);
        assertFalse(out.stream().anyMatch(i->i.get(Channel.HOTBAR) instanceof InvTxn),"quickSwap < 2: no attribute swap, nothing fetched");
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
    @Test void elytraShieldChainNeedsRealRocketAndEveryTierThree() {
        // 快捷栏有矛：空中破盾的主路（没矛时档 2 只按三成用，StunSlam）；目标贴脸，不先切矛
        falling();s.mace.axe=1;s.mace.spear=4;s.target().raising=true;s.target().raiseTicks=100;s.target().headYaw=180;
        h.override("stunSlam.use",1);h.override("elytraStun.use",1);h.override("tier.axeBreak",3);
        var strike=new AirStrike(tiers);strike.begin(ctx,0,true,false);strike.tick(owner(),ctx,out::add);
        assertFalse(out.stream().anyMatch(i->new HotbarSlot(1).equals(i.get(Channel.HOTBAR)) && i.get(Channel.MOUSE_L)==Button.CLICK));
        for(String atom:List.of("glide","firework","quickSwap","axeBreak")){
            out.clear();h.override("tier."+atom,2);strike.begin(ctx,0,true,true);strike.tick(owner(),ctx,out::add);
            assertFalse(out.stream().anyMatch(i->new HotbarSlot(1).equals(i.get(Channel.HOTBAR)) && i.get(Channel.MOUSE_L)==Button.CLICK),atom);
            h.override("tier."+atom,3);
        }
        out.clear();strike.begin(ctx,0,true,true);strike.tick(owner(),ctx,out::add);
        assertTrue(out.stream().anyMatch(i->new HotbarSlot(1).equals(i.get(Channel.HOTBAR)) && i.get(Channel.MOUSE_L)==Button.CLICK));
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
        h.override("firework.mace",0);h.override("diveRedive.use",1);h.override("tier.maceSmash",2);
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
        h.override("stunSlam.use",1);h.override("tier.axeBreak",3);
        var strike=new AirStrike(tiers);strike.begin(ctx,0);strike.tick(owner(),ctx,out::add);
        assertFalse(out.stream().anyMatch(i->new HotbarSlot(1).equals(i.get(Channel.HOTBAR)) && i.get(Channel.MOUSE_L)==Button.CLICK));
        out.clear();s.target().raiseTicks=100;h.override("tier.axeBreak",1);strike.begin(ctx,0);strike.tick(owner(),ctx,out::add);
        assertFalse(out.stream().anyMatch(i->new HotbarSlot(1).equals(i.get(Channel.HOTBAR)) && i.get(Channel.MOUSE_L)==Button.CLICK));
        out.clear();h.override("tier.axeBreak",3);strike.begin(ctx,0);strike.tick(owner(),ctx,out::add);
        assertTrue(out.stream().anyMatch(i->new HotbarSlot(1).equals(i.get(Channel.HOTBAR)) && i.get(Channel.MOUSE_L)==Button.CLICK));
        out.clear();s.tick=10;s.target().allyInCrosshair=true;strike.tick(owner(),ctx,out::add);assertEquals(0,attacks());
        s.target().allyInCrosshair=false;s.target().visible=false;strike.tick(owner(),ctx,out::add);assertEquals(0,attacks());
    }
    @Test void cancelledGlideCleansUpWithChestplateUse() {
        falling();s.self.pos=new Vec3(0,20,0);s.mace.groundY=0;s.self.gliding=true;
        s.mace.wearingElytra=true;s.mace.chestHotbar=3;s.mace.elytraHotbar=-1;
        var dive=air;var run=air.beginFromGlide(air.entry(MaceAir.Lift.ELYTRA),ctx);dive.cancel();dive.tick(run,ctx,out::add);
        s.self.onGround=true;s.self.gliding=false;
        for(int tick=1;tick<20;tick++){s.tick=tick;dive.tick(run,ctx,out::add);}
        assertTrue(out.stream().anyMatch(i->new HotbarSlot(3).equals(i.get(Channel.HOTBAR)) && i.get(Channel.MOUSE_R)==Button.CLICK));
    }
    @Test void loadoutWaitsForChestRestoration() {
        s.mace.wearingElytra=true;s.mace.chestHotbar=4;s.mace.spear=-1;s.mace.spearInv=11;
        h.override("tier.spearStab",3);h.override("lunge.use",1);s.targets.clear();
        var loadout=new io.github.noncontextual.playerecho.brain.skill.sustain.Loadout();loadout.tick(owner(),ctx,out::add);
        assertFalse(loadout.active());assertTrue(out.isEmpty());
        s.mace.wearingElytra=false;loadout.tick(owner(),ctx,out::add);assertTrue(loadout.active());
    }
    @Test void spearPreparationKeepsRestockedRocketsAndTheBackpackSlot() {
        fullTravelBar();var loadout=new io.github.noncontextual.playerecho.brain.skill.sustain.Loadout();loadout.tick(owner(),ctx,out::add);
        assertTrue(loadout.active());s.descend.screenOpen=true;
        for(int tick=1;tick<=2;tick++){s.tick=tick;loadout.tick(owner(),ctx,out::add);}
        // S2-6：点击在背包事务里（invTxn），断言事务的点击
        assertTrue(out.stream().anyMatch(i->i.get(Channel.HOTBAR) instanceof InvTxn t && t.clicks().contains(InvOp.pickup(43))),"stage the spear over ordinary food, retaining flight gear");
        assertFalse(out.stream().anyMatch(i->i.get(Channel.HOTBAR) instanceof InvTxn t && (t.clicks().contains(InvOp.pickup(40)) || t.clicks().contains(InvOp.pickup(44)))));
    }
    @Test void loadoutWaitsForAnotherInventoryTransactionToClose() {
        fullTravelBar();s.mace.inventoryBusy=true;var loadout=new io.github.noncontextual.playerecho.brain.skill.sustain.Loadout();loadout.tick(owner(),ctx,out::add);
        assertFalse(loadout.active());assertTrue(out.isEmpty());
        s.mace.inventoryBusy=false;loadout.tick(owner(),ctx,out::add);assertTrue(loadout.active());
    }
    @Test void optionalPreparationCannotEvictAnEssentialFullHotbar() {
        fullTravelBar();s.mace.axe=7;s.mace.elytraHotbar=-1;s.mace.chestHotbar=8;
        var loadout=new io.github.noncontextual.playerecho.brain.skill.sustain.Loadout();loadout.tick(owner(),ctx,out::add);
        assertFalse(loadout.active());assertTrue(out.isEmpty());
    }
    private void fullTravelBar() {
        s.self.kitClass="mace";
        s.mace.elytraInv=-1;
        s.inv.mainKinds[9]="SPEAR";
        s.targets.clear();h.override("tier.spearStab",3);h.override("lunge.use",1);
        s.mace.emptySlot=-1;s.mace.mace=0;s.mace.sword=1;s.mace.wind=3;s.mace.firework=4;
        s.mace.backpackFlex=4;s.mace.pearl=5;s.mace.elytraHotbar=8;s.mace.spear=-1;s.mace.spearInv=9;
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

    /** AC-SF-4 的模拟：每段一名新兵，从离地 U[6, 12] 自由下落、目标一直在长矛准星里，记出手那一 tick 的离地高度 */
    double[] swapHeights(int tier,long seed){
        h.override("tier.maceSmash",tier);h.override("strike.style","timed");s.mace.spear=4;s.mace.groundY=0;
        Rng rng=Rng.seeded(seed);double[] out2=new double[200];var r=owner();var t=s.target();
        for(int seg=0;seg<200;seg++){
            h.override("spearFall.heightHabit",Math.exp(.2*rng.nextGaussian()));
            double hep=AirStrike.drawSwapHeight(h,tiers,rng);
            var sm=new AirSmash(q->q.mace.mace,()->false).swapHeight(q->hep).swapLeave(q->AirStrike.swapLeaveP(h,tiers));
            double y=6+6*rng.nextDouble(),vy=0,top=y;out2[seg]=Double.NaN;
            for(int k=0;k<80 && y>0;k++){
                out.clear();s.tick=10000L*seg+k;s.inv.selected=4;s.self.onGround=false;s.self.vel=new Vec3(0,vy,0);s.self.pos=new Vec3(0,y,0);s.self.eye=new Vec3(0,y+1.62,0);
                s.self.fallDistance=Math.max(0,top-y);t.inReach=false;t.crosshair=false;s.mace.spearCrosshair=true;s.report.attack=Snapshot.Outcome.NONE;
                sm.tick(r,ctx,out::add);
                if(attacks()>0){out2[seg]=y;break;}
                y+=vy;vy=Ballistics.nextFallVy(vy);
            }
            assertFalse(Double.isNaN(out2[seg]),"segment "+seg+" never swapped (hep "+hep+")");
        }
        out.clear();return out2;
    }
    static double q(double[] a,double p){double[] b=a.clone();Arrays.sort(b);double i=p*(b.length-1);int lo=(int)Math.floor(i);return b[lo]+(b[Math.min(b.length-1,lo+1)]-b[lo])*(i-lo);}
    /** AC-SF-4：档 2 出手离地 p50 ∈ [1.0, 1.6]、p10 ∈ [0.3, 0.8]、p90 ∈ [2.2, 3.4]；档 3 更窄；档 1 中位更高 */
    @Test void acSf4SwapHeightBands() {
        double[] t2=swapHeights(2,41),t3=swapHeights(3,42),t1=swapHeights(1,43);
        String rep=String.format(Locale.ROOT,"t1 %.2f/%.2f/%.2f t2 %.2f/%.2f/%.2f t3 %.2f/%.2f/%.2f",q(t1,.1),q(t1,.5),q(t1,.9),q(t2,.1),q(t2,.5),q(t2,.9),q(t3,.1),q(t3,.5),q(t3,.9));
        System.out.println("AC-SF-4 "+rep);
        assertTrue(q(t2,.5)>=1.0 && q(t2,.5)<=1.6,rep);assertTrue(q(t2,.1)>=0.3 && q(t2,.1)<=0.8,rep);assertTrue(q(t2,.9)>=2.2 && q(t2,.9)<=3.4,rep);
        assertTrue(q(t3,.9)-q(t3,.1)<q(t2,.9)-q(t2,.1),rep);
        assertTrue(q(t1,.5)>q(t2,.5),rep);
    }
    /** AC-SF-4：随机准星的持矛下落里，每次出手那一 tick 长矛准星都打得到目标 */
    @Test void acSf4FiresOnlyInCrosshair() {
        h.override("strike.style","timed");s.mace.spear=4;s.mace.groundY=0;Rng rng=Rng.seeded(9);var r=owner();var t=s.target();int clicks=0;
        var sm=new AirSmash(q->q.mace.mace,()->false).swapHeight(q->1.3);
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
    /** AC-SF-4 兜底②：目标此刻在准星里、下一 tick 出准星（这里是横移出长矛 4.625 格）就提前切锤，概率按 maceSmash.swapLeaveP（档 3 1.0 / 档 2 0.85 / 档 1 0.5）；不出准星不提前 */
    @Test void acSf4LeaveFallback() {
        h.override("strike.style","timed");s.mace.spear=4;s.mace.groundY=0;var r=owner();var t=s.target();
        int[] tiersUnder={3,2,1};double[] want={1.0,.85,.5};
        for(int k=0;k<3;k++){
            h.override("tier.maceSmash",tiersUnder[k]);double p=AirStrike.swapLeaveP(h,tiers);assertEquals(want[k],p,1e-9,"tier "+tiersUnder[k]);
            int fired=0,n=1000;
            for(int i=0;i<n;i++){
                var sm=new AirSmash(q->q.mace.mace,()->false).swapHeight(q->1.0).swapLeave(q->p);
                // 离地 5 格（远高于 h_ep 1.0），目标脚在水平 4.0 格、正以 0.9 格 / tick 走开：此刻在 4.625 内、下一 tick 出去
                out.clear();s.tick=1000L*i+5;s.inv.selected=4;s.self.onGround=false;s.self.vel=new Vec3(0,-.8,0);s.self.pos=new Vec3(0,5,0);s.self.eye=new Vec3(0,6.62,0);s.self.fallDistance=4;
                t.pos=new Vec3(4.3,4.4,0);t.eye=new Vec3(4.3,6.02,0);t.estVel=new Vec3(.9,0,0);s.mace.spearCrosshair=true;t.inReach=false;t.crosshair=false;s.report.attack=Snapshot.Outcome.NONE;
                sm.tick(r,ctx,out::add);if(attacks()>0)fired++;
            }
            binom(p,fired,n,"tier "+tiersUnder[k]+" fallback");
        }
        // 目标不动（不出准星）：高度门照拦
        h.override("tier.maceSmash",3);var sm=new AirSmash(q->q.mace.mace,()->false).swapHeight(q->1.0).swapLeave(q->1.0);
        out.clear();s.tick=99999;t.estVel=new Vec3(0,0,0);sm.tick(r,ctx,out::add);assertEquals(0,attacks(),"no fallback while the target stays in the crosshair");
    }
    /** AC-SF-4 范围（0.8.0 part 5 起只管持长矛）：持剑 / 斧离地远高于 h_ep、目标在普通准星里就同 tick 切锤出手；持长矛同一情形照旧被高度门挡住 */
    /** AC-SF-2（0.8.1）：持矛下落、不在高度门里时提前转头按长矛准星远端推接触点；高度门挡着时照锤的 2.9；不持矛照 2.9 */
    @Test void acSf2SpearPreAimAtSpearReach() {
        h.override("strike.style","timed");s.mace.groundY=0;var r=owner();var t=s.target();
        s.mace.spear=4;s.mace.spearReach=4.5;s.inv.selected=4;
        assertEquals(4.4,AirSmash.preAimReach(s),1e-9);s.mace.spearReach=0;assertEquals(4.525,AirSmash.preAimReach(s),1e-9);s.mace.spearReach=4.5;
        s.inv.selected=0;assertEquals(2.9,AirSmash.preAimReach(s),1e-9);s.inv.selected=4;
        for(boolean gate:new boolean[]{false,true}){
            var sm=new AirSmash(q->q.mace.mace,()->false).swapHeight(q->gate?1.3:Double.NaN).swapLeave(q->0);
            out.clear();s.tick=700;s.self.onGround=false;s.self.fallDistance=4;s.self.vel=new Vec3(0,-.9,.15);s.self.pos=new Vec3(0,4.4,0);s.self.eye=new Vec3(0,6.02,0);
            t.pos=new Vec3(0,0,.8);t.eye=new Vec3(0,1.62,.8);t.estVel=Vec3.ZERO;t.crosshair=t.inReach=false;s.mace.spearCrosshair=false;s.report.attack=Snapshot.Outcome.NONE;
            sm.tick(r,ctx,out::add);
            assertEquals(0,attacks(),"no click while the spear crosshair is off the target");
            var look=out.stream().filter(i->i.get(Channel.LOOK)!=null).findFirst().orElseThrow(()->new AssertionError("no pre-aim (gate "+gate+")"));
            var want=MaceKit.contact(s,1,MaceKit.CONTACT_LOOK_AHEAD,gate?2.9:4.4,-1);
            assertNotNull(want);
            assertEquals(want.point().toString(),((Aim)look.get(Channel.LOOK)).at().toString(),"pre-aim contact point (height gate "+gate+")");
            if(!gate)assertNotEquals(MaceKit.contact(s,1,MaceKit.CONTACT_LOOK_AHEAD,2.9,-1).point().toString(),want.point().toString(),"spear reach changes the contact in this geometry");
        }
        s.mace.spear=-1;s.mace.spearReach=0;s.inv.selected=0;
    }
    @Test void acSf4ScopeSpearOnly() {
        h.override("strike.style","timed");s.mace.groundY=0;s.self.attackProgress=1;var r=owner();var t=s.target();
        for(int tier:new int[]{2,3}){
            h.override("tier.maceSmash",tier);h.override("tier.quickSwap",tier);
            for(String w:List.of("sword","axe")){
                s.mace.spear=-1;s.mace.sword=w.equals("sword")?4:-1;s.mace.axe=w.equals("axe")?4:-1;
                var sm=new AirSmash(q->q.mace.mace,()->false).swapHeight(q->1.3).swapLeave(q->0);
                out.clear();s.tick=500+tier;s.inv.selected=4;falling();s.self.pos=new Vec3(0,6,0);s.self.eye=new Vec3(0,7.62,0);
                t.pos=new Vec3(0,3.5,1.2);t.eye=new Vec3(0,5.12,1.2);t.estVel=new Vec3(0,0,0);t.crosshair=t.inReach=true;s.mace.spearCrosshair=false;s.report.attack=Snapshot.Outcome.NONE;
                sm.tick(r,ctx,out::add);
                assertEquals(1,attacks(),w+" tier "+tier+" held above h_ep with the target in the crosshair: block "+sm.block());
                assertEquals(new HotbarSlot(0),out.stream().filter(i->i.get(Channel.MOUSE_L)==Button.CLICK).findFirst().orElseThrow().get(Channel.HOTBAR),w+" same-tick swap");
            }
            s.mace.sword=s.mace.axe=-1;s.mace.spear=4;
            var sm=new AirSmash(q->q.mace.mace,()->false).swapHeight(q->1.3).swapLeave(q->0);
            out.clear();s.tick=600+tier;s.inv.selected=4;falling();s.self.pos=new Vec3(0,6,0);s.self.eye=new Vec3(0,7.62,0);s.mace.spearCrosshair=true;s.report.attack=Snapshot.Outcome.NONE;
            sm.tick(r,ctx,out::add);
            assertEquals(0,attacks(),"spear tier "+tier+" still waits for h_ep");assertEquals(AirSmash.Block.HEIGHT,sm.block());
        }
        s.mace.spear=-1;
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
        lift.start(ctx, false);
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
        assertTrue(EngageSlot.airSuperiorityKit(s, ctx), "具备鞘翅+烟花+开阔头顶应识别为持久制空装备");
        double util = MaceAir.liftUtility(MaceAir.Lift.ELYTRA, s, 4.0, 0.0, 1.0);
        assertTrue(util > 0.25, "近身时鞘翅起飞效用不应被双重暴露惩罚压到地板: " + util);
        s.self.slowFalling = true;
        assertFalse(EngageSlot.airSuperiorityKit(s, ctx), "缓降中不强推烟花制空");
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
