package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.move.NavGeometry;
import io.github.noncontextual.playerecho.unit.UnitOrders.Pt;
import io.github.noncontextual.playerecho.unit.UnitOrders.Pts;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import java.util.List;
import java.util.Map;

/** 巡逻与长途移动的每 tick 推进 */
final class SquadTravel {
    private final LeaderArmy army;

    SquadTravel(LeaderArmy army) {
        this.army = army;
    }

    /**
     * 巡逻（§4.3）：每 tick 只发生一种事件，按先后判：①交战暂停（有效成员一半以上在交战）；②到点前进（不在交战的有效成员一半以上离自己的阵位
     * ≤ reachRadius）；③卡住跳点（不在暂停中累计 stuckAfter tick 没前进）。暂停结束（40 tick 内没有有效成员有目标）做一次战后重定位
     */
    void patrolTick(MinecraftServer server, Squad sq, List<LeaderArmy.Member> members, UnitOrders.Route r, long now) {
        List<LeaderArmy.Member> eff = LeaderArmy.patrolMembers(members, r);
        if (eff.isEmpty()) return;
        int engaged = 0;
        for (LeaderArmy.Member m : eff) if (m.u().engagedTarget() != null) engaged++;
        if (engaged * 2 > eff.size()) {
            sq.paused = true;
            sq.lastEngaged = now;
            return;
        }
        if (sq.paused) {
            if (engaged > 0) sq.lastEngaged = now;
            if (now - sq.lastEngaged < LeaderArmy.PAUSE_QUIET) return;
            sq.paused = false;
            relocate(server, sq, r);
            LeaderArmy.event(sq, "relocate");
            return;
        }
        Vec3 waypoint = r.pts().get(Math.floorMod(sq.wp, r.pts().size())).vec();
        int calm = 0, near = 0;
        for (LeaderArmy.Member m : eff) {
            if (m.u().engagedTarget() != null) continue;
            calm++;
            var anchor = m.u().view.fixed();
            if (anchor == null || !waypoint.equals(anchor.pos())) continue;
            CommandLayer.Order o = m.u().order();
            if (o != null && o.mode() == CommandLayer.Mode.FOLLOW && o.dest() != null
                    && CommandLayer.patrolReached(new Vec3(m.p().getX(), m.p().getY(), m.p().getZ()), o.dest())) near++;
        }
        if (calm > 0 && near * 2 > calm) {
            advance(sq, r);
            LeaderArmy.event(sq, "reach");
            return;
        }
        if (++sq.stuck >= LeaderArmy.STUCK_AFTER) {
            advance(sq, r);
            LeaderArmy.event(sq, "skip");
        }
    }

    static void advance(Squad sq, UnitOrders.Route r) {
        int[] n = r.next(sq.wp, sq.dir);
        sq.wp = n[0];
        sq.dir = n[1];
        sq.stuck = 0;
    }

    /** 战后重定位：当前路点改为离编队中心最近的路点，方向不变，卡住计时清零 */
    void relocate(MinecraftServer server, Squad sq, UnitOrders.Route r) {
        double x = 0, y = 0, z = 0;
        int n = 0;
        for (LeaderArmy.Member m : army.membersOf(server, sq.no))
            if (m.active() && WorldScope.id(m.p()).equals(r.world())) {
                x += m.p().getX();
                y += m.p().getY();
                z += m.p().getZ();
                n++;
            }
        sq.stuck = 0;
        if (n == 0) return;
        x /= n;
        y /= n;
        z /= n;
        int best = sq.wp;
        double bd = Double.MAX_VALUE;
        for (int i = 0; i < r.pts().size(); i++) {
            Pt p = r.pts().get(i);
            double d = (p.x() - x) * (p.x() - x) + (p.y() - y) * (p.y() - y) + (p.z() - z) * (p.z() - z);
            if (d < bd) {
                bd = d;
                best = i;
            }
        }
        sq.wp = best;
    }

    /** 驻扎 / 自由活动带目的地：travel.timeout 内没走到自己的点，就在原地驻扎（中心改为此刻位置）；一个编队一次命令只通知一次（§4.1） */
    void travelTick(MinecraftServer server, long now) {
        int[] stuck = new int[Squad.COUNT];
        for (Map.Entry<String, BotUnit> e : NullArmy.units().entrySet()) {
            Pts pts = army.points.get(e.getKey());
            if (pts == null || !pts.travel || LeaderArmy.ofUnit(e.getValue()) != army) continue;
            BotUnit u = e.getValue();
            ServerPlayer p = server.getPlayerList().getPlayer(u.id);
            int no = army.squadOf(e.getKey());
            Squad sq = army.squads[no];
            UnitOrders.Order o = sq.state.standing();
            // 计时从下令那一刻起（同一条命令的兵同时到期）；不在场、冻结的兵不计时；读档后 / 冻结时收到的从第一次在场起算
            if (p == null || u.command.held() || sq.state.temp() != null) {
                pts.travelStart = now;
                continue;
            }
            if (pts.travelStart < 0) pts.travelStart = now;
            if (o.dest() == null) {
                pts.travel = false;
                continue;
            }
            boolean slots = LeaderOrderSpec.slots(LeaderOrderSpec.get().order(o.type()));
            Pt goal = slots ? pts.slot : o.dest();
            if (goal == null || !goal.world().equals(WorldScope.id(p))) {
                pts.travel = false;
                continue;
            }
            if (goal.dist(p) <= (slots ? LeaderArmy.HOLD_ARRIVE : LeaderArmy.FREE_ARRIVE)) {
                pts.travel = false;
                continue;
            }
            if (now - pts.travelStart < LeaderArmy.TRAVEL_TIMEOUT) continue;
            Pt here = Pt.at(p, goal.yaw());
            if (slots) {
                // 原地驻扎也站在过得了落点检查的格上（§4.12）：此刻位置在台边 / 半截台阶上时换成连着的最近安全格
                List<Vec3> safe = NavGeometry.holdCells(p, p.getX(), p.getY(), p.getZ(), 1);
                // 脚心那列底下是空的（踩在台阶 / 台边的半格上）就从身体压着的四角列再找，免得退回半空的原始位置（11-01 R3 台阶边站 500 tick）
                double w = p.getBbWidth() / 2 - 0.01;
                for (int k = 0; k < 4 && safe.isEmpty(); k++)
                    safe = NavGeometry.holdCells(p, p.getX() + (k % 2 == 0 ? -w : w), p.getY(), p.getZ() + (k < 2 ? -w : w), 1);
                if (!safe.isEmpty()) here = new Pt(here.world(), safe.get(0).x(), safe.get(0).y(), safe.get(0).z(), here.yaw());
            }
            if (slots) pts.slot = here;
            else pts.freeAt = here;
            pts.travel = false;
            stuck[no]++;
        }
        for (int i = 0; i < Squad.COUNT; i++) {
            if (stuck[i] == 0 || army.squads[i].unreachSeq == army.squads[i].seq) continue;
            army.squads[i].unreachSeq = army.squads[i].seq;
            army.tell(server, army.squads[i].spaced() + "到不了（" + stuck[i] + " 人在原地驻扎）");
            WorldState.markDirty();
        }
    }
}
