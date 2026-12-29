package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.CandidateSets;
import io.github.noncontextual.playerecho.brain.core.Knockback;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Contact;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.style.CritStyle;
import io.github.noncontextual.playerecho.brain.skill.style.KnockStyle;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * R4-10 近战两种打法的走位（design/v3_fixes_1105.md，AC-MELEE-EDGE-1 / 2 的单元部分）：击退流的等待圈、进场时机、边缘出手、
 * 尾段不越圈按 W、对手持续退出放手；Strafe 在击退流只横移；暴击流每跳按 crit.sideSwitchP 换边、不再按计时换向。
 * 夹具：我在原点，对手在 +z；边缘 2.9、等待圈 2.9 + 0.4 = 3.3；剑冷却 12.5 tick、出手点 0.9
 */
class KnockFootworkTest {
    private final Fix f = new Fix();
    private final Footwork fw = new Footwork(Rng.seeded(5));
    private SprintHit sprint;
    private SkillContext c;
    private SkillRun run, tail;

    // SIDESTEP1228
    @Test
    void lateralKeysRespectWallsAndKeepTheSameForwardKey() {
        var c = f.ctx(Fix.SPRINT);
        f.snap.wallMask = Snapshot.side(-1, 0);
        assertEquals(new Steer(1, 0), Footwork.lane(c, 0, 1, 0, 1, 0, false));
        assertEquals(new Steer(-.4, 1), Footwork.lane(c, 0, 1, 1, .4, 0, false));
        assertEquals(1, Footwork.tap(c, -1));
        f.snap.wallMask = Snapshot.side(1, 0);
        assertEquals(-1, Footwork.tap(c, 1));
        f.snap.wallMask = 0;
        assertEquals(-1, Footwork.tap(c, -1));
    }

    @Test
    void theSameCrossingCanBeAnOpeningOrAnIncomingHit() {
        var c = f.ctx(Fix.SPRINT);
        reach(2.99);
        var t = f.target();
        t.mainHandClass = f.snap.self.mainHandClass = "sword";
        t.estVel = new Vec3(.2, 0, 0);
        assertEquals(1, Footwork.lane(c, 0, 1, 0, 1, 1, false).dx());
        f.snap.report.hitEntity = true;
        f.snap.report.hitId = t.id;
        assertTrue(t.reachDist + Exchange.motion(f.snap, t).nextX() > ChaseUtility.REACH);
        assertEquals(-1, Footwork.lane(c, 0, 1, 0, 1, 1, false).dx());
        f.snap.report.reset();
        t.swingAgo = 100;
        assertEquals(-1, Footwork.lane(c, 0, 1, 0, -1, 12, false).dx());
        t.estVel = Vec3.ZERO;
        reach(2.1);
        assertEquals(-1, Footwork.lane(c, 0, 1, 0, 1, 1, false).dx());
        assertEquals(1, Footwork.lane(c, 0, 1, 0, -1, 1, false).dx());
    }

    /** 刚打中他、画面还没照出来的那几 tick：照样知道他正往外飞；画面照出来以后按看到的算，前后差不到一格 */
    @Test
    void theBlowIsRememberedUntilTheViewShowsIt() {
        f.ctx(Fix.SPRINT);
        var t = f.target();
        t.estVel = new Vec3(0, 0, -.28);
        t.onGround = true;
        t.viewDelay = 5;
        reach(2.5);
        assertTrue(Exchange.motion(f.snap, t).speed() < 0, "he is coming");
        f.snap.report.hitEntity = f.snap.report.sprintImpact = true;
        f.snap.report.hitId = t.id;
        double before = SprintHit.edgeView(f.snap).ahead();
        for (int since = 1; since <= t.viewDelay; since++) {
            f.snap.report.reset();
            double ahead = SprintHit.edgeView(f.snap).ahead();
            assertTrue(ahead > before, "tick " + since);
            before = ahead;
        }
        f.snap.report.reset();
        assertTrue(Exchange.motion(f.snap, t).speed() < 0, "the view has caught up: believe it");
    }

    /** 刚打中他、他正飞出去：现在离得近也不往后退 */
    @Test
    void noStepBackWhileHeIsFlyingOut() {
        knockBot();
        var t = f.target();
        t.onGround = true;
        t.viewDelay = 5;
        reach(2.5);
        cooldown(1);
        var e = SprintHit.edgeView(f.snap);
        assertTrue(Exchange.move(c, e, 11, 2.9, 3.3, true).radial() < 0, "他站着：退回圈上");
        f.snap.report.hitEntity = f.snap.report.sprintImpact = true;
        f.snap.report.hitId = t.id;
        assertTrue(Exchange.move(c, SprintHit.edgeView(f.snap), 11, 2.9, 3.3, true).radial() >= 0, "他在飞出去：不退");
    }

    /** 我自己刚被打离地：落地前刹不住，到能出手时比站在地上时离他远 */
    @Test
    void aManKnockedOffHisFeetDriftsUntilHeLands() {
        var c = f.ctx(Fix.SPRINT);
        f.habits.nums.put("crit.chase.weight", 1.0);
        f.habits.nums.put("crit.chase.horizon", 40.0);
        var me = f.snap.self;
        var t = f.target();
        t.onGround = true;
        reach(2.5);
        me.attackProgress = 0;
        me.vel = new Vec3(0, 0, -.46);
        assertEquals(0, Exchange.airborne(f.snap));
        double standing = ChaseUtility.prepare(c).start().gap() + ChaseUtility.prepare(c).start().tick() * .28;
        me.onGround = false;
        me.vel = new Vec3(0, .3136, -.46);
        int land = Exchange.airborne(f.snap);
        assertTrue(land >= 8 && land <= 12, "lands after " + land);
        var flying = ChaseUtility.prepare(c).start();
        assertTrue(flying.gap() + flying.tick() * .28 > standing + .5, flying + " against " + standing);
    }

