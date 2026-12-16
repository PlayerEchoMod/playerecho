package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.mace.FlightContinuation;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Reuse the real Brain continuation mounts to keep ordinary-return preview out of rescue ownership. */
class FollowReturnReflexContinuationTest {
    @Test void continuationOwnerAndItsVoidRescueAreNotReclassifiedAsOrdinaryTaskRecovery() {
        var host = new FlightContinuationMountTest.Host(FlightContinuation.Source.AIR);
        var brain = new Brain(host);
        for (int tick = 0; tick <= 4; tick++) brain.tick(tick, new long[6], false);
        assertTrue(host.continuation.active());
        host.defendOnly = true;
        brain.tick(5, new long[6], false);
        assertFalse(host.slot.returnRecovery(host.s), "continuation keeps its own return and rescue lifecycle");
        assertFalse(host.slot.state().contains("taskRecover"));
        host.voidHazard = true;
        for (int tick = 6; tick < 40 && host.continuation.active(); tick++) {
            brain.tick(tick, new long[6], false);
            host.assertBody();
        }
        assertFalse(host.continuation.active(), "real accepted rescue must still release the old continuation owner");
        assertFalse(host.slot.busy());
        assertTrue(host.grants.stream().anyMatch(i -> i.has(Channel.LOOK) && ((SkillRun) i.owner()).skill.id().equals(host.descend.id())));
        assertTrue(host.grants.stream().anyMatch(i -> i.has(Channel.MOVE_PLANAR) && ((SkillRun) i.owner()).skill.id().equals(host.descend.id())));
    }
}
