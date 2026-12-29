package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.skill.style.CrossbowStyle;
import io.github.noncontextual.playerecho.brain.core.ShieldFront;
import io.github.noncontextual.playerecho.brain.skill.style.StyleDecl;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.control.VolleyRisk;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.control.CrossbowAmmo;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Hands;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.skill.ranged.CrossbowPlan;
import io.github.noncontextual.playerecho.brain.control.ShotLaunch;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.control.route.Goals;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ProjectileWeaponItem;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/** 弓弩：缓降箭、装弩、盾后射、瞄准 */
final class RangedWork {
    private final BotUnit unit;

    RangedWork(BotUnit unit) {
        this.unit = unit;
    }

    /** 对着举起的盾不射（0.9.3 F1）：已上弦的这一发拿住等盾放下的状态，同 BowShot 的那份 */
    final io.github.noncontextual.playerecho.brain.skill.ranged.ShieldHold crossbowShield = new io.github.noncontextual.playerecho.brain.skill.ranged.ShieldHold();
    /**
     * 射程内、看得见、在空中拿锤或在滑翔、身上没有缓降的敌方玩家（快照里已有的空中锤手表 threats，SnapshotBuilder.threatKind）；没有为 null。
     * 每兵每 tick 只看那张表（几个元素），不另扫实体
     */
    private record Threat(LivingEntity entity, Snapshot.ThreatView seen) {}

    private Threat slowFallTarget(ServerPlayer p) {
        if (unit.shadow == null || unit.shadow.snap == null) return null;
        Threat best = null;
        boolean perfect = unit.shadow.snap.host.shots != null;
        double bestD = perfect ? Double.POSITIVE_INFINITY : NullTuning.get().rangedShootWithin;
        for (var t : unit.shadow.snap.threats) {
            if (!t.visible || t.onGround) continue;
            if (!(p.level().getEntity(t.id) instanceof LivingEntity e) || !e.isAlive()) continue;
            if (!unit.vision.of(p, e) || io.github.noncontextual.playerecho.brain.perception.Visibility.slowFallParticles(e)) continue;
            double d = perfect ? t.pos.sub(unit.shadow.snap.self.pos).length() : p.distanceTo(e);
            if (d < bestD) { bestD = d; best = new Threat(e, perfect ? t : null); }
        }
        return best;
    }

