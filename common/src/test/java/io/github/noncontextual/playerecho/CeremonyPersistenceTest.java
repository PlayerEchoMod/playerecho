package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderArmyFile;
import io.github.noncontextual.playerecho.army.PostureCommands;
import io.github.noncontextual.playerecho.army.SquadSelectors;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadScope;
import io.github.noncontextual.playerecho.world.ConfigProjection;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import io.github.noncontextual.playerecho.brain.core.SplashClusters;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 仪态的存档与命令（stance_v3 §6，AC-STANCE3-5 / 8）：每个编队一份、stance v3 写法读回不变；ceremony_v2 写法（on / leftItem / rightItem）、
 */
class CeremonyPersistenceTest {
    @AfterEach void reset() { LeaderArmy.clearAll(); OrderFixtures.reset(); }
    private static JsonObject json(String text) { return JsonParser.parseString(text).getAsJsonObject(); }

    private static final Ceremony RAISE = Ceremony.DEFAULT.withRight(Ceremony.Press.HOLD);
    private static final Ceremony FULL = Ceremony.DEFAULT.withLeft(Ceremony.Press.TAP).withJump(Ceremony.Jump.HOLD)
            .withCrouch(Ceremony.Crouch.TAP).withPitch(-30).withFacing(Ceremony.Facing.PLAYER).withFacePlayer(UUID.randomUUID().toString(), "Sosulia")
            .withFaceBlock(new Ceremony.Block(1, -2, 3)).withFormation(Ceremony.Formation.CIRCLE).withSpacing(3);
    private static final Ceremony.Equip SWORD_SHIELD = new Ceremony.Equip(false, Ceremony.Hold.SWORD, Ceremony.Hold.SHIELD);

    @Test void perSquadPosturesRoundtripIndependentlyAndLeaveTheStanceAlone() {
        var army = LeaderArmy.nul();
        String stance = army.squads[2].state.stance();
        army.ceremonies[2] = RAISE;
        army.ceremonies[5] = FULL.withColumns(8);
        army.ceremonies[7] = Ceremony.DEFAULT.withFacing(Ceremony.Facing.SAME);
        army.equips[2] = SWORD_SHIELD;
        army.equips[3] = Ceremony.Equip.STRIPPED;
        army.members.put("local", 4);
        JsonObject root = new JsonObject(); LeaderArmy.store(root);
        var saved = root.getAsJsonObject(LeaderArmy.KEY).getAsJsonObject("null");
        assertFalse(saved.has("ceremony") || saved.has("idleMode"), "old keys are no longer written");
        assertFalse(saved.getAsJsonObject("equips").toString().contains("hands"), "equips are written as armor / main / off");
        assertFalse(saved.getAsJsonObject("ceremonies").toString().contains("\"on\""), "no ceremony on switch any more");
        LeaderArmyFile.load(JsonParser.parseString(root.toString()).getAsJsonObject());
        var back = LeaderArmy.nul();
        assertEquals(RAISE, back.ceremony(2));
        assertEquals(FULL.withColumns(8), back.ceremony(5));
        assertEquals(Ceremony.Facing.SAME, back.ceremony(7).facing());
        assertEquals(Ceremony.DEFAULT, back.ceremony(1));
        assertEquals(SWORD_SHIELD, back.equip(2));
        assertEquals(Ceremony.Equip.STRIPPED, back.equip(3));
        assertEquals(stance, back.squads[2].state.stance(), "a stance v3 save never touches the engagement stance");
        assertEquals(4, back.members.get("local"));
    }

    @Test void missingUnknownAndWrongTypesDefaultWithoutDiscardingOtherArmyFields() {
        var army = LeaderArmy.nul();
        var saved = army.file.json(); saved.addProperty("terrain", false); saved.addProperty("nextId", 99);
        saved.getAsJsonObject("members").addProperty("keep", 4);
        JsonElement[] invalid = {JsonNull.INSTANCE, new JsonPrimitive("unknown"), new JsonPrimitive(1), new JsonArray(),
                json("{\"3\":{\"left\":\"nope\",\"jump\":3,\"pitch\":\"up\"},\"x\":{}}")};
        for (var value : invalid) {
            var input = saved.deepCopy();
            input.add("ceremonies", value);
            input.add("equips", json("{\"1\":{\"hands\":\"empty\"},\"2\":{\"main\":\"nope\",\"off\":3,\"armor\":\"maybe\"}}"));
            java.util.Arrays.fill(army.ceremonies, FULL);
            army.file.read(input);
            for (int n = 0; n < Squad.COUNT; n++) assertEquals(Ceremony.DEFAULT, army.ceremony(n), value.toString());
            assertEquals(Ceremony.Equip.DEFAULT, army.equip(1), "unknown equipment keys do not set either hand");
            assertEquals(Ceremony.Equip.DEFAULT, army.equip(2), "unknown equip values are dropped");
            assertFalse(army.terrain); assertEquals(99, army.nextId);
            assertEquals(4, army.members.get("keep"));
        }
    }

