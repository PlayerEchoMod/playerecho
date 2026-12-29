package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.data.JsonReq;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.weapons.MobOrbital;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static io.github.noncontextual.playerecho.platform.CommandBuilders.argument;
import static io.github.noncontextual.playerecho.platform.CommandBuilders.literal;

/**
 * JamatoP boss 第一版（docs/design/boss_jamatop_1116.md，作者 11-15「明天早上让我玩到 jamatop 就行」）：boss = 一名假人首领，占的就是 NULL 军
 *（作者 11-15 夜「只能有一个，看先后」：一张地图只有一支 NULL 军，信物 = NULL 信物；有人带着时不能召唤，他带着时别人领不了），带着期间时期 jamato，规则与玩家首领相同。boss 本人是这支军队的一名兵（人物路径、士兵大脑、kit leader:JamatoP），
 * 同时带着这支军队的信物当首领：信物扫描与信物触发对他不按「带兵标记的假人当不了首领」排除（isBoss）。信物是他最后一条命（作者 11-15：
 * 普通图腾先用完，信物才进副手）：兵的大脑照旧不碰信物，副手由这里秒换（refill：普通图腾先、信物最后）；弹掉 = 全军（含他）坠虚空。他死了信物不掉（dropTokens 跳过、直接清掉）。
 * 登场：召唤点前 front 格开一座自动门，boss 待命后从门里走出来；再开一批自动门出 entrance 的兵；之后每 tick 推进 AutoSkills（同自动化模式）与「作战欲望」。
 * 运行状态不落盘：重开服后 boss 不在，用 remove 收场。-Dplayerecho.boss=false：命令拒绝
 */
public final class JamatoBoss {
    /** boss 本人进的编队（1–26 与池留给兵）：命令只给他一人下（驻扎 / 攻击），兵照默认跟随首领 = 跟随他 */

    private JamatoBoss() {}
    static final String ERA = "jamato";

    public static boolean enabled() {
        return !"false".equals(SwitchRegistry.property("playerecho.boss"));
    }

    // ---------------- 数据（bosses/jamatop.json） ----------------

    /** 一行配方（AutoSkills）：ability = 能力 id（AutoSkills.ABILITIES），其余是这个能力读的数字 */
    public record Recipe(JsonObject o, JsonObject defaults) {
        public String ability() {
            return JsonReq.stringOr(o, "ability", "");
        }

        public double required(String key) {
            return JsonReq.required(o, defaults, key);
        }

        public double num(String key, double def) {
            return JsonReq.numberOr(o, key, def);
        }
    }

    /** faction_templates §统一自动化 1：模板技能行 → 配方（默认值同 jamatop 的 recipe + abilities 表）；所有首领共用 */
    static Recipe recipe(FactionTemplate.Skill skill) {
        JsonObject recipe = defaults().getAsJsonObject("recipe").deepCopy();
        JsonObject ability = JsonReq.object(defaults().getAsJsonObject("abilities"), skill.id());
        if (ability != null) ability.entrySet().forEach(field -> recipe.add(field.getKey(), field.getValue()));
        JsonObject row = skill.settings().deepCopy();
        if (!row.has("ability")) row.addProperty("ability", skill.id()); // UNIFY1211：只写名字的技能行
        return new Recipe(row, recipe);
    }

    record Effect(String id, int amplifier) {}

    public record Data(Recipe top, String name, String army, double front, double walkOut, List<Effect> effects, Recipe entry,
                       double desireDy, int every, int rest, double targetRadius, List<Recipe> recipes,
                double scaleCount, double scaleCooldown, double minCooldown) {
        /** 同一套节奏参数，换一张技能表（各首领模板自己的技能行） */
        Data withRecipes(List<Recipe> rows) {
            return new Data(top, name, army, front, walkOut, effects, entry, desireDy, every, rest, targetRadius, rows, scaleCount, scaleCooldown, minCooldown);
        }

        /** 冷却 × 1 / (1 + scaleCooldown (n − 1))，不短于 minCooldown 倍 */
        public double cooldownFactor(int n) {
            return Math.max(minCooldown, 1 / (1 + scaleCooldown * Math.max(0, n - 1)));
        }
    }

    private static final class Defaults {
        static final JsonObject JSON = JsonReq.resource("/fakesoldiers/boss_defaults.json");
    }

    static JsonObject defaults() {
        return Defaults.JSON;
    }

    private static Data data;

    public static synchronized Data data() {
        if (data == null) data = read();
        return data;
    }