    /**
     * 对空中锤手射缓降箭：弩装着缓降箭就带提前量对准他发。没上弦时缓降箭从背包装（原版扫描顺序，CrossbowAmmo）：副手先空出弹药
     *（Hands.clearOffhand，星烟花换回图腾 / 盾），缓降箭还不是第一支就开背包把它和第一支互换（射完不换回），都好了才选弩上弦。
     * 返回 null = 这一 tick 不归这里，照常的弩分支
     */
    io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step slowFallShot(ServerPlayer p, int slot, ItemStack bow) {
        Threat threat = slowFallTarget(p);
        if (threat == null) return null;
        LivingEntity mace = threat.entity;
        var seen = threat.seen;
        boolean charged = CrossbowItem.isCharged(bow), loading = p.isUsingItem() && ItemCaps.crossbow(p.getUseItem());
        var plan = charged ? null : SoldierHands.slowFallLoad(p, slot);
        var load = plan == null ? null : plan.load();
        // 5 tick 内副手不放弩的弹药（不在弩分支了就自然回到烟花）
        if (load != null && load != CrossbowAmmo.Load.NONE) Hands.clearOffhand(p, "soldier", ProjectileWeaponItem.ARROW_OR_FIREWORK, Band.MAIN, 5);
        if (charged && !SoldierHands.boltIsSlowFall(bow) || load == CrossbowAmmo.Load.NONE) return null;
        SoldierHands.lowerShield(p);
        if (!loading && plan != null) SoldierHands.prepareSlowFall(p, plan, slot, unit.shadow == null ? null : unit.shadow.snap, unit.habits.profile());
        // 等换好时不按选格：副手换物要用快捷栏（F25）
        boolean ready = charged || loading || load == CrossbowAmmo.Load.READY;
        if (ready) Hands.hold(p, "soldier", slot);
        var eye = p.getEyePosition().add(0, -Ballistics.ARROW_EYE_DROP, 0);
        net.minecraft.world.phys.Vec3 intercept, to;
        double angle, distance, height;
        if (seen != null) {
            var s = unit.shadow.snap;
            height = seen.gliding ? io.github.noncontextual.playerecho.brain.core.DiveForecast.GLIDE_HEIGHT : seen.eyeHeight / .9;
            distance = seen.pos.sub(s.self.pos).length();
            var aim = slowAim(s, seen, BotUnit.vec(eye), height, 1);
            var look = slowAim(s, seen, BotUnit.vec(eye), height, 2);
            if (look != null) BotInput.proposeLook(p, "soldier", (float) look.yaw(), (float) look.pitch());
            if (aim == null) return null;
            intercept = BotUnit.pos(aim.centre());
            to = BotUnit.pos(Ballistics.direction(aim.yaw(), aim.pitch()));
            angle = Math.atan2(Ballistics.BODY_HALF_WIDTH, eye.distanceTo(intercept));
        } else {
            height = 0;
            distance = p.distanceTo(mace);
            var at = mace.getBoundingBox().getCenter();
            double flight = eye.distanceTo(at) / Ballistics.CROSSBOW_ARROW_SPEED;
            intercept = at.add(moved(mace).scale(flight));
            var launch = intercept.add(0, Ballistics.ARROW_GRAVITY * flight * Math.max(0, flight - 1) * .5, 0);
            BotInput.proposeFace(p, "soldier", launch.add(0, Ballistics.ARROW_EYE_DROP, 0));
            to = launch.subtract(eye).normalize();
            angle = Math.atan2(mace.getBbWidth() * .5, eye.distanceTo(intercept));
        }
        if (!charged) {
            if (!ready) return io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.stand(null);
            if (p.isUsingItem()) {
                if (ItemCaps.crossbow(p.getUseItem()) && p.getTicksUsingItem() >= CrossbowItem.getChargeDuration(bow, p)) BotInput.proposeStopUse(p, "soldier");
            } else BotInput.proposeUse(p, "soldier");
            return io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.stand(null);
        }
        if (unit.volley.ready() && p.getInventory().getSelectedSlot() == slot && !p.isUsingItem() && p.getViewVector(1f).dot(to) > Math.cos(angle)
                && crossbowShield(p, mace, distance, true, true) == CrossbowPlan.Shield.CLEAR
                && unit.volley.canFire(p, mace, bow, intercept, unit.strafeDir, height)) {
            unit.volley.fire(p);
            if (InputSession.debug) ModLog.LOG.info("[slowfall] {} requests a slow-falling bolt at {}", p.getName().getString(), mace.getName().getString());
        }
        return io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.stand(null);
    }

    private static Snapshot.Flight slowAim(Snapshot s, Snapshot.ThreatView t, Vec3 eye, double height, int wait) {
        if (s.target() != null && s.target().id == t.id)
            return s.host.shots.predict(s, s.target(), wait, s.host.crossbow, false);
        return new ShotLaunch(eye, Vec3.ZERO, Ballistics.CROSSBOW_ARROW_SPEED, false)
                .initial(t.pos, t.vel, s.tick - t.frame + wait, height);
    }

