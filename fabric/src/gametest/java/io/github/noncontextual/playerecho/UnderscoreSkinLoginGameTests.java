package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.NullIds;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.unit.BotUnit;
import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.Vec3;
import java.util.UUID;

/** Exercise the full createFake/connect/managed-person path rather than only the Carpet constructor. */
public class UnderscoreSkinLoginGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_underscore_skin_login",structure="fakesoldiers-gametest:arena",maxTicks=600)
    public void realManagedPersonKeepsSignedSkinAfterConnectAndSingleKitRegistration(GameTestHelper ctx) {
        boolean[] spawned={false};int[] observed={-1},beforeUnits={0},beforeMembers={0};
        BotUnit[] registered={null};ServerPlayer[] connected={null};
        UUID[] identity={null};String[] life={null};ItemStack[] helmet={null};GameProfile[] profile={null};
        LeaderPanelGameTests.run(ctx,"gt_skin_login",(owner,tick)->{
            var server=ctx.getLevel().getServer();String name=GtFixtures.UNDERSCORE.nick();
            if(!spawned[0]) {
                if(tick<3)return false;
                ctx.assertTrue(server.getPlayerList().getPlayerByName(name)==null&&!NullArmy.units().containsKey(name),"the real role must start absent");
                beforeUnits[0]=NullArmy.units().size();beforeMembers[0]=LeaderArmy.nul().members.size();
                ctx.assertTrue(GtFixtures.spawn(ctx.getLevel(),ctx.absoluteVec(new Vec3(18.5,1,20.5)),0,
                        GtFixtures.UNDERSCORE,owner.getUUID(),true,Squad.personPool("underscore")),"enqueue actual UNDERSCORE through the normal person spawner");
                spawned[0]=true;return false;
            }
            var unit=NullArmy.units().get(name);
            if(unit==null)return false;
            var actor=server.getPlayerList().getPlayer(unit.id);
            if(actor==null||actor.tickCount<3)return false;
            var actual=actor.getGameProfile();
            if(observed[0]<0) {
                var reference=io.github.noncontextual.playerecho.world.SkinCards.get().apply(new GameProfile(UUID.randomUUID(),"gt_skin_loginref"),new io.github.noncontextual.playerecho.world.SkinCards.Look(io.github.noncontextual.playerecho.world.SkinCards.NULL,null,null));
                ctx.assertTrue(actual.properties().get("textures").equals(reference.properties().get("textures")),"connected managed role must retain the actual shared signed NULL skin after createFake/onPlayerConnect");
                ctx.assertTrue(!NullIds.isNull(actor.getUUID())&&actual.id().equals(actor.getUUID())&&actual.name().equals(name),"role keeps the normal native person UUID/name rather than acquiring the generic NULL prefix");
                ctx.assertTrue(actor.connection!=null&&actor.connection.player==actor&&GtFixtures.UNDERSCORE.bot().equals(unit.spec.bot())&&owner.getUUID().equals(unit.owner),"the normally connected owned role must have its intended role specification");
                ctx.assertTrue(NullArmy.unitOf(actor)==unit&&BrainProbe.of(unit).legacy("command.held()",Boolean.class)&&LeaderArmy.nul().squadOf(name)==Squad.personPool("underscore"),"normal managed and staging registration must finish exactly once");
                var head=actor.getItemBySlot(EquipmentSlot.HEAD);
                ctx.assertTrue(!head.isEmpty()&&!actor.getInventory().isEmpty(),"normal kit issuance must have completed before the profile is audited");
                var data=head.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();data.putString("skin-login-fixture","do-not-rekit");
                head.set(DataComponents.CUSTOM_DATA,CustomData.of(data));helmet[0]=head.copy();
                observed[0]=tick;registered[0]=unit;connected[0]=actor;identity[0]=actor.getUUID();life[0]=StagedBots.life(name);profile[0]=actual;
            }
            ctx.assertTrue(NullArmy.units().size()==beforeUnits[0]+1&&LeaderArmy.nul().members.size()==beforeMembers[0]+1,"the full login must add just one unit and one army member");
            ctx.assertTrue(registered[0]==unit&&connected[0]==actor&&identity[0].equals(actor.getUUID())&&life[0].equals(StagedBots.life(name))&&profile[0]==actual,"later connected ticks must keep the exact body, native profile and life registration");
            ctx.assertTrue(ArmyFixtures.nullSkin(actual)&&ItemStack.matches(actor.getItemBySlot(EquipmentSlot.HEAD),helmet[0]),"later native ticks must preserve signed skin and kit sentinel without issuing a replacement kit");
            if(tick-observed[0]<8)return false;
            SoldierGameTests.log("AC-UNDERSCORE-SKIN-LOGIN real spawnPerson/connect passed: uuid=%s name=%s age=%d unitDelta=1 memberDelta=1 observedTicks=%d; client-render/download path not exercised",actor.getUUID(),name,actor.tickCount,tick-observed[0]);
            return true;
        });
    }
}
