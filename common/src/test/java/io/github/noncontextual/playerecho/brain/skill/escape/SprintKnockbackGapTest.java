package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * D5（11-05 夜）：疾跑击退以 AttackAtom 的真实命中为准——打中才转身，打空回接近重打，两下都没打中算失败。
 * R3-11：准星没对上不出手；触及内冷却没好不按前进（太近后退）；冷却好且对上了疾跑冲进去打。
 * R4-1：触及内已在疾跑、冷却满时准星没对上不松前进，对上了带疾跑出手
 */
class SprintKnockbackGapTest {
    private static final int SWORD = 0, FOE = 1;

    private final Snapshot s = new Snapshot();
    private final List<Intent> out = new ArrayList<>();
    private final SprintKnockbackGap g = new SprintKnockbackGap();
    private SkillRun run;

    SprintKnockbackGapTest() {
        s.tick = 100;
        s.self.pos = new Vec3(0, 64, 0);
        s.self.eye = new Vec3(0, 64 + Ballistics.EYE, 0);
        s.self.onGround = true;
        s.self.food = 20;
        s.self.sprinting = true;
        s.self.attackProgress = 1;
        // 敌人在 +x：原版 yaw −90 正对着它（准星对上，R3-11 起出手要判准星）
        s.self.yaw = -90;
        s.inv.selected = SWORD;
        s.inv.slots.put(ItemIds.SWORD, SWORD);
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.id = FOE;
        e.pos = new Vec3(2, 64, 0);
        e.eye = new Vec3(2, 64 + Ballistics.EYE, 0);
        e.dist = 2;
        e.visible = true;
        e.inReach = true;
        s.targets.add(e);
    }

    private SkillContext ctx() {
        return new SkillContext(s, null, null, null, null, Rng.seeded(1));
    }

    private void begin() {
        run = g.start(ctx());
        g.started();
    }

    /** 下一 tick：回报里左键执行过（hit = 落在敌人身上）或没有回报 */
    private Status tick(Snapshot.Outcome attack, boolean hit) {
        out.clear();
        s.report.reset();
        s.report.attack = attack;
        s.report.hitEntity = hit;
        s.report.hitId = hit ? FOE : -1;
        Status st = g.tick(run, ctx(), out::add);
        s.tick++;
        return st;
    }

    private boolean clicked() {
        return out.stream().anyMatch(i -> i.get(Channel.MOUSE_L) == Button.CLICK);
    }

    private Move move() {
        return out.stream().filter(i -> i.has(Channel.MOVE_PLANAR)).map(i -> (Move) i.get(Channel.MOVE_PLANAR)).findFirst().orElse(null);
    }

    private boolean sprintKey() {
        return out.stream().anyMatch(i -> Boolean.TRUE.equals(i.get(Channel.SPRINT)));
    }

    /** 敌人挪到 +x 方向 d 格（3 格内在触及内） */
    private void foeAt(double d) {
        Snapshot.EnemyView e = s.targets.get(0);
        e.pos = new Vec3(d, 64, 0);
        e.eye = new Vec3(d, 64 + Ballistics.EYE, 0);
        e.dist = d;
        e.inReach = d <= 3;
    }

    @Test
    void turnsOnlyAfterTheHitLands() {
        begin();
        assertEquals(Status.RUNNING, tick(Snapshot.Outcome.NONE, false));
        assertTrue(clicked(), "sprinting, in reach, full cooldown: one sprint hit");
        assertEquals("hit", g.phase());
        // 左键执行了、没落在敌人身上 = 打空：不转身，回接近重打
        assertEquals(Status.RUNNING, tick(Snapshot.Outcome.EXECUTED, false));
        assertEquals("approach", g.phase(), "a swing that did not land does not start the turn");
        assertEquals(Status.RUNNING, tick(Snapshot.Outcome.NONE, false));
        assertTrue(clicked(), "retries the hit");
        assertEquals(Status.RUNNING, tick(Snapshot.Outcome.EXECUTED, true));
        assertEquals("turn", g.phase(), "the hit landed on the foe: turn and run");
    }

    @Test
    void twoMissesFail() {
        begin();
        tick(Snapshot.Outcome.NONE, false);
        tick(Snapshot.Outcome.EXECUTED, false);
        tick(Snapshot.Outcome.NONE, false);
        assertEquals("hit", g.phase());
        assertEquals(Status.FAILURE, tick(Snapshot.Outcome.EXECUTED, false), "the second miss ends the technique");
    }

