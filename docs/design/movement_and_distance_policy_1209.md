# 移动方式与距离偏好的统一事实源（12-09）

状态：阶段 1（距离带、拉开方式、补给珍珠）已实现；阶段 2（四层全量登记、弓风筝跳、散落魔数收口）已实现，待复审与实机 GameTest。涉及约束：C2（不新增扫描）、C4（唯一事实源）、C6（脑包无 MC 依赖）。

## 1. 问题

1. 距离偏好散在多处魔数：`AttackUtility` 的 10.0 / 7.5 / 3.0 / 10.0 / 22.0，`EngageSlot` 的 3.5（两处），`ShulkerRestock.SAFE_RANGE = 10`，`RetreatGap` 自己再写一遍「10 格内最近威胁」。改一处漏一处。
2. 三方大混战（40 人）里打空 6 辆车的 wraith_cart 身上有 16 颗末影珍珠，但补给被近敌挡住时只有步行后撤 `RetreatGap` 一种拉开方式。同速疾跑的敌人甩不开，红盒一直开不出来。

## 2. 唯一事实源：`brain/core/MovementPolicy`

纯值类型加纯函数，零 MC 依赖，不依赖 `brain/skill`。

- `DistanceBand(min, ideal, max)`：`contains`、`tooClose`、`tooFar`、`fit`。`fit` 在 ideal 处为 1，向两端用 smoothstep 降到 0，带外为 0，全程连续无断崖。`min = 0` 表示没有下限，ideal 以内 `fit` 恒为 1。
- `CombatRole`：各角色 / 意图的标准距离带。
- `DisengageMode`：战斗拉开的移动方式家族，带 `clearsCrowd()`（一次就能甩开同速围攻）与 `consumesItem()` 两个属性。
- `Layer`（阶段 2）：MICRO（贴身节拍）/ APPROACH（接近）/ DISENGAGE（拉开）/ TRAVEL（非交战赶路）。
- `MoveMethod`（阶段 2）：全量移动方式登记表，每项带 `layer()`、`role()`（服务的距离带）、`clearsCrowd()`、`consumesItem()`；DISENGAGE 层另带 `disengageMode()`，属性逐项取自对应 `DisengageMode`，不另写一份。
- 距离辅助函数（阶段 2）：`bowComfort(meleeWithin, waitDistance)`、`bowKiteHop(...)`、`CLOSING_MIN` = 0.05。没有 `keepRangeDefault()` / `gaitWalkWithinDefault()`，原因见 §2.4。

### 2.1 距离带映射表

| CombatRole | min | ideal | max | 读取方（收口后） |
|---|---|---|---|---|
| MELEE | 0.0 | 2.8 | 3.5 | `EngageSlot.byDistance` / 选招的 `close`（`meleeGroundMax()` = 3.5） |
| TNT_CART | 3.0 | 5.0 | 7.5 | `AttackUtility.crossbowDamage` 让位线（`crossbowYieldRange()` = TNT_CART.max） |
| BOW | 8.0 | 16.0 | 32.0 | `AttackUtility.bowDamage` 让位线 `CART_YIELD_BOW = 10.0`（`bowYieldRange()`）；`bowKiteHop` 的近敌下界取 `max(meleeWithin, BOW.min)` |
| CROSSBOW | 6.0 | 12.0 | 26.0 | 预留（弩舒适区，尚无读取方） |
| MACE_AIR | 3.0 | 10.0 | 22.0 | `AttackUtility.engageDamage`：区间 = `band.contains`，峰 = `band.ideal`（衰减分母 14 与 0.25 底不变） |
| HEAL_DISENGAGE | 6.0 | 10.0 | 16.0 | 预留（回血拉开目标距离，尚无读取方） |
| SUPPLY_DISENGAGE | 10.0 | 14.0 | 20.0 | `supplySafeRange()` = min = 10：`ShulkerRestock.SAFE_RANGE`、`GapTechnique.supplyThreat`（RetreatGap 与士兵珍珠共用） |

收口前后外部行为逐值一致：所有比较用的边界值都没有变，`AttackUtilityTest` / `RetreatGap*` / `ShulkerRestock*` 原样通过。

### 2.2 拉开方式映射表

