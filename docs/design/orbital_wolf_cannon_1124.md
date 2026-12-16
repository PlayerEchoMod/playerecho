# Wemmbu 轨道炮 & FlameFrags 狼炮（玩家钓竿 + AutoSkills 能力）

> 依据：作者 2026-11-24 需求（「Wemmbu 的轨道炮和 FlameFrags 的狼炮」「注意物品名字-耐久-附魔的细节，然后 lets go，不需要 Stasis Rod」）与 `JamatoP 首领行为设计` §扩展点。

## 1. 物品外观规范（严格对齐 `SpokeSupplies.orbitalRod` / `MobOrbital.rod()`）

- **基底物品**：`Items.FISHING_ROD`
- **自定义名**：纯文本 `Text.literal(...)`，不设颜色/斜体覆盖，按原版铁砧改名斜体显示：
  - 穿刺炮：`Stab Shot`
  - 核爆炮：`Nuke Shot`
  - 狼炮：`Wolf Cannon`
- **耐久**：`DataComponentTypes.MAX_DAMAGE = 64`，`setDamage(60)`（剩余 4 耐久，一次性使用，成功发射后在非创造模式损毁并播放原版物品损坏音效）。
- **附魔与光效**：**无附魔、无光效**——主动移除 `DataComponentTypes.ENCHANTMENTS` 与 `DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE`。
- **自定义 NBT（`DataComponentTypes.CUSTOM_DATA`）**：
  - 轨道炮：`playerecho_orbital_cannon` = `"stab"` 或 `"nuke"`
  - 狼炮：`playerecho_wolf_cannon` = `true`，`playerecho_wolf_count` = `40`（1..120）
- **物品说明（接入 `SpecialItemText`）**：
  - Stab Shot：`模式 穿刺炮（垂直钻地）`、`主手右键方块 呼叫打击`、`一次性 成功发射后损坏`
  - Nuke Shot：`模式 核爆炮（同心环洗地）`、`主手右键方块 呼叫打击`、`一次性 成功发射后损坏`
  - Wolf Cannon：`狼群 ×<count>（狼铠 · 力量II / 速度II / 抗火）`、`主手右键方块 投放`、`一次性 成功投放后损坏`
- **不做 Stasis Rod**。

## 2. Wemmbu 轨道炮（`OrbitalCannon.java`）

