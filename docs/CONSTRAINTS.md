# PlayerEcho 约束清单（唯一来源）

每个代理开工前读这份；交活时逐条写「本次改动涉及哪几条、怎么满足的」。AI 助手写设计稿、过约束闸时对照这份。新约束只加在这里（带作者原话出处），别处只引编号。能写成守卫测试的写进 ArchitectureGuardTest，并在「怎么查」里注明。

| 号 | 约束 | 出处 | 怎么查 |
|---|---|---|---|
| C1 | 存活是唯一硬约束；其余一切取舍进效用（带资源参数），打分器外不写 if 门。物理限制（净空、射程、落差）只有「做不到 / 会死」才判不可行，其余算代价（用时、资源、风险） | 作者 11-20「不应该用带资源参数的效用函数吗」「珍珠门槛这样做会不会又变成 if else」；O11 §2.7、§9；作者 12-06「不要硬性要求，可以偏大的参数来取代硬性要求」：在效用里，存活这类要压过一切的局面也用偏大的权重表达，不另设硬档 / 最少停留之类的门槛 | 设计稿每项答「硬约束还是取舍」；代码审：feasible 里只有不可能 / 致死 |
| C2 | 每兵每 tick 的路径上不读世界方块 / 实体；要读就按事件、按区域共享缓存、进全服预算；新增读取报「每兵每秒读数 × 300 兵」 | 作者 11-14「注意不要犯性能上的错误」 | 报告里的读数；TickClock 量 |
| C3 | 行为参数每兵从分布抽、按档缩放；物理量（腾空、推力）不当习惯抽 | feedback_mfs_item_choice_weights；W2 约束闸 | 新常数：是物理 → Primitives；是偏好 → 习惯分布 |
| C4 | 同一判断只写一处；不存两份状态 / 两份失败记忆 | 全局规矩「同一事实不写两处」 | grep 同义判断；审查代理 |
| C5 | 需要层只看局面；道具作为手段只进技能可行性（缺什么可以是情境） | 作者 11-05「牢记约束」 | 需要层不读背包 |
| C6 | 模块归属按 movement_fit_o11 §2.7；依赖方向按 ArchitectureGuardTest.CONTRACT；代理只改本层文件（层表见 开发与测试流程），要改别层就停下报告接口 | O11 §2.7；coding_loop | ArchitectureGuardTest、purity（test 侧 `brainControlCoreSkillStayMcFree` 含 brain/data、assign）；全图反向边棘轮 `wholeGraphBackEdgesOnlyShrink`（基线 common/src/test/resources/arch/back_edges.txt，只准缩）、根包模块登记 `rootFilesHaveAModule`（arch/root_modules.txt）；启动方向 `bootIsCompositionRoot`、单兵方向 `unitDoesNotDependOnDeployment`、`unitDoesNotDependOnArmy`，部署方向 `deploymentDoesNotDependOnArmy`，输入方向 `inputDoesNotDependOnMovement`、开发工具方向 `onlyBootDependsOnDeveloperTools`、武器方向 `weaponsDoNotDependOnKitsArmyOrDeployment`（AG1128 R11d）；界面方向 `onlyBootDependsOnInterface`（AG1128 R11e D5）、Boss 方向 `onlyBootAndUiDependOnBoss`（AG1128 R11e D6）、配装方向 `kitsDoNotDependOnArmyDeploymentOrBoss`（D7）、输入宿主方向 `inputConsumesHostFacts`（D8–D9）、移动方向 `movementConsumesHostFacts`（D8、D10）、物理模块无环 `gameplayModulesAreAcyclic`（D11） |
| C7 | 代码注释只留 ID 指针，理由写进文档 | 作者 O12「嗯，就这样」 | 审 diff；`ArchitectureGuardTest.reasonCommentsOnlyShrink`（注释行提到作者的逐文件计数，基线 arch/reason_comments.txt，只准减） |
| C8 | 已删的规则不许回来（40 格必飞、飞行抽签、回退飞、习惯顺序下高处、搭路改飞……）；按距离砍候选 = 变相规则 | O11 删除登记表 #34–#44 | ArchitectureGuardTest 守卫 |
| C9 | 技能优先级总顺序不变量不得削弱（PriorityLayersTest、SkillClaimsTest）；红灯先查测试守的是不是作者裁决 | 作者 11-08「每次修复前的基础」 | 这两个单测 |
| C10 | 作者裁决优先（§9、各设计稿、boss_jamatop_1116 等），引用前核对原文和适用范围（Boss 锁定 ≠ 真人攻击令）；能用效用比定的不问作者，只问规则数字、要不要有、作者自己的偏好 | 作者 11-21「以后可以交给效用比就别来问我」 | 设计稿标出处 / 「AI 助手按效用定」 |
| C11 | 设计稿先于代码；派活前过约束闸（含代理修回归时自加的改动） | feedback_design_doc_first；coding_loop 第 1 步 | coding_loop |
| C12 | 测试口径（唯一出处，别处只引本条）：默认不跑。编译通过就交付，作者实机验收，没测的写「没测」。只在三种情况跑：① 改存档、升级或数据迁移，跑对应测试类一次；② 查 bug 日志不够，跑那一个场景一次；③ 作者说跑，或作者要发正式版，先报时长。新测试只为作者报过的 bug 写，一个 bug 最多一条。作者在玩时什么都不跑 | 作者 11-21「gametests 测越少越好」、12-19「别跑了哥们」「我发现你太喜欢测试了」 | 交活时看 |
| C13 | 讲作者打法先看录像；解析器看不到就补解析器 | 作者 11-20「我更希望你都能自己解决」 | 报告附录像时间 / tp 坐标 |
| C14 | 诊断只挂通用 debug 开关，按类别开（如 m0 / nav / pearl），不另开 -D 开关；现存的诊断 -D 开关逐批并进类别（AG1128 R8） | 作者 11-22「为什么不用通用的 debug 呢」；作者 11-28 选择题「并进通用 debug，按类别开」 | `ArchitectureGuardTest.switchesAreRegistered`：src/main 读的 -D / 环境变量键都要登记在 common/src/test/resources/arch/switches.tsv（类别 + 读它的类），新开关要显式加行 |
| C15 | 不改 build.gradle（例外：AG1128 拆子项目，作者 11-28 选择题「允许，只限拆子项目」，改前出设计稿、改后两个 loader 的 jar 都验）；不写作者的存档 / 实例；提交结尾两行署名 | 治理层规矩 | 审 diff |
| C16 | 红灯流程：① 先开 debug（GTDEBUG=1，要诊断类别时改用 GTJVM='-Dplayerecho.debug=m0'（= 通用 debug + m0 类别；类别清单 = brain/core/DebugCat，AG1128 R8.6））读失败信息和日志看原因；② 四分类：真回归 / 测试错 / 阈值太紧 / 规则作废（时好时坏的不追）；③ 真回归才定位提交、交回所属层修；测试问题按作者裁决改测试。不先二分、不先改代码 | 作者 11-15「你得看测试有没有出问题呀」、11-22「不应该用 debug 看原因吗」「记住红了的流程了没啊！」 | 分诊报告必须附日志证据和分类 |
| C17 | 装 jar 只用 `tools/install.sh`（游戏在跑时拒绝装；会清掉别的版本 jar）；装后核对 jar 里有新类、提交号对 | 仓库 开发约定（2026-10-24 实例崩溃） | 交付步骤 |
| C18 | 东西放哪、用完怎么收按 `工作目录约定`：脚本进仓库 tools/、数据进本地数据目录（不随仓库发布）并登记、每波交付后清分支与工作目录；开工先查现成的工具 / 数据 / 复现测试再新做 | 作者 11-22「经常导致重复工作」「做一个整理和大一统」 | 交付清单第 6 步 |
| C19 | 测试按段 / 按物品查：不比整串 lore、不写死格位 | OR1126 11-27 测试口径；作者 11-28 选择题「加」 | 棘轮测试冻结今天写死格位 / 整串比较的地方，只准减（AG1128 R10 加） |
| C20 | 读取存档或数据失败时，经 ModLog.dataFailure 带存档字段、数据路径或文件名按键记录一次。保留既有的拒绝、跳过和恢复合同。world、army、deploy 的 catch 必须有处理动作，返回 null 的 catch 必须记录失败 | AG1128 第 17 轮 | ArchitectureGuardTest.saveParsingCatchesAreExplicit |
| C21 | 玩家和 Bot 同一套规则：工具、信物、钓竿、领 kit、技能可用性对两者一样判，Bot 不另开捷径或禁区 | 作者 12-06「玩家和 Bot 同一套规则太重要了」；generation_1206 §0 | 设计稿每项答「玩家怎么做、Bot 怎么做」；代码审：判定里不按 BotPlayer / ServerPlayer 分支（感知与输入层除外） |
