package io.github.noncontextual.playerecho.weapons;

import io.github.noncontextual.playerecho.world.EntityLookup;
import io.github.noncontextual.playerecho.world.TargetKind;
import io.github.noncontextual.playerecho.platform.CommandResult;
import io.github.noncontextual.playerecho.world.SkyDrop;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.platform.Hooks;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.hurtingprojectile.WitherSkull;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 凋灵炮：支持单波与连续多波模板（WitherCannonPattern.Template / Salvo），玩家面板、命令行与 Boss 自动化共用。
 */
public final class WitherCannon {
    private WitherCannon() {}

    static final String TAG = "playerecho.cannon";
    /** 投送高度基准：轨道炮同一个常量 */
    public static final int DROP_HEIGHT = SkyDrop.HEIGHT;
    static final double CROSSHAIR_RANGE = 256;

    /** 一次齐射（测试与日志读）：生成数、出发高度、中心、落点 */
    public static final class Volley {
        public final UUID leader;
        public final ServerLevel world;
        public final WitherCannonPattern.Pattern pattern;
        public final Vec3 centre;
        public double baseY;
        private int remaining;
        public final int fired;
        public int spawned, expired;
        public final List<Vec3> spawns = new ArrayList<>(), impacts = new ArrayList<>();

        Volley(UUID leader, ServerLevel world, WitherCannonPattern.Pattern pattern, Vec3 centre, double baseY, int fired) {
            this.leader = leader;
            this.world = world;
            this.pattern = pattern;
            this.centre = centre;
            this.baseY = baseY;
            this.fired = fired;
            remaining = fired;
        }

        public boolean done() {
            return remaining == 0 && impacts.size() + expired >= spawned;
        }
    }

    private record Flight(Volley volley, int born) {}

    /** 多波连发调度任务（第 2..N 波按 delayTicks 依次发射） */
    private static final class Salvo {
        final UUID owner;
        final String faction;
        final int postCooldownTicks;
        final ServerLevel initialWorld;
        final BlockPos initialCentre;
        final WitherCannonPattern.Tracking tracking;
        final TargetKind kind;
        final UUID targetPlayer, targetEntity;
        final List<WitherCannonPattern.Wave> waves;
        Volley current;
        int nextIndex;
        int fireAtTick;

        Salvo(UUID owner, String faction, int postCooldownTicks, ServerLevel world, BlockPos centre, WitherCannonPattern.Tracking tracking,
              TargetKind kind, UUID targetPlayer, UUID targetEntity, List<WitherCannonPattern.Wave> waves, int nextIndex, int fireAtTick) {
            this.owner = owner;
            this.faction = faction;
            this.postCooldownTicks = postCooldownTicks;
            this.initialWorld = world;
            this.initialCentre = centre;
            this.tracking = tracking;
            this.kind = kind;
            this.targetPlayer = targetPlayer;
            this.targetEntity = targetEntity;
            this.waves = waves;
            this.nextIndex = nextIndex;
            this.fireAtTick = fireAtTick;
        }
    }

    private static final Map<UUID, Flight> FLIGHTS = new HashMap<>();
    private static final int PER_TICK = 256, MAX_IN_FLIGHT = 4096;
    private static int budgetTick = Integer.MIN_VALUE, available;

    private static int budget(int now) {
        if (budgetTick != now) {
            budgetTick = now;
            available = PER_TICK;
        }
        return Math.min(available, MAX_IN_FLIGHT - FLIGHTS.size());
    }

    private static final List<Salvo> SALVOS = new ArrayList<>();
    /** 同阵营/队伍共享凋零炮冷却（Spoke 与 _________ 等同队角色不重叠齐射） */
    private static final Map<String, Integer> FACTION_COOLDOWN_UNTIL = new HashMap<>();
    public static Volley last;

    public static void register() {
        Hooks.TICK_END.register(WitherCannon::tick);
    }

