package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.input.Hands;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.world.TeamCache;
import io.github.noncontextual.playerecho.input.Crosshair;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.sustain.Eat;
import net.minecraft.world.entity.LivingEntity;
import io.github.noncontextual.playerecho.brain.mech.InvPrint;

/** 每 tick 写进快照的事实：连击、背包、仪式、准星、人群 */
final class SoldierFacts {
    private final Soldier soldier;

    SoldierFacts(Soldier soldier) {
        this.soldier = soldier;
    }

    void afterThreats(Snapshot s, long tick, Soldier.StagedSnapshot frame,
                              io.github.noncontextual.playerecho.brain.mech.WebProbe.Body web) {
        boolean staged = frame != null;
        // 防爆（design/blast_defence.md §7）：看得见的爆炸物（同防锤的视图延迟）与本军轰炸区；全服没有危险爆炸物时只清表
        long pt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        io.github.noncontextual.playerecho.brain.perception.ExplosiveIndex.perceive(s, soldier.p, tick, soldier.builder.threatDelay(s, soldier.u.target), soldier.u.noticeFov, soldier.u.noticeFovV, soldier.blastEye);
        if (soldier.p.level() instanceof net.minecraft.server.level.ServerLevel bw) BlastZones.fill(s.blast, soldier.master, bw);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("host:blast", pt);
        pt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        soldier.u.meleeKeys.idleView(soldier.p, s.idle, (int) tick, staged);
        // host:facts 起点在 idleView 之后（11-12 前 host:facts 含 idleView，两段重计）
        pt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("host:idleView", pt);
        long ft = pt;
        s.combatDefendOnly = soldier.u.combatScope.combatDefendOnly();
        // 只自卫时清贴身间距 / 包抄的状态（A10，原 act 的只自卫支；打法不在只自卫下跑）
        if (s.combatDefendOnly) soldier.u.crowd.release();
        ft = io.github.noncontextual.playerecho.brain.core.Prof.lap2("facts:defendOnly", ft);
        s.ringWork = EndRing.workNear(soldier.p);
        ft = io.github.noncontextual.playerecho.brain.core.Prof.lap2("facts:ring", ft);
        if (!staged) localHostFacts(s);
        ft = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        s.host.shooterTicks = soldier.u.shooterTicks(soldier.p);
        ft = io.github.noncontextual.playerecho.brain.core.Prof.lap2("facts:miningShooter", ft);
        s.host.mateNear = soldier.u.meleeKeys.mateNear(soldier.p, staged && frame.mateEpoch() == TeamCache.epoch() ? frame.mates() : null);
        ft = io.github.noncontextual.playerecho.brain.core.Prof.lap2("facts:mateNear", ft);
        // B1b：士兵 / 将军的视角经本兵的 AimModel（BotInput 换过实例时重建，状态从头开始）
        BotInput in = BotInput.of(soldier.p);
        long habitsNow = soldier.u.habits.profile().revision();
        if (in.aim == null) in.aim = soldier.u.aimModel();
        else if (habitsNow != soldier.aimRevision) {
            var fresh = soldier.u.aimModel();
            if (!fresh.same(in.aim)) in.aim = fresh;
        }
        soldier.aimRevision = habitsNow;
        fillCombo(s, tick, in.report.hitEntity);
        s.self.abSide = io.github.noncontextual.playerecho.brain.core.AbSide.active() && io.github.noncontextual.playerecho.brain.core.AbSide.matches(
                soldier.p.getTeam() == null ? null : soldier.p.getTeam().getName(), soldier.master == null ? null : soldier.master.getScoreboardName());
        io.github.noncontextual.playerecho.brain.core.Prof.lap("facts:aim", ft);
        pt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("host:facts", pt);
        long invGen = staged ? frame.invGen() : inventoryFacts(s);
        s.inv.slotLock = in.slotLock;
        s.nav.handBusy |= soldier.u.buildSites.building(tick, in);
        // MaceView 对所有单位填物品格（S5）；头顶 / 脚下的柱扫描、保护、目标以外看得见的人只在有锤、残血（到回血退出线以下）或珍珠拉开在跑时做（AC-PE-1）
        // 2b：空中恢复按物品挂（鞘翅或风弹），没锤带风弹的兵也要柱扫描算离地高度（胸甲 / 快捷栏两项在 scan[6]）
        boolean column = soldier.observesMace() || soldier.scan[6] != 0
                || soldier.pearlEscape != null && (soldier.pearlEscape.active() || soldier.p.getHealth() < soldier.u.habits.profile().required("healAt.exit"));
        pt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        if (io.github.noncontextual.playerecho.brain.mt.Mt.on) MtSense.probe(soldier.p, column);
        soldier.maceProbe.landing = soldier.probe.landing;
        if (!staged) soldier.maceProbe.fillItems(s.mace, soldier.p, soldier.p.getMainHandItem(), invGen, soldier.p.getAttackStrengthScale(0));
        soldier.maceProbe.fillRiptideWet(s.mace, soldier.p, tick);
        if (column) soldier.maceProbe.fillColumn(s.mace, soldier.p, invGen);
        s.mace.carries = soldier.mace.carries();
        long mpt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        var bag = HostFetch.of(soldier.p);
        s.mace.backpackFlex = bag.flexSlot();
        bag.snapshot(s.inv);
        s.mace.inventoryBusy = InventoryInput.inventoryBusy(soldier.p);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("probe:flexBusy", mpt);
        pt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("host:maceProbe", pt);
        soldier.senseDescend(s, tick, soldier.u.nav());
        pt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("host:senseDescend", pt);
        // WebEscape（0.8.6 第 6 项）：脚、头两格是不是网；被困或还有事没做完时才算倒水 / 收水的准星
        io.github.noncontextual.playerecho.brain.mech.WebProbe.fill(s, soldier.p, soldier.douse != null && soldier.douse.busy(), soldier.webEscape == null ? null : soldier.webEscape.pouring(),
                soldier.webEscape != null && !soldier.webEscape.lavaGaveUp(soldier.p.level().getServer().getTickCount()), web);
        if (s.web.cutTicks > 0 && !soldier.u.nav().clutter.webCuttable(soldier.p, s.web.cutTicks)) s.web.cutTicks = 0;
        if (s.web.trapped && !s.web.lava && (soldier.webEscape == null || !soldier.webEscape.protectedNet(s))) soldier.u.nav().clutter.webTrapped(soldier.p, soldier.p.level().getServer().getTickCount());
        io.github.noncontextual.playerecho.brain.core.Prof.lap("host:webProbe", pt);
        if (soldier.observesMace()) { long mt = io.github.noncontextual.playerecho.brain.core.Prof.t0(); soldier.mace.fill(s, tick); io.github.noncontextual.playerecho.brain.core.Prof.lap("host:maceFill", mt); }
        pt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        s.mace.airSkillActive |= soldier.mace.lift.active() || soldier.descend.active() || soldier.escape.busy();
        if (s.target() != null) s.target().pearlFlight = soldier.u.memory.flight(s.target().id, tick);
        soldier.flightIntake.liftView(s, tick); OthersView.touchingLater(soldier.p, s.mace); // PT1210 贴身名单（珍珠弹道读）
        soldier.flightIntake.routeEta(s, tick);
        s.attention = soldier.attention;
        if (soldier.maceDefence != null) soldier.maceDefence.observe(s, soldier.u.habits.profile());
        if (!staged) fillLeaderDistance(s);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("host:liftView", pt);
        if (!staged) ceremonyFacts(s, EquipmentEscrow.held(soldier.p));
        if (!soldier.observesMace() && column) { long ot = io.github.noncontextual.playerecho.brain.core.Prof.t0(); soldier.u.othersView(soldier.p, s.mace, tick); io.github.noncontextual.playerecho.brain.core.Prof.lap("host:othersView", ot); }
        soldier.observeBow(s, tick);
        if (!soldier.observesMace()) crosshairAndCrowd(s, tick, frame);
    }

