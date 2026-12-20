package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.UnitFixtures;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.ElytraNet;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.dev.DescendLog;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.mobility.Descend;
import io.github.noncontextual.playerecho.mixin.LivingEntityAccessor;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Input;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/** Only this replay fixture: immutable initial identities, no planning or terrain observations. */
final class ReplayTowerDiagnostics {
    private static final class Bot {
        final UUID id;
        final String name, scene;
        final int index;
        ServerPlayer body;
        long joined = -1, died = -1, missing = -1, firstMissing = -1, missingTicks, below = -1, landed = -1, sameSince;
        int replacements, missingEvents;
        String signature, damage = "-";
        net.minecraft.world.phys.Vec3 lastPos;
        Tail tail;
        Bot(int index, String name, String scene, UUID id) { this.index = index; this.name = name; this.scene = scene; this.id = id; }
    }

    private record TailState(String life, String presence, boolean below, boolean ground, boolean glide, String flight,
                             UUID owner, int squad, int sequence, CommandLayer.Mode mode) {
        boolean sameTask(TailState previous) {
            return previous != null && Objects.equals(life, previous.life) && Objects.equals(owner, previous.owner)
                    && squad == previous.squad && sequence == previous.sequence && mode == previous.mode;
        }
    }

    private static final class Tail {
        TailState previous;
        String lastAirMove;
        long lastAirTick = -1, firstDownContact = -1, firstSettled = -1;
        int settledTicks;
    }

    private static final boolean TRACE_GO_AROUND = Boolean.getBoolean("playerecho.towerGoAround");
    private static final boolean TRACE_TAKEOFF = Boolean.getBoolean("playerecho.towerTakeoff");
    private static final int TAKEOFF_TICKS = 30, TAKEOFF_CYCLES = 4;
    private final GameTestHelper ctx;
    private final Map<UUID, Bot> bots = new LinkedHashMap<>();
    private UUID takeoffSubject;
    private long takeoffStarted = Long.MIN_VALUE, takeoffFirstFrame;
    private int takeoffCycles;
    private boolean takeoffWindow;

    private record WalkState(List<?> path, int pathIdx, Vec3 toAtSample, Vec3 exit, Vec3 exitLand,
                             long phaseAt, long started, double startY, boolean standing, boolean takeoff) {}

    /** Copy the committed path only; do not consume the walker's waypoint loop. */
    private static WalkState walkState(BotUnit u, Descend d) {
        if (d == null || !"WALK".equals(d.phaseName())) return null;
        var probe = BrainProbe.of(u);
        List<?> path = List.copyOf(probe.legacy("shadow.descend.path", List.class));
        int index = probe.legacy("shadow.descend.pathIdx", Integer.class);
        Vec3 exit = probe.legacy("shadow.descend.exit", Vec3.class);
        Vec3 to = index < path.size() ? (Vec3) path.get(index) : exit;
        return new WalkState(path, index, to, exit, probe.legacy("shadow.descend.exitLand", Vec3.class),
                probe.legacy("shadow.descend.phaseAt", Long.class), probe.legacy("shadow.descend.started", Long.class),
                probe.legacy("shadow.descend.startY", Double.class), probe.legacy("shadow.descend.standing", Boolean.class),
                probe.legacy("shadow.descend.takeoff", Boolean.class));
    }

