package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.TokenBanners;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.ui.LeaderChoices.Choice;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** TOKBANNER1213：design/token_banner_1213.md §4 */
public final class TokenBannerPage {
    private TokenBannerPage() {}

    public static final String PREVIEW = "信物盾", BASE = "底色", ADD = "添加图案", REMOVE = "删除最后一层", RESET = "恢复阵营默认";

    public static void open(ServerPlayer player, String army) {
        MinecraftServer server = player.level().getServer();
        TokenBanners.Spec spec = TokenBanners.spec(server, army);
        if (spec == null) {
            LeaderNotify.actionBar(player, StrikePanel.unavailable("这件信物没有旗帜图案"));
            return;
        }
        int n = spec.layers().size();
        boolean custom = TokenBanners.custom(server, army);
        PanelCell preview = PanelCell.of(Tokens.preview(server, army)).display().hideTooltipParts()
                .name(LeaderArmy.labelOf(army) + " " + PREVIEW, ChatFormatting.AQUA)
                .kv(BASE, dyeName(spec.base()), PanelCell.Tone.VALUE)
                .kv("层数", n + " / " + TokenBanners.MAX_LAYERS, PanelCell.Tone.count(n))
                .kv("来源", custom ? "自定义" : "阵营默认", PanelCell.Tone.VALUE);
        for (int i = 0; i < n; i++) preview.kv(layerLine(server, i, spec.layers().get(i)));
        List<Choice> choices = new ArrayList<>();
        choices.add(Choice.info(preview.build()));
        choices.add(new Choice(PanelCell.of(DyeItem.byColor(dye(spec.base()))).name(BASE, ChatFormatting.AQUA).intro("盾面的底色")
                .kv("当前", dyeName(spec.base()), PanelCell.Tone.VALUE).left("选择底色").build(),
                () -> pickColor(player, PanelTitle.BANNER_BASE, spec.base(),
                        color -> apply(player, army, current(player, army).withBase(color), "已改底色：" + dyeName(color)), () -> open(player, army)),
                null, PanelClick.Kind.ENTRY, null));
        String full = n >= TokenBanners.MAX_LAYERS ? "已有 " + TokenBanners.MAX_LAYERS + " 层（盾最多显示 " + TokenBanners.MAX_LAYERS + " 层）" : null;
        choices.add(Choice.guarded(guarded(Items.LOOM, ADD, "在最上面加一层图案。先选颜色，再选图案", full)
                        .kv("层数", n + " / " + TokenBanners.MAX_LAYERS, PanelCell.Tone.count(n)).left(full == null ? "选择颜色与图案" : null).build(),
                () -> full,
                () -> pickColor(player, PanelTitle.BANNER_COLOR, null, color -> pickPattern(player, army, color), () -> open(player, army))));
        String empty = n == 0 ? "没有图案可删" : null;
        PanelCell remove = guarded(Items.CAULDRON, REMOVE, "删掉最上面的一层", empty);
        if (n > 0) remove.kv(layerLine(server, n - 1, spec.layers().get(n - 1))).left("删除第 " + n + " 层");
        choices.add(Choice.guarded(remove.build(), () -> empty,
                () -> apply(player, army, current(player, army).withoutLast(), "已删除第 " + n + " 层")));
        String plain = custom ? null : "现在就是阵营默认";
        Choice reset = Choice.guarded(guarded(Items.WHITE_BANNER, RESET, "删除你的自定义图案，使用这个阵营原来的图案", plain)
                .left(plain == null ? "恢复阵营默认" : null).build(), () -> plain, () -> apply(player, army, null, "已恢复阵营默认"));
        LeaderChoices.admin(player, PanelTitle.TOKEN_BANNER, choices, () -> SpecialItemsPanel.openTokens(player), null, List.of(reset), 0, false);
    }

    private static TokenBanners.Spec current(ServerPlayer player, String army) {
        return TokenBanners.spec(player.level().getServer(), army);
    }

    private static void apply(ServerPlayer player, String army, TokenBanners.Spec next, String done) {
        boolean ok = TokenBanners.save(player.level().getServer(), army, next);
        LeaderNotify.actionBar(player, ok ? done : "保存失败，图案没有改");
        open(player, army);
    }

