package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.kits.Ref;
import io.github.noncontextual.playerecho.brain.data.Difficulty;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.Choice;
import io.github.noncontextual.playerecho.unit.Origin;
import io.github.noncontextual.playerecho.unit.Placement;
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

    public static final String DEFAULT_BOT = "preset:troop:null_soldier.spoke";

    /** skinPool = skin 是 Bot 定义里的兵种皮肤池：出生时按身体 UUID 取一项（poolSkin），之前不抽；明写 skin（命令、人物）就不是池 */
    public record Player(String nick, String naming, Choice kit, Choice skin, String bot, String style, String proficiency, int tier, boolean skinPool) {
        public Player select(String ref, String name, String items, String face, String play, String levels, int pin) {
            return new Player(name == null ? nick : name, name == null ? naming : null,
                    items == null ? kit : Choice.of(items), face == null ? skin : Choice.of(face), ref,
                    play == null ? style : play, levels == null ? proficiency : levels, pin, face == null && skinPool);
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

    /** 目录卡片用：只有 custom: 才读玩家存档，预设与数据包条目不拷存档 */
    public static Proficiencies.Proficiency proficiency(java.util.UUID owner, String ref) {
        return partition(owner, ref).proficiency(ref);
    }

    public static Styles.Style style(java.util.UUID owner, String ref) {
        return partition(owner, ref).style(ref);
    }

    public static Player player(java.util.UUID owner, String ref) {
        return partition(owner, ref).player(ref);
    }

    /** 生成这名兵的 Bot 的事件规则与图标（ontology §6）；Bot 已删或读不出为 Traits.NONE */
    public static BotEntries.Traits traits(UnitSpec spec) {
        var bot = spec == null || spec.bot() == null ? null : entries(spec.placement().partition()).bot(spec.bot());
        return bot == null ? BotEntries.Traits.NONE : bot.traits();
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
            return PresetCatalog.customNo(ref) > 0 ? lookup.custom(EntryStore.BOTS, ref) : PresetCatalog.id(ref) != null ? PresetCatalog.bots().get(ref) : PackDefs.bot(ref);
        }

        Player player(String ref) {
            var b = bot(ref);
            if (b == null) throw new IllegalArgumentException("bot: " + ref);
            return BotEntries.toPlayer(b).select(ref, null, null, null, null, null, 0);
        }

        public Proficiencies.Proficiency proficiency(String ref) {
            if (ref == null) return null;
            return PresetCatalog.customNo(ref) > 0 ? lookup.custom(EntryStore.PROFICIENCIES, ref) : PresetCatalog.id(ref) != null ? PresetCatalog.proficiencies().get(ref) : PackDefs.proficiency(ref);
        }

        public String problem(Player p) {
            String no = styleProblem(p.style());
            if (no == null) no = proficiencyProblem(p.proficiency());
            if (no == null && p.nick() == null && rule(p.naming()) == null) no = "没有这个起名规则：" + p.naming();
            return no;
        }

        /** 自建或数据包打法的定义；预设打法读 PresetCatalog.styles，认不出为 null */
        public Styles.Style style(String ref) {
            return ref == null ? null : lookup.style(ref);
        }

        String styleProblem(String ref) {
            if (ref == null) return null;
            if (!PresetCatalog.known("style", ref) && lookup.custom(EntryStore.STYLES, ref) == null) return "没有这个打法：" + ref;
            var walk = Styles.walk(ref, this::style);
            return walk.problem() == null ? null : "打法不可用：" + walk.problem().message();
        }

        String proficiencyProblem(String ref) {
            return ref == null || proficiency(ref) != null ? null : "没有这个熟练度：" + ref;
        }

        /** preset: 只查内置（数据包同名规则不遮内置，同审计 #21）；不带前缀的先查数据包，再按旧写法查内置 */
        public NameRules.Rule rule(String ref) {
            if (ref == null) return NameRules.get(null);
            if (!ref.startsWith(PresetCatalog.PRESET) && PackDefs.rule(ref) instanceof com.google.gson.JsonObject pack) return NameRules.rule(ref, pack.getAsJsonObject("rule"));
            if (PresetCatalog.customNo(ref) == 0) return NameRules.rules().get(local(ref));
            var row = lookup.custom(EntryStore.RULES, ref);
            return row == null ? null : NameRules.rule(ref, row.getAsJsonObject("rule"));
        }

        /** 起名规则的 source（NameRules.CANON / MADE）：内置看 name_rules.json，数据包与自建看规则里写的 source（数据包的声明，照样显示） */
        public String ruleSource(String ref) {
            if (ref == null) return NameRules.MADE;
            if (!ref.startsWith(PresetCatalog.PRESET) && PackDefs.rule(ref) instanceof com.google.gson.JsonObject pack) return NameRules.source(pack.getAsJsonObject("rule"));
            if (PresetCatalog.customNo(ref) == 0) return NameRules.source(local(ref));
            var row = lookup.custom(EntryStore.RULES, ref);
            return NameRules.source(row == null ? null : row.getAsJsonObject("rule"));
        }

        public SkinCards.Look skin(String ref) {
            if (ref == null) return null;
            var row = PackDefs.skin(ref);
            if (row == null && PresetCatalog.customNo(ref) == 0) return SoloBots.skin(local(ref));
            if (row == null) row = lookup.custom(EntryStore.SKINS, ref);
            if (row == null) return null;
            if (row.has(PackDefs.PNG_SHA)) return new SkinCards.Look(io.github.noncontextual.playerecho.world.SignedSkins.REF + row.get(PackDefs.PNG_SHA).getAsString(), null, null);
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

    /** 解析的结果：上线（BotSpawning.enlist）要的一切 */
    public record Born(String name, UnitSpec spec, Origin origin, SkinCards.Look look) {
        /** Bot 的起名规则标着 wraith（NameRules.wraith）：身体 UUID 走 Wraith 的那一套（NullIds.freshWraith） */
        public boolean poolNamed() {
            var bot = entries(spec.placement().partition()).bot(spec.bot());
            return bot != null && NameRules.wraith(Ref.id(bot.namingRef()));
        }
    }

    static UnitSpec resolve(Player p, Entries entries, Predicate<String> taken, Predicate<String> worn, Difficulty.Preset difficulty) {
        String problem = entries.problem(p);
        if (problem != null) throw new IllegalArgumentException(problem);
        String name = p.nick() == null ? NameRules.fresh(taken, entries.rule(p.naming()), RNG) : p.nick();
        if (name == null || taken.test(name)) return null;
        var style = Styles.resolve(p.style(), RNG, entries::style);
        if (style == null) throw new IllegalArgumentException("打法不可用：" + p.style());
        var habits = new java.util.LinkedHashMap<String, Object>(style.habits());
        var levels = entries.proficiency(p.proficiency());
        habits.putAll(Proficiencies.custom(levels, new Proficiencies.Seat(p.tier(), difficulty), RNG));
        return new UnitSpec(style.root(), p.kit().draw(RNG), name, Placement.single(p.bot()), habits,
                style.prefs(), p.proficiency(), style.actions(), p.skinPool() ? null : p.skin().draw(RNG, worn),
                new UnitSpec.Modifiers(levels.all(), levels.skills()));
    }

    /** 一名兵出生时的习惯：根打法自带的层（UnitSpec.profile，PresetCatalog.profile）抽签后叠规格；saved = 补给托管存下的树，只换树不重抽 */
    public static io.github.noncontextual.playerecho.brain.assign.HabitDraw.Result resolveHabits(UnitSpec spec, java.util.UUID id, long epoch, com.google.gson.JsonObject saved) {
        if (saved != null) {
            var base = PresetCatalog.profile(spec.profile()).withHabits(saved.deepCopy());
            return UnitSpec.withPrefs(spec, new io.github.noncontextual.playerecho.brain.assign.HabitDraw.Result(base, java.util.Map.of(), java.util.Map.of()));
        }
        long seed = UnitSpec.seed(id, epoch);
        var habits = UnitSpec.withPrefs(spec, io.github.noncontextual.playerecho.brain.assign.UnitDraw.draw(io.github.noncontextual.playerecho.brain.data.ContentRegistry.get(),
                PresetCatalog.drawProfile(spec.profile()), io.github.noncontextual.playerecho.brain.core.DecisionRng.seeded(seed), seed, spec.habits()));
        spec.applyHabits(habits.profile());
        double view = habits.profile().dist("view.fov").sample(Rng.seeded(seed ^ 0xF0F0L));
        habits.profile().set("view.fov", view);
        return habits;
    }

    static UnitSpec preview(String ref) {
        var bot = PresetCatalog.bots().get(ref);
        var style = PresetCatalog.styles().get(bot.styleRef().id());
        var kit = io.github.noncontextual.playerecho.kits.PresetDefs.candidates("kit", bot.kit()).stream()
                .max(java.util.Comparator.comparingDouble(io.github.noncontextual.playerecho.kits.PresetDefs.Candidate::weight)).orElseThrow();
        return new UnitSpec(style.root(), PresetCatalog.id(kit.key().id()), bot.nick(), Placement.single(ref),
                style.habits(), style.prefs(), bot.proficiencyRef().id(), style.actions(), PresetCatalog.id(bot.previewSkin()), null);
    }

    static Map<String, Double> repin(UnitSpec spec, int tier) {
        var mods = spec.modifiers();
        if (mods == null) return null;
        return Proficiencies.pins(Proficiencies.tierOf(tier), mods);
    }

    static Born born(LeaderArmy army, UnitSpec spec, Origin origin) {
        return new Born(spec.name(), spec, origin == null ? army.birth() : origin, look(spec));
    }

    private static SkinCards.Look look(UnitSpec spec) {
        var look = spec.skin() == null ? SkinCards.Look.NONE
                : SoloBots.ACCOUNT.equals(spec.skin()) || SoloBots.ACCOUNT.equals(PresetCatalog.id(spec.skin())) ? account(spec.name())
                : skin(spec.placement().partition(), spec.skin());
        return look == null ? SkinCards.Look.NONE : SkinCards.get().forKit(look, spec.kit());
    }

    /** preset:account：名字在 skins.json（内置名字池、人物）穿预下载的皮，别的名字开服时向 Mojang 查（AccountSkins，组档案时穿上） */
    private static SkinCards.Look account(String name) {
        if (io.github.noncontextual.playerecho.kits.PlayerNames.encodable(name) && io.github.noncontextual.playerecho.world.SkinBundle.get().textures(name, null) == null)
            io.github.noncontextual.playerecho.world.AccountSkins.want(name);
        return SkinCards.get().person(name, null);
    }

    /**
     * 兵种皮肤池：身体 UUID 定下之后（BotSpawning.freeze）按它换成池里那一项，这是池唯一的一次选取（resolve 不抽，preset:account 选中才查 Mojang）；
     * 已有皮肤（命令或人物明写的）、Bot 的 skin 不是池都原样返回
     */
    public static Born poolSkin(Born born, java.util.UUID actor) {
        var spec = born.spec();
        if (spec.skin() != null) return born;
        var bot = spec.bot() == null ? null : entries(spec.placement().partition()).bot(spec.bot());
        String ref = bot == null ? null : BotEntries.poolPick(bot.skin(), actor);
        if (ref == null) return born;
        String id = ref.startsWith(PresetCatalog.PRESET) ? PresetCatalog.id(ref) : ref;
        var picked = new UnitSpec(spec.profile(), spec.kit(), spec.name(), spec.placement(), spec.habits(), spec.prefs(),
                spec.proficiency(), spec.actions(), id, spec.modifiers());
        return new Born(born.name(), picked, born.origin(), look(picked));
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
