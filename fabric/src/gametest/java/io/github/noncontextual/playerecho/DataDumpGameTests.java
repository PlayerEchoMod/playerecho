package io.github.noncontextual.playerecho;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.kits.KitFamilies;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIcons;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;

/** 内置数据最后读出来的样子，写成一份 JSON（-Dplayerecho.dataDump=输出文件；没写就跳过）：改数据格式前后各写一份逐字比较 */
public final class DataDumpGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_panel_map", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void builtinDataIsWrittenOut(GameTestHelper ctx) throws java.io.IOException {
        String out = System.getProperty("playerecho.dataDump");
        if (out != null) Files.writeString(Path.of(out), new GsonBuilder().disableHtmlEscaping().serializeNulls().setPrettyPrinting().create()
                .toJson(dump(ctx.getLevel().getServer())), StandardCharsets.UTF_8);
        ctx.succeed();
    }

    private static JsonObject dump(MinecraftServer server) {
        JsonObject root = new JsonObject(), kits = new JsonObject();
        var all = Kits.list(server);
        for (int i = 0; i < all.size(); i++) {
            Kits.Kit kit = all.get(i);
            String id = kit.builtin();
            if (id == null || kit.isPack()) continue;
            JsonObject k = new JsonObject();
            var label = Kits.label(kit);
            k.addProperty("at", i);
            k.addProperty("name", kit.name());
            k.addProperty("number", Kits.ref(all, i));
            k.addProperty("category", label.category().name());
            k.addProperty("faction", label.faction());
            k.addProperty("note", label.note());
            k.addProperty("period", Kits.period(kit));
            k.addProperty("shownPeriod", KitFamilies.period(id));
            k.addProperty("source", KitFamilies.source(id));
            k.addProperty("default", KitFamilies.defaultKit(KitFamilies.family(id)));
            k.addProperty("person", KitIcons.person(id));
            k.addProperty("version", Kits.builtinVersion(id));
            k.addProperty("class", kit.kitClass());
            k.add("icon", stack(server, kit.icon(server)));
            k.add("eraIcon", stack(server, Kits.eraIcon(server, kit)));
            k.add("supply", stacks(server, Kits.enderSupply(server, id)));
            k.add("items", stacks(server, kit.items()));
            k.add("ender", stacks(server, kit.ender()));
            kits.add(id, k);
        }
        root.add("kits", kits);
        JsonArray ids = new JsonArray();
        Kits.allBuiltinIds().forEach(ids::add);
        root.add("ids", ids);
        for (EntryStore.Table<?> t : List.of(EntryStore.BOTS, EntryStore.STYLES, EntryStore.PROFICIENCIES, EntryStore.RULES, EntryStore.PLANS, EntryStore.SKINS)) {
            JsonArray rows = new JsonArray();
            for (var e : PresetCatalog.presets(t)) rows.add(e.key().id() + " | " + e.name() + " | " + e.group());
            root.add(t.key(), rows);
        }
        JsonObject styles = new JsonObject();
        PresetCatalog.styles().forEach((ref, s) -> {
            JsonObject o = new JsonObject();
            o.addProperty("style", s.toString());
            o.addProperty("path", PresetCatalog.pathBlock(ref));
            o.addProperty("profile", String.valueOf(PresetCatalog.profile(ref)));
            o.addProperty("draw", String.valueOf(PresetCatalog.drawProfile(ref)));
            styles.add(ref, o);
        });
        root.add("resolvedStyles", styles);
        JsonObject bots = new JsonObject();
        PresetCatalog.bots().forEach((ref, b) -> bots.addProperty(ref, b.toString()));
        root.add("resolvedBots", bots);
        JsonObject skills = new JsonObject();
        PresetCatalog.proficiencies().forEach((ref, p) -> skills.addProperty(ref, p.toString()));
        root.add("resolvedProficiencies", skills);
        return root;
    }

    private static JsonArray stacks(MinecraftServer server, List<ItemStack> items) {
        if (items == null) return null;
        JsonArray out = new JsonArray();
        for (ItemStack s : items) out.add(stack(server, s));
        return out;
    }

    private static JsonElement stack(MinecraftServer server, ItemStack s) {
        return s == null || s.isEmpty() ? JsonNull.INSTANCE : ItemStack.CODEC.encodeStart(Kits.ops(server), s).getOrThrow();
    }
}