    public static void clear() {
        FLIGHTS.clear();
        budgetTick = Integer.MIN_VALUE;
        SALVOS.clear();
        FACTION_COOLDOWN_UNTIL.clear();
        last = null;
    }

    public static boolean factionCooling(String faction, int now) {
        if (faction == null) return false;
        if (now < FACTION_COOLDOWN_UNTIL.getOrDefault(faction, Integer.MIN_VALUE)) return true;
        for (Salvo s : SALVOS) if (faction.equals(s.faction)) return true;
        return false;
    }

    public static void markFactionCooldown(String faction, int untilTick) {
        if (faction == null) return;
        FACTION_COOLDOWN_UNTIL.merge(faction, untilTick, Math::max);
    }

    /** 该发射者当前是否有尚未放完的连发波次 */
    public static boolean salvoActive(UUID owner) {
        if (owner == null) return false;
        for (Salvo s : SALVOS) if (owner.equals(s.owner)) return true;
        return false;
    }

    /** 中止该发射者挂起的全部剩余波次，返回取消的连发任务数 */
    public static int cancelSalvos(UUID owner) {
        if (owner == null) return 0;
        int removed = 0;
        for (Iterator<Salvo> it = SALVOS.iterator(); it.hasNext(); ) {
            Salvo s = it.next();
            if (owner.equals(s.owner)) {
                if (s.current != null) s.current.remaining = 0;
                it.remove();
                removed++;
            }
        }
        return removed;
    }

    /** WCSTOP1213：发射者名下还在进行的打击（挂起的连发组、在飞弹头） */
    public record Running(int salvos, int skulls) {
        public boolean any() {
            return salvos > 0 || skulls > 0;
        }
    }

    public static Running running(UUID owner) {
        if (owner == null) return new Running(0, 0);
        int salvos = 0, skulls = 0;
        for (Salvo s : SALVOS) if (owner.equals(s.owner)) salvos++;
        for (Flight f : FLIGHTS.values()) if (owner.equals(f.volley().leader)) skulls++;
        return new Running(salvos, skulls);
    }

    /** WCSTOP1213：中止该发射者的剩余波次并清掉他在飞的弹头；返回停掉的量 */
    public static Running stop(UUID owner) {
        if (owner == null) return new Running(0, 0);
        int salvos = cancelSalvos(owner), skulls = 0;
        for (Iterator<Map.Entry<UUID, Flight>> it = FLIGHTS.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            Volley v = e.getValue().volley();
            if (!owner.equals(v.leader)) continue;
            Entity skull = v.world.getEntity(e.getKey());
            if (skull != null && !skull.isRemoved()) {
                skull.discard();
                skulls++;
            }
            v.expired++;
            it.remove();
        }
        return new Running(salvos, skulls);
    }

