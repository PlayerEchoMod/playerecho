package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock;
import io.github.noncontextual.playerecho.unit.ShulkerProbe;
import io.github.noncontextual.playerecho.unit.SupplyJobs;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import io.github.noncontextual.playerecho.unit.Placement;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class SupplyRecordTest {
    static final SupplyJobs.IdentityValidator VALID = squad -> squad < io.github.noncontextual.playerecho.army.Squad.COUNT;
    final String id=UUID.randomUUID().toString(),actor=UUID.randomUUID().toString(),life=UUID.randomUUID().toString();
    JsonObject record() {
        var o=new JsonObject();o.addProperty("id",id);o.addProperty("actor",actor);o.addProperty("life",life);o.addProperty("state","active");
        o.addProperty("world","minecraft:overworld");o.addProperty("item","minecraft:blue_shulker_box");
        o.addProperty("x",1);o.addProperty("y",64);o.addProperty("z",2);o.addProperty("ax",.5);o.addProperty("ay",64);o.addProperty("az",.5);
        o.addProperty("source",9);o.addProperty("destination",2);o.addProperty("resource",5);o.addProperty("rank","SOLDIER");o.addProperty("owner","");o.addProperty("born",14L);o.addProperty("seed",18L);o.addProperty("squad",1);
        o.addProperty("rankFaction", "null");
        o.addProperty("army", "null");
        SupplyJobs.writeOrigin(o, new io.github.noncontextual.playerecho.unit.Origin("null"));
        var tree = new JsonObject();
        tree.add("tier", new JsonObject());
        o.add("resolved", tree);
        o.add("spec", SupplyJobs.specJson(new UnitSpec("soldier", "troop:null_soldier.spoke", "Gtx", Placement.single(null),
                java.util.Map.of(), java.util.Map.of(), null, java.util.List.of(), "null", null)));
        return o;
    }
    @Test void acceptsRetiredRecordsAndKeepsUnrecognizedFields() {
        var o=record();o.addProperty("future",17);var task=SupplyJobs.parse(id,actor,life,o,VALID);
        assertNotNull(task);assertTrue(task.active());assertEquals(17,task.raw().get("future").getAsInt());
        o.addProperty("state","retired");assertFalse(SupplyJobs.parse(id,actor,life,o,VALID).active());
    }
    @Test void abandonedRecordsParseButAreNotActiveAndUnknownStatesStayRejected() {
        var o=record();o.addProperty("state","abandoned");o.addProperty("reason","away");
        var task=SupplyJobs.parse(id,actor,life,o,VALID);
        assertNotNull(task);assertFalse(task.active());assertEquals("away",task.raw().get("reason").getAsString());
        o.addProperty("state","paused");assertNull(SupplyJobs.parse(id,actor,life,o,VALID));
    }
    /** BF1210：人物规格的类别习惯（字符串）要能写进、读回补给记录（bf_short：LettuceK 49 次「Invalid supply job」） */
    @Test void personSpecWithCategoricalHabitsRoundTrips() {
        var o = record();
        var seat = new Placement(null, false, null, null, new Placement.Seat(false, false, "person:LettuceK.law_leader", null), false, false);
        var spec = SupplyJobs.specJson(new UnitSpec("commander", "person:LettuceK.law_leader", "LettuceK", seat,
                java.util.Map.of("heal.jump", "false", "aim.speed", 0.9), java.util.Map.of(), null, java.util.List.of(), "law", null));
        o.add("spec", spec);
        var habits = spec.getAsJsonObject("habits");
        var task=SupplyJobs.parse(id,actor,life,o,VALID);
        assertNotNull(task);
        var back=task.spec();
        assertNull(back.placement().address());
        assertNull(back.placement().bot());
        assertEquals("person:LettuceK.law_leader", back.placement().account());
        assertEquals("false",back.habits().get("heal.jump"));
        assertEquals(0.9,((Number) back.habits().get("aim.speed")).doubleValue(),1e-12);
        habits.add("bad",new JsonObject());assertNull(SupplyJobs.parse(id,actor,life,o,VALID),"nested values stay rejected");
    }
    /** design/player_layer_1213.md §3 P5d：自建打法的偏好倍率与熟练度引用随规格写进、读回补给记录；没有的不写这一项 */
    @Test void customStylePrefsAndProficiencyRoundTrip() {
        var spec = new io.github.noncontextual.playerecho.unit.UnitSpec("null/default/soldier", "troop:null_soldier.spoke", "Gtwire",
                io.github.noncontextual.playerecho.unit.Placement.single("custom:7"), java.util.Map.of("invisibility.renew", 1.0), java.util.Map.of("engage.melee", 2.0),
                "custom:3", java.util.List.of("underscoreCannon"), "null", null);
        var o=record();o.add("spec",SupplyJobs.specJson(spec));
        var back=SupplyJobs.parse(id,actor,life,o,VALID).spec();
        assertEquals(spec,back);
        var empty = new io.github.noncontextual.playerecho.unit.UnitSpec("soldier", "troop:null_soldier.spoke", "Gtx", io.github.noncontextual.playerecho.unit.Placement.single(null),
                java.util.Map.of(), java.util.Map.of(), null, java.util.List.of(), null, null);
        assertFalse(SupplyJobs.specJson(empty).has("prefs"));
        assertFalse(SupplyJobs.specJson(empty).has("proficiency"));
        o.getAsJsonObject("spec").getAsJsonObject("prefs").addProperty("engage.melee",-1);assertNull(SupplyJobs.parse(id,actor,life,o,VALID),"negative multiplier rejected");
    }
    /** BF1210：召唤的首领 / 单人规格 person = null（BossSummons），写成 JSON null 也要读得回、还原成 null */
    @Test void summonedLeaderSpecWithoutPersonRoundTrips() {
        var o = record();
        var seat = new Placement(null, false, null, null, new Placement.Seat(true, false, null, null), false, false);
        o.add("spec", SupplyJobs.specJson(new UnitSpec("commander", "person:LettuceK.law_leader", "LettuceK", seat,
                java.util.Map.of(), java.util.Map.of(), null, java.util.List.of(), "law", null)));
        var task=SupplyJobs.parse(id,actor,life,o,VALID);
        assertNotNull(task);
        assertNull(task.spec().placement().account());
    }
    @Test void rejectsIdentitySubstitution() {
        assertNull(SupplyJobs.parse(id,UUID.randomUUID().toString(),life,record(),VALID));
        assertNull(SupplyJobs.parse(id,actor,UUID.randomUUID().toString(),record(),VALID));
    }
    @Test void rejectsFractionalCoordinatesAndInvalidSlots() {
        var o=record();o.addProperty("x",1.5);assertNull(SupplyJobs.parse(id,actor,life,o,VALID));
        o=record();o.addProperty("destination",9);assertNull(SupplyJobs.parse(id,actor,life,o,VALID));
        o=record();o.addProperty("source",-1);assertNull(SupplyJobs.parse(id,actor,life,o,VALID));
    }
    @Test void rejectsNonNumericCoordinatesAndMissingMetadata() {
        var o=record();o.addProperty("ax","0.5");assertNull(SupplyJobs.parse(id,actor,life,o,VALID));
        o=record();o.remove("seed");assertNull(SupplyJobs.parse(id,actor,life,o,VALID));
        o=record();o.addProperty("squad",io.github.noncontextual.playerecho.army.Squad.COUNT);assertNull(SupplyJobs.parse(id,actor,life,o,VALID));
    }
    @Test void savedJobsSkipCorruptSiblingsWithoutRemovingTheirRecords() {
        var previous = WorldState.root().get("supplyJobs");
        var saved = new JsonObject();
        var savedActor = new JsonObject();
        var savedLife = new JsonObject();
        String wrongShape = UUID.randomUUID().toString();
        String badState = UUID.randomUUID().toString();
        var malformed = record();
        malformed.addProperty("id", badState);
        malformed.addProperty("state", "unknown");
        savedLife.add(id, record());
        savedLife.addProperty(wrongShape, false);
        savedLife.add(badState, malformed);
        saved.add(actor, savedActor);
        savedActor.add(life, savedLife);
        SupplyJobs.wireIdentity(VALID);
        try {
            WorldState.root().add("supplyJobs", saved);
            assertEquals(java.util.List.of(id), SupplyJobs.tasks(actor, life).stream().map(SupplyJobs.Task::id).toList());
            assertNull(SupplyJobs.get(actor, life, wrongShape));
            assertNull(SupplyJobs.get(actor, life, badState));
            assertNotNull(SupplyJobs.get(actor, life, id));
            assertEquals(3, savedLife.size());
            savedActor.addProperty(life, false);
            assertTrue(SupplyJobs.tasks(actor, life).isEmpty());
            assertFalse(savedActor.get(life).getAsBoolean());
        } finally {
            if (previous == null) WorldState.root().remove("supplyJobs");
            else WorldState.root().add("supplyJobs", previous);
        }
    }
    @Test void preservesOldResourceIdsAndAcceptsTheSeparateFlightDemandWithoutRenumbering(){
        for(int resource=0;resource<=ShulkerRestock.STASH;resource++){
            var o=record();o.addProperty("resource",resource);var task=SupplyJobs.parse(id,actor,life,o,VALID);
            assertNotNull(task,"resource "+resource);assertEquals(resource,task.resource());
            assertEquals(resource,task.raw().get("resource").getAsInt());
        }
        assertEquals(8,ShulkerProbe.FLIGHT_FIREWORK);
        // 11-07：经验瓶接在后面（修甲取盒里的瓶），旧编号不动
        assertEquals(9,ShulkerProbe.XP_BOTTLE);
        // 11-15 晚末影箱补给接在后面（金苹果等），旧编号不动；「下一个没登记的编号」跟着 RESOURCE_COUNT 走
        assertTrue(ShulkerProbe.RESOURCE_COUNT>=10);
        assertEquals(17,ShulkerRestock.STASH);
        var invalid=record();
        for(int resource=18;resource<=Integer.SIZE;resource++){
            invalid.addProperty("resource",resource);
            boolean registered=java.util.Arrays.binarySearch(ShulkerProbe.SHULKER_KINDS,resource)>=0;
            assertEquals(registered,SupplyJobs.parse(id,actor,life,invalid,VALID)!=null,"resource "+resource);
        }
        invalid.addProperty("resource",8.5);assertNull(SupplyJobs.parse(id,actor,life,invalid,VALID));
    }

    @Test void frozenPlacementAndModifiersSurviveAChangedDefinition() {
        var o = record();
        var items = new JsonObject();
        items.addProperty("minecraft:arrow", 7);
        var address = new Placement.Address("mixed", UUID.randomUUID(), 2, "lead", 0);
        var seat = new Placement(address, false, "custom:7", UUID.randomUUID(),
                new Placement.Seat(true, false, null, items), false, false);
        var unit = new UnitSpec("soldier", "troop:null_soldier.spoke", "Gtx", seat, java.util.Map.of("tier.base", 2.0),
                java.util.Map.of(), "custom:4", java.util.List.of("underscoreCannon"), "null",
                new UnitSpec.Modifiers(1, java.util.Map.of("tier.aim", -1)));
        o.addProperty("rankFaction", "null");
        o.addProperty("army", "null");
        SupplyJobs.writeOrigin(o, new io.github.noncontextual.playerecho.unit.Origin("null"));
        o.add("spec", SupplyJobs.specJson(unit));
        var tree = new JsonObject();
        tree.add("tier", new JsonObject());
        o.add("resolved", tree);
        var task = SupplyJobs.parse(id, actor, life, o, VALID);
        assertNotNull(task);
        assertEquals(unit, task.spec());
        o.getAsJsonObject("spec").remove("placement");
        assertNull(SupplyJobs.parse(id, actor, life, o, VALID));
        assertEquals(seat, task.spec().placement());
    }
}
