package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.world.SettingKey;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * O11 模块合同的架构守卫（docs/design/movement_fit_o11.md §2.7 / §2.8；现状与理由见 docs/research/arch_audit_1120.md）。
 * 每条规则：扫描（ArchScan）→ 逐文件计数 → 与 ALLOW 比。ALLOW = 11-20 量到的现存违例，每条写理由与负责收掉它的模块 / 批次：
 * 不在表里的文件、或同一文件计数变多 = 新违例，失败；计数变少 = 表过期，也失败（把数降下来，迁完就删条目），免得例外表比代码活得久。
 * 只守不改：本类不动任何行为；迁移时改代码、同步降 ALLOW。
 */
class ArchitectureGuardTest {
    /** rule、文件（相对 io/github/noncontextual/playerecho/）、今天的条数、谁收掉它、理由 */
    record Allow(String rule, String file, int count, String owner, String why) {}

    static final String WORLD_HELPER = "世界比较收口（审计 §9.3：brain/mt/WorldScope.id / same / is）";

    static final List<Allow> ALLOW = List.of(
            // ---- U 面板（AG1128 R7）
            new Allow("U.lore", "ui/SpecialItemText.java", 1, "物品描述", "发出去的特殊物品自己的说明（不是面板格），保留玩家自加的行"),
            new Allow("U.lore", "ui/English.java", 1, "英文界面", "发包时换成英文的副本，不是新说明"),
            // ---- R4 一个语义一个实现（AG1128 R4）：剩下的不是同一个语义
            new Allow("R4.blockRay", "move/Survival.java", 1, "主线程", "原版救援放置的实时瞄准"),
            new Allow("R4.blockRay", "unit/WebPlaceProbe.java", 1, "主线程", "实际放置蛛网前的实时瞄准"),
            new Allow("R4.blockRay", "unit/SplashImpact.java", 1, "宿主弹道", "按原版投掷物逐步查当前碰撞"),
            new Allow("R4.blockRay", "unit/NetLandingSites.java", 1, "宿主落点", "实时碰撞确认落脚路线"),
            new Allow("R4.blockRay", "unit/ShulkerProbe.java", 1, "宿主放置", "实际放置潜影盒前实时确认准星"),
            new Allow("R4.blockRay", "unit/NavService.java", 1, "发布视图", "接收者是已准备的区块视图，不读实时世界"),
            new Allow("R4.itemClass", "army/TotemRecall.java", 1, "原版物品", "召回消耗的是原版图腾，另排除信物"),
            new Allow("R4.itemClass", "boss/BossSummons.java", 1, "原版物品", "旧版战斗诊断与编号信物的原版物品口径"),
            new Allow("R4.itemClass", "dev/BenchRecorder.java", 1, "原版物品", "原版锤的基准测量"),
            new Allow("R4.itemClass", "dev/BenchStats.java", 1, "原版物品", "原版图腾的基准测量"),
            new Allow("R4.itemClass", "dev/CritAudit.java", 1, "原版物品", "原版锤的实机测量"),
            new Allow("R4.itemClass", "dev/TapeRecorder.java", 1, "原版物品", "录像里的原版盾"),
            new Allow("R4.itemClass", "input/DebugStats.java", 3, "原版物品", "原版盾与原版图腾的诊断计数"),
            new Allow("R4.itemClass", "kits/KitIcons.java", 1, "原版物品", "复制套装里原版盾作为展示件"),
            new Allow("R4.columnKey", "army/NullIds.java", 3, "不是列键", "UUID 高位拼前缀"),
            new Allow("R4.columnKey", "brain/perception/LosCache.java", 1, "不是列键", "（观察者, 目标）实体号对的缓存键"),
            new Allow("R4.columnKey", "brain/mech/McBlockGrid.java", 1, "不是列键", "airRuns 的值（顶、底两个 int 拼一个 long），键已走 CellKey.column"),
            new Allow("R4.angles", "brain/core/OrbitCourse.java", 1, "盘旋轨迹", "以轨迹前向距离算坡度"),
            new Allow("R4.angles", "input/BotInput.java", 1, "宿主输入", "用原版水平距离和 float 输入换算"),
            new Allow("R4.angles", "input/Sight.java", 1, "宿主输入", "用原版水平距离和 float 输入换算"),
            new Allow("R4.horizontal", "unit/BotUnit.java", 1, "原版 Vec3", "宿主侧原版 Vec3 的水平距离（brain Vec3 那份是 Vec3.horizontalDistance）"),
            new Allow("R4.stand", "brain/control/nav/BlockGrid.java", 1, "正本", "网格口径 standable（按支撑高度）"),
            new Allow("R4.stand", "brain/control/nav/Moves.java", 1, "转发", "BlockGrid.standable 的静态转发"),
            new Allow("R4.stand", "brain/control/route/Affordances.java", 1, "不是判定", "可供性表里一格记下的结果"),
            new Allow("R4.stand", "brain/mech/McBlockGrid.java", 1, "正本", "BlockGrid.standable 的世界实现（共享几何缓存）"),
            new Allow("R4.stand", "brain/skill/escape/PearlPlan.java", 1, "接口", "PearlPlan.Terrain.standable"),
            new Allow("R4.stand", "brain/mech/PearlTerrain.java", 1, "转发", "区块检查 + StandShape.anySupport"),
            new Allow("R4.stand", "unit/EndRing.java", 1, "转发", "StandShape.anySupport"),
            new Allow("R4.stand", "dev/EndTrial.java", 1, "转发", "StandShape.anySupport"),
            new Allow("R4.stand", "move/LiftProbe.java", 2, "转发", "区块检查 + StandShape.fullFace + 记支撑"),
            new Allow("R4.stand", "deploy/GateDeploy.java", 1, "第三种口径", "整面支撑、不踩岩浆块、脚格头格无流体无火（门前落脚，AG1128 R4 (d)）"),
            // ---- M5 绕过 BotInput 直接改玩家对象（都不在每 tick 的控制环里）
            new Allow("M5.mc", "dev/EndTrial.java", 3, "不迁（脚本）", "末地试炼把首领钉在锚点：setYaw / setHeadYaw / setBodyYaw，首领不是兵"),
            new Allow("M5.mc", "kits/EquipmentEscrow.java", 1, "不迁（生命周期）", "托管装备前 stopUsingItem"),
            new Allow("M5.mc", "unit/SoldierEquipment.java", 1, "不迁（生命周期）", "出生发 kit 后选第 0 / 武器格"),
            new Allow("M5.mc", "dev/PvpSpar.java", 1, "不迁（测试台）", "陪练开局：真人一方 stopUsingItem"),
            new Allow("M5.mc", "army/TotemRecall.java", 1, "不迁（生命周期）", "图腾召回传走前 stopUsingItem"),
            new Allow("M5.mc", "brain/mech/ClientInventory.java", 1, "不迁（预测副本）", "客户端背包预测：在预测副本上同步选格，不是兵本身"),
            // ---- M5 直接调 BotInput 的通道执行入口（face / hold / use / steer / click / selectSlot…）：main 代码只经 propose* 提议，只剩脚本
            new Allow("M5.calls", "deploy/NullStrike.java", 2, "不迁（脚本）", "地图命令方块的 /stab：当场选格出刺（selectSlot、click），不在每 tick 的控制环里"),
            // ---- M0 起路 / 换路 / 丢路 / 换手段：登记表（docs/design/o11_decision_registry.md）里的点，O11 完成后都只经 MoveIntent
            new Allow("M0.adopt", "move/ColumnClimb.java", 1, "M0 登记表 #21", "爬回去垫柱采纳柱列路"),
            new Allow("M0.adopt", "move/Navigator.java", 3, "M0 登记表 #9-#25、#45", "resolve、只走路的试探"),
            new Allow("M0.adopt", "move/CoarseTrunk.java", 1, "M0 登记表 #9-#25", "粗路线主干"),
            new Allow("M0.adopt", "move/RouteRejoin.java", 1, "M0 登记表 #9-#25", "被挤离后接回原路"),
            new Allow("M0.adopt", "move/SharedRouting.java", 1, "M0 登记表 #15", "借共享路"),
            new Allow("M0.adopt", "move/SideRoute.java", 1, "M0 登记表 #18", "排队超额采纳侧路"),
            new Allow("M0.adopt", "move/TrailFollow.java", 2, "M0 登记表 #4", "接足迹、足迹续接"),
            new Allow("M0.drop", "move/ColumnClimb.java", 9, "M0 登记表 #30", "垫柱执行失败各自丢路（含 BF1129 #2b 队友块压头交回寻路）"),
            new Allow("M0.drop", "move/Navigator.java", 17, "M0 登记表 #19-#31", "看门狗、到不了、接管类丢路"),
            new Allow("M0.drop", "move/StuckDig.java", 1, "M0 登记表 #19-#31", "卡住兜底挖开后丢路"),
            new Allow("M0.drop", "move/WebAndClutter.java", 1, "M0 登记表 #19-#31", "脱困后丢路"),
            new Allow("M0.drop", "move/ClimbQueue.java", 2, "M0 登记表 #19-#31", "没拿到名额"),
            new Allow("M0.drop", "move/StepFailures.java", 6, "M0 登记表 #19-#31", "放块、挖块、垫柱失败；挖掘面被别人占"),
            new Allow("M0.drop", "move/StepExecutor.java", 7, "M0 登记表 #30", "放 / 挖 / 跳执行原子失败丢路"),
            new Allow("M0.callerReplan", "unit/BotUnit.java", 5, "M0 登记表 #32", "命令段 disengage / retryFollow"),
            new Allow("M0.callerReplan", "unit/BuildSites.java", 1, "M0 登记表 #32", "搭圈换格 retarget"),
            new Allow("M0.callerReplan", "deploy/StealthDeployment.java", 4, "M0 登记表 #32", "潜入部署传送前后 disengage；DEP1206 B1 送回待命区放开落地兵"),
            new Allow("M0.meansSwitch", "unit/SoldierHost.java", 1, "M0 登记表 #27", "senseDescend 读 descendWanted"),
            new Allow("M0.meansSwitch", "unit/FlightIntake.java", 2, "M0 登记表 #27 + 执行接线", "liftView 写 s.lift.wanted（执行 TravelIntent 选中的飞 / 风弹跳）、BridgeFlight.requested（执行前提）、descendWanted（#27 交 Descend）；飞不飞 11-21 起经 TravelIntent（#35-#43）"),
            // ---- M8 终点
            new Allow("M8.moveTo", "unit/BotUnit.java", 1, "M8（合规）", "唯一调用点 navTo：先 goals.set，再按 Goals.goalOf 交给寻路器"),
            new Allow("M8.goalBypass", "deploy/GlideCall.java", 1, "M8 + M2 鞘翅手段接入", "呼叫滑翔：prepareFlight 直接给寻路器飞行终点，不经 Goals"),
            new Allow("M8.goalBypass", "unit/BuildSites.java", 1, "M8", "ringBuild：fixedConstructionGoal 另给一份精确终点（同 tick 也登记了 RING_BUILD）"),
            new Allow("M8.goalTypes", "brain/control/nav/PathSearch.java", 1, "不迁（搜索内部）", "搜索的目标格，由 Navigator 从 Goals 的终点换算"),
            new Allow("M8.ownDestination", "brain/skill/mace/FollowLift.java", 1, "不迁（自救，B3-1）", "落点由宿主给（航线末点 / LiftProbe / 风弹候选）；剩挡路 / 补给不足时的 safety 自救落点"),
            new Allow("M8.ownDestination", "brain/skill/mobility/Descend.java", 1, "M2 下高处手段（登记表 #44）", "下高处落点与手段自己挑"),
            new Allow("M8.ownDestination", "brain/skill/flight/Landing.java", 1, "不迁（自救，B3-1）", "掉下来往哪滑、落在哪，按剩多少血估"),
            new Allow("M8.ownDestination", "brain/skill/flight/Recovery.java", 1, "不迁（自救，B3-1）", "执行 Landing 选的那条航线"),
            new Allow("M8.ownDestination", "brain/skill/mobility/RescueMove.java", 1, "不迁（自救，B3-1）", "每种落法值多少血"),
            new Allow("M8.ownDestination", "brain/skill/mobility/VoidCrossing.java", 1, "M2 下高处手段（登记表 #44）", "虚空自救的落点"),
            new Allow("M8.ownDestination", "brain/skill/mace/AirCounter.java", 1, "不迁（自救，B3-1）", "空中躲重锤时珍珠的落脚格（PearlPlan 已检查）"),
            new Allow("M8.ownDestination", "brain/skill/mace/MaceAir.java", 1, "不迁（自救，B3-1）", "执行 AirCounter 选中的珍珠落点"),
            new Allow("M8.ownDestination", "brain/skill/reflex/DefenceActions.java", 1, "不迁（自救，B3-1）", "地面躲重锤时珍珠的落脚格（PearlPlan 已检查）"),
            new Allow("M8.ownDestination", "brain/skill/escape/AirEscapeUtility.java", 1, "不迁（自救，B3-1）", "只给空中逃生珍珠的落点估价"),
            new Allow("M8.ownDestination", "brain/skill/mace/PearlCatch.java", 1, "不迁（只估价）", "已经在飞的珍珠会落在哪，拿来和半路截下比，不挑落点"),
            new Allow("M8.ownDestination", "brain/skill/mace/LiftDrop.java", 1, "不迁（自救，B3-1）", "收翼落下的着地判定"),
            new Allow("M8.ownDestination", "unit/NetSite.java", 1, "不迁（自救，B3-1）", "鞘翅兜底落点的提交与复查"),
            new Allow("M8.ownDestination", "unit/ElytraNet.java", 1, "不迁（自救，B3-1）", "鞘翅兜底落点 NetLandingSites：虚空自救，已登记 M7 LANDING"),
            new Allow("M8.ownDestination", "move/FlightRoutes.java", 1, "不迁（自救，B3-1）", "赶路落点已归 Goals.landingNear；剩 safety() 挡路 / 补给不足时的自救落点"),
            new Allow("M8.ownDestination", "unit/Soldier.java", 1, "M0 登记表 #40", "liftView 里取珍珠过沟终点"),
            new Allow("M8.ownDestination", "unit/SoldierFacts.java", 1, "M0 登记表 #40", "liftView 里取珍珠过沟终点"),
            new Allow("M8.ownDestination", "move/RoadWork.java", 1, "M8（修路终点登记）", "修路自己的 destination"),
            new Allow("M8.ownDestination", "unit/MacePack.java", 1, "不属赶路（§2.8 战斗）", "锤兵空战锚点"),
            new Allow("M8.ownDestination", "brain/skill/mace/AirSmash.java", 1, "不属赶路（§2.8 战斗）", "下砸着地判定"),
            new Allow("M8.ownDestination", "brain/skill/mace/AirStrike.java", 1, "不属赶路（§2.8 战斗）", "空击预测落点"),
            new Allow("M8.ownDestination", "brain/skill/escape/PearlPlan.java", 1, "不属赶路（脱身）", "脱身珍珠落点"),
            new Allow("M8.ownDestination", "brain/skill/escape/SprintKnockbackGap.java", 1, "不属赶路（脱身）", "拉开距离的落脚"),
            new Allow("M8.ownDestination", "brain/skill/reflex/MaceWeb.java", 1, "不属赶路（防锤）", "自网珍珠反打站位，web_play §9"),
            new Allow("M8.ownDestination", "brain/skill/escape/WebEscape.java", 1, "不属赶路（脱身）", "出网落点"),
            new Allow("M8.ownDestination", "brain/skill/escape/WindPearlEscape.java", 1, "不属赶路（脱身）", "风弹珍珠脱身落点"),
            new Allow("M8.ownDestination", "brain/skill/sustain/ShulkerRestock.java", 1, "不属赶路（补给）", "潜影盒补给的放置点"),
            new Allow("M8.ownDestination", "unit/ShulkerProbe.java", 1, "不属赶路（补给）", "补给检查点"),
            new Allow("M8.ownDestination", "deploy/PearlDeployment.java", 1, "不属赶路（部署传送）", "珍珠部署配置"),
            new Allow("M8.ownDestination", "deploy/StealthDeployment.java", 1, "不属赶路（部署传送）", "潜入落点校验"),
            new Allow("M8.ownDestination", "unit/PortalFollow.java", 1, "M8（PORTAL 终点已登记）", "跨维度目的维度"),
            // ---- M7 占位表：11-20 o11/m7-rest 起 PillarClaims / ExitClaims / AllyBlocks / Goals 站格 / LeaderDeck / LiftProbe / LeaderBeds 已在 Reservations；
            //      剩下三条不是占位（别人不按它让格），是扫描按名字（by / exits / landings）认出来的
            new Allow("M7.tables", "move/LeaderStands.java", 1, "M8 分配器", "每名首领一份 StandCells 分配器的状态 BY；分到的格已写 M7 STAND（Goals.holdStand）"),
            new Allow("M7.tables", "unit/PortalFollow.java", 1, "M8 PORTAL", "首领上一次出的门 EXITS（事件记录，非占位）；分门格按人数折路、一格多人，不是容量 1 的占位"),
            new Allow("M7.tables", "move/FlightRoutes.java", 1, "非占位", "每兵自己上次落点的落脚几何缓存 LANDINGS（只自己读，别人不避）"),
            // ---- M6 原版运动学已全部收口进物理库（Primitives / Ballistics / Mechanics / MoveGuard / DiveCut），M6.physics 归零
            new Allow("M6.timingConst", "brain/skill/sustain/ShulkerRestock.java", 1, "L5", "BREAK_TICKS 敲盒耐心上限（名字像用时，实为超时；W2-5 扫技能包后登记）"),
            // ---- M1 RouteParams 名下的量另写
            new Allow("M1.literals", "input/LedgeGuard.java", 2, "误报（不迁）", "碰撞箱往上 stretch 1.25 格，不是走廊增长比"),
            new Allow("M1.literals", "move/StepExecutor.java", 1, "M6（跳高）", "JUMP_APEX 1.25：跳跃最高点，是运动学不是绕远比")
            // ---- 耦合 C.purity（brain/core、skill、control 不得见 MC 类；抹注释扫）与 M5.keys：11-20 o11/arch-fix 收到 0 处，不再有例外。
            // ExecLog 改用本地日志口，MoveIntentShadow / RouteShadow 的取玩家字段搬进宿主 ShadowHost，WorldColumns 搬到根包；
            // build.gradle checkBrainPurity 的原文口径见 brainPurityGateAsGradleRunsIt
    );

