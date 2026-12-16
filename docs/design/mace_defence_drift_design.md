# 防锤（MaceDefence）与战中风格漂移（StyleDrift）设计稿 + AC 草案（2026-10-29）

状态：0.8.0 part 7 已落地（batch080，见末尾「落地记录」；AC 以 AC.md §17b 为准，本稿 A8 / B5 的草案不再更新）。原状态：设计稿，未改仓库、未写代码。仓库 `mc-fake-soldiers` master；落地时机制节并入 SKILLS / SITUATIONS S07，AC 并入 AC.md 新节。
上游：SITUATIONS S07（响应习惯 50 / 35 / 15）、SKILLS §1.2 `MaceThreatReact` 挂点、§3.7.4 换手策略、§5.2 band、§8.6 perUnit、AC-PREF（`ChoiceDraw`，AC.md:1319）、AC-SIT-07 / AC-SIT-OBS。结构借鉴 VexBot（scratchpad `对战 Bot 调研` §1、§3.3），只借思路不借代码（ARR）。

## 0. 结论

1. 防锤 = 一个纯 Java 的观察器 `MaceWatch`（每兵、每个可见持锤者一份）+ 一个技能 `MaceDefence`（替换 `MaceThreatReact` 挂点）。输入只有 B1a 延迟视图里的位置、差分速度、手持物、滑翔标志、视线俯仰和附魔光效；不读对方 `fallDistance`、附魔种类、背包。
2. 档 3 先设计：按原版重力 / 阻力 / 鞘翅公式推演到达时刻 ETA 与伤害估计；应对是「盾 / 侧闪 / 顶棚」三选一，外加一个独立的「主手图腾」保险层（致死时才开），反应 = 本兵 r_judge。
3. 字节码确认（本次 javap，§0.1）：原版图腾按 `Hand.values()` 先查主手再查副手；服务端换格只在主手正在使用时才停用物品，所以「副手盾举着 + 数字键切到图腾格」服务端不会放下盾。客户端侧与「主手图腾时右键落到副手盾」待 GameTest（AC-MDEF-2）。
4. 一个原文档未写的机制：锤的加成伤害加在暴击之前，暴击 ×1.5 乘在（基础 + 锤加成 + 密度）上（§0.1 第 2 行）。伤害估计必须带暴击，否则低估 1/3。
5. 风格漂移不加新行为：从看得见的状态算一个连续量 s ∈ [−1, 1]，按候选的进攻标签给现有 prefs 权重乘 exp(k·s·a)，再归一。k 是每兵习惯（四分之一的兵为 0），档位只影响输入估计的质量。

### 0.1 机制核对（1.21.11，loom-cache `minecraft-merged-8d76583df5…build.6-v2.jar`，javap，2026-10-29）

| 项 | 结论 | 证据 |
|---|---|---|
| 图腾哪只手生效 | 遍历 `Hand.values()`（MAIN_HAND, OFF_HAND），第一个带 `DEATH_PROTECTION` 组件的格子被消耗；生命设 1，发状态 35（可见粒子 + 声音）。主手图腾生效，双持时先耗主手 | `LivingEntity.tryUseDeathProtector` 16–88（`Hand.values`、`getStackInHand`、`decrement`）、142–160（`setHealth 1.0`、`bipush 35`）；与 SITUATIONS V2、techniques.md:420 一致 |
| 锤伤害与暴击顺序 | f = 基础 × 冷却 → `f += Item.getBonusAttackDamage(...)`（锤加成 + 密度每格）→ 暴击时 `f *= 1.5` → 再加附魔伤害 | `PlayerEntity.attack` 145–189（`getBonusAttackDamage`、`fadd`、`isCriticalHit`、`ldc 1.5f`、`fmul`） |
| 锤加成分段 | d ≤ 3：4d；3 < d ≤ 8：12 + 2(d−3)；d > 8：22 + (d−8)；密度 V 每格 +2.5；条件 fallDistance > 1.5 且不在滑翔 | MACE.md §3（已核，引用） |
| 护甲 | g = clamp(armor − dmg / (2 + toughness/4), 0.2·armor, 20)，破甲按 `getArmorEffectiveness` 降有效度，减伤 g/25；保护 EPF：× (1 − clamp(EPF, 0, 20)/25) | `DamageUtil.getDamageLeft`（`fconst_2`、`ldc 4.0 / 0.2 / 20.0 / 25.0`、`getArmorEffectiveness`）、`getInflictedDamage`（`ldc 20.0 / 25.0`） |
| 空中下落 | 非滑翔：vy ← (vy − g)·0.98，g = 0.08（玩家）；水平 × 0.91 | `LivingEntity.travelMidAir`（`ldc 0.91f`、`getEffectiveGravity`）；0.98 见同类常量 #3688 |
| 鞘翅 | `calcGlidingVelocity`：按俯仰的 cos² 调 vy（−1 + 0.75·cos²）·g，俯冲时换水平、拉起时 3.2 倍换竖直，末尾 × (0.99, 0.98, 0.99)；滑翔中 vy > −0.5 时摔落距离压到 1 | `LivingEntity.calcGlidingVelocity`（`ldc −1.0 / 0.75 / −0.1 / 0.04 / 3.2 / 0.1 / 0.99 / 0.98`）；DESCEND §2 `limitFallDistance` |
| 换格与用物品 | 服务端收到换格包：新格 ≠ 旧格且 `getActiveHand() == MAIN_HAND` 才 `clearActiveItem`。副手盾在举时换格不放盾 | `ServerPlayNetworkHandler.onUpdateSelectedSlot` 59–82 |
| 盾挡锤 / 斧停盾 | `mace_smash` 不在 `#bypasses_shield`；斧命中举着的盾 → 100 tick 冷却并放下 | MACE.md §3（已核，引用） |

