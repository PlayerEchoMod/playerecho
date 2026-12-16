package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** §6.7 命令层：游击后撤窗口、需要层开的 REGROUP 与停顿（绝对 tick，v3_contracts §7）、首领不在时的阵位记忆（ENGINEERING AC-C7-3） */
class CommandLayerTest {
    private static final String W = "minecraft:overworld", N = "minecraft:the_nether";
    private static final UUID A = new UUID(1, 1), B = new UUID(2, 2);
    private static final CommandLayer.Leader LEADER = new CommandLayer.Leader(A, W, new Vec3(0, 64, 0), 0f);

    /** 站位参数：半径 3、方位按种子；relocate 0（这些测试不测站位本身，见 CommandHomeTest） */
    static CommandLayer layer(int slot) {
        return new CommandLayer(slot, new CommandLayer.Home(3, 0.5, 0.5, 60, 0), Rng.seeded(slot));
    }

    private static CommandLayer.Params params(int delay) {
        return new CommandLayer.Params(2.5, delay);
    }

    private static CommandLayer.Order up(CommandLayer c, long t, FormationKind f, CommandLayer.Leader l, String world, Vec3 self, boolean target, int delay) {
        return c.update(t, f, A, l, world, self, target, params(delay));
    }

    @Test
    void patrolKeepsMovingInsideOrdinaryFollowRadiusUntilOneBlock() {
        var patrol = layer(0);
        var exact = new CommandLayer.Params(2.5, 0, 0.3, true);
        var twoBlocks = new Vec3(2, 64, 0);
        assertFalse(layer(0).update(0, FormationKind.ENCIRCLE, A, LEADER, W, twoBlocks, false, exact).move());
        assertTrue(patrol.update(0, FormationKind.ENCIRCLE, A, LEADER, W, twoBlocks, false, exact, true).move());
        assertFalse(patrol.update(1, FormationKind.ENCIRCLE, A, LEADER, W, new Vec3(1, 64, 0), false, exact, true).move());
        assertFalse(CommandLayer.patrolReached(new Vec3(0.8, 64.8, 0), LEADER.pos()));
    }

    @Test
    void skirmishWindowOpensAfterAnExecutedAttackOnly() {
        Rng rng = Rng.seeded(1);
        CommandLayer c = layer(0);
        c.beginTick(FormationKind.ENCIRCLE, true, true, rng);
        assertFalse(c.retreating(), "非游击阵型不后撤");
        c.beginTick(FormationKind.SKIRMISH, false, true, rng);
        assertFalse(c.retreating(), "上一 tick 没在交战");
        c.beginTick(FormationKind.SKIRMISH, true, false, rng);
        assertFalse(c.retreating(), "左键没执行");
        c.beginTick(FormationKind.SKIRMISH, true, true, rng);
        assertTrue(c.retreating());
        assertEquals(CommandLayer.Mode.RETREAT, up(c, 0, FormationKind.SKIRMISH, LEADER, W, new Vec3(5, 64, 5), true, 0).mode());
        int n = 1;
        while (true) {
            c.beginTick(FormationKind.SKIRMISH, true, true, rng);
            if (!c.retreating()) break;
            n++;
        }
        assertTrue(n >= 14 && n <= 28, "窗口 15 + nextInt(15) − 1（开窗当 tick 已减 1）：" + n);
        assertEquals(CommandLayer.Mode.ENGAGE, up(c, 1, FormationKind.SKIRMISH, LEADER, W, new Vec3(5, 64, 5), true, 0).mode());
    }

    /** 需要层换到执行命令（打 → 执行命令，v3_contracts §7）：Brain 在那一 tick 开归队 */
    private static void needReturns(CommandLayer c, long t) {
        c.returns().begin(t, ReturnCommitment.Reason.TARGET_LOST);
    }

