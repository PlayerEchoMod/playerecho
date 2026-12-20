package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.platform.CommandBuilders;
import io.github.noncontextual.playerecho.platform.CommandResult;
import io.github.noncontextual.playerecho.world.BlockPreference;
import io.github.noncontextual.playerecho.world.SettingKey;
import io.github.noncontextual.playerecho.world.WorldState;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/** 军队设置命令：自动化、职能技能、地形、目标类别 */
public final class SettingCommands {
    private SettingCommands() {}

    public static final List<String> GATE_KEYS = SettingKey.commands(SettingKey.Group.GATE);
    public static final List<String> ARMY_KEYS = SettingKey.commands(SettingKey.Group.ARMY, SettingKey.Group.SQUAD);
    static CommandResult settings(LeaderDispatcher.Issuer is, List<String> args, boolean army, LeaderArmy of) {
        // 生成数量按兵种键、人物按 id 也收（别的阵营的兵种和人物没有 NULL 那几个专用的键；design/army_model.md §4.5）
        boolean unit = army && args.size() == 2 && (StagedBots.troopBot(of.faction, args.get(0)) != null || SquadPersons.byId(args.get(0)) != null);
        if (args.size() != 2 || !unit && !(army ? ARMY_KEYS : GATE_KEYS).contains(args.get(0)))
            return CommandResult.no(LeaderCommands.configUse("<" + String.join("|", (army ? SettingKey.of(SettingKey.Group.ARMY, SettingKey.Group.SQUAD) : SettingKey.of(SettingKey.Group.GATE)).stream().map(SettingKey::config).toList()) + ">", "<值>"));
        if (is.player() == null && !args.get(0).equals("formation")) return CommandResult.no("打击设置是每名玩家的设置，要在游戏里执行");
        String before = (is.player() == null ? "" : StrikeStore.toJson(NullStrike.settings(is.player(), of)).toString()) + NullArmy.formation;
        String m = ArmyGates.set(is.player(), of, args.get(0), args.get(1));
        if (!m.startsWith(args.get(0) + " = ")) return CommandResult.no(m);
        String after = (is.player() == null ? "" : StrikeStore.toJson(NullStrike.settings(is.player(), of)).toString()) + NullArmy.formation;
        return CommandResult.ok(before.equals(after) ? "已经是 " + m : m);
    }

    /** 自动化模式开关（panel_tidy_1115，作者 11-15「信息按钮……自动化模式」）：每支军队一个，存在这支军队里 */
    static CommandResult automation(String v, List<String> armies) {
        Boolean on = CommandBuilders.bool(v, !armies.isEmpty() && LeaderArmy.of(armies.getFirst()).automation);
        if (on == null) return CommandResult.no(LeaderCommands.configUse(SettingKey.AUTOMATION));
        boolean want = on, changed = false;
        for (String f : armies) {
            LeaderArmy army = LeaderArmy.of(f);
            changed |= army.automation != want;
            army.automation = want;
        }
        return CommandResult.ok((changed ? "" : "已经是 ") + "自动化：" + (want ? "开" : "关"));
    }

    /** 成员授权开关（ontology §5.1）：每支军队每项一个，缺省关，存在这支军队里；只认这支军队信物开着的项 */
    static CommandResult roleSkill(String written, String v, List<String> armies) {
        String key = MemberGrants.key(written);
        Boolean on = key == null ? null : CommandBuilders.bool(v, armies.stream().anyMatch(f -> LeaderArmy.of(f).grants.contains(key)));
        if (on == null) return CommandResult.no(LeaderCommands.configUse(SettingKey.ROLE_SKILL.config(), "<" + String.join("|", MemberGrants.allKeys()) + "> " + CommandBuilders.BOOL_USE));
        boolean want = on, changed = false;
        MemberGrants.Option offered = null;
        for (String f : armies) {
            LeaderArmy army = LeaderArmy.of(f);
            MemberGrants.Option option = MemberGrants.of(army).stream().filter(o -> o.key().equals(key)).findFirst().orElse(null);
            if (option == null) continue;
            offered = option;
            changed |= want ? army.grants.add(key) : army.grants.remove(key);
        }
        if (offered == null) return CommandResult.no("当前军队的信物没有可授权给成员的这项能力");
        return CommandResult.ok((changed ? "" : "已经是 ") + offered.label() + "：" + (want ? "开" : "关"));
    }

