package io.github.noncontextual.playerecho.brain.skill.idle;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.DistJson;
import io.github.noncontextual.playerecho.brain.core.Dist;
import com.google.gson.JsonObject;

/** Small, smooth travel-only gaze pulses; owns no movement or shared random stream. */
final class TravelDrift {
    record Params(Dist gap, Dist duration, double yaw, double pitch) {
        static Params of(JsonObject o) {
            if (o == null) return new Params(new Dist.Fixed(100), new Dist.Fixed(60), 0, 0);
            return new Params(DistJson.parse(o.get("gap")), DistJson.parse(o.get("duration")),
                    o.get("yaw").getAsDouble(), o.get("pitch").getAsDouble());
        }
    }
    record Offset(double yaw, double pitch) {
        static final Offset ZERO = new Offset(0, 0);
    }
    static boolean safe(io.github.noncontextual.playerecho.brain.core.Snapshot s) {
        return s.self.travelGazeSafe && s.self.onGround && !s.self.inWater && !s.self.climbing
                && !s.self.gliding && !s.self.vehicle && !s.self.usingItem && s.self.hurtTime==0 && !s.self.freshHit
                && s.targets.isEmpty() && !s.idle.enemyNear && !s.compose.escape && !s.compose.moveHigh && !s.host.opening;
    }
    private final Params p;
    private final Rng rng;
    private long last=Long.MIN_VALUE, at=Long.MIN_VALUE, until;
    private double yaw, pitch;

    TravelDrift(Params p, long seed) {
        this.p=p;
        rng=Rng.seeded(seed ^ 0x6A2ED21F7L);
    }

    Offset tick(long now, boolean allowed) {
        if(!allowed || last!=now-1) at=Long.MIN_VALUE;
        last=now;
        if(!allowed)return Offset.ZERO;
        if(at==Long.MIN_VALUE) {
            at=now+Math.max(1,Math.round(p.gap.sample(rng)));
            until=at;
        }
        if(now<at)return Offset.ZERO;
        if(until==at) {
            until=at+Math.max(20,Math.round(p.duration.sample(rng)));
            yaw=(rng.nextDouble()*2-1)*Math.max(0,Math.min(5,p.yaw));
            pitch=(rng.nextDouble()*2-1)*Math.max(0,Math.min(2,p.pitch));
        }
        if(now>=until) {
            at=now+Math.max(1,Math.round(p.gap.sample(rng)));
            until=at;
            return Offset.ZERO;
        }
        double phase=(double)(now-at)/(until-at), envelope=Math.pow(Math.sin(Math.PI*phase),2);
        return envelope==0 ? Offset.ZERO : new Offset(yaw*envelope,pitch*envelope);
    }
}
