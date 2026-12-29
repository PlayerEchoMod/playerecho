# 原版输入契约（1.21.11 / Yarn build.6）

本文件是 ROADMAP §7.8b 输入机制的唯一设计来源。新 brain 决定按键，`BotInput` 消费按键；服务器效果只由假人的 `networkHandler.on*(C2SPacket)` 执行，不直接调用 attack / interact / drop / processBlockBreakingAction / onSlotClick / handleFall。纯决策层 `brain/{core,skill,control}` 不引用 Minecraft；Minecraft 适配在 `brain/mech`、输入边界和 mixin。没有新增习惯或技能硬门槛。

## 触发与预期

- tick 的准星先于数字键、F 和左右键更新；保留切格前范围、B1 插值箱与甩准星。视角由既有 AimModel 限速，选格不重新计算当 tick 准星。
- 背包点击属于两 tick 之间的 screen 事件；点击先于关闭。按键顺序为选格、开背包、F、Q、判定正在使用、松右键 / 丢弃左右键，或全部攻击、全部使用，最后持续挖掘。切格 / F 已停止使用时，本 tick 能攻击；Q 不被 using 分支挡住。
- 右键新按下立即使用；持续按住每 4 tick 重复，正在蓄力 / 进食时不重复。冷却中的物品仍发使用包，由 handler 拒绝；每手依次 entity interactAt → interact，或 block，然后 item，主手 PASS 才尝试副手；block FAIL 停止。
- 普通生存左键点空设 10 tick attackCooldown，松左键清锁；创造点空不设锁。刺击用 STAB 与 HandSwing，不设普通点空锁；旁观者不刺击或挥手。持续左键对穿刺武器无效。
- 挖掘进度与 5 次持续更新的冷却只由 `ClientBlockBreaking` 维护。START / STOP 带递增 sequence；ABORT 不带 sequence。位置或物品组件变化时取消旧目标；重复点击同一目标不重置进度。Navigator / PathFollow 只选工具、看目标、按键；旧 Survival 进度和全局预约已删，不把其他兵的内部预约当作可见信息。
- 运动调用共享 vanilla travel。客户端移动缩放、疾跑标志 / lastSprinting、跳键边沿和水中下潜为端口胶水。只松 sprint 键不会停止疾跑；auto-jump 关闭。服务端疾跑由 START / STOP_SPRINTING，潜行由 PlayerInput，展开鞘翅由 START_FALL_FLYING 处理。
- 管理操作（Staging 平台、生成 / 传送 / 无敌，KitEditor 管理按钮的存档与撤销）是游戏规则，不伪装成客户端动作。Staging 不直接清玩家速度；KitEditor 自身就是服务端 ScreenHandler，其真实点击原本已由 onClickSlot 到达，无需重写按钮逻辑。

## 字节码证据

JDK 21：`javap -p -c -classpath <jar> <class>`。Loom 命名 merged jar：
`~/.gradle/caches/fabric-loom/minecraftMaven/net/minecraft/minecraft-merged/1.21.11-net.fabricmc.yarn.1_21_11.1.21.11+build.6-v2/minecraft-merged-1.21.11-net.fabricmc.yarn.1_21_11.1.21.11+build.6-v2.jar`。
SHA256：`8251f1eaa54c945771fcfc0f8ebc353e871391503c9334ef797b3fa59f2a9f29`。下表数值均为方法内 bytecode offset，非源码行号；完整本机输出在 `build/input-audit/*.javap.txt`。MC = `MinecraftClient`；CPE = `ClientPlayerEntity`；CPIM = `ClientPlayerInteractionManager`；SPNH = `ServerPlayNetworkHandler`。

