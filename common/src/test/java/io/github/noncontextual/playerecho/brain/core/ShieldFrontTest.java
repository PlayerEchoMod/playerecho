package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 0.9.3 F1「在不在盾前」：原版 1.21.11 盾挡 来源方向与头朝向夹角 ≤ 90°（javap：LivingEntity.getDamageBlockedAmount 取 getRotationVector(0, headYaw)
 * 与来源水平方向的 acos，DamageReduction.getReductionAmount 夹角 &gt; horizontal_blocking_angle · π/180 时不减伤；Items.SHIELD 的角为 90）
 */
class ShieldFrontTest {
    /** 对手在原点，射手在 (0, 0, -12)：headYaw 180 的视线是 -z，正对射手 */
    static Snapshot.EnemyView target(boolean raising, float headYaw) {
        Snapshot.EnemyView t = new Snapshot.EnemyView();
        t.pos = Vec3.ZERO;
        t.visible = true;
        t.raising = raising;
        t.headYaw = headYaw;
        return t;
    }

    static final Vec3 SHOOTER = new Vec3(0, 0, -12);

    @Test
    void frontSideBehind() {
        assertEquals(0, ShieldFront.angle(target(true, 180), SHOOTER), 1e-9);
        assertTrue(ShieldFront.raisedAt(target(true, 180), SHOOTER), "facing me, shield up: blocked");
        assertTrue(ShieldFront.raisedAt(target(true, 180 + 60), SHOOTER), "60° off: still the front sector");
        assertTrue(ShieldFront.raisedAt(target(true, 180 + 89.9f), SHOOTER), "just inside 90°: blocked (vanilla: only > 90° does not block)");
        assertFalse(ShieldFront.raisedAt(target(true, 180 + 91), SHOOTER), "91°: side, not blocked");
        assertFalse(ShieldFront.raisedAt(target(true, 180 - 120), SHOOTER), "120° the other way: not blocked");
        assertFalse(ShieldFront.raisedAt(target(true, 0), SHOOTER), "back turned: not blocked");
        assertEquals(180, ShieldFront.angle(target(true, 0), SHOOTER), 1e-9);
    }

    @Test
    void shieldDownCooldownEatingOrUnseenDoNotBlock() {
        // 盾在冷却（被斧打掉）原版举不起来、吃东西时手上是食物：两种情形看到的举盾动画都为假
        assertFalse(ShieldFront.raisedAt(target(false, 180), SHOOTER));
        Snapshot.EnemyView unseen = target(true, 180);
        unseen.visible = false;
        assertFalse(ShieldFront.raisedAt(unseen, SHOOTER), "only what is seen");
        assertFalse(ShieldFront.raisedAt(null, SHOOTER));
    }

    @Test
    void raisingCanMatureBeforeContactButDoesNotBlockEarly() {
        var s = new Snapshot();
        s.tick = 30;
        var foe = target(true, 0);
        foe.raiseTicks = 1;
        assertFalse(ShieldFront.guarded(s, foe, 3, 0, 1));
        assertTrue(ShieldFront.guarded(s, foe, 4, 0, 1));
        foe.shieldFrame = 27;
        assertFalse(ShieldFront.guarded(s, foe, 0, 0, 1));
        assertTrue(ShieldFront.guarded(s, foe, 1, 0, 1));
        assertFalse(ShieldFront.guarded(s, foe, 1, 0, -1));
        foe.blocking = true;
        assertTrue(ShieldFront.guarded(s, foe, 0, 0, -5e-6));
        assertFalse(ShieldFront.guarded(s, foe, 0, 0, -1e-5F));
        foe.visible = false;
        assertFalse(ShieldFront.guarded(s, foe, 1, 0, 1));
    }

    @Test
    void heightIsIgnored() {
        assertTrue(ShieldFront.raisedAt(target(true, 180), new Vec3(0, 30, -1)), "vanilla zeroes the vertical component");
    }
}