    /** 重进接近时接近时限从重进算：第一下打空时已用掉的接近时间不让重打直接超时 */
    @Test
    void approachLimitRestartsAfterAMiss() {
        begin();
        s.self.attackProgress = 0;
        for (int i = 0; i < 18; i++) assertEquals(Status.RUNNING, tick(Snapshot.Outcome.NONE, false), "waiting for the cooldown " + i);
        s.self.attackProgress = 1;
        tick(Snapshot.Outcome.NONE, false);
        assertEquals("hit", g.phase());
        tick(Snapshot.Outcome.EXECUTED, false);
        assertEquals("approach", g.phase());
        s.self.attackProgress = 0;
        for (int i = 0; i < 10; i++) assertEquals(Status.RUNNING, tick(Snapshot.Outcome.NONE, false), "re-approach " + i);
    }

    /** R3-11：Basis.SEEN 的准星由技能判——朝向偏 90° 且服务端准星不在它身上时不出手、也不往它身上冲；转过来了才打。
     *  没在疾跑（R4-1 起触及内已在疾跑、冷却满时按住前进等准星，见 keepsSprintWhileAimingInReach） */
    @Test
    void noStrikeWithoutAim() {
        s.self.yaw = 0;
        s.self.sprinting = false;
        begin();
        for (int i = 0; i < 3; i++) {
            assertEquals(Status.RUNNING, tick(Snapshot.Outcome.NONE, false));
            assertFalse(clicked(), "facing 90° off the foe: no click " + i);
            assertTrue(move().forward() <= 0, "in reach, not aimed, not sprinting: no forward " + i);
            assertEquals("approach", g.phase());
        }
        s.self.yaw = -90;
        s.self.sprinting = true;
        assertEquals(Status.RUNNING, tick(Snapshot.Outcome.NONE, false));
        assertTrue(clicked(), "facing the foe now: sprint hit");
        assertEquals("hit", g.phase());
    }

    /** R4-1（int3t t21279–21281）：触及内已在疾跑、冷却满，准星偏 1 tick——按住前进 + 疾跑键不松、不出手；对上了带疾跑出手 */
    @Test
    void keepsSprintWhileAimingInReach() {
        List<String> lines = new ArrayList<>();
        SprintKnockbackGap.debug = lines::add;
        try {
            foeAt(2.4);
            s.self.yaw = -60;
            begin();
            tick(Snapshot.Outcome.NONE, false);
            assertFalse(clicked(), "30° off the foe: no click");
            assertEquals(1, move().forward(), "sprinting and ready in reach: keep pressing forward while aiming");
            assertTrue(sprintKey(), "keep the sprint key");
            assertEquals("approach", g.phase());
            s.self.yaw = -90;
            tick(Snapshot.Outcome.NONE, false);
            assertTrue(clicked(), "aimed now: strike");
            assertEquals("hit", g.phase());
            assertTrue(lines.stream().anyMatch(l -> l.contains("phase=approach->hit") && l.contains("act=click") && l.contains("sprinting=true")), String.join("\n", lines));
            assertTrue(lines.stream().noneMatch(l -> l.contains("act=hold") || l.contains("act=back")), String.join("\n", lines));
        } finally {
            SprintKnockbackGap.debug = null;
        }
    }

    /** R3-11：服务端准星在它身上也算对上（朝向偏差再大） */
    @Test
    void serverCrosshairCountsAsAimed() {
        s.self.yaw = 0;
        s.targets.get(0).crosshair = true;
        begin();
        tick(Snapshot.Outcome.NONE, false);
        assertTrue(clicked());
    }

    /** R3-11：触及内冷却没好：不按前进、不疾跑；比 BACK 近就后退，BACK 到触及之间原地等；触及外走近不疾跑 */
    @Test
    void noForwardWhileInReachOnCooldown() {
        s.self.attackProgress = 0.3f;
        begin();
        foeAt(2.0);
        tick(Snapshot.Outcome.NONE, false);
        assertFalse(clicked());
        assertEquals(-1, move().forward(), "closer than BACK on cooldown: back off");
        assertFalse(sprintKey());
        foeAt(2.8);
        tick(Snapshot.Outcome.NONE, false);
        assertEquals(0, move().forward(), "between BACK and reach on cooldown: hold, do not run through the foe");
        assertFalse(sprintKey());
        foeAt(3.8);
        tick(Snapshot.Outcome.NONE, false);
        assertEquals(1, move().forward(), "out of reach on cooldown: walk in");
        assertFalse(sprintKey(), "no sprint until the cooldown is ready");
        assertEquals("approach", g.phase());
    }