- **入口**：在 `NullStrike.onUseItem` 与 `UseBlockCallback` 中拦截主手 `OrbitalCannon.isRod(stack)`（不抛鱼钩，返回 `ActionResult.SUCCESS`）。
- **瞄准**：对准星做 `200` 格方块射线（`player.raycast(200, 0, false)`）；未指到方块时 actionBar 提示「请对准目标方块」，**不消耗钓竿**。
- **纯原版实体，无多余特效**：全部生成原版 `TntEntity`（causing entity 设为施法者），不加自定义粒子或额外音效。
- **手感来源**：对齐地图 `orbital_strike_improved` 数据包；两种模式都在发射那一 tick 全部生成，不排队。
- **Stab Shot（穿刺炮）**：目标列 `(tx + 0.5, y, tz + 0.5)`，`y` 取 `targetY - 100 .. targetY + 10` 中严格位于世界上下界之间的每一格，各一发静止 TNT，引信 `2`。
- **Nuke Shot（核爆炮，NUKE10_1213）**：
  - 出处：作者 12-13「顺带一提我们的轨道炮可能也需要更新：这是真实大小」「10 环，而且 tnt 有点散布」。此前是数据包 nuke2 档（5 环，速度到 1.0，151 发，落点半径约 33 格）；数据包 nuke3 档是 7 环到 1.4，作者给的节目画面是 10 环。
  - 形状数字只在 `common/src/main/resources/fakesoldiers/orbital_cannon.json` 的 `nuke` 段（`OrbitalCannon.nuke()` 读，缺键直接报错，代码里没有默认值）：`height 40`、`fuse 80`、`rings 10`、`perRing 60`、`speedStep 0.2`、`minOffsetDeg 1`、`maxOffsetDeg 5`。
  - 在目标上方 `height` 格同一点（`min(世界顶 - 2, targetY + height)`）生成：中心 1 发静止，第 `r` 环（`r = 1..10`）60 发水平放射（`vy = 0`），速度 `0.2r`，第 `j` 发基准角度 `6°·j`。共 `1 + 10 × 60 = 601` 发。
  - 12-15 修订。各环半径固定，中心不动。每发在基准角上独立等概率选左或右，偏移量在 1° 至 5° 间均匀抽取。偏移可超过半个间隔，相邻两发可能交换顺序。更换种子只改变角度。
  - 落点（原版 TNT：每 tick 先重力 `vy -= 0.04`、再移动、再 `× 0.98` 阻力，着地后水平再 `× 0.7`）：从 39–40 格高落下都在第 52 tick 着地，水平飞行距离 `= v × Σ_{k<52} 0.98^k = v × 50 × (1 − 0.98^52) ≈ 32.5v`，着地后滑行到第 80 tick 再加约 `0.8v`。各环（速度 0.2–2.0）着地半径约 `6.5、13.0、19.5、26.0、32.5、39.0、45.5、52.0、58.5、65.0` 格，引爆时约 `6.7 … 66.6` 格。
  - 引信统一 `80`，同一 tick 生成 → 601 发同一 tick 在目标平面引爆（与原来一致，不错峰）。作者 12-13「允许卡顿」：保留同 tick 起爆。rc.42 开地形破坏的独立测试连续三轮起爆 tick 用时分别为 1885.0、686.8、628.1 ms，飞行 tick 中位数分别为 13.07、7.97、6.17 ms。旧版 301 发实测（BENCH 环境 `ac_orbital_nuke_perf`，破坏地形开，两次运行各 3 发、每发 1 个样本，机器负载不同、含 JIT 预热与炸坑后地形）起爆那一 tick 的服务器用时 374–1460 ms；按环分 6 tick 起爆（中心引信 80、第 r 环 80 + ⌈r / 2⌉）的对照实验单 tick 峰值 95 ms（1 个样本），未采用。
- **破坏地形**：两种模式的 TNT 都带 `OrbitalCannon.TAG`；`TntEntityMixin` 只对带标记的 TNT 把爆炸来源类型经 `ExplosionRules.orbitalType` 映射（开发者面板「爆炸破坏」→「TNT 轨道炮破坏地形」，默认开 = 跟随 tntExplodes；关 = 只伤实体、不破坏方块），掉落物开关同样生效。玩家放的原版 TNT 不受影响（panel_rules 守则 14）。
- **生命周期**：无跨 tick 状态；`RuntimeState` 停服时清掉测试读的 `OrbitalCannon.last`。

## 3. FlameFrags 狼炮（`WolfCannon.java`）

- **入口**：在 `NullStrike.onUseItem` 与 `UseBlockCallback` 中拦截主手 `WolfCannon.isRod(stack)`。
- **瞄准**：对准星做 `128` 格方块射线；未指到方块时 actionBar 提示「请对准目标方块」，不消耗钓竿。
- **生成与武装**：
  - 在目标方块周围按扩散圆环（半径 `2.0..5.5`）生成 `count` 只（默认 `40`，范围 `1..120`）原版 `WolfEntity`，寻找安全站立高度（避免卡方块窒息）。
  - 自动驯服：`wolf.setOwner(shooter)`（若为玩家）+ `wolf.setTamed(true, true)`。
  - 穿原版狼铠：`wolf.equipBodyArmor(new ItemStack(Items.WOLF_ARMOR))`。
  - 挂载原版 Buff（时长 `2400` tick = 2 分钟）：力量 II（amp 1）、速度 II（amp 1）、抗火（amp 0）。
  - 立即索敌：在落点 24 格内选最近合法敌对 `LivingEntity`（排除施法者、同队友军、创造/旁观）设为初始攻击目标。
  - 打 tag `playerecho.wolf_cannon`。

