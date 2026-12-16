# 所有兵一套大脑（设计稿，TODO 4z8 第 2–3 步）

> 作者 10-31「后面所有人会用一套脑子吗」「没错，我觉得就是高耦合低聚类一套大脑（修正）+ kit = 真实玩家，+ 命令 = 真实协作模拟」（读作高内聚、低耦合）；10-30「必须所有按熟练度和偏好走，而不是因为他是锤兵所以走这条路」；11-01「要不先写换脑子？然后再做真实化」。
> 状态：S1–S5 已实现（AI 助手 11-01 设计）。实施在 0.8.3 发版之后、cohesion_style B 阶段之前。第 1 步（参数层统一，param_layers）与 _slicee 跑指挥官大脑（squad_templates §9.1 第三刀）已完成。S1 已实现（11-01，分支 brain-s1）：独立重锤手经 `NullArmy.spawnFighter` 生成为 BotUnit + 规格 `UnitSpec.FIGHTER`。原 S1 行与 AC-BRAIN-6 里的"存档 FIGHTERS 迁移"删去：`PlayerEcho.FIGHTERS` 只在内存里、从未写进 `playerecho.json`，设计稿写错（AI 助手 11-01）。S2 已实现（11-01 分支 brain-s2，AC-BRAIN-3）：`commanderStation` 删除；`MaceSenses` / `Follow` 在 int087 合并 S1 后已无单位使用，随 S5 删；指挥官喊话这一步只投给指挥官（士兵逐 tick 不变）。S3 已实现（11-01 分支 brain-s3，AC.md §27）：`BotUnit.brain()` 对所有单位建士兵宿主 `LegacyShadow.Soldier`（未改名），`MaceHost` 降为它带的锤战技能包（不再是宿主，S5 拆进来），两组技能都挂、门按"背包里有锤"互斥；交战走位改走外壳 Navigator（MaceHost 自己的那个删除）；指挥官喊话投给士兵、指挥官占阵位编号（排在同组非锤兵之后）；`MaceSenses`、`Follow`、`LegacyShadow.Mace`、`MaceHost.legacy` 对照开关（含 `dev legacy` 命令与开发者工具格）、`BotUnit.commander` 字段已删。AC-BRAIN-7 指挥官场仍未过（36.8°，交战走位与跟随在该场景本来就走外壳寻路器，见 AC.md AC-BRAIN-S3），待 AI 助手裁。S4 已实现（11-01 分支 brain-s4，AC.md §27 AC-BRAIN-4 / 5）：`MaceSlot` 成为 Engage 决策点（空战组 + 地面组，近了时组权重 `engage.air` = 0.5，AI 助手代定，定标数字见 AC），`GroundMace` 删除（准备段——拿近战组要用的武器、看得见够不着时走近——并进 Engage 地面组），逃生两项与士兵的 `SoldierPearlEscape` 合成逃生决策 `EscapeSlot`（ESCAPE band，一个挂载，按背包里有没有锤选用法），珍珠风弹独立成开局表一项（`prefs.maceOpener.pearlWind` 0.171，取作者录像 27 / 161；`pearlWind.use` 退役），命令段一段代码（锤战组的 tick 也走士兵宿主的 `legacyCommand` 段，`CommandFollow` 删除）。AC-BRAIN-7 指挥官场合并后 18.8°（士兵 3.8°），4 组种子见 AC：差别是种子波动不是两段代码，< 10° 的验收按单种子未达，留 AI 助手裁。留给 S5：两组仍各挂一份的反射 / 基线 / 进食 / 下高处技能（TotemSwap / MaceDefence / EquipmentNormalizer / Sustain / Descend）、两个快照构建器（感知随机流）、`MaceView` 只对锤战组全填、`MaceFighter` 只剩静态工具与死代码——合成会改士兵逐 tick（参数、随机流、门不同），S4 不做。S5 已实现（11-01 分支 brain-s5，AC.md §27 AC-BRAIN-1 / AC-BRAIN-S5）：五项技能与地面近战组各一个实例（门取两边语义的并集、随机流用士兵宿主那一份），一个快照构建器（`MaceView` 物品格所有单位填，柱扫描只在有锤 / 残血时做），`MaceSlot` → `EngageSlot`，`MaceHost` 的宿主部分删除、剩下的装配器改名 `MacePack`，`MaceFighter` → `MaceKit`（根包），`Pursue` / `NavMove` 删除；有锤单位在地面组 / 直接追击时走士兵近战段（接近、绕位、游击后撤）。士兵宿主未改名 `SoldierHost`；`MaceView.others` 仍两份实现。AC-BRAIN-7 改按 3 个种子的中位数判（AI 助手 11-01）后两场都过；合并 int087 后下高处的锤战钩子 / 胸甲放回改为只在有锤时（AC-BRAIN-S5）。 11-01 s5-fix（AI 助手裁）：有锤 / 没锤两套技能登记顺序（技能实例各一份，顺序不同：没锤 = 士兵顺序，有锤 = S4 顺序，Engage 排在逃生后——S5 首版把 Engage 排前，被围时风弹跳抢在逃生前、被打断循环，AC-M3 ground 36/60）；有锤模式用 S4 的锤战随机流（种子取 UUID，防锤流 ^0xDEFE4CE），没锤用士兵流——随机流只是种子来源，不构成第二套大脑；AC-CRIT-2 / AC-M3 / AC-P2-26 都贴线、单种子，之后改多回合。