    /**
     * S.worldEq：裸世界比较（== / equals / getRegistryKey 比较 / 内联拼世界 key）只在 brain/mt/WorldScope 里。11-20 量到 51 个文件 155 处；
     * o11/arch-fix 全部改经 WorldScope.id / same / is（三份旧 helper 改成转发），现存 0 处
     */
    static final Map<String, Integer> WORLD_EQ = new TreeMap<>();
    static final String WORLD_SCOPE = "brain/mt/WorldScope.java";

    /**
     * route 模块间、route ↔ nav / host 的依赖边（ArchScan.edges 的 routeView）。CONTRACT = §2.7 合同允许的方向；
     * EDGE_ALLOW = 今天另有的边，值 = 允许出现的被引类（多出一个类也算新耦合）+ 理由。skill->M6：W3 I5 / I8。
     */
    static final Set<String> CONTRACT = Set.of(
            "M0->M1", "M0->M2", "M0->M3", "M0->M4", "M0->M6", "M0->M7", "M0->M8", "M0->ctx", "M0->core",
            "M1->core", "M1->data", "M1->ctx", "ctx->core",
            "M2->M1", "M2->M6", "M2->M7", "M2->ctx", "M2->core",
            "M3->M1", "M3->M2", "M3->ctx", "M3->core", "M3->data",
            "M4->M1", "M4->ctx", "M4->core", "M4->nav",
            "M6->M1", "M6->ctx", "M6->core",
            "M7->M1", "M7->ctx", "M7->core",
            "M8->M7", "M8->ctx", "M8->core",
            "nav->M1", "nav->M6", "nav->M7", "skill->M1", "skill->M6", "skill->ctx", "mech->M7", "mixin->M4",
            "host->M0", "host->M1", "host->M2", "host->M3", "host->M4", "host->M5", "host->M6", "host->M7", "host->M8", "host->ctx", "host->nav");

    record EdgeAllow(Set<String> classes, String owner, String why) {}

    static final Map<String, EdgeAllow> EDGE_ALLOW = Map.of(
            "M4->data", new EdgeAllow(Set.of("NavParams"), "M4", "AG1128 R15"));

    /**
     * route 视图里今天的环（ArchScan.cycles 的强连通分量，键 = 节点按字典序逗号连接）。不在表里的分量（新环，或旧环吞进了新节点）= 红；
     * 表里的分量不再出现 = 基线过期，也红（拆掉了就删条目）。分量内部多一条边不改分量，由 routeModuleEdgesFollowTheContract 管
     */
    record CycleAllow(String owner, String why) {}

    /**
     * AG1128 R3 L-T14 起为空：M0,M3 拆掉（赶路决策行由 M0 的 MoveIntentShadow 订阅，RouteShadow 不再引 MoveIntent），M1,ctx 拆掉（Stock 归 ctx）。
     * 机制留着（cycleGuardCatchesNewAndStaleCycles 用），新环不许进表：{@link #routeViewHasNoCycles}
     */
    static final Map<String, CycleAllow> CYCLE_BASELINE = Map.of();

    static List<ArchScan.Src> srcs;

    @BeforeAll
    static void load() throws IOException {
        srcs = ArchScan.load();
    }

    // ---------------- 通用比对 ----------------

    static String diff(String rule, List<ArchScan.Hit> hits, Map<String, Integer> allowed) {
        Map<String, Integer> got = ArchScan.perFile(hits);
        List<String> bad = new ArrayList<>();
        for (var e : got.entrySet()) {
            int a = allowed.getOrDefault(e.getKey(), 0);
            if (e.getValue() > a)
                bad.add("新违例 " + e.getKey() + "（" + e.getValue() + " > 允许 " + a + "）：" + hits.stream().filter(h -> h.file().equals(e.getKey())).map(h -> h.line() + " " + h.text()).toList());
        }
        for (var e : allowed.entrySet()) {
            int g = got.getOrDefault(e.getKey(), 0);
            if (g < e.getValue()) bad.add("ALLOW 过期 " + e.getKey() + "：现在 " + g + " 处，把计数降到 " + g + (g == 0 ? "（删掉这一条）" : ""));
        }
        return bad.isEmpty() ? null : rule + "（docs/research/arch_audit_1120.md）：\n  " + String.join("\n  ", bad);
    }

    static Map<String, Integer> allowed(String rule) {
        Map<String, Integer> m = new TreeMap<>();
        for (Allow a : ALLOW) if (a.rule().equals(rule)) m.merge(a.file(), a.count(), Integer::sum);
        return m;
    }

    static void guard(String rule, Function<List<ArchScan.Src>, List<ArchScan.Hit>> scan) {
        String d = diff(rule, scan.apply(srcs), allowed(rule));
        assertTrue(d == null, d);
    }

    // ---------------- M5 ----------------

    /** jump / sprint / sneak 只经 propose / proposeJump / require（KeyArbiterTest 的加强版：按类型认接收者，不按变量名） */
    @Test
    void m5KeysOnlyViaArbiter() {
        guard("M5.keys", ArchScan::m5Keys);
    }

    @Test
    void m5LookWritersOnlyInBotInputOrWriter() {
        guard("M5.look", ArchScan::m5Look);
    }

    @Test
    void m5HotbarWritersOnlyInBotInputOrWriter() {
        guard("M5.hotbar", ArchScan::m5Hotbar);
    }

    @Test
    void m5UseWritersOnlyInBotInputOrWriter() {
        guard("M5.use", ArchScan::m5Use);
    }

    @Test
    void m5MoveVectorOnlyInBotInputOrWriter() {
        guard("M5.move", ArchScan::m5Move);
    }

    @Test
    void m5NoDirectPlayerRotationSlotOrUse() {
        guard("M5.mc", ArchScan::m5Mc);
    }

    @Test
    void m5ChannelEntryCallersAreRegistered() {
        guard("M5.calls", ArchScan::m5Calls);
    }

    /**
     * 选格 / F 的提议（proposeHold / proposeSelect / proposeSwap 的调用）只在这几处：BotInput 自己、InputWriter（执行仲裁后的 HOTBAR 捆）、
     * input/Hands（宿主代码动手的唯一出口；副手放什么归 EquipmentNormalizer）。ElytraNet 的鞘翅 / 胸甲选格没迁（pl/hands 范围外），只准减
     */
    static final Map<String, Integer> HAND_CALLS = Map.of(
            "input/BotInput.java", 6, "input/InputWriter.java", 6, "input/Hands.java", 4);

    @Test
    void handsOnlyViaHands() throws IOException {
        Pattern call = Pattern.compile("(?<!void |boolean )\\b(proposeHold|proposeSelect|proposeSwap)\\(");
        Map<String, Integer> got = new TreeMap<>();
        for (var t : ArchScan.texts().entrySet()) {
            int n = (int) call.matcher(t.getValue()).results().count();
            if (n > 0) got.put(t.getKey(), n);
        }
        assertEquals(new TreeMap<>(HAND_CALLS), got, "选格 / F 只经 input/Hands（新调用处改走 Hands；ElytraNet 迁走就把它的计数降下来）");
    }

    /** CARTWORTH1226 */
    @Test
    void worldSideDoesNotWeighFights() throws IOException {
        Pattern judge = Pattern.compile("\\b(BlastTrade|NeedValue|Opening)\\s*\\.|\\bAttackUtility\\s*\\.\\s*(?!HORIZON\\b)");
        var hits = new java.util.ArrayList<String>();
        for (var t : ArchScan.texts().entrySet()) {
            String path = t.getKey();
            if ((path.startsWith("unit/") || path.startsWith("brain/perception/") || path.startsWith("brain/mech/"))
                    && judge.matcher(String.join("\n", ArchScan.strip(t.getValue()))).find()) hits.add(path);
        }
        assertTrue(hits.isEmpty(), hits.toString());
    }

