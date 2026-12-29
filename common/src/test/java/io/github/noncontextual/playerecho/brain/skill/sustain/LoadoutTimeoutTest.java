package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/**
 * S2-6（first_principles_1104）：整理改为提交一个背包事务（invTxn），开 / 点 / 关的节奏归输入层，所以这里断言的是事务内容与占用，
 * 不再是逐 tick 的 OPEN / PICKUP / CLOSE 序列；取哪格放哪格（来源格 → 快捷栏目标格 → 点回来源格）不变。
 */
class LoadoutTimeoutTest {
    private final Snapshot s=new Snapshot();
    private final Loadout skill=new Loadout();
    private final SkillRun run=new SkillRun(skill,null,Band.MAIN,0,0,null);
    private final HabitView habit=new HabitView(){
        public double num(String key,double fallback){return key.equals("tier.quickSwap")?3:fallback;}
        public String str(String key,String fallback){return fallback;}
    };
    private final SkillContext context=new SkillContext(s,null,null,habit,null,Rng.seeded(1));
    private List<Object> tick(long tick){
        s.tick=tick;var operations=new ArrayList<Object>();
        skill.tick(run,context,i->{if(i.has(Channel.HOTBAR) && !(i.get(Channel.HOTBAR) instanceof HotbarSlot))operations.add(i.get(Channel.HOTBAR));});
        return operations;
    }
    private InvTxn start(){
        brokenHelmet();
        var first=tick(0);
        assertEquals(1,first.size());
        assertTrue(skill.active());
        return assertInstanceOf(InvTxn.class,first.getFirst());
    }
    @Test void timeoutClosesOnceAndReleasesMountedGateAfterNativeClose(){
        var txn=start();
        s.descend.screenOpen=true;
        assertSame(txn,tick(1).getFirst(),"unfinished transaction is resubmitted to keep the channel");
        assertEquals(List.of(InvOp.CLOSE),tick(101));assertTrue(skill.active());
        assertEquals(Interruptibility.NEVER,skill.interruptibility(run));
        s.descend.screenOpen=false;
        tick(102);
        assertFalse(skill.active(),"Engage/lift's !loadout.active gate must reopen");
        assertEquals(Interruptibility.ANY,skill.interruptibility(run));
    }
    @Test void dangerCancellationClosesAndFinishes(){
        start();s.descend.screenOpen=true;s.self.hitsInRow=1;
        assertEquals(List.of(InvOp.CLOSE),tick(2));
        s.descend.screenOpen=false;
        tick(3);assertFalse(skill.active());
    }
    @Test void completedTransactionReleasesTheSkill(){
        var txn=start();
        txn.finish(AtomResult.DONE);
        assertTrue(tick(1).isEmpty());assertFalse(skill.active());
    }
    @Test void failedTransactionAlsoReleasesAfterTheScreenIsClosed(){
        var txn=start();
        txn.finish(AtomResult.failed("noEffect 9"));
        s.descend.screenOpen=true;
        assertEquals(List.of(InvOp.CLOSE),tick(1));assertTrue(skill.active());
        s.descend.screenOpen=false;
        assertTrue(tick(2).isEmpty());assertFalse(skill.active());
    }
    @Test void deniedTransactionKeepsOwnershipAndIsResubmitted(){
        var txn=start();
        skill.denied(run,Intent.of(run).put(Channel.HOTBAR,txn));
        assertSame(txn,tick(1).getFirst());
        assertTrue(skill.active(),"a denied transaction keeps its owner");
        assertEquals(Interruptibility.NEVER,skill.interruptibility(run));
    }
    /** v3_contracts §9 设计 4：有目标、快捷栏没武器 → 不论安全只拿武器；拿的途中挨打不放弃 */
    @Test void emergencyFetchesTheSwordUnderFireAndIsNotCancelledByHits(){
        var soldier=new Loadout();var r=new SkillRun(soldier,null,Band.MAIN,0,0,null);
        s.self.onGround=false;s.self.hitsInRow=2;
        String[] hot={null,null,"APPLE","TOTEM","BLOCKS","PEARL",null,null,"FOOD"};
        System.arraycopy(hot,0,s.inv.mainKinds,0,9);s.inv.mainKinds[20]="SWORD";s.inv.mainKinds[21]="AXE";s.mace.emptySlot=0;
        var target=new Snapshot.EnemyView();target.visible=true;target.dist=2;s.targets.add(target);
        var ops=new ArrayList<Object>();
        soldier.tick(r,context,i->{if(i.has(Channel.HOTBAR) && !(i.get(Channel.HOTBAR) instanceof HotbarSlot))ops.add(i.get(Channel.HOTBAR));});
        var txn=assertInstanceOf(InvTxn.class,ops.getFirst());
        // hotbar_v2 §2：应急拿武器走取物原子，一笔 SWAP 换到计划给的格（原来是 拿起 20 → 点 36 → 点回 20）
        assertEquals(List.of(InvOp.swapPlayer(20,0)),txn.clicks(),"only the sword, into slot 0");
        assertTrue(soldier.urgent());
        s.descend.screenOpen=true;s.self.hurtTime=5;s.tick=1;ops.clear();
        soldier.tick(r,context,i->{if(i.has(Channel.HOTBAR) && !(i.get(Channel.HOTBAR) instanceof HotbarSlot))ops.add(i.get(Channel.HOTBAR));});
        assertSame(txn,ops.getFirst(),"being hit does not cancel the emergency fetch");
        s.tick=101;ops.clear();
        soldier.tick(r,context,i->{if(i.has(Channel.HOTBAR) && !(i.get(Channel.HOTBAR) instanceof HotbarSlot))ops.add(i.get(Channel.HOTBAR));});
        assertEquals(List.of(InvOp.CLOSE),ops,"the timeout still closes it");
    }
    @Test void emergencyWaitsOnlyForTheInventoryItself(){
        var soldier=new Loadout();var r=new SkillRun(soldier,null,Band.MAIN,0,0,null);
        s.inv.mainKinds[20]="SWORD";s.mace.emptySlot=0;s.mace.inventoryBusy=true;
        var target=new Snapshot.EnemyView();target.visible=true;target.dist=2;s.targets.add(target);
        var ops=new ArrayList<Object>();
        soldier.tick(r,context,i->{if(i.get(Channel.HOTBAR) instanceof InvTxn t)ops.add(t);});
        assertTrue(ops.isEmpty(),"another backpack transaction is still running");
        s.mace.inventoryBusy=false;s.inv.mainKinds[3]="SWORD";
        soldier.tick(r,context,i->{if(i.get(Channel.HOTBAR) instanceof InvTxn t)ops.add(t);});
        assertTrue(ops.isEmpty(),"a sword on the hotbar is a usable weapon; with the target in reach the rest waits");
    }
    /** 头盔碎了、背包 20 有一顶；地面、附近没人 */
    private Loadout helmetInBackpack(List<String> events){
        brokenHelmet();
        return new Loadout()
                .listener((tick,what,move,why)->events.add(tick+" "+what+" "+(move==null?"-":move.from()+">"+move.to())+" "+why));
    }
    private List<InvTxn> txns(Loadout l,SkillRun r,long tick){
        s.tick=tick;var ops=new ArrayList<InvTxn>();
        l.tick(r,context,i->{if(i.get(Channel.HOTBAR) instanceof InvTxn t)ops.add(t);});
        return ops;
    }
    @Test void movingReasons(){
        s.commandMove=true;assertEquals("commandMove",Loadout.moving(s));
        s.commandMove=false;s.ret.begin(1,ReturnCommitment.Reason.TARGET_LOST);assertEquals("regroup",Loadout.moving(s));
        s.ret.end();s.need=Need.FIGHT;assertEquals("need:fight",Loadout.moving(s));
        s.need=Need.COMMAND;s.restock.working=true;assertEquals("restock",Loadout.moving(s));
        s.restock.working=false;s.host.opening=true;assertEquals("digging",Loadout.moving(s));
        s.host.opening=false;assertNull(Loadout.moving(s),"a standing command that arrived");
    }
    /** 没做成（这里：输入层报失败）→ 关上界面后退避 BACKOFF tick，不在下一 tick 立刻重开同一笔 */
    @Test void aFailedTransactionBacksOffInsteadOfReopeningNextTick(){
        var events=new ArrayList<String>();var l=helmetInBackpack(events);var r=new SkillRun(l,null,Band.MAIN,0,0,null);
        var txn=txns(l,r,0).getFirst();
        txn.finish(AtomResult.failed("noEffect 20"));
        assertTrue(txns(l,r,1).isEmpty());assertFalse(l.active());
        assertTrue(events.contains("1 end - FAILED noEffect 20")||events.stream().anyMatch(e->e.startsWith("1 end - ")&&e.contains("noEffect")),events.toString());
        for(long t=2;t<1+Loadout.BACKOFF;t++)assertTrue(txns(l,r,t).isEmpty(),"backing off at "+t);
        assertEquals(1,txns(l,r,1+Loadout.BACKOFF).size(),"tries again after the backoff");
    }