| DisengageMode | clearsCrowd | consumesItem | 对应做法（GapTechnique） | 服务的需要 | 兜底层 AVOID / HEAL / SUPPLY |
|---|---|---|---|---|---|
| PEARL | 是 | 是 | `escape:soldierPearl`（SoldierPearlEscape） | AVOID、HEAL、**SUPPLY（本次新增）** | 0 / 1 / **1** |
| WIND_PEARL | 是 | 是 | 风弹珍珠、风弹长矛（EscapeSlot 锤用法） | AVOID、HEAL | 0 / 1 / – |
| ELYTRA | 是 | 是（烟花） | 鞘翅直飞 DirectFlightEscape、锤兵空中逃生 MaceAirEscape | AVOID、HEAL | 0 / 1 / – |
| RIPTIDE | 是 | 否 | 暂无拉开做法（激流只用于赶路 / 下高处） | – | – |
| WEB | 否 | 是 | 用网拉开 WebGap | AVOID、HEAL | 0 / 1 / – |
| KNOCKBACK | 否 | 否 | 疾跑击退 SprintKnockbackGap；出一手开窗口 HitGap（只回血） | AVOID、HEAL（HitGap 只回血） | 1 / 2 / –；HitGap – / 4 / – |
| WALK | 否 | 否 | 步行后撤 RetreatGap | AVOID、HEAL、SUPPLY | 2 / 3 / 2 |

名字与 `control/route/MeansKind` 的 WALK / PEARL / WIND_PEARL / ELYTRA 对齐。`brain/core` 不能依赖 `brain/control`，所以只对齐名字，不建引用。

### 2.3 四层全量移动方式登记表（阶段 2）

登记表只是名册与元数据：`MoveMethod` 目前没有运行时读取方，各技能照旧自己决定做不做，登记表的作用是让「有哪些移动方式、属于哪层、服务哪条距离带」只有一个去处，新增做法先在这里登记。`MovementPolicyTest` 逐层核对本表。

| Layer | MoveMethod | role | clearsCrowd | consumesItem | 现有实现 |
|---|---|---|---|---|---|
| MICRO | W_TAP | MELEE | 否 | 否 | `melee/SprintHit` 尾段的疾跑重置（tap.* 习惯） |
| MICRO | S_TAP | MELEE | 否 | 否 | `melee/KeepRange` 的 S-hold |
| MICRO | KEEP_RANGE | MELEE | 否 | 否 | `melee/KeepRange`（等待距离 = 本兵 habit keepRange.waitDistance） |
| MICRO | STRAFE | MELEE | 否 | 否 | `melee/Strafe`（strafe.adTap 习惯） |
| MICRO | SHIELD_JUMP_CRIT | MELEE | 否 | 否 | `melee/CritTiming` 的 shieldJump 分支（§4.1） |
| MICRO | BOW_KITE | BOW | 否 | 否 | `ranged/BowShot` 拉弓步法 + `bowKiteHop`（§4.2） |
| MICRO | XBOW_HOP | CROSSBOW | 否 | 否 | `ranged/LoadedHop`（xbowHop 习惯） |
| APPROACH | SPRINT_CHASE | MELEE | 否 | 否 | 共用接近原子 `style/Approach` |
| APPROACH | WIND_JUMP | MACE_AIR | 否 | 是（风弹） | MaceAir WIND_HEIGHT / APPROACH / MOVING |
| APPROACH | PEARL_ENGAGE | MACE_AIR | 是 | 是 | MaceAir PEARL / PEARL_ANGLED |
| APPROACH | ELYTRA_DIVE | MACE_AIR | 是 | 是（烟花） | MaceAir ELYTRA / ElytraFlight |
| APPROACH | RIPTIDE_ENGAGE | MACE_AIR | 是 | 否 | `mace/RiptideLift` |
| APPROACH | SPEAR_LUNGE | MELEE | 否 | 否 | `mace/LungeChase`（突进附魔冲量，触及外到 `reach(lunge)`） |
| DISENGAGE | WALK_RETREAT … KNOCKBACK_DISENGAGE | – | 同 §2.2 | 同 §2.2 | 7 项与 `DisengageMode` 一一对应，见 §2.2 |
| TRAVEL | TRAVEL_WALK | – | 否 | 否 | `control/nav/Gait` 步态 |
| TRAVEL | TRAVEL_PEARL | – | 是 | 是 | MeansKind.PEARL |
| TRAVEL | TRAVEL_WIND | – | 否 | 是 | MeansKind.WIND_PEARL 的风弹段 |
| TRAVEL | TRAVEL_ELYTRA | – | 是 | 是（烟花） | MeansKind.ELYTRA |
| TRAVEL | TRAVEL_BRIDGE | – | 否 | 是（方块） | 搭路 BridgeLadder |
| TRAVEL | TRAVEL_BUCKET | – | 否 | 否 | 水桶落地 / 水梯（水桶可收回） |

