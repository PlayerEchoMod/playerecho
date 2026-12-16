package io.github.noncontextual.playerecho.brain.skill.command;

import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.CommandMode;
import io.github.noncontextual.playerecho.brain.core.CommandParams;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.TargetFacts;
import io.github.noncontextual.playerecho.brain.core.TargetSource;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.Continuation;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 指令技能（v3_contracts §1.7，legacy_migration S1 正式候选）：按脚本给的 Snapshot.command / Snapshot.idle 与目标层事实，各技能单独被 tick 时的决定
 * （公共部分 → 本技能）。谁接活由主技能选择的兜底层定（CommandCandidatesTest）
 */
class CommandSkillsTest {
    private static final Vec3 DEST = new Vec3(10, 64, 4), GATE = new Vec3(40, 64, 40), CELL = new Vec3(0, 60, 7);
    private static final int ENEMY = 7;

    /** 脚本寻路：宿主事实按字段给，调用按顺序记成字符串 */
    static final class ScriptNav implements NavPort {
        final List<String> calls = new ArrayList<>();
        Vec3 callout, run, gate, job, entry;
        boolean inside, stuck, site, waiting, bridging, spent;
        int stall = 160;

        public boolean pathSpent() { return spent; }

        public void lowerShield(IntentOwner o) { calls.add("shield"); }
        public void footprints() { calls.add("footprints"); }
        public Vec3 callout() { return callout; }
        public Vec3 calloutRun() { return run; }
        public void run(IntentOwner o, Vec3 dest) { calls.add("run " + dest); }
        public void face(IntentOwner o, Vec3 at) { calls.add("face " + at); }
        public boolean unstick(IntentOwner o, Vec3 toward) { if (stuck) calls.add("unstick " + toward); return stuck; }
        public Vec3 portalGate() { return gate; }
        public boolean insidePortal() { return inside; }
        public void enterPortal(IntentOwner o, Vec3 g) { calls.add("enter " + g); }
        public void travel(IntentOwner o, Vec3 dest, boolean sprint) { calls.add("travel " + dest + " " + sprint); }
        public void walk(IntentOwner o, Vec3 dest) { calls.add("walk " + dest); }
        public boolean waiting() { return waiting; }
        public boolean bridging() { return bridging; }
        public boolean leavingPortal() { return false; }
        public boolean ringSite(Vec3 dest) { return site; }
        public Vec3 ringJob() { return job; }
        public Vec3 ringEntry() { return entry; }
        public void walkRingEntry(IntentOwner o, Vec3 dest) { calls.add("entry walk " + dest); }
        public int ringStall() { return stall; }
        public void ringBan(Vec3 cell) { calls.add("ban " + cell); }
        public void buildTo(IntentOwner o, Vec3 cell) { calls.add("build " + cell); }
        public void pause(Pause p, String why) { calls.add("pause " + p + " " + why); }
    }

    static final IntentOwner OWNER = new IntentOwner() {
        public Band band() { return Band.COMMAND; }
        public int regOrder() { return 0; }
        public void denied(Intent intent) {}
    };

    private final ScriptNav nav = new ScriptNav();
    private final CommandCommon common = new CommandCommon(nav);
    private final EndRing ring = new EndRing(common);
    private final PortalFollow portal = new PortalFollow(common);
    private final Follow follow = new Follow(common);
    private final MoveTo moveTo = new MoveTo(common);
    private final Regroup regroup = new Regroup(common);
    private final Stand stand = new Stand(common);
    private final Wander wander = new Wander(common);
    private final List<CommandSkill> all = List.of(ring, portal, follow, moveTo, regroup, stand, wander);
    private final List<Intent> out = new ArrayList<>();

    private static Snapshot snap(CommandMode m, Vec3 anchor, boolean starting, boolean paused) {
        Snapshot s = new Snapshot();
        s.tick = 100;
        s.need = Need.COMMAND;
        s.command = new CommandParams(m, anchor, 2.5, "encircle", starting, paused);
        Pause p = Pause.of(s.command, false, false);
        s.idle.on = p != Pause.NONE;
        s.idle.lookOnly = p == Pause.LOOK;
        return s;
    }

    private static SkillContext ctx(Snapshot s) {
        return new SkillContext(s, null, null, null, Purpose.TRAVEL, GlobalRng.INSTANCE);
    }

