package io.github.noncontextual.playerecho.unit;

/** 「它是我的什么人」（design/relations_1207.md §2）；出手与否另由 Stance 判 */
public enum Rel {
    SELF, MY_LEADER, SAME_ARMY, ALLY, NEUTRAL, ENEMY, PRIORITY;

    public boolean friendly() {
        return ordinal() <= ALLY.ordinal();
    }

    public boolean hostile() {
        return this == ENEMY || this == PRIORITY;
    }
}
