# PlayerEcho 架构

这份文档讲代码怎么组织：模块、包的分层、一个 tick 里数据怎么流，以及哪些规则由测试强制执行。玩法说明见 `README.md`，命令见 `docs/COMMANDS.md`。

> 历史名：资源目录 `fakesoldiers/` 来自项目早期的名字「Fake Soldiers」。mod id 已是 `playerecho`，存档键与资源路径为了兼容旧存档暂不改名。

## 1. 模块

| 路径 | 内容 |
|---|---|
| `common/` | 全部玩法代码、mixin、资源（`src/main/resources/fakesoldiers/*.json`）和 JUnit 单元测试。只依赖原版 Minecraft（Mojang 官方映射）。 |
| `fabric/` | Fabric 入口（`boot/fabric`、`platform/fabric`，共几个类）和 GameTest（`src/gametest`：测试代码、测试环境 JSON `src/gametest/resources/data/fakesoldiers-gametest/test_environment/*.json`）。 |
| `tools/` | 开发脚本：安装、录像解析、性能跑测、皮肤与 kit 导入。不进发布 jar。 |
| `docs/` | 用户文档与设计稿。 |

发布 jar 只含 `common` 与 `fabric` 的主代码和资源，不打包任何第三方库（见 `THIRD_PARTY.md`）。

## 2. 包与分层

`common/src/main/java/io/github/noncontextual/playerecho/` 下的包按层排序：上层可以引用下层，下层不许引用上层，同一层的包互相引用不许成环。层序写在 `ArchScan.LAYERS`（`common/src/test/java/io/github/noncontextual/playerecho/ArchScan.java`），新包必须先在那里定层，否则测试失败。

| 层（数大在上） | 包 | 职责 |
|---|---|---|
| 100 | `boot`、`mixin`、`dev`、`platform/fabric` | 启动装配、对原版的注入、开发者工具、Fabric 适配 |
| 95 | `migrate` | 旧存档迁移 |
| 89 | `ui` | 箱子面板、命令树、面向玩家的文字 |
| 88 | `boss` | 召唤、首领登场和首领技能 |
| 87 | `army` | 军队、编队、信物、敌我关系、首领命令 |
| 86 | `deploy` | 出兵：地狱门、隐身、空投、珍珠和各阵营入场 |
| 85 | `unit` | 单兵宿主 `BotUnit`、跟随进门、补给、滑翔兜底 |
| 84 | `move` | 寻路执行、搭路、挖掘、爬高、游泳 |
| 83 | `kits` | Kit 的读取和发放 |
| 82 | `input`、`weapons` | 把意图变成按键；凋零炮、TNT、生物炮 |
| 81 | `world`、`access` | 存档、皮肤、设置项；权限 |
| 80 | `bot`、`platform` | 自有假人玩家 `BotPlayer`（不依赖 Carpet）；平台接口 |
| 70 | `brain`（顶层） | 每兵一份的 `Brain`、`BrainSystem`、技能登记 |
| 60 | `brain/perception`、`brain/mech`、`brain/mt` | 感知（`SnapshotBuilder` 从世界读出快照、`LosCache` 视线缓存）、原版机制模型、多线程缓冲 |
| 55 | `mixin/acc` | 依赖图把 `mixin` 目录中名称以 Accessor 或 Invoker 结尾的类单列在这里，供宿主和感知层访问原版对象 |
| 50 | `brain/skill/*` | 技能：近战、远程、重锤、飞行、逃生、反射、补给、指令执行等 |
| 40 / 30 | `brain/control`、`brain/control/nav`、`brain/control/route` | 按键与通道仲裁（`KeyArbiter`、`ChannelArbiter`）、跳跃模拟、路线 |
| 20 | `brain/data`、`brain/assign` | 数据读取（`ContentRegistry`、习惯 `HabitView`）、每兵习惯抽取 |
| 10 | `brain/core` | 大脑核心：`Arbiter`、`SituationLayer`、`NeedLayer`、快照与意图类型 |

**大脑纯净规则**：`brain` 的 `core / skill / control / data / assign` 不许出现 `net.minecraft`，只通过快照读世界、通过意图写输出。由 Gradle 任务 `checkBrainPurity` 检查。

## 3. 一个 tick 里发生什么

1. **感知**：`SnapshotBuilder` 为每名 Bot 从世界读出一份 `Snapshot`（自己、敌人、地形、背包、军队命令）。看不见的敌人按记忆保留位置（`EnemyView.located()`）。
2. **决策**：`Brain` 依次跑情境层（`SituationLayer`）、需要层（`NeedLayer`：打、逃、吃、补给…）和技能。各技能产出意图（Intent），由 `Arbiter` 选出这一 tick 的主技能和附带动作。
3. **仲裁成按键**：`KeyArbiter` / `ChannelArbiter` 把意图合成为原版客户端能发出的输入：移动键、跳、潜行、视角、鼠标左右键、快捷栏切换。
4. **执行**：`input/BotInput` 把这一 tick 的输入交给 `BotPlayer`，由原版玩家逻辑执行。