待核（GameTest，AC-MDEF-2）：①客户端侧换格是否另有停用逻辑（INPUT.md:8 写「切格 / F 已停止使用时」，口径要对上）；②主手拿图腾按右键时，`Item.use` 对图腾返回 PASS、交互落到副手盾（推理：图腾没有 consumable / equippable 组件，`Item.use` 走到末尾 PASS）。

---

## Part A　防锤

### A1 感知：能看到什么

全部来自 `WorldTape` 的 t − d 帧（连续量，含 r_simple）与 t − 2 帧（离散事件），SKILLS §3.7.2。

| 量 | 来源 | 真人对应 |
|---|---|---|
| 位置 p、眼高 | t − d 帧 | 看到的人 |
| 速度 v̂ | 相邻两帧位置差分（取 t − d 与 t − d − 1；滑翔中改用 3 帧最小二乘，抑制服务端 2 tick 一发位置的台阶） | 目测运动 |
| 手持物类别 | `mainHandClass`（mace / axe / sword / other） | 看手里 |
| 附魔光效 | 主手物品有无附魔（新增 `WorldTape` 字段 `mainGlint`） | 光效看得到，种类看不到 |
| 滑翔 | `gliding` | 姿态 |
| 视线俯仰 | `WorldTape` 已记视线方向 | 看头朝向 |
| 见过斧 | `MaceWatch` 记该人最近一次看见手持斧的 tick；`axeSeenAgo` | 记得他带斧 |

**下落距离估计 `fallEst`（不读对方 fallDistance）**：

- 起点：首次看见此人在空中（`onGround` 假）时的高度 y₀；之后跟踪看到的最高点 yₐ = max(y)。
- 档 3（会算鞘翅清零）：滑翔中只要观察到 v̂y > −0.5，就把参考高度重置为当前 y 并记 `fallEst` = 1（原版 `limitFallDistance` 的可观察版）。
- `fallEst` = yₐ − y（档 3 加清零规则）。中途才看见他的情况会偏低：这是真人也有的信息缺口，不补。
- 落地（`onGround` 真）或看不见超过 `lostTicks`（10）就重置。

**威胁事件 `MACE_THREAT`**：t − 2 帧里同时满足 ①可见 ②`mainHandClass = mace`，或滑翔中且 `maceSeenAgo ≤ 200`（滑翔者手里多半是鞘翅烟花 / 其他，换甲后才切锤；记得他有锤）③dy ≥ `maceHeight`（S07 每兵 U[3, 6]）④按 A2 推演会进入触及。首次成立的 tick + r_judge 才进决策（EventLatch，同一段下落不重复入队）。推演本身每 tick 用最新 t − d 帧刷新，不再另加反应。

### A2 预报

**轨迹**（每 tick，horizon 40 tick，对每个已登记威胁）：

- 分支 B（弹道）：按 0.1 节非滑翔公式推演。对手已不滑翔时只用此支。
- 分支 G（继续滑翔）：用当前观察到的俯仰按 `calcGlidingVelocity` 推演，俯仰保持不变；任一 tick 允许「此刻换甲」转入分支 B（换甲到出锤至少 1 tick，MACE §3），取所有转入点里最早接触的那一条作为 ETA_min，最晚的作为 ETA_max。
- 不推演烟花（看到烟花实体附着才加，`fireworkBoost` 同口径；档 3 看到附着烟花时按 1.5 格/tick 视线收拢公式推演）。

**接触判定**：对手眼睛到「我的预测碰撞箱」最近点的距离 ≤ 3.0（实体交互距离）且此时 `fallEst + 推演下落` > 1.5 且对手不在滑翔。我的预测位置：保持当前速度（地面 × 0.6 摩擦衰减）。

**ETA** = 首个接触 tick；没有接触则不是威胁（他在往别处落）。

**伤害估计 Ê**（全部是我自己知道或看得到的量）：

```
d   = 接触时的预测下落距离
B   = 6（锤基础，满冷却假设）+ bonus(d) + dens·d
Ê   = 1.5·B（下落中出手按暴击计，§0.1 第 2 行）
     → 我的护甲 / 韧性（破甲假设 brPrior）→ 我的保护 EPF → 我的抗性药水效果
致死 ⇔ Ê × m ≥ 我的 hp + absorption
```

- `dens` / `brPrior`：没光效 → 都为 0；有光效 → 档 3 取两者中对我伤害更大的那个（密度 V 或破甲 IV），档 2 取密度 V，档 ≤ 1 忽略光效。
- m = 致死边际，按档（A5）。档 3 的 1.10：只覆盖 d 的估计误差，不是保守系数。
- 例（满下界合金 + 保护 IV×4，EPF 16，toughness 12）：d = 10 无附魔 Ê ≈ 9.1；d = 20 无附魔 ≈ 14.7；d = 20 密度 V ≈ 40.8（致死）。所以对重甲兵，大部分无附魔锤击不致死，档 3 的正确做法常常是「不理、继续打」。

### A3 档 3（完美体）决策

时间预算：设 r = 本兵本次抽到的 r_judge（威胁进决策时已过去），T_turn = AimModel 把视线转到对手（含仰角）的 Fitts 时长，T_blk = 5（盾生效延迟）。

