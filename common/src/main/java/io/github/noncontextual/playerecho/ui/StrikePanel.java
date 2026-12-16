package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderClick;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.LeaderOrderSpec;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Roster;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.army.SquadPersons;
import io.github.noncontextual.playerecho.army.SquadScope;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.army.TotemRecall;
import io.github.noncontextual.playerecho.deploy.GateBatches;
import io.github.noncontextual.playerecho.deploy.GatePresets;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.unit.UnitRank;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.world.TargetKind;
import io.github.noncontextual.playerecho.platform.CommandResult;
import io.github.noncontextual.playerecho.world.SpokeNight;
import io.github.noncontextual.playerecho.world.DeathSound;
import io.github.noncontextual.playerecho.world.BlockPreference;
import io.github.noncontextual.playerecho.world.SettingKey;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.ui.PanelCell.Tone;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * NULL 首领的控制面板（主手持有效 Totem of NULL 右键）：箱子界面，物品当按钮，纯服务端，原版客户端也能用。
 * 守则见 design/panel_rules.md（作者 11-07）：一格一件事、一套点法（{@link PanelClick}）、大动作 = 进它自己的「设置 + 确认」页（草稿，确认才执行）、
 * 6 行大箱子（编队的属性页按内容定行数）、返回 = 最后一行第一格回上一级、确认 = 最后一行最后一格；确认格两种（{@link PanelFlow}）：子属性「确定（返回）」、
 * 下一步「下一步：X」，最后一步写真行为、执行完回主面板。编队的属性页（交战姿态 / 移动命令 / 仪态 / 预设 / 即时指令）见 design/stance_v3.md §7，流程在 {@link StanceFlow}。
 */
public abstract class StrikePanel extends PanelMenu {
    public enum View {
        MAIN("首领面板", PanelTitle.LEADER), PORTAL("地狱门", PanelTitle.OPEN_GATE), ARMY("生成", PanelTitle.GENERATE), DEPLOYMENT("出兵", PanelTitle.DEPLOY),
        TEMPLATES("编辑模板", PanelTitle.TEMPLATE_EDIT), DEV("开发者工具", PanelTitle.DEV), DIFFICULTY("难度设置", PanelTitle.DIFFICULTY), EXPLOSION("爆炸破坏", PanelTitle.EXPLOSION), CANNON("凋零轨道炮", PanelTitle.CANNON),
        BOSS_BLOCKS("Boss 战 Bot 方块破坏", PanelTitle.BOSS_BLOCKS), TNT("TNT 矿车轰炸", PanelTitle.TNT),
        /* 编队的属性页（stance_v3 §7）：行数按内容（守则 10 的例外，作者 11-07「自适应箱子行数」）= 内容行 + 1 行导航 */
        STANCE("交战姿态", PanelTitle.STANCE, 2), MOVE("移动命令", PanelTitle.MOVE, 2), POSTURE("仪态", PanelTitle.POSTURE, 6),
        PRESET("预设", PanelTitle.PRESET, 2), INSTANT("即时指令", PanelTitle.INSTANT, 2);

        /** 页的名字（返回格「回到 X」、提示栏）；箱子标题另见 {@link #screenTitle}（R16：只写这一页做的操作） */
        public final String title;
        private final String screen;
        /** 6 行大箱子（守则 10）；编队的属性页按内容 */
        public final int rows;

        View(String title, String screen) {
            this(title, screen, PanelClick.ROWS);
        }

        View(String title, String screen, int rows) {
            this.title = title;
            this.screen = screen;
            this.rows = rows;
        }

        /** 开发者工具及其子面板（管理员）；其余是首领面板（持有效军队信物） */
        public boolean dev() {
            return this == DEV || this == DIFFICULTY || this == EXPLOSION || this == BOSS_BLOCKS;
        }

        /** 编队的属性页（交战姿态 / 移动命令 / 仪态 / 预设 / 即时指令），走 {@link StanceFlow}；别的页为 null */
        public StanceFlow.Top top() {
            return switch (this) {
                case STANCE -> StanceFlow.Top.STANCE;
                case MOVE -> StanceFlow.Top.MOVE;
                case POSTURE -> StanceFlow.Top.POSTURE;
                case PRESET -> StanceFlow.Top.PRESET;
                case INSTANT -> StanceFlow.Top.INSTANT;
                default -> null;
            };
        }

        public static View of(StanceFlow.Top t) {
            for (View v : values()) if (v.top() == t) return v;
            throw new IllegalArgumentException(t.name());
        }

        /** 设置 + 确认页（守则 6）：本页只改草稿，最后一格确认才往下走 / 生效 */
        public boolean feature() {
            return this == PORTAL || this == ARMY || this == DEPLOYMENT || this == CANNON || this == TNT || top() != null;
        }

        /** 箱子标题（R16）：只写这一页做的操作；地狱门页门开着时是关门 */
        public String screenTitle() {
            return screen;
        }

        /** 返回回到哪张（守则 7：上一级） */
        public View parent() {
            return dev() ? DEV : MAIN;
        }

        public int size() {
            return rows * 9;
        }

        /** 返回 = 最后一行第一格（守则 7） */
        public int back() {
            return PanelClick.back(rows);
        }

        /** 确认 = 最后一行最后一格（守则 7） */
        public int confirm() {
            return PanelClick.confirm(rows);
        }
    }

    /** 面板上的控件；TPL_POSITION、DIFF_PICK、DIFF_INFO、ST_OPTION、MV_OPTION 是一组格子（R14、R17 起没有摘要格、分区标签格） */
    public enum Control {
        SHAPE, GATES, LAYERS, INTERVAL, PLACEMENT, CENTRE, DENSITY, HOVER, GATE, GATE_RUN, GATE_PRESET,
        SOLDIERS, GENERALS, COMMANDERS, WRAITHS, STAGE, STAGE_RUN, REINFORCE, CLEAR_GENERATION, GEN_PRESET, GEN_PRESETS,
        DEPLOY, DEPLOY_MODE, TRANSPORT, DEPLOY_RUN, DEPLOY_WAVE, DEPLOY_GAP, DEPLOY_SCOPE, DEPLOY_ROD, STEALTH_TARGET, STEALTH_CANCEL, STEALTH_COUNT, EQUIPMENT_RECOVERY, RETURN_STAGE, WITHDRAW,
        ARMY_TERRAIN, CONFIG_SCOPE, MIGRATE_LEGACY, TEAM, LEADER, STATUS, SOUND, SPOKE, PATROL_PARTICLES, BACK,
        MOB_ORBITAL, CANNON, CANNON_FIRE, ORDNANCE_PRESET, TNT_STOP, CANNON_STOP, CANNON_PATTERN, CANNON_COUNT, CANNON_HEIGHT, CANNON_DIAMETER, CANNON_CENTRE, CANNON_WAVES, CANNON_TEMPLATES,
        /** TNT 矿车轰炸（design/tnt_minecart.md §2）：主面板格、页里六项参数、确认「轰炸」 */
        TNT, TNT_FIRE, TNT_WAVES, TNT_GAP, TNT_GATES, TNT_CARTS, TNT_SPEED, TNT_SPREAD, TNT_BATCH,
        DIFFICULTY, REPERTOIRE, DIFF_PICK, DIFF_INFO,
        MSPT, CARPETFALL, ITEM_DESCRIPTIONS, FRIENDLY_FIRE, DEBUG, CREDITS,
        /** 地狱门页第 5 行的九个批次格（restock_gates_auto_1115 二）：第几格 = 第几批 */
        GATE_BATCH,
        /** 地狱门页第 2 行：关门的顺序与间隔（作者 11-15）；GATE_NET = 右上角门网格（gate_network_1210 §12.3） */
        CLOSE_ORDER, CLOSE_INTERVAL, GATE_NET,
        /** 已从布局去掉的旧控件（DevSwitchOnlyTest 核对它们不在开发者工具里）：存档槽入口、演示、上限、快速生成、分配队伍 */
        SLOTS, DEMO, UNIT_CAP, SPAWN, TEAM_NEW, ASSIGN_SELF,
        /** 主面板第3行：交战姿态 · 仪态 · 即时指令 · 预设；第4行移动命令，第5行设置 */
        QUICK_FOLLOW, QUICK_HOLD, QUICK_CEASEFIRE, MOVE_STAND, MOVE_HOLD, MOVE_FOLLOW, MOVE_PATROL, MOVE_FREE,
        STANCE, MOVE, POSTURE, PRESET, INSTANT, SQUADS, ENGAGE, BLOCKS, TOTEM_RECALL,
        /** 编队属性页上的格（stance_v3 §7）：选项、首要目标入口、仪态的九个子属性入口、预设 / 即时指令的选项、恢复默认、下一步 */
        ST_OPTION, ST_PRIMARY, MV_OPTION, PS_MAIN, PS_OFF, PS_LEFT, PS_RIGHT, PS_ARMOR, PS_FACING, PS_PITCH, PS_JUMP, PS_CROUCH, PS_PRESET,
        PRESET_OPT, SPLASH_OPT, RESET, STEP,
        IDLEFILL, TPL_PICK, TPL_SOLDIERS, TPL_GENERALS, TPL_COMMANDERS, TPL_WRAITHS, TPL_POSITION, TPL_EDIT,
        /**
         * 阵营自己有兵种表（阵营文件 roster）时的兵种格与人物格（design/army_model.md §6.2、S5.1）：一组格子，第几格 = roster / 人物表的下标。
         * RANK、POSITION 在生成页，TPL_RANK 在模板页。NULL（和用 NULL 兵种表的军队）仍是上面那几个具名的格，位置不变
         */
        RANK, POSITION, TPL_RANK,
        /**
         * 开发者面板：Spoke 时期的滞留图腾（作者 11-15：原剧只有 JamatoP 时期有，Spoke 的开关放开发者面板）；
         * 爆炸破坏入口与它子面板的三个开关（panel_rules 守则 14，作者 11-17「爆炸破坏点进去分为 破坏掉落物开关，tnt 矿车破坏开关……凋零轨道炮破坏开关」）
         */
        DEV_RECALL, DEV_TOTEM, EXPLOSION, EXPLOSION_DROPS, EXPLOSION_TNT, EXPLOSION_ORBITAL, EXPLOSION_CANNON,
        BOSS_BLOCKS, BOSS_PLACE, BOSS_DIG,
        /** 开发者面板：进入世界提示开 / 关（join_notice_1117）；简化 Bot 进服提示（QUIETJOIN1213） */
        JOIN_NOTICE, QUIET_JOIN, AUXILIARIES, CARD, ADD_CARD
    }

