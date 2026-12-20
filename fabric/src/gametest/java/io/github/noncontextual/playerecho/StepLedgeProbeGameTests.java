package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/** BF1127 G（docs/waves/BF1127.md「G 探针与结果」） */
public class StepLedgeProbeGameTests {
    static final int Y0 = 12, ROUND = 700, PER_ROUND = 18, FAR_LEN = 10, FAR_HALF = 3, ROW = 13;
    static final int[] DH = {0, 1, 2, 3, -1, -2}, GAP = {1, 2, 3, 4}, W = {1, 2, 3}, COL_X = {4, 30, 56};

    record Case(boolean chase, int dh, int gap, int w, boolean wall) {
        String tag() {
            return String.format(Locale.ROOT, "%s dh=%+d gap=%d w=%d wall=%s", chase ? "chase" : "follow", dh, gap, w, wall ? "Y" : "N");
        }
    }

    static List<Case> cases() {
        List<Case> out = new ArrayList<>();
        for (boolean chase : new boolean[]{false, true})
            for (int dh : DH) for (int g : GAP) for (int w : W) for (boolean wall : new boolean[]{false, true}) out.add(new Case(chase, dh, g, w, wall));
        return out;
    }

    static final class Lane {
        final Case c;
        final int ax, cz, fx, top;
        final String bot;
        final Set<BlockPos> terrain = new HashSet<>();
        final List<UUID> us = new ArrayList<>();

        Lane(Case c, int ax, int cz, String bot) {
            this.c = c; this.ax = ax; this.cz = cz; this.bot = bot;
            fx = ax + c.w + c.gap;
            top = Y0 + c.dh;
        }

        Vec3 anchor() { return new Vec3(fx + 7.5, top + 1, cz + 0.5); }

        boolean across(Vec3 r, boolean ground) {
            return ground && r.x >= fx && r.x < fx + FAR_LEN && Math.abs(r.y - (top + 1)) < 0.6 && Math.abs(r.z - (cz + 0.5)) < FAR_HALF + 1;
        }

        void build(GameTestHelper ctx) {
            for (int x = ax; x < ax + c.w; x++) for (int z = cz - 1; z <= cz + 1; z++) {
                put(ctx, x, Y0 - 1, z, Blocks.DIRT);
                put(ctx, x, Y0, z, Blocks.GRASS_BLOCK);
            }
            if (c.wall) for (int z = cz - 2; z <= cz + 2; z++) for (int y = Y0 - 1; y <= Y0 + 5; y++) put(ctx, ax - 1, y, z, Blocks.STONE);
            for (int x = fx; x < fx + FAR_LEN; x++) for (int z = cz - FAR_HALF; z <= cz + FAR_HALF; z++) {
                put(ctx, x, top - 1, z, Blocks.DIRT);
                put(ctx, x, top, z, Blocks.GRASS_BLOCK);
            }
        }

        private void put(GameTestHelper ctx, int x, int y, int z, net.minecraft.world.level.block.Block b) {
            BlockPos rel = new BlockPos(x, y, z);
            ctx.setBlock(rel, b);
            terrain.add(ctx.absolutePos(rel));
        }

        int placed(GameTestHelper ctx) {
            int n = 0;
            for (int x = ax - 2; x < fx + FAR_LEN + 1; x++) for (int z = cz - FAR_HALF - 1; z <= cz + FAR_HALF + 1; z++) for (int y = 1; y < Y0 + 9; y++) {
                BlockPos b = ctx.absolutePos(new BlockPos(x, y, z));
                if (!terrain.contains(b) && !ctx.getLevel().getBlockState(b).isAir()) n++;
            }
            return n;
        }
    }

