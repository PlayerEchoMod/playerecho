package io.github.noncontextual.playerecho.brain.perception;

import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.brain.mt.MtWorld;
import io.github.noncontextual.playerecho.brain.core.MaceWatch;
import io.github.noncontextual.playerecho.brain.core.MtGuard;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Mechanics;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.DragonStrikeView;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.Notice;
import io.github.noncontextual.playerecho.brain.core.TargetMemory;
import io.github.noncontextual.playerecho.brain.core.ViewDelay;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import io.github.noncontextual.playerecho.mixin.ItemCooldownsAccessor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * 每兵一份，把世界读成 Snapshot（docs/SKILLS.md §3.1）。B1a（§3.7.2）：对手的连续量读 WorldTape 的 t − d 帧（ViewDelay），
 * 举盾动画（raising）读 t − OBSERVE 帧（只算传输与插值，判断性反应由用它的技能另加）；没给 ViewDelay 时 d = 0（重锤指挥官）。
 * 视线仍按实体当前状态每 4 tick 查一次。只读不写；对手血量、对手冷却真值不进快照，对手冷却由看得见的挥手推算（视线外的挥手不算）。
 */
public final class SnapshotBuilder {
    /** 宿主输入层（BotInput）的事实：建快照只读不写；PlayerEcho 启动时装 {@code InputSnapshotFacts.FACTS} */
    public interface InputFacts {
        boolean navHandBusy(ServerPlayer p, long tick);

        boolean crosshairInteractive(ServerPlayer p);

        default boolean crosshairInteractive(ServerPlayer p, net.minecraft.world.phys.BlockHitResult hit) {
            return crosshairInteractive(p);
        }

        boolean clientSprinting(ServerPlayer p);

        /** 滑翔被卡住（BotInput 的 MotionFact.glideStalled） */
        boolean glideStalled(ServerPlayer p);

        boolean idleShieldHands(ServerPlayer p);
    }

    public static InputFacts input;

    private static final int POPPED_WINDOW = 100;

    /** 原版右键先用主手：主手是食物、珍珠、弩这类时举不起副手的盾，先切到武器，没有就切到别的不抢右键的格 */
    private static int shieldHand(net.minecraft.world.entity.player.Inventory inv) {
        if (ItemCaps.passiveShieldHand(inv.getItem(inv.getSelectedSlot()))) return -1;
        int any = -1;
        for (int i = 0; i < 9; i++) {
            var stack = inv.getItem(i);
            if (!ItemCaps.passiveShieldHand(stack)) continue;
            if (ItemCaps.sword(stack) || ItemCaps.mace(stack)) return i;
            if (any < 0) any = i;
        }
        return any;
    }
    private static final int LONG_AGO = 1 << 20;
    /** 挥手节奏：指数平均的权重、计入的最长间隔（更长的当作对手停手，不算节奏）、最多记几名对手 */
    static final float RHYTHM_ALPHA = 0.3f;
    static final int RHYTHM_MAX_INTERVAL = 60, RHYTHM_ENEMIES = 32;

    /** 一名对手看得见的挥手节奏 */
    private static final class Rhythm {
        long lastSwing = Long.MIN_VALUE;
        /** 上次看到挥手之后有过看不见的 tick：这段间隔里可能漏看了挥手，不计 */
        boolean gap;
        float ema, mad;
        int n;
    }

    /** 离散事件可观测的延迟：传输 1 + 插值 1（§3.7.2） */
    public static final int OBSERVE = 2;

    private final Map<Integer, Rhythm> rhythms = new HashMap<>();
    /** B1a 连续视图延迟与它的随机流；null = 零延迟 */
    private ViewDelay delay;
    private Rng delayRng;
    private Seen vision = new Seen(Notice.horizontalHalf(70, Notice.ASPECT), Notice.verticalHalf(70));
    /** 上一 tick 处理到的视图帧号（挥手按帧逐个检测，帧号跳过的中间帧补检） */
    private long viewFrame = Long.MIN_VALUE;
    private int raiseTicks;
    static final Map<Item, String> IDS = new IdentityHashMap<>();

    private boolean dragonStrikeNeeded;
    private Object dragonStrikeLife;
    public void dragonStrike(boolean needed, Object life) { dragonStrikeNeeded = needed; dragonStrikeLife = life; }

    private final Snapshot.EnemyView enemy = new Snapshot.EnemyView();
    private final Map<String, Integer> prevCounts = new HashMap<>();
    private int invHash;
    private int totemUses = -1;
    private int poppedAgo = LONG_AGO;
    /** 上一 tick 正在吃的物品与它当时的 USED 统计（吃完判定：统计涨了 = 原版 finishConsumption 跑了） */
    private Item eating;
    private int eatingUsed;
    private int targetId = -1;
    private boolean targetSwinging;
    private int targetSwingTicks;
    private int swingAgo = LONG_AGO;
    private int blockingTicks;
    private boolean visible;
    private long obsFrame = Long.MIN_VALUE;
    private int sinceSwing = LONG_AGO;
    /** 这一 tick 自己挥了手（含点空；AC-VEX-1 的盾反馈只认挥手，不认换物品清冷却） */
    boolean swungNow;
    /** 上一次拿斧挥手的 tick：斧击会让对手的盾进冷却，之后视图延迟里还看见它举着，那几 tick 的挥手不当盾的试探 */
    private long lastAxeSwing = Long.MIN_VALUE / 2, axeBefore = Long.MIN_VALUE / 2;
    /** AC-VEX-1：每名对手 {连续漏数, 上一帧看到的 hurtTime, 等待结论的剑挥手 tick, 等待结论的斧挥手 tick（-1 = 没有）, 最近一次当目标的 tick, 剑挥手那一 tick 视图帧的血量（floatToIntBits）} */
    private final Map<Integer, long[]> shieldObs = new HashMap<>();
    /** 盾反馈：挥手时离对手多远以内才算"砍在它盾上"（格，原版触及 3 + 0.5 视图误差） */
    static final double SHIELD_PROBE_REACH = 3.5;
    private String mainItem;

    /** 按兵错相的相位（BotUnit.phase）；没给时用实体 id */
    private int phase = Integer.MIN_VALUE;

    public void phase(int phase) {
        this.phase = phase;
    }

    /** SA1210 §9：长效隐身喷溅对本兵的边际值参数（宿主按习惯填），写进 inv.invisValue / invisKeep */
    private double invisValue;
    private int invisKeep;

    public void invisibility(double value, int keep) {
        invisValue = value;
        invisKeep = keep;
    }

    /** 共享宿主 Seen（含 F5 相机状态），避免 BotUnit 与 SnapshotBuilder 视野口径分裂导致 F5 下 s.target() 被误清空 */
    public void delay(ViewDelay d, Rng rng, Seen shared) {
        this.delay = d;
        this.delayRng = rng;
        vision = java.util.Objects.requireNonNull(shared);
    }

    /** A delayed gesture must also have been on screen at the time. */
    private boolean observed(WorldTape.Track observer, WorldTape.Frame frame) {
        return visible && (delay == null || vision.inCone(observer.frame(frame.tick), frame));
    }

    /**
     * @param freshHit / maxHit 沿用 Survival.observe 的结果
     * @param report            本 tick HEAD 的执行回报（BotInput）
     */
    public void build(Snapshot s, long tick, ServerPlayer p, LivingEntity target, boolean freshHit, float maxHit,
                      Snapshot.ActionReport report, double kitReach) {
        build(s, tick, p, target, freshHit, maxHit, report, kitReach, null, false);
    }

    /**
     * @param unseenAt 4c（docs/SKILLS.md §3.8.2）：目标此刻看不见时兵以为它在哪（目标记忆的估计位置），null = 看得见或没有位置线索。
     *                 非 null 时位置、眼睛、距离、速度都换成估计值，visible = false，举盾 / 挥手 / 朝向这些只有看得见才知道的量不更新
     * @param labelOnly 隔墙只看得见名牌（§3.8.6）：位置由 unseenAt 给，身体上的线索（举盾、挥手、朝向、受击）按没看见处理，visible = false
     */
    public void build(Snapshot s, long tick, ServerPlayer p, LivingEntity target, boolean freshHit, float maxHit,
                      Snapshot.ActionReport report, double kitReach, Vec3 unseenAt, boolean labelOnly) {
        build(s, tick, p, target, freshHit, maxHit, report, kitReach, unseenAt, labelOnly, null);
    }

