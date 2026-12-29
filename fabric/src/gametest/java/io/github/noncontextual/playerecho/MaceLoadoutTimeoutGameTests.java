package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.input.InputWriter;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.sustain.Loadout;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.ArrayList;
import java.util.Map;

/** Real input/ClickSlot/CloseHandledScreen conservation after a suspended mounted transaction (S2-6: an unfinished invTxn is released and closed). */
public class MaceLoadoutTimeoutGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_mace_loadout_timeout",structure="fakesoldiers-gametest:arena_open",maxTicks=180)
    public void timeoutWithOriginalStackOnCursor(GameTestHelper ctx){run(ctx,false);}

    @GameTest(environment="fakesoldiers-gametest:ac_mace_loadout_displaced",structure="fakesoldiers-gametest:arena_open",maxTicks=180)
    public void timeoutWithDisplacedStackOnCursor(GameTestHelper ctx){run(ctx,true);}

    private static void run(GameTestHelper ctx,boolean displaced){
        SoldierGameTests.reset(ctx,110352);
        var s=new Snapshot();var skill=new Loadout();var owner=new SkillRun(skill,null,Band.MAIN,0,0,null);
        HabitView habit=new HabitView(){
            public double num(String key,double fallback){return key.equals("tier.quickSwap")?3:fallback;}
            public String str(String key,String fallback){return fallback;}
        };
        var context=new SkillContext(s,null,null,habit,null,Rng.seeded(110352));
        int[] phase={0},pickedAt={-1};
        LeaderPanelGameTests.run(ctx,displaced?"LoadoutDisplaced":"LoadoutOriginal",(player,tick)->{
            ctx.assertTrue(tick<160,"native loadout cancellation did not release the screen and mounted gate");
            if(tick==0){
                // S2-6：档 3 整理事务一 tick 做完，光标不会跨 tick 拿着东西；"拿着东西时被挂起"只在低档出现，取档 1 的节奏（inv.stepGap 3）
                BotInput.of(player).stepGapForTests=3;
                player.getInventory().clearContent();player.getInventory().setItem(9,new ItemStack(Items.DIAMOND_HELMET));
                if(displaced)player.setItemSlot(EquipmentSlot.HEAD,new ItemStack(Items.IRON_HELMET));
                s.self.onGround=true;s.wear.open[0]=true;s.wear.fits[9]=0;s.wear.points[9]=3;
            }
            s.tick=tick;s.descend.screenOpen=InventoryInput.inventoryOpen(player);
            s.inv.cursorEmpty=player.containerMenu.getCarried().isEmpty();
            if(phase[0]==1){
                var cursor=player.containerMenu.getCarried();
                if(!cursor.isEmpty()&&cursor.is(displaced?Items.IRON_HELMET:Items.DIAMOND_HELMET)){
                    pickedAt[0]=tick;phase[0]=2;
                }
            }
            // Reproduce a mounted owner temporarily gated off while the native cursor is occupied.
            if(phase[0]==2&&tick<=101)return false;
            if(phase[0]==2){
                ctx.assertTrue(pickedAt[0]>0&&skill.active(),"a real unfinished transaction must precede timeout");
                phase[0]=3;
            }
            if(phase[0]==3&&!skill.active()){
                ctx.assertTrue(!InventoryInput.inventoryOpen(player)&&!InventoryInput.inventoryBusy(player),"native inventory close must finish before gate release");
                ctx.assertTrue(player.containerMenu.getCarried().isEmpty(),"native close must return the cursor stack");
                int fresh=0,worn=0;
                for(int slot=0;slot<player.getInventory().getContainerSize();slot++){
                    var stack=player.getInventory().getItem(slot);
                    if(stack.is(Items.DIAMOND_HELMET))fresh+=stack.getCount();
                    if(stack.is(Items.IRON_HELMET))worn+=stack.getCount();
                }
                ctx.assertTrue(fresh==1&&worn==(displaced?1:0),"timeout must conserve original and displaced native stacks");
                ctx.assertTrue(player.level().getEntitiesOfClass(ItemEntity.class,player.getBoundingBox().inflate(4),e->true).isEmpty(),"close must return to available inventory space, without dropping items");
                ctx.assertTrue(skill.interruptibility(owner)==Interruptibility.ANY,"Engage/lift loadout gate must now be available");
                return true;
            }
            var intents=new ArrayList<Intent>();skill.tick(owner,context,intents::add);
            // 事务交出去之后看真光标（上面）：原物 / 被挤下来的那件在光标上 = 事务进行到一半
            for(var intent:intents)if(intent.get(Channel.HOTBAR) instanceof InvTxn txn&&!txn.finished()&&phase[0]==0)phase[0]=1;
            InputWriter.write(player,BotInput.of(player),intents,Map.of());
            return false;
        });
    }
}