    /** 每个控件的类别（守则 1）：决定右键 / Shift / 数字键认不认（{@link PanelClick#of}） */
    private static final Map<Control, PanelClick.Kind> KINDS = new EnumMap<>(Control.class);

    public static PanelClick.Kind kind(Control c) {
        return c == null ? null : KINDS.getOrDefault(c, PanelClick.Kind.ENTRY);
    }

    /**
     * 六行（docs/design/panel_tidy_1115.md 作者 11-15）：军队动作 + 编队 + 信息；两行技能；编队设置；移动命令；军队设置。
     * 信息格的左键以后给「自动化模式」，现在打开军队状态
     */
    public static final int STAGE_CELL = 0, DEPLOY_CELL = 1, RETURN_STAGE_CELL = 2, WITHDRAW_CELL = 3, SQUADS_CELL = 7, INFO_CELL = 8, GATE_CELL = 9, TNT_CELL = GATE_CELL + 1, MOB_ORBITAL_CELL = 11, CANNON_CELL = 12, TOTEM_RECALL_CELL = 13,
            STANCE_CELL = 27, MOVE_CELL = 36, POSTURE_CELL = 28, INSTANT_CELL = 29, PRESET_CELL = 30, ENGAGE_CELL = 45, BLOCKS_CELL = 46, TERRAIN_CELL = 47, PATROL_CELL = 53;
    /** 地狱门页：前三行设置，第 4 行预设，第 5 行批次格（作者 11-15） */
    public static final int GATE_PRESET_ROW = 27, BATCH_ROW = 36;
    public static final Control[] MOVEMENT_CONTROLS = {Control.MOVE_STAND, Control.MOVE_HOLD, Control.MOVE_FOLLOW, Control.MOVE_PATROL, Control.MOVE_FREE};

    public static String movementId(Control control) {
        if (control == null) return null;
        return switch (control) {
            case MOVE_STAND -> "stand";
            case MOVE_HOLD -> "hold";
            case MOVE_FOLLOW -> "follow";
            case MOVE_PATROL -> "patrol";
            case MOVE_FREE -> "free";
            default -> null;
        };
    }

    static final Control[] MAIN = new Control[54], PORTAL = new Control[54], ARMY = new Control[54],
            DEV_L = new Control[54], DIFF = new Control[54], EXPLOSION_L = new Control[54], BOSS_BLOCKS_L = new Control[54], TPL_L = new Control[54], DEPLOY_L = new Control[54], CANNON_L = new Control[54], TNT_L = new Control[54],
            STANCE_L = new Control[View.STANCE.size()], MOVE_L = new Control[View.MOVE.size()], POSTURE_L = new Control[View.POSTURE.size()],
            PRESET_L = new Control[View.PRESET.size()], INSTANT_L = new Control[View.INSTANT.size()];
    /** 属性页的格：交战姿态页 首要目标 3（主动 · 被动 · 停火 · 首要目标 四个选项，作者 11-08 晚）；仪态页三组各占一行（没有行首名牌，R14）：装备 0–4、朝向 9–10、动作 18–19；恢复默认在最后一行（R15，{@link #resetCell}） */
    public static final int ST_PRIMARY_CELL = 3, PS_MAIN_CELL = 0, PS_OFF_CELL = 1, PS_LEFT_CELL = 2, PS_RIGHT_CELL = 3, PS_ARMOR_CELL = 4,
            PS_FACING_CELL = 9, PS_PITCH_CELL = 10, PS_JUMP_CELL = 18, PS_CROUCH_CELL = 19;
    /** 生成页「清空本次」「填入缺额」：整页操作放最后一行（R15），返回格右边；填入缺额 = 全部模板队，模板缺额只在这里生成（作者 11-08） */
    public static final int CLEAR_GENERATION_CELL = PanelClick.BACK + 1, REINFORCE_CELL = PanelClick.BACK + 2,
            GEN_PRESETS_CELL = PanelClick.BACK + 3, GEN_PRESET_ROW = PanelClick.BACK - PanelPresets.SLOTS;
    static final String GENERATION_PRESETS = "generation";

    /** 属性页的「恢复默认」：整页操作放最后一行（R15），返回格右边 */
    public static int resetCell(View v) {
        return v.back() + 1;
    }
    /** 仪态页九个子属性格 → 草稿里的项（StanceFlow.POSTURE_FIELDS 的顺序） */
    public static final Map<Control, StanceFlow.Field> PS_FIELDS = new EnumMap<>(Control.class);
    public static final int PS_PRESET_ROW = 27;
    /** 开发者面板（panel_rules 守则 14）：鸣谢在右上角 */
    public static final int CREDITS_CELL = 8;
    /** 编辑模板页：人物格从第 3 行起，一个人物一格 */
    public static final int TPL_POSITION_ROW = 18;