    /** 一直被仲裁拒掉（从没交到输入层）DENY_LIMIT tick 就放弃，不占着腿等到 100 tick 超时 */
    @Test void aTransactionDeniedEveryTickIsGivenUp(){
        var events=new ArrayList<String>();var l=helmetInBackpack(events);var r=new SkillRun(l,null,Band.MAIN,0,0,null);
        var txn=txns(l,r,0).getFirst();
        long t=1;
        for(;t<=Loadout.DENY_LIMIT;t++){
            l.denied(r,Intent.of(r).put(Channel.HOTBAR,txn));
            txns(l,r,t);
        }
        assertFalse(l.active(),"given up after "+Loadout.DENY_LIMIT+" denied ticks");
        assertTrue(events.stream().anyMatch(e->e.contains("giveUp - denied")),events.toString());
        assertTrue(txns(l,r,t).isEmpty(),"and backs off");
    }
    /** 结束后界面一直关不上（别的界面 / 菜单守卫在管）：CLOSE_LIMIT tick 后不再占着腿等 */
    @Test void aScreenThatDoesNotCloseIsNotWaitedForForever(){
        var events=new ArrayList<String>();var l=helmetInBackpack(events);var r=new SkillRun(l,null,Band.MAIN,0,0,null);
        var txn=txns(l,r,0).getFirst();
        txn.finish(AtomResult.DONE);s.descend.screenOpen=true;
        long t=1;
        for(;t<=1+Loadout.CLOSE_LIMIT && l.active();t++)txns(l,r,t);
        txns(l,r,t);
        assertFalse(l.active());
        assertTrue(events.stream().anyMatch(e->e.contains("giveUp - closeStuck")),events.toString());
    }
    /** R6-9：整理与应急的事务都带来源格复核（界面格号 + 计划时那一格的种类）；执行器点第一下前来源变了报 PREMISE_LOST source，整理照没做成退避 */
    @Test void everyTransactionCarriesItsSourceForTheExecutionRecheck(){
        var events=new ArrayList<String>();var l=helmetInBackpack(events);var r=new SkillRun(l,null,Band.MAIN,0,0,null);
        var txn=txns(l,r,0).getFirst();
        assertEquals(20,txn.expectSlot());assertEquals("ARMOR",txn.expectKind());
        txn.finish(AtomResult.premiseLost("source 20"));
        assertTrue(txns(l,r,1).isEmpty());assertFalse(l.active(),"a changed source gives the move up");
        assertTrue(events.stream().anyMatch(e->e.startsWith("1 end - ")&&e.contains("source 20")),events.toString());
        assertTrue(txns(l,r,2).isEmpty(),"and backs off before planning again");
        var u=helmetInBackpack(new ArrayList<>());var ur=new SkillRun(u,null,Band.MAIN,0,0,null);
        s.inv.mainKinds[0]=s.inv.mainKinds[1]=null;s.inv.mainKinds[21]="MACE";
        var target=new Snapshot.EnemyView();target.visible=true;target.dist=2;s.targets.add(target);
        var fetch=txns(u,ur,3).getFirst();
        assertTrue(u.urgent());
        assertEquals(21,fetch.expectSlot(),"the emergency weapon fetch is rechecked too");assertEquals("MACE",fetch.expectKind());
    }

