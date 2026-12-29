package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.platform.MixinGate;

import io.github.noncontextual.playerecho.platform.Platform;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** mixin_audit_1120 (3)：普通安装（装 Carpet、没装 Crit Fix、不带 -D、非开发环境）加载多少 mixin 类，开发 / 画像时一个不少 */
class MixinGateTest {
    private static List<String> mixins(String file) throws IOException {
        JsonObject o = JsonParser.parseString(Files.readString(Path.of("common/src/main/resources", file))).getAsJsonObject();
        assertEquals("io.github.noncontextual.playerecho.boot.MixinGatePlugin", o.get("plugin").getAsString(), file + " must use the gating plugin");
        String pkg = o.get("package").getAsString();
        List<String> out = new ArrayList<>();
        o.getAsJsonArray("mixins").forEach(e -> out.add(pkg + "." + e.getAsString()));
        return out;
    }

    private static MixinGate.Env env(boolean dev, Set<String> mods, Map<String, String> props) {
        return new MixinGate.Env() {
            public boolean dev() { return dev; }
            public boolean modLoaded(String id) { return mods.contains(id); }
            public String property(String key) { return props.get(key); }
        };
    }

    private static long applied(List<String> all, MixinGate.Env env) {
        return all.stream().filter(m -> MixinGate.apply(m, env)).count();
    }

    @Test
    void normalInstallLoadsFewerClassesAndDevLoadsAll() throws IOException {
        List<String> all = new ArrayList<>(mixins("fakesoldiers.mixins.json"));
        assertEquals(85, all.size(), "main mixins");
        String food = "io.github.noncontextual.playerecho.mixin.FoodDataAccessor";
        assertFalse(all.contains(food), food);
        String living = "io.github.noncontextual.playerecho.mixin.LivingEntityAccessor";
        assertTrue(all.contains(living), living);
        assertTrue(MixinGate.apply(living, env(false, Set.of("carpet"), Map.of())), living);
        all.addAll(mixins("fakesoldiers.tickprof.mixins.json"));
        assertEquals(all.size(), new HashSet<>(all).size(), "no mixin may be listed twice (ExplosionImplMixin was)");
        assertEquals(101, all.size(), "85 main + 16 tickprof classes");
        for (String name : List.of("ItemCooldownsAccessor", "ItemCooldownsAccessor$Entry", "BucketPlacementMixin"))
            assertTrue(all.contains("io.github.noncontextual.playerecho.mixin." + name), name);
        long normal = applied(all, env(false, Set.of("carpet"), Map.of()));
        assertEquals(all.size() - 16 - 3 - 2, normal, "normal install: no tickprof (16), no Crit Fix compat (3), no world guards (2)");
        assertEquals(normal - 2, applied(all, env(false, Set.of(), Map.of())), "no Carpet either: CarpetFall, CarpetFakeFall, too");
        assertEquals(normal + 16, applied(all, env(false, Set.of("carpet"), Map.of("playerecho.tickProf", "auto"))), "explicit -Dplayerecho.tickProf loads the 16");
        assertEquals(normal, applied(all, env(false, Set.of("carpet"), Map.of("playerecho.tickProf", "off"))), "tickProf=off is not a request for it");
        assertEquals(all.size(), applied(all, env(true, Set.of("carpet", Platform.CARPET_CRIT_FIX_ID), Map.of("playerecho.mtGuard", "true"))), "dev with every flag loads all");
        assertFalse(MixinGate.apply("io.github.noncontextual.playerecho.mixin.MtChunkGuardMixin", env(true, Set.of("carpet"), Map.of())), "the guard only with -Dplayerecho.mtGuard=true");
        assertFalse(MixinGate.apply("io.github.noncontextual.playerecho.mixin.MtLevelWriteGuardMixin", env(true, Set.of("carpet"), Map.of())));
        assertTrue(MixinGate.apply("io.github.noncontextual.playerecho.mixin.MtChunkFallbackMixin", env(false, Set.of(), Map.of())), "FREEZE1212b: the off-thread chunk fallback is always on");
        for (String m : List.of("MaceItemMixin", "EntityMixin", "LivingEntityMixin", "PlayerEntityMixin", "ServerPlayerEntityMixin",
                "HookServerMixin", "HookBlockEntityMixin", "HookEntityMixin", "HookDamageMixin", "HookPlayerDeathMixin"))
            assertTrue(MixinGate.apply("io.github.noncontextual.playerecho.mixin." + m, env(false, Set.of(), Map.of())), m + " (audit / damage log) is not gated yet");
    }
}