    /** R3-11：冷却好、准星对上：按前进 + 疾跑冲进去，疾跑起来那一 tick 出手；诊断行带阶段、动作 */
    @Test
    void strikesWhenReadyAndAimed() {
        List<String> lines = new ArrayList<>();
        SprintKnockbackGap.debug = lines::add;
        try {
            s.self.sprinting = false;
            s.self.attackProgress = 0.5f;
            begin();
            foeAt(2.7);
            for (int i = 0; i < 3; i++) {
                tick(Snapshot.Outcome.NONE, false);
                assertFalse(clicked(), "cooldown " + i);
                assertEquals(0, move().forward());
            }
            s.self.attackProgress = 1;
            tick(Snapshot.Outcome.NONE, false);
            assertFalse(clicked(), "not sprinting yet: no click");
            assertEquals(1, move().forward(), "ready and aimed: run in");
            assertTrue(sprintKey(), "with the sprint key");
            s.self.sprinting = true;
            foeAt(2.4);
            tick(Snapshot.Outcome.NONE, false);
            assertTrue(clicked(), "sprinting, ready, aimed, in reach: strike");
            assertEquals("hit", g.phase());
            assertTrue(lines.stream().anyMatch(l -> l.contains("phase=approach->hit") && l.contains("act=click") && l.contains("sprinting=true")), String.join("\n", lines));
            assertTrue(lines.stream().anyMatch(l -> l.contains("act=hold")), String.join("\n", lines));
        } finally {
            SprintKnockbackGap.debug = null;
        }
    }

    // ---- hotbar_v2 §1 §2：武器只在背包主区也可行，出手前由统一前奏取上来 ----

    @Test
    void aSwordOnlyInThePackIsFeasibleAndIsTheMoveItem() {
        assertTrue(g.feasible(ctx()));
        assertNull(g.moveItem(ctx()), "sword on the hotbar: nothing to fetch");
        s.inv.slots.remove(ItemIds.SWORD);
        assertFalse(g.feasible(ctx()), "no weapon anywhere: infeasible");
        s.inv.packSlots.put(ItemIds.SWORD, 22);
        assertTrue(g.feasible(ctx()), "feasible = carried anywhere");
        assertEquals(ItemIds.SWORD, g.moveItem(ctx()), "fetch the sword before the sprint hit");
    }

    /** R6-9（n3_3 int3h t98758）：接近途中剑被挪进背包（整理那一步 / 取物撞上别的背包事务在退避）→ 不失败，等统一前奏取上来再打；身上哪儿都没有才失败 */
    @Test
    void aSwordMovedIntoThePackMidApproachIsWaitedForNotAFailure() {
        begin();
        s.inv.slots.remove(ItemIds.SWORD);
        s.inv.packSlots.put(ItemIds.SWORD, 9);
        for (int i = 0; i < 3; i++) {
            assertEquals(Status.RUNNING, tick(Snapshot.Outcome.NONE, false), "sword in the pack: wait for the fetch " + i);
            assertFalse(clicked());
            assertEquals("approach", g.phase());
        }
        assertEquals(ItemIds.SWORD, g.moveItem(ctx()), "the running technique reports the sword for the prelude");
        s.inv.packSlots.remove(ItemIds.SWORD);
        s.inv.slots.put(ItemIds.SWORD, 1);
        s.inv.selected = 1;
        assertEquals(Status.RUNNING, tick(Snapshot.Outcome.NONE, false));
        assertTrue(clicked(), "fetched onto the hotbar: the sprint hit goes on");
        assertEquals("hit", g.phase());
    }

    @Test
    void noWeaponAnywhereMidApproachFails() {
        begin();
        s.inv.slots.remove(ItemIds.SWORD);
        assertEquals(Status.FAILURE, tick(Snapshot.Outcome.NONE, false));
    }

