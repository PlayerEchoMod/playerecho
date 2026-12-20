package io.github.noncontextual.playerecho.world;

import java.util.Arrays;
import java.util.List;

/**
 * 首领的地狱门 / 军队设置项（AG1128 R7 第 3 项，U-G3）：命令写法、存档键、哪一组、要不要编队参数、值的写法只写在这张表。
 * ArmyGates.set 与补全、LeaderDispatcher 的用法与白名单、面板草稿 diff、PanelSpec 的命令模板、StrikeStore 读写、ConfigProjection 都从这里取。
 * 默认值在 StrikeSettings / LeaderArmy / TntPlan / WitherCannonPattern 的字段初值（一处），这里不抄；面板标签留在面板。
 */
public enum SettingKey {
    SHAPE(Group.GATE, "shape", "shape", "<形状>"),
    GATES(Group.GATE, "gates", "gates", "<数字>"),
    LAYERS(Group.GATE, "layers", "layers", "<数字>"),
    INTERVAL(Group.GATE, "interval", "interval", "<数字>"),
    PLACEMENT(Group.GATE, "placement", "placement", "<surface|mixed|air>"),
    DENSITY(Group.GATE, "density", "density", "<密度>"),
    HOVER_HEIGHT(Group.GATE, "hoverHeight", "hoverHeight", "<高度>"),
    CLOSE_ORDER(Group.GATE, "closeOrder", "closeOrder", "<顺序>"),
    CLOSE_INTERVAL(Group.GATE, "closeInterval", "closeInterval", "<数字>"),
    SOLDIERS(Group.ARMY, "soldiers", "soldiers", "<数字>"),
    GENERALS(Group.ARMY, "generals", "generals", "<数字>"),
    COMMANDERS(Group.ARMY, "commanders", "commanders", "<数字>"),
    WRAITH(Group.ARMY, "wraith", "wraith", "<数字>"),
    SLICEE(Group.ARMY, "slicee", "slicee", "<true|false>"),
    UNDERSCORE(Group.ARMY, "underscore", "underscore", "<true|false>"),
    DEPLOY(Group.ARMY, "deploy", "deploy", "<节奏>"),
    DEPLOY_WAVE(Group.ARMY, "deployWave", "deployWave", "<数字>"),
    DEPLOY_GAP(Group.ARMY, "deployGap", "deployGap", "<数字>"),
    FORMATION(Group.ARMY, "formation", null, "<阵型>"),
    IDLEFILL(Group.ARMY, "idlefill", "idlefill", "<on|off>"),
    TERRAIN(Group.ARMY, "terrain", "terrain", "<on|off>"),
    SQUAD_TERRAIN(Group.SQUAD, "squadterrain", "squadTerrain", "<编队> <on|off|clear>"),
    SQUAD_DIG(Group.SQUAD, "squaddig", "squadDig", "<编队> <on|off|clear>"),
    SQUAD_PLACE(Group.SQUAD, "squadplace", "squadPlace", "<编队> <on|off|clear>"),
    BLOCK(Group.ARMY, "block", "blockPreference", "<方块>"),
    SQUAD_BLOCK(Group.SQUAD, "squadblock", "squadBlockPreference", "<编队> <方块|clear>"),
    TRANSPORT(Group.ARMY, "transport", "transport", "<方式>"),
    CLEAR(Group.ARMY, "clear", null, "true"),
    AUTOMATION(Group.ARMY, "automation", "automation", "<on|off>"),
    ROLE_SKILL(Group.ARMY, "roleskill", "memberGrants", "<能力:Bot> <on|off>"),
    TNT_WAVES(Group.TNT, "waves", "waves", "<1–16>"),
    TNT_GAP(Group.TNT, "gap", "gap", "<5–100>"),
    TNT_GATES(Group.TNT, "gates", "gates", "<1–128|half>"),
    TNT_CARTS(Group.TNT, "carts", "carts", "<1–4>"),
    TNT_SPEED(Group.TNT, "speed", "launch", "<0–0.4|auto>"),
    TNT_SPREAD(Group.TNT, "spread", "spread", "<0–30>"),
    TNT_BATCH(Group.TNT, "batch", "batch", "<auto|1–9>"),
    CANNON_PATTERN(Group.CANNON, "pattern", "pattern", "<图样>"),
    CANNON_COUNT(Group.CANNON, "count", "counts", "<图样> <数字>"),
    CANNON_HEIGHT(Group.CANNON, "height", "heights", "<图样> <格数>"),
    CANNON_DIAMETER(Group.CANNON, "diameter", "diameters", "<图样> <格数>"),
    CANNON_TRACKING(Group.CANNON, "tracking", "tracking", "<lock_first|retrack>");

    /** GATE = leader faction gate set；ARMY = army set；SQUAD = army set，多一个编队参数；TNT = tnt set（存在 tnt 段）；CANNON = cannon set（存在 cannon 段） */
    public enum Group {
        GATE("gate"), ARMY("army"), SQUAD("army"), TNT("tnt"), CANNON("cannon");

        public final String word;

        Group(String word) {
            this.word = word;
        }
    }

    public final Group group;
    /** 命令里的写法（/playerecho leader … faction gate|army set &lt;command&gt; …） */
    public final String command;
    /** 存档键（strikeSettings.* 或 leaderOrders.&lt;阵营&gt;.*）；null = 不单独存（阵型在世界根、clear 是动作） */
    public final String save;
    /** 用法里值的写法 */
    public final String value;

    SettingKey(Group group, String command, String save, String value) {
        this.group = group;
        this.command = command;
        this.save = save;
        this.value = value;
    }

    public static SettingKey byCommand(String word) {
        for (SettingKey k : values())
            if (k.group != Group.TNT && k.group != Group.CANNON && k.command.equals(word)) return k;
        return null;
    }

    /** /pecho config 里的正式写法：小写；TNT / 凋零炮加组前缀（tnt.gates，门也有 gates），CMDV2-1213 */
    public String config() {
        String c = command.toLowerCase(java.util.Locale.ROOT);
        return group == Group.TNT || group == Group.CANNON ? group.word + "." + c : c;
    }

    public static SettingKey byConfig(String word) {
        for (SettingKey k : values()) if (word.equalsIgnoreCase(k.config())) return k;
        return null;
    }

    /** 这一组里命令写法是 word 的那一项；null = 没有 */
    public static SettingKey in(Group group, String word) {
        for (SettingKey k : values()) if (k.group == group && k.command.equals(word)) return k;
        return null;
    }

    public static List<SettingKey> of(Group... groups) {
        List<Group> g = List.of(groups);
        return Arrays.stream(values()).filter(k -> g.contains(k.group)).toList();
    }

    public static List<String> commands(Group... groups) {
        return of(groups).stream().map(k -> k.command).toList();
    }

    /** 分发函数 faction 路径的参数：gate|army set &lt;command&gt; &lt;值…&gt;（LeaderDispatcher.Action.of(阵营, "faction", args(…))） */
    public String[] args(String... values) {
        String[] out = new String[3 + values.length];
        out[0] = group.word;
        out[1] = "set";
        out[2] = command;
        System.arraycopy(values, 0, out, 3, values.length);
        return out;
    }
}
