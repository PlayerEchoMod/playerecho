# 失足下落：从开始掉就知道落在哪、救法按真的来得及选（fall_rescue）

2026-11-14 夜，分支 `fix/fall`。依据：评审 `坠落恢复记录`（核查方结论：不整体重写 Descend，改三处判据错误，先写端到端用例）、作者录像 2026-11-14T15_22_21（屋顶 y≈195 跟着首领走，78 次 ≥ 30 格的坠落里 12 次摔死，每次死前都朝上扔了珍珠；落地时主手是珍珠 24 次）。

## 1 落点：一次推演，推到落地或世界底部

**原来**：脚下只认一条往下 64 格的射线（DescendProbe.ground、MaceProbe.ground，DROP_SCAN = 64）。超出 64 格 groundY = NaN，失足自救（rescueNeeded 要 groundY 不是 NaN）、落地伤害（fall() 遇 NaN 直接返回，fallDamage 留 0）、TotemSwap 的坠落分支（读 fallDamage = 0）全部失明；130 格的坠落前约 45 tick 什么都不做，珍珠在离落点 55–61 格时才扔。同时每个空中兵每 tick 已经跑一次 VoidPredict 的完整碰撞下落推演，撞到地面时 `return -1`，把落地 tick 和落点扔掉了。

**现在**：`VoidPredict.fall` 返回 `(ticks, isVoid, at)`：同一套无输入空中运动（先位移、再 vy = (vy − 0.08) × 0.98、水平 × 0.91）一直推到落地或脚低于底部。碰到方块分三种：往上撞顶（vy 清零）、只是横着撞墙（竖直单走不碰：撞上的水平分量清零、照样往下掉——原来这里当成落地，贴着平台侧面掉进虚空判不出）、竖直单走也碰 = 落在面上，二分这一步的竖直位移求着地高度。`VoidPredict.ticks` 是它的虚空那一半（老调用照旧）。

`LandingProbe`（每兵一份，DescendProbe 持有，宿主把同一份交给 MaceProbe）：每服务端 tick 最多算一次；推一次之后每 tick 只核"身体还在推演的轨迹上"（`VoidPredict.after` 纯算术，位置差 < 0.02 格、速度差 < 0.01），偏了（按了方向键、挨打、撞到东西）或满 10 tick（方块可能变了）才重推。

- DescendProbe：空中（不在滑翔）的 groundY = 推演着地高度；从脚到着地点再打一条带液体的射线，先碰到液面就落在液面上（推演只查碰撞箱，水没有碰撞）——落进水池的预测伤害为 0。落向虚空仍为 NaN（虚空走 voidFall）。新字段 `landTicks`（还有几次移动着地）、`takeoffY`（最近一次站着的脚高）。站着 / 滑翔中照旧 64 格射线（滑翔归鞘翅那一簇）。
- MaceProbe：64 格射线够不着时用推演的着地高度（落向虚空仍为 NaN，Recovery.expectedDamage 把 NaN 当致命是给虚空的，语义不变）。开关 `-Dplayerecho.maceLanding=false` 回到只有 64 格射线（锤视图归锤 / 鞘翅那一簇，留 A/B）。

开销：落地前每 tick 一次 `isSpaceEmpty`，130 格约 55 次，一次坠落推 1 次 + 每 10 tick 1 次（原来每 tick 一整次）；跳一下（空中约 12 tick）推 1–2 次。GameTest 计数 `BrainSystem.count("landing:sweep")`。

### 落点解法的开销（11-15 实测，GameTest 剖析段 dp:solve，单兵 / 每次坠落）

落点解法 = 24 格圆内约 1800 列的可站高度 + 最多 16 个落点 × 3 条弹道（逐 tick 射线）+ 能落上去的弹道再算落点窗口（每条最多 32 条弹道）。只在有人读时解（见 §2）。

| 场景（每次坠落约 60 tick） | 修前（评审后首次实测） | 现在 |
|---|---|---|
| 天路单兵 | 161 ms，3.9 ms / 探针 tick | 68 ms，1.5 ms / tick（列扫描 24 ms） |
| 天路三兵挤在边上 | 126 ms | 28 ms |
| 天路档 1 | 107 ms | 44 ms |
| 水池（落点是水，不解） | 0.6 ms | 1.0 ms |

