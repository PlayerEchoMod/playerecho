package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.AtomFailMemory;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 补给被近敌挡着时步行后撤先拉开（RetreatGap 服务 SUPPLY，12-09 三方大混战矿车手 0 次开盒） */
class RetreatGapSupplyTest {
    private final EatFix f = new EatFix();
    private final AtomFailMemory fails = new AtomFailMemory();
    private final ShulkerRestock restock = new ShulkerRestock(() -> true, 24, 400);
    private final RetreatGap g = new RetreatGap(null).supply(restock);

    RetreatGapSupplyTest() {
        f.habits.nums.put("retreat.patience", 5.0);
        f.snap.need = Need.SUPPLY;
        f.snap.primary = "retreatGap";
        f.snap.restock.allowed = f.snap.restock.near = true;
        f.snap.restock.sources = List.of(new Snapshot.RestockView.Source(9, 2, 5));
        f.snap.restock.candidate = new Vec3(1, 0, 0);
        f.snap.restock.supportAim = new Vec3(1.5, 0, .5);
    }

    private SkillContext ctx() {
        return new SkillContext(f.snap, null, EatFix.EAT_L, f.habits, null, f.rng, 4, fails);
    }

    private boolean tick() {
        g.tick(new SkillRun(g, null, Band.MAIN, 4, 0, null), ctx(), f);
        return g.active(f.snap.tick);
    }

    private Snapshot.EnemyView enemy(double d) {
        Snapshot.EnemyView e = f.enemy(d);
        e.visible = true;
        return e;
    }

    /** 下一 tick：扫描之间 sources 为空（ShulkerProbe 每 20 tick 扫一次），宿主按上一 tick 的拉开报 clearing */
    private void next(double d) {
        f.next();
        f.snap.restock.sources = List.of();
        f.snap.restock.clearing = restock.clearing(f.snap.tick);
        enemy(d);
    }

    @Test
    void servesSupplyOnlyWithARestockWired() {
        assertTrue(g.servesNeed(Need.SUPPLY));
        assertTrue(g.servesNeed(Need.HEAL) && g.servesNeed(Need.AVOID));
        assertFalse(new RetreatGap(null).servesNeed(Need.SUPPLY));
        assertTrue(g.fallback(Need.SUPPLY) > restock.fallback(Need.SUPPLY), "a feasible restock is drawn before the retreat");
    }

    /** ① supplyDue（本次扫描有盒有缺）+ 7 格内看得见的敌人：补给被挡、拉开可行；被选中就背离对手走，并报 clearing 让 supplyDue 跨扫描不掉 */
    @Test
    void supplyBlockedByANearEnemyPullsAway() {
        enemy(7);
        assertFalse(restock.feasible(ctx()), "restock itself is blocked by the enemy inside SAFE_RANGE");
        assertTrue(restock.gapWorth(ctx()));
        assertTrue(g.feasible(ctx(), Need.SUPPLY));
        assertTrue(tick());
        Steer s = (Steer) f.get(Channel.MOVE_PLANAR);
        assertTrue(s.dz() < 0, "away from the enemy at +z");
        next(7.5);
        assertTrue(f.snap.restock.clearing, "supplyDue holds between scans while pulling away");
        assertTrue(g.feasible(ctx(), Need.SUPPLY), "running: still feasible with empty sources");
        assertFalse(g.feasible(ctx(), Need.HEAL), "one need per run");
        assertTrue(tick());
    }

    /** ② 只有 wantedItemNearby（sources 空）、或近处没有敌人、或补给盒已在跑一趟：都不为补给拉开 */
    @Test
    void noRealShortageNeverRetreats() {
        enemy(7);
        f.snap.restock.sources = List.of();
        assertFalse(restock.gapWorth(ctx()), "picking up loot is not a shortage");
        assertFalse(g.feasible(ctx(), Need.SUPPLY));
        assertFalse(tick());
        assertTrue(f.out.isEmpty());
        assertFalse(restock.clearing(f.snap.tick + 1));
        f.snap.restock.sources = List.of(new Snapshot.RestockView.Source(9, 2, 5));
        enemy(12);
        assertTrue(restock.feasible(ctx()), "nobody within SAFE_RANGE: restock opens the box itself");
        assertFalse(g.feasible(ctx(), Need.SUPPLY), "nothing to pull away from");
        enemy(7);
        f.snap.restock.allowed = false;
        assertFalse(g.feasible(ctx(), Need.SUPPLY), "no placing permission: pulling away cannot end in a restock");
    }