    /** 他在圈外迎面跑来：现在起跳正好落到他身上；同一距离他跑开就不跳 */
    @Test
    void takesOffFromOutsideReachWhenTheFallMeetsHim() {
        var c = f.ctx(Fix.CRIT);
        var me = f.snap.self;
        var t = f.target();
        me.onGround = me.canSprint = t.onGround = true;
        me.attackProgress = 1;
        me.vel = new Vec3(0, 0, .13);
        reach(4.6);
        t.inReach = false;
        t.estVel = new Vec3(0, 0, -.13);
        var leap = ChaseUtility.leap(c);
        assertTrue(leap != null && leap.from() == 0 && leap.arrival().gap() <= 3, "comes at me: " + leap);
        t.estVel = new Vec3(0, 0, .28);
        assertFalse(ChaseUtility.springs(c), "runs away: " + ChaseUtility.leap(c));
    }

    /** 抽到的出手延迟只推迟起跳；跳起来之后只等武器好 */
    @Test
    void theDrawnDelayDoesNotHoldBackTheBlowInTheAir() {
        var c = f.ctx(Fix.CRIT);
        var me = f.snap.self;
        me.attackProgress = 1;
        me.sinceSwing = 13;
        me.onGround = true;
        var crit = new CritTiming(Fix.AIM);
        f.habits.nums.put("crit.shieldJump.use", 0.0);
        f.habits.nums.put("crit.postHitJump", 0.0);
        var r = crit.start(c);
        r.param("critDelay", 20);
        assertTrue(crit.due(r, c) > 0, "on the ground the slow hand waits");
        r.param("leapt", 1);
        me.onGround = false;
        assertEquals(0, crit.due(r, c), "in the air only the weapon does");
    }

    /** 站着的人挨一下疾跑击退：第一步之后吃的是地面摩擦，录像 144 次的第二步是 0.32 格 */
    @Test
    void aManStandingOnTheGroundSlidesLikeTheRecordings() {
        var path = new Knockback(0, 0, 0, Double.POSITIVE_INFINITY, true);
        ChaseUtility.strike(path, ChaseUtility.Option.SPRINT);
        double first = path.speed();
        path.advance(0);
        assertEquals(first * Knockback.GROUND_DRAG, path.speed(), 1e-9);
        path.advance(0);
        assertEquals(first * Knockback.GROUND_DRAG * Ballistics.AIR_DRAG, path.speed(), 1e-9);
    }

    @Test
    void aMateCanBlockTheHitEvenWhenBothLanesHaveRoom() {
        var c = f.ctx(Fix.SPRINT);
        reach(2.5);
        f.snap.self.eye = new Vec3(0, 1.62, 0);
        f.snap.host.friends.add(new Contact.Body(new Vec3(-.3, 0, 1.5), Vec3.ZERO, Contact.exposed(false)));
        assertEquals(1, Footwork.lane(c, 0, 1, 0, 1, 1, false).dx());
        f.snap.host.friends.clear();
        assertEquals(-1, Footwork.lane(c, 0, 1, 0, 1, 1, false).dx());
    }

    /** 击退流和暴击流 = 走过去砍 − 顺着的那种出手少拿的：差出平手带才换，在带里抖不来回换，换了人不拿旧账算 */
    @Test
    void theFootworkFollowsTheSwingThatBringsMoreAndIgnoresJitter() {
        reach(2.9);
        var t = f.target();
        t.id = 7;
        t.visible = true;
        f.snap.inv.bestMeleeDmg = 8;
        f.snap.inv.bestMeleeCd = 12.5f;
        Skill knock = new KnockStyle().footwork(fw);
        Skill crit = new CritStyle().footwork(fw);
        var c = f.ctx(Fix.SPRINT);
        assertEquals(knock.value(c), crit.value(c), 1e-9, "not compared yet: the same walk");
        var sets = new CandidateSets(java.util.List.of(
                new CandidateSets.Entry(knock, null, () -> true, () -> 0, () -> knock.holdsSelection(c), () -> knock.value(c)),
                new CandidateSets.Entry(crit, null, () -> true, () -> 0, () -> crit.holdsSelection(c), () -> crit.value(c))));
        var rng = CandidateSets.stream(1);
        Skill running = sets.choose(Need.FIGHT, f.snap, null, rng, null);
        var first = running;
        for (int i = 0; i < 400; i++) {
            f.next();
            if (i % 13 == 0) fw.compared(bids(1, i % 2 == 0 ? 1.1 : .9), f.snap);
            running = sets.choose(Need.FIGHT, f.snap, null, rng, running);
            assertSame(first, running, "tick " + i);
        }
        fw.compared(bids(.4, 1.2), f.snap);
        assertEquals(.8 * 8, crit.value(c) - knock.value(c), 1e-9);
        assertSame(crit, sets.choose(Need.FIGHT, f.snap, null, rng, knock));
        fw.compared(bids(1.2, .4), f.snap);
        assertSame(knock, sets.choose(Need.FIGHT, f.snap, null, rng, crit));
        t.id = 8;
        assertEquals(knock.value(c), crit.value(c), 1e-9, "someone else");
    }

