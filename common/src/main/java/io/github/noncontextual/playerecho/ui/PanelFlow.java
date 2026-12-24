package io.github.noncontextual.playerecho.ui;

import java.util.List;

/**
 * 面板确认格的两种与每个流程的走向（docs/COMMANDS.md §10，作者 11-07「搞清楚哪些按了确定会到上一步（子属性），哪些是下一步（真行为）」）。
 * 确认格的名字只从这里取（同一事实写一处）；{@link #FLOWS} 是唯一来源，COMMANDS.md §10 的表由 PanelFlowTest 从它生成、比对（AG1128 R7 第 4 项）。
 * 作者 11-08 晚：单选页没有确认格——点选项就选中并往下走（{@link Kind#PICK}）；多属性设置页的单选子属性页点了就记进草稿、回设置页（{@link Kind#CHOICE}）；
 * 只有多选的子属性页（生物轨道炮物种 / 效果）留「确定（返回）」。
 * <ul>
 * <li>子属性确认 {@link #SUB_OK}：多选子属性页里点选项只打勾，「确定（返回）」把选择记进上一级的草稿、回上一级；返回 = 不记、回上一级。</li>
 * <li>下一步「下一步：X」：顶页、选编队页等中间步骤，名字写下一步是什么。</li>
 * <li>最后一步 = 真执行：名字写做什么，执行后回主面板（kit 这一支回装备列表；要在世界里点的步骤关界面）。</li>
 * </ul>
 * 同一页只有一种确认格；「设置页」（交战设置、敌对队伍、编辑模板、开发者工具、难度）没有确认格，点了立即生效。
 */
public final class PanelFlow {
    private PanelFlow() {}

    public static final String SUB_OK = "确定（返回）";
    static final String NEXT = "下一步：";
    public static final String NEXT_SQUADS = NEXT + "选编队", NEXT_RODS = NEXT + "选钓竿", NEXT_DEST = NEXT + "在世界中点目的地", NEXT_ROUTE = NEXT + "在世界中画路线";
    /** 最后一步的名字（真行为） */
    public static final String APPLY = "应用到编队", RUN = "执行", GENERATE = "生成", FIRE = "开炮", BOMBARD = "开始轰炸", STOP_BOMBARD = "停止轰炸", WRITE = "写入",
            SAVE = "保存", SAVE_SCOPE = "保存出兵范围", RETURN_STAGE = "送回待命区", BIND = "绑定", RECOVER = "回收", RELEASE = "解除";

    public static String generate(int n) {
        return GENERATE + " " + n + " 名";
    }

    public static String returnStage(int n) {
        return RETURN_STAGE + "：" + n + " 名";
    }

    public static String totem(boolean on) {
        return SquadOrders.recallLabel(on) + "滞留图腾";
    }

    public static String deploy(int n) {
        return "出兵 " + n + " 名";
    }

    public static String assign(int n) {
        return "分配 " + n + " 名";
    }

    public static String withdraw(int n) {
        return "遣散 " + n + " 名";
    }

    /**
     * 确认格的种类：SUB = 多选子属性页「确定（返回）」，CHOICE = 单选子属性页（点选项 = 记进草稿、回设置页，没有确认格），NEXT = 「下一步：X」，ACT = 真执行，
     * PICK = 单选页（点选项本身就是下一步：选竿、编队属性的单选页、选方块、地形破坏），DIRECT = 点格子本身就执行（没有可调参数的动作，R4′：领 kit、领 NULL 信物），NONE = 设置页没有确认格
     */
    public enum Kind { SUB, CHOICE, NEXT, ACT, PICK, DIRECT, NONE }

    /** 流程里的一页：它的确认格种类与名字、确认后去哪 */
    public record Step(String page, Kind kind, String confirm, String to) {}

    /** 一个流程（§10 表一行）：依次的页、最后应用了什么 */
    public record Flow(String name, List<Step> steps, String applies) {}

    private static Step sub(String page, String to) {
        return new Step(page, Kind.SUB, SUB_OK, to);
    }

    private static Step choice(String page, String to) {
        return new Step(page, Kind.CHOICE, null, to);
    }

    private static Step next(String page, String confirm, String to) {
        return new Step(page, Kind.NEXT, confirm, to);
    }

    private static Step act(String page, String confirm, String to) {
        return new Step(page, Kind.ACT, confirm, to);
    }

    private static Step pick(String page, String to) {
        return new Step(page, Kind.PICK, null, to);
    }

    private static Step direct(String page, String to) {
        return new Step(page, Kind.DIRECT, null, to);
    }

