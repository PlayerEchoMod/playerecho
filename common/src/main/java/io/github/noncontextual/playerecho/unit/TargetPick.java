package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.input.Crosshair;
import io.github.noncontextual.playerecho.brain.core.SimpleTargetPolicy;
import io.github.noncontextual.playerecho.brain.perception.PlayerIndex;
import io.github.noncontextual.playerecho.brain.core.CallOut;
import io.github.noncontextual.playerecho.brain.perception.Seen;
import io.github.noncontextual.playerecho.brain.core.Notice;
import io.github.noncontextual.playerecho.brain.perception.WorldTape;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.TargetSelector;
import io.github.noncontextual.playerecho.brain.core.PvpTargetPriority;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** 选目标：看得见的、打过我的、首领标记的，按距离和能不能打排 */
public final class TargetPick {
    private final BotUnit unit;

    TargetPick(BotUnit unit) {
        this.unit = unit;
    }

    /** Explicit attack, retained legal target, then nearest legally perceived candidate from all sources. 目标层的感知来源（TargetLayer.select 调，约束问 targets） */
    public LivingEntity selectTarget(ServerPlayer p) {
        if (!BotUnit.observer.scanEnabled()) return selectTarget0(p);
        long t = System.nanoTime();
        int before = unit.targeting.current();
        probeOffered = probeVis = probeRays = 0;
        probeScanned = false;
        LivingEntity r = selectTarget0(p);
        long ns = System.nanoTime() - t;
        String branch = unit.targeting.source() == SimpleTargetPolicy.Source.EXPLICIT ? "hunt" : probeScanned ? "scan" : r != null ? "retained" : "none";
        BotUnit.observer.select(branch, probeOffered, probeRays, probeVis, ns, unit.targeting.current() != before, BotUnit.observer.distance(p, r), String.valueOf(unit.targeting.source()));
        return r;
    }