    /** 闲散兵补缺开关（squad_templates §5.6）：每支军队一个，存在这支军队的 leaderOrders 里 */
    static CommandResult idlefill(String v, List<String> armies) {
        Boolean on = CommandBuilders.bool(v, !armies.isEmpty() && LeaderArmy.of(armies.getFirst()).idlefill);
        if (on == null) return CommandResult.no(LeaderCommands.configUse(SettingKey.IDLEFILL));
        boolean want = on, changed = false;
        for (String f : armies) {
            LeaderArmy army = LeaderArmy.of(f);
            changed |= army.idlefill != want;
            army.idlefill = want;
        }
        return CommandResult.ok((changed ? "" : "已经是 ") + "闲散 Bot 补缺：" + (want ? "开" : "关"));
    }

    static CommandResult activeTargets(List<String> args, List<String> armies) {
        if (args.size() != 2) return CommandResult.no("选择一种被动或中立生物（或 all）及 on/off");
        String kind = args.get(0);
        List<String> ids = Hostility.listedIds();
        Boolean on = CommandBuilders.bool(args.get(1), armies.stream().allMatch(f -> kind.equals("all")
                ? LeaderArmy.of(f).activeTargets.containsAll(ids) : LeaderArmy.of(f).activeTargets.contains(kind)));
        if (on != null && kind.equals("all")) {
            // 全选 / 全不选（active_targets.md 全选节）：只动交战设置列出的种类，列表外保留的旧 ID 不动
            boolean want = on;
            for (String faction : armies) {
                var selected = LeaderArmy.of(faction).activeTargets;
                // 全不选 = 列出的种类全部回到中立，「优先」一起清（优先 ⊂ 敌对，补稿 1115 §8.5）
                if (want) selected.addAll(ids); else ids.forEach(selected::remove);
            }
            return CommandResult.ok(want ? "主动目标：全选（" + ids.size() + " 种）" : "主动目标：全不选");
        }
        if (on == null || !Hostility.validType(kind))
            return CommandResult.no("选择一种被动或中立生物（或 all）及 on/off");
        boolean want = on;
        for (String faction : armies) {
            var selected = LeaderArmy.of(faction).activeTargets;
            if (want) selected.add(args.get(0)); else selected.remove(args.get(0));
        }
        return CommandResult.ok("主动目标已更新");
    }

    /** 没单独设的编队的地形破坏（11-08 起；原来的全军开关），单独设过的编队不变 */
    static CommandResult terrain(String value, List<String> armies) {
        Boolean on = CommandBuilders.bool(value, !armies.isEmpty() && LeaderArmy.of(armies.getFirst()).terrain);
        if (on == null) return CommandResult.no("选择 on 或 off");
        boolean want = on;
        var before = new java.util.HashMap<LeaderArmy, Boolean>();
        for (String faction : armies) {
            var army = LeaderArmy.of(faction);
            before.put(army, army.terrain);
            army.terrain = want;
        }
        if (!WorldState.save()) {
            before.forEach((a, previous) -> a.terrain = previous);
            LeaderArmy.resync();
            return CommandResult.no("地形权限保存失败，已恢复原设置");
        }
        return CommandResult.ok("没单独设的编队 地形破坏：" + terrainLabel(want));
    }

    public static String terrainLabel(boolean on) {
        return on ? "允许" : "不允许";
    }

