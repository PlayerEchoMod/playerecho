package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.world.TeamCache;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.CallOut;
import io.github.noncontextual.playerecho.brain.perception.Seen;
import io.github.noncontextual.playerecho.brain.perception.WorldTape;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.TargetSelector;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.control.route.Goals;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import java.util.UUID;

/** 队友和首领喊话：听不听得见、去不去、去之前看哪 */
public final class CalloutAnswer {
    private final BotUnit unit;

    CalloutAnswer(BotUnit unit) {
        this.unit = unit;
    }

    io.github.noncontextual.playerecho.brain.core.HelpCall.Params helpParams;
    /** 呼救延迟的抽签：一条新随机流（C9 起收得到呼救的兵变多、有目标的不再收，不让收几声改动 rng 的序列） */
    Rng callRng;
    /**
     * "注意到"（§3.7.2）：e 在 t − 2 帧相对本兵 t − 2 帧朝向的视野半角内，且 r_judge tick 前也在。两边都读 WorldTape，
     * 第一次读到的实体只有当前帧，按当前帧算
     */
    boolean noticed(ServerPlayer p, LivingEntity e, long now, int[] rays) {
        if (!unit.vision.inCone(p, e)) return false;
        if (p.distanceTo(e) > BotUnit.NEAR_SIGHT || e.isShiftKeyDown()) {
            long frame = now - io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.OBSERVE;
            int r = unit.judgeTicks();
            if (!onScreenAt(p, e, now, frame) || !onScreenAt(p, e, now, frame - r)) return false;
        }
        if (!unit.targets.sight.bodies.containsKey(e.getId()) && io.github.noncontextual.playerecho.brain.perception.LosCache.needsCast(p, e, Seen.SCAN_TTL)
                && rays[0]++ >= BotUnit.SCAN_RAYS) return false;
        return unit.bodySeen(p, e);
    }

    boolean onScreenAt(ServerPlayer p, LivingEntity e, long now, long frame) {
        return unit.vision.inCone(WorldTape.at(p, now, frame), WorldTape.at(e, now, frame));
    }

    /** 记忆里的实体：leaderMemoryTicks 内见到的，否则 null */
    LivingEntity seen(int id, int tick, int now) {
        if (id < 0 || now - tick > unit.targeting.leaderMemory()) return null;
        return unit.lastPlayer.level().getEntity(id) instanceof LivingEntity l ? l : null;
    }

    /** 本兵现在跟的首领（NullArmy 在首领出手 / 挨打时据此找它的兵） */
    public UUID masterId() {
        return unit.master == null ? null : unit.master.getUUID();
    }

    /** 已记住首领与 other 的这次交手（同一对象 10 tick 内不重复做视线检查） */
    public boolean sawRecently(boolean attacker, int other, int now) {
        return attacker ? unit.seenAttackerId == other && now - unit.seenAttackerTick < 10 : unit.seenTargetId == other && now - unit.seenTargetTick < 10;
    }

    /** 首领出手 / 挨打的那一刻本兵看得见首领或对方（LeaderCalls.leaderEvent 做的视线检查）：记下对方与它当时的位置，leaderMemoryTicks 内有效 */
    public void sawLeaderFight(boolean attacker, int other, net.minecraft.world.phys.Vec3 at, int now) {
        if (attacker) {
            unit.seenAttackerId = other;
            unit.seenAttackerTick = now;
            unit.seenAttackerPos = at;
        } else {
            unit.seenTargetId = other;
            unit.seenTargetTick = now;
            unit.seenTargetPos = at;
        }
    }

    public double assistDrop() {
        return unit.targeting.params().assistDrop();
    }