    static final class Rec {
        Lane lane;
        long crossed = -1;
        String other = "";
        int falls, jumps;
        boolean air, low;
        double parkour;
        final Set<String> kinds = new HashSet<>();
        String last = "", lastFull = "";
        int changes;
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_step_ledge_probe", structure = "fakesoldiers-gametest:arena_open", maxTicks = 14000, required = false)
    public void ac_step_ledge_probe(GameTestHelper ctx) {
        reset(ctx, 112701);
        MinecraftServer server = ctx.getLevel().getServer();
        List<Case> all = cases();
        int only = Integer.getInteger("playerecho.gtStepRound", -1);
        int rounds = (all.size() + PER_ROUND - 1) / PER_ROUND;
        int[] round = {only >= 0 ? only : Integer.getInteger("playerecho.gtStepFrom", 0)}, phase = {0};
        long[] mark = {0};
        List<Lane> lanes = new ArrayList<>();
        // BF1127 G3
        boolean standingWas = io.github.noncontextual.playerecho.brain.control.nav.LeapOdds.standing;
        String standing = System.getProperty("playerecho.gtStepStanding");
        if (standing != null) io.github.noncontextual.playerecho.brain.control.nav.LeapOdds.standing = Boolean.parseBoolean(standing);
        Map<UUID, Rec> recs = new HashMap<>();
        log("STEPLEDGE grid: %d cases, %d rounds of %d lanes, %d ticks each, Y0=%d", all.size(), rounds, PER_ROUND, ROUND, Y0);
        long[] soldierTicks = {0};
        ctx.failIfEver(() -> {
            long now = ctx.getTick();
            switch (phase[0]) {
                case 0 -> {
                    c2Reset();
                    soldierTicks[0] = 0;
                    lanes.clear();
                    recs.clear();
                    arena(ctx, Y0 + 12);
                    for (int i = 0; i < PER_ROUND && round[0] * PER_ROUND + i < all.size(); i++) {
                        Case c = all.get(round[0] * PER_ROUND + i);
                        Lane l = new Lane(c, COL_X[i % 3] + (c.wall ? 1 : 0), 5 + ROW * (i / 3), String.format(Locale.ROOT, "gtsl%d_%d", round[0], i));
                        l.build(ctx);
                        lanes.add(l);
                        GtBots.spawn(server, l.bot, ctx.absoluteVec(l.anchor()), 90f, 0, ctx.getLevel().dimension().identifier());
                    }
                    mark[0] = now;
                    phase[0] = 1;
                }
                case 1 -> {
                    boolean ready = true;
                    for (Lane l : lanes) {
                        ServerPlayer b = server.getPlayerList().getPlayerByName(l.bot);
                        if (b == null) { ready = false; continue; }
                        b.snapTo(ctx.absoluteVec(l.anchor()));
                        b.setOnGround(true);
                    }
                    if (!ready && now - mark[0] < 60) return;
                    for (Lane l : lanes) {
                        ServerPlayer b = server.getPlayerList().getPlayerByName(l.bot);
                        if (b == null) throw error(ctx, "STEPLEDGE: %s never came online", l.bot);
                        if (l.c.chase) ChasePathGameTests.tough(b);
                        for (int k = 0; k < 3; k++)
                            spawn(ctx, new Vec3(l.ax + l.c.w - 0.5, Y0 + 1, l.cz - 1 + k + 0.5), -90f, TroopFixture.SOLDIER, l.c.chase ? null : b.getUUID());
                    }
                    mark[0] = now;
                    phase[0] = 2;
                }
                case 2 -> {
                    pin(ctx, server, lanes);
                    List<ServerPlayer> us = units(ctx);
                    if (us.size() < 3 * lanes.size() && now - mark[0] < 80) return;
                    for (ServerPlayer p : us) {
                        Vec3 r = ctx.relativeVec(p.position());
                        Lane best = null;
                        double bd = Double.MAX_VALUE;
                        for (Lane l : lanes) {
                            double d = Math.hypot(r.x - (l.ax + l.c.w - 0.5), r.z - (l.cz + 0.5));
                            if (d < bd) { bd = d; best = l; }
                        }
                        Rec rec = new Rec();
                        rec.lane = best;
                        best.us.add(p.getUUID());
                        BotUnit u = NullArmy.unitOf(p);
                        rec.parkour = u == null ? -1 : u.habits.profile().num("build.parkour", -1);
                        recs.put(p.getUUID(), rec);
                    }
                    log("STEPLEDGE round %d: %d lanes, %d soldiers (%s)", round[0], lanes.size(), recs.size(), lanes.get(0).c.chase ? "chase" : "follow");
                    mark[0] = now;
                    phase[0] = 3;
                }
                case 3 -> {
                    pin(ctx, server, lanes);
                    long t = now - mark[0];
                    boolean open = false;
                    for (ServerPlayer p : units(ctx)) {
                        soldierTicks[0]++;
                        Rec rec = recs.get(p.getUUID());
                        if (rec == null) continue;
                        Lane l = rec.lane;
                        Vec3 r = ctx.relativeVec(p.position());
                        boolean g = p.onGround();
                        BotUnit u = NullArmy.unitOf(p);
                        String steps = u == null ? "-" : ChasePathGameTests.steps(u.nav());
                        for (String k : new String[]{"PARKOUR", "BRIDGE", "STAIR", "PILLAR", "BREAK", "ASCEND", "DESCEND"}) if (steps.contains(k + "=")) rec.kinds.add(k);
                        if (rec.crossed < 0) {
                            if (l.across(r, g)) rec.crossed = t;
                            else {
                                for (Lane o : lanes) if (o != l && o.across(r, g)) { rec.crossed = t; rec.other = "(other lane " + o.c.tag() + ")"; }
                                if (rec.crossed < 0) open = true;
                            }
                            if (!g && !rec.air && r.x < l.fx) rec.jumps++;
                            boolean lowNow = r.y < Math.min(Y0, l.top) - 2;
                            if (lowNow && !rec.low) rec.falls++;
                            rec.low = lowNow;
                        }
                        rec.air = !g;
                        if (rec.crossed >= 0 || u == null) continue;
                        var probe = BrainProbe.of(p);
                        String key = probe.need() + " " + probe.primarySkill() + " " + steps;
                        if ((!key.equals(rec.last) && rec.changes < 30) || t % 100 == 0) {
                            if (!key.equals(rec.last)) rec.changes++;
                            rec.lastFull = String.format(Locale.ROOT, "need=%s skill=%s path=%s step=%s goal=%s pillar=[%s] queue=[%s] target=%d leapAborts=%d",
                                    probe.need(), probe.primarySkill(), steps, u.nav().stepDebug(), u.nav().goalDebug(), u.nav().pillarDebug(server.getTickCount()),
                                    u.nav().queueDebug(), u.targeting.current(), u.nav().leapAborts());
                            log("STEPLEDGE-TRACE r%d %s %s t=%d at=(%.2f,%.2f,%.2f) ground=%s %s", round[0], l.c.tag(), p.getName().getString(), t, r.x, r.y, r.z, g, rec.lastFull);
                        }
                        rec.last = key;
                    }
                    if (open && t < ROUND) return;
                    for (Lane l : lanes) {
                        int n = 0, falls = 0, jumps = 0;
                        StringBuilder times = new StringBuilder(), habit = new StringBuilder(), kinds = new StringBuilder(), stuck = new StringBuilder();
                        for (UUID id : l.us) {
                            Rec rec = recs.get(id);
                            if (rec.crossed >= 0) n++;
                            falls += rec.falls;
                            jumps += rec.jumps;
                            times.append(rec.crossed).append(rec.other.isEmpty() ? "" : "*").append(' ');
                            habit.append(String.format(Locale.ROOT, "%.2f ", rec.parkour));
                            kinds.append(String.join("+", new java.util.TreeSet<>(rec.kinds))).append(' ');
                            ServerPlayer p = server.getPlayerList().getPlayer(id);
                            if (rec.crossed < 0 && stuck.isEmpty())
                                stuck.append(p == null ? "gone" : String.format(Locale.ROOT, "at=%s %s", ctx.relativeVec(p.position()), rec.lastFull));
                        }
                        log("STEPLEDGE-RESULT %s crossed=%d/%d t=[%s] falls=%d jumps=%d placed=%d parkourHabit=[%s] kinds=[%s] stuck: %s", l.c.tag(), n, l.us.size(),
                                times.toString().trim(), falls, jumps, l.placed(ctx), habit.toString().trim(), kinds.toString().trim(), stuck);
                    }
                    c2Log("STEPLEDGE-C2 r" + round[0], soldierTicks[0]);
                    Dismissal.dismissWhere(server, p -> p.level() == ctx.getLevel() && ctx.getBounds().inflate(4).contains(p.position()));
                    for (Lane l : lanes) if (server.getPlayerList().getPlayerByName(l.bot) != null) {
                        BotInput.remove(server.getPlayerList().getPlayerByName(l.bot).getUUID());
                        GtBots.kill(server, l.bot);
                    }
                    round[0]++;
                    if (only >= 0 || round[0] >= rounds) {
                        io.github.noncontextual.playerecho.brain.control.nav.LeapOdds.standing = standingWas;
                        finish(ctx);
                        return;
                    }
                    mark[0] = now;
                    phase[0] = 4;
                }
                default -> {
                    if (now - mark[0] >= 10) phase[0] = 0;
                }
            }
        });
    }