| 动作 | vanilla client 路径与 bytecode citation | 我们的实现（handler / 客户端胶水） | GameTest / 单元测试 |
|---|---|---|---|
| 准星 / 切格前选取 | MC.tick 93、373；CPE.getCrosshairTarget 0–12 | BotInput 固定 tickCrosshair / tickAttackRange，保留公共组件拾取与 B1 插值箱 | spear_crosshair、spear_axe_reach_swap_shield |
| 实体攻击 / 打空 | MC.doAttack 0–97、184–354；CPIM.attackEntity 0–38 | PlayerInteractEntity.attack → onPlayerInteractEntity；客户端减速 / missLock；不复制伤害逻辑 | attack_hit_and_miss_lock；既有近战 / sprint reset |
| 刺击 | MC.doAttack 100–144；CPIM.attackWithPiercingWeapon 0–58 | PlayerAction STAB → onPlayerAction，随后 HandSwing；共享原版附魔 / 穿刺 | spear_charge、spear_full_lunge_no_crit、spear_miss_no_lock、spear_command_gates |
| 挥手 | MC.doAttack 333–353；SPNH.onHandSwing 0–30 | onHandSwing(HandSwingC2SPacket)，主副手准确；不手工重置服务端时钟 | spear_full_lunge_no_crit、attack_hit_and_miss_lock |
| 使用顺序 / 双手 | MC.doItemUse 45–471（entity 140–273、block 276–393、item 394–464） | 每手按顺序调用三个 onPlayerInteract*；只观察 handler 已执行的返回值，不为取结果再交互一次；interactAt 用客户端插值位置的局部 hit | entity_and_offhand_fallthrough、cooled_item_packet_and_offhand、place_and_bucket_packets |
| 右键重复 / 停止使用 | MC.tick 34–51、handleInputEvents 617–698 / 798–829；CPIM.stopUsingItem 0–31 | UseKey；RELEASE_USE_ITEM → onPlayerAction | held_use_repeats_four_ticks、use_shield、use_bow；ClientKeysTest |
| 吃 / 盾 / 弓 / 弩 | MC.doItemUse 394–464；SPNH.onPlayerInteractItem 0–189 | onPlayerInteractItem(hand, sequence, yaw, pitch)，原版持续使用 / 消耗 / 发射；松右键同上 | use_eat（吃完）、use_shield、use_bow（释放）、use_crossbow（装填 / 发射） |
| 烟花 / 珍珠 / 风弹 / 桶 | 同上；MC.doItemUse 276–393；SPNH.onPlayerInteractBlock 0–493 | item / block C2S，不直接生成投射物或放水；投掷继承由 onPlayerMove 的 handleMovement 维护 | use_firework、use_pearl、use_wind_charge、place_and_bucket_packets；既有 Descend / P2 |
| START / STOP / ABORT 挖掘 | CPIM.attackBlock 0–284、updateBlockBreakingProgress 0–411、cancelBlockBreaking 0–138、isCurrentlyBreaking 0–38；MC.handleBlockBreaking 0–151 | ClientBlockBreaking 进度；PlayerAction → onPlayerAction；服务端自行校验范围 / 进度 / 权限 | block_break_progress_and_abort（第 8 tick 完成、冷却 5）；既有导航 |
| 数字键 / 选格 | MC.handleInputEvents 数字键段先于 459；CPIM.syncSelectedSlot 0–45；SPNH.onUpdateSelectedSlot 0–106 | UpdateSelectedSlot → onUpdateSelectedSlot，原版停止使用副作用保留 | inventory_and_hotbar_packets、sprint_collision_use_and_sneak、spear_axe_reach_swap_shield |
| F / Q / Ctrl-Q | MC.handleInputEvents 459–565；SPNH.onPlayerAction 0–317 | SWAP_ITEM_WITH_OFFHAND / DROP_ITEM / DROP_ALL_ITEMS → onPlayerAction | inventory_and_hotbar_packets |
| 疾跑 / sprint-swim | Input.hasForwardMovement 0–18（forward>1e-5）；CPE.canStartSprinting 0–71、canSprint 0–51、shouldStopSprinting 0–43、shouldStopSwimSprinting 0–50、sendSprintingPacket 0–48 | ClientSprint 保留客户端 / 上次发包 / 服务端三份状态；onClientCommand(START / STOP_SPRINTING)；食物 >6 或飞行权限、失明、用物品、姿态、水、碰撞等照 bytecode | keyboard_packets、sprint_collision_use_and_sneak、swim_sprint_and_descend；ClientSprintTest 与既有 reset |
| 游泳（潜泳姿态） | Entity.updateSwimming 0–90（进：疾跑 + 眼睛在水里；保持：疾跑 + 碰着水）；PlayerEntity.travel 14–118（俯仰给竖直）；LivingEntity.travelInWater 0–194；PlayerEntity.updatePose 0–69（放不下时保持 SWIMMING = 爬行） | 游泳驾驶（`SwimControl.drive`，`design/swimming.md` §2）只写前进 / 疾跑 / 跳 / 潜行与视角：深水里按住前进 + 疾跑，偏航对准要去的点、俯仰 = −asin(要的坡度 × 0.196 / k)；几乎正上 / 正下时不疾跑，按跳上浮、按潜行下沉；不疾跑游泳的那一 tick 松前进键停掉潜泳（原版松疾跑键停不下来）。姿态由服务端照疾跑标志自己判，不设速度、不设姿态。接管的那一 tick `BotInput.swimDriven`，SwimRule 不替它按跳 | SwimTest（操纵、气）；GameTest ac_swim_*（swimming.md §7） |
| 潜行 / 移动输入 / 减速 | CPE.tickMovementInput 0–116、applyMovementSpeedFactors 0–68；SPNH.onPlayerInput 0–51 | 只在变化时发 PlayerInput；归一化、0.98、USE_EFFECTS、SNEAKING_SPEED 和方向因子端口；服务端那次 0.98 抵消一次 | keyboard_packets、sprint_collision_use_and_sneak；既有步态 |
| 跳 / 展开鞘翅 / 下潜 | CPE.tickMovement 640–733；PlayerEntity.checkGliding 0–28；LivingEntity.canGlide 0–72、tickMovement 455–477 | JumpKey 上升沿；共享 canGlide 包括载具 / 漂浮效果 / 装备检查；onClientCommand START_FALL_FLYING；共享跳跃冷却；水中 sneak 调共享 knockDownwards | jump_cooldown_and_elytra_edge、swim_sprint_and_descend；既有 Descend |
| 背包 / 容器点击 | CPIM.clickSlot 0–259；SPNH.onClickSlot 0–342 | 脱离实物的 PlayerScreenHandler / GenericContainer / ShulkerBox 镜像算 changed hash 和 cursor hash；onClickSlot 带 syncId / revision / slot / button / type；无 live onSlotClick | inventory_and_hotbar_packets、inventory_handler_rejections、container_screen_clicks、physical_shulker_*、replaced_container_discards_old_clicks_and_close_requests |
| 纯技能实体盒补给 | 同上；挖掘沿用持续左键输入 | InvOp.PLAYER_SWAP仅玩家菜单，SHULKER_QUICK_MOVE校验已观察syncId；MOUSE_L HOLD转持续攻击/挖掘，不直接改方块或盒库存；需求与恢复规则见design/wraith.md §8 | ShulkerRestockGameTests；AC-SHULKER-RESTOCK-1/2/3 |
| 关闭界面 | SPNH.onCloseHandledScreen 0–19；MC.handleInputEvents / Mouse.lockCursor | InventoryScreen 四阶段（观察世界容器syncId，不伪装按E）；切换handler取消旧关闭请求；onCloseHandledScreen；光标返还和合成格处理由原版；关闭时的 10000 attackCooldown 沿用旧模型 | inventory_and_hotbar_packets、container_screen_clicks；ClientKeysTest |
| 移动包 / 摔落 / 投掷继承 | CPE.sendMovementPackets 0–387（阈值 2e-4、20 tick heartbeat、四种 packet）；SPNH.onPlayerMove 631–689 / 1107–1295 | 身体每 tick 只走一次 Entity.move（BotInput 的 travel，等同客户端 CPE.tick → LivingEntity.travel → Entity.move 的碰撞：onGround = verticalCollision && movement.y < 0、horizontalCollision）；ClientMotion 用这同一次的结果填包（位置、朝向、onGround、horizontalCollision），按 sendMovementPackets 的阈值 / heartbeat / 四种包形式发给 onPlayerMove，回放时复用 travel 的终点（reuseTravel）不再碰撞第二次；原版 handleFall / handleMovement 结算摔落与投掷继承；移除 BotInput 手工 fallDistance / onLandedUpon / onLanding / movement 赋值。10-28 起 debug 开着时摔落距离 > 2.5 逐 tick 记 [fall] 行（4m 现场追查） | spear_full_lunge_no_crit；ac_m4_stair_drop、ac_m4_deep_fall、ac_m4_snow_ledge（10-28 现场地形：2 格黑曜石坎 + 一层雪，走 / 疾跑 / 疾跑跳峰值 1.593、不掉血；现场 fall=4.03 尚未复现）；既有 Descend 落水 / 珍珠 / 风弹、P2 摔落 |
| 传送确认 | ClientPlayNetworkHandler.onPlayerPositionLook 41–95；SPNH.onTeleportConfirm 0–128 | 从自己的待确认 PositionLook 取 id，onTeleportConfirm；不直接清 pending，不从目标或服务器隐藏状态做决策 | 放块 / 自然突进；所有 Carpet 输入夹具 |

