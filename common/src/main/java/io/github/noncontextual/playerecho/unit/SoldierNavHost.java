package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.move.RoadWork;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

/** BotUnit 给寻路器的宿主（Navigator.Host，全体兵共用一份）与导航静态辅助（原 BotUnit 静态段） */
public final class SoldierNavHost {
    private SoldierNavHost() {}

    private static final double RING_HEIGHT_NEAR = 160;

    public static final Navigator.Host NAVIGATION = new Navigator.Host() {
        @Override public boolean digAllowed(ServerPlayer p) { return McBlockGrid.digAllowed.test(p); }
        @Override public boolean placeAllowed(ServerPlayer p) { return McBlockGrid.placeAllowed.test(p); }
        @Override public boolean protectsBlock(ServerLevel world, BlockPos pos) { return BotUnit.gateBlock.test(world, pos); }
        @Override public boolean inFlight(ServerPlayer p) { return SoldierNavHost.inFlight(p); }
        @Override public boolean enemyOf(ServerPlayer p, Entity other) { return CalloutAnswer.enemyOf(p, other); }

        @Override public Navigator navigatorOf(ServerPlayer p) {
            BotUnit unit = BotUnit.directory.player(p);
            return unit == null ? null : unit.nav();
        }

        @Override public Object coarseGroup(ServerPlayer p) { return coarseRouteGroup(p); }
        @Override public String sharedFaction(ServerPlayer p) { return sharedRouteFaction(p); }

        @Override public Integer heightReference(ServerPlayer p) {
            EndRing.Site site = EndRing.site(p.level());
            return site != null && Math.hypot(p.getX() - site.ox() - 0.5, p.getZ() - site.oz() - 0.5) <= RING_HEIGHT_NEAR ? site.stand() : null;
        }

        @Override public RoadWork.Safety roadSafety(ServerPlayer p) {
            BotUnit unit = BotUnit.directory.player(p);
            var snap = unit == null ? null : unit.shadow.snap;
            boolean order = casualBuild(unit == null ? null : unit.orderHeard);
            boolean enemies = snap != null && (!snap.targets.isEmpty() || snap.idle.enemyNear);
            if (!order) return enemies ? RoadWork.Safety.ORDER_AND_ENEMIES : RoadWork.Safety.ORDER;
            return enemies ? RoadWork.Safety.ENEMIES : RoadWork.Safety.SAFE;
        }
    };

    /** 粗路线与主干路按军共享：兵认的人（首领 / 归属人）；没有就按所属军队（同一阵营的无主兵，GameTest 里生成的兵即此）；独立单位是自己 */
    public static Object coarseRouteGroup(ServerPlayer p) {
        UUID lead = MaceKit.leaderOf(p);
        if (lead != null) return lead;
        BotUnit u = BotUnit.directory.player(p);
        return u != null && !u.standalone() ? "army:" + u.faction() : p.getUUID();
    }

    static String sharedRouteFaction(ServerPlayer player) {
        BotUnit unit = BotUnit.directory.player(player);
        if (unit == null || unit.standalone()) return null;
        String name = player.getName().getString().toLowerCase(java.util.Locale.ROOT);
        return BotUnit.directory.sharedRouteFaction(name);
    }

    /**
     * 随手放方块（接路 / 拓宽 / 起伏）只在移动命令是自由活动或跟随首领时做（road_rough，11-08）：驻扎、坚守原地、巡逻、跟随某编队、跟随某玩家、临时指令（攻击 / 召来）都不做；
     * 还没听到过命令 = 出兵默认的跟随首领
     */
    public static boolean casualBuild(UnitOrders.State heard) {
        if(heard==null||heard.order()==null)return heard==null||heard.temp()==null;
        if(heard.temp()!=null)return false;
        var o=heard.order();
        return "free".equals(o.type())||"follow".equals(o.type())&&o.squad()==0&&o.player()==null;
    }

    /** 此刻在飞：滑翔中，或锤兵 / Wraith 的 FollowLift 在起飞 / 飞行（跟首领高度、N4 名额、N6 都按「会飞」放过；带着滑翔物但没在飞的不算） */
    static boolean inFlight(ServerPlayer p) {
        if (p.isFallFlying()) return true;
        BotUnit u = BotUnit.directory.player(p);
        return u != null && u.shadow != null && u.shadow.mace != null && u.shadow.mace.lift != null && u.shadow.mace.lift.active();
    }
}
