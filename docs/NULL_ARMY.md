# NULL 军团设计稿

依据：Unstable Universe wiki「NULL」词条（2026-10-24 抓取 wikitext）。只复刻游戏里能做出来的部分。

## 设定 → 实现

| 设定（wiki 原文要点） | 实现 |
|---|---|
| 黑色皮肤、乱码名字 | 名字随机生成；UUID 高 32 位带 `NULL` / `WRTH` / `ARMY` 标记，只表示「是本模组出的」、让 `ResolverMixin` 不联网答复档案；皮肤不看前缀，按卡查：生成时登记了卡的用那张卡，没登记的按名字查个体卡（`BotProfiles.dress`、`world/SkinCards`，generation_1206 G1.1），客户端 mixin 兜底；不用涂黑全部默认皮肤的资源包（LawFight 的 law 假人也用默认皮肤，会被误涂） |
| 名字由字母数字 → 夹下划线 → 几乎全下划线，象征逐步 NULL 化 | 士兵 10-13 位字母数字；将军 10-12 位、约四成下划线；指挥官 `____X____`；Wraith 同士兵 |
| 士兵：下界合金盔甲 + 下界合金色 flow 纹饰，保护 IV 耐久 III；下界合金剑 | 剑盾近战，跳劈暴击，冷却期间举盾 |
| 将军（General）：胸甲 redstone flow 纹饰；头目用多重射击黑色烟花弩 | 多重射击三连发黑色烟花弩，保持 8-16 格距离压制，贴脸换剑。定位是氛围组：烟花误伤友军属正常，但调低一点（2026-10-27 作者「误伤正常但调低一点」；2026-10-26 曾裁「不调」）：容忍度每将军抽 U[0.05, 0.25]，目标爆炸半径内的自己人按 2 份算 |
| 指挥官（Commander）：胸甲 quartz flow 纹饰；有鞘翅、重锤 | 与士兵同一个宿主、同一份快照与技能实例（一套大脑 S5）：背包里有锤时锤战技能包（`MacePack`：空战入口、出锤、换装、空中回正）的技能在跑；选目标、跟随、寻路、地面接近与游击后撤走 NULL 兵外壳与士兵近战段（同士兵）；设计见 `MACE.md` |
| Wraith：与 Spoke 结盟、Spoke 可招募的士兵；每名擅长的打法不同（矿车、锤、鞘翅锤，也有不擅长 PvP 的） | 兵种 `Rank.WRAITH`（阵营文件 `ranks.wraith`，kit `null:wraith` 绿宝石肋骨纹饰套），只在 SpokeIsHere 时期出兵（JamatoP 时期按 0 处理）；名字照士兵规则；与指挥官同一个大脑；锤空战十个原子各 +1、`habitSpread` 1.5、开局偏好不压地面，所以兵与兵打法差得更开；未编队进「未编队·Wraith」（`@0w`）。设计 `design/wraith.md` |
| 盾牌上是 NULL 旗帜 | wiki「Banner Patterns」的 NULL 旗帜命令：白底 + 11 层 |
| 下界传送门是主要武器和运输手段，可同步大量开门 | NULL Strike，见 `NULL_STRIKE.md` |
| 出现时天色变暗、伴随闪电 | 0.8.1 去掉（作者 10-30「去掉开门时花里胡哨的闪电和天空效果」）：开门与图腾易主清场都不再放闪电、不改天气；光效（Spoke 夜配色）是另一个开关，照旧 |
| Totem of NULL：持有者即首领；图腾触发时全体 NULL 被送进虚空；谁拿到图腾就效忠谁 | 持有者（背包任意位置）成为首领，NULL 跟随并保护首领；首领手持图腾触发后，全体 NULL 传送到虚空并移除 |

## 指令（权限 2）

```
面板「兵设置」（右键「生成」打开）设编制，外层第 5 行「生成」到末地待命，再开门「出兵」（入口见 README「面板入口：图腾与 /playerecho kit」）
/playerecho give totem                       领 Totem of NULL
/playerecho unit list | dismiss
```

## 目标与跟随