改了四处：①列缓存——原来只有整扫时写缓存、空列一往下掉就整列重扫（下落中每 tick 1800 列全重扫）；现在每列记扫过的窗口下沿与高度图的顶，往下掉只补扫新露出来的那一段，结果写回。②弹道只推到飞行时间预算（之后才落到哪儿都晚了），原来推满 200 tick；落点窗口同。③还没接手时（只为回答"珍珠用不用得上"）每 4 tick 解一次。④珍珠扔出去以后（PEARL_WAIT）不解。
剩下的大头是接手后每 tick 的 16 个落点弹道（瞄准跟着解走，虚空那边按每 tick 调过）。300 名兵同时从高处掉下来 ≈ 每兵每 tick 1 ms 量级，那种场面不该发生（一群兵一起被推下去的上游是挤边，评审 Cross-cluster）；没在 300 兵场景量过。

## 2 自救珍珠：一个解法，回得去就扔回去，回不去才往下

**原来**：失足自救的珍珠固定 88° 往下，"来不来得及"按**此刻视角**算（`late`），来不及就按此刻视角扔；外加 `air ≥ airDelay + 10` 不看瞄没瞄好照扔。掉下去的兵仰头看着天路上的首领（俯仰 −76…−90），此刻视角的珍珠慢（自带 +1.5 的上抛抵掉身体的 −2.4），于是第 0 tick 判来不及、朝上扔，人比珍珠早 1–2 tick 落地。虚空分支有同型的 `air ≥ 12` 盲扔。

**现在**：失足与虚空用同一条执行（`Descend.solvedPearl`，原 voidPearlFall），解由 DescendProbe 的落点解法给（原 voidTargets：带继承速度逐 tick 走弹道、落在可站面顶上、传送后站得住、落点窗口最宽的那条）：

- 预测摔伤够重（≥ 当前血量 10%，与 rescueNeeded 同一条）就解，不等 Descend 接手——选做法时就知道珍珠用不用得上（`rescueUsable(PEARL)` 要 `voidPearl`）。
  只在有人读解的时候解（`Descend.solverWanted` → `DescendProbe.solve`，宿主每 tick 给）：没接手时 = 这次下落失足自救还会选做法（没选定、开着失足自救）；接手后 = 虚空、珍珠、鞘翅（ElytraNet 拿 safeAt 当落点提示）。已选定水桶 / 风弹 / 方块 / 转向、锤兵（关了失足自救，滑翔俯冲是正常打法）都不解；虚空坠落照解（voidCheck 要它）。
- 落点排序：失足（不是虚空）时"回到起跳那一层"（高度 ≥ takeoffY − 1）在前、其余照原分数；两类各试一半名额（天路整片都是"回去"的落点，16 个名额全给它们时往下的一个都轮不到）。
- 飞行时间预算：虚空 = 掉到死亡高度前；失足 = 比身体着地早 1 tick 以上（`landTicks − 1`）。
- **按要瞄的角 + 转头时间判可行**：从此刻视角转到这条弹道要 `AimModel.turnTicks` 估的 need tick（AimModel 每服务端 tick 走一步，InputWriter.commitLook；Descend 接手后每 tick 决策，所以是 tick 数、不乘决策间隔）；need 比瞄准提前量长时，need tick 后的自己（`VoidPredict.after`，同一 need 的各落点共用一次）也要还打得到这一格（预算扣掉 need）。逐条弹道判、在算落点窗口（`pitchWindow`，一条最多再走 32 条弹道）之前判；首版对整格只判窗口最宽的那条、判不过就整格作废，窗口白算。瞄的仍是提前量那一 tick 的解：首版改瞄 need tick 后的解，目标随 need 跳、转到位时窗口已过，ac_end_1 珍珠组 29 / 30 → 21 / 30。这道门只用在有落点的失足里（回去 / 往下二选一靠它）；虚空照旧按提前量瞄（截止高度远，AC-END 各组按原来的提前量调过；加门时 ac_end_1 珍珠组 29 / 30 → 27 / 30）。
- 出手：档 3 只在此刻视角扔出去落得上去时（`voidPearlNow`）；档 0–2 转到位（解 + 误差），或转了 12 tick 还没到但此刻视角也落得上去。删了"不管落不落得上去都扔"。
- 失足的珍珠先反应 `void.react` tick 再扔（同虚空，档挂 pearlThrow）；看向解从接手那一 tick 起（Descend 接手 = 持有 LOOK，不再被跟随拉去仰头看首领）。
- 快捷栏只在出手那一 tick 选珍珠（同 tick 选格 + 右键）：转头那几 tick 快捷栏让给 TotemSwap（选图腾 + F）。

