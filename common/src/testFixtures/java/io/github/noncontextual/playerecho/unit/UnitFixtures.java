package io.github.noncontextual.playerecho.unit;

import java.util.function.IntPredicate;
import io.github.noncontextual.playerecho.brain.core.SimpleTargetPolicy;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.brain.mech.MaceProbe;
import io.github.noncontextual.playerecho.input.BotInput;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerPlayer;

public final class UnitFixtures {
    private UnitFixtures() {}

    public static ElytraNet.GoAroundTrace observeGoAround(ServerPlayer p, long now) {
        ElytraNet net = ElytraNet.STATE.get(p.getUUID());
        if (net == null) return null;
        if (net.pilot != null) net.pilot.observeGoAroundThrough(now + 1);
        ElytraNet.GoAroundTrace trace = net.pendingTrace;
        net.pendingTrace = null;
        return trace;
    }

    public static int weaponSlot(ServerPlayer p) {
        var inv = p.getInventory();
        var ench = p.level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        int s = primaryMace(i -> ItemCaps.mace(inv.getItem(i)), i -> MaceProbe.hasBreach(ench, inv.getItem(i)));
        if (s < 0) s = BotInput.hotbar(p, ItemCaps::sword);
        if (s < 0) s = BotInput.hotbar(p, ItemCaps::axe);
        return s;
    }

    public static io.github.noncontextual.playerecho.brain.control.AimModel aim(MacePack subject) {
        return subject.shell.aimModel();
    }

    public static String state(MacePack subject) {
        String e = subject.escape == null ? null : subject.escape.state();
        return e != null ? e : subject.slot.state();
    }

    public static boolean attackSeen(BotUnit subject) {
        return subject.atkSeen;
    }

    public static boolean hears(BotUnit subject, int id) {
        return subject.ear.has(id);
    }

    public static int meleeRoll(BotUnit subject) {
        return subject.meleeRoll;
    }

    public static SimpleTargetPolicy simple(BotUnit.Targeting subject) { return subject.simple; }

    public static BlockPos assigned(UUID soldier) {
        PortalFollow.Leg l = PortalFollow.LEGS.get(soldier);
        return l == null ? null : l.cell;
    }

    public static String describeReturn(ServerPlayer p) {
        PortalFollow.ReturnTrip r = PortalFollow.RETURNS.get(p.getUUID());
        BotUnit u = BotUnit.directory.player(p);
        BotInput in = BotInput.of(p);
        var snap = u == null || u.shadow == null ? null : u.shadow.snap;
        return "receipt=" + (r != null) + " pos=" + p.position() + " world=" + p.level().dimension().identifier()
                + " ground=" + p.onGround() + " cooldown=" + p.getPortalCooldown() + " owner=" + in.moveBy
                + " master=" + (u == null ? null : u.calloutAnswer.masterId()) + " life=" + (u == null ? null : u.incarnation)
                + " seq=" + (u == null ? -1 : u.view.seq()) + " view=" + (u == null ? null : u.view.anchor())
                + " raw=" + (u == null || u.order() == null ? null : u.order().mode())
                + " snapshot=" + (snap == null ? null : snap.command) + " need=" + (snap == null ? null : snap.need)
                + " branch=" + (u == null ? null : u.followBranch) + " defendOnly=" + (u != null && u.combatScope.combatDefendOnly())
                + " returnExit=" + (u != null && PortalFollow.canLeaveReturn(p, u)) + " portalExit=" + (u != null && u.leavingPortal(p.level().getServer().getTickCount()))
                + " allowed=" + (PortalFollow.allowed(p) != null)
                + (r == null ? "" : " key=" + r.key + " movementTask=" + r.movementTask + " pending=" + PortalFollow.ARRIVALS.contains(r)
                + " gate=" + (r.gate == null ? null : r.gate.exit.at()) + " gateValid=" + (r.gate != null && r.gate.valid)
                + " frameContact=" + (r.gate == null ? "unknown" : r.gate.contains(p)) + " leftGate=" + r.leftGate
                + " leg=" + (r.leg == null ? null : r.leg.cell) + " depart=" + (r.leg == null ? -1 : r.leg.departAt)
                + " active=" + (r.leg == null ? -1 : r.leg.active));
    }

    public static io.github.noncontextual.playerecho.brain.SkillGates gates(Soldier subject) {
        return subject.gates;
    }

    public static final class ArrivalClock {
        int since = -1;
        int previousTick = -1;
        double x, y, z;
    }

    public static boolean tick(ArrivalClock subject, int now, double px, double py, double pz, double tx, double ty, double tz,
                 boolean grounded, double horizontalSpeedSquared, int delay) {
        if (delay < 1 || delay > 1200) throw new IllegalArgumentException("invalid reveal delay");
        double dx = px - subject.x, dy = py - subject.y, dz = pz - subject.z;
        boolean still = subject.previousTick == now - 1 && dx * dx + dy * dy + dz * dz <= 1e-4
                && horizontalSpeedSquared <= 1e-4 && grounded && StealthArrival.near(px, py, pz, tx, ty, tz);
        subject.x = px; subject.y = py; subject.z = pz; subject.previousTick = now;
        if (!still) { subject.since = -1; return false; }
        if (subject.since < 0) subject.since = now;
        return now - subject.since >= delay;
    }

    public static UnitSpec solo(UnitSpec subject) { return subject.at(subject.placement().solo()); }

    public static UnitSpec withHabits(UnitSpec subject, java.util.Map<String, ?> updated) {
        return new UnitSpec(subject.profile(), subject.kit(), subject.name(), subject.placement(), updated, subject.prefs(), subject.proficiency(), subject.actions(), subject.skin(), subject.modifiers());
    }

    public static int primaryMace(IntPredicate mace, IntPredicate breach) {
        int first = -1;
        for (int i = 0; i < 9; i++) if (mace.test(i)) {
            if (!breach.test(i)) return i;
            if (first < 0) first = i;
        }
        return first;
    }
}
