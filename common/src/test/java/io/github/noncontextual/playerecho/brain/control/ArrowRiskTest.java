package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ArrowRiskTest {
    private static Snapshot.BodyBox body(double z) {
        return new Snapshot.BodyBox(-.3, 0, z - .3, .3, 1.8, z + .3);
    }

    @Test void comparesHitsWithinTheSameArrowStepBeforeAllowingAnEnemyBehindAnAlly() {
        // At pitch 0, z advances 3 then 2.97. Both boxes are inside step 2; list order is irrelevant.
        assertTrue(ArrowRisk.blocked(new Vec3(0, 1.52, 0), new Vec3(0, 0, 3), 15,
                body(5.8), List.of(body(4.8))));
        assertFalse(ArrowRisk.blocked(new Vec3(0, 1.52, 0), new Vec3(0, 0, 3), 15,
                body(4.8), List.of(body(5.8))), "an ally after the first enemy hit cannot obstruct this arrow");
    }

    @Test void usesTheArrowArcRatherThanTheStraightEyeToEnemyLine() {
        // Move-before-gravity: step1 y=1.52, step2 y=1.47, step3 y=1.3705.
        var crossed = new Snapshot.BodyBox(-.1, 1.36, 7.4, .1, 1.39, 7.5);
        assertTrue(ArrowRisk.blocked(new Vec3(0, 1.52, 0), new Vec3(0, 0, 3), 15, body(15), List.of(crossed)));
        var above = new Snapshot.BodyBox(-.1, 2, 7.4, .1, 2.1, 7.5);
        assertFalse(ArrowRisk.blocked(new Vec3(0, 1.52, 0), new Vec3(0, 0, 3), 15, body(15), List.of(above)));
    }

    @Test void aMissingEnemyBoxStillClipsTheActualArrowAtTheTargetRange() {
        assertFalse(ArrowRisk.blocked(new Vec3(0, 1.52, 0), new Vec3(0, 0, 3), 10, null, List.of(body(13))));
        assertTrue(ArrowRisk.blocked(new Vec3(0, 1.52, 0), new Vec3(0, 0, 3), 10, null, List.of(body(5))));
        assertFalse(ArrowRisk.blocked(new Vec3(0, 1.52, 0), new Vec3(0, 0, 3), 10, null, List.of()));
    }
    @Test void anArrowThatMissesTheTargetBoxIsFollowedPastTheTargetRange() {
        // 目标盒子偏在弹道一侧、这一支擦过去：目标距离后 PAST 格内的自己人算挡着，再远的不算；穿过目标盒子的照旧停在目标
        var aside = new Snapshot.BodyBox(.6, 0, 9.7, 1.2, 1.8, 10.3);
        assertTrue(ArrowRisk.blocked(new Vec3(0, 1.52, 0), new Vec3(0, 0, 3), 10, aside, List.of(body(12.5))));
        assertFalse(ArrowRisk.blocked(new Vec3(0, 1.52, 0), new Vec3(0, 0, 3), 10, aside, List.of(body(15.5))));
        assertFalse(ArrowRisk.blocked(new Vec3(0, 1.52, 0), new Vec3(0, 0, 3), 10, body(10), List.of(body(12.5))));
    }

    @Test void padsAlliesByTheVanillaSpreadAtTheirDistance() {
        // 盒子边离弹道 0.32 格：12 格外（容差 0.15 + 偏差 0.25）算挡着，3 格处（偏差 0.05）不算
        var far = new Snapshot.BodyBox(.32, 0, 12, .92, 1.8, 12.6);
        var near = new Snapshot.BodyBox(.32, 0, 2.7, .92, 1.8, 3.3);
        assertTrue(ArrowRisk.blocked(new Vec3(0, 1.52, 0), new Vec3(0, 0, 3), 18, body(18), List.of(far)));
        assertFalse(ArrowRisk.blocked(new Vec3(0, 1.52, 0), new Vec3(0, 0, 3), 18, body(18), List.of(near)));
    }
}
