# 皮肤预下载包（作者 11-06 夜）

作者原话：「把模组要用到的皮肤全都下载好，然后在 panel 和 bot 皮肤里直接采用」。调研与逐处分析见 `皮肤配置说明`（§3 设计、§4 名单）；验收见 AC.md `AC-SKIN-BUNDLE-1`。

## 包了什么

- `src/main/resources/fakesoldiers/skins.json`：`skins` = 名字 → `{uuid, value, signature, textureHash}`（原账号 UUID、Mojang 签名的 textures 属性、贴图 hash）；`missing` = 查不到正版账号或账号没有皮肤的名字；`capturedAt` = 抓取日期。
- `src/main/resources/assets/playerecho/textures/skins/<textureHash>.png`：每个 hash 一张原图（64×64 或 64×32，未经处理）。
- 名单不手抄，由工具从数据推导：`presets.json` 人物 Bot 的固定昵称（去掉用 NULL 黑皮的 `_________`；12-17 前取 `StrikeJob.SLICEE`）、`faction_kits.json` 各 kit 的 `head`、`lawfight_characters.json` 的键、`name_rules.json` 的全部名字池（只有 Wraith，下节；12-16 作者：Wraith 在原剧里就是普通玩家，穿名字对应的正版账号皮，预设皮肤写 `preset:account` = 按这名兵自己的名字取包里的账号皮）。
- 不包：NULL 黑皮（`NullIds` 常量，自制）、`Mace_N` / `Soldier_n` / 真人玩家（调研表 C）。

路径按 AC-NAME-10 放 `playerecho` 资源命名空间；数据文件与其他内置数据同在 `fakesoldiers/` 目录（不是数据包命名空间）。

## 怎么用

| 位置 | 行为 |
|---|---|
| 服务端 `SkinBundle` | 启动时读一次（`PlayerEcho.onInitialize` 打 `[skins]` 日志），不可变，主线程与 Download 线程共用。读不到或格式坏 = 空包，一切照旧（退回下一行的旧路径）。包本身不联网；联网的只有 `preset:account` 而名字不在包里的 Bot（下节「运行时查」）。 |
| `NullIds.personProfile`（`CarpetProfileMixin` 在每个 Carpet 假人构造时调用） | `_________` 照旧换 NULL 黑皮；其他名字在包里、档案没有 textures（离线 v3 UUID 的 `_slicee` 等）→ 挂包里的签名属性，UUID 不变。NULL / WRTH 前缀与已有 textures 的档案（在线模式真号）不动。 |
| `Kits.head` → `Kits.headProfile` | 名字在包里 → `ProfileComponent.ofStatic(离线 UUID, 名字, 包内属性)`，客户端不再按名字查档案（也就不会命中同名在场兵的无皮档案，调研 §2.3）；不在包里 → 原来的 `ofDynamic(name)`。 |
| 装 mod 客户端 `PlayerSkinProviderMixin`（`PlayerSkinProvider.fetchSkinTextures(GameProfile)` 头部） | 先查本地覆盖（下节）：档案名字在 `overrides` 里 → 不看 textures，直接出覆盖 PNG。否则 textures 的 hash 在包里且 jar 里有 PNG → 把 jar 内文件交给原版 `PlayerSkinTextureDownloader.downloadAndRegisterTexture` 的本地文件分支（与下载来的皮同一套 remap：64×32 转换、去 alpha），返回 `secure = true` 的 `SkinTextures`。不下载、不验签、不需要 Mojang 公钥；实体、tab 列表、头颅都经这里。不在包里 → 原版。 |
| 原版客户端 | 拿到同样的签名属性：省掉名字→档案查询，PNG 仍要从 textures.minecraft.net 下载、实体仍要验签（调研 §3.3，不装 mod 绕不开）。有覆盖且覆盖带 `signed` 时拿到的是覆盖的 MineSkin 签名（下节）。 |

## 本地覆盖（作者 11-07）

