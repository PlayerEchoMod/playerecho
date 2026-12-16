package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.control.ClientSprint.Packet;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 客户端疾跑标志与 START / STOP 包语义（推导见 docs/research/techniques.md sprintHit「实现注意」） */
class ClientSprintTest {
    /**
     * 一串客户端 tick，照 BotInput 的顺序：开头收服务端标志同步（上一 tick 服务端疾跑或潜行变过），先出手，
     * 再 tickMovement（潜行姿态用上一 tick 的潜行键），最后发包。
     */
    static final class Sim {
        final ClientSprint cs = new ClientSprint();
        private boolean prevSneak, dirty;

        /** target：null = 不出手，true = 打玩家（客户端 clientDamage 为真），false = 打生物 */
        Packet tick(Boolean target, boolean forward, boolean sprintKey, boolean sneak) {
            if (dirty) cs.trackerSync();
            boolean before = cs.server();
            if (target != null) {
                cs.clientHit(target, cs.client());
                // 服务端：攻击方疾跑击退置 false
                if (cs.server()) cs.serverIs(false);
            }
            cs.tick(forward && !prevSneak, sprintKey, !forward);
            Packet p = cs.send();
            dirty = cs.server() != before || sneak != prevSneak;
            prevSneak = sneak;
            return p;
        }

        Packet tick(Boolean target, boolean forward, boolean sprintKey) {
            return tick(target, forward, sprintKey, false);
        }
    }

    static Sim sprinting() {
        Sim s = new Sim();
        assertEquals(Packet.START, s.tick(null, true, true));
        assertTrue(s.cs.server());
        assertEquals(Packet.NONE, s.tick(null, true, true));
        return s;
    }

    @Test
    void holdingWAndSprintNeverRestoresServer() {
        for (boolean player : new boolean[]{true, false}) {
            Sim s = sprinting();
            assertEquals(Packet.NONE, s.tick(player, true, true));
            assertTrue(s.cs.client(), "客户端同一 tick 内重新疾跑，或打生物时根本没清");
            assertFalse(s.cs.server());
            for (int i = 0; i < 40; i++) assertEquals(Packet.NONE, s.tick(null, true, true));
            assertFalse(s.cs.server());
            assertTrue(s.cs.client(), "同步把客户端清掉之后疾跑键按着，同一 tick 又疾跑起来");
        }
    }

    @Test
    void trackerSyncClearsClientAfterMobHit() {
        Sim s = sprinting();
        s.tick(false, true, true);
        assertTrue(s.cs.client(), "打生物时客户端本地不清");
        // 下一 tick 开头同步到达；这一 tick 松着疾跑键，客户端停在非疾跑
        assertEquals(Packet.STOP, s.tick(null, true, false));
        assertEquals(Packet.START, s.tick(null, true, true));
    }

    @Test
    void wTapRestoresTwoTicksLater() {
        for (boolean player : new boolean[]{true, false}) {
            Sim s = sprinting();
            assertEquals(Packet.STOP, s.tick(player, false, true));
            assertFalse(s.cs.server());
            assertEquals(Packet.START, s.tick(null, true, true));
            assertTrue(s.cs.server());
        }
    }

    /** 只在命中 tick 潜行：命中 tick 的姿态还是上一 tick 的；要靠同步到达时姿态还在潜行（零延迟下是 T+1），延迟再大就不成立 */
    @Test
    void sneakOnlyOnHitTickDependsOnSyncTiming() {
        for (boolean player : new boolean[]{true, false}) {
            Sim s = sprinting();
            assertEquals(Packet.NONE, s.tick(player, true, true, true));
            assertTrue(s.cs.client());
            assertEquals(Packet.STOP, s.tick(null, true, true));
            assertEquals(Packet.START, s.tick(null, true, true));
        }
    }

    @Test
    void sneakFromTickBeforeHit() {
        Sim player = sprinting();
        assertEquals(Packet.NONE, player.tick(null, true, true, true), "疾跑中潜行不停疾跑");
        assertEquals(Packet.STOP, player.tick(true, true, true, true));
        assertEquals(Packet.NONE, player.tick(null, true, true));
        assertEquals(Packet.START, player.tick(null, true, true));

        Sim mob = sprinting();
        mob.tick(null, true, true, true);
        assertEquals(Packet.NONE, mob.tick(false, true, true, true), "打生物客户端没清，潜行停不了");
        assertEquals(Packet.STOP, mob.tick(null, true, true), "同步清掉客户端，潜行姿态挡住重新疾跑");
        assertEquals(Packet.START, mob.tick(null, true, true));
    }

    @Test
    void releasingSprintKey() {
        Sim player = sprinting();
        assertEquals(Packet.STOP, player.tick(true, true, false));
        assertEquals(Packet.START, player.tick(null, true, true));

        Sim mob = sprinting();
        assertEquals(Packet.NONE, mob.tick(false, true, false), "打生物客户端还在疾跑，松疾跑键停不下来");
        assertEquals(Packet.NONE, mob.tick(null, true, true), "同步到达时疾跑键已按回");
        assertFalse(mob.cs.server());
    }

    @Test
    void releasingSprintKeyWhileSprintingDoesNotStop() {
        Sim s = sprinting();
        assertEquals(Packet.NONE, s.tick(null, true, false));
        assertTrue(s.cs.client());
    }

    @Test
    void releasingWBeforeTheHitTickLosesTheHit() {
        Sim s = sprinting();
        assertEquals(Packet.STOP, s.tick(null, false, true));
        assertFalse(s.cs.server(), "下一 tick 出手时服务端已不在疾跑");
    }
}
