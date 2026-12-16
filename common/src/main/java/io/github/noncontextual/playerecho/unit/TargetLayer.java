package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.brain.core.ConstraintChain;
import io.github.noncontextual.playerecho.brain.core.LeashZoneBand;
import io.github.noncontextual.playerecho.brain.core.PursuerRanks;
import io.github.noncontextual.playerecho.brain.core.TargetFacts;
import io.github.noncontextual.playerecho.brain.core.TargetSource;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder;
import io.github.noncontextual.playerecho.brain.perception.WorldTape;
import java.util.List;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

/**
 * 交战目标 = FIGHT 需要的来源（brain_v3_target v3.1 §2.2，v3_contracts §1.1），与「命令是 COMMAND 的来源」对称，不单列一层。每兵一份，每 tick：
 * 托管中不出目标（EscrowBody）→ 更新约束（跟随视距圈 / 只自卫 / 牵引区（驻扎 / 巡逻 / 自由活动）/ 攻击指定）→ 来源（追猎 / 保持 / 护主 / 喊话 / 最近的敌人：感知部分仍是
 * BotUnit.selectTarget，它每处「能不能当目标」问本层 allows / acquirable）→ 结论 facts（hasTarget 标签只读它）。
 * 收编 BotUnit 的 scopeAllowed（过滤）、updateFollowCombat 的调用、contractFacts 的目标半边。感知事实（看见 / 记得 / 听到的位置）由宿主惰性给
 */
public final class TargetLayer {
    private final BotUnit unit;
    public final ConstraintChain.EscrowBody escrowRule = new ConstraintChain.EscrowBody();
    final ConstraintChain.FollowScope followRule;
    final ConstraintChain.DefendOnly defendRule;
    final ConstraintChain.AttackOrder attackRule = new ConstraintChain.AttackOrder();
    public final LeashZoneBand leash;
    private final ConstraintChain chain;
    private final Evidence ev = new Evidence();

    /** 本 tick 的实体证据。名牌只授权定位，不授权触及或出手。 */
    static final class Sight {
        final java.util.Map<Integer, Boolean> bodies = new java.util.HashMap<>();
        final java.util.Set<Integer> labels = new java.util.HashSet<>();

        boolean body(int id) { return Boolean.TRUE.equals(bodies.get(id)); }
        boolean visual(int id) { return body(id) || labels.contains(id); }
        void clear() { bodies.clear(); labels.clear(); }
    }

    final Sight sight = new Sight();
    /** 本 tick 结论：目标编号、它从哪来（换目标那一 tick 定）、是否在全部约束的进线内 */
    private int id = -1, originId = -1;
    private TargetSource origin = TargetSource.NONE;
    private boolean inScope = true;
    /** R1126 H7：同军同目标的追击名次（全服一份）；since = 本兵开始追当前目标的 tick */
    static final PursuerRanks PURSUERS = new PursuerRanks();
    private long since;

    TargetLayer(BotUnit unit) {
        this.unit = unit;
        ev.unit = unit;
        followRule = new ConstraintChain.FollowScope(unit.followCombat);
        leash = new LeashZoneBand(unit.returns);
        defendRule = new ConstraintChain.DefendOnly(unit.followCombat, leash);
        // 表序 = 诊断里报的约束名顺序；约束都不改归队状态（只自卫承诺由需要层开，v3_contracts §7；牵引区只在到位 / 区关掉时解除）
        chain = new ConstraintChain(List.of(escrowRule, followRule, defendRule, leash), List.of(attackRule));
    }

    /** 本 tick 的目标（BotUnit.begin 调；托管分支也经这里） */
    LivingEntity select(ServerPlayer p, Player master) {
        sight.clear();
        followRule.fresh();
        leash.fresh();
        escrowRule.update(EquipmentEscrow.held(p));
        // 托管中不出目标（显装还没换回）
        if (escrowRule.active()) {
            unit.dropTarget(p);
            conclude(p, null);
            return null;
        }
        unit.updateFollowCombat(p, master);
        leash.update(unit.view.leashAt(), unit.view.leash(), unit.scopeExempt(p), BotUnit.vec(p.position()), unit.returnArrive());
        attackRule.update(unit.unseenAttackEntity());
        LivingEntity t = unit.selectTarget(p);
        conclude(p, t);
        return t;
    }

    /** 每处「这个敌人能不能当目标」：retained = 保留当前目标 / 追猎（看退出线），否则 = 新获取（看进入线） */
    boolean allows(ServerPlayer p, LivingEntity e, boolean retained) {
        return e != null && chain.allows(seen(p, e), retained);
    }

    /** 自扫描获取（最近的敌人）多问的一段：攻击指定的目标没亲眼看见前不经扫描获取 */
    boolean acquirable(ServerPlayer p, LivingEntity e) {
        return chain.acquirable(seen(p, e));
    }

    ConstraintChain.Seen seen(ServerPlayer p, LivingEntity e) {
        return ev.bind(p, e);
    }

