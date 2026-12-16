package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import io.github.noncontextual.playerecho.world.WorldState;

import java.util.UUID;

import static io.github.noncontextual.playerecho.army.EntryStore.*;

public final class EntryFixtures {
    private EntryFixtures() {}

    public static UnitSpec preset(String ref, String name, String kit, String style, int pin) {
        return RosterFixtures.resolve(Players.player(null, ref).select(ref, name, kit, null, style, null, pin), Players.Entries.NONE, n -> false, s -> false);
    }

    public static <T> T get(JsonObject root, Table<T> table, int no) {
        for (var row : list(root, table)) if (row.no() == no) return row.value();
        return null;
    }

    /** 各桶合计 */
    public static int users(UUID owner, JsonObject root, Table<?> t, int no) {
        var u = usage(owner, root, t, no);
        return u.bots() + u.kits() + u.positions() + u.derived() + u.configs();
    }

    /** 删除：0 = 删了，&gt; 0 = 还有这么多条在用、没删，−1 = 没有这条 */
    public static int delete(JsonObject root, Table<?> t, int no) {
        int count = users(null, root, t, no);
        return count > 0 ? count : deleteUnused(root, t, no);
    }

    private static int deleteUnused(JsonObject root, Table<?> t, int no) {
        JsonArray rows = rows(root, t);
        int index = rows == null ? -1 : KitStore.rowIndex(rows, no);
        if (index < 0) return -1;
        rows.remove(index);
        return 0;
    }

    public static <T> int add(UUID owner, Table<T> t, T value) {
        return EntryStore.create(owner, t, value);
    }

    public static int delete(UUID owner, Table<?> t, int no) {
        int[] result = {-1};
        boolean saved = WorldState.players().edit(owner, root -> {
            result[0] = users(owner, root, t, no);
            if (result[0] == 0) result[0] = deleteUnused(root, t, no);
            return result[0] == 0;
        });
        return saved ? 0 : result[0] > 0 ? result[0] : -1;
    }
}
