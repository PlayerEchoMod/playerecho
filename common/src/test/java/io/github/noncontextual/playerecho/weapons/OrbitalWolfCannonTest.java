package io.github.noncontextual.playerecho.weapons;

import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * design/orbital_wolf_cannon_1124.md §1、§2：纯逻辑部分。普通 JUnit 下 Minecraft 注册表起不来（Bootstrap 撞 access widener），
 * 物品组件（名字样式、耐久、附魔、光效、lore、NBT 往返）在 OrbitalWolfCannonGameTests 里查
 */
class OrbitalWolfCannonTest {
    @Test
    void namesAndModes() {
        assertEquals("Stab Shot", OrbitalCannon.name(OrbitalCannon.STAB));
        assertEquals("Nuke Shot", OrbitalCannon.name(OrbitalCannon.NUKE));
        assertEquals("Wolf Cannon", WolfCannon.NAME);
        assertEquals("playerecho_orbital_cannon", OrbitalCannon.KEY);
        assertEquals("playerecho_wolf_cannon", WolfCannon.KEY);
        assertEquals("playerecho_wolf_count", WolfCannon.COUNT_KEY);
        assertEquals(OrbitalCannon.NUKE, OrbitalCannon.normalize("nuke"));
        assertEquals(OrbitalCannon.STAB, OrbitalCannon.normalize("stab"));
        assertEquals(OrbitalCannon.STAB, OrbitalCannon.normalize("garbage"), "unknown mode falls back to stab");
    }

    @Test
    void loreLines() {
        assertEquals(List.of("模式 穿刺炮（垂直钻地）", "主手右键方块 呼叫打击", "一次性 成功发射后损坏"), List.of(OrbitalCannon.lore(OrbitalCannon.STAB)));
        assertEquals(List.of("模式 核爆炮（同心环洗地）", "主手右键方块 呼叫打击", "一次性 成功发射后损坏"), List.of(OrbitalCannon.lore(OrbitalCannon.NUKE)));
        assertEquals(List.of("狼群 ×40（狼铠 · 力量II / 速度II / 抗火）", "主手右键方块 投放", "一次性 成功投放后损坏"), List.of(WolfCannon.lore(40)));
    }

    @Test
    void wolfCountClamps() {
        assertEquals(40, WolfCannon.DEFAULT_COUNT);
        assertEquals(120, WolfCannon.clamp(500));
        assertEquals(1, WolfCannon.clamp(0));
        assertEquals(7, WolfCannon.clamp(7));
    }

    /** §2 Nuke，NUKE10_1213：形状只从 orbital_cannon.json 读 */
    @Test
    void nukeShapeComesFromData() {
        assertEquals(new OrbitalCannon.NukeShape(40, 80, 10, 60, 0.2, 1, 5), OrbitalCannon.nuke());
    }

    /** 散布为 0：601 发 = 中心 1 发静止 + 10 环 × 60 发，第 r 环速度 0.2r、第 j 格角度 6°·j，纯水平、每环关于中心对称 */
    @Test
    void nukeWithoutJitterIsTenPerfectRingsOfSixty() {
        var shape = new OrbitalCannon.NukeShape(40, 80, 10, 60, 0.2, 0, 0);
        var vs = OrbitalCannon.nukeVelocities(shape, RandomSource.create(1213));
        assertEquals(601, vs.size());
        assertArrayEquals(new double[]{0, 0, 0}, vs.get(0));
        int i = 1;
        for (int r = 1; r <= 10; r++) {
            double speed = 0.2 * r, sx = 0, sz = 0;
            for (int j = 0; j < 60; j++, i++) {
                double[] v = vs.get(i);
                assertEquals(0, v[1], "horizontal only");
                double a = 2 * Math.PI * j / 60;
                assertEquals(speed * Math.cos(a), v[0], 1e-12);
                assertEquals(speed * Math.sin(a), v[2], 1e-12);
                sx += v[0];
                sz += v[2];
            }
            assertEquals(0, sx, 1e-9, "ring " + r + " is centred");
            assertEquals(0, sz, 1e-9);
        }
    }

    /** 相邻两发可越过彼此，用发射序号还原基准角。 */
    @Test
    void everyRingHasSixtyIndependentOffsetsOfOneToFiveDegrees() {
        var shape = OrbitalCannon.nuke();
        for (long seed : new long[]{1, 1213, 987654321L}) {
            var vs = OrbitalCannon.nukeVelocities(shape, RandomSource.create(seed));
            assertEquals(601, vs.size());
            assertArrayEquals(new double[]{0, 0, 0}, vs.get(0), "centre stays still");
            for (int r = 1; r <= 10; r++) {
                int left = 0;
                double min = 5, max = 1;
                for (int j = 0; j < 60; j++) {
                    double[] v = vs.get(1 + (r - 1) * 60 + j);
                    assertEquals(0, v[1], "horizontal only");
                    assertEquals(0.2 * r, Math.hypot(v[0], v[2]), 1e-12, "ring " + r);
                    double offset = Math.IEEEremainder(Math.toDegrees(Math.atan2(v[2], v[0])) - 6 * j, 360);
                    double size = Math.abs(offset);
                    assertTrue(size >= 1 - 1e-9 && size <= 5 + 1e-9, "ring " + r + " slot " + j + ": " + offset);
                    if (offset < 0) left++;
                    min = Math.min(min, size);
                    max = Math.max(max, size);
                }
                assertTrue(left > 0 && left < 60, "both signs on every ring");
                assertTrue(min < 2 && max > 4, "the spread covers both ends of the range");
            }
        }
        var a = OrbitalCannon.nukeVelocities(shape, RandomSource.create(7));
        var b = OrbitalCannon.nukeVelocities(shape, RandomSource.create(7));
        for (int k = 0; k < a.size(); k++) assertArrayEquals(a.get(k), b.get(k), "same seed, same burst");
        var c = OrbitalCannon.nukeVelocities(shape, RandomSource.create(8));
        assertNotEquals(a.get(1)[2], c.get(1)[2], "different seed changes the angle");
    }

    /** §2 Stab：targetY-100..+10 每格一发，引信 2；越出世界上下界的高度跳过 */
    @Test
    void stabColumnSpansHundredBelowToTenAbove() {
        assertEquals(2, OrbitalCannon.STAB_FUSE);
        var ys = OrbitalCannon.stabYs(-64, 319, 100);
        assertEquals(111, ys.size());
        assertEquals(0, ys.get(0));
        assertEquals(110, ys.get(110));
        for (int k = 1; k < ys.size(); k++) assertEquals(ys.get(k - 1) + 1, ys.get(k), "one per block");
        var clipped = OrbitalCannon.stabYs(-64, 319, -50);
        assertEquals(-63, clipped.get(0), "y <= bottom skipped");
        assertEquals(-40, clipped.get(clipped.size() - 1));
        var top = OrbitalCannon.stabYs(-64, 319, 315);
        assertEquals(318, top.get(top.size() - 1), "y >= top skipped");
    }
}
