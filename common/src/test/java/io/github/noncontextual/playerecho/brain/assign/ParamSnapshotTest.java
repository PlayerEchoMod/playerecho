package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Attention;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.PickupRequests;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.escape.WebEscape;
import io.github.noncontextual.playerecho.brain.skill.sustain.BuffSplash;
import io.github.noncontextual.playerecho.brain.skill.sustain.MendRepair;
import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * AG1128 R6（S-T9 / S-T3）行为不变的证据：每个阵营 × 兵种 × 20 个固定种子抽出的整棵习惯树与抽值，加上宿主从数据读出的参数记录
 * （Attention / BuffSplash / MendRepair / PickupNeeded / WebEscape），逐行与 arch/param_snapshot.tsv 比。
 * 参数改成「只在 JSON」、reload 改成完整刷新的前后这张表必须一字不差；故意改数据时重写基线（失败信息给出写到 build/arch/ 的今天全量）
 */
class ParamSnapshotTest {
    static final int SEEDS = 20;

    static List<String> rows(ContentRegistry reg) throws Exception {
        List<String> out = new ArrayList<>();
        out.add("attention\t" + dump(attention(reg)));
        out.add("buffSplash\t" + dump(BuffSplash.Params.of(reg.skill("buffSplash").json)));
        out.add("mendRepair\t" + dump(MendRepair.Params.of(reg.skill("mendRepair").json)));
        out.add("pickupNeeded\t" + dump(PickupRequests.Params.of(reg.skill("pickupNeeded").json)));
        out.add("webEscape\t" + dump(WebEscape.Params.of(reg.skill("webEscape").json)));
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        for (String faction : new java.util.TreeSet<>(reg.factionIds())) {
            List<String> ranks = new ArrayList<>(reg.rankIds(faction));
            for (String rank : ranks) {
                for (int i = 0; i < SEEDS; i++) {
                    long seed = 0x5EED_0000L + i * 7919L;
                    HabitDraw.Result r = UnitDraw.draw(reg, faction, rank, Rng.seeded(seed), seed);
                    ResolvedProfile p = r.profile();
                    for (String k : new String[]{"median0", "median3", "sigma", "min", "max"}) p.need("follow.start." + k);   // BotUnit 的 StartDelay 读法
                    var tree = p.habitTree();
                    var web = tree.getAsJsonObject("webPlay");
                    for (String k : List.of("hit", "use")) web.getAsJsonObject(k).remove("status");
                    String text = tree + "|" + new TreeMap<>(r.drawn()) + "|" + new TreeMap<>(r.labels());
                    out.add(faction + "/" + rank + "/" + i + "\t" + HexFormat.of().formatHex(md.digest(text.getBytes(StandardCharsets.UTF_8))).substring(0, 24));
                }
            }
        }
        return out;
    }

    /** 宿主 AttentionProbe.params 的读法（ContentRegistry 加载时读 defaults.json attention） */
    static Attention.Params attention(ContentRegistry reg) {
        return reg.attention();
    }

    /** 记录按分量逐个写（数组按内容、嵌套记录递归、Map 按键排序），不用 toString（数组只打地址） */
    static String dump(Object o) throws Exception {
        if (o == null) return "null";
        if (o instanceof double[] a) return java.util.Arrays.toString(a);
        if (o instanceof int[] a) return java.util.Arrays.toString(a);
        if (o instanceof Map<?, ?> m) {
            StringBuilder b = new StringBuilder("{");
            for (var e : new TreeMap<>(m).entrySet()) b.append(e.getKey()).append('=').append(dump(e.getValue())).append(',');
            return b.append('}').toString();
        }
        if (o.getClass().isRecord()) {
            StringBuilder b = new StringBuilder(o.getClass().getSimpleName()).append('(');
            for (RecordComponent c : o.getClass().getRecordComponents()) {
                c.getAccessor().setAccessible(true);
                b.append(c.getName()).append('=').append(dump(c.getAccessor().invoke(o))).append(',');
            }
            return b.append(')').toString();
        }
        return String.valueOf(o);
    }

    @Test
    void drawnHabitsAndDataParamsMatchSnapshot() throws Exception {
        List<String> now = rows(ContentRegistry.load(ContentRegistry.classpath()));
        Path out = Path.of("build/arch/param_snapshot.tsv");
        Files.createDirectories(out.getParent());
        Files.write(out, now, StandardCharsets.UTF_8);
        List<String> base;
        try (var in = ParamSnapshotTest.class.getResourceAsStream("/arch/param_snapshot.tsv")) {
            base = in == null ? List.of() : new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
        assertEquals(String.join("\n", base), String.join("\n", now),
                "drawn habits / data params changed; if intended, copy " + out.toAbsolutePath() + " to common/src/test/resources/arch/param_snapshot.tsv");
    }

    @Test
    void maceDriftMedianIsHalfAndCartKeepsTheSoldierDistribution() throws Exception {
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        for (String[] role : new String[][]{{"null", "commander"}, {"null", "slicee"}, {"null", "wraith"},
                {"null", "wraith_spear"}, {"law", "elytramacer"}, {"cinder", "captain"}, {"mafia", "diamond"}}) {
            assertEquals(0.3, reg.unit(role[0], role[1]).habit("drift.draw.kMag.median").getAsDouble(), String.join("/", role));
        }
        assertEquals(0.6, reg.unit("null", "wraith_cart").habit("drift.draw.kMag.median").getAsDouble());
        assertEquals(0.6, reg.unit("null", "soldier").habit("drift.draw.kMag.median").getAsDouble());
    }
}
