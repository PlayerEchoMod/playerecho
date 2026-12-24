package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.boss.CustomFactions.Edit;
import io.github.noncontextual.playerecho.boss.FactionTemplate;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/** 自建阵营技能勾选页（3 行）：10–14 五项阵营技能开关，18 返回阵营编辑页。 */
final class FactionSkillsPage extends PanelMenu {
    static final int ROWS = 3, START = 10, BACK = 18, SAVE = 26;
    private final SimpleContainer inv;
    private final PanelDraft<Edit> draft;

    private FactionSkillsPage(int id, Inventory playerInv, ServerPlayer viewer, SimpleContainer inv, PanelDraft<Edit> draft) {
        super(MenuType.GENERIC_9x3, id, playerInv, inv, ROWS, viewer);
        this.inv = inv;
        this.draft = draft;
    }

    static void open(ServerPlayer p, PanelDraft<Edit> draft) {
        show(p, Component.literal(PanelTitle.FACTION_SKILLS), (id, inv) -> new FactionSkillsPage(id, inv, p, new SimpleContainer(ROWS * 9), draft));
    }

    @Override protected void draw() {
        for (int i = 0; i < ROWS * 9; i++) inv.setItem(i, StrikePanel.filler());
        List<String> enabled = draft.value().template().factionSkills();
        for (int i = 0; i < FactionTemplate.FACTION_SKILLS.size(); i++) {
            String key = FactionTemplate.FACTION_SKILLS.get(i);
            boolean on = enabled.contains(key);
            var cell = PanelCell.of(icon(key)).name(Component.literal(label(key)), on ? ChatFormatting.GREEN : ChatFormatting.GRAY).glint(on)
                    .kv(Component.literal("状态"), Component.literal(on ? "已启用" : "未启用"), on ? PanelCell.Tone.VALUE : PanelCell.Tone.MUTED);
            if (!draft.readOnly()) cell.left(Component.literal(on ? "关闭" : "启用"));
            inv.setItem(START + i, cell.build());
        }
        inv.setItem(BACK, PanelClick.backButton(PanelLore.tr(draft.readOnly() ? "nav.back" : "nav.cancel"))
                .about(draft.readOnly() ? PanelLore.tr("faction.squads") : PanelLore.tr("edit.discard"))
                .left(PanelLore.tr("nav.back")).build());
        if (!draft.readOnly()) {
            var save = PanelCell.of(Items.EMERALD).name(PanelLore.tr("nav.ok"), ChatFormatting.AQUA).left(PanelLore.tr("nav.ok"));
            if (draft.dirty()) save.mark(PanelLore.tr("edit.changed"));
            inv.setItem(SAVE, save.build());
        }
    }

    @Override protected PanelClick.Kind kindAt(int slot) {
        if (slot == BACK) return PanelClick.Kind.ENTRY;
        if (slot == SAVE && !draft.readOnly()) return PanelClick.Kind.ACTION;
        int i = slot - START;
        return i >= 0 && i < FactionTemplate.FACTION_SKILLS.size() ? PanelClick.Kind.STATE : null;
    }

    @Override protected boolean opOnly(int slot, PanelClick.Click click) {
        return slot != BACK;
    }

    @Override protected boolean onClick(int slot, PanelClick.Click click) {
        if (slot == BACK) {
            draft.back.run();
            return true;
        }
        if (slot == SAVE && !draft.readOnly()) {
            draft.save();
            return true;
        }
        if (draft.readOnly()) return false;
        int i = slot - START;
        if (i < 0 || i >= FactionTemplate.FACTION_SKILLS.size()) return false;
        String key = FactionTemplate.FACTION_SKILLS.get(i);
        var next = new ArrayList<>(draft.value().template().factionSkills());
        if (!next.remove(key)) next.add(key);
        draft.set(draft.value().with(draft.value().template().withFactionSkills(next)));
        draw();
        sendAllDataToRemote();
        return false;
    }

    static String label(String id) {
        return switch (id) {
            case "witherCannon" -> "凋零轨道炮";
            case "tntMinecart" -> "TNT 矿车轰炸";
            case "mobOrbital" -> "生物轨道炮";
            case "orbitalCannon" -> "轨道炮";
            case "wolfCannon" -> "狼群轨道炮";
            default -> id;
        };
    }

    private static Item icon(String id) {
        return switch (id) {
            case "witherCannon" -> Items.WITHER_SKELETON_SKULL;
            case "tntMinecart" -> Items.TNT_MINECART;
            case "mobOrbital" -> Items.SPAWNER;
            case "orbitalCannon" -> Items.END_CRYSTAL;
            default -> Items.BONE;
        };
    }
}
