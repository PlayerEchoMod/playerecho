package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.brain.core.ConstraintChain;
import io.github.noncontextual.playerecho.brain.core.Dbg;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.input.InputSession;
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
        unit.combatScope.updateFollowCombat(p, master);
        double written = unit.orderHeard == null || unit.orderHeard.order() == null ? 0 : unit.orderHeard.order().radius();
        leash.pick(written);
        unit.followCombat.pick(written);
        leash.update(unit.view.leashAt(), unit.view.leash(), unit.calloutAnswer.scopeExempt(p), BotUnit.vec(p.position()), unit.returnArrive());
        attackRule.update(unit.combatScope.unseenAttackEntity());
        LivingEntity t = unit.targetPick.selectTarget(p);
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

    /** 队友报了 e 的位置，值不值得转头去看：按报来的位置算，在本兵的活动范围和进线内 */
    public boolean mayTake(ServerPlayer p, LivingEntity e) {
        Vec3 at = BotUnit.vec(e.position());
        return p.distanceTo(e) <= unit.targeting.params().acquireRange() && !defendOnly(e.getUUID())
                && (!unit.followCombat.bounded() || unit.followCombat.inside(e.getUUID(), at) && !unit.followCombat.tooFarToPick(e.getUUID(), at)) && leash.within(at, false);
    }

    private static final Dbg.Gate CALLOUTS = Dbg.Gate.strict(100);

    /** 被敌人 a 打中：把它喊给附近的队友（§6.10） */
    void shout(ServerPlayer p, LivingEntity a, int now) {
        int n = BotUnit.directory.shout(unit, p, a, now);
        if (n > 0) {
            unit.observer.commandEvent(p, UnitObserver.Cmd.SHOUT);
            // 同一兵被同一人连打只每 100 tick 打一行（0.8.9 实机 4256 行同一对，TODO 4zal）
            String suffix = InputSession.debug ? CALLOUTS.line(p.getUUID(), a.getName().getString(), now) : null;
            if (suffix != null) ModLog.LOG.info("[callout] {} hit by {} -> {} squadmates{}", p.getName().getString(), a.getName().getString(), n, suffix);
        }
    }

    ConstraintChain.Seen seen(ServerPlayer p, LivingEntity e) {
        return ev.bind(p, e);
    }

    /** 当前或上一个交战的人（F5-1218）：不管背对还是侧对，没被墙挡住就知道它在哪；吃、逃、在空中时也一样 */
    boolean glance(ServerPlayer p, LivingEntity e) {
        return io.github.noncontextual.playerecho.brain.perception.Seen.Camera.glances(unit.habits.profile(), p.level().getServer().getTickCount(), p.getId()) && (e.getId() == unit.targeting.current() || e.getUUID().equals(curFoe) || e.getUUID().equals(lastFoe))
                && io.github.noncontextual.playerecho.brain.perception.Visibility.body(p, e, io.github.noncontextual.playerecho.brain.perception.Seen.TARGET_TTL, true);
    }

    /** 每秒切一次 F5，看这么几 tick */
    private static final int LOOK_EVERY = 20, LOOK_FOR = 4, LOOK_HOLD = 10;
    private final java.util.Map<Integer, Integer> lookedUp = new java.util.HashMap<>();

    /** 完全体隔一会儿切 F5 扫一圈：头顶有谁拿着锤、没被墙挡住就看到，看到了就一直盯到他落地（COUNTER1218） */
    boolean overhead(ServerPlayer p, int id) {
        int now = p.level().getServer().getTickCount();
        lookedUp.values().removeIf(t -> now - t > LOOK_HOLD);
        if (Math.floorMod(now + p.getId(), LOOK_EVERY) >= LOOK_FOR && !lookedUp.containsKey(id)) return false;
        if (!(p.level().getEntity(id) instanceof LivingEntity e) || e.getY() - p.getY() < 2
                || !io.github.noncontextual.playerecho.brain.perception.Visibility.body(p, e, io.github.noncontextual.playerecho.brain.perception.Seen.TARGET_TTL, true)) return false;
        lookedUp.put(id, now);
        return true;
    }

    private UUID curFoe, lastFoe;

    /** 最近交战的两个人：换人时才往后挪；目标没了不动，否则刚死的那个会把上一个挤掉 */
    void foe(LivingEntity e) {
        if (e == null || e.getUUID().equals(curFoe)) return;
        lastFoe = curFoe;
        curFoe = e.getUUID();
    }

    void rememberVisible(ServerPlayer observer, LivingEntity target, int now) {
        remember(observer, target, now, true);
    }

    void remember(ServerPlayer observer, LivingEntity target, int now, boolean inView) {
        WorldTape.Frame f = WorldTape.at(target, now, now - SnapshotBuilder.OBSERVE);
        WorldTape.Frame g = WorldTape.at(target, now, f.tick - 3);
        double dt = Math.max(1, f.tick - g.tick);
        Vec3 v = g.tick < f.tick ? new Vec3((f.x - g.x) / dt, (f.y - g.y) / dt, (f.z - g.z) / dt) : Vec3.ZERO;
        if (sight.body(target.getId()) && "mace".equals(f.mainClass)) unit.memory.sawMace(now);
        Vec3 at = new Vec3(f.x, f.y, f.z), vel = v.x() * v.x() + v.z() * v.z() > 1.0 ? Vec3.ZERO : v;
        double floor = f.onGround ? f.y : observer.onGround() ? observer.getY() : Double.NEGATIVE_INFINITY;
        if (inView) unit.memory.saw(now, at, vel, floor);
        else unit.memory.glanced(now, at, vel, floor);
    }

    private static final int LOCK_LINE_GAP = 100;
    private long lockLineAt = Long.MIN_VALUE / 2;
    private String lockLine;

    /** Boss 锁定的目标为什么没当上目标（诊断）：不在线 / 换了世界 / 不能锁 / 托管 / 哪条约束 */
    String lockWhy(ServerPlayer p, java.util.UUID lock) {
        if (escrowRule.active()) return "escrow";
        LivingEntity h = MaceKit.huntTarget(p, lock);
        if (h == null) {
            var q = p.level().getServer().getPlayerList().getPlayer(lock);
            return q == null ? "not online or not loaded" : !WorldScope.same(q, p) ? "other world"
                    : "not lockable (alive=" + q.isAlive() + " combat=" + io.github.noncontextual.playerecho.world.TargetMode.permitsCombat(q) + " teammate=" + io.github.noncontextual.playerecho.world.TeamCache.teammate(p, q) + ")";
        }
        String rule = chain.refusedBy(seen(p, h), true);
        return rule != null ? "constraint " + rule : "passes every gate, marked unreachable=" + unit.targeting.simple.marked(h.getId(), p.level().getServer().getTickCount());
    }

    private void conclude(ServerPlayer p, LivingEntity t) {
        long now = p.level().getServer().getTickCount();
        if (t == null && unit.bossLockNow != null && now - lockLineAt >= LOCK_LINE_GAP) {
            lockLineAt = now;
            String why = unit.bossLockNow + ": " + lockWhy(p, unit.bossLockNow);
            if (!why.equals(lockLine)) io.github.noncontextual.playerecho.brain.core.ModLog.LOG.info("[lock] {} t{} no target while locked on {}", p.getName().getString(), now, why);
            lockLine = why;
        }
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
            origin = ConstraintChain.source(unit.combatScope.targetHow(), t == unit.combatScope.freshAttacker(), t.getUUID().equals(unit.view.attack()));
        }
        inScope = !leash.active() || leash.within(seen(p, t).known(), false);
        PURSUERS.mark(unit.id, unit.owner, WorldScope.id(p), id, since, now);
    }

    int ahead(ServerPlayer p, LivingEntity e, long now) {
        return PURSUERS.ahead(unit.id, unit.owner, WorldScope.id(p), e.getId(), e.getId() == id ? since : now, now);
    }

    /**
     * 同目标人数饱和（R1126 H7）：按同军排在前面的人数算追它的收益，与留在原处比（PursuerRanks.worth，参数每兵习惯 crowd.joinHalf / joinStay）。
     * 当前目标按自己入场的 tick 排，别的按此刻加入排；玩家（作者 11-26「只对生物饱和」）、指定攻击 / 呼救放行的目标、近期打过我的（自卫）不吃饱和
     */
    boolean worth(ServerPlayer p, LivingEntity e) {
        if (unit.followCombat.explicit(e.getUUID()) || unit.combatScope.attackedRecently(p, e)) return true;
        long now = p.level().getServer().getTickCount();
        int ahead = ahead(p, e, now);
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
        boolean defend = unit.combatScope.combatDefendOnly();
        // 地面优先（design/ground_first.md）：受限空中目标照样是目标（看它、反射不变），但按只自卫给：不切到打、不追，进触及才还手
        boolean air = id >= 0 && unit.targetPick.targetAirRestricted();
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
            unit.combatScope.scopeEvidence(p, e, this);
        }
    }
}
