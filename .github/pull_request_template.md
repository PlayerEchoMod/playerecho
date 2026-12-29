<!-- PR 请提到 dev 分支。 / Please open the pull request against the dev branch. -->
<!-- 打架、选目标这些代码正在开发仓库重写，想改先开 issue 问一句。
     Combat and target choice are being rewritten in the development repository. Please open an issue before changing them. -->

## 改了什么，为什么 / What changed and why


## 实机证明 / Proof from the game

<!-- 改了 Bot 的行为就必须填。只改文档、翻译或构建写「不改行为」。
     Required if bot behaviour changes. For docs, translations or build files, write "no behaviour change". -->

- 场景 / Scene: <!-- 地图、人数、装备、用的命令 / map, numbers, kits, commands -->
- 改之前 / Before:
- 改之后 / After:
- 局数 / Rounds: <!-- 改前改后一样多 / the same number before and after -->
- 录像或日志 / Video or log:

## 检查 / Checks

- [ ] `./gradlew build` 通过 / passes
- [ ] `./gradlew :common:test checkBrainPurity` 全过 / all pass
- [ ] 提交带 `Signed-off-by`（`git commit -s`）/ Commits are signed off
- [ ] 读过 `CONTRIBUTING.md` / I have read `CONTRIBUTING.md`

没跑过的不要勾，写明原因。/ Leave a box empty if you did not run it, and say why.
