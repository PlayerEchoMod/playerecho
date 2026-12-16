package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.brain.data.Difficulty;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.Choice;
import io.github.noncontextual.playerecho.unit.Origin;
import io.github.noncontextual.playerecho.unit.Placement;
import io.github.noncontextual.playerecho.unit.UnitRank;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import io.github.noncontextual.playerecho.world.SkinCards;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/** 玩家（design/player_layer_1213.md §2）：昵称、kit、皮肤、打法、档位各自给定或留空，留空的项按规则补，五样互不推导 */
public final class Players {
    private Players() {}

    private static final Rng RNG = GlobalRng.INSTANCE;

    public static final String DEFAULT_BOT = "preset:null:soldier";

    public record Player(String nick, String naming, Choice kit, Choice skin, String bot, String style, String proficiency, int tier) {
        public Player select(String ref, String name, String items, String face, String play, String levels, int pin) {
            return new Player(name == null ? nick : name, name == null ? naming : null,
                    items == null ? kit : Choice.of(items), face == null ? skin : Choice.of(face), ref,
                    play == null ? style : play, levels == null ? proficiency : levels, pin);
        }
    }

    public static BotEntries.Bot bot(java.util.UUID owner, String ref) {
        return partition(owner, ref).bot(ref);
    }

    private static Entries partition(java.util.UUID owner, String ref) {
        return PresetCatalog.customNo(ref) == 0 ? Entries.NONE : entries(owner);
    }

    public static SkinCards.Look skin(java.util.UUID owner, String ref) {
        return partition(owner, ref).skin(ref);
    }

    public static Player player(java.util.UUID owner, String ref) {
        return partition(owner, ref).player(ref);
    }

    public static Entries entries(java.util.UUID owner) {
        return owner == null || io.github.noncontextual.playerecho.world.WorldState.players() == null ? Entries.NONE
                : new Entries(io.github.noncontextual.playerecho.world.WorldState.players().read(owner));
    }

    public static final class Entries {
        public static final Entries NONE = new Entries(null);
        private final EntryStore.Lookup lookup;

        Entries(com.google.gson.JsonObject root) { lookup = new EntryStore.Lookup(root); }

        public BotEntries.Bot bot(String ref) {
            if (ref == null) return null;
            return PresetCatalog.customNo(ref) > 0 ? lookup.custom(EntryStore.BOTS, ref) : PresetCatalog.bots().get(ref);
        }

        Player player(String ref) {
            var b = bot(ref);
            if (b == null) throw new IllegalArgumentException("bot: " + ref);
            return BotEntries.toPlayer(b).select(ref, null, null, null, null, null, 0);
        }

        public Proficiencies.Proficiency proficiency(String ref) {
            return PresetCatalog.customNo(ref) > 0 ? lookup.custom(EntryStore.PROFICIENCIES, ref) : PresetCatalog.proficiencies().get(ref);
        }

        public String problem(Player p) {
            String no = styleProblem(p.style());
            if (no == null) no = proficiencyProblem(p.proficiency());
            if (no == null && p.nick() == null && rule(p.naming()) == null) no = "没有这个起名规则：" + p.naming();
            return no;
        }

        /** 自建打法的定义；预设打法读 PresetCatalog.styles，认不出为 null */
        public Styles.Style style(String ref) {
            return PresetCatalog.customNo(ref) > 0 ? lookup.custom(EntryStore.STYLES, ref) : null;
        }

        String styleProblem(String ref) {
            return ref == null || PresetCatalog.known("style", ref) || lookup.custom(EntryStore.STYLES, ref) != null
                    ? null : "没有这个打法：" + ref;
        }

        String proficiencyProblem(String ref) {
            return ref == null || proficiency(ref) != null ? null : "没有这个熟练度：" + ref;
        }

        public NameRules.Rule rule(String ref) {
            if (ref == null) return NameRules.get(null);
            if (PresetCatalog.customNo(ref) == 0) return NameRules.rules().get(local(ref));
            var row = lookup.custom(EntryStore.RULES, ref);
            return row == null ? null : NameRules.rule(ref, row.getAsJsonObject("rule"));
        }