| 应对 | 可行条件（档 3 用无噪声推演） | 动作（原版输入） | 结束 |
|---|---|---|---|
| 盾 `shield` | 副手是盾且盾不在冷却；对手 `axeSeenAgo > axeMemory`（档 3 为 600 tick）且当前手持不是斧；ETA_min ≥ T_turn + T_blk + 1 | LOOK 指向对手眼睛（仰角，让对手落在我视线正面 180° 内）+ 按住 MOUSE_R | 对手落地、明显错过（ETA 无解连续 4 tick）或手持变斧（立刻转侧闪，若时间够） |
| 侧闪 `sidestep` | 需要的水平位移 Δ = 3.0 + 0.3 − 当前预测最近距离；以疾跑起步（0 → 0.28 格/tick 的原版加速）在 ETA_min − 1 内走得完；路线过 hazard 复查（边、岩浆、虚空） | 疾跑 + W，方向 = 垂直于对手水平速度、朝开阔一侧；可疾跑跳 | 同上；清理后才恢复出手 |
| 顶棚 `cover` | 已看见的顶棚（S07 原分支）在可达距离内，走到时 ETA_min 未到 | 走到顶棚下 | 同上 |
| 不理 `ignore` | Ê < `ignoreFrac`·(hp + abs)（档 3：0.15） | 照常出手 | — |

**档 3 侧闪的时机**：对手仍在滑翔时还能转向（鞘翅可以拉起修正），太早侧闪会被跟上。档 3 把起步时刻定在「最晚还来得及」：t_go = ETA_min − T_move(Δ) − 1；对手换甲（看到 `gliding` 真 → 假）后弹道定死、空中只有 0.02 的空气控制，此时 ETA 可信，档 3 若已在 t_go 之后则立即走。

**档 3 选法（「最优」与「习惯」怎么同时成立）**：
1. 去掉不可行项；
2. 对每个可行项算预计受伤：盾 = 0（无斧时），侧闪 = 0 若余量 ≥ 2 tick、否则 Ê，顶棚 = 0 若余量 ≥ 2 tick；
3. 只保留预计受伤 ≤ 最小值 + 1 HP 的项；
4. 在保留项里按 `基础权重 × 每兵倍数` 归一抽一个（A6）。

**主手图腾层（独立于上面三选一）**：

- 开：致死（Ê·m ≥ hp + abs）∧ 副手不是图腾 ∧ 快捷栏有图腾 ∧ 每兵 `maceDef.mainTotem.use` 掷中（每段下落掷一次）。时机 = ETA_min − 1 之前任一 tick 都行；档 3 取「威胁进决策后的第一个 tick」（越早越稳，代价是这期间主手没武器，而此刻本来就不该出手）。
- 动作：HOTBAR = 图腾格（REFLEX，一捆一通道）。副手盾在举时不放（§0.1 第 7 行，服务端已确认），所以「盾 + 主手图腾」可以叠用；若 AC-MDEF-2② 证明右键不落到副手盾，则主手图腾期间盾只能保持已举的状态、不能新举，选盾的档 3 兵要「先举盾、再切图腾」。
- 关：威胁结束（落地 / 错过）后 4 tick，或已拿 60 tick → 切回原格；期间若图腾已爆，按 §3.7.4 照常重新上副手。
- 图腾只在背包、不在快捷栏：v1 不做（开背包点击要 ≥ 3 tick + 屏幕事件，另写）。

**为什么不读「这一下会不会致命」**：§3.7.4 禁止的是用服务端真值触发换手；这里的 Ê 全部来自看到的高度差、自己的装备和原版公式，是真人能做的估算，误差照实保留（中途才看见 → `fallEst` 偏低 → 可能不换）。

### A4 band 与和出手的关系

| 动作 | band / sub | 通道 | 说明 |
|---|---|---|---|
| 盾 | REFLEX / 1 | LOOK + MOUSE_R | 复用 `ShieldUse` 的 REFLEX 路径；REFLEX 至少保持 5 tick（§5.5 现行） |
| 侧闪 | ESCAPE / 3 | MOVE_PLANAR + SPRINT（+ JUMP） | 同 S07 原写法 |
| 顶棚 | ESCAPE / 2 | MOVE_PLANAR | 同上 |
| 主手图腾 | REFLEX / 2 | HOTBAR | 与 `TotemSwap` 共用 HOTBAR；`TotemSwap`（副手换图腾）sub 3 优先：副手图腾到位后主手层自动关 |

和出手：`ignore` 时不申请任何通道，出手技能照常。选了盾 / 侧闪 / 主手图腾后，MAIN 的出手被 band 压下（REFLEX / ESCAPE > MAIN）；例外：档 3 的盾分支里，若锤手就是当前目标、且他会在接触前 ≥ 2 tick 进入我的触及（低空滑过），按 §5.5 lookahead 先出一下再举盾不成立（举盾要 5 tick 才生效），所以档 3 不出手。

### A5 低档退化

所有档同一套代码，只换参数（`skills/maceDefence.json` 档表）：