    /** 这一 tick 可行的技能（按登记顺序） */
    private List<String> feasible(Snapshot s) {
        List<String> ids = new ArrayList<>();
        for (CommandSkill k : all) if (k.feasible(ctx(s))) ids.add(k.id());
        return ids;
    }

    private Status tick(CommandSkill k, Snapshot s) {
        SkillContext c = ctx(s);
        return k.tick(k.start(c), c, out::add);
    }

    @Test
    void idsAreUniqueAndMatchTheLayoutAndTheNeedsTheyServe() {
        Set<String> ids = new HashSet<>();
        for (CommandSkill k : all) assertTrue(ids.add(k.id()), k.id());
        assertEquals(new HashSet<>(io.github.noncontextual.playerecho.brain.SkillLayout.COMMAND_CANDIDATES), ids);
        for (CommandSkill k : List.of(portal, follow, moveTo, regroup)) assertTrue(k.servesNeed(Need.COMMAND) && !k.servesNeed(Need.IDLE), k.id());
        for (CommandSkill k : List.of(stand, wander)) assertTrue(k.servesNeed(Need.IDLE) && k.servesNeed(Need.COMMAND), k.id() + "：站位 / 听令也是执行命令的内容（AC-M2-6）");
        assertTrue(ring.servesNeed(Need.COMMAND) && ring.servesNeed(Need.IDLE), "门边平台：站在门边不走的兵也补环格");
    }

    @Test
    void fallbackLayersReproduceTheOldRouteOrder() {
        assertEquals(0, ring.fallback(Need.COMMAND));
        assertEquals(1, portal.fallback(Need.COMMAND));
        for (CommandSkill k : List.of(follow, moveTo, regroup)) assertEquals(3, k.fallback(Need.COMMAND), k.id());
        assertEquals(0, ring.fallback(Need.IDLE));
        assertEquals(1, stand.fallback(Need.IDLE));
        assertEquals(2, wander.fallback(Need.IDLE));
        assertEquals(4, stand.fallback(Need.COMMAND), "执行命令下站住排在赶路之后");
        assertEquals(5, wander.fallback(Need.COMMAND));
    }

    @Test
    void followTravelsToTheAnchorAfterShieldAndFootprints() {
        assertEquals(List.of("follow"), feasible(snap(CommandMode.FOLLOW, DEST, false, false)));
        tick(follow, snap(CommandMode.FOLLOW, DEST, false, false));
        assertEquals(List.of("shield", "footprints", "travel " + DEST + " true"), nav.calls);
    }

    @Test
    void startingDelayLooksAroundWithoutWalking() {
        Snapshot s = snap(CommandMode.FOLLOW, DEST, true, false);
        assertTrue(s.idle.lookOnly, "起步延迟 = 原地只环顾（Pause.of）");
        assertEquals(List.of("follow", "stand"), feasible(s), "执行命令下跟随接活，闲置下站住接活（命令层 starting 时多半不算要走）");
        tick(follow, s);
        assertEquals(List.of("shield", "footprints", "pause LOOK start"), nav.calls);
        nav.calls.clear();
        tick(stand, s);
        assertEquals("pause LOOK start", nav.calls.get(nav.calls.size() - 1));
        nav.calls.clear();
        tick(moveTo, snap(CommandMode.MOVE_TO, DEST, true, false));
        assertEquals("pause LOOK start", nav.calls.get(nav.calls.size() - 1));
    }

    @Test
    void moveToAndPatrolTravel() {
        for (CommandMode m : new CommandMode[]{CommandMode.MOVE_TO, CommandMode.PATROL}) {
            nav.calls.clear();
            assertEquals(List.of("moveTo"), feasible(snap(m, DEST, false, false)), m.name());
            tick(moveTo, snap(m, DEST, false, false));
            assertEquals("travel " + DEST + " true", nav.calls.get(nav.calls.size() - 1));
        }
    }