    /** 走接近点 / 看路赶路 = walk；站定（面朝、太近后撤、暂停射击时横移）对准齐射 = stand；打不了的那一 tick 顺手近战（裁决 5） */
    io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step ranged(ServerPlayer p, LivingEntity target, double d,
                                                                           boolean wasEngaged, boolean maceStyle, MeleeKeys.FightMotion motion, Integer weapon) {
        int slot = SoldierHands.crossbowSlot(p);
        if (slot < 0 && ItemCaps.crossbow(p.getOffhandItem())) {
            Hands.swapOffhandToHand(p, "soldier", -1);
            return io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.stand(null);
        }
        if (slot < 0) return unit.meleeKeys.melee(p, target, false, wasEngaged, false, false, maceStyle, null, motion, weapon);
        ItemStack bow = p.getInventory().getItem(slot);
        var slowFall = slowFallShot(p, slot, bow);
        if (slowFall != null) return slowFall;
        var view = unit.calloutAnswer.seen(target);
        boolean perfect = unit.shadow.snap.host.shots != null;
        boolean see = perfect ? view != null && view.visible : unit.vision.of(p, target);
        if (perfect && !see) return io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.stand(null);
        if (perfect) d = view.dist;
        double range = perfect ? Double.POSITIVE_INFINITY : NullTuning.get().rangedShootWithin;
        boolean charged = CrossbowItem.isCharged(bow);
        CrossbowPlan.Shield shield = crossbowShield(p, target, d, charged, see && d <= range && unit.volley.ready());
        boolean loading = p.isUsingItem() && ItemCaps.crossbow(p.getUseItem());
        CrossbowPlan plan = CrossbowPlan.choose(charged,
                loading, !p.getProjectile(bow).isEmpty(),
                canPrepareRockets(p), see, d, range, unit.volley.cooldown(), unit.volley.holdTicks(), shield);
        int toFire = CrossbowPlan.ticksToFire(see, d, range, unit.volley.cooldown(), unit.volley.holdTicks(), shield);
        // 拒射当帧就要横移。下一 tick 开头 volley.tick() 已经扣掉一格等待时间。
        if (plan == CrossbowPlan.SHOT) crossbow(p, target, shield == CrossbowPlan.Shield.CLEAR);
        boolean changingAngle = CrossbowPlan.changeAngle(charged, see, d, range, unit.volley.holdTicks(), shield);
        if (changingAngle) toFire = unit.volley.holdTicks();
        if (plan == CrossbowPlan.MELEE && !changingAngle && !(!perfect && charged && CrossbowStyle.keepPosition(unit.shadow.snap, toFire))) {
            SoldierHands.releaseStray(p);
            var step = unit.meleeKeys.melee(p, target, false, wasEngaged, charged, false, maceStyle, null, motion, weapon);
            if (charged && step.walk()) loadedHop(p, p.getDeltaMovement(), false, toFire);
            return step;
        }
        SoldierHands.lowerShield(p);
        var approach = motion == null ? null : motion.approach();
        // 等副手弹药时让出选格，走位同装填，已在射位就不再起跑追人。
        if (plan != CrossbowPlan.AMMO) Hands.hold(p, "soldier", slot);
        boolean walking = !perfect && !changingAngle && (!see || d > NullTuning.get().rangedApproachBeyond);
        if (walking) {
            // 赶路时看路
            unit.meleeKeys.chaseInput(p, target, motion);
            unit.move(p, BotUnit.goal(p, Goals.Source.ATTACK, approach == null ? unit.approachPoint(p, target) : approach, Range.MELEE_REACH, true, false), true, target);
            if (charged) loadedHop(p, p.getDeltaMovement(), false, toFire);
        } else {
            double[] shot = boltAim(p, target, bow, true);
            if (shot == null) BotInput.proposeFace(p, "soldier", perfect ? BotUnit.pos(view.eye) : target.getBoundingBox().getCenter());
            else BotInput.proposeLook(p, "soldier", (float) shot[0], (float) shot[1]);
            net.minecraft.world.phys.Vec3 to = (perfect ? BotUnit.pos(view.pos) : target.position()).subtract(p.position());
            Snapshot.EnemyView observation = see ? unit.calloutAnswer.seen(target) : null;
            net.minecraft.world.phys.Vec3 steer = null;
            boolean chargePressure = !perfect && StyleDecl.CROSSBOW.tier(unit.habits.profile()) >= 2 && loading && observation != null && observation.visible && d < 17
                    && BotUnit.pos(observation.estVel).dot(to) < -.08 * d;
            if (!perfect && d < NullTuning.get().rangedBackOffWithin || chargePressure) {
                // 面朝目标按 S 后撤
                BotInput.proposeSteer(p, "soldier", steer = unit.retreatDir(p, to.reverse(), unit.rangedStep));
            } else if (changingAngle) {
                BotInput.proposeSteer(p, "soldier", steer = unit.retreatDir(p, new net.minecraft.world.phys.Vec3(-to.z, 0, to.x).scale(unit.volley.side()), unit.rangedStep));
            }
            if (charged && steer != null) loadedHop(p, steer, true, toFire);
        }
        if (plan == CrossbowPlan.RELOAD) crossbow(p, target, false);
        return walking ? io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.walk(null) : io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.stand(null);
    }

