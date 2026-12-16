package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** pvp_skills_0806.md §4 防连击：前提（连 ≥ 2 下、着地、近战入口）、节奏（落地后 0–4 tick、18% 跳过）、每多挨一下一次机会、≥ 4 下交给珍珠逃生、失败（断连 / 打回去 / 逃生不接） */
class ComboBreakTest {
    private record Params(Map<String, Double> nums) implements ProfParams {
        @Override
        public int tier() {
            return 3;
        }

        @Override
        public String method() {
            return "reactive";
        }

        @Override
        public Dist dist(String key) {
            throw new IllegalArgumentException(key);
        }

        @Override
        public double num(String key, double fallback) {
            return nums.getOrDefault(key, fallback);
        }
    }

    private static ProfParams prof(Map<String, Double> over) {
        Map<String, Double> m = new HashMap<>(Map.of("jumpAt", 2.0, "pearlAt", 4.0, "jumpCooldown", 12.0, "pearlCooldown", 60.0, "chainFresh", 12.0,
                "armTicks", 30.0, "hopDelayMax", 4.0, "hopSkip", 0.18));
        m.putAll(over);
        return new Params(m);
    }

    private static final ProfParams NO_SKIP = prof(Map.of("hopSkip", 0.0));

    private static final HabitView HABIT = new HabitView() {
        @Override
        public double num(String path, double fallback) {
            return fallback;
        }

        @Override
        public String str(String path, String fallback) {
            return fallback;
        }
    };

    private final Snapshot snap = new Snapshot();
    private int pearlCalls;
    private boolean accept;
    private ComboBreak cb = new ComboBreak((s, h) -> {
        pearlCalls++;
        return accept;
    });
    private final SkillRun run = new SkillRun(cb, null, Band.REFLEX, 0, 0, null);
    private Rng rng = Rng.seeded(1);
    private ProfParams p = NO_SKIP;

    {
        snap.tick = 100;
        snap.self.onGround = true;
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.id = 7;
        e.dist = 2;
        e.visible = true;
        snap.targets.add(e);
    }

    /** 走一 tick；hit = 这一 tick 挨了一下（hitsInRow + 1）。返回这一 tick 要不要起跳 */
    private boolean step(boolean hit) {
        snap.self.freshHit = hit;
        if (hit) snap.self.hitsInRow++;
        List<Intent> out = new ArrayList<>();
        cb.tick(run, new SkillContext(snap, null, p, HABIT, null, rng), out::add);
        snap.tick++;
        return out.stream().anyMatch(i -> Boolean.TRUE.equals(i.get(Channel.JUMP)));
    }

    /** 不挨打走 n tick，返回起跳次数 */
    private int idle(int n) {
        int k = 0;
        for (int i = 0; i < n; i++) if (step(false)) k++;
        return k;
    }

    /** 不挨打走到第一次起跳，返回走了几 tick（这一 tick 算 0）；max 内没跳返回 −1 */
    private int untilJump(int max) {
        for (int i = 0; i < max; i++) if (step(false)) return i;
        return -1;
    }

    @Test
    void skillFileHasEveryParam() {
        ProfParams real = ContentRegistry.get().skill("comboBreak").tier("3");
        for (String k : new String[]{"jumpAt", "pearlAt", "jumpCooldown", "pearlCooldown", "chainFresh", "armTicks", "hopDelayMax", "hopSkip"})
            assertFalse(Double.isNaN(real.num(k, Double.NaN)), k);
        assertEquals(0.18, real.num("hopSkip", 0), 1e-9);
        assertEquals(4, real.num("hopDelayMax", 0));
    }

    @Test
    void oneHitNeverJumps() {
        assertFalse(step(true));
        assertEquals(0, idle(60));
        assertFalse(cb.armed());
    }

    /** 两下连击、一直在地上：受击那一 tick 不跳，之后 1–4 tick 内跳一次，再不挨打不再跳 */
    @Test
    void secondHitJumpsOnceWithinTheHopDelay() {
        step(true);
        idle(3);
        assertFalse(step(true), "受击那一 tick 不跳");
        int at = untilJump(10);
        assertTrue(at >= 0 && at <= 3, "跳在受击后 1–4 tick：" + at);
        assertEquals(1, cb.jumps());
        assertEquals(0, idle(60), "同一个连击数只给一次机会");
    }

    /** 被击飞在空中：落地前不跳，落地后按 0–4 tick 的间隔跳 */
    @Test
    void airborneWaitsForTheLanding() {
        step(true);
        step(true);
        snap.self.onGround = false;
        assertEquals(0, idle(9), "空中不跳");
        snap.self.onGround = true;
        int at = untilJump(10);
        assertTrue(at >= 0 && at <= 4, "落地后 0–4 tick：" + at);
    }

