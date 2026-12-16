package io.github.noncontextual.playerecho.input;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * perf_1106 P3d：BotInput 的 UUID 表，外加每个玩家对象上的一份缓存引用（ServerPlayerEntityMixin 实现 Slot）。
 * 条目只经 remove / clear 移出，移出时置 detached；所以「缓存非空且未 detached」⇔「缓存就是 get(id)」，
 * active 与「get(id) + 2 tick 内 stamp」逐次相同，受控兵每次只读一个字段，不再算 UUID 哈希查表。
 * 不依赖 Minecraft 类，单元测试直接用（构造 BotInput 要 MC 引导）
 */
public final class InputTable<T extends InputTable.Entry> {
    /** 接管戳与移出标记 */
    public abstract static class Entry {
        /** 最近一次被 AI 接管的服务端 tick；断开超过 2 tick 不再接管（防止 UUID 复用到真人身上） */
        int stamp = Integer.MIN_VALUE;
        /** 已移出表：玩家对象上的缓存作废；只由 InputTable 写 */
        boolean detached;

        public int stamp() {
            return stamp;
        }
    }

    /** 玩家对象上的缓存字段；只由一张表写入 */
    public interface Slot {
        Entry fakesoldiers$input();

        void fakesoldiers$input(Entry in);
    }

    private final Map<UUID, T> map = new HashMap<>();

    public T get(UUID id) {
        return map.get(id);
    }

    public boolean containsKey(UUID id) {
        return map.containsKey(id);
    }

    public T of(UUID id, Supplier<T> create) {
        return map.computeIfAbsent(id, k -> create.get());
    }

    public void remove(UUID id) {
        T in = map.remove(id);
        if (in != null) in.detached = true;
    }

    public void clear() {
        map.values().forEach(in -> in.detached = true);
        map.clear();
    }

    /** 2 tick 内接管过的那份；同 UUID 的新玩家对象（重生、重进）缓存为空，第一次查表 */
    public @SuppressWarnings("unchecked")
    T active(Slot slot, UUID id, int now) {
        T in = (T) slot.fakesoldiers$input();
        if (in == null || in.detached) {
            in = map.get(id);
            slot.fakesoldiers$input(in);
        }
        return in == null || now - in.stamp > 2 ? null : in;
    }
}
