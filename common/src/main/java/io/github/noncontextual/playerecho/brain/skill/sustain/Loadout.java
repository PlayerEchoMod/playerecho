package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.control.ArmorPick;
import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.core.ItemCategories.Ctx;
import io.github.noncontextual.playerecho.brain.control.LoadoutPlan;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;

import java.util.Set;

/**
 * 背包整理（v3_contracts §9 设计 3、4；收编原锤列换装 MaceLoadout）：所有兵、两个视图都挂，维持类（姿态），不随当前需要切换。
 * 快捷栏与计划（LoadoutPlan）不符且安全时（地面、不在用物品、不滑翔、没穿着鞘翅、无界面、6 格内无看得见的目标、8 格内无敌、没在挨连击）开玩家背包，
 * 一次事务挪一件（拿起来源 → 点目标格 → 点回来源，被挤下来的东西回来源格），被打断就关背包放弃，下次安全再来。
 * 护甲补位（SKILLS.md §5.6，11-07）：护甲格空着、背包里有能补的 → 同一套安全条件下先穿上（一次一件，ArmorPick），不等 moving。
 * 应急（作者 11-05 夜选「没武器就当场开背包拿」）：有目标、快捷栏里没有本兵任何打法能用的武器、背包里有 → 不论安全与否只拿武器这一件，
 * 拿的途中挨打不放弃（只有超时放弃）；其余等安全再整理。
 * R3-15（AI 助手代定（11-05 夜，作者授权））：非应急整理只在不需要走的时候开始（{@link #moving}）——开着背包走不了路，原来归队 / 跟随途中也开，
 * 占着腿让命令段停下。事务没做成（失败、被放弃、一直被拒、界面关不上）都退避一段再试，不立刻重开。
 * R6-9：每笔事务带来源格复核（InvTxn.expect）：执行器点第一下前来源格已不是计划时那种东西（背包在计划与执行之间被换了）→ 关背包放弃（PREMISE_LOST source）
 * 不重做同一步：刚做成的一步（同一对格）在 BACKOFF tick 内又被算出来 = 有别人把它换回去了（r6a2：解饿取食物与整理来回换 11 / 7 两格），退避不跟着来回
 * 仪态高于保命（作者 11-08）：姿态车道还在摆手（Snapshot.handsSettling）时一笔都不开；主手归姿态车道（Snapshot.handMain 不是照常：仪态设了主手、或要扔喷隐身）时
 * 不开碰选中格的那一步（应急拿武器也一样），已交还没开背包的那一笔放弃。保命物必上（图腾 / 金苹果 / 珍珠进快捷栏）照排，只是不进 / 不出手上那一格
 */
public final class Loadout implements Skill {
    private int step;
    private long started;
    private boolean groundWings, urgent;
    /** 进行中的整理事务；结果出来前每 tick 重交 */
    private InvTxn txn;
    /** step 2 = 事务已结束或放弃、等界面关上；closingSince = 进 step 2 的 tick */
    private long closingSince;
    /** 退避：这一 tick 之前不开始新的一笔（没做成之后） */
    private long retryAt=Long.MIN_VALUE/2;
    /** 这一笔在挪哪两格（诊断） */
    private LoadoutPlan.Move current;
    /** 带事务的意图被仲裁拒掉的累计次数 / 上一 tick 看到的值 / 连续被拒的 tick 数 */
    private int denials, seenDenials, denyStreak;
    /** 上一笔做成的一步与做成的 tick（不重做同一步） */
    private LoadoutPlan.Move lastDone;
    private long lastDoneAt=Long.MIN_VALUE/2;
    /** 上一次报的"没开始"原因（只在变了时报） */
    private String skipWhy;
    private Listener listener=Listener.NONE;

    /** 非应急整理没做成后多久再试；应急拿武器 */
    /** 整理没做成的退避；应急拿武器按取物的重试规则（Fetch.RETRY_*：下一 tick 再试，同一步连续没做成才歇，hotbar_lru_1207 §2 #8） */
    static final int BACKOFF=40;
    private LoadoutPlan.Move urgentFailed;
    private int urgentFails;
    /** 事务连续被拒这么多 tick（从没交到输入层）就放弃；结束后界面这么多 tick 还没关上就不再等 */
    static final int DENY_LIMIT=5, CLOSE_LIMIT=20, TIMEOUT=100;

    /**
     * 诊断（[loadout] 行，宿主在 InputSession.debug 时打）：what = start / end / giveUp / skip；move = 这一笔挪哪两格（skip 为 null）；
     * why = start 的种类（arrange / wings / urgent）、end 的结果（done / 失败原因）、giveUp 与 skip 的原因
     */
    public interface Listener {
        void event(long tick, String what, LoadoutPlan.Move move, String why);