    void fillCombo(Snapshot s, long tick, boolean hitEntity) {
        if (soldier.comboHits > 0 && tick - soldier.lastComboHit > soldier.u.habits.profile().required("escape.comboWindow")) soldier.comboHits = 0;
        if (s.self.freshHit) {
            var source = soldier.p.getLastDamageSource();
            if (source != null && source.getEntity() instanceof LivingEntity attacker
                    && attacker != soldier.p && soldier.u.hostileTo(soldier.p, attacker)) {
                soldier.comboHits++;
                soldier.lastComboHit = tick;
            }
        }
        if (hitEntity) soldier.comboHits = 0;
        s.self.hitsInRow = soldier.comboHits;
    }

    void localHostFacts(Snapshot s) {
        s.self.kitClass = soldier.u.equipment.kitClass();
        long ft = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        var cmdOrder = soldier.u.order();
        // 等飞上去也算命令要动，即使命令层这时就地驻扎（AC-HOTBAR-1）。
        s.commandMove = cmdOrder != null && cmdOrder.move() || s.lift.wanted;
        s.host.boss = BotUnit.bossFacts.bossPlayer().test(soldier.p.getUUID());
        s.host.riptideOffhand = SoldierHands.wantsOffhandRiptide(soldier.p, soldier.u.habits.profile());
        int bow = SoldierHands.crossbowSlot(soldier.p);
        s.host.crossbowCharged = bow >= 0 && net.minecraft.world.item.CrossbowItem.isCharged(soldier.p.getInventory().getItem(bow));
        s.host.offhandClear = Hands.offhandClear(soldier.p);
        ft = io.github.noncontextual.playerecho.brain.core.Prof.lap2("facts:order", ft);
        s.host.opening = soldier.u.nav().mining(soldier.p.level().getServer().getTickCount(), 20);
        s.host.closeEnter = soldier.u.closeEnter();
        s.host.onFire = soldier.p.isOnFire();
        s.buff.healInFlight = soldier.buffHeal != null && soldier.buffHeal.healInFlight(s);
        ft = io.github.noncontextual.playerecho.brain.core.Prof.lap2("facts:localCombat", ft);
        // 追击留暴击先按上次的寻路器状态写，接近原子执行后再更新。
        s.host.chaseCrit = soldier.u.meleeKeys.chaseCritGate(soldier.p);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("facts:chaseCrit", ft);
    }