- 首领 = Totem of NULL 持有者；没人持有时 = 召唤者。首领换人时全体 NULL 编进新首领的队伍（首领没有队伍才拉进 `sr_army`），新首领移除 `sr.enemy` 标签。
- NULL Strike 出的兵可带追猎目标；看不见时只知大致方向、往那边搜，看见 / 听见后才锁定，之后按目标记忆（`SKILLS.md` §3.3、§3.8–§3.10），不读墙后实时位置；不同维度不追。目标失效后回到首领身边。
- 常规选敌以兵自身为中心；敌人包括敌对生物、带 `sr.enemy` 的玩家、敌对队伍成员（README「队伍与敌人」）。士兵 / 将军范围见 `SKILLS.md` §3.9，锤兵的获取范围与信息边界见 `MACE.md` §4.11。
- NULL 在场上限按存档配置，范围、默认值与迁移规则见 [`config unitcap`](COMMANDS.md#4-config-unitcap) 和 `UnitCap`，含等待上线的注册；独立重锤手不占此上限。
- 档位下限：NULL 的兵（含指挥官的锤兵大脑）没有 0 档，抽完把 0 档按该键 1 / 2 / 3 档的相对份额重抽（0.7.9 part 6，原为整块并入 1 档），其他阵营不变（作者 10-28，AC-ARMY-2）。

## 已知边界

- 档案由 `NullIds` / `ResolverMixin` 按 UUID 前缀标记不联网答复，皮肤按卡查（见上表第一行），客户端兜底依赖该标记；代码没有按 `online-mode` 禁用这条路径。若其他登录或假人流程改写 UUID、丢掉皮肤属性，可能退回默认皮肤，不能只凭在线 / 离线模式断言外观。

## 士气

群体原则见 `开发路线` §7 第 12 条；个体低血量回血 / 逃生仍按情境层执行。


## 图腾交接与自动退队（11-03，TODO 4z9r 本批实施）

首领资格与计分板队伍分别处理。只有确认一个有效且有资格的不同持有人时才发生交接：前持有人若仍在默认`sr_army`队就退出；若已在其它手动队伍则不动。暂时丢出、存末影箱、下线或图腾消耗后无人接任，不因“没拿图腾”退队。前持有人重新拾回有效图腾仍可依现行规则成为首领，但不会被首领/开门流程自动加回默认队；领取首领Kit（Spoke/JamatoP首领版本）解除这一限制，没有其它队伍时加入`sr_army`，已有手动队伍仍保留。只限制NULL领袖流程的自动入队，不拦截管理员显式队伍命令或其它用途的生成工具。

接任资格沿用原规则：带`NullArmy.TAG`或`PlayerEcho.TAG`的本Mod士兵不参与首领判定；其它玩家实体（包括不带上述标记的Carpet/外部假人）仍能持有图腾成为首领。没有把所有假人一概排除。新首领仍去除`sr.enemy`，军队与命令层按原流程交接。前持有人若实际退出默认队，只收到“NULL 队伍：已退出，领取首领 Kit 可重新加入”，其它在线接收者收到原“NULL 首领：名字”；都经动作栏，避免同tick首领公告挤掉本人退队原因。

存档只在现有`playerecho.json`新增`nullTotemOwnership`对象：`holder`为上一位确认持有人的UUID，`name`为其计分板名字，`needsKit`为等待首领Kit解除自动入队限制的UUID数组。上一位持有人离线时仍可按计分板名字移除其默认队成员资格。缺字段的旧档从下一位实际确认持有人开始建立历史，不猜测升级前未记录的前任；非法UUID忽略，不改现有`totemId`机制。无有效图腾时保留最后确认持有人，换存档加载会清除旧内存状态。未知对象字段保留。此处记录姓名用于原版离线计分板成员标识，不拿名字代替UUID作身份判断。

证据（本地运行日志，不随仓库发布，下同）：`totem-handoff-red1.log`/`-junit.xml`，真实掉落实体经原版onPlayerCollision由另一名Carpet玩家拾取，实际改变首领后前任仍在默认队，1必需场景失败。fix1该场通过。fix2扩为5场，4过1失败，实际捕获退队提示被同tick新首领公告合并挤掉（消息只剩首领公告，非测试噪声）；按上段分接收者修复。`totem-handoff-final.log`/`-junit.xml`5必需场景全过：真实拾取交接/双方自动退队、重新拿回图腾保持退队、实际领取首领Kit恢复、末影箱20tick无人持有与自己取回不退自定义队、真实交接保留自定义队、原持有人离线20tick不立即退队但别人实际捡到后离线计分板条目移除、本Mod标记假人不接任而移除标记后的外部玩家接任；另保留原AC-CMD-9三名真实士兵的姿态/攻击/驻守点与新首领指挥权。读取真实保存文件并调用NullTotem.load验证历史与needsKit恢复，未用伪造记录代替实际交接。

最终同一生产源码`totem-handoff-full.log`/`-junit.xml`为29必需场景、0failure/error/skip：上述5场与上轮24项Kit/列表/反馈/性能通知同时回归。`totem-handoff-final-checks.log`及同前缀-unit-reports：KitStore13、FactionKitsData7、NotifyRoute2、LeaderUiMigration7，共29项JUnit全过、0failure/error/skip，compileGametestJava、purity、MaceInputs和diff-check通过；`-full-package.log`的assemble/jarLoadCheck通过。测试清理自己的假人/队伍/掉落物并还原图腾模块状态。

当前候选`playerecho-0.8.5.2-preview.7.jar`（本地构建），2,286,271字节，SHA256 `1a1efac1690e07f01856cd2bdcccbfeccb38b53bacbfd2849ec6fe11db4aa691`；版本正确，366已编译测试类泄漏0，未安装。此条替代ui_text_pass.md §25的候选状态，旧hash均为历史构建。此阶段未跑全量单测/全部GameTest/客户端视觉、完整跨JVM退出重启、写盘失败恢复与异常断电；其中跨进程与写盘恢复的后续证据见下一节。也未在用户原存档或特定外部bot插件中复现“踢不出去”，没有据单一源码缺口断言原现象只有这个原因。外部系统若持续重写计分板队伍仍需另查。本批不核销总体战斗强度及其它TODO。


## 交接持久化故障恢复与跨进程验证（11-03，4z9r 后续）

NullTotem对交接历史、首领Kit解除限制、发放新编号与图腾消耗的保存结果进行检查。写盘返回false时保留已经实际发生的当前归属/队伍/物品事实，标记待保存；NullArmy在原生服务端tick中每20tick重试一次，成功后停止。重试序列化当前最新状态，不重放失败时的旧快照，也不要求再次转交图腾才能触发保存。换存档加载清除待保存标志与旧计时。其它模块偶尔成功写盘后最多多一次此模块的重试，不借此声称跨原版计分板/playerdata/Mod JSON具有原子事务。磁盘持续不可写时不能承诺停服前落盘。

故障证据：`totem-write-red1.log`/`-junit.xml`1必需场景真实失败：把实际playerecho.json写入目标阻断并保持跨原生服务端tick，另一个玩家真实拾取图腾、原持有人实时退队；恢复写入后等待50tick，磁盘仍记原持有人。`totem-write-fix1`同场通过。最终扩展场景把首次阻断保持35tick，覆盖持续失败后的再次尝试，再分别验证实际首领Kit领取/新图腾发放期间写盘失败后的最新编号与限制状态读回，以及真实原版1000伤害触发NULL副手图腾保命、使用统计增加、图腾消耗保存失败后恢复保存移除旧totemId；没有调用私有tick/flush或无关save冒充自动重试。

跨进程：`totem-restart-prepare1.log`/`-junit.xml`、`-resume1.log`/`-junit.xml`、`-unlocked1.log`/`-junit.xml`各1必需场景通过，均0failure/error/skip。准备进程真实A→B拾取转交后保存；第二个独立JVM用同一世界（-x cleanGameTestRunDir）在任何玩家上线前验证原版离线计分板，按原UUID登录、从原版playerdata恢复原图腾，A重新拾取仍不自动入队，领取实际首领Kit后只恢复A；第三个独立JVM再登录验证A已解锁、B仍受限制，并清理fixture、测试玩家物品和队伍及图腾模块数据。每次后续进程均断言RuntimeMXBean启动时间与前次记录不同，原totemId保持，未靠在JSON里重造图腾。三个场景源码相同、同一生产源码；过程仅在一次性测试世界运行，没有改用户存档。

最终同一生产源码`totem-persist-full.log`/`-junit.xml`30必需场景全过、0failure/error/skip，包含上一批29项加上述完整故障场景；三个跨JVM场景使用前述独立报告，不冒充与这30项同服运行。`totem-persist-full-checks.log`及同前缀-unit-reports为29项JUnit/4suites（KitStore13/FactionData7/NotifyRoute2/LeaderUiMigration7）全过、0failure/error/skip，compileGametestJava、purity、MaceInputs与diff-check通过；`-full-package.log` assemble/jarLoadCheck通过。

最新候选`playerecho-0.8.5.2-preview.7.jar`（本地构建），2,286,510字节，SHA256 `81a12d29426c5b3c5be436a0b5526f192a3d2f0278e7a5e3c11bd4917b484463`；版本正确，368已编译测试类泄漏0。未安装，上一节1a1efac等为历史构建。仍未验异常断电/持续磁盘不可写时跨三份原版与Mod数据的一致性、客户端视觉和用户原存档特定外部bot/地图反复改队伍；不把正常重启和恢复写盘等同断电安全。原全目标、其它UI/Wraith/赶路战斗与总体重锤强度对照继续保留。
