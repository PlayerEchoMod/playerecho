# 交战分档（注意力档）规则

> 状态：作者 11-12 批准「远的兵少想几次」（「我觉得可以」），随后补充「你来设计参数，考虑到各种情形」「且思考真人会如何思考」：分档按**注意力**建模，不是单纯的距离圈。本稿取代 性能测量记录 §3.15（B3 交战分档草案）。参数全部 AI 助手代定（`defaults.json` 的 `attention` 段）。
> 实施：分支 v3-096-tiers（叠在 v3-095-snapshot 上），实施方 11-12；单元测试已过，GameTest 只编译、未跑，压测未跑（作者当天规矩：先全写完，设计者合并后跑一轮）。

## 1. 结论

每名兵每 tick 先做一次便宜的宿主侧检查（`lod:tierCheck`），定出本 tick 的注意力档：

| 档 | 决策频率 | 什么时候 |
|---|---|---|
| 满（T0） | 每 tick（同今天） | 有东西很快能伤到它、它在做精细动作、刚出了显眼的事（§3） |
| 半（T1） | 每 2 tick | 战斗就在附近但还没轮到它（§4） |
| 自动驾驶（T2） | 每 4 tick | 跟着队伍往一场暂时影响不到的仗走（§5） |

不决策的 tick 走现有 LOD 回填（`Brain.skip` + `host.backfill`）。任何满档条件在本该跳过的 tick 成立，这一 tick 立刻决策。闲置兵的现有轻档（restful）与无真人远档（far）不变。开关 `-Dplayerecho.engageTiers=false` = 与今天逐 tick 相同（§9）。

## 2. 依据：真人怎么分配注意力

真人在一场仗里不是同样专注地看每一样东西：有东西很快能打到自己、或者自己在做精确操作时全神贯注；仗就在旁边但还没打到自己时分一半心；跟着大部队往前跑、还够不着仗的时候基本是自动驾驶；任何显眼的事（挨打、打中人、身边的人挨打、命令变了）都会把人拉回全神贯注一会儿。兵的决策频率照这个分。分档只模拟注意力，不模拟技术：各熟练度档同一套参数，反应延迟另有分布（SKILLS §3），不受分档影响。完全确定：不读墙钟、不按服务器负载调整、不抽随机数。

**知识与算力的区分**：分档只决定「这一 tick 要不要想」，不进任何决策输入。为此可以读兵本来不知道的事实——共享玩家索引 `PlayerIndex` 里的真实位置、敌人此刻的朝向与手持物——因为它改变的是算力分配，不是兵知道什么；决策照旧只用快照里兵合法得到的信息（延迟视图、听到的声音、目标层）。反过来，分档也不给兵任何新知识：一名兵因为「有人瞄着它」被拉到满档，只是决策更勤，看不看得见那个人仍由感知层决定。

## 3. 满档（T0，每 tick）——任一成立

按代码里的检查顺序（便宜的在前，成立就不再往下算）。原因键是剖析器里的名字（§10）。