## 重锤：冷却、下砸、风爆、同 tick 切格 + 攻击（0.7.9，TODO 4s⑦）

出处为 Vineflower 1.10.1 反编译 Loom merged jar（`.gradle/loom-cache/minecraftMaven/net/minecraft/minecraft-merged-8d76583df5/1.21.11-net.fabricmc.yarn.1_21_11.1.21.11+build.6-v2/…-v2.jar`）的**反编译行号**（不是上表的 bytecode offset）。MC / CPE / CPIM / SPNH 同上表；PE = `PlayerEntity`，LE = `LivingEntity`，ARC = `component.type.AttackRangeComponent`，PU = `entity.projectile.ProjectileUtil`。

**一 tick 里的顺序（客户端）**：`MC.tick` 先 `gameRenderer.updateCrosshairTarget(1.0F)`（1877）、再 `handleInputEvents`（1919）；后者里数字键 `setSelectedSlot`（2021–2025）先于左键 `doAttack`（2098–2100）。准星 `CPE.getCrosshairTarget`（1187–1205）按**这一 tick 开头手上那件**的 `attack_range` 组件算：有组件走 `ARC.getHitResult` → `PU.collectPiercingCollisions`（PU 40–49、82–97：从眼睛 + 视线 × min_reach 到眼睛 + 视线 × (max_reach + max(0, 移动 · 视线))，实体箱外扩 hitbox_margin），没打中或没有组件再退回普通准星（实体 `entity_interaction_range` 3.0、方块 4.5）。