    @Test
    void regroupStandsForTheDelayThenSprintsToTheSlotThenFollows() {
        CommandLayer c = layer(0);
        Vec3 far = new Vec3(40, 64, 0);
        assertEquals(CommandLayer.Mode.ENGAGE, up(c, 0, FormationKind.ENCIRCLE, LEADER, W, far, true, 5).mode());
        CommandLayer.Order first = up(c, 1, FormationKind.ENCIRCLE, LEADER, W, far, false, 5);
        assertEquals(CommandLayer.Mode.FOLLOW, first.mode(), "命令层自己不判归队：需要层还没换");
        assertTrue(first.move(), "要走（执行命令成立），需要层才换得过去");
        needReturns(c, 1);
        assertEquals(6, c.wakeAt(), "开归队那一 tick 起就按停顿结束叫醒");
        for (int t = 2; t <= 5; t++) {
            CommandLayer.Order o = up(c, t, FormationKind.ENCIRCLE, LEADER, W, far, false, 5);
            assertEquals(CommandLayer.Mode.REGROUP, o.mode());
            assertFalse(o.move(), "停顿第 " + t + " tick");
            assertFalse(o.wander());
            if (t == 2) assertTrue(c.regroupBegan());
        }
        assertEquals(6, c.wakeAt());
        CommandLayer.Order go = up(c, 6, FormationKind.ENCIRCLE, LEADER, W, far, false, 5);
        assertEquals(CommandLayer.Mode.REGROUP, go.mode());
        assertTrue(go.move() && go.sprint());
        Vec3 slot = CommandLayer.followPoint(FormationKind.ENCIRCLE, LEADER.pos(), 0f, 0, c.homeAngle(), 3);
        assertEquals(slot, go.dest());
        CommandLayer.Order arrived = up(c, 30, FormationKind.ENCIRCLE, LEADER, W, slot.add(new Vec3(0.1, 0, 0.1)), false, 5);
        assertEquals(CommandLayer.Mode.FOLLOW, arrived.mode());
        assertTrue(arrived.wander());
        assertTrue(c.regroupEnded());
        assertEquals(new CommandLayer.Regroup(1, 6, 30), c.lastRegroup());
        assertFalse(c.returns().active());
        assertEquals(-1, c.wakeAt());
    }

    /** 审计 P2（LOD）：每 4 tick 才决策一次时，停顿按服务端绝对 tick 计，delay 20 在第 21–24 tick 的那次决策就开始走（旧写法按调用次数数，84 tick） */
    /** AC-SWIM-AIR-1（TODO 4zal）：跟随半径内本来站定；人在水里（wet）照样要走（寻路走不通时 Navigator 游回岸），出水后恢复站定 */
    @Test
    void inWaterInsideTheFollowRadiusStillMoves() {
        CommandLayer c = layer(0);
        Vec3 near = up(c, 0, FormationKind.ENCIRCLE, LEADER, W, new Vec3(2, 64, 1), false, 0).dest();
        boolean still = false;
        for (int t = 1; t < 40 && !still; t++) {
            CommandLayer.Order o = up(c, t, FormationKind.ENCIRCLE, LEADER, W, near, false, 0);
            still = !o.move();
            if (o.dest() != null) near = o.dest();
        }
        assertTrue(still, "dry and on its spot: stands");
        assertFalse(up(c, 40, FormationKind.ENCIRCLE, LEADER, W, near, false, 0).move());
        c.wet = true;
        assertTrue(up(c, 41, FormationKind.ENCIRCLE, LEADER, W, near, false, 0).move(), "in water: keeps moving, never idles afloat");
        c.wet = false;
        boolean stood = false;
        for (int t = 42; t < 80 && !stood; t++) stood = !up(c, t, FormationKind.ENCIRCLE, LEADER, W, near, false, 0).move();
        assertTrue(stood, "out of the water: stands again");
    }

    @Test
    void regroupDelayIsAbsoluteUnderLod() {
        CommandLayer c = layer(0);
        up(c, 0, FormationKind.ENCIRCLE, LEADER, W, new Vec3(40, 64, 0), true, 20);
        assertTrue(up(c, 4, FormationKind.ENCIRCLE, LEADER, W, new Vec3(40, 64, 0), false, 20).move(), "需要层换之前照常要走");
        needReturns(c, 4);
        long moved = -1;
        for (long t = 8; t < 200; t += 4) {
            if (up(c, t, FormationKind.ENCIRCLE, LEADER, W, new Vec3(40, 64, 0), false, 20).move()) {
                moved = t;
                break;
            }
        }
        assertEquals(24, moved, "失去目标、需要层开归队在 tick 4，delay 20 → tick 24 开始走");
    }