    /** 寻路器完整路走到头站着（follow=0/1 next=-）：照旧交目的地，但不算动腿，不持腿进推进契约；还在搜 / 有路时照常持腿 */
    @Test
    void spentPathKeepsTravellingWithoutHoldingTheLegs() {
        Snapshot s = snap(CommandMode.MOVE_TO, DEST, false, false);
        nav.spent = true;
        assertEquals(Status.RUNNING, tick(moveTo, s));
        assertEquals("travel " + DEST + " true", nav.calls.get(nav.calls.size() - 1), "命令层还要走：照旧每 tick 交目的地，目的地挪了寻路器照常重找");
        assertFalse(moveTo.moving(s.tick), "寻路器按到了站着：不持腿 / 视角（MOVING_TO 为假），不进推进契约");
        nav.spent = false;
        Snapshot next = snap(CommandMode.MOVE_TO, DEST, false, false);
        next.tick = s.tick + 1;
        tick(moveTo, next);
        assertTrue(moveTo.moving(next.tick), "有路要走 / 在搜（等这一 tick 出路）：照常持腿");
        nav.spent = true;
        nav.stuck = true;
        Snapshot stuck = snap(CommandMode.MOVE_TO, DEST, false, false);
        stuck.tick = s.tick + 5;
        tick(moveTo, stuck);
        assertTrue(moveTo.moving(stuck.tick), "脱困那一 tick 照算动腿");
    }

    @Test
    void standingAtTheStationWritesTheWanderPause() {
        for (CommandMode m : new CommandMode[]{CommandMode.WANDER, CommandMode.HOLD}) {
            nav.calls.clear();
            assertEquals(List.of("wander"), feasible(snap(m, DEST, false, false)), m.name());
            tick(wander, snap(m, DEST, false, false));
            assertEquals("pause WANDER wander", nav.calls.get(nav.calls.size() - 1));
            assertFalse(nav.calls.contains("shield"), "闲着时手归闲置举盾，命令层不收盾（ac_idle_shield 闪盾）");
        }
    }

    @Test
    void regroupPausesThenTravels() {
        Snapshot paused = snap(CommandMode.REGROUP, DEST, false, true);
        assertEquals(List.of("regroup", "stand"), feasible(paused), "停顿：执行命令下归队接活，闲置下站住接活");
        tick(regroup, paused);
        assertEquals("pause LOOK pause", nav.calls.get(nav.calls.size() - 1));
        nav.calls.clear();
        tick(stand, paused);
        assertEquals("pause LOOK pause", nav.calls.get(nav.calls.size() - 1));
        nav.calls.clear();
        tick(regroup, snap(CommandMode.REGROUP, DEST, false, false));
        assertEquals("travel " + DEST + " true", nav.calls.get(nav.calls.size() - 1));
    }

    @Test
    void noAnchorOrAttackHasNoCandidate() {
        assertEquals(List.of(), feasible(snap(CommandMode.FOLLOW, null, false, false)));
        assertEquals(List.of(), feasible(snap(CommandMode.ATTACK, DEST, false, false)));
    }

    @Test
    void hearingACalloutStopsTheLegsAndFacesTheAttacker() {
        nav.callout = new Vec3(5, 64, 5);
        Snapshot s = snap(CommandMode.FOLLOW, DEST, false, true);
        tick(follow, s);
        assertEquals(List.of("shield", "footprints", "face " + new Vec3(5, 65.5, 5)), nav.calls);
        assertFalse(s.idle.on, "听令时不闲着（Pause.of）");
    }

    /** first_principles_1104 C9：应远处的呼救不站住，跑向喊话那一刻攻击者的位置，不管本技能的命令（驻扎站位 / 跟随一样） */
    @Test
    void answeringAFarHelpCallRunsTowardTheAttackerInsteadOfStanding() {
        nav.callout = nav.run = new Vec3(70, 64, 5);
        Snapshot s = snap(CommandMode.HOLD, DEST, false, true);
        assertTrue(feasible(s).contains("stand"), "在应呼救：站住技能接活（同听令）");
        assertEquals(Status.RUNNING, tick(stand, s));
        assertEquals(List.of("shield", "footprints", "run " + nav.run), nav.calls, "不转头站住，跑过去");
        nav.calls.clear();
        assertEquals(Status.RUNNING, tick(follow, snap(CommandMode.FOLLOW, DEST, false, true)));
        assertEquals("run " + nav.run, nav.calls.get(nav.calls.size() - 1), "跟随的兵同样先跑去呼救的位置");
        nav.calls.clear();
        nav.run = null;
        tick(stand, snap(CommandMode.HOLD, DEST, false, true));
        assertEquals("face " + new Vec3(70, 65.5, 5), nav.calls.get(nav.calls.size() - 1), "跑到了（runTo 为 null）：站住转头看");
    }