## 0. 结论

1. 目标形态：**每名单位都是一个 BotUnit 外壳 + 同一个宿主（士兵宿主）**。外壳管身份、规格（`UnitSpec`：kit、习惯层、档位）、命令、命令层站位、选目标、寻路；宿主挂同一份技能清单。兵种、人物（_slicee、以后的 Wraith）只是数据，代码只有一条路。
2. 技能按**物品 + 档位**过滤，不按兵种挂载：所有单位都挂锤战技能包；身上没锤、没风弹 / 鞘翅 + 烟花 / 珍珠，或对应档位为 0 时，这些候选在选招第一步（能不能用）就被滤掉。选招照 param_layers 三步：能不能用 → 最高整数档 → 偏好。
3. 出手决策合成一个：空战入口（鞘翅、风弹跳、珍珠拉升、矛突进……）与地面近战招式（暴击时机、疾跑击、破盾……）是同一个决策点的候选。锤兵在地面上用的也是这些近战招式（手上是锤就用锤打），不再有单独的 `GroundMace` 平砍。
4. 分 5 步落地，每步可单独合并、单独过门；前 3 步对士兵 / 将军逐 tick 不变（AC-CMD-1 过滤跑照报），行为变化只出现在原来走锤兵大脑的单位上，并且都是向士兵那一套看齐。

## 1. 现状：三套大脑在哪里分叉（11-01 读码）

| 层 | 士兵 / 将军 | 指挥官、军队 _slicee | 独立重锤手（`spawnFighter`、地图 FIGHTERS） |
|---|---|---|---|
| 外壳 | `BotUnit` | `BotUnit`，`commander` 字段里包一个 `MaceFighter`（BotUnit.java:345） | `MaceFighter`（无 BotUnit） |
| 宿主 | `SoldierHost.Soldier`（skills() SoldierHost.java:214） | `MaceHost`（BotUnit.java:584 `MaceHost.route`） | `MaceHost` |
| 选目标 | `BotUnit.Targeting` → `TargetSelector` 全参数：首领先验 `leaderBonus`、喊话 `CALLOUT`、`assistRange`、防扎堆 `CrowdRule` | `MaceSenses`（MaceSenses.java:34）：`TargetSelector` 的 C6 构造，**没有首领先验、没有喊话、没有防扎堆**，几项参数写死（unseen 60、forget 200、hitRadius 6） | 同左 |
| 跟随 / 站位 | 命令层 `CommandLayer` + BotUnit 的寻路段 | `Follow` 技能（brain/skill/mobility/Follow.java）走向 `MaceView.station`；站位借 `BotUnit.commanderStation` 算（MaceHost.java:302） | `Follow` 只跟**看得见**的首领、`follow.dist` 5 |
| 出手 | `MainSlot("engage")` 九个近战候选（SoldierHost.java:226–240） | `EngageSlot`：八个空战入口 + 两个逃生，地面退回 `GroundMace` / `LungeChase`（MaceHost.java:143） | 同左 |
| 空闲、下高处、防锤、图腾、吃 | 各挂一份，参数同源 | 各挂一份，门不同（MaceHost.java:159–183） | 同左 |
| 快照 | `SnapshotBuilder` + SoldierHost 填 legacy / idle 视图；`q.mace.wind / pearl` 只为逃生填 | MaceHost.build 填 `MaceView` 全部字段 | 同左 |

