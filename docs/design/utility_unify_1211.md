# UTIL1211 — 所有行为统一成效用函数

作者 12-11：「可以考虑把所有行为都统一成效用函数。。。」（接 CART1211 的两层规则：期望值（物理）× 偏好（口味），此外不加乘子）。

## 盘点（12-11 只读盘点，约 60 处不走统一效用的选择点）

单位：EV = 期望伤害；ticks；adhoc = 手调权重 / 乘子；gate = 硬门；prio = 固定次序 / 分层；coin = 习惯抽签。

| 区 | 主要选择点 | 现行单位 |
|---|---|---|
| 进攻层 | CandidateSets 只抽最低可行层；StyleDecl 情境乘子（击退 ×2 残血、暴击 ×2、弓弩 ×0.5、锤 ×1.5）；MeleeFamily / CrossbowStyle 持选距离门；TntCart / Trident 适配度强制值；CrossbowPlan if 链 | prio + adhoc + gate |
| 地面近战 | MainSlot → Selector 技巧选择（pref × comboUse × commitment × 失手）；ChaseUtility 另一套 argmax；各技巧距离门 | adhoc + 另一套 U |
| 重锤内层 | EngageSlot.byDistance 分 GROUND/PURSUE；decide：opener 习惯权重 × engage.air × OpenRisk × STRUCK 2 × PUNISH 20，TierPick 最高档；MaceAir 距离带；AirStrike 各种抽签 | adhoc + tier prio + gate |
| 需要 | NeedLayer：urgency = 底 + 标签权重和；argmax + 切换余量 | adhoc 加分 |
| 防御 / 脱身 | 脱身分层；AirEscapeUtility 手调线性分；WebEscape；MaceDefence；BlastDefence if 链；TotemDemand 血线门；ComboBreak 连击门 | prio + adhoc + gate |
| 续航 | Sustain HEAL > BUFF > FEED；BuffSplash 枚举次序；MendRepair 距离门 | prio + gate |
| 移动 | RouteScorer U = −T − R − keep（已是效用，单位 tick 当量） | ticks |

## 统一货币

战斗内各选择换成同一货币：窗口 H = 40 tick 内的期望血量差 = 我打出的期望伤害 − 我挨的期望伤害（含免掉的伤害，如缓降箭免一次重锤爆发、举盾免一次砍）。移动用 tick 当量，经「晚到 t tick = 少打 t 段伤害」换成同一货币（CART1211 的 e^(−t/H) 与 routeEta 已是这座桥）。

## 次序

1. 进攻层：撤 StyleDecl 情境乘子，搬进各招期望伤害（残血 → 挨打期望加大；举盾 → 命中率）。
2. ~~重锤内层拆进进攻层~~：作废。作者 12-11「锤内层按熟练度偏好就行了吧」，MACE1211 已照做（内层 = 熟练度最高档 × 偏好）。
3. 防御 / 脱身、续航、需要：改为「免掉的期望伤害 − 代价」。

每步 L1 + 对应 GameTest + 混战对照，单独提交。

## 第 1 步（进攻层情境乘子）

- StyleDecl 弓 / 弩的「近处有人 / 对手举盾 / 自己在空中各 × 0.5」撤掉：举盾已在命中率（× 0.35 / 0.40），近处有人已在暴露（openKeep / openRisk），重复计了一次；在空中搬进期望伤害（命中率 × AIR_AIM 0.5）。
- 锤「在空中 × 1.5」撤掉：engageDamage 在空中已按满爆发 34 计。
- 击退 / 暴击的 LEAN（作者 11-06 傍晚两条局面偏向）留着：只改两者之间的比例，是作者定的口味。
- 等龙 0.1 与 DRAGON 兜底层留到需要层一起改。

## 第 3 步（需要层：打 / 回血 / 避险按期望血量差排，12-12）

作者 12-12 看了说明后：「这个想法很好诶」。

- NeedValue.fill（skill/style，Brain 在情境层之后每 tick 写 Snapshot.needValue）：窗口 H = 40 内
  - 打 = 我打出的（进攻层 meleeDamage / chaseDamage，过目标看得见的护甲）×（1 − 0.5 × 死亡概率）− 挨的 − 40 × 死亡概率
  - 回血 = 窗口内到手的（吃 32 tick 后的吸收 + 余下 tick 的再生 0.04/tick，HealingFood.windowGain）− 挨的 − 40 × 死亡概率（血量含到手的）；身上没有划算的回血物不估值（修甲类 HEAL 照标签分）
  - 避险 = −逃时挨的（近战每人至多再挨 1 下、弩 × 0.35）− 40 × 死亡概率
  - 挨的 = 看得见的敌人逐个：武器类别一下的伤害（剑 7 / 斧 9 / 矛 5 / 锤 6 / 三叉戟 9 / 弩 9 / 空手 2，过我的护甲）× 窗口内出手次数（看到的挥手节奏，没看到按 12.5；离得远扣掉跑近的 tick；背对我 × 0.6）
  - 死亡概率 = S 形（挨的 − 有效血量，宽 2）；死的代价 40 生命点