| # | 条件 | 原因键 | 参数（默认） | 为什么（真人） |
|---|---|---|---|---|
| A3a | 宿主的逐 tick 例外（今天的 `everyTick()` 去掉「有锤」一条，§7）：托管、梯子路径、锤的起飞续航、到期事件（喊话到达 / 归队停顿结束）、仪式车道在做背包活、下高处、补给盒、爬梯 | `T0:action` | — | 这些动作本身要逐 tick 输入，今天就不降频 |
| A3b | 在用物品（吃、喝、拉弓、举盾、扔）、滑翔、碰水、在岩浆、骑乘、背包界面开着 / 背包事务在做 | `T0:action` | — | 精细动作，真人这时盯着手上的事 |
| A3c | 决策侧（上一次决策）：授予了 ESCAPE 以上的捆，或有挂载报承诺（`lock > 0`：搭桥中段、进食等） | `T0:action` | — | 逃命和做到一半的事不分心 |
| A3d | 离地且不是普通的跳：摔落距离 > `hopFall`、竖直速度 > `hopVy`（风弹 / 击退弹起）、或连续离地 > `hopTicks` | `T0:action` | 1.3 格、0.45 格/tick、14 tick | 被打飞、在掉、被弹起都要每 tick 控制；赶路时的疾跑跳不算（键位与回填一致，落地那一 tick 另有决策，§5） |
| A3e | 路径步骤要逐 tick 输入：当前或下一步是跳坑、垫高、搭路、挖、游泳、爬、阶梯，或带改地形；寻路器在搭路 / 20 tick 内改过地形 / 5 tick 内挖过 / 不在跟路径却忙（脱困、修路） | `T0:step` | — | 跳跃、放块、挖块都是动作，回填不重放 |
| A3f | 锤兵：背包有锤且（有目标、空战技能在跑、续航 / 拉升 / 逃生 / 下高处在做、或离地） | `T0:mace` | — | 见 §7 |
| A1a | 当前目标（实体此刻的位置）在 `nearFull` 内 | `T0:near` | 24 格 | 站在身边的人一定占着注意力 |
| A1b | 当前目标按此刻的接近速度 `ttcFull` 内能到近战距离 | `T0:ttc` | 40 tick（2 s） | 两秒内能打到我的人要盯着 |
| A5 | 警觉窗：下列事件后 `alertTicks` 内 | `T0:alert:<事件>` | 30 tick（1.5 s） | 显眼的事把人拉回专注一会儿 |
| A1 | 已知敌对（玩家索引里的敌对玩家 + 当前目标 + 快速接近者）任一在 `nearFull` 内或 TTC ≤ `ttcFull` | `T0:near` / `T0:ttc` | 同上 | 同上 |
| A2 | 被瞄：`aimedRange` 内的敌对正对着它（视线与连线夹角 ≤ `aimedDeg`），且手持远程武器 / 在用物品 / 在疾跑 | `T0:aimed` | 48 格、15° | 有人拿弓对着我、或冲我跑来，真人会注意到 |
| A4 | 残血：血量 ≤ `lowHp` 且 `midRange` 内有已知敌对 | `T0:lowHp` | 8（4 颗心）、48 格 | 残血的人什么都盯 |
| A6 | 防爆（design/blast_defence.md §7，0.9.6 加）：共享爆炸物索引里有危险爆炸物在它的 2P + 4 格内，或本军 TNT 矿车轰炸区覆盖到本兵（散布 + 2P + 8 格内）；在 cheap 段、锤之后判 | `T0:blast` | — | 有东西马上要在身边炸，真人一定盯着 |
| A3g | 只在本该跳过的 tick 查：正在移动，且前方 1、2 格（沿移动方向）脚下有 ≥ `dropDepth` 的落差，或脚边 / 脚下是岩浆 / 火 | `T0:hazard` | 4 格 | 走在悬崖边、岩浆边要留神 |

警觉窗的事件（各自独立计时，取最晚到期；原因键记最近一次）：

| 事件 | 键 | 怎么知道 | 参数 |
|---|---|---|---|
| 挨了一下 | `hurt` | 自己 `hurtTime` 上升 | — |
| 打中了人 | `hit` | `LivingEntity.getLastAttackTime`（含射中） | — |
| 自己的目标获取 / 换 / 丢 | `target` | 宿主目标的实体 id 变了（目标只在决策里变，所以窗口从决策之后起算） | — |
| 命令变了 | `command` | `OrderView` 的 seq / 锚 / 门 / 攻击对象，或编队阵型变了 | — |
| 有喊话冲它来 | `callout` | 开始应呼救（`listeningCallout` 由假变真）；喊话到达那一 tick 本来就是到期事件（A3a） | — |
| 身边的队友挨打 | `ally` | `allyHurtRange` 内队友的 `hurtTime > 0`（按剩余 hurtTime 回推挨打 tick） | 8 格 |
| 首领挨打 | `leader` | `leaderHurtRange` 内首领 `hurtTime` 上升 | 16 格 |

