package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.NetLandingHint;
import io.github.noncontextual.playerecho.brain.core.NetPilot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import java.util.Locale;
import net.minecraft.server.level.ServerPlayer;

/** 滑翔落点：提交、复查、提示 */
final class NetSite {
    private final ElytraNet net;

    NetSite(ElytraNet net) {
        this.net = net;
    }

    void commitSite(ServerPlayer p, long now, String why) {
        hint(p, now);
        if (net.pilot == null) net.pilot = ElytraNet.pilotFor(p);
        boolean fb = net.pilot.fallback();
        net.site = NetLandingSites.commit(p, net.landingHeightKnown ? net.landingHint : null, fb, net.failed, now);
        net.target = net.site == null ? null : new net.minecraft.world.phys.Vec3(net.site.at().x(), net.site.at().y(), net.site.at().z());
        net.targetWhy = net.site == null ? "none" : net.site.why();
        net.fallbackCommitted = fb;
        net.siteAt = now;
        net.sky = NetLandingSites.sky(p);
        net.log(p, "site " + why + ": " + net.targetWhy + " " + (net.target == null ? "-" : ElytraNet.fmt(net.target)) + " failed=" + net.failed.size(), now);
    }

    /** 每 20 tick 核一次定下的那一格：拆了就换；有人站上去了，还没进场就换，进场了照落（落地范围按台面算） */
    void checkSite(ServerPlayer p, long now) {
        net.siteAt = now;
        if (net.site == null) { commitSite(p, now, "retry"); return; }
        hint(p, now);
        // 首领走远了（台面落点离新的提示 MOVED 格以上）、还没进场：跟着换到他现在的台面
        if (net.site.tier() == 0 && net.landingHint != null && net.landingHeightKnown && net.pilot.phase() != NetPilot.Phase.APPROACH
                && Math.hypot(net.site.at().x() - net.landingHint.x(), net.site.at().z() - net.landingHint.z()) > ElytraNet.MOVED) {
            commitSite(p, now, "leader moved");
            return;
        }
        var c = NetLandingSites.check(p, net.site);
        net.site = c.site();
        if (c.status() == NetLandingSites.Check.GONE || c.status() == NetLandingSites.Check.OCCUPIED && net.pilot.phase() != NetPilot.Phase.APPROACH) {
            net.failed.add(net.site.floor());
            commitSite(p, now, c.status().name().toLowerCase(Locale.ROOT));
        }
    }

    /** 落脚提示（已听到的命令 / 首领位置，不读活着的目标）与它的高度是不是独立知道的；看不到新的就留着上一次的 */
    void hint(ServerPlayer p, long now) {
        var unit = BotUnit.directory.player(p);
        if (unit == null || now - unit.view.tick() < 0 || now - unit.view.tick() > 4) return;
        String world = WorldScope.id(p);
        var caller = BotUnit.glide.caller(unit, p);
        Vec3 call = caller != null && WorldScope.same(caller, p)
                ? new Vec3(caller.getX(), caller.getY(), caller.getZ()) : null;
        Vec3 hint = NetLandingHint.select(world, unit.view, unit.order(), unit.command.rememberedLeader(world), call);
        Vec3 heightSource = call;
        var heard = unit.orderHeard;
        if (heightSource == null && heard != null && heard.temp() != null && heard.temp().known() != null
                && world.equals(heard.temp().known().world())) heightSource = heard.temp().known().vec();
        if (heightSource == null && heard != null && heard.order() != null && heard.order().dest() != null
                && world.equals(heard.order().dest().world())) heightSource = heard.order().dest().vec();
        if (heightSource == null && unit.view.fixed() != null
                && (unit.view.anchor() == io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.POINT
                    || unit.view.anchor() == io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.ROUTE))
            heightSource = unit.view.fixed().pos();
        if (heightSource == null && !Double.isFinite(unit.huntTrail.huntBearing())) heightSource = unit.command.rememberedLeader(world);
        var height = NetLandingHint.height(hint, heightSource, p.getY());
        net.landingHint = height == null ? null : height.point();
        net.landingHeightKnown = height != null && height.known();
    }
}
