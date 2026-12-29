package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.input.InputWriter;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.input.Crosshair;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.BrainHost;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder;
import io.github.noncontextual.playerecho.brain.perception.ItemFacts;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.mobility.Descend;
import io.github.noncontextual.playerecho.brain.mech.DescendProbe;
import io.github.noncontextual.playerecho.brain.skill.reflex.EquipmentNormalizer;
import io.github.noncontextual.playerecho.brain.skill.reflex.JumpReset;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.skill.reflex.ShieldReact;
import io.github.noncontextual.playerecho.brain.skill.reflex.TotemSwap;
import io.github.noncontextual.playerecho.brain.skill.sustain.Eat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import io.github.noncontextual.playerecho.brain.mech.InvPrint;

/**
 * 技能的 Minecraft 侧宿主（docs/SKILLS.md §11.4 C3）：技能调用 BotInput 的翻译函数，每段写下的输入转成 Intent，
 * 选格与鼠标动作一捆（同 tick 生效），其余通道各自一个 Intent（旧代码不声明它们之间的同 tick 约束）。
 * 各段顺序执行、后写覆盖先写，所以同一兵的 顺序执行段之间不经仲裁：后段写到的单通道顶掉前段的 Intent，
 * 选格 / 鼠标捆有通道重叠时合成一捆（动作按入队顺序拼接、鼠标值按拼接后的动作重算），段全部跑完由 flush 一次交出。所有段跑完后撤回旧代码的写入，
 * 由 InputWriter 只写仲裁分到的捆。
 * 子类决定包哪段旧代码（Soldier：BotUnit 三段），生命周期由所属注册表经 Life 提供。
 * C4 起已拆出的反射（TotemSwap、EquipmentNormalizer、JumpReset、ShieldReact）是纯 Java 技能；C5 起触及内近战也是（Soldier）。
 */
public abstract class SoldierHost implements UnitHost {
    public interface Observer {
        boolean trackSnapshots();
        long[] initialSnapshot();
        void snapshot(Snapshot snapshot, long[] previous, boolean first);
        Descend.Listener descent(java.util.function.Supplier<ServerPlayer> player);
        public void jrDrawn(ServerPlayer player, JumpReset.Outcome outcome);
        public void eatStarted(ServerPlayer player, Purpose purpose, float health, double distance);
        public void eatEnded(ServerPlayer player, Purpose purpose, Eat.Outcome outcome, float health, int left, int elapsed, double distance);
        public void eatHeld(ServerPlayer player, boolean moved);
        public void healTick(ServerPlayer player, boolean healing, float health, float absorption, int apples);
    }

    static Observer observer;

    public static void wireObserver(Observer movementObserver) {
        observer = movementObserver;
    }

    /** 所属注册表（NullArmy / PlayerEcho）的生命周期；prepare 返回 DECIDE 前要调 bind */
    public interface Life {
        Prep prepare(UnitHost s);

        void fail(UnitHost s, RuntimeException ex);

        void warn(ServerPlayer leader, String message);
    }

    private static final EnumSet<BotInput.Kind> LEFT = EnumSet.of(BotInput.Kind.CLICK, BotInput.Kind.BLOCK, BotInput.Kind.OTHER);
    /** 无真人在此半径内、目标也不在 max(LOD_TARGET, 本兵射程) 内的兵按 LOD 降频决策（§2.5） */
    static final double LOD_PLAYER = 64, LOD_TARGET = 16, GATE_NEAR = 5;

    final Life life;
    final SnapshotBuilder builder = new SnapshotBuilder();
    /** 本 tick 的快照 */
    public Snapshot snap;

