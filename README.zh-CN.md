# PlayerEcho

[English](README.md) / **简体中文**

<p align="center">
  <img src="https://raw.githubusercontent.com/PlayerEchoMod/.github/main/profile/playerecho.webp?v=cb2e9692" alt="PlayerEcho Bot 地面与空中战斗、TNT 矿车轰炸与下界门攻城演示。">
</p>

**PlayerEcho**（mod id：`playerecho`）是一个面向 **Minecraft 1.21.11 Fabric** 的开源模组：通过自有假人连接（`bot/BotPlayer`，不依赖 Carpet）实现"像真人一样战斗与移动"的 Bot 玩家。所有动作严格通过原版客户端能发出的输入（按键、点击、切格、视角）完成，既适合 1v1 PvP 陪练，也支持指挥多编队军团作战。

**当前版本**：`0.9.10+mc1.21.11-fabric` · [GitHub Releases](https://github.com/PlayerEchoMod/playerecho/releases) · [命令手册](docs/COMMANDS.md) · [Kit 公开协议](https://github.com/PlayerEchoMod/protocol) · [架构说明](ARCHITECTURE.md) · [文档索引](docs/README.md)

觉得好玩的话，欢迎给这个仓库点个 star，能让更多玩家看到它。

---

## 面向使用者（玩家 / 服主）

### 运行环境与安装

- **Minecraft**：Java 版 `1.21.11`
- **加载器**：Fabric Loader `>= 0.16.0`（测试环境 `0.20.1`）+ [Fabric API](https://modrinth.com/mod/fabric-api)
- **Java**：Java 21+
- **Carpet**（可选）：无需安装；若同时安装，地图数据包的 `/player` 假人可照常共存。

前往 [GitHub Releases](https://github.com/PlayerEchoMod/playerecho/releases) 下载 `playerecho-<版本>.jar`，放入游戏目录的 `mods/` 文件夹即可。

### 快速上手

所有命令统一在 `/playerecho` 下（短别名 `/pecho`，需管理员 OP 权限等级 2）。随时输入 `/pecho help` 可查看分组命令，每条指令均可点击填入聊天栏。

**方式一：召唤独立 Bot 或直接 1v1 陪练**

```text
/pecho bot Echo spawn at ~3 ~ ~ kit mctiers sword tier 2
/pecho bot Echo attack @s
```

或者直接开启陪练对局（自动配发同款 kit、补满状态，结束后在聊天栏输出命中/暴击/盾挡/图腾数据简报）。仅限生存 / 冒险模式；开打会换掉你的背包和装备（kit 带末影箱的连末影箱一起换），结束不恢复：

```text
/pecho dev spar player preset:null:commander kit sword tier 1
```

**常用生成 / 陪练参数**（顺序随意，支持 **Tab** 自动补全）：
- `player <预设>` — 继承指定预设 Bot 的装备、打法、熟练度与皮肤（如 `preset:person:Wemmbu`、`preset:null:commander`）。
- `kit <套装>` — 单独指定装备（`mctiers sword|mace|nethop|pot|axe|uhc|smp`、`person:Wemmbu`、`eras <家族> <时期>` 或 `custom <编号>`）。
- `tier <0–5>` — 强度等级（`1` 最强，`5` 最弱；`0` 没有失误和反应时间，测试中）。
- `style <id>` / `proficiency <id>` — 单独覆盖打法或熟练度（`preset:<id>` 或 `custom:<编号>`）。
- `skin <皮肤>` — `vanilla`（原版）、`null`、`wraith`、内置人物名或正版玩家 ID（后台向 Mojang 拉取，查不到时用原版皮肤）。
- `at <x> <y> <z>` / `tag <标签>` / `team <队伍>` — 生成坐标、原版实体标签与原版计分板队伍（同队不互打）。
- `ffa` — 自由混战开关：落地自动对所有非同原版 `/team` 的存活玩家与 Bot 开战。

**方式二：持信物指挥军团与首领面板**

1. `/pecho give totem` — 领取 NULL 信物（Totem of NULL）。
2. `/pecho demo` — 一键开演示门并出动 6 士兵 + 1 将军（`/pecho demo restore` 恢复演示前设置）。
3. 手持信物右键（或输入 `/pecho army`）打开箱子界面首领面板。
4. 用 `/pecho kit` 浏览/领取内置或自建 kit，用 `/pecho summon` 召唤具名角色。

完整命令表与面板说明见 [`docs/COMMANDS.md`](docs/COMMANDS.md)。

### 核心功能

- **一套共享大脑**：所有 Bot 共用同一套大脑，差别只在 kit、熟练度等级（`1` 最强到 `5` 最弱）与个体习惯。覆盖近战（暴击时机、疾跑重置、斧破盾、侧移、控距）、空战重锤与烟花长矛（风弹跳砸、珍珠风弹、鞘翅烟花俯冲与再拉升、致密/破甲切锤、秒切胸甲）、举盾防爆、吃金苹果与风弹/珍珠逃生。
- **多编队与军团指挥**：最多 27 个编队，独立控制交战姿态（主动 / 被动 / 停火 + 首要目标）、移动命令（区域 / 跟随 / 巡逻，都可以写半径）与仪态；支持跨维度跟首领过门、模板编队与缺额补兵。
- **攻城与特殊武器**：NULL 门阵出兵、凋零轨道炮、TNT 矿车轰炸、珍珠炮队员投送、轨道炮/狼炮钓竿，以及十个内置阵营（NULL、下界王国、LAW、Cindercrest、黑手党、洞穴王国、灵魂守护者、迷雾文明、海盗、Zam 帝国）与自建阵营、自建 kit。
- **地形与寻路**：支持走路、搭路、垫柱、挖路、防坠落边缘保护、下高处（水桶/珍珠/风弹/鞘翅滑翔）以及末地主岛作战。
- **数据包自定义 Kit**：支持通过数据包定义装备与随机规则，详见公开协议仓库 [PlayerEchoMod/protocol](https://github.com/PlayerEchoMod/protocol)（MIT 许可，含 Kit v1 规范、JSON Schema、示例包与校验脚本）。
- **旧版存档与配置迁移**：如果加载 `0.9.9` 之前的旧存档（`fakesoldiers.json` 或旧版 `playerecho.json` / `config-scope.json`），打开开发者面板（`/pecho dev`）点击 **「迁移旧版配置」** 即可自动留 `.bak` / `.legacy.bak` 备份并将存档、凋零炮/TNT 预设及个人 kit 升级到 `1.0.0` 格式。

---

## 面向开发者

### 核心设计契约

- **一套大脑 + kit = 真实玩家**：所有行为只通过原版客户端输入层驱动（[`docs/INPUT.md`](docs/INPUT.md)），不使用传送、改速度或直接改物品栏等服务端捷径。
- **纯大脑分层**：`common/src/main/java/.../brain/` 与 Minecraft 服务端实现解耦，由 `:common:checkBrainPurity` 自动守卫。
- **五层决策流**：事实（Snapshot）→ 情境（Situation）→ 需要（Need 统一效用货币）→ 技能（Skill）→ 原子动作（Atom）。

### 构建与测试

构建需 **JDK 21**。

```bash
# 全量构建：编译 common + fabric、运行约 4,200+ 项单测与架构守卫、
# 检查大脑纯度、重锤输入与产物加载检查
./gradlew build

# 运行 GameTest 冒烟集（19 个测试环境）
./gradlew runGameTest -PgtOrder=tools/gt/smoke.txt
```

> **关于 GameTest 地形夹具**：公开源码仓库排除了三份私有/第三方地形夹具（`city_gods_1120.bin.gz`、`tower_1115.txt.gz`、`roof_1115b.txt.gz`）。冒烟测试可直接通过；受影响的 11 个开发测试环境清单见 [`CONTRIBUTING.md`](CONTRIBUTING.md)。

### 仓库导航与阅读顺序

| 文档 | 内容 |
|---|---|
| [`ARCHITECTURE.md`](ARCHITECTURE.md) | 模块划分（`common` / `fabric`）、包分层、单 tick 数据流与测试强制的不变量 |
| [`CONTRIBUTING.md`](CONTRIBUTING.md) | 构建、GameTest 运行方式、排除的地形夹具说明与提交规范 |
| [`docs/README.md`](docs/README.md) | 全部公开行为设计与系统设计文档索引 |
| [`docs/COMMANDS.md`](docs/COMMANDS.md) | 命令格式、权限与面板流程唯一事实源 |
| [`docs/CONSTRAINTS.md`](docs/CONSTRAINTS.md) | 改动代码前需对照的全项目约束清单 |
| [`docs/INPUT.md`](docs/INPUT.md) | 原版输入契约说明 |
| [`THIRD_PARTY.md`](THIRD_PARTY.md) | 运行/构建依赖、Carpet MIT 声明、资源归属与社区贡献记录 |

---

## 致谢与开发方式

- **社区贡献**：鸣谢 **Elenisil-星辰月**（珍珠炮、凋零轨道炮及 PlayerEcho-Plus 中合入的九项机制，见 [`THIRD_PARTY.md`](THIRD_PARTY.md)），以及众多制作并分享 kit 的社区玩家；如需补充署名欢迎在本仓库开 Issue。
- **开发方式**：本项目大部分代码由 AI 编码助手在作者的玩法设计、实战校准与最终验收下完成；拟人表现对照真实玩家对局录像调优，每次改动需通过约 4,200+ 项单元测试与游戏内 GameTest。

## 许可协议

代码以 **GNU General Public License v3.0（`GPL-3.0-only`）** 发布，全文见 [`LICENSE`](LICENSE)。第三方依赖与声明见 [`THIRD_PARTY.md`](THIRD_PARTY.md)。下方「权利声明」中列出、属于他人的名称、皮肤与数据不在本许可范围内。

## 权利声明

本项目中出现的 Minecraft 玩家名称与 UUID、玩家皮肤贴图、Unstable SMP 系列的人物 / 阵营 / 事件名称与设定、社区玩家制作的 kit 数据、NULL-Strike 门阵布局、LawFight 地图兼容文本、Unstable Universe wiki 参考信息，以及受其他数据包启发的设计，相关权利归各自原作者或权利人所有。本项目与 Mojang、Unstable SMP 及其创作者无官方关联。如认为本仓库任何内容侵犯了你的权利，请开 Issue 联系，我们将尽快核实并删除。
