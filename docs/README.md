# 文档索引 / Documentation

按下面的顺序读：先装上能玩，再查命令和面板，想改代码时读架构，想知道某个行为为什么这样做时读设计稿。每份文档只在这里列一行，内容以文档本身为准。

## 1. Install & play

- [../README.md](../README.md)：模组是什么、快速上手、已实现功能、已知问题、许可与权利声明。
- [../CONTRIBUTING.md](../CONTRIBUTING.md)：构建、测试、提交规则。
- [DOC_STYLE.md](DOC_STYLE.md)：文档、更新日志、面板文字的写法（学 v2fly，不写空话）。

## 2. Commands

- [COMMANDS.md](COMMANDS.md)：命令格式、权限、存档文件和面板流程表（第 10 节）。

## 3. Panels & army

- [design/panel_rules.md](design/panel_rules.md)：箱子面板通用守则（格子类别、点法、确认格、导航）。
- [design/offhand_token_1213.md](design/offhand_token_1213.md)：信物放副手时怎么下令（右键开面板只认主手）。
- [design/token_banner_1213.md](design/token_banner_1213.md)：信物盾牌图案自定义。
- [design/leaderless_roam_1210.md](design/leaderless_roam_1210.md)：首领不在时，跟随首领的编队在首领最后出现处附近自由活动。
- [design/staggered_spawn.md](design/staggered_spawn.md)：分批生成，避免出兵瞬间卡顿。
- [design/join_notice_1117.md](design/join_notice_1117.md)：进入世界提示。
- [design/quiet_join_1213.md](design/quiet_join_1213.md)：简化 Bot 进服 / 退出提示。
- [design/glossary.md](design/glossary.md)：面向玩家文字的术语表。

## 4. Architecture

- [../ARCHITECTURE.md](../ARCHITECTURE.md)：模块、包分层、一个 tick 的数据流、由测试强制的规则。
- [CONSTRAINTS.md](CONSTRAINTS.md)：全项目约束清单（改代码前对照）。
- [INPUT.md](INPUT.md)：原版输入契约：Bot 只发真人客户端能发的输入。
- [REALISM.md](REALISM.md)：真人物理与拟人行为的总设计。
- [design/brain_model.md](design/brain_model.md)：大脑五层：事实 → 情境 → 需要 → 技能 → 原子。
- [design/one_brain.md](design/one_brain.md)：所有兵共用一套大脑，差别只在 kit 与参数。
- [design/n3_need_layer.md](design/n3_need_layer.md)：需要层（打、逃、吃、补给）的选择、锁与打断。
- [design/atoms_framework.md](design/atoms_framework.md)：原子动作层的执行契约。
- [ATOMS.md](ATOMS.md)：原子动作、熟练度与连招。
- [SKILLS.md](SKILLS.md)：技能、熟练度与习惯架构（接口、仲裁、时间线）。
- [design/param_layers.md](design/param_layers.md)：参数分层：全局 → 阵营 → 兵种 → 个体 → 每次。
- [design/utility_1206.md](design/utility_1206.md)：效用函数：需要层的统一货币。
- [design/utility_unify_1211.md](design/utility_unify_1211.md)：所有行为统一成效用函数（期望值 × 偏好）。
- [design/movement_and_distance_policy_1209.md](design/movement_and_distance_policy_1209.md)：移动方式与距离偏好的统一来源。
- [design/engage_tiers.md](design/engage_tiers.md)：交战分档：远处的兵少想几次。
- [design/relations_1207.md](design/relations_1207.md)：敌我关系的统一入口。
- [SITUATIONS.md](SITUATIONS.md)：情境层：战斗与野外可见情况目录。

## 5. Design: behaviour

Army & factions

- [NULL_ARMY.md](NULL_ARMY.md)：NULL 军团：设定与实现的对应。
- [NULL_STRIKE.md](NULL_STRIKE.md)：NULL Strike：门阵出兵（移植自数据包）。
- [design/unify_boss_gates_1211.md](design/unify_boss_gates_1211.md)：首领出兵开门与远程开门。
- [design/skins_bundle.md](design/skins_bundle.md)：皮肤预下载包。
- [design/wraith.md](design/wraith.md)：The Wraiths：兵种、战术与补给。
- [design/mafia.md](design/mafia.md)：黑手党阵营。

Combat & abilities

- [MACE.md](MACE.md)：重锤手：风弹跳砸、鞘翅俯冲、切甲。
- [design/mace_defence_drift_design.md](design/mace_defence_drift_design.md)：防锤与战中风格漂移。
- [design/pvp_riptide_mace_cart.md](design/pvp_riptide_mace_cart.md)：激流锤与 TNT 矿车。
- [design/elytra_spear_1115.md](design/elytra_spear_1115.md)：烟花鞘翅 + 长矛冲锋。
- [design/slowfall_arrows_1115.md](design/slowfall_arrows_1115.md)：将军的缓降箭。
- [design/blast_defence.md](design/blast_defence.md)：防爆：举盾挡爆炸、离开爆炸范围。
- [design/web_play.md](design/web_play.md)：蜘蛛网：脱困与放网。
- [design/tnt_minecart.md](design/tnt_minecart.md)：TNT 矿车轰炸与门密度。
- [design/wither_cannon.md](design/wither_cannon.md)：凋灵炮。
- [design/mob_orbital.md](design/mob_orbital.md)：生物炮。
- [design/orbital_wolf_cannon_1124.md](design/orbital_wolf_cannon_1124.md)：轨道炮与狼炮钓竿。
- [design/pearl_crew.md](design/pearl_crew.md)：珍珠炮与队员登记投送。

Movement

- [NAVIGATION.md](NAVIGATION.md)：寻路与改地形（走、搭、垫、挖）。
- [DESCEND.md](DESCEND.md)：下高处：走下、珍珠、风弹、水、鞘翅。
- [design/stand_cells.md](design/stand_cells.md)：跟随站格：赶路和闲置不挤。
- [design/ledge_guard.md](design/ledge_guard.md)：靠边安全。
- [design/climb_back.md](design/climb_back.md)：爬回高处。
- [design/fall_rescue.md](design/fall_rescue.md)：失足下落的自救。
- [design/elytra_net_pilot.md](design/elytra_net_pilot.md)：鞘翅兜底落点与驾驶。
- [design/swimming.md](design/swimming.md)：游泳。
- [design/water_exit.md](design/water_exit.md)：出水。

设计稿里引用的工作记录（`docs/research`、`docs/waves`、`docs/history`、验收册等）不在公开仓库里，链接会失效；正文自成一体，不依赖它们。
