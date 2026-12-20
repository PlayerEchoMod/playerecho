package io.github.noncontextual.playerecho.kits;

import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

public final class EquipmentFixtures {
    private EquipmentFixtures() {}

    private static final List<String> CODES = List.of("Ma", "Sm", "Ne", "Po", "Sw", "Ax", "Uh");

    public static boolean declaresPerson(String faction, String person) {
        if (FactionDefs.devArmy(faction)) return false;
        for (String id : FactionDefs.leaderIds(faction)) if (FactionDefs.leader(faction, id).hasPerson(person)) return true;
        return false;
    }

    public static boolean declaresRank(String faction, String rank) {
        for (String id : FactionDefs.leaderIds(faction))
            if (io.github.noncontextual.playerecho.army.TroopFixture.bot(FactionDefs.leader(faction, id), rank) != null) return true;
        return false;
    }

    /** NULL 里领这套 kit 的领袖 id；没有为 null */
    public static String eraForLeader(String kit) {
        for (String id : FactionDefs.leaderIds("null")) if (FactionDefs.leader("null", id).leaderKits().contains(kit)) return id;
        return null;
    }

    public static boolean subordinateOwner(String faction, java.util.UUID commander) {
        return commander != null && FactionDefs.subordinateArmy(faction) && faction.startsWith(FactionDefs.SUBORDINATE + commander + "/");
    }

    public static String personKit(FactionDefs.Leader subject, String person) {
        for (var d : FactionDefs.persons(subject.faction()))
            if (d.id().equals(person) && subject.hasPerson(person)) return KitIds.canonical(KitIds.Type.KIT, d.bot().substring(KitIds.PRESET.length()));
        return null;
    }

    public static <T> int enderChestSlot(List<T> items, Predicate<T> isEmpty) {
        for (int i = 9; i < 36 && i < items.size(); i++) if (isEmpty.test(items.get(i))) return i;
        return -1;
    }

    public static String listNote(List<Kits.Kit> kits, Kits.Kit k) {
        String t = ambiguous(kits, k) ? KitFamilies.period(k.builtin()) : null;
        return t == null ? null : Kits.PERIOD_LINE + t;
    }

    public static String noteSuffix(List<Kits.Kit> kits, Kits.Kit k) {
        String n = ambiguous(kits, k) ? Kits.period(k) : null;
        return n == null ? "" : " · " + n;
    }

    public static boolean isLeader(Kits.Kit subject) {
        return isLeaderId(subject.builtin());
    }

    public static String code(String kitId) {
        int i = McTiers.KITS.indexOf(McTiers.shortName(kitId));
        return i < 0 ? "Xx" : CODES.get(i);
    }

    public static String hornVariant(ItemStack horn) {
        if (!SpokeSupplies.markedHorn(horn)) return null;
        var nbt = horn.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        return nbt.getBooleanOr(SpokeSupplies.DREAM_HORN, false) ? FactionDefs.DREAM.variant() : nbt.getStringOr(SpokeSupplies.HORN_VARIANT, "");
    }

    private static boolean ambiguous(List<Kits.Kit> kits, Kits.Kit k) {
        if (!k.isBuiltin()) return false;
        String who = KitIcons.person(k.builtin());
        for (Kits.Kit o : kits)
            if (o != k && o.isBuiltin() && (o.name().equals(k.name()) || who != null && who.equals(KitIcons.person(o.builtin())))) return true;
        return false;
    }

    /** 军队的领袖 id（rc.4 的时期表）；Dev 信物军队为 [dev] */
    public static List<String> eraIds(String faction) {
        if (FactionDefs.devArmy(faction)) return List.of(FactionDefs.PERSONAL_PRESET);
        return FactionDefs.leaderIds(faction);
    }
    public static boolean isLeaderId(String id) {
        return FactionDefs.leaderKitOwner(id) != null;
    }
}
