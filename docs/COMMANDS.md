# 命令（唯一来源）

0.8.0 起模组名 PlayerEcho（Fabric mod id `playerecho`，作者 10-29 定名），全部命令收进一个根 `/playerecho`，短别名 `/pecho`（Brigadier redirect，`/pecho <任何子命令>` 与 `/playerecho <同一子命令>` 等价）。本文件是命令与旧→新对照的唯一来源；README 与各设计文档只写 `/playerecho …` 的具体用法并指向这里，不再重抄整张表。验收见 `验收记录` §16b（AC-NAME-*）。

## 第一次用，先叫一个 Bot 跟着你

需要管理员权限（OP 等级 2 及以上）。找块空地，按 **T** 打开聊天栏。每次粘贴一条完整指令，按 **Enter** 执行。这组指令不需要信物。

**1. 召唤 Echo。** 它会出现在沿 X 轴正方向 3 格的位置，使用剑术套装。名字被占用时，把下面每条指令里的 `Echo` 都换成同一个新名字。

```text
/pecho bot Echo spawn at ~3 ~ ~ kit mctiers sword tier 2
```

**2. 等 Echo 出现后让它跟随。** 走远几格，看看它有没有跟上。

```text
/pecho bot Echo follow
```

**3. 让它停下。** 它会结束临时攻击，在原地待命。遇敌时仍可交战。

```text
/pecho bot Echo stop
```

| 接下来想做什么 | 输入这条指令 |
|---|---|
| 查看 Echo 当前的状态 | `/pecho bot Echo status` |
| 让 Echo 停火 | `/pecho bot Echo stance ceasefire` |
| 恢复主动交战 | `/pecho bot Echo stance active` |
| 把熟练度调到最低 | `/pecho bot Echo tier 5` |
| 结束练习，移除 Echo | `/pecho bot Echo kill` |

想找其他指令，输入 `/pecho help bot` 或 `/pecho help army`。点击帮助里的指令可填入聊天栏，按 **Tab** 看可选值。下表里的 `<…>` 需要换成具体的值，`[…]` 可以省略，输入时去掉括号。

## 1. 命令树

权限：「管理员」= 权限等级 2（`GAMEMASTERS_CHECK`），与 0.7.9 各旧根的要求相同。作者 11-06 夜起 `/playerecho`、`/pecho` 整棵树只给管理员（根节点 `requires`，非管理员的命令树里没有它们，执行时 Brigadier 照样再判）；下表「持信物」= 管理员且持阵营有效信物，「仅管理员」的行过了根不再另判（判断只在 `access/Perm`，子节点不挂 `requires`，守卫 `CommandTreeTest.subNodesDoNotRecheckTheRoot`、`ArchitectureGuardTest.permissionChecksOnlyInPerm`，AG1128 R8.5）；kit 领取另看领的人本人是不是管理员（`Perm.kitClaim`）。非管理员领袖用主手右键信物开首领面板，面板按钮不走命令，照常可用。

语法（CMDV2-1213，《命令语法》旧稿）：`/pecho <名词> [<阵营>] <动词> [参数…] [@编队]`。领袖类名词 `army`、`squad`、`gate`、`cannon`、`tnt` 与 `config` 的阵营键后可写阵营 id（`army null stance passive`），不写 = 手上那件信物的军队（只带一件就是那一件，带几件又没拿在手上时要写）；尾部可写 `@<0–27>[,<n>…]`（0 = 未编队五个池一起；`0s` / `0g` / `0c` / `0p` / `0w` = 未编队·士兵 / 将军 / 指挥官 / 特殊 / Wraith）或 `@all`，不写 = 上一组编队（默认名下全部）。每个词按 Tab 补全；领袖类命令的叶子与面板按钮发同一个分发动作（`LeaderDispatcher.Action`），命令树、`help` 与「用法：」回执由 `LeaderCommands.VERBS` 一张表生成。布尔值处处收 `on` / `off` / `true` / `false` / `toggle`（toggle = 取反当前值）。命令回执前缀 `[PlayerEcho]`；领袖命令的成功回执进动作栏。