    /** ③ 拉到 SAFE_RANGE 外：原地等补给的安静期；补给可行、被选为主技能时交出身体，记一次成功 */
    @Test
    void handsBackToRestockOnceClear() {
        enemy(7);
        assertTrue(tick());
        restock.skipped(ctx());
        next(8.5);
        assertTrue(tick());
        restock.skipped(ctx());
        next(11);
        assertTrue(tick(), "clear of SAFE_RANGE: holds still while the quiet period runs");
        assertEquals(new Move(0, 0), f.get(Channel.MOVE_PLANAR));
        restock.skipped(ctx());
        f.snap.restock.sources = List.of(new Snapshot.RestockView.Source(9, 2, 5));
        assertFalse(restock.feasible(ctx()), "quiet period after the last threat");
        for (int i = 0; i < 31; i++) {
            next(11);
            assertTrue(tick());
            restock.skipped(ctx());
        }
        f.snap.restock.sources = List.of(new Snapshot.RestockView.Source(9, 2, 5));
        assertTrue(restock.feasible(ctx()), "scan tick after the quiet period: restock can open the box");
        f.snap.primary = "shulkerRestock";
        f.out.clear();
        assertFalse(tick(), "restock is the primary now: the retreat lets go");
        assertEquals(1, g.successes());
        assertEquals(0, g.failures());
        assertTrue(f.out.isEmpty());
    }

    /** ③' 拉开后补给迟迟不接手：等满 SUPPLY_HOLD 交回需要层（算成功，不退避） */
    @Test
    void holdIsBounded() {
        enemy(7);
        assertTrue(tick());
        int n = 0;
        do {
            next(11);
            n++;
        } while (tick());
        assertEquals(RetreatGap.SUPPLY_HOLD + 2, n);
        assertEquals(1, g.successes());
        assertTrue(f.snap.tick >= g.supplyAgainAt());
    }

    /** ④ 跑不开（距离 patience tick 没增加）：失败、按次翻倍退避，退避里不再为补给拉开（回去打），到期再试 */
    @Test
    void stalledRetreatBacksOffInsteadOfLooping() {
        enemy(7);
        assertTrue(tick());
        for (int i = 0; i < 4; i++) {
            next(7);
            assertTrue(tick(), "tick " + i);
        }
        next(7);
        assertFalse(tick(), "patience used up");
        assertEquals(1, g.failures());
        long failAt = f.snap.tick;
        assertEquals(failAt + RetreatGap.SUPPLY_BACKOFF, g.supplyAgainAt());
        assertFalse(restock.clearing(failAt + 2), "clearing stops: supplyDue falls back to the scan");
        f.snap.restock.sources = List.of(new Snapshot.RestockView.Source(9, 2, 5));
        enemy(9.5);
        assertFalse(g.feasible(ctx(), Need.SUPPLY), "premise changed but still backing off");
        f.snap.tick = failAt + RetreatGap.SUPPLY_BACKOFF;
        assertTrue(g.feasible(ctx(), Need.SUPPLY), "backoff over");
        assertTrue(tick());
        for (int i = 0; i < 5; i++) {
            next(9.5);
            tick();
        }
        assertEquals(2, g.failures());
        assertEquals(f.snap.tick + 2L * RetreatGap.SUPPLY_BACKOFF, g.supplyAgainAt(), "second failure doubles");
    }

    /** ④' 距离一直在涨但始终甩不出 SAFE_RANGE（新敌人不断贴上来）：整段 SUPPLY_LIMIT 封顶 */
    @Test
    void endlessRetreatIsCapped() {
        enemy(7);
        assertTrue(tick());
        int n = 0;
        double d = 7;
        do {
            d += 0.01;
            next(d);
            n++;
        } while (tick());
        assertEquals(RetreatGap.SUPPLY_LIMIT + 1, n);
        assertEquals(1, g.failures());
    }

    /** 拉开途中换到回血：放下，不记成功失败；回血照旧按「拉开再吃」判 */
    @Test
    void needChangeDropsTheSupplyRun() {
        enemy(2);
        assertTrue(tick());
        next(2);
        f.snap.need = Need.HEAL;
        assertFalse(g.feasible(ctx(), Need.HEAL), "still running for SUPPLY: not offered to HEAL");
        tick();
        assertEquals(0, g.successes());
        assertEquals(0, g.failures());
        assertTrue(g.active(f.snap.tick), "chosen again for HEAL: starts a fresh heal run");
    }
}
