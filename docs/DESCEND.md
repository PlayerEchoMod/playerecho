# 下高处（Descend）设计稿

依据：作者 2026-10-26「……处于太高想下来的话考虑珍珠扔到地表 / 落地风弹 / 落地水（如果有水桶）」；同日补充「有鞘翅的也可以直接滑翔下来」「滑翔途中下方有敌人、手里有锤可以顺路砸」（后者已由 P2 接管，§8）；同日裁决「全部按新架构做；瞄准走 B1 的 AimModel」。同日作者先要悬空门改成和地表门同形、随后撤回（「把浮空地狱门的平台加回来」），悬空门保留平台（`NULL_STRIKE.md`），本技能照样处理平台、门框顶、高处边缘；同日作者改了"可以直接跳下"的规则（`NAVIGATION.md` §3.4）。

本文件是 Descend 的唯一设计来源。技能接口与仲裁见 `SKILLS.md` §2–§5；原子动作与连招门槛见 `ATOMS.md`；验收阈值见 `验收记录` §3；悬空门结构见 `NULL_STRIKE.md`。

## 1. 结论

1. 兵站在寻路器找不到安全路径的高处（落差超过直接跳下的规则，`NAVIGATION.md` §3.4）时，按习惯顺序从四种做法里挑第一种可用的下去：**珍珠**、**落地风弹**、**落地水桶**、**鞘翅滑翔**。四种都不可用就按寻路器的跳下规则：平时预计伤害 < 10% 当前血量才跳，紧急时落地后留够血就跳，否则原地等（`NAVIGATION.md` §3.4，2026-10-26 作者改的规则，取代"≤ 6 格、留 10 点"）。
2. 成败来自每档的时机 / 角度误差在原版物理里的结果，不掷骰子。档位挂在原子动作上（`pearlThrow`、`windThrow`、`place`、`glide`、`armorSwap`），档 0 = 基础做法。
3. 全部输入经 `Intent` → `Arbiter` → `InputWriter`：选格、视角（`Aim`，B1 合并后经 AimModel 限速）、移动键、跳、右键、背包界面点格子。没有传送、没有改速度、没有凭空生成物品。
4. 决策代码在 `brain/skill/mobility/Descend`（纯 Java），弹道 / 下落 / 滑翔的原版公式在 `brain/core/Ballistics`；看得见的地形（脚下地面、平台边缘、珍珠落点与弹道是否被挡）由适配器 `brain/mech/DescendProbe` 读进快照 `Snapshot.descend`。

## 2. 机制核对（1.21.11，Yarn 映射后的 minecraft-merged jar，javap）