    /** G2 测量（ScanProbe）：本次选目标进 Scan 的候选、验视线的次数、投的射线、有没有扫描 */
    int probeOffered, probeVis, probeRays;
    boolean probeScanned;
    LivingEntity selectTarget0(ServerPlayer p) {
        int now = p.level().getServer().getTickCount();
        // 地面优先（design/ground_first.md）：步兵、没有会用的远程或拉升手段才分类候选；一 tick 定一次
        groundFirst = GROUND_FIRST && io.github.noncontextual.playerecho.brain.core.GroundFirst.infantry(SoldierNavHost.inFlight(p), unit.hostAirBusy)
                && !io.github.noncontextual.playerecho.brain.core.GroundFirst.means(SoldierHands.hasAmmo(p), unit.hostLiftMeans);
        // 在应的呼救不在此清：跑过去 / 转头找攻击者要持续到 HelpCall 的耐心用完（C2 / C9；原每 tick 清空使喊话只活一 tick）
        // Sounds update an already known target or an explicit hunt; they never acquire an unrelated enemy.
        // 听觉总开关（hearing_off.md，12-16 起默认开）：关着时不取、不遍历声音、不抽数，听到过的全清
        boolean wantsSound = unit.targeting.current() >= 0 || unit.command.hunt() != null;
        if (!io.github.noncontextual.playerecho.brain.perception.HearingSwitch.on()) {
            unit.ear.off(now);
            if (wantsSound && BotUnit.observer.scanEnabled()) BotUnit.observer.soundsOff();
        } else if (wantsSound) unit.listenSounds(p, now);
        else unit.ear.idle(now);
        // Boss 战锁定（JamatoBoss.lockFor）：本场的目标当追猎目标，位置一直知道，不看视线、不忘
        // 锁定期间被别的敌人近身打中：按本兵的偏好改打它（lockReaction），改打的那名走同一条追猎分支
        UUID bossLock = unit.huntTrail.bossLock(p);
        LivingEntity h = unit.lockOff != null ? unit.lockOff : MaceKit.huntTarget(p, bossLock != null ? bossLock : unit.command.hunt());
        if (h != unit.huntTrail.huntUnknown) unit.huntTrail.huntDir = Double.NaN;
        unit.huntTrail.huntUnknown = null;
        boolean locked = bossLock != null && unit.lockOff == null && h != null;
        LivingEntity d = unit.reach.divert = locked ? unit.reach.divert : null;
        if (d != null && !(d.isAlive() && CalloutAnswer.enemyOf(p, d) && !unit.targeting.simple.marked(d.getId(), now) && unit.huntTrail.canHunt(p, d, now, false))) d = unit.reach.divert = null;
        if (d != null || h != null && unit.huntTrail.canHunt(p, h, now, locked)) {
            LivingEntity chosen = d != null ? d : h;
            unit.huntTrail.huntDir = Double.NaN;
            unit.commitTarget(p, now, new SimpleTargetPolicy.Choice(chosen.getId(), SimpleTargetPolicy.Source.EXPLICIT), chosen, locked && d == null);
            if (locked) watchReach(p, chosen, d == null, now);
            return chosen;
        }
        unit.huntTrail.huntDirection(p, unit.combatScope.combatDefendOnly() && !unit.followCombat.explicit(h == null ? null : h.getUUID()) ? null : h, now);
        TargetSelector.Params tp = unit.targeting.params();
        unit.calloutAnswer.leaderTarget = unit.calloutAnswer.seen(unit.seenTargetId, unit.seenTargetTick, now);
        unit.calloutAnswer.leaderAttacker = unit.calloutAnswer.seen(unit.seenAttackerId, unit.seenAttackerTick, now);
        LivingEntity cur = unit.current(p, tp);
        // 同一追猎目标已经过退出线和遗忘判定，不能在保留分支再掷一次。
        boolean tried = cur != null && cur == h && unit.targeting.source() == SimpleTargetPolicy.Source.EXPLICIT;
        boolean allowed = cur != null && !tried && unit.targets.allows(p, cur, true);
        boolean searching = allowed && !unit.targets.sight.visual(cur.getId()) && !unit.ear.heardNow(cur.getId()) && unit.combatScope.freshAttacker != cur;
        boolean arrived = searching && unit.huntTrail.arrivedAt(p, now);
        boolean forgot = searching && !unit.hostAirBusy && unit.memory.lost(now, unit.memoryRng, unit.huntTrail.named(cur, bossLock), arrived);
        boolean curAir = allowed && airRestricted(p, cur, now);
        boolean unreachable = allowed && stalledPursuit(p, cur, curAir, now, tp);
        if (unreachable) unit.targeting.simple.rejectCurrent(now);
        boolean valid = allowed && !forgot && !unreachable && unit.targets.worth(p, cur);
        boolean retain = unit.targeting.simple.airHold.retain(valid ? cur.getId() : -1, now, curAir);
        int before = unit.targeting.current(), rays[] = {0};
        CallOut.Heard heard = unit.callOut.poll(now);
        unit.heardAttackCallout(heard);
        CallOut.Heard acquiringCall = unit.calloutAnswer.listen(p, heard, retain ? cur : null, now, tp);
        long acquired = unit.targeting.simple.lastAcquiredTick();
        boolean pinned = searching || bossLock != null || unit.targeting.source() == SimpleTargetPolicy.Source.EXPLICIT; SimpleTargetPolicy.Choice near = retain && !unit.hostAirBusy && !pinned && !curAir && cur.onGround() && Math.floorMod(now + p.getId(), Math.max(1, tp.considerEvery())) == 0 ? nearestAcquisition(p, now, tp, rays, acquiringCall) : null; int nearId = near != null && near.id() >= 0 && near.id() != cur.getId() && p.level().getEntity(near.id()) instanceof LivingEntity ne && unit.bodySeen(p, ne) ? near.id() : -1;
        int urgent = urgentRetaliation(p, cur, retain, now);
        int threatTo = urgent >= 0 ? urgent : !retain || unit.hostAirBusy ? -1 : unit.targeting.threat.challenger(cur.getId(), now, acquired == Long.MIN_VALUE ? Long.MAX_VALUE : now - acquired, t -> t == cur.getId() && pinned ? 0 : t == nearId || t == cur.getId() ? p.distanceTo(t == nearId ? p.level().getEntity(t) : cur) : unit.hitFrom.containsKey(t) ? p.position().distanceTo(unit.hitFrom.get(t).at()) : Double.MAX_VALUE,
                t -> t == nearId || threatLegal(p, t, now), nearId);
        SimpleTargetPolicy.Choice found = retain && threatTo < 0 && arrived ? nearestAcquisition(p, now, tp, rays, acquiringCall) : null, instead = found == null || found.id() < 0 || found.id() == cur.getId() || p.level().getEntity(found.id()) instanceof LivingEntity alt && unit.bodySeen(p, alt) ? found : null; // SR1210 TURN1212
        var choice = SimpleTargetPolicy.chooseNearest(() -> -1,
                () -> retain && threatTo < 0 && (instead == null || instead.id() < 0 || instead.id() == before) ? before : -1,
                () -> threatTo >= 0 ? new SimpleTargetPolicy.Choice(threatTo, unit.hitFrom.containsKey(threatTo) ? SimpleTargetPolicy.Source.HIT_BY : SimpleTargetPolicy.Source.NEAREST) : instead != null ? instead : nearestAcquisition(p, now, tp, rays, acquiringCall));
        probeRays = rays[0];
        LivingEntity chosen = choice.id() >= 0 && p.level().getEntity(choice.id()) instanceof LivingEntity e ? e : null;
        int id = unit.commitTarget(p, now, choice, chosen, false);
        targetAir = chosen != null && (chosen == cur ? curAir : airRestricted(p, chosen, now));
        unit.crowd.release();
        unit.reach.forget(id);
        if (InputSession.stats) {
            BotUnit.observer.selected(p, id, id != before ? id < 0 ? "drop" : "acquire" : null);
            if (before < 0 && chosen != null) BotUnit.observer.acquired(p, p.distanceTo(chosen), unit.targets.sight.body(id) ? 0 : unit.targets.sight.visual(id) ? 1 : 2);
        }
        return chosen;
    }