    public static final String MAIN = "主面板", KITS = "装备列表", WORLD = "世界", SQUADS = "选编队页", MEMBERS = "队伍成员页";

    /** 每个流程的走向；COMMANDS.md §10 的表由它生成（AG1128 R7 第 4 项：代码现行行为为准，有作者裁决的行引裁决） */
    public static final List<Flow> FLOWS = List.of(
            // 守则 3（R4′）：主面板左键按已保存参数执行，右键进编辑页，编辑页右下角用当前草稿执行
            new Flow("生成（主面板左键）", List.of(direct(MAIN, MAIN)), "按已保存的数量生成"),
            new Flow("生成", List.of(act("生成页", "生成 N 名", MAIN)), "按本次草稿生成"),
            new Flow("出兵（地狱门）", List.of(direct(MAIN, MAIN)), "按上次确认的地狱门出兵范围出兵"),
            // 作者 11-11：珍珠 / 隐身左键不出兵，只提示用对应物品或右键改地狱门
            new Flow("出兵（隐身）", List.of(direct(MAIN, MAIN)), "不出兵；提示主手右键想象号角或右键改地狱门"),
            new Flow("出兵（珍珠）", List.of(direct(MAIN, MAIN)), "不出兵；提示投送竿右键方块或右键改地狱门"),
            new Flow("出兵参数", List.of(act("出兵页", SAVE, MAIN)), "只保存方式、节奏和目标，不出兵"),
            new Flow("出兵范围", List.of(pick("出兵页", SQUADS), act(SQUADS, SAVE_SCOPE, "出兵页")), "单独保存地狱门出兵的范围，不出兵；珍珠 / 隐身方式该格灰掉（范围 = 竿 / 号角绑定的编队）"),
            new Flow("绑定珍珠竿", List.of(pick("出兵页", "选竿页"), pick("选竿页", SQUADS), act(SQUADS, BIND, MAIN)), "保存竿与范围，不投送；原竿右键投送仍可用"),
            new Flow("分配号角投送", List.of(pick("出兵页", SQUADS), act(SQUADS, "分配 N 名", MAIN)), "只把所选编队的待命 Bot 分配给号角，不投送；主手右键想象号角投送。出兵失败不撤分配；手动解绑走「解除分配」，解除后号角恢复召来"),
            new Flow("隐身投送目标", List.of(choice("隐身投送目标页", "出兵页"), choice("投送玩家页", "出兵页")), "只记草稿"),
            new Flow("回收装备", List.of(act("回收装备页", RECOVER, MAIN)), "回收"),
            new Flow("解除分配", List.of(act("解除分配页", RELEASE, MAIN)), "解除"),
            new Flow("送回待命区", List.of(act(SQUADS, "送回待命区：N 名", MAIN)), "已出兵 Bot 回待命区并恢复 Kit 与状态"),
            new Flow("遣散", List.of(act(SQUADS, "遣散 N 名", MAIN)), "遣散"),
            // 守则 3：地狱门主格左键进参数页（右键无效），右下角只保存门参数，第五行按批开门或关门
            new Flow("地狱门", List.of(act("地狱门页", SAVE, MAIN)), "只保存门参数"),
            new Flow("地狱门批次", List.of(direct("地狱门页", "地狱门页")), "这一批门关着 = 按已保存参数开门，开着 = 关门"),
            new Flow("地狱门子属性", List.of(choice("形状页", "地狱门页"), choice("放置页", "地狱门页"), choice("开门中心页", "地狱门页"), choice("开门玩家页", "地狱门页")), "只记草稿"),
            new Flow("凋零轨道炮（主面板左键）", List.of(direct(MAIN, MAIN)), "按已保存参数开炮"),
            new Flow("凋零轨道炮", List.of(act("凋零轨道炮页", FIRE, MAIN)), "保存当前草稿并开炮"),
            new Flow("凋零轨道炮子属性", List.of(choice("图样页", "凋零轨道炮页"), choice("打击中心页", "凋零轨道炮页"), choice("打击玩家页", "凋零轨道炮页")), "只记草稿"),
            new Flow("TNT 矿车轰炸（主面板左键）", List.of(direct(MAIN, MAIN)), "按已保存参数和门批次轰炸；没有够高的门只提示"),
            new Flow("TNT 矿车轰炸", List.of(act("TNT 矿车轰炸页", BOMBARD, MAIN)), "保存当前草稿并开始轰炸"),
            // 轰炸进行中：主面板格点了直接停止，没有页、没有确认（同门开着时直接关门）
            new Flow("TNT 矿车轰炸（轰炸中）", List.of(direct(MAIN, MAIN)), STOP_BOMBARD),
            new Flow("生物轨道炮", List.of(pick("选竿页", "竿设置页"), act("竿设置页", WRITE, MAIN)), "草稿写回竿（手上左键进的：关界面）"),
            // 物种 / 效果是多选（单个效果页是多属性）：留「确定（返回）」
            new Flow("生物轨道炮子属性", List.of(sub("物种与数量页", "竿设置页"), sub("药水效果页", "竿设置页"), sub("单个效果页", "药水效果页")), "只记草稿"),
            // 编队属性（作者 11-08 晚）：单选页点选项直接进选编队页，一个流程只做一件事
            new Flow("交战姿态 · 主动 / 被动 / 停火", List.of(pick("交战姿态页", SQUADS), act(SQUADS, APPLY, MAIN)), "交战姿态（一个流程只做一件事）"),
            new Flow("交战姿态 · 首要目标", List.of(pick("交战姿态页", "首要目标页"), next("首要目标页", NEXT_SQUADS, SQUADS), act(SQUADS, APPLY, MAIN)), "首要目标"),
            new Flow("移动命令 · 区域（半径 0）", List.of(pick(MAIN, "区域半径页"), pick("区域半径页", SQUADS), act(SQUADS, APPLY, MAIN)), "站在原地不动"),
            new Flow("移动命令 · 区域", List.of(pick(MAIN, "区域半径页"), pick("区域半径页", SQUADS), next(SQUADS, NEXT_DEST, WORLD)), "守住选中的地点"),
            new Flow("移动命令 · 跟随", List.of(pick(MAIN, "跟谁页"), pick("跟谁页", "选编队页 / 跟随某编队页 / 跟随某玩家页"),
                    pick("跟随某编队页 / 跟随某玩家页", SQUADS), act(SQUADS, APPLY, MAIN)), "跟随（首领 / 编队 / 玩家）"),
            new Flow("移动命令 · 跟随半径", List.of(choice("跟随半径页", "跟谁页")), "只记草稿"),
            new Flow("移动命令 · 巡逻", List.of(pick(MAIN, "巡逻半径页"), pick("巡逻半径页", SQUADS), next(SQUADS, NEXT_ROUTE, WORLD)), "巡逻"),
            new Flow("仪态", List.of(next("仪态页", NEXT_SQUADS, SQUADS), act(SQUADS, APPLY, MAIN)), "改过的仪态子属性一起"),
            new Flow("仪态子属性", List.of(choice("仪态子属性页", "仪态页"), choice("朝某玩家页", "仪态页")), "只记草稿"),
            new Flow("预设", List.of(pick("预设页", SQUADS), act(SQUADS, APPLY, MAIN)), "所选预设（隐身行军 / 恢复战备）的装备和动作"),
            new Flow("即时指令", List.of(pick("即时指令页", SQUADS), act(SQUADS, RUN, MAIN)), "喷隐身"),
            // 守则 3（AC-TOTEM-SKILL-UI-1）：选队页同页设开关，确认格写本次开 / 关
            new Flow("滞留图腾", List.of(pick(MAIN, SQUADS), act(SQUADS, "开启滞留图腾 / 关闭滞留图腾", MAIN)), "只改所选编队的技能开关，仅 NULL 生效"),
            new Flow("本队命令", List.of(pick(MEMBERS, "本队命令页"), pick("本队命令页", "交战姿态 / 地形破坏 / 预设页"),
                    pick("交战姿态 / 地形破坏 / 预设页", "本队确认页"), act("本队确认页", APPLY, MEMBERS)),
                    "仅对打开的编队应用所选动作，不改变主面板记住的范围"),
            new Flow("搭路方块", List.of(pick("选方块页", SQUADS), act(SQUADS, APPLY, MAIN)), "这些编队的方块（全选 = 全军含未编队池）"),
            new Flow("地形破坏", List.of(next("地形破坏选择页", NEXT_SQUADS, SQUADS), act(SQUADS, APPLY, MAIN)), "这些编队允许 / 不允许（全选 = 全军含未编队池，也改默认）"),
            new Flow("领 kit", List.of(direct(KITS, KITS)), "清背包换 kit；首领 kit 连同本阵营信物一起领（自己已带着、别人在线带着、会解散有 Bot 的军队时只换装备）"),
            new Flow("编辑 kit", List.of(act("kit 编辑", SAVE, KITS)), "命令打开的编辑器保存后回装备列表。由时期页打开时，右键编辑背包，Shift + 右键编辑末影箱，保存后回原时期页"),
            new Flow("领 NULL 信物", List.of(direct("特殊物品", "特殊物品")), "领信物"));

}
