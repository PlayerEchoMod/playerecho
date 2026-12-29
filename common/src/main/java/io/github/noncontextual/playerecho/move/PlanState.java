package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.control.route.MeansFamily;
import io.github.noncontextual.playerecho.brain.control.nav.FailMemory;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import io.github.noncontextual.playerecho.brain.control.nav.NavProf;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.PathFollow;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import io.github.noncontextual.playerecho.brain.control.route.MoveIntent;
import io.github.noncontextual.playerecho.brain.control.route.MoveIntentShadow;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import net.minecraft.world.phys.Vec3;
import io.github.noncontextual.playerecho.brain.core.Prof;

/**
 * 规划状态（PLAN，arch_split_0806 §2.2 / §2.4 第 3 步）：当前路径、在跑的主搜索、目标与"找不到路原地等"。改路径只有两个入口：
 * adopt（采用一条新路）与 invalidate（作废 / 要求重找 / 进入原地等）。原来各调用点写的字段集合不同，差异按 Source / Reason 原样保留
 * （逐字段对表见 arch_split_0806 附录 A）。起新搜索、搜索回退链、直线模式判定仍由 Navigator 的规划代码直接写；其余组件只读
 */
public final class PlanState {
    /** 当前注册表的调参（reload 后跟着换，AG1128 R6） */
    private static NavParams P() {
        return NullTuning.get().nav;
    }

    public final PathFollow follow = new PathFollow();
    /** 寻路失败记忆（first_principles_1104 S3-1 B0）：失败边 + 同一（位置, 目标）失败计数；失败边经 failEdge 记 */
    public final FailMemory fails = new FailMemory();
    public PathSearch search;
    /** 当前路径所朝的目标格；asked = 发起那次搜索时要去的目标（找不到路时会改朝精确目标格，比较"目标挪没挪"要用原来的） */
    public PathSearch.Goal goal, asked;
    private PathSearch.Goal constructionGoal;
    Source adoptedSource;
    public boolean direct, replan;
    /** 诊断：最近一次要求重找的原因（Navigator.trig 的 10 + 原因） */
    public int replanWhy;
    public int lastSearch = Integer.MIN_VALUE / 2, giveUpUntil = Integer.MIN_VALUE, noDirectUntil = Integer.MIN_VALUE;
    /** backoff_audit_1207 §6.3 H1：这次等待从哪一 tick 起、前提签名（0 = 还没记前提） */
    int holdAt;
    long holdPremise;
    /** 当前搜索 / 当前路径允许的下落上限：0 = 只走 ≤ maxFall 的路；> 0 = 困住时的跳下搜索（会摔掉血） */
    public int searchFall, pathFall;
    public boolean searchEmergency, pathEmergency;
    /** 这一轮第一阶段已经放宽过搜索范围（默认范围里穷尽时放宽到 3 倍外扩再找一次绕远的路，块不够搭时常用得上） */
    public boolean searchWide;
    public boolean mixedFirst;
    /** 找不到路原地等时站的位置（离开 > 2 格就不等了） */
    public Vec3 waitPos;
    /** 困住的起点 tick 与位置（跳下规则的"困住 ≥ stuckTicks"） */
    public int stuckSince = Integer.MIN_VALUE;
    public Vec3 stuckPos;
    /** 这一趟往高处去找到过完整垫柱路时的目标（目标换层或挪出 CLIMB_GOAL_SLACK 就作废） */
    public PathSearch.Goal climbEditFor;

    /**
     * 找不到路 / 挖不动后原地等（giveUpUntil 之前不重找）：寻路器自己在等，不是持腿的技能卡住（11-07 回归修复 C2：打法的推进契约按 STEP 记，
     * 改前旧近战段没有推进契约、每 tick 照调 move，等到跳下规则的紧急信号就当场跳）
     */
    private int holdTicks(int now, int legacy) {
        holdPremise = 0;
        holdAt = now;
        return legacy;
    }

    /** 等待期内每 tick：目的地挪出 GOAL_SLACK、或前提签名变了，立刻结束等待 */
    void releaseHolds(GroundIntent move, net.minecraft.server.level.ServerPlayer p, Vec3 goal, io.github.noncontextual.playerecho.brain.core.AtomFailMemory fails, int now) {
        releaseMoveHoldIfGoalChanged(move, goal, now);
        if (premiseHold(p, goal, fails, now)) move.release();
    }

