package io.github.noncontextual.playerecho.brain.core;

import io.github.noncontextual.playerecho.brain.core.MovementPolicy.CombatRole;
import io.github.noncontextual.playerecho.brain.core.MovementPolicy.DisengageMode;
import io.github.noncontextual.playerecho.brain.core.MovementPolicy.DistanceBand;
import io.github.noncontextual.playerecho.brain.core.MovementPolicy.Layer;
import io.github.noncontextual.playerecho.brain.core.MovementPolicy.MoveMethod;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 移动方式与距离偏好的唯一事实源（docs/design/movement_and_distance_policy_1209.md） */
class MovementPolicyTest {
    /** 设计稿映射表逐行：改距离带先改设计稿再改这里 */
    @Test
    void everyRoleHasTheDesignedBand() {
        Map<CombatRole, double[]> want = Map.of(
                CombatRole.MELEE, new double[]{0.0, 2.8, 3.5},
                CombatRole.TNT_CART, new double[]{3.0, 5.0, 9.0},
                CombatRole.BOW, new double[]{8.0, 24.0, 32.0},
                CombatRole.CROSSBOW, new double[]{6.0, 12.0, 26.0},
                CombatRole.MACE_AIR, new double[]{3.0, 10.0, 22.0},
                CombatRole.HEAL_DISENGAGE, new double[]{6.0, 10.0, 16.0},
                CombatRole.SUPPLY_DISENGAGE, new double[]{10.0, 14.0, 20.0});
        assertEquals(EnumSet.allOf(CombatRole.class), EnumSet.copyOf(want.keySet()));
        for (var e : want.entrySet()) {
            DistanceBand b = MovementPolicy.band(e.getKey());
            assertArrayEquals(e.getValue(), new double[]{b.min(), b.ideal(), b.max()}, 0.0, e.getKey().name());
        }
    }

    @Test
    void derivedRangesComeFromTheBands() {
        assertEquals(10.0, MovementPolicy.supplySafeRange(), "same source as ShulkerRestock.SAFE_RANGE");
        assertEquals(3.5, MovementPolicy.meleeGroundMax());
    }

    @Test
    void containsAndSides() {
        DistanceBand b = CombatRole.BOW.band;
        assertTrue(b.contains(8) && b.contains(16) && b.contains(32));
        assertFalse(b.contains(7.99) || b.contains(32.01));
        assertTrue(b.tooClose(7.9) && !b.tooClose(8));
        assertTrue(b.tooFar(32.1) && !b.tooFar(32));
    }

    /** fit：理想处 1、带边与带外 0、[0, 1] 内、两侧单调、没有断崖（相邻 0.01 格差 &lt; 0.03；最窄的半边 0.7 格，smoothstep 斜率上限 1.5 / 0.7） */
    @Test
    void fitIsSmoothAndBounded() {
        for (CombatRole r : CombatRole.values()) {
            DistanceBand b = r.band;
            assertEquals(1.0, b.fit(b.ideal()), 1e-12, r.name());
            assertEquals(0.0, b.fit(b.max()), 1e-12, r.name());
            assertEquals(0.0, b.fit(b.max() + 0.5), r.name());
            if (b.min() > 0) {
                assertEquals(0.0, b.fit(b.min()), 1e-12, r.name());
                assertEquals(0.0, b.fit(b.min() - 0.5), r.name());
            }
            double prev = b.fit(0);
            for (double d = 0.01; d <= b.max() + 1; d += 0.01) {
                double f = b.fit(d);
                assertTrue(f >= 0 && f <= 1, r + " @" + d);
                assertTrue(Math.abs(f - prev) < 0.03,r + " jump @" + d + ": " + prev + " -> " + f);
                if (d <= b.ideal() + 1e-6) assertTrue(f >= prev - 1e-12, r + " rises to ideal @" + d);
                else assertTrue(f <= prev + 1e-12, r + " falls past ideal @" + d);
                prev = f;
            }
        }
        assertEquals(1.0, CombatRole.MELEE.band.fit(0), "min 0 = no lower limit: point-blank is fine for melee");
        assertEquals(0.0, CombatRole.BOW.band.fit(Double.NaN));
    }

