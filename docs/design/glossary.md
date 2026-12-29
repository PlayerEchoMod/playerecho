# 术语表（面向玩家的文字）

面向玩家的文字 = 聊天、动作栏、标题提示、面板按钮名与悬停说明、物品名与说明（lore）、命令反馈与错误、help、进入世界提示（`join_notice.json`）以及其他会显示给玩家的资源文字。代码注释、日志、内部 id / 键名 / 存档字段、设计稿不受本表约束。

**门禁**：`src/test/java/io/github/noncontextual/playerecho/TerminologyGateTest.java` 读 `src/test/resources/terminology.json`（禁用词、允许的写法、扫哪些文件和键），出现禁用词就判红并逐条列 file:line。本表改了，`terminology.json` 跟着改；两边不一致以本表为准。`terminology.json` 的 `legacy` 是旧版物品说明原文（如「主手右键己方 bot 查看信息」），`SpecialItemText` 靠它认出没有来源标记的旧物品，不显示、不能跟着改词；只在 `SpecialItemText.java` 里放行，同一句出现在别处照样判红。

## 用词

| 推荐用词 | 含义 | 禁用 / 不推荐的写法 | 备注（来源） |
|---|---|---|---|
| Bot / 我方 Bot | 本 mod 生成的单位的泛称；强调是自己这边的用「我方 Bot」 | 「兵」作泛称（「兵留下」「找不到兵」「<兵>」）；「士兵」作泛称（「士兵留在待命」）；小写独立词「bot」（「所选编队没有待命 bot」）。「兵」和小写「bot」门禁判红；「士兵」作泛称门禁查不出（兵种名放行），靠人看 | 作者 11-17「欢迎文本或者什么文本多用 Bot 和我方 Bot 这种词，别用 "兵"」；11-17 选择题 2、3：「士兵」作泛称的两处改 Bot，小写 bot 统一成 Bot。11-03 `界面文案审查记录` §2 曾定小写「bot」，以 11-17 的「Bot」为准。小写门禁只查含汉字的文字（纯英文的是异常信息、日志格式、bench 输出） |
| 假人（地图假人、Carpet 假人） | 不受本 mod 控制的 Carpet 假人 / 地图 NPC（地图自带的、`/player spawn` 出的）；Bot = 我方 Bot | 「地图 bot」「Carpet bot」（小写 bot 门禁判红，没有白名单） | AI 助手按作者 11-17「统一大写 Bot」裁定的用词区分：开发者页「地图假人摔伤」、`CarpetFall` 设置反馈、help「Carpet 假人摔落」 |
| 士兵 / 将军 / 指挥官 / Wraith、下界士兵、Cindercrest 士兵、新兵 / 老兵（难度名） | 兵种名、kit 名、难度预设名，是具体身份 | 「士兵」指全体单位（用 Bot） | 兵种名照旧（`界面文案审查记录` §2，11-03）；门禁白名单 |
| 入门兵、普通兵 | kit 名 / 说明里的兵种叫法：`faction_kits.json` `nether:entry`「Nether Kingdom 入门兵」、`cinder:soldier`「Cindercrest 普通兵」 | — | 作者 11-17 选择题 2：角色 / 兵种名，保留；门禁白名单 |
| 出兵、补兵 / 补充兵力 | 动作词：出兵按钮、出兵页、出兵范围、隐身出兵；编队补兵 | — | 作者 11-17 选择题 1：保留（动作词）；门禁白名单 |
| 兵种 | 单位的种类（kit 类别「兵种 4」、兵种池） | — | 也是 kit 选择的输入词（`KitStore` 别名），不改；门禁白名单 |
| 停火 | 交战姿态：站着挨打不还手 | 拒绝 | 作者 11-07 改名（`《编队姿态》旧稿` §1、末节） |
| 移动命令 | 一直生效的移动类命令 | 移动姿态 | 作者 11-07 |
| 坚守原地 | 就地站住不动 | 站定 | 作者 11-07 |
| 驻扎 | 移动命令：守一个位置 | 驻守 | 作者 11-07 |
| 即时指令 | 做一次就完的指令 | 一次性行动 | 作者 11-07 |
| 仪态 | 装备 / 朝向 / 动作的合并设置 | 装备姿态、注视、跳 / 蹲 分开叫 | 作者 11-07 |
| 首领 / 首领面板 | 带着信物、指挥军队的玩家；他的面板 | 领袖面板（旧设计稿用语） | 现行面板标题 `PanelTitle.LEADER`、`join_notice.json` |
| 信物 | 军队归属的凭证：NULL 图腾、LAW / 下界王国的盾 | — | `《军队模型》旧稿`（11-15） |
| 不可用：<原因> | 按钮现在点了不会生效时悬停说明的第一行（灰标签、黄原因，作者 11-26），点击时动作栏同一句 | 「不可用 原因」（空格）、把原因写在说明末尾、用红色 | 作者 11-17，见 `panel_rules.md` 守则 15；单元 `TerminologyGateTest.unavailableReasonGoesFirstGrayLabelYellowReason` 查旧格式 |
| 熟练度等级 1–5（1 最强） | Bot 打得多好；内部档 3 / 2 / 1 = 等级 1 / 3 / 5（`Proficiencies.tierOf` / `levelOf`） | 「档 1 / 2 / 3」「档 3」「三档」「档位」「第 1 档」「档：3」「档 %s」（门禁判红；`存档 / 读档 / 归档 / 档案 / 文档 / 换档` 与黑手党 kit 等级名 `铜档 / 铁档 / 金档 / 钻档` 放行；变体样例钉在 `TerminologyGateTest.retiredTermRulesCatchVariantsAndSpareOtherWords`）。开发命令 `unit <Bot> tier` 改的是内部值，写「内部档值」并注明 3 最强 = 等级 1 | 作者 12-16 dev 面板复查：三档制已退役，玩家 Cerise 按面板上的旧「档」读反了强弱；CONSTRAINTS C26登记 |
| 新兵 / 老兵 / 精锐 / 王牌 / 完全体（难度） | 难度预设，由弱到强 | 「难度 1 … 难度 5」「难度：1」（门禁判红） | 作者 12-16：数字难度和熟练度等级方向相反，改回文字名（commit 7562725cd） |
| `/pecho config <键>` | 服务器设置（如 `config unitcap`） | `/pecho set …`（不分大小写、不论斜杠和空格，门禁判红） | CMDV2-1213 删了 `set`；12-16 欢迎语里还残留 `set unitcap` |
| `/pecho dev spar player <Bot> [kit …] [tier …]` | 陪练写法，同 `bot … spawn` 的选项 | `dev spar <kit> <档>`、`dev spar sword 3`（不分大小写，门禁判红） | 陪练改用选项写法后欢迎语没跟上（12-16） |
| 偏好页的组：交战 / 重锤起手方式 / 空闲时的小动作 | 打法偏好页（`StylePrefPage`）能改的三组偏好表 | 把「撤离」「治疗」「接近」「追击」「空闲」当偏好组名（这几个词在别处另有正当用法，中文词门禁不拦；五个面板键 `pref.escape` 等由 terminology.json 拦） | 12-16 删掉没有代码读的五张偏好表（作者 12-16「好多个人习惯都应该改成效用函数」，`utility_unify_1211.md`「近似平手」节） |

修甲的距离门 `noRepairRange` 和固定预退阶段已退役，见 `brain_model.md` EFFECT1227。

内部退役的门事实 `SLOT_GROUND`、`SLOT_APPROACH` 仅供历史对照。现行条件见 `brain_model.md` EMERGE1226。