    /** backoff_audit_1207 §6.3 H1、§6.6：脚格（高度取最近一次着地时的 y）、目的地格、手里方块数、（保留位）、目的地所在区段的方块变化计数 */
    static long navPremise(long feet, long goal, int blocks, int nearFeet, int nearGoal) {
        long s = io.github.noncontextual.playerecho.brain.core.AtomFailMemory.sig(feet, goal, blocks, nearFeet, nearGoal);
        return s == 0 ? 1 : s;
    }

    /** 等待期内每 tick：第一次见到这次等待就按前提记失败（NAV，目的地格）、把等待改成同前提下的 Δt*；之后前提变了立刻结束。返回 true = 刚因前提变化结束 */
    boolean premiseHold(net.minecraft.server.level.ServerPlayer p, Vec3 dest, io.github.noncontextual.playerecho.brain.core.AtomFailMemory fails, int now) {
        if (now >= giveUpUntil || fails == null || dest == null) return false;
        net.minecraft.core.BlockPos at = p.blockPosition(), to = net.minecraft.core.BlockPos.containing(dest);
        var w = p.level();
        // backoff_audit_1207 §6.6；SUITE1207 回归修复 B2
        if (p.onGround() || groundY == Integer.MIN_VALUE) groundY = at.getY();
        long[] parts = {net.minecraft.core.BlockPos.asLong(at.getX(), groundY, at.getZ()), to.asLong(),
                io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(p), 0,
                io.github.noncontextual.playerecho.brain.mech.McBlockGrid.sectionVersion(w, to.getX(), to.getY(), to.getZ())};
        boolean fresh = holdPremise == 0;
        long[] was = holdParts;
        boolean released = premiseHold(navPremise(parts[0], parts[1], (int) parts[2], (int) parts[3], (int) parts[4]), to.asLong(), fails, now);
        if (fresh) holdParts = parts;
        if (released && io.github.noncontextual.playerecho.input.InputSession.debug && was != null) {
            StringBuilder why = new StringBuilder();
            String[] names = {"feet", "goal", "blocks", "nearFeet", "nearGoal"};
            for (int i = 0; i < parts.length; i++) if (parts[i] != was[i]) why.append(' ').append(names[i]).append(' ').append(was[i]).append("->").append(parts[i]);
            io.github.noncontextual.playerecho.brain.core.ModLog.LOG.info("[nav] {} no-path premise changed:{}", p.getName().getString(), why);
        }
        return released;
    }

    /** 垫柱失败待记的 tick（Navigator.banPillar 拿不到世界，下一次起搜时按那一格区段的方块变化计数补记；MIN_VALUE = 没有） */
    int pillarPending = Integer.MIN_VALUE;

    /**
     * 垫柱失败的那一格此刻还封着（backoff_audit_1207 §6.7 a19）：前提 = 那一格所在 16³ 区段的方块变化计数（起跳空间被挖开 / 填上就变），
     * StepFailures.PILLAR_BAN 作半衰期。没注入失败记忆时按旧口径封 PILLAR_BAN
     */
    boolean pillarBanned(io.github.noncontextual.playerecho.brain.core.AtomFailMemory fails, net.minecraft.server.level.ServerLevel w, net.minecraft.core.BlockPos at, int now) {
        if (at == null) return false;
        if (fails == null) return pillarPending != Integer.MIN_VALUE && now < pillarPending + StepFailures.PILLAR_BAN;
        var kind = io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.PILLAR;
        long premise = io.github.noncontextual.playerecho.brain.mech.McBlockGrid.sectionVersion(w, at.getX(), at.getY(), at.getZ());
        if (pillarPending != Integer.MIN_VALUE) {
            fails.record(kind, at.asLong(), premise, pillarPending, StepFailures.PILLAR_BAN);
            pillarPending = Integer.MIN_VALUE;
        }
        return !fails.worth(kind, at.asLong(), premise, now, io.github.noncontextual.playerecho.brain.core.AtomFailMemory.RETRY_COST);
    }

    /** 没注入失败记忆时 N4 只走路试探的下一次 tick（旧口径） */
    private int climbRetryAt;