    /** 开火；返回给首领看的回执，成功以「凋零轨道炮：」开头 */
    public static CommandResult fire(ServerPlayer leader, WitherCannonPattern.Settings s) {
        MinecraftServer server = leader.level().getServer();
        if (salvoActive(leader.getUUID())) return CommandResult.no("凋零轨道炮（连发中）");
        s.clamp();
        ServerLevel world = leader.level();
        BlockPos centre;
        String name;
        switch (s.kind) {
            case PLAYER -> {
                ServerPlayer t = s.targetPlayer == null ? null : server.getPlayerList().getPlayer(s.targetPlayer);
                if (t == null) return CommandResult.no("目标玩家不在线，换个中心");
                world = t.level();
                centre = t.blockPosition();
                name = t.getName().getString();
            }
            case ENTITY -> {
                Entity t = EntityLookup.find(server, s.targetEntity);
                if (!(t instanceof LivingEntity le) || !le.isAlive()) return CommandResult.no("锁定的实体不在了，换个中心");
                world = (ServerLevel) t.level();
                centre = t.blockPosition();
                name = t.getName().getString();
            }
            case CROSSHAIR -> {
                HitResult hit = leader.pick(CROSSHAIR_RANGE, 0f, false);
                if (!(hit instanceof BlockHitResult bhr) || hit.getType() != HitResult.Type.BLOCK) return CommandResult.no("准星 256 格内没有方块");
                centre = bhr.getBlockPos().relative(bhr.getDirection());
                name = centre.toShortString();
            }
            default -> {
                centre = leader.blockPosition();
                name = leader.getName().getString() + " 的位置";
            }
        }
        List<WitherCannonPattern.Wave> waves = s.waves();
        Volley first = fireWaves(world, leader, centre, s.tracking, s.kind, s.targetPlayer, s.targetEntity, waves, null, 0);
        ModLog.LOG.info("[cannon] {} fired {} ({} wave(s)) x{} at {} {} (base y {}, spawned {})",
                leader.getName().getString(), waves.getFirst().pattern().id, waves.size(), first.fired,
                world.dimension().identifier(), centre.toShortString(), first.baseY, first.spawned);
        if (waves.size() == 1) {
            return CommandResult.ok("凋零轨道炮：" + waves.getFirst().pattern().label + " " + first.fired + " 发 → " + name);
        }
        return CommandResult.ok("凋零轨道炮：" + waves.size() + " 波连发已启动（首波 " + first.fired + " 发） → " + name);
    }

    /** 发射模板（供 Boss 自动化与统一入口调用）：立即发第 1 波，剩余波次入 Salvo 队列；全部释放完毕后才开始算全军共享 CD */
    public static Volley launchTemplate(ServerLevel world, ServerPlayer owner, BlockPos centre,
                                        WitherCannonPattern.Template tpl, UUID trackPlayer) {
        return launchTemplate(world, owner, centre, tpl, trackPlayer, null, 0);
    }

    public static Volley launchTemplate(ServerLevel world, ServerPlayer owner, BlockPos centre,
                                        WitherCannonPattern.Template tpl, UUID trackPlayer, String faction, int postCooldownTicks) {
        TargetKind kind = trackPlayer != null ? TargetKind.PLAYER : TargetKind.CROSSHAIR;
        return fireWaves(world, owner, centre, tpl.tracking(), kind, trackPlayer, null, tpl.waves(), faction, postCooldownTicks);
    }

    private static Volley fireWaves(ServerLevel world, ServerPlayer owner, BlockPos centre,
                                    WitherCannonPattern.Tracking tracking, TargetKind kind,
                                    UUID targetPlayer, UUID targetEntity, List<WitherCannonPattern.Wave> waves,
                                    String faction, int postCooldownTicks) {
        int now = world.getServer().getTickCount();
        var s = new Salvo(owner.getUUID(), faction, postCooldownTicks, world, centre, tracking, kind, targetPlayer, targetEntity,
                List.copyOf(waves), 0, now);
        Volley first = s.current = begin(world, owner, centre, waves.getFirst());
        if (!advance(s, world, owner, centre, now)) SALVOS.add(s);
        return first;
    }

    private static Volley begin(ServerLevel world, ServerPlayer owner, BlockPos centre, WitherCannonPattern.Wave wave) {
        return new Volley(owner.getUUID(), world, wave.pattern(), Vec3.atBottomCenterOf(centre), Double.NaN, wave.count());
    }