    private boolean normalAcquisition(SimpleTargetPolicy.Candidates candidates) {
        for (int i = 0; i < candidates.size(); i++)
            if (candidates.get(i).source() != SimpleTargetPolicy.Source.NEAREST) return false;
        return true;
    }

    private double pvpScore(ServerPlayer p, LivingEntity target, double distance, boolean melee, int now) {
        BotUnit.HitFrom hit = unit.hitFrom.get(target.getId());
        double recentHit = hit == null ? 0.0 : PvpTargetPriority.hitBonus(now - hit.tick());
        int focus = managedBot(target) && distance <= PvpTargetPriority.FOCUS_RANGE && melee ? pvpFocus(p, target) : 0;
        return PvpTargetPriority.score(distance, melee, recentHit, focus);
    }

    private boolean managedBot(LivingEntity entity) {
        return entity instanceof ServerPlayer player && BotUnit.directory.player(player) != null;
    }

    private int pvpFocus(ServerPlayer p, LivingEntity target) {
        int[] focus = {0};
        if (!(target.level() instanceof ServerLevel world)) return 0;
        PlayerIndex.query(world, target.getX(), target.getY(), target.getZ(), PvpTargetPriority.FOCUS_RANGE, entity -> {
            if (!(entity instanceof ServerPlayer ally) || ally == p) return;
            BotUnit other = BotUnit.directory.player(ally);
            if (other == null || other.target != target || unit.standalone() || other.standalone()) return;
            if (LeaderArmy.ofUnit(unit)
                    .sameHolder(LeaderArmy.ofUnit(other))) focus[0]++;
        });
        return focus[0];
    }

    private int urgentRetaliation(ServerPlayer p, LivingEntity current, boolean retain, int now) {
        LivingEntity attacker = unit.combatScope.freshAttacker;
        if (!retain || current == null || attacker == null || attacker == current || !attacker.isAlive()) return -1;
        if (!CalloutAnswer.enemyOf(p, attacker) || unit.targeting.simple.marked(attacker.getId(), now)
                || !unit.targets.allows(p, attacker, false) || airRestricted(p, attacker, now)) return -1;
        boolean currentInReach = unit.targetSeen() && Crosshair.inReach(p, current, Range.MELEE_REACH);
        boolean attackerInReach = unit.bodySeen(p, attacker) && Crosshair.inReach(p, attacker, Range.MELEE_REACH);
        return !currentInReach && attackerInReach ? attacker.getId() : -1;
    }

    /** 仇恨换目标的候选：知道它在哪（受击位置记录在）、是敌人、战斗设置允许打、值得打、不是受限空中目标 */
    boolean threatLegal(ServerPlayer p, int id, int now) {
        return unit.hitFrom.containsKey(id) && p.level().getEntity(id) instanceof LivingEntity e && e.isAlive() && CalloutAnswer.enemyOf(p, e) && !unit.targeting.simple.marked(id, now) && unit.targets.allows(p, e, true) && unit.targets.worth(p, e) && !airRestricted(p, e, now);
    }

