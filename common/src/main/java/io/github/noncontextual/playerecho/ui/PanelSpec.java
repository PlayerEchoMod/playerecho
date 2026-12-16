package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.boss.BossBlockRule;
import io.github.noncontextual.playerecho.army.BotJoinLines;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.SquadPersons;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.army.TeamFriendlyFire;
import io.github.noncontextual.playerecho.deploy.GateBatches;
import io.github.noncontextual.playerecho.deploy.GateRules;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.unit.UnitRank;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.weapons.ExplosionRules;
import io.github.noncontextual.playerecho.weapons.TntBombard;
import io.github.noncontextual.playerecho.weapons.TntPlan;
import io.github.noncontextual.playerecho.weapons.WitherCannon;
import io.github.noncontextual.playerecho.world.SpokeNight;
import io.github.noncontextual.playerecho.world.DeathSound;
import io.github.noncontextual.playerecho.world.CarpetFall;
import io.github.noncontextual.playerecho.world.MsptGuard;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.data.Difficulty;

import java.util.EnumMap;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 首领面板 / 开发者工具每个格的说明（design/ux_package_design.md §2、design/panel_rules.md 守则 2–4）：一张表 Control → {当前值, 默认值, 左键说明, 右键说明, 现在值}。
 * StrikePanel.render 按表补：当前值接在名字后（「名词：当前值」），说明第一行「左键：…」、支持右键的格第二行「右键：…」（类别见 StrikePanel.kind），
 * 设置 + 确认页上改过的格把当前值那行写成「当前：原值 → 新值」，默认值拼进说明「默认值为 Y」（PANELTEXT1212）。
 * 表里缺项的 Control 单元测试失败（UxPackageTest）。
 */
public final class PanelSpec {
    /** 看面板的人、格在组里的序号、面板本身；real = 读真实设置（「现在：」那一边），否则设置 + 确认页上读草稿 */
    public record Ctx(net.minecraft.server.level.ServerPlayer viewer, int index, StrikePanel panel, boolean real) {
        public Ctx(net.minecraft.server.level.ServerPlayer viewer, int index, StrikePanel panel) {
            this(viewer, index, panel, false);
        }

        Ctx asReal() {
            return new Ctx(viewer, index, panel, true);
        }
    }

    /** current 为 null = 没有值的格；now 为 null = 现在值 = current 按真实设置算；left / right = 点击说明 */
    public record Spec(Function<Ctx, String> current, Function<Ctx, String> def, String left, String right, Function<Ctx, String> now) {
    }

    /** Main gate action uses saved parameters; right click is reserved for editing. */
    public static final String GATE_PAGE_HINT = "打开地狱门页（设个人去向、管预设与开关各批）";

    /** 首页地狱门格「开着」一行：没开着的批只写 0 / 9 批 */
    public static String gateOpenLine(int open, int networked) {
        return open + " / " + GateBatches.MANUAL + " 批" + (open == 0 ? "" : "（联网 " + networked + " 批）");
    }
    /** 主面板 TNT 矿车轰炸格的左键（同地狱门格：左键按保存的参数执行，右键编辑）：没在轰炸 = 按当前参数轰炸，轰炸中 = 停止 */
    static final String TNT_OPEN_HINT = "按当前参数轰炸", TNT_STOP_HINT = "停止轰炸";

    static final boolean DEFAULT_SOUND = true, DEFAULT_SPOKE = false;
    public static final Map<StrikePanel.Control, Spec> LEADER = new EnumMap<>(StrikePanel.Control.class), DEV = new EnumMap<>(StrikePanel.Control.class);
    private static Map<StrikePanel.Control, Spec> into = LEADER;

    private static void put(StrikePanel.Control c, Function<Ctx, String> current, Supplier<String> def, String left, String right) {
        into.put(c, new Spec(current, def == null ? null : x -> def.get(), left, right, null));
    }

