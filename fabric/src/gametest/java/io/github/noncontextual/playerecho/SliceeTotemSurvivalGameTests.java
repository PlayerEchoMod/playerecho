package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.GtArmies;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.PearlRodStorage;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Real valid-token consumption exercises the normal stats-driven retirement, never a reflective voidAll call. */
public class SliceeTotemSurvivalGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_slicee_totem_online",structure="fakesoldiers-gametest:arena",maxTicks=1000)
    public void actualNullTokenPopKeepsNamedSliceeAndIndependentFighterButRetiresTheNullArmy(GameTestHelper ctx) {
        String[] names={GtFixtures.SLICEE.nick(),"gt_pop_mace",null,GtFixtures.UNDERSCORE.nick()};
        int[] phase={0},popped={0};ServerPlayer[] originalBody=new ServerPlayer[2];
        BotUnit[] originalUnit=new BotUnit[2];UUID[] ids=new UUID[2];String[] lives=new String[2];
        PlayerTeam[] teams=new PlayerTeam[2];float[] health=new float[2];var inventory=new ArrayList<List<ItemStack>>();
        UnitOrders.State[] selected={null};
        LeaderPanelGameTests.run(ctx,"gt_slicee_pop",(owner,tick)->{
            var server=ctx.getLevel().getServer();
            try {
                if(phase[0]==0) {
                    if(tick<3||!owner.getUUID().equals(NullArmy.leader()))return false;
                    ctx.assertTrue(GtFixtures.spawn(ctx.getLevel(),ctx.absoluteVec(new Vec3(5.5,1,5.5)),0,GtFixtures.SLICEE,owner.getUUID(),true,4),"spawn real named slicee");
                    ctx.assertTrue(GtFixtures.fighter(ctx.getLevel(),ctx.absoluteVec(new Vec3(10.5,1,5.5)),names[1],owner.getUUID(),true),"spawn existing independent-fighter control");
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),ctx.absoluteVec(new Vec3(15.5,1,5.5)),0,TroopFixture.SOLDIER,owner.getUUID(),true,5),"spawn ordinary NULL control");names[2]=BotSpawning.lastSpawned;
                    ctx.assertTrue(GtFixtures.spawn(ctx.getLevel(),ctx.absoluteVec(new Vec3(15.5,1,15.5)),0,GtFixtures.UNDERSCORE,owner.getUUID(),true,5),"spawn underscore control");
                    phase[0]=1;return false;
                }
                if(phase[0]==1) {
                    // Match the existing native totem-consumption fixture: let normal login protection expire.
                    if(tick<70||!owner.connection.hasClientLoaded())return false;
                    for(String name:names) {
                        var unit=NullArmy.units().get(name);var body=unit==null?null:server.getPlayerList().getPlayer(unit.id);
                        if(body==null||body.tickCount<4)return false;
                    }
                    for(int i=0;i<2;i++) {
                        var unit=NullArmy.units().get(names[i]);var body=server.getPlayerList().getPlayer(unit.id);
                        originalUnit[i]=unit;originalBody[i]=body;ids[i]=body.getUUID();lives[i]=StagedBots.life(names[i]);
                        teams[i]=body.getTeam();health[i]=body.getHealth();inventory.add(snapshot(body));
                    }
                    ctx.assertTrue(!originalUnit[0].standalone()&&GtFixtures.SLICEE.bot().equals(originalUnit[0].spec.bot())&&LeaderArmy.nul().squadOf(names[0])==4,"named slicee must genuinely remain an ordinary commandable squad member");
                    var member=originalUnit[0].spec.placement();
                    var solo=originalUnit[1].spec.placement();
                    var control=NullArmy.units().get(names[3]).spec.placement();
                    ctx.assertTrue(GtFixtures.SLICEE.slot().equals(member.account())&&!originalUnit[0].tokenBound()
                            &&GtFixtures.SLICEE.bot().equals(solo.bot())&&solo.standalone()&&!originalUnit[1].tokenBound()
                            &&GtFixtures.UNDERSCORE.slot().equals(control.account())&&GtFixtures.UNDERSCORE.bot().equals(control.bot())
                            &&NullArmy.units().get(names[3]).tokenBound(),"the Bot's tokenBound and standalone determine survival (ontology §6)");
                    selected[0]=LeaderArmy.nul().squads[4].state;
                    pop(ctx,owner);popped[0]=tick;phase[0]=2;return false;
                }
                if(tick-popped[0]<3)return false;
                for(int i=0;i<2;i++) {
                    var unit=NullArmy.units().get(names[i]);var body=server.getPlayerList().getPlayer(ids[i]);
                    ctx.assertTrue(unit==originalUnit[i]&&body==originalBody[i]&&body.isAlive()&&NullArmy.unitOf(body)==unit
                            &&ids[i].equals(body.getUUID())&&lives[i].equals(StagedBots.life(names[i])),"survivor must retain the original body, UUID, lifecycle and registration: "+names[i]);
                    ctx.assertTrue(body.getHealth()==health[i]&&body.getTeam()==teams[i]&&same(body,inventory.get(i))
                            &&BrainProbe.of(unit).legacy("command.held()",Boolean.class)&&owner.getUUID().equals(unit.owner),"survivor keeps original health/inventory/owner/team and chosen hold semantics, without re-kit: "+names[i]);
                }
                ctx.assertTrue(LeaderArmy.nul().squadOf(names[0])==4&&LeaderArmy.nul().squads[4].state==selected[0],"named slicee retains its original selected squad state");
                for(int i=2;i<names.length;i++)ctx.assertTrue(!NullArmy.units().containsKey(names[i]),"ordinary NULL and underscore must immediately lose active unit registration: "+names[i]);
                ctx.assertTrue(!LeaderArmy.nul().members.containsKey(names[3]),"the named underscore's personGone must immediately remove squad membership");
                // Generic soldier membership is retired by the existing 20-tick sweep, not left(...,false). Wraith survival: WraithTotemSurvivalGameTests (TODO 4zac).
                if(tick-popped[0]<50)return false;
                for(int i=2;i<names.length;i++) {
                    ctx.assertTrue(!LeaderArmy.nul().members.containsKey(names[i]),"all retired controls must leave the army after its normal membership sweep: "+names[i]);
                    ctx.assertTrue(server.getPlayerList().getPlayerByName(names[i])==null,"retired control must actually leave after the normal doomed countdown: "+names[i]);
                }
                SoldierGameTests.log("AC-SLICEE-TOTEM real token pop retained named slicee and independent fighter for %d ticks with original inventories/lives; ordinary/underscore retired",tick-popped[0]);
                Dismissal.dismissFighters(server);return true;
            } catch(RuntimeException failure) {Dismissal.dismissFighters(server);throw failure;}
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_slicee_totem_pending",structure="fakesoldiers-gametest:arena",maxTicks=800)
    public void realPendingPersonKeepsTheSameLifeThroughTokenPopAndNormalFirstJoin(GameTestHelper ctx) {
        int[] phase={0},popped={0},joined={0};String[] life={null},control={null};UUID[] id={null};
        BotUnit[] registered={null};ServerPlayer[] connected={null};var originalInventory=new ArrayList<List<ItemStack>>();
        LeaderPanelGameTests.run(ctx,"gt_slicee_wait",(owner,tick)->{
            var server=ctx.getLevel().getServer();String name=GtFixtures.SLICEE.nick();
            try {
                if(phase[0]==0) {
                    if(tick<3||!owner.getUUID().equals(NullArmy.leader()))return false;
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),ctx.absoluteVec(new Vec3(15.5,1,5.5)),0,
                            TroopFixture.SOLDIER,owner.getUUID(),true,5),"spawn an already-online retirement control before holding new joins");
                    control[0]=BotSpawning.lastSpawned;phase[0]=1;return false;
                }
                if(phase[0]==1) {
                    // Match the existing native totem-consumption fixture: let normal login protection expire.
                    if(tick<70||!owner.connection.hasClientLoaded())return false;
                    var ordinary=NullArmy.units().get(control[0]);
                    var ordinaryBody=ordinary==null?null:server.getPlayerList().getPlayer(ordinary.id);
                    if(ordinaryBody==null||ordinaryBody.tickCount<4)return false;
                    GtArmies.holdJoin=true;
                    ctx.assertTrue(GtFixtures.spawn(ctx.getLevel(),ctx.absoluteVec(new Vec3(5.5,1,5.5)),0,
                            GtFixtures.SLICEE,owner.getUUID(),true,4),"create a real person pre-registration through the normal asynchronous spawn path");
                    life[0]=StagedBots.pendingLife(name);
                    ctx.assertTrue(life[0]!=null&&!NullArmy.units().containsKey(name),"the fixture must really remain PENDING rather than synthesize a record");
                    var raw=server.getPlayerList().getPlayerByName(name);if(raw!=null)id[0]=raw.getUUID();
                    pop(ctx,owner);popped[0]=tick;phase[0]=2;return false;
                }
                if(phase[0]==2) {
                    if(tick-popped[0]<3)return false;
                    ctx.assertTrue(!NullArmy.units().containsKey(control[0]),"stats-driven retirement must actually have run against the online ordinary control");
                    ctx.assertTrue(life[0].equals(StagedBots.pendingLife(name))&&!NullArmy.units().containsKey(name),"the exact pending slicee lifecycle must survive real NULL token retirement");
                    var raw=server.getPlayerList().getPlayerByName(name);if(raw!=null) {
                        if(id[0]==null)id[0]=raw.getUUID();else ctx.assertTrue(id[0].equals(raw.getUUID()),"the originally connected pending body must keep its native identity");
                    }
                    GtArmies.holdJoin=false;phase[0]=3;return false;
                }
                var unit=NullArmy.units().get(name);var actor=unit==null?null:server.getPlayerList().getPlayer(unit.id);
                if(phase[0]==3) {
                    if(actor==null||actor.tickCount<4)return false;
                    ctx.assertTrue(life[0].equals(StagedBots.life(name))&&StagedBots.pendingLife(name)==null&&GtFixtures.SLICEE.bot().equals(unit.spec.bot())
                            &&GtFixtures.SLICEE.slot().equals(unit.spec.placement().account())&&TroopFixture.of(unit)==null
                            &&!unit.standalone()&&BrainProbe.of(unit).legacy("command.held()",Boolean.class)&&owner.getUUID().equals(unit.owner)&&LeaderArmy.nul().squadOf(name)==4,
                            "the original pending reservation must promote normally once, with its original owner and squad");
                    ctx.assertTrue(id[0]==null||id[0].equals(actor.getUUID()),"join must not replace an already connected pending body's UUID");
                    ctx.assertTrue(!actor.getInventory().isEmpty(),"initial normal kit issuance must complete without respawning the role");
                    id[0]=actor.getUUID();registered[0]=unit;connected[0]=actor;originalInventory.add(snapshot(actor));joined[0]=tick;phase[0]=4;
                }
                ctx.assertTrue(actor==connected[0]&&unit==registered[0]&&NullArmy.unitOf(actor)==unit&&id[0].equals(actor.getUUID())
                        &&life[0].equals(StagedBots.life(name))&&same(actor,originalInventory.get(0)),"pending survivor must remain the same first-joined body/life/inventory without a second kit");
                if(tick-joined[0]<8||tick-popped[0]<50)return false;
                ctx.assertTrue(server.getPlayerList().getPlayerByName(control[0])==null,"the ordinary retirement control must finish leaving normally");
                GtArmies.holdJoin=false;
                SoldierGameTests.log("AC-SLICEE-TOTEM pending real pre-registration survived actual token pop and promoted once with original life=%s id=%s",life[0],id[0]);
                return true;
            } catch(RuntimeException failure) {GtArmies.holdJoin=false;throw failure;}
        });
    }

    static void pop(GameTestHelper ctx,ServerPlayer owner) {
        ctx.assertTrue(Tokens.carries(owner, LeaderArmy.ROOT_KEYED),"must consume the real current NULL token");
        int before=owner.getStats().getValue(Stats.ITEM_USED.get(Items.TOTEM_OF_UNDYING));
        float healthBefore=owner.getHealth();
        boolean accepted=owner.hurtServer(ctx.getLevel(),ctx.getLevel().damageSources().generic(),1000f);
        int after=owner.getStats().getValue(Stats.ITEM_USED.get(Items.TOTEM_OF_UNDYING));
        ctx.assertTrue(owner.isAlive()&&!Tokens.carries(owner, LeaderArmy.ROOT_KEYED)&&after>before,
                "native lethal damage must consume the token and increment actual vanilla totem-use statistics"
                        +" accepted="+accepted+" age="+owner.tickCount+" canInteract="+owner.connection.hasClientLoaded()
                        +" gameMode="+owner.gameMode.getGameModeForPlayer()+" invulnerable="+owner.isInvulnerable()
                        +" healthBefore="+healthBefore+" healthAfter="+owner.getHealth()+" usedBefore="+before+" usedAfter="+after);
    }
    static List<ItemStack> snapshot(ServerPlayer player) {
        var items=new ArrayList<ItemStack>();for(boolean ender:new boolean[]{false,true}) {
            var inv=PearlRodStorage.inventory(player,ender);for(int i=0;i<inv.getContainerSize();i++)items.add(inv.getItem(i).copy());
        }return items;
    }
    private static boolean same(ServerPlayer player,List<ItemStack> expected) {
        var actual=snapshot(player);for(int i=0;i<actual.size();i++)if(!ItemStack.matches(actual.get(i),expected.get(i)))return false;return true;
    }
}
