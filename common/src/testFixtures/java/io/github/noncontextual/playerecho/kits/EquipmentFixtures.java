package io.github.noncontextual.playerecho.kits;

import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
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
        if (FactionDefs.devEra(faction)) return false;
        JsonObject eras = FactionDefs.child(FactionDefs.content(faction), "eras");
        if (eras != null) for (String id : eras.keySet()) if (FactionDefs.era(faction, id).hasPerson(person)) return true;
        return false;
    }

    public static boolean declaresRank(String faction, String rank) {
        JsonObject eras = FactionDefs.child(FactionDefs.content(faction), "eras");
        if (eras != null) for (String id : eras.keySet()) if (FactionDefs.era(faction, id).hasRank(rank)) return true;
        return false;
    }

    public static String eraForLeader(String kit) {
        JsonObject eras = FactionDefs.child(ContentRegistry.get().configuredFaction("null"), "eras");
        for (String id : eras.keySet()) if (FactionDefs.era("null", id).leaderKits().contains(kit)) return id;
        return null;
    }

    public static boolean subordinateOwner(String faction, java.util.UUID commander) {
        return commander != null && FactionDefs.subordinateArmy(faction) && faction.startsWith(FactionDefs.SUBORDINATE + commander + "/");
    }

    public static String personKit(FactionDefs.Era subject, String person) {
        for (String key : subject.personKits()) if (person.equals(FactionDefs.rosterPerson(subject.faction(), key))) return key;
        return null;
    }

    public static synchronized void reset() {
        KitEras.families = null;
        KitEras.eras = null;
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
        String who = Kits.person(k.builtin());
        for (Kits.Kit o : kits)
            if (o != k && o.isBuiltin() && (o.name().equals(k.name()) || who != null && who.equals(Kits.person(o.builtin())))) return true;
        return false;
    }

    public static List<String> eraIds(String faction) {
        if (FactionDefs.devEra(faction)) return List.of(FactionDefs.PERSONAL_ERA);
        JsonObject eras = FactionDefs.child(ContentRegistry.get().configuredFaction(faction), "eras");
        return eras == null ? List.of() : List.copyOf(eras.keySet());
    }
    public static boolean isLeaderId(String id) {
        return FactionDefs.leaderKitOwner(id) != null;
    }
}