    /** BF1127 G2 成功率探针 */
    static final int ODDS_TRIES = 20, ODDS_WAIT = 160, ODDS_ROUND = 4200;

    record Odds(int dy, int gap, int runUp, int n) {
        String tag() {
            return String.format(Locale.ROOT, "dy=%+d gap=%d r=%d mates=%d", dy, gap, runUp, n - 1);
        }
    }

    static List<Odds> oddsCells() {
        List<Odds> out = new ArrayList<>();
        for (int n : new int[]{1, 3}) for (int dy = 1; dy >= -1; dy--) for (int g = 1; g <= 3; g++) for (int r = 0; r <= 3; r++)
            if (io.github.noncontextual.playerecho.brain.control.nav.SprintJump.reach(r, g, dy) >= 0) out.add(new Odds(dy, g, r, n));
        return out;
    }

    static final class Trial {
        final Odds o;
        final Lane lane;
        int tries, land, fell, idle;
        long start = -1;
        final Map<UUID, String> out = new HashMap<>();

        Trial(Odds o, Lane lane) { this.o = o; this.lane = lane; }
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_leap_odds_probe", structure = "fakesoldiers-gametest:arena_open", maxTicks = 18000, required = false)
    public void ac_leap_odds_probe(GameTestHelper ctx) {
        reset(ctx, 112702);
        MinecraftServer server = ctx.getLevel().getServer();
        boolean standingWas = io.github.noncontextual.playerecho.brain.control.nav.LeapOdds.standing;
        io.github.noncontextual.playerecho.brain.control.nav.LeapOdds.standing = true;
        TerrainFixture.enabled = false;
        List<Odds> all = oddsCells();
        int rounds = (all.size() + PER_ROUND - 1) / PER_ROUND;
        int[] round = {0}, phase = {0};
        long[] mark = {0};
        List<Trial> trials = new ArrayList<>();
        Map<UUID, Trial> mine = new HashMap<>();
        log("LEAPODDS grid: %d cells, %d rounds, %d tries each", all.size(), rounds, ODDS_TRIES);
        ctx.failIfEver(() -> {
            long now = ctx.getTick();
            List<Lane> ls = new ArrayList<>();
            for (Trial t : trials) ls.add(t.lane);
            switch (phase[0]) {
                case 0 -> {
                    trials.clear();
                    mine.clear();
                    arena(ctx, Y0 + 12);
                    for (int i = 0; i < PER_ROUND && round[0] * PER_ROUND + i < all.size(); i++) {
                        Odds o = all.get(round[0] * PER_ROUND + i);
                        Lane l = new Lane(new Case(false, o.dy(), o.gap(), o.runUp() + 1, false), COL_X[i % 3], 5 + ROW * (i / 3), String.format(Locale.ROOT, "gtlo%d_%d", round[0], i));
                        l.build(ctx);
                        trials.add(new Trial(o, l));
                        GtBots.spawn(server, l.bot, ctx.absoluteVec(l.anchor()), 90f, 0, ctx.getLevel().dimension().identifier());
                    }
                    mark[0] = now;
                    phase[0] = 1;
                }
                case 1 -> {
                    pin(ctx, server, ls);
                    boolean ready = true;
                    for (Lane l : ls) if (server.getPlayerList().getPlayerByName(l.bot) == null) ready = false;
                    if (!ready && now - mark[0] < 60) return;
                    for (Trial t : trials) {
                        ServerPlayer b = server.getPlayerList().getPlayerByName(t.lane.bot);
                        if (b == null) throw error(ctx, "LEAPODDS: %s never came online", t.lane.bot);
                        for (int k = 0; k < t.o.n(); k++) spawn(ctx, oddsStart(t, k), -90f, TroopFixture.SOLDIER, b.getUUID());
                    }
                    mark[0] = now;
                    phase[0] = 2;
                }
                case 2 -> {
                    pin(ctx, server, ls);
                    int want = 0;
                    for (Trial t : trials) want += t.o.n();
                    List<ServerPlayer> us = units(ctx);
                    if (us.size() < want && now - mark[0] < 80) return;
                    for (ServerPlayer p : us) {
                        Vec3 r = ctx.relativeVec(p.position());
                        Trial best = null;
                        double bd = Double.MAX_VALUE;
                        for (Trial t : trials) {
                            double d = Math.hypot(r.x - (t.lane.ax + 0.5), r.z - (t.lane.cz + 0.5));
                            if (d < bd) { bd = d; best = t; }
                        }
                        mine.put(p.getUUID(), best);
                        p.getInventory().clearContent();
                        NullArmy.unitOf(p).nav().build(new io.github.noncontextual.playerecho.brain.control.nav.Moves.Style(1, 1, 1, 1.0, 0, 7, 0), 0.8, 1);
                    }
                    for (Trial t : trials) restart(ctx, server, t, mine, now);
                    log("LEAPODDS round %d: %d lanes, %d soldiers", round[0], trials.size(), mine.size());
                    mark[0] = now;
                    phase[0] = 3;
                }
                case 3 -> {
                    pin(ctx, server, ls);
                    boolean open = false;
                    for (ServerPlayer p : units(ctx)) {
                        Trial t = mine.get(p.getUUID());
                        if (t == null || t.tries >= ODDS_TRIES || t.out.containsKey(p.getUUID()) || now - t.start < 3) continue;
                        Vec3 r = ctx.relativeVec(p.position());
                        String o = t.lane.across(r, p.onGround()) ? "land" : r.y < Math.min(Y0, t.lane.top) - 1.5 ? "fell" : now - t.start >= ODDS_WAIT ? "idle" : null;
                        if (o == null) continue;
                        t.out.put(p.getUUID(), o);
                        if (!o.equals("land")) {
                            BotUnit u = NullArmy.unitOf(p);
                            log("LEAPODDS-MISS r%d %s try=%d %s %s at=(%.2f,%.2f,%.2f) path=%s step=%s leapAborts=%d", round[0], t.o.tag(), t.tries, p.getName().getString(), o,
                                    r.x, r.y, r.z, u == null ? "-" : ChasePathGameTests.steps(u.nav()), u == null ? "-" : u.nav().stepDebug(), u == null ? -1 : u.nav().leapAborts());
                        }
                    }
                    for (Trial t : trials) {
                        if (t.tries >= ODDS_TRIES) continue;
                        open = true;
                        if (t.out.size() < t.o.n()) continue;
                        for (String o : t.out.values()) {
                            if (o.equals("land")) t.land++;
                            else if (o.equals("fell")) t.fell++;
                            else t.idle++;
                        }
                        if (++t.tries < ODDS_TRIES) restart(ctx, server, t, mine, now);
                    }
                    if (open && now - mark[0] < ODDS_ROUND) return;
                    for (Trial t : trials) {
                        int aborts = 0;
                        for (var e : mine.entrySet()) if (e.getValue() == t) {
                            ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
                            BotUnit u = p == null ? null : NullArmy.unitOf(p);
                            if (u != null) aborts += u.nav().leapAborts();
                        }
                        int n = t.land + t.fell + t.idle;
                        log("LEAPODDS-RESULT %s n=%d land=%d fell=%d idle=%d p=%.3f leapAborts=%d", t.o.tag(), n, t.land, t.fell, t.idle, n == 0 ? Double.NaN : t.land / (double) n, aborts);
                    }
                    Dismissal.dismissWhere(server, p -> p.level() == ctx.getLevel() && ctx.getBounds().inflate(4).contains(p.position()));
                    for (Trial t : trials) if (server.getPlayerList().getPlayerByName(t.lane.bot) != null) {
                        BotInput.remove(server.getPlayerList().getPlayerByName(t.lane.bot).getUUID());
                        GtBots.kill(server, t.lane.bot);
                    }
                    round[0]++;
                    if (round[0] >= rounds) {
                        io.github.noncontextual.playerecho.brain.control.nav.LeapOdds.standing = standingWas;
                        TerrainFixture.enabled = true;
                        finish(ctx);
                        return;
                    }
                    mark[0] = now;
                    phase[0] = 4;
                }
                default -> {
                    if (now - mark[0] >= 10) phase[0] = 0;
                }
            }
        });
    }

