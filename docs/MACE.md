# 锤兵（P2）设计稿

依据：ROADMAP §8 第 5 步（换成真风弹、真鞘翅、真烟花并进新架构；作者 10-26 改判「强度没要求，能复刻我的烟花起飞切甲切鞘翅俯冲锤就行」：核心验收是复刻这一招 AC-P2-25，强度只照报 AC-P2-21）；ROADMAP §7（像真人按"某种水平的真人会这样"验收；瞄准与转头按 0.5.0 水平验收为够用）；作者 10-26「注意全部用新架构」；ENGINEERING §2 DoD 第 3 条（每个任务单元测试 + GameTest，开发服 AC 在发版时集中跑）；NULL_ARMY.md「士气」（10-26 作者：NULL 永不撤退，个体回血 / 逃生照旧）。

本文件是锤兵（NULL 指挥官 `____X____` 与重锤手 `_slicee`）在新架构里的唯一设计来源。技能接口、仲裁、情境层见 `SKILLS.md` §2–§6；原子动作档位与连招最低档见 `ATOMS.md`；风弹 / 鞘翅 / 珍珠 / 摔落的已核机制与 `DiveHook` 见 `DESCEND.md`；地图锤角色的时序先验见 `LAW 对战角色调研` §3.2–§3.4、§5.3；验收阈值只写在 `验收记录` §10、§11（AC-P2-*）。

写法约定同 `SKILLS.md`：标"AI 助手代定"的数值可回滚、只改数据；标"待测"的格子由 P2 的 GameTest 或发版开发服量出后回写。

## 1. 结论

1. 迁移前的 `MaceFighter`（`src/main/java/io/github/noncontextual/playerecho/MaceFighter.java`，以下简称 MF）及其宿主共 36 项行为（§2）。19 项直接换成新架构的技能；12 项违反物理契约或信息边界（`setVelocity` 起跳、空中修正与待命清速度，`equipStack` 凭空穿脱鞘翅，`startGliding`，凭空生成烟花，伪造风弹免摔，同 tick 换甲出锤，瞬时转头，读服务端 `isBlocking`，不查视线选目标），改为真物品、真按键、只用看得见信息的等价做法；5 项是快照、kit 数据、日志、命令与调度，搬到宿主。默认新路径已合并；旧路径仅由显式 legacy 开关选择，完成证据与未闭合项见 §13。
2. 新技能：`WindJumpSmash`（风弹跳锤）、`MaceSmash`（空中出锤段，所有锤连招共用，含风爆弹起后的连砸 `SmashChain`）、`StunSlam`（斧破盾接锤，MF 的 `stunPending`）、`ElytraDive`（鞘翅俯冲，含背包整理、烟花爬升、换胸甲出锤、再起飞）、`GlideSmash`（下高处滑翔中经 `DiveHook` 转入俯冲）、地面近战回落（复用 C5 的出手技能）、锤兵的 `Sustain`（C6 原样复用）、`AirRecovery`（俯冲落空或被打上天后的落地保护）与 `windJump:escape`（风弹逃生）。长矛射程切斧等后续连招按 §13 的顺序独立启用、测试与提交；作者已明确它是原版客户端机制。
3. 地面走位 P2 时由新技能 `Pursue` 发 NavMove 意图；一套大脑 S5（11-01）起改走士兵近战段那一份（接近、绕位、游击后撤，§4.11），`Pursue` / `NavMove` 删除。目标改用 `TargetSelector`（v06 的 4c 版本：看不见只记最后位置）。锤兵从此不再有透视和每 tick 求最近。一套大脑 S2（11-01，design/one_brain.md）起指挥官与军队 _slicee 的选目标、跟随都走外壳 `BotUnit`（同士兵，§4.11）；S1 把独立重锤手并进外壳后 `MaceSenses` / `Follow` 删除。
4. 机制核对（§3）：重锤加成、密度、破甲、风爆、斧停盾、烟花加速、换胸甲时序全部在 1.21.11 字节码里核过。新发现一条：**风爆的爆炸没有来源实体，会把重锤命中时给的"免摔点"覆盖掉**，所以风爆弹起后的落地按弹起高度结算摔落（录像里锤兵每波挨摔落 67 / 75 次，与此一致）。这是连砸的代价，`SmashChain` 与 `AirRecovery` 按它设计。
5. 强度风险高（§11.3）。MF 的强度大半来自作弊：任意时刻 1.15 格/tick 的起跳、每 tick 0.12 的空中修正、瞬时对准、同 tick 换甲出锤、无限风弹与烟花。换成原版物理后，同样的决策会明显变弱。补偿只能来自真人也会做的事：按射程规划起跳位置、利用风爆连砸、按高度差选鞘翅、斧破盾、更好的出手时机，以及锤兵 kit 的"专精型"档位分布（ATOMS §1 第 3 条偏科）。强度只照报（AC-P2-21，作者 10-26「强度没要求」）；核心验收是复刻作者的烟花起飞 → 切甲 / 切鞘翅 → 俯冲锤（AC-P2-25，按作者录像量节奏）。
6. **迁移前的 kit 缺口及处理**：`_slicee` 在 master 619e8e8 的剧情套装里没有风弹、烟花和鞘翅，旧代码凭空起跳、穿鞘翅。P2 已补上真物品，当前格子与数量见 §4.5.1；运行时仍由 `MaceFighter.equip` 配装。指挥官 kit 的鞘翅在背包第 9 格，第一次起飞前通过真实背包点击准备，见同节。
7. 旧路径对照开关 `/playerecho dev legacy on|off`（P2 加，强度 A/B 用）已在一套大脑 S3（11-01）删除，`LegacyShadow.Mace` 一并删除。S5 删除 `MaceFighter` 单位类（静态工具改名 `MaceKit`，根包）与 `MaceHost` 的宿主部分（剩下的锤战技能装配器改名 `MacePack`）。

6. **2026-10-27 录像修复与三段式重构**（`重锤对局复盘`）：0.6.0 的锤兵全场只打出 2 次锤击，主因是"被连击"计数把摔落算进去且永不清零（满血也一直 ESCAPE）、ESCAPE 没抽中就原地站、下落时瞄准跟不上、鞘翅斜爬越过目标又钳着俯冲角扎地。现在空战归并为一个控制器（拉升 → 瞄准 → 锤击，§4），逃生换成被围残血的风弹 + 珍珠 + 顶着打吃苹果（§4.9），选技能乘熟练度系数（ROADMAP §7 第 6a 条）。完全体规格与未做项见 §4.12，测量记录见 §14。

## 2. 迁移前 MaceFighter 行为清单与去向

行号是 eb4e193 的 MF，除非另注文件。"去向"列的技能见 §4。

| # | 现行行为 | 位置 | 去向 | 处理 |
|---|---|---|---|---|
| 1 | 每 tick 选目标：hunt 在线同维度就锁它，否则 48 格盒内最近的敌人，不查视线 | 158–163、407–432 | `TargetSelector`（v06 4c 版）+ 命令 `Hunt` | 透视与每 tick 求最近删除（ROADMAP §8 第 4c 步）；hunt 看不见时只给大致方向（REALISM 叙事例外第 16 行，SKILLS §3.3，11-01 起外壳一份实现），锁定须观察、听声或被打中，之后按自身记忆 |
| 2 | 敌人判定：敌对生物、`sr.enemy` 玩家、敌对队伍，排除创造 / 旁观 | 435–440 | 外壳 `BotUnit.hostileTo`（独立重锤手：`MaceSenses` 的候选过滤） | S2 起指挥官按外壳的可打判定 + 锁定目标；显式 hunt 走外壳的追猎（同士兵，只给方向） |
| 3 | `Survival.observe`：freshHit、maxHit | 162 | 快照自身事件（已有） | 不变 |
| 4 | 只在 GROUND 模式且着地时回血 / 吃饭 | 166–169 | `Sustain`（C6），门控加"着地、不在任何锤空中段" | §4.8 |
| 5 | 冷却计数：风弹跳 30、俯冲 160（生成时 40）、烟花 28 | 171–173、239、330、372 | 原版物品冷却（风弹 10 tick、珍珠 20 tick、烟花无冷却，§3）+ 习惯里的决策间隔 | L 档常数随 C9 删除 |
| 6 | 无目标时离跟随对象 > 5 格就疾跑跟过去 | 202–206 | 所有单位：命令层 + 士兵宿主的命令段（`legacyCommand`，一套大脑 S4 起锤战组的 tick 也走这一段，`CommandFollow` 删除）+ `Idle`；独立重锤手 S1 起同走外壳 | §4.11；`follow.dist`（默认 5）只剩独立重锤手读 |
| 7 | 着地时先走出传送门 | 201 | `Pursue` 的第一步（`Navigator.leavePortal` 只做判断） | 不变 |
| 8 | 选俯冲：冷却好、水平 > 12 或目标高 > 5、水平 < 64 | 212–215 | `ElytraDive` 的门控与适合度 | 距离线改为习惯 `dive.minDist` 与可见距离 / 高度窗口（§4.5.2），不做完整飞行搜索 |
| 9 | 选风弹跳：水平 < 4.5、冷却好 | 216–219 | `WindJumpSmash` 的适合度 | 可见距离窗口与真实标定（§4.2.2） |
| 10 | 否则寻路走向目标（疾跑，不改地形） | 221 | `Pursue` | 不改地形照旧（锤兵档案 `terrain.willingness = 0`） |
| 11 | 起跳类招式只在地面选，空中继续按 W | 208–209 | 各空中技能的门控"在地面"；空中按键归 `MaceSmash` | 不变 |
| 12 | 风弹跳：瞬时低头 90°、手放风弹粒子音效、`setVelocity(水平 ≤ 0.35, 1.15)` | 226–240 | `WindJumpSmash`：经 AimModel 低头 → 选风弹右键 → Δ tick 后起跳（真风弹，原版粒子音效） | 违反 §2，删除 |
| 13 | 伪造风弹免摔（写 `currentExplosionImpactPos` 与忽略标志） | 247–251 | 删除：真风弹炸到自己时原版 `onExplodedBy` 自己置位（DESCEND §2「风弹清摔落」） | 违反 §2，删除 |
| 14 | 起跳时就把武器格切到锤 | 237、285 | 习惯 `mace.swapLead`（§7）：常拿锤 / 起跳后切 / 出手前一刻切 | 地图锤角色"起跳 +4 tick 才切锤"（lawfight #2）、作者 30/271 次快切（research/atoms §0 第 3 条），一律持锤不是唯一做法 |
| 15 | 空中每 tick 瞬时对准目标眼睛 | 255、260 | `MaceSmash` 经 AimModel 跟踪 | 违反 §7 转头模型（A2），删除 |
| 16 | 空中修正落点：`setVelocity(v × 0.6 + 指向 × 0.12)` | 262–269 | `MaceSmash` 档 ≥ 2 空中按 WASD（原版空中加速度 0.02 / 疾跑 0.026） | 违反 §2，删除 |
| 17 | 出锤条件：下落、fallDistance > 1.5、准星在目标上 | 271–274 | `MaceSmash` 出手步 | 门槛照原版（§3）；每段下落只点一次（A5） |
| 18 | 落地 3 tick 后或 120 tick 超时回地面 | 276–277 | `AirStrike.run` | 鞘翅俯冲未命中时，从首次触地计 3 tick。越过边缘继续下落时不重计，只在触地或入水时交回。重新上升、命中弹起和其他起跳照旧。触地换甲后再次离地时，`Recovery` 复用战斗中的直落判断，脚下未知或危险时保留原有保护。 |
| 19 | 砸中后留在 POGO 模式，风爆弹起后在下一段下落里再砸（连砸） | 271–273、331–332 | `SmashChain`（`MaceSmash` 的续接，§4.3.4） | 风爆弹起是原版机制，保留 |
| 20 | 俯冲起飞：存胸甲、`equipStack(鞘翅)`、`setVelocity(y = 1.0)`、伪造风弹 | 282–294 | `ElytraDive` 起飞：风弹跳或跳跃 → 空中按空格展开；鞘翅从快捷栏右键换上 | 违反 §2，删除 |
| 21 | 第 4 tick `startGliding`；6 tick 后没在滑翔再强制 | 301–302 | 空格边沿展开（`BotInput` 已照原版 `checkGliding`） | 违反 §2，删除 |
| 22 | 超时 400 tick 或目标丢了：转滑翔降落 | 304–307 | `ElytraDive` 的中止 → 清理（滑翔下降 + 换回胸甲，§4.5.6） | 超时改为阶段超时 |
| 23 | 爬升：朝目标上方 18 格看、目标上方 16 格以内放烟花、到目标上方 12 格且水平 < 10 转俯冲 | 309–312 | `ElytraDive` 爬升段；高度进习惯 `dive.cruiseAbove` | 烟花改真物品右键 |
| 24 | 俯冲：看目标眼睛；低于目标 2 格就回爬升 | 313–320 | `ElytraDive` 俯冲段（AimModel）；"过头回爬升"保留 | 瞬时对准删除 |
| 25 | 准星落在目标上：同 tick 换回胸甲、`stopGliding`、出锤，冷却 160，转 POGO | 321–333 | `ElytraDive`：T 选胸甲右键 → T + g（g ≥ 1）出锤（`armorSwap` 档位，§6） | 同 tick 换甲出锤原版做不到（§3 第 6 行），删除 |
| 26 | 降落：朝目标浅角滑，vy < −0.45 抬平、否则低头 20°，离地 2.5 格才收鞘翅 | 341–354 | `ElytraDive` 清理段，复用 Descend 的滑翔规划与拉起（DESCEND §4.4） | 改为 Descend 的规划 |
| 27 | 落地：停滑翔、`equipStack(存的胸甲)` | 356–365 | 清理段：选胸甲格右键（快捷栏），或背包三次点击 | 违反 §2，删除 |
| 28 | 放烟花：凭空生成飞行时长 2、无爆炸的烟花实体 | 367–373 | 快捷栏烟花右键（只在滑翔时生效，§3） | 违反 §2，删除 |
| 29 | 破盾砸：目标举盾（服务端 `isBlocking`）且有斧 → 本 tick 斧、下一 tick 锤 | 378–388 | `StunSlam`：B1a 举盾动画 + r_judge 锁存，间隔按档 | 读服务端格挡真值删除（REALISM §2）；间隔 1 tick 改按档 |
| 30 | 出锤：选锤格左键，原版准星 | 389–399 | `MaceSmash` 出手捆 `HOTBAR = #mace` + `MOUSE_L` | 已合规，搬过来 |
| 31 | 武器回落：快捷栏无锤用剑，再无用斧 | 135–140 | kit 门控：无锤时锤技能 `ready` 为假，地面回落用剑 / 斧 | §4.7 |
| 32 | `equip`：重锤手 kit | 119–132（master 版加了剧情纹饰） | 保留到 C9；P2 补风弹、烟花、鞘翅（§1 第 6 条） | kit 是数据 |
| 33 | `modeOf` 给 DamageLog；debug 日志 | 90–94、183–189、323–326、357–360 | `modeOf` 返回当前技能与阶段名；实际阶段接口与日志边界见 §13 | 不变 |
| 34 | 指挥官每 tick 跟当前首领、追同一 hunt；不听喊话 | BotUnit.java:237–242；NullArmy.java:508 | 命令层（同士兵）/ `Hunt`；喊话、首领先验 S2 起打开 | S3（11-01）起指挥官喊的也投给士兵 / 将军（design/one_brain.md） |
| 35 | 待命时 `Staging.keepStill` 直接清水平速度 | Staging.java:113–117 | 命令 `Hold` 下不按键 | 违反 §2，删除（SKILLS §11.5） |
| 36 | 视角不走 AimModel；LOD 按目标距离降频 | SKILLS §3.4 末条；SoldierHost.java:548–551 | 全部视角经 AimModel（§9）；空中段运行时不降频（同 Descend） | §10 |

## 3. 机制核对（1.21.11，Yarn build.6 的 minecraft-merged jar，javap）

复核使用 Loom 的 `minecraftMaven/net/minecraft/minecraft-merged/1.21.11-net.fabricmc.yarn.1_21_11.1.21.11+build.6-v2/minecraft-merged-1.21.11-net.fabricmc.yarn.1_21_11.1.21.11+build.6-v2.jar`，SHA-256 `9d6998c02770b057912bb020ed2f0ae8f8874bc857a9b0ccdc047a9cb4d5db96`；命令 `javap -classpath <jar> -p -c <下表类名>`。本机完整输出在 `build/p2-evidence/vanilla.javap.txt`，机制结论以下表为准。

DESCEND §2 已核的项（风弹出手与爆炸、风弹清摔落、鞘翅滑翔速度与 `limitFallDistance`、摔落伤害与保护、展开鞘翅、假人投掷物速度补 `setMovement`）照引用，不重复。

