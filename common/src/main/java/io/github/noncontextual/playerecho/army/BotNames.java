package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.world.ManagedProfile;
import com.mojang.authlib.GameProfile;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;

/** Native profile properties transport this display-only identity to modded clients. */
public final class BotNames {
    private BotNames(){}

    public static Component display(GameProfile profile,Component original) {
        if(!ManagedProfile.marked(profile))return original;
        var source=original.getStyle();
        var plain=Style.EMPTY.withBold(false).withItalic(false).withUnderlined(false).withStrikethrough(false).withObfuscated(false)
                .withHoverEvent(source.getHoverEvent()).withClickEvent(source.getClickEvent()).withInsertion(source.getInsertion());
        return Component.literal(ManagedProfile.familyName(profile)).setStyle(plain);
    }
}