作者原话背景：`_slicee` 显示成马里奥，因为包里是真号「现在」的签名皮；作者给了剧情时期的皮，当时（11-07）选择只在装了 mod 的客户端显示、不走 MineSkin。**12-17 作者改口授权 MineSkin 签名**：覆盖图签好后原版客户端也看到覆盖皮（见「覆盖的签名」）。

- 唯一来源：`tools/skins/overrides/<名字>.png`（64×64 或 64×32）。`fetch_skins.py` 每次运行（含联网全量）都离线重建覆盖：原样复制成 `textures/skins/<文件 sha256>.png`，`skins.json` 写 `overrides` = 名字 → `{texture, model}`。「生成的、不要手改」规则不变；删 PNG 那一步保留被 `skins` 或 `overrides` 引用的文件。只刷覆盖、不联网：`python -I 皮肤导入工具 --overrides-only`（保留 `skins` / `missing` / `capturedAt` 原样）。
- 模型（classic / slim）**看 PNG 自己的手臂**：64×64 图里宽臂（4 px）有、细臂（3 px）没有的四条（右臂顶底 (50,16,2,4)、背 (54,20,2,12)，左臂 (42,48,2,4)、(46,52,2,12)）全透明 → slim，否则 classic；64×32 旧格式没有细臂 → classic。不沿用签名档案的 model（两张图可以不同；11-07 的 `_slicee` 覆盖图测出 slim，与真号签名皮同为 slim）。
- 生效只在装 mod 客户端的 `PlayerSkinProviderMixin`：按档案名字（不分大小写）命中，身体、tab 列表、面板头都经这里；注册为 `playerecho:skins/override/<sha256>`，`secure = true`。名字级生效意味着同服真号 `_slicee` 本人上线，装 mod 的客户端也看到覆盖皮。
- 服务端：覆盖带 `signed` 时，身体与面板头挂覆盖的签名（`SkinBundle.textures(名字, 时期)`：先 `名字@时期`，再 `名字`，都没有签名才用真号签名属性）；见下节。
- 通用：以后的覆盖放进同一目录即可，不要求名字在 `skins` 里。

## 兵种的正版账号皮（作者 12-17 定案）

皮肤写 `preset:account` 的 Bot 穿同名正版账号的皮。名字在 `skins.json` 里（内置名字池、人物）用包里预下载的皮；不在包里的名字开服时向 Mojang 查（运行时查）。

**Wraith**：三种 Wraith Bot 用名字池 `troop:null_wraith.made` 起名（152 个 12-17 用 `api.mojang.com` 批量查询核过存在的账号，大小写取 Mojang 返回的写法；名字由本模组选取，`source` = `made`，面板标「自制」）。`fetch_skins.py` 读这个池，皮进 `skins.json`。原剧 Wraith 名另有两条 canon 池（不是缺省）：`troop:null_wraith.canon_pre_null` = Spoke 之前的 Cytharam、Flbthp；`troop:null_wraith.canon_spoke` = 其余 26 个。池里的名字都已在场时改用 `smp` 起名，按下面的运行时查。

**阵营兵种**（作者 12-17，取代同日的阵营名字池）：LAW、Nether Kingdom、Cindercrest、黑手党的 12 个兵种 Bot 用 `smp` 生成器起名（`preset:smp`，规律不变），皮肤 `preset:account`。包里不带它们的皮，全部运行时查。

**运行时查**（`world/AccountSkins`）：