计划内走下去扔（AC-FALL-8，作者线）照旧固定 88° / downAim；它的"来不及"改成按要瞄的角 + 剩余转头 tick 判，且只在此刻视角扔出去仍比人早落地时才不等瞄准（删了 `air ≥ airDelay + 10`）。

## 3 传送判据：自己的珍珠报的，不是位移

**原来**：PEARL_WAIT 里"这一 tick 位移 > 2 格" = 传送。下落快过 2 格 / tick 时每 tick 都成立：扔出去下一 tick 就当送到了，落地记 PEARLED，重试与超时永远走不到；虚空模式下珍珠还在飞就判 FAILED。

**现在**：`EnderPearlEntityMixin` 在原版传送成功、调 onLanding 的那一刻记 `PearlTeleports`，快照抄成 `Snapshot.Self.pearlTeleports`（累计次数）。扔的那一 tick 记下计数，之后多了 = 送到了；自己的珍珠（`ownPearls`）出现过又没了、计数没变 = 没送上去。删了 `lastPos` 与位移判据。

## 4 失败了换下一种

做失败了（珍珠没送上去、解丢了 20 tick、送到了却又在往致命处掉）还在空中就按此刻用得上的做法重选（水桶、放块、风弹、珍珠……；图腾一直由 TotemSwap 按预测伤害并行换）。AC-FALL-7 的"一次下落只做一次非空选择"管的是同一种做法不在空中反复抽签；做失败了不再干等着摔。

失败记在**落点**上，不记在做法上（`Descend.pearlMisses` → `DescendProbe.misses`）：落到了却站不住、珍珠没传送就没了（弹道只查方块，挤在边上的队友也挡珍珠）的那一格这次下落不再瞄（最多记 4 个）；珍珠这种做法用不用得上每 tick 按探针的解重判（`rescueUsable(PEARL)` 要 `voidPearl`，扔过之后有原版 20 tick 冷却）。首版把失败的做法整个划掉（`rescueFailed`）：回去的那层在转头时够不着了、20 tick 后判失败，往下的解晚 20–30 tick 才出来（天路逐 tick：首次选珍珠在离地 77–102 格），划掉珍珠就只剩图腾。

一次下落的记账（失足与虚空共用：`pearlLost`、`voidReselects`、反应过没有、没救上的落点）只在 Descend 空闲且落地 / 入水时清一处；每次尝试（`beginRescue`）从头记"解丢了几 tick"、从头找解。首版只在虚空那条清 `pearlLost`：档 3 的兵一次失足里解丢过，下一次失足选了珍珠、第 0 tick 还没转过去就判"解丢了"，整次下落不扔。一次下落只反应一次（`void.react`）：做失败了重选时不再等（同虚空）。

## 5 选做法：按效用，习惯只破平手（12-16）

依据：作者 12-16「其实有好多个人习惯都应该改成效用函数」；习惯抽签盘点（12-16，仓库外）§3 A2 / A3。作者 10-30「很多被扫飞但是没有用珍珠自救掉进了虚空」。

**原来**：失足六选一（`Descend.rescueChoice`）与虚空二选一（`Descend.voidPick`）都是"能用的里只留最高整数档、同档按权重抽"。权重 `fallRescue.w`（0.35 / 0.25 / 0.15 / 0.12 / 0.08 / 0.05，注明"AI 助手代定，待作者定"）、`voidRescue.w`（0.6 / 0.4）× 每兵对数正态倍数。能用的做法之间不比结果：只剩一颗风弹的兵照样按 0.12 抽风弹，鞘翅能飞回去时也有约四成按习惯扔珍珠掉 5 血。

