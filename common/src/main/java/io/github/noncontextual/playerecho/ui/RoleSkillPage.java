package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.MemberGrants;
import io.github.noncontextual.playerecho.kits.Abilities;
import io.github.noncontextual.playerecho.world.SettingKey;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;

/**
 * 首领面板右上角右键的子页「特殊角色自动技能」（special_role_autoskills_1210 §1、ontology §5.1）：按 MemberGrants 列这支军队可授权的项，
 * 每项开 / 关（缺省关），同命令 army set roleskill &lt;能力:Bot&gt; &lt;on|off&gt;；首格之后是维持在场页（MaintainPage，ontology §9.4）的入口
 */
final class RoleSkillPage {
    private RoleSkillPage() {}

    /** AUTOSW1221（panel_1221.md）自动化开关格：本页与维持在场页首格共用，同命令 config automation */
    static LeaderChoices.Choice automation(ServerPlayer viewer, LeaderArmy army, Runnable reopen) {
        boolean on = army.automation;
        return LeaderChoices.Choice.state(StrikePanel.cell(Items.REDSTONE_TORCH, "自动化", ChatFormatting.AQUA).glint(on)
                .intro("开着时，各编制行在场少于维持在场数就开地狱门补兵，下面开着的角色技能也自动放")
                .kv("当前", on ? "开" : "关", PanelCell.Tone.of(on)).left("开 / 关").right("开 / 关").build(), (right, shift) -> {
            var result = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(viewer),
                    LeaderDispatcher.Action.set(army.faction, SettingKey.AUTOMATION, on ? "off" : "on"));
            LeaderNotify.actionBar(viewer, result.text());
            reopen.run();
        });
    }

    static void open(ServerPlayer viewer, LeaderArmy army, Runnable back) {
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        List<MemberGrants.Option> skills = MemberGrants.of(army);
        Runnable here = () -> open(viewer, army, back);
        choices.add(automation(viewer, army, here));
        choices.add(new LeaderChoices.Choice(StrikePanel.cell(Items.OBSIDIAN, PanelTitle.MAINTAIN, ChatFormatting.AQUA)
                .intro("自动化开着时，各编制行在场低于这里的数就开门补兵").left("打开").build(), () -> MaintainPage.open(viewer, army, here)));
        for (MemberGrants.Option s : skills) {
            boolean on = army.grants.contains(s.key());
            choices.add(LeaderChoices.Choice.state(StrikePanel.cell(icon(s), s.label(), ChatFormatting.AQUA).glint(on)
                    .intro(Abilities.byId(s.ability()).effect()).intro("角色不在场、阵亡或不属于本军时不放").kv("当前", on ? "开" : "关", PanelCell.Tone.of(on)).left("开 / 关").right("开 / 关").build(), (right, shift) -> {
                var result = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(viewer),
                        LeaderDispatcher.Action.set(army.faction, SettingKey.ROLE_SKILL, s.key(), on ? "off" : "on"));
                LeaderNotify.actionBar(viewer, result.text());
                open(viewer, army, back);
            }));
        }
        LeaderChoices.single(viewer, PanelTitle.ROLE_SKILLS, choices, back, true);
    }

    private static Item icon(MemberGrants.Option s) {
        return Abilities.WITHER_CANNON.equals(s.ability()) ? Items.WITHER_SKELETON_SKULL : Items.FISHING_ROD;
    }
}
