# 敌我关系统一入口（REL，2026-12-07）

出处：作者 12-07「敌友什么的需要一起规范吗」，AI 助手答「要」（开发清单 REL 条）。上游：军队关系设计（11-14，自己人已收进 `Relations.friendly`）、生成规则（从属军 G2.4、友军 Boss、C21）、《召唤面板》旧稿 SV2.2（敌军与召唤者本人、其名下军队、其 Dev 军队敌对）。

## 1. 现状（12-07 盘点，file:line 以开发线 9d750a90a 为准，路径相对 common/src/main/java/io/github/noncontextual/playerecho/）

「自己人」已经只在一处：`army/Relations.friendly`（:94-115）。「敌人」有七处各自判断：

| 入口 | 规则 | 主要调用方 |
|---|---|---|
| `army/Hostility.of(a,e)` :106 | 队伍表、指定玩家表、敌对 Boss 军对玩家、`LeaderArmy.hostileTo`、主动目标生物；从属军并上总指挥军的表 | Stance、ActiveTargets |
| `Hostility.enemy(p,e)` :152 | 同上的一部分，**不并总指挥军的表**，不看军队之间 | MaceKit、Stance.active |
| `LeaderArmy.hostileTo(e)` :726 | 军队敌人表双向 + `BossSummons.hostileArmy`；同持有者两军之间不生效 | BotUnit.hostileTo、SnapshotBuilder.scanThreats |
| `unit/MaceKit.isEnemy` :48 | 创造 / 旁观排除、宠物、生气的中立生物、原版怪物、`sr.enemy`、`soloHostility`、`hostileArmy`、最后 `Hostility.enemy` | 锤战、SoldierVolley |
| `unit/BotUnit.enemyOf` :1844 | 宠物 + 非自己人 + Stance 两道门；`leaderImmune=false` 时只看记分板 | 扫描、追猎、听觉（每 tick） |
| `boss/BossSummons.hostileArmy / hostilePlayer / soloHostile` :362-385 | 两支敌对 Boss 军互敌；敌对 Boss 军对合法玩家；solo Boss（Wemmbu / FlameFrags）对非同队玩家 | Hostility、MaceKit |
| `boss/AutoSkills.enemies` :186 | 无军队看非同队；Boss 军看 hostilePlayer；否则指定玩家表、首要目标、hostileTo，**不看队伍表** | Boss 自动技能 |

同一对 (a, b) 会因入口不同给出不同答案：
- 从属军：`Hostility.of` 并总指挥军的表，`enemy()` 与 `hostileArmy` 不并 → 被总指挥列敌的队伍，在 Stance 中立生物分支和锤战里不算敌。
- solo Boss：只在 `MaceKit.isEnemy` 与 `AutoSkills` 里生效，`Hostility.of` 看不到 → 依赖 Hostility 的入口（Stance、ActiveTargets）不把它当敌对方。
- 中立玩家：`AutoSkills` 不看队伍表；`MaceKit` 认 `sr.enemy` 标签，`AutoSkills` 不认。
- 友军 Boss（`owner != null`）：被所有 Boss 敌对判断跳过，走普通军队表——这一条是对的，保留。

## 2. 模型

一个入口：`Relations.of(viewer, e) → Rel`，`Rel = SELF / MY_LEADER / SAME_ARMY / ALLY / NEUTRAL / ENEMY / PRIORITY`。viewer 是兵（带 unit）、玩家（不是兵）或军队；玩家和 Bot 走同一个函数（C21），只是 viewer 的「军队」来源不同（兵 = 所在军；玩家 = 他带领 / 持有的军队，见 `friendlyToPlayer`）。

按层算，先到先得：
1. **不可当敌**：e 是创造 / 旁观玩家、已死 → NEUTRAL（原 `Stance.combatMode`、`targetablePlayer`）。
2. **自己人**：现行 `Relations.friendly` 原样（含同持有者 `sameHolder`、跟随的人 `followedFriend`、宠物 `ownPet`、`leaderImmune` 开关）→ SELF / MY_LEADER / SAME_ARMY / ALLY。自己人压过表（army_relations 现行规则，不变）。
3. **表**：viewer 军队的 `Hostility.of`（含总指挥军的表，G2.4），把下列来源都并进这一处：
   - 军队之间的敌人表（现 `LeaderArmy.hostileTo`）；
   - 敌对 Boss 军（现 `BossSummons.hostileArmy` / `hostilePlayer`）；
   - **独立召唤角色 = 一人军队，表 = 所有人**：solo Boss（敌方召唤、army = none）的表里所有合法玩家和其他军队都是 ENEMY，同队除外。它不建 LeaderArmy、不进存档，只在关系函数里由「独立 + 敌方召唤」这一事实给出整张表；`soloHostile` 的特判删掉。