    ReplayTowerDiagnostics(GameTestHelper ctx, List<String> names, List<String> sceneNames) {
        this.ctx = ctx;
        Map<String, UUID> queued = queuedIds(ctx);
        var manager = ctx.getLevel().getServer().getPlayerList();
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            var p = manager.getPlayerByName(name);
            UUID id = p == null ? queued.get(name) : p.getUUID();
            if (id == null || bots.putIfAbsent(id, new Bot(i, name, sceneNames.get(i), id)) != null)
                throw error(ctx, "AC-REPLAY-TOWER diagnostic identity capture failed index=%d name=%s uuid=%s", i, name, id);
            if (TRACE_TAKEOFF && i == 7) takeoffSubject = id;
            log("AC-REPLAY-TOWER INIT index=%d scene=%s name=%s uuid=%s", i, sceneNames.get(i), name, id);
        }
    }

    /** Read the UUID chosen by the real spawn, including players not joined yet; never resolve names online. */
    private static Map<String, UUID> queuedIds(GameTestHelper ctx) {
        try {
            var field = io.github.noncontextual.playerecho.army.BotSpawning.class.getDeclaredField("JOINS");
            field.setAccessible(true);
            Map<String, UUID> out = new TreeMap<>();
            for (Object job : (Collection<?>) field.get(null)) {
                var name = job.getClass().getDeclaredMethod("name");
                var id = job.getClass().getDeclaredMethod("id");
                name.setAccessible(true); id.setAccessible(true);
                out.put(((String) name.invoke(job)).toLowerCase(java.util.Locale.ROOT), (UUID) id.invoke(job));
            }
            return out;
        } catch (ReflectiveOperationException e) {
            throw error(ctx, "AC-REPLAY-TOWER cannot read queued diagnostic identities: %s", e);
        }
    }

    void observe(long frame, double downY) {
        var manager = ctx.getLevel().getServer().getPlayerList();
        for (Bot b : bots.values()) {
            var p = manager.getPlayer(b.id);
            if (p != null) {
                if (TRACE_GO_AROUND && b.index >= 7 && b.index <= 9) {
                    var trace = UnitFixtures.observeGoAround(p, ctx.getLevel().getServer().getTickCount());
                    if (trace != null) log("AC-REPLAY-TOWER GO-AROUND frameObserved=%d uuid=%s index=%d %s",
                            frame,b.id,b.index,trace);
                }
                if (b.body == null) b.joined = frame;
                else if (b.body != p) b.replacements++;
                b.body = p;
                b.missing = -1;
                if (p.getHealth() > 0 && p.level() == ctx.getLevel() && ctx.relativeVec(p.position()).y < downY) {
                    if (b.below < 0) b.below = frame;
                    if (p.onGround() && b.landed < 0) b.landed = frame;
                }
            } else if (b.joined >= 0) {
                if (b.missing < 0) {
                    b.missing = frame;
                    b.missingEvents++;
                    if (b.firstMissing < 0) b.firstMissing = frame;
                }
                b.missingTicks++;
            }
            if (b.body != null && b.body.getHealth() <= 0 && b.died < 0) {
                b.died = frame;
                b.damage = String.valueOf(b.body.getLastDamageSource());
            }
        }
    }

    void observeTail(long t, double downY, UUID leader, boolean terminal) {
        observeTakeoff(t);
        var world = ctx.getLevel();
        var manager = world.getServer().getPlayerList();
        int tracked = 0, contacted = 0, settled = 0, settledNow = 0;
        for (Bot b : bots.values()) {
            if (t > 1600 && b.tail == null) continue;
            var p = manager.getPlayer(b.id);
            boolean liveHere = p != null && p.isAlive() && !p.isRemoved() && p.level() == world;
            boolean below = liveHere && ctx.relativeVec(p.position()).y < downY;
            boolean ground = liveHere && p.onGround(), glide = liveHere && p.isFallFlying();
            if (t == 1600) {
                if (below && ground && !glide) continue;
                b.tail = new Tail();
            }
            Tail tail = b.tail;
            tracked++;
            var u = liveHere ? NullArmy.unitOf(p) : null;
            var order = u == null ? null : u.order();
            var in = liveHere ? BotInput.of(p) : null;
            String flight = flightControl(u, p, in);
            String presence = p == null ? "offline" : p.isRemoved() ? "removed" : !p.isAlive() ? "dead" : liveHere ? "here" : "other-world";
            var state = new TailState(u == null ? null : u.incarnation, presence, below, ground, glide, flight,
                    u == null ? null : u.owner, u == null ? -1 : u.heardSquad, u == null ? -1 : u.heardSeq,
                    order == null ? null : order.mode());
            if (below && ground && !glide && tail.firstDownContact < 0) tail.firstDownContact = t;
            boolean atFollow = below && ground && !glide && flight.isEmpty() && leader.equals(state.owner())
                    && state.mode() == CommandLayer.Mode.FOLLOW && atFollowSpot(p, order);
            if (!state.sameTask(tail.previous)) tail.settledTicks = 0;
            tail.settledTicks = atFollow ? tail.settledTicks + 1 : 0;
            boolean justSettled = tail.firstSettled < 0 && tail.settledTicks == 20;
            if (justSettled) tail.firstSettled = t;
            if (tail.firstDownContact >= 0) contacted++;
            if (tail.firstSettled >= 0) settled++;
            if (tail.settledTicks >= 20) settledNow++;
            if (liveHere && !ground) {
                tail.lastAirMove = in.moveBy;
                tail.lastAirTick = t;
            }
            if (terminal || justSettled || !state.equals(tail.previous)) {
                log("AC-REPLAY-TOWER TAIL t=%d index=%d uuid=%s from=%s to=%s lastAirMove=%s@%d currentMove=%s pos=%s order=%s firstDownContact=%d firstSettled=%d settledTicks=%d",
                        t, b.index, b.id, tail.previous, state, tail.lastAirMove, tail.lastAirTick, in == null ? "-" : in.moveBy,
                        liveHere ? ctx.relativeVec(p.position()) : "-", order,
                        tail.firstDownContact, tail.firstSettled, tail.settledTicks);
                tail.previous = state;
            }
        }
        if (t == 1600 || terminal) log("AC-REPLAY-TOWER TAIL TOTAL t=%d tracked=%d downContact=%d followed=%d followingNow=%d",
                t, tracked, contacted, settled, settledNow);
    }

    private void observeTakeoff(long t) {
        if (takeoffSubject == null || (!takeoffWindow && takeoffCycles >= TAKEOFF_CYCLES)) return;
        var world = ctx.getLevel();
        var server = world.getServer();
        var p = server.getPlayerList().getPlayer(takeoffSubject);
        if (p == null || !p.isAlive() || p.level() != world) {
            if (takeoffWindow) log("AC-REPLAY-TOWER TAKEOFF t=%d cycle=%d body unavailable", t, takeoffCycles);
            takeoffWindow = false;
            return;
        }
        var u = NullArmy.unitOf(p);
        var shadow = u == null ? null : u.shadow;
        var d = shadow == null ? null : shadow.descend;
        boolean attempting = d != null && d.active() && d.method() == Descend.Method.ELYTRA
                && BrainProbe.legacyOf(d, "takeoff", Boolean.class);
        long started = attempting ? BrainProbe.legacyOf(d, "started", Long.class) : Long.MIN_VALUE;
        if (attempting && started != takeoffStarted && takeoffCycles < TAKEOFF_CYCLES) {
            takeoffStarted = started;
            takeoffFirstFrame = t;
            takeoffWindow = true;
            takeoffCycles++;
        }
        if (!takeoffWindow) return;

        BotInput input = BotInput.of(p);
        var report = BotInput.report(p);
        var snap = shadow == null ? null : shadow.snap;
        var chest = p.getItemBySlot(EquipmentSlot.CHEST);
        var hand = p.getMainHandItem();
        log("AC-REPLAY-TOWER TAKEOFF t=%d cycle=%d serverTick=%d started=%d method=%s phase=%s phaseAt=%s openDelay=%s pressCount=%s plannedPulse=%s snapshot=%s",
                t, takeoffCycles, server.getTickCount(), takeoffStarted, d == null ? "-" : d.method(), d == null ? "-" : d.phaseName(),
                d == null ? "-" : BrainProbe.legacyOf(d, "phaseAt", Long.class),
                d == null ? "-" : BrainProbe.legacyOf(d, "openDelay", Integer.class),
                d == null ? "-" : BrainProbe.legacyOf(d, "count", Integer.class),
                d == null ? "-" : BrainProbe.legacyOf(d, "jumpHeld", Boolean.class),
                snap == null ? "-" : "tick=" + snap.tick + " ground=" + snap.self.onGround + " vy=" + snap.self.vel.y()
                        + " glide=" + snap.self.gliding + " chest=" + snap.self.chestSlot);
        log("AC-REPLAY-TOWER TAKEOFF INPUT t=%d cycle=%d pos=%s vel=%s headTick=%d moveBy=%s jumpBy=%s requested=%s sent=%s native=%s yaw=%.3f pitch=%.3f ground=%s glide=%s canGlideNow=%s standLock=%s climbing=%s touchingWater=%s abilityFlying=%s selected=%d hand=%s chest=%s chestDamage=%d selectResult=%s useResult=%s usedItem=%s",
                t, takeoffCycles, ctx.relativeVec(p.position()), p.getDeltaMovement(), BrainProbe.legacyOf(input, "headTick", Integer.class),
                input.moveBy, input.jumpBy, input.frame(), BrainProbe.legacyOf(input, "lastPlayerInput", Input.class),
                p.getLastClientInput(), p.getYRot(), p.getXRot(), p.onGround(), p.isFallFlying(),
                ((LivingEntityAccessor) p).fakesoldiers$canGlide(), input.standLock, p.onClimbable(), p.isInWater(), p.getAbilities().flying,
                p.getInventory().getSelectedSlot(), hand.getItem(), chest.getItem(), chest.getDamageValue(), report.select, report.use, report.consumed);
        if (!attempting || started != takeoffStarted || t - takeoffFirstFrame + 1 >= TAKEOFF_TICKS) takeoffWindow = false;
    }

    private static boolean atFollowSpot(ServerPlayer p, CommandLayer.Order order) {
        Vec3 goal = order.dest();
        return goal != null && Math.abs(p.getY() - goal.y()) < .1
                && Math.hypot(p.getX() - goal.x(), p.getZ() - goal.z()) <= (order.move() ? 1 : 3);
    }

    private static String flightControl(BotUnit u, ServerPlayer p, BotInput in) {
        if (in == null) return "";
        var owners = new StringBuilder();
        if (in.netActive || ElytraNet.active(p)) owners.append("net ");
        var shadow = u == null ? null : u.shadow;
        if (shadow == null) return owners.toString();
        if (shadow.descend != null && shadow.descend.active()) owners.append("descend ");
        var pack = shadow.mace;
        if (pack.lift.active()) owners.append("followLift ");
        if (pack.continuation().active()) owners.append("continuation ");
        if (pack.recovery.owned()) owners.append("recovery ");
        if (pack.slot.airRunning()) owners.append("engage ");
        if (pack.escape.busy()) owners.append("escape ");
        return owners.toString();
    }

    void sample(long t, double downY, double deckY, boolean terminal) {
        long frame = ctx.getTick();
        var world = ctx.getLevel();
        long now = world.getServer().getTickCount();
        var bounds = ctx.getBounds().inflate(200, 400, 200);
        Map<String, Integer> counts = new TreeMap<>();
        Map<String, DescendLog.Entry> outcomes = new TreeMap<>();
        synchronized (DescendLog.ENTRIES) {
            for (var e : DescendLog.ENTRIES) outcomes.put(e.bot().toLowerCase(java.util.Locale.ROOT), e);
        }
        for (Bot b : bots.values()) {
            var p = world.getServer().getPlayerList().getPlayer(b.id);
            String fate;
            if (p == null) fate = b.died >= 0 ? "DEAD" : b.body != null && b.body.isRemoved() ? "REMOVED" : b.joined < 0 ? "UNJOINED" : "MISSING";
            else if (p.getHealth() <= 0) fate = "DEAD";
            else if (p.isRemoved()) fate = "REMOVED";
            else if (p.level() != world) fate = "OTHER_WORLD";
            else if (!bounds.contains(p.position())) fate = "OUTSIDE";
            else {
                double y = ctx.relativeVec(p.position()).y;
                fate = y < downY ? p.onGround() ? "DOWN_GROUND" : "DOWN_AIR" : y > deckY ? "DECK" : "MID";
            }
            counts.merge(fate, 1, Integer::sum);
            BotUnit u = p == null ? null : NullArmy.unitOf(p);
            var s = u == null || u.shadow == null ? null : u.shadow.snap;
            var d = u == null || u.shadow == null ? null : u.shadow.descend;
            WalkState walk = walkState(u, d);
            BotInput in = p == null ? null : BotInput.of(p);
            String nav = u == null ? "-" : u.nav().descendWish.descendDebug((int) now);
            String control = u == null ? "unit=-" : "need=" + (s == null ? "-" : s.need) + " branch=" + u.followBranch
                    + " owner=" + in.moveBy + " leg=" + in.leg + " wanted=" + u.nav().descendWish.descendWanted((int) now, p)
                    + " active=" + (d == null ? "-" : d.active()) + " method=" + (d == null ? "-" : d.method())
                    + " phase=" + (d == null ? "-" : d.phaseName()) + " noMethod=" + (d == null ? "-" : d.noMethod())
                    + " nav={" + nav + "}";
            String signature = fate + '/' + b.replacements + '/' + b.missingEvents + '/' + b.died + '/' + b.landed
                    + '/' + (s == null ? "-" : s.need) + '/' + (in == null ? "-" : in.moveBy + "/" + in.leg)
                    + '/' + (d == null ? "-" : d.active() + "/" + d.method() + "/" + d.phaseName() + "/" + d.noMethod())
                    + '/' + nav.contains("search=true") + '/' + nav.contains("path=true")
                    + '/' + walk + (walk == null ? "" : "/" + p.getLastClientInput() + '/' + p.getYRot() + '/' + p.horizontalCollision);
            boolean changed = !signature.equals(b.signature);
            if (changed) b.sameSince = t;
            if (terminal || changed || t % 100 == 0 && !fate.startsWith("DOWN_")) {
                net.minecraft.world.phys.Vec3 pos = p == null ? b.lastPos : p.position();
                net.minecraft.world.phys.Vec3 delta = pos == null || b.lastPos == null ? net.minecraft.world.phys.Vec3.ZERO : pos.subtract(b.lastPos);
                String facts = s == null ? "snapshot=-" : "age=" + (now - s.tick) + " probed=" + s.descend.probed
                        + " exit=" + s.descend.hasExit + '/' + s.descend.path.size() + " exitY=" + s.descend.exitLandY
                        + " pearl=" + s.descend.hasPearl + '/' + s.descend.pearlTicks + " ownPearls=" + s.self.ownPearls
                        + " groundY=" + s.descend.groundY + " safe=" + s.descend.safeAt + " blocked=" + s.descend.aheadBlocked
                        + " wings=" + s.descend.elytraUsable + " rockets=" + s.descend.fireworks + " pearls=" + s.inv.count("minecraft:ender_pearl");
                String walkFacts = walk == null ? "-" : walk + " decisionTick=" + (s == null ? "-" : s.tick)
                        + " phaseAge=" + (s == null ? "-" : s.tick - walk.phaseAt());
                String input = in == null ? "-" : "request=" + in.frame() + " native=" + p.getLastClientInput()
                        + " appliedForward=" + in.appliedForward + " forwardSpeed=" + p.zza + " sidewaysSpeed=" + p.xxa
                        + " actualYaw=" + p.getYRot() + " actualPitch=" + p.getXRot() + " horizontalCollision=" + p.horizontalCollision
                        + (p.isFallFlying() || "OUTSIDE".equals(fate) || ElytraNet.active(p) ? " netActive=" + in.netActive + " net={" + ElytraNet.describe(p) + '}' : "");
                log("AC-REPLAY-TOWER COHORT t=%d frame=%d uuid=%s index=%d name=%s scene=%s fate=%s pos=%s delta20=%s vel=%s hp=%s ground=%s glide=%s sameFor=%d joined=%d below=%d landed=%d died=%d missing=%d firstMissing=%d missingEvents=%d missingTicks=%d bodies=%d damage=%s lastOutcome=%s | %s | %s | holds=%s hangs=%s crowd=%s takeoffs=%s | walk={%s} input={%s}",
                        t, frame, b.id, b.index, b.name, b.scene, fate, pos == null ? "-" : ctx.relativeVec(pos), delta,
                        p == null ? "-" : p.getDeltaMovement(), p == null ? "-" : p.getHealth(), p == null ? "-" : p.onGround(),
                        p == null ? "-" : p.isFallFlying(), t - b.sameSince, b.joined, b.below, b.landed, b.died, b.missing,
                        b.firstMissing, b.missingEvents, b.missingTicks, b.replacements, b.damage, outcomes.get(b.name),
                        control, facts, in == null ? "-" : in.ledge.holds, in == null ? "-" : in.ledge.hangs,
                        in == null ? "-" : in.crowdGuard, in == null ? "-" : in.ledge.takeoffs, walkFacts, input);
            }
            if (p != null) b.lastPos = p.position();
            b.signature = signature;
        }
        if (terminal || t % 100 == 0) log("AC-REPLAY-TOWER COHORT TOTAL t=%d initial=%d accounted=%d states=%s", t, bots.size(), counts.values().stream().mapToInt(Integer::intValue).sum(), counts);
    }
}
