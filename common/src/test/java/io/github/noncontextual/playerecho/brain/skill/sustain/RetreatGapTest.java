package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.AtomFailMemory;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** first_principles_1104 S2-1 A2；v3_contracts §6 M5-A：步行后撤拉开（RetreatGap）——被选中才做、手段、成功与失败（失败记忆） */
class RetreatGapTest {
    private final EatFix f = new EatFix();
    private final AtomFailMemory fails = new AtomFailMemory();

    RetreatGapTest() {
        f.snap.primary = "retreatGap";
        f.habits.nums.put("retreat.patience", 5.0);
    }

    private SkillContext ctx() {
        return new SkillContext(f.snap, null, EatFix.EAT_L, f.habits, null, f.rng, 4, fails);
    }

    private boolean tick(RetreatGap g) {
        SkillRun mount = new SkillRun(g, null, Band.MAIN, 4, 0, null);
        g.tick(mount, ctx(), f);
        return g.active(f.snap.tick);
    }

    /** 看得见的目标在 +z 方向 d 格 */
    private Snapshot.EnemyView enemy(double d) {
        Snapshot.EnemyView e = f.enemy(d);
        e.visible = true;
        return e;
    }

    /** 贴身没窗口 → 朝远离对手的方向拉开、看着对手（heal.facing = toward 不疾跑）；对手被击退到近门外 → 窗口出现，成功、交回需要层 */
    @Test
    void pullsAwayUntilTheWindowOpens() {
        RetreatGap g = new RetreatGap(null);
        enemy(2.0);
        assertTrue(tick(g));
        Steer s = (Steer) f.get(Channel.MOVE_PLANAR);
        assertEquals(0, s.dx(), 1e-9);
        assertTrue(s.dz() < 0, "away from the opponent at +z");
        assertEquals(f.snap.target().eye, ((Aim) f.get(Channel.LOOK)).at());
        assertNull(f.get(Channel.SPRINT));
        f.next();
        enemy(3.0);
        assertTrue(tick(g));
        f.next();
        enemy(20.0);
        assertFalse(tick(g), "nothing can reach me any more: Sustain eats");
        assertTrue(f.out.isEmpty());
        assertEquals(1, g.successes());
        assertEquals(0, g.failures());
        // 成功后歇一会儿再进候选：这段里需要层按新局面重选
        assertFalse(g.feasible(ctx()));
        assertTrue(g.feasibleAgainAt(ctx()) > f.snap.tick);
        f.next();
        enemy(2.0);
        assertFalse(tick(g), "resting after success");
    }

    /** 窗口里挨不着了、或目标没了：成功 */
    @Test
    void succeedsWhenFarOrGone() {
        RetreatGap far = new RetreatGap(null);
        enemy(2.0);
        assertTrue(tick(far));
        f.next();
        enemy(6.5);
        assertTrue(tick(far), "he still catches up within the window");
        f.next();
        enemy(16);
        assertFalse(tick(far), "out of his reach for the whole window");
        assertEquals(1, far.successes());
        RetreatGap gone = new RetreatGap(null);
        f.next();
        enemy(2.0);
        assertTrue(tick(gone));
        f.next();
        f.noEnemy();
        assertFalse(tick(gone), "target gone");
        assertEquals(1, gone.successes());
        assertEquals(0, gone.failures());
    }

    /**
     * patience tick 内距离没增加 → 失败：按前提签名记进失败记忆（LEGS，按做法 id，backoff_audit_1207 §6.3 H2）。前提不变时不立刻重复，
     * 把握回升到 cost（hp 6 / 20：0.5 × 0.3）后再选；前提变了（对手距离换档）立刻可选
     */
    @Test
    void stalledRetreatFailsIntoFailMemory() {
        RetreatGap g = new RetreatGap(null);
        enemy(2.0);
        for (int i = 0; i < 5; i++) {
            assertTrue(tick(g), "tick " + i);
            f.next();
            enemy(2.0);
        }
        assertFalse(tick(g), "patience used up");
        assertEquals(1, g.failures());
        assertEquals(0, g.successes());
        long key = ("gap:retreatGap").hashCode();
        assertEquals(1, fails.strikes(AtomFailMemory.Kind.LEGS, key));
        assertFalse(g.feasible(ctx()), "same premise: not again at once");
        assertFalse(new RetreatGap(null).feasible(ctx()), "失败记忆每兵一份，换实例照样不可行");
        // Δt* = half × log2(1 / (1 − cost))
        double cost = AtomFailMemory.cost(f.snap.self.hp / f.snap.self.maxHp);
        int wait = (int) Math.ceil(io.github.noncontextual.playerecho.brain.control.route.Primitives.RETRY_HALF_LEGS * Math.log(1 / (1 - cost)) / Math.log(2));
        long failAt = f.snap.tick;
        f.snap.tick = failAt + wait - 1;
        assertFalse(g.feasible(ctx()), "odds still below cost");
        f.snap.tick = failAt + wait;
        assertTrue(g.feasible(ctx()), "odds back above cost: chosen again");
    }