- NeedLayer.rank：参选的战斗需要（有估值；致死下落撑起的避险除外）≥ 2 个时，估值最高的拿三者标签分的最高值，其余按差值 / 20 往下排。与补给 / 命令 / 闲置之间的先后仍按标签分（那几个没有血量口径）
- 已知粗处：弓看不出（ItemCaps.weaponClass 不分弓，按空手算）；锤的空中爆发不在「挨的」里（由防锤反射管）；全部数值待大混战校准
- 单测：NeedValueTest、NeedRankTest；BrainSelectTest / AirSmashReflexMountTest 的夹具敌人改成拿剑朝着我（原来空手背对，新口径下吃 / 打都合理，测的是承诺与挂载机制）

### 副手：盾 / 图腾按效用选，offhand.default 是使用代价（UESC1216，12-16）

作者 12-16 问：「副手习惯不是统一成效用了吗」。当时 `OffhandHome.wanted` 只在「交战、目标 ≤ 8 格、盾和图腾都在身上」时比效用，其余情况按出兵抽到的 `offhand.default` 定；锤兵、穿鞘翅、空战技能进行中、高爆发暴露 ≥ 0.45 时直接图腾。本节取代这两段，改成和上面同一条规则（`OffhandHome.java` `wanted` / `values`）：

1. 首领图腾、弩的星烟花、雨天激流戟三条在前面，不变（按能力、按在用的武器，不是口味）。
2. 盾和图腾只有一件时用那件，都没有时盾，同以前。
3. 两件都在时各报窗口 H 内的期望血量差：图腾 = DEATH × 这一窗口的致死概率 `NeedValue.death(incoming, 血量 + 吸收)`，高爆发暴露 `BurstThreat.openRisk` ≥ 0.45 时致死概率不低于暴露风险（沿用原阈值）；盾 = 0.5 × incoming，破盾冷却中为 0。锤兵、穿鞘翅、空战技能进行中副手的盾举不起来（盾走主手 `MainHandShield`），盾这一项不可行。
4. `offhand.default` 转成偏好：习惯那件偏好 1，另一件 0；mixed = 目标在 `offhand.mixedEngage`（8 格）内要盾，否则要图腾。参考值 1，代价同第 2 条：另一件扣满 prefCost。
5. 另一件扣完代价后仍比习惯那件高出 tieBand 以上（原始效用领先 prefCost + tieBand = 2.5 生命点以上）才换，否则按习惯。两件里只有一件是习惯的，不抽签。

12-10 作者「null 统一为 80% 副手图腾偏好」（`factions/null.json` offhand.default：totem 0.8 / shield 0.1 / mixed 0.1）：保留为偏好，作者原话就是「偏好」。null 阵营八成 Bot 习惯图腾，平时、以及交战中盾的预期减伤没比图腾防死高出 2.5 生命点时副手放图腾；被几个人近身围打、血量又健康时换盾。所以「八成 Bot 副手图腾」从整局恒定变成默认状态；原来交战 8 格内严格比效用的那段，现在要多领先 2.5 生命点才离开习惯，比以前更粘习惯。

`maceDef.mainTotemUse`（防锤时主手图腾的每兵概率）：`DefenceDraw` 原来对 offhand.default = totem 的 Bot 写 0，假定副手已有图腾。副手现在随效用换，这个假定不成立；`MaceDefence` 用它时已经看副手实际放的是不是图腾（`MaceDefence.java:477`），所以删掉出兵时的改写，每兵保留抽到的值（AC-MDEF-10 ② 改为全体 P(0) ∈ [0.27, 0.33]）。

没做：副手换件没有滞回，两件的效用差在 2.5 生命点附近来回时会反复按 F；换件本身有动作延迟（`OffhandSwap`），没测实际抖动频率。

待做：作者不在时大混战新旧对照（胜率、死亡数、被围时站着吃的次数），过了再装机

## 第 3 步之二（防锤：不理 / 应对同口径 + 人多认得慢，12-12）

作者 12-12：「防锤是不是其实也可以用同一套系统，比如一群士兵面对一个敌人肯定更容易举盾，但是面对一群可能注意不过来」。