    void rememberVisible(ServerPlayer observer, LivingEntity target, int now) {
        WorldTape.Frame f = WorldTape.at(target, now, now - SnapshotBuilder.OBSERVE);
        WorldTape.Frame g = WorldTape.at(target, now, f.tick - 3);
        double dt = Math.max(1, f.tick - g.tick);
        Vec3 v = g.tick < f.tick ? new Vec3((f.x - g.x) / dt, (f.y - g.y) / dt, (f.z - g.z) / dt) : Vec3.ZERO;
        if (sight.body(target.getId()) && "mace".equals(f.mainClass)) unit.memory.sawMace(now);
        unit.memory.saw(now, new Vec3(f.x, f.y, f.z), v.x() * v.x() + v.z() * v.z() > 1.0 ? Vec3.ZERO : v,
                f.onGround ? f.y : observer.onGround() ? observer.getY() : Double.NEGATIVE_INFINITY);
    }

    private void conclude(ServerPlayer p, LivingEntity t) {
        long now = p.level().getServer().getTickCount();
        if (t == null) {
            id = originId = -1;
            origin = TargetSource.NONE;
            inScope = true;
            PURSUERS.mark(unit.id, unit.owner, WorldScope.id(p), -1, 0, now);
            return;
        }
        id = t.getId();
        if (id != originId) {
            originId = id;
            since = now;
            origin = ConstraintChain.source(unit.targetHow(), t == unit.freshAttacker(), t.getUUID().equals(unit.view.attack()));
        }
        inScope = !leash.active() || leash.within(seen(p, t).known(), false);
        PURSUERS.mark(unit.id, unit.owner, WorldScope.id(p), id, since, now);
    }

    /**
     * 同目标人数饱和（R1126 H7）：按同军排在前面的人数算追它的收益，与留在原处比（PursuerRanks.worth，参数每兵习惯 crowd.joinHalf / joinStay）。
     * 当前目标按自己入场的 tick 排，别的按此刻加入排；玩家（作者 11-26「只对生物饱和」）、指定攻击 / 呼救放行的目标、近期打过我的（自卫）不吃饱和
     */
    boolean worth(ServerPlayer p, LivingEntity e) {
        if (unit.followCombat.explicit(e.getUUID()) || unit.attackedRecently(p, e)) return true;
        long now = p.level().getServer().getTickCount();
        int ahead = PURSUERS.ahead(unit.id, unit.owner, WorldScope.id(p), e.getId(), e.getId() == id ? since : now, now);
        var h = unit.habits.profile();
        return PursuerRanks.worth(e instanceof Player, ahead, h.num("crowd.joinHalf", 4), h.num("crowd.joinStay", 0.15));
    }

    /** 本 tick 出界（情境 outOfScope，ConstraintChain.outOfScope）：跟随 = 自己在视距圈外；牵引区 = 挡掉过外线外的敌人或自己在外线外 */
    boolean outOfScope() {
        return ConstraintChain.outOfScope(unit.followCombat, leash);
    }

    /** 本 tick 跟随视距圈挡掉过已知在圈外的敌人（诊断，[regroup] 行；不再是出界） */
    boolean followRejected() {
        return followRule.rejected();
    }

    /** 对这个敌人（当前目标，没有为 null）只自卫：跟随视距圈或牵引区（BotUnit.combatDefendOnly） */
    boolean defendOnly(UUID current) {
        return defendRule.defendOnly(current);
    }

    /**
     * 结论（宿主建快照后调，contractFacts）：defendOnly 按此刻（命令层与到位判定之后，同 Snapshot.combatDefendOnly）；
     * scope = 生效的约束名（escrow > defendOnly > air > leash > follow > attack > none）。总是新实例（hasTarget 凭它与缺省 NONE 区分宿主有没有填）
     */
    public TargetFacts facts() {
        boolean defend = unit.combatDefendOnly();
        // 地面优先（design/ground_first.md）：受限空中目标照样是目标（看它、反射不变），但按只自卫给：不切到打、不追，进触及才还手
        boolean air = id >= 0 && unit.targetAirRestricted();
        String scope = escrowRule.active() ? escrowRule.id() : defend ? defendRule.id() : air ? "air" : leash.active() ? leash.id()
                : followRule.active() ? followRule.id() : attackRule.active() ? attackRule.id() : "none";
        return new TargetFacts(id, origin, inScope, defend || air, scope, air);
    }

    /** 约束眼里的敌人：位置、够不够得着、近期打没打过我按需才问宿主（只用已经合法获得的感知，不读隐藏坐标） */
    static final class Evidence implements ConstraintChain.Seen {
        private BotUnit unit;
        private ServerPlayer p;
        private LivingEntity e;
        private boolean done;
        Vec3 known;
        boolean close, attacked;

        Evidence bind(ServerPlayer p, LivingEntity e) {
            this.p = p;
            this.e = e;
            done = false;
            return this;
        }

        @Override
        public int id() {
            return e.getId();
        }

        @Override
        public UUID uuid() {
            return e.getUUID();
        }

        @Override
        public Vec3 known() {
            resolve();
            return known;
        }

        @Override
        public boolean close() {
            resolve();
            return close;
        }

        @Override
        public boolean attackedMe() {
            resolve();
            return attacked;
        }

        private void resolve() {
            if (done) return;
            done = true;
            unit.scopeEvidence(p, e, this);
        }
    }
}
