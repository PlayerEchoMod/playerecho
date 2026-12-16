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
- 待做：作者不在时大混战新旧对照（胜率、死亡数、被围时站着吃的次数），过了再装机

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

全项目约束审计（约束审查记录 §C5）：`NeedValue.fill`（Brain.java:500 → NeedLayer.rank）读背包——HEAL 有没有值看 `HealingFood.healPays`，数值用 `windowGain / healGain`（哪种金苹果、几个、物品价）；FIGHT / AVOID / HEAL 的胜负项都用 `dealt`，里面是背包里最好的近战（`s.inv.bestMeleeDmg`）。C5：需要层只看局面，道具作为手段只进技能可行性。

改法（数值不变，只改从哪来）：

1. `Feasibility` 多一问 `best(Need n)`：这个需要的挂载候选里，此刻能做的最好一种的期望血量差（没有能做的 = NaN）。Brain 实现：遍历服务 n 的挂载，调各自已有的估值——HEAL：Sustain 原地吃 `NeedValue.eatHere`、GapTechnique 系 `gapThenEat`、BuffSplash `splashHeal`；FIGHT：进攻层最好招式的 `AttackUtility` 期望伤害。这些估值今天已经在各自的 selectionFactor 里算，挪成可查询，不新写公式。
2. `NeedValue.fill` 改为只收局面量（incoming、fleeing、ehp、death、lose）和 `best(n)` 给的数：HEAL = best(HEAL) 的到手量代进现有式子，没有为 NaN；`dealt` 换成 best(FIGHT)。`HealingFood`、`s.inv` 从 NeedValue 消失。
3. 守卫：ArchitectureGuardTest 加一条「brain/core/NeedLayer、brain/skill/style/NeedValue、Situations 不引用 s.inv / HealingFood / ItemValue」（Situations 的 buffLow、supplyDue 续隐身项一并挪：身上有药 → 补给技能的可行性）。
4. 验收：L1；混战同种子对照 util3p（HEAL 份额、满血连吃、残血回血份额不变或更好）。

复核（同日）：NeedValue 在技能层（brain/skill/style），NeedLayer 本身只读 s.needValue，不读背包。1–2 步只换数据走的路，道具照样影响需要排序——只满足 C5 字面。实质是 C5（11-05「需要层只看局面」）与 UTIL1211（12-11 作者「可以，按这个改」，按各做法期望血量差排序，回血值取决于手上是普通还是附魔金苹果）的取舍，交作者定；1–2 步暂缓。第 3 步里情境层那两项（buffLow 要求身上有药、supplyDue 续隐身项）不涉及 UTIL1211，照 C5 改：缺 buff 是情境，有没有药归补给技能可行性。