没做的两项（brief 里列了，代码里没有合法来源，照规定跳过）：
- **16 格内的爆炸 / 图腾声**：录音带 `SoundTape` 只记来源、位置、音量与范围（`Hearing.Sound(tick, emitter, x, y, z, volume, range)`），不记是什么声音，分不出爆炸与脚步；加声音种类 = 新感知，不在本稿。队友图腾触发时一定同时受伤，已由 `ally` 覆盖。
- **4 格内飞过 / 落下的投射物**：现有感知不追踪投射物（`Ballistics` 只给射手算弹道），跳过。射中了就是 `hurt`。
- 另：队友一击毙命（之前 30 tick 内没挨过打）不触发 `ally`：玩家索引只收活着的玩家，死的那一 tick 已不在索引里。

**接近速度与 TTC**：对每个已知敌对 h，d = 三维距离，u = (自己 − h) / d，相对接近速度 = (v_h − v_自己) · u，自己的接近速度 = v_自己 · (h − 自己) / d，closing = max(相对, 自己的)（按作者「以兵自己的接近速度为下限」）；TTC = max(0, d − `reach`) / closing，closing ≤ 0 为无穷。速度取实体本 tick 与上 tick 的位置差（`x − lastX`），所以滑翔、下落的敌人用的是它的真实速度（滑翔者约 2.4 格/tick，48 格约一秒）。`reach` = 3 格（近战触及）。

**快速接近者**：滑翔者在 48 格外也可能 2 秒内到，所以每 tick 一次（全服共用）列出速度 ≥ `fastSpeed` 的玩家，各兵另看 `fastRange` 内这几个人。参数 1.0 格/tick、96 格。

## 4. 半档（T1，每 2 tick）——不满足 §3，且任一成立

| 条件 | 原因键 | 参数 | 为什么 |
|---|---|---|---|
| 已知敌对在 `midRange` 内 | `T1:mid` | 48 格 | 仗在视野里但没打到我 |
| 已知敌对 TTC ≤ `ttcHalf` | `T1:ttc` | 100 tick（5 s） | 五秒后可能接战 |
| 远程兵（将军弩手或手持弓 / 弩 / 三叉戟）的目标在本兵射程内（`fullRateWithin` = max(16, 射击距离)） | `T1:ranged` | — | 射击间隙也在瞄 |
| `allyFightRange` 内有队友上一 tick 因接触在满档（原因 near / ttc / aimed） | `T1:allyFight` | 12 格 | 旁边就在打，即使没人冲我来 |
| `watchRange` 内有真人（非假人）玩家 | `T1:watch` | 24 格 | 旁观者也是「真人」：视角每 4 tick 才动一次近看像机器人；更远看不出来 |
| 跟随首领时，首领 `leaderTurnWindow` 内转向 > `leaderTurnDeg` 或停 / 起步 | `T1:leaderTurn` | 10 tick、30°，之后保持 `leaderTurnHalf` = 20 tick | 跟着的人一转弯，人会跟着反应 |

`aimed`（A2）与 `allyFight` 每 `aimedEvery` / `allyFightEvery` = 2 tick 抽查一次（按相位错开），结果保持到下一次抽查（作者许可：这两项可以隔 tick 抽查）。

## 5. 自动驾驶（T2，每 4 tick）

以上都不成立：赶路、归队、跟随、往远处的仗走，48 格内没有已知敌对，近 30 tick 没有显眼的事。

自动驾驶（以及半档）不许把走路走坏：本该跳过的 tick 先过「前路简单」门，不过就这一 tick 决策（原因键 `T0:path`，不改档、只改这一 tick）：
- 前方 L = 周期 × 本兵水平速度 + 1 格以内的路径步骤全部是平地直走（`WALK`，与当前步同高，不带改地形，不是门 / 栅栏门 / 活板门），每一步离当前移动方向的横向偏差 ≤ `pathLateral`，且 L 处那一步与移动方向的夹角 ≤ `pathTurnDeg`；路在 L 以内走完（要停）也不算简单。
- 例外：跟随首领、首领近两 tick 在走时，路在 L 内走完不算「要停」——路的终点（阵位）跟着首领往前挪；不加这条，紧跟在阵位上的兵永远离路终点不到 L，自动驾驶等于没有。
- 有路但几乎没在动（水平速度 < 0.03 格/tick）：不简单（起步或卡住，要决策）。
- 没有路（直线走向首领 / 锚点）：简单（作者：直线走自动驾驶没问题）。
- 落地那一 tick（上一 tick 离地、这一 tick 着地）：决策——赶路的疾跑跳在着地 tick 掷签起跳，回填不重放跳。
- 参数：`pathTurnDeg` 30°、`pathLateral` 0.9 格。