    private static boolean advance(Salvo s, ServerLevel world, ServerPlayer owner, BlockPos centre, int now) {
        boolean resumed = s.current != null && s.current.remaining < s.current.fired;
        while (s.nextIndex < s.waves.size() && now >= s.fireAtTick && budget(now) > 0) {
            var wave = s.waves.get(s.nextIndex);
            if (s.current == null) s.current = begin(world, owner, centre, wave);
            Volley v = s.current;
            int count = Math.min(v.remaining, budget(now));
            available -= count;
            v.remaining -= count;
            batch(v, owner, new WitherCannonPattern.Wave(wave.pattern(), count, wave.heightOffset(), wave.diameter(), 0));
            if (v.remaining > 0) return false;
            s.current = null;
            if (++s.nextIndex == s.waves.size()) {
                if (s.faction != null && s.postCooldownTicks > 0) markFactionCooldown(s.faction, now + s.postCooldownTicks);
                return true;
            }
            s.fireAtTick = now + s.waves.get(s.nextIndex).delayTicks();
            if (resumed && s.tracking == WitherCannonPattern.Tracking.RETRACK) break;
        }
        return false;
    }

    public static Volley launch(ServerLevel world, ServerPlayer owner, BlockPos centre, WitherCannonPattern.Pattern pattern, int count) {
        return launch(world, owner, centre, WitherCannonPattern.Wave.of(pattern, count));
    }

    public static Volley launch(ServerLevel world, ServerPlayer owner, BlockPos centre, WitherCannonPattern.Wave wave) {
        return fireWaves(world, owner, centre, WitherCannonPattern.Tracking.LOCK_FIRST, TargetKind.SELF, null, null, List.of(wave), null, 0);
    }

    private static void batch(Volley v, ServerPlayer owner, WitherCannonPattern.Wave wave) {
        var world = v.world;
        var centre = BlockPos.containing(v.centre);
        List<WitherCannonPattern.Shot> shots = WitherCannonPattern.scattered(wave, java.util.concurrent.ThreadLocalRandom.current());
        double cx = centre.getX() + 0.5, cz = centre.getZ() + 0.5;
        double base = baseHeight(world, centre, shots, wave.heightOffset());
        boolean first = Double.isNaN(v.baseY);
        if (first) v.baseY = base;
        double speed = WitherCannonPattern.SPEED, accel = WitherCannonPattern.accelerationFor(speed, WitherCannonPattern.DRAG_CHARGED);
        int born = world.getServer().getTickCount();
        for (WitherCannonPattern.Shot shot : shots) {
            Vec3 vel = new Vec3(shot.dx(), shot.dy(), shot.dz()).scale(speed);
            WitherSkull skull = new WitherSkull(world, owner, vel);
            skull.setDangerous(true);
            Vec3 at = new Vec3(cx + shot.x(), base + shot.y(), cz + shot.z());
            skull.snapTo(at.x, at.y, at.z, 0, 0);
            skull.setDeltaMovement(vel);
            skull.accelerationPower = accel;
            skull.addTag(TAG);
            if (!world.addFreshEntity(skull)) continue;
            v.spawned++;
            v.spawns.add(at);
            FLIGHTS.put(skull.getUUID(), new Flight(v, born));
        }
        if (first) world.playSound(null, cx, base, cz, SoundEvents.WITHER_SHOOT, SoundSource.HOSTILE, 4f, 0.6f);
        last = v;
    }

    static double baseHeight(ServerLevel world, BlockPos centre, List<WitherCannonPattern.Shot> shots) {
        return baseHeight(world, centre, shots, 0);
    }

    /**
     * 投送高度：以零偏移时的有效避障发射面为下限，加上 heightOffset（只升不降，保证调高高度后实际发射面严格单调不降）。
     */
    static double baseHeight(ServerLevel world, BlockPos centre, List<WitherCannonPattern.Shot> shots, int heightOffset) {
        int off = Math.max(0, heightOffset);
        double zeroBase = baseHeightAt(world, centre, shots, centre.getY() + DROP_HEIGHT);
        if (off == 0) return zeroBase;
        return baseHeightAt(world, centre, shots, zeroBase + off);
    }

