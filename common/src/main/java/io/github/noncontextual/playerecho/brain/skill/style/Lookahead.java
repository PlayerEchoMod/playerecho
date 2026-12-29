package io.github.noncontextual.playerecho.brain.skill.style;

import java.util.List;
import java.util.function.ToDoubleFunction;

/** LOOK1226 */
public final class Lookahead {
    private Lookahead() {}

    public interface Action<S> {
        S predict(S before);
    }

    public record Choice<A>(A first, double value) {}

    public static <S, A extends Action<S>> Choice<A> best(S start, List<A> actions, ToDoubleFunction<S> score, int depth) {
        double best = score.applyAsDouble(start);
        A first = null;
        if (depth > 0) for (A action : actions) {
            S next = action.predict(start);
            if (next == null) continue;
            double value = best(next, actions, score, depth - 1).value();
            if (value > best) {
                first = action;
                best = value;
            }
        }
        return new Choice<>(first, best);
    }
}
