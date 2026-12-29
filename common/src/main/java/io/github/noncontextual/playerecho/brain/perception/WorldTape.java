package io.github.noncontextual.playerecho.brain.perception;

import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.brain.core.MtGuard;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import io.github.noncontextual.playerecho.brain.core.SpatialGrid;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Fluid;
import io.github.noncontextual.playerecho.brain.core.WebWindow;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * B1a 的世界录像带（docs/SKILLS.md §3.7.1）：被读到的实体从那一刻起每 tick 记一帧（END_SERVER_TICK、兵决策之前，
 * 所以 tick t 的帧 = t 结束时的状态），环形 SIZE 帧；EXPIRE tick 没人读就丢。全服一份，只在服务端线程读写。
 */
public final class WorldTape {
    public static final int SIZE = 32;
    private static final int EXPIRE = 100;

    /** 一帧：看得见的外观（位置、朝向、手持、举盾、挥手、受击、着地、滑翔） */
    public static final class Frame {
        public long tick = Long.MIN_VALUE;
        public double x, y, z, eyeHeight;
        public AABB bounds;
        public float yaw, headYaw, pitch;
        public double lookX, lookY, lookZ;
        /** 在用盾（举盾动画，开始用就看得见）/ 格挡已生效（举盾 5 tick 后） */
        public boolean raising, blocking, carriesGuard;
        public boolean swinging, onGround, gliding, riding, burning, fireProtected;
        public int swingTicks, hurtTime;
        public String mainClass;
        public int breaks;
        public io.github.noncontextual.playerecho.brain.core.Mechanics.Blade blade;
        private WebWindow.Tool webMain, webOff;
        private Fluid held;

        private static WebWindow.Tool tool(ItemStack item) {
            if (item.is(Items.SHEARS)) return WebWindow.Tool.SHEARS;
            if (item.is(Items.WATER_BUCKET)) return WebWindow.Tool.WATER;
            if (item.is(Items.ENDER_PEARL)) return WebWindow.Tool.PEARL;
            if (item.is(Items.CHORUS_FRUIT)) return WebWindow.Tool.FRUIT;
            return WebWindow.Tool.NONE;
        }
        /** 0.8.0 part 7：主手物品有附魔光效（种类看不到）、看得见的护甲值与韧性（由穿着的甲决定，附魔不计）、在吃东西（防锤 / 风格漂移） */
        public boolean mainGlint, eating, drawing, loading, charged;

        public void ranged(Snapshot.EnemyView v, Snapshot.EnemyView previous, long gap, boolean seen) {
            v.chargedCrossbow = seen && charged;
            v.drawTicks = duration(seen && drawing, previous == null ? 0 : previous.drawTicks, gap);
            v.loadTicks = duration(seen && loading, previous == null ? 0 : previous.loadTicks, gap);
        }

        private static int duration(boolean using, int prior, long gap) {
            if (!using) return 0;
            return gap == 0 ? prior : gap == 1 ? prior + 1 : 1;
        }
        public float armor, toughness;
        public int glintPieces;

        public void appearance(Snapshot.EnemyView v) {
            v.mainHandClass = mainClass;
            v.carriesGuard = carriesGuard;
            v.breaks = breaks;
            v.blade = blade;
            v.heldFluid = held;
            v.webMain = webMain;
            v.webOff = webOff;
            v.glint = mainGlint;
            v.eating = eating;
            v.headYaw = headYaw;
            v.pitch = pitch;
            v.onGround = onGround;
            v.gliding = gliding;
            v.riding = riding;
            armorAppearance(v);
        }

        public void armorAppearance(Snapshot.EnemyView v) {
            v.armor = armor;
            v.toughness = toughness;
            v.glintPieces = glintPieces;
        }

        /** 0.8.0 part 8（AC-DRIFT-4 ②）：这名实体最近一次爆图腾的 tick（服务端发实体状态 35，原版客户端播动画与粒子）；没爆过为 Long.MIN_VALUE */
        public long popTick = Long.MIN_VALUE;
        /** Exact recorded part boxes; delayed readers must not borrow today's dragon pose. */
        public java.util.List<io.github.noncontextual.playerecho.brain.core.DragonStrikeView.Part> dragonParts = java.util.List.of();
        public boolean dragonPerched;