    private static void put(StrikePanel.Control c, String left) {
        put(c, null, null, left, null);
    }

    private static void putF(StrikePanel.Control c, Function<Ctx, String> current, Function<Ctx, String> def, String left, String right) {
        into.put(c, new Spec(current, def, left, right, null));
    }

    /** 编队属性页：值 = 草稿，现在 = 打开时所选编队的真实状态 */
    private static void putNow(StrikePanel.Control c, Function<Ctx, String> current, Function<Ctx, String> now, String left, String right) {
        into.put(c, new Spec(current, null, left, right, now));
    }

    public static Map<StrikePanel.Control, Spec> table(StrikePanel.View v) {
        return v.dev() ? DEV : LEADER;
    }

    /** 属性页流程里一项的值：base = 打开时的真实状态（「现在：」），否则草稿；不在流程里为空串 */
    private static String flow(Ctx c, StanceFlow.Field f, boolean base) {
        StanceFlow fl = StrikeOrderPage.flow(c.viewer());
        return fl == null ? "" : (base ? fl.base : fl.draft()).value(f);
    }

    /** 设置 + 确认页读草稿，其余（与「现在：」那一边）读真实设置 */
    private static StrikeSettings s(Ctx c) {
        if (c.panel() == null) return NullStrike.settings(c.viewer(), StrikePanel.army(c.viewer()));
        return !c.real() && c.panel().view().feature() ? c.panel().specDraft() : NullStrike.settings(c.viewer(), c.panel().specArmy());
    }

    /** 这一格的命令发给哪支军队：这张面板上这一格对着的那一支（生成页按段，技能页按技能的军队） */
    private static String f(Ctx c) {
        return c.panel() != null ? c.panel().specArmy().faction : StrikePanel.faction(c.viewer());
    }

    private static StrikeSettings d() {
        return new StrikeSettings();
    }

    private static String onOff(boolean b) {
        return b ? "开" : "关";
    }

    /** onOff 的反查；不是开关值 = null */
    static Boolean switchOn(String value) {
        return "开".equals(value) ? Boolean.TRUE : "关".equals(value) ? Boolean.FALSE : null;
    }