    // ---------------- E4b（pvp_092b，AC-RETREAT-OPEN-1）：转身 / 跑跳的方向走公用选方向 ----------------

    /** 地面顶面 y = 64（y &lt; 64 实心）；walls 里的 (x, z) 两格高是墙；floorR &gt; 0 时只有水平半径 floorR 内有地面（台子） */
    private static io.github.noncontextual.playerecho.brain.control.nav.BlockGrid ground(double floorR, int[]... walls) {
        return new io.github.noncontextual.playerecho.brain.control.nav.BlockGrid() {
            @Override
            public int cell(int x, int y, int z) {
                if (y < 64) return floorR <= 0 || Math.hypot(x + 0.5, z + 0.5) <= floorR ? io.github.noncontextual.playerecho.brain.control.nav.Cell.SOLID : io.github.noncontextual.playerecho.brain.control.nav.Cell.OPEN;
                for (int[] w : walls) if (w[0] == x && w[1] == z && y <= 65) return io.github.noncontextual.playerecho.brain.control.nav.Cell.SOLID;
                return io.github.noncontextual.playerecho.brain.control.nav.Cell.OPEN;
            }

            @Override
            public int breakTicks(int x, int y, int z) {
                return NO_BREAK;
            }

            @Override
            public boolean hasBlocks() {
                return false;
            }
        };
    }

    /** 打中、转身、跑 n tick（位置不动）：每 tick 的 LOOK 偏航与是否起跳 */
    private List<double[]> runAfterHit(SprintKnockbackGap k, int n) {
        run = k.start(ctx());
        k.started();
        List<double[]> seen = new ArrayList<>();
        for (int i = 0; i < n + 2; i++) {
            out.clear();
            s.report.reset();
            s.report.attack = i == 1 ? Snapshot.Outcome.EXECUTED : Snapshot.Outcome.NONE;
            s.report.hitEntity = i == 1;
            s.report.hitId = i == 1 ? FOE : -1;
            k.tick(run, ctx(), out::add);
            s.tick++;
            if (i < 2) continue;
            double yaw = Double.NaN;
            boolean jump = false;
            for (Intent it : out) {
                if (it.get(Channel.LOOK) instanceof io.github.noncontextual.playerecho.brain.core.Aim a) {
                    Vec3 d = a.at().sub(s.self.eye);
                    yaw = Ballistics.yawTo(d.x(), d.z());
                }
                jump |= Boolean.TRUE.equals(it.get(Channel.JUMP));
            }
            seen.add(new double[]{yaw, jump ? 1 : 0});
        }
        return seen;
    }

    /** 最后一个交了视角的 tick 的偏航（跳完、位置不动时技能已结束，之后不交） */
    private static double lastYaw(List<double[]> seen) {
        for (int i = seen.size() - 1; i >= 0; i--) if (!Double.isNaN(seen.get(i)[0])) return seen.get(i)[0];
        return Double.NaN;
    }

    /** 空旷平地：有网格的转身 / 跑跳与没网格（改前）逐 tick 相同——正背离，着地就跳 */
    @Test
    void openGroundRunsStraightAwayAsBefore() {
        var before = runAfterHit(new SprintKnockbackGap(), 8);
        var after = runAfterHit(new SprintKnockbackGap(() -> ground(0)), 8);
        assertEquals(before.size(), after.size());
        for (int i = 0; i < before.size(); i++) assertArrayEquals(before.get(i), after.get(i), 1e-9, "tick " + i);
        assertEquals(90, lastYaw(before), 1e-6, "away from the foe at +x");
        assertTrue(after.stream().anyMatch(v -> v[1] == 1), "jumps on open ground");
    }

    /** 正背离（−x）3 格处一面 3 格宽的墙（死胡同）：跑的方向取绕开墙的一侧，不朝墙跑 */
    @Test
    void wallBehindRunsAroundIt() {
        var k = new SprintKnockbackGap(() -> ground(0, new int[]{-3, -1}, new int[]{-3, 0}, new int[]{-3, 1}));
        var seen = runAfterHit(k, 6);
        double yaw = lastYaw(seen);
        assertTrue(Math.abs(yaw - 90) >= 45 - 1e-6, "turns well off the dead end, got " + yaw);
    }