    public Snapshot currentSnapshot() {
        return snap;
    }
    /** 本 tick 每个选格 / 鼠标捆带的原动作 */
    final Map<Intent, List<BotInput.Action>> queued = new IdentityHashMap<>();
    /** 本 tick 顺序执行段产出、还没交给仲裁器的 Intent */
    final List<Intent> pending = new ArrayList<>();
    public ServerPlayer p;
    Player master;
    /** release 之后、旧代码写入之前 */
    BotInput.Frame base;
    /** 上一次决策写入后的输入，LOD 回填用 */
    private BotInput.Frame last;
    /** 下高处（docs/DESCEND.md）：子类在 skills() 里建；感知由 probe 每 tick 写进快照 */
    public Descend descend;
    final DescendProbe probe = new DescendProbe();
    final io.github.noncontextual.playerecho.brain.skill.mobility.BowlRefuge bowl = new io.github.noncontextual.playerecho.brain.skill.mobility.BowlRefuge();

    /** 普通近战只在触及内查准星，长矛另读手持物自己的攻击范围。 */
    static boolean meleeFacts(ServerPlayer p, BotUnit u, Snapshot.EnemyView e, Crosshair.ReachRead read,
                              SnapshotBuilder.Prepared prepared, boolean spear) {
        Boolean reach = !e.visible || read == null ? null : read.read(p, u.target);
        e.inReach = e.visible && (reach != null ? reach : Sight.inReachSeen(p, u.target, Range.MELEE_REACH));
        var outline = e.inReach && Sight.XHAIR_ONCE && prepared != null ? prepared.outline(p) : null;
        var hit = e.inReach || spear && e.visible
                ? (outline == null ? Sight.crosshair(p) : Sight.crosshairFromOutline(p, outline)) : null;
        boolean on = hit != null && (Sight.XHAIR_ONCE ? Sight.owns(hit, u.target) : Sight.aimsAt(p, u.target));
        if (hit != null && InvPrint.VERIFY) InvPrint.check("hostCrosshair",
                Crosshair.sameHit(hit, Sight.crosshair(p)) && on == Sight.aimsAt(p, u.target), p.getName().getString());
        e.crosshair = e.inReach && on;
        e.allyInCrosshair = hit != null && !on && u.allyUnder(p, hit);
        var under = e.inReach && !on ? hit : null;
        e.crosshairEnemyId = under == null ? -1 : u.calloutAnswer.enemyUnder(p, under);
        e.enemyInCrosshair = e.crosshairEnemyId >= 0;
        e.clearTicks = under == null ? 0 : Sight.clearBefore(p, under, u.target);
        return on;
    }

    SoldierHost(Life life) {
        this.life = life;
    }

    public void bind(ServerPlayer p, Player master) {
        this.p = p;
        this.master = master;
    }

    @Override
    public String name() {
        return p == null ? "?" : p.getName().getString();
    }

    @Override
    public Prep prepare() {
        return life.prepare(this);
    }

    @Override
    public void fail(RuntimeException ex) {
        life.fail(this, ex);
    }

    @Override
    public void snapshot(Snapshot s, long tick) {
        beginSnapshot(s);
        build(s, tick);
        endSnapshot(s);
    }

    final void beginSnapshot(Snapshot s) {
        queued.clear();
        pending.clear();
        base = BotInput.of(p).frame();
        snap = s;
        s.fight.reset();
        s.host.reset();
        if (io.github.noncontextual.playerecho.brain.core.Prof.PROF_BY_NEED) io.github.noncontextual.playerecho.brain.core.Prof.lapTag = s.need == null ? "@-" : NEED_TAGS[s.need.ordinal()];
    }

    final void endSnapshot(Snapshot s) {
        if (!(this instanceof Soldier soldier)) return;
        long ct = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        soldier.unit().combatScope.finishContractFacts(s, null, soldier.unit().combatScope.prepareContractFacts(s));
        io.github.noncontextual.playerecho.brain.core.Prof.lap("host:contractFacts", ct);
    }

    static final String[] NEED_TAGS = java.util.Arrays.stream(io.github.noncontextual.playerecho.brain.core.Need.values()).map(n -> "@" + n.name()).toArray(String[]::new);

    /** 跑旧代码里不写输入的开头部分，再建快照 */
    abstract void build(Snapshot s, long tick);

    /** 上次决策时的目标（实体，不是快照） */
    abstract LivingEntity target();

    /** 旧路径写的视角没有要跟的目标（看路、环顾）：AimModel 不加跟踪漂移 */
    boolean steadyLook() {
        return target() == null;
    }

