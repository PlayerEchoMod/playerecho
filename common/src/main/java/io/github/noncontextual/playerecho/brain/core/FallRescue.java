package io.github.noncontextual.playerecho.brain.core;

/**
 * 失足自救各做法的物理 / 物品窗口（R1126 A3）：情境层（Situations.carrierSolvable）与执行方（Descend.rescueUsable）共用这一份；
 * 每兵参数、让给别的技能的条件由 Descend 在外面叠
 */
public final class FallRescue {
    public enum Way { STEER, WATER, BLOCK, WIND, ELYTRA, PEARL }

    private FallRescue() {}

    /** 脚下离落点多高；没探到落点为 NaN */
    public static double height(Snapshot s) {
        DescendView d = s.descend;
        return Double.isNaN(d.groundY) ? Double.NaN : s.self.pos.y() - d.groundY;
    }

    /** 落地时原版算的摔落距离：已摔 + 离地高度；被炸起来的只从爆点往下算 */
    public static double distance(DescendView d, double fallen, double h) {
        double all = Math.max(0, fallen) + Math.max(0, h);
        return Double.isNaN(d.blastY) || Double.isNaN(d.groundY) ? all : Math.clamp(d.blastY - d.groundY, 0, all);
    }

    public static boolean usable(Way w, Snapshot s) {
        DescendView d = s.descend;
        double h = height(s), vy = s.self.vel.y();
        if (Double.isNaN(h)) return false;
        return switch (w) {
            case STEER -> d.softNear != null;
            case WATER, BLOCK, WIND -> held(s, w) != null;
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

    /** 手上这件东西落地时怎么用：扔出去的、收得回来的、放下就留在那的 */
    public static Way way(FallModel.Cushion c) {
        return c.thrown() ? Way.WIND : c.back() ? Way.WATER : Way.BLOCK;
    }

    /** 从现在起第几到第几 tick 出手来得及；来不及为 null */
    public static int[] window(FallModel.Cushion c, double h, double vy) {
        return c.thrown() ? Ballistics.windWindow(h, vy) : Ballistics.waterWindow(h, vy);
    }

    /** 这件东西现在拿得出手、来得及 */
    public static boolean ready(Snapshot s, String item, FallModel.Cushion c) {
        return ready(s, item) && !s.descend.groundWater && window(c, height(s), s.self.vel.y()) != null;
    }

    /** 按 way 用得上的第一件（只作"有没有"的判据；用哪一件按效用，RescueMove.rescueChoice） */
    public static String held(Snapshot s, Way way) {
        for (var e : s.descend.cushions.entrySet()) if (way(e.getValue()) == way && ready(s, e.getKey(), e.getValue())) return e.getKey();
        return null;
    }

    /** 垫上 cushion 还剩的摔伤（同预测摔伤 fallDamage 的口径） */
    public static double damage(DescendView d, FallModel.Cushion cushion) {
        return d.groundWater ? 0 : d.fallModel.damage(d.fallDistance, cushion.landing());
    }

    public static double pearlDamage(DescendView d) {
        return Ballistics.protect(Ballistics.PEARL_DAMAGE, d.protection);
    }

    /** 掉进虚空的救命珍珠不看 pearl.minHpAfter：扔完还活着（剩血 > 0）就扔，不扔必死（作者 11-20） */
    public static boolean pearlHp(Snapshot s) {
        return s.self.hp + s.self.absorption - pearlDamage(s.descend) > 0;
    }

    public static boolean ready(Snapshot s, String id) {
        return s.inv.slotOf(id) >= 0 && !s.self.itemCooldowns.containsKey(id);
    }
}
