package io.github.noncontextual.playerecho.boss;

import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.army.PackArmies;
import io.github.noncontextual.playerecho.army.PackDefs;
import io.github.noncontextual.playerecho.army.PackFixture;
import io.github.noncontextual.playerecho.world.Migration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 旧形状数据包（ontology §7.1 第 5 步）：rc.4 的 factions/ + bosses/ 原样放进数据包（namespace rc4），加载时经迁移层在内存里转成军队与编制，
 * 解析出的每份召唤计划与内置军队的同一份相同（军队 id 差 rc4: 前缀；settings.memberGrants 是第 3 步加的缺省，rc4_armies.diff.txt 已声明）
 */
class LegacyPackTest {
    @BeforeAll
    static void boot() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        Migration.install(new io.github.noncontextual.playerecho.migrate.Migrations());
    }

    @AfterAll
    static void done() {
        PackFixture.clear();
        Migration.install(null);
    }

    static List<PackDefs.Source> rc4() throws IOException {
        List<PackDefs.Source> out = new ArrayList<>();
        for (var t : List.of(PackArmies.FACTIONS, PackArmies.BOSSES)) {
            Path dir;
            try {
                dir = Path.of(LegacyPackTest.class.getResource("/migrate/rc4_pack/" + t.key()).toURI());
            } catch (java.net.URISyntaxException bad) {
                throw new IOException(bad);
            }
            try (var files = Files.list(dir)) {
                for (Path f : files.sorted().toList()) {
                    String name = f.getFileName().toString();
                    out.add(new PackDefs.Source("rc4", t, "rc4:" + name.substring(0, name.length() - ".json".length()), Files.readString(f, StandardCharsets.UTF_8)));
                }
            }
        }
        return out;
    }

    private static JsonObject plan(FactionTemplate t) {
        JsonObject out = FactionTemplateLoader.encode(t);
        out.addProperty("army", t.army().replaceFirst("^rc4:", ""));
        out.getAsJsonObject("settings").remove("memberGrants");
        return out;
    }

    /** rc.4 之后加的行：LettuceK 的 m12 杂兵（rc.4 写在 law.json 领袖 troops 里，迁移见 rc4_armies.diff.txt） */
    static final Set<String> AFTER_RC4 = Set.of("lettucek/m12", "spokeishere/m9", "clownpierce/m7", "saparata/m4");
    static final Set<String> LEADERS_AFTER_RC4 = Set.of("arachn1d", "theoathbinder", "yungyx", "mistrul", "jaden_man", "princezam");

    /** 人数 12-20 起按强度归一（docs/design/faction_strength_1220.md）；rc.4 之后名字改成账号写法、黑手党加分波、Saparata 随军队落下，这几项不比 */
    private static JsonObject withoutCounts(JsonObject plan) {
        plan.remove("name");
        for (var squad : plan.getAsJsonArray("squads")) {
            squad.getAsJsonObject().remove("waves");
            if (plan.get("id").getAsString().equals("saparata")) squad.getAsJsonObject().remove("entrances");
        }
        for (var squad : plan.getAsJsonArray("squads"))
            for (var row : squad.getAsJsonObject().getAsJsonArray("positions"))
                for (String key : List.of("count", "field")) row.getAsJsonObject().remove(key);
        return plan;
    }

    private static JsonObject withoutRowsAfterRc4(JsonObject plan) {
        String id = plan.get("id").getAsString();
        for (var squad : plan.getAsJsonArray("squads"))
            squad.getAsJsonObject().getAsJsonArray("positions").asList()
                    .removeIf(row -> AFTER_RC4.contains(id + "/" + row.getAsJsonObject().get("id").getAsString()));
        return plan;
    }

    @Test void rc4ShapedPackLoadsAsTheSamePlansAsTheBuiltIns() throws IOException {
        // 别名与内置撞（同一批军队），这里不查重
        assertEquals(List.of(), PackFixture.apply(rc4(), Set.of()));
        var packs = FactionTemplateLoader.packs();
        var builtins = FactionTemplateLoader.presets().stream().filter(t -> !LEADERS_AFTER_RC4.contains(t.id()) && !t.army().startsWith("custom:")).toList();
        assertEquals(builtins.stream().map(FactionTemplate::id).sorted().toList(), packs.keySet().stream().sorted().toList(),
                "rc.4 的 8 份召唤：army: none 的 Wemmbu、FlameFrags 改为独立 Bot，不进军队");
        for (FactionTemplate b : builtins) {
            FactionTemplate p = packs.get(b.id());
            assertTrue(p.army().startsWith("rc4:"), p.army());
            assertEquals(withoutCounts(withoutRowsAfterRc4(plan(b))), withoutCounts(plan(p)), b.id());
        }
    }
}