    static CommandResult blockPreference(String value, List<String> armies) {
        BlockPreference preference = BlockPreference.byId(value);
        if (preference == null) return CommandResult.no("选择 end_stone、netherrack、cobblestone 或 obsidian");
        if (armies.size() != 1) return CommandResult.no("请指定一支军队的方块偏好");
        LeaderArmy army = LeaderArmy.of(armies.getFirst());
        BlockPreference before = army.blockPreference;
        army.blockPreference = preference;
        if (!WorldState.save()) {
            army.blockPreference = before;
            LeaderArmy.resync();
            return CommandResult.no("方块偏好保存失败，已恢复原设置");
        }
        return CommandResult.ok("没单独设的编队 方块偏好：" + preference.label);
    }

    static CommandResult squadEditSetting(SettingKey key, String selector, String value, List<String> armies) {
        if (armies.size() != 1) return CommandResult.no("请指定一支军队");
        String faction = armies.getFirst();
        int[] targets = (LeaderDispatcher.specialGroup(selector) || LeaderDispatcher.auxiliaryGroup(selector)) ? LeaderDispatcher.parseSquad(faction, selector) : new int[]{LeaderDispatcher.squadNo(faction, selector)};
        if (targets.length == 0 || targets[0] < 0) return CommandResult.no("请选择编队或人物");
        boolean clear = value.equals("clear"), block = key == SettingKey.SQUAD_BLOCK;
        BlockPreference pref = block && !clear ? BlockPreference.byId(value) : null;
        Boolean on = block || clear || targets.length == 0 || targets[0] < 0 ? null : CommandBuilders.bool(value, switch (key) {
            case SQUAD_DIG -> LeaderArmy.of(faction).digAllowed(targets[0]);
            case SQUAD_PLACE -> LeaderArmy.of(faction).placeAllowed(targets[0]);
            default -> LeaderArmy.of(faction).squadTerrain.getOrDefault(targets[0], LeaderArmy.of(faction).terrain);
        });
        if (!clear && (block ? pref == null : on == null))
            return CommandResult.no(block ? "选择 end_stone、netherrack、cobblestone 或 obsidian 或 clear" : "选择 on、off 或 clear");
        LeaderArmy army = LeaderArmy.of(faction);
        var terrain = new java.util.TreeMap<>(army.squadTerrain);
        var dig = new java.util.TreeMap<>(army.squadDig);
        var place = new java.util.TreeMap<>(army.squadPlace);
        var blocks = new java.util.TreeMap<>(army.squadBlocks);
        List<String> lines = new ArrayList<>();
        for (int n : targets) {
            String label = army.squads[n].displayName() + " ";
            if (block) {
                if (clear) army.squadBlocks.remove(n); else army.squadBlocks.put(n, pref);
                lines.add(label + "方块偏好：" + (clear ? "默认（" + army.blockPreference.label + "）" : pref.label));
                continue;
            }
            var table = switch (key) {
                case SQUAD_DIG -> army.squadDig;
                case SQUAD_PLACE -> army.squadPlace;
                default -> army.squadTerrain;
            };
            if (clear) table.remove(n); else table.put(n, on);
            if (table == army.squadTerrain) {
                army.squadDig.remove(n);
                army.squadPlace.remove(n);
                lines.add(label + "地形破坏：" + (clear ? "跟随全军（" + terrainLabel(army.terrain) + "）" : terrainLabel(on)));
            } else {
                boolean digging = table == army.squadDig;
                lines.add(label + (digging ? "挖掘：" : "放置：") + terrainLabel(digging ? army.digAllowed(n) : army.placeAllowed(n)));
            }
        }
        if (WorldState.save()) return CommandResult.ok(String.join("、", lines));
        army.squadTerrain.clear(); army.squadTerrain.putAll(terrain);
        army.squadDig.clear(); army.squadDig.putAll(dig);
        army.squadPlace.clear(); army.squadPlace.putAll(place);
        army.squadBlocks.clear(); army.squadBlocks.putAll(blocks);
        LeaderArmy.resync();
        return CommandResult.no("编队设置保存失败，已恢复原设置");
    }
}