    private static ChaseUtility.Prepared bids(double sprint, double crit) {
        return new ChaseUtility.Prepared(null, null, 8, sprint, 0, crit, 0, 0, null);
    }

    private void knockBot() {
        f.habits.nums.put("knock.edge", 2.9);
        f.habits.nums.put("knock.waitMargin", 0.4);
        f.habits.nums.put("spacing.closeTicks", 10.0);
        sprint = (SprintHit) new SprintHit(Fix.AIM).footwork(fw);
        c = f.ctx(Fix.SPRINT);
        reach(3.3);
        run = sprint.start(c);
        tail = new SkillRun(sprint.tail(), null, Band.MAIN, 5, 0, null);
        fw.side(1);
    }

    /** 对手的 眼→碰撞箱 距离（延迟视图）；脚到脚按 + 0.3 */
    private void reach(double d) {
        Snapshot.EnemyView t = f.target();
        t.reachDist = d;
        t.dist = d + 0.3;
        t.pos = new Vec3(0, 0, d + 0.3);
        t.eye = new Vec3(0, 1.62, d + 0.3);
        t.inReach = d <= 3.0;
    }

    /** 冷却从挥手起每 tick 涨 1/12.5（剑）：离出手点 0.9 的 tick 数 = ceil((0.9 − (s + 0.5) / 12.5) × 12.5) */
    private void cooldown(int sinceSwing) {
        f.snap.self.sinceSwing = sinceSwing;
        f.snap.self.attackProgress = Math.min(1f, (sinceSwing + 0.5f) / 12.5f);
    }

    /** 一 tick：出手段在前、尾段在后（同注册顺序）；返回出手段的状态 */
    private Status tick() {
        f.next();
        Status st = sprint.tick(run, c, f);
        sprint.tail().tick(tail, c, f);
        return st;
    }

    private Intent tailWith(Channel ch) {
        for (Intent i : f.out) if (i.owner() == tail && i.has(ch)) return i;
        return null;
    }

    private Steer tailSteer() {
        Intent i = tailWith(Channel.MOVE_PLANAR);
        assertNotNull(i, "尾段出控距的移动");
        assertInstanceOf(Steer.class, i.get(Channel.MOVE_PLANAR));
        return (Steer) i.get(Channel.MOVE_PLANAR);
    }

    @Test
    void waitsOnTheCircleOutsideReachWithoutCrossingIt() {
        knockBot();
        cooldown(2);  // 离出手 9 tick
        reach(2.6);
        tick();
        assertTrue(tailSteer().dz() < 0, "圈内（边缘内）：退回等待圈");
        assertEquals(1, tailWith(Channel.MOVE_PLANAR).subPriority(), "压过旧近战段的直贴（MAIN、subPriority 1）");
        assertEquals(Boolean.FALSE, tailWith(Channel.SPRINT).get(Channel.SPRINT));
        assertEquals(Boolean.FALSE, tailWith(Channel.JUMP).get(Channel.JUMP), "控距不跑跳");
        assertTrue(fw.knock(f.snap.tick), "盖章：Strafe 只横移、KeepRange 让出");
        reach(3.3);
        tick();
        assertEquals(0, tailSteer().dz(), 1e-9, "在等待圈上：径向不动");
        assertEquals(-1, tailSteer().dx(), 1e-9, "横移按 Strafe 的方向，全速");
        reach(4.0);
        tick();
        assertTrue(tailSteer().dz() > 0, "圈外：走回等待圈");
        assertEquals(Boolean.TRUE, tailWith(Channel.SPRINT).get(Channel.SPRINT), "在圈外就跑回去：估价也是按跑算的");
        assertTrue(sprint.continuesOutsideReach(), "6 格内续跑，不交给旧近战段");
    }

    @Test
    void entersWithWAndSprintOnlyWhenTheHitIsAsCloseAsTheWalk() {
        knockBot();
        reach(3.3);   // 离边缘 0.4 格：ceil(0.4 / 0.25) = 2 < wtapTicks 3 → 离出手 ≤ 3 tick 进场
        cooldown(7);  // 离出手 4 tick
        tick();
        assertEquals(0, tailSteer().dz(), 1e-9, "还早：在圈上等");
        cooldown(8);  // 3 tick
        tick();
        assertEquals(new Steer(0, 1), tailSteer(), "进场：径直朝对手");
        assertEquals(Boolean.TRUE, tailWith(Channel.SPRINT).get(Channel.SPRINT), "W + 疾跑");
        // 冷却没到却已在边缘内：停下只横移，不越过边缘
        cooldown(9);  // 2 tick
        reach(2.8);
        tick();
        assertEquals(0, tailSteer().dz(), 1e-9);
        assertEquals(Boolean.FALSE, tailWith(Channel.SPRINT).get(Channel.SPRINT));
        // 离边缘 1.3 格：对手站着要 6 tick，迎面走来（0.3 格 / tick）只要 3 tick
        reach(4.2);
        cooldown(5);  // 6 tick
        tick();
        assertEquals(Boolean.TRUE, tailWith(Channel.SPRINT).get(Channel.SPRINT), "对手站着：离出手 6 tick 就进场");
        f.target().estVel = new Vec3(0, 0, -0.3);
        tick();
        assertEquals(0, tailSteer().dz(), 1e-9, "他自己走过来，刹住之前就到圈上：站着等");
        reach(3.3);
        tick();
        assertTrue(tailSteer().dz() <= 0, "对手迎面走到圈边：不再往里");
    }