    /**
     * N4 等名额时能不能试一次只走路的路（backoff_audit_1207 §6.7 a22）：键 = 目的地格，前提 = 首领格（首领挪了立刻试）；名额放出来由 ClimbSlots.request 每 tick 现问，不进前提
     */
    boolean climbProbe(io.github.noncontextual.playerecho.brain.core.AtomFailMemory fails, net.minecraft.core.BlockPos leader, Vec3 dest, int now) {
        if (fails == null) return now >= climbRetryAt;
        return fails.worth(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.CLIMB, net.minecraft.core.BlockPos.containing(dest).asLong(),
                leader == null ? 0 : leader.asLong(), now, io.github.noncontextual.playerecho.brain.core.AtomFailMemory.RETRY_COST);
    }

    /** 试过了：没找到就按前提记一次失败（half = pursue.climbRetry），返回 found */
    boolean climbTried(io.github.noncontextual.playerecho.brain.core.AtomFailMemory fails, net.minecraft.core.BlockPos leader, Vec3 dest, int now, int half, boolean found) {
        if (found) return true;
        if (fails == null) climbRetryAt = now + half;
        else fails.record(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.CLIMB, net.minecraft.core.BlockPos.containing(dest).asLong(),
                leader == null ? 0 : leader.asLong(), now, half);
        return false;
    }

    /** 刚开始等名额：马上试一次 */
    void climbReset(io.github.noncontextual.playerecho.brain.core.AtomFailMemory fails, Vec3 dest, int now) {
        climbRetryAt = now;
        if (fails != null) fails.forget(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.CLIMB, net.minecraft.core.BlockPos.containing(dest).asLong());
    }

    /** 诊断：这次等待记前提时的各字段（feet, goal, blocks, nearFeet, nearGoal） */
    private long[] holdParts;
    /** 前提里的脚格高度：最近一次着地时的 y */
    private int groundY = Integer.MIN_VALUE;

    boolean premiseHold(long premise, long key, io.github.noncontextual.playerecho.brain.core.AtomFailMemory fails, int now) {
        if (now >= giveUpUntil) return false;
        if (holdPremise == 0) {
            var nav = io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.NAV;
            fails.record(nav, key, premise, holdAt);
            int until = holdAt + io.github.noncontextual.playerecho.brain.core.AtomFailMemory.retryIn(fails.strikes(nav, key),
                    io.github.noncontextual.playerecho.brain.control.route.Primitives.RETRY_HALF_NAV, io.github.noncontextual.playerecho.brain.core.AtomFailMemory.cost(1));
            if (ground != null && ground.holdUntil == giveUpUntil) ground.holdUntil = until;
            giveUpUntil = until;
            holdPremise = premise;
            return false;
        }
        if (premise == holdPremise) return false;
        giveUpUntil = Integer.MIN_VALUE;
        holdPremise = 0;
        return true;
    }

    public boolean waitingNoPath(int now) {
        return now < giveUpUntil;
    }

    boolean waitingOnMoveHold(GroundIntent move, int now) {
        return waitingNoPath(now) && giveUpUntil == move.holdUntil;
    }

    /** M0：目的地挪出 GOAL_SLACK 后，旧目的地的无路等待立即释放。 */
    void releaseMoveHoldIfGoalChanged(GroundIntent move, Vec3 goal, int now) {
        if (waitingOnMoveHold(move, now) && !move.holding(goal, now)) giveUpUntil = Integer.MIN_VALUE;
    }

    /**
     * 台上的半截路（B1，research/idle_ring_1107 §2.1）：目标在下方超过 maxFall，采纳的是没到终点的部分路，且终点仍比目标高出 maxFall 以上——
     * 没把高差缩进正常下落，不是"安全的路"。采纳它时"想下去"不作废、困住照计时（NAVIGATION §3.3 / §3.4 c）
     */
    public static boolean ledgePartial(boolean complete, int lastY, int startY, int goalY, int maxFall) {
        return !complete && goalY < startY - maxFall && lastY > goalY + maxFall;
    }

