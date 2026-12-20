package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.weapons.WitherCannon;
import io.github.noncontextual.playerecho.weapons.WitherCannonPattern;
import io.github.noncontextual.playerecho.world.TargetKind;
import io.github.noncontextual.playerecho.input.Crosshair;
import io.github.noncontextual.playerecho.kits.KitIcons;
import io.github.noncontextual.playerecho.world.SettingKey;
import io.github.noncontextual.playerecho.ui.PanelCell.Tone;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class StrikeCannonPage extends StrikeOrdnancePage {
    StrikeCannonPage(int id, Inventory inv, ServerPlayer viewer, int page) {
        super(id, inv, viewer, View.CANNON, page);
    }

    @Override
    boolean clickPage(int slot, Control c, PanelClick.Click click) {
        switch (c) {
            case CANNON_PATTERN -> { openCannonPatterns(); return true; }
            case CANNON_CENTRE -> {
                WitherCannonPattern.Settings d = StrikeDrafts.draftSettings(viewer).cannon;
                openCannonCentre(new Centre(d.kind, d.targetPlayer, d.targetEntity, d.targetName));
                return true;
            }
            case CANNON_WAVES -> { openCannonWaves(); return true; }
            case CANNON_TEMPLATES -> { openCannonTemplates(); return true; }
            case ORDNANCE_PRESET -> { clickOrdnancePreset(groupIndex(c, slot) + 1, click.right()); return false; }
            case CANNON_FIRE -> { return fireDraft(); }
            case CANNON_STOP -> { return mainAction("cannon", "stop"); } // WCSTOP1213
            default -> { return false; }
        }
    }

    @Override
    boolean editDraft(Control c, PanelClick.Click click, int slot) {
        StrikeSettings d = StrikeDrafts.draftSettings(viewer);
        int step = click.step();
        switch (c) {
            case CANNON_COUNT -> d.cannon.counts.put(d.cannon.pattern,
                    (int) Math.clamp((long) d.cannon.count() + (long) step * WitherCannonPattern.COUNT_STEP, WitherCannonPattern.MIN_COUNT, WitherCannonPattern.MAX_COUNT));
            case CANNON_HEIGHT -> d.cannon.heightOffsets.put(d.cannon.pattern,
                    (int) Math.clamp((long) d.cannon.heightOffset() + (long) step * WitherCannonPattern.HEIGHT_STEP, WitherCannonPattern.MIN_HEIGHT_OFFSET, WitherCannonPattern.MAX_HEIGHT_OFFSET));
            case CANNON_DIAMETER -> {
                if (!d.cannon.pattern.hasDiameter()) return false;
                d.cannon.diameters.put(d.cannon.pattern,
                        (int) Math.clamp((long) d.cannon.diameter() + (long) step * WitherCannonPattern.DIAMETER_STEP, WitherCannonPattern.MIN_DIAMETER, WitherCannonPattern.MAX_DIAMETER));
            }
            default -> {
                return false;
            }
        }
        d.clamp();
        return true;
    }

    @Override
    boolean applyOrdnance(StrikeSettings d) {
        WitherCannonPattern.Settings s = NullStrike.settings(viewer, army).cannon, c = d.cannon;
        List<LeaderDispatcher.Action> acts = new ArrayList<>();
        for (WitherCannonPattern.Pattern p : WitherCannonPattern.Pattern.values()) {
            if (c.count(p) != s.count(p)) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.CANNON_COUNT, p.id, String.valueOf(c.count(p))));
            if (c.heightOffset(p) != s.heightOffset(p)) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.CANNON_HEIGHT, p.id, String.valueOf(c.heightOffset(p))));
            if (p.hasDiameter() && c.diameter(p) != s.diameter(p)) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.CANNON_DIAMETER, p.id, String.valueOf(c.diameter(p))));
        }
        if (c.pattern != s.pattern) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.CANNON_PATTERN, c.pattern.id));
        if (c.tracking != s.tracking) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.CANNON_TRACKING, c.tracking.id));
        if (c.kind != s.kind || !java.util.Objects.equals(c.targetPlayer, s.targetPlayer) || !java.util.Objects.equals(c.targetEntity, s.targetEntity))
            acts.add(switch (c.kind) {
                case PLAYER -> LeaderDispatcher.Action.of(army.faction, "faction", "cannon", "centre", "player", String.valueOf(c.targetPlayer));
                case ENTITY -> LeaderDispatcher.Action.of(army.faction, "faction", "cannon", "centre", "entity", String.valueOf(c.targetEntity));
                case SELF -> LeaderDispatcher.Action.of(army.faction, "faction", "cannon", "centre", "self");
                default -> LeaderDispatcher.Action.of(army.faction, "faction", "cannon", "centre", "crosshair");
            });
        // 同步追加波次（extraWaves）到玩家保存的凋零炮设置
        boolean ok = dispatchAll(acts) && fanSettings(acts, holders(armies, Control.CANNON), (o, a) -> true);
        if (!ok) return false;
        for (var a : holders(armies, Control.CANNON)) {
            var live = NullStrike.settings(viewer, a).cannon;
            if (!live.extraWaves.equals(c.extraWaves)) {
                var backup = new ArrayList<>(live.extraWaves);
                live.extraWaves.clear();
                live.extraWaves.addAll(c.extraWaves);
                live.clamp();
                if (!NullStrike.saveArmySettings(viewer, a)) {
                    live.extraWaves.clear();
                    live.extraWaves.addAll(backup);
                    LeaderNotify.actionBar(viewer, "凋零轨道炮波次保存失败，已取消开火");
                    return false;
                }
            }
        }
        return true;
    }

    @Override
    void renderPage() {
        renderOrdnancePresets();
        renderStop();
        WitherCannonPattern.Settings c = StrikeDrafts.draftSettings(viewer).cannon;
        put(slot(CANNON_L, Control.CANNON_PATTERN), cell(cannonItem(c.pattern), "图样", ChatFormatting.AQUA));
        put(slot(CANNON_L, Control.CANNON_COUNT), cell(Items.WITHER_SKELETON_SKULL, "弹头数", ChatFormatting.AQUA).intro("只改当前图样的数").intro("改直径或高度不改数量"));
        PanelCell heightCell = cell(Items.FEATHER, "高度抬升", ChatFormatting.AQUA).intro("相对基准高度向上抬升（不往下调）");
        if (c.pattern == WitherCannonPattern.Pattern.HEMISPHERE) {
            int cov = WitherCannonPattern.hemisphereCoverageDiameter(WitherCannon.DROP_HEIGHT, c.heightOffset());
            heightCell.kv("预计覆盖直径", "约 " + cov + " 格", Tone.VALUE);
        }
        put(slot(CANNON_L, Control.CANNON_HEIGHT), heightCell);
        // 半球散射由发射高度决定覆盖范围，不显示圆盘直径格
        if (c.pattern.hasDiameter()) {
            put(slot(CANNON_L, Control.CANNON_DIAMETER), cell(Items.ENDER_PEARL, "圆盘直径", ChatFormatting.AQUA).intro("改直径不改弹头数").intro("小直径可实现低卡顿高密度打击"));
        }
        put(slot(CANNON_L, Control.CANNON_CENTRE), cell(Items.COMPASS, "打击中心", ChatFormatting.AQUA));

        List<WitherCannonPattern.Wave> waves = c.waves();
        int total = waves.stream().mapToInt(WitherCannonPattern.Wave::count).sum();
        PanelCell waveCell = cell(Items.REPEATER, "波次序列", ChatFormatting.AQUA).count(waves.size())
                .kv("总波数", waves.size() + " / " + WitherCannonPattern.MAX_WAVES + " 波", Tone.count(waves.size()))
                .kv("总弹头", total + " 发", Tone.count(total))
                .kv("追踪模式", c.tracking.label, Tone.VALUE);
        put(slot(CANNON_L, Control.CANNON_WAVES), waveCell);
        put(slot(CANNON_L, Control.CANNON_TEMPLATES), cell(Items.BOOK, "内置模板", ChatFormatting.GOLD)
                .intro("一键载入单波或连续多波预设"));

        put(PanelClick.CONFIRM, cell(Items.NETHER_STAR, PanelFlow.FIRE, ChatFormatting.GREEN)
                .intro(waves.size() == 1 ? "按当前草稿发射" : "按当前 " + waves.size() + " 波序列连发"));
    }

    /** WCSTOP1213 */
    private void renderStop() {
        WitherCannon.Running run = WitherCannon.running(viewer.getUUID());
        int at = slot(CANNON_L, Control.CANNON_STOP);
        if (!run.any()) {
            block(at, "当前没有打击", "没有进行中的凋零轨道炮打击");
            return;
        }
        put(at, cell(Items.BARRIER, "停止打击", ChatFormatting.GOLD).intro("中止我剩余的连发波次，清除我在飞的弹头")
                .kv("剩余连发", run.salvos() + " 组", Tone.count(run.salvos())).kv("在飞弹头", run.skulls() + " 发", Tone.count(run.skulls())));
    }

    private static Item cannonItem(WitherCannonPattern.Pattern p) {
        return switch (p) {
            case DISC -> Items.HEAVY_WEIGHTED_PRESSURE_PLATE;
            case HEMISPHERE -> Items.BOWL;
            case MULTIROUND -> Items.IRON_BARS;
        };
    }

    private void openCannonPatterns() {
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        WitherCannonPattern.Settings d = StrikeDrafts.draftSettings(viewer).cannon;
        for (WitherCannonPattern.Pattern p : WitherCannonPattern.Pattern.values())
            choices.add(tick(cell(cannonItem(p), p.label, ChatFormatting.AQUA).kv("弹头", d.count(p) + " 发（默认 " + p.defaultCount + "）", Tone.count(d.count(p))),
                    () -> d.pattern == p, () -> {
                StrikeDrafts.draftSettings(viewer).cannon.pattern = p;
                draftChosen("图样：" + p.label, View.CANNON);
            }));

        LeaderChoices.single(viewer, PanelTitle.CANNON_PATTERN, choices, () -> openView(viewer, View.CANNON), false);
    }

    private void openCannonTemplates() {
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        for (WitherCannonPattern.Template t : WitherCannonPattern.BUILTIN_TEMPLATES) {
            PanelCell card = cell(t.waves().size() > 1 ? Items.REPEATER : cannonItem(t.waves().getFirst().pattern()), t.name(), ChatFormatting.GOLD)
                    .count(t.waves().size())
                    .kv("波数", t.waves().size() + " 波", Tone.count(t.waves().size()))
                    .kv("总弹头", t.totalShots() + " 发", Tone.count(t.totalShots()))
                    .kv("追踪", t.tracking().label, Tone.VALUE);
            for (int i = 0; i < t.waves().size(); i++) {
                WitherCannonPattern.Wave w = t.waves().get(i);
                String desc = w.pattern().label + " " + w.count() + " 发" + (w.heightOffset() > 0 ? " +" + w.heightOffset() + "高" : "")
                        + (w.pattern().hasDiameter() ? " 直径" + w.diameter() : "") + (i > 0 ? " 间隔" + w.delayTicks() + "t" : "");
                card.kv("第 " + (i + 1) + " 波", desc, Tone.VALUE);
            }
            choices.add(new LeaderChoices.Choice(card.left("载入模板").build(), () -> {
                StrikeDrafts.draftSettings(viewer).cannon.applyTemplate(t);
                draftChosen("已载入模板：" + t.name(), View.CANNON);
            }));
        }
        LeaderChoices.single(viewer, PanelTitle.CANNON_PRESETS, choices, () -> openView(viewer, View.CANNON), false);
    }

    private void openCannonWaves() {
        WitherCannonPattern.Settings d = StrikeDrafts.draftSettings(viewer).cannon;
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        // 1. 切换追踪模式
        choices.add(new LeaderChoices.Choice(cell(Items.COMPASS, "追踪模式", ChatFormatting.AQUA)
                .kv("当前模式", d.tracking.label, Tone.VALUE)
                .intro("锁定首发坐标 = 连炸同一片阵地；每波追踪 = 每波重采目标位置")
                .left("切换追踪模式").build(), () -> {
            d.tracking = d.tracking == WitherCannonPattern.Tracking.LOCK_FIRST ? WitherCannonPattern.Tracking.RETRACK : WitherCannonPattern.Tracking.LOCK_FIRST;
            openCannonWaves();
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
            openCannonWaves();
        }));
        // 3. 调整末波间隔 / 0-tick 叠加
        if (!d.extraWaves.isEmpty()) {
            WitherCannonPattern.Wave last = d.extraWaves.getLast();
            choices.add(new LeaderChoices.Choice(cell(Items.CLOCK, "末波延迟", ChatFormatting.YELLOW)
                    .kv("当前延迟", last.delayTicks() + " tick", Tone.VALUE)
                    .intro("左键 +5 tick（超过 200 回到 0 tick 同刻叠加）")
                    .left("调整末波延迟").build(), () -> {
                int next = last.delayTicks() + WitherCannonPattern.DELAY_STEP;
                if (next > WitherCannonPattern.MAX_DELAY) next = 0;
                d.extraWaves.set(d.extraWaves.size() - 1, new WitherCannonPattern.Wave(last.pattern(), last.count(), last.heightOffset(), last.diameter(), next));
                openCannonWaves();
            }));
            choices.add(new LeaderChoices.Choice(cell(Items.BARRIER, "移除最后一波", ChatFormatting.YELLOW)
                    .left("删除末波").build(), () -> {
                d.extraWaves.removeLast();
                openCannonWaves();
            }));
            choices.add(new LeaderChoices.Choice(cell(Items.BUCKET, "清空追加波（恢复单发）", ChatFormatting.YELLOW)
                    .left("清空追加波").build(), () -> {
                d.extraWaves.clear();
                openCannonWaves();
            }));
        }
        // 4. 展示当前全部波次
        List<WitherCannonPattern.Wave> all = d.waves();
        for (int i = 0; i < all.size(); i++) {
            WitherCannonPattern.Wave w = all.get(i);
            PanelCell wc = cell(cannonItem(w.pattern()), w.pattern().label, ChatFormatting.GRAY).count(i + 1)
                    .kv("波次", (i + 1) + " / " + all.size(), Tone.VALUE)
                    .kv("弹头", w.count() + " 发", Tone.count(w.count()))
                    .kv("高度抬升", "+" + w.heightOffset() + " 格", Tone.VALUE);
            if (w.pattern().hasDiameter()) wc.kv("圆盘直径", w.diameter() + " 格", Tone.VALUE);
            if (i > 0) wc.kv("相对上波延迟", w.delayTicks() + " tick", Tone.VALUE);
            choices.add(new LeaderChoices.Choice(wc.build(), () -> {}));
        }
        LeaderChoices.single(viewer, PanelTitle.CANNON_WAVES, choices, () -> openView(viewer, View.CANNON), false);
    }

    private void openCannonCentre(Centre now) {
        java.util.function.Consumer<Centre> store = c -> {
            WitherCannonPattern.Settings d = StrikeDrafts.draftSettings(viewer).cannon;
            d.kind = c.kind;
            d.targetPlayer = c.player;
            d.targetEntity = c.entity;
            d.targetName = c.name;
            draftChosen("打击中心：" + WitherCannon.targetLabel(viewer.level().getServer(), d), View.CANNON);
        };
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        choices.add(tick(Items.COMPASS, "我的位置", () -> now.kind == TargetKind.SELF, () -> store.accept(new Centre(TargetKind.SELF, null, null, null))));
        choices.add(tick(Items.SPYGLASS, "准星方块", () -> now.kind == TargetKind.CROSSHAIR,
                () -> store.accept(new Centre(TargetKind.CROSSHAIR, null, null, null)), "开火时的准星，256 格内"));
        List<CannonTargets.Target> units = CannonTargets.live(viewer.level().getServer());
        boolean onUnit = now.kind == TargetKind.ENTITY && units.stream().anyMatch(t -> t.body().getUUID().equals(now.entity));
        choices.add(tick(Items.LEAD, "准星实体" + (now.kind == TargetKind.ENTITY && !onUnit && now.name != null ? "：" + now.name : ""),
                () -> now.kind == TargetKind.ENTITY && !onUnit, () -> {
                    var e = Crosshair.sightTarget(viewer, NullStrike.LOCK_RANGE);
                    if (!(e instanceof net.minecraft.world.entity.LivingEntity)) { LeaderNotify.actionBar(viewer, "准星 256 格内没有活体"); return; }
                    store.accept(new Centre(TargetKind.ENTITY, null, e.getUUID(), e.getName().getString()));
                }, "现在准星 256 格内第一个活体"));
        choices.add(LeaderChoices.Choice.tick(namedPlayer(now), () -> now.kind == TargetKind.PLAYER,
                () -> openPlayers(PanelTitle.CANNON_PLAYER, now, () -> openCannonCentre(now), store)));
        // WCTARGET1213
        PanelCell unitCell = cell(Items.WITHER_SKELETON_SKULL, "指定 Boss / Bot", ChatFormatting.AQUA).left("选单位").intro("Boss、具名 Bot、独立 Bot");
        if (onUnit && now.name != null) unitCell.kv("当前", now.name, Tone.VALUE);
        choices.add(LeaderChoices.Choice.tick(unitCell.build(), () -> onUnit, () -> {
            if (units.isEmpty()) { LeaderNotify.actionBar(viewer, unavailable("场上没有 Boss、具名 Bot 或独立 Bot")); return; }
            openCannonUnits(units, now, store);
        }));
        LeaderChoices.single(viewer, PanelTitle.CANNON_CENTRE, choices, () -> openView(viewer, View.CANNON), false);
    }

    /** WCTARGET1213 */
    private void openCannonUnits(List<CannonTargets.Target> units, Centre now, java.util.function.Consumer<Centre> store) {
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        for (CannonTargets.Target t : units) {
            var body = t.body();
            UUID id = body.getUUID();
            String name = PanelHeads.name(body);
            choices.add(LeaderChoices.Choice.tick(PanelHeads.cell(KitIcons.playerHead(body), name, false, ChatFormatting.AQUA).left("选为目标")
                    .kv("类别", t.group().label, Tone.VALUE).kv("维度", SquadPanel.worldLabel(WorldScope.id(body)), Tone.VALUE).build(),
                    () -> now.kind == TargetKind.ENTITY && id.equals(now.entity),
                    () -> store.accept(new Centre(TargetKind.ENTITY, null, id, name))));
        }
        LeaderChoices.single(viewer, PanelTitle.CANNON_UNIT, choices, () -> openCannonCentre(now), false);
    }
}
