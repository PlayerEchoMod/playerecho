package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.world.HumanSlots;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.phys.Vec3;
import java.net.InetSocketAddress;
import java.util.HashSet;
import java.util.UUID;

/**
 * 兵不占服务器人数上限（作者 11-05）：真实 checkCanJoin 与 createMetadataPlayers 只数真人。TestServer 的上限是 1，
 * 夹具里代表所属玩家的 Carpet 假人不带兵标记、算真人，正好占满；两名兵在场时原版也会拒绝新玩家。
 */
public class PlayerSlotGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_player_slots",structure="fakesoldiers-gametest:arena",maxTicks=600)
    public void managedBotsDoNotFillPlayerSlotsOrServerList(GameTestHelper ctx){
        String[] names={null,null};boolean[] spawned={false};int[] refreshAt={-1};
        LeaderPanelGameTests.run(ctx,"gt_player_slots",(owner,tick)->{
            var server=ctx.getLevel().getServer();var manager=server.getPlayerList();var list=manager.getPlayers();
            ctx.assertTrue(tick<500,"both managed bots must connect and the status sample must refresh");
            if(!spawned[0]){
                if(tick<3)return false;
                for(int i=0;i<names.length;i++){
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),ctx.absoluteVec(new Vec3(18.5+4*i,1,20.5)),0,
                            TroopFixture.SOLDIER,owner.getUUID(),true,4),"enqueue an actual managed generic bot");names[i]=BotSpawning.lastSpawned;
                }
                spawned[0]=true;return false;
            }
            var bots=new HashSet<UUID>();
            for(var name:names){
                var unit=NullArmy.units().get(name);var bot=unit==null?null:manager.getPlayer(unit.id);
                if(bot==null||bot.tickCount<3)return false;
                ctx.assertTrue(HumanSlots.bot(bot),"a normally spawned managed bot must be recognised as a bot");bots.add(bot.getUUID());
            }
            ctx.assertTrue(!HumanSlots.bot(owner),"the unmarked Carpet owner counts as a human slot");
            int humans=list.size()-HumanSlots.bots(list),max=manager.getMaxPlayers();
            ctx.assertTrue(HumanSlots.bots(list)==bots.size()&&humans>=1&&HumanSlots.humans(list).size()==humans&&HumanSlots.humans(list).contains(owner),
                    "human count = player list minus marked bots, owner included");
            ctx.assertTrue(list.size()>=max&&bots.size()>=max,"fixture must hold enough bots to fill vanilla's slots on their own");
            var probe=new NameAndId(UUID.randomUUID(),"gt_slot_probe");var from=new InetSocketAddress("127.0.0.1",25565);
            if(refreshAt[0]<0){
                Component withOwner=manager.canPlayerLogin(from,probe);
                ctx.assertTrue(humans>=max?full(withOwner):withOwner==null,"humans still fill slots: "+humans+" humans / max "+max+" -> "+show(withOwner));
                // 拿掉所属玩家只在这一调用内，服务器线程上同步恢复：兵单独占满原版名额时，新玩家必须能进
                int at=list.indexOf(owner);list.remove(at);
                try{
                    int rest=list.size()-HumanSlots.bots(list);Component botsOnly=manager.canPlayerLogin(from,probe);
                    ctx.assertTrue(rest>=max?full(botsOnly):botsOnly==null,"bots alone must not fill slots: "+list.size()+" players, "+rest+" humans / max "+max+" -> "+show(botsOnly));
                }finally{list.add(at,owner);}
                server.invalidateStatus();refreshAt[0]=tick;return false;
            }
            if(tick<refreshAt[0]+2)return false;
            var meta=server.getStatus();
            ctx.assertTrue(meta!=null&&meta.players().isPresent(),"status metadata must be rebuilt after forcePlayerSampleUpdate");
            var shown=meta.players().get();
            ctx.assertTrue(shown.online()==humans&&shown.online()<list.size()&&shown.max()==max,
                    "server list shows humans only: online "+shown.online()+", humans "+humans+", players "+list.size()+", max "+shown.max()+"/"+max);
            for(var entry:shown.sample())ctx.assertTrue(!bots.contains(entry.id()),"server list sample must not name a bot");
            SoldierGameTests.log("AC-PLAYER-SLOTS %d players (%d bots): checkCanJoin counts %d humans vs max %d; status online %d, sample %d without bots",
                    list.size(),bots.size(),humans,max,shown.online(),shown.sample().size());
            return true;
        });
    }

    private static boolean full(Component t){
        return t!=null&&t.getContents() instanceof TranslatableContents c&&c.getKey().equals("multiplayer.disconnect.server_full");
    }

    private static String show(Component t){
        return t==null?"admitted":t.getContents() instanceof TranslatableContents c?c.getKey():t.getString();
    }
}