    private void build(Snapshot s, long tick, ServerPlayer p, LivingEntity target, boolean freshHit, float maxHit,
                       Snapshot.ActionReport report, double kitReach, Vec3 unseenAt, boolean labelOnly, Prepared prepared) {
        s.tick = tick;
        s.kitReach = kitReach;
        long bt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        SelfFacts facts = prepared == null ? selfFacts(p, target, tick, true) : prepared.self;
        self(s.self, p, freshHit, maxHit, report, facts);
        s.nav.handBusy = facts.handBusy;
        bt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("build:self", bt);
        s.self.travelGazeSafe = facts.travelGazeSafe;
        if (prepared != null) {
            if (prepared.wall != null) prepared.wall.compute();
            prepared.outline.compute();
            for (int i = 0; i < 36; i++) memo(i, p.getInventory().getItem(i));
            memo(OFFHAND_MEMO, p.getOffhandItem());
        }
        inventory(s, p, report, facts, prepared != null);
        bt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("build:inv", bt);
        buff(s, p, facts, prepared != null);
        bt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("build:buff", bt);
        ItemFacts.mend(s.mend, p, facts.expUses);
        bt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("build:mend", bt);
        if (prepared == null) prepareItems(s, p, target, tick);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("build:items", bt);
        s.targets.clear();
        if (target == null) {
            targetId = -1;
            enemy.dragonStrike = null;
            return;
        }
        boolean same = target.getId() == targetId;
        EnemyFacts targetFacts = prepared == null ? enemyFacts(p, target, tick, new LosCache.Observations(), unseenAt == null && !labelOnly) : prepared.target;
        var sight = prepared == null ? targetFacts.sight : prepared.sight;
        visible = unseenAt == null && !labelOnly && sight.body(target.getId());
        if (!visible && unseenAt == null) {
            targetId = -1;
            return;
        }
        enemy(enemy, p, target, tick, targetFacts, sight, prepared == null ? shieldDebug : this::bufferShieldDebug);
        enemy.remembered = !visible;
        if (visible) enemy.lastMainClass = enemy.mainHandClass;
        else if (!same) enemy.lastMainClass = null;
        if (!visible) unseen(enemy, s.self.pos, unseenAt);
        if (!same || !dragonStrikeNeeded || enemy.dragonStrike != null
                && !enemy.dragonStrike.belongs(target.getUUID(), p.level(), dragonStrikeLife)) enemy.dragonStrike = null;
        if (dragonStrikeNeeded && enemy.visible && target instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon dragon) {
            var f = targetFacts.frames.frame(tick - enemy.viewDelay);
            if (enemy.dragonStrike == null || enemy.dragonStrike.frame() != f.tick) {
                enemy.dragonStrike = new io.github.noncontextual.playerecho.brain.core.DragonStrikeView(
                        enemy.id, target.getUUID(), p.level(), dragonStrikeLife, tick, f.tick, f.dragonParts);
            }
        }
        s.targets.add(enemy);
    }

    private record SelfFacts(float armor, float toughness, Float protection, float maxHp, boolean climbing,
                             boolean wall, boolean rain, boolean crosshair, boolean handBusy, boolean sprinting, boolean glideStalled,
                             boolean idleShield, boolean travelGazeSafe, Boolean lavaNear, boolean lavaBelow, int fireworkBoost,
                             float attackProgress, float attackPerTick, String activeId, String mainId, String chestId,
                             String ate, int eatingUses, int totemUses, int splashUses, int bowUses, int expUses, int ownPearls, Vec3 seenOwnPearl) {}

    private record EnemyFacts(WorldTape.Track frames, WorldTape.Track observer, WorldTape.Frame frame,
                              GroundFacts.Edge edge, boolean webFeet, boolean webHead, boolean wet, String name, LosCache.Observations sight) {}

    public static final class Prepared {
        private final SelfFacts self;
        private final EnemyFacts target;
        private final Threats threats;
        private final LosCache.Observations sight;
        private final WallRead wall;
        private final io.github.noncontextual.playerecho.brain.mt.MtWorld.OutlineRead outline;

        private Prepared(SelfFacts self, EnemyFacts target, Threats threats, LosCache.Observations sight, WallRead wall,
                         io.github.noncontextual.playerecho.brain.mt.MtWorld.OutlineRead outline) {
            this.self = self;
            this.target = target;
            this.threats = threats;
            this.sight = sight;
            this.wall = wall;
            this.outline = outline;
        }

        public boolean climbing() { return self.climbing; }

        public net.minecraft.world.phys.BlockHitResult outline(ServerPlayer p) {
            return outline.hit(p, p.blockInteractionRange());
        }
    }

    private static final class WallRead {
        private final net.minecraft.core.BlockPos feet;
        private final net.minecraft.world.phys.Vec3 position;
        private final float yaw;
        private final net.minecraft.server.level.ServerLevel world;
        private final io.github.noncontextual.playerecho.brain.mt.ChunkView chunks;
        private final long blocks = io.github.noncontextual.playerecho.brain.mt.Mt.blocks;
        private Boolean wall;

        WallRead(ServerPlayer p) {
            feet = wallFeet(p, wallProbe());
            position = p.position();
            yaw = p.getYRot();
            world = p.level();
            chunks = io.github.noncontextual.playerecho.brain.mt.ChunkView.of(world);
            chunks.prefetch(feet.getX() >> 4, feet.getZ() >> 4);
        }

        void compute() {
            long start = io.github.noncontextual.playerecho.brain.core.Prof.t0();
            try {
                wall = !chunks.emptyCollision(feet) && !chunks.emptyCollision(feet.above());
            } catch (io.github.noncontextual.playerecho.brain.mt.MtAbort unavailable) {
                wall = null;
            } finally {
                io.github.noncontextual.playerecho.brain.core.Prof.lap("workers:wallAhead", start);
            }
        }
    }

    public void finishGeometry(Snapshot s, ServerPlayer p, Prepared prepared) {
        var outline = prepared.outline(p);
        s.self.crosshairInteractive = outline == null ? input.crosshairInteractive(p) : input.crosshairInteractive(p, outline);
        if (io.github.noncontextual.playerecho.brain.core.Prof.profile)
            io.github.noncontextual.playerecho.brain.core.Prof.count(outline == null ? "snapshotOutline:recompute" : "snapshotOutline:commit", 1);
        var read = prepared.wall;
        if (read == null) return;
        boolean valid = read.wall != null && read.blocks == io.github.noncontextual.playerecho.brain.mt.Mt.blocks
                && WorldScope.same(p, read.world) && read.position.equals(p.position()) && read.yaw == p.getYRot();
        s.self.wallAhead = p.onGround() && (valid ? read.wall : wallAhead(p, wallProbe()));
        if (io.github.noncontextual.playerecho.brain.core.Prof.profile)
            io.github.noncontextual.playerecho.brain.core.Prof.count(valid ? "wallAhead:commit" : "wallAhead:recompute", 1);
    }

    /** docs/design/perf_parallel_decide.md ADR M2 */
    public Prepared prepare(Snapshot s, long tick, ServerPlayer p, LivingEntity target, boolean bodyKnown,
                            java.util.function.Predicate<LivingEntity> hostile, Object team, int epoch,
                            java.util.function.Function<LivingEntity, Object> teamOf) {
        MtGuard.check("SnapshotBuilder.prepare");
        SelfFacts self = selfFacts(p, target, tick, false);
        WallRead wall = p.onGround() ? new WallRead(p) : null;
        var outline = new io.github.noncontextual.playerecho.brain.mt.MtWorld.OutlineRead(p, p.blockInteractionRange());
        prepareItems(s, p, target, tick);
        var sight = new LosCache.Observations();
        EnemyFacts foe = target == null ? null : enemyFacts(p, target, tick, sight, bodyKnown);
        int d = foe == null ? defaultThreatDelay() : (int) (tick - foe.frame.tick);
        return new Prepared(self, foe, scanThreats(p, tick, target, hostile, team, epoch, teamOf, d, sight), sight, wall, outline);
    }

    public void buildPrepared(Snapshot s, long tick, ServerPlayer p, LivingEntity target, boolean freshHit, float maxHit,
                              Snapshot.ActionReport report, double kitReach, Vec3 unseenAt, boolean labelOnly, Prepared prepared) {
        build(s, tick, p, target, freshHit, maxHit, report, kitReach, unseenAt, labelOnly, prepared);
        fillThreats(s, prepared.threats);
    }

    private String shieldLine;

    private void bufferShieldDebug(String line) {
        shieldLine = line;
    }

    public void flushDiagnostics() {
        MtGuard.check("SnapshotBuilder.flushDiagnostics");
        String line = shieldLine;
        shieldLine = null;
        if (line != null && shieldDebug != null) shieldDebug.accept(line);
    }

    private void prepareItems(Snapshot s, ServerPlayer p, LivingEntity target, long tick) {
        if (target != null) s.items.clear();
        else if (offset(tick, p, ItemFacts.ITEM_EVERY) == 0) ItemFacts.items(s, p, true);
    }

    private int offset(long tick, ServerPlayer p, int period) {
        return Math.floorMod(tick + (phase == Integer.MIN_VALUE ? p.getId() : phase), period);
    }

