package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.core.Situations;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.SituationRows;
import io.github.noncontextual.playerecho.brain.data.PickupRequests;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.TestInstanceFactoryContext;
import org.junit.jupiter.api.extension.TestInstancePreConstructCallback;

public final class SituationTestWiring implements TestInstancePreConstructCallback {
    @Override
    public void preConstructTestInstance(TestInstanceFactoryContext factory, ExtensionContext context) {
        Situations.wire(() -> SituationRows.parse(ContentRegistry.get().situations), (snapshot, busy) -> PickupRequests.get().wantedNearby(snapshot, busy));
    }
}