## 6. 跳过的 tick 里回填管什么、不管什么（代码事实）

`BotInput.backfill`（BotInput.java:363–373）把上一次决策写下的帧重放：前后、左右、潜行、疾跑、持续右键（`useHeld`）、视角（look / yaw / pitch），以及摔落许可 `approvedFall`。**不回填**：跳（`jump`）、选格（`select` / F 换手 / slotLock）、动作队列（左键、右键点一下、放块、挖块、开门、扔东西）。另外跳过的 tick 不跑：目标选择、命令层、寻路器的路径步进（`PathFollow.tick` 在决策里调；跳过的 tick 身体按上一帧的键与朝向走）、Gait 掷签、宿主取物、仪式车道。

对赶路的兵这意味着：
| 情形 | 跳过会怎样 | 规则怎么处理 |
|---|---|---|
| 平地直走 | 与决策写同样的键，无差别 | 允许跳过 |
| 转弯、上下一格台阶、到终点要停 | 最多冲出 3 tick × 速度（疾跑 0.28 格/tick ≈ 0.84 格）、上不去台阶 | 前路简单门 → 决策 |
| 跳坑、垫高、搭路、挖、游泳、爬梯、阶梯 | 动作和跳不回填，会掉下去 / 卡住 | 满档 `T0:step` |
| 开门 | 右键是动作，不回填 | 门在前路 → 决策 |
| 疾跑跳 | 着地 tick 不起跳，少跳一次 | 落地 tick 决策；空中的普通跳允许跳过（键位不变） |
| 悬崖 / 岩浆边 | 回填可能把人带下去 | 满档 `T0:hazard` |

按上表，没有发现「赶路的兵在常见情形下必须每 tick 决策、回填保不住」的情况，所以没有停下来报告。残余风险见 §12。

## 7. 锤兵

今天锤兵（背包里有锤）任何状态都每 tick 决策（`Soldier.everyTick` 第一条 `maceMode`）。查到的来由：P2 锤兵宿主 `MaceHost.far()` 从第一版（8d642baa，10-26）起恒为假；S3 合并成一个宿主时搬成 `everyTick` 的 `maceMode` 一条（911d86b4，注释「同 S2 的锤兵宿主」）；MACE.md 记「空中时序在全局 LOD 开启时逐 tick 检查快照，锤兵宿主始终全频」；GameTest `ac_p2_windjump_smash` / `ac_p2_elytra_dive` 在 LOD 开着时断言锤兵快照逐 tick 连续（SoldierGameTests.java:4021「air plan was decimated by LOD」），整个回合内（含起飞前在地上对着 30 格外的靶子）都要求。

理由仍成立的部分：空中（风弹跳、滑翔、烟花、换甲、锤击）与从地面起跳进入空战的时机（开局表按目标距离窗口选入口）。不成立的部分：没有目标、在地上跟着队伍走。所以：锤兵在有目标、空战技能在跑、续航 / 拉升 / 逃生 / 下高处在做、或离地时满档（`T0:mace`）；没有目标、在地上时与别的兵同一套分档。对现有规则（far、轻档）锤兵照旧不降频（`everyTick` 不变）。

## 8. 与现有 LOD 的关系、相位