| 项 | 结论 | 字节码证据 |
|---|---|---|
| 重锤加成门槛 | `fallDistance > 1.5` 且不在滑翔才有加成，伤害类型同时换成 `mace_smash` | `MaceItem.shouldDealAdditionalDamage`（`ldc 1.5`、`isGliding`）；`getDamageSource` |
| 重锤加成数值 | d ≤ 3：4d；3 < d ≤ 8：12 + 2(d − 3)；d > 8：22 + (d − 8)；再加 `smash_damage_per_fallen_block × d`。例：d = 11 时 25 + 2.5 × 11 = 52.5（密度 V） | `MaceItem.getBonusAttackDamage`（`ldc 3.0 / 8.0 / 4.0 / 12.0 / 2.0 / 22.0`）、`EnchantmentHelper.getSmashDamagePerFallenBlock` |
| 密度 / 破甲 | 密度每格加 0.5 + 0.5 × (级 − 1)，V 级 2.5；破甲护甲有效度 −0.15 / 级。两者同属 `exclusive_set/damage`，一把锤只有一个 | `data/minecraft/enchantment/density.json`、`breach.json` |
| 重锤命中后的自身状态 | 命中时攻击者 vy 设为 0.01；免摔点设为当前位置（已有更低的免摔点就保留），置"忽略这次爆炸的摔落"；`postDamageEntity` 调 `onLanding` 清零摔落距离 | `MaceItem.postHit`（`ldc 0.009999999776482582`、`getCurrentExplosionImpactPos`、`setIgnoreFallDamageFromCurrentExplosion(true)`）；`MaceItem.postDamageEntity` |
| 重锤范围击退 | 被砸目标碰撞箱外扩 3.5 格内的活物（不含攻击者的队友、旁观、驯服宠物、标记盔甲架、创造飞行）水平击退 (3.5 − 距离) × 0.7，攻击者下落 > 5 格时 ×2，再乘 (1 − 击退抗性) | `MaceItem.knockbackNearbyEntities`、`getKnockbackPredicate`（`isTeammate`）、`getKnockback`（`ldc 3.5`、`0.7`、`5.0`） |
| 盾挡重锤 | `mace_smash` 不在 `#bypasses_shield`（该标签只含 `#bypasses_armor` 与环境伤害），举盾生效时整下被挡 | `data/minecraft/tags/damage_type/bypasses_shield.json` |
| 风爆 | 攻击后在攻击者位置爆炸，半径 3.5，击退倍率 I / II / III = 1.2 / 1.75 / 2.2；条件是直接攻击者摔落距离 ≥ 1.5 且不在飞（滑翔或创造飞行） | `data/minecraft/enchantment/wind_burst.json`；`EntityFlagsPredicate`（`is_flying` 读 `isGliding` 与 `abilities.flying`） |
| **风爆覆盖免摔点（机制推导；AC-P2-6 已有 GameTest）** | 风爆的 `explode` 效果没有 `attribute_to_user`，`createExplosion` 的来源实体为 null；`ExplosionImpl.damageEntities` 对范围内每个玩家（含攻击者本人）调 `onExplodedBy(null)`，后者把免摔点改成当时位置，并因来源不是风弹实体而把忽略标志置为 false。攻击处理里 `ItemStack.postHit`（重锤）先于 `EnchantmentHelper.onTargetDamaged`（风爆）调用，所以重锤给的保护被覆盖。结果：风爆弹起后落地按"弹起后的下落距离"结算摔落（命中时已清零）。录像旁证：17:31 / 12:43 锤兵分别挨摔落 67 / 75 次（会话 scratchpad `p2design/macebench2.py`） | `ExplodeEnchantmentEffect.apply`（`attributeToUser` 为假时 `aconst_null`）；`ExplosionImpl.damageEntities`（`getOtherEntities(this.entity, …)`、末尾 `onExplodedBy(this.entity)`）；`ServerPlayerEntity.onExplodedBy`（`EntityType.WIND_CHARGE` 比较）；`PlayerEntity` 攻击后处理里 `ItemStack.postHit` 在 `EnchantmentHelper.onTargetDamaged` 之前 |
| 斧停盾 | 斧的 `weapon` 组件 `disable_blocking_for_seconds = 5`；砸在举着的盾上时盾进 5 × 20 × 盾的倍率（1）= 100 tick 冷却并被放下 | `Item.Settings.axe` → `tool(…, 5.0f)`；`PlayerEntity.takeShieldHit` → `LivingEntity.getWeaponDisableBlockingForSeconds` → `BlocksAttacksComponent.applyShieldCooldown`（`convertCooldownToTicks`、`ItemCooldownManager.set`、`clearActiveItem`） |
| 烟花加速 | 只有滑翔中右键才放出（不滑翔时 PASS）；没有使用冷却。烟花跟随发射者，发射者滑翔时每 tick v += look × 0.1 + (look × 1.5 − v) × 0.5，即向视线方向 1.5 格/tick 收拢；寿命 10 × (1 + 飞行时长) + rand(6) + rand(7)，默认烟花飞行时长 1，所以 20–31 tick | `FireworkRocketItem.use`（`isGliding`）；`Items.FIREWORK_ROCKET`（`FireworksComponent(1, [])`，无 `useCooldown`）；`FireworkRocketEntity.<init>`（`bipush 10`、`nextInt(6)`、`nextInt(7)`）、`tick`（`ldc 0.1 / 1.5 / 0.5`） |
| 换胸甲到出锤至少隔 1 tick | 右键胸甲（`EquippableComponent.equip`，同物品、绑定诅咒时 FAIL）后，同 tick 的 `tickMovement` → `tickGliding` 里 `canGlide()` 为假，滑翔标志清掉；但客户端同一 tick 先处理左键再处理右键（research/techniques R1、R3，`verified_mace` §1），且换胸甲与出锤要选两个不同的快捷栏格，一 tick 只有一格生效。所以 T 右键胸甲、最早 T + 1 出锤；T + 1 时已不在滑翔，`shouldDealAdditionalDamage` 成立 | `EquippableComponent.equip`；`LivingEntity.tickGliding`（`canGlide` 为假 → `setFlag(7, false)`）、`canGlide`；`MaceItem.shouldDealAdditionalDamage` |
| 鞘翅耐久 | 滑翔每 20 tick 扣 1 点（随机一件带滑翔组件的装备）；指挥官鞘翅耐久 III + 经验修补 | `LivingEntity.tickGliding`（`bipush 10`、`iconst_2`、`ItemStack.damage`） |
| 物品冷却 | 风弹 0.5 s = 10 tick，珍珠 1 s = 20 tick，烟花无 | `Items` 注册：`wind_charge` `useCooldown(0.5f)`、`ender_pearl` `useCooldown(1.0f)` |
| 重锤攻速 | 基础伤害 +5、攻速 −3.4（满冷却约 33 tick）；重锤加成不乘冷却（triple_swap §1.1、§1.3 已核） | `MaceItem.createAttributeModifiers`（`ldc 5.0`、`−3.4000000953674316`） |

GameTest的风弹峰高 / 斜扔位移 / 风爆弹起实测见§13；一发烟花能连续砸几次仍按发版录像照报，不把当前成功样本数当固定上限。

## 4. 技能：三段式空战控制器

2026-10-27 起锤兵（NULL 指挥官与 `_slicee`，同一套控制器，只在默认 kit 与档位分布上不同）的空战只有一个控制器 `MaceAir`（`brain/skill/mace/MaceAir.java`）。依据：作者 10-27「所有重锤空战玩法都可以归并为 拉升、瞄准、锤击（有的人会连点增加命中率），中间胸甲还是鞘翅看偏好」。原来的 `WindJumpSmash` / `PearlWind` / `ElytraDive` 三个连招技能拆成可插拔的方法挂在这个控制器下；连招表（ATOMS §3）里的每一行都是"拉升方法 × 下降方式 × 出手方式"的一个组合（§4.5）。录像诊断与修复依据见 `重锤对局复盘`。

### 4.1 共同约定

- **物品**：执行那一 tick 按快照里的格号选（数字键），右键 = `MOUSE_R CLICK`，按住 = `MOUSE_R HOLD`，左键 = `MOUSE_L CLICK`。视角只申请 `Aim`，经 B1 AimModel。不用 `setVelocity`、`tp`、`equipStack`。
- **空中段**：离地到落地不可打断（中止 = 跑落地保护）；宿主在空中段不按 LOD 降频。
- **血量门**：所有拉升方法共用每兵 `windJump.minHp`（MinuteTech「血量 ≥ 16 才起跳」的个体化），珍珠风弹另扣珍珠落地伤害。录像里 `_slicee` 2 血烟花起飞摔死（P5），以前鞘翅没有这道门。（11-06 R7-2 删除起飞门：作者「血量低可以起飞回血啊」，残血飞不飞由需要层定；只挡珍珠拉升落地伤害当场摔死。砸后 / 连砸中的血量门 AC-CHAIN-1 保留，§4.9）
- **状态名**：MaceSlot 对外报 `候选键:阶段`，阶段是 `lift.wind` / `lift.pearl` / `lift.elytra.<子阶段>` / `aim.fall` / `aim.glide.<子阶段>` / `strike` / `recover`。

### 4.2 第 1 段：拉升

| 方法（偏好表键） | 节奏（参照） | 门控 / 适合度（只含机制） | 实现 |
|---|---|---|---|
| 风弹跳 · 换高度（`windJumpSmash:height`） | MinuteTech：T 选风弹、低头、右键；T+2 跳；T+4 切锤；平时看着目标前进 + 疾跑。每兵 `windJump.runUp` 抽中的兵按住 W + 疾跑跑到离目标 `RUN_TO` = 3.2 格再扔（疾跑起跳约 0.3 格/tick，空中再飘 2–3 格落到头上），低头只改俯仰不改朝向 | 有风弹不冷却、头顶 12 格开阔；水平 ≤ 4 格为 1、到 7 格降到 0 | `WindLift.Use.HEIGHT` |
| 风弹跳 · 跑着扔（`windJumpSmash:moving`，0.7.4） | 作者"一边控距跑一边弹起"：绕着目标跑（离 `CIRCLE_R` = 4 格远就斜着往里切、近了往外切，切线方向每趟抽），先跑起来，低头只改俯仰（朝向 = 跑向）、过 pitchGate 当 tick 扔，起跳 Δ 按作者真人局去掉不跳归一（服务端 1 / 2 / 3 = 0.39 / 0.47 / 0.14），起跳前后一直 W + 疾跑；离地后空中 WASD 修到头上。风弹跳的权重一半给它（作者起跳的风弹扔前一 tick 已疾跑 0.45 / 0.57，`WindLift.MOVING_SHARE` = 0.5 AI 助手代定） | windThrow ≥ 2；3–7 格为 1、到 8 格降到 0 | `WindLift.Use.MOVING` |
| 风弹跳 · 斜扔接近（`windJumpSmash:approach`） | 朝身后 75° 下扔，爆炸把人推向对手 | windThrow ≥ 2；3–8 格 | `WindLift.Use.APPROACH` |
| 珍珠风弹 · 竖直（`pearlWind:height`） | Wemmbu / LettuceK：T 抬头扔珍珠，T+k 抬头扔风弹，k 按每兵 `pearlWind.k`（作者 2/3/4，众数 3，n = 277）；珍珠撞风弹传送 | 珍珠、风弹都不冷却，头顶 25 格；≤ 10 格 | `PearlLift`（竖直） |
| 珍珠风弹 · 斜角（`pearlWind:approach`） | 作者只有 1 次，权重再乘 `pearlWind.angled` = 0.05 | pearlThrow ≥ 1；6–18 格 | `PearlLift`（斜角） |
| 鞘翅起飞 + 烟花（`elytraDive`） | 起飞按 `dive.takeoff`：地面 T 跳 / T+1 松 / T+2 展开，或正下方风弹跳后穿鞘翅展开。展开后按距离抽爬升变体（下表） | glide ≥ 1、armorSwap ≥ 1、鞘翅可用；任何距离（11-01 起不看距离窗口与俯冲终点，§4.4.9） | `ElytraFlight` |
| 从高处滑翔下来 | Descend 的 `DiveHook`（§4.6） | glide ≥ 2、maceSmash ≥ 1 | `MaceDive` → `MaceAir.beginFromGlide` |

鞘翅爬升变体（展开时抽一次，`P(陡升) = elytra.steepScale × 作者 P(两段式 | 起飞距离)`，不是硬阈值）：

| 变体 | 做法 | 作者数据（`elyvar` 重算，打到人的烟花序列 n = 59） |
|---|---|---|
| STEEP 陡升两段式 | 烟花俯仰 `firework.steepPitch`（离目标 < 6 格时 ≤ −80°），烟花确认后 1–3 tick、仍以 vy ≥ 0.6 上冲时切胸甲停滑翔，AimModel 转头向下对准目标，停 8–14 tick（且偏差 < 30° 或到 18 tick）后切回鞘翅、空格展开俯冲；切回后先滑 6–12 tick 再换甲 | 份额 0.58；烟花 → 切胸甲 1.3/2/3 tick；停 7.5/11/13.5；切回时俯仰 31/62/75°；转身净 147°（约 6 tick 转完）；切回 → 最后切胸甲 7.5/9.5/22；P(两段式 \| 距离) 0–8 格 0.68，8–16 0.50，16–24 0.45，24–40 0.40，40+ 0.35（≥ 8 格各桶 n < 15，薄数据） |
| DIAG 斜飞赶路 | 爬升俯仰 `firework.climbPitch`（作者 −18°），剩下的水平距离爬不到推杆高度时抬陡；高出目标 ≥ `dive.cruiseAbove − 2`（≥ 6）且视线角 ≥ `dive.angle` 才推杆；正在越过目标或视线角 ≥ 60° 时有 6 格就推；离得近又低于 6 格改 STEEP | 份额 0.15（n = 9，薄）；爬升角 7/20/31°；峰在目标水平 17/26.5/34 格处、高出 10.8/11.6 格 |
| FLAT 平飞补速 | glide 或 firework < 2：平视目标，掉速才补一发 | — |
| NONE 不放烟花 | 风弹 / 珍珠起飞后高度够（高出 ≥ 5 格、水平 ≤ 3.5 × 高度）直接滑向目标；另按 0.14 补烟花 | 作者风弹起飞 86% 不放烟花 |

### 4.3 第 2 段：瞄准 / 下降

| 下降方式 | 做法 |
|---|---|
| 胸甲自由落体 | 风弹 / 珍珠拉升后的默认。`AirStrike` 每 tick 申请 `Aim`；下落中用 `MaceKit.preAim`：瞄"进触及那一刻"目标相对自己的方向（按惯性推自己、档 ≥ 2 按看到的速度推目标，瞄头顶附近），因为 AimModel 在目标角度一直跑开时会每 tick 重新规划，进触及时准星常落后 10–20°（GameTest 实测）。空中移动：档 ≥ 2 按落点预测（自己落到目标高度要 k tick、目标外推 k tick）用 WASD 修正；档 1 看着目标按 W；档 0 不按。按惯性推到落地也到不了触及 + 能补的位移时交落地保护（不硬吃摔落） |
| 鞘翅滑翔 / 俯冲 | `ElytraFlight` 的 dive：视角跟目标外推位置（档 ≥ 2 按接触时间 = 距离 / 自身速度，≤ 15 tick），离得还远且目标本来就在这条线附近时俯冲角至少 `dive.angle`；目标比瞄点高或滑不过去时再放烟花拉升（≤ 2 次，Wemmbu「目标更高就上放烟花」）；贴地还够不着就交落地保护拉起 |
| 鞘翅 + 烟花加速 | 每兵 `dive.boost.use` 抽中的这趟：俯冲中（视角向下、速度 < 1.8、离目标 > 换甲距离 + 6）放烟花加速冲向目标，每趟 ≤ 2 发（作者下冲放烟花 24%，放时视角向下中位 39°） |
| 两段式 | 见 §4.2 STEEP；切回鞘翅后的俯冲同上 |
| 珍珠拉升后穿鞘翅 | 每兵 `pearlWind.elytra`（作者珍珠风弹后 60 tick 内切鞘翅 88%）：传送后空中穿鞘翅展开，再按距离决定直接滑还是补烟花 |

换胸甲（进入第 3 段）：glide ≥ 2 的俯冲由 `DivePlan` 每 tick 按原版物理推演（23 个候选俯仰，转头按 AimModel 的 Fitts 时长，滑翔 / 烟花 / 摔落压 1 的规则照原版）：滑 n tick 再换甲，换甲后第 g tick（g = `armorSwap.g`）起眼睛进触及 2.8 格、届时摔落 > 1.6 格、视线来得及转过去才算能砸；分数够就换，推演连续砸不到时够高放烟花再拉升、不够高交落地保护（"能砸中才俯冲"）。推演无解但已在 `dive.swapDist` 内、按惯性外推能进触及时照旧换。