- 不理 / 应对：skills/maceDefence.json 的 ignoreFrac（档 2 0.10、档 3 0.35）删掉，改为挨这一下（Ê + 40 × 致死概率，Ê 乘致死边际 margin）≤ 应对那几 tick（ETA + SHIELD_AFTER）少打出的伤害（NeedValue.dealt / H）才不理。档 1 不推演、没有 Ê，照旧不会不理。举盾与侧闪之间的「先筛受伤最小 + 1 HP 再按习惯抽」不变（两者占用的 tick 同按 ETA 计，代价相同）
- 人多认得慢（真人约束，不调）：MaceDefence.search = 屏幕上看得见的别的敌人数 × 0.5 tick（视觉搜索每项约 25 ms 的量级），加在 r_judge 上；之后与 TNT / 破盾共用 AttentionQueue（键 mace），后来的事依次排
- 没做：锤手在屏幕外（头顶）不算看见——单独收紧会让从正上方来的俯冲几乎全看不见、防锤整体失效；真人靠「听到起飞 / 看到起跳就抬头盯住」补，先要有这个行为（待做，接在感知漏洞清单）

## 第 3 步之三 / 之四（脱身、续航、喷溅同口径，12-12）

作者 12-12：「脱身不也是移动层吗？为啥没统一？还有续航喷溅这些也很容易吧」；地面近战微操不做（作者说不清克制关系）。

- 脱身手段（风弹、鞘翅、蛛网、珍珠、疾跑击退、走开、打一下再走）不再分 fallback 层，同层按 selectionFactor 抽：避险下 = NeedValue.escape（−每 tick 挨的 × 暴露 tick − 用掉的物品 − 40 × 致死概率），回血下 = gapThenEat（拉开后在剩余窗口内吃回的 − 暴露期挨的 − 物品 + 苹果）。暴露 tick：风弹 4、鞘翅 8、蛛网 6、疾跑击退 12、珍珠 20、走开 20（EscapeSlot 常量）。原来风弹 / 冲刺的 COMBOED ×2 删掉（被连击时挨得多，已在暴露代价里）
- 补给下照旧：RetreatGap 补给 fallback 2（排在补货、珍珠之后），GapTechnique 补给 selectionFactor 1——补给没有血量口径
- 站着吃：Sustain 回血不再要空档（gap()），可行就参选，selectionFactor = eatHere（窗口内吃回的 − 32 tick 站着挨的 − 苹果）；对手贴脸时自然比「拉开再吃」低。金苹果 / 普通食物二选一按 HealingFood.foodUtility
- 喷溅治疗：BuffSplash 的 HEAL_FIRST 100 / HEAL_LATER 0.1 删掉，只回血那瓶按 splashHeal（8 点、4 tick、药水成本）参选
- 没接：AirEscapeUtility（空中机动控制器，连续量不是候选选择）、MendRepair（修甲没有血量口径）、TNT 防御、破连击、地面近战微操
- 单测改动：SustainGoldenTest 的旧路径参照去掉空档门，并写明「放下这一口的 tick 不开新的一口」（旧代码靠空档门挡）；SustainTest 空档测试改成「被选中贴脸也吃」；MaceAirEscapeTest / HitGapTest 的分层断言改成同层
- 待做：同第 3 步，作者不在时大混战新旧对照后再装机

## 第 3 步之五 / 之六（12-12 夜混战后修：胜负项 + 标签分保留）

六人物混战（boss_ffa，种子 1210，各 1 局）新旧对照，新版 bab8b017f 出手 −29%、伤害 −32%、进食 −61%，标签要避险的时刻 2286 次里只避了 62 次：

- 3e：NeedValue.lose（一直打下去我先倒的概率 = 对手撑的 / (我撑的 + 对手撑的)，按窗口掉血速度；对手血量看不见按 20）。打 / 吃完接着打 = 窗口内期望血量差 − 40 × 窗口内致死 + 40 × (1 − 致死) × (1 − 2·lose)；避险离开这场，胜负项记 0
- 3f：NeedLayer.rank 不再按估值整个重排，改为各自标签分减「比最优估值差多少」/ 20。标签管的威胁（TNT、水晶、俯冲锤手、弓、被围）估值看不到
- 混战结果（util3f_new 对现装 util3_old）：出手 3693 / 3933、命中 5206 / 5386、伤害 69269 / 79710、进食 tick 36737 / 40401；回血需要 4.5% / 5.7%
- 仍未好：避险 0.0% / 1.6%（标签要避险时多改成回血：1058 次回血、45 次避险），对手近身时进食 6832 / 4119 tick——站着吃偏多。待修：避险的估值缺「离开后的续航」，回血的胜负项偏乐观

