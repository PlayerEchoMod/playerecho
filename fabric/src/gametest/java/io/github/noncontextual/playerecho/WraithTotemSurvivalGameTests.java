package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.GtArmies;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * AC-WRAITH-TOTEM-1 (TODO 4zac, owner 11-07): the leader's NULL token pop retires ordinary NULL but keeps Wraiths, exactly as _slicee
 * (SliceeTotemSurvivalGameTests). Real valid-token consumption through the stats-driven retirement, never a reflective voidAll call.
 * Items are compared ignoring splash potions: the Wraith's own invisibility renewal may legitimately move or throw one.
 */
public class WraithTotemSurvivalGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_wraith_totem_online",structure="fakesoldiers-gametest:arena",maxTicks=1000)
    public void actualNullTokenPopKeepsOnlineWraithInItsSquadAndRetiresOrdinaryNull(GameTestHelper ctx) {
        int[] phase={0},popped={0};String[] wraith={null},ordinary={null},life={null};
        BotUnit[] unit0={null};ServerPlayer[] body0={null};UUID[] id={null};PlayerTeam[] team={null};float[] health={0};
        boolean[] held={false};UnitOrders.State[] state={null};var items=new ArrayList<Map<String,Integer>>();
        LeaderPanelGameTests.run(ctx,"gt_wraith_pop",(owner,tick)->{
            var server=ctx.getLevel().getServer();
            if(phase[0]==0) {
                if(tick<3||!owner.getUUID().equals(NullArmy.leader()))return false;
                ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),ctx.absoluteVec(new Vec3(5.5,1,5.5)),0,TroopFixture.WRAITH,owner.getUUID(),true,4),"spawn real Wraith");wraith[0]=BotSpawning.lastSpawned;
                ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),ctx.absoluteVec(new Vec3(15.5,1,5.5)),0,TroopFixture.SOLDIER,owner.getUUID(),true,5),"spawn ordinary NULL control");ordinary[0]=BotSpawning.lastSpawned;
                phase[0]=1;return false;
            }
            if(phase[0]==1) {
                // Same as the slicee fixture: let normal login protection expire so the lethal hit really pops the token.
                if(tick<70||!owner.connection.hasClientLoaded())return false;
                for(String name:new String[]{wraith[0],ordinary[0]}) {
                    var u=NullArmy.units().get(name);var b=u==null?null:server.getPlayerList().getPlayer(u.id);
                    if(b==null||b.tickCount<4)return false;
                }
                var u=NullArmy.units().get(wraith[0]);var b=server.getPlayerList().getPlayer(u.id);
                ctx.assertTrue(TroopFixture.of(u)==TroopFixture.WRAITH&&u.spec.placement().troop()&&!u.standalone()&&!u.tokenBound()
                        &&NullArmy.units().get(ordinary[0]).tokenBound()&&LeaderArmy.nul().squadOf(wraith[0])==4,"fixture must hold a real generic Wraith squad member and an ordinary soldier");
                unit0[0]=u;body0[0]=b;id[0]=b.getUUID();life[0]=StagedBots.life(wraith[0]);team[0]=b.getTeam();health[0]=b.getHealth();
                held[0]=BrainProbe.of(u).legacy("command.held()",Boolean.class);state[0]=LeaderArmy.nul().squads[4].state;items.add(counts(b));
                SliceeTotemSurvivalGameTests.pop(ctx,owner);popped[0]=tick;phase[0]=2;return false;
            }
            if(tick-popped[0]<3)return false;
            var u=NullArmy.units().get(wraith[0]);var b=server.getPlayerList().getPlayer(id[0]);
            ctx.assertTrue(u==unit0[0]&&b==body0[0]&&b.isAlive()&&NullArmy.unitOf(b)==u&&life[0].equals(StagedBots.life(wraith[0])),"Wraith must retain the original body, UUID, lifecycle and registration");
            ctx.assertTrue(b.getY()>ctx.getLevel().getMinY(),"Wraith must not be teleported below the world: y="+b.getY());
            ctx.assertTrue(b.getHealth()==health[0]&&b.getTeam()==team[0]&&owner.getUUID().equals(u.owner)
                    &&BrainProbe.of(u).legacy("command.held()",Boolean.class)==held[0]&&counts(b).equals(items.get(0)),"Wraith keeps health/team/owner/hold semantics and its items, without re-kit");
            ctx.assertTrue(LeaderArmy.nul().squadOf(wraith[0])==4&&LeaderArmy.nul().squads[4].state==state[0],"Wraith retains its squad and that squad's state");
            ctx.assertTrue(!NullArmy.units().containsKey(ordinary[0]),"ordinary NULL must immediately lose active unit registration");
            if(tick-popped[0]<50)return false;
            ctx.assertTrue(LeaderArmy.nul().members.containsKey(wraith[0]),"Wraith membership must survive the 20-tick membership sweep");
            ctx.assertTrue(!LeaderArmy.nul().members.containsKey(ordinary[0])&&server.getPlayerList().getPlayerByName(ordinary[0])==null,"ordinary NULL must leave the army and the server after the normal doomed countdown");
            SoldierGameTests.log("AC-WRAITH-TOTEM-1 online: real token pop kept Wraith %s in squad 4 for %d ticks; ordinary NULL retired",wraith[0],tick-popped[0]);
            return true;
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_wraith_totem_pending",structure="fakesoldiers-gametest:arena",maxTicks=800)
    public void pendingWraithKeepsItsLifeThroughTokenPopAndJoinsNormally(GameTestHelper ctx) {
        int[] phase={0},popped={0},joined={0};String[] life={null},name={null},control={null};UUID[] id={null};
        BotUnit[] registered={null};ServerPlayer[] connected={null};var items=new ArrayList<Map<String,Integer>>();
        LeaderPanelGameTests.run(ctx,"gt_wraith_wait",(owner,tick)->{
            var server=ctx.getLevel().getServer();
            try {
                if(phase[0]==0) {
                    if(tick<3||!owner.getUUID().equals(NullArmy.leader()))return false;
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),ctx.absoluteVec(new Vec3(15.5,1,5.5)),0,
                            TroopFixture.SOLDIER,owner.getUUID(),true,5),"spawn an already-online retirement control before holding new joins");
                    control[0]=BotSpawning.lastSpawned;phase[0]=1;return false;
                }
                if(phase[0]==1) {
                    if(tick<70||!owner.connection.hasClientLoaded())return false;
                    var ordinary=NullArmy.units().get(control[0]);
                    var ordinaryBody=ordinary==null?null:server.getPlayerList().getPlayer(ordinary.id);
                    if(ordinaryBody==null||ordinaryBody.tickCount<4)return false;
                    GtArmies.holdJoin=true;
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),ctx.absoluteVec(new Vec3(5.5,1,5.5)),0,
                            TroopFixture.WRAITH,owner.getUUID(),true,4),"create a real Wraith pre-registration through the normal asynchronous spawn path");
                    name[0]=BotSpawning.lastSpawned;life[0]=StagedBots.pendingLife(name[0]);
                    ctx.assertTrue(life[0]!=null&&!NullArmy.units().containsKey(name[0]),"the fixture must really remain PENDING rather than synthesize a record");
                    var raw=server.getPlayerList().getPlayerByName(name[0]);if(raw!=null)id[0]=raw.getUUID();
                    SliceeTotemSurvivalGameTests.pop(ctx,owner);popped[0]=tick;phase[0]=2;return false;
                }
                if(phase[0]==2) {
                    if(tick-popped[0]<3)return false;
                    ctx.assertTrue(!NullArmy.units().containsKey(control[0]),"stats-driven retirement must actually have run against the online ordinary control");
                    ctx.assertTrue(life[0].equals(StagedBots.pendingLife(name[0]))&&!NullArmy.units().containsKey(name[0]),"the exact pending Wraith lifecycle must survive real NULL token retirement");
                    var raw=server.getPlayerList().getPlayerByName(name[0]);if(raw!=null) {
                        if(id[0]==null)id[0]=raw.getUUID();else ctx.assertTrue(id[0].equals(raw.getUUID()),"the originally connected pending body must keep its native identity");
                    }
                    GtArmies.holdJoin=false;phase[0]=3;return false;
                }
                var unit=NullArmy.units().get(name[0]);var actor=unit==null?null:server.getPlayerList().getPlayer(unit.id);
                if(phase[0]==3) {
                    if(actor==null||actor.tickCount<4)return false;
                    ctx.assertTrue(life[0].equals(StagedBots.life(name[0]))&&StagedBots.pendingLife(name[0])==null&&TroopFixture.of(unit)==TroopFixture.WRAITH&&unit.spec.placement().troop()
                            &&!unit.standalone()&&BrainProbe.of(unit).legacy("command.held()",Boolean.class)&&owner.getUUID().equals(unit.owner)&&LeaderArmy.nul().squadOf(name[0])==4,
                            "the original pending Wraith reservation must promote normally once, with its original owner and squad");
                    ctx.assertTrue(id[0]==null||id[0].equals(actor.getUUID()),"join must not replace an already connected pending body's UUID");
                    ctx.assertTrue(!actor.getInventory().isEmpty(),"initial normal kit issuance must complete without respawning the Wraith");
                    id[0]=actor.getUUID();registered[0]=unit;connected[0]=actor;items.add(counts(actor));joined[0]=tick;phase[0]=4;
                }
                ctx.assertTrue(actor==connected[0]&&unit==registered[0]&&NullArmy.unitOf(actor)==unit&&id[0].equals(actor.getUUID())
                        &&life[0].equals(StagedBots.life(name[0]))&&counts(actor).equals(items.get(0)),"pending Wraith must remain the same first-joined body/life/items without a second kit");
                if(tick-joined[0]<8||tick-popped[0]<50)return false;
                ctx.assertTrue(server.getPlayerList().getPlayerByName(control[0])==null,"the ordinary retirement control must finish leaving normally");
                SoldierGameTests.log("AC-WRAITH-TOTEM-1 pending: Wraith pre-registration survived actual token pop and promoted once with original life=%s id=%s",life[0],id[0]);
                return true;
            } catch(RuntimeException failure) {GtArmies.holdJoin=false;throw failure;}
        });
    }

    /** item + components → total count over inventory and ender chest, splash potions excluded */
    private static Map<String,Integer> counts(ServerPlayer player) {
        var out=new HashMap<String,Integer>();
        for(ItemStack s:SliceeTotemSurvivalGameTests.snapshot(player)) {
            if(s.isEmpty()||s.is(Items.SPLASH_POTION))continue;
            out.merge(s.getItem()+"|"+s.getComponentsPatch(),s.getCount(),Integer::sum);
        }
        return out;
    }
}