role 的取法：MICRO 与 APPROACH 层的做法各自服务一个角色的距离带；DISENGAGE 层的目标距离由当时的需要决定（回血 HEAL_DISENGAGE、补给 SUPPLY_DISENGAGE），TRAVEL 层不在交战，两层 role 都为 null。WIND_JUMP 记 clearsCrowd = 否：风弹原地起跳主要是竖直位移，落点仍在围攻者附近；这与 WIND_PEARL（风弹接珍珠）不同。

### 2.4 本轮收口与未收口项

| 位置 | 改前 | 改后 | 等价性 |
|---|---|---|---|
| `BowShot.drawMove` 舒适距离 | `meleeWithin + habit(keepRange.waitDistance, 3)` | `bowComfort(meleeWithin, habit(keepRange.waitDistance, 3))` | 逐值一致；BowShot 的 habit 缺省仍是 3（见下） |
| `BowShot.drawMove` 逼近门 | `closing > .05` | `closing > CLOSING_MIN` | 逐值一致 |
| `BowShot` 拉弓 JUMP | `inWater` | `bowKiteHop(...) && (inWater \|\| 本 tick 后撤)` | 行为扩展，见 §4.2 |
| `CritTiming.shieldJumpStep` | – | 注释指向 `MoveMethod.SHIELD_JUMP_CRIT` | 无行为变化 |

未收口，原因如下：

- **KeepRange 的 waitDistance 缺省 3.6 不进 MovementPolicy**。`keepRange.waitDistance` 是 JSON 习惯键（defaults.json 抽样 N(3.6, 0.2)），数据单源守卫 `DataSingleSourceTest.javaFallbacksForJsonKeysOnlyShrink` 要求这类数只在 JSON，Java 兜底只减不增。把字面量 3.6 换成 `MovementPolicy.keepRangeDefault()` 后，兜底仍在，只是扫描器认不出来了，等于绕过守卫，所以保留原字面量、不设 `keepRangeDefault()`。要真收口应改成 `habit.required(...)`，需先确认所有夹具都给了这个习惯，另开一轮。
- **BowShot 的 waitDistance 缺省 3 与 KeepRange 的 3.6 不一致**。habit 抽过值时两者都读同一个本兵值，缺省只在夹具 / 没抽习惯时生效；把 BowShot 改成 3.6 会让 `bowComfort` 从 10 变 10.6，属于行为变化，本轮不做，留给复审拍板。
- **Gait 没有远近分界常量**。`Gait.context` 读 `habit.required("gait.walkWithin")`，缺省来自 `defaults.json` 的 `gait.walkWithin = 8`，出兵抽样 U(5, 12)。规格里的 5.5 在 Gait 中没有出处（代码里的 5.5 是 `WebGap.RANGE`），新增一个 5.5 的「步态缺省」会和 defaults.json 的 8 形成两处事实，所以没有加 `gaitWalkWithinDefault()`。
- **MaceAir 的起飞适用窗**（WIND_HEIGHT ≤ 2.5 / 4.5、APPROACH 3–8、PEARL ≤ 10、PEARL_ANGLED 6–18）是各起飞方式自己的几何窗，不等于 MACE_AIR 带 (3, 10, 22)，改读带会改变选择，不收口。
- **RiptideLift** 只有 `COLLECT_REACH = 4.5`（捡三叉戟的触及）与步行速度，和距离带无关。**EscapeSlot** 没有距离魔数，补给 / 回血的距离已经经 `supplySafeRange()` 走 GapTechnique。

## 3. 补给下的高机动拉开（士兵珍珠）

### 3.1 接线

- `escape/SupplyGap`：补给盒给拉开做法的接口（`gapWorth` / `markClearing` / `holdTicks`），由 `ShulkerRestock` 实现。接口放在 escape 包：sustain → escape 是已有方向，反过来依赖会让 brain 包级依赖成环。
- `SoldierPearlEscape.supply(restock)`：接上后 `servesNeed(SUPPLY)`，补给下兜底层为 1。顺序是补给盒 0 → 珍珠 1 → 步行后撤 2：补给盒可行时这两者都不抽；珍珠可行时先于步行。
- 逃生挂载的角色从 `R_AVOID` 改为 `R_RETREAT`（{AVOID, HEAL, SUPPLY}，与步行后撤同一角色）。宿主里只有士兵珍珠声明补给，其余做法在补给下不进候选；`Brain.allowed` 规定补给下只在珍珠被选为主技能时放行这个挂载。
- 风弹珍珠和直飞这次不接补给。它们开始时要锤用法 / 鞘翅的手门，并且会和空战宏共享载体，接进来需要另做一轮门控审查。士兵珍珠在锤视图里同样是候选，已经覆盖「身上有珍珠」这一主场景。

