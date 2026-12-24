# 技能、熟练度与习惯架构设计稿

依据：`docs/REALISM.md`（§2 物理契约、§3 输入层、§4 阶段、§7 全部裁决）、`scratchpad/skills/research.md`、三份提案（`proposal_tree.md` / `proposal_data.md` / `proposal_utility.md`）、两份评审（打分评审、对抗审查）。

写法约定：
- 骨架取 tree 提案；嫁接 data 和 utility 的部件；对抗审查列出的每个失败场景都在正文修掉，修补处标原编号（如 `[X1]`、`[T2]`、`[D1]`），可以逐条对照。
- 正文一律按作者现行裁决写。凡是和裁决字面不一致、或我认为裁决该改的地方，只放在 §13，正文不偷偷偏离。
- 标"AI 助手代定"的数值都可回滚，只改数据，不动结构。标"待测"的格子不填数（§7.1b："推导不出来的标待测"）。
- 本文件同时包含已落地规则与后续设计；实际实现与测量证据见 `工程说明` 结果表，未完成事项只列在 `开发清单`。

---

## 1. 结论与范围

### 1.1 结论

1. **攻击 / 逃逸 / 追击手段的取舍属于习惯。** `prefs.<情境>` 权重表见 §8；运行时门控、适合度筛选与权重抽样统一见 §6.4。原子档位和连招最低档位统一见 `ATOMS.md`，不按档 0 一律禁用物品。
   - 作者现有数据里，能直接当权重用的只有锤套开局 `maceOpener`：鞘翅 0.87 / 风弹 0.065 / 跳落 0.065（n = 216）。当时几样物品基本同在包里，可选集合接近全集，所以频率约等于偏好。它是锤套连招"拉升"阶段槽的偏好，落在 `prefs.phase.ascend`（§6.9），不放进 `prefs.approach`。
   - 其余份额（逃逸、追击）只有方向有依据：朝上扔的珍珠（52%，n = 269）是抢高，不是逃逸；接近阶段拿矛至少四分之一是赶路（突进距离 > 10.8 格），所以作者偏好的是"追击时突进"。具体份额是 AI 助手代定，待用 Luce 极大似然从录像重估（§8.3）。把它们变成有据的数需要三样东西：录像里"处于 CHASE / ESCAPE"的判定规则、每情境 ≥ 30 次决策的门槛、`tools/style/` 拟合工具（§8.3 第 6 条、§11.4 T1）。
   - 习惯还包括节奏：设计上按上一击条件化，P(本击 | 上一击)，由桶变量 `prevAttack` 表达；当前接线状态见 §3.1（§8.2，REALISM §7）。
   - "会但不爱用"必须保得住：作者对举盾目标切斧的权重约 0.036（真人局对手举盾 56 次只切了 2 次斧），但 StunSlam 在木桩上是档 3。本稿的选择器只按机制适合度剔除候选，权重只参与抽签，所以 0.036 在兵身上仍是 3.6%，不会被抹成 0（修 `[T1]`、`[U2]`）。
2. **结构照 §7.1a 的树写成代码**：命令层 → 情境层（血量 × 距离，带滞回）→ 情境内选择器 → 技能运行实例（按键时间线 / 连续控制器）→ 按通道仲裁 → `BotInput`。树的骨架写死在 Java；候选表、阈值、权重、档位表全是数据。
3. **决策代码不依赖 Minecraft 类**：`brain.core` 和 `brain.skill` 只读纯 Java 的感知快照 `Snapshot` 和查询接口 `WorldQuery`，不 import `net.minecraft.*`，不提供名字、军衔、势力字段，编译期就读不到身份（utility 的做法），再加 Gradle 纯度检查（tree 的做法）。所以单元测试不开服。
4. **仲裁按意图捆分配**，原子性与优先级规则统一见 §5.3。
5. **盾和攻击的原版耦合由仲裁器读时间线的确定计划解决**：时间线声明"第 T tick 左键"且 T 由自身确定性时钟算出时，仲裁器在 T−1 松右键、T−5 起拒绝新举盾；出手时刻依赖对手状态时，时间线先松盾、下一 tick 再出手（data 的做法，修 `[D1]`）。举盾模块不读暴击模块的状态。
6. **技能失败、被打断后有清理**：每个技能声明 `onAbort` 清理步骤，另有常驻的 `EquipmentNormalizer` 维持装备不变量（落地前穿胸甲、交战时手持主武器、副手是图腾或盾）；所有出手捆都带上 `HOTBAR = 武器`（修 `[X3]`、`[U5]`）。
7. **迁移先包后拆**：先把现有 `BotUnit` / `Survival` / `MaceFighter` 整块包成 legacy 技能挂到新树上，再逐个拆。纯重构提交的主判据：C1–C4 用影子模式逐字段比对新旧输出，C5 起用 JUnit 逐 tick 黄金测试（输出完全相同，所以对打强度按构造不变）；前提是先把全局不带种子的 RNG 换成可注入（C0.5）。对打 16 局作为冒烟并照实报告（修 `[X6]`）。会改变强度的提交（B1、P2、原型分配）带开关单独提交，胜负照实报告（REALISM §6）。

### 1.2 范围

| 在本稿内 | 不在本稿内 |
|---|---|
| 技能接口、时间线、仲裁器、情境层、命令层、选择器 | B3 寻路算法本身（`Pursue` 只定义接口和预算） |
| 熟练度阶梯（每技能一张表）、习惯字段、偏好权重 | kit 格式（沿用 `kits.json` / `NullKits`，只要求 kit 带 `kitClass` 标签） |
| 档案、原型、金字塔分配、作者档案与原型的关系 | 录像解析器内部（只定义技能 JSON 的 `signature` 接口） |
| B1 感知延迟与转头模型的数据形态 | 32°/tick 是否保留、反应分布形状（只给开关，见 §13） |
| 现有代码到模块的映射、迁移提交序列、验收 | 叙事例外（REALISM §1 表，原样保留） |
| 风格检测与拟合工具 `tools/style/` 的接口与提交（§4.8、§11.4 T1；现在不存在） | B4 只定挂载点、规格另写：重锤威胁预判（REFLEX 槽 `MaceThreatReact`，触发 `gliding ∧ dy > 5 ∧ 朝我`）、水域上浮找岸（基线槽 `SwimToShore`）。目标保持与换目标（`TargetSelector`）已随 C5 写进 §6.10；小队喊话、首领先验（vanilla_ai P4）随 C7 写进 §6.10 |
| `kitClass` 字段加进 kit 格式（C2，§10.1） | B3 多兵散开 / 外圈待命 / 按方位角包围（预留命令 `Surround`） |
| | 喷溅药水 `ThrowPotion`：本稿不建；内置 kit 现已带药水（`《阵营 kit》旧稿` §1.1），用药技能见 `对战技能设计` §1；对手A `healAt.splash` 导入时保留、不加载 |
| | 水晶 / 重生锚 kit（`kitClass` = crystal / anchor）：档案里这两项保留、不加载 |

### 1.3 嫁接来源

| 部件 | 来源 | 本稿位置 |
|---|---|---|
| 树骨架、五类打断、连招声明、先包后拆迁移、纯度检查 | tree | §2、§4.6、§6、§11 |
| 只按适合度剔除、lookahead 解盾 / 攻耦合、连续控制器、`signature` 块、`content/<pack>/` 目录（建议，§13-16）、失误只表现为时间 / 角度偏差 | data | §4.3、§4.5、§5.5、§6.4、§10 |
| 快照不含身份字段、`UtilityTrace` 权重反推、`Retreat` 技能、反应分布类型放档位表 | utility | §2.4、§3.2、§4.7、§12 |
| 对抗审查 X1–X9、T1–T8、U4–U6、D1–D5 | 对抗审查 | 各处标编号 |

---

## 2. 架构分层与类图

### 2.1 每 tick 数据流

```
END_SERVER_TICK（PlayerEcho.tick → BrainSystem.tick）
  0. WorldTape.record()               全局一次：所有被观察实体的位置 / 速度 / 举盾 / 手持 / 挥手写进环形缓冲
  1. 每个兵（按 LOD 调度，§2.5）：
     a. SnapshotBuilder.build(bot)    读 WorldTape 的 t−d 帧（B1）、自身真实状态、背包摘要、
                                      上一 tick 的 ActionReport（§3.6）、事件锁存
     b. CommandLayer.resolve()        当前命令 → CommandConstraint（占用通道、限定目标、屏蔽情境、临时习惯覆盖）
     c. SituationLayer.classify()     血量滞回 × 距离段滞回 → Situation（§6.1）
     d. MainSlot                      有主技能运行 → 按打断规则决定继续 / 让出（§6.6）
                                      没有或已结束 → Selector 在候选里抽一个（§6.4）；全空 → lowFallback（§6.3）
     e. 主技能 + 情境并行技能 + 常驻反射 + EquipmentNormalizer 各自 tick → 产出 Intent（捆）
     f. Arbiter.resolve()             按 band 贪心分配捆；处理盾 / 攻耦合；被拒的捆回调 denied()
     g. InputWriter.write()           结果写进 BotInput；视角经 AimModel 限速与灵敏度量化
下一 tick ServerPlayerEntity.playerTick HEAD
     InputTick.head()                  切格前取准星 → 选格 → F / Q → 动作（此时仍用物品才丢弃左右键）→ 转头 → 移动向量
                                      新增：把本 tick 每个动作"执行 / 丢弃及原因"写进 ActionReport
```

"END 决策、下一 tick HEAD 执行"本身带 1 tick 延迟（REALISM §3）。B1 的感知延迟在 1a 额外叠加。

#### BotInput：原版左键与准星输入模型（1.21.11，Yarn build.6）

全输入的 handler 路径、时序、Carpet guard 与新测试统一见 [INPUT.md](INPUT.md)；本节保留长矛范围细节与既有 AC，服务器动作已统一通过 C2S handler。

本节是长矛专用范围与既有 AC 的补充；全输入机制的单一来源是 INPUT。技能只申请按键和视角，不绕过输入层。机制门槛限制客户端能否发送输入，不是士兵习惯。

- 客户端 `MinecraftClient.tick` 先 `GameRenderer.updateCrosshairTarget(1)`，再 `handleInputEvents` 处理快捷栏。HEAD 在切格 / F / 点击前保存本 tick 准星；同 tick 长矛切斧仍攻击长矛选中的实体。甩准星沿用切格前的攻击范围；B1 对实体的判定仍用 `WorldTape.clientPos` 插值碰撞箱。
- `ClientPlayerEntity.getCrosshairTarget` 先查 `getActiveOrMainHandStack().ATTACK_RANGE`。长矛由眼睛沿头朝向取 2.0–4.5 格线段，终点加 `max(0, getMovement()·look)`，余量 0.125；方块用 OUTLINE、无流体、含世界边界。先将终点裁到第一个方块，若方块在起点之前就直接选方块；否则选线段上最近实体，只有扩展箱命中时才额外查命中点到原箱中心的视线。方块结果再按方块触及裁剪；MISS 才退回普通实体 3.0 / 方块 4.5 的准星路径。数值取物品组件和玩家属性，不写死生存模式。
- 左键拿 `PIERCING_WEAPON` 时：选格 / F / Q 后没有用物品、点空锁为 0、没有骑乘时按移动键、物品启用、`!isBelowMinimumAttackCharge(stack, 0)` 才发送。执行 STAB：`updateLastActionTime`，非旁观者且 `!isBelowMinimumAttackCharge(stack, 5)` 时调用原版 `PiercingWeaponComponent.stab(MAINHAND)`；随后 HandSwing：再次 `updateLastActionTime`、`swingHand(MAIN_HAND)`，重置两只攻击 / 换手时钟。不读准星、不调用 `PlayerEntity.attack`、不设置点空锁。
- 刺击的碰撞、伤害和 Lunge 完全交给原版 `stab`（COLLIDER，穿刺可命中多个实体、无暴击）；Lunge 在命中 / 打空后都可生效，生存模式要求饥饿 > 6、非骑乘 / 滑翔 / 水中。`/pecho dev stab` 只负责找长矛，选格走 `selectSlot`（切走主手清使用状态、更新最后动作时间），左键复用上述路径。
- 普通实体攻击仍用当前物品的 `canAttackEntityIn(realBox, 3.0)` 做服务端接受检查。切斧后无 ATTACK_RANGE，因此生存模式允许眼睛距真实箱 ≤ 6 格；攻击属性尚未经过 `LivingEntity.tick/sendEquipmentChanges` 时沿用旧物品，附魔与斧破盾读当前物品。审计必须检查实际使用的切格前准星，不能套固定 3 格客户端距离。
- 移动审计在原版 `ApplyImpulseEnchantmentEffect.apply → Entity.addVelocityInternal` 处记录实际附魔冲量的水平长度，按原有外力预算结算；Lunge 不豁免整个 tick 的加速度检查。

字节码依据：对 `~/.gradle/caches/fabric-loom/minecraftMaven/net/minecraft/minecraft-merged/1.21.11-net.fabricmc.yarn.1_21_11.1.21.11+build.6-v2/*.jar` 执行 `javap -c -p`，逐项复核 `MinecraftClient.doAttack/tick/handleInputEvents`、`ClientPlayerInteractionManager.attackWithPiercingWeapon`、`ClientPlayerEntity.getCrosshairTarget`、`AttackRangeComponent.getHitResult`、`ServerPlayNetworkHandler.onPlayerAction(STAB)/onHandSwing/onUpdateSelectedSlot`、`ServerPlayerEntity.swingHand(Hand)`、`PiercingWeaponComponent.stab`、`ProjectileUtil.collectPiercingCollisions`（三个重载）、`PlayerInteractEntityC2SPacket.canInteractWithEntityIn`、`PlayerEntity.isBelowMinimumAttackCharge/canAttackEntityIn`；复核输出在 `build/vanilla-input-audit/*.javap`（本地构建证据，不入库）。

关键字节码定位（数字为方法内指令偏移，便于重新 `javap` 复核）：`MinecraftClient.doAttack` 0–97 是锁 / 骑乘 / 启用 / n=0 门槛，100–144 是刺击后挥手，145 起才读准星类型；`MinecraftClient.tick` 93 更新准星、373 处理输入。`ClientPlayerInteractionManager.attackWithPiercingWeapon` 0 同步格子、12–24 发 STAB。`ServerPlayNetworkHandler.onPlayerAction` 29 更新动作时间、92–159 是 STAB（96 旁观者、122 为 n=5、156 调 stab）；`onHandSwing` 16 更新动作时间、27 挥手；`ServerPlayerEntity.swingHand(Hand)` 6 调 `resetTicksSince`。`ProjectileUtil.collectPiercingCollisions(Entity, AttackRangeComponent, …)` 0–79 使用头朝向 / 眼睛 / movement 点积 / 组件余量；`AttackRangeComponent.getHitResult` 3 用 OUTLINE；`PiercingWeaponComponent.stab` 27 用 COLLIDER、97 调 `LivingEntity.pierce`、111 执行附魔、134 仅播放非重置挥手（所以仍需 HandSwing 包）。`LivingEntity.pierce` 47–82 将附魔后伤害直接送进 damage，无普通攻击的暴击分支。`PlayerInteractEntityC2SPacket.canInteractWithEntityIn` 18 对 ATTACK 调当前物品的 `canAttackEntityIn`。长矛数值来自 `Item$Settings.spear` 191–215 的 ATTACK_RANGE 构造。Lunge 数值与条件另核对同 jar 的 `data/minecraft/enchantment/lunge.json`，饥饿门槛由 `PlayerEntity.useAttackEnchantmentEffects → canSprintOrFly → HungerManager.canSprint` 实现（生存模式 food > 6）。

补充字节码定位：`ApplyImpulseEnchantmentEffect.apply` 43 调 `addVelocityInternal`，审计只旁听这份原版速度；`LivingEntity.tick` 125 调 `sendEquipmentChanges`，其 `getEquipmentChanges` 103 移除旧装备属性、192 应用当前装备属性，切格输入本身不会提前刷新属性。

验收：AC-INPUT-1..4，见 验收记录 §14（开发服指标 AC-SPEAR-D1..D6）。

### 2.2 包布局

根包 `io.github.noncontextual.playerecho.brain`。`core`、`skill` 不得 import `net.minecraft.*`、`Rank`、`NullArmy`。

```
brain/
  BrainSystem.java          每 tick 入口；遍历兵、LOD、分段计时（进 DebugStats）
  Brain.java                每兵一份：Snapshot、情境状态、主技能 SkillRun、并行 / 反射 Run、Rng、ResolvedProfile
  core/                     —— 纯 Java ——
    Channel.java            enum MOVE_PLANAR, JUMP, SPRINT, SNEAK, LOOK, HOTBAR, MOUSE_L, MOUSE_R
    Band.java               enum REFLEX(100), ESCAPE(90), COMMAND(70), MAIN(50), PARALLEL(30), BASELINE(10)
    Intent.java             一捆申请：若干 (channel, value)；band、subPriority、owner run；对象池复用
    Arbiter.java            捆贪心分配 + 盾 / 攻耦合；不含技能逻辑
    Situation.java          ESCAPE, HEAL, ENGAGE, APPROACH, CHASE, IDLE（id 来自 situations.json）
    SituationLayer.java     滞回、距离段、"近"判定、lowFallback
    Selector.java           门控 → 适合度剔除 → 权重抽签 → 失败冷却；写 UtilityTrace
    CommandLayer.java / Command.java / CommandConstraint.java
    Snapshot.java           SelfView、List<EnemyView>、InventoryView、ActionReport、事件；无身份字段
    WorldQuery.java         接口：准星射线、视线、弹道、落点安全、转头耗时估计
    Mechanics.java          纯计算：ticksToReady、ticksToFall、暴击条件、珍珠弹道、Lunge 冲量、有效距离表
    Rng.java                每兵 SplittableRandom（种子可复现；测试可换回放桩）
    TargetSelector.java     目标保持与换目标（§6.10），纯 Java；候选列表由适配器给
    dist/                   Dist：Fixed、Uniform、Normal、ExGaussian、Empirical、Bernoulli
  skill/                    —— 纯 Java；一个技能一个类 ——
    Skill.java / SkillRun.java / Timeline.java / SkillContext.java / Purpose.java
    reflex/    TotemSwap, ShieldReact, JumpReset, EquipmentNormalizer
    melee/     PlainHit, CritTiming, SprintHit, AxeBreak, StunSlam, MaceSmash, SpearPoke, WaitOut
    mobility/  ArcApproach, Pursue, Retreat, LungeSwap, WindJump, ElytraDive, PearlThrow, PearlWindBoost, WebPlace, WindChargeShot
    sustain/   Eat（用途 heal / feed / buff）
    ranged/    CrossbowVolley, KeepRange
    idle/      FollowSlot, Wander
    cmd/       Recall, TntBreach, HoldFormation
    legacy/    LegacyMelee, LegacySustain, LegacyOffhand, LegacyMace（迁移期，C9 删除）
  control/                  —— 纯 Java；连续控制器（§4.5）——
    Strafe, AimTrack, ElytraFlight, PathFollow, EatMove
  perception/               —— Minecraft 适配器 ——
    WorldTape, SnapshotBuilder, InfoModel(B2), EventLatch, SwingWatcher
    aim/ AimModel（接口）, RateLimitAim（默认）, FittsAim（默认关）, Sensitivity
  mech/
    WorldQueryImpl, InputWriter, TerrainTools（原 Survival 的放块 / 挖掘 / 搭路，供 Pursue）
  data/
    ContentRegistry（加载 src/main/resources/fakesoldiers/，校验，§10.1）, StyleRegistry, TierTables, SituationTable,
    FactionTable, ProfileResolver, HabitView, ProfParams
  assign/
    Assignment（全 brain 唯一允许读 Rank 的类）, UnitRecord
    HabitDraw（S3 之前的最小分配钩子：只抽 perUnit 习惯，§8.6；不读军衔）
```

寻路（2026-10-25 先行落地）：纯 Java 部分在 `control/nav/`，Minecraft 适配器 `mech/McBlockGrid`，每兵调度在根包 `Navigator`，见 docs/NAVIGATION.md §11；`Pursue` 拆出时包住 `Navigator`。

迁移完成后：`BotUnit`、`MaceFighter` 删除；`NullArmy` 只保留出兵、待命、Totem of NULL、发阵型命令；`Survival` 的地形工具移入 `mech/TerrainTools`。

### 2.3 核心接口

```java
public interface Skill {
    String id();                                      // 与 skills/<id>.json、prefs 键一致
    Set<Purpose> purposes();                          // 能以哪些用途出现（珍珠：ESCAPE、CHASE）
    /** 门控：背包 + 该做法所需原子档位与用途 + 机制前置（ATOMS）；档 0 基础做法保留。也是第 0 步的 require，二者同一谓词 [X5] */
    boolean ready(SkillContext c);
    /** 机制适合度 0..1：射程、落点安全、转头暴露、蓄力。不含"想不想" */
    double suitability(SkillContext c);
    /** 有效距离（解析式或查表，缓存 10 tick）[X9]；情境层判"近"用 */
    Range effectiveRange(SkillContext c);
    /** 是否计入"近"判定。Retreat、WaitOut 为 false [X1] */
    default boolean countsForNear() { return true; }
    SkillRun start(SkillContext c);                   // 抽本次参数（误差、间隔），整次执行内不变
    Status tick(SkillRun r, SkillContext c, IntentSink out);   // RUNNING / SUCCESS / FAILURE
    Interruptibility interruptibility(SkillRun r);    // 当前步 NEVER / AT_STEP_END / ANY
    default Decision onSituationChange(SkillRun r, SkillContext c, Situation next) { return Decision.YIELD; }
    /** 被中止后的清理时间线（换回胸甲、切回主武器、松右键），可为空 [X3] */
    default Timeline onAbort(SkillRun r, SkillContext c) { return Timeline.EMPTY; }
    /** 被拒绝时：步骤不前进；连续被拒超过 maxDenied tick 则 FAILURE */
    default void denied(SkillRun r, Intent i) { r.deniedTicks++; }
}

public final class SkillContext {
    final Snapshot snap;      // 已含延迟与可见性；没有 name / rank / faction 字段
    final WorldQuery world;
    final ProfParams prof;    // 本技能当前档参数
    final HabitView habit;    // 习惯参数，已按 kit / 武器 / 情境桶解析
    final Purpose purpose;
    final Rng rng;
}
```

规则：技能只读 `SkillContext`、只写 `IntentSink`；不读别的技能的 `SkillRun`；不调 `BotInput`。

`Purpose` 全集（Java 枚举大写；JSON 一律写枚举的小驼峰形式，如 `webSelf`）：

```java
public enum Purpose {
    ATTACK,                 // ENGAGE 内出手
    ENGAGE,                 // ENGAGE 内不出手的换位（pearlThrow:engage 绕后 / 侧翼）
    HEIGHT,                 // ENGAGE 内抢高接锤（windJump:height）
    APPROACH, CHASE, TRAVEL,
    ESCAPE, WEB_SELF, WEB_ENEMY,          // 三者都算逃逸用途，参与"近"判定（§6.2）
    HEAL, GAP, FEED, BUFF,
    ASCEND, DESCEND, STRIKE, FOLLOWUP     // 锤套连招阶段槽（§6.9）
}
```

### 2.4 身份隔离

| 层 | 能看到身份吗 | 怎么保证 |
|---|---|---|
| `core` / `skill` / `control` | 不能 | `Snapshot`、`SkillContext` 没有身份字段；Gradle 任务扫源码，出现 `import net.minecraft`、`Rank`、`NullArmy`、任何角色名 / 势力名即失败 |
| `data.ProfileResolver` | 只看档案 id | 档案 id 是数据，解析结果 `ResolvedProfile` 不含 id 以外的身份 |
| `assign.Assignment` | 读军衔两次：选 kit、档位偏移（REALISM §7.2 第 3 条） | grep 白名单只有这一个类 |
| 调试 | `UnitRecord` 记录势力 / 军衔 / 原型 / 抽签日志 | 只进日志，不进 `Brain` |
| `perception.SnapshotBuilder` | 调 `Hostility` 判敌我 | 只决定 `targets` 放谁，不写入身份字段 |

### 2.5 调度与开销（估算，未实测）

| 环节 | 频率 | 100 个交战兵合计 | 控制手段 |
|---|---|---|---|
| `WorldTape.record` | 每世界 1 次 | < 0.2 ms | 预分配环形缓冲，32 tick |
| 目标搜索 | 每兵每 4 tick，按 id 错峰 | 0.3–0.8 ms | 8 格网格索引替代每兵 `getEntitiesByClass` |
| B2 视线射线 | 缓存、错峰与预算见 §3.9 | 实测见 §3.9 | 身体视线与名牌规则见 §3.8 |
| 快照 + 情境分类 | 每兵每 tick | 0.2–0.5 ms | 快照对象复用 |
| 选择器 | 只在决策点（§6.5） | < 0.2 ms | 门控按背包版本号缓存；失败冷却防重抽循环 `[X5]` |
| `effectiveRange` / 弹道 | 候选进入时，缓存 10 tick | < 0.5 ms | 解析式 / 查表，不每 tick 积分 `[X9]` |
| 技能 tick + 仲裁 | 每兵每 tick | 0.1–0.3 ms | Intent 对象池 |
| 准星射线 | 有攻击申请时 | ≈ 0.5 ms | 沿用 BotInput |
| A*（B3） | 全局预算 | 固定上限 | 每 tick 合计 2000 次节点展开（AI 助手代定），超预算沿用旧路径；已落地，见 docs/NAVIGATION.md §7 |

- LOD：离任何真人 > 64 格的兵每 4 tick 决策一次；目标在 16 格内的兵始终每 tick 跑（far，`-Dplayerecho.lodFar=false` 关）。闲置兵（restful）每 4 tick（perf_1106 P2）。其余兵按注意力档（docs/design/engage_tiers.md，`-Dplayerecho.engageTiers=false` 关）：满档每 tick（接触、精细动作、警觉窗），半档每 2 tick（战斗在附近），自动驾驶每 4 tick（往远处的仗走、前路简单）；满档条件在本该跳过的 tick 成立当场决策。不决策的 tick 里 `BrainSystem` 仍对该兵调用 `release()`（刷新 `stamp`，否则 `BotInput.active()` 在 stamp 超过 2 tick 时返回 null，交还 Carpet，`BotInput.active`），然后按上一帧回填移动键、疾跑、潜行、视角与持续右键；动作队列（`act()`：攻击、右键、切格）不回填，避免重复出手。
- 验收线：100 个交战兵，`brain.*` 合计 p95 ≤ 5 ms/tick（spark 复核）。假人自身物理另报。`NullArmy.MAX_UNITS = 40` 需要先改成可配置才能压测。

---

## 3. 感知快照与 B1 拟人参数

### 3.1 `Snapshot` 内容

| 部分 | 字段 | 精度 |
|---|---|---|
| `self` | pos、vel、yaw、pitch、onGround、fallDistance、hp、absorption、food、sprinting、usingItem、activeItem、useTicks、hurtTime、freshHit、maxHit、inWater、gliding、vehicle、climbing、attackProgress、itemCooldowns、chestSlot、mainHandClass、kitClass、hitsInRow、fireworkBoostLeft、prevAttack、justPopped | 服务端当前值（自己的状态真人都知道） |
| `inv` | 按物品选择器的快捷栏格号索引、数量、耐久、副手、`version`（背包变化计数） | 当前值 |
| `targets` | id、pos、estVel、eye、dist、dy、blocking、blockingTicks、mainHandClass、swingAgo、estCooldown、swingInterval / swingSpread / swingIntervals（看到的挥手节奏，§7.2 J）、facingMe、headYaw（头朝向，1b Backstab）、hurtTime、onGround、gliding、visible | WorldTape 的 t−d 帧 |
| `report` | 上一 tick 每个动作执行 / 丢弃及原因、实际选中格、是否发生挥手、物品是否被消耗（§3.6） | BotInput 回报 |
| `cmd` | 命令约束 | 命令层 |
| `mem` | B2 最后已知位置与时间 | InfoModel |
| `kitReach` | 本兵 kit 中最长近战武器的触及（分配时算，kit 变化时重算）`[T2]` | 分配 |

派生字段的计算：

| 字段 | 计算 |
|---|---|
| `freshHit` | 本 tick 受到一次新伤害（沿用现行 `Survival.observe`） |
| `hitsInRow` | 自上次自己命中对手以来连续被命中的次数；自己命中一次清零 |
| `fireworkBoostLeft` | 当前锤兵宿主经 `MaceProbe.fireworkBoost` 观察附近仍附着于自身的存活烟花：有则1、否则0。字段名保留，但不是精确剩余tick，不读取烟花随机寿命；普通宿主保持默认0 |
| `prevAttack` | 设计为上一次 SUCCESS 的攻击技能类别 ∈ {crit, sprint, plain, none}，离开 ENGAGE 超过40tick置none；当前生产代码尚未写入，实际保持默认NONE。桶与HitBait已读该字段，不能称上一击条件化已完整接通 |
| `justPopped` | 自己的图腾在最近 100 tick 内触发过 |
| `kitClass` | 来自 kit 的 `kitClass` 标签（§10.1），分配时写入 |

不放进快照：对手血量（原版客户端看不到）、对手攻击冷却真值（REALISM §6：由挥手推算；只有视线内看到的挥手才更新 `swingAgo` / `estCooldown`，墙后的挥手不算，REALISM §2）、对手按键、任何身份字段。`crosshair` 只在 `inReach` 时算（只有触及内的出手技能读它），触及外恒为 false。

### 3.2 感知延迟（B1a，2026-10-26 落地设计见 §3.7）

| 参数 | 值 | 来源 |
|---|---|---|
| 连续视图延迟 d | 1（服务端到客户端）+ 1（插值）+ r_simple | REALISM §4 B1；r_simple 按 `reaction` 档的 ex-Gaussian（§7.2 R），每 10 tick 重抽一次，读到的帧号单调不减 |
| 离散事件 | 事件在 t − 2 帧（只算传输与插值）首次可观测，再加一次判断性反应 r_judge 才进决策 | data / tree；r_judge 按 `reaction` 档的 ex-Gaussian |
| 对手冷却 | 挥手节奏从延迟视图里看到的挥手推算（`SwingWatcher` 逻辑在 `SnapshotBuilder`） | REALISM §6 |

反应分布的类型写在 `skills/reaction.json` 的档位里。§14-2 已裁决改用 ex-Gaussian，B1a 落地时切换（§3.7.2）。

### 3.3 B2 信息模型

当前信息模型统一见 §3.8（目标记忆、听觉、名牌）与 §3.9（范围、视野、索引及预算）。旧 B2 的无条件知晓位置与固定遗忘时间已被取代。

追猎（`hunt`，REALISM 叙事例外第 16 行；AI 助手 11-01 裁决，一套大脑 S2，所有单位一份实现在外壳 `BotUnit`）：追猎目标从未被本兵看见 / 听见 / 打中过本兵、且此刻看不见时，不进 `TargetSelector` 候选、快照没有目标；同维度时只知大致方向——每 max(10, 一次判断性反应) tick 重估一次方位 = 真实方位 + N(0, 10°)（AI 助手代定），命令层锚点 = 本兵位置 + 该方位 × 16 格（不暴露距离），兵往那边走着搜；看见、听见或被它打中后锁定，之后看不见时按目标记忆的估计位置走、按遗忘规则丢（丢了退回只知方向）；不同维度时没有方向、不追。常规获取只用当前可感知信息。锤兵（指挥官、军队 _slicee）读同一份；独立重锤手在 S1 前仍走 `MaceSenses`（看见 / 听见才知，没有方向），见 `MACE.md`。

### 3.4 瞄准与转头（B1b，落地设计见 §3.7.3）

视角申请的值是"目标方向"，技能不各自限速。`InputWriter` 写完全部捆之后统一经过本兵的 `AimModel`（纯 Java，`brain/control/AimModel`）算出这一 tick 实际转到的 yaw / pitch，再交输入层 HEAD 执行：

```
targetDir = 延迟视图位置 + estVel × (d + leadTicks)      技能照旧申请 Aim(at)；d 已在快照里
Δ          = AimModel.step(current, targetDir)          Fitts 时长的最小加加速度主运动 + 终点误差 + 修正 + OU 漂移；无硬上限
Δq         = round(Δ / f) · f                           f = (s·0.6+0.2)³·8·0.15 度，s = 本兵灵敏度
```

- **不设 32° / 20° 硬上限**（§14-1，§3.7.5 第 1 条给出作者数据对照）。转速由主运动时长决定：幅度 A 的一次甩动用 T = a + b·log₂(1 + A/W) tick，最小加加速度轨迹的单 tick 峰值约 1.875·A/T。
- **终点误差 = 首次误差 + 修正衰减**（修 `[T8]`）：每次新甩动按幅度抽终点误差（沿运动方向的过冲 / 欠冲 + 横向），之后每 tick 按 τ 衰减并叠加 OU 漂移。出手仍以真实准星为准（`crosshair`），所以低档兵是"晚几 tick 才打中"，不是"永远打不中"。
- **灵敏度量化默认开启**：每兵在分配时抽 s ∈ U(0.30, 0.60)（AI 助手代定）。作者 08-10、10-16 两个录像的小幅转头落在 0.120° 格点上，对应 s ≈ 44%。
- **转头耗时进入适合度**：`WorldQuery.turnTicks(from, to)` 按 Fitts 时长估计。现有士兵技能都不读它（P2 / S2 的技能才读），B1b 只提供实现（§11.4 E40）。
- 锤兵的视角统一经过 AimModel（`SoldierHost.Mace` 与 legacy 对照开关一套大脑 S3 已删）。

### 3.5 B1 其他条目的落点

| B1 条目 | 落点 |
|---|---|
| W-tap（0.85 松疾跑、0.95 出手） | `SprintHit` 的习惯参数 `releaseAt`、`hitAt`（`_base` 默认 0.85 / 0.95） |
| 按挥手预举盾 | `ShieldUse` 读 `targets[i].estCooldown`（档 2 起） |
| 预判跳跃卸力 | `JumpReset`，成功与否由反应 tick 是否落进窗口自然决定（§7.2 表 J） |
| 弧线接近 | `ArcApproach` |
| 被连 2 下跳、4 下扔珍珠 | `JumpReset` 触发条件 `hitsInRow ≥ habit.jumpReset.triggerHitsInRow`（`_base` 2）；ESCAPE 的进入条件含 `hitsInRow ≥ habit.escapeExtraTrigger.hitsInRow`（`_base` 4），见 §6.1 分类伪码 |
| 回血先拉开到 12 格 | HEAL 是两步：先 `retreat:gap` 拉到 `heal.gapDistance`（`_base` 12），再 `eat:heal`；`eat:heal` 的适合度要求距离已达 `gapDistance`（§6.3）。legacy 档案 `gapDistance = 0`，退化为现行 `gap()` |
| 图腾 / 副手（2026-10-26 作者裁决） | 副手常态放什么（图腾 / 盾 / 混合）与何时换是每兵习惯 `offhand.default` + 换手策略（§3.7.4）；换手只由看得见的线索触发（自己 HUD 的血量、刚挨的那一下有多重、看到的重锤下坠），并经 B1a 判断性反应，从不由"这一下会致命"触发。完整分布归 S3，按录像测；B1 先放一个临时的每兵抽取（设计值，标"临时"） |
| 斧破盾反应 | 对手举盾（开始用盾，看得见举起的动画）在 t − 2 帧首次可见，再加 r_judge 才出斧（D30：`axeReaction` = `reaction.judge`），见 §3.7.2 |
| 换目标（远处几乎必换） | 一个命中间隔只掷一次换目标（打中后那一次）；周期检查只考虑"注意到的"候选（在视野内且 r_judge tick 前也在）；被打的 HIT_BY 考虑经 r_judge 延迟送达（§3.7.2）。交战中受击换目标见 §3.7.2 |

### 3.6 `ActionReport`：执行结果回报

`InputTick.head()` 已经决定每个动作执行还是丢弃（例如选格 / F / Q 处理后仍在用物品时丢弃左右键，具体顺序见 INPUT）。新增：把结果写进每兵一份 `ActionReport`，下一 tick 进快照。它只是输出，不改变 BotInput 的状态语义，"输入层是唯一修改兵状态的地方"（REALISM §3）不变。

| 字段 | 用途 |
|---|---|
| `attack: EXECUTED / DROPPED_USING / DROPPED_NO_TARGET / NONE` | 时间线的攻击步以此判定是否完成 `[D1][X4]` |
| `swingObserved` | 同上；判定"出手真的发生" |
| `selectedSlot`、`selectedItem` | 切格步以实际选中物判定 `[X4]` |
| `useStarted`、`usingItem`、`useTicks` | 进食 / 举盾步判定是否在推进 `[X4]` |
| `consumed` | 物品是否被消耗 |

### 3.7 B1 落地设计（2026-10-26）

目标数据：`对局复盘` §2–§3（0.2.0 士兵对作者 40 份录像）。作者 10-26：「优先让每个个体的技能和行为更像真人，再考虑协作」，所以 B1 以拟人带为准，强度变化照实报告（REALISM §6）。

#### 3.7.1 数据流与纯度

```
END_SERVER_TICK  BrainSystem.tick
  0. WorldTape.record(tick)        perception（MC 适配器）：登记过的实体每 tick 记一帧，环形 32 帧
  1. 每兵 SnapshotBuilder.build    目标的连续量读 t − d 帧（ViewDelay），离散事件读 t − 2 帧；自身状态照旧读当前值
     BotUnit.selectTarget      HIT_BY 经 EventLatch 延迟送达（11-07 起进 SimpleTargetPolicy 的 HIT_BY 来源）；XHAIR 打中别的敌人后按表掷
  2. 技能 → 仲裁 → InputWriter     写完全部捆后 BotInput.commitLook：AimModel.step 把目标朝向换成本 tick 实际转到的朝向
下一 tick HEAD                     setYaw / setPitch（已限过）；按键走的方向若前方危险就不按（hazard 复查）
```

| 类 | 包 | 纯 Java | 内容 |
|---|---|---|---|
| `WorldTape` | `perception` | 否（读实体） | 按实体记帧：位置、眼高、头朝向、视线方向、是否在用盾（`raising`）、是否格挡生效（`blocking`）、主手类别、挥手状态、hurtTime、着地、滑翔。按需登记（被读到就开始记），100 tick 没人读就丢 |
| `ViewDelay` | `core` | 是 | 每兵一份：d = observe + interp + r_simple，每 `resampleTicks` 重抽，返回的帧号单调不减 |
| `EventLatch` | `core` | 是 | 事件 → 首次可观测 tick + r_judge → 决策可见的 tick；同一事件不重复入队 |
| `Notice` | `core` | 是 | "注意到"判定：候选在本兵视野设置的视锥内（0.6.0 起，§3.9；原为水平半角 `noticeFovDeg` 60°），且 r_judge tick 前也在（两帧都取 t − 2 起算的延迟帧）；纯几何函数 |
| `AimModel` | `control` | 是 | §3.7.3；状态在 BotInput 里的实例，参数来自本兵抽到的 `aim` 档、灵敏度和速度系数 |

`brain/core`、`brain/skill`、`brain/control` 不 import `net.minecraft`（`checkBrainPurity` 照旧扫）。`AimModel` 放在 `control` 而不是 §2.2 原写的 `perception/aim`：它是纯计算的连续控制器，放进纯度检查范围才能 JUnit 测；`perception` 是适配器包。准星判定（`crosshair`、`inReach`）由宿主适配客户端画面，实体箱用下文 B1 插值；左键分流、切格前取准星和服务端接受检查统一见 §2.1 BotInput 输入模型。

#### 3.7.2 B1a：延迟视图与事件锁存

**连续量**（`targets` 的 pos、eye、estVel、dist、dy、blocking / blockingTicks、mainHandClass、挥手节奏、facingDot、headYaw、hurtTime、onGround、gliding）读 t − d 帧。d = 1 + 1 + r_simple，r_simple ~ `reaction.<档>.simple`，每 10 tick 重抽一次，帧号单调不减（视图不倒退）；历史不够时读最老的一帧。`visible`（视线）仍按实体当前状态每 4 tick 查一次（本来就有最多 3 tick 的刷新延迟）。外推瞄准 `estVel × (d + leadTicks)`：延迟越大外推越远，匀速时抵消延迟，换向时留下误差，这就是跟踪误差的主要来源。

**离散事件**读 t − 2 帧（只算传输与插值，判断性反应另加，不与 r_simple 重复计）：

| 事件 | 首次可观测 | 进决策 | 用在 |
|---|---|---|---|
| 对手开始用盾（`raising`：在用、物品是盾） | t − 2 帧里第一次看见 | + r_judge（每次举盾在 `AxeBreak.start` 抽一次） | `AxeBreak` 的档位做法：`raiseTicks ≥ r_judge` 才出斧。录像口径从"开始用盾"算（replay §2：law 的 `using` + 盾），格挡要再过 5 tick 才生效，真人看的是举盾动画；所以门控从 `blocking` 改为 `raising`，出斧时格挡还没生效就是一下普通斧击 |
| 被敌人打中（HIT_BY） | 受击位置与掉血 | 未锁敌时按反应延迟送达 | 有有效交战目标时，`ThreatTable` 按伤害、命中次数、距离和保持时间判断是否切换，见 AC-HITBY-1。明确指定的追猎和攻击命令优先。 |
| 自己血量越线（图腾） | 当 tick（自己的 HUD） | + r_judge | `OffhandSwap` 的反应倒计时改抽本兵的 r_judge（§3.7.4） |

**注意到（Notice）与每个命中间隔只掷一次**：周期检查（PERIODIC）只在"注意到的"候选里找另一名：候选在 t − 2 帧相对本兵 t − 2 帧朝向的水平夹角 ≤ `noticeFovDeg`（60°，AI 助手代定：原版默认视野 70° 在 16:9 屏幕上的水平半角约 51°，PvP 玩家多开 90–110°；0.6.0 起改为每兵的视野设置换算的视锥，§3.9），且 t − 2 − r_judge 帧也在视野内；一个命中间隔只掷一次：打中后（STRUCK）那一次开始新的间隔，间隔里已经掷过（打中后、HIT_BY、喊话、周期检查任一）就到下次打中前不再掷，除非已经 2 × `considerEvery` tick 没打中过（不在连续出手）且离上次掷过了 `considerEvery` tick。打中后、HIT_BY、喊话不受注意限制。依据：replay §3 "远处几乎必换目标"（Δ ≥ 2 格时 111/122，真人 0.68–0.78）。`target.switchByDelta` 是按真人"相邻两次命中之间换没换"拟合的，已经含了真人自己的注意与反应；一次命中间隔里旧代码掷 1–3 次（打中后一次 + 周期检查），按 0.68 掷两次就是 0.90。所以 B1 的做法是让一个命中间隔只掷一次（打中后那一次），周期检查只用于没在连续出手、又注意到更近敌人的时候。首轮开发服把注意门控也加在打中后的考虑上，0.5–2 格档换目标率从 0.33（n = 60）掉到 0.05（n = 37），低于真人 0.27：注意被算了两遍，第二轮改成"注意只管周期检查、打中后 20 tick 内不做周期检查"；第四轮（REG 场景）Δ ≥ 2 格仍是 16/16（同一间隔里 HIT_BY、喊话、周期检查各自还能再掷），改成现在"一个间隔一次"。

**分档**：`reaction`（与 `aim`）在 S3 之前也由 §8.6 的过渡钩子按金字塔抽档，`assignMin` = 1（这两项没有档 0）。

| 档 | r_simple | r_judge | 依据 |
|---|---|---|---|
| 1 | exgauss(μ 2.5, σ 0.7, τ 1.3)，截断 [1, 8] | exgauss(μ 3.0, σ 1.2, τ 2.4)，截断 [1, 20] | 设计值；judge 开发服首轮校准 |
| 2 | exgauss(2.0, 0.6, 0.9) | exgauss(2.3, 1.3, 1.3)（0.7.9 part 6，原 (2.5, 1.1, 1.6)） | judge 档 2 ≈ 作者：举盾 → 切斧链 P(≤ 5) 0.28 vs 作者木桩 p25 5.25 ≈ 0.25（AC-PA-3）；simple 未核 |
| 3 | exgauss(1.5, 0.4, 0.3)（0.8.0 part 3，原 (1.5, 0.5, 0.6)） | exgauss(1.8, 0.9, 0.5)（0.8.0 part 3，原 (1.8, 1.2, 1.0)） | 完美体：μ 已是顶尖真人量级（simple + observe 1 + interp 1 ≈ 3.5 tick ≈ 175 ms），不前移；σ、τ（走神长尾）削掉。judge σ 取 0.9 不取 0.7：AC-B1-6 的单一值占比按混合档算，离线 0.191（`最高档验收表` §6）；P(链 ≤ 5) ≈ 0.59 |

开发服校准（B1-S，2026-10-26）：初值 judge = exgauss(3.5, 0.8, 2.0) / (3.0, 0.7, 1.2) / (2.5, 0.6, 0.8) 时举盾 → 切斧 p25 6 tick，但最多的单一值占 0.315（n = 54），分布太尖；σ、τ 放宽到上表后 p25 6、单一值最多占 0.214（n = 56）。

标定目标（整条链，不是单个参数）：举盾 → 切斧 = 2 + r_judge + 1（HEAD 执行）≈ 作者木桩 p25 5.25 tick（n = 106，style_profiles 认为这是反应的上界）；背对受击 → 转回 20° 内 = 1 + r_judge + 甩动时长 ≈ 作者中位 14 / 远端 12（replay §2）。参数先取上表，开发服按 AC-B1 校准，校准结果回写本表。

**客户端插值（外部研究 BV1meRvBEEDi，2026-10-26 加入 B1a）**：原版客户端判定攻击时，自己用预测的当前位置，对手用插值后的碰撞箱。1.21.11 `PositionInterpolator`（javap 核对）：服务端每 `trackTickInterval` tick（玩家 2）发一次位置，客户端下一 tick 收到，收到时 step = 3，之后每个客户端 tick `pos += (目标 − pos) / step`、step−−。所以把人打飞之后，对方的真实位置在自己看到的位置后面，而自己的真实位置在对方看到的前面：先手的一方更容易接着打中、对方更难还手，这是连击的机制基础，W-tap / S-tap / 横移拉距离都在利用它。本 mod 原来的准星（`BotInput.crosshair`）对的是实体当前的服务端碰撞箱，兵永远打真实位置，没有这层不对称。B1a 起兵的准星对实体按"兵的客户端画出来的"碰撞箱判定：真实碰撞箱平移到 `WorldTape.clientPos`（按上面的规则从录像带模拟，读上一 tick 末），方块照旧按当前状态；判中后照服务端 `onPlayerInteractEntity` 用当前物品对真实碰撞箱验接受范围，不过就丢弃（等于打空，真人也一样）；切格前准星与审计的共用规则见 §2.1 BotInput 输入模型。`/playerecho dev seenbox` 可切回旧写法作对照。

**瞄准点先验（同一来源）**：斜对对手时瞄碰撞箱上离自己最近的那条边，同高时俯仰接近 0，不瞄中心。`EnemyView.nearestPoint`：外推后的碰撞箱（半宽 0.3、高按眼高 / 0.9）上离自己眼睛最近的点，往里收 0.1 格。真人数据没有和它矛盾的项（作者命中误差 4.7–9.7° 本来就大于瞄中心的误差），所以作为 AimModel 的目标点；L 档 legacy 对照路径照旧瞄眼睛。

#### 3.7.3 B1b：AimModel

每 tick 输入当前朝向 C、目标朝向 D（`Aim` 的世界点换算），输出本 tick 实际朝向。状态：主运动（起点、时长 N、已走 k）、终点误差 e（yaw / pitch 两维，度）、量化余数。

1. **新甩动**：当前没有主运动、且 |D − C| > `throwDeg`（10°）时开始一次主运动：A = |D − C|，N = max(1, round(speed · (a + b·log₂(1 + A/W))))；终点误差 e₀ 沿运动方向 ~ Normal(over·A, sdAlong·A)，横向 ~ Normal(0, sdCross·A)，再叠加 Normal(0, floor)。
2. **主运动中**（k < N）：剩余 R = (D + e) − C，本 tick 走 R · g，g = (s((k+1)/N) − s(k/N)) / (1 − s(k/N))，s(τ) = 10τ³ − 15τ⁴ + 6τ⁵（最小加加速度）。每 tick 用当前的 D 重算 R，所以目标移动时轨迹自然弯过去。
3. **主运动后**：e ← e·exp(−1/τ) + OU 漂移（均值回复 θ，稳态标准差 `ouDeg`），本 tick 走 R · `trackGain`。剩余又超过 `throwDeg`（目标甩开、误差过大）就回到第 1 步，开始一次修正甩动。
4. **量化**：Δ 按 f 取整，余数留到下一 tick；pitch 截断到 ±90°。
5. **平滑追踪（F6a，盾斧对抗设计 F6）**：跟着目标瞄（不是 steady）、且本 tick 的 D 比上一 tick 挪了 0.3°–20° 时（目标在动、我在跟），主运动中剩余超出计划不中止重来（第 2 步续上新的 D），每 tick 的 g 不低于本档 `pursuitGain`（主运动与主运动后都是）。D 不动或一 tick 挪超过 20°（换目标、绕到身后）时照旧，静止目标逐位不变。改前持续转动的目标（≥ 6°/tick）下甩动反复中止、按最小加加速度从慢起步重来，追不上（夹具疾跑绕圈 58–77% 的 tick 在甩动里）。
6. **视觉修正按箱子判（F6c）**：`Aim` 可带目标碰撞箱在屏幕上相对 D 的偏航 / 俯仰范围（`Aim.Box`，近战与 aimTrack 由 `AimTrack.track` 按外推后的箱子算）。给了时第 3 步"准星在目标外"按箱子判；没给时按以 D 为圆心、半径 `tolDeg` 的圆（改前写法）。`tolDeg` 仍决定 OU 漂移的大小（min(ouDeg, 0.7 × tolDeg)），不变。改前瞄点贴着箱子边，圆的一侧伸出箱子外，夹具里离箱 tick 的 48–74% 被当成还在。

瞄准点（近战、aimTrack，`AimTrack.predictedPoint`）：延迟视图外推到客户端画出来的位置再加 `leadTicks`（§3.7.2），取碰撞箱上离自己眼睛最近的点（内缩 0.1）。**自身移动前置（F6b）**：转头下一 tick 才生效，那时自己已又走了一步；最近点按 e + d 取、再平移 −d 交给输入层，d = `selfLead` × 上一 tick 自己的水平位移（`SelfView.lastMove`），竖直不前置。出手门的容差路（`MeleeSkill.aimed`）按同一个外推后的箱子判当前准星在不在箱子上（F6c）；耐心路不变。

| 档 | a / b（tick） | W | over / sdAlong / sdCross | floor | τ | ouDeg | 依据 |
|---|---|---|---|---|---|---|---|
| 1 | 1.2 / 2.4 | 10° | 0.06 / 0.18 / 0.08 | 4° | 7 | 10° | 外推 |
| 2 | 1.0 / 2.0 | 10° | 0.06 / 0.15 / 0.06 | 2.5° | 4 | 8° | ≈ 作者（AC-PA-3②）；探针过冲 0.75 > 作者 0.58。0.8.0 part 3 试过 sdAlong 0.12，整套与单跑里 `ac_p2_escape_combo`（AC-P2-34）落点中位 19.7 / 19.9 < 20，退回 0.15，待查（TODO 6d） |
| 3 | 1.0 / 1.7 | 10° | 0.06 / 0.06 / 0.02 | 1.0° | 1 | 3° | 完美体（0.8.0 part 3）：转头速度 a / b 取顶尖真人量级、不取瞬时；过冲、跟踪抖动属执行误差，压到灵敏度量子的数倍（不取 0：鼠标手部运动有散度，0 会逐 tick 精确到量子） |

开发服校准（2026-10-26，B1-F 场景）：OU 稳态标准差初值 2 / 3 / 4.5° 时命中误差中位 3.2°（n = 1,015），低于作者木桩 4.7°；改 5 / 7 / 9° 后 4.49°（n = 883），再改到上表 6 / 8 / 10°。

每兵另抽速度系数 `aim.speed` ~ LogNormal(中位 1, σ 0.2)（乘在 N 上，同档的兵快慢不同）与灵敏度 s。`trackGain` 0.6、`throwDeg` 10°、OU θ 0.15 全档相同。`pursuitGain`（F6a）档 1 / 2 / 3 = 0.6 / 0.65 / 0.7；`selfLead`（F6b）档 1 / 2 / 3 = 0 / 0.5 / 1.0（熟练玩家对自己的横移有本体感补偿，新手没有；同目标预测的档分）。

标定目标（replay §2，同一口径在开发服测，AC-B1-1 至 AC-B1-4）：偏角 ≥ 45° 的转向 1 tick 内到 15° 内作者 3%（9/287）；单 tick 最大 yaw 中位作者 23.3°、远端 28.1°；过冲 ≥ 10° 作者 0.58、远端 0.47；命中时水平误差中位作者实战 9.7°、木桩 4.7°。按上表（档 2），A = 90° 时 N ≈ 7.6 tick、峰值约 22°/tick；A = 180° 时 N ≈ 9.5、峰值约 36°/tick；A = 45° 时 N ≈ 5.9、峰值约 14°/tick。b 的初值 1.9 / 1.6 / 1.3 在单元模拟（1000 次 45°–180° 甩动、目标漂移 ±4°/tick）里 1 tick 到位 8.9%、峰值中位 31.6°，比作者快，所以放慢到上表（模拟 3.3%、26.1°、过冲 ≥ 10° 0.50）。

#### 3.7.4 副手习惯与换手策略（2026-10-26 作者裁决）

副手常态放什么是每兵习惯，不是反应问题。B1 先做挂点和一个临时抽取。B1 要修的只是信息泄漏（图腾在致命 tick 才出现、换手由客户端看不到的信息触发），副手放什么不设拟人目标：

| 习惯 | 取值 | 临时抽取（每兵） | 状态 |
|---|---|---|---|
| `offhand.default` | shield / totem / mixed | 类别 {shield 0.4, totem 0.3, mixed 0.3} | **临时**设计值：三种都抽得到，不按任何一个人匹配（作者 10-26：副手是习惯，作者自己的份额只是一个人的习惯，不作目标）。完整分布 S3 |
| `offhand.totemAt` | 血量（含吸收）线 | Normal(9, 1.5) 截断 [5, 12] | **临时**；作者空 → 图腾的触发之一是 HP ≤ 10 且对手 ≤ 8 格（20 / 147 次）；legacy 原为 6 |
| `offhand.mixedEngage` | 距离 | 8 格 | 作者空 → 盾的主要情境是对手 ≤ 8 格（14 / 26 次）；另一个触发"24 格内无人时补图腾"（64 / 147 次）已由 mixed 的"目标不在 8 格内就图腾"覆盖 |

换手策略（`TotemSwap` + `EquipmentNormalizer` 共用的 `OffhandSwap` 序列，选格 → 下一 tick F）：

- 要图腾：自己 HUD 的血量（含吸收）≤ max(`offhand.totemAt`, 最近单下最大掉血)。两项都是兵自己看得到、感觉得到的：血条，和刚挨那一下掉了多少（`Survival.observe` 的 `maxHit`，按 0.998/tick 衰减）。"再挨一下同样重的就死"是真人会做的推断；不读"这一下会不会致命"。重锤下坠预判（看到对手滑翔且朝我、高于 5 格）是 B4 `MaceThreatReact` 的挂点，本步不做（0.8.0 part 7 已由 `MaceDefence` 实现，含估计致死时的主手图腾层，见 design/mace_defence_drift_design.md、验收记录 §17b）。
- 已拿着图腾时保持到血量回到 max(`safeFloor` 10, 线 + `safeMargin` 2)（现行）。
- 常态 home：shield → 盾；totem → 图腾（快捷栏没有图腾时退回盾）；mixed → 目标在 `mixedEngage` 格内时盾，否则图腾。
- 每次换手的反应倒计时抽本兵的 r_judge（§3.7.2），替换 L 档固定的 U[2, 4]。

#### 3.7.5 已定的取舍（§14 补充，2026-10-26 AI 助手定，可逆）

1. **不保留 32°/tick 上限。** 作者数据（replay §2，本地逐 tick 朝向，n = 364 次转向）：单 tick 最大 yaw 中位 23.3°、p90 40°；转动 tick 的 p99 41.5°。32° 会截掉约 20% 转向的峰值（p75 以上），而且只截快的一端，分布形状不对。改由 Fitts 时长决定峰值：大角度甩动峰值可以超过 32°，小角度慢。
2. **反应分布用 ex-Gaussian**（§14-2 已裁决）。参数先按上表设计值，开发服按 AC 校准；均匀分布的旧值删除（它给出"恰好 4 tick 占 35%"这类尖峰，replay §3 #2）。
3. **连续量与离散事件分开延迟**：连续视图含 r_simple（视觉-运动延迟），离散事件只算传输与插值、再加 r_judge。两者都加会把反应算两遍。
4. **准星判定不延迟**（§3.7.1）。
5. **副手**：见 §3.7.4，完整分布 S3。
6. **斧破盾门控从 `blocking` 改为 `raising`**：录像口径从举盾开始算，真人看的是举盾动画。

#### 3.7.6 已知缺口

- 重锤指挥官不走 AimModel（P2b）。
- 跟踪误差（replay 定义：最近的敌人）只作参考，不设线：多目标场景里兵看的是自己的目标，不一定是最近的。
- `WorldQuery.turnTicks` 只实现、无调用方（P2 / S2）。

#### 3.7.7 0.4.1 修正（b1fix，2026-10-26）

依据：`对局复盘` §1、§5、§6（0.4.0 实战 3 段录像）与 b1fix 开发服诊断（会话 scratchpad `b1fix/`，未入库）。开发服 B1-F 的靶子不动（抗击退 1），以下三处偏差在不动的靶子上都不显形，AC-B1-13 的"k 众数 12"因此没有反映实战；剑出手间隔在士兵对打（D 段）里当时就已拖长（众数 11，但 5–25 tick 的直方图只装下 212 次里的约 119 次）。

1. **瞄准点外推到画出来的位置。** 延迟视图是 t − d 帧的服务端位置，准星却按兵的客户端画出来的碰撞箱判（§3.7.2），画出来的位置约是 t − 3 帧（`EnemyView.CLIENT_LAG`：位置包晚 1 tick、玩家每 2 tick 发一次、插值分 3 tick 走完）。0.4.0 外推到 t + leadTicks，对横移的对手瞄在画出来的碰撞箱前面约 4.5 tick 的位移（走路横移约 1 格，碰撞箱半宽 0.3）。改为外推 d − CLIENT_LAG + leadTicks：真人瞄的也是屏幕上的人。
2. **视觉修正。** `Aim` 带目标角半径 `tolDeg`（出手技能与 `AimTrack` 给，= atan(0.3 / 水平距离)）。AimModel 在主运动走完后，准星连续 `fbDelay`（2）tick 以上落在容差外就开始一次小幅修正甩动（终点误差照常按幅度与 floor 抽，同时抵消当时的漂移）；瞄着有大小的目标时 OU 稳态标准差取 min(ouDeg, 0.7 × 角半径)（Fitts 有效宽度：误差标准差与目标宽度成比例）。0.4.0 的漂移 6–10° 不到 throwDeg 10° 就不修，而 2.5 格外碰撞箱角半径约 6.8°，准星大半时间漂在目标外。单元模拟：准星在目标上的 tick 占比 0.67 → 0.90（AC-B1-19）。
3. **出手时机。** 出手技能原来只认服务端准星（`crosshair`），准星不在碰撞箱上就一直等，像触发器。改为 `MeleeSkill.aimed`：crosshair 为真照旧出手；否则按兵自己看到的偏差（当前朝向与瞄准点的夹角）——不超过对手角半径就出手，打没打中由原版准星定（可能打空）；超过时再等本次抽到的耐心 1–3 tick，等够了偏差 ≤ 40° 也出手（AI 助手代定）。真人按节奏点、会打空：fit_2026-10-25 的 `attack.whiffPerHit` 0.8（命中占挥手约 0.56）。L 档（白噪声路径）照旧只认 crosshair。
4. **看路与环顾不加跟踪漂移。** `Aim.steady`：没有要跟的目标（Idle 的看路、环顾；旧代码在本 tick 没有目标时写的视角）不加 OU 漂移。漂移模拟的是跟着目标拖鼠标的手抖，0.4.0 走路时视角每 tick 抖 ±5°，路线跟着摆。
5. **AxeBreak 的反应锁存。** 第一次看见这名对手举盾时抽 r_judge，看见满 r_judge tick 之前门控为假；start 不再另等。0.4.0 看见举盾的第一 tick 门控就为真，MainSlot 随即按举盾桶丢掉正在进行的剑出手，等于反应还没过就放弃了出手；对手举盾 2–3 tick 就放下时剑出手白白重来。
6. **换目标表改用条件口径。** 选择器只在原目标还活着且在附近时掷签；fit §4 的全量表含原目标已死 / 跑出 6 格的强制换目标（真人 Δ ≥ 2 的 74 对里 43 对，其中 35 对换了），这些在兵身上由放弃规则与准星自然产生，表里再算一遍就重复了。改用"原目标活着且在 6 格内"的真人对：Δ ≥ 2 为 19 / 31 = 0.61（≥ 5 格在该口径下无样本，并入 2–5）。0.4.0 录像同口径为 66 / 75 = 0.88，全量 115 / 128 = 0.90。表只管这种情形：B1 规则下原目标已在 hitRadius（6 格）外、候选在 6 格内时（周期检查、HIT_BY、喊话都可能遇到）照换，真人同口径 19 / 19（`TargetSelector.FAR_SWITCH`，审计后补）。
7. **Idle 技能**（§4.7 Idle）取代旧 `Survival.wander`。

#### 3.7.8 b1fix 已知缺口

- 剑出手间隔在开发服 M 段（会走、会举盾、抗击退 0 的靶子）从中位 40 降到 23、众数 16 → 14，仍长于真人 12.25：剩下的主要是近身横移时 AimModel 跟不上（未命中 tick 里视线与画出来的中心夹角中位约 14–17°，瞄准点本身偏约 3–5°）与打飞后追击的时间。拟人上是否要更快的跟踪由合并验证决定，本次不调 AimModel 档位。
- 周期检查（PERIODIC）的换目标率开发服合计 91 / 131 = 0.69，按表应约 0.61，差约 2σ，原因未查。
- 斧破盾率在开发服 M 段 24 / 29 → 21 / 29，n 太小；主要是习惯（S3），本次只修反应泄漏。

---

#### 3.7.9 0.6.0 修正（2026-10-26）

依据：0.5.0 合并验证（ENGINEERING §6 "0.5.0 合并验证"）、`对局复盘` §2、§6（0.5.0 实战录像 17_31_43），作者 10-26 的裁定（另有视距 × 4、视野设置两条，见 §3.9；名牌穿墙见 §3.8.6）：群战里换目标允许，只要求起因看得见（ROADMAP §7）；瞄准与转头按 0.5.0 的水平验收，不再追调（剑出手中位 22 暂接受）；准星下是自己人要忍住。

1. **准星下是自己人不点（近战误伤）。** 0.5.0 实战士兵近战打中自己人 126 次，占近战命中 5.7%（0.4.0 是 0.7%），打死队友 2 人。原因（代码核实）：b1fix 的 `MeleeSkill.aimed` 在服务端准星不在目标上时按"兵看到的偏差 ≤ 目标角半径"就点；队友挡在目标前面时，兵看向目标的偏差很小，于是点下去，原版准星（插值碰撞箱，§3.7.2）落在队友身上。0.4.0 只认准星正落在目标上，队友挡着就不点，所以误伤少。改为：快照多一个看得见的量 `EnemyView.allyInCrosshair`（兵的客户端准星此刻落在一个不是敌人的活体上：同队士兵、首领、中立生物；宿主按 `BotInput.crosshair` 判，与出手同一条射线），`aimed` 遇到它时按本兵的习惯 `attack.allyAvoid` 掷一次（每次出手第一次遇到时掷，整次出手沿用）：忍住就等到准星离开队友再点，没注意到就照点。`attack.allyAvoid` 每兵抽一次，Beta(30, 1)（均值 0.968，p10 约 0.93），用另一条随机流（不改变已有习惯的抽签序列）。偶尔的误伤仍会发生：没注意到的那几次、出手那一 tick 队友才走进准星。目标：近战误伤 ≤ 约 1%（AC-FF-1）。
2. **打中后的换目标只看注意到的候选。** 原写法打中当前目标后在 6 格内找"最近的另一名敌人"，不管它在不在视野里、有没有被墙挡住（身后、墙后的人也算）。改为只在注意到（§3.7.2 Notice：视野内且 r_judge 前也在）或听到过（§3.8.3）的候选里找。
3. **左键落在别人身上按 XHAIR 考虑它。** 原写法把"左键打中了某个实体"一律当作打中当前目标（`struck`），再去找最近的另一名；准星扫到挡在中间的敌人时，选择器考虑的未必是那名被打中的人。改为宿主把实际打中的实体 id 交给选择器（`ActionReport.hitId`）：是当前目标 → STRUCK；是另一名敌人 → 新原因 `XHAIR`，考虑的就是它（Δ 按它算，同一张五段表）。打中谁自己当然知道，是看得见的触发。
4. **看不见的目标与获取**：见 §3.8（遗忘按记忆的危险率、获取只取看得见或听到的、看不见时的距离按估计位置）。旧写法"看不见 60 tick 就放弃、然后都看不见时取最近者"会在墙后直接换到另一名看不见的敌人，是 replay_2026-10-26e §2 统计里"没有可感知触发的换目标"的一个来源。
5. 换目标率不再按小规模对局的真人带压（作者裁定），AC-C5-4 与 AC-B1-9 改为照报加机制 AC（验收记录）。
6. 剑出手间隔（AC-B1-23）按作者裁定只照报，本版不改瞄准与出手节奏。诊断时试过的改动（瞄准点抵消自己的位移、跳劈不原地补跳、边走边跳、尾段压着疾跑时不等疾跑、刚交过手直扑不走阵型接近点）在一个横移尸壳的 GameTest 里把中位从 15 / 17 降到 14 / 16（档 1 / 档 3，n ≈ 80），按裁定全部撤回，记在这里备查。

## 3.8 目标记忆与听觉（4c，0.6.0）

依据：ROADMAP §8 第 4c 步（作者 10-26「已经在追踪的敌人躲到墙后得有记忆」）；replay_2026-10-26c §4 与 26d §4 的墙后追踪基线：目标被挡住时视线朝实时位置 82%（0.3.0，137/166）与 79%（0.4.0，113/143）。

### 3.8.1 原状与要改的

| 原状 | 位置 | 改为 |
|---|---|---|
| 看不见的 60 tick 内快照仍给目标的（延迟）真实位置，走位、视线都对着它 | `SnapshotBuilder.enemy`（读 WorldTape 的 t − d 帧，不看视线）、`BotUnit.melee` 走向 `seenPos` / 接近点、`Navigator` 原地等时看 `target.getEyePos()`、精确终点用 `target.getEntityPos()` | 看不见时快照只给记忆的估计位置；寻路的终点与原地等时的朝向按兵以为它在哪（`targetAt`） |
| 看不见满 60 tick（固定）放弃 | `TargetSelector`（`unseenTicks`） | 危险率遗忘（§3.8.2） |
| 获取时都看不见就取最近者（隔墙透视） | `TargetSelector.acquire` | 只取看得见的、听到的、首领先验里亲眼见过的；都没有就不取 |
| 不可达按真实距离与路径剩余格数的进展判（0.7.8 AC-UNR-1） | `BotUnit.selectTarget` | 只在看得见时计进展；看不见的那段交给遗忘 |
| 看不见的当前目标是否超出放弃半径按真实距离 | `BotUnit`（候选扫描） | 按估计位置的距离 |

### 3.8.2 目标记忆 `TargetMemory`（`brain/core`，纯 Java，每兵一份）

- 只记当前目标。看得见的 tick 记下看到的位置（t − 2 帧，与候选距离同一帧）与速度（t − 2 与 t − 5 帧的平均位移，单帧位移被击退带歪）。看得见的视觉输入统一按 §3.10 判定；获取、注意到、记忆共用 LOS 缓存（§3.9）。
- 看不见时的估计位置 = 最后看见的位置 + 速度 × min(经过的 tick, `memory.extrapTicks`)（10，作者任务"至多约 10 tick"）；之后停在那里。听到它的声音（§3.8.3）就把位置换成听到的大致位置，速度清零。
- 走到估计位置 `memory.arriveRadius`（1.5 格）内还没看见 = 到了，开始四处看。
- 失视且没有新线索时，选择器试算是否放弃目标。已知位置的点名目标和保护期 `memory.graceTicks` 内的目标免于随机遗忘。其余目标每 tick 遗忘概率为 1 / `memory.forgetMean`，抵达后乘 `memory.searchHazard`，降频决策按间隔累计。参数见 `defaults.json`。同一轮搜索从最后一次看见或首次定位算起，达到 `TargetMemory.SEARCH_TICKS`（120 tick）时，点名也不再保留旧位置。反复听到线索可更新位置，不能延长该期限。重新看见或 Boss 锁定会刷新期限。试算不清记忆，最终切换或放弃目标时才清。
- 换目标时记忆清空；新目标此刻看不见（听到的、首领先验见过的、刚打中自己的看不见的攻击者）就从听到 / 见过的位置开始。首领先验记下首领交手那一刻对方的位置（`sawLeaderFight` 多带一个位置）；看不见的攻击者（HIT_BY）从受击那一刻看到的位置（t − 2 帧）开始（受击方向与挨打声给了它在哪，属可感知信息）。
- 随机流：记忆与听觉用另一条随机流（种子 ^ 常数），不改变已有习惯、战斗流的序列。例外：听到每条敌人声音时的判断性反应抽的是感知流（`judgeTicks`），所以听觉开 / 关会改感知流与记忆流后面的抽签（`听觉停用记录` §4）。

### 3.8.3 听觉 `Hearing`（`brain/core`，纯 Java）与 `SoundTape`（`brain/perception`）

- **12-16 起默认开**（作者「听觉默认打开，确保性能没问题」，取代 11-12 的「听觉全部关掉先」；`听觉停用记录` §8）：`defaults.json` 顶层 `hearing.enabled` = true。关掉：`hearing.enabled` 改 false（`/playerecho reload` 后生效），或 JVM `-Dplayerecho.hearing=false`（GameTest 整轮 `-Phearing=false`；单个用例设 `HearingSwitch.override`），关着时兵不听、`SoundTape` 不记，下面各条不成立。小队喊话、首领命令不是听觉（`CallOut` / 命令通道），关着照旧。
- 每兵的听觉状态在 `brain/core/Ear`（排队、已送达、本 tick 送达），宿主 `BotUnit.listenSounds` 只取录像带与查敌我。
- 来源：服务端发给客户端的声音。`ServerWorldMixin` 在 `ServerWorld.playSound`（玩家脚步、受伤、攻击音效、吃东西、放方块、盾挡、图腾、风弹……原版服务端发的声音都走这里）、`playSoundFromEntity`、`syncWorldEvent(2001)`（方块破坏的声音由客户端按世界事件播放）入口记一条：位置、音量、传播距离（原版 `SoundEvent.getDistanceToTravel`：固定距离或 16 × max(1, 音量)）、发出者。发出者：声音带的来源实体是活体就是它；没有来源时取声音位置 1 格内最近的活体（生物脚步、挨打声）；找不到不记（环境声）。潜行的玩家原版不出脚步声（`bypassesSteppingEffects`），自然听不到。只在有兵且听觉开着时记（`SoundTape.listening`），留 8 tick。
- 听不听得到：原版线性衰减，响度 g = min(1, 音量) × (1 − 距离 / 传播距离)；g < `hearing.minGain`（0.02）听不到，否则注意到的概率 = min(1, g / `hearing.sureGain`（0.1））。玩家脚步音量约 0.15：3 格内一定注意到，8 格约 0.75，12 格约 0.37，约 14 格以外听不到；挨打 / 攻击音效（音量 1）约 15 格。
- 给什么：只给大致位置。方位 = 真实方位 + Normal(0, `hearing.bearingSd` + `hearing.bearingPerBlock` × 距离)（6° + 0.8°/格）；原版默认立体声（HRTF 关）只有左右声道差，前后听不出，以 `hearing.frontBack`（0.25）的概率把方位镜像到前后另一侧；距离 = 真实水平距离 × LogNormal(0, `hearing.distSigma` 0.3)。高度取声音的高度。从不给精确坐标；误差随距离变大。全部"推理"，没有真人数据。
- 送达：声音包下一 tick 到，再加一次判断性反应 r_judge（离散事件，§3.7.2）才进决策；送达后 `hearing.keepTicks`（60）tick 内可用于获取与刷新记忆。只处理敌人发出的声音。
- 发出者 id 只用来对上"是谁"（选择器按 id 工作）；兵拿到的位置始终是加了误差的那个，走位、视线都按它。

### 3.8.4 看不见时的走位与视线（`BotUnit.seek`）

1. 只凭听到取到的目标：先站住，转头朝听到的位置看 `memory.orientTicks`（U[8, 20] tick，定向反应），再过去。
2. 走向估计位置（`Navigator` 的终点与原地等时的朝向都用它，`targetAt`），疾跑；走路时视线朝路的方向（原有的走路看路）。
3. 到了还没看见：站着四处看。以到达时的朝向为中心，左右交替偏 `memory.lookSwing`（U[40°, 110°]），每个方向停 `memory.lookHold`（U[10, 20] tick），经 AimModel 转过去，不加跟踪漂移（`Aim.steady`，没有要跟的目标）。俯仰看向估计位置的眼睛（OVERHEAD1212：以前写死平视 0°；ATTN1211 起目标的眼睛要在屏幕上才算看见，对手悬在头顶 1–3 格时兵算「到了」却永远不抬头，一直看不见、一刀不出，g1212_r1 t5618–5684，GameTest `ac_overhead_aim`。看的点必须是「看见」判定检查的同一点：先试过看身体中点，贴身 0.7 格时低头约 45°、同高对手的眼睛出了竖直视野，又卡 216 tick，g1212_r3，GameTest `ac_overhead_behind`）。
4. 看见了就照常交战；忘掉了就按获取规则重选（附近看得见的、听到的）。

### 3.8.5 获取与选择器接口

`TargetSelector.select(tick, cands, Senses, hitBy, struckId, unreachable, heard, rng)`（0.6.0 的入口；C7 / B1 的旧入口保留，`CommandGoldenTest` 与 C6 / C7 的逐 tick 对照照旧）。`Senses` 给四个判定：看得见、注意到、听到过、这一 tick 忘掉。规则：

- 放弃：死亡 / 离开、超出放弃半径（看不见时按估计位置的距离）、记忆说忘了、不可达（只按看得见时的进展）。
- 获取：先取看得见的最近者；都看不见时只取听到过的、首领先验里亲眼见过的、或刚打中我的（HIT_BY 已送达）（按 d − b 排序）；都没有就不取。不再有"看不见、也没听到的敌人"被获取。
  - 现行代码与"听到的可获取"不一致：没有目标、也不在追猎时不听声音（`BotUnit.selectTarget`），听到的敌人不会被获取；待作者裁定（开发清单 E）。
- 换目标：§3.7.9 第 2、3 条；其余时刻（HIT_BY、喊话、周期）照旧。

### 3.8.6 隔墙看得见名牌（作者 10-26）

名牌与轮廓的可见性规则、距离、队伍条件和字节码出处统一见 §3.10。此处只说明位置线索如何进入记忆与走位。

只看得见名牌时（`targetLabelOnly`）：兵按名牌知道它在哪（快照位置照常读延迟视图 t − d 帧，记忆每 tick 按 t − 2 帧刷新，不遗忘），可以跟踪、寻路过去；举盾、挥手、手持、朝向、受击这些身体上的线索没有（`visible` = false，出手技能不启用），准星也打不穿方块。走路时视线朝路，名牌会出屏幕：刚才（3 s 内）还靠名牌跟着的目标，名牌离开屏幕 15 tick 就停下回头看，看到它回到屏幕上为止、最多 8 tick（`GLANCE_AFTER` / `GLANCE_TICKS` / `LABEL_RECENT`，推理）；潜行、隐身的看不到名牌，不回头，照旧去估计位置找。最后看见 / 听到后 40 tick 内不遗忘（`memory.graceTicks`，推理：两秒前还看见的人不会忘），之后才按危险率。

没有可见位置线索时：退回最后看见的位置 + 听觉。潜行在地面上不出脚步声（`PlayerEntity.getMoveEffect`：飞行或着地且 `isSneaky` 时为 `MoveEffect.NONE`，`Entity.applyMoveEffect` 不调 `playStepSounds`；`Entity.bypassesSteppingEffects` / `bypassesLandingEffects` 也等于 `isSneaking`），所以也听不到脚步。发光例外与名牌显示条件见 §3.10。

### 3.8.7 已知缺口

- 本人看得见只按视线（眼睛到眼睛），不按视野：当前目标在身后、视线通时仍算"看得见本人"。改成按视野会牵动 B1-5（背对受击）与 Backstab，留到以后；远处的获取已按视野（§3.9）。
- 可见性规则统一见 §3.10；名牌与记忆的衔接见 §3.8.6。
- 声音的发出者归属是服务端做的（宿主知道是谁发的），兵只拿到加误差的位置；"听到了但认错人"没有模拟。
- 将军远程段（`ranged`）看不见目标时走向估计位置，射击照旧要看得见；锤兵新路径共用记忆，legacy 对照路径另见 `MACE.md`。
- 遗忘与听觉参数全是推理值，待有掩体场地的录像（replay_2026-10-26c §4 建议专门录一段）校准。

## 3.9 感知范围、视野设置与开销（0.6.0；具体可见性例外统一见 §3.10）

**视距 × 4（作者 10-26「我觉得可以乘四倍」）**：真人看得比 32 格远得多。`target.acquireRange` 32 → 128、`dropRange` 36 → 144、`assistRange`（首领先验）48 → 192；滞回按比例（144 / 128 = 36 / 32，首领先验的保持半径 = 192 + 16）。不乘的：视野角度（下文）、听觉距离（喊话 12 格、原版声音距离，都是物理的）、名牌距离（原版 64 格，§3.8.6）。喊话后"取用攻击者"的距离上限沿用 `dropRange`（代码里就是放弃半径），随之变成 144：它要求亲眼看见攻击者，是视距类上限，所以跟着乘。原版 `LivingEntity.canSee` 超过 128 格恒假（`LivingEntity.canSee` 重载偏移 55–68：`Vec3d.distanceTo` 与 `128.0d` 比较；同一 merged jar 已复核），所以 128–144 格的当前目标按"看不见"走记忆。敌对生物（尸壳等，不在玩家索引里）按 `BotUnit.MOB_RANGE` 找：0.6.0 漏乘仍是 36 格，0.8.3 第 6c 步补成 36 × 4 = 144 格（AC-PARAM-15①）；追多远仍只由跟随视距圈定（movement_fit_o11 §9 第 8、10 条），同一目标的人数饱和见 回归记录 H7。

**视野设置（作者 10-26「视角宽度 90，我平时都 90」）**：原版视野滑条是竖直视角（`GameRenderer.getBasicProjectionMatrix` 调 `Matrix4f.perspective(fov × 0.017453292, 宽 / 高, 0.05, …)`）。每兵抽一个视野设置（习惯 `view.fov`，临时分布 {70: 0.2, 80: 0.15, 90: 0.4, 100: 0.1, 110: 0.15}，中心取作者的 90），按 16:9 换算：竖直半角 = fov / 2，水平半角 = atan(tan(fov / 2) × 16 / 9)（70 → 51.2°，90 → 60.6°，110 → 68.5°；`Notice.horizontalHalf`）。"在屏幕上"按透视视锥判（`Notice.onScreen`：相机坐标里 |右| / 前 ≤ tan(水平半角)、|上| / 前 ≤ tan(竖直半角)），用于：注意到（§3.7.2）、看不看得见举盾与挥手（`SnapshotBuilder.seen`）、名牌在不在屏幕上（§3.8.6）、喊话后看见攻击者。原 `reaction.json` 的 `noticeFovDeg` 60 删除（≈ fov 90 的水平半角）。冲刺与速度效果的动态视野缩放（`fovMultiplier`）不建模。

**获取用的"看得见"（`BotUnit.acquirable`）**：名牌在屏幕上 → 是（不射线）；16 格内（`NEAR_SIGHT`，原版脚步声的衰减半径）对方没潜行且视线通 → 是（听得见脚步；ATTN1211 前是 128 格 = 360° 视觉）；已锁定的目标也要此刻在屏幕上才算看见，转到身后改走目标记忆；更远要此刻在屏幕上、注意到（t − 2 与 t − 2 − r_judge 两帧都在视锥里：视野 + 反应延迟）且视线通。当前目标的"看得见"每 tick 按缓存的视线（下文）。

**开销设计（AI 助手 10-26 定）**：

1. 候选来自玩家索引，不再每兵做一次世界框查询。`PlayerIndex` 每 tick 第一次被查时把全服在线、活着、非旁观的玩家按维度放进 16 格的列格子（`SpatialGrid`，O(玩家数)）；兵的完整扫描只查自己 144 格半径覆盖到的格子、按平方距离筛。敌对生物另用 36 格的实体查询。
2. 扫描时机不变：保持目标的 tick 只验当前目标（`retainOnly`）；完整扫描只在没有目标、打中后、周期检查（每 20 tick、按兵错峰）、当前目标失效 / 看不见 / 不可达时做；喊话听到的攻击者直接加进候选。
3. 便宜的筛选在射线之前：存活 / 维度 / 旁观 / 敌对 / 队伍 → 距离与雾 → §3.10 位置线索（不射线）→ 视锥 → 两帧注意到 → 最后才射线。获取按距离从近到远问，第一个满足就停；一次扫描（获取、周期检查、打中后的注意到共用）最多新射 `SCAN_RAYS`（4）条视线，缓存命中不计，超了这次当看不见（缓存 10 tick，下次扫描轮到别的候选）。当前目标的视线不受全服预算限制（每兵每 4 tick 一条，量有界）。
4. 视线缓存与预算（`LosCache`）：同一对（兵, 实体）当前目标 4 tick、其余 10 tick 内、两边都没挪动超过 1 格时用上次的结果；全服每 tick 最多新射 32 条，用完时有旧结果用旧的，没有就当这一 tick 看不见，下一 tick 再射。
5. 长距离追击沿用 `Navigator` 的部分路径与重新规划规则（`repathEvery`、`NavBudget` 的每 tick 搜索预算），不因目标远而更频繁地起 A*；"追 200 tick 没有进展就标记不可达"不变（进展只在看得见本人或名牌时计）。
6. 分距离扫描（G2，11-12，`分环扫描设计`）：现行获取扫描已按距离分两环（没有目标时 16 格每 4 tick、满半径每 20 tick，`SimpleTargetPolicy.scanRadius`，按兵错相），有目标时不扫；威胁扫描（32 格）的输出全部喂防御反射。这一版只加了测量（`-Dplayerecho.debug=prof`，计数器前缀 `scan:`），没有另建「环」，理由与测量读法见该文件。

基准（本机，2026-10-26）：`NoticeTest.spatialGridBenchmark`：210 名玩家进网格 + 50 名兵各查 144 格半径（平均每次查到 96 名），全部挤在同一 tick 时中位 0.48 ms；实际每 tick 只有约 50 / 20 ≈ 2.5 次完整扫描，建索引 + 扫描约 0.03 ms。GameTest `bench_los_raycast`：原版 `canSee` 一条约 33 格的射线中位 8.9 µs（开阔）/ 7.2 µs（隔墙），约 0.27 µs/格；预算 32 条 / tick 在 33 格时约 0.29 ms，全是 128 格射线时约 1.1 ms。正常交战时需要的新射线：50 名兵的当前目标每 4 tick 一条 ≈ 12.5 条 / tick，加上获取与注意到的少量射线，在预算内。整体帧时间（50 名兵）留给发版开发服测（AC-VIS-D2）。

### 3.10 可见性规则（2026-10-26；本表是规则的唯一出处）

触发：获取、维持目标或读取身体线索时，先查存活 / 旁观 / 维度等标志，再查跟踪距离、雾、隐身与屏幕，最后一条眼睛到眼睛射线；它被挡、对方身体在本兵触及（3 格）内时，再按头顶、腰、脚补射至多 3 条到身体点的线，有一条通就看得见，瞄准改瞄那一处（P-115，作者 12-03，`身体视线设计`）。规则集中在新架构 `brain/perception/Visibility`，宿主只转接；`PlayerIndex` API 不变。位置线索（名牌、发光、近处粒子）与身体线索分开，前者能刷新记忆，但不能隔墙读举盾、挥手、装备或朝向。

| 情况 | 判定 | 1.21.11 Yarn build.6 字节码依据（`javap -c -p`） |
|---|---|---|
| 玻璃（含遮光玻璃）、染色玻璃 / 玻璃板、铁栏杆、栅栏、树叶、打开的活板门 | 射线忽略这些带孔 / 透光方块；其他方块取 OUTLINE 形状（关闭活板门、石墙仍挡） | `LivingEntity.canSee(Entity)` @0–15 使用 COLLIDER / NONE，重载 @53–96 有 128 格门槛与一次 `World.raycast`；`RaycastContext.getBlockShape` @0–14 按 ShapeType 取形状。透光例外是视觉近似，不能拿 OUTLINE 当透明度；一条射线内过滤，不反复射穿 |
| 水 / 熔岩 | 水不挡射线；熔岩按流体形状挡；眼睛在熔岩内时由雾处理出发格 | `RaycastContext.getFluidShape` @0–23；`WaterFogModifier.applyStartEndModifier`、`LavaFogModifier.applyStartEndModifier`；客户端水透光、熔岩以极近雾遮住，非生物 COLLIDER / NONE 规则 |
| 隐身且有可渲染装备或手持 | 仍可发现；每兵固定抽取正常视距的 0.20–0.35 倍，不每 tick 重掷。没有读取背包或隐身药水剩余时间 | `LivingEntityRenderer.render` @220–304 继续渲染 feature，`shouldRenderFeatures` 恒真；`ArmorFeatureRenderer.hasModel` 要 EQUIPPABLE.assetId，`HeldItemFeatureRenderer.render` 画手持。距离分布为设计推理，非原版常数 |
| 隐身且无装备 / 手持 | 只靠客户端同步的 POTION_SWIRLS 粒子，短距（每兵 3–5 格）；粒子关闭则无视觉线索。只给位置，不给身体状态 | `LivingEntity.tickStatusEffects` 读取 POTION_SWIRLS；隐身粒子每 tick 1/15、ambient 另乘 1/5。短距为设计推理，不逐粒子模拟随机出现时刻；不把服务端完整药水列表当观测 |
| 隐身名牌 / 队友隐身 | `isInvisibleTo(observer)` 为真则无名牌；同队且 seeFriendlyInvisibles 开启时按半透明队友正常观察 | `Entity.isInvisibleTo` @0–43：同队且 `shouldShowFriendlyInvisibles` 为 true 时，`isInvisibleTo` 返回 false；`LivingEntityRenderer.hasLabel` @34–48 及队伍分支 |
| 发光 | 屏幕内、跟踪与雾范围内的位置穿墙可知；身体线索仍要通过隐身规则和 LOS | `MinecraftClient.hasOutline` @0–52 读取 isGlowing；`LivingEntityRenderer.getRenderLayer` 在身体不可见但 outline 为真时取轮廓层。轮廓只提供位置的模型是保守近似 |
| 失明 / 黑暗 | 失明雾末端 = lerp(min(1, 剩余 / 20), 视距, 5)，无限效果为 5；黑暗 = lerp(本人的 fadeFactor, 视距, 15)。客户端淡入淡出在感知层每 tick 模拟，不读服务端未更新的 factor | `BlindnessEffectFogModifier.applyStartEndModifier` @37–84；`DarknessEffectFogModifier.applyStartEndModifier` @37–73；`StatusEffectInstance.tickClient` @16–21 才更新 `Fading.update`（服务端 update 不更新），`Fading.update` @8–106 与 shouldFadeIn 按剩余时间、效果的 fadeIn / fadeOut / threshold 计算；只读观察者自己的效果 |
| 眼睛在水 / 熔岩 / 细雪 | 水末端 = 当地 WATER_FOG_END_DISTANCE_VISUAL × max(0.25, 水下适应度)，默认 96；适应前 100 tick 升至 0.6，之后 500 tick 升至 1，出水每 tick 退 10。熔岩 1，抗火为 5；细雪 2 | `WaterFogModifier.applyStartEndModifier` @10–91；`EnvironmentAttributes` 初始化 water_fog_end_distance 默认 96；`ClientPlayerEntity.getUnderwaterVisibility` @12–96 及 tickMovement 的计数；`LavaFogModifier` @49–82；`PowderSnowFogModifier` @28–35。`FogRenderer.applyFog` 按 lava → powder snow → blindness → darkness → water 取首个匹配 |
| 跟踪范围 | 水平距离 ≤ min(server.adjustTrackingDistance(max(实体与乘客的跟踪格数) × 16), min(服务端视距, 客户端视距) × 16)；所有视觉渠道共用。Carpet 假人没有客户端（选项是占位默认值 2），客户端视距一项取服务端视距（0.7.7，AC-VIS-7：改假人选项只会让服务端多发区块包，加载票本来就按服务端视距） | `ServerChunkLoadingManager$EntityTracker.updateTrackedStatus` @24–80、`getMaxTrackDistance` @0–66；`ServerChunkLoadingManager.setViewDistance` @0–18 将服务端值 clamp [2,32]，`getViewDistance` @0–12 再 clamp 客户端值；`EntityType` PLAYER 初始化 maxTrackingRange=32（512 格），再受服务器视距约束 |
| 光照 | 不另设亮度门槛或概率；黑处仍能看见，亮度 / 夜视 / 显示器 gamma / 资源包会改变实际观感，服务端方块光不是可靠的可见性阈值 | `EntityRenderer.shouldRender` 用距离 / 视锥，不以光照剔除；`LightmapTextureManager.update` 调整亮度。无可靠真人标定时避免额外查询和武断规则 |
| 死亡 / 移除 / 旁观 / 不同维度 | 所有视觉渠道立即 false（即使命中缓存、预算耗尽、发光或有名牌） | `LivingEntity.canSee` @0–12 拒绝异世界；`LivingEntityRenderer` 的死亡动画是渲染事实，死亡不作为活目标是本 mod 安全门槛；旁观不作为可交战目标 |
| 名牌条件 | 距离 < 64，未潜行、shouldRenderName、有名牌显示权限；无队伍时有乘客不显示（HUD 默认开启）。名牌点为脚下 + 身高 + 0.5 | `client.render.entity.EntityRenderer.updateRenderState`：平方距离 < 4096；`renderLabelIfPresent` 将 !sneaking 交给 `client.render.command.LabelCommandRenderer$Commands.add`，只在为真时加进 seethroughLabels。`LivingEntityRenderer.hasLabel` 的队伍分支先返回：ALWAYS / NEVER / HIDE_FOR_OTHER_TEAMS / HIDE_FOR_OWN_TEAM（观察者无队伍时后两者都显示） |
| 屏幕范围 | 复用 §3.9 的水平与竖直透视视锥；凡使用屏幕判定都查水平与竖直角；近处获取和当前目标仍沿用 §3.8.7 的余光规则 | `GameRenderer.getBasicProjectionMatrix` 调 `Matrix4f.perspective`，第一参数为竖直 fov |

LOS 缓存只存几何结果；隐身 / 效果 / 跟踪范围每次先判，防止缓存绕过刚变化的标志。保持 §3.9 的 TTL、移动阈值、每次扫描上限与预算；同 tick 同一对只判一次（快照与宿主共享，移动也不重射）；P-115 的身体线算在同一次判定里，计入每 tick 预算，非当前目标只在预算有余量时补射。当前目标沿用既有 priority 预算例外。照明不加规则。128 格为本 mod 既有视觉上限；名牌仍另受 64 格限制。每兵自己的快照从首帧登记雾适应，之后每 tick 推进（无目标、LOD 跳过决策时也推进）；登记前的历史不凭空补足。遮光玻璃仍视觉透光（`client.render.BlockRenderLayers` 的注册 @3004–3008 使用 TRANSLUCENT）；它阻挡光照不等于遮住视线。隐身的装备视距按当前正常视距（含雾）缩短；无装备粒子不提供身体线索，快照只保留位置与上次看见的外观。

TestServer 的 PlayerManager 默认视距是 0（构造器未赋值），与正常专用服的初始化不同；GameTest 显式设服务端视距 10，生产判定仍遵循原版 [2,32] clamp。

验收：AC-VCASE-1..8（均为 GameTest，`VisibilityGameTests`；发光追踪另走完整 Carpet 士兵流程），开发服 AC-VCASE-D1..D5，见 验收记录 §8。

复现字节码：对 `~/.gradle/caches/fabric-loom/minecraftMaven/net/minecraft/minecraft-merged/1.21.11-net.fabricmc.yarn.1_21_11.1.21.11+build.6-v2/minecraft-merged-1.21.11-net.fabricmc.yarn.1_21_11.1.21.11+build.6-v2.jar` 执行 `javap -classpath <jar> -c -p <全限定类名>`；本次 jar SHA-256 `9d6998c02770b057912bb020ed2f0ae8f8874bc857a9b0ccdc047a9cb4d5db96`。表内类的包：`net.minecraft.entity.{Entity,LivingEntity,EntityType}`、`net.minecraft.entity.effect.StatusEffectInstance$Fading`、`net.minecraft.world.RaycastContext`、`net.minecraft.client.render.fog.{FogRenderer,WaterFogModifier,LavaFogModifier,PowderSnowFogModifier,BlindnessEffectFogModifier,DarknessEffectFogModifier}`、`net.minecraft.client.render.entity.{EntityRenderer,LivingEntityRenderer}` 及 `.feature.{ArmorFeatureRenderer,HeldItemFeatureRenderer}`、`net.minecraft.client.render.{BlockRenderLayers,GameRenderer,LightmapTextureManager}`、`net.minecraft.client.MinecraftClient`、`net.minecraft.client.network.ClientPlayerEntity`、`net.minecraft.server.world.ServerChunkLoadingManager$EntityTracker`、`net.minecraft.world.attribute.EnvironmentAttributes`。不能以其他版本 fog 常数代替。三轮全量 GameTest 与 build / purity 的结果见 ENGINEERING 的可见性补全节。

## 4. 技能接口与按键时间线

### 4.1 技能的三种形态

| 形态 | 适用 | 例 |
|---|---|---|
| 时间线技能 | 离散按键序列，§7.1b 的主体 | CritTiming、StunSlam、LungeSwap、WindJump、PearlThrow、Eat |
| 控制器（§4.5） | 每 tick 闭环的连续控制，写成固定时间线会失真 | Strafe、AimTrack、ElytraFlight、PathFollow、EatMove |
| 时间线调用控制器 | 时间线的某一步交给控制器跑 | Eat 的按住右键步调 `EatMove`；ElytraDive 的滑翔步调 `ElytraFlight` |

控制器不是 §7.1b"每个技能是一条按键时间线"的字面形态，见 §13-12。

### 4.2 时间线（Java builder）

时间线先用 Java builder 写，不上 JSON DSL（评审建议：DSL 的解释器、校验器、黄金测试成本最高）。档位表、权重、情境、连招一开始就是数据，已经覆盖内容包的大部分需求；等内容包确实需要"包内自定义技能"时，再把 builder 的形状序列化出去。

步骤类型：

| 步骤 | 含义 |
|---|---|
| `at(label + k)` | 确定时刻：相对某个标签第 k tick |
| `waitUntil(pred, eta, timeout)` | 等条件成立；`eta` 只在条件由自身确定性时钟决定时提供（冷却、无外力下的自身下落），否则为空 |
| `bundle(ch=v, …)` | 同 tick 多通道，原子 |
| `claim(ch=v)` | 单通道 |
| `controller(id, params)` | 本步交给控制器，直到 `until` |
| `require(pred)` | 本步开始前检查，失败按 `onRequireFail`（默认 FAILURE） |
| `post(pred)` | 本步执行后按 `ActionReport` 验收，失败按 `onPostFail`（默认重试 1 次后 FAILURE）`[X4]` |
| `interrupt(NEVER / AT_STEP_END / ANY)` | 本步的可打断性 |

切格目标一律写物品选择器（`#axe`、`#mace`、`minecraft:ender_pearl`），在执行那一 tick 按当前背包查格号，不在开始时缓存格号（修 `[X4]`）。选择器查不到（用完、损坏）时本步 `require` 失败。

例：StunSlam（triple_swap §3.3 的逐 tick 表）

```java
static final Timeline T = Timeline.builder("stunSlam")
    .step("react").waitTicks(p -> p.sample("axeReaction")).abortIf(c -> !c.target().blocking())   // axeReaction = reaction.judge（§7.2 表 R），不另设键
    .step("axe")                                                  // tick A
        .bundle(HOTBAR, "#axe", MOUSE_L, CLICK, LOOK, AIM_TARGET)
        .require(StunSlam::axeHitPossible)
        .post(r -> r.attack() == EXECUTED && r.selectedItem().is("#axe"))
        .onPostFail(FAILURE)                                      // 斧空挥 → 客户端 10 tick 冷却，本次结束
        .interrupt(NEVER)
    .step("toMace").at("A+1").claim(HOTBAR, "#mace").interrupt(NEVER)
    .step("slam").at(r -> "A+" + r.param("gapTicks"))
        .require(c -> !c.self().onGround() && c.self().fallDistance() > 1.5)
        .onRequireFail(r -> r.param("landingCheck") ? ABORT : FIRE_ANYWAY)
        .bundle(HOTBAR, "#mace", MOUSE_L, CLICK, LOOK, AIM_TARGET)   // 出锤那一步重新带 HOTBAR [U5]
        .post(r -> r.attack() == EXECUTED)
        .interrupt(AT_STEP_END)
    .onAbort(c -> Timeline.of(claim(HOTBAR, c.habit().mainWeapon())))
    .build();
```

### 4.3 误差只表现为时间和角度的偏差

失败由原版机制自然产生，代码里不写"以概率 p 判失败"（data；research §1.2 引 Ocio Barriales：失误必须是看得见的失误）。

| 技能 | 熟练度误差 | 失败怎么产生 |
|---|---|---|
| LungeSwap | `slip`：左键按 `1 − sameTickProb` 的概率推迟 1 tick | 切格已清零 ticksSince，戳刺过不了满蓄力门槛，输入层照原版不发包 |
| StunSlam | `gapTicks` 分布；`landingCheck` | 间隔太长时已落地，fall ≤ 1.5，锤砸不触发 |
| WindJump | pitch、Δ 偏离最优值 | 跳得不够高 |
| PearlThrow | 角度误差 | 落点偏、可能落到不安全处 |
| CritTiming | 起跳提前量、冷却延迟 | 出手时不在下落或冷却未满，没有暴击 |

### 4.4 生命周期

```
ready() && 未在失败冷却 → start()（抽参数）→ tick()* → SUCCESS / FAILURE / 被中止
FAILURE → 该 (skill, purpose) 进入 failCooldown（默认 10 tick，习惯字段 select.failCooldown）[X5]
被中止（I2 让出 / I3 YIELD / I4 前置失效）→ 运行 onAbort 清理时间线（band 同原技能，只能被 REFLEX 抢）[X3]
denied 连续 > maxDenied（默认 3 tick）→ FAILURE
出手步交出捆 → 下一 tick 按仲裁结果与 ActionReport 确认：被拒 = 原参数重试；EXECUTED 才算完成；DROPPED_* 重试 1 次，再丢 FAILURE
```

- 出手确认（C5 审计修正）：主技能的出手捆交出后先不算完成。下一 tick 看这捆有没有分到通道（`SkillRun.attackDenied`）和 `ActionReport.attack`：被拒（例如图腾那一 tick `TotemSwap` 拿走 HOTBAR）就保留这次运行和它抽好的参数（k 不重抽）下一 tick 重试，连续被拒超过 `maxDenied` 判 FAILURE；回报 EXECUTED 才完成并在同一 tick 重抽（E1）；执行时被丢弃按 §5.5 重试 1 次。`MainSlot` 对它的全部候选统一做这一确认。

- `ready()` 和第 0 步 `require` 是同一个谓词，所以"门控通过、第 0 步失败、立即重抽又抽中"的循环不会发生；万一其他步骤失败，失败冷却兜底（修 `[X5]`）。
- 进食卡死（C6 定稿）：按下右键的下一 tick 没有在用这件食物（原版不接受：饱了、冷却中、那一 tick 开头在用别的物品），按下步 `post` 失败，技能 FAILURE、进失败冷却（修 `[X4]`）。按住期间物品没被吃掉就停止使用（切格、右键被松开、物品没了）是外部中止，不进失败冷却。

### 4.5 连续控制器

| 控制器 | 通道 | 参数来源 | 现行来源 |
|---|---|---|---|
| `Strafe` | MOVE_PLANAR | 习惯：侧移角、换向间隔、偏左；熟练度：是否按对手视角换向 | `BotUnit.strafeAround` |
| `AimTrack` | LOOK（BASELINE） | §3.4 | `track` / `aim` |
| `ElytraFlight`（概念接口） | LOOK、JUMP | 熟练度：俯冲角误差 | P2 实际执行由 `ElytraDive` / `AirRecovery` 等技能承担，见 `MACE.md`；`MaceFighter.tickDive` 仅是 legacy 对照 |
| `PathFollow` | MOVE_PLANAR、JUMP、SPRINT | B3 | `Survival.move` |
| `SwimControl`（游泳驾驶） | MOVE_PLANAR、JUMP、SPRINT、LOOK（走寻路的 stride，深水里代替步态） | 熟练度 `tier.swim`（档表 `design/swimming.md` §6：0 漂着划、1 疾跑游泳、2–3 另规划水下路；气的余量 160 / 160 / 100 / 40 tick） | `Navigator.swimTo` → `SwimControl.drive`；操纵 `SwimSteer`、气 `AirBudget`（与鞘翅同一种「把身体对准」，`design/swimming.md` §2、§4） |
| `EatMove` | MOVE_PLANAR、JUMP | 习惯 `heal.moveWhileEating`：back / strafe / none（档 3 的兵 none 按 strafe）；`heal.strafeBack`；`heal.jump` | `Survival.backOff` |

后退方向（`StepAtom` → `brain/control/nav/RetreatDir`，吃东西 back、`RetreatGap`、`MendRepair` 后撤与跑着修共用）：远离方向 ±90° 内每 15° 一个候选，前方 2 格身体扫掠可走、不落崖、不进危险格的才算；0.9.2 第二批 E4（AC-RETREAT-OPEN-1，作者 11-11「还有现在逃跑后吃金苹果会撞墙吗，尽量走活路」）起在这些候选里取 分 = min(畅通距离, 8) × (0.5 + 0.5 cos 偏角) 最高的——畅通距离 = 沿这一方向按同样的逐步检查（每 0.25 格扫掠、危险格、碰撞箱下有支撑）能走多远，最多 8 格；同分按采样顺序（空旷平地仍取正背离，同改前）；最高分的畅通 < 3（口袋）而别的候选有 ≥ 5 的，取那些里分最高的。确定性，不抽随机数；候选集与 StepAtom 的卡住封禁不变。`EatMove` 的 strafe 有网格时看地形：这一侧前方 2 格不过就立刻换侧（换向计时重来），两侧都堵这一 tick 按 back；`heal.jump` 起跳前查沿本 tick 移动方向 1 格内的落点，落崖 / 危险格不跳。E4b：疾跑击退打中后的转身 / 跑跳方向也走它——转身时取相对背离方向的偏角，之后实时背离方向 + 偏角，前方畅通 < 3 格或下一跳 3 格内落点不安全时重选；落点不安全不起跳。

### 4.6 连招 = 技能串（数据声明）

§7.1b 的阶段图由两样东西表达：技能结束时的世界状态是下一个技能的前置条件；`combos.json` 声明"哪些衔接加权"。不设单独的三切模块（triple_swap §0 第 4 条）。

```json
{
  "lungeStunSlam": { "steps": ["lungeSwap", "stunSlam"], "window": 25, "requires": "airborne",
                     "evidence": "两次坐实的三切间隔 18 / 17 tick（triple_swap §2.2，n=2）" },
  "windJumpSmash": { "steps": ["windJump", "maceSmash"], "window": 30, "requires": "airborne", "minTier": { "windJump": 3 } },
  "lungeSmash":    { "steps": ["lungeSwap", "maceSmash"], "window": 25, "requires": "airborne",
                     "evidence": "对手C 矛 → 锤 25 次（triple_swap finisherOrder，检测口径，单人）" },
  "windJumpPearl": { "steps": ["windJump", "pearlWindBoost"], "window": 15 },
  "diveRedive":    { "steps": ["maceSmash", "elytraDive"], "window": 20, "requires": "fireworkBoostLeft > 0",
                     "maxRepeats": 2, "note": "§7.1b 续接回边；次数上限防死循环" }
}
```

- 前一步 SUCCESS 后，选择器给下一步的权重乘 `1 + habit.combo[id].use`（习惯：爱不爱接）。`minTier` 是熟练度（会不会接）。
- 下一步仍要过自己的门控：缺锤时 `windJumpSmash` 自动退化为单独的风弹跳。
- `window` 可写成 `habit:<字段>`，按档案里的分布抽；不写则用固定值。
- triple_swap 的习惯 `finisherOrder`（矛 → 锤 / 斧 → 锤 / 三切）映射为 `combo.lungeSmash.use`、`combo.lungeStunSlam.use` 和 ENGAGE 里 `axeBreak` 后接 `maceSmash` 的 `combo.axeSmash.use`；`slamSetup` 映射为 `prefs.phase.ascend`（§6.9）；`stunSlam.use`、`lungeSwap.use` 等价于对应 prefs 权重，由加载器翻译，同档案两处都写报错（同 `critRatio`，§8.1）。
- 锤套连招的阶段槽（准备 / 拉升 / 下坠 / 打击 / 续接）不由 combos 表达，见 §6.9；combos 只给槽内或跨槽的"爱不爱接"加成。

### 4.7 指定技能

#### LungeSwap

| 项 | 内容 |
|---|---|
| 用途 | APPROACH、CHASE、ESCAPE（ESCAPE 时背向目标突进）、DESCEND（锤套下坠槽：空中穿胸甲、按角度突进到目标附近，REALISM §7.1b）、TRAVEL（跟随 / 赶路，作者 ≥ 1/4 突进 > 10.8 格；权重默认 0） |
| 做法（习惯 × 熟练度） | 两种做法：`sameTick`（切格同 tick 戳，档 ≥ 2 才会）和 `hold`（平时拿矛、等满蓄力 23 tick 再戳，档 ≥ 1 就会）。每次 `start()` 按习惯 `lungeSwap.methodPref = {sameTick: a, hold: b}` 在"会的做法"里抽；档 1 只剩 hold。作者 140/291 次突进是拿矛 > 30 tick 后才戳（triple_swap `spear.holdRatio`），属于习惯，不是熟练度不够 |
| 门控 `ready` | 快捷栏有带 Lunge 的长矛；饥饿值 > 6；不在水中 / 载具 / 滑翔（DESCEND 要求在空中且胸甲槽是胸甲）；载体满蓄力（客户端 n=0 门槛，攻速取切格前物品）；上一 tick 没有空挥；档位允许该用途 |
| 适合度 | 落点不是虚空 / 岩浆（`WorldQuery.safeLanding`）；ESCAPE 时朝向远离方向的转头耗时 < 对手下一次可出手的 tick |
| 有效距离 | `0.458 × level × cos(pitch)` 的累计位移（查表）；APPROACH 3–30、CHASE 6–48、ESCAPE 0–6（AI 助手代定） |
| 时间线（sameTick） | 转到目标方向 → `waitUntil(载体满蓄力, eta = 冷却时钟)` → tick L：`bundle(HOTBAR=#spear[lunge], MOUSE_L)`，带 `slip` → L+1：`HOTBAR = carrier`（习惯）；L+1 起 `1 + rttTicks` tick 内不发起依赖新位置的攻击 |
| 时间线（hold） | 选矛 → 等满蓄力（下界合金 23 tick）→ 左键；等待步 `ANY` 可打断 |
| 清理 | `onAbort`：切回主武器 |
| 载体耗尽 `[X4]` | L+1 的 `carrier` 选择器查不到（最后一颗风弹已用完）时，改选主武器 |

#### StunSlam

| 项 | 内容 |
|---|---|
| 阶梯 | 照 §7.1b：共享 `axeBreak` 阶梯，只在档 3 存在；档 1–2 时 `ready` 为假，对举盾目标只剩 AxeBreak（§13-9） |
| 门控 | 快捷栏同时有斧和锤；目标举盾 ≥ 5 tick（blockDelay）；自己在空中下落；预测出锤时 fallDistance > 1.5；斧击时准星落在目标上；预测出锤时目标仍在 3.0 格内 |
| 时间线 | §4.2 |
| 参数 | `gapTicks`：作者木桩分布 {2:2, 3:99, 4:44, 5:3}（n = 148，按效果计时）是档 2 水平的参照；StunSlam 只在档 3 存在，档 3 = {2:20, 3:110, 4:18}（收窄、略快，AI 助手代定，0.7.9 part 4；代码读 `skills/mace.json` `axeBreak.g`，那里是唯一数值源，stunSlam.json 0.7.9 part 5 起不再抄这组数；同表档 1 {2:1, 3:60, 4:60, 5:20, 6:7}、档 0 {3:40, 4:60, 5:35, 6:15} 比作者慢而散，AI 助手代定）；`landingCheck`：档 3 = 0（作者 31% 的挥锤前已落地） |
| 习惯 | 条件满足时想不想用：`prefs.engage` 的 `targetBlocking ∧ airborne` 桶 |
| 与 AxeBreak 的取舍 | 按 prefs 权重抽，不是 triple_swap §3.1 的"下落且 fall 达标时 StunSlam 优先"确定性规则。理由是保住"会但不爱用"；这一偏离列入 §13-17 |
| 空中桶的替代项 | 人在空中不能"等盾放下"，所以 `targetBlocking ∧ airborne` 桶里不放 `waitOut`；替代项是 `maceSmash`（砸在盾上被挡，落地后回到地面桶）。份额无数据 |
| 0.9.4 F8（现行，覆盖上面的阶梯与参数行） | 作者 11-12「破盾锤是下落的时候 1tick 用斧头破盾，下一 tick 用锤砸，参考地面破盾做完全体」。判断一处 `brain/skill/mace/StunSlam`，数值 `skills/stunSlam.json`：档 = min(`tier.axeBreak`, `tier.quickSwap`)；完全体 decide 1 / 下一 tick 1；档 3 1 / 0.85（否则 2 tick）；档 2 0.5（没长矛 × 0.3）/ 0（间隔按 `mace.json` `axeBreak.g`）；档 0–1 不会。每兵习惯 `stunSlam.use`（伯努利 0.85，取代 `stun.use`）。出斧前按自由下落推：第 g tick 还在空中、够得着才做，否则照普通锤击。见 盾斧对抗设计 F8、AC-STUN-SLAM-1 |

#### WindJump

| 项 | 内容 |
|---|---|
| 用途 | HEIGHT（接锤，ENGAGE 内）、APPROACH、ESCAPE、ASCEND（锤套拉升槽） |
| 门控 | 快捷栏有风弹；风弹冷却好；在地面；没在用物品 |
| 有效距离 | ESCAPE 0–6（AI 助手代定） |
| 适合度 `[X7]` | `dist ≥ minSafe`，`minSafe = 对手触及 + 对手接近速度 × (turnTicks(低头到 p) + Δ + d)`；不满足时适合度 0。现行 `windPogo` 的 d < 4.5 起跳靠 `setVelocity`，P2 后不能照搬 |
| 时间线 | `LOOK = (yaw, p)` → `waitUntil(视角到位, timeout 10)` → `bundle(HOTBAR=风弹, MOUSE_R=PRESS)` → Δ tick 后 `JUMP`（Δ 可为负，按符号重排） → 下一 tick 切回原格 |
| 最优值 | p、Δ 待测（先字节码推导，再开发服实测）；作者投掷俯仰中位 79°（n = 611）只作 p 的参考 |
| 同 tick 选格 + 右键 | 右键分支的包序未逐行核对客户端，待确认；待确认期间可改两步，只差 1 tick |

#### PearlThrow（用途 ESCAPE 即 PearlEscape）

没有单独的 PearlEscape 类（§7.1a："同一个模块用途作为参数传入"）。

| 项 | 内容 |
|---|---|
| 用途 | CHASE、ESCAPE、ENGAGE（近战换位，REALISM §7.1 点名的 `PearlEngage` 即此用途，档 3 才会；作者进攻性珍珠 17.5%，n = 200 有落点） |
| 门控 | 快捷栏有珍珠；冷却好；没在用物品；档位允许该用途（档 1 只会 CHASE） |
| 有效距离 | ESCAPE 0–12、ENGAGE 0–8（AI 助手代定） |
| 落点 | ESCAPE：习惯 `pearl.escapeTarget ∈ {away, cover, ally}` 的权重决定候选落点类别；ENGAGE：`pearl.engageTarget ∈ {behindTarget, flank}`（两项习惯与 `pearl.arc` 都没有代码读，12-16 UESC1216 删除；现行扔向见 SoldierPearlEscape 的 AC-PE-4 侧后选向）；`WorldQuery` 枚举可站立点（远离方向 15–30 格、最近掩体后方、最近队友旁），弹道求 (yaw, pitch) |
| 适合度 `[X7]` | 落点安全 × 转头暴露：`turnTicks(当前 → 出手角) + 2` 期间对手预计可出手次数 ≥ 2 时适合度 0 |
| 时间线 | `HOTBAR=珍珠` → `LOOK=(yaw, pitch) + 角度误差`（ESCAPE band，经 AimModel，背向扔约 6 tick）→ `MOUSE_R=PRESS`，`post` 验收 `consumed` → 下一 tick 切回主武器 |
| 优先级 | ESCAPE 情境下整个技能以 `ESCAPE` band 申请，压过命令层的移动约束（§7.1a） |
| 现状 | 普通士兵尚未挂主动珍珠接近 / 逃生技能；下高处已可由 `Descend` 使用珍珠（见 `DESCEND.md`），不能概括为从不扔。锤兵的珍珠风弹另见 `MACE.md` |

#### Descend（下高处，2026-10-26）

规格全文见 `DESCEND.md`（触发、四种做法的时间线、原子档位参数、每兵习惯、机制的字节码证据）。挂法同 `Sustain`：常驻技能、band `ESCAPE`、`active()` 时宿主不跑 legacy 移动段；用途 `DESCEND`；通道 MOVE_PLANAR / JUMP / SPRINT / SNEAK / LOOK / HOTBAR / MOUSE_R；HOTBAR 新增取值 `InvOp`（开背包、点格子、关背包）。

#### Eat 的时间线（C6）

| 步 | 按键 | 结束条件 |
|---|---|---|
| 0 腾手 | 开始时手上在用物品（举盾、拉弩）：`MOUSE_R = RELEASE`；客户端在用物品的 tick 丢弃右键按下（REALISM §3），所以不能同 tick 再按 | 下一 tick 不在用物品 → 1 |
| 1 按下 | 一捆 `HOTBAR = #heal / #heal.enchanted / #food` + `MOUSE_R = HOLD`（选格与按下同 tick 生效：HEAD 先选格再处理动作）；`#heal` 是普通金苹果，快捷栏没有普通的才是附魔金苹果；`#heal.enchanted` 是附魔金苹果，紧急时按习惯 `heal.enchantedApple` 选（见下方习惯表）；`#food` 是有饱食度、不是金苹果 / 附魔金苹果 / 紫颂果的食物，都是默认 kit 的固定格优先（`NullKits.APPLE_SLOT` / `FOOD_SLOT`），执行那一 tick 查格号 | 下一 tick 在吃这一用途的物品（HEAL 金苹果或附魔金苹果、FEED 两种金苹果以外）→ 2；没有 → FAILURE（进食卡死，§4.4）；整捆被拒（`TotemSwap` 同 tick 拿走 HOTBAR）→ 原样重试，连续 > `maxDenied` 判 FAILURE |
| 2 按住 | 每 tick `MOUSE_R = HOLD`（MAIN，占住右键；输入层在已经用着物品时不再发新的按下），同时 `EatMove` 申请视角与移动（另两捆，§5.3） | 原版吃完了这件物品（快照 `self.ate`：`finishConsumption` 给它的 USED 统计 +1；不用快捷栏数量差，挪进背包不算吃完）→ SUCCESS；停止使用而没吃完、或在用的换成别的物品 → 外部中止；EatInterrupt 成立 → 松右键、让出 |

- 结果分四种，拟人统计照记：吃完、EatInterrupt 放下、外部中止（切格、右键被松、物品没了）、进食卡死。只有进食卡死进失败冷却（`select.failCooldown`；legacy 0）。
- 可行性看「此刻能吃上」（11-07 B3，AC-RING-B3）：这一用途的物品在快捷栏且不在物品冷却，或只在背包主区（统一前奏先取）；只在副手的不算（按下只认快捷栏格）。回血进行中也照此判：真在吃，或还有能吃上的才算可行，否则需要层落到打 / 避险。回血连续卡死第 3 口起失败冷却至少 40 tick（前两口照 `select.failCooldown`）。
- 按住期间 legacy 近战段不跑（同现行 `heal()` 返回 true），C5 的出手、侧移、举盾技能读不到交战门，不会交左键；万一有左键入队，HEAD 照客户端规则在用物品时丢弃。
- 图腾：`TotemSwap`（REFLEX）在 Eat 按下那一 tick 拿走 HOTBAR 时 Eat 整捆不生效（不会出现"选图腾格 + 按右键"）；按住期间 `TotemSwap` 选图腾格，原版停止使用，Eat 记外部中止，下一决策点按情境重选。换副手序列（选格 → 下一 tick F）进行中（快照 `inv.slotLock > 0`）不开吃，同现行 `startEating`：否则 MAIN 的按下捆会一直抢掉 `EquipmentNormalizer`（BASELINE）的 F——开发服实测过这个活锁：图腾用掉后盾在快捷栏，normalizer 选盾格打断进食、Eat 再按下抢掉 F，几百 tick 既没吃上也没换回盾。按住期间 normalizer 选格照样打断进食（现行也是），换完再吃。

#### EatInterrupt（Eat 的 I3 规则）

按住右键那一步每 tick 检查（§7.1b"吃到一半敌人接近"）：

```java
// 按住步：目标在 habit.eatInterrupt.dist 内，且剩余 tick > k 才放下
boolean drop = target != null && target.dist < habit("eatInterrupt.dist")
        && self.useLeft > habit("eatInterrupt.k." + item, habit("eatInterrupt.k.food"));   // item = 金苹果写 golden_apple
```

- **k 的口径是剩余 tick**（REALISM §7.1b："剩余 tick 少于 k 就吃完，否则逃"）：剩余 ≤ k 吃完，> k 放下。现行代码按"已吃 < k 就放下"写；默认 kit 的金苹果和牛排都是 32 tick，两种口径在 k 金苹果 32 / 食物 16 时逐 tick 相同（金苹果剩余永远 ≤ 32 → 开吃就吃完；牛排已吃 < 16 ⟺ 剩余 > 16）。kit 换成别的时长的食物（干海带 16 tick、蜂蜜瓶 40 tick）时两者不同，以剩余 tick 为准。
- 默认值复现现行代码：金苹果 k = 32（附魔金苹果同为 32 tick，`eatInterrupt.k.enchanted_golden_apple` = 32，开吃就吃完）；食物 k = 16、距离 3.5 格；`_base` 与 legacy 同值（legacy 原来的 `k.golden_apple = 0` 是"已吃"口径的写法，C6 删除）。作者数据只有"食用持续 p25 = 8 tick、约四分之一被打断"（style_profiles §1，n = 805），没有按距离和剩余 tick 拆，k 的个体分布待测。
- 察觉接近暂按 0 反应 tick（现行）；B1a 的 `EventLatch` 落地后改走判断性反应（熟练度），k 相同时低档兵晚几 tick 放下。
- 放下那一 tick 回到情境层重选（决策点 E1）：残血而没有空档时回落 ENGAGE，近战段当 tick 照常跑（现行"放下后照常近战"）。

#### Eat 的习惯项与用途门控

| 项 | 内容 |
|---|---|
| `heal.moveWhileEating ∈ {back, strafe, none}` | `EatMove` 的移动（每兵抽，§8.6）：back = 朝远离对手的方向（现行 `backOff`，经 StepAtom 避墙 / 悬崖）；strafe = 垂直于对手方向横移，按 `strafe.reversalTicks` 换向，看得见的对手在 `heal.strafeBack.within`（8）格内时叠 `heal.strafeBack.weight`（0.5）倍的后撤单位向量（经 StepAtom）再归一（横移为主、后撤为辅，约偏后 27°），8 格外纯横移；none = 不按移动键，档 3 的兵（底子 `tier.base` = 3；士兵的 eat 跑 L 档，没有自己的档键）抽到 none 按 strafe（`EatMove.mode`）。用物品时原版移速 ×0.2。没有目标时三者都不动、不转头（现行）。0.9.2 第二批 E1（AC-EAT-MOVE-1）：作者 11-11「吃金苹果的时候只会按左右和向前？可以考虑一边吃一边跳着一边左 / 右」，与 10-29「吃的时候背对着敌方慢走，属于习惯」都是习惯，按每兵抽签并存 |
| `heal.facing ∈ {toward, away}` | 吃时面朝 / 背对对手（每兵抽，§8.6）；`EatMove` 的视角目标：toward = 对手眼睛（现行），away = 水平方向反过来、俯仰保持水平（REALISM §7.1b） |
| `heal.jump: bool` | 边吃边跳（每兵抽，true 0.7，0.9.2 第二批 E1；原固定 false）；`EatMove` 在看得见对手且着地时申请 JUMP，没看见对手不原地蹦 |
| `heal.enchantedApple ∈ {emergency, save, topUp}` | 附魔金苹果什么时候吃（每兵抽，2026-10-26 作者：有人留着，有人早早就吃；份额见 §8.6 表）。三种都是普通金苹果优先，快捷栏没有普通的就吃附魔的；血量（health + 吸收，同逃逸线口径）≤ `retreatHp.enter` 时 emergency / topUp 直接吃附魔的（`#heal.enchanted`），save 照样先吃普通的；topUp 另在满血、吸收 0、有目标且 Sustain 空档成立时吃附魔的补吸收（Purpose BUFF，AC-PA-2②，作者录像 5 段）。在按下那一 tick 判断（`Eat.healSelector`）。MaceFighter 的旧回血路径不吃附魔金苹果 |
| `heal.shieldInterleave: bool` | **未实现（C6 定：先不做，档案里只能是 false，加载时校验）**。理由：要动 Eat 的让出、legacy 近战门（Sustain 接管时 `ShieldUse` 读不到交战门）和 §5.5 的盾 / 吃交替，牵动 C7 之前的门控结构；没有任何录像数据支撑这个习惯。设计如下，留到有数据时做：举盾间隔着吃：`Eat` 在对手冷却将满时让出 MOUSE_R（主动结束按住右键步，记 YIELD 不记 FAILURE），`ShieldUse` 举盾；对手出手后 `Eat` 重新开始。MOUSE_R 同 tick 只能一方持有，交替由 §5.5 的 lookahead 规则保证（eat 视同"持续使用物品"）；下一口要从头吃，这是原版代价 |
| `eat:heal` | 门控：快捷栏有回血物（金苹果或附魔金苹果）、不在滑翔；适合度见 §6.3（需先拉开到 `heal.gapDistance`；`Retreat` 落地前按 `gap()`） |
| `eat:feed` | 门控：饥饿值 < `feedBelow`（14），或 < `feedHurtBelow`（18）且没满血；目标不在 `feedEnemyDist`（12）格内；快捷栏有食物；在用的物品不是盾以外的东西（拉弩不打断，举盾先松）。现行 `feed()`。它是生存底线，不参加权重抽签：HEAL 没接管时在任何情境都检查（门控已排除交战距离，所以实际只在 IDLE，或目标 12 格外的 APPROACH / CHASE 成立） |
| `eat:buff` | 门控：快捷栏有普通金苹果（附魔的不拿来做增益）；hp ≥ 18；APPROACH 且 dist > 8；吸收值为 0。份额原写在 `prefs.approach` 的 `eat:buff` 权重里（该表没有代码读，12-16 UESC1216 删除），不另设 `habits.buff` |

#### MendRepair（经验修补，pvp_skills_0806 §3）

| 项 | 内容 |
|---|---|
| 门控 / 节奏 | 已穿的带经验修补的护甲任一件 ≤ `startBelow` 开修、全部 > `stopAbove` 停（滞回）；看得见的敌人在 `noRepairRange` 内不修（交战优先）；非危急件、敌人在 `retreatRange` 内先背离 `retreatTicks` 再修；首瓶 `windup`、之后每 `interval` tick 一瓶，效果确认与失败记忆见 `skills/mendRepair.json` 的 note（参数只在那里） |
| 跑着修（0.9.2 第二批 E2，AC-MEND-KITE-1） | 修甲期间只要有看得见的敌人在 `kiteRange`（40）格内，就一直背离敌人跑着扔：方向经 StepAtom 避墙 / 悬崖（同后撤），能疾跑就疾跑（饥饿 ≤ 6 回落到走），着地按每兵 `mend.kiteJump`（true 0.6）跑跳，跑跳的空中照扔（腾空只在站着修时挡）；视线顺着跑的方向、俯仰 `pitchKite`（± 8°、朝向偏跑的方向 30° 内才扔），瓶落在前方、跑过去吸经验球。没有看得见的敌人时照旧站住低头（`pitchStill`）扔。作者 11-11「一边用经验瓶一边跑 / 跑跳拉扯远离」「经验瓶投掷角度可以不一样」 |

#### SpearPoke

| 项 | 内容 |
|---|---|
| 用途 | ATTACK（ENGAGE） |
| 门控 | 主手是长矛或快捷栏有长矛；满蓄力（下界合金 23 tick） |
| 有效距离 | 触及 4.5 格（与 `kitReach` 同源） |
| 时间线 | `HOTBAR=#spear`（若不在手）→ 等满蓄力 → `bundle(HOTBAR=#spear, MOUSE_L, LOOK=AIM_TARGET)` |
| 阶梯 | `ladder: lungeSwap`，档 ≥ 1 即会（与 hold 做法同一动作） |

#### WebPlace（放网，0.10.1，design/web_play.md，AC-WEB-*）

上面「`webPlace:webSelf` / `webPlace:webEnemy`」两个逃逸用途的旧规格由下面的实现取代（§6.2 的 `range.ESCAPE` 表与 §7.2 的 `prefs.escape` 里这两项是旧设计值，没有代码读）。

| 项 | 内容 |
|---|---|
| 原版（design §1，javap） | 网的碰撞形状为空、轮廓整格：能放进有人站着的格（对手脚格、自己身上）；点对手脚下方块的顶面就放进他脚格；服务端只查眼睛到点击格 < 4.5 + 1、不查视线、没有冷却。网里：速度每次 move 清零、位移 × (0.25, 0.05, 0.25)，击退只生效一次 × 1/4，摔落距离每 tick 清零（不能暴击、锤没加伤、落点格有网落伤 0）。准星先打网的整格轮廓：网里那一截身体打不到，眼睛在网里打不到任何人。珍珠、箭不被网减速也不被挡 |
| 执行器 `WebPlacer`（各用法共用） | 选网 → 准星转到一个能把网放进目标格的面（宿主 `WebPlaceProbe.face`：邻格实心方块或网朝目标格那一面，眼睛直视得到、方块触及内、没被活体挡着，地面优先）→ 准星此刻真会把方块放进目标格（`placesNow` = 输入层客户端准星）才右键 → 原子 `place` 看见网 = 放下 → 切回原格。前提：许放方块（编队「放置」权限）、有网（背包主区的先取上来）、目标格空。`aimPatience` 内没点出去 = 失败，失败记忆 (PLACE, 格) |
| W-A 打中之后网落点（`WebPlay`，反射挂载，ESCAPE band） | 自己一刀打中目标、10 tick 内看见它腾空背离我飞开（≥ 0.2 格 / tick，视图延迟那一帧的差分速度）→ `WebPredict` 按原版空中运动推它落在哪一格 → 朝那一格走（不疾跑，离格中心 1.6 格停）、点那一格脚下方块的顶面放网；它落地后改网它此刻脚下。只在需要 = 交战、自己没被网住、在地上、目标还没在网里时；每一刀只判一次（`webPlay.use × webPlay.hit`），放过一张后 `webPlay.cooldown` tick 内不再放 |
| W-B 用网拉开（`WebGap`，`EscapeSlot` 的拉开做法，兜底层 0） | 避险（残血被贴身 = 应急网）与回血（拉开再吃）的候选之一：网放在追兵脚格（在跑按速度往前推 3 / 6 tick），够不着放在我和它之间离我 2.5 / 1.5 格的地面；不朝它走；放下即成功，交回需要层（对手脚在网里、在近门外 = 开吃空档，`Sustain.gap`）。偏好 `webPlay.use × webPlay.gap`；拉开要有收益（sword_092 D1）照旧。档表 `enclose`（接着网追兵头格）写了、缺省关。GameTest 里对档 3 剑兵看不出比不放网开吃更多（design §11.3）。疾跑击退拉开、出一手开窗口对脚在网里的对手不可行（击退被网吃掉） |
| W-C 接落 | 失足自救的 BLOCK 做法（`Descend.CLUTCH_BLOCKS` 含蛛网）已有，不另写 |
| 对手在网里 | `EnemyView.webFeet / webHead`（看到的那一帧脚格 / 头格是网）；瞄准点避开网里那一截（`boxPoint`）；偏好表 `targetWebbed` 一行（排最前）：跳劈 1.0、平砍 0.2、还手 2.0、pCrit 0.5，不选疾跑击退 / 击退位移 |
| 档 `tier.webPlace`（`skills/webPlay.json`） | 0 不放；1 只会应急网；2 加打中之后网落点、回血前用网拉开，落点误差 sd 0.6 格、看见击退后 3 tick 才开始；3 完美体（误差 0、1 tick、26 tick 时限）。会哪些用整数档 |
| 习惯（`defaults.json` habits.webPlay，末尾、各一条流） | `use`（分布以 `defaults.json` `habits.webPlay.use` 为准：现值 20% 为 0、其余 Beta(4, 1.5)，作者 12-09 定八成兵会用网；旧值 60% 为 0、其余 Beta(2, 3)）、`hit` Beta(3, 2)、`gap` Beta(2, 2)、`cooldown` U[140, 220]；`bestBot` 全 1 / 140 |
| 开关 | `-Dplayerecho.webPlay=false`（GameTest `-PwebPlay=false`）= 不放网；档表 `use` 全局倍数；每兵 `webPlay.use` |
| 没做（design §9） | 防锤自网（两格罩自己：外面的近战含锤打不到）、路线网、贴墙头网、自网吃东西、挖开对手头格的网、抽水反制 |
| kit | 标准 NULL kit 都没有网（`tier:uhc` 快捷栏 8 有 8 张）；给哪些 kit 加网是作者的决定（design §13） |

#### WebEscape（被网困住选出法，0.8.6；0.10.1 重开扔珍珠，design/web_play.md §2；选法 §1.7 效用）

| 项 | 内容 |
|---|---|
| 选择 | 候选只看物理前提：CUT（剑 / 剪刀，砍一张不超过 `maxBreakTicks`，网格不在挖掘失败记忆里）、WATER（水桶、水不蒸发、有倒水格，不在放置失败记忆里）、PEARL（珍珠、传送不致死、`PearlPlan.webOuts` 给得出网外可站落点）、CHORUS（紫颂果，背包主区的也取）。每个算效用 U = p ×（V + D ×（H − T）+ L_stay − L）− C（成功率、耗时、资源代价、每 tick 危险、爆发损失与珍珠自伤，design/web_play.md §1.7），做了也会死的不做；珍珠每个扔法各算一次取最高，扔出去的就是评分最高的那个、出手前再核弹道。「交给寻路走出去」始终是候选，初选与过程中重算走同一个比较，开始 / 换做法的门槛随这次已开始次数升高；U 相近时按每兵 `webEscape.cut / water / pearl`（中心 0.6 / 0.25 / 0.15）抽。珍珠冷却记进耗时；失败过的做法成功率打折、随时间回升；走回上一颗珍珠出来的那片网时珍珠不算「脱网」的价值 |
| CUT | `Navigator.webCut`（头格先；单张网 max(20, 2 × 预计 + 10) tick 砍不完放下、记失败换法；砍一张预计超过 `maxBreakTicks` 60 的——如挖掘疲劳下——当场换法）；编队「挖掘」关着时不砍 |
| WATER | 选水桶转头到倒水点 → 准星会把水放进倒水格才右键 → 等网冲掉（每兵 `webEscape.patience`）→ 换空桶对准水源收水；下界不倒 |
| PEARL | 落点半径 5、高差 ±2、可站、不是网 / 岩浆、背离墙加分；扔出后人跳出原地且不在网里 = 成功；落点还是网、25 tick 没到、扔不出去都写失败；**自己那颗珍珠在飞过、没了而人没动（`ownPearls` 归零 2 tick）当场判失败换法**。0.8.6 关它的那次失败是 GameTest 收尾清掉了全服的珍珠（design §2），不是网 |
| 打还是脱 | 被选为避险的主技能时先脱网；否则目标在触及内照打不脱困——**头格是网时除外**（眼睛在网里，准星永远是这张网，打不到人：先脱网） |

#### WindChargeShot（攻击性风弹）

| 项 | 内容 |
|---|---|
| 用途 | ATTACK（击退对手、打断对方吃东西）、ESCAPE（贴身时把对手推开） |
| 门控 | 快捷栏有风弹；风弹冷却好；目标在 3–12 格（ESCAPE 0–4） |
| 时间线 | `HOTBAR=风弹` → `LOOK=AIM_TARGET` → `MOUSE_R=PRESS` → 下一 tick 切回原格 |
| 阶梯 | 0 不会；1–3 只差瞄准（`aim` 档）。设计值 |
| 依据 | 作者风弹 611 次中自弹 58.4%，其余打对手或其他（styles.draft `windCharge.atOpponent`） |

#### KeepRange

两种用途共用一个 id。弩手用途（C8 才做）：

| 项 | 内容 |
|---|---|
| 用途 | APPROACH（弩手装填期间保持距离） |
| 门控 | 快捷栏有弩，且弩未装填或 `crossbowVolley` 在冷却 |
| 适合度 | dist < 8 时 1，否则 0（AI 助手代定）；与 `crossbowVolley` 由前置条件互斥（装填好 → volley，未装填 → keepRange） |
| 控制器 | `Strafe` 加径向分量，目标距离 10 格（AI 助手代定） |

近战用途（1b，已实现，techniques #5）：

| 项 | 内容 |
|---|---|
| 用途 | ENGAGE 并行：等冷却时卡在对手触及外的边缘；被连击时按住 S 拉开（S-hold） |
| 形态 | 控制器，常驻挂载（ENGAGE `parallel`），不进 MainSlot 抽签。每个出手周期（自己挥一次手 = 一个周期）开始时按习惯 `keepRange.use` 抽一次本周期做不做；出手仍由 MainSlot 当前技能完成 |
| 门控 | `tier.keepRange` ≥ 1；快捷栏有剑或斧；旧近战段在跑（`legacy.melee`）且不在游击后撤；目标看得见；dist ≤ 本周期等待距离 + 1.5 |
| 推算出手剩余 | 自己冷却到 0.9 还要几 tick（`Mechanics.ticksToReady`）。不读 MainSlot 抽的 k（技能不读别的技能的运行，§2.3）；剑的 0.9 在第 11 tick，k 众数 12，差 1 tick |
| WAIT | 周期开始到"出手剩余 ≤ 进场 tick"之前：径向 `Steer`，dist < d_w − 0.15 后退、> d_w + 0.15 前进、其间沿侧移方向横移；松疾跑。MAIN、subPriority 1：压过旧接近段的走路（MAIN、0）和 `Strafe`（PARALLEL），压不过疾跑尾段（同为 1，尾段挂载在前），所以疾跑击退之后先走完重置、再卡边距。试过让 WAIT 压过尾段：卡边距的周期不再续疾跑，开发服默认档案 120 s 里 20 tick 内不重置率升到 0.41（n = 119），偏离真人均值 0.22，撤回。另一捆每 tick 申请松右键（同 band）：举盾时移动 ×0.2，1b 首轮开发服里 WAIT 段平均距离只有 2.06 格，就是盾举着退不出去；ShieldUse 在对手出手将满时的 REFLEX 举盾照样压过它 |
| ADVANCE | 出手剩余 ≤ 进场 tick 后按 W 走进到 d_hit（不按疾跑：跳劈出手时服务端要非疾跑；疾跑一击自己在出手前 3 tick 续疾跑，MAIN 压过这里），之后保持在 d_hit（径向修正 + 横移，`Strafe` 的 2.4 格下限会把兵推回去，所以这一段由 keepRange 接管）直到这一周期出手。PARALLEL、subPriority 1：只压过 `Strafe`，出手技能的前压和旧接近段照常优先。进场 tick = ⌈(dist − d_hit) / 0.22⌉ + 1（行走 0.216 格 / tick） |
| S-HOLD | hitsInRow ≥ 2（连挨两下没打回）且出手剩余 > 2 tick：本次按 `keepRange.use` 抽中时，按 `keepRange.sHoldTicks` 按住 S、松疾跑、松右键（MAIN、subPriority 1）。S 只叠加移动加速度、不减击退，作用是拉开距离（melee#18） |
| 档位 | 0：不卡边距（`Strafe` 保持 2.4–3.0 格，C5 行为）；1：固定等待距离 + S-hold，d_w 每周期误差 sd 0.35；2：加对手冷却估计（对手 swingAgo ≤ 2 即刚挥过手 → 提前进场；对手推算冷却 ≥ 0.9 且朝向我 → d_w 不小于 3.4，即在对手触及外），sd 0.2；3：同 2，sd 0.1。全部设计值 |
| 习惯 | `keepRange.use`：每兵 Beta(1.5, 4.5)，均值 0.25。外推：8 名真人出手间隙距离中位里只有作者剑 3.92 / 空手 3.49 在触及外，其余 7 人 2.11–3.03 在触及内（style_profiles §2、§4）。`keepRange.waitDistance`：每兵 Normal(3.6, 0.2) 截断 [3.3, 4.2]，外推（作者剑 3.92、空手 3.49）。d_hit = `spacing.hitDistance`：改为每兵 Normal(1.95, 0.3) 截断 [1.4, 2.6]，有据（8 人出手距离中位 1.47–2.53、均值 1.95，远端 ±2 tick）。`keepRange.sHoldTicks`：Uniform[4, 10]，设计值 |
| 机制依据 | 准星实体触及 3.0（REALISM §2）；对手触及外 = 对手眼到我碰撞箱 > 3.0，同高平地约中心距 3.3 |
| 交战边界 | 记着当前目标；目标换人或门控失效（看不见、不在近战段、游击后撤、没武器）时周期、S-hold、统计标志一起作废，不带进下一次交战。S-hold 的一 tick 被仲裁拒了就不算（还回去，§6.6 I1），连续被拒超过 3 次放弃这次 S-hold |
| 记录 | 触发 = 进入 WAIT 的周期数；另记 S-hold 次数、WAIT 段平均距离、周期结束那一击的出手距离（AC-1b-11） |

#### HitSelect（1b，techniques #24）

| 项 | 内容 |
|---|---|
| 用途 | ENGAGE 出手（MainSlot 候选）：冷却好了不先出手，等对手先打我，挨打后立刻疾跑满蓄力反打 |
| 机制 | 客户端疾跑且蓄力 > 0.9 出手打玩家时 `knockbackTarget` 把自身水平速度 ×0.6（BotInput.click 已按客户端规则实现）；在刚吃到击退速度的那一 tick 出手，受到的击退剩 60%。晚 k tick 出手削掉的是剩余速度的 40% |
| 门控 | `tier.hitSelect` ≥ 2；快捷栏有剑或斧；有目标 |
| 适合度 | 对手看得见、朝向我（facingDot > `shield.faceDot`）、dist ≤ 3.6 时 1，否则 0（对手不会马上打我时等也白等） |
| 时间线 | k 照三种出手的抽法（§7.2 C 下方）。冷却未到：拿武器，最后 `wtapTicks`（3）tick 按 W + 疾跑续疾跑。到出手时刻：按 W + A/D 斜走保持疾跑（不往对手身上撞；本次 start 抽一侧），不出手，等快照 `freshHit`；挨打后再过本次抽的偏移 o tick、准星在目标上就出手（o = 0 = 受击 END 决策、下一 tick HEAD 执行，对应客户端"收到速度包的同一 tick 出手"）。到出手时刻后 maxWait tick 仍没挨打就照常出手（记 timeout）。出手时在疾跑 → 交给 SprintHit 尾段重置 |
| 档位 | 0、1：不会（冷却到就出手，techniques 档 1 不会）；2：o ~ Uniform{0, 1, 2}，maxWait 8；3：o ∈ {0: 0.6, 1: 0.4}，maxWait 10。设计值（techniques：窗口最优 0，档 2 ±2、档 3 ±1） |
| 失败怎么产生 | o > 0 时速度已被一次移动和摩擦消耗；对手不出手 → timeout 变成普通换血；准星不在目标上 → 多等 |
| 记录 | 触发 = 受击后出手被执行；另记 timeout |

#### PCrit（1b，techniques #25）

| 项 | 内容 |
|---|---|
| 用途 | ENGAGE 出手，机会候选（§6.5 E5） |
| 做法 borrow（借力暴击，档 ≥ 2） | 站在地上挨打 → 地面受击 vy = min(0.4, vy/2 + 0.4)（`LivingEntity.takeKnockback`）→ 约 4–5 tick 后进入下落段 → 下落中、蓄力 ≥ 0.9、准星在目标上出手，不用自己起跳就是暴击。暴击要求服务端非疾跑：客户端疾跑中先松 W（`shouldStopSprinting`：无前进输入即停，tick 末发 STOP） |
| 做法 counter（反暴击时机，档 3） | 被我打飞的对手落地那一 tick（对手 onGround 由假变真）立刻出手：只有地面受击才有竖直击退，落地即打把他再弹起（空中阻力 0.91 / tick，飞得远） |
| 门控 | borrow：`tier.pCrit` ≥ 2；剑 / 斧；不在水里、攀爬、骑乘、失明；在空中，且离地前最后一个着地 tick 起 12 tick 内挨过打。counter：`tier.pCrit` = 3；对手在空中且 hurtTime > 0 |
| 适合度 | borrow：按当前 vy 与离地高度推算的剩余滞空 tick ≥ 冷却到 0.9 的 tick + 1 时 1，否则 0（赶不上下落窗不切）。counter：1 |
| 时间线 | borrow：松 W、松疾跑（MAIN、subPriority 1，压过尾段的按回）；fallDistance > 0 且蓄力 ≥ 0.9 之后再等本次抽的反应 d tick，准星在目标上出手；落地仍没出手 → FAILURE。counter：等对手落地；落地后 2 tick 内执行出手（END 决策在下一 tick HEAD 执行，所以决策最晚在看到落地的下一 tick），否则 FAILURE。等落地期间自己蓄力 ≥ 0.9、目标在触及内、准星对上（准星在碰撞箱上或偏角在角半径内，不动 aimed 的耐心计数）连续 `counter.maxHold` tick 仍未落地，下一 tick 直接出手（记 `pCrit:counterNow`，剑战设计 D3）：等的本意是打落地那一下，对手一直在空中时不压住满蓄力的出手 |
| 档位 | 0、1：不会；2：borrow，d ~ Uniform{0, 1, 2}；3：borrow d ∈ {0, 1}，加 counter（`counter.maxHold` 2，AI 助手代定）。设计值 |
| 不做 | 后撤暴击、回身暴击、P-crit 反打：techniques 只有名字、没有时间线与核验细节（verified_melee 原文不在仓库）。"无击退暴击"已被核验判为夸大 |
| 记录 | 触发 = 出手被执行（borrow、counter、counterNow 分开记） |

#### TradeHit（挨打还手，剑战设计 D2）

| 项 | 内容 |
|---|---|
| 用途 | ENGAGE 出手，机会候选（§6.5 E5）：挨打时已蓄满、够得着就还手。对 VexBot 挨打后 3 tick 内还手 7%、20 tick 内不出手 53%（n = 130），真人 52–65% |
| 门控 | `tier.tradeHit` ≥ 1（档键在 `tierKeys` 末尾，统一继承链，`tierShift` 0）；剑 / 斧；反应先于接手：每次挨打（`freshHit`）抽一次反应 d tick（同一 tick 被问几次只抽一次，没挨打的 tick 不动随机流），[挨打 + d, 挨打 + d + `window`) 内蓄力 ≥ 本兵 `cooldownTarget`、目标在触及内（`inReach`）、没在用物品才可用；反应期间当前技能照跑（它自己先出手了，蓄满就不再成立）；窗口里再挨打从新的那一下重抽重算 |
| 适合度 | 1 |
| 不抢 | 当前在跑的是 `hitSelect`（有意等对手先打，挨打后它自己出手）时不启动（`Skill.defersTo`）。机会候选按挂载顺序问，`tradeHit` 在 `pCrit` 之前：同一 tick 两个机会都出现时先问还手；边沿先全部更新，没轮到的机会算用掉，下一 tick 不再抢刚开始的那个 |
| 时间线 | 不抽 k。被抽中后准星对上（`aimed`）就出手（出手捆 subPriority 1，同 pCrit）；每 tick 能疾跑就按 W + 疾跑（带得上击退就带，不为等疾跑续上而拖），在空中下落（`fallDistance` > 0）且没在疾跑时不按（原版这一下就是暴击）；抽中起 `giveUp` tick 内没出手、或离开触及 → FAILURE。出手在疾跑时照常交给疾跑尾段重置 |
| 档位 | 0：不会；1：d ~ Uniform{2..6}；2：d ~ Uniform{1..3}；3：d ~ Uniform{0, 1}；各档 `window` 3、`giveUp` 4（档 1 / 2 的 window / giveUp 稿里没给，同档 3）。AI 助手代定；11-11 改为反应先于接手（档 1 原先抽中后再等 2–6 tick，压住了被它换掉的技能本来会出的手） |
| 偏好 | `prefs.engage.w.tradeHit = 2.0`：只在机会出现那一 tick 与当前技能比；对跳劈 0.6 同档时换过去 ≈ 0.77。`when` 各行（举盾、追击暴击、抄前、包围外）不带它 |
| 记录 | 触发 = 出手被执行（`tradeHit`） |

#### Backstab（1b，地面绕背，techniques #23）

| 项 | 内容 |
|---|---|
| 用途 | ENGAGE 出手，对手举盾时（`targetBlocking` 桶） |
| 机制 | 挡不挡看攻击者脚底位置相对格挡者 headYaw 的水平夹角 ≤ 90°：1.21.11 `LivingEntity.getDamageBlockedAmount` 取 acos(水平单位向量(攻击者 − 格挡者) · `getRotationVector(0, headYaw)`)（javap 核对）。快照的对手视图新增 `headYaw`（头朝向看得见） |
| 门控 | `tier.backstab` ≥ 2；剑 / 斧；对手举盾 |
| 适合度 | dist ≤ 3.5 且看得见时 1；对手最近 20 tick 一直正面跟着我（它头朝向与「它 → 我」的水平夹角每 tick < 60°，与盾判定同一个 `behindAngle`）时 0（0.9.3 F5c：它会转身跟着，背后那一点跟着转，绕背成了转圈的发动机，盾斧对抗设计 F5 原因 3） |
| 时间线 | RUN：看向对手背后一点（对手位置 − 1.8 × 对手头朝向，再向选定一侧转 30°），W + 疾跑（MAIN）；进入背后半平面（夹角 > 90° + margin）后 TURN：转回对手；准星在目标上且出手时刻到 → 出手，疾跑中则交尾段。对手放下盾 → FAILURE（交回常规出手）；超过 40 tick → FAILURE；开始后对手连续跟着我（夹角 < 60°）超过 15 tick → 放弃（FAILURE，失败冷却 100 tick，其余失败仍是 `select.failCooldown` 10；0.9.3 F5c）。「跟着我」的连续计数由 MainSlot 每 tick 调 `Skill.watch` 记，断一 tick 或换目标从头数 |
| 档位 | 0、1：不会；2：随机一侧，margin 20°；3：转得少的一侧（两侧各算一个背后点，取离我近的；round 2 前用转向符号判，符号反了、选的是远的一侧），margin 10°。鞘翅背刺俯冲（techniques 档 3）属 P2，不做。设计值 |
| 记录 | 触发 = 开始绕背；成功 = 出手时在背后半平面且被执行 |

#### KbDisplacement（1b，击退方向偏转，techniques #44）

| 项 | 内容 |
|---|---|
| 机制 | 一次近战命中有两段击退（javap 核对）：`LivingEntity.damage` 先给基础 0.4，方向按攻击者**位置**；`PlayerEntity.knockbackTarget` 再给附加击退（疾跑满蓄力 +1、击退附魔，× 0.5），方向按攻击者 `getYaw()`，即上一个移动包里的 yaw。攻击包只带实体 id，服务端只查距离不查朝向。所以只有疾跑满蓄力出手（或击退附魔）能偏：地面目标合成速度 ≈ −0.2·(位置方向) − 0.5·(朝向方向)，θ = 25° 时最后约偏 18°（≈ 0.7θ）；普通出手不偏。真人客户端在两 tick 之间转鼠标：上一 tick 末朝向偏 θ（随移动包发出），本 tick 输入处理前把准星甩回对手，准星判定按甩回后的朝向，附加击退按偏 θ 的朝向。techniques exp#48 的"击退方向用上一个移动包的 yaw"只对附加段成立（1b GameTest 实测：非疾跑的 Flick 出手偏角 < 5°） |
| 输入层 | MOUSE_L 新取值 `Flick(at)`：本 tick 的左键按"朝向 at"做准星判定，判定后恢复服务端 yaw 再结算 `attack`。审计器的攻击朝向检查用同一甩回朝向（它查的是客户端出手时的准星） |
| 门控 | `tier.kbDisplacement` ≥ 1；剑 / 斧；对手在触及内、看得见；能疾跑 |
| 时间线 | k 照抽；出手前 3 tick 起按 W + 疾跑（同 SprintHit 的续疾跑）。出手前一 tick：LOOK = 瞄准点绕自己竖轴转 θ（MAIN，压过 AimTrack）。出手 tick：自身 yaw 与对手方位差在 θ ± min(4°, \|θ\|/2) 内（上一 tick 的偏转已生效）且在疾跑 → `Flick(瞄准点)` + HOTBAR 一捆，LOOK = 瞄准点（甩回，本 tick 末成为新朝向）；否则继续偏、继续按 W + 疾跑；第一次到出手时刻的 tick 记为 D，D + 12 那一 tick 仍出不了手 → FAILURE。出手后交尾段（疾跑击退的重置照本兵习惯；尾段抽到"不重置"时下一击服务端不在疾跑，这一击不偏） |
| 方向 | 档 1 随机一侧；档 2–3 朝自己当前横移方向：对手被推向自己绕圈的前方，留在正前方，下一击更好接。推向岩浆 / 虚空要扫描危险格，不做 |
| 档位 | θ 上限：1 为 10°，2 为 20°，3 为 30°；每次 θ = 上限 × U(0.5, 1)。上限不超过 B1 转头上限 32° / tick（§3.4）。设计值 |
| 记录 | 触发 = Flick 出手被执行；另记服务端 yaw 与"攻击者 → 目标"方位的夹角（AC-1b-7） |

#### HitBait（1b，诱刀，techniques #45）

| 项 | 内容 |
|---|---|
| 机制 | 点空也发挥手包，服务端 `swingHand` 清零自己的攻击冷却（techniques §0 第 4 条），挥手动画对手看得见。左键点一下就松开时客户端 attackCooldown 在同一 tick 清零（`handleBlockBreaking(false)`），点空不锁之后的出手 |
| 用途 | ENGAGE 出手（MainSlot 候选；运行中离开触及可以继续，§6.6） |
| 门控 | `tier.hitBait` ≥ 1；剑 / 斧；对手看得见、朝向我；自己刚出手（sinceSwing ≤ 3，点空清掉的冷却不多）；上一击不是疾跑击退（不与疾跑尾段抢移动键）；档 ≥ 2 另要求对手推算冷却 ≥ 0.75 |
| 适合度 | dist ≤ 4 时 1 |
| 时间线 | BACK：面朝对手按 S、松疾跑、另一捆松右键（MAIN、subPriority 1）直到两边都出触及：我的眼到他碰撞箱 > 3.0（准星落空才是点空），且他的眼到我碰撞箱 > 3.0（地形有高低时两者不同）；最多 8 tick，出不去就跳过诱刀直接 PUNISH。BAIT：两边都在触及外、dist ≤ 4.5 时左键：准星沿对手方向但超出 3.0，按原版是点空。下一 tick 确认：点空捆被仲裁拒了就回到 BAIT 重发（§6.6 I1，被拒的步骤不前进，连续被拒超过 3 次 FAILURE）；执行时被丢弃重试一次；回报 EXECUTED 且没打中实体 = 诱刀一次；打中了实体（对手恰好跨进）本次结束（FAILURE，交回 MainSlot 重抽）。PUNISH：出手时刻（start 抽的 k，冷却从点空重新计）到了就 W 进场，准星在目标上出手。总时长 > 40 tick → FAILURE |
| 档位 | 1：刚出手后立即诱；2：等对手推算冷却 ≥ 0.75；3：同 2，另要求 dist ≤ 3.8（在对手触及 + 0.5 内，更可能被诱）。设计值 |
| 记录 | 触发 = 点空被执行；另记点空后 15 tick 内对手挥手的次数（只报，不设线） |

#### AxeBreak 的档位做法（1b）

现行 L 档（对手举盾就同 tick 切斧砍）保留给没有 `tier.axeBreak` 的档案；legacy 档案从 1b 起按档：

| 档 | 做法 | 依据 |
|---|---|---|
| 0 | 主手已是斧才砍（ATOMS §2） | ATOMS |
| 1 | swapThenHit：先切斧，下一 tick 砍 | §7.2 X |
| 2–3 | sameTick：同 tick 率见 §7.2 X（同一事实只写一处；本表 0.7.9 part 4 之前的 0.6 / 0.85 两行已失效，0.8.0 part 3 删除） | §7.2 X |

反应（B1a 起，§3.7.2）：档 1–3 都等 `raiseTicks ≥ r_judge` 才出斧，r_judge 每次 `start()` 从本兵 `reaction` 档抽（D30：`axeReaction` = `reaction.judge`；1b 的按 axeBreak 档的 U[4,5] / U[3,5] / U[2,4] 只留给没有 reaction 表的单元测试桩）。`raiseTicks` 是 t − 2 帧里看得见的连续"在用盾"tick 数（举盾动画从开始用盾就看得见，格挡 5 tick 后才生效）；中间有一 tick 看不见就归零，重新看见后反应窗口从头算（REALISM §2）。各档（含 L）还要求自己在对手头朝向的正面 180° 内（与 Backstab 同一判定，夹角 ≤ 90°）：盾只挡这个范围，侧后方的斧击既挡不住也破不了盾。1b 首轮开发服里斧在举盾目标侧后方每 4 tick 砍一下、一次都没破盾，原因是缺这条前置；L 档的行为因此也变了。

晕窗续击（破盾后 1–9 tick 补一剑，melee#46）要 combos 的衔接窗（§4.6），未实现。

#### 其余 C5 技能的做法核对（1b）

| 技能 | 做法 | 处理 |
|---|---|---|
| critTiming | 暴击链（一直按空格，12 tick 一循环，与剑 12.5 tick 吻合） | 现行每次出手前按冷却起跳，连续抽中时自然形成，不另写 |
| critTiming | 提前暴击、双暴击 | techniques 只有名字、没有时间线，不做 |
| sprintHit | shiftTap、只松疾跑键 | 作者 Shift 0 / 357（fit §3），默认份额应为 0，不做 |
| shieldUse | 后发制人、提前放盾、举盾连点 | §5.5 lookahead 与原版输入已覆盖 |
| strafe | 档 3 按对手视角换向 | 设计先验、未核验，不做 |

#### 出手距离约束（1b round 2，AC-1b-11）

本兵有 `spacing.hitDistance`（d_hit，每兵抽）时，CritTiming、SprintHit、PlainHit 出手前多一个前置：对手已在原版触及内时不拦（first_principles_1104 D4）；只在触及外且距离 > d_hit + `spacing.hitTolerance`（0.4，设计值）时先按 W 走近、不出手；跳劈在起跳前查（空中几乎走不动），太远就先走近再跳；疾跑一击走近时同时按疾跑。第一次被拦起最多走 `spacing.closeTicks`（10，设计值）tick，之后照常出手，对手一直退时不无限追。keepRange 周期与非 keepRange 周期都适用；没有这条习惯的档案（测试桩、旧原型）不受影响。出手本身经 attack 原子，准星前提按 Basis 分，见 `design/atoms_framework.md` §7.2。

为什么不用"进场时疾跑"：跳劈下落段服务端必须非疾跑，ADVANCE 按疾跑会把跳劈打成普通击（AI 助手拍板不用）。

已知：hitSelect 在士兵对打里出手距离只有 0.7–1.0 格。原因是等对手先出手的这段一直按 W（加 A/D）保持疾跑，双方都在等时互相走近；松开 W 原版就停疾跑，反打就不是疾跑击退、×0.6 没了。要改得换成"保持疾跑又不靠近"的走法（绕圈侧移 + 径向修正），与出手距离约束一起设计，round 2 没做。

#### 1b 新技能的默认权重

`_base` 与 `legacy` 的 `prefs.engage`：hitSelect 0.1、kbDisplacement 0.05、hitBait 0.03、pCrit 0.5（机会候选，见 §6.5 E5）、tradeHit 2.0（机会候选，sword_092 D2，AI 助手代定，不在下面「设计值」的依据里）；手上是剑时（`when: {weapon: sword}`，排在 when 最后，sword_092 D6）critTiming : sprintHit = 0.3 : 0.7（真人击退 53–72%、暴击 14–17%），其余项同 w，斧、锤仍 0.6 : 0.4；举盾桶：axeBreak 1.0、backstab 0.3。依据：录像里这几种技巧没有检测器（`signature` 未写），使用率没有测量；取小值，使 C5 已拟合的出手节奏（k、重新疾跑）在会这些技巧的兵身上变化有限，`critTiming : sprintHit = 0.6 : 0.4` 的比例不变。pCrit 的 0.5 只在机会出现那一 tick 与当前技能比（§6.5 E5），不是平时的份额。全部设计值，待 T1 检测器测到真人使用率后改。

#### CrossbowVolley 的自己人顾虑（习惯 `volley.allyRisk`，2026-10-25）

录像：将军的烟花齐射打到自己士兵 227 HP（643 次），打到敌人 64 HP。作者裁定这是射击习惯，不是硬门槛：有的将军谨慎，有的莽。

- 估计（只用看得见的信息，`control/VolleyRisk`）：多重射击三支弹道水平偏角 0°、±10°（原版 multishot projectile_spread 10），烟花直飞、撞实体或方块就炸，爆炸伤到 5 格内（`FireworkRocketEntity.explode`，squaredDistanceTo ≤ 25）。自己人（非敌对的玩家）离任一弹道 ≤ `lineClearance`（2 格，弹道算到目标后 5 格）记权重 1，离目标 ≤ 5 格（三支都在那里炸）记权重 2（`VolleyRisk.riskWeight`）。
- 决定：装填好、瞄准好、节奏到了的那一刻，权重和为 w 时以 `allyRisk^w` 的概率照射；不射就横移 `holdTicks`（20）换角度再看。`allyRisk` 在生成时每名兵抽一次（`_base`：Uniform(0.05, 0.25)）。
- 2026-10-27 调低（作者「误伤正常但调低一点」）：0.6.1 的 Uniform(0, 0.5) + 只数人头下，08:54 录像将军打中自己人 2139 次、打中 law 261 次。改后一名自己人在目标旁时照射概率 ≤ 0.0625（原 ≤ 0.5），在弹道旁 ≤ 0.25；目标是自己人命中 ≤ 敌人命中，待下一段录像核对。
- 不做：换目标（以后接情境层再加）；不改弹道、不放宽装填 / 冷却。

#### BowShot / 弩：对着举起的盾不射（0.9.3 F1，盾斧对抗设计 F1，AC-BOW-SHIELD-1）

作者斧盾陪练（sword_092 §4e）：兵拉弓 / 上弩的 689 tick 里 51% 作者举着盾，射到作者身上的 20 支箭 12 支被挡。

- 判断（弓、弩、斧破盾、绕背共用一处 `brain/core/ShieldFront`）：看得见目标的举盾动画（`EnemyView.raising`），且自己在它盾的正面扇区里——「目标 → 自己」的水平方向与目标头朝向的夹角 ≤ 90°。原版 1.21.11 规则（javap 核过 `LivingEntity.getDamageBlockedAmount` 与 `BlocksAttacksComponent.DamageReduction.getReductionAmount`）：来源位置（箭 = 命中时箭的位置）减受击者脚下位置取水平分量，与 `getRotationVector(0, headYaw)` 的夹角 > `horizontal_blocking_angle`（`Items.SHIELD` 为 90°）才不挡；格挡要举满 `block_delay` 0.25 s（5 tick），箭飞到时已过，所以按动画算。盾被斧打掉（冷却 100 tick）时原版举不起盾、吃东西时手上是食物，两种情形动画都为假，照常射。`TechniqueSkill.behindAngle`（斧破盾、绕背）改为调同一个函数。
- 盾只禁止对着它放，不禁止开拉（11-11 修订，原因见下）。开不开拉由 `ShieldHold.blocksStart` 判：盾正对自己举着时，到目标（`EnemyView.dist`）≤ `shieldDrawRange`（7 格）或在这名目标的退避期里不开始——弓：`BowShot.ready` 为假（这一招不可行），本 tick 走共用接近原子（`Approach.full`：远了接近、近了近战，有弩弹药时走弩分支）；弩：`CrossbowPlan` 不开始上弦（改近战），已开始的上弦照做完。更远时照常开拉 / 上弦（预拉）。
- 已拉满 / 已上弦（弩：本来这一 tick 能发）：`ShieldHold.ready` 拿住瞄着不放，第一次拿住（= 拉满那一 tick）时抽本发的 `shieldHold`；盾放下后从看见放下那一 tick 起再等本发抽到的 `shieldReact` 放；拿满 `shieldHold` 盾还举着：弓切回原格再松右键收弓（原版换格清掉在用的弓，不出箭，`PREMISE_LOST("shieldHold")`），弩改近战、保持上弦，盾放下（或绕到侧后）后再发；同时对这名目标退避本发 `shieldHold` 那么多 tick，退避期里盾举着就不预拉（贴上去打近战），盾放下照常拉。
- 参数（`skills/bowShot.json`，弩经 `crossbowVolley.json` 的 `inherit` 读同一档同名键，弩恒档 3）：共用 `shieldDrawRange` 7；`shieldHold` 档 3 U{60..100}、档 2 U{30..60}、档 1 U{10..25} tick；`shieldReact` 档 3 U{0..2}、档 2 U{1..4}、档 1 U{3..7} tick；均为 AI 助手代定。「低档更容易沉不住气直接射」读作：各档拿满都收弓、不对着盾射，低档的沉不住气 = 拿得短、看见放盾反应慢。只在真被盾挡着时抽数，平时不动本兵的随机流。
- 修订原因（首版 81723a65：盾举着时一律不开拉）：弓满弓要 20 tick，盾只放下 20 tick 时，放下后才开拉的一发拉满时盾已经又举起来，12 个窗口只射出 5 支（AC-BOW-SHIELD-1 首版 ②）。

#### 防锤的主手举盾（0.9.4 F7，盾斧对抗设计 F7，AC-MACE-SHIELD-1）

作者 11-12：「上方有危险时主手切到盾举」。图腾一直在副手，盾放快捷栏。写在防锤（`MaceDefence`，层 3 保命，REFLEX）里，不另开技能：
- 需要：防锤现有的俯冲威胁判定（看得见、在空中、手里锤、比我高 ≥ `maceDef.height`；档 2–3 推演有接触、档 3 读起手；伤害估计 < `ignoreFrac` × 血量的不算）。
- 可行（`MaceDefence.mainShield`）：锤视图（`host.maceMode`）、副手不是盾、快捷栏有盾不在冷却、没在用别的物品、他此刻没拿斧且过了斧记忆、每兵习惯 `maceShield.use`（伯努利 0.8）、`tier.maceDefence` ≥ 1；档 2–3 另要 ETA ≥ max(转头, 5) + 1（来不及照现行侧闪等），档 1 不推演、看见下落就举。
- 选择：可行就举（不按 `maceDef.response` 抽）。动作：档 3 先盯住预测接触时他的水平位置，ETA 到「max(转头, 5) + 4」时同一 tick 选盾格（转头和举盾同时做） + 按住右键；举到这段结束后再 4 tick（`SHIELD_AFTER` = 主手图腾的收尾），切回举盾前的格；他空中切斧就直接切回。
- 原版（F7.1 javap）：主手盾与副手盾格挡相同；锤击可挡、锤不打掉盾；只看水平角，正上方由他命中时脚下相对我的水平偏移定；挡下后他不反弹、不清摔落。代价：切盾、切回各清一次攻击计时，放下后下一击要等武器一整个冷却。
- kit：`null:commander` / `jamato:commander` 快捷栏 4、`null:slicee` 快捷栏 3 放盾；`null:wraith` 没加（满了，等作者定）。锤兵排法：盾被挤进背包、饱食 ≥ 18 时拿回快捷栏。

#### BlastDefence（防爆，0.9.6，design/blast_defence.md，AC-BLAST-1–3）

作者 11-12：「让 bot 学会举盾（副手/主手）防爆（各种爆炸物）或远离爆炸物」。新反射挂载 `blastDefence`（层 3 保命，REFLEX，注册表末尾 TAIL 70，两视图同一条，无门；自己一条流 `blast`）：
- 原版（javap，设计稿 §1）：盾挡住全部爆炸类伤害（explosion / player_explosion / fireworks / bad_respawn_point 都不在 `#bypasses_shield`），按头偏航与**爆炸物实体的脚**的水平夹角 ≤ 90°、举满 5 tick；**不挡爆炸击退**（`ExplosionImpl.damageEntities` 丢掉 damage 结果后无条件加速度）；爆炸不停用盾。半径内暴露度 0 也挨 1。
- 感知：`Snapshot.blast`（宿主 `ExplosiveIndex.perceive`）= 视图延迟那一帧里视线通的爆炸物（≤ 8 个）：点燃的 TNT、在掉或点燃的 TNT 矿车（宿主推落点）、膨胀的苦力怕、末影水晶、凋灵之首 / 恶魂火球（宿主推撞点）、带星的弩射烟花、生成中的凋灵；「在看的方向里」= 水平视野半角内。共享索引每世界每 tick 一份，空表时每兵零开销；剖析段 `blast:index`、`host:blast`。
- 判断：每个看见的爆炸物估爆心、剩余 tick（帧龄已扣）、站在原地挨多少（`Blast.damage`：原版公式 × 难度 → 自己的甲与爆炸保护，暴露度问宿主 3 点射线）。低于 `ignoreHp` 不理；否则过 r_judge × reactMul 后按 跑（活路方向 `RetreatDir`，T − 转身 − margin 内跑到不疼的距离）→ 掩体（档 ≥ 2）→ 举盾（副手或快捷栏切主手 `MainHandShield`，T ≥ 提前量）→ 尽量拉开、最后一刻起跳。跑和盾都行时按每兵习惯 `blast.shieldPref` 抽；≥ 3 个爆点或本军轰炸区按并集跑、不举盾。
- 本军轰炸区：兵的首领有进行中的 TNT 矿车轰炸（`TntBombard.dangerZone`）时，区里的兵离开到 R + 1（R = 落点散布 + 按自己的甲算的安全距离），区外的不走进去；结束后照命令回来。坚守原地的兵也躲（`overrideHold` 1，作者可改）。
- 档：`skills/blastDefence.json`（档 0 只对眼前的反应、愣住 25%；档 3 估准、举盾等到最后一刻）；`tier.blastDefence` 在 tierKeys 末尾。开关 `-Dplayerecho.blastDefence=false`，每兵 `blast.off`。注意力档加满档原因 `T0:blast`。

#### Idle（b1fix 最小版 2026-10-26；同日改为半马尔可夫链 + 社交层）

`brain/skill/idle/Idle`，COMMAND band，常驻。命令层给出"在阵位附近闲着"（无目标、FOLLOW、不用走过去、没在听喊话，快照 `legacy.idle` / `legacy.idleSpot`）时运行；归队前的停顿（REGROUP、还没开始走）也运行，但 `legacy.idleLookOnly` 为真、只许站 / 看 / 看天地。参数全部在 `skills/idle.json`，**全部是临时设计值**（AI 助手代定，S3 按录像测）。

**活动（半马尔可夫链的状态）**

| 活动 | 驻留 | 做法 |
|---|---|---|
| STAND 站着 | LogNormal(50, 0.6) tick × 风格 dwellScale | 不按键，视角不动（像挂机） |
| LOOK 环顾 | LogNormal(25, 0.5) tick；其中每 6–20 tick 换一眼 | 经 AimModel（`Aim.steady`）转向随机方向（yaw N(0, 55°) 截断 ±150°，pitch N(0, 10°) 截断 ±35°），或看身边看得见的队友 / 首领的眼睛：每人权重 exp(−距离 / 4 + 首领 0.7)，看人的概率 1 − exp(−0.5 × 权重和)，看谁按权重抽（第 2 轮由固定 0.3 改成按情境的概率） |
| WALK 慢走 | 走到为止（80 tick 超时） | 同 b1fix：目标点在阵位 0.5 格到跟随半径 − 0.7 格内；先原地转向，朝向偏差 < 20° 才按前进；锁航向，偏差 > 25° 才重新对准；离目标点 < 0.35 格或已在身后就松键；不疾跑 |
| JUMP 原地跳 | LogNormal(2, 0.6) 次 | 着地时按空格，一串连着跳 |
| CROUCH 蹲 | LogNormal(1.5, 0.8) 次（≥ 3 次就是连蹲） | 每次按住潜行 2–4 tick 再松 2–4 tick；看得见队友 / 首领时对着他蹲（打招呼），这时 CROUCH 的吸引力 × 2 |
| HOTBAR 滚快捷栏 | LogNormal(2, 0.6) 格 | 每 3–8 tick 往一个方向滚一格（空格也经过），滚完切回剑（没有剑用斧） |
| EAT 吃东西 | 吃完或 45 tick | 只在饥饿 < 20 且快捷栏有吃的时可选；选食物按住右键，吃完切回武器 |
| SWING 对空挥手 | 1–3 下，间隔 4–9 tick | 左键；4.5 格内有自己人就不选、已在挥的也停（不会误打到人） |
| UPDOWN 看地 / 看天 | LogNormal(20, 0.4) tick | pitch 转到 ±45–80°（低头 0.6、抬头 0.4） |

**转移矩阵**：每兵按 `idle.style`（perUnit 类别：stand 0.20 / lookAround 0.35 / walk 0.20 / fidget 0.25）取一组平均吸引力 a；矩阵第 i 行的均值 ∝ a，其中第 i 项换成 `repeat_i × a_i`（JUMP 2、HOTBAR 2、CROUCH 1.5、LOOK 1、SWING 1，其余 0：小动作成串）。第一次空闲时每行抽 Dirichlet(κ × 均值)，κ = 6，随机流是本兵的空闲流（独立于战斗流），所以同一风格的兵也各不相同。fidget 风格往作者那一端靠（作者空闲起跳 37.8 次 / 分、切快捷栏 23.1、潜行切换 1.7、进食 3.4，replay_2026-10-26d §6；一个人，只当可能的一端，不是目标）。

**情境**：刚进空闲的 30–80 tick（settle）不走、不挥手、环顾 × 2，第一个活动只在站 / 看里按风格抽（b1fix 原来一律先僵站 10–40 tick：首领一直在走时空闲段大多短于这个时间，站着的兵几乎不转头）；lookOnly 只许 STAND / LOOK / UPDOWN；可用性（EAT、HOTBAR 至少两样东西、SWING 身边没人）乘在权重上。

**社交层（2026-10-26 作者「空手打了一下队友，队友可能也会打回去」）**

- 主动：本兵习惯 `punchRate`（每分钟，70% 的兵为 0，其余 Beta(2, 5)），settle 之后按它每 tick 掷签；对象是 4.5 格内看起来闲着、**同队且队伍关着友伤**（捶了没伤害）的队友（不是首领）。每个捶人的捆都带着选空格，别的技能抢走快捷栏时整捆被拒、左键不按；对方忙起来（在走、挥手、用物品、挨打）就停。换到第一格空格（没有空格且手上有东西就不做），转向他，远于 2.8 格就慢走过去（不疾跑），在触及内、准星落在他身上、站在地上时左键一下，然后看他 10–30 tick。超过 60 tick 没捶到就放弃。
- 被捶（快照 `idle.hitBy`：同队的人或首领空着手对我左键，`PlayerEntity.attack` 入口记下，且对方在我视野内（`Notice.inView`、看得见）才算；军队队伍关着友伤，没有伤害，兵靠看见对方对着自己挥空手知道；事件留 8 tick 等 LOD 下一次决策）：等 6–16 tick 反应延迟，按本兵的反应权重（Dirichlet(4 × {回捶 0.3、对他连蹲 0.25、看他 0.3、不理 0.15})）选：回捶 1–2 下（同上，空手）、连蹲 3–6 下、看 10–30 tick、不理。
- 硬限制：只用空手、不疾跑不跳（不会暴击、疾跑击退）；一次来回最多 3 下（发起 1 + 回捶 ≤ 2），双方随后冷却 1200 tick，冷却里再被捶不理；有目标、看得见 / 100 tick 内交过手的敌人（`idle.enemyNear`）、血量 < 14 都不做，进行中出现就停下切回武器；不主动捶首领，首领先捶才回应（同样的反应）；交战中被自己人打到不理（那时不在空闲，事件 2 tick 内没被读就作废）。
- 与 v06 分支（MeleeSkill 避开自己人）的关系：那边管交战出手不打到队友；这里只在空闲、只用空手、由 Idle 自己发左键，不经 MeleeSkill，两边不冲突。

**感知**（快照 `idle`，宿主 `BotUnit.idleView` 写，新架构只读快照）：8 格内看得见的自己人（同队或首领；中立的陌生人不算）最近 4 个：位置、距离、看起来闲不闲（只用看得见的：这一 tick 几乎没动、没挥手、没用物品、没挨打；不读别的兵的内部状态）、同队且关着友伤、在不在我的触及内、准星在不在他身上；快捷栏哪些格有东西、第一格空格；这一 tick 谁空手捶了我；附近有没有敌人。声音来源没做（声音感知在 4c 目标记忆里做，之后接）。

**验收**：AC-IDLE-1..9（验收记录 §4）；测法 `IdleTest`、`IdleChainTest`、GameTest `ac_idle_slot_look`、`ac_idle_banter`。

**compose 引擎（0.7.3 原型；4w2 起是默认）**：上面的互斥链之外另有一套"每个输入通道一条小链 + 共享投入度（挂机 / 闲晃 / 手痒）"的引擎 `IdleCompose`（设计 输入组合设计，AC-IDLE-13..16）。4w2（作者 10-31「组合越多越好」）起 `compose.share` = 1，`idle.engine` 默认 draw 的兵全部用它；互斥链只在习惯钉 `idle.engine = chain` 时用（GameTest 里打闹那几项钉着）。在原有三条软耦合（走着时起跳 × 2、看着队友时潜行切换 × 3、吃东西时不挥手不切格）之上加三种组合（AC-IDLE-19，份额全部 AI 助手代定，在 `compose.couple` / `compose.shuttle`）：
- 疾跑中连跳：疾跑的那段走动按 `sprintHop` 的份额整段着地就起跳（离落点不足 1.5 格不起跳，免得冲过头）；
- 走着蹲：不疾跑的走动按 `sneakWalk` 的份额整段按住潜行（原版潜行挡疾跑，所以只配步行）；
- 附近来回跑跳：一次"开始走"按投入度 `shuttle` 的份额改成在站位附近 2–3 个落点间往返 3–6 段疾跑（夹连跳同上）。落点用闲逛的同一入口 `Idle.walkGoal`（半径跟 `walkRadius`，驻扎站格挤时随之缩小），每段起步前从当前位置重查 `Idle.clearWalk`，疾跑段再多查落点往前 1 格（连跳 2 格）的冲出余量，查不过就收尾。
速率预算不变：连跳的起跳计入 jump 速率（每跳一下把下一串普通起跳往后推一个平均间隔），走着蹲那次按下计入 sneak 速率，来回跑跳整段只算一次开始走；手痒的投入度份额上调（`compose.engagement.mix`）。安全照旧由输入层统一守：离会摔伤的边 1.6 格内不疾跑、空闲小跳前看 2 格、4.5 格内有自己人不挥手、有敌人时不在空闲。

**2026-10-26 录像复查的更正**（replay_2026-10-26e §3）：那一节的"站着环顾 1.1%、士兵空闲风格站 0 / 17、空闲疾跑 0.38"受录像里别的玩家位置 / 朝向每 2 tick 才更新一次影响（士兵移动 tick 里 36% 位移恰好为 0、朝向也不变，作者 0.04%），按 4 tick 位移 / 2 tick 朝向重算是静止 0.063、走 0.190、疾跑 0.747，站着环顾 0.116（n 约 610 站立 tick）；那一局首领 95% 的时间在走，士兵一直在跟，几乎没在阵位上闲着，所以 17 兵全归"跑"。idle.style 的抽取本身照份额生效（`IdleChainTest.styleDrawCoversAllStyles`，2,000 次抽取各类在 ±0.03 内）。

#### 重置与暴击做法总表（2026-10-26 第 2 轮）

本表是疾跑重置做法与跳劈 / 暴击做法的唯一汇总；细节在各技能节与代码注释。机制按 1.21.11 字节码（javap）核对。

**机制要点**

- 客户端 `ClientPlayerEntity.shouldStopSprinting` = 不能疾跑 ∨ 没有前进输入（`Input.hasForwardMovement`：移动向量 y > 1e−5）∨（撞墙且不是软碰撞）。**潜行和用物品都不会停掉正在进行的疾跑**；它们只挡开始疾跑：`canStartSprinting` 要求 `!shouldSlowDown()`（潜行姿态或爬行）且 `!isBlockedFromSprinting()`（在用不许疾跑的物品，盾就是）。潜行时移动输入乘 SNEAKING_SPEED（默认 0.3）、用物品时乘物品的速度系数（盾 0.2）。
- 疾跑击中生物后服务端标志清掉、标志字节变了，下一 tick 同步回客户端把客户端疾跑也清掉（`ClientSprint.trackerSync`）；那一 tick 能不能重新开始疾跑决定重置成没成：松了 W（W-tap / S-tap）、或正挡着开始疾跑（潜行姿态 / 举盾），客户端就停在非疾跑、tick 末发 STOP，之后再疾跑发 START，下一下才又是疾跑击退。潜行姿态在按下潜行的那个 tick 末才变（`updatePose`），所以潜行要在命中那一 tick 就按（起点 0）；按晚了（起点 ≥ 2）同步那一 tick 没挡住，等于没重置。
- A / D 横移：按着 W（W + A / W + D）有前进输入，疾跑照旧；**不按 W 的纯 A / D 没有前进输入，疾跑停**。

| 类别 | 做法 | 按键 | 机制 | 每兵习惯（临时设计值） | 代码 |
|---|---|---|---|---|---|
| 重置 | W-tap | 命中后第 onset 起松 W dur tick，再按回 W + 疾跑 | 没有前进输入 → 停疾跑 | 默认做法；拟合 W 0.84 / S 0.14（作者 357 次 + 远端 17 人，fit_2026-10-25 §2） | `SprintHit` 尾段 |
| 重置 | S-tap | 同上但按 S（可同时 A / D） | 同上 | `tap.sShare` Beta(2.8, 17.2) | 同上 |
| 重置 | 不重置 | 20 tick 内不松 | 下一下不是疾跑击退 | `tap.noResetRate` Beta(1.9, 6.6) | 同上 |
| 重置 | shift-tap | 命中那一 tick 起按住潜行 3–6 tick，W 与疾跑键照按，松开后再疾跑 | 潜行姿态挡开始疾跑（见上） | `tap.shiftShare`：92% 的兵为 0，其余 Beta(2, 3)；起点 0 / 1 / 2 = 0.65 / 0.28 / 0.07 | 同上（`SprintHit.Reset.SHIFT`） |
| 重置 | shield-tap | 命中后按住右键举副手盾 3–7 tick，W 与疾跑键照按，按回疾跑那一 tick 同捆松盾 | 用盾挡开始疾跑；移速 × 0.2 | `tap.shieldShare`：85% 的兵为 0，其余 Beta(2, 4)；只在副手是盾时可选 | 同上（`SprintHit.Reset.SHIELD`）；与 `ShieldUse`（PARALLEL，挡攻击）不冲突：尾段 MAIN subPriority 1 压过它、只按几 tick |
| 暴击 | 跳劈 | 出手前 riseTicks 原地起跳，下落段出手 | `isCriticalHit`：下落、不在地面、不疾跑、蓄力 > 0.9 | `prefs.engage` critTiming 0.6 | `CritTiming`；下落段还在疾跑时等一 tick（gait 分支） |
| 暴击 | 举盾跳劈 | 举盾 ≥ 5 tick（盾 0.25 s 后才挡）→ 举着盾起跳 → 最高点 + N(0, sd) tick 松盾（最晚出手前 1 tick）→ 下落段出手 | 起跳上升段盾在挡；松右键与左键之间至少 1 tick（在用物品的 tick 左键被丢弃，§5.5） | `crit.shieldJump.use`：75% 的兵为 0，其余 Beta(3, 3)（每次跳劈用这一做法的概率，副手是盾才可选）；`crit.shieldJump.sd` LogNormal(1.0, 0.4) 截到 [0.3, 3] | `CritTiming.shieldJumpStep`；准备 20 tick 还没举起来就改普通跳劈 |
| 暴击 | 借力暴击 / 落地时机 | 见 PCrit | 挨打弹起的下落段 | `tier.pCrit` | `PCrit` |
| 暴击 | 追击留暴击 | 追击最后一跳的下落段松疾跑 | 不疾跑的下落出手 = 暴击、不加击退 | `gait.chaseCrit`、`gait.critMargin` | `Gait.critRelease`（NAVIGATION.md §5.1） |

测试布置（0.6.0 发版前，AC-TAP-1 / 2）：每次都用被测做法，`blockOnset` 钉 0、被测 `shiftTicks` / `shieldTicks` 钉 6（均在原分布内）；测的是按住后确实挡开始疾跑、松开后恢复的因果时间线。400 tick 的一个随机小样本不能代替人群分布验收；生产时长不改，份额 / 分布仍由单元模拟与发版统计验证。

人群份额（`ResetMethodsTest`，2,000 兵 × 20 次命中、副手是盾）：W 0.79、S 0.135、shift 0.028、shield 0.046；会 shift-tap 的兵 7.6%、会 shield-tap 的 14.2%。作者自己 shift 0 / 357，只是一个样本。

**剑切破甲锤（0.9.3 F4，AC-BREACH-SWAP-1）**：跳劈的下落出手与疾跑一击的出手，对看得见护甲 ≥ 3 件钻石 / 下界合金的对手，同一捆数字键切到快捷栏的破甲锤再左键，下一 tick 由主技能槽切回剑（`BreachSwap`，条件与原版依据见 `盾斧对抗设计` F4 实施记录）。每兵 `breachSwap.use`，档位门 `quickSwap ≥ 2`（档 3 每次、档 2 一半）。其余出手照旧拿剑。

开发服统计按已确认执行并命中实体的 `SprintHit.Plan` 分 W / S / SHIFT / SHIELD，`noReset` 另列。`SprintHit.resets` 只累计 SHIFT / SHIELD 持键 tick，不含 W / S，不能直接除出做法份额；`HumanStats` 当前报告总体重新疾跑间隔，没有按这四种做法拆开的现成行。`CritTiming.shieldJumps` 是选中该做法的次数，`shieldRiseTicks` 是技能上升段持盾的 tick；原版 `isBlocking` 与同趟暴击仍须另观测，不能把这两个计数直接当成实际挡住 / 成功暴击次数。

#### AD-tap（2026-10-26 第 2 轮，Strafe 的每兵变体）

近身时 A / D 快速、不规则地交替（让自己难打中、扰乱对方瞄准）。`brain/control/Strafe`（PARALLEL band）里的一个模式，不是新技能；KeepRange、HitSelect 等 MAIN 技能申请 MOVE_PLANAR 时照旧压过它，视角仍归 AimModel。

- 谁会：`strafe.adTap.use` Bernoulli(0.28)（临时）。
- 什么时候做：不在模式里时每 tick 以 0.25 × `strafe.adTap.intensity`（Beta(3, 3)）× logistic((对手看起来的蓄力 − 0.7) / 0.1) 的概率进入（3.5 格外 × 0.2），在模式里每 tick 以 0.08 + 0.2 × (1 − 同一 logistic) 的概率退出：对手快能出手时多做、刚出过手时少做。对手蓄力是看得见的估计（`EnemyView.estCooldown`，按看到的挥手推算）。
- 换向间隔：LogNormal(每兵 median U(3, 6), 每兵 sigma U(0.3, 0.6))，取整截到 [2, 12] tick（`StrafeAdTapTest`：median 4、sigma 0.45 时均值 4.45、变异系数 0.46；人群里每兵平均间隔 q10 / 50 / 90 = 3.7 / 5.0 / 6.2）。普通侧移仍是 `strafe.reversalTicks` 8–20 tick 均匀。
- 按不按 W：`strafe.adTap.holdW` Bernoulli(0.5)：按 W 的兵走 W + A / W + D，疾跑不停；不按的纯 A / D 会停疾跑（原版机制，见上节）。
- GameTest `ac_ad_tap`（AC-AD-1）。

#### 潜行（SNEAK）用在哪（唯一汇总）

| 场合 | 谁按 | 为什么 | 代码 |
|---|---|---|---|
| 搭路 | 寻路第二阶段的搭路步骤 | 原版潜行不会走下边缘：朝目标格走到能看见脚下方块侧面再放方块 | `PathFollow`（BRIDGE 置 `sneak`）→ `Navigator.execute` |
| 垫高的起步 | 垫高前走到前一路点时 | 同上，防止走过头掉下去 | `Navigator.execute`（PILLAR） |
| 下高处 | 不按：Descend 显式申请 SNEAK = false | 要能走下边缘跳下去 | `Descend` |
| 空闲蹲 / 连蹲 | Idle 的 CROUCH 活动；对着队友 / 首领时更常（打招呼） | 习惯 | `Idle` |
| 打闹 | 被捶后反应选"对他连蹲" | 习惯 | `Idle` 社交层 |
| shift-tap | 疾跑击退后的重置做法之一 | 潜行姿态挡开始疾跑 | `SprintHit` 尾段 |

#### Retreat 与 WaitOut（修补用的两个技能）

| 技能 | 用途 | 门控 | 适合度（机制） | 结束 | `countsForNear` |
|---|---|---|---|---|---|
| `Retreat` | ESCAPE、HEAL 中的 `gap`（拉开距离再吃）、SKIRMISH 后撤 | 恒真 | 能否拉开：对手 hurtTime ≥ 5（正被击退），或对手未疾跑接近，或最近 5 tick 距离在增大；否则 0 | 距离 ≥ 目标距离 SUCCESS；20 tick 内距离没增加 FAILURE（进失败冷却，回落）`[X1]` | false |
| `WaitOut` | ENGAGE，对手举盾时 | 目标举盾 | 恒 1 | 对手放盾 SUCCESS；超过 40 tick FAILURE | false |

`WaitOut` 的时间线：保持在对手触及外 0.5 格（`Strafe` 控制器，`spacing.waitDistance`），不出手，等盾放下。作者"对手举盾 56 次只切斧 2 次"的意思是他等对手放盾，不是其余 54 次都砸锤，所以档案里写 `waitOut`，不能写 `maceSmash`（修 `[X8]`）。

拉开做法的可行性（v3 起是 `GapTechnique` 的子类：士兵珍珠、风弹珍珠 / 风弹长矛、鞘翅直飞、疾跑击退拉开 `gap:sprintKnockback`、步行后撤 `retreatGap`，回血下另有出一手开窗口 `HitGap`）：手段（道具在、冷却好、几何成立）之外，服务回血要有直接回血手段（`GapTechnique.healMeans`：金苹果两种之一、喷溅治疗药）；服务避险要「拉开之后有事可做」——有直接回血手段，或 8 格内有看得见、活着的自己人（快照 `host.mateNear`，同队 / 首领 / 所属玩家，有目标时也算）；两样都没有时避险没有可行做法，需要层落到交战（剑战设计 D1，AC-SWORD-D1）。需要的权重（lowHp / comboed / enemyNear）不动，只进可行性；正在做的照旧可行。不走 `GapTechnique` 的避险（脱网、虚空 / 致死下落、锤兵空中逃生 `escape:maceAir`）不受这一条影响。

### 4.8 `signature`：同一份技能定义用于录像检测

每个 `skills/<id>.json` 带 `signature` 块，`tools/style/detect.py` 按它在录像里找实例、抽参数、记录当时的可选集合 S（data）。所以"兵的 LungeSwap 同 tick 率"和"真人的同 tick 率"是同一个检测器量出来的。

```
Flashback .zip → tools/replay（已有）→ 逐 tick JSONL
  → detect.py（读 skills/*.json 的 signature）→ instances/<skill>.jsonl（玩家、tick、特征、S、本地 / 远端）
  → fit_tiers.py   每技能按玩家汇总 → 写回 tiers.<n>.params（附 n、source、status）
  → fit_styles.py  Luce MLE（Hunter MM）估 prefs + 分层收缩 → styles.json（保留 raw / n / parent / kappa）
```

口径：节奏按效果计时不按挥手；远端手持物按同 tick 包序判；本地（作者）精确到 tick，远端 ±2 tick，两者不混成一条分布（triple_swap §4、research §2.3）。

### 4.9 后话：`restock`（末影箱补给：本节是 10-25 的旧提案，「未实现」已过时，现行按代价在现成末影箱与自放箱之间选，见 `补给感知设计` §3、`ShulkerRestock`；潜影盒补给见 `design/wraith.md` §8）

来源：作者 2026-10-25「后话：AI 从末影箱拿东西，使用潜影盒，挖掘末影箱回收末影箱/黑曜石」。`对战技巧调研` §1.1 没有对应 id，暂定 `restock`。

已就位的前提：kit 有可选的末影箱段；NULL 军衔假人生成时自己的末影箱按生效中的军衔 kit 设（没设不动）；内置 kit 默认背包主区有 16 个末影箱（README「kit」节）。

**触发**：12 格内没有敌人（同吃饭），快捷栏某类补给（金苹果 / 末地石 / 珍珠 / 图腾 / 烟花）低于阈值，背包有末影箱，且自己末影箱里有这类物品。读自己的末影箱内容不算作弊：真人知道自己往末影箱放了什么。

**时间线**（全部经 BotInput 按键）：

1. 把末影箱拿到快捷栏：末影箱在背包主区时，E 开背包，用数字键交换（SWAP）换到快捷栏空格，关背包（关闭那一 tick 左键作废，InventoryScreen）。
2. 放置：准星对准脚边方块的面 RMB（触及 4.5）。放置点上方不能是实心方块，否则打不开（EnderChestBlock 在上方 isSolidBlock 时拒绝打开）。
3. 打开：准星对准末影箱 RMB，服务端打开 9×3 GenericContainerScreenHandler。`BotInput.clickSlot` 已接受当前打开的世界容器（潜影盒补给在用，InvOp `SHULKER_QUICK_MOVE`，见 `INPUT.md`「背包 / 容器点击」行）；末影箱走同一路径，服务端在 RMB 那一 tick 打开，点格子最早下一 tick。
4. 取物：Shift+左键（QUICK_MOVE，button 0）把一格移进背包，原版客户端允许；每 tick 点几格按档位的点击节奏（B1）。
5. 潜影盒：末影箱里可以放潜影盒（只有潜影盒放不进潜影盒）。取出 → 关界面 → 换到快捷栏 → 放置（开盖方向要有空间，否则打不开）→ RMB 打开 27 格界面 → Shift+左键取物 → 关 → 挖回。潜影盒硬度 2、没有 requiresTool，任何工具都掉；战利品表 `copy_components` 带走 container / custom_name，内容随物品走（1.21.11 `loot_table/blocks/shulker_box.json`，已在 jar 核对）。挖回后可放回末影箱（再走 2–4）或留在背包。
6. 回收末影箱：按住左键走原版破坏进度挖掉。1.21.11 `loot_table/blocks/ender_chest.json`（已在 jar 核对）：工具带精准采集 → 掉末影箱本身；否则掉 8 黑曜石（explosion_decay）。末影箱方块没有 requiresTool（Blocks 注册只有 strength 22.5 / 600），空手也掉，但慢。破坏时间 = 22.5 × 30 ÷ 挖掘速度 tick（按公式推算，未实测）：空手 675 tick（33.8 s），木镐 338，铁镐 113，钻石镐 84，下界合金镐 75，下界合金镐 + 效率 V（速度 9 + 26）约 20 tick（1 s）。末影箱内容按玩家存，挖掉方块不丢东西。现行改地形不挖带方块实体的方块（`McBlockGrid.breakable`），restock 只挖自己这次放下的那个坐标（记坐标白名单）。
7. 收尾：关界面，选回武器格。

**中断**：任一步有敌人进 12 格或挨打 → 关界面（光标上的物品按原版退回）、放弃，末影箱留在原地（之后路过再开或挖）。

**对 kit 的要求**：

- 背包有末影箱（默认已加 16 个）；kit 的末影箱段装补给，最好装成潜影盒（一格顶 27 格）。
- 快捷栏一把镐：下界合金 + 效率 V 一秒挖回；带精准采集收回末影箱本身，不带只得 8 黑曜石（水晶套可当底座）。NULL 军衔 kit 发放时已加镐（`NullKits.savedDefault`，`《阵营 kit》旧稿` §1.1）。
- `Kits.botWarnings` 加一条：末影箱段有内容但快捷栏没镐 → "补给后收不回末影箱"。

**耗时估计**（未实测）：放 1 + 开 1–2 + 取 n 次点击 + 关 1 + 挖约 20 tick（合金镐效率 V）；每用一个潜影盒再加约 10 tick。

### 4.10 捡东西 `pickupNeeded`（补给需要；M5-S 起挂补给，AC-M5S-5）

地上有缺的东西 = 情境 `wantedItemNearby`（`situations.json`，谓词 `PickupRequests.Params.wantedNearby`），是补给需要的前提之一、+0.4（现值，以 `needs.json` `weights.wantedItemNearby` 为准；M5-S 初稿写 +0.6）；塞不塞得下、走不走得到、有没有失败过是手段，归 `PickupNeeded.feasible`。缺 = 视距 `sight`（12 格，水平）内有看得见的掉落物，其种类在背包里少于 `want`（`skills/pickupNeeded.json`），且有用得上它的东西（`requires`）。

**执行命令或在打时方块按低水位算**（作者 11-12 裁定「执行跟随 / 归队类命令、方块还够用的兵不去捡方块；闲着或快用完时再捡」，AC-PICKUP-COMMANDED-1）：

- 忙 = 命令层这一 tick 要走（情境 `commandMove`，即 `CommandLayer.Order.move`：跟随 / 驻扎站格 / 巡逻 / 自由活动 / 去某处的 FOLLOW 段离阵位够远，或需要层开的那一段归队 REGROUP 在走），或有交战目标（情境 `hasTarget`）。需要层只分得出这两项：执行命令的前提是 `commandMove` 或 `leaderLeftWorld`，后者时补给本就被 `need_transitions` 的 `returnDefending` 拒（fix-B3）。
- 忙的时候，方块（种类 `BLOCKS`）要少于 `blocksLowWater`（`pickupNeeded.json`，缺省 16，设计者代定）才算缺；≥ 16 时地上的方块不让补给成立。不忙（需要是闲置：没有要走的命令、没在打）照旧少于 `want`（64）就算缺。
- 一趟只出一次门：上一 tick 的需要已经是补给（这一趟出了门，`Snapshot.need` 在需要层求标签时还是上一 tick 的值）时方块照 `want` 补满，地上视距内缺的捡完或到 64 这一趟结束、回到命令；回到命令后要再降到 16 以下才再出门。所以低于 16 出门的兵一趟补到 64（或捡光视距内的），之后要再放掉约 48 块才会再去。闲着时出门、途中命令开始走的，这一趟同样做完再回命令（一趟，有界：视距内缺的捡完为止）。
- 只管方块。食物、珍珠、烟花照原规则（少于 `want` 就算缺）：11-12 追查（nav_backoff §7）指向的只有方块；食物 / 烟花有没有同样的来回切换没有数据，不改。
- 规则只写在一处：情境谓词 `PickupRequests.Params.wantedNearby(s, busy)`（`Situations` 函数表的 `wantedItemNearby` 一行给 busy = `commandMove ∨ hasTarget`）。挑哪一件（`PickupNeeded.choose`，可行性）与背包满时丢哪一组（`PickupRequests.Params.dropFor`，不丢自己缺的）仍按 `want`：出了门就照 want 挑，丢物照旧不丢少于 64 的方块。

来源：`寻路退避策略` §7（另一分支）的追查：100 兵跟随高处首领，31 名兵在跟随垫柱与捡脚边方块之间来回换，600 tick 里 COMMAND → SUPPLY 200 次、回来 136 + 50 次，每次换走丢掉垫柱路（EDIT_PATH）、回来整条重搜。

---

## 5. 仲裁器与通道优先级

### 5.1 通道

| 通道 | 内容 | §7.1b 分组 | 未申请时 |
|---|---|---|---|
| `MOVE_PLANAR` | WASD（各 ∈ {−1, 0, 1}） | 移动 | 不按 |
| `JUMP` | 空格 | 移动 | 不按 |
| `SPRINT` | 疾跑键 | 移动 | 不按（疾跑是否保持按 BotInput 现行客户端规则） |
| `SNEAK` | Shift | 移动 | 不按 |
| `LOOK` | 目标方向（再经 AimModel） | 视角 | 保持当前朝向 |
| `HOTBAR` | 选格 0–8、F | 物品栏 | 不动 |
| `MOUSE_L` | 左键（单击 / 按住挖掘） | 鼠标键 | 不按 |
| `MOUSE_R` | 右键（按下 / 按住 / 松开） | 鼠标键 | 松开 |

移动拆成四个通道：现行代码侧移（WASD）时同时为暴击起跳（空格）、W-tap 时写 W + 疾跑，合成一个通道会互相顶掉（utility 的结构性错误 `[U1]`）。按住右键的技能（举盾、吃）必须每 tick 重新申请 `HOLD`。

`MOUSE_L` 的值除 `Button` 外还有 `Flick(at)`（1b，KbDisplacement）：左键一下，准星按"朝向 at"判定，服务端结算仍用上一 tick 末的朝向（§4.7 KbDisplacement）。

"未申请时"的默认值对应现有 `BotInput` 的字段级语义：`release(p)`（`BotInput.release`）是每兵实例方法，每 tick 把 `forward`、`strafe`、`jump`、`sneak`、`sprint`、`look`、`select = -1`、`swap` 清零，`slotLock` 减 1，并刷新 `stamp`；它**不清**动作队列 `actions`。所以 MOVE_PLANAR / JUMP / SPRINT / SNEAK / LOOK / HOTBAR 未申请即"不按 / 不动"；MOUSE_L / MOUSE_R 是 `act()` 入队的一次性动作，未申请即不入队，持续按住右键由 `InputWriter` 每 tick 入队一个 use 动作实现（与现行举盾 / 进食写法一致）。

### 5.2 band

| band | 值 | 谁 |
|---|---|---|
| `REFLEX` | 100 | `TotemSwap`（选格 + F 一捆，配合现行 `slotLock`）、`ShieldReact`（对手出斧时放盾）、`JumpReset`（只写 JUMP）、`EquipmentNormalizer` 的紧急不变量（5 tick 内落地而胸甲槽是鞘翅、副手为空） |
| `ESCAPE` | 90 | ESCAPE 情境的主技能及其清理 |
| `COMMAND` | 70 | 命令执行技能（`Recall` 的移动等；C7 起无目标时的跟随 / 归队、游击后撤窗口由 `legacyCommand` 发，§6.7） |
| `MAIN` | 50 | 其他情境的主技能及其清理 |
| `PARALLEL` | 30 | `Strafe`、`ShieldUse` 的常态举盾（对手 3 格内且其挥手冷却将满时升为 REFLEX，见下） |
| `BASELINE` | 10 | `AimTrack`、`EquipmentNormalizer` 的常规不变量、`Wander` |

- 同 band 内按 `subPriority`，再按固定注册顺序（可复现）。
- 对手正举着盾（看得见举盾动画 `raising`）时 `ShieldUse` 不为它举（0.9.3 F5a，盾斧对抗设计）：举着盾的它打不了我，两人对举谁都不出手是 NULL 对打僵持的来源之一；它放下盾、或推算冷却将满（上一条的 REFLEX 条件）时照旧，已升 REFLEX 的盾照旧按满 SHIELD_DELAY。
- ESCAPE 情境不挂 `ShieldUse` 并行，且逃逸技能 band 高于举盾，所以不会出现"举着盾扔不出珍珠"（修 `[D2]`）。
- 自保优先于命令（REALISM §7.1a："自保类（图腾、举盾）优先级高于命令层的移动约束"）：`ShieldUse` 在"对手 3 格内、看得见、`estCooldown` ∈ [0.9, 1)"（挥手冷却将满）时以 REFLEX 申请 MOUSE_R，盖过出手技能的 lookahead（§5.5），其余时候在 PARALLEL。`estCooldown` = 1 是对手冷却早已满着（一直没挥手），不算"将满"：否则一个不出手的目标会让兵一直举盾、永远不出手（C5 审计修正时定，AI 助手代定）。命令执行技能只在真正需要的那一 tick 申请 MOUSE_R / HOTBAR（§6.7），不连续占用，所以命令期间举盾照常可用。

### 5.3 分配算法（捆贪心）

```
intents = 本 tick 所有 Intent（每个 Intent 是一捆；单通道申请是一个通道的捆）
sort intents by (band desc, subPriority desc, regOrder asc)
taken = ∅
for it in intents:
    if it.channels ∩ taken == ∅: grant(it); taken ∪= it.channels
    else: it.owner.denied(it)                       整捆不生效，步骤不前进
```

一遍完成，O(n log n)，n 通常 < 20。每捆要么全拿要么全不拿，不存在 tree 原写法"先逐通道选、再删输家重算"导致另一捆只赢一半的问题（修 `[T5]`）。不需要租约（utility 的 `leaseTicks` 有释放问题 `[U4]`，本稿不采用）。

一个技能在同一 tick 有互不相关的通道申请时（例如 `Eat` 按住右键 + `EatMove` 的移动），拆成两个 Intent 分别分配；只有"必须同 tick 一起生效"的才放进一捆。

### 5.4 被拒绝时

被拒的技能步骤不前进，下一 tick 重新申请。连续被拒超过 `maxDenied`（3 tick）→ FAILURE。例：LungeSwap 的 L 步那一 tick 恰好图腾触发、`TotemSwap` 拿走 HOTBAR，LungeSwap 整捆不生效（不会出现"拿着图腾格按左键"），下一 tick 重试。

### 5.5 盾 / 攻的原版耦合（lookahead）

原版：本 tick 开头在用物品时客户端丢弃左右键（REALISM §3）。所以举盾和出手必须错开，规则在仲裁器里，技能之间不互读状态：

| 情况 | 规则 |
|---|---|
| 时间线的下一个攻击步是确定时刻（`at` 步，或 `waitUntil` 且 `eta` 来自自身确定性时钟：攻击冷却、无外力下的自身下落） | `SkillRun.plannedAttackTick()` 返回 T；仲裁器在 T−1 发 `MOUSE_R = RELEASE`（band 同该技能），T−5 到 T 拒绝新的举盾申请（盾 blockDelay 5 tick，现行 `SHIELD_DELAY`） |
| 攻击步的时刻依赖对手状态（`eta` 为空） | builder 自动在攻击步前插入一个子步：条件成立的 tick 先松右键，下一 tick 再出手。代价 1 tick |
| 出手之后那一 tick（0.7.7，4q） | 计划在 T 出手、T+1 计划已撤：T+1 仍按 T 的出手方拒绝新的举盾。出手回报 T+2 才到，KeepRange 等"出手后"技能从 T+2 起才申请；空着的 T+1 让 ShieldUse 举一 tick、T+2 被 KeepRange 的松右键压下，就是作者看到的点按右键 |
| 高优先级刚松右键（0.7.7，4q） | 某技能显式申请 `MOUSE_R = RELEASE` 并分到后，SHIELD_DELAY（5）tick 内拒绝比它优先级低的新举盾（同一技能与更高优先级不受限，REFLEX 自保照举）。例：疾跑一击尾段为续疾跑松盾（用物品挡开始疾跑），下一 tick ShieldUse 又举，等于松一下按一下；举不满 5 tick 的盾不挡任何攻击，这样的举只是噪声。同理 `ShieldUse` 因对手冷却将满升 REFLEX 举起后，REFLEX 至少保持 5 tick，不在对手冷却推算过 1.0 的下一 tick 就降回常态、被出手技能松掉 |
| 出手那一 tick 仍在用物品（估计失误、被打断） | `ActionReport.attack = DROPPED_USING`，攻击步 `post` 失败，重试 1 次（此时已松右键），再失败 FAILURE；时间线不会"以为已出手"而错位（修 `[D1]`） |

现行 `guard()` 的 `eta ≤ 1` 放盾、`eta > SHIELD_DELAY` 才举盾两条规则，用的正是冷却时钟这一确定性 eta，所以 legacy 档案下行为不变。

### 5.6 `EquipmentNormalizer`

常驻技能，维持三条不变量（修 `[X3]`）：

| 不变量 | 常规 band | 紧急条件 → REFLEX |
|---|---|---|
| 非滑翔状态下胸甲槽是胸甲（鞘翅只在 ElytraDive 运行中允许） | BASELINE | 预测 5 tick 内落地 |
| ENGAGE / APPROACH 时主手是本情境主武器（习惯 `mainWeapon`，按 kit） | BASELINE | — |
| 副手是图腾或盾 | BASELINE | 副手为空 |

在快捷栏右键互换鞘翅 / 胸甲是原版行为，`EquipmentNormalizer` 只用选格 + 右键 / F，不用 `equipStack`。

副手 home 的选法 12-16 起见 `utility_unify_1211.md`「副手」节（UESC1216：盾 / 图腾都在时按效用选，`offhand.default` 是使用代价）；下面是换上去的做法。副手一条现行做法（2026-10-25）：副手不是 home（士兵盾，将军远程时烟花，重锤手 / 指挥官图腾）就从快捷栏选格 + F 换上，反应时间与 `TotemSwap` 共用；副手空着（图腾刚用掉、盾坏了）而快捷栏没有 home 时，有图腾就拿图腾垫上。`TotemSwap` + `EquipmentNormalizer` 也挂在重锤手 / 指挥官的新宿主与 legacy 对照宿主上（`MACE.md` §10）：此前它们图腾用掉后副手一直空着（录像：`_slicee` 空了 3,653 tick 后摔死）。旧 `MaceFighter` 没有这段，所以重锤手的换副手在影子比对里记成差异。

**护甲补位（11-07，玩家群「很多 null 的包里有刚刚打死 bot 的装备，但是装备爆了也不会换上」）**：四格护甲（头 / 胸 / 腿 / 脚）里有空着的、背包 36 格里有能穿进那一格的护甲，就开背包穿上。真人护甲爆了会从背包换一件；改前没有任何一条路径做这件事（上表三条不变量只管副手、主手、胸甲 / 鞘翅互换；Loadout 只排快捷栏、护甲归杂项不动；装备「盔甲脱」设回「穿」后才由补位穿；Kits.apply 只在领 kit 时整套写）。
- **只补空格**：护甲爆掉（原版损坏后格子变空）= 空格；不拿背包里更好的换下身上没坏的那件，耐久低也不提前换（MendRepair 的经验修补只修已穿的，不涉及换件）。穿着鞘翅（kit 设计、地面穿鞘翅习惯、滑翔中）胸甲格不空，不补、不动，鞘翅 / 胸甲互换仍归上表与 `GroundElytraPreference` / `Descend`。
- **不补的空格**：本兵编队的装备是「盔甲脱」时四格都不补（姿态「装备」行，作者 11-07 发版后：脱甲是编队状态，脱了就一直脱着，打完仗也不穿回去，直到编队设回「穿」；`ArmorProbe.open`，取代 0.8.9 的 `doffed`）；装备托管中（投送隐匿，`EquipmentEscrow`）不补。
- **装备「空手」**：没开打（没有要打的目标）时副手 / 图腾一条、主武器一条不变量都让路（`EquipmentNormalizer`、`TotemSwap`，`Snapshot.handsStowed`），两只手由姿态车道收进背包（图腾也收，作者「不留」）；开打时不变量照常——拔武器、图腾回副手。
- **挑哪件**（`brain/control/ArmorPick`）：候选 = 有 equippable、槽位是这一格、护甲值 > 0（南瓜 / 头颅 / 鞘翅不算）、不带绑定诅咒（穿上脱不下，胸甲格还会挡住换鞘翅）。按 护甲值 → 盔甲韧性（两者合起来 = 材质档）→ 保护附魔等级 → 剩余耐久 比，全相同取格号小的；快捷栏里的也算。一次一件，先后 胸 → 腿 → 头 → 脚。宿主事实 `brain/mech/ArmorProbe` → `Snapshot.wear`，没有空格要补时不扫背包。
- **怎么穿**：归背包整理技能 `Loadout`（同一套开背包的安全门与节奏），排在整理快捷栏之前、应急拿武器之后。事务 = 仪态盔甲「穿」同一笔：拿起来源 → 点护甲格（界面格 5–8）→ 点回来源（格原来空着，最后一下不点），按每兵 `inv.stepGap`（档 `armorSwap`）节奏，带来源格复核（R6-9）。安全门照整理：在地上、不在用物品、不滑翔、没开界面、没有别的背包事务、6 格内没有看得见的目标、8 格内没有别的敌人、没在挨连击；做到一半挨打 / 敌人进 4 格 / 超时 → 关背包放弃，退避 40 tick 后安全再来。与整理的两处不同（AI 助手代定，11-07）：不等 `Loadout.moving`（跟着首领走也穿：缺一件甲比停几 tick 要紧，事务档 3 一 tick 做完）、需要是避险（AVOID，跑路中）时不穿；"穿着鞘翅不整理"那一条不挡补位（只补别的空格）。
- **捡来的护甲不会被整理丢掉**：快捷栏整理把护甲当杂项（OTHER 松放，`LoadoutPlan`）原地不动、不收回背包；背包满时捡东西丢的是价值最低且低于要捡那件的一组（`pickupNeeded.json` values：ARMOR 85，捡的东西最高 PEARL 65），护甲不会被丢；装备脱甲腾位置、补给盒取图腾 / 金苹果（100 / 90）背包满时也按同一张表丢最便宜的一组，护甲只在背包里其余不缺的东西全都 ≥ 85 时才轮到。所以不加例外条款。

图腾进副手的顺序是"选格 → 下一 tick F"，两步分在两个 tick（不在同一 tick 从快捷栏直接换进副手，REALISM §2）。致命一击落在这两步之间时，图腾在主手里触发——原版 `tryUseDeathProtector` 两只手都查，这是合法结果，可以解释录像里"图腾从没出现在副手就触发了"（开发服未复现到具体那几次）。

---

### 5.7 输入层的后果检查（end_campaign §2.0）

仲裁后、键写进 travel 之前，所有技能的移动键都过 `MoveGuard`（细节与数值见 INPUT.md「后果检查」）。技能这边只有一件事：**本来就要离地的移动键带上计划**（`Intent.plan(MoveGuard.Plan)`）——

| 谁 | 计划 |
|---|---|
| 下高处 `Descend` 走下出口（`Drop`） | 落点 = 出口格中心、探针给的落点高度；探针没给落点高度时记飞行段 `descend.<做法>:noLand` |
| 寻路 走下去 / 跳坑（`Navigator`，`d.down` / `d.leap`） | 落点 = 下一个路点 |
| Engage 里的空中技能（`EngageSlot` 运行中的风弹 / 珍珠拉升、鞘翅、风弹长矛） | 起跳那一捆与离地之后：飞行段（状态名）；突进矛追击是地面走位，照常查 |
| 风弹珍珠逃生起跳（`WindPearlEscape`） | 飞行段 |

没带计划的离地按普通移动查：推演落点不安全就去掉键，被拦会记在 `why` 里（"缺计划"计数 = 寻路放行了 > maxFall 的落差却没给落点）。鞘翅入口另有一步"能不能用"：俯冲终点（看到的目标位置）脚下 64 格内没有可站面就不选鞘翅起飞、滑翔顺路锤砸、砸后再俯冲（`ElytraFlight.diveLands`，`MaceView.targetGroundY`）。

## 6. 情境层与命令层

### 6.1 分类顺序（带滞回）

```
lowE = 滞回(hp,     retreatHp.enter, retreatHp.exit)   hp = health + absorption
lowH = 滞回(health, healAt.enter,    healAt.exit)      health 不含吸收
无目标：(lowE ∨ lowH) ∧ 快捷栏有回血物 → HEAL，否则 → IDLE
(lowE ∨ hitsInRow ≥ habit.escapeExtraTrigger.hitsInRow) ∧ near   → ESCAPE
(lowE ∨ lowH) ∧ 快捷栏有回血物                   → HEAL
否则按距离段（滞回）：melee → ENGAGE；mid → APPROACH；far → CHASE
```

- **C6 定稿的两处细化**：
  - **回血线比的是 health，不含吸收**。依据：录像里没有吸收值（replay_2026-10-25 §"拿不到的"），作者的 `healAt`（锤套 13.1 等）量的是开吃时的血量；现行 `Survival.heal` 也只看 `getHealth()`。按 health + absorption 比的话，吃一个金苹果多出的 4 点吸收会让兵提前 4 点退出 HEAL，和数据口径对不上。逃逸线 `retreatHp` 还没有数据，保持 health + absorption。
  - **没有目标也回血**：打完残血时照样吃（现行 `heal()` 在没有敌人时直接开吃），所以"无目标"不再先于 HEAL。ESCAPE 仍要求有目标。
- 分类在 `Brain` 里每 tick 跑一次（§2.1 c），结果写进快照（`Snapshot.situation`、`hpLow`），技能读快照，不各自分类。

- **HEAL 用自己的进入线 `healAt`**，与逃逸线 `retreatHp` 分开（修 `[T4]`、`[U6]`）。作者测得的 `healAt`（锤套 13.1、斧套 19.2）因此生效，不再是只在 hp ≤ 8 时才可能触发的死字段。legacy 档案 `healAt = retreatHp = 8 / 14`，复现现行 `Survival.heal`。
- **距离段**：

  | 段 | 进入 | 退出 | 依据 |
  |---|---|---|---|
  | melee | ≤ `kitReach` + 0.5 | > `kitReach` + 1.5 | `kitReach` = kit 中最长近战武器触及，分配时固定，不随当前手持物变化 `[T2]` |
  | mid | ≤ 20 | > 22 | style_profiles §1 接近阶段口径 4.5–20 格 |
  | far | 其余 | — | — |

  按当前手持物算触及时，LungeSwap 切矛 → 判成 melee → ENGAGE 切回剑 → 回到 mid，兵会在两个情境之间来回切（`[T2]`）。
- **被连击进 ESCAPE**：B1 的"被连 4 下扔珍珠"。`hitsInRow` 定义见 §3.1；这条入口同样要求 `near`，所以没有逃逸手段的兵不受影响。离开条件：`hitsInRow` 清零且 `lowE` 不成立。
- **`hpBand` 桶**：`hpBand = lowH ? low : high`，即用 HEAL 的滞回线 `healAt`。正常分类里"lowH 但没有回血物"进入的 ENGAGE，与 ESCAPE / HEAL 回落到的 ENGAGE，查的是同一个桶 `hpBand = low`。

### 6.2 "近"的定义

§7.1a："敌人近 = 任一逃逸技能的有效距离内"。实现：

```
near ⇔ ∃ s ∈ ESCAPE 候选：s.countsForNear()
                         ∧ 背包有其物品 ∧ 该档支持此 ESCAPE 做法（含档 0 基础动作）     （不看冷却）[X2]
                         ∧ dist ≤ s.escapeRange.hi（进入）/ ≤ hi + 1.5（退出）  [X2]
```

- 不看冷却：只有珍珠的兵扔出珍珠后，冷却 20 tick 期间"近"仍成立，情境不翻转；冷却只在选择器里起作用（门控为假 → 本情境暂时无候选 → lowFallback）。否则情境每 20 tick 翻一次，每次都可能打断进食或白白换格（`[X2]`）。
- 各逃逸用途的有效距离上界（AI 助手代定，写在各技能 JSON 的 `range.ESCAPE`）：`lungeSwap` 6、`pearlThrow` 12、`windJump` 6、`pearlWindBoost` 8、`webPlace` 4、`windChargeShot` 4。
- `Retreat`、`WaitOut` 不计入（修 `[X1]`）：否则 `Retreat` 门控恒真，"近"恒成立，档 1、没有珍珠的兵会一直面朝敌人按 S 后退、比对手疾跑慢、既不吃也不打直到死。
- 推论：没有任何真逃逸手段的兵（珍珠档 0、没有风弹 / 长矛），"近"永远不成立，残血时直接进 HEAL；HEAL 里没空档就回落 ENGAGE。这正是现行 `Survival.heal` 返回 false 后交给近战的行为。

### 6.3 lowFallback：情境内候选全空时

> 下表是需要层之前的情境模型回落顺序，保留为历史。现行（IDLE1210）：躲避或回血被需要层判可行、却抽不出主技能，且兵站在地上、手里没在用东西，持续 20 tick（`Brain.NO_PRIMARY`）后回报不可行；需要层对这一种不可行不再要求切换余量与承诺加分，按各需要的效用重选（`Brain.select`、`NeedLayer`）。

| 情境 | 回落顺序 | 说明 |
|---|---|---|
| ESCAPE | → HEAL 候选 → ENGAGE（桶 `hpBand = low`） | 逃逸物品都在冷却、或适合度全为 0 |
| HEAL | → ENGAGE（桶 `hpBand = low`） | 两步，不按权重抽（B1"回血先拉开到 12 格"）：dist < `heal.gapDistance` 时只有 `retreat:gap` 有适合度（目标距离 = `gapDistance`）；达到后 `eat:heal` 适合度 = 1。`Retreat:gap` 拉不开（FAILURE）时，`eat:heal` 退回现行 `gap()` 判据（无敌人 / 敌人 6 格外 / 3.5 格外且对手 hurtTime ≥ 5）；仍不满足则回落。`eat:heal` 另要求不在滑翔。legacy `gapDistance = 0`：第一步直接跳过，等于现行行为。C6 现状：`Retreat` 是 S2 的技能，还没有，所以 `eat:heal` 只按 `gap()`；回落 ENGAGE = legacy 近战段当 tick 照常跑 |
| ENGAGE / APPROACH / CHASE | → `PlainHit` / `ArcApproach` / `Pursue` | 这三个是基线技能，门控恒真（PlainHit 需手持任意物） |

- 情境标签不变，只是本次选择从回落情境的候选里抽；因此分类不抖动。
- 回落运行中的技能在下一个可打断的步骤边界检查：原情境的候选集合重新非空（例如珍珠冷却结束）时让出（决策点 E3，§6.5）。
- §7.1a 的树没写"残血、敌人近、没有可用逃逸"时怎么办；这张表是补充，属于结构，列入 §13-5 待确认。

### 6.4 选择器

> 已由 docs/design/param_layers.md 取代（待作者批后生效）

对当前情境（或回落情境）的每个候选 (skill, purpose)：

```
g_i  = skill.ready(ctx) ∧ 不在 failCooldown                    ∈ {0, 1}
s_i  = skill.suitability(ctx)                                  ∈ [0, 1]，只含机制因素
w_i  = prefs[情境][桶解析结果][skill:purpose]                    习惯；缺键 = 0
w_i *= f(关键原子档)，f = {0: 0.5, 1: 1, 2: 1.8, 3: 3}         熟练度系数（ROADMAP §7 第 6a 条，10-27）
w_i *= combo 加成（前一技能 SUCCESS 且在窗口内：1 + combo.use）
w_i *= 承诺加成（仅在 E2 情境切换时：正在运行且可让出的技能也在新候选里 → 1 + c）[T6]
剔除：g_i = 0，或 s_i < cutFrac × max_j(g_j · s_j)              只按适合度，权重不参与剔除 [T1][U2]
抽签：P(i) = w_i / Σ_j w_j                                      在剩下的候选里归一 = §7.1a 重新归一
```

- **剔除只看适合度**（data 异议 1）：按总分剔除时，作者的 axeBreak 0.036 < 0.1 × 0.964 会被确定性删掉，"会但不爱用"在兵身上变成"从不用"，违反 §7.1b"使用倾向接近 0 ≠ 档 0"。`cutFrac` 默认 0.25（Dill 的剔除比例，AI 助手代定），作用于机制适合度，含义是"明显不合适的不考虑"。
- **适合度只做过滤，不乘进抽签概率**：这样运行时的选择规则和录像拟合时的规则同形（可选集合 = 门控 ∧ 未被剔除，Luce 只估 w），权重不会把适合度算两次（research 异议 3）。这是对 §7.1a"情境适合度 × 档案偏好权重"的一种解释，见 §13-4。
- **承诺加成只在情境切换时生效**：本稿只在决策点抽签，平时正在运行的技能不参与重抽，所以 tree 原写法的"每次抽签给正在运行的技能加分"永远用不上（`[T6]`）。改为：情境切换（例如 APPROACH → ENGAGE）时，正在运行且可让出的技能如果也是新情境的候选，乘 1 + c（默认 0.3，AI 助手代定），避免刚起手的 LungeSwap 因为跨过距离线被换掉。
- **权重为 0 但所有候选都为 0**：当作均匀分布在剩下的候选里抽（档案没写这个情境 = 没有偏好）。
- **嵌套重新归一**：`prefs` 可声明 `groups`（例如珍珠和风弹同属"抢高"组），`renorm: nested` 时先在组内归一、组份额不变；默认 `flat`，即 §7.1a 现行规则。见 §13-6。
- **熟练度系数**（2026-10-27 作者「士兵应该习惯用最熟练的」，ROADMAP §7 第 6a 条）：MainSlot 与 Engage 决策点 `EngageSlot`（原 MaceSlot）把偏好权重乘 f(候选关键原子在这名兵身上的档)，多个关键原子取系数平均；C5 的跳劈 / 疾跑 / 普通出手没有每兵档，按 `tier.base`，所以它们之间的比例不变（AC-C5 的跳劈 : 疾跑节奏不受影响），只有高于 / 低于底子档的 1b 技巧被偏向 / 冷落。实现 `brain/skill/Proficiency`，单元测试 `MainSlot1bTest.proficiencyShiftsShareTowardHighestTierTechnique`；只测"频率跟权重"的旧测试把系数关成 1。
- 每次抽签写一条 `UtilityTrace`（候选、g、s、w、选中项），用于 §12 的权重反推测试。
- **Engage 决策点**（一套大脑 S4，design/one_brain.md §3）：有锤的单位，空战入口（鞘翅、风弹跳、珍珠风弹、矛突进、风弹长矛）与地面近战组（本节 MainSlot 的九个近战候选，手上是锤就用锤打）是同一个决策点（`EngageSlot`，S5 由 MaceSlot 改名）的候选，选法照 param_layers §4.1 三步；近了时组权重 `engage.air`（空战组）/ 1 − `engage.air`（地面组）。地面组选中后的每一击仍由 MainSlot 按本节抽；锤兵单独的地面平砍 `GroundMace` 删除。逃生两项归逃生决策 `EscapeSlot`（与士兵的残血珍珠拉开同一个挂载，按物品过滤）。没锤的单位空战组全被滤掉，Engage 就是 MainSlot。S5 起有锤与没锤的单位挂同一个 MainSlot 实例；地面组 / 直接追击时的接近、绕位、游击后撤是士兵近战段那一份（`BotUnit.melee`），锤兵原来的 `Pursue` 走位删除。

### 6.5 决策点（只在这些时刻抽签）

| 编号 | 时刻 |
|---|---|
| E1 | 主技能 SUCCESS / FAILURE / 被中止后清理完毕 |
| E2 | 情境切换，且主技能当前步允许让出（I2 / I3） |
| E3 | 运行的是回落技能，到达可让出的步骤边界，且原情境候选集合重新非空 |
| E4 | 命令改变 |
| E5 | 机会候选（`Skill.opportunistic()`，1b：pCrit；sword_092 D2：tradeHit，排在 pCrit 之前问）由"门控假或适合度 0"变为"门控真且适合度 > 0"的那一 tick，当前技能可让出（ANY）且本次还没交出手捆：在 {当前技能, 机会候选} 之间按权重抽一次，抽中机会候选就换（当前运行作废，不进失败冷却）。按边沿触发，一次机会只抽一次；没有运行中的技能时，分母换成其余可用候选的权重和。机会候选**只**经 E5 抽，平时的决策点（E1–E4）不把它放进候选（round 2 前它在 E5 落选后还能在同一 tick 的普通抽签里再中一次，0.5 对 1 的权重实际被选中 55.6% 而不是 33.3%） |

不每 tick 抽签：每 tick 抽时，"60% 暴击"变成每 tick 掷骰，会出现跳到一半改主意；现行 `critPlan` 也是每次出手后才重抽，语义相同。

### 6.6 打断规则

| 类 | 触发 | 处理 | 现行代码对应 |
|---|---|---|---|
| I1 抢占 | 更高 band 的捆占了同一通道 | 整捆不生效，步骤不前进；连续 > 3 tick → FAILURE | `slotLock` |
| I2 步骤可打断性 | 情境改变或选择器想换技能 | `NEVER`：只让 REFLEX 抢，情境切换等到本步结束；`AT_STEP_END`：本步结束后让出；`ANY`：立即让出 | `stunPending`；`MaceFighter` 不在 GROUND 不吃 |
| I3 情境切换 | 新情境 ≠ 技能开始时的情境 | `onSituationChange` → CONTINUE / YIELD（默认 YIELD） | 金苹果吃完 / 食物 3.5 格内放下 |
| I4 前置 / 后置失效 | `require` / `post` 不满足；物品耗尽或损坏；目标丢失或换人 | 按步骤的处理，默认 FAILURE；目标丢失或换人是中止（运行 `onAbort`，不进失败冷却：失败属于原目标，不属于技能），参数、计数、抽好的 k 一起作废 | `critWait > 12` 放弃 |
| I5 事件 | `EventLatch` 释放：被打、图腾触发、己方盾被破、对手举盾 | 只改变快照，后果由 I1–I4 处理 | `Survival.observe` |
| I6 清理 | 任何中止 | 运行 `onAbort`；之后 `EquipmentNormalizer` 兜底 | 无（新增） |

REALISM §7.1b："每个 tick 情境层都可以打断连招（血量掉到逃逸线、目标消失），打断后从当前状态重新选"。因此 ElytraDive、WindJump、MaceSmash 的空中步骤一律标 `AT_STEP_END`，并规定每个空中步骤 ≤ 3 tick（长动作如滑翔切成多个 3 tick 步），情境切换最迟 3 tick 内生效。目标消失或换人走 I4：立即中止并运行 `onAbort`，不进失败冷却；MainSlot 在一处（`cancel`）把运行、待确认的出手、待定的触发标签和机会边沿一起清掉，旧目标上没执行的出手不会在新目标的出手执行时计数（否则对旧目标耗尽的跳劈会让新目标一上来就抽不到跳劈）。只是离开触及（目标还是同一个）时主技能暂停保留（旧 `critPlan` 写法）；例外是声明 `continuesOutsideReach()` 的技能（1b：hitBait 要退到触及外点空），目标看得见、旧近战段在跑且不在游击后撤时照常 tick。它的移动和出手捆都用 subPriority 1：触及外旧接近段每 tick 写走路和选格（MAIN、0，挂载在前），同 subPriority 时会把出手捆整捆挤掉（1b 首轮开发服的诱刀点空 71 次全部这样丢掉）。pCrit 同理（被打飞到触及外时出手）。中止后的装备由 `onAbort`（换回胸甲）和 `EquipmentNormalizer`（落地前 5 tick 以 REFLEX 兜底）保证，不会"整场穿着鞘翅打"（修 `[X3]`）。唯一的 `NEVER` 是 StunSlam 的斧步和切锤步（各 1 tick，原子性来自原版冷却，不是策略选择）。

### 6.7 命令层

| 命令 | 发出者 | 占用通道 | 约束 | 执行技能 |
|---|---|---|---|---|
| `Recall` | 首领 / 面板 | MOVE_PLANAR、SPRINT | 允许情境 {ESCAPE, HEAL}；屏蔽 CHASE | `Recall` 寻路回地狱门 |
| `TntBreach(pos)` | 首领 | MOVE_PLANAR 持续；HOTBAR、MOUSE_R 只在放置 / 点火那一 tick 申请 | 允许 {ESCAPE}；举盾照常（§5.2） | `TntBreach` |
| `Hold` | `StrikeJob` / `NullStrike` 待命（`DEPLOY_TAG`） | 全部通道（REFLEX 除外） | 屏蔽全部情境；不按键 | — |
| `Formation(kind)` | `NullArmy.formation` | 无目标时 MOVE_PLANAR；**有目标时不占通道**，只给 `ArcApproach` 一个接近点 `[U3]` | — | `HoldFormation` / 接近点 |
| `Hunt(uuid)` | `hunt` | 无 | 限定目标 | — |
| `Skirmish` | `Formation.SKIRMISH` | 无 | 出手后注入一次 `Retreat`（15–29 tick，现行 `15 + RNG.nextInt(15)`），并在后撤窗口内屏蔽 APPROACH `[T3]` | — |
| `TerrainPolicy(allow)` | `LeaderArmy.terrainAllowed` | 无 | 关时 `Pursue` 不搭柱 / 搭桥 / 挖隧道（它们是 `Pursue` 的内部手段，不是独立候选）；开时由习惯 `terrain.willingness` 决定 `Pursue` 多早动用地形 | — |

- 命令层只做四件事：占通道、限定目标、屏蔽情境、临时覆盖习惯字段。不含战斗逻辑。
- 自保：ESCAPE band（90）和 REFLEX（100）高于 COMMAND（70），所以逃逸和图腾能压过命令的移动约束（§7.1a）。
- `[T3]` 的另一半：`ElytraDive` 适合度要求 `dist > 12 ∨ dy > 5`（现行 `MaceFighter.tickGround` 的俯冲条件），`PearlWindBoost` 要求 `dist > 8`（AI 助手代定）。所以 hit-and-run 后撤到 5 格时，作者型兵不会以 0.87 的权重原地起飞。

#### C7 落地（2026-10-26）

`Recall`、`TntBreach`、`TerrainPolicy` 不在 C7 内（`TerrainPolicy` 仍是 `LeaderArmy.terrainAllowed` 开关直传 `Navigator`）。C7 把 `Hold`、`Hunt`、`Formation`、`Skirmish` 和无目标时的跟随从 `BotUnit` 移进纯 Java 的 `brain/core/CommandLayer`（每兵一份），再加两样旧代码没有的东西：追击后归队（`REGROUP`），以及 §6.10 的首领目标先验与小队喊话。

**每 tick 的输入**（适配器 `BotUnit` 给）：阵型 `FormationKind`、首领位置与朝向（首领在线且同维度时）、自己的位置、本 tick 有没有目标、上一 tick 是否在触及内交战、上一 tick 的左键是否执行。**输出**是一个 `Order`：模式 + 目的地 + 是否疾跑。

| 模式 | 进入 | 退出 | 执行 |
|---|---|---|---|
| `HOLD` | 待命（`Staging.hold`） | 出兵（`release`） | 宿主 `prepare` 返回 HOLD，本 tick 不决策（与 C6 相同；`Staging.keepStill` 的 `setVelocity` 留到 P2b） |
| `ENGAGE` | 有目标，且不在后撤窗口 | 目标没了 | 不占通道；接近点 `approachPoint` 交给 legacy 接近段（MAIN） |
| `RETREAT` | 阵型 SKIRMISH ∧ 上一 tick 在触及内交战 ∧ 本 tick HEAD 左键执行了 ∧ 窗口为 0 → 窗口 = 15 + `nextInt(15)`，当 tick 起每 tick 减 1 | 窗口归零 | 有目标时：选剑、举盾、面朝目标、按 S（现行写法） |
| `REGROUP` | 本 tick 刚失去目标（死亡、离开、超出放弃半径、看不见太久、不可达）且没有新目标，离阵位 > `regroup.followRadius` | 回到阵位半径内（ENCIRCLE / SKIRMISH / FREE：按空闲站位的到达判定——离站位 `home.arrive` 内、首领没在走；挤不进时跟随半径内 20 tick 没走近；任何距离 100 tick 没走近就就地站定，COLLAB §10），或获取到新目标 | 先原地停 `regroup.delay` tick（每兵抽，环顾；按服务端绝对 tick 计，LOD 降频的兵在停顿结束那一 tick 照常决策）；之后 `Navigator` 疾跑去阵位。脱离交战时清掉追击时的搜索与路径；不追打目标时带挖 / 搭步骤的旧路径、旧搜索一律作废，不改地形 |
| `FOLLOW` | 没有目标，且不在 REGROUP | 有目标 | 离阵位 > `regroup.followRadius` 就 `Navigator` 疾跑去阵位，否则在阵位附近闲着（`Idle` 技能，§4.7；0.4.1 前是 `Survival.wander`）。0.6.2 起 ENCIRCLE / SKIRMISH / FREE 的阵位是每兵的空闲站位，跟过去时走到站位 `home.arrive`（0.3 格）内、且首领没在走才站定（走不到时按 COLLAB §10 的放弃规则就地站定），之后才按跟随半径判 |

- **阵位与接近点**（WEDGE / PINCER 的跟随阵位与全部接近点几何照旧，逐 tick 黄金测试，AC-C7-1）：以首领为原点、首领朝向为前。WEDGE：后 1.6 × 行、侧 1.6 × 行（行 = slot / 2 + 1，奇偶分左右）；PINCER：侧 3.5、后 1.2 × 行；ENCIRCLE / SKIRMISH / FREE 跟随时用每兵的空闲站位（0.6.2，COLLAB §10；原来 ENCIRCLE 半径 3.5、角度 slot × 2.39996 rad，SKIRMISH / FREE 半径 2–5 的散布点）。**编号 slot**（0.6.2，TODO 4f）：`NullArmy` 每 tick 在决策前按首领分组、只数活着的兵，每组 0..n−1 紧凑（锤兵 kit 的指挥官 / 人物 / Wraith 一套大脑 S3 起也占编号，另编一列、排在同组非锤兵之后，士兵的编号不随它们变）（`brain/core/FormationSlots`）；死亡 / 下线 / 换首领时只把该组最后一名挪进空号，名册不变时不动。0.6.0 前是全服递增计数，刷过几批兵后楔形 / 散兵阵位排到上百格外（ENGINEERING「0.6.0 合并验证」C7-9 楔形 89.7 格）。接近点：ENCIRCLE 目标周围半径 2.5 的同一角度；PINCER 距离 > 6 时先去目标侧面 6 格；WEDGE 侧偏 min(1, d / 12) × 1.5 × 行；SKIRMISH 侧偏 2.5；FREE 直扑。离目标 ≤ 4 格（远程将军不论距离）直接走向目标。`sin` / `cos` 用与原版 `MathHelper` 同一张 65536 项查表，结果与旧代码逐位相同。
- **首领不在**（离线、换维度）：阵位改为这名首领在本维度最后出现的位置（旧代码原地不动，等首领回来）；按首领身份、维度分开记（在下界见过首领不覆盖主世界的记忆），首领换人时清空；没见过时原地不动。
- **执行与 band**：无目标时的移动、后撤窗口的按键由命令执行技能 `legacyCommand`（`LegacySkill.Command`，band COMMAND）发出，内部调 `Navigator`；有目标时命令不占通道。legacy 段之间仍按"后写覆盖先写"拼接（§11.4 C3），命令段排在近战段之后、读门技能之前，出门（`Navigator.leavePortal`）照旧先于一切移动。命令段与 C5 / C6 技能同 tick 申请同一通道的情形只有疾跑尾段（MAIN），C6 以前它就输给排在前面的 legacy 段，所以升到 COMMAND 不改变结果。
- `Skirmish` 注入的后撤在 S2 有 `Retreat` 技能之前由 `legacyCommand` 执行（现行按键），不是独立技能。
- 归队与"近"、HEAL：回血情境接管的 tick（`Sustain.active()`）命令段不跑，与旧 `heal || feed` 抢先返回相同。
- 每 tick 的模式、阵位、离首领距离在 debug 下每 20 tick 写一行 `[cmd]`（开发服验收用）；归队段的起止写 `[regroup]`。

### 6.8 `situations.json`

```json
{
  "schema": 1,
  "reflexes": ["totemSwap", "shieldReact", "jumpReset", "equipmentNormalizer"],
  "hp": { "escape": { "enter": "habit:retreatHp.enter", "exit": "habit:retreatHp.exit", "metric": "health+absorption" },
          "heal":   { "enter": "habit:healAt.enter",    "exit": "habit:healAt.exit",    "metric": "health" } },
  "distance": [
    { "id": "melee", "enter": "kitReach+0.5", "exit": "kitReach+1.5" },
    { "id": "mid",   "enter": 20.0, "exit": 22.0, "evidence": "style_profiles §1 接近阶段 4.5–20 格" },
    { "id": "far" }
  ],
  "situations": {
    "ESCAPE":   { "band": "ESCAPE", "nearHysteresis": 1.5,
                  "candidates": ["pearlThrow:escape", "windJump:escape", "lungeSwap:escape", "pearlWindBoost:escape",
                                 "webPlace:webSelf", "webPlace:webEnemy", "windChargeShot:escape", "retreat:escape"],
                  "parallel": ["aimTrack"], "fallback": ["HEAL", "ENGAGE"] },
    "HEAL":     { "candidates": ["eat:heal", "retreat:gap"], "mode": "sequence", "parallel": ["aimTrack"], "fallback": ["ENGAGE"] },
    "ENGAGE":   { "candidates": ["critTiming", "sprintHit", "plainHit", "axeBreak", "stunSlam", "maceSmash",
                                 "windJump:height", "spearPoke", "waitOut", "crossbowVolley",
                                 "pearlThrow:engage", "windChargeShot:attack",
                                 "hitSelect", "pCrit", "backstab", "kbDisplacement", "hitBait"],
                  "phases": "maceCombo",
                  "parallel": ["strafe", "keepRange", "shieldUse", "aimTrack"], "fallback": ["plainHit"] },
    "APPROACH": { "candidates": ["arcApproach", "lungeSwap:approach", "windJump:approach", "elytraDive",
                                 "pearlWindBoost:approach", "crossbowVolley", "keepRange", "eat:buff"],
                  "phases": "maceCombo",
                  "parallel": ["shieldUse", "aimTrack"], "fallback": ["arcApproach"] },
    "CHASE":    { "candidates": ["pursue", "pearlThrow:chase", "lungeSwap:chase", "elytraDive",
                                 "pearlWindBoost:chase", "crossbowVolley"],
                  "parallel": ["aimTrack"], "fallback": ["pursue"] },
    "IDLE":     { "candidates": ["followSlot", "wander", "lungeSwap:travel", "eat:feed", "eat:buff"], "parallel": [] }
  },
  "phaseGraphs": {
    "maceCombo": {
      "enableIf": { "kitClass": "mace" },
      "phases": {
        "prepare":  { "candidates": [], "parallel": ["shieldUse", "aimTrack"], "next": "ascend",
                      "note": "无选择：EquipmentNormalizer 按拉升槽抽中的技能换鞘翅 / 胸甲；等待时举盾，盾占右键直到拉升开始" },
        "ascend":   { "candidates": ["windJump:ascend", "pearlWindBoost:ascend", "elytraDive:ascend", "arcApproach"],
                      "next": "descend" },
        "descend":  { "candidates": ["elytraDive:descend", "lungeSwap:descend"], "next": "strike",
                      "note": "两段式是 elytraDive:descend 的做法，由习惯 elytraDive.twoStageRate 抽" },
        "strike":   { "candidates": ["maceSmash", "stunSlam", "axeBreak"], "next": "followup" },
        "followup": { "candidates": ["elytraDive:followup", "windJump:ascend", "eat:heal"], "back": ["descend", "ascend"],
                      "maxLoops": 2 }
      }
    }
  }
}
```

`pillar` / `bridge` / `tunnel` 从 CHASE 候选里删掉：它们是 `Pursue` 内部的地形手段（§11.1，B3），由 `TerrainPolicy` 命令和习惯 `terrain.willingness` 作为 `Pursue` 的参数控制。

### 6.9 锤套连招的阶段槽（`phaseGraphs.maceCombo`）

REALISM §7.1b 把重锤连招写成阶段图：准备 / 拉升 / 下坠（接近）/ 打击 / 续接，每个阶段有自己的候选和偏好。`combos.json` 的成对加成表达不了"拉升槽里风弹跳 0.065、鞘翅起飞 0.87"这种槽内偏好，所以单列。

- **启用**：只在 `kitClass = mace` 且处于 ENGAGE / APPROACH 时启用；不启用时 ENGAGE / APPROACH 按 §6.8 的平铺候选走。
- **槽内选择**：复用 §6.4 的选择器，偏好键为 `prefs.phase.<槽>`（如 `prefs.phase.ascend`），桶变量同 §8.2。
- **槽间转移**：由技能结束时的世界状态决定，不另写状态机逻辑。拉升槽技能 SUCCESS 且自己在空中 → 下坠槽；下坠槽 SUCCESS 且在 3 格内 → 打击槽；打击后 `fireworkBoostLeft > 0` 或仍有风弹 → 续接槽，可回到下坠 / 拉升（回边），回边次数 ≤ `maxLoops`；否则回到 ENGAGE 平铺候选。
- **打断**：情境层每 tick 照常分类；情境切换到 ESCAPE / HEAL 时，当前空中步骤在 ≤ 3 tick 内结束（§6.6），阶段图整体退出。
- **下坠槽的候选**：`elytraDive:descend`（鞘翅 + 烟花俯冲，或珍珠风弹后低头滑翔借力）、`lungeSwap:descend`（空中穿胸甲，看角度长矛突进到目标附近）、`elytraDive:descend` 的两段式做法（空中切胸甲粗瞄 → 切回鞘翅重新滑翔精瞄，习惯 `elytraDive.twoStageRate` 决定比例）。都来自 REALISM §7.1b 下坠行。
- **作者的 `maceOpener`**（鞘翅 0.87 / 风弹 0.065 / 跳落 0.065，n = 216）写进 `prefs.phase.ascend`；`maceOpener.axeBreakThenMace` 进 `prefs.phase.strike` 的 `axeBreak` 权重（份额待从 draft 导入）；triple_swap 的 `slamSetup` 也映射到 `prefs.phase.ascend`。

### 6.10 目标选择 `TargetSelector`（C5）

依据：vanilla_ai P1（目标一旦选定就保留，"继续条件"失败才放弃）、P2（打不到的目标遗忘）、P3（被打且攻击者没有远很多时才换）；fit_2026-10-25 §4 的分段换目标率。原写法 `MaceFighter.findTarget` 每 tick 重选范围内最近的敌人，录像换目标 44–46%（作者 0/20），22 名士兵 241 次命中打在空中不死单位上。

纯 Java 部分 `brain/core/TargetSelector`（每兵一份）只做决策；候选列表、视线、可达性由适配器（`BotUnit.begin`）给。范围：士兵、将军与锤兵新路径；legacy 对照路径另见 `MACE.md`。

**保持**：当前目标在下列任一条件成立前不放弃（放弃即按"获取"重选）：

| 放弃条件 | 值 | 依据 |
|---|---|---|
| 死亡、离线、换维度、变成队友或不再敌对 | — | P1 |
| 超出搜索半径 + 滞回 | 获取 / 放弃 / 首领先验范围统一见 §3.9 | `target.*Range` |
| 连续看不见 | 60 tick（C7 / B1 入口）；0.6.0 起按目标记忆的危险率遗忘（§3.8.2） | P1（`TrackTargetGoal` 的 60 tick）；0.6.0 见 §3.8 |
| 不可达 | 追 200 tick 而离目标的最近距离没有缩短 0.5 格、照着走的那条路剩余格数也没比这条路上的最少再少 1 格（0.7.8，AC-UNR-1：绕路时直线距离先变远，按路判；换路只重新起数），也没进过触及；标记后 200 tick 内不再获取它。计时从这次选中开始：失去目标后再选中（包括标记过期后重新选中同一个）重新计 200 tick | P2（`CANT_REACH_WALK_TARGET_SINCE` 200 tick）；"没有进展"是 Navigator 无路可走的便宜近似，空中单位也落在这一条。远程将军（有弩且有弹药）不做这一条（P2：远程套保留） |

**获取**（没有目标或刚放弃）：候选须敌对、存活、未标记不可达；范围与可感知条件见 §3.9，获取优先级与信息来源见 §3.8.5。`Hunt` 命令目标有效时直接使用，不经下面的自愿换目标规则。

**换目标**：只在下列时刻考虑，平时不重算最近者。每次考虑时取 Δ = d(当前目标) − d(候选)，按分段概率换：

| Δ（格） | < −1 | −1 到 0.5 | 0.5 到 2 | 2 到 5 | ≥ 5 |
|---|---|---|---|---|---|
| 换的概率 | 0.036 | 0.10 | 0.26 | 0.61 | 0.61 |
| 真人 n（原目标活着且在 6 格内） | 5/140 | 9/89 | 16/61 | 19/31 | 并入 2–5，无独立样本 |

| 时刻 | 候选 | 说明 |
|---|---|---|
| 自己出手打中当前目标之后 | 6 格内离自己最近的另一名敌人（0.6.0 起只在注意到或听到过的里找，§3.7.9） | 与 fit §4 的口径一致（相邻两次命中之间换不换） |
| 左键落在另一名敌人身上（0.6.0，`XHAIR`） | 被打中的那一名 | 准星扫到挡在中间的人；打中谁自己知道 |
| 被另一名敌人 X 打中 | X | P3 的复仇；用同一张分段表，不另设 `switchMargin` |
| 每 20 tick 一次（按兵错峰），且 Δ ≥ 2 | 最近的另一名敌人 | "另一名明显更近"；Δ < 2 时不在这一时刻考虑 |
| 到达目标记忆的估计位置，且当前目标看不见、名牌看不见、也没听见（SR1210） | 已感知到、并且此刻看得见（在屏幕上、视线通，同「看见」的判定）的另一名敌人（按获取优先级）；获取到的人也在屏幕外就不换，接着找（TURN1212） | 不走分段概率，直接换（`BotUnit` 选目标处）；见 `搜索与重新选敌` |

- 分段概率对应 `styles.json` 的 `target.switchByDelta`，只拟合原目标仍活着且在 6 格内的真人对；原目标死亡 / 跑远的强制换目标不再重复算入（§3.7.7）。按个体抖动尚未校准。
- 同一 tick 只考虑一次（出手、被打、周期三者取第一个）。抽签用每兵 Rng。
- 开销：适配器只在需要完整候选的 tick 扫放弃半径（没有当前目标、打中之后、周期检查 tick、当前目标失效或不可达、快要因看不见被放弃）；其余 tick 只验当前目标本身和打中自己的那名敌人（`TargetSelector.retainOnly`），决策与给完整列表相同（JUnit 逐 tick 对照）。候选表复用，不每 tick 新建。
- 不做的：威胁累积（P13）。

**首领目标先验（C7；2026-10-26 第二轮按审计改）**：依据 vanilla_ai P3 / P4（狼先打饲主的攻击者、再打饲主正在打的目标）。先验不是硬命令，只是让首领的目标在同一套规则里"可能显得近一些"：

- 事件：首领左键攻击一个非队友实体（`PlayerEntity.attack` 入口，打没打中都算），或首领被一个非队友实体打（`applyDamage` 入口的伤害来源）。不用狼的 `AttackWithOwnerGoal` 读的 `getAttacking`（只在伤害生效后更新，首领砍的目标正被士兵围着时伤害多被受击无敌吃掉，开发服实测先验一次都没生效），也不用 `getAttacker`（会留 100 tick，攻击者换了维度也不清）。砍到挡在中间的自己人不算。
- 只用亲眼见到的：事件发生时，跟这名首领的同维度兵（一套大脑 S2 起含指挥官、军队 _slicee）在首领先验保持半径内各查视线（范围见 §3.9），看得见首领或对方才记下这次交手。记 `target.leaderMemoryTicks`（100）tick；每次事件每兵至多 2 条射线，同一对象 10 tick 内不重查。
- 概率性加权：本 tick 候选里有首领的目标 / 攻击者时抽一次 b ~ `target.leaderBonus` = N(1.35, 2)，比较时它的距离按 d − b 算：获取时的排序、换目标时的 Δ（Δ = d(当前) − (d(候选) − b)，再查同一张五段表）、周期检查的"明显更近 2 格"。两个候选等距时选首领的目标的概率 = Φ(1.35 / 2) ≈ 0.75；远 3 格时 ≈ 0.20。没有首领候选时不抽，随机数序列与 C6 相同。均值和离散度都是 AI 助手代定，**待录像校准**（录像里按"首领刚打过的敌人 vs 同距离的另一个敌人"统计兵的选择）。
- 获取与保持的半径统一见 §3.9；不再带首领先验时按普通放弃半径。
- 当前目标本身就是首领的目标时，它在 Δ 里同样减 b（先验让兵更不愿离开首领的目标）。

**呼救 = 小队喊话 + 首领挨打自动呼救（C7；C9 起按作者 11-07 改，设计 行为设计原则 C9）**：依据 vanilla_ai P4（猪灵把攻击者广播给附近同伴，接收方各自过滤）与真人语音呼救。一条规则、两个喊的人。

- 喊出：①一名兵本 tick 新挨的那一下的伤害来源是敌人 X（`getRecentDamageSource`；摔落、岩浆等没有攻击者的伤害不喊，不用会留 100 tick 的 `getAttacker`）；②首领被敌人 X 打中（`applyDamage` 入口，投射物记射手，自己人不算）。把"X 和喊话这一刻 X 的位置"喊出去，隔墙也听得见。同一喊的人对同一个 X：兵每 `callout.cooldown`（40 tick）、首领每 20 tick（`HelpCall.LEADER_COOLDOWN`）最多一声，冷却先查。
- 谁收得到：①同队（队友）兵 / ②跟这名首领的兵（S2 起指挥官也喊也听，S3 起指挥官喊的也投给士兵 / 将军），其中**没有目标**、没在应别的攻击者、不在待命 / 托管、不是停火的编队、按战斗设置能打 X、同维度、离喊的人水平距离在首领视距的 80%（`FollowCombatScope.radius`）内的；小队命令不限（跟随 / 驻扎 / 巡逻 / 自由活动一样）。C9 前是 12 格内所有队友。
- 听到：每名接收者按自己的随机流（`callRng`）抽一次延迟 `callout.delay`（均匀 4–12 tick，B1 反应延迟的占位，待测），到期那一 tick（服务端绝对 tick，LOD 降频的兵在这一 tick 照常决策）才"听到"。那一 tick 已有目标（任何来源）就作废，不排队、之后不补；在应别的攻击者也作废；在应同一个 X 只刷新位置。独立重锤手 S1 起是外壳单位，同样喊、听。
- 去找：离 X（喊话那一刻的位置）水平超过 `callout.runBeyond`（12）就疾跑过去，跑到 `callout.arriveWithin`（4）格内或本来就近的站住、转头看那个位置 `callout.lookTicks`（40）tick；耐心 = lookTicks + 按 `callout.answerSpeed`（4.3 格 / 秒）走完的时间。在应的 X 不受跟随视距圈与牵引区限制（同攻击指令的目标），应完换了目标照常归队。拿到的只是那一刻的位置，不是实时坐标。只自卫时不应。
- 看见才采纳：找的期间亲眼看见 X（视线通且在本兵视锥内，§3.9）才成为目标（`SimpleTargetPolicy` 来源 CALLOUT，在 LEADER 之下、NEAREST 之上）；之后兵有目标，不再接新的呼救，直到再次没目标。
- 没看见、耐心用完就丢弃，不排队重试。

**追猎**（11-01）：见 §3.3。锁定前追猎目标不是候选；锁定后由外壳直接给目标（不经选择器的换目标），丢失照目标记忆。

**地面优先**（作者 11-12「步兵应该优先找地面目标」；设计 `地面优先策略`，AC-GROUND-FIRST-1）：步兵（此刻自己不在滑翔、不在 FollowLift、锤空中技能没占着）不取「受限空中目标」= 按延迟视图在滑翔，或连续不着地 ≥ 15 帧、比兵的脚高 > 3 格、脚下 3 格内没有能站的格的敌人；有弩且有弹药的兵、此刻在触及内的不受限。规则全在选目标（`SimpleTargetPolicy` 来源 + `brain/core/GroundFirst`），各技能不另判：NEAREST 把不受限的候选排在受限的前面（小扫描不取受限的，全半径扫描没有不受限的才取）；当前目标受限时在扫描 tick 找最近的不受限候选，找到就换（来源 `GROUND_FIRST`，在 XHAIR 之下、RETAINED 之上）；HIT_BY 的攻击者受限、手里已有不受限目标时不换；首领先验、呼救的目标受限时不给。只剩受限空中目标时照样当目标，目标层结论 `TargetFacts.air` 为真并按只自卫给：不切到打、不追（不朝它寻路），照命令驻扎 / 跟随，进触及就还手；这段时间不算不可达计时。所有档一样，不抽随机数。

**归队的触发**由 `CommandLayer` 读 `TargetSelector` 的结果判断（§6.7 `REGROUP`）。

---

## 7. 熟练度阶梯

选招时看整数档，执行时可用小数档插值。先查 [基本功与连招](ATOMS.md)，再查 [技能配置](../common/src/main/resources/fakesoldiers/skills/) 里的 `keyAtoms`、`maxTier` 与 `tiers`。配置重载时，基本功列表和执行参数随各自的注册表一起更新。

### 7.1 档位设计与校准

| 档 | 来源 | 状态 |
|---|---|---|
| 档 0 | 原子动作的基础做法与连招门槛见 `ATOMS.md`。现有技巧未解锁时可回落普通动作，不表示禁止使用对应物品（Descend 档 0 也会扔珍珠） | 单项技巧的可用条件见下节 |
| 档 3 | **完美体**（作者 10-29「以后我们就把 3 定为完美体，设计先设计 3 然后再往下推」）：原版限制（客户端输入、冷却、物理、反应下限）之内能做到的最好执行，不以任何真人为上限。设计顺序：每项技能先定档 3，再由档 3 往下推档 2、1、0 | 设计值（按原版机制推出，逐项注明依据） |
| 档 2 | 由档 3 往下推，落在作者测到的分布附近（作者 10-29「最高档不是我的分布」，AC-P2-37 的目标"档 2 ≥ 作者、档 3 > 作者"）；作者数据用来核对档 2 推得对不对，没有作者数据时 ≥ 3 名真人测到取中位个体核对。失误率（手误）按协调者 10-29 裁决 B 用作者**状态差**时的值作档 2 锚点，作者正常大致落在 2.5（`滞空技能设计` §3.4）。档内按小数线性插值（浮点档，AC-FSK-*），同档兵平均位于 x.5 | 有据（注明 n、录像数、口径）或待核 |
| 档 1 | 相对完美体的余量 × r：e₁ = e₂ × r，e = 档值与档 3 值之差（tick 差、σ、失误率 1 − p），概率截断到 [0, 1]；或换一种更笨的做法（门控）。乘法外推在完美端失效（档 3 失误率 0 时"档 3 × r"推不出档 2），所以只按余量推（`最高档验收表` §2 R3）；已有档 1 值落在 e₂ × [1.3, 2.0] 内的不改 | 外推，待测 |
| r | 1.6（练习幂律），按真人动作误差校准；相邻档胜率照报，不设线（`开发路线` §7） | AI 助手代定 |
| L | 早期表中表示迁移前的固定参数 | 历史对照 |

样本偏差：测到的 8 人都是 PvP 服务器玩家，比一般玩家强。金字塔 55:35:10 意味着大多数兵比我们测到的每个真人都弱，对军队来说是想要的效果（research §2.1）。档 3 不来自任何样本（含比作者强的真人）：真人数据只作"档 3 结果应 ≥ 它"的照报对照（R6）。

### 7.2 选招档与执行档

| 查什么 | 读取位置 | 例子 |
|---|---|---|
| 个人基本功 | `Proficiency.tierX` 读 `tier.<基本功>`，缺失时读 `tier.base`，仍缺失取 1，范围 0–3 | 2.9 在比较整数档时取 2 |
| 选招档 | `Proficiency.optionTier` 取关键基本功的最低整数档。技能文件声明 `keyAtoms` 时再用该文件的 `maxTier` 封顶 | `plainHit` 取挥手档，最高 1。跳劈 `critTiming` 取 `jumpCrit` |
| 未声明基本功的候选 | 先查 `Proficiency` 的组合表，缺项再查同名基本功 | `pearlWind:height` 取投珠、投风弹和重锤三者最低档。`pursue` 取 `pursuit`，执行表的 0 不限制选招 |
| 技巧挂载 | `TechniqueMounts` 给跳劈、疾跑击、跳跃卸力、举盾、横移读取第一个基本功。旧档案缺键时取执行表最高档，显式低于 1 时停用该技巧 | 关闭跳劈后仍可选择普通出手 |
| 执行参数 | `TierLerp` 在相邻档之间插值，做法门槛由整数档决定。低档不可用时不会借用高档 | 预判时机等数值可以细分，是否会一种做法由低档决定 |

抽签权重和回退顺序见 [参数分层第 4 节](design/param_layers.md)。检查选招与挂载的一致性可运行 `TierLerpTest` 和 `TierTableWiringTest`。

<details>
<summary>早期校准记录 A–V，保留录像样本和旧版参数的推导过程</summary>


**A. `aim`（B1b）** 与 **R. `reaction`（B1a）**：参数表见 §3.7.2、§3.7.3（同一事实只写一处）。L 档（legacy 白噪声瞄准、图腾反应 U[2, 4]）仅供旧路径对照，当前锤兵默认挂载见 `MACE.md`。旧表的 32° / 20° 上限与均匀反应分布已按 §14-1、§14-2 删除（§3.7.5）。

**C. `critTiming`**

0.9.2 剑斗候选（AC-SWORD-T3-1）：档 3 的普通剑跳劈先按冷却提前起跳。到了原定出手 tick 还在地面时，若手中剑已蓄满、没有在用物品，准星已对上触及内未举盾、受击动画快结束或已结束的目标，走原版左键直接出手。举盾跳劈仍先执行原有准备。低档继续按各兵习惯起跳。依据与实测样本见 11-10 真人陪练。

命中后的节奏（AC-SWORD-CRIT-1，pvp_092b E3）：档 3 剑兵在自己命中那一 tick（出手回报打中实体）选中跳劈时，本次运行每次抽 J ~ N(3.5, 1) 取整截到 [1, 7]，命中后 J tick 与「出手前 jumpLead tick」先到者起跳，另要按现在的合拢速度推到出手那一 tick（`max(due, APEX + 1)` tick 后）对手在触及内（起跳门，第三轮加，待设计方确认；对手被击退在飞或在后撤时先不跳）；起跳不要求此刻对手在触及内——这次运行声明触及外续跑（`continuesOutsideReach`），MainSlot 在 6 格内、看得见时照常 tick，触及外不判出手距离（`tooFar`）。空中朝对手走在触及外归接近段，推算到出手那一 tick 会在触及外时跳劈自己按 W（见下「通道」）；跳劈从起跳后第一个腾空 tick 起交 subPriority 1 的松疾跑（客户端还在疾跑那一 tick 松 W，之后只不按疾跑键，按键同追击暴击 `Gait.critRelease`），下落段蓄满、进了触及、准星对上出手。落地还没打出：不再跳，等 D4 的地面出手；落地后照旧只在触及内 tick。举盾跳劈、低档、斧不走这条。

| 档 | 做法 | 起跳提前量 | 冷却延迟（相对满冷却，tick） | 状态 |
|---|---|---|---|---|
| 0 | `tier0Fallback: plainHit` | — | — | §7.1b |
| 1 | 跳了再砍 | U[3, 10] | 相对档 2：中位 +3，IQR × 2.6 | 外推，待测 |
| 2 | 按冷却倒计时起跳 | 7 ± 1 | p25 / 中位 / p75 = 0 / +1 / +12（作者剑，n = 139；117/139 来自 08-10 一个录像；p75 被盾挡拉长） | 有据（0.7.9 part 4 起作者 = 档 2） |
| 3 | 按冷却倒计时起跳 | 7（RISE_TICKS：原地起跳到 fallDistance > 0） | 0（满冷却那一 tick；作者 p25 = 0 证明可达） | 完美体（0.8.0 part 3）；挂 L 档、代码暂不读 |
| L | 现行 `RISE_TICKS`、`ticksToReady`、`ticksToFall`；`critWait > 12` 放弃 | — | — | 现行 |

通道只申请 JUMP、MOUSE_L、HOTBAR（出手捆带武器），只在需要前压时申请 W；不长期占 MOVE_PLANAR，侧移照常由 `Strafe` 控制（修 `[T7]`）。例外（AC-SWORD-CRIT-1，E3 B1）：E3 运行在自己这一跳的空中、按现在的合拢速度推到出手那一 tick 对手会在触及外时，按 W（不按疾跑键，subPriority 1）；推得进触及就不占 MOVE_PLANAR。空中松疾跑那一 tick 也占（松 W）。

**出手时刻 k（C5，三种出手共用）**：`CritTiming`、`SprintHit`、`PlainHit` 每次 `start()` 从本兵的习惯 `attack.clickK.<武器>`（§8.6，每兵一套参数的离散 ex-Gaussian）抽一个 k = 距上次挥手或切格的 tick 数，到 k 再按感知准星容差与耐心判定出手（§3.7.7），允许打空。这取代"冷却到 `cooldownTarget` 就出手"：旧写法每次都在冷却 0.9 那一 tick 出手，剑 k = 11 占 18–21%，是真人中位个体的 2 倍左右（fit §3、§5）。k 可以小于满冷却（真人每人 P(k ≥ 11) 中位 0.83），这时打出的是弱击，照原版结算。作者 11-06 夜：提前挥刀（满冷却前出手）压到 10%，μ 右移，原 24 名真人校准值作参考：剑每兵 μ 中心 9.5 → 11.5，按抽签满冷却前出手（蓄力 (k + 0.5) / 满冷却 tick < 1，剑 k ≤ 11）的总体份额 38% → 10%；斧（k ≤ 19）、重锤（k ≤ 32）原参数已约 10%，不动（单元 `ClickKCooldownShareTest`）。跳劈的起跳提前量与"冷却倒计时"改为对 k 倒计时；档位表里的"冷却延迟"列在 S3 之前不生效（所有兵仍是 L 档）。破盾的斧击（`AxeBreak`）照旧不等冷却。

**S. `sprintHit`（W-tap）**

| 档 | 做法 | 状态 |
|---|---|---|
| 1–3 | 出手前按住 W + 疾跑把疾跑续上；命中后的重置节奏全部来自每兵习惯（下文），档位只影响 S3 之后的时机误差（待定）。档 3（完美体）是规则不是钉值：保证在下一击之前恢复疾跑、时机误差 0，恢复的具体 tick 由习惯抽（钉成一个值会复现 legacy 的 2 tick 尖峰，replay_2026-10-25b 80 / 161） | 时机误差待测 |
| L | 出手前续疾跑最多 `wtapTicks = 3` tick；命中后的重置节奏同样读每兵习惯 | 现行（续疾跑部分） |

**命中后的重置（尾段）**：疾跑击退命中后服务端立即停疾跑，要有一个 tick 末客户端非疾跑、之后再疾跑才恢复（`ClientSprint`）。旧写法固定"命中 tick 松 W、下一 tick 按回"，录像里重新疾跑间隔恰好 2 tick 的占 80/161（replay_2026-10-25b），真人中位 9–13 tick（fit §2）。C5 起这一段是 `SprintHit` 的尾段：出手那一 tick 起独立运行，最长 20 tick，不阻塞下一次出手的抽签（下一击照常由选择器决定）。每次命中按本兵习惯（§8.6）抽：

1. 这次不重置（概率 = 本兵的 `tap.noResetRate`）：20 tick 内压住疾跑键。
2. 否则抽做法（S 的份额 = 本兵的 `tap.sShare`，其余为松 W）、松键起点 `onset`、松键时长 `dur`（拟合样本是 20 tick 内重置了的那部分，`onset + dur` > 20 就重抽）：命中后第 1 tick 起压住疾跑键；第 `onset` 到 `onset + dur − 1` tick 松 W（松 W 做法以概率 `tap.strafeHold` 同时按 A / D）或按 S；第 `onset + dur` tick 按 W + 疾跑（人在空中就等落地，免得跳劈被疾跑吃掉；还举着盾就同捆松右键，用物品时原版不让开始疾跑），客户端疾跑恢复即结束。

尾段计划只在出手确认执行后生效（1b round 2）：交出手捆那一 tick 抽的计划先待定，k = 0 那一 tick 的按键照它发（与左键同 tick 生效）；下一 tick 回报 EXECUTED 且打中实体才替换正在走的计划，没执行就丢掉、正在走的计划不受影响；被拒后 3 tick 内重交同一出手沿用这份计划，不重抽。

**谁拿腿（pvp_092b E3 A2）**：击退流控距（等待圈、进边缘、控距期间每 tick 的 `JUMP = false` 与看着对手）只在交战槽正在跑的出手是 `sprintHit`（没在跑时为最近开始的那个，`Footwork.attack()`）时生效，判定只在 `SprintHit.knock`；打法是击退流、但在跑的是跳劈 / pCrit / tradeHit 等时，控距不出键、不盖章，腿归侧移 / 卡距离 / 接近段（同暴击流），命中后的重置计划照常放完。这一条只停不放手；控距因距离 > 6 格、看不见、对手持续在圈外等放手后，仍要下次在触及内选中 `sprintHit` 才重新接上（TODO 4zav 的另一半，没做）。

尾段的移动 / 疾跑申请在 MAIN band、`subPriority = 1`：压过同 band 的出手前压（W + 疾跑）和 legacy 接近段的走路，压不过 REFLEX 与 ESCAPE；不申请 MOUSE_L / HOTBAR，所以不挡出手。下一击若是疾跑击退而尾段还压着疾跑键，前压被拒；出手前续疾跑等满 `wtapTicks` 仍没续上就不带疾跑出手（与旧写法饿到不能疾跑时相同）。

**T. `strafe`（控制器）**

| 档 | 做法 | 状态 |
|---|---|---|
| 0 | 不侧移，直线接近 | 设计值 |
| 1 | 定时随机换向 | 设计值 |
| 2 | 换向 + 保持偏好距离 | 设计值 |
| 3 | 换向时机参考对手视角（`facingMe` 变化后换向） | 设计先验，待测 |
| L | 换向 8–20 tick，保持 2.4–3.0 格 | 现行 |

**J. `jumpReset`**

原写法"被打的事件经判断性反应后按空格"机制上不可能成功：被击退后下一 tick 人已离地，反应 ≥ 2 tick 一定落空；真人卸力是预判出来的（fit §1）。旧 L 档"看到受击下一 tick 就跳"只在攻击方比兵晚处理的那一 tick 顺序下赶得上（同服假人按加入顺序），真人的攻击包总在实体更新之前处理，必然晚一 tick。C5 改为**预判模型**：每次受击（着地、目标在 `maxDist` 内）对应一个结果，受击时就抽好下一次的：

| 结果 | 含义 | 实现 |
|---|---|---|
| 不尝试 | 概率 1 − `jumpReset.use`（每兵习惯，§8.6） | 不起跳 |
| 准 | 尝试且 P(准 \| 尝试) 按档 | 在预判的出手 tick 的 HEAD 按空格。预判的出手 tick = 上次看到的挥手 + 看到的挥手间隔的指数平均（快照 `swingInterval`，权重 0.3，另记平均绝对偏差 `swingSpread`；中间有看不见的 tick 或超过 60 tick 的间隔不计）。看到的间隔不足 2 个时退回按武器冷却推算：推算冷却（`estCooldown`，相邻两 tick 外推一 tick）下一 tick 到 `anticipateFull` = 0.9 时起跳 |
| 早 | 尝试且未准，早 : 晚 = 1 : 1 | 比预判的出手 tick 早 `earlyTicksMin`–`earlyTicksMax` = 1–2 tick（抽签时均匀取整，fit §1「提前 1–2 tick」），变成二段峰；退回冷却推算时为下一 tick 到 `anticipateCooldown` = 0.75 |
| 晚 | 同上 | 不起跳（按晚了人已离地，按了也没用） |

尝试的前提（以下全部成立，否则这一轮不尝试，结果留到用掉或重抽）：对手在它的触及内（`maxDist` 3.5 = 3.0 眼到碰撞箱换算的中心距离）、朝向我（`facingDot` > 0.5）、看得见；自己着地、在疾跑、面朝对手（自身朝向与指向对手的水平点积 > `selfFaceDot` 0.5）。疾跑这一条来自原版机制：1.21.11 `LivingEntity.jump()` 先把 vy 设为 max(跳跃速度, vy)，只在 `isSprinting()` 时再沿自身 yaw 加 0.2 的水平速度（javap 核对 yarn 1.21.11+build.6 的 `LivingEntity.jump`；techniques.md §9 卡片），所以只有疾跑且面朝攻击方时起跳才抵消击退，做卸力的人都是边冲边跳。档位决定的是准 / 早 / 晚的分布（P(准 \| 尝试) 与早的 tick 数），预判点本身来自看到的节奏（2026-10-26 AI 助手定，取代"冷却到 0.9 就出手"的单一预判：C5 开发服里 VexBot perfect 的命中间隔多在 16–21 tick、NULL 士兵多在 13–23 tick，按 0.9 预判的起跳几乎全部早到）。

每次受击（对手在 `maxDist` 内）或看到对手新挥一次手就重抽下一次的结果（不要求受击时着地：受击 tick 结束时着不着地取决于攻击方在兵之前还是之后更新，C5 审计后开发服发现按着地重抽会让一名兵的"晚"一直不换）；起跳后这次结果就用掉；对手没挥过手（没有节奏可看）时不预判。只用看得见的信息（REALISM §2）：对手在视线内（快照 `visible`）才预判，推算冷却也只由视线内看到的挥手更新，墙后的挥手不触发起跳（C5 审计修正）。所以"准"是按看到的对手节奏猜中的那一 tick，对手这一下偏离平时的间隔（等时机、被打断、换节奏）就会落空，实测的受击 tick 起跳率 ≤ use × P(准)。

| 档 | P(准 \| 尝试) | 状态 |
|---|---|---|
| 0 | 不做 | — |
| 1 | 0.25 | 待确认（fit §6；档 3 只有 13 次可观测） |
| 2 | 0.45 | 同上 |
| 3 | 1.0（完美体：按预判 tick 恒准，落空只来自对手偏离自己的节奏；0.8.0 part 3，原 0.62） | 设计值（机制） |
| L | 0.45（S3 之前所有兵按档 2 的准确率） | AI 助手代定；旧"`freshHit` 必跳"（use = 1.0）删除 |

想不想做是习惯 `jumpReset.use`（零膨胀 Beta，每兵一个值），做不做得准是档位。总体目标：受击 tick 起跳率约 2%（真人远端 2.2%，n = 1,345 / 146 人；作者 1.9%），bot 改前 6.6–18%。

**H. `shieldUse` / `shieldReact`**

| 档 | 举盾 | 对手出斧时放盾 | 状态 |
|---|---|---|---|
| 0 | 不举 | — | — |
| 1 | 对手进入预举距离时举，冷却好了放 | 判断性反应 | 设计值 |
| 2 | 加：按 `SwingWatcher` 估计的对手冷却预举 | 同上 | 设计值 |
| 3 | 同 2，预举时机误差 0（完美体） | 同上 | 设计值（0.8.0 part 3）；作者 = 档 2（举盾样本 77% 来自一个录像） |
| L | 4.5 格内、朝向点积 > 0.5、等冷却时举；对手拿斧放盾 | — | 现行 `guard()` |

**X. `axeBreak`（含 StunSlam，§7.1b 阶梯）**

| 档 | 做法 | 同 tick 切斧率 | StunSlam | 状态 |
|---|---|---|---|---|
| 0 | 不会 | — | 否 | — |
| 1 | 先切斧，下一 tick 砍 | 0 | 否 | §7.1b |
| 2 | 同 tick 切斧砍 | 0.85（作者木桩 84.6%，n = 156） | 否 | 有据（木桩；0.7.9 part 4 起作者 = 档 2，原 0.6 外推作废） |
| 3 | 同 tick 切斧 + 接锤 | 0.85（0.9.3 F2，作者 11-11「最高档破盾确实太强了可以考虑稍微削弱」：取作者木桩值；原 1.0 = 0.8.0 part 3 完美体）；完全体（`tier.perfect`）照旧 1.0 | 斧 → 锤间隔 = 机制下限 1 tick（mace.json `axeBreak.g` fixed 1；javap 核：斧击当 tick 盾进冷却，下一 tick 锤击在受击无敌窗里按全额结算，`最高档验收表` §6）；landingCheck 0 | 设计值（机制，0.8.0 part 3） |
| L | 现行"举盾就切斧"；锤兵 stun gap = 1 | — | gap = 1 | 现行 |

验收目标（不是参数）：档 3 在木桩场景下 smash 命中率与作者 47%（n = 317）对比；按 §7.1 档 3 应 > 作者，现行照报。

每次看见举盾切不切斧（C6，`decideBase`）：档 1 / 2 / 3 = 0.02 / 0.05 / 0.15（档 3 0.9.3 F2 前为 0.25），完全体恒切；对手持续举盾时每 `decideEvery`（20）tick 再掷，0.9.3 F5b 起每多撑一段重掷概率 × `decideGrowth`（2，上限 1）：档 1 约 100 tick 后 0.64、档 2 约 80 tick 后 0.8、档 3 40 tick 后 0.6。第一次仍是 `decideBase`，瞬时破盾率不变；起作用要对手连续举盾 ≥ 20 tick（作者陪练平均每次 14 tick），针对的是两名 NULL 对举的龟缩盾（盾斧对抗设计 F5 原因 2）。

**N. `lungeSwap`**

| 档 | 做法 | 同 tick 率 `sameTickProb` | 状态 |
|---|---|---|---|
| 0 | 不会 | — | — |
| 1 | 只会 hold：先切矛等满蓄力（下界合金 23 tick）再戳 | — | §7.1b |
| 2 | 会 hold 和 sameTick | 1.0（代码 `WindLunge` 档 ≥ 2 恒 sameTick）；失手（先点左键、下一 tick 才按数字键）`quickSwap.lungeClickEarly` 0.46 = 作者状态差 13 / 28（裁决 B） | 失手率有据；作者同 tick 率未单独统计，待测 |
| 3 | 会 hold 和 sameTick | 1.0，失手 0（完美体；原 0.95 取 对手G 41 / 43，按 R6 作废） | 设计值 |

`rttTicks` = 1，待确认（triple_swap §3.2）。档位只决定"会哪些做法"和 sameTick 的同 tick 率；会两种做法时用哪种是习惯 `lungeSwap.methodPref`（§4.7、§8.1）。作者档 2 而 hold 占 140/291，就是"会但常持"。

**M. `maceSmash` / `elytraDive`**

| 档 | maceSmash | elytraDive | 状态 |
|---|---|---|---|
| 0 | `tier0Fallback: plainHit`（锤当普通武器） | 不会 | §7.1b |
| 1 | 下落时出手，空中不修正落点 | 地面穿鞘翅 + 烟花起飞，直线俯冲 | 设计值 |
| 2 | 空中按 WASD 修正落点（加速度 ≤ 0.02 / 0.026）；误差、持来源武器切锤高度 = 作者（AC-SF-4） | 加：俯冲角瞄准误差减小 | 设计值；切锤高度有据（n = 37） |
| 3 | 完美体：在"目标下一 tick 仍在准星内"的最后一个 tick 同 tick 切锤出手（规则；现架构用 AC-SF-4 的 LogNormal σ 0.15 近似，`最高档验收表` §1.4 注 a） | 两段式（空中切胸甲粗瞄 → 切回鞘翅重新滑翔精瞄）+ 续接回边 | 验收目标：真人锤砸 216 次，87% 前置鞘翅，落地命中 89.4%；滑翔中主手拿胸甲 62.5%（n = 22,780） |

P2 之前 `MaceFighter` 用 `setVelocity`、`equipStack`、直接生成烟花，违反 §2，不迁移进新模块（§11）。

**W. `windJump`**

| 档 | pitch 误差 sd | Δ 误差 sd | 状态 |
|---|---|---|---|
| 0 | 不会 | — | — |
| 1–3 | 见 skills/mace/windThrow.json `pitchSd` / `deltaSd`（并回 mace 表后键名 `windThrow.pitchSd` / `windThrow.deltaSd`）（同一事实只写一处；windJump.json 的档值代码不读，0.8.0 part 3 起只留指针） | — | 档 3 = 0 / 0（完美体） |

**P. `pearl`（PearlThrow）**

| 档 | 会的用途 | 角度误差 sd | 状态 |
|---|---|---|---|
| 0 | 不扔 | — | — |
| 1 | CHASE | 见 skills/mace/pearlThrow.json `aimSd` | 设计值（§7.1b：追击用，角度误差大） |
| 2 | CHASE、ESCAPE | 同上 | 外推；待测：作者约 104 次有匹配落地的上扔珍珠可直接测，不需新录像 |
| 3 | CHASE、ESCAPE、ENGAGE（近战换位，`pearlThrow:engage`） | 同上（0.3°，完美体：灵敏度量子量级） | 设计值 |

角度散度只写在 skills/mace/pearlThrow.json `aimSd`（加载后键名 `pearlThrow.aimSd`）（下高处的珍珠经 descend.json `inherit` 读同一键；0.8.0 part 3 收口前本表、descend.json、mace.json 三处三值）。

**B. `pearlWindBoost`**

| 档 | 做法 | 状态 |
|---|---|---|
| 0 | 不会 | — |
| 1 | 垂直上扔，头顶撞中，换高度 | 作者 52% 珍珠垂直上扔（n = 269），珍珠 → 风弹中位 9 tick，传送点中位高出 4 格 |
| 2 | 斜扔，近处撞中 | 设计值 |
| 3 | 斜扔，远处撞中（远距离传送） | 待测：作者斜扔远距撞中未单独统计 |

**E. `eat`（heal / feed / buff）**

| 档 | 做法 | 状态 |
|---|---|---|
| 0 | 不会主动回血（feed 仍保留，饥饿值是生存底线；`assignMin = 1`） | 设计值 |
| 1 | 站着吃 | 设计值 |
| 2–3 | 边吃边走位（`EatMove`，×0.2） | 设计值 |
| L | 按习惯 `heal.moveWhileEating` / `heal.facing` 边吃边动（C6 起每兵抽；钉成 back / toward 时 = 现行 `backOff`） | 现行（习惯外推） |

**G. `totemSwap`**

B1a 起图腾没有自己的档：换手的反应读本兵 `reaction` 档的 r_judge，换手触发与副手常态是习惯（§3.7.4）。作者图腾后 87% 在 200 tick 内重新上图腾，中位 41 tick（n = 84；重新上副手是习惯 `totem.reequipDelay`，S3）。

**V. `crossbowVolley`**：档 1–3 只差装填后的瞄准（`aim` 档）和装填时机误差，设计值；L = 现行 `VOLLEY_COOLDOWN`。

**写在 §4.7 规格表里的阶梯**：`spearPoke`（共享 `lungeSwap` 阶梯，档 ≥ 1 即会）、`webPlace`、`windChargeShot`，均为设计值。

**写在 §4.7 规格表里的 1b 阶梯**：近战 `keepRange`、`hitSelect`、`pCrit`、`backstab`、`kbDisplacement`、`hitBait`，以及 `axeBreak` 的档位做法与反应，均为设计值（axeBreak 档 3 的同 tick 率有据）。

</details>

### 7.3 全局难度预设

`Difficulty.Preset` 由弱到强依次是 `recruit`、`veteran`、`elite`、`ace`、`perfect`、`hacker`。默认 `veteran` 保留档案本身的底子分布。`recruit`、`elite` 和 `ace`按权重改变底子档分布，个人偏科和技巧上限照常生效。`perfect` 由 `TierChain` 对每项基本功取允许的最高档。`hacker`（黑客）让新生成的 Bot 全是 T0（测试中），固定等级的熟练度也算。

---

## 8. 习惯与偏好权重

### 8.1 习惯字段

| 字段 | 类型 | 按什么分 | `_base` / legacy 值 | 说明 |
|---|---|---|---|---|
| `prefs.<情境>` | 权重表 | kit / 武器 / 情境桶 | §9.2 | 习惯的主体（§8.2） |
| `cooldownPatience` | 目标值 | 武器 | 0.9（现行） | 想等到多少蓄力再出手；能不能踩准是 `critTiming` 档位的时机误差（§13-7）。C5 起三种出手改按 `attack.clickK` 定出手时刻，本字段只剩 legacy 接近段的松盾判据和重锤手在用 |
| `tap.noResetRate`、`tap.sShare`、`tap.releaseOnset`、`tap.releaseTicks`、`tap.strafeHold` | 每兵比例 / 每兵比例 / 分布 / 分布 / 比例 | — | perUnit（§8.6） | `SprintHit` 尾段（§7.2 S）。旧 `tap.mode` / `tap.sTicks` 删除；draft 的 `tap.sRate` 映射为 `tap.sShare` |
| `attack.clickK.<武器>` | 分布（每兵参数） | 武器（sword / axe） | perUnit（§8.6） | 出手时刻 k（§7.2 C 下方）；取代 `cooldownTarget` 在三种出手里的作用 |
| `target.switchByDelta` | 分段概率 | — | 0.036 / 0.10 / 0.27 / 0.68 / 0.78 | `TargetSelector` 换目标（§6.10）；真人合并，不分个体 |
| `target.leaderBonus` / `assistRange` / `leaderMemoryTicks` | 分布（每次比较抽）/ 距离 / tick | — | N(1.35, 2) / 48 / 100 | 首领目标先验（§6.10，C7）；等距时选首领目标 ≈ 0.75；AI 助手代定，待录像校准 |
| `callout.delay` / `cooldown` / `busyWithin` / `lookTicks` / `runBeyond` / `arriveWithin` / `answerSpeed` | 分布 / tick / 距离 / tick / 距离 / 距离 / 格每秒 | — | 均匀 4–12 / 40 / 4.5 / 40 / 12 / 4 / 4.3 | 呼救（§6.10，C7 / C9）；半径不是习惯 = 首领视距 80%（C9 起，原 `callout.radius` 12）；首领冷却 20 tick 是常量；busyWithin 只剩旧 TargetSelector 用；delay 是 B1 反应延迟的占位，待测 |
| `regroup.delay` / `followRadius` | 每兵 tick / 距离 | — | perUnit（§8.6）/ 2.5（现行） | 失去目标后停多久再归队（§6.7，C7） |
| `home.extra`（+ `home.base`）/ `home.settleLo`、`settleHi` / `home.arrive` / `home.rerollAfter` / `home.relocate.<idle.style>` | 每兵距离 / 比例 / 距离 / tick / 每 tick 概率 | — | GaitDraw：LogNormal(3.2, 0.55)（+ 2）/ 0.4、0.6 / 0.3 / 60 / stand 0、lookAround 0.0002、walk 0.001、fidget 0.0004 | 空闲站位（COLLAB §10，0.6.2）；全部临时设计值 |
| `home.disconnect` | 每兵罚分（格） | — | GaitDraw：Normal(8, 2) 截断 [4, 12] | 站位与首领站格不相连的罚分（COLLAB §10.1，BF1127 G3）；AI 助手定值 |
| `cutOff.use` | 每兵比例 | — | GaitDraw：零膨胀 Beta（p0 0.5，Beta(2, 3)） | 追击时抄前面（COLLAB §11，0.6.2）；× `sprintHit` 的熟练度系数，截到 1 |
| `sprintHit.releaseAt` / `hitAt` | 目标值 | — | 0.85 / 0.95（B1） | 只在 `SprintHit` 内生效，与 `cooldownPatience` 不重叠 |
| `strafe.*` | 侧移角 `angleDeg`、换向间隔、偏左 | 武器 | 现行 8–20 tick、偏左 0.5 | 控制器只吃 `angleDeg`。作者档案的 `lateralFraction`（侧向位移占比）由导入脚本换算：`angleDeg = atan(lateral / (1 − lateral))`（度）；`angularSpeedDegPerSec` 标 `evalOnly` |
| `jumpReset.use` | 每兵比例 | — | perUnit（§8.6）；旧 legacy 1.0 删除 | 想不想做；做不做得准看档位（§7.2 J） |
| `shield.*` | 举盾占比 `raiseFraction`、预举距离、朝向、`raiseOnApproach`（接近阶段是否举）、`raiseDurationTicks`（单次举盾时长目标） | — | 4.5 格、朝向 0.5、false、18 | `ShieldUse` 的参数。draft 的 `shield.carryFraction`（kit 里带不带盾）不是习惯，标 `evalOnly`，留给 `Assignment` 选 kit 变体 |
| `spacing.hitDistance` / `waitDistance` | 距离 | 武器 | hitDistance 每兵 Normal(1.95, 0.3) 截断 [1.4, 2.6]（1b，8 人出手距离中位 1.47–2.53）；waitDistance 3.0 | hitDistance 是 keepRange 进场的终点（§4.7）。draft 里另外 6 人的 `spacing.engageDistance` 与 `waitDistance` 同口径（出手间隙的距离中位），导入时同义改名 |
| `spacing.hitTolerance`、`spacing.closeTicks` | 距离 / tick | — | 0.4 / 10 | 出手距离约束（§4.7）：d_hit + 容差之外先走近，最多走这么多 tick |
| `keepRange.use`、`keepRange.waitDistance`、`keepRange.sHoldTicks` | 每兵比例 / 每兵距离 / 分布 | — | Beta(1.5, 4.5) / Normal(3.6, 0.2) 截断 [3.3, 4.2] / Uniform[4, 10] | 近战卡边距（§4.7 KeepRange） |
| `tier.<id>` | 档位（过渡） | — | 出兵时按 `tier.draw` 抽（§8.6） | 1b 新技能与 axeBreak 的档；S3 的 Assignment 接管后删除 |
| `retreatHp` / `healAt` | 进入 / 退出两条线 | kit | `retreatHp` 8 / 14；`healAt` perUnit（§8.6，C6） | `healAt` 比 health（不含吸收，§6.1） |
| `heal.moveWhileEating`、`heal.gapDistance` | 类别 / 距离 | — | perUnit（§8.6）/ 12（legacy 0） | |
| `heal.facing`、`heal.jump`、`heal.shieldInterleave` | 类别 / 类别 "true" / "false" / bool | — | perUnit（§8.6）/ perUnit / false（未实现，只能 false） | §4.7 Eat 习惯项 |
| `heal.enchantedApple` | 类别 | — | perUnit（§8.6） | 附魔金苹果紧急时吃不吃（§4.7 Eat 习惯项） |
| `eatInterrupt.k`、`eatInterrupt.dist` | tick / 距离 | 物品 | 金苹果 32、附魔金苹果 32、食物 16；3.5 格 | k = 剩余 tick ≤ k 就吃完（§4.7 EatInterrupt） |
| `pearl.escapeTarget`、`pearl.engageTarget`、`pearl.arc` | 类别权重 | — | away / behindTarget / low | 12-16 删：一直没有读取方 |
| `offhand.default` / `offhand.totemAt` / `offhand.mixedEngage` | 每兵类别 / 每兵血量线 / 距离 | — | perUnit 临时抽取 / perUnit / 8（§3.7.4） | 副手常态与换图腾线（2026-10-26 作者裁决：副手是习惯）；完整分布 S3 按录像测 |
| `gait.style` / `gait.dwellScale` / `gait.walkWithin` / `gait.chaseCrit` | 每兵类别 / 系数 / 距离 / 比例 | — | 出兵时由 `assign/GaitDraw` 按 `gait.draw` 抽（另一条随机流） | 赶路方式（步态习惯，NAVIGATION.md §5.1）：风格 {walk 0.15, sprint 0.35, mixed 0.30, sprintJump 0.20}、驻留缩放 LogNormal(1, 0.3) 截断 [0.5, 2]、回阵位短途走路的距离 5–12 格、追击留暴击概率（40% 为 0，其余 Beta(4, 3)）；全部临时设计值 |
| `idle.style` / `idle.social.punchRate` / `idle.social.react` | 每兵类别 / 每分钟 / 反应名 | — | perUnit / -1（第一次空闲时抽）/ draw | 空闲风格（四种）与打闹习惯（§4.7 Idle）；写固定值可盖过抽到的（调试、GameTest） |
| `gait.jumpBias` / `gait.critMargin` / `gait.force` | 每兵截距 / 每兵格数 / 调试 | — | GaitDraw：N(0, 0.7) / N(1.0, 0.35) 截断 [0.2, 2] / 空 | 起跳 logistic 的截距、留暴击 logistic 的中心（NAVIGATION.md §5.1）；force 钉住步态状态（只用于调试 / GameTest） |
| `knows.headHitter` | 每兵 0 / 1 | — | GaitDraw：Bernoulli(0.25) | 会不会撞头跳（两格高处连跳更快，NAVIGATION.md §5.1） |
| `tap.shiftShare` / `tap.shieldShare` / `tap.blockOnset` / `tap.shiftTicks` / `tap.shieldTicks` | 每兵比例 / 每兵比例 / 分布 / 分布 / 分布 | — | GaitDraw 抽前两项（多数兵 0）；后三项每次用时抽 | 潜行 / 举盾重置（§4.7 重置与暴击做法总表） |
| `strafe.adTap.use` / `median` / `sigma` / `intensity` / `holdW` | 每兵 0 / 1、tick、—、比例、0 / 1 | — | GaitDraw | AD-tap（§4.7 AD-tap） |
| `crit.shieldJump.use` / `crit.shieldJump.sd` | 每兵比例 / 每兵 tick | — | GaitDraw | 举盾跳劈（§4.7 重置与暴击做法总表） |
| `aim.speed` | 每兵系数 | — | perUnit LogNormal(1, 0.2) | AimModel 主运动时长的个体快慢（§3.7.3） |
| `totem.reequipDelay` | 分布 | — | 设计值 | 图腾触发后重新上副手图腾的延迟（作者中位 41 tick，87% 在 200 tick 内）；`EquipmentNormalizer` 副手不变量的常规延迟 |
| `terrain.willingness` | 比例 | — | 1.0（现行：允许即用） | `Pursue` 动用搭柱 / 搭桥 / 挖隧道的倾向；draft 的 `terrain` 映射到此 |
| `lungeSwap.carrier` | 物品 | — | 主武器 | |
| `lungeSwap.methodPref` | 类别权重 {sameTick, hold} | — | 0.5 / 0.5 | 只在会的做法里抽（§4.7）；draft 的 `spear.holdRatio` 映射到 hold 权重 |
| `spearFall.mainU` / `spearFall.loyalty` | 每兵 U[0, 1) / 每兵 Beta(36, 4) | — | GaitDraw 末尾（0.7.9 part 4） | 秒切锤武器是习惯（作者 10-29「一个士兵使用的秒切锤武器最好比较固定，但是整体分散分布」）：主武器 = `spearFall.hold` 基础权重 {spear 0.95, sword 0.03, axe 0.02, mace 0.05} 累积分布上 mainU 处；每段按 loyalty 用主武器，否则在其余可用项里按基础权重抽（AC-SF-5） |
| `spearFall.heightHabit` | 每兵 LogNormal(1, 0.2) | — | GaitDraw 末尾 | 切锤高度 h_ep 中位的个体倍数；h_ep = LogNormal(1.3 × heightHabit × 档倍数, 档 σ)，档按 maceSmash（AC-SF-4） |
| `strike.retryGap` / `strike.patience` / `strike.giveUpCone` | 每兵 U{3..5} / U{1..3} / N(25°, 3°) 截 [19°, 31°] | — | MaceDraw 末尾（0.7.9 part 4，AC-PA-1） | 锤兵 timed 打空再点、准星没压上时等几 tick、凑合出手的偏角；中位 = 原固定值 4 / 2 / 25°，散度 AI 助手代定 |
| `retreatHp.enter` / `retreatHp.exit` | 每兵 N(8, 1) 截 [6.5, 9.5] / N(14, 1) 截 [12.5, 15.5] | — | GaitDraw 末尾（AC-PA-1） | 逃逸线，原全军 8 / 14 |
| `elytraDive.twoStageRate` | 比例 | — | 0 | 下坠槽两段式做法的比例 |
| `combo.<id>.use` | 加成 | — | 0 | |
| `mainWeapon` | 物品选择器 | kit | kit 第一格武器 | `EquipmentNormalizer` 用 |
| `select.cutFrac` / `commitment` / `failCooldown` | 选择器参数 | — | 0.25 / 0.3 / 10 | legacy：commitment 0、cutFrac 0（复现现行 `critPlan`） |

`critRatio` 不单独存：它就是 `prefs.engage` 里 `critTiming : sprintHit` 的比例。§7 表的字段名作为报告名保留，加载器把 `habits.critRatio` 翻译成这组权重；同一档案两处都写时报加载错误（同一事实不写两处）。

### 8.2 `prefs` 的结构与解析顺序

> 已由 docs/design/param_layers.md 取代（待作者批后生效）

结构示意（`…` 为省略，不是可解析的 JSON；完整示例见 §10.3）：

```json
"prefs": {
  "engage": {
    "w":        { "critTiming": 0.6, "sprintHit": 0.4 },
    "byWeapon": { "sword": { … }, "axe": { … }, "hand": { … } },
    "byKit":    { "mace": { … } },
    "when":     [ { "if": { "targetBlocking": true, "airborne": true }, "w": { … } },
                  { "if": { "targetBlocking": true }, "w": { … } } ],
    "groups":   { "height": ["windJump:height", "pearlWindBoost:approach"] },
    "renorm":   "flat"
  }
}
```

解析（每次抽签，对当前情境）：

1. 本档案 `when` 里按顺序第一个条件全部成立的条目 → 用它的 `w`，**整张替换**，不与上层合并（修 `[X8]` 的"替换还是合并"未定义）；
2. 否则 `byWeapon[当前主手武器类]`，再否则 `byKit[kitClass]`，再否则 `w`；
3. 本档案都没有 → 沿 `extends` 链到父档案重复 1–2；
4. 链尽头仍没有 → 候选均匀。

**桶变量是封闭集合**，只用情境层自己用到的量：`hpBand`（low / high，定义见 §6.1）、`distBand`、`targetBlocking`、`airborne`、`kitClass`、`weapon`、`prevAttack`（crit / sprint / plain / none，§3.1）、`justPopped`（图腾后 100 tick 内）、`chaseCrit`（追击最后一跳松了疾跑、在空中，NAVIGATION.md §5.1；快照 `host.chaseCrit`）。

**节奏**（REALISM §7："P(本击类型 | 上一击类型, 距离)"）由 `prevAttack` 桶表达，写法如 `{"if": {"weapon": "hand", "prevAttack": "sprint"}, "w": {"sprintHit": …, "critTiming": …}}`。作者数据暂不能直接填：REALISM 给的"空手疾跑击退后下一击仍是疾跑击退 53.5%（n = 299）"和本稿空手份额 sprintHit 0.92 不能同时出自同一检测口径（平稳分布 0.92 要求 P(sprint | crit) = 0.92 × 0.465 / 0.08 ≈ 5.3 > 1），所以两者口径不同，转移矩阵要用 `detect.py` 按同一口径重算后再写，当前标待测。`detect.py` 按同一变量切分可选集合。`justPopped` 让图腾后的进食 / 扔珍珠倾向可以单独分桶。不允许任意表达式（"测量的桶 = 运行时查的桶"，research §2.4）。

**加载校验**（修 `[X8]`）：`prefs.<情境>` 里的每个键必须是该情境候选表中的 `skill[:purpose]`，否则加载失败并报出文件和 JSON 路径；`when.if` 的键必须属于桶变量集合；同一档案 `critRatio` 与 `prefs.engage` 不能同时写，`stunSlam.use` / `lungeSwap.use` 与对应 prefs 权重同理；`prefs.phase.<槽>` 的键必须属于该槽候选。tree 原档案里的 `waitOut`、`axeHit` 不在候选表这类错误，加载时就会被拦下。

### 8.3 从录像估权重

1. **只用可选集合确定的时刻**：记下当时快捷栏有什么、冷却好没好、门控是否满足，得到可选集合 S 和实际选择 j。不这样做，估出来的是"可用性 × 偏好"。
2. **Luce MLE（Hunter MM）**：`w_j ← (选 j 的次数) / Σ_obs [1 / Σ_{k∈S_obs} w_k]`，迭代收敛后归一。
3. **适合度不重复计算**：拟合时 S 只用 0/1 门控（加上能离线算的机制剔除），运行时适合度只做剔除不乘进概率（§6.4），两边同形。
4. **并行动作不是互斥选择**：图腾后的 87% 重新上图腾、76% 吃苹果、22.6% 扔珍珠是并行自保，不能直接当份额。
5. **"没做 X"不等于"做了 Y"**：作者对手举盾 56 次切斧 2 次，剩下 54 次是等盾（`waitOut`），不是锤砸。
6. **CHASE / ESCAPE 的决策时刻判定**（把作者逃逸 / 追击份额从"AI 助手代定"变成有据的前提）：
   - CHASE：对手在 mid / far 距离段，且最近 20 tick 对手相对自己的径向速度 > 0（在拉开）；决策时刻 = 进入该状态后自己第一次使用位移物品或开始疾跑追赶的 tick，选择 = 所用技能（无物品使用记 `pursue`）。
   - ESCAPE：自己 hp ≤ 该玩家 `retreatHp.enter` 的录像估计（测不出时用 8），或 `hitsInRow ≥ 4`，且对手在 12 格内；决策时刻与选择同上，未离开记 `retreat`（距离增大）或"留下交战"（剔除，不进可选集合）。
   - 判定规则由 `detect.py` 实现，与运行时 §6.1 同一套阈值。
   - 最小 n：每个 (玩家, 情境) ≥ 30 次决策才单独写份额，不足则继承原型 / `_base`（与 §8.4 的 < 10 不写、10–49 收缩并存：30 是"份额"字段的门槛）。

### 8.4 先验与收缩

层级：全局 `_base` → 原型 → 个人 → 个人 × 武器 → 个人 × 武器 × 情境桶，每层向上一层收缩（research §2.4）。

| 字段类型 | 方法 | κ |
|---|---|---|
| 比例 / 份额 | Beta-Binomial / Dirichlet-Multinomial：`p = (n·p̂ + κ·p_parent)/(n + κ)` | 经验贝叶斯 `κ = m(1−m)/τ² − 1`；τ² ≤ 0 时取下限 30 |
| 连续量（spacing、healAt） | 正态-正态：权重 `n / (n + σ²/τ²)` | 同上 |

| 桶内样本 n | 处理 |
|---|---|
| < 10 | 不单独写，继承上一层 |
| 10–49 | 收缩 |
| ≥ 50 | 收缩（κ = 30 的影响已不到 40%） |

收缩在离线脚本里做，`styles.json` 每个字段保留 `raw`、`n`、`parent`、`kappa`，运行时只读 `value`。

例：`crit_timer` 组 4 人音效暴击率 0.72 / 0.62 / 0.61 / 0.60（n = 1,429 / 26 / 23 / 40），个体间观测方差约 0.0031，二项噪声约 0.0077，τ² ≈ 0：在这个样本量下组内个体差异测不出来（未获支持，不等于没有差异），全部收缩到组均值约 0.64。对手C：(26 × 0.62 + 30 × 0.64) / 56 = 0.631。

### 8.5 作者的问题落到表上

| 用途 | 作者档案（`作者`） | 依据 / 状态 |
|---|---|---|
| 攻击（拿剑） | critTiming 0.59 / sprintHit 0.41 | 有据（按武器分开测） |
| 攻击（拿斧 / 空手） | 0.42 / 0.58；0.08 / 0.92 | 有据 |
| 攻击（对手举盾） | axeBreak 0.036 / waitOut 0.964 | 待确认：56 次中切斧 2 次；破盾 6 次 0 次接锤 |
| 攻击（对手举盾且自己在空中） | stunSlam 0.036 / maceSmash 0.964 | 无数据：空中不能等盾，`waitOut` 换成 `maceSmash`（砸盾被挡），份额借地面行；StunSlam 档 3 + 低权重 = 会但不爱用 |
| 锤套拉升槽 `prefs.phase.ascend` | elytraDive 0.87 / windJump 0.065 / arcApproach 0.065 | 有据（maceOpener，n = 216；"跳落"暂并入 arcApproach） |
| 追击 | lungeSwap 0.5 / pearlWindBoost 0.3 / pursue 0.2 | 方向有据，份额 AI 助手代定 |
| 逃逸 | pearlThrow 0.4 / windJump 0.3 / retreat 0.3 | 方向有据（珍珠 37% 为拉开，n = 200 有落点），份额 AI 助手代定 |

缺物品时的效果：例如逃逸时没有珍珠，剩 windJump 0.3 / retreat 0.3 → 各 0.5。若作者裁决启用嵌套归一（§13-6），珍珠与风弹同在"位移逃逸"组时，珍珠的份额先给风弹。

### 8.6 每兵抽取的习惯（`perUnit`，C5）

有的习惯在人群里是一个分布：同一个人很稳定，人和人之间差得多（例：重新疾跑中位按人分布在 4–15 tick，fit §2）。这类字段在档案里写成"每兵抽一次"的分布，出兵时抽好，之后这名兵一直用抽到的值。

**写法**：习惯叶子写 `{"perUnit": <分布>, "evidence": …, "status": …}`；`perUnit` 也可以出现在分布的参数里（"每兵一套参数、每次出手再抽"的两层分布）。出兵时把所有 `perUnit` 节点换成抽到的数，得到这名兵自己的习惯树；运行时只读结果，读不到 `perUnit`。

**抽取的时机与随机源**：S3 的完整分配（§9.3）落地之前，由最小钩子 `assign/HabitDraw` 在兵创建时对它的档案（现在都是 `legacy`，字段继承自 `_base`）抽一遍；随机源是这名兵的战斗 Rng（种子 = hash(兵 UUID, 出兵 tick)），抽值写进 `[habits]` 日志行。S3 之后由 `Assignment` 在同一位置调用同一个函数，与 `jitter` 一起做。

**现有字段**（参数取 fit_2026-10-25 §6，状态照抄）：

| 字段 | 每兵抽什么 | 每次用时抽什么 | 证据 n | 状态 |
|---|---|---|---|---|
| `jumpReset.use` | 零膨胀 Beta：P(0) = 0.85，否则 Beta(2, 12)；总体均值 0.021，p95 0.17 | — | 1,345 次 / 146 人 | 外推（刻意卸力在样本里分不出来）；作者具名档案写常数 0（有据，n = 1,417） |
| `tap.noResetRate` | Beta(1.9, 6.6) | 每次命中按它决定这次重置不重置 | 868 次 / 17 人 | 有据（远端） |
| `tap.sShare` | Beta(2.8, 17.2)（均值 0.14） | 每次命中按它选 S / 松 W | 357（只有作者） | 均值有据（只有作者）；个体间离散度未测，κ = 20 AI 助手代定 |
| `tap.strafeHold` | 常数 0.68 | 松 W 时同时按 A / D 的概率 | 357（只有作者） | 有据（只有作者） |
| `tap.releaseOnset` | 缩放 s ~ LogNormal(0, 0.5) | 分桶 PMF {0–2: 0.47, 3–6: 0.25, 7–12: 0.19, 13–20: 0.09}，桶内均匀取整，乘 s，截断到 [0, 20] | 357 | PMF 有据，缩放外推 |
| `tap.releaseTicks` | μ ~ N(2.5, 2.5)，下限 0 | 离散 ex-Gaussian(μ, σ 2.6, τ 3.2)，截断到 [1, 20] | 作者 μ 2.96（n = 328） | 外推（假设远端上行延迟 1 tick） |
| `attack.clickK.sword` | μ = 12 + N(−0.5, 0.75)（原校准 12 + N(−2.5, 0.75)）；τ ~ LogNormal(ln 4, 0.4) | 离散 ex-Gaussian(μ, σ 0.9, τ)，截断到 [5, 40] | 24 人校准；作者 173；作者 11-06 夜：提前挥刀（满冷却前出手）压到 10%，μ 右移，原 24 名真人校准值作参考 | 有据（原校准）；中心按作者裁决右移 |
| `attack.clickK.axe` | μ = 20 + N(−0.5, 0.75)；τ ~ LogNormal(ln 5.9, 0.4) | 离散 ex-Gaussian(μ, σ 1.6, τ)，截断到 [8, 50] | 作者 195 | 外推（只有作者，跨人离散度借自剑） |

| `healAt.enter` | Normal(9.5, 2.6)，截断到 [6, 14] | — | 6 人 | 外推：6 人开吃时血量的中位数（对手A 7.5 / n 32、对手C 9.5 / 27、对手F 8.8 / 23、对手E 14.2 / 28；作者低血套装 锚 6.9 / 79、水晶 10.0 / 25）当进入线，均值 9.48、标准差 2.59；开吃时血量 ≤ 进入线（没有空档时更低），所以这样估偏低。剑盾套没有作者数据；作者锤套 13.1、斧套 19.2 混着满血叠吸收，不计入 |
| `healAt.exit` | Uniform(14.5, 18) | — | 0 | 设计值：现行 14；下限高于进入线上限 14，保证退出线 > 进入线 |
| `heal.moveWhileEating` | 类别 {strafe 0.55, back 0.35, none 0.1}（0.9.2 第二批 E1；0.7.9 part 6 起 back 0.55 / strafe 0.15 / none 0.3，更早 0.5 / 0.3 / 0.2） | — | 0 | 作者 11-11「可以考虑一边吃一边跳着一边左 / 右」；作者 10-29「吃的时候背对着敌方慢走，属于习惯」；录像进食期间 0.05–0.08 格 / tick 是吃着走的满速（原版 ×0.2 后约 0.043），不是原地（AC-PA-2③）；份额 AI 助手代定（AC-EAT-MOVE-1） |
| `heal.jump` | 类别 {true 0.7, false 0.3}（0.9.2 第二批 E1，原固定 false） | — | 0 | 作者 11-11 同上；磁带（SMP 局，兵吃东西 1015 tick）腾空 23%、水平速度中位 0.057 格 / tick：用物品时地面移动输入 ×0.2，跳起来才带得动速度；份额 AI 助手代定（AC-EAT-MOVE-1） |
| `heal.facing` | 类别 {toward 0.4, away 0.6}（0.7.9 part 6，原 0.75 / 0.25） | — | 0 | 作者「背对着敌方」；录像 < 10° 4 / 8、> 75° 4 / 8（n = 8）（AC-PA-2③）；份额 AI 助手代定 |
| `mend.kiteJump` | 类别 {true 0.6, false 0.4}（0.9.2 第二批 E2） | — | 0 | 作者 11-11「一边用经验瓶一边跑 / 跑跳拉扯远离」；磁带：作者手持经验瓶时 100% 疾跑、水平速度中位 0.39；份额 AI 助手代定（AC-MEND-KITE-1） |
| `heal.enchantedApple` | 类别 {emergency 0.3, save 0.3, topUp 0.4}（0.7.9 part 6，原各 0.5） | — | 0 | 2026-10-26 作者：有人留着附魔金苹果，有人早早就吃；作者录像满血、吸收 0 时补吸收 5 段 → topUp（AC-PA-2②）；份额 AI 助手代定 |
| `regroup.delay` | 均匀整数 0–20 tick | — | 0 | 设计值（C7）。真人打死目标后多半先看一眼周围再回队；待测：录像按目标死亡到开始朝首领方向移动的 tick 差统计 |
| `idle.style` | 类别 {stand 0.20, lookAround 0.35, walk 0.20, fidget 0.25} | 第一次空闲时（Idle 的随机流）：转移矩阵每行 Dirichlet、打闹频率、反应权重（skills/idle.json） | 0 | 临时设计值（§4.7 Idle）；fidget 是 2026-10-26 加的"小动作多"一端 |
| `knockShare` | Beta(2.5, 1.2)（均值 0.68，5–95% 分位 0.27–0.97，< 0.3 的约 6%）；最好的兵 / 评测台档 3 方钉 0.7 | 持剑、副手不是盾时 `prefs.engage` 剑那一行 疾跑一击 : 跳劈 = p : 1 − p（`share` 段，ResolvedProfile.prefs），AC-WEIGHT-4 每兵倍数照乘 | 九名真人 12–256 次 | 拟真 R1（剑战拟真设计，作者 11-12 同意每兵抽）；不按档 |
| `postHitJump.p` / `.mu` / `.sd` | p ~ Beta(4, 3)（均值 0.57）、mu ~ N(3.5, 0.5) 截到 [1, 7]、sd 固定 1；最好的兵 / 评测台档 3 方钉 p = 0、mu = 3.5 | 判断只在 `Footwork.postHitJump`：跳劈（E3）每次都跳、J = round(mu + sd·N(0, 1)) 截到 [1, 7]；疾跑一击确认命中后尾段按 q = (p − c) / (1 − c)（c = 1 − knockShare）在 J 起跳，总份额约为 p | 九名真人：命中后起跳 36–75%，延迟众数 3–4 | 拟真 R5，接法 AI 助手代定 |
| `bow.meleeWithin` | Uniform(5, 9) 格；最好的兵 / 评测台档 3 方钉 7 | — （BowShot 每 tick：切近战线 = min(meleeCap 12, 习惯 + 目标逼近速度 × switchReact 12)，进近战后退到线外 meleeExit 2 格才回弓） | 0 | 作者 12-03「我们总不能固定七格吧？」同意做法；区间内均匀、反应 tick / 封顶 / 滞回 AI 助手代定（弓切换习惯）；改前全体固定 7（VexBot） |

新叶子可写 `bestBot`：最好的兵（GameTest `bestBot()`，Rng.Centre）取它而不是分布中心，评测台与陪练的档 3 一方同样钉它（`PvpBench.benchHabits`），使档 3 参照兵在拟真追加的每兵习惯上保持验过的现状（作者 11-01）。拟真 R3「不等疾跑续上就出手」是按档的档表（`skills/sprintHit.json` 的 `noResprint`：档 1 0.6、档 2 0.35、档 3 0），不是每兵习惯；R2（提前挥刀分档）作者 11-12 撤回，`attack.clickK.sword` 各档同一个分布。

步态（`gait.*`）与第 2 轮新增的 `knows.*`、`tap.shiftShare` / `tap.shieldShare`、`strafe.adTap.*`、`crit.shieldJump.*` 不写 perUnit，写在各自节点的 `draw` 里，由 `assign/GaitDraw` 用另一条随机流按固定节点顺序（gait → knows → tap → strafe.adTap → crit.shieldJump）抽（同 DescendDraw）：加新节点只追加在后面，不改变已有习惯（含步态前四项）的抽签序列。

截断区间是 AI 助手代定（防极端值），不影响分布主体。类别型写成 `{"dist":"categorical","p":{"back":0.5,…}}`，只能出现在 `perUnit` 里：抽完写回字符串，日志记类别名。

> 已由 docs/design/param_layers.md 取代（待作者批后生效）

**档位抽取（1b 过渡，S3 的 Assignment 接管后删除）**：§9.3 的金字塔分配还没落地，1b 新技能又必须有档（档 0 = 只会基础做法，ATOMS §1），所以在同一个钩子里先做一个只覆盖少数技能的版本：

- 写法：档案习惯 `tier.draw = {pyramid, jitter, skills}`（legacy 档案继承 `_base`）。`HabitDraw` 抽完 perUnit 后，若有 `tier.draw`：底子 base ~ `pyramid`（§9.3 的 1 : 2 : 3 = 55 : 35 : 10），`skills` 里每个技能 t = clamp(base + j + tierShift, 0, maxTier)，j ~ `jitter`（P(−1) = P(+1) = 0.15，AI 助手代定），tierShift 与 maxTier 取该技能 JSON。结果写成习惯树的数值叶子 `tier.<id>`，抽值进 `[habits]` 日志；`/playerecho unit <兵|all> habit tier.<id> <n>` 可强制。
- 覆盖：keepRange、hitSelect、pCrit、backstab、kbDisplacement、hitBait、axeBreak。tierShift：keepRange、axeBreak 为 0，其余五个为 −1（P1 / P2 技巧，普通兵多为档 0）。按上式，档 ≥ 1 约 48%、档 ≥ 2 约 14%；keepRange 档 ≥ 1 约 92%。
- 其余 C5 技能（critTiming、sprintHit、shieldUse、strafe、jumpReset）仍读 L 档，行为不变。没有 `tier.<id>` 的档案（其他原型、测试桩），axeBreak 走 L 档，新技能门控为假。
- 调试：`/playerecho unit <兵|all> pref <偏好表> <候选> <权重>` 改某兵这张偏好表里一个候选的权重（覆盖解析结果，`when` / `byWeapon` 命中哪张都生效），开发服按场景强制选中某技能用。

新增的分布写法（§10.2）：`{"dist":"beta","a":…,"b":…}`、`{"dist":"zeroInflatedBeta","p0":…,"a":…,"b":…}`、`{"dist":"lognormal","median":…,"sigma":…}`（`mu` = ln median）、`{"dist":"bucketPmf","buckets":{"0-2":0.47,…}}`；`exgauss` 加 `"int": true` 表示取整（离散 ex-Gaussian）；分布的数值参数位置都可以写 `{"perUnit": <分布>}`。"12 + N(−0.5, 0.75)"在 JSON 里写成 `normal(11.5, 0.75)`，原式留在 `evidence`。

---

## 9. 档案、原型与分配

### 9.1 档案种类

> 已由 docs/design/param_layers.md 取代（待作者批后生效）

| kind | 用途 | `proficiency` | `jitter` | 被谁使用 |
|---|---|---|---|---|
| `base` | 全局兜底 `_base` | 无 | 无 | 所有档案的链尾 |
| `archetype` | 普通兵的打法原型 | 无（档位由金字塔抽） | 有 | 分配器按势力权重抽 |
| `named` | 具名角色（作者、录像里的真人） | 有（按录像依据填） | 无 | 指定角色 |

`extends` 可跨内容包，按 id 覆盖，后加载的包覆盖先加载的。

### 9.2 原型

> 已由 docs/design/param_layers.md 取代（待作者批后生效）

| 原型 | 状态 | 关键值 |
|---|---|---|
| `_base` | 全局兜底；未测字段取现行代码或 VexBot 值 | crit 0.6 / sprint 0.4；retreatHp、healAt 8/14；eat k 32/16 |
| `crit_timer` | 有据：k = 2 聚类，R² = 0.48，置换 p = 0.024（500 次），逐个剔除 7 次无人换组；n = 4 人（对手A、对手C、对手E、对手G） | crit 0.64；hit 2.12 格、wait 2.93 格；侧移角 66° |
| `sprint_chain` | 有据但口径混杂：低暴击组 3 人里 2 人是粒子口径 | crit 0.08；hit 1.80、wait 2.24；侧移角 87° |
| `shield_wall` | 设计先验，待确认（数据里举盾是独立的一条轴） | extends crit_timer；举盾占比 0.21（对手G 上限） |
| `elytra_mace_raider` | 由作者档案派生，去掉个人癖好；势力权重默认 0 | extends 作者 的习惯；偏左 0.65 → 0.5 并加抖动 |
| `legacy` | 复现现行 `BotUnit`，迁移期所有兵使用 | 现行常数；档位预设 `legacy` |

"游击型"不建：数据里没有对应组，"打完就退"已由 `Skirmish` 命令和 `spacing` 表达（§13-8）。举盾作为独立轴：所有原型的 `shield.raiseFraction` 取全部带盾者中位 0.145，抖动 sd 0.05。

### 9.3 分配（金字塔）

> 已由 docs/design/param_layers.md 取代（待作者批后生效）

```
seed  = hash(worldSeed, unitName, spawnTick)             可复现，写进 UnitRecord
rng   = SplittableRandom(seed)
fac   = factions[faction]
kit   = fac.rankKits[rank]                               军衔第 1 处：选 kit
arch  = weightedPick(fac.archetypes, rng)
habit = jitter(resolveExtends(arch).habits, arch.jitter, rng)   各字段独立抖动，截断到合法范围
sens  = U(0.30, 0.60)
base  = weightedPick(fac.pyramid, rng)                   例 1:2:3 = 55:35:10
base += fac.rankTierOffset[rank] + difficulty.offset     军衔第 2 处：整体加减档
for skill in registry:
    t = base + step(rng, fac.tierJitter)                 多数等于底子，少数 ±1
    t += skill.tierShift                                  高阶技能在普通兵里多为档 0（AI 助手代定）
    tier[skill] = clamp(t, skill.assignMin, skill.maxTier)
kitReach = max 近战触及(kit)
```

- 军衔只在这两行被读到；`Assignment` 是 grep 白名单里唯一的类。
- 具名角色跳过抽取，直接用档案 `proficiency`；难度偏移仍可整体加减。
- `assignMin` 默认 0（严格照 §7.2"截断到阶梯范围"）；只有 `eat` 的 feed 用途设 1（饥饿值是生存底线）。
- `tierShift`（AI 助手代定）：`stunSlam` 无（随 axeBreak 阶梯）、`lungeSwap` −1、`pearlWindBoost` −1、`elytraDive` −1、其余 0。

### 9.4 作者档案与原型的关系

| 用途 | 是否使用作者数据 | 理由 |
|---|---|---|
| 作者自己的具名档案 `作者` | 是 | — |
| 技能阶梯档 2 的核对值 | 是（0.7.9 part 4 起；原"档 3 = 作者"作废；0.8.0 起档 3 = 完美体、先设计档 3 再往下推，作者数据只核对档 2） | 作者 10-29「最高档不是我的分布」「以后我们就把 3 定为完美体」：作者的执行水平 ≈ 档 2（§7.1） |
| 派生原型 `elytra_mace_raider` | 是，默认权重 0 | 只有势力表明确列出时才抽到 |
| `crit_timer` / `sprint_chain` 的拟合 | 否 | ① 作者本地精确到 tick，其他人远端 ±2 tick，测量方式不同；② 打法非典型（鞘翅俯冲锤为主、长矛突进接近、上扔珍珠抢高、斧地面近战、几乎不做跳跃卸力 / 不举盾）；③ 字段按 kit 分开，与其他人没有可比的格子 |

### 9.5 一个档 1 士兵的分配结果

```json
{
  "unit": "NULL_x7Kq2", "faction": "null", "rank": "soldier", "kit": "null:soldier", "seed": 81723,
  "archetype": "sprint_chain", "baseTier": 1, "kitReach": 3.0, "sensitivity": 0.41,
  "tiers": { "aim": 1, "reaction": 1, "critTiming": 1, "sprintHit": 1, "strafe": 2, "shieldUse": 1,
             "axeBreak": 1, "lungeSwap": 0, "pearl": 0, "windJump": 1, "elytraDive": 0, "maceSmash": 1,
             "jumpReset": 1, "eat": 1, "totemSwap": 1 },
  "habits": { "prefs.engage.sword": { "critTiming": 0.09, "sprintHit": 0.91 },
              "prefs.engage.targetBlocking": { "axeBreak": 0.5, "waitOut": 0.5 },
              "prefs.escape": { "pearlThrow:escape": 0.5, "retreat:escape": 0.5 },
              "cooldownPatience": 0.87, "spacing.hitDistance": 1.71, "spacing.waitDistance": 2.31,
              "strafe.angleDeg": 93, "strafe.leftBias": 0.47, "shield.raiseFraction": 0.11,
              "retreatHp": { "enter": 8, "exit": 14 }, "healAt": { "enter": 8, "exit": 14 },
              "eatInterrupt.k": { "golden_apple": 32, "food": 16 } },
  "drawLog": "base=1 (r=0.31<0.55); lungeSwap 1+shift(-1)=0; pearl 1+jitter(-1)=0; strafe 1+jitter(+1)=2"
}
```

怎么读：
- kit 里有 16 颗珍珠，但 `pearl` 档 0，不进任何候选，也不计入"近"。这个兵没有其他逃逸手段，所以残血时"近"永不成立，直接进 HEAL；没空档就回落 ENGAGE（§6.2 推论）。
- critTiming 权重 0.09 < 0.1 × 0.91，按 tree 原规则会被删掉；本稿只按适合度剔除，这个兵仍有 9% 的出手是跳劈（修 `[T1]`）。
- 对手举盾时 50% 切斧（档 1：先切斧、下一 tick 砍）、50% 等盾放下。

---

## 10. 数据文件 schema 与完整示例

### 10.1 目录

按 REALISM §7.2 的现行裁决，档案存放在 `src/main/resources/fakesoldiers/styles.json`（原型和具名角色同一文件）。其余数据文件放在同一目录：

```
src/main/resources/fakesoldiers/
  styles.json        _base、原型、legacy、具名档案（REALISM §7.2 定的路径）
  skills/*.json      每技能一份
  combos.json、situations.json、difficulty.json、factions.json
  kits.json          沿用现格式，加 kitClass
```

按内容包拆成 `content/<pack>/`（core / unstable_smp / replays_2026，具名真人档案做成可选包）是本稿的建议，列在 §13-16；C2–S4 先按上面的单目录落地，内容包阶段（ROADMAP）再迁，迁移只动 `ContentRegistry` 的加载路径。

`kitClass ∈ {sword, axe, mace, spear, crystal, anchor}`：C2 加进 kit 格式（`kits.json` / `NullKits` 现在没有这个字段），`Assignment` 读出写进 `SelfView.kitClass`。crystal、anchor 没有对应技能，档案里这两项保留但不加载（§1.2）。

`ContentRegistry` 加载时校验：JSON schema；引用存在性（技能、习惯键、物品选择器、最优值名）；档位表覆盖 0..maxTier；情境候选都存在；`prefs` 键属于候选表；`when.if` 键属于桶变量集合；`critRatio` 与 `prefs.engage` 不重复。任何错误都拒绝本次加载，保留旧注册表。

### 10.2 `skills/<id>.json`

| 字段 | 必填 | 说明 |
|---|---|---|
| `id`、`purposes`、`channels` | 是 | `channels` 是声明，Java 时间线写未声明通道时单测失败 |
| `ladder` | 否 | 共享另一技能的阶梯（`stunSlam` → `axeBreak`） |
| `maxTier`、`assignMin`、`tierShift` | 是 / 否 / 否 | |
| `tier0Fallback` | 否 | 档 0 时以同一权重替换成的朴素技能 |
| `band` | 否 | 按用途的 band，缺省 MAIN；ESCAPE 用途自动为 ESCAPE |
| `range` | 否 | 按用途的有效距离 |
| `countsForNear` | 否 | 缺省 true |
| `tiers` | 是 | 每档 `null`（不会）或 `{method, purposes?, params}`；含 `L` |
| `optimum` | 否 | 最优值；推导不出时 `"UNMEASURED"`，引用它的档位用 `fallback` 并报警告 |
| `signature` | 否 | 录像检测模式 |
| `evidence`、`status` | 是 | |

分布写法：`{"dist":"fixed","v":7}`、`{"dist":"uniform","lo":2,"hi":5,"int":true}`、`{"dist":"normal","mu":0,"sd":1.5}`、`{"dist":"exgauss","mu":3.5,"sigma":0.6,"tau":0.8,"lo":1,"hi":40}`、`{"dist":"empirical","values":{"2":2,"3":99},"n":148}`、`{"dist":"bernoulli","p":0.95}`；C5 加 `beta`、`zeroInflatedBeta`、`lognormal`、`bucketPmf` 和参数位置的 `perUnit`（§8.6）。

```json
{
  "id": "critTiming", "purposes": ["ATTACK"], "channels": ["JUMP", "MOUSE_L", "HOTBAR", "MOVE_PLANAR"],
  "maxTier": 3, "tier0Fallback": "plainHit",
  "tiers": {
    "0": null,
    "1": { "method": "jumpThenHit", "jumpLead": {"dist": "uniform", "lo": 3, "hi": 10, "int": true},
           "cooldownDelay": {"dist": "empiricalScaled", "from": "3", "iqrScale": 2.6, "medianShift": 3}, "status": "外推，待测" },
    "2": { "method": "cooldownCountdown", "jumpLead": {"dist": "normal", "mu": 7, "sd": 1, "int": true},
           "cooldownDelay": {"dist": "empiricalScaled", "from": "3", "iqrScale": 1.6, "medianShift": 2}, "status": "外推，待测" },
    "3": { "method": "cooldownCountdown", "jumpLead": {"dist": "fixed", "v": 7},
           "cooldownDelay": {"dist": "quantiles", "p25": 0, "p50": 1, "p75": 12, "n": 139},
           "evidence": "作者剑相邻命中间隔 − 满冷却；117/139 来自 08-10 一个录像", "status": "有据" },
    "L": { "method": "legacy", "riseTicks": "RISE_TICKS", "abortAfter": 12, "status": "现行" }
  },
  "signature": { "anchor": "sound:attack.crit by self",
                 "features": { "cooldownDelay": "tick(anchor) - tick(prev swing) - fullCooldown(held)" } },
  "evidence": "REALISM §7.1b 暴击阶梯；research §2.1", "status": "档 3 有据"
}
```

```json
{
  "id": "axeBreak", "purposes": ["ATTACK"], "channels": ["HOTBAR", "MOUSE_L", "LOOK"], "maxTier": 3,
  "tiers": {
    "0": null,
    "1": { "method": "swapThenHit" },
    "2": { "method": "sameTick", "sameTickProb": {"dist": "bernoulli", "p": 0.6}, "status": "外推，待测" },
    "3": { "method": "sameTick", "sameTickProb": {"dist": "bernoulli", "p": 0.85},
           "evidence": "作者木桩同 tick 切斧出手 84.6%（n=156）", "status": "有据（木桩）" },
    "L": { "method": "legacy" }
  },
  "signature": { "anchor": "sound:shield.break by self", "features": { "swapOffset": "tick(equip main=#axe) - tick(anchor)" } }
}
```

```json
{
  "id": "stunSlam", "ladder": "axeBreak", "purposes": ["ATTACK"], "channels": ["HOTBAR", "MOUSE_L", "LOOK"], "maxTier": 3,
  "tiers": {
    "0": null, "1": null, "2": null,
    "3": { "gapTicks": {"dist": "empirical", "values": {"2": 2, "3": 99, "4": 44, "5": 3}, "n": 148},
           "landingCheck": {"dist": "bernoulli", "p": 0.0},
           "evidence": "作者木桩，按效果计时；31% 挥锤前已落地", "status": "有据（木桩）" },
    "L": { "gapTicks": {"dist": "fixed", "v": 1}, "landingCheck": {"dist": "bernoulli", "p": 0.0}, "status": "现行 MaceFighter.smash" }
  },
  "acceptance": { "dummySmashHitRate": 0.47, "n": 317 },
  "signature": { "anchor": "sound:shield.break by self", "features": { "gap": "tick(sound:mace.smash near tgt) - tick(anchor)" }, "window": 6 }
}
```

```json
{
  "id": "lungeSwap", "purposes": ["APPROACH", "CHASE", "ESCAPE"], "channels": ["HOTBAR", "MOUSE_L", "LOOK"],
  "maxTier": 3, "tierShift": -1,
  "range": { "APPROACH": [3.0, 30.0], "CHASE": [6.0, 48.0], "ESCAPE": [0.0, 6.0] },
  "tiers": {
    "0": null,
    "1": { "method": "holdSpearFullCharge", "rttTicks": {"dist": "fixed", "v": 1} },
    "2": { "method": "sameTickSwap", "sameTickProb": 1.0, "rttTicks": {"dist": "fixed", "v": 1}, "status": "失手见 skills/mace/quickSwap.json lungeClickEarly" },
    "3": { "method": "sameTickSwap", "sameTickProb": 1.0, "rttTicks": {"dist": "fixed", "v": 1}, "status": "完美体" }
  },
  "signature": { "anchor": "sound:lunge_*",
                 "features": { "swapOffset": "tick(equip main=#spear) - tick(anchor)", "carrier": "equip.main at tick(anchor)-3" },
                 "tierRule": "swapOffset ∈ [-2,0]（远端）或 = 0（本地）→ sameTickSwap；持矛 > 30 tick → hold" }
}
```

```json
{
  "id": "aim", "model": "rateLimit",
  "tiers": {
    "1": { "yawMax": 32, "pitchMax": 20, "e0Deg": {"dist": "lognormal", "median": 20}, "tauTicks": 7, "status": "外推，待测" },
    "2": { "yawMax": 32, "pitchMax": 20, "e0Deg": {"dist": "lognormal", "median": 12}, "tauTicks": 4, "status": "外推，待测" },
    "3": { "yawMax": 32, "pitchMax": 20, "e0Deg": {"dist": "lognormal", "median": 7.7}, "tauTicks": 2,
           "evidence": "e0 = 作者木桩 player_attack 中位（n=179）", "status": "e0 有据；tau 待拟合" },
    "L": { "model": "legacyNoise" }
  },
  "idle": { "yawMax": 14, "pitchMax": 9, "evidence": "VexBot 闲时缓动" },
  "sensitivity": { "dist": "uniform", "lo": 0.30, "hi": 0.60, "quantum": "(s*0.6+0.2)^3*8*0.15", "status": "范围 AI 助手代定" }
}
```

```json
{
  "id": "reaction",
  "base": { "observe": 1, "interp": 1 },
  "tiers": {
    "1": { "simple": {"dist": "uniform", "lo": 4, "hi": 5, "int": true}, "judge": {"dist": "uniform", "lo": 4, "hi": 5, "int": true} },
    "2": { "simple": {"dist": "uniform", "lo": 3, "hi": 4, "int": true}, "judge": {"dist": "uniform", "lo": 3, "hi": 5, "int": true} },
    "3": { "simple": {"dist": "uniform", "lo": 2, "hi": 3, "int": true}, "judge": {"dist": "uniform", "lo": 2, "hi": 4, "int": true} }
  },
  "alt": { "exgauss": { "3": {"mu": 3.5, "sigma": 0.6, "tau": 0.8}, "2": {"mu": 4, "tau": 1.5}, "1": {"mu": 5, "tau": 3},
                        "status": "research §2.1 文献值；超出 B1 的 2–5 tick，默认不用（§13-2）" } },
  "status": "B1 裁决范围内 AI 助手代定分档"
}
```

### 10.3 `styles.json`

> 已由 docs/design/param_layers.md 取代（待作者批后生效）

叶子字段完整形态 `{value, n?, raw?, parent?, kappa?, evidence?, status}`；下文示例为可读只写 `value` 层和必要的 `status`。

```json
{
  "schema": 1,
  "profiles": {
    "_base": {
      "kind": "base", "status": "全局兜底",
      "habits": {
        "cooldownPatience": 0.9, "tap": "w",
        "sprintHit": { "releaseAt": 0.85, "hitAt": 0.95 },
        "strafe": { "reversalTicks": [8, 20], "leftBias": 0.5, "angleDeg": 70 },
        "jumpReset": { "use": 0.5, "triggerHitsInRow": 2 },
        "shield": { "raiseFraction": 0.145, "preRaiseDistance": 4.5, "faceDot": 0.5 },
        "spacing": { "hitDistance": 2.2, "waitDistance": 3.0 },
        "retreatHp": { "enter": 8, "exit": 14 }, "healAt": { "enter": 8, "exit": 14 },
        "heal": { "moveWhileEating": "back", "gapDistance": 12 },
        "eatInterrupt": { "dist": 3.5, "k": { "golden_apple": 32, "food": 16 } },
        "escapeExtraTrigger": { "hitsInRow": 4 },
        "select": { "cutFrac": 0.25, "commitment": 0.3, "failCooldown": 10 }
      },
      "prefs": {
        "engage":   { "w": { "critTiming": 0.6, "sprintHit": 0.4, "plainHit": 0.05 },
                      "when": [ { "if": { "targetBlocking": true, "airborne": true }, "w": { "stunSlam": 1.0, "axeBreak": 0.5, "maceSmash": 0.3 } },
                                { "if": { "targetBlocking": true }, "w": { "axeBreak": 1.0, "waitOut": 0.3 } } ],
                      "status": "现行 RNG.nextInt(10) < 6；举盾桶为设计值" },
        "escape":   { "w": { "pearlThrow:escape": 0.5, "windJump:escape": 0.3, "lungeSwap:escape": 0.2,
                             "webPlace:webSelf": 0.1, "webPlace:webEnemy": 0.1, "windChargeShot:escape": 0.1, "retreat:escape": 0.2 }, "status": "设计值" },
        "heal":     { "w": { "eat:heal": 1.0, "retreat:gap": 0.5 }, "status": "设计值" },
        "approach": { "w": { "arcApproach": 0.6, "lungeSwap:approach": 0.2, "windJump:approach": 0.1,
                             "elytraDive": 0.3, "pearlWindBoost:approach": 0.05, "crossbowVolley": 1.0, "keepRange": 1.0, "eat:buff": 0.1 },
                      "status": "设计值；弩两项只在有弩时门控为真" },
        "chase":    { "w": { "pursue": 1.0, "lungeSwap:chase": 0.3, "pearlThrow:chase": 0.2, "elytraDive": 0.3,
                             "pearlWindBoost:chase": 0.1, "crossbowVolley": 1.0 },
                      "status": "设计值；地形手段在 Pursue 内部" },
        "idle":     { "w": { "followSlot": 0.7, "wander": 0.2, "eat:feed": 1.0, "eat:buff": 0.0 } }
      }
    },

    "legacy": {
      "kind": "archetype", "extends": "_base", "status": "复现现行 BotUnit / Survival / MaceFighter 常数",
      "habits": {
        "jumpReset": { "use": 1.0 }, "shield": { "preRaiseDistance": 4.5, "faceDot": 0.5 },
        "strafe": { "reversalTicks": [8, 20], "keepDistance": [2.4, 3.0] }, "sprintHit": { "wtapTicks": 3 },
        "select": { "cutFrac": 0.0, "commitment": 0.0, "failCooldown": 0 }
      },
      "prefs": {
        "engage": { "w": { "critTiming": 0.6, "sprintHit": 0.4 }, "when": [ { "if": { "targetBlocking": true }, "w": { "axeBreak": 1.0 } } ] },
        "escape": { "w": {} }, "heal": { "w": { "eat:heal": 1.0 } }
      }
    },

    "crit_timer": {
      "kind": "archetype", "extends": "_base",
      "status": "有据（research §2.2）；n = 4 人",
      "habits": {
        "spacing": { "hitDistance": 2.12, "waitDistance": 2.93 },
        "strafe":  { "angleDeg": 66, "leftBias": 0.50, "reversalTicks": [3, 9], "status": "换向只代表 对手A（n=319）" },
        "cooldownPatience": 0.89
      },
      "prefs": { "engage": { "byWeapon": { "sword": { "critTiming": 0.64, "sprintHit": 0.36 } },
                             "status": "组内个体差异测不出（τ²≈0），收缩到组均值" } },
      "jitter": { "prefs.engage.byWeapon.sword.critTiming": { "sd": 0.03, "status": "设计下限" },
                  "spacing.hitDistance": { "sd": 0.15 }, "spacing.waitDistance": { "sd": 0.14 },
                  "strafe.angleDeg": { "sd": 8 }, "strafe.leftBias": { "sd": 0.05 }, "shield.raiseFraction": { "sd": 0.05 } },
      "evalTargets": { "sprintAtHit": { "value": 0.36, "note": "验收目标，不是参数" } }
    },

    "sprint_chain": {
      "kind": "archetype", "extends": "_base",
      "status": "有据但口径混杂（3 人中 2 人粒子口径）",
      "habits": { "spacing": { "hitDistance": 1.80, "waitDistance": 2.24 },
                  "strafe": { "angleDeg": 87, "leftBias": 0.47, "reversalTicks": [3, 12] } },
      "prefs": { "engage": { "byWeapon": { "sword": { "critTiming": 0.08, "sprintHit": 0.92 },
                                           "hand":  { "critTiming": 0.08, "sprintHit": 0.92 } }, "status": "待确认（口径混杂）" } },
      "jitter": { "spacing.hitDistance": { "sd": 0.2 }, "strafe.angleDeg": { "sd": 10 }, "shield.raiseFraction": { "sd": 0.05 } },
      "evalTargets": { "sprintAtHit": { "value": 0.47 } }
    },

    "shield_wall": {
      "kind": "archetype", "extends": "crit_timer", "status": "设计先验，待确认",
      "habits": { "shield": { "raiseFraction": 0.21, "preRaiseDistance": 4.5 } }
    },

    "elytra_mace_raider": {
      "kind": "archetype", "extends": "作者", "status": "作者派生；势力权重默认 0",
      "habits": { "strafe": { "leftBias": 0.5 } },
      "jitter": { "strafe.leftBias": { "sd": 0.05 }, "spacing.hitDistance": { "sd": 0.15 } },
      "dropProficiency": true
    }
  }
}
```

作者档案（同在 `styles.json`；内容包阶段迁到可选包）：

```json
"作者": {
  "kind": "named", "extends": "_base", "status": "部分有据",
  "proficiency": {
    "aim":            { "tier": 3, "evidence": "瞄准误差 7–9°（木桩）" },
    "critTiming":     { "tier": 3, "evidence": "剑满蓄力 0.88（n=186），间隔 1.04× 满冷却（n=139）" },
    "sprintHit":      { "tier": 3, "evidence": "空手疾跑击退后重新疾跑 0.79，中位 8 tick（n=282）" },
    "axeBreak":       { "tier": 3, "evidence": "木桩同 tick 切斧 84.6%（n=156）；StunSlam 木桩 smash 命中 47%（n=317）" },
    "lungeSwap":      { "tier": 3, "evidence": "291 次突进中 114 次同 tick 切矛；79/81 为 Lunge III" },
    "elytraDive":     { "tier": 3, "evidence": "真人锤砸 216 次，87% 前置鞘翅，落地命中 89.4%" },
    "maceSmash":      { "tier": 3, "evidence": "同上" },
    "windJump":       { "tier": 2, "status": "待确认", "evidence": "风弹 611 次中 58.4% 自弹；最优间隔未测，定不了档 3" },
    "pearlWindBoost": { "tier": 1, "status": "待确认", "evidence": "只确认垂直上扔（52%，n=269）" },
    "pearl":          { "tier": 2, "status": "待确认", "evidence": "角度误差未测（~104 次上扔珍珠可补）" },
    "shieldUse":      { "tier": 2, "status": "待确认", "evidence": "举盾样本 77% 来自一个录像" },
    "jumpReset":      { "tier": 1, "status": "待确认", "evidence": "基本不做（2.0%，n=1,556），会不会无法判断" },
    "eat":            { "tier": 3 },
    "totemSwap":      { "tier": 3, "evidence": "图腾后 87% 在 200 tick 内重新上图腾" },
    "reaction":       { "tier": 3 }, "strafe": { "tier": 3 }
  },
  "habits": {
    "cooldownPatience": { "byWeapon": { "sword": 0.88, "axe": 0.93, "hand": 0.99 } },
    "sprintHit": { "resprintRate": { "hand": 0.79, "sword": 0.48, "axe": 0.56 }, "status": "待确认（启发式未校准）" },
    "strafe": { "lateralFraction": { "hand": 0.70, "sword": 0.68, "mace": 0.50 }, "reversalTicks": { "hand": [9, 13] },
                "leftBias": { "hand": 0.52, "mace": 0.65, "axe": 0.58 } },
    "jumpReset": { "use": 0.02 },
    "shield": { "raiseFraction": 0.084, "preRaiseDistance": 5.8, "raiseDurationTicks": 18, "status": "待确认" },
    "spacing": { "hitDistance": { "hand": 1.93, "sword": 1.74, "mace": 1.85, "spear": 4.24 },
                 "waitDistance": { "hand": 3.49, "sword": 3.92, "mace": 3.37 } },
    "healAt": { "byKit": { "mace": { "enter": 13.1, "exit": 19.1 }, "axe": { "enter": 19.2, "exit": 20 },
                           "spear": { "enter": 17.3, "exit": 20 }, "crystal": { "enter": 10.0, "exit": 16 },
                           "anchor": { "enter": 6.9, "exit": 12.9 } },
                "status": "enter 有据；exit = enter + 6 封顶 20，AI 助手代定" },
    "retreatHp": { "enter": 8, "exit": 14, "status": "待确认：录像测不出，沿用现行值" },
    "heal": { "moveWhileEating": "strafe", "status": "36.8% 在 6 格内开吃" },
    "eatInterrupt": { "k": { "golden_apple": null, "food": null }, "status": "待测（805 次进食可补算）；null = 继承 _base" },
    "lungeSwap": { "carrier": "minecraft:wind_charge", "status": "部分有据" },
    "elytraDive": { "chestSwapBeforeLanding": true, "evidence": "滑翔中主手拿胸甲 62.5%（n=22,780）" },
    "combo": { "lungeStunSlam": { "use": 0.0, "status": "真人局 0 次；木桩 1 次" },
               "windJumpPearl": { "use": 0.4, "status": "待确认" } },
    "mainWeapon": { "byKit": { "mace": "#axe", "sword": "#sword" }, "status": "地面以斧近战" }
  },
  "prefs": {
    "engage": {
      "byWeapon": { "sword": { "critTiming": 0.59, "sprintHit": 0.41 },
                    "axe":   { "critTiming": 0.42, "sprintHit": 0.58 },
                    "hand":  { "critTiming": 0.08, "sprintHit": 0.92 } },
      "when": [
        { "if": { "targetBlocking": true, "airborne": true }, "w": { "stunSlam": 0.036, "maceSmash": 0.964 },
            "status": "无数据：空中不能等盾，替代项为 maceSmash；份额借下一行；会但不爱用" },
        { "if": { "targetBlocking": true }, "w": { "axeBreak": 0.036, "waitOut": 0.964 }, "n": 56,
          "status": "待确认：对手举盾 56 次切斧 2 次；破盾 6 次 0 次接锤" },
        { "if": { "airborne": true, "kitClass": "mace" }, "w": { "maceSmash": 1.0 },
          "status": "空中锤套只有锤砸一个候选；主手占比（斧 42.6% / 锤 24.9%）不是选择份额，不写" }
      ]
    },
    "approach": { "w": { "arcApproach": 0.6, "lungeSwap:approach": 0.0, "eat:buff": 0.5 },
                  "status": "非锤套的接近；eat:buff 0.5 = 锤套 50% 满血开吃金苹果（开战前叠吸收），只写这一处" },
    "phase":    { "ascend": { "w": { "elytraDive:ascend": 0.87, "windJump:ascend": 0.065, "arcApproach": 0.065 },
                              "n": 216, "status": "有据（maceOpener）；跳落暂并入 arcApproach" } },
    "chase":    { "w": { "lungeSwap:chase": 0.5, "pearlWindBoost:chase": 0.3, "pursue": 0.2 },
                  "status": "方向有据（≥1/4 突进 > 10.8 格；52% 珍珠为上扔），份额 AI 助手代定" },
    "escape":   { "w": { "pearlThrow:escape": 0.4, "windJump:escape": 0.3, "retreat:escape": 0.3 },
                  "groups": { "displace": ["pearlThrow:escape", "windJump:escape"] }, "renorm": "flat",
                  "status": "珍珠 37% 为拉开（n=200 有落点）；份额 AI 助手代定；groups 仅在作者启用 nested 时生效" }
  },
  "evalTargets": { "maceOpener": { "value": { "elytraDive": 0.87, "windJump": 0.065, "drop": 0.065 }, "n": 216 },
                   "approachSpearShare": { "value": 0.387, "note": "偏好 + 时间线运行的结果，只作验收" } }
}
```

对手C（属 `crit_timer` 组，单录像，κ = 30）：

```json
"对手C": {
  "kind": "named", "extends": "crit_timer", "status": "待确认（单录像 mcbi.top 07-29T08_52，音效覆盖 31%）",
  "proficiency": {
    "axeBreak":   { "tier": 3, "status": "待确认", "evidence": "完整三切 1 次（真人，击杀），斧→锤 3 tick" },
    "lungeSwap":  { "tier": 2, "status": "待确认", "evidence": "突进 45 次中同 tick 切矛 8 次（远端 ±2 tick）" },
    "windJump":   { "tier": 2, "status": "待确认", "evidence": "smash 54 次中 27 次风弹起手" },
    "critTiming": { "tier": 3, "status": "待确认", "evidence": "剑满蓄力 0.89（n=28）" },
    "shieldUse":  { "tier": 2, "status": "待确认" }
  },
  "habits": {
    "spacing": { "hitDistance": 2.13, "waitDistance": 3.03, "n": 168 },
    "shield":  { "raiseFraction": 0.08, "preRaiseDistance": 2.63, "n": 60 },
    "healAt":  { "enter": 9.46, "exit": 15.46, "n": 27, "status": "待确认" },
    "lungeSwap": { "carrier": "minecraft:wind_charge", "evidence": "三切实例载体为风弹（n=1）" },
    "combo": { "lungeStunSlam": { "use": 0.1, "status": "待确认：n=2（含 1 次不可证实）" } }
  },
  "prefs": {
    "engage":   { "byWeapon": { "sword": { "critTiming": { "value": 0.631, "raw": 0.62, "n": 26, "parent": 0.64, "kappa": 30 },
                                           "sprintHit": 0.369 } } },
    "phase":    { "ascend": { "w": { "windJump:ascend": 0.5, "arcApproach": 0.5 }, "n": 54, "evidence": "maceOpener 风弹 27 / 其他 27" } },
    "escape":   { "w": { "pearlThrow:escape": 0.6, "retreat:escape": 0.4 }, "status": "待确认：交战珍珠 16 次，撤 5 / 进 1" }
  }
}
```

### 10.4 `factions.json`

> 已由 docs/design/param_layers.md 取代（待作者批后生效）

```json
{
  "schema": 1,
  "factions": {
    "null": {
      "archetypes": { "crit_timer": 0.45, "sprint_chain": 0.35, "shield_wall": 0.20, "elytra_mace_raider": 0.0, "legacy": 0.0 },
      "pyramid": { "1": 55, "2": 35, "3": 10 },
      "tierJitter": { "down": 0.15, "same": 0.70, "up": 0.15 },
      "rankKits": { "soldier": "null:soldier", "general": "null:general", "commander": "null:commander" },
      "rankTierOffset": { "soldier": 0, "general": 0, "commander": 1 },
      "status": "金字塔、抖动、军衔偏移取 REALISM §7.2 示例值（待定）；原型权重 AI 助手代定"
    }
  },
  "migration": { "archetypes": { "legacy": 1.0 }, "difficulty": "legacy", "note": "S3 之前所有兵用这一组" }
}
```

### 10.5 `styles.draft.json` → `styles.json` 的导入规则

导入由 `tools/style/import_draft.py`（S4 提交）完成，全部 8 人（作者、对手C、对手A、对手B、对手D、对手E、对手F、对手G）都转进 `styles.json`，不手抄。

| draft 字段 / 形态 | 导入为 |
|---|---|
| `extends: {value, status}`（对象） | `extends: value`（字符串），`status` 进叶子的 `status` |
| `critRatio`（pooled） | `prefs.engage.byWeapon.<武器>` 的 critTiming : sprintHit |
| `critRatio.mcbi_0810` / `ngranked_1019`（按录像分） | 只取 pooled；按录像的值写进 `raw` |
| `critRatio.hpAbove8` / `hpAtMost8`（对手E） | `when: [{if: {hpBand: high}}, {if: {hpBand: low}}]`；8 与该档案 `healAt.enter` 不同时照实标注口径 |
| `spacing.engageDistance` | `spacing.waitDistance`（同义改名） |
| `strafe.lateralFraction` | `strafe.angleDeg`（§8.1 换算）；`angularSpeedDegPerSec` → `evalTargets` |
| `shield.carryFraction` | `evalTargets`（kit 选择用，不是习惯） |
| `shield.raiseOnApproach`、`raiseDurationTicks` | `habits.shield.*` |
| `tap.sRate` | `habits.tap.mode` 的类别权重 |
| `totemResponse.*` / `totem.pops` | `habits.totem.reequipDelay`；吃 / 扔珍珠倾向进 `justPopped` 桶 |
| `terrain` | `habits.terrain.willingness` |
| `pearl.neutral`、`pearl.upwardThrow` | `prefs.phase.ascend` 的 `pearlWindBoost:ascend` 权重（锤套）；其余 kit 进 `prefs.chase` |
| `pearl.aggressive` | `prefs.engage` 的 `pearlThrow:engage` 权重 |
| `windCharge.atOpponent` | `windChargeShot:attack` 权重 |
| `spearLunge.useForTravel` | `prefs.idle` 的 `lungeSwap:travel` 权重 |
| `spear.holdRatio` | `habits.lungeSwap.methodPref.hold` |
| `maceOpener.*` | `prefs.phase.ascend`；`axeBreakThenMace` → `prefs.phase.strike.axeBreak` |
| `itemByPhase.*`、`maceOpener.fallHeightMedian` | `evalTargets`（验收目标，不是参数） |
| `healAt.splash`（对手A） | 保留不加载（§1.2；用药技能见 pvp_skills_0806 §1） |
| `healAt.crystal` / `anchor` | 保留不加载 |

导入后跑 §10.1 的加载校验；任何 draft 字段没有对应行时导入脚本报错，不静默丢弃。

---

## 11. 现有行为到模块的映射与迁移步骤

### 11.1 `BotUnit`

| 现有 | 新位置 | 备注 |
|---|---|---|
| `findTarget`（最近敌人 / hunt） | `TargetSelector`（§6.10，C5）；`Hunt` 命令 | C5 起保持目标、按分段概率换；锤兵默认新挂载见 MACE §10 |
| `close` 滞回（≤ 5 进 / > 8 出）与 `shooter = rank == GENERAL && !close` | `CrossbowVolley` 门控：快捷栏有弩、有烟花；APPROACH / CHASE 候选 | 删掉军衔判断 |
| `Survival.offhand` | `TotemSwap`（REFLEX）+ `EquipmentNormalizer` 的副手不变量 | 反应进 `reaction` / `totemSwap` 档位 |
| `heal \|\| feed` 抢先返回 | HEAL 情境 + IDLE 的 `eat:feed` | lowFallback 给出"没空档就近战" |
| 无目标跟随 / 闲逛 | IDLE：`followSlot`、`wander` | |
| `Survival.pillar` | `Pursue` 内部（B3） | 已改为路径步骤调用（docs/NAVIGATION.md §8） |
| 跳跃卸力（`freshHit` 起跳） | `JumpReset` | C5 起预判模型（§7.2 J）：`use` 每兵抽，准 / 早 / 晚按档 |
| SKIRMISH 打完后撤 | `Skirmish` 命令 + `Retreat` | 阵型不再写进出手代码 |
| 不在触及内时接近 | `ArcApproach`（Formation 给接近点） | |
| 对手举盾切斧 | `AxeBreak` | |
| `critPlan` 6:4 | Selector 在 `critTiming` / `sprintHit` 间抽 | 抽签时机不变（每次出手后）；随机源改每兵 |
| `RISE_TICKS`、`ticksToReady`、`ticksToFall` | `CritTiming` 时间线；函数移到 `Mechanics` | |
| `critWait > 12` 放弃 | `CritTiming` 的 I4 | |
| `WTAP_TICKS`、命中后 `tap()` | `SprintHit`（出手前续疾跑 + 命中后尾段，§7.2 S） | 尾段节奏改读每兵习惯 |
| `guard` | `ShieldUse`（PARALLEL）+ `ShieldReact`（REFLEX）+ 仲裁器 lookahead | |
| `strafeAround` | `Strafe` 控制器 | |
| `track` / `aim` / `canHit` | `WorldTape` + `AimTrack` + `WorldQuery.crosshairOn` | |
| `followPoint` / `approachPoint` | `Formation` 命令的几何函数 | |
| `move`（挖 / 铺） | `mech/TerrainTools` | 已改走 `Navigator`（docs/NAVIGATION.md） |

### 11.2 `Survival`

| 现有 | 新位置 |
|---|---|
| `observe`（`freshHit`、`maxHit`） | 快照自身事件 |
| `stillEating` / `startEating` / `cancelEating` | `Eat` 时间线（C6 起士兵 / 将军走 `Eat`；`Survival.heal` / `feed` 只剩重锤手 / 指挥官的 `MaceFighter` 在用，P2 删） |
| `heal` 滞回（≤ 8 / ≥ 14） | `healAt`、`retreatHp`（legacy 都是 8/14） |
| `gap`（6 格外，或 3.5 格外且对手 hurtTime ≥ 5） | `eat:heal` 的适合度 |
| 食物 3.5 格内且吃不到 16 tick 放下 / 金苹果吃完 | `Eat.onSituationChange`，k 与距离来自档案 |
| `backOff` | `heal.moveWhileEating = back`（`EatMove`） |
| `feed`（12 格内不吃） | `eat:feed` 门控 |
| `place` / `pillar` / `bridge` / `mine` / `bestTool` | `mech/TerrainTools` |
| `wander` | `Wander` |

### 11.3 `MaceFighter`

`MaceFighter` 仍在用 `setVelocity`（风弹起跳、空中修正落点、俯冲起飞）、`equipStack`（凭空换鞘翅）、`startGliding`、直接生成烟花实体，违反 §2。拆模块必须同时改成真物品、真按键（P2），不把违规行为原样搬进新模块。

| 现有 | 新位置 | 合规改法 |
|---|---|---|
| 只在地面吃 | `eat:heal` 门控要求不在滑翔；空中步骤 `AT_STEP_END`、≤ 3 tick（§6.6） | — |
| `tickGround`：d > 12 或 dy > 5 → 俯冲 | `elytraDive` 候选，适合度含此距离条件 `[T3]` | — |
| `tickGround`：d < 4.5 → 风弹起跳 | `windJump:height`，适合度按 `minSafe` 算 `[X7]` | — |
| `windPogo` | `WindJump` 时间线 | 用真风弹；删 `setVelocity` 与手放粒子 / 音效 |
| `tickPogo` 空中修正 | `MaceSmash` 空中阶段按 WASD | 删 `setVelocity` |
| `startDive` / `tickDive` / `landDive` | `ElytraDive`（选鞘翅格 → 右键互换 → 起跳 → 空中空格滑翔 → 烟花右键 → `ElytraFlight` → 换回胸甲 → 锤） | 删 `equipStack` / `startGliding` / 生成实体 |
| `smash`（`stunPending`） | `StunSlam` / `MaceSmash` | 已走动作队列，基本合规 |

### 11.4 迁移提交

验证分两段（修 `[X6]`；对审查 E34、E35）：

- **C1–C4：影子模式（shadow mode）比对**。legacy 技能直接调 Minecraft，在 JUnit 里跑不了；开服回放又受世界非确定性影响（对手、网络、实体顺序），逐 tick 必然漂移。所以同一 tick 里旧路径照常写 `BotInput`，新路径只产出 Intent、不生效，由仲裁器结果与旧路径写下的 `BotInput` 字段（含动作队列种类）逐字段比较，差异写日志。验收：固定场景（剑盾对打、地形追猎、回血、锤）各跑 6000 tick，差异为 0。
- **C5 起：JUnit 黄金测试**。被测技能此时已是纯 Java。`GoldenRecorder` 记录每 tick 的 `Snapshot`、每次 RNG 调用（调用点 + 返回值）、Intent 输出；之后的纯重构提交在 JUnit 里回放快照与 RNG（`Rng` 换回放桩），输出必须逐 tick 相同。输出相同则对打强度按构造不变。
- **RNG 前提**：现有 RNG 是全局、不带种子的 `private static final Random RNG = new Random()`（BotUnit.java:43、Survival.java:37、NullArmy.java:55、NullStrike.java:48、NullIds.java:26），所有兵共享，抽签顺序取决于遍历顺序。所以 C0.5 先把它们换成可注入的 `Rng`，保持全局单例和原调用顺序；C5 把战斗抽签改成每兵 `SplittableRandom`，抽签序列必然变，**C5 不是纯重构**，在 C5 重新录黄金数据，C5 自身只用影子模式 + 对打验收。
- **C5 的随机源（2026-10-25 定稿）**：每名士兵 / 将军一条战斗流 `Rng.seeded(hash(兵 UUID, 出兵 tick))`，供技能抽签、选择器、`TargetSelector`、`perUnit` 习惯抽取和留在 legacy 段里的战斗抽签（游击后撤时长、弩手横移、齐射容忍度）使用；闲逛、散布点、名字等非战斗抽签留在全局 `GlobalRng`。**C5 起不再要求与旧代码的 RNG 调用顺序一致**：兵与兵之间不共享序列，同一兵内的调用顺序随技能拆分改变，旧代码当对照跑时也不回放抽值（C4 的 `Echo` 只保留给仍是旧代码的副手段）。可复现性改为"同种子 + 同快照序列 → 同输出"（§12.1"可复现"），黄金数据在 C6 开工前录。

对打 16 局对 VexBot perfect 作为冒烟，报告胜场和 Wilson 95% 区间，< 12/16 时停下排查（16 局只能发现大幅回退：真实胜率从 1.0 掉到 0.75 时仍有约 63% 的概率 ≥ 12 胜）。基线：提交 a1d43cf 剑盾对 VexBot perfect 8-0。

| # | 提交 | 改动 | 行为 | 验收 |
|---|---|---|---|---|
| C0 | `brain: core types + unit tests` | `core`、`skill` 骨架；`build.gradle` 加 `testImplementation 'org.junit.jupiter:junit-jupiter:5.x'` 与 `test { useJUnitPlatform() }`（现在没有 `src/test`，也没有 junit 依赖）；`checkBrainPurity` 任务（扫 `brain/core`、`brain/skill`、`brain/control` 源码中的 `import net.minecraft`、`Rank`、`NullArmy`、角色名 / 势力名），挂到 `check`；不接线 | 无变化 | `./gradlew test check` 通过 |
| C0.5 | `refactor: injectable RNG` | 五处全局 `Random` 换成可注入 `Rng`，仍是全局单例、调用顺序不变；`Rng` 支持记录模式（调用点 + 值） | 无变化 | 对打 16 + 审计 |
| C1a | `brain: wire BrainSystem for NullArmy (shadow)` | `BrainSystem` 接 `NullArmy.tick`；零延迟快照；三个 legacy 技能整块包住 `BotUnit.melee`、`Survival.heal/feed`、`Survival.offhand`（内部仍直调 BotInput；新路径影子运行）；`ActionReport` | 无变化 | 影子比对差异 0；对打 16 + 审计；分段计时上报 |
| C1b | `brain: take over MaceFighter registry (shadow)` | `MaceFighter` 不在 `NullArmy` 里，由 `PlayerEcho.FIGHTERS` 管理、从 `PlayerEcho.tick` 驱动（PlayerEcho.java:54、234）；把两个注册表统一到 `BrainSystem`，`LegacyMace` 包住 `MaceFighter.tick` | 无变化 | 影子比对差异 0（锤场景） |
| C2 | `brain: content registry + legacy profile` | `src/main/resources/fakesoldiers/` 下的数据文件、kit 加 `kitClass`、`legacy` 档案、L 档；现有常数改为从数据读 | 无变化 | 档案解析值与旧常数逐项相等；影子比对 |
| C3 | `brain: arbiter owns BotInput` | legacy 技能改写 Intent；捆贪心；lookahead；LOD 回填（§2.5） | 无变化 | 影子比对（此后旧路径只作对照）；对打；审计 |
| C4 | `skills: reflexes` | 拆出 `TotemSwap`、`ShieldReact`、`JumpReset`、`EquipmentNormalizer`（legacy 下只有副手不变量） | 无变化 | 影子比对 |
| C5 | `skills: melee + strafe; per-unit RNG` + `targeting` + `jumpReset predictive` | 拆 `LegacyMelee` 的触及内近战 → `CritTiming`、`SprintHit`（含命中后尾段）、`AxeBreak`、`PlainHit`、`Strafe`、`ShieldUse`、`AimTrack`；Selector 接管 `critPlan`；战斗 RNG 改每兵；`HabitDraw` 抽 perUnit 习惯（§8.6）；`TargetSelector`（§6.10）取代每 tick 求最近；`JumpReset` 预判模型（§7.2 J）；出手 k 抖动。接近、游击后撤、弩、闲逛仍在 legacy 段（C7 / C8 拆）；重锤手不动 | **会变**：出手节奏、疾跑重置、跳跃卸力、换目标都按拟合分布改 | 每个技能时间线、选择器、`TargetSelector` 分段、分布抽样的 JUnit；影子比对只在 legacy 段单独决策的 tick 比；开发服：约 6 兵对若干目标 + 对 VexBot perfect 2 局，审计 0，报服务端拟人指标（§12.2）；黄金数据 C6 前录 |
| C6 | `situation layer: heal/feed + EatInterrupt` | 拆 `LegacySustain`；LOW 分支、lowFallback、I3。落地：`Brain` 每 tick 分类写进快照；`skill/sustain/Sustain`（LOW 分支 + 进食槽）+ `Eat`（时间线、EatInterrupt）+ `control/EatMove`；回血习惯每兵抽（§8.6）；`Survival.heal` / `feed` 只剩 `MaceFighter` 用 | **会变**：回血线、边吃边动的方式每兵不同；默认 k 复现现行 | 黄金测试（习惯钉现行值时逐 tick 相同）+ 回血场景；AC 见 验收记录（AC-C6-*） |
| C7 | `command layer` | 阵型 / hunt / skirmish / follow / 待命 `Hold` 移入命令层（`brain/core/CommandLayer`，§6.7）；追击后归队 `REGROUP`；首领目标先验与小队喊话进 `TargetSelector`（§6.10） | 阵型几何、Hold、Hunt、游击后撤无变化（黄金测试）；**会变**：失去目标后先停 `regroup.delay` 再归队、首领不在时去其最后位置、首领先验获取范围见 §3.9、被打时喊话 | 黄金测试 + 目测阵型（日志阵位）；AC 见 验收记录（AC-C7-*） |
| C8 | `skills: crossbow; drop rank checks` | 将军弩改 kit 门控 | 无变化 | 黄金测试 + grep 不到 `Rank`（白名单除外） |
| T1 | `tools/style: detect + fit` | 拟建 `tools/style/detect.py`、`fit_tiers.py`、`fit_styles.py`，输入 `tools/replay` 的逐 tick JSONL；字段表 `tools/style/SCHEMA.md` 也尚未创建。待办统一见 `开发清单` | 不影响模组 | 在作者木桩录像上复现 triple_swap 的 StunSlam gap 分布 |
| P2a | `P2: WindJump + MaceSmash with real wind charges` | 规格与提交拆分见 `docs/MACE.md` §11.1（P2-1 … P2-6）；P2a = P2-3 | **会变**（锤兵可能变弱） | 验收记录 AC-P2-* |
| P2b | `P2: ElytraDive with real elytra + fireworks` | 同上；P2b = P2-4、P2-5；`MaceFighter` 不在 P2 删，留作 `legacy on` 的强度对照，C9 删 | **会变** | 同上 |
| S1 | `skills: StunSlam, LungeSwap, SpearPoke, WaitOut, combos, maceCombo phases` | 新技能 + 连招 + 阶段槽 | legacy 权重 0 时不触发 | §12.2"技能标定"（木桩 StunSlam smash 命中率）+ LungeSwap 同 tick 率（T1 检测器量）+"退化" |
| S2 | `skills: Pearl, PearlWindBoost, Retreat, Buff, WebPlace, WindChargeShot, KeepRange` | | 同上 | §12.2"退化"+"档 0" |
| B1a | `B1: WorldTape + perception delay + EventLatch` | 快照读 t−d；反应按档；HIT_BY 锁存、注意到才换目标；斧破盾按举盾动画 + r_judge；副手习惯挂点（§3.7） | **会变**（慢 3–7 tick） | 验收记录 AC-B1-* |
| B1b | `B1: AimModel + sensitivity` | 视角经 AimModel（Fitts 主运动，无硬上限，§3.7.3）；首次误差 + 修正；灵敏度量化 | **会变**；WindJump / PearlThrow / WebPlace 的转头暴露适合度随之改变 | 验收记录 AC-B1-*；P2、S2 落地时重报命中率 |
| S3 | `assign: pyramid + archetypes` | 势力权重从 legacy 切到原型；档 1 先按 §7.1 校准 | **会变** | 金字塔统计；同场两原型可分辨 |
| S4 | `profiles: named` | `tools/style/import_draft.py` 把 draft 8 人全部转进 `styles.json`（§10.5）；`elytra_mace_raider` | 新增 | 加载校验通过；具名复现 |
| C9 | `cleanup: delete legacy paths` | 删 legacy 技能和 L 档 | 无变化（对 S3 后的默认） | 对打 + 审计 |

- 原计划 P2a / P2b 排在 B1b 之前；实际 B1b 已先上线（0.4.0），P2 排在 ROADMAP §8 第 5 步，`WorldQuery.turnTicks` 的第一个调用方是 `WindJumpSmash` 的转头暴露（`MACE.md` §4.2.2）。

C1–C8 完成后 `legacy` 档案随时可切回，作为强度对照基线。

### 11.5 其他现有类

| 现有 | 新位置 | 备注 |
|---|---|---|
| `Staging.keepStill`（直接 `setVelocity`，Staging.java:113） | 命令 `Hold` 下不按键 | 违反 §2，P2b 一并改 |
| `StrikeJob` / `NullStrike` 待命 / 出兵（`DEPLOY_TAG`） | 待命 = 命令 `Hold`（占全部通道、REFLEX 除外）；出兵 = 撤销 `Hold` | C7 已移：`CommandLayer.hold`，`NullArmy.release` 撤销 |
| `Hostility`（敌我） | `SnapshotBuilder` 调用它决定 `targets` 里放谁 | 它是队伍数据，不是身份；只影响"谁是目标"，不进 `Snapshot` 其他字段。列入 §2.4 身份隔离表 |
| `NullIds`、`NullStrike` 的全局 RNG | C0.5 换成可注入 `Rng` | 不参与战斗抽签的保持全局 |

---

## 12. 验收

### 12.1 不开服（JUnit）

| 测试 | 内容 | 对应修补 |
|---|---|---|
| 纯度 | `core` / `skill` / `control` 无 `net.minecraft`、`Rank`、`NullArmy`、角色名 / 势力名 | §2.4 |
| 仲裁器 | band 顺序；捆原子：构造 `TotemSwap` 抢 HOTBAR，`LungeSwap` 的 MOUSE_L 必须一起作废；三捆交叉时无半赢；未申请通道默认值 | `[T5]` |
| 盾 / 攻 | 确定时刻：T−1 松盾、T−5 拒举盾；依赖对手时刻：先松后打；出手被 `DROPPED_USING` 时重试不错位 | `[D1]` |
| 选择器统计 | 权重 0.6 / 0.3 / 0.1 抽 10⁵ 次，频率 ± 0.01；**权重 0.036 的候选在另一项 0.964 时频率落在 0.036 ± 3σ**；去掉一项后重新归一 | `[T1][U2]` |
| 剔除 | 适合度 < cutFrac × max 才剔除；权重不影响剔除 | `[T1]` |
| 失败冷却 | 门控通过、第 0 步失败的技能不会每 tick 被重抽 | `[X5]` |
| 情境滞回 | hp 在 8–14 间来回不抖；珍珠冷却期间"近"不翻转；有效距离边界 ±1.5 不抖；切矛不改变距离段 | `[X2][T2]` |
| 残血无逃逸 | 没有可用逃逸动作时不进 ESCAPE；HEAL 无空档时回落 ENGAGE；`Retreat` 拉不开则 FAILURE 回落；珍珠档 0 的基础动作照 `ATOMS.md` | `[X1]` |
| 清理 | ElytraDive 被 I4 中止后胸甲换回；Pearl / Eat 让出后主手回到主武器；落地前 5 tick 胸甲不变量以 REFLEX 生效 | `[X3]` |
| 物品耗尽 | 最后一颗风弹后 LungeSwap 切回主武器；矛断后攻击不记 SUCCESS；进食物品用完时 Eat FAILURE 不卡死 | `[X4]` |
| 转头暴露 | 对手贴身时背向珍珠、近距风弹跳适合度为 0 | `[X7]` |
| 命令 | 交战中 `Formation` 不占 MOVE_PLANAR；Skirmish 后撤窗口内不进 APPROACH；5 格处作者档案不起飞 | `[U3][T3]` |
| 加载校验 | prefs 键不在候选表 → 加载失败；`critRatio` 与 prefs 重复 → 失败；`when` 替换语义 | `[X8]` |
| 分配 | 金字塔 55:35:10 抽 10⁴ 个，比例 ± 0.01；`tierShift`、军衔偏移、截断 | |
| 可复现 | 同 seed、同快照序列 → 同 Intent 序列 | |
| 影子 / 黄金 | C1–C4 影子比对差异 0；C5 重录后 C6–C8 逐 tick 相等 | `[X6]` |
| 节奏 | 给定 `prevAttack` 桶的转移矩阵，抽 10⁵ 次，经验转移矩阵每格 ± 0.02 | 审查 A1 |
| 被连击进逃逸 | `hitsInRow` 达到阈值且 `near` → ESCAPE；无逃逸手段时不进 | 审查 A6 |
| 回血拉开 | `gapDistance = 12`：先 `retreat:gap` 到 12 格再吃；`gapDistance = 0`（legacy）与现行 `gap()` 一致；拉不开时退回 `gap()` | 审查 A5 |
| 命令下自保 | 执行 `TntBreach` 时对手贴身且冷却将满，兵能举盾 | 审查 A4 |
| 连招打断 | 俯冲中血量掉到逃逸线：≤ 3 tick 内进入 ESCAPE，胸甲换回；目标消失立即 FAILURE | 审查 A2 |
| 阶段槽 | 锤套 kit 下拉升槽按 `prefs.phase.ascend` 抽；回边次数 ≤ `maxLoops`；非锤套不启用 | 审查 A3 |
| LOD | 每 4 tick 决策的兵在中间 tick 不丢接管（`active()` 非 null），不重复出手 | 审查 D32 |
| 导入 | draft 每个字段都有导入规则，缺规则即报错；8 人全部通过加载校验 | 审查 C22、C23 |

### 12.2 开发服

| 项 | 做法 | 通过条件 |
|---|---|---|
| 对打 | 发版批次对 VexBot perfect 2 局 | 完成、异常与审计违规为 0；胜负与伤害照报（`工程说明` §2、§6） |
| 物理审计 | `PhysicsAudit` 四场景：剑盾对打、地形追猎、跳劈、锤（P2 后） | 0 违规 |
| 摔落 | 现有用例 | 与原版一致 |
| 技能标定 | 档 3 兵对木桩（副手举盾）、风弹起跳 | StunSlam smash 命中率与作者 47%（n = 317）对比，照实报告 |
| 退化 | 拿走长矛 / 锤 / 珍珠 | 对应技能不出意图；三切退化为 StunSlam；ESCAPE 份额按重新归一 |
| 档 0 | 背包有珍珠、原子 `pearlThrow` 档 0 | 按 `ATOMS.md` 基础做法执行；现有可测入口见 `DESCEND.md` §5 |
| 档 1 校准 | 相邻档各 ≥ 20 局 | 照报胜负与动作误差分布，不以胜率调通过线（`开发路线` §7） |
| 性能 | 100 个交战兵（先把 `MAX_UNITS` 改可配置），spark | `brain.*` p95 ≤ 5 ms/tick |
| C5 拟人指标 | `/playerecho dev human` 与 `habit` 调试；按兵和总体统计重置、出手、换目标、卸力、回血 | 各指标口径与现行判定统一见 `验收记录`（AC-C5 / C6 / B1 各条），结果见 `工程说明` §6；不再复制旧换目标验收线 |

### 12.3 拟人度（research §3，B1 之后启用）

1. **仪器一致**：兵的对局用真人客户端旁观录 Flashback，走同一个 `tools/replay` 解析器和同一套 `signature` 检测器。
2. **逐字段距离**：连续量 W1，比例绝对差 + Wilson 区间，类别 TV。合格带用真人两两之间的距离分布（7 人，21 对）：≤ 中位数合格，≤ p90 可接受。
3. **专项指标**：近战中不转头的 tick 占比（作者 29.6%）；|Δyaw| 的 p95 / p99（作者 25.6° / 46.9°）；灵敏度格点残差；出手间隔离散度；反应时间是否有长尾。
4. **C2ST**：2 s 窗口、约 20 个特征，按录像分组交叉验证，AUC ≤ 0.6 记为难以区分。
5. **盲评**：混入真人片段，人工判断。
6. **正交性**：只改 `critTiming` 权重 → 只有暴击比例变；只把某技能从档 3 降到档 1 → 执行指标变差、使用频率不变（降到档 0 除外）。
7. **档案可分辨**：同 kit 同场景，两档案各 ≥ 10 局，C2ST AUC ≥ 0.8。
8. **具名复现**：作者档案对木桩，`maceOpener` 的 TV < 0.1。
9. **权重反推（utility）**：用兵自己的 `UtilityTrace`（可选集合 + 选择）跑 `fit_styles.py` 的 Luce MLE，应还原档案里写的权重（每项误差 < 2σ）。这同时验证"拟合公式和运行公式同形"。

---

## 13. Objections

正文按现行裁决写。以下是我认为该改、或需要作者裁决的地方，每条给推荐默认值；默认值都已在正文实现为开关或数据字段，裁决后只改数据。

| # | 涉及裁决 | 意见 | 推荐默认 |
|---|---|---|---|
| 1 | B1 转头上限 32°/tick、20°/tick | 与作者数据冲突（转动 tick 的 p99 47°，最大 178.5°，> 32° 占 3.1%，n = 229,453，混有木桩和鞘翅段），也与 §2"完全照原版客户端"冲突（客户端没有上限）。建议换成 Fitts 时长 + 终点误差 ∝ 幅度 + 灵敏度量化。保留 32° 不算越界，因为它只会比真人慢 | 保留 32° / 20°（`aim.model = rateLimit`）；`FittsAim` 已实现，裁决后改一个字段 |
| 2 | B1 反应"2–5 tick 按难度" | 文献表明反应时间右偏（ex-Gaussian），"发呆"主要来自长尾；均匀分布不像人。作者木桩判断性反应 p25 已是 5.25 tick（n = 106），档 3 的判断反应放进 2–4 tick 比真人快。ex-Gaussian 会给出 > 5 tick 的值，超出裁决范围 | 均匀分布（§7.2 表 R）；`reaction.alt.exgauss` 已写好 |
| 3 | §7.1"每个通道各取优先级最高的一条" | 同 tick 多通道动作会错位：`TotemSwap` 拿走 HOTBAR 后，LungeSwap 仍拿到 MOUSE_L，结果拿着图腾格按左键。三份提案都加了捆。仲裁器仍不含技能逻辑 | 采用捆贪心（§5.3） |
| 4 | §7.1a"情境适合度 × 档案偏好权重" | 乘法在拟合时会把适合度算两次；乘法加按总分剔除还会抹掉"会但不爱用"。本稿解释为：适合度只做过滤（剔除），权重决定抽签 | 按本稿解释 |
| 5 | §7.1a 的树 | 没覆盖"残血、敌人近、没有可用逃逸"：按字面"近"不成立，会贴脸吃苹果。本稿补了 lowFallback（ESCAPE → HEAL（需空档）→ ENGAGE）、HEAL 用独立的 `healAt` 线、`Retreat` 不计入"近"。属于结构补充 | 采用 |
| 6 | §7.1a"缺物品时按原权重重新归一" | 替代品份额会分错：缺珍珠时它的份额应主要转给风弹（同为位移逃逸），现行规则按比例分给所有剩下的选项 | 支持 `groups` + `renorm: nested`，默认 `flat`（现行规则） |
| 7 | §7 表 `cooldownPatience` 为习惯 | 一半是技能：8 名真人满蓄力出手率都在 0.85–0.98。本稿限定为"想等到的蓄力"目标值，时机误差放进 `critTiming` 档位 | 字段名不变，含义按本稿；建议改名 `cooldownTarget` |
| 8 | §7.2 原型名（守时暴击、连砍压制、盾墙、游击） | 只有前两个有数据支持（k = 2，p = 0.024，n = 7）。盾墙标设计先验；游击不建（数据无对应组，由 `Skirmish` + `spacing` 表达）。另：§7.1 禁止按军衔给原型，指挥官拿锤套时只能用默认锤用法；合规替代是按 kit 给原型权重 | crit_timer / sprint_chain / shield_wall(先验)；按 kit 给权重暂不加 |
| 9 | §7.1b 把 StunSlam 放在斧破盾档 3 | research 给 StunSlam 单独阶梯（档 2 众数 4 tick），照 §7.1b 时档 2 的"会接但慢"表达不出来 | 照 §7.1b（`ladder: axeBreak`）；要分开只改 `stunSlam.json` 一个字段 |
| 10 | §7.1b"档 0 = 不出意图" vs 阶梯表"暴击档 0 = 随手砍"、"重锤当普通武器砍" | 两句字面冲突。本稿加 `tier0Fallback`：档 0 时以同一权重换成 `plainHit` | 采用 |
| 11 | §7"熟练度与习惯两条轴正交" | 人群里两者可能相关。可选：只在出兵分配时把偏好权重乘 (0.6 + 0.4·tier/3) 再归一，行为代码不变。这会改变"完全独立"的表述 | 不加 |
| 12 | §7.1b"每个技能写成一条按键时间线" | 侧移、持续瞄准、鞘翅飞行、寻路、边吃边走位是每 tick 闭环控制，写成固定时间线会失真 | 做成控制器，时间线可调用（§4.5） |
| 13 | 现有验收"8 局" | 8 局检测力很低（8-0 对 4-4 的 Fisher 双侧 p ≈ 0.08）。纯重构改用逐 tick 黄金测试作主判据，对打作冒烟 | 黄金测试 + 16 局报告 |
| 14 | 快照不含对手血量 | 原版客户端看不到别人血量，所以不给。若服务器常开血量显示（记分板），可以加回 | 不给 |
| 15 | WindJump 同 tick 选格 + 右键 | 客户端右键分支的包序未逐行核对 | 待核对前按同 tick 写，必要时改两步（差 1 tick） |
| 16 | REALISM §7.2 存放路径 `src/main/resources/fakesoldiers/styles.json` | 长期目标是内容包（ROADMAP）：具名真人档案公开发布需许可，应能单独拿掉；按 `content/<pack>/` 拆开后，`extends` 跨包覆盖。正文按裁决的单文件路径落地（§10.1） | 现阶段照裁决；内容包阶段迁到 `content/<pack>/` |
| 17 | triple_swap §3.1"下落且 fall 达标时 StunSlam 优先"（仲裁器确定性优先级） | 确定性优先会让作者"对举盾目标 0.036 切斧 / 接锤"在兵身上变成每次都接锤，丢掉"会但不爱用"；而且仲裁器按通道分配，不适合做技能间取舍。正文改为按 prefs 权重抽（§4.7 StunSlam）。triple_swap 是研究稿不是作者裁决，但偏离要说出来 | 按权重抽；想恢复确定性优先时，把该桶写成 `{stunSlam: 1}` 即可，不改结构 |

不用新录像就能补、能把若干"待测"变"有据"的三项：作者约 104 次上扔珍珠的角度误差（→ `pearl` 档 3）；作者 vy 分档移植到远端重算 对手A 的跳跃卸力（→ `jumpReset`）；805 次进食统计中断阈值 k（→ `eatInterrupt.k`）。

---

## 审查记录

第二轮完整性审查（41 条）的处理。代码引用已逐条核对：全局 RNG（另发现 NullIds.java:26、NullStrike.java:48 两处同型）、`PlayerEcho.FIGHTERS`（:54）、`BotInput.active()` stamp > 2（:118）、`release()` 不清动作队列（:96）、`Staging.keepStill` 的 `setVelocity`（:113）、无 `src/test` 与 junit、`tools/` 下无 `style/`、kit 里无药水和蛛网，均属实。

| # | 处理 | 落点 / 理由 |
|---|---|---|
| A1 节奏 | 采纳 | 桶变量加 `prevAttack`（§3.1、§8.2）；作者 53.5% 与空手份额 0.92 口径冲突（平稳分布推出 P > 1），转移矩阵标待测，不硬填 |
| A2 连招每 tick 可打断 | 采纳，选 (a) | 空中步骤改 `AT_STEP_END` 且 ≤ 3 tick，目标消失走 I4（§6.6）；照 REALISM 裁决，不需要新 objection |
| A3 阶段槽 | 采纳 | §6.8 `phaseGraphs.maceCombo` + §6.9；`maceOpener` 移到 `prefs.phase.ascend` |
| A4 自保优先于命令 | 采纳（两种修法都用） | `ShieldUse` 威胁时升 REFLEX（§5.2）；`TntBreach` 只在放置 / 点火 tick 申请 MOUSE_R / HOTBAR（§6.7） |
| A5 回血先拉开 12 格 | 采纳，选两步 | HEAL 改顺序执行（§6.3、§3.5）；legacy `gapDistance = 0` 复现现行 |
| A6 被连 4 下 | 采纳 | §6.1 分类伪码与 `hitsInRow` 定义 |
| A7 存放路径 | 采纳 | 正文改回 REALISM 路径（§10.1），`content/<pack>/` 进 §13-16 |
| A8 PearlEngage | 采纳 | `Purpose.ENGAGE`、`pearlThrow:engage`（§4.7、§6.8） |
| A9 B4 / B3 条目 | 部分采纳 | 只在 §1.2 定挂载点（`MaceThreatReact`、`TargetSelector`、`SwimToShore`、`Surround`）；规格不写，B4 / B3 不属于本稿的技能与习惯架构 |
| B10 蛛网 | 采纳 | `WebPlace` 类与阶梯（§4.7）；kit 无蛛网，门控恒假 |
| B11 地形三项 | 采纳推荐项 | 从 CHASE 候选删掉，作为 `Pursue` 参数（§6.7、§6.8） |
| B12 spearPoke | 采纳 | §4.7 规格，共享 `lungeSwap` 阶梯 |
| B13 长矛常持 | 采纳，选习惯字段 | `lungeSwap.methodPref`（§4.7、§7.2 N、§8.1），不另设 `lungeSwap:hold` 候选：hold 是做法不是用途 |
| B14 矛 → 锤收尾 | 采纳 | `combos.lungeSmash`；`finisherOrder` 映射（§4.6） |
| B15 triple_swap 习惯 | 采纳 | `window` 可读 habit 分布；`slamSetup` → `phase.ascend`；`.use` 由加载器翻译（§4.6、§8.2） |
| B16 攻击性风弹 | 采纳 | `WindChargeShot`（§4.7） |
| B17 喷溅药水 | 部分采纳 | 不建 `ThrowPotion`（当时 kit 不含药水）；在 §1.2 标不在范围，导入时保留不加载；kit 已有药水后的用药技能见 pvp_skills_0806 §1 |
| B18 吃东西习惯 | 采纳 | `heal.facing / jump / shieldInterleave`，交替规则写在 §4.7 |
| B19 下坠槽 | 采纳 | `lungeSwap:descend`、`elytraDive:descend`（含两段式）进 §6.9 |
| B20 eat:buff | 采纳 | 删 `habits.buff`，份额只在 `prefs.approach`；补门控（§4.7） |
| B21 keepRange | 采纳 | §4.7 规格，与 `crossbowVolley` 由装填状态互斥 |
| C22 无消费方字段 | 采纳 | §8.1 补字段；§10.5 导入规则逐项映射 |
| C23 另 6 人档案 | 采纳 | S4 用 `import_draft.py` 全量导入（§10.5、§11.4） |
| C24 tools/style 不存在 | 采纳 | 新提交 T1（§11.4），§1.2 标明现在不存在 |
| D25 escapeRange | 采纳 | §6.2 列全，各技能表补 |
| D26 kitClass | 采纳 | §10.1 定义，C2 加进 kit；crystal / anchor 不加载 |
| D27 Purpose 枚举 | 采纳 | §2.3 全集，JSON 用小驼峰 |
| D28 hpBand | 采纳 | §6.1 统一定义为 `lowH` |
| D29 StunSlam 取舍 | 采纳 | 空中桶 `waitOut` 换 `maceSmash`（无数据，§4.7、§8.5、§10.3）；偏离 triple_swap §3.1 进 §13-17 |
| D30 axeReaction | 采纳 | = `reaction.judge`（§4.2 注释） |
| D31 快照字段 | 采纳 | §3.1 补 `hitsInRow`、`fireworkBoostLeft`、`prevAttack`、`justPopped`、`kitClass` 及计算；`freshHit` 原本已在表里，只补了定义 |
| D32 LOD 掉控 | 采纳 | §2.5 每 tick 仍 `release()`，只回填移动与视角，不回填动作 |
| D33 release 语义 | 采纳 | §5.1 改成字段级语义 |
| E34 RNG | 采纳 | C0.5 可注入 RNG；C5 标为非纯重构并重录 |
| E35 legacy 不纯 | 采纳 | C1–C4 改影子模式，黄金测试从 C5 起 |
| E36 MaceFighter 注册表 | 采纳 | 拆 C1a / C1b |
| E37 未映射的类 | 采纳 | §11.5；`Hold` 命令；`Hostility` 进身份隔离表 |
| E38 JUnit 基础设施 | 采纳 | C0 写明依赖与 `checkBrainPurity` 任务 |
| E39 S1 / S2 正向验收 | 采纳 | §11.4 引用 §12.2 对应条目 |
| E40 P2 与 B1b 次序 | 采纳 | §11.4 注明 B1b 前 `turnTicks` 按无上限估计，B1b 后重报 |
| F41 作者问题的落地步骤 | 采纳 | §8.3 第 6 条 CHASE / ESCAPE 判定与 n ≥ 30 门槛；§1.1 指向 |

没有整条驳回的意见。部分采纳的三条（A9、B13、B17）理由见上表。

---

## 14. §13 的裁决（2026-10-25，AI 助手代定，均可回滚，只改数据或开关）

依据：作者已定的原则"兵完全照原版客户端"（REALISM §2）与"熟练度按技能分档"（REALISM §7.1b）。凡与这两条直接相关的，按原则推出；其余按推荐默认。

| # | 裁决 | 理由 |
|---|---|---|
| 1 | 去掉 32°/20° 硬上限，`aim.model = fitts` + 灵敏度量化 | 原版客户端没有转头上限；作者数据 p99 47°、最大 178.5° |
| 2 | 反应时间用 ex-Gaussian，参数按技能档位表 | 照真人分布；"2–5 tick"是旧草案，不是作者裁决 |
| 3 | 仲裁器按捆分配（§5.3） | 防止拿错格出手；仲裁器仍不含技能逻辑 |
| 4 | 适合度只做过滤，权重决定抽签 | 保住"会但不爱用" |
| 5 | 采用 lowFallback 与 `Retreat` | 补"残血、敌近、无逃逸手段"的空洞 |
| 6 | 默认 `renorm: nested`，替代品先组内归一 | 缺珍珠时份额优先转给风弹等同组选项 |
| 7 | `cooldownPatience` 改名 `cooldownTarget`，时机误差进 `critTiming` 档位 | 一半是技能 |
| 8 | 原型：`crit_timer`、`sprint_chain`（有据）+ `shield_wall`（先验） | 数据只支持 2 类 |
| 9 | 连招由原子动作组成，不单独分档 | 原裁决已被 `ATOMS.md` §1–§3 取代 |
| 10 | 技巧可用 `tier0Fallback` 回落 | 原子档 0 与连招门槛以 `ATOMS.md` 为准，此条不再解释为禁用物品 |
| 11 | 不加熟练度—偏好耦合 | 两轴保持独立 |
| 12 | 侧移、持续瞄准、滑翔、寻路、边吃边走位做成连续控制器 | 闭环控制写成固定时间线会失真 |
| 13 | 重构对照与发版验证 | 任务 / 发版两级流程统一见 `工程说明` §2，旧 16 局要求不再适用 |
| 14 | 快照不含对手血量 | 原版客户端看不到 |
| 15 | WindJump 先按同 tick 写，实现时核对右键包序 | 待核 |
| 16 | 现阶段单文件路径，内容包阶段迁到 `content/<pack>/` | 与 ROADMAP 一致 |
| 17 | StunSlam 与其他打击按权重抽，不设确定性优先 | 保住"会但不爱用" |

B1 落地时（2026-10-26）对上表的补充裁决写在 §3.7.5（32° 上限的作者数据对照、连续 / 离散分开延迟、准星不延迟、副手习惯、斧破盾按举盾动画）。
