package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.SimpleTargetPolicy;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.OrderView;
import io.github.noncontextual.playerecho.brain.perception.WorldTape;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

/** 跟随时打不打：只自卫还是参战，依据是什么 */
public final class CombatScope {
    private final BotUnit unit;

    CombatScope(BotUnit unit) {
        this.unit = unit;
    }

    /** 本 tick 新挨的那一下的攻击者（敌人），没有为 null */
    LivingEntity freshAttacker;
    float directDrop;
    /** 只自卫（跟随视距圈或牵引区，v3_contracts §7）：当前目标是只自卫放行的，或没有目标时处在只自卫 */
    public boolean combatDefendOnly() { return unit.targets.defendOnly(unit.target == null ? null : unit.target.getUUID()); }

    /** v3 契约 C0 过渡适配器（v3_contracts §1.1 / §1.3）：把现行选目标与命令结果写成契约类型，行为零变化；M2 / M4 各自替换 */
    record ContractFacts(io.github.noncontextual.playerecho.brain.core.TargetFacts target,
                         io.github.noncontextual.playerecho.brain.core.CommandParams command, HabitView habit,
                         boolean leaderElsewhere, boolean outOfScope, int hitAgo, Vec3 leashCentre, double idleRadius) {}

    ContractFacts prepareContractFacts(Snapshot s) {
        var target = unit.targets.facts();
        ServerPlayer p = unit.lastPlayer;
        boolean leaderElsewhere = p != null && unit.master != null && unit.view.anchor() == io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.LEADER
                && !WorldScope.same(unit.master, p) && !unit.followCombat.released(); // BF1128 #3
        var t = s.target();
        int hitAgo = p == null || t == null ? Integer.MAX_VALUE : io.github.noncontextual.playerecho.brain.core.SituationTags.hitAgo(unit.struckBy, t.id, BotUnit.now(p));
        Vec3 leashCentre = unit.targets.leash.active() ? unit.targets.leash.centre() : null;
        double radius = unit.holdSpot.idleRadius();
        // M4：命令的一半由命令层给（CommandLayer.params，v3_contracts §1.3）；听令停顿只在不是只自卫时（同旧 follow 的听令分支）
        var params = unit.command.params(unit.order, unit.view.anchor(), unit.view.station(), unit.command.hunt() != null || unit.huntTrail.huntUnknown != null && !Double.isNaN(unit.huntTrail.huntDir),
                (unit.answer.helping() || unit.answer.call() != null && !unit.order.move()) && !combatDefendOnly(), BotUnit.directory.formation().kind, unit.holdSpot.holdingCell() ? radius : unit.commandParams().followRadius());
        return new ContractFacts(target, params, unit.habits.profile(), leaderElsewhere, unit.targets.outOfScope(), hitAgo, leashCentre, radius);
    }

    void finishContractFacts(Snapshot s, Integer preparedWalls, ContractFacts facts) {
        s.ret = unit.returns;
        s.targetFacts = facts.target;
        if (BotUnit.observer.scanEnabled()) BotUnit.observer.threatSet(unit.id, s);
        s.situationState.bind(facts.habit);
        ServerPlayer p = unit.lastPlayer;
        s.leaderElsewhere = facts.leaderElsewhere;
        s.wallMask = preparedWalls != null ? preparedWalls : p == null ? 0 : wallMask(p);
        s.walledSides = Integer.bitCount(s.wallMask);
        s.outOfScope = facts.outOfScope;
        s.targetHitAgo = facts.hitAgo;
        s.directDrop = directDrop;
        s.struckBy = freshAttacker != null && directDrop > 0 ? freshAttacker.getId() : -1;
        s.leashCentre = facts.leashCentre;
        s.command = facts.command;
        if (p != null) unit.followCombat.arrived(BotUnit.vec(p.position()), s.command.anchor(), p.onGround());
    }

    /** STEP1226 */
    static int wallMask(ServerPlayer p) {
        var w = p.level();
        return wallMask(p.blockPosition(), pos -> w.getBlockState(pos).getCollisionShape(w, pos).isEmpty());
    }

    static int wallMask(net.minecraft.core.BlockPos feet, java.util.function.Predicate<net.minecraft.core.BlockPos> empty) {
        int n = 0;
        for (net.minecraft.core.Direction d : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            net.minecraft.core.BlockPos f = feet.relative(d), h = f.above();
            if (!empty.test(f) && !empty.test(h)) n |= Snapshot.side(d.getStepX(), d.getStepZ());
        }
        return n;
    }