| 项 | 结论 | 字节码证据 |
|---|---|---|
| 摔落伤害 | `floor((fallDistance + 1e-6 − safe_fall_distance) × 倍率 × fall_damage_multiplier)`，安全距离属性默认 3 | `LivingEntity.computeFallDamage` → `getUnsafeFallDistance`（`ldc 1.0E-6`，`SAFE_FALL_DISTANCE`），`MathHelper.floor` |
| 摔落减伤 | 摔落、珍珠伤害类型都在 `#is_fall` 和 `#bypasses_armor`：护甲值不减，保护附魔减。摔落保护每级 3 点、保护每级 1 点（全身合计），`DamageUtil.getInflictedDamage` 封顶 20 点 / 除 25，最多减 80%。NULL kit 全身保护 IV + 靴子摔落保护 IV = 28 → 封顶 20 → 摔落 / 珍珠伤害 × 0.2 | `data/minecraft/tags/damage_type/is_fall.json`（fall、ender_pearl、stalagmite）、`bypasses_armor.json`；`enchantment/feather_falling.json`（damage_protection 3 + 3/级）；`DamageUtil.getInflictedDamage`（`ldc 20.0f` clamp、`ldc 25.0f`） |
| 珍珠伤害 | 落地传送后 `onLanding()`（摔落距离清零）、`clearCurrentExplosion()`，再受 `enderPearl` 伤害 5.0（经上一行减伤，kit 下 1.0）；5% 概率生成末影螨（`shouldSpawnMonsters` 时）；传送到珍珠上一 tick 的位置（`getLastRenderPos`）；拥有者的连接要开着（Carpet 假人用 `EmbeddedChannel`，开着） | `EnderPearlEntity.onCollision`：`ldc 5.0f`、`ServerPlayerEntity.damage`、`onLanding`、`ldc 0.05f`、`isConnectionOpen`；`carpet.patches.FakeClientConnection` |
| 珍珠弹道 | 出手点 = 眼高 − 0.1；初速 1.5（`Ballistics.PEARL_SPEED`）× 方向 +三轴各一个 `nextTriangular(0, 0.0172275)`（散布 1.0）；再加扔的人的移动速度（在地面时不加竖直分量）。每 tick：竖直速度 −0.03（`getGravity`）→ 全速 × 0.99（水中 0.8）→ 位移 | `ThrownItemEntity.<init>`（`getEyeY − 0.10000000149011612`）；`ProjectileEntity.calculateVelocity`（`ldc 0.0172275`、`nextTriangular`）、`setVelocity(Entity,…)`（`getMovement`、`isOnGround ? 0 : vy`）；`ThrownEntity.tick`（`applyGravity` → `applyDrag` → `setPosition`）、`getGravity`（`ldc 0.03`）、`applyDrag`（`0.99f` / `0.8f`） |
| 风弹 | 出手点 = 眼睛；初速 1.5 × 方向 + 扔的人的移动速度（空中含竖直），无重力、无阻力（`accelerationPower = 0`、`getDrag = 1`）。撞方块在命中点 + 0.25 × 面法线处爆炸，威力 1.2；影响半径 = 2 × 威力 = 2.4（按脚的位置量距离）；击退倍率 1.22 | `WindChargeItem` 生成 lambda（`getEyePos().getY()`）、`POWER 1.5`；`AbstractWindChargeEntity`（`accelerationPower = 0`、`getDrag` 返回 1、`onBlockHit` 的 `0.25d`）；`WindChargeEntity.createExplosion`（`ldc 1.2f`）、`EXPLOSION_BEHAVIOR`（`ldc 1.22f`）；`ExplosionImpl.damageEntities`（`power × 2`、`squaredDistanceTo` 比值 ≤ 1、`onExplodedBy`） |
| 风弹清摔落 | 被爆炸影响的玩家 `onExplodedBy`：记下当时自己的位置 `currentExplosionImpactPos`，爆炸来源是 `WIND_CHARGE` 时置 `ignoreFallDamageFromCurrentExplosion`。落地结算时摔落距离换成 `min(fallDistance, 爆点高度 − 落地高度)`，≤ 0 不扣血。所以在离地 ≤ 2.4 格（爆点离地 0.25）时被自己的风弹炸到，落地摔落 < 3 格，伤害 0；炸到时离地太高（> 2.65）则不在影响范围内，照常摔 | `ServerPlayerEntity.onExplodedBy`（`EntityType.WIND_CHARGE` 比较、`setIgnoreFallDamageFromCurrentExplosion`）；`PlayerEntity.handleFallDamage`（`currentExplosionImpactPos.y − getY`、`Math.min`、`dcmpg ≤ 0 → clearCurrentExplosion`） |
| 落地水 | 水桶右键：物品自己按方块交互距离（`getBlockInteractionRange`，玩家 4.5）从眼睛沿视线射线（只认水源），在命中面外侧一格放水。活物摔落结算 `LivingEntity.fall` 先 `checkWaterState`：落地那一步结束时碰撞箱碰到水 → `onLanding()` 清零摔落距离，不扣血。所以只要落地那一 tick 的移动之前水已经放下就安全，和下落速度无关；时间窗 = 眼睛到落点顶面 ≤ 4.5 格（脚离地 ≤ 2.88）到落地之间的 tick（兵的按键在玩家 tick 开头执行，早于移动）。下落 1.7 格/tick（20 格高）时窗约 1–2 tick。下界（ultrawarm）水会蒸发，不可用 | `Item.raycast`（`getBlockInteractionRange`）、`BucketItem.use`（`SOURCE_ONLY`、`getSide`、`offset`、`placeFluid`）；`LivingEntity.fall`（`isTouchingWater` 为假时 `checkWaterState`）、`Entity.checkWaterState`（`onLanding`）、`Entity.fall` |
| 收水 | 空桶右键对着水源（同一射线，只认水源）收回 | `BucketItem.use` |
| 鞘翅滑翔速度 | 每 tick：`v.y += g(−1 + 0.75 cos²p)`；`v.y < 0` 时 `k = −0.1 v.y cos²p`，把 k 从竖直挪到视线水平方向；仰头（p < 0）时 `k = 0.04 h(−sin p)`，水平减 k、竖直加 3.2k；水平速度向视线方向收拢 10%；最后 × (0.99, 0.98, 0.99)。g = 0.08 | `LivingEntity.calcGlidingVelocity`（`ldc −1.0`、`0.75`、`−0.1`、`0.04`、`3.2`、`0.1`、`0.99`、`0.98`） |
| 鞘翅落地伤害 | 滑翔中每 tick `limitFallDistance`：竖直速度 > −0.5 时摔落距离压到 1。所以只要落地前最后一刻竖直速度 > −0.5，落地就不摔；俯冲不拉起（竖直 ≤ −0.5）则摔落距离一路累积，按摔落伤害结算 | `LivingEntity.tickGliding` → `Entity.limitFallDistance`（`ldc −0.5`、`dconst_1`） |
| 撞墙伤害 | 滑翔中水平碰撞：伤害 = (碰前水平速度 − 碰后水平速度) × 10 − 3（> 0 才扣），类型 `fly_into_wall`（同样 `bypasses_armor`，不在 `is_fall`，摔落保护不减） | `LivingEntity.checkGlidingCollision`（`ldc 10.0`、`3.0`、`flyIntoWall`） |
| 展开鞘翅 | 在空中按下空格的那一 tick（`BotInput` 已照原版做 `checkGliding`）；穿上鞘翅 = 选中鞘翅右键（`EquippableComponent.equip`：身上的胸甲换到手上那一格），或背包界面点格子 | `EquippableComponent.equip`（`withNewHandStack`）；`BotInput.head` 的 `jumpKey.press → checkGliding` |
| 站在悬空门里的出兵 | 传送门冷却期内实体每 tick 在门里会重置冷却（`tryUsePortal` 开头 `hasPortalCooldown → resetPortalCooldown`），所以带冷却出门的兵 / 玩家 / 生物站在门里不会被送走 | `Entity.tryUsePortal` |
| 假人的投掷物速度 | 原版把扔的人的 `getMovement()` 加进珍珠、风弹的速度；服务端玩家的 movement 只由客户端移动包设置（`ServerPlayNetworkHandler.handleMovement`：这一 tick 的位移；这一 tick 没收到移动包时 `onClientTickEnd` 置 0）。Carpet 假人不发移动包，movement 一直是 0：下落中往下扔的风弹只有 1.5 格/tick，比 20 格高处 1.7 格/tick 的人还慢，永远追不上（第一轮 GameTest 落地风弹 0/24）。输入层在每 tick 移动后照移动包补上 `setMovement(这一 tick 的位移)`（`BotInput.tail`，一 tick 超过 10 格的传送记 0）。副作用同真人：移动快时扫击（`PlayerEntity.canUseSweepAttack` 也读它）不触发 | `ProjectileEntity.setVelocity(Entity,…)` 的 `getMovement`；`ServerPlayerEntity.getMovement` / `setMovement(Vec3d)`；`ServerPlayNetworkHandler.handleMovement`、`onClientTickEnd`（`movedThisTick` 为假时 `setMovement(ZERO)`） |
| 假人的落地水 | Carpet 假人不走 `fall()`，`BotInput.tail` 照 `Entity.fall` 结算落地；原版玩家走的是 `LivingEntity.fall`，它在结算前先 `checkWaterState`。补上这一步（经 `EntityAccessor` 调 `checkWaterState`），否则落地那一步才进水的情况（下落快、水在最后一 tick 前放下）照样摔伤（第一轮 GameTest 档 3 落地水 4/6 的失败原因） | `LivingEntity.fall`（`isTouchingWater` 为假时 `checkWaterState`）；`BotInput.tail` |
| 从门里扔珍珠 | 珍珠出手点在门方块里，飞出时穿过传送门会被门传走（投掷物 `canUsePortals` 为真、非玩家传送延迟 0）：普通门按原版送去下界，网络门由 `GateNetwork.decide` 当场定出口，随机送到全服另一扇网络门或被拦下（gate_network_1210 §12.1 第 3、5 条）。所以站在悬空门里不原地扔，先走出门、空中再扔（§4.1） | `ThrownEntity.canUsePortals` 返回真 |

