package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.world.TargetKind;

import java.util.List;
import java.util.Locale;

/**
 * 有传送门能力的 Boss（JamatoP、SpokeIsHere、ClownPierce）共用 9 种预设传送门，按战局情境自动选用。
 * 形状编号对齐 StrikeLayouts.SHAPES：0=square, 1=circle, 2=square2, 3=circle2, 4=spiral, 5=random。
 */
public final class BossGatePresets {
    private BossGatePresets() {}

    static final int COUNT = GatePresets.SLOTS; // 9

    public enum Kind {
        BOSS_ENTRANCE(1, "首领单门"),
        SURROUND_RING(2, "包围环阵"),
        DOUBLE_SIEGE(3, "双层合围"),
        SPIRAL_AMBUSH(4, "螺旋突袭"),
        REAR_REINFORCE(5, "背后密援"),
        TIGHT_BURST(6, "贴脸紧门"),
        SKY_INTERCEPT(7, "浮空反锤"),
        AERIAL_PURSUIT(8, "高空追击"),
        BOMBARD_RING(9, "悬空轰炸");

        public final int slot;
        public final String label;

        Kind(int slot, String label) {
            this.slot = slot;
            this.label = label;
        }
    }

    public record Preset(Kind kind, int shape, int gates, int layers, StrikeSettings.Placement placement,
                  StrikeSettings.Density density, StrikeSettings.HoverHeight hoverHeight,
                  StrikeSettings.Deploy deploy, int interval, StrikeSettings.CloseOrder closeOrder,
                  int closeInterval) {
        public StrikeSettings toSettings(int gateOverride, StrikeSettings.Placement placementOverride) {
            StrikeSettings s = new StrikeSettings();
            s.kind = TargetKind.SELF;
            s.shape = shape;
            s.gates = gateOverride > 0 ? gateOverride : gates;
            s.layers = layers;
            s.placement = placementOverride != null ? placementOverride : placement;
            s.density = density;
            s.hoverHeight = hoverHeight;
            s.deploy = deploy;
            s.interval = interval;
            s.closeOrder = closeOrder;
            s.closeInterval = closeInterval;
            return s;
        }

        public StrikeSettings toSettings() {
            return toSettings(-1, null);
        }
    }