    @Test
    void privateStateOnlyForObserver() throws IOException {
        Pattern call = Pattern.compile("(?:\\b(\\w+(?:\\.player\\(\\))?)\\s*)?(?:\\.|::)\\s*"
                + "(getHealth|getAbsorptionAmount|getAttackStrengthScale|getFoodData|getInventory|hasEffect|getEffect|getActiveEffects)\\b");
        Map<String, Integer> got = new TreeMap<>();
        for (var t : ArchScan.texts().entrySet()) {
            String path = t.getKey();
            if (!path.startsWith("unit/") && !path.startsWith("brain/perception/")) continue;
            var m = call.matcher(String.join("\n", ArchScan.strip(t.getValue())));
            while (m.find()) {
                String receiver = m.group(1), method = m.group(2);
                if ("p".equals(receiver) || "observer".equals(receiver) && path.endsWith("/Visibility.java")) continue;
                if ("player".equals(receiver) && Set.of("unit/Soldier.java", "unit/MacePack.java", "unit/SupplyJobs.java").contains(path)) continue;
                if (path.equals("unit/SupplyJobs.java") && ("p.player()".equals(receiver) || "pending.player()".equals(receiver))) continue;
                // 药箭和药水物品组件中的 MobEffectInstance，不是实体。
                if (("arrowEffect".equals(receiver) || "potionEffect".equals(receiver)) && method.equals("getEffect")
                        && (path.endsWith("/SoldierHands.java") || path.endsWith("/SnapshotBuilder.java"))) continue;
                got.merge(path + ":" + receiver + "." + method, 1, Integer::sum);
            }
        }
        assertEquals(Map.of("unit/ShulkerProbe.java:o.getInventory", 1), got);
    }

    // ---------------- M0 ----------------

    @Test
    void m0PathAdoptionOnlyAtRegisteredSites() {
        guard("M0.adopt", ArchScan::m0Adopt);
    }

    @Test
    void m0PathDropOnlyAtRegisteredSites() {
        guard("M0.drop", ArchScan::m0Drop);
    }

    @Test
    void m0CallerReplansOnlyAtRegisteredSites() {
        guard("M0.callerReplan", ArchScan::m0CallerReplan);
    }

    @Test
    void m0MeansSwitchesOnlyAtRegisteredSites() {
        guard("M0.meansSwitch", ArchScan::m0MeansSwitch);
    }

    /**
     * M0 第 1 阶段接管的地面决策点（o11_decision_registry #2 直走卡住、#6 / #20 挖绕比价、#23 往上比价、#26 没路）：旧的冷却与比较已删，
     * 只经 GroundIntent（MoveIntent 的选 / 守 / 失败记忆 / 到不了）。旧名字回来 = 旧路径回来
     */
    /** 一个职责分在几个文件里时按一份读 */
    private static String joined(String... files) {
        return java.util.Arrays.stream(files).flatMap(f -> srcs.stream().filter(s -> s.rel().equals(f)).findFirst().orElseThrow().code().stream())
                .collect(java.util.stream.Collectors.joining("\n"));
    }

    @Test
    void m0GroundDecisionsOnlyViaGroundIntent() {
        String nav = joined("move/Navigator.java", "move/StuckDig.java").replace("nav.m0.", "m0.");
        for (String legacy : List.of("cmpQuiet", "CMP_QUIET", "upUntil", "boolean upWalkWon", "upGoal", "noDirectUntil = now + 2 *", "cost() < cmpWalk.cost()",
                "cost() < upEdit.cost()", "est < rest", "est < s.cost()"))
            assertFalse(nav.contains(legacy), "Navigator 又有了 M0 已接管的旧决策：" + legacy);
        for (String live : List.of("m0.digVerdict(", "m0.upVerdict(", "m0.digWorth(", "m0.digQuiet(", "m0.upQuiet(", "m0.upWalkWon(", "m0.directStuck(",
                "m0.directBlocked(", "m0.unreachable(", "m0.holding("))
            assertTrue(nav.contains(live), "Navigator 不再经 GroundIntent 做这一处决定：" + live);
        String plan = String.join("\n", srcs.stream().filter(s -> s.rel().equals("move/PlanState.java")).findFirst().orElseThrow().code());
        int noPath = plan.indexOf("case NO_PATH ->");
        assertTrue(noPath >= 0 && !plan.substring(noPath, plan.indexOf("}", noPath)).contains("giveUpTicks"), "没路的等待又回到 giveUpTicks（M0 #26 由 GroundIntent.holdTicks 定）");
    }

    /**
     * W5 P0-2 / P0-3（data/20261123_w5_play2）：路走完算到达要看高差（Goal.level），不只看水平；粗层在算的只走路（walkOnly）只挡改地形的搜索，
     * 已采用的改地形路只在权限 / 场合不许时作废
     */
    @Test
    void w5P0ArrivalLevelAndWalkOnlyKeepsAdoptedEditPath() {
        String nav = String.join("\n", srcs.stream().filter(s -> s.rel().equals("move/Navigator.java")).findFirst().orElseThrow().code());
        int arrived = nav.indexOf("m0.arrived(now)");
        int done = nav.lastIndexOf("if (d.done) {", arrived);
        assertTrue(done >= 0 && nav.substring(done, arrived).contains("want.level(sy)"), "到达又只看水平距离");
        int allowed = nav.indexOf("boolean editAllowed =");
        assertTrue(allowed >= 0 && !nav.substring(allowed, nav.indexOf(';', allowed)).contains("walkOnly"), "editAllowed 带上了只走路");
        int gate = nav.indexOf("if (!editAllowed) {");
        int drop = nav.indexOf("PlanState.Reason.EDIT_PATH");
        assertTrue(gate >= 0 && drop > gate && !nav.substring(gate, drop).contains("}"), "作废已采用的改地形路不再只看权限 / 场合");
        assertFalse(nav.contains("if (!editOk) {"), "旧的一道闸回来了：只走路又会作废已采用的改地形路");
    }

    /** W5 P1（W5.md「W5 P1」）：卡住兜底按导航在追的点量（P1-4）；IdleWatch 只按生效的仪态豁免（P1-IW） */
    @Test
    void w5P1StuckDigAimAndIdleWatchCeremony() {
        java.util.function.Function<String, String> code = rel -> String.join("\n", srcs.stream().filter(s -> s.rel().equals(rel)).findFirst().orElseThrow().code());
        String nav = joined("move/Navigator.java", "move/StuckDig.java").replace("nav.stuckAim(", "stuckAim(").replace("nav.airAsked", "airAsked");
        int body = nav.indexOf("boolean stuckDig(");
        String dig = nav.substring(body, nav.indexOf("return dug;", body));
        assertTrue(dig.contains("stuckAim(dest, airAsked)") && dig.contains("digToward(p, g, aim, now)"), "卡住兜底又按空中目标本身量 / 挖");
        assertFalse(dig.contains("dest.x - p.getX()"), "卡住兜底的距离又按 dest 算");
        assertTrue(nav.contains("airAsked = airWant;"), "投影点没记给卡住兜底");
        String idle = code.apply("unit/IdleWatch.java");
        assertTrue(idle.contains("u.posture().isDefault()") && !idle.contains("Ceremony.DEFAULT.equals("), "IdleWatch 又按整条记录比仪态：记着的朝向对象会让它永远不报");

        // W5-MACE-1
        String cl = code.apply("brain/core/CommandLayer.java");
        assertTrue(cl.contains("public boolean groundEdits() {") && cl.contains("return !flightPreferred;"), "改地形只看 M0 选没选飞");
        // W5-MACE-2
        for (String rel : new String[]{"brain/skill/idle/CeremonyPosture.java", "unit/CeremonyItems.java", "army/LeaderDispatcher.java", "army/PostureCommands.java"})
            assertFalse(code.apply(rel).contains("equals(Ceremony.DEFAULT)"), rel + " 又按整条记录判仪态是否默认");
    }

    /**
     * M0 第 2a 段（o11_decision_registry #40-#43，11-21）：珍珠 / 风弹跳由 TravelIntent（MoveIntent）选。旧的珍珠门、对岸自找、风弹回退、
     * 赶路珍珠的血量门槛回来即红
     */
    @Test
    void m0TravelMeansOnlyViaTravelIntent() {
        java.util.function.Function<String, String> code = rel -> String.join("\n", srcs.stream().filter(s -> s.rel().equals(rel)).findFirst().orElseThrow().code());
        String ls = joined("unit/SoldierHost.java", "unit/Soldier.java", "unit/FlightIntake.java"), lift = joined("brain/skill/mace/FollowLift.java", "brain/skill/mace/HopTakeoff.java", "brain/skill/mace/LiftDrop.java"), pearl = code.apply("brain/skill/mace/TravelPearl.java"),
                bank = code.apply("move/PearlCrossing.java");
        for (String legacy : List.of("PearlCrossing.destination(", "crossingFrom", "crossingAnchor", "newBank", "sameAnchor", "triedCrossing("))
            assertFalse(ls.contains(legacy), "liftView 又有了 M0 已接管的珍珠门：" + legacy);
        for (String live : List.of("travel.decide(", "travel.observe(", "travel.bank(", "s.lift.windJump = travel.windJump"))
            assertTrue(ls.contains(live), "liftView 不再经 TravelIntent 选过地形手段：" + live);
        assertFalse(bank.contains(" destination("), "PearlCrossing 又自己沿直线找对岸");
        assertFalse(pearl.contains("pearlMinHp"), "赶路珍珠又有了血量门槛（作者 11-20：只判 RouteParams.pearlSurvives）");
        assertTrue(pearl.contains("RouteParams.pearlSurvives("), "赶路珍珠的可行性不经 RouteParams.pearlSurvives");
        int method = lift.indexOf("public static Method method(");
        assertTrue(method >= 0 && !lift.substring(method, lift.indexOf("\n    }", method)).contains("Method.WIND"), "FollowLift.method 又把风弹当鞘翅的回退");
        String descend = joined("brain/skill/mobility/Descend.java", "brain/skill/mobility/VoidCrossing.java", "brain/skill/mobility/RescueMove.java");
        assertFalse(descend.contains("pearlMinHp("), "Descend 又有了赶路珍珠的血量门槛（作者 11-20：只判 RouteParams.pearlSurvives）");
        // 2b（11-21）：飞不飞、风弹起不起、下高处用哪种只经 TravelIntent / 选路效用（登记表 #35-#39、#42、#44）
        for (String legacy : List.of("flightDraw", "FlightDraw.", "BridgeFlight.overBridge(", "BridgeFlight.minLeg(", "Navigator.waterAhead("))
            assertFalse(ls.contains(legacy), "liftView 又有了旧的起飞选择：" + legacy);
        assertTrue(ls.contains("travel.flight") && ls.contains("travel.combat("), "liftView 的飞不经 TravelIntent / 不接 §2.8 交接");
        assertFalse(lift.contains("travel.windLaunch"), "FollowLift 又自己抽签起风弹（登记表 #42）");
        assertFalse(descend.contains("descend.order"), "Descend 又按习惯顺序选下高处的做法（登记表 #44）");
        // W3 I2 / I9 / W3-1
        String travel = code.apply("move/TravelIntent.java");
        assertFalse(travel.contains("refusedUntil") || travel.contains("VERDICT_TTL"), "TravelIntent 又有了第二份失败记忆（I2：验证拒绝只进 MoveIntent 失败记忆）");
        assertFalse(ls.contains("chaseGoal(") || ls.contains("chaseDest"), "liftView 又按来源另判追敌终点（I9：终点只取 Goals.goalOf，用途查 MoveIntent.purpose）");
        assertTrue(ls.contains("MoveIntent.purpose(") && ls.contains("Goals.goalOf("), "liftView 的 M0 入口不经 I9");
        assertTrue(ls.contains("s.lift.retryAllowed = travelOrder || cmd.flightRetryAllowed("), "经 M0 的兵又被命令层的起飞退避挡（W3-1：并入 M0 失败记忆）");
    }

    // ---------------- M8 ----------------

    /** Navigator.moveTo 只有 BotUnit.navTo 一处，且那里的终点只从 Goals.goalOf 读 */
    @Test
    void m8MoveToOnlyViaGoals() throws IOException {
        guard("M8.moveTo", ArchScan::m8MoveTo);
        ArchScan.Hit h = ArchScan.m8MoveTo(srcs).get(0);
        List<String> code = srcs.stream().filter(s -> s.rel().equals(h.file())).findFirst().orElseThrow().code();
        String before = String.join("\n", code.subList(Math.max(0, h.line() - 4), h.line() - 1));
        assertTrue(before.contains("goals.set(") && before.contains("Goals.goalOf("), "moveTo 的调用点前面不再是 goals.set + Goals.goalOf：\n" + before);
    }

    @Test
    void m8NoOtherNavigatorGoalSetters() {
        guard("M8.goalBypass", ArchScan::m8GoalBypass);
    }

