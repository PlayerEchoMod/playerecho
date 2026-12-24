package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan;
import io.github.noncontextual.playerecho.brain.skill.CartCounter;
import io.github.noncontextual.playerecho.brain.skill.style.AttackUtility;
import io.github.noncontextual.playerecho.brain.skill.web.WebPlacer;
import io.github.noncontextual.playerecho.brain.skill.web.WebPredict;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.IntUnaryOperator;
import java.util.function.Supplier;

/** 防锤两条网路线。只在一次俯冲决策时搜站位，摆脱网之前保留原先看到的落点。 */
public final class MaceWeb {
    private enum Phase { STEP, LANDING, FEET, HEAD, THROW, FLIGHT, STOCK }
    private final PlaceProbe probe;
    private final Supplier<BlockGrid> grid;
    private final PearlPlan.Terrain terrain;
    private final CartCounter cart;
    private final PearlPlan.ThrowTiming params;
    private final Map<String, List<WebPlacer.Offset>> shapes;
    private final ResolvedProfile profile;
    private final WebPlacer placer = new WebPlacer();
    private WebPredict.Landing landing;
    private PearlPlan.Pick pick;
    private Vec3 origin, line;
    private int target, x, y, z, gap, webs, pearls;
    private long deadline;
    private double sideX, sideZ;
    private Phase phase;
    private InvTxn stock;
    private UseAtom toss;
    private int selfNets, landingNets, counters;

    public MaceWeb(PlaceProbe probe, Supplier<BlockGrid> grid, PearlPlan.Terrain terrain, CartCounter cart, PearlPlan.ThrowTiming params,
                   ResolvedProfile profile, com.google.gson.JsonObject skill) {
        this.profile = profile;
        this.shapes = shapes(skill);
        this.probe = probe;
        this.grid = grid;
        this.terrain = terrain;
        this.cart = cart;
        this.params = params;
    }

    static Map<String, List<WebPlacer.Offset>> shapes(com.google.gson.JsonObject skill) {
        var all = new java.util.LinkedHashMap<String, List<WebPlacer.Offset>>();
        skill.getAsJsonObject("webShapes").entrySet().forEach(entry -> {
            List<WebPlacer.Offset> offsets = new ArrayList<>();
            for (var raw : entry.getValue().getAsJsonArray()) {
                var a = raw.getAsJsonArray();
                offsets.add(new WebPlacer.Offset(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt()));
            }
            if (!offsets.getFirst().equals(new WebPlacer.Offset(0, 0, 0))) throw new IllegalArgumentException(entry.getKey());
            all.put(entry.getKey(), List.copyOf(offsets));
        });
        return all;
    }

    private List<WebPlacer.Offset> shape(Snapshot s) {
        var prefs = profile.prefs("maceWebShape", Map.of());
        double best = 0;
        List<WebPlacer.Offset> result = List.of();
        for (var entry : shapes.entrySet()) {
            var cells = entry.getValue();
            long spare = deadline - s.tick - (long) cells.size() * (2 + gap);
            double weight = prefs.getOrDefault(entry.getKey(), 0.0);
            if (cells.size() > webs || spare < 0 || weight <= best) continue;
            boolean clear = true;
            for (var cell : cells) {
                int bx = landing.x() + cell.x(), by = landing.y() + cell.y(), bz = landing.z() + cell.z();
                if (probe.cell(bx, by, bz) != PlaceProbe.EMPTY || cell.y() == 0 &&
                        (probe.face(bx, by, bz, s.self.eye) == null || Vec3.horizontalDistance(s.self.pos, new Vec3(bx + 0.5, by, bz + 0.5)) < 0.85)) {
                    clear = false;
                    break;
                }
            }
            if (clear) { best = weight; result = cells; }
        }
        return result;
    }

    public int selfNets() { return selfNets; }
    public int landingNets() { return landingNets; }
    public int counters() { return counters; }
    public int counterCarts() { return cart.counterCarts(); }
    public boolean busy() { return phase != null; }

    boolean expired(long now) { return busy() && now > deadline; }

    public boolean protects(Snapshot s) {
        return (phase == Phase.FEET || phase == Phase.HEAD || phase == Phase.THROW || phase == Phase.FLIGHT)
                && s.tick <= deadline && !s.web.lava && s.web.feetWeb && atOrigin(s);
    }

    private boolean atOrigin(Snapshot s) {
        return Math.floor(s.self.pos.x()) == x && Math.floor(s.self.pos.y() + 0.01) == y && Math.floor(s.self.pos.z()) == z;
    }

