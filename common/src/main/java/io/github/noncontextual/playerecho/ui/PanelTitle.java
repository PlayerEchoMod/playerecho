package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.Tokens;
import net.minecraft.network.chat.Component;

/**
 * 箱子标题（design/panel_rules.md「11-08 增补」R16，作者 11-08）：标题只写玩家在这一页做的操作，不写状态、数量、页码、「（未确认）」或说明。
 * 每一页的标题只从这里取（同一事实写一处）；单元测试逐个核对没有数字、没有「（未确认）」、没有「：」后接的状态。
 * 主面板、开发者工具是入口页（没有操作，只是去别的页），写它本身的名字。
 */
public final class PanelTitle {
    private PanelTitle() {}

    static final String ENTRY = "PlayerEcho";

    /** pecho_ui_1214 的新页标题：取 §12 的翻译键（槽位表的名字），参数是名字、数字 */
    static Component page(String key, Object... args) {
        return PanelLore.tr(key, args);
    }

    // 首领面板（StrikePanel.View）
    public static final String LEADER = "首领面板", GENERATE = "生成", DEPLOY = "出兵", OPEN_GATE = "开地狱门", CLOSE_GATE = "关地狱门", CANNON = "发射凋零轨道炮", TNT = "发射 TNT 矿车",
            TEMPLATE_EDIT = "编辑模板", DEV = "开发者工具", DIFFICULTY = "设置难度", EXPLOSION = "设置爆炸破坏", BOSS_BLOCKS = "设置 Boss 战 Bot 方块破坏", DEFAULTS = "恢复默认",
            STANCE = "设置交战姿态", POSTURE = "设置仪态", PRESET = "选择预设", INSTANT = "选择即时指令";
    static final String FACTION_SKILLS = "设置阵营技能", GENERATION_ARMY = "选择预设所属军队", GENERATION_PRESETS = "管理生成预设", AUXILIARIES = "选择外援",
            CANNON_PRESETS = "选择凋零轨道炮模板", CANNON_WAVES = "设置波次序列", TNT_GATE = "选择 TNT 矿车使用的门批次";
    // 首领面板的子页
    public static final String TEMPLATES = "选择模板", RELEASE = "解除隐身分配", BLOCK = "选择搭路方块", TERRAIN = "选择地形破坏", GATE_SHAPE = "选择门形状", GATE_ROUTE = "设置门网与进门目的地", GATE_PLACEMENT = "选择门放置方式",
            GATE_CENTRE = "选择开门中心", GATE_PLAYER = "选择开门玩家", GATE_TRACK = "选择跟踪的玩家", ROLE_SKILLS = "设置特殊角色自动技能", CANNON_PATTERN = "选择图样", CANNON_CENTRE = "选择打击中心", CANNON_PLAYER = "选择打击玩家", CANNON_UNIT = "选择打击单位",
            HOSTILITY = "设置敌对队伍", PRIMARY = "选择首要目标", FOLLOW = "选择跟随对象", AREA = "选择区域半径", FOLLOW_RADIUS = "选择跟随半径", PATROL_RADIUS = "选择巡逻半径", FOLLOW_SQUAD = "选择跟随的编队", FOLLOW_PLAYER = "选择跟随的玩家",
            FACING_PLAYER = "选择朝向的玩家", ENGAGE = "选择攻击的生物", RECOVER = "回收装备", STEALTH_TARGET = "选择隐身投送目标", STEALTH_PLAYER = "选择投送玩家",
            ARMY_STATUS = "查看军队状态", MAINTAIN = "设置维持在场", SPAR = "开始陪练";
    // 仪态的子属性页（StanceFlow.Field 的顺序）
    static final String P_MAIN = "设置主手物品", P_OFF = "设置副手物品", P_LEFT = "设置左键动作", P_RIGHT = "设置右键动作", P_ARMOR = "设置盔甲",
            P_FACING = "设置水平朝向", P_PITCH = "设置俯仰", P_JUMP = "设置跳", P_CROUCH = "设置蹲";
    // 编队（SquadPanel）
    public static final String SQUADS = "管理编队", PICK = "选择编队", PEARL_SQUADS = "绑定编队", MOVE_MEMBER = "换队", MERGE = "合并编队", MEMBERS = "管理编队成员",
            NEW_SQUAD = "创建编队", PICK_BOTS = "选择 Bot", TEMPLATE_SQUAD = "选择建队模板", CREW = "登记队员", SQUAD_ORDERS = "指挥本队",
            SQUAD_RENAME = "编队命名";
    // 珍珠投送 / 生物轨道炮
    public static final String PEARL_RODS = "绑定钓竿", MOB_RODS = "选择钓竿", MOB_ORBITAL = "设置生物轨道炮", MOB_SPECIES = "选择物种与数量", MOB_EFFECTS = "选择喷溅药水";
    // kit
    public static final String KITS = "领取 kit", KIT_ITEMS = "编辑 kit 背包", KIT_ENDER = "编辑 kit 末影箱", KIT_RANDOM = "kit 随机化", KIT_RENAME = "kit 改名", SPECIAL = "领取特殊物品", CLAIM_LEADER = "成为领袖", KIT_ERA = "选择装备时期";
    // 信物盾图案（TOKBANNER1213）
    public static final String TOKEN_BANNER = "设置信物盾图案", BANNER_BASE = "选择底色", BANNER_COLOR = "选择图案颜色", BANNER_PATTERN = "选择图案";

    /** summon_v2 §SV2.4 */
    static String devTotem(String owner) {
        String title = Tokens.devName(owner);
        if (vanillaNameWidth(title) <= 160) return title;
        for (int end = owner.length() - 1; end > 0; end--)
            if (vanillaNameWidth(Tokens.devName(owner.substring(0, end) + "...")) <= 160)
                return Tokens.devName(owner.substring(0, end) + "...");
        return Tokens.devName(null);
    }

    private static int vanillaNameWidth(String text) {
        return text.chars().map(c -> switch (c) {
            case 'i', '.' -> 2;
            case 'l' -> 3;
            case ' ', 'I', 't' -> 4;
            case 'f' -> 5;
            default -> 6;
        }).sum();
    }

    /** 仪态子属性页的标题 */
    public static String posture(StanceFlow.Field f) {
        return switch (f) {
            case MAIN -> P_MAIN;
            case OFF -> P_OFF;
            case LEFT -> P_LEFT;
            case RIGHT -> P_RIGHT;
            case ARMOR -> P_ARMOR;
            case FACING -> P_FACING;
            case PITCH -> P_PITCH;
            case JUMP -> P_JUMP;
            case CROUCH -> P_CROUCH;
            case FORMATION -> "设置仪态阵型";
            case SPACING -> "设置站位间距";
            case COLUMNS -> "设置每排人数";
            default -> POSTURE;
        };
    }
}