    @Test
    void m8NoSecondGoalType() {
        guard("M8.goalTypes", ArchScan::m8GoalTypes);
    }

    @Test
    void m8OwnDestinationSkillsAreRegistered() {
        guard("M8.ownDestination", ArchScan::m8OwnDestination);
    }

    // ---------------- R4 一个语义一个实现（AG1128 R4） ----------------

    /** 敌我只经 Relations（记分板 isAlliedTo 只在 Relations / TeamCache / Visibility） */
    @Test
    void alliedOnlyViaRelations() {
        guard("R4.allied", ArchScan::r4Allied);
    }

    /** Boss 与锤兵判敌只经 Relations.of（relations_1207 §4 C4）：不直接读记分板同队或军队之间的 hostileTo */
    @Test
    void enemyJudgedOnlyViaRelations() {
        guard("REL.enemy", ArchScan::relEnemyDirect);
    }

    /** 实体对实体的视线只经 LosCache.canSee / clearRay（原版 hasLineOfSight 只在 MtWorld） */
    @Test
    void entitySightOnlyViaLosCache() {
        guard("R4.los", ArchScan::r4Los);
    }

    /** 感知的「看见」只经 LosCache.sees / canSee（隐身 / 雾判定一处，AG1128 R4b） */
    @Test
    void perceptionSightOnlyViaLosCache() {
        guard("R4b.sees", ArchScan::r4bSees);
    }

    @Test
    void angleHelpersOnlyInAngles() {
        guard("R4.angles", ArchScan::r4Angles);
    }

    @Test
    void angleScannerFindsPitchInsideClamps() {
        var source = planted("brain/skill/Look.java", """
                double p = -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)));
                float q = (float) Math.clamp(-Math.toDegrees(
                        Math.atan2(dy, Math.max(dh, 0.5))), -60, 60);
                """);
        assertEquals(2, ArchScan.r4Angles(source).size());
    }

    @Test
    void angleScannerFindsShiftedDeploymentYaw() {
        var source = planted("deploy/Placement.java", """
                float yaw = (float) Math.toDegrees(Math.atan2(
                        centre.getZ() - site.getZ(), centre.getX() - site.getX())) - 90f;
                double other = Math.toDegrees(Math.atan2(dz, dx)) - 90.5;
                """);
        assertEquals(1, ArchScan.r4Angles(source).size());
    }

    @Test
    void columnKeyOnlyInCellKey() {
        guard("R4.columnKey", ArchScan::r4ColumnKey);
    }

    @Test
    void horizontalDistanceOnlyInVec3() {
        guard("R4.horizontal", ArchScan::r4Horizontal);
    }

    @Test
    void standableImplementationsOnlyShrink() {
        guard("R4.stand", ArchScan::r4Stand);
    }

    @Test
    void combatReusesFallAndCartGeometry() throws IOException {
        var sources = ArchScan.texts();
        Pattern reducedFall = Pattern.compile("\\bprotect\\s*\\(\\s*(?:Ballistics\\s*\\.\\s*)?fallDamage\\s*\\(");
        List<String> duplicated = sources.entrySet().stream()
                .filter(e -> !e.getKey().equals("brain/core/Ballistics.java"))
                .filter(e -> reducedFall.matcher(ArchScan.strip(e.getValue(), false, null)).find())
                .map(Map.Entry::getKey).toList();
        assertTrue(duplicated.isEmpty(), "Use Ballistics.protectedFallDamage: " + duplicated);

        String cart = ArchScan.strip(sources.get("unit/CartProbe.java"), false, null);
        assertFalse(Pattern.compile("\\.\\s*isFaceSturdy\\s*\\(").matcher(cart).find(),
                "Cart support uses StandShape.sturdyFloor");
        assertFalse(Pattern.compile("\\bworld\\s*\\.\\s*clip\\s*\\(").matcher(cart).find(),
                "Cart block rays use MtWorld.raycast");
        assertTrue(Pattern.compile("\\bcart\\s*\\.\\s*isPrimed\\s*\\(").matcher(cart).results().count() <= 1,
                "Cart placement validation uses one existing-cart predicate");

        String boss = ArchScan.strip(sources.get("boss/BossSummons.java"), false, null);
        assertTrue(Pattern.compile("\\bTntBombard\\s*\\.\\s*cooldownLeft\\s*\\(").matcher(boss).results().count() <= 1,
                "Boss artillery shares the TNT gate cooldown check");
    }

    // ---------------- U 面板（AG1128 R7） ----------------

    /** 箱子面板只继承 PanelMenu（点击前置：viewer、格类 → PanelClick、stale、权限只写一处） */
    @Test
    void chestPanelsExtendPanelMenu() {
        guard("U.menu", ArchScan::uMenu);
    }

    /** PanelMenu 的面板不认原版 ClickType（守则 2 一套点法由 PanelClick.of 归一） */
    @Test
    void panelMenusDoNotReadClickTypes() {
        guard("U.click", ArchScan::uClick);
    }

    /** 面板格的说明只在 PanelCell 写进物品（守则 15 / 16 的分段一处保证） */
    @Test
    void itemLoreOnlyInPanelCell() {
        guard("U.lore", ArchScan::uLore);
    }

    /**
     * 说明只按段写（AG1128 R7b，U-G1）：按字符串猜段的旧写法（StrikePanel.button / stateButton(…, String...)、PanelCell.legacy）已删，
     * 不许再出现；PanelCell 里也不许再有猜段函数（原棘轮 legacy_lore.txt 降到 0 后删掉）。R7c：上游交 PanelCell.Line，
     * kv / stat 的参数不许从串里 substring / split 出来，写面板格的文件不许按「：」「，」空格切串，拆串函数（labelled、templateLore…）不许回来
     */
    @Test
    void loreIsWrittenBySectionsOnly() throws IOException {
        List<String> bad = new ArrayList<>();
        for (ArchScan.Src s : srcs) {
            if (s.rel().startsWith("brain/")) continue;
            List<String> code = s.code();
            for (int i = 0; i < code.size(); i++) {
                String l = code.get(i);
                if (ArchScan.LEGACY_LORE.matcher(l).find() || ArchScan.LORE_SPLIT.matcher(l).find() || ArchScan.LORE_SPLITTERS.matcher(l).find())
                    bad.add(s.rel() + ":" + (i + 1) + "  " + l.trim());
            }
            if (s.rel().equals("ui/PanelCell.java"))
                for (int i = 0; i < code.size(); i++)
                    if (ArchScan.LORE_GUESS.matcher(code.get(i)).find()) bad.add(s.rel() + ":" + (i + 1) + "  " + code.get(i).trim());
        }
        // R7c：写面板格的文件里不许把说明串按冒号 / 逗号 / 空格切开，也不许把「标签：值」拼好了交进说明段（上游交 PanelCell.Line）
        for (var t : ArchScan.texts().entrySet()) {
            if (t.getKey().startsWith("brain/")) continue;
            String[] lines = ArchScan.strip(t.getValue(), true, null).split("\n", -1);
            if (java.util.Arrays.stream(lines).noneMatch(l -> l.contains("PanelCell"))) continue;
            for (int i = 0; i < lines.length; i++)
                if (ArchScan.LORE_CUT.matcher(lines[i]).find() || ArchScan.LORE_PREJOINED.matcher(lines[i]).find()) bad.add(t.getKey() + ":" + (i + 1) + "  " + lines[i].trim());
        }
        assertTrue(bad.isEmpty(), "说明按字符串猜段 / 切串（用 PanelCell 的 unavailable / intro / kv / left / right 分段写，上游交 PanelCell.Line）：\n  "
                + String.join("\n  ", bad));
    }

    static final String SETTING_HEADER = """
            # 设置项字面量棘轮（AG1128 R7 第 3 项；SettingKey 的命令写法 / 存档键在 SettingKey.java 之外写成字符串字面量的次数，逐文件）。
            # 一行「文件 次数」。变多 = 红（用 SettingKey.X.command / .save / .template() / LeaderDispatcher.Action.set）；
            # 剩下的多是同名的别的东西（TNT 的 gates、faction 动作 deploy、值 clear），只准减。
            """;

    /** 设置项的写法只在 SettingKey：别处的同名字符串字面量只准减少 */
    @Test
    void settingKeyLiteralsOnlyShrink() throws IOException {
        Set<String> words = new TreeSet<>();
        for (SettingKey k : SettingKey.of(SettingKey.Group.GATE, SettingKey.Group.ARMY, SettingKey.Group.SQUAD)) {
            words.add(k.command);
            if (k.save != null) words.add(k.save);
        }
        Pattern lit = Pattern.compile("\"(" + String.join("|", words) + ")\"");
        Map<String, Integer> got = new TreeMap<>();
        for (var t : ArchScan.texts().entrySet()) {
            if (t.getKey().equals("world/SettingKey.java")) continue;
            int n = 0;
            for (java.util.regex.Matcher m = lit.matcher(t.getValue()); m.find(); ) n++;
            if (n > 0) got.put(t.getKey(), n);
        }
        String d = ArchScan.countDiff("setting_literals.txt", got, SETTING_HEADER);
        assertTrue(d == null, "设置项字面量棘轮（common/src/test/resources/arch/setting_literals.txt）：\n  " + d);
    }

    @Test
    void blockRaysUseMtWorld() {
        guard("R4.blockRay", ArchScan::r4BlockRay);
    }

    @Test
    void weaponClassificationUsesItemCaps() {
        guard("R4.itemClass", ArchScan::r4ItemClass);
    }

    @Test
    void targetModeUsesSharedRules() {
        guard("R4.targetMode", ArchScan::r4TargetMode);
    }

    /** 日志（AG1128 R8.7，U-G9）：模组 logger 只在 brain/core/ModLog 建；限频器只有 Dbg.Gate */
    @Test
    void oneLoggerOneRateLimiter() throws IOException {
        List<String> bad = new ArrayList<>();
        for (var t : ArchScan.texts().entrySet()) {
            String source = ArchScan.strip(t.getValue(), true, null);
            if (!t.getKey().equals("brain/core/ModLog.java") && source.contains("LoggerFactory.getLogger")) bad.add("自建 logger：" + t.getKey());
            if (source.contains("BrainSystem.LOG")) bad.add("旧 logger 别名：" + t.getKey());
        }
        assertTrue(bad.isEmpty(), "日志经 ModLog.LOG：" + bad);
        guard("C.logLimiter", ArchScan::logLimiters);
    }

    /** 权限单入口（AG1128 R8.5，U-G10）：判权限等级 / ops 名单只在 Perm；requires 只挂在 PlayerEchoCommands 的顶层节点（子节点见 CommandTreeTest） */
    @Test
    void permissionChecksOnlyInPerm() throws IOException {
        Pattern level = Pattern.compile("Commands\\.hasPermission|LEVEL_GAMEMASTERS|\\.isOp\\(|withPermission\\(|PermissionSet"), req = Pattern.compile("\\.requires\\(");
        List<String> bad = new ArrayList<>();
        for (var t : ArchScan.texts().entrySet()) {
            String f = t.getKey();
            if (!f.equals("access/Perm.java") && level.matcher(t.getValue()).find()) bad.add("权限等级判断：" + f);
            if (!f.equals("ui/PlayerEchoCommands.java") && !f.startsWith("brain/") && req.matcher(t.getValue()).find()) bad.add("requires：" + f);
        }
        assertTrue(bad.isEmpty(), "权限只经 Perm（AG1128 R8.5）：" + bad);
        assertTrue(level.matcher(ArchScan.texts().get("access/Perm.java")).find(), "the scanner must see Perm's own check");
    }

    @Test
    void summonUsesOneStagingSiteAndDevEligibility() throws IOException {
        var sources = ArchScan.texts();
        String boss = ArchScan.strip(sources.get("boss/BossSummons.java"), true, null);
        for (String call : List.of("world", "nextCell")) {
            assertTrue(Pattern.compile("\\bStaging\\s*\\.\\s*" + call + "\\s*\\(").matcher(boss).results().count() <= 1,
                    "BossSummons uses one standby site resolver for preset and personal batches: " + call);
        }
        for (var source : sources.entrySet()) {
            if (source.getKey().equals("boss/SummonRequests.java")) continue;
            assertFalse(source.getValue().contains("需要自己的开发者图腾"),
                    "Dev generation refusal is shared through SummonRequests.stageDevProblem: " + source.getKey());
        }
    }

