package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Contact;
import io.github.noncontextual.playerecho.brain.perception.LosCache;
import io.github.noncontextual.playerecho.brain.core.Fluid;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.input.Hands;
import io.github.noncontextual.playerecho.input.MovementAxes;
import io.github.noncontextual.playerecho.brain.perception.PlayerIndex;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.control.route.Goals;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import java.util.ArrayList;
import java.util.List;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.brain.mech.InvPrint;
import io.github.noncontextual.playerecho.brain.mech.Lean;

/** 近战走位按键：进退、跳劈、追击、队友让位 */
final class MeleeKeys {
    private final BotUnit unit;
    private final WeaponLane lane = new WeaponLane();

    MeleeKeys(BotUnit unit) {
        this.unit = unit;
    }

    /**
     * 近战族的阶段（返回值写进 Snapshot.fight）：游击后撤窗口（只游击打法，按键由打法交）→ 看不见去找 → 栖龙站位 → 接近；在触及内且看得见 = 交战，
     * 出手 / 侧移 / 举盾 / 瞄准归零件。隔着墙够得着也打不到（准星被方块挡住）：先绕过去 / 挖进去，不对着墙挥空。
     */
    io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step melee(ServerPlayer p, LivingEntity target, boolean skirmish,
                                                                             boolean wasEngaged, boolean keepLoadedBow, boolean ordinary, boolean maceStyle) {
        return melee(p, target, skirmish, wasEngaged, keepLoadedBow, ordinary, maceStyle, null, null, null);
    }

    io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step melee(ServerPlayer p, LivingEntity target, boolean skirmish,
                                                                             boolean wasEngaged, boolean keepLoadedBow, boolean ordinary, boolean maceStyle, Boolean ray,
                                                                             FightMotion motion, Integer weapon) {
        long factsTime = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        float cd = p.getAttackStrengthScale(0.5f);
        double d = motion == null ? p.distanceTo(target) : motion.distance;
        io.github.noncontextual.playerecho.brain.core.Prof.lap("fight:bodyFacts", factsTime);
        var snap = unit.shadow == null ? null : unit.shadow.snap;
        boolean free = snap == null || !snap.handAssigned();
        boolean fallback = !maceStyle && free && (snap == null || snap.mace.weapon(snap.inv.selected) == null);
        if (free && keepLoadedBow && ItemCaps.crossbow(p.getMainHandItem())) Hands.hold(p, "soldier", p.getInventory().getSelectedSlot());
        // 游击后撤窗口（命令层只在游击阵型开窗口）：按键由游击打法这一 tick 交（retreatStep）
        if (skirmish && unit.command.retreating()) return io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.walk(io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.RETREAT);
        if (!unit.targetSeen()) {
            if (fallback && !keepLoadedBow && !unit.planDigging) SoldierHands.holdWeapon(unit, p, weapon); // W3 R3 L5 A
            if (free && cd >= NullTuning.get().cooldownTarget) SoldierHands.lowerShield(p);
            return unit.seek(p, target) ? io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.walk(io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.SEEK) : io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.stand(io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.SEEK);
        }
        io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step front = dragonFront(p, target, cd, maceStyle);
        if (front != null) return front;
        long chaseTime = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        chaseInput(p, target, motion);
        boolean reach = Sight.inReachSeen(p, target, Range.MELEE_REACH) && ((ray != null ? ray : io.github.noncontextual.playerecho.brain.perception.LosCache.clearRay(p, target))
                || unit.shadow.snap != null && unit.shadow.snap.bodyExposed(target.getId()));
        io.github.noncontextual.playerecho.brain.core.Prof.lap("fight:chaseAndReach", chaseTime);
        if (fallback && keepLoadedBow && reach) SoldierHands.holdWeapon(unit, p, weapon);
        unit.nav.suppressCrit(false);
        // 只在接近段（上一 tick 还没在触及内交战）判留暴击：交战中自己跳劈的下落不算追击的最后一跳
        if (!wasEngaged) unit.nav.critTick(p);
        if (!reach) {
            if (fallback && !keepLoadedBow && !unit.planDigging) SoldierHands.holdWeapon(unit, p, weapon); // W3 R3 L5 A
            if (free && cd >= NullTuning.get().cooldownTarget) SoldierHands.lowerShield(p);
            if (ordinary && !maceStyle && !unit.holdSpot.standing() && unit.shadow.snap.target() != null
                    && unit.shadow.snap.target().id == target.getId()
                    && unit.shadow.footwork.waitForOpening(unit.shadow.snap, unit.habits.profile(),
                        unit.shadow.engage.current() != null && !(unit.shadow.engage.current().skill == unit.shadow.sprint && unit.shadow.footwork.knock(unit.shadow.snap.tick))
                            && !io.github.noncontextual.playerecho.brain.skill.melee.PlainHit.holdingOnly(unit.shadow.engage.current(), unit.shadow.snap, unit.habits.profile())
                        || unit.shadow.sprint.pendingFootwork() || unit.shadow.mobilityCommitted()
                        || unit.nav.bridging((int)unit.shadow.snap.tick) || unit.nav.climbing((int)unit.shadow.snap.tick))) {
                BotInput.proposeFace(p, "soldier", unit.aim(target));
                return io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.stand(io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.APPROACH);
            }
            net.minecraft.world.phys.Vec3 dest = motion != null ? motion.meleePoint()
                    : d > 4 ? unit.approachPoint(p, target) : unit.seenPos(target);
            approach(p, target, dest);
            return io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.walk(io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.APPROACH);
        }
        return new io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step(io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.ENGAGE, false, false);
    }

