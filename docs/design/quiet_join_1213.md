# 简化 Bot 进服提示（QUIETJOIN1213）

> 作者 12-13 从粉丝分支（PlayerEcho-Plus）挑中。分支默认开（它的开关初值为开，存 `devSettings.simplifiedSpawnNotice`），主线照默认开；主线重写，不用反射读待上线名单、不按类名认 Carpet 假人。

## 行为

- **开（默认）**：本模组的 Bot（`Bots.ours`，即 `BotPlayer`）进服时，原版「<名字> joined the game」不进任何人的聊天栏；改为召唤它的人的动作栏收到「生成 <名字> n/m」。真人、地图里的 Carpet 假人照原版。
- **关**：恢复原版的加入行；不发进度。
- **退出**：被解散（遣散、送回、清场）的 Bot 的「left the game」跟同一个开关（开 = 不发，关 = 原版）。分支没管退出；只关加入不关退出的话，遣散一批 Bot 时聊天栏照样刷屏，和开关的意思对不上。退出不另发动作栏（遣散、送回待命已有各自的回执）。
- **阵亡退出**（作者：「把手动解散的退出提示和自然死亡的退出提示分开编辑」「null 图腾破裂掉进虚空不算解散」）：Bot 死了之后、或 NULL 信物被触发坠入虚空之后的退出行另一个开关「简化 Bot 阵亡退出提示」，存 `devSettings.quietBotDeath`，缺键 = 关（默认显示：被击杀、掉进虚空都有退出消息，只有遣散和送回待命没有）。判定在 `BotJoinLines.quietLeft`：`BotPlayer.fell` = 阵亡，`die` 和坠虚空倒计时到点送走时置上（`die` 会把血量补回 20 再排下线，下线那一刻看血量看不出死过；倒计时先出表再排下线，查表也晚了）。`/kill` 走 Bot 的 `kill`，直接下线，也置 `fell`、算阵亡。坠虚空本来就把兵传送到世界底下 48 格再等 40 tick 送走。
- 开关在开发者面板第 4 行「显示与提示」，「进入世界提示」右边，阵亡退出开关紧跟其后（panel_rules 守则 14，一行一类）。存 `devSettings.quietBotJoin`，缺键 = 开；随配置范围保存，同「进入世界提示」。

## 进度怎么数

- 收进度的人 = 登记时的召唤者（`NullArmy` 待上线记录的 owner）；没有召唤者时 = 这支军队的首领；都不在线就只静音、不发。
- n = 这一批已上线几名（按收进度的人计）；m = n + 这名之后同一人名下还没上线的待上线 Bot。最后一名上线（剩 0）时这一批结束，下一次从 1 数起。没有计时窗口（C14：不加新的数值默认值）。
- 分批上线（`JOINS_PER_TICK` 默认 1）时一批 20 名会依次看到 1/20 … 20/20。同步上线（测试服 0）时每名都是 1/1。
- 不在待上线记录里的 Bot 上线（例如重启恢复）只静音、不发进度。

## 实现

- 判定与计数：`army/BotJoinLines`（`quiet`、`joined`），待上线记录只经 `NullArmy.joinRecipient / joinsLeft` 读。
- 加入行：`mixin/PlayerListBotMixin` 包住 `PlayerList.placeNewPlayer` 里那一次 `broadcastSystemMessage`；退出行：`mixin/BotLeftLineMixin` 包住 `ServerGamePacketListenerImpl.removePlayerFromWorld` 里那一次。都只挂原版类。
- 开关：`DevTools.toggleQuietJoin`（存不了就退回），面板 `StrikePanel.Control.QUIET_JOIN`。

## 验收

GameTest `ac_quiet_bot_join`：开着、分批上线 3 名 → 首领聊天栏没有加入行，动作栏有「生成 第一名 1/3」「生成 第三名 3/3」；关掉再生成 1 名 → 加入行回来、没有进度；开着遣散 3 名 → 没有退出行；关掉遣散 1 名 → 退出行回来；进服开关关着、阵亡开关开着杀 1 名 → 没有退出行；两个开关都在默认值时战死、`/kill`、掉进虚空各 1 名 → 都有退出行。`ac_dev_switches` 多一格（一格一开关、点两下来回、存档值跟着变）；单元 `DevSwitchOnlyTest` 布局第 4 行。

## 12-23 重复退服

Bot 阵亡和回合清理可以在同一 tick 请求下线。每个 BotListener 只执行第一次原版断开回调，保留先到的原因。重复登录仍能立即断开，新连接不继承旧连接的状态。聊天提示继续由原来的两个开关控制。