| 组 | 命令 | 权限 | 作用 |
|---|---|---|---|
| — | `/playerecho`、`/pecho` | 仅管理员 | 玩家打开入口面板，点「装备 Kit」或「召唤角色」进入对应面板。控制台仍显示帮助 |
| help | `/playerecho help [<名词>]` | 仅管理员 | 列出每个组和它的子命令，每条可点击：点一下把命令填进聊天栏（`suggest_command`），不直接执行 |
| army | `/playerecho army [<阵营>]` | 管理员且持阵营有效信物 | 打开首领面板（同主手持信物右键；写了阵营 = 打开那支军队的面板）；11-06 夜起要管理员，非管理员领袖右键信物开。设计 首领命令设计 |
| army | `army stance <active\|passive\|ceasefire>` | 持信物 | 交战姿态（`《编队姿态》旧稿` §2；带「姿态 / 命令 / 仪态」的设了一直生效直到改，「即时指令」做一次就完。选项来自 `fakesoldiers/leader_orders.json`）：主动交战 = 主动目标 ∪ 打过我们的 ∪ 首领正在打的 ∪ 首要目标；被动交战 = 只打 打过我们的（首领或本军兵被它伤到）∪ 首领正在打的（首领 5 秒内打中过的）∪ 首要目标，不再主动打敌对怪；停火 = 站着挨打、不还手、不躲不撤、不应呼救，只打首要目标（吃喝 / 图腾照常）。首领先打的不进反击记录 |
| army | `army target set <玩家…>` / `target clear` | 持信物 | 首要目标（stance_v3 §2）：所选编队猎杀这些玩家（在线、其他队伍；本人、队友、本mod的兵被拒）——没有进行中的攻击时，按 `order attack` 去打离编队最近、同维度、活着的那名，打完 / 换维度回到移动命令再接着找；三档交战姿态下都打（坚守原地的编队不去追，只打够得着的）。设了一直有效，直到改设、清空，或那名玩家真阵亡（不死图腾挡下的不算）/ 下线（即从集合里移除，作者 11-07）。存 `leaderOrders.<阵营>.primary` |
| army | `army order area [x y z] [半径]` | 持信物 | 守一个区域。不写坐标 = 你脚下，坐标可以写 `~ ~ ~`。半径是 0–128 的整数，单位是格：0 = 站住不动，只打站在原地够得着的敌人，被推开就走回来（不写坐标时每名 Bot 站在自己脚下，写了坐标就先走过去）；1–7 = 在那里列队，8 以上 = 在圈里走动，敌人进圈就打，追出圈的距离是半径的一半（最少 8 格，最多 16 格）。不写半径 = 在那里列队，追敌距离由每名 Bot 的习惯决定。走不到时停在原地，并通知一次 |
| army | `army order follow [<1–27>\|player <玩家>] [radius <半径>]` | 持信物 | 跟随。不写对象 = 跟随你；写编号 = 跟随第 N 队，两队不能互相跟随，那一队空了改回跟随你；`player <玩家>` = 跟随这名玩家，他下线或换维度时 Bot 停在原地，回来接着跟。半径是 4–128 的整数：跟随对象走出这个半径，Bot 才跟上去；敌人进圈就打，追敌距离同区域。不写半径 = 贴身跟随，追敌距离由视距决定 |
| army | `army order patrol <loop\|line> x1 y1 z1 x2 y2 z2 … [radius <半径>]` | 持信物 | 巡逻：2–32 个路点、同维度、相邻 ≤ 256 格；loop 首尾相连，line 来回走。半径是 1–128 的整数，从路线上最近的点算，敌人进圈就打，追敌距离同区域。不写半径 = 追敌距离由每名 Bot 的习惯决定 |
| army | `army order attack <玩家\|实体 UUID>` / `order attack end` | 持信物 | 攻击（临时指令：兵只知道下令时的位置，看见或听到喊话才打，400 tick 没人看见结束；同一目标 = 刷新位置）/ 结束攻击、回到之前的指令 |
| army | `army status [@编队]` | 持信物 | 状态（进聊天栏）：各编队成员、交战姿态与移动命令、攻击、反击记录条数；写编队时显示它的巡逻路线 |
| army | `army stage fill [<编队>]` | 持信物且本阵营声明了出兵方式（NULL） | 生成命令里的填入缺额（同生成页「填入缺额」，11-08）：本军全部（或所写的 `1,3` / `@7`）模板队按缺额先从对应种类的未编队池调，仍缺才生成到末地待命；人物在别的编队只显示不挪；撞上限少生成的留作缺额。模板缺额只能用这条或生成页生成 |
| army | `army stage \| deploy [<编队>] \| dismiss \| pause <on\|off\|toggle>` | 持信物且本阵营声明了出兵方式（NULL） | 生成（写了编队 = 只送这些编队的待命兵，如 `deploy 1,3`；不写 = 全部带 ns.deploy 标签的，11-07）/ 解散 / 出兵暂停（写法同其他开关：on / off / toggle / true / false） |
| config | `config <soldiers\|generals\|commanders\|wraith\|slicee\|formation> <值>` / `config deploy <batch\|surge>` / `config deploywave <1-8>` / `config deploygap <5-100>` / `config transport <gate\|pearl>` / `config idlefill <on\|off>` / `config roleskill <underscore:witherCannon\|underscore:mobOrbital> <on\|off>`（特殊角色 _________ 在场时自动放凋零炮 / 怪物轨道炮，缺省关，special_role_autoskills_1210；面板 = 首领面板右上角右键） / `config block <end_stone\|netherrack\|cobblestone\|obsidian>`（11-08 起 = 没单独设搭路方块的编队的默认，将军照旧黑曜石；面板「搭路方块」选编队页「全选」也改它）/ `config squadblock <编队> <材料\|clear>`（clear = 回到默认） / `config terrain <on\|off>`（11-08 起 = 没单独设地形破坏的编队的默认；面板「地形破坏」选编队页「全选」也改它）/ `config squadterrain <编队> <on\|off\|clear>`（编队写 1–27 或 0s / 0g / 0c / 0w / 0p，只改这一队，clear = 跟随全军） / `army enemy list \| add \| remove` | 持信物 | 兵设置 / 出兵方式（分批式默认，每波每门、波间隔只对分批式生效；超范围按上下限收紧，NULL_STRIKE.md「出兵方式」）/ 闲散兵补缺（每支军队一个，默认开：缺兵的模板队从对应种类的未编队池里调空闲的通用兵）/ 敌对队伍 |
| gate | `gate open\|close` / `gate net <批次> <on\|off>`（这一批门开 / 关网络功能；关 = 普通地狱门去下界，退出全服门网；开门缺省开，gate_network_1210 §12） / `gate dest <random\|track <玩家> [attack <编队>]\|<批次…>>`（首领个人的进门目的地，存在这支军队里；没设 = 随机） / `config <shape\|gates\|layers\|interval\|placement\|density\|hoverheight\|closeorder\|closeinterval> <值>`（density = `sparse\|normal\|dense\|packed`，11-12，`design/tnt_minecart.md` §1；hoverheight = `low\|standard\|high\|very_high`，§4.2） / `gate centre self\|crosshair\|player <UUID>` / `cannon fire\|stop`（stop = 停掉自己名下的剩余连发与在飞弹头，12-13） / `config cannon.pattern <disc\|hemisphere\|multiround>` / `config cannon.count <图样> <1–20000>` / `config cannon.height <图样> <格数>` / `config cannon.diameter <图样> <格数>` / `config cannon.tracking <lock_first\|retrack>` / `cannon template <模板名>`（凋零炮破坏地形由开发者面板统一控制，命令不收） / `cannon centre self\|crosshair\|player <UUID>\|entity <UUID>` / `tnt fire\|stop` / `config tnt.<waves 1–16\|gap 5–100\|gates <1–128\|half>\|carts 1–4\|speed <0–0.4\|auto>\|spread 0–30\|batch <auto\|1–9>>`（11-12，超范围按上下限收紧） / `config spokenight on\|off` / `config deathsound on\|off` | 持信物且本阵营声明了该能力（NULL） | NULL 的独有能力；开启仅创建门，出兵须有真实就绪门；开门中心独立于攻击目标；凋零轨道炮（命令名 `cannon` 不变）见 design/wither_cannon.md（没有冷却，作者 11-07）；TNT 矿车轰炸（`tnt`）见 design/tnt_minecart.md §2（按保存的手动门批次发射（auto 沿用当前选择，1–9 为本玩家本军队的指定批次，缺失时拒绝），不消耗物资，冷却 = 轰炸时长 + 200 tick；地形破坏只由 dev 全局控制，旧 tnt set blocks 不再提供局部覆盖，作者 11-12） |
| squad | `squad template list` / `template set <名> <士兵> <将军> <指挥官> [wraith <n>] [<人物 id>…]` / `template rename <旧名> <新名>` / `template delete <名>` | 持信物 | 编队模板（按玩家 × 阵营存，每阵营最多 9 个；人物 id：`slicee`、`underscore`）：列出（聊天栏）/ 新建或覆盖（同步绑定它的编队）/ 改名 / 删除（被绑定时拒绝）。设计 《编队模板》旧稿 |
| squad | `squad new <模板名> [<1–27>]` | 持信物 | 从模板建队：占编号最小的（或指定的）空编队、绑定模板，从未编队池调合适的兵与人物；不生成（作者 11-08「编队只管编队」），缺的留作「缺 N」，回执带「池里没有可调的兵，去生成界面补兵」；用 `army stage fill` 或生成页「填入缺额」补 |
| army | `army reinforce [@n[,m…]]` | 持信物 | 补充兵力：本军全部（或所选）模板队按缺额从对应种类的未编队池调；不生成（11-08），池里没有时回执「池里没有可调的兵，去生成界面补兵」；人物在别的编队时只显示不挪，在未编队·特殊时直接分配。`leader squad prepare` 已删 |
| army | `army autofill <on\|off\|toggle> @<编队>` | 持信物 | 模板队自动补兵：每 2 分钟按缺额补，先调未编队池、仍缺才生成，从地狱门出来，直接进这一队。编队页「自动补兵」同一个开关 |
| squad | `squad assign <兵名或人物名> <0–27>` | 持信物 | 把兵放进第 n 队（`0` = 它自己种类的未编队池，亲手放入的不参与闲散兵补缺）；移进空编队 = 建手动队，手动队永不补、一变空就撤销 |
| squad | `squad disband <n>[,<m>…]` | 持信物 | 解散第 1–27 队：成员各回自己种类的未编队池，编队重置为默认、模板绑定清掉 |
| squad | `squad merge <n>,<n>[,…]` | 持信物 | 合并（第 2 期 11-01）：所选编队的成员都进编号最小的第 1–27 队，它保留姿态与指令；其余第 1–27 队清空并恢复默认，参与的池只清空；写法同编队（`0` = 四池，`0s` 等 = 单个池），少于两项或没有第 1–27 队时拒绝 |
| squad | `squad ceremony [show]` / `ceremony posture <编队> [<项> <值>]…`（项：装备 `armor on\|off`、`main <物品>`、`off <物品>`、`left\|right none\|hold\|tap`；朝向 `facing default\|plus_x\|plus_z\|minus_x\|minus_z\|leader\|away\|same\|block\|player`、`faceBlock x,y,z`、`facePlayer <uuid> facePlayerName <名>`、`pitch default\|-90…90`；动作 `jump default\|hold\|off`、`crouch default\|tap\|hold\|off`；另收 `formation` / `spacing`）/ `ceremony equip <编队> …`（只收装备与动作的项；旧写法 `hands normal\|empty` 照收）/ `ceremony look <编队> …`（只收朝向的项）/ `ceremony cancel [<编队>]` / `ceremony action <splash\|stealth> <编队>` / `ceremony apply <编队> [<项> <值>]…`（旧写法） | 持信物（根命令只给管理员） | 仪态（`《编队姿态》旧稿` §4–§6，AC-STANCE3-*）：每个编队一份，设了一直生效、直到再改（名字里带「姿态 / 命令 / 仪态」的都是这样），打起来也照设定；跟随首领时，posture 支持 `formation keep\|line\|column\|square\|circle`、`spacing 1–6`、`columns 0–27`。方阵每排人数为 0 时自动，指定时末排居中。posture / equip / look 只改写了的项，没写的项各编队保持原样；左右键互斥。物品 = `default`（照常）\|`empty`（空手）\|一类（`sword` … `tool`，同 `Ceremony.Hold`），兵背包里没有这一类 → 那只手空，主副手要同一件、只有一件时主手优先。cancel = 按键与朝向清回默认（交战姿态不动）。action = 即时指令（做一次就完）：所选编队此刻在场的兵各喷一次隐身（站得近的合用一瓶，团内两两 ≤ 3 格，离团心最近的有药兵扔脚下；单独的按习惯往上 / 往脚下扔），stealth（预设）另把这些编队的仪态设成 盔甲脱 + 主副手空手。编队 `0` 表示全部未编队池。 |
| army | `army returnstage @<编队>` | 持信物 | 把已出兵的这些编队撤回末地待命（同编队页「撤回待命」） |
| army | `army unassign` | 持信物 | 解除分配给号角的隐身投送（同面板「解除分配」） |
| army | `army reclaim <玩家>` | 持信物 | 把隐身投送时收起的旧装备放回这名角色的背包或潜影盒；放不下就不动 |
| army | `army targets <生物种类\|all> <on\|off>` | 持信物 | 主动目标：被动 / 中立生物里哪些种类当敌人打（同交战设置页；all = 全选 / 全不选） |
| dev | `dev as <阵营> <army\|squad\|gate\|cannon\|tnt\|config> …` | 管理员 | 不持信物代某阵营领袖下命令（原 `dev leader <阵营> …`；`squad new` 除外；编队不写 = @all），回执带 [dev] |
| dev | `dev stab <玩家>` | 管理员 | 原 `strike stab` |
| summon | `/playerecho summon`、`summon <名字> [at <x y z>] [target <玩家>]`、`summon <名字> fresh`、`summon <名字> remove` | 管理员 | 不带名字打开召唤面板；召唤 / 撤下角色（fresh = 不接管残部重新召唤）。生成敌军 → 选目标 → 敌军编队设置，分队设置跟随阵型、间距、方阵每排人数和已有凋零炮的波次。只影响本次新召唤，补员沿用原设置，退出操作页清空草稿。Wemmbu、FlameFrags 没有军队，召唤出来是带 `ffa` 的独立 Bot。Agyl 单人队可在召唤面板的预设中选择。 |
| welcome | `/playerecho welcome` | 管理员 | 再看一遍进入世界提示 |
| language | `/playerecho language zh` / `en` / `auto` | 管理员 | 选择自己看到的界面语言：中文、英文，或跟随游戏语言（默认）。只影响自己 |
| give | `give totem [<阵营>] [confirm\|force]` | 管理员 | 领信物（不写阵营 = NULL；confirm = 确认解散有兵的军队后重发，force = 信物在别人身上也强制重发） |
| unit | `unit list \| dismiss` | 管理员 | 列出 / 解散全服所有阵营的 Bot（原 `army list \| dismiss`；`army dismiss` 现在是阵营动作，只解散这支军队） |
| unit | `unit spawn <soldier\|general\|commander\|wraith\|slicee\|underscore> [n]` | 管理员 | 开发测试：在执行位置直接生成（不经末地待命）；具名人物全服唯一；指挥官最多 26 名（名字 `____A____`–`____Z____`），字母用完时生成到用完为止，回执写拒绝几名（AC-NAME-12） |
| bot | `bot <名字> spawn [at <x y z>] [player <预设玩家>] [kit <kit>] [style <打法>] [proficiency <熟练度>] [skin <皮肤>] [tier <0-5>] [tag <标签>] [team <队伍>] [ffa]` | 管理员 | 生成独立 Bot（《独立 Bot 命令》旧稿 §3）：自己一支军队、不属任何阵营；选项顺序随意。五样各自独立：player 给 kit、打法、皮肤的缺省，kit / style / skin 各自覆盖；都不写时装备用 NULL 普通 Bot 的，打法与熟练度用中性默认（打法 `preset:soldier`、熟练度 `preset:neutral`：只叠 defaults.json，等级 1、无修正），皮肤按名字找（内置皮肤包里有就用，否则后台向 Mojang 拉同名正版账号的皮肤，查不到回退原版皮肤）；名字不决定装备和打法。kit / style / player / proficiency 写法同 `kit give`，另有 `eras <家族> <时期>`、`mctiers <类>`；style 与 proficiency 另可写 `preset:<kit id>`（那名预设玩家的）或 `custom:<编号>`（自建打法 / 自建熟练度，《玩家层与阵营层》旧稿 §2c），编号不存在时报错、不召；player、style、proficiency 也可写数据包引用 `<命名空间>:<路径>`（文件在 `data/<命名空间>/playerecho/bots\|styles\|proficiencies/<路径>.json`，`/reload` 重读）；选自建 kit 当打法写 kit 名（如 `自建 3`）或 `preset:custom:<kit 编号>`，字面 `custom:<编号>` 指自建打法；proficiency 不写时继承所选 Bot 的熟练度；skin 可写 vanilla / null / wraith / 人物名 / 正版玩家 ID（未命中内置皮肤包时后台异步向 Mojang 拉取，离线或查不到回退原版皮肤）/ `library:<名字>`（皮肤库 `config/playerecho/skins/<名字>.png`，文件不在时报错、不召；只有装了模组且本机有同名文件的客户端看得到，design/skins_bundle.md「皮肤库」）；出身按打法那名预设玩家；tier 1–5 只设基础等级（1 最强，5 最弱），保留各项修正，不写时沿用熟练度的基础等级；team = 进原版队伍（同队互为自己人）；ffa = 自由混战（非同原版队伍的玩家与 Bot 皆为敌对，落地自动开打） |
| map | `map ally <玩家> <bot\|squad\|generation> <引用> [at <x y z>]` | 管理员 | 地图作者（protocols_1214 §10）：按公共引用（`preset:` 或数据包 `<命名空间>:<路径>`）把一名 Bot、一份编制或一份生成并入这名真人的个人军队，走召唤同一条入队服务；at 缺省 = 玩家脚下，可用 `~` |
| bot | `bot batch <前缀> <数量 1–64> [选项…]` | 管理员 | 批量生成 前缀1 … 前缀N，围成一圈；名字或在场上限有问题时一个都不生成 |
| bot | `bot squad <编制> [选项…]` | 管理员 | 按编制生成一批独立 Bot（protocols_1217 §4）：每行按 `count` 生成这么多名、Bot 用那一行的，名字按 Bot 的起名规则现抽，围成一圈；不建军队、不发信物，剩余数与维持数不生效。编制写 `preset:<军队>/<领袖>`（内置）或数据包引用 `<命名空间>:<路径>`，Tab 补全；选项同 `bot … spawn`，不收 player；名字用尽、Bot 不存在或超过在场上限时一个都不生成 |
| bot | `bot new <名字>`、`bot copy <Bot> <名字>` | 管理员 | 新建自建 Bot：`new` 的内容和默认 Bot 一样，`copy` 的内容和所写的 Bot 一样，内置和自建都能复制。`<Bot>` 写名字、自建编号或引用（`preset:…`、`custom:<编号>`），带空格、中文或冒号时加引号，按 Tab 补全会自己加 |
| bot | `bot rename <Bot> <名字>`、`bot delete <Bot>` | 管理员 | 仅自建。还有编制或配置在用时不删 |
| bot | `bot set <Bot> kit\|skin <值>` | 管理员 | 仅自建。Kit 的写法同 `kit give`；皮肤写名字、引用，或服务器皮肤文件夹里的文件名。按权重随机写 `sword=2,axe=1` |
| bot | `bot set <Bot> style\|proficiency\|naming <名字>`、`bot set <Bot> nick <玩家名>` | 管理员 | 仅自建。打法、熟练度、起名规则；`nick` 是固定名字，和起名规则只能用一个，后写的算 |
| style、proficiency | `style new <名字>`、`style copy <打法> <名字>`、`style rename <打法> <名字>`、`style icon <打法>`、`style delete <打法>`；`proficiency` 的五条相同 | 管理员 | 自建打法、自建熟练度。`new` 从中性的开始。复制打法是以原来的为底，底变了跟着变；复制熟练度是照抄一份。图标用主手物品的种类，空手恢复默认。还在用时不删。名字的写法同 `bot copy` |
| style | `style set <打法> habit <习惯> <值>` | 管理员 | 仅自建。开关写 `on`、`off` 或概率 `0.3`；数值写 `20` 或范围 `20-60`；按权重写 `shield=2,totem=1`；`default` 沿用底打法；也收分布 JSON |
| style | `style set <打法> pref <偏好> <倍率>` | 管理员 | 仅自建。偏好写 `组.做法`，或只在一种情境里生效的 `组.情境.做法`，按 Tab 看全部。0 = 不用，1 或 `default` = 不变 |
| proficiency | `proficiency set <熟练度> base <等级>` | 管理员 | 仅自建。固定等级 0–5（1 最强，0 = T0 测试中），按权重抽写 `1=2,3=1` |
| proficiency | `proficiency set <熟练度> all <级数>`、`proficiency set <熟练度> skill <技能> <级数>` | 管理员 | 仅自建。-4 到 4，正数变弱；0 = 不调整 |
| names | `names new <名字池> <名字表>` | 管理员 | 新建自建名字池，Bot 用 `bot set <Bot> naming <名字池>` 来选。名字表写 `Jack=2,Anne`，等号后是权重，不写算 1 |
| names | `names add <名字池> <名字表>`、`names remove <名字池> <玩家名>` | 管理员 | 加名字，已有的改权重；去掉一个名字 |
| names | `names rename <名字池> <名字>`、`names delete <名字池>` | 管理员 | 还有 Bot 在用时不删 |
| plan | `plan new <名字>`、`plan copy <方案> <名字>`、`plan rename <方案> <名字>`、`plan delete <方案>` | 管理员 | 自建随机方案。`new` 从「不随机」开始；`copy` 以原来的为基础方案，基础方案变了跟着变。还有 Kit 或别的方案在用时不删。给 Kit 选方案用 `kit plan` |
| plan | `plan set <方案> base <方案>` | 管理员 | 仅自建。换基础方案，最多三层自建，不能互相引用 |
| plan | `plan set <方案> replace\|junk\|enchant\|durability\|count <on\|off\|default>` | 管理员 | 仅自建。五个步骤的开关；`default` 跟随基础方案 |
| plan | `plan set <方案> <细项> <on\|off\|default\|值>` | 管理员 | 仅自建。数值细项 `junk.pieces`、`junk.count`、`enchant.level`、`durability.left`、`count.factor` 写数字、范围 `2-5` 或 `2=1,5=3`；概率 `replace.dye.chance`、`replace.trim.chance`、`enchant.chance` 写 `0.3`；材质 `replace.armor`、`replace.sword`、`replace.tools` 写 `iron=2,diamond=1`；物品 `replace.blocks`、`replace.supplies`、`junk.kinds` 写 `dirt=2,stone=1` |
| faction | `faction copy <军队> <名字>`、`faction new <名字>`、`faction rename <军队> <名字>`、`faction delete <军队>`、`faction icon <军队>` | 管理员 | 自建军队。名字带空格或中文、后面还有别的词时要加引号；`icon` 用手上的物品当图标。有配置在用时不删 |
| faction | `faction apply <军队>` | 管理员 | 仅内置。把这份编制套用为维持在场的人数 |
| faction | `faction maintain <阵营>`、`… set <行> <人数>`、`… reset` | 管理员 | 自动化开启时各行维持几名在场：列出、改一行（0 = 不补）、恢复为编制里的数量。阵营写 `null` 这样的 id |
| faction | `faction replace <军队> <兵种> <Bot\|remove\|default>` | 管理员 | 替换兵种，对你召唤的这支军队生效。`remove` = 不出场，`default` = 恢复 |
| faction | `faction squad <军队> <队号>` | 管理员 | 列出这支编队的每一行：行号、Bot、人数 |
| faction | `faction squad <军队> <队号> row <行> bot <Bot\|default>`、`… row <行> count <人数\|default>` | 管理员 | 改一行的 Bot、人数。内置军队也能改，只对你生效；人数 0 = 不出场，`default` 恢复 |
| faction | `faction squad <军队> <队号> row <行> reserve <布尔>`、`… entrance <方式\|default>`、`… leader <布尔>`、`… remove` | 管理员 | 仅自建。预备、这一行自己的入场方式、改为首领或成员、删除这一行 |
| faction | `faction squad <军队> add`、`faction squad <军队> <队号> remove`、`… add <Bot>`、`… leader <Bot>`、`… era <时期\|none>`、`… entrance <方式>`、`… after <attack\|follow>` | 管理员 | 仅自建。增删编队、加一行 Bot、加首领、时期、本队入场方式、入场后进攻还是跟随 |
| faction | `faction skill <军队> <技能> <布尔>`、`faction leaderkit <军队> <Kit\|none>` | 管理员 | 仅自建。军队技能、首领装备 |
| bot | `bot list` | 管理员 | 列出独立 Bot，点名字填入 `/pecho bot <名字> ` |
| bot | `bot <Bot> attack <目标>` / `follow [<玩家> [<半径>]]` / `area [x y z] [半径]` / `stance <active\|passive\|ceasefire>` / `stop [attack]` / `status` | 管理员 | 下令；`<Bot>` = 名字或选择器（`@a[tag=red]`），只匹配独立 Bot。与领袖命令同一个 Action：attack = 攻击（临时）、follow = 跟随玩家（默认你）、area = 守一个区域（同 `army order area`）、stop = 结束攻击并站在原地、stop attack = 只结束攻击。生成后默认以生成点为中心自由活动；没有下过带半径的指令时，独立 Bot 追敌不设距离上限，丢了目标去最后看见对手的地方附近找；找完或打完就在当时所在处附近自由活动，不回生成点；attack 令结束后照旧回到原来的活动中心 |
| bot | `bot <Bot> ffa [on\|off]` | 管理员 | 自由混战：和不在同一个原版队伍的玩家、Bot 开打，同队不打；没进队伍的 Bot 之间也互打。不写 = 开。两队对打只要给其中一队开：`bot @a[team=111] ffa`。姿态是被动或停火时不会主动开打 |
| bot | `bot <Bot> kit <kit>` / `tier <0-5>`（熟练度等级，1 最强，0 = T0 测试中） | 管理员 | 换装（只换背包与末影箱；锤战 kit 只能生成时给）/ 改熟练度 |
| bot | `bot <Bot> kill [confirm]` | 管理员 | 移除；选中多名要加 confirm |
| crew | `crew leave` / `crew accept <token>` / `crew deny <token>` | 仅管理员 | 珍珠投送队员登记（design/pearl_crew.md §4）：队员只能是管理员（作者 11-06 夜）；首领在编队页「队员登记」邀请（邀请非管理员当场回「珍珠队员只能是管理员」，不发邀请；名单里不是管理员的行在启动、读名单、发射前删掉），对方聊天栏点 [加入] / [拒绝]（即 accept / deny，60 秒过期）；登记即同意由首领用珍珠投送，`leave` 本人退出 |
| kit | `/playerecho kit`（= `kit panel`） | 仅管理员 | 打开 kit 列表 |
| kit | `kit give <类别> <编号>`、`kit give <内置 id>`、`kit give <自建名字>`，后面可加 `<玩家>` | 仅管理员 | 领 kit；写了在线玩家的名字就发给对方（列表左键同样只限管理员，作者 11-06 夜「kit 只给 op」，取代 11-05 的 `set kitclaim` 开关，旧存档的 `kitClaim` 键读档时删掉；含末影箱规则；回执进动作栏；只换装备、不发信物；要信物用 `give totem`，面板左键领首领 kit 会一起发，见 design/kit_token_oneclick_1216.md）。类别内编号（10-31 起，`《阵营 kit》旧稿` §1.2）：类别写 `领袖`/`leader`/`l`、`兵种`/`troop`/`t`、`陌生人与怪胎`/`怪胎`/`freak`/`f`、`自建`/`custom`/`c`，例 `kit give 兵种 4`、`kit give 自建 3`；编号就是列表按钮上的「类别 #编号」。内置 kit 也可写字符串 id（`kit give law:lawman`、`kit give fac:Wemmbu`），id 永不改。自建编号存在存档里、删除不回收，加内置 kit 不影响自建编号 |
| kit | `kit eras list [家族]`、`kit eras give <家族> <时期>` | 管理员 | 列出家族或某一家族的时期。可用人物名或内置 kit 键查家族。领取支持 `default`、时期后缀或完整键 |
| kit | `kit new <名字> [ender]`、`kit update <kit>` | 管理员 | 把身上的装备直接存成自建 kit，加 `ender` 连末影箱一起存；重名不覆盖。`update` 用身上的覆盖一套自建 kit 的背包，末影箱不动。自建 kit 在 `give` / `update` / `edit` / `ender` 里都能直接写名字（不分大小写，重名时要写编号） |
| kit | `kit new \| edit <kit> \| ender <kit>` | 管理员 | 新建 / 编辑背包 / 编辑末影箱；`<kit>` 同 `kit give`（类别 + 编号、内置 id，或旧全局编号带提示） |
| kit | `kit share <kit>`、`kit import <分享码>` | 管理员 | 仅自建。六位分享码，只在同一个服有效，指着原件。`import` 先开只读预览，点聊天栏「存成我的 Kit」才存；重名自动加编号 |
| kit | `kit import vexbot` | 管理员 | 把服务器目录 `vexbot_kits/*.json` 转成世界数据包 `vexbot_kits`，`/reload` 后出现；用不了的物品去掉，读不了的文件跳过并列名 |
| kit | `kit export <kit>` | 管理员 | 写到服务器目录 `playerecho_export/<名字>.json`，格式同数据包 `playerecho/kits`；单格设置写成 `modifiers`，绑定的随机方案不写 |
| kit | `kit rename 自建 <编号> <名字>`（`自建` 也可写 `custom` / `c`） | 管理员 | 改名（仅自建） |
| kit | `kit delete <kit>`、`kit icon <kit>` | 管理员 | 仅自建。`delete` 直接删，还有 Bot、编制或配置在用时不删；`icon` 用主手物品的种类当图标，空手恢复默认 |
| kit | `kit archive <leader\|troop\|freak\|person\|tier\|none> <kit>`、`kit archive faction <阵营> <kit>` | 管理员 | 仅自建。归档类别；阵营可以有多个，同一个再输一次取消 |
| kit | `kit plan <方案> <kit>` | 管理员 | 选随机方案：`none`、`light`、`count`（数量浮动）、`junk`（塞杂物）、`heavy`、`grunt`、自建方案的编号或名字（中文名加引号） |
| kit | `kit cell <格> chance\|count\|durability\|replace <值> <kit>`、`kit cell <格> enchant\|trim\|swap <on\|off> <kit>`、`kit cell <格> reset <kit>` | 管理员 | 单格设置，格 0–40 = 快捷栏 0–8、背包 9–35、头胸腿脚 36–39、副手 40。`chance 0.3`、`count 4-8`、`durability 0.5-1`、`replace "stone_sword=2,iron_sword=1"`；`default` 恢复这一项；值也收加引号的分布 JSON |
| unit | `unit <兵\|all> habit <路径> <值>` | 管理员 | 改某兵（all = 全部）抽完的习惯叶子；数值或类别 |
| unit | `unit <兵\|all> tier <技能或原子> <内部档值>` | 管理员 | 直接改一项技能的内部档值，等价于 `habit tier.<id> <值>`（每 tick 从习惯读，立即生效）；值 ∈ [0, 3]，3 最强 = 熟练度等级 1（等级 = 1 + (3 − 档值) × 2，`Proficiencies.levelOf`）。给玩家看的熟练度一律写等级 1–5（1 最强），见 `bot <Bot> tier` |
| unit | `unit <兵\|all> pref <偏好表> <候选> <权重>` | 管理员 | 改偏好表里一个候选的权重 |
| unit | `unit <兵> why` | 管理员 | 单兵诊断，见 §3 |
| config | `config list`、`config [<阵营>] <键>` | 管理员 | 列出全部设置键与值的写法 / 看一个键的写法。键小写为正式写法（`deploywave`、`squadterrain`），驼峰与存档键照收；TNT、凋零炮的键带前缀（`tnt.gates`、`cannon.count`） |
| config | `config carpetfall [<布尔>]` | 管理员 | 服务器设置 carpetFakeFall（默认关，按存档存）；不带参数报当前状态（AC-ENV-5..11） |
| config | `config explosion <drops\|tnt\|orbital\|cannon> [<布尔>]` | 管理员 | 全服。`drops` = 三种炮击炸掉的方块掉不掉落；`tnt`、`orbital`、`cannon` = TNT 矿车、TNT 轨道炮、凋零轨道炮破不破坏地形。不带值报当前状态 |
| config | `config bossblocks <place\|dig> [<布尔>]` | 管理员 | 全服。Boss 战里 Bot 能不能放方块、挖方块。不带值报当前状态 |
| config | `config unitcap [n]` | 管理员 | NULL 在场上限，1–700，默认 700（作者 11-06 夜由 100 改 700），按存档存；不带参数报当前值，见 §4 |
| config | `config difficulty [recruit\|veteran\|elite\|ace\|perfect\|hacker]` | 管理员 | 难度预设 新兵 / 老兵 / 精锐 / 王牌 / 完全体 / 黑客（recruit … hacker，由弱到强；黑客 = 全员 T0，固定等级的也算；改等级金字塔，完全体另让原子取最高档；只影响基础等级按分布抽的熟练度预设，固定等级的不受影响；之后生成的兵生效，按存档存，默认老兵 = 原来的金字塔；显示名 generation_1206 G4.3）；不带参数打印各预设的等级分布，见 §8 |
| config | `config mspt [<布尔>]`、`config mspt <高线> <低线> <秒>` | 管理员 | MSPT 保护：平均每 tick 用时 ≥ 高线持续 N 秒暂停新生成（已待命的照常出兵，11-07），≤ 低线持续 N 秒恢复（默认关（作者 11-18；之前默认开），45 / 35 ms、5 秒，按存档存）；不带参数报状态，见 §8 |
| config | `config repertoire [canon\|full]` | 管理员 | Bot 打法范围（不带参数报当前；选项见 repertoires.json） |
| config | `config slot save <1-3> [名字] \| load <1-3> \| list` | 管理员 | 打击设置存档槽（每名玩家 3 个，存打击设置 + 阵型 + 难度），见 §8 |
| give | `/playerecho give orbital stab`、`give orbital nuke`、`give orbital wolf [狼数 1–120]` | 管理员 | 领一次性钓竿：Stab Shot / Nuke Shot、Wolf Cannon（默认 40 只），见 design/orbital_wolf_cannon_1124.md |
| skin | `skin export <皮肤>` | 管理员 | 打印 `{"format":1,"name":…,"signed":{…}}`，存成数据包 `data/<命名空间>/playerecho/skins/<名>.json` 即可用，服务器不必联网；皮肤写法同 `bot … spawn` 的 skin，另收数据包皮肤 `<命名空间>:<路径>`。PNG 皮肤（`library:<名字>`、数据包 `png` 行）要等服务器向 mineskin.org 签好才有签名，没签好时提示原因（design/skins_bundle.md「PNG 皮肤自动签名」）；点击结果复制 |
| demo | `/playerecho demo`、`demo restore` | 管理员 | 一键演示：先自动备份当前设置，以自己为中心开 1 座圆形门、生成 6 士兵 + 1 将军（难度新兵、不改地形）、生成好就出兵；`demo restore` 恢复演示前的设置，见 §8 |
| reload | `/playerecho reload` | 管理员 | 重新加载技能 / 风格 / 情境 / 势力数据，见 §5 |
| dev | `dev`（同 `dev panel`，11-18）、`dev panel`；`give devtool`（原 `dev tool`） | 管理员 | 开发者工具面板 / 领开发者工具物品（主手右键打开），见 §9（0.8.1） |
| dev | `dev spawn <soldier\|general\|commander\|slicee>`；全写 `dev spawn <原型> <数量 1–20> <current\|recruit\|veteran\|elite\|ace\|perfect\|hacker> <self\|crosshair> [选项…]`（选项同 `bot … spawn`，不收 at / tag：`player <Bot>`、`kit <套装>`、`style`、`proficiency`、`skin`、`tier <1–5>`、`team <队伍>`） | 管理员 | 快速生成 Bot（面板上的「快速生成」已去掉，只剩这条命令）：第三个参数是难度预设，只对这一批抽（不改全局难度；current = 按当前难度；只影响基础等级按分布抽的熟练度，默认四种原型在默认时期都是固定等级 1，不受它影响）；`tier` 另把基础等级钉死（1 最强）；`team` 编入计分板队伍；回显「生成 n / N 名 …（难度 …，kit …，队伍 …）」；见 §9 |
| dev | `dev spar player <Bot> [kit <套装>] [tier 0–5] [style <打法>] [proficiency <熟练度>] [skin <皮肤>] [wins 1–10]`（wins = 先赢几回合结束，默认 1，平局和超时不计分；其余选项写法同 `bot … spawn`，顺序随意，Tab 补全各选项的值；Bot 写 `preset:<id>` 或 `custom:<编号>`；kit 写法同 bot：MCTiers 短名 `mace\|smp\|nethop\|pot\|sword\|axe\|uhc`、`mctiers <类>`、`eras <家族> <时期>`、编号或 id；tier 1 最强；不收 at / tag / team；例 `dev spar player preset:null:soldier kit sword tier 1`）、`dev spar stop` | 管理员 | 陪练（PvP 评测台，开发清单）：面前 6 格生成所选 Bot（没写的 kit / 熟练度等级 / 打法等沿用这名 Bot 的设置；没写 tier 时用这名 Bot 熟练度里的基础等级：固定等级照用，按分布抽的才看当前难度），上线保护过后给你换成同一套 kit（清掉你原来的背包和装备，kit 带末影箱的连末影箱一起换；结束和 `stop` 都不恢复，只限生存 / 冒险模式），双方满血、饱食度/饱和度均 20，清旧效果并按 kit 药水给开局 buff，然后只锁定你开打；一方死亡、满 5 分钟、离线或双方不在同一维度时结束，同维度内不限制距离，聊天栏给简报（双方伤害、它的命中 / 暴击 / 连击 / 盾挡、珍珠 / 金苹果 / 药水 / 图腾次数与时刻），记录写 `run/bench/spar_*.json`；`stop` 中止。开打起自动记逐 tick 磁带（同名 `.csv`，近战跟踪记录），结束时停，不用先开 debug |
| dev | `dev debug \| stats \| seenbox [<布尔>]` | 管理员 | 不带布尔 = 切换，带了 = 设成那样。调试日志 / [dbg] 计数 / 准星按插值碰撞箱 三个开关。调试日志按存档存；逐 tick 重复的行（`[fall]`、`[gait-chase]`、`[nav]` state / gate、`[cmd]`）按「兵 × 标签」限频：要紧的字段变了就打，没变的最多每 5 / 40 / 100 / 100 tick 一行，行尾「(+k quiet)」= 中间压掉几行（单刻性能记录 §15 A） |
| dev | `dev diag [<布尔>]` | 管理员 | 重诊断开关（默认关、不存盘，`-Dplayerecho.debug=audit` 启动即开）：物理审计（`[audit]` 行与审计计数）、跟随起飞判断的逐决策全量（`liftTrace`）。11-12 起这两样不再跟着 `dev debug` 开（单刻性能记录 §15 A） |
| dev | `dev brain [reset\|lod [<布尔>]]` | 管理员 | brain 汇总 / 清零（含拟人统计）/ LOD 开关 |
| dev | `dev tape <文件名\|off>` | 管理员 | 录 tick 磁带（要先开 `dev debug`） |
| dev | `dev stateprof on\|off\|status` | 管理员 | 按士兵状态的耗时画像（状态采样记录）：平时不用开——有大脑的兵 ≥ 50 且交战 ≥ 10 连续 20 tick 自动开、条件连续 200 tick 不成立或停服时自动关；`on` 无视门槛立刻开（不再按门槛自动关），`off` 立刻收尾，`status` 报在记与否；每段收尾写 `run/bench/stateprof_<时间>.csv` 与同名 `.json`，聊天栏提示管理员。不要求 debug |
| dev | `dev human` | 管理员 | 拟人统计写日志，聊天栏一行总计 |
| dev | `dev mace list \| dismiss` | 管理员 | 列出 / 解散独立重锤手 |
| dev | `dev profile on\|off\|dump [标签]`、`dev ticktimes start\|mark <阶段>\|stop` | 管理员 | 性能剖析：大脑分项 / 每 tick 耗时，写日志与 CSV（tools/perf 跑测用） |
| dev | `dev plainnav <布尔>\|status`、`dev navcap <布尔>` | 管理员 | 直白寻路（关掉协调与省算力规则，docs/NAVIGATION.md）/ 寻路限时开关 |
| dev | `dev ab`、`dev ab set <一方> <开关>`、`dev ab off` | 管理员 | 自对战 A/B：只给一方打开具名开关 |
| dev | `dev pearlbind` | 管理员 | 主手钓竿绑定全部编队（珍珠投送跑测用） |
| dev | `dev endtrial <种子> [分钟]` | 管理员 | 末地测量（AC-END-9）：布置首领 + 16 名 Bot，逐 tick 写 CSV |
| dev | `dev lag <毫秒>` | 管理员 | 人为让服务器每 tick 卡这么久（手动测 MSPT 保护；0 关） |