    static void unseen(Snapshot.EnemyView e, Vec3 self, Vec3 at) {
        e.pos = at;
        e.eye = new Vec3(at.x(), at.y() + 1.62, at.z());
        e.estVel = Vec3.ZERO;
        e.dist = at.sub(self).length();
        e.dy = at.y() - self.y();
        e.reachDist = Double.NaN;
        e.glint = e.eating = e.onGround = e.gliding = e.large = false;
        e.totemPopAt = e.shieldFrame = Long.MIN_VALUE;
        e.observedY = 0;
        e.mainHandClass = null;
        e.headYaw = e.pitch = e.armor = e.toughness = e.heavyArmor = 0;
        e.estCooldown = 0;
        e.visible = false;
        e.blocking = e.raising = false;
        e.blockingTicks = e.raiseTicks = 0;
        e.facingDot = 0;
        e.hurtTime = 0;
        e.crosshair = e.inReach = false;
        e.webFeet = e.webHead = false;
        e.exposed = Snapshot.EnemyView.BODY_NONE;
        e.pushEdge = e.pushDrop = Double.POSITIVE_INFINITY;
    }


    /** 撞墙松键的探测距离（skills/wallGuard.json probe，格） */
    private static double wallProbe() {
        return io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().skill("wallGuard").json.get("probe").getAsDouble();
    }

    /**
     * 按 p 此刻的朝向，脚下水平前方 probe 格处的脚格与头格都有碰撞形状（pvp_skills_0806.md §4，VexBot MeleeWallGuard 的探法；
     * 只有脚格实心是台阶，跳得上去，不算墙）。GameTest 用同一个判据数撞墙按 W 的 tick
     */
    public static boolean wallAhead(ServerPlayer p, double probe) {
        var feet = wallFeet(p, probe);
        var w = p.level();
        return !w.getBlockState(feet).getCollisionShape(w, feet).isEmpty() && !w.getBlockState(feet.above()).getCollisionShape(w, feet.above()).isEmpty();
    }

    private static net.minecraft.core.BlockPos wallFeet(ServerPlayer p, double probe) {
        double r = Math.toRadians(p.getYRot());
        return net.minecraft.core.BlockPos.containing(p.getX() - Math.sin(r) * probe, p.getY() + 1e-3, p.getZ() + Math.cos(r) * probe);
    }

