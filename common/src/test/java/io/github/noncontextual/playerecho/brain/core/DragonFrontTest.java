package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** AC-END-17 单元：栖息的龙打头站位（design/end_campaign.md §2.7）的扇区、翅膀推飞区与站位 */
class DragonFrontTest {
    /**
     * 照 AC-END-17 首跑的部件位置（相对返回门柱列，龙钉在柱顶朝 +x）：身体中心 (0, 25.5, 0)、头箱 1 × 1 × 1 中心 (6, 23.5, 0)、脖子箱 3 × 3 × 3 中心 (5, 24.5, 0)，
     * 两侧翅膀部件箱 4 × 2 × 4、中心 (−0.5, 27, ±4.5)；地面脚高 21（碗沿那一层）
     */
    private static final Vec3 BODY = new Vec3(0, 25.5, 0), HEAD = new Vec3(6, 23.5, 0);
    private static final DragonFront.Box HEAD_BOX = new DragonFront.Box(5.5, 23, -0.5, 6.5, 24, 0.5), NECK_BOX = new DragonFront.Box(3.5, 23, -1.5, 6.5, 26, 1.5);
    private static final List<DragonFront.Box> BITES = List.of(HEAD_BOX, NECK_BOX);
    private static final List<DragonFront.Box> WINGS = List.of(new DragonFront.Box(-2.5, 26, 2.5, 1.5, 28, 6.5), new DragonFront.Box(-2.5, 26, -6.5, 1.5, 28, -2.5));
    private static final DragonFront.Ground FLAT = (x, z, nearY) -> 21;

    @Test
    void frontSectorIs35DegreesAroundTheHeadDirection() {
        assertTrue(DragonFront.inFront(BODY, HEAD, 6, 0));
        assertTrue(DragonFront.inFront(BODY, HEAD, 6, 6 * Math.tan(Math.toRadians(34))));
        assertFalse(DragonFront.inFront(BODY, HEAD, 6, 6 * Math.tan(Math.toRadians(36))));
        assertFalse(DragonFront.inFront(BODY, HEAD, 0, 4), "beside the body");
        assertFalse(DragonFront.inFront(BODY, HEAD, -6, 0), "behind");
    }

    @Test
    void launchZoneIsTheWingBoxGrownFourSidewaysAndDroppedTwoPlusPad() {
        DragonFront.Box z = DragonFront.launchZone(WINGS.get(0));
        assertEquals(-7.5, z.minX(), 1e-9);
        assertEquals(6.5, z.maxX(), 1e-9);
        assertEquals(21, z.minY(), 1e-9, "26 - 2 - 2 - 1");
        assertEquals(29, z.maxY(), 1e-9);
        assertTrue(DragonFront.inWing(WINGS, DragonFront.Box.player(0, 21, 4)), "on the ground under the wing: launched (AC-END-17 first run)");
        assertTrue(DragonFront.inWing(WINGS, DragonFront.Box.player(-6, 21, 0)), "behind the body, between the wings");
        assertFalse(DragonFront.inWing(WINGS, DragonFront.Box.player(7.5, 21, 0)), "in front of the head");
        assertFalse(DragonFront.inWing(WINGS, DragonFront.Box.player(0, 21, 12.5)), "far out to the side");
    }

    @Test
    void spotIsInFrontOutOfWingsAndBiteAndReachesHeadOrNeck() {
        assertTrue(DragonFront.inBite(BITES, DragonFront.Box.player(7, 21, 0)), "on the ground right under the head: bitten");
        // 站在翅膀下的兵：站位在头前、不在推飞区 / 咬伤区里、眼睛够得着头或脖子
        Vec3 s = DragonFront.spot(BODY, HEAD_BOX, BITES, WINGS, FLAT, new Vec3(0, 21, 4), 3);
        assertNotNull(s);
        assertTrue(DragonFront.inFront(BODY, HEAD, s.x(), s.z()));
        DragonFront.Box me = DragonFront.Box.player(s.x(), s.y(), s.z());
        assertFalse(DragonFront.inWing(WINGS, me));
        assertFalse(DragonFront.inBite(BITES, me));
        double reach = Math.min(DragonFront.toBox(HEAD_BOX, s.x(), s.y() + 1.62, s.z()), DragonFront.toBox(NECK_BOX, s.x(), s.y() + 1.62, s.z()));
        assertTrue(reach <= 3, "head / neck within reach " + reach);
        // 头前、咬伤区外的兵：挑离自己近的那个
        Vec3 near = DragonFront.spot(BODY, HEAD_BOX, BITES, WINGS, FLAT, new Vec3(7.5, 21, 3.5), 3);
        assertNotNull(near);
        assertTrue(Math.hypot(near.x() - 7.5, near.z() - 3.5) < 1.5, "near " + near);
    }

    @Test
    void noGroundNoSpot() {
        assertNull(DragonFront.spot(BODY, HEAD_BOX, BITES, WINGS, (x, z, nearY) -> Double.NaN, new Vec3(0, 21, 4), 3));
        DragonFront.Box onBody = new DragonFront.Box(-0.5, 25, -0.5, 0.5, 26, 0.5);
        assertNull(DragonFront.spot(BODY, onBody, BITES, WINGS, FLAT, new Vec3(0, 21, 4), 3), "no facing");
    }
}