        public SkinCards.Look skin(String ref) {
            if (ref == null) return null;
            if (PresetCatalog.customNo(ref) == 0) return SoloBots.skin(local(ref));
            var row = lookup.custom(EntryStore.SKINS, ref);
            if (row == null) return null;
            var signed = row.getAsJsonObject("signed");
            return new SkinCards.Look(null, null, null, new com.mojang.authlib.properties.Property("textures",
                    signed.get("value").getAsString(), signed.get("signature").getAsString()));
        }

        private static String local(String ref) {
            return ref.startsWith(PresetCatalog.PRESET) ? PresetCatalog.id(ref) : ref;
        }

        public boolean letters(Player player) {
            return player.nick() == null && rule(player.naming()) instanceof NameRules.Letters;
        }
    }

    /** 解析的结果：上线（NullArmy.enlist）要的一切 */
    public record Born(String name, UnitSpec spec, UnitRank as, Origin origin, SkinCards.Look look) {}

    static UnitSpec resolve(Player p, Entries entries, Predicate<String> taken, Predicate<String> worn, Difficulty.Preset difficulty) {
        String problem = entries.problem(p);
        if (problem != null) throw new IllegalArgumentException(problem);
        String name = p.nick() == null ? NameRules.fresh(taken, entries.rule(p.naming()), RNG) : p.nick();
        if (name == null || taken.test(name)) return null;
        var style = Styles.resolve(p.style(), RNG, no -> entries.lookup.custom(EntryStore.STYLES, PresetCatalog.CUSTOM + no));
        var habits = new java.util.LinkedHashMap<String, Object>(style.habits());
        var levels = entries.proficiency(p.proficiency());
        habits.putAll(Proficiencies.custom(levels, new Proficiencies.Seat(p.tier(), difficulty), RNG));
        return new UnitSpec(style.profile(), p.kit().draw(RNG), name, Placement.single(p.bot()), habits,
                style.prefs(), p.proficiency(), style.actions(), p.skin().draw(RNG, worn),
                new UnitSpec.Modifiers(levels.all(), levels.skills()));
    }

    static UnitSpec preview(String ref) {
        var bot = PresetCatalog.bots().get(ref);
        var style = PresetCatalog.styles().get(bot.style());
        var kit = io.github.noncontextual.playerecho.kits.PresetDefs.candidates("kit", bot.kit()).stream()
                .max(java.util.Comparator.comparingDouble(io.github.noncontextual.playerecho.kits.PresetDefs.Candidate::weight)).orElseThrow();
        return new UnitSpec(style.profile(), PresetCatalog.id(kit.ref()), bot.nick(), Placement.single(ref),
                style.habits(), style.prefs(), bot.proficiency(), style.actions(), PresetCatalog.id(bot.previewSkin()), null);
    }

    static Map<String, Double> repin(UnitSpec spec, int tier) {
        var mods = spec.modifiers();
        if (mods == null) return null;
        return Proficiencies.pins(Proficiencies.tierOf(tier), mods);
    }

    static Born born(LeaderArmy army, UnitRank as, UnitSpec spec, Origin origin) {
        var look = spec.skin() == null ? SkinCards.Look.NONE
                : (PresetCatalog.PRESET + SoloBots.ACCOUNT).equals(spec.skin()) ? SkinCards.get().person(spec.name(), null)
                : skin(spec.placement().partition(), spec.skin());
        return new Born(spec.name(), spec, as, origin == null ? army.birth() : origin, look == null ? SkinCards.Look.NONE : look);
    }

    /** 皮肤表里这张皮已有人穿着（同场尽量不重复，§2b）；不在皮肤表的引用不查 */
    static boolean inUse(MinecraftServer server, String ref) {
        SkinCards.Skin s = SkinCards.get().skin(ref.toLowerCase(Locale.ROOT));
        if (s == null) return false;
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            var profile = sp.getGameProfile();
            if (SkinCards.get().signed(profile, s.id()) || s.local() != null && s.local().equals(SkinCards.get().local(profile))) return true;
        }
        return false;
    }
}