    @Test
    void strikesOnlyAtTheEdgeThenFallsBackToVanillaReach() {
        knockBot();
        // BF1127 #35：命中按出手那一 tick 自己的 0.13 扣过；edge 2.9 时触及内（≤ 3.0）已没有「边缘外」的站位，这里取 2.7
        f.habits.nums.put("knock.edge", 2.7);
        cooldown(11);  // 到点
        f.snap.self.sprinting = true;
        f.target().crosshair = true;
        reach(3.0);
        assertEquals(Status.RUNNING, tick(), "到点了对手还在边缘外：不出手，尾段进场");
        assertEquals(Boolean.TRUE, tailWith(Channel.SPRINT).get(Channel.SPRINT));
        reach(2.85);
        assertEquals(Status.SUCCESS, tick(), "reachDist ≤ edge 且到点即出手");
        // 对手一直在边缘外（还在原版触及内）：最多等 spacing.closeTicks tick，之后按原版触及照常出手
        run = sprint.start(c);
        reach(3.0);
        int waited = 0;
        while (tick() == Status.RUNNING) assertTrue(++waited <= 10, "等不超过 closeTicks");
        assertEquals(10, waited);
    }

    /** 我 tick 末速度朝对手（+z）的分量 */
    private void inward(double v) {
        f.snap.self.vel = new Vec3(0, 0, v);
    }

    @Test
    void enterTicksFollowVanillaSprintAcceleration() {
        // 从静止疾跑：0.13、0.201、0.240 … 累计 0.13 / 0.331 / 0.571 / 0.832 / 1.104 / 1.383
        assertEquals(3, SprintHit.enterTicks(0.4, 0, 0));
        assertEquals(6, SprintHit.enterTicks(1.3, 0, 0));
        assertEquals(1, SprintHit.enterTicks(-0.2, 0, 0), "已在边缘内：疾跑也要先按一 tick");
        assertEquals(2, SprintHit.enterTicks(0.4, 0.15, 0), "已在往里跑（tick 末 0.15 → 下一步 0.28）");
        assertEquals(3, SprintHit.enterTicks(1.3, 0, 0.3), "对手迎面走来");
        assertEquals(SprintHit.MAX_ENTER, SprintHit.enterTicks(1.0, 0, -0.4), "对手退得比我追得快");
    }

    @Test
    void atEdgePicksTheTickNearestTheEdge() {
        assertTrue(SprintHit.atEdge(2.9, 0, 2.9));
        assertFalse(SprintHit.atEdge(2.95, 0, 2.9), "站着不动：不到边缘不出手");
        assertTrue(SprintHit.atEdge(3.03, 0.28, 2.9), "再冲一 tick 到 2.75：这一 tick 离边缘更近");
        assertFalse(SprintHit.atEdge(3.1, 0.28, 2.9), "再冲一 tick 到 2.82：下一 tick 更近");
        // BF1127 #35：出手那一 tick 自己还按着 W + 疾跑往里走 inward + 加速度，命中时的距离按这一步扣掉
        SprintHit.EdgeView sprinting = new SprintHit.EdgeView(3.2, 3.2, 0.15, 0, 0, 1);
        assertEquals(2.92, sprinting.hitAt(), 1e-9);
        assertTrue(SprintHit.atEdge(sprinting, 2.9), "准星 3.2、这一 tick 自己走 0.28：命中 2.92，比再冲一 tick 的 2.64 近");
        assertFalse(SprintHit.atEdge(new SprintHit.EdgeView(3.5, 3.5, 0.15, 0, 0, 1), 2.9), "命中 3.22：下一 tick 更近");
    }

    @Test
    void strikesWhereTheClientCrosshairSeesTheEdgeNotWhereTheDelayedViewDoes() {
        knockBot();
        cooldown(11);
        f.snap.self.sprinting = true;
        f.target().crosshair = true;
        // 疾跑冲进来（tick 末 0.15，下一步 0.28）：3.03 已是离 2.9 最近的一 tick；客户端画出来的已在触及内
        inward(0.15);
        reach(3.03);
        f.target().inReach = true;
        assertEquals(Status.SUCCESS, tick(), "冲进来时在边缘外半步内就出手，不等冲过边缘");
        // 延迟视图 6 tick、对手以 0.2 格 / tick 迎面走来：出手那一 tick 画出来的位置比 reachDist 近 0.2 × (6 − 3) = 0.6
        run = sprint.start(c);
        inward(0);
        f.target().viewDelay = 6;
        f.target().estVel = new Vec3(0, 0, -0.2);
        reach(3.4);
        assertEquals(Status.RUNNING, tick(), "客户端画出来的还在原版触及外：点了也是点空");
        f.target().inReach = true;
        assertEquals(Status.SUCCESS, tick(), "按外推的边缘出手（ahead 2.8 ≤ 2.9）");
    }

    @Test
    void readyButNotClickingHoldsAtTheEdgeInsteadOfRunningIn() {
        knockBot();
        cooldown(11);
        f.snap.self.sprinting = true;
        f.snap.self.yaw = 180;  // 背对对手：准星对不上，这一 tick 不出手
        reach(2.85);
        assertEquals(Status.RUNNING, tick());
        assertEquals(0, tailSteer().dz(), 1e-9, "到了边缘：径向不动只横移，不往里冲");
        assertEquals(Boolean.FALSE, tailWith(Channel.SPRINT).get(Channel.SPRINT));
        inward(0.2);
        tick();
        assertTrue(tailSteer().dz() < 0, "还在往里冲：按 S 刹住");
        inward(0);
        reach(2.6);
        tick();
        assertTrue(tailSteer().dz() < 0, "对手压进边缘内：退回边缘");
        reach(2.85);
        f.snap.self.sprinting = false;
        tick();
        assertTrue(tailSteer().dz() > 0, "没在疾跑：按一 tick W + 疾跑续上");
        assertEquals(Boolean.TRUE, tailWith(Channel.SPRINT).get(Channel.SPRINT));
    }