总原则：Bot 的一切行为只经由真人客户端也能发出的输入实现，不传送、不直接改速度、不凭空给物品。玩家与 Bot 走同一套规则。

### 3.1 从战术到输入

排查一次动作时，先确认决定在哪一层作出。下表的层次按职责划分，代码包的依赖顺序另见第 2 节。

| 层 | 要查的问题 | 挥剑 | 脱网时投珍珠 |
|---|---|---|---|
| L3 战术选择 | 这次选了什么？ | 按可用窗口比较近战机会 | `CandidateSets` 收集各技能声明的候选 |
| L2 组合动作 | 何时切换下一步？ | 平砍可直接执行 | `WebEscape` 决定是否投珠，随后检查是否脱困 |
| L1 物品分子 | 用什么、是否可用、如何确认？ | `ItemAttack` 检查触及与攻击回报 | `ItemUse` 检查使用条件与投掷回报 |
| L0 输入原子 | 请求了什么输入？ | `AttackAtom` 请求左键 | `UseAtom` 请求右键 |

空出的手如何参与比较、航向能否共用、预演和确认分别由谁负责，见 [动作登记与组合](docs/design/brain_model.md#17-动作登记与组合compose1227)。只有一个调用方需要的步骤可以留在原流程里。多个动作需要同一套判定时，共享计算或输入原子。例如脱网和撤退都会检查投珠后能否存活，目标距离和失败后的选择仍各自处理。熟练度的基本功与输入原子分开命名，查技能如何取档见 [技能指南第 7 节](docs/SKILLS.md#7-熟练度阶梯)。

## 4. 军队、命令与面板

- **军队**：`army/LeaderArmy` 是一支军队的状态（编队、姿态、设置），持信物的玩家是首领（`army/Tokens`）。敌我判断只经 `army/Relations`。
- **命令与面板走同一条路**：`/playerecho`（别名 `/pecho`）的命令树在 `ui/PlayerEchoCommands`；首领命令由 `army/LeaderCommands` 解析成 `LeaderDispatcher.Action`，面板按钮也发同样的 `Action`，由 `army/LeaderDispatcher` 统一执行。
- **设置项**：`world/SettingKey` 一张表同时定义命令写法、存档键和值的格式。
- **出兵与门**：`deploy/`（出兵方式、门批次、珍珠投送）；末地与传送门跟随在 `unit/PortalFollow`、`move/`。

## 5. 数据与存档

默认数据放在 `common/src/main/resources/fakesoldiers/`。服务器如何覆盖参数见[重新加载](docs/COMMANDS.md#5-reload)。

`ContentRegistry` 先从默认数据和覆盖文件构建一份新配置。它用这份配置读取注意力、跟飞交战半径和 `NullTuning` 的共用参数。`DataReload` 再检查阵营集合和情境标签顺序。两步都成功后才替换当前配置。读取失败时，现有 Bot 和新生成的 Bot 都继续使用上一次成功加载的数据。

情境候选和参数文件使用不同的命名方式。`situations.json` 里的 `pearlThrow:escape` 是一个带用途的偏好键，其中 `pearlThrow` 是 `defaults.json` 里的基本功。读取候选时不会按这个名字实例化动作。缺少同名参数文件的引用按动作名合并到 `ContentRegistry.warnings`，保留每处路径和用途。需要查看某个动作实际是否挂载时，从 `SkillLayout` 和宿主提供的技能实例查起。

- **存档**：每个存档一份 `playerecho.json`，键与作用域登记在 `world/SaveSchema`；写盘用 `world/JsonFiles.writeAtomic`。

## 6. 由测试强制的规则

| 检查 | 位置 | 内容 |
|---|---|---|
| 分层 | `ArchitectureGuardTest`、`ArchScan.LAYERS` | 不许反向依赖；按键只经仲裁；敌我只经 `Relations`；视线只经 `LosCache`；Fabric API 只在平台层 |
| 大脑纯净 | `checkBrainPurity`（`common/build.gradle`） | brain 核心包不引 `net.minecraft` |
| 数据单一来源 | `DataSingleSourceTest`、`ParamSnapshotTest` | 数值默认值只写在 JSON；参数改动要同步快照 |
| 存档 | `SaveSchemaGuardTest` | 新存档键必须登记作用域 |
| 运行期状态 | `RuntimeStateGuardTest`、`RuntimeStateTest` | 静态缓存必须登记清理 |
| 命令 | `CommandTreeTest` | 帮助里每一条都能执行 |

## 7. 构建与测试

```bash
./gradlew build                                   # 构建，jar 在 build/libs/
./gradlew :common:test checkBrainPurity           # 单元测试 + 纯净检查（约 10 分钟）
./gradlew runGameTest                             # 全部 GameTest（无头服务器，很久）
./gradlew runGameTest -PgtOrder=order.txt         # 只跑文件里列出的测试环境名（每行一个，如 ac_wolf_cannon_rod）
```

需要 JDK 21。GameTest 一次只能跑一个（同一工作目录不要并行两个 Gradle 任务）。