    /**
     * 采纳台上的半截路之后（adopt 已把困住计时清掉）：接着算采纳前的计时——困住按"下不去"算，不按"没在走"算；
     * 从没计过、或已经下到比计时起点低 1 格以上才从现在起算（跳下规则 §3.4 c 的 200 tick）
     */
    public void holdStuck(int now, Vec3 at, int since, Vec3 from) {
        if (since == Integer.MIN_VALUE || from == null || at.y < from.y - 1) {
            stuckSince = now;
            stuckPos = at;
        } else {
            stuckSince = since;
            stuckPos = from;
        }
    }

    /** 路径里有没有改地形（挖 / 搭 / 垫）的步 */
    static boolean hasEdits(Path path) {
        for (Path.Step st : path.steps()) if (st.edits() != null && st.edits().length > 0) return true;
        return false;
    }

    /** 记一条失败边 here → next（到 until 之前规划不用）：缺一端或同一格不记（stepFailed、执行器 MINE 的"刚失败过"） */
    void failEdge(Path.Step here, Path.Step next, int until) {
        if (here != null && next != null && (here.x() != next.x() || here.y() != next.y() || here.z() != next.z()))
            fails.failEdge(Moves.pack(here.x(), here.y(), here.z()), Moves.pack(next.x(), next.y(), next.z()), next.kind(), until);
    }

    /** 采用新路径的来源（附录 A.1 的列）：每个来源写的字段集合照原调用点 */
    public enum Source {
        /** resolve 接受搜索结果：不动 asked / direct / replan / waitPos / giveUpUntil；pathFall / pathEmergency 取本次搜索的 */
        RESOLVE,
        /** 同 RESOLVE，另记 climbEditFor = goal（带改地形、完整、往上去的路） */
        RESOLVE_CLIMB,
        /** 借共享路（sharedRoute）：规划字段全套复位，lastSearch = now */
        SHARED,
        /** 飞行中借走廊（tryInFlightCorridor）：同 SHARED 但保留进度（lastSearch / stuckSince / waitPos / giveUpUntil 不动），停掉在跑的搜索 */
        SHARED_IN_FLIGHT,
        /** 接上首领足迹（trailStep）：同 SHARED 但不动 lastSearch / giveUpUntil */
        TRAIL,
        /** 足迹路往后拼（extendTrail）：只换路 */
        TRAIL_EXTEND,
        /** 爬回去的柱子路（ColumnClimb，docs/design/climb_back.md）：同 SHARED 但不动 lastSearch，另清原地等 */
        COLUMN,
        /** 排队超额侧路（sideRoute）：停掉主搜索；不动 climbEditFor / searchWide / mixedFirst / stuckSince / waitPos / giveUpUntil / lastSearch / replanWhy */
        SIDE
    }

    /** 作废 / 要求重找 / 进入原地等的原因（附录 A.2 的行）：每个原因写的字段集合照原调用点 */
    public enum Reason {
        /** disengage：丢掉路径、搜索、目标与原地等，replan = false（不是要求重找，是从头规划）；stuckSince 不清 */
        DISENGAGE,
        /** retryFollow：DISENGAGE 之后再清困住计时 */
        RETRY,
        /** 原地等时挨打（紧急信号）：马上重找，不清路 */
        EMERGENCY,
        /** 原地等期间离开了等候位置 */
        LEFT_WAIT,
        /** 这一 tick 不许改地形：带改地形的搜索作废（条件由调用方判） */
        EDIT_SEARCH,
        /** 这一 tick 不许改地形：带改地形的路作废 */
        EDIT_PATH,
        /** 直线能走：丢掉路与搜索，不要求重找 */
        DIRECT,
        /** 跟随看门狗要求重找（why = PathFollow.Drive.why） */
        WATCHDOG,
        /** 足迹路走到头、往后拼不上 */
        TRAIL_END,
        /** 部分路走完 */
        DONE_PARTIAL,
        /** 路走完又被带出目标半径 */
        DONE_DRIFT,
        /** 在目标半径内但直线走不近 */
        DONE_STALL,
        /** MINE 这一格挖不动：清路、原地等 giveUpTicks，不要求重找 */
        CANNOT_MINE,
        /** 挖掘原子失败 */
        DIG_FAILED,
        /** 这一格刚放失败过，禁垫重找 */
        PILLAR_BANNED,
        /** 跳坑到了起跳点疾跑还没起来（跳不远）：记失败边、重找（TODO 4zbh G3） */
        LEAP_NO_SPRINT,
        /** 跳坑起跳连着 LedgeGuard.LEAP_WAIT tick 没过落点核对（偏开实测偏差也要落在有支撑处）：记失败边、重找（ledge_guard §3） */
        LEAP_UNSAFE,
        /** 一次垫柱失败 */
        PILLAR_FAILED,
        /** 放块原子判定失败 */
        PLACE_GAVE_UP,
        /** 放块原子前提报"刚失败过" */
        PLACE_RECENT,
        /** 修路换了施工 */
        ROAD,
        /** 卡住脱困接管 */
        UNSTICK,
        /** 出传送门接管 */
        PORTAL,
        /** 搜索回退链走完、没路：原地等 */
        NO_PATH,
        /** 交给命令层"到不了"：原地等（不清路） */
        GIVE_UP,
        /** 单项地形权限改变，旧搜索和路径重新规划。 */
        TERRAIN_PERMISSIONS,
        /** 新领固定施工格，旧精确路径不能代替它；保留预算与停滞时钟。 */
        FIXED_GOAL,
        /** D1（nav_batch3 §3）：要挖的格是队友刚垫 / 搭的块（或自己还在跑的路垫的）：清路、马上重找（规划按不挖名单绕开）；算路坏了，N3 / R1 不接回 */
        ALLY_BLOCK,
        /** replay_fix_1121 A1：在别人占着的挖掘面后排队超过耐心（M7 DIG_FACE）：清路、马上重找（等待计入挖这一面的代价） */
        DIG_FACE,
        /** 出水接管（water_exit.md）：丢掉路、搜索、原地等，上岸以后从头规划 */
        WATER_EXIT
    }