## 3. 触发

`Navigator` 在以下三种情况置"想下去"（`DescendView.wanted`），宿主每 tick 写进快照：

1. 第一阶段、改朝目标格、困住时跳下（按跳下规则，`NAVIGATION.md` §3.4）、第二阶段都没有出路，进入"原地等"（`NAVIGATION.md` §3.2 末条、§3.3），并且目标格比起点低超过 `maxFall`。例：悬空门出口（悬空门的平台离地太高）、门框顶离地 > 6、0.2.0 录像里 48 格高的悬空平台。
2. 找到了完整或有进展的路径，但目标比起点低超过直接跳下的上限，路径步数 > 3 × 水平距离 + 20（绕远路下山）。这时兵照常跟着路径走，Descend 有可用做法就接管。
3. 采纳的是台上的半截路：没到终点、终点仍比目标高出 `maxFall` 以上（11-07 B1，`NAVIGATION.md` §3.3 末段）。兵照着半截路走，"想下去"保留，Descend 有可用做法就接管；没有做法时困住计时不被半截路清零，满 `stuckTicks` 按紧急规则跳下。

"想下去"的兵先犹豫 `descend.hesitate` tick（每兵抽，§5），再选做法；犹豫期间和没有可用做法时，寻路器照旧（原地等 / 跟路径）。