### 4.4 第 3 段：锤击

- **切锤**：鞘翅换胸甲后下一 tick 起拿锤（作者切甲 → 选锤 1/1/2 tick）；风弹 / 珍珠拉升按 `mace.swapLead`（常拿 / 离地后 `swapDelay` tick / 出手那一 tick）。
- **出手条件**（mace063 起由常驻的 `AirSmash` 反射发，不受空战控制器阶段影响，§4.13）：下落中、摔落 > 每兵 `mace.minFall`（鞘翅换甲后、或离地 < 2.5 格时只要过原版重锤加成的 1.5 格）、看得见的某个敌人（选择器的目标或 `MaceView.others`）在触及内、准星大致在它身上（服务端准星在它身上，或看到的偏角 ≤ 它的角半径，或等 2 tick / 下一 tick 就出触及时偏角 ≤ 25°）、准星下不是自己人、不在滑翔。
- **出手方式**（每兵 `strike.style`，作者 10-27「有的人会连点增加命中率」）：
  - `timed`：准星大致在人身上点一下；打空后隔 4 tick（看见打空、再按）可以再点（0.6.1 是打空即结束本段，10-27 录像整段下落不挥）。
  - `spam`：下落进入目标 5 格内后按每兵 `strike.spamGap`（2–3 tick，约 7–10 CPS）连点，打中为止（11-04 起每次空中出锤都要准星在目标上，盲点分支已删；作者 11-14 承认现状：spam 与 timed 现在行为相同，只剩连点间隔这一条定义）。原版客户端松开左键就清掉打空的 10 tick 攻击锁（`BotInput` 同样），所以连点的上限是人的点击频率；不是每 tick 一发（反面 A5 改为"timed 每段一次；spam 按人的点击频率"）。
- **对手举盾**：斧破盾接锤（StunSlam，下文）与长矛射程切斧（§4.10）是锤击段的子选项。
- **风爆连砸**：打中看得见的敌人后观察到自身向上速度即为弹起：穿过鞘翅的按每兵 `diveRedive.use`（作者 96% 砸后切回鞘翅）切回鞘翅再起飞（回第 1/2 段），否则胸甲续砸（回第 2 段）：档 3 一定接（显式 `chain.use = 0` = 不会），档 2 按 `chain.use`，档 1 减半、档 0 四分之一；弹起那段不做"够不着"判断。残血（< `windJump.minHp`）弹起改走空中逃生（§4.9）。风爆覆盖免摔点的代价照旧（§3）。
- **落地或落空**：落地保护（`Recovery`：鞘翅滑下、落地风弹、照常落地），之后 MaceSlot 在决策点重选：再拉升或地面近战。

### 4.4.1 StunSlam（斧破盾接锤）

SKILLS §4.7 StunSlam 的规格照用，这里只写 P2 的落地差别。

- 门控（ATOMS 连招「风弹跳破盾锤」：axeBreak ≥ 2、quickSwap ≥ 2）：快捷栏同时有斧和锤；本段下落里看见对手举盾满 r_judge tick（用的是看得见的举盾动画 `raising`，不是服务端格挡真值，MF #29 删除）；自己在下落；预测出锤 tick 时 `fallDistance > 1.5` 且未着地；斧击时准星在目标上；本兵在对手头朝向正面 180° 内（盾只挡这一侧，1b AxeBreak 的同一前置）。
- 时间线：A：一捆 `HOTBAR = #axe + MOUSE_L`（斧步 NEVER，1 tick）；A + 1：`HOTBAR = #mace`（NEVER，1 tick）；A + g：`HOTBAR = #mace + MOUSE_L`。g 按 `axeBreak` 档（§6）。斧空挥（回报没打中）→ 客户端 10 tick 攻击锁，本次结束（triple_swap §3.3）。
- 档 ≤ 1 的兵或门控不成立：`MaceSmash` 照常出锤（被挡）。MF 的"人人都会、间隔 1 tick"改成按档，这是行为变化，强度影响在 AC-P2-21 里照报。
- 地面版（对手举盾、自己在地面）不在本技能：归 1b 的 `AxeBreak`（地面回落，§4.7）。

### 4.4.9 拉升方法的优先次序（作者 11-01 裁）

作者原话：「烟花适用任何空战，风弹其次，珍珠风弹应该概率最低」；同日：「烟花最好拉到敌人更高的地方」。

- **偏好次序**：鞘翅烟花 > 风弹跳 > 珍珠风弹。每兵 `mace.opener` 份额按这个次序重抽（均值：鞘翅 0.60、风弹跳 0.30、珍珠风弹 0.10，AI 助手代定；个体分散保留），已有习惯的其他抽值不变。
- **鞘翅适用任何空战**：鞘翅起手的几何门（目标水平距离窗口等）不再把它排除；只保留物品门（快捷栏有鞘翅、烟花、胸甲）与档位门。目标在高处（龙）也能用。
- **"最高整数档优先"只在同一组内比较**：空战拉升之间按档比、地面招式之间按档比，空战组与地面组 / 追击之间按 engage.air 权重比，不按档。录像 11-01 20:14 里地面近战（挥砍档 2）和追击（追击档 2）被空战拉升（档 3）整组挡掉，指挥官只能一直往天上拉。这一条修正了 10-31 Q8（k = 0）的适用范围：作者 11-01 次序裁决要求偏好真正起作用，AI 助手据此代定。
- **爬升高度**：鞘翅俯冲前的高度 `dive.cruiseAbove` 对大型目标（龙）提高到"高出目标 ≥ 20 格"，对玩家维持原值；锤的伤害随下落高度增加。

### 4.5 方法组合表（ATOMS §3 连招行的落点）

| 连招（ATOMS §3） | 拉升 | 下降 | 锤击 |
|---|---|---|---|
| 风弹跳 + 锤砸 | 风弹跳 · 换高度 / 斜扔 | 胸甲自由落体 | timed / spam |
| 风弹跳 + 剑 / 斧 / 矛快切锤砸 | 同上 | 同上 | 出手捆同 tick 从来源武器切锤（AC-SF-5 每兵主秒切武器；原 `quickMace`） |
| 竖直 / 斜角珍珠风弹 | 珍珠风弹 | 胸甲自由落体，或穿鞘翅滑翔 | timed / spam |
| 风弹跳 + 鞘翅滑翔 + 换胸甲砸 | 鞘翅起飞（风弹） | 鞘翅俯冲（NONE / FLAT） | 换胸甲 → 锤 |
| 鞘翅烟花爬升俯冲 | 鞘翅起飞 + 烟花 | 鞘翅俯冲（DIAG / STEEP 两段式，可加速、可再拉升） | 换胸甲 → 锤，砸后切回鞘翅 |
| 烟花鞘翅 + 快切破盾锤 | 同上 | 同上 | 换胸甲 → 斧破盾 → 锤 |
| 风弹跳破盾锤 | 风弹跳（对手举盾时按 `windJump.shieldLow` 只扔不跳） | 胸甲自由落体 | 斧破盾 → 锤 |
| 矛射程切斧破盾再锤 | 任一 | 任一 | 长矛预选 → 斧 → 锤 |
| 密度 / 破甲命中换锤 | 任一 | 任一 | 命中那一下切另一把实际锤 |
| 滑翔下地 + 顺路锤砸 | 从高处滑翔（Descend） | 鞘翅俯冲 | 换胸甲 → 锤 |

> 已由 docs/design/param_layers.md 取代（待作者批后生效）

选择（一套大脑 S4 起，design/one_brain.md §3）：Engage 决策点（`MaceSlot`）按选招三步（能不能用 → 最高整数档 → 偏好）在空战组与地面组里选：空战组每项的偏好 = 每兵开局份额（`mace.opener` 四项 elytra / windJump / ground / pearlWind，珍珠风弹斜角是 pearlWind 的子选项 × `pearlWind.angled`）、`lunge.use`、`windLunge.entry`；近了时空战组 × `engage.air`、地面组 × (1 − `engage.air`)；`pearlWind.use` 退役。熟练度系数已由选项档取代（param_layers §4.2）；下降方式与出手方式是方法内的每兵习惯。

### 4.6 GlideSmash（下高处滑翔中顺路锤砸）

滑翔中，普通下降（`Descend`）和跟飞（`FollowLift`）都通过 `MaceDive` 判断能否顺路俯冲。每次滑翔按 `glideSmash.use` 抽一次，要求 glide ≥ 2、maceSmash ≥ 1，快捷栏有锤和胸甲，目标可见、在前方 60° 锥内、低于自己至少 4 格，且预计能落到目标附近。接手方拿到实际移动和视角控制权并确认交接后，原动作才放手。普通下降记录 `YIELD_DIVE`，跟飞记录 `FollowLift.yieldedAt()`。AC-P2-10 检查开关能否控制交接，命中另计。

### 4.6b 下落中鞘翅 → 秒切甲顺手打（作者 11-01 提，待实现，排在 end_campaign §2.9 之后）

作者原话：「有些士兵应该习惯下落时鞘翅然后秒切甲顺手造成伤害吧？」

- **谁会**：快捷栏有鞘翅和胸甲的任何兵，不限锤兵。kit 里带鞘翅的有 LettuceK、elytramacer、elytraspear、TheG0DofWar、Leow0ok、FerreMC、the_Oroboros、Marlowww、cinder:captain、JamatoP、wraith、`fac:_________`。会不会用、多常用，按每兵习惯 `glideStrike.use`（分布 × 档位，档 0 不会）抽，符合 [[随机分布 × 技能等级]] 的规矩。
- **什么时候**：任何下落都算，不只 Descend 下高处。被打飞、风弹跳、走下台阶、§2.9 自救后都可以触发。条件是看得见的敌人在下方前方 60° 锥内、低于自己 ≥ 4 格。
- **怎么打**：展开鞘翅滑向目标，按 `DivePlan` 推演换甲时刻，切回胸甲，然后按手上武器出手：
  - 有锤：走现有的 `MaceAir.beginFromGlide`（§4.6）；
  - 剑 / 斧：下落暴击（原版下落中攻击即暴击）；
  - 长矛：保持滑翔速度直接冲刺刺击（原版长矛伤害随速度增加，不切甲），细节等读原版长矛代码后再定。
- **安全**：打完脚下是虚空或会摔死，按 end_campaign §2.9 再次展开鞘翅自救。没有烟花时，只在落点安全的情况下才切甲。
- **验收**（待写进 验收记录）：GameTest 里带鞘翅、无锤的剑兵从高台下落，下方站一个目标。按习惯抽中的那部分兵完成"鞘翅 → 切甲 → 暴击"，命中率照报；档 0 的兵不做。另外照报误伤自己（摔伤）的次数。

### 4.7 地面近战回落

> 已由 docs/design/param_layers.md 取代（待作者批后生效）

- 情境 ENGAGE 里没有可用的空中候选（没风弹、风弹冷却、头顶不开阔、档位不够、血量低于 `windJump.minHp`）时，复用 C5 / 1b 的出手技能：`critTiming`、`sprintHit`、`plainHit`、`axeBreak`（地面对举盾）。武器是习惯 `mace.groundWeapon` ∈ {axe, mace, sword}（按 kit 里有的取，§7）。锤当普通武器砍就是 `maceSmash` 档 0 的 `tier0Fallback: plainHit`（SKILLS §7.1）。
- 出手时刻 k 按武器读 `attack.clickK.<武器>`（SKILLS §8.6）。重锤没有录像数据，新增 `attack.clickK.mace`：μ = 34 + N(−1, 1.5)，τ ~ LogNormal(ln 5, 0.4)，截断 [12, 60]（AI 助手代定：满冷却约 33 tick，形状借斧；待录像测）。
- 侧移、举盾：锤兵 kit 没有盾，`ShieldUse` 门控为假；`Strafe`、`KeepRange` 照挂（档读本兵 `tier.<id>`）。
- MF 没有地面近战（它在地面只走路和选招，#9–#10），所以这是新增行为；它只在空中手段不可用时出现，不改变有风弹时的选招。

### 4.8 回血 / 进食（Sustain）

- `Sustain` + `Eat`（C6，SKILLS §4.7、§6.1、§6.3）原样挂在锤兵宿主上，`healAt`、`heal.moveWhileEating`、`heal.facing` 等每兵抽（§8.6）。
- 额外门控（MF #4）：着地，且没有锤技能处在空中段或俯冲（鞘翅穿在身上）。空中技能可打断时，HEAL 情境的切换在当前空中步骤结束（≤ 3 tick）后生效，但吃要等落地。
- 锤兵 kit 的回血物：金苹果（第 2 格）、牛排（第 8 格），与士兵同一套选择器。

- **滑翔中吃（11-01 作者「在一些滑翔的时间里完全可以吃金苹果」，待实现，排在 end_campaign §2.9 之后）**：现状是士兵按每兵 `airEat.glide` 习惯可以边滑边吃（AC-AIREAT-1；原版滑翔不挡用物品），锤兵却吃不了，因为锤模式的 Sustain 在锤技能空中段、AirRecovery、Descend 进行时整个冻结（`SoldierHost` 锤列表的 Sustain 挂载门）。改为：鞘翅已展开、血量 ≤ healAt，并且 `DivePlan` 推演出接下来"吃完所需的 tick"内不需要放烟花、不换甲、不出锤（吃时右键被占，切格就打断吃）时，按 `airEat.glide` 习惯在滑翔段里吃。适用的段：DIAG / FLAT 赶路、NONE 滑向目标、§2.9 自救飞回、Descend 滑翔。不适用：STEEP 两段式、俯冲推杆后、烟花爬升中。吃被打断（必须放烟花保命时）以保命优先。

### 4.9 逃生与落地保护

- **被围残血逃生**（`escape:windPearl`，`brain/skill/escape/WindPearlEscape.java`，士兵有风弹和珍珠时可同样挂载）：作者 10-27「风弹竖直跳 3 格以上 → 空中背向敌群扔珍珠 → 扔完就开吃，顶着伤害吃」；LettuceK / Wemmbu 的逃生是朝对手侧后约 110° 扔珍珠、面朝对手退着吃。门控：ESCAPE 情境（残血或被对手连击且近）、被围（6 格内看得见的敌人 ≥ 2 且 4 格内 ≥ 1，或被连击且 4 格内有敌人）、快捷栏有金苹果、有珍珠或风弹且不冷却；珍珠落地伤害（kit 保护后约 1 点）扛不住就不扔。按每兵 `windJump.escapeUse` 抽。时间线：低头选风弹 → T 扔、T+2 跳 → 离地 ≥ 3 格或开始下落时转向"面对敌群重心转 ±110°"（取落点离最近敌人更远的一侧），按 `Ballistics.pearlPitch` 解落在本兵 `escape.pearlDist`（U[18, 24]，0.7.9 起，AC-PE-5）格外的俯仰右键珍珠 → 下一 tick 起选金苹果按住右键，空中、传送、挨打都不松（原版受伤不打断用物品；图腾换手由常驻 `TotemSwap` 照旧抢），落地后面朝敌人按 S 退。没有风弹：站在地上直接扔珍珠再吃；没有珍珠：风弹跳后照样吃（鞘翅滑走未实现）。没抽中或用不了：照常打（地面近战或再拉升），不原地站着（P2）。
- **"被连击"只数对手的命中**（P1）：锤兵宿主自己维护计数，摔落、着火、烟花与自己的风弹不算；自己打中或 `escape.comboWindow`（40–80 tick）内没再挨对手打就清零。以前计数只在自己近战打中时清零，锤兵几乎打不中，满血也一直在 ESCAPE。
- **AirRecovery**：band ESCAPE 的常驻技能。在空中、没有锤技能管这段、按 `FallModel` 预计落地伤害 ≥ `recover.minDamage` 时：①鞘翅在快捷栏、glide ≥ 1、离地 ≥ 6 格：穿鞘翅 + 空格边沿展开，滑翔规划落地、拉起、换回胸甲；②风弹可用：落地风弹（`Ballistics.windWindow`）；③照常落地。落空后约 2 点的落地伤害可以接受（作者 10-27「2 血应该也没关系」）。

- **致死下落反射**（11-01，作者「这些状态机的修复也可以用于主世界空战」）：脚下无地 / 摔死 / 落岩浆或虚空时，带鞘翅 + 烟花的锤兵不论处在哪个空中阶段都穿鞘翅 + 烟花飞回落脚点，可衔接俯冲砸。规格唯一来源 = `末地作战设计` §2.9（不分维度）。

### 4.10 长矛射程切斧（reach swap）