    @Test
    void regroupIsInterruptedByANewTargetAndSkippedNearTheSlot() {
        CommandLayer c = layer(3);
        up(c, 0, FormationKind.WEDGE, LEADER, W, new Vec3(30, 64, 0), true, 0);
        assertEquals(CommandLayer.Mode.FOLLOW, up(c, 1, FormationKind.WEDGE, LEADER, W, new Vec3(30, 64, 0), false, 0).mode());
        needReturns(c, 1);
        CommandLayer.Order o = up(c, 2, FormationKind.WEDGE, LEADER, W, new Vec3(30, 64, 0), false, 0);
        assertEquals(CommandLayer.Mode.REGROUP, o.mode());
        assertTrue(o.move(), "delay 0：接手当 tick 就走");
        assertEquals(CommandLayer.Mode.ENGAGE, up(c, 3, FormationKind.WEDGE, LEADER, W, new Vec3(29, 64, 0), true, 0).mode());
        assertEquals(new CommandLayer.Regroup(1, 1, -1), c.lastRegroup());
        assertFalse(c.returns().active(), "交战打断这一段");
        Vec3 slot = CommandLayer.followPoint(FormationKind.WEDGE, LEADER.pos(), 0f, 3, 0, 3);
        assertEquals(CommandLayer.Mode.FOLLOW, up(c, 4, FormationKind.WEDGE, LEADER, W, slot, false, 0).mode(), "需要层没开归队：照常跟随");
        needReturns(c, 4);
        assertEquals(CommandLayer.Mode.FOLLOW, up(c, 5, FormationKind.WEDGE, LEADER, W, slot, false, 0).mode(), "开了归队但已在阵位：不接手，直接跟随");
        assertFalse(c.returns().active());
        assertFalse(c.regroupBegan());
    }

    /**
     * 牵引区出界（v3_contracts §7 作者裁定续）：宿主给 returnTo = 区心（例：巡逻路线上离兵最近的点）时这一段归队走回区心，不走阵位（路点）；
     * 到了区心跟随半径内这一段结束，之后照常往阵位走（续巡）。已在区心旁就不接手
     */
    @Test
    void leashReturnGoesToTheZoneCentreThenResumesTheStation() {
        CommandLayer c = layer(1);
        CommandLayer.Leader waypoint = new CommandLayer.Leader(B, W, new Vec3(20, 64, 0), 0f);
        Vec3 centre = new Vec3(0, 64, 10), self = new Vec3(0, 64, 30);
        c.update(0, FormationKind.WEDGE, B, waypoint, W, self, true, params(0));
        c.update(1, FormationKind.WEDGE, B, waypoint, W, self, false, params(0));
        c.returns().begin(1, ReturnCommitment.Reason.OUT_OF_SCOPE);
        c.returnTo(centre);
        CommandLayer.Order o = c.update(2, FormationKind.WEDGE, B, waypoint, W, self, false, params(0));
        assertEquals(CommandLayer.Mode.REGROUP, o.mode());
        assertEquals(centre, o.dest(), "回区心，不回路点的阵位");
        assertTrue(o.move() && o.sprint());
        assertFalse(o.exact());
        CommandLayer.Order back = c.update(20, FormationKind.WEDGE, B, waypoint, W, new Vec3(0.5, 64, 11), false, params(0));
        assertTrue(c.regroupEnded());
        assertEquals(new CommandLayer.Regroup(1, 1, 20), c.lastRegroup());
        assertFalse(c.returns().active());
        assertEquals(CommandLayer.Mode.FOLLOW, back.mode(), "回到区心后照常往阵位走（续巡）");
        assertTrue(back.move());
        assertNotEquals(centre, back.dest());
        // 已在区心跟随半径内：这一段不接手
        c.update(30, FormationKind.WEDGE, B, waypoint, W, new Vec3(0.5, 64, 11), true, params(0));
        c.returns().begin(31, ReturnCommitment.Reason.OUT_OF_SCOPE);
        assertEquals(CommandLayer.Mode.FOLLOW, c.update(32, FormationKind.WEDGE, B, waypoint, W, new Vec3(0.5, 64, 11), false, params(0)).mode());
        assertFalse(c.returns().active());
        assertFalse(c.regroupBegan());
    }