## 4. 四种做法

共同步骤：

- **找出口**（`DescendProbe`）：从脚下一格起在同一高度做 4 邻接洪泛（≤ 256 格、半径 ≤ 12），走得到的格里，旁边一格身体能进、脚下没有地面（往下第一块可站面或水比这里低 > `maxFall`）的就是出口；落点所在列一路是空的。每个出口记：走过去的路点、出口格、落点高度、落点是不是整块可站面（水桶要求）、落点是不是水、离目标的水平距离。选离目标最近的出口（再按路程加 0.3 / 格）。站在门里时出口就是门前、门后两格。
- **走出去**：转向路点（`Aim`），按 W（`Move`，不按疾跑；`Move` 不经 `hazardAhead` 的悬崖拦截，这是有意跳下），到最后一个路点后朝出口格继续按 W，离开地面即进入下落段。
- **下落中看地面**：适配器每 tick 给出脚下那一列的地面高度（人往下看得见的那块）。

### 4.1 珍珠（`pearlThrow`）

- **站着扔**（脚下是地面、不在传送门里）：适配器在半径 `pearl.range[档]` 内按 2 格间距、16 个方向（外加目标本身）找比脚低 > `maxFall` 的可站点，按离目标的距离排序，对前若干个用 `Ballistics.pearlPitch` 求最陡的那条弹道（俯仰从 90° 往上扫，第一个够得着的再二分），再按 0.5 tick 一段做方块射线检查整条弹道不被挡、眼睛到落点视线通（人看得见）。第一个通过的是落点。
- **跳出去扔**（站在门里或脚下没有可站点）：走出去，离开地面后等 `pearl.airDelay[档]` tick，且眼睛已低于原来脚下那块的底面（否则珍珠砸在刚走出来的平台 / 门框底上，开发服实例）、身体不碰传送门，再扔：档 0 竖直往下（ATOMS `pearlThrow` 档 0）；档 ≥ 1 朝出口下方核过的落点按当时的水平、竖直速度求弹道（不按固定俯仰，免得飘出核过的那一列，审计 #3）。按当前朝向预计"珍珠落地的 tick + 3 ≥ 人落地的 tick"时不再等瞄准到位。珍珠先于人落地就传送到地面、摔落清零。
- 时间线：`HOTBAR = 珍珠` + `LOOK = Aim(眼睛 + 单位方向(yaw + ε_yaw, pitch + ε_pitch) × 8)` → 视角到位（视角经 B1 的 AimModel，到位后有几度的漂移，所以"到位" = 偏差 < 4°，或已在 12° 内且这一 tick 不再明显靠近；低头时 yaw 偏差按 cos(pitch) 折算）后再等 `pearl.settle[档]` tick → `MOUSE_R = CLICK` → 等传送（位置跳变 > 2 格）最多 60 tick。没传送、还在高处且有珍珠时最多再扔 2 次。
- 误差：ε ~ N(0, `pearl.aimSdDeg[档]`)，每次扔重抽；落点偏多少由原版弹道决定。档 0 只扔近处（`pearl.range` 8 格）、角度误差大；档 3 可扔 32 格。
- 血量门槛：预计伤害 = 5 × (1 − min(保护点, 20) / 25)；血 + 吸收 − 预计伤害 < `pearl.minHpAfter`（2，作者 11-20：被打残也照扔；赶路珍珠同读这一个参数）不用珍珠；掉进虚空的救命珍珠不看这一门，扔完剩血 > 0 就扔（`Descend.rescuePearlHp`）。

