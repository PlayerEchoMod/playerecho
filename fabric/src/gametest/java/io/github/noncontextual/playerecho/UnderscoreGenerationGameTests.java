package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.ui.StrikeDrafts;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import static io.github.noncontextual.playerecho.SoldierGameTests.*;

public class UnderscoreGenerationGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_generation_underscore",structure="fakesoldiers-gametest:arena",maxTicks=500)
    public void generationPanelCreatesTheUniqueUnderscoreAndDuplicateRequestsPreserveItsKit(GameTestHelper ctx) {
        reset(ctx,110313);
        int[] phase={0},createdAt={-1},duplicateAt={-1};UUID[] id={null};String[] life={null};
        var selected=GtFixtures.UNDERSCORE;
        List<ItemStack> items=new ArrayList<>(),ender=new ArrayList<>();
        LeaderPanelGameTests.run(ctx,"gt_gen_under",(leader,tick)->{
            var server=ctx.getLevel().getServer();StrikeSettings settings=NullStrike.settings(leader);
            if(phase[0]==0){
                JsonObject old=new JsonObject();old.addProperty("soldiers",2);
                ctx.assertTrue(!(StrikeStore.fromJson(old).quantity(selected.slot()) > 0),"legacy drafts without an underscore field must not select it");
                ctx.assertTrue(!(settings.quantity(selected.slot()) > 0)&&GenerationDraft.requested(settings)==0,"new generation page starts with no role selected");
                ctx.assertTrue(!ArmyFixtures.presentSpec(selected.nick())
                        && server.getPlayerList().getPlayerByName(selected.nick())==null,"fixture needs no existing underscore");
                StrikePanel.open(leader);
                leader.containerMenu.clicked(StrikePanel.STAGE_CELL,1,net.minecraft.world.inventory.ClickType.PICKUP,leader);
                var panel=GtFixtures.panel(ctx, leader);
                ctx.assertTrue(panel.view()==StrikePanel.View.ARMY,"main generation button must open generation page");
                ctx.assertTrue(!panel.getSlot(GtFixtures.menuSlot(leader, selected.nick())).getItem().hasFoil(),"unselected underscore is not enchanted");
                GtFixtures.click(leader, GtFixtures.menuSlot(leader, selected.nick()));
                // panel_rules 守则 3：生成页改的是草稿，确认生成才写进设置
                var draft=StrikeDrafts.draftSettings(leader);
                ctx.assertTrue(draft.positions.contains(selected.row()),"the draft stores the selected Bot and its account row");
                ctx.assertTrue((draft.quantity(selected.slot()) > 0)&&!(draft.quantity("slicee") > 0)&&GenerationDraft.requested(draft)==1,"underscore must have an independent one-person budget");
                ctx.assertTrue(!(settings.quantity(selected.slot()) > 0),"the real generation settings stay untouched before 确认");
                panel=GtFixtures.panel(ctx, leader);
                ctx.assertTrue(panel.getSlot(GtFixtures.menuSlot(leader, selected.nick())).getItem().hasFoil(),"selected underscore is visibly enabled");
                GtFixtures.press(ctx, leader, StrikePanel.Control.STAGE_RUN, 0);
                life[0]=StagedBots.pendingLife(selected.nick());
                ctx.assertTrue(life[0]!=null,"confirming generation requests the selected person immediately");
                ctx.assertTrue(GtFixtures.panel(ctx, leader).view()==StrikePanel.View.MAIN&&(settings.quantity(selected.slot()) > 0)&&GenerationDraft.requested(settings)==1,"successful generation must return to the main panel and keep the role selection");
                createdAt[0]=tick;phase[0]=1;return false;
            }
            var actor=server.getPlayerList().getPlayerByName(selected.nick());
            if(phase[0]==1){
                if(actor==null||NullArmy.unitOf(actor)==null){ctx.assertTrue(tick-createdAt[0]<200,"generated underscore must actually join");return false;}
                var unit=NullArmy.unitOf(actor);
                ctx.assertTrue(TroopFixture.of(unit)==null&&unit.spec.placement().matches(selected.row(), selected.bot(), leader.getUUID(), false)
                        &&selected.kit().equals(unit.spec.kit()),"the account receives its selected Bot and fixed equipment");
                ctx.assertTrue(actor.level()==GtStaging.world(leader)&&BrainProbe.of(unit).legacy("command.held()",Boolean.class),"actual underscore must be on the staging world and awaiting deployment");
                ctx.assertTrue(actor.isInvulnerable()&&actor.getTags().contains(StrikeJob.DEPLOY_TAG),"actual staging protections must be active");
                id[0]=actor.getUUID();
                ctx.assertTrue(life[0].equals(unit.incarnation),"the queued life must join unchanged");
                // A real inventory edit makes an unintended second Kit claim observable.
                actor.getInventory().setItem(34,new ItemStack(Items.DIAMOND,7));
                snapshot(actor.getInventory(),items);snapshot(actor.getEnderChestInventory(),ender);
                GtFixtures.press(ctx, leader, StrikePanel.Control.STAGE, 0);
                ctx.assertTrue(GtFixtures.panel(ctx, leader).view()==StrikePanel.View.MAIN&&(settings.quantity(selected.slot()) > 0),"a duplicate direct request stays on main and retains its input");
                duplicateAt[0]=tick;phase[0]=2;return false;
            }
            ctx.assertTrue(actor!=null&&actor.getUUID().equals(id[0]),"duplicate request must not replace the actual player entity");
            ctx.assertTrue(life[0].equals(StagedBots.life(selected.nick()))
                    && StagedBots.pendingLife(selected.nick())==null,"duplicate request must not create or replace a pending lifecycle");
            var unit=NullArmy.unitOf(actor);
            ctx.assertTrue(unit!=null&&TroopFixture.of(unit)==null&&unit.spec.placement().matches(selected.row(), selected.bot(), leader.getUUID(), false)
                    &&BrainProbe.of(unit).legacy("command.held()",Boolean.class)
                    && actor.level()==GtStaging.world(leader),"original role must remain staged without deployment");
            same(ctx,actor.getInventory(),items,"inventory");same(ctx,actor.getEnderChestInventory(),ender,"ender chest");
            long matches=server.getPlayerList().getPlayers().stream().filter(p->p.getName().getString().equalsIgnoreCase(selected.nick())).count();
            ctx.assertTrue(matches==1,"there must be exactly one actual underscore player");
            if(tick-duplicateAt[0]>=30){
                ctx.assertTrue(actor.isSpectator(),"a soldier idling on the staging platform waits in spectator mode (owner 11-14)");
                log("AC-GENERATION-UNDERSCORE actual UUID=%s life=%s remains staged; second UI generation preserved all inventory slots",id[0],life[0]);
                return true;
            }
            return false;
        });
    }

    private static void snapshot(Container inventory,List<ItemStack> out){
        for(int i=0;i<inventory.getContainerSize();i++)out.add(inventory.getItem(i).copy());
    }

    private static void same(GameTestHelper ctx,Container inventory,List<ItemStack> expected,String label){
        ctx.assertTrue(inventory.getContainerSize()==expected.size(),label+" size must remain unchanged");
        for(int i=0;i<inventory.getContainerSize();i++)ctx.assertTrue(ItemStack.matches(expected.get(i),inventory.getItem(i)),label+" slot "+i+" was changed by duplicate generation");
    }
}
