package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.deploy.DeploymentClaims;
import io.github.noncontextual.playerecho.deploy.PearlRecord;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DeploymentClaimsTest {
    private static final String OWNER = "00000000-0000-0000-0000-000000000001";
    private static final String LIFE = "00000000-0000-0000-0000-000000000002";
    private static final DeploymentClaims.Unit UNIT = new DeploymentClaims.Unit("soldier", LIFE);

    private static JsonObject record(String name, String life, String state) {
        var record = new JsonObject(); record.addProperty("owner", OWNER); record.addProperty("state", state);
        var member = new JsonObject(); member.addProperty("name", name); member.addProperty("life", life);
        var members = new JsonArray(); members.add(member); record.add("members", members);
        return record;
    }

    private static void add(JsonObject root, String key, String id, JsonObject record) {
        if (!(root.get(key) instanceof JsonObject)) root.add(key, new JsonObject());
        root.getAsJsonObject(key).add(id, record);
    }

    /** DEP1206 B1：绑定只是预定，发射前不占兵（旧冻结名单同样） */
    @Test void bindingWithoutAnActiveClaimIsIgnoredWithoutChangingTheSave() {
        var root = new JsonObject(); add(root, DeploymentClaims.PEARL_KEY, "old-rod", record("soldier", LIFE, "bound"));
        String saved = root.toString();
        assertFalse(DeploymentFixtures.reserved(root, UNIT, Squad.COUNT));
        assertTrue(DeploymentClaims.read(root, Squad.COUNT).isEmpty());
        assertEquals(saved, root.toString());
        assertFalse(root.has(DeploymentClaims.BATCH_KEY));
    }

    /** DEP1206 裁决 5：号角分配与竿绑定都不锁兵，同一名兵可以同时在两份分配里，谁先触发谁带走 */
    @Test void preparedAssignmentsDoNotLockUnits() {
        var root = new JsonObject(); add(root, DeploymentClaims.PEARL_KEY, "rod", record("soldier", LIFE, "bound"));
        var batch = record("soldier", LIFE, "prepared"); batch.addProperty("kind", "stealth");
        add(root, DeploymentClaims.BATCH_KEY, "horn", batch);
        assertTrue(DeploymentClaims.read(root, Squad.COUNT).isEmpty());
        assertFalse(DeploymentFixtures.reserved(root, UNIT, Squad.COUNT));
    }

    @Test void matchingLifeIsProtectedAcrossTransportsEvenDuringRebind() {
        var root = new JsonObject(); add(root, DeploymentClaims.PEARL_KEY, "rod", record("soldier", LIFE, "bound"));
        var batch = record("soldier", LIFE, "concealed"); batch.addProperty("kind", "stealth");
        add(root, DeploymentClaims.BATCH_KEY, "horn", batch);
        assertEquals("stealth", DeploymentFixtures.conflict(root, Set.of(UNIT), "pearl", "rod", Squad.COUNT).kind());
        assertNull(DeploymentFixtures.conflict(root, Set.of(UNIT), "stealth", "horn", Squad.COUNT));
    }

    @Test void everyStealthTransportPhaseReservesTheSameLifeUntilItsMemberCompletes() {
        for (String state : Set.of("warming", "landing", "landed", "revealing")) {
            var root = new JsonObject(); var batch = record("soldier", LIFE, state);
            batch.addProperty("kind", "stealth");
            add(root, DeploymentClaims.BATCH_KEY, "horn", batch);
            assertEquals("stealth", DeploymentFixtures.conflict(root, Set.of(UNIT), "pearl", "rod", Squad.COUNT).kind(), state);
            batch.getAsJsonArray("members").get(0).getAsJsonObject().addProperty("done", true);
            assertFalse(DeploymentFixtures.reserved(root, UNIT, Squad.COUNT), state);
            batch.getAsJsonArray("members").get(0).getAsJsonObject().remove("done");
            batch.addProperty("interrupted", true);
            assertFalse(DeploymentFixtures.reserved(root, UNIT, Squad.COUNT), "DEP1206 B1: an interrupted batch no longer holds its units: " + state);
        }
    }

    @Test void oldLifeDoesNotReserveNewSoldierWithSameName() {
        var root = new JsonObject(); add(root, DeploymentClaims.PEARL_KEY, "rod", record("soldier", LIFE, "bound"));
        assertFalse(DeploymentFixtures.reserved(root, new DeploymentClaims.Unit("soldier", "00000000-0000-0000-0000-000000000003"), Squad.COUNT));
    }

    @Test void completedMembersAndCancelledTasksReleaseClaims() {
        var root = new JsonObject(); var rod = record("soldier", LIFE, "bound");
        rod.getAsJsonArray("members").get(0).getAsJsonObject().addProperty("done", true);
        add(root, DeploymentClaims.PEARL_KEY, "rod", rod);
        assertFalse(DeploymentFixtures.reserved(root, UNIT, Squad.COUNT));
        var batch = record("soldier", LIFE, "landed"); batch.addProperty("kind", "stealth");
        add(root, DeploymentClaims.BATCH_KEY, "horn", batch);
        assertTrue(DeploymentFixtures.reserved(root, UNIT, Squad.COUNT));
        batch.addProperty("state", "cancelled");
        assertFalse(DeploymentFixtures.reserved(root, UNIT, Squad.COUNT));
    }

    @Test void malformedRecordsDoNotThrowOrProduceClaims() {
        var root = new JsonObject(); var batch = record("soldier", LIFE, "prepared"); batch.addProperty("kind", "stealth");
        batch.getAsJsonArray("members").add(batch.getAsJsonArray("members").get(0).deepCopy());
        add(root, DeploymentClaims.BATCH_KEY, "duplicate", batch);
        add(root, DeploymentClaims.PEARL_KEY, "bad", record("soldier", "invalid-life", "bound"));
        root.getAsJsonObject(DeploymentClaims.BATCH_KEY).addProperty("wrong-shape", true);
        assertTrue(DeploymentClaims.read(root, Squad.COUNT).isEmpty());
    }

    @Test void unknownKindsAndStatesCannotClaimUnits() {
        var root = new JsonObject(); var batch = record("soldier", LIFE, "prepared"); batch.addProperty("kind", "unknown");
        add(root, DeploymentClaims.BATCH_KEY, "batch", batch);
        assertFalse(DeploymentFixtures.reserved(root, UNIT, Squad.COUNT));
        batch.addProperty("kind", "glide"); batch.addProperty("state", "enroute");
        assertTrue(DeploymentFixtures.reserved(root, UNIT, Squad.COUNT));
        batch.addProperty("state", "complete");
        assertFalse(DeploymentFixtures.reserved(root, UNIT, Squad.COUNT));
    }

    @Test void waitingRecallClaimsOnlyItsOriginalLifeAndReleasesOnInterruption() {
        var root = new JsonObject(); var batch = record("soldier", LIFE, "waiting"); batch.addProperty("kind", "glide");
        add(root, DeploymentClaims.BATCH_KEY, "call", batch);
        assertTrue(DeploymentFixtures.reserved(root, UNIT, Squad.COUNT));
        assertFalse(DeploymentFixtures.reserved(root, new DeploymentClaims.Unit("soldier", OWNER), Squad.COUNT));
        assertNull(DeploymentFixtures.conflict(root, Set.of(UNIT), "glide", "call", Squad.COUNT));
        batch.addProperty("kind", "stealth");
        assertFalse(DeploymentFixtures.reserved(root, UNIT, Squad.COUNT));
        batch.addProperty("kind", "glide"); batch.addProperty("state", "interrupted");
        assertFalse(DeploymentFixtures.reserved(root, UNIT, Squad.COUNT));
    }

    /** pearl_crew §2：v2 绑定只记编队号，绑定时不占兵；发射后解析出的名单照旧占用，队员不算兵 */
    @Test void v2BindingClaimsOnlyItsResolvedBotsAfterLaunch() {
        var root = new JsonObject(); var rod = new JsonObject();
        rod.addProperty("v", 2); rod.addProperty("owner", OWNER); rod.addProperty("state", "bound");
        var squads = new JsonArray(); squads.add(3); rod.add("squads", squads);
        var crew = new JsonArray(); crew.add("00000000-0000-0000-0000-000000000009"); rod.add("crew", crew);
        add(root, DeploymentClaims.PEARL_KEY, "rod", rod);
        assertTrue(DeploymentClaims.read(root, Squad.COUNT).isEmpty());
        assertFalse(DeploymentFixtures.reserved(root, UNIT, Squad.COUNT));
        rod.add("members", PearlRecord.resolve(java.util.List.of("soldier"), name -> false, name -> LIFE,
                java.util.List.of(java.util.UUID.fromString("00000000-0000-0000-0000-000000000009"))));
        rod.addProperty("state", "sending"); rod.addProperty("world", "minecraft:overworld");
        rod.addProperty("x", 0); rod.addProperty("y", 100); rod.addProperty("z", 0);
        rod.addProperty("cursor", 0); rod.addProperty("batch", 2); rod.addProperty("gap", 20);
        for (var member : PearlRecord.members(rod)) { member.addProperty("vx", 0); member.addProperty("vz", 0); }
        assertEquals(1, DeploymentClaims.read(root, Squad.COUNT).size());
        assertTrue(DeploymentFixtures.reserved(root, UNIT, Squad.COUNT));
    }
}
