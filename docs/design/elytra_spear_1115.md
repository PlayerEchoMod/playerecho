# 烟花鞘翅 + 矛长按冲锋（作者 11-15）

> 下文为历史设计。当前航向与手部按需组合，见 [动作登记与组合](brain_model.md#17-动作登记与组合compose1227)。

作者原话：「烟花鞘翅+矛右键」「不要 spear lunge 要长按右键那种打法」「矛兵特别克制鞘翅重锤」。

## 原版机制（1.21.11 jar，javap 核过）

- 长按右键 = `KineticWeaponComponent.usageTick`：按住满 `delayTicks` 后每 tick 判一次（不足就 return）。
- 方向看**视线**，不看速度：`自己速度 = look · 自己运动 × 20`，`目标速度 = look · 目标运动 × 20`，相对速度 = max(0, 自己 − 目标)（b/s）。
- 碰撞：沿视线从眼睛按 AttackRange（矛 min 2、max 4.5、碰撞箱外扩 0.125）收穿刺碰撞，路上的实体都算（队友也会被扎）；同一实体 10 tick 内只算一次（contactCooldown）。
- 三个条件各有时限（按住满 delay 后计）：dismount（自己速度 ≥ 7 b/s，≤ 2.5 s）、knockback（相对 ≥ 5.1，≤ 5.5 s）、damage（相对 ≥ 4.6，≤ 8.75 s）。三项都不满足不算命中。
- 下界合金矛：delay 0.4 s = 8 tick，伤害倍数 1.2；伤害 = 攻击者基础攻击 + floor(相对速度 × 1.2)。烟花滑翔约 1.5 b/t = 30 b/s → 单次约 37 点。
- 所以：视线要对着目标（视线 = 鞘翅前进方向，冲锋时天然一致）；冲锋前至少 8 tick 开始按住；按住期间右键被矛占着，**不能再放烟花**（选烟花格会松开矛）。

## 技能 `elytraSpear`（EngageSlot 空战组新候选）

- ready：快捷栏有矛、烟花格且烟花 ≥ 2、鞘翅在快捷栏或已穿着、在地面、不在水里 / 载具、没在用物品、选项档 ≥ 1（关键原子 glide / firework / armorSwap / spearStab，按最弱一环）。
- suitability：猎物看得见、水平 10–60 格。
- 阶段：EQUIP（右键穿鞘翅）→ JUMP（T、T+1 起跳，空中再按空格展开，同 ElytraFlight）→ CLIMB（朝猎物、−35° 放烟花，升到猎物眼高 + above）→ APPROACH（瞄猎物身体中心的提前点，水平速度 < rocketBelow 且离接触还远时补烟花）→ CHARGE（ETA ≤ holdEta：选矛 + 按住右键，继续瞄提前点）→ 命中 / 越过 / 60 tick 后松开 → TURN（可选第二趟，最多 2 趟）→ RECOVER。
- 收尾：本技能自己带一份 `Recovery`（同 MaceAir 的落地保护）：穿着鞘翅 → 浅角滑下、落地后按 armorSwap.landDelay 换回胸甲，确认换回才结束。不交给 FlightContinuation（那个只接 MaceAir / FollowLift / DirectFlight 的 run）。
- EngageSlot：`airRunning()` 不算本技能（同 WindLunge），被只自卫打断时照 WindLunge 走 `air.beginRecovery`。
- 缓降：缓降中跳过升高砸（已做）和两个突进（lungeChase、windLunge:entry），本技能照常权重；剩它与地面近战。

## 克制鞘翅重锤（拦截）

- 猎物选择：`Snapshot.threats` 里看得见、不在地上、在滑翔或主手是锤的敌人（threats 本身只收比我高 ≥ 2 格的），取最近的一个当猎物，否则当前目标。读的是已有的表，不另扫。
- 提前点：威胁视图在 t − d 帧，提前量 = (now − frame) + 接触 ETA，按 vel3 匀速外推（滑翔近似直线）。
- 权重：有这样的人时 elytraSpear 权重 × 每兵 `elytraSpear.interceptGain`（中位 6）；它出现那一 tick 算明显事件，立刻重新决策。
- 拦截猎物没有 hurtTime，命中按"越过"判。
- `-Dplayerecho.elytraSpearIntercept=false` 关拦截（只打当前目标、不乘增益）。
- 限制：决策点只在有当前目标时开（EngageSlot 原样），完全没有目标、只有威胁时不起飞（AI 助手代定，保守）。

## 档与习惯（真实化）

档 = 选项档（optionTier）：

| 档 | 提前量 | 瞄准角半径 | 按住时机 |
|---|---|---|---|
| 3 | 物理外推（MaceKit.ahead，按 predictTier）、两次迭代 ETA | 0.25 格 | holdEta |
| 2 | 匀速外推 | 0.4 格 | holdEta |
| 1 | 不外推（瞄现在的位置） | 0.6 格 | holdEta + N(0, 3) |

每兵习惯（`habits.elytraSpear`，GaitDraw 末尾追加节点，各项独立随机流，不改别的抽值）：

| 键 | 缺省 | 分布 | 意思 |
|---|---|---|---|
| use | 0.3 | beta(2, 4) | 开局份额（同 lunge.use 量级） |
| above | 2 | uniform 1–3.5 | 爬升到猎物眼高之上几格 |
| holdEta | 16 | normal 16 ± 3，截 10–26 | 离接触多少 tick 开始按住（≥ 8 才有伤害） |
| rocketBelow | 1.2 | uniform 0.9–1.4 | 水平速度低于它（b/t）补烟花 |
| leadErr | 0 | normal 0 ± 0.15 | 提前量的比例误差 |
| secondPass | 0.5 | beta(2, 2) | 每趟交错后愿意折返的概率，实际还受可用物品和下一趟风险制约 |
| interceptGain | 6 | lognormal 中位 6、σ 0.3 | 看到鞘翅锤手时权重倍数 |

数值全为 AI 助手代定（没有真人长按冲锋录像可量）。

## 开关

- `-Dplayerecho.elytraSpear=false`：候选不进 EngageSlot。
- `-Dplayerecho.elytraSpearIntercept=false`：不拦截。

## 成本

每兵每 tick：只读快照已有的视图（target、threats 至多几个元素）；不扫实体、不扫方块。

## 验收

- 单测：ETA / 提前点、拦截猎物挑选、缓降下的候选过滤、档参数。
- GameTest `ac_elytra_spear`：指挥官离不动的尸壳 30 格，全套装备、强制 elytraSpear、档 3，600 tick 内用长按冲锋（矛伤、命中时在用矛）扎中一次。

## AI 助手代定 / 待作者

- 拦截只在有当前目标时触发；威胁判定接受"在滑翔"或"主手锤"任一。
- 按住期间队友在矛的射线上（spearAllyAhead）就松开：穿刺会扎到队友。
- 第二趟最多 1 次（共 2 趟）。