    @Test
    void changedPremiseRetriesAtOnce() {
        RetreatGap g = new RetreatGap(null);
        enemy(2.0);
        for (int i = 0; i < 5; i++) {
            tick(g);
            f.next();
            enemy(2.0);
        }
        assertFalse(tick(g));
        assertEquals(1, g.failures());
        assertFalse(g.feasible(ctx()));
        enemy(4.5);
        assertTrue(g.feasible(ctx()), "opponent distance changed band: premise changed, retry now");
    }

    /** 没被选中 / 没有目标 / 目标看不见 / 不在地上 / 被网困住：不动 */
    @Test
    void premisesGateTheSkill() {
        RetreatGap idle = new RetreatGap(null);
        f.snap.primary = "sustain";
        enemy(2.0);
        assertTrue(idle.feasible(ctx()), "手段成立");
        assertFalse(tick(idle), "not chosen: does nothing");
        assertTrue(f.out.isEmpty());
        f.snap.primary = "retreatGap";
        f.next();
        f.noEnemy();
        RetreatGap none = new RetreatGap(null);
        assertFalse(none.feasible(ctx()));
        assertFalse(tick(none));
        f.next();
        enemy(2.0).visible = false;
        assertFalse(tick(new RetreatGap(null)), "target not visible");
        f.next();
        enemy(2.0);
        f.snap.self.onGround = false;
        assertFalse(tick(new RetreatGap(null)), "airborne");
        f.snap.self.onGround = true;
        f.next();
        enemy(2.0);
        f.snap.web.trapped = true;
        assertFalse(tick(new RetreatGap(null)), "web: only WebEscape");
        assertTrue(f.out.isEmpty());
    }

    /** C5：服务回血要有直接回血手段（金苹果两种之一 / 喷溅治疗药），近处有自己人不算。当前需要是回血时没东西吃，被选中也不开始 */
    @Test
    void healingNeedsADirectHealMeans() {
        RetreatGap g = new RetreatGap(null);
        enemy(2.0);
        assertTrue(g.feasible(ctx(), Need.HEAL), "golden apple in the hotbar");
        f.snap.inv.slots.remove(ItemIds.HEAL);
        f.snap.host.mateNear = true;
        assertTrue(g.feasible(ctx(), Need.AVOID), "AVOID: a mate takes over");
        assertFalse(g.feasible(ctx(), Need.HEAL), "nothing to eat or splash: pulling away cannot end in a heal, mate or not");
        f.snap.inv.slots.put(ItemIds.HEAL_ENCHANTED, 3);
        assertTrue(g.feasible(ctx(), Need.HEAL), "enchanted golden apple");
        f.snap.inv.slots.remove(ItemIds.HEAL_ENCHANTED);
        f.snap.inv.packSlots.put(Snapshot.BuffView.HEALING, 20);
        assertTrue(g.feasible(ctx(), Need.HEAL), "splash healing in the main inventory");
        f.snap.inv.packSlots.remove(Snapshot.BuffView.HEALING);
        f.snap.need = Need.HEAL;
        assertFalse(tick(g), "chosen for HEAL without a heal means: does not start");
        f.snap.need = Need.AVOID;
        assertTrue(tick(g), "chosen for AVOID with a mate near: starts");
    }

