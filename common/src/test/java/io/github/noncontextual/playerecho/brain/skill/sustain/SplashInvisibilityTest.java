package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SplashInvisibilityTest {
    final EatFix f = new EatFix();
    final SplashInvisibility skill = new SplashInvisibility(() -> true);
    final SkillRun run = new SkillRun(skill, null, Band.COMMAND, 0, 0, Situation.IDLE);

    SplashInvisibilityTest() {
        f.habits.nums.put("invisibility.renew", 1.0);
        f.habits.nums.put("invisibility.refreshBelow", 200.0);
        f.habits.nums.put("invisibility.retryTicks", 40.0);
        f.habits.nums.put("splash.settle", 20.0);
        f.snap.self.onGround = true;
        f.snap.self.pitch = 90;
        f.snap.self.invisibilityTicks = 100;
        f.snap.inv.selected = 2;
        f.snap.inv.slots.put("#splashInvisibility", 2);
    }

    List<Intent> tick() {
        f.out.clear();
        skill.tick(run, new SkillContext(f.snap, null, null, f.habits, null, f.rng), f);
        f.snap.tick++;
        return List.copyOf(f.out);
    }

    static boolean throwsPotion(List<Intent> intents) {
        return intents.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK);
    }

    @Test void waterNeedsAnEffectiveSplashAndAirStillBlocksRenewal() {
        boolean[] inReach = {false};
        f.snap.idle.spots = new Snapshot.IdleView.Spots() {
            public boolean safe(double x, double y, double z) { return true; }
            public boolean splashInReach(boolean up, long tick, Vec3 pos) { return inReach[0]; }
        };
        f.snap.self.onGround = false;
        assertFalse(throwsPotion(tick()));
        f.snap.self.inWater = true;
        for (int i = 0; i < 60; i++)
            assertTrue(tick().stream().noneMatch(it -> it.has(Channel.LOOK) || it.has(Channel.HOTBAR) || it.has(Channel.MOUSE_R)));
        inReach[0] = true;
        boolean thrown = false;
        for (int i = 0; i < 60 && !thrown; i++) thrown = throwsPotion(tick());
        assertTrue(thrown);
    }

    static boolean opens(List<Intent> intents) {
        return intents.stream().anyMatch(i -> i.get(Channel.HOTBAR) instanceof InvTxn);
    }

    static InvTxn txn(List<Intent> intents) {
        return intents.stream().map(i -> i.get(Channel.HOTBAR)).filter(v -> v instanceof InvTxn).map(v -> (InvTxn) v).findFirst().orElse(null);
    }

    /** 看得见 / 看不见的敌人在 +x 方向 dist 格、与自己同高（EatFix 的自己在 (0, 64, 0)） */
    Snapshot.EnemyView enemy(double dist, boolean visible) {
        var e = new Snapshot.EnemyView();
        e.dist = dist; e.visible = visible;
        e.pos = new Vec3(dist, 64, 0); e.eye = new Vec3(dist, 65.62, 0);
        f.snap.targets.add(e);
        return e;
    }

    /** 仪态锁死手上（作者 11-08）：主手锁在快捷栏 0 的剑上，隐身药在快捷栏 2 / 只在背包 → Wraith 续药不切格、不取药、不扔；锁放开照常扔 */
    @Test void aLockedMainHandNeverSwitchesToThrowInvisibility() {
        f.snap.inv.selected = 0;
        f.snap.ceremony.main = Ceremony.Hold.SWORD;
        f.snap.ceremony.pinMask = 1;
        for (int i = 0; i < 60; i++) {
            List<Intent> t = tick();
            assertFalse(throwsPotion(t), "tick " + i);
            assertTrue(t.stream().noneMatch(x -> x.get(Channel.HOTBAR) != null || x.get(Channel.LOOK) != null), "不切格、不低头 tick " + i);
        }
        assertEquals("postureHand", skill.blockedBy());
        f.snap.inv.slots.remove("#splashInvisibility");
        f.snap.inv.invisibilityInv = 20;
        for (int i = 0; i < 20; i++) assertFalse(opens(tick()), "锁住时不开背包取药");
        f.snap.inv.slots.put("#splashInvisibility", 2);
        f.snap.inv.invisibilityInv = -1;
        f.snap.ceremony.main = Ceremony.Hold.DEFAULT;
        f.snap.ceremony.pinMask = 0;
        f.snap.inv.selected = 2;
        boolean thrown = false;
        for (int i = 0; i < 60 && !thrown; i++) thrown = throwsPotion(tick());
        assertTrue(thrown, "照常：扔");
    }

    /**
     * AC-SPLASH-EDGE-1（群 N35）：靠边、身体中心越出格边（碰撞箱挂在 (0, 0) 这一列上，中心在 x = 1.1 的空列上方）：瓶子会落到下面去，
     * 先潜行往压着的那一列挪、不扔；挪回来（中心落在有地面的列上）当场扔；最多等 SplashAim.EDGE_WAIT tick 照扔
     */
    @Test void atAnEdgeTheBottleWaitsUntilTheCentreIsOverTheFloor() {
        // 落点判定本身见 EdgeSupportTest.splashStepNeedsTheFloorUnderTheCentreAndTheDrift；这里只看技能怎么用它
        f.snap.idle.spots = new Snapshot.IdleView.Spots() {
            public boolean safe(double x, double y, double z) { return true; }
            public Vec3 splashStep(double x, double y, double z, double dx, double dz) { return x >= 1 ? new Vec3(0.5, 0, 0.5) : null; }
        };
        f.snap.self.pos = new Vec3(1.1, 0, 0.5);
        f.snap.self.yaw = -90;
        f.snap.self.invisibilityTicks = 0;
        var first = tick();
        assertFalse(throwsPotion(first), "centre over the drop: not thrown");
        Intent move = first.stream().filter(i -> i.has(Channel.MOVE_PLANAR)).findFirst().orElseThrow();
        assertEquals(Boolean.TRUE, move.get(Channel.SNEAK), "sneaks while stepping back");
        assertEquals(new Move(-1, 0), move.get(Channel.MOVE_PLANAR), "facing +x (yaw -90): back toward -x onto column 0");
        f.snap.self.pos = new Vec3(0.6, 0, 0.5);
        assertTrue(throwsPotion(tick()), "centre back over the floor: thrown");
    }

    @Test void atAnEdgeItThrowsAnywayAfterTheWait() {
        f.snap.idle.spots = new Snapshot.IdleView.Spots() {
            public boolean safe(double x, double y, double z) { return true; }
            public Vec3 splashStep(double x, double y, double z, double dx, double dz) { return new Vec3(0.5, 0, 0.5); }
        };
        f.snap.self.pos = new Vec3(1.1, 0, 0.5);
        f.snap.self.invisibilityTicks = 0;
        int waited = 0;
        while (!throwsPotion(tick())) assertTrue(++waited <= SplashAim.EDGE_WAIT, "waited " + waited);
        assertEquals(SplashAim.EDGE_WAIT, waited);
    }

    @Test void waitsForRealUseAndEffectThenOnlyNewTotemRequests() {
        assertTrue(throwsPotion(tick()));
        f.snap.self.splashUses++;
        for (int i = 0; i < 5; i++) assertFalse(throwsPotion(tick()), "consumption without effect must not trigger a second throw");
        f.snap.self.invisibilityTicks = 9000;
        assertFalse(throwsPotion(tick()));
        for (int i = 0; i < 60; i++) assertFalse(throwsPotion(tick()));
        f.snap.self.totemUses++;
        assertTrue(throwsPotion(tick()), "new event bypasses old duration");
        for (int i = 0; i < 10; i++) assertFalse(throwsPotion(tick()), "same absolute event is deduplicated");
    }

    @Test void missedThrowHasCooldownAndOldTotemHistoryDoesNotReplay() {
        f.snap.self.totemUses = 12;
        f.snap.self.invisibilityTicks = 9000;
        assertFalse(throwsPotion(tick()), "first observation is baseline");
        f.snap.self.invisibilityTicks = 0;
        assertTrue(throwsPotion(tick()));
        f.snap.self.splashUses++;
        for (int i = 0; i < 79; i++) assertFalse(throwsPotion(tick()));
        assertTrue(throwsPotion(tick()));
    }

    @Test void noSupplyAirAndEscapeNeverThrowOrInventItems() {
        f.snap.inv.slots.clear();
        assertTrue(tick().isEmpty());
        f.snap.inv.slots.put("#splashInvisibility", 2);
        f.snap.self.onGround = false;
        assertTrue(tick().isEmpty());
        f.snap.self.onGround = true;
        f.snap.situation = Situation.ESCAPE;
        assertTrue(tick().isEmpty());
        f.snap.situation = Situation.IDLE;
        f.snap.tick += 40;
        assertTrue(throwsPotion(tick()));
    }

    /**
     * S2-6（first_principles_1104）：取药是一个背包事务，原来逐 tick 的 OPEN / PICKUP / CLOSE 断言改为断言事务内容与结果回调。
     * hotbar_v2 §2：事务由取物原子建，一笔 SWAP 换到 LoadoutPlan.target（快照没填种类 = 快捷栏满，最右一格 8，选中格 0 不动；取哪格放哪格不变），
     * 原来是 拿起药 → 点快捷栏 8 → 点回原格
     */
    @Test void inventoryFetchIsOneTransactionAndWaitsForItsResult() {
        f.snap.inv.slots.clear(); f.snap.inv.invisibilityInv = 16;
        var first = tick();
        InvTxn t = txn(first);
        assertNotNull(t);
        assertEquals(InvTxn.Menu.PLAYER, t.menu());
        assertEquals(List.of(InvOp.swapPlayer(16, 8)), t.clicks());
        skill.denied(run, first.stream().filter(i -> i.has(Channel.HOTBAR)).findFirst().orElseThrow());
        assertSame(t, txn(tick()), "denied transaction is resubmitted, not skipped");
        assertFalse(throwsPotion(tick()), "no throw before the transaction reports");
        t.finish(AtomResult.DONE);
        f.snap.inv.slots.put("#splashInvisibility", 8);
        assertFalse(throwsPotion(tick()), "must actually select potion first");
        f.snap.inv.selected = 8;
        assertTrue(throwsPotion(tick()));
    }

    @Test void failedTransactionWaitsRetryTicksAndKeepsPending() {
        f.snap.inv.slots.clear(); f.snap.inv.invisibilityInv = 16;
        InvTxn t = txn(tick());
        t.finish(AtomResult.failed("noEffect 16"));
        for (int i = 0; i < 39; i++) assertFalse(opens(tick()), "retry waits at " + i);
        boolean again = false;
        for (int i = 0; i < 3 && !again; i++) again = opens(tick());
        assertTrue(again, "pending survives a failed transaction");
    }

    @Test void disablingDuringInventoryPreparationClosesAndReleasesControl() {
        f.snap.inv.slots.clear(); f.snap.inv.invisibilityInv = 16;
        tick(); f.snap.descend.screenOpen = true;
        f.habits.nums.put("invisibility.renew", 0.0);
        assertTrue(tick().stream().anyMatch(i -> i.get(Channel.HOTBAR) == InvOp.CLOSE));
        assertFalse(skill.active(f.snap.tick));
        assertTrue(tick().stream().anyMatch(i -> i.get(Channel.HOTBAR) == InvOp.CLOSE), "rejected close remains pending until acknowledged");
    }

    /**
     * S2-2 交战门（first_principles_1104 A3：敌人近 / 刚挨打不开背包取药）被取代：作者 11-06「要用时当场拿，1 tick（含战斗中）」，AI 助手 11-06 裁定撤掉。
     * 原三项（visibleEnemyInRangeBlocksInventoryFetch、recentHitWaitsCalmTicksBeforeFetch、threatDuringFetchClosesInventoryAndKeepsPending）改为断言战斗中照取
     */
    @Test void aVisibleEnemyNearbyNoLongerBlocksTheFetch() {
        f.snap.inv.slots.clear(); f.snap.inv.invisibilityInv = 16;
        enemy(5, true);
        assertTrue(opens(tick()), "fetched on the spot in combat (outside the splash, D7 only holds the throw)");
    }

    /** 作者 11-06 / 11-08：交战中当场取——离地、敌人在喷溅范围内都照取上快捷栏，只有扔等着地、等溅不到人 */
    @Test void fetchDoesNotWaitForGroundOrAClearSplash() {
        f.snap.inv.slots.clear(); f.snap.inv.invisibilityInv = 16;
        enemy(3, true);
        f.snap.self.onGround = false;
        assertTrue(opens(tick()), "potion in the pack: fetched mid-jump next to the enemy");
    }

    @Test void enemyOutsideThreatRangeDoesNotBlock() {
        f.snap.inv.slots.clear(); f.snap.inv.invisibilityInv = 16;
        enemy(12.5, true);
        assertTrue(opens(tick()));
    }

    // 敌人在喷溅范围外（D7 起范围内不扔，见下）；原为 3 格，3 格在原版喷溅范围内
    @Test void hotbarPotionIsThrownEvenInCombat() {
        enemy(5, true);
        f.snap.self.hurtTime = 8;
        assertTrue(throwsPotion(tick()), "throwing only needs one look down");
    }

    // D7（AI 助手代定（11-05 夜，作者授权））：落点 = 脚下，原版喷溅 = 药瓶碰撞箱外扩 (4, 2, 4) 里、箱距平方 < 16 的活体都套上效果
    @Test void hotbarPotionPromptsRetreatFromAVisibleEnemy() {
        var e = enemy(3, true);
        var first = tick();
        assertFalse(throwsPotion(first), "a visible enemy 3 blocks away would turn invisible too");
        assertTrue(first.stream().anyMatch(i -> i.get(Channel.MOVE_PLANAR) instanceof Steer steer && steer.dx() < 0), "steps away before throwing");
        e.visible = false;
        f.snap.tick += 40;
        assertTrue(throwsPotion(tick()), "an enemy the soldier cannot see does not hold the throw");
    }

    @Test void splashReachFollowsVanillaBoxDistance() {
        // 正东：先过取实体的范围（药瓶碰撞箱外扩 4 格 = ±4.125，敌人碰撞箱半宽 0.3 要与它相交）
        enemy(4.4, true);
        assertNotNull(SplashInvisibility.splashedEnemy(f.snap), "box edge 4.1 inside the query box");
        f.snap.targets.clear();
        enemy(4.5, true);
        assertNull(SplashInvisibility.splashedEnemy(f.snap), "box edge 4.2 outside the query box");
        // 斜向：箱距（每轴 = 中心差 − 药瓶半边 0.125 − 敌人半宽 0.3 − 容差 0.3）平方 < 16
        f.snap.targets.clear();
        var diag = enemy(0, true);
        diag.pos = new Vec3(3.5, 64, 3.5); diag.eye = new Vec3(3.5, 65.62, 3.5);
        assertNotNull(SplashInvisibility.splashedEnemy(f.snap), "2 × 2.775² = 15.4 < 16");
        diag.pos = new Vec3(3.7, 64, 3.7); diag.eye = new Vec3(3.7, 65.62, 3.7);
        assertNull(SplashInvisibility.splashedEnemy(f.snap), "2 × 2.975² = 17.7 >= 16");
        // 竖直：取实体的范围只外扩 2 格
        f.snap.targets.clear();
        var above = enemy(2, true);
        above.pos = new Vec3(2, 67, 0); above.eye = new Vec3(2, 68.62, 0);
        assertNull(SplashInvisibility.splashedEnemy(f.snap), "3 blocks up is outside the (4, 2, 4) query box");
        above.pos = new Vec3(2, 65.5, 0); above.eye = new Vec3(2, 67.12, 0);
        assertNotNull(SplashInvisibility.splashedEnemy(f.snap), "1.5 blocks up is inside");
    }

    /** SHORT1211 §2：瞄准时范围已连续空了 CLEAR_DWELL tick，敌人之后才冲进来 = 外界变了，短动作照扔完；刚开始瞄就在的（感知晚到）照旧先拉开 */
    @Test void enemyStepsIntoTheSplashWhileAimingStillThrows() {
        f.snap.self.vel = new Vec3(0.3, 0, 0);
        enemy(8, true);
        for (int i = 0; i < SplashInvisibility.CLEAR_DWELL; i++) assertFalse(throwsPotion(tick()), "aiming, waiting for the body to settle");
        f.snap.targets.clear();
        enemy(2, true);
        f.snap.self.vel = new Vec3(0, 0, 0);
        boolean thrown = false;
        for (int i = 0; i < 20 && !thrown; i++) thrown = throwsPotion(tick());
        assertTrue(thrown, "the short action finishes although the enemy closed in");
    }

    @Test void aRecentHitNoLongerDelaysTheFetch() {
        f.snap.inv.slots.clear(); f.snap.inv.invisibilityInv = 16;
        f.snap.self.hurtTime = 9;
        assertTrue(opens(tick()), "being hit does not hold the 1-tick fetch");
    }

    @Test void anEnemyArrivingDuringTheFetchDoesNotCloseIt() {
        f.snap.inv.slots.clear(); f.snap.inv.invisibilityInv = 16;
        assertTrue(opens(tick()));
        // 低档 stepGap > 0：事务跨 tick、界面开着，技能照旧重交
        f.snap.descend.screenOpen = true; f.snap.tick += 3;
        assertTrue(opens(tick()));
        enemy(6, true);
        var out = tick();
        assertFalse(out.stream().anyMatch(i -> i.get(Channel.HOTBAR) == InvOp.CLOSE), "the fetch is finished, not abandoned, when an enemy shows up");
        assertTrue(opens(out), "the same transaction keeps its channel");
        assertTrue(skill.active(f.snap.tick));
    }

    @Test void abortRightAfterOpenRequestClosesTheLateScreen() {
        f.snap.inv.slots.clear(); f.snap.inv.invisibilityInv = 16;
        assertTrue(opens(tick()));
        // 放弃的原因原为敌人走近（S2-2，已撤）；改用仍会放弃的逃生情境，断言不变
        f.snap.situation = Situation.ESCAPE;
        assertTrue(tick().isEmpty(), "screen not open yet: nothing to close this tick");
        f.snap.descend.screenOpen = true;
        assertTrue(tick().stream().anyMatch(i -> i.get(Channel.HOTBAR) == InvOp.CLOSE), "the screen that opened late is still closed");
    }

    @Test void movingThrowWaitsAtMostSettleTicks() {
        f.snap.self.vel = new Vec3(0.3, 0, 0);
        for (int i = 0; i < 20; i++) assertFalse(throwsPotion(tick()), "waits for the body to settle at " + i);
        assertTrue(throwsPotion(tick()), "after splash.settle ticks it throws anyway");
    }

    @Test void diagnosticNamesTheFalseConditionOncePerChange() {
        List<String> why = new ArrayList<>();
        var diag = new SplashInvisibility(() -> true, (t, w) -> why.add(w));
        var r = new SkillRun(diag, null, Band.COMMAND, 0, 0, Situation.IDLE);
        f.snap.hpLow = true;
        for (int i = 0; i < 5; i++) { f.out.clear(); diag.tick(r, new SkillContext(f.snap, null, null, f.habits, null, f.rng), f); f.snap.tick++; }
        f.snap.hpLow = false; f.snap.self.onGround = false;
        for (int i = 0; i < 5; i++) { f.out.clear(); diag.tick(r, new SkillContext(f.snap, null, null, f.habits, null, f.rng), f); f.snap.tick++; }
        assertEquals(List.of("hpLow", "air"), why);
        assertEquals("air", diag.blockedBy());
    }

    /** W5R splash_gate：服务 SUPPLY 进效用比；空中恢复期仍可行（等落地再扔），药在包里敌人贴身仍可行（当场取药） */
    @Test void servesSupplyAndFeasibleTracksPotionAndEnemy() {
        assertEquals(Need.SUPPLY, skill.serves());
        SkillContext c = new SkillContext(f.snap, null, null, f.habits, null, f.rng);
        assertTrue(skill.feasible(c), "low invisibility with potion on hotbar and no enemy in splash");
        f.snap.self.onGround = false;
        assertTrue(skill.feasible(c), "airborne recovery still keeps SUPPLY feasible so regroup flight does not preempt renewal");
        f.snap.self.onGround = true;
        enemy(2, true);
        assertTrue(skill.feasible(c), "enemy in splash: retreat is part of renewal");
        f.snap.inv.slots.clear();
        f.snap.inv.invisibilityInv = 16;
        assertTrue(skill.feasible(c), "potion in pack while enemy near: still feasible to fetch onto hotbar");
        assertTrue(skill.maintains(c), "maintains during FIGHT so engaged fetch still runs");
        f.snap.self.invisibilityTicks = 500;
        assertFalse(skill.feasible(c), "plenty of invisibility left: not feasible");
    }

    @Test void underwaterSplashKeepsJumpingToAvoidSinking() {
        f.snap.self.inWater = true;
        f.snap.self.onGround = false;
        f.snap.self.pitch = 0; // aiming downward, not yet aligned
        f.snap.idle.spots = new Snapshot.IdleView.Spots() {
            public boolean safe(double x, double y, double z) { return true; }
            public boolean splashInReach(boolean up, long tick, Vec3 pos) { return true; }
        };
        List<Intent> intents = tick();
        Intent legs = intents.stream().filter(i -> i.has(Channel.JUMP)).findFirst().orElseThrow();
        assertEquals(Boolean.TRUE, legs.get(Channel.JUMP), "inWater must keep JUMP=true while aiming splash");
    }

    @Test void rejectedCloseExpiresEvenWhenRenewalWasDisabled() {
        f.snap.inv.slots.clear();
        f.snap.inv.invisibilityInv = 16;
        assertNotNull(txn(tick()));
        f.snap.descend.screenOpen = true;
        f.habits.nums.put("invisibility.renew", 0.0);
        for (int n = 0; n < 3; n++) assertTrue(tick().stream().anyMatch(i -> i.get(Channel.HOTBAR) == InvOp.CLOSE));
        var c = new SkillContext(f.snap, null, null, f.habits, null, f.rng);
        assertEquals(Status.FAILURE, skill.tick(run, c, i -> fail("claimed after timeout")));
        assertTrue(tick().isEmpty());
    }
}