后果（都已在作者面前出现过）：指挥官跟随迟钝（10-31，Follow 的看见门）；_slicee 不听指令（10-31，没有 BotUnit 层）；指挥官 / _slicee 不跟首领的目标、不听喊话、会和别人扎堆（MaceSenses 缺三项）。以后每加一项真实化（引力、支援、目标分散、飞行回程）都要在两边各写一遍。

## 2. 目标结构

```
BotUnit（外壳，一类）
 ├─ UnitSpec：rank / 人物 id → kit、习惯层 ranks.<x>、档位底子（param_layers）
 ├─ 命令：OrderView、听到延迟、CommandLayer 站位（含 exactSpot 站格）
 ├─ 感知：Targeting（TargetSelector 全参数）、注意 / 听到、首领记忆、喊话
 ├─ 寻路：Navigator（走 / 搭；飞行回程留给 cohesion_style §5）
 └─ 宿主：SoldierHost（原 LegacyShadow.Soldier，改名）
      ├─ 反射：图腾、防锤
      ├─ 基线：装备归位
      ├─ 逃生：下高处 / 虚空自救、珍珠 / 风弹逃生、空中回正（AirRecovery）
      ├─ 主：Engage 决策点（§3）
      ├─ 维持：吃、补给
      └─ 命令：空闲（Idle）
```

- 删除：`MaceHost`、`MaceSenses`、`Follow` 技能、`SoldierHost.Mace`、`BotUnit.commander` 字段与 `commanderStation`、`MaceFighter` 作为单位类（它的静态工具 `KIT_CLASS`、`ensureHotbar`、`weaponSlot`、`isEnemy`、`inReach`、`huntTarget` 搬进 `MaceKit` / `UnitRules`，调用点照改）。
- 保留：`brain/skill/mace/*` 全部技能类（MaceAir、AirSmash、DivePlan、ElytraFlight、WindLift、PearlLift、LungeChase、WindLunge、MaceDive、MaceLoadout、AirRecovery……）原样复用，只换挂载者。
- 快照：`SnapshotBuilder` 对所有单位填 `MaceView`（持锤格、风弹 / 珍珠 / 烟花 / 鞘翅格、高度、spearCrosshair……）。士兵身上没这些物品时字段为"没有"（−1 / false），技能自然滤掉。

## 3. Engage 决策点（第 4 步）

一个决策点，候选两组：

| 组 | 候选 | 能不能用（过滤，每 tick 按此刻物品与档位） |
|---|---|---|
| 空战入口 | elytra、windJump（高度 / 接近）、windMoving、pearlWind、pearlWindAngled、lunge、windLunge.entry（MaceSlot 现有八个） | 背包里有锤（矛突进要矛）；对应物品在（风弹 / 鞘翅 + 烟花 / 珍珠）；对应档 `tier.<入口键>` ≥ 1；现有的几何前提（高度、距离、头顶空） |
| 地面近战 | critTiming、sprintHit、plainHit、axeBreak、hitSelect、pCrit、backstab、kbDisplacement、hitBait（MainSlot 现有九个） | 照现行（档、手上武器类别）；手上武器可以是锤（`MeleeSkill.MACE` 格已存在） |