**现在**：真人的想法是"还有几 tick 落地 / 掉到底，哪种来得及、多大把握成、成了还掉多少血、花掉什么"。三步：

1. 能不能用（硬门，不进抽签）：失足 = `FallRescue.usable`（情境层同一份）；虚空 = `voidElytraOk` / `voidPearlOk`。硬门只拦"一定来不及"（按最快的兵算：`FallRescue.elytraFastestTicks`），"可能来不及"进 p。
   习惯权重**不**是硬门（主模型按作者 12-16 定，取代 10 月"权重 0 = 这名兵不会"的代定）：权重 0 只表示平手时不选它，唯一能用或明显最好的救命做法照选。
   要整个关掉一种做法（场景测试钉某一种、作者配置）用 `fallRescue.disabled` / `voidRescue.disabled`（逗号分隔的做法名），与习惯分开。
2. 每种算效用 U（生命点，同 `NeedValue`：死 = `DEATH` 40，伤 x 的损失 = x + DEATH × `NeedValue.death(x, 血 + 吸收)`）：
   U = −[p × 损失(成了剩下的伤) + (1 − p) × 损失(没成)] − 耗材边际价（`ItemValue` / `NeedValue.cost`）。失足没成 = 照预测摔伤 `fallDamage`；虚空没成 = 整条命（血 + DEATH）。
3. 去掉比最好的差 `fallRescue.band`（defaults.json，1 生命点，同 MaceDefence 防锤）以上的，剩下的才按原选招三步破平手（最高整数档、同档按 `fallRescue.unit.*` / `voidRescue.unit.*` 抽；留下的全是权重 0 时均分）。`RescueUtility.nearBest` / `tieWeights`。

各做法的成功概率 p、剩下的伤、耗材，以及谁算：

| 做法 | 来得及吗（硬门） | p | 成了剩下的伤 | 耗材 |
|---|---|---|---|---|
| 拐进水里 steer | 探针给的 `waterNear`（剩余下落够得着） | 1（闭环按键，未建模失手） | 0 | 无 |
| 水桶 water | `Ballistics.waterWindow` 非空 | 执行方的出手 tick = 窗口中点 + round(N(0, `water.timingSd`))，落在窗口里的概率（`RescueUtility.timing`）；档 3 为 1 | 0 | 无（落地收回） |
| 放块 block | 同水桶的窗口 | 同上，sd 读 `wind.timingSd`（与 `Descend.begin` 一致） | 快捷栏里每种减伤方块各算一次、取最好的那种放（`rescueBlock`）：`FallRescue.clutchDamage` = `FallModel.damage(已摔 + 离地, 落点)`，干草块落点 `Landing.HAY`（×0.2 在安全距离、护甲、取整之前，同原版），史莱姆块 / 蜘蛛网 0 | 那一块的边际价 |
| 风弹 wind | `Ballistics.windWindow` 非空、没冷却 | 同上，`windWindow`、`wind.timingSd` | 0 | 一颗风弹的边际价 |
| 鞘翅 elytra（失足） | 离地 ≥ 8 且最快的兵（`elytraFastestTicks` = 已穿 0 / 没穿 2 + 展开 2）开出滑翔后落地前拉得平（`Ballistics.glideLevelsOff`：先自由落体，再按原版平视滑翔逐 tick 推到 vy > −0.5，原版滑翔中 vy 高于它摔落距离才清零） | 本兵最多能等几 tick 才按空格还拉得平，`glide.openDelay` 不超过它的概率（`Descend.elytraOdds`）：穿上 = 已穿 0 / 快捷栏右键 2 / 背包 `inv.fetchTicks` + 1；展开 = 按档的 `glide.openDelay` 分布（`RescueUtility.atMost`，执行方 `Descend.begin` 抽的同一个） | 0 | 无（耐久未计） |
| 鞘翅 elytra（虚空） | 有 `safeAt`、`glideReach`（烟花够或滑得过去）、`elytraFastestTicks` < 掉到底的 tick（`voidTicks`、`voidDeadline` 取大） | 进入滑翔早于掉到底的 tick 的概率（虚空没有地面，不算拉平）；已在滑翔 = 1 | 0 | 飞回去要烧的烟花（`Ballistics.rocketsNeeded` 发，`ItemValue.dropLoss`；滑得过去为 0） |
| 珍珠 pearl | 探针的解（`voidPearl`：带速度的弹道、落在可站面、比身体早到）、没冷却、扔完还活着。失足的解按转头时间筛（转得过去才算）；虚空的解是提前量瞄准，不按整段转头筛 | 档 3 = 1（只在此刻视角扔得上时扔）；档 0–2 = (2Φ(`voidPearlTol` / `pearlThrow.aimSd`) − 1)²（偏航、俯仰误差都在落点窗口角半径内；不算 12 tick 慌扔那条，偏保守） | 珍珠伤（护甲后） | 一颗珍珠的边际价 |

