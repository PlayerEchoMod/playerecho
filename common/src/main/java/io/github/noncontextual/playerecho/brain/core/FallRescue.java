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
            case ELYTRA -> (s.inv.slotOf(ItemIds.ELYTRA) >= 0 || d.elytraSlot >= 0 || d.wearingElytra) && d.elytraUsable && h >= 8;
            case PEARL -> ready(s, ItemIds.PEARL) && pearlHp(s) && h >= 4 && d.voidPearl;
        };
    }

    /** 有一种做法用得上 */
    public static boolean any(Snapshot s) {
        for (Way w : Way.values()) if (usable(w, s)) return true;
        return false;
    }

    /** 快捷栏里第一种减伤方块 */
    public static String clutch(Snapshot s) {
        for (String b : CLUTCH_BLOCKS) if (s.inv.slotOf(b) >= 0) return b;
        return null;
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
