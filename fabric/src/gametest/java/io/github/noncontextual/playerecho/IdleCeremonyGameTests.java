package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.SquadSelectors;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/**
 * 原闲置仪式的三条（立正 / 蹲起、举盾、没有盾）在仪态下照跑（stance_v3 §4；原 AC-CEREMONY-2-7）：真军队命令、不挪兵。立正 = 仪态全默认；
 * 举盾 = 副手盾 + 右键长按（主手照常，真的格挡 isBlocking），蹲起 = 蹲键点按；没有盾时副手空手（图腾进背包，件数守恒）。
 * 仪态清回默认后照常跟随、副手图腾回来。原「仪式中站定不动 / 不跳」随仪式档撤掉（stance_v3 §1），这里闲置钉成 stand
 */
public class IdleCeremonyGameTests {
    private static final Ceremony STAND = Ceremony.DEFAULT, CROUCH = Ceremony.DEFAULT.withCrouch(Ceremony.Crouch.TAP), SHIELD = Ceremony.DEFAULT.withRight(Ceremony.Press.HOLD);
    private static final Ceremony.Equip HANDS = Ceremony.Equip.DEFAULT, SHIELD_HAND = Ceremony.Equip.DEFAULT.withOff(Ceremony.Hold.SHIELD);

    @GameTest(environment="fakesoldiers-gametest:ac_idle_ceremony_actions",structure="fakesoldiers-gametest:arena_open",maxTicks=1800)
    public void standingAndSynchronizedCrouchYieldToFollowing(GameTestHelper ctx){run(ctx,false,true);}
    @GameTest(environment="fakesoldiers-gametest:ac_idle_ceremony_shields",structure="fakesoldiers-gametest:arena_open",maxTicks=1800)
    public void inventoryShieldsUseTheFetchAtomAndRestoreTotems(GameTestHelper ctx){run(ctx,true,true);}
    @GameTest(environment="fakesoldiers-gametest:ac_idle_ceremony_no_shield",structure="fakesoldiers-gametest:arena_open",maxTicks=1800)
    public void missingShieldsDoNotCreateItemsOrBlockFollowing(GameTestHelper ctx){run(ctx,true,false);}

    private static Snapshot snap(BotUnit u){return BrainProbe.of(u).legacy("shadow.snap",Snapshot.class);}