单队独立地形权限（P-91）：`config squaddig <编队> <布尔|clear>`、`config squadplace <编队> <布尔|clear>`。编队写法沿用 `squadterrain`；各自只改一项，`clear` 回到旧的本队总设置或全军默认。`squadterrain` 仍同时设置两项，并清除该队两个单项覆盖。

## 2. 命令格式

使用 `/playerecho` 或 `/pecho`。军队操作写成 `army [阵营] <动词>`，编队操作用 `squad`，设置用 `config [阵营] <键> <值>`，开发者代行用 `dev as <阵营> …`。

LawFight 的地图修补只匹配原图指定坐标的命令方块原文，FlameFrags 突刺使用 `playerecho dev stab FlameFrags`。

## 3. `unit <兵> why`

只接受一个在场的兵名（NULL 或独立重锤手），`all` 报错。聊天栏回最多 6 行（另有锤兵跟随与输入守卫的诊断行），全部读现有状态，不加每 tick 开销：

1. 宿主（NULL 军衔 / 锤兵新路径 / legacy）、情境层本 tick 的分类（`Snapshot.situation`）。
2. 带位赢家：上一 tick 仲裁授予的第一捆（优先级最高）的技能 id 与 band——即"正在执行的技能"。
3. 上一 tick 仲裁授予的全部捆：`技能@BAND[通道…]`，以及本 tick 被拒的捆数。
4. 目标：快照里的当前目标（名字、距离、看不看得见、是否举盾）；没有目标写"无"。
5. 为什么是它：追猎目标（hunt）有效时写 hunt；否则读该兵 `TargetSelector` 的上一次获取来源（NEAREST / LEADER / CALLOUT）与距今 tick，和上一次换目标考虑（原因 STRUCK / HIT_BY / PERIODIC / CALLOUT / LEADER / XHAIR / CROWD、Δ、换没换）。
6. 快捷栏：主手变化次数、频闪次数（A → B → A 相隔 ≤ 4 tick）、每 1,000 tick 频闪、最多的四对（物品对 + 两次的申请技能）。

