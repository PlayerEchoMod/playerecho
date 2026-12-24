package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.unit.UnitSpec;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import java.util.List;
import java.util.Locale;

/**
 * 人物表（design/squad_templates.md §2.2）：有固定名、全服唯一、可以进模板人物位的单位。每行 = 规格（UnitSpec：id、固定名、习惯层、kit）、阵营、计数上限；
 * 生成一律走 BotSpawning.spawnPerson（NULL 兵、指挥官大脑）。具名角色往这里登记，模板、补兵、唯一性、界面都只认 id 与固定名
 */
public final class SquadPersons {
    public record Person(UnitSpec spec, String faction, int cap) {
        public String id() {
            return spec.placement().account();
        }

        public String name() {
            return spec.name();
        }

    }

    public static final List<Person> ALL = all();

    /**
     * 各军队文件领袖编制里有单人队编号的人物 Bot（FactionDefs.persons；NULL 的 slicee / underscore 也在这里，作者 11-20）。
     * 阵营只在 ContentRegistry 已加载的里面找（同命令树与首领 kit 的枚举）；unstable_kits_1223
     */
    private static List<Person> all() {
        List<Person> out = new java.util.ArrayList<>();
        for (String faction : io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().factionIds())
            for (FactionDefs.PersonDef d : FactionDefs.persons(faction)) {
                if (out.stream().anyMatch(p -> p.faction().equals(faction) && (p.id().equals(d.id()) || p.name().equalsIgnoreCase(d.name())))) continue;
                String ref = d.bot();
                UnitSpec spec = Players.preview(ref).at(io.github.noncontextual.playerecho.unit.Placement.of(ref, null, null, false, false,
                        new io.github.noncontextual.playerecho.unit.Placement.Seat(false, false, d.id(), null), false));
                out.add(new Person(spec, faction, NullArmy.MAX_FIGHTERS));
            }
        return List.copyOf(out);
    }

    private SquadPersons() {}

    public static Person byId(String faction, String id) {
        for (Person p : ALL) if (p.faction().equals(faction) && p.id().equals(id)) return p;
        return null;
    }

    public static Person byId(String id) {
        for (Person p : ALL) if (p.id().equals(id)) return p;
        return null;
    }

    /** 名字是人物表里某行的固定名（不分大小写）→ 那一行；否则 null（判定规则 §2.2） */
    public static Person byName(String name) {
        for (Person p : ALL) if (p.name().equalsIgnoreCase(name)) return p;
        return null;
    }

    /** 任何个体卡的固定名（人物表、外援与导入人物、首领 kit 的那名玩家；不分大小写）：随机名不得与它相同（generation_1206 §1.1 硬约束，G1.3） */
    public static boolean fixedName(String name) {
        return name != null && FixedNames.ALL.contains(name.toLowerCase(Locale.ROOT));
    }

    private static final class FixedNames {
        static final java.util.Set<String> ALL = build();

        private static java.util.Set<String> build() {
            java.util.Set<String> out = new java.util.HashSet<>();
            for (Person p : SquadPersons.ALL) if (p.name() != null) out.add(p.name().toLowerCase(Locale.ROOT));
            for (var b : PresetCatalog.bots().values()) if (b.nick() != null) out.add(b.nick().toLowerCase(Locale.ROOT));
            return java.util.Set.copyOf(out);
        }
    }

    public static List<Person> of(String faction) {
        return ALL.stream().filter(p -> p.faction().equals(faction)).toList();
    }
}
