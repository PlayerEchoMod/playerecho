package io.github.noncontextual.playerecho.kits;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Kit 包：编译、抽取、编号 */
public final class KitPacks {
    private KitPacks() {}

    /**
     * 玩家专用领袖 Kit（pecho_ui_1214 §4.2，引用 preset:dev_leader）：预设 41 格空、末影箱未设，个人装备存 kitOverrides.dev_leader；
     * 不在 allBuiltinIds 里，所以不进 Bot、配发、随机方案和分享候选，只由 Kit 目录首行与编辑页按身份读写
     */
    public static final String DEV_LEADER = "dev_leader";
    public static final String PACK = "pack:";
    static volatile Map<String, PackKits.Entry> packs = Map.of();
    /** 一轮数据包 kit 的候选：problems 非空时整轮不发布（protocols_1214 §9） */
    public static final class PackRound {
        final Map<String, PackKits.Entry> entries;
        public final List<String> problems;

        PackRound(Map<String, PackKits.Entry> entries, List<String> problems) {
            this.entries = entries;
            this.problems = List.copyOf(problems);
        }

        public Set<String> ids() { return entries.keySet(); }
    }

    public static PackRound compilePacks(MinecraftServer server) {
        return PackKits.load(server);
    }

    /** 只由 PackDefs 在 Bot 层也通过后调用，两份目录同一时刻切换 */
    public static void publishPacks(PackRound round) {
        if (!round.problems.isEmpty()) throw new IllegalArgumentException("kit pack round has problems");
        var keyed = new java.util.TreeMap<String, PackKits.Entry>();
        round.entries.forEach((ref, entry) -> keyed.put(PACK + ref, entry));
        packs = java.util.Collections.unmodifiableMap(keyed);
    }

    public static List<ItemStack> roll(MinecraftServer server, UUID owner, String id, List<ItemStack> items,
                                       io.github.noncontextual.playerecho.brain.core.Rng rng) {
        var pack = pack(id);
        if (pack == null) return KitRandom.apply(server, owner, id, items, rng);
        var copy = new ArrayList<>(items);
        KitRoll.apply(server, pack.def().modifiers(), copy, rng);
        return copy;
    }

    /** 当前数据包 kit 的内部 id（pack:&lt;命名空间&gt;:&lt;路径&gt;）；资源重载后旧目录不再参与新查询 */
    public static Set<String> packIds() {
        return packs.keySet();
    }

    /**
     * 内部 id → 规范的数据包 kit id，不是数据包 kit 为 null。数据包 kit 内部带 pack: 前缀，与同名内置 kit 分开（审计 #21）；
     * 旧存档不带前缀：不是内置 id 的才按数据包查
     */
    public static String packId(String id) {
        if (id == null || packs.containsKey(id)) return id;
        return packs.containsKey(PACK + id) && !Kits.allBuiltinIds().contains(id) ? PACK + id : null;
    }

    static PackKits.Entry pack(String id) {
        String key = packId(id);
        return key == null ? null : packs.get(key);
    }

    /** 列表里按什么归成一格：数据包 kit 按它写的 group（没写不归），内置按 XXX.Y 的 XXX */
    public static String foldKey(String id) {
        var pack = pack(id);
        return pack == null ? KitFamilies.family(id) : pack.def().group() == null ? id : "pack-group:" + pack.def().group();
    }

    /** 不带 preset: 写这个 id，命令解析会指向同名数据包 kit（按小写比，与 resolve 同一条；面板写命令时据此决定留不留 preset:） */
    public static boolean packShadows(String id) {
        return id != null && packs.containsKey(PACK + id.toLowerCase(java.util.Locale.ROOT));
    }

    /** 数据包 kit 的内部 id → 公开引用 &lt;命名空间&gt;:&lt;路径&gt;；其余原样 */
    public static String packRef(String id) {
        String key = packId(id);
        return key == null ? id : key.substring(PACK.length());
    }

    /** kit 引用 → 内部 id：preset:&lt;id&gt; → 内置 id，数据包 &lt;命名空间&gt;:&lt;路径&gt; → pack:…，custom:N 原样 */
    public static String kitId(String ref) {
        if (ref == null) return null;
        if (ref.startsWith(KitIds.PRESET)) return ref.substring(KitIds.PRESET.length());
        return KitProtocol.packRef(ref) ? PACK + ref : ref;
    }
}
