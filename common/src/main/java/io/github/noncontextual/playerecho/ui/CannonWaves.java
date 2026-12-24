package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.weapons.WitherCannonPattern;
import io.github.noncontextual.playerecho.weapons.WitherCannonPattern.Wave;
import io.github.noncontextual.playerecho.weapons.WitherCannonPattern.Pattern;
import io.github.noncontextual.playerecho.ui.PanelCell.Tone;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;

import static io.github.noncontextual.playerecho.ui.StrikePanel.*;
import static io.github.noncontextual.playerecho.ui.StrikeCannonPage.cannonItem;

record CannonWaves(ServerPlayer viewer, WitherCannonPattern.Settings d, boolean admin, Runnable back) {
    private void show(String title, List<LeaderChoices.Choice> choices, Runnable leave) {
        if (admin) LeaderChoices.admin(viewer, title, choices, leave, null, List.of(), 0, false);
        else LeaderChoices.single(viewer, title, choices, leave, false);
    }

    private void replace(int index, Wave wave) {
        if (index < 0) d.primaryWave(wave);
        else d.extraWaves.set(index, wave);
    }

    void open() {
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        // 1. 切换追踪模式
        choices.add(new LeaderChoices.Choice(cell(Items.COMPASS, "追踪模式", ChatFormatting.AQUA)
                .kv("当前模式", d.tracking.label, Tone.VALUE)
                .intro("锁定首发坐标 = 连炸同一片阵地；每波追踪 = 每波重新定位目标")
                .left("切换追踪模式").build(), () -> {
            d.tracking = d.tracking == WitherCannonPattern.Tracking.LOCK_FIRST ? WitherCannonPattern.Tracking.RETRACK : WitherCannonPattern.Tracking.LOCK_FIRST;
            open();
        }));
        // 2. 追加当前主波（默认间隔 20 tick）
        choices.add(new LeaderChoices.Choice(cell(Items.LIME_DYE, "追加当前波到序列", ChatFormatting.GREEN)
                .intro("将当前图样/弹头/高度/直径追加为下一波（默认间隔 20 tick）")
                .kv("当前波数", d.waves().size() + " / " + WitherCannonPattern.MAX_WAVES, Tone.count(d.waves().size()))
                .left("追加一波").build(), () -> {
            if (d.extraWaves.size() >= WitherCannonPattern.MAX_WAVES - 1) {
                LeaderNotify.actionBar(viewer, unavailable("最多 " + WitherCannonPattern.MAX_WAVES + " 波"));
                return;
            }
            WitherCannonPattern.Wave base = d.primaryWave();
            d.extraWaves.add(new WitherCannonPattern.Wave(base.pattern(), base.count(), base.heightOffset(), base.diameter(), 20));
            open();
        }));
        if (!d.extraWaves.isEmpty()) {
            choices.add(new LeaderChoices.Choice(cell(Items.BUCKET, "清空追加波（恢复单波）", ChatFormatting.YELLOW)
                    .left("清空追加波").build(), () -> {
                d.extraWaves.clear();
                open();
            }));
        }
        List<WitherCannonPattern.Wave> all = d.waves();
        for (int i = 0; i < all.size(); i++) {
            WitherCannonPattern.Wave w = all.get(i);
            PanelCell wc = cell(cannonItem(w.pattern()), w.pattern().label, ChatFormatting.GRAY).count(i + 1)
                    .kv("波次", (i + 1) + " / " + all.size(), Tone.VALUE)
                    .kv("弹头", w.count() + " 发", Tone.count(w.count()))
                    .kv("抬升高度", "+" + w.heightOffset() + " 格", Tone.VALUE);
            if (w.pattern().hasDiameter()) wc.kv("圆盘直径", w.diameter() + " 格", Tone.VALUE);
            if (i == 0) {
                choices.add(new LeaderChoices.Choice(wc.left(admin ? "编辑首波" : "回主面板编辑首波").build(), admin ? () -> editWave(-1) : back));
                continue;
            }
            int index = i - 1;
            wc.kv("波次间隔", w.delayTicks() + " tick", Tone.VALUE)
                    .intro("相对上一波，0 tick 表示同时发射")
                    .left("间隔 +5 tick").right("间隔 -5 tick").shiftLeft("编辑本波").shiftRight("移除本波");
            choices.add(new LeaderChoices.Choice(wc.build(), () -> {}, (right, shift) -> {
                if (shift && !right) {
                    editWave(index);
                    return;
                }
                if (shift) d.extraWaves.remove(index);
                else d.extraWaves.set(index, delay(w, right ? -1 : 1));
                open();
            }, PanelClick.Kind.EDITABLE, null));
        }
        show(PanelTitle.CANNON_WAVES, choices, back);
    }

    private static Wave delay(Wave w, int step) {
        return new Wave(w.pattern(), w.count(), w.heightOffset(), w.diameter(),
                w.delayTicks() + step * WitherCannonPattern.DELAY_STEP);
    }

    private void editWave(int index) {
        Wave w = index < 0 ? d.primaryWave() : d.extraWaves.get(index);
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        for (Pattern p : Pattern.values()) {
            choices.add(tick(cell(cannonItem(p), p.label, ChatFormatting.AQUA), () -> w.pattern() == p, () -> {
                replace(index, new Wave(p, w.count(), w.heightOffset(), w.diameter(), w.delayTicks()));
                editWave(index);
            }));
        }
        choices.add(waveValue(index, Items.WITHER_SKELETON_SKULL, "弹头", w.count(), WitherCannonPattern.COUNT_STEP,
                n -> new Wave(w.pattern(), n, w.heightOffset(), w.diameter(), w.delayTicks())));
        choices.add(waveValue(index, Items.FEATHER, "抬升高度", w.heightOffset(), WitherCannonPattern.HEIGHT_STEP,
                n -> new Wave(w.pattern(), w.count(), n, w.diameter(), w.delayTicks())));
        if (w.pattern().hasDiameter())
            choices.add(waveValue(index, Items.COMPASS, "直径", w.diameter(), WitherCannonPattern.DIAMETER_STEP,
                    n -> new Wave(w.pattern(), w.count(), w.heightOffset(), Math.max(WitherCannonPattern.MIN_DIAMETER, n), w.delayTicks())));
        if (index >= 0) choices.add(waveValue(index, Items.CLOCK, "波次间隔", w.delayTicks(), WitherCannonPattern.DELAY_STEP,
                n -> new Wave(w.pattern(), w.count(), w.heightOffset(), w.diameter(), n)));
        show("编辑波次 " + (index + 2), choices, this::open);
    }

    private LeaderChoices.Choice waveValue(int index, Item icon, String label,
                                          int value, int step, java.util.function.IntFunction<Wave> update) {
        var item = cell(icon, label, ChatFormatting.YELLOW).kv("当前", Integer.toString(value), Tone.VALUE)
                .left("+" + step).right("-" + step).shift("步长 ×10").build();
        return new LeaderChoices.Choice(item, () -> {}, (right, shift) -> {
            replace(index, update.apply(value + step * new PanelClick.Click(right, shift, -1).step()));
            editWave(index);
        });
    }
}