### 4.2 落地风弹（`windThrow`）

- 走出去前选好风弹。下落开始（离地、竖直速度 < 0）那一 tick 用 `Ballistics.windWindow` 按原版运动往后推：在第 k tick 扔，风弹（眼睛出发、1.5 + 人的下落速度、直线）撞地爆炸那一 tick 人的脚离爆点 ≤ 2.4 且还没落地的 k 的区间 [a, b]。计划在 k* = ⌊(a + b) / 2⌋ + ε 扔（计划那一 tick 或之后第一次决策时按；右键被仲裁拒了下一 tick 重按），ε ~ N(0, `wind.timingSd[档]`) 取整。视角一直朝正下方（俯仰误差 N(0, `wind.pitchSdDeg[档]`)）。
- 扔早了：风弹先炸，人离爆点 > 2.4 不受影响，照常摔；扔晚了：人先落地。都由原版结算。
- 落地后结束；风弹的击退顺带减速，不另建模。

### 4.3 落地水桶（`place`）

- 走出去前选好水桶。下落开始时用 `Ballistics.waterWindow` 推出能放水的 tick 区间（眼睛到脚下落点顶面 ≤ 4.5 且还没落地），计划在区间中点（偶数宽取前一个）+ ε 放，ε ~ N(0, `water.timingSd[档]`) 取整；视角看着按当前速度推出的落地格中心（加 `pearl.aimSdDeg[档]` 的瞄准误差），计划时刻到了还要准星打到地面那一格正好是落地格才按（AimModel 漂移几度时水会放到旁边一格）。10-26 前是固定低头角，落点离格边近时准星一直在隔壁格、整段不按（GameTest 种子 204 档 3 六次里两次），改成看格中心。早了射线够不着，什么也没放；晚了已经落地。
- 落地后（脚在水里）等 `water.pickupDelay[档]` tick，低头对准脚下水源，选空桶右键收回。没放成（没在水里）就跳过收水。
- 下界不用（适配器给 `waterAllowed = false`）。

### 4.4 鞘翅滑翔（`glide` + `armorSwap`）

- **穿上**：鞘翅在快捷栏 → 选中右键（胸甲换到这一格）。只在背包里（指挥官 kit 第 9 格）→ 按 E 开背包，点鞘翅（拿起）、点胸甲槽（穿上，胸甲到光标）、点原格（放下胸甲），关背包；两次点之间隔 `swap.clickGap[档]` tick（界面开着时不能动、不能转头，`InventoryScreen`）。在平台上穿好再走出去。
- **展开**：离地后竖直速度 < 0 再等 `glide.openDelay[档]` tick，按一下空格（下一 tick 松开）；3 tick 没展开就再按。
- **飞**：
  - 档 0：一直看着目标落点（直线俯冲 / 滑翔），不拉起。离目标近时角度陡，竖直速度 ≤ −0.5，落地按累积的摔落结算（"粗糙落地"）。
  - 档 ≥ 1：每 4 tick 用 `Ballistics.glide*` 前推选俯仰：候选俯冲角 0–60°（5° 一档），每个都按"一直俯冲到最晚还拉得起来的那一刻再拉起到 −35°（俯冲段俯仰按 5°/tick 跟；拉起那一下按 AimModel 主运动建模：最小加加速度曲线、时长按转头慢的兵算，`Ballistics.FLARE_SPEED`）"模拟，取落点离目标最近、且落地伤害 0 的那个；朝目标转航向。拉起时机 = 模拟出的最晚可拉起高度 + 2 格余量 + ε（规划每 4 tick 一次，每 tick 再按当前实际俯仰、速度核一次最晚拉起高度），ε = |N(0, `glide.flareSd[档]`)| 格（只往早里偏：拉晚了吃掉余量就摔，GameTest 种子 205 档 1 实例）。前方 4 格内有方块挡（撞墙风险）立即拉起。
  - 不放烟花（下高处用不到）。