    @Test
    void portalComesBeforeTravelAndWaitsInsideTheFrame() {
        nav.gate = GATE;
        assertEquals(List.of("portalFollow", "follow"), feasible(snap(CommandMode.FOLLOW, DEST, false, false)), "兜底层更低的过门先接活");
        tick(portal, snap(CommandMode.FOLLOW, DEST, false, false));
        assertEquals("enter " + GATE, nav.calls.get(nav.calls.size() - 1));
        nav.calls.clear();
        nav.inside = true;
        Snapshot waiting = snap(CommandMode.FOLLOW, DEST, false, false);
        tick(portal, waiting);
        assertEquals("pause NONE portal", nav.calls.get(nav.calls.size() - 1));
        assertTrue(stand.feasible(ctx(waiting)), "闲置下站在门里由站住接");
        assertFalse(nav.calls.stream().anyMatch(c -> c.startsWith("enter") || c.startsWith("travel")));
        assertFalse(feasible(snap(CommandMode.ATTACK, DEST, false, false)).contains("portalFollow"), "交战时不过门");
    }

    @Test
    void travelUnsticksInsideItsBodyAlsoWhenDefendingOnly() {
        nav.stuck = true;
        tick(follow, snap(CommandMode.FOLLOW, DEST, false, false));
        assertEquals(List.of("shield", "footprints", "unstick " + DEST), nav.calls, "脱困在赶路体内，卡住的这一 tick 不赶路");
        nav.calls.clear();
        Snapshot s = snap(CommandMode.FOLLOW, DEST, false, false);
        s.targetFacts = new TargetFacts(-1, TargetSource.NONE, true, true, "leash");
        tick(follow, s);
        assertTrue(nav.calls.contains("unstick " + DEST), "裁决 8：牵引区外只还手归队卡住照常脱困");
        nav.calls.clear();
        tick(wander, snap(CommandMode.WANDER, DEST, false, false));
        assertFalse(nav.calls.stream().anyMatch(c -> c.startsWith("unstick")), "站着闲着的不脱困（不是赶路）");
    }

    @Test
    void endRingWalksTheExistingEntryBeforeAnyBuildJobAndHandsBackAtTheRim() {
        nav.site = true;
        nav.entry = new Vec3(3, 21, 0);
        Snapshot s = snap(CommandMode.FOLLOW, DEST, false, false);
        assertTrue(ring.feasible(ctx(s)), "pit entry is walking work even while the original height guard supplies no job");
        assertEquals(Status.RUNNING, tick(ring, s));
        assertEquals(List.of("shield", "entry walk " + nav.entry), nav.calls);
        nav.calls.clear(); nav.job = CELL;
        tick(ring, s);
        assertEquals(List.of("shield", "entry walk " + nav.entry), nav.calls, "entry must never be treated as buildTo, even if another job is present");
        nav.calls.clear(); nav.entry = null;
        assertEquals(Status.RUNNING, tick(ring, s));
        assertEquals(List.of("shield", "build " + CELL), nav.calls, "only the original job becomes buildable after real arrival removes entry");
        nav.entry = new Vec3(3, 21, 0);
        s.targetFacts = new TargetFacts(-1, TargetSource.NONE, true, true, "follow");
        assertFalse(ring.feasible(ctx(s)), "defend-only cannot acquire the ring entry");
    }

    @Test
    void endRingEntryDoesNotTakeAStationaryOrDelayedCommandsLegs() {
        nav.site = true;
        nav.entry = new Vec3(3, 21, 0);
        assertFalse(ring.feasible(ctx(snap(CommandMode.HOLD, DEST, false, false))));
        assertFalse(ring.feasible(ctx(snap(CommandMode.FOLLOW, DEST, true, false))));
        assertFalse(ring.feasible(ctx(snap(CommandMode.FOLLOW, DEST, false, true))));
        assertTrue(nav.calls.isEmpty());
    }