    /**
     * 呼救（§6.10 小队喊话 + first_principles_1104 C9 首领呼救，同一条规则）：送到时没有目标（也没在应别的攻击者）才接，有目标的作废、不排队；
     * 接了就记下喊话那一刻攻击者的位置——远的跑过去（CommandSkill 读 calloutRun），近的 / 跑到了站住转头看（无目标时由 follow 转头），找到耐心用完；
     * 返回仍在应答的已知位置线索；获取回调先按该位置做屏幕角度门，合并后再按距离消耗视线预算（CALLOUT）
     */
    CallOut.Heard listen(ServerPlayer p, CallOut.Heard h, LivingEntity cur, int now, TargetSelector.Params tp) {
        Vec3 self = BotUnit.vec(p.position());
        if (unit.answer.offer(h, cur != null, self, now, helpParams())) BotUnit.observer.commandEvent(p, UnitObserver.Cmd.HEARD);
        CallOut.Heard a = unit.answer.active(cur != null, self, now, helpParams());
        if (a == null) return null;
        Entity e = p.level().getEntity(a.attacker());
        if (!(e instanceof LivingEntity l) || !enemyOf(p, l)) { unit.answer.drop(); return null; }
        return self.sub(a.at()).length() <= tp.dropRange() ? a : null;
    }

    /** 呼救的接收参数（习惯 callout.*） */
    io.github.noncontextual.playerecho.brain.core.HelpCall.Params helpParams() {
        if (helpParams == null) {
            HabitView h = unit.habits.profile();
            helpParams = new io.github.noncontextual.playerecho.brain.core.HelpCall.Params(unit.calloutLook, h.required("callout.runBeyond"), h.required("callout.arriveWithin"),
                    h.required("callout.answerSpeed"));
        }
        return helpParams;
    }

    /** 喊的那一刻收不收攻击者 attacker 的呼救（LeaderCalls.helpCall 筛接收者）：没有目标、没在应别人的 */
    public boolean acceptsCall(int attacker) {
        return io.github.noncontextual.playerecho.brain.core.HelpCall.accepts(unit.targeting.current() >= 0, unit.answer.attacker(), attacker);
    }

    public Rng callRng() {
        return callRng;
    }

    /** 呼救半径按谁的视距算：在线、同维度的首领，否则自己（假人 = 服务端视距） */
    public ServerPlayer callViewer(ServerPlayer p) {
        return unit.master instanceof ServerPlayer m && WorldScope.same(m, p) ? m : p;
    }

    /**
     * 跟随视距圈 / 牵引区对谁放行（同攻击指令的目标，FollowCombatScope.explicit / LeashZoneBand.exempt）：攻击指令的目标，否则在应 / 应过后仍是目标的呼救攻击者
     * （作者 11-07：呼救不看小队命令与牵引区）
     */
    UUID scopeExempt(ServerPlayer p) {
        UUID bossLock = unit.huntTrail.bossLock(p);
        // 作者 11-20（Goals.BOSS_SCOPE，B3-2 起默认开）：小兵跟着 Boss 用和真人首领同一套跟随视距圈，锁定目标不再放行；Boss 本人不限距离
        // Boss 军打起来时的攻击指令（JamatoBoss 驱动的 attack temp）也是锁定的一部分，同样不放行；呼救的攻击者照旧放行（作者 11-07）
        if (bossLock != null && Goals.BOSS_SCOPE && !BotUnit.bossFacts.bossPlayer().test(p.getUUID())) {
            int id = unit.answer.exempt(unit.targeting.current());
            UUID call = id >= 0 && p.level().getEntity(id) instanceof LivingEntity l ? l.getUUID() : null;
            return call == null || call.equals(bossLock) || call.equals(unit.view.attack()) ? null : call;
        }
        if (bossLock != null) return unit.lockOff != null ? unit.lockOff.getUUID() : unit.reach.divert != null ? unit.reach.divert.getUUID() : bossLock;
        UnitOrders.Temp heard = unit.orderHeard == null ? null : unit.orderHeard.temp();
        if (unit.view.attack() != null && (heard == null || !heard.primary())) return unit.view.attack();
        int id = unit.answer.exempt(unit.targeting.current());
        return id >= 0 && p.level().getEntity(id) instanceof LivingEntity l ? l.getUUID() : null;
    }

