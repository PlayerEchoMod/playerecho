package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.kits.Abilities;

import java.util.ArrayList;
import java.util.List;

/**
 * 军队对成员的能力授权（ontology §5、§5.1）：可授权的项 = 打法带时机动作的内置 Bot × 动作安排的能力，只列信物开着的；
 * 开关存在 LeaderArmy.grants（缺省全关），面板与命令 army set roleskill 共用
 */
public final class MemberGrants {
    private MemberGrants() {}

    public record Option(String key, String ability, String bot, String botName) {
        public String label() { return botName + " · " + Abilities.label(ability); }
    }

    private record Timed(String bot, String name, List<String> abilities) {}

    private static List<Timed> timed() {
        List<Timed> out = new ArrayList<>();
        PresetCatalog.bots().forEach((ref, bot) -> {
            List<String> abilities = new ArrayList<>();
            for (String action : Players.preview(ref).actions())
                for (String a : Abilities.ACTIONS.getOrDefault(action, List.of())) if (!abilities.contains(a)) abilities.add(a);
            if (!abilities.isEmpty()) out.add(new Timed(ref, bot.nick() != null ? bot.nick() : bot.name(), List.copyOf(abilities)));
        });
        return out;
    }

    public static List<Option> of(LeaderArmy army) {
        var token = army.token();
        List<Option> out = new ArrayList<>();
        for (Timed t : timed()) for (String a : t.abilities())
            if (token.allows(a)) out.add(new Option(Abilities.grantKey(a, t.bot()), a, t.bot(), t.name()));
        return out;
    }

    /** 命令里写的项：现行键（能力:Bot 键），或 rc.4 的「人物 id:能力」（命令照认；存档里的由 migrate 改写）；认不出为 null */
    public static String key(String written) {
        if (written == null) return null;
        if (Abilities.grantAbility(written) != null) return written;
        int at = written.indexOf(':');
        if (at <= 0) return null;
        String person = written.substring(0, at), ability = written.substring(at + 1);
        if (Abilities.byId(ability) == null || !Abilities.byId(ability).member()) return null;
        for (String f : io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().factionIds())
            for (var d : io.github.noncontextual.playerecho.kits.FactionDefs.persons(f))
                if (d.id().equals(person)) return Abilities.grantKey(ability, d.bot());
        return null;
    }

    /** 所有军队可能出现的项（命令补全） */
    public static List<String> allKeys() {
        List<String> out = new ArrayList<>();
        for (Timed t : timed()) for (String a : t.abilities()) out.add(Abilities.grantKey(a, t.bot()));
        return out;
    }
}
