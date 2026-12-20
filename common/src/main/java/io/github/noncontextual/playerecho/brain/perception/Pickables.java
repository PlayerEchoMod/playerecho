package io.github.noncontextual.playerecho.brain.perception;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;

/**
 * 准星可能选中的实体：每个世界一份，随实体载入 / 卸载事件增删，不含掉落物和经验球（永远选不中，数量却最多）。
 * 碰撞箱与能否选中都读调用当时的值，结果与 {@code getEntities(self, box, CAN_BE_PICKED)} 是同一批实体，只有次序不同。只在服务端线程读写。
 */
public final class Pickables {
    private static final class World {
        final Reference2IntOpenHashMap<Entity> at = new Reference2IntOpenHashMap<>();
        Entity[] all = new Entity[64];
        int n, dragons;
    }

    private static final Map<ServerLevel, World> WORLDS = new IdentityHashMap<>();

    private Pickables() {}

    public static void loaded(Entity e, ServerLevel level) {
        if (e instanceof ItemEntity || e instanceof ExperienceOrb) return;
        World w = WORLDS.computeIfAbsent(level, k -> new World());
        if (w.at.containsKey(e)) return;
        if (w.n == w.all.length) w.all = java.util.Arrays.copyOf(w.all, w.n * 2);
        w.at.put(e, w.n);
        w.all[w.n++] = e;
        if (e instanceof EnderDragon) w.dragons++;
    }

    public static void unloaded(Entity e, ServerLevel level) {
        World w = WORLDS.get(level);
        if (w == null || !w.at.containsKey(e)) return;
        int i = w.at.removeInt(e);
        Entity last = w.all[--w.n];
        w.all[w.n] = null;
        if (last != e) {
            w.all[i] = last;
            w.at.put(last, i);
        }
        if (e instanceof EnderDragon) w.dragons--;
    }

    public static void clear() {
        WORLDS.clear();
    }

    public static List<Entity> in(ServerLevel level, Entity self, AABB box) {
        World w = WORLDS.get(level);
        // 末影龙按部件选中，部件不走载入事件：有龙的世界照原版查
        if (w == null || w.dragons > 0) return level.getEntities(self, box, EntitySelector.CAN_BE_PICKED);
        List<Entity> out = new ArrayList<>(4);
        for (int i = 0; i < w.n; i++) {
            Entity e = w.all[i];
            if (e != self && e.getBoundingBox().intersects(box) && !e.isRemoved() && EntitySelector.CAN_BE_PICKED.test(e)) out.add(e);
        }
        return out;
    }
}