    /**
     * 采用一条新路（唯一的 follow.set 入口）。goal / asked 按来源取用：RESOLVE 只用 goal；TRAIL_EXTEND 都不用。
     * 非规划的副作用（释放垫柱认领、想下去、足迹 / 排队 / 共享路计数）由调用方在调用前后做
     */
    public void adopt(Path path, Source src, PathSearch.Goal goal, PathSearch.Goal asked, int now) {
        PathSearch was = search;
        boolean had = follow.path() != null;
        take(path, src, goal, asked, now);
        adoptedSource = src;
        if (MoveIntentShadow.ON && intentP != null) intentAdopt(path, src, goal, had);
        if (ground != null) ground.commit(path, src == Source.TRAIL_EXTEND ? null : goal, now);
        if (Navigator.trace.enabled() && traceP != null && was != null && search == null && was.status() == PathSearch.Status.RUNNING)
            Navigator.trace.event(traceP, tickNow, "X " + src + " " + was.expanded());
        // P4-0b：借走廊 / 侧路换下了在跑的主搜索
        if (Prof.profile && was != null && search == null) NavProf.drop(was, src == Source.SIDE ? "side" : "sharedInFlight");
    }

    /** 采纳一条不经主搜索得到的路，并把规划参数复位成“刚搜完 asked” */
    void adoptFresh(Path path, Source src, PathSearch.Goal goal, PathSearch.Goal asked, int now) {
        searchFall = 0;
        searchEmergency = false;
        adopt(path, src, goal, null, now);
        this.asked = asked;
        replan = false;
        replanWhy = 0;
        searchWide = false;
        lastSearch = now;
    }

    private void take(Path path, Source src, PathSearch.Goal goal, PathSearch.Goal asked, int now) {
        switch (src) {
            case RESOLVE, RESOLVE_CLIMB -> {
                if (src == Source.RESOLVE_CLIMB) climbEditFor = goal;
                follow.set(path);
                this.goal = goal;
                pathFall = searchFall;
                pathEmergency = searchEmergency;
                stuckSince = Integer.MIN_VALUE;
            }
            case SHARED, SHARED_IN_FLIGHT, TRAIL, COLUMN -> {
                if (src == Source.SHARED_IN_FLIGHT) search = null;
                climbEditFor = null;
                follow.set(path);
                this.goal = goal;
                this.asked = asked;
                direct = replan = false;
                if (src == Source.SHARED) lastSearch = now;
                searchWide = false;
                mixedFirst = false;
                searchFall = pathFall = 0;
                searchEmergency = pathEmergency = false;
                if (src != Source.SHARED_IN_FLIGHT) {
                    stuckSince = Integer.MIN_VALUE;
                    waitPos = null;
                }
                if (src == Source.SHARED || src == Source.COLUMN) giveUpUntil = Integer.MIN_VALUE;
                replanWhy = 0;
            }
            case TRAIL_EXTEND -> follow.set(path);
            case SIDE -> {
                follow.set(path);
                this.goal = goal;
                this.asked = asked;
                search = null;
                direct = replan = false;
                searchFall = pathFall = 0;
                searchEmergency = pathEmergency = false;
            }
        }
    }

