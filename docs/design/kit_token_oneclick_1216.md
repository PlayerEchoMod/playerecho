# 首领 kit 一次连信物领（KITTOKEN1216）

> 作者 12-16：「目前 kit 和领袖信物分开了，有什么办法点一次就够呢」。
> 本稿改解耦设计稿（decouple_1213）第 14 条「仅显式领取操作改变身份和信物归属」的适用面：装备列表和时期页里左键首领 kit 算显式领取；Bot 换装、命令、召唤页换装仍只换装备。

## 1. 现状（改前）

- 装备列表左键首领 kit 走 `ArmyKits.claim`，把 kit 里的信物格清空再发（`ArmyKits.java:23-31` 改前），只换装备。
- 信物只能在特殊物品页信物格领（`SpecialItemsPanel.claimToken` → `Tokens.claim`），或命令 `give totem`。两处都只给管理员；`Perm.kitClaim` 也是管理员，两步是同一批人。
- 仅发信物的首领 kit（黑手党 `mafia:Ashswagg`，阵营文件 `tokenOnlyKit`）在列表里灰掉，写「没有装备，请在特殊物品页领取信物」。

各阵营的首领 kit（阵营文件 `eras.*.leaderKits`）：

| 阵营 | 首领 kit | 信物 |
|---|---|---|
| NULL | `null:SpokeIsHere`、`null:JamatoP` | The Totem of Null（图腾） |
| LAW | `law:LettuceK` | 黄花黑旗盾 |
| 下界王国 | `nether:ClownPierce` | 黑旗盾 |
| Cindercrest | `cinder:Saparata` | 黑底花纹盾 |
| 黑手党 | `mafia:Ashswagg`（仅发信物） | Ashswagg's Fishing Rod |

## 2. 规则

玩家想当 NULL 首领：打开装备列表，左键「SpokeIsHere · 首领」，装备和图腾一起到手。格子上「信物」一行在点之前写明这一下发不发。

信物一律经 `Tokens.claim` 发，和特殊物品页、`give totem` 是同一个函数；`Tokens.plan` 判出的分支决定发不发：

| 这个阵营的信物现在 | 左键首领 kit |
|---|---|
| 没有信物（从没领过、图腾弹掉了） | 换装备 + 发信物 |
| 没人带着（地上、箱子里、带着的人下线） | 换装备 + 接管：发新信物，Bot 留下，各编队命令回默认（同特殊物品页一次点击） |
| 在你身上 | 只换装备，不重发（重发会作废身上那枚、刷新编号） |
| 别人在线带着 / Boss（召出的 JamatoP）控制着 | 只换装备，不发；回执写持有人或 Boss |
| 重发会解散一支有 Bot 的军队（只有关掉接管 `-Dplayerecho.takeover=false` 时出现） | 只换装备，提示去特殊物品页点两次 |
| 主背包 36 格和副手全是信物 | 只换装备，提示放不下 |

- **别人带着时仍给装备。** decouple 之后首领 kit 的装备对谁都能领，`TokenClaimGameTests` 在线一组就断言「equipment is available without displacing the carrier」。整次拒绝会拿走这项能力；回执和格子写清没发信物，不会让人以为自己成了首领。
- **kit 格不解散军队。** 解散是不可逆的，只留在特殊物品页「点两次」那一处。
- **信物放哪**：新信物交给五参 `Kits.apply`。副手不是信物就进副手，kit 副手里同种的物品由信物顶替（LettuceK 不会有两面盾）；副手已是别的阵营的信物就进主背包第一个空格（`offhand_token_1213.md` 规则 1，副手信物照样能开面板）。自己已带着本阵营信物时也传这支军队给 `apply`，同种去重同样生效。
- **仅发信物的首领 kit**：不清背包，只发信物，投放同特殊物品页（副手空着进副手 → 主背包空格 → 掉在脚边，`ArmyKits.give`）。发不了时这一下什么都不做，提示原因。
- **不切时期**：领另一个时期的首领 kit 不改军队时期（decouple 第 12 条）。
- **非首领 kit**（兵种、人物、自建、Totem of Dev）不变。

## 3. 不改的入口

`kit give`、`kit eras give`、Bot 换装（`SoloBots`）、召唤页「首领 kit」换装（`SummonActions`）、`EndTrial` 继续走 `ArmyKits.claim`，只换装备。命令要信物用 `give totem`；Bot 不能领信物。

## 4. 代码

- `ArmyKits.tokenStep` / `step`：这一下发不发、格子那句话。`step` 不碰服务器，单测 `ArmyKitsTokenStepTest`。
- `ArmyKits.claimWithToken`：装备列表（`KitPanel.manage`）和时期页（`KitEraPage.onClick`）左键用它。
- `KitPanel.tokenLine`：两页的首领 kit 格各加一行「信物」。
- `ArmyKits.give`：特殊物品页的投放挪到这里，两处共用。
- 验收：GameTest `ac_kit_token_oneclick`（未在本机跑）。
