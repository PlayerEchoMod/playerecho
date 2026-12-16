package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.InvTxn;
import io.github.noncontextual.playerecho.brain.core.ItemCategories;
import java.util.function.IntFunction;

/** design/item_categories.md §9a.3 */
public final class WorkSlots {
    private record Loan(int source, Object original) {}
    private final Loan[] loans = new Loan[9];
    private final long[] waitingUntil = new long[9];

    public int mask() {
        int mask = 0;
        for (int h = 0; h < loans.length; h++) if (loans[h] != null) mask |= 1 << h;
        return mask;
    }

    public void swapped(InvTxn.Work action, int source, int hot, Object displaced, Object fetched, boolean flexBlock, long now) {
        if (flexBlock) returned(hot);
        else switch (action) {
            case BORROW -> borrowed(source, hot, displaced, fetched);
            case PREFETCH -> prefetched(source, hot, displaced, fetched, now);
            case RETURN, NONE -> returned(hot);
        }
    }

    public void prefetched(int source, int hot, Object displaced, Object fetched, long now) {
        borrowed(source, hot, displaced, fetched);
        if (loans[hot] != null) waitingUntil[hot] = now + ItemCategories.get().prefetchWaitTicks();
    }

    public void release(long now, boolean idle) {
        for (int h = 0; h < loans.length; h++)
            if (waitingUntil[h] != 0 && (idle || now >= waitingUntil[h])) used(h);
    }

    public void used(int hot) { waitingUntil[hot] = 0; }

    public void borrowed(int source, int hot, Object displaced, Object fetched) {
        used(hot);
        Loan prior = loans[hot];
        if (prior == null) loans[hot] = new Loan(source, displaced);
        else if (fetched == prior.original) returned(hot);
    }

    public void returned(int hot) {
        loans[hot] = null;
        used(hot);
    }

    public LoadoutPlan.Move next(IntFunction<?> stack) {
        for (int hot = 0; hot < loans.length; hot++) {
            int source = source(hot, stack);
            if (source >= 0) return new LoadoutPlan.Move(source, hot);
        }
        return null;
    }

    public int source(int hot, IntFunction<?> stack) {
        Loan loan = loans[hot];
        if (loan == null) return -1;
        Object current = stack.apply(hot);
        if (waitingUntil[hot] != 0 && current != null) return -1;
        if (loan.original != null) {
            if (stack.apply(loan.source) == loan.original) return loan.source;
            for (int i = 9; i < 36; i++) if (stack.apply(i) == loan.original) return i;
        }
        if (current == null) {
            returned(hot);
            return -1;
        }
        if (stack.apply(loan.source) == null) return loan.source;
        for (int i = 9; i < 36; i++) if (stack.apply(i) == null) return i;
        return -1;
    }
}
