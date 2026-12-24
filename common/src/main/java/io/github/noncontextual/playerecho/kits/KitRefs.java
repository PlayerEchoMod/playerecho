package io.github.noncontextual.playerecho.kits;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 一处把「kit 写法」读成 kit id（BOT1213，design/bot_command_1213.md §3）：kit give 的 类别 编号 / 内置 id / 旧全局编号、MCTiers 短名、
 * eras &lt;家族&gt; &lt;时期&gt;、mctiers &lt;类&gt;。kit eras give 与 bot … kit 共用
 */
public final class KitRefs {
    private KitRefs() {}

    public static final String ERAS = "eras", MCTIERS = "mctiers";

    public static int wordCount(String head) {
        if (ERAS.equalsIgnoreCase(head)) return 3;
        if (MCTIERS.equalsIgnoreCase(head) || KitStore.categoryKey(head) != null) return 2;
        return 1;
    }

    public record Ref(String id, String error) {
        static Ref no(String error) { return new Ref(null, error); }
    }

    public static Ref resolve(net.minecraft.commands.CommandSourceStack source, List<String> words) {
        if (words.isEmpty()) return Ref.no("要写 kit");
        String head = words.get(0).toLowerCase(Locale.ROOT);
        if (head.equals(MCTIERS)) {
            String id = words.size() == 2 ? McTiers.kitId(words.get(1)) : null;
            return id != null ? new Ref(id, null) : Ref.no("写法：mctiers <" + String.join("|", McTiers.KITS) + ">");
        }
        // 与数据包 kit 同名的写法交给 Kits.resolve 认作数据包（审计 #21）
        if (words.size() == 1 && McTiers.kitId(head) != null && !KitPacks.packIds().contains(KitPacks.PACK + head)) return new Ref(McTiers.kitId(head), null);
        if (head.equals(ERAS)) {
            if (words.size() != 3) return Ref.no("写法：eras <家族> <时期>");
            return era(words.get(1), words.get(2));
        }
        List<Kits.Kit> kits = Kits.list(source.getServer(), source.getPlayer() == null ? null : source.getPlayer().getUUID());
        Kits.Resolved r = Kits.resolve(kits, String.join(" ", words));
        if (r.index() < 0) return Ref.no(r.error());
        return new Ref(Kits.spawnRef(kits.get(r.index())), null);
    }

    /** 家族 + 时期 → 内置时期 kit 的 id（kit eras give 同一判断） */
    public static Ref era(String familyText, String eraText) {
        var catalog = KitFamilies.catalog();
        String family = KitFamilies.find(catalog, familyText);
        if (family == null) return Ref.no("没有 Kit 家族 " + familyText);
        String key = KitFamilies.findEra(family, catalog.get(family), eraText);
        return key == null ? Ref.no("这个家族没有时期 " + eraText) : new Ref(key, null);
    }

    /** 补全：已经打了 words（最后一个可能没打完）时下一个词的候选 */
    public static List<String> suggest(List<String> words) {
        List<String> out = new ArrayList<>();
        if (words.size() <= 1) {
            out.addAll(McTiers.KITS);
            out.add(MCTIERS);
            out.add(ERAS);
            for (Kits.Category c : Kits.Category.values()) out.add(c.label);
            out.addAll(Kits.allBuiltinIds());
            return out;
        }
        String head = words.get(0).toLowerCase(Locale.ROOT);
        if (head.equals(MCTIERS) && words.size() == 2) out.addAll(McTiers.KITS);
        else if (head.equals(ERAS)) {
            var catalog = KitFamilies.catalog();
            if (words.size() == 2) out.addAll(KitFamilies.familyNames(catalog));
            else if (words.size() == 3) {
                String family = KitFamilies.find(catalog, words.get(1));
                if (family != null) {
                    out.add("default");
                    for (String key : catalog.get(family)) out.add(key.startsWith(family + ".") ? key.substring(family.length() + 1) : key);
                }
            }
        }
        return out;
    }
}