4. **天性**：e 自身是敌（原版 `Enemy` 生物、带 `sr.enemy` 的玩家、正冲着我方生气的中立生物）→ ENEMY。
5. 其余 NEUTRAL。

**关系不等于出手**。`Stance`（主动 / 被动 / 攻击限制）仍单独回答「现在打不打」：`enemyOf = Relations.of(...) ∈ {ENEMY, PRIORITY} && Stance.attackable(...)`。追猎锁定目标照旧由 `BotUnit.hostileTo` 放行（锁定是命令，不是关系）。

## 3. 行为变化（全部来自「同一对只有一个答案」，不是新规则）

| 场景 | 现在 | 之后 |
|---|---|---|
| 从属军遇到总指挥列敌的队伍 | 部分入口不认 | 处处认 |
| solo Boss 在 Stance / ActiveTargets 眼里 | 看不到敌意 | 是敌（它的表是所有人） |
| Boss 自动技能对队伍表上的玩家 | 不打 | 打 |
| Boss 自动技能对 `sr.enemy` 玩家 | 不打 | 打（`sr.enemy` 主要是测试夹具打的标签，玩家也可用 /tag 手动打） |

不变：召唤者与敌方召唤敌对（SV2.2）；友军 Boss 走普通表；同持有者两军不互敌；宠物只在咬过本军后还手。

## 4. 约束闸

- C1：关系是事实，不是取舍；出手与否仍在 Stance / 效用里。
- C2：热路径（`enemyOf` 每 tick 扫描、`scanThreats`、`OthersView.fill`）必须保留现有快速路径：`TeamCache` 按 tick 记忆、`anyHostile()` 短路、表空时只判空。新入口不新增实体遍历；`friendlyToPlayer` / `Hostility.enemy` 里「遍历全部军队」改为按 viewer 预取所属军队一次。实施方报改前改后每兵每秒调用数与 TickProf 读数（300 兵）。
- C4：七处敌我判断收成一处；旧入口删掉或变成一行转发，转发也在下一批删。加守卫测试：`BossSummons`、`AutoSkills`、`MaceKit` 不再直接读 `TeamCache.teammate` / `hostileTo` 判敌（ArchitectureGuardTest 棘轮）。
- C6：`army/Relations` 属 army 层；boss、unit 只调用。
- C20：不改存档字段（一人军队不落盘）。
- C21：玩家看实体（首领点名、挥手）和兵看实体走同一函数。

## 5. 实施（一批，一个代理）

R1 新入口 + 表驱动单测：§1 列的四类分歧 + §3 不变项，每格写断言（C19 按键比）。
R2 调用方改走新入口：MaceKit.isEnemy、BotUnit.enemyOf / hostileTo、AutoSkills.enemies、Hostility.enemy、BossSummons 三个函数、SoldierVolley、Stance.active；删重复规则。
R3 验证：compile、全量 unit、purity；GameTest：冒烟 + 阵营预设（enemy / dev）、Boss 各战、从属军、ac_dev_*、锤战镜像，新旧各盐 11/22/33；TickProf 报数。

## 6. 实施后修订（AI 助手 12-07，采纳实施代理两处偏离）

- 第 1 层「不可当敌」不压过自己人：只给敌意封顶。照字面放在自己人之前，创造模式的首领会变 NEUTRAL，打闹认首领、AttentionProbe 都认不出他。
- `enemyOf = 非自己人 ∧ Stance.attackable`，不是「关系 ∈ {ENEMY, PRIORITY} ∧ …」：反击、首领在打的、首要目标、攻击命令点名的中立对象都由 Stance 放行，关系只负责「是不是自己人 / 表上是不是敌」。
- §3 补一行：军队「主动目标生物」并进表后，该军没有首领在场的兵与齐射避让也把它们当敌人（同一对只有一个答案）。
- 不是兵的玩家看关系只看他带领 / 持有的军队，不再用旧的全服队伍口径（生产里只有测试假人走这条路）。
