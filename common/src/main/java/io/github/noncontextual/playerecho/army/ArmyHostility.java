package io.github.noncontextual.playerecho.army;



/** 军队之间的敌对声明 */
public final class ArmyHostility {
    private final LeaderArmy army;

    ArmyHostility(LeaderArmy army) {
        this.army = army;
    }

    /** 有没有任何一支军队声明过敌对：每兵每次敌我判断先看它（design/army_model.md §5.3），没有声明时 hostileTo 一步返回 */
    static boolean anyHostile;
    public static boolean anyHostile() {
        return anyHostile || ArmyBossFacts.current().anyHostileArmies().getAsBoolean();
    }

    static void hostileChanged() {
        boolean any = false;
        for (LeaderArmy a : LeaderArmy.ARMIES.values()) any |= !a.hostile.isEmpty();
        anyHostile = any;
    }

    public void declareHostile(String other) {
        army.hostile.add(other);
        hostileChanged();
    }

    /** 不再与 other 敌对（只撤本军这一侧的声明；对方自己声明的照旧算，敌对是相互的） */
    public void clearHostile(String other) {
        army.hostile.remove(other);
        hostileChanged();
    }

    boolean declared(LeaderArmy other) {
        if (other == army || army.sameHolder(other)) return false;
        if (declaredPair(army, other)) return true;
        LeaderArmy mine = army.root(), theirs = other.root();
        return (mine != army || theirs != other) && declaredPair(mine, theirs);
    }

    static boolean declaredPair(LeaderArmy a, LeaderArmy b) {
        return a.hostile.contains(b.faction) || b.hostile.contains(a.faction)
                || ArmyBossFacts.current().hostileArmy().test(a, b.faction) || ArmyBossFacts.current().hostileArmy().test(b, a.faction);
    }
}