长矛组件与切格前准星的原版机制统一见 `SKILLS.md` §2.1、合法性见 `REALISM.md` §2；本技能已按 §13 后段 (b) 实现，门槛见 `ATOMS.md` §3。

### 4.11 地面走位、跟随与选目标（地面走位与感知）

- 地面走位（一套大脑 S5，11-01）：有锤的单位与士兵走同一段近战段（`BotUnit.melee`，`legacyMelee`，MAIN band）：Engage 在地面组或直接追击（`EngageSlot.approach()`）、没有空战技能 / 换装 / 逃生 / 空中回正在跑时，这一段负责接近（外壳 Navigator 带步态与留暴击）、看不见时去估计位置找、人多时绕位（COLLAB §12）、出手后的游击后撤（命令层窗口，`commandStep` 按键）；近战段不按剑 / 斧换格，武器由 Engage 地面组按本兵地面武器习惯拿（`MeleeSkill.mainWeapon`）。原来的 `Pursue`（NavMove 整捆）删除。锤兵不改地形（MF #10），所以 MINE / BRIDGE / PILLAR 动作恒不出现。
- 跟随（一套大脑 S2 / S5）：有锤的单位没有自己的跟随技能。宿主每 tick 调外壳 `BotUnit.begin` 跑命令层（同士兵：每兵站位、站格、驻扎 / 巡逻 / 攻击锚点、归队；空中技能占着时命令层按交战算），没有目标时近战段置命令段的门，命令段（`legacyCommand`，COMMAND band）跑外壳的 `follow`：去阵位、跟首领过门、听到喊话转头，在阵位闲着 / 归队前停顿时置空闲门，`Idle` 以命令层的阵位（驻扎到站格时为站格，闲逛半径按站格格距缩）为中心。下高处的"想下去"信号读外壳的 Navigator。命令段这一 tick 走了哪一支记在 `BotUnit.followBranch`（`/playerecho why`、GameTest 诊断）。
- 选目标（S2）：所有单位读外壳 `BotUnit.Targeting`（全参数 `TargetSelector`，SKILLS §6.10：首领先验、喊话、`assistRange`、防扎堆 `CrowdRule` 的换目标；看不见的攻击者经判断性反应进候选 = 外壳的 `hitLatch`；隔墙名牌 `targetLabelOnly`、记忆的估计位置 `unseenBelief`），敌我按 `BotUnit.hostileTo`（可打判定 + 锁定目标）。有锤的 tick 左键都算出手（打中的人照 XHAIR 交给选择器）；锤兵空中技能占着时追打不缩距离也算进展，不按不可达丢目标。目标以外的人（`MaceView.others` / `allies`，含刚看不见的 3 秒短时记忆）有锤时由 `OthersView` 填，没锤的士兵残血时由 `BotUnit.othersView` 填（两份实现未合，见 AC-BRAIN-S5）。

### 4.11b 跟随时飞上高处（AI 助手 11-01，hotbar-flicker 交回后补）

现状：锤兵走路不改地形（`edits = !hostMace`），首领站上高台时，锤兵只能报"到不了"（hotbar-flicker 65cdbf0 的过渡做法）。风弹跳、珍珠风弹、鞘翅起飞都挂在交战入口上，必须有敌人目标，没有"不打仗时飞上去落稳"的能力。真人锤手跟队友上高处就是飞上去，按"先做最好的一版"（feedback 11-01）补上。

- **触发**：跟随 / 集合 / 驻扎站位（命令层给的目标）比自己高 ≥ 3.5 格，并且只走路找不到路（寻路第一阶段失败，或部分路终点没有更接近目标高度）。
- **方法**（按物品可用性取第一个，档位只影响执行精度）：
  1. **鞘翅 + 烟花**：原地起飞（跳 → 展开 → 烟花），爬到落点上方 3–6 格，滑向落点，落点上方 ≤ 2 格时换回胸甲落下（或保持滑翔贴地降落，按每兵习惯）。落点 = 首领所在台面连通区域里离首领 2–5 格、没人站、至少 1 × 1 实地、头顶 2 格空的格；多名锤兵按"已选人数"分散。
  2. **风弹跳**：高度差 ≤ 一次风弹跳可达（约 7 格）且落点在 4 格水平内，原地低头扔风弹起跳，空中转向落点。
  3. 都不可用：报"到不了"（现行做法）。
- **安全**：全程走输入层，§2.0 后果检查与 end_campaign §2.9 致死下落反射照常生效；落空就按 §2.9 自救后再试，连续 3 次失败报"到不了"。
- **不占用交战入口**：这是走位，不是出手；途中看见敌人照常转入交战。
- **验收**：AC-HOTBAR-1 ②改为"锤兵指挥官 600 tick 内全部落到首领台面上、频闪 0"（原"报到不了"是过渡）；另跑主世界 25 格高台与末地返回门高台两个场景，照报每名的方法与用时。

### 4.12 完全体规格（作者 10-27「用原版机制做出重锤手完全体，再考虑削弱」）

完全体 = 所有空战原子档 3、所有方法可用、按效果选。削弱是另一层：低档在同一张档位误差表（§6）上加时机 / 角度误差、少几种方法、决策慢一点；熟练度系数（第 6a 条）与每兵习惯照旧。只用原版机制与输入：视角经 AimModel，真物品，不用 `tp` / `setVelocity` / `equipStack`，所有动作走原版 C2S 处理（docs/INPUT.md）。

| 段 | 完全体应有的做法 | 现状（2026-10-27） |
|---|---|---|
| 拉升 | 助跑风弹跳；竖直珍珠风弹（k 与传送高度见 §3 / 后段 (a)）；鞘翅陡升两段式 / 斜飞赶路按距离选；高处滑翔接手 | 已实现（§4.2） |
| 下降 | 两段式胸甲 ↔ 鞘翅；需要时烟花加速；空中再拉升；瞄预测的接触点 | 已实现（§4.3）；移动目标的鞘翅命中率仍低（§14） |
| 锤击 | 瞄预测接触点；作者换甲节奏；对盾斧破盾 / 长矛射程切斧；按下落距离选密度 ↔ 破甲（暴击约 5.3 格、非暴击约 8 格持平） | 前三项已实现；密度 ↔ 破甲现按每兵 `attrSwap.use` 在命中时切另一把，**未按下落距离选**（待做） |
| 连砸 | 风爆弹起续砸 / 切回鞘翅再起飞 | 已实现 |
| 逃生 | 风弹跳 3 格以上 → 珍珠 → 顶着伤害吃 | 已实现（§4.9），鞘翅滑走的分支未做 |
| 防锤 | 别的锤兵俯冲时让开落点或朝他举盾（LettuceK：25 格内对手下落 ≥ 5 举盾，离开 15 格放下） | **未实现**，列入 SITUATIONS.md 候选 |
| 空对空 | 从上方俯冲砸正在滑翔 / 下落的目标 | 未专门处理（目标在空中时照常按瞄准规则出手，未做空中拦截规划） |

强度只报告（AC-P2-21），但要跟踪：GameTest 记每次起飞的命中（静止靶、横移真人假人，档 3 与档 1），发版批次加开发服对战（AC-P2-35）。

### 4.13 mace063 结构调整（2026-10-27，架构审计 scratchpad `mace_arch_review.md`）

0.6.1 录像（09:04、09:26）的蠢点是结构性的：选一个"方法"跑一条带硬门的顺序计划，门失败落到"什么也不做"，出锤只在计划内。改成：

- **出锤反射** `AirSmash`：常驻、`Band.STRIKE`（REFLEX 与 ESCAPE 之间），条件见 §4.4；空战控制器（`AirStrike`）不再发锤的左键，只管斧破盾两拍、预瞄、空中 WASD、平时拿什么、连砸判定。地面近战（MainSlot）在没有宏运行、目标在触及或 3.5 格内时每 tick 开着。
- **规则表每 tick 重判**（`EngageSlot`）：近 = 地面近战，否则追；宏（拉升）按无记忆的风险率开抽签（每 tick 1 / `mace.decideEvery`），换目标、进突进窗口、挨敌人打、宏结束后 decideGap 当 tick 必抽；宏失败不冷却。兜底通道（subPriority −2，只填空）：手上不是武器就切回武器；目标出了视野就转回去看它；没有目标且视角朝天 / 朝地就放平。
- **宏变短**：风弹低头过 82°（档 ≥ 2；档 1 72°、档 0 62°）当 tick 就扔，等扔时手上拿武器，到位 8 tick 没扔出去就放弃；档 ≥ 2 的起跳时机按作者真人局抽（owner_struct：相对客户端扔 Δ = 0 / +1 / +2 / 不跳 = 0.36 / 0.43 / 0.13 / 0.08；服务端口径晚一 tick，即服务端 Δ = 1 / 2 / 3 / 不跳）；珍珠转头 30 tick 放弃（0.6.1 是 60）。没有照"一边控距跑一边弹起"保留横向速度起跳：`ac_m3_windjump_timing` 实测带 0.3–0.5 格/tick 横向速度低头扔，峰只有 4–7 格（n = 6）。
- **下落 → 锤在手上**（owner_struct：96.8% 的风弹 → 选锤发生在 vy < 0）：`MaceSlot` 兜底通道在没有宏时下落就选锤；落地保护要风弹时它优先。
- **砸谁**：`MaceView.others` = 目标以外 16 格内看得见的敌人（玩家走 0.6.0 网格 `PlayerIndex`，生物小半径查询，3 秒短时记忆标 `visible = false`）；`AirStrike.choose` 按"照现在落下去加上空中 WASD 碰不碰得到"挑，落点 2.5 格内有别的敌人时往人堆偏。
- **空中 WASD**：按原版空中加速度（`PlayerEntity.getOffGroundSpeed`：0.02，疾跑 0.026，字节码核对）朝落点修，`Ballistics.airSteer` 给可修包络，`DivePlan` 换甲推演按七成包络算。
- **单烟花两段**（作者「就是用同一个烟花走了两段方向」；owner_struct 真人局：切甲时烟花在飞的，切回鞘翅时仍在的 0.917，剩余寿命 7/25/36 tick，切回后 8 tick 速度 +0.75 格/tick）：烟花挂在人身上、只在滑翔时推，停滑时寿命照走。停滑时长按每次抽的时长（作者各录像 p50 8–13、p90 13–28，不看顶点、不看烟花），时长到了且推演（算上同一发烟花按放出后平均 25 tick 估的剩余推进；剩余寿命看不见）说滑得过去就切回，推演不行最多再等 6 tick；档 ≥ 2 默认两段式（陡升可达 20 格）。换甲触发加上"照现在换甲，接下来几 tick 就碰到"（不再等推演里不断后退的"更好的点"）。
- **空中逃生** `escape/AirEscape`：残血风爆弹起时用这段高度逃——鞘翅滑走（背向敌群、偏向看得见的自己人，先放一发烟花，边滑边吃；原版滑翔不看是否在用物品，`LivingEntity.canGlide` 字节码）或珍珠（`escape/PearlPlan`：按原版弹道推落点，撞到看得见 / 记得的敌人算落在他身边，挑最近敌人 ≥ 8 格（留 2 格余量）、视线不被方块挡的方向；转头没到位但按此刻朝向扔也够远就扔，扔那一 tick 视角停住），扔后下一 tick 新按下右键开吃（不吃扔珍珠留下的 4 tick itemUseCooldown）。地面逃生连招（`WindPearlEscape`）的珍珠同样走 `PearlPlan`，挑不到 ≥ 8 格的落点就不扔。
- **被连击计数只数敌人**（`MacePack.enemyHit`）：攻击者（投射物按所有者）是看得见的敌人才算；将军的烟花、队友的箭不再让满血兵进 ESCAPE。

度量：群战 GameTest `ac_m3_crowd_t2/t3(+b)`（4 锤兵 vs 6 会走会打的尸壳，3000 tick，每兵 lift→smash、到触及不挥（按兵看到的触及、摔落 > 1.5）、挥锤命中、连砸、拿着风弹站着、6 格内站着不动）。数值见提交记录与 `重锤对局复盘` 之后的录像复查。

### 4.14 0.7.4 出锤反射补充（4k 群战归因，AC-P2-37）

群战 harness 给每个"到触及不挥"的 tick 记 `AirSmash.Block`（GLIDING / MIN_FALL / AIM / NONE_IN_REACH / GAP / STUN / SWAP / ALLY …）、服务端位置够不够得着、LOOK 归谁；给每次风爆弹起记结局。修前（0.7.3，四组）不挥的段里 AIM 约一半、GLIDING 约三成（落地保护的鞘翅滑下、爬升中从人头上滑过去）。改动：

- **提前转头**：自由下落（vy < 0.1、不在逃）时按原版下落推自己 1–12 tick（空战控制器正在往谁身上落就先看谁，并按原版空中加速度把 WASD 修正算进去），第一次进触及 2.9 格且届时摔落 > 1.5 的那一刻，看它碰撞箱里离边 0.1 的最近点（减去自己到那时的位移）；那之后两 tick 内就落地（落在人旁边）时看落地前最后一 tick 的点。原来进了触及才转，触及窗 1–3 tick，AimModel 转不到。
- **触及里的跟踪点**：看"下一 tick 的眼睛"看到的最近点（视角下一 tick 才生效），角半径按碰撞箱真实半宽 0.3。
- **滑翔中换胸甲**：滑翔、预计换甲后 2–6 tick 落进某个敌人触及且摔落够，右键胸甲（4 tick 内不重复）；鞘翅控制器在爬升 / 俯冲里看到胸甲已上身就按换过甲接锤击段，落地保护在几 tick 内会砸到人时不急着穿回鞘翅。
- **等摔落**：等到自己习惯的 `mace.minFall` 时已出触及或落地（按惯性推）、或这是最后一个够得着的 tick，过了 1.5 格就挥。
- **放行条件**：第一下照 §4.4（准星在身上 / 偏角 ≤ 角半径（半宽 0.4）/ 等 2 tick 或最后一 tick 偏角 ≤ 25°），另加"下一 tick 就落地、它还在触及里就挥"（落地后没有下一次；群战这类出手几乎都打空，照作者"够得着就挥"）。风爆弹起后的续砸只按准星或偏角 ≤ 真实角半径出手：群战实测准星不在人身上的出手约 3% 打中，timed 打空要隔 `strike.retryGap` 才能再点，续砸窗 2–3 tick，凑合的一下会挡掉后面准星压上去的那一 tick。
- **逃生时不抢视角**（`MacePack.escaping` = 逃生决策 `EscapeSlot` 在跑或 `EngageSlot` 的空中逃生段）：风弹珍珠 / 风弹长矛逃生、空中逃生段里出锤反射不提前转头、不换胸甲，够得着照样挥。

### 4.15 0.7.4 近距两段式（AC-P2-38）

0.7.1 已知"近距两段式约 2/3 切回鞘翅后不换甲、滑着落地"的三个原因与改法：

- **顶点太低**：地面起飞第一发烟花推一 tick（vy ≈ 0.75）就切胸甲，顶点只在目标上方 4–5 格，停滑转身后只能贴地切回。现在切胸甲还要求按惯性能冲到的顶点在目标上方 ≥ `STEEP_APEX` = 7 格（AI 助手代定），最多比抽到的切甲 tick 晚 4 tick（作者"烟花 → 切胸甲 1.3/2/3 tick"，实测都在 +3）。
- **切回后推演无解时抬头**：DivePlan 找不到方案时给兜底俯仰 −30°，切回鞘翅那一刻同一发烟花还在推，人被平着推过目标头顶。近处（8 格内、在目标上方）没方案就看着目标。
- **换甲门槛**：切回后有最少再滑的 4–7 tick 和 `dive.swapDist` 两道门；推演无解、快贴地时只要"照现在换甲，g..g+5 tick 内落进触及且摔落过 1.5"就换（`swap late`），不交落地保护。停滑里胸甲自由落下去 8 tick 内就碰到它时不切回，直接接锤击段（`stall strike`）。
- 出锤反射（§4.14）穿着鞘翅时不提前转头（马上要展开滑翔，按自由下落推的接触点不对）；俯冲里控制器管它自己的目标，反射只在路上撞见别的敌人时替它换甲；落地保护的鞘翅滑下对谁都可以。

### 4.16 风弹 + 长矛秒切（0.7.9，TODO 4s②③，作者 10-29 定为本批实现）

0.7.9 同批按作者录像（`长矛重锤录像分析` §2.4）与作者 10-29 更正改过一轮，现行规则以 AC-WL-7 为准：出手时机 U{5..13}、俯仰 11–29°、戳后 1–2 tick 切回风弹；风弹跳 / 普通跳按 WeightedChoice 选（缺风弹只剩普通跳，普通跳先切矛蓄满再跳）；逃生方向背离最近敌、按 `windLunge.twice` 8 tick 后两连发。下文是第一版的描述。