    static {
        MAIN[STAGE_CELL] = Control.STAGE;
        MAIN[DEPLOY_CELL] = Control.DEPLOY;
        MAIN[RETURN_STAGE_CELL] = Control.RETURN_STAGE;
        MAIN[WITHDRAW_CELL] = Control.WITHDRAW;
        MAIN[SQUADS_CELL] = Control.SQUADS;
        MAIN[GATE_CELL] = Control.GATE;
        MAIN[MOB_ORBITAL_CELL] = Control.MOB_ORBITAL;
        MAIN[CANNON_CELL] = Control.CANNON;
        MAIN[TOTEM_RECALL_CELL] = Control.TOTEM_RECALL;
        MAIN[TNT_CELL] = Control.TNT;
        MAIN[STANCE_CELL] = Control.STANCE;
        for (int i = 0; i < MOVEMENT_CONTROLS.length; i++) MAIN[MOVE_CELL + i] = MOVEMENT_CONTROLS[i];
        MAIN[POSTURE_CELL] = Control.POSTURE;
        MAIN[PRESET_CELL] = Control.PRESET;
        MAIN[INSTANT_CELL] = Control.INSTANT;
        MAIN[ENGAGE_CELL] = Control.ENGAGE;
        MAIN[BLOCKS_CELL] = Control.BLOCKS;
        MAIN[TERRAIN_CELL] = Control.ARMY_TERRAIN;
        MAIN[PATROL_CELL] = Control.PATROL_PARTICLES;
        MAIN[INFO_CELL] = Control.STATUS;

        PORTAL[0] = Control.SHAPE;
        PORTAL[1] = Control.GATES;
        PORTAL[2] = Control.LAYERS;
        PORTAL[3] = Control.DENSITY;
        PORTAL[9] = Control.PLACEMENT;
        PORTAL[10] = Control.HOVER;
        PORTAL[11] = Control.CENTRE;
        PORTAL[12] = Control.INTERVAL;
        PORTAL[18] = Control.CLOSE_ORDER;
        PORTAL[19] = Control.CLOSE_INTERVAL; PORTAL[8] = Control.GATE_NET;
        for (int i = 0; i < GatePresets.SLOTS; i++) PORTAL[GATE_PRESET_ROW + i] = Control.GATE_PRESET;
        for (int i = 0; i < GateBatches.MANUAL; i++) PORTAL[BATCH_ROW + i] = Control.GATE_BATCH;
        PORTAL[PanelClick.CONFIRM] = Control.GATE_RUN;

        ARMY[0] = Control.SOLDIERS;
        ARMY[1] = Control.GENERALS;
        ARMY[2] = Control.COMMANDERS;
        ARMY[3] = Control.WRAITHS;
        ARMY[4] = ARMY[5] = Control.POSITION;
        ARMY[8] = Control.AUXILIARIES;
        ARMY[REINFORCE_CELL] = Control.REINFORCE;
        ARMY[CLEAR_GENERATION_CELL] = Control.CLEAR_GENERATION;
        for (int i = 0; i < PanelPresets.SLOTS; i++) ARMY[GEN_PRESET_ROW + i] = Control.GEN_PRESET;
        ARMY[PanelClick.CONFIRM] = Control.STAGE_RUN;

        DEPLOY_L[0] = Control.TRANSPORT;
        DEPLOY_L[1] = Control.DEPLOY_MODE;
        DEPLOY_L[2] = Control.DEPLOY_WAVE;
        DEPLOY_L[3] = Control.DEPLOY_GAP;
        DEPLOY_L[4] = Control.STEALTH_TARGET;
        DEPLOY_L[5] = Control.DEPLOY_SCOPE;
        DEPLOY_L[6] = Control.DEPLOY_ROD;
        DEPLOY_L[9] = Control.EQUIPMENT_RECOVERY;
        DEPLOY_L[10] = Control.STEALTH_CANCEL;
        DEPLOY_L[11] = Control.STEALTH_COUNT;
        DEPLOY_L[PanelClick.CONFIRM] = Control.DEPLOY_RUN;

        // 开发者面板一行一类、一个设置一格（panel_rules 守则 14，作者 11-17「二元开关不应该设置成两个」）：
        // Bot 与军队｜世界效果（全服）｜队伍｜显示与提示｜性能、诊断与存档；鸣谢在右上角。
        // 敌对队伍一行删掉（作者 11-17「敌对队伍不应该是首领面板的吗」）：首领面板 交战设置 → 地图队伍 改的是同一张敌人表
        Control[][] devRows = {
                {Control.DIFFICULTY, Control.REPERTOIRE, Control.DEV_RECALL, Control.CARPETFALL, Control.BOSS_BLOCKS, Control.DEV_TOTEM},
                {Control.SPOKE, Control.SOUND, Control.EXPLOSION},
                {Control.LEADER, Control.FRIENDLY_FIRE},
                {Control.ITEM_DESCRIPTIONS, Control.JOIN_NOTICE, Control.QUIET_JOIN},
                {Control.MSPT, Control.DEBUG, Control.CONFIG_SCOPE, Control.MIGRATE_LEGACY}};
        for (int r = 0; r < devRows.length; r++) System.arraycopy(devRows[r], 0, DEV_L, r * 9, devRows[r].length);
        DEV_L[CREDITS_CELL] = Control.CREDITS;
        // 爆炸破坏子面板：一个开关一格，顺序照作者原话（掉落物、TNT 矿车、凋零轨道炮）
        EXPLOSION_L[0] = Control.EXPLOSION_DROPS;
        EXPLOSION_L[1] = Control.EXPLOSION_TNT;
        EXPLOSION_L[2] = Control.EXPLOSION_ORBITAL;
        EXPLOSION_L[3] = Control.EXPLOSION_CANNON;
        BOSS_BLOCKS_L[0] = Control.BOSS_PLACE;
        BOSS_BLOCKS_L[1] = Control.BOSS_DIG;

        TPL_L[0] = Control.TPL_PICK;
        TPL_L[8] = Control.TPL_EDIT;
        TPL_L[9] = Control.TPL_SOLDIERS;
        TPL_L[10] = Control.TPL_GENERALS;
        TPL_L[11] = Control.TPL_COMMANDERS;
        TPL_L[12] = Control.TPL_WRAITHS;
        for (int i = 0; i < 9; i++) TPL_L[TPL_POSITION_ROW + i] = Control.TPL_POSITION;
        TPL_L[27] = Control.IDLEFILL;

        for (int i = 0; i < io.github.noncontextual.playerecho.brain.data.Difficulty.Preset.values().length; i++) DIFF[i] = Control.DIFF_PICK;
        for (int i = 0; i < 3; i++) DIFF[9 + i] = Control.DIFF_INFO;

        Control[] cannonRow = {Control.CANNON_PATTERN, Control.CANNON_COUNT, Control.CANNON_HEIGHT, Control.CANNON_DIAMETER, Control.CANNON_CENTRE, null, Control.CANNON_WAVES, Control.CANNON_TEMPLATES};
        System.arraycopy(cannonRow, 0, CANNON_L, 0, cannonRow.length);
        CANNON_L[PanelClick.CONFIRM] = Control.CANNON_FIRE;

        Control[] tntRow = {Control.TNT_WAVES, Control.TNT_GAP, Control.TNT_GATES, Control.TNT_CARTS, Control.TNT_SPEED, Control.TNT_SPREAD, Control.TNT_BATCH};
        System.arraycopy(tntRow, 0, TNT_L, 0, tntRow.length);
        for (int i = 0; i < PanelPresets.SLOTS; i++) {
            CANNON_L[27+i] = Control.ORDNANCE_PRESET;
            TNT_L[27+i] = Control.ORDNANCE_PRESET;
        }
        TNT_L[36] = Control.TNT_STOP;
        CANNON_L[36] = Control.CANNON_STOP; // WCSTOP1213
        TNT_L[PanelClick.CONFIRM] = Control.TNT_FIRE;

        // 交战姿态页（单选，作者 11-08 晚）：三档（leader_orders.json 顺序）· 首要目标；没有确认格
        LeaderOrderSpec spec = LeaderOrderSpec.get();
        for (int i = 0; i < spec.stances.size(); i++) STANCE_L[i] = Control.ST_OPTION;
        STANCE_L[ST_PRIMARY_CELL] = Control.ST_PRIMARY;
        // 移动命令页（单选）：五档（json 顺序 = 按允许的移动由少到多，作者 11-07）
        for (int i = 0; i < spec.orders.size(); i++) MOVE_L[i] = Control.MV_OPTION;
        // 仪态页：三组各占一行（装备 / 朝向 / 动作）
        Control[] ps = {Control.PS_MAIN, Control.PS_OFF, Control.PS_LEFT, Control.PS_RIGHT, Control.PS_ARMOR, Control.PS_FACING, Control.PS_PITCH, Control.PS_JUMP, Control.PS_CROUCH};
        int[] at = {PS_MAIN_CELL, PS_OFF_CELL, PS_LEFT_CELL, PS_RIGHT_CELL, PS_ARMOR_CELL, PS_FACING_CELL, PS_PITCH_CELL, PS_JUMP_CELL, PS_CROUCH_CELL};
        for (int i = 0; i < ps.length; i++) {
            POSTURE_L[at[i]] = ps[i];
            PS_FIELDS.put(ps[i], StanceFlow.POSTURE_FIELDS.get(i));
        }
        POSTURE_L[resetCell(View.POSTURE)] = Control.RESET;
        for (int i = 0; i < PanelPresets.SLOTS; i++) POSTURE_L[PS_PRESET_ROW + i] = Control.PS_PRESET;
        KINDS.put(Control.PS_PRESET, PanelClick.Kind.STATE);
        for (int i = 0; i < StanceFlow.Preset.values().length; i++) PRESET_L[i] = Control.PRESET_OPT;
        INSTANT_L[0] = Control.SPLASH_OPT;
        // 只有仪态页是多属性设置页，有「下一步：选编队」；其余编队属性页单选、没有确认格
        POSTURE_L[View.POSTURE.confirm()] = Control.STEP;

        // 除顶层（主面板、开发者工具）外每页返回在最后一行第一格（守则 7）
        for (View v : View.values()) if (v != View.MAIN && v != View.DEV) layoutOf(v)[v.back()] = Control.BACK;

        KINDS.put(Control.CLOSE_ORDER, PanelClick.Kind.STATE);
        KINDS.put(Control.CLOSE_INTERVAL, PanelClick.Kind.COUNT);
        for (Control c : new Control[]{Control.SPOKE, Control.SOUND, Control.PATROL_PARTICLES,
                Control.DEPLOY_MODE, Control.TRANSPORT, Control.DENSITY, Control.HOVER, Control.TNT_SPEED, Control.IDLEFILL, Control.MSPT, Control.CARPETFALL,
                Control.REPERTOIRE, Control.CONFIG_SCOPE, Control.ITEM_DESCRIPTIONS, Control.DEBUG, Control.FRIENDLY_FIRE, Control.TEAM, Control.POSITION, Control.DEV_RECALL, Control.EXPLOSION_DROPS, Control.EXPLOSION_TNT, Control.EXPLOSION_ORBITAL, Control.EXPLOSION_CANNON, Control.BOSS_PLACE, Control.BOSS_DIG, Control.JOIN_NOTICE, Control.QUIET_JOIN})
            KINDS.put(c, PanelClick.Kind.STATE);
        for (Control c : new Control[]{Control.GATES, Control.LAYERS, Control.INTERVAL, Control.DEPLOY_WAVE, Control.DEPLOY_GAP, Control.CANNON_COUNT, Control.CANNON_HEIGHT, Control.CANNON_DIAMETER,
                Control.TNT_WAVES, Control.TNT_GAP, Control.TNT_GATES, Control.TNT_CARTS, Control.TNT_SPREAD})
            KINDS.put(c, PanelClick.Kind.COUNT);
        for (Control c : new Control[]{Control.SOLDIERS, Control.GENERALS, Control.COMMANDERS, Control.WRAITHS,
                Control.TPL_SOLDIERS, Control.TPL_GENERALS, Control.TPL_COMMANDERS, Control.TPL_WRAITHS, Control.RANK, Control.TPL_RANK, Control.CARD})
            KINDS.put(c, PanelClick.Kind.HEADCOUNT);
        KINDS.put(Control.ORDNANCE_PRESET, PanelClick.Kind.STATE);
        KINDS.put(Control.GATE_PRESET, PanelClick.Kind.STATE);
        KINDS.put(Control.GEN_PRESET, PanelClick.Kind.STATE);
        for (Control c : new Control[]{Control.GATE_RUN, Control.STAGE_RUN, Control.DEPLOY_RUN, Control.CANNON_FIRE, Control.REINFORCE,
                Control.CLEAR_GENERATION, Control.TPL_EDIT, Control.CREDITS, Control.DEV_TOTEM, Control.STAGE, Control.DEPLOY, Control.RETURN_STAGE, Control.WITHDRAW, Control.GATE, Control.CANNON, Control.TNT, Control.TNT_FIRE, Control.TNT_STOP, Control.CANNON_STOP,
                Control.RESET, Control.STEP, Control.GATE_BATCH, Control.GATE_NET, Control.MIGRATE_LEGACY})
            KINDS.put(c, PanelClick.Kind.ACTION);
        for (Control c : new Control[]{Control.DIFF_PICK, Control.ST_OPTION, Control.MV_OPTION, Control.PRESET_OPT, Control.SPLASH_OPT})
            KINDS.put(c, PanelClick.Kind.OPTION);
        for (Control c : new Control[]{Control.STEALTH_COUNT, Control.LEADER, Control.TPL_PICK, Control.DIFF_INFO})
            KINDS.put(c, PanelClick.Kind.INFO);
        for (Control c : new Control[]{Control.STAGE, Control.GATE, Control.CANNON, Control.DEPLOY, Control.TNT, Control.STATUS, Control.TPL_POSITION})
            KINDS.put(c, PanelClick.Kind.EDITABLE);
    }