    /** 站在半径 1.5 格的台子上（四周 3 格内都会掉下去）：不起跳 */
    @Test
    void noJumpWhenTheLandingIsUnsafe() {
        var seen = runAfterHit(new SprintKnockbackGap(() -> ground(1.5)), 8);
        assertTrue(seen.stream().noneMatch(v -> v[1] == 1), "never jumps off the platform");
    }

    // ---------------- red_ledger §7（设计者 11-12 选 A + C）：跑世界方向；撞墙重选两次再放弃 ----------------

    /** 打中、转身后在空中跑 n tick（不起跳）：每 tick 先 move 改位置 / 敌人，再 tick；返回 RUN 段每 tick 的 LOOK 偏航，技能结束时停 */
    private List<Double> airRun(SprintKnockbackGap k, int n, java.util.function.IntConsumer move, Status[] end) {
        run = k.start(ctx());
        k.started();
        List<Double> seen = new ArrayList<>();
        for (int i = 0; i < n + 2; i++) {
            out.clear();
            s.report.reset();
            s.report.attack = i == 1 ? Snapshot.Outcome.EXECUTED : Snapshot.Outcome.NONE;
            s.report.hitEntity = i == 1;
            s.report.hitId = i == 1 ? FOE : -1;
            if (i >= 2) {
                s.self.onGround = false;
                move.accept(i - 2);
            }
            Status st = k.tick(run, ctx(), out::add);
            s.tick++;
            if (st != Status.RUNNING) {
                end[0] = st;
                break;
            }
            if (!k.phase().equals("run")) continue;
            for (Intent it : out) if (it.get(Channel.LOOK) instanceof io.github.noncontextual.playerecho.brain.core.Aim a) {
                Vec3 d = a.at().sub(s.self.eye);
                seen.add(Ballistics.yawTo(d.x(), d.z()));
            }
        }
        return seen;
    }

    private void selfAt(double x, double z) {
        s.self.pos = new Vec3(x, 64, z);
        s.self.eye = new Vec3(x, 64 + Ballistics.EYE, z);
    }

    /** A：转身时选定的世界方向不随对手绕到侧面而转（改前 = 实时背离 + 偏角，敌人到 +z 时会转向 −z） */
    @Test
    void runsTheWorldDirectionChosenAtTheTurn() {
        Status[] end = {null};
        var seen = airRun(new SprintKnockbackGap(() -> ground(0)), 12, i -> {
            selfAt(-0.3 * (i + 1), 0);
            Snapshot.EnemyView e = s.targets.get(0);
            e.pos = new Vec3(-0.3 * (i + 1), 64, 2);
            e.eye = new Vec3(-0.3 * (i + 1), 64 + Ballistics.EYE, 2);
        }, end);
        assertTrue(seen.size() >= 10, "still running, got " + seen.size() + " end " + end[0]);
        for (double y : seen) assertEquals(90, y, 1e-6, "keeps the world direction (−x) chosen when the hit landed");
    }

    /** C：按着前进不走动 BLOCKED tick → 去掉撞上的方向重选；重选两次还撞 → 放弃（没拉开 = 失败） */
    @Test
    void wallBlockedRescoresTwiceThenGivesUp() {
        Status[] end = {null};
        var seen = airRun(new SprintKnockbackGap(() -> ground(0)), 40, i -> {}, end);
        assertEquals(Status.FAILURE, end[0], "gives up after two re-scores");
        java.util.LinkedHashSet<Long> dirs = new java.util.LinkedHashSet<>();
        for (double y : seen) dirs.add(Math.round(y));
        assertEquals(3, dirs.size(), "first pick + two re-scores: " + dirs);
        Long[] d = dirs.toArray(new Long[0]);
        assertEquals(90, d[0]);
        for (int a = 0; a < 3; a++) for (int b = a + 1; b < 3; b++) assertTrue(Math.abs(((d[a] - d[b]) % 360 + 540) % 360 - 180) >= 45, "re-scored outside the blocked sector: " + dirs);
        // 每次撞满 BLOCKED tick（RUN 第一 tick 没有上一 tick 的位置、不算）：放弃在第 3 次撞满那 tick
        assertTrue(seen.size() >= 3 * SprintKnockbackGap.BLOCKED - 1 && seen.size() <= 3 * SprintKnockbackGap.BLOCKED + 2, "run ticks " + seen.size());
    }
}
