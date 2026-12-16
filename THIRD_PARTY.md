# 第三方依赖与许可

本 mod 自身以 GPL-3.0-only 发布（见 `LICENSE`）。发布的 jar（`build/libs/playerecho-<版本>.jar`）只含本 mod 的类和资源，不打包任何第三方库；下表的依赖由玩家环境（Fabric Loader / Fabric API）提供，或只在开发时使用。

## 运行依赖（玩家需自行安装，不随 jar 分发）

| 依赖 | 版本 | 许可 | 用途 |
|---|---|---|---|
| Minecraft（Mojang） | 1.21.11 | Minecraft EULA，非开源 | 游戏本体 |
| Fabric Loader | 0.20.1 | Apache-2.0 | 加载 mod；随附的 Mixin（SpongePowered，MIT）与 MixinExtras（MIT）由 Loader 提供 |
| Fabric API | 0.141.5+1.21.11 | Apache-2.0 | 事件、命令注册、GameTest 等 |
| Carpet（gnembon/fabric-carpet） | 1.4.194（1.21.11） | MIT | 可选：兵由自有 BotPlayer 生成，不再需要；`bot/` 包的连接与生命周期写法参照了 Carpet 的 `EntityPlayerMPFake` / `FakeClientConnection` / `NetHandlerPlayServerFake`（MIT） |

## 构建与开发依赖（不进发布 jar）

| 依赖 | 版本 | 许可 | 用途 |
|---|---|---|---|
| Gradle 与 Gradle Wrapper（`gradle/wrapper/gradle-wrapper.jar` 在仓库里） | 9.4.1 | Apache-2.0 | 构建 |
| Fabric Loom | 1.15.5 | MIT | Gradle 插件：反混淆、映射、开发运行配置 |
| Mojang 官方映射（`loom.officialMojangMappings()`） | 1.21.11 | Mojang 映射许可（只在构建时下载，不随仓库或 jar 分发） | 源码里的 Minecraft 名字 |
| Carpet | 1.4.194 | MIT | `modLocalRuntime`：GameTest 里的地图 Carpet 假人共存测试与对手驱动（`-PnoCarpet` 不装）；从 Modrinth Maven 下载 |
| JUnit 5（junit-bom 5.13.4） | 5.13.4 | EPL-2.0 | 单元测试 |

## 只在本机使用、不在仓库也不分发

- VexBot：只在作者本机用作对战基准，仓库不含它的代码或二进制，构建不依赖它。

## 装备、门阵与设定来源

- 当前角色装备配置由上下文鱼与 AI 助手协作调整。项目沿用了早期装备数据文件名 `lawfight_characters.json`。LawFight 存档另用于开发测试。
- 门阵布局（`common/src/main/resources/fakesoldiers/nullstrike_layouts.json`）由作者的本地提取脚本（不随仓库发布）从 iv 制作的数据包 NULL-Strike 4.2（`NULL-Strike-1.21.11-v4.2.0.zip`）提取，经 iv 同意收录（2026-11-25）。
- NULL 军团的军衔纹饰、旗帜盾和 Totem of NULL 设定参考了 Unstable Universe wiki。参见 `NullKits`。

## 玩家皮肤与名称

- `common/src/main/resources/assets/playerecho/textures/skins/` 下的皮肤贴图与 `skins.json` 里的 UUID / 材质，属于对应 Minecraft 账号的玩家（多为 Unstable SMP 成员）；其中 4 张本地覆盖贴图（`tools/skins/overrides/`：`_slicee.png`、`4Blaze.png`、`LettuceK@cinder.png`、`LettuceK@law.png`）为公开玩家历史时期皮肤的本地存档，仅用于还原 Unstable SMP 对应时期外观。Bot 以这些玩家命名、用其皮肤，仅为同人还原；权利归原玩家与原皮肤作者所有，见 README「权利声明」，如有异议请联系删除。

## 参考与收编的代码、数据包

- **Carpet**（gnembon/fabric-carpet，MIT）：`bot/` 包的假人连接与生命周期写法参照 `EntityPlayerMPFake` 等类（见上表）；MIT 许可要求保留版权与许可声明，原文见 https://github.com/gnembon/fabric-carpet/blob/master/LICENSE ，正文如下：

  > Copyright (c) 2020 gnembon
  >
  > Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:
  >
  > The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.
  >
  > THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

