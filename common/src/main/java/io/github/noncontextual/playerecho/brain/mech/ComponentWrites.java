package io.github.noncontextual.playerecho.brain.mech;

/**
 * 物品组件表的写次数（mixin/ComponentWritesMixin 加在 MergedComponentMap 上）：1.21.11 里改组件表的 set / remove / applyChanges / setChanges /
 * clearChanges 都先调 onWrite（javap 核过；setAll 逐个走 set），所以每次原地改耐久、附魔、烟花等组件都 +1。InvPrint 拿它当原地变化的版本号（L-099）
 */
public interface ComponentWrites {
    int playerecho$writes();
}