    /** v3_contracts §7 第 3 条：没有需要层开归队，交战后离阵位再远也只是跟随（命令层没有自己的「交战 → 归队」状态机） */
    @Test
    void withoutTheNeedLayerThereIsNoRegroup() {
        CommandLayer c = layer(0);
        up(c, 0, FormationKind.WEDGE, LEADER, W, new Vec3(40, 64, 0), true, 5);
        for (int t = 1; t < 20; t++) {
            CommandLayer.Order o = up(c, t, FormationKind.WEDGE, LEADER, W, new Vec3(40, 64, 0), false, 5);
            assertEquals(CommandLayer.Mode.FOLLOW, o.mode());
            assertTrue(o.move());
        }
        assertNull(c.lastRegroup());
    }

    @Test
    void leaderAbsentUsesItsLastSeenPoseInThisWorldOnly() {
        CommandLayer c = layer(1);
        Vec3 self = new Vec3(60, 64, 60);
        CommandLayer.Order none = up(c, 0, FormationKind.PINCER, null, W, self, false, 0);
        assertNull(none.dest(), "从没见过首领：原地不动");
        assertFalse(none.move() || none.wander());
        CommandLayer.Leader seen = new CommandLayer.Leader(A, W, new Vec3(10, 64, -4), 90f);
        up(c, 1, FormationKind.PINCER, seen, W, self, false, 0);
        CommandLayer.Order gone = up(c, 2, FormationKind.PINCER, null, W, self, false, 0);
        assertEquals(CommandLayer.followPoint(FormationKind.PINCER, seen.pos(), 90f, 1, 0, 3), gone.dest());
        assertTrue(gone.move());
        assertNull(up(c, 3, FormationKind.PINCER, null, N, self, false, 0).dest(), "换了维度：没在下界见过首领");
    }

    /** 审计 P2（阵位记忆）：按维度分开记——在下界见过首领不覆盖主世界的记忆；首领换人后不再跟旧首领的位置 */
    @Test
    void anchorsAreKeyedByLeaderAndDimension() {
        CommandLayer c = layer(0);
        Vec3 self = new Vec3(9, 64, 9);
        CommandLayer.Leader ow = new CommandLayer.Leader(A, W, new Vec3(0, 64, 0), 0f);
        up(c, 0, FormationKind.ENCIRCLE, ow, W, self, false, 0);
        up(c, 1, FormationKind.ENCIRCLE, new CommandLayer.Leader(A, N, new Vec3(5, 64, 5), 0f), N, self, false, 0);
        assertEquals(CommandLayer.followPoint(FormationKind.ENCIRCLE, ow.pos(), 0f, 0, c.homeAngle(), 3), up(c, 2, FormationKind.ENCIRCLE, null, W, self, false, 0).dest(),
                "回到主世界：用主世界的记忆");
        assertNull(c.update(3, FormationKind.ENCIRCLE, B, null, W, self, false, params(0)).dest(), "首领换成没见过的 B：不跟 A 的旧位置");
        assertNull(c.update(4, FormationKind.ENCIRCLE, A, null, W, self, false, params(0)).dest(), "换人时清空，A 回来也要重新见到");
        assertNull(c.update(5, FormationKind.ENCIRCLE, null, null, W, self, false, params(0)).dest(), "没有首领");
    }

