# PlayerEcho

Minecraft 1.21.11 Fabric 模组：用自有 Bot 玩家（`bot/BotPlayer`，不需要 Carpet）做出"像真人一样打"的士兵，按 Unstable SMP 的 NULL 阵营（以及 JamatoP 时期）组织成军队，由首领带领作战。

- 模组名 PlayerEcho，mod id `playerecho`；命令 `/playerecho`（别名 `/pecho`），命令表见 `docs/COMMANDS.md`。
- 依赖：Fabric Loader / Fabric API；JDK 21 构建。Carpet 可选（装了时地图数据包的 `/player` 假人照旧能共存）。
- 安装：`./gradlew build` 后只用 `bash tools/install.sh`（游戏开着时拒绝覆盖）。
- 当前版本：`0.9.9+mc1.21.11-fabric`，逐版说明见 [GitHub Releases](https://github.com/PlayerEchoMod/playerecho/releases)；公开文档的索引见 [`docs/README.md`](docs/README.md)。

## Quick start

1. 构建并安装：`./gradlew build`，再 `bash tools/install.sh`（先关游戏）。
2. 进世界后（命令需要管理员权限）：`/pecho give totem` 领 NULL 信物（Totem of NULL）。
3. `/pecho demo` 一键演示：以自己为中心开一座门、出 6 士兵 + 1 将军；`/pecho demo restore` 恢复演示前的设置。
4. 主手持信物右键，或 `/pecho army`，打开首领面板；命令写法也可以，例如 `/pecho army stance passive`、`/pecho army order follow`。
5. `/pecho help` 列出全部命令组，`/pecho help army` 只看一组；每条可点击填进聊天栏。完整命令表见 [`docs/COMMANDS.md`](docs/COMMANDS.md)。

**Documentation**：全部公开文档的索引与阅读顺序见 [`docs/README.md`](docs/README.md)。

总纲：**一套大脑 + kit = 真实玩家；+ 命令 = 真实协作模拟**。所有行为只通过原版客户端能发出的输入（按键、鼠标、视角）实现，不用传送、改速度、直接给物品这类服务器捷径。档位 3 = 完全体（零失误），低档从完全体按每兵习惯分布往下削。

---

## 一、已经实现的功能

### 军队与首领
- **NULL 首领**：持信物（Totem of NULL）打开首领面板；每个编队三根轴各自设：交战姿态（主动 / 被动 / 停火 + 首要目标）、移动命令（坚守原地 / 驻扎 / 跟随 / 巡逻 / 自由活动）、仪态（装备 / 朝向 / 动作），另有预设与即时指令（喷隐身）；编队、打开 NULL 门出兵。
- **出兵**：在地面开 NULL 门，士兵、将军、指挥官、Wraith、重锤手 _slicee 从门里出来；单波挤压式爆兵或分批出兵；NULL 在场上限可按存档配置，范围与默认值见 [`config unitcap`](docs/COMMANDS.md#4-config-unitcap)。
- **两个时期**：NULL（SpokeIsHere）与 JamatoP，军衔图标与可招募兵种随时期切换（Wraith 只在 SpokeIsHere 时期可招募）。
- **编队**：最多 27 个编队；模板队（死了按模板补兵，可带人物位）与手动队（死完就解散）；换队、解散、合并、从模板建队、补兵。
- **跟首领过门**：下界门、末地门、末地折跃门；门格平均分配，不限时。
- **阵营 kit**：NULL / JamatoP 与 LAW、Cindercrest、Nether Kingdom 等阵营的兵种、领袖、人物 kit，以及自建 kit；内置清单以 `faction_kits.json` 为准。领袖与人物用头像；明确登记的非人物兵种用实装盾牌，没盾时用胸甲，保留旗帜与纹饰组件。

### 个体战斗（一套大脑）
- **近战**：暴击时机、疾跑击退、普通出手、斧破盾、跳跃卸力、侧移、保持距离、举盾、背刺等，每项按技能档位与每兵习惯。
- **重锤手**（锤兵指挥官、_slicee、带锤的 kit）：风弹跳砸、珍珠风弹、鞘翅烟花俯冲（含两段式）、风爆连砸、斧破盾接锤、长矛射程切斧、密度 / 破甲锤切换；起手偏好 鞘翅 > 风弹跳 > 珍珠风弹。
- **防锤**：对手在上方下落时后撤或主手图腾。
- **长矛**：左键刺击、Lunge 突进切格。
- **回血与逃生**：按血量阈值吃金苹果（士兵可边滑翔边吃）；残血风弹 + 珍珠逃生；空中落地保护。
- **浮点档位**：每项技能是小数档（如 2.37），档内按小数插值；按档位与小数决定手误概率。

### 移动与地形
- **寻路**：走路 → 搭路 / 垫柱 / 挖路；桥头排队、窄桥单列（不再人挤人）、不在天花板下原地垫柱、提早开垫 + 垫柱点认领。
- **先算再动**：每次按键前推演一步，会掉进虚空 / 摔死 / 落岩浆就不按；带计划落点的一步离地后必须落在计划格里。
- **下高处**：走下、珍珠、风弹、水、鞘翅滑翔。
- **飞上高处**：锤兵指挥官跟首领上高台时用鞘翅 + 烟花飞上去（降落仍在调，见已知问题）。
- **带锤指挥官鞘翅 + 烟花自救**：掉进虚空、会摔死、会落岩浆时自动展开鞘翅飞回落脚点，不分维度；自救后可接俯冲砸。

### 末地
- 记住落脚点、门边作战平台、高处窄桥躲龙冲撞、龙栖息时绕到正面打头。
- LawFight 末地实测（dev endtrial）：按默认起手 3 局全打死龙，带锤指挥官掉进虚空 0 次，16 人中 13–14 人活着到达主岛。

### 闲置与真实感
- 闲置组合引擎：站、张望、走、跳、蹲、切快捷栏、吃、挥手、上下看自由组合；疾跑中连跳、走着蹲、附近来回跑跳；对峙间隙的潜行与换手持物节奏按作者外服录像。
- 每兵习惯从分布抽、按档位调（参数分层：全局默认 → 阵营 → 兵种 → 个体 → 每次）。

### 开发与测试工具
- 运行 GameTest 冒烟测试用 `./gradlew runGameTest -PgtOrder=tools/gt/smoke.txt`。自选清单每行填一个环境名，可用制表符隔开说明。空清单或找不到环境时会报错。
- 运行全部场景用 `./gradlew runGameTest`。隔离中的环境列在 `tools/gt/quarantine.txt`；公开源码不含三份私有/第三方地形夹具，受影响的 11 个开发测试环境见 [`CONTRIBUTING.md`](CONTRIBUTING.md)。
- `dev endtrial`：复制 LawFight 原存档跑真实末地测试。
- Flashback 录像解析器（`tools/replay`）：逐 tick 查位置、手持物、伤害、方块。
- 快捷栏频闪审计、`/pecho unit <兵> why` 诊断。

---

## 二、未来要实现的功能（按优先级）

1. **真实化第 1 期：搭路与寻路**（进行中，`realism-1` 分支）：起步错开、每兵路线不同、视角漂移、搭路技法与节奏分布、排队耐心、冗余方块（加宽、拐角、桥头、柱边扶手）、闲置反复举盾、低档反应稍慢（虚空 / 致死 / 岩浆不放）。等作者录一段搭路后校准。
2. **末地第 2 期**：龙降落 / 起飞时清空返回门碗；龙息当一层方块（垫一格或走出去）；被龙抛高时也展开鞘翅；士兵逃生珍珠不往虚空扔；打不到龙时耐心等待。
3. **面板实机核对**：新编队流程已进入 0.8.5.2 预览；实际渲染与易用性仍需游戏内核对。
4. **基准：档 3 重锤手 vs LawFight 地图自带的 LettuceK AI**（双方 4 个图腾，每版复跑）。
5. **锤兵细节**：下落中鞘翅秒切甲顺手打（含不带锤的鞘翅兵）、滑翔中吃金苹果、自救后衔接俯冲出伤害。
6. **长矛冲锋攻击**（按住右键、伤害随速度、骑乘 / 滑翔冲锋）。
7. **0.9「像一支队伍」**：全军作战风格（各自为战 / 支援小队）、小队引力与支援、目标分散、战后集合。
8. **0.10「多阵营领袖」**：阵营无关的领袖命令（LAW 信物 = 沉思山羊角）、阵营专属行为、指令风格化。
9. **0.11「对得上真人」**：输入层与原版客户端逐包对比、对 VexBot 退步的原因。
10. **远期**：NULL 700 人不卡。

---

## 三、已知问题

### 作者 11-02 录像 / 实机观察（未修）
- **新编队菜单处于预览阶段**：已按作者方案重做队伍列表与队内操作，尚待游戏内确认外观和操作手感。
- **非整格方块的寻路问题**：台阶、半砖、地毯、栅栏这类非整格方块上走路 / 搭路出错（具体表现待录像拆解）。
- **准星没对准也砸出了重锤**（Flashback 里看到）：出锤命中应当以准星为准，疑似命中判定用了服务端距离而不是客户端准星，违反"只用真人看得到的信息"。
- **面对打不到的末影龙一直乱动**：龙在高空、够不着时兵来回乱跑乱跳，应当耐心等待（站定、看着龙、等它下来或进入射程）。

### 测试与行为
- 飞上高处的降落偶尔落不准（`ac_hotbar_1_mace_platform` 暂为照报；修复在 `follow-lift2` 分支待验收）。
- 发版门偶发：跟过门（要塞）偶尔 27 / 30、珍珠逃生落点中位贴着作者线 20 格（已找到测试量早了的根因，`flakes-085` 待验证）、站位偶有 1 人没站定、追击暴击与珍珠逃生偶发（根因未明，已加诊断）。
- 自救后衔接俯冲几乎不出伤害（39 次砸中 1 次）；强制全用鞘翅起手打龙反而最差（原因未查）。
- 空战中"鞘翅俯冲 ↔ 空中锤砸"快捷栏互抢一对未修；风弹跳上台这条路没有测试覆盖。
- 返回门碗里士兵常扎堆，龙降落时一击甩死多人；龙息没有躲避（录像 11-01：437 / 679 次命中）。
- 包围覆盖带、对 VexBot 档 3 的胜率等仍是长期未达标项。

### 使用注意
- 测试一次只能跑一个，游戏开着时测试会等内存；安装前要关游戏。
- 地图 LawFight 的末地测试以 `1.21.11-LawFight/saves/Unstable Law Fight v8.0` 为模板，不要改动它。

## 致谢

- 珍珠炮、凋零轨道炮：B 站 Elenisil-星辰月；Elenisil 也贡献了 PlayerEcho-Plus 中的多项机制（见 `THIRD_PARTY.md`「社区贡献」）。
- 感谢许许多多制作 kit 的网友。这些 kit 经多手转载才到作者手上，无法一一列出；需要加入感谢名单，请在本仓库开 Issue 联系。
- Thanks to Elenisil-星辰月 (pearl cannon, wither orbital cannon, PlayerEcho-Plus) and to the many players who made the kits; the kits reached the author through many reposts, so makers are not listed individually. To be added to the credits, please open an Issue.

## 开发方式

本项目的代码大部分由 AI 编码助手编写。玩法设计、兵种打法、实现取舍与最终验收由作者决定。设计文档中带日期的「作者 x-x」条目记录了这些决定，公开文档中约 550 条。

「像不像真人」以作者自己录制的对局为参照，包括与真人对战的录像；行为改动要对照这些数据测量。每次改动合并前，都要通过约 4000 个单元测试和游戏内测试。

Most of the code is written with AI coding assistants. Game design, unit behaviour, implementation trade-offs and acceptance are decided by the author; the dated "作者 MM-DD" entries in the design docs record those decisions (about 550 in the public docs). Realism is measured against the author's own recorded matches, including duels against human players, and every change must pass roughly 4,000 unit tests plus in-game GameTests before it is merged.

## 许可

代码以 GNU General Public License v3.0（GPL-3.0-only）发布，全文见 `LICENSE`。上面「权利声明」里列出的、属于他人的名称、皮肤与数据不在本许可范围内。

The code is licensed under the GNU General Public License v3.0 (GPL-3.0-only); see `LICENSE`. Names, skins and data owned by others (see the rights notice) are not covered by this licence.

## 权利声明

本项目中出现的 Minecraft 玩家名称与 UUID、玩家皮肤贴图、Unstable SMP 系列的人物 / 阵营 / 事件名称与设定、社区玩家制作的 kit（装备配置）数据、NULL-Strike 门阵布局、LawFight 地图相关命令文本、Unstable Universe wiki 相关信息，以及受其他数据包（珍珠炮、凋灵炮、Spoke-Atmosphere 等）启发的设计，相关权利归各自原作者或权利人所有。本项目与 Mojang、Unstable SMP 及其创作者无官方关联。如认为本项目侵犯了你的权利，请在本仓库开 Issue 联系，我们会尽快核实并删除。

Minecraft player names and UUIDs, player skin textures, character / faction / event names and lore from the Unstable SMP series, kit (loadout) data made by community players, NULL-Strike portal layouts, command text related to the LawFight map, information from the Unstable Universe wiki, and designs inspired by other datapacks (pearl cannon, wither cannons, Spoke-Atmosphere, etc.) belong to their respective authors and rights holders. This project is not affiliated with Mojang, Unstable SMP or its creators. If you believe this project infringes your rights, please open an Issue in this repository and we will review and remove the material promptly.