结果举例（档 3、满血）：只剩 1 颗风弹（边际价 2.6）对水桶（0）→ 水桶；风弹带满一组（边际价 < 1）→ 两者近似平手，按习惯抽。虚空里鞘翅烟花够 → 鞘翅（珍珠要掉 5 血 + 一颗珍珠）；鞘翅在背包、离掉到底 10 tick、滑翔档 0（等 6–10 tick 才按空格）→ 赶上的概率 1/5，珍珠；档 3 → 赶得上。5 血、已摔 2 格、离地 34 格、快捷栏只有干草块和蜘蛛网 → 干草块落地还掉 6 血（致死），放蜘蛛网。

**让给空中恢复（锤兵的 AirRecovery，X1 2b）**：鞘翅、风弹照样进上面的比较，不再因为"空中恢复有这件物品"整个退出。效用选中鞘翅 / 风弹、宿主挂了空中恢复且它手上正是那件（`Descend.yieldsToAir`）时 Descend 不自己做，记下 `airPick`；
空中恢复开始前问 `Descend.airCall`（宿主经 `AirRecovery.Handoff` 接上）：失足自救在选 / 在做 → 先别开始；选中了 → 只做那一种（`Recovery.begin(c, 0, only)`，不再看 `recover.minDamage`），做没做得了都回 `airAnswer`。做不了的这次下落不再选、下一 tick 重选；
`AIR_HANDOFF`（2）tick 内没接（空中恢复被别的技能占着）Descend 自己做。原来是按固定规则让：空中恢复有物品时失足自救整个不选鞘翅、风弹，六种做法没有放在一起比。
空中恢复比失足自救早动手的两处时序：探针要已摔 ≥ 1.3 格（离地第 6 tick）才判失足，空中恢复按离地高度预测摔伤第 1–2 tick 就能开始。所以 `airCall` 的"失足自救还没选"
不等探针，按同一个预测摔伤（`Recovery.expectedDamage`）到没到自救线判（`Descend.rescuePending`）。空中恢复已经在做（宿主接 `AirRecovery.owned`，`Descend.airRecoveryRunning`）时：
失足自救不另选；让位超时也不自己接手，交给它做完。

**空中重选（不吊死在选过的做法上）**：
- 已选水桶 / 放块 / 风弹、还没出手就用不上了（物品没了、冷却、窗口过了、要放的那种方块用完了）：这次记 FAILED，下一 tick 按此刻能用的重选（`Descend.rescueStale`）。出手之后不再判（水桶倒出去就是空桶）。一次下落里同一种做法最多失败 `RESCUE_RESELECT_MAX`（4）次，之后这次下落不再选那一种，还没试过的照选。
- 珍珠解丢了 20 tick：照 §4 重选。
- 虚空鞘翅回程推进用完、滑不回去（`exhaustedGlideGoal`，又没有够得着的更低落点）而珍珠扔得上：在同一次自救里换成珍珠（`Descend.voidSwitchToPearl`），不放手——Descend 一直 active，探针就一直按"有人接手"每 tick 解珍珠
  （放手的话下一 tick 探针看到的是"自己在滑翔、没人接手"，走滑翔检查、把珍珠解清掉）；已反应过不再等；鞘翅是这次穿上的，送上去站稳后照鞘翅那条换回胸甲（SWAPBACK，结果记 PEARLED）。原来是继续"受控滑翔找落点"直到掉下去。
  换上的珍珠没成（没传送就没了、解丢了 20 tick、等超时、送到了又在往下掉）而人还在滑翔：不放手，回到滑翔段（`Descend.voidBackToGlide`），下一 tick 由回程逻辑重判——
  珍珠冷却好了又有解就再换，否则继续受控滑翔找落点。