**左键（`MC.doAttack` 1725–1781）**：打空锁 `attackCooldown > 0` 直接返回；`PE.isBelowMinimumAttackCharge(手上物品, 0)`（1759–1763，物品有 `minimum_attack_charge` 才生效：长矛 1.0，锤没有）不出手；手上物品有 `piercing_weapon`（长矛）走刺击 `attackWithPiercingWeapon`、不用准星（1745–1750）；否则准星是实体时，**手上物品**有 `attack_range` 才按它再查一次距离（1753–1755）——锤没有这个组件，准星打到谁就发 `CPIM.attackEntity`（437–444：`syncSelectedSlot` 先发 UpdateSelectedSlot、再发攻击包，本地跑一遍 `PE.attack` 与 `resetTicksSince`）；打空设 `attackCooldown = 10`（1768–1772）。

**服务端距离校验**：`SPNH.onPlayerInteractEntity`（1713–1729）→ `PlayerInteractEntityC2SPacket.canInteractWithEntityIn(player, 目标真实碰撞箱, 3.0)`（92–96），攻击走 `PE.canAttackEntityIn`（1933–1935）= `getAttackRange().isWithinRange(…, 3.0)`；`LE.getAttackRange`（2165–2167）取**处理攻击包那一刻**主手（UpdateSelectedSlot 已先到、`SPNH.onUpdateSelectedSlot` 1407–1419）的组件。锤没有组件 → `ARC.defaultForEntity`（min 0、max = `entity_interaction_range` 3.0、margin 0）→ 眼睛到碰撞箱 ≤ 3.0 + 3.0 = 6.0 就收。

**同 tick 长矛 → 锤 + 左键用哪件的距离**：客户端准星按**长矛**。长矛 `attack_range` = (min 2.0, max 4.5, 创造 2.0 / 6.5, margin 0.125, mob 0.5)（`Item$Settings.spear` 207，各材质相同），即眼睛前 1.875–4.625 格的实体（下落时"移动 · 视线"再把上限推远：vy −1.1、俯视 60° 约 +0.95 格）；1.875 格以内长矛射线打不到，由普通准星（3.0）兜底。`doAttack` 时手上已是锤（没有组件，不再查距离），服务端按锤查 6.0。所以有效出手距离 = **长矛的准星距离**（约 4.6 格），比一直拿着锤（3.0）远约 1.6 格。反过来锤 → 长矛同 tick 左键会走长矛的刺击（不用准星）。BotInput 照此：`head` 在切格前固定 `tickCrosshair` / `tickAttackRange`，`click` 用它；GameTest `spear_crosshair` 验 1.875–4.625 与 0.125 外扩，锤兵的用法见 AC-SF-1..3。