- **落地后换回**：落地后等 `swap.landDelay[档]` tick，按穿上时的反向步骤把胸甲换回、鞘翅放回原位置（快捷栏：选中胸甲那一格右键；背包：同样三次点击）。

### 4.5 原子档位参数（`skills/descend.json`，AI 助手代定，待测）

| 参数 | 档 0 | 档 1 | 档 2 | 档 3 |
|---|---|---|---|---|
| `pearl.range`（格） | 8 | 16 | 24 | 32 |
| `pearl.aimSdDeg` | 4.0 | 2.5 | 1.5 | 0.8 |
| `pearl.settle`（tick，均匀整数） | 6–12 | 4–8 | 2–5 | 1–3 |
| `pearl.airDelay`（tick，均匀整数） | 6–10 | 4–7 | 2–4 | 1–2 |
| `wind.timingSd`（tick） | 1.5 | 1.0 | 0.6 | 0.25 |
| `wind.pitchSdDeg` | 6 | 4 | 2 | 1 |
| `water.timingSd`（tick） | 1.5 | 1.0 | 0.6 | 0.25 |
| `water.pickupDelay`（tick） | 8–20 | 5–12 | 3–8 | 2–5 |
| `glide.openDelay`（tick） | 6–10 | 3–6 | 2–4 | 1–2 |
| `glide.method` | 直线（不拉起） | 规划 + 拉起 | 规划 + 拉起 | 规划 + 拉起 |
| `glide.flareSd`（格） | — | 1.0 | 0.5 | 0.2 |
| `swap.clickGap`（tick） | 4–6 | 3–4 | 2–3 | 1–2 |
| `swap.landDelay`（tick） | 6–12 | 4–8 | 2–5 | 1–3 |

## 5. 选哪种：每兵习惯

- `descend.order`（12-16 删：11-21 起由 Descents + RouteScorer 取代、没有读取方，`DescendDraw` 不再抽）：原为出兵时按 Plackett–Luce 从权重 {elytra 0.35, pearl 0.30, wind 0.20, water 0.15} 无放回抽出一个排列（AI 助手代定：作者鞘翅锤为主，鞘翅最先；落地水失手代价最大，最后）。运行时取排列里第一个"可用"的做法；不可用的原因只有门控（没物品、在冷却、珍珠血量门槛、没有合适出口 / 落点、下界不能放水、鞘翅快坏了），不按成功率挑。
- `descend.hesitate`：均匀整数 10–30 tick（AI 助手代定，待录像校准"困住到开始动作"的时间）。
- 档位：`tier.pearlThrow`、`tier.windThrow`、`tier.place`、`tier.glide`、`tier.armorSwap`，同 `SKILLS.md` §8.6 的金字塔 + 抖动（tierShift 0，maxTier 3）。为了不改变既有习惯的抽签序列，这几项和上两项用这名兵的另一条随机流抽（种子 = 战斗流种子 ^ 常数），写进同一棵习惯树，`/playerecho unit <兵> habit` 照样能强制。
- 有物品就至少会档 0（ATOMS §1 第 2 条），所以门控里没有"档 ≥ 1"。

## 6. 架构落点