## 第 3 步之七（12-12 白天：3g、回血滞回、进食不当场放下、兜底按实测）

- **3g**：避险原来的胜负项恒为 0、回血带胜负项，标签该避险的时刻 1058 次回血 / 45 次避险。改为拉开、吃回 gain 之后回不回来打由自己定：胜负项取 max(0, ·)，不回来记 0。
- **HEALHYST1212**：作者「一旦开始回血都是尽量回满为止，回血前一般是被压到某个血线」。`windowGain` 把再生截在 H = 40 tick 内，吃完第一口后 HEAL 估值掉到不划算、立刻回去打。改为：没在回血时按窗口 H 内到手的算（要被压到一口在窗口里就划算才开吃）；已在回血时这一段按这一口全部到手算，回满或回不动（healPays 不过）才停。进入用窗口值、继续用整口值，滞回由此而来。单测 `NeedValueTest.healingKeepsHealingWhileFightingDoesNotStartAtTheSameHealth`。
- **EATSTOP1212**：作者「吃可以在敌人旁边吃（如果敌人少），也可以位移后吃」「先理清原本的架构」。进食分两类：
  - 回血吃：需要层按期望血量差在「原地吃（eatHere，含吃的 32 tick 里挨的）/ 拉开再吃（GapTechnique 的 gapThenEat）/ 喷治疗」间选，Sustain 执行；吃到一半停不停由需要层的承诺锁（commit.eat × 进度，进打断线后 FINISH_LOCK）与 Brain 的 suspend 决定。
  - 维持吃：解饿（feedGate）、补吸收（topUpGate），不在估值口径里，靠门控。
  - 问题：11-05 的 Eat 距离打断（对手在 `eatInterrupt.dist` 内且剩余 > 打断线就放下）对回血吃与需要层判同一件事（C4），结论相反。util3k–m 每局 2300–4200 次「开吃 1 tick 即放下」（util3_old 16 次）。
  - 改法：回血吃停不停只归需要层；距离打断只对解饿 / 补吸收生效。中途试过的「贴身不准开吃」（违反 C1 与作者原话）和「开吃时已贴身就不放下」（症状处收窄）都已撤掉。
- **USEDONE1212**：满血、吸收满还一口接一口吃金苹果（util3l / util3o 每局约 3000 tick，最多一兵 61 口）。util3o 加开吃日志后，满血吸收满时 Sustain 一次也没开吃：是同一个 Eat 一口接一口。原因：吃完那一 tick 的快照拍在吃完之前，Eat 照交「按住右键」；输入层按住时手已空，原版当新按下开下一口；下一 tick 快照又是「在吃同一件」，UseAtom 只在看到停用时才看 `ate`，于是永远判不出吃完，直到需要层放下。改为 UseAtom 以 `ate`（本 tick 吃完的统计）判吃完，不要求先看到停用；吃完由 Sustain / 需要层重新决定下一口，不吃就松右键（原版刚开的那口没吃完，不耗苹果）。
- **CALIB1212（兜底按实测）**：作者「可以保留兜底，但是你要根据实战看出比如在三格外大概一整套要多久」「所有技能都可以参考」。规则：兜底 = 实测成功最长用时 × 2（tntCart 另按每兵 timing 缩放、加弩装填）。数据 util3i–m 五局，近战以本兵第一下命中（events A）为成功：

  | 技能 | 原时限 | 成功 n | 成功用时 p90 / 最长 | 新兜底 |
  |---|---|---|---|---|
  | tntCart（开始出车到炸，墙钟） | 无（CARTLOCK1212 删了 102） | 25 | 52 / 156 | 312 × timing + 装填（初版 85 口径错，见 pvp_riptide_mace_cart） |
  | tradeHit | giveUp 4 | 575 | 3 / 4（顶满，被截断） | 8，复量后再定 |
  | gap:hit 出手段 | 30 | 56 | 13 / 23 | 46 |
  | pCrit | 30 | 257 | 10 / 16 | 不动（约 2 倍） |
  | hitBait | 40 | 302 | 9 / 26 | 不动 |
  | backstab | 40 | 177 | 4 / 11 | 不动（偏松不碍事） |

  飞行 / 锤类的时限多为代码字面量、且没有「命中」这样的成功标记，逐个定义成功后再量。`pursue.giveUpTicks` 读入但无人使用。

## C5 收口：需要层不读背包（NEEDC5，设计，未动代码）