"为什么不打"的分解（本队 / 创造 / 没看见 / 找不到路 / 熟练度不允许这招）没做：这些判定散在各技能的门控里，没有统一记录；usability_study_1029 §5 第 6 条的完整版留在 TODO。

## 4. `config unitcap`

NULL 在场上限（生成时检查，含末地待命和正在上线的），按存档存进 `playerecho.json` 的 `unitCap`。范围 1–700：700 是代码里的硬上限（`UnitCap.MAX`，11-01 由 50 改 100，作者「顺手把 null 总上限改为 100」；11-06 夜改 700，作者选；旧存档里的 50 与 100 都视为当时拉满，读档按当前硬上限 `UnitCap.MAX` 算，其他手调值不变），只能往下调，用来在卡的存档上限兵（自动暂停见 §8 的 MSPT 保护）。独立重锤手自己的上限 12 不受它管。打击设置里的编制数量仍按 50 钳，生成时超出上限的部分照旧少生成并在反馈里写明。

## 5. `reload`

管理员执行 `/pecho reload` 可以在游戏里重新读取参数。把需要修改的文件放在 `<游戏目录>/config/playerecho/` 下，保留原来的相对路径。例如，调整进食参数用 `config/playerecho/skills/eat.json`。

| 文件 | 重载范围 |
|---|---|
| `defaults.json`、`factions/*.json`、`skills/*.json`、`situations.json` | 优先读取覆盖目录，没提供的文件沿用 JAR 内版本 |
| Kit、名字、皮肤 | 随 JAR 更新，不读取覆盖目录 |