    @Test
    void factionTemplatesHaveOneLoaderAndOneArrivalPipeline() throws IOException {
        var sources = ArchScan.texts();
        String bossCode = sources.entrySet().stream().filter(entry -> entry.getKey().startsWith("boss/"))
                .map(entry -> ArchScan.strip(entry.getValue(), true, null)).collect(java.util.stream.Collectors.joining("\n"));
        for (String pattern : List.of("case\\s+BOSS_GATE\\s*->", "\\bSummonStaging\\.tick\\(", "\\bStaging\\.nextCell\\(",
                "\\bJamatoBoss\\.skills\\(", "\\btickLeaderSkills\\(server")) {
            assertEquals(1, Pattern.compile(pattern).matcher(bossCode).results().count(), pattern);
        }
        Pattern templatePath = Pattern.compile("\"/?fakesoldiers/bosses[/\"]");
        for (var entry : sources.entrySet()) {
            if (!entry.getKey().equals("boss/FactionTemplateLoader.java"))
                assertFalse(templatePath.matcher(entry.getValue()).find(), entry.getKey());
        }
        String summon = sources.get("boss/BossSummons.java") + sources.get("boss/LeaderSkillDriver.java") + sources.get("boss/SummonRequests.java");
        assertTrue(summon.contains("unit.leaderSkills(") && summon.contains("unit.tickLeaderSkills(self)"));
        assertFalse(summon.contains("Map.of(\"lawman\", 6)") || summon.contains("Map.of(\"soldier\", 6)"));
        assertFalse(summon.contains("SelectedBatch") || summon.contains("queueSelected"));
    }

    /** tnt / cannon set 键（AG1128 R8.3）：处理它们的文件里不再写成字面量（命令分发、面板草稿 diff、存档读写都从 SettingKey 取） */
    @Test
    void tntCannonKeysOnlyInSettingKey() throws IOException {
        Set<String> words = new TreeSet<>();
        for (SettingKey k : SettingKey.of(SettingKey.Group.TNT, SettingKey.Group.CANNON)) {
            words.add(k.command);
            words.add(k.save);
        }
        Pattern lit = Pattern.compile("\"(" + String.join("|", words) + ")\"");
        // StrikeStore 的出兵节奏 Delivery（"gap"）与别的阵营兵种数（"counts"）各两处是同名的别的东西；"speed" 是 11-12 上午旧档的读法（迁移留着）
        Map<String, Integer> allow = Map.of("deploy/StrikeStore.java", 5);
        List<String> bad = new java.util.ArrayList<>();
        for (String f : List.of("army/LeaderDispatcher.java", "ui/StrikePanel.java", "deploy/StrikeStore.java", "ui/PanelSpec.java", "deploy/NullStrike.java", "army/LeaderCommands.java")) {
            String text = ArchScan.texts().get(f);
            assertTrue(text != null, f);
            int n = 0;
            for (java.util.regex.Matcher m = lit.matcher(text); m.find(); ) n++;
            if (n > allow.getOrDefault(f, 0)) bad.add(f + " " + n);
        }
        assertTrue(bad.isEmpty(), "tnt / cannon 设置项写成了字面量（用 SettingKey.TNT_* / CANNON_*）：" + bad);
    }

    @Test
    void panelScannersCatchPlantedCases() {
        assertEquals(1, ArchScan.uMenu(planted("Plant.java", "final class Plant extends ChestMenu { }")).size());
        assertEquals(0, ArchScan.uMenu(planted("Plant.java", "final class Plant extends PanelMenu { }")).size());
        assertEquals(1, ArchScan.uMenu(planted("ui/Plant.java", "player.openMenu(new SimpleMenuProvider(factory, title));")).size());
        assertEquals(1, ArchScan.uMenu(planted("ui/Plant.java", "inv.setItem(PanelClick.PREV, arrow);")).size());
        assertEquals(0, ArchScan.uMenu(planted("ui/Plant.java", "PanelClick.renderPages(inv, rows, page, pages);")).size());
        assertEquals(1, ArchScan.uClick(planted("Plant.java", "final class Plant extends PanelMenu { boolean f(ClickType a) { return a == ClickType.PICKUP; } }")).size());
        assertEquals(0, ArchScan.uClick(planted("Plant.java", "final class Plant { boolean f(ClickType a) { return a == ClickType.PICKUP; } }")).size());
    }

    /** 大脑里的物品 id / 类别选择器只写在 ItemIds */
    @Test
    void itemIdLiteralsOnlyInItemIds() throws Exception {
        java.util.Set<String> ids = new java.util.TreeSet<>();
        for (java.lang.reflect.Field f : io.github.noncontextual.playerecho.brain.core.ItemIds.class.getFields())
            if (f.getType() == String.class && java.lang.reflect.Modifier.isStatic(f.getModifiers())) ids.add((String) f.get(null));
        assertTrue(ids.size() >= 20, "ItemIds 反射没读到常量：" + ids);
        List<ArchScan.Hit> hits = ArchScan.r4ItemIds(ArchScan.texts(), ids);
        assertTrue(hits.isEmpty(), "大脑里写成字面量的物品 id（用 brain/core/ItemIds 的常量）：" + hits);
        assertEquals(1, ArchScan.r4ItemIds(Map.of("brain/skill/Plant.java", "String s = \"minecraft:shield\"; // \"#heal\""), ids).size());
    }

    @Test
    void playerNameEncodingOnlyInPlayerNames() throws IOException {
        Pattern duplicate = Pattern.compile("\\[\\^?(?:A-Z|a-z|0-9|_){4}\\]|\\bSkinBundle\\s*\\.\\s*encodable(?:Name)?\\b");
        Map<String, String> sources = ArchScan.texts();
        List<String> bad = sources.entrySet().stream()
                .filter(e -> !e.getKey().equals("kits/PlayerNames.java"))
                .filter(e -> duplicate.matcher(ArchScan.strip(e.getValue(), true, null)).find())
                .map(Map.Entry::getKey).toList();
        assertTrue(duplicate.matcher(sources.get("kits/PlayerNames.java")).find(), "scanner must see the canonical character class");
        assertTrue(bad.isEmpty(), "玩家档案名统一用 PlayerNames：" + bad);
    }

    // ---------------- M7 / M6 / M1 ----------------

    @Test
    void m7ClaimTablesOnlyInReservations() {
        guard("M7.tables", ArchScan::m7Tables);
    }

    @Test
    void m6PhysicsOnlyInPrimitivesOrPhysicsLibrary() {
        guard("M6.physics", ArchScan::m6Physics);
    }

    @Test
    void m6PrimitiveTimingConstantsOnlyInPrimitives() {
        guard("M6.timingConst", ArchScan::m6TimingConst);
    }

    @Test
    void m1RouteParamsQuantitiesNotRewritten() {
        guard("M1.literals", ArchScan::m1Literals);
    }

    // ---------------- 耦合 ----------------

    /** 范围含 brain/data、brain/assign（AG1128 R1，ArchScan.PURE_EXTRA） */
    @Test
    void brainControlCoreSkillStayMcFree() {
        guard("C.purity", ArchScan::purity);
    }

    @Test
    void botPackageIsVanillaOnly() {
        guard("C.bot", ArchScan::botVanillaOnly);
    }

    @Test
    void fabricApiOnlyInFabricPlatformLayer() {
        guard("C.loader", ArchScan::loaderOnlyInPlatform);
    }

    /** build.gradle checkBrainPurity 原样（读 build.gradle 的目录与禁词、扫未抹注释的原文）：gradle 任务不在 test 里，这一条让 cc.sh unit 也看得见它红 */
    @Test
    void brainPurityGateAsGradleRunsIt() throws IOException {
        List<ArchScan.Hit> bad = ArchScan.gradlePurity();
        assertTrue(bad.isEmpty(), "build.gradle checkBrainPurity 会红（docs/SKILLS.md §2.4；注释里的 NullArmy / 根包类名也算）：\n  " + String.join("\n  ", bad.stream().map(Object::toString).toList()));
    }

    /** brain/data、brain/assign 按 build.gradle 的禁词扫原文（含注释）也是 0：P3 B 把它们并进 brainPureDirs 时 cc.sh purity 不会冒新红 */
    @Test
    void brainDataAssignPassGradlePurityWords() throws IOException {
        List<ArchScan.Hit> bad = ArchScan.gradlePurity(ArchScan.PURE_EXTRA);
        assertTrue(bad.isEmpty(), "brain/data、brain/assign 出现 build.gradle checkBrainPurity 的禁词（注释里也算）：\n  " + String.join("\n  ", bad.stream().map(Object::toString).toList()));
    }

    // ---------------- AG1128 R1 棘轮：基线在 common/src/test/resources/arch/，只准缩；缩了也要改基线（失败信息给出今天的全量文件） ----------------

    static final String REASON_HEADER = """
            # C7 注释棘轮基线（AG1128 R1；ArchScan.reasonComments：注释行里提到「作者」= 理由 / 裁决原话留在代码里）
            # 一行「文件 行数」，文件相对 io/github/noncontextual/playerecho/。变多 = 红（理由写进文档，代码注释只留 ID 指针）；变少也要把数降下来。
            """;

    static Map<String, String> approvalReasons(List<String> lines) {
        Map<String, String> reasons = new TreeMap<>();
        for (String l : lines) {
            String[] parts = l.split("\t", 2);
            assertTrue(parts.length == 2 && !parts[1].isBlank(), "反向边缺批准理由：" + l);
            assertNull(reasons.put(parts[0], parts[1]), "重复反向边：" + parts[0]);
        }
        return reasons;
    }

    @Test
    void coreAndMtDoNotImportUpstreamImplementations() {
        guard("C.brainInternal", ArchScan::brainInternalBackEdges);
    }

    @Test
    void saveParsingCatchesAreExplicit() {
        var hits = ArchScan.silentScopedCatches(srcs);
        String problem = diff("C.dataCatch", hits, Map.of(
                "army/Hostility.java", 1,          // Try a UUID before looking up a player name.
                "army/LeaderDispatcher.java", 1,  // Reject invalid command arguments.
                "army/OrderCommands.java", 1,
                "army/TemplateCommands.java", 1,
                "brain/data/ContentRegistry.java", 2, // Collects keyed errors for the failed load.
                "brain/data/JsonReq.java", 1));   // Delegates to the caller's failure reporter.
        assertTrue(problem == null, problem);
    }

    @Test
    void saveReaderPackagesCatchSilentFallbacks() {
        for (String pkg : List.of("unit", "boss", "kits", "ui", "bot", "mixin")) {
            var source = planted(pkg + "/SaveReader.java",
                    "catch (RuntimeException bad) { return null; }\n"
                            + "catch (RuntimeException bad) { ModLog.dataFailure(\"row\", bad); return null; }");
            assertEquals(1, ArchScan.silentScopedCatches(source).size(), pkg);
        }
    }

    @Test
    void dataReadersMustReportEmptyCatchFallbacks() {
        var source = planted("brain/data/SaveReader.java", """
                catch (RuntimeException bad) { return new JsonObject(); }
                catch (RuntimeException bad) { return java.util.List.of(); }
                catch (RuntimeException bad) { return new HashMap<>(); }
                catch (RuntimeException bad) { ModLog.dataFailure("row", bad); return Map.of(); }
                catch (RuntimeException bad) { return List.of("usable"); }
                """);
        assertEquals(3, ArchScan.silentScopedCatches(source).size());
    }

    @Test
    void targetModeScannerFindsSplitChecksWithPatternBinding() {
        var source = planted("unit/TargetReader.java", """
                return !e.isSpectator() && !TeamCache.teammate(p, e)
                        && !(e instanceof Player pl && pl.isCreative());
                boolean a = e.isCreative();
                boolean b = e.isSpectator();
                """);
        assertEquals(1, ArchScan.r4TargetMode(source).size());
    }

    /** 全图（包 + 根包 12 个虚拟模块）的反向边只准减少：noNewCycles 只看 route 视图，看不见 main 的大环（1_layers_deps.md L-T1） */
    @Test
    void wholeGraphBackEdgesOnlyShrink() throws IOException {
        Map<String, ArchScan.Edge> edges = moduleEdges();
        assertTrue(!edges.containsKey("world->root.ui"), "存档与世界设施通过启动层接入界面（AG1128 R11）");
        assertEquals(new TreeSet<>(approvalReasons(ArchScan.baselineLines("back_edges.txt")).keySet()),
                new TreeSet<>(ArchScan.backEdges(edges)),
                "全图反向边基线只能缩。新增、移除或未批准的边见差异。");
    }

    private Map<String, ArchScan.Edge> moduleEdges() throws IOException {
        Map<String, String> mods = ArchScan.rootModules();
        return ArchScan.edges(srcs, s -> ArchScan.pkgNode(s, mods));
    }

    @Test
    void brainPackagesAreAcyclic() throws IOException {
        var edges = new TreeMap<>(moduleEdges());
        edges.values().removeIf(edge -> !inModule(edge.from(), "brain") || !inModule(edge.to(), "brain"));
        assertEquals(List.of(), ArchScan.cycles(edges), "brain 包级依赖有环");
    }

    private static boolean inModule(String node, String module) {
        return node.equals("root." + module) || node.equals(module) || node.startsWith(module + "/");
    }

    @Test
    void brainCoreDoesNotDependOnSkillImplementations() throws IOException {
        List<ArchScan.Edge> bad = moduleEdges().values().stream()
                .filter(e -> inModule(e.from(), "brain/core") && inModule(e.to(), "brain/skill"))
                .toList();
        assertTrue(bad.isEmpty(), "AG1128 R14：快照和核心情境由事实与数据定义：" + bad);
    }