没有录像参照，机制先做、距离与时机做成每兵习惯（styles.json `windLunge.*`、`escape.windLunge`），作者录像 2026-10-29T06_21_05 的逐帧带量出来后直接换数（AC-WL-5 / AC-WL-6 的线同时填）。

- **入场版**（`windLunge:entry`，`brain/skill/mace/WindLungeEntry.java`，MaceSlot 候选，weightKey `windLunge.entry`）：目标看得见、水平距离在 `windLunge.entryMin`–`windLunge.entryMax` 格内、快捷栏有风弹与带突进附魔的长矛时可选。①风弹跳：WindLift 的 APPROACH 扔法（朝身后斜下扔，爆炸把人推向目标）；②离地后等 `windLunge.spearAt` tick（每兵习惯）转向目标、俯仰 `windLunge.pitch`，按 LungeChase 同样两种做法戳矛：sameTick（spearStab ≥ 2 且 quickSwap ≥ 2，按 `lungeSwap.methodPref.sameTick` 抽；切矛与左键同一 tick，满蓄力看切格前那件）或 hold（先切矛，等长矛满蓄力再戳）；服务端回报的突进冲量（`report.lungeImpulse`）> 0 才算成，否则失败交回；③戳完隔 `windLunge.backAt` tick 切回锤（没有锤用斧 / 剑），技能结束——下落中够得着时出锤反射（STRIKE 带）照常砸，落地保护照常接，落地后 MaceSlot 回到地面近战。
- **逃生版**（`escape:windLunge`，`brain/skill/mace/WindLungeEscape.java`）：与 WindPearlEscape 同一个 ESCAPE 入口（`windJump.escapeUse` 掷中后），两者用 WeightedChoice 按 {windPearl: 1 − `escape.windLunge`, windLunge: `escape.windLunge`} 选，用不了的一个去掉再归一。①风弹竖直跳（WindLift ELYTRA 扔法：正下方、不助跑）；②离地后等 `windLunge.spearAt` tick，转向"敌群重心 → 自己"的方向（看得见的敌人 + 目标），俯仰 `windLunge.pitch`，戳矛突进（同上两种做法与确认）；③隔 `windLunge.backAt` tick 切回武器，结束；落地后由情境层接着回血（HEAL 时 Sustain 吃、退）。
- **门控**（两版相同，原版 1.21.11 突进不触发的情况先挡掉）：饥饿值 ≤ 6（MaceView.fed 为假）、在水里、滑翔、骑乘、正在用物品时不开始，空中段遇到这些（落水、开了鞘翅）就失败交回；spearStab 档 ≥ 2（空中戳矛与 LungeChase 的空中门同一条）、windThrow 档 ≥ 1；风弹不在冷却；长矛突进等级 > 0；矛前方有队友（`spearAllyAhead`）时不戳、等。
- **输入**：全部经现有 Intent 通道（HOTBAR 选格、MOUSE_L 攻击、MOUSE_R 用风弹、LOOK 经 AimModel、JUMP / 移动键），由输入层合成原版客户端包；没有传送、没有改速度（突进冲量只来自原版附魔结算）。

## 5. 情境层、候选与 band

当前挂载全部在士兵宿主 `SoldierHost.Soldier.skills()`（一套大脑 S5，11-01）：一个宿主、一份快照、一条随机流，每样技能一个实例。锤战独有的技能（`MaceLoadout`、Engage 决策点 `EngageSlot` 的两个挂载、`AirSmash`、`AirRecovery`）由锤战技能包 `MacePack` 建，按"背包里有锤（快捷栏、背包、盔甲、副手任一格）"过滤；`TotemSwap`、`MaceDefence`、`EquipmentNormalizer`、`Sustain`、`Descend`、逃生决策、近战段、命令段、`Idle` 与地面近战组（`MainSlot`、疾跑尾段、`KeepRange`、`Strafe`、`AimTrack`、`JumpReset`）两边共用一个实例，门取两边语义的并集：锤战那一侧的条件（不在空战段 / 换装 / 空中回正里、进食只在地面、失足自救关）只在有锤时起作用。只有士兵用的（副手旧段、`ShieldReact`、`ShieldUse`、`Crowd`、`CrossbowHold`、`ComposeDrive`）有锤时不跑。注册顺序（同 band 的仲裁顺序）：换装与逃生情境的 Engage 在进食之前，平时的 Engage 在进食之后、近战段之前。

| 决策窗口 | 当前候选（`prefs` 键） | 回落 | band |
|---|---|---|---|
| 有目标、着地、到决策点（Engage，S4） | 空战组：`MaceAir` 的拉升方法 `windJumpSmash:height` / `:approach` / `:moving`、`pearlWind:height` / `:approach`、`elytraDive`（§4.2），`lungeChase`、`windLunge:entry`；各自 `ready` / 适合度与物品、原子档位决定可用性。地面组（近处，`groundMelee`）：宿主的地面近战槽 `MainSlot` 九个近战候选，按手上那件打（锤 = `MeleeSkill.MACE`）；`EngageSlot` 只拿近战组要用的武器，走近归近战段（S5），`GroundMace` S4 删除 | 远处 `pursue`（走位 = 近战段的接近，与空战组照原权重比）；决策点空集时到下一个非空决策点之前不按距离兜底（`empty` 门，commit 30b462a） | MAIN |
| ESCAPE | 逃生决策 `EscapeSlot`（S4，ESCAPE band）：有锤 = `escape:windPearl`（§4.9）/ `escape:windLunge`，按 `mace.decideEvery` 的风险率掷 `windJump.escapeUse`；没锤 = 士兵的残血珍珠拉开（`SoldierPearlEscape`，AC-PE-1）。没抽中 / 用不了就按上一行照常选 | HEAL → ENGAGE（SKILLS §6.3） | ESCAPE |
| HEAL | `eat:heal`、`retreat:gap`（C6 现状：`eat:heal` 按 `gap()`） | ENGAGE | MAIN |
| IDLE | `follow`、`idle`、`eat:feed` | — | COMMAND |

- 常驻：`TotemSwap`（REFLEX）、`EquipmentNormalizer`（BASELINE，加胸甲不变量的 REFLEX 紧急条件）、`Sustain`（MAIN）、`Descend`（ESCAPE，带 `DiveHook`）、`AirRecovery`（ESCAPE）、`JumpReset`（REFLEX，锤兵按自己抽的 `jumpReset.use`）、`Strafe` / `KeepRange`（地面回落时）、`AimTrack`（BASELINE）。锤兵无盾，不挂 `ShieldUse` / `ShieldReact`。
- 地面 `MainSlot` 还按档挂 `hitSelect` / `pCrit` / `backstab` / `kbDisplacement` / `hitBait`；射程切斧、属性切锤与快切来源武器由空中 `AirStrike` 组合，不是独立的 `reachSwapSmash` 候选。候选与档位门槛只在本文件及 `ATOMS.md` 维护。
- `EngageSlot`（S5 由 `MaceSlot` 改名）是 Engage 决策点（S4）：空中技能内部维护步骤；选中地面组时宿主的 C5 `MainSlot`（`engage`，与士兵同一个实例）出手。空中主技能到落地 / 恢复结束前持续运行；切 legacy 请求先取消俯冲并跑恢复，确认着地且胸甲恢复后才交接。
- 阶段图 `phaseGraphs.maceCombo`（SKILLS §6.9）在 P2 不落地：拉升 / 下坠 / 打击 / 续接由上面几个技能的内部阶段表达，阶段图的槽内偏好随 S1 落地后再拆。这是对 §6.9 的有意简化（AI 助手代定）：P2 先把真物品与强度做出来，S1 再把阶段做成数据。
- 选择器权重：`prefs.mace`（调试覆盖，直接当最终权重）；没有覆盖时各候选的权重来自每兵开局份额 `mace.opener`（偏好表 `prefs.maceOpener` 的中心 × 每兵倍数再归一，param_layers §4.5），近了时再乘 `engage.air` 的组权重（S4）；档位只在最高整数档筛选里用（param_layers §4.1）。
- 决策点：同 SKILLS §6.5；空中技能 SUCCESS / FAILURE 落地后才是 E1。

### 5.1 打断性汇总

| 步骤 | 打断性 |
|---|---|
| 地面瞄准、等风弹冷却、走向起飞点 | ANY |
| 背包整理（界面开着） | NEVER；被拒回退到那一步重做（同 Descend） |
| 空中所有步骤（扔、跳、切锤、跟踪、出手、takeoff、climb、dive、swap、redive） | AT_STEP_END，每步 ≤ 3 tick |
| StunSlam 斧步、切锤步 | NEVER（各 1 tick，原子性来自原版冷却，SKILLS §6.6） |
| 鞘翅在身上到胸甲换回之间 | 可中止，但中止 = 运行清理时间线（滑翔落地 + 换回），不留鞘翅在身上 |

## 6. 档位误差（`skills/mace.json`，AI 助手代定，待测）

档位挂原子动作（ATOMS §1）。档 0 = 只会基础做法；失败一律来自时机 / 角度误差在原版物理里的结果（SKILLS §4.3）。`aim`、`reaction` 档照 B1（SKILLS §3.7.2–§3.7.3），这里不重复。

| 原子 | 参数 | 档 0 | 档 1 | 档 2 | 档 3 | 依据 |
|---|---|---|---|---|---|---|
| `windThrow` | Δ（起跳相对扔的 tick） | 不跳 | 2 + round(N(0, 2)) | 2 + round(N(0, 1)) | 2 | SKILLS §7.2 W；原稿录像事件差不能等同按键差；真输入标定见 §13 |
| `windThrow` | 俯仰误差 sd | 6° | 4° | 2° | 1° | 同 DESCEND §4.5 `wind.pitchSdDeg` |
| `windThrow` | `wind.settle`（视角到位后再等，均匀整数 tick） | 6–10 | 3–6 | 1–4 | 0–2 | 设计值 |
| `windThrow` | 斜扔 | 不会（只正下方） | 不会 | 会 | 会 | 设计值；斜扔是 ATOMS `windThrow` 档 3 的"斜扔"提前到档 2，因为它是接锤落点的主要手段（可逆） |
| `maceSmash` | 做法 | 当普通武器（`tier0Fallback: plainHit`） | 下落时出手，空中不修正 | 加空中 WASD 修正 | 加按 `estVel` 提前量 | SKILLS §7.2 M |
| `quickSwap` | 同 tick 切锤出手率 | 0（切后至少等 1 tick） | 0（切后等 1–3 tick） | 0.6 | 0.95 | ATOMS `quickSwap`；SKILLS §7.2 N |
| `glide` | `glide.openDelay`（tick） | 6–10 | 3–6 | 2–4 | 1–2 | 同 DESCEND §4.5 |
| `glide` | 俯冲做法 | 不会俯冲出锤（只有 Descend 滑翔） | 直线对准目标 | 俯冲角 + 陡升两段式（10-27 由档 3 提前） + redive | 同档 2，`firework` 档 3 才有同发烟花两段 | SKILLS §7.2 M；techniques #16 |
| `firework` | 用法 | 不用 | 平飞补速 | 爬升后俯冲 | 加同发烟花两段 | ATOMS `firework` |
| `firework` | `firework.gap`（推进结束后再等，均匀整数 tick） | — | 0–8 | 0–4 | 0–2 | 设计值 |
| `armorSwap` | g = 换胸甲 → 出锤（tick） | U[3, 5] | U[2, 4] | U[1, 3] | {1: 0.3, 2: 0.5, 3: 0.2} | ATOMS `armorSwap`；techniques #16（作者鞘翅 → 锤中位 2 tick）；下限 1 是机制（§3） |
| `axeBreak` | StunSlam 的 g（斧 → 锤，tick） | 不会 | 不会 | {2: 2, 3: 99, 4: 44, 5: 3} / 148 | {2: 20, 3: 110, 4: 18} | SKILLS §7.2 X：作者木桩 n = 148 = 档 2；档 3 收窄略快，AI 助手代定（0.7.9 part 4，作者 10-29「最高档不是我的分布」；此前本表档 2 写的外推值与 `skills/mace.json` 不一致，以 json 为准改正） |
| `maceSmash` | 持来源武器下落切锤高度 h_ep 中位倍数 / σ | 1.5 / 0.87 | 1.5 / 0.87 | 1 / 0.67（作者） | 1 / 0.40 | AC-SF-4；档 3 / 1 / 0 AI 助手代定 |
| `place` | — | — | — | — | — | 不在 P2 |
| `pearlThrow` / `spearStab` | — | — | — | — | — | 后段 (a)/(f)，连招最低档见 ATOMS §3 |

### 6.1 锤兵的档位抽取

> 已由 docs/design/param_layers.md 取代（待作者批后生效）

S3 之前沿用 `HabitDraw` 的 `tier.draw`（SKILLS §8.6）。锤兵档案 `mace`（继承 `_base`，宿主按 `kitClass = mace` 选，不读军衔）给空战类原子 {`maceSmash`、`windThrow`、`glide`、`firework`、`armorSwap`、`quickSwap`、`axeBreak`} 用"专精型"底子分布 {1: 0.35, 2: 0.45, 3: 0.20}，单原子抖动照旧（P(±1) = 0.15）；步战类原子照普通金字塔。依据：ATOMS §1 第 3 条偏科（作者矛锤 / 烟花锤强、步战弱），指挥官与重锤手在叙事上就是锤手。按此，`glide` 与 `firework` 都 ≥ 2（能做烟花俯冲）的锤兵约 55%，与 MF"人人烟花俯冲"相比是降低。AI 助手代定，S3 的原型档案接管后删除。

## 7. 每兵习惯（`assign/MaceDraw`）

出兵时抽一次，写进同一棵习惯树（`/playerecho unit <兵> habit` 可强制）。随机流同 DescendDraw 的做法：种子 = 战斗流种子 ^ 常数，抽签顺序不扰动已有习惯。全部是"某种水平的真人会这样"的范围，不按作者匹配（ROADMAP §7）。