重载成功后，全局参数立即生效。在场的 Bot 保留出生时抽到的习惯和据此生成的技能参数，新生成的 Bot 使用新配置。

聊天栏出现校验错误时，整次重载取消。按提示修正文件后再次执行指令即可。例如，`mace: missing followLift.engageRadius` 表示需要检查 `skills/mace.json` 里 `followLift` 下的 `engageRadius`。如果改动了阵营集合或情境标签表 `tags.rows` 的内容或顺序，需要重启服务器。

## 6. 按存档的数据文件

世界文件 `<存档>/playerecho.json` 的 schemaVersion 和共享配置、玩家文件的 format 均为字符串 `1.0.0`。文件缺失时新建。版本不符时报告错误，保留原文件。


## 7. 命名空间：改了什么、没改什么

规则（协调者）：只在不破坏存档时改命名空间；改了会让世界里已有数据失效的，保留旧名并写明原因。

| 名字 | 0.8.0 | 理由 |
|---|---|---|
| Fabric mod id、显示名、jar 名 | `playerecho`、PlayerEcho、`playerecho-<版本>.jar` | 作者定名。依赖本 mod id 的只有仓库里的 GameTest mod（同步改了）；mod id 不进存档 |
| 按存档文件 | `playerecho.json`（§6） | 仅接受首发格式 |
| 皮肤贴图 | `playerecho:entity/null` | 客户端资源，不进存档 |
| 方块标签 | `playerecho:safe_floor` | 标签不进存档；仓库里没有数据包往 `#fakesoldiers:safe_floor` 里加东西 |
| 翻译键 | `playerecho.*`（`assets/playerecho/lang/`） | 新加的；其余提示文字仍是写死的中文 |
| 日志名 | `playerecho` | 只影响日志行前缀；仓库脚本不按日志名过滤 |
| Totem of NULL 的自定义数据键 | 不改（`null_totem`） | 信物编号，由军队登记表校验 |
| 队伍 `sr_army`、命令标签 `sr.mace` / `ns.deploy`、计分 `sr` | 不改 | 在存档的记分板与实体上；数据包士兵也读这些名字 |
| kit 内置 id（`null:*`、`char:*`、`law:*` 等） | 不改 | 是 `playerecho.json` 里 `kitOverrides` 的键，改了会丢作者改过的 kit；10-31 起也是 `kit give <id>` 的写法 |
| Java 包 `io.github.noncontextual.playerecho`、类名、mixin 配置文件名、`fakesoldiers$` mixin 前缀、`-Dfakesoldiers.critFixCompat`、类路径数据目录 `/fakesoldiers/` | 不改 | 内部名，玩家看不到；按协调者"内部名照旧" |
| GameTest mod id `fakesoldiers-gametest` 与其测试环境 / 结构 id | 不改 | 只在开发时加载、从不发布；221 个测试环境与 `-PgametestFilter` 用法都用这个前缀 |
| 独立数据包 `资源包构建工具`（`fake-soldiers.zip`、`soldier:*` 函数） | 不改 | 是另一个产品（不需要本 mod 的纯数据包士兵），不属于这次改名 |

