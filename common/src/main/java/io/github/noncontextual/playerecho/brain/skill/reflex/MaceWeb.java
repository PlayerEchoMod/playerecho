package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan;
import io.github.noncontextual.playerecho.brain.skill.CartCounter;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import io.github.noncontextual.playerecho.brain.skill.style.Opening;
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
    private int target, x, y, z, gap, webs, pause, spare;
    private boolean cartReady;
    private long deadline;
    private double sideX, sideZ;
    private Phase phase;
    private InvTxn stock;
    private ItemUse toss;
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

    /** 放得下、来得及的形状里，多拦的那几下减去多用的网最值的 */
    private List<WebPlacer.Offset> shape(Snapshot s, HabitView h) {
        var prefs = profile.prefs("maceWebShape");
        Snapshot.EnemyView foe = foe(s);
        double best = Double.NEGATIVE_INFINITY, fee = NeedLayer.Table.get().prefCost();
        double steer = Ballistics.airSteer((int) (deadline - s.tick), true);
        List<WebPlacer.Offset> result = List.of();
        for (var entry : shapes.entrySet()) {
            var cells = entry.getValue();
            if (cells.size() > webs || deadline - s.tick - (long) cells.size() * (2 + gap) < 0) continue;
            boolean clear = true;
            int floor = 0;
            for (var cell : cells) {
                int bx = landing.x() + cell.x(), by = landing.y() + cell.y(), bz = landing.z() + cell.z();
                if (cell.y() == 0) floor++;
                if (probe.cell(bx, by, bz) != PlaceProbe.EMPTY || cell.y() == 0 &&
                        (probe.face(bx, by, bz, s.self.eye) == null || Vec3.horizontalDistance(s.self.pos, new Vec3(bx + 0.5, by, bz + 0.5)) < 0.85)) {
                    clear = false;
                    break;
                }
            }
            if (!clear) continue;
            double held = foe == null ? 0 : caught(floor, steer)
                    * Opening.afterLanding(s, foe, landing.feet(), s.self.pos, deadline - s.tick, cells.size() - floor + 1, h);
            double value = held - cells.size() * NeedValue.cost(s, ItemIds.COBWEB)
                    - WeightedChoice.prefCost(prefs.getOrDefault(entry.getKey(), 0.0), 1, fee);
            if (value > best) { best = value; result = cells; }
        }
        return result;
    }

    /** 他落地前还能横着挪 steer 格，铺了 floor 格地面网，碰得到网的份额 */
    static double caught(int floor, double steer) {
        double body = 1 + 2 * Ballistics.BODY_HALF_WIDTH;
        return Math.min(1, body * (body + floor - 1) / (Math.PI * steer * steer));
    }

    private Snapshot.EnemyView foe(Snapshot s) {
        for (var v : s.locatedEnemies()) if (v.id == target) return v;
        return null;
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

    /** NETLAND1226 */
    double late() { return late(spare); }

    // CONTACT1228
    static double late(int spare) { return spare <= 0 ? 1 : 0; }
    int pause() { return pause; }

    private boolean mine(Vec3 feet) {
        double reach = 0.5 + Ballistics.BODY_HALF_WIDTH;
        return Math.abs(feet.x() - x - 0.5) < reach && Math.abs(feet.z() - z - 0.5) < reach;
    }

    private double range(SkillContext c) {
        return cartReady ? cart.setupRange(c) : CartCounter.TRAP_RANGE;
    }

    private boolean rail(Snapshot s, Vec3 at) {
        return !cartReady || cart.railFrom(s, at, landing.feet());
    }

    /** 珍珠落在这里网车够得着他，又不在他风弹再跳直追的那条线上（隔一格） */
    static boolean clear(Vec3 feet, Vec3 enemy, Vec3 line, double range, boolean rail) {
        double d = Vec3.horizontalDistance(feet, enemy);
        if (!rail || d < CartCounter.TRAP_DISTANCE || d > range) return false;
        Vec3 delta = feet.sub(enemy);
        return !(line.horizontalLength() > 0.05 && Math.abs(delta.x() * line.z() - delta.z() * line.x()) < line.horizontalLength());
    }

    /** 这样扔珍珠的落点；落不稳、挪不开、反打够不着的为 null */
    private Vec3 trace(SkillContext c, double yaw, double pitch) {
        Snapshot s = c.snap;
        var hit = PearlPlan.travelImpact(s.self.eye, s.self.projectileMotion, s.self.onGround, yaw, pitch, PearlPlan.knownEnemies(s), terrain);
        if (hit == null || hit.entity() || !hit.top()) return null;
        Vec3 at = hit.support();
        if (!terrain.standable(at) || terrain.web(at) || terrain.lava(at) || Vec3.horizontalDistance(at, origin) < PearlPlan.WEB_MIN_MOVE) return null;
        return clear(at, landing.feet(), line, range(c), true) && rail(s, at) ? at : null;
    }

    /** 够得着他的三圈里，哪一圈接着打他最值；一样值就站远一圈 */
    private PearlPlan.Pick position(SkillContext c, int eta) {
        Vec3 eye = c.snap.self.eye;
        Snapshot.EnemyView foe = mine(landing.feet()) ? foe(c.snap) : null;
        PearlPlan.Pick best = null;
        for (int ring = 0; ring < 3; ring++) {
            double radius = CartCounter.TRAP_DISTANCE + (ring + 1) * CartCounter.STEP_KILL / 4;
            for (int i = 0; i < 8; i++) {
                double a = i * Math.PI / 4;
                Vec3 to = landing.feet().add(new Vec3(Math.cos(a) * radius, 0, Math.sin(a) * radius)).sub(eye);
                double pitch = Ballistics.pearlPitch(to.horizontalLength(), to.y() + Ballistics.PEARL_EYE_DROP, 0, 0);
                if (!Double.isFinite(pitch)) continue;
                double yaw = Ballistics.yawTo(to.x(), to.z());
                Vec3 at = trace(c, yaw, pitch);
                if (at == null) continue;
                double worth = foe == null ? 0 : Opening.afterLanding(c.snap, foe, landing.feet(), at, eta, 2, c.habit);
                if (best == null || worth >= best.score()) best = new PearlPlan.Pick(yaw, pitch, at, Vec3.horizontalDistance(at, landing.feet()), worth);
                break;
            }
        }
        return best;
    }

    /** 俯冲由 MaceWatch 独立触发，普通落点网仍由 WebPlay 判命中。 */
    void offer(MaceDefence.Eval e, SkillContext c, int eta, double dx, double dz,
               IntUnaryOperator turn, Map<String, Double> hurt) {
        Snapshot s = c.snap;
        HabitView h = c.habit;
        if (!s.self.onGround || eta <= 0 || !s.inv.has(ItemIds.COBWEB) || !probe.placeAllowed()) return;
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
        spare = eta - fetch - aim - (reuse ? 1 : 3 + gap) - (MaceDefence.releaseFirst(s) ? 1 : 0);
        cartReady = cart.canCounter(c);
        Snapshot.EnemyView foe = foe(s);
        double hp = s.self.hp + s.self.absorption, fall = FallRescue.pearlDamage(s.descend);
        if (!s.web.lava && !s.web.headWeb
                && spare >= 0 && webs >= (reuse ? 1 : 2)
                && s.inv.has(ItemIds.PEARL) && !s.self.itemCooldowns.containsKey(ItemIds.PEARL)
                && hp > fall
                && probe.cell(x, y, z) == (reuse ? PlaceProbe.WEB : PlaceProbe.EMPTY) && probe.cell(x, y + 1, z) == PlaceProbe.EMPTY
                && probe.face(x, reuse ? y + 1 : y, z, s.self.eye) != null && (pick = position(c, eta)) != null) {
            double gain = pick.score();
            if (cartReady && foe != null) gain = Math.max(gain, cart.punish(c, target, pick.landing(), landing.feet(), eta,
                    WebWindow.estimate(foe, landing.feet(), landing.x(), landing.z(), 2, 0).ticks()));
            hurt.put("web", NeedValue.loss(s, fall) - NeedValue.loss(s, 0) + NeedValue.cost(s, ItemIds.PEARL)
                    + (reuse ? 1 : 2) * NeedValue.cost(s, ItemIds.COBWEB) - gain);
        }
        pause = fetch + aim + 1;
        int left = eta - pause - MaceDefence.moveTicks(0.85, s);
        if (left >= 0 && line.horizontalLength() > 0.05
                && MaceDefence.safeAhead(s, dx, dz) && placeable(s, landing)) {
            double run = Math.max(0.85, (eta - pause) / Primitives.SPRINT);
            double gain = foe == null ? 0 : Opening.afterLanding(s, foe, landing.feet(), origin.add(new Vec3(dx * run, 0, dz * run)), eta, 1, h);
            hurt.put("landingWeb", NeedValue.cost(s, ItemIds.COBWEB) - gain * (1 - late(left)));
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
        var cells = shape(s, c.habit);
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
            if (trace(c, pick.yaw(), pick.pitch()) == null) pick = position(c, (int) Math.max(0, deadline - s.tick));
            if (pick == null) { reset(); return; }
            deadline = s.tick + params.pearlAimPatience();
            toss = ItemUse.toss(ShotReceipt.PEARL, params.clickGap());
            if (!s.inv.ready(ItemIds.PEARL)) return;
        }
        if (phase == Phase.THROW) {
            if (toss.phase() == ItemUse.Phase.WAIT) {
                toss.tick(s, run, null, false);
                if (!toss.finished()) return;
                if (!toss.result().done()) { reset(); return; }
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
                if (toss.phase() == ItemUse.Phase.WAIT) deadline = s.tick + AtomResult.REPORT_TICKS;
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
            if (!cartReady || !cart.canCounter(c) || !clear(s.self.pos, landing.feet(), line, cart.setupRange(c),
                    cart.railFrom(s, s.self.pos, landing.feet()))) { reset(); return; }
            phase = Phase.STOCK;
            stock = Fetch.bundle(s, c.habit, ItemIds.RAIL, ItemIds.TNT_CART, ItemIds.FLINT);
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