    static {
        String plus = "+1", minus = "−1", next = "下一个", prev = "上一个", tog = "切换";
        put(StrikePanel.Control.CLEAR_GENERATION, "本页数量清零");
        put(StrikePanel.Control.TRANSPORT, c -> s(c).transport.label, () -> d().transport.label, next, prev);
        put(StrikePanel.Control.DEPLOY_RUN, "保存参数，不出兵或绑定");
        put(StrikePanel.Control.MOB_ORBITAL, "选择钓竿");
        put(StrikePanel.Control.STEALTH_TARGET, c -> StrikeDeploymentPage.stealthTargetLabel(c.viewer(), c.real()), null, "选择目标", null);
        put(StrikePanel.Control.STEALTH_CANCEL, "打开解除分配页");
        put(StrikePanel.Control.STEALTH_COUNT, c -> StealthDeployment.ready(c.viewer(), c.panel().army().faction) + " 名", null, "只读", null);
        put(StrikePanel.Control.EQUIPMENT_RECOVERY, c -> EquipmentEscrow.recoveryCount(c.viewer()) == 0 ? "无" : EquipmentEscrow.recoveryCount(c.viewer()) + " 件", null,
                "选择角色", null);
        put(StrikePanel.Control.WITHDRAW, "打开遣散页");
        put(StrikePanel.Control.RETURN_STAGE, "选择编队");
        put(StrikePanel.Control.DEPLOY_WAVE, c -> s(c).deployWave + " 名", () -> d().deployWave + " 名", plus, minus);
        put(StrikePanel.Control.DEPLOY_GAP, c -> s(c).deployGap + " tick", () -> d().deployGap + " tick", plus, minus);
        put(StrikePanel.Control.SHAPE, c -> NullStrike.shapeLabel(s(c).shape), () -> NullStrike.shapeLabel(d().shape), "选择形状", null);
        put(StrikePanel.Control.GATES, c -> s(c).gates + " 座", () -> d().gates + " 座", plus, minus);
        put(StrikePanel.Control.LAYERS, c -> s(c).layers + " 层", () -> d().layers + " 层", plus, minus);
        put(StrikePanel.Control.INTERVAL, c -> s(c).interval + " tick", () -> d().interval + " tick", plus, minus);
        put(StrikePanel.Control.PLACEMENT, c -> s(c).placement.label, () -> d().placement.label, "选择放置", null);
        put(StrikePanel.Control.HOVER, c -> s(c).hoverHeight.label, () -> d().hoverHeight.label, next, prev);
        put(StrikePanel.Control.DENSITY, c -> s(c).density.label, () -> d().density.label, next, prev);
        put(StrikePanel.Control.CENTRE, c -> NullStrike.targetLabel(c.viewer().level().getServer(), s(c)), null, "选择中心", null);
        put(StrikePanel.Control.SOLDIERS, c -> s(c).count(NullArmy.Rank.SOLDIER) + " 名", null, plus, minus);
        put(StrikePanel.Control.GENERALS, c -> s(c).count(NullArmy.Rank.GENERAL) + " 名", null, plus, minus);
        put(StrikePanel.Control.COMMANDERS, c -> s(c).count(NullArmy.Rank.COMMANDER) + " 名", null, plus, minus);
        put(StrikePanel.Control.WRAITHS, c -> s(c).count(NullArmy.Rank.WRAITH) + " 名", null, plus, minus);
        // 作者 11-11：_slicee 与 ________ 都是「生成 1 名 / 不生成」的单人格，写法一致（同一行其它格是「N 名」）
        put(StrikePanel.Control.DEPLOY_MODE, c -> s(c).cadence(GateRules.forFaction(f(c))).brief, null, next, prev);
        put(StrikePanel.Control.ARMY_TERRAIN, "选择地形破坏");
        put(StrikePanel.Control.TOTEM_RECALL, "选择编队");
        put(StrikePanel.Control.QUICK_FOLLOW, null, null, "选择跟随首领的编队", "编辑本次跟随目标");
        put(StrikePanel.Control.QUICK_HOLD, "选择驻扎的编队");
        put(StrikePanel.Control.QUICK_CEASEFIRE, "选择停火的编队");
        put(StrikePanel.Control.MOVE_STAND, "选择编队并确认坚守原地");
        put(StrikePanel.Control.MOVE_HOLD, "选编队，再在世界中选点");
        put(StrikePanel.Control.MOVE_FOLLOW, "选择跟随目标，再选编队");
        put(StrikePanel.Control.MOVE_PATROL, "选编队，再在世界中画路线");
        put(StrikePanel.Control.MOVE_FREE, "选编队，再在世界中选点");
        // 地狱门分批（restock_gates_auto_1115 二，作者 11-15「外界左键不再确认 / 关闭」）：主面板这一格只进地狱门页，开关在页上的批次格
        put(StrikePanel.Control.GATE, c -> null, null, GATE_PAGE_HINT, null);
        put(StrikePanel.Control.GATE_PRESET, null, null, "载入本格参数到上面三行", "保存上面三行参数到本格");
        put(StrikePanel.Control.GATE_BATCH, "开 / 关这一批");
        put(StrikePanel.Control.GATE_RUN, "保存参数，不开关门");
        put(StrikePanel.Control.GATE_NET, "打开门网设置");
        put(StrikePanel.Control.CLOSE_ORDER, c -> s(c).closeOrder.label, () -> d().closeOrder.label, next, prev);
        put(StrikePanel.Control.CLOSE_INTERVAL, c -> s(c).closeInterval + " tick", () -> d().closeInterval + " tick", plus, minus);
        put(StrikePanel.Control.STAGE, c -> StrikeCards.requested(c.viewer(), StrikePanel.army(c.viewer()), s(c)) + " 名", null, "按当前数量生成", "编辑生成参数");
        put(StrikePanel.Control.STAGE_RUN, "按本页草稿生成");
        put(StrikePanel.Control.REINFORCE, "按缺额填进本页");
        put(StrikePanel.Control.AUXILIARIES, "选择外援");
        put(StrikePanel.Control.CARD, c -> cardCount(c) + (card(c) != null && card(c).startsWith(StrikeSettings.TEMPLATE_PREFIX) ? " 份编成" : " 名"), null, plus, minus);
        put(StrikePanel.Control.ADD_CARD, "选择卡");
        // 单军队面板和多军队的预设子页共用同一个预设按钮，由该按钮生成点击说明。
        put(StrikePanel.Control.GEN_PRESET, null);
        put(StrikePanel.Control.GEN_PRESETS, "选择军队");
        put(StrikePanel.Control.DEPLOY, null, null, "向上次确认的编队出兵", "编辑参数和出兵范围");
        put(StrikePanel.Control.DEPLOY_SCOPE, c -> DeployShortcut.label(c.viewer(), c.panel().army()), null, "选择并保存编队", null);
        put(StrikePanel.Control.DEPLOY_ROD, "选择珍珠竿并绑定编队");
        // 信息格（作者 11-15「分开，信息格切换」）：左键换到下一件信物的军队，右键进「特殊角色自动技能」子页（special_role_autoskills_1210），Shift + 左键看各编队
        put(StrikePanel.Control.STATUS, "换到下一件信物的军队");
        put(StrikePanel.Control.PATROL_PARTICLES, c -> onOff(UxSettings.patrolParticles(c.viewer().getUUID())), null, tog, tog);
        // 凋零轨道炮（design/wither_cannon.md；panel_rules 主面板：点了进它的设置 + 确认页，确认才开火）
        put(StrikePanel.Control.CANNON, null, null, "按当前参数开炮", "编辑开炮参数");
        put(StrikePanel.Control.CANNON_FIRE, "保存参数并开炮");
        put(StrikePanel.Control.ORDNANCE_PRESET, null, null, "载入本页草稿", "保存本页参数");
        put(StrikePanel.Control.TNT_STOP, "停止当前任务");
        put(StrikePanel.Control.CANNON_STOP, "停止打击"); // WCSTOP1213
        put(StrikePanel.Control.CANNON_PATTERN, c -> s(c).cannon.pattern.label, () -> d().cannon.pattern.label, "选择图样", null);
        putF(StrikePanel.Control.CANNON_COUNT, c -> s(c).cannon.count() + " 发", c -> d().cannon.count(s(c).cannon.pattern) + " 发", "+100", "−100");
        putF(StrikePanel.Control.CANNON_HEIGHT, c -> "+" + s(c).cannon.heightOffset() + " 格", c -> "+0 格", "+8 格", "−8 格");
        putF(StrikePanel.Control.CANNON_DIAMETER, c -> s(c).cannon.diameter() + " 格", c -> d().cannon.diameter(s(c).cannon.pattern) + " 格", "+4 格", "−4 格");
        put(StrikePanel.Control.CANNON_CENTRE, c -> WitherCannon.targetLabel(c.viewer().level().getServer(), s(c).cannon), null, "选择中心", null);
        put(StrikePanel.Control.CANNON_WAVES, c -> s(c).cannon.waves().size() + " 波（" + s(c).cannon.tracking.label + "）", () -> "1 波（锁定首发坐标）", "编排波次序列", null);
        put(StrikePanel.Control.CANNON_TEMPLATES, null, null, "选择内置模板", null);
        // TNT 矿车轰炸（design/tnt_minecart.md §2；主面板：点了进它的设置 + 确认页，确认才轰炸；轰炸中点了直接停止）
        put(StrikePanel.Control.TNT, null, null, TNT_OPEN_HINT, "编辑轰炸参数");
        put(StrikePanel.Control.TNT_FIRE, "保存参数并开始轰炸");
        put(StrikePanel.Control.TNT_WAVES, c -> s(c).tnt.waves + " 波", () -> d().tnt.waves + " 波", plus, minus);
        put(StrikePanel.Control.TNT_GAP, c -> s(c).tnt.gap + " tick", () -> d().tnt.gap + " tick", plus, minus);
        put(StrikePanel.Control.TNT_GATES, c -> TntPlan.gatesLabel(s(c).tnt.gates), () -> TntPlan.gatesLabel(d().tnt.gates), plus, minus);
        put(StrikePanel.Control.TNT_CARTS, c -> s(c).tnt.carts + " 辆", () -> d().tnt.carts + " 辆", plus, minus);
        put(StrikePanel.Control.TNT_SPEED, c -> TntPlan.speedLabel(s(c).tnt.speed), () -> TntPlan.speedLabel(d().tnt.speed), next, prev);
        put(StrikePanel.Control.TNT_SPREAD, c -> s(c).tnt.spread + "°", () -> d().tnt.spread + "°", plus, minus);
        put(StrikePanel.Control.TNT_BATCH, c -> TntPlan.batchLabel(s(c).tnt.batch), () -> TntPlan.batchLabel(d().tnt.batch), "选择使用哪批地狱门", null);
        put(StrikePanel.Control.BACK, "回到上一级");
        // 主面板第 3 行（stance_v3 §7）：编队的五格，各进自己的属性页（下一步 → 选编队 → 应用到编队）
        put(StrikePanel.Control.STANCE, "打开交战姿态页");
        put(StrikePanel.Control.MOVE, "打开移动命令页");
        put(StrikePanel.Control.POSTURE, "打开仪态页");
        put(StrikePanel.Control.PRESET, "打开预设页");
        put(StrikePanel.Control.INSTANT, "打开即时指令页");
        put(StrikePanel.Control.SQUADS, "打开编队界面");
        put(StrikePanel.Control.ENGAGE, "打开敌人设置");
        put(StrikePanel.Control.BLOCKS, "选择材料，再选编队");
        // 属性页（草稿；最后一步在选编队页「应用到编队」/「执行」）
        put(StrikePanel.Control.ST_OPTION, "选中并选编队");
        putNow(StrikePanel.Control.ST_PRIMARY, c -> flow(c, StanceFlow.Field.PRIMARY, false), c -> flow(c, StanceFlow.Field.PRIMARY, true), "选择首要目标", null);
        put(StrikePanel.Control.MV_OPTION, "选中并往下走");
        for (var e : StrikePanel.PS_FIELDS.entrySet()) {
            StanceFlow.Field f = e.getValue();
            putNow(e.getKey(), c -> flow(c, f, false), c -> flow(c, f, true), "选择" + f.label, null);
        }
        put(StrikePanel.Control.PS_PRESET, null, null, "载入到本页草稿", "保存本页草稿");
        put(StrikePanel.Control.PRESET_OPT, "选中并选编队");
        put(StrikePanel.Control.SPLASH_OPT, "选中并选编队");
        put(StrikePanel.Control.RESET, "本页各项设回默认");
        put(StrikePanel.Control.STEP, PanelFlow.NEXT_SQUADS);
        // 编辑模板（设置页：每格立即写模板）
        put(StrikePanel.Control.IDLEFILL, c -> onOff(StrikePanel.army(c.viewer()).idlefill), null, tog, tog);
        put(StrikePanel.Control.TPL_PICK, c -> {
            var template = selectedTemplate(c);
            return template == null ? "无" : template.name();
        }, null,
                "只读", null);
        put(StrikePanel.Control.TPL_SOLDIERS, null, null, plus, minus);
        put(StrikePanel.Control.TPL_GENERALS, null, null, plus, minus);
        put(StrikePanel.Control.TPL_COMMANDERS, null, null, plus, minus);
        put(StrikePanel.Control.TPL_WRAITHS, null, null, plus, minus);
        put(StrikePanel.Control.TPL_POSITION, null, null, "加入 / 移出", "选择 Bot");
        put(StrikePanel.Control.TPL_RANK, null, null, plus, minus);
        put(StrikePanel.Control.RANK, c -> rank(c) == null ? "0 名" : s(c).count(rank(c)) + " 名", null, plus, minus);
        put(StrikePanel.Control.POSITION, c -> accountCount(c) + " 名", null, plus, minus);
        put(StrikePanel.Control.TPL_EDIT, "点两次 删除");

        // ---------------- 开发者工具（0.8.1，design/leader_vs_devtool.md） ----------------
        into = DEV;
        put(StrikePanel.Control.BACK, "回到开发者工具");
        put(StrikePanel.Control.CREDITS, "在聊天栏列出");
        put(StrikePanel.Control.DEV_TOTEM, "领取图腾");
        put(StrikePanel.Control.SOUND, c -> onOff(DeathSound.on()), () -> onOff(DEFAULT_SOUND), tog, tog);
        put(StrikePanel.Control.SPOKE, c -> onOff(SpokeNight.on()), () -> onOff(DEFAULT_SPOKE), tog, tog);
        put(StrikePanel.Control.DEV_RECALL, c -> onOff(DevTools.devAbility("totemRecall")), () -> onOff(false), tog, tog);
        put(StrikePanel.Control.LEADER, "只读");
        put(StrikePanel.Control.FRIENDLY_FIRE, c -> TeamFriendlyFire.state(c.viewer().level().getServer().getScoreboard()).label, () -> TeamFriendlyFire.State.OPEN.label,
                tog, tog);
        put(StrikePanel.Control.ITEM_DESCRIPTIONS, c -> onOff(DevTools.itemDescriptions), () -> onOff(true), tog, tog);
        put(StrikePanel.Control.CONFIG_SCOPE, c -> WorldState.configurationScope(), () -> "存档共享", tog, tog);
        put(StrikePanel.Control.MIGRATE_LEGACY, "迁移旧版配置");
        put(StrikePanel.Control.MSPT, c -> onOff(MsptGuard.STATE.enabled), () -> onOff(false), tog, tog);
        put(StrikePanel.Control.CARPETFALL, c -> onOff(CarpetFall.fakeFall()), () -> onOff(false), tog, tog);
        // 作者 11-15：凋零轨道炮 / TNT 矿车的爆炸地形与掉落物搬进开发者面板（ExplosionRules；11-18 起三个开关默认都关）
        // 作者 11-17「爆炸破坏点进去分为 破坏掉落物开关，tnt 矿车破坏开关……凋零轨道炮破坏开关」（panel_rules 守则 14）
        put(StrikePanel.Control.EXPLOSION, "打开爆炸破坏设置");
        put(StrikePanel.Control.BOSS_BLOCKS, "打开 Boss 战 Bot 方块破坏设置");
        put(StrikePanel.Control.BOSS_PLACE, c -> onOff(BossBlockRule.PLACE.enabled), () -> onOff(true), tog, tog);
        put(StrikePanel.Control.BOSS_DIG, c -> onOff(BossBlockRule.DIG.enabled), () -> onOff(true), tog, tog);
        put(StrikePanel.Control.EXPLOSION_DROPS, c -> onOff(ExplosionRules.drops), () -> onOff(false), tog, tog);
        put(StrikePanel.Control.EXPLOSION_TNT, c -> onOff(ExplosionRules.tntTerrain), () -> onOff(false), tog, tog);
        put(StrikePanel.Control.EXPLOSION_ORBITAL, c -> onOff(ExplosionRules.orbitalTerrain), () -> onOff(false), tog, tog);
        put(StrikePanel.Control.EXPLOSION_CANNON, c -> onOff(ExplosionRules.cannonTerrain), () -> onOff(false), tog, tog);
        put(StrikePanel.Control.JOIN_NOTICE, c -> onOff(JoinNotice.enabled), () -> onOff(true), tog, tog);
        put(StrikePanel.Control.QUIET_JOIN, c -> onOff(BotJoinLines.enabled), () -> onOff(true), tog, tog);
        put(StrikePanel.Control.DEBUG, c -> onOff(InputSession.debug), () -> onOff(false), tog, tog);
        put(StrikePanel.Control.REPERTOIRE, c -> io.github.noncontextual.playerecho.brain.assign.Repertoire.current().label(), () -> io.github.noncontextual.playerecho.brain.assign.Repertoire.DEFAULT.label(),
                tog, tog);
        put(StrikePanel.Control.DIFFICULTY, c -> Difficulty.current().label, () -> Difficulty.DEFAULT.label, "选择难度", null);
        put(StrikePanel.Control.DIFF_PICK, "设为这一档");
        putF(StrikePanel.Control.DIFF_INFO, c -> UxSettings.pct(Difficulty.current().p[c.index()]), c -> UxSettings.pct(Difficulty.DEFAULT.p[c.index()]), "只读", null);
    }