12-24 定：估值可以看背包，标签不行（作者「按你的想法推进」）。下面第 1–2 步作废；第 3 步的 `buffLow`、`supplyDue` 保留：身上有药而药效快没了 = 补给到期，按裁定①是自身状态，可以是情境；作者 12-06 也要求「增加药水要没了拉开距离的权重」。去掉「身上有药」会让没药的兵一直以为该补药。

全项目约束审计（约束审查记录 §C5）：`NeedValue.fill`（Brain.java:500 → NeedLayer.rank）读背包——HEAL 有没有值看 `HealingFood.healPays`，数值用 `windowGain / healGain`（哪种金苹果、几个、物品价）；FIGHT / AVOID / HEAL 的胜负项都用 `dealt`，里面是背包里最好的近战（`s.inv.bestMeleeDmg`）。C5：需要层只看局面，道具作为手段只进技能可行性。

改法（数值不变，只改从哪来）：

1. `Feasibility` 多一问 `best(Need n)`：这个需要的挂载候选里，此刻能做的最好一种的期望血量差（没有能做的 = NaN）。Brain 实现：遍历服务 n 的挂载，调各自已有的估值——HEAL：Sustain 原地吃 `NeedValue.eatHere`、GapTechnique 系 `gapThenEat`、BuffSplash `splashHeal`；FIGHT：进攻层最好招式的 `AttackUtility` 期望伤害。这些估值今天已经在各自的 selectionFactor 里算，挪成可查询，不新写公式。
2. `NeedValue.fill` 改为只收局面量（incoming、fleeing、ehp、death、lose）和 `best(n)` 给的数：HEAL = best(HEAL) 的到手量代进现有式子，没有为 NaN；`dealt` 换成 best(FIGHT)。`HealingFood`、`s.inv` 从 NeedValue 消失。
3. 守卫：ArchitectureGuardTest 加一条「brain/core/NeedLayer、brain/skill/style/NeedValue、Situations 不引用 s.inv / HealingFood / ItemValue」（Situations 的 buffLow、supplyDue 续隐身项一并挪：身上有药 → 补给技能的可行性）。
4. 验收：L1；混战同种子对照 util3p（HEAL 份额、满血连吃、残血回血份额不变或更好）。

复核（同日）：NeedValue 在技能层（brain/skill/style），NeedLayer 本身只读 s.needValue，不读背包。1–2 步只换数据走的路，道具照样影响需要排序——只满足 C5 字面。实质是 C5（11-05「需要层只看局面」）与 UTIL1211（12-11 作者「可以，按这个改」，按各做法期望血量差排序，回血值取决于手上是普通还是附魔金苹果）的取舍，交作者定；1–2 步暂缓。第 3 步里情境层那两项（buffLow 要求身上有药、supplyDue 续隐身项）不涉及 UTIL1211，照 C5 改：缺 buff 是情境，有没有药归补给技能可行性。


## 近似平手：偏好是使用代价（UESC1216，12-16）

作者 12-16：「其实有好多个人习惯都应该改成效用函数」。原则：选项之间结果不同时，按真人会估的效用选；习惯只在近似平手里挑。对应 12-16 习惯盘点的 A4（防连击脱身）、A5（需要层候选集）与死数据一节。本节取代的口径（协调者 12-16 定，作者可否决）：

- 本文件开头「接 CART1211 的两层规则：期望值 × 偏好」与第 3 步之三「同层按 selectionFactor 抽」，在避险、回血两个需要里作废。打（FIGHT）不在本节范围，仍按 CART1211「两层」一行的「期望伤害^2.5 × 偏好」抽，原因见下面「打为什么没改」。

规则（`CandidateSets.choose`，`CandidateSets.byValue` = 避险 / 回血；防连击脱身 `EscapeSlot.comboPick` 同一条，候选 = 士兵珍珠与此刻做得了的风弹珍珠 / 风弹长矛，不看当前需要，被连打时需要多半还是打）：