    @Test
    void badBandsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new DistanceBand(5, 4, 6));
        assertThrows(IllegalArgumentException.class, () -> new DistanceBand(-1, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new DistanceBand(1, 2, 1.5));
        assertEquals(1.0, new DistanceBand(2, 2, 2).fit(2), "degenerate band: only its point fits");
    }

    /** 瞬移 / 起飞类甩得开围攻，步行 / 网 / 击退不行；耗道具：珍珠、风弹、烟花、蛛网 */
    @Test
    void disengageModesAreClassified() {
        assertEquals(EnumSet.of(DisengageMode.PEARL, DisengageMode.WIND_PEARL, DisengageMode.ELYTRA, DisengageMode.RIPTIDE),
                EnumSet.copyOf(java.util.Arrays.stream(DisengageMode.values()).filter(DisengageMode::clearsCrowd).toList()));
        assertEquals(EnumSet.of(DisengageMode.PEARL, DisengageMode.WIND_PEARL, DisengageMode.ELYTRA, DisengageMode.WEB),
                EnumSet.copyOf(java.util.Arrays.stream(DisengageMode.values()).filter(DisengageMode::consumesItem).toList()));
    }

    /** 设计稿 §2.3 四层登记表逐层：改登记先改设计稿再改这里 */
    @Test
    void everyLayerHasItsDesignedMethods() {
        Map<Layer, EnumSet<MoveMethod>> want = Map.of(
                Layer.MICRO, EnumSet.of(MoveMethod.W_TAP, MoveMethod.S_TAP, MoveMethod.KEEP_RANGE, MoveMethod.STRAFE,
                        MoveMethod.SHIELD_JUMP_CRIT, MoveMethod.BOW_KITE, MoveMethod.XBOW_HOP),
                Layer.APPROACH, EnumSet.of(MoveMethod.SPRINT_CHASE, MoveMethod.WIND_JUMP, MoveMethod.PEARL_ENGAGE,
                        MoveMethod.ELYTRA_DIVE, MoveMethod.RIPTIDE_ENGAGE, MoveMethod.SPEAR_LUNGE),
                Layer.DISENGAGE, EnumSet.of(MoveMethod.WALK_RETREAT, MoveMethod.PEARL_DISENGAGE, MoveMethod.WIND_PEARL_DISENGAGE,
                        MoveMethod.ELYTRA_DISENGAGE, MoveMethod.RIPTIDE_DISENGAGE, MoveMethod.WEB_DISENGAGE, MoveMethod.KNOCKBACK_DISENGAGE),
                Layer.TRAVEL, EnumSet.of(MoveMethod.TRAVEL_WALK, MoveMethod.TRAVEL_PEARL, MoveMethod.TRAVEL_WIND,
                        MoveMethod.TRAVEL_ELYTRA, MoveMethod.TRAVEL_BRIDGE, MoveMethod.TRAVEL_BUCKET));
        assertEquals(EnumSet.allOf(Layer.class), EnumSet.copyOf(want.keySet()));
        EnumSet<MoveMethod> seen = EnumSet.noneOf(MoveMethod.class);
        for (var e : want.entrySet()) {
            for (MoveMethod m : e.getValue()) assertEquals(e.getKey(), m.layer(), m.name());
            seen.addAll(e.getValue());
        }
        assertEquals(EnumSet.allOf(MoveMethod.class), seen, "every method sits in exactly one layer");
    }

    /** 元数据完整：贴身 / 接近层绑距离带、拉开 / 赶路层不绑；拉开层逐项与 DisengageMode 一一对应且属性同源 */
    @Test
    void moveMethodMetadataIsComplete() {
        EnumSet<DisengageMode> mapped = EnumSet.noneOf(DisengageMode.class);
        for (MoveMethod m : MoveMethod.values()) {
            assertNotNull(m.layer(), m.name());
            switch (m.layer()) {
                case MICRO, APPROACH -> {
                    assertNotNull(m.role(), m.name());
                    assertNull(m.disengageMode(), m.name());
                }
                case DISENGAGE -> {
                    assertNull(m.role(), m.name());
                    DisengageMode d = m.disengageMode();
                    assertNotNull(d, m.name());
                    assertTrue(mapped.add(d), "one method per family: " + d);
                    assertEquals(d.clearsCrowd(), m.clearsCrowd(), m.name());
                    assertEquals(d.consumesItem(), m.consumesItem(), m.name());
                }
                case TRAVEL -> {
                    assertNull(m.role(), m.name());
                    assertNull(m.disengageMode(), m.name());
                }
            }
        }
        assertEquals(EnumSet.allOf(DisengageMode.class), mapped);
        assertEquals(CombatRole.MELEE, MoveMethod.SHIELD_JUMP_CRIT.role());
        assertEquals(CombatRole.BOW, MoveMethod.BOW_KITE.role());
        assertEquals(CombatRole.CROSSBOW, MoveMethod.XBOW_HOP.role());
        assertFalse(MoveMethod.SHIELD_JUMP_CRIT.consumesItem() || MoveMethod.SHIELD_JUMP_CRIT.clearsCrowd());
        assertEquals(EnumSet.of(MoveMethod.TRAVEL_PEARL, MoveMethod.TRAVEL_WIND, MoveMethod.TRAVEL_ELYTRA, MoveMethod.TRAVEL_BRIDGE),
                EnumSet.copyOf(java.util.Arrays.stream(MoveMethod.values()).filter(m -> m.layer() == Layer.TRAVEL && m.consumesItem()).toList()));
    }

    @Test
    void comfortAndDefaultsKeepTheOldValues() {
        assertEquals(10.0, MovementPolicy.bowComfort(7, 3), 1e-12, "old BowShot.drawMove: meleeWithin 7 + waitDistance fallback 3");
        assertEquals(10.6, MovementPolicy.bowComfort(7, 3.6), 1e-12);
        assertEquals(0.05, MovementPolicy.CLOSING_MIN);
    }

    /** 风筝跳四种局面：水中 / 远距 / 正在拉弓 / 近敌逼近且没在拉弓 */
    @Test
    void bowKiteHopFollowsThePhysics() {
        assertTrue(MovementPolicy.bowKiteHop(20, 0, 7, true, false, true), "in water: always swim up");
        assertTrue(MovementPolicy.bowKiteHop(Double.NaN, -1, 7, false, true, true));
        assertFalse(MovementPolicy.bowKiteHop(12, 0.3, 7, false, true, false), "closing but still outside the comfort floor (8)");
        assertFalse(MovementPolicy.bowKiteHop(8, 0.3, 7, false, true, false), "exactly at the floor: no hop");
        assertFalse(MovementPolicy.bowKiteHop(7.5, 0.3, 7, true, true, false), "drawing: input x0.2, a hop only shakes the aim");
        assertTrue(MovementPolicy.bowKiteHop(7.5, 0.3, 7, false, true, false), "near, closing, between draws: hop back");
        assertTrue(MovementPolicy.bowKiteHop(8.5, 0.3, 9, false, true, false), "the floor is the larger of meleeWithin and BOW.min");
        assertFalse(MovementPolicy.bowKiteHop(7.5, 0.05, 7, false, true, false), "not really closing");
        assertFalse(MovementPolicy.bowKiteHop(7.5, -0.3, 7, false, true, false), "target backing off");
        assertFalse(MovementPolicy.bowKiteHop(7.5, 0.3, 7, false, false, false), "airborne: cannot jump");
    }

    @Test
    void waterFloatAllowsDivingAfterUnderwaterTargetBelow() {
        assertTrue(MovementPolicy.waterFloat(true, 60.0, 60.0));
        assertTrue(MovementPolicy.waterFloat(true, 60.0, 62.0));
        assertTrue(MovementPolicy.waterFloat(true, 60.0, Double.NaN));
        assertFalse(MovementPolicy.waterFloat(true, 60.0, 58.5), "enemy diving below: release jump to dive");
        assertFalse(MovementPolicy.waterFloat(false, 60.0, 60.0));
    }
}