    /** AC-BRIDGE-4：站位与首领站的格都不安全（1 × 1 柱顶）时给首领旁边的搭上去格、标 exact；不是这种情况 exact 为假 */
    @Test
    void ac_bridge_4_leader_pillar_climbCellWhenEveryStationIsUnsafe() {
        CommandLayer c = layer(3);
        int[] asked = {-1};
        c.spots(new Snapshot.IdleView.Spots() {
            public boolean safe(double x, double y, double z) {
                return false;
            }

            public Vec3 climb(double x, double y, double z, int k) {
                asked[0] = k;
                return new Vec3(Math.floor(x) + 1.5, Math.floor(y), Math.floor(z) + 0.5);
            }
        });
        CommandLayer.Leader top = new CommandLayer.Leader(A, W, new Vec3(0.5, 84, 0.5), 0f);
        CommandLayer.Order o = c.update(0, FormationKind.ENCIRCLE, A, top, W, new Vec3(4.5, 64, 0.5), false, params(0));
        assertTrue(o.move() && o.exact(), "走过去、精确目标");
        assertEquals(3, asked[0], "按阵位编号取格");
        assertEquals(1.5, o.dest().x(), 1e-9);
        assertEquals(84, o.dest().y(), 1e-9);
        CommandLayer d = layer(3);
        d.spots((x, y, z) -> true);
        assertFalse(d.update(0, FormationKind.ENCIRCLE, A, top, W, new Vec3(4.5, 64, 0.5), false, params(0)).exact(), "站位安全时照旧");
    }

    /** AC-BRIDGE-4：水平到了站位但高差 &gt; 1 不算到站（原来水平 ≤ 2.5 且 20 tick 没进展就算）；同层时照旧到站 */
    @Test
    void ac_bridge_4_leader_pillar_heightGapIsNotArrival() {
        CommandLayer c = layer(0);
        CommandLayer.Leader top = new CommandLayer.Leader(A, W, new Vec3(0, 84, 0), 0f);
        CommandLayer.Order o = null;
        for (long t = 0; t < 300; t++) {
            o = c.update(t, FormationKind.ENCIRCLE, A, top, W, new Vec3(0, 64, 0), false, params(0));
        }
        assertTrue(c.homing() && o.move(), "高差 20：300 tick 不判到站");
        CommandLayer s = layer(0);
        for (long t = 0; t < 300; t++) o = s.update(t, FormationKind.ENCIRCLE, A, LEADER, W, new Vec3(0, 64, 0), false, params(0));
        assertFalse(s.homing(), "同层：水平 2.5 格内没进展照旧到站");
    }

    /** AC-BRIDGE-4：站定后首领上到 1.5 格以上的高处，重新跟（首领原地跳 1.25 格不触发） */
    @Test
    void ac_bridge_4_leader_pillar_refollowWhenLeaderClimbs() {
        CommandLayer c = layer(0);
        Vec3 self = new Vec3(0, 64, 0);
        for (long t = 0; t < 300; t++) {
            CommandLayer.Order o = c.update(t, FormationKind.ENCIRCLE, A, LEADER, W, self, false, params(0));
            if (o.dest() != null) self = o.dest();   // 走到站位上
        }
        assertFalse(c.homing());
        c.update(300, FormationKind.ENCIRCLE, A, new CommandLayer.Leader(A, W, new Vec3(0, 65.25, 0), 0f), W, self, false, params(0));
        assertFalse(c.homing(), "跳 1.25 格不重新跟");
        CommandLayer.Order o = c.update(301, FormationKind.ENCIRCLE, A, new CommandLayer.Leader(A, W, new Vec3(0, 70, 0), 0f), W, self, false, params(0));
        assertTrue(c.homing() && o.move(), "首领上了 6 格高处：重新跟");
    }