    private static Vec3 oddsStart(Trial t, int k) {
        return new Vec3(t.lane.ax + 0.5, Y0 + 1, t.lane.cz - (t.o.n() == 1 ? 0 : 1) + k + 0.5);
    }

    private static void restart(GameTestHelper ctx, MinecraftServer server, Trial t, Map<UUID, Trial> mine, long now) {
        t.out.clear();
        t.start = now;
        int k = 0;
        for (var e : mine.entrySet()) {
            if (e.getValue() != t) continue;
            ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
            if (p == null) continue;
            Vec3 a = ctx.absoluteVec(oddsStart(t, k++));
            p.teleportTo(ctx.getLevel(), a.x, a.y, a.z, java.util.Set.of(), -90f, 0f, false);
            p.setDeltaMovement(Vec3.ZERO);
            p.fallDistance = 0;
            p.setHealth(p.getMaxHealth());
            BotUnit u = NullArmy.unitOf(p);
            if (u != null) u.nav().plan.fails.clear();
        }
    }

    static void c2Reset() {
        io.github.noncontextual.playerecho.brain.control.nav.PathSearch.dropChecks = io.github.noncontextual.playerecho.brain.control.nav.PathSearch.dropReads = 0;
        io.github.noncontextual.playerecho.brain.control.nav.PathSearch.joinedCalls = io.github.noncontextual.playerecho.brain.control.nav.PathSearch.joinedCells = 0;
        io.github.noncontextual.playerecho.brain.control.nav.PathSearch.nearCalls = 0;
        io.github.noncontextual.playerecho.brain.control.nav.ReachCache.floods = io.github.noncontextual.playerecho.brain.control.nav.ReachCache.cells = io.github.noncontextual.playerecho.brain.control.nav.ReachCache.hits = 0;
    }