    private static Data read() {
        FactionTemplate template = FactionTemplateLoader.builtin("jamatop");
        BossSummons.Spec spec = template == null ? null : BossSummons.spec("jamatop");
        JsonObject o = template == null ? new JsonObject() : template.settings();
        JsonObject builtIn = defaults().getAsJsonObject("jamatop");
        Recipe top = new Recipe(o, builtIn.getAsJsonObject("top"));
        List<Effect> effects = new ArrayList<>();
        if (o.get("effects") instanceof JsonArray a) for (JsonElement e : a)
            if (e instanceof JsonObject eo && eo.has("id")) effects.add(new Effect(eo.get("id").getAsString(), eo.has("amplifier") ? eo.get("amplifier").getAsInt() : 0));
        Recipe en = new Recipe(spec == null ? null : spec.squad().entrance().settings(), builtIn.getAsJsonObject("entrance"));
        Recipe desire = new Recipe(JsonReq.object(o, "desire"), builtIn.getAsJsonObject("desire"));
        Recipe scaling = new Recipe(JsonReq.object(o, "scaling"), builtIn.getAsJsonObject("scaling"));
        List<Recipe> recipes = new ArrayList<>();
        if (spec != null) for (var skill : spec.squad().skills()) recipes.add(recipe(skill));
        else ModLog.dataFailure(FactionTemplateLoader.file("jamatop"), new IllegalStateException("JamatoP template missing"));
        var lead = spec == null ? new JsonObject() : spec.squad().arrival(spec.squad().commander()).settings();
        return new Data(top, spec == null ? null : spec.leaderName(), spec == null ? null : spec.army(),
                JsonReq.required(lead, top.defaults(), "front"), JsonReq.required(lead, top.defaults(), "walkOut"),
                List.copyOf(effects), en,
                desire.required("dy"), Math.max(1, (int) top.required("every")), (int) top.required("rest"), top.required("targetRadius"),
                List.copyOf(recipes), scaling.required("count"), scaling.required("cooldown"), scaling.required("minCooldown"));
    }

    public static int gateHeightWindow(int fallback) {
        return (int) data().top().num("gateDy", fallback);
    }

    // ---------------- 运行状态 ----------------

    /** STAGE = 他和全部预备队先在待命平台上生成、上线（作者 11-17「jamatop 和所有小兵都生成完了，再开 boss 门再走出来，再开小兵门，再走出来」） */
    public enum Phase { STAGE, BOSS_GATE, TROOPS, FIGHT, OVER }

    public static final class Boss extends BossSummons.Instance {
        public final java.util.ArrayDeque<BotSpawning.Birth> reserve = stagedReserve;
        public int reserveTotal, troopGates;
        public int outAt = -1, troopsAt = -1;
        public final UUID player;
        final java.util.Map<Integer, Boolean> recall = new java.util.HashMap<>();
        final java.util.Set<String> hostileArmies = new java.util.HashSet<>();

        Boss(BossSummons.Spec spec, LeaderArmy army, ServerLevel world, BlockPos anchor, BlockPos gate, UnitOrders.Pt out,
             float face, String prevEra, UUID target, UUID summoner, int now) {
            super(spec, army, world, anchor, gate, out, face, prevEra, target, summoner, Phase.STAGE, now);
            player = summoner;
        }
    }

    public static boolean hasHostileArmies() {
        Boss b = BossSummons.jamato();
        return b != null && !b.over() && !b.hostileArmies.isEmpty() || BossSummons.hasHostileArmies();
    }

    public static boolean hostileArmy(LeaderArmy army, String other) {
        if (army == null || other == null || army.faction.equals(other)) return false;
        if (BossSummons.hostileArmy(army, other)) return true;
        Boss b = BossSummons.jamato();
        if (b == null || b.over() || b.army != army || !b.hostileArmies.contains(other)) return false;
        LeaderArmy opponent = LeaderArmy.byId(other);
        if (opponent == null || opponent.leader == null) return false;
        var server = b.world.getServer();
        return army.primaryPick.legalPlayerTarget(server, server.getPlayerList().getPlayer(opponent.leader));
    }

    public static UUID lockFor(BotUnit u, ServerPlayer p) {
        return u.lockedOn = BossSummons.lockFor(u, p);
    }