    /** 目标在此距离内始终每 tick 决策 */
    abstract double fullRateWithin();


    /** 逐兵追查（NavTrace，combat_nav.md §1）：起搜索那一刻本 tick 快照里的需要、主技能、兵种、kit、目标看没看见与距离档（同 StateProf 的档）、目标离地 */
    String traceCtx() {
        Snapshot s = snap;
        if (s == null) return "need=- main=- role=" + role() + " kit=- tgt=none dist=- tgd=-";
        Snapshot.EnemyView t = s.target();
        String tgt = t == null ? "none" : t.visible ? "seen" : "lost";
        String dist = t == null ? "-" : t.dist > 16 ? "far" : t.dist > 6 ? "mid" : t.inReach ? "reach" : "near";
        return "need=" + s.need + " main=" + s.primary + " role=" + role() + " kit=" + s.self.kitClass + " tgt=" + tgt + " dist=" + dist
                + " tgd=" + (t == null ? "-" : String.format(java.util.Locale.ROOT, "%.1f", t.dist)) + " tog=" + (t == null ? "-" : t.onGround ? "1" : t.gliding ? "g" : "0");
    }

    /** 下高处的感知：寻路器的"想下去" + DescendProbe 读地形；背包界面开没开只有输入层知道 */
    void senseDescend(Snapshot s, long tick, Navigator nav) {
        int now = p.level().getServer().getTickCount();
        long dt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        nav.descendWish.dropSignals(dropEmergency(s, now), descend == null || !descend.noMethod());
        dt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("desc:signals", dt);
        nav.traceSnap(p, now);
        if (Navigator.trace.enabled() && nav.traceHost == null) nav.traceHost = this::traceCtx;
        boolean wanted = nav.descendWish.descendWanted(now, p);
        dt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("desc:wanted", dt);
        net.minecraft.world.phys.Vec3 goal = nav.descendWish.descendGoal();
        boolean active = descend != null && descend.active();
        if (io.github.noncontextual.playerecho.brain.mt.Mt.on) MtSense.descend(p, wanted, goal, active);
        var motor = BotInput.of(p).aim;
        probe.turn = motor == null ? null : motor::turnTicks;
        probe.voidLanding.solve = descend == null || descend.voidCrossing.solverWanted();
        probe.misses = descend == null ? java.util.List.of() : descend.voidCrossing.pearlMisses();
        probe.fill(s.descend, p, wanted, goal, active, tick);
        dt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("desc:probe", dt);
        s.descend.screenOpen = InventoryInput.inventoryOpen(p);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("desc:screen", dt);
    }

    /** 最近一次挨近战的 tick 与攻击者（跳下规则的紧急 b） */
    private int meleeAt = Integer.MIN_VALUE;
    private net.minecraft.world.entity.Entity meleeBy;

    /**
     * 跳下规则的紧急信号（docs/NAVIGATION.md §3.4）：a 情境是 ESCAPE（低血撤退）且敌人在 escapeEnemyDist 内；
     * b hitWindow tick 内挨过近战（伤害源的直接来源就是攻击者本人）且攻击者还在触及内（站着不动就是挨连招）
     */
    private boolean dropEmergency(Snapshot s, int now) {
        var jump = ContentRegistry.get().skill("descend").json.getAsJsonObject("jump");
        if (s.self.freshHit) {
            var src = p.getLastDamageSource();
            if (src != null && src.getEntity() instanceof LivingEntity a && src.getDirectEntity() == a) {
                meleeAt = now;
                meleeBy = a;
            }
        }
        Snapshot.EnemyView t = s.target();
        boolean escape = s.situation == io.github.noncontextual.playerecho.brain.core.Situation.ESCAPE && t != null
                && t.dist <= jump.get("escapeEnemyDist").getAsDouble();
        boolean comboed = meleeBy != null && meleeBy.isAlive() && now - meleeAt <= jump.get("hitWindow").getAsInt()
                && Crosshair.inReach(p, meleeBy, Range.MELEE_REACH);
        return escape || comboed;
    }