    // ---- 护甲补位（SKILLS.md §5.6 护甲一条，11-07 玩家群「装备爆了也不会换上」） ----

    private Loadout soldier(){return new Loadout();}
    /** 头盔格空着、背包 20 有一顶钻石头盔；快捷栏是排好的士兵格（整理没有要挪的） */
    private void brokenHelmet(){
        s.self.onGround=true;
        String[] hot={"SWORD","AXE","APPLE","TOTEM","BLOCKS","PEARL",null,null,"FOOD"};
        System.arraycopy(hot,0,s.inv.mainKinds,0,9);s.mace.emptySlot=6;
        s.inv.mainKinds[20]="ARMOR";
        s.wear.open[0]=true;s.wear.fits[20]=0;s.wear.points[20]=3;s.wear.toughness[20]=2;s.wear.durability[20]=363;
    }
    @Test void anEmptyHelmetSlotIsFilledFromThePackWhenSafe(){
        brokenHelmet();
        var l=soldier();var r=new SkillRun(l,null,Band.MAIN,0,0,null);
        var ops=txns(l,r,0);
        assertEquals(1,ops.size());
        assertEquals(List.of(InvOp.pickup(20),InvOp.pickup(5),InvOp.pickup(20)),ops.getFirst().clicks(),"pick up the helmet, click the head slot, click back (no-op)");
        assertEquals(20,ops.getFirst().expectSlot(),"the source is rechecked before the first click");
        assertTrue(l.active());assertFalse(l.urgent());
    }
    @Test void armourWaitsWhileAnEnemyIsCloseAndGoesOnAfterwards(){
        brokenHelmet();
        var l=soldier();var r=new SkillRun(l,null,Band.MAIN,0,0,null);
        var target=new Snapshot.EnemyView();target.visible=true;target.dist=1.5;s.targets.add(target);
        assertTrue(txns(l,r,0).isEmpty(),"a visible target within 6 blocks keeps the inventory shut");
        target.dist=7;var other=new Snapshot.EnemyView();other.dist=5;s.mace.others.add(other);
        assertTrue(txns(l,r,1).isEmpty(),"another enemy within 8 blocks keeps it shut too");
        s.mace.others.clear();s.self.hitsInRow=1;
        assertTrue(txns(l,r,2).isEmpty(),"being comboed keeps it shut");
        s.tick=100;s.self.hitsInRow=0;
        var ops=txns(l,r,100);
        assertEquals(List.of(InvOp.pickup(20),InvOp.pickup(5),InvOp.pickup(20)),ops.getFirst().clicks(),"safe again: the helmet goes on");
    }
    @Test void armourDoesNotWaitForTheUnitToStopButNotWhileFleeing(){
        brokenHelmet();
        var l=soldier();var r=new SkillRun(l,null,Band.MAIN,0,0,null);
        s.need=Need.AVOID;
        assertTrue(txns(l,r,0).isEmpty(),"running away: no inventory");
        s.need=Need.COMMAND;s.commandMove=true;
        assertEquals(1,txns(l,r,1).size(),"following the leader does not hold back a missing helmet");
    }
    @Test void aHitWhileEquippingClosesTheInventoryAndBacksOff(){
        brokenHelmet();
        var l=soldier();var r=new SkillRun(l,null,Band.MAIN,0,0,null);
        txns(l,r,0);
        s.descend.screenOpen=true;s.self.hitsInRow=1;
        var ops=new ArrayList<Object>();s.tick=1;
        l.tick(r,context,i->{if(i.has(Channel.HOTBAR))ops.add(i.get(Channel.HOTBAR));});
        assertEquals(List.of(InvOp.CLOSE),ops);
        s.descend.screenOpen=false;s.self.hitsInRow=0;
        txns(l,r,2);assertFalse(l.active());
        assertTrue(txns(l,r,3).isEmpty(),"backs off instead of reopening next tick");
        assertEquals(1,txns(l,r,2+Loadout.BACKOFF).size(),"tries again after the back-off");
    }
    /** 穿着鞘翅（kit 设计或地面穿鞘翅）时胸甲格不空 = 不补；别的空格照补，不受「穿着鞘翅不整理」那一条挡 */
    @Test void wearingElytraStillFillsAnEmptyHelmetButNeverTheChest(){
        brokenHelmet();
        s.mace.wearingElytra=true;s.wear.fits[22]=1;s.wear.points[22]=8;s.inv.mainKinds[22]="ARMOR";
        var l=soldier();var r=new SkillRun(l,null,Band.MAIN,0,0,null);
        var ops=txns(l,r,0);
        assertEquals(InvOp.pickup(5),ops.getFirst().clicks().get(1),"the head slot, not the chest slot (6)");
    }




}