    static double cost(double damage, int spare, double cost, double gain) {
        if (spare < 0) return Double.POSITIVE_INFINITY;
        return cost + (spare < 2 ? damage / (spare + 1) : 0) - gain;
    }

    static double score(Vec3 feet, Vec3 enemy, Vec3 line, double range, boolean roof, boolean rail, HabitView h) {
        double d = Vec3.horizontalDistance(feet, enemy);
        if (!rail || d < CartCounter.TRAP_DISTANCE || d > range) return Double.NEGATIVE_INFINITY;
        Vec3 delta = feet.sub(enemy);
        // 风弹再次起跳沿来向直追的通道，留出一格横向间隔。
        if (line.horizontalLength() > 0.05 && Math.abs(delta.x() * line.z() - delta.z() * line.x()) < line.horizontalLength())
            return Double.NEGATIVE_INFINITY;
        return (roof ? h.need("maceDef.web.roofBonus") : 0)
                - h.need("maceDef.web.distanceCost") * Math.abs(d - h.need("maceDef.web.preferredRange"));
    }

    private PearlPlan.Pick trace(SkillContext c, double yaw, double pitch) {
        Snapshot s = c.snap;
        var hit = PearlPlan.travelImpact(s.self.eye, s.self.projectileMotion, s.self.onGround, yaw, pitch, PearlPlan.visibleEnemies(s), terrain);
        if (hit == null || hit.entity() || !hit.top()) return null;
        Vec3 at = hit.support();
        if (!terrain.standable(at) || terrain.web(at) || terrain.lava(at) || Vec3.horizontalDistance(at, origin) < PearlPlan.WEB_MIN_MOVE) return null;
        boolean roof = terrain.raycast(at.add(new Vec3(0, 1.8, 0)), at.add(new Vec3(0, 4, 0))) != null;
        double score = score(at, landing.feet(), line, cart.setupRange(c), roof, true, c.habit);
        if (!Double.isFinite(score) || !cart.railFrom(s, at, landing.feet())) return null;
        return new PearlPlan.Pick(yaw, pitch, at, Vec3.horizontalDistance(at, landing.feet()), score);
    }

    private PearlPlan.Pick position(SkillContext c) {
        Vec3 eye = c.snap.self.eye;
        PearlPlan.Pick best = null;
        double preferred = c.habit.need("maceDef.web.preferredRange");
        for (int i = 0; i < 24; i++) {
            double a = (i % 8) * Math.PI / 4;
            double radius = Math.clamp(preferred + (i < 8 ? 0 : i < 16 ? 1.5 : -1), CartCounter.TRAP_DISTANCE, CartCounter.TRAP_RANGE);
            Vec3 offset = new Vec3(Math.cos(a) * radius, 0, Math.sin(a) * radius);
            Vec3 to = landing.feet().add(offset).sub(eye);
            double pitch = Ballistics.pearlPitch(to.horizontalLength(), to.y() + Ballistics.PEARL_EYE_DROP, 0, 0);
            if (!Double.isFinite(pitch)) continue;
            var candidate = trace(c, Ballistics.yawTo(to.x(), to.z()), pitch);
            if (candidate != null && (best == null || candidate.score() > best.score())) best = candidate;
        }
        return best;
    }