    /** 这张面板对着的军队：主面板 = 主手信物那支；地狱门 / TNT / 凋零炮页 = 那项技能的军队（pageArmy）。单个编队的列表、草稿按它 */
    final LeaderArmy army;
    /** 这张面板管的全部军队（armies(玩家)，打开时定下）：技能格合在一起，「全部」类的命令发给每一支 */
    final List<LeaderArmy> armies;
    /** 生成页上每支军队占的那一段（别的页只有一段 = army） */
    final List<Section> sections;
    /** PanelSpec 这一次在算哪一格（生成页按格找那一段的军队和草稿）；不在算为 −1 */
    private int specSlot = -1;
    /** 这张面板的格：主面板按军队出（StrikeMainPage.layoutFor），别的页是固定布局 */
    Control[] cells;
    private final SimpleContainer inv;
    final View view;
    private final int page;
    /** 这次绘制里灰掉的格：格号 → 原因（守则 8：做不了的格灰掉写原因，点了只提示原因） */
    private final String[] blocked = new String[PanelClick.SIZE];
    /** 本次 render 放进各格的 PanelCell（put）；后处理按段补说明 */
    private final PanelCell[] slotCells = new PanelCell[PanelClick.SIZE];

    StrikePanel(int syncId, Inventory playerInv, ServerPlayer viewer, View view, int page) {
        this(syncId, playerInv, viewer, new SimpleContainer(view.size()), view, page);
    }

    private StrikePanel(int syncId, Inventory playerInv, ServerPlayer viewer, SimpleContainer inv, View view, int page) {
        super(PanelClick.type(view.rows), syncId, playerInv, inv, view.rows, viewer);
        this.inv = inv;
        this.view = view;
        this.page = page;
        this.armies = armies(viewer);
        this.army = view == View.MAIN ? armies.get(0) : pageArmy(viewer, view);
        this.sections = view == View.ARMY ? sections(armies) : List.of(new Section(army, 0));
        this.cells = view == View.MAIN ? StrikeMainPage.layoutFor(armies.stream().map(a -> a.faction).toList()) : layoutOf(view);
    }

    // ---------------- 面板对着哪支军队（design/army_model.md §6 第 2、3、6 条） ----------------

    /** 玩家 → 他的首领界面现在对着的军队 id。只在内存；下线、读档、测试重置时清（LeaderDispatcher.clearMemory） */
    private static final Map<UUID, String> SELECTED = new HashMap<>();

    /** 这名玩家的首领界面（主面板、它的子页面、编队页、选择箱）现在对着的军队；没定过 = NULL 军 */
    public static LeaderArmy army(ServerPlayer p) {
        String id = SELECTED.get(p.getUUID());
        LeaderArmy a = id == null ? null : LeaderArmy.byId(id);
        return a != null ? a : LeaderArmy.nul();
    }

    public static String faction(ServerPlayer p) {
        return army(p).faction;
    }

    /** 进首领界面的每个入口先定军队：信物右键 = 那件信物的军队，带军队标记的工具 = 工具的军队，面板里点信物格 = 那一支 */
    public static void select(ServerPlayer p, LeaderArmy army) {
        SELECTED.put(p.getUUID(), army.faction);
    }

    /** player 为 null = 全部清掉 */
    public static void clearRuntime() {
        SELECTED.clear();
        DRAFTS.clear();
        GEN_DRAFTS.clear();
        StrikeDeploymentPage.clearDrafts();
        BLOCK_DRAFT.clear();
        StrikeTemplatePage.clearPageState();
        StrikeOrderPage.clearPageState();
        UxOps.clearRuntime();
    }

    public static void forget(UUID player) {
        if (player == null) SELECTED.clear(); else SELECTED.remove(player);
    }

    /**
     * -Dplayerecho.multiArmyPanel=true：一个面板管身上所有信物（11-15 先做的那一版）。作者 11-15 改定「分开，信息格切换」：默认一个面板一支军队，
     * 信息格左键换到下一件信物的军队
     */
    static boolean multiArmy() {
        return "true".equals(SwitchRegistry.property("playerecho.multiArmyPanel"));
    }

    /** 信息格左键：换到身上下一件信物的军队（Tokens.heldArmies 的顺序，到头回第一件）；只有一件为 null */
    static LeaderArmy nextArmy(ServerPlayer p) {
        List<String> held = Tokens.heldArmies(p);
        if (held.size() < 2) return null;
        int i = held.indexOf(army(p).faction);
        return LeaderArmy.of(held.get((i + 1) % held.size()));
    }

    /**
     * 一个面板管身上所有信物的军队（panel_tidy_1115「主面板布局」，作者 11-15）：面板对着的那支（主手信物的）在前，其余按信物位置的顺序。
     * 面板对着的那支没带着（命令入口、信物刚被拿走）= 只有它，点击照旧按「不是领袖」拒绝
     */
    public static List<LeaderArmy> armies(ServerPlayer p) {
        LeaderArmy focus = army(p);
        if (!multiArmy() || FactionDefs.personalArmy(focus.faction)) return List.of(focus);
        List<String> held = Tokens.heldArmies(p);
        if (held.size() < 2 || !held.contains(focus.faction)) return List.of(focus);
        List<LeaderArmy> out = new ArrayList<>(List.of(focus));
        for (String f : held) if (!f.equals(focus.faction)) out.add(LeaderArmy.of(f));
        return out;
    }

    /** 主面板第 2、3 行的技能格，按这个顺序靠左排 */
    static final Control[] ABILITIES = {Control.GATE, Control.TNT, Control.MOB_ORBITAL, Control.CANNON, Control.TOTEM_RECALL};

    static boolean hasAbility(LeaderArmy a, Control c) {
        return switch (c) {
            case GATE -> FactionDefs.declares(a.faction, FactionDefs.Feature.NETHER_GATE);
            case TNT -> LeaderArmy.declaresSkill(a.faction, "tntMinecart");
            case MOB_ORBITAL -> LeaderArmy.declaresSkill(a.faction, "mobOrbital");
            case CANNON -> LeaderArmy.declaresSkill(a.faction, "witherCannon");
            case TOTEM_RECALL -> TotemRecall.available(a);
            default -> false;
        };
    }

    /** 身上有这项技能的军队（同一技能占同一格，这一格只动它们）；顺序同 armies */
    static List<LeaderArmy> holders(List<LeaderArmy> armies, Control c) {
        List<LeaderArmy> out = new ArrayList<>();
        for (LeaderArmy a : armies) if (hasAbility(a, c)) out.add(a);
        return out;
    }

    /** 这一格的技能由哪支军队出（设置页、开火）：有这项技能的第一支；TNT 先挑在开着的门里的那支（矿车从它的门喷）。都没有 = 面板对着的那支 */
    static LeaderArmy holder(List<LeaderArmy> armies, Control c) {
        List<LeaderArmy> h = holders(armies, c);
        if (c == Control.TNT) for (LeaderArmy a : h) if (NullStrike.jobOf(a) != null) return a;
        return h.isEmpty() ? armies.get(0) : h.get(0);
    }

    /** 设置 + 确认页对着哪支军队：地狱门 / TNT / 凋零炮页 = 那项技能的军队，其余 = 面板对着的那支 */
    static LeaderArmy pageArmy(ServerPlayer p, View v) {
        return switch (v) {
            case PORTAL -> holder(armies(p), Control.GATE);
            case TNT -> holder(armies(p), Control.TNT);
            case CANNON -> holder(armies(p), Control.CANNON);
            default -> army(p);
        };
    }

    /** 同一条命令发给面板管的每支军队（每支一条）；回执 = 面板对着的那支的，它失败就不再发 */
    public static CommandResult dispatchEach(ServerPlayer p, String path, String... args) {
        LeaderDispatcher.Issuer is = LeaderDispatcher.Issuer.of(p);
        CommandResult first = null;
        for (LeaderArmy a : armies(p)) {
            CommandResult r = LeaderDispatcher.dispatch(is, LeaderDispatcher.Action.of(a.faction, path, args));
            if (first == null) first = r;
            if (!first.ok()) break;
        }
        return first;
    }

    static LeaderDispatcher.Action withFaction(LeaderDispatcher.Action a, String faction) {
        return new LeaderDispatcher.Action(faction, a.path(), a.args(), a.selector());
    }

    /** 阵营有自己的兵种表（不是用 NULL 的那四行） */
    static boolean ownRoster(String faction) {
        return NullArmy.Rank.roster(faction) != NullArmy.Rank.roster(LeaderArmy.ROOT_KEYED);
    }

    /** 兵种格一行的起点：生成页第 1 行；人物格与模板页的兵种格在第 2 行（§6.2「人物另起一行」） */
    public static final int RANK_ROW = 0, POSITION_ROW = 9, TPL_RANK_ROW = 9;

    public static Control[] templateLayout(LeaderArmy army, ServerPlayer viewer) {
        Control[] cells = TPL_L.clone();
        Arrays.fill(cells, TPL_RANK_ROW, TPL_RANK_ROW + 9, null);
        boolean own = ownRoster(army.faction);
        for (var rank : Roster.of(army, viewer).ranks()) {
            int slot = TPL_RANK_ROW + rank.ordinal();
            cells[slot] = !own && TPL_L[slot] != null ? TPL_L[slot] : Control.TPL_RANK;
        }
        return cells;
    }