    static void releaseCurrent(Boss b) {
        Squad sq = b.army.squads[b.squad];
        if (b.attacking && sq.state.temp() != null && sq.state.temp().target().equals(b.driver.current)) {
            b.army.revert(b.world.getServer(), sq);
            b.attacking = false;
        }
        b.driver.track(null);
    }
    /** JamatoP 的模板走自己的配方表（AutoSkills），不走模板首领技能 */
    static boolean isTemplate(FactionTemplate template) { return "jamatop".equals(template.id()); }

    /** boss 军队的有效信物 */
    public static boolean bossToken(ItemStack s) {
        return !s.isEmpty() && BossSummons.isBossArmy(Tokens.validArmy(s));
    }

    /**
     * 秒换图腾（作者 11-15「boss 最好秒换图腾，我怕他换不出来直接死了」；boss 的例外：不走大脑的按键 / 开背包，直接写副手）：
     * 副手放身上排第一的图腾——普通图腾先，信物最后（作者「普通图腾先用完，信物才进副手」）。三处调：原版判不死图腾之前（LivingEntityMixin，
     * 挨致命一击的那一下副手里一定是下一枚）、图腾刚弹掉之后、boss 每 tick 一次（大脑把副手换成盾时换回来）。只对 boss 一人：37 格比较
     */
    public static void popped(ServerPlayer p, ItemStack used) {
        if (!bossToken(used)) BossSummons.ordinaryTotemPopped(p);
    }

    static void prepare(Boss b) {
        for (int n : AutoSkills.pools(b.army)) {
            b.recall.put(n, b.army.squads[n].totemRecall);
            b.army.squads[n].totemRecall = true;
        }
    }

    static void restore(Boss b) {
        for (var entry : b.recall.entrySet()) b.army.squads[entry.getKey()].totemRecall = entry.getValue();
    }

    static void refresh(MinecraftServer server, Boss b, ServerPlayer p, int now) {
        Data data = data();
        if (b.driver.target != null && !b.army.primaryPick.legalPlayerTarget(server, server.getPlayerList().getPlayer(b.driver.target)))
            BossSummons.targetGone(b.driver.target);
        if (p != null && now % 20 == 0) buffs(p, data);
        if (now % data.every() == 0) enemies(server, b);
        if (p == null) return;
        b.driver.group.removeIf(id -> {
            var q = server.getPlayerList().getPlayer(id);
            return q == p || !b.army.primaryPick.legalPlayerTarget(server, q) || !WorldScope.same(q, p);
        });
        if (b.driver.current != null) {
            var current = server.getPlayerList().getPlayer(b.driver.current);
            if (!b.army.primaryPick.legalPlayerTarget(server, current) || !WorldScope.same(current, p)) releaseCurrent(b);
        }
    }

    static void skills(MinecraftServer server, Boss b, ServerPlayer p, int now) {
        if (!b.privateArmy() && !p.getUUID().equals(b.army.leader)) return;
        AutoSkills.step(server, b.driver, p);
        if (!b.friendly() && b.spec.squad().after() == FactionTemplate.After.ATTACK && now % data().every() == 0)
            desire(server, b, p, data(), now);
    }

    private static void buffs(ServerPlayer p, Data d) {
        for (Effect e : d.effects()) {
            var entry = MobOrbital.effect(e.id());
            if (entry.isEmpty()) continue;
            MobEffectInstance cur = p.getEffect(entry.get());
            if (cur != null && cur.getAmplifier() >= e.amplifier() && cur.isInfiniteDuration()) continue;
            p.addEffect(new MobEffectInstance(entry.get(), MobEffectInstance.INFINITE_DURATION, e.amplifier(), false, true));
        }
    }

    /**
     * 对立军队的普通敌对只在这场战斗中生效。玩家与 Bot 按当前资格直接判断，持久敌人表留给领袖设置。
     */
    private static void enemies(MinecraftServer server, Boss b) {
        b.hostileArmies.clear();
        for (LeaderArmy a : LeaderArmy.all()) {
            if (a == b.army || a.leader == null) continue;
            ServerPlayer l = server.getPlayerList().getPlayer(a.leader);
            if (b.army.primaryPick.legalPlayerTarget(server, l)) b.hostileArmies.add(a.faction);
        }
    }

