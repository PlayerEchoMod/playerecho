package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.army.BotNames;
import io.github.noncontextual.playerecho.army.NullIds;
import io.github.noncontextual.playerecho.world.ManagedProfile;
import com.google.common.collect.ImmutableMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;

import static org.junit.jupiter.api.Assertions.*;

class BotNamesTest {
    @Test void markingKeepsNativeIdentityTexturesAndAllSignedPropertiesWithoutMutatingTheSource(){
        var texture=new Property("textures","skin","signature");var extra=new Property("other","sentinel","other-signature");
        var original=new GameProfile(UUID.randomUUID(),"Native_Account",new PropertyMap(ImmutableMultimap.of("textures",texture,"other",extra)));
        var marked=ManagedProfile.mark(original);
        assertEquals(original.id(),marked.id());assertEquals(original.name(),marked.name());
        assertEquals(original.properties().get("textures"),marked.properties().get("textures"));
        assertEquals(original.properties().get("other"),marked.properties().get("other"));
        assertEquals(original.properties().size()+1,marked.properties().size());
        assertFalse(ManagedProfile.marked(original));assertTrue(ManagedProfile.marked(marked));assertSame(marked,ManagedProfile.mark(marked));
    }
    @Test void namesUuidPrefixesAndTheExistingNullSkinCannotMarkUncontrolledPlayers(){
        var decorated=Component.literal("[TEAM] name").withStyle(ChatFormatting.RED,ChatFormatting.BOLD);
        for(String name:new String[]{"_________","_slicee","Mace_1","RealPlayer"}){
            var profile=new GameProfile(new UUID(NullIds.PREFIX<<32,1),name);
            assertFalse(ManagedProfile.marked(profile));assertSame(decorated,BotNames.display(profile,decorated));
        }
        var skin=io.github.noncontextual.playerecho.world.SkinCards.get().apply(new GameProfile(UUID.randomUUID(),"skin_only_control"),new io.github.noncontextual.playerecho.world.SkinCards.Look(io.github.noncontextual.playerecho.world.SkinCards.NULL,null,null));
        assertTrue(ArmyFixtures.nullSkin(skin));assertFalse(ManagedProfile.marked(skin));assertSame(decorated,BotNames.display(skin,decorated));
    }
    @Test void ordinaryNameDropsAllDecorationButKeepsVanillaInteractionMetadata(){
        var profile=ManagedProfile.mark(new GameProfile(UUID.randomUUID(),"Native_Account"));
        var click=new ClickEvent.SuggestCommand("/msg Native_Account ");var hover=new HoverEvent.ShowText(Component.literal("native player hover"));
        var original=Component.literal("[TEAM] ").append(Component.literal("nickname").withStyle(ChatFormatting.AQUA)).append(" suffix")
                .withStyle(style->style.withColor(ChatFormatting.RED).withBold(true).withItalic(true).withUnderlined(true).withStrikethrough(true).withObfuscated(true)
                        .withClickEvent(click).withHoverEvent(hover).withInsertion("Native_Account"));
        var plain=BotNames.display(profile,original);var style=plain.getStyle();
        assertEquals("Native_Account",plain.getString());assertTrue(plain.getSiblings().isEmpty());assertNull(style.getColor());
        assertFalse(style.isBold());assertFalse(style.isItalic());assertFalse(style.isUnderlined());assertFalse(style.isStrikethrough());assertFalse(style.isObfuscated());
        assertEquals(click,style.getClickEvent());assertEquals(hover,style.getHoverEvent());assertEquals("Native_Account",style.getInsertion());
        assertEquals("[TEAM] nickname suffix",original.getString());assertTrue(original.getStyle().isBold());assertTrue(original.getStyle().isItalic());
    }
}
