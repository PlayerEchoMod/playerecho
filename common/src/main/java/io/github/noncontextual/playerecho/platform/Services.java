package io.github.noncontextual.playerecho.platform;

import java.util.ServiceLoader;

public final class Services {
    private Services() {}

    public static <T> T load(Class<T> type) {
        return ServiceLoader.load(type, type.getClassLoader()).findFirst()
                .orElseThrow(() -> new IllegalStateException("no " + type.getName() + " implementation in META-INF/services"));
    }
}