    /** segment 的改写通道表（按 Channel 序号，null = 没写；written 的出参，每宿主复用，用完即弃不跨调用） */
    private final Object[] segWritten = new Object[CHANNELS.length], segRewritten = new Object[CHANNELS.length];
    private static final Channel[] CHANNELS = Channel.values();

    void segment(Runnable body, IntentOwner owner) {
        BotInput in = BotInput.of(p);
        BotInput.Frame before = in.frame();
        body.run();
        List<BotInput.Action> acts = in.actionsSince(before.actions());
        Object[] w = segWritten;
        written(before, in.frame(), acts, w);
        for (Iterator<Intent> it = pending.iterator(); it.hasNext(); ) {
            Intent prev = it.next();
            if (!queued.containsKey(prev) && w[prev.channels().iterator().next().ordinal()] != null) it.remove();
        }
        Intent bundle = null;
        for (int i = 0; i < w.length; i++) {
            Object val = w[i];
            if (val == null) continue;
            Channel c = CHANNELS[i];
            if (c == Channel.HOTBAR || c == Channel.MOUSE_L || c == Channel.MOUSE_R) {
                if (bundle == null) bundle = Intent.of(owner);
                bundle.put(c, val);
            } else {
                pending.add(Intent.of(owner).put(c, val));
            }
        }
        // 仪态设了朝向时视角归仪态：旧代码「W + 转向路的方向」的 W 按它自己要看的方向换成世界方向（赶路 / 站位、NavService.walk、打法接近，hold_gaze_1108）
        BotInput.Frame after = in.frame();
        if (w[Channel.MOVE_PLANAR.ordinal()] instanceof Move && after.look() && io.github.noncontextual.playerecho.brain.core.ReturnDefenceLook.postureOwnsGaze(snap))
            io.github.noncontextual.playerecho.brain.core.ReturnDefenceLook.keepWorldDirection(pending, owner, after.yaw());
        if (bundle == null) return;
        for (Iterator<Intent> it = pending.iterator(); it.hasNext(); ) {
            Intent prev = it.next();
            if (!queued.containsKey(prev) || Collections.disjoint(prev.channels(), bundle.channels())) continue;
            if (!bundle.has(Channel.HOTBAR) && prev.has(Channel.HOTBAR)) bundle.put(Channel.HOTBAR, prev.get(Channel.HOTBAR));
            List<BotInput.Action> all = new ArrayList<>(queued.remove(prev));
            all.addAll(acts);
            acts = all;
            Object[] rw = segRewritten;
            written(before, before, acts, rw);
            for (int i = 0; i < rw.length; i++) if (rw[i] != null) bundle.put(CHANNELS[i], rw[i]);
            it.remove();
        }
        if (!bundle.has(Channel.HOTBAR) && (bundle.get(Channel.MOUSE_R) == Button.HOLD
                || bundle.get(Channel.MOUSE_R) == Button.CLICK)) bundle.keepSelection();
        queued.put(bundle, acts);
        pending.add(bundle);
    }

    @Override
    public int hotbarTarget(Object v) {
        if (v instanceof InputWriter.Hotbar h) return h.swap() ? io.github.noncontextual.playerecho.brain.core.Arbiter.HOTBAR_F : h.select();
        if (v instanceof io.github.noncontextual.playerecho.brain.core.HotbarSlot h) return h.slot();
        if (HotbarSlot.SWAP_HANDS.equals(v)) return io.github.noncontextual.playerecho.brain.core.Arbiter.HOTBAR_F;
        if (!(v instanceof String s) || p == null) return -1;
        int k = snap == null ? -1 : snap.inv.slotOf(s);
        if (k >= 0) return k;
        return s.startsWith("#") ? BotInput.hotbar(p, it -> s.substring(1).equals(ItemFacts.itemClass(it)))
                : BotInput.hotbar(p, it -> !it.isEmpty() && s.equals(ItemFacts.id(it)));
    }

    @Override
    public void flush(IntentSink out) {
        for (Intent it : pending) out.submit(it);
    }

