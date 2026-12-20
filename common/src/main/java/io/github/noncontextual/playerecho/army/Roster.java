package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.kits.FactionDefs;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;

/** 面板上这支军队能出的兵种池家族：此刻领袖编制里有的（unrestricted = 个人军带着自己的信物，全出） */
public record Roster(String faction, FactionDefs.Leader preset, boolean unrestricted) {
    public static Roster of(LeaderArmy army, ServerPlayer viewer) {
        return forViewer(army, viewer == null ? null : viewer.getUUID(),
                viewer != null && FactionDefs.personalArmy(army.faction) && Tokens.carries(viewer, army.faction));
    }

    static Roster forViewer(LeaderArmy army, java.util.UUID viewer, boolean carries) {
        return new Roster(army.faction, army.preset(), carries && viewer != null && FactionDefs.personalOwner(army.faction, viewer));
    }

    /** 面板上的一格兵种：index = 家族在池表里的序号（格子位置、池号 = POOL_BASE + index），bot = 这支军队此刻生成的那位 */
    public record Kind(int index, String family, String bot, String label, boolean wraith) {
        public String key() { return family.substring(family.indexOf('_') + 1); }
    }

    /** 池表顺序的家族（troop:null_soldier……） */
    public List<String> families() {
        var troops = preset.troops().stream().map(Squad::family).toList();
        return Squad.families(faction).stream().filter(f -> unrestricted || troops.contains(f)).toList();
    }

    public List<Kind> kinds() {
        var all = Squad.families(faction);
        return families().stream().map(f -> kind(faction, all.indexOf(f), bot(f))).toList();
    }

    /** 军队池表里全部家族（不看领袖），bot 为此刻领袖编制里那位或家族代表 */
    public static List<Kind> all(String faction) {
        var army = LeaderArmy.byId(faction);
        var preset = army == null ? FactionDefs.leader(faction, null) : army.preset();
        var roster = new Roster(faction, preset, true);
        return roster.kinds();
    }

    /** NULL 的士兵 / 将军 / 指挥官 / Wraith 那一格（rc.4 生成面板与命令写死的四个），key 是家族去掉 troop:&lt;军队&gt;_ */
    public static Kind of(String faction, String key) {
        for (var k : all(faction)) if (k.key().equals(key)) return k;
        return null;
    }

    private static Kind kind(String faction, int index, String bot) {
        String family = Squad.family(bot);
        return new Kind(index, family, bot, Squad.familyLabel(family), Squad.wraithPool(faction, Squad.POOL_BASE + index));
    }

    /** 家族在这支军队此刻要生成的 Bot：领袖编制里这个家族的那一位，没有用家族的代表 Bot */
    public String bot(String family) {
        for (String bot : preset.troops()) if (family.equals(Squad.family(bot))) return bot;
        return Squad.familyBot(family);
    }

    /** 兵种池的默认搭路方块：池里那种兵的打法写的 pathBlock（ontology §1.3）；没写为 null */
    public static String pathBlock(LeaderArmy army, int n) {
        var info = Squad.isPool(n) ? Squad.poolInfo(army.faction, n) : null;
        if (info == null || info.family() == null) return null;
        var bot = PresetCatalog.bots().get(new Roster(army.faction, army.preset(), true).bot(info.family()));
        return bot == null ? null : PresetCatalog.pathBlock(bot.styleRef().id());
    }
}
