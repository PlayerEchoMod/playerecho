package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.deploy.EntryRides.Rider;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.unit.UnitOrders.GateStep;
import net.minecraft.core.BlockPos;
import java.util.List;

/** unstable_kits_1223 */
public final class BurstSpawn {
    private BurstSpawn() {}

    static int send(ServerLevel world, Vec3 facing, List<Rider> riders, FactionDefs.BurstRide ride) {
        if (riders.isEmpty()) return 0;
        int limit = Math.min(riders.size(), ride.perTick());
        Rider first = riders.getFirst();
        Vec3 center = facing;
        if (ride.advance()) {
            Vec3 back = first.ground().subtract(facing).multiply(1, 0, 1).normalize();
            if (Float.isFinite(first.heading()) || back.lengthSqr() < 0.5)
                back = Vec3.directionFromRotation(0, Float.isFinite(first.heading()) ? first.heading() : first.player().getYRot()).scale(-1);
            center = facing.add(back.scale(ride.distance()));
        }
        var sites = world.hasChunkAt(BlockPos.containing(center))
                ? StealthSites.burst(world, center, limit, first.player(), ride.radius()) : List.<Vec3>of();
        int sent = 0;
        for (int i = 0; i < limit; i++) {
            Rider r = riders.get(i);
            Vec3 origin = i < sites.size() ? sites.get(i) : r.ground();
            boolean advance = i < sites.size() && ride.advance();
            Vec3 to = r.ground();
            Vec3 dir = advance ? to.subtract(origin) : origin.subtract(facing);
            float yaw = (float) Ballistics.yawTo(dir.x, dir.z, Ballistics.YawFormat.TELEPORT);
            if (!r.player().isAlive() || r.player().isRemoved()) continue;
            if (!EntryActions.relocate(r.player(), world, origin, yaw)) continue;
            EntryActions.conceal(r.player(), r.unit(), 0);
            EntryActions.leaveStaging(r.player(), r.unit());
            if (advance) {
                var mode = ride.style() == FactionDefs.BurstStyle.RIPTIDE ? GateStep.Mode.RIPTIDE : GateStep.Mode.RUN;
                var at = new UnitOrders.Pt(WorldScope.id(world), to.x, to.y, to.z, yaw);
                r.unit().gateStep = new GateStep(at, world.getServer().getTickCount() + GateStep.TICKS + (long) Math.ceil(ride.distance() * Primitives.WALK), mode);
            }
            sent++;
        }
        return sent;
    }
}
