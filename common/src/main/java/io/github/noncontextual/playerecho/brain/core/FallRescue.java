package io.github.noncontextual.playerecho.brain.core;

/**
 * 失足自救各做法的物理 / 物品窗口（R1126 A3）：情境层（Situations.carrierSolvable）与执行方（Descend.rescueUsable）共用这一份；
 * 每兵参数、让给别的技能的条件由 Descend 在外面叠
 */
public final class FallRescue {
    public enum Way { STEER, WATER, BLOCK, WIND, ELYTRA, PEARL }

    public static final String[] CLUTCH_BLOCKS = {"minecraft:slime_block", "minecraft:hay_block", ItemIds.COBWEB};

    private FallRescue() {}

    /** 脚下离落点多高；没探到落点为 NaN */
    public static double height(Snapshot s) {
        DescendView d = s.descend;
        return Double.isNaN(d.groundY) ? Double.NaN : s.self.pos.y() - d.groundY;
    }

    public static boolean usable(Way w, Snapshot s) {
        DescendView d = s.descend;
        double h = height(s), vy = s.self.vel.y();
        if (Double.isNaN(h)) return false;
        return switch (w) {
            case STEER -> d.waterNear != null;
            case WATER -> s.inv.slotOf(ItemIds.WATER_BUCKET) >= 0 && d.waterAllowed && !d.groundWater && Ballistics.waterWindow(h, vy) != null;
            case BLOCK -> clutch(s) != null && !d.groundWater && Ballistics.waterWindow(h, vy) != null;
            case WIND -> ready(s, ItemIds.WIND) && Ballistics.windWindow(h, vy) != null;
            case ELYTRA -> (s.inv.slotOf(ItemIds.ELYTRA) >= 0 || d.elytraSlot >= 0 || d.wearingElytra) && d.elytraUsable && h >= 8
                    && Ballistics.glideLevelsOff(h, vy, elytraFastestTicks(s));
            case PEARL -> ready(s, ItemIds.PEARL) && pearlHp(s) && h >= 4 && d.voidPearl;
        };
    }

    /**
     * 穿上鞘翅最少要几 tick（不看档）：已穿 0；快捷栏右键 / 背包取物事务各至少 1 tick，下一 tick 才看得到穿上。
     * 执行方实际要的按档（Descend：armorSwap 节奏、inv.fetchTicks）
     */
    public static final int EQUIP_MIN = 2;
    /** 穿着鞘翅离地后最少要几 tick 才在滑翔：按空格至少等 1 tick（glide.openDelay 档 3），下一 tick 进入滑翔 */
    public static final int OPEN_MIN = 2;

    /** 穿上 + 展开最快要几 tick：失足时最快的兵在这之后滑翔都拉不平 / 虚空里掉到底部之前做不完 = 一定来不及，不算能用（design/fall_rescue.md §5）；做不做得完的概率归执行方按档算 */
    public static int elytraFastestTicks(Snapshot s) {
        return (s.descend.wearingElytra ? 0 : EQUIP_MIN) + OPEN_MIN;
    }

    /** 有一种做法用得上 */
    public static boolean any(Snapshot s) {
        for (Way w : Way.values()) if (usable(w, s)) return true;
        return false;
    }

    /** 快捷栏里第一种减伤方块（只作"有没有"的判据；选哪一种按效用，Descend.rescueChoice） */
    public static String clutch(Snapshot s) {
        for (String b : CLUTCH_BLOCKS) if (s.inv.slotOf(b) >= 0) return b;
        return null;
    }

    /** 落在放下的减伤方块上的落点修正（FallModel.Landing，与寻路器 McBlockGrid.landing 同一组常量） */
    public static FallModel.Landing clutchLanding(String block) {
        return "minecraft:hay_block".equals(block) ? FallModel.Landing.HAY : FallModel.Landing.NONE;
    }

    /** 放 block 接住时还剩的摔伤（FallModel.damage，同预测摔伤 fallDamage 的口径） */
    public static double clutchDamage(DescendView d, String block) {
        return d.groundWater ? 0 : d.fallModel.damage(d.fallDistance, clutchLanding(block));
    }

    public static double pearlDamage(DescendView d) {
        return Ballistics.protect(Ballistics.PEARL_DAMAGE, d.protection);
    }

    /** 掉进虚空的救命珍珠不看 pearl.minHpAfter：扔完还活着（剩血 > 0）就扔，不扔必死（作者 11-20） */
    public static boolean pearlHp(Snapshot s) {
        return s.self.hp + s.self.absorption - pearlDamage(s.descend) > 0;
    }

    private static boolean ready(Snapshot s, String id) {
        return s.inv.slotOf(id) >= 0 && !s.self.itemCooldowns.containsKey(id);
    }
}