    boolean stalledPursuit(ServerPlayer p, LivingEntity cur, boolean curAir, int now, TargetSelector.Params tp) {
        return stallTicks(p, cur, unit.targets.sight.visual(cur.getId()), curAir, now) >= tp.forgetTicks() && !SoldierHands.hasAmmo(p);
    }

    /** 离上一次朝 cur 有进展过了多少 tick；known = 兵此刻知道它在哪（看得见本人或名牌，或 Boss 锁定给的位置） */
    int stallTicks(ServerPlayer p, LivingEntity cur, boolean known, boolean curAir, int now) {
        // 不可达只按知道它在哪时的进展判（看不见时离它多远是兵不知道的信息，那段时间交给遗忘）
        // 在挖 / 搭着往它那边开路也算进展（0.7.2：挖铁栏杆、搭桥要几十 tick 距离不变，原来会被判成够不着丢掉目标）
        // 4l：绕向包围方位时离它的距离本来就不缩短；它看得见地在逃（离我而去 ≥ 0.1 格 / tick）时追不近是比速度，不是路不通——都算进展
        // 受限空中目标不追（地面优先），不追就谈不上进展，不计不可达
        return unit.reach.stall(cur.getId(), p.distanceTo(cur), unit.nav.pathId(), unit.nav.pathRemaining(), !known || unit.hostAirBusy || curAir || Crosshair.inReach(p, cur, Range.MELEE_REACH)
                || unit.nav.editing((int) now, 20) || unit.targets.sight.body(cur.getId()) && unit.meleeKeys.receding(p, cur) >= 0.1 || unit.shadow != null && unit.shadow.bow != null && unit.shadow.bow.engagedWithin(now, 1), now); // BF1127 #5
    }

    /** Boss 锁定（及因它改打的那名）位置一直知道，看不见也照算没进展；弩上了弹且看得见它的算在打（ReachWatch.scan） */
    void watchReach(ServerPlayer p, LivingEntity t, boolean lock, int now) {
        int stall = stallTicks(p, t, (lock || unit.targets.sight.visual(t.getId())) && !(unit.targets.sight.body(t.getId()) && SoldierHands.hasAmmo(p)), unit.hostAirBusy || airRestricted(p, t, now), now);
        if (unit.reach.scan(p, t, stall >= ReachWatch.STALL || unit.targeting.simple.marked(t.getId(), now), now,
                e -> CalloutAnswer.enemyOf(p, e) && !unit.targeting.simple.marked(e.getId(), now) && unit.targets.allows(p, e, false) && unit.targets.worth(p, e) && !airRestricted(p, e, now), e -> unit.bodySeen(p, e)))
            unit.targeting.simple.rejectCurrent(now);
    }

    record KnownTarget(UUID uuid, Vec3 at, long observedAt) {}

    record TargetOffer(LivingEntity entity, Vec3 at, long observedAt, SimpleTargetPolicy.Source source, boolean contact, int scanIndex, double coarseDistance) {}

    final Map<Integer, KnownTarget> acquisitionKnown = new HashMap<>();
    net.minecraft.server.level.ServerLevel acquisitionWorld;
    void offerTarget(Map<Integer, TargetOffer> offers, LivingEntity e, Vec3 at, long observedAt, SimpleTargetPolicy.Source source, boolean contact, int scanIndex) {
        if (e == null || at == null) return;
        TargetOffer old = offers.get(e.getId());
        if (old != null) {
            int scanned = scanIndex >= 0 ? scanIndex : old.scanIndex();
            // A coarse spatial identity is not a newer observation of an unseen attacker.
            if (old.contact() || !contact && old.observedAt() >= observedAt) {
                offers.put(e.getId(), new TargetOffer(old.entity(), old.at(), old.observedAt(), old.source(), old.contact(), scanned, old.coarseDistance()));
                return;
            }
            scanIndex = scanned;
        }
        offers.put(e.getId(), new TargetOffer(e, at, observedAt, source, contact, scanIndex, Double.NaN));
    }

    /** Coarse spatial candidates have no observed position until perception succeeds. */
    void offerSpatialTarget(Map<Integer, TargetOffer> offers, LivingEntity e, int scanIndex, double distanceSquared) {
        TargetOffer old = offers.get(e.getId());
        offers.put(e.getId(), old == null
                ? new TargetOffer(e, null, Long.MIN_VALUE, SimpleTargetPolicy.Source.NEAREST, false, scanIndex, distanceSquared)
                : new TargetOffer(old.entity(), old.at(), old.observedAt(), old.source(), old.contact(), scanIndex, distanceSquared));
    }

