package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.unit.Placement;
import io.github.noncontextual.playerecho.unit.Position;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;
import java.util.function.Function;

/** Explicit selections use the same name and skin availability checks as NullArmy.resolvePosition. */
public final class GtBot {
    private final UUID owner;
    private final Players.Player player;

    private GtBot(UUID owner, Players.Player player) {
        this.owner = owner;
        this.player = player;
    }

    private static <T> int reuse(com.google.gson.JsonObject root, EntryStore.Table<T> table, T value) {
        var expected = table.encode().apply(value);
        for (var row : EntryStore.list(root, table)) {
            var saved = table.encode().apply(row.value());
            saved.remove(io.github.noncontextual.playerecho.kits.KitStore.NO);
            if (saved.equals(expected)) return row.no();
        }
        return EntryStore.add(root, table, value);
    }

    /** 与导入自建条目同一套引用校验。一个夹具的四条数据一起发布。 */
    public static String custom(UUID owner, String nick, com.google.gson.JsonObject kit, Styles.Style style,
                                Proficiencies.Proficiency proficiency) {
        var skin = Players.bot(null, Players.DEFAULT_BOT).skin();
        int[] bot = {0};
        boolean saved = io.github.noncontextual.playerecho.world.WorldState.players().edit(owner, root -> {
            int gear = reuse(root, EntryStore.KITS, kit);
            int play = reuse(root, EntryStore.STYLES, style);
            int level = reuse(root, EntryStore.PROFICIENCIES, proficiency);
            if (gear <= 0 || play <= 0 || level <= 0) return false;
            var value = new BotEntries.Bot(nick, nick, null, new com.google.gson.JsonPrimitive(PresetCatalog.CUSTOM + gear),
                    skin, PresetCatalog.CUSTOM + play, PresetCatalog.CUSTOM + level);
            bot[0] = reuse(root, EntryStore.BOTS, value);
            return bot[0] > 0;
        });
        if (!saved) throw new IllegalStateException("Cannot save GameTest Bot " + nick);
        return PresetCatalog.CUSTOM + bot[0];
    }

    public static GtBot select(UUID owner, String bot, String name, String kit, String style, String proficiency, int tier) {
        // 测试按内部档 1–3 写（3 = 完全体）；对外等级 1–5（1 最强）= 1 + (3 − 档) × 2
        return new GtBot(owner, Players.player(owner, bot).select(bot, name, kit, null, style, proficiency, tier <= 0 ? 0 : 1 + (3 - tier) * 2));
    }

    public boolean solo(ServerLevel world, Vec3 at, float yaw, boolean staged, Function<String, UUID> actor) {
        return spawn(world, at, yaw, Position.bot(player.bot(), 1), true, staged, actor);
    }

    public boolean member(ServerLevel world, Vec3 at, float yaw, Position row, boolean staged) {
        return spawn(world, at, yaw, row.choose(player.bot()), false, staged, null);
    }

    private boolean spawn(ServerLevel world, Vec3 at, float yaw, Position row, boolean solo, boolean staged,
                          Function<String, UUID> actor) {
        var server = world.getServer();
        var army = LeaderArmy.nul();
        var spec = RosterFixtures.resolve(player, Players.entries(owner), name -> NullArmy.nameTaken(server, name),
                skin -> Players.inUse(server, skin));
        if (spec == null) return false;
        var seat = Placement.of(row, player.bot(), owner, new Placement.Address(null, null, 0, row.id(), 0), solo);
        var rank = NullArmy.Rank.execution(army.faction, seat);
        var born = Players.born(army, rank, spec.at(seat), null);
        if (NullArmy.personRefusal(server, born.spec(), army) != null) return false;
        // Standalone actors have no squad. A restart can request the previous body's UUID.
        var id = solo ? actor.apply(born.name()) : NullArmy.actor(army, born);
        var birth = NullArmy.freeze(server, id, born);
        if (birth == null) return false;
        int squad = solo ? -1 : SquadOps.joinSquad(army, seat, rank);
        return NullArmy.enlist(world, at, yaw, birth, new NullArmy.Enlist(army, squad, owner, staged, null));
    }
}