| 步骤 | 行为 |
|---|---|
| 何时 | 生成时名字定下（`Players.born`）就排进查询，立即返回，不占服务器线程 |
| 接口 | 名字 → UUID：`POST https://api.mojang.com/profiles/minecraft`，一次至多 10 个；UUID → 带签名 textures：`sessionserver.mojang.com/session/minecraft/profile/<uuid>?unsigned=false`。一条后台线程依次发 |
| 上线 | 上线队列等这名 Bot 的结果至多 3 秒（`MAX_WAIT_MS`），期间先放别人上线；结果到了就挂上签名皮，等满还没到就按原版默认皮上线 |
| 原版默认皮 | 不是正版账号、账号没有自定义皮、断网、被限流、等满 3 秒：档案不带 `textures`，客户端按 Bot 的 UUID 从原版几种默认皮里挑 |
| 缓存 | 按名字（不分大小写）：有皮 6 小时，没账号 / 没自定义皮 1 小时，断网 5 分钟，被限流到退避结束；至多 4096 条 |
| 限流 | HTTP 429 后退避 30 秒，再 429 翻倍，至多 10 分钟；退避期间的新名字直接按原版默认皮 |
| 重生 | 一个名字第一次上线穿的结果（含原版默认皮）钉到停服：同名重生穿同一张，缓存过期也不重查 |
| 不查 | GameTest 服与单测（接口为空） |

- 真实账号的皮肤由 Mojang 发给客户端，jar 里不带这些图，「版权」一节的可选内容包不涉及它们。Wraith 池的预下载皮仍按真号条目处理。

## 覆盖的签名（作者 12-17）

作者 12-17 授权用 MineSkin（mineskin.org）给覆盖图签名，让原版客户端也看到覆盖皮。

- **来源**：覆盖目录 `tools/skins/overrides/` 里的签名表 `signed`（JSON），键 = 覆盖名（`名字` 或 `名字@时期`），值 = `{png, value, signature}`；`png` = 签名时那张 PNG 的 sha256。手工提交，不由脚本联网生成。
- **生成**：`fetch_skins.py` 重建覆盖时，`png` 仍等于文件 sha256、且签名里的 `metadata.model` 与 PNG 手臂判断一致，才写进 `skins.json` 的 `overrides.<名>.signed`；PNG 换了或模型对不上就丢掉并打印一行，覆盖退回「只在装 mod 客户端显示」。换图后的签名：在联网的服务器上把新图放进皮肤库、等自动签名，再用 `/pecho skin export library:<名>` 取出 `value` / `signature` 填回 `signed.json`。
- **运行时**：`SkinBundle.parse` 校验签名模型与 `model` 一致；`SkinBundle.textures(名字, 时期)` 是唯一的取法，`SkinCards.apply`（Bot 身体）与 `SkinBundle.headProfile(名字, 时期)`（面板头、列表头）都经它。装 mod 客户端仍按名字画本地覆盖 PNG，与签名无关。
- **现状**（12-17）：四张覆盖 `4Blaze`（classic）、`_slicee`、`LettuceK@cinder`、`LettuceK@law`（slim）都已签名。没有只按名字的 `LettuceK.png`，所以不带时期的 LettuceK 仍是真号签名皮。

## Wraith（作者 12-17）

- Wraith 池名按名字穿正版账号皮（预设 `skin` = `preset:account`）。**没有正版账号的池名**（原剧名字池里 `skins.json` `missing` 的 11 个，12-17 复查两个 Mojang 接口均 404）**用原版默认皮**：档案不带 `textures`、不带 `playerecho_skin` 标记，客户端按 UUID 从原版几种默认皮里挑；装 mod 的客户端也不画 `entity/wraith.png`。不用 Wraith 卡兜底。
- 皮肤表的 `wraith` 卡保留：命令和编辑器仍可明写 `skin wraith` / `preset:wraith`，`troops.null.ranks` 也指向它。12-17 起它带 MineSkin 签名（texture `ae237e64…`，classic），原版客户端看到同一张图；装 mod 的客户端照旧画 `entity/wraith.png`（`SkinCards.local` 按签名认出这张卡）。

## 按时期的覆盖（作者 11-17）

作者 11-17：「download 下有两个 skin 文件，对应 lettuceK 的 law 领袖时期和 Cindercrest 小队长时期」「生成时的皮肤也不同」。同一名人物不同时期用不同的皮，仍是本地覆盖（只在装了 mod 的客户端显示）。