    /** Merge known clues and bounded spatial identities, then spend visibility rays in distance order. */
    SimpleTargetPolicy.Choice nearestAcquisition(ServerPlayer p, int now, TargetSelector.Params tp, int[] rays, CallOut.Heard heardCall) {
        var world = p.level();
        boolean probe = BotUnit.observer.scanEnabled();
        if (acquisitionWorld != world) { acquisitionKnown.clear(); acquisitionWorld = world; }
        Map<Integer, TargetOffer> offers = new java.util.LinkedHashMap<>();
        if (world.getEntity(unit.hitBy) instanceof LivingEntity e && unit.hitFrom.containsKey(unit.hitBy))
            offerTarget(offers, e, BotUnit.vec(unit.hitFrom.get(unit.hitBy).at()), unit.hitFrom.get(unit.hitBy).tick(), SimpleTargetPolicy.Source.HIT_BY, true, -1);
        if (world.getEntity(unit.xhairHit) instanceof LivingEntity e && unit.bodySeen(p, e)) {
            WorldTape.Frame f = WorldTape.at(e, now, now - io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.OBSERVE);
            offerTarget(offers, e, new Vec3(f.x, f.y, f.z), f.tick, SimpleTargetPolicy.Source.XHAIR, false, -1);
        }
        double assist = Math.max(tp.acquireRange(), tp.assistRange());
        if (unit.calloutAnswer.leaderTarget != null && unit.seenTargetPos != null && p.position().distanceToSqr(unit.seenTargetPos) <= assist * assist)
            offerTarget(offers, unit.calloutAnswer.leaderTarget, BotUnit.vec(unit.seenTargetPos), unit.seenTargetTick, SimpleTargetPolicy.Source.LEADER, false, -1);
        if (unit.calloutAnswer.leaderAttacker != null && unit.seenAttackerPos != null && p.position().distanceToSqr(unit.seenAttackerPos) <= assist * assist)
            offerTarget(offers, unit.calloutAnswer.leaderAttacker, BotUnit.vec(unit.seenAttackerPos), unit.seenAttackerTick, SimpleTargetPolicy.Source.LEADER, false, -1);
        if (heardCall != null && world.getEntity(heardCall.attacker()) instanceof LivingEntity e
                && Notice.onScreen(BotUnit.vec(p.getEyePosition()), p.getYRot(), p.getXRot(),
                        new Vec3(heardCall.at().x(), heardCall.at().y() + e.getEyeHeight(), heardCall.at().z()), unit.noticeFov, unit.noticeFovV))
            offerTarget(offers, e, heardCall.at(), heardCall.due(), SimpleTargetPolicy.Source.CALLOUT, false, -1);
        double radius = SimpleTargetPolicy.scanRadius(now, unit.phase, tp.acquireRange());
        if (radius <= 0 && offers.isEmpty()) return new SimpleTargetPolicy.Choice(-1, SimpleTargetPolicy.Source.NONE);
        for (var known : acquisitionKnown.entrySet()) {
            Vec3 at = known.getValue().at();
            if (world.getEntity(known.getKey()) instanceof LivingEntity e && e.getUUID().equals(known.getValue().uuid())
                    && p.position().distanceToSqr(at.x(), at.y(), at.z()) <= tp.acquireRange() * tp.acquireRange())
                offerTarget(offers, e, at, known.getValue().observedAt(), SimpleTargetPolicy.Source.NEAREST, false, -1);
        }
        SimpleTargetPolicy.Scan scan = radius > 0 ? unit.targeting.simple.scan(radius) : null;
        if (scan != null) {
            probeScanned = true;
            scan.begin(radius * radius);
            java.util.function.Consumer<LivingEntity> offer = e -> {
                if (e == unit.huntTrail.huntUnknown || !CalloutAnswer.enemyOf(p, e) || unit.targeting.simple.marked(e.getId(), now)) return;
                if (probe) { probeOffered++; BotUnit.observer.offered(p.distanceTo(e)); }
                scan.offer(e.getId(), p.distanceToSqr(e));
            };
            PlayerIndex.query(world, p.getX(), p.getY(), p.getZ(), radius, offer::accept);
            io.github.noncontextual.playerecho.brain.perception.MobIndex.box(world, p.getBoundingBox().inflate(Math.min(radius, BotUnit.MOB_RANGE)), e -> CalloutAnswer.enemyOf(p, e), offer);
            for (int i = 0; i < scan.size(); i++) {
                if (!(world.getEntity(scan.id(i)) instanceof LivingEntity e)) continue;
                offerSpatialTarget(offers, e, i, scan.distanceSquared(i));
            }
            if (scan.size() == 0) scan.reset();
        }
        var ordered = new SimpleTargetPolicy.Candidates();
        for (var e : offers.values()) ordered.offer(e.entity().getId(), e.at() == null ? e.coarseDistance()
                : p.position().distanceToSqr(e.at().x(), e.at().y(), e.at().z()) * unit.favor.scale(e.entity(), now), e.source());
        boolean[] examined = new boolean[SimpleTargetPolicy.Scan.CAP];
        var viable = new SimpleTargetPolicy.Candidates();
        for (int i = 0; i < ordered.size(); i++) {
            TargetOffer offered = offers.get(ordered.get(i).id());
            LivingEntity e = offered.entity();
            boolean legal = e.isAlive() && CalloutAnswer.enemyOf(p, e) && !unit.targeting.simple.marked(e.getId(), now);
            if (legal && !offered.contact() && !unit.targets.sight.bodies.containsKey(e.getId())
                    && io.github.noncontextual.playerecho.brain.perception.LosCache.needsCast(p, e, Seen.SCAN_TTL) && rays[0] >= BotUnit.SCAN_RAYS) continue;
            if (offered.scanIndex() >= 0) examined[offered.scanIndex()] = true;
            if (legal && !offered.contact() && !unit.targets.worth(p, e)) continue;
            boolean visible = legal && (offered.contact() ? !unit.targets.defendOnly(e.getUUID()) || unit.bodySeen(p, e) : simpleVisible(p, e, now, rays));
            if (visible && !offered.contact() && unit.targeting.current() < 0 && unit.vision.of(p, e, Seen.SCAN_TTL, true)) BotUnit.directory.report(unit, p, e, now);
            legal = visible && unit.targets.allows(p, e, false) && (offered.contact() || unit.targets.acquirable(p, e)) && !airRestricted(p, e, now);
            if (!legal) { acquisitionKnown.remove(e.getId()); continue; }
            Vec3 at = offered.at();
            if (!offered.contact()) {
                WorldTape.Frame f = WorldTape.at(e, now, now - io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.OBSERVE);
                at = new Vec3(f.x, f.y, f.z);
                rememberAcquisition(p, e, at, f.tick);
            }
            if (probe) probeVis++;
            viable.offer(e.getId(), p.position().distanceToSqr(at.x(), at.y(), at.z()) * unit.favor.scale(e, now), offered.source());
        }
        if (scan != null) for (int i = 0; i < scan.size() && examined[i]; i++) scan.examined(i);
        if (viable.size() == 0) return new SimpleTargetPolicy.Choice(-1, SimpleTargetPolicy.Source.NONE);
        var picked = viable.get(0);
        if (normalAcquisition(viable)) {
            double bestScore = -1.0;
            SimpleTargetPolicy.Candidate best = null;
            for (int i = 0; i < viable.size(); i++) {
                var candidate = viable.get(i);
                TargetOffer offer = offers.get(candidate.id());
                LivingEntity e = offer.entity();
                double distance = Math.sqrt(candidate.distanceSquared());
                boolean melee = Crosshair.inReach(p, e, Range.MELEE_REACH) && unit.bodySeen(p, e);
                double score = pvpScore(p, e, distance, melee, now);
                if (score > bestScore) {
                    bestScore = score;
                    best = candidate;
                }
            }
            if (best != null) picked = best;
        }
        if (picked.source() == SimpleTargetPolicy.Source.CALLOUT) BotUnit.observer.commandEvent(p, UnitObserver.Cmd.SEEN);
        if (unit.calloutAnswer.leaderAttacker != null && picked.id() == unit.calloutAnswer.leaderAttacker.getId()) leaderAttackerPicks++;
        return new SimpleTargetPolicy.Choice(picked.id(), picked.source());
    }

