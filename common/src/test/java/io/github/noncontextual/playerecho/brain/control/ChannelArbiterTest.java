package io.github.noncontextual.playerecho.brain.control;

import org.junit.jupiter.api.Test;

import static io.github.noncontextual.playerecho.brain.control.ChannelArbiter.Ch.*;
import static io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.*;
import static org.junit.jupiter.api.Assertions.*;

/** O11 M5 整帧仲裁的其余通道（docs/design/movement_fit_o11.md §2.7 修订：按通道认领，优先级只来自认领系统） */
class ChannelArbiterTest {
    /** 认领排序的替身：rank 小的排前（真实宿主用 brain/core/Arbiter 的 band → subPriority → 注册顺序） */
    record C(int rank) implements ChannelArbiter.Claim {
        @Override
        public boolean outranks(ChannelArbiter.Claim other) {
            return other instanceof C o && rank < o.rank;
        }
    }

    static final C COMBAT = new C(1), TRAVEL = new C(5);

    @Test
    void itemGestureBorrowsOnlyUnclaimedHands() {
        ChannelArbiter a = new ChannelArbiter();
        a.proposeMove(TRAVEL, "walk", 1, 0);
        a.proposeSelect(COMBAT, "keepWeapon", 0);
        a.proposeUse(COMBAT, "release", false);
        assertTrue(a.claimItemGesture("boss", 0));
        assertFalse(a.claimItemGesture("second", 0));
        a.clear();
        a.proposeSelect(COMBAT, "eatSlot", 2);
        assertFalse(a.claimItemGesture("boss", 0));
        assertEquals("eatSlot", a.by(HOTBAR));
        a.clear();
        a.require(HOTBAR, MUST_NOT, "escrow");
        assertFalse(a.claimItemGesture("boss", 0));
        a.clear();
        a.require(USE, MUST, "survival");
        assertFalse(a.claimItemGesture("boss", 0));
    }

    /** 战斗认领的视角压过赶路的视角，不管谁先写；同一认领后写的覆盖先写的 */
    @Test
    void combatLookBeatsTravelLook() {
        ChannelArbiter a = new ChannelArbiter();
        a.proposeLook(COMBAT, "meleeAim", true, 30, -5);
        assertFalse(a.proposeLook(TRAVEL, "pathLook", true, 120, 0), "a lower claim does not take a channel a higher claim holds");
        assertEquals(30, a.yaw());
        assertEquals("meleeAim", a.by(LOOK));
        a.clear();
        a.proposeLook(TRAVEL, "pathLook", true, 120, 0);
        assertTrue(a.proposeLook(COMBAT, "meleeAim", true, 30, -5));
        assertEquals(30, a.yaw());
        assertTrue(a.proposeLook(COMBAT, "meleeAim", true, 35, -5), "the same claim rewrites its own proposal");
        assertEquals(35, a.yaw());
        // 通道各自认领：战斗占视角不妨碍赶路的移动向量
        assertTrue(a.proposeMove(TRAVEL, "path", 1, 0));
        assertEquals(1, a.forward());
    }

    /** 不带认领的提议（认领之前跑的旧代码段）：后到的覆盖先到的，= 改前「最后一次赋值算数」 */
    @Test
    void unclaimedProposalsKeepLastWriteWins() {
        ChannelArbiter a = new ChannelArbiter();
        a.proposeMove(null, "walk", 1, 0);
        a.proposeMove(null, "walkStop", 0, 0);
        assertEquals(0, a.forward());
        a.proposeMove(COMBAT, "strafe", 0, 1);
        assertTrue(a.proposeMove(null, "motorGuard", 0, -1), "a claimless write after a claimed one still lands (post-arbitration guards)");
        assertEquals(-1, a.strafe());
    }

    /** 边上的安全约束 MUST_NOT 前进压过赶路的前进提议，不管先后；S 和侧移照按 */
    @Test
    void edgeMustNotForwardBeatsTravel() {
        ChannelArbiter a = new ChannelArbiter();
        a.require(MOVE_FORWARD, MUST_NOT, "ledge");
        assertTrue(a.proposeMove(TRAVEL, "path", 1, 1));
        assertEquals(0, a.forward(), "MUST_NOT forward holds against a later proposal");
        assertEquals(1, a.strafe());
        a.proposeMove(TRAVEL, "path", -1, 0);
        assertEquals(-1, a.forward(), "backing off the edge is allowed");
        a.require(MOVE, MUST_NOT, "stand");
        assertEquals(0, a.forward());
        assertEquals(0, a.strafe());
        assertEquals("stand", a.by(MOVE));
        a.clear();
        a.proposeMove(TRAVEL, "path", 1, 0);
        assertEquals(1, a.forward(), "constraints last one tick");
    }

    /** 快捷栏、右键的约束：装备托管时不选格不按 F、松右键；MUST 右键压过松开的提议；MUST_NOT 压过 MUST */
    @Test
    void hotbarAndUseConstraints() {
        ChannelArbiter a = new ChannelArbiter();
        a.proposeSelect(COMBAT, "weapon", 3);
        a.proposeSwap(COMBAT, "offhand", true);
        a.proposeUse(COMBAT, "shield", true);
        a.require(HOTBAR, MUST_NOT, "escrow");
        assertEquals(-1, a.select());
        assertFalse(a.swap());
        a.proposeUse(TRAVEL, "x", false);
        assertTrue(a.use(), "the lower claim's release does not land");
        a.require(USE, MUST_NOT, "strayMenu");
        assertFalse(a.use());
        ChannelArbiter b = new ChannelArbiter();
        b.require(USE, MUST, "eat");
        b.proposeUse(null, "step", false);
        assertTrue(b.use());
        assertThrows(IllegalArgumentException.class, () -> b.require(LOOK, MUST, "x"));
    }

    /** 撤回 / 回填到一帧：值照那一帧，认领与约束清掉；转动模型只换朝向值，不换认领 */
    @Test
    void loadResetsClaimsAndTurnKeepsThem() {
        ChannelArbiter a = new ChannelArbiter();
        a.proposeLook(COMBAT, "aim", true, 10, 0);
        a.require(MOVE, MUST_NOT, "x");
        a.load(1, 0, true, 50, 5, 2, false, true);
        assertEquals(1, a.forward());
        assertEquals(50, a.yaw());
        assertEquals(2, a.select());
        assertTrue(a.use());
        assertTrue(a.proposeLook(TRAVEL, "path", true, 90, 0), "no claim survives a load");
        a.proposeLook(COMBAT, "aim", true, 10, 0);
        a.turned(14, 1);
        assertEquals(14, a.yaw());
        assertFalse(a.proposeLook(TRAVEL, "path", true, 90, 0), "turning does not drop the claim");
        a.clear();
        assertFalse(a.look());
        assertEquals(14, a.yaw(), "clear keeps the yaw value (not read while look is off)");
    }
}
