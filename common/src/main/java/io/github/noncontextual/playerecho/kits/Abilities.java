package io.github.noncontextual.playerecho.kits;

import io.github.noncontextual.playerecho.brain.data.ContentRegistry;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 能力表（ontology §5）：资格只有信物、物品、成员授权三类来源；打法动作只决定什么时候用，召唤模板的技能是能力的自动化配方（§9.2）。
 * 各入口只问这里：信物开着没有（{@link Token#allows}）、阵营菜单里有没有（{@link #offered}）、军队给这名成员授权没有（{@link #memberAllows}）
 */
public final class Abilities {
    private Abilities() {}

    /** 资格来源 */
    public enum Source { NONE, TOKEN, ITEM, MEMBER }

    /** 使用时查哪支军队：信物所属、物品绑定的、不查 */
    public enum ArmyCheck { TOKEN, ITEM, NONE }

    /**
     * effect = 给人看的效果说明；configure = 编辑物品时要什么，use = 使用时要什么；member = 成员可经军队授权使用（时机由打法动作定），
     * cooldown / minRange / maxRange = 成员自动使用时的冷却与射程（tick、格）；轨道炮、狼炮 = 独立 Bot 自己放竿时的（boss/CannonRods，rc.4 Wemmbu 360、FlameFrags 800 tick）；都不用的为 0
     */
    public record Ability(String id, String label, String effect, Source configure, Source use, ArmyCheck army, boolean member,
                          int cooldown, double minRange, double maxRange) {}

    public static final String WITHER_CANNON = "witherCannon", NETHER_GATE = "netherGate", TNT_MINECART = "tntMinecart",
            MOB_ORBITAL = "mobOrbital", PEARL_ORBITAL = "pearlOrbital", HORN = "horn", ORBITAL_CANNON = "orbitalCannon", WOLF_CANNON = "wolfCannon";

    private static final List<Ability> ALL = List.of(
            new Ability(WITHER_CANNON, "凋零轨道炮", "首次锁定有效目标 2.5 分钟后才放；每波发数为面板模板的一半，会炸毁地狱门",
                    Source.NONE, Source.TOKEN, ArmyCheck.TOKEN, true, 3600, 12, 96),
            new Ability(NETHER_GATE, "地狱门", "开地狱门出兵或传送", Source.NONE, Source.TOKEN, ArmyCheck.TOKEN, false, 0, 0, 0),
            new Ability(TNT_MINECART, "TNT 矿车轰炸", "持有门批次时从门里放 TNT 矿车", Source.NONE, Source.TOKEN, ArmyCheck.TOKEN, false, 0, 0, 0),
            new Ability(MOB_ORBITAL, "生物轨道炮", "按怪物轨道炮的冷却与射程，对锁定的敌人头顶投放竿上设置的生物；放一次扣一根竿",
                    Source.TOKEN, Source.ITEM, ArmyCheck.NONE, true, 600, 10, 96),
            new Ability(PEARL_ORBITAL, "珍珠投送", "用绑定的竿把这支军队的批次送到落点", Source.TOKEN, Source.ITEM, ArmyCheck.ITEM, false, 0, 0, 0),
            new Ability(HORN, "号角", "吹响号角让这支军队的批次就位", Source.TOKEN, Source.ITEM, ArmyCheck.ITEM, false, 0, 0, 0),
            new Ability(ORBITAL_CANNON, "轨道炮", "手里的轨道炮竿", Source.NONE, Source.ITEM, ArmyCheck.NONE, false, 360, 0, 96),
            new Ability(WOLF_CANNON, "狼炮", "手里的狼炮竿", Source.NONE, Source.ITEM, ArmyCheck.NONE, false, 800, 0, 48));

    /** 随领袖的信物变的五项（军队文件 leaders[].abilities 可以只开其中几项）；其余同一支军队不分领袖 */
    public static final List<String> PER_LEADER = List.of(PEARL_ORBITAL, MOB_ORBITAL, TNT_MINECART, NETHER_GATE, HORN);

    /** 自建阵营可勾选的（存于召唤模板 settings.skills） */
    public static final List<String> SELECTABLE = List.of(WITHER_CANNON, TNT_MINECART, MOB_ORBITAL, ORBITAL_CANNON, WOLF_CANNON);

    /** 打法动作 → 它安排时机的能力（ontology §5.1）；动作不给资格 */
    public static final Map<String, List<String>> ACTIONS = Map.of("underscoreCannon", List.of(WITHER_CANNON, MOB_ORBITAL));

    /** 召唤模板技能 = 能力的自动化配方：配方 id → 要信物开着的能力（门技能不是配方，见 deploy/GateSkills） */
    private static final Map<String, String> RECIPES = recipes();

    private static Map<String, String> recipes() {
        var m = new java.util.LinkedHashMap<String, String>();
        for (String id : List.of("hornRaid", "hornReinforce")) m.put(id, HORN);
        for (String id : SELECTABLE) m.put(id, id);
        return java.util.Collections.unmodifiableMap(m);
    }

    public static List<Ability> all() { return ALL; }

    public static Ability byId(String id) {
        for (Ability a : ALL) if (a.id().equals(id)) return a;
        return null;
    }

    /** 这支军队用的能力参数：军队文件 abilityParams 写了的（cooldown / minRange / maxRange）盖默认（protocols_1217 §3） */
    public static Ability tuned(String faction, String id) {
        Ability a = byId(id);
        if (a == null || faction == null) return a;
        if (!(ContentRegistry.get().configuredFaction(faction).get("abilityParams") instanceof com.google.gson.JsonObject all)
                || !(all.get(id) instanceof com.google.gson.JsonObject p)) return a;
        return new Ability(a.id(), a.label(), a.effect(), a.configure(), a.use(), a.army(), a.member(),
                p.has("cooldown") ? p.get("cooldown").getAsInt() : a.cooldown(),
                p.has("minRange") ? p.get("minRange").getAsDouble() : a.minRange(),
                p.has("maxRange") ? p.get("maxRange").getAsDouble() : a.maxRange());
    }

    public static String label(String id) {
        Ability a = byId(id);
        return a == null ? id : a.label();
    }

    public static boolean recipe(String id) { return RECIPES.containsKey(id); }

    /** 配方要信物开着的能力；配方 id 本身就是能力 id 的（凋零炮、TNT……）才在冷却入口拦，门与号角配方各自在执行处查 */
    public static String recipeAbility(String id) { return RECIPES.get(id); }

    /** 信物此刻开着的能力与事件规则 id（ontology §1.2 有效信物）；faction = 军队 id，leaderLabel 只用于拒绝提示 */
    public record Token(String faction, String leaderLabel, Set<String> open) {
        public Token { open = Set.copyOf(open); }

        public boolean allows(String id) { return open.contains(id); }

        /** 没开时给领袖看的一行；开着为 null。号角不分时期：阵营菜单里有就算 */
        public String refusal(String id) {
            if (HORN.equals(id)) return offered(faction, HORN) ? null : "这支军队没有号角";
            return allows(id) ? null : leaderLabel + " 的信物：没有 " + label(id);
        }
    }

    /** 自建 / 召唤模板指定的信物能力（旧 representedArmy）：source = 代表的阵营，preset = 那支军队的领袖 id，selected = 自建阵营勾选的 */
    public record Grant(String source, String preset, Set<String> selected) {
        public Grant { selected = Set.copyOf(selected); }

        public boolean allows(String id) {
            if (FactionDefs.customArmy(source)) return SELECTABLE.contains(id) && selected.contains(id);
            if (TNT_MINECART.equals(id) || MOB_ORBITAL.equals(id)) return FactionDefs.leader(source, preset).features().contains(id);
            return factionAbilities(source).contains(id);
        }
    }

    /** 这位领袖发的信物 */
    public static Token token(FactionDefs.Leader leader) {
        return token(leader.faction(), leader, null);
    }

    /** 军队 faction 用领袖 leader 的信物；grant 不为 null 时按它开凋零炮、TNT、生物轨道炮等，地狱门 / 珍珠 / 号角仍随本军领袖 */
    public static Token token(String faction, FactionDefs.Leader leader, Grant grant) {
        Set<String> open;
        if (grant == null) open = new LinkedHashSet<>(leader.opens());
        else {
            open = new LinkedHashSet<>(leader.features());
            open.remove(TNT_MINECART);
            open.remove(MOB_ORBITAL);
            Set<String> candidates = new LinkedHashSet<>(SELECTABLE);
            for (String id : ContentRegistry.get().factionIds()) candidates.addAll(factionAbilities(id));
            for (String id : candidates) if ((!PER_LEADER.contains(id) || TNT_MINECART.equals(id) || MOB_ORBITAL.equals(id)) && grant.allows(id)) open.add(id);
        }
        return new Token(faction, leader.label(), open);
    }

    /** 不随领袖变的那几项：军队文件 abilities 里 PER_LEADER 以外的，加 events；个人军与从属军 = 各军队的并集 */
    public static List<String> factionAbilities(String faction) {
        if (FactionDefs.devArmy(faction)) {
            Set<String> all = new LinkedHashSet<>();
            for (String id : ContentRegistry.get().factionIds()) all.addAll(armyWide(id));
            return List.copyOf(all);
        }
        return armyWide(faction);
    }

    private static List<String> armyWide(String faction) {
        var army = FactionDefs.content(faction);
        Set<String> out = new LinkedHashSet<>();
        for (String id : FactionDefs.strings(army, "abilities")) if (!PER_LEADER.contains(id)) out.add(id);
        out.addAll(FactionDefs.strings(army, "events"));
        return List.copyOf(out);
    }

    /**
     * 军队菜单里有没有这一项（面板出不出这一格）：随领袖变的看有没有哪位领袖的信物开着（隐身投送的军队没有地狱门），其余看军队 abilities / events
     */
    public static boolean offered(String faction, String id) {
        if (!PER_LEADER.contains(id)) return factionAbilities(faction).contains(id);
        if (FactionDefs.devArmy(faction)) return true;
        if (NETHER_GATE.equals(id) && FactionDefs.deployMode(faction) == FactionDefs.DeployMode.STEALTH) return false;
        for (String leader : FactionDefs.leaderIds(faction)) if (FactionDefs.leader(faction, leader).features().contains(id)) return true;
        return false;
    }

    /** 成员授权的存档键：能力 id + ":" + Bot 键 */
    public static String grantKey(String ability, String bot) {
        return ability + ":" + bot;
    }

    /** grantKey 的能力段；不是成员可用的能力为 null */
    public static String grantAbility(String key) {
        int at = key == null ? -1 : key.indexOf(':');
        Ability a = at < 0 ? null : byId(key.substring(0, at));
        return a == null || !a.member() ? null : a.id();
    }

    /** 成员 bot 此刻能不能用 ability：信物开着 + 军队授权了这名成员 */
    public static boolean memberAllows(Token token, Set<String> grants, String bot, String ability) {
        Ability a = byId(ability);
        return a != null && a.member() && bot != null && token.allows(ability) && grants.contains(grantKey(ability, bot));
    }
}