- **Baritone**（cabaletta/baritone，LGPL-3.0）：`brain/control/nav/JumpSim` 参考了其 SprintJump 的算法与安全余量（三档速度、3 格安全摔落），按自己的数据结构重写，不含其源码。
- **Spoke-Atmosphere** 数据包：由本项目作者与 AI 助手原创编写，功能收编进 mod（`world/SpokeNight`），含其配色 JSON，随本项目以 GPL-3.0-only 发布。
- **凋零轨道炮**：鸣谢 B 站 Elenisil-星辰月（见「社区贡献」）。圆盘 / 半球 / 多轮三种默认图样的数目与半径参考了 BWC – Blue Wither Cannon、Orbital witherskull Cannon v1.3、Orbital Strike Cannon Datapack & Mod（Shanahan_7）、Wither Skull Cannon multiround（sudhankar321），按参数重写，不含其文件。
- **death_wither_sound** 数据包：由本项目作者与 AI 助手原创编写，功能收编进 mod（`world/DeathSound`：任何玩家死亡全服播凋灵生成音），随本项目以 GPL-3.0-only 发布。

## Kit 与阵营内容来源（11-28 / 11-29 加入）

- 感谢许许多多制作 kit 的网友。这些 kit 经多手转载才到作者手上，无法一一列出制作者；需要加入感谢名单，请在本仓库开 Issue 联系。
- 人物时期 kit（`kit_eras.json`，111 个人物 / 377 个时期）由作者本地的 VexBot kit 文件夹经本地转换脚本（不随仓库发布）转换而来。这些 kit 文件由社区玩家制作，部分文件写有制作者（例如黑市组的 ManfredCosmos）；本 mod 只收录物品配置数据，不含 VexBot 的代码或二进制。导入时屏蔽了冒犯性物品名。
- 黑手党（Invisible Mafia）五档兵种照作者 VexBot 文件中的 Mane 组 kit 整理，分档规则（胸甲眼睛纹饰材质）参考 Unstable Universe wiki「Invisible Mafia / Tiers」。
- LAW、Wraith 等兵种 kit 由作者与 AI 助手参照上述 kit 文件与 Unstable Universe wiki 手工整理。
- 人物、阵营与事件名称出自 Unstable SMP 系列视频及其社区 wiki，相关权利归各自创作者所有；本 mod 与 Unstable SMP 及其创作者无官方关联。

## Law Fight 地图（CarpetPvpMaps）

- Law Fight 地图（Modrinth「UnstableSMP Law Fight」，作者 CarpetPvpMaps，All Rights Reserved）只在开发时本地使用；本 mod 不含该地图的任何文件，地图需玩家自行获取。
- `LawFightPatches` 是兼容修补：玩家加载该地图时，把两处在 1.21.11 失效的命令方块（假长矛瞬移、`FallDistance` 键名）改为可用写法；为识别原文，代码里保留了这几段原命令。
- 历史：最早的人物 kit（2026-10-24）取自该地图的命令方块，10-26 / 10-31 起按 Unstable Universe wiki 与作者裁决重写，11-28 起由 VexBot 导入取代；`lawfight_characters.json` 只剩作者定稿的 Fymada、PearitX2、Wemmbu 三套，文件名为历史沿用。


## 社区贡献

- **Elenisil-星辰月**（B 站昵称星辰月；凋零轨道炮的原作者）：PlayerEcho-Plus 1.0.0（基于 11-25 开发快照的 AI 辅助修改版）。2026-12-13 经本项目作者转达，原作者允许本项目直接使用其中的代码。本项目作者从中选了九项机制在主线实现：狼炮在放出它的玩家死亡时离场（WOLFCLEAN1213）、存档写盘被拒重试（SAVERETRY1213）、传送门跟随加快（PORTALFAST1213）、静音倒下 / 坠虚空广播（QUIETCAST1213）、凋零炮停止按钮与更多目标（WCSTOP1213 / WCTARGET1213）、信物盾图案自定义（TOKBANNER1213）、副手信物（OFFTOKEN1213）、简化进服提示（QUIETJOIN1213）。
