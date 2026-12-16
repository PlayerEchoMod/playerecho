# 皮肤预下载包（作者 11-06 夜）

作者原话：「把模组要用到的皮肤全都下载好，然后在 panel 和 bot 皮肤里直接采用」。调研与逐处分析见 `皮肤配置说明`（§3 设计、§4 名单）；验收见 AC.md `AC-SKIN-BUNDLE-1`。

## 包了什么

- `src/main/resources/fakesoldiers/skins.json`：`skins` = 名字 → `{uuid, value, signature, textureHash}`（原账号 UUID、Mojang 签名的 textures 属性、贴图 hash）；`missing` = 查不到正版账号或账号没有皮肤的名字；`capturedAt` = 抓取日期。
- `src/main/resources/assets/playerecho/textures/skins/<textureHash>.png`：每个 hash 一张原图（64×64 或 64×32，未经处理）。
- 名单不手抄，由工具从数据推导：`StrikeJob.SLICEE`（人物表里不用 NULL 黑皮的固定名）、`faction_kits.json` 各 kit 的 `head`（去掉用 NULL 黑皮的 `_________`）、`lawfight_characters.json` 的键。调研表 A 的 33 个名字。 Wraith 名字池（`faction_kits.json` roles."null:wraith".names，12-16 作者：Wraith 在原剧里就是普通玩家，穿名字对应的正版账号皮；预设 `null:wraith` 的皮肤写 `preset:account` = 按这名兵自己的名字取包里的账号皮）也进名单。
- 不包：NULL 黑皮（`NullIds` 常量，自制）、`Mace_N` / `Soldier_n` / 真人玩家（调研表 C）。

路径按 AC-NAME-10 放 `playerecho` 资源命名空间；数据文件与其他内置数据同在 `fakesoldiers/` 目录（不是数据包命名空间）。

## 怎么用

| 位置 | 行为 |
|---|---|
| 服务端 `SkinBundle` | 启动时读一次（`PlayerEcho.onInitialize` 打 `[skins]` 日志），不可变，主线程与 Download 线程共用。读不到或格式坏 = 空包，一切照旧（退回下一行的旧路径）。运行时代码不联网。 |
| `NullIds.personProfile`（`CarpetProfileMixin` 在每个 Carpet 假人构造时调用） | `_________` 照旧换 NULL 黑皮；其他名字在包里、档案没有 textures（离线 v3 UUID 的 `_slicee` 等）→ 挂包里的签名属性，UUID 不变。NULL / WRTH 前缀与已有 textures 的档案（在线模式真号）不动。 |
| `Kits.head` → `Kits.headProfile` | 名字在包里 → `ProfileComponent.ofStatic(离线 UUID, 名字, 包内属性)`，客户端不再按名字查档案（也就不会命中同名在场兵的无皮档案，调研 §2.3）；不在包里 → 原来的 `ofDynamic(name)`。 |
| 装 mod 客户端 `PlayerSkinProviderMixin`（`PlayerSkinProvider.fetchSkinTextures(GameProfile)` 头部） | 先查本地覆盖（下节）：档案名字在 `overrides` 里 → 不看 textures，直接出覆盖 PNG。否则 textures 的 hash 在包里且 jar 里有 PNG → 把 jar 内文件交给原版 `PlayerSkinTextureDownloader.downloadAndRegisterTexture` 的本地文件分支（与下载来的皮同一套 remap：64×32 转换、去 alpha），返回 `secure = true` 的 `SkinTextures`。不下载、不验签、不需要 Mojang 公钥；实体、tab 列表、头颅都经这里。不在包里 → 原版。 |
| 原版客户端 | 拿到同样的签名属性：省掉名字→档案查询，PNG 仍要从 textures.minecraft.net 下载、实体仍要验签（调研 §3.3，不装 mod 绕不开）。 |

## 本地覆盖（作者 11-07）

作者原话背景：`_slicee` 显示成马里奥，因为包里是真号「现在」的签名皮；作者给了剧情时期的皮，选择**只在装了 mod 的客户端显示**（不走 MineSkin 签名，原版客户端照旧看真号签名皮）。