## 8. 易用性包（0.8.0 part 9）

设计稿 `界面分包设计`，验收 `验收记录` §16c（AC-UX-*）。

- **难度预设**（面板与回显写 新兵 / 老兵 / 精锐 / 王牌 / 完全体 / 黑客，由弱到强；不用数字，数字等级留给熟练度，那边 1 最强）：新兵 recruit（等级 1 / 3 / 5 = 0 / 15 / 85 %，等级 2、4 按相邻两级插值）、老兵 veteran（10 / 35 / 55，默认，= 原来的金字塔）、精锐 elite（25 / 50 / 25）、王牌 ace（70 / 30 / 0）、完全体 perfect（100 / 0 / 0，底子全是等级 1，且每个原子取允许的最高档、不往下抖，`TierChain`）、黑客 hacker（全员 T0，测试中；固定等级的熟练度也算，只有单独指定了等级的 Bot 不算）；任何预设都不出比等级 5 更弱的兵。作用于所有带金字塔的档案（士兵、下高处、锤兵原型），按"预设 / 老兵"的比值平移各档权重，原型之间的强弱关系保留（例：锤兵原型在精锐下等级 1 / 3 / 5 = 38 / 49 / 12 %）。只有一个档的表（锤兵战斗原子 {3: 1}）不受影响。只影响之后生成的兵，且只影响基础等级按分布抽的熟练度预设；没写 base 或写死等级的预设（内置预设多数是这种）不受难度影响，百分比是这类分布的基准。面板：开发者工具第 1 行第 1 格，点击打开难度子面板：六个预设各一格（左键设为这个难度，悬停写之后生成的 Bot 里弱、中等、强各占多少，即等级 5、3、1）。
- **MSPT 保护**：读 `MinecraftServer.getAverageNanosPerTick()`（最近 100 tick 平均），每秒一次；超线后暂停的只是出兵波次（本次行动的开门 / 出兵不推进、`army stage` 拒绝），门不拆、已在场的兵不清、AI 照常；与手动暂停（`army pause`）互不覆盖。进入 / 退出各发一条聊天 + 动作栏，打击面板状态格同步显示。
- **存档槽**：`config slot save|load|list`（面板入口已去掉，只剩命令）。载入时锁定的玩家不在线，目标改为自己并提示。
- **一键演示**：`demo`（面板入口已去掉，只剩命令）。余量不足 7 名、MSPT 保护在暂停或门已开着时拒绝且不改设置。
- **按钮说明**：首领面板、开发者工具与它们的子面板的每个按钮：名字只写控件名；说明第一行 = 当前值 / 默认值，中间是按钮自己的说明，最后一行 = 点击说明；不写命令（0.8.2 作者 10-30「要看命令的自己去 help 看」，命令见 `/pecho help` 与本文件）。一张面板一张表：`PanelSpec.LEADER` / `PanelSpec.DEV`，缺项单元测试失败；同一信息只出现一处（AC-UX-2.4）。