**同 tick 剑 / 斧 → 锤 + 左键用哪件的距离**（0.7.9 part 4，AC-SF-6）：1.21.11 原版只有 `Item$Settings.spear` 加 `DataComponentTypes.ATTACK_RANGE`（javap `Item$Settings` 唯一一处，偏移 191–212）；`Item$Settings.sword` → `ToolMaterial.applySwordSettings`、`axe` → `tool` → `ToolMaterial.applyToolSettings`，两者只加 `TOOL`、攻击属性修饰符与 `WEAPON`，没有 `attack_range`（javap 存 `build/vanilla-input-audit/Item_Settings.javap.txt`、`ToolMaterial.javap.txt`；merged jar 同 工程说明 附录的路径）。所以持剑 / 斧时 `CPE.getCrosshairTarget` 直接走普通准星（实体 3.0），同 tick 切锤 + 左键的出手距离 = 普通准星 3.0，和一直拿锤一样；服务端照旧按锤查 6.0。出手条件按手上那件分：长矛看快照 `mace.spearCrosshair`（长矛准星），剑 / 斧看普通准星（快照 `target.crosshair`，AirSmash 的常规出锤路径）。何时出手另按 AC-SF-4 的高度分布。

**攻击冷却与伤害按切格前那件的属性**：服务端处理攻击包（在玩家这一 tick 的 `LE.tick` 之前）时主手已是锤，但属性修饰符要到 `LE.tick` 里的 `sendEquipmentChanges`（2685）才换。`PE.attack`（927–980）读的攻击力（929）与冷却 `getAttackCooldownProgress(0.5)`（932；1765：`(ticksSinceLastAttack + 0.5) / (20 / ATTACK_SPEED)`）都还是长矛的：下界合金矛 1 + 4 = 5（锤 1 + 5 = 6，`MaceItem.createAttributeModifiers` 40–53）、攻速 4 + (1 / 1.15 − 4) = 0.87 → 23 tick 蓄满（锤 0.6 → 33.3 tick）。`ticksSinceLastAttack` 只在 `PE.tick` 发现主手物品种类变了时清零（276–285），同 tick 切过去的这一下不受影响。下落加成 `getBonusAttackDamage` 与伤害类型按**武器物品**（锤）算。

**重锤下砸**：`MaceItem.shouldDealAdditionalDamage` = `fallDistance > 1.5 && !isGliding()`（198–200）。成立时伤害类型 `mace_smash`（`getDamageSource` 203–205），加成 `getBonusAttackDamage`（100–124）：f ≤ 3 → 4f，≤ 8 → 12 + 2(f − 3)，否则 22 + (f − 8)，再加密度附魔每格；`postHit`（59–66）把攻击者竖直速度设成 0.01、记当前爆炸点并 `setIgnoreFallDamageFromCurrentExplosion`；`postDamageEntity`（95–96）`onLanding()` 清零下落距离（砸中免摔落）。下落距离由 onPlayerMove 的原版结算累加（上表"移动包 / 摔落"、AC-FALL-9）；第三方 Carpet Crit Fix 的双算由抵消层撤掉（AC-ENV-2..4）。

**风爆**：`data/minecraft/enchantment/wind_burst.json` 的 `post_attack` 效果，条件是直接攻击者 `movement.fall_distance ≥ 1.5`、不在飞行，在攻击者位置放半径 3.5 的风爆（I 级击退倍率 1.2）；`post_attack` 经 `PE.onTargetDamaged`（970 → 1056–1069）在 `target.sidedDamage` 返回真（961）之后才执行，友伤关着的队友打不出风爆（`水平风弹设计` §1）。

**暴击**（锤也吃）：`bl3 = 蓄力 > 0.9 && isCriticalHit(target)`（948），`isCriticalHit`（1006–1014）= `fallDistance > 0 && !onGround && !攀爬 && !水 && !失明 && !载具 && 目标是活体 && !疾跑`；×1.5 乘在基础伤害 + 下落加成上（950）。

## Carpet 与预测边界

Carpet 1.4.194 依赖 jar 亦已 `javap`，输出 `carpet.javap.txt`：