| 参数 | 档 3 | 档 2（≈ 作者，未核：无作者防锤数据） | 档 1 | 档 0 |
|---|---|---|---|---|
| 推演 | 两分支 + 换甲转入 | 只分支 B（把滑翔者当弹道）| 不推演；dy ≥ maceHeight ∧ 水平距 ≤ maceNear（S07 原触发）| 不推演 |
| ETA 噪声 | 0 | 每段下落抽一次 Normal(0, 0.15·ETA) | ETA 不估，固定按「看到就反应」 | — |
| `fallEst` | 最高点 + 鞘翅清零 | 最高点 | — | — |
| 附魔光效 | 取最坏 | 当密度 V | 忽略 | — |
| 致死边际 m | 1.10 | 1.0 | 不估伤害；仅 hp ≤ `offhand.totemAt` 时开主手图腾 | 不开主手图腾 |
| `axeMemory` | 600 tick | 200 tick | 只看当前手持 | 不看 |
| 侧闪方向误差 | 0 | Normal(0, 20°) | Normal(0, 35°) | — |
| 侧闪时机 | 最晚来得及 | 看到就走 | 看到就走 | — |
| 选法 | A3 两步（先筛最优再按习惯）| 只去掉不可行项，按习惯抽 | 同档 2，不算可行性（侧闪也可能走不开）| 不防：照常出手 |
| `ignoreFrac` | 0.15 | 0.10 | 0 | — |

档位来源：与其他 1b 技能同一过渡钩子 `tier.draw`，新增 `maceDefence`，tierShift 0（防锤是 S07 列入完全体的基础反应，AI 助手代定）。

### A6 每兵习惯（追加在抽签表末尾）

| 习惯 | 每兵抽什么 | 状态 |
|---|---|---|
| `maceDef.response` | 基础权重 {sidestep 0.50, shield 0.35, cover 0.15}（S07 原值，styles.json 可改）× `ChoiceDraw` 每项 LogNormal(1, σ 0.5)；缺物品 / 不可行去掉再归一 | 基础权重为 S07 设计值，无录像 |
| `maceDef.mainTotem.use` | 只对 `offhand.default` ∈ {shield, mixed} 的兵：零膨胀 Beta，P(0) = 0.3，否则 Beta(4, 2)；`offhand.default = totem` 的兵写 0（副手已有） | 临时设计值 |
| `maceDef.height` | 即 S07 `maceHeight` U[3, 6]（不重复定义，引用） | S07 |
| `maceDef.lateness` | 只影响档 2：侧闪起步再晚 U_int[0, 3] tick（有人习惯等一下再闪） | 临时设计值 |

抽签顺序：`maceDef.*` 作为新节点追加在 `GaitDraw` 节点序列末尾（gait → knows → tap → strafe.adTap → crit.shieldJump → **maceDef** → **drift**）；`maceDef.response` 的倍数走 `ChoiceDraw`（按「表 | 候选」名字散列分流）。已有习惯逐项不变（AC-MDEF-10④）。

### A7 架构落点

| 类 | 包 | 纯 Java | 内容 |
|---|---|---|---|
| `MaceWatch` | `brain/core` | 是 | 每兵每威胁者：`fallEst`、`maceSeenAgo`、`axeSeenAgo`、v̂ 拟合；输入为快照里的 `targets[i]` 序列 |
| `DiveForecast` | `brain/core` | 是 | A2 两分支推演 + 接触判定 + Ê；常量与 `Ballistics` 共用（锤兵已有自身推演，复用公式，不另写一套） |
| `MaceDefence` | `brain/skill` | 是 | A3 / A5 决策；替换 SKILLS §1.2 的 `MaceThreatReact` 挂点名 |
| `WorldTape.mainGlint` | `perception` | 否 | 新字段：主手物品 `hasGlint()`（客户端渲染同源） |

锤兵（MaceHost）同样挂 `MaceDefence`，但锤兵无盾，可行集只有侧闪 / 顶棚 / 主手图腾（MACE §4.12 防锤行）。

### A8 AC 草案（AC-MDEF-*，未验，测法拟新增）

场景 MD：平地 20 × 20，一名锤兵（档 3，`elytraDive` 与风弹跳两种起飞各半）对一名目标兵俯冲；目标兵站定不出手（只开防锤），每次俯冲后复位并补满血。「对照」= 同种子关掉 `MaceDefence`。每组 n 为俯冲次数。

- **AC-MDEF-1** 预报精度（单元）
  给定从 GameTest 录下的原版锤兵轨迹（弹道 100 段、滑翔转弹道 100 段），档 3 在威胁进决策时的 ETA_min 与实际接触 tick 之差 |err| ≤ 1 的比例 ≥ 0.90；`fallEst`（全程可见时）与服务端真值差 ≤ 0.5 格的比例 ≥ 0.95；中途才可见的段，`fallEst` ≤ 真值的比例 = 1（只会偏低）。
  测法 单元 `DiveForecastTest`｜n = 200 段｜来源 机制
- **AC-MDEF-2** 主手图腾机制（GameTest）
  ①主手图腾、副手空，吃一下致死锤击：存活，生命 1，主手图腾数 −1；主副手都有：主手被消耗、副手保留。②副手盾已举（≥ 5 tick），数字键切到图腾格：下一 tick 起服务端仍在格挡，锤击被挡（伤害 0）；主手图腾、副手盾、未举时按右键：开始举盾。②任一项不成立 → 改 A3「先举盾再切」，记入设计。
  测法 GameTest `ac_mdef_2_main_totem`｜各 n = 1｜来源 机制（§0.1）