    /** 出手那一 tick（重置计划这一 tick 没给按键时；给了照重置，W-tap 本身就是命中 tick 松 W）：在疾跑就保住 W + 疾跑，没疾跑就停 */
    @Test
    void clickTickKeepsWAndSprintSoTheHitCarriesSprintKnockback() {
        SprintHit.EdgeView at = new SprintHit.EdgeView(2.85, 2.85, 0.2, 0, 0, 1);
        assertEquals(new SprintHit.Step(1, true), SprintHit.knockStep(at, 2.9, 3.3, 0, true, true, true, true));
        assertEquals(new SprintHit.Step(-1, false), SprintHit.knockStep(at, 2.9, 3.3, 0, true, true, false, true), "没疾跑：刹住");
        assertEquals(new SprintHit.Step(-1, false), SprintHit.knockStep(at, 2.9, 3.3, 0, true, false, true, true), "到了边缘没出手：刹住");
    }

    /** 11-07 回归修复 C9：控距这段（等待圈在触及外、打法的接近在走寻路看路）尾段一直看着对手，压过接近的看路（MAIN、subPriority 1） */
    @Test
    void waitingOnTheCircleKeepsLookingAtTheOpponent() {
        knockBot();
        cooldown(2);
        reach(3.3);
        tick();
        Intent look = tailWith(Channel.LOOK);
        assertNotNull(look, "等待段尾段交 LOOK");
        assertEquals(1, look.subPriority(), "压过打法接近的寻路看路（MAIN、subPriority 0）");
        io.github.noncontextual.playerecho.brain.core.Aim a = assertInstanceOf(io.github.noncontextual.playerecho.brain.core.Aim.class, look.get(Channel.LOOK));
        assertFalse(a.steady(), "跟着对手瞄（带视觉修正容差）");
        assertTrue(a.at().z() > 3.0, "瞄的是对手的碰撞箱（脚下 z = 3.6，近面 3.3）");
    }

    /** 11-07 回归修复 C10：出手后重置的「松 W 停住」tick 里冷却没好、在边缘内：让给控距的后退；本来就退 / 按 W 的照重置 */
    @Test
    void resetStandStillYieldsToTheStepBackInsideTheEdge() {
        assertTrue(SprintHit.resetYieldsToStepBack(new SprintHit.Keys(new io.github.noncontextual.playerecho.brain.core.Move(0, 1), false, false), -1));
        assertFalse(SprintHit.resetYieldsToStepBack(new SprintHit.Keys(new io.github.noncontextual.playerecho.brain.core.Move(0, 1), false, false), 0), "控距不退：照重置");
        assertFalse(SprintHit.resetYieldsToStepBack(new SprintHit.Keys(new io.github.noncontextual.playerecho.brain.core.Move(-1, 0), false, false), -1), "重置本来就按 S");
        assertFalse(SprintHit.resetYieldsToStepBack(new SprintHit.Keys(new io.github.noncontextual.playerecho.brain.core.Move(1, 0), true, false), -1), "按回 W 的一步走原判据");
        assertFalse(SprintHit.resetYieldsToStepBack(new SprintHit.Keys(null, false, false), -1), "只管疾跑键的 tick 本来就用控距的移动");
    }

    /** 11-07 回归修复 C5：等待圈按准星看到的距离（ahead）站，对手迎面走来时延迟视图的 reach 偏远，按它站会站进圈里 */
    @Test
    void waitCircleUsesTheCrosshairDistanceNotTheDelayedView() {
        SprintHit.EdgeView coming = new SprintHit.EdgeView(3.3, 2.9, 0, 0.2, 0, 1);
        assertEquals(-1, SprintHit.knockStep(coming, 2.9, 3.3, 8, false, false, false, true).radial(), "延迟视图在圈上、准星看到的在圈里：退");
        SprintHit.EdgeView still = new SprintHit.EdgeView(3.3, 3.3, 0, 0, 0, 1);
        assertEquals(0, SprintHit.knockStep(still, 2.9, 3.3, 8, false, false, false, true).radial(), "对手不动：两者一样，在圈上不动");
    }

    /** 11-07 回归修复 C5：停在边缘时对手迎面走来，按它下一 tick 的位置判压没压进死区，提前一步退（出手不落到 edge − 死区以内） */
    @Test
    void holdAtTheEdgeStepsBackOneTickAheadOfAnApproachingOpponent() {
        SprintHit.EdgeView coming = new SprintHit.EdgeView(2.8, 2.8, 0, 0.2, 0, 1);
        assertEquals(new SprintHit.Step(-1, false), SprintHit.knockStep(coming, 2.9, 3.3, 3, true, false, true, true), "下一 tick 2.6 < 2.75：现在就退");
        SprintHit.EdgeView still = new SprintHit.EdgeView(2.8, 2.8, 0, 0, 0, 1);
        assertEquals(new SprintHit.Step(0, false), SprintHit.knockStep(still, 2.9, 3.3, 3, true, false, true, true), "对手不动：在死区内不动");
        SprintHit.EdgeView leaving = new SprintHit.EdgeView(2.8, 2.8, 0, -0.2, 0, 1);
        assertEquals(new SprintHit.Step(0, false), SprintHit.knockStep(leaving, 2.9, 3.3, 3, true, false, true, true), "对手在退：不提前退");
    }