| 位置 | 内容 |
|---|---|
| `brain/core/Ballistics` | 纯计算：摔落伤害与保护减伤、玩家自由下落、珍珠单 tick 递推与求俯仰、风弹 / 水桶时间窗、鞘翅单 tick 速度与拉起规划 |
| `brain/core/DescendView`（`Snapshot.descend`） | 感知：wanted、目标点、保护点、能否放水、门里、脚下地面高度、出口（路点、出口格、落点、落点性质）、珍珠落点（点、yaw、pitch）、鞘翅位置（背包格号 / 快捷栏）与耐久可用、背包界面开着、前方被挡 |
| `brain/core/InvOp` | HOTBAR 通道的新取值：开背包 / 点格子（拿起）/ 关背包；`InputWriter` 翻译成 `BotInput.openInventory` / `clickSlot` / `closeInventory` |
| `brain/skill/mobility/Descend` | 常驻技能（挂法同 `Sustain`）：犹豫 → 选做法 → 分阶段时间线；`active()` 为真的 tick 宿主不跑 legacy 移动段（同 `Sustain` 接管）。band `ESCAPE`（高于命令层与 legacy 段；反射照样能抢通道） |
| `brain/mech/DescendProbe` | 适配器：用 `McBlockGrid` 的分类找出口、洪泛、脚下地面；珍珠落点候选与弹道射线检查；保护点 = `EnchantmentHelper.getProtectionAmount(摔落伤害源)`；只在 wanted 或 Descend 运行时算，珍珠候选每 10 tick 重算一次 |
| `brain/assign/DescendDraw` | §5 的每兵抽取 |
| `Navigator` | §3 的两个触发；找不到路而原地等期间离开等候位置 > 2 格（被传送、跳下去了）就取消等待，落地后马上重新规划 |
| `SoldierHost.Soldier` / `Mace` | 挂 Descend（Sustain 之后、legacy 段之前），建快照时调 `DescendProbe`；指挥官和 `_slicee` 的 `MaceFighter` 各自抽一份档案（原先共用 legacy 档案） |

通道：`MOVE_PLANAR`（`Move`；走出去那几 tick 用 `Drop`：B1b 起输入层对所有按键都做悬崖拦截，`Drop` 表示"决定跳下"，这一 tick 只放开悬崖拦截，危险格、传送门照拦）、`JUMP`、`SPRINT`（恒 false）、`SNEAK`、`LOOK`（`Aim`）、`HOTBAR`（物品 id 或 `InvOp`）、`MOUSE_R`。移动、视角、动作分三捆申请，互不连坐。

可打断性：犹豫、瞄准、走向出口时 `ANY`（目标进了触及且看得见就中止，背包开着先关）；穿上鞘翅之后到换回胸甲之前 `NEVER`（半空不能停、鞘翅不能留在身上）。

失败收尾（审计 #1、#5）：背包操作被仲裁拒了就回退到那一步重做；走不出去、超时、换回胸甲失败时先进 CLEANUP：背包开着每 tick 关、落地后把胸甲换回，再报结果。运行中（以及"想下去"时）宿主不按 LOD 降频，计划的出手 tick 不会被跳过（#4）。

审计器（`PhysicsAudit`）补了三处原版行为的豁免：珍珠传送那一 tick 的帧间位移（`EnderPearlEntityMixin`）；滑翔那一 tick 移动后不乘摩擦（下一 tick 带进来的位移 = 这一 tick 的位移）；穿戴 / 背包点格子 / 水桶换桶把同一份物品换成新对象（上次快照里同种物品那份已空或不在背包里、光标上那份也算进快照）。这一 tick 开头碰着水也豁免水平位移（收水那一 tick 水流的推力已作用）。

视角：只申请 `Aim`，B1 的 AimModel 在仲裁之后统一换成本 tick 实际转到的朝向；到位判断看快照里的实际朝向。滑翔规划里俯冲段按 5°/tick 跟（`Ballistics.PITCH_RATE`），拉起按 AimModel 的 Fitts 时长 + 最小加加速度曲线、取转头慢的兵（`Ballistics.FLARE_SPEED`），否则拉起来不及（合并 B1 后第一次 GameTest：档 1 鞘翅落地摔 3.6；10-26 匀速 5°/tick 模拟下种子 205 / 209 仍摔 2.2）。感知延迟只作用于对手与离散事件；Descend 读的是自身状态与不动的地形，不加延迟。

## 7. 与悬空门的关系

悬空门带 2×3 黑曜石平台、平台下至少 4 格空气（`NULL_STRIKE.md`；10-26 作者一度要求去掉平台，同日撤回，这一版的改形已全部回退）。兵从门里走到平台上，平台离地 > 直接跳下的上限（`NAVIGATION.md` §3.4）时就是本技能的触发 1：在平台上站着扔珍珠，或从平台边走下去用风弹 / 水桶 / 鞘翅。

## 8. 滑翔顺路锤砸（P2 接管）