- **AC-MDEF-3** 盾面向（GameTest）
  目标兵档 3、副手盾、锤兵手里从未出现斧、`maceDef.response` 钉成 shield：可接触俯冲中被盾挡下的比例 ≥ 0.85；对照组被挡 0；挡下时目标视线与锤兵方向夹角 ≤ 90° 的比例 = 1。
  测法 GameTest `ac_mdef_3_shield`｜n = 40｜来源 机制 + 推理（0.85 AI 助手代定：留给 ETA 判断失误）
- **AC-MDEF-4** 侧闪（GameTest）
  `response` 钉成 sidestep、档 3：俯冲落空（锤兵出锤未命中或没出锤）的比例 ≥ 0.6，对照组 ≤ 0.2；侧闪起步后踏进危险方块（边 / 岩浆）次数 = 0；起步时刻 ≥ 威胁可观测 tick + 2 + r_judge。
  测法 GameTest `ac_mdef_4_sidestep`｜n = 40 / 组｜来源 推理
- **AC-MDEF-5** 致死时主手图腾（GameTest）
  锤兵密度 V、起飞高度保证 Ê 致死；目标兵档 3、副手盾、快捷栏有图腾、`mainTotem.use` = 1，锤兵俯冲前 100 tick 内被看见拿过斧（盾分支不可行）：存活率 ≥ 0.9，对照 = 0；威胁结束后 4 + 1 tick 内切回原格的比例 ≥ 0.9。同场景但无附魔、目标满下界合金保护 IV（Ê 不致死）：切图腾比例 ≤ 0.1。
  测法 GameTest `ac_mdef_5_totem_lethal`｜n = 30 / 组｜来源 机制 + 推理
- **AC-MDEF-6** 不是瞬时反应（单元 + GameTest）
  每次响应记「首个动作 tick − 威胁 t − 2 帧首次可观测 tick」：≤ 2 的次数 = 0；与本兵本次 r_judge 的差 = 0（单元，确定性）；GameTest 中档 3 / 档 2 / 档 1 的中位依次不减（照报）。
  测法 单元 `MaceDefenceTest` + GameTest `ac_mdef_3/4`｜n ≥ 100 次响应｜来源 SKILLS §3.7.2
- **AC-MDEF-7** 无信息泄漏（单元 + GameTest）
  只改对方隐藏量（服务端 fallDistance、附魔种类密度 ↔ 破甲、背包里没拿出来的斧、血量）：1,000 个固定种子的决策 trace 逐项相同；锤兵在墙后（只有名牌可见）俯冲：响应 = 0；从未看见他起跳、首次看见已在下落中途：`fallEst` < 真值（照 AC-MDEF-1）。负例各 20 次。
  测法 单元 + GameTest `ac_mdef_7_no_leak`｜n = 1,000 trace / 20 次｜来源 机制（AC-SIT-OBS 同口径）
- **AC-MDEF-8** 档位梯度（GameTest，照报）
  同一锤兵、同种子，目标兵档 3 / 2 / 1 / 0 各 40 次：每次平均受伤与存活率照报；要求平均受伤档 3 ≤ 档 2 ≤ 档 1 ≤ 档 0（单调），不设绝对线。
  测法 GameTest `ac_mdef_8_tiers`｜n = 40 / 档｜来源 推理
- **AC-MDEF-9** 不为轻伤放弃出手（GameTest）
  目标兵满下界合金保护 IV、正与第三名兵对打，锤兵无附魔从 6 格落下（Ê < 0.15·hp）：档 3 目标兵俯冲窗口内的出手次数 ≥ 对照组的 0.9 倍；同场景换密度 V 致死高度：出手被压下（REFLEX / ESCAPE 占用率 ≥ 0.9）。
  测法 GameTest `ac_mdef_9_ignore_light`｜n = 30 / 组｜来源 推理
- **AC-MDEF-10** 习惯抽取（单元）
  2,000 名兵：①`maceDef.response` 在全部可行时的人群份额与基础权重差 ≤ 0.04；②`mainTotem.use` 对 offhand = totem 的兵全为 0，其余 P(0) ∈ [0.27, 0.33]；③缺盾的兵 shield 份额 = 0、其余按乘过倍数的权重归一，20,000 次抽签频率差 ≤ 4 个标准误；④加 `maceDef` 节点前后已有全部抽值逐项相同；⑤同种子同结果。
  测法 单元 `MaceDefDrawTest`｜n = 2,000 兵 / 20,000 次｜来源 作者规则（10-28 选择 = 可改基础权重 × 每兵习惯）
- **AC-MDEF-11** 斧的记忆（GameTest）
  锤兵俯冲前 300 tick 被看见手持斧：档 3（axeMemory 600）选盾 = 0；档 2（200）照报；俯冲途中切出斧（看得见）：已举盾的档 3 兵在 r_judge 后转侧闪或松盾的比例 ≥ 0.8（时间够时）。
  测法 GameTest `ac_mdef_11_axe_memory`｜n = 40｜来源 机制（斧停盾 100 tick）

AC-SIT-07 由 AC-MDEF-3 / 4 / 7 覆盖，落地时改成指针。

---

## Part B　战中风格漂移

### B1 输入（全部看得见）