| 字段 | 每兵抽什么 | 依据 |
|---|---|---|
| `mace.opener` | 偏好表 `prefs.maceOpener` 的中心 {elytra 0.45, windJump 0.40, ground 0.15, pearlWind 0.171}（指挥官 ground × 0.2）× 每兵 LogNormal 倍数再归一成四个份额（0.8.3 第 6 步 I18 取代 Dirichlet；pearlWind 一套大脑 S4 加，中心取作者录像打击序列首次起飞里珍珠的份额 27 / 161，owner_elytra_mace §2 表 1c） | 作者 0.87 / 0.065 / 0.065（n = 216，SKILLS §1.1）只是一个样本、偏鞘翅一端；地图锤角色鞘翅与风弹各半（lawfight §2.2）。AI 助手代定 |
| `mace.swapLead` | 类别 {alwaysHeld 0.25, afterJump 0.45, lastMoment 0.30} | 作者真人局 30/271 快切、多数切完等 2–11 tick；远端 对手C 64/79、altemistry 17/17 最后一刻切（research/atoms §0 第 3 条）；地图起跳 +4 tick 切（lawfight #2）。份额 AI 助手代定 |
| `mace.swapDelay` | afterJump 时离地后第几 tick 切：均匀整数 2–6 | lawfight #3（+4 gt 切锤）为中心 |
| `mace.minFall` | 均匀 3–5 格 | lawfight #2（3 或 5 格） |
| `strike.retryGap` / `strike.patience` / `strike.giveUpCone` / `firework.afterLift` / `pearlWind.angled` | 0.7.9 part 4 追加在表末尾，分布见 SKILLS §8.1 与 AC-PA-1 | 原写死值作中位，AI 助手代定 |
| `mace.groundWeapon` | 类别 {axe 0.55, mace 0.30, sword 0.15}，按 kit 有的重新归一 | 设计值 |
| `windJump.minHp` | Normal(14, 3)，截断 [8, 20] | 地图 MinuteTech"血量 ≥ 16 才起跳"（lawfight #3）；设计值 |
| `dive.minDist` | 均匀 10–16 格 | MF 12；设计值 |
| `dive.cruiseAbove` | 均匀 10.5–18 格 | 地图 10 格（lawfight #4）；作者峰 − 目标 10.5 / 14.5 / 21.3；斜飞推杆要求高出 cruiseAbove − 2 |
| `dive.swapDist` | 均匀 5–10 格（10-27 由 4–8 改） | 作者换甲点水平 3.4、高 3.9（距离约 5.2，p90 约 11）；Wemmbu ≤ 10 |
| `firework.climbPitch` | Normal(−20°, 8°)，截断 [−38°, −5°]（10-27 由 −35° 改；只用于斜飞） | 作者斜飞放烟花俯仰 −31 / −18 / −8°（n = 9，薄） |
| `elytra.holdChest` | Bernoulli(Beta(2.5, 1.5) 抽出的 p)（0.7.9 part 6，原 Beta(2, 2)；streamAs 保留抽签位置） | 作者交战段滑翔中主手拿胸甲 62.5%（n = 22,780，SKILLS §7.2 M）；全部滑翔 tick 口径 43.9%（n = 108,989），ElytraFlight 只在交战段飞、取 62.5%（AC-PA-2①）；个体离散度设计值 |
| `elytra.steepScale` | LogNormal(中位 1, σ 0.3)，截断 [0.4, 2]（10-27 取代 `elytra.twoStageRate`，抽签位置不变） | P(陡升两段式) = steepScale × 作者 P(两段式 \| 起飞距离)（§4.2） |
| `chain.use` | Beta(5, 2) | MF 每次都接；真人连砸常见（techniques #16 chain），设计值 |
| `diveRedive.use` | Beta(9, 1)（10-27 由 Beta(2, 3) 改） | 作者砸后 100 tick 内切回鞘翅 96% |
| `glideSmash.use` | Beta(3, 2) | 设计值 |
| `recover.minDamage` | 均匀 1.0–3.0 点 | 设计值 |
| `follow.dist` | 常数 5 | MF #6 |
| `dive.angle` | 均匀 20–45°（10-27 由 35–55° 改） | 斜飞推杆的视线角；作者俯冲视角 12 / 44 / 67° |
| `firework.steepPitch` | Normal(−70°, 8°)，截断 [−88°, −50°]；离目标 < 6 格时 ≤ −80° | 作者两段式爬升角 36 / 64 / 78°（n = 34） |
| `dive.aimAbove` | 均匀 2.5–4.5 格 | Wemmbu / LettuceK 滑翔中看目标上方 3.5 格；作者换甲点高出目标 3.9 |
| `dive.boost.use` | Beta(2, 6) | 作者打到人的烟花序列里俯冲中放烟花 24%（n = 59） |
| `windJump.runUp` | Beta(6, 2) | MinuteTech 平时看着目标前进 + 疾跑 |
| `strike.style` | 类别 {timed 0.6, spam 0.4} | 作者 10-27「有的人会连点增加命中率」；份额 AI 助手代定 |
| `strike.spamGap` | 均匀整数 2–3 tick | 约 7–10 CPS；AI 助手代定 |
| `pearlWind.k` | 经验分布 {2: 64, 3: 149, 4: 42}（10-27 由 {2: 6, 3: 3, 4: 1} 改） | 作者珍珠 → 风弹间隔，n = 255 |
| `pearlWind.elytra` | Beta(7.04, 0.96)（均值 0.88；0.7.9 part 6，原 Beta(6, 2)；streamAs 保留抽签位置） | 作者珍珠风弹后 60 tick 内切鞘翅 243 / 276 = 88%（CI 0.84–0.91，鞘翅重锤录像分析 §3；AC-PA-2①） |
| `escape.comboWindow` | 均匀整数 40–80 tick | "被连击"多久没再挨打算结束；AI 助手代定 |

已有的每兵习惯照用：`healAt.*`、`heal.*`、`jumpReset.use`、`tap.*`、`attack.clickK.*`、`descend.*`、`offhand.*`（锤兵副手常态图腾，保持 MF 的 kit）。

## 8. 感知约束

- 目标的连续量读 B1a 延迟视图（`targets[i]` 的 pos、estVel、eye、onGround、gliding、raising），离散事件经 `EventLatch`（SKILLS §3.7.2）。锤兵宿主补上士兵已有的每兵抽取：`viewDelay`、`judge`、`noticeFov`、`aim` 档、灵敏度、速度系数（MF 现在没有，§10）。
- 看不见目标时不规划俯冲、不起跳；4c 的最后位置 + 声音只用于走过去找（`Pursue`），不用于出手规划。hunt 只给方向。
- 不读：对手血量、对手冷却真值、服务端格挡真值（MF #29 删除）、对手按键、墙后的挥手。
- 允许的射线（看得见的地形与自身状态）：头顶开阔、脚下地面高度、自身轨迹的落点与碰撞（`Ballistics` 推本兵，`McBlockGrid` 查方块）、出手点到目标之间是否被方块挡（准星本来就按方块判）。对实体的准星判定照 B1：按兵的客户端画出来的碰撞箱（SKILLS §3.7.2）。
- 自身状态读当前值：fallDistance、vy、gliding、附着烟花仍存在的观察值（`fireworkBoostLeft`，0/1口径见 SKILLS §3.1）、物品冷却、背包。

## 9. 视角：AimModel

- 所有视角只申请 `Aim`：起跳前低头、跟踪、俯冲角、爬升俯仰、换甲时看目标。B1b 的 AimModel 在仲裁之后统一换成本 tick 实际转到的朝向（SKILLS §3.7.3），到位判断看快照里的实际朝向。MF 的 `BotInput.face` / `look` 直写全部删除（#15、#24、#26）。
- 俯冲规划里俯冲段按 `Ballistics.PITCH_RATE`（5°/tick）跟，拉起按 `Ballistics.FLARE_SPEED`（AimModel 主运动、取转头慢的兵），与 Descend 同一套（DESCEND §6 视角段）。
- 跟目标时带 `tolDeg`（目标角半径），视觉修正与漂移上限照 b1fix（SKILLS §3.7.7 第 2 条）；看路、环顾用 `Aim.steady`。
- 瞄准与转头参数不为锤兵另调：作者 10-26 认可 0.5.0 的水平（ROADMAP §7）。俯冲出手窗口只有 1–3 tick，命中率受 AimModel 影响最大，AC-P2-8 按档照报。

## 10. 架构落点

| 位置 | 内容 |
|---|---|
| `brain/core/Ballistics` | 风弹实测峰高 / 水平先验、重锤逐段加成、烟花推进单tick、普通自由下落；不含完整风弹爆炸轨迹求解器 |
| `brain/core/MaceView`（`Snapshot.mace`） | 自身物品格号 / 数量 / 附魔、装备、头顶开阔和脚下地面、自己的攻击蓄力与友军穿刺路径；下落段与连砸状态由AirStrike自己维护 |
| `brain/skill/mace/` | `MaceAir`（三段式控制器）与方法 `WindLift`、`PearlLift`、`ElytraFlight`、`AirStrike`（锤击段：跟踪 / 出手方式 / StunSlam / 连砸）、`Recovery`、`AirRecovery`、`MaceDive`（`DiveHook` 实现）、`EngageSlot`，纯 Java；`brain/skill/escape/WindPearlEscape`（士兵也可挂）；`brain/skill/Proficiency`（熟练度系数） |
| `brain/assign/MaceDraw` | §6.1 的档位、§7 的习惯 |
| `brain/mech/MaceProbe` | 适配器：快捷栏格号、背包整理目标格（所有单位每 tick 填）；头顶开阔、脚下地面、摔落保护（柱扫描）只在有锤、残血或珍珠拉开在跑时做（S5） |
| `skills/mace.json`、`styles.json` 的 `mace` 档案 | 技巧参数与每兵习惯；候选挂载由 `MacePack` / `EngageSlot` 定义 |
| `MacePack`（根包，原 `MaceHost`） | 锤战技能包的装配器（§5）：建锤战独有的技能、给快照补锤战读数（被连击计数、预判档、身边的人、目标准星）；不建快照、不写键、没有自己的随机流（S5） |
| `MaceKit`（根包，原 `MaceFighter` 的静态工具） | 锤兵 kit 快捷栏补位、武器格、敌我 / 首领判定、触及 |
| `Descend` | 构造参数加"胸甲放回的快捷栏格"（锤兵宿主给 `swapSlot`，士兵不给 = 现行背包原位）；`DiveHook` 接 `MaceDive` |
| `EquipmentNormalizer` | 胸甲不变量的 REFLEX 紧急条件（SKILLS §5.6 已写，P2 才有鞘翅场景） |
| `Staging.keepStill` | 删 `setVelocity`，待命兵在命令 `Hold` 下不按键 |
| `PhysicsAudit` | 已豁免滑翔 tick 的位移、记录爆炸外力；P2 检查风爆、重锤范围击退、烟花推进三处外力都被记录（`ExplosionImplMixin` 已覆盖风爆；重锤 `addVelocity` 与烟花推进若未覆盖就补 mixin 记录） |

调度：锤兵宿主在任一空中技能运行、或"想下去"时不降频（同 Descend）。开销：俯冲规划每 4 tick 一次 `Ballistics` 前推（候选俯冲角 13 个 × 每个 ≤ 80 tick），量级同 Descend 的鞘翅规划。

## 11. 实施计划

### 11.1 提交序列（0.6.0 合并之后开工）

| # | 提交 | 改动 | 行为 | 验收 |
|---|---|---|---|---|
| P2-0 | `docs: MACE.md + AC-P2` | 本文件；ENGINEERING §6 P2 | 无 | — |
| P2-1 | `brain: MaceHost + MaceDraw + per-unit B1 draws` | `MaceHost` 取代 `SoldierHost.Mace`（`legacy` 开关默认开 = 旧挂载原样）；新挂载的锤兵每兵 B1 抽取、`MaceDraw`、`MaceView`、`MaceProbe`、`TargetSelector`（v06 4c 版 API）；旧挂载仍用 `MaceFighter.findTarget`，A/B 的对照臂不变 | 开关开时无变化（锤场景影子比对差异 0） | AC-P2-2、AC-P2-24；`./gradlew build` |
| P2-2 | `brain: Ballistics mace + Pursue/Follow` | §10 的 `Ballistics` 新增项；`Navigator` 拆算路 / 执行；`Pursue`、`Follow` | 锤兵新路径的地面走位 | AC-P2-1、AC-P2-15 |
| P2-3 | `P2a: WindJumpSmash + MaceSmash + SmashChain + StunSlam + ground fallback` | §4.2–§4.4、§4.7 | **会变** | AC-P2-3..7、12；审计一轮 |
| P2-4 | `P2b: ElytraDive with real items` | §4.5、§4.6、§4.9；Descend 构造参数；紧急胸甲条件 | **会变** | AC-P2-8..11、AC-P2-25 的 GameTest 时间线部分；审计两轮 |
| P2-5 | `P2: mace Sustain + escape + slicee mobility kit + Staging.keepStill` | §4.8、§4.9 的逃生；`_slicee` kit 补三样；待命不改速度；新路径设为默认（`legacy off`） | **会变** | AC-P2-13、14、20、23、24 |
| P2-6 | `tools/replay/strength` | 把强度脚本（会话 scratchpad `rep1026/scripts/common.py`、`loss.py` 的 `killer`、`p2design/macebench.py`）收进仓库；开发服场景脚本 `强度评测脚本` | 不影响模组 | 对 17:31 / 12:43 两段录像重算出 AC-P2-21 的基线数 |
| 发版 | 开发服集中验收 | AC-P2-17..19、21、22、25 与 C5 / B1 / Descend 回归；A/B 用 `legacy on / off` | — | 结果写进 ENGINEERING 结果表 |

P2-3、P2-4 各自是可独立合并的任务（ENGINEERING §2 第 3 条：单元测试 + GameTest + 审计，不跑开发服）。

### 11.2 旧路径怎么关

1. P2-1 起 `/playerecho dev legacy on|off`（全局，存档不记）：on = `SoldierHost.Mace` + `MaceFighter.tick` 原样；off = `MaceHost` 新挂载。P2-5 把默认改成 off。一套大脑 S3（11-01）删除开关与旧路径。
2. 发版开发服的强度 A/B 两臂都跑（AC-P2-21），照报全部指标与差距，不设通过线。核心发版验收见 AC-P2-25。
3. C9 删除：`MaceFighter`（静态方法 `isEnemy`、`inReach`、`huntTarget`、`groundGap` 先搬到 `perception`／`mech`，BotUnit、HumanStats、DebugStats、DamageLog 改引用）、`LegacySkill.Mace`、`SoldierHost.Mace`、`NullTuning` 的 dive / pogo 字段、`windJump.json` / `elytraDive.json` 的 L 档、`Survival.heal` / `feed`、`legacy` 开关。删除前 grep `MaceFighter` 只剩 `equip`（届时 `_slicee` kit 搬进内容包，ROADMAP §5）。

### 11.3 风险

| # | 风险 | 影响 | 对策 |
|---|---|---|---|
| R1 | 强度可能低于旧作弊路径 | 只报告AC-P2-21 A/B差异，不设输赢 / 击杀通过线 | 不改AimModel或越界补强；记录技能命中、资源耗尽与阵亡原因 |
| R2 | 风弹补给：指挥官 64 颗；MF 风弹跳冷却 30 tick，真用的话 2–3 分钟能用光 | 后半场只剩地面回落 | AC-P2-22 报每锤兵每分钟消耗与阵亡 / 结束时剩余；不够时的选项（背包多带几组 + 开背包补快捷栏，即 SKILLS §4.9 `restock` 的最小版）列给作者，P2 不做 |
| R3 | 旧_slicee缺起飞物品 | 真物品迁移后无法使用旧招 | 已按作者要求补齐风弹 / 烟花 / 鞘翅 / 珍珠（§4.5.1），保留剧情装备 |
| R4 | 鞘翅在背包、快捷栏没空格（kit 被编辑过） | 不能空中换甲 | `ready` 为假，退回风弹跳锤 / 地面；未新增无空格聊天提示，常规缺武器提示仍由Kits处理 |
| R5 | 俯冲出手窗口 1–3 tick，AimModel 跟不上 | 俯冲命中率低 | 规划把出手点外推到进入触及的 tick、提前对准；档 3 的提前量；不调 AimModel（作者裁决） |
| R6 | 风爆覆盖免摔点（§3，推导） | 连砸落地扣血；若推导错，`SmashChain` 的代价估计偏 | AC-P2-6 先验证；推导错就改 `Ballistics` 与适合度 |
| R7 | 与在途分支冲突：v06（`TargetSelector` / 4c / 视野）、gait（走位与空闲习惯）、smalltodo；Descend 的构造参数 | 合并冲突、接口不一致 | 0.6.0 合并后开工；`Pursue` 只读 gait 的习惯，不改它的走法；Descend 改动只加参数、士兵默认不变（AC-DESC 回归） |
| R8 | LOD 降频跳过计划的按键 tick | 风弹 / 换甲时机错位 | 空中段与"想下去"时不降频（§10），单元测试照 Descend 的 `progressesUnderLodDecimation` 写一条 |
| R9 | 准星扫到挡在前面的 NULL 会砸中队友 | 打死队友 | 出手前查准星实体，信息边界的反面例见 `LAW 对战角色调研` §4 A4；误伤验收见 AC-P2-17 |
| R10 | 审计新外力：重锤范围击退、烟花推进若未被 `PhysicsAudit` 记录，会报帧间位移 | 审计误报 | §10 的 mixin 检查；AC-P2-20 |

## 12. 验收

AC 见 `验收记录` §10、§11；任务与发版分级见 `工程说明` §6「P2 锤兵新架构」开头，AC-P2-25 是核心发版验收。

## 13. 本次实现与测量记录（2026-10-26）

运行时观测边界：当前没有独立 `MaceLog` 类；阶段接口是 `ElytraDive.Listener`，默认 `SILENT`，不能把未输出当作零次。`DamageLog` 只记录已被 `BotInput` 接管的受击者，不覆盖普通 law 假人的完整伤害 / 死亡。tape 的 H 行是玩家 `applyDamage` 入口事件，含攻击者与类型，未含实际扣血量或死亡事件；死亡需要另取原版证据。本批临时观测与仍缺的字段统一见 ENGINEERING「0.6.0 合并验证（开发服）」，不改变击杀归因的 20 tick 窗口。

先复核原工作树草稿，再接入宿主；尚未验证的草稿不算完成。owner 时序的事件定义、样本量、分位数与薄数据说明统一见 `鞘翅重锤录像分析`。已从 `triple/timelines` 原始事件重新跑分析：42 份非 LawFight 作者录像，224 次终结性切甲命中、196 次再起飞循环；原 rep1026 的 pickle 不含胸甲槽，不能用它推断换甲。分析脚本收进 `tools/replay`，输入路径由调用方提供。

新挂载不调用旧重锤决策。感知、仲裁、输入执行分开；空战技能只产出 Intent，视角必须经过 B1 AimModel。Navigator 暂作输入执行适配器使用（只在 NavMove 整捆获准时执行，不改地形），不重新实现寻路。legacy 开关只在旧技能已结束或新技能完成落地、关背包、换回胸甲之后切换；等待清理期间仍逐 tick 决策。

指挥官新增的第二把锤与突进矛先放背包，保留快捷栏空格供首次整理鞘翅。后续连招如需更多快捷栏格，必须通过真实背包点击整理，不能直接改背包。后段的长矛射程切斧已由作者明确授权为原版客户端机制，取代 §4.10 的旧待裁决说明；在后段提交之前不启用。