    private static void run(GameTestHelper ctx,boolean shield,boolean supplies){
        var army=LeaderArmy.nul();var old=army.ceremoniesCopy();var oldEquips=army.equips.clone();
        Runnable restore=()->{army.ceremonies(old);System.arraycopy(oldEquips,0,army.equips,0,army.equips.length);WorldState.save();};
        int[] phase={0},since={0},stable={0},down={0},up={0};
        boolean[] reRaised={false};
        var before=new HashMap<UUID,Vec3>();var names=new ArrayList<String>();
        LeaderPanelGameTests.run(ctx,shield?(supplies?"gt_cer_shield":"gt_cer_no_shield"):"gt_cer_actions",(leader,tick)->{
            try{
                var server=ctx.getLevel().getServer();
                ctx.assertTrue(tick<1700,"ceremony must complete its bounded action window");
                if(phase[0]==0){
                    if(tick<3)return false;
                    var at=ctx.absoluteVec(new Vec3(30.5,1,30.5));
                    leader.teleportTo(ctx.getLevel(),at.x,at.y,at.z,Set.of(),0,0,false);
                    for(int i=0;i<3;i++){
                        ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),ctx.absoluteVec(new Vec3(24.5+i*4,1,25.5)),0,TroopFixture.SOLDIER,leader.getUUID(),false),"spawn actual army soldier");
                        names.add(BotSpawning.lastSpawned);
                    }
                    phase[0]=1;return false;
                }
                var actors=new ArrayList<ServerPlayer>();var units=new ArrayList<BotUnit>();
                for(String name:names){
                    var u=NullArmy.units().get(name);var p=server.getPlayerList().getPlayerByName(name);
                    if(phase[0]==1&&(u==null||p==null||p.tickCount<3))return false;
                    ctx.assertTrue(u!=null&&p!=null&&p.isAlive(),"retain all original native actors");units.add(u);actors.add(p);
                }
                if(phase[0]==1){
                    for(int i=0;i<actors.size();i++){
                        var p=actors.get(i);p.getInventory().clearContent();
                        p.getInventory().setItem(0,new ItemStack(Items.NETHERITE_SWORD));
                        p.getInventory().setItem(4,new ItemStack(Items.COOKED_BEEF,64));
                        p.setItemSlot(EquipmentSlot.OFFHAND,new ItemStack(Items.TOTEM_OF_UNDYING));
                        if(supplies)p.getInventory().setItem(9,new ItemStack(Items.SHIELD));
                        units.get(i).habits.profile().override("offhand.default","totem");
                        units.get(i).habits.profile().override("idle.style","stand");units.get(i).habits.profile().override("idle.shieldLove",0);
                    }
                    select(ctx,leader,shield?SHIELD:STAND,shield?SHIELD_HAND:HANDS);since[0]=tick;phase[0]=2;return false;
                }
                if(phase[0]==5){
                    boolean lowered=true;
                    for(int i=0;i<actors.size();i++){
                        var p=actors.get(i);var u=units.get(i);
                        lowered&=snap(u).ceremony.settings.equals(STAND)&&!p.isUsingItem();
                        ctx.assertTrue(count(p,Items.SHIELD)==1&&count(p,Items.TOTEM_OF_UNDYING)==1,"stationary setting change conserves real shield and totem");
                    }
                    stable[0]=lowered?stable[0]+1:0;
                    ctx.assertTrue(tick-since[0]<80,"dropping the shield setting must lower every ceremony shield without moving the leader");
                    if(stable[0]>=20){
                        select(ctx,leader,SHIELD,SHIELD_HAND);reRaised[0]=true;phase[0]=2;stable[0]=0;
                    }
                    return false;
                }
                Ceremony wanted=shield?SHIELD:phase[0]==2?STAND:CROUCH;
                if(shield&&supplies&&tick%100==0)for(int i=0;i<actors.size();i++){
                    var p=actors.get(i);var s=snap(units.get(i));
                    SoldierGameTests.log("AC-CEREMONY-DIAG t=%d phase=%d actor=%s active=%s need=%s lock=%d bag=%s menu=%s main=%s off=%s blocking=%s offFrom=%d busy=%s",tick,phase[0],p.getName().getString(),s.ceremony.settings.right(),s.need,s.inv.slotLock,HostFetch.of(p).busy(),p.containerMenu.getClass().getSimpleName(),p.getMainHandItem().getItem(),p.getOffhandItem().getItem(),p.isBlocking(),s.ceremony.offFrom,s.mace.inventoryBusy);
                }
                if(phase[0]==2||phase[0]==3){
                    boolean active=true;
                    // 仪态随时生效，走在路上也生效：站定的检查从到站后算（同原闲置仪式只在到站后生效的口径）
                    for(int i=0;i<units.size();i++){
                        var u=units.get(i);var o=u.order();
                        active&=snap(u).ceremony.settings.equals(wanted)&&snap(u).need==io.github.noncontextual.playerecho.brain.core.Need.IDLE
                                &&o!=null&&!o.move()&&actors.get(i).onGround();
                    }
                    if(shield&&supplies)for(var p:actors)active&=p.isBlocking()&&p.getOffhandItem().is(Items.SHIELD);
                    stable[0]=active?stable[0]+1:0;
                    if(!active)return false;
                    for(var p:actors){
                        ctx.assertTrue(p.onGround()&&!p.isFallFlying(),"the posture remains supported on the ground");
                        if(shield)ctx.assertTrue(count(p,Items.SHIELD)==(supplies?1:0)&&count(p,Items.TOTEM_OF_UNDYING)==1,"existing shield/totem inventory must be conserved");
                    }
                    if(!shield&&phase[0]==3){
                        boolean allDown=actors.stream().allMatch(p->p.getLastClientInput().shift());
                        boolean allUp=actors.stream().noneMatch(p->p.getLastClientInput().shift());
                        if(allDown)down[0]++;if(allUp)up[0]++;
                    }
                    if(stable[0]<80)return false;
                    if(shield&&supplies&&!reRaised[0]){
                        select(ctx,leader,STAND,HANDS);phase[0]=5;stable[0]=0;since[0]=tick;return false;
                    }
                    if(!shield&&phase[0]==2){select(ctx,leader,CROUCH,HANDS);phase[0]=3;stable[0]=0;return false;}
                    if(!shield)ctx.assertTrue(down[0]>0&&up[0]>0,"all members must actually press and release crouch on a shared beat");
                    select(ctx,leader,Ceremony.DEFAULT,HANDS);
                    before.clear();for(var p:actors)before.put(p.getUUID(),p.position());
                    var target=leader.position().add(14,0,0);leader.teleportTo(ctx.getLevel(),target.x,target.y,target.z,Set.of(),0,0,false);
                    since[0]=tick;phase[0]=4;return false;
                }
                boolean moved=true;
                for(int i=0;i<actors.size();i++){
                    var p=actors.get(i);var u=units.get(i);
                    moved&=p.position().distanceTo(before.get(p.getUUID()))>2;
                    moved&=snap(u).ceremony.settings.equals(Ceremony.DEFAULT)&&!p.isBlocking();
                    if(shield&&supplies)moved&=p.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
                    if(shield)ctx.assertTrue(count(p,Items.SHIELD)==(supplies?1:0)&&count(p,Items.TOTEM_OF_UNDYING)==1,"handoff must conserve equipment");
                }
                if(moved){restore.run();SoldierGameTests.log("AC-IDLE-CEREMONY PASS shield=%s supplies=%s down=%d up=%d followResume=%d",shield,supplies,down[0],up[0],tick-since[0]);return true;}
                ctx.assertTrue(tick-since[0]<240,"ending the ceremony must release to following and restore the ordinary equipment preference");
                return false;
            }catch(RuntimeException|Error failure){restore.run();throw failure;}
        });
    }

    /** 真命令：全部编队一条 ceremony posture（整份仪态，同面板确认发的） */
    private static void select(GameTestHelper ctx,ServerPlayer owner,Ceremony k,Ceremony.Equip e){
        dispatch(ctx,owner,OrderFixtures.postureArgs(SquadSelectors.ALL_SQUADS,e,k).toArray(String[]::new));
        ctx.assertTrue(LeaderArmy.nul().ceremony(1).equals(k)&&LeaderArmy.nul().equip(1).equals(e),"real posture request accepted: "+LeaderArmy.nul().ceremony(1));
    }
    private static void dispatch(GameTestHelper ctx,ServerPlayer owner,String... args){
        var r=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(owner),LeaderDispatcher.Action.of("null","ceremony",args));
        ctx.assertTrue(r.ok(),"ceremony request accepted: "+r.text());
    }
    /**
     * 身上这种东西的件数：背包 41 格 + 光标。光标要算：背包整理在仪式中挂起，恢复默认那几 tick 才补做，跨 tick 的拿起 → 放下（inv.stepGap &gt; 0）
     * 中间东西在光标上（11-06 e9ab0fe4 首轮 shields 在 handoff 第 5 tick 判了「图腾少了」，没丢）
     */
    private static int count(ServerPlayer p,net.minecraft.world.item.Item item){
        int n=0;for(int i=0;i<p.getInventory().getContainerSize();i++)if(p.getInventory().getItem(i).is(item))n+=p.getInventory().getItem(i).getCount();
        var cursor=p.containerMenu.getCarried();if(cursor.is(item))n+=cursor.getCount();
        return n;
    }
}