    /** 主面板的箱子标题（§6 第 5 条，panel_rules 守则 10 的例外）：只有一个时期的阵营不写时期 */
    public static String mainTitle(LeaderArmy army) {
        if (FactionDefs.personalArmy(army.faction)) return PanelTitle.devTotem(Tokens.holderName(army.faction));
        return army.label() + (FactionDefs.eraCount(army.faction) > 1 ? " " + army.era().label() : "") + " " + PanelTitle.LEADER;
    }

    /** 「阵营（时期）」；只有一个时期的阵营只写阵营 */
    public static String armyName(LeaderArmy a) {
        return a.label() + (FactionDefs.eraCount(a.faction) > 1 ? "（" + a.era().label() + "）" : "");
    }

    public static String mainTitle(List<LeaderArmy> armies) {
        if (armies.size() == 1) return mainTitle(armies.get(0));
        return String.join(" + ", armies.stream().map(LeaderArmy::label).toList()) + " " + PanelTitle.LEADER;
    }

    /** 生成页的一段（panel_tidy_1115「生成页列出所有信物阵营的兵种和人物」）：一支军队的兵种格从 base 起，自己有兵种表的人物格在下一行 */
    public record Section(LeaderArmy army, int base) {
        boolean own() {
            return ownRoster(army.faction);
        }

        int rows() {
            return DevCards.of(this) ? DevCards.ROWS : own() && !SquadPersons.of(army.faction).isEmpty() ? 2 : 1;
        }

        boolean contains(int slot) {
            return slot >= base && slot < base + rows() * 9;
        }
    }

    /** 每支军队一段，自上而下；放不下（超过第 5 行）的不画 */
    public static List<Section> sections(List<LeaderArmy> armies) {
        List<Section> out = new ArrayList<>();
        int base = 0;
        for (LeaderArmy a : armies) {
            Section sec = new Section(a, base);
            if (base + sec.rows() * 9 > PanelClick.BACK) break;
            out.add(sec);
            base += sec.rows() * 9;
        }
        return out.isEmpty() ? List.of(new Section(armies.get(0), 0)) : out;
    }

    static int stagedCount(LeaderArmy army) {
        return Staging.count(NullArmy.stagedCount(army), army == LeaderArmy.nul());
    }

    static int generationRankCell(Section sec, UnitRank rank) { return sec.base() + RANK_ROW + rank.ordinal(); }
    static int generationRankIndex(Section sec, int slot) { return slot - sec.base() - RANK_ROW; }
    static int positionBase(Section sec, int rankCount) {
        return sec.base() + (sec.own() ? POSITION_ROW : Math.min(7, rankCount));
    }

    public static Control[] genLayout(List<Section> secs, ServerPlayer viewer) {
        Control[] l = ARMY.clone();
        for (int i = 0; i < PanelClick.BACK; i++) l[i] = null;
        for (Section sec : secs) {
            if (DevCards.layout(l, sec)) continue;
            var ranks = Roster.of(sec.army(), viewer).ranks();
            for (var rank : ranks) l[generationRankCell(sec, rank)] = !sec.own() && rank.ordinal() < 4 ? ARMY[rank.ordinal()] : Control.RANK;
            int base = positionBase(sec, ranks.size());
            for (int i = 0; i < Math.min(9, SquadPersons.of(sec.army().faction).size()); i++) l[base + i] = Control.POSITION;
        }
        if (secs.size() == 1) Arrays.fill(l, GEN_PRESET_ROW, GEN_PRESET_ROW + PanelPresets.SLOTS, Control.GEN_PRESET);
        else l[GEN_PRESETS_CELL] = Control.GEN_PRESETS;
        return l;
    }

    /** 这一格在生成页哪一段；不在任何一段 = 第一段 */
    Section sectionAt(int slot) {
        for (Section sec : sections) if (sec.contains(slot)) return sec;
        return sections.get(0);
    }

    /** 手上的信物（Tokens.tokenHand，OFFTOKEN1213）是哪支军队的就开哪支的面板；手上不是信物（命令入口）= 身上第一件信物的军队，一件都没有 = NULL 军（点击时按过期拒绝） */
    public static void open(ServerPlayer p) {
        String hand = Tokens.handArmy(p);
        if (hand == null) hand = Tokens.heldArmy(p);
        open(p, hand == null ? LeaderArmy.nul() : LeaderArmy.of(hand));
    }

    public static void open(ServerPlayer p, LeaderArmy army) {
        select(p, army);
        // 重新打开面板结束选点状态（§5.1）
        LeaderClick.cancelPick(p, "已取消下令");
        open(p, View.MAIN, 0);
    }

    public static void openDev(ServerPlayer p) {
        open(p, View.DEV, 0);
    }

    /** 直接打开某张首领面板（子页回上一级、测试用）；设置 + 确认页的草稿保留（守则 7 补充：子属性选完回本页、草稿留着新值） */
    public static void openView(ServerPlayer p, View view) {
        open(p, view, 0);
    }

    /** 从上一级进入设置 + 确认页：草稿从真实状态重新读入 */
    public static void openFeature(ServerPlayer p, View view) {
        beginDraft(p, view);
        open(p, view, 0);
    }

    static void open(ServerPlayer p, View view, int page) {
        if (view == View.MAIN) dropDrafts(p);
        PanelMenu.show(p, Component.literal(view == View.MAIN ? mainTitle(armies(p)) : view.screenTitle()),
                (id, playerInv) -> create(id, playerInv, p, view, page));
    }

    private static StrikePanel create(int id, Inventory inv, ServerPlayer viewer, View view, int page) {
        StrikePanel panel = switch (view) {
            case MAIN -> new StrikeMainPage(id, inv, viewer, page);
            case PORTAL -> new StrikeGatePage(id, inv, viewer, page);
            case ARMY -> new StrikeGenerationPage(id, inv, viewer, page);
            case DEPLOYMENT -> new StrikeDeploymentPage(id, inv, viewer, page);
            case TEMPLATES -> new StrikeTemplatePage(id, inv, viewer, page);
            case DEV -> new StrikeDevPage(id, inv, viewer, page);
            case DIFFICULTY -> new StrikeDifficultyPage(id, inv, viewer, page);
            case EXPLOSION -> new StrikeExplosionPage(id, inv, viewer, page);
            case BOSS_BLOCKS -> new StrikeBossBlocksPage(id, inv, viewer, page);
            case CANNON -> new StrikeCannonPage(id, inv, viewer, page);
            case TNT -> new StrikeTntPage(id, inv, viewer, page);
            case STANCE, MOVE, POSTURE, PRESET, INSTANT -> new StrikeOrderPage(id, inv, viewer, view, page);
        };
        panel.render();
        return panel;
    }

    abstract void renderPage();
    abstract boolean clickPage(int slot, Control control, PanelClick.Click click);

    boolean editDraft(Control control, PanelClick.Click click, int slot) { return false; }

    boolean goBack() {
        return switchTo(view.parent());
    }

    final boolean showSaved(String next) {
        LeaderNotify.actionBar(viewer, "参数已保存。" + next);
        openView(viewer, View.MAIN);
        return true;
    }

    final void draftChosen(String what, View back) {
        draftSettings(viewer).clamp();
        LeaderNotify.actionBar(viewer, what + PanelClick.UNCONFIRMED);
        openView(viewer, back);
    }

    static Control[] layoutOf(View v) {
        return switch (v) {
            case MAIN -> MAIN;
            case PORTAL -> PORTAL;
            case ARMY -> ARMY;
            case DEPLOYMENT -> DEPLOY_L;
            case TEMPLATES -> TPL_L;
            case DEV -> DEV_L;
            case DIFFICULTY -> DIFF;
            case EXPLOSION -> EXPLOSION_L;
            case BOSS_BLOCKS -> BOSS_BLOCKS_L;
            case CANNON -> CANNON_L;
            case TNT -> TNT_L;
            case STANCE -> STANCE_L;
            case MOVE -> MOVE_L;
            case POSTURE -> POSTURE_L;
            case PRESET -> PRESET_L;
            case INSTANT -> INSTANT_L;
        };
    }

    private Control[] layoutRef() {
        return cells;
    }

    /** 这张面板上这个控件在哪一格；这支军队的面板上没有它为 −1 */
    private int cell(Control c) {
        for (int i = 0; i < cells.length; i++) if (cells[i] == c) return i;
        return -1;
    }

    /** 画一格；这支军队的面板上没有这个控件就不画 */
    void put(Control c, PanelCell st) {
        int i = cell(c);
        if (i >= 0) put(i, st);
    }

    public LeaderArmy army() {
        return army;
    }

    /** PanelSpec 用：这一格对着的军队（生成页 = 它那一段的） */
    LeaderArmy specArmy() {
        return view == View.ARMY && specSlot >= 0 ? sectionAt(specSlot).army() : army;
    }

    /** PanelSpec 用：这一格的草稿（生成页 = 它那一段的） */
    StrikeSettings specDraft() {
        return view == View.ARMY && specSlot >= 0 ? draft(sectionAt(specSlot)) : draftSettings(viewer);
    }

    /** 生成页这一段的草稿：面板对着的那支 = 平常那份草稿，其余各一份 */
    StrikeSettings draft(Section sec) {
        if (sec.army() == army) return draftSettings(viewer);
        return GEN_DRAFTS.computeIfAbsent(viewer.getUUID(), k -> new HashMap<>())
                .computeIfAbsent(sec.army().faction, f -> StrikeSettings.copy(NullStrike.settings(viewer, sec.army())));
    }