    private static double baseHeightAt(ServerLevel world, BlockPos centre, List<WitherCannonPattern.Shot> shots, double base) {
        double cx = centre.getX() + 0.5, cz = centre.getZ() + 0.5;
        int lift = Integer.MIN_VALUE;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (WitherCannonPattern.Shot shot : shots) {
            p.set(cx + shot.x(), base + shot.y(), cz + shot.z());
            if (!world.hasChunkAt(p) || world.getBlockState(p).isAir()) continue;
            lift = Math.max(lift, world.getHeight(Heightmap.Types.MOTION_BLOCKING, p.getX(), p.getZ()) + 2);
        }
        return lift == Integer.MIN_VALUE ? base : Math.max(base, lift);
    }

    public static boolean isWarhead(Entity e) {
        return e != null && e.getTags().contains(TAG);
    }

    /** WitherSkullEntityMixin：头颅命中、原版爆炸之前。记落点；「不破坏方块」的换成 NONE */
    static Level.ExplosionInteraction impact(WitherSkull skull, Level.ExplosionInteraction vanilla) {
        if (!isWarhead(skull)) return vanilla;
        Flight f = FLIGHTS.remove(skull.getUUID());
        if (f != null) f.volley().impacts.add(skull.position());
        return ExplosionRules.cannonType(vanilla);
    }

    private static void tick(MinecraftServer server) {
        int now = server.getTickCount();
        if (!SALVOS.isEmpty()) tickSalvos(server, now);
        if (now % 20 != 0 || FLIGHTS.isEmpty()) return;
        for (Iterator<Map.Entry<UUID, Flight>> it = FLIGHTS.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            Flight f = e.getValue();
            Entity skull = f.volley().world.getEntity(e.getKey());
            if (skull != null && !skull.isRemoved() && now - f.born() <= WitherCannonPattern.MAX_FLIGHT_TICKS) continue;
            if (skull != null) skull.discard();
            f.volley().expired++;
            it.remove();
        }
    }

    private static void tickSalvos(MinecraftServer server, int now) {
        for (Iterator<Salvo> it = SALVOS.iterator(); it.hasNext(); ) {
            Salvo s = it.next();
            ServerPlayer owner = server.getPlayerList().getPlayer(s.owner);
            if (owner == null || !owner.isAlive()) {
                if (s.current != null) s.current.remaining = 0;
                it.remove();
                continue;
            }
            if (now < s.fireAtTick || budget(now) <= 0) continue;
            ServerLevel world = s.initialWorld;
            BlockPos centre = s.initialCentre;
            if (s.current == null && s.tracking == WitherCannonPattern.Tracking.RETRACK) {
                if (s.kind == TargetKind.PLAYER) {
                    ServerPlayer t = s.targetPlayer == null ? null : server.getPlayerList().getPlayer(s.targetPlayer);
                    if (t == null || !t.isAlive()) { it.remove(); continue; }
                    world = t.level();
                    centre = t.blockPosition();
                } else if (s.kind == TargetKind.ENTITY) {
                    Entity t = EntityLookup.find(server, s.targetEntity);
                    if (!(t instanceof LivingEntity le) || !le.isAlive()) { it.remove(); continue; }
                    world = (ServerLevel) t.level();
                    centre = t.blockPosition();
                } else if (s.kind == TargetKind.SELF) {
                    world = owner.level();
                    centre = owner.blockPosition();
                } else if (s.kind == TargetKind.CROSSHAIR) {
                    HitResult hit = owner.pick(CROSSHAIR_RANGE, 0f, false);
                    if (hit instanceof BlockHitResult bhr && hit.getType() == HitResult.Type.BLOCK) {
                        world = owner.level();
                        centre = bhr.getBlockPos().relative(bhr.getDirection());
                    }
                }
            }
            if (advance(s, world, owner, centre, now)) it.remove();
        }
        if (SALVOS.size() > 1) java.util.Collections.rotate(SALVOS, -1);
    }

    public static String targetLabel(MinecraftServer server, WitherCannonPattern.Settings s) {
        return s.kind.label(server, s.targetPlayer, s.targetName, s.targetEntity);
    }
}
