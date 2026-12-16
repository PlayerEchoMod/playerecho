package io.github.noncontextual.playerecho.brain.mt;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import java.util.function.LongFunction;
import io.github.noncontextual.playerecho.brain.core.MtGuard;

/**
 * ChunkView 的表（perf_mt.md §3.4）：区块号 → 区块对象，只在主线程经 loader 填（loader 返回 null = 没加载，不记，下次再问），
 * CHUNK_UNLOAD 时删。{@link #get} 只查表、查不到抛 {@link MtAbort}——工作线程绝不调 chunk manager。表跨 tick 保留。
 */
public final class ChunkTable<C> {
    private final Long2ObjectOpenHashMap<C> map = new Long2ObjectOpenHashMap<>();
    private final LongFunction<C> loader;

    public ChunkTable(LongFunction<C> loader) {
        this.loader = loader;
    }

    /** 主线程：没有就问 loader；返回表里的（或刚填进去的）对象，没加载为 null */
    public C prefetch(long key) {
        MtGuard.check("ChunkTable.prefetch");
        C c = map.get(key);
        if (c != null) return c;
        c = loader.apply(key);
        if (c != null) map.put(key, c);
        return c;
    }

    /** 只查表；没有就中止这次计算 */
    public C get(long key) {
        C c = map.get(key);
        if (c == null) throw new MtAbort("chunk");
        return c;
    }

    /** 只查表，没有为 null（verify 抽查用） */
    public C peek(long key) {
        return map.get(key);
    }

    public void unload(long key) {
        MtGuard.check("ChunkTable.unload");
        map.remove(key);
    }

    /** 主线程：表里这一项换成 c（verify 发现对象变了时） */
    public void replace(long key, C c) {
        MtGuard.check("ChunkTable.replace");
        if (c == null) map.remove(key);
        else map.put(key, c);
    }

    public int size() {
        return map.size();
    }
}
