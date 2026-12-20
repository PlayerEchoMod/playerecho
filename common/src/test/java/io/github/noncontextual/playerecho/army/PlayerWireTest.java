package io.github.noncontextual.playerecho.army;

import net.minecraft.core.UUIDUtil;
import io.github.noncontextual.playerecho.unit.UnitFixtures;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.assign.UnitDraw;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.mixin.MockNameCacheAccessor;
import io.github.noncontextual.playerecho.unit.SoldierEquipment;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import io.github.noncontextual.playerecho.world.WorldState;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.UserNameToIdResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

class PlayerWireTest {
    @Test
    void soloArmiesShareConfigurationButKeepTheirOwnIdentity() {
        String a = FactionDefs.soloArmyId("ExampleA"), b = FactionDefs.soloArmyId("ExampleB");
        assertNotEquals(a, b);
        var registry = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get();
        assertSame(registry.configuredFaction(a), registry.configuredFaction(b));
        assertNotSame(registry.configuredFaction(a), registry.configuredFaction("null"));
        assertSame(TroopFixture.roster(a), TroopFixture.roster(b));
        assertSame(Squad.pools(a), Squad.pools(b));
        assertSame(io.github.noncontextual.playerecho.army.TroopFixture.era("null", "spoke"), io.github.noncontextual.playerecho.army.TroopFixture.era(a, "spoke"));
        assertNotEquals(io.github.noncontextual.playerecho.army.TroopFixture.era(a, "spoke"), io.github.noncontextual.playerecho.army.TroopFixture.era(b, "jamato"));
    }

    private static <T> Players.Entries entries(EntryStore.Table<T> table, T value) {
        var root = new com.google.gson.JsonObject();
        assertEquals(1, EntryStore.add(root, table, value));
        return new Players.Entries(root);
    }

    @Test void removedKitResolversCannotBeLoadedAsAnAlternateSpawnPath() {
        assertNull(Players.class.getResource("BotCards.class"));
        assertNull(Players.class.getResource("PresetPlayer.class"));
    }

    private static final Predicate<String> FREE = n -> false;
    private static final String SOLDIER = "preset:troop:null_soldier.spoke";
    private static final String SOLDIER_PROF = "preset:troop:null_soldier";

    @BeforeAll
    static void boot() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @AfterEach
    void restore() {
        WorldState.root().remove(LeaderArmy.PRESET_KEY);
        LeaderArmy.clearAll();
        GlobalRng.reset();
    }

