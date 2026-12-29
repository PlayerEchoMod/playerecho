# 参与开发

先读 `ARCHITECTURE.md`（模块、分层、一个 tick 的数据流），命令见 `docs/COMMANDS.md`。

## 环境

- JDK 21；Gradle 用仓库里的 wrapper（`./gradlew`）。
- 只需要原版 Minecraft 1.21.11 + Fabric Loader / Fabric API；不需要 Carpet。
- 开发服务端要走代理时，在用户目录的 `~/.gradle/gradle.properties` 写 `devProxy=主机:端口`，不要写进仓库。

## 构建与测试

```bash
./gradlew build                              # jar 在 build/libs/
./gradlew :common:test checkBrainPurity      # 单元测试 + 大脑纯净检查，提交前必须全绿
./gradlew runGameTest -PgtOrder=order.txt    # 只跑 order.txt 里列出的 GameTest 环境（每行一个环境名）
./gradlew runGameTest                        # 全部 GameTest，很久
```

- GameTest 的环境名在 `fabric/src/gametest/resources/data/fakesoldiers-gametest/test_environment/`，测试代码在 `fabric/src/gametest/java/`。
- 公开源码不包含三份本地录像与第三方地图提取的地形夹具（均不进发行 JAR），因此以下 11 个依赖它们的 GameTest 环境仅在开发仓库可运行：`ac_city_a`、`ac_city_b`、`ac_city_c`、`ac_city_load`、`ac_city_m`、`ac_w5_city_chase`、`ac_w5_air_chase`、`ac_replay_tower_down`、`ac_replay_tower_rim_shallow`、`ac_replay_tower_rim_deep`、`ac_replay_roof_stay`；常规冒烟集（`tools/gt/smoke.txt`）不受影响。
- 同一个工作目录一次只跑一个 Gradle 任务。
- 改了 Bot 的行为，PR 必须带实机证明：同一场景、同样的人数和装备，改前改后各打一样多的局，附录像或日志，写明结果。没有证明的先不审。
- 这块行为有对应的 GameTest 就一起跑；跑没跑、结果如何，在 PR 里写明。

## 规则（大多由测试强制）

1. **只用真人能发出的输入**：Bot 的行为只经由按键、鼠标、视角实现，不传送、不直接改速度、不凭空给物品。玩家和 Bot 走同一套规则。
2. **分层**：包的层序在 `ArchScan.LAYERS`，不许反向依赖；新包先定层。`brain` 的核心包不许出现 `net.minecraft`（`checkBrainPurity`）。
3. **一处判断一个地方**：同一个判断只写在一个函数里，别处调用它，不复制。
4. **数值放数据**：习惯与参数的默认值写在 `common/src/main/resources/fakesoldiers/*.json`，代码里不写数值默认值；改了参数要同步 `common/src/test/resources/arch/param_snapshot.tsv`（测试会告诉你怎么做）。
5. **存档**：新的存档键登记在 `world/SaveSchema`；静态缓存登记在 `boot/RuntimeState` 以便清理。
6. **命令**：新命令要写进 `docs/COMMANDS.md`（`CommandTreeTest` 会检查），用户能感知的改动写在 PR 说明里。
7. **注释**：只写代码表达不了的约束；设计理由写在 `docs/design/` 的设计稿里。
8. **测试**：GameTest 按名字或组件找面板格子，不写死格号；不比整串说明文字。

## 提交

- 一个提交做一件事，说明写清楚改了什么、为什么、跑了哪些测试。
- 打架、选目标这些代码常在开发仓库重写，改之前先开 issue 问一句，免得白写。
- 外部贡献请走 Pull Request；提交时附 `Signed-off-by`（`git commit -s`），表示你有权提交这段代码，并同意按本仓库的许可发布。

## 公开仓库与 PR

- 本仓库由作者的开发仓库导出，开发历史不公开。`main` 是正式版，每个发布版本对应一个提交；`dev` 是开发中的代码，每做完一块导出一次，可能不稳定。
- PR 请提到 `dev`，并在最新的 `dev` 上改。
- PR 不直接在本仓库合并：作者把改动应用到开发仓库，跑过同一套测试后，随下一个版本发布，提交里用 `Co-authored-by` 署名贡献者。
- 请不要在提交里放本机路径、邮箱、QQ 号等私人信息；开发仓库的测试（`PublicExportGuardTest`）会拦下这类内容。