## 4. 命令与 `AutoSkills` 注册

- **命令**（管理员权限，接入 `PlayerEchoCommands` 并补齐 `HELP` 条目）：
  - `/playerecho orbital stab`
  - `/playerecho orbital nuke`
  - `/playerecho orbital wolf [count]`
- **`AutoSkills.ABILITIES` 注册**：
  - `"orbitalCannon"`：调用 `OrbitalCannon.launch(world, shooter, targetPos, mode)`（`mode` 默认 `"stab"`）。
  - `"wolfCannon"`：调用 `WolfCannon.launch(world, shooter, targetPos, count)`（`count` 默认 `40`）。
  - 仅注册能力接口，不改动现有 `bosses/jamatop.json` 配方。

- **自动释放选型（SOLOSTAB1213，作者 12-13「wemmbu 的敌人如果是单人的话优先用 stab」「或者说敌人，因为别的人也能用」）**：Wemmbu 与所有经 `AutoSkills` 自动放轨道炮的首领共用 `AutoSkills.orbitalMode`；配方里写死 `mode` 的照写死的放。防自炸（作者 12-13「预判自己未来 5s 和当前都会在天上时，两种都能放」「释放规则已经变了啊，靠预判自己的行动轨迹在空中，因为 tnt 都是落在地上的」「加限制，或者说你能用当前的架构提出更好的建议吗」，BLASTSAFE1213）：推演自己到该模式起爆那一 tick（Stab 引信 2、Nuke 数据里的 fuse）的位置——滑翔保持当前朝向、其余空中按原版下落、在地上按当前水平速度走——在爆炸范围外才放。爆炸范围由 `OrbitalCannon` 按炮的形状给出（原版 TNT 伤害半径 8 格）：Stab = 目标那一列（目标下 100 格到上 10 格）水平 8 格内、且不高于目标 +18 格；Nuke = 离脚下地面 ≤ 8 格、且水平在 `nukeReach()` + 8 格内（`nukeReach` 按数据和原版 TNT 运动算，平地约 66.6 格）。所以在目标头顶十几格平飞不放 Stab，贴地低飞不放 Nuke；站在地上离目标 8 格外可放 Stab、75 格外可放 Nuke。射程另限与目标距离 ≤ 96 格。只放手上有的那种；配方里写死 `mode` 的也要过这条。目标 20 格内有 ≥ 2 名敌人，或目标在鞘翅滑翔 → Nuke（Stab 是引信 2 的竖直一列，滑翔目标每 tick 移动一格以上，打不中）；其余单人目标 → Stab，不再按距离 ≥ 40 格或目标移速改用 Nuke。

## 5. 验收

- 单元测试：验证三根钓竿的 `CUSTOM_NAME`（纯文本无样式）、`MAX_DAMAGE=64`、`damage=60`、无附魔、无光效、lore、以及现有 `PlayerEchoCommands` help 测试全绿。
- 单元测试（NUKE10_1213）：`OrbitalWolfCannonTest` 查 Nuke 形状来自数据、无散布时 10 个正圆环、有散布时每环半径固定、按每发原序号查左右偏移 1° 至 5°、同种子同结果、不同种子只改变角度。
- GameTest：`ac_orbital_stab_rod`、`ac_orbital_nuke_rod`（601 发、每环 60 发、按实体生成顺序复核偏移）、`ac_orbital_nuke_perf`（BENCH，只单独跑：真炸 3 发，记爆炸那一 tick 的服务器用时）、`ac_wolf_cannon_rod`（含狼铠、3 项 Buff、驯服归属、竿消耗）；`ac_orbital_terrain_toggle`（开关关：带标记 TNT 不炸石头、原版 TNT 照炸；开关开：炸石头、掉落物关时无掉落）。
