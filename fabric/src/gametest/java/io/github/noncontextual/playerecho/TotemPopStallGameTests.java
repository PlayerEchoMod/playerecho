package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.unit.MacePack;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 作者 12-11 实机录屏：连爆 Wraith 两个图腾后它站在原地只会跳。默认 Wraith、默认装备、真命令 / 大脑 / 输入；
 * 只人为造两次致死伤害（原版图腾结算），之后看它还打不打得到 3 格外的靶子。
 */
public class TotemPopStallGameTests {
    private static final Map<UUID,int[]> HITS=new HashMap<>();
    private static boolean registered;
    private static void register() {
        if(registered)return;registered=true;
        ServerLivingEntityEvents.AFTER_DAMAGE.register((victim,source,base,taken,blocked)->{
            var h=HITS.get(victim.getUUID());if(h!=null&&taken>0&&source.getEntity() instanceof ServerPlayer)h[0]++;
        });
    }
    @GameTest(environment="fakesoldiers-gametest:ac_totem_pop_wraith",structure="fakesoldiers-gametest:arena",maxTicks=1500)
    public void wraithKeepsFightingAfterTwoTotemPops(GameTestHelper ctx) {
        register();
        String[] name={null};int[] phase={0},began={0},pops={0},popAt={0},jumps={0},hitsAtPop={0},stall={0};boolean[] wasGround={true};
        Husk[] target={null};Vec3[] posAtPop={null};double[] path={0};Vec3[] last={null};
        LeaderPanelGameTests.run(ctx,"gt_totem_pop",(leader,tick)->{
            var server=ctx.getLevel().getServer();
            try {
                if(phase[0]==0) {
                    if(tick<3)return false;
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),ctx.absoluteVec(new Vec3(10.5,1,12.5)),-90,TroopFixture.WRAITH,leader.getUUID(),false,4),"spawn Wraith");
                    name[0]=BotSpawning.lastSpawned;phase[0]=1;return false;
                }
                var unit=NullArmy.units().get(name[0]);var actor=unit==null?null:server.getPlayerList().getPlayer(unit.id);
                if(actor==null||actor.tickCount<4)return false;
                if(phase[0]==1) {
                    if(tick<80||!actor.connection.hasClientLoaded()||HostFetch.of(actor).busy()||InventoryInput.inventoryOpen(actor))return false;
                    // 背包补够两个图腾（实机那只至少爆了两次）；不动快捷栏与其余物品
                    int have=0;for(int i=0;i<actor.getInventory().getContainerSize();i++)if(actor.getInventory().getItem(i).is(Items.TOTEM_OF_UNDYING))have+=actor.getInventory().getItem(i).getCount();
                    if(have<2)actor.getInventory().add(new net.minecraft.world.item.ItemStack(Items.TOTEM_OF_UNDYING,2-have));
                    target[0]=SoldierGameTests.dummy(ctx,new Vec3(13.5,1,12.5));target[0].getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                    HITS.put(target[0].getUUID(),new int[1]);
                    LeaderArmy.nul().attack(List.of(LeaderArmy.nul().squads[4]),target[0],server.getTickCount(), true);began[0]=tick;phase[0]=2;return false;
                }
                int hits=HITS.get(target[0].getUUID())[0];
                if(phase[0]==2) {
                    // 图腾到副手就打一下致死伤害（原版 hurtServer → checkTotemDeathProtection）；两次后进观察
                    if(actor.getOffhandItem().is(Items.TOTEM_OF_UNDYING)&&tick-popAt[0]>30) {
                        actor.hurtServer(ctx.getLevel(),ctx.getLevel().damageSources().magic(),1000);pops[0]++;popAt[0]=tick;
                        ctx.assertTrue(actor.isAlive(),"totem must save the Wraith");
                        if(pops[0]==2){phase[0]=3;posAtPop[0]=actor.position();last[0]=actor.position();hitsAtPop[0]=hits;}
                    }
                    ctx.assertTrue(tick-began[0]<500,"Wraith never put a totem in its offhand; pops="+pops[0]+" off="+actor.getOffhandItem().getItem());
                    return false;
                }
                // 模拟作者贴身追打：靶子始终留在 3 格内、看得见（录屏 86–98 s 作者在 2–6 格）
                // 以疾跑速度（≤ 0.3 格 / tick）追到它 3 格处，不瞬移
                if(actor.onGround()&&actor.distanceTo(target[0])>3.5){var d=target[0].position().subtract(actor.position());d=new Vec3(d.x,0,d.z);
                    if(d.lengthSqr()<1e-4)d=new Vec3(1,0,0);var want=actor.position().add(d.normalize().scale(3));var step=want.subtract(target[0].position());step=new Vec3(step.x,0,step.z);
                    if(step.length()>0.3)step=step.normalize().scale(0.3);target[0].teleportTo(target[0].getX()+step.x,actor.getY(),target[0].getZ()+step.z);}
                path[0]+=actor.position().distanceTo(last[0]);last[0]=actor.position();
                if(wasGround[0]&&!actor.onGround()&&actor.getDeltaMovement().y>0.3)jumps[0]++;wasGround[0]=actor.onGround();
                int since=tick-popAt[0];
                // 病灶（录屏 86–98 s）：贴身看得见的敌人面前几乎不动、手被补隐身占着
                var why=io.github.noncontextual.playerecho.brain.BrainSystem.why(actor.getUUID());
                double v=actor.getDeltaMovement().horizontalDistance();
                if(why!=null&&why.winner()!=null&&why.winner().startsWith("splashInvisibility")&&why.targetVisible()&&actor.distanceTo(target[0])<4.5&&v<0.05)stall[0]++;
                if(since%20==0)diagnose(actor,unit,target[0],since,hits-hitsAtPop[0],jumps[0],path[0]);
                if(since>=600) {
                    SoldierGameTests.log("AC-TOTEM-POP result stallTicks=%d hitsAfter=%d path=%.1f jumps=%d",stall[0],hits-hitsAtPop[0],path[0],jumps[0]);
                    cleanup(target[0]);
                    ctx.assertTrue(stall[0]<40,"Wraith stood still holding the invisibility renewal next to a visible enemy for "+stall[0]+" ticks");
                    return true;
                }
                return false;
            }catch(RuntimeException failure){cleanup(target[0]);throw failure;}
        });
    }
    private static void cleanup(Husk t){if(t!=null){HITS.remove(t.getUUID());t.discard();}}
    private static void diagnose(ServerPlayer actor,io.github.noncontextual.playerecho.unit.BotUnit unit,Husk target,int since,int hits,int jumps,double path) {
        var input=BotInput.of(actor);
        SoldierGameTests.log("AC-TOTEM-POP-DIAG since=%d hits=%d jumps=%d path=%.1f dist=%.2f ground=%s glide=%s hand=%s off=%s slot=%d by=%s lastChangeBy=%s lock=%d menu=%s fetch=%s mode=%s hp=%.1f invis=%s why=%s",
                since,hits,jumps,path,actor.distanceTo(target),actor.onGround(),actor.isFallFlying(),actor.getMainHandItem().getItem(),actor.getOffhandItem().getItem(),
                actor.getInventory().getSelectedSlot(),input.selectBy,input.hotbar.lastBy(),input.slotLock,InventoryInput.inventoryOpen(actor),HostFetch.of(actor).debug(),
                MacePack.modeOf(actor.getUUID()),actor.getHealth(),actor.isInvisible(),io.github.noncontextual.playerecho.brain.BrainSystem.why(actor.getUUID()));
    }
}