    /** 返回指定 Boss 的全部 9 套传送门预设（按阵营风格区分：下界王国偏成对/方形双层，NULL 偏单波/环阵与螺旋） */
    public static List<Preset> all(String bossId) {
        String id = bossId == null ? "" : bossId.toLowerCase(Locale.ROOT);
        boolean nether = id.contains("clown") || "nether".equals(id);
        boolean spoke = id.contains("spoke");
        StrikeSettings.Deploy defDeploy = nether ? StrikeSettings.Deploy.PAIRS : StrikeSettings.Deploy.SURGE;

        return List.of(
                // 1. 首领单门：正面单门压场出场
                new Preset(Kind.BOSS_ENTRANCE, 0, 1, 1, StrikeSettings.Placement.SURFACE,
                        StrikeSettings.Density.NORMAL, StrikeSettings.HoverHeight.LOW, defDeploy, 1,
                        StrikeSettings.CloseOrder.RANDOM, 6),
                // 2. 包围环阵：标准圆环多门出兵
                new Preset(Kind.SURROUND_RING, nether ? 0 : 1, nether ? 10 : 12, 1, StrikeSettings.Placement.SURFACE,
                        StrikeSettings.Density.NORMAL, StrikeSettings.HoverHeight.STANDARD, defDeploy, 3,
                        StrikeSettings.CloseOrder.RANDOM, 6),
                // 3. 双层合围：多敌混战 / 图腾弹出波双层混合压制（8×2=16 / 10×2=20）
                new Preset(Kind.DOUBLE_SIEGE, nether ? 2 : 3, nether ? 8 : 10, 2, StrikeSettings.Placement.MIXED,
                        StrikeSettings.Density.DENSE, StrikeSettings.HoverHeight.STANDARD, defDeploy, 2,
                        StrikeSettings.CloseOrder.REVERSE, 4),
                // 4. 螺旋突袭：中远距追击移动目标
                new Preset(Kind.SPIRAL_AMBUSH, 4, 8, 1, StrikeSettings.Placement.SURFACE,
                        StrikeSettings.Density.DENSE, StrikeSettings.HoverHeight.STANDARD, defDeploy, 2,
                        StrikeSettings.CloseOrder.OPENED, 4),
                // 5. 背后密援：首领身边兵少时在身后快速补阵
                new Preset(Kind.REAR_REINFORCE, spoke ? 1 : 0, 6, 1, StrikeSettings.Placement.SURFACE,
                        StrikeSettings.Density.DENSE, StrikeSettings.HoverHeight.LOW, defDeploy, 2,
                        StrikeSettings.CloseOrder.NEAREST, 4),
                // 6. 贴脸紧门：近身缠斗或狭窄地形贴紧爆兵
                new Preset(Kind.TIGHT_BURST, 5, 5, 1, StrikeSettings.Placement.SURFACE,
                        StrikeSettings.Density.PACKED, StrikeSettings.HoverHeight.LOW, defDeploy, 1,
                        StrikeSettings.CloseOrder.ALL, 3),
                // 7. 浮空反锤：敌方空中下砸时在脚下瞬开单座低悬空门
                new Preset(Kind.SKY_INTERCEPT, 0, 1, 1, StrikeSettings.Placement.AIR,
                        StrikeSettings.Density.NORMAL, StrikeSettings.HoverHeight.LOW, StrikeSettings.Deploy.PAIRS, 1,
                        StrikeSettings.CloseOrder.RANDOM, 6),
                // 8. 高空追击：目标滑翔或占据高台时高悬空门合围
                new Preset(Kind.AERIAL_PURSUIT, spoke ? 5 : 1, 8, 1, StrikeSettings.Placement.AIR,
                        StrikeSettings.Density.NORMAL, StrikeSettings.HoverHeight.HIGH, defDeploy, 2,
                        StrikeSettings.CloseOrder.REVERSE, 5),
                // 9. 悬空轰炸：TNT 矿车浮空地狱门轰炸环
                new Preset(Kind.BOMBARD_RING, nether ? 2 : 1, spoke ? 8 : 6, 1, StrikeSettings.Placement.AIR,
                        StrikeSettings.Density.DENSE, spoke ? StrikeSettings.HoverHeight.HIGH : StrikeSettings.HoverHeight.STANDARD,
                        StrikeSettings.Deploy.SURGE, 2, StrikeSettings.CloseOrder.RANDOM, 6)
        );
    }

    public static Preset of(String bossId, Kind kind) {
        List<Preset> list = all(bossId);
        return list.get(kind.slot - 1);
    }

    /** 按情境挑选增援预设：近身贴脸用 TIGHT_BURST，多敌混战用 DOUBLE_SIEGE，常规用 REAR_REINFORCE */
    public static Preset pickReinforce(String bossId, double dist, int enemies) {
        if (dist < 14) return of(bossId, Kind.TIGHT_BURST);
        if (enemies >= 2) return of(bossId, Kind.DOUBLE_SIEGE);
        return of(bossId, Kind.REAR_REINFORCE);
    }

    /** 按情境挑选突袭预设：目标浮空/高台用 AERIAL_PURSUIT，多敌混战用 DOUBLE_SIEGE，常规用 SPIRAL_AMBUSH */
    public static Preset pickRaid(String bossId, boolean enemyElevatedOrGliding, int enemies) {
        if (enemyElevatedOrGliding) return of(bossId, Kind.AERIAL_PURSUIT);
        if (enemies >= 2) return of(bossId, Kind.DOUBLE_SIEGE);
        return of(bossId, Kind.SPIRAL_AMBUSH);
    }

    /** 按情境挑选出场出兵批预设：浮空收尾批用 AERIAL_PURSUIT，多敌用 DOUBLE_SIEGE，常规用 SURROUND_RING */
    public static Preset pickEntranceBatch(String bossId, boolean airBatch, int enemies) {
        if (airBatch) return of(bossId, Kind.AERIAL_PURSUIT);
        if (enemies >= 2) return of(bossId, Kind.DOUBLE_SIEGE);
        return of(bossId, Kind.SURROUND_RING);
    }
}