        void copy(LivingEntity e, long t) {
            tick = t;
            Vec3 p = e.position();
            x = p.x;
            y = p.y;
            z = p.z;
            eyeHeight = e.getEyeHeight();
            bounds = e.getBoundingBox();
            yaw = e.getYRot();
            headYaw = e.getYHeadRot();
            pitch = e.getXRot();
            Vec3 l = e.getViewVector(1f);
            lookX = l.x;
            lookY = l.y;
            lookZ = l.z;
            raising = e.isUsingItem() && e.getUseItem().has(DataComponents.BLOCKS_ATTACKS);
            blocking = e.isBlocking();
            swinging = e.swinging;
            swingTicks = e.swingTime;
            hurtTime = flashTicks(t, FLASH.get(e));
            burning = e.isOnFire();
            fireProtected = Visibility.particles(e, net.minecraft.world.effect.MobEffects.FIRE_RESISTANCE.value().getColor());
            onGround = e.onGround();
            gliding = e.isFallFlying();
            riding = e.isPassenger();
            ItemStack main = e.getMainHandItem();
            mainClass = ItemCaps.weaponClass(main);
            breaks = ItemCaps.disableTicks(main);
            blade = ItemCaps.blade(main);
            mainGlint = main.hasFoil();
            held = main.is(Items.LAVA_BUCKET) ? Fluid.LAVA : main.is(Items.WATER_BUCKET) ? Fluid.WATER : null;
            webMain = tool(main);
            webOff = tool(e.getOffhandItem());
            carriesGuard = main.has(DataComponents.BLOCKS_ATTACKS) || e.getOffhandItem().has(DataComponents.BLOCKS_ATTACKS);
            drawing = e.isUsingItem() && e.getUseItem().is(Items.BOW);
            loading = e.isUsingItem() && ItemCaps.crossbow(e.getUseItem());
            charged = ItemCaps.crossbow(main) && net.minecraft.world.item.CrossbowItem.isCharged(main);
            eating = e.isUsingItem() && e.getUseItem().has(DataComponents.CONSUMABLE);
            armor = e.getArmorValue();
            readArmor(this, e);
            toughness = (float) e.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR_TOUGHNESS);
            Long pop = POPS.get(e);
            popTick = pop == null ? Long.MIN_VALUE : pop;
            if (e instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon dragon) {
                var parts = new java.util.ArrayList<io.github.noncontextual.playerecho.brain.core.DragonStrikeView.Part>(dragon.getSubEntities().length);
                for (var part : dragon.getSubEntities()) {
                    var b = part.getBoundingBox();
                    parts.add(new io.github.noncontextual.playerecho.brain.core.DragonStrikeView.Part(part.name,b.minX,b.minY,b.minZ,b.maxX,b.maxY,b.maxZ));
                }
                dragonParts = java.util.List.copyOf(parts);
                dragonPerched = io.github.noncontextual.playerecho.brain.mech.BowlProbe.perched(dragon);
            } else {dragonParts=java.util.List.of();dragonPerched=false;}
        }
    }

    /** 0.9.3 F4：身上穿着的钻石 / 下界合金护甲件数（看得见的材质） */
    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    private static void readArmor(Frame frame, LivingEntity t) {
        frame.glintPieces = 0;
        for (var slot : ARMOR) {
            ItemStack st = t.getItemBySlot(slot);
            if (st.hasFoil() && st.is(net.minecraft.tags.ItemTags.ARMOR_ENCHANTABLE)) frame.glintPieces++;
        }
    }

    // LivingEntity.handleDamageEvent starts a ten-tick flash. A shield block sends no damage packet.
    private static final Map<LivingEntity, Long> FLASH = new java.util.WeakHashMap<>();
    private static final int FLASH_TICKS = 10;

    public static void damageEvent(LivingEntity e, long tick) {
        FLASH.put(e, tick);
    }

    static int flashTicks(long tick, Long event) {
        return event == null ? 0 : (int) Math.max(0, FLASH_TICKS - (tick - event));
    }

    /** 最近一次爆图腾的 tick（弱引用：实体没了就丢） */
    private static final Map<LivingEntity, Long> POPS = new java.util.WeakHashMap<>();

    /** 服务端发实体状态 35 时调（ServerWorldMixin）；只在服务端线程 */
    public static void totemPopped(LivingEntity e, long tick) {
        MtGuard.check("WorldTape.totemPopped");
        POPS.put(e, tick);
    }

    static final class Track {
        final Frame[] ring;
        long first, newest = Long.MIN_VALUE, lastRead;

        Track() {
            ring = new Frame[SIZE];
            for (int i = 0; i < SIZE; i++) ring[i] = new Frame();
        }

        Track(Track previous, long tick) {
            ring = previous.ring.clone();
            ring[(int) Math.floorMod(tick, SIZE)] = new Frame();
            first = previous.first;
            newest = previous.newest;
            armedAt = previous.armedAt;
        }

        private long armedAt = Long.MIN_VALUE / 2;

        void record(LivingEntity e, long t) {
            // 只往后记：读旧帧的调用（客户端插值按 tick − 1 读）不能用当前状态覆盖已记下的旧帧
            if (newest != Long.MIN_VALUE && t <= newest) return;
            Frame fr = ring[(int) Math.floorMod(t, SIZE)];
            fr.copy(e, t);
            if (fr.gliding || "mace".equals(fr.mainClass)) armedAt = t;
            if (newest == Long.MIN_VALUE) first = t;
            newest = t;
        }

        /** 单测：同 record，只写位置（拿不到实体） */
        void put(long t, double x, double y, double z) {
            if (newest != Long.MIN_VALUE && t <= newest) return;
            Frame fr = ring[(int) Math.floorMod(t, SIZE)];
            fr.tick = t;
            fr.x = x;
            fr.y = y;
            fr.z = z;
            if (newest == Long.MIN_VALUE) first = t;
            newest = t;
        }

        /** at() 的取帧部分（record 之后）：历史不够给最老的一帧，中间缺帧给最近的旧帧 */
        Frame frame(long frame) {
            long f = Math.max(Math.min(frame, newest), Math.max(first, newest - SIZE + 1));
            // 缺帧往前找最近的旧帧（ATTN1211：原先回退到 newest，延迟视图会混进此刻的信息）
            for (long g = f, lo = Math.max(first, newest - SIZE + 1); g >= lo; g--) {
                Frame fr = ring[(int) Math.floorMod(g, SIZE)];
                if (fr.tick == g) return fr;
            }
            return ring[(int) Math.floorMod(Math.max(first, newest - SIZE + 1), SIZE)];
        }

        /**
         * P4 X1 的记忆：上一次 clientPos 的键与结果。键 = 读的 tick、发包相位（实体年龄 − tick）、追踪间隔、录像带的 newest 与 first——
         * 录像带只往后记（record），帧只在 newest 前移时被覆盖，同一个 Track 的 (newest, first) 定了它全部帧的内容；Track 换了（clear、过期重登记）记忆随旧对象丢掉
         */
        private long memoTick = Long.MIN_VALUE, memoPhase, memoNewest, memoFirst;
        private int memoInterval;
        private Vec3 memoPos;

        boolean memoValid(long tick, long agePhase, int interval) {
            return memoPos != null && memoTick == tick && memoPhase == agePhase && memoInterval == interval && memoNewest == newest && memoFirst == first;
        }

        /** 已登记 / 续期 / 补记过本 tick 帧之后的插值结果（同 clientPos 改前的算法），键相同就给上一次的 */
        Vec3 clientPos(long tick, long agePhase, int interval) {
            if (memoValid(tick, agePhase, interval)) return memoPos;
            Vec3 v = interpolate(tick, agePhase, interval);
            memoTick = tick;
            memoPhase = agePhase;
            memoInterval = interval;
            memoNewest = newest;
            memoFirst = first;
            memoPos = v;
            return v;
        }

        private Vec3 interpolate(long tick, long agePhase, int interval) {
            Frame f0 = frame(tick - LERP_SPAN);
            double x = f0.x, y = f0.y, z = f0.z, tx = x, ty = y, tz = z;
            int step = 0;
            for (long u = tick - LERP_SPAN + 1; u <= tick; u++) {
                long sent = u - 1;
                if (Math.floorMod(sent + agePhase, interval) == 0) {
                    Frame r = frame(sent);
                    if (r.x != tx || r.y != ty || r.z != tz) {
                        tx = r.x;
                        ty = r.y;
                        tz = r.z;
                        step = 3;
                    }
                }
                if (step > 0) {
                    x += (tx - x) / step;
                    y += (ty - y) / step;
                    z += (tz - z) / step;
                    step--;
                }
            }
            return new Vec3(x, y, z);
        }
    }

    private static final Map<LivingEntity, Track> TRACKS = new IdentityHashMap<>();
    private static Batch preparing;

    /** Armed: some frame on the tape holds a mace or glides. The others concern only a soldier already watching them. */
    record ThreatCandidate(SpatialGrid.Entry<LivingEntity> entry, Track track, boolean armed) {}

    /** The players of one world, in column order, sifted when the batch is sealed; brain workers read it after that. */
    static final class ThreatRoster {
        private final long tick;
        private final java.util.List<SpatialGrid.Entry<LivingEntity>> players;
        private java.util.List<ThreatCandidate> candidates = java.util.List.of();

        private ThreatRoster(long tick, java.util.List<SpatialGrid.Entry<LivingEntity>> players) {
            this.tick = tick;
            this.players = new ArrayList<>(players);
            this.players.sort(java.util.Comparator.<SpatialGrid.Entry<LivingEntity>>comparingInt(e -> (int) Math.floor(e.x() / SpatialGrid.CELL))
                    .thenComparingInt(e -> (int) Math.floor(e.z() / SpatialGrid.CELL)));
        }

        java.util.List<ThreatCandidate> candidates() {
            return candidates;
        }

        private void settle(Batch batch) {
            candidates = new ArrayList<>(players.size());
            for (var e : players) {
                Track track = batch.touch(e.ref(), tick);
                candidates.add(new ThreatCandidate(e, track, track.newest - track.armedAt < SIZE));
            }
        }
    }

    /** docs/design/perf_parallel_decide.md ADR M2 */
    public static final class Batch {
        private record Touch(LivingEntity entity, Track track, long tick) {}

        private final Map<LivingEntity, Touch> latest = new IdentityHashMap<>();
        private final ArrayList<ArrayList<Touch>> roster = new ArrayList<>();
        private final Map<ServerLevel, ThreatRoster> threats = new IdentityHashMap<>();
        private ArrayList<Touch> current;

        public void nextSoldier() {
            MtGuard.check("WorldTape.Batch.nextSoldier");
            current = null;
        }

        private Track touch(LivingEntity entity, long tick) {
            Touch pending = latest.get(entity);
            if (pending != null && pending.tick == tick) return pending.track;
            Track track = pending == null ? TRACKS.get(entity) : pending.track;
            if (track == null) track = new Track();
            else if (track.newest >= tick && pending == null && track.lastRead == tick) return track;
            else if (track.newest < tick) track = new Track(track, tick);
            track.record(entity, tick);
            Touch update = new Touch(entity, track, tick);
            latest.put(entity, update);
            if (current == null) {
                current = new ArrayList<>();
                roster.add(current);
            }
            current.add(update);
            return track;
        }

        public void seal() {
            MtGuard.check("WorldTape.Batch.seal");
            if (preparing != this) throw new IllegalStateException("WorldTape batch is not active");
            nextSoldier();
            try {
                threats.values().forEach(r -> r.settle(this));
            } finally {
                preparing = null;
            }
        }

        public void commit() {
            MtGuard.check("WorldTape.Batch.commit");
            if (preparing != null) throw new IllegalStateException("WorldTape batch still preparing");
            for (var soldier : roster) {
                for (var touch : soldier) {
                    touch.track.lastRead = touch.tick;
                    TRACKS.put(touch.entity, touch.track);
                }
            }
            roster.clear();
            latest.clear();
            current = null;
        }
    }

    public static Batch beginBatch() {
        MtGuard.check("WorldTape.beginBatch");
        if (preparing != null) throw new IllegalStateException("WorldTape batch already active");
        return preparing = new Batch();
    }

    /** Null outside a batch */
    static ThreatRoster threatRoster(ServerLevel world, long tick, java.util.List<SpatialGrid.Entry<LivingEntity>> players) {
        MtGuard.check("WorldTape.threatRoster");
        return preparing == null ? null : preparing.threats.computeIfAbsent(world, w -> new ThreatRoster(tick, players));
    }

    /** 最近一次 record 的 tick：END 时是本 tick，下一 tick HEAD 时仍是它（客户端插值读这一帧） */
    private static long lastRecorded = Long.MIN_VALUE;

    private WorldTape() {}

    /** 每服务端 tick 一次，在所有兵决策之前 */
    public static void record(long tick) {
        MtGuard.check("WorldTape.record");
        lastRecorded = tick;
        for (Iterator<Map.Entry<LivingEntity, Track>> it = TRACKS.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<LivingEntity, Track> en = it.next();
            LivingEntity e = en.getKey();
            if (e.isRemoved() || tick - en.getValue().lastRead > EXPIRE) {
                it.remove();
                continue;
            }
            en.getValue().record(e, tick);
        }
    }

    /**
     * e 在 frame 那一 tick 的帧（frame ≤ tick）。第一次读到的实体当场登记并记下当前帧；历史不够时给最老的一帧，
     * 中间缺帧（实体换了维度又回来等）也一样给最近的旧帧。
     */
    public static Frame at(LivingEntity e, long tick, long frame) {
        MtGuard.check("WorldTape.at");
        return touch(e, tick).frame(frame);
    }

    static Track touch(LivingEntity e, long tick) {
        MtGuard.check("WorldTape.touch");
        if (preparing != null) return preparing.touch(e, tick);
        Track tr = TRACKS.computeIfAbsent(e, k -> new Track());
        tr.lastRead = tick;
        tr.record(e, tick);
        return tr;
    }

    /**
     * 不登记、不续期地看一眼（P3a #1）：只在 at(e, tick, frame) 此刻不会有任何副作用时给帧——已登记、本 tick 的帧已记下（record 是空操作）、
     * 本 tick 已有人读过（lastRead 已是 tick）；这时返回的正是 at 会返回的那一帧。其余情况返回 null，调用方照旧走 at
     */
    /** S4（snapshot_on_demand.md）：此刻 at(e, tick, ·) / clientPos(e, tick) 对录像带没有任何副作用（同 peek 给帧的条件） */
    public static boolean quiet(LivingEntity e, long tick) {
        MtGuard.check("WorldTape.quiet");
        if (preparing != null) {
            var pending = preparing.latest.get(e);
            if (pending != null) return pending.tick == tick && pending.track.newest >= tick;
        }
        Track tr = TRACKS.get(e);
        return tr != null && tr.lastRead == tick && tr.newest >= tick;
    }

    public static Frame peek(LivingEntity e, long tick, long frame) {
        MtGuard.check("WorldTape.peek");
        if (preparing != null) {
            var pending = preparing.latest.get(e);
            if (pending != null) return pending.tick == tick && pending.track.newest >= tick ? pending.track.frame(frame) : null;
        }
        Track tr = TRACKS.get(e);
        if (tr == null || tr.lastRead != tick || tr.newest < tick) return null;
        return tr.frame(frame);
    }

    /** 客户端插值模拟回溯的 tick 数：3 步插值、追踪间隔 ≤ 3 时 8 tick 前的状态影响已小于 1% */
    private static final int LERP_SPAN = 8;

    /**
     * 别的客户端此刻画出来的 e 的位置（B1a，docs/SKILLS.md §3.7.2 客户端插值）：照 1.21.11 PositionInterpolator（javap 核对）——
     * 服务端每 trackTickInterval tick 发一次位置，客户端下一 tick 收到，收到时 step = 3，之后每个客户端 tick
     * pos += (目标 − pos) / step、step−−。tick = 最近一帧（兵在下一 tick HEAD 出手时看到的就是这一 tick 末的插值结果）。
     */
    public static final class Interpolation {
        private final Track track;
        private final long tick, agePhase;
        private final int interval;

        private Interpolation(Track track, LivingEntity entity, long tick) {
            this.track = track;
            this.tick = tick;
            agePhase = entity.tickCount - tick;
            interval = Math.max(1, entity.getType().updateInterval());
        }

        public Vec3 compute() {
            return track.memoValid(tick, agePhase, interval) ? track.memoPos : track.interpolate(tick, agePhase, interval);
        }

        public boolean valid(LivingEntity entity) {
            MtGuard.check("WorldTape.Interpolation.valid");
            return latest() == tick && entity.tickCount - tick == agePhase && TRACKS.get(entity) == track
                    && track.lastRead == tick && track.newest >= tick;
        }
    }

    public static Interpolation prepareInterpolation(LivingEntity entity) {
        MtGuard.check("WorldTape.prepareInterpolation");
        long tick = latest();
        if (tick == Long.MIN_VALUE || !quiet(entity, tick)) return null;
        var pending = preparing == null ? null : preparing.latest.get(entity);
        return new Interpolation(pending == null ? TRACKS.get(entity) : pending.track, entity, tick);
    }

    public static Vec3 clientPos(LivingEntity e, long tick) {
        MtGuard.check("WorldTape.clientPos");
        int interval = Math.max(1, e.getType().updateInterval());
        // 发包相位：EntityTrackerEntry.trackingTick 从开始追踪起每 tick +1，近似为实体年龄（拿不到追踪器本身）
        long agePhase = e.tickCount - tick;
        Track tr = touch(e, tick);
        return preparing == null ? tr.clientPos(tick, agePhase, interval) : tr.interpolate(tick, agePhase, interval);
    }

    /** 客户端插值当前该读的帧：END（本 tick 已记）与下一 tick HEAD 都是最近记下的那一 tick */
    public static long latest() {
        return lastRecorded;
    }

    /** 服务器停止 */
    public static void clear() {
        MtGuard.check("WorldTape.clear");
        TRACKS.clear();
        FLASH.clear();
        POPS.clear();
    }
}
