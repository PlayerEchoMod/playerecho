# 黑手党（Mafia）

依据 `TODO.md`、`《阵营 kit》旧稿` §0 与 `《kit 时期》旧稿` §3.6 / B7。参考本地 Wiki 的 Ashswagg、Invisible Mafia 和 Invisible Mafia Tiers。原剧的钓竿和坠虚空决定交互主题，档次与重锤决定装备方向。

## 11-28 作者裁决

- 「我搞错了，ashswagg 的鱼竿钩到黑手党士兵后，那个士兵才会掉入虚空。」
- 「ok 照 wiki」: Mafia tiers follow the wiki (local wiki cache `Invisible_Mafia_Tiers.json`, not shipped with the repo): netherite gear for everyone, tier shown ONLY by the chestplate Eye armor trim material (untrimmed → copper → iron → gold → diamond). Supersedes the earlier 「无纹饰」 for Mafia.
- Mane 组的原裁决和 11-30 的后续调整见 势力 kit §0。

## 实现

- **阵营与装备。** `factions/mafia.json` 定义 `ashswagg` 时期的无纹饰、铜、铁、金、钻五档。全员穿下界合金护甲，胸甲用眼眸纹饰标档，最低档「无纹饰」对应新人。五档装备在 `faction_kits.json`，源文件和 11-30 装备裁决见 势力 kit §0。首领 Kit 由阵营信物的 `tokenOnlyKit` 声明，领取只发钓竿，跳过装备补齐和自定义装备。其他已持有的有效首领信物沿用现有保留规则。
- **存档。** 铜、铁、金、钻保留池号 28、29、30、31。`untrimmed` 追加为 32，沿用现有存档格式。内置装备的版本见 `faction_kits.json` 的 `builtinVersions`，读档时由已有更新流程处理。
- **玩家入口。** 钓竿沿用信物的副手发放规则，可用 F 换到主手。主手持有效钓竿时，Shift + 右键打开黑手党首领面板，通过现有 `PanelMenu` / `PanelCell` 操作编队与出兵。试玩先用现有地狱门投送。普通右键按原版抛竿、收线。首领面板按 `panel_rules.md`。
- **钩中退场。** 鱼漂记录抛竿所用的信物。原版 `FishingHook` 钩中实体时，若信物仍有效、抛竿者仍持有该信物且是当前归属人，仅钩中的己方黑手党 Bot 停止 AI 和待命。保留所在维度的 X/Z，传到该维度最低建造高度减 65 格，由原版虚空伤害击杀。活跃的 Boss 军由召唤流程控制。钩中其他军队的 Bot 或生物时，收线按原版拉动目标。
- **Boss 入口。** `bosses/ashswagg.json` 配置只出军队，从无纹饰到钻档各召唤 14 / 12 / 10 / 6 / 2 名 Bot，共 44 名（按阵营强度归一）。召唤面板和命令仍用 Ashswagg 名字。复用 `BossSummons` 的待命、分散隐身入场、自动作战、接管残部和撤下流程。黑手党 Bot 短暂隐身入场，之后恢复装备。自用的隐身药水由常驻技能处理。`Ashswagg` 本人和他的信物均不生成。
- **验证。** 单测查名册、兵种 kit、首领信物及 Boss 配置。GameTest 检查 Boss 召唤名单、首领面板、钩中一名己方 Bot 后的原版虚空死亡、钩中其他军队的 Bot 和生物后的原版收线，以及无纹饰 Bot 使用默认装备里的长效隐身药水。

约束按 `../CONSTRAINTS.md`。军队归属、信物有效性、编队和投送均复用现有规则（C4、C6）。单名 Bot 的退场由钩中事件触发，每 Bot 每 tick 新增世界读取为 0（C2）。战斗仍用既有技能和熟练度（C1、C3、C5、C8、C9）。本稿先于代码（C7、C11）。