    void fillLeaderDistance(Snapshot s) {
        s.buff.leaderDist = soldier.master != null && soldier.master.isAlive() && WorldScope.same(soldier.master, soldier.p) ? soldier.p.distanceTo(soldier.master) : Double.NaN;
    }

    long inventoryFacts(Snapshot s) {
        long pt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        // 背包指纹（snapshot_on_demand.md S1）：下面的选择器扫描、MaceProbe 的物品格与摔落保护只由它决定，代数没变就用上次的
        long invGen = InvPrint.ON ? soldier.invPrint.observe(soldier.p) : -1;
        if (io.github.noncontextual.playerecho.brain.core.Prof.profile && invGen >= 0) io.github.noncontextual.playerecho.brain.core.Prof.count("s1:invSame", invGen == soldier.scanGen ? 1 : 0);
        if (invGen < 0 || invGen != soldier.scanGen) {
            Soldier.scanInv(soldier.scan, soldier.p);
            soldier.scanGen = invGen;
        } else if (InvPrint.VERIFY) {
            int[] fresh = new int[Soldier.SCAN];
            Soldier.scanInv(fresh, soldier.p);
            InvPrint.check("invScan", java.util.Arrays.equals(fresh, soldier.scan), java.util.Arrays.toString(fresh) + " vs " + java.util.Arrays.toString(soldier.scan));
        }
        // Eat 的选择器：金苹果（普通的优先）/ 附魔金苹果 / 食物，默认 kit 的固定格优先（与输入层执行时查的同一个函数）
        if (soldier.scan[0] >= 0) s.inv.slots.put(ItemIds.HEAL, soldier.scan[0]);
        if (soldier.scan[1] >= 0) s.inv.slots.put(ItemIds.HEAL_ENCHANTED, soldier.scan[1]);
        if (soldier.scan[2] >= 0) s.inv.slots.put(ItemIds.FOOD, soldier.scan[2]);
        // 同三个选择器在背包主区的第一格（hotbar_v2 §1 inv.where：可行看整个背包，出手前由 Fetch 取上来）
        if (soldier.scan[3] >= 0) s.inv.packSlots.put(ItemIds.HEAL, soldier.scan[3]);
        if (soldier.scan[4] >= 0) s.inv.packSlots.put(ItemIds.HEAL_ENCHANTED, soldier.scan[4]);
        if (soldier.scan[5] >= 0) s.inv.packSlots.put(ItemIds.FOOD, soldier.scan[5]);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("host:invScan", pt);
        return invGen;
    }