    @Override
    public void write(List<Intent> granted) {
        BotInput in = BotInput.of(p);
        in.restore(base);
        InputWriter.write(p, in, granted, queued);
        last = in.frame();
    }

    /** LOD 的每 tick 例外（远档、轻档共用）：只回填移动的 LOD 帧代替不了的状态 */
    boolean everyTick() {
        // LOD 回填不重放跳跃；爬梯需要持续按空格，并逐 tick 把身体收在梯列里。
        if(p.onClimbable())return true;
        // 下高处时每 tick 决策：落地风弹 / 水桶的出手 tick 不能被降频跳过（审计 #4）
        if (descend != null && (descend.active() || snap != null && snap.descend.wanted)) return true;
        // 进门瞬间与选中的门前 5 格内：门底框常比地面高 1 格，远档跳帧不重放跳跃会贴着底框滑过去（gn3_fixed lkK7，gate_network_1210 §11.2）
        if (p.portalProcess != null) return true;
        if (this instanceof Soldier soldier && soldier.flightIntake.travel.gate != null
                && soldier.flightIntake.travel.gate.entry().sub(new Vec3(p.getX(), p.getY(), p.getZ())).horizontalLength() <= GATE_NEAR) return true;
        return this instanceof Soldier soldier && soldier.restock != null && soldier.restock.active();
    }

    /** 寻路器在忙（轻档排除）：沿路径走、搭路、挖 / 垫、修路、脱困 */
    boolean navBusy() {
        return false;
    }

    @Override
    public boolean far() {
        if (everyTick()) return false;
        LivingEntity t = target();
        double r = fullRateWithin();
        if (t != null && t.isAlive() && WorldScope.same(t, p) && t.distanceToSqr(p) <= r * r) return false;
        for (ServerPlayer q : p.level().players()) {
            if (q.getClass() == ServerPlayer.class && q.distanceToSqr(p) <= LOD_PLAYER * LOD_PLAYER) return false;
        }
        return true;
    }

    /** 轻档的宿主侧条件（perf_1106 P2），按实体此刻：没目标、站在地上、不在鞘翅 / 水 / 岩浆 / 载具上、没在用物品、寻路器不忙（不在走路径 / 搭挖 / 脱困）；爬梯与 far 的其余例外在 everyTick */
    @Override
    public boolean light() {
        if (p == null || target() != null || everyTick()) return false;
        return p.onGround() && !p.isFallFlying() && !p.isInWater() && !p.isInLava() && !p.isPassenger() && !p.isUsingItem() && !navBusy();
    }

    @Override
    public void backfill() {
        BotInput.of(p).backfill(last, p);
    }

    /** P4-0 计数：只读实体与寻路器状态；敌对按队伍判（!isTeammate），不走 Stance（有状态） */
    @Override
    public boolean engaged() {
        if (p == null) return true;
        if (p.hurtTime > 0 || !p.onGround() || p.isFallFlying() || p.isInWater() || p.isInLava() || p.isPassenger() || p.isUsingItem() || navBusy()) return true;
        for (ServerPlayer q : p.level().players())
            if (q != p && q.isAlive() && !q.isSpectator() && q.distanceToSqr(p) <= 32 * 32 && !BotUnit.relations.friendly(p, q)) return true;
        return false;
    }

