package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.ui.DevTools;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.Formation;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import static io.github.noncontextual.playerecho.SoldierGameTests.*;

public class FreeCooperationGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_free_only_panel",structure="fakesoldiers-gametest:arena",maxTicks=200)
    public void freeFormationLeavesMainCellInert(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_free_ui",(leader,tick)->{
            if(tick<4)return false;
            var original=new JsonObject();DevTools.store(original);var before=NullArmy.formation;
            try {
                StrikePanel.open(leader);var panel=(StrikePanel)leader.containerMenu;
                // 主面板按 panel_rules 主面板布局重排（作者 11-07 晚）；第 1 行格位又随布局改过（2fd400c7 起 2 = 回到集结点、3 = 遣散）：取第 1 行第一格真正的空格，验点了无反应
                int blank=-1;for(int i=0;i<9&&blank<0;i++)if(PanelFixtures.layout(StrikePanel.View.MAIN)[i]==null)blank=i;
                ctx.assertTrue(blank>=0,"main panel first row has no blank cell");
                ctx.assertTrue(PanelFixtures.layout(StrikePanel.View.MAIN)[blank]==null&&panel.getSlot(blank).getItem().is(Items.BLACK_STAINED_GLASS_PANE),"a blank main cell is an inert filler");
                panel.clicked(blank,0,ClickType.PICKUP,leader);panel.clicked(blank,1,ClickType.PICKUP,leader);
                ctx.assertTrue(leader.containerMenu==panel&&NullArmy.formation==Formation.FREE,"blank slot has no action on either button");
                log("AC-FREE-PANEL blank slot pass");return true;
            } finally {DevTools.load(original);NullArmy.formation=before;WorldState.save();}
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_free_only_combat",structure="fakesoldiers-gametest:arena_open",maxTicks=1200)
    public void actualMembersAttackWithoutAssignedAnglesOrCrowdWaits(GameTestHelper ctx) {
        reset(ctx,110417);arena(ctx,6);var server=ctx.getLevel().getServer();String owner="gt_free_lead";
        CritFixGameTests.spawn(ctx,owner,new Vec3(40.5,1,40.5),0);
        var target=dummy(ctx,new Vec3(27.5,1,26.5));var names=new ArrayList<String>();var hit=new HashSet<UUID>();long[] started={-1};
        ctx.failIfEver(()->{
            var master=server.getPlayerList().getPlayerByName(owner);if(master==null)return;
            if(names.isEmpty()) {
                for(int i=0;i<3;i++){spawn(ctx,new Vec3(23.5+i,1,24.5),0,TroopFixture.SOLDIER,master.getUUID());names.add(BotSpawning.lastSpawned);}return;
            }
            if(started[0]<0) {
                for(String name:names){var p=server.getPlayerList().getPlayerByName(name);if(p==null||p.tickCount<3)return;}
                for(String name:names){var p=server.getPlayerList().getPlayerByName(name);p.getInventory().clearContent();p.getInventory().setItem(0,new ItemStack(Items.NETHERITE_SWORD));BotInput.selectSlot(p,0);NullArmy.units().get(name).command.hunt(target.getUUID());}
                started[0]=ctx.getTick();return;
            }
            for(String name:names) {
                var p=server.getPlayerList().getPlayerByName(name);var u=NullArmy.units().get(name);
                ctx.assertTrue(p!=null&&u!=null&&p.isAlive(),"retain original actors");var s=BrainProbe.of(u).legacy("shadow.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                ctx.assertTrue(!s.crowd.ringWait&&!s.encircle.encircling&&!s.encircle.flanking&&!s.encircle.encircleOut,"real brain carries no crowd wait or encircle snapshot");
                var report=BotInput.of(p).report;if(report.hitEntity&&report.hitId==target.getId())hit.add(p.getUUID());
                ctx.assertTrue(p.getY()>=ctx.absoluteVec(Vec3.ZERO).y,"normal floor support remains intact");
            }
            if(hit.size()==3){log("AC-FREE-COMBAT all original actors made native sword hits without crowd/encircle after %d ticks",ctx.getTick()-started[0]);target.discard();CritFixGameTests.kill(ctx,owner);finish(ctx);return;}
            ctx.assertTrue(ctx.getTick()-started[0]<900,"all FREE members must make actual native hits");
        });
    }
}
