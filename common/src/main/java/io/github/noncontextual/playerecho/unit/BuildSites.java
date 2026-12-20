package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.move.LeaderDeck;
import io.github.noncontextual.playerecho.move.LeaderTrails;
import io.github.noncontextual.playerecho.move.RoadWork;
import io.github.noncontextual.playerecho.move.Survival;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.control.route.Goals;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;

/** 打斗中搭圈、搭台：选落点、占位、卡住放弃 */
final class BuildSites {
    private final BotUnit unit;

    BuildSites(BotUnit unit) {
        this.unit = unit;
    }

    /** 寻路器这一 tick 在故意等（桥头排队、等让路、找不到路原地等）或在挖 / 搭（推进契约的 STEP） */
    boolean navWorking(ServerPlayer p) {
        int now = BotUnit.now(p);
        return unit.nav.queued(now) || unit.nav.waiting(now) || unit.nav.editing(now, 1) || unit.nav.waitingNoPath(now);
    }

    /** 门边作战平台（end_campaign §2.6）：这一 tick 在搭的环格与开始搭它的 tick */
    net.minecraft.core.BlockPos ringCell;
    int ringSince;
    /**
     * 门边作战平台（end_campaign §2.6 第 1 条）：首领在门边（跟随的目的地离返回门 DEST_ZONE 内）或在追龙、此刻够不着它（近战不在触及内，
     * 将军看不见它或在射程外）时，领一段弧补环格：寻路器精确目标走上那一格（下面空着就搭）。同一格 STALL tick 没搭上就对自己封掉。没活返回 false
     */
    boolean ringStep(ServerPlayer p) {
        boolean dragon = unit.target instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon;
        if (unit.target != null && !dragon) return false;
        if (dragon && (unit.crossbowSelected() ? io.github.noncontextual.playerecho.brain.perception.LosCache.clearRay(p, unit.target) && unit.dist <= NullTuning.get().rangedShootWithin : Sight.inReachSeen(p, unit.target, Range.MELEE_REACH + 1))) return false;
        if (unit.target == null) {
            if (unit.order == null || unit.order.dest() == null || unit.order.mode() != CommandLayer.Mode.FOLLOW && unit.order.mode() != CommandLayer.Mode.REGROUP) return false;
            if (!ringSite(p, unit.order.dest())) return false;
        }
        int now = BotUnit.now(p);
        EndRing.Stance entry = EndRing.entry(p, unit);
        if (entry != null) {
            ringCell = null;
            SoldierHands.lowerShield(p);
            ringWalk(p, entry.dest());
            return true;
        }
        var cell = EndRing.job(p, now, unit.atomFails);
        if (cell == null) {
            ringCell = null;
            return false;
        }
        if (!cell.equals(ringCell)) {
            ringCell = cell;
            ringSince = now;
        } else if (now - ringSince > EndRing.STALL) {
            banBuildCell(p, cell, false);
            ringCell = null;
            return false;
        }
        SoldierHands.lowerShield(p);
        ringBuild(p, cell);
        return true;
    }

    net.minecraft.world.phys.Vec3 ringEntry(ServerPlayer player) {
        EndRing.Stance entry = EndRing.entry(player, unit);
        return entry == null ? null : entry.dest();
    }

    BlockPos ringJob(ServerPlayer player) {
        return EndRing.job(player, player.level().getServer().getTickCount(), unit.atomFails);
    }

    int ringStall() {
        return EndRing.STALL;
    }

    void banBuildCell(ServerPlayer player, BlockPos cell, boolean deck) {
        EndRing.buildFailed(player, unit.atomFails, cell, deck, player.level().getServer().getTickCount());
    }

    /** 已有碗沿入口只走路；不能继承上一段首领行程的挖放授权。 */
    void ringWalk(ServerPlayer p, net.minecraft.world.phys.Vec3 entry) {
        unit.followBranch = "ringEntry";
        unit.nav.retarget(true);
        // 半径2会把坑壁前的身体当成已到达，必须实际跃上这一格；仍只寻步行路。
        unit.nav.leaderTrip(true, null, -1);
        unit.nav.stuckDigging.stuckDig(false);
        unit.navTo(p, BotUnit.goal(p, Goals.Source.RING_ENTRY, entry, 0, false, true), false, null, null, false);
    }

    /** 跟随的目的地在返回门 DEST_ZONE 内（门边平台收活；旧 ringStep 与 v3 EndRing 技能共用） */
    boolean ringSite(ServerPlayer p, Vec3 dest) {
        EndRing.Site site = EndRing.site(p.level());
        if (site != null && Math.hypot(dest.x() - (site.ox() + 0.5), dest.z() - (site.oz() + 0.5)) <= EndRing.DEST_ZONE) return true;
        // 首领身边的台面（LeaderDeck）：站到首领那一层的兵补身边的缝，同一个指令技能执行
        return deckSite(p);
    }

