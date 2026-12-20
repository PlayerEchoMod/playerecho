package io.github.noncontextual.playerecho.kits;

import java.util.List;
import java.util.Locale;

/** MCTiers 标准 kit（mctiers:&lt;短名&gt;.standard）的名字与习惯层；陪练与独立 Bot 共用 */
public final class McTiers {
    private McTiers() {}

    /** MCTiers 标准 kit 的短名（mctiers:&lt;短名&gt;.standard，顺序同 TierKitGameTests.IDS） */
    public static final List<String> KITS = List.of("mace", "smp", "nethop", "pot", "sword", "axe", "uhc");
    private static final List<String> LABELS = List.of("重锤", "SMP", "下界合金药水", "药水", "剑", "斧", "UHC");

    private static final String STANDARD = ".standard";

    /** "sword" / "mctiers:sword.standard"（旧写法 tier:sword 经别名）→ "mctiers:sword.standard"；不认识的返回 null */
    public static String kitId(String text) {
        if (text == null) return null;
        String k = KitIds.canonical(KitIds.Type.KIT, text.toLowerCase(Locale.ROOT));
        if (k.startsWith(Kits.TIER_PREFIX) && k.endsWith(STANDARD)) k = k.substring(Kits.TIER_PREFIX.length(), k.length() - STANDARD.length());
        return KITS.contains(k) ? Kits.TIER_PREFIX + k + STANDARD : null;
    }

    public static String shortName(String kitId) {
        return kitId != null && kitId.startsWith(Kits.TIER_PREFIX) ? KitIds.family(kitId).substring(Kits.TIER_PREFIX.length()) : String.valueOf(kitId);
    }

    public static String label(String kitId) {
        int i = KITS.indexOf(shortName(kitId));
        return i < 0 ? String.valueOf(kitId) : LABELS.get(i);
    }

    public static boolean mace(String kitId) {
        return kitId("mace").equals(kitId);
    }

}