- 鞘翅欠着换回：自救结束时（空中放手、被别的技能接走 `forceEnd`、bail）鞘翅还是这次穿上的，记下原来那件胸甲（`swapOwed`）；空闲、站稳、不在滑翔时只做换回这一段（SWAPBACK）。
  中途又开始新的一次自救，欠的那件记到新的一次身上。
- "这次虚空坠落已经反应过"是单独的状态（`voidReacted`，落地 / 入水清），不再用把 `voidSeen` 拨回 1000 tick 的办法表示：服务器 tick < 1000 时那样会重新等反应、重掷 `void.missP`。

没用 `AtomFailMemory`：一次下落里失败记在落点上（§4，`pearlMisses`），做法本身每 tick 按探针重判，不需要跨 tick 的重试把握。

未建模（**未验证**）：拐进水里取 p = 1（闭环按键的失手没建）；水桶 / 放块只算出手时机，没算准星要先对上落点格（转头）；鞘翅只算时间，没算展开后拉平需要的高度；鞘翅耐久。

待办（12-16 审计低项）：
- `RescueUtility.atMost` 对浮点档的合成分布（两个整数均匀的混合）用固定种子抽 256 次，p ≈ 0.5 时标准误约 3%；可改成解析式。
- 滑翔档 0 的兵：效用选中鞘翅交给空中恢复时被拒（Recovery 要 `tier.glide` ≥ 1），这次下落不再选；空中恢复忙时 Descend 自己按档 0 做。同一名兵两种结果，待统一。
- 滑翔中换珍珠时探针按无输入的自由落体推提前量（`DescendProbe` 的 `VoidPredict.after`），档 0–2 实际命中率低于 `pearlOdds`；档 3 只按此刻视角出手不受影响。量级没有实机数据。
- 换珍珠、珍珠失败回滑翔、欠着换回胸甲三条只有手写快照的单测，还缺经真实探针逐 tick 更新的 GameTest。

## 删掉的

- `Descend.voidPick`（虚空按 0.6 / 0.4 习惯抽签）与 `rescueChoice` 的"能用的里直接按习惯抽"；`fallRescue.w` / `voidRescue.w` 降为近似平手里的破平手权重（§5）
- 首版效用里的固定穿戴耗时 `FallRescue.elytraReadyTicks`（0 / 3 / 12 + 4）、放块的固定顺序（史莱姆 → 干草 → 蜘蛛网）与事后乘的 `HAY_FACTOR`、失足自救按"空中恢复有物品"整个不选鞘翅 / 风弹（`rescueUsable` 里的让位）、虚空鞘翅用完后放手重选（§5）

- 失足珍珠的固定 88° 与按此刻俯仰的 `late`、`air ≥ airDelay + 10` 盲扔；虚空 `air ≥ 12` 不看落点的盲扔
- PEARL_WAIT 的位移传送判据与 `lastPos`
- beginRescue 里为绕过"眼睛低于起点平台"检查设的 `startY = pos + 10`（失足珍珠不再走那条路）
- 首版的 `rescueFailed`（失败一次整种做法划掉）与分在两条分支里各清各的下落记账
- 空中身体的 64 格射线视界（DescendProbe.ground、MaceProbe.ground 的空中部分）；VoidPredict 撞墙当落地

## 没动 / 不归这里

- 计划内下高处的出口与站着扔的落点扫描仍是 64 格（`exits` / `addSpot`）：天路边上"想下去"的兵看不见 > 64 格的出口（评审 Defects 第 1 条），留给下一步。
- 鞘翅兜底（ElytraNet）、锤兵空中恢复（AirRecovery / Recovery）、落地后爬回去、跳的守卫。
- 落地后回到起跳高度（ReturnTarget）属导航簇。

## 牵连：致死预测提前了（需要层 → 避险）