    /**
     * design/sword_edge.md §3 A（档 3）：冷却中对手压上来，按合拢速度往前看 3 tick 会进目标距离（没进场 = 等待圈，进场 = 边缘 + 死区）就直线后退、不横移；
     * 对手不动 / 在退、或已经在后退且速度跟得上时照改前；进场后照现在的速度到点前已到不了边缘（要冲）时不退；关着时与改前逐位相同
     */
    @Test
    void backOffRetreatsStraightWhileTheOpponentAdvancesDuringTheCooldown() {
        SprintHit.EdgeView coming = new SprintHit.EdgeView(3.6, 3.5, 0, 0.21, 0, 1);
        assertEquals(new SprintHit.Step(-1, false, true), SprintHit.knockStep(coming, 2.9, 3.35, 8, false, false, false, true, true), "3.5 − 0.63 < 3.35：直线退");
        assertEquals(SprintHit.knockStep(coming, 2.9, 3.35, 8, false, false, false, true), SprintHit.knockStep(coming, 2.9, 3.35, 8, false, false, false, true, false), "关着：同改前");
        SprintHit.EdgeView backing = new SprintHit.EdgeView(3.5, 3.4, -0.21, 0.21, 0, 1);
        assertFalse(SprintHit.knockStep(backing, 2.9, 3.35, 8, false, false, false, true, true).straight(), "退得跟对手一样快、在圈外：不必再退");
        SprintHit.EdgeView still = new SprintHit.EdgeView(3.3, 3.3, 0, 0, 0, 1);
        assertEquals(SprintHit.knockStep(still, 2.9, 3.35, 8, false, false, false, true), SprintHit.knockStep(still, 2.9, 3.35, 8, false, false, false, true, true), "对手不动：同改前");
        SprintHit.EdgeView edge = new SprintHit.EdgeView(3.1, 3.1, 0, 0.21, 0, 1);
        assertEquals(new SprintHit.Step(-1, false, true), SprintHit.knockStep(edge, 2.9, 3.35, 4, true, false, true, true, true), "进场后冷却没到：守在边缘 + 死区，直线退");
        assertEquals(new SprintHit.Step(1, true), SprintHit.knockStep(edge, 2.9, 3.35, 0, true, false, true, true, true), "冷却到了、按一 tick 后 2.76 ≤ 2.95：按 W + 疾跑");
        assertEquals(new SprintHit.Step(1, true), SprintHit.knockStep(edge, 2.9, 3.35, 1, true, false, false, true, true), "还差 1 tick、按一 tick 后 2.76：现在按，到点那一 tick 已在疾跑");
        SprintHit.EdgeView early = new SprintHit.EdgeView(3.6, 3.6, 0, 0.21, 0, 1);
        assertEquals(new SprintHit.Step(0, false, true), SprintHit.knockStep(early, 2.9, 3.35, 0, true, false, false, true, true), "冷却到了、对手自己走进来、按了也够不着：原地等，不往里冲");
        assertEquals(new SprintHit.Step(1, true), SprintHit.knockStep(early, 2.9, 3.35, 0, true, false, false, true, false), "关着：照改前冲");
        SprintHit.EdgeView rushing = new SprintHit.EdgeView(3.6, 3.6, 0.25, 0.21, 0, 1);
        assertEquals(new SprintHit.Step(-1, false, true), SprintHit.knockStep(rushing, 2.9, 3.35, 0, true, false, true, true, true), "往里冲得快：刹");
        SprintHit.EdgeView far = new SprintHit.EdgeView(4.5, 4.5, 0, 0.05, 0, 1);
        assertEquals(new SprintHit.Step(1, true), SprintHit.knockStep(far, 2.9, 3.35, 2, true, false, true, true, true), "进场了、要冲才赶得上：不退");
    }

    @Test
    void enteringBeforeTheCooldownDoesNotCoastIntoTheEdge() {
        knockBot();
        reach(3.3);
        cooldown(8);  // 离出手 3 tick = 从静止疾跑走完 0.4 格：进场
        tick();
        assertEquals(Boolean.TRUE, tailWith(Channel.SPRINT).get(Channel.SPRINT));
        // 下一 tick：已冲到 3.0、tick 末 0.28 往里：再冲一步就进边缘，离出手还有 2 tick → 刹住，不退回等待圈
        cooldown(9);
        reach(3.0);
        inward(0.28);
        tick();
        assertTrue(tailSteer().dz() < 0, "刹车");
        assertEquals(Boolean.FALSE, tailWith(Channel.SPRINT).get(Channel.SPRINT));
        // 刹住后停在边缘上、离出手仍 2 tick（从静止走完 0 格只要 1 tick，不锁的话会退回等待圈）
        inward(0.02);
        reach(2.9);
        cooldown(10);
        f.snap.self.attackProgress = 9.5f / 12.5f;
        tick();
        assertEquals(0, tailSteer().dz(), 1e-9, "同一冷却周期内锁在进场段：停在边缘等，不回等待圈");
        // 离出手 1 tick、离边缘 0.1 格：再走一步正好到点
        reach(3.0);
        f.next();
        cooldown(11);
        f.snap.self.attackProgress = 10.5f / 12.5f;
        sprint.tail().tick(tail, c, f);
        assertTrue(tailSteer().dz() > 0, "到点前一 tick 才往前走");
    }