    /** 俯冲由 MaceWatch 独立触发，普通落点网仍由 WebPlay 判命中。 */
    void offer(MaceDefence.Eval e, SkillContext c, int eta, double damage, double dx, double dz,
               IntUnaryOperator turn, Map<String, Double> feasible, Map<String, Double> hurt) {
        Snapshot s = c.snap;
        HabitView h = c.habit;
        if (!s.self.onGround || eta <= 0 || !s.inv.has(ItemIds.COBWEB) || !probe.placeAllowed()
                || h.need("webPlay.use") <= 0) return;
        var b = e.b0();
        line = b == null ? MaceWatch.velocity(e.v()) : new Vec3(b.vx(), b.vy(), b.vz());
        Vec3 pos = b == null ? e.v().pos : new Vec3(b.x(), b.y(), b.z());
        landing = WebPredict.land(pos, line, false, grid.get());
        if (landing == null) return;
        origin = s.self.pos;
        target = e.v().id;
        x = (int) Math.floor(origin.x());
        y = (int) Math.floor(origin.y() + 0.01);
        z = (int) Math.floor(origin.z());
        sideX = dx;
        sideZ = dz;
        gap = (int) h.required("inv.stepGap");
        webs = s.inv.count(ItemIds.COBWEB);
        int fetch = s.inv.ready(ItemIds.COBWEB) ? 0 : Fetch.ticks(h);
        int aim = turn.applyAsInt((int) Math.ceil(Math.abs(90 - s.self.pitch)));
        boolean reuse = s.web.feetWeb;
        int spare = eta - fetch - aim - (reuse ? 1 : 3 + gap) - (MaceDefence.releaseFirst(s) ? 1 : 0);
        if (h.required("maceDef.response.web") > 0 && !s.web.lava && !s.web.headWeb
                && spare >= 0 && webs >= (reuse ? 1 : 2) && cart.canCounter(c)
                && s.inv.has(ItemIds.PEARL) && !s.self.itemCooldowns.containsKey(ItemIds.PEARL)
                && s.self.hp + s.self.absorption > FallRescue.pearlDamage(s.descend)
                && probe.cell(x, y, z) == (reuse ? PlaceProbe.WEB : PlaceProbe.EMPTY) && probe.cell(x, y + 1, z) == PlaceProbe.EMPTY
                && probe.face(x, reuse ? y + 1 : y, z, s.self.eye) != null && (pick = position(c)) != null) {
            double gain = h.need("maceDef.web.counterGain") * AttackUtility.cartBurst(s, landing.feet(), 1, eta);
            feasible.put("web", 1.0);
            hurt.put("web", cost(damage, spare, FallRescue.pearlDamage(s.descend), gain));
        }
        int left = eta - fetch - aim - MaceDefence.moveTicks(0.85, s) - 1;
        if (h.required("maceDef.response.landingWeb") > 0 && left >= 0 && line.horizontalLength() > 0.05
                && MaceDefence.safeAhead(s, dx, dz) && placeable(s, landing)) {
            feasible.put("landingWeb", 1.0);
            hurt.put("landingWeb", cost(damage, left, 0, 0));
        }
    }

    private boolean placeable(Snapshot s, WebPredict.Landing at) {
        return probe.cell(at.x(), at.y(), at.z()) == PlaceProbe.EMPTY
                && probe.face(at.x(), at.y(), at.z(), s.self.eye) != null;
    }

    void start(SkillContext c, boolean self, int eta) {
        deadline = c.snap.tick + eta;
        cart.positioning(true);
        placer.stepGap(gap);
        phase = !self ? Phase.STEP : c.snap.web.feetWeb ? Phase.HEAD : Phase.FEET;
        if (self) {
            placer.start(c.snap, x, phase == Phase.HEAD ? y + 1 : y, z, false, 0, eta, c.fails, params.failTicks());
            if (phase == Phase.FEET) placer.queue(shapes.get("double"));
        }
    }

    void reset() {
        phase = null;
        stock = null;
        placer.reset();
        cart.positioning(false);
    }

    String moveItem(Snapshot s) {
        if (s.tick > deadline) return null;
        if (phase == Phase.THROW) return Fetch.need(s, ItemIds.PEARL);
        if (phase == Phase.STEP) return Fetch.need(s, ItemIds.COBWEB);
        return placer.moveItem(s);
    }

    private void step(SkillRun run, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        Vec3 offset = s.self.pos.sub(origin);
        if (offset.x() * sideX + offset.z() * sideZ < 0.85
                || Math.hypot(s.self.pos.x() - landing.x() - 0.5, s.self.pos.z() - landing.z() - 0.5) < 0.85) {
            Vec3 at = s.self.eye.add(new Vec3(sideX * 8, 0, sideZ * 8));
            out.submit(Intent.of(run).put(Channel.LOOK, Aim.steady(at)).put(Channel.MOVE_PLANAR, new Move(1, 0))
                    .put(Channel.SPRINT, true).put(Channel.MOUSE_R, Button.RELEASE));
            return;
        }
        for (var v : s.threats) if (v.id == target && v.visible && !v.onGround && MaceWatch.velocity(v).y() < 0) {
            Vec3 velocity = MaceWatch.velocity(v);
            var body = DiveForecast.observed(v.pos.x(), v.pos.y(), v.pos.z(), velocity.x(), velocity.y(), velocity.z(), v.gliding);
            var update = WebPredict.land(v.pos, new Vec3(body.vx(), body.vy(), body.vz()), false, grid.get());
            if (update != null) landing = update;
            break;
        }
        var cells = shape(s);
        if (cells.isEmpty()) { reset(); return; }
        phase = Phase.LANDING;
        placer.start(s, landing.x(), landing.y(), landing.z(), false, 0, (int) (deadline - s.tick), c.fails, params.failTicks());
        placer.queue(cells);
    }