    /** slot 在它那组控件里的序号（PanelSpec 的 Ctx.index） */
    int groupIndex(Control c, int slot) {
        return switch (c) {
            case DIFF_INFO -> slot - 9;
            case ORDNANCE_PRESET -> slot - 27;
            case GATE_PRESET -> slot - GATE_PRESET_ROW;
            case PS_PRESET -> slot - PS_PRESET_ROW;
            case GATE_BATCH -> slot - BATCH_ROW;
            case TPL_POSITION -> slot - TPL_POSITION_ROW;
            case RANK -> generationRankIndex(sectionAt(slot), slot);
            case POSITION -> {
                var sec = sectionAt(slot);
                yield slot - positionBase(sec, Roster.of(sec.army(), viewer).ranks().size());
            }
            case CARD -> DevCards.index(sectionAt(slot), slot);
            case TPL_RANK -> slot - TPL_RANK_ROW;
            case DIFF_PICK, ST_OPTION, MV_OPTION, PRESET_OPT -> slot;

            default -> 0;
        };
    }

    /** 守则 4、9、16 */
    private String currentValue(Control c, int slot) {
        var spec = c == null ? null : PanelSpec.table(view).get(c);
        if (spec == null || spec.current() == null || namedGeneration(c)) return null;
        int was = specSlot;
        specSlot = slot;
        try {
            return spec.current().apply(new PanelSpec.Ctx(viewer, groupIndex(c, slot), this));
        } finally {
            specSlot = was;
        }
    }

    /** 守则 10、16 */
    private Component currentLine(Control c, int slot) {
        String value = currentValue(c, slot);
        if (value == null) return null;
        Boolean on = view.dev() ? PanelSpec.switchOn(value) : null;
        return PanelLore.stat(PanelSpec.CURRENT_LABEL, value, on != null ? PanelLore.switchColor(on) : (value.contains("战斗中") ? Tone.WARN : Tone.ofValue(value)).color);
    }

    public View view() {
        return view;
    }

    private Control control(int slot) {
        Control[] l = layoutRef();
        return slot >= 0 && slot < l.length ? l[slot] : null;
    }

    /** 人数格（ui_text_pass §30）：光标停在格上按数字键 1–7 直接设成 100–700 */
    public static final java.util.Set<Control> COUNT_CELLS = java.util.EnumSet.of(Control.SOLDIERS, Control.GENERALS, Control.COMMANDERS, Control.WRAITHS,
            Control.TPL_SOLDIERS, Control.TPL_GENERALS, Control.TPL_COMMANDERS, Control.TPL_WRAITHS, Control.RANK, Control.TPL_RANK);

    /** 兵种格对着哪个兵种：具名的四格 = NULL 的四行，RANK / TPL_RANK = 这支军队 roster 的第几行；不是兵种格（或超出 roster）为 null */
    UnitRank rankOf(Control c, int slot) {
        return switch (c) {
            case SOLDIERS, TPL_SOLDIERS -> NullArmy.Rank.SOLDIER;
            case GENERALS, TPL_GENERALS -> NullArmy.Rank.GENERAL;
            case COMMANDERS, TPL_COMMANDERS -> NullArmy.Rank.COMMANDER;
            case WRAITHS, TPL_WRAITHS -> NullArmy.Rank.WRAITH;
            case RANK, TPL_RANK -> {
                var ranks = NullArmy.Rank.roster(sectionAt(slot).army().faction);
                int i = groupIndex(c, slot);
                yield i >= 0 && i < ranks.length ? ranks[i] : null;
            }
            default -> null;
        };
    }
    int preset = -1;
    private String presetNote = "";

    // 空格（黑色玻璃板，含当前方式下不出现的格）点了什么都不做
    @Override
    protected PanelClick.Kind kindAt(int slot) {
        return slot < view.size() && !inv.getItem(slot).is(Items.BLACK_STAINED_GLASS_PANE) ? kind(control(slot)) : null;
    }

    /** 开发者面板不对着军队；首领界面每一下先问信物 */
    @Override
    protected boolean armyBound() {
        return !view.dev();
    }

    @Override
    protected boolean onClick(int slot, PanelClick.Click click) {
        preset = click.key();
        try {
            return click(slot, click);
        } finally {
            if (!presetNote.isEmpty()) LeaderNotify.actionBar(viewer, presetNote);
            preset = -1;
            presetNote = "";
        }
    }

    @Override
    protected void settle() {
        render();
        sendAllDataToRemote();
    }

    public void refresh() {
        render();
        broadcastChanges();
    }

    // ---------------- 草稿（守则 3、6：设置 + 确认页只改草稿，确认才写进设置并执行） ----------------

    private static final Map<UUID, StrikeSettings> DRAFTS = new HashMap<>();
    /** 生成页上别的军队那几段的草稿：玩家 → 军队 id → 草稿 */
    private static final Map<UUID, Map<String, StrikeSettings>> GEN_DRAFTS = new HashMap<>();
    /** 这名玩家设置 + 确认页的草稿（没有就按当前设置建一份） */
    public static StrikeSettings draftSettings(ServerPlayer p) {
        return DRAFTS.computeIfAbsent(p.getUUID(), k -> StrikeSettings.copy(NullStrike.settings(p, army(p))));
    }

    private static void beginDraft(ServerPlayer p, View v) {
        DRAFTS.put(p.getUUID(), StrikeSettings.copy(NullStrike.settings(p, pageArmy(p, v))));
        GEN_DRAFTS.remove(p.getUUID());
        StrikeDeploymentPage.dropDraft(p.getUUID());
    }

    /** 回主面板 = 所有没确认的草稿丢掉（守则：离开流程才丢草稿） */
    static void dropDrafts(ServerPlayer p) {
        DRAFTS.remove(p.getUUID());
        GEN_DRAFTS.remove(p.getUUID());
        StrikeDeploymentPage.dropDraft(p.getUUID());
        StrikeOrderPage.dropDraft(p.getUUID());
        BLOCK_DRAFT.remove(p.getUUID());
    }

    // ---------------- 点击 ----------------

    /** @return true = 本面板已关（换了一张面板或不再是首领），不再绘制 */
    private boolean click(int slot, PanelClick.Click click) {
        if (blocked[slot] != null) {
            LeaderNotify.actionBar(viewer, unavailable(blocked[slot]));
            return false;
        }
        Control c = control(slot);
        String eraNo = eraProblem(c, slot);
        if (eraNo != null) { LeaderNotify.actionBar(viewer, unavailable(eraNo)); return false; }
        if (kind(c) == PanelClick.Kind.INFO) {
            String value = currentValue(c, slot);
            LeaderNotify.actionBar(viewer, "只读：" + inv.getItem(slot).getHoverName().getString() + (value == null ? "" : "：" + value));
            return false;
        }
        if (view.dev() && !Perm.op(viewer)) {
            LeaderNotify.actionBar(viewer, "仅管理员可使用开发者工具");
            viewer.closeContainer();
            return true;
        }
        if (c == Control.BACK && view.top() == null) return goBack();
        if (view.feature() && editDraft(c, click, slot)) {
            render();
            String value = currentValue(c, slot);
            LeaderNotify.actionBar(viewer, inv.getItem(slot).getHoverName().getString() + (value == null ? "" : "：" + value) + PanelClick.UNCONFIRMED);
            return false;
        }
        return clickPage(slot, c, click);
    }

    boolean dispatchAll(List<LeaderDispatcher.Action> acts) {
        return dispatchAll(viewer, acts);
    }

    /** 依次发；有一条失败就停（提示栏说原因） */
    static boolean dispatchAll(ServerPlayer viewer, List<LeaderDispatcher.Action> acts) {
        LeaderDispatcher.Issuer is = LeaderDispatcher.Issuer.of(viewer);
        for (LeaderDispatcher.Action a : acts) {
            if (a == null) continue;
            CommandResult r = LeaderDispatcher.dispatch(is, a);
            if (!r.ok()) {
                LeaderDispatcher.notify(viewer, r);
                return false;
            }
        }
        return true;
    }

    boolean mainAction(String... words) {
        return mainAction(army, words);
    }