1. 每个候选报期望血量差 `Skill.value`（窗口 H = 40 tick，生命点；拉开类 = `Displacement.value`，原地吃 = `NeedValue.eatHere`，喷治疗 = `NeedValue.splashHeal`，锤兵空中逃生 = `NeedValue.escape / gapThenEat`）。估值按这一次实际会执行的动作、身上实际有的物品算：拉开再回血只算身上真有的金苹果或治疗药（都有取较好的，都没有只剩拉开的代价）；风弹珍珠起不了跳（没风弹、头顶不够、不在地上）时按只扔珍珠估，起得了跳且珍珠接得上时风弹与珍珠两件都算耗材。NaN = 没有血量口径（脱网 `WebEscape`、修甲 `MendRepair`），算平手成员。
2. 偏好 → 使用代价（作者 12-16 对蜘蛛网偏好 80%：「改成给网加一点使用代价。也就是偏好低的不太喜欢用」；协调者定为通用规则，不给网开特例）：U' = U − prefCost × max(0, 1 − p / p̂)。p = 这名 Bot 对这个做法的偏好（`Skill.preference`，如珍珠 = `escapePearl.use` × (1 − 直飞份额)，网 = `webPlay.use` × `webPlay.gap`）；p̂ = 同一个偏好公式在人群分布中心上的值（`data.HabitCentre`：把每个数值习惯换成 defaults.json 里它的分布中心，零膨胀分布取非零部分，Beta 取均值，其余取中位；阵营 / 兵种层改过的分布不看）。偏好不低于参考值的不扣，偏好 0 扣满；p̂ ≤ 0 不扣；NaN 不扣。熟练度（档）与标签系数不进代价，别的做法的偏好也不进（只看自己）。prefCost = `needs.json prefCost` = 1.5 生命点（AI 代定，待作者调；协调者建议上限 1.5–2）。下面各步都用 U'。
3. 最低可行兜底层里，比最优低超过近似平手带的先去掉。带宽 = `needs.json tieBand` = 1 生命点，同 `MaceDefence` 防锤「受伤比最优多 1 以上先去掉、再按习惯抽」的先例（`MaceDefence.java:446-457`）。在跑的那个放宽到 2 倍，期望值在带边上抖时不每拍进出。
4. 剩下的按偏好 × 档 × 标签（`Skill.weight`）抽；这些权重全为 0 时取期望值最高的。`WeightedChoice.nearTie` 是两处共用的实现。
5. 留着在跑的：承诺 > 0 与选择层承诺（`holdsSelection`，如正在吃）照旧不看带宽，新方案领先再多也等它做完，这是有意保留的例外。此外同一需要、在跑的还在带内，且份额没塌到抽中时的一半以下、或它本身就是扣完代价后最好的，就留着。新做法进了带内、在跑的份额没塌半就不重抽（平手之间换不换结果一样）；份额塌半但在跑的最好也不换，免得两项在带边上来回切。权重没变不再单独算留着的理由：承诺期间进来的做法把份额压塌的，承诺一过照份额重判。
6. 可行性（R4-7，`CandidateSets.viable`，Brain.infeasible 共用）：进候选集 ∧ 档 > 0 ∧ 标签没关掉 ∧ 可行。偏好不再参与。

零膨胀偏好（`escapePearl.use` 30% 的兵为 0、`webPlay.use` 20% 为 0、`escape.windLunge` 50% 为 0）：偏好既不一票否决，也不只破平手，而是一笔使用代价。偏好 0 的做法要比最好的高出 prefCost + tieBand（2.5 生命点）以上才选；在这之内它权重为 0，输给任何偏好 > 0 的做法。偏好处在人群中心及以上的 Bot 不付代价（例：`webPlay.use` 0.73、`webPlay.gap` 0.5 的 Bot 放网代价约 0）。偏好是参考值的 x 倍（x < 1）时代价 = 1.5 × (1 − x)：x < 1/3 时代价超过带宽，效用相同也筛掉；1/3 以上留在带内按权重抽。`webPlay.use` 那两成偏好 0 的兵由此成为「不太喜欢用网」。

对 12-09「蜘蛛网偏好设为 80%」的覆盖范围：分布（20% 抽到 0）不变，含义变了。打中后放网 `WebPlay` 与锤兵放网 `MaceWeb` 不走需要层候选集，`webPlay.use = 0` 仍不放；避险 / 回血里的拉开放网 `WebGap` 走本节规则，`use = 0` 的兵在网好出代价加带宽以上时会放。12-15「仅档 3 使用」仍有效（档是门）。性能（C2）：以前偏好 0 在可行性前短路，现在这些兵也进 `WebGap.pick`，多出 `WebPlaceProbe` 的方块读取、射线和实体查询；有缓存，本次没有测读数，列入下面的待做。档 0（不会）和标签系数 0（那种局面里不选）仍是门。

修订记录：18ae03582 初版是「偏好只破平手」（无代价）；2667691a9 按作者对网的裁决改为「偏好 → 使用代价」，参考值用同一次选择里各候选权重（偏好 × 档 × 标签）的均值；Fable 审计（N1）指出原地吃、走开权重恒为 1，偏好处在自己分布中位的 Bot 也被扣 0.7–1.0 生命点、档被当成「不喜欢」，与作者「偏好低的不太喜欢用」不符，下一个提交改为各做法对自己习惯分布中心的参考值。