    /** sword_092 D1：避险拉开之后要有事可做——直接回血手段或 8 格内看得见的自己人；都没有不可行（需要层落到交战），在做的照旧可行 */
    @Test
    void avoidNeedsSomethingToDoAfterTheGap() {
        RetreatGap g = new RetreatGap(null);
        enemy(2.0);
        f.snap.inv.slots.remove(ItemIds.HEAL);
        assertTrue(g.feasible(ctx()), "means hold");
        assertFalse(g.feasible(ctx(), Need.AVOID), "nothing to heal with, nobody to hand over to");
        f.snap.inv.slots.put(ItemIds.HEAL, 2);
        assertTrue(g.feasible(ctx(), Need.AVOID), "golden apple");
        f.snap.inv.slots.remove(ItemIds.HEAL);
        f.snap.inv.packSlots.put(Snapshot.BuffView.HEALING, 20);
        assertTrue(g.feasible(ctx(), Need.AVOID), "splash healing");
        f.snap.inv.packSlots.remove(Snapshot.BuffView.HEALING);
        f.snap.host.mateNear = true;
        assertTrue(g.feasible(ctx(), Need.AVOID), "mate within 8 blocks");
        f.snap.need = Need.AVOID;
        assertTrue(tick(g), "started with a mate near");
        f.next();
        enemy(2.0);
        f.snap.need = Need.AVOID;
        f.snap.host.mateNear = false;
        assertTrue(g.feasible(ctx(), Need.AVOID), "running: still feasible after the mate left");
        assertTrue(tick(g), "keeps going");
    }

    /** 拉开途中换了主技能：放下，不算成功也不记失败；再被选中马上能开始 */
    @Test
    void droppedWhenNoLongerChosen() {
        RetreatGap g = new RetreatGap(null);
        enemy(2.0);
        assertTrue(tick(g));
        f.next();
        f.snap.primary = "sustain";
        enemy(2.0);
        assertFalse(tick(g));
        assertTrue(f.out.isEmpty());
        assertEquals(0, g.successes());
        assertEquals(0, g.failures());
        f.next();
        f.snap.primary = "retreatGap";
        enemy(2.0);
        assertTrue(tick(g));
    }

    /** 背对对手的习惯：视角朝外、疾跑 */
    @Test
    void facingAwaySprints() {
        f.habits.strs.put("heal.facing", "away");
        RetreatGap g = new RetreatGap(null);
        enemy(2.0);
        assertTrue(tick(g));
        assertEquals(Boolean.TRUE, f.get(Channel.SPRINT));
        assertTrue(((Aim) f.get(Channel.LOOK)).at().z() < f.snap.self.eye.z(), "looks away from the opponent");
    }

    /** 身后（−z）贴着一面墙：方向经 RetreatDir 改成贴墙横移，不往墙里按 */
    @Test
    void wallBehindTurnsSideways() {
        RetreatGap g = new RetreatGap(() -> WALL_BEHIND);
        // 碰撞箱后沿正好贴着墙面（z = 0），对手在 +z 正前方
        f.snap.self.pos = new io.github.noncontextual.playerecho.brain.core.Vec3(0, 64, 0.3);
        enemy(2.0);
        assertTrue(tick(g));
        Steer s = (Steer) f.get(Channel.MOVE_PLANAR);
        assertEquals(0, s.dz(), 1e-9, "no push into the wall");
        assertEquals(1, Math.abs(s.dx()), 1e-9);
    }

    /** D1：边吃边退（EatMove BACK）同样经 RetreatDir，身后贴墙时不往墙里按 */
    @Test
    void eatMoveBackSlidesAlongTheWall() {
        f.snap.self.pos = new io.github.noncontextual.playerecho.brain.core.Vec3(0, 64, 0.3);
        f.enemy(8.0);
        var move = new io.github.noncontextual.playerecho.brain.control.EatMove(() -> WALL_BEHIND);
        SkillRun owner = new SkillRun(new Eat(), null, Band.MAIN, 0, 0, null);
        assertTrue(move.tick(owner, f.snap, f.habits, io.github.noncontextual.playerecho.brain.control.EatMove.Mode.BACK, f.rng, f));
        Steer s = (Steer) f.get(Channel.MOVE_PLANAR);
        assertEquals(0, s.dz(), 1e-9, "no push into the wall");
        assertEquals(1, Math.abs(s.dx()), 1e-9);
        // 没有网格（旧调用方）照旧直线远离
        f.next();
        assertTrue(new io.github.noncontextual.playerecho.brain.control.EatMove().tick(owner, f.snap, f.habits, io.github.noncontextual.playerecho.brain.control.EatMove.Mode.BACK, f.rng, f));
        Steer straight = (Steer) f.get(Channel.MOVE_PLANAR);
        assertEquals(0, straight.dx(), 1e-9);
        assertTrue(straight.dz() < 0);
    }