## 9. 首领面板与开发者工具（0.8.1）

设计稿 `首领与开发工具权限`（含每个控件的去向表），验收 `验收记录` §16d（AC-DEV-*）。

- **NULL 首领面板**（主手持有效 Totem of NULL 右键）：各页的确认操作和去向见本文第 10 节，通用规则（点法、什么进页、确认格、标题、行数、去向）见 `design/panel_rules.md`；面板最后一步发的命令同上表（`stance` / `target` / `order` / `ceremony posture` / `ceremony action` 等）。编队、换队、命令选队共用队伍列表（未编队池 → 模板队 → 普通队），编队主界面末尾可新建队伍，点开一队后点头像换队，见 `编队菜单设计`；难度在开发者工具；存档槽、演示只剩命令（`config slot`、`demo`）。
- **持信物左键**（`首领命令设计` §5）：平时只向上一组编队（默认名下全部）下攻击：左键敌方活体 = 攻击（这一下不造成伤害，目标发光 3 秒）；左键本军的兵 = 动作栏简报；左键方块、空处或潜行左键 = 仅提示打开首领面板，不改变命令。面板移动命令选「驻扎」「自由活动」「巡逻」、选编队后「下一步：在世界中点目的地 / 画路线」进入选点状态，左键为该指令取点，潜行左键取消这次选点（巡逻完成与取消见设计 §5.1）。相邻包 ≤ 4 tick 算同一次按下；右键之后 1 tick 内的挥手不算左键。图腾作废时左键照常攻击。
- **开发者工具**（管理员；`dev`、`dev panel` 或物品「PlayerEcho 开发者工具」主手右键，`give devtool` 领）：布局以 `DevSwitchOnlyTest.compactDevLayoutContainsTheAuthorizedControls` 为准。第 1 行 难度（子面板）、打法、Spoke 滞留图腾、地图假人摔伤、Boss 战 Bot 方块破坏（子面板：放置、挖掘，默认都开）、领取 dev 图腾，行末鸣谢；第 2 行 光效、死亡音效、爆炸破坏（子面板：掉落物、TNT 矿车、TNT 轨道炮、凋零轨道炮；破坏地形默认开、掉落物默认关，作者 12-12）；第 3 行 计分板队伍（只读）、队内伤害；第 4 行 道具说明、进入世界提示、简化 Bot 进服提示；第 5 行 MSPT 保护、调试、配置（存档共享／存档隔离，默认共享，作者 11-18）、迁移旧版配置（打开世界时已自动迁移，这里是手动再跑）、恢复默认（子页：列出本人改过的召唤编制、兵种替换、内置 Kit、出兵设置，逐项或整类恢复，点两次确认，先备份；自建的不动）。每格悬停的「默认值为」读代码里的默认（`PanelSpec.DEV`）。快速生成、分配队伍、存档槽、演示、NULL 上限已从面板去掉（`StrikePanel.Control` 旧控件注释），快速生成只剩 `dev spawn`。