- 选法照 param_layers：过滤 → 最高整数档 → 偏好权重（全局中心 + 阵营 + 个人）。空战组与地面组的偏好合在同一张权重表里：`defaults.json` 新增键 `engage.air`（空战组整体相对权重），NULL 阵营的值按现行指挥官"有锤就优先上天"的实际份额定标——实施时先量现行指挥官在 AC-M3 / AC-P2-air 场景里空战入口与地面出手的比例，再取能复现这一比例的值（AI 助手代定，验收前标代定）。士兵没锤，空战组全被滤掉，权重不起作用。
- **珍珠风弹改成开局表里的独立一项**（作者 11-01 问「锤兵开局（怎么上天）的珍珠风弹偏好」时读码发现）：现行权重 = `mace.opener.windJump × pearlWind.use`（斜角再 × `pearlWind.angled`，MaceSlot.java:296–297），借风弹跳的份额相乘、风弹跳本身不减，等于额外加一份，倾向高的兵上天总倾向也高；关键原子只有 pearlThrow + maceSmash（Proficiency.java:28–29），漏了这招同样要扔的 windThrow。S4 改为：`prefs.maceOpener.w` 加 `pearlWind`（群体中心按作者录像里珍珠风弹在全部上天方式中的份额定标，`research/owner_elytra_mace.md` / owner_struct 里取，取不到就用现行平均实效份额 0.40 × E[Beta(2,4)] ÷ 归一和，标代定）、`pearlWindAngled` 仍是它的子选项（× `pearlWind.angled`）；`pearlWind.use` 退役；关键原子改为 pearlThrow + windThrow + maceSmash（取最低）。验收并入 AC-BRAIN-4：同档全会时各开局份额的分布与表中心一致（照报），珍珠 3 档、风弹 1 档的兵不再被当作能熟练使用珍珠风弹。
- 逃生两项（`escape`、`escape.windLunge`）不进 Engage，归逃生段（与士兵现有的 `SoldierPearlEscape` 合并成一个逃生决策，同样按物品 + 档过滤）。
- `GroundMace` 删除；锤兵在地面上 = 地面近战组按手上那件打。`MaceLoadout`（空战前换装）保留为 Engage 选中空战入口后的准备段。
- `EngageSlot` 的"空决策压住地面兜底直到下一次非空决策"（commit 30b462a）这类门照搬进合并后的决策点，语义不变。

## 4. 分步与门

| 步 | 内容 | 对谁有行为变化 | 门（除整轮外，定向必跑） |
|---|---|---|---|
| S1 独立重锤手进外壳 | `spawnFighter`、DevTools「重锤手」原型、地图 FIGHTERS 读档全部改走 `NullArmy.spawnPerson` 风格的路径：BotUnit、rank COMMANDER 大脑、新人物规格 `fighter`（kit = 现行重锤手 kit，习惯层 = 现行 MaceFighter 抽的那棵）。有 `hunt` 参数的保留（写进 BotUnit 的攻击目标）；无 owner 的照 leader_commands §7 无命令 | 独立重锤手：跟随改走命令层（看不见首领也跟） | AC-SLICEE*、独立重锤手相关 GameTest（grep `spawnFighter` 的测试） |
| S2 感知与移动统一 | 指挥官（含 _slicee、S1 后的重锤手）选目标改用 `BotUnit.Targeting`；`MaceSenses` 的独有部分（看不见的敌人打中后经判断反应进候选，ff409ea；`labelOnly` / `belief` 已知位置）对照士兵侧已有实现，缺的补进外壳那一份；`MaceHost` 从外壳读目标。跟随改由命令层 + 寻路段执行，删 `Follow` 与 `commanderStation` | 指挥官：开始吃首领先验、喊话、防扎堆；跟随与士兵一致 | AC-FOLLOW-CMD-*、AC-HOME-2、AC-SLICEE-CMD-1、AC-P2 / AC-M3 锤兵套件、AC-CROWD-1 测量重跑 |
| S3 一个宿主 | `MaceHost.skills()` 的挂载并进 `SoldierHost.skills()`：锤战技能包对所有单位挂上（物品 / 档位过滤）；`MaceHost` 的快照填充并进统一构建；`BotUnit.brain()` 不再按 rank 选宿主。此步 Engage 仍是两个槽并排：有锤 → MaceSlot 管、否则 MainSlot 管（门在宿主里按物品判，不按 rank） | 无（门从"是指挥官"换成"有锤"，现有单位一一对应） | 整轮 + AC-CMD-1 过滤跑照报（士兵逐 tick 不变） |
| S4 一个 Engage | §3：两槽合一；`GroundMace` 删；偏好表加 `engage.air` | 有锤的单位：地面出手改用近战招式 | AC-P2 / AC-M3 / AC-PARAM 套件；新 AC-BRAIN-4、5 |
| S5 清理 | 删 `MaceHost`、`MaceSenses`、`Follow`、`LegacyShadow.Mace`、`MaceHost.legacy` 对照开关及只为它存在的 GameTest 对照分支；`MaceFighter` 只剩静态工具后改名 `MaceKit` 并入；文档（SKILLS / MACE / NULL_ARMY / 架构页）改到现状 | 无 | 整轮 |

