package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.control.KeyArbiter;
import io.github.noncontextual.playerecho.brain.control.nav.AirBudget;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.control.nav.FluidSearchBudget;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.Swim;
import io.github.noncontextual.playerecho.brain.control.nav.WaterExit;
import io.github.noncontextual.playerecho.brain.core.AtomFailMemory;
import io.github.noncontextual.playerecho.brain.core.DigAtom;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.PlaceAtom;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.perception.ItemFacts;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.input.InputSession;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** water_exit.md §1, §4 */
public final class WaterExitTakeover {
    private static final int EXIT_EVERY = 60, EXIT_NEAR_EVERY = 10, EXIT_GOAL_MOVE = 6;
    private static final int EXIT_PATIENCE = 80, EXIT_BAN = 300, EXIT_TAKEN = 100;
    private static final int DRY_R = 8, DRY_EVERY = 100;
    private static final double EXIT_OFF_ROUTE = 3, MID_BANK_HEAD = 0.18;
    private static int exitBudgetTick = Integer.MIN_VALUE, exitBudgetUsed;

    interface Actions {
        AtomFailMemory digFailures();
        void swimTo(McBlockGrid grid, ServerPlayer p, Vec3 aim);
        void clearLook();
    }

    private final PlanState plan;
    private final Navigator.Host host;
    private final SwimControl swim;
    private final Actions actions;
    private final StepFailures fails;
    private final Long2IntOpenHashMap exitBan = new Long2IntOpenHashMap();

    private WaterExit.Exit exit;
    private DigAtom exitDigAtom;
    private boolean exitEpisode, exitDoneSeen, exitDiver, exitStale;
    private int exitCheckAt = Integer.MIN_VALUE;
    private int exitApproach = Integer.MIN_VALUE, airAskedAt = Integer.MIN_VALUE;
    private long exitFor = Long.MIN_VALUE;
    private long dryFor = Long.MIN_VALUE;
    private int dryAt = Integer.MIN_VALUE;
    private Vec3 dryTo;

    WaterExitTakeover(PlanState plan, Navigator.Host host, SwimControl swim, StepFailures fails, Actions actions) {
        this.fails = fails;
        this.plan = plan;
        this.host = host;
        this.swim = swim;
        this.actions = actions;
    }

    boolean handWork() {
        return exit != null && handWork(exit.kind(), exitDoneSeen);
    }

    static boolean handWork(WaterExit.Kind kind, boolean done) {
        return (kind == WaterExit.Kind.PLACE || kind == WaterExit.Kind.DIG) && !done;
    }

    String debug() {
        return exit == null ? "-" : exit.kind() + "@" + exit.x() + "," + exit.y() + "," + exit.z() + " route=" + exit.route().length;
    }

