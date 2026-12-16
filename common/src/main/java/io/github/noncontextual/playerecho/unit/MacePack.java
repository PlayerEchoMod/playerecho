package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.move.FlightPlanAdmission;
import io.github.noncontextual.playerecho.move.FlightRoutes;
import io.github.noncontextual.playerecho.move.FlightSpace;
import io.github.noncontextual.playerecho.move.PearlCrossing;
import io.github.noncontextual.playerecho.move.RouteInputs;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.*;
import io.github.noncontextual.playerecho.brain.mech.MaceProbe;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.escape.EscapeSlot;
import io.github.noncontextual.playerecho.brain.skill.idle.Idle;
import io.github.noncontextual.playerecho.brain.skill.mace.*;
import io.github.noncontextual.playerecho.brain.skill.mobility.Descend;
import io.github.noncontextual.playerecho.brain.skill.reflex.MaceDefence;
import io.github.noncontextual.playerecho.brain.skill.sustain.Sustain;
import java.util.*;
import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * 锤战技能包的装配器（一套大脑 S5，design/one_brain.md §2）：只建锤战独有的技能（空战控制器与 Engage 决策点的空战组、出锤、换装、空中回正、
 * 风弹长矛）并给快照补锤战读数。不是宿主：快照、随机流、写键、反射 / 基线 / 进食 / 下高处 / 逃生 / 命令段都是士兵宿主（SoldierHost.Soldier）那一份，
 * 这里的 descend / sustain / idle / escape / maceDefence 是宿主那一个实例的引用（GameTest 经 {@link #LIVE} 读）。
 */
public final class MacePack {
    /** 本 tick 背包里有锤的单位（士兵宿主每 tick 开头按物品登记 / 注销）；GameTest、调试命令按它找锤战读数 */
    public static final Map<UUID, MacePack> LIVE = new HashMap<>();

    public static void clearLive() {
        LIVE.clear();
    }
    public final HabitDraw.Result habits;
    /** 风弹 + 长矛秒切（4s②③）；GameTest 读戳矛方向与次数 */
    public WindLunge windLungeEntry, windLungeEscape;
    /** 烟花矛（ELYTRA_SPEAR 关时为 null） */
    public io.github.noncontextual.playerecho.brain.skill.mace.ElytraSpear elytraSpear;
    /** -Dplayerecho.elytraSpear=false：烟花鞘翅 + 矛长按冲锋不进锤兵候选 */
    static final boolean ELYTRA_SPEAR = !"false".equalsIgnoreCase(SwitchRegistry.property("playerecho.elytraSpear"));
    public final BotUnit shell;
    public ServerPlayer p;
    public Player master;
    /** 本 tick 的快照（宿主那一份） */
    public Snapshot snap;
    public EngageSlot slot;
    public MaceAir air;
    private boolean physicalCarries;
    public AirRecovery recovery;
    public MaceDive hook;
    /** 背包整理（v3_contracts §9：所有兵、两个视图都挂；收编原锤列换装） */
    public io.github.noncontextual.playerecho.brain.skill.sustain.Loadout loadout;
    public AirSmash smash;
    /** 跟随时飞上高处（MACE.md §4.11b）；GameTest 读做法与计数 */
    public FollowLift lift;
    private io.github.noncontextual.playerecho.brain.skill.escape.DirectFlightEscape directFlight;
    private FlightContinuation continuation;
    private net.minecraft.server.level.ServerLevel orbitProofWorld;
    /** GameTest 可替换：每次飞行结束 */
    static FollowLift.Listener liftLog;
    /** 飞上高处的逐步事件写日志（GameTest / 调试；debug 类别 lift） */
    public static final boolean LIFT_LOG = io.github.noncontextual.playerecho.brain.core.DebugCat.LIFT.on;
    /** 宿主的实例 */
    public Descend descend;
    public Sustain sustain;
    public Idle idle;
    public EscapeSlot escape;
    public MaceDefence maceDefence;
    /** 上一次写键时 LOOK 通道归谁（GameTest 归因；宿主写键时填） */
    public String lookOwner = "-";

    MacePack(BotUnit shell) {
        this.shell = shell;
        this.habits = shell.habits;
    }

    public String name() {
        return p == null ? "?" : p.getName().getString();
    }

    public void bind(ServerPlayer player, Player master) {
        if (this.p != player) supportAt = Long.MIN_VALUE;
        this.p = player;
        this.master = master;
    }

    private long supportAt = Long.MIN_VALUE;
    private java.lang.ref.WeakReference<net.minecraft.server.level.ServerLevel> supportWorld = new java.lang.ref.WeakReference<>(null);
    private Vec3 supportGoal;
    private DiveCut.Support supportMemo = DiveCut.Support.UNKNOWN;

    /** 已观察几何的纯内存合并；每tick同goal复用，不查询世界。 */
    private DiveCut.Support knownLandingSupport(Vec3 goal) {
        if (p == null) return DiveCut.Support.UNKNOWN;
        var world = p.level();
        long tick = world.getServer().getTickCount();
        if (supportAt == tick && supportWorld.get() == world && goal.equals(supportGoal)) return supportMemo;
        String dim = WorldScope.id(world);
        var tops = new java.util.ArrayList<>(FlightRoutes.knownSupport(p, goal, tick).in(dim).tops());
        if (shell.shadow != null) for (Footholds.Spot spot : shell.shadow.probe.footholds.recent(dim, tick, io.github.noncontextual.playerecho.brain.core.Footholds.AGE))
            tops.addAll(spot.support().in(dim).tops());
        supportAt = tick; supportWorld = new java.lang.ref.WeakReference<>(world); supportGoal = goal;
        return supportMemo = new DiveCut.Support(dim, tops);
    }

    /** 背包里有锤的 tick（宿主调）：登记进 LIVE */
    void enter() {
        LIVE.put(shell.id, this);
    }

    /** 背包里有没有锤（快捷栏、背包、盔甲、副手；锤战技能按物品过滤，不按 rank） */
    public static boolean carries(ServerPlayer p) {
        if (p == null) return false;
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) if (ItemCaps.mace(inv.getItem(i))) return true;
        return false;
    }

    /** 重锤手当前招式与阶段（DamageLog）；不在锤战组为 "-" */
    public static String modeOf(UUID id) {
        MacePack pack = LIVE.get(id);
        return pack != null && pack.slot != null ? pack.slot.state() : "-";
    }

    /**
     * 建锤战独有的技能（宿主在 skills() 开头调：Descend 的俯冲钩子、Engage 决策点要在宿主的门里读）。judge = 本兵的判断性反应（破盾），
     * rng = 宿主的战斗流（S5：随机流只有宿主那一份）
     */
    void create(io.github.noncontextual.playerecho.brain.core.Dist judge, Rng diveRng) {
        var reg = ContentRegistry.get();
        var h = habits.profile();
        TierTable table = table(judge);
        var escapeAdmission = new FlightPlanAdmission();
        var escapePlanning = new io.github.noncontextual.playerecho.brain.skill.escape.EscapeCoursePlanner(
                body -> p != null && FlightRoutes.clearEnvelope(p,body),
                at -> p != null && p.level().hasChunkAt(net.minecraft.core.BlockPos.containing(at.x(),at.y(),at.z()))
                        && Double.isFinite(io.github.noncontextual.playerecho.brain.mech.MaceProbe.groundBelow(p.level(),p,new net.minecraft.world.phys.Vec3(at.x(),at.y()+2,at.z()))),
                () -> p != null && escapeAdmission.grant(p.level(),p.level().getServer().getTickCount()));
        var riptideAdmission = new FlightPlanAdmission();
        air = new MaceAir(table).escapePlanning(escapePlanning).clear(new io.github.noncontextual.playerecho.brain.mech.PearlTerrain(() -> p)).flightClear(this::flightClear)
                .riptideClear((from, to) -> p != null && riptideAdmission.grant(p.level(), p.level().getServer().getTickCount()) && flightClear(from, to))
                .listener((event, s) -> {
            if ((InputSession.debug || LIFT_LOG) && p != null) {
                var t = s.target();
                String geo = t == null ? "" : String.format(Locale.ROOT, " hd=%.1f above=%.1f vy=%.2f vh=%.2f", Math.hypot(t.pos.x() - s.self.pos.x(), t.pos.z() - s.self.pos.z()),
                        s.self.pos.y() - t.pos.y(), s.self.vel.y(), s.self.vel.horizontalLength());
                ModLog.LOG.info("[mace] {} tick={} event={} y={} pitch={}{}", name(), s.tick, event, s.self.pos.y(), s.self.pitch, geo);
            }
        });
        hook = new MaceDive(h, diveRng).routeKeys(this::routeKey).routeFallback((source,s,out)->{
            if(source==MaceDive.Source.FOLLOW)lift.yieldFallback(s,out);else descend.yieldFallback(s,out);
        });
        var lunge = new LungeChase(table);
        windLungeEntry = new WindLunge(table, WindLunge.Kind.ENTRY);
        windLungeEscape = new WindLunge(table, WindLunge.Kind.ESCAPE);
        var cands = new java.util.ArrayList<>(List.of(new EngageSlot.Candidate(MaceAir.Lift.ELYTRA.key, air.entry(MaceAir.Lift.ELYTRA), "elytra"),
                new EngageSlot.Candidate(MaceAir.Lift.WIND_HEIGHT.key, air.entry(MaceAir.Lift.WIND_HEIGHT), "windJump"),
                new EngageSlot.Candidate(MaceAir.Lift.WIND_APPROACH.key, air.entry(MaceAir.Lift.WIND_APPROACH), "windJump"),
                new EngageSlot.Candidate(MaceAir.Lift.WIND_MOVING.key, air.entry(MaceAir.Lift.WIND_MOVING), "windMoving"),
                new EngageSlot.Candidate(MaceAir.Lift.PEARL.key, air.entry(MaceAir.Lift.PEARL), "pearlWind"),
                new EngageSlot.Candidate(MaceAir.Lift.PEARL_ANGLED.key, air.entry(MaceAir.Lift.PEARL_ANGLED), "pearlWindAngled"),
                new EngageSlot.Candidate(MaceAir.Lift.RIPTIDE.key, air.entry(MaceAir.Lift.RIPTIDE), MaceAir.Lift.RIPTIDE.key),
                new EngageSlot.Candidate(lunge.id(), lunge, "lunge"),
                new EngageSlot.Candidate(windLungeEntry.id(), windLungeEntry, "windLunge.entry")));
        // 烟花鞘翅 + 矛长按冲锋（docs/design/elytra_spear_1115.md）；-Dplayerecho.elytraSpear=false 不进候选
        if (ELYTRA_SPEAR) {
            elytraSpear = new io.github.noncontextual.playerecho.brain.skill.mace.ElytraSpear(table).listener((e, s) -> {
                if (InputSession.debug && p != null) ModLog.LOG.info("[elytraSpear] {} tick={} {} y={} v={}", name(), s.tick, e, s.self.pos.y(), s.self.vel.length());
            });
            cands.add(new EngageSlot.Candidate(elytraSpear.id(), elytraSpear, "elytraSpear"));
        }
        slot = new EngageSlot(cands, air, hook, h);
        // 开始门问注册表（X1 第 3 步：recovery 的声明 = 改前这条 busy 的原条件，2b 起另让士兵珍珠逃生）；宿主 attach 时接上
        recovery = new AirRecovery(table, () -> !recoveryFree.getAsBoolean());
        lift = new FollowLift(table, new FollowLift.Listener() {
            public void event(String e, Snapshot s) {
                if ((InputSession.debug || LIFT_LOG) && p != null) ModLog.LOG.info("[lift] {} tick={} {}", name(), s.tick, e);
            }

            public void released(Snapshot s) {
                shell.nav().flightDone();
            }

            public void finished(FollowLift.Method m, boolean ok, long ticks, Snapshot s) {
                if (lift.routing()) {
                    shell.nav().flightDone();
                }
                if (ok) shell.command.travelArrived();
                else shell.command.travelFailed(s.tick);
                if (liftLog != null) liftLog.finished(m, ok, ticks, s);
            }
        }).crossing(new io.github.noncontextual.playerecho.brain.skill.mace.TravelPearl(table, new io.github.noncontextual.playerecho.brain.mech.PearlTerrain(() -> p), (at,margin) -> PearlCrossing.safeFootprint(p, at, margin)).tracing(InputSession.debug || LIFT_LOG)).handoff(hook::follow).glideClear((a, b, m) -> p != null && hopClear(a, b, m)).knownSupport(this::knownLandingSupport).footing(at -> p == null ? DiveCut.Footing.UNKNOWN : FlightRoutes.footing(p, at)).escape(io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.flight(new io.github.noncontextual.playerecho.brain.mech.PearlTerrain(() -> p)).planning(escapePlanning).flightClear(this::flightClear));
        directFlight = new io.github.noncontextual.playerecho.brain.skill.escape.DirectFlightEscape(table, new io.github.noncontextual.playerecho.brain.mech.PearlTerrain(() -> p)).planning(escapePlanning).flightClear(this::flightClear);
        continuation = new FlightContinuation(air, lift, this::continuationPlan).flightClear(this::flightClear).flightEnvelope(this::clearOrbitEnvelope);
        air.continuation(continuation); lift.continuation(continuation); directFlight.continuation(continuation);
        loadout = new io.github.noncontextual.playerecho.brain.skill.sustain.Loadout().listener((tick, what, move, why) -> {
            if (!InputSession.debug || p == null) return;
            ModLog.LOG.info("[loadout] {} {} tick={} move={} why={}", name(), what, tick, move, why);
            // 开始一笔时打 36 格种类、选中格与副手（快照 mainKinds 口径），以后整理的计划对不上时按它复盘
            if ("start".equals(what)) {
                var inv = p.getInventory();
                StringBuilder b = new StringBuilder();
                for (int i = 0; i < 36; i++) b.append(i == 0 ? "" : i == 9 ? " | " : ",").append(io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.kind(inv.getItem(i)));
                ModLog.LOG.info("[loadout] {} inv sel={} off={} [{}]", name(), inv.getSelectedSlot(), io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.kind(p.getOffhandItem()), b);
            }
        });
        smash = new AirSmash(q -> strikeActive() ? air.strike().strikeMace(q) : q.mace.mace, () -> strikeActive() && air.strike().stunBusy(), q -> strikeActive() ? air.strike().minFall() : Double.NaN,
                this::escapeIntent, q -> strikeActive() ? air.strike().chosen() : -1).swapHeight(q -> strikeActive() ? air.strike().swapHeight() : Double.NaN)
                .swapLeave(q -> strikeActive() ? air.strike().swapLeaveP() : 0).sameTick(q -> AirStrike.maceSameTick(h, table))
                .clickEarly(q -> io.github.noncontextual.playerecho.brain.skill.MaceKit.clickEarly(table, h, "quickSwap.maceClickEarly")).glideSwap(q -> continuation.glideSwap(q,slot.glideSwap(q)));
    }

    /** 锤战技能的档表：破盾的判断反应换成本兵的 */
    private static TierTable table(io.github.noncontextual.playerecho.brain.core.Dist judge) {
        var reg = ContentRegistry.get();
        return t -> new ProfParams() {
            private final ProfParams base = reg.skill("mace").tier(String.valueOf(t));

            public int tier() {
                return base.tier();
            }

            public String method() {
                return base.method();
            }

            public io.github.noncontextual.playerecho.brain.core.Dist dist(String key) {
                return key.equals("axeBreak.judge") ? judge : base.dist(key);
            }

            public double num(String key, double fallback) {
                return base.num(key, fallback);
            }
        };
    }

    /**
     * 接上宿主的实例：逃生决策拿到锤战用法的两个入口与门（S4），GameTest 经本包读宿主的下高处 / 进食 / 空闲 / 防锤
     */
    void attach(Descend descend, Sustain sustain, Idle idle, EscapeSlot esc, MaceDefence maceDefence, BooleanSupplier maceFree, BooleanSupplier flightFree,
                BooleanSupplier recoveryFree) {
        this.recoveryFree = recoveryFree;
        this.descend = descend;
        this.sustain = sustain;
        this.idle = idle;
        this.maceDefence = maceDefence;
        var windPearl = new io.github.noncontextual.playerecho.brain.skill.escape.WindPearlEscape(q -> q.mace.wind, q -> q.mace.pearl, q -> q.mace.height(q.self.pos.y()), new io.github.noncontextual.playerecho.brain.mech.PearlTerrain(() -> p),
                habits.profile().num("escape.pearlDist", io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan.DEFAULT_DIST));
        // 锤用法与直飞两道体内手门问注册表（SkillClaims：escape / escape#flight，X1 第 3 步）
        this.escape = esc.mace(new EscapeSlot.Candidate(windPearl.id(), windPearl), new EscapeSlot.Candidate(windLungeEscape.id(), windLungeEscape), maceFree)
                .flight(new EscapeSlot.Candidate(directFlight.id(), directFlight), flightFree);
    }

    private record RouteTask(MaceDive.Source source,Object task,int squad,int issued,int heard,boolean held) {}
    private boolean routeSender(MaceDive.Source source){return hook.routeOffer()!=null&&hook.routeSource()==source;}
    private boolean routeReady(MaceDive.Source source){return source==MaceDive.Source.FOLLOW?lift.diveYieldReady():descend.diveYieldReady();}
    private DiveTransfer.Key routeKey(MaceDive.Source source,long born,Snapshot s){
        var offer=hook.routeOffer();boolean committed=offer!=null&&offer.committed();
        if(continuation.active()||p==null||source==null||s==null||!BotUnit.enemyOf(p,shell.target)||s.target()==null
                ||s.target().id!=shell.target.getId()||!s.target().visible)return null;
        if(!committed&&(!physicalCarries||!routeReady(source)||hook.netOffer()!=null||ElytraNet.active(p)
                // 别的技能占着手 / 身体（X1 第 3 步：改问注册表，不再点名；交接来源与收方 Engage 另判）
                ||shell.shadow.holdsExcept(io.github.noncontextual.playerecho.brain.SkillClaims.Resource.HANDS,"slot",
                        source==MaceDive.Source.FOLLOW?"lift":null,source==MaceDive.Source.DESCEND?"descend":null)||p.isUsingItem()
                ||slot.busy()&&(offer==null||!slot.ownsNet(offer))
                ||source==MaceDive.Source.FOLLOW&&lift.willEscape(s,habits.profile())))return null;
        if(!committed&&(source==MaceDive.Source.FOLLOW&&!s.lift.routeClear
                ||source==MaceDive.Source.DESCEND&&s.descend.aheadBlocked))return null;
        int pool=-1,issued=shell.view.seq();
        // 没有命令视图的兵（无首领、无所属玩家：LeaderArmy.view0 直接给 OrderView.NONE，从不写 heardSquad）没有编队命令可失效，按独立兵处理；
        // 原来这里查 heardSquad == 编队号恒不成立，route 建不出来，下高处滑翔一次也让不出俯冲（ac_p2_glidesmash 11-04 df35ad34 起红）
        if(!shell.standalone()&&!shell.view.none()){
            if (!BotUnit.directory.currentSquadOrder(shell, p.getName().getString().toLowerCase(Locale.ROOT), shell.heardSquad, shell.view.seq())) return null;
            pool = shell.heardSquad;
            issued = shell.view.seq();
        }
        var task=new RouteTask(source,shell.movementTask(p),pool,issued,shell.view.seq(),shell.command.held());
        return new DiveTransfer.Key(born,shell.incarnation,WorldScope.id(p),
                shell.target.getUUID(),shell.target.getId(),task);
    }
    private void checkRoute(Snapshot s){
        var offer=hook.routeOffer();if(offer==null)return;
        boolean valid=offer.key().equals(hook.routeKey(s))&&(offer.committed()||hook.routeValid(s));
        if(!valid){if(offer.committed())offer.cancel();else slot.rejectNet(offer);}
    }
    private static boolean routeGear(ServerPlayer p){
        boolean mace=false,chest=false;
        for(int i=0;i<9;i++){
            var stack=p.getInventory().getItem(i);mace|=ItemCaps.mace(stack);
            var equip=stack.get(net.minecraft.core.component.DataComponents.EQUIPPABLE);
            chest|=!stack.isEmpty()&&!ItemCaps.glider(stack)&&equip!=null
                    &&equip.slot()==net.minecraft.world.entity.EquipmentSlot.CHEST;
        }
        return mace&&chest;
    }
    /** Native HEAD confirms both real grants; no macro RNG, item operation, clock or movement is executed here. */
    public static void acknowledgeRoute(ServerPlayer p,BotInput in){
        var pack=LIVE.get(p.getUUID());if(pack==null)return;
        var offer=pack.hook.routeOffer();if(offer==null)return;
        long now=p.level().getServer().getTickCount();
        var s=pack.snap;
        if(offer.committed()){
            if(s!=null&&!offer.key().equals(pack.hook.routeKey(s)))offer.cancel();
            return; // The accepted body owner must recover on invalidation, never be dropped after sender release.
        }
        if(!offer.live(now)||!routeGear(p)||in.netActive||!p.isAlive()||!p.isFallFlying()||p.onGround()||p.isInWater()
                ||p.hurtTime!=0||p.isUsingItem()||!ElytraNet.isElytra(p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST))
                ||InventoryInput.inventoryBusy(p)||in.slotLock>0||!p.containerMenu.getCarried().isEmpty()){
            pack.slot.rejectNet(offer);return;
        }
        // LOD skips are waiting, never a substitute for a fresh decision/grant pair.
        if(s==null||now<s.tick||now-s.tick>1)return;
        var key=pack.hook.routeKey(s);
        if(!io.github.noncontextual.playerecho.brain.perception.LosCache.sees(p, pack.shell.target)){pack.slot.rejectNet(offer);return;}
        if(!offer.matches(key,now)||!MaceDive.netReady(s,pack.habits.profile())||!pack.hook.routeValid(s)){pack.slot.rejectNet(offer);return;}
        if(!offer.adopted()){
            if(pack.slot.adoptNet(offer,key,now)&&(InputSession.debug||LIFT_LOG))
                ModLog.LOG.info("[air-yield] {} source={} adopted={} now={} target={}",pack.name(),pack.hook.routeSource(),offer.key().rescue(),now,key.targetEntity());
            return;
        }
        if(!offer.commit(key,now))return;
        boolean released=pack.hook.routeSource()==MaceDive.Source.FOLLOW
                ?pack.lift.releaseDiveYield(s):pack.descend.releaseDiveYield(s);
        if(!released)offer.cancel(); // The adopted owner then initializes actual Recovery, never an old attack.
        if(InputSession.debug||LIFT_LOG)ModLog.LOG.info("[air-yield] {} source={} commit={} now={} released={} target={}",
                pack.name(),pack.hook.routeSource(),offer.key().rescue(),now,released,key.targetEntity());
    }

    /** gate 为假的 tick 被包的技能不 tick（保持 RUNNING、不交 Intent），其余照被包的技能 */
    static Skill freeze(Skill skill, BooleanSupplier gate) {
        return new Skill() {
            public boolean countsForNear() {
                return skill.countsForNear();
            }

            public String id() {
                return skill.id();
            }

            public Set<Purpose> purposes() {
                return skill.purposes();
            }

            public boolean ready(SkillContext c) {
                return skill.ready(c);
            }

            public double suitability(SkillContext c) {
                return skill.suitability(c);
            }

            public Range effectiveRange(SkillContext c) {
                return skill.effectiveRange(c);
            }

            public SkillRun start(SkillContext c) {
                return skill.start(c);
            }

            public Interruptibility interruptibility(SkillRun r) {
                return skill.interruptibility(r);
            }

            public Status tick(SkillRun r, SkillContext c, IntentSink out) {
                return gate.getAsBoolean() ? skill.tick(r, c, out) : Status.RUNNING;
            }

            @Override public boolean drafts() { return skill.drafts(); }

            @Override public Draft draft(SkillRun r, SkillContext c) {
                Draft work = skill.draft(r, c);
                return work == null ? null : out -> !gate.getAsBoolean() || work.commit(out);
            }

            public void denied(SkillRun r, Intent i) {
                skill.denied(r, i);
            }

            public Skill underlying() {
                return skill.underlying();
            }

            @Override
            public void suspend(SkillRun r, SkillContext c) {
                skill.suspend(r, c);
            }

            @Override
            public void skipped(SkillContext c) {
                skill.skipped(c);
            }

            @Override
            public double commitment(SkillContext c) {
                return skill.commitment(c);
            }

            public boolean ownsCarrier(SkillContext c) {
                return skill.ownsCarrier(c);
            }

            @Override
            public boolean maintains(SkillContext c) {
                return skill.maintains(c);
            }
        };
    }

    /**
     * 快照里锤战的读数（宿主建完共用部分后、背包里有锤的 tick 调）：被连击计数、预判档、身边的人、长矛前方的自己人、逃生距离、目标的触及 / 准星
     * （空战按此刻准星，不外推）、空中技能占用
     */
    void fill(Snapshot s, long tick) {
        long ft = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        var handoff=hook.netOffer();
        if(handoff!=null&&handoff.committed()&&!ElytraNet.sameDiveTask(p,handoff))handoff.cancel();
        var h = habits.profile();
        LivingEntity target = shell.target;
        s.mace.sites = sites;
        s.predictTier = (int) Math.max(0, Math.min(3, h.num("tier.maceSmash", 2)));
        // 档 3 在空中（AC-RNS-2）：身边 8 格的敌人每 tick 重查视线（原 4 tick 一查是性能折中，不是人的感知限制）
        boolean fastLos = s.predictTier >= 3 && !p.onGround();
        io.github.noncontextual.playerecho.brain.core.Prof.lap("mace:pre", ft);
        long ot = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        shell.othersForHost(p, target, s.mace, tick, fastLos);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("host:maceOthers", ot);
        ft = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        s.mace.spearAllyAhead = friendlyInSpearLane();
        ft = io.github.noncontextual.playerecho.brain.core.Prof.lap2("mace:spear", ft);
        // P4-0：矛线自己人每次快照都算，与 LungeChase / WindLunge 读点（b2:spearRead:*）的次数对照
        if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.core.Prof.count("b2:maceFill", 1);
        s.escapeReach = s.mace.wind >= 0 && s.mace.headroom >= 4 && RouteInputs.windThrowTier(h) >= 1 ? 6 : Double.NaN;
        s.mace.airSkillActive = busy() || descend.active() || recovery.active() || lift.active();
        if (!s.self.gliding) hook.reset();
        if (s.mace.mace >= 0) s.inv.slots.put(ItemIds.MACE, s.mace.mace);
        var t = s.target();
        // 鞘翅俯冲的终点（看到的目标位置）脚下有没有可站地面（end_campaign §2.0）
        if (t != null && s.mace.elytraReachable())
            s.mace.targetGroundY = MaceProbe.groundBelow(p.level(), p, new net.minecraft.world.phys.Vec3(t.pos.x(), t.pos.y() + 0.01, t.pos.z()));
        ft = io.github.noncontextual.playerecho.brain.core.Prof.lap2("mace:mid", ft);
        boolean on = t != null && SoldierHost.meleeFacts(p, shell, t, null, null, s.mace.spear >= 0);
        s.mace.spearCrosshair = s.mace.spear >= 0 && on;
        ft = io.github.noncontextual.playerecho.brain.core.Prof.lap2("mace:target", ft);
        checkRoute(s);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("mace:route", ft);
    }

    /** 本 tick 命令段走了哪一支（诊断） */
    public String followWhy() {
        return shell.followBranch;
    }

    public long followWhyTick() {
        return shell.followBranchTick;
    }

    public boolean carries() { return physicalCarries; }

    /** S2c §2.5 */
    void physicalCarries(boolean carries){physicalCarries=carries;slot.newEntries(carries);}

    /** 起飞、Engage、逃生的门之前跑（改前 prepareContinuationMount，SkillGates 的准备）：接续的接手方在本 tick 门判之前定下来 */
    void prepareMounts() {
        continuation.prepareTakeover(descend,snap);
    }
    public boolean continuationActive() { return continuation.active(); }

    public boolean airMacro() { return slot.busy() || continuationActive(); }

    /** 门表事实 SLOT_SIT 的续做判据（FlightMountGate.continuing）读它 */
    public FlightContinuation continuation() { return continuation; }

    /** 门读的事实（SkillGates）：物品、载体接续、俯冲路由；只读，不调 prepareMounts */
    boolean gateFact(io.github.noncontextual.playerecho.brain.SkillClaims.Fact f) {
        return switch (f) {
            case CARRIES -> physicalCarries;
            case CONT_ACTIVE -> continuation != null && continuation.active();
            case CONT_AIR -> continuation != null && continuation.from(FlightContinuation.Source.AIR);
            case CONT_FOLLOW -> continuation != null && continuation.from(FlightContinuation.Source.FOLLOW);
            case CONT_DIRECT -> continuation != null && continuation.from(FlightContinuation.Source.DIRECT);
            case TAKEOVER -> continuation != null && continuation.takeoverPending();
            case LEDGER -> continuation != null && continuation.ledgerPending();
            case ROUTE_FOLLOW -> hook != null && routeSender(MaceDive.Source.FOLLOW);
            case ROUTE_DESCEND -> hook != null && routeSender(MaceDive.Source.DESCEND);
            default -> throw new IllegalArgumentException("not a mace pack fact: " + f);
        };
    }
    void confirmVoidTakeover(List<Intent> granted) {
        if(!continuation.receiverGranted(granted)||p==null)return;
        var owner=continuation.takeoverOwner();var frame=List.copyOf(granted);
        var player=p;var world=p.level();var life=shell.incarnation;
        long written=p.level().getServer().getTickCount();
        // KEY runs only in a real CLOSED/CLOSED_JUST input frame, after ElytraNet and the menu phase are resolved.
        // A rejected/menu-blocked callback is discarded; the still-owned source submits a fresh proposal next decision.
        BotInput.of(p).act(BotInput.Kind.KEY,q->{
            var in=BotInput.of(q);long now=q.level().getServer().getTickCount();
            if(q!=player||p!=player||!WorldScope.same(q, world)||!life.equals(shell.incarnation)||!q.isAlive()
                    ||!continuation.owns(owner)||!continuation.takeoverPending()||now<written||now-written>1
                    ||in.netActive||!in.look||!descend.id().equals(in.lookBy)||!descend.id().equals(in.moveBy)
                    ||InventoryInput.inventoryBusy(q)||in.slotLock>0||!q.containerMenu.getCarried().isEmpty())return;
            var source=continuation.confirmTakeover(frame,snap);
            if(source==FlightContinuation.Source.AIR)slot.abort();
            else if(source==FlightContinuation.Source.DIRECT)escape.abort();
        });
    }

    private BooleanSupplier recoveryFree = () -> false;

    public boolean occupied() {
        return loadout.active() || busy() || recovery.owned() || lift.active();
    }

    boolean netStrikeObservationNeeded() { return continuation.active() ? continuation.combat() : slot.airRunning(); }
    boolean netStrikeActive() { return strikeActive() && netStrikeObservationNeeded() && air.striking(snap); }

    private boolean strikeActive(){return continuation != null && continuation.active() ? continuation.combatPermitted(snap) : busy()&&!slot.preparingNet()&&!slot.returnRecovery(snap);}

    /** wemmbu_1207 §6：附近起飞格（LiftProbe 按格共享缓存）；ElytraFlight.site 只在脚下起飞不了时问 */
    private final MaceView.TakeoffSites sites = (need, reach) -> p == null ? null : io.github.noncontextual.playerecho.move.LiftProbe.takeoffSpot(p, NullTuning.get().nav, need, reach);

    /** W4 R2 L6：上一 tick 快照下有可行的拉升手段（MaceAir.liftMeans） */
    boolean liftMeans() {
        return snap != null && MaceAir.liftMeans(snap, habits.profile());
    }

    /** Engage 或逃生决策有技能在跑（空中段、起飞前的瞄准、地面逃生；宿主据此停 Sustain、AirRecovery） */
    public boolean busy() {
        return slot.busy() || escape != null && escape.busy();
    }

    /** 正在逃（地面风弹珍珠 / 风弹长矛逃生，或空战控制器的空中逃生段）：出锤反射不抢视角 */
    private boolean flightClear(io.github.noncontextual.playerecho.brain.core.Vec3 from, io.github.noncontextual.playerecho.brain.core.Vec3 to) {
        return p != null && FlightRoutes.clear(p, from, to);
    }

    /** The reflex mounts run before the body macros; preview the exact transition from this frame's snapshot. */
    private FlightContinuation.Plan continuationPlan(Snapshot s) {
        if (p == null) return new FlightContinuation.Plan(List.of(), null);
        // Current command hearing supplies this anchor; the escape never discovers a remote target.
        Vec3 anchor = destination(s);
        var route = anchor == null || continuation.mode() != FlightContinuation.Mode.SELECT ? List.<Vec3>of() : FlightRoutes.plan(p, anchor);
        Vec3 ground = anchor == null ? null : FlightRoutes.approach(p, anchor);
        if (ground == null) ground = FlightRoutes.safety(p);
        return new FlightContinuation.Plan(route, ground);
    }

    /** First supported use: wait near the currently heard FOLLOW anchor, within a bounded loaded flight envelope. */
    private boolean clearOrbitEnvelope(io.github.noncontextual.playerecho.brain.core.FlightEnvelope.Bounds body){
        orbitProofWorld=p==null?null:p.level();return p!=null&&FlightRoutes.clearEnvelope(p,body);
    }
    /** Recheck the actual angle after arbitration. A steering estimate never proves the motor's output. */
    public static void guardInputMotors(ServerPlayer player, BotInput in, List<Intent> granted, boolean escapeLook,
                                        List<BotInput.Action> escapeRockets, List<BotInput.Action> orbitRockets) {
        if (escapeLook || !escapeRockets.isEmpty()) guardEscapeMotor(player, in, escapeLook, escapeRockets);
        guardOrbitMotor(player, in, granted, orbitRockets);
        var pack = LIVE.get(player.getUUID());
        if (pack != null && pack.hook.transferOffer() != null)
            pack.hook.transferOffer().granted(granted, player.level().getServer().getTickCount());
    }

    public static void guardEscapeMotor(ServerPlayer player, BotInput in, boolean ownsLook, List<BotInput.Action> rocketActions) {
        if (!player.isFallFlying()) {
            if (!rocketActions.isEmpty()) in.rejectUnexecutedUse(rocketActions);
            return;
        }
        if (!in.look && rocketActions.isEmpty()) return;
        var from = new Vec3(player.getX(),player.getY(),player.getZ());
        var v = player.getDeltaMovement();
        var velocity = new Vec3(v.x,v.y,v.z);
        var actual = new io.github.noncontextual.playerecho.brain.core.FlightEnvelope.Heading(in.look ? in.yaw : player.getYRot(),in.look ? in.pitch : player.getXRot());
        double[] step = {v.x,v.y,v.z};
        io.github.noncontextual.playerecho.brain.core.Ballistics.glideStep(step,actual.yaw(),actual.pitch());
        boolean movingClear = FlightRoutes.clear(player,from,from.add(new Vec3(step[0],step[1],step[2])));
        if (ownsLook && !movingClear) in.proposeLook("escapeMotor",false,in.yaw,in.pitch);
        if (!rocketActions.isEmpty()) {
            var proof = io.github.noncontextual.playerecho.brain.core.FlightEnvelope.predict(from,velocity,
                    io.github.noncontextual.playerecho.brain.core.FlightEnvelope.Boost.STARTING,actual);
            if (io.github.noncontextual.playerecho.brain.mech.MaceProbe.fireworkBoost(player)>0 || !movingClear || !new io.github.noncontextual.playerecho.brain.core.FlightEnvelope.Budget().clear(proof,body -> FlightRoutes.clearEnvelope(player,body)))
                in.rejectUnexecutedUse(rocketActions);
        }
    }

    /** The motor has run exactly once; this only validates/rejects buffered input before native execution. */
    public static void guardOrbitMotor(ServerPlayer player,BotInput in,List<Intent> granted,List<BotInput.Action> rocketActions){
        var unit=BotUnit.directory.player(player);
        var pack=unit!=null&&unit.shadow!=null?unit.shadow.mace:LIVE.get(player.getUUID());
        if(pack==null||pack.continuation==null||!pack.continuation.orbitMotorPending())return;
        SkillRun body=null;boolean rocket=false,foreignUse=false;
        for(var intent:granted){
            boolean ownedRocket=intent.owner() instanceof SkillRun run&&pack.continuation.owns(run)&&intent.plan()!=null
                    &&FlightContinuation.LOITER_ROCKET.equals(intent.plan().why())&&intent.get(Channel.MOUSE_R)==Button.CLICK;
            if(ownedRocket)rocket=true;
            else if(intent.get(Channel.MOUSE_R)==Button.CLICK||intent.get(Channel.MOUSE_R)==Button.HOLD)foreignUse=true;
            if(intent.owner() instanceof SkillRun run&&pack.continuation.owns(run)&&intent.plan()!=null
                    &&FlightContinuation.LOITER_BODY.equals(intent.plan().why())&&intent.has(Channel.LOOK)&&intent.has(Channel.MOVE_PLANAR))body=run;
        }
        var projected=in.select>=0&&in.select<9?player.getInventory().getItem(in.select):player.getMainHandItem();
        boolean foreignRocket=foreignUse&&(ItemCaps.flightFirework(projected)||ItemCaps.flightFirework(player.getOffhandItem()));
        var result=pack.continuation.guardOrbitMotor(body,player.level().getServer().getTickCount(),WorldScope.same(player, pack.orbitProofWorld),foreignRocket,
                new Vec3(player.getX(),player.getY(),player.getZ()),new Vec3(player.getDeltaMovement().x,player.getDeltaMovement().y,player.getDeltaMovement().z),
                player.getYRot(),player.getXRot(),in.yaw,in.pitch,rocket);
        if(result==null)return;
        if(result.holdCurrent()){
            if(result.currentCertified())in.proposeLook("orbitMotor",true,(float)result.yaw(),(float)result.pitch());
            else in.proposeLook("orbitMotor",false,in.yaw,in.pitch);
        }
        if(!rocketActions.isEmpty()){
            // Keep the queued discrete USE, but never turn a CLICK into LOD's repeating right-button hold.
            if(result.dropRocket())in.rejectUnexecutedUse(rocketActions);
            else in.proposeUseHeld("orbitMotor",false);
        }
        if(InputSession.debug||LIFT_LOG)ModLog.LOG.info("[flight-loiter-motor] {} tick={} accepted={} fallbackCertified={} yaw={} pitch={} dropRocket={} queries={} cells={} padded={} postSteps={}",
                pack.name(),result.tick(),result.accepted(),result.currentCertified(),result.yaw(),result.pitch(),result.dropRocket(),result.queries(),result.cells(),result.paddedCells(),result.postSteps());
    }
    /** W3 R3 L3：短程跳飞的那份计划的碰撞缓存（起飞后第一次问时按计划读一次）；没有计划照旧读世界 */
    private FlightSpace hopSpace;

    private boolean hopClear(Vec3 a, Vec3 b, double m) {
        var plan = lift.hopping() ? lift.flownPlan() : null;
        if (plan == null) return FlightRoutes.glideClear(p, a, b, m);
        if (hopSpace == null || hopSpace.plan != plan) hopSpace = FlightSpace.of(p, plan);
        return hopSpace.clear(a, b, m);
    }

    private static Vec3 destination(Snapshot s){return io.github.noncontextual.playerecho.brain.Brain.destinations().destination(s);}
    private FlightContinuation.OrbitSpec orbitSpec(Snapshot s){
        var heard=shell.orderHeard;Vec3 anchor=destination(s);
        if(p==null||heard==null||heard.temp()!=null||anchor==null||!io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.enabled(habits.profile())||!s.hpLow||io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.pressured(s)
                ||s.self.pos.sub(anchor).horizontalLength()>FlightContinuation.ORBIT_NEAR||s.self.pos.y()<anchor.y()+4)return null;
        if (!BotUnit.directory.followsLeaderAnchor(heard.order().type()) || MaceProbe.attachedFireworks(p) > 1) return null;
        // Height and direction are sampled once by the manager, not raised or rerolled on each frame.
        int direction=(shell.id.hashCode()&1)==0?1:-1;
        double preference=Math.clamp(habits.profile().num("airEat.glide",.5),0,1);
        return new FlightContinuation.OrbitSpec(anchor,s.self.pos.y(),FlightContinuation.ORBIT_MAX_RADIUS,direction,preference);
    }

    private boolean escapeIntent() {
        return continuation.protectsBody(snap) || slot.returnRecovery(snap) || escaping() || slot.airRunning() && air.willEscape(snap, habits.profile()) || lift.willEscape(snap, habits.profile());
    }

    boolean escaping() {
        return escape != null && escape.busy() || slot.escaping() || lift != null && lift.escaping();
    }

    private boolean friendlyInSpearLane() {
        if (io.github.noncontextual.playerecho.brain.mt.Mt.on) MtSense.spear(p, shell, snap.mace.spear);
        if (snap.mace.spear < 0 || habits.profile().num("lunge.use", 0) <= 0) return false;
        var range = p.getInventory().getItem(snap.mace.spear).get(net.minecraft.core.component.DataComponents.ATTACK_RANGE);
        if (range == null) return false;
        net.minecraft.world.phys.Vec3 eye = p.getEyePosition(), dir = p.getHeadLookAngle();
        net.minecraft.world.phys.Vec3 start = eye.add(dir.scale(range.effectiveMinRange(p))), end = eye.add(dir.scale(range.effectiveMaxRange(p) + Math.max(0, p.getKnownMovement().dot(dir))));
        if (SPEAR_LANE && !io.github.noncontextual.playerecho.brain.mt.Mt.on) {
            boolean lane = spearLane(range, start, end);
            if (io.github.noncontextual.playerecho.brain.mech.InvPrint.VERIFY) io.github.noncontextual.playerecho.brain.mech.InvPrint.check("spearLane", lane == spearLaneOld(range, start, end), p.getName().getString());
            return lane;
        }
        return spearLaneOld(range, start, end);
    }

    /**
     * S4（snapshot_on_demand.md）：-Dplayerecho.snapSpearLane，默认开。改前先对盒内每个人做视线射线、再按看得见的人的客户端碰撞箱判矛线。
     * 敌我、隐身、视线都只读；只有 seenBox 会登记 / 续期录像带。所以录像带本 tick 已读过的人（seenBoxQuiet）先判碰撞箱，碰不到矛线就不射视线；
     * 其余的人照改前次序先视线后碰撞箱。返回值与对录像带做的事（对谁、按什么次序调 seenBox，直到第一个命中）与改前相同
     */
    static final boolean SPEAR_LANE = !"false".equalsIgnoreCase(SwitchRegistry.property("playerecho.snapSpearLane"));

    private boolean spearLane(net.minecraft.world.item.component.AttackRange range, net.minecraft.world.phys.Vec3 start, net.minecraft.world.phys.Vec3 end) {
        var cands = p.level().getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(range.effectiveMaxRange(p) + 3),
                e -> e != p && e.isAlive() && !e.isSpectator() && !shell.hostileTo(p, e) && !e.isInvisibleTo(p));
        if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.core.Prof.count("spear:cand", cands.size());
        return laneScan(cands, mate -> BotInput.seenBoxQuiet(p, mate), mate -> io.github.noncontextual.playerecho.brain.mt.MtWorld.canSee(p, mate), mate -> {
            var box = BotInput.seenBox(p, mate).inflate(range.hitboxMargin());
            return box.contains(start) || box.clip(start, end).isPresent();
        });
    }

    /**
     * S4 的次序规则（纯函数，单测 SpearLaneOrderTest）：改前 = 依次「看得见且碰撞箱在矛线上」；quiet 的人先判碰撞箱再判视线（视线只读），其余照改前。
     * 返回值相同；对非 quiet 的人调 boxHit（有录像带副作用的那一步）的次序与次数相同
     */
    public static <E> boolean laneScan(java.util.List<E> cands, java.util.function.Predicate<E> quiet, java.util.function.Predicate<E> canSee,
                                java.util.function.Predicate<E> boxHit) {
        for (E e : cands) {
            if (quiet.test(e) ? boxHit.test(e) && canSee.test(e) : canSee.test(e) && boxHit.test(e)) return true;
        }
        return false;
    }

    /** 改前的矛线判定 */
    private boolean spearLaneOld(net.minecraft.world.item.component.AttackRange range, net.minecraft.world.phys.Vec3 start, net.minecraft.world.phys.Vec3 end) {
        for (var mate : p.level().getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(range.effectiveMaxRange(p) + 3),
                e -> e != p && e.isAlive() && !e.isSpectator() && !shell.hostileTo(p, e) && !e.isInvisibleTo(p) && io.github.noncontextual.playerecho.brain.mt.MtWorld.canSee(p, e))) {
            var box = BotInput.seenBox(p, mate).inflate(range.hitboxMargin());
            if (box.contains(start) || box.clip(start, end).isPresent()) return true;
        }
        return false;
    }
}
