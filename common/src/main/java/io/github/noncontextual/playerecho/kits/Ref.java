package io.github.noncontextual.playerecho.kits;

import java.util.Objects;

/**
 * 指向一条定义的引用（preset:…、custom:…、命名空间:路径）。它不是名字：存盘、写命令时取 {@link #id}，给玩家看要先查出名字
 */
public record Ref(String id) {
    public Ref {
        Objects.requireNonNull(id);
    }

    public static Ref of(String id) {
        return id == null ? null : new Ref(id);
    }

    public static String id(Ref ref) {
        return ref == null ? null : ref.id;
    }
}