    /** 同一首领、同一世界的兵数（begin 每 tick 写，LeaderDeck 判断台面够不够站用） */
    int crowdCount;
    boolean deckSite(ServerPlayer p) {
        // 飞上来的收尾还没做完（手里拿着鞘翅等着换回胸甲）时不领补缝的活：补缝要切到方块格，和收尾抢快捷栏（AC-HOTBAR-1 实测 鞘翅 ↔ 末地石 频闪 1 次）
        if (unit.shadow != null && unit.shadow.mace != null && unit.shadow.mace.lift.active()) return false;
        // 手上有往上搭的名额 / 在圈上等名额的兵在垫柱子，不领拓宽的活
        if (LeaderDeck.WIDE && (unit.nav.climb.held() || unit.nav.climb.waitingOnRing())) return false;
        return SoldierNavHost.casualBuild(unit.orderHeard) && LeaderDeck.site(p, unit.master, unit.nav.climb.platformR());
    }

    /**
     * 补脚边的一格台面（LeaderDeck 领的脚格 cell，紧挨着自己站的格）：潜行挪到自己这一格朝那边的边上，手上拿方块，
     * 对着要放的那一格（脚下那一层）看过去，站稳了就放。放法同 RoadWork（原版贴着脚下那块的侧面放）
     */
    void deckBuild(ServerPlayer p, net.minecraft.core.BlockPos cell) {
        unit.followBranch = "deck";
        unit.goals.set(BotUnit.goal(p, Goals.Source.DECK, net.minecraft.world.phys.Vec3.atBottomCenterOf(cell), 0, false, true), BotUnit.now(p));
        // 一次只干一样搭的活：路边的可选路活（RoadWork）让给补台面，放掉它的桥头认领（不放的话 deck 这一路不调寻路，路活的「目的地挪了 / 不安全就取消」
        // 一直不跑，认领一直挡着别人；11-15 AC-ROAD-BOUNDARY：首领传走后补台面接手，路活 3 tick 内没取消）
        unit.nav.cancelRoadWork(); deckActiveAt = BotUnit.now(p);
        net.minecraft.core.BlockPos at = cell.below();
        // 同寻路执行器搭一格的做法（StepExecutor BRIDGE）：潜行朝要放的那格一直走（原版潜行不会走下边缘，身体自己停在探出去的位置，
        // 眼睛过了边才看得见脚下那块的侧面），每 tick 试着放，放上了就不再往前
        BotInput.proposeFace(p, "soldier", net.minecraft.world.phys.Vec3.atCenterOf(at));
        boolean clicked = Survival.place(p, at);
        BotInput input = BotInput.of(p);
        input.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, "deckBuild", true);
        input.bridgeEdge = true;
        input.edgeWork();
        input.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SPRINT, "deckBuild", false);
        LeaderDeck.ticks++;
        if (p.getDeltaMovement().horizontalDistanceSqr() > 0.0004) LeaderDeck.moving++;
        if (clicked) LeaderDeck.built++;
        else BotInput.proposeSteer(p, "soldier", new net.minecraft.world.phys.Vec3(at.getX() + 0.5 - p.getX(), 0, at.getZ() + 0.5 - p.getZ()));
    }

    /** 这名兵现在该补的台面缝（脚格）；没活为 null */
    net.minecraft.core.BlockPos deckJob(ServerPlayer p) {
        long t = BotUnit.now(p);
        // 没活时隔一轮再问，有活时每 tick 续领。
        if (!deckSite(p) || t < deckRetryAt) return null;
        net.minecraft.core.BlockPos cell = LeaderDeck.job(p, unit.master, unit.nav.climb.platformR(), crowdCount, unit.atomFails, t);
        if (cell == null) deckRetryAt = t + LeaderDeck.RETRY; else deckActiveAt = t;
        return cell;
    }

    long deckRetryAt = Long.MIN_VALUE, deckActiveAt = Long.MIN_VALUE;
    boolean building(long tick, BotInput in) { return tick - deckActiveAt <= 2 || LeaderDeck.handBusy(tick, in.buildAt, deckRetryAt); }

    /** 精确目标走上这一环格，下面空着就搭 */
    void ringBuild(ServerPlayer p, net.minecraft.core.BlockPos cell) {
        unit.followBranch = "ring"; deckActiveAt = BotUnit.now(p);
        unit.nav.fixedConstructionGoal(cell, BotUnit.now(p));
        unit.nav.leaderTrip(true, null, -1);
        unit.navTo(p, BotUnit.goal(p, Goals.Source.RING_BUILD, new net.minecraft.world.phys.Vec3(cell.getX() + 0.5, cell.getY(), cell.getZ() + 0.5), 0, false, true), false, null, null, true);
    }

    /** 站在阵位上不走时也登记首领的足迹：首领起步之前走过的格也要记着；返回足迹（赶路时挂） */
    io.github.noncontextual.playerecho.brain.control.nav.LeaderTrail footprints(ServerPlayer p) {
        unit.followBranchTick = BotUnit.now(p);
        return LeaderTrails.of(p.level().getServer(), unit.anchorUuid(unit.master));
    }
}