    private PanelSpec() {}

    private static UnitRank rank(Ctx c) {
        UnitRank[] roster = NullArmy.Rank.roster(f(c));
        return c.index() >= 0 && c.index() < roster.length ? roster[c.index()] : null;
    }

    private static int accountCount(Ctx c) {
        return person(c) == null ? 0 : s(c).positions.stream().filter(row -> !row.value().reserve()
                && person(c).id().equals(row.aux())).mapToInt(Position::count).sum();
    }

    private static SquadPersons.Person person(Ctx c) {
        var persons = SquadPersons.of(f(c));
        return c.index() >= 0 && c.index() < persons.size() ? persons.get(c.index()) : null;
    }

    private static String card(Ctx c) {
        var cards = s(c).cards();
        return c.index() >= 0 && c.index() < cards.size() ? cards.get(c.index()) : null;
    }

    private static int cardCount(Ctx c) {
        String key = card(c);
        return key == null ? 0 : key.startsWith(StrikeSettings.TEMPLATE_PREFIX) ? 1 : s(c).quantity(key);
    }

    private static SquadTemplates.Template selectedTemplate(Ctx c) {
        return c.panel() instanceof StrikeTemplatePage page ? page.selected() : null;
    }

    /** 说明里的「默认值为 Y」（人数格不写：0 = 没选，写默认没意义）；没有默认值为 null */
    static String defaultNote(StrikePanel.Control c, Ctx ctx) {
        if (StrikePanel.kind(c) == PanelClick.Kind.HEADCOUNT) return null;
        Spec s = table(ctx.panel().view()).get(c);
        if (s == null || s.def() == null) return null;
        String def = s.def().apply(ctx);
        return def == null ? null : "默认值为 " + def;
    }

