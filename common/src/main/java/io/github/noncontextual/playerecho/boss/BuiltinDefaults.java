package io.github.noncontextual.playerecho.boss;

import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.deploy.StrikeDefaults;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.KitPacks;
import io.github.noncontextual.playerecho.kits.KitRandom;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.world.WorldState;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/** 这名玩家改过的内置内容，一项一项恢复默认。自建的条目不列、不动 */
public final class BuiltinDefaults {
    /** 编制（召唤的首领与军队每行的 Bot、人数）、整支军队的兵种替换、内置 Kit、一支军队的出兵设置（存在世界存档里） */
    public enum Kind { SQUADS, TROOPS, KIT, STRIKE }

    public record Item(Kind kind, String id) {}

    private BuiltinDefaults() {}

    public static List<Item> changed(UUID owner) {
        var out = new ArrayList<>(changed(WorldState.players().read(owner), id -> FactionTemplateLoader.builtin(id) != null));
        for (String army : StrikeDefaults.changed(owner)) if (!FactionDefs.customArmy(army)) out.add(new Item(Kind.STRIKE, army));
        return List.copyOf(out);
    }

    /** builtin = 这个模板 id 是内置或数据包的 */
    static List<Item> changed(JsonObject root, Predicate<String> builtin) {
        var out = new ArrayList<Item>();
        for (String id : CustomFactions.patched(root)) if (builtin.test(id)) out.add(new Item(Kind.SQUADS, id));
        for (String id : CustomFactions.replaced(root)) if (!FactionDefs.customArmy(id)) out.add(new Item(Kind.TROOPS, id));
        var kits = new LinkedHashSet<>(KitStore.overridden(root));
        kits.addAll(KitRandom.touched(root));
        // dev_leader 的内容全是玩家自己放的，没有默认可恢复
        for (String id : kits) if (!id.startsWith("custom:") && !id.equals(KitPacks.DEV_LEADER)) out.add(new Item(Kind.KIT, id));
        return List.copyOf(out);
    }

    static void clear(JsonObject root, Item item) {
        switch (item.kind()) {
            case SQUADS -> CustomFactions.unpatch(root, item.id());
            case TROOPS -> CustomFactions.unreplace(root, item.id());
            case KIT -> {
                KitStore.removeAll(root, item.id());
                KitRandom.clear(root, item.id());
            }
            case STRIKE -> { }
        }
    }

    /** 出兵设置和其余几类各存在一份文件里，各自先备份再写；返回 false = 有一份没存下来，那几项仍在 {@link #changed} 里 */
    public static boolean reset(UUID owner, List<Item> items) {
        boolean ok = StrikeDefaults.reset(owner, items.stream().filter(i -> i.kind() == Kind.STRIKE).map(Item::id).toList());
        var rest = items.stream().filter(i -> i.kind() != Kind.STRIKE).toList();
        return (rest.isEmpty() || resetPresets(owner, rest)) && ok;
    }

    private static boolean resetPresets(UUID owner, List<Item> items) {
        return WorldState.players().backup(owner) && WorldState.players().edit(owner, root -> {
            for (Item item : items) clear(root, item);
            return true;
        });
    }
}