    void loadedHop(ServerPlayer p, net.minecraft.world.phys.Vec3 dir, boolean standOff, int toFire) {
        ItemStack main = p.getMainHandItem();
        if (unit.hopChance <= 0 || !ItemCaps.crossbow(main) || !CrossbowItem.isCharged(main)) return;
        double chance = io.github.noncontextual.playerecho.brain.skill.ranged.LoadedHop.weighed(unit.hopChance,
                io.github.noncontextual.playerecho.brain.skill.ranged.LoadedHop.late(io.github.noncontextual.playerecho.brain.control.route.Primitives.JUMP, toFire), unit.hopLateOk);
        if (!io.github.noncontextual.playerecho.brain.skill.ranged.LoadedHop.hop(true, p.isUsingItem(), p.onGround(),
                p.isInWater() || p.isInLava(), chance, unit.hopRng.nextDouble())) return;
        BotInput in = BotInput.of(p);
        if (in.jump || dir == null || Math.hypot(dir.x, dir.z) < 0.05 || in.forward == 0 && in.strafe == 0) return;
        in.proposeJump("xbowHop", dir.x, dir.z);
        if (in.jumpBy == null) in.jumpBy = "xbowHop";
    }

    /**
     * 对着举起的盾不射（0.9.3 F1 11-11 修订，同 BowShot 一条判断 ShieldFront.raisedAt、同一份 ShieldHold 逻辑）：没上弦时盾正对着举着，近处（≤ shieldDrawRange）
     * 或退避期里不开始上弦（AWAY），远处照常上弦；已上弦、本来这一 tick 能发时按 ShieldHold 拿住等盾放下（HOLD），拿满本发 shieldHold 还举着改近战
     * （AWAY，弩保持上弦，盾放下后再发）。弩恒档 3（StyleDecl.CROSSBOW），参数读 crossbowVolley.json 档 3（经 inherit 读 bowShot.json 档 3）
     */
    CrossbowPlan.Shield crossbowShield(ServerPlayer p, LivingEntity target, double d, boolean charged, boolean window) {
        Snapshot.EnemyView e = unit.calloutAnswer.seen(target);
        var s = unit.shadow == null ? null : unit.shadow.snap;
        if (s != null && s.host.shots != null)
            return charged && ShieldFront.opening(s, e, s.host.crossbow) > 1 ? CrossbowPlan.Shield.HOLD : CrossbowPlan.Shield.CLEAR;
        boolean raised = ShieldFront.raisedAt(e, BotUnit.vec(p.position()));
        var params = crossbowParams();
        if (!charged) {
            crossbowShield.reset();
            return crossbowShield.blocksStart(BotUnit.now(p), target.getId(), raised, d, params) ? CrossbowPlan.Shield.AWAY : CrossbowPlan.Shield.CLEAR;
        }
        if (!window) return CrossbowPlan.Shield.CLEAR;
        return switch (crossbowShield.ready(BotUnit.now(p), target.getId(), raised, params, unit.rng)) {
            case FIRE -> CrossbowPlan.Shield.CLEAR;
            case HOLD -> CrossbowPlan.Shield.HOLD;
            case AWAY -> CrossbowPlan.Shield.AWAY;
        };
    }

    /** Offhand preparation must not compete with an observed life-saving totem demand. */
    boolean canPrepareRockets(ServerPlayer p) {
        return !ItemCaps.combatFirework(p.getOffhandItem()) && SoldierHands.hasRockets(p)
                && !(unit.shadow != null && unit.shadow.totemSwap != null && unit.shadow.totemSwap.claims(BotUnit.now(p)));
    }

    /** Load only through real right-button use, in a quiet default idle window (walking allowed, any rank: owner Q6 / Q2). */
    boolean preloadCrossbow(ServerPlayer p) {
        if (!usesCrossbow()) return false;
        int slot = SoldierHands.crossbowSlot(p);
        if (slot < 0 || !preloadWindow(p).open()) return false;
        ItemStack bow = p.getInventory().getItem(slot);
        if (CrossbowItem.isCharged(bow)) return false;
        SoldierHands.lowerShield(p);
        boolean loading = p.isUsingItem() && ItemCaps.crossbow(p.getUseItem());
        if (!loading && canPrepareRockets(p)) return true;
        if (!loading && p.getProjectile(bow).isEmpty()) return false;
        Hands.hold(p, "soldier", slot);
        crossbow(p, null, false);
        return true;
    }