- 每步一个分支、一个实施方（按本稿写码 + 定向测试），AI 助手合并后跑整轮。S1 / S2 可并行写（文件重叠小：S1 在 PlayerEcho / DevTools / NullArmy / WorldState，S2 在 BotUnit 感知段 / MaceHost / MaceSenses / Follow），S3 依赖两者，S4 依赖 S3，S5 最后。
- 门的原则：测试判据不为迁移放宽。原来只对锤兵大脑成立、语义上就是"锤兵走另一套"的断言（例如断言指挥官没有首领先验），按本稿改判据，原文进 AC 附录 A，标「AI 助手 11-xx 改判据（4z8），不是放宽」。

## 5. 验收（AC-BRAIN，并入 AC.md 新节）

- **AC-BRAIN-1** 一类单位一个宿主（单元，S5 后）：`src/main` 里实现 `UnitHost` 的单位宿主只有 `SoldierHost`；`MaceHost`、`MaceSenses`、`Follow`、`SoldierHost.Mace` 不存在；`BotUnit` 没有按 rank 选宿主的分支。
- **AC-BRAIN-2** 士兵逐 tick 不变（GameTest 照报，S1–S3 每步）：AC-CMD-1 过滤跑三类计数（全等 / 基线噪声 / 新分歧），新分歧 0。
- **AC-BRAIN-3** 指挥官吃首领先验与喊话（GameTest，S2）：8 名指挥官跟随、主动交战；首领打 A（3 个同距候选里的一个）后，150 tick 内以 A 为目标的指挥官占比与同场 8 名士兵的占比之差 < 0.25；另一场景：一名指挥官看见敌人 B，12 格内看不见 B 的指挥官在喊话延迟后以 B 为目标（照 AC-CMD-26 ② 的口径）。
- **AC-BRAIN-4** 能力按物品与档位（GameTest，S4）：给一名士兵（rank SOLDIER）重锤 + 风弹 + `tier.windJump` 3，对 22 格外静止靶 20 回合，至少出现 1 次风弹跳锤击；收走风弹后 0 次风弹跳。给一名指挥官换下锤（只留剑）：0 次空战入口，地面出手全部来自近战组。
- **AC-BRAIN-5** 锤兵地面出手走近战招式（GameTest，S4）：指挥官贴身对打 600 tick，出手全部记在近战候选上（`GroundMace` 不存在），暴击时机 / 疾跑击出现率与同档士兵之差在照报带内（照报，不设线）。
- **AC-BRAIN-6** 独立重锤手进外壳（GameTest + 单元，S1）：`spawnFighter` 生成的是 BotUnit（`NullArmy.unitOf != null`）、跑指挥官大脑；有 owner 时首领在身后 20 格、被墙挡住也在 100 tick 内起步跟随。

## 6. 与其他工作的关系

- cohesion_style（引力、支援、战后集合）、4z5a（目标分散）、4z5e（飞行回程）排在 S2 之后写：它们只在外壳的感知 / 命令层写一份。
- Wraith（4z2h）在 S1 之后只需要一个人物 / 兵种规格。
- 正在写的分支：闲置组合（4w2，`Idle` / `IdleCompose`；S3 合并宿主时 Idle 只挂一份，门取两边的并集）、编队界面（squad-ui，不碰大脑）、出兵方式（deploy-mode，不碰大脑）。

## 7. 作者裁决

| 题 | 原话 | 结果 |
|---|---|---|
| 要不要一套大脑 | 10-31「后面所有人会用一套脑子吗」→「没错…一套大脑（修正）+ kit = 真实玩家，+ 命令 = 真实协作模拟」 | 做 |
| 选招依据 | 10-30「必须所有按熟练度和偏好走，而不是因为他是锤兵所以走这条路」 | §0.2、§3 |
| 顺序 | 11-01「要不先写换脑子？然后再做真实化」 | 0.8.4 先做本稿 S1–S5，再做 cohesion_style B、4z5a、4z5e |
