package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.SkillClaims;
import io.github.noncontextual.playerecho.brain.control.route.Goals;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.OrderView;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import java.util.Locale;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemUseAnimation;

/** W4 idle watch（docs/coding_loop.md「W4 idle watch 落地」） */
public final class IdleWatch {
    public static final int EVERY = 20, IDLE = 600, REPEAT = 1200;
    static final double MOVE = 1.5, STATION_R = 4, STATION_LEADER = 64;

    private int phase = -1;
    private ServerLevel world;
    private double ax, az;
    private long anchorAt = Long.MIN_VALUE, loggedAt;
    private boolean idle, tagged;

    void tick(SoldierHost.Soldier h, boolean hold) {
        if (!InputSession.debug) return;
        ServerPlayer p = h.p;
        if (p == null) return;
        if (phase < 0) phase = Math.floorMod(p.getUUID().hashCode(), EVERY);
        long now = p.level().getServer().getTickCount();
        if ((now + phase) % EVERY != 0) return;
        double x = p.getX(), z = p.getZ();
        if (!p.isAlive() || !WorldScope.same(p, world) || anchorAt == Long.MIN_VALUE) {
            reset(p, now);
            return;
        }
        double dx = x - ax, dz = z - az;
        if (dx * dx + dz * dz > MOVE * MOVE) {
            if (idle) emit("[idle-end] " + h.name() + " " + (now - anchorAt) / 20 + "s moved " + fmt(Math.sqrt(dx * dx + dz * dz)));
            reset(p, now);
            return;
        }
        String why = hold ? "standby" : deliberate(h, h.unit(), p);
        if ("eat".equals(why)) return;
        if ("ceremony".equals(why) || "standby".equals(why)) {
            if (idle) emit("[idle-end] " + h.name() + " " + (now - anchorAt) / 20 + "s " + why);
            idle = false;
            anchorAt = now;
            return;
        }
        if (now - anchorAt < IDLE) return;
        if (why != null) {
            if (idle) return;
            tagged = true;
        } else {
            if (idle && !tagged && now - loggedAt < REPEAT) return;
            tagged = false;
        }
        idle = true;
        loggedAt = now;
        emit(why == null ? line(h, h.unit(), p, now) : line(h, h.unit(), p, now) + " why=" + why);
    }

    private void reset(ServerPlayer p, long now) {
        world = p.level();
        ax = p.getX();
        az = p.getZ();
        anchorAt = now;
        idle = false;
    }

    /** eat / ceremony / standby 不报；station / no-orders 每段只报一行带 why=；null = 照常报 */
    static String deliberate(SoldierHost.Soldier h, BotUnit u, ServerPlayer p) {
        if (p.isUsingItem()) {
            ItemUseAnimation a = p.getUseItem().getUseAnimation();
            if (a == ItemUseAnimation.EAT || a == ItemUseAnimation.DRINK) return "eat";
        }
        if (!u.posture().isDefault()) return "ceremony";
        CommandLayer.Order o = u.order();
        Vec3 leader = u.command.leader();
        if (u.view.none() && u.target == null && leader == null) return "no-orders";
        if (o == null || o.move() || o.dest() == null || u.command.cantReturn()) return null;
        if (o.mode() != CommandLayer.Mode.FOLLOW && o.mode() != CommandLayer.Mode.REGROUP) return null;
        if (u.view.anchor() == OrderView.Anchor.LEADER && leader != null && flat(leader, p) > STATION_LEADER) return null;
        if (u.view.station() == OrderView.Station.STAND || flat(o.dest(), p) <= STATION_R) return "station";
        return null;
    }

    static String line(SoldierHost.Soldier h, BotUnit u, ServerPlayer p, long now) {
        StringBuilder b = new StringBuilder(512);
        b.append("[idle] ").append(h.name()).append(' ').append((now - u.idleWatch.anchorAt) / 20).append("s at ")
                .append(fmt(p.getX())).append(' ').append(fmt(p.getY())).append(' ').append(fmt(p.getZ())).append(" |");
        var s = h.snap;
        b.append(" need=").append(s == null ? "?" : s.need).append(" primary=").append(s == null ? "?" : s.primary);
        b.append(" claims=").append(h.holder(SkillClaims.Resource.LEGS)).append('/').append(h.holder(SkillClaims.Resource.HANDS))
                .append('/').append(h.holder(SkillClaims.Resource.LOOK));
        var o = u.order();
        b.append(" order=").append(o == null ? "-" : o.mode() + (o.move() ? "+move" : ""));
        Goals.Goal g = Goals.goalOf(u);
        b.append(" goal=");
        if (g == null) b.append('-');
        else b.append(g.source()).append('@').append(fmt(g.at().x())).append(' ').append(fmt(g.at().y())).append(' ').append(fmt(g.at().z()))
                .append(" dist=").append(fmt(flat(g.at(), p))).append(" setAt=").append(now - u.goals.setAt()).append('t');
        b.append(" m0=").append(h.m0Idle(now));
        b.append(" nav=").append(u.nav().idleDebug((int) now));
        var e = s == null ? null : s.target();
        b.append(" target=").append(u.target == null ? "-" : u.target.getId()).append(" cur=").append(u.targeting.current()).append(" src=").append(u.targeting.source())
                .append(" seen=").append(e == null ? "-" : e.visible);
        var lift = h.mace.lift;
        b.append(" lift=").append(lift == null ? "-" : lift.active() ? lift.state() : "idle");
        var r = h.restock;
        b.append(" supply=").append(r == null ? "-" : (r.active() ? "active/" : "") + r.phase());
        MobEffectInstance inv = p.getEffect(MobEffects.INVISIBILITY);
        b.append(" invis=").append(inv == null ? 0 : inv.getDuration());
        if (h.invisibility != null && h.invisibility.blockedBy() != null) b.append('/').append(h.invisibility.blockedBy());
        b.append(" lod=").append(h.far() ? "far" : "near").append('/').append(h.light() ? "light" : "full");
        Vec3 leader = u.command.leader();
        b.append(" leader=").append(leader == null ? "-" : fmt(flat(leader, p)));
        b.append(" cant=").append(u.command.cantReturn());
        return b.toString();
    }

    private static void emit(String line) {
        ModLog.LOG.info(line);
    }

    private static double flat(Vec3 a, ServerPlayer p) {
        return Math.hypot(a.x() - p.getX(), a.z() - p.getZ());
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }
}