    void tick(SkillRun run, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        if (expired(s.tick) || !probe.placeAllowed() || s.combatDefendOnly && phase == Phase.STOCK) { reset(); return; }
        if ((phase == Phase.FEET || phase == Phase.HEAD) && (!atOrigin(s) || s.web.lava
                || phase == Phase.HEAD && !s.web.feetWeb)) { reset(); return; }
        if (phase == Phase.STEP) step(run, c, out);
        if (phase == Phase.STEP || phase == null) return;
        if (phase == Phase.FEET || phase == Phase.HEAD || phase == Phase.LANDING) {
            // 接下一格或珍珠时不在两步之间切回旧手位。
            placer.tick(s, run, it -> { if (placer.aiming()) out.submit(it); }, probe);
            if (placer.aiming()) return;
            if (!placer.placed() || probe.cell(placer.x(), placer.y(), placer.z()) != PlaceProbe.WEB || s.inv.count(ItemIds.COBWEB) >= webs) {
                reset();
                return;
            }
            webs = s.inv.count(ItemIds.COBWEB);
            if (phase == Phase.LANDING && placer.x() == landing.x() && placer.y() == landing.y() && placer.z() == landing.z()) landingNets++;
            if (placer.advance(s, probe, (int) (deadline - s.tick), c.fails, params.failTicks())) {
                if (phase == Phase.FEET) phase = Phase.HEAD;
                return;
            }
            if (phase != Phase.HEAD) { reset(); return; }
            if (!s.web.trapped) { reset(); return; }
            selfNets++;
            phase = Phase.THROW;
            pearls = s.inv.count(ItemIds.PEARL);
            if (trace(c, pick.yaw(), pick.pitch()) == null) pick = position(c);
            if (pick == null) { reset(); return; }
            deadline = s.tick + params.pearlAimPatience();
            toss = UseAtom.toss(ItemIds.PEARL, v -> -v.inv.count(ItemIds.PEARL), params.clickGap(), null);
            if (!s.inv.ready(ItemIds.PEARL)) return;
        }
        if (phase == Phase.THROW) {
            if (s.inv.count(ItemIds.PEARL) < pearls) {
                phase = Phase.FLIGHT;
                deadline = s.tick + params.flight();
            } else {
                if (!s.web.trapped || s.self.itemCooldowns.containsKey(ItemIds.PEARL)) { reset(); return; }
                boolean aligned = s.inv.slotOf(ItemIds.PEARL) == s.inv.selected
                        && Angles.absDiffWithOffset(s.self.yaw, pick.yaw()) <= params.aimTol()
                        && Math.abs(s.self.pitch - pick.pitch()) <= params.aimTol()
                        && trace(c, s.self.yaw, s.self.pitch) != null;
                Intent it = toss.tick(s, run, () -> ItemIds.PEARL, aligned);
                if (it == null) { reset(); return; }
                Vec3 look = s.self.eye.add(Ballistics.direction(pick.yaw(), pick.pitch()).scale(8));
                out.submit(it.put(Channel.LOOK, Aim.steady(look)).put(Channel.MOVE_PLANAR, Move.NONE).put(Channel.MOUSE_L, Button.RELEASE));
                return;
            }
        }
        if (phase == Phase.FLIGHT) {
            if (!s.self.onGround || s.web.trapped || Vec3.horizontalDistance(origin, s.self.pos) < PearlPlan.WEB_MIN_MOVE) {
                out.submit(Intent.of(run).put(Channel.MOVE_PLANAR, Move.NONE).put(Channel.MOUSE_R, Button.RELEASE));
                return;
            }
            if (!cart.canCounter(c) || !Double.isFinite(score(s.self.pos, landing.feet(), line, cart.setupRange(c), false,
                    cart.railFrom(s, s.self.pos, landing.feet()), c.habit))) { reset(); return; }
            phase = Phase.STOCK;
            stock = Fetch.bundle(s, ItemIds.RAIL, ItemIds.TNT_CART, ItemIds.FLINT);
        }
        if (stock != null && !stock.finished()) {
            out.submit(Intent.of(run).put(Channel.HOTBAR, stock).put(Channel.MOUSE_L, Button.RELEASE).put(Channel.MOUSE_R, Button.RELEASE));
            return;
        }
        if (s.inv.slotOf(ItemIds.RAIL) >= 0 && s.inv.slotOf(ItemIds.TNT_CART) >= 0 && s.inv.slotOf(ItemIds.FLINT) >= 0) {
            cart.counter(c, target);
            counters++;
        }
        reset();
    }
}