    /** 审计 D4：站定后首领在站定点附近挪到别的格、站位都不安全时，搭上去格按首领此刻站的格选（宿主 Navigator 按同一格排柱子列），不按旧站定点 */
    @Test
    void ac_bridge_4_leader_pillar_climbCellFollowsTheLeadersCurrentCell() {
        CommandLayer c = layer(0);
        c.spots((x, y, z) -> true);
        Vec3 self = new Vec3(0, 64, 0);
        for (long t = 0; t < 300; t++) {
            CommandLayer.Order o = c.update(t, FormationKind.ENCIRCLE, A, LEADER, W, self, false, params(0));
            if (o.dest() != null) self = o.dest();
        }
        assertFalse(c.homing(), "先站定");
        c.spots(new Snapshot.IdleView.Spots() {
            public boolean safe(double x, double y, double z) {
                return false;
            }

            public Vec3 climb(double x, double y, double z, int k) {
                return new Vec3(Math.floor(x) + 1.5, Math.floor(y), Math.floor(z) + 0.5);
            }
        });
        CommandLayer.Leader moved = new CommandLayer.Leader(A, W, new Vec3(1.2, 64, 0.5), 0f);
        CommandLayer.Order o = c.update(300, FormationKind.ENCIRCLE, A, moved, W, self, false, params(0));
        assertFalse(c.homing(), "挪 1.2 格不重新跟（站定半径 1.5）");
        assertEquals(2.5, o.dest().x(), 1e-9, "按首领现在的格（x 1）旁边选，不按旧站定点（x 0）");
    }

    /** 审计 D6：搭上去的一段里首领下到平地（离开那一层 > 1.5 格）后不再选搭上去格，回到一般站位 */
    @Test
    void ac_bridge_4_leader_pillar_climbEpisodeEndsWhenLeaderComesDown() {
        CommandLayer c = layer(3);
        boolean[] high = {true};
        c.spots(new Snapshot.IdleView.Spots() {
            public boolean safe(double x, double y, double z) {
                return !high[0];
            }

            public Vec3 climb(double x, double y, double z, int k) {
                return new Vec3(Math.floor(x) + 1.5, Math.floor(y), Math.floor(z) + 0.5);
            }

            public boolean perched(double x, double y, double z) {
                return high[0];
            }
        });
        CommandLayer.Leader top = new CommandLayer.Leader(A, W, new Vec3(0.5, 84, 0.5), 0f);
        assertTrue(c.update(0, FormationKind.ENCIRCLE, A, top, W, new Vec3(6.5, 64, 0.5), false, params(0)).exact(), "首领在柱顶：搭上去");
        high[0] = false;
        CommandLayer.Leader down = new CommandLayer.Leader(A, W, new Vec3(3.5, 64, 3.5), 0f);
        CommandLayer.Order o = c.update(1, FormationKind.ENCIRCLE, A, down, W, new Vec3(6.5, 64, 0.5), false, params(0));
        assertFalse(o.exact(), "首领下到平地：不再选首领旁边的搭上去格");
    }
    /** 首领在 1 × 1 柱顶、搭上去格 = 首领格 +x 一格的桩；joined 由 j[0] 定 */
    private static Snapshot.IdleView.Spots pillarSpots(boolean[] j) {
        return new Snapshot.IdleView.Spots() {
            public boolean safe(double x, double y, double z) {
                return false;
            }

            public Vec3 climb(double x, double y, double z, int k) {
                return new Vec3(Math.floor(x) + 1.5, Math.floor(y), Math.floor(z) + 0.5);
            }

            public boolean perched(double x, double y, double z) {
                return true;
            }

            public boolean joined(double x, double y, double z, double lx, double ly, double lz) {
                return j[0];
            }
        };
    }

    /** AC-BRIDGE-6 0.8.1 ①：搭上去站定后不按 home.relocate 换方位（relocate = 1 时原来每 tick 都重新跟） */
    @Test
    void ac_bridge_6_squad_pillar_noRelocateWhileClimbed() {
        CommandLayer c = new CommandLayer(0, new CommandLayer.Home(3, 0.5, 0.5, 60, 1.0), Rng.seeded(5));
        c.spots(pillarSpots(new boolean[]{true}));
        CommandLayer.Leader top = new CommandLayer.Leader(A, W, new Vec3(0.5, 84, 0.5), 0f);
        Vec3 self = new Vec3(1.5, 84, 0.5);
        c.update(0, FormationKind.ENCIRCLE, A, top, W, self, false, params(0));
        assertFalse(c.homing(), "站在搭上去格中心：到站");
        for (long t = 1; t < 300; t++) {
            CommandLayer.Order o = c.update(t, FormationKind.ENCIRCLE, A, top, W, self, false, params(0));
            assertFalse(c.homing(), "tick " + t + "：搭上去的一段里不换方位");
            assertEquals(1.5, o.dest().x(), 1e-9);
        }
    }