| 量 | 定义 | 依据 |
|---|---|---|
| 自身血 h | HUD 的 hp + absorption | V1 |
| 对手血估计 Ĥ | 起点 20；每次看见对手受伤动画（`hurtTime` 上升沿，t − 2 帧）按 A2 同一伤害公式扣「我认为这一下的伤害」：我的命中用我的武器、暴击标志、对手**看得见的**护甲材质（V6 装备渲染）；别人打的只算次数 × 档表均值；看见对手开吃 / 吃完金苹果 +4 / 吸收 +4；看见爆图腾（状态 35，视野内）→ 置 1 + 吸收 8；不受伤时每 80 tick +1（自然回血粗估）| SITUATIONS S02 口径：低血推测，可能完全错误 |
| 置信度 c | 每次更新置 1，按 0.995/tick 衰减；看不见对手时 0.98/tick | 推理 |
| 被连 | `hitsInRow ≥ 3` | 快照现有 |
| 逼近分数 a | 指数平滑：a ← 0.97·a + 0.03·x，x = +1（对手径向速度朝我 > 0.1）/ −1（< −0.1）/ +0.8（我正在连击他：我连续命中 ≥ 2 且他 `hitsInRow` 对应的被连）/ −1.2（看见他在吃）| VexBot ADAPTIVE 的结构（0.97 / 0.03 与各项值为其字节码常量，此处作初值） |

### B2 漂移量 s

```
hpT    = clamp((h − 12) / 8, −1, 1)
diffT  = clamp((h − Ĥ) / 8, −1, 1) × c
comboT = [hitsInRow ≥ 3]
chaseT = clamp(−a, 0, 1)                 对手在后撤 → 压上去
s*     = clamp(0.35·hpT + 0.35·diffT − 0.5·comboT + 0.2·chaseT, −1, 1)
s      ← s + (s* − s) / τ               每 tick；τ 每兵（B4）
```

- s > 0 偏进攻，s < 0 偏防守。连续量、不切标签（VexBot 是 6 档离散且两分支都给 AGGRESSIVE，不照搬）。
- 只在 §6.5 决策点读 s；s 本身每 tick 更新但不触发抽签，不新增决策点。
- 交战结束（目标丢失 > 200 tick）s 指数回 0（τ 同上）。

### B3 怎么改权重（不加新行为）

每个候选在 skills JSON 里加一个进攻标签 `drift` ∈ [−1, 1]（缺省 0，不参与漂移）：

| 表 | 候选标签（初值，AI 助手代定） |
|---|---|
| `engage` | sprintHit +0.5、critTiming +0.5、hitSelect 0、kbDisplacement +0.3、hitBait −0.3、keepRange −0.6、axeBreak 0、backstab +0.3 |
| `approach` / `chase` | 追击类 +1、保持距离类 −1 |
| `escape` | 进入 ESCAPE 情境的候选本身不改；ESCAPE 情境里「留下交战」剔除规则不变 |
| `heal` | 不改权重；`healAt.enter` 线平移 −2·s·k（s < 0 时早吃），夹到 §8.6 原截断区间 [6, 14] |
| `idle` | 不参与 |

权重：

```
w' = w_base × 熟练度 × prefsUnit × exp(k · s · drift_c)
去掉用不了 / 被剔除的候选 → 归一
```

- 乘在 `ChoiceDraw` 每兵倍数之后，不改其抽签流；k = 0 时 exp(0) = 1，trace 与不加漂移逐项相同。
- `maceDef.response` 也接：sidestep +0.3、shield −0.3、cover −0.5（s > 0 的兵更愿意闪开后马上反打）。
- 唯一被平移的阈值是 `healAt.enter`（已存在的习惯）；不新增任何技能、情境或决策点。

### B4 每兵习惯与档位

| 习惯 | 每兵抽什么 | 状态 |
|---|---|---|
| `drift.k` | 零膨胀：P(0) = 0.25（有人不会被战况带着走），否则 LogNormal(中位 0.6, σ 0.5)，截断到 [0, 1.5] | 临时设计值；k = 0.6、s = −1 时 keepRange 权重 × e^{0.36} ≈ 1.43、sprintHit × e^{−0.3} ≈ 0.74 |
| `drift.tau` | U_int[100, 300] tick | 临时设计值（VexBot 0.97/0.03 合 τ ≈ 33，这里放慢：权重漂移是整段打法的倾向，不是每次挥手的反应） |

抽签顺序：`drift` 节点追加在 `maceDef` 之后（A6）。

档位不改 k（k 是性格，不是技术）。档位改的是输入质量（新技能 `drift` 档，过渡钩子 tierShift 0）：

| 档 | Ĥ 估计 | diffT |
|---|---|---|
| 3 | 全部规则（武器 / 暴击 / 护甲材质 / 吃 / 图腾 / 回血） | 用 |
| 2 | 武器 + 暴击，护甲按「看得见的材质」，不算回血 | 用 |
| 1 | 只数受伤次数 × 4 | 用，c 上限 0.5 |
| 0 | 不估 | 0（只剩 hpT、comboT、chaseT） |

### B5 AC 草案（AC-DRIFT-*，未验，测法拟新增）

- **AC-DRIFT-1** 漂移量规则（单元）
  合成状态：h 从 20 降到 4（其余不变）s* 单调不增；`hitsInRow` 2 → 3 时 s* 恰好减 0.5（未饱和时）；a 从 0 降到 −1 时 s* 增 0.2；s 每 tick 变化 ≤ |s* − s| / τ；同输入同输出。
  测法 单元 `StyleDriftTest`｜网格 ≥ 1,000 点｜来源 推理
- **AC-DRIFT-2** k = 0 不改行为（单元）
  k = 0 的兵与关掉漂移的同种子兵，10,000 次决策点 trace 逐项相同。
  测法 单元｜n = 10,000｜来源 推理