开发服一律留到发版批次，本任务不启动开发服、不安装、不改版本号。AC-P2-25 的自动时间线与发版 tape 使用同一事件口径；未实际测出的分布不能记作通过。强度只有报告，没有通过线。

实现校正：起飞抬头时暂时看不见目标不等于丢失目标；允许按 4c 记忆转回去，重新看到并且准星命中后才挥锤。换胸甲的落点预测必须恢复站立眼高，并按普通空中阻力与重力递推，不能沿用滑翔眼高与直线速度。烟花只感知自身仍可观察到的附着实体，不读取服务端随机寿命。

P2-6 录像基线已重算：`重锤强度分析工具 D.pkl law_names_cb.json`，17:31 得 76 杀 / 9.4125 兵分钟，12:43 得 83 杀 / 9.11333 兵分钟，与 AC-P2-21 基线一致。强度脚本只报告；不因输赢修改通过条件。

### 2026-11-12 锤对锤僵持（重锤对战设计，AC-MACE-MIRROR-1）

- 评测台锤局「200 tick 没人打中」的头号原因是鞘翅落地保护按零摔伤滑翔（僵持 tick 的 48–49%）：10 格高拉起、俯仰 15° 慢慢沉、落点固定在 12 格外，打斗里一滑 44–115 tick。改为打斗中（目标看得见、需要是打）直接落下去的摔伤 ≤ 四分之一血量时不穿鞘翅滑；已在滑的朝目标俯冲、由出锤反射换甲（§4.9 的落地保护在打斗里的分支，`Recovery.FIGHT_LANDING`）。
- 结果（重锤对战设计 §6，同构建开关 A / B）：落地保护段中位 46 → 31 tick，档 3 鞘翅一趟砸中 32% → 42%，评测台 t3v1 卡住局 6 → 3 / 9、命中 1.03 → 1.20 / 100 tick；t3v3 卡住局 6 → 7 / 9（波动内）；镜像族僵持占局时四组都还在线外（AC-MACE-MIRROR-1 未过）。
- 未闭合：空中宏的准度（落空的下落 77 趟里 32 趟到过 3.5 格内却一下没挥）、空对空（§4.12）没有规划、近距离被打的人在吃时仍几乎只选空战（偏好，作者问题 Q1）、近战组 / 出锤宏 / 骨架段三方换格清蓄力（§4.7 地面回落，3% 僵持）。

## 附：风爆连砸的要点（2026-10-26 作者）

风爆弹起后，下一锤再命中敌人会再次弹起，不吃摔落伤害；只有落到地上才按高度吃伤害（与 §3 的字节码推导一致：风爆爆炸不记攻击者，覆盖锤击的免摔，落地按弹起高度结算）。所以连砸段的关键是锤准：每一锤都要打中才能续上，落空一次就要落地挨摔。实现上连砸段的出手判定以命中为先（对准再出手，宁可少砸一下也不打空），AC-P2-6 同时报"连砸续段命中率"和"落地摔落次数"。


### 风弹输入延迟标定修正

原稿 AC-P2-4 的「同 tick（Δ=0）最高」没有真实按键日志支持。`ac_p2_windjump_calib` 直接按原版右键与空格，裸装、每组 n=10，测得 raw Δ=-1/0/+1/+2 的峰高中位分别 5.477/6.951/9.092/12.087 格；只扔不跳 6.073 格。只扔不跳与作者 6.06 相符，但最佳按键延迟是 +2，不能伪造速度来满足原稿的 Δ=0 假设。输入模板因此以 +2 为中心、再按 windThrow 档的误差抽，峰高模型回写实测值；AC 保留 ≥9 格的高度门槛，改为验证标定出的最优延迟。录像测量的是客户端跳跃轨迹与服务端生成事件，二者能否换算为真实按键差仍未核；不把时钟差的推断当成已证事实。

原版依据：`LivingEntity.jump` 字节码 24–37 取 max(跳跃速度, 现有 vy)，不会凭空相加；风弹在地面命中前有实体飞行时间，爆炸按当时身体位置和距离算冲量（DESCEND §2）。测试的 +2 只是两个真实按键之间的间隔，没有直接设置速度或爆炸保护。


空中瞄准保留 B1 参数与运动模型，追踪身体中部，并用自身可知速度补偿下一次反馈期间的移动；目标角半径按眼睛到目标的三维距离算。二段式在拉升到 cruiseAbove−4（至少 8 格）且仍向上时切甲，4–10 tick 后穿回鞘翅并展开，再进入有俯冲角的下降段；因此会停止仍在工作的第一发烟花，给转向留下空间。它由每兵 twoStageRate 决定，不强迫人人使用。砸后换回鞘翅的延迟由每兵 dive.rediveDelay（4–12 tick）决定。是否继续风爆链在每次反弹时按 chain.use 重新抽；只有实际落地才按原版结算摔落。

审计器新增两处原版外力记录，只包住原调用、不改变其结果：FireworkRocketEntity.tick 的 LivingEntity.setVelocity(Vec3d)（javap 偏移 174，附着烟花有时在玩家 TAIL 后才推进，下一 tick 换甲会暴露此前漏记的外力），MaceItem.method_58409 的 LivingEntity.addVelocity(DDD)（偏移 52，范围击退不走 takeKnockback）。

破盾的起飞与走位：看到举盾、axeBreak/quickSwap 达到门槛时，按每兵 `windJump.shieldLow`（Beta(3,1)，设计值）选择只扔不跳的低风弹，而不是高跳。低跳给斧→锤的真实间隔留下落地前的窗口；空中按 WASD 抵消自身已知水平惯性，并在破盾前留在对方可见朝向前 `stun.standoff`（每兵 U[0.8,1.2] 格，设计值），减小贴脸下落时的角速度。斧击先瞄准可见碰撞箱近面，后续锤跟踪身体。破盾反应取本兵 B1 的判断性反应；是否尝试破盾与斧 → 锤间隔由 `StunSlam` 定（0.9.4 F8：档表 `skills/stunSlam.json`、每兵 `stunSlam.use`，完全体斧之后下一 tick 出锤；原 `stun.use` 已去掉，见 盾斧对抗设计 F8）。不从鞘翅俯冲自动启用这个分支，后段 (e) 单独加全套最低档与习惯门控。

逃生先于开始进食：ESCAPE 的决策点先按每兵 `windJump.escapeUse`（Beta(3,2)，设计值）抽风弹逃生；没选中或做不到时交 C6 吃东西。逃生空中按 S 继续离开出手时看见的攻击者，靠原版空中加速度移动，不修速度。已在进食时仍先按 C6 的中断 / 完成处理，不在同 tick 抢右键硬起跳。

StunSlam 的间隔以可用落地前窗口为协变量：原 PMF 只在仍可完成的 {2,3,4,5} tick 内条件抽样。眼前可见地面、当前速度推得 3 tick 后已经落地时，3–5 tick 做法物理不可能，不能照抽后落地才挥锤。连最短 2 tick 都不够时不启动斧→锤分支。它不是放宽间隔，执行的斧→锤仍须在原支持集内。

### 核心迁移对照与验证边界

| 旧行为编号 | 新路径 / 证据 |
|---|---|
| 1、2 | MaceSenses 的 TargetSelector、可见 / 声音 / 记忆输入；follow_hunt 与原 4c 回归 |
| 3、4 | Survival.observe 自身事件、Sustain；heal |
| 5 | 自身可见的物品冷却、每兵 decideEvery；删除三个旧固定冷却 |
| 6、7、10 | Follow / Pursue → 获准 NavMove → Navigator，保留离开门与不改地形 |
| 8、9、11–13 | WindJumpSmash / ElytraDive 门控、真实右键与空格；windjump_calib / windjump_smash / elytra_dive |
| 14–18 | AirStrike、B1 AimModel、WASD 与单段单次出手；MaceSkillsTest、静态输入审计 |
| 19 | 观察命中后向上速度才开始新段；MaceSkillsTest 与 windburst_fall（真实反弹 / 落地减伤） |
| 20–28 | ElytraDive、真实装备右键、烟花实体、Recovery；elytra_dive / glidesmash / dive_recover |
| 29、30 | 举盾动画反应锁存、实际斧击停盾、间隔后锤；stunslam |
| 31、32 | GroundMace kit 回落、原剧情套装保留；kit_gating、原 slicee gear 回归 |
| 33、34 | 新 slot 状态写 modeOf；原命令与初始 kit provisioning 保留，legacy_switch |
| 35 | Staging 只松输入，停步由摩擦；全套回归 |
| 36 | 全部视角经 B1，空中逐 tick 决策；checkMaceInputs、PhysicsAudit 的原版外力记录 |

地面回落复用纯 C5 MainSlot 与配套移动控制，GroundMace 只做背景接近与选武器（一套大脑 S4 删除，接近与选武器并进 Engage 地面组的准备段）；不调用旧战斗段。恢复滑翔复用 Descend 的 Ballistics 拉起规划，避免旧浅角保底长距离飞出眼前落地区。ESCAPE 的 near 范围由自身风弹、windThrow 档与头顶空间提供，未带装备时仍为 NaN。

自动测试覆盖开阔场地的高档核心循环与低档报告；作者时序以 server tick 的换甲、命中、换回与重新展开事件对齐。完整开发服分布、薄数据项与全部连招组合不能由固定靶测试替代，发版批次仍需逐项采集 §11 / ENGINEERING 的指标。恢复分别测真实换甲 tick 移靶、独立20格落下；前者通常因低高度 / 伤害阈值而不耗恢复物品，去鞘翅例也出现过2点落地伤害，照报；后者明确检查实际重开滑翔 / 风弹消耗，不能混记为同一组事件。

既有 gait 追击暴击 fixture 在完整回归中暴露相位敏感：15 次松疾跑准备后，只有 2 次地面普通命中，900 tick 内没有暴击。测试现在把 aim 钉 3、主槽钉 plainHit，并让持续后撤的靶子在最后一跳犹豫到本次出手窗口结束，隔离“松疾跑后原版暴击”本身；没有更改 gait 的生产逻辑、900 tick 上限或至少一次真实暴击的断言。单跑首次准备后 5 tick 打出真实暴击。Carpet 同名 fixture 复用时还会读回先前的药水效果；力学测试开场清除效果和吸收，避免把扣吸收误记为零伤害。

核心提交验证：`gradlew build`，347 个单元测试；完整 `runGameTest` 三次均 59/59（`build/p2-evidence/core-green-{1,2,3}.{log,xml}`）。各轮风弹跳锤 6/6、6/6、6/6，烟花换甲锤并重新展开 5/6、5/6、4/6，场景物理审计均 0。失败过的恢复、吸收样本和 gait 日志保留在同一 evidence 目录，不计为通过轮次。

### 后段 (a)：珍珠风弹

竖直 / 斜角分别作为 HEIGHT / APPROACH 候选，必须有真珍珠与真风弹，斜角另要求 pearlThrow ≥1（ATOMS §3）。是否选用由每兵开局份额 `mace.opener.pearlWind` 决定权重（一套大脑 S4 起；原 `pearlWind.use` × 风弹跳份额退役），关键原子 pearlThrow + windThrow + maceSmash；`pearlWind.k` 以 NPC 的 T+2 为主，也覆盖作者实测 2–4 tick（作者录像 n=277，见 owner 研究）；不沿用未核草稿的“中位9”。垂直用同一朝向向上扔；斜角以约 −50° 珍珠、按已核弹道求跟随风弹角。一次按键后只从自身物品消耗 / 冷却确认，不读投掷物未来轨迹或强制传送。未撞上时接受原版落点，并尝试落地保护。珍珠专精档从同一专精底子加独立抖动，保留既有习惯随机流。

斜角作者样本只有1次，不能宣称已拟合稳定的近距离落点；真实测试会出现过冲，当前作为升高 / 接近的可失败候选，不能用模拟替代原版碰撞。全套回归另暴露原 E2 绕墙 fixture 的噪声听觉遗忘：已听见后73 tick 忘记，停在墙前直到600 tick 超时。该导航 fixture 给靶子加可见名牌以固定目标信息，4c 自己的纯声音 / 遗忘测试保持原样；生产逻辑未改。

(a) 验证：build 348 单元测试通过；完整 GameTest 三轮 60/60、60/60、60/60，证据 `build/p2-evidence/a-green-{1,2,3}.{log,xml}`。两种真实投掷的消耗间隔均为2 tick；报告样本不据此推断斜角稳定命中率。

### 后段 (b)：长矛射程切斧 → 锤

只在有矛、斧、锤，quickSwap≥2、axeBreak≥2、`knows.reachSwap` 且每兵 `reachSwap.use` 抽中时启用。斧击前先持矛一 tick；下一 tick 数字键切斧、用此前渲染的长矛准星出手，再按原 stun 间隔接锤。没有刺击包，不涉及 Lunge。输入适配器保存数字键前的准星，使用插值碰撞箱与原版 attack_range 的 min/max、margin、向前移动量和方块遮挡；审计使用同一准星及其实际允许范围。

输入与审计统一复用 `SKILLS.md` §2.1 的长矛准星与普通攻击路径，字节码定位也以该节为准。

背包里的矛在安全地面通过开背包、点原格、点快捷栏目的格、点回原格、关闭整理（目的格先取空位、再原偏好、再其它可用格，保护补给工作格，号角投送设计 §17；11-02 起不再固定格 4，老排版的格 4 是补给工作格，方块留在原处）。整理只在附近没有可见近敌、未吃、未滑翔、主技能空闲时开始；中途完成或关界面后才让主技能接管。

后续完整回归显示 gait fixture 的“最后一跳暂停靶子”会退出 CHASE，不能稳定隔离机制。最终 fixture 改为持续0.12格/tick后撤；只在真实下落、疾跑已松、满冷却且准星命中时提交普通左键。原版暴击结果与原900 tick门槛保留，但该检查现在覆盖 Gait→真实输入→暴击，C5自主点击时机由独立测试覆盖；不能据此声称两者的概率组合已稳定。

(b) 验证：build 349 单元测试通过；完整 GameTest 三轮均61/61，`build/p2-evidence/b-stable-{1,2,3}.{log,xml}`。每轮3次四格切斧均停盾、无突进、审计0；真实背包整理保留被置换的64方块。手动输入 fixture 接管 brain 时显式关闭其可能已打开的背包；射程试次之间复位位置，并通过 B1 持续跟踪，避免把原版格挡推力或固定初始角度误当射程失败。styles.json 恢复周围原有手写排版，只格式化本次新增的 mace 档案。

### 后段 (c)：命中时切密度 / 破甲锤

两把锤在身上（破甲锤可在背包主区，这段下落先取物上快捷栏，11-06 R6-7）、quickSwap≥2 时按每兵 `attrSwap.use` 决定是否在这一段命中时切到另一把。采用每兵偏好，不从不可见的敌人护甲数值推最优解；删除草稿里假定所有敌人都是满配下界合金的比较器。第二把锤是作者指定的 Density V + Breach IV，附魔来自该物品本身，不是上一把锤的附魔移植。无第二把锤不启用。

字节码：`PlayerEntity.attack` 23–30 读当前攻击伤害属性，32–42 取 `getWeaponStack` 与伤害源，55–62 算附魔，145–154 调该 stack 的 Item.getBonusAttackDamage；`MaceItem.getBonusAttackDamage` 在147调用 `EnchantmentHelper.getSmashDamagePerFallenBlock(world, stack, target, source, …)`，stack 在141由攻击者 LivingEntity.getWeaponStack 当场取得。Breach 在受击方 `LivingEntity.applyArmorToDamage` 经 DamageUtil.getDamageLeft 的34/73读取伤害源的 getWeaponStack，再调 EnchantmentHelper.getArmorEffectiveness；DamageSource.getWeaponStack 的11也从攻击者当场读取。这些都发生在服务端处理左键时；数字键先于左键（§3），不能把“切格前属性缓存”误写成“附魔也缓存”。

真实背包点击把第二锤整理到8格、牛排保留在原背包格；饥饿且安全时先把牛排换回8格供 Sustain 吃，吃饱后再整理武器，避免技能挤掉食物后永久饿着。门槛与概率见 ATOMS quickSwap；此动作没有作者可用的直接样本（n=0），概率是设计值。

真实换锤测试还纠正了旧草稿 Ballistics 的暴击顺序：实际30.119的非暴击项打出40.679，`PlayerEntity.attack` 的154加物品下落加成、188才乘1.5，193再加普通附魔伤害。因此重锤下落加成不受攻击冷却缩放，但会乘暴击；旧“只对基础攻击乘暴击”的 helper 已修正。尸壳本身另有护甲，测试按 fixture 的实际属性计算，不假设穿甲后正好20。证据 `build/p2-evidence/hit-enchantments.javap.txt` 与 `spear.javap.txt`。