    /** 地面顶面 y = 64；z = −1 那一排脚、头两层是墙 */
    static final BlockGrid WALL_BEHIND = new BlockGrid() {
        @Override
        public int cell(int x, int y, int z) {
            if (y < 64) return Cell.SOLID;
            return z == -1 && y <= 65 ? Cell.SOLID : Cell.OPEN;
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

    /** 地面顶面 y = 64；脚、头两层 x == wallX 的整列是墙（wallX 可多个） */
    static BlockGrid walls(int... xs) {
        return new BlockGrid() {
            @Override
            public int cell(int x, int y, int z) {
                if (y < 64) return Cell.SOLID;
                for (int w : xs) if (x == w && y <= 65) return Cell.SOLID;
                return Cell.OPEN;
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

    /** x ≥ 1 没有地面（往下全空）：台子边 */
    static final BlockGrid LEDGE_EAST = new BlockGrid() {
        @Override
        public int cell(int x, int y, int z) {
            return y < 64 && x < 1 ? Cell.SOLID : Cell.OPEN;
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

    /** 只有脚下那一格有地面的柱子 */
    static final BlockGrid PILLAR = new BlockGrid() {
        @Override
        public int cell(int x, int y, int z) {
            return y < 64 && x == 0 && z == 0 ? Cell.SOLID : Cell.OPEN;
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

    private List<Steer> strafe(BlockGrid g, int ticks) {
        f.snap.self.pos = new io.github.noncontextual.playerecho.brain.core.Vec3(0.5, 64, 0.5);
        f.enemy(8.0);
        f.habits.nums.put("strafe.reversalTicks.0", 5.0);
        f.habits.nums.put("strafe.reversalTicks.1", 5.0);
        var move = new io.github.noncontextual.playerecho.brain.control.EatMove(() -> g);
        SkillRun owner = new SkillRun(new Eat(), null, Band.MAIN, 0, 0, null);
        List<Steer> out = new java.util.ArrayList<>();
        for (int t = 0; t < ticks; t++) {
            move.tick(owner, f.snap, f.habits, io.github.noncontextual.playerecho.brain.control.EatMove.Mode.STRAFE, f.rng, f);
            out.add((Steer) f.get(Channel.MOVE_PLANAR));
            f.next();
        }
        return out;
    }

    /** AC-RETREAT-OPEN-1：横移看地形——+x 一侧是墙 / 台子边就一直往 −x（换向计时到了也不往堵的那侧）；平地上照常左右换 */
    @Test
    void eatStrafeFlipsAtWallAndLedge() {
        for (BlockGrid g : new BlockGrid[]{walls(1), LEDGE_EAST}) {
            for (Steer s : strafe(g, 20)) assertTrue(s.dx() < 0, "never toward the blocked side, got " + s);
        }
        boolean pos = false, neg = false;
        for (Steer s : strafe(walls(), 20)) {
            pos |= s.dx() > 0;
            neg |= s.dx() < 0;
        }
        assertTrue(pos && neg, "open ground keeps reversing");
    }

    /** AC-RETREAT-OPEN-1：两侧都是墙（x = 1、x = −1，一格宽的走廊）：这一 tick 按 back，顺着走廊远离 +z 的对手 */
    @Test
    void eatStrafeBothSidesBlockedBacksOff() {
        for (Steer s : strafe(walls(1, -1), 6)) {
            double len = Math.hypot(s.dx(), s.dz());
            assertTrue(s.dz() / len < -0.99, "backs away along the corridor, got " + s);
        }
    }

    /** AC-RETREAT-OPEN-1：边吃边跳不跳下台子——柱子上（四周没地面，back 全堵改横移）不起跳，平地起跳 */
    @Test
    void eatJumpNotOffALedge() {
        f.habits.strs.put("heal.jump", "true");
        f.snap.self.pos = new io.github.noncontextual.playerecho.brain.core.Vec3(0.5, 64, 0.5);
        // E1：只在看得见对手时起跳
        f.enemy(8.0).visible = true;
        SkillRun owner = new SkillRun(new Eat(), null, Band.MAIN, 0, 0, null);
        new io.github.noncontextual.playerecho.brain.control.EatMove(() -> PILLAR).tick(owner, f.snap, f.habits, io.github.noncontextual.playerecho.brain.control.EatMove.Mode.BACK, f.rng, f);
        assertNotNull(f.get(Channel.MOVE_PLANAR));
        assertNull(f.get(Channel.JUMP), "landing off the pillar");
        f.next();
        new io.github.noncontextual.playerecho.brain.control.EatMove(() -> walls()).tick(owner, f.snap, f.habits, io.github.noncontextual.playerecho.brain.control.EatMove.Mode.BACK, f.rng, f);
        assertEquals(Boolean.TRUE, f.get(Channel.JUMP));
    }
}
