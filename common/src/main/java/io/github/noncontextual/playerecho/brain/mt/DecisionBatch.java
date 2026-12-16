package io.github.noncontextual.playerecho.brain.mt;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** docs/design/perf_parallel_decide.md §1.4 */
public final class DecisionBatch {
    public record Work(DecisionFrame.Stamp stamp, int slot, DecisionFrame.Player player) {}

    public record Result(Work work, PlayerProximity.Candidates candidates) {
        public Result {
            Objects.requireNonNull(work);
            Objects.requireNonNull(candidates);
        }
    }

    private final DecisionFrame frame;
    private final List<Work> roster;

    public DecisionBatch(DecisionFrame frame, List<UUID> registrationOrder) {
        this.frame = Objects.requireNonNull(frame);
        var work = new ArrayList<Work>(registrationOrder.size());
        for (UUID id : registrationOrder) {
            DecisionFrame.Player player = frame.player(id);
            if (player != null) work.add(new Work(frame.stamp(), work.size(), player));
        }
        roster = List.copyOf(work);
    }

    List<Work> roster() {
        return roster;
    }

    Result compute(int slot) {
        Work work = roster.get(slot);
        return new Result(work, PlayerProximity.decide(frame, work.player()));
    }

    public Map<PlayerProximity.Center, PlayerProximity.Candidates> reference() {
        var results = new ArrayList<Result>(roster.size());
        for (int slot = 0; slot < roster.size(); slot++) results.add(compute(slot));
        return commit(frame.stamp(), results);
    }

    Map<PlayerProximity.Center, PlayerProximity.Candidates> commit(DecisionFrame.Stamp current, List<Result> completed) {
        if (!frame.stamp().equals(current) || completed.size() != roster.size())
            throw new IllegalArgumentException("Stale or incomplete decision batch");
        Result[] ordered = new Result[roster.size()];
        for (Result result : completed) {
            Work work = result.work();
            int slot = work.slot();
            if (slot < 0 || slot >= ordered.length || ordered[slot] != null || !roster.get(slot).equals(work))
                throw new IllegalArgumentException("Invalid decision result at slot " + slot);
            ordered[slot] = result;
        }
        var publication = new LinkedHashMap<PlayerProximity.Center, PlayerProximity.Candidates>();
        for (Result result : ordered)
            publication.putIfAbsent(PlayerProximity.Center.of(result.work().player()), result.candidates());
        return Collections.unmodifiableMap(publication);
    }
}
