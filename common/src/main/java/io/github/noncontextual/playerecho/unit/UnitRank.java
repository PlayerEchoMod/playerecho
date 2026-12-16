package io.github.noncontextual.playerecho.unit;

import java.util.Locale;

public final class UnitRank {
    public final String faction, key, label, naming, pathBlock;
    public final boolean vanguard, survivesToken;
    private final int index;
    private final boolean wraith;

    public UnitRank(String faction, int index, String key, String label, boolean survivesToken,
             String naming, boolean vanguard, String pathBlock, boolean wraith) {
        this.faction = faction;
        this.index = index;
        this.key = key;
        this.label = label;
        this.survivesToken = survivesToken;
        this.naming = naming;
        this.vanguard = vanguard;
        this.pathBlock = pathBlock;
        this.wraith = wraith;
    }

    public int ordinal() {
        return index;
    }

    public String name() {
        return key.toUpperCase(Locale.ROOT);
    }

    @Override
    public String toString() {
        return name();
    }

    public boolean wraith() {
        return wraith;
    }

}
