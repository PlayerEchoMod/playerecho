package io.github.noncontextual.playerecho.unit;

import java.util.UUID;

public interface UnitMembership {
    String faction();
    /** 军队此刻的时期当出身（生成入口没给卡的出身时） */
    Origin birth();
    void sawAttack(int squad, long now);
    boolean hasCounter(UUID target, long now);
}