    @Test
    void resprintWIsPressedOnlyOutsideTheWaitCircle() {
        for (double after : new double[]{3.0, 4.0}) {
            KnockFootworkTest t = new KnockFootworkTest();
            t.knockBot();
            t.cooldown(11);
            t.f.snap.self.sprinting = true;
            t.f.target().crosshair = true;
            t.reach(2.85);
            assertEquals(Status.SUCCESS, t.tick());
            // 下一 tick 回报执行且打中：没有 tap 习惯的计划 = 命中 tick 松 W、下一 tick 按回 W + 疾跑
            t.f.next();
            t.f.snap.report.attack = Snapshot.Outcome.EXECUTED;
            t.f.snap.report.hitEntity = true;
            t.cooldown(0);
            t.reach(after);
            t.sprint.tail().tick(t.tail, t.c, t.f);
            Object move = t.tailWith(Channel.MOVE_PLANAR).get(Channel.MOVE_PLANAR);
            if (after < 3.3) {
                assertInstanceOf(Steer.class, move, "等待圈内：不按回 W，改按控距");
                assertTrue(((Steer) move).dz() < 0, "退回等待圈");
                assertEquals(Boolean.FALSE, t.tailWith(Channel.SPRINT).get(Channel.SPRINT));
            } else {
                assertEquals(new Move(1, 0), move, "等待圈外：照尾段按回 W");
                assertEquals(Boolean.TRUE, t.tailWith(Channel.SPRINT).get(Channel.SPRINT));
            }
        }
    }

    @Test
    void releasesAfterTheOpponentStaysOutsideTheCircleForTwentyTicks() {
        knockBot();
        cooldown(0);
        reach(5.0);
        for (int i = 0; i < SprintHit.RELEASE_TICKS; i++) {
            sprint.tail().tick(tail, c, f);
            f.next();
        }
        assertTrue(sprint.continuesOutsideReach(), "20 tick 还在控距");
        sprint.tail().tick(tail, c, f);
        assertFalse(sprint.continuesOutsideReach(), "第 21 tick 放手：照常追");
        f.next();
        f.next();
        assertFalse(fw.knock(f.snap.tick));
        // 回到等待圈也不自己恢复：下次选中 sprintHit 才再控距
        reach(3.3);
        sprint.tail().tick(tail, c, f);
        assertNull(tailWith(Channel.MOVE_PLANAR));
    }

    @Test
    void anotherHitSkillStartedEndsTheKnockStyle() {
        knockBot();
        cooldown(2);
        tick();
        assertNotNull(tailWith(Channel.MOVE_PLANAR));
        CritTiming crit = (CritTiming) new CritTiming(Fix.AIM).footwork(fw);
        crit.start(f.ctx(Fix.CRIT));
        assertTrue(fw.crit());
        f.next();
        sprint.tail().tick(tail, c, f);
        assertNull(tailWith(Channel.MOVE_PLANAR), "选中跳劈：走位归暴击流（录像距离），不再控距");
        assertFalse(sprint.continuesOutsideReach());
    }

    /**
     * pvp_092b E3 A2：打法仍是击退流（打法写了 KNOCK），在跑的出手换成跳劈——控距不出键（没有控距的移动、JUMP = false、视角），也不盖章；
     * 同一目标再选中疾跑一击，控距照旧
     */
    @Test
    void knockStyleHandsTheLegsBackWhileCritTimingIsTheRunningAttack() {
        knockBot();
        fw.style(Footwork.KNOCK);
        cooldown(2);
        reach(2.6);
        tick();
        assertEquals(Boolean.FALSE, tailWith(Channel.JUMP).get(Channel.JUMP), "疾跑一击在跑：照旧控距");
        CritTiming crit = (CritTiming) new CritTiming(Fix.AIM).footwork(fw);
        crit.start(f.ctx(Fix.CRIT));
        assertEquals("critTiming", fw.attack());
        assertFalse(fw.crit(), "打法没变，仍是击退流");
        for (int i = 0; i < 2; i++) {
            f.next();
            sprint.tail().tick(tail, c, f);
            assertNull(tailWith(Channel.MOVE_PLANAR), "腿交还侧移 / 卡距离 / 接近段");
            assertNull(tailWith(Channel.JUMP), "不压跳劈的起跳");
            assertNull(tailWith(Channel.LOOK));
        }
        assertFalse(fw.knock(f.snap.tick), "不盖章：Strafe、KeepRange 照暴击流的样子出");
        fw.style(Footwork.CRIT);
        reach(3.4);
        run = sprint.start(c);
        f.next();
        sprint.tail().tick(tail, c, f);
        assertEquals(Boolean.FALSE, tailWith(Channel.JUMP).get(Channel.JUMP), "再选中疾跑一击：控距接回");
        assertTrue(fw.knock(f.snap.tick));
    }