- `Brain.skip` 的顺序：没开 LOD 或还没决策过 → 决策；现有规则（相位 tick 以外，且 far ∨ restful ∧ light）成立 → 跳过（与今天相同）；分档关、或 restful（闲置）→ 决策（与今天相同）；否则按注意力档。
- 所以分档只会在今天每 tick 决策的兵上减少决策，不会让任何兵比今天更勤，也不改闲置兵。
- far（64 格内无真人且目标不在 max(16, 射程) 内 → 每 4 tick）保持优先。GameTest 与压测世界里没有真人，far 对大多数兵已经成立；为了在这些世界里量分档，加了开关 `-Dplayerecho.lodFar=false`（默认真 = 今天）模拟「真人在场」，GameTest 用 `BrainSystem.lodFar = false`。
- 相位：`(tick + phase) mod 周期 == 0` 决策，phase = 现有 LOD 相位（`Brain.phase` = `Stagger.next` 按首领轮转分配 mod 4，确定、与实体 id 无关、全军均匀；不用 identity hash）。周期 2 的决策 tick 包含周期 4 的决策 tick，所以档在 T1 / T2 之间切换不会多出空档。

## 9. 开关与参数

- `-Dplayerecho.engageTiers=false` → 分档整段不跑，`Brain.skip` 与今天逐字相同（默认开）。GameTest JVM：`-PengageTiers=false`。`playerecho.lod=false`（单元测试与 GameTest 默认）时分档也不跑。
- `-Dplayerecho.lodFar=false` → 关 far 规则（只为在无真人的世界里量分档；默认开）。
- 参数：`src/main/resources/fakesoldiers/defaults.json` 的 `attention` 段（`status` 标 AI 助手代定），所有兵同一份，改了 `/playerecho reload` 生效（宿主按注册表实例重读）。周期只许 1 / 2 / 4（phase 是 mod 4）。

| 键 | 默认 | 一句话理由 |
|---|---|---|
| nearFull | 24 | 二十来格内的人随时能冲上来，真人一定盯着（作者 11-28 选择题「24（现行）」，AG1128 R6） |
| reach | 3 | 近战触及，TTC 按「到能打到」算 |
| ttcFull | 40 | 两秒内能打到我 = 必须专注 |
| ttcHalf | 100 | 五秒后可能接战 = 分一半心 |
| midRange | 48 | 约三个区块，仗在视野里 |
| aimedRange / aimedDeg | 48 / 15 | 弓箭有效距离内、正对着我（瞄准误差内） |
| aimedEvery | 2 | 被瞄是持续状态，隔 tick 抽查够用 |
| lowHp | 8 | 四颗心，一套连招就死 |
| alertTicks | 30 | 1.5 s：受惊后回到常态的量级（与 200 ms 反应时间相比够长，不至于整场都满） |
| allyHurtRange | 8 | 身边一两步的队友挨打看得清 |
| leaderHurtRange | 16 | 首领在近处挨打，跟随的人会看 |
| allyFightRange / allyFightEvery | 12 / 2 | 旁边就在打 |
| watchRange | 24 | 真人在这距离内看得出视角卡顿 |
| leaderTurnDeg / leaderTurnWindow / leaderTurnHalf | 30 / 10 / 20 | 跟着的人转弯 / 停 / 起步，半秒内注意到、持续一秒 |
| pathTurnDeg / pathLateral | 30 / 0.9 | 前路转角超过 30° 或会偏出一格，就得自己转 |
| fastSpeed / fastRange | 1.0 / 96 | 比疾跑快三倍以上的只有滑翔 / 被弹飞；两秒能飞过来的距离 |
| hopFall / hopVy / hopTicks | 1.3 / 0.45 / 14 | 普通跳最高 1.25 格、起跳速度 0.42、滞空约 12 tick |
| dropDepth | 4 | 4 格以上摔落开始掉血 |
| halfPeriod / autoPeriod | 2 / 4 | 作者批准的 2 / 4 tick |

## 10. 剖析（给合并后那一轮读）