    void approach(ServerPlayer p, LivingEntity target, net.minecraft.world.phys.Vec3 dest) {
        unit.move(p, BotUnit.goal(p, Goals.Source.ATTACK, dest, Range.MELEE_REACH, true, false), MovementAxes.useAllowsSprint(p), target);
    }

    /**
     * 栖息的龙打头（end_campaign §2.7）：站在龙身体正前方的扇区、不进两侧翅膀的推飞区（外扩 1 格，DragonFront.launchZone）、够得着就照常交战（瞄准点快照里优先头 / 脖子）；
     * 在翅膀范围里或扇区外、或这里够不着时，先走到 DragonStance.spot 再打，到了还够不着就看着它等（故意站着）。不适用返回 null
     */
    io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step dragonFront(ServerPlayer p, LivingEntity target, float cd, boolean maceStyle) {
        if (!(target instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon d) || !io.github.noncontextual.playerecho.brain.mech.BowlProbe.perched(d)) return null;
        boolean bad = DragonStance.bad(p, d), reach = Sight.inReachSeen(p, target, Range.MELEE_REACH) && io.github.noncontextual.playerecho.brain.perception.LosCache.clearRay(p, target);
        if (!bad && reach) return null;
        net.minecraft.world.phys.Vec3 spot = DragonStance.spot(p, d, Range.MELEE_REACH);
        if (spot == null) return null;
        if (unit.shadow == null || unit.shadow.snap == null || !unit.shadow.snap.handAssigned()) {
            if (!maceStyle) SoldierHands.holdWeapon(unit, p);
            if (cd >= NullTuning.get().cooldownTarget) SoldierHands.lowerShield(p);
        }
        if (!bad && Math.hypot(spot.x - p.getX(), spot.z - p.getZ()) < 0.6) {
            BotInput.proposeFace(p, "soldier", unit.aim(target));
            return io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.stand(io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.APPROACH);
        }
        // 不过门边站位的收半径（EndRing.stance）：头前的站位常在离中心 7–8 格，收到 6.5 会落回推飞区里（11-01 种子 1：近战整局只打中 16 次）
        unit.navTo(p, BotUnit.goal(p, Goals.Source.ATTACK, spot, 0.6, false, false), false, target, unit.seenPos(target), false);
        return io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.walk(io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.APPROACH);
    }

    /** 目标看到的速度在"我 → 它"方向上的分量（格 / tick，正 = 离我而去） */
    double receding(ServerPlayer p, LivingEntity t) {
        Snapshot.EnemyView e = unit.calloutAnswer.seen(t);
        if (e == null) return 0;
        net.minecraft.world.phys.Vec3 at = unit.seenPos(t);
        double dx = at.x - p.getX(), dz = at.z - p.getZ(), h = Math.hypot(dx, dz);
        Vec3 v = e.lead();
        return h < 1e-6 ? 0 : (v.x() * dx + v.z() * dz) / h;
    }

    /**
     * 步态的追打信息（docs/NAVIGATION.md §5.1）：按看到的位置（B1a 延迟视图）算目标离我而去的速度与水平距离，
     * Navigator 据此判追击（目标在拉开）并在追击的最后一跳留暴击
     */
    record FightMotion(net.minecraft.world.phys.Vec3 self, net.minecraft.world.phys.Vec3 actual,
                       net.minecraft.world.phys.Vec3 seen, net.minecraft.world.phys.Vec3 velocity,
                       io.github.noncontextual.playerecho.brain.core.FormationKind formation, int slot, double distance, double radial, double horizontal,
                       net.minecraft.world.phys.Vec3 approach) {
        net.minecraft.world.phys.Vec3 meleePoint() { return distance > 4 ? approach : seen; }
    }

