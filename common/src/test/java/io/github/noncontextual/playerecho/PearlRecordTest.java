package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.deploy.PearlRecord;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PearlRecordTest {
    private static JsonObject bound() {
        return JsonParser.parseString("{\"v\":2,\"squads\":[1],\"crew\":[],\"owner\":\"00000000-0000-0000-0000-000000000001\",\"state\":\"bound\",\"members\":[{\"name\":\"_slicee\",\"life\":\"00000000-0000-0000-0000-000000000002\"}]}").getAsJsonObject();
    }

    @Test void boundSnapshotDoesNotNeedFlightFields() { assertTrue(PearlRecord.valid(bound(), Squad.COUNT)); }

    @Test void rejectsBrokenShapeAndIdentity() {
        for (String key : new String[]{"owner", "state", "members"}) {
            JsonObject record = bound(); record.add(key, new JsonObject()); assertFalse(PearlRecord.valid(record, Squad.COUNT), key);
        }
        JsonObject record = bound(); record.getAsJsonArray("members").get(0).getAsJsonObject().addProperty("life", "same-name-is-not-an-identity");
        assertFalse(PearlRecord.valid(record, Squad.COUNT));
    }

    @Test void rejectsDuplicateMembersAndMalformedDoneFlag() {
        JsonObject record = bound(); record.getAsJsonArray("members").add(record.getAsJsonArray("members").get(0).deepCopy());
        assertFalse(PearlRecord.valid(record, Squad.COUNT));
        record = bound(); record.getAsJsonArray("members").get(0).getAsJsonObject().addProperty("done", "false");
        assertFalse(PearlRecord.valid(record, Squad.COUNT));
    }

    @Test void sendingRequiresFiniteOriginVelocityAndBoundedProgress() {
        JsonObject record = bound(); record.addProperty("state", "sending"); record.addProperty("world", "minecraft:overworld");
        record.addProperty("x", 0); record.addProperty("y", 128); record.addProperty("z", 0);
        record.addProperty("cursor", 0); record.addProperty("batch", 1); record.addProperty("gap", 20);
        JsonObject member = record.getAsJsonArray("members").get(0).getAsJsonObject(); member.addProperty("vx", 0); member.addProperty("vz", 0);
        assertTrue(PearlRecord.valid(record, Squad.COUNT));
        assertEquals(-1, PearlRecord.vertical(member));
        member.addProperty("vy", -.75); assertTrue(PearlRecord.valid(record, Squad.COUNT)); assertEquals(-.75, PearlRecord.vertical(member));
        for (double bad : new double[]{Double.NaN, Double.POSITIVE_INFINITY, .1, -5}) {
            member.addProperty("vy", bad); assertFalse(PearlRecord.valid(record, Squad.COUNT));
        }
        member.addProperty("vy", -.75);
        record.addProperty("cursor", 2); assertFalse(PearlRecord.valid(record, Squad.COUNT));
        record.addProperty("cursor", 0); member.addProperty("vx", Double.NaN); assertFalse(PearlRecord.valid(record, Squad.COUNT));
        member.addProperty("vx", 0); record.addProperty("gap", 0); assertFalse(PearlRecord.valid(record, Squad.COUNT));
    }

    @Test void savedHemisphereAndLegacyVerticalRemainValidWithoutReprojection() {
        JsonObject record=bound();record.addProperty("state","sending");record.addProperty("world","minecraft:overworld");
        record.addProperty("x",0);record.addProperty("y",65);record.addProperty("z",0);
        record.addProperty("cursor",0);record.addProperty("batch",1);record.addProperty("gap",20);
        var member=record.getAsJsonArray("members").get(0).getAsJsonObject();
        member.addProperty("vx",1.49);member.addProperty("vz",0);member.addProperty("vy",-.1);
        String before=record.toString();assertTrue(PearlRecord.valid(record, Squad.COUNT));assertEquals(-.1,PearlRecord.vertical(member));
        assertEquals(before,record.toString(),"old submitted origin and velocity must not be rewritten");
        member.remove("vy");assertTrue(PearlRecord.valid(record, Squad.COUNT));assertEquals(-1,PearlRecord.vertical(member));
    }
    @Test void malformedReadHelpersNeverCastInvalidFields() {
        JsonObject record = bound(); record.add("state", new JsonObject()); record.addProperty("members", 4);
        assertEquals("", PearlRecord.text(record, "state")); assertTrue(PearlRecord.members(record).isEmpty()); assertFalse(PearlRecord.done(record));
    }

    // ---- v2：按编队号 + 队员绑定，发射时取兵（pearl_crew §2，AC-PEARL-CREW-2） ----

    private static final String CREW = "00000000-0000-0000-0000-000000000009";

    private static JsonObject v2() {
        return JsonParser.parseString("{\"v\":2,\"owner\":\"00000000-0000-0000-0000-000000000001\",\"state\":\"bound\",\"original\":{},"
                + "\"squads\":[3,28],\"crew\":[\"" + CREW + "\"]}").getAsJsonObject();
    }

    private static void flight(JsonObject record) {
        record.addProperty("state", "sending"); record.addProperty("world", "minecraft:overworld");
        record.addProperty("x", 0); record.addProperty("y", 128); record.addProperty("z", 0);
        record.addProperty("cursor", 0); record.addProperty("batch", 1); record.addProperty("gap", 20);
        for (JsonObject member : PearlRecord.members(record)) { member.addProperty("vx", 0); member.addProperty("vz", 0); }
    }

    @Test void v2BoundRecordNeedsNoMembers() {
        JsonObject record = v2();
        assertTrue(PearlRecord.v2(record) && PearlRecord.valid(record, Squad.COUNT));
        assertEquals(List.of(3, 28), PearlRecord.squads(record));
        assertEquals(List.of(UUID.fromString(CREW)), PearlRecord.crew(record));
        record.add("squads", new com.google.gson.JsonArray()); assertTrue(PearlRecord.valid(record, Squad.COUNT), "crew-only binding");
        record.add("crew", new com.google.gson.JsonArray()); assertFalse(PearlRecord.valid(record, Squad.COUNT), "nothing selected");
    }

    @Test void v2RejectsBrokenTargets() {
        for (String squads : new String[]{"[" + Squad.COUNT + "]", "[-1]", "[3,3]", "[1.5]", "[\"3\"]", "4"}) {
            JsonObject record = v2(); record.add("squads", JsonParser.parseString(squads)); assertFalse(PearlRecord.valid(record, Squad.COUNT), squads);
        }
        for (String crew : new String[]{"[\"not-a-uuid\"]", "[\"" + CREW + "\",\"" + CREW + "\"]", "[7]"}) {
            JsonObject record = v2(); record.add("crew", JsonParser.parseString(crew)); assertFalse(PearlRecord.valid(record, Squad.COUNT), crew);
        }
        JsonObject record = v2(); record.addProperty("v", 3); assertFalse(PearlRecord.valid(record, Squad.COUNT));
        record = v2(); record.remove("crew"); assertFalse(PearlRecord.valid(record, Squad.COUNT));
    }

    @Test void v2ReadsPersonalSquadSlotsAndTheLegacyPoolReference() {
        int auxiliary = Squad.auxiliaryPool("Wemmbu");
        assertTrue(auxiliary >= Long.SIZE);
        JsonObject record = v2();
        record.add("squads", JsonParser.parseString("[36," + Squad.AUXILIARIES + "," + auxiliary + "]"));
        assertTrue(PearlRecord.valid(record, Squad.COUNT), "old bound rods must remain readable for rebind");
        assertEquals(List.of(36, Squad.AUXILIARIES, auxiliary), PearlRecord.squads(record));
    }

    @Test void launchResolvesTheSquadsAtThatMomentAndSkipsClaimedOrNotReady() {
        String life = "00000000-0000-0000-0000-000000000002";
        var first = PearlRecord.resolve(List.of("a", "b"), name -> false, name -> life, List.of());
        assertEquals(2, first.size());
        // 绑定之后补进同一编队的兵，发射时就在里面
        var later = PearlRecord.resolve(List.of("a", "b", "c"), name -> false, name -> life, List.of());
        assertEquals(List.of("a", "b", "c"), later.asList().stream().map(row -> row.getAsJsonObject().get("name").getAsString()).toList());
        // 被别的投送 / 隐身批次占着的、还没上线（life = null）的不进这批
        var busy = PearlRecord.resolve(List.of("a", "b", "c"), name -> name.equals("b"), name -> name.equals("c") ? null : life, Set.of(UUID.fromString(CREW)));
        assertEquals(2, busy.size());
        assertEquals("a", busy.get(0).getAsJsonObject().get("name").getAsString());
        assertEquals(CREW, busy.get(1).getAsJsonObject().get("player").getAsString(), "crew follow the bots");
        assertTrue(PearlRecord.resolve(List.of(), name -> false, name -> life, List.of()).isEmpty());
    }

    @Test void resolvedV2RecordWithPlayersIsAValidFlight() {
        JsonObject record = v2();
        record.add("members", PearlRecord.resolve(List.of("_slicee"), name -> false, name -> "00000000-0000-0000-0000-000000000002", List.of(UUID.fromString(CREW))));
        flight(record);
        assertTrue(PearlRecord.valid(record, Squad.COUNT));
        JsonObject player = PearlRecord.members(record).get(1);
        assertTrue(PearlRecord.player(player) && !PearlRecord.player(PearlRecord.members(record).get(0)));
        player.addProperty("pearl", "00000000-0000-0000-0000-000000000003");
        assertFalse(PearlRecord.valid(record, Squad.COUNT), "player pearls are vanilla pearls, never tracked as flights");
        player.remove("pearl"); player.remove("vx");
        assertFalse(PearlRecord.valid(record, Squad.COUNT), "unsent player still needs its scatter velocity");
        player.addProperty("done", true);
        assertTrue(PearlRecord.valid(record, Squad.COUNT));
    }
}
