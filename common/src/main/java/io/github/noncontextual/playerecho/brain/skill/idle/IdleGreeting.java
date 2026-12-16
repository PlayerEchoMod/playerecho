package io.github.noncontextual.playerecho.brain.skill.idle;

import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.GreetingTarget;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;

/** One delayed reply to one addressed gesture, shared by both idle engines. */
final class IdleGreeting {
    private enum Phase { NONE, WAIT, HOLD }
    private Phase phase = Phase.NONE;
    private int leader = -1, hold;
    private long seen = -1, at, until, cooldown = Long.MIN_VALUE, last = Long.MIN_VALUE;
    private Rng rng;
    int responses;
    private boolean lastQuiet;

    String diagnostic(Snapshot s) {
        return "reply=" + phase + " seen=" + seen + " leader=" + leader + " last=" + last + " at=" + at + " until=" + until
                + " quiet=" + lastQuiet + " safe=" + safe(s) + " wants=" + wants(s);
    }

    boolean active() { return phase != Phase.NONE; }

    boolean wants(Snapshot s) {
        long age = s.tick - s.idle.greetingAt;
        return s.idle.greetingSelected && s.idle.greetingLeader >= 0 && s.idle.greetingSequence >= 0
                && s.idle.greetingAt != Long.MIN_VALUE && s.tick >= s.idle.greetingAt && age >= 0 && age <= GreetingTarget.RECENT
                && (leader != s.idle.greetingLeader || seen != s.idle.greetingSequence);
    }

    boolean tick(SkillRun run, SkillContext c, IntentSink out, boolean quiet) {
        Snapshot s = c.snap;
        lastQuiet = quiet;
        if (leader != s.idle.greetingLeader) { phase = Phase.NONE; seen = -1; leader = s.idle.greetingLeader; }
        if (last != Long.MIN_VALUE && (s.tick < last || s.tick - last > Idle.CONTINUOUS_GAP)) phase = Phase.NONE;
        last = s.tick;
        boolean event = wants(s);
        if (event) seen = s.idle.greetingSequence;
        if (!quiet || !safe(s)) { phase = Phase.NONE; return false; }
        if (event && phase == Phase.NONE && s.tick >= cooldown) {
            if (rng == null) rng = Rng.seeded((long)c.habit.num("idle.shieldSeed", 0) ^ 0x6AEE71L);
            at = s.tick + GreetingTarget.REACTION_MIN + rng.nextInt(GreetingTarget.REACTION_MAX - GreetingTarget.REACTION_MIN + 1);
            hold = GreetingTarget.HOLD_MIN + rng.nextInt(GreetingTarget.HOLD_MAX - GreetingTarget.HOLD_MIN + 1);
            cooldown = s.tick + GreetingTarget.COOLDOWN;
            phase = Phase.WAIT;
        }
        if (phase == Phase.NONE) return false;
        if (phase == Phase.WAIT) {
            if (s.tick < at) { out.submit(Intent.of(run).put(Channel.SNEAK, false)); return true; }
            phase = Phase.HOLD; until = s.tick + hold; responses++;
        }
        if (s.tick < until) out.submit(Intent.of(run).put(Channel.SNEAK, true));
        else {
            out.submit(Intent.of(run).put(Channel.SNEAK, false));
            phase = Phase.NONE; cooldown = s.tick + GreetingTarget.COOLDOWN;
        }
        return true;
    }

    private static boolean safe(Snapshot s) {
        // Ground contact and the support probe establish stability; vanilla retains negative gravity velocity after collision.
        return s.idle.greetingSelected && s.idle.greetingLeader >= 0 && s.idle.greetingSafe
                && s.idle.on && s.idle.spot != null && !s.idle.lookOnly && !s.host.marching && !s.host.opening
                && s.targets.isEmpty() && !s.idle.enemyNear && s.inv.slotLock == 0
                && s.self.onGround && !s.self.sprinting && !s.self.usingItem && !s.self.inWater && !s.self.gliding && !s.self.climbing && !s.self.vehicle
                && s.self.hurtTime == 0 && !s.self.freshHit && !s.hpLow && s.self.vel.horizontalLength() < 0.02 && s.self.vel.y() < 0.05
                && s.crowd.sideTicks == 0 && s.idle.safe(s.self.pos) && !s.idle.perched(s.self.pos);
    }
}
