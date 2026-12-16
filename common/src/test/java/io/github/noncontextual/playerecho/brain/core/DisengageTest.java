package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 审计 D2：搭路中丢了目标，搭完（目标仍没有）再脱离一次；中途重新有目标作废 */
class DisengageTest {
    @Test
    void lostWhileBridgingDisengagesAfterTheBridge() {
        Disengage d = new Disengage();
        assertFalse(d.tick(false, true, false));
        assertFalse(d.tick(true, false, true), "丢目标那一 tick 在搭路：先不脱离");
        assertFalse(d.tick(false, false, true), "还在搭");
        assertTrue(d.tick(false, false, false), "搭完：脱离");
        assertFalse(d.tick(false, false, false), "只一次");
    }

    @Test
    void plainLossDisengagesAtOnceAndReacquireCancels() {
        Disengage d = new Disengage();
        assertTrue(d.tick(true, false, false));
        assertFalse(d.tick(true, false, true));
        assertFalse(d.tick(false, true, false), "又有了目标：作废");
        assertFalse(d.tick(true, true, false));
        assertFalse(d.tick(false, false, false), "没丢过就不脱离");
    }
}
