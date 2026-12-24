package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.kits.KitIcons;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import io.github.noncontextual.playerecho.world.SkinCards;
import java.util.function.BooleanSupplier;

/** Player cards share a title format while the caller keeps the ID and operation. */
public final class PanelHeads {
    /** pecho_ui_1214 §7 按所有者与完整引用取头像（custom:N 查本人分区，不截成内置 id） */
    static ItemStack skin(java.util.UUID owner, String ref) {
        var look = ref == null ? null : io.github.noncontextual.playerecho.army.Players.skin(owner, ref);
        return look == null ? new ItemStack(net.minecraft.world.item.Items.PLAYER_HEAD) : head(ref, look);
    }

    /** Bot 卡片图标：有皮肤用头像；否则回退套装里的花纹盾 → 纹饰胸甲 → 默认头 */
    static ItemStack bot(ServerPlayer viewer, io.github.noncontextual.playerecho.army.BotEntries.Bot bot) {
        if (bot == null) return new ItemStack(net.minecraft.world.item.Items.PLAYER_HEAD);
        String skinRef = bot.previewSkin();
        String kit = io.github.noncontextual.playerecho.kits.KitPacks.kitId(bot.previewKit());
        if (bot.nick() != null && BotFields.accountSkin(bot.skin())) {
            var cards = SkinCards.get();
            var account = cards.person(bot.nick(), kit);
            if (account.skin() != null) return head(bot.nick(), account);
            var profile = io.github.noncontextual.playerecho.world.SkinBundle.get().headProfile(bot.nick(), account.era());
            if (profile != null) return head(profile);
        }
        var look = skinRef == null ? null : io.github.noncontextual.playerecho.army.Players.skin(viewer.getUUID(), skinRef);
        if (look != null) return head(skinRef, SkinCards.get().forKit(look, kit));
        ItemStack gear = KitIcons.gearIcon(viewer.level().getServer(), viewer.getUUID(), bot.previewKit());
        return gear != null ? gear : new ItemStack(net.minecraft.world.item.Items.PLAYER_HEAD);
    }

    /** §7.1 还没入表的签名皮肤（{value, signature}） */
    static ItemStack signed(com.google.gson.JsonObject signed) {
        String value = signed.get("value").getAsString();
        return head(value, new SkinCards.Look(null, null, null, new com.mojang.authlib.properties.Property("textures", value, signed.get("signature").getAsString())));
    }

    private static ItemStack head(String seed, SkinCards.Look look) {
        var profile = new com.mojang.authlib.GameProfile(java.util.UUID.nameUUIDFromBytes(seed.getBytes(java.nio.charset.StandardCharsets.UTF_8)), "Preview");
        return head(SkinCards.get().apply(profile, look));
    }

    private static ItemStack head(com.mojang.authlib.GameProfile profile) {
        var head = new ItemStack(net.minecraft.world.item.Items.PLAYER_HEAD);
        head.set(net.minecraft.core.component.DataComponents.PROFILE,
                net.minecraft.world.item.component.ResolvableProfile.createResolved(profile));
        return head;
    }

    private PanelHeads() {}

    public static String name(ServerPlayer player) {
        return player.getName().getString();
    }

    static PanelCell cell(ItemStack icon, String name, boolean selected, ChatFormatting color) {
        return StrikePanel.cell(icon, selected ? "✔ " + name : name, selected ? ChatFormatting.GREEN : color).glint(selected);
    }

    static LeaderChoices.Choice pick(ServerPlayer player, BooleanSupplier selected, Runnable pick, String action) {
        return LeaderChoices.Choice.tick(cell(KitIcons.playerHead(player), name(player), false, ChatFormatting.AQUA).left(action).build(), selected, pick);
    }
}