- 状态画像（`状态采样记录`）：`lod` 列多两个值 `t1skip` / `t2skip`（分档跳过的兵·tick；`skip` 仍是现有规则的跳过，`run` = 决策了）；新列 `attn` = 本 tick 的档与原因（`T0:near`、`T0:alert:hurt`、`T1:mid`、`T2:auto`、`-` = 分档没跑：LOD 关 / restful / 现有规则已跳过）。状态键打包在第 59–63 位。
- 计数器（dev profile 开着时）：`lod:tier:<原因>` 每兵每 tick 一次（各原因覆盖的兵·tick）；`lod:upgrade:<原因>` = 按上一 tick 的档本该跳过、因满档条件当场决策的次数；`[brain]` 汇总多 `lodT1=` / `lodT2=`（分档跳过数）。
- 剖析段 `lod:tierCheck`：分档检查本身的纳秒与次数（均值 = 每兵每次检查的成本；目标 ≤ 3 µs）。

## 11. 合并后那一轮怎么验

场景：`duel-flat`、`duel-terrain`、`law100`、`follow-*`（矩阵两臂：全开 vs 全关，每臂 n = 3、交替跑）。另加一组两臂都带 `-Vm '-Dplayerecho.lodFar=false'` 的 `follow-ground` 与 `duel-flat`：压测世界没有真人，far 已经把大多数远处的兵降到每 4 tick，不关 far 量不出分档；关 far 的那组模拟真人在场。

读什么：
- 状态画像：`lod` 的 run / skip / t1skip / t2skip 占比，`attn` 各原因占比（按场景）；对照作者实战的本地记录 `stateprof_*.csv`（不随仓库发布；那里有真人，far 基本不成立）。
- `lod:tierCheck` 每次成本（µs）；`lod:upgrade:*` 各原因次数。
- 大脑均值 ms/tick、p95、> 50 ms 的 tick 数。
- 行为：每边命中数、死亡数、首次命中 tick（合并树上有 `CombatTally` 就读它）；GameTest `ac_engage_tiers_*` 三项（§13）。

预期省量：设 F = 今天每 tick 决策的兵·tick（非 restful、非 far）占全部兵·tick 的比例，其中 f1、f2 为落在半档、自动驾驶的份额（相对 F），r 为这两档里被前路门 / 落地 / 升档强制决策的份额，N 兵数，c 每次决策的平均成本，k 每次检查的成本：
省下的决策数 / tick = N · F · (½ · f1 + ¾ · f2 − r)，省时 ≈ N · F · (½ f1 + ¾ f2 − r) · c − N · F · k。
例：作者实战 164 兵、F ≈ 0.96（跳过只有 3–4%），若 f1 = 0.2、f2 = 0.1、r = 0.02、c = 150 µs、k = 3 µs：164 × 0.96 × 0.155 × 0.15 ms − 164 × 0.96 × 0.003 ms ≈ 3.66 − 0.47 ≈ 3.2 ms/tick。f1、f2 未核：要从这一轮的 `attn` 列拿。

什么数字意味着回退（任一）：
- 关 far 的两组里大脑均值没有下降，或下降小于检查成本（净省 ≤ 0）；
- `lod:tierCheck` 每次 > 6 µs（目标的两倍）而没法把 A2 / allyFight 降到更低频率解决；
- > 50 ms 的 tick 数比全关多；
- duel 两边命中数或死亡数偏离全关超过三次跑的组内极差；
- `ac_engage_tiers_close` 的决策带与开关关时不同（近战被动了）；
- `ac_engage_tiers_march` 到达时间比开关关时慢 > 5%；
- 下列已开 LOD 的 GameTest 族变红：`ac_p2_windjump_smash`、`ac_p2_elytra_dive`、`CommanderBuildGameTests`、`AirCombatPerfGameTests`（11-28 已删）、`ac_stateprof_1_file`（它们自己开 `BrainSystem.lod = true`，现在同时吃到分档；far 在 GameTest 世界照旧成立）。其余 GameTest 默认 `lod=false`，分档不跑，必须全绿且与改前相同。

## 12. 风险与未核