        Listener NONE = (tick, what, move, why) -> {};
    }

    public Loadout listener(Listener l){listener=l==null?Listener.NONE:l;return this;}

    public String id(){return "loadout";}
    public Set<Purpose> purposes(){return Set.of();}
    public boolean ready(SkillContext c){return true;}
    public double suitability(SkillContext c){return 1;}
    public Range effectiveRange(SkillContext c){return new Range(0,0);}
    public boolean countsForNear(){return false;}
    public SkillRun start(SkillContext c){throw new UnsupportedOperationException("mounted");}
    public Interruptibility interruptibility(SkillRun r){return active()?Interruptibility.NEVER:Interruptibility.ANY;}
    public boolean active(){return step>0;}
    /** 这一次是应急拿武器（GameTest 读） */
    public boolean urgent(){return active() && urgent;}
    /** 推进契约判卡死：放下事务回到空闲（开着的界面由菜单守卫 / 下一次整理关） */
    @Override public void forceEnd(Snapshot s){
        if(s!=null && step>0){listener.event(s.tick,"giveUp",current,"stall");backoff(s);}
        txn=null;step=0;
    }
    /** 被拒的事务没有交到输入层，下一 tick 照样重交（事务从头开始，不会半途重做） */
    public void denied(SkillRun r,Intent i){if(i.has(Channel.HOTBAR))denials++;}