    /** AC-BRIDGE-6 0.8.1 ②：站定后被挤出搭上去格、脚下与首领不相连，连续 20 tick 就重新跟；相连时不动；同层不相连的停滞放弃不受 CLIMB_TRIES 上限 */
    @Test
    void ac_bridge_6_squad_pillar_rehomesWhenNotJoined() {
        boolean[] j = {true};
        CommandLayer c = layer(1);
        c.spots(pillarSpots(j));
        CommandLayer.Leader top = new CommandLayer.Leader(A, W, new Vec3(0.5, 84, 0.5), 0f);
        Vec3 spot = new Vec3(1.5, 84, 0.5), off = new Vec3(1.5, 84, 1.4);
        c.update(0, FormationKind.ENCIRCLE, A, top, W, spot, false, params(0));
        assertFalse(c.homing());
        for (long t = 1; t < 60; t++) c.update(t, FormationKind.ENCIRCLE, A, top, W, off, false, params(0));
        assertFalse(c.homing(), "挤开 0.9 格但脚下仍相连：不重新跟");
        j[0] = false;
        long t = 60;
        for (; t < 79; t++) {
            c.update(t, FormationKind.ENCIRCLE, A, top, W, off, false, params(0));
            assertFalse(c.homing(), "不相连不满 20 tick（" + (t - 59) + "）");
        }
        c.update(t++, FormationKind.ENCIRCLE, A, top, W, off, false, params(0));
        assertTrue(c.homing(), "不相连满 20 tick：重新跟");
        java.util.Set<Integer> ks = new java.util.HashSet<>();
        for (; t < 900; t++) {
            c.update(t, FormationKind.ENCIRCLE, A, top, W, off, false, params(0));
            assertTrue(c.homing(), "同层不相连不就地站定（tick " + t + "）");
            ks.add(c.climbK());
        }
        assertTrue(ks.size() > CommandLayer.CLIMB_TRIES + 1, "换格次数不受 CLIMB_TRIES 上限：" + ks);
    }

    /** AC-HOME-3 用的落点：首领 (0.5, 74, 0.5) 脚下 3 × 3 平台内安全；buildOut 按 build 给格中心或 null */
    private static Snapshot.IdleView.Spots platform(boolean build) {
        return new Snapshot.IdleView.Spots() {
            public boolean safe(double x, double y, double z) {
                return Math.max(Math.abs(x - 0.5), Math.abs(z - 0.5)) <= 1.5;
            }

            public Vec3 buildOut(double x, double y, double z) {
                return build ? new Vec3(Math.floor(x) + 0.5, Math.floor(y), Math.floor(z) + 0.5) : null;
            }

            public boolean platform(double x, double y, double z) {
                return true;
            }
        };
    }

    /** AC-HOME-3：站位在平台外、搭得出去：保留原站位（格中心、首领脚高），精确目标，不排柱子列（climbK −1） */
    @Test
    void ac_home_3_keepsUnsafeSpotWhenBuildable() {
        CommandLayer c = layer(2);
        c.spots(platform(true));
        CommandLayer.Leader top = new CommandLayer.Leader(A, W, new Vec3(0.5, 74, 0.5), 0f);
        CommandLayer.Order o = c.update(0, FormationKind.ENCIRCLE, A, top, W, new Vec3(0.5, 74, 0.5), false, params(0));
        Vec3 raw = CommandLayer.followPoint(FormationKind.ENCIRCLE, top.pos(), 0f, 2, c.homeAngle(), 3);
        assertTrue(o.move() && o.exact(), "走过去、精确目标");
        assertEquals(Math.floor(raw.x()) + 0.5, o.dest().x(), 1e-9, "不换方位、不往里收");
        assertEquals(Math.floor(raw.z()) + 0.5, o.dest().z(), 1e-9);
        assertEquals(74, o.dest().y(), 1e-9);
        assertEquals(-1, c.climbK(), "不是首领旁的搭上去格");
    }