### 3.2 可行性（补给下）

可行要求以下条件同时成立：

- `rested`：没被网困住，歇息和失败记忆允许；
- 着地；
- 有珍珠且不在冷却；
- 落地后至少剩 `SUPPLY_HP_RESERVE = 4` 血（含吸收，按护甲折算珍珠落伤）；
- `supplySafeRange()` 内有看得见的敌人或当前目标；
- `restock.gapWorth(c)`。`gapWorth` 要求本次扫描有缺的东西，并且身上有装着它的盒。只有 wantedItemNearby（地上有东西可捡）时 sources 为空，绝不触发。

补给不看残血或高爆发：那两条是避险的门。

### 3.3 执行

1. 被选中就开始一段**只扔珍珠**（不风弹，不吃金苹果），每 tick 调 `markClearing`，让 supplyDue 跨扫描保持成立。
2. 只扔珍珠的一段在出手后就收尾，此后进入等待（`holding`）：
   - **在途**：原地等传送，按出手时的 `pearlTeleports` 判断是否已落地。`PEARL_FLIGHT_LIMIT = 60` tick 内没有传送，这一次记失败，写入失败记忆 LEGS。
   - **落地**：安全距离内没有威胁时原地站住，等补给的安静期与下一次扫描（`holdTicks()` = `ShulkerRestock.SUPPLY_HOLD` = QUIET 30 + SCAN 20，与 RetreatGap 同源）。
   - 以下情况都结束等待，记成功：补给盒可行后兜底层从 1 降到 0，候选集换成补给盒（珍珠不再被选中）；或需要变了；或又有威胁、刚挨打；或等满 holdTicks。
3. 每次运行只为一个需要：为补给扔的这一次不替避险 / 回血报可行。补给期间不接防连击申请。

### 3.4 避险 / 回血不变

- `EscapeSlot.SoldierPearl.feasible(c, n)` 只在 `n == SUPPLY` 或正在为补给跑时转给 SoldierPearlEscape，其余仍走 `GapTechnique.feasible(c, n)`。
- 防连击抽签只收服务当前需要的风弹做法。在避险 / 回血下这条恒成立，结果与改前相同。
- 单测（`SoldierPearlSupplyTest.avoidAndHealAreUnchanged`）在四种局面下比较接补给前后的实例：可行性、兜底层、开始行为都相同。

## 4. 持械移动：举盾跳劈与弓 / 弩风筝跳（阶段 2）

### 4.1 FlameFrags 的「向前走、跳着劈、间隔举盾」归位

这套打法拆成三段动作，分别落在已有代码里，本轮只登记、不改行为：

1. 地面压近：`CritTiming.shieldJumpStep` 在 `tooFar` 时走 `closeIn`，同时举盾（`raiseNoTap`）。距离仍按 MELEE 带判。
2. 起跳：盾举够 `SHIELD_UP = 5` tick（原版盾举起 0.25 s 后才开始挡）且离出手不超过起跳提前量时，举着盾起跳；提前量与值不值得跳仍由 `Footwork.lead / pays` 算。
3. 空中松盾与出手：松盾时刻 = 起跳 + APEX + N(0, 本兵 crit.shieldJump.sd)，截到 [3, 10] tick；松右键后至少隔 1 tick 才出左键（原版在用物品的 tick 丢弃左键），下落段出手吃暴击。

归位结论：它属于 MICRO 层、服务 MELEE 带，登记为 `MoveMethod.SHIELD_JUMP_CRIT`。它与普通跳劈共用 Footwork 的起跳判据，区别只在起跳前与上升段多了一个「举盾」手部通道，所以不另开移动层，也不进 APPROACH：它的位移量就是普通走近加一跳，不负责跨越距离带。举盾也是用物品，原版移动输入同样 ×0.2（§4.2）。现有实现在 `closeIn` 压近时就已经举着盾，起跳前又要求盾已举够 5 tick，所以起跳时的水平速度只有举盾步行的量级（约 0.04 格 / tick）：这一跳换的是暴击与上升段挡伤，不负责前冲。若实机发现压近太慢被风筝，可改为「触及外不举盾疾跑压近、进触及前 SHIELD_UP tick 再举」，这是行为调整，本轮不做。

### 4.2 弓 / 弩持械减速与风筝跳