    @Test void equipAndLookChangeOnlyTheGivenKeys() {
        assertTrue(PostureCommands.postureValid("equip", List.of("armor", "off", "main", "bow", "off", "shield", "right", "hold", "jump", "hold", "crouch", "tap")));
        assertFalse(PostureCommands.postureValid("equip", List.of("left", "tap", "right", "tap")), "left and right are mutually exclusive");
        assertFalse(PostureCommands.postureValid("equip", List.of("facing", "leader")), "gaze is ceremony look");
        assertFalse(PostureCommands.postureValid("look", List.of("main", "bow")), "items are ceremony equip");
        assertFalse(PostureCommands.postureValid("equip", List.of("main", "lance")));
        assertTrue(PostureCommands.postureValid("look", List.of("facing", "same", "pitch", "-45")));
        assertFalse(PostureCommands.postureValid("look", List.of("pitch", "120")));
        Ceremony keys = Ceremony.DEFAULT.withCrouch(Ceremony.Crouch.HOLD).withFacing(Ceremony.Facing.MINUS_X);
        assertEquals(keys.withRight(Ceremony.Press.HOLD), PostureCommands.postureKeys(keys, List.of("main", "sword", "right", "hold")), "only right changes");
        assertEquals(keys.withPitch(15), PostureCommands.postureKeys(keys, List.of("pitch", "15")), "facing stays when only the pitch is given");
        Ceremony.Equip e = new Ceremony.Equip(true, Ceremony.Hold.BOW, Ceremony.Hold.DEFAULT);
        assertEquals(e.withOff(Ceremony.Hold.SHIELD), PostureCommands.postureEquip(e, List.of("off", "shield", "right", "hold")));
        assertEquals(List.of("equip", "all", "armor", "off", "main", "empty", "off", "empty", "left", "none", "right", "hold", "jump", "default", "crouch", "default"),
                OrderFixtures.equipArgs(SquadSelectors.ALL_SQUADS, Ceremony.Equip.STRIPPED, RAISE));
        assertEquals(List.of("look", "all", "facing", "same", "pitch", "default"),
                OrderFixtures.lookArgs(SquadSelectors.ALL_SQUADS, Ceremony.DEFAULT.withFacing(Ceremony.Facing.SAME)));
        assertEquals(FULL.cleared().formation(), Ceremony.Formation.CIRCLE, "cancel clears keys and gaze, not the formation");
        assertEquals(Ceremony.DEFAULT, FULL.cleared().withFormation(Ceremony.Formation.KEEP).withSpacing(Ceremony.SPACING_DEFAULT));
    }

    @Test void actionsAreOneShotOrdersAndCloseSoldiersShareOnePotion() {
        LeaderArmy army = LeaderArmy.nul();
        army.members.put("a", 1); army.members.put("b", 1); army.members.put("c", 2);
        int n = OrderFixtures.force(army, Ceremony.Forced.STEALTH, SquadScope.of(1), Set.of("a", "c"));
        assertEquals(1, n, "only present members of the picked squads get an order");
        assertEquals(Ceremony.Forced.STEALTH, army.forced.get("a").kind());
        assertEquals(SplashClusters.Role.SOLO, army.forced.get("a").role(), "positions unknown: everyone throws for themselves");
        assertNull(army.forced.get("b"), "absent");
        assertNull(army.forced.get("c"), "not picked");
        long id = army.forced.get("a").id();
        OrderFixtures.force(army, Ceremony.Forced.SPLASH, SquadScope.of(1), Set.of("a"));
        LeaderArmy.forcedDone("a", id);
        assertNotNull(army.forced.get("a"), "a newer order is not removed by the old one finishing");
        LeaderArmy.forcedDone("a", army.forced.get("a").id());
        assertNull(army.forced.get("a"));
        army.members.put("d", 1); army.members.put("e", 1);
        Map<String, SplashClusters.Member> here = new TreeMap<>();
        here.put("a", new SplashClusters.Member("A", "w", 0, 64, 0, true));
        here.put("b", new SplashClusters.Member("B", "w", 1, 64, 0, true));
        here.put("d", new SplashClusters.Member("D", "w", 0.5, 64, 1, false));
        here.put("e", new SplashClusters.Member("E", "w", 20, 64, 0, true));
        assertEquals(4, army.force(Ceremony.Forced.SPLASH, SquadScope.of(1), here));
        long throwers = Set.of("a", "b", "d").stream().filter(k -> army.forced.get(k).role() == SplashClusters.Role.FEET).count();
        assertEquals(1, throwers, "three soldiers close together: one potion");
        assertEquals(SplashClusters.Role.SKIP, army.forced.get("d").role(), "the one without a potion never throws");
        assertEquals(SplashClusters.Role.SOLO, army.forced.get("e").role(), "a soldier on its own throws by its habit");

        int auxiliary = Squad.auxiliaryPool("wemmbu");
        army.members.put("wemmbu", auxiliary);
        army.members.put("seventh", 7);
        assertEquals(1, OrderFixtures.force(army, Ceremony.Forced.STEALTH, SquadScope.of(auxiliary), Set.of("wemmbu", "seventh")));
        assertTrue(army.forced.containsKey("wemmbu"));
        assertFalse(army.forced.containsKey("seventh"), "slot 71 must not also select slot 7");
    }