    /** 只供固定施工输入：同一格不因临时投影或等待调度而重复作废。 */
    public boolean fixedGoal(PathSearch.Goal next, int now) {
        if (next.equals(constructionGoal)) return false;
        constructionGoal = next;
        PathSearch.Goal previous = asked != null ? asked : goal;
        if (next.equals(previous)) return false;
        boolean replacing = search != null || follow.path() != null || direct;
        if (replacing) invalidate(Reason.FIXED_GOAL, now, null, next);
        else goal = asked = next;
        return replacing;
    }

    /** 固定施工格不能经普通目标迟滞接回另一格的缓存路。 */
    public boolean reuseMatchesConstruction(PathSearch.Goal cached, PathSearch.Goal want) {
        return constructionGoal == null || constructionGoal.equals(cached) && constructionGoal.equals(want);
    }

    public void leaveConstruction() {
        constructionGoal = null;
    }

    /** 不看 now 的原因（DISENGAGE、RETRY） */
    public void invalidate(Reason reason) {
        write(reason, 0, 0, null, null);
    }

    public void invalidate(Reason reason, int now) {
        write(reason, now, 0, null, null);
    }

    void takeOverForWaterExit(int now) {
        invalidate(Reason.WATER_EXIT, now);
    }

    /** WATCHDOG：why = 看门狗给的原因 */
    public void invalidate(Reason reason, int now, int why) {
        write(reason, now, why, null, null);
    }

    /** at = 原地等的位置；goal 供 NO_PATH / FIXED_GOAL 登记目标（GIVE_UP 不用）。 */
    public void invalidate(Reason reason, int now, Vec3 at, PathSearch.Goal goal) {
        write(reason, now, 0, at, goal);
    }

    /** O11 M0 接管（-Dplayerecho.moveIntentLive）：每次采纳 = M0 的当前计划 */
    GroundIntent ground;

    /** O11 M0 影子（debug 类别 m0）：开着时 Navigator.moveTo 每 tick 写 */
    net.minecraft.server.level.ServerPlayer intentP;

    /** M0 影子：采纳一条路 = 选定一个地面手段；非 RESOLVE 的来源各自是发起者（RESOLVE 的发起在起搜索那一处已记） */
    private void intentAdopt(Path path, Source src, PathSearch.Goal goal, boolean had) {
        MoveIntent.Initiator by = switch (src) {
            case SHARED, SHARED_IN_FLIGHT -> MoveIntent.Initiator.SHARED_ROUTING;
            case TRAIL, TRAIL_EXTEND -> MoveIntent.Initiator.TRAIL_FOLLOW;
            case SIDE -> MoveIntent.Initiator.SIDE_ROUTE;
            case COLUMN -> MoveIntent.Initiator.COLUMN_CLIMB;
            default -> MoveIntent.Initiator.NAVIGATOR;
        };
        if (src != Source.RESOLVE && src != Source.RESOLVE_CLIMB)
            ShadowHost.initiated(intentP, by,
                    had ? MoveIntent.Act.SWITCH : MoveIntent.Act.START, "adopt:" + src);
        // 足迹续接是同一段的延长，不另开预测段
        if (path == null || path.size() == 0 || goal == null) return;
        // 整条路的 T 只出自 Primitives（M6 pathTime：走路步、水路步、放 / 垫 / 挖原语）
        double t = Primitives.pathTime(path, 0, Primitives.SWIM, null);
        var ep = RouteInputs.editPlan(path, Primitives.walkTicks(path, 0));
        var fam = ep.bridged() + ep.pillared() > 0 ? MeansFamily.BUILD
                : ep.mined() > 0 ? MeansFamily.DIG
                : SwimControl.swims(path, 0) ? MeansFamily.SWIM : MeansFamily.WALK;
        Path.Step end = path.get(path.size() - 1);
        var via = new io.github.noncontextual.playerecho.brain.core.Vec3(goal.x() + .5, goal.y(), goal.z() + .5);
        // 半截路：路之后按直线走到目标（同 Primitives.walk 口径）
        if (!path.complete()) t += Primitives.walk(new io.github.noncontextual.playerecho.brain.core.Vec3(end.x() + .5, end.y(), end.z() + .5), via, null);
        ShadowHost.chose(intentP, fam, by, t, via, Math.max(1.5, goal.radius() + 1), !path.complete(),
                src + " n=" + path.size() + " b=" + ep.bridged() + " p=" + ep.pillared() + " m=" + ep.mined());
    }