1. far 优先：无真人的世界里（压测、GameTest、无人在线的服务器）分档几乎不起作用，省量要看关 far 的组或作者实战。
2. 寻路器「跟着路径时在脱困 / 修路」查不到（`Navigator.busy` 把它们与 `following()` 合在一起，Navigator 归别的代理，不改）：这两种情况下兵若在半档 / 自动驾驶，靠前路门（脱困时速度≈0 → 不简单 → 决策）兜住，修路未核。
3. `T0:path` / `T0:hazard` 只在本该跳过的 tick 查，所以画像里这两个原因的占比偏小（本来就决策的 tick 记的是 T1 / T2）。
4. 敌我判定为了便宜不走 Stance：不是本兵首领、不是同首领的兵、不同记分板队伍的玩家都算敌对。与首领结盟的另一名真人会被当敌对 → 更勤决策（只多算、不少算）。生物只经当前目标进来（玩家索引不收生物）。
5. 命令变化按 `OrderView` 的 seq / 锚 / 门 / 攻击对象与编队阵型判；不在 OrderView 里的命令（只改首领的个人设置）不触发警觉。
6. 状态画像的分析脚本若按 `lod == "skip"` 数跳过，要改成 skip + t1skip + t2skip。
7. `CommanderBuildGameTests`、`AirCombatPerfGameTests`（11-28 已删） 现在同时吃到分档（它们的世界里 far 成立，影响应很小），合并轮要看。
8. 半档 / 自动驾驶的兵每次决策之间少抽随机数（每兵各一条流：`Brain.selectRng` 按兵名、挂载 rng 是每兵的；全局流 `GlobalRng` 只在出兵起名、兵构造、打击任务创建时抽，legacy 段不抽），所以别的兵的抽数不受影响；满档兵的流与今天逐 tick 相同。

## 13. 测试

单元（`AttentionTest`，纯规则；`EngageTierLodTest`，真 Brain 的 skip，仿 LightTierLodTest）：每个满档原因逐 tick决策；按距离分档；按相位错峰；挨打 / 敌人进 12 格 / 命令变化当 tick 升档；需要逐 tick 输入的路径步骤保持满档；滑翔者 60 格快速接近 → 满；30 格站着的剑士 → 半；40 格拉弓正对 → 满、背对 → 半；挨打 → 满 30 tick 后回落；残血 + 40 格敌人 → 满；10 格外队友在接战 → 半；直线赶路无敌 → 自动驾驶、前方转弯 → 决策 tick；24 格内有真人 → 至少半；开关关 = 今天；锤兵在地上远处无目标按分档、离地 / 有目标满档；检查成本微基准（照报）。

GameTest（只编译；各自独立 environment；`BrainSystem.lod = true`、`lodFar = false`）：
- `ac_engage_tiers_march`：20 名兵跟着 Carpet 首领沿直线走 66 格（场地 80 格），场地远端站一名不结盟的假人。它没有 `sr.enemy`：兵不去打它，行军不被冲锋打断，到达时间才可比；分档按 §12-4 把它算敌对。按兵到敌人的距离分段统计每兵·tick 的决策数：> 48 格段 ≈ 0.25（只看直线段、无真人），24–48 格 ≈ 0.5，接战（≤ 12 格）≈ 1.0；到达时间与开关关时比。先只断言宽松的比例区间并打印两边的数，开关关的到达时间常量 `SWITCH_OFF_ARRIVAL` 留 TODO 由设计者在合并轮填。
- `ac_engage_tiers_react`：一名兵跟着慢走的首领（非闲置），敌对假人在 60 格外出现 → 出现后 ≤ 4 tick 内有一次决策，并在 200 tick 内获取目标（打印获取延迟）；之后被一支箭射中 → 看到 hurtTime 的那一 tick（或下一 tick，视 tick 内顺序）决策，其后 30 tick 每 tick 决策。
- `ac_engage_tiers_close`：两名互为敌对的兵在 6 格内对打 → 两人分档跳过数 0、每 tick 都决策；决策带与开关关时同一种子的金带比较（金带 `ac_engage_tiers/close_<seed>.txt.gz` 用 `-PgoldenRecord -PengageTiers=false` 录；没有金带时打印并 TODO，不判红）。
