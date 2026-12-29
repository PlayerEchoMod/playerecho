package io.github.noncontextual.playerecho.brain.skill.idle;

import io.github.noncontextual.playerecho.brain.core.ItemUse;
import io.github.noncontextual.playerecho.brain.core.UseAtom;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.DistJson;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import com.google.gson.JsonObject;

/** Shared idle substate; observes both engines without consuming their random stream. */
final class IdleShield implements IntentSink {
    record Params(Dist hold, Dist gap, Dist burst, double minHp) {
        static Params of(JsonObject o) {
            return new Params(DistJson.parse(o.get("hold")), DistJson.parse(o.get("gap")),
                    DistJson.parse(o.get("burst")), o.get("minHp").getAsDouble());
        }
    }

    private final Params p;
    private IntentSink out;
    private Rng rng;
    private boolean conflicting, raised;
    private int left;
    private long at = Long.MIN_VALUE, until, last = Long.MIN_VALUE;
    int raises;

    IdleShield(Params p) { this.p = p; }

    void cancelIdle() { raised = false; left = 0; at = Long.MIN_VALUE; }

    IntentSink begin(IntentSink out) {
        this.out = out;
        conflicting = false;
        return this;
    }

    @Override public void submit(Intent intent) {
        conflicting |= intent.has(Channel.MOVE_PLANAR) || intent.has(Channel.JUMP) || intent.has(Channel.SPRINT)
                || intent.has(Channel.HOTBAR) || intent.has(Channel.MOUSE_L) || intent.has(Channel.MOUSE_R);
        out.submit(intent);
    }

    void finish(SkillRun run, SkillContext c) {
        Snapshot s = c.snap;
        double rate = Math.max(0, Math.min(120, c.habit.num("idle.shieldLove", 0)));
        boolean idle = s.idle.on && s.idle.spot != null && !s.idle.lookOnly
                && s.targets.isEmpty() && !s.idle.enemyNear;
        boolean safe = p != null && idle && !conflicting && rate > 0 && s.parallel == null && s.inv.idleShieldSafe && s.inv.slotLock == 0
                && ItemUse.blockPremise(s) == null
                && s.self.onGround && !s.self.inWater && !s.self.gliding && !s.self.climbing && !s.self.vehicle
                && s.self.hurtTime == 0 && s.self.hp >= p.minHp && s.self.food == 20
                && s.self.vel.horizontalLength() < 0.02
                && (!s.self.usingItem || ItemUse.raising(s.self));
        if (!safe || last < s.tick - Idle.CONTINUOUS_GAP) {
            // Never submit a COMMAND release over a combat skill taking ownership of the same shield.
            if (raised && idle && s.parallel == null && ItemUse.raising(s.self) && ItemUse.blockPremise(s) == null) release(run);
            raised = false; left = 0; at = Long.MIN_VALUE;
        }
        last = s.tick;
        if (!safe) return;
        if (rng == null) rng = Rng.seeded((long)c.habit.num("idle.shieldSeed", 0) ^ 0x1D1E5D1EL);
        if (raised) {
            if (s.tick < until) { hold(run); return; }
            raised = false;
            at = s.tick + Math.max(1, Math.round(p.gap.sample(rng)))
                    + (left == 0 ? ComposeDrive.wait(rate, rng) : 0);
            release(run);
            return;
        }
        if (at == Long.MIN_VALUE) at = s.tick + ComposeDrive.wait(rate, rng);
        if (s.tick < at) return;
        if (left == 0) left = Math.max(1, Math.min(8, (int)Math.round(p.burst.sample(rng))));
        left--;
        raised = true;
        raises++;
        until = s.tick + Math.max(2, Math.round(p.hold.sample(rng)));
        hold(run);
    }

    private void hold(SkillRun run) {
        Intent intent = UseAtom.hold(run).keepSelection();
        intent.passiveShield = true;
        out.submit(intent);
    }

    private void release(SkillRun run) {
        out.submit(UseAtom.release(run).subPriority(run.subPriority() + 1));
    }
}
