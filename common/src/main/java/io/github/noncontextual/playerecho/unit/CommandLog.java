package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.Dbg;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.input.InputSession;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;

/** 命令段的 debug 行 [cmd] / [regroup]（原 BotUnit 命令日志段）：只读兵的命令、归队与目标状态 */
final class CommandLog {
    private CommandLog() {}

    /**
     * debug：每 20 tick 一行 [cmd]，按兵的相位采样（Stagger.sampled，与 LOD 决策 tick 对齐，降频的兵照样有行）；归队段结束一行 [regroup]（拟人统计记开始走与到达的 tick 差）。
     * [cmd] 带命令类型、锚点（种类 @ 坐标含 y）、离锚点（水平 / 高差）、不走的原因（research/idle_ring_1107 §4：远处兵「不跟」定性要的字段）
     */
    static void regroup(BotUnit u, ServerPlayer p, int now) {
        if (u.command.regroupEnded()) {
            CommandLayer.Regroup r = u.command.lastRegroup();
            BotUnit.observer.regroup(p, r);
            if (InputSession.debug) ModLog.LOG.info("[regroup] {} start={} moveAfter={} arriveAfter={}", p.getName().getString(), r.start(),
                    r.moveAt() < 0 ? -1 : r.moveAt() - r.start(), r.arrived() < 0 ? -1 : r.arrived() - r.start());
        }
        if (u.command.regroupBegan() && InputSession.debug) {
            ModLog.LOG.info("[regroup] {} begins at {} since={} reason={} defendOnly={} slotDist={} beyond={} farRejected={}", p.getName().getString(), now, u.returns.since(),
                    u.returns.reason(), u.returns.defending(),
                    u.order().dest() == null ? -1 : Math.round(io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(BotUnit.vec(p.position()), u.order().dest()) * 10) / 10.0,
                    u.followCombat.beyond(), u.targets.followRejected());
        }
    }

    static void line(BotUnit u, ServerPlayer p, int now) {
        if (!InputSession.debug || !io.github.noncontextual.playerecho.brain.core.Stagger.sampled(now, u.phase, 20)) return;
        net.minecraft.world.phys.Vec3 at = p.position();
        // 限频（tick_profile.md §15 A）：实机 5 行 / tick，闲着的兵占多数、行行相同。签名 = 命令与锚点种类、站位、目的地格、
        // 所在 2 格方块、目标、走不走 / 为何不走、归队、搭出去、主技能、听到的命令；都没变的最多每 CMD_EVERY tick 一行
        if (!CMD_LOG.pass(p, sig(u, at, now), now)) return;
        double dl = u.masterNow() == null || !WorldScope.same(u.masterNow(), p) ? -1 : Math.round(BotUnit.horizontal(at, u.masterNow().position()) * 10) / 10.0;
        CommandLayer.Leader a = u.logAnchor;
        String anchorAt = a == null ? "-" : String.format(java.util.Locale.ROOT, "%.1f,%.1f,%.1f", a.pos().x(), a.pos().y(), a.pos().z());
        String anchorDist = a == null ? "-" : String.format(java.util.Locale.ROOT, "%.1f/%.1f", Math.hypot(a.pos().x() - at.x, a.pos().z() - at.z), a.pos().y() - at.y);
        ModLog.LOG.info("[cmd] {} mode={} formation={} slot={} dest={} pos={},{} y={} leaderDist={} moveCmd={} engage={} anchor={}@{} anchorDist={} idle={} ret={} target={} move={} exact={} build={} blocks={} mainSkill={} why={}",
                p.getName().getString(), u.order().mode(),
                BotUnit.directory.formation(), u.command.slot(), u.order().dest() == null ? "-" : String.format(java.util.Locale.ROOT, "%.2f,%.2f", u.order().dest().x(), u.order().dest().z()),
                String.format(java.util.Locale.ROOT, "%.2f", at.x), String.format(java.util.Locale.ROOT, "%.2f", at.z), String.format(java.util.Locale.ROOT, "%.1f", at.y), dl,
                orderType(u), u.view.gate(), u.view.anchor(), anchorAt, anchorDist, idleWhy(u, now), u.returns,
                u.target == null ? "-" : u.target.getName().getString(), u.order().move(), u.order().exact(), u.command.buildState(), io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(p),
                u.shadow == null || u.shadow.snap == null ? "-" : u.shadow.snap.primary, io.github.noncontextual.playerecho.brain.BrainSystem.why(u.id) + CMD_LOG.suffix());
    }

    /** [cmd] 的限频：N = 100 tick（5 秒；行本来每 20 tick 一采样） */
    static final int CMD_EVERY = 100;
    private static final Dbg.Gate CMD_LOG = new Dbg.Gate(CMD_EVERY);

    /** [cmd] 行的签名：不含精确坐标与距离（按 2 格取整），其余字段原样 */
    private static long sig(BotUnit u, net.minecraft.world.phys.Vec3 at, int now) {
        long h = Dbg.sig(Dbg.sig(Dbg.sig(0, java.util.Objects.hashCode(u.order().mode())), u.command.slot()), u.order().dest() == null ? Long.MIN_VALUE
                : java.util.Objects.hash(Math.floor(u.order().dest().x()), Math.floor(u.order().dest().z())));
        h = Dbg.sig(Dbg.sig(Dbg.sig(h, Mth.floor(at.x / 2)), Mth.floor(at.z / 2)), Mth.floor(at.y));
        h = Dbg.sig(Dbg.sig(Dbg.sig(h, u.target == null ? -1 : u.target.getId()), u.order().move()), u.order().exact());
        h = Dbg.sig(Dbg.sig(h, java.util.Objects.hashCode(u.view.gate())), java.util.Objects.hashCode(u.view.anchor()));
        h = Dbg.sig(Dbg.sig(Dbg.sig(h, idleWhy(u, now).hashCode()), u.returns.toString().hashCode()), u.command.buildState().hashCode());
        h = Dbg.sig(Dbg.sig(h, orderType(u).hashCode()), u.shadow == null || u.shadow.snap == null ? 0 : java.util.Objects.hashCode(u.shadow.snap.primary));
        return Dbg.sig(h, java.util.Objects.hashCode(BotUnit.directory.formation()));
    }

    /** [cmd]：听到的常驻命令类型（/sqN = 第 N 队，+temp = 攻击等临时命令在跑）；没听到为 - */
    private static String orderType(BotUnit u) {
        if (u.orderHeard == null || u.orderHeard.order() == null) return "-";
        UnitOrders.Order o = u.orderHeard.order();
        return o.type() + (o.squad() > 0 ? "/sq" + o.squad() : "") + (u.orderHeard.temp() != null ? "+temp" : "");
    }

    /** [cmd]：命令层这一 tick 不让走（move = false）时的原因，逗号分隔；在走为 - */
    private static String idleWhy(BotUnit u, int now) {
        if (u.order().move()) return "-";
        StringBuilder b = new StringBuilder();
        if (u.returns.paused(now)) b.append("pause,");
        if (u.command.highStuck()) b.append("highStuck,");
        if (u.command.returnTries.cantReturn()) b.append("cantReturn,");
        else if (u.command.stuckAt() != null) b.append("stuck,");
        if (u.command.retryAt() >= 0) b.append("retry@").append(u.command.retryAt()).append(',');
        if (!u.command.homing() && u.command.stuckAt() == null) b.append("settled,");
        if (u.nav().waitingNoPath(now)) b.append("noPath,");
        if (u.returns.defending()) b.append("defendOnly,");
        return b.length() == 0 ? "none" : b.substring(0, b.length() - 1);
    }
}
