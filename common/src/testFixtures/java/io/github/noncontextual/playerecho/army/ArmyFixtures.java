package io.github.noncontextual.playerecho.army;

import com.mojang.authlib.GameProfile;
import io.github.noncontextual.playerecho.kits.KitFamilies;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.world.ManagedProfile;
import io.github.noncontextual.playerecho.world.SkinCards;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

public final class ArmyFixtures {
    private ArmyFixtures() {}

    public static GameProfile profile(String name, UUID id) {
        return BotProfiles.dress(BotProfiles.base(name, id));
    }

    public static boolean isCommander(String name) {
        BotUnit u = NullArmy.UNITS.get(name.toLowerCase(Locale.ROOT));
        return u != null && TroopFixture.of(u) == TroopFixture.COMMANDER;
    }

    public static boolean leads(ServerPlayer player, BotUnit u) {
        return u.standalone() ? player.getUUID().equals(u.owner) : LeaderArmy.ofUnit(u).ledBy(player.getUUID());
    }

    public static int pending() {
        return BotSpawning.PENDING.size();
    }

    public static int pendingFighters() {
        int n = 0;
        for (BotSpawning.Pending p : BotSpawning.PENDING.values()) if (p.spec().placement().standalone()) n++;
        return n;
    }

    public static boolean presentSpec(String name) {
        String k = name.toLowerCase(Locale.ROOT);
        BotUnit u = NullArmy.UNITS.get(k);
        BotSpawning.Pending p = BotSpawning.PENDING.get(k);
        return u != null && !u.spec.placement().troop() || p != null && !p.spec().placement().troop();
    }

    public static List<String> staged(TroopFixture rank) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, BotUnit> e : NullArmy.UNITS.entrySet()) {
            if (e.getValue().command.held() && TroopFixture.of(e.getValue()) == rank) out.add(e.getKey());
        }
        return out;
    }

    public static List<String> stagedFighters() {
        List<String> out = new ArrayList<>();
        for (String n : Dismissal.fighterNames()) if (NullArmy.units().get(n).command.held()) out.add(n);
        return out;
    }

    public static void clearInvites() { NullCrew.INVITES.clear(); }

    public static String pendingToken(UUID target) {
        for (var e : NullCrew.INVITES.entrySet()) if (e.getValue().target().equals(target)) return e.getKey();
        return null;
    }

    public static boolean nullSkin(GameProfile profile) {
        return SkinCards.get().signed(profile, SkinCards.NULL);
    }

    public static GameProfile personProfile(GameProfile original) {
        return KitFamilies.playerProfile(SkinCards.get().apply(original, SkinCards.get().person(ManagedProfile.familyName(original), null)));
    }

    public static String bearer(String army) {
        Tokens.Entry e = Tokens.TABLE.get(army);
        return e == null ? null : e.bearer;
    }

    public static void forget(String army) {
        Tokens.TABLE.remove(army);
    }

    public static boolean isValid(ItemStack s) {
        Tokens.Entry e = s.isEmpty() ? null : Tokens.TABLE.get(LeaderArmy.nul().faction);
        return e != null && e.matches(s);
    }

    public static boolean returning(String army) {
        Tokens.Entry e = Tokens.TABLE.get(army);
        return e != null && e.returning;
    }
}