原版物理（1.21.11）：

- 用物品（拉弓、装弩、举盾、吃喝）期间，移动输入乘 0.2，并且不能疾跑。地面步行约 0.216 格 / tick，按住拉弓时约 0.043 格 / tick。
- 水平速度每 tick 的衰减：地面 × 0.546（滑度 0.6 × 0.91），空中 × 0.91。平地一跳约 12 tick。
- 因此已有的水平速度 v0 在之后的累计位移：留在地面约 v0 / (1 − 0.546) ≈ 2.2 v0；起跳后 12 tick 内约 v0 × (1 − 0.91¹²) / 0.09 ≈ 7.5 v0，约为地面的 3.4 倍。起跳本身不给水平速度（不疾跑就没有疾跑跳加成），它的作用只是把起跳前那一步的后撤初速保留下来。
- 代价：空中出箭时箭会叠加射手的竖直速度（`BowShot` 的 launch 补偿只在档 3 计入），蓄力中起跳会让落点漂。

据此 `MovementPolicy.bowKiteHop(dist, closing, meleeWithin, usingItem, onGround, inWater)`：

| 局面 | 结果 | 理由 |
|---|---|---|
| 水中 | 跳 | 按空格上浮，不沉底（保持改前行为） |
| 正在用弓（usingItem） | 不跳 | 输入 ×0.2，跳只晃弹道、几乎拉不开 |
| 在空中 | 不跳 | 跳不起来 |
| 着地、没在用弓、`dist < max(meleeWithin, BOW.min)` 且 `closing > 0.05` | 跳 | 敌人逼近进舒适带下界，后撤初速要留住 |
| 其余（远处、没在逼近、后退中） | 不跳 | 稳定蓄力优先 |

`BowShot` 的接法：拉弓步只在 DRAW 阶段出 JUMP；陆地上另要求本 tick 的步法是后撤（`footwork.forward() < 0`），因为原地跳没有水平初速可保留。DRAW 阶段里 `usingItem` 为假的只有蓄力开始的那一 tick（右键刚按下、原版还没回报在用），所以实际效果是：**每发箭至多在开始蓄力时跳一次，后撤一步同时起跳，空中继续蓄力**。SENT（松弦后等回报）与收弓走 `stand`，照旧不跳。

触发窗口有多窄：BowShot 在 `dist ≤ 切近战线` 时已经收弓。切近战线 = meleeWithin + 逼近速度 × switchReact(12)，封顶 meleeCap。逼近速度 0.1 格 / tick、meleeWithin = 5 时窗口是 (6.2, 8)；meleeWithin = 7（改前共用值）且逼近 0.05–0.08 时只剩 (7.6–8.0, 8)；meleeWithin ≥ 8 或逼近更快时窗口为空，直接收弓切近战。本兵 bow.meleeWithin 抽样 U(5, 9)，所以只有切换距离偏近的那部分兵会用到风筝跳。要扩大窗口，可把下界从 BOW.min 换成 `bowComfort`（舒适距离 ≈ 10），这属于行为调整，留待实机数据决定。

弩：`LoadedHop.hop(charged, using, ground, fluid, chance, u)` 已经是同一原则：只在已装填、没在用物品、着地、不在流体中时按本兵 xbowHop 概率跳，装填期间不跳。弩与弓的区别是弩装填完可以不按右键持有，因此弩的「间隙」是整段等待发射的时间，弓的间隙只有蓄力开始的一 tick。本轮不改弩。

## 5. 验收

- L1：`MovementPolicyTest`（距离带逐行、fit 平滑有界、拉开方式分类；阶段 2 加四层登记逐层、元数据完整、舒适距离、风筝跳四种局面）、`BowShotTest`（阶段 2 加近敌逼近起跳、远处不跳、蓄力中不跳）、`SoldierPearlSupplyTest`（场景 ①–④ 加落地等待上限、珍珠丢失），以及 `AttackUtilityTest`、`SoldierPearlEscapeTest`、`RetreatGap*`、`ShulkerRestock*`、`SkillClaimsTest`、`PriorityLayersTest`、`SkillLayoutTest`（逃生挂载角色行改为 R_RETREAT）、`BrainFeasibilityTest`、`ArchitectureGuardTest`、`checkBrainPurity`。
- 实机：三方大混战中带珍珠、打空矿车的 wraith_cart 被近敌挡住时扔珍珠拉开，落地后开出红盒 / 末影箱。指标为补给成功次数 > 0，且步行后撤补给失败的退避次数下降。
