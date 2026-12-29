package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

/** 取物中断时，留出界面延迟打开的时间。关不掉也必须按时交还快捷栏。 */
final class FetchClose {
    private final int priority;
    private long closeUntil = Long.MIN_VALUE;

    FetchClose(int priority) {
        this.priority = priority;
    }

    boolean pending() { return closeUntil != Long.MIN_VALUE; }

    void submit(SkillRun run, IntentSink out, Object operation) {
        out.submit(Intent.of(run).subPriority(priority).put(Channel.HOTBAR, operation)
                .put(Channel.MOUSE_L, Button.RELEASE).put(Channel.MOUSE_R, Button.RELEASE));
    }

    void begin(Snapshot s, SkillRun run, IntentSink out) {
        if (closeUntil == Long.MIN_VALUE) closeUntil = s.tick + 3;
        tick(s, run, out);
    }

    Status tick(Snapshot s, SkillRun run, IntentSink out) {
        if (closeUntil == Long.MIN_VALUE) return Status.SUCCESS;
        if (s.tick >= closeUntil) {
            closeUntil = Long.MIN_VALUE;
            return s.descend.screenOpen ? Status.FAILURE : Status.SUCCESS;
        }
        if (s.descend.screenOpen) submit(run, out, InvOp.CLOSE);
        return Status.RUNNING;
    }
}
