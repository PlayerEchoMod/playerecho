package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.move.GroundIntent;
import io.github.noncontextual.playerecho.move.RouteInputs;
import io.github.noncontextual.playerecho.move.ShadowHost;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.route.Candidate;
import io.github.noncontextual.playerecho.brain.control.route.Features;
import io.github.noncontextual.playerecho.brain.control.route.MeansKind;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.control.route.RouteContext;
import io.github.noncontextual.playerecho.brain.control.route.RouteShadow;
import io.github.noncontextual.playerecho.brain.control.route.Stock;
import io.github.noncontextual.playerecho.brain.control.route.EditPath;
import io.github.noncontextual.playerecho.brain.control.route.Walk;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** R1126 A5 */
class RouteInputsTest {
    static final Path MIXED = new Path(List.of(
            new Path.Step(0, 0, 0, Moves.Kind.START, null),
            new Path.Step(1, 0, 0, Moves.Kind.BRIDGE, new long[]{1, 2}),
            new Path.Step(1, 1, 0, Moves.Kind.PILLAR, new long[]{3}),
            new Path.Step(2, 2, 0, Moves.Kind.STAIR, new long[]{4}),
            new Path.Step(3, 2, 0, Moves.Kind.BREAK, new long[]{5, 6, 7}),
            new Path.Step(3, 3, 0, Moves.Kind.PILLAR, new long[0]),
            new Path.Step(4, 3, 0, Moves.Kind.WALK, null)), true);

    @Test
    void editPlanCountsBridgedPillaredMined() {
        assertEquals(new RouteContext.EditPlan(7.5, 3, 1, 3, 0), RouteInputs.editPlan(MIXED, 7.5));
        assertEquals(new RouteContext.EditPlan(2.0, 1, 0, 3, 0), RouteInputs.editPlan(MIXED, 3, 2.0));
        assertEquals(new RouteContext.EditPlan(1.0, 0, 0, 0, 0), RouteInputs.editPlan(MIXED, 5, 1.0));
        assertEquals(RouteInputs.editPlan(MIXED, 0, 4.0), RouteInputs.editPlan(MIXED, -3, 4.0));
    }

    @Test
    void groundKindFollowsEditPlan() {
        assertEquals(MeansKind.EDIT_PATH, GroundIntent.kindOf(MIXED));
        Path dig = new Path(List.of(new Path.Step(0, 0, 0, Moves.Kind.START, null), new Path.Step(1, 0, 0, Moves.Kind.BREAK, new long[]{1})), true);
        assertEquals(MeansKind.DIG, GroundIntent.kindOf(dig));
        Path walk = new Path(List.of(new Path.Step(0, 0, 0, Moves.Kind.START, null), new Path.Step(1, 0, 0, Moves.Kind.WALK, null)), true);
        assertEquals(MeansKind.WALK, GroundIntent.kindOf(walk));
    }

    /** 原 RouteShadow.navCompare 的选路输入与候选（R1126 A5 搬动前的写法，原样抄来作对照） */
    static List<Candidate> before(Vec3 from, boolean onGround, Path walk, double walkTicks, Path edit, double editWalkTicks, int blocks) {
        RouteContext c = new RouteContext();
        c.from = from;
        Path.Step last = edit.get(edit.size() - 1);
        c.goal = new Vec3(last.x() + .5, last.y(), last.z() + .5);
        c.stock = Stock.of(Map.of(Stock.Item.BLOCKS, blocks), false);
        c.onGround = onGround;
        c.walkTicks = walk.complete() ? walkTicks : Double.NaN;
        c.noRoad = !walk.complete();
        c.edit = RouteInputs.editPlan(edit, editWalkTicks);
        List<Candidate> cs = new ArrayList<>();
        Walk w = new Walk();
        Candidate wc = Candidate.of(MeansKind.WALK, c.goal, "path", 0);
        if (w.available(c)) cs.add(wc.with(w.estimate(wc, c)));
        boolean digOnly = c.edit.bridged() + c.edit.pillared() == 0 && c.edit.mined() > 0;
        if (digOnly) {
            cs.add(Candidate.of(MeansKind.DIG, c.goal, "path", c.edit.mined())
                    .with(new Features(editWalkTicks + Primitives.time(Primitives.Prim.BREAK, c.edit.mined(), c), 0, 0, 0)));
        } else {
            Candidate e = Candidate.of(MeansKind.EDIT_PATH, c.goal, "path", 0);
            EditPath m = new EditPath();
            cs.add(e.with(m.available(c) ? m.estimate(e, c) : Features.NONE));
        }
        return cs;
    }

    static List<Candidate> after(Vec3 from, boolean onGround, Path walk, double walkTicks, Path edit, double editWalkTicks, int blocks) {
        RouteContext c = ShadowHost.navContext(from, onGround, walk, walkTicks, edit, editWalkTicks, blocks);
        return RouteShadow.navCandidates(c, ShadowHost.digTicks(c, editWalkTicks));
    }

    @Test
    void navCompareCandidatesUnchangedByTheMove() {
        Vec3 from = new Vec3(0.5, 0, 0.5);
        Path walk = new Path(List.of(new Path.Step(0, 0, 0, Moves.Kind.START, null), new Path.Step(1, 0, 0, Moves.Kind.WALK, null)), true);
        Path partial = new Path(walk.steps(), false);
        Path dig = new Path(List.of(new Path.Step(0, 0, 0, Moves.Kind.START, null), new Path.Step(1, 0, 0, Moves.Kind.BREAK, new long[]{1, 2}),
                new Path.Step(2, 0, 0, Moves.Kind.WALK, null)), true);
        int n = 0;
        for (Path edit : List.of(MIXED, dig))
            for (Path wk : List.of(walk, partial))
                for (int blocks : new int[]{0, 64})
                    for (boolean ground : new boolean[]{true, false}) {
                        List<Candidate> b = before(from, ground, wk, 40, edit, 12, blocks), a = after(from, ground, wk, 40, edit, 12, blocks);
                        assertEquals(b, a);
                        assertFalse(a.isEmpty());
                        n++;
                    }
        assertEquals(16, n);
        assertNull(ShadowHost.navContext(from, true, null, 40, MIXED, 12, 0));
        assertNull(ShadowHost.navContext(from, true, walk, 40, null, 12, 0));
        assertNull(ShadowHost.navContext(from, true, walk, 40, new Path(List.of(), true), 12, 0));
    }
}
