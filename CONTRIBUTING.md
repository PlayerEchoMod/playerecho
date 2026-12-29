# 参与开发

从最新的 `dev` 建分支，PR 也提到 `dev`。`main` 只放正式版、测试版和文档更新。

- **改打架或选目标**：先开 issue，写清场景和打算怎么改，等作者确认方向后再写，PR 里附上链接。这部分代码常在开发仓库重写，没有确认过的先不审。
- **只改文档或翻译**：不用开 issue，不用实机证明，也不用跑 GameTest。改中文原句时同步检查 `fakesoldiers/i18n/en.json`，英文表用中文原句做键。
- **安全漏洞**：按 `SECURITY.md` 私下报告，不要开公开 issue。

代码结构见 `ARCHITECTURE.md`（模块、分层、一个 tick 的数据流），命令见 `docs/COMMANDS.md`。

## 环境

- JDK 21；Gradle 用仓库里的 wrapper（`./gradlew`）。
- 运行模组只需要 Minecraft 1.21.11、Fabric Loader 和 Fabric API。开发环境默认会下载 Carpet，部分 GameTest 用它，发行的 jar 不依赖它。
- 开发服务端要走代理时，在用户目录的 `~/.gradle/gradle.properties` 写 `devProxy=主机:端口`，不要写进仓库。

## 构建与测试

```bash
./gradlew build                              # 单元测试、架构和纯净检查、打包；jar 在 build/libs/
./gradlew runGameTest -PgtOrder=order.txt    # 只跑 order.txt 里的 GameTest 环境，每行一个环境名，如 ac_bow_shot
```

- 改了 Bot 的行为，PR 必须带实机证明：同一场景、同样的人数和装备，改前改后各打一样多的局，附录像或日志，写明结果。没有证明的先不审。
- 只跑和改动直接相关的 GameTest，写明跑了哪些、结果如何。没有对应的，或者跑不了，说明原因。
- 不要引入新的失败，不要求全绿。有测试没过，就在分支起点的原版 `dev` 上用同样的条件再跑一次。报错相同，把基线提交号和两边的报错写进 PR，不用你修；报错不同，或者只有你的分支没过，先查清楚。
- `tools/gt/quarantine.txt` 是常规回归跳过的环境，里面有已知没过的，也有只供测量或要特殊跑法的。直接跑全部 GameTest 不会自动跳过它们。
- GameTest 的环境名在 `fabric/src/gametest/resources/data/fakesoldiers-gametest/test_environment/`，测试代码在 `fabric/src/gametest/java/`。
- 公开源码不含三份本地录像和第三方地图提取的地形夹具（都不进发行 JAR），下面 11 个环境缺文件，跑了必定报错：`ac_city_a`、`ac_city_b`、`ac_city_c`、`ac_city_load`、`ac_city_m`、`ac_w5_city_chase`、`ac_w5_air_chase`、`ac_replay_tower_down`、`ac_replay_tower_rim_shallow`、`ac_replay_tower_rim_deep`、`ac_replay_roof_stay`。
- 同一个工作目录一次只跑一个 Gradle 任务。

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

- 一个提交做一件事，说明写清楚改了什么、为什么。测试结果写在 PR 里。
- 提交时附 `Signed-off-by`（`git commit -s`），表示你有权提交这段代码，并同意按本仓库的许可发布。署名可以用 GitHub 的 noreply 邮箱。
- 文件和日志里不要留本机路径、邮箱、QQ 号等私人信息。

## 公开仓库与 PR

- 本仓库由作者的开发仓库导出，开发历史不公开。`dev` 是开发中的代码，不定期导出，可能不稳定。导出前跑过编译和单元测试，GameTest 没有全跑，可能有还没记录的失败。
- PR 不直接在本仓库合并。采纳的改动由作者应用到开发仓库，随后续版本发布，提交里用 `Co-authored-by` 署名贡献者。
