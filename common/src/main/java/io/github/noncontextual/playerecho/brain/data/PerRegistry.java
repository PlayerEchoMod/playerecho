package io.github.noncontextual.playerecho.brain.data;

import java.util.function.Function;

/**
 * 派生参数的固定键。缓存保存在内容注册表实例中，跟随停服和重载清理。
 */
public final class PerRegistry<T> {
    private final Function<ContentRegistry, T> make;

    public PerRegistry(Function<ContentRegistry, T> make) {
        this.make = make;
    }

    public T get() {
        return get(ContentRegistry.get());
    }

    T get(ContentRegistry registry) {
        return registry.derived(this, make);
    }
}
