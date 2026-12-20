package io.github.noncontextual.playerecho;

import net.minecraft.core.UUIDUtil;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.army.Auxiliaries;
import io.github.noncontextual.playerecho.army.BotProfiles;
import io.github.noncontextual.playerecho.army.NullIds;
import io.github.noncontextual.playerecho.army.SquadPersons;
import io.github.noncontextual.playerecho.kits.KitFamilies;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIcons;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import io.github.noncontextual.playerecho.world.ManagedProfile;
import com.mojang.authlib.GameProfile;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

class SquadPersonsProfileNamesTest {
    @Test void everySpawnableNameHasAnEncodableProfile() {
        var names = new HashSet<>(io.github.noncontextual.playerecho.army.NameRules.poolNames());
        SquadPersons.ALL.forEach(person -> names.add(person.name()));
        Auxiliaries.choices().stream().map(UnitSpec::name).forEach(names::add);
        Kits.allBuiltinIds().stream().map(KitIcons::person).filter(Objects::nonNull).forEach(names::add);
        names.addAll(java.util.List.of("Mace_1", "Soldier_1", "____A____", "Ab3x"));

        var families = new HashMap<String, String>();
        for (String name : names) {
            String playerName = KitFamilies.playerName(name);
            assertTrue(playerName.matches("[A-Za-z0-9_]{1,16}"), name + " → " + playerName);
            String existing = families.putIfAbsent(playerName.toLowerCase(Locale.ROOT), name);
            assertTrue(existing == null || existing.equalsIgnoreCase(name), name + " collides with " + existing);
            assertTrue(KitFamilies.savedMemberName(name.toLowerCase(Locale.ROOT)), name + " must remain a valid roster key");

            var legacyId = UUIDUtil.createOfflinePlayerUUID(name);
            assertProfile(name, playerName, legacyId, ArmyFixtures.personProfile(new GameProfile(legacyId, name)));
            assertProfile(name, playerName, legacyId, BotProfiles.dress(BotProfiles.base(name, legacyId), io.github.noncontextual.playerecho.world.SkinCards.get().person(name, null), false));
        }
        assertEquals("CarpetSimVsFunny", KitFamilies.playerName("CarpetSimVsFunnyGaming"));
        assertEquals("spongsandwillsio", KitFamilies.playerName("spongsandwillsion"));
    }

    @Test void prefixedProfilesKeepTheirIdsAndFamilyNames() {
        String family = "CarpetSimVsFunnyGaming";
        String alias = KitFamilies.playerName(family);
        for (var id : java.util.List.of(NullIds.fresh(family), NullIds.freshWraith(family), NullIds.freshArmy(family)))
            assertProfile(family, alias, id, NullIds.localProfile(id).orElseThrow());
    }

    @Test void everyKitFamilyAndEraHeadHasAnEncodableProfile() {
        KitFamilies.catalog().forEach((family, eras) -> {
            var keys = new HashSet<>(eras);
            keys.add(family);
            for (String key : keys) {
                String name = KitIcons.person(key);
                if (name == null) continue;
                var profile = KitIcons.personHeadProfile(name, KitIcons.skinEra(key)).partialProfile();
                assertTrue(profile.name().matches("[A-Za-z0-9_]{1,16}"), key + " → " + profile.name());
                assertEquals(KitFamilies.playerName(name), profile.name(), key);
                var fixed = NullIds.kitProfile(name);
                if (fixed != null) assertEquals(profile.name(), fixed.name(), key);
            }
        });
    }

    private static void assertProfile(String family, String playerName, java.util.UUID legacyId, GameProfile profile) {
        assertEquals(legacyId, profile.id(), family);
        assertEquals(playerName, profile.name(), family);
        assertEquals(family, ManagedProfile.familyName(profile));
    }
}
