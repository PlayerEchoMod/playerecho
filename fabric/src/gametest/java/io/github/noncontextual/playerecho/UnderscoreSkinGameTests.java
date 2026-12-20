package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.army.BotProfiles;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.SoloBots;
import io.github.noncontextual.playerecho.world.SkinCards;
import io.github.noncontextual.playerecho.kits.KitIds;
import io.github.noncontextual.playerecho.kits.KitIcons;
import com.google.common.collect.ImmutableMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import java.util.UUID;

/** Verify profile construction before publication without login or equipment. */
public class UnderscoreSkinGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_underscore_skin",structure="fakesoldiers-gametest:arena_open",maxTicks=40)
    public void nativePersonProfileAndOldIdentityReceiveOnlySharedNullSkin(GameTestHelper ctx) {
        var selected=Players.bot(null,GtFixtures.UNDERSCORE.bot());
        var otherBot=Players.bot(null,GtFixtures.SLICEE.bot());
        ctx.assertTrue("preset:null".equals(selected.previewSkin())&&!"preset:null".equals(otherBot.previewSkin()),
                "the two Bot definitions select different skins");
        var look=SoloBots.skin(selected.previewSkin().substring("preset:".length()));
        var id=UUID.fromString("363ed74a-129f-41d7-82d2-c329a0d86b04");
        var sentinel=new Property("test-sentinel","preserve-me","preserve-signature");
        var oldTexture=new Property("textures","old-texture","old-signature");
        var original=new GameProfile(id,GtFixtures.UNDERSCORE.nick(),new PropertyMap(ImmutableMultimap.of("textures",oldTexture,"test-sentinel",sentinel)));
        var reference=io.github.noncontextual.playerecho.world.SkinCards.get().apply(new GameProfile(UUID.randomUUID(),"gt_skin_reference"),new io.github.noncontextual.playerecho.world.SkinCards.Look(io.github.noncontextual.playerecho.world.SkinCards.NULL,null,null));
        var first=fake(ctx,original,look);var second=fake(ctx,original,look);
        for(var player:new ServerPlayer[]{first,second}) {
            var profile=player.getGameProfile();
            ctx.assertTrue(player.getUUID().equals(id)&&profile.id().equals(id)&&profile.name().equals(original.name()),"old-profile logins must keep their native UUID/name");
            ctx.assertTrue(profile.properties().get("textures").equals(reference.properties().get("textures")),"the actual Bot profile must carry the shared signed NULL textures");
            ctx.assertTrue(profile.properties().get("test-sentinel").equals(original.properties().get("test-sentinel")),"unrelated signed properties survive skin replacement");
            ctx.assertTrue(profile.properties().size()==2&&ArmyFixtures.nullSkin(profile),"replace old textures rather than append; client fallback recognizes actual signed property");
            ctx.assertTrue(player.getHealth()==player.getMaxHealth()&&player.getTags().isEmpty()&&player.getInventory().isEmpty(),"skin construction must not grant kits, attach control tags or change native health");
        }
        ctx.assertTrue(original.properties().get("textures").contains(oldTexture),"the loaded/cached source profile must remain immutable");
        var vanilla=new ServerPlayer(ctx.getLevel().getServer(),ctx.getLevel(),original,ClientInformation.createDefault());
        ctx.assertTrue(vanilla.getGameProfile()==original&&!ArmyFixtures.nullSkin(original),"a same-name real player must retain its own profile and must not activate fallback");
        for(String name:new String[]{GtFixtures.SLICEE.nick(),"Mace_skin_fixtr","OtherPerson"}) {
            var other=new GameProfile(id,name,original.properties());
            ctx.assertTrue(fake(ctx,other,SkinCards.Look.NONE).getGameProfile()==other&&!ArmyFixtures.nullSkin(other),"no selected skin keeps the original profile: "+name);
        }
        ctx.assertTrue(ArmyFixtures.nullSkin(fake(ctx,new GameProfile(id,"UnrelatedName"),look).getGameProfile())
                &&!ArmyFixtures.nullSkin(fake(ctx,original,SkinCards.Look.NONE).getGameProfile()),"the selected skin follows the Bot across names");
        var signed=first.getGameProfile().properties().get("textures").iterator().next();
        var renamed=new GameProfile(id,"UnrelatedName",new PropertyMap(ImmutableMultimap.of("textures",signed)));
        var unsigned=new GameProfile(id,original.name(),new PropertyMap(ImmutableMultimap.of("textures",new Property("textures",signed.value()))));
        var wrongSignature=new GameProfile(id,original.name(),new PropertyMap(ImmutableMultimap.of("textures",new Property("textures",signed.value(),"wrong"))));
        ctx.assertTrue(ArmyFixtures.nullSkin(renamed)&&!ArmyFixtures.nullSkin(unsigned)&&!ArmyFixtures.nullSkin(wrongSignature),"fallback identity is the actual complete signed texture, never the account name or value alone");
        ctx.assertTrue(ArmyFixtures.nullSkin(reference),"the NULL card skin is recognized by its signed property");
        // 旧键 char:<名字> 经 KitIds 别名读成 person:<名字>（11-20 键名规范化），图标与新键一致
        for(var icon:java.util.List.of(KitIcons.builtinIcon(ctx.getLevel().getServer(),GtFixtures.UNDERSCORE.kit()),
                KitIcons.builtinIcon(ctx.getLevel().getServer(),"char:"+GtFixtures.UNDERSCORE.nick()),KitIcons.personHead(GtFixtures.UNDERSCORE.nick(), null),KitIcons.playerHead(first))) {
            var component=icon.get(net.minecraft.core.component.DataComponents.PROFILE);
            ctx.assertTrue(component!=null&&ArmyFixtures.nullSkin(component.partialProfile()),"kit and online player icons must carry the fixed NULL skin before any account lookup");
            ctx.assertTrue(component.partialProfile().properties().get("textures").equals(reference.properties().get("textures")),"icon and actual managed body use the same signed black texture");
        }
        for(String name:new String[]{GtFixtures.SLICEE.nick(),"OtherPerson"}) {
            var component=KitIcons.personHead(name, null).get(net.minecraft.core.component.DataComponents.PROFILE);
            ctx.assertTrue(component!=null&&!ArmyFixtures.nullSkin(component.partialProfile()),"other role icons keep their account skin source");
        }
        ctx.assertTrue(!ArmyFixtures.nullSkin(KitIcons.headProfile(GtFixtures.UNDERSCORE.nick()).partialProfile()),"generic real-player selection remains account-based");
        ctx.assertTrue(KitIcons.playerHead(vanilla).get(net.minecraft.core.component.DataComponents.PROFILE).partialProfile()==original,"real player icons retain their actual profile even with the same account name");
        SoldierGameTests.log("AC-UNDERSCORE-SKIN native Bot construction and repeated old identity passed; signed property/fallback predicate checked, client rendering not exercised");
        ctx.succeed();
    }

    private static ServerPlayer fake(GameTestHelper ctx,GameProfile profile,SkinCards.Look skin){
        return new io.github.noncontextual.playerecho.bot.BotPlayer(ctx.getLevel().getServer(),ctx.getLevel(),
                BotProfiles.dress(profile,skin,false),ClientInformation.createDefault());
    }
}