    /** 应呼救要跑去的点（喊话那一刻攻击者的位置）；站住看 / 没在应 / 只自卫为 null（NavService.calloutRun） */
    Vec3 calloutRun() {
        return unit.answer.runTo();
    }

    /** 应呼救跑过去（疾跑，不挂首领行程与足迹：目的地不是首领脚下） */
    void runToCall(ServerPlayer p, net.minecraft.world.phys.Vec3 dest) {
        unit.followBranch = "answer";
        unit.marching = true;
        unit.move(p, BotUnit.goal(p, Goals.Source.CALLOUT, dest, 2, true, false), true, null);
    }

    /** 正在找喊话里的攻击者（测试读，AC-BRAIN-3） */
    public boolean listeningCallout() {
        return unit.answer.call() != null;
    }

    /** 本 tick 有到期事件（喊话到达、正在找喊话里的攻击者、归队停顿结束）：LOD 降频时也叫醒决策 */
    boolean dueAt(long now) {
        return unit.command.wakeAt() == now || unit.memory.orienting(now);
    }

    /** 可打判定（leader_commands §3）：基本 ∧ ¬友军 ∧（姿态门槛 ∨ 反击 ∨ 攻击目标），攻击期间的限制另见 Stance（牵引区在目标层 LeashZoneBand）；无首领的兵按 isEnemy */
    public static boolean enemyOf(ServerPlayer p, Entity e) {
        if (!(e != p && e instanceof LivingEntity l && !e.isRemoved() && WorldScope.same(e, p) && l.isAlive())) return false;
        BotUnit u = BotUnit.directory.player(p);
        if (u != null && !u.standalone() && BotUnit.relations.ownPet(p, e))
            return Stance.counterOnly(p, l, u) && Stance.reachable(p, l, u);
        // 自己人永远不是目标（Relations）。独立单位（陪练、独立重锤手）的 owner 不算：它们可以被派去打自己的召唤者，只看记分板同队（同改前）
        if (u != null && u.standalone() || !BotUnit.directory.leaderImmune() ? TeamCache.teammate(p, e) : BotUnit.relations.friendly(p, u, e)) return false;
        return Stance.attackable(p, l, u) && Stance.reachable(p, l, u);
    }

    /** 本 tick 的首领目标 / 攻击者（selectTarget 开头算） */
    LivingEntity leaderTarget, leaderAttacker;
    boolean leaderMarked(Entity e) {
        return e != null && (e == leaderTarget || e == leaderAttacker);
    }

    /** 准星下是另一名活着的、约束允许打的敌人：它的实体 id，否则 −1（C8' Q3） */
    int enemyUnder(ServerPlayer p, net.minecraft.world.phys.HitResult h) {
        return h instanceof net.minecraft.world.phys.EntityHitResult eh && eh.getEntity() instanceof LivingEntity l && l != unit.target && l.isAlive()
                && enemyOf(p, l) && unit.targets.allows(p, l, false) ? l.getId() : -1;
    }

    /** 听到喊话时攻击者的位置（脚底）；没在听为 null */
    Vec3 calloutAt() {
        return unit.answer.call() == null ? null : unit.answer.call().at();
    }

    void faceCallout(ServerPlayer p, Vec3 at) {
        unit.followBranch = "listen";
        BotInput.proposeFace(p, "soldier", BotUnit.pos(at));
    }

    /** 本 tick 快照里的这名目标（B1a 延迟视图）；不是快照目标时为 null（将军远程段按作者裁定不改） */
    Snapshot.EnemyView seen(LivingEntity t) {
        Snapshot.EnemyView e = unit.shadow == null || unit.shadow.snap == null ? null : unit.shadow.snap.target();
        return e != null && t != null && e.id == t.getId() ? e : null;
    }
}
