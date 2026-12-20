package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import java.util.function.Consumer;

/**
 * first_principles_1104 S2-3（A12）右键容器守卫：真兵、真原生输入（大脑摘掉，只按住右键），准星钉在方块上。
 * 普通右键对着有界面的方块 → 输入层同 tick 按潜行、潜行生效后才右键，界面不开、物品照用；显式开方块的右键不加潜行；
 * 意外界面的方块记进屏蔽表，之后它即使换成无界面方块也照样算受守卫。
 */
public class MenuGuardGameTests {
    interface Body { boolean tick(ServerPlayer actor, BotInput input, BlockPos block, int t); }

    @GameTest(environment="fakesoldiers-gametest:ac_menu_guard_hopper",structure="fakesoldiers-gametest:arena_open",maxTicks=400)
    public void lowHealthAppleFacingHopperEatsWithoutOpeningIt(GameTestHelper ctx) {
        int[] base={-1}, menus={0};
        isolated(ctx,"hopper",110370,Blocks.HOPPER.defaultBlockState(),a->{
            a.getInventory().setItem(0,new ItemStack(Items.GOLDEN_APPLE,4));a.getInventory().setSelectedSlot(0);a.setHealth(8);
        },200,(a,in,block,t)->{
            int used=a.getStats().getValue(Stats.ITEM_USED.get(Items.GOLDEN_APPLE));
            if(base[0]<0)base[0]=used;
            if(a.containerMenu instanceof net.minecraft.world.inventory.HopperMenu)menus[0]++;
            ctx.assertTrue(menus[0]==0,"holding right click at a hopper must not open it t="+t+" sneaks="+in.menuSneaks+" deferred="+in.menuDeferred);
            if(used>base[0]){
                ctx.assertTrue(in.menuSneaks>0,"the apple went through the sneak guard, not a missed ray");
                SoldierGameTests.log("MENU-GUARD hopper ate at t=%d sneaks=%d deferred=%d",t,in.menuSneaks,in.menuDeferred);
                return true;
            }
            ctx.assertTrue(t<200,"golden apple was never eaten: using="+a.isUsingItem()+" sneaking="+a.isShiftKeyDown());
            aimAt(a,Vec3.atCenterOf(block));BotInput.holdUse(a);
            return false;
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_menu_guard_chest_shield",structure="fakesoldiers-gametest:arena_open",maxTicks=400)
    public void shieldHeldAtChestForTwoHundredTicksNeverOpensIt(GameTestHelper ctx) {
        int[] raised={0};
        isolated(ctx,"chest",110371,Blocks.CHEST.defaultBlockState(),a->{
            a.getInventory().setItem(0,new ItemStack(Items.NETHERITE_SWORD));a.getInventory().setSelectedSlot(0);
            a.setItemSlot(EquipmentSlot.OFFHAND,new ItemStack(Items.SHIELD));
        },200,(a,in,block,t)->{
            ctx.assertTrue(a.containerMenu==a.inventoryMenu,"chest menu opened while raising a shield t="+t);
            if(a.isUsingItem()&&a.getUseItem().is(Items.SHIELD))raised[0]++;
            if(t>=200){
                ctx.assertTrue(raised[0]>=150,"shield must actually be raised through the guard: raisedTicks="+raised[0]+" sneaks="+in.menuSneaks);
                SoldierGameTests.log("MENU-GUARD chest shield raised=%d sneaks=%d deferred=%d",raised[0],in.menuSneaks,in.menuDeferred);
                return true;
            }
            aimAt(a,Vec3.atCenterOf(block));BotInput.holdUse(a);
            return false;
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_menu_guard_open",structure="fakesoldiers-gametest:arena_open",maxTicks=300)
    public void explicitOpenIsExemptAndUnexpectedMenuBansTheBlock(GameTestHelper ctx) {
        isolated(ctx,"open",110372,Blocks.CHEST.defaultBlockState(),a->{
            a.getInventory().setItem(0,new ItemStack(Items.NETHERITE_SWORD));a.getInventory().setSelectedSlot(0);
        },10,(a,in,block,t)->{
            var server=a.level().getServer();
            aimAt(a,Vec3.atCenterOf(block));
            if(t==0){BotInput.openBlock(a);return false;}
            if(t==1){
                ctx.assertTrue(a.containerMenu instanceof net.minecraft.world.inventory.ChestMenu,"explicit open intent must open the block without sneaking");
                ctx.assertTrue(!a.isShiftKeyDown()&&in.menuSneaks==0,"open intent must not be guarded");
                return false;
            }
            ctx.assertTrue(a.containerMenu==a.inventoryMenu,"unowned chest menu still closes at the next HEAD");
            ctx.assertTrue(io.github.noncontextual.playerecho.input.MenuGuard.banned(a,block,server.getTickCount()),"the block that opened an unexpected menu is remembered");
            // backoff_audit_1207 §6.9 a26: the memory's premise is the block state, so a replaced block is a new block
            a.level().setBlockAndUpdate(block,Blocks.STONE.defaultBlockState());
            ctx.assertTrue(!Sight.crosshairInteractive(a),"a replaced block is no longer guarded by the old menu memory");
            return true;
        });
    }

    private static void isolated(GameTestHelper ctx,String tag,long seed,BlockState state,Consumer<ServerPlayer> kit,int limit,Body body) {
        SoldierGameTests.reset(ctx,seed);
        String[] name={null};int[] phase={0},start={-1};BlockPos[] at={null};
        LeaderPanelGameTests.run(ctx,"gt_mguard_"+tag,(leader,tick)->{
            var server=ctx.getLevel().getServer();
            ctx.assertTrue(start[0]<0?tick<150:tick-start[0]<=limit+20,tag+" fixture timed out phase="+phase[0]);
            if(phase[0]==0){
                if(tick<3)return false;
                ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),ctx.absoluteVec(new Vec3(10.5,1,12.5)),0,
                        TroopFixture.SOLDIER,leader.getUUID(),false,4),"spawn a real controlled army actor");
                name[0]=BotSpawning.lastSpawned;phase[0]=1;return false;
            }
            var unit=NullArmy.units().get(name[0]);var actor=unit==null?null:server.getPlayerList().getPlayer(unit.id);
            if(actor==null||actor.tickCount<5)return false;
            var input=BotInput.of(actor);
            if(phase[0]==1){
                if(HostFetch.of(actor).busy()||InventoryInput.inventoryOpen(actor)||BrainProbe.of(unit).legacy("shadow",Soldier.class)==null||!actor.onGround())return false;
                // Freeze only autonomous decisions; the unit registry and native input hook stay real.
                BrainSystem.remove(actor.getUUID());input.release(actor);actor.getInventory().clearContent();
                kit.accept(actor);
                at[0]=actor.blockPosition().east();ctx.getLevel().setBlockAndUpdate(at[0],state);
                ctx.getLevel().setBlockAndUpdate(at[0].above(),Blocks.AIR.defaultBlockState());
                aimAt(actor,Vec3.atCenterOf(at[0]));
                start[0]=tick;phase[0]=2;return false;
            }
            input.release(actor);
            return body.tick(actor,input,at[0],tick-start[0]-1);
        });
    }

    /** 直接转身体（release 后 look = false，HEAD 不再改朝向），准星钉在目标点 */
    static void aimAt(ServerPlayer p,Vec3 at) {
        Vec3 d=at.subtract(p.getEyePosition());
        float yaw=(float)Math.toDegrees(Math.atan2(-d.x,d.z)),pitch=(float)-Math.toDegrees(Math.atan2(d.y,Math.hypot(d.x,d.z)));
        p.setYRot(yaw);p.setYHeadRot(yaw);p.setXRot(pitch);
    }
}
