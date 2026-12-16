package io.github.noncontextual.playerecho;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 冒烟清单、隔离表和自选顺序共用首列。 */
public final class GameTestOrder {
    private GameTestOrder() {}

    static List<String> names(Path file) throws IOException {
        try (var lines = Files.lines(file)) {
            return lines.map(s -> s.replaceFirst("^\uFEFF", "").split("\t", 2)[0].strip())
                    .filter(s -> !s.isEmpty() && !s.startsWith("#")).toList();
        }
    }

    public static <T> List<T> select(Path file, List<T> batches, Function<T, String> environment) throws IOException {
        var order = new LinkedHashSet<>(names(file));
        if (order.isEmpty()) throw new IllegalArgumentException("gtOrder " + file + " contains no environments");
        var grouped = batches.stream().collect(Collectors.groupingBy(environment));
        var selected = new ArrayList<T>();
        // 同一环境可能分多批，每批持有只能完成一次的 GameTestInfo。
        for (String name : order) {
            var group = grouped.get(name);
            if (group == null) throw new IllegalArgumentException("gtOrder " + file + " has no matching batch for " + name);
            selected.addAll(group);
        }
        return selected;
    }
}