    /** E3 A2：疾跑一击命中后选中跳劈，命中的重置计划照常放完（属于刚打出的那一下）；按的是重置的键，不是控距 */
    @Test
    void resetPlanAfterASprintHitStillPlaysOutUnderCritTiming() {
        knockBot();
        fw.style(Footwork.KNOCK);
        cooldown(11);
        f.snap.self.sprinting = true;
        f.target().crosshair = true;
        reach(2.85);
        assertEquals(Status.SUCCESS, tick());
        f.next();
        f.snap.report.attack = Snapshot.Outcome.EXECUTED;
        f.snap.report.hitEntity = true;
        cooldown(0);
        reach(3.0);
        ((CritTiming) new CritTiming(Fix.AIM).footwork(fw)).start(f.ctx(Fix.CRIT));
        sprint.tail().tick(tail, c, f);
        // 没有 tap 习惯的计划：命中 tick 松 W、下一 tick 按回 W + 疾跑；控距在跑时等待圈内会改按后退（resprintWIsPressedOnlyOutsideTheWaitCircle）
        assertEquals(new Move(1, 0), tailWith(Channel.MOVE_PLANAR).get(Channel.MOVE_PLANAR), "照尾段按回 W");
        assertEquals(Boolean.TRUE, tailWith(Channel.SPRINT).get(Channel.SPRINT));
        assertNull(tailWith(Channel.JUMP));
        assertNotNull(sprint.plan(), "计划还在走");
    }

    @Test
    void withoutFootworkOrHabitsNothingChanges() {
        SprintHit plain = new SprintHit(Fix.AIM);
        SkillContext pc = f.ctx(Fix.SPRINT);
        plain.start(pc);
        assertFalse(plain.continuesOutsideReach(), "没分配 Footwork（测试桩 / 改前）");
        SprintHit noHabit = (SprintHit) new SprintHit(Fix.AIM).footwork(fw);
        noHabit.start(pc);
        assertFalse(noHabit.continuesOutsideReach(), "没有 knock.* 习惯（未经抽签的档案）");
    }

    @Test
    void strafeOnlyMovesSidewaysWhileKnockingEvenOutOfReach() {
        Strafe strafe = new Strafe().footwork(fw);
        SkillRun r = new SkillRun(strafe, null, Band.PARALLEL, 0, 0, null);
        SkillContext sc = f.ctx(Fix.NONE);
        f.target().dist = 1.5;  // 太近：平时退半步
        f.snap.fight.phase = io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.APPROACH;
        f.next();
        strafe.tick(r, sc, f);
        assertNull(f.get(Channel.MOVE_PLANAR), "触及外、不控距：不动");
        fw.knockAt(f.snap.tick);
        f.next();
        strafe.tick(r, sc, f);
        Steer s = (Steer) f.get(Channel.MOVE_PLANAR);
        assertEquals(0, s.dz(), 1e-9, "控距时只横移，径向归 SprintHit");
        assertEquals(fw.side(), (int) -Math.signum(s.dx()), "横移方向写回 Footwork");
    }

    /** 暴击流：每 12 tick 起跳一次（第一跳在 Strafe 开始之后），Strafe 只在起跳那一 tick 换边，换边率 ≈ crit.sideSwitchP */
    private int[] critJumps(double p, int jumps) {
        Footwork w = new Footwork(Rng.seeded(11));
        Strafe strafe = new Strafe().footwork(w);
        SkillRun r = new SkillRun(strafe, null, Band.PARALLEL, 0, 0, null);
        f.habits.nums.put("crit.sideSwitchP", p);
        f.habits.nums.put("strafe.reversalTicks.0", 8.0);
        f.habits.nums.put("strafe.reversalTicks.1", 20.0);
        SkillContext sc = f.ctx(Fix.NONE);
        w.started(Footwork.CRIT);
        int flips = 0;
        double last = 0;
        for (int t = 0; t < jumps * 12; t++) {
            f.next();
            if (t % 12 == 6) w.jumped(sc);
            strafe.tick(r, sc, f);
            double dx = ((Steer) f.get(Channel.MOVE_PLANAR)).dx();
            if (last != 0 && Math.signum(dx) != Math.signum(last)) {
                flips++;
                assertEquals(6, t % 12, "只在起跳那一 tick 换边，不按计时");
            }
            last = dx;
        }
        return new int[]{w.jumps, w.switches, flips};
    }

    @Test
    void critStyleSwitchesSideOnlyOnJumpsWithTheHabitProbability() {
        int[] a = critJumps(0.73, 600);
        assertEquals(600, a[0]);
        assertEquals(a[1], a[2], "Strafe 实际换边次数 = 抽中次数");
        double rate = a[1] / 600.0, sd = Math.sqrt(0.73 * 0.27 / 600);
        assertEquals(0.73, rate, 3 * sd, "换边率");
        int[] always = critJumps(1.0, 50), never = critJumps(0.0, 50);
        assertEquals(50, always[1], "每跳换边");
        assertEquals(0, never[2], "从不换边：也不按计时换向");
    }

    @Test
    void critTimingJumpTickAsksFootworkOnce() {
        CritTiming crit = (CritTiming) new CritTiming(Fix.AIM).footwork(fw);
        f.habits.nums.put("crit.sideSwitchP", 1.0);
        SkillContext cc = f.ctx(Fix.CRIT);
        SkillRun r = crit.start(cc);
        cooldown(6);  // 离出手 5 tick ≤ riseTicks 7：原地起跳
        f.next();
        crit.tick(r, cc, f);
        assertEquals(Boolean.TRUE, f.get(Channel.JUMP));
        assertEquals(Footwork.SWITCH, fw.takeJump(f.snap.tick), "起跳那一 tick 抽了换边");
        assertEquals(Footwork.NO_JUMP, fw.takeJump(f.snap.tick), "取走后作废");
        f.next();
        f.snap.self.onGround = false;
        crit.tick(r, cc, f);
        assertEquals(Footwork.NO_JUMP, fw.takeJump(f.snap.tick), "空中不再抽");
    }
}
