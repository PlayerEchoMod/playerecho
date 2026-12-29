package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ShulkerRestockTest {
    final Snapshot snap=new Snapshot();
    final boolean[] free={true};
    static final double RANGE=24; static final int PATIENCE=400;
    final ShulkerRestock skill=new ShulkerRestock(()->free[0],RANGE,PATIENCE);
    final SkillRun run=new SkillRun(skill,null,Band.COMMAND,0,0,Situation.IDLE);
    ShulkerRestockTest() {
        snap.self.onGround=true; snap.restock.allowed=snap.restock.near=true;
        snap.restock.sources=List.of(new Snapshot.RestockView.Source(9,2,5));
        snap.restock.candidate=new Vec3(1,0,0); snap.restock.supportAim=new Vec3(1.5,0,.5); snap.restock.boxAim=new Vec3(1.5,.5,.5);
        snap.restock.sourceValid=true;
        // M5-S：新一趟只在被选为补给的主技能时开始（Snapshot.primary，Brain 选完写）
        snap.primary="shulkerRestock";
    }
    List<Intent> tick() {
        var out=new ArrayList<Intent>(); skill.tick(run,new SkillContext(snap,null,null,null,null,null),out::add); snap.tick+=4; return out;
    }
    boolean op(List<Intent> intents,InvOp.Kind kind) { return intents.stream().anyMatch(i->i.get(Channel.HOTBAR) instanceof InvOp op && op.kind()==kind); }
    static InvTxn txn(List<Intent> intents) {
        return intents.stream().map(i->i.get(Channel.HOTBAR)).filter(v->v instanceof InvTxn).map(v->(InvTxn)v).findFirst().orElse(null);
    }
    /** 开盒那一下右键带着的容器事务 */
    InvTxn opened;
    /**
     * S2-6（first_principles_1104）：背包取盒 = 一个玩家背包事务，开盒→取→关 = 跟着开盒右键的一个容器事务（档 3 一 tick 做完）。
     * 原断言是逐 tick 的 OPEN / PLAYER_SWAP / CLOSE / SHULKER_QUICK_MOVE；这里断言事务内容与结果回调。助手结束时模拟低档
     * stepGap &gt; 0 的事务进行中：盒子菜单开着、事务未完成
     */
    void placedMenu() {
        var fetch=txn(tick());
        assertNotNull(fetch); assertEquals(InvTxn.Menu.PLAYER,fetch.menu());
        assertEquals(List.of(InvOp.swapPlayer(skill.source(),skill.destination())),fetch.clicks());
        fetch.finish(AtomResult.DONE); snap.restock.boxReady=true;
        tick(); snap.restock.ownedBox=true; snap.restock.boxReady=false; snap.restock.canTouch=true;
        var open=tick(); opened=txn(open);
        assertNotNull(opened); assertEquals(InvTxn.Menu.CONTAINER,opened.menu());
        assertEquals(List.of(InvOp.takeShulkerResource(skill.resource())),opened.clicks());
        assertTrue(open.stream().anyMatch(i->i.openBlock && i.get(Channel.MOUSE_R)==Button.CLICK && i.get(Channel.HOTBAR)==opened),"the open click carries the container transaction");
        snap.descend.screenOpen=true; snap.restock.menuOwned=true; snap.restock.takeSlot=0; snap.restock.menuId=42;
    }
    /** 一趟取回一组多占一格，只剩预留空间不开盒、多一格照开 */
    @Test void aTripNeedsOneSlotBeyondReserve() {
        assertFalse(ShulkerRestock.roomForTrip(Snapshot.InventoryView.RESERVE));
        assertTrue(ShulkerRestock.roomForTrip(Snapshot.InventoryView.RESERVE + 1));
    }

    @Test void observesEveryTransferAndRecoveryInsteadOfAssumingClicksSucceeded() {
        placedMenu(); assertSame(opened,txn(tick()),"unfinished transaction remains pending and keeps its channel");
        opened.finish(AtomResult.DONE); snap.restock.looseResource=true; snap.descend.screenOpen=false; snap.restock.menuOwned=false;
        snap.restock.tool=1; snap.inv.selected=1; assertTrue(tick().stream().anyMatch(i->i.get(Channel.MOUSE_L)==Button.HOLD));
        snap.restock.ownedBox=false; tick(); assertTrue(skill.working(),"air at the site is not proof that the dropped box was recovered");
        snap.restock.recovered=true; tick(); assertFalse(skill.working());
    }
    @Test void failedOpenTransactionRetriesTheOpenClick() {
        placedMenu(); opened.finish(AtomResult.failed("noMenu")); snap.descend.screenOpen=false; snap.restock.menuOwned=false;
        var retry=tick(); var again=txn(retry);
        assertNotNull(again); assertNotSame(opened,again,"a failed open is retried with a new transaction");
        assertTrue(retry.stream().anyMatch(i->i.openBlock && i.get(Channel.MOUSE_R)==Button.CLICK));
    }
    /** 作者 11-08（AC-LAYER-BOX-1）：仪态管着主手或副手时不摆补给盒，「地形破坏」不允许时也不摆；盒子已经放下的照旧开盒、敲回 */
    @Test void aPostureHandLockOrTerrainOffNeverPlacesTheBox() {
        var c=ctx(null,null);
        snap.ceremony.main=Ceremony.Hold.EMPTY;
        assertFalse(skill.feasible(c),"main hand locked by the 仪态"); assertTrue(tick().isEmpty()); assertFalse(skill.working());
        snap.ceremony.main=Ceremony.Hold.DEFAULT; snap.ceremony.off=Ceremony.Hold.SHIELD;
        assertFalse(skill.feasible(c),"off hand locked by the 仪态"); assertTrue(tick().isEmpty()); assertFalse(skill.working());
        snap.ceremony.off=Ceremony.Hold.DEFAULT; snap.restock.allowed=false;
        assertFalse(skill.feasible(c),"squad 地形破坏 = 不允许"); assertTrue(tick().isEmpty()); assertFalse(skill.working());
        snap.restock.allowed=true;
        assertTrue(skill.feasible(c));
        // 取盒做完、还没放下时仪态改成管手：这一趟放弃，不按放盒的右键
        var fetch=txn(tick()); assertNotNull(fetch); fetch.finish(AtomResult.DONE);
        snap.restock.boxReady=snap.restock.canPlace=snap.restock.prepared=true;
        snap.ceremony.main=Ceremony.Hold.SWORD;
        assertFalse(skill.feasible(c),"not placed yet: the hand lock makes the trip infeasible");
        var after=tick();
        assertTrue(after.stream().noneMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK),"no placing click while the hand is locked");
        assertFalse(skill.working(),"the trip is given up before placing");
    }
    @Test void aBoxAlreadyPlacedIsStillRecoveredUnderAHandLock() {
        placedMenu(); snap.ceremony.main=Ceremony.Hold.EMPTY;
        assertTrue(skill.feasible(ctx(null,null)),"the box in the world is still ours to open and mine back");
        assertSame(opened,txn(tick()),"the open transaction keeps going");
    }
    @Test void noTerrainOrNoCandidateNeverStartsAWorldModification() {
        snap.restock.allowed=false; assertTrue(tick().isEmpty()); assertFalse(skill.working());
        snap.restock.allowed=true; snap.restock.sources=List.of(); assertTrue(tick().isEmpty()); assertFalse(skill.working());
    }
    @Test void aHitClosesTheMenuThenTheTakeIsFinishedAndTheBoxWaitsForQuiet() {
        placedMenu(); tick(); snap.self.freshHit=true;
        var close=tick(); assertTrue(op(close,InvOp.Kind.CLOSE)); assertFalse(skill.active()); assertTrue(skill.working());
        assertTrue(close.stream().anyMatch(i->i.band()==Band.REFLEX));
        snap.self.freshHit=false; snap.descend.screenOpen=false; snap.restock.menuOwned=false; snap.restock.takeSlot=-1;
        var again=txn(tick()); assertNotNull(again,"nobody in sight: one more click is worth the loot");
        again.finish(AtomResult.DONE); snap.restock.looseResource=true; snap.restock.tool=1; snap.inv.selected=1;
        assertTrue(tick().stream().noneMatch(i->i.has(Channel.MOUSE_L)),"mining the box back waits for quiet");
        snap.tick+=60; assertTrue(tick().stream().anyMatch(i->i.get(Channel.MOUSE_L)==Button.HOLD));
    }
    @Test void foreignMenusYieldAndDisplacedOwnedJobsRequestNavigationOnlyWhileSafe() {
        placedMenu(); snap.restock.otherMenu=true; snap.restock.menuOwned=false;
        assertTrue(tick().isEmpty()); assertFalse(skill.active()); assertTrue(skill.working());
        snap.restock.otherMenu=false; snap.restock.near=false; snap.descend.screenOpen=false;
        assertTrue(tick().isEmpty()); assertTrue(skill.active()); assertEquals(snap.self.pos,skill.returning());
        snap.self.freshHit=true;
        assertTrue(tick().isEmpty()); assertFalse(skill.active()); assertNull(skill.returning());
    }
    @Test void lowHealthChoosesHealingAheadOfOtherShortagesAndYieldsToEating() {
        snap.hpLow=true;
        snap.restock.sources=List.of(new Snapshot.RestockView.Source(9,2,0),new Snapshot.RestockView.Source(10,2,1));
        assertNotNull(txn(tick())); assertEquals(10,skill.source()); assertEquals(1,skill.resource());
        snap.self.usingItem=true;
        assertTrue(tick().isEmpty()); assertFalse(skill.active());
    }
    @Test void lowHealthDoesNotStartANonHealingSupplyTrip() {
        snap.hpLow=true;
        assertTrue(tick().isEmpty()); assertFalse(skill.working());
    }
    @Test void ordinaryFoodCanBeRestockedAtLowHealthOnlyWhenHungry() {
        snap.hpLow=true; snap.self.food=20;
        snap.restock.sources=List.of(new Snapshot.RestockView.Source(9,2,2));
        assertTrue(tick().isEmpty()); assertFalse(skill.working());
        snap.self.food=10; assertNotNull(txn(tick())); assertEquals(2,skill.resource());
    }
    @Test void closedBoxMenuDoesNotMakeLaterPlayerMenusBelongToSupply() {
        placedMenu(); tick(); snap.restock.looseResource=true; tick();
        snap.descend.screenOpen=false; snap.restock.menuOwned=false; tick();
        snap.descend.screenOpen=true; snap.self.usingItem=true;
        assertTrue(tick().isEmpty()); assertFalse(skill.active()); assertTrue(skill.working());
    }
    @Test void healingHandoffSneaksPastOwnBoxButLeavesEatingInputsFree() {
        snap.hpLow=true; snap.restock.sources=List.of(new Snapshot.RestockView.Source(9,2,1));
        placedMenu(); tick(); snap.restock.looseResource=true; free[0]=false;
        var closing=tick(); assertTrue(op(closing,InvOp.Kind.CLOSE));
        assertTrue(closing.stream().anyMatch(i->Boolean.TRUE.equals(i.get(Channel.SNEAK))));
        snap.descend.screenOpen=false; snap.restock.menuOwned=false;
        var handoff=tick(); assertEquals(1,handoff.size()); assertEquals(Boolean.TRUE,handoff.get(0).get(Channel.SNEAK));
        assertFalse(handoff.get(0).has(Channel.HOTBAR)); assertFalse(handoff.get(0).has(Channel.MOUSE_R));
        snap.self.usingItem=true; assertTrue(tick().isEmpty());
    }
    @Test void unavailableTimeSurvivesFreshSkillInstancesWithoutReusingInputOwnership() {
        placedMenu(); snap.restock.menuOwned=false; snap.descend.screenOpen=false; snap.restock.available=false;
        int phase=skill.phase(); assertTrue(tick().isEmpty()); snap.tick+=1000;
        var next=new ShulkerRestock(()->true,RANGE,PATIENCE); next.restore(skill.checkpoint());
        var nextRun=new SkillRun(next,null,Band.COMMAND,0,snap.tick,Situation.IDLE);
        var out=new ArrayList<Intent>(); var context=new SkillContext(snap,null,null,null,null,null);
        next.tick(nextRun,context,out::add); assertTrue(out.isEmpty()); assertEquals(phase,next.phase()); assertTrue(next.working()); assertFalse(next.active());
        snap.restock.available=true; snap.tick+=4; next.tick(nextRun,context,out::add);
        assertFalse(out.isEmpty()); assertEquals(phase,next.phase()); assertTrue(out.stream().allMatch(i->i.owner()==nextRun));
    }
    @Test void interactionDeadlineIsAStageFailureThatAbandonsInsteadOfLoopingBackToBreak() {
        placedMenu(); snap.tick+=1000;
        assertTrue(op(tick(),InvOp.Kind.CLOSE));
        assertFalse(skill.working());
        var gave=skill.takeAbandon(); assertNotNull(gave); assertTrue(gave.reason().startsWith("timeout"));
        assertEquals(new Vec3(1,0,0),gave.site()); assertNull(skill.takeAbandon(),"taken once");
        snap.descend.screenOpen=false; snap.restock.menuOwned=false;
        assertFalse(tick().stream().anyMatch(i->i.get(Channel.MOUSE_L)==Button.HOLD),"no BREAK retry of the timed-out trip");
    }
    @Test void recoveryPreconditionTreatsUnknownDistancesAsNear() {
        assertTrue(ShulkerRestock.recoverable(Double.NaN,Double.NaN,RANGE));
        assertTrue(ShulkerRestock.recoverable(24,24,RANGE));
        assertFalse(ShulkerRestock.recoverable(24.1,Double.NaN,RANGE));
        assertFalse(ShulkerRestock.recoverable(3,40,RANGE));
        assertFalse(ShulkerRestock.abandonDue(-1,10_000,PATIENCE));
        assertFalse(ShulkerRestock.abandonDue(100,500,PATIENCE));
        assertTrue(ShulkerRestock.abandonDue(100,501,PATIENCE));
    }
    @Test void leaderLeavingTheBoxHandsTheBodyBackAndAbandonsOnlyAfterPatience() {
        placedMenu(); snap.restock.menuOwned=false; snap.descend.screenOpen=false; snap.restock.near=false;
        snap.restock.boxDistance=6; snap.restock.leaderToBox=40;
        long from=snap.tick;
        assertTrue(tick().isEmpty()); assertFalse(skill.active()); assertNull(skill.returning()); assertTrue(skill.working());
        while(snap.tick-from<=PATIENCE) { assertTrue(tick().isEmpty()); assertNull(skill.returning()); }
        tick(); assertFalse(skill.working());
        var gave=skill.takeAbandon(); assertNotNull(gave); assertEquals("away",gave.reason());
    }
    @Test void boxBeyondRecoverRangeIsNotWalkedBackTo() {
        placedMenu(); snap.restock.menuOwned=false; snap.descend.screenOpen=false; snap.restock.near=false;
        snap.restock.boxDistance=RANGE+1;
        assertTrue(tick().isEmpty()); assertNull(skill.returning()); assertTrue(skill.working());
    }
    @Test void shortAbsenceWithinRangeResumesTheOriginalStage() {
        placedMenu(); snap.restock.menuOwned=false; snap.descend.screenOpen=false; snap.restock.near=false;
        snap.restock.boxDistance=6; snap.restock.leaderToBox=30; int phase=skill.phase();
        for(int i=0;i<20;i++) tick();
        assertNull(skill.returning());
        snap.restock.leaderToBox=8;
        assertTrue(tick().isEmpty()); assertEquals(snap.self.pos,skill.returning()); assertEquals(phase,skill.phase());
        snap.restock.leaderToBox=30;
        for(int i=0;i<(PATIENCE-10)/4;i++) tick();
        assertTrue(skill.working(),"away time restarts after the precondition held again");
        assertNull(skill.takeAbandon());
    }
    @Test void placementRequiresTheDurablePreparationAcknowledgement() {
        snap.restock.sources=List.of(new Snapshot.RestockView.Source(0,0,5));
        snap.restock.boxReady=true; snap.restock.canPlace=true; snap.restock.prepared=false;
        assertFalse(tick().stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK));
        snap.restock.prepared=true;
        assertTrue(tick().stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK));
    }
    @Test void separateFlightResourceKeepsTheExistingObservedNativeTransferAndCheckpointProtocol(){
        snap.restock.sources=List.of(new Snapshot.RestockView.Source(9,2,8));
        placedMenu();assertEquals(8,skill.resource());
        var saved=skill.checkpoint();var restored=new ShulkerRestock(()->true,RANGE,PATIENCE);restored.restore(saved);
        assertEquals(8,restored.resource());assertEquals(saved,restored.checkpoint());
        assertEquals(List.of(InvOp.takeShulkerResource(8)),txn(tick()).clicks());
        opened.finish(AtomResult.DONE);snap.restock.looseResource=true;snap.descend.screenOpen=false;snap.restock.menuOwned=false;
        snap.restock.tool=1;snap.inv.selected=1;assertTrue(tick().stream().anyMatch(i->i.get(Channel.MOUSE_L)==Button.HOLD));
        snap.restock.ownedBox=false;tick();assertTrue(skill.working());
        snap.restock.recovered=true;tick();assertFalse(skill.working());
    }

    /** 敲掉盒子、进 PICKUP 阶段 */
    void broken() {
        placedMenu(); opened.finish(AtomResult.DONE); snap.restock.looseResource=true; snap.descend.screenOpen=false; snap.restock.menuOwned=false;
        snap.restock.tool=1; snap.inv.selected=1; tick(); snap.restock.ownedBox=false; tick();
        assertEquals(9,skill.phase());
    }
    static Snapshot.ItemView item(int id,String kind,Vec3 pos,int room) {
        var v=new Snapshot.ItemView(); v.id=id; v.kind=kind; v.pos=pos; v.count=1; v.room=room; return v;
    }
    static Vec3 look(List<Intent> intents) {
        return intents.stream().map(i->i.get(Channel.LOOK)).filter(v->v instanceof Aim).map(v->((Aim)v).at()).findFirst().orElse(null);
    }
    List<Intent> tick(AtomFailMemory fails) {
        var out=new ArrayList<Intent>(); skill.tick(run,new SkillContext(snap,null,null,null,null,null,0,fails),out::add); snap.tick+=4; return out;
    }
    /** H4：PICKUP 走向掉落盒子此刻的位置（不是盒位格中心），盒子滚出触及范围也照走（远处交宿主寻路）；离盒位太远的别人的盒子不认 */
    @Test void pickupWalksToTheDroppedBoxItemNotTheSiteCentre() {
        broken(); snap.restock.near=false;
        snap.items.add(item(7,"BOX",new Vec3(3.2,0,2.7),1)); snap.items.add(item(8,"BOX",new Vec3(30,0,30),1));
        assertTrue(tick().isEmpty()); assertTrue(skill.active());
        assertEquals(new Vec3(3.2,0,2.7),skill.returning(),"far: host navigation to the item's actual position");
        snap.self.pos=new Vec3(2.4,0,2.2);
        var walk=tick();
        assertEquals(new Vec3(3.2,0,2.7),look(walk),"near: aims at the item and walks");
        assertTrue(walk.stream().anyMatch(i->i.get(Channel.MOVE_PLANAR) instanceof Move m && m.forward()==1));
        snap.items.get(0).pos=new Vec3(3.6,0,3.1);
        assertEquals(new Vec3(3.6,0,3.1),look(tick()),"follows the item as it moves");
    }
    @Test void pickupWithoutASeenBoxStillHeadsForTheSite() {
        broken(); assertEquals(new Vec3(1.5,0,.5),look(tick()));
    }
    /** D6：背包满 → 先丢价值最低、自己不缺的一组（PickupNeeded 同一份价值表），丢完再走向盒子 */
    @Test void fullBackpackDropsTheCheapestStackBeforeWalkingToTheBox() {
        broken();
        for(int i=0;i<36;i++) {snap.inv.mainKinds[i]="TOTEM"; snap.inv.mainCounts[i]=1;}
        snap.inv.mainKinds[5]="BLOCKS"; snap.inv.mainCounts[5]=64; snap.inv.mainKinds[3]="OTHER"; snap.inv.mainCounts[3]=1;
        snap.items.add(item(7,"BOX",new Vec3(1.5,0,1.2),0));
        List<Intent> drop=null;
        // SA1210 §1：先转身背离盒子（几 tick），再按
        for(int k=0;k<6 && drop==null;k++) { var out=tick(); if(out.stream().anyMatch(i->i.get(Channel.HOTBAR) instanceof DropKey)) drop=out; }
        assertNotNull(drop);
        assertTrue(drop.stream().anyMatch(i->new DropKey(3).equals(i.get(Channel.HOTBAR))),"drops the cheapest stack (slot 3), not blocks or totems");
        assertTrue(drop.stream().anyMatch(i->Move.NONE.equals(i.get(Channel.MOVE_PLANAR))),"stands still while dropping");
        snap.inv.mainKinds[3]=null; snap.inv.mainCounts[3]=0; snap.items.add(item(9,"OTHER",new Vec3(.5,0,.5),1));
        // 掉落物 room 是上次扫描的旧值（0），背包已有空格：照样走向盒子
        assertEquals(new Vec3(1.5,0,1.2),look(tick()));
        assertTrue(skill.working());
    }
    /** SA1210 §1（12-10 录像 voidzovymir / Murk）：收盒时满包，背离盒子丢一次；丢的又被捡回来、还是满 → 不再丢，这一趟放弃，盒子留给 PickupNeeded */
    @Test void fullBackpackThrowsAwayFromTheBoxOnlyOncePerTrip() {
        var fails=new AtomFailMemory();
        broken();
        for(int i=0;i<36;i++) {snap.inv.mainKinds[i]="TOTEM"; snap.inv.mainCounts[i]=1;}
        snap.inv.mainKinds[3]="OTHER"; snap.inv.mainCounts[3]=1;
        snap.self.pos=new Vec3(1,0,0); snap.self.eye=new Vec3(1,1.62,0);
        snap.items.add(item(7,"BOX",new Vec3(1.5,0,1.2),0));
        var turn=tick(fails);
        Vec3 aim=look(turn);
        assertNotNull(aim,"turns before throwing"); assertTrue(aim.z()<0,"away from the box at +z, got "+aim);
        List<Intent> press=null;
        for(int k=0;k<6 && press==null;k++) { var out=tick(fails); if(out.stream().anyMatch(i->new DropKey(3).equals(i.get(Channel.HOTBAR)))) press=out; }
        assertNotNull(press,"throws the cheapest hotbar stack");
        snap.inv.mainKinds[3]=null; snap.inv.mainCounts[3]=0; snap.items.add(item(9,"OTHER",new Vec3(1,0,-2.5),1));
        tick(fails);
        snap.inv.mainKinds[3]="OTHER"; snap.inv.mainCounts[3]=1; snap.items.removeIf(i->i.id==9);
        snap.items.get(0).room=0;
        tick(fails);
        assertFalse(skill.working(),"picked back up and full again: no second throw");
        assertEquals("full",skill.takeAbandon().reason());
    }
    @Test void fullBackpackWithNothingCheaperGivesTheTripUpAndRemembersTheSite() {
        var fails=new AtomFailMemory();
        broken();
        // SA1210 §9：背包里全是盒子，丢哪一个的边际损失都不低于捡回这一个
        for(int i=0;i<36;i++) {snap.inv.mainKinds[i]="BOX"; snap.inv.mainCounts[i]=1;}
        snap.items.add(item(7,"BOX",new Vec3(1.5,0,1.2),0));
        tick(fails); assertFalse(skill.working());
        assertEquals("full",skill.takeAbandon().reason());
        assertTrue(ShulkerRestock.siteFailed(fails,new Vec3(1,0,0),snap.tick));
    }
    /** H3：放弃写 AtomFailMemory(RESTOCK_SITE, 盒位格)；到期前同一站点不再开新一趟，到期后可以 */
    @Test void abandonedSiteIsSkippedUntilTheFailureExpires() {
        var fails=new AtomFailMemory();
        placedMenu(); snap.tick+=1000; tick(fails); assertFalse(skill.working());
        long failedAt=snap.tick-4;
        assertTrue(ShulkerRestock.siteFailed(fails,new Vec3(1,0,0),snap.tick));
        snap.descend.screenOpen=false; snap.restock.menuOwned=false; snap.restock.ownedBox=false; snap.restock.canTouch=false;
        snap.tick+=200; tick(fails); assertFalse(skill.working(),"same site, still failed: no new trip");
        snap.restock.candidate=new Vec3(-1,0,0);
        tick(fails); assertTrue(skill.working(),"another site starts at once"); assertEquals(new Vec3(-1,0,0),skill.site());
        var fresh=new ShulkerRestock(()->true,RANGE,PATIENCE); var freshRun=new SkillRun(fresh,null,Band.COMMAND,0,0,Situation.IDLE);
        snap.restock.candidate=new Vec3(1,0,0); snap.tick=failedAt+ShulkerRestock.DEADLINE;
        fresh.tick(freshRun,new SkillContext(snap,null,null,null,null,null,0,fails),i->{});
        assertTrue(fresh.working(),"expired: the site is usable again");
    }
    @Test void siteKeyPacksTheBlockCellLikeNavigation() {
        assertEquals(io.github.noncontextual.playerecho.brain.control.nav.Moves.pack(-2,64,5),ShulkerRestock.siteKey(new Vec3(-1.5,64.9,5.2)));
        assertFalse(ShulkerRestock.siteFailed(null,new Vec3(0,0,0),0),"no memory (unit tests) never blocks");
    }

    // ---- M5-S：补给服务补给需要（v3_contracts「M5-S 差异清单」）----

    static HabitView reaction(double tier) {
        return new HabitView() {
            public double num(String path,double fallback) { return "tier.reaction".equals(path) ? tier : fallback; }
            public String str(String path,String fallback) { return fallback; }
        };
    }
    SkillContext ctx(AtomFailMemory fails,HabitView h) { return new SkillContext(snap,null,null,h,null,null,0,fails); }
    /** 一 tick 一步（敲盒耐心按调用次数数，不能让 DEADLINE 先到） */
    Status step(AtomFailMemory fails,HabitView h,List<Intent> out) { var st=skill.tick(run,ctx(fails,h),out::add); snap.tick++; return st; }
    static boolean holds(List<Intent> intents) { return intents.stream().anyMatch(i->i.get(Channel.MOUSE_L)==Button.HOLD); }
    /** 开盒取物的事务做完、界面关上：下一 tick 进 BREAK */
    void toBreak() {
        placedMenu(); opened.finish(AtomResult.DONE); snap.restock.looseResource=true; snap.descend.screenOpen=false; snap.restock.menuOwned=false;
    }

    @Test void startsOnlyAsThePrimaryAndNeverTriggersOnTheSituation() {
        snap.primary=null;
        assertTrue(tick().isEmpty()); assertFalse(skill.working(),"not chosen: the need layer has not picked supply / this technique");
        snap.primary="pickupNeeded";
        assertTrue(tick().isEmpty()); assertFalse(skill.working(),"another supply technique is the primary");
        // 旧六类的逃生情境不再挡（逃不逃归需要层）；残血时只取回血物的挑法仍在（取什么是手段的内容）
        snap.primary="shulkerRestock"; snap.situation=Situation.ESCAPE;
        assertNotNull(txn(tick())); assertTrue(skill.working());
    }
    @Test void reAskLandsOnAScanTick() {
        assertEquals(107,ShulkerRestock.onScan(-1,107,100),"nothing else to wait for: the next scan");
        assertEquals(147,ShulkerRestock.onScan(130,107,100),"quiet until 130: the first scan at or after it");
        assertEquals(127,ShulkerRestock.onScan(127,107,100),"quiet ends exactly on a scan");
        assertEquals(130,ShulkerRestock.onScan(130,-1,100),"scan unknown: keep the skill's own tick");
    }
    @Test void feasibilityIsTheMeansOnly() {
        var c=ctx(null,null);
        assertTrue(skill.feasible(c));
        var far=new Snapshot.EnemyView(); far.dist=30; snap.targets.add(far);
        assertTrue(skill.feasible(c),"a far target is for the need layer to weigh, not a reason the box cannot be opened");
        var near=new Snapshot.EnemyView(); near.visible=true; near.dist=10; snap.targets.add(near);
        assertFalse(skill.feasible(c),"a visible enemy within SAFE_RANGE makes opening a box unsafe");
        snap.targets.clear(); snap.self.freshHit=true; tick(); snap.self.freshHit=false;
        assertFalse(skill.feasible(c),"quiet time after a hit");
        assertEquals(snap.tick-4+ShulkerRestock.QUIET,skill.feasibleAgainAt(c),"reports when it is quiet again");
        snap.tick+=ShulkerRestock.QUIET; assertTrue(skill.feasible(c));
        snap.restock.candidate=null; assertFalse(skill.feasible(c),"no site: means missing");
        snap.restock.nextScan=snap.tick+7;
        assertEquals(snap.tick+7,skill.feasibleAgainAt(c),"site / box only exist on scan ticks: ask again on the next scan, not 20 ticks later (AC-TOTEM-RESERVE-2)");
        snap.restock.candidate=new Vec3(1,0,0); snap.restock.sources=List.of(); assertFalse(skill.feasible(c),"no box with the missing supply");
    }
    @Test void anAwayTripIsInfeasibleAndKeepsCountingPatienceWhileSuspended() {
        placedMenu(); snap.restock.menuOwned=false; snap.descend.screenOpen=false; snap.restock.near=false;
        snap.restock.boxDistance=6; snap.restock.leaderToBox=40;
        var c=ctx(null,null);
        assertFalse(skill.feasible(c),"away: supply hands the body back to the need layer");
        long from=snap.tick;
        while(snap.tick-from<=PATIENCE) { skill.skipped(c); snap.tick+=4; }
        skill.skipped(c);
        assertFalse(skill.working()); assertEquals("away",skill.takeAbandon().reason());
    }
    /** 作者 11-15「脱战了再挖回」：盒子放下后被卷进交战，交战期间（近处敌人、安静期、有交战目标）不数交互截止与暂离耐心，脱战后照常数 */
    @Test void combatWithAPlacedBoxNeitherTimesOutNorAbandonsUntilAfterCombat() {
        placedMenu(); opened.finish(AtomResult.DONE); snap.restock.menuOwned=false; snap.descend.screenOpen=false;
        snap.restock.near=false; snap.restock.boxDistance=30; snap.restock.leaderToBox=40;
        var c=ctx(null,null);
        var near=new Snapshot.EnemyView(); near.visible=true; near.dist=8; snap.targets.add(near);
        long from=snap.tick;
        while(snap.tick-from<=ShulkerRestock.DEADLINE+PATIENCE) { skill.skipped(c); snap.tick+=4; }
        assertTrue(skill.working(),"a fight longer than the deadline and the away patience leaves the placed box to come back to"); assertNull(skill.takeAbandon());
        snap.targets.clear(); snap.restock.boxDistance=3; snap.restock.leaderToBox=Double.NaN;
        snap.tick+=ShulkerRestock.QUIET; skill.skipped(c);
        assertTrue(skill.working(),"after combat the trip resumes where it was");
        from=snap.tick;
        while(snap.tick-from<=ShulkerRestock.DEADLINE) { skill.skipped(c); snap.tick+=4; }
        skill.skipped(c);
        assertFalse(skill.working(),"out of combat the deadline counts again"); assertTrue(skill.takeAbandon().reason().startsWith("timeout"));
    }
    /** 末影箱补给（restock_gates_auto_1115 §一）：开箱那一下右键带着宿主算好的几组 shift 点（四类各补到 kit 数），不是潜影盒的一组 */
    @Test void enderTripOpensWithTheHostsTakeList() {
        var takes=List.of(InvOp.takeShulkerResource(ShulkerRestock.ENDER_GAPPLE),InvOp.takeShulkerResource(4),InvOp.takeShulkerResource(4));
        var fetch=txn(tick()); fetch.finish(AtomResult.DONE); snap.restock.boxReady=true;
        tick(); snap.restock.ownedBox=true; snap.restock.boxReady=false; snap.restock.canTouch=true;
        snap.restock.ender=true; snap.restock.takes=takes;
        var open=txn(tick());
        assertNotNull(open); assertEquals(InvTxn.Menu.CONTAINER,open.menu()); assertEquals(takes,open.clicks());
    }
    @Test void recoveryReportedWhileSuspendedEndsTheTrip() {
        broken(); snap.restock.recovered=true;
        skill.skipped(ctx(null,null)); assertFalse(skill.working());
    }
    @Test void ownMenuContinuesUntilItIsClosed() {
        placedMenu();
        assertEquals(Continuation.COMMITMENT,skill.continues(ctx(null,null)),"the box menu is open: run until it is closed");
        snap.descend.screenOpen=false; snap.restock.menuOwned=false;
        assertEquals(Continuation.NONE,skill.continues(ctx(null,null)));
    }
    @Test void stallBetweenPlacingAndBreakingAbandonsInsteadOfBeingRestoredIntoTheSameLoop() {
        var fails=new AtomFailMemory();
        toBreak(); snap.restock.tool=1; snap.inv.selected=1; tick(fails);
        skill.forceEnd(snap);
        assertFalse(skill.working());
        var gave=skill.takeAbandon(); assertNotNull(gave); assertEquals("stall:BREAK",gave.reason());
        assertTrue(ShulkerRestock.siteFailed(fails,new Vec3(1,0,0),snap.tick));
        // 捡盒阶段卡住只结束这一下：盒子在地上，宿主按掉落物恢复接着捡
        var other=new ShulkerRestock(()->true,RANGE,PATIENCE);
        snap.restock.ownedBox=false; snap.restock.canTouch=false;
        other.restore(new ShulkerRestock.Checkpoint(9,9,2,5,1,new Vec3(1,0,0),snap.self.pos,snap.tick,Long.MIN_VALUE/2,0,0,-1));
        assertEquals(9,other.phase());
        other.forceEnd(snap); assertFalse(other.working()); assertNull(other.takeAbandon());
    }

    // ---- M5-S：敲盒（11-05 实机 Wraith 没拿镐、敲不掉盒子）----

    /**
     * hotbar_v2 §2：换进哪一格不再由宿主报（原 restock.toolTo = 3），由取物原子问 LoadoutPlan.target；夹具填快捷栏种类让目标格同为 3
     * （0–2 有东西、3 是第一格空格，选中 0）
     */
    void toolTargetIsSlot3() {
        String[] hot={"SWORD","AXE","APPLE",null,"BLOCKS","PEARL",null,null,"FOOD"};
        System.arraycopy(hot,0,snap.inv.mainKinds,0,9);
        snap.inv.mainKinds[20]="TOOL";
        snap.mace.emptySlot=3;
    }

    @Test void pickaxeOnlyInTheMainInventoryIsSwappedIntoTheHotbarBeforeBreaking() {
        toBreak(); snap.restock.tool=0; snap.restock.toolFrom=20; toolTargetIsSlot3(); snap.inv.selected=0;
        var first=tick(); var fetch=txn(first);
        assertNotNull(fetch,"player-inventory transaction first"); assertEquals(InvTxn.Menu.PLAYER,fetch.menu());
        assertEquals(List.of(InvOp.swapPlayer(20,3)),fetch.clicks());
        assertFalse(holds(first),"no swing while the pickaxe is still in the backpack");
        assertSame(fetch,txn(tick()),"pending transaction keeps its channel");
        fetch.finish(AtomResult.DONE); snap.restock.tool=3; snap.restock.toolFrom=-1;
        var select=tick();
        assertTrue(select.stream().anyMatch(i->new HotbarSlot(3).equals(i.get(Channel.HOTBAR))),"selects the fetched pickaxe");
        assertFalse(holds(select),"the selection lands this tick: no swing with the old slot");
        snap.inv.selected=3;
        var swing=tick();
        assertTrue(swing.stream().anyMatch(i->i.get(Channel.MOUSE_L)==Button.HOLD && new HotbarSlot(3).equals(i.get(Channel.HOTBAR))));
    }
    /**
     * 11-08 作者「潜影盒我看也经常不拿镐子挖掉」：取镐没成就接着重取、到手前不按左键（同寻路挖掘的 MiningChoice.waitForTool）；
     * 等满 MiningChoice.waitLimit（夹具没有习惯：取物 1 tick → 23 tick）还没到手才拿快捷栏的东西敲，不卡死。改前只取一次，没取成当 tick 就拿手上的东西敲
     */
    @Test void aFailedPickaxeFetchIsRetriedAndNothingSwingsUntilTheWaitLimit() {
        toBreak(); snap.restock.tool=0; snap.restock.toolFrom=20; toolTargetIsSlot3(); snap.inv.selected=0;
        var fetch=txn(tick()); fetch.finish(AtomResult.failed("noMenu"));
        var next=tick();
        var again=txn(next);
        assertNotNull(again,"retries the fetch");
        assertFalse(holds(next),"no swing while the pickaxe is still in the backpack");
        int limit=io.github.noncontextual.playerecho.brain.control.nav.MiningChoice.waitLimit(1), firstSwing=-1;
        for(int t=2;t<60 && firstSwing<0;t++) {
            if(again!=null) again.finish(AtomResult.failed("noMenu"));
            var out=tick();
            if(holds(out)) firstSwing=t;
            again=txn(out);
        }
        assertTrue(firstSwing>limit-2 && firstSwing<=limit+3,"swings with the hotbar only after the wait limit: tick "+firstSwing+" limit "+limit);
    }
    @Test void neverHoldsTheButtonWhileAnotherSlotIsSelected() {
        toBreak(); snap.restock.tool=1; snap.inv.selected=1;
        assertTrue(holds(tick()));
        // 别的技能换走了快捷栏几 tick：只要选格、不按左键（原版换手清进度，拿错的东西按住白敲）
        snap.inv.selected=6;
        for(int i=0;i<3;i++) {
            var out=tick();
            assertFalse(holds(out),"tick "+i);
            assertTrue(out.stream().anyMatch(x->new HotbarSlot(1).equals(x.get(Channel.HOTBAR)) && x.get(Channel.MOUSE_L)==Button.RELEASE));
        }
        snap.inv.selected=1;
        assertTrue(holds(tick()),"resumes once the tool is selected again");
        assertTrue(skill.working());
    }
    @Test void breakPatienceScalesWithTheTier() {
        assertEquals(120,ShulkerRestock.breakLimit(reaction(3)));
        assertEquals(160,ShulkerRestock.breakLimit(null));
        assertEquals(240,ShulkerRestock.breakLimit(reaction(0)));
    }
    @Test void boxNotBrokenWithinThePatienceFailsTheTripAndRemembersTheSite() {
        var fails=new AtomFailMemory(); var h=reaction(3);
        toBreak(); snap.restock.tool=1; snap.inv.selected=1;
        for(int i=0;i<ShulkerRestock.breakLimit(h);i++) assertEquals(Status.RUNNING,step(fails,h,new ArrayList<>()),"tick "+i);
        var out=new ArrayList<Intent>();
        assertEquals(Status.FAILURE,step(fails,h,out));
        assertFalse(holds(out)); assertFalse(skill.working());
        assertEquals("break",skill.takeAbandon().reason());
        assertTrue(ShulkerRestock.siteFailed(fails,new Vec3(1,0,0),snap.tick));
    }
    @Test void debugTraceReportsTheSlotUsedAndWhetherTheButtonWasHeld() {
        var lines=new ArrayList<String>(); var before=ShulkerRestock.debug;
        ShulkerRestock.debug=lines::add;
        try {
            toBreak(); snap.restock.tool=1; snap.inv.selected=6; tick();
            snap.inv.selected=1; tick();
        } finally { ShulkerRestock.debug=before; }
        assertTrue(lines.stream().anyMatch(l->l.startsWith("phase=BREAK") && l.contains("want=1 held=false") && l.contains("selected=6")),String.join("\n",lines));
        assertTrue(lines.stream().anyMatch(l->l.startsWith("phase=BREAK") && l.contains("want=1 held=true") && l.contains("selected=1")),String.join("\n",lines));
    }

    // ---- 地图里现成的潜影盒 / 末影箱（restock_gates_auto_1115 §四，作者 11-16） ----

    void mapAt(double dist) {
        snap.restock.mapSite=new Vec3(dist,0,0); snap.restock.mapStand=new Vec3(dist-1.5,0,.5); snap.restock.mapResource=4; snap.restock.mapDistance=dist;
    }
    @Test void anExistingChestInRangeIsWalkedToAndOpenedWithoutPlacingOrBreaking() {
        mapAt(8); snap.restock.near=false; snap.restock.boxAim=null;
        var walk=tick();
        assertTrue(skill.mapTrip(),"the existing chest wins over placing the carried box");
        assertEquals(snap.restock.mapStand,skill.returning(),"walks to the standing cell");
        assertNull(txn(walk),"no backpack fetch: nothing of its own is placed");
        snap.restock.near=true; snap.restock.canTouch=true; snap.restock.boxAim=new Vec3(8.5,.5,.5);
        snap.restock.takes=List.of(InvOp.takeShulkerResource(4),InvOp.takeShulkerResource(1));
        var open=tick(); var t=txn(open);
        assertNotNull(t); assertEquals(InvTxn.Menu.CONTAINER,t.menu());
        assertEquals(snap.restock.takes,t.clicks());
        assertTrue(open.stream().anyMatch(i->i.openBlock && i.get(Channel.MOUSE_R)==Button.CLICK),"a real right click on the chest");
        t.finish(AtomResult.DONE);
        var done=new ArrayList<Intent>(); var st=skill.tick(run,new SkillContext(snap,null,null,null,null,null),done::add);
        assertEquals(Status.SUCCESS,st); assertFalse(skill.working(),"taking ends the trip: no break, no pickup");
        assertFalse(holds(done));
    }
    @Test void inCombatOnlyAChestWithinSixBlocksIsUsedOtherwiseTheCarriedBoxIsPlacedAsBefore() {
        var far=new Snapshot.EnemyView(); far.dist=30; snap.targets.add(far);
        mapAt(10);
        assertFalse(skill.mapReady(snap,null),"in combat 10 blocks is beyond 6");
        assertNotNull(txn(tick())); assertTrue(skill.working()); assertFalse(skill.mapTrip(),"places its own box as before");
        var fresh=new ShulkerRestock(()->true,RANGE,PATIENCE);
        assertTrue(fresh.mapReady(snap,null)==false);
        mapAt(5); assertTrue(fresh.mapReady(snap,null),"within 6 blocks in combat");
        snap.targets.clear(); mapAt(16); assertTrue(fresh.mapReady(snap,null),"out of combat up to 16 blocks");
        mapAt(16.5); assertFalse(fresh.mapReady(snap,null));
        assertEquals(6,ShulkerRestock.mapRange(true)); assertEquals(16,ShulkerRestock.mapRange(false));
    }
    @Test void aMapTripThatCannotGoOnEndsWithNothingLeftBehind() {
        mapAt(8); snap.restock.near=false; tick(); assertTrue(skill.mapTrip());
        free[0]=false; tick();
        assertFalse(skill.working(),"hands taken: nothing was placed, the trip just ends");
        free[0]=true; snap.tick+=20; tick(); assertTrue(skill.mapTrip(),"tries again after 20 ticks");
        snap.restock.mapGone=true; tick(); assertFalse(skill.working(),"the chest is gone");
        snap.restock.mapGone=false; snap.tick+=20; tick(); assertTrue(skill.mapTrip());
        assertEquals(ShulkerRestock.Checkpoint.class,skill.checkpoint().getClass());
        assertEquals(0,skill.checkpoint().phase(),"a map trip is not carried across worlds");
        snap.tick+=ShulkerRestock.MAP_WALK+4; tick();
        assertFalse(skill.working(),"never reached the chest: given up");
        assertNotNull(skill.takeAbandon());
    }
}
