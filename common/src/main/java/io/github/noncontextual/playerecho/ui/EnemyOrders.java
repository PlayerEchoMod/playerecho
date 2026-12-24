package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.boss.FactionTemplate;
import io.github.noncontextual.playerecho.boss.SummonTactics;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import io.github.noncontextual.playerecho.weapons.WitherCannonPattern;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static io.github.noncontextual.playerecho.ui.StrikePanel.cell;

final class EnemyOrders {
    private final Map<Integer, SummonTactics> orders = new HashMap<>();

    private FactionTemplate source;

    boolean matches(FactionTemplate template) { return orders.isEmpty() || template.equals(source); }

    Map<Integer, SummonTactics> snapshot() { return Map.copyOf(orders); }

    int size() { return orders.size(); }

    static boolean available(FactionTemplate template) {
        return template.squads().stream().anyMatch(s -> s.size() > 0 && (SummonTactics.canForm(s) || SummonTactics.canCannon(template, s)));
    }

    void open(ServerPlayer player, FactionTemplate template, Runnable back) {
        if (!matches(template)) orders.clear();
        source = template;
        var choices = new ArrayList<LeaderChoices.Choice>();
        for (int i = 0; i < template.squads().size(); i++) {
            int number = i + 1;
            var squad = template.squads().get(i);
            if (squad.size() == 0) continue;
            boolean artillery = SummonTactics.canCannon(template, squad);
            if (!artillery && !SummonTactics.canForm(squad)) continue;
            var current = orders.getOrDefault(number, SummonTactics.DEFAULT);
            var card = cell(Items.WHITE_BANNER, "编队 " + number, ChatFormatting.AQUA)
                    .kv("人数", Integer.toString(squad.size()), PanelCell.Tone.VALUE)
                    .kv("仪态阵型", StanceFlow.formationLabel(current.formation().formation()), PanelCell.Tone.VALUE)
                    .kv("凋零炮", !artillery ? "不可用" : current.cannon() == null ? "自动" : current.cannon().waves().size() + " 波", PanelCell.Tone.VALUE)
                    .left("编辑本队").glint(orders.containsKey(number));
            choices.add(new LeaderChoices.Choice(card.build(),
                    () -> edit(player, squad, number, artillery, () -> open(player, template, back))));
        }
        LeaderChoices.admin(player, "敌军编队设置", choices, back, null, List.of(), 0, true);
    }

    private void edit(ServerPlayer player, FactionTemplate.Squad squad, int number, boolean artillery, Runnable back) {
        var choices = new ArrayList<LeaderChoices.Choice>();
        var current = orders.getOrDefault(number, SummonTactics.DEFAULT);
        Ceremony form = current.formation();
        Runnable again = () -> edit(player, squad, number, artillery, back);
        java.util.function.Consumer<Ceremony> apply = next -> {
            save(number, new SummonTactics(next, current.cannon()));
            again.run();
        };
        if (SummonTactics.canForm(squad)) {
            choices.add(LeaderChoices.Choice.state(cell(Items.ARMOR_STAND, "仪态阵型", ChatFormatting.AQUA)
                    .kv("当前", StanceFlow.formationLabel(form.formation()), PanelCell.Tone.VALUE).left("下一个").right("上一个").build(), (right, shift) -> {
                var shapes = Ceremony.Formation.values();
                apply.accept(form.withFormation(shapes[Math.floorMod(form.formation().ordinal() + (right ? -1 : 1), shapes.length)]));
            }));
            if (current.marching()) {
                choices.add(new LeaderChoices.Choice(cell(Items.LEAD, "站位间距", ChatFormatting.AQUA)
                        .kv("当前", form.spacing() + " 格", PanelCell.Tone.VALUE).left("+1").right("-1").build(), () -> {}, (right, shift) ->
                        apply.accept(form.withSpacing(form.spacing() + (right ? -1 : 1)))));
                if (form.formation() == Ceremony.Formation.SQUARE)
                    choices.add(new LeaderChoices.Choice(cell(Items.IRON_BARS, "每排人数", ChatFormatting.AQUA)
                            .kv("当前", StanceFlow.columnsLabel(form.columns()), PanelCell.Tone.VALUE).left("+1").right("-1").shift("步长 ×10").build(),
                            () -> {}, (right, shift) -> apply.accept(form.withColumns(form.columns() + new PanelClick.Click(right, shift, -1).step()))));
            }
        } else choices.add(LeaderChoices.Choice.info(cell(Items.GRAY_DYE, "沿用原移动命令", ChatFormatting.GRAY)
                .intro("仅有首领、随员且无指定移动命令的编队可列队").build()));
        if (artillery) choices.add(new LeaderChoices.Choice(cell(Items.WITHER_SKELETON_SKULL, "凋零炮", ChatFormatting.AQUA)
                .kv("当前", current.cannon() == null ? "自动" : current.cannon().waves().size() + " 波", PanelCell.Tone.VALUE)
                .intro("仅已有开炮能力的单位生效，沿用原冷却和目标判定")
                .left("编辑本队波次").right("恢复自动").build(), () -> {}, (right, shift) -> {
            if (right) {
                save(number, new SummonTactics(form, null));
                again.run();
                return;
            }
            var draft = new WitherCannonPattern.Settings();
            if (current.cannon() != null) draft.applyTemplate(current.cannon());
            var before = draft.toTemplate("summon", "敌军波次");
            new CannonWaves(player, draft, true, () -> {
                var edited = draft.toTemplate(before.id(), before.name());
                if (!before.equals(edited)) save(number, new SummonTactics(form, edited));
                again.run();
            }).open();
        }, PanelClick.Kind.EDITABLE, null));
        if (orders.containsKey(number)) choices.add(new LeaderChoices.Choice(cell(Items.WATER_BUCKET, "恢复默认", ChatFormatting.YELLOW)
                .left("重置本队").build(), () -> { orders.remove(number); again.run(); }));
        LeaderChoices.admin(player, "编队 " + number, choices, back, null, List.of(), 0, false);
    }

    private void save(int number, SummonTactics value) {
        if (!value.marching() && value.cannon() == null) orders.remove(number);
        else orders.put(number, value);
    }
}