    /**
     * 亲自上（作者 11-19「JamatoP 本人也一直追」，推翻 11-15「敌人离得远/飞作战欲望不强，主要靠技能」的 reach / 高差 / 滑翔三条）：有当前目标就他那一队攻击它，
     * 技能照放；没有目标时撤掉攻击、就地驻扎。只在变的时候下命令，不每次升序号
     */
    private static void desire(MinecraftServer server, Boss b, ServerPlayer p, Data d, int now) {
        Squad sq = b.army.squads[b.squad];
        ServerPlayer t = b.driver.current == null ? null : server.getPlayerList().getPlayer(b.driver.current);
        boolean want = t != null && t.isAlive() && WorldScope.same(t, p);
        UnitOrders.Temp temp = sq.state.temp();
        if (want) {
            if (temp == null || !temp.target().equals(t.getUUID())) b.army.attack(List.of(sq), t, now, false);
            b.attacking = true;
            return;
        }
        if (!b.attacking) return;
        b.attacking = false;
        if (temp != null) b.army.revert(server, sq);
        sq.set(new UnitOrders.State(sq.state.stance(), new UnitOrders.Order("hold", UnitOrders.Pt.at(p, p.getYRot()), null, b.army.id()), null));
    }

    // ---------------- 命令 ----------------

    static java.util.Map<String, String> bosses() {
        var names = new java.util.LinkedHashMap<String, String>();
        for (var template : FactionTemplateLoader.builtins()) {
            if (io.github.noncontextual.playerecho.kits.KitIds.summonBot(template.name()) == null)
                names.put(template.name(), template.id());
        }
        return names;
    }

    /**
     * 能召唤的东西（作者 11-15「加一个动词……便于以后陌生人与怪胎召唤」）：summon 后面的名字 → 一种。现在只有 bosses/*.json 的 boss；
     * 以后的陌生人 / 怪胎（kits/index.json 里 category 为 stranger / freak 的 kit，如 fac:JamatoP，按 name / head 认）在 kinds() 里加一行即可，命令不用改
     */
    public interface Summonable {
        public String name();
        public String id();

        /** 召唤；返回给人看的一行和成没成 */
        default boolean summon(CommandSourceStack src, Vec3 at, ServerPlayer target, Consumer<String> reply) {
            return summon(src, at, target, false, reply);
        }

        boolean summon(CommandSourceStack src, Vec3 at, ServerPlayer target, boolean fresh, Consumer<String> reply);

        public int remove(CommandSourceStack src, java.util.function.Consumer<String> reply);
    }

    record BossKind(String name, String id) implements Summonable {
        public boolean summon(CommandSourceStack src, Vec3 at, ServerPlayer target, boolean fresh, Consumer<String> reply) {
            if (BossSummons.spec(id) != null) return BossSummons.summon(id, src, at, target, fresh, reply);
            reply.accept("Boss " + name + " 暂不可用");
            return false;
        }

        public int remove(CommandSourceStack src, java.util.function.Consumer<String> reply) {
            if (BossSummons.spec(id) != null) {
                int n = BossSummons.remove(id, src.getServer());
                reply.accept(name + " 已撤下，送走 " + n + " 名");
                return n;
            }
            return 0;
        }
    }

    /** rc.4 army = none 的召唤名：改为独立生成的 Bot（protocols_1217 §7，KitIds.summonBot），命令名保留为别名；召唤出来的是敌人，带 ffa */
    private record BotKind(String name, String id) implements Summonable {
        public boolean summon(CommandSourceStack src, Vec3 at, ServerPlayer target, boolean fresh, Consumer<String> reply) {
            String bad = io.github.noncontextual.playerecho.army.SoloBots.spawn(src, name,
                    new io.github.noncontextual.playerecho.army.SoloBots.Options(at, null, null, null, id, null, 0, null, null, true));
            reply.accept(bad == null ? name + " 已生成（独立 Bot " + id + "）" : bad);
            return bad == null;
        }

        public int remove(CommandSourceStack src, java.util.function.Consumer<String> reply) {
            if (io.github.noncontextual.playerecho.army.BotProfiles.online(src.getServer(), name) == null) {
                reply.accept(name + " 不在场");
                return 0;
            }
            io.github.noncontextual.playerecho.army.SoloBots.kill(src.getServer(), name);
            reply.accept(name + " 已送走");
            return 1;
        }

        static List<BotKind> all() {
            var out = new ArrayList<BotKind>();
            for (String key : io.github.noncontextual.playerecho.kits.KitIds.summonBotNames()) {
                String ref = io.github.noncontextual.playerecho.kits.KitIds.summonBot(key);
                var bot = io.github.noncontextual.playerecho.army.PresetCatalog.bots().get(ref);
                if (bot != null && out.stream().noneMatch(k -> k.id().equals(ref))) out.add(new BotKind(bot.name(), ref));
            }
            return out;
        }
    }