- **文件命名**：`tools/skins/overrides/<名字>@<时期>.png`，时期 = 小写字母、数字、下划线（≤ 16）。`skins.json` 的 `overrides` 键写 `名字@时期`。只有名字的 `<名字>.png` 照旧，是这名人物的缺省覆盖。
  - `LettuceK@law.png` = LAW 领袖时期（作者给的 `50eef289d89ebd8a.png`，sha256 `08890738…`）
  - `LettuceK@cinder.png` = Cindercrest 小队长时期（`d3f67c9891086d91.png`，sha256 `678ad4ae…`）
- **时期从哪来**：皮肤表 `skin_cards.json` 的个体卡 `persons.LettuceK.eras`（generation_1206 G1.1；12-06 前在 `faction_kits.json` 的 `skinEra`）：`law:LettuceK` = `law`，`person:LettuceK` = `cinder`。`SkinCards.person(名字, kit)` 一处读，`Kits.skinEra(kitId)` 由它派生。
- **怎么传**：服务端在档案上加一条不带签名的属性 `playerecho_era`（`SkinBundle.ERA_PROPERTY`），值 = 时期；签名的 `textures` 不动。原版客户端只读 `textures`，这条属性被忽略（同 `BotNames` 的标记属性）。
  - 列表头像：`Kits.builtinIcon` 给有 `skinEra` 的 kit 的头加这条属性（`《阵营 kit》旧稿` §6.1）。
  - Bot 身体：`BotProfiles.dress` 在组档案时问 `NullArmy.pendingSkin(名字)` = 这名 Bot 登记生成时那张卡的皮肤（含时期标记，G1.1）。只有本模组登记过的生成（`spawnPerson` 等写 PENDING 的路径）才有；地图数据包自己 `/player LettuceK spawn` 的不带。
- **客户端**：`PlayerSkinProviderMixin` 先找 `名字@时期`，没有再找 `名字`，再没有走包里的签名皮 / 原版。
- **现状**：现有数据里没有以 LettuceK 为固定名的人物（`factions/*.json` 的 `persons` 不含他），所以实际游戏里暂时没有哪条入口会生成名叫 LettuceK 的 Bot；以后哪个阵营把他列为人物（kit 写 `law:LettuceK` 或 `char:LettuceK`）就自动带对应时期。GameTest `ac_skin_era` 用人物生成路径按两套 kit 各生成一次核对档案标记。LawFight 地图数据包生成的 LettuceK 不带标记，也没有只按名字的 `LettuceK.png`，装 mod 的客户端看到的是包里的签名皮。

## PNG 皮肤自动签名（作者 12-17）

皮肤库 PNG 与数据包 PNG 没有 Mojang 签名，原版客户端看不到。服务器在后台把它们传到 mineskin.org 签名，签好后的档案带签名，原版客户端也看到。代码 `world/SignedSkins`。

| 项 | 值 |
|---|---|
| 接口 | `POST https://api.mineskin.org/generate/upload`，multipart：`file`、`variant=classic\|slim`、`visibility=1`；slim 另在查询串写 `?model=slim&variant=slim`（12-17 实测只写表单字段会被忽略）；User-Agent `PlayerEcho` |
| 线程 | 一条后台线程，一次一张，两次上传间隔 ≥ 7 s（`SignedSkins.INTERVAL_MS`）；不在服务器主线程 |
| 缓存 | `config/playerecho/signed_skins.json` 的 `skins`：PNG 的 sha256 → `{value, signature}`。每张图只传一次；PNG 改了 = 新 sha256 = 重新签 |
| 开关 | 同一文件的 `autoSign`，默认 `true`；第一次开服时写出这个文件。`true` = 把没签名的 PNG 上传到 mineskin.org；`false` = 从不上传，已缓存的签名照用 |
| 失败 | 网络错误、非 200、返回的模型与 PNG 手臂不一致：写一行警告，这张图本次运行不再重试，下次开服再试 |
| 什么时候签 | 开服时皮肤库里所有合格 PNG；数据包加载成功后所有 `png` 皮肤行；Bot 穿上某张没签的 PNG 时 |