    /** AC-HOME-3：没方块 / 改地形关（buildOut 给 null）时照旧往里收到平台内，不标 exact */
    @Test
    void ac_home_3_retractsWithoutBlocks() {
        CommandLayer c = layer(2);
        c.spots(platform(false));
        CommandLayer.Leader top = new CommandLayer.Leader(A, W, new Vec3(0.5, 74, 0.5), 0f);
        CommandLayer.Order o = c.update(0, FormationKind.ENCIRCLE, A, top, W, new Vec3(0.5, 74, 0.5), false, params(0));
        assertFalse(o.exact());
        assertTrue(Math.max(Math.abs(o.dest().x() - 0.5), Math.abs(o.dest().z() - 0.5)) <= 1.5, "收进平台：" + o.dest());
    }

    /** Desired boundary: reaching the radius cannot stand down on a disconnected pillar. */
    @Test void disconnectedInsideClimbArrivalRadiusMustKeepFollowing() {
        var c=layer(1);c.spots(pillarSpots(new boolean[]{false}));
        var top=new CommandLayer.Leader(A,W,new Vec3(.5,84,.5),0f);
        var inside=new Vec3(1.9,84,.3);
        c.update(0,FormationKind.ENCIRCLE,A,top,W,inside,false,params(0));
        assertTrue(c.homing(),"within .5 of climbSpot but not joined must not settle");
    }

    /** Desired boundary: connectivity loss inside the arrival radius must still get another real attempt. */
    @Test void settledDisconnectedInsideClimbArrivalRadiusMustRetry() {
        boolean[] joined={true};var c=layer(1);c.spots(pillarSpots(joined));
        var top=new CommandLayer.Leader(A,W,new Vec3(.5,84,.5),0f);
        c.update(0,FormationKind.ENCIRCLE,A,top,W,new Vec3(1.5,84,.5),false,params(0));
        assertFalse(c.homing());joined[0]=false;
        boolean moved=false;
        for(int tick=1;tick<=100;tick++)moved|=c.update(tick,FormationKind.ENCIRCLE,A,top,W,new Vec3(1.9,84,.3),false,params(0)).move();
        assertTrue(moved,"disconnected within .5 must not remain idle forever");
    }

    /** Retry must leave the disconnected target after the existing timeout, then stand down once the new landing is connected. */
    @Test void disconnectedInsideRadiusSelectsAnotherLandingAndSettlesAfterConnection() {
        boolean[] joined={false};var requested=new java.util.ArrayList<Integer>();
        var old=new Vec3(1.5,84,.5);var next=new Vec3(2.5,84,.5);
        var c=layer(1);
        c.spots(new Snapshot.IdleView.Spots() {
            public boolean safe(double x,double y,double z) {return false;}
            public boolean perched(double x,double y,double z) {return true;}
            public boolean joined(double x,double y,double z,double lx,double ly,double lz) {return joined[0];}
            public Vec3 climb(double x,double y,double z,int k) {requested.add(k);return k>=24?next:old;}
        });
        var top=new CommandLayer.Leader(A,W,new Vec3(.5,84,.5),0f);
        var self=new Vec3(1.9,84,.3);
        boolean changed=false;long at=0;
        for(;at<=250;at++) {
            var order=c.update(at,FormationKind.ENCIRCLE,A,top,W,self,false,params(0));
            assertTrue(c.homing(),"disconnected landing cannot silently stand down at tick "+at);
            if(next.equals(order.dest())) {
                assertTrue(order.move() && order.exact(),"new landing must request actual navigation");
                changed=true;break;
            }
        }
        assertTrue(changed,"existing GIVE_UP must select a different climb landing");
        assertTrue(at>=100,"do not replace the existing retry timeout with per-tick rerolls");
        assertEquals(2,requested.size(),"one initial landing, one timed replacement");
        joined[0]=true;
        var arrived=c.update(++at,FormationKind.ENCIRCLE,A,top,W,next,false,params(0));
        assertFalse(c.homing());assertFalse(arrived.move());
        for(int i=0;i<200;i++)assertFalse(c.update(++at,FormationKind.ENCIRCLE,A,top,W,next,false,params(0)).move());
        assertEquals(2,requested.size(),"connected arrival must not churn landing selection");
    }
}