    /** 全部能召唤的（补全与查找用）；hook：陌生人 / 怪胎接在这里 */
    public static List<Summonable> kinds() {
        List<Summonable> out = new ArrayList<>();
        for (var e : bosses().entrySet()) out.add(new BossKind(e.getKey(), e.getValue()));
        out.addAll(BotKind.all());
        return out;
    }

    /** 补全只列每个召唤对象的一个名字：领袖取完整 ID（SpokeIsHere，简称 Spoke 在别名里），独立 Bot 取 Bot 名；别名照样能敲 */
    static List<String> summonNames() {
        return kinds().stream().map(Summonable::name).distinct().toList();
    }

    /** 名字不分大小写（含别名，如 Law -> LettuceK）；没有为 null */
    public static Summonable resolve(String name) {
        List<Summonable> all = kinds();
        for (Summonable k : all) if (k.name().equalsIgnoreCase(name)) return k;
        String aliasId = BossSummons.resolveAlias(name, bosses());
        if (aliasId != null) for (Summonable k : all) if (k instanceof BossKind bk && bk.id().equals(aliasId)) return k;
        String bot = io.github.noncontextual.playerecho.kits.KitIds.summonBot(name);
        if (bot != null) for (Summonable k : all) if (k instanceof BotKind bk && bk.id().equals(bot)) return k;
        return null;
    }

    /** /pecho summon &lt;名字&gt; [at &lt;x y z&gt;] [target &lt;玩家&gt;]（两段前后都行）、/pecho summon &lt;名字&gt; remove */
    public static LiteralArgumentBuilder<CommandSourceStack> summonNode(Consumer<ServerPlayer> openPanel) {
        var name = argument("name", com.mojang.brigadier.arguments.StringArgumentType.word())
                .suggests((c, b) -> net.minecraft.commands.SharedSuggestionProvider.suggest(summonNames(), b))
                .executes(c -> summonCmd(c, null, null))
                .then(literal("target").then(argument("player", EntityArgument.player())
                        .executes(c -> summonCmd(c, null, EntityArgument.getPlayer(c, "player")))
                        .then(literal("at").then(argument("pos", Vec3Argument.vec3())
                                .executes(c -> summonCmd(c, Vec3Argument.getVec3(c, "pos"), EntityArgument.getPlayer(c, "player")))))))
                .then(literal("at").then(argument("pos", Vec3Argument.vec3()).executes(c -> summonCmd(c, Vec3Argument.getVec3(c, "pos"), null))
                        .then(literal("target").then(argument("player", EntityArgument.player())
                                .executes(c -> summonCmd(c, Vec3Argument.getVec3(c, "pos"), EntityArgument.getPlayer(c, "player")))))))
                .then(literal("fresh").executes(c -> summonCmd(c, null, null, true)))
                .then(literal("remove").executes(c -> {
                    Summonable k = kind(c);
                    return k == null ? 0 : k.remove(c.getSource(), m -> c.getSource().sendSuccess(() -> Component.literal("[PlayerEcho] " + m), true));
                }));
        return literal("summon")
                .executes(c -> {
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    openPanel.accept(p);
                    return 1;
                })
                .then(name);
    }

    private static Summonable kind(CommandContext<CommandSourceStack> c) {
        String n = com.mojang.brigadier.arguments.StringArgumentType.getString(c, "name");
        Summonable k = resolve(n);
        if (k == null) c.getSource().sendFailure(Component.literal("[PlayerEcho] 没有叫 " + n + " 的可召唤对象（可用：" + String.join(" ", summonNames()) + "）"));
        return k;
    }

    private static int summonCmd(CommandContext<CommandSourceStack> c, Vec3 pos, ServerPlayer target) {
        return summonCmd(c, pos, target, false);
    }

    private static int summonCmd(CommandContext<CommandSourceStack> c, Vec3 pos, ServerPlayer target, boolean fresh) {
        Summonable k = kind(c);
        if (k == null) return 0;
        CommandSourceStack src = c.getSource();
        String[] said = {""};
        boolean ok = k.summon(src, pos != null ? pos : src.getPosition(), target, fresh, m -> said[0] = m);
        if (ok) src.sendSuccess(() -> Component.literal("[PlayerEcho] " + said[0]), true);
        else src.sendFailure(Component.literal("[PlayerEcho] " + said[0]));
        return ok ? 1 : 0;
    }
}
