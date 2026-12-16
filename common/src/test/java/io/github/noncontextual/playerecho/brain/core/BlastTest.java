package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 防爆的估计（design/blast_defence.md §1.2、§3）：原版公式的数、安全距离、矿车落地推算、疾跑时间 */
class BlastTest {
    @Test
    void vanillaDamageFormula() {
        // TNT P = 4、r = 8、普通难度、无甲、暴露 1（§1.2 的例）
        assertEquals(8, Blast.radius(4), 1e-9);
        assertEquals(57, Blast.raw(0, 4, 1), 1e-9);
        assertEquals(29.4, Blast.raw(3, 4, 1), 0.05);
        assertEquals(15.4, Blast.raw(5, 4, 1), 0.05);
        assertEquals(9.75, Blast.raw(6, 4, 1), 0.01);
        // 半径内暴露度 0 也挨 1，半径外 0
        assertEquals(1, Blast.raw(3, 4, 0), 1e-9);
        assertEquals(0, Blast.raw(8.01, 4, 1), 1e-9);
        // 难度：简单 min(x / 2 + 1, x)、困难 ×1.5、和平 0
        assertEquals(15.4 / 2 + 1, Blast.difficulty(15.4, 1), 1e-9);
        assertEquals(1, Blast.difficulty(1, 1), 1e-9);
        assertEquals(15.4 * 1.5, Blast.difficulty(15.4, 3), 1e-9);
        assertEquals(0, Blast.difficulty(15.4, 0), 1e-9);
        // 整套钻石甲 6 格 9.75 → 约 2.9（§1.2）
        assertEquals(2.9, Blast.damage(6, 4, 1, 2, 20, 8, 0, -1), 0.05);
    }

    @Test
    void safeDistanceIsWhereDamageDropsBelowLimit() {
        double d = Blast.safeDistance(4, 2, 2, 0, 0, 0, -1);
        assertTrue(d > 7 && d < 8, "unarmoured 2 HP line of a TNT: " + d);
        assertTrue(Blast.damage(d + 1e-3, 4, 1, 2, 0, 0, 0, -1) < 2);
        assertTrue(Blast.damage(d - 0.05, 4, 1, 2, 0, 0, 0, -1) >= 2);
        // 甲越厚安全距离越近；1 HP 的线对无甲 = 整个半径
        assertTrue(Blast.safeDistance(4, 2, 2, 20, 8, 16, -1) < d);
        assertTrue(Blast.safeDistance(4, 1, 2, 0, 0, 0, -1) >= 8);
    }

    @Test
    void cartPower() {
        assertEquals(4 + 1.5 * 1.2, Blast.cartPower(12), 1e-9);
        assertEquals(11.5, Blast.cartPower(200), 1e-9);
    }

    @Test
    void fireworkDamage() {
        assertEquals(0, Blast.fireworkRaw(1, 0), 1e-9);
        assertEquals(7, Blast.fireworkRaw(0, 1), 1e-9);
        assertEquals(0, Blast.fireworkRaw(5.1, 3), 1e-9);
    }
}