    /**
     * 要不要走（R3-15，判"不需要移动"只在这一处）：命令层这一 tick 要走（commandMove）、归队承诺在（含归队前的停顿）、当前需要不是闲置也不是执行命令
     * （交战 / 避险 / 回血 / 补给都在动）——返回原因；不用走为 null。站定类命令到位了 commandMove 为假，可以整理
     */
    public static String moving(Snapshot s){
        if(s.commandMove)return "commandMove";
        if(s.ret.active())return "regroup";
        if(s.need!=Need.IDLE && s.need!=Need.COMMAND)return "need:"+s.need.key();
        // 补给盒这一趟没做完（放盒到捡回盒子）、寻路 20 tick 内在挖：取上来的镐还在用，不按计划换回背包（11-08 实机：取镐后 12–14 tick 整理把镐换回背包主区，盒子还没捡回来）
        if(s.restock.working)return "restock";
        if(s.host.opening)return "digging";
        return null;
    }
    @Override public int[] prefetchSlot(SkillContext c){
        Snapshot s=c.snap;
        var inv=LoadoutPlan.Inv.of(s).hold(s.inv.returnTo).hold(s.heldSlot());
        var ctx=Ctx.of(s,c.habit,false,inv.kinds);
        if(s.mace.wearingElytra)
            for(int i=9;i<36;i++)if(ItemCategories.get().armor(inv.kinds[i]))inv.kinds[i]=null;
        // 计划里放进此刻空着的快捷栏格、来源在背包主区的第一格（不看计划下一步：下一步可能是快捷栏内部挪格）
        int[] perm=LoadoutPlan.plan(inv,ctx).perm();
        for(int h=0;h<9;h++)if(s.inv.mainKinds[h]==null && h!=s.mace.backpackFlex && perm[h]>=9 && perm[h]<36 && s.inv.mainKinds[perm[h]]!=null)return new int[]{perm[h],h};
        return null;
    }
    public Status tick(SkillRun r,SkillContext c,IntentSink out){
        Snapshot s=c.snap;
        boolean combo=s.self.hitsInRow>0;
        if(denials!=seenDenials){denyStreak+=denials-seenDenials;seenDenials=denials;}
        else denyStreak=0;
        if(step==0){
            if(s.tick<retryAt)return Status.RUNNING;
            if(s.handsSettling()){skip(s,null,"posture");return Status.RUNNING;}
            // 逃命时不开背包（red_ledger §7，AI 助手代定）：上一次决策授予了 ESCAPE 以上的捆（防爆、拉开、防锤……）时不开始穿甲 / 整理 / 应急取武器——
            // 背包界面开着原版不认移动键，防爆跑到一半穿甲站住 7 tick（AC-BLAST-3 盐 0：离目标 4.4 格停下，第一辆落地时 6.3 格）
            if(s.compose.escape){skip(s,null,"escape");return Status.RUNNING;}
            groundWings=s.mace.elytraHotbar<0 && s.mace.elytraInv>=0
                    && s.inv.cursorEmpty && s.inv.slotLock==0
                    && io.github.noncontextual.playerecho.brain.skill.reflex.GroundElytraPreference.desired(s,c.habit);
            var inv=LoadoutPlan.Inv.of(s);
            var ctx=Ctx.of(s,c.habit,groundWings,inv.kinds);
            LoadoutPlan.Move move=s.target()!=null?LoadoutPlan.weapon(inv,ctx):null;
            urgent=move!=null;
            boolean returning=!urgent && s.inv.returnFrom>=0;
            if(touchesHand(s,move)){skip(s,move,"posture");return Status.RUNNING;}
            if(urgent){
                // 应急只看点不点得了：别的背包事务 / 界面开着、光标上有东西、换副手按键序列在走，都等它完
                if(s.descend.screenOpen || s.mace.inventoryBusy || !s.inv.cursorEmpty || s.inv.slotLock!=0)return Status.RUNNING;
            }else{
                ArmorPick.Pick wear=s.need==Need.AVOID?null:ArmorPick.next(s.wear);
                if(!s.self.onGround || s.self.usingItem || s.self.gliding || s.descend.screenOpen || s.mace.inventoryBusy
                        || s.target()!=null && s.target().located() && s.target().dist<6 || enemyNear(s,8) || combo&&(wear!=null || !groundWings))return Status.RUNNING;
                // 护甲补位（SKILLS.md §5.6，11-07）先于整理快捷栏；同一套安全条件，不等 moving（缺一件甲比停下几 tick 要紧），只在避险跑路时不穿
                if(wear!=null){
                    skipWhy=null;
                    step=1;started=s.tick;current=null;groundWings=false;denyStreak=0;
                    listener.event(s.tick,"start",null,"armor:"+ArmorPick.NAMES[wear.equip()]);
                    int from=screen(wear.from());
                    txn=ArmorPick.wear(from,wear.equip());
                    String kind=s.inv.mainKinds[wear.from()];
                    if(kind!=null)txn.expect(from,kind);
                    emit(r,out,txn);
                    MaceKit.keys(r,out,0,0,false,false);
                    return Status.RUNNING;
                }
                if(s.need!=Need.AVOID && !s.restock.working && !s.host.opening){
                    WindCraft.Plan craft=WindCraft.plan(s,moving(s)==null);
                    if(craft!=null){
                        skipWhy=null;
                        step=1;started=s.tick;current=null;groundWings=false;denyStreak=0;
                        listener.event(s.tick,"start",null,"craft:wind");
                        txn=craft.txn();
                        emit(r,out,txn);
                        MaceKit.keys(r,out,0,0,false,false);
                        return Status.RUNNING;
                    }
                }
                if(s.mace.wearingElytra)return Status.RUNNING;
                String why=moving(s);
                if(why!=null){skip(s,null,why);return Status.RUNNING;}
                s.inv.releasePrefetch=inv.borrowed!=0;
                if(returning){
                    move=new LoadoutPlan.Move(s.inv.returnFrom,s.inv.returnTo);
                    if(LoadoutPlan.retain(inv,ctx,move)){
                        s.inv.forgetLoan=move.to();
                        inv.borrowed&=~(1<<move.to());
                        returning=false;
                    }else if(inv.held[move.to()] || touchesHand(s,move) || !s.mainHeld() && move.to()==s.inv.slotOf(ItemIds.SWORD)){
                        // EquipmentNormalizer.moveItem requests the sword again as soon as it leaves the hotbar.
                        inv.hold(move.to());
                        returning=false;
                    }
                }
                if(!returning)move=LoadoutPlan.plan(inv,ctx).next();
                if(move==null){skipWhy=null;return Status.RUNNING;}
                if(touchesHand(s,move)){skip(s,move,"posture");return Status.RUNNING;}
                if(!returning && move.equals(lastDone) && s.tick-lastDoneAt<=BACKOFF){
                    listener.event(s.tick,"skip",move,"repeat");
                    lastDone=null;backoff(s);return Status.RUNNING;
                }
            }
            skipWhy=null;
            step=1;started=s.tick;current=move;denyStreak=0;
            listener.event(s.tick,"start",move,urgent?"urgent":returning?"return":groundWings?"wings":"arrange");
            // 应急拿武器走取物原子（hotbar_v2 §2：开 → 换到计划给的格 → 关，inv.fetchTicks tick）；整理（B 批前照旧）拿起来源格 → 点目标格 → 点回来源格
            int from=screen(move.from()),to=screen(move.to());
            if(returning || urgent){
                txn=Fetch.of(from,move.to(),Fetch.ticks(c.habit),returning?"return":"weapon",null).txn();
                if(returning)txn.work(InvTxn.Work.RETURN);
            }else txn=InvTxn.player(InvOp.pickup(from),InvOp.pickup(to),InvOp.pickup(from));
            // R6-9：计划按这一 tick 的快照算，执行器点第一下前复核来源格还是这种东西，不是（背包刚被换过）就关背包放弃、退避后按新背包重算
            String kind=s.inv.mainKinds[move.from()];
            if(kind!=null)txn.expect(from,kind);
            emit(r,out,txn);
        }else if(step==2){
            closing(r,s,out);
        }else if(txn==null || txn.finished()){
            // 事务结束（成功 / 失败 / 被放弃都已关上界面）：等界面确实关了再空闲，下次没人时再整理；没做成的退避
            AtomResult res=txn==null?null:txn.result();
            boolean done=res!=null && res.done();
            listener.event(s.tick,"end",current,done?"done":res==null?"lost":res.kind()+" "+res.reason());
            if(!done)backoff(s);
            else{lastDone=txn.work()==InvTxn.Work.RETURN?null:current;lastDoneAt=s.tick;}
            txn=null;step=2;closingSince=s.tick;
            closing(r,s,out);
        }else{
            // 整理到一半有敌人走近 / 挨了敌人一下 / 太久 / 一直交不到输入层：关背包放弃，不站着点格子；应急拿武器不看前三样
            // 交了还没开背包（被拒着重交）时姿态车道开始摆手 / 选中格换到了这一步碰的格：放弃，不往手上那格放东西
            String quit=!s.descend.screenOpen && (s.handsSettling() || touchesHand(s,current))?"posture"
                    :s.tick-started>TIMEOUT?"timeout":denyStreak>=DENY_LIMIT?"denied":urgent?null
                    :(groundWings?!s.self.onGround || s.self.hurtTime>0 || s.self.freshHit || s.self.hp<s.self.maxHp:combo)?"hit"
                    :enemyNear(s,4)?"enemyNear":null;
            if(quit!=null){
                listener.event(s.tick,"giveUp",current,quit);
                backoff(s);
                txn=null;step=2;closingSince=s.tick;
                emit(r,out,InvOp.CLOSE);
                if(!s.descend.screenOpen)step=0;
            }
            else emit(r,out,txn);
        }
        if(active())MaceKit.keys(r,out,0,0,false,false);
        return Status.RUNNING;
    }
    /** 等界面关上：关了就空闲；CLOSE_LIMIT tick 还没关（别的界面、菜单守卫在管）就不再占着腿等，退避 */
    private void closing(SkillRun r,Snapshot s,IntentSink out){
        if(!s.descend.screenOpen){step=0;return;}
        if(s.tick-closingSince>CLOSE_LIMIT){
            listener.event(s.tick,"giveUp",current,"closeStuck");
            backoff(s);step=0;return;
        }
        emit(r,out,InvOp.CLOSE);
    }
    private void backoff(Snapshot s){
        if(!urgent){retryAt=s.tick+BACKOFF;return;}
        urgentFails=current!=null && current.equals(urgentFailed)?urgentFails+1:1;
        urgentFailed=current;
        if(urgentFails>=Fetch.RETRY_FAILS){retryAt=s.tick+Fetch.RETRY_TICKS;urgentFails=0;}
        else retryAt=s.tick+1;
    }
    /** 没开始的原因（只在变了时报） */
    private void skip(Snapshot s,LoadoutPlan.Move move,String why){
        if(!why.equals(skipWhy))listener.event(s.tick,"skip",move,why);
        skipWhy=why;
    }
    /** 仪态高于保命（作者 11-08）：主手归姿态车道时，这一步碰不碰选中格（放进去 / 拿出来都算换手上的东西） */
    static boolean touchesHand(Snapshot s,LoadoutPlan.Move m){
        int held=s.heldSlot();
        return m!=null && held>=0 && (m.from()==held || m.to()==held);
    }
    /** PlayerScreenHandler 格号：背包主区 9–35 同号，快捷栏 0–8 = 36–44 */
    private static int screen(int slot){return slot<9?36+slot:slot;}
    /** 目标以外的敌人（锤视图的 others；没锤的兵不扫 others，读选择器的其余目标）近于 r */
    private static boolean enemyNear(Snapshot s,double r){
        for(Snapshot.EnemyView e:s.mace.others)if(e.dist<r)return true;
        for(int i=1;i<s.targets.size();i++){var e=s.targets.get(i);if(e.located() && e.dist<r)return true;}
        return false;
    }
    private void emit(SkillRun r,IntentSink out,Object op){out.submit(Intent.of(r).put(Channel.HOTBAR,op).put(Channel.MOUSE_L,Button.RELEASE).put(Channel.MOUSE_R,Button.RELEASE));}
}