    /** 设置 + 确认页上改过的格：当前值那行的「原值 → 新值」；没改或不是这种页为 null */
    static String changeValue(StrikePanel.Control c, Ctx ctx) {
        if (!ctx.panel().view().feature()) return null;
        Spec s = table(ctx.panel().view()).get(c);
        if (s == null || s.current() == null) return null;
        String draft = s.current().apply(ctx), now = s.now() != null ? s.now().apply(ctx) : s.current().apply(ctx.asReal());
        return java.util.Objects.equals(draft, now) ? null : now + " → " + draft;
    }

    /** 说明开头的点击说明（守则 2）：第一行「左键：…」，状态 / 数量格第二行「右键：…」；几行用 "\n" 连起来 */
    static String[] leftRight(StrikePanel.Control c, Ctx ctx) {
        Spec s = table(ctx.panel().view()).get(c);
        if (s == null) return null;
        String left = s.left(), right = s.right();
        if (c == StrikePanel.Control.CARD && card(ctx) != null && card(ctx).startsWith(StrikeSettings.TEMPLATE_PREFIX)) {
            left = "每次召一份（不可增减）";
            right = "移出本页";
        }
        if (c == StrikePanel.Control.TPL_PICK && selectedTemplate(ctx) == null) left = "只读（先新建模板）";
        if (c == StrikePanel.Control.STATUS) right = "设置特殊角色自动技能";
        if ((c == StrikePanel.Control.GATE_PRESET || c == StrikePanel.Control.ORDNANCE_PRESET)
                && ctx.panel().getSlot(StrikePanel.GATE_PRESET_ROW + ctx.index()).getItem().is(net.minecraft.world.item.Items.GRAY_DYE))
            left="尚未保存，无法载入";
        if (c == StrikePanel.Control.PS_PRESET
                && ctx.panel().getSlot(StrikePanel.PS_PRESET_ROW + ctx.index()).getItem().is(net.minecraft.world.item.Items.GRAY_DYE))
            left = "尚未保存，无法载入";
        if (c == StrikePanel.Control.GATE_BATCH) left = GateBatches.manual(ctx.viewer().getUUID(), ctx.panel().army(), ctx.index() + 1) == null ? "按照上面三行参数开这批门" : "关这一批，没出的 Bot 回待命";
        if (c == StrikePanel.Control.GATE_BATCH && GateBatches.manual(ctx.viewer().getUUID(), ctx.panel().army(), ctx.index() + 1) != null) right = "切换这批门的网络与我的个人去向";
        if (c == StrikePanel.Control.TNT) left = TntBombard.running(ctx.viewer()) ? TNT_STOP_HINT : TNT_OPEN_HINT;
        // DEP1206 B3：左键 = 上一次
        if (c == StrikePanel.Control.DEPLOY) left = switch (s(ctx).transport) {
            case GATE -> "向上次确认的编队出兵";
            case PEARL -> "空投送竿绑上一次的编队，放进主手";
            case STEALTH -> FactionDefs.deployFromTokenPanel(f(ctx)) ? "投送已分配的编队" : FactionDefs.horn(f(ctx)).label() + "装上上一次的分配";
        };
        if (c == StrikePanel.Control.DEPLOY && s(ctx).transport != StrikeSettings.Transport.GATE)
            right = FactionDefs.declares(f(ctx), FactionDefs.Feature.NETHER_GATE) ? "编辑参数，可改为地狱门出兵" : "编辑隐身投送参数";
        if (c == StrikePanel.Control.DEPLOY_ROD && s(ctx).transport == StrikeSettings.Transport.STEALTH)
            left = FactionDefs.deployFromTokenPanel(f(ctx)) ? "选择投送编队" : "选择编队并分配给号角";
        return new String[]{left, right};
    }

    /** 首领面板后处理排在格自己说明前面的段（守则 2、4、16）：当前值那行（改过 = 「原值 → 新值」）、点法；「默认值为 Y」由 StrikePanel 接在说明末尾 */
    static PanelCell head(StrikePanel.Control c, Ctx ctx, net.minecraft.network.chat.Component current) {
        PanelCell head = PanelCell.text();
        String change = changeValue(c, ctx);
        if (change != null) head.rows(java.util.List.of(PanelCell.Line.kv(CURRENT_LABEL, change, PanelCell.Tone.VALUE)));
        else if (current != null) head.kv(current);
        String[] lr = leftRight(c, ctx);
        if (lr != null) PanelClick.hints(head, StrikePanel.kind(c), lr[0], lr[1]);
        return head;
    }

    /** 与 StrikePanel.currentLine 同一个标签 */
    static final String CURRENT_LABEL = "当前";

}