- **签好之前**：档案只带 `playerecho_skin` 标记（装 mod 的客户端画 PNG），原版客户端看到默认皮。已上线的 Bot 不会因签好而换皮，下次生成才带签名。
- **签好之后**：`SkinCards.textures(look)` 给 `textures`，标记照留，装 mod 的客户端仍画本地 PNG。
- **数据包 PNG**：`skins/<名>.json` 写 `png`（同命名空间下的路径）代替 `signed`，见协议说明（protocols_1217）§8。装 mod 的客户端画它需要同一份文件：服务器把图复制到 `config/playerecho/pack_skins/<sha256>.png`，标记写 `png:<sha256>`；单人游戏与局域网主机读得到，专用服的客户端读不到，签好前看到默认皮。
- **导出**：`/pecho skin export <皮肤>` 打印 `{"format":1,"name":…,"signed":{value, signature}}`，存成数据包 `skins/<名>.json` 后，不联网的服务器也不用再签。没签好时提示原因。
- **单元测试不联网**：上传接口 `SignedSkins.Uploader` 由测试换成假的。

## 皮肤库（config/playerecho/skins）

作者原话：「可以生成一个皮肤库文件夹，能自己放皮肤进去」。代码 `world/SkinLibrary`。

- **文件夹**：`config/playerecho/skins/`（`SkinLibrary.dir()`），开服（`Hooks.STARTED`）时没有就建，并写一份 `说明.txt`（已有不覆盖）。只读顶层文件。
- **两种文件**：`<名字>.json` = 签名皮肤 `{"value","signature"}`，照旧验签、在 Bot 编辑器「皮肤库」页选中后保存 Bot 时存进自建皮肤（`custom:<编号>`），文件名不作引用。`<名字>.png` = 皮肤图，文件名（去掉 `.png`）就是皮肤名，引用写 **`library:<名字>`**，不入表、直接写在 Bot 的 skin 字段里。名字只用 `[A-Za-z0-9_.-]`、不以 `.` 开头、≤ 64 字符。合格 = **`SkinLibrary.png` 一处判定**：普通文件（符号链接不跟随、一律不合格）、≤ 64 KB、PNG 签名 + 完整 IHDR 块头、宽高 64×64 或 64×32；命令、编辑器、补全与客户端都用它，不合格的在皮肤页灰显、不进补全、命令报「没有这个皮肤」。补全的目录列表按文件夹修改时间缓存（原地覆盖同名文件要等下次增删文件才刷新；命令与编辑器不走缓存）。
- **引用写法**：与 `preset:`（内置）、`custom:`（本人自建表）并列的第三个前缀，表示「服务器皮肤库里的文件」。命令 `skin library:<名字>`、Tab 补全（`SoloBots.skins()`）、编辑器皮肤页「本地」入口三处同一写法；解析只在 `SoloBots.skin`（文件不在 → 认不得）。存 Bot 时 `BotEntries.Bot` 的引用检查与 `PresetCatalog.known("skin")` 只查写法不查文件，文件后来删了 Bot 仍读得出，生成时退回默认皮肤（命令里直接写则报「没有这个皮肤」）。
- **怎么传**：没有签名，`SkinCards.apply` 给档案加不带签名的 `SkinCards.MARKER`（`playerecho_skin`）属性，值 = `library:<名字>`，不带 `textures`（与本地贴图卡同一条属性；`SkinCards.local` 不认这个值，`DefaultSkinHelperMixin` 不接手）。
- **客户端**：`PlayerSkinProviderMixin` 最先看这条属性，读**客户端自己的** `config/playerecho/skins/<名字>.png`，交给原版下载器的本地文件分支（同上：64×32 转换、去 alpha），`secure = true`；没有这个文件就往下走（包内皮 / 原版默认皮）。手臂粗细按上面「本地覆盖」同一张四条细臂空白表判断（`SkinLibrary.slim`，与 `fetch_skins.py` 的 `SLIM_EMPTY` 同表），读图用客户端的 `NativeImage`，在后台线程解码（大小已被 64 KB 上限卡住）。缓存键 = 名字 + 修改时间 + 字节数；同名换图时旧键的纹理交原版纹理管理器的 release 释放；加载失败不缓存，下次再试。换图后重新加载档案（如重进世界）生效。`DefaultSkinHelperMixin` 按 UUID 记的本地贴图在该 UUID 换成非本地贴图档案时清掉，不会回落到旧皮。
- **谁看得到**：单人游戏（服务器与客户端是同一个 config 目录）文件合格就能看到；客户端只按同名文件读，不核对内容是否与服务器那张相同；多人服里装了本模组、且自己的 config 里有同名同图的客户端画本地图。原版客户端在服务器签好这张图后看到它（上节），之前看到默认皮肤。服务器把 PNG 发给客户端不在本轮（没有网络通道），登记在 `开发清单`「新功能」。