    @Test
    void endRingBuildsThenBansAStalledCell() {
        nav.site = true;
        nav.job = CELL;
        nav.stall = 3;
        Snapshot s = snap(CommandMode.FOLLOW, DEST, false, false);
        assertEquals(List.of("endRing", "follow"), feasible(s));
        assertEquals(Status.RUNNING, tick(ring, s));
        assertEquals(List.of("shield", "build " + CELL), nav.calls, "门边平台在公共部分之前（旧 ringStep 在收盾 / 足迹 / 听令之前）");
        for (long t = 101; t <= 103; t++) {
            s.tick = t;
            assertEquals(Status.RUNNING, tick(ring, s));
        }
        nav.calls.clear();
        s.tick = 104;
        assertEquals(Status.FAILURE, tick(ring, s), "同一格搭了 stall tick 没搭上：封掉");
        assertEquals("ban " + CELL, nav.calls.get(0));
        nav.job = null;
        assertFalse(ring.feasible(ctx(s)), "没活不可行");
        Snapshot standing = snap(CommandMode.WANDER, DEST, false, false);
        nav.job = CELL;
        assertTrue(ring.feasible(ctx(standing)), "站在门边不走（闲置）也补环格");
        Snapshot defending = snap(CommandMode.FOLLOW, DEST, false, false);
        defending.targetFacts = new TargetFacts(-1, TargetSource.NONE, true, true, "follow");
        assertFalse(ring.feasible(ctx(defending)), "只自卫时不搭环台");
    }

    /** 腿的正式持有者（legacy_migration「AI 助手定（工程）」）：动过腿才持有；故意等记进度；搭桥中段报承诺；过渡 tick 续做到腿被拿走 */
    @Test
    void travellingHoldsTheLegsReportsDeliberateWaitsAndContinuesThroughTheTransitionTick() {
        Snapshot s = snap(CommandMode.FOLLOW, DEST, false, false);
        assertFalse(follow.moving(s.tick));
        nav.waiting = true;
        tick(follow, s);
        assertTrue(follow.moving(s.tick) && follow.moving(s.tick + 1) && !follow.moving(s.tick + 2), "这一 tick 或上一 tick 动过腿");
        assertEquals(1, follow.progress(), "寻路器故意等：登记为推进（progress STEP）");
        assertFalse(regroup.moving(s.tick), "只认真在走的那一个");
        nav.bridging = true;
        assertTrue(follow.commitment(ctx(s)) >= 0, "搭桥中段：承诺读习惯 commit.bridge（无习惯为 0）");
        assertEquals(0, regroup.commitment(ctx(s)), "没在走的不报承诺");
        nav.bridging = false;
        Snapshot heal = snap(CommandMode.FOLLOW, DEST, false, false);
        heal.tick = s.tick + 1;
        heal.need = Need.HEAL;
        assertEquals(Continuation.MAINTAIN, follow.continues(ctx(heal)), "裁决 2：切到回血、新动作还没占腿的过渡 tick 继续走");
        heal.need = Need.FIGHT;
        assertEquals(Continuation.NONE, follow.continues(ctx(heal)), "切到打不续做（接近归打法）");
        heal.need = Need.AVOID;
        SkillRun r = follow.start(ctx(heal));
        follow.denied(r, Intent.of(r).put(Channel.MOVE_PLANAR, new Move(1, 0)));
        assertEquals(Continuation.NONE, follow.continues(ctx(heal)), "仲裁把腿给了别人：不再续做");
        follow.forceEnd(heal);
        assertFalse(follow.moving(heal.tick), "推进契约硬结束放下腿");
    }

    private static Snapshot defending(float cooldown, boolean crosshair) {
        Snapshot s = snap(CommandMode.REGROUP, DEST, false, false);
        s.targetFacts = new TargetFacts(ENEMY, TargetSource.ATTACKER, true, true, "follow");
        Snapshot.EnemyView t = new Snapshot.EnemyView();
        t.id = ENEMY;
        t.visible = true;
        t.inReach = true;
        t.crosshair = crosshair;
        t.eye = new Vec3(11, 65.6, 4);
        s.targets.add(t);
        s.self.attackProgress = cooldown;
        return s;
    }

