package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.BotUnit;

public interface GtScope {
    void playerecho$radius(double blocks);

    static void pin(BotUnit unit, double blocks) {
        ((GtScope) (Object) unit.combatScope).playerecho$radius(blocks);
    }
}