(c) 验证：build 351单元测试通过；完整 GameTest 三轮62/62，`build/p2-evidence/c-{1,2,3}.{log,xml}`。每轮两个方向各3次实际伤害与命中物品计算一致，并通过真实取回牛排 / 进食验证。P2力学 fixture 统一按 ENGINEERING 约定钉aim=3，使用同一个 B1 参数工厂；不改生产瞄准模型。

地面版（0.9.3 F4）：有剑和破甲锤的兵在地面跳劈下落 / 疾跑一击出手时同 tick 切破甲锤、下一 tick 切回剑，只对钻石 / 下界合金甲（看材质）。同一套字节码结论，另核了切格让攻击计时多清零两次（下一击晚 2 tick）；见 `盾斧对抗设计` F4 实施记录、`SKILLS.md` 剑切破甲锤、AC-BREACH-SWAP-1。

### 后段 (d)：剑 / 斧 / 矛快切锤

（0.7.9 part 4 起本段被 AC-SF-5 取代：手上拿什么由 `AirStrike.chooseFallHold` 按每兵主秒切武器 + loyalty 选，基础权重 `spearFall.hold`；`quickMace.use / source` 在 MaceDraw 表里保留抽签位置但不再读。以下为原文存档。）风弹 / 珍珠的空中段，quickSwap≥1且快捷栏有来源武器时，按每兵 `quickMace.use` 决定是否先拿它；来源由每兵 `quickMace.source`（剑 / 斧 / 矛）偏好、有无物品共同决定。达到原出锤条件后选实际锤并左键；档1至少隔1 tick，档2/3同tick机会沿用 quickSwap 参数。仍受每段最多一次出手、准星与可见性约束。若偏好长矛但只在背包，安全整理的门槛按quickSwap≥1，不要求射程切斧知识旗。来源武器没有主动攻击动作，拿着矛不会触发 Lunge。动作只有数字键和普通左键，附魔解析沿用(c)的字节码结论。

P2 fixture 改为待命生成：首次取到已登记假人时绑定输入宿主、解除待命，测试在同一 tick 完成 kit / 习惯配置，之后才有第一次脑决策。此前默认脑可能先开背包，测试再关界面会把光标物品放到别处，导致“第4格有矛”的断言测到初始化竞争。射程试次现在记录双方坐标。测试边界清除遗留珍珠、风弹、烟花，并重置举盾目标的效果与动作，防止场景串扰；不能仅凭旧位移失败推定一定是哪枚遗留投掷物造成。

(d) 验证：build 352单元测试通过；完整 GameTest 三轮63/63，`build/p2-evidence/d-final-{1,2,3}.{log,xml}`。每轮剑 / 斧 / 带Lunge III的矛各1次真实风弹跳快切锤命中，间隔1tick，物理审计0。

### 后段 (e)：烟花鞘翅 → 换甲 → 快切破盾 → 锤

只在这一趟 ElytraDive 已观察到真实烟花消耗，glide/firework/quickSwap/axeBreak 均≥3、有斧和锤时，按每兵 `elytraStun.use` 与破盾习惯决定是否尝试（ATOMS §3）。换胸甲后不必等完整出锤延迟才准备斧：先按可见举盾、B1判断反应和准星出斧，再在原生可用的2–5tick间隔接锤；锤仍等 T+g、下落加成门槛和真实准星。缺烟花、没实际放过、任一最低档不足都不能把普通滑翔砸误算为这条连招。复用已有实际护甲右键、斧停盾与锤击，不增加速度 / 滑翔标志操作。概率是设计值，作者完整组合直接样本n=0。

实测俯冲vy约−1.5时，普通3格斧准星终于命中往往只剩1tick落地，2tick斧→锤物理上来不及。已有(b)知识且带矛的兵因此在离目标≤矛射程+2格时先选矛准备，实际斧击仍必须等真实长矛准星命中，不把准备距离当攻击射程。组合 fixture 钉(b)知识与概率1，通过真实背包点击准备矛；无该知识的兵仍只在普通斧窗口足够时尝试，不能为完成连招强行改速。单跑6次有4次完整成功。后续试次重置盾和持续使用动作；旧日志只能确认后几轮没有举盾，不单凭该现象断言是盾耐久还是动作状态造成。

再次隔离发现防守者也会被前一轮攻击抛起：只复位位置会保留尚未结束的原版运动，后续已经不是地面静止目标。fixture 现在等待防守者自然落地，再复位位置、盾和动作，举盾满10tick后放出下一名兵；不写速度。该独立地面场景单跑完整6/6成功（`e-grounded.log`）。

防守假人也持续通过 BotInput 松移动键、持右键，和士兵使用同一客户端运动 / 落地处理及审计。单跑5/6完整链（`e-input.log`），双方物理审计0。全套日志进一步确认等待不结束的直接原因：旧名牌 fixture 给同名 `gt_enemy` 设置的 `NoGravity=true` 随playerdata留存（SoldierGameTests 的 `tgt[0].setNoGravity(true)`），本场景必须在初始化显式恢复重力并清除效果；不是凭这个现象推断 Carpet 本身不能落地。测试结束注销防守者的输入状态。

(e) 验证：build 353单元测试通过；完整 GameTest 三轮64/64，`build/p2-evidence/e-verified-{1,2,3}.{log,xml}`。完整烟花 / 换甲 / 破盾 / 锤击分别6/6、5/6、4/6，物理审计0。失败诊断日志保留；没有用伤害 / 速度捷径补成功率。

### 后段 (f)：真实Lunge追击

候选 `lungeChase` 只使用自己的带Lunge长矛、food>6、spearStab≥1，看见目标在离开且超出普通触及时按每兵 `lunge.use` 权重选择；最低档先持矛蓄力，spearStab≥2且quickSwap≥2才按每兵方法概率允许数字键与刺击同tick。自身在水里、滑翔、骑乘，或可见友军处于长矛穿刺路径时不出手。需要时通过真实背包点击准备矛。刺击后用实际原版冲量回报确认，再切回主武器，不生成替代冲量。

STAB、充能与 Lunge 的原版机制及字节码定位统一见 `SKILLS.md` §2.1；不在技能中另做刺击或冲量。

输入层按当前选中物品执行STAB的原版 `PiercingWeaponComponent.stab`，保留客户端n=0的蓄力检查（不利用服务器5tick容差）。与普通攻击一样直接调用原版动作：Carpet假人不完成加载握手，包入口的 `canInteractWithGame` 为false（真实测试日志 `f-network.log`）；不改网络门控。技能读整tick蓄力，避免0.5tick插值把0.99误当1.0。刺击可能清服务端疾跑，照实更新ClientSprint，不能在TAIL错误恢复。原版效果的水平冲量只作为自己的执行回报与审计信息，1tick后确认；不读取目标伤害 / 血量或附魔未来随机结果。真实冲量 / 饥饿 / 耐久进入发版统计。此前草稿的“sameTick只看spearStab档”改为同时要求quickSwap档，避免绕过ATOMS。

(f) 验证：build 354单元测试通过；完整 GameTest 三轮65/65、65/65、65/65（build/p2-evidence/f-{1,2,3}.{log,xml}）。每轮两次同tick与一次先持矛均产生原版水平冲量1.374；低饥饿与无附魔均0，审计0。早期加载包拒绝、0.99蓄力与疾跑同步失败日志保留，不计通过。

### 核心验收收尾与独立审计

宿主切换在真实落地、胸甲恢复及界面清理后生效。`Brain.replace` 同时重建 Snapshot、SkillContext、SituationLayer 与 Arbiter，避免专用装备视图、逃生触及、情境滞回或上一宿主的持右键记录进入另一条路径；不改玩家真实物品使用状态。空中开 legacy 的测试在清理交接点重置 shadow 统计，并检查 legacy 区间差异为零。

`hunt` 从未看见 / 听见时不提供位置，只给大致方向（每 max(10, 判断性反应) tick 一次、σ 10°，命令层往那边 16 格搜；SKILLS §3.3，AI 助手 11-01 裁决）。当前目标的记忆固定按实际目标ID维护，隐藏后只用最后观察 / 听声估计，不回读服务器实时坐标。风弹逃生落水即完成，空中超时交落地保护，防止永久占槽。破盾后的锤也必须重新检查可见、准星与友军遮挡。

地面候选复用现有纯C5 MainSlot、SprintHit、KeepRange、Strafe、AimTrack、JumpReset；背景接近只负责按键与选武器。锤兵的首选地面武器按每兵习惯映射到自身物品，缺失时取实际可用的剑 / 斧 / 锤。空中主技能接管时地面挂载停止；所有瞄准仍交同一个B1 AimModel。没有调用旧MaceFighter战斗步骤。

地面锤的 k 分布按 §4.7 落地，mu/tau 在 MaceDraw 自己的随机流末尾抽，避免新增参数扰动原有习惯。武器使用 `#mace` 选择器，不反复申请副手切换用的 slotLock；C5触发统计进入同一份HumanStats注册记录。

低档飞行不等待不具备的烟花爬升：firework或glide任一不足2时，只在有烟花能力、较远、仍有高度时通过B1转到平视，速度不足且上一发结束后补烟花，接近后转直接俯冲；firework=0或烟花用尽直接用风弹现有高度俯冲。包含glide=1/firework=3的真实混合抽档；爬升仍须两者均≥2。平飞120tick仍未接近就接受落空 / 恢复。低档报告的命中只要求首次真实smash；高档AC-P2-25仍要求砸后重开完整循环。

70次风弹标定补齐水平位移：斜扔改用真实最优raw Δ=+2，70° / 80°各n=10的水平位移中位3.012 / 1.763格（`audit-p2-sixth.log`）；75°辅助估计取两者线性中点2.39，只作低成本先验，运动仍全部走原版。

完整4000人习惯统计按生产口径取 `OfflinePlayer:population_<i>` 的 UUID，再取 `most*31+least` 作为每兵seed。概率 / 类别份额按0.03，角度 / 距离 / 时长等连续量按2SEM验收；两类均通过。概率参数若也按严格2SEM而非份额解释，`elytraStun.use`均值0.327650（期望1/3、2SEM 0.005634）略超线，照报，不改分布。初版连续数字seed对照里，glideSmash.use / windJump.escapeUse / stun.standoff也有2SEM超线；对照与生产UUID口径的原始XML分别保留在 `population-consecutive-seeds.xml` / `population-uuid.xml`。曾试用的4SEM单测报警线已撤回；最终仅概率份额用0.03，物理连续量仍2SEM。

风弹跳辅助模型采用真实标定峰高表，没有增加一个重复原版爆炸模型的纯模拟器；AC-P2-1的风弹逐tick暴力模拟对照仍缺。重锤逐段、烟花10tick递推与换甲自由落下均有独立参考断言。空中时序在全局LOD开启时逐tick检查快照，锤兵宿主始终全频；开销仍待发版测量。

最终收尾验证（2026-10-26）：`gradlew build` 通过，364个单元测试、`checkBrainPurity` 与 `checkMaceInputs` 全过；完整 `runGameTest` 连续三轮70/70、70/70、70/70，证据为 `build/p2-evidence/delivery-build.log` 与 `delivery-{1,2,3}.{log,xml}`。三轮高档烟花换甲锤并重开为5/6、6/6、6/6；完整烟花破盾锤为6/6、5/6、3/6，未把失手样本删掉。空中切legacy均先落地恢复胸甲，legacy区间shadow差异0，物理审计0。独立只读复审已核对感知、输入、装备整理、低档 / 混合档飞行及宿主切换，最后修复快照泄漏后重新跑上述完整三轮。

未闭合项：AC-P2-1的纯风弹模拟对照；AC-P2-25全量同口径分布（目前自动检查成功固定靶循环的时长、换甲到砸、砸后换回、重开及峰高中位，不能替代全部发版分布）；概率参数按份额0.03而非连续量2SEM解释的偏离见上段。开发服的真人时序、强度A/B、性能、补给、误伤与基础回归均未运行，指标清单统一见 ENGINEERING「P2 发版批次指标」；强度只有报告，没有胜率门槛。本任务未启动开发服、未运行安装脚本、未升版本。

### 三分支集成（2026-10-26）

依次合并 master、collab5b-impl、visibility，不增加技能或放宽 AC。长矛射程切斧与 Lunge 追击统一使用 master 的输入实现（`SKILLS.md` §2.1）；删除 P2 的重复准星路径。唯一的 ApplyImpulseEnchantmentEffectMixin 旁听原版冲量，同时供物理审计和 P2 自身执行回报使用；刺击后的疾跑状态同步保留。两侧 GameTest 全部保留。

本次在 Loom 的 Yarn build.6 minecraft-merged jar 上执行 `javap -c -p`，复核 `MinecraftClient.doAttack` 84–132（n=0 充能与 STAB 分派）、`ClientPlayerEntity.getCrosshairTarget` 0–40（ATTACK_RANGE）、`ServerPlayNetworkHandler.onPlayerAction` 115–156（n=5 服务端检查）、`PiercingWeaponComponent.stab` 107–111（攻击附魔）和 `ApplyImpulseEnchantmentEffect.apply` 43（原版冲量）。输出：`build/integration-evidence/vanilla.javap.txt`，详细机制仍以 `SKILLS.md` §2.1 为单一来源。

2026-10-27合并开发服批次的实际结果统一见 `工程说明`「0.6.0 合并验证（开发服）」；上述2026-10-26未测状态为历史记录。强度旧路径仅1波完整、1波partial，新路径not run，REPORT-ONLY不阻断发版；核心P2-25的带外项与同口径缺口仍保留。本次收尾只核对既有产物与文档，没有运行开发服或Gradle。

## 14. 2026-10-27 录像修复与三段式重构的测量记录

- 诊断：`重锤对局复盘`（每兵时间线、P1–P6 证据）。修复前后的回归测试 AC-P2-32：`ac_p2_fix_escape_fight`、`ac_p2_fix_fall_aim`、`ac_p2_fix_lowhp_air`、`ac_p2_fix_elytra_overshoot`、`ac_p2_fix_windjump_drift` 在修复前的代码上失败（0/3、0/6、起飞、0/6 且 6 次扎地、3/6），修复后通过；`ac_p2_fix_escape_latch` 与 `ac_p2_fix_combo_window` 的初版在旧代码上没能复现（兵在挨摔前先砸中清零了计数、对手没被看见），改成"挨摔时对手在墙后"的版本后只在新代码上跑过，旧代码复现未重跑（未闭合）。
- 命中（GameTest，多次完整跑的范围；静止靶为 husk，移动靶为每 30 tick 换向横移的 Carpet 假人）：鞘翅俯冲静止靶 30 格，档 3 / 1 / 2：5–6/6、5–6/6、3–5/6；竖直珍珠风弹落到头上 4–6/6；风弹跳对横移靶 1–5/12；鞘翅对横移靶 25 格 1–3/12；近距两段式完整序列 + 砸 1–4/6；斜飞 2–3/6；下冲加速 砸 1/6；timed / spam 对横移靶各 0–3/8。移动靶的门槛只是防回归地板，数字照报。
- 鞘翅对移动靶弱的主因：起飞那发烟花推约 25 tick，30 格内一直烧到俯冲末段，换甲时 vy −1.2 ~ −1.6（作者中位 −0.48），触及窗口只有 1–2 tick；推进期间没有合法的减速办法。
- 盾（作者 10-27 裁决）：地面斧破盾照常；空中有矛时默认走矛射程 → 斧 → 锤（`ac_p2_reachswap` 3/3）；空中没有矛的斧 → 锤难，降权、测试只报（`ac_p2_stunslam` 1–2/6，`ac_p2_elytra_stun` 2/6）。
- 验证：`./gradlew build` 通过；`runGameTest` 全量 132 项最后两次连续全绿。之前几次全量里出现过的波动：风弹跑起 3/6、两段式 1/6、风弹对横移靶 1/12、逃生连招 1/3（对手在背后时没算"被围"，已改为挨打时记得的人也算），相应地板已按实测下调或修了门控。

0.9.4（盾斧对抗设计 F7 / F8）：锤兵（锤视图）副手照旧是图腾，盾在快捷栏；头上有持锤者砸下来、来得及时切盾到主手举起（防锤 `MaceDefence`，每兵 `maceShield.use`，AC-MACE-SHIELD-1）。空中破盾锤按作者「斧一 tick、下一 tick 锤」做成完全体（`StunSlam`，AC-STUN-SLAM-1）。原版：斧击任何一下挡下都让盾冷却 100 tick；下一 tick 的锤不被受击无敌吞（挡下的那一下把 `lastDamageTaken` 记 0），蓄力清零所以没有暴击、只有下落加成。