    /** M0 影子：作废 = 某一处决定丢路 / 放弃；执行层的失败事实今天自己触发重选 */
    private void intentDrop(Reason reason, int why) {
        MoveIntent.Initiator by = switch (reason) {
            case WATCHDOG, DONE_PARTIAL, DONE_DRIFT, DONE_STALL, CANNOT_MINE, DIG_FAILED, PILLAR_BANNED, LEAP_NO_SPRINT, LEAP_UNSAFE, PILLAR_FAILED, PLACE_GAVE_UP, PLACE_RECENT ->
                    MoveIntent.Initiator.EXECUTOR;
            case TRAIL_END -> MoveIntent.Initiator.TRAIL_FOLLOW;
            case ROAD, UNSTICK, PORTAL, WATER_EXIT -> MoveIntent.Initiator.TAKEOVER;
            case DISENGAGE, RETRY, FIXED_GOAL -> MoveIntent.Initiator.CALLER;
            default -> MoveIntent.Initiator.NAVIGATOR;
        };
        var act = reason == Reason.NO_PATH || reason == Reason.GIVE_UP || reason == Reason.CANNOT_MINE ? MoveIntent.Act.GIVE_UP
                : MoveIntent.Act.SWITCH;
        ShadowHost.initiated(intentP, by, act, "drop:" + reason + (why != 0 ? ":" + why : ""));
    }

    /** 逐兵追查（NavTrace 开着时 Navigator 每 tick 写）：作废时记一行 */
    net.minecraft.server.level.ServerPlayer traceP;
    /** 本 tick（Navigator.moveTo 每 tick 先写；有的作废入口不带 now） */
    int tickNow;

    /**
     * 最近一次"路本身走不通"的 tick（N3 接回原路只接这之前采纳的路）：跟随看门狗除被挤偏（why 1）以外的原因、垫 / 放 / 挖失败、跳坑起跳没疾跑、
     * 走不近、没路、交给命令层、脱困 / 修路 / 传送门接管。直线能走、不许改地形、换技能这类"路没坏、只是这一 tick 不用"的不算
     */
    int brokenAt = Integer.MIN_VALUE;

    private static boolean breaks(Reason reason, int why) {
        return switch (reason) {
            case WATCHDOG -> why != 1;
            case DONE_STALL, CANNOT_MINE, DIG_FAILED, PILLAR_BANNED, LEAP_NO_SPRINT, LEAP_UNSAFE, PILLAR_FAILED, PLACE_GAVE_UP, PLACE_RECENT, ROAD, UNSTICK, PORTAL, NO_PATH, GIVE_UP, ALLY_BLOCK -> true;
            default -> false;
        };
    }

