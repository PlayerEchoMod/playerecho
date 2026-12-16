package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.RoleSkills;
import io.github.noncontextual.playerecho.world.SettingKey;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;

/**
 * 首领面板右上角右键的子页「特殊角色自动技能」（special_role_autoskills_1210 §1）：按 RoleSkills 定义表列本阵营的项，每项开 / 关（缺省关），
 * 同命令 army set roleskill &lt;角色:技能&gt; &lt;on|off&gt;
 */
final class RoleSkillPage {
    static final String HEADER = "[本队特殊角色]存在时，自动释放的技能", EMPTY = "当前阵营暂无可配置的特殊角色自动技能";

    private RoleSkillPage() {}

    static void open(ServerPlayer viewer, LeaderArmy army, Runnable back) {
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        List<RoleSkills.Skill> skills = RoleSkills.of(army);
        choices.add(LeaderChoices.Choice.info(StrikePanel.cell(Items.WRITABLE_BOOK, HEADER, ChatFormatting.AQUA)
                .intro(skills.isEmpty() ? EMPTY : "每项缺省关闭，按项开关").intro("角色不在场、阵亡或不属于本军时不放").build()));
        for (RoleSkills.Skill s : skills) {
            boolean on = army.roleSkills.contains(s.key());
            choices.add(LeaderChoices.Choice.state(StrikePanel.cell(icon(s), s.role() + " · " + s.label(), ChatFormatting.AQUA).glint(on)
                    .intro(s.note()).kv("当前", on ? "开" : "关", PanelCell.Tone.of(on)).left("开 / 关").right("开 / 关").build(), (right, shift) -> {
                var result = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(viewer),
                        LeaderDispatcher.Action.set(army.faction, SettingKey.ROLE_SKILL, s.key(), on ? "off" : "on"));
                LeaderNotify.actionBar(viewer, result.text());
                open(viewer, army, back);
            }));
        }
        LeaderChoices.single(viewer, PanelTitle.ROLE_SKILLS, choices, back, true);
    }

    private static Item icon(RoleSkills.Skill s) {
        return RoleSkills.WITHER.equals(s.key()) ? Items.WITHER_SKELETON_SKULL : Items.FISHING_ROD;
    }
}