作者 10-26：滑翔途中下方有敌人、快捷栏有锤时可以转入锤砸。默认锤兵由新 brain 的 ElytraDive 接管；MaceFighter 仅保留 legacy 开关对照。Descend 的滑翔段每 tick 问一次构造时传入的 `DiveHook`（默认恒假）；为真时 Descend 以 `YIELD_DIVE` 结束，鞘翅留在身上交给接手的技能。锤兵宿主已通过 MaceDive 接上此钩子。连招行见 `ATOMS.md` §3「滑翔下地 + 顺路锤砸」；P2 的设计见 `MACE.md` §4.6（锤兵宿主给 Descend 多传一个"胸甲放回的快捷栏格"，士兵不传、行为不变）。

## 8b. 失足下落自救（0.7.3，4o③④）

同一个 Descend 技能多一个入口：不是寻路器想下去，而是已经在空中往下掉（被打下边、走空），按已摔距离 + 离地高度预测的落地伤害 ≥ 当前血量 10% 时，一次下落选一次自救做法：

- 做法：steer（空中按 WASD 拐进剩余下落时间够得着的水，不花东西）、water（落地前放水桶、落地后收回，复用下高处的放水时间窗与收水）、block（落地前在落点放史莱姆块 / 干草块 / 蜘蛛网，同放水的时间窗）、wind（落地风弹）、elytra（空中穿鞘翅滑翔，复用穿脱与拉起）、pearl（按探针解出的弹道扔珍珠：带自己的速度、落在可站面上、比身体早到）。
- 选法（12-16 起，design/fall_rescue.md §5）：去掉身上没有 / 此刻用不了的 → 和直接落一起各算效用（成的概率 × 剩下的伤 + 没成照摔 + 耗材，生命点）→ 偏好低于人群中心的扣使用代价（`needs.json prefCost`）→ 比最好的差 `tieBand` 以内的按偏好抽。偏好的中心在 `defaults.json` 的 `fallRescue.w`（作者可改），每兵乘一个对数正态倍数（`fallRescue.sigma`，出兵时 DescendDraw 接在下高处那条随机流的最后抽，写成 `fallRescue.unit.*`）；偏好 0 最多扣 `prefCost`，不否决唯一能用或明显最好的做法。熟练度只进成功的概率。整个关掉一种用 `fallRescue.disabled`。鞘翅 / 风弹选中了而锤兵的空中恢复手上有那件时交给它做（§5 让位）。还没出手就用不上了（物品没了、冷却、窗口过了）换下一种。
- 不触发：滑翔中、水里、载具、风弹 / 爆炸炸起来的腾空（原版按爆点算摔落）；锤兵（MaceHost、旧 MaceFighter 宿主）关掉，腾空下落是它的正常打法。
- 感知：DescendProbe 在下落时也填快照（`falling`、`fallDamage`、`softNear`、`cushions`）。
- 验收：AC-FALL-4..7、AC-WEIGHT-1..3（验收记录）。

## 9. 验收

见 `验收记录` §3（AC-DESC-1 … AC-DESC-13；4、5 已撤回）；GameTest 场地与结果记录见 `工程说明` §6「Descend」。

GameTest 布置（0.6.0 发版前）：AC-DESC-9 档 0 的靶子在门前地面，兵眼睛到靶子的俯角约 60°；平台挡住眼睛到地面靶子的射线；固定靶子的可见名牌与兵朝向名牌的初始视角，先断言目标已获取，避免依赖随机闲逛走到平台边后才看见。仍走真实的感知、导航、Descend 与原版物理，不放宽 400 tick 和伤害 / 换甲断言。

本次字节码复核（同 §2 的 1.21.11 / Yarn build.6 merged jar）：`LivingEntity.canSee(Entity)` 的 2–12 选 COLLIDER / NONE / 目标眼高，重载的 69–104 做眼睛到眼睛的方块射线，只认 MISS；转头不会绕过平台碰撞。`EntityRenderer.updateRenderState` 在 squaredDistance < 4096 后调用 `hasLabel`；`LivingEntityRenderer.hasLabel` 没有方块射线检查，非潜行可见名牌是允许的线索。档 0 测试只加这个可感知前提，没有注入目标或改技能。原始反汇编见 ENGINEERING 的本次证据目录。
