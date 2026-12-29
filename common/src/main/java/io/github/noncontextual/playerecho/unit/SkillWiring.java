package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.skill.TierLerp;
import io.github.noncontextual.playerecho.move.CeilingCache;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.SkillClaims;
import io.github.noncontextual.playerecho.brain.SkillRegistry;
import io.github.noncontextual.playerecho.brain.SkillLayout;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.melee.AimTrack;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.SkillDef;
import io.github.noncontextual.playerecho.brain.skill.melee.MainSlot;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.mobility.Descend;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.melee.AxeBreak;
import io.github.noncontextual.playerecho.brain.skill.melee.Backstab;
import io.github.noncontextual.playerecho.brain.skill.melee.CritTiming;
import io.github.noncontextual.playerecho.brain.skill.melee.Crowd;
import io.github.noncontextual.playerecho.brain.skill.melee.HitBait;
import io.github.noncontextual.playerecho.brain.skill.melee.HitSelect;
import io.github.noncontextual.playerecho.brain.skill.melee.KbDisplacement;
import io.github.noncontextual.playerecho.brain.skill.melee.KeepRange;
import io.github.noncontextual.playerecho.brain.skill.melee.PCrit;
import io.github.noncontextual.playerecho.brain.skill.melee.TradeHit;
import io.github.noncontextual.playerecho.brain.skill.melee.PlainHit;
import io.github.noncontextual.playerecho.brain.skill.reflex.ShieldUse;
import io.github.noncontextual.playerecho.brain.skill.melee.SprintHit;
import io.github.noncontextual.playerecho.brain.skill.ranged.TntCart;
import io.github.noncontextual.playerecho.brain.skill.ranged.TridentThrow;
import io.github.noncontextual.playerecho.brain.skill.reflex.ComboBreak;
import io.github.noncontextual.playerecho.brain.skill.reflex.EquipmentNormalizer;
import io.github.noncontextual.playerecho.brain.skill.reflex.JumpReset;
import io.github.noncontextual.playerecho.input.InputObserver;
import io.github.noncontextual.playerecho.brain.skill.reflex.OffhandSwap;
import io.github.noncontextual.playerecho.brain.skill.reflex.ShieldReact;
import io.github.noncontextual.playerecho.brain.skill.reflex.TotemSwap;
import io.github.noncontextual.playerecho.brain.skill.style.AttackRoster;
import io.github.noncontextual.playerecho.brain.skill.style.CritStyle;
import io.github.noncontextual.playerecho.brain.skill.style.CrossbowStyle;
import io.github.noncontextual.playerecho.brain.skill.style.DragonWaitStyle;
import io.github.noncontextual.playerecho.brain.skill.style.HeightPlay;
import io.github.noncontextual.playerecho.brain.skill.style.Pour;
import io.github.noncontextual.playerecho.brain.skill.style.KnockStyle;
import io.github.noncontextual.playerecho.brain.skill.style.SkirmishStyle;
import io.github.noncontextual.playerecho.brain.skill.sustain.Eat;
import io.github.noncontextual.playerecho.brain.skill.sustain.Sustain;
import io.github.noncontextual.playerecho.brain.BrainHost.Mount;
import java.util.IdentityHashMap;
import io.github.noncontextual.playerecho.brain.BrainHost.Mount;
import java.util.List;
import io.github.noncontextual.playerecho.brain.BrainHost.Mount;
import java.util.Map;
import io.github.noncontextual.playerecho.brain.BrainHost.Mount;
import java.util.function.BooleanSupplier;

/** 把技能、打法和反射接成这名 Bot 的挂载表 */
final class SkillWiring {
    private final Soldier soldier;

    SkillWiring(Soldier soldier) {
        this.soldier = soldier;
    }