    private void write(Reason reason, int now, int why, Vec3 at, PathSearch.Goal gl) {
        if (breaks(reason, why)) brokenAt = tickNow;
        PathSearch was = search;
        boolean hadPath = follow.path() != null;
        apply(reason, now, why, at, gl);
        if (MoveIntentShadow.ON && intentP != null
                && (hadPath && follow.path() == null || was != null && search == null || reason == Reason.NO_PATH || reason == Reason.GIVE_UP || reason == Reason.WATCHDOG))
            intentDrop(reason, why);
        // 只记真丢了东西的作废（直线模式每 tick 调一次 DIRECT，什么都没丢的不记）；drop= 丢掉的在跑搜索已展开的节点
        if (Navigator.trace.enabled() && traceP != null && (hadPath && follow.path() == null || was != null && search == null || reason == Reason.NO_PATH || reason == Reason.WATCHDOG))
            Navigator.trace.event(traceP, tickNow, "I " + reason + (why != 0 ? " " + why : "") + (hadPath ? " hadPath" : "")
                    + (was != null && search == null && was.status() == PathSearch.Status.RUNNING ? " drop=" + was.expanded() : ""));
        // BF1127 G5
        if (InputSession.debug && traceP != null && hadPath && follow.path() == null)
            ModLog.LOG.info("[nav-drop] {} t{} {}{}", traceP.getName().getString(), tickNow, reason, why != 0 ? " why=" + why : "");
        // P4-0b：作废丢掉了在跑的主搜索（DISENGAGE 已由 Navigator.disengage 按调用方记过，这里不再重复）
        if (Prof.profile && was != null && search == null) NavProf.drop(was, reason.name());
    }

    private void apply(Reason reason, int now, int why, Vec3 at, PathSearch.Goal gl) {
        switch (reason) {
            case DISENGAGE -> {
                climbEditFor = null;
                waitPos = null;
                follow.clear();
                search = null;
                goal = null;
                mixedFirst = false;
                replan = false;
                direct = false;
                searchFall = pathFall = 0;
                giveUpUntil = Integer.MIN_VALUE;
                noDirectUntil = Integer.MIN_VALUE;
                if (ground != null) {
                    ground.intent.forget(GroundIntent.DIRECT);
                    ground.release();
                }
            }
            case RETRY -> {
                stuckSince = Integer.MIN_VALUE;
                stuckPos = null;
            }
            case EMERGENCY -> {
                giveUpUntil = Integer.MIN_VALUE;
                replan = true;
            }
            case LEFT_WAIT -> {
                waitPos = null;
                stuckSince = Integer.MIN_VALUE;
                giveUpUntil = Integer.MIN_VALUE;
                follow.clear();
                search = null;
                replan = true;
            }
            case EDIT_SEARCH -> search = null;
            case DIRECT -> {
                follow.clear();
                search = null;
            }
            case WATCHDOG -> {
                follow.clear();
                replan = true;
                replanWhy = why;
            }
            case EDIT_PATH, TRAIL_END, DONE_STALL, DIG_FAILED, LEAP_NO_SPRINT, LEAP_UNSAFE, PILLAR_BANNED, PILLAR_FAILED, PLACE_RECENT, ALLY_BLOCK, DIG_FACE -> {
                follow.clear();
                replan = true;
            }
            case DONE_PARTIAL -> {
                replan = true;
                replanWhy = 5;
            }
            case DONE_DRIFT -> {
                replan = true;
                replanWhy = 6;
            }
            case CANNOT_MINE -> {
                follow.clear();
                giveUpUntil = now + holdTicks(now, P().giveUpTicks());
            }
            case PLACE_GAVE_UP -> {
                follow.clear();
                replan = true;
                replanWhy = 3;
            }
            case ROAD, TERRAIN_PERMISSIONS -> {
                follow.clear();
                search = null;
                direct = false;
                replan = true;
            }
            case FIXED_GOAL -> {
                follow.clear();
                search = null;
                direct = false;
                replan = true;
                goal = asked = gl;
            }
            case UNSTICK, PORTAL -> {
                follow.clear();
                direct = false;
            }
            case WATER_EXIT -> {
                follow.clear();
                search = null;
                direct = false;
                waitPos = null;
                giveUpUntil = Integer.MIN_VALUE;
                stuckSince = Integer.MIN_VALUE;
                stuckPos = null;
                replan = true;
            }
            case NO_PATH -> {
                searchFall = 0;
                follow.clear();
                goal = gl;
                // 等多久由 M0 定（到不了的保持期 = MoveIntent 失败记忆的 TTL；Navigator 同时报 unreachable）
                giveUpUntil = now + holdTicks(now, GroundIntent.holdTicks());
                waitPos = at;
                if (stuckSince == Integer.MIN_VALUE || stuckPos == null || at.distanceToSqr(stuckPos) > 4) {
                    stuckSince = now;
                    stuckPos = at;
                }
            }
            case GIVE_UP -> {
                giveUpUntil = now + holdTicks(now, P().giveUpTicks());
                waitPos = at;
            }
        }
    }
}