    /** a → b 之间改过的通道及其末值，写进 out（按 Channel 序号，没改的为 null） */
    private void written(BotInput.Frame a, BotInput.Frame b, List<BotInput.Action> acts, Object[] out) {
        java.util.Arrays.fill(out, null);
        if (a.forward() != b.forward() || a.strafe() != b.strafe()) out[Channel.MOVE_PLANAR.ordinal()] = new Move(b.forward(), b.strafe());
        if (a.jump() != b.jump()) out[Channel.JUMP.ordinal()] = b.jump();
        if (a.sprint() != b.sprint()) out[Channel.SPRINT.ordinal()] = b.sprint();
        if (a.sneak() != b.sneak()) out[Channel.SNEAK.ordinal()] = b.sneak();
        if (a.look() != b.look() || Float.compare(a.yaw(), b.yaw()) != 0 || Float.compare(a.pitch(), b.pitch()) != 0) {
            // 旧代码在这段里自己设的 aimSteady / aimTol（Navigator.bridgeRun）随 LOOK 带过去：InputWriter 先 restore 再写，否则这两个旗标丢掉，
            // 盯着靶子时按跟踪算 OU 漂移、容差 0 不修，搭路的偏航漂 ±40°（0.8.0 part 9）
            BotInput live = p == null ? null : BotInput.of(p);
            boolean ownSteady = live != null && live.aimSteady;
            out[Channel.LOOK.ordinal()] = new InputWriter.Look(b.look(), b.yaw(), b.pitch(), steadyLook() || ownSteady, ownSteady ? live.aimTol : 0);
        }
        if (a.select() != b.select() || a.swap() != b.swap() || a.slotLock() != b.slotLock()) {
            out[Channel.HOTBAR.ordinal()] = new InputWriter.Hotbar(b.select(), b.swap(), b.slotLock());
        }
        Button l = null, r = null;
        for (int i = 0, n = acts.size(); i < n; i++) {
            BotInput.Kind k = acts.get(i).kind();
            // 背包界面点格子不属于鼠标通道（还没有技能用它）
            if (k == BotInput.Kind.INVENTORY) continue;
            if (LEFT.contains(k)) {
                if (l != Button.CLICK) l = k == BotInput.Kind.CLICK ? Button.CLICK : k == BotInput.Kind.BLOCK ? Button.HOLD : l == null ? Button.RELEASE : l;
            } else {
                r = k == BotInput.Kind.USE ? Button.HOLD : k == BotInput.Kind.USE_ON_BLOCK ? Button.CLICK : Button.RELEASE;
            }
        }
        if (l != null) out[Channel.MOUSE_L.ordinal()] = l;
        // 旧代码只"按住右键"、这一 tick 没发动作时也要把按住写出去：basis 帧（AI 改写前）的右键永远是松的，
        // 不写出去就等于每 tick 松手——举盾会变成一闪一闪（4q，作者 10-28「盾不应该是长按吗」）
        if (r == null && b.useHeld()) r = Button.HOLD;
        if (r != null) out[Channel.MOUSE_R.ordinal()] = r;
    }

    /**
     * [slot-sit] 诊断（fix-designs R4-8，-Dplayerecho.debug 时装上，只读）：锤兵在空中、且空战在砸（MaceAir strike）或换需要后 40 tick 内，每决策 tick 一行——
     * SLOT_SIT 保留值（engageSlot 门读 !SLOT_SIT、engageSlotEscape 读 SLOT_SIT）与它的两个输入（续做中、敌压逃生），两个挂载的门 / allowed / continues，
     * 本 tick MOUSE_L 的申请与授予；出锤反射这一 tick 没出锤的原因（AirSmash.block，fix-designs R5-1：CLICK = 出了）
     */
    public static void slotSitDiag(BrainHost host, io.github.noncontextual.playerecho.brain.Brain b) {
        if (!(host instanceof Soldier sol) || sol.mace == null || sol.mace.slot == null || sol.snap == null || sol.snap.self.onGround) return;
        String air = sol.mace.air == null ? "-" : sol.mace.air.phase();
        long age = b.needAge();
        if (!"strike".equals(air) && age > 40) return;
        boolean cont = io.github.noncontextual.playerecho.brain.skill.mace.FlightMountGate.continuing(sol.mace.continuation(), sol.mace.slot.busy());
        ModLog.LOG.info("[slot-sit] {} t{} need={} age={} air={} SLOT_SIT={} continuing={} escapeSit={} smash={}{}", host.name(), sol.snap.tick, sol.snap.need, age,
                air, sol.slotSit.held(), cont, io.github.noncontextual.playerecho.brain.core.SituationTags.pressedAvoid(sol.snap),
                sol.mace.smash == null ? "-" : sol.mace.smash.block(), b.mountLine(sol.mace.slot));
    }
}
