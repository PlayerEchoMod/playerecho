package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;

import java.util.List;

/** A* 的结果：路点 0 是起点；complete = 到达目标，否则是通向最近点的部分路径 */
public record Path(List<Step> steps, boolean complete) implements Primitives.Steps {
    /** 走到 (x, y, z) 用的移动；edits 见 Moves.Sink */
    public record Step(int x, int y, int z, Moves.Kind kind, long[] edits) {}

    public int size() {
        return steps.size();
    }

    public Step get(int i) {
        return steps.get(i);
    }

    public Step last() {
        return steps.get(steps.size() - 1);
    }

    public int x(int i) {
        return steps.get(i).x();
    }

    public int y(int i) {
        return steps.get(i).y();
    }

    public int z(int i) {
        return steps.get(i).z();
    }

    public Primitives.StepKind stepKind(int i) {
        return switch (steps.get(i).kind()) {
            case SWIM -> Primitives.StepKind.SWIM;
            case PILLAR -> Primitives.StepKind.PILLAR;
            case BREAK -> Primitives.StepKind.BREAK;
            case PARKOUR -> Primitives.StepKind.PARKOUR;
            default -> Primitives.StepKind.OTHER;
        };
    }

    public int placed(int i) {
        Step s = steps.get(i);
        return Moves.placed(s.kind(), s.edits());
    }

    public int mined(int i) {
        Step s = steps.get(i);
        return s.kind() == Moves.Kind.BREAK && s.edits() != null ? s.edits().length : 0;
    }

    /** A replacement route starts at an actual supported node, never at a nearby historical origin. */
    public Path from(int x, int y, int z) {
        for (int i = 0; i < steps.size(); i++) {
            var step = steps.get(i);
            if (step.x() != x || step.y() != y || step.z() != z) continue;
            var rest = new java.util.ArrayList<Step>();
            rest.add(new Step(x,y,z,Moves.Kind.START,null));
            rest.addAll(steps.subList(i+1,steps.size()));
            return new Path(List.copyOf(rest),complete);
        }
        return null;
    }
}