    void rememberAcquisition(ServerPlayer p, LivingEntity e, Vec3 at, long observedAt) {
        acquisitionKnown.put(e.getId(), new KnownTarget(e.getUUID(), at, observedAt));
        if (acquisitionKnown.size() <= SimpleTargetPolicy.Scan.CAP) return;
        Vec3 self = BotUnit.vec(p.position());
        var farthest = acquisitionKnown.entrySet().stream().max(java.util.Comparator.comparingDouble(k -> self.sub(k.getValue().at()).length())).orElseThrow();
        acquisitionKnown.remove(farthest.getKey());
    }

    public int leaderAttackerPicks;
    boolean simpleVisible(ServerPlayer p, LivingEntity e, int now, int[] rays) {
        // 隔墙看得见名牌也算知道它在哪（SKILLS §3.8，同旧路径 acquirable 第一步）：简化选目标原来只问视线，墙后挂名牌的靶子永远选不上
        //（ac_dig_wall / ac_dig_3 / ac_stuck_dirt_ring 兵在起点不动，接手时即红，11-05）
        return unit.labelSeen(p, e) || unit.calloutAnswer.noticed(p, e, now, rays) || unit.targets.glance(p, e);
    }

    /** 地面优先总开关（A/B 对照：-Dplayerecho.groundFirst=false 关） */
    static final boolean GROUND_FIRST = !"false".equals(SwitchRegistry.property("playerecho.groundFirst"));
    /** 本 tick 本兵按地面优先分类候选（步兵、没有会用的远程或拉升手段，selectTarget 开头定）；本 tick 选中的目标对它是受限空中目标 */
    boolean groundFirst, targetAir;
    /** 目标层结论读（TargetFacts.air）：当前目标是受限空中目标 */
    public boolean targetAirRestricted() {
        return targetAir && unit.target != null;
    }