    private SelfFacts selfFacts(ServerPlayer p, LivingEntity target, long tick, boolean readGeometry) {
        Visibility.observe(p);
        float armor = p.getArmorValue();
        float toughness = (float) p.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR_TOUGHNESS);
        long now = tickOf(p);
        Float protection = now % 20 == 0 && p.level() instanceof net.minecraft.server.level.ServerLevel sw
                ? (float) net.minecraft.world.item.enchantment.EnchantmentHelper.getDamageProtection(sw, p, p.damageSources().generic()) : null;
        boolean crosshair = readGeometry && input.crosshairInteractive(p);
        boolean climbing = p.onClimbable();
        boolean wall = readGeometry && p.onGround() && wallAhead(p, wallProbe());
        boolean rain = p.level().isRaining() && p.isInWaterOrRain();
        boolean gaze = target == null && travelGazeSafe(p);
        boolean nether = WorldScope.is(p, net.minecraft.world.level.Level.NETHER);
        Boolean lava = !nether ? Boolean.FALSE : offset(tick, p, GroundFacts.LAVA_EVERY) == 0 ? Boolean.valueOf(lavaInSight(p)) : null;
        var pearls = p.getEnderPearls();
        Vec3 seen = null;
        if (pearls.size() == 1 && !p.hasEffect(MobEffects.BLINDNESS)
                && (p.getMainHandItem().is(Items.ENDER_PEARL) || p.getMainHandItem().is(Items.WIND_CHARGE))) {
            var pearl = pearls.iterator().next();
            if (!pearl.isRemoved() && WorldScope.same(p, pearl) && LosCache.seesPearl(p, pearl, vision))
                seen = vec(pearl.position());
        }
        return new SelfFacts(armor, toughness, protection, p.getMaxHealth(), climbing, wall, rain, crosshair,
                input.navHandBusy(p, now), input.clientSprinting(p), input.glideStalled(p), input.idleShieldHands(p), gaze, lava,
                p.isFallFlying() && lavaBelow(p), io.github.noncontextual.playerecho.brain.mech.MaceProbe.fireworkBoost(p), p.getAttackStrengthScale(0.5f),
                p.getCurrentItemAttackStrengthDelay(), p.isUsingItem() ? ItemFacts.id(p.getUseItem()) : null,
                ItemFacts.id(p.getMainHandItem()), ItemFacts.id(p.getItemBySlot(EquipmentSlot.CHEST)),
                eating != null && used(p, eating) > eatingUsed ? ItemFacts.id(eating) : null,
                p.isUsingItem() && p.getUsedItemHand() == InteractionHand.MAIN_HAND && p.getUseItem().has(DataComponents.CONSUMABLE)
                        ? used(p, p.getUseItem().getItem()) : 0,
                used(p, Items.TOTEM_OF_UNDYING), used(p, Items.SPLASH_POTION), used(p, Items.BOW), used(p, Items.EXPERIENCE_BOTTLE), pearls.size(), seen);
    }

    private long suddenAt = Long.MIN_VALUE;

    private void self(Snapshot.SelfView v, ServerPlayer p, boolean freshHit, float maxHit, Snapshot.ActionReport report, SelfFacts facts) {
        v.pos = vec(p.position());
        v.vel = vec(p.getDeltaMovement());
        v.projectileMotion = vec(p.getKnownMovement());
        long now = tickOf(p);
        double mx = v.pos.x() - selfX, mz = v.pos.z() - selfZ;
        if (selfAt == now - 1 && mx * mx + mz * mz > 9 && !p.isFallFlying() && !p.isAutoSpinAttack()) suddenAt = now;
        v.suddenAt = suddenAt;
        v.lastMove = selfAt == now - 1 && mx * mx + mz * mz <= 1 ? new Vec3(mx, 0, mz) : Vec3.ZERO;
        selfAt = now;
        selfX = v.pos.x();
        selfZ = v.pos.z();
        v.armor = facts.armor;
        v.toughness = facts.toughness;
        if (facts.protection != null) v.protEpf = facts.protection;
        var res = p.getEffect(MobEffects.RESISTANCE);
        v.resistance = res == null ? -1 : res.getAmplifier();
        v.yaw = p.getYRot();
        v.pitch = p.getXRot();
        v.crosshairInteractive = facts.crosshair;
        v.onGround = p.onGround();
        v.sprinting = facts.sprinting;
        v.usingItem = p.isUsingItem();
        v.inWater = p.isInWater();
        v.gliding = p.isFallFlying();
        v.climbing = facts.climbing;
        v.vehicle = p.isPassenger();
        v.wallAhead = facts.wall;
        v.rain = facts.rain;
        v.fallDistance = p.fallDistance;
        v.slowFalling = p.hasEffect(net.minecraft.world.effect.MobEffects.SLOW_FALLING);
        v.hp = p.getHealth();
        v.absorption = p.getAbsorptionAmount();
        v.maxHp = facts.maxHp;
        v.food = p.getFoodData().getFoodLevel();
        v.activeItem = facts.activeId;
        v.useTicks = p.getTicksUsingItem();
        v.useLeft = p.isUsingItem() ? p.getUseItemRemainingTicks() : 0;
        v.activeConsumable = p.isUsingItem() && p.getUsedItemHand() == InteractionHand.MAIN_HAND && p.getUseItem().has(DataComponents.CONSUMABLE);
        v.ate = facts.ate;
        eating = v.activeConsumable ? p.getUseItem().getItem() : null;
        eatingUsed = facts.eatingUses;
        v.hurtTime = p.hurtTime;
        v.freshHit = freshHit;
        v.maxHit = maxHit;
        v.attackProgress = facts.attackProgress;
        v.attackPerTick = facts.attackPerTick;
        // 挥手（含点空）或主手换了物品都会清零攻击冷却（PlayerEntity.tick 的 resetLastAttackedTicks）
        String main = facts.mainId;
        sinceSwing = report.swung || !Objects.equals(main, mainItem) ? 0 : Math.min(sinceSwing + 1, LONG_AGO);
        swungNow = report.swung;
        axeBefore = lastAxeSwing;
        if (swungNow && main != null && main.endsWith("_axe")) lastAxeSwing = tickOf(p);
        mainItem = main;
        v.sinceSwing = sinceSwing;
        v.eye = vec(p.getEyePosition());
        v.blind = p.hasEffect(MobEffects.BLINDNESS);
        v.canSprint = p.getFoodData().hasEnoughFood() && !v.blind;
        v.chestSlot = facts.chestId;
        v.ownPearls = facts.ownPearls;
        v.seenOwnPearl = facts.seenOwnPearl;
        v.pearlTeleports = PearlTeleports.count(p.getUUID());
        v.fireworkBoostLeft = facts.fireworkBoost;
        v.glideStalled = facts.glideStalled;
        v.mainHandClass = ItemCaps.weaponClass(p.getMainHandItem());
        int uses = facts.totemUses;
        poppedAgo = totemUses >= 0 && uses > totemUses ? 0 : Math.min(poppedAgo + 1, LONG_AGO);
        totemUses = uses;
        v.justPopped = poppedAgo < POPPED_WINDOW;
        v.totemUses = uses;
        v.splashUses = facts.splashUses;
        var invisibility = p.getEffect(MobEffects.INVISIBILITY);
        v.invisibilityTicks = invisibility == null ? 0 : invisibility.isInfiniteDuration() ? Integer.MAX_VALUE : invisibility.getDuration();
    }

    /** 弓能射的箭（普通箭、光灵箭、药箭） */
    static boolean arrow(String id) {
        return "minecraft:arrow".equals(id) || "minecraft:spectral_arrow".equals(id) || "minecraft:tipped_arrow".equals(id);
    }

    private static int used(ServerPlayer p, Item item) {
        return p.getStats().getValue(Stats.ITEM_USED.get(item));
    }

    /** A3（neon_review_1207）：脚下 3×3 柱的方块判定按（世界, 脚下格, Mt.blocks）缓存 */
    private net.minecraft.world.level.Level gazeWorld;
    private long gazeFeet, gazeBlocks = -1;
    private boolean gazeGround;

    private boolean travelGazeSafe(ServerPlayer p) {
        if (!p.onGround() || p.isInWater() || p.onClimbable() || p.isFallFlying() || p.isPassenger()
                || p.isUsingItem() || p.hurtTime > 0 || p.getHealth() < 16 || p.isOnFire()
                || p.getDeltaMovement().horizontalDistanceSqr() < 0.0025 || Math.abs(p.getY()-Math.rint(p.getY())) > 0.01) return false;
        long start = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        var w=p.level();
        var feet=p.blockPosition();
        var border=w.getWorldBorder();
        var at=new net.minecraft.core.BlockPos.MutableBlockPos();
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)
            if(!border.isWithinBounds(at.setWithOffset(feet,dx,-1,dz)))return lapGaze(start,"travelGaze:border",false);
        long blocks=io.github.noncontextual.playerecho.brain.mt.Mt.blocks;
        if(w==gazeWorld && feet.asLong()==gazeFeet && blocks==gazeBlocks)return lapGaze(start,"travelGaze:hit",gazeGround);
        int reads=0;
        boolean ground=true, loaded=true;
        columns:
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++) {
            var floor=feet.offset(dx,-1,dz);
            if(!w.hasChunkAt(floor)){loaded=ground=false;break columns;}
            var state=w.getBlockState(floor);
            reads++;
            if(!state.isCollisionShapeFullBlock(w,floor) || state.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)
                    || state.is(net.minecraft.world.level.block.Blocks.ICE) || state.is(net.minecraft.world.level.block.Blocks.PACKED_ICE)
                    || state.is(net.minecraft.world.level.block.Blocks.BLUE_ICE)){ground=false;break columns;}
            for(int dy=1;dy<=3;dy++){reads++;if(!w.getBlockState(floor.above(dy)).isAir()){ground=false;break columns;}}
        }
        if(loaded){gazeWorld=w;gazeFeet=feet.asLong();gazeBlocks=blocks;gazeGround=ground;}
        if(io.github.noncontextual.playerecho.brain.core.Prof.profile)io.github.noncontextual.playerecho.brain.core.Prof.count("travelGaze:reads",reads);
        return lapGaze(start,"travelGaze:miss",ground);
    }

    private static boolean lapGaze(long start, String key, boolean safe) {
        io.github.noncontextual.playerecho.brain.core.Prof.lap(key,start);
        return safe;
    }

    private static void cooldown(Snapshot s, ServerPlayer p, ItemStack stack, String id) {
        var cd = p.getCooldowns();
        var clock = (ItemCooldownsAccessor) cd;
        var entries = clock.playerecho$cooldowns();
        if (entries.isEmpty()) return;
        var entry = entries.get(cd.getCooldownGroup(stack));
        if (entry == null) return;
        int ticks = entry.playerecho$endTime() - clock.playerecho$tickCount();
        if (ticks > 0) s.self.itemCooldowns.put(id, ticks);
    }

    /**
     * 按格记住上一 tick 的物品堆实例与由它算出的 id / 种类 / 武器类 / 长效隐身（11-04 JFR：背包扫描占快照 ~11%，每格每 tick 重算注册名与组件）。
     * 同一个实例的物品类型不变；数量照常每 tick 现读。不用背包 changeCount 当脏标记：吃东西等是直接 decrement 物品堆、不会递增它
     */
    static final class SlotMemo {
        ItemStack ref;
        boolean empty;
        String id, kind, cls;
        boolean invis, flameBow, cartCrossbow, loadedCartCrossbow, slowFallArrow, blastRocket;
        /** 统一进攻效用缓存（只在物品堆实例变更时重算，0 额外每 tick 开销） */
        float meleeDmg, meleeCd, bowDmg;
        /** BuffSplash 认的喷溅药种类（Snapshot.BuffView.SELECTORS 下标），不是为 −1 */
        int buff = -1;
    }

    private static final int OFFHAND_MEMO = 36;
    /** 副手选择器的暂存（每 tick 复用） */
    private final Map<String, Integer> offSel = new java.util.HashMap<>();
    private final SlotMemo[] memos = new SlotMemo[37];

    private SlotMemo memo(int slot, ItemStack st) {
        SlotMemo m = memos[slot];
        if (m == null) m = memos[slot] = new SlotMemo();
        // 同一实例用完会就地 decrement 到 0（图腾触发、吃完、扔出最后一瓶）：实例不变但变成空堆，要按"空不空"一起判
        //（只认实例时用完的图腾还当图腾，副手不补，AC-E2-5 / B1-7 / 图腾备份 / Wraith 自喷红，11-05 bisect 7cf24e2d）
        boolean empty = st == null || st.isEmpty();
        if (m.ref != st || m.ref == null || m.empty != empty) {
            m.ref = st;
            m.empty = empty;
            m.id = ItemFacts.id(st);
            m.kind = ItemFacts.kind(st);
            m.cls = ItemFacts.itemClass(st);
            m.invis = longInvisibility(st);
            m.buff = buffPotion(st);
            m.flameBow = ItemIds.BOW.equals(m.id) && st.getEnchantments().keySet().stream()
                    .anyMatch(key -> key.is(net.minecraft.world.item.enchantment.Enchantments.FLAME));
            // CART1211：缓降箭（防空中锤手）与带烟火之星的烟花（烟花弩）进效用
            var pc = st.is(net.minecraft.world.item.Items.TIPPED_ARROW) ? st.get(net.minecraft.core.component.DataComponents.POTION_CONTENTS) : null;
            m.slowFallArrow = false;
            if (pc != null) for (var arrowEffect : pc.getAllEffects()) if (arrowEffect.getEffect().equals(net.minecraft.world.effect.MobEffects.SLOW_FALLING)) m.slowFallArrow = true;
            m.blastRocket = ItemCaps.combatFirework(st);
            m.meleeDmg = ItemFacts.meleeDamage(st, m.cls);
            m.meleeCd = m.meleeDmg > 0 ? Mechanics.attackCooldownTicks(m.cls) : 0f;
            m.bowDmg = ItemIds.BOW.equals(m.id) ? ItemFacts.bowFullDrawDamage(st) : 0f;
        }
        if (ItemIds.CROSSBOW.equals(m.id)) {
            var charge = st.get(net.minecraft.core.component.DataComponents.CHARGED_PROJECTILES);
            m.loadedCartCrossbow = charge != null && !charge.isEmpty()
                    && charge.getItems().stream().allMatch(ammo -> ammo.is(net.minecraft.tags.ItemTags.ARROWS));
            m.cartCrossbow = charge == null || charge.isEmpty() || m.loadedCartCrossbow;
            if (charge != null) for (var ammo : charge.getItems()) if (ItemCaps.combatFirework(ammo)) m.blastRocket = true;
        } else m.cartCrossbow = m.loadedCartCrossbow = false;
        return m;
    }

    private SlotMemo slotMemo(boolean staged, int slot, ItemStack stack) {
        return staged ? memos[slot] : memo(slot, stack);
    }

    private void inventory(Snapshot s, ServerPlayer p, Snapshot.ActionReport report, SelfFacts facts, boolean staged) {
        Snapshot.InventoryView inv = s.inv;
        Map<String, Integer> counts = inv.counts;
        prevCounts.clear();
        prevCounts.putAll(counts);
        counts.clear();
        inv.slots.clear();
        inv.packSlots.clear();
        inv.offhandSelectors.clear();
        inv.invisibilityInv = -1;
        inv.invisValue = invisValue;
        inv.invisKeep = invisKeep;
        inv.cursorEmpty = p.containerMenu.getCarried().isEmpty();
        inv.cursorInvisibility = longInvisibility(p.containerMenu.getCarried());
        s.self.itemCooldowns.clear();
        int hash = 1;
        // 0.8.6 弓（BowShot）：弓在哪一格、背包里一共几支箭、弓的使用统计（自己的背包与统计，真人看得见）
        inv.bowSlot = inv.bowInv = -1;
        inv.arrows = 0;
        inv.bestMeleeDmg = 0f;
        inv.bestMeleeCd = 0f;
        inv.bowPowerDmg = 0f;
        float bestMeleeDps = 0f;
        for (int i = 0; i < 36; i++) {
            ItemStack st = p.getInventory().getItem(i);
            SlotMemo m = slotMemo(staged, i, st);
            hash = hash * 31 + stackHash(st);
            if (i < 9) inv.hotbarItems[i] = m.id;
            else if (inv.invisibilityInv < 0 && m.invis) inv.invisibilityInv = i;
            inv.mainKinds[i] = m.kind;
            inv.mainCounts[i] = st.isEmpty() ? 0 : st.getCount();
            if (m.meleeDmg > 0f && m.meleeCd > 0f) {
                float dps = m.meleeDmg / m.meleeCd;
                if (dps > bestMeleeDps) {
                    bestMeleeDps = dps;
                    inv.bestMeleeDmg = m.meleeDmg;
                    inv.bestMeleeCd = m.meleeCd;
                }
            }
            if (m.bowDmg > inv.bowPowerDmg) inv.bowPowerDmg = m.bowDmg;
            if (ItemIds.BOW.equals(m.id)) {
                if (i < 9 && inv.bowSlot < 0) inv.bowSlot = i;
                else if (i >= 9 && inv.bowInv < 0) inv.bowInv = i;
            }
            if (arrow(m.id)) inv.arrows += st.getCount();
            // 背包主区：同快捷栏的选择器口径记第一格（hotbar_v2 §1 inv.where），数量并进 counts（整个背包）
            if (!st.isEmpty()) {
                cooldown(s, p, st, m.id);
                ItemFacts.selectors(i < 9 ? inv.slots : inv.packSlots, m, i);
                counts.merge(m.id, st.getCount(), Integer::sum);
            }
        }
        if (inv.bowSlot >= 0) inv.bowInv = -1;
        inv.bowUses = facts.bowUses;
        int crossbow = inv.slotOf(ItemIds.CART_CROSSBOW);
        if (crossbow < 0) crossbow = inv.packSlots.getOrDefault(ItemIds.CART_CROSSBOW, -1);
        inv.canLoadCartArrow = crossbow >= 0 && p.getProjectile(p.getInventory().getItem(crossbow)).is(net.minecraft.tags.ItemTags.ARROWS);
        ItemStack off = p.getOffhandItem();
        SlotMemo om = slotMemo(staged, OFFHAND_MEMO, off);
        if (arrow(om.id)) inv.arrows += off.getCount();
        inv.offhandKind = om.kind;
        inv.offhandCount = off.isEmpty() ? 0 : off.getCount();
        hash = hash * 31 + stackHash(off);
        inv.offhand = om.id;
        if (!off.isEmpty()) {
            cooldown(s, p, off, om.id);
            offSel.clear();
            ItemFacts.selectors(offSel, om, 40);
            inv.offhandSelectors.addAll(offSel.keySet());
        }
        inv.idleShieldSafe = facts.idleShield;
        inv.selected = p.getInventory().getSelectedSlot();
        inv.shieldHand = shieldHand(p.getInventory());
        if (inv.offhand != null) counts.merge(inv.offhand, off.getCount(), Integer::sum);
        if (hash != invHash) {
            invHash = hash;
            inv.version++;
        }
        s.report.copyFrom(report);
        s.report.consumed = null;
        for (Map.Entry<String, Integer> e : prevCounts.entrySet()) {
            if (counts.getOrDefault(e.getKey(), 0) < e.getValue()) {
                s.report.consumed = e.getKey();
                break;
            }
        }
    }

    /** 背包变化检测用（inv.version）：物品按注册表数字 id，不用 Item.hashCode（身份哈希：-XX:hashCode=2 下所有物品相同，换物品同数量就漏检；determinism.md §4） */
    private static int stackHash(ItemStack st) {
        return st.isEmpty() ? 0 : net.minecraft.core.registries.BuiltInRegistries.ITEM.getId(st.getItem()) * 67 + st.getCount();
    }

    // ---- BuffSplash（pvp_skills_0806 §1）：自身效果、着火 / 岩浆、四种喷溅药的位置 ----

    static boolean solid(net.minecraft.world.level.Level w, net.minecraft.core.BlockPos q) {
        return !w.getBlockState(q).getCollisionShape(w, q).isEmpty();
    }

    void buff(Snapshot s, ServerPlayer p, SelfFacts facts, boolean staged) {
        Snapshot.BuffView b = s.buff;
        b.strengthTicks = effectTicks(p, MobEffects.STRENGTH);
        b.speedTicks = effectTicks(p, MobEffects.SPEED);
        b.fireResTicks = effectTicks(p, MobEffects.FIRE_RESISTANCE);
        b.resistanceTicks = effectTicks(p, MobEffects.RESISTANCE);
        b.onFire = p.isOnFire();
        b.fireTicks = Math.max(0, p.getRemainingFireTicks());
        b.inLava = p.isInLava();
        b.nether = WorldScope.is(p, net.minecraft.world.level.Level.NETHER);
        if (facts.lavaNear != null) b.lavaNear = facts.lavaNear;
        // FREEZE1212b（perf_mt.md）：工作线程不读世界，lavaBelow 在主线程 selfFacts 里读好
        b.lavaBelow = facts.lavaBelow();
        java.util.Arrays.fill(b.mainSlot, -1);
        for (int i = 9; i < 36; i++) {
            int k = slotMemo(staged, i, p.getInventory().getItem(i)).buff;
            if (k >= 0 && b.mainSlot[k] < 0) b.mainSlot[k] = i;
        }
    }

    private static boolean lavaBelow(ServerPlayer p) {
        var w = p.level();
        var m = new net.minecraft.core.BlockPos.MutableBlockPos();
        int x = p.getBlockX(), z = p.getBlockZ(), y0 = net.minecraft.util.Mth.floor(p.getY() - 1e-3);
        int y = ColumnProbe.firstBelow(w, m, x, z, y0, Math.max(w.getMinY(), y0 - GroundFacts.LAVA_BELOW_SCAN));
        return y != ColumnProbe.NONE && w.getFluidState(m.set(x, y, z)).is(net.minecraft.tags.FluidTags.LAVA);
    }

    private static int effectTicks(ServerPlayer p, net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect> effect) {
        var e = p.getEffect(effect);
        return e == null ? 0 : e.isInfiniteDuration() ? Integer.MAX_VALUE : e.getDuration();
    }

    /** 眼睛到岩浆格中心的射线（只撞碰撞形状）没被别的方块挡住：真人看得见的岩浆 */
    private static boolean lavaInSight(ServerPlayer p) {
        var w = p.level();
        net.minecraft.world.phys.Vec3 eye = p.getEyePosition();
        net.minecraft.core.BlockPos c = p.blockPosition();
        for (net.minecraft.core.BlockPos q : net.minecraft.core.BlockPos.betweenClosed(c.offset(-GroundFacts.LAVA_RANGE, -GroundFacts.LAVA_RANGE, -GroundFacts.LAVA_RANGE), c.offset(GroundFacts.LAVA_RANGE, GroundFacts.LAVA_RANGE, GroundFacts.LAVA_RANGE))) {
            if (!w.getFluidState(q).is(net.minecraft.tags.FluidTags.LAVA)) continue;
            net.minecraft.world.phys.Vec3 at = net.minecraft.world.phys.Vec3.atCenterOf(q);
            var hit = MtWorld.raycast(w, new net.minecraft.world.level.ClipContext(eye, at, net.minecraft.world.level.ClipContext.Block.COLLIDER,
                    net.minecraft.world.level.ClipContext.Fluid.NONE, p));
            if (hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS || hit.getBlockPos().equals(q)) return true;
        }
        return false;
    }

    /** 喷溅型的力量 II / 迅捷 II / 抗火（任意时长）/ 瞬间治疗（任意等级）/ 神龟（任意，DEP1206 第 3 轮）：Snapshot.BuffView.SELECTORS 下标，不是为 −1 */
    public static int buffPotion(ItemStack stack) {
        if (stack == null || !stack.is(Items.SPLASH_POTION)) return -1;
        var c = stack.get(DataComponents.POTION_CONTENTS);
        if (c == null) return -1;
        if (c.is(net.minecraft.world.item.alchemy.Potions.HEALING) || c.is(net.minecraft.world.item.alchemy.Potions.STRONG_HEALING)) return 0;
        if (c.is(net.minecraft.world.item.alchemy.Potions.FIRE_RESISTANCE) || c.is(net.minecraft.world.item.alchemy.Potions.LONG_FIRE_RESISTANCE)) return 1;
        if (c.is(net.minecraft.world.item.alchemy.Potions.STRONG_STRENGTH)) return 2;
        if (c.is(net.minecraft.world.item.alchemy.Potions.STRONG_SWIFTNESS)) return 3;
        if (c.is(net.minecraft.world.item.alchemy.Potions.TURTLE_MASTER) || c.is(net.minecraft.world.item.alchemy.Potions.LONG_TURTLE_MASTER)
                || c.is(net.minecraft.world.item.alchemy.Potions.STRONG_TURTLE_MASTER)) return 4;
        return -1;
    }

    public static boolean longInvisibility(ItemStack stack) {
        return ItemCaps.longInvisibility(stack);
    }

    /**
     * 末影龙（AC-END-7）：只瞄同一历史帧里的头 / 脖子 / 身体（栖息时只挑头 / 脖子）。
     * 部件旋转也会移动，速度必须比较同名部件，不能只拿龙本体的位移。
     */
    private static void dragonPart(Snapshot.EnemyView e, ServerPlayer p, WorldTape.Frame f, WorldTape.Frame prev) {
        var best=DragonStrikeView.nearest(f.dragonParts,vec(p.getEyePosition()),f.dragonPerched);
        if(best==null)return;
        e.pos=best.feet();e.eye=best.center();e.estVel=Vec3.ZERO;
        e.reachDist=Snapshot.EnemyView.boxDistance(vec(p.getEyePosition()),best.minX(),best.minY(),best.minZ(),best.maxX(),best.maxY(),best.maxZ());
        if(prev.tick==f.tick-1)for(var old:prev.dragonParts)if(old.name().equals(best.name())){
            e.estVel=e.pos.sub(old.feet());break;
        }
        double dx = e.pos.x() - p.getX(), dy = e.pos.y() - p.getY(), dz = e.pos.z() - p.getZ();
        e.dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        e.dy = dy;
    }

    private EnemyFacts enemyFacts(ServerPlayer p, LivingEntity target, long tick, LosCache.Observations sight, boolean bodyKnown) {
        long fi = delay == null ? tick : delay.frame(tick, delayRng);
        WorldTape.Track frames = WorldTape.touch(target, tick);
        WorldTape.Frame f = frames.frame(fi);
        sight.capture(p, target, vision);
        boolean visible = sight.body(target.getId());
        WorldTape.Track observer = visible && delay != null ? WorldTape.touch(p, tick) : null;
        double dx = f.x - p.getX(), dy = f.y - p.getY(), dz = f.z - p.getZ();
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        GroundFacts.Edge edge = !visible || dist > GroundFacts.EDGE_NEAR || target.getId() != targetId ? GroundFacts.Edge.NONE
                : offset(tick, p, GroundFacts.EDGE_EVERY) == 0 ? GroundFacts.pushEdge(f, p) : null;
        var w = p.level();
        boolean feet = visible && w.getBlockState(net.minecraft.core.BlockPos.containing(f.x, f.y, f.z)).is(net.minecraft.world.level.block.Blocks.COBWEB);
        boolean head = visible && w.getBlockState(net.minecraft.core.BlockPos.containing(f.x, f.y + f.eyeHeight, f.z)).is(net.minecraft.world.level.block.Blocks.COBWEB);
        return new EnemyFacts(frames, observer, f, edge, feet, head, bodyKnown && visible && target.isInWaterOrRain(),
                shieldDebug == null ? null : p.getName().getString(), sight);
    }

    private void enemy(Snapshot.EnemyView e, ServerPlayer p, LivingEntity t, long tick, EnemyFacts facts,
                       LosCache.Observations sight, java.util.function.Consumer<String> debug) {
        WorldTape.Frame f = facts.frame;
        WorldTape.Frame prev = facts.frames.frame(f.tick - 1);
        WorldTape.Frame obs = facts.frames.frame(tick - (delay == null ? 0 : OBSERVE));
        boolean fresh = t.getId() != targetId;
        if (fresh) {
            swingAgo = LONG_AGO;
            blockingTicks = 0;
            raiseTicks = 0;
            targetSwinging = false;
            viewFrame = f.tick - 1;
            obsFrame = obs.tick - 1;
        }
        targetId = t.getId();
        e.id = t.getId();
        e.viewDelay = (int) (tick - f.tick);
        e.pos = new Vec3(f.x, f.y, f.z);
        Vec3 v = prev.tick == f.tick - 1 ? new Vec3(f.x - prev.x, f.y - prev.y, f.z - prev.z) : Vec3.ZERO;
        e.estVel = v;
        e.eye = new Vec3(f.x, f.y + f.eyeHeight, f.z);
        double dx = f.x - p.getX(), dy = f.y - p.getY(), dz = f.z - p.getZ();
        e.dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        e.dy = dy;
        e.large = t.getBbWidth() > 2;
        e.dragon = t instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon;
        // R4-10：延迟视图下 眼→碰撞箱（碰撞箱尺寸按实体当前的宽高）；龙按选中的那个部件（dragonPart）
        e.reachDist = Snapshot.EnemyView.boxDistance(vec(p.getEyePosition()), e.pos, t.getBbWidth() / 2, t.getBbHeight());
        if (e.dragon) dragonPart(e,p,f,prev);
        // 举盾、挥手只算看得见的（视线通且在本兵当时的视野半角 fov 内，B1a）：看不见的 tick 观察中断，连续计数归零（重新看见后反应窗口从头算）。
        // 帧号不变的 tick 不重复计
        boolean advanced = f.tick > viewFrame;
        long jump = f.tick - viewFrame;
        boolean seenF = observed(facts.observer, f), seenObs = observed(facts.observer, obs);
        e.blocking = seenF && f.blocking;
        if (advanced) blockingTicks = io.github.noncontextual.playerecho.brain.core.Mechanics.seenBlocking(blockingTicks, seenF, f.blocking);
        e.blockingTicks = blockingTicks;
        if (obs.tick > obsFrame) raiseTicks = io.github.noncontextual.playerecho.brain.core.Mechanics.seenBlocking(raiseTicks, seenObs, obs.raising);
        obsFrame = obs.tick;
        e.shieldFrame = seenObs ? obs.tick : Long.MIN_VALUE;
        if (seenObs) e.observedY = obs.y;
        e.raising = seenObs && obs.raising;
        e.raiseTicks = raiseTicks;
        if (visible) f.appearance(e);
        // 挥手：视图帧跳过的中间帧逐帧补检，每次看到的挥手按它自己那一帧计时（推算冷却与节奏）
        if (advanced) {
            for (long k = Math.max(viewFrame + 1, f.tick - WorldTape.SIZE + 2); k <= f.tick; k++) {
                WorldTape.Frame fk = facts.frames.frame(k);
                boolean sk = observed(facts.observer, fk);
                boolean ns = sk && fk.swinging && (!targetSwinging || fk.swingTicks < targetSwingTicks);
                targetSwinging = sk && fk.swinging;
                targetSwingTicks = sk ? fk.swingTicks : 0;
                swingAgo = ns ? 0 : Math.min(swingAgo + 1, LONG_AGO);
                rhythm(e, t.getId(), fk.tick, ns, sk);
            }
        }
        viewFrame = Math.max(viewFrame, f.tick);
        e.swingAgo = swingAgo;
        e.estCooldown = Math.min(1f, swingAgo / Mechanics.attackCooldownTicks(e.mainHandClass));
        net.minecraft.world.phys.Vec3 to = p.getEyePosition().subtract(f.x, f.y + f.eyeHeight, f.z).normalize();
        e.facingDot = f.lookX * to.x + f.lookY * to.y + f.lookZ * to.z;
        e.hurtTime = f.hurtTime;
        shieldFeedback(e, t.getId(), tick, seenF, advanced, f.hurtTime, jump, facts.name, facts.name == null ? null : debug);
        e.visible = visible;
        e.wet = visible && facts.wet;
        if (facts.edge != null) {
            e.pushEdge = facts.edge.distance();
            e.pushDrop = facts.edge.drop();
        }
        e.totemPopAt = visible && f.popTick != Long.MIN_VALUE && f.tick - f.popTick <= POP_VISIBLE ? f.popTick : Long.MIN_VALUE;
        e.webFeet = facts.webFeet;
        e.webHead = facts.webHead;
        e.exposed = visible ? sight.part(t.getId()) : Snapshot.EnemyView.BODY_NONE;
    }

    /** 盾反馈从漏挡恢复时的诊断。 */
    public static java.util.function.Consumer<String> shieldDebug;
    /** 盾反馈记忆多久没看见这名对手就丢（tick，1 分钟）；每 SHIELD_PRUNE_EVERY tick 扫一次，免得长时间对局里换过的目标越积越多 */
    static final long SHIELD_FORGET = 1200, SHIELD_PRUNE_EVERY = 200;
    private long shieldPrunedAt;

    /**
     * AC-VEX-1 盾反馈（看得见的东西）。前提：我在它正面、它的盾连续看见举着 ≥ SHIELD_DELAY tick、准星在它身上、离它 ≤ SHIELD_PROBE_REACH。
     * 挥剑后等视图延迟与命中窗口。看到闪红算漏，持续观察却没闪红则清零，失去视线不下结论。
     */
    void shieldFeedback(Snapshot.EnemyView e, int id, long tick, boolean seen, boolean advanced, int hurtTime, long jump, String who) {
        shieldFeedback(e, id, tick, seen, advanced, hurtTime, jump, who, shieldDebug);
    }

    private void shieldFeedback(Snapshot.EnemyView e, int id, long tick, boolean seen, boolean advanced, int hurtTime,
                                long jump, String who, java.util.function.Consumer<String> log) {
        if (tick - shieldPrunedAt >= SHIELD_PRUNE_EVERY) {
            shieldPrunedAt = tick;
            shieldObs.values().removeIf(v -> tick - v[4] > SHIELD_FORGET);
        }
        long[] o = shieldObs.computeIfAbsent(id, k -> new long[]{0, 0, -1, -1, 0});
        o[4] = tick;
        long leaksBefore = o[0];
        if (!seen) {
            o[2] = o[3] = -1;
            e.shieldLeaks = (int) o[0];
            return;
        }
        boolean flash = advanced && hurtTime > o[1];
        if (advanced) o[1] = hurtTime;
        boolean sword = o[2] >= 0 && (flash || tick - o[2] > 3 + e.viewDelay);
        if (sword) {
            o[0] = flash ? o[0] + 1 : 0;
            o[2] = -1;
        }
        if (o[3] >= 0 && tick - o[3] >= e.viewDelay + 6) {
            // 举盾计数从斧击那时起一直在涨 = 没被斧打进冷却
            o[0] = e.raising && e.raiseTicks > tick - o[3] ? o[0] + 1 : 0;
            o[3] = -1;
        }
        if (log != null && leaksBefore >= 1 && o[0] == 0)
            log.accept(String.format(java.util.Locale.ROOT, "%s t%d foe=%d leaks %d->0 by=%s jump=%d hurt=%d delay=%d",
                    who, tick, id, leaksBefore, sword ? "sword" : "axe", jump, hurtTime, e.viewDelay));
        boolean front = e.crosshair && e.raising && e.raiseTicks >= Mechanics.SHIELD_DELAY && e.facingDot > 0 && e.dist <= SHIELD_PROBE_REACH;
        boolean axe = mainItem != null && mainItem.endsWith("_axe");
        // e.crosshair 此刻还是上一 tick 宿主填的值 = 挥手那一 tick 准星在它身上（点空不算）
        if (swungNow && front && !axe && tick - axeBefore > 10 && hurtTime == 0 && o[2] < 0) {
            o[2] = tick;
        }
        if (swungNow && front && axe && o[3] < 0) o[3] = tick;
        e.shieldLeaks = (int) o[0];
    }

    /** 上一次 self() 记下的自己的位置与 tick（SelfView.lastMove） */
    private long selfAt = Long.MIN_VALUE;
    private double selfX, selfZ;

    private static long tickOf(ServerPlayer p) {
        return p.level().getServer().getTickCount();
    }

    /** 爆图腾的动画在屏幕上停多久（tick，原版图腾动画 40 tick） */
    static final int POP_VISIBLE = 40;

    /** 防锤扫描半径（格）与每 tick 最多几名 */
    private static final double THREAT_RADIUS = 32;
    private static final int THREAT_MAX = 3;
    /** threats 读帧用的视图延迟：与目标同一个（不另抽），没有目标时按 OBSERVE（零延迟视图为 0） */
    public int threatDelay(Snapshot s, LivingEntity target) {
        return target != null && !s.targets.isEmpty() ? s.targets.get(0).viewDelay : defaultThreatDelay();
    }

    private int defaultThreatDelay() {
        return delay == null ? 0 : OBSERVE;
    }

    /** 地面锤手（S3-2 D5）：水平这么多格内、主手锤、比我高不到 2 格的另放 groundThreats，最多几名 */
    static final double GROUND_RADIUS = 6;
    static final int GROUND_MAX = 3;

    /**
     * 0.8.0 part 7 防锤（design/mace_defence_drift_design.md A1）：当前目标与 THREAT_RADIUS 内敌对玩家里主手是锤、或在滑翔、且比我高 2 格以上的人，
     * 读与目标同一视图延迟的帧（不另抽延迟，不消耗感知随机流），未看见的只从本兵记忆补入。enemy 判定由宿主给
     */
    public void threats(Snapshot s, ServerPlayer p, long tick, LivingEntity target, java.util.function.Predicate<LivingEntity> enemy) {
        threats(s, p, tick, target, enemy, null, 0, null);
    }

    /**
     * ownTeam 非空（S6，snapshot_on_demand.md）：调用方保证 enemy 对 ownTeam 的队员恒为假（宿主的 hostileTo 先判队友），所以这些人在改前也从不收进、
     * 判它们也没有副作用（peek 不登记，敌我判定只读）；改查不含本队的分队索引，收进的集合、次序、截断与录像带登记都与改前相同
     */
    public void threats(Snapshot s, ServerPlayer p, long tick, LivingEntity target, java.util.function.Predicate<LivingEntity> enemy,
                        Object ownTeam, int teamEpoch, java.util.function.Function<LivingEntity, Object> teamOf) {
        var sight = new LosCache.Observations();
        fillThreats(s, scanThreats(p, tick, target, enemy, ownTeam, teamEpoch, teamOf, threatDelay(s, target), sight));
    }

    private static final class Threats {
        final java.util.List<Snapshot.ThreatView> high = new java.util.ArrayList<>(THREAT_MAX);
        final java.util.List<Snapshot.ThreatView> ground = new java.util.ArrayList<>(GROUND_MAX);
    }

    private final Map<Integer, TargetMemory> watched = new java.util.LinkedHashMap<>();
    private TargetMemory.Params memoryParams;

    public void memory(TargetMemory.Params params) {
        memoryParams = params;
        watched.clear();
    }

    /** WIND1218：不在视野里、但这一 tick 从 F5 看得到的人 */
    private java.util.function.IntPredicate fromBehind = id -> false;

    public void fromBehind(java.util.function.IntPredicate seen) {
        fromBehind = seen;
    }

    /** 跳跃 0.42 以上才是被送上去的 */
    private static final double POP_VY = 0.6;
    /** 激流 III 是 3，更快的是瞬移 */
    private static final double POP_MAX = 4;

    private TargetMemory watch(int id) {
        return watched.computeIfAbsent(id, key -> {
            TargetMemory memory = new TargetMemory(memoryParams);
            memory.track(key);
            return memory;
        });
    }

    public void wind(long tick, HitCue.Burst wind) {
        cue(-1, tick, vec(wind.at()));
    }

    public void cue(int id, long tick, Vec3 at) {
        watch(id).heard(tick, at);
    }

    private Threats scanThreats(ServerPlayer p, long tick, LivingEntity target, java.util.function.Predicate<LivingEntity> enemy,
                                Object ownTeam, int teamEpoch, java.util.function.Function<LivingEntity, Object> teamOf,
                                int d, LosCache.Observations sight) {
        Threats threats = new Threats();
        watched.values().removeIf(m -> !m.recent(tick) && !m.remembersMace(tick));
        long tt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        if (target != null) captureThreat(threats, p, target, tick, d, sight);
        tt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("threats:target", tt);
        if (!(p.level() instanceof net.minecraft.server.level.ServerLevel w)) return threats;
        double px = p.getX(), py = p.getY(), pz = p.getZ();
        java.util.function.Function<LivingEntity, WorldTape.Frame> peek = e -> WorldTape.peek(e, tick, tick - d);
        java.util.function.ToIntFunction<WorldTape.Frame> kind = f -> "mace".equals(f.mainClass) ? 1 : threatKind(f, px, py, pz, threats.high.size(), threats.ground.size());
        final boolean pf = io.github.noncontextual.playerecho.brain.core.Prof.profile;
        java.util.function.Consumer<LivingEntity> scan = e -> {
            if (pf) io.github.noncontextual.playerecho.brain.core.Prof.count("threats:seen", 1);
            if (e == p || e == target || threats.high.size() >= THREAT_MAX && threats.ground.size() >= GROUND_MAX) return;
            if (!(watched.containsKey(e.getId()) ? enemy.test(e) : admit(e, peek, kind, enemy))) return;
            if (pf) io.github.noncontextual.playerecho.brain.core.Prof.count("threats:threatCall", 1);
            captureThreat(threats, p, e, tick, d, sight);
        };
        if (!PlayerIndex.querySnapshotThreats(w, px, py, pz, THREAT_RADIUS, tick, ownTeam, teamOf, scan)) {
            if (ownTeam != null) PlayerIndex.queryOthers(w, px, py, pz, THREAT_RADIUS, ownTeam, teamEpoch, teamOf, scan);
            else PlayerIndex.query(w, px, py, pz, THREAT_RADIUS, scan);
        }
        io.github.noncontextual.playerecho.brain.core.Prof.lap("threats:scan", tt);
        return threats;
    }

    /**
     * P3a #1：帧条件先于敌我。peek 只在读帧没有副作用时给帧（WorldTape.peek），帧条件不过的就不判敌我——反正 threat 里会因同一帧条件退出；
     * peek 给不出时照旧先判敌我、再由 threat 读帧（登记 / 续期与改前相同）。收进的集合、顺序与 THREAT_MAX / GROUND_MAX 截断都不变
     */
    static <E> boolean admit(E e, java.util.function.Function<E, WorldTape.Frame> peek, java.util.function.ToIntFunction<WorldTape.Frame> kind,
                             java.util.function.Predicate<? super E> enemy) {
        WorldTape.Frame f = peek.apply(e);
        if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.core.Prof.count(f != null ? "threats:peekHit" : "threats:peekMiss", 1);
        if (f != null && kind.applyAsInt(f) == 0) return false;
        if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.core.Prof.count("threats:enemyTest", 1);
        return enemy.test(e);
    }

    /** 防锤的帧条件：1 = 高 2 格以上、主手锤或在滑翔（threats 未满）；2 = 不高、主手锤、水平 GROUND_RADIUS 内（groundThreats 未满）；0 = 不收 */
    static int threatKind(WorldTape.Frame f, double px, double py, double pz, int threats, int grounds) {
        boolean high = f.y - py >= 2;
        if (high ? !("mace".equals(f.mainClass) || f.gliding) || threats >= THREAT_MAX
                : !"mace".equals(f.mainClass) || io.github.noncontextual.playerecho.brain.core.Hypot.gt(f.x - px, f.z - pz, GROUND_RADIUS) || grounds >= GROUND_MAX) return 0;
        return high ? 1 : 2;
    }

    private static boolean samePosition(WorldTape.Frame a, WorldTape.Frame b) {
        return a.x == b.x && a.y == b.y && a.z == b.z;
    }

    private void captureThreat(Threats threats, ServerPlayer p, LivingEntity target, long tick, int d, LosCache.Observations sight) {
        WorldTape.Track track = WorldTape.touch(target, tick);
        WorldTape.Frame f = track.frame(tick - d);
        int id = target.getId();
        int k = threatKind(f, p.getX(), p.getY(), p.getZ(), threats.high.size(), threats.ground.size());
        if (k == 0 && !watched.containsKey(id) && !"mace".equals(f.mainClass)) return;
        sight.capture(p, target, vision);
        if (!sight.body(id) && !fromBehind.test(id)) return;
        TargetMemory m = memoryParams == null ? null : watch(id);
        if (m != null) {
            if ("mace".equals(f.mainClass)) m.sawMace(tick, f.mainGlint);
            if (k == 0 && m.remembersMace(tick) && !f.onGround && f.y - p.getY() >= 2 && threats.high.size() < THREAT_MAX) k = 1;
            if (k == 0) {
                // Seen putting the weapon away or landing. Cancel the old location.
                m.clearPosition();
                return;
            }
        }
        if (k == 0) return;
        WorldTape.Frame f1 = track.frame(f.tick - 1), f2 = track.frame(f.tick - 2);
        Snapshot.ThreatView v = new Snapshot.ThreatView();
        v.id = id;
        v.frame = f.tick;
        v.pos = new Vec3(f.x, f.y, f.z);
        v.vel = f1.tick == f.tick - 1 ? new Vec3(f.x - f1.x, f.y - f1.y, f.z - f1.z) : Vec3.ZERO;
        v.vel3 = f2.tick == f.tick - 2 ? new Vec3((f.x - f2.x) / 2, (f.y - f2.y) / 2, (f.z - f2.z) / 2) : v.vel;
        // STEP1223
        if (!f.onGround && !f1.onGround && !f2.onGround && f1.tick == f.tick - 1 && f2.tick == f.tick - 2
                && (samePosition(f, f1) || samePosition(f1, f2)) && v.vel3.length() * 2 <= MaceWatch.TELEPORT) v.vel = v.vel3;
        v.eyeHeight = f.eyeHeight;
        v.yaw = f.headYaw;
        v.pitch = f.pitch;
        v.onGround = f.onGround;
        v.gliding = f.gliding;
        // 往下掉，或刚被风弹 / 风爆送上去（WIND1218：等他开始掉再算，剩下的 tick 走不出触及）；悬停不算（AC-MDEF-5）
        if (m != null && v.vel.y() > POP_VY && v.vel.y() < POP_MAX) m.popped(tick);
        v.maceRecent = m != null && m.remembersMace(tick) && !f.onGround && (v.gliding || v.vel.y() < 0 || m.rising(tick));
        v.visible = true;
        v.mainHandClass = f.mainClass;
        v.glint = v.maceRecent ? m.remembersGlint(tick) : f.mainGlint;
        if (m != null) m.saw(tick, v.pos, v.vel, f.onGround ? f.y : p.onGround() ? p.getY() : Double.NEGATIVE_INFINITY);
        (k == 1 ? threats.high : threats.ground).add(v);
    }

    private void fillThreats(Snapshot s, Threats threats) {
        Snapshot.EnemyView target = s.target();
        if (target != null) {
            TargetMemory memory = watched.get(target.id);
            target.knownMace = memory != null && memory.remembersMace(s.tick);
        }
        s.threats.clear();
        s.groundThreats.clear();
        s.threats.addAll(threats.high);
        s.groundThreats.addAll(threats.ground);
        recall(s);
    }

    void recall(Snapshot s) {
        s.searchCues.clear();
        for (TargetMemory m : watched.values()) {
            if (!m.recent(s.tick) || m.seen() && m.fixTick() == s.tick) continue;
            if (s.searchCues.size() >= THREAT_MAX) break;
            Vec3 belief = m.belief(s.tick);
            if (s.self.eye != null) {
                Vec3 at = belief.add(new Vec3(0, 1.62, 0));
                if (m.id() < 0) {
                    double up = Math.max(1.62, Vec3.horizontalDistance(s.self.eye, at) * Math.tan(Math.toRadians(vision.vertical())));
                    at = new Vec3(at.x(), Math.min(Math.max(at.y(), s.self.eye.y() + up), at.y() + TargetMemory.WIND_RISE), at.z());
                }
                if (Notice.onScreen(s.self.eye, s.self.yaw, s.self.pitch, at, vision.horizontal(), vision.vertical())) {
                    m.clearPosition();
                    continue;
                }
            }
            s.searchCues.add(new Snapshot.SearchCue(belief, m.id()));
        }
    }

    /** 相邻两次看到的挥手间隔进指数平均；中间有看不见的 tick 或间隔超过 RHYTHM_MAX_INTERVAL 的不计 */
    private void rhythm(Snapshot.EnemyView e, int id, long tick, boolean newSwing, boolean seen) {
        Rhythm r = rhythms.get(id);
        if (r == null) {
            if (rhythms.size() >= RHYTHM_ENEMIES) rhythms.clear();
            rhythms.put(id, r = new Rhythm());
        }
        if (!seen) r.gap = true;
        if (newSwing) {
            long iv = r.lastSwing == Long.MIN_VALUE ? -1 : tick - r.lastSwing;
            if (!r.gap && iv >= 2 && iv <= RHYTHM_MAX_INTERVAL) {
                if (r.n == 0) {
                    r.ema = iv;
                } else {
                    r.mad += RHYTHM_ALPHA * (Math.abs(iv - r.ema) - r.mad);
                    r.ema += RHYTHM_ALPHA * (iv - r.ema);
                }
                r.n++;
            }
            r.lastSwing = tick;
            r.gap = false;
        }
        e.swingIntervals = r.n;
        e.swingInterval = r.n >= 2 ? r.ema : Float.NaN;
        e.swingSpread = r.mad;
    }

    static int enchantLevel(ItemStack st, net.minecraft.resources.ResourceKey<net.minecraft.world.item.enchantment.Enchantment> key) {
        var ench = st.getEnchantments();
        for (var entry : ench.entrySet()) {
            if (entry.getKey().is(key)) return entry.getIntValue();
        }
        return 0;
    }

    /** MT（perf_mt.md §2.2）：按全部物品预先算好 IDS，之后 id(Item) 只读；结果与懒算相同。brainThreads ≥ 1 时开服第一 tick 调 */
    public static void precomputeIds() {
        for (Item item : BuiltInRegistries.ITEM) ItemFacts.id(item);
    }

    static Vec3 vec(net.minecraft.world.phys.Vec3 v) {
        return new Vec3(v.x, v.y, v.z);
    }

    // ---- MendRepair（pvp_skills_0806 §3）：已穿 4 件护甲的耐久比例与经验修补、经验瓶数量与位置、扔瓶的 USED 统计 ----

    // ---- MendRepair 结束 ----
}
