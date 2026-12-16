package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.control.route.Primitives.Prim;
import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * 搭桥 / 垫高 / 阶梯（现行改地形搜索的结果，或机会表里的沟跨度）。T = 走路部分 + 放块 / 挖块原语；R = 悬空的每块 × P(失手 | 档) × 损失。
 * 块数不够是硬可行性（不可行）。
 */
public final class EditPath implements Means {
    public MeansKind kind() { return MeansKind.EDIT_PATH; }

    public boolean available(RouteContext c) {
        return c.stock.n(Stock.Item.BLOCKS) > 0 && c.onGround;
    }

    public List<Candidate> propose(Affordances a, RouteContext c) {
        if (!available(c)) return List.of();
        List<Candidate> out = new ArrayList<>();
        if (c.edit != null) out.add(Candidate.of(MeansKind.EDIT_PATH, c.goal, "path", c.edit.bridged() + c.edit.pillared()));
        else for (Affordances.Gap g : a.gaps) out.add(Candidate.of(MeansKind.EDIT_PATH, g.far(), "gap" + g.width(), g.width()));
        Affordances.Ledge wall = PitEscape.wall(a, c.from);
        if (c.edit == null && wall != null && PitEscape.pillar(c.noRoad, wall.rise(), c.stock.n(Stock.Item.BLOCKS)))
            out.add(Candidate.of(MeansKind.EDIT_PATH, wall.top(), PitEscape.DETAIL, PitEscape.blocks(wall.rise())));
        return out;
    }

    public Features estimate(Candidate cand, RouteContext c) {
        if (!available(c)) return Features.NONE;
        Tuning t = Tuning.get();
        int blocks;
        double time, exposed;
        if ("path".equals(cand.detail()) && c.edit != null) {
            RouteContext.EditPlan e = c.edit;
            blocks = e.bridged() + e.pillared();
            time = e.walkTicks() + Primitives.time(Prim.PLACE_BRIDGE, e.bridged(), c) + Primitives.time(Prim.PLACE_PILLAR, e.pillared(), c)
                    + Primitives.time(Prim.BREAK, e.mined(), c);
            exposed = e.exposed();
        } else if (PitEscape.DETAIL.equals(cand.detail())) {
            // 走到墙根、垫到坑沿、沿上走到目标；柱子贴着墙，不算悬空
            blocks = (int) cand.span();
            Vec3 base = new Vec3(cand.via().x(), c.from.y(), cand.via().z());
            time = Primitives.walk(c.from, base, c) + Primitives.time(Prim.PLACE_PILLAR, blocks, c) + Primitives.rest(cand.via(), c.goal, c);
            exposed = 0;
        } else {
            // 机会表里的沟：走到沟边、横搭过去、对岸走到目标；搭的每块都悬空
            blocks = (int) cand.span();
            time = Primitives.walk(c.from, cand.via(), c) + Primitives.time(Prim.PLACE_BRIDGE, blocks, c) + Primitives.walk(cand.via(), c.goal, c);
            exposed = blocks;
        }
        if (blocks > c.stock.n(Stock.Item.BLOCKS)) return Features.NONE;
        return new Features(time, t.risk(MeansKind.EDIT_PATH, c.tiers.place(), exposed), 0, blocks);
    }
}
