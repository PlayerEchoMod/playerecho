# 元动作框架（Atom 层）

> 本文保留早期契约。当前输入原子、物品分子与确认边界见 [动作登记与组合](brain_model.md#17-动作登记与组合compose1227)。

> 上位设计：[brain_model.md](brain_model.md)（五层：事实 → 情境 → 需要 → 技能 → 原子）。本文件只管第 5 层原子的执行契约与迁移。

> 作者 11-04「我感觉你是不是框架没搭好，元动作很重要」。本文件 = 元动作执行层的唯一设计；ATOMS.md 仍是"熟练度挂在哪、连招由哪些原子组成"的唯一来源，本文件只补它没有的那一半：**原子在代码里怎么执行**。first_principles_1104 的 A0 / A12 / D1 / D4 / D6 / B0 / S2-6 都改为本框架的实例，不再按技能各打补丁。

## 1. 诊断（为什么要这一层）

现状（核，11-04）：
- 技能直接向 8 个原始通道（MOVE_PLANAR / JUMP / SPRINT / SNEAK / LOOK / HOTBAR / MOUSE_L / MOUSE_R，brain/core/Channel.java）提交 Intent，仲裁器按 band 整捆分配通道（brain/core/Arbiter.java）。
- ATOMS.md 的原子只是熟练度表的键，代码里没有对应的执行单元。于是同一个原子被多处各写一遍：
  - 背包取物 / 换格：SplashInvisibility、ShulkerRestock、MaceLoadout、ElytraFlight、Descend、Backpack 六处，各自节奏（1 / 3 / 4 tick 间隔）；
  - 后退：EatMove、游击后撤、弩兵后撤三处，都是直线倒退不看身后（已由 S2-1 RetreatDir 局部修）；
  - 右键用物品：吃、举盾、喷药、放块各处，只有待机举盾检查准星（已由 S2-3 局部修）；
  - 出手：MeleeSkill.tooFar 用统计距离做门槛（D4），不看原版触及；
  - 失败：搭 / 挖 / 放 / 开各自超时，没有共同的失败记忆（B0）。
- 结果：每个"挂机 / 卡住 / 不像人"的问题都要在 N 个技能里各修一次，修了这处漏那处；熟练度（档）对时机的影响也散落在各技能的常数里。

## 2. 原子的契约

每个原子是一个可执行单元，五件事写死在原子里，技能不再自己处理：

| 契约 | 含义 | 例 |
|---|---|---|
| 通道 | 它占哪些原始通道（仲裁按原子分配，不按零散通道） | eat = HOTBAR + MOUSE_R(HOLD) |
| 前提 premise | 每 tick 由快照判断；为假则原子当 tick 放弃通道、报告 `PREMISE_LOST(原因)` | eat：手里 / 快捷栏有食物、未满饥饿或需要回血、准星不在受守卫方块上（否则同捆加潜行） |
| 执行与节奏 timing | 原子内部按原版输入顺序执行；每步耗时 / 误差由本兵该原子的档位抽样（档 3 = 原版能做到的最快最准，低档在此基础上加延迟与误差） | invTxn：档 3 整个事务 1 tick；armorSwap：档 3 = 1 tick |
| 效果确认 effect | 用世界里可观察的结果确认完成，不用"按过了"代替 | place：目标格出现方块；open：菜单出现且 syncId 匹配；pickup：背包计数增加 |
| 失败 failure | 效果在原子自己的耐心内没出现 → 报告 `FAILED(原因, 地点)`，写入失败记忆（同一原子 + 同一地点 / 目标在到期前不再原样重试） | place 进火把格被拒、dig 准星够不着、open 不是自己的菜单 |

技能（含连招）= 原子序列 + 选择逻辑：只决定"下一步用哪个原子、参数是什么"，收到 `DONE / FAILED / PREMISE_LOST` 后决定下一步。技能不再直接写原始通道（过渡期允许旧技能保留直写，逐个迁移）。

## 3. 原子清单（执行层，第一批）

对应 ATOMS.md §2 的熟练度键；执行层另需几个不挂熟练度的基础原子（档位一律视作 3）。

| 原子 | 执行 | 前提要点 | 效果确认 | 熟练度键 |
|---|---|---|---|---|
| look | 转向目标点（AimModel） | — | 视角误差进入容差 | 各技能已有 Aim 档 |
| step | 朝方向移动一段（含后退 / 横移），身体扫掠选可走方向（RetreatDir 泛化） | 前方 2 格可走不落崖 | 位移发生 | — |
| jump / sneak / sprint | 原版按键 | — | 状态变化 | jumpCrit / sprintReset 等 |
| select | 数字键换格 | 目标格有物品 | 选中格变化 | quickSwap |
| use | 右键（吃 / 喝 / 扔 / 举盾 / 放），内置容器守卫 | 物品可用；准星在受守卫方块 → 同捆潜行 | 物品开始使用 / 投掷物出现 / 方块出现 | eat / windThrow / pearlThrow / place |
| attack | 左键出手 | 目标在原版触及内；准星按 Basis 分四种，见 §7.2 修订（不用统计距离做门槛） | 命中报告（ActionReport） | swing / 各近战原子 |
| dig | 按住左键挖 | 准星在目标方块、够得着 | 方块消失 | dig |
| invTxn | 背包 / 容器事务（S2-6）：开 → 点击序列 → 关 | 菜单可开 / 已开且 syncId 对 | 槽位内容变化，光标为空 | armorSwap / totemSwap |
| drop | Q 丢一组 | 选中格有物品 | 掉落物出现 | — |
| pickup | 走到掉落物实际位置 | 掉落物可见、背包有空位（否则先 drop） | 背包计数增加 | — |

## 4. 与现有层的关系

- **仲裁**：Arbiter 分配的单位从"零散通道捆"变为"原子"。原子声明自己占的通道，冲突规则（band / subPriority / 右键耦合 / 快捷栏持有）保留，挪到原子级判断；band 由 brain_model §10 第 6 条的映射推出，不再由挂载写死。
- **熟练度**：档位从各技能的常数收拢到原子的 timing 抽样；连招门槛（ATOMS.md §3）不变。
- **失败记忆**：B0 的 failedEdge 是 place / dig / step 在寻路里的实例；补给盒的失败点（H3）是 place / invTxn 的实例；同一张表，按（原子, 地点 / 目标）建键。
- **前提**：A0 不再改仲裁器做通用框架，而是"每个原子自带前提"；技能级前提（"现在需不需要做这件事"）仍由技能判断。
- **输入层**：BotInput 已有 Action 种类（KEY / CLICK / USE / USE_ON_BLOCK / INVENTORY…，`BotInput.Kind`）和原版包合成，是原子执行的底座，原子不重写它，只在其上加前提 / 效果 / 失败 / 节奏。

## 5. 迁移顺序（每步可单独验收）

> 现状（11-05 夜核代码）：1–6 已实现并合入 atom-integ（G2 汇合验收进行中）。1 invTxn（535992e8）；2 use（9d87197f，Eat / ShieldUse / ShieldReact / SplashInvisibility 已迁）；3 step（b182c7cf）；4 attack（A 线 AttackAtom）；5 place / dig（B 线 PlaceAtom / DigAtom，接 G1 AtomFailMemory）；6 drop / pickup（C 线，补给盒 H3 / H4 已迁）。7 删直写路径待做（G2、R1 之后）。各线与原设计的偏差见 §7.2–7.4 的实现后修订。

1. invTxn（S2-6 正在实现，按本契约收口：事务 = 原子，回调 = DONE / FAILED）。
2. use（把 S2-3 容器守卫收进原子；吃 / 举盾 / 喷药 / 放块改调用它）。
3. step（RetreatDir 泛化；EatMove / 游击 / 弩兵 / RetreatGap 改调用）。已实现：StepAtom（三处迁移：EatMove、RetreatGap、NullSoldier.retreatDir，后者游击 / 弩兵各持一个实例）。
4. attack（D4：出手门 = 原版触及 + 准星；hitDistance 只给走位）。
5. place / dig（接失败记忆 B0；寻路执行层与补给盒共用）。
6. drop / pickup（D6、H4）。
7. 旧技能逐个改为只发原子；全部迁移后删除技能直写原始通道的路径。

每步验收：该原子的单测（前提 / 节奏 / 效果 / 失败四项）+ 迁过来的技能原有 GameTest 不回归 + 一条"失败后第二次计划不同"的 GameTest。

## 6. 治理

架构层变更。审计暂缺期间由作者直接拍板推进（11-04 作者「框架要搭的对」「元动作很重要」）；事后补一次架构审计，有分歧再议。

## 7. 剩余迁移的并行推进（11-05 晚，AI 助手定）

约束：机器同时只跑一个 JVM，验证串行；写码不占 JVM，可并行。作者规则不变：实施方只按本节写码（各自另开 git worktree，不跑 gradle），验收由 AI 助手一次跑。

### 7.1 门禁

- **G0 验证门**：int087 现批（单测 + order-b4 65 项 + 重启 4 套件对照 mfs-hand）跑完并分类（老红 / 回归 / 假红 / 抖动）。G0 前各线只在 worktree 写，不合并。
- **G1 共享底座（AI 助手先做，单独提交）**：`brain/core/AtomFailMemory`——每兵一份，键 =（原子种类, 目标键 long：方块格 pack 或实体 id），值 = 到期 tick；`fail(kind, key, until)` / `failed(kind, key, now)` / 惰性清过期。nav.FailMemory 保留（失败边是规划概念），原子失败时两边都写。G1 合入后冻结：AtomResult、AtomFailMemory、Arbiter、BotInput、Channel、Intent——各线需要改，报 AI 助手统一改一次再 rebase。
- **每线验收门**（§5 原文）：原子单测四项（前提 / 节奏 / 效果 / 失败）+ 被迁技能原有 GameTest 不回归 + 一条"失败后第二次计划不同"的 GameTest。测试先写成在旧代码上可红。
- **G2 汇合门**：三线合入后一次全集 + babel 实机一组，只报事实（虚空死亡、t=3600 离首领 > 14 格人数、held back 次数、投送前首领身边待命兵数）。R1 在 G2 之后开工；之后 §5 第 7 步（删直写路径，含补给盒放 / 拆盒迁到 place / dig）。

### 7.2 A 线：attack 原子

- 新文件 `brain/core/AttackAtom.java`。前提：目标实体存活；眼 → 目标碰撞箱距离 ≤ 原版实体交互距离；准星射线命中该目标——任一不成立 → PREMISE_LOST(`out_of_reach` / `not_aimed` / `gone`)。执行：MOUSE_L CLICK 一次；冷却与出手时机仍由技能决定（不新增参数）。效果：2 tick 内 ActionReport 记到对该目标的命中 → DONE；否则 FAILED(`miss`)。miss 是正常结果，**不写失败记忆**。
- 归属文件（只改实体攻击那部分左键）：melee/MeleeSkill、PCrit、HitBait、KbDisplacement；mace/AirSmash、MaceKit；SkillRun（若是公共出手入口）。不碰：挖掘 / 放置相关左键（B 线）、Idle* / IdleShield / MaceLoadout / ElytraFlight / SplashInvisibility / ShulkerRestock / InputWriter / SoldierHost 中的左键（§5 第 7 步再迁）。
- 实现后修订（11-05，AI 助手裁决）：准星不作统一前提——按 `Basis` 分四种（CROSSHAIR 严格准星 / SEEN 触及 + 技能自己的 aimed 门 / FLICK 服务端按甩手朝向判 / SPEAR 矛准星与矛触及）。理由：b1fix 的"大致对准就点、偏了打空"是真人行为，准星有没有命中归效果层（miss）。前提不成立时调用点只拿武器不点。主力近战子类经 `MeleeSkill.strike`；MaceKit 辅助（AirStrike / LungeChase / WindLunge）留 §5 第 7 步。命中挡路队友现记 miss（旧口径算命中，只影响诊断）。
- 回归门：MeleeReachGameTests、近战 / 锤 GameTest 族、AC-STRIKE 族。

### 7.3 B 线：place / dig 原子

- 新文件 `brain/core/PlaceAtom.java`、`DigAtom.java`。
- place：前提 = 手里是目标方块、目标格可替换、无实体碰撞箱占格、AtomFailMemory(PLACE, 格) 未到期；执行 = 现有 Survival.placeIfAimed；效果 = 目标格出现方块 → DONE；耐心内未出现 → FAILED(原因)，写 AtomFailMemory(PLACE, 格) + nav `failCell`（`Navigator.placeCellFailed`）。
- dig：前提 = 准星在目标方块且够得着、AtomFailMemory(DIG, 格) 未到期；执行 = 现有挖一格（`Navigator.miningTool` 选最快工具）；效果 = 方块消失 → DONE；耐心 = 预计破坏 tick × 1.5 + 10，超时 → FAILED，写 AtomFailMemory(DIG, 格) + nav `failEdge`（`Navigator.mineFailed` → `stepFailed`）。
- 归属文件：Navigator（MINE / BRIDGE / PILLAR / digOut 执行处）、nav 下执行相关类、Survival.placeIfAimed 调用点。不碰 ShulkerRestock（C 线），不碰规划（Moves / 代价——R1 的事）。
- 实现后修订（11-05，AI 助手接受）：digOut 失败只写本地 digBan，不写 nav failEdge（不是路径上的一步）；PILLAR 只读写 (PLACE, 格) 失败记忆、不走 PlaceAtom.tick（pillarAt 自己换块与起跳时机）；砍网 cutWeb 未迁。行为变化两处：MINE 新增破坏耐心（预计 ×1.5 + 10）；digOut 超时从首次按键起算。前提与上文两处不同：place 格里有实体不算前提失败，只等待并计入耐心；dig 准星对不上先等 aimPatience（2 × stuckTicks），超时 FAILED(notAimed)，也不是前提失败（见 PlaceAtom / DigAtom 类注释）。
- 回归门：ac_dig_wall、ac_dig_3、ac_stuck_dirt_ring、BRIDGE 族、bridge_stair、road 族、排队族、S3-1 验收项。

### 7.4 C 线：drop / pickup 迁移 + 补给盒 H3 / H4

- ShulkerRestock PICKUP 阶段改用 PickupAtom：走向掉落物实际位置（取代走向放置格中心，H4）；背包满 → DropAtom 丢价值最低一组（价值表按 S3-2 已有的）。
- H3：补给失败（abandon / 盒子拿不回）写 AtomFailMemory(RESTOCK_SITE, 站点格)，到期前选别的站点；取代 `ShulkerRestock.finish` 里的固定 `next=now+100` 原样重来。
- BotInput.dropSelected（BotInput.java:1135）的技能侧调用改经 DropAtom。
- 归属文件：ShulkerRestock、ShulkerProbe、PickupNeeded、DropKey。放 / 拆盒仍走旧路径（§5 第 7 步再迁到 B 线原子）。
- 实现后修订（11-05）：RESTOCK_SITE 失败期 = 交互截止 600 tick（`ShulkerRestock.DEADLINE`；finish 的 100 到点即过期，等于没记）；键不含维度（兵一次只在一个维度，跨维度同坐标 600 tick 内误屏蔽可接受）；掉落盒按"离盒位最近的 BOX"认，非实体 id。失败站点只在两种情况下记：放弃这一趟（abandon），或盒子拿不回时站点已空（盒子丢了）；站点上还有盒子（别人的 / 无标记同款）只 park 不记（11-05：identical_unmarked 与 site_retry 两个验收共同决定的边界）。
- 回归门：shulker 族（restock / lifecycle / heal / input / threat）、supply 族、S3-2 拾取验收（首领扔 16 烟花）。

### 7.5 依赖与合并顺序

G0、G1 → A ∥ B ∥ C（互不依赖，文件归属不重叠）→ 合并顺序随完成先后，每合一条跑该线回归门 → G2 → R1 → §5 第 7 步。
