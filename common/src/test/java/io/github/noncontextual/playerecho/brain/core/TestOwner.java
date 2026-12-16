package io.github.noncontextual.playerecho.brain.core;

import java.util.ArrayList;
import java.util.List;

final class TestOwner implements IntentOwner {
    final Band band;
    final int sub;
    final int reg;
    long plan = NO_PLAN;
    final List<Intent> denied = new ArrayList<>();

    TestOwner(Band band, int reg) {
        this(band, 0, reg);
    }

    TestOwner(Band band, int sub, int reg) {
        this.band = band;
        this.sub = sub;
        this.reg = reg;
    }

    @Override
    public Band band() {
        return band;
    }

    @Override
    public int subPriority() {
        return sub;
    }

    @Override
    public int regOrder() {
        return reg;
    }

    @Override
    public void denied(Intent intent) {
        denied.add(intent);
    }

    @Override
    public long plannedAttackTick() {
        return plan;
    }
}