    /** 目标层读：本 tick 新挨的那一下的攻击者；选中当前目标的来源；攻击指令的目标还没亲眼看见时的实体编号（没有为 -1） */
    public LivingEntity freshAttacker() {
        return freshAttacker;
    }

    io.github.noncontextual.playerecho.brain.core.SimpleTargetPolicy.Source targetHow() {
        return unit.targeting.simple.source();
    }

    int unseenAttackEntity() {
        return unit.atkId >= 0 && !unit.atkSeen ? unit.atkEntity : -1;
    }

    public double scopeRadius(int viewChunks) {
        return io.github.noncontextual.playerecho.brain.core.FollowCombatScope.radius(viewChunks);
    }

    /** 跟随视距圈的输入（目标层每 tick 在选目标前调） */
    void updateFollowCombat(ServerPlayer p, Player master) {
        UnitOrders.Order heard = unit.orderHeard == null ? null : unit.orderHeard.order();
        CommandLayer.Leader other = FollowRadius.other(unit.orderHeard, unit.view);
        boolean live = other != null || FollowRadius.live(p, master);
        double radius = live ? FollowRadius.limit(unit.orderHeard, scopeRadius(io.github.noncontextual.playerecho.brain.perception.Visibility.viewChunks(master instanceof ServerPlayer m ? m : p, p.level()))) : 0;
        unit.followCombat.update(heard, other != null ? other.id() : master != null ? master.getUUID() : BotUnit.directory.leader(unit), WorldScope.id(p), heard != null && "follow".equals(heard.type()), BotUnit.vec(p.position()),
                !live ? null : other != null ? other.pos() : BotUnit.vec(master.position()), radius, unit.calloutAnswer.scopeExempt(p), unit.commandParams().followRadius(), BotUnit.now(p), (long) unit.habits.profile().required("follow.absentFree"), (long) unit.habits.profile().required("follow.jumpGrace")); // BF1128 #3
    }

    /**
     * Use only evidence already acquired by the existing vision/hearing/damage path, never hidden current coordinates.
     * 目标层的约束要位置 / 够不够得着时才求（过滤本身在 ConstraintChain）。Boss 锁定的目标位置一直知道，没见过它也取得到
     */
    void scopeEvidence(ServerPlayer p, LivingEntity e, TargetLayer.Evidence out) {
        int id = e.getId(), now = BotUnit.now(p);
        boolean visual = unit.targets.sight.visual(id);
        Vec3 known = null;
        if (visual) {
            WorldTape.Frame frame = WorldTape.at(e, now, now - io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.OBSERVE);
            known = new Vec3(frame.x, frame.y, frame.z);
        } else if (unit.memory.id() == id && unit.memory.known()) known = unit.memory.belief(now);
        if (known == null) known = unit.heard(id);
        if (known == null && unit.hitFrom.containsKey(id)) known = BotUnit.vec(unit.hitFrom.get(id).at());
        if (known == null && unit.calloutAnswer.leaderMarked(e)) { net.minecraft.world.phys.Vec3 at = unit.leaderSeenAt(e); if (at != null) known = BotUnit.vec(at); } if (known == null && e.getUUID().equals(unit.bossLockNow)) known = BotUnit.vec(e.position());
        out.known = known;
        out.close = unit.targets.sight.body(id) && Sight.inReachSeen(p, e, Range.MELEE_REACH);
        out.attacked = attackedRecently(p, e);
    }

    /**
     * 近期打过我（fix-designs R3-6，唯一定义；只自卫放行 = 够得着 ∧ 这一条，ConstraintChain.DefendOnly）：ConstraintChain.ATTACKED_WINDOW tick 内打中过我。
     * 来源：本兵记的受击来源（struckBy，每个攻击者一条，本 tick 的 freshAttacker 当 tick 记进去）、受击位置记录（hitFrom）、原版受击记录
     * （getAttacker 只留最近一个，窗口按 getLastAttackedTime 算；补上没记 freshAttacker 的那一下，如托管中挨的）
     */
    boolean attackedRecently(ServerPlayer p, LivingEntity e) {
        int now = BotUnit.now(p), window = io.github.noncontextual.playerecho.brain.core.ConstraintChain.ATTACKED_WINDOW;
        Integer at = unit.struckBy.get(e.getId());
        if (at != null && now - at <= window) return true;
        BotUnit.HitFrom h = unit.hitFrom.get(e.getId());
        if (h != null && now - h.tick() <= window) return true;
        return p.getLastHurtByMob() == e && p.tickCount - p.getLastHurtByMobTimestamp() <= window;
    }
}