## 刷新

在仓库根目录跑 `python -I 皮肤导入工具`（先 `--list` 看名单）。只用 Mojang 公开接口：`api.mojang.com/users/profiles/minecraft/<名>`（失败退 `api.minecraftservices.com`）→ `sessionserver.mojang.com/session/minecraft/profile/<uuid>?unsigned=false` → 属性里的 `textures.minecraft.net` 贴图。请求间隔 ≥ 1.2 s，429 等 60 s 重试一次、再 429 整次放弃不写文件；一遍跑完，校验 JSON 形状与 PNG 尺寸后才写，没人引用的旧 PNG 删掉。产物提交进仓库，看 diff 决定要不要。

快照语义：抓的是抓取当天账号的皮肤；本人后来换皮不跟着变，要跟就重跑。签名不看 timestamp，Mojang 不换属性签名密钥就一直有效（是否会换「未核」，换了重跑）。

## 版权

真号皮肤 PNG 打进 jar 等于再分发别人的皮肤图（签名属性只是指向 Mojang URL 的引用）。MineSkin 签名后覆盖图也存在 textures.minecraft.net 上（`visibility=1` 不在 MineSkin 公开列表里列出，但贴图地址对任何人可读）。私用可以；**公开发布前**，`skins.json` 的真号条目和 `textures/skins/` 必须一起挪进可选内容包（ROADMAP.md「地图里的建筑、角色皮肤……」、ENGINEERING.md E5）。自制皮（NULL、以后的 Wraith）留在主 jar。覆盖 PNG 是作者提供的文件、私用；它画的是真号 `_slicee` 的角色形象，公开发布前与真号条目同样处理（一起挪进可选内容包，或换成自制图）。

**外发包（11-25，网易移植）**：`./gradlew neteaseJar` 从发布 jar 去掉 `fakesoldiers/skins.json` 与 `assets/playerecho/textures/skins/**`（38 个真号签名皮 + 4 张覆盖图），产出 `build/libs/playerecho-<版本>-netease.jar`，任务末尾检查确实去净、`fabric.mod.json` 与 NULL 自制皮仍在；`neteaseJarLoadCheck` 对它跑一遍 JarLoadCheck。行为：`SkinBundle` 读不到 = 空包，面板头退回 `ofDynamic(name)`（客户端按名字向账号服务查，查不到显示默认皮），Bot 身体用档案自带皮肤，时期覆盖不生效。主 jar 不变，私用照旧。没做的：可选内容包的外部加载（放进 config 目录即生效）；`entity/wraith.png` 的来源未核，仍在外发包里；真号名字与 Unstable SMP 设定本身不属于皮肤文件，不在本任务里。

## Carpet 入服后的玩家列表模型层同步

头像按原版的模型部件和皮肤渲染。Carpet 假人初次进服后才写入实际模型部件；若模组管理的 Bot 在入服完成后确实由隐藏帽层变为显示，服务端用原版 UPDATE_HAT 通知已在线玩家，保留未变化的列表项及模型设置。
