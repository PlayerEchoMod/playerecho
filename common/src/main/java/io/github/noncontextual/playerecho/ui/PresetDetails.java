package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.weapons.TntPlan;
import io.github.noncontextual.playerecho.weapons.WitherCannonPattern;

import io.github.noncontextual.playerecho.world.TargetKind;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import io.github.noncontextual.playerecho.ui.PanelCell.Line;

public final class PresetDetails {
    private PresetDetails() {}

    private static String centre(TargetKind kind, UUID player, UUID entity, String name) {
        return switch (kind) {
            case SELF -> "我的位置";
            case CROSSHAIR -> "准星方块";
            case PLAYER, ENTITY -> {
                UUID id = kind == TargetKind.PLAYER ? player : entity;
                String who = name == null || name.isBlank() ? (id == null ? "未指定" : id.toString()) : name;
                yield (kind == TargetKind.PLAYER ? "玩家 " : "实体 ") + who;
            }
        };
    }

    public static List<Line> gate(JsonObject saved) {
        var s = StrikeStore.fromJson(saved);
        return List.of(Line.intro("已保存参数"), Line.kv("门形", NullStrike.shapeLabel(s.shape)), Line.kv("门数", String.valueOf(s.gates)),
                Line.kv("层数", String.valueOf(s.layers)), Line.kv("密度", s.density.label), Line.kv("放置", s.placement.label),
                Line.kv("浮空高度", s.hoverHeight.label+"（"+s.hoverHeight.drop+" 格）"),
                Line.kv("开门中心", centre(s.kind,s.targetPlayer,s.targetEntity,s.targetName)),
                Line.kv("开门间隔", s.interval+" tick"), Line.kv("关门顺序", s.closeOrder.label), Line.kv("关门间隔", s.closeInterval+" tick"));
    }

    public static List<Line> cannon(JsonObject saved) {
        var s = new WitherCannonPattern.Settings();
        StrikeStore.readCannon(saved,s);
        List<Line> lines = new ArrayList<>();
        lines.add(Line.intro("已保存参数"));
        var waves = s.waves();
        var first = waves.getFirst();
        lines.add(Line.kv("图样", first.pattern().label));
        lines.add(Line.kv("打击中心", centre(s.kind,s.targetPlayer,s.targetEntity,s.targetName)));
        for (var pattern : WitherCannonPattern.Pattern.values())
            lines.add(Line.kv(pattern.label+"弹头数", s.count(pattern)+" 发"));
        lines.add(Line.kv("抬升高度", first.heightOffset() > 0 ? "+"+first.heightOffset()+" 格" : "基准面（+0 格）"));
        if (first.pattern().hasDiameter()) lines.add(Line.kv("圆盘直径", first.diameter()+" 格"));
        if (waves.size() > 1) {
            int total = 0;
            for (var w : waves) total += w.count();
            lines.add(Line.kv("连续波次", waves.size()+" 波（共 "+total+" 发）"));
            lines.add(Line.kv("波次间隔", waves.get(1).delayTicks()+" tick"));
            lines.add(Line.kv("追踪模式", s.tracking.label));
        }
        return lines;
    }

    public static List<Line> tnt(JsonObject saved) {
        var s = new TntPlan.Settings();
        StrikeStore.readTnt(saved,s);
        return List.of(Line.intro("已保存参数"), Line.kv("波数", String.valueOf(s.waves)), Line.kv("波间隔", s.gap+" tick"),
                Line.kv("每波门数", TntPlan.gatesLabel(s.gates)), Line.kv("每门辆数", String.valueOf(s.carts)),
                Line.kv("水平初速度", TntPlan.speedLabel(s.speed)), Line.kv("散布", s.spread+"°"), Line.kv("使用门批次", TntPlan.batchLabel(s.batch)));
    }

    public static List<Line> posture(JsonObject saved, StanceFlow.Draft base) {
        var d = StanceFlow.readPosturePreset(saved,base);
        if (d == null) return List.of(Line.intro("已保存内容无法读取"));
        List<Line> lines = new ArrayList<>();
        lines.add(Line.intro("已保存操作"));
        for (var field : StanceFlow.POSTURE_FIELDS) if (d.touched.contains(field)) {
            String value = field == StanceFlow.Field.FACING ? d.keys.facing().label() : d.value(field);
            lines.add(Line.kv(field.label, value));
        }
        if (d.touched.size()<StanceFlow.POSTURE_FIELDS.size()) lines.add(Line.intro("其余项保持编队原值"));
        return lines;
    }
}