    @Test void equipRowIsPerSquadAndThePresetSetsItStripped() {
        var army = LeaderArmy.nul();
        army.equips[3] = Ceremony.Equip.STRIPPED;
        army.equips[5] = new Ceremony.Equip(false, Ceremony.Hold.EMPTY, Ceremony.Hold.TOTEM);
        LeaderArmyFile.load(wrap(army.file.json()));
        assertEquals(Ceremony.Equip.STRIPPED, LeaderArmy.nul().equip(3));
        assertEquals(new Ceremony.Equip(false, Ceremony.Hold.EMPTY, Ceremony.Hold.TOTEM), LeaderArmy.nul().equip(5));
        assertEquals(Ceremony.Equip.DEFAULT, LeaderArmy.nul().equip(1));
        assertEquals(new Ceremony.Equip(true, Ceremony.Hold.DEFAULT, Ceremony.Hold.DEFAULT), Ceremony.Equip.DEFAULT.set("armor", "off"));
        assertNull(Ceremony.Equip.DEFAULT.set("armor", "maybe"));
        assertEquals(Ceremony.Equip.STRIPPED, Ceremony.Equip.read(Ceremony.Equip.STRIPPED.json()));
        assertEquals(List.of("armor", "off", "main", "empty", "off", "empty"), Ceremony.Equip.STRIPPED.args());
        assertTrue(Ceremony.Equip.STRIPPED.handsEmpty());
        assertEquals(2, Ceremony.Forced.values().length, "即时指令 = 喷隐身 / 一键预设 only");
    }

    private static JsonObject wrap(JsonObject army) {
        JsonObject root = new JsonObject(), all = new JsonObject();
        all.add("null", army);
        root.add(LeaderArmy.KEY, all);
        return root;
    }

    @Test void reconfigureAdoptsPosturesButPreservesLiveSquadMembers() {
        var army = LeaderArmy.nul();
        army.members.put("local", 4);
        var source = army.file.json();
        JsonObject cer = new JsonObject(); cer.add("4", RAISE.json()); source.add("ceremonies", cer);
        JsonObject eq = new JsonObject(); eq.add("4", SWORD_SHIELD.json()); source.add("equips", eq);
        source.getAsJsonObject("members").addProperty("remote", 6);
        LeaderArmy.reconfigure(wrap(source));
        assertSame(army, LeaderArmy.nul());
        assertEquals(RAISE, army.ceremony(4));
        assertEquals(SWORD_SHIELD, army.equip(4));
        assertEquals(4, army.members.get("local")); assertFalse(army.members.containsKey("remote"));
    }

    @Test void configProjectionCarriesCeremoniesAndPickerMemory() {
        var world = json("{\"leaderOrders\":{\"null\":{\"ceremonies\":{\"2\":" + RAISE.json() + "},\"members\":{\"a-body\":4}}},"
                + "\"strikeSettings\":{\"u\":{\"ceremonySquads\":\"1,2\",\"actionSquads\":\"all\"}}}");
        var portable = ConfigProjection.extract(world);
        assertFalse(portable.toString().contains("a-body"), "members are not shared");
        assertTrue(portable.toString().contains("ceremonies"), portable.toString());
        assertTrue(portable.toString().contains("ceremonySquads") && portable.toString().contains("actionSquads"), "the remembered squad picks are panel settings");
    }
}