- **AC-DRIFT-3** 权重与归一（单元）
  给定 w、prefsUnit、k、s：抽签 20,000 次的候选频率与 w × prefsUnit × exp(k·s·drift) 归一值差 ≤ 4 个标准误；去掉一个不可用候选后同样成立且其频率 = 0；`healAt.enter` 平移后仍在 [6, 14]。
  测法 单元｜n = 20,000｜来源 作者规则（基础权重 × 习惯，缺项归一）
- **AC-DRIFT-4** 无信息泄漏（单元 + GameTest）
  只改对手服务端血量、在墙后吃东西、视野外爆图腾：Ĥ 与 s 的 trace 逐项相同（1,000 种子）；视野内爆图腾 → 下一次 t − 2 帧起 Ĥ = 1 + 8。负例各 20 次。
  测法 单元 + GameTest `ac_drift_4_no_leak`｜来源 机制
- **AC-DRIFT-5** 战况带动权重（GameTest）
  一名兵对出手假人，k 钉成 1.0 vs 0（同种子）：自身 h ≤ 8 的决策点里 drift < 0 候选（keepRange 等）的份额，k = 1 比 k = 0 高 ≥ 0.15；假人以走路速度后撤时 chase 类份额高 ≥ 0.15。每组决策点 ≥ 200。
  测法 GameTest `ac_drift_5_bias`｜n ≥ 200 决策点 / 组｜来源 推理
- **AC-DRIFT-6** 不抖（GameTest）
  两兵稳态对打 600 tick（无人低于 10 血）：s 符号变化 ≤ 3 次；s 的 tick 间最大变化 ≤ 2 / τ_min。
  测法 GameTest `ac_drift_6_stable`｜n = 10 局｜来源 推理
- **AC-DRIFT-7** 估计质量随档（GameTest，照报）
  对打中每 20 tick 取一次 |Ĥ − 真值|（真值只在测试端读）：中位误差照报，要求档 3 ≤ 档 2 ≤ 档 1；档 3 中位 ≤ 4 HP（AI 助手代定）。
  测法 GameTest `ac_drift_7_estimate`｜n ≥ 100 采样 / 档｜来源 推理
- **AC-DRIFT-8** 习惯抽取（单元）
  2,000 名兵：`drift.k` P(0) ∈ [0.22, 0.28]、非零部分中位 ∈ [0.55, 0.65]、全部 ∈ [0, 1.5]；`drift.tau` ∈ [100, 300]；加 `drift` 节点前后已有抽值（含 `maceDef`）逐项相同；同种子同结果。
  测法 单元 `DriftDrawTest`｜n = 2,000｜来源 推理

---

## C　未决 / 风险

1. AC-MDEF-2② 若不成立，档 3「盾 + 主手图腾」叠用改为先举后切，主手层对选盾兵的价值下降。
2. 所有防锤参数（基础权重、档表、`mainTotem.use`）无作者数据，档 2「≈ 作者」未核；作者录像里若有被锤场景，可按「首次可见俯冲 → 首个防御输入」测 r_judge 链与应对份额后回写。
3. 漂移的标签值与 0.35 / 0.35 / 0.5 / 0.2 系数是设计值，没有真人「战况 → 打法变化」测量；T1 检测器上线后按「低血段 vs 高血段的候选份额差」拟合。
4. 「档 3 = 最优」只在可行集与伤害估计层面成立；对手能看见目标兵举盾 / 侧闪后修正（锤兵切斧 = StunSlam），这是双方博弈，本稿不预测对手的反应。


---

## 落地记录（0.8.0 part 7，2026-10-29，AI 助手代定项）

与上文不同之处，以代码与 AC.md §17b 为准：

1. 威胁来源：快照新增 `threats` = 当前目标 + 32 格内敌对玩家（`BotUnit.enemyOf`）里主手是锤或在滑翔、比我高 2 格以上的人，最多 3 名，读与目标同一视图延迟的帧（不另抽延迟、不消耗感知随机流）；不可见的不报手持 / 光效。
2. 应对基础权重放在习惯 `maceDef.response`（物品 / 做法选择表），每兵倍数走 `choiceJitter.items`（LogNormal(1, 0.5)，与 A6 的 σ 0.5 一致）；prefs 表的内容校验只收情境名 / 阶段槽。
3. 档位：`tier.maceDefence` / `tier.drift` 由新 `DefenceDraw` 写 = tier.base + 节点里抽的 tierJitter（tierShift 0），不进 `tier.draw.skills`：那张表在战斗随机流上抽，往后追加会改变之后全部战斗抽签。NULL 兵下限 1。
4. drift.k 的零膨胀拆成两项抽（kOn 伯努利 0.75 × kMag 截断对数正态），`DefenceDraw` 写乘积。
5. 漂移标签不放 skills JSON，放习惯 `drift.tags.<表>.<候选>`（同一处可改；maceDef 的候选不是技能）。只在被决策点读到的表里起作用：v1 = engage（MainSlot）与 maceDef；approach / chase 表现在没有代码读，keepRange 不是 engage 表的候选，这些标签暂不起作用。
6. ETA 从看到的帧起算，决策用"剩余 = ETA − 视图延迟"；非滑翔时看到的位置差是更新前的速度，推演前补一次原版速度更新。
7. 正在应对的人途中切出斧仍算威胁（否则"手里不是锤"使响应 4 tick 后整段结束，走不到 r_judge 再反应；AC-MDEF-11 首轮 560 / 1,000 的原因）。
8. 主手图腾层的 subPriority 取 −1（低于 TotemSwap 的 0，与 A4"TotemSwap 优先"同义）；盾 sub 1、侧闪 ESCAPE sub 3。`SHIELD_FIRST` 按 AC-MDEF-2 结果定。
9. 未做：顶棚分支（恒不可行，权重随之归一掉）；锤兵（MaceHost）挂防锤；Ĥ 的"看见爆图腾"（AC-DRIFT-4 ②）。
10. AC 编号：作者交代"AC-DRIFT-1 = k = 0 trace 逐项相同"，与本稿 B5 的 AC-DRIFT-1 / 2 对调。AC-MDEF-1 滑翔段改为"实际接触落在 [ETA_min − 1, ETA_max + 1]"（还在滑的人何时换甲不可知）。
11. 冲突（未改阈值，待作者）：AC-MDEF-9 原文"满下界合金保护 IV、无附魔 6 格 Ê < 0.15·hp"按 A2 公式不成立（Ê ≈ 6.3 HP > 3）；A2 末句"对重甲兵大部分无附魔锤击不致死，档 3 常常不理"与 ignoreFrac 0.15 对不上——不致死 ≠ 小于 15 % 血量。