原来偏好 0 的兵在避险 / 回血下怎么表现：候选全为 0 时该需要不可行（R4-7），需要层改选打，兵不会站着不动，但也不会回血 / 脱身。新规则下这名兵会去做期望最好的那个。`BrainSelectTest.aZeroPreferenceOptionStillActsWhenItIsTheOnlyOneButTierZeroDoesNot` 钉住。

站着不动（盘点 §3.1）核对：需要层不会「需要可行、主技能空」（R4-7 同一判据）。真正的空集在锤内层 `EngageSlot.decide`：`TierPick.pickGrouped` 返回 −1 时 `mode = NONE`、不兜底地面近战（`EngageSlot.java:686-690`、`:433`）。那里的权重是 `maceOpener` 份额等锤内层习惯，归 12-11「锤内层按熟练度偏好」裁决，本节不动。

打为什么没改（与作者既有裁决冲突，交作者定）：

- 弓：CART1211 作者 12-11「我并不希望弓获得这么大权重」的落地办法是把 `style.bow` 中位压到 0.3（偏好层）。改成本节规则后偏好最多值 prefCost（1.5 生命点）的代价，弓在期望伤害明显最高时总会被选，作者这句话失效。要保留，需要把它写进弓的期望伤害（例如平地高度系数），这是重新裁的事。
- 矿车：`style.tntCart` 4（smokebomb_）、矿车手偏好 4.5 让矿车在约 14 格内占优（CART1211 量级段），也靠乘法偏好。
- 击退 / 暴击：`meleeFactor` 的 critRate 0.20 / 0.35 让两者期望伤害差约 2 生命点，会把击退流整个筛掉，作者 11-06 的 LEAN ×2 口味随之失效。要改得先让两流共用同一近战期望值。

删掉的死数据（§4.2 核对过没有读取方）：`defaults.json prefs` 的 escape / heal / approach / chase / idle 五张表、四个阵营层（`layers/*.json`）与 `presets.json` 内置打法层的 escape / heal 表、`choiceJitter.prefs` 里这五个名字（每兵 `prefsUnit.<表>.*` 随之不再抽）、偏好页这五组与它们的 lang 键；`habits.pearl`（escapeTarget / engageTarget / arc 三项都没有读取方）与 `choiceJitter.items` 里的 `pearl.escapeTarget`；`descend.order` 与 `descend.draw.weights`（`DescendDraw` 不再抽顺序）。`descend.hesitate`、`descend.only` 有读取方（`Descend.java:425,476`），保留。旧存档与数据包里的这些键（12 个确切习惯键：`pearl.escapeTarget.away` / `.cover` / `.ally`、`pearl.engageTarget`、`pearl.arc`、`descend.order`、`choiceJitter.prefs.1`–`.5`、`choiceJitter.items.3`，以及这五组的偏好键）在 `Styles.Style` 读入时丢掉并记一条 `[save] … 已退役` 警告，其余照读；重存后不再带。别的未知键（包括 `pearl.use` 这类拼错的）照旧报错。已知缺口：`choiceJitter.items.2` 旧值是 `pearl.escapeTarget`、现在这个下标是 `maceDef.response`，旧存档覆盖过它的会静默生效，面板是否曾暴露这些位置键未核。

待做：作者不在时大混战新旧对照（避险 / 回血份额、偏好 0 的兵的脱身次数、站着吃的次数、`WebGap.pick` 新增的每 tick 开销），过了再装机。

防连击（12-20 落到新基线时核对）：申请待接与借用的那一段由逃生挂载以 `Continuation.REFLEX` 续做，需要还是打时 Brain 照样放行，所以风弹候选在打的需要下也会参选。正被连打来不及翻背包，风弹或长矛只在背包主区的那招不参选（`comboPick` 的 moveItem 判据，同 `comboRequest` 要求珍珠在快捷栏）。

等级 0（完全体）不付使用代价：`escapePearl.use`、`escape.windLunge` 和重锤类偏好一样在 `Perfect.NEUTRAL` 里。

## 残血怯战与回头击退 LOWHP1223（2026-12-23）

作者 12-23：「推进 pot pvp / 剑斗时低血量怯战问题」「还有逃跑后回首打击退反应较慢瞄准较差」。

改前（hum8，MCTiers pot 套 6 对、sword 套 4 对，档 2 / 3，一局 60 秒）：