    @Test
    void brainDataConsumesOnlyCore() throws IOException {
        List<ArchScan.Edge> bad = moduleEdges().values().stream()
                .filter(e -> inModule(e.from(), "brain/data") && !inModule(e.to(), "brain/core"))
                .toList();
        assertTrue(bad.isEmpty(), "AG1128 R15：数据层只依赖核心类型：" + bad);
    }

    @Test
    void stagedBrainSnapshotsOwnTheirHandoff() throws IOException {
        var sources = ArchScan.texts();
        String host = sources.get("unit/SoldierHost.java") + sources.get("unit/Soldier.java");
        String scheduler = sources.get("brain/BrainSystem.java");
        assertTrue(host.contains("SnapshotWork prepareSnapshot("));
        assertFalse(host.contains("void finishSnapshot("));
        assertFalse(Pattern.compile("\\bsnapshot(?:Prepared|Reach|Contract|Terrain|InvGen|Mates|MateEpoch)\\s*[;=]")
                .matcher(DataSingleSourceTest.stripComments(host)).find(), "快照交接数据归单次 SnapshotWork");
        assertEquals(1, Pattern.compile("\\.host\\.recover\\(").matcher(scheduler).results().count(), "调度器共用宿主恢复入口");
        assertEquals(1, Pattern.compile("\\.mt\\.lastDecided\\s*=").matcher(scheduler).results().count(), "调度器共用已提交统计入口");
    }

    @Test
    void gameplayModulesAreAcyclic() throws IOException {
        Map<String, ArchScan.Edge> graph = ArchScan.edges(srcs, source -> {
            String node = ArchScan.pkgNode(source, Map.of());
            return brainNode(node) ? "brain" : node;
        });
        assertTrue(srcs.stream().noneMatch(ArchScan.Src::root), "AG1128 R11e D11：主源码归物理模块");
        assertEquals(List.of(), ArchScan.cycles(graph), "AG1128 R11e D11：模块依赖无环");
    }

    @Test
    void bootIsCompositionRoot() throws IOException {
        List<ArchScan.Edge> bad = moduleEdges().values().stream()
                .filter(e -> inModule(e.to(), "boot") && !inModule(e.from(), "boot"))
                .toList();
        assertTrue(bad.isEmpty(), "AG1128 R11d D1：只有启动装配可以依赖 boot：" + bad);
    }

    @Test
    void inputDoesNotDependOnMovement() throws IOException {
        List<ArchScan.Edge> bad = moduleEdges().values().stream()
                .filter(e -> inModule(e.from(), "input") && inModule(e.to(), "move"))
                .toList();
        assertTrue(bad.isEmpty(), "AG1128 R11d D3：移动反射经输入模块的接口接入：" + bad);
    }

    @Test
    void onlyBootDependsOnDeveloperTools() throws IOException {
        List<ArchScan.Edge> bad = moduleEdges().values().stream()
                .filter(e -> inModule(e.to(), "dev") && !inModule(e.from(), "dev") && !inModule(e.from(), "boot"))
                .toList();
        assertTrue(bad.isEmpty(), "AG1128 R11d D3：开发工具通过启动装配订阅模块事实：" + bad);
    }

    @Test
    void unitDoesNotDependOnDeployment() throws IOException {
        List<ArchScan.Edge> bad = moduleEdges().values().stream()
                .filter(e -> inModule(e.from(), "unit") && inModule(e.to(), "deploy"))
                .toList();
        assertTrue(bad.isEmpty(), "AG1128 R11d D2：单兵从接口读取部署事实：" + bad);
    }

    @Test
    void unitDoesNotDependOnArmy() throws IOException {
        List<ArchScan.Edge> bad = moduleEdges().values().stream()
                .filter(e -> inModule(e.from(), "unit") && inModule(e.to(), "army"))
                .toList();
        assertTrue(bad.isEmpty(), "AG1128 R11d D2：单兵从接口读取军队事实：" + bad);
    }

    @Test
    void deploymentDoesNotDependOnArmy() throws IOException {
        List<ArchScan.Edge> bad = moduleEdges().values().stream()
                .filter(e -> inModule(e.from(), "deploy") && inModule(e.to(), "army"))
                .toList();
        assertTrue(bad.isEmpty(), "AG1128 R11d D2：部署从接口读取军队事实：" + bad);
    }

    @Test
    void weaponsDoNotDependOnKitsArmyOrDeployment() throws IOException {
        List<ArchScan.Edge> bad = moduleEdges().values().stream()
                .filter(e -> inModule(e.from(), "weapons"))
                .filter(e -> inModule(e.to(), "kits") || inModule(e.to(), "army") || inModule(e.to(), "deploy"))
                .toList();
        assertTrue(bad.isEmpty(), "AG1128 R11d D4：武器从调用方接收配置、批次与权限：" + bad);
    }

    @Test
    void decisionsHaveOneDigestWriter() {
        Pattern old = Pattern.compile("\\bMtTrace\\b|\\bmtTrace\\s*\\(");
        var sites = ArchScan.grep("oldDecisionTrace", srcs, ArchScan.all(), old);
        assertTrue(sites.isEmpty(), sites.toString());
    }

    @Test
    void needDiagnosticsOwnTheirCounters() {
        Pattern counters = Pattern.compile("\\b(?:needTicks|needGrants|needMismatch|needDwellSum|needCells|needUnmapped)\\b");
        var sites = ArchScan.grep("needCounters", srcs, ArchScan.not("brain/NeedDiagnostics.java"), counters);
        assertTrue(sites.isEmpty(), sites.toString());
    }

    @Test
    void unitsAcquireThroughTheCurrentTargetPolicy() {
        Pattern old = Pattern.compile("\\b(?:TargetSelector\\.(?:Candidate|Senses)|addCandidate\\s*\\(|crowdScan\\s*\\()");
        var sites = ArchScan.grep("oldTargetAcquisition", srcs, s -> s.under("unit/"), old);
        assertTrue(sites.isEmpty(), "Target acquisition uses SimpleTargetPolicy: " + sites);
    }

    @Test
    void inventoryTransactionsUseOneVanillaAdapter() {
        Pattern hands = Pattern.compile("\\bimplements\\s+(?:[\\w.]+\\.)?InvTxnRunner\\.Hands\\b");
        var sites = ArchScan.grep("inventoryTxnHands", srcs, ArchScan.all(), hands);
        assertEquals(List.of("input/InventoryTxnHands.java"), sites.stream().map(ArchScan.Hit::file).toList(), sites.toString());
    }

    @Test
    void skillGatesUseTheCompiledPlanAndOrderedChain() {
        Pattern retired = Pattern.compile("\\b(?:perfGateTables|perfGateFlat|flatGates|SkillClaims\\s*\\.\\s*"
                + "(?:tables|gate|free|derived|running|triggered|preemptions|heldBodyFast))\\b");
        var sites = ArchScan.grep("retiredSkillGatePaths", srcs, ArchScan.all(), retired);
        assertTrue(sites.isEmpty(), "The compiled plan and GateChain own runtime gate evaluation: " + sites);
    }

    @Test
    void inputConsumesHostFacts() throws IOException {
        List<ArchScan.Edge> bad = moduleEdges().values().stream()
                .filter(e -> inModule(e.from(), "input"))
                .filter(e -> inModule(e.to(), "unit") || inModule(e.to(), "army") || inModule(e.to(), "kits"))
                .toList();
        assertTrue(bad.isEmpty(), "AG1128 R11e D8–D9：输入从宿主接口读取单兵、军队及配装事实：" + bad);
    }

    @Test
    void kitsDoNotDependOnArmyDeploymentOrBoss() throws IOException {
        List<ArchScan.Edge> bad = moduleEdges().values().stream()
                .filter(e -> inModule(e.from(), "kits"))
                .filter(e -> inModule(e.to(), "army") || inModule(e.to(), "deploy") || inModule(e.to(), "boss"))
                .toList();
        assertTrue(bad.isEmpty(), "AG1128 R11e D7：军队、部署及 Boss 提供配装所需事实：" + bad);
    }

    @Test
    void movementConsumesHostFacts() throws IOException {
        List<ArchScan.Edge> bad = moduleEdges().values().stream()
                .filter(e -> inModule(e.from(), "move"))
                .filter(e -> inModule(e.to(), "unit") || inModule(e.to(), "army") || inModule(e.to(), "deploy"))
                .toList();
        assertTrue(bad.isEmpty(), "AG1128 R11e D8、D10：移动从宿主获取单兵、军队及部署事实：" + bad);
    }

    @Test
    void waterExitOwnsTheTakeoverLifecycle() {
        Pattern beforeTakeover = Pattern.compile("\\b(?:WaterExit\\s*\\.\\s*(?:Exit|Kind|plan|valid|start|deepAt|dryNear|plannedCrossing)\\b"
                + "|ExitClaims|exitDoneSeen|exitEpisode|exitBudgetTick|noExitUntil|noPlaceUntil|exitBan|followExit\\s*\\(|plannedCrossing\\s*\\(|waterExit\\s*\\()");
        Pattern exitDetails = Pattern.compile("\\b(?:WaterExit|navExitDone|navExit)\\b");
        var navigator = ArchScan.grep("waterExitLifecycle", srcs, s -> s.rel().equals("move/Navigator.java"), beforeTakeover);
        var input = ArchScan.grep("waterExitInputFacts", srcs, s -> s.rel().equals("input/BotInput.java"), exitDetails);
        assertTrue(navigator.isEmpty(), "WaterExitTakeover owns exit selection and state: " + navigator);
        assertTrue(input.isEmpty(), "BotInput receives only the water-exit hand requirement: " + input);
    }

    @Test
    void onlyBootDependsOnInterface() throws IOException {
        List<ArchScan.Edge> bad = moduleEdges().values().stream()
                .filter(e -> inModule(e.to(), "ui") && !inModule(e.from(), "ui") && !inModule(e.from(), "boot"))
                .toList();
        assertTrue(bad.isEmpty(), "AG1128 R11e D5：游戏模块发布事件，只有启动层接入界面：" + bad);
    }

    @Test
    void onlyBootAndUiDependOnBoss() throws IOException {
        List<ArchScan.Edge> bad = moduleEdges().values().stream()
                .filter(e -> inModule(e.to(), "boss") && !inModule(e.from(), "boss"))
                .filter(e -> !inModule(e.from(), "boot") && !inModule(e.from(), "ui"))
                .toList();
        assertTrue(bad.isEmpty(), "AG1128 R11e D6：Boss 编排经启动层提供给下层：" + bad);
    }

    @Test
    void navigationHostDoesNotDependOnArmyOrDeployment() throws IOException {
        Set<String> navigation = Set.of("Navigator", "NavService", "SharedRouting", "AllyBlocks", "RoadWork",
                "QueueGate", "SideRoute", "StepExecutor", "Unstick", "WaterExitTakeover", "WebCutter");
        Map<String, String> mods = ArchScan.rootModules();
        List<ArchScan.Edge> bad = ArchScan.edges(srcs, s -> navigation.contains(s.cls()) ? "navigation" : ArchScan.pkgNode(s, mods))
                .values().stream().filter(e -> e.from().equals("navigation") && (inModule(e.to(), "army") || inModule(e.to(), "deploy"))).toList();
        assertTrue(bad.isEmpty(), "AG1128 R11：导航宿主从调用方接收权限及组队和方块事实：" + bad);
    }

    /**
     * AG1128 R3 L-T2：brain 下任何包都不引根包 / bot / platform（宿主的事实经 brain 里的口子由宿主装进来：McBlockGrid / ItemCaps / Visibility 的谓词、
     * SnapshotBuilder.InputFacts、ExplosiveIndex 的事件入口）；全图强连通分量里 brain 的包不与别的节点同环
     */
    @Test
    void brainFormsNoCycleWithHost() throws IOException {
        Map<String, ArchScan.Edge> edges = moduleEdges();
        List<String> bad = new ArrayList<>();
        for (ArchScan.Edge e : edges.values())
            if (brainNode(e.from()) && (e.to().startsWith("root.") || e.to().matches("(bot|platform)(/.*)?"))) bad.add(e.from() + " -> " + e.to() + " " + e.classes());
        for (Set<String> c : ArchScan.cycles(edges))
            if (c.stream().anyMatch(ArchitectureGuardTest::brainNode) && !c.stream().allMatch(ArchitectureGuardTest::brainNode)) bad.add("brain 与宿主同环：" + c);
        assertTrue(bad.isEmpty(), "brain → 根包 / bot / platform（L-T2，宿主事实走口子注入）：\n  " + String.join("\n  ", bad));
    }

    static boolean brainNode(String n) {
        return n.equals("brain") || n.startsWith("brain/");
    }

    /** 根包每个类都登记在一个虚拟模块里；登记表里的类都还在 */
    @Test
    void rootFilesHaveAModule() throws IOException {
        Map<String, String> mods = ArchScan.rootModules();
        Set<String> root = new TreeSet<>();
        for (ArchScan.Src s : srcs) if (s.root()) root.add(s.cls());
        List<String> bad = new ArrayList<>();
        for (String c : root) if (!mods.containsKey(c)) bad.add("没登记模块：" + c);
        for (String c : mods.keySet()) if (!root.contains(c)) bad.add("登记了但根包里没有（删掉或改名）：" + c);
        assertTrue(bad.isEmpty(), "common/src/test/resources/arch/root_modules.txt：\n  " + String.join("\n  ", bad));
    }

