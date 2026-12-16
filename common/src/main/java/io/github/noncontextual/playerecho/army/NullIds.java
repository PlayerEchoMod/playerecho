package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.kits.KitFamilies;
import io.github.noncontextual.playerecho.world.SkinCards;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import com.google.common.collect.ImmutableMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.PropertyMap;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 本模组假人的身份：UUID 高 32 位 "NULL"（0x4E554C4C）/ "WRTH" / "ARMY" 只标「是我们出的」、能不联网答复档案（ResolverMixin）。
 * 皮肤不看前缀，按卡查（world/SkinCards，generation_1206 G1.1）。
 */
public final class NullIds {
    public static final long PREFIX = 0x4E554C4CL;
    private static final Rng RNG = GlobalRng.INSTANCE;
    /** Carpet 在异步线程里解析档案，所以用并发表 */
    private static final Map<UUID, String> NAMES = new ConcurrentHashMap<>();

    private NullIds() {}

    public static UUID fresh(String name) {
        UUID id = new UUID(PREFIX << 32 | (RNG.nextLong() & 0xFFFFFFFFL), RNG.nextLong());
        NAMES.put(id, name);
        return id;
    }

    /**
     * 本模组出过的假人里没有 NULL / WRTH 前缀的那些 UUID（离线 UUID：旧独立重锤手、人物 _slicee / _________、数据包 Soldier_n）。
     * BotProfiles.precache 在发 /player spawn 之前登记，所以实体存在的第一 tick 就能查到；只增不减，上限 = 用过的不同名字数
     */
    private static final java.util.Set<UUID> OURS = ConcurrentHashMap.newKeySet();

    public static void markOurs(UUID id) {
        if (id != null && !isNull(id) && !isWraith(id)) OURS.add(id);
    }

    /** 本模组出的假人的 UUID（NULL / WRTH 前缀，或经 BotProfiles 登记过）；O(1)。只看 UUID：离线服的真人也可能撞上，调用方另外排除真人 */
    public static boolean ours(UUID id) {
        return isNull(id) || isWraith(id) || isArmy(id) || id != null && OURS.contains(id);
    }

    /** 别的阵营（LAW、下界王国……）的兵：UUID 高 32 位 "ARMY"，不联网解析 */
    public static final long ARMY_PREFIX = 0x41524D59L;

    public static UUID freshArmy(String name) {
        UUID id = new UUID(ARMY_PREFIX << 32 | (RNG.nextLong() & 0xFFFFFFFFL), RNG.nextLong());
        NAMES.put(id, name);
        return id;
    }

    public static boolean isArmy(UUID id) {
        return id != null && id.getMostSignificantBits() >>> 32 == ARMY_PREFIX;
    }

    public static boolean isNull(UUID id) {
        return id != null && id.getMostSignificantBits() >>> 32 == PREFIX;
    }

    /** Wraith（first_principles_1104 G2）：UUID 高 32 位 "WRTH" */
    public static final long WRAITH_PREFIX = 0x57525448L;

    public static UUID freshWraith(String name) {
        UUID id = new UUID(WRAITH_PREFIX << 32 | (RNG.nextLong() & 0xFFFFFFFFL), RNG.nextLong());
        NAMES.put(id, name);
        return id;
    }

    public static boolean isWraith(UUID id) {
        return id != null && id.getMostSignificantBits() >>> 32 == WRAITH_PREFIX;
    }

    /** Icon profile of a fixed name that wears a table skin (SkinCards; e.g. _________ → NULL black); null = use the account skin */
    public static GameProfile kitProfile(String name) {
        var look = SkinCards.get().person(name, null);
        if (look.skin() == null) return null;
        UUID id = UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return KitFamilies.playerProfile(SkinCards.get().apply(new GameProfile(id, name, new PropertyMap(ImmutableMultimap.of())), look));
    }

    /**
     * UUID→档案能否不联网答复（ResolverMixin）。NULL / Wraith / ARMY 本次运行登记过的：本地档案（不带皮肤，皮肤在 BotProfiles.dress 按卡给）。离线 UUID（v3 = "OfflinePlayer:名" 的 MD5）在 sessionserver 上
     * 不可能有档案，联网也只会拿到空，直接答空（Carpet 随后用原始档案、不带 textures；VexBot 的 fetchGameProfile 同样只查 v4）。
     * 返回 null = 交给 sessionserver（正版 v4 UUID 等，真人照旧）
     */
    public static Optional<GameProfile> localProfile(UUID id) {
        if (isNull(id) || isWraith(id) || isArmy(id)) {
            String name = NAMES.get(id);
            if (name != null) return Optional.of(KitFamilies.playerProfile(new GameProfile(id, name)));
        }
        return id != null && id.version() == 3 ? Optional.empty() : null;
    }

    /** 停服清（RuntimeState，AG1128 R6 S-T1） */
    public static void clear() {
        NAMES.clear();
    }
}
