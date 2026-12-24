package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.Hostility;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.SettingCommands;
import io.github.noncontextual.playerecho.army.SquadSelectors;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.LeaderOrderSpec;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Roster;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.deploy.DeployBusy;
import io.github.noncontextual.playerecho.deploy.GateArmy;
import io.github.noncontextual.playerecho.deploy.GateBatches;
import io.github.noncontextual.playerecho.deploy.GateRules;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.PearlDeployment;
import io.github.noncontextual.playerecho.deploy.PearlRodStorage;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.TntDeployment;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.weapons.MobOrbital;
import io.github.noncontextual.playerecho.weapons.TntBombard;
import io.github.noncontextual.playerecho.weapons.TntPlan;
import io.github.noncontextual.playerecho.weapons.WitherCannon;
import io.github.noncontextual.playerecho.world.MsptGuard;
import io.github.noncontextual.playerecho.world.BlockPreference;
import io.github.noncontextual.playerecho.ui.PanelCell.Tone;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class StrikeMainPage extends StrikePanel {
    private static final String DEPLOY_ACTION = "deploy";
    private BlockPreference displayedBlock;

    StrikeMainPage(int id, Inventory inv, ServerPlayer viewer, int page) {
        super(id, inv, viewer, View.MAIN, page);
    }

    // summon_v2 SV2.4 #5; generation_1206 G5b
    public static Control[] layoutFor(List<String> factions) {
        Control[] layout = MAIN.clone();
        Arrays.fill(layout, GATE_CELL, STANCE_CELL, null);
        int abilitySlot = GATE_CELL;
        for (Control control : ABILITIES) {
            boolean available = false;
            for (String faction : factions) available |= hasAbility(LeaderArmy.of(faction), control);
            if (available) layout[abilitySlot++] = control;
        }
        return layout;
    }

    @Override
    boolean clickPage(int slot, Control c, PanelClick.Click click) {
        switch (c) {
            // Main actions use saved parameters; editors only save their drafts.
            case STAGE -> {
                if (click.right()) { openFeature(viewer, View.ARMY); return true; }
                // 身上每支军队按各自的生成设置生成进自己的军队（panel_tidy_1115）
                if (armies.size() <= 1 && stageProblem(army) != null) { LeaderNotify.actionBar(viewer, stageProblem(army)); return false; }
                return fanOut(armies, "stage");
            }
            case DEPLOY -> {
                if (click.right()) { openFeature(viewer, View.DEPLOYMENT); return true; }
                if (click.shift()) {
                    LeaderNotify.actionBar(viewer, DeployRepeat.cycle(viewer, army, NullStrike.settings(viewer, army)));
                    return true;
                }
                return beginDeploy();
            }
            case GATE -> {
                // 分批以后这一格仅左键进地狱门页，开关在页上的批次格
                if (click.right()) return false;
                openFeature(viewer, View.PORTAL);
                return true;
            }
            case CANNON -> {
                if (click.right()) { openFeature(viewer, View.CANNON); return true; }
                if (WitherCannon.salvoActive(viewer.getUUID())) return mainAction(holder(armies, Control.CANNON), "cannon", "stop"); // WCSTOP1213
                return fanOut(holders(armies, Control.CANNON), "cannon", "fire");
            }
            // TNT 矿车轰炸（design/tnt_minecart.md §2.6）：同地狱门格——左键按保存的参数轰炸（轰炸中 = 停止；没有够高的门只提示），右键编辑
            case TNT -> {
                if (click.right()) { openFeature(viewer, View.TNT); return true; }
                String tntNo = TntBombard.running(viewer) ? null : TntDeployment.blockedReason(viewer, holder(armies, Control.TNT));
                if (tntNo != null) { LeaderNotify.actionBar(viewer, unavailable(tntNo)); return false; }
                return mainAction(holder(armies, Control.TNT), "tnt", TntBombard.running(viewer) ? "stop" : "fire");
            }
            case MOVE_AREA, MOVE_FOLLOW, MOVE_PATROL -> {
                StrikeOrderPage.openMove(viewer, army, switch (c) {
                    case MOVE_AREA -> StanceFlow.Page.AREA;
                    case MOVE_FOLLOW -> StanceFlow.Page.FOLLOW;
                    default -> StanceFlow.Page.PATROL;
                });
                return true;
            }
            case STANCE, POSTURE, PRESET, INSTANT -> {
                StrikeOrderPage.openTop(viewer, switch (c) {
                    case STANCE -> StanceFlow.Top.STANCE;
                    case POSTURE -> StanceFlow.Top.POSTURE;
                    case PRESET -> StanceFlow.Top.PRESET;
                    default -> StanceFlow.Top.INSTANT;
                });
                return true;
            }
            case RETURN_STAGE -> { SquadPanel.openPick(viewer, new SquadPanel.Pending("returnstage", "", "送回待命区")); return true; }
            case WITHDRAW -> { SquadPanel.openPick(viewer, new SquadPanel.Pending("withdraw", "", "遣散")); return true; }
            case MOB_ORBITAL -> { MobOrbitalPanel.openRods(viewer); return true; }
            case TOTEM_RECALL -> {
                // 滞留图腾页列的是一支军队的编队：面板对着的那支没有这项技能时换到有的那支（同一技能占同一格）
                if (!hasAbility(army, Control.TOTEM_RECALL)) select(viewer, holder(armies, Control.TOTEM_RECALL));
                TotemRecallPanel.open(viewer);
                return true;
            }
            case ENGAGE -> { ActiveTargets.open(viewer, 0); return true; }
            case BLOCKS -> {
                BlockPreferencePage.openBlockPreference(viewer);
                return true;
            }
            case ARMY_TERRAIN -> { TerrainPanel.open(viewer); return true; }
            case SQUADS -> { SquadPanel.openAssign(viewer); return true; }
            case STATUS -> {
                if (click.shift() && !click.right()) { openArmyStatus(viewer); return true; }
                if (click.right()) { RoleSkillPage.open(viewer, army, () -> open(viewer, army)); return true; }
                LeaderArmy next = nextArmy(viewer);
                if (next == null) {
                    LeaderNotify.actionBar(viewer, "身上只有 " + army.label() + " 一件信物，没有可换的军队");
                    return false;
                }
                open(viewer, next);
                LeaderNotify.actionBar(viewer, "面板换到 " + armyName(next));
                return true;
            }
            // 主面板小开关（立即）
            case PATROL_PARTICLES -> {
                LeaderNotify.actionBar(viewer, UxOps.togglePatrolParticles(viewer));
                return false;
            }
            default -> { return false; }
        }
    }

    @Override
    void renderPage() {
        StrikeSettings s = NullStrike.settings(viewer, army);
        MinecraftServer server = viewer.level().getServer();
        boolean particles = UxSettings.patrolParticles(viewer.getUUID());
        put(Control.PATROL_PARTICLES, cell(Items.END_ROD, "巡逻粒子", particles ? ChatFormatting.AQUA : ChatFormatting.DARK_GRAY).glint(particles)
                .intro("切换巡逻路线粒子显示（仅显示你自己画的路线）"));
        // 技能格按那项技能的军队画（同一技能占同一格，设置与门按第一支）
        StrikeSettings gs = NullStrike.settings(viewer, holder(armies, Control.GATE)), cs = NullStrike.settings(viewer, holder(armies, Control.CANNON));
        LeaderArmy gateArmy = holder(armies, Control.GATE);
        var open = GateBatches.manual(viewer.getUUID(), gateArmy);
        int batches = open.size(), networked = (int) open.stream().filter(b -> b.job.network).count();
        var dest = gateArmy == null || gateArmy.gateDest == null ? io.github.noncontextual.playerecho.deploy.GateRoute.RANDOM : gateArmy.gateDest;
        put(Control.GATE, cell(batches == 0 ? Items.FLINT_AND_STEEL : Items.RESPAWN_ANCHOR, "地狱门", ChatFormatting.DARK_PURPLE).count(Math.max(1, batches))
                .intro("开启或关闭地狱门阵，用于出兵、矿车轰炸与全服传送")
                .kv("开着", PanelSpec.gateOpenLine(batches, networked), Tone.count(batches))
                .kv("个人去向", dest.shortLabel(), Tone.VALUE)
                .kv("中心", NullStrike.targetLabel(server, gs), Tone.VALUE));
        boolean salvo = WitherCannon.salvoActive(viewer.getUUID());
        var cWaves = cs.cannon.waves();
        int cTotal = cWaves.stream().mapToInt(io.github.noncontextual.playerecho.weapons.WitherCannonPattern.Wave::count).sum();
        PanelCell cannonCell = cell(Items.NETHER_STAR, salvo ? "凋零轨道炮（连发中）" : "凋零轨道炮", salvo ? ChatFormatting.YELLOW : ChatFormatting.DARK_AQUA)
                .glint(salvo).intro(salvo ? "左键立即中止剩余连发波次" : "向目标区域呼叫凋零之首轨道炮打击")
                .kv("图样", cs.cannon.pattern.label + (cWaves.size() > 1 ? " 等 " + cWaves.size() + " 波" : ""), Tone.VALUE)
                .kv("弹头", cTotal + " 发", Tone.count(cTotal));
        if (cs.cannon.heightOffset() > 0) cannonCell.kv("抬升高度", "+" + cs.cannon.heightOffset() + " 格", Tone.VALUE);
        if (cs.cannon.pattern.hasDiameter()) cannonCell.kv("圆盘直径", cs.cannon.diameter() + " 格", Tone.VALUE);
        put(Control.CANNON, cannonCell.kv("中心", WitherCannon.targetLabel(server, cs.cannon), Tone.VALUE));
        renderTntCell();
        int rods = PearlRodStorage.count(viewer, MobOrbital::isRod);
        put(Control.MOB_ORBITAL, cell(Items.FISHING_ROD, "生物轨道炮", ChatFormatting.DARK_PURPLE).count(Math.max(1, rods))
                .intro("高空投放配置的生物与喷溅药水组合")
                .kv("数量", rods + " 根", Tone.count(rods)).kv("投放", "主手右键甩竿", Tone.VALUE));
        int waiting = stagedCount(army);

        PanelCell stage = cell(Items.CRYING_OBSIDIAN, "生成", ChatFormatting.DARK_PURPLE);
        if (armies.size() > 1) {
            // 几支军队：每支一行「军队：N 名」，各生成进自己的军队
            stage.intro("批量生成各军队待命 Bot");
            for (LeaderArmy a : armies) {
                int n = StrikeCards.requested(viewer, a, NullStrike.settings(viewer, a));
                stage.kv(a.label(), n + " 名", Tone.count(n));
            }
        } else {
            stage.unavailable(stageProblem(army)).intro("批量生成待命 Bot 或补齐编队");
            // generation_1206 G5d
            if (FactionDefs.personalArmy(army.faction)) StrikeCards.describeCards(viewer, stage, s);
            Roster roster = FactionDefs.personalArmy(army.faction) ? null : Roster.of(army, viewer);
            List<Component> ranks = new ArrayList<>();
            if (roster != null) for (var rank : roster.kinds()) ranks.add(countStat(rank.label(), s.count(rank.bot())));
            if (!ranks.isEmpty()) stage.kv(PanelLore.row(ranks.toArray(Component[]::new)));
            if (roster != null) {
                List<String> selected = s.positions.stream().filter(p -> p.count() > 0 && p.aux() != null)
                        .map(p -> FactionTemplateCards.botName(viewer, p.value().bot())).toList();
                if (!selected.isEmpty()) stage.kv("Bot", String.join("｜", selected), Tone.VALUE);
            }
            stage.kv("模式", s.fillScope < 0 ? "自由新增" : s.fillScope == 0 ? "补齐全部模板队" : "补齐第 " + s.fillScope + " 队", Tone.VALUE);
        }
        put(Control.STAGE, stage);
        PanelCell deployment = cell(Items.NETHERITE_SWORD, "出兵", ChatFormatting.LIGHT_PURPLE);
        if (armies.size() > 1) {
            deployment.intro("将各军队待命 Bot 投送到战场");
            waiting = 0;
            for (LeaderArmy a : armies) {
                int w = stagedCount(a);
                waiting += w;
                String no = deployProblem(a);
                deployment.kv(a.label(), "待命 " + w + " 名，" + DeployRepeat.label(a.faction, NullStrike.settings(viewer, a).transport) + (no == null ? "" : "，" + no), Tone.VALUE);
            }
        } else {
            int flying = PearlDeployment.inFlight();
            deployment.unavailable(deployProblem(army)).intro("将待命 Bot 投送到战场").kv("方式", DeployRepeat.label(army.faction, s.transport), Tone.VALUE)
                    .kv(PanelLore.row(countStat("待命", waiting, " 名"), countStat("投送中", flying, " 名")));
            if (s.transport == StrikeSettings.Transport.STEALTH) {
                deployment.kv(PanelLore.row(countStat("已分配", StealthDeployment.ready(viewer, army.faction), " 名"),
                        PanelLore.stat("目标", StealthPanel.targetLabel(viewer), Tone.VALUE.color)));
            } else if (s.transport == StrikeSettings.Transport.GATE) {
                var savedScope = DeployShortcut.read(viewer, army);
                int available = DeployShortcut.validScope(army, savedScope) ? StrikeJob.deployableCount(server, army, savedScope.squads().keySet()) : 0;
                String scope = DeployShortcut.label(viewer, army);
                deployment.kv("范围", scope, Tone.ofValue(scope));
                StrikeJob own = NullStrike.jobOf(army);
                if (own != null) deployment.kv("完好的门", own.intactCount() + " / " + own.gateCount() + " 座", Tone.count(own.intactCount()));
                deployment.kv("所选待命", available + " 名", Tone.count(available)).kv("节奏", s.cadence(GateRules.forFaction(army.faction)).label, Tone.VALUE);
                if (s.cadence(GateRules.forFaction(army.faction)) == StrikeSettings.Deploy.BATCH)
                    deployment.kv(PanelLore.row(countStat("每批", s.deployWave, " 名"), countStat("间隔", s.deployGap, " tick")));
            }
        }
        if (DeployRepeat.usable(army).size() > 1) deployment.shiftLeft("换出兵方式（" + String.join(" → ", DeployRepeat.usable(army).stream().map(t -> DeployRepeat.label(army.faction, t)).toList()) + "）");
        put(Control.DEPLOY, deployment.count(Math.max(1, waiting)));
        // 在场 = 已经出兵、不在待命区待命的（不含独立重锤手）
        int onField = (int) NullArmy.units().values().stream().filter(u -> !u.standalone() && armies.contains(LeaderArmy.ofUnit(u)) && !u.command.held()).count();
        put(Control.RETURN_STAGE, cell(Items.ENDER_CHEST, "送回待命区", ChatFormatting.AQUA)
                .intro("把在场 Bot 召回待命区并恢复满状态").kv("去向", Staging.areaLabel(), Tone.VALUE).kv("保留", "编队与常驻命令", Tone.VALUE));
        put(Control.WITHDRAW, cell(Items.OAK_DOOR, "遣散", ChatFormatting.YELLOW).count(Math.max(1, onField))
                .intro("让所选 Bot 退出游戏，保留编队模板").kv("在场", onField + " 名", Tone.count(onField)));
        LeaderOrderSpec spec = LeaderOrderSpec.get();
        long recallTeams = Arrays.stream(army.squads).filter(squad -> Squad.exists(army.faction, squad.no)
                && !Squad.wraithPool(army.faction, squad.no) && squad.totemRecall).count();
        put(Control.TOTEM_RECALL, cell(Items.TOTEM_OF_UNDYING, "滞留图腾", ChatFormatting.AQUA)
                .intro("最后一枚散装图腾触发后自动回待命区补满")
                .kv("已开启", recallTeams + " 队", Tone.count(recallTeams)).kv("适用", "NULL（不含 Wraith、_slicee）", Tone.VALUE));
        for (Control control : MOVEMENT_CONTROLS) {
            boolean area = control == Control.MOVE_AREA;
            var command = spec.order(area ? "hold" : movementId(control));
            put(control, cell(icon(command.icon()), "移动命令：" + (area ? "区域" : command.label()), ChatFormatting.AQUA)
                    .intro(area ? "让编队守在一个地点，半径 0 站住不动；设了一直生效" : control == Control.MOVE_PATROL ? "让编队沿路线来回走；设了一直生效" : "让编队跟着首领、编队或玩家；设了一直生效"));
        }
        int squads = 0, pooled = 0;
        SquadTemplates.Roster r = SquadOps.roster(army);
        for (Squad sq : army.squads) if (Squad.isPool(sq.no)) pooled += r.members(sq.no); else if (!SquadOps.empty(army, r, sq.no)) squads++;

        PanelCell status = cell(Items.WRITABLE_BOOK, armyName(army), ChatFormatting.GREEN)
                .intro("查看当前军队状态；右键设置本军特殊角色在场时自动释放的技能")
                .kv("特殊角色自动技能", army.grants.isEmpty() ? "全关" : "开 " + army.grants.size() + " 项", Tone.of(!army.grants.isEmpty()));
        if (MsptGuard.throttled()) status.kv("生成", "已限流", Tone.VALUE);
        put(Control.STATUS, status.shiftLeft("各编队状态"));
        put(Control.SQUADS, cell(Items.CHEST, "编队", ChatFormatting.AQUA)
                .intro("管理军队编队、模板与未编队池").kv("编队", squads + " 个", Tone.count(squads)).kv("未编队", pooled + " 名", Tone.count(pooled)));
        put(Control.ENGAGE, cell(Items.TARGET, "敌人设置", ChatFormatting.AQUA)
                .intro("配置自动攻击的生物、敌对队伍与玩家").kv("攻击生物", army.activeTargets.size() + " 种", Tone.count(army.activeTargets.size()))
                .kv("敌人表", Hostility.summary(viewer), Tone.VALUE));
        displayedBlock = army.blockPreference;
        put(Control.BLOCKS, cell(BlockPreferencePage.blockItem(displayedBlock), "搭路方块", ChatFormatting.AQUA)
                .intro("设置 Bot 搭路与垫高优先使用的方块").kv("当前", displayedBlock.label, Tone.VALUE).kv("将军默认", "黑曜石", Tone.VALUE)
                .kv("单独设置", army.squadBlocks.size() + " 队", Tone.count(army.squadBlocks.size())));
        var terrainTeams = new java.util.HashSet<>(army.squadTerrain.keySet());
        terrainTeams.addAll(army.squadDig.keySet()); terrainTeams.addAll(army.squadPlace.keySet());
        terrainTeams.removeIf(n -> !Squad.exists(army.faction, n));
        put(Control.ARMY_TERRAIN, cell(Items.IRON_PICKAXE, "地形破坏", ChatFormatting.AQUA)
                .intro("控制挖掘、搭路与垫高等地形交互权限").kv("军队默认", SettingCommands.terrainLabel(army.terrain), Tone.VALUE)
                .kv("单独设置", terrainTeams.size() + " 队", Tone.count(terrainTeams.size())));

        String cur = currentStance(server, army);
        LeaderOrderSpec.Option o = cur == null ? null : spec.stance(cur);
        int[] modes = new int[spec.stances.size()];
        int primary = 0;
        for (Squad sq : army.squads) {
            if (SquadOps.empty(army, r, sq.no)) continue;
            for (int i = 0; i < spec.stances.size(); i++) if (spec.stances.get(i).id().equals(sq.state.stance())) modes[i]++;
            if (!army.primaryPick.primary(sq.no).isEmpty()) primary++;
        }
        PanelCell stance = cell(icon(o == null ? "minecraft:stone_sword" : o.icon()), "交战姿态", ChatFormatting.AQUA)
                .intro("设置编队的默认交战积极度与首要目标").kv("当前", o == null ? "不一致" : o.label(), Tone.VALUE);
        for (int i = 0; i < spec.stances.size(); i++) stance.kv(spec.stances.get(i).label(), modes[i] + " 队", Tone.count(modes[i]));
        put(Control.STANCE, stance.kv("首要目标", primary + " 队", Tone.count(primary)));
        put(Control.POSTURE, cell(Items.ARMOR_STAND, "仪态", ChatFormatting.AQUA)
                .intro("控制站立与战斗时的装备、朝向与动作").kv("生效方式", "常驻生效直到修改", Tone.VALUE));
        put(Control.PRESET, cell(Items.ENDER_EYE, "预设", ChatFormatting.AQUA)
                .intro("一键套用常用团队状态组合").kv("包含", "隐身行军 / 恢复战备", Tone.VALUE));
        put(Control.INSTANT, cell(Items.SPLASH_POTION, "即时指令", ChatFormatting.AQUA)
                .intro("立刻执行一次性的团队动作").kv("包含", "喷隐身", Tone.VALUE));
    }

    /** 军队状态页只读当前快照，每队一张卡片。 */
    private static void openArmyStatus(ServerPlayer p) {
        openArmyStatus(p, 0);
    }

    private static void openArmyStatus(ServerPlayer p, int page) {
        List<LeaderArmy> all = armies(p);
        List<LeaderChoices.Choice> cards = new ArrayList<>();
        for (LeaderArmy army : all) {
            SquadTemplates.Roster r = SquadOps.roster(army);
            for (Squad sq : army.squads) {
                SquadCards.Card sc = SquadCards.card(army, sq, r);
                if (sc == null) continue;
                ItemStack icon = SquadPanel.namedPoolHead(army, sq.no);
                // 几支军队时卡片名前写军队
                List<PanelCell.Line> details = new ArrayList<>(sc.rows());
                if (icon == null) {
                    PanelCell card = cell(Squad.isPool(sq.no) ? Items.BARREL : Items.CHEST,
                            (all.size() > 1 ? army.label() + " " : "") + sc.name(), ChatFormatting.AQUA);
                    if (Squad.isAuxiliaryPool(sq.no)) card.kv("分类", "人物（外援）", Tone.VALUE);
                    cards.add(LeaderChoices.Choice.info(card.rows(details).build()));
                } else {
                    if (Squad.isAuxiliaryPool(sq.no)) details.addFirst(PanelCell.Line.kv("分类", "人物（外援）", Tone.VALUE));
                    if (all.size() > 1) details.addFirst(PanelCell.Line.kv("所属军队", army.label()));
                    cards.add(LeaderChoices.Choice.info(PanelHeads.cell(icon, SquadPanel.namedPoolTitle(sq.no), false, ChatFormatting.AQUA).rows(details).build()));
                }
            }
        }
        for (LeaderArmy army : all) {
            var model = io.github.noncontextual.playerecho.boss.GateSkillRunner.model(army.faction);
            if (model == null || !model.finite() || model.rowIds().isEmpty()) continue;
            PanelCell rows = cell(Items.PAPER, (all.size() > 1 ? army.label() + " " : "") + PanelLore.tr("army.rows").getString(), ChatFormatting.AQUA);
            for (String line : PanelLore.tr("army.rows.about").getString().split("\n")) rows.intro(line);
            for (String row : model.rowIds())
                rows.kv(Component.literal(row), PanelLore.tr("army.remaining", model.remaining(row), model.total(row)), Tone.count((int) model.remaining(row)));
            cards.add(LeaderChoices.Choice.info(rows.build()));
        }
        if (cards.isEmpty()) cards.add(LeaderChoices.Choice.info(cell(Items.PAPER, "还没有编队或成员", ChatFormatting.GRAY).build()));
        var refresh = new LeaderChoices.Choice(cell(Items.COMPASS, "刷新", ChatFormatting.YELLOW).left("读取当前状态").build(),

                () -> openArmyStatus(p, p.containerMenu instanceof LeaderChoices h ? h.page() : page));
        LeaderChoices.paged(p, PanelTitle.ARMY_STATUS, cards, () -> openView(p, View.MAIN),
                null, List.of(refresh), page, PanelClick.ROWS);
    }

    /** Gate only: execute the last explicitly confirmed scope for this world and leader. Pearl / stealth deploy with their items (owner 11-11). */
    private boolean beginDeploy() {
        if (armies.size() == 1) {
            String no = deployProblem(army);
            if (no != null) { LeaderNotify.actionBar(viewer, no); return false; }
            var transport = NullStrike.settings(viewer, army).transport;
            if (DeployRepeat.itemTransport(army, transport)) { LeaderNotify.actionBar(viewer, DeployRepeat.repeat(viewer, army, transport)); return true; }
            if (FactionDefs.deployFromTokenPanel(army.faction)) return mainAction(deployArgs(army));
            String skip = DeployRepeat.skipped(army, DeployShortcut.read(viewer, army));
            if (skip.isEmpty()) return mainAction(deployArgs(army));
            LeaderNotify.actionBar(viewer, LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(viewer),
                    LeaderDispatcher.Action.of(army.faction, "faction", deployArgs(army))).text() + skip);
            return false;
        }
        // 几支军队：每支按自己的方式和范围出兵；只是跟着别的军队那批门一起出的，由那批门的出兵带出去，不另发
        LeaderDispatcher.Issuer is = LeaderDispatcher.Issuer.of(viewer);
        List<String> said = new ArrayList<>();
        for (LeaderArmy a : armies) {
            StrikeJob j = NullStrike.jobOf(a);
            if (j != null && j.army != a) continue;
            String no = deployProblem(a);
            var transport = NullStrike.settings(viewer, a).transport;
            if (no == null && DeployRepeat.itemTransport(a, transport)) no = DeployRepeat.repeat(viewer, a, transport);
            else if (no == null) no = LeaderDispatcher.dispatch(is, LeaderDispatcher.Action.of(a.faction, "faction", deployArgs(a))).text();
            said.add(a.label() + "：" + no);
        }
        LeaderNotify.actionBar(viewer, String.join("；", said));
        return false;
    }

    private String[] deployArgs(LeaderArmy army) {
        if (FactionDefs.deployFromTokenPanel(army.faction)) return new String[]{DEPLOY_ACTION};
        return new String[]{DEPLOY_ACTION, SquadSelectors.squadsToken(army.faction, DeployShortcut.read(viewer, army).selection())};
    }

    /** 主面板「生成」左键做不了的原因（悬停第一行与动作栏同一句）；能生成为 null */
    private String stageProblem(LeaderArmy a) {
        StrikeSettings s = NullStrike.settings(viewer, a);
        return StrikeCards.requested(viewer, a, s) == 0 && GenerationDraft.availableTransfers(viewer, a, s) == 0 ? unavailable("右键设置数量或填入缺额") : null;
    }

    private String deployProblem(LeaderArmy a) {
        if (FactionDefs.deployFromTokenPanel(a.faction)) return unavailable(StealthDeployment.startProblem(viewer, a.faction));
        StrikeSettings s = NullStrike.settings(viewer, a);
        if (a.token().refusal(StrikeSettings.transportAbility(s.transport)) == null && DeployRepeat.itemTransport(a, s.transport))
            return unavailable(DeployRepeat.problem(viewer, a, s.transport));
        String no = StrikeDeploymentPage.itemDeployHint(s.transport, a.token());
        if (no == null) no = DeployShortcut.problem(viewer, a);
        if (no == null) no = deployBlock(a);
        return unavailable(no);
    }

    /** 地狱门方式出兵做不了的原因；能出为 null */
    private String deployBlock(LeaderArmy a) {
        StrikeJob j = NullStrike.jobOf(a);
        if (j == null) return "先开启地狱门";
        if (j.opened == 0) return "地狱门尚未就绪";
        if (j.all && j.intactCount() == 0) return TntBombard.ALL_DESTROYED;
        for (GateArmy b : j.armies()) {
            String busy = DeployBusy.problem(b.faction());
            if (busy != null) return busy;
        }
        for (GateArmy b : j.armies()) if (StrikeJob.deployableCount(viewer.level().getServer(), b, null) > 0) return null;
        return "没有可用待命单位";
    }

    /** 全军姿态：名下有成员的编队，全部没有成员时按 @all 那组编队（本阵营实有的编队，不含退役槽位）；一致返回它，不一致返回 null */
    static String currentStance(MinecraftServer server, LeaderArmy army) {
        List<Squad> use = new ArrayList<>();
        for (Squad sq : army.squads) if (!army.membersOf(server, sq.no).isEmpty()) use.add(sq);
        if (use.isEmpty()) for (int n : SquadSelectors.squadSet(army.faction, SquadSelectors.ALL_SQUADS)) use.add(army.squads[n]);
        String st = use.get(0).state.stance();
        for (Squad sq : use) if (!sq.state.stance().equals(st)) return null;
        return st;
    }

    private void renderTntCell() {
        if (TntBombard.running(viewer)) {
            put(Control.TNT, cell(Items.BARRIER, "TNT 矿车轰炸", ChatFormatting.YELLOW)
                    .intro("从开启的地狱门批量喷出 TNT 矿车轰炸目标区域")
                    .kv("状态", "轰炸中 " + TntBombard.progress(viewer), Tone.VALUE));
            return;
        }
        // 同生成 / 地狱门格：做不了时不灰掉（右键仍能编辑参数），说明里写「不可用 …」，左键只提示
        PanelCell c = cell(Items.TNT_MINECART, "TNT 矿车轰炸", ChatFormatting.GOLD)
                .intro("从开启的地狱门批量喷出 TNT 矿车轰炸目标区域").intro(StrikeTntPage.TNT_FRIENDLY_FIRE);
        LeaderArmy tnt = holder(armies, Control.TNT);
        StrikeSettings s = NullStrike.settings(viewer, tnt);
        StrikeJob job = TntDeployment.selectedJob(viewer, tnt, s.tnt);
        if (job != null) {
            int open = job.gateCount();
            int high = TntBombard.survey(job, s.tnt, viewer.level().getServer()).capable().size();
            c.kv(PanelLore.row(PanelLore.stat("完好", job.intactCount() + " / " + open + " 座", Tone.count(job.intactCount()).color), countStat("够高", high, " 座")));
            c.intro(TntPlan.plan(s.tnt, high).summary());
        }
        c.kv(PanelLore.row(PanelLore.stat("速度", TntPlan.speedLabel(s.tnt.speed), Tone.VALUE.color), countStat("散布", s.tnt.spread, "°")));
        c.kv("使用门批次", TntPlan.batchLabel(s.tnt.batch), Tone.VALUE);
        String no = TntDeployment.blockedReason(viewer, tnt);
        if (no != null) c.unavailable(no);
        else c.kv("冷却", "轰炸时长 + 10 秒", Tone.VALUE);
        put(Control.TNT, c);

    }
}