    /** 间隔均匀落在 0..4；跳过率约 18%（每个周期以 hopSkip 跳过、重掷） */
    @Test
    void hopRhythmMatchesTheDistribution() {
        int[] hist = new int[5];
        for (int i = 0; i < 2000; i++) {
            cb = new ComboBreak(null);
            snap.self.hitsInRow = 0;
            snap.self.onGround = true;
            step(true);
            step(true);
            snap.self.onGround = false;
            step(false);
            snap.self.onGround = true;
            int at = untilJump(10);
            assertTrue(at >= 0 && at <= 4, "间隔 " + at);
            hist[at]++;
        }
        for (int k = 0; k < 5; k++) assertTrue(hist[k] > 300 && hist[k] < 500, "间隔 " + k + " 次数 " + hist[k] + " 不像均匀");
        p = prof(Map.of());
        int jumps = 0, skips = 0;
        for (int i = 0; i < 2000; i++) {
            cb = new ComboBreak(null);
            snap.self.hitsInRow = 0;
            step(true);
            step(true);
            snap.self.onGround = false;
            step(false);
            snap.self.onGround = true;
            assertTrue(untilJump(30) >= 0, "跳过只是晚跳，不丢这次机会");
            jumps += cb.jumps();
            skips += cb.skips();
        }
        double rate = (double) skips / (skips + jumps);
        assertTrue(rate > 0.15 && rate < 0.21, "跳过率 " + rate);
    }

    /** 每多挨一下再给一次机会：冷却中挨的那一下等冷却过了再跳（连击还没断） */
    @Test
    void everyExtraHitGivesAnotherChance() {
        step(true);
        step(true);
        int at = untilJump(10);
        assertTrue(at >= 0);
        assertTrue(step(true) == false, "冷却中、受击那一 tick");
        assertEquals(1, idle(20), "冷却过后给第三下的机会");
        assertEquals(2, cb.jumps());
    }

    /** 连击断了（冷却过完时距上次挨打已超过 chainFresh）：不再给新机会 */
    @Test
    void staleChainGivesNoNewChance() {
        p = prof(Map.of("hopSkip", 0.0, "jumpCooldown", 20.0));
        step(true);
        step(true);
        assertTrue(untilJump(10) >= 0);
        step(true);
        assertEquals(0, idle(60), "第三下之后 19 tick 才过冷却，连击已断");
        assertEquals(1, cb.jumps());
    }

    /** 自己打中对方（hitsInRow 清零）：等落地的那次机会作废 */
    @Test
    void hittingBackCancels() {
        step(true);
        step(true);
        snap.self.onGround = false;
        idle(5);
        snap.self.hitsInRow = 0;
        snap.self.onGround = true;
        assertEquals(0, idle(30));
    }

    /** 目标看不见不跳，看得见了再跳；等过 armTicks 作废（S2a 前等的是旧近战入口） */
    @Test
    void waitsForAVisibleTargetUntilArmTicks() {
        snap.target().visible = false;
        step(true);
        step(true);
        assertEquals(0, idle(10));
        snap.target().visible = true;
        assertEquals(1, idle(5), "看得见了就跳");
        snap.self.hitsInRow = 0;
        cb = new ComboBreak(null);
        snap.target().visible = false;
        step(true);
        step(true);
        idle(40);
        snap.target().visible = true;
        assertEquals(0, idle(10), "等过 armTicks 作废");
    }

    /** 作者 Q4（S2a）：只自卫还手（执行命令下旧近战段门关）被连打照样小跳；没有目标不跳 */
    @Test
    void defendOnlyVisibleTargetBreaksTheComboWithoutTheMeleeGate() {
        snap.fight.reset();
        snap.combatDefendOnly = true;
        step(true);
        step(true);
        assertEquals(1, idle(10), "被连上就跳");
        snap.self.hitsInRow = 0;
        idle(20);
        cb = new ComboBreak(null);
        snap.targets.clear();
        step(true);
        step(true);
        assertEquals(0, idle(10), "没有目标不跳");
    }

    /** ≥ 4 下：每个连击数申请一次珍珠；接下了就不跳（站在地上扔），冷却 60 内不再申请、照常给起跳机会 */
    @Test
    void fourHitsHandToThePearlEscape() {
        accept = true;
        snap.self.onGround = false;
        for (int i = 0; i < 3; i++) step(true);
        assertEquals(0, pearlCalls, "3 下不申请");
        step(true);
        assertEquals(1, pearlCalls);
        assertEquals(1, cb.pearls());
        snap.self.onGround = true;
        assertEquals(0, idle(20), "逃生接下了：不跳");
        step(true);
        assertEquals(1, pearlCalls, "珍珠冷却中不再申请");
        assertEquals(1, idle(10), "第五下照常给起跳机会");
    }

    /** 逃生不接（没珍珠、冷却、落地扛不住）：照常跳 */
    @Test
    void refusedPearlStillJumps() {
        accept = false;
        snap.self.onGround = false;
        for (int i = 0; i < 4; i++) step(true);
        assertEquals(1, pearlCalls);
        assertEquals(0, cb.pearls());
        snap.self.onGround = true;
        assertEquals(1, idle(10));
    }
}