    java.util.function.Supplier<FightMotion> prepareFightMotion(ServerPlayer p, LivingEntity target, Snapshot s) {
        if (target == null) return () -> null;
        var self = p.position();
        var actual = target.position();
        var velocity = unit.lead;
        var formation = BotUnit.directory.formation().kind;
        int slot = unit.command.slot(), id = target.getId();
        return () -> {
            Snapshot.EnemyView view = s.target();
            boolean matched = view != null && view.id == id;
            return fightMotion(self, actual, matched ? BotUnit.pos(view.pos) : actual, matched ? BotUnit.pos(view.lead()) : velocity, formation, slot);
        };
    }

    boolean validFightMotion(ServerPlayer p, LivingEntity target, FightMotion motion) {
        var view = unit.calloutAnswer.seen(target);
        return motion != null && p.position().equals(motion.self) && target.position().equals(motion.actual)
                && unit.seenPos(target).equals(motion.seen) && (view == null ? unit.lead : BotUnit.pos(view.lead())).equals(motion.velocity)
                && BotUnit.directory.formation().kind == motion.formation && unit.command.slot() == motion.slot;
    }

    static FightMotion fightMotion(net.minecraft.world.phys.Vec3 self, net.minecraft.world.phys.Vec3 actual,
                                           net.minecraft.world.phys.Vec3 seen, net.minecraft.world.phys.Vec3 velocity,
                                           io.github.noncontextual.playerecho.brain.core.FormationKind formation, int slot) {
        double dx = seen.x - self.x, dz = seen.z - self.z, h = Math.hypot(dx, dz);
        float ax = (float) (self.x - actual.x), ay = (float) (self.y - actual.y), az = (float) (self.z - actual.z);
        float distance = net.minecraft.util.Mth.sqrt(ax * ax + ay * ay + az * az);
        var approach = BotUnit.pos(CommandLayer.approachPoint(formation, BotUnit.vec(self), BotUnit.vec(seen), slot));
        return new FightMotion(self, actual, seen, velocity, formation, slot, distance,
                h < 1e-6 ? 0 : (velocity.x * dx + velocity.z * dz) / h, h, approach);
    }

    void chaseInput(ServerPlayer p, LivingEntity t, FightMotion motion) {
        if (motion != null) {
            unit.nav.chaseInput(motion.radial, motion.horizontal);
            return;
        }
        chaseInput(p, t);
    }

    void chaseInput(ServerPlayer p, LivingEntity t) {
        Snapshot.EnemyView e = unit.calloutAnswer.seen(t);
        net.minecraft.world.phys.Vec3 at = unit.seenPos(t);
        double dx = at.x - p.getX(), dz = at.z - p.getZ(), h = Math.hypot(dx, dz);
        net.minecraft.world.phys.Vec3 v = e != null ? BotUnit.pos(e.lead()) : unit.lead;
        unit.nav.chaseInput(h < 1e-6 ? 0 : (v.x * dx + v.z * dz) / h, h);
    }

    /**
     * 空闲的感知（快照 idle，docs/SKILLS.md §4.7 Idle）：快捷栏哪些格有东西；这一 tick 谁空手捶了我；附近有没有敌人；
     * 没有目标时再看 8 格内看得见的自己人（含首领），最近的 4 个，各自看起来闲不闲（几乎没动、没挥手、没用物品、没挨打）、在不在我的触及内、准星在不在他身上
     */
    void idleView(ServerPlayer p, Snapshot.IdleView v, int now, boolean inventoryPrepared) {
        IdleFacts.idleViewFor(p, v, unit.target != null, unit.target != null || now - unit.lastEnemyContact < 100, unit.master, BotUnit.directory.leader(unit), idleScan, inventoryPrepared);
        long it = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        v.greetingSafe = !unit.nav.editing(now, 8) && !unit.nav.bridging(now) && !unit.nav.climbing(now) && !BotInput.of(p).mining.breaking();
        // LOD 降频时每 4 tick 才建一次快照：事件留 8 tick（Idle 的连续空闲间隔），过期作废（审计 #11）
        if (unit.pokedBy >= 0 && now - unit.pokedAt <= 8) {
            v.hitBy = unit.pokedBy;
            v.hitByLeader = unit.pokedByLeader;
            unit.pokedBy = -1;
        }
        io.github.noncontextual.playerecho.brain.core.Prof.lap("idle:greetSafe", it);
    }