    /**
     * 这名敌人对本兵是不是受限空中目标（GroundFirst）：只用延迟视图（WorldTape 的 t − OBSERVE 帧，与快照 EnemyView.onGround / gliding 同源）
     * 与看得见的地形；步兵、没有远程或拉升手段时才分类；攻击指令的目标不受限（指令优先）
     */
    boolean airRestricted(ServerPlayer p, LivingEntity e, int now) {
        if (!groundFirst || e.getUUID().equals(unit.view.attack())) return false;
        if (!unit.bodySeen(p, e)) return false;
        WorldTape.Frame f = WorldTape.at(e, now, now - io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.OBSERVE);
        if (!f.gliding && (f.onGround || f.y - p.getY() <= io.github.noncontextual.playerecho.brain.core.GroundFirst.ABOVE)) return false;
        net.minecraft.world.phys.Vec3 eye = p.getEyePosition();
        if (Snapshot.EnemyView.boxDistance(new Vec3(eye.x, eye.y, eye.z), new Vec3(f.x, f.y, f.z), e.getBbWidth() / 2, e.getBbHeight()) <= Range.MELEE_REACH) return false;
        if (f.gliding) return true;
        var w = p.level();
        int bx = Mth.floor(f.x), by = Mth.floor(f.y), bz = Mth.floor(f.z);
        boolean standable = false;
        var at = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (int k = 0; k <= (int) io.github.noncontextual.playerecho.brain.core.GroundFirst.BELOW && !standable; k++) {
            at.set(bx, by - k, bz);
            var st = w.getBlockState(at);
            standable = !st.getCollisionShape(w, at).isEmpty() || !st.getFluidState().isEmpty();
        }
        if (standable) return false;
        // 连续不着地帧数：往回数到 AIR_TICKS。录像带从第一次有人看它才开始记：记下的每一帧都不着地、往前没有了的，按一直在天上算
        //（第一眼就在高处、脚下没地的多半是飞的；被击飞是在看着它的时候发生的，录像带里有着地的那一帧）
        int airborne = 1;
        while (airborne < io.github.noncontextual.playerecho.brain.core.GroundFirst.AIR_TICKS) {
            WorldTape.Frame g = WorldTape.at(e, now, f.tick - airborne);
            if (g.tick != f.tick - airborne) {
                airborne = io.github.noncontextual.playerecho.brain.core.GroundFirst.AIR_TICKS;
                break;
            }
            if (g.onGround) break;
            airborne++;
        }
        return io.github.noncontextual.playerecho.brain.core.GroundFirst.air(false, false, airborne, f.y - p.getY(), false);
    }
}