    List<Mount> mounts() {
        ContentRegistry reg = ContentRegistry.get();
        ResolvedProfile prof = soldier.u.habits.profile();
        // B1b：瞄准误差由 AimModel 给，出手技能只取 共用段的外推（白噪声宽度置 0，§3.7.3）
        ProfParams aim = noNoise(reg.skill("aim").shared());
        // 五个主力技巧按本兵的档挂（I6，TechniqueMounts；值为 null = 显式档 0 不会）
        var tech = io.github.noncontextual.playerecho.brain.skill.TechniqueMounts.of(reg, prof);
        // B1a：换副手的反应 = 本兵的判断性反应（§3.7.4）
        OffhandSwap swap = new OffhandSwap(soldier.u.judge).refill(TierLerp.at(tiers(reg, "totemSwap"), Math.max(1, TierLerp.x(prof, "armorSwap", 2, 3))).dist("refill"));
        soldier.sprint = new SprintHit(aim, tiers(reg, "sprintHit"));
        // 1b 技巧：档读本兵的 tier.<id>（§8.6），各档参数取技能 JSON；触发记进本兵的 Triggers
        var log = soldier.u.triggers;
        var engageCands = List.of(
                // 五个主力技巧接本兵的档（I6，tier_table_mapping）：挂载时按 tier.<基本功> 取档表那一格（含小数插值）
                new MainSlot.Candidate("critTiming", soldier.crit = new CritTiming(aim), tech.get("critTiming")),
                new MainSlot.Candidate("sprintHit", soldier.sprint, tech.get("sprintHit")),
                new MainSlot.Candidate("plainHit", new PlainHit(aim), reg.skill("plainHit").shared()),
                new MainSlot.Candidate("axeBreak", new AxeBreak(aim, tiers(reg, "axeBreak"), log, tiers(reg, "reaction")), reg.skill("axeBreak").shared()),
                new MainSlot.Candidate("hitSelect", new HitSelect(aim, tiers(reg, "hitSelect"), log, soldier.sprint), null),
                // 机会候选按这个顺序问：同 tick 都出现时先问挨打还手（sword_092 D2）
                new MainSlot.Candidate("tradeHit", new TradeHit(aim, tiers(reg, "tradeHit"), log, soldier.sprint), null),
                new MainSlot.Candidate("pCrit", new PCrit(aim, tiers(reg, "pCrit"), log, soldier.sprint), null),
                new MainSlot.Candidate("backstab", new Backstab(aim, tiers(reg, "backstab"), log, soldier.sprint), null),
                new MainSlot.Candidate("kbDisplacement", new KbDisplacement(aim, tiers(reg, "kbDisplacement"), log, soldier.sprint), null),
                new MainSlot.Candidate("hitBait", new HitBait(aim, tiers(reg, "hitBait"), log, soldier.sprint), null));
        // 近战出手技能共用一份"下一击"（疾跑重置档 3 按真正的下一击截，第 6 步审计 #4）
        var nextHit = new io.github.noncontextual.playerecho.brain.skill.melee.NextHit();
        long ms = soldier.u.id.getMostSignificantBits() * 31 + soldier.u.id.getLeastSignificantBits();
        soldier.footwork = new io.github.noncontextual.playerecho.brain.skill.melee.Footwork(soldier.u.sideRng, Rng.seeded(ms ^ 0x57414954L)).ceiling(soldier.ceiling = new CeilingCache(() -> soldier.p));
        // 0.9.3 F4：剑切破甲锤的切回状态同样每兵一份（跳劈 / 疾跑一击切过去，主技能槽下一 tick 切回）
        var breachSwap = new io.github.noncontextual.playerecho.brain.skill.melee.BreachSwap();
        for (var k : engageCands) if (k.skill() instanceof io.github.noncontextual.playerecho.brain.skill.melee.MeleeSkill m) m.share(nextHit).footwork(soldier.footwork).breach(breachSwap);
        soldier.strafe.footwork(soldier.footwork);
        soldier.engage = new MainSlot("engage", "engage", engageCands, prof, s -> s.fight.engage(), log).footwork(soldier.footwork).exchange(aim).draftSelection();
        ProfParams shield = tech.get("shieldUse");
        // 后退方向看本 tick 的地形（RetreatDir，first_principles_1104 D1）：边吃边退与残血拉开共用
        java.util.function.Supplier<io.github.noncontextual.playerecho.brain.control.nav.BlockGrid> grid = () -> soldier.p == null ? null : new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(soldier.p, pos -> false, false);
        soldier.sustain = new Sustain(sustainLog, grid, soldier::walkEat);
        soldier.retreat = new io.github.noncontextual.playerecho.brain.skill.sustain.RetreatGap(grid);
        // S2c §2.4
        Rng recoveryRng = Rng.seeded(ms);
        Rng smashRng = Rng.seeded(ms ^ 0x534D415348L);
        Rng slotRng = Rng.seeded(ms ^ 0x534C4F54L);
        soldier.mace.create(soldier.u.judge, Rng.seeded(ms ^ 0x414952L));
        // 锤战那一侧的两项只在有锤时起作用：滑翔顺路锤砸的钩子（钩子会抽签，没锤时不问它，免得动士兵的随机流）、
        // 关失足自救（锤兵腾空下落是正常打法，空中由 AirRecovery 管）
        // design/item_categories.md §3
        soldier.descend = new Descend(tiers(reg, "descend"), SoldierHost.observer.descent(() -> soldier.p), new Descend.DiveHook(){
            public boolean dive(Snapshot q){return q.mace.mace >= 0 && soldier.mace.hook.dive(q);}
            public boolean pending(Snapshot q){return q.mace.mace >= 0 && soldier.mace.hook.pending(q);}
        }).stageChest(() -> true)
                .rescues(() -> !soldier.mace.airMacro())
                // 2b：空中恢复两视图都挂（鞘翅或风弹）；失足自救照样把鞘翅、风弹放进效用比较，选中了且空中恢复有那件物品时交给它执行（design/fall_rescue.md §5）
                .rescueYieldsToAirRecovery(SkillClaims.Item.AIR_RECOVERY_GEAR.has)
                // 赶路下高处的做法按赶路的同一个效用选（o11_decision_registry #44）
                .chooser(soldier.flightIntake.descendChoice)
                .airRecoveryRunning(soldier.mace.recovery::owned);
        var rescue = soldier.descend.rescueMove;
        soldier.mace.descents(rescue.swings(io.github.noncontextual.playerecho.brain.skill.mace.MaceAir::swing));
        soldier.mace.recovery.handoff(new io.github.noncontextual.playerecho.brain.skill.mace.AirRecovery.Handoff() {
            public io.github.noncontextual.playerecho.brain.skill.flight.Recovery.Method call(Snapshot q) {return rescue.airCall(q);}
            public void answer(Snapshot q, boolean took) {rescue.airAnswer(q, took);}
        });
        soldier.pearlEscape = new io.github.noncontextual.playerecho.brain.skill.escape.SoldierPearlEscape(new io.github.noncontextual.playerecho.brain.skill.escape.WindPearlEscape(
                q -> q.mace.wind, q -> q.mace.pearl, q -> q.mace.height(q.self.pos.y()), new io.github.noncontextual.playerecho.brain.mech.PearlTerrain(() -> soldier.p),
                prof.num("escape.pearlDist", io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan.DEFAULT_DIST))
                .soldier());
        // 放网（design/web_play.md）：放块的准星与可放性问宿主（WebPlaceProbe）；打中之后网落点是反射挂载，用网拉开是拉开做法之一（兜底层 0）
        WebPlaceProbe webProbe = new WebPlaceProbe(() -> soldier.p);
        soldier.webPlay = new io.github.noncontextual.playerecho.brain.skill.web.WebPlay(webProbe, grid, tiers(reg, "webPlay"), soldier.webLog);
        soldier.webGap = new io.github.noncontextual.playerecho.brain.skill.web.WebGap(webProbe, tiers(reg, "webPlay")).listener(soldier.webLog);
        // 拉开做法的宿主（v3_contracts §6 M5-A）：士兵珍珠、锤用法两项与直飞（MacePack.attach 接）、疾跑击退（不耗道具，兜底层 1）、出一手开窗口（只回血，兜底层 3，D4）、
        // 用网拉开（兜底层 0，排在最后）
        ProfParams eat = reg.skill("eat").shared();
        soldier.escape = new io.github.noncontextual.playerecho.brain.skill.escape.EscapeSlot(soldier.pearlEscape);
        soldier.maceDefence = new io.github.noncontextual.playerecho.brain.skill.reflex.MaceDefence(soldier.u.judge, a -> {
            BotInput in = soldier.p == null ? null : BotInput.of(soldier.p);
            return in != null && in.aim != null ? in.aim.turnTicks(a) : 3;
        }, tiers(reg, "maceDefence"), prof, !io.github.noncontextual.playerecho.brain.core.DebugCat.LIFT.on ? null
                : new io.github.noncontextual.playerecho.brain.skill.reflex.MaceDefence.Listener() {
            @Override public void latched(long tick, int r, long frame) {
                ModLog.LOG.info("[mdef-see] {} tick={} react={}", soldier.p.getName().getString(), tick, r);
            }

            @Override public void decided(long tick, io.github.noncontextual.playerecho.brain.skill.reflex.MaceDefence.Choice choice, boolean totem, double damage, int eta) {
                ModLog.LOG.info("[mdef] {} tick={} {} damage={} {}", soldier.p.getName().getString(), tick, choice, Math.round(damage), soldier.maceDefence.why());
            }
        });
        soldier.blastDefence = new io.github.noncontextual.playerecho.brain.skill.reflex.BlastDefence(soldier.u.judge, a -> {
            BotInput in = soldier.p == null ? null : BotInput.of(soldier.p);
            return in != null && in.aim != null ? in.aim.turnTicks(a) : 3;
        }, tiers(reg, "blastDefence"), grid, null).place(webProbe);
        // 逃生决策体内的两道手门（锤用法 / 直飞候选）与空中恢复的开始门问注册表（X1 第 3+5 步，design §8）；gates 在下面建挂载时建，技能只在 tick 里问
        soldier.mace.slot.dodging(soldier.maceDefence::responding);
        soldier.maceDefence.air(soldier.mace.slot.counter());
        soldier.mace.attach(soldier.descend, soldier.sustain, soldier.idle, soldier.escape, soldier.maceDefence, () -> soldier.gates.open("escape#mace"), () -> soldier.gates.open("escape#flight"),
                () -> soldier.gates.open("recovery"));
        // 手 / 背包门（原 H1–H6 六份手写）：按声明推导（资源空闲 ∧ when，打断表的挂起），当前视图里这一条的门
        BooleanSupplier restockHands = () -> soldier.gates.open("restock");
        soldier.escape.add(new io.github.noncontextual.playerecho.brain.skill.escape.SprintKnockbackGap(grid))
                .add(new io.github.noncontextual.playerecho.brain.skill.sustain.HitGap(grid))
                .add(soldier.webGap);
        soldier.restock = new io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock(restockHands,
                prof.required("supply.recoverRange"), (int) Math.round(prof.required("supply.abandonPatience")));
        // 补给盒回程 / 捡远处的东西：技能自己调 NavPort
        soldier.restock.nav(soldier.commandNav);
        // 补给被近敌挡着时步行后撤先拉开（R_RETREAT）
        soldier.retreat.supply(soldier.restock);
        // 同一情境下高机动拉开：士兵珍珠为补给扔一发甩开同速疾跑的围攻（逃生挂载 R_RETREAT，补给下先于步行后撤）
        soldier.pearlEscape.supply(soldier.restock);
        if (soldier.supplyCheckpoint != null) { soldier.restock.restore(soldier.supplyCheckpoint); soldier.supplyCheckpoint = null; }
        BooleanSupplier invisHands = () -> soldier.gates.open("invisibility");
        soldier.invisibility = new io.github.noncontextual.playerecho.brain.skill.sustain.SplashInvisibility(invisHands, (at, cause) -> {
            if (InputSession.debug && soldier.p != null) ModLog.LOG.info("[splash] {} wait {} at {}", soldier.p.getName().getString(), cause, at);
        });
        // 增益药（§1）：避险时不开始丢（P2-34，原 BuffSplash.pick 写死，现为声明的 when = !ESCAPE_SIT，M5-A 起读需要层），逃生开始时让路（打断表）。
        // 治疗药那一份是回血需要的做法（M5-A，挂载 buffHeal）：被选中才丢；两份抢同一只手，另一份取药 / 瞄准时不开始
        BooleanSupplier buffHands = () -> soldier.gates.open("buff");
        var buffParams = io.github.noncontextual.playerecho.brain.skill.sustain.BuffSplash.Params.of(reg.skill("buffSplash").json);
        soldier.buff = new io.github.noncontextual.playerecho.brain.skill.sustain.BuffSplash(buffHands, buffParams).withoutHeal();
        soldier.buffHeal = new io.github.noncontextual.playerecho.brain.skill.sustain.BuffSplash(() -> soldier.gates.open("buffHeal"), buffParams).healOnly();
        soldier.buff.peer(soldier.buffHeal);
        var douse = io.github.noncontextual.playerecho.brain.skill.sustain.Douse.Params.of(reg.skill("douse").json);
        java.util.function.Consumer<String> fluidTrace = message -> {
            if (soldier.p != null) BotUnit.observer.note(soldier.p, "fluidTrial", message);
        };
        var pickup = new io.github.noncontextual.playerecho.brain.control.BucketReturn(webProbe,
                douse.clickGap(), douse.pickupPatience(), douse.retryTicks(), fluidTrace);
        soldier.douse = new io.github.noncontextual.playerecho.brain.skill.sustain.Douse(() -> soldier.gates.open("douse"), douse, pickup);
        soldier.idle.water(new io.github.noncontextual.playerecho.brain.skill.web.WaterPickup(webProbe, douse.aimPatience()));
        // 捡掉落物（S3-2 D6）：手空着、补给盒没在干活（when）
        BooleanSupplier pickupHands = () -> soldier.gates.open("pickup");
        soldier.pickup = new io.github.noncontextual.playerecho.brain.skill.sustain.PickupNeeded(pickupHands,
                io.github.noncontextual.playerecho.brain.data.PickupRequests.Params.of(reg.skill("pickupNeeded").json));
        soldier.pickup.nav(soldier.commandNav);
        soldier.pickup.ceiling((x, y, z) -> soldier.ceiling == null ? Double.POSITIVE_INFINITY : soldier.ceiling.at(x, y, z));
        // 经验修补（pvp_skills_0806 §3）：手 / 背包被谁占着都不修；近处有敌人由技能自己让给近战
        BooleanSupplier mendHands = () -> soldier.gates.open("mend");
        soldier.mend = new io.github.noncontextual.playerecho.brain.skill.sustain.MendRepair(mendHands, grid,
                io.github.noncontextual.playerecho.brain.skill.sustain.MendRepair.Params.of(reg.skill("mendRepair").json), (at, cause) -> {
            if (InputSession.debug && soldier.p != null) ModLog.LOG.info("[mend] {} wait {} at {}", soldier.p.getName().getString(), cause, at);
        });
        // 0.8.6 弓：7 格外站住 / 停下拉弓时接管移动、视角、快捷栏与右键（旧近战段这些 tick 不跑）；补给、进食、拉开、下高处、逃生、喷药、捡东西在跑时不进
        soldier.bow = new io.github.noncontextual.playerecho.brain.skill.ranged.BowShot(tiers(reg, "bowShot"));
        // 每样技能一个实例；挂载由 SkillLayout 一张表登记（注册位置 = 同 band 的仲裁顺序与 tick 顺序），有锤 / 没锤两个视图各出一份挂载、门互斥
        TotemSwap totem = soldier.totemSwap = new TotemSwap(swap);
        EquipmentNormalizer normalizer = new EquipmentNormalizer(swap);
        // FIGHT 打法（s2_design S2b，取代旧近战段）：共用接近原子经寻路服务的 FightPort 一侧走（不带行军收尾）；弓的追射、锤打法地面组也接它。
        // 游击后撤按键提到 COMMAND 档（原命令段 band）：只改这名 owner 本 tick 已交的意图
        soldier.approach = new io.github.noncontextual.playerecho.brain.skill.style.Approach(soldier.commandNav);
        soldier.commandNav.raise((owner, band) -> { for (Intent it : soldier.pending) if (it.owner() == owner) it.band(band); });
        soldier.bow.approach(soldier.approach);
        soldier.mace.slot.approach(soldier.approach);
        // 被网困住三选一（vexbot_reference §2.4，0.8.6 第 6 项）：替换原 WebCut 挂载（同 ESCAPE band、同注册位置、同 POSTURE 角色）。砍网仍是
        // Navigator.cutWeb 经 顺序执行段；目标在触及内时照打不脱困（D2）；三选一的抽签用自己一条流（只在被网住时抽，不动士兵流）
        var webTerrain = new io.github.noncontextual.playerecho.brain.mech.PearlTerrain(() -> soldier.p);
        var webParams = io.github.noncontextual.playerecho.brain.skill.escape.WebEscape.Params.of(reg.skill("webEscape").json);
        soldier.builder.webTiming = new io.github.noncontextual.playerecho.brain.core.WebWindow.Timing(
                webParams.waterEscape(), io.github.noncontextual.playerecho.brain.control.route.Primitives.WATER_TICK, webParams.pearlAim(), webParams.web().prefer(), webParams.chorusEat());
        var cast = new io.github.noncontextual.playerecho.brain.skill.style.BucketCast(webProbe, pickup, webParams.pickupMiss(), douse.aimPatience(), douse.clickGap());
        java.util.function.Consumer<String> opening = message -> {
            if (soldier.p != null) BotUnit.observer.note(soldier.p, "opening", message);
        };
        soldier.webGap.trace(opening);
        soldier.retreat.trace(opening);
        var cart = new TntCart(tiers(reg, TntCart.ID), new CartProbe(() -> soldier.p, soldier.u, webProbe)).approach(soldier.approach);
        var pour = new Pour(webProbe, cast);
        var roster = new AttackRoster()
                .add(cart, Rng.seeded(ms ^ 0xCA471L))
                .add(new TridentThrow(tiers(reg, TridentThrow.ID)), Rng.seeded(ms ^ 0x771DE471L))
                .add(pour, Rng.seeded(ms ^ 0x504f5552L))
                .add(new HeightPlay(() -> io.github.noncontextual.playerecho.brain.mech.McBlockGrid.placeAllowed.test(soldier.p)), Rng.seeded(ms ^ 0x484549474854L))
                .add(new io.github.noncontextual.playerecho.brain.skill.style.ReachAttack(), soldier.u.rng)
                .add(new io.github.noncontextual.playerecho.brain.skill.style.KineticUse(), soldier.u.rng)
                .add(new io.github.noncontextual.playerecho.brain.skill.mace.PearlCatch(), soldier.u.rng)
                .add(new CrossbowStyle())
                .add(new DragonWaitStyle())
                .add(new SkirmishStyle().footwork(soldier.footwork))
                .add(new KnockStyle().footwork(soldier.footwork))
                .add(new CritStyle().footwork(soldier.footwork));
        soldier.webPlay.trace(message -> {
            if (soldier.p != null) BotUnit.observer.note(soldier.p, "webTrial", message);
        });
        var attacks = roster.mount(soldier.approach);
        soldier.fight = attacks.fight();
        soldier.maceDefence.web(new io.github.noncontextual.playerecho.brain.skill.reflex.MaceWeb(webProbe, grid, webTerrain, cart, webParams, prof, reg.skill("maceDefence").json));
        soldier.webEscape = new io.github.noncontextual.playerecho.brain.skill.escape.WebEscape(owner -> {
            boolean[] cutting = {false};
            soldier.segment(() -> cutting[0] = soldier.u.nav().clutter.webCut(soldier.p), owner);
            return cutting[0];
        }, () -> soldier.u.target != null && Sight.inReachSeen(soldier.p, soldier.u.target, Range.MELEE_REACH), webTerrain, webParams, (t, what) -> {
            if (InputSession.debug && soldier.p != null) ModLog.LOG.info("[web] {} {}", soldier.p.getName().getString(), what);
        });
        var defenceWeb = soldier.maceDefence.web();
        soldier.webGap.defence(defenceWeb::busy);
        soldier.sustain.cover(new io.github.noncontextual.playerecho.brain.skill.web.MealCover(soldier.webGap, webProbe, cast), defenceWeb::busy);
        soldier.webEscape.water(pickup);
        soldier.webEscape.selfNet(s -> defenceWeb.protects(s) || soldier.sustain.selfNet(s));
        soldier.webPlay.occupied(() -> defenceWeb.busy() || soldier.webGap.busy() || soldier.webEscape.busy()
                || soldier.sustain.active(soldier.snap.tick));
        soldier.u.nav().clutter.keepWeb(() -> soldier.webEscape.protectedNet(soldier.snap));
        Rng webRng = Rng.seeded(ms ^ io.github.noncontextual.playerecho.brain.assign.WebEscapeDraw.SEED);
        JumpReset jumpReset = new JumpReset().listener(jrLog);
        // 防连击只向逃生挂载申请「要逃」，做法由它在士兵珍珠 / 风弹珍珠 / 风弹长矛里按偏好 × 档抽（作者 11-06；两视图同一条路）
        soldier.comboBreak = new ComboBreak(new ComboBreak.Response(soldier.escape::comboRequest, soldier.escape::comboStarted));
        ProfParams combo = TierLerp.of(tiers(reg, "comboBreak"), prof, "jumpReset", 2, 3);
        KeepRange keepRange = new KeepRange(tiers(reg, "keepRange"), log).footwork(soldier.footwork);
        AimTrack aimTrack = new AimTrack();
        // 两列共用同一个实例（锤列也挂盾的使用，S3-2 D5；门互斥，同一时刻只有一列在跑）
        ShieldUse shieldUse = new ShieldUse();
        ShieldReact shieldReact = new ShieldReact(shieldUse);
        // 载体 / 姿态车道（S2a）：出门与手上姿态从旧近战段搬出，按键仍由宿主写（经 segment 交意图）；姿态的手门问注册表（HANDS 空闲）
        var portalExit = new io.github.noncontextual.playerecho.brain.skill.mobility.PortalExit(o -> {
            boolean[] leaving = {false};
            soldier.segment(() -> leaving[0] = soldier.u.portalExit(soldier.p), o);
            return leaving[0];
        });
        var postureKeep = new io.github.noncontextual.playerecho.brain.skill.reflex.PostureKeep(() -> soldier.gates.open("postureKeep"), soldier::postureStep);
        var crossbow = new io.github.noncontextual.playerecho.brain.skill.ranged.CrossbowHold(
                (s, bolt, flight, it) -> soldier.u.rangedWork.admit(soldier.p, s, bolt, flight, it));
        var compose = new io.github.noncontextual.playerecho.brain.skill.idle.ComposeDrive();
        var maceHabit = soldier.mace.habits.profile();
        // S2c §2.2
        soldier.gates = new io.github.noncontextual.playerecho.brain.SkillGates(soldier::gateFact, () -> soldier.snap)
                .prepare("lift", soldier.mace::prepareMounts)
                .prepare("escape", soldier.mace::prepareMounts).prepare("escape", soldier::voidAbort)
                .prepare("engageSlot", soldier.mace::prepareMounts).prepare("engageSlot", soldier::voidAbort)
                .prepare("engageSlotEscape", soldier.mace::prepareMounts).prepare("engageSlotEscape", soldier::voidAbort)
                .onAbandon("escape", soldier.escape::abort).onAbandon("engageSlot", soldier.mace.slot::abort).onAbandon("engageSlotEscape", soldier.mace.slot::abort)
                .check();
        if (io.github.noncontextual.playerecho.brain.core.DebugCat.CLAIM.on)
            soldier.gates.preemptLog((holder, by, fate) -> io.github.noncontextual.playerecho.brain.core.ClaimCensus.preempt(soldier.name(), soldier.snap == null ? -1 : soldier.snap.tick, holder, by, fate));
        java.util.Map<String, io.github.noncontextual.playerecho.brain.skill.Skill> skillParts = new java.util.HashMap<>();
        skillParts.put("escape", soldier.escape); skillParts.put("totem", totem); skillParts.put("maceDefence", soldier.maceDefence); skillParts.put("normalizer", normalizer);
        skillParts.put("portalExit", portalExit); skillParts.put("postureKeep", postureKeep); skillParts.put("loadout", soldier.mace.loadout); skillParts.put("descend", soldier.descend); skillParts.put("bowl", soldier.bowl);
        skillParts.put("smash", soldier.mace.smash); skillParts.put("recovery", soldier.mace.recovery); skillParts.put("slot", soldier.mace.slot); skillParts.put("buff", soldier.buff);
        skillParts.put("sustain", soldier.sustain); skillParts.put("retreat", soldier.retreat); skillParts.put("restock", soldier.restock); skillParts.put("invisibility", soldier.invisibility);
        skillParts.put("lift", soldier.mace.lift); skillParts.put("bow", soldier.bow); skillParts.put("fight", soldier.fight); skillParts.put("idle", soldier.idle);
        skillParts.put("jumpReset", jumpReset); skillParts.put("shieldReact", shieldReact); skillParts.put("comboBreak", soldier.comboBreak); skillParts.put("engage", soldier.engage);
        skillParts.put("sprintTail", soldier.sprint.tail()); skillParts.put("keepRange", keepRange); skillParts.put("strafe", soldier.strafe);
        skillParts.put("aimTrack", aimTrack);
        skillParts.put("shieldUse", shieldUse); skillParts.put("crossbow", crossbow); skillParts.put("compose", compose); skillParts.put("pickup", soldier.pickup);
        skillParts.put("douse", soldier.douse);
        skillParts.put("webEscape", soldier.webEscape); skillParts.put("mend", soldier.mend);
        skillParts.put("blastDefence", soldier.blastDefence);
        skillParts.put("webPlay", soldier.webPlay);
        // 指令技能：执行命令 / 闲置的正式候选，共用一份公共部分（只自卫还手、听令）与寻路服务
        var common = new io.github.noncontextual.playerecho.brain.skill.command.CommandCommon(soldier.commandNav, (run, c, out) -> {
            var step = soldier.u.gateStep;
            return step != null && step.mode() == UnitOrders.GateStep.Mode.RIPTIDE
                    && soldier.mace.entryLift().travel(step.until(), run, c, out);
        });
        soldier.endRing = new io.github.noncontextual.playerecho.brain.skill.command.EndRing(common);
        soldier.follow = new io.github.noncontextual.playerecho.brain.skill.command.Follow(common);
        soldier.moveTo = new io.github.noncontextual.playerecho.brain.skill.command.MoveTo(common);
        soldier.regroup = new io.github.noncontextual.playerecho.brain.skill.command.Regroup(common);
        skillParts.put("endRing", soldier.endRing); skillParts.put("portalFollow", new io.github.noncontextual.playerecho.brain.skill.command.PortalFollow(common));
        skillParts.put("follow", soldier.follow); skillParts.put("moveTo", soldier.moveTo); skillParts.put("regroup", soldier.regroup);
        skillParts.put("wander", new io.github.noncontextual.playerecho.brain.skill.command.Wander(common));
        skillParts.put("stand", new io.github.noncontextual.playerecho.brain.skill.command.Stand(common));
        // 贴身间距（R6-3）：每兵一个实例，状态在实例里
        skillParts.put("crowd", new Crowd());
        // 搭桥中段是承诺锁（N3 §2.2）：命令赶路那一份在赶路技能体内（CommandSkill.commitment），追打那一份在打法体内（StyleBase.commitment，只算在走的打法）
        // M5-A：治疗药那一份是回血做法（真丢药）
        skillParts.put("buffHeal", soldier.buffHeal);
        // 仪式 v2 的姿态车道（ceremony_v2）
        soldier.ceremonyPosture = new io.github.noncontextual.playerecho.brain.skill.idle.CeremonyPosture();
        skillParts.put("ceremony", soldier.ceremonyPosture);
        // 推进契约读技能自报的进度、判卡死时调 forceEnd（技能键同 SkillClaims 的 holds / progress 行）
        soldier.gates.skills(skillParts);
        java.util.Map<String, Rng> rngParts = new java.util.HashMap<>();
        rngParts.put("unit", soldier.u.rng); rngParts.put("defence", soldier.u.defenceRng);
        rngParts.put("recovery", recoveryRng); rngParts.put("smash", smashRng); rngParts.put("slot", slotRng);
        rngParts.put("idle", soldier.u.idleRng); rngParts.put("compose", soldier.u.composeRng); rngParts.put("web", webRng);
        rngParts.put("crowd", soldier.u.crowdRng);
        // 防爆一条流（只在有爆炸威胁时抽，不动别的流）
        rngParts.put("blast", Rng.seeded(ms ^ 0xB1A57DEFL));
        // 放网一条流（只在要判的那一刀抽，不动别的流）
        rngParts.put("webPlay", Rng.seeded(ms ^ 0xC0BEB5L));
        java.util.Map<String, ProfParams> profParts = new java.util.HashMap<>();
        profParts.put("eat", eat); profParts.put("combo", combo); profParts.put("shield", shield); profParts.put("aim", aim);
        profParts.put("jumpReset", tech.get("jumpReset")); profParts.put("strafe", tech.get("strafe"));
        SkillRegistry skillReg = SkillLayout.register(new SkillRegistry(MacePack::freeze),
                SkillLayout.parts(skillParts, rngParts, profParts, java.util.Map.<String, io.github.noncontextual.playerecho.brain.data.HabitView>of("unit", prof, "mace", maceHabit), soldier.gates),
                attacks);
        if (io.github.noncontextual.playerecho.brain.HolderProbe.ON) soldier.servedBy = io.github.noncontextual.playerecho.brain.HolderProbe.served(skillReg);
        List<Mount> mounts = skillReg.list();
        // Keep navigation on the existing input pipeline while actual gear remains in escrow.
        mounts.replaceAll(m -> m.gated(() -> !EquipmentEscrow.held(soldier.p) || m.skill().underlying() instanceof io.github.noncontextual.playerecho.brain.skill.command.CommandSkill));
        // 推进契约判卡死后的停挂（SkillGates.benched）：这个技能的每个挂载在原地都不跑，离开那一格或到期解除
        java.util.Map<io.github.noncontextual.playerecho.brain.skill.Skill, String> keyOf = new java.util.IdentityHashMap<>();
        skillParts.forEach((k, v) -> keyOf.putIfAbsent(v, k));
        mounts.replaceAll(m -> {
            String key = keyOf.get(m.skill().underlying());
            return key == null || !SkillClaims.progress().containsKey(key) ? m : m.gated(() -> soldier.snap == null || !soldier.gates.benched(key, soldier.snap));
        });
        return mounts;
    }

