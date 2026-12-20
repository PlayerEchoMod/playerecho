package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.army.GtBot;

import io.github.noncontextual.playerecho.army.BotProfiles;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.NullIds;
import io.github.noncontextual.playerecho.kits.KitIcons;
import io.github.noncontextual.playerecho.world.ManagedProfile;
import io.github.noncontextual.playerecho.world.SkinBundle;
import com.google.common.collect.ImmutableMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.ChatFormatting;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Team;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;

/** Full managed login and actual transformed getDisplayName; client Tab/rendering requires separate client acceptance. */
public class BotNameGameTests {
    /** 作者 11-17「生成时的皮肤也不同」：保留两套 kit 图标的时期覆盖，实装不改 LettuceK 的皮肤和签名。 */
    @GameTest(environment="fakesoldiers-gametest:ac_skin_era",structure="fakesoldiers-gametest:arena",maxTicks=900)
    public void lettuceKeepsItsBotSkinAcrossKitEras(GameTestHelper ctx){
        String name="LettuceK";
        String[][] runs={{"person:LettuceK.law_leader","law"},{"person:LettuceK.cinder_captain","cinder"}};
        int[] at={0};boolean[] spawned={false};
        LeaderPanelGameTests.run(ctx,"gt_skin_era",(owner,tick)->{
            var server=ctx.getLevel().getServer();
            ctx.assertTrue(tick<800,"LettuceK spawn "+at[0]+" ("+runs[Math.min(at[0],1)][0]+") did not finish");
            if(at[0]==runs.length)return true;
            var body=server.getPlayerList().getPlayerByName(name);
            if(!spawned[0]){
                if(tick<3||BotSpawning.nameTaken(server,name))return false;
                var bot=GtBot.select(owner.getUUID(),"preset:person:LettuceK.law_leader",null,runs[at[0]][0],null,null,2);
                ctx.assertTrue(bot.member(ctx.getLevel(),ctx.absoluteVec(new Vec3(18.5,1,20.5)),0,
                        Position.bot("preset:person:LettuceK.law_leader",1),true),"spawn LettuceK with "+runs[at[0]][0]);
                spawned[0]=true;return false;
            }
            if(body==null||body.tickCount<3)return false;
            var unit=NullArmy.unitOf(body);
            if(unit==null)return false;
            ctx.assertTrue("preset:person:LettuceK.law_leader".equals(unit.spec.bot())&&runs[at[0]][0].equals(unit.spec.kit()),
                    "only the selected equipment changes");
            var profile=body.getGameProfile();
            ctx.assertTrue(SkinBundle.era(profile)==null, "an equipment variant cannot select the Bot skin era");
            ctx.assertTrue(profile.properties().get("textures").equals(KitIcons.headProfile(name).partialProfile().properties().get("textures")),"the signed textures vanilla clients draw stay the bundled real-account ones");
            var icon=KitIcons.builtinIcon(server,runs[at[0]][0]).get(net.minecraft.core.component.DataComponents.PROFILE).partialProfile();
            ctx.assertTrue(runs[at[0]][1].equals(SkinBundle.era(icon)),runs[at[0]][0]+" list head era "+SkinBundle.era(icon));
            ctx.assertTrue(SkinBundle.get().override(name,SkinBundle.era(icon))!=null,"an override PNG exists for "+name+"@"+SkinBundle.era(icon));
            SoldierGameTests.log("AC-SKIN-ERA: %s body era=%s override=%s",runs[at[0]][0],SkinBundle.era(profile),SkinBundle.get().override(name,SkinBundle.era(icon)).texture().substring(0,8));
            GtBots.kill(server,name);
            at[0]++;spawned[0]=false;
            return false;
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_plain_bot_names",structure="fakesoldiers-gametest:arena",maxTicks=600)
    public void managedNativeProfilesUsePlainNamesWithoutChangingTheTeamOrUnmanagedPlayers(GameTestHelper ctx){
        String[] generic={null};boolean[] spawned={false};
        LeaderPanelGameTests.run(ctx,"gt_plain_names",(owner,tick)->{
            var server=ctx.getLevel().getServer();
            ctx.assertTrue(tick<500,"both normally spawned bots must connect and acquire their native marker");
            if(!spawned[0]){
                if(tick<3)return false;
                ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),ctx.absoluteVec(new Vec3(18.5,1,20.5)),0,
                        TroopFixture.SOLDIER,owner.getUUID(),true,4),"enqueue an actual managed generic bot");generic[0]=BotSpawning.lastSpawned;
                ctx.assertTrue(GtFixtures.spawn(ctx.getLevel(),ctx.absoluteVec(new Vec3(22.5,1,20.5)),0,
                        GtFixtures.UNDERSCORE,owner.getUUID(),true,4),"enqueue the actual named person through its normal pending path");
                spawned[0]=true;return false;
            }
            var first=NullArmy.units().get(generic[0]);var second=NullArmy.units().get(GtFixtures.UNDERSCORE.nick());
            if(first==null||second==null)return false;
            var bot=server.getPlayerList().getPlayer(first.id);var person=server.getPlayerList().getPlayer(second.id);
            if(bot==null||person==null||bot.tickCount<3||person.tickCount<3)return false;
            ctx.assertTrue(ManagedProfile.marked(bot.getGameProfile())&&ManagedProfile.marked(person.getGameProfile()),"both real constructor paths must mark the profile before initial player-list publication");
            ctx.assertTrue(!ManagedProfile.marked(owner.getGameProfile())&&NullIds.isNull(owner.getUUID()),"an ordinary non-mod Carpet actor must remain unmarked even with the NULL UUID prefix/skin");
            for(var actor:new ServerPlayer[]{bot,person}){
                ctx.assertTrue(StagedBots.managesProfile(actor.getGameProfile())&&actor.getUUID().equals(actor.getGameProfile().id())
                        &&actor.getScoreboardName().equals(actor.getGameProfile().name()),"marker must retain actual managed UUID and username");
                ctx.assertTrue(!StagedBots.managesProfile(new GameProfile(UUID.randomUUID(),actor.getScoreboardName())),"an unrelated same-name profile must not inherit managed admission after pending is consumed");
            }
            // This constructor receives an old unmarked profile for the already managed incarnation, without reconnecting/re-kitting the real body.
            var skin=person.getGameProfile().properties().get("textures").iterator().next();
            var sentinel=new Property("name-fixture","keep-this-property","keep-this-signature");
            var old=new GameProfile(person.getUUID(),person.getScoreboardName(),new PropertyMap(ImmutableMultimap.of("textures",skin,"name-fixture",sentinel)));
            var reconstructed=fake(ctx,old).getGameProfile();
            ctx.assertTrue(ManagedProfile.marked(reconstructed)&&reconstructed.id().equals(old.id())&&reconstructed.name().equals(old.name())
                    &&reconstructed.properties().get("textures").equals(old.properties().get("textures"))
                    &&reconstructed.properties().get("name-fixture").equals(old.properties().get("name-fixture"))
                    &&reconstructed.properties().size()==old.properties().size()+1&&!ManagedProfile.marked(old),"normal managed re-construction preserves native identity, signed skin, all unrelated properties and immutable source");
            var externalProfile=new GameProfile(UUID.randomUUID(),"gt_unmanaged",old.properties());
            ctx.assertTrue(!ManagedProfile.marked(fake(ctx,externalProfile).getGameProfile()),"an ordinary non-mod Carpet constructor must not add this marker");
            var sameNameReal=new ServerPlayer(server,ctx.getLevel(),new GameProfile(UUID.randomUUID(),person.getScoreboardName()),ClientInformation.createDefault());
            ctx.assertTrue(!ManagedProfile.marked(sameNameReal.getGameProfile()),"ordinary PlayerEntity construction cannot infer control from a person's name");

            var board=server.getScoreboard();PlayerTeam team=board.addPlayerTeam("bn_"+UUID.randomUUID().toString().substring(0,8));
            Map<String,PlayerTeam> oldTeams=new HashMap<>();
            try{
                team.setPlayerPrefix(Component.literal("[ALLY] ").withStyle(ChatFormatting.RED,ChatFormatting.BOLD));
                team.setPlayerSuffix(Component.literal(" /TEAM").withStyle(ChatFormatting.DARK_PURPLE,ChatFormatting.ITALIC));team.setColor(ChatFormatting.GREEN);
                team.setAllowFriendlyFire(false);team.setSeeFriendlyInvisibles(true);
                team.setNameTagVisibility(Team.Visibility.ALWAYS);team.setDeathMessageVisibility(Team.Visibility.NEVER);
                team.setCollisionRule(Team.CollisionRule.NEVER);
                for(var actor:new ServerPlayer[]{owner,bot,person}){
                    String name=actor.getScoreboardName();oldTeams.put(name,board.getPlayersTeam(name));board.addPlayerToTeam(name,team);
                }
                var names=new HashSet<>(team.getPlayers());var prefix=team.getPlayerPrefix().copy();var suffix=team.getPlayerSuffix().copy();
                for(var actor:new ServerPlayer[]{bot,person}){
                    var shown=actor.getDisplayName();var style=shown.getStyle();
                    ctx.assertTrue(shown.getString().equals(actor.getGameProfile().name())&&shown.getSiblings().isEmpty(),"actual marked player display must be only its unchanged native username");
                    ctx.assertTrue(style.getColor()==null&&!style.isBold()&&!style.isItalic()&&!style.isUnderlined()&&!style.isStrikethrough()&&!style.isObfuscated(),"actual name must carry no team color or visual formatting");
                    ctx.assertTrue(style.getHoverEvent()!=null&&style.getInsertion()!=null,"native player hover/insertion metadata must survive name simplification");
                    ctx.assertTrue(board.getPlayersTeam(actor.getScoreboardName())==team,"display simplification cannot remove the bot from its real team");
                }
                ctx.assertTrue(owner.getDisplayName().getString().equals("[ALLY] "+owner.getGameProfile().name()+" /TEAM")
                        &&sameNameReal.getDisplayName().getString().equals("[ALLY] "+person.getGameProfile().name()+" /TEAM"),"same-team uncontrolled Carpet and same-name ordinary player must retain vanilla decorations");
                ctx.assertTrue(names.equals(new HashSet<>(team.getPlayers()))&&prefix.equals(team.getPlayerPrefix())&&suffix.equals(team.getPlayerSuffix())
                        &&team.getColor()==ChatFormatting.GREEN&&!team.isAllowFriendlyFire()&&team.canSeeFriendlyInvisibles()
                        &&team.getNameTagVisibility()==Team.Visibility.ALWAYS&&team.getDeathMessageVisibility()==Team.Visibility.NEVER
                        &&team.getCollisionRule()==Team.CollisionRule.NEVER,"native display queries must preserve all team decorations, membership and gameplay flags");
                SoldierGameTests.log("AC-PLAIN-BOT-NAMES actual managed generic/person constructor+display passed; unmanaged Carpet, same-name ordinary player, native properties/identity/team flags retained; client Tab/head rendering not exercised");
                return true;
            }finally{
                for(var entry:oldTeams.entrySet()){
                    if(board.getPlayersTeam(entry.getKey())==team)board.removePlayerFromTeam(entry.getKey(),team);
                    if(entry.getValue()!=null)board.addPlayerToTeam(entry.getKey(),entry.getValue());
                }
                board.removePlayerTeam(team);
            }
        });
    }
    /** p2 §3.9：原来反射造 Carpet 假人、经 CarpetProfileMixin 改档案；现在同一改写在 BotProfiles.dress，身体是 BotPlayer */
    private static ServerPlayer fake(GameTestHelper ctx,GameProfile profile){
        return new io.github.noncontextual.playerecho.bot.BotPlayer(ctx.getLevel().getServer(),ctx.getLevel(),BotProfiles.dress(profile),ClientInformation.createDefault());
    }
}