- 唯一来源：`tools/skins/overrides/<名字>.png`（64×64 或 64×32）。`fetch_skins.py` 每次运行（含联网全量）都离线重建覆盖：原样复制成 `textures/skins/<文件 sha256>.png`，`skins.json` 写 `overrides` = 名字 → `{texture, model}`。「生成的、不要手改」规则不变；删 PNG 那一步保留被 `skins` 或 `overrides` 引用的文件。只刷覆盖、不联网：`python -I 皮肤导入工具 --overrides-only`（保留 `skins` / `missing` / `capturedAt` 原样）。
- 模型（classic / slim）**看 PNG 自己的手臂**：64×64 图里宽臂（4 px）有、细臂（3 px）没有的四条（右臂顶底 (50,16,2,4)、背 (54,20,2,12)，左臂 (42,48,2,4)、(46,52,2,12)）全透明 → slim，否则 classic；64×32 旧格式没有细臂 → classic。不沿用签名档案的 model（两张图可以不同；11-07 的 `_slicee` 覆盖图测出 slim，与真号签名皮同为 slim）。
- 生效只在装 mod 客户端的 `PlayerSkinProviderMixin`：按档案名字（不分大小写）命中，身体、tab 列表、面板头都经这里；注册为 `playerecho:skins/override/<sha256>`，`secure = true`。名字级生效意味着同服真号 `_slicee` 本人上线，装 mod 的客户端也看到覆盖皮。
- 服务端不变：身体与面板头仍挂真号签名属性（`NullIds.personProfile` / `Kits.headProfile` 不读 `overrides`），原版客户端不受影响。
- 通用：Wraith 等以后放进同一目录即可，不要求名字在 `skins` 里。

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

## 刷新

在仓库根目录跑 `python -I 皮肤导入工具`（先 `--list` 看名单）。只用 Mojang 公开接口：`api.mojang.com/users/profiles/minecraft/<名>`（失败退 `api.minecraftservices.com`）→ `sessionserver.mojang.com/session/minecraft/profile/<uuid>?unsigned=false` → 属性里的 `textures.minecraft.net` 贴图。请求间隔 ≥ 1.2 s，429 等 60 s 重试一次、再 429 整次放弃不写文件；一遍跑完，校验 JSON 形状与 PNG 尺寸后才写，没人引用的旧 PNG 删掉。产物提交进仓库，看 diff 决定要不要。

快照语义：抓的是抓取当天账号的皮肤；本人后来换皮不跟着变，要跟就重跑。签名不看 timestamp，Mojang 不换属性签名密钥就一直有效（是否会换「未核」，换了重跑）。

## 版权

真号皮肤 PNG 打进 jar 等于再分发别人的皮肤图（签名属性只是指向 Mojang URL 的引用）。私用可以；**公开发布前**，`skins.json` 的真号条目和 `textures/skins/` 必须一起挪进可选内容包（ROADMAP.md「地图里的建筑、角色皮肤……」、ENGINEERING.md E5）。自制皮（NULL、以后的 Wraith）留在主 jar。覆盖 PNG 是作者提供的文件、私用；它画的是真号 `_slicee` 的角色形象，公开发布前与真号条目同样处理（一起挪进可选内容包，或换成自制图）。

**外发包（11-25，网易移植）**：`./gradlew neteaseJar` 从发布 jar 去掉 `fakesoldiers/skins.json` 与 `assets/playerecho/textures/skins/**`（38 个真号签名皮 + 4 张覆盖图），产出 `build/libs/playerecho-<版本>-netease.jar`，任务末尾检查确实去净、`fabric.mod.json` 与 NULL 自制皮仍在；`neteaseJarLoadCheck` 对它跑一遍 JarLoadCheck。行为：`SkinBundle` 读不到 = 空包，面板头退回 `ofDynamic(name)`（客户端按名字向账号服务查，查不到显示默认皮），Bot 身体用档案自带皮肤，时期覆盖不生效。主 jar 不变，私用照旧。没做的：可选内容包的外部加载（放进 config 目录即生效）；`entity/wraith.png` 的来源未核，仍在外发包里；真号名字与 Unstable SMP 设定本身不属于皮肤文件，不在本任务里。

## Carpet 入服后的玩家列表模型层同步

头像按原版的模型部件和皮肤渲染。Carpet 假人初次进服后才写入实际模型部件；若模组管理的 Bot 在入服完成后确实由隐藏帽层变为显示，服务端用原版 UPDATE_HAT 通知已在线玩家，保留未变化的列表项及模型设置。