    boolean mainAction(LeaderArmy to, String... words) {
        LeaderDispatcher.notify(viewer, LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(viewer),
                LeaderDispatcher.Action.of(to.faction, "faction", words)));
        return false;
    }

    /** 同一条阵营行动发给每一支（每支一条，同命令）；只有一支时与 mainAction 相同，几支时回执按军队写在一行 */
    boolean fanOut(List<LeaderArmy> to, String... words) {
        if (to.size() <= 1) return mainAction(to.isEmpty() ? army : to.get(0), words);
        LeaderDispatcher.Issuer is = LeaderDispatcher.Issuer.of(viewer);
        List<String> said = new ArrayList<>();
        for (LeaderArmy a : to) said.add(a.label() + "：" + LeaderDispatcher.dispatch(is, LeaderDispatcher.Action.of(a.faction, "faction", words)).text());
        LeaderNotify.actionBar(viewer, String.join("；", said));
        return false;
    }

    /** 设置页改过的项发给这一项的其余军队（同一技能占同一格：几支军队的这一项一起改）；keep = 那支军队能不能用这一条 */
    boolean fanSettings(List<LeaderDispatcher.Action> acts, List<LeaderArmy> to, java.util.function.BiPredicate<LeaderArmy, LeaderDispatcher.Action> keep) {
        List<LeaderDispatcher.Action> more = new ArrayList<>();
        for (LeaderArmy o : to) if (o != army) for (LeaderDispatcher.Action a : acts) if (a != null && keep.test(o, a)) more.add(withFaction(a, o.faction));
        return dispatchAll(more);
    }

    // ---------------- 搭路方块（同地形破坏：左键先选材料，再选编队确认） ----------------

    static Item blockItem(BlockPreference preference) {
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.withDefaultNamespace(preference.id));
    }

    static List<String> alsoAll(ServerPlayer player, SquadScope scope) {
        if (!scope.all()) return List.of();
        LeaderArmy selected = army(player);
        return armies(player).stream().filter(a -> a != selected).map(a -> a.faction).toList();
    }

    /**
     * 编队实际用的搭路方块（编队卡片）：单独设置 / 将军池默认黑曜石 / 没单独设的默认（11-08 起原来的全军偏好迁成这个默认，存档键不变）
     */
    public static String squadBlockLabel(LeaderArmy army, int n) {
        BlockPreference set = army.squadBlocks.get(n);
        if (set != null) return set.label + "（单独设置）";
        if (n == Squad.POOL_GENERAL) return BlockPreference.OBSIDIAN.label + "（将军默认）";
        return army.blockPreference.label + "（默认）";
    }

    /** 选方块页的草稿（单选打勾）；回主面板（离开流程）时丢掉 */
    private static final Map<UUID, BlockPreference> BLOCK_DRAFT = new HashMap<>();

    /** 选编队页的任务：键固定（不随方块变），记住上次应用到的编队 */
    private static SquadPanel.Pending blockPending(BlockPreference b, java.util.function.Consumer<SquadPanel.Picked> done, Runnable back) {
        return new SquadPanel.Pending("block", "", "搭路方块", done, back, PanelFlow.APPLY,
                List.of(PanelCell.Line.kv("搭路方块", b.label), PanelCell.Line.intro("全选同时设置全军默认")));
    }

    /** 预选：上次应用到的编队里第一个（编号小的先，未编队池在后）现在用的方块；没应用过 = 没单独设的默认 */
    static BlockPreference rememberedBlock(ServerPlayer viewer) {
        LeaderArmy army = army(viewer);
        SquadPanel.Ui u = SquadPanel.ui(viewer);
        String k = SquadPanel.key(blockPending(army.blockPreference, x -> {}, null));
        List<Integer> ordered = u.rememberedAll.contains(k) ? SquadPanel.list(army, SquadOps.roster(army))
                : Squad.ordered(u.remembered.getOrDefault(k, java.util.Set.of()));
        if (ordered.isEmpty()) return army.blockPreference;
        int n = ordered.getFirst();
        BlockPreference set = army.squadBlocks.get(n);
        return set != null ? set : n == Squad.POOL_GENERAL ? BlockPreference.OBSIDIAN : army.blockPreference;
    }

    /** 主面板「搭路方块」：开一次新流程（草稿 = 上次应用的方块） */
    public static void openBlockPreference(ServerPlayer viewer) {
        if (!LeaderDispatcher.armies(LeaderDispatcher.Issuer.of(viewer)).contains(faction(viewer))) { viewer.closeContainer(); return; }
        BLOCK_DRAFT.put(viewer.getUUID(), rememberedBlock(viewer));
        openBlockPage(viewer);
    }

    /** 选方块页（按内容定行数）：四种方块单选，「✔」= 上次应用的，点一种直接进选编队页；返回回主面板 */
    private static void openBlockPage(ServerPlayer viewer) {
        UUID id = viewer.getUUID();
        var choices = new ArrayList<LeaderChoices.Choice>();
        for (BlockPreference preference : BlockPreference.values())
            choices.add(tick(blockItem(preference), preference.label, () -> BLOCK_DRAFT.get(id) == preference, () -> {
                BLOCK_DRAFT.put(id, preference);
                pickBlockSquads(viewer, preference, () -> openBlockPage(viewer));
            }, "优先使用已有方块；缺少时使用其他可用方块", "选中后选编队"));
        LeaderChoices.single(viewer, PanelTitle.BLOCK, choices, () -> openView(viewer, View.MAIN), true);
    }

    /** 选编队页 →「应用到编队」：全选 = 全军（没单独设的默认 + 列出的全部编队与未编队池）；做完回主面板，失败留在选编队页 */
    private static void pickBlockSquads(ServerPlayer viewer, BlockPreference b, Runnable back) {
        SquadPanel.openPick(viewer, blockPending(b, picked -> {
            LeaderArmy army = army(viewer);
            List<Integer> squads = new ArrayList<>(picked.all() ? SquadPanel.list(army, SquadOps.roster(army)) : Squad.ordered(picked.squads()));
            List<LeaderDispatcher.Action> acts = new ArrayList<>();
            if (picked.all()) acts.add(LeaderDispatcher.Action.set(faction(viewer), SettingKey.BLOCK, b.id));
            // 「全部」= 身上每支军队的全军（panel_tidy_1115）
            for (String o : alsoAll(viewer, picked.scope())) acts.add(LeaderDispatcher.Action.set(o, SettingKey.BLOCK, b.id));
            for (int n : squads) acts.add(LeaderDispatcher.Action.set(faction(viewer), SettingKey.SQUAD_BLOCK, Squad.token(faction(viewer), n), b.id));
            if (!dispatchAll(viewer, acts)) return;
            LeaderNotify.actionBar(viewer, (picked.all() ? "全军" : squads.size() + " 个编队") + " 搭路方块：" + b.label);
            openView(viewer, View.MAIN);
        }, back));
    }

    // ---------------- 地形破坏（11-08 起按编队，同搭路方块：选择页（单选，点了直接进选编队页）→ 选编队页 →「应用到编队」→ 主面板） ----------------

    /** 编队卡片：允许 / 不允许（单独设置 / 跟随全军） */
    public static String squadTerrainLabel(LeaderArmy army, int n) {
        Boolean own = army.squadTerrain.get(n);
        boolean dig = army.digAllowed(n), place = army.placeAllowed(n);
        String label = dig == place ? LeaderDispatcher.terrainLabel(dig)
                : "挖掘 " + LeaderDispatcher.terrainLabel(dig) + " / 放置 " + LeaderDispatcher.terrainLabel(place);
        return label + (own != null || army.squadDig.containsKey(n) || army.squadPlace.containsKey(n) ? "（单独设置）" : "（跟随全军）");
    }

    /** 人数格的新值：普通点击 = 当前 + 步长；数字键 = 100–700 按 NULL 上限 / 指挥官字母收紧（ui_text_pass §30） */
    int count(Position row, LeaderArmy target, boolean template, int step) {
        var v = CountKeys.adjust(viewer, target, row, template, step, preset);
        presetNote = v.note();
        return v.value();
    }

    /** 这一格这一下要发的动作（立即生效的格：主面板小开关、编辑模板）；不发动作的格为 null */
    LeaderDispatcher.Action action(Control c, int slot, PanelClick.Click click) {
        String f = army.faction;
        return switch (c) {
            case SPOKE -> LeaderDispatcher.Action.of(f, "faction", "spokeNight", SpokeNight.on() ? "off" : "on");
            case SOUND -> LeaderDispatcher.Action.of(f, "faction", "deathSound", DeathSound.on() ? "off" : "on");
            case IDLEFILL -> LeaderDispatcher.Action.set(f, SettingKey.IDLEFILL, LeaderArmy.of(f).idlefill ? "off" : "on");
            default -> null;
        };
    }

    /** NULL 军的 id。面板自己不用它（面板对着哪支军队见 army(玩家)），留给直接对 NULL 军发命令的测试 */
    public static final String FACTION = LeaderArmy.ROOT_KEYED;

    boolean switchTo(View v) {
        open(viewer, v, page);
        return true;
    }

    // ---------------- 绘制 ----------------

    void render() {
        if (view == View.ARMY) cells = genLayout(sections, viewer);
        if (view == View.TEMPLATES) cells = templateLayout(army, viewer);
        Arrays.fill(blocked, null);
        Arrays.fill(slotCells, null);
        for (int i = 0; i < view.size(); i++) inv.setItem(i, filler());
        renderPage();
        for (int i = 0; i < view.size(); i++) {
            String no = eraProblem(control(i), i);
            if (no != null) block(i, inv.getItem(i).getHoverName().getString(), no);
        }
        if (layoutRef()[view.back()] == Control.BACK) put(view.back(), back());
        // 守则 16
        Control[] l = layoutRef();
        for (int i = 0; i < view.size(); i++) {
            Control c = l[i];
            if (c == null || inv.getItem(i).is(Items.BLACK_STAINED_GLASS_PANE)) continue;
            specSlot = i;
            var ctx = new PanelSpec.Ctx(viewer, groupIndex(c, i), this);
            ItemStack stack = inv.getItem(i);
            Component cur = currentLine(c, i);
            if (blocked[i] != null) {
                PanelCell cell = PanelCell.of(stack).unavailable(blocked[i]);
                if (cur != null) cell.kv(cur);
                cell.relore();
                continue;
            }
            PanelCell own = slotCells[i] != null && slotCells[i].stack() == stack ? slotCells[i] : PanelCell.of(stack);
            own.prepend(PanelSpec.head(c, ctx, cur)).intro(PanelSpec.defaultNote(c, ctx)).relore();
        }
        specSlot = -1;
    }

    private static boolean namedGeneration(Control control) {
        return control == Control.POSITION;
    }

    /** 灰掉一格（守则 8）：灰色玻璃板 + 原名字 + 原因；点了只提示原因 */
    private String eraProblem(Control control, int slot) {
        if (control == null) return null;
        // 这个阵营哪个时期都没有的东西不在这里灰：那一格根本不画（§6 第 4 条）。这里只管「别的时期有、这个时期没有」
        LeaderArmy a = view == View.ARMY ? sectionAt(slot).army() : army;
        FactionDefs.Era era = a.era();
        // 主面板的技能格：身上有这项技能的军队里有一支这个时期能用就不灰
        if (control == Control.MOB_ORBITAL) return abilityRefusal(Control.MOB_ORBITAL, FactionDefs.Feature.MOB_ORBITAL);
        if (control == Control.TNT) return abilityRefusal(Control.TNT, FactionDefs.Feature.TNT_MINECART);
        if (view == View.TNT && control != Control.BACK) return FactionDefs.Feature.TNT_MINECART.refusal(era);
        if (view != View.DEPLOYMENT) return null;
        if (control == Control.DEPLOY_ROD || control == Control.DEPLOY_RUN)
            return StrikeSettings.transportFeature(draftSettings(viewer).transport).refusal(era);
        if (draftSettings(viewer).transport == StrikeSettings.Transport.STEALTH
                && (control == Control.STEALTH_TARGET || control == Control.STEALTH_COUNT || control == Control.STEALTH_CANCEL))
            return FactionDefs.hornRefusal(a.faction);
        return null;
    }

    private String abilityRefusal(Control c, FactionDefs.Feature f) {
        List<LeaderArmy> h = holders(armies, c);
        if (h.isEmpty()) return f.refusal(army.era());
        for (LeaderArmy a : h) if (f.refusal(a.era()) == null) return null;
        return f.refusal(h.get(0).era());
    }

    /** 这个阵营有没有哪个时期出这个人物（没有 = 生成页上那一格不画） */
    void block(int slot, String name, String reason) {
        put(slot, cell(Items.GRAY_STAINED_GLASS_PANE, name, ChatFormatting.DARK_GRAY));
        blocked[slot] = reason;
    }

    static Component countStat(String label, long n) {
        return countStat(label, n, "");
    }

    static Component countStat(String label, long n, String unit) {
        return PanelLore.stat(label, n + unit, Tone.count(n).color);
    }

    static Item icon(String id) {
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.parse(id));
    }

    static PanelCell switchCell(PanelCell c, String intro, String on, String off, String scope) {
        return c.intro(intro).kv("开", on, Tone.VALUE).kv("关", off, Tone.VALUE).kv("范围", scope, Tone.VALUE);
    }

    static String onOff(boolean on) {
        return on ? "开" : "关";
    }

    // 守则 10
    static Component switchStat(String label, boolean on) {
        return PanelLore.stat(label, onOff(on), PanelLore.switchColor(on));
    }

    static PanelCell presetCell(PanelCell c, List<PanelCell.Line> details, boolean modified) {
        c.rows(details);
        return modified ? c.kv("草稿", "已修改", Tone.VALUE) : c;
    }

    /** 第 5 行九个批次格（守则 16）：开着的亮（✔），写属于哪几支军队、在哪、现在怎样、还有多少待命；关掉后没出完的写还剩几名 */
    void notifyResult(Control control, CommandResult result) {
        var spec = PanelSpec.table(view).get(control);
        if (result.ok() && spec != null && spec.current() != null) {
            render();
            int at = slot(layoutRef(), control);
            String value = currentValue(control, at);
            LeaderNotify.actionBar(viewer, inv.getItem(at).getHoverName().getString() + (value == null ? "" : "：" + value));
        } else LeaderDispatcher.notify(viewer, result);
    }

    // ---------------- 子属性页（作者 11-08 晚：单选，点选项 = 记进上一级草稿、回设置页；返回 = 不记） ----------------

    /** 打勾格：名字前「✔ 」由 LeaderChoices 按 on 画；intro = 简介行 */
    public static LeaderChoices.Choice tick(ItemStack icon, String name, java.util.function.BooleanSupplier on, Runnable pick, String... intro) {
        PanelCell c = cell(icon, name, ChatFormatting.AQUA);
        for (String l : intro) c.intro(l);
        return tick(c, on, pick);
    }

    public static LeaderChoices.Choice tick(Item icon, String name, java.util.function.BooleanSupplier on, Runnable pick, String... intro) {
        return tick(new ItemStack(icon), name, on, pick, intro);
    }

    public static LeaderChoices.Choice tick(PanelCell c, java.util.function.BooleanSupplier on, Runnable pick) {
        return LeaderChoices.Choice.tick(c.left("选中").build(), on, pick);
    }

    static final class Centre {
        TargetKind kind;
        UUID player, entity;
        String name;

        Centre(TargetKind kind, UUID player, UUID entity, String name) {
            this.kind = kind;
            this.player = player;
            this.entity = entity;
            this.name = name;
        }
    }

    /** now = 现在草稿里的中心（画「✔」）；点选项 = 记进设置页草稿、回设置页 */
    static ItemStack namedPlayer(Centre now) {
        PanelCell c = cell(Items.PLAYER_HEAD, "指定玩家", ChatFormatting.AQUA).left("选玩家");
        if (now.kind == TargetKind.PLAYER && now.name != null) c.kv("当前", now.name, Tone.VALUE);
        return c.build();
    }

    private List<ServerPlayer> realPlayers() {
        return viewer.level().getServer().getPlayerList().getPlayers().stream()
                .filter(p -> p != viewer && NullArmy.unitOf(p) == null && !p.getTags().contains(NullArmy.FIGHTER_TAG))
                .sorted(Comparator.comparing(p -> p.getName().getString(), String.CASE_INSENSITIVE_ORDER)).toList();
    }

    /** 选一名玩家（头像，6 行长列表，单选）：点了 = store（记进设置页草稿、回设置页）；返回 = up（回中心页） */
    void openPlayers(String title, Centre now, Runnable up, java.util.function.Consumer<Centre> store) {
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        for (ServerPlayer player : realPlayers()) {
            UUID id = player.getUUID();
            String name = PanelHeads.name(player);
            choices.add(LeaderChoices.Choice.tick(PanelHeads.cell(Kits.playerHead(player), name, false, ChatFormatting.AQUA).left("选为目标")
                    .kv("维度", SquadPanel.worldLabel(WorldScope.id(player)), Tone.VALUE).build(),
                    () -> now.kind == TargetKind.PLAYER && id.equals(now.player),
                    () -> store.accept(new Centre(TargetKind.PLAYER, id, null, name))));
        }
        LeaderChoices.single(viewer, title, choices, up, false);
    }

    public static final UnitRank[] LORE_ORDER = {NullArmy.Rank.SOLDIER, NullArmy.Rank.GENERAL, NullArmy.Rank.COMMANDER, NullArmy.Rank.WRAITH};

    static int slot(Control[] layout, Control c) {
        for (int i = 0; i < layout.length; i++) if (layout[i] == c) return i;
        throw new IllegalArgumentException(c.name());
    }

    private PanelCell back() {
        String to = switch (view) {
            case TEMPLATES -> "模板设置";
            default -> view.parent().title;
        };
        // 去哪写在名字里，「左键：回到上一级」由 PanelSpec 写，说明只补「不保存」（panel_tidy_1115：返回格不写两行「回到」）
        PanelCell c = PanelClick.backButton(PanelLore.tr("nav.back"));
        return view.feature() ? c.intro("回到" + to + "（本页改动不保存）") : c.intro("回到" + to);

    }

    public static ItemStack filler() {
        ItemStack s = new ItemStack(Items.BLACK_STAINED_GLASS_PANE);
        s.set(DataComponents.CUSTOM_NAME, Component.literal(" "));
        s.set(DataComponents.TOOLTIP_DISPLAY, new net.minecraft.world.item.component.TooltipDisplay(true, new java.util.LinkedHashSet<>()));
        return s;
    }

    /** 开发者开关：光效只表示开着，自带光效的图标（成书）关着时也压掉（panel_tidy_1115 第 1 条） */
    static PanelCell devToggle(Item item, String name, boolean on) {
        return cell(item, name, ChatFormatting.AQUA).glint(on).glintForced(on);
    }

    /** 面板格的起手（PanelCell）：图标、名字、名字颜色；说明按段接着写 */
    public static PanelCell cell(Item item, String name, ChatFormatting color) {
        return PanelCell.of(item).name(name, color);
    }

    public static PanelCell cell(ItemStack s, String name, ChatFormatting color) {
        return PanelCell.of(s).name(name, color);
    }

    /** 状态格（守则 4、16 的 2B）：标题只写名词，「当前：值」进键值段第一行 */
    static PanelCell stateCell(Item item, String label, String value, PanelCell.Tone tone, boolean glint) {
        return PanelCell.of(item).name(label, ChatFormatting.AQUA).glint(glint).kv("当前", value, tone);
    }

    /** 首领面板的格都从这里放：记下格的分段，render 的后处理（PanelSpec.head）按段补在前面 */
    void put(int slot, PanelCell c) {
        slotCells[slot] = c;
        inv.setItem(slot, c.build());
    }

    /** 标签加冒号：中文结尾用全角「：」不加空格，英文词后「: 」（panel_rules 冒号规矩，作者 11-19） */
    static String colon(String label) {
        char c = label.isEmpty() ? 'a' : label.charAt(label.length() - 1);
        return label + (c >= '一' && c <= '鿿' || c == '）' || c == '」' || c == '】' ? "：" : ": ");
    }

    /** 按钮点了不会生效时悬停说明第一行的前缀（panel_rules 守则 15，作者 11-17） */
    public static final String UNAVAILABLE = "不可用：";

    public static String unavailable(String reason) {
        return reason == null || reason.startsWith(UNAVAILABLE) ? reason : UNAVAILABLE + reason;
    }

}