    boolean usesCrossbow() {
        var h = unit.habits.profile();
        return StyleDecl.CROSSBOW.tier(h) > 0 && StyleDecl.CROSSBOW.preference(h) > 0;
    }

    ProfParams crossbowParams() {
        var definition = ContentRegistry.get().skill("crossbowVolley");
        return io.github.noncontextual.playerecho.brain.skill.TierLerp.of(i -> definition.tier(Integer.toString(i)),
                unit.habits.profile(), "crossbowVolley", 3, 3);
    }

    io.github.noncontextual.playerecho.brain.skill.reflex.PostureKeep.Preload preloadWindow(ServerPlayer p) {
        return new io.github.noncontextual.playerecho.brain.skill.reflex.PostureKeep.Preload(unit.order == null || unit.order.mode() != CommandLayer.Mode.FOLLOW,
                unit.command.starting() || unit.command.returnTries.cantReturn() || unit.command.wantsLift(), BotUnit.now(p) - unit.lastEnemyContact < 100,
                !p.onGround() || p.isInWater() || p.isInLava() || p.isOnFire() || p.isFallFlying() || p.onClimbable() || p.isPassenger(),
                p.getHealth() < p.getMaxHealth() || p.getFoodData().getFoodLevel() < 20, p.hurtTime > 0 || unit.st.freshHit, unit.shadow.snap.idle.enemyNear,
                p.isUsingItem() && !ItemCaps.crossbow(p.getUseItem()) && !ItemCaps.shield(p.getUseItem()), EquipmentEscrow.held(p), io.github.noncontextual.playerecho.input.InventoryInput.inventoryBusy(p),
                unit.postureHands());
    }

    /**
     * 原版弩：没装填就按住右键，拉满（快速装填 III 10 tick）松手装填，弹药取副手的烟花；
     * 装好后准星对着目标、节奏到了（VOLLEY_COOLDOWN）就右键发射，多重射击一发三支、耗一支。
     */
    void crossbow(ServerPlayer p, LivingEntity target, boolean shoot) {
        ItemStack bow = p.getMainHandItem();
        if (!ItemCaps.crossbow(bow)) return;
        if (p.isUsingItem()) {
            if (ItemCaps.crossbow(p.getUseItem()) && p.getTicksUsingItem() >= CrossbowItem.getChargeDuration(bow, p)) BotInput.proposeStopUse(p, "soldier");
        } else if (!CrossbowItem.isCharged(bow)) {
            if (!p.getProjectile(bow).isEmpty()) BotInput.proposeUse(p, "soldier");
        } else if (shoot && unit.volley.ready()) {
            double[] shot = boltAim(p, target, bow, false);
            if (shot == null || !aimed(p, target, bow, shot)) return;
            var s = unit.shadow.snap;
            var at = s.host.shots == null ? target.getBoundingBox().getCenter().add(moved(target).multiply(1, 0, 1).scale(shot[2]))
                    : BotUnit.pos(s.host.shots.predict(s, s.target(), 1, s.host.crossbow, loadsRocket(p, bow)).centre());
            if (!unit.volley.canFire(p, target, bow, at, unit.strafeDir, s.host.shots == null ? 0 : s.target().height())) return;
            unit.volley.fire(p);
        }
    }

    /** 上一 tick 的位移（真人玩家服务端没有可靠的 deltaMovement） */
    private static net.minecraft.world.phys.Vec3 moved(LivingEntity e) {
        return e.position().subtract(e.xo, e.yo, e.zo);
    }

    static ItemStack loaded(ItemStack bow) {
        var load = bow.get(net.minecraft.core.component.DataComponents.CHARGED_PROJECTILES);
        return load == null || load.isEmpty() ? ItemStack.EMPTY : load.getItems().getFirst();
    }