    @Test void changingOneTroopRowNeverAddsTheOtherRowTwice() {
        var first = io.github.noncontextual.playerecho.unit.Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 2);
        var other = new io.github.noncontextual.playerecho.unit.Position("other", first.count(3).value());
        var rows = List.of(other, first, new io.github.noncontextual.playerecho.unit.Position("reserve", first.field(0).count(5).value()));
        var row = io.github.noncontextual.playerecho.unit.Position.editRow(rows, first.count(0));
        assertSame(first, row);
        var template = new SquadTemplates.Template("test", rows);
        assertEquals(5, template.count(TroopFixture.SOLDIER.bot));
        assertEquals(6, template.update(row.count(row.count() + 1)).count(TroopFixture.SOLDIER.bot));
    }

    @Test void recallReceivesTheFirstRollEvenAfterBothInventoriesChange() {
        var stack = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.APPLE, 7);
        var first = new SoldierEquipment.Loadout("test", List.of(stack), List.of(stack));
        stack.setCount(1);
        first.items().getFirst().shrink(4);
        first.ender().getFirst().shrink(2);
        assertEquals(7, first.items().getFirst().getCount());
        assertEquals(7, first.ender().getFirst().getCount());
    }

    @Test void sameNameCannotAdmitARealPlayerOrAnotherBot() {
        UUID actor = UUID.randomUUID();
        assertFalse(BotSpawning.admit(false, actor, actor));
        assertFalse(BotSpawning.admit(true, UUID.randomUUID(), actor));
        assertTrue(BotSpawning.admit(true, actor, actor));
    }

    private record LocalCache(NameAndId entry) implements UserNameToIdResolver, MockNameCacheAccessor {
        public Set<NameAndId> fakesoldiers$saved() { return Set.of(entry); }
        public Optional<NameAndId> get(String name) { throw new AssertionError("network lookup"); }
        public Optional<NameAndId> get(UUID id) { throw new AssertionError("profile lookup"); }
        public void add(NameAndId value) { throw new AssertionError("cache write"); }
        public void resolveOfflineUsers(boolean offline) {}
        public void save() {}
    }

    @Test void freshFighterFreezesTheCachedBodyBeforeDrawingHabits() {
        String name = "Gtwire";
        UUID previous = new UUID(NullIds.PREFIX << 32, 17);
        var cache = new LocalCache(new NameAndId(previous, name));
        var spec = UnitFixtures.solo(EntryFixtures.preset("preset:person:slicee.null", name, null, null, 0));
        var born = Players.born(army(), spec, null);
        var gear = new SoldierEquipment.Loadout(spec.kit(), List.of(), List.of());
        UUID fallback = UUIDUtil.createOfflinePlayerUUID(name);
        var birth = BotSpawning.freeze(cache, fallback, born, 12, gear);
        assertEquals(previous, birth.actor());
        assertTrue(birth.placement().standalone());
        assertEquals(Players.resolveHabits(spec, previous, 12, null).drawn(), birth.habits().drawn());

        var foreign = new LocalCache(new NameAndId(new UUID(0, 18), name));
        assertEquals(fallback, BotSpawning.freeze(foreign, fallback, born, 12, gear).actor());
    }

    private static LeaderArmy army() {
        return LeaderArmy.of(FactionDefs.soloArmyId("gtwire"));
    }

    private static Players.Born resolve(Players.Entries entries, Players.Player p) {
        GlobalRng.set(Rng.of(new Random(11)));
        return Players.born(army(), RosterFixtures.resolve(p, entries, FREE, FREE), null);
    }

    private static Players.Player bot(String style, String proficiency, int tier) {
        return Players.player(null, SOLDIER).select(SOLDIER, "Gtwire", null, null, style, proficiency, tier);
    }

    /** 出兵：同 BotUnit 构造（LeaderArmy.draw 按档案取层 → drawTiered → withPrefs → applyHabits） */
    private static ResolvedProfile spawn(UnitSpec spec, long seed) {
        HabitDraw.Result drawn = UnitDraw.draw(ContentRegistry.get(), PresetCatalog.drawProfile(spec.profile()), Rng.seeded(7), seed, spec.habits());
        ResolvedProfile rp = UnitSpec.withPrefs(spec, drawn).profile();
        spec.applyHabits(rp);
        return rp;
    }

    @Test
    void spokeKeepsMaceOpenersWithoutSwitchingToFireworkDives() {
        var bot = PresetCatalog.bots().get("preset:person:SpokeIsHere.null_leader");
        UnitSpec person = resolve(Players.Entries.NONE, BotEntries.toPlayer(bot)).spec();
        assertEquals("preset:person:SpokeIsHere", person.profile());
        var boss = BossSummons.spec("spokeishere");
        for (UnitSpec spec : java.util.List.of(person, EntryFixtures.preset(boss.squad().commander().value().bot(), null, null, null, 2))) {
            // 同套装、档案和种子，对照普通打法。
            var original = EntryFixtures.preset(SOLDIER, spec.name(), spec.kit(), null, 2);
            for (long seed : new long[]{5, 41, 90210}) {
                var before = spawn(original, seed);
                var after = spawn(spec, seed);
                for (String group : java.util.List.of("maceOpener", "approach", "chase")) {
                    String key = group.equals("maceOpener") ? "elytra" : "elytraDive";
                    double weight = before.prefs(group, Map.of()).get(key);
                    assertTrue(weight > 0, group);
                    assertEquals(weight, after.prefs(group, Map.of()).get(key), 1e-12, group);
                }
                double elytra = before.required("mace.opener.elytra");
                assertTrue(elytra > 0);
                assertEquals(elytra, after.required("mace.opener.elytra"));
                for (String key : java.util.List.of("windJump", "ground", "pearlWind"))
                    assertTrue(after.required("mace.opener." + key) > 0, key);
                assertEquals(1, before.required("firework.mace"));
                assertEquals(0, after.required("firework.mace"));
                for (String key : java.util.List.of("glideSmash.use", "pearlWind.elytra", "diveRedive.use"))
                    assertEquals(before.required(key), after.required(key), key);
                for (String key : java.util.List.of("dive.boost.use", "firework.afterLift"))
                    assertEquals(0, after.required(key), key);
                for (String key : java.util.List.of("airEscape", "travel"))
                    assertEquals(before.habit(key), after.habit(key), key);
            }
        }
    }

    @Test
    void customStyleHabitAndPrefsReachTheSpawnedUnit() {
        ResolvedProfile plain = spawn(resolve(Players.Entries.NONE, bot(SOLDIER, null, 0)).spec(), 5);
        String group = null, how = null;
        for (String g : ContentRegistry.get().defaultsBlock("prefs").keySet()) {
            var hit = plain.prefs(g, Map.of()).entrySet().stream().filter(x -> x.getValue() > 0).findFirst();
            if (hit.isPresent()) {
                group = g;
                how = hit.get().getKey();
                break;
            }
        }
        assertNotNull(group);
        assertEquals(0.0, plain.required("invisibility.renew"), "the soldier default this test overrides");
        Map<String, JsonElement> habits = Map.of("invisibility.renew", new JsonPrimitive(1));
        var style = new Styles.Style("隐身锤手", null, SOLDIER, habits, Map.of(group + "." + how, 2.0), java.util.List.of());
        var entries = entries(EntryStore.STYLES, style);
        Players.Born b = resolve(entries, bot("custom:1", null, 0));
        assertEquals(1.0, b.spec().habits().get("invisibility.renew"));
        assertEquals(Map.of(group + "." + how, 2.0), b.spec().prefs());
        assertEquals(resolve(Players.Entries.NONE, bot(SOLDIER, null, 0)).spec().profile(), b.spec().profile(), "the base preset's profile");
        ResolvedProfile unit = spawn(b.spec(), 5);
        assertEquals(1.0, unit.required("invisibility.renew"), "custom habit on the spawned unit");
        assertEquals(plain.prefs(group, Map.of()).get(how) * 2.0, unit.prefs(group, Map.of()).get(how), 1e-9, "prefs multiplier on the spawned unit");
        plain.override("invisibility.renew", 1.0);
        assertEquals(plain.habitTree(), unit.habitTree(), "the overlay leaves every drawn habit as it was");
        assertThrows(IllegalArgumentException.class, () -> resolve(entries, bot("custom:9", null, 0)));
        assertEquals("没有这个打法：custom:9", entries.problem(bot("custom:9", null, 0)));
        assertEquals("没有这个熟练度：custom:2", entries.problem(bot(null, "custom:2", 0)));
    }

    @Test
    void customProficiencyPinsTheSpawnedUnit() {
        var prof = new Proficiencies.Proficiency("锤强两级", null, new JsonPrimitive(3), 0, Map.of("maceSmash", -2));
        var entries = entries(EntryStore.PROFICIENCIES, prof);
        Map<String, ?> pins = resolve(entries, bot(null, "custom:1", 0)).spec().habits();
        assertEquals(2.0, pins.get("tier.base"));
        assertEquals(3.0, pins.get("tier.maceSmash"), "level 3 (tier 2.0) + maceSmash two levels stronger");
        assertEquals(2.0, pins.get("tier.aim"));
        ResolvedProfile unit = spawn(resolve(entries, bot(null, "custom:1", 0)).spec(), 5);
        assertEquals(3.0, unit.required("tier.maceSmash"), "pinned tier on the spawned unit");

        Map<String, ?> pinned = resolve(entries, bot(null, "custom:1", 5)).spec().habits();
        assertEquals(1.0, pinned.get("tier.base"), "tier N pins the base");
        assertEquals(2.0, pinned.get("tier.maceSmash"), "the proficiency's correction still applies");
        assertEquals(1.0, pinned.get("tier.aim"));

        assertEquals(resolve(entries, bot(null, null, 2)).spec().habits(), resolve(entries, bot(null, SOLDIER_PROF, 2)).spec().habits(), "a preset proficiency = the preset player's pins");
        assertEquals(Players.repin(resolve(entries, bot(null, SOLDIER_PROF, 3)).spec(), 2), resolve(entries, bot(null, SOLDIER_PROF, 2)).spec().habits());
    }

    /** 生成时给的熟练度引用记在规格上；事后 bot tier N（等级）= 该等级的档 + 这份熟练度的修正（SoloBots.tier 同一函数 Players.repin） */
    @Test
    void tierAfterSpawnKeepsTheCustomCorrections() {
        var prof = new Proficiencies.Proficiency("锤强两级", null, new JsonPrimitive(3), 0, Map.of("maceSmash", -2));
        var entries = entries(EntryStore.PROFICIENCIES, prof);
        UnitSpec spec = resolve(entries, bot(null, "custom:1", 0)).spec();
        assertEquals("custom:1", spec.proficiency());
        Map<String, Double> again = Players.repin(spec, 5);
        assertEquals(1.0, again.get("tier.base"));
        assertEquals(2.0, again.get("tier.maceSmash"), "level 5 (tier 1.0) + maceSmash two levels stronger");
        assertEquals(again, Players.repin(spec, 5), "repinning uses the stored modifiers without a catalog");
        UnitSpec plain = resolve(entries, bot(null, null, 3)).spec();
        assertEquals(SOLDIER_PROF, plain.proficiency());
        assertEquals(Players.repin(resolve(entries, bot(null, SOLDIER_PROF, 2)).spec(), 1), Players.repin(plain, 1));
    }

    /** 自建打法 = 底子预设打法 + 覆盖与倍率，放进哪个阵营位置都一样（§4a）；预设打法仍按所在军队取层 */
    @Test
    void customStyleIsTheSameInEveryFactionPosition() {
        ContentRegistry reg = ContentRegistry.get();
        String base = "preset:troop:null_soldier.spoke";
        String rank = "soldier";
        String other = reg.factionIds().stream().filter(f -> !f.equals(ContentRegistry.NULL)).filter(f -> {
            try {
                reg.unit(f, rank, null);
                return true;
            } catch (IllegalArgumentException none) {
                return false;
            }
        }).findFirst().orElseThrow();
        var style = new Styles.Style("任何位置", null, base, Map.of("invisibility.renew", new JsonPrimitive(1)), Map.of(), java.util.List.of());
        var entries = entries(EntryStore.STYLES, style);
        for (String styleRef : java.util.List.of("custom:1", base)) {
            var p = bot(styleRef, SOLDIER_PROF, 2);
            GlobalRng.set(Rng.of(new Random(11)));
            var home = Players.born(LeaderArmy.of(ContentRegistry.NULL), RosterFixtures.resolve(p, entries, FREE, FREE), null);
            GlobalRng.set(Rng.of(new Random(11)));
            var away = Players.born(LeaderArmy.of(other), RosterFixtures.resolve(p, entries, FREE, FREE), null);
            assertEquals(home.spec(), away.spec());
            for (long seed : new long[]{1, 5, 42})
                assertEquals(spawn(home.spec(), seed).habitTree(), spawn(away.spec(), seed).habitTree());
        }
    }
}