    /** 本兵这一 tick 的待机扫描（IdleScan，S2 / S3）：host.mateNear 照它重放 */
    final IdleScan idleScan = new IdleScan();
    /** 快照事实 host.mateNear：8 格内有看得见、活着的自己人（判据同 idleViewFor 收 mates，有目标时也算） */
    boolean mateNear(ServerPlayer p) {
        // S3：同一快照里待机扫描已经按同一判据收过近处自己人并问过一部分视线，照索引次序重放（没问过的照旧问 LosCache）
        if (IdleScan.MATE_NEAR && idleScan.valid(p, p.level().getServer().getTickCount())) {
            if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.core.Prof.count("s3:replay", 1);
            boolean any = idleScan.mateNear(p, IdleFacts.IDLE_MATE_LOS_TTL);
            if (InvPrint.VERIFY) InvPrint.check("mateNear", any == mateNearScan(p), p.getName().getString());
            return any;
        }
        return mateNearScan(p);
    }

    record Neighbors(List<Player> mates, List<Player> players) {}

    java.util.function.Supplier<Neighbors> prepareMateCandidates(ServerPlayer p, Snapshot s) {
        if (!Lean.BRAIN || unit.holdSpot.standing() || unit.target == null) return null;
        var query = PlayerIndex.snapshotNear(p.level(), p.getX(), p.getY(), p.getZ(), WeaponLane.NEAR);
        return () -> {
            var candidates = new ArrayList<Player>();
            var players = WeaponLane.needed(unit, s) ? new ArrayList<Player>() : null;
            query.collect(e -> {
                if (e == p || !(e instanceof Player other)) return;
                if (players != null) players.add(other);
                if (p.distanceTo(other) <= 8 && IdleFacts.mate(p, other, unit.master, unit.owner)) candidates.add(other);
            });
            return new Neighbors(candidates, players);
        };
    }

    boolean mateNear(ServerPlayer p, Neighbors candidates, Snapshot s) {
        try {
            long t = io.github.noncontextual.playerecho.brain.core.Prof.t0();
            if (io.github.noncontextual.playerecho.brain.mt.Mt.on) MtSense.spear(p, unit, s.mace.spear);
            var nearby = lane.observe(p, unit, s, candidates);
            io.github.noncontextual.playerecho.brain.core.Prof.lap("mace:spear", t);
            if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.core.Prof.count("b2:maceFill", 1);
            return mateNear(p, nearby, s, candidates != null);
        } finally {
            lane.clear();
        }
    }

    private boolean mateNear(ServerPlayer p, List<Player> candidates, Snapshot s, boolean sifted) {
        var friends = s.host.friends;
        friends.clear();
        boolean collect = unit.target != null;
        boolean all = collect && Fluid.carried(s.inv);
        if (candidates == null && !collect) return mateNear(p);
        if (candidates == null) {
            var near = new ArrayList<Player>();
            PlayerIndex.query(p.level(), p.getX(), p.getY(), p.getZ(), WeaponLane.NEAR, le -> {
                if (le instanceof Player e && e != p) near.add(e);
            });
            candidates = near;
        }
        for (Player e : candidates) {
            if (!sifted && (!IdleFacts.mate(p, e, unit.master, unit.owner) || p.distanceTo(e) > 8)) continue;
            if (!all && !friends.isEmpty() && LosCache.needsCast(p, e, IdleFacts.IDLE_MATE_LOS_TTL)) continue;
            if (!LosCache.canSee(p, e, IdleFacts.IDLE_MATE_LOS_TTL, false)) continue;
            if (!collect) return true;
            Vec3 pos = BotUnit.vec(e.position());
            Vec3 v = pos.sub(new Vec3(e.xo, e.yo, e.zo));
            friends.add(new Contact.Body(pos, v.length() > 1 ? Vec3.ZERO : v,
                    Contact.exposed(e.isOnFire()), e.getMainHandItem().is(net.minecraft.world.item.Items.COBWEB)
                    ? BotUnit.vec(e.getLookAngle()) : null));
            if (!all && friends.size() >= 3) break;
        }
        return !friends.isEmpty();
    }

    /** 改前的 mateNear（S3 关时、或这一 tick 没做待机扫描时） */
    boolean mateNearScan(ServerPlayer p) {
        boolean[] any = {false};
        io.github.noncontextual.playerecho.brain.perception.PlayerIndex.query(p.level(), p.getX(), p.getY(), p.getZ(), WeaponLane.NEAR, le -> {
            if (!any[0] && le instanceof Player e && IdleFacts.mate(p, e, unit.master, unit.owner) && p.distanceTo(e) <= 8
                    && io.github.noncontextual.playerecho.brain.perception.LosCache.canSee(p, e, IdleFacts.IDLE_MATE_LOS_TTL, false)) any[0] = true;
        });
        return any[0];
    }

    /** 快照门 host.chaseCrit：追击时松了疾跑、在空中等着暴击 */
    boolean chaseCritGate(ServerPlayer p) {
        return unit.nav.critSetup(p);
    }
}