    void ceremonyFacts(Snapshot s, boolean escrow) {
        long pt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        s.ceasefire = soldier.u.holdSpot.ceasefire();
        s.stand = soldier.u.holdSpot.standing();
        s.standAway = soldier.u.holdSpot.standAway(soldier.p);
        long cpt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        CeremonyItems.fill(s.ceremony, soldier.p, soldier.u.posture(), soldier.u.forced(), soldier.u.equip(), soldier.u.inStealthStance(), soldier.u.wearingArmour(), soldier.master);
        cpt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("cer:items", cpt);
        soldier.armorProbe.fill(s.wear, soldier.p, soldier.u.equip().armorOff() || soldier.u.wearingArmour(), escrow);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("cer:wear", cpt);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("host:ceremony", pt);
    }

    void crosshairAndCrowd(Snapshot s, long tick, Soldier.StagedSnapshot frame) {
        long pt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        Snapshot.EnemyView e = s.target();
        if (e != null) {
            SoldierHost.meleeFacts(soldier.p, soldier.u, e, frame == null ? null : frame.reach(), frame == null ? null : frame.prepared(), false);
            if (InputSession.stats && e.crosshair) {
                Vec3 l = e.lead();
                if (!Sight.aimsAt(soldier.p, soldier.u.target, new net.minecraft.world.phys.Vec3(l.x(), l.y(), l.z()))) soldier.u.triggers.count("xh:leadShift");
            }
            // 拟人统计：准星不在目标上时分原因——插值碰撞箱上没有、真实碰撞箱上有（瞄的是服务端位置）/ 两个都没有（xh:leadShift 见上）
            if (InputSession.stats && e.inReach && !e.crosshair) {
                soldier.u.triggers.count(Crosshair.aimsAtReal(soldier.p, soldier.u.target) ? "xh:realOnly" : "xh:none");
                // 水平角：当前朝向 → 画出来的碰撞箱中心；瞄准点（技能的 nearestPoint）→ 画出来的中心
                net.minecraft.world.phys.Vec3 seen = Sight.seenBox(soldier.p, soldier.u.target).getCenter();
                Vec3 aimPt = e.nearestPoint(s.self.eye, 1.5);
                double bSeen = Ballistics.yawTo(seen.x - soldier.p.getX(), seen.z - soldier.p.getZ());
                double bAim = Ballistics.yawTo(aimPt.x() - soldier.p.getX(), aimPt.z() - soldier.p.getZ());
                soldier.u.triggers.sample("xh:lookVsSeen", Math.abs(net.minecraft.util.Mth.wrapDegrees(soldier.p.getYRot() - bSeen)));
                soldier.u.triggers.sample("xh:aimPtVsSeen", Math.abs(net.minecraft.util.Mth.wrapDegrees(bAim - bSeen)));
            }
        }
        pt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("host:crosshair", pt);
        soldier.u.crowdView(soldier.p, s, tick);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("host:crowdView", pt);
    }
}