- `NetHandlerPlayServerFake.sendPacket`（intermediary `method_14364`）offset 0 直接 return；普通 onPlayerAction / onPlayerInteract* / onClickSlot / onClientCommand 继承 vanilla 并可使用。加载门槛不改；自己的落脚区块已加载时合成 PlayerLoaded，走 onPlayerLoaded（原版 markLoaded）。
- `NetHandlerPlayServerFake.requestTeleport`（`method_14360`）0–47 调 super 后仅 syncWithPlayerPosition，不确认。输入 HEAD 对自己的待确认 packet 调 onTeleportConfirm，恢复普通放块与移动路径；不是跳过验证。
- `EntityPlayerMPFake.fall`（`method_5623`）0–8 调 final handleFall，而 vanilla handleFall 又虚调用 fall。`CarpetFallMixin` 只在本 mod 的 onPlayerMove 作用域调用 vanilla super.fall，避免递归；named / intermediary 两个方法名都声明，发布 jar 亦可匹配。
- headless 假人与客户端 travel 共享身体，不能在 handler 里再碰撞 / 起跳一次。`ServerMovementMixin` 只在 ClientMotion 作用域复用刚完成的 vanilla move 终点，跳过重复 jump；其余校验、纠正、落地、统计仍由原 handler 执行，其他玩家不受影响。临时复位位置仅用于把 travel 的前后点交给 handler，不是 AI 传送。
- 所有调用发生在 server tick；交互返回值观察作用域检查线程并支持嵌套恢复。无第二次交互、无反射执行客户端类、无额外 server World 或 dev server。
- 不模拟客户端渲染、网络延迟、双击 W、创造飞行与载具操控；当前 brain 不输出这些动作。菜单预测支持个人背包和普通箱子协议（包括 KitEditor）；其他菜单没有技能入口，拒绝直接修改 live handler。右键用同步 handler 的 ActionResult 驱动 fallthrough，当前动作列表经自动测试；尚未覆盖任意第三方物品各自的客户端预测差异。

## 一次点击和下一拍按住（TAPHOLD1228）

单击使用物品后，玩家可以在下一次按键采样前松开鼠标，再按住右键。输入层把一次点击送进原版的按下队列，不能顺手把下一拍也算作这次长按。例子是第六版带盾 5102 第 9 局，133246 拍换上鞘翅，133247 拍换到盾并保持举盾请求，直到 133250 拍才实际用盾，133254 拍来锤触发图腾。这四拍正好是一次使用后的自动重复间隔。

只改按键边沿的记录。明确的右键单击仍在当拍使用，下一拍如果要求按住，就从一次新的按下开始。连续按住只发一个初始按下，后面仍按原版每四拍自动重复。已有显式按下不再补发。选择槽位失败、正使用物品、界面拦截和重发仍走原检查。不会清原版冷却、提前给盾减伤或添加战术优先级。用换装下一拍开始按住盾、持续使用、连续按住音符盒和锁格对照。

## 后果检查（end_campaign §2.0，AC-MOVE-GUARD-1）

`InputTick.head` 在既有的靠边 / 小跳护栏之后、客户端推出与疾跑判定之前，把这一帧的移动键交给 `InputGuard.check` → `brain/core/MoveGuard`：按原版玩家运动（地面加速 0.1 × 0.21600002 / 滑度³、疾跑 × 1.3、起跳 0.42 / 疾跑跳 +0.2、空中 0.02 / 0.026、重力 0.08 × 0.98、水平 × 滑度 × 0.91、方块碰撞 Y 先 X / Z 大者先、迈步 0.6 的 collectStepHeights、潜行贴边；字节码出处见 MoveGuard 类注释，单元 `MoveGuardTest` 逐 tick 对照）推到落地或 20 tick。脚低于世界底部（`VoidZones.bottom`）、下落 ≥ maxFall + 1 格落在不减伤的地方、身体碰进危险格（McBlockGrid AVOID）= 不安全；依次去掉跳、疾跑（正在疾跑时这一 tick 松 W，原版只松疾跑键停不下来）、前进、侧移，第一组安全的键写出；没有完全安全的一组时，原键会掉 / 摔 / 碰危险格（或原键是起跳且只落在边上）就退而用第一组停在边上（碰撞箱缩进 0.1 后脚下没东西）的键；都不行不干预。潜行在推演里一直按着。这是把键松开，不是替兵加键，也不改身体。

`InputTick.head` 依次同步输入前状态、处理界面和动作、应用移动。准星射线在 `input/Crosshair`，移动轴缩放在 `input/MovementAxes`。

