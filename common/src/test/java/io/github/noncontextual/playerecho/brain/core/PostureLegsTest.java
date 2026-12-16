package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 仪态朝向下的腿（hold_gaze_1108，AC-STANCE3-4c 的单测部分）：Move 换成按 owner 自己要看的方向的世界方向，别的 owner、松键、LOOK 不动 */
class PostureLegsTest {
    private static IntentOwner owner(Band b) {
        return new IntentOwner() {
            public Band band() { return b; }
            public int regOrder() { return 0; }
            public void denied(Intent i) {}
        };
    }

    @Test
    void gateIsThePostureFacingOrPitch() {
        Snapshot s = new Snapshot();
        assertFalse(ReturnDefenceLook.postureOwnsGaze(s));
        s.ceremony.settings = Ceremony.DEFAULT.withFacing(Ceremony.Facing.LEADER);
        assertTrue(ReturnDefenceLook.postureOwnsGaze(s));
        s.ceremony.settings = Ceremony.DEFAULT.withPitch(-45);
        assertTrue(ReturnDefenceLook.postureOwnsGaze(s), "pitch alone also holds the yaw (CeremonyPosture.sightAngles keeps the current yaw)");
        assertFalse(ReturnDefenceLook.postureOwnsGaze(null));
    }

    @Test
    void moveKeepsTheOwnersWorldDirection() {
        IntentOwner march = owner(Band.COMMAND), other = owner(Band.MAIN);
        List<Intent> pending = new ArrayList<>();
        Intent w = Intent.of(march).put(Channel.MOVE_PLANAR, new Move(1, 0));
        Intent look = Intent.of(march).put(Channel.LOOK, Aim.steady(new Vec3(-8, 1.62, 0)));
        Intent foreign = Intent.of(other).put(Channel.MOVE_PLANAR, new Move(1, 0));
        pending.add(w);
        pending.add(look);
        pending.add(foreign);
        // yaw 90 = 朝 −X（原版：前方 (−sin, cos)）
        ReturnDefenceLook.keepWorldDirection(pending, march, 90);
        Steer st = assertInstanceOf(Steer.class, w.get(Channel.MOVE_PLANAR));
        assertEquals(-1, st.dx(), 1e-9);
        assertEquals(0, st.dz(), 1e-9);
        assertInstanceOf(Aim.class, look.get(Channel.LOOK));
        assertEquals(new Move(1, 0), foreign.get(Channel.MOVE_PLANAR));
    }

    @Test
    void backpedalAndStrafeAndReleaseKeepTheirMeaning() {
        IntentOwner o = owner(Band.COMMAND);
        Intent back = Intent.of(o).put(Channel.MOVE_PLANAR, new Move(-1, 0));
        List<Intent> pending = new ArrayList<>(List.of(back));
        ReturnDefenceLook.keepWorldDirection(pending, o, 0);
        Steer b = assertInstanceOf(Steer.class, back.get(Channel.MOVE_PLANAR));
        // yaw 0 = 朝 +Z；S = −Z
        assertEquals(0, b.dx(), 1e-9);
        assertEquals(-1, b.dz(), 1e-9);
        Intent left = Intent.of(o).put(Channel.MOVE_PLANAR, new Move(0, 1));
        ReturnDefenceLook.keepWorldDirection(List.of(left), o, 0);
        Steer l = assertInstanceOf(Steer.class, left.get(Channel.MOVE_PLANAR));
        // A（strafe +1）= 前方逆时针 90°：朝 +Z 时是 +X（原版 movementInputToVelocity）
        assertEquals(1, l.dx(), 1e-9);
        assertEquals(0, l.dz(), 1e-9);
        Intent idle = Intent.of(o).put(Channel.MOVE_PLANAR, Move.NONE);
        ReturnDefenceLook.keepWorldDirection(List.of(idle), o, 0);
        assertEquals(Move.NONE, idle.get(Channel.MOVE_PLANAR));
    }
}