## 10. 面板操作与确认

选项页点选后进入下一步。多选子页点「确定（返回）」会把选择写入上一级草稿。下表最后一列说明何时实际执行命令。

<!-- 下表由 PanelFlowTest 从 PanelFlow.FLOWS 生成，改流程改 PanelFlow，别手改 -->
| 流程 | 页（依次） | 每页的确认格 | 去哪 | 应用了什么 |
|---|---|---|---|---|
| 生成（主面板左键） | 主面板 | 没有（点格子本身就执行） | 主面板 | 按已保存的数量生成 |
| 生成 | 生成页 | 「生成 N 名」 | 主面板 | 按本次草稿生成 |
| 出兵（地狱门） | 主面板 | 没有（点格子本身就执行） | 主面板 | 按上次确认的地狱门出兵范围出兵 |
| 出兵（隐身） | 主面板 | 没有（点格子本身就执行） | 主面板 | 不出兵；提示主手右键想象号角或右键改地狱门 |
| 出兵（珍珠） | 主面板 | 没有（点格子本身就执行） | 主面板 | 不出兵；提示投送竿右键方块或右键改地狱门 |
| 出兵参数 | 出兵页 | 「保存」 | 主面板 | 只保存方式、节奏和目标，不出兵 |
| 出兵范围 | 出兵页 → 选编队页 | （点选项 = 下一步） → 「保存出兵范围」 | 出兵页 | 单独保存地狱门出兵的范围，不出兵；珍珠 / 隐身方式该格灰掉（范围 = 竿 / 号角绑定的编队） |
| 绑定珍珠竿 | 出兵页 → 选竿页 → 选编队页 | （点选项 = 下一步） → （点选项 = 下一步） → 「绑定」 | 主面板 | 保存竿与范围，不投送；原竿右键投送仍可用 |
| 分配号角投送 | 出兵页 → 选编队页 | （点选项 = 下一步） → 「分配 N 名」 | 主面板 | 只把所选编队的待命 Bot 分配给号角，不投送；主手右键想象号角投送。出兵失败不撤分配；手动解绑走「解除分配」，解除后号角恢复召来 |
| 隐身投送目标 | 隐身投送目标页 → 投送玩家页 | 没有（点了就记） → 没有（点了就记） | 出兵页 | 只记草稿 |
| 回收装备 | 回收装备页 | 「回收」 | 主面板 | 回收 |
| 解除分配 | 解除分配页 | 「解除」 | 主面板 | 解除 |
| 送回待命区 | 选编队页 | 「送回待命区：N 名」 | 主面板 | 已出兵 Bot 回待命区并恢复 Kit 与状态 |
| 遣散 | 选编队页 | 「遣散 N 名」 | 主面板 | 遣散 |
| 地狱门 | 地狱门页 | 「保存」 | 主面板 | 只保存门参数 |
| 地狱门批次 | 地狱门页 | 没有（点格子本身就执行） | 地狱门页 | 这一批门关着 = 按已保存参数开门，开着 = 关门 |
| 地狱门子属性 | 形状页 → 放置页 → 开门中心页 → 开门玩家页 | 没有（点了就记） → 没有（点了就记） → 没有（点了就记） → 没有（点了就记） | 地狱门页 | 只记草稿 |
| 凋零轨道炮（主面板左键） | 主面板 | 没有（点格子本身就执行） | 主面板 | 按已保存参数开炮 |
| 凋零轨道炮 | 凋零轨道炮页 | 「开炮」 | 主面板 | 保存当前草稿并开炮 |
| 凋零轨道炮子属性 | 图样页 → 打击中心页 → 打击玩家页 | 没有（点了就记） → 没有（点了就记） → 没有（点了就记） | 凋零轨道炮页 | 只记草稿 |
| TNT 矿车轰炸（主面板左键） | 主面板 | 没有（点格子本身就执行） | 主面板 | 按已保存参数和门批次轰炸；没有够高的门只提示 |
| TNT 矿车轰炸 | TNT 矿车轰炸页 | 「开始轰炸」 | 主面板 | 保存当前草稿并开始轰炸 |
| TNT 矿车轰炸（轰炸中） | 主面板 | 没有（点格子本身就执行） | 主面板 | 停止轰炸 |
| 生物轨道炮 | 选竿页 → 竿设置页 | （点选项 = 下一步） → 「写入」 | 主面板 | 草稿写回竿（手上左键进的：关界面） |
| 生物轨道炮子属性 | 物种与数量页 → 药水效果页 → 单个效果页 | 「确定（返回）」 → 「确定（返回）」 → 「确定（返回）」 | 药水效果页 | 只记草稿 |
| 交战姿态 · 主动 / 被动 / 停火 | 交战姿态页 → 选编队页 | （点选项 = 下一步） → 「应用到编队」 | 主面板 | 交战姿态（一个流程只做一件事） |
| 交战姿态 · 首要目标 | 交战姿态页 → 首要目标页 → 选编队页 | （点选项 = 下一步） → 「下一步：选编队」 → 「应用到编队」 | 主面板 | 首要目标 |
| 移动命令 · 区域（半径 0） | 主面板 → 区域半径页 → 选编队页 | （点选项 = 下一步） → （点选项 = 下一步） → 「应用到编队」 | 主面板 | 站在原地不动 |
| 移动命令 · 区域 | 主面板 → 区域半径页 → 选编队页 | （点选项 = 下一步） → （点选项 = 下一步） → 「下一步：在世界中点目的地」 | 世界 | 守住选中的地点 |
| 移动命令 · 跟随 | 主面板 → 跟谁页 → 跟随某编队页 / 跟随某玩家页 → 选编队页 | （点选项 = 下一步） → （点选项 = 下一步） → （点选项 = 下一步） → 「应用到编队」 | 主面板 | 跟随（首领 / 编队 / 玩家） |
| 移动命令 · 跟随半径 | 跟随半径页 | 没有（点了就记） | 跟谁页 | 只记草稿 |
| 移动命令 · 巡逻 | 主面板 → 巡逻半径页 → 选编队页 | （点选项 = 下一步） → （点选项 = 下一步） → 「下一步：在世界中画路线」 | 世界 | 巡逻 |
| 仪态 | 仪态页 → 选编队页 | 「下一步：选编队」 → 「应用到编队」 | 主面板 | 改过的仪态子属性一起 |
| 仪态子属性 | 仪态子属性页 → 朝某玩家页 | 没有（点了就记） → 没有（点了就记） | 仪态页 | 只记草稿 |
| 预设 | 预设页 → 选编队页 | （点选项 = 下一步） → 「应用到编队」 | 主面板 | 所选预设（隐身行军 / 恢复战备）的装备和动作 |
| 即时指令 | 即时指令页 → 选编队页 | （点选项 = 下一步） → 「执行」 | 主面板 | 喷隐身 |
| 滞留图腾 | 主面板 → 选编队页 | （点选项 = 下一步） → 「开启滞留图腾 / 关闭滞留图腾」 | 主面板 | 只改所选编队的技能开关，仅 NULL 生效 |
| 本队命令 | 队伍成员页 → 本队命令页 → 交战姿态 / 地形破坏 / 预设页 → 本队确认页 | （点选项 = 下一步） → （点选项 = 下一步） → （点选项 = 下一步） → 「应用到编队」 | 队伍成员页 | 仅对打开的编队应用所选动作，不改变主面板记住的范围 |
| 搭路方块 | 选方块页 → 选编队页 | （点选项 = 下一步） → 「应用到编队」 | 主面板 | 这些编队的方块（全选 = 全军含未编队池） |
| 地形破坏 | 地形破坏选择页 → 选编队页 | 「下一步：选编队」 → 「应用到编队」 | 主面板 | 这些编队允许 / 不允许（全选 = 全军含未编队池，也改默认） |
| 领 kit | 装备列表 | 没有（点格子本身就执行） | 装备列表 | 清背包换 kit；首领 kit 连同本阵营信物一起领（自己已带着、别人在线带着、会解散有 Bot 的军队时只换装备） |
| 编辑 kit | kit 编辑 | 「保存」 | 装备列表 | 命令打开的编辑器保存后回装备列表。由时期页打开时，右键编辑背包，Shift + 右键编辑末影箱，保存后回原时期页 |
| 领 NULL 信物 | 特殊物品 | 没有（点格子本身就执行） | 特殊物品 | 领信物 |
<!-- /PanelFlow.FLOWS -->