    static final Set<String> SWITCH_KINDS = Set.of("debug", "rollback", "tuning", "test-only");

    @Test
    void jvmStringPropertiesUseSwitchRegistry() throws IOException {
        assertEquals(List.of(), ArchScan.rawProperties(ArchScan.texts()), "Use SwitchRegistry.property for JVM properties");
    }

    /** -D / 环境变量开关（C14）：src/main 读到的每个键都在 arch/switches.tsv 登记（类别 + 读它的类），表里的键都还在读；键不是字面量的读法只在登记的包装里 */
    @Test
    void switchesAreRegistered() throws IOException {
        Map<String, String> texts = ArchScan.texts();
        Map<String, Set<String>> got = new TreeMap<>();
        for (ArchScan.Switch s : ArchScan.switches(texts)) got.computeIfAbsent(s.key() + "\t" + s.kind(), k -> new TreeSet<>()).add(s.owner());
        Map<String, String[]> table = new TreeMap<>();
        List<String> bad = new ArrayList<>();
        for (String l : ArchScan.baselineLines("switches.tsv")) {
            String[] c = l.split("\t");
            if (c.length != 4 || !SWITCH_KINDS.contains(c[2])) bad.add("格式不对（键 / kind / 类别 " + SWITCH_KINDS + " / 类）：" + l);
            else if (table.put(c[0] + "\t" + c[1], c) != null) bad.add("登记了两次：" + c[0]);
        }
        for (var e : got.entrySet()) {
            String owners = String.join(",", e.getValue());
            String[] row = table.get(e.getKey());
            if (row == null) bad.add("没登记的开关 " + e.getKey().replace('\t', ' ') + "（" + owners + "）");
            else if (!row[3].equals(owners)) bad.add("开关 " + row[0] + " 读它的类变了：登记 " + row[3] + "，现在 " + owners);
        }
        for (var e : table.entrySet()) if (!got.containsKey(e.getKey())) bad.add("登记表过期：" + e.getValue()[0] + " 已没人读，删掉这一行");
        for (ArchScan.Hit h : ArchScan.switchIndirect(texts)) bad.add("键不是字面量（登记不到）：" + h);
        assertTrue(bad.isEmpty(), "common/src/test/resources/arch/switches.tsv（C14；类别 " + SWITCH_KINDS + "）：\n  " + String.join("\n  ", bad));
    }

    /** C7：带理由的注释（提到作者）逐文件只准减（4_ui_cmd_test_docs.md U-G12 方案 A） */
    @Test
    void reasonCommentsOnlyShrink() throws IOException {
        Map<String, Integer> got = new TreeMap<>();
        for (var t : ArchScan.texts().entrySet()) {
            int n = ArchScan.reasonComments(t.getValue());
            if (n > 0) got.put(t.getKey(), n);
        }
        String d = ArchScan.countDiff("reason_comments.txt", got, REASON_HEADER);
        assertTrue(d == null, "C7 注释棘轮（common/src/test/resources/arch/reason_comments.txt；理由写进文档，代码注释只留 ID 指针）：\n  " + d);
    }

    static final String HISTORY_HEADER = """
            # C7 注释棘轮第二道基线（constraints_audit_1212.md；ArchScan.historyComments：注释行里写了历史 / 证据）
            # 一行「文件 行数」，文件相对 io/github/noncontextual/playerecho/。变多 = 红（历史和证据写进文档）；变少也要把数降下来。
            """;

    /** C7：写了历史 / 证据的注释逐文件只准减（不提作者的也算） */
    @Test
    void historyCommentsOnlyShrink() throws IOException {
        Map<String, Integer> got = new TreeMap<>();
        for (var t : ArchScan.texts().entrySet()) {
            int n = ArchScan.historyComments(t.getValue());
            if (n > 0) got.put(t.getKey(), n);
        }
        String d = ArchScan.countDiff("history_comments.txt", got, HISTORY_HEADER);
        assertTrue(d == null, "C7 注释棘轮第二道（common/src/test/resources/arch/history_comments.txt）：\n  " + d);
    }

    @Test
    void largeClassesOnlyShrink() throws IOException {
        var texts = ArchScan.texts();
        Map<String, Integer> lines = new TreeMap<>();
        for (String path : List.of("army/LeaderArmy.java", "brain/skill/mace/FollowLift.java", "brain/skill/mobility/Descend.java",
                "input/BotInput.java", "move/Navigator.java", "ui/StrikePanel.java", "unit/BotUnit.java", "unit/Soldier.java")) {
            String source = texts.get(path);
            if (source != null) lines.put(path, Math.toIntExact(source.lines().count()));
        }
        String problem = ArchScan.countDiff("large_class_lines.txt", lines, "# AG1128 R20: source line limits, only shrink.\n");
        assertTrue(problem == null, problem);
    }

    @Test
    void ratchetScannersCatchPlantedCases() {
        Function<String[], Map<String, ArchScan.Edge>> graph = es -> {
            Map<String, ArchScan.Edge> m = new TreeMap<>();
            for (String e : es) {
                String[] p = e.split("->");
                m.put(e, new ArchScan.Edge(p[0], p[1], 1, Set.of("X")));
            }
            return m;
        };
        // 上引下不算；下引上算；同层只算成环的边
        assertEquals(List.of("brain/core -> brain/skill/mace", "root.move -> root.unit", "root.unit -> root.move"),
                ArchScan.backEdges(graph.apply(new String[]{"root.ui->brain/core", "brain/core->brain/skill/mace", "root.move->root.unit", "root.unit->root.move",
                        "root.ui->root.unit", "brain/skill/mace->brain/skill/melee"})));
        assertEquals(10, ArchScan.layer("brain/core/dist"));
        assertEquals(55, ArchScan.layer("mixin/acc"));
        assertEquals(100, ArchScan.layer("mixin/tickprof"));

        var imported = ArchScan.edges(List.of(
                ArchScan.of("unit/Caller.java", "import static io.github.noncontextual.playerecho.boot.BootApi.start;"),
                ArchScan.of("boot/BootApi.java", "")
        ), src -> ArchScan.pkgNode(src, Map.of()));
        assertEquals(Set.of("unit->boot"), imported.keySet());

        Map<String, String> texts = Map.of("Plant.java", """
                class P {
                    static final boolean A = Boolean.getBoolean("playerecho.a"), B = !"false".equals(SwitchRegistry.property("playerecho.b", "true"));
                    // System.getProperty("playerecho.inComment")
                    static final String C = System.getenv("C_ENV"), D = SwitchRegistry.property("playerecho." + name), E = SwitchRegistry.property(KEY);
                    static final int F = Integer.getInteger(
                            "playerecho.f", 3);
                }
                """);
        assertEquals(List.of("playerecho.a prop", "playerecho.b prop", "C_ENV env", "playerecho.f prop"),
                ArchScan.switches(texts).stream().map(s -> s.key() + " " + s.kind()).toList());
        assertEquals(List.of(4, 4), ArchScan.switchIndirect(texts).stream().map(ArchScan.Hit::line).toList());
        assertEquals(List.of(2, 3), ArchScan.rawProperties(Map.of("Plant.java", """
                // System.getProperty("ignored")
                String bad = java.lang.System . getProperty("playerecho.registered");
                var another = System :: getProperty;
                String good = SwitchRegistry.property("playerecho.registered");
                """)).stream().map(ArchScan.Hit::line).toList());

        assertEquals(3, ArchScan.reasonComments("""
                // 作者 11-20 说的
                int x; /* 作者
                   原话 */ String s = "作者";
                /** 作者 */ // 主人（同一行两段算一次）
                // 操作者 / 原作者 / 项目 / 作者（作者名照原样，没写作者的）
                """));
    }

    @Test
    void routeModuleEdgesFollowTheContract() {
        Map<String, ArchScan.Edge> view = ArchScan.routeView(ArchScan.edges(srcs));
        List<String> bad = new ArrayList<>();
        for (var e : view.entrySet()) {
            if (CONTRACT.contains(e.getKey())) continue;
            EdgeAllow a = EDGE_ALLOW.get(e.getKey());
            if (a == null) {
                bad.add("新依赖边 " + e.getKey() + " " + e.getValue().classes());
                continue;
            }
            Set<String> extra = new TreeSet<>(e.getValue().classes());
            extra.removeAll(a.classes());
            if (!extra.isEmpty()) bad.add("边 " + e.getKey() + " 多引了 " + extra);
            Set<String> gone = new TreeSet<>(a.classes());
            gone.removeAll(e.getValue().classes());
            if (!gone.isEmpty()) bad.add("EDGE_ALLOW 过期 " + e.getKey() + "：不再引 " + gone);
        }
        for (String k : EDGE_ALLOW.keySet()) if (!view.containsKey(k)) bad.add("EDGE_ALLOW 过期：边 " + k + " 已没有，删掉");
        assertTrue(bad.isEmpty(), "route 模块依赖（§2.7 只经接口相连；docs/research/arch_audit_1120.md §8）：\n  " + String.join("\n  ", bad));
    }

    static String cycleKey(Set<String> scc) {
        return String.join(",", new TreeSet<>(scc));
    }

    /** 环与基线比对：新分量、过期条目各一行；分量附它内部的边，方便找要拆哪条 */
    static List<String> cycleDiff(Map<String, ArchScan.Edge> view, Map<String, CycleAllow> baseline) {
        List<String> bad = new ArrayList<>();
        Set<String> got = new TreeSet<>();
        for (Set<String> scc : ArchScan.cycles(view)) {
            String k = cycleKey(scc);
            got.add(k);
            if (baseline.containsKey(k)) continue;
            List<String> inner = view.values().stream().filter(e -> scc.contains(e.from()) && scc.contains(e.to())).map(e -> e.from() + "->" + e.to() + " " + e.classes()).toList();
            bad.add("新环 [" + k + "]：" + inner);
        }
        for (String k : new TreeSet<>(baseline.keySet())) if (!got.contains(k)) bad.add("CYCLE_BASELINE 过期：环 [" + k + "] 已没有，删掉");
        return bad;
    }

    /** AG1128 R3：route 视图无环，CYCLE_BASELINE 只准空着（拆掉的环不回来） */
    @Test
    void routeViewHasNoCycles() {
        assertTrue(CYCLE_BASELINE.isEmpty(), "CYCLE_BASELINE 只准为空（AG1128 R3 L-T14）：" + CYCLE_BASELINE.keySet());
        assertEquals(List.of(), ArchScan.cycles(ArchScan.routeView(ArchScan.edges(srcs))), "route 视图有环");
    }

    @Test
    void noNewCycles() {
        List<String> bad = cycleDiff(ArchScan.routeView(ArchScan.edges(srcs)), CYCLE_BASELINE);
        assertTrue(bad.isEmpty(), "route 视图的环（ArchScan.cycles）与 CYCLE_BASELINE 不符（新环要先拆）：\n  " + String.join("\n  ", bad));
    }

    @Test
    void cycleGuardCatchesNewAndStaleCycles() {
        Function<String[], Map<String, ArchScan.Edge>> graph = es -> {
            Map<String, ArchScan.Edge> m = new TreeMap<>();
            for (String e : es) {
                String[] p = e.split("->");
                m.put(e, new ArchScan.Edge(p[0], p[1], 1, Set.of("X")));
            }
            return m;
        };
        Map<String, CycleAllow> base = Map.of("A,B,C", new CycleAllow("t", "t"));
        assertEquals(List.of(), cycleDiff(graph.apply(new String[]{"A->B", "B->C", "C->A", "C->D"}), base));
        List<String> fresh = cycleDiff(graph.apply(new String[]{"A->B", "B->C", "C->A", "D->E", "E->D"}), base);
        assertTrue(fresh.size() == 1 && fresh.get(0).startsWith("新环 [D,E]"), fresh.toString());
        List<String> grown = cycleDiff(graph.apply(new String[]{"A->B", "B->C", "C->A", "C->D", "D->A"}), base);
        assertTrue(grown.size() == 2 && grown.get(0).startsWith("新环 [A,B,C,D]") && grown.get(1).contains("过期"), grown.toString());
        List<String> stale = cycleDiff(graph.apply(new String[]{"A->B", "B->C"}), base);
        assertEquals(List.of("CYCLE_BASELINE 过期：环 [A,B,C] 已没有，删掉"), stale);
    }

    // ---------------- 情境分支 ----------------

    /** 跨维度 / 换世界：世界相等只经 WorldScope（审计 §9.3） */
    @Test
    void worldEqualityOnlyViaHelper() {
        String d = diff("S.worldEq", ArchScan.worldEq(srcs, ArchScan.not(WORLD_SCOPE)), WORLD_EQ);
        assertTrue(d == null, d + "\n  （新代码比较世界用 " + WORLD_HELPER + "）");
    }

    // ---------------- 守卫自身：每条规则都抓得住埋进去的违例 ----------------

