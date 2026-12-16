package io.github.noncontextual.playerecho.brain.mt;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

/**
 * 世界 / 维度比较的唯一入口（docs/research/arch_audit_1120.md §9.3）：跨维度的判断只经这里，执行与寻路代码不各自拼 key、不各自比世界对象。
 * <ul>
 * <li>{@link #id}：维度名（registry key 的 id 字符串，如 minecraft:overworld），共享表 / 缓存按世界分区用；取代原先三份 helper
 * （LeaderArmy.worldOf、BotUnit.worldKey、Navigator.worldKey，现在都转发到这里）</li>
 * <li>{@link #same}：两个实体（或实体与世界）在同一个世界对象里（对象同一性，与改前的 {@code getEntityWorld() ==} 一致）</li>
 * <li>{@link #is}：世界是不是某个维度（registry key 同一性，与改前的 {@code getRegistryKey() ==} 一致）</li>
 * </ul>
 */
public final class WorldScope {
    private WorldScope() {}

    public static String id(Level w) {
        return w.dimension().identifier().toString();
    }

    public static String id(Entity e) {
        return id(e.level());
    }

    public static boolean same(Entity a, Entity b) {
        return a.level() == b.level();
    }

    public static boolean same(Entity a, Level w) {
        return a.level() == w;
    }

    /** 世界对象当 key 存在不带类型的槽里（Snapshot.lift.contextKey 这类）：同一性比较 */
    public static boolean same(Entity a, Object worldKey) {
        return a.level() == worldKey;
    }

    public static boolean is(Level w, ResourceKey<Level> k) {
        return w.dimension() == k;
    }

    public static boolean is(Entity e, ResourceKey<Level> k) {
        return is(e.level(), k);
    }
}
