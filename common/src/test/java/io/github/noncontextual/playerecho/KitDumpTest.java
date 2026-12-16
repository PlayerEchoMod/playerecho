package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.kits.KitFill;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 开发者工具：把各阵营兵种 kit 实发的物品合计写成表（环境变量 KIT_DUMP=<文件>），对照「别的阵营也别穷着」（作者 11-15）。不设属性时什么都不做 */
class KitDumpTest {
    @Test void dump() throws Exception {
        String out = System.getenv("KIT_DUMP");
        if (out == null) return;
        List<String> ids = List.of("null:soldier", "null:general", "null:commander", "null:wraith", "person:_slicee", "person:_________",
                "null:soldier.jamato", "null:general.jamato", "null:commander.jamato", "null:JamatoP",
                "law:grunt", "law:lawman", "law:elite", "law:elytramacer", "law:LettuceK",
                "nether:entry", "nether:ClownPierce");
        StringBuilder b = new StringBuilder();
        for (String id : ids) {
            Map<String, Integer> sum = new TreeMap<>();
            int used;
            try {
                var o = new KitFillTest.Ops();
                var items = KitFillTest.kit(o, id);
                used = KitFill.used(o, items);
                for (var t : items) if (t.count() > 0) sum.merge(t.item().replace("minecraft:", "") + (t.potion() == null ? "" : "(" + t.potion().replace("minecraft:", "") + ")"), t.count(), Integer::sum);
            } catch (Exception | AssertionError e) {
                b.append(id).append("\tERROR ").append(e).append('\n');
                continue;
            }
            b.append(id).append("\tslots=").append(used);
            sum.forEach((k, v) -> b.append('\t').append(k).append('=').append(v));
            b.append('\n');
        }
        Files.writeString(Path.of(out), b.toString());
    }
}
