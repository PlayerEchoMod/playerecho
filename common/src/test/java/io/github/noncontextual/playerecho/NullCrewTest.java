package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.army.NullCrew;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** AC-PEARL-CREW-5：队员名单（存档 nullCrew）增删与 60 秒邀请过期（design/pearl_crew.md §4） */
class NullCrewTest {
    private static final UUID LEAD = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID B = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    @AfterEach void clean() { ArmyFixtures.clearInvites(); }

    @Test void addRemoveKeepsOrderAndSince() {
        JsonObject root = new JsonObject();
        assertTrue(NullCrew.ids(root).isEmpty());
        assertFalse(root.has(NullCrew.KEY), "reading an empty roster must not write the key");
        assertTrue(NullCrew.add(root, A, "Alice", 100));
        assertTrue(NullCrew.add(root, B, "Bob", 200));
        assertFalse(NullCrew.add(root, A, "Alice2", 300), "already registered");
        assertEquals(100, root.getAsJsonObject(NullCrew.KEY).getAsJsonObject(A.toString()).get("since").getAsLong());
        assertEquals("Alice", NullCrew.name(root, A));
        assertEquals(List.of(A, B), NullCrew.ids(root));
        assertTrue(NullCrew.remove(root, A));
        assertFalse(NullCrew.remove(root, A));
        assertFalse(NullCrew.has(root, A));
        assertEquals(List.of(B), NullCrew.ids(root));
    }

    @Test void savedRosterReadsBackAndSkipsMalformedRows() {
        JsonObject root = JsonParser.parseString("{\"unitCap\":7,\"nullCrew\":{\"" + A + "\":{\"name\":\"Alice\",\"since\":1},"
                + "\"not-a-uuid\":{\"name\":\"x\"},\"" + B + "\":5}}").getAsJsonObject();
        assertEquals(List.of(A), NullCrew.ids(root));
        assertTrue(NullCrew.has(root, A));
        assertFalse(NullCrew.has(root, B));
        assertEquals(B.toString().substring(0, 8), NullCrew.name(root, B));
        assertTrue(NullCrew.add(root, B, "Bob", 2), "a malformed row is replaced by a real registration");
        assertEquals(7, root.get("unitCap").getAsInt(), "other keys untouched");
    }

    @Test void inviteExpiresAfterSixtySeconds() {
        String token = NullCrew.invite(LEAD, A, 1000);
        assertEquals(token, ArmyFixtures.pendingToken(A));
        assertNull(NullCrew.take(token, B, 1001), "someone else's token");
        assertNotNull(ArmyFixtures.pendingToken(A), "a wrong player does not burn the invite");
        assertNull(NullCrew.take(token, A, 1000 + NullCrew.INVITE_TICKS), "expired at 60 s");
        assertNull(NullCrew.take(token, A, 1001), "taken (even expired) invites are gone");

        String fresh = NullCrew.invite(LEAD, A, 2000);
        var invite = NullCrew.take(fresh, A, 2000 + NullCrew.INVITE_TICKS - 1);
        assertNotNull(invite);
        assertEquals(LEAD, invite.leader());
    }

    @Test void reInvitingReplacesTheOlderToken() {
        String first = NullCrew.invite(LEAD, A, 0);
        String second = NullCrew.invite(LEAD, A, 10);
        assertNull(NullCrew.take(first, A, 20));
        assertNotNull(NullCrew.take(second, A, 20));
    }
}
