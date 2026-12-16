package io.github.noncontextual.playerecho.brain.control;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.*;
import static org.junit.jupiter.api.Assertions.*;

/** O11 M5 执行仲裁（docs/design/movement_fit_o11.md §2.7） */
class KeyArbiterTest {
    /** 提议后到的覆盖先到的（改前「最后一次赋值算数」）；安全约束 MUST_NOT > MUST > 提议，不管先后 */
    @Test
    void lastProposalWinsAndConstraintsOverrideProposals() {
        KeyArbiter a = new KeyArbiter();
        a.propose(SNEAK, "walk", true);
        a.propose(SNEAK, "walk", false);
        assertFalse(a.on(SNEAK));
        a.require(SPRINT, KeyArbiter.Need.MUST_NOT, "dragonHold");
        a.propose(SPRINT, "walkTo", true);
        assertFalse(a.on(SPRINT), "a later proposal does not undo a safety MUST_NOT");
        a.require(SNEAK, KeyArbiter.Need.MUST, "yield");
        a.propose(SNEAK, "walk", false);
        assertTrue(a.on(SNEAK));
        a.require(SNEAK, KeyArbiter.Need.MUST_NOT, "x");
        assertFalse(a.on(SNEAK), "MUST_NOT beats MUST");
        a.clear();
        a.propose(SPRINT, "walkTo", true);
        assertTrue(a.on(SPRINT));
    }

    /** 带方向的着地跳过起跳模拟：OK 跳、SOFT / HARD 不跳；贴墙擦过不跳；空中、不带方向的跳不过闸 */
    @Test
    void directedGroundJumpWaitsForTheSimulation() {
        KeyArbiter a = new KeyArbiter();
        a.proposeJump("path", 0, 1, 1);
        double[] seen = new double[3];
        KeyArbiter.Check hard = (rx, ry, rz) -> {
            seen[0] = rx;
            seen[1] = ry;
            seen[2] = rz;
            return KeyArbiter.HARD;
        };
        assertFalse(a.gate(true, true, -0.1, 0, false, hard), "the simulation says it falls off");
        assertArrayEquals(new double[]{0, 1, 1}, seen, 1e-9, "the check gets the step's offset, height included");
        assertTrue(a.gate(true, true, 0, 0.1, false, (rx, ry, rz) -> KeyArbiter.OK));
        assertFalse(a.gate(true, true, 0, 0.1, true, (rx, ry, rz) -> KeyArbiter.OK), "colliding while still moving along: scraping a side wall");
        assertTrue(a.gate(true, true, 0, 0, true, (rx, ry, rz) -> KeyArbiter.OK), "colliding and stopped: blocked, jump");
        assertTrue(a.gate(true, false, -0.3, 0, false, hard), "airborne: not gated");
        a.propose(JUMP, "ladder", true);
        assertTrue(a.gate(true, true, -0.3, 0, false, hard), "undirected jumps (ladder, swim, skills) are not gated");
    }

    /** 只有 SOFT（偏了但不掉）连着 WAIT tick 后放行（朝向被别的技能占着时不在台阶前卡死）；HARD 一直不跳 */
    @Test
    void gateGivesUpAfterWaitTicksOnlyForSoft() {
        KeyArbiter a = new KeyArbiter();
        a.proposeJump("path", 0, 1);
        for (int i = 0; i < KeyArbiter.WAIT; i++) assertFalse(a.gate(true, true, -0.1, 0, false, (rx, ry, rz) -> KeyArbiter.SOFT));
        assertTrue(a.gate(true, true, -0.1, 0, false, (rx, ry, rz) -> KeyArbiter.SOFT), "never stall in front of a step");
        for (int i = 0; i < 3 * KeyArbiter.WAIT; i++) assertFalse(a.gate(true, true, -0.1, 0, false, (rx, ry, rz) -> KeyArbiter.HARD), "never jump off the path");
    }

    /** 仪态 release 只在结算段末尾松开结算段里后加的键，不改仲裁结果；off = false 撤掉上一次的 */
    @Test
    void postureReleaseSettlesLateKeysOnly() {
        KeyArbiter a = new KeyArbiter();
        a.propose(JUMP, "walk", true);
        a.release(JUMP, true);
        assertTrue(a.on(JUMP), "release does not change the arbitration result");
        assertFalse(a.settle(JUMP, true), "a key added in the settlement segment is released");
        assertTrue(a.settle(SNEAK, true), "other keys untouched");
        a.release(JUMP, false);
        assertTrue(a.settle(JUMP, true));
        a.release(SNEAK, true);
        a.clear();
        assertTrue(a.settle(SNEAK, true), "clear drops the posture release");
    }

    /** 合同：jump / sprint / sneak 只由 BotInput 里的仲裁写；别处只能 propose / proposeJump / require（按类型认接收者：ArchScan.m5Keys，与 ArchitectureGuardTest 同一条规则，这里不留例外） */
    @Test
    void noOtherCodeWritesTheKeys() throws IOException {
        List<io.github.noncontextual.playerecho.ArchScan.Hit> bad = io.github.noncontextual.playerecho.ArchScan.m5Keys(io.github.noncontextual.playerecho.ArchScan.load());
        assertTrue(bad.isEmpty(), "direct key writes outside the arbiter: " + bad);
    }
}