---

## 落地记录（0.8.0 part 9，2026-10-30）：档 3 读起手（协调者裁决，AI 助手代定）

起因：AC-MDEF-3 / 4 单跑 0 / 40。持锤者悬停不算威胁，开始下落后威胁约 7 tick 才成立，再加 r_judge，决策时剩余 ETA 8–11 tick，盾（转头 + 5 + 1）与侧闪（转身 + 疾跑 3.6 格约 14 tick）都被判不可行。

1. **起手即威胁（只档 3，`maceDefence.json` 档参数 `setup` = 1）**：看得见、在空中、手持锤（或滑翔且 200 tick 内见过锤）、高出 `maceDef.height` 的人，即使真实弹道推演没有接触（还在上升 / 顶点悬停 / 鞘翅爬升或停滑），也按"最坏的俯冲"算威胁：先按弹道推到顶点（vy ≤ 0，不在滑翔时就是原版弹道；在滑翔时按"现在停滑"），再从顶点以朝我（我的预测位置）的水平速度 u ∈ [0, 1.2] 格 / tick（步长 0.02）俯冲，取最早接触的那条，同 tick 取接触时离我最近的那条（对侧闪最不利）。1.2 格 / tick 覆盖风弹爆发的水平速度（AI 助手代定）。真实推演有接触时用真实推演；起手预报只在真实推演无接触时顶上。档 2 / 1 不读起手（照原设计，开始下落后才认）。
   - 后果：决策（latch + r_judge）在他落下之前做完；同一起手只决策一次。
   - 起手预报在他下落中仍然有效（直到落地 / 丢失 / 明显错过），这比原版物理保守（空中改不了多少水平速度），代价是可能多防一次。
2. **按起手准备、按 ETA 执行**（档 3，`late` = 1）：
   - 盾：决策后先只转头盯住他（LOOK，记首个动作），在 ETA ≤ 转头 + 5 + 1 + 3 tick 时才按右键举盾，举起后一直举到这段结束（不放下再举）。
   - 侧闪：决策后先转向逃跑方向（不记首个动作），按"最晚还来得及"起步（原逻辑）；起步那一 tick 档 3 用当前（真实推演优先）重算方向。起手时的逃跑方向 = 垂直于"他 → 我"的水平线（俯冲方向），而不是他此刻的速度（悬停时为 0）。
   - 起手威胁的可行性判断不计转头时间（准备在他下落前做完）。这是 AI 助手代定：他在被认出的那一 tick 立刻俯冲时，侧闪可能来不及，这时"最晚还来得及"会让它立即起步，结果照实。
3. **盾的可行性按原版核对**（javap 1.21.11，`Items.SHIELD` 的 `BlocksAttacksComponent`）：`block_delay_seconds` 0.25 → `getBlockDelayTicks()` = round(0.25 × 20) = 5（`BLOCK_DELAY` 5 不变，原写法正确）；`LivingEntity.getBlockingItem` 在 `getMaxUseTime − itemUseTimeLeft ≥ 5` 时才算格挡；`getDamageBlockedAmount` 用 `getRotationVector(0, headYaw)` 与"伤害来源位置 − 我"的**水平**单位向量求夹角，`DamageReduction.horizontalBlockingAngle` 90° 以内才挡。所以举盾只要求头的偏航把他放进前方 ±90°，不要求抬头对准。档 3（`shieldArc` = 1）转头时间按"偏航差超出 90° − 15° 余量的部分"算；档 2 / 1 仍按"转到看着他"算（不知道这条规则，保守）。
4. **侧闪所需位移改为落地口径**：原 `need()` 用预测接触那一刻的竖直差算要让开多远，但人让开后接触点会推迟、他更低，平地上他的眼睛最终会穿过我碰撞箱的高度，所以要求的水平净距改为 触及 3.0 + 余量 0.3 + 半宽 0.3 = 3.6 格（竖直差按 0）。仿真（scratchpad `esc.py`，7 格外 14 格高、u 0.76 的测试弹道）：转好身后在下落开始后第 7 tick 内起步都落空，第 8 tick 起被砸中。所有档生效（这是几何更正，不是档差）。
5. **一段的边界**：看到他一帧内位移 > 4 格（瞬移 / 珍珠落地 / 测试摆位）算新的一段（MaceWatch 分段 +1），旧响应结束、重新决策。