    /** BF1127 G2 C2 */
    static void c2Log(String tag, long soldierTicks) {
        double ss = soldierTicks / 20.0;
        log("%s soldierSeconds=%.0f dropChecks=%d dropWorldReads=%d (%.3f / soldier-s) joinedCalls=%d joinedCells=%d (%.2f calls, %.1f cells / soldier-s) of which search-goal %d; reachCache floods=%d cells=%d (%.1f / soldier-s) hits=%d", tag, ss,
                io.github.noncontextual.playerecho.brain.control.nav.PathSearch.dropChecks, io.github.noncontextual.playerecho.brain.control.nav.PathSearch.dropReads,
                io.github.noncontextual.playerecho.brain.control.nav.PathSearch.dropReads / Math.max(1, ss), io.github.noncontextual.playerecho.brain.control.nav.PathSearch.joinedCalls,
                io.github.noncontextual.playerecho.brain.control.nav.PathSearch.joinedCells, io.github.noncontextual.playerecho.brain.control.nav.PathSearch.joinedCalls / Math.max(1, ss),
                io.github.noncontextual.playerecho.brain.control.nav.PathSearch.joinedCells / Math.max(1, ss), io.github.noncontextual.playerecho.brain.control.nav.PathSearch.nearCalls,
                io.github.noncontextual.playerecho.brain.control.nav.ReachCache.floods, io.github.noncontextual.playerecho.brain.control.nav.ReachCache.cells,
                io.github.noncontextual.playerecho.brain.control.nav.ReachCache.cells / Math.max(1, ss), io.github.noncontextual.playerecho.brain.control.nav.ReachCache.hits);
    }

    private static void pin(GameTestHelper ctx, MinecraftServer server, List<Lane> lanes) {
        for (Lane l : lanes) {
            ServerPlayer b = server.getPlayerList().getPlayerByName(l.bot);
            if (b == null) continue;
            Vec3 a = ctx.absoluteVec(l.anchor());
            if (b.position().distanceToSqr(a) > 1e-4) b.snapTo(a);
            b.setOnGround(true);
            if (l.c.chase) b.setHealth(1024f);
        }
    }
}
