# 珍珠炮便捷化 + 队员登记投送 — 设计稿 v1（AI 助手，11-06）

依据：珍珠小队调研（现状 + 作者 8 条裁决）。标「代定」的是 AI 助手代定，作者可否决。

## 1. 左键 = 打开选编队界面
- 触发：主手是珍珠炮钓竿（未绑 `playerecho_pearl_cannon` 或已绑 `playerecho_pearl_rod`），且 NullTotem.holdsValid(player)。没有有效图腾 → actionBar「需要 NULL 图腾」，不开界面。
- 入口三处都接：AttackBlockCallback（不破坏方块，返回 FAIL）、onAttackEntity（取消这一下攻击，作者 11-06 确认：只开界面）、airSwing。走 LeaderClick 的手势过滤（右键发射后 GESTURE_GAP 内的挥手不算左键），和号角同一套。
- 打开 SquadPanel.openPick("pearl")，PICKED = 主手那根竿（复用 bindMainHand 的选择构造）。原有「图腾右键 → 面板 → 选竿」路径保留。
- 绑定确认后关界面，actionBar「已绑定 编队 N、M（+队员 X 人）；右键方块投送」。

## 2. 绑定按编队号，发射时取兵
- 新记录 v2：`{v:2, owner(绑定人，只作记录), state, original, squads:[int], crew:[uuid]}`，绑定时不写 members。
- 发射（右键）时解析：members = NullArmy.stagedIn(squads) 当刻的待命非独立兵（排除被其他投送 / 隐身批次占用的，DeploymentReservations），加上 crew 里在线、仍登记、同一维度的玩家；解析结果按现有格式写进记录 members（name+life / 玩家 uuid），之后 sending / recover / landing 照旧。
- 全空 → actionBar「所选编队暂无待命 bot」，竿不消耗。
- 绑定时不再占用兵（bound 的 v2 记录不进 DeploymentReservations）；sending 中照旧占用。
- 旧记录（无 v、有 members）照旧按冻结名单走，不迁移。
- 「旗下全选」含在线登记队员（作者 11-06：含队员）。

## 3. 权限跟着图腾走（换首领 = 转给新首领）
- bindSelected 加 holdsValid 检查（补现有漏洞）。
- use()：不再要求 owner == 使用者；要求使用者是当前首领（NullArmy.leader() == uuid）∧ holdsValid。
- launchBatch：发射人 = 当前首领（在线 ∧ holdsValid），不读 owner。首领换人后新首领在线即接着放完。
- 无人持有图腾 600 tick 卸任（T5）时：sending 中未发的成员取消（兵留待命），记录置 consumed，通知；不再永久挡住全服出兵（作者 11-06 确认）。
- 解绑（剪刀）：当前首领可解任何绑定，不限 owner。

## 4. 队员登记（mod 自存名单）
- 存档：WorldState `nullCrew: {uuid: {name, since}}`。
- 邀请：首领面板（SquadPanel 新增「队员」视图，位置代定）列出在线、非 bot、非首领玩家（头颅）。点未登记的 → 发邀请：对方聊天栏可点 [加入] [拒绝]（/playerecho crew accept|deny <token>），60 秒过期。
- 移除：同一视图点已登记的 → 移除（确认一次）。
- 本人退出：/playerecho crew leave。
- 登记即同意被投送；加入时进 sr_army（兵不打他），退出 / 被移除时若在 sr_army 则移出（作者 11-06 确认）。
- 图腾迁移：T4 换首领时新首领若在名单里 → 移出名单（首领不是队员）；旧首领不自动加入。T6 图腾触发 voidAll 不影响队员。T9 重启从存档读回。

## 5. 选编队界面里的队员
- pearl 选择模式下多一行「队员」：每名登记队员一个头颅格，在线可勾选，离线灰显不可选。界面按作者 11-05 的规矩：类别另起一行、行首放类别牌。
- 只在 pearl 模式出现；隐身出兵不含玩家。

## 6. 投送玩家
- 和兵同一发射批次、同一散布：玩家被传到发射点并发一颗归他所有的珍珠（实现照兵的 launchBatch 分支，玩家分支不检查 held / life）。
- 发射那一刻再校验：在线、仍登记、同维度、没睡觉、没骑乘；不满足就跳过并告诉首领和本人。
- 玩家一发出即记 done（没有待命态）。

## 7. 测试
- 单元：PearlRecord v2 解析 + 旧记录兼容；crew 名单增删、过期邀请；发射时解析（补兵后包含新兵、被占用的排除）。
- GameTest：①拿竿左键开选编队界面、无图腾不开；②按编队号绑定 → 补一个兵 → 发射包含它；③换首领后新首领能发射 / 解绑，旧首领不能；④卸任时 sending 取消、不挡后续出兵；⑤邀请 → 接受 → 选中投送 → 玩家落到目标；leave / 移除后不再出现。
- 验收记录 新增 AC-PEARL-x 条目，引作者 11-06 原话。

## 8. 爆开改用 Elenisil 的 Null Technology（作者 11-07「全部用他的」「32 格不变」「生物炮不变」）

参考：B站 Elenisil-星辰月 的数据包「UnstableSMP Null Technology 1.21.4」`data/null/function/pearl_orbital/`（raycast / mark / random / random2 / random3 / summon / tnt / orbital/effect）。他的做法：从眼睛射线到第一个非空气方块，上方放原点（他 +50，我们保持 +32）；200 颗珍珠偏航随机 0–359°、俯角 50–70°，50 颗 71–80°，25 颗 81–89°（俯角 = 盔甲架朝下的角度），每颗生成在盔甲架朝向前方 0.5 格；原点放 0 引信 TNT 把它们炸开；甩竿后主手换成空气，对全服在施放者处放 `item.shield.break`。

我们（只改珍珠炮，生物炮保留原来的锥形分布与 4/64 一次性，`design/mob_orbital.md`）：
- 方向：每颗随机偏航（整数度 0–359）、随机俯角（整数度，档内均匀）；三档按 200 : 50 : 25 的累计比例切分要发的数量（前 round(n·8/11) 颗第一档，到 round(n·10/11) 为第二档，其余第三档；n = 32 → 23 / 6 / 3，n = 1 → 第一档）。`PearlScatter.band / velocity`。
- 初速：不放真 TNT（会伤到被投送的兵、站在发射点的队员，也会推开别的东西），按原版 `ExplosionImpl` 的推力算同一个结果：方向 = 原点 → 珍珠眼睛（前方 0.5 格 + 末影珍珠眼高 0.2125），大小 = (1 − 距离 / (2 × 威力)) × 暴露度 = (1 − 0.5 / 8) × 1 = **0.9375 格/tick**。眼高把推力方向往上抬：俯角 50° → 推力约 27.9° 向下，89° → 88.3°。
- 落点（32 格高、珍珠阻力 0.99、重力 0.03 推算）：50° 档最远约 26 格，70° 约 13.5 格，80° 约 7 格，89° 不到 1 格。GameTest 判 ≤ 30 格。
- 效果：每批发射时在原点放原版爆炸声（`entity.generic.explode`，音量 4）与 `explosion_emitter` 粒子（只有效果）。
- 一次性：成功提交后竿消耗（原有 `rod.decrement(1)`），改放 `item.shield.break`（master，全服在施放者处听到）；未用的竿照旧显示 4/64。
- 速度持久化照旧（vx / vy / vz 在发射时抽好写进记录，重启接着发不重抽）。