    @Test
    void defendOnlyRegroupKeepsWalkingAndStrikesTheAttackerInReach() {
        nav.callout = new Vec3(5, 64, 5);
        tick(regroup, defending(1f, true));
        assertEquals("travel " + DEST + " true", nav.calls.get(nav.calls.size() - 1), "只自卫不听令，照走");
        assertTrue(out.stream().anyMatch(i -> i.has(Channel.MOUSE_L)), "冷却到了、准星在它身上：出手");
        Intent look = out.stream().filter(i -> i.has(Channel.LOOK)).findFirst().orElseThrow();
        assertEquals(new Aim(new Vec3(11, 65.6, 4)), look.get(Channel.LOOK));
        assertEquals(CommandCommon.DEFEND_GLANCE_SUB, look.subPriority(), "在触及内：看目标压过赶路看路（AC-FIX-R3-7）");
        out.clear();
        tick(regroup, defending(0.3f, true));
        assertFalse(out.stream().anyMatch(i -> i.has(Channel.MOUSE_L)), "冷却没到不点");
        out.clear();
        Regroup fresh = new Regroup(new CommandCommon(new ScriptNav()));
        SkillContext c = ctx(defending(0.3f, true));
        fresh.tick(fresh.start(c), c, out::add);
        assertEquals(CommandCommon.DEFEND_GLANCE_SUB, out.stream().filter(i -> i.has(Channel.LOOK)).findFirst().orElseThrow().subPriority(),
                "冷却没到也先转向它（AC-FIX-R3-7：1 档 180° 转身约 13 tick，持续到打中或出触及；改前 AC-FIX-L1 冷却没到让给看路）");
        out.clear();
        tick(regroup, defending(1f, false));
        assertFalse(out.stream().anyMatch(i -> i.has(Channel.MOUSE_L)), "准星不在它身上不点");
    }

    /** v3_contracts §7 第 4 条：归队的停顿中（闲置下由站住接）也对只自卫放行的贴身攻击者组合攻击原子还手，腿照旧站着 */
    @Test
    void thePauseHitsBackWhileStanding() {
        for (CommandSkill k : List.of(regroup, stand)) {
            nav.calls.clear();
            out.clear();
            Snapshot s = defending(1f, true);
            s.command = new CommandParams(CommandMode.REGROUP, DEST, 2.5, "encircle", false, true);
            s.idle.on = s.idle.lookOnly = true;
            assertTrue(k.feasible(ctx(s)), k.id());
            tick(k, s);
            assertEquals("pause LOOK pause", nav.calls.get(nav.calls.size() - 1), k.id() + ": 停顿照停");
            assertTrue(out.stream().anyMatch(i -> i.has(Channel.MOUSE_L)), k.id() + ": 贴身攻击者：还手");
        }
    }

    @Test
    void defendOnlyIgnoresTargetsOutOfReachOrNotTheTargetLayers() {
        Snapshot s = defending(1f, true);
        s.target().inReach = false;
        tick(regroup, s);
        assertTrue(out.isEmpty(), "够不着：只走不打");
        Snapshot other = defending(1f, true);
        other.targetFacts = new TargetFacts(ENEMY + 1, TargetSource.ATTACKER, true, true, "follow");
        tick(regroup, other);
        assertTrue(out.isEmpty(), "不是目标层给的目标");
    }

    /** Pause.of：停顿的唯一判据（Idle 读、漫步 / 站住接活读同一份），顺序同旧 follow() */
    @Test
    void pauseOfFollowsTheOldFollowBranchOrder() {
        assertEquals(Pause.NONE, Pause.of(new CommandParams(CommandMode.FOLLOW, DEST, 2.5, "free", false, false), false, false), "赶路");
        assertEquals(Pause.LOOK, Pause.of(new CommandParams(CommandMode.FOLLOW, DEST, 2.5, "free", true, false), false, false), "起步");
        assertEquals(Pause.WANDER, Pause.of(new CommandParams(CommandMode.HOLD, DEST, 2.5, "free", false, false), false, false), "站定");
        assertEquals(Pause.NONE, Pause.of(new CommandParams(CommandMode.WANDER, DEST, 2.5, "free", false, true), false, false), "听令");
        assertEquals(Pause.LOOK, Pause.of(new CommandParams(CommandMode.REGROUP, DEST, 2.5, "free", false, true), false, false), "归队停顿");
        assertEquals(Pause.NONE, Pause.of(new CommandParams(CommandMode.WANDER, DEST, 2.5, "free", false, false), true, false), "过门");
        assertEquals(Pause.NONE, Pause.of(new CommandParams(CommandMode.WANDER, DEST, 2.5, "free", false, false), false, true), "在搭环格");
        assertEquals(Pause.NONE, Pause.of(new CommandParams(CommandMode.WANDER, null, 2.5, "free", false, false), false, false), "没有锚点");
    }
}
