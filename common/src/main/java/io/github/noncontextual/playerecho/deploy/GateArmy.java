package io.github.noncontextual.playerecho.deploy;

import java.util.Set;
import java.util.UUID;

public interface GateArmy {
    public String faction();
    public String label();
    UUID leader();
    GateRules gateRules();
    String tntRefusal();
    int stagedPending(Set<Integer> squads);
}