    private static PanelCell guarded(net.minecraft.world.item.Item icon, String name, String intro, String no) {
        return PanelCell.of(no == null ? icon : Items.GRAY_STAINED_GLASS_PANE).name(name, no == null ? ChatFormatting.AQUA : ChatFormatting.GRAY)
                .unavailable(no).intro(intro);
    }

    private static void pickColor(ServerPlayer player, String title, String current, Consumer<String> pick, Runnable back) {
        List<Choice> out = new ArrayList<>();
        for (DyeColor c : DyeColor.values()) {
            ItemStack icon = PanelCell.of(DyeItem.byColor(c)).name(dyeName(c), ChatFormatting.WHITE).kv("颜色", dyeName(c), PanelCell.Tone.VALUE)
                    .left("选这个颜色").build();
            out.add(Choice.tick(icon, () -> c.getName().equals(current), () -> pick.accept(c.getName())));
        }
        LeaderChoices.admin(player, title, out, back, null, List.of(), 0, false);
    }

    private static void pickPattern(ServerPlayer player, String army, String color) {
        MinecraftServer server = player.level().getServer();
        TokenBanners.Spec spec = current(player, army);
        int layer = spec.layers().size() + 1;
        List<Choice> out = new ArrayList<>();
        for (var holder : server.registryAccess().lookupOrThrow(Registries.BANNER_PATTERN).listElements().toList()) {
            FactionDefs.BannerLayer added = new FactionDefs.BannerLayer(holder.key().identifier().toString(), color);
            ItemStack icon = new ItemStack(Items.SHIELD);
            TokenBanners.dress(icon, TokenBanners.look(server, spec.plus(added)));
            ItemStack cell = PanelCell.of(icon).display().hideTooltipParts().kv("颜色", dyeName(color), PanelCell.Tone.VALUE)
                    .kv("加在", "第 " + layer + " 层", PanelCell.Tone.VALUE).left("添加这一层").build();
            cell.set(DataComponents.CUSTOM_NAME, Component.translatable(holder.value().translationKey() + "." + color)
                    .withStyle(s -> s.withItalic(false).withBold(true).withColor(ChatFormatting.WHITE)));
            out.add(new Choice(cell, () -> apply(player, army, current(player, army).plus(added), "已添加第 " + layer + " 层（" + dyeName(color) + "）")));
        }
        LeaderChoices.admin(player, PanelTitle.BANNER_PATTERN, out,
                () -> pickColor(player, PanelTitle.BANNER_COLOR, null, c -> pickPattern(player, army, c), () -> open(player, army)), null, List.of(), 0, false);
    }

    private static Component layerLine(MinecraftServer server, int index, FactionDefs.BannerLayer layer) {
        Identifier id = Identifier.tryParse(layer.pattern());
        var holder = id == null ? null : server.registryAccess().lookupOrThrow(Registries.BANNER_PATTERN).get(id).orElse(null);
        Component name = holder == null ? Component.literal(layer.pattern())
                : Component.translatable(holder.value().translationKey() + "." + layer.color());
        return PanelLore.stat("第 " + (index + 1) + " 层", Component.empty().append(name).append("（" + dyeName(layer.color()) + "）"), ChatFormatting.AQUA);
    }

    private static DyeColor dye(String name) {
        return DyeColor.byName(name, DyeColor.WHITE);
    }

    static String dyeName(String name) {
        return dyeName(dye(name));
    }

    /** §4 */
    static String dyeName(DyeColor c) {
        return switch (c) {
            case WHITE -> "白色";
            case ORANGE -> "橙色";
            case MAGENTA -> "品红色";
            case LIGHT_BLUE -> "淡蓝色";
            case YELLOW -> "黄色";
            case LIME -> "黄绿色";
            case PINK -> "粉红色";
            case GRAY -> "灰色";
            case LIGHT_GRAY -> "淡灰色";
            case CYAN -> "青色";
            case PURPLE -> "紫色";
            case BLUE -> "蓝色";
            case BROWN -> "棕色";
            case GREEN -> "绿色";
            case RED -> "红色";
            case BLACK -> "黑色";
        };
    }
}