- sword 套没有回血物，残血照打（6 血以下打 89%，其余是对手死后的闲置）。
- pot 套 10 血以下 98% 的 tick 需求是回血，其中 37% 没有主技能在做事，挥手比满血时少四成。一次回血中位 14 tick。
- 119 瓶治疗里 45 次被记成「没见效」。扔完换去打，技能不再被叫、停在等加血；下次残血时拿更低的血量判上一瓶失败，脚下这一格 60 tick 内不再扔。
- 估「一直打下去谁先倒」时对手恒按 20 血，自己一残血就必输。
- 只有治疗药时回血没有估值，不参加按期望血量差的比较。
- 回头击退瞄的是延迟画面里的眼睛，不外推；没对准时按着前进贴到 1.5 格，偏差从 6° 涨到 50°。触及内蓄满 2665 tick，1979 tick 准星不在人身上（全部旧局合计）。

改动：

| 改动 | 代码 |
|---|---|
| 没被叫时不判上一瓶的结果 | `BuffSplash.step` |
| 药在路上时回血不可行，回去打 | `BuffSplash.healInFlight`、`GapTechnique.feasible` |
| 起跳、被击飞后的下落中也扔（落差 1.5 格内） | `BuffSplash.blocker` |
| 治疗药进回血估值，耗时按实测 10 tick，扔完剩下的窗口算接着打 | `NeedValue.fill` |
| 为回血先拉开，要扣跑出去再跑回来少打的伤害 | `NeedValue.gapThenEat` |
| 对手剩余血量用 `StyleDrift` 的估计，加「看见低头扔药 = 回 8」；没线索时仍按 20 | `StyleDrift.foeEhp` |
| 回头击退、打一下再吃与正常近战共用一份瞄准；没对准时贴到 1.5 格不再往里冲 | `SprintKnockbackGap.look / aimed` |

估计只用看得见的线索，不读对手真实血量。12-07 关掉的打法漂移（`drift.kOn` = 0）没有打开，只借它的血量估计。
架构复查（hum11，作者 12-23「推进架构准则检查。对你今天做的所有任务」「并修复」）：

- 近敌的危险只算一次。`needs.json` 的 `valued` 列出估值已经算过的标签（现在只有 `enemyNear`），参选的打、回血、避险都有估值时 `NeedLayer.rank` 不给避险加它的分。有一个没估值就照加，因为那一个只有标签分可比。身上没有回血物的残血兵属于后一种，和以前一样。加它的理由（11-05）是残血时珍珠拉开起不来，现在拉开的做法也服务回血，按期望血量差比。
- 回血估值的部件只写一份：忙的时候挨多少 `during`、窗口剩下的时间接着打多少 `rest`、窗口之后的胜负 `stand`。需要层和选做法都用它们。
- 两边的总分仍不同。需要层要和打、避险比，带窗口之后的胜负；选做法只在回血内部比，不带。带上会让占下风的兵又偏向先拉开，治疗药那一条就白改了。
- 「跑出去再跑回来少打的伤害」对金苹果和治疗药同样算。
- C5：估值看背包（吃得到什么、一下打多少）仍在。12-11 作者同意按期望血量差排，和 11-05「需要层只看局面」字面冲突。12-24 定为允许，C5 已改写；标签仍不许看。

离线比过带回血物的 54 个局面（1 / 2 / 4 个剑手，2.5 / 5 格，3 / 5 / 7.5 血，金苹果、吃到一半、治疗药）：原来避险的 19 个里 14 个变成回血，拉开由回血的做法选；另 5 个（没在吃、被两人贴身或四人围）仍避险。没开局验证。

对局结果（hum9，每局 60 秒，档 2 / 3，自对战）：

| | 改前 | 改后 |
|---|---|---|
| pot：一次回血（中位） | 14 tick | 8 tick |
| pot：要回血到加上血（中位） | 13 tick | 11 tick |
| pot：回血时没事可做 | 534 tick | 150 tick |
| pot：误记「没见效」 | 45 | 0 |
| pot：6–10 血时背对对手 | 4% | 1% |
| pot：每 1000 tick 掉血 | 70.4 | 70.5 |
| 回头击退：出了手 / 打中 | 21 / 18（46 段） | 12 / 8（18 段） |
| 回头击退：背对 60° 以上起步，转到对准 | 6、7、11 tick，另 4 段没对准 | 2、2、2 tick，另 1 段没对准 |

pot 三行取最后一版那一局，对照同脚本的 hum8。回头击退改前取 `cart1223a / b / hum6` 三局矿车单挑，改后取 pot 与士兵互打两局，场景不同，段数少，只能看方向。转到对准是准星进框的时间；三局里 45° 以上的回头击退转身 19 次，中位 5 tick，没有一次 1 tick 转完。
士兵互打（带金苹果、珍珠）6 血以下仍有 31% 避险、58% 回血、11% 打，没有同场景的改前数据。