`Situations.lethalFall`（情境标签 lethalFallPredicted / voidOrLethalFall）读 `fallDamage`：64 格视界去掉后，> 64 格的非虚空致死下落从开始掉就判致死，
需要层切到避险、打的载体按 v3.1 §2.6 场景 (d) 撤销（Brain.revoke：需要为打、致死、目标打不着时 forceEnd 声明"落地由我"的载体）。这是本来的设计，只是原来要掉进 64 格内才发生。

`ac_net_dive_ordinary_recovery_lease`（锤 / 鞘翅网那一簇的交接编排：arena_call 里 y ≈ 116 时测试把鞘翅换成胸甲，Recovery 重穿、重新展开，要求 Recovery 把身体租给 Net）
按种子时红时绿（11-15 逐次，同一用例单跑）：

| 构建 | 默认种子 | GTSALT=1 | GTSALT=2 |
|---|---|---|---|
| 基线（fix/fall-basetest） | 绿 | 绿 | 绿 |
| 本分支上一版（a9502650） | 绿 ×2 | 绿 | 红 |
| 本分支现在 | 红 ×2 | 绿 | 红 |
| 本分支现在 + `-Dplayerecho.landing=false` | 绿 | — | 绿 |

红的时候都卡在同一处（"observe actual native LOOK+MOVE acceptance after the genuine old source and handler SWAP"，没有 AC-NET-RECOVERY-NATIVE 一行）；关掉空中落点推演两个红种子都绿。
读码的机理（没逐 tick 证实）：换掉鞘翅到重新展开那 5 tick 身体是无输入下落、落差 > 64 格，现在判致死 → 需要为打、龙打不着 → revoke 把 elytraDive（它的 Recovery 正是这次自救）硬结束。
基线看不见 > 64 格的地面，这 5 tick 不判致死，这个交接编排是在那个盲区里写出来的。

没改需要层与 revoke（锤 / 鞘翅簇的）。建议：感知保持正确（不把情境标签退回 64 格视界——那是给盲区打补丁），由锤 / 鞘翅簇在 revoke 里认"载体此刻自己就在做空中自救（Recovery / 重新展开）"——
撤掉正在救自己的载体只会让救的人消失。集成方定。

## 开关（A/B，默认是新模型）

- `-Dplayerecho.landing=false`：空中的 groundY / landTicks 回到 64 格射线（虚空照用推演）
- `-Dplayerecho.voidWalls=false`：推演里横着撞墙当落地（改前）
- `-Dplayerecho.maceLanding=false`：锤视图不用推演补 64 格外的地面

## 验收（GameTest `ac_fall_sky_road` / `_water` / `_crowd` / `_tier1`，结构 `shaft` 24 × 140 × 24）

测试盒 140 格高：地面 y = 0，5 × 20 的天路 y = 127（脚站 128），落差 127 格（> 64 格视界）。首领站在天路上，兵带剑、快捷栏图腾（kit 原位 3）、16 颗珍珠、副手盾，在天路边站 40 tick 后被水平 0.45 格 / tick 推出去；4 回合。
判：活着；没有一颗珍珠是人先落地还在飞；单兵时没有一颗白扔（没传送就没了）；落在地面的回合图腾在落地前 ≥ 20 tick 已在副手。水池版（落点 3 格深的水）：不扔珍珠、不爆图腾、血 ≥ 19。
挤边版：三名兵沿边隔 0.7 格一起推（砸在队友身上没传送的那发只记数）。档 1 版：tier.pearlThrow = tier.aim = 1。

11-15 实测（默认种子）：单兵 4 / 4 活、每回合 1 颗珍珠全传送、血 15.3–15.8、图腾提前 45–51 tick；挤边 12 / 12 活、12 颗全传送（其中 1 回合扔回天路：t+14 朝上、落在天路上）、0 颗砸在队友身上；档 1 4 / 4 活、每回合 1 颗全传送；水池 4 / 4 不扔不伤。
单元：`DescendTest.nextFallStartsItsOwnPearlBookkeeping`、`lostPearlSolutionComesBackLater`（在本分支上一版上两条都红）。

落点推演次数（landing:sweep）实测每次坠落 12–14 次（原设想 1 次 + 每 10 tick 1 次；偏离是自己的输入改了轨迹），评审验收线 ≤ 3 没达到。