    static boolean loadsRocket(ServerPlayer p, ItemStack bow) {
        var bolt = loaded(bow);
        return (bolt.isEmpty() ? p.getProjectile(bow) : bolt).is(net.minecraft.world.item.Items.FIREWORK_ROCKET);
    }

    boolean admit(ServerPlayer p, Snapshot s, Snapshot.Bolt bolt, double flight, Intent input) {
        var target = unit.target;
        int slot = bolt.slot();
        if (!unit.volley.ready() || slot < 0 || slot >= 9 || p.isUsingItem() || target == null || !target.isAlive()
                || s.target() == null || target.getId() != s.target().id || !s.target().visible) return false;
        var bow = p.getInventory().getItem(slot);
        if (!ItemCaps.crossbow(bow) || !CrossbowItem.isCharged(bow) || loadsRocket(p, bow) != bolt.rocket()
                || bolt.rocket() && !ItemCaps.combatFirework(loaded(bow))
                || (s.host.shots != null ? ShieldFront.opening(s, s.target(), bolt.profile()) > 1
                : crossbowShield(p, target, s.target().dist, true, true) != CrossbowPlan.Shield.CLEAR)) return false;
        var e = s.target();
        var at = s.host.shots == null ? target.getBoundingBox().getCenter().add(moved(target).scale(flight))
                : BotUnit.pos(e.pos.add(e.lead().scale(e.viewDelay + 1 + flight)).add(new Vec3(0, e.height() / 2, 0)));
        if (!unit.volley.canFire(p, target, bow, at, unit.strafeDir, s.host.shots == null ? 0 : e.height())) return false;
        unit.volley.request(input);
        return true;
    }

    /** AIM1226：弩这一发的瞄准解 {yaw, pitch, 飞行 tick}（弩不带射手移动，见 BowSight.launch）；够不着为 null */
    private double[] boltAim(ServerPlayer p, LivingEntity target, ItemStack bow, boolean looking) {
        var params = crossbowParams();
        if (params == null) return null;
        Snapshot.EnemyView e = unit.calloutAnswer.seen(target);
        boolean rocket = loadsRocket(p, bow);
        var s = unit.shadow.snap;
        if (s.host.shots != null) {
            var shot = s.host.shots.predict(s, e, looking ? 2 : 1, s.host.crossbow, rocket);
            return shot == null ? null : new double[]{shot.yaw(), shot.pitch(), shot.ticks()};
        }
        Vec3 at = (e == null ? BotUnit.vec(target.position()) : e.pos).add(new Vec3(0, target.getBbHeight() * params.need("bodyAim"), 0))
                .sub(BotUnit.vec(p.getEyePosition())).add(new Vec3(0, rocket ? VolleyRisk.EYE_DROP : Ballistics.ARROW_EYE_DROP, 0));
        Vec3 v = (e == null ? BotUnit.vec(moved(target)) : e.estVel).scale(params.need("lead"));
        double age = (e == null ? 0 : e.viewDelay) + params.need("inputLag");
        return rocket ? Ballistics.straightAim(at.x(), at.y(), at.z(), v.x(), v.z(), age, VolleyRisk.SPEED)
                : Ballistics.arrowAim(at.x(), at.y(), at.z(), v.x(), 0, v.z(), age, Ballistics.CROSSBOW_ARROW_SPEED);
    }

    /** 当前朝向落在本兵可接受的开火窗口内：烟花靠爆炸，只看 aimDot；箭还要按距离收窄（AIM1226）。 */
    private boolean aimed(ServerPlayer p, LivingEntity target, ItemStack bow, double[] shot) {
        var params = crossbowParams();
        double dot = params.need("aimDot", () -> BotUnit.CrossbowAim.DEFAULT);
        if (!loadsRocket(p, bow))
            dot = Math.max(dot, Math.cos(Math.toRadians(Ballistics.offAngle(Ballistics.BODY_HALF_WIDTH * params.need("bodyTol"), unit.shadow.snap.host.shots == null ? p.distanceTo(target) : unit.shadow.snap.target().dist))));
        Vec3 look = BotUnit.vec(p.getViewVector(1f)), to = Ballistics.direction(shot[0], shot[1]);
        return look.x() * to.x() + look.y() * to.y() + look.z() * to.z() > dot;
    }
}