    static List<ArchScan.Src> planted(String rel, String body) {
        return List.of(ArchScan.of(rel, "package io.github.noncontextual.playerecho;\nclass Plant {\n" + body + "\n}\n"));
    }

    @Test
    void everyRuleCatchesAPlantedViolation() {
        Map<String, Integer> got = new TreeMap<>();
        got.put("M5.keys", ArchScan.m5Keys(planted("Plant.java", "void f(BotInput x) { x.sneak = true; var y = BotInput.of(p); y.jump |= true; BotInput.of(p).sprint = false; }")).size());
        got.put("M5.look", ArchScan.m5Look(planted("Plant.java", "void f(BotInput in) { in.yaw = 1; in.pitch = 2; }")).size());
        got.put("M5.hotbar", ArchScan.m5Hotbar(planted("Plant.java", "void f(BotInput in) { in.select = 3; }")).size());
        got.put("M5.use", ArchScan.m5Use(planted("Plant.java", "void f(BotInput in) { in.useHeld = true; }")).size());
        got.put("M5.move", ArchScan.m5Move(planted("Plant.java", "void f(BotInput in) { in.forward = in.strafe = 0; }")).size());
        got.put("M5.mc", ArchScan.m5Mc(planted("Plant.java", "void f() { p.setYRot(1); p.getInventory().setSelectedSlot(2); p.gameMode.useItem(p, w, s, h); }")).size());
        got.put("M5.calls", ArchScan.m5Calls(planted("Plant.java", "void f() { BotInput.face(p, v); BotInput.hold(p, 1); }")).size());
        got.put("M0.adopt", ArchScan.m0Adopt(planted("Plant.java", "void f() { plan.adopt(path, PlanState.Source.SIDE, g, g, now); NavProf.adopt(a, b); }")).size());
        got.put("M0.drop", ArchScan.m0Drop(planted("Plant.java", "void f() { plan.invalidate(PlanState.Reason.NO_PATH, now); }")).size());
        got.put("M0.callerReplan", ArchScan.m0CallerReplan(planted("Plant.java", "void f() { nav.retryFollow(); u.nav().disengage(); }")).size());
        got.put("M0.meansSwitch", ArchScan.m0MeansSwitch(planted("Plant.java", "void f() { s.lift.wanted = true; PearlCrossing.destination(p, l, 1); }")).size());
        got.put("M8.moveTo", ArchScan.m8MoveTo(planted("Plant.java", "void f() { nav.moveTo(p, st, d, true, null, null, false); }")).size());
        got.put("M8.goalBypass", ArchScan.m8GoalBypass(planted("Plant.java", "void f() { nav.fixedConstructionGoal(c, 1); }")).size());
        got.put("M8.goalTypes", ArchScan.m8GoalTypes(planted("brain/skill/Plant.java", "record Goal(int x) {}")).size());
        got.put("M8.ownDestination", ArchScan.m8OwnDestination(planted("brain/skill/mobility/Plant.java", "Vec3 landingAt; void f() { usePearl(landingAt); }")).size());
        got.put("M7.tables", ArchScan.m7Tables(planted("Plant.java", "private static final Map<Long, UUID> CLAIMS = new HashMap<>();\nstatic final ExitClaimTable T2 = new ExitClaimTable();")).size());
        got.put("M6.physics", ArchScan.m6Physics(planted("Plant.java", "double v = (v0 - 0.08) * 0.98; double s = 0.2806;")).size());
        got.put("M6.timingConst", ArchScan.m6TimingConst(planted("move/Navigator.java", "static final int PLACE_TICKS = 9;")).size());
        got.put("M6.timingConst.skill", ArchScan.m6TimingConst(planted("brain/skill/ranged/Plant.java", "public static final int AIR = 12;\nstatic final int HOP_AIR_TICKS = 12;")).size());
        got.put("M1.literals", ArchScan.m1Literals(planted("move/Navigator.java", "double s = 64 / Math.max(n, 1); static final double SCARCITY = 2;")).size());
        got.put("C.purity", ArchScan.purity(planted("brain/control/route/Plant.java", "net.minecraft.world.World w; // net.minecraft in a comment is fine")).size());
        got.put("C.bot", ArchScan.botVanillaOnly(planted("bot/Plant.java", "package io.github.noncontextual.playerecho.bot;\nimport net.fabricmc.api.ModInitializer;\nimport io.github.noncontextual.playerecho.army.NullArmy;\nimport net.minecraft.world.entity.Entity;\nclass P { Object o = io.github.noncontextual.playerecho.mixin.EntityAccessor.class; }")).size());
        got.put("C.loader", ArchScan.loaderOnlyInPlatform(planted("Plant.java", "import net.fabricmc.api.ModInitializer;\nString s = \"net.fabricmc\";")).size()
                + ArchScan.loaderOnlyInPlatform(planted("platform/fabric/Plant.java", "import net.fabricmc.api.ModInitializer;")).size());
        got.put("C.loader.neoforge", ArchScan.loaderOnlyInPlatform(planted("brain/perception/Plant.java", "import net.neoforged.bus.api.SubscribeEvent;\nString s = \"net.neoforged\";")).size()
                + ArchScan.loaderOnlyInPlatform(planted("platform/neoforge/Plant.java", "import net.neoforged.bus.api.SubscribeEvent;")).size()
                + ArchScan.loaderOnlyInPlatform(planted("platform/neoforge/Plant2.java", "import net.fabricmc.api.ModInitializer;")).size()
                + ArchScan.loaderOnlyInPlatform(planted("platform/fabric/Plant2.java", "import net.neoforged.bus.api.SubscribeEvent;")).size());
        got.put("S.worldEq", ArchScan.worldEq(planted("Plant.java", "boolean f() { return a.level() == b.level() || w.dimension().equals(k); }"), ArchScan.all()).size());
        got.put("R4.allied", ArchScan.r4Allied(planted("Plant.java", "boolean f() { return p.isAlliedTo(e) || x.isAlliedTo (y) || p.getTeam()\n == e.getTeam(); }")).size());
        got.put("R4.los", ArchScan.r4Los(planted("Plant.java", "boolean f() { return p.hasLineOfSight(e); }")).size());
        got.put("R4b.sees", ArchScan.r4bSees(planted("Plant.java", "boolean f() { return Visibility.detectable(p, e) && LosCache.clearRay(p, e); }")).size());
        got.put("R4.angles", ArchScan.r4Angles(planted("brain/skill/Plant.java", "static double wrap(double a) { return a; } private static double angleDiff(double a, double b) { return a; } double d = ((a % 360) + 540) % 360 - 180; double y = Math.toDegrees(Math.atan2(-dx, dz)); if (d > 180) { d -= 360; }")).size());
        got.put("R4.blockRay", ArchScan.r4BlockRay(planted("brain/Plant.java", "world.clip(\n new net.minecraft.world.level.ClipContext(a, b, block, fluid, p));")).size());
        got.put("R4.itemClass", ArchScan.r4ItemClass(planted("Plant.java", "s.is(ItemTags.SPEARS); s.is(Items.MACE);")).size());
        got.put("R4.targetMode", ArchScan.r4TargetMode(planted("Plant.java", "return p.isCreative()\n || p.isSpectator();")).size());
        got.put("C.logLimiter", ArchScan.logLimiters(planted("Plant.java", "if (cache.add(msg)) ModLog.LOG.info(msg);\nif (count.incrementAndGet() <= 50) {\n LOGGER.warn(msg); }")).size());
        got.put("C.dataCatch", ArchScan.silentScopedCatches(planted("world/Plant.java",
                "catch (Exception bad) { /* ignore */ }\n"
                        + "catch (Exception bad) { if (bad != null) { return null; } throw bad; }\n"
                        + "catch (Exception bad) { ModLog.dataFailure(\"key\", bad); return null; }")).size());
        got.put("C.brainInternal", ArchScan.brainInternalBackEdges(planted("brain/core/Plant.java",
                "return io.github.noncontextual.playerecho.brain.data.ContentRegistry.get();")).size()
                + ArchScan.brainInternalBackEdges(planted("brain/mt/Plant.java",
                "import io.github.noncontextual.playerecho.brain.mech.WorldScope;")).size());
        assertThrows(AssertionError.class, () -> approvalReasons(List.of("brain/core -> brain/data\t ")));
        got.put("R4.columnKey", ArchScan.r4ColumnKey(planted("Plant.java", "long k = (long) x << 32 | z;")).size());
        got.put("R4.horizontal", ArchScan.r4Horizontal(planted("Plant.java", "static double horizontal(Vec3 a, Vec3 b) { return 0; }")).size());
        got.put("R4.stand", ArchScan.r4Stand(planted("Plant.java", "static boolean standable(ServerLevel w, int x) { return true; }")).size());
        Map<String, Integer> want = new TreeMap<>(Map.ofEntries(Map.entry("M5.keys", 3), Map.entry("M5.look", 2), Map.entry("M5.hotbar", 1), Map.entry("M5.use", 1),
                Map.entry("M5.move", 2), Map.entry("M5.mc", 3), Map.entry("M5.calls", 2), Map.entry("M0.adopt", 1), Map.entry("M0.drop", 1),
                Map.entry("M0.callerReplan", 2), Map.entry("M0.meansSwitch", 2), Map.entry("M8.moveTo", 1), Map.entry("M8.goalBypass", 1),
                Map.entry("M8.goalTypes", 1), Map.entry("M8.ownDestination", 1), Map.entry("M7.tables", 2), Map.entry("M6.physics", 2),
                Map.entry("M6.timingConst", 1), Map.entry("M6.timingConst.skill", 2), Map.entry("M1.literals", 2), Map.entry("C.purity", 1), Map.entry("C.bot", 3), Map.entry("C.loader", 1), Map.entry("C.loader.neoforge", 3), Map.entry("S.worldEq", 2),
                Map.entry("R4.allied", 3), Map.entry("R4.los", 1), Map.entry("R4b.sees", 1), Map.entry("R4.angles", 5), Map.entry("R4.blockRay", 1), Map.entry("R4.itemClass", 2), Map.entry("R4.targetMode", 1), Map.entry("C.logLimiter", 2), Map.entry("C.dataCatch", 2), Map.entry("C.brainInternal", 2), Map.entry("R4.columnKey", 1), Map.entry("R4.horizontal", 1), Map.entry("R4.stand", 1)));
        assertEquals(want, got);
        // 合规写法不报：仲裁入口、注释与字符串里的同名词、Reservations 取来的表
        int clean = ArchScan.m5Keys(planted("Plant.java", "void f(BotInput in) { in.propose(K.JUMP, \"in.jump = x\", true); boolean b = in.jump == true; }")).size()
                + ArchScan.m5Calls(planted("Plant.java", "void f(BotInput in) { BotInput.proposeFace(p, \"nav\", v); BotInput.proposeHold(p, \"nav\", 1); }")).size()
                + ArchScan.m5Move(planted("Plant.java", "void f(BotInput in) { in.proposeMove(\"nav\", 0, 0); int f = in.forward; }")).size()
                + ArchScan.m7Tables(planted("Plant.java", "static final ClimbSlotTable TABLE = Reservations.get().climb();")).size()
                + ArchScan.purity(planted("brain/control/route/Plant.java", "/* net.minecraft */ String s = \"net.minecraft\";")).size()
                + ArchScan.m6TimingConst(planted("brain/skill/mace/Plant.java", "public static final double AIR_WIND_PITCH = 75;")).size();
        assertEquals(0, clean);
    }

    @Test
    void scannerKeepsLineNumbersAcrossComments() {
        ArchScan.Src s = ArchScan.of("X.java", "a /* x\ny */ b\n// c\nd \"s//t\" e");
        assertEquals(List.of("a ", " b", "", "d \"\" e"), s.code());
    }

    @Test
    void skillMountsUseOneTable() throws IOException {
        Path root = Path.of("common/src/main/java");
        List<String> forbidden = List.of("maceMode", "SkillRegistry.Column", "MACE_MODE", "maceColumn");
        try (var files = Files.walk(root)) {
            for (Path path : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String code = Files.readString(path);
                for (String token : forbidden)
                    assertFalse(code.contains(token), path + ": " + token);
                if (path.endsWith("SkillRegistry.java") || path.endsWith("SkillLayout.java"))
                    assertFalse(code.contains(".only("), path.toString());
                if (path.endsWith("SkillClaims.java"))
                    assertFalse(Pattern.compile("\\b(?:HANDS|LEGS|LOOK|CARRIER|INVENTORY)@[MS]\\b").matcher(code).find(), path.toString());
            }
        }
    }

    @Test
    void soldierHostUsesSharedHabitsAndFallRescue() throws IOException {
        var sources = ArchScan.texts();
        String code = sources.get("unit/Soldier.java") + sources.get("unit/SkillWiring.java").replace("soldier.", "");
        assertTrue(Pattern.compile("HabitView habits\\(\\)\\s*\\{\\s*return u\\.habits\\.profile\\(\\);").matcher(code).find());
        assertTrue(code.contains(".rescues(() -> !mace.airMacro())"));
    }

}