    boolean takeOver(ServerPlayer p, Vec3 dest, boolean chasing, int now) {
        // BF1127 #86
        boolean bob = exit != null && !p.isInWater() && !p.onGround();
        if (chasing || !p.isInWater() && !bob || p.isFallFlying() || p.isPassenger() || p.onClimbable()) {
            exitEpisode = false;
            return endExit(p, "dry/target");
        }
        McBlockGrid g = new McBlockGrid(p, pos -> false, false);
        if (!bob && !SwimControl.deep(g, p)) return endExit(p, "shallow");
        Vec3 goal = dryGoal(p, dest, now);
        int gx = Mth.floor(goal.x), gy = Mth.floor(goal.y + 0.01), gz = Mth.floor(goal.z);
        if (WaterExit.deepAt(g, gx, gy, gz) != Integer.MIN_VALUE) return endExit(p, "waterGoal");
        if (exit == null) {
            if (!exitEpisode) {
                Path fp = plan.follow.path();
                if (WaterExit.plannedCrossing(fp, plan.direct, g, goal.x, goal.y, goal.z)) return false;
            }
            if (!exitWorth(p, NO_EXIT, now)) return false;
        }
        boolean diver = swim.diverNow(p);
        long goalKey = BlockPos.asLong(gx, gy, gz);
        boolean again = exit == null || exitStale || diver != exitDiver || moved(goalKey, exitFor);
        String againWhy = again ? (exit == null ? "none" : exitStale ? "stale" : diver != exitDiver ? "body" : "goal") : null;
        if (!again) again = exitDoneSeen = exitDone(g, p, now);
        if (again && againWhy == null) againWhy = "done";
        if (!again && now - exitCheckAt >= (nearest(exit.route(), p) >= exit.route().length - 2 ? EXIT_NEAR_EVERY : EXIT_EVERY)) {
            exitCheckAt = now;
            again = !WaterExit.valid(g, exit, exitCaps(p, diver, now));
            if (again) againWhy = "invalid";
        }
        if (!again) {
            int near = nearest(exit.route(), p);
            long r = exit.route()[near];
            again = Math.sqrt(SwimControl.sq(Moves.unpackX(r) + 0.5 - p.getX()) + SwimControl.sq(Moves.unpackZ(r) + 0.5 - p.getZ())) > EXIT_OFF_ROUTE;
            if (again) againWhy = "offRoute";
        }
        if (again && exitBudget(now)) {
            if (exit != null && exit.kind() == WaterExit.Kind.AIR) airAskedAt = now;
            WaterExit.Exit e = planExit(g, p, diver, gx, gy, gz, now);
            exitCheckAt = now;
            exitFor = goalKey;
            exitDiver = diver;
            exitStale = false;
            boolean taken = e != null && e.kind() != WaterExit.Kind.AIR && standTaken(p, e);
            if (taken) {
                exitBan.put(e.stand(), now + EXIT_TAKEN);
                e = null;
            }
            WaterExit.Caps caps = e == null && exit != null ? exitCaps(p, diver, now) : null;
            if (caps != null && WaterExit.valid(g, exit, caps)) e = exit;
            if (e == null && !taken) {
                if (InputSession.debug) {
                    StringBuilder why = new StringBuilder();
                    int bx = p.getBlockX(), by = Mth.floor(p.getY() + 0.5), bz = p.getBlockZ();
                    for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                        int t = g.breakTicks(bx + d[0], by + 1, bz + d[1], true, false);
                        why.append(' ').append(t == BlockGrid.NO_BREAK ? "X" : String.valueOf(t));
                    }
                    ModLog.LOG.info("[nav] {} water exit: none within {} (nodes {}) at {} digMax {} afloat break{} tool {}", p.getName().getString(), WaterExit.RADIUS,
                            WaterExit.lastNodes, p.position(), exitCaps(p, diver, now).digMax(), why, p.getMainHandItem().getItem());
                }
                exitFailed(p, NO_EXIT, EXIT_EVERY, now);
                return endExit(p, "noExit");
            }
            if (e == null) {
                exitStale = true;
                if (exit != null) endExit(p, "taken");
            } else {
                exitEpisode = true;
                if (exit == null || e.stand() != exit.stand() || e.kind() != exit.kind()) {
                    exitApproach = Integer.MIN_VALUE;
                    exitDigAtom = null;
                }
                if (InputSession.debug && exit != null && (e.stand() != exit.stand() || e.kind() != exit.kind()))
                    ModLog.LOG.info("[nav] {} water exit switch {} -> {} {},{},{} score {} why={}", p.getName().getString(), debug(), e.kind(), e.x(), e.y(), e.z(),
                            String.format(Locale.ROOT, "%.1f", e.score()), againWhy);
                if (exit == null) {
                    plan.takeOverForWaterExit(now);
                    if (InputSession.debug) ModLog.LOG.info("[nav] {} water exit {} at {} {} cells (nodes {})", p.getName().getString(), e.kind(),
                            e.x() + "," + e.y() + "," + e.z(), e.route().length, WaterExit.lastNodes);
                }
                if (e.kind() == WaterExit.Kind.AIR) ExitClaims.TABLE.release(p.getUUID());
                else if (e != exit) ExitClaims.TABLE.claim(WorldScope.id(p), p.getUUID(), e.stand(), e.approach(), e.work(),
                        e.kind() != WaterExit.Kind.BANK, now + e.swim(), now);
                if (e != exit) exitDoneSeen = false;
                // BF1127 #87
                if (exit != null && exit.kind() == WaterExit.Kind.AIR && e.kind() != WaterExit.Kind.AIR) swim.breathEnough();
                exit = e;
            }
        }
        if (exit == null) {
            BotInput.proposeFace(p, "nav", goal.add(0, 1.0, 0));
            return true;
        }
        if (exit.kind() != WaterExit.Kind.AIR) ExitClaims.TABLE.renew(p.getUUID(), now);
        followExit(g, p, now);
        return true;
    }

    private boolean endExit(ServerPlayer p, String why) {
        if (exit == null) return false;
        if (InputSession.debug) ModLog.LOG.info("[nav] {} water exit ends: {} at {}", p.getName().getString(), why, p.position());
        ExitClaims.TABLE.release(p.getUUID());
        exit = null;
        exitDoneSeen = false;
        exitDigAtom = null;
        airAskedAt = Integer.MIN_VALUE;
        return false;
    }

    private static boolean standTaken(ServerPlayer p, WaterExit.Exit e) {
        var box = new AABB(e.x(), e.y(), e.z(), e.x() + 1, e.y() + 2, e.z() + 1);
        return !p.level().getEntitiesOfClass(LivingEntity.class, box, en -> en != p && en.isAlive() && !en.isSpectator()).isEmpty();
    }

    private boolean exitBanned(ServerPlayer p, long cell, int now) {
        if (exitBan.containsKey(cell)) {
            if (now < exitBan.get(cell)) return true;
            exitBan.remove(cell);
        }
        return !exitWorth(p, cell, now);
    }

    /** 失败记忆里「找不到出口」那一条的键（站位格不会是它） */
    static final long NO_EXIT = Long.MIN_VALUE;

    /**
     * backoff_audit_1207 §6.7 a21：找不到出口的前提 = 脚格的列（漂过一列就重扫，重扫受 exitBudget 限额）；爬不上 / 挖不开的站位不放前提（漂动会抖，
     * 区段方块计数在挖岸时一直变，§6.6），只按次数加长、按剩余空气降代价。旧时长作半衰期
     */
    static long exitPremise(ServerPlayer p, long key) {
        return key == NO_EXIT ? AtomFailMemory.sig(p.getBlockX(), p.getBlockZ()) : 0;
    }

    private void exitFailed(ServerPlayer p, long key, int half, int now) {
        AtomFailMemory f = actions.digFailures();
        if (f != null) f.record(AtomFailMemory.Kind.EXIT, key, exitPremise(p, key), now, half);
        else if (key != NO_EXIT) exitBan.put(key, now + half);
    }

    private boolean exitWorth(ServerPlayer p, long key, int now) {
        AtomFailMemory f = actions.digFailures();
        if (f == null || p == null) return true;
        double air = p.getMaxAirSupply() > 0 ? Math.max(0, p.getAirSupply()) / (double) p.getMaxAirSupply() : 1;
        return f.worth(AtomFailMemory.Kind.EXIT, key, exitPremise(p, key), now, AtomFailMemory.cost(air));
    }

    private WaterExit.Caps exitCaps(ServerPlayer p, boolean diver, int now) {
        Swim.Tier t = swim.spec();
        double bonus = SwimControl.oxygen(p);
        double tpb = t.sprintSwim() && SwimControl.canSprint(p) ? Swim.SPRINT_SWIM : Moves.SWIM;
        boolean place = host.placeAllowed(p) && ItemFacts.blockCount(p) > 0;
        int digMax = host.digAllowed(p) ? 5 * NullTuning.get().nav.maxBreakTicks() : 0;
        return new WaterExit.Caps(diver, tpb, AirBudget.ticks(p.getAirSupply(), bonus),
                AirBudget.planBudget(p.getMaxAirSupply(), bonus, t.margin()), t.margin(), place, digMax, contest(p, now));
    }

    private WaterExit.Contest contest(ServerPlayer p, int now) {
        String world = WorldScope.id(p);
        UUID me = p.getUUID();
        return new WaterExit.Contest() {
            @Override
            public double bank(long stand, long approach, double arrive) {
                if (exitBanned(p, stand, now)) return Double.POSITIVE_INFINITY;
                return ExitClaims.TABLE.bankWait(world, me, stand, approach, now + arrive, now);
            }

            @Override
            public boolean work(long work, long stand, long approach) {
                return !exitBanned(p, stand, now) && placeWorth(p, work, now) && ExitClaims.TABLE.workFree(world, me, work, stand, approach, now);
            }
        };
    }

    /** backoff_audit_1207 §6.3 H3：手里方块数、脚格 */
    static long placePremise(int blocks, long feet) {
        return AtomFailMemory.sig(blocks, feet);
    }

    /** 往 work 放块失败过：同前提时按剩余空气定什么时候再试（快淹死时几乎立刻），前提变了立刻可试；别的格不受影响 */
    private boolean placeWorth(ServerPlayer p, long work, int now) {
        AtomFailMemory f = actions.digFailures();
        return f == null || !f.blocked(AtomFailMemory.Kind.PLACE, work, placePremise(ItemFacts.blockCount(p), p.blockPosition().asLong()), now,
                io.github.noncontextual.playerecho.brain.control.route.Primitives.RETRY_HALF_PLACE, retryCost(p));
    }

    private static double retryCost(ServerPlayer p) {
        return AtomFailMemory.cost(p.getMaxAirSupply() > 0 ? Math.max(0, p.getAirSupply()) / (double) p.getMaxAirSupply() : 1);
    }

    private static boolean moved(long a, long b) {
        return b == Long.MIN_VALUE || Math.max(Math.abs(BlockPos.getX(a) - BlockPos.getX(b)), Math.abs(BlockPos.getZ(a) - BlockPos.getZ(b))) > EXIT_GOAL_MOVE
                || Math.abs(BlockPos.getY(a) - BlockPos.getY(b)) > EXIT_GOAL_MOVE;
    }

    public static void clearBudget() {
        exitBudgetTick = Integer.MIN_VALUE;
        exitBudgetUsed = 0;
    }

    private static boolean exitBudget(int now) {
        if (exitBudgetTick != now) {
            exitBudgetTick = now;
            exitBudgetUsed = 0;
        }
        if (exitBudgetUsed >= FluidSearchBudget.PER_TICK) return false;
        exitBudgetUsed++;
        return true;
    }

    private boolean exitDig(McBlockGrid g, ServerPlayer p, BlockPos at, int now) {
        ServerLevel w = p.level();
        long cell = Moves.pack(at.getX(), at.getY(), at.getZ());
        if (exitDigAtom == null || exitDigAtom.cell() != cell || exitDigAtom.finished()) {
            int t = g.breakTicks(at.getX(), at.getY(), at.getZ(), true, p.isUnderWater());
            if (t == BlockGrid.NO_BREAK) return false;
            exitDigAtom = new DigAtom(cell, DigAtom.patience(t), 2 * NullTuning.get().nav.stuckTicks(), false,
                    actions.digFailures(), NullTuning.get().failEdgeTicks, null, null);
        }
        boolean ready = MiningInput.selectTool(p, w.getBlockState(at), now) >= 0;
        BotInput.proposeFace(p, "nav", MiningInput.aim(w, at));
        if (!ready) return true;
        boolean aimed = Sight.crosshair(p) instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
                && hit.getBlockPos().equals(at);
        if (exitDigAtom.tick(new DigAtom.View(false, p.isWithinBlockInteractionRange(at, 0), aimed, BotInput.attackLocked(p)), now)) {
            BotInput.proposeHoldAttack(p, "nav");
            return true;
        }
        return !exitDigAtom.finished() || exitDigAtom.result().done();
    }

    private boolean exitDone(McBlockGrid g, ServerPlayer p, int now) {
        return switch (exit.kind()) {
            case PLACE -> Cell.floor(g.cell(Moves.unpackX(exit.place()), Moves.unpackY(exit.place()), Moves.unpackZ(exit.place())));
            case DIG -> nextDig(g) == null;
            case AIR -> p.getAirSupply() >= p.getMaxAirSupply() || !p.isUnderWater() && (airAskedAt == Integer.MIN_VALUE || now - airAskedAt >= EXIT_NEAR_EVERY);
            case BANK -> false;
        };
    }

    private BlockPos nextDig(McBlockGrid g) {
        for (long c : exit.dig()) {
            int x = Moves.unpackX(c), y = Moves.unpackY(c), z = Moves.unpackZ(c);
            if (!Cell.head(g.cell(x, y, z))) return new BlockPos(x, y, z);
        }
        return null;
    }

    private WaterExit.Exit planExit(McBlockGrid g, ServerPlayer p, boolean diver, int gx, int gy, int gz, int now) {
        long s = WaterExit.start(g, diver, p.getBlockX(), p.getY(), p.getBlockZ());
        if (s == WaterExit.NO) {
            if (InputSession.debug) ModLog.LOG.info("[nav] {} water exit: no start node at {}", p.getName().getString(), p.position());
            return null;
        }
        return WaterExit.plan(g, Moves.unpackX(s), Moves.unpackY(s), Moves.unpackZ(s), gx, gy, gz, exitCaps(p, diver, now));
    }

    private void approachBank(WaterExit.Exit e, ServerPlayer p, int now) {
        if (exitApproach == Integer.MIN_VALUE) exitApproach = now;
        if (now - exitApproach > EXIT_PATIENCE) {
            exitFailed(p, e.stand(), EXIT_BAN, now);
            exitStale = true;
            if (InputSession.debug) ModLog.LOG.info("[nav] {} water exit {} not climbed in {} ticks, banned", p.getName().getString(), debug(), EXIT_PATIENCE);
        }
    }

    static int nearest(long[] route, ServerPlayer p) {
        int near = 0;
        double nd = Double.MAX_VALUE;
        for (int i = 0; i < route.length; i++) {
            double d = SwimControl.sq(Moves.unpackX(route[i]) + 0.5 - p.getX()) + SwimControl.sq(Moves.unpackY(route[i]) - p.getY()) + SwimControl.sq(Moves.unpackZ(route[i]) + 0.5 - p.getZ());
            if (d < nd) {
                nd = d;
                near = i;
            }
        }
        return near;
    }

    private void followExit(McBlockGrid g, ServerPlayer p, int now) {
        WaterExit.Exit e = exit;
        long[] r = e.route();
        long last = r[r.length - 1];
        int lx = Moves.unpackX(last), ly = Moves.unpackY(last), lz = Moves.unpackZ(last);
        Vec3 stand = new Vec3(e.x() + 0.5, e.y(), e.z() + 0.5);
        Vec3 lastAt = new Vec3(lx + 0.5, ly + SwimControl.SWIM_AIM_Y, lz + 0.5);
        boolean atSurface = p.getY() > ly - 0.5 && (!p.isUnderWater() || SwimControl.upToAir(g, p) >= 0);
        double toLast = Math.hypot(lastAt.x - p.getX(), lastAt.z - p.getZ());
        switch (e.kind()) {
            case BANK -> {
                // R1126 L3b H9
                if (Cell.has(g.cell(lx, ly + 1, lz), Cell.WATER) && e.y() == ly && toLast < 1.6) {
                    double feet = p.getY();
                    boolean level = feet > e.y() - 0.3 && feet < e.y() + MID_BANK_HEAD;
                    if (level) approachBank(e, p, now);
                    Walk.walk(p, level ? stand : lastAt, false, feet < e.y() + 0.02, feet > e.y() + 0.12);
                    if (!level && toLast < 0.3) BotInput.of(p).proposeForward("exitBank", 0);
                    swim.released(p);
                    return;
                }
                if (atSurface && Math.hypot(stand.x - p.getX(), stand.z - p.getZ()) <= SwimControl.EXIT_R && (toLast < 1.2 || nearest(r, p) >= r.length - 2)) {
                    approachBank(e, p, now);
                    Walk.walk(p, stand, false, true, false);
                    swim.released(p);
                    return;
                }
            }
            case PLACE -> {
                if (toLast < 1.0 && atSurface) {
                    BlockPos at = new BlockPos(Moves.unpackX(e.place()), Moves.unpackY(e.place()), Moves.unpackZ(e.place()));
                    if (p.getBoundingBox().intersects(new AABB(at))) {
                        Walk.walk(p, lastAt, false, false, false);
                        swim.released(p);
                        return;
                    }
                    BotInput.of(p).proposeForward("exitPlace", 0);
                    swim.released(p);
                    // FAILONE1212b：放块原子按出水的前提与空气代价记、判，和 placeWorth 读同一条记录
                    var atom = fails.placing(at, p).premised(io.github.noncontextual.playerecho.brain.control.route.Primitives.RETRY_HALF_PLACE, retryCost(p));
                    var view = StepFailures.placeView(p, at);
                    atom.tick(new PlaceAtom.View(view.filled(), view.hasBlock(), view.occupied(), placePremise(ItemFacts.blockCount(p), p.blockPosition().asLong())),
                            now, () -> Survival.place(p, at));
                    if (atom.finished() && !atom.result().done()) exitStale = true;
                    return;
                }
            }
            case DIG -> {
                BlockPos at = nextDig(g);
                // AG1128 R20: drifting past the approach point must not release a held dig.
                if (at != null && (toLast < 1.0 && atSurface || holdingDig(at))) {
                    BotInput in = BotInput.of(p);
                    in.proposeForward("exitDig", 0);
                    in.propose(KeyArbiter.Key.JUMP, "exitDig", p.isUnderWater());
                    swim.released(p);
                    if (!exitDig(g, p, at, now)) {
                        if (InputSession.debug) ModLog.LOG.info("[nav] {} water exit dig {} ended {}", p.getName().getString(), at.toShortString(),
                                exitDigAtom == null ? "-" : exitDigAtom.result());
                        exitFailed(p, e.stand(), EXIT_BAN, now);
                        exitStale = true;
                    }
                    return;
                }
            }
            case AIR -> {
                if (toLast < 0.8 && (!p.isUnderWater() || SwimControl.upToAir(g, p) >= 0)) {
                    BotInput.of(p).atAirPocket = true;
                    swim.breathe(AirBudget.planBudget(p.getMaxAirSupply(), SwimControl.oxygen(p), swim.spec().margin()));
                    actions.swimTo(g, p, lastAt);
                    return;
                }
            }
        }
        Vec3 aim = SwimControl.routeAim(g, p, r);
        if (aim == null) aim = lastAt;
        double tpb = Swim.SPRINT_SWIM, ahead = 0, along = Double.POSITIVE_INFINITY, run = 0;
        int i0 = nearest(r, p);
        boolean nowCov = !WaterExit.breathable(g, Moves.unpackX(r[i0]), Moves.unpackY(r[i0]), Moves.unpackZ(r[i0]));
        boolean soon = false;
        for (int k = i0 + 1; k < r.length && k <= i0 + 64; k++) {
            boolean cov = !WaterExit.breathable(g, Moves.unpackX(r[k]), Moves.unpackY(r[k]), Moves.unpackZ(r[k]));
            if (!cov) {
                if (nowCov) along = run + tpb;
                break;
            }
            if (k <= i0 + 3) soon = true;
            run += tpb;
        }
        if (!nowCov && soon) ahead = run;
        if (swim.drive(g, p, aim, ahead, along, now)) {
            actions.clearLook();
            return;
        }
        Walk.walk(p, aim, false, p.horizontalCollision, false);
        swim.released(p);
    }

    private boolean holdingDig(BlockPos at) {
        return exitDigAtom != null && exitDigAtom.holding(Moves.pack(at.getX(), at.getY(), at.getZ()));
    }

    Vec3 dryGoal(ServerPlayer p, Vec3 dest, int now) {
        long key = BlockPos.asLong(Mth.floor(dest.x), Mth.floor(dest.y + 0.01), Mth.floor(dest.z));
        if (key != dryFor || now - dryAt >= DRY_EVERY) {
            dryFor = key;
            dryAt = now;
            long d = WaterExit.dryNear(new McBlockGrid(p, pos -> false, false), BlockPos.getX(key), BlockPos.getY(key), BlockPos.getZ(key), DRY_R);
            dryTo = d == WaterExit.NO ? null : new Vec3(Moves.unpackX(d) + 0.5, Moves.unpackY(d), Moves.unpackZ(d) + 0.5);
        }
        return dryTo == null ? dest : dryTo;
    }
}
