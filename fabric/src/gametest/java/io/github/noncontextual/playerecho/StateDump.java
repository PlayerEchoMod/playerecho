package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.boot.PlayerEcho;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** 调试：列出主 mod 所有类的静态字段（集合给大小、标量给值），比较单跑与整套里同一测试开跑时的全局状态（0.8.0 part 12 查整套才出的失败） */
final class StateDump {
    private StateDump() {}

    static void dump(String tag) {
        try {
            Path root = Path.of(PlayerEcho.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            List<String> names = new ArrayList<>();
            try (var s = Files.walk(root)) {
                s.filter(f -> f.toString().endsWith(".class")).forEach(f -> names.add(root.relativize(f).toString().replace(java.io.File.separatorChar, '.').replace('/', '.').replaceAll("[.]class$", "")));
            }
            names.sort(null);
            for (String n : names) {
                if (!n.startsWith("io.github.noncontextual.playerecho") || n.contains(".mixin.")) continue;
                Class<?> c;
                try {
                    c = Class.forName(n, false, PlayerEcho.class.getClassLoader());
                } catch (Throwable t) {
                    continue;
                }
                Field[] fs;
                try {
                    fs = c.getDeclaredFields();
                } catch (Throwable t) {
                    continue;
                }
                for (Field f : fs) {
                    if (!Modifier.isStatic(f.getModifiers()) || f.isSynthetic()) continue;
                    String v;
                    try {
                        f.setAccessible(true);
                        Object o = f.get(null);
                        if (o == null) v = "null";
                        else if (o instanceof Map<?, ?> m) v = "map" + m.size();
                        else if (o instanceof Collection<?> col) v = "col" + col.size();
                        else if (o instanceof Number || o instanceof Boolean || o instanceof String || o instanceof Character || o instanceof Enum<?>) {
                            if (Modifier.isFinal(f.getModifiers())) continue;
                            v = String.valueOf(o);
                        } else if (o.getClass().isArray()) v = "arr" + java.lang.reflect.Array.getLength(o);
                        else continue;
                    } catch (Throwable t) {
                        continue;
                    }
                    SoldierGameTests.log("STATE %s %s.%s=%s", tag, c.getSimpleName(), f.getName(), v);
                }
            }
        } catch (Exception e) {
            SoldierGameTests.log("STATE %s failed %s", tag, e);
        }
    }
}