- 按键持续：第 1 tick 按这一帧的键；人在空中时一直按住，回到地上松开滑到停（地面上下一 tick 会重新决定）。带计划落点的帧离地后松开。
- 搭路（`bridgeRun` / `bridgeEdge`：倒退搭路、阶梯、斜搭、越边挂着）不查：执行器按技法自己点潜行、越边那一 tick 放块，悬崖判定本来就放行它，推演里没有之后放下的块和技法的潜行节奏（int087 Q5 回归）。带计划的帧停在边上（EDGE）不算不安全；寻路的计划（走下去 / 跳坑）离地后照旧按住键，下高处的计划离地后松开。
- 计划内的离地：技能申请（`Intent.plan`）或寻路器（`BotInput.guard.plan`）带计划落点（推演落点水平 1.5、高差 1 格内相符才放行不安全的落点）或飞行段（推演模型没有风弹 / 烟花 / 滑翔推力，放行，计数）。跳坑助跑（还没按跳）不查，起跳那一帧查。
- 不查：没有移动键、界面开着、载具、滑翔、飞行、水 / 岩浆里、攀爬、漂浮 / 缓降效果。
- 性能门：3 格内（脚这层）没有不安全落点就不推演（门按方块位置缓存 5 tick）；推演结果在键、朝向、计划、着地不变且位移 ≤ 0.1 格时沿用（最多 5 tick，地形会变）。
- 档位失误：档 1 / 2 每一段连续"要拦"开头按 0.10 / 0.04 × `mistake.scale` 抽一次跳过（AI 助手代定，end_campaign §2.0），档 3 不跳过；GameTest 里 mistake.scale = 0。
- 推演用自己的当前身体（客户端本地预测自己的移动，没有感知延迟）与当前地形。
- 诊断：`/playerecho unit <兵> why` 最后一行列拦下次数、放行分类与最近 8 次（技能、原键 → 改后键、推演落点、计划）；`-Dfakesoldiers.moveGuard=false` 整层关掉（对照）。

## 验收与证据

AC-INPUT-ALL，见 验收记录 §14（开发服指标 AC-INPUT-D1..D6）。

本机测试结果与开发服指标唯一记录在 工程说明「全输入层原版路径审计」。本任务不运行开发服、安装脚本、不升版本；不停止其他任务的服务器。

回归驱动的适配：旧调用者曾把“没有新右键动作”当作继续蓄力，原版输入则会松手。增加新 brain 的低优先级 CrossbowHold，仅在自己已经拉弩且仍有目标时输出 HOLD；显式 RELEASE、回血和反射技能可抢占。ShieldUse 持续输出盾的 HOLD。导航从疾跑转为走路时先松 W 一 tick，再继续 W，而不是把松 sprint 当作 STOP；习惯参数不变。Frame 保存 useHeld，影子执行回滚不泄漏右键。

### 迟感知换甲落空的验收修正

原 P2 夹具在距地约 6.6 格的换甲请求回调中把靶子瞬移 23 格；B1 延迟视图直到距地约 0.9 格才判不可见。onPlayerMove 的原版结算实测 fallDistance≈14.7、原始伤害 11、保护后扣血 2.0–2.2；不能为了旧的“一律≤1”断言减免伤害或偷读目标瞬移。

该负例改为验证 **未触发恢复时实际扣血等于原版公式**，而不是放宽一个固定上限；成功触发鞘翅恢复的样本仍须≤1。已有 `ac_p2_dive_recover` 保留六次及时恢复样本及原阈值。这个修正不证明迟发现的换甲落空也能保命：2.0–2.2 扣血是已知行为，发版继续报告，不称作六次鞘翅救回成功。优先级依据 ROADMAP §7.8/8b 的可感知输入和原版身体，高于在来不及操作时强保低伤。

末轮 bytecode 复核：CPIM.method_41929 0–48 在 cooldown 检查之前构造并返回使用 packet，故冷却中也发 C2S，再 PASS 到副手（专项验证 sequence=1、随后=3）；CPIM.interactItem 0–14 的旁观分支不发 item 包。ArmorSlot.setStack 0–13 会调 onEquipStack，库存镜像显式屏蔽其声音 / GameEvent，服务端实物只在 onClickSlot 内产生一次效果。

外圈等待的按键修正：Crowd 从疾跑切到横移步行时先输出无 W 的一帧 A/D，使客户端确实停止疾跑；之后继续原切向 Steer。只松 sprint 键不是原版的停跑动作，不能靠输入层偷偷松 W。协作权重、人数、等待半径与拒绝优先级不变。