    /** 共用段瞄准参数去掉白噪声（noise* = 0），其余照旧 */
    static ProfParams noNoise(ProfParams l) {
        return new ProfParams() {
            @Override
            public int tier() {
                return l.tier();
            }

            @Override
            public String method() {
                return l.method();
            }

            @Override
            public io.github.noncontextual.playerecho.brain.core.Dist dist(String key) {
                return l.dist(key);
            }

            @Override
            public double num(String key, double fallback) {
                return key.startsWith("noise") ? 0 : l.num(key, fallback);
            }
        };
    }

    /** 每次取档时看 tier.base：重钉到等级 0（完全体）不用重建大脑 */
    TierTable tiers(ContentRegistry reg, String id) {
        SkillDef d = reg.skill(id);
        return t -> {
            var params = d.tier(String.valueOf(t));
            return io.github.noncontextual.playerecho.brain.data.Perfect.on(soldier.u.habits.profile().num("tier.base", 0))
                    ? io.github.noncontextual.playerecho.brain.data.Perfect.of(params) : params;
        };
    }

    /** JumpReset 的触发记录：抽签进拟人统计，起跳的抽签结果交给输入层，HEAD 执行时归因（AC-C5-5a） */
    final JumpReset.Listener jrLog = new JumpReset.Listener() {
        @Override
        public void drawn(JumpReset.Outcome o) {
            if (InputSession.stats && soldier.p != null) SoldierHost.observer.jrDrawn(soldier.p, o);
        }

        @Override
        public void triggered(long tick, JumpReset.Outcome o) {
            if (soldier.p != null) BotInput.of(soldier.p).jrOutcome = switch (o) {
                case ACCURATE -> InputObserver.JumpOutcome.ACCURATE;
                case EARLY -> InputObserver.JumpOutcome.EARLY;
                case LATE -> InputObserver.JumpOutcome.LATE;
            };
            if (InputSession.debug && soldier.p != null) ModLog.LOG.info("[jumpReset] {} jump {} at {}", soldier.p.getName().getString(), o, tick);
        }
    };
    /** Sustain 的拟人统计 */
    final Sustain.Listener sustainLog = new Sustain.Listener() {
        @Override
        public void started(Purpose purpose, float health, double dist) {
            if (InputSession.stats && soldier.p != null) SoldierHost.observer.eatStarted(soldier.p, purpose, health, dist);
            if (InputSession.debug && soldier.p != null)
                ModLog.LOG.info("[eat] {} START {} hp={} abs={} food={} dist={} using={} main={}", soldier.p.getName().getString(), purpose, health,
                        soldier.p.getAbsorptionAmount(), soldier.p.getFoodData().getFoodLevel(), Math.round(dist * 100) / 100.0, soldier.p.isUsingItem(), soldier.p.getMainHandItem().getItem());
        }

        @Override
        public void ended(Purpose purpose, Eat.Outcome o, float health, int left, int k, double dist) {
            if (InputSession.stats && soldier.p != null) SoldierHost.observer.eatEnded(soldier.p, purpose, o, health, left, k, dist);
            if (InputSession.debug && soldier.p != null && o != Eat.Outcome.FINISHED) {
                // 11-05 实机解饿进食重按循环：补饱食度 / 饱和度 / 原版能不能吃 / 右键与快捷栏这 tick 有没有被批准
                var hunger = soldier.p.getFoodData();
                var main = soldier.p.getMainHandItem();
                var food = main.get(net.minecraft.core.component.DataComponents.FOOD);
                ModLog.LOG.info("[eat] {} {} {} left={} k={} dist={} selected={} main={} using={} food={} sat={} canEat={} usingFlag={} useTicks={} selectBy={} holdBy={}",
                        soldier.p.getName().getString(), o, purpose, left, k, Math.round(dist * 100) / 100.0, soldier.p.getInventory().getSelectedSlot(), main.getItem(),
                        soldier.p.getUseItem().getItem(), hunger.getFoodLevel(), hunger.getSaturationLevel(), food == null ? "notFood" : soldier.p.canEat(food.canAlwaysEat()),
                        soldier.p.isUsingItem(), soldier.p.getTicksUsingItem(), BotInput.of(soldier.p).selectBy, BotInput.of(soldier.p).holdBy);
            }
        }

        @Override
        public void held(boolean moved) {
            if (InputSession.stats && soldier.p != null) SoldierHost.observer.eatHeld(soldier.p, moved);
        }

        @Override
        public void heal(boolean inHeal, float health, float absorption, int apples) {
            if (InputSession.stats && soldier.p != null) SoldierHost.observer.healTick(soldier.p, inHeal, health, absorption, apples);
        }

        @Override
        public void activeTick() {
            if (InputSession.stats && soldier.p != null) BotInput.of(soldier.p).dbg.healTicks++;
        }
    };
}
