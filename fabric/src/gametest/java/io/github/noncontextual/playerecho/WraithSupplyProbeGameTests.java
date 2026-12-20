package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;

/** WSUP1212：B 站「一直补给」——Wraith 出场时长效隐身 3 瓶、补到 6 瓶每趟只能拿 1 瓶（背包留 5 格），连开 3 次盒；作者选退回「一瓶都没有才补」 */
public class WraithSupplyProbeGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_wraith_supply_probe",structure="fakesoldiers-gametest:arena",maxTicks=1600)
    public void wraithSupplyTripsAfterRelease(GameTestHelper ctx) {
        int[] phase={0}, since={0}, trips={0};
        boolean[] was={false};
        java.util.List<String> log=new java.util.ArrayList<>();
        LeaderPanelGameTests.run(ctx,"gt_wsup",(leader,tick)->{
            var server=ctx.getLevel().getServer();
            if(phase[0]==0){
                if(tick<3)return false;
                NullStrike.settings(leader).setCount(TroopFixture.WRAITH.bot, 1);
                ctx.assertTrue(GenerationDraft.stage(leader).startsWith("已生成 1 名"),"stage Wraith");
                phase[0]=1;return false;
            }
            var row=NullArmy.units().entrySet().stream().filter(e->leader.getUUID().equals(e.getValue().owner)).findFirst().orElse(null);
            if(row==null)return false;
            var unit=row.getValue();var player=server.getPlayerList().getPlayer(unit.id);
            if(player==null)return false;
            if(phase[0]==1){
                ctx.assertTrue(BotSpawning.release(server,row.getKey(),ctx.getLevel(),leader.position().add(3,0,0),0,null),"release Wraith");
                since[0]=tick;phase[0]=2;return false;
            }
            var restock=BrainProbe.of(unit).legacy("shadow.restock",ShulkerRestock.class);
            boolean working=restock!=null&&restock.working();
            int inv6=0;for(int i=0;i<36;i++)if(io.github.noncontextual.playerecho.unit.ShulkerProbe.matches(6,player.getInventory().getItem(i)))inv6++;
            if(working&&!was[0]){
                ctx.assertTrue(restock.resource()!=6||inv6==0,"no long-invisibility box trip while the pack still holds "+inv6+" at t+"+(tick-since[0]));
                trips[0]++;
                var inv=new StringBuilder();
                for(int i=0;i<41;i++){var st=player.getInventory().getItem(i);if(!st.isEmpty())inv.append(i).append('=').append(BuiltInRegistries.ITEM.getKey(st.getItem()).getPath()).append('x').append(st.getCount()).append(' ');}
                log.add("t+"+(tick-since[0])+" trip#"+trips[0]+" resource="+restock.resource()+" source="+restock.source()+" map="+restock.mapTrip()+" inv: "+inv);
            }
            was[0]=working;
            if(tick-since[0]<1200)return false;
            for(String l:log)SoldierGameTests.log("[wsup] %s",l);
            SoldierGameTests.log("[wsup] trips=%d",trips[0]);
            return true;
        });
    }
}
