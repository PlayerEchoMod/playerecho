package io.github.noncontextual.playerecho.platform;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;

import java.util.Arrays;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * 本模组的事件分发器（neoforge_port_p3_multiloader §3.1）：模块只向这里登记，顺序 = 登记顺序（同一 Phase 内），Phase 按 FIRST → DEFAULT → LAST。
 * 平台层（或 common mixin）每个事件每个 Phase 挂一个监听器、调 {@link Hook#forEach}。签名照 Fabric 对应事件
 */
public final class Hooks {
    private Hooks() {}

    public enum Phase { FIRST, DEFAULT, LAST }

    /** 整 tick 画像的回调计时（TickProfEvents 装上；kind = 标签前缀 start / end） */
    public interface Timing {
        boolean on();

        void done(int id, String kind, long t0);
    }

    public static volatile Timing timing;

    public interface Observation {
        default void push(Entity entity, Entity other) {}
        default void impulse(Entity entity, double magnitude) {}
        default void pearl(ServerPlayer player) {}
        default void knockback(LivingEntity entity, double strength, double x, double z) {}
        default void attack(ServerPlayer player, Entity target) {}
        default void damageBegin(LivingEntity entity, DamageSource source, float amount) {}
        default void armor(LivingEntity entity, float amount) {}
        default void modified(LivingEntity entity, float amount) {}
        default void health(LivingEntity entity, float next) {}
        default void damageEnd(LivingEntity entity) {}
        default long playerHeadStart(ServerPlayer player) { return 0; }
        default void playerHeadEnd(ServerPlayer player, long start) {}
        default long playerTailStart() { return 0; }
        default void playerTailEnd(ServerPlayer player, long start) {}
        default void trackerNoRemove() {}
        default void trackerBroken() {}
        default void trackerFiltered(int count) {}
    }

    public static Observation observation = new Observation() {};
    /** 发给玩家的每个包出去之前过一遍（mixin/EnglishTextMixin），启动时装一次 */
    public static volatile java.util.function.BiFunction<ServerPlayer, net.minecraft.network.protocol.Packet<?>, net.minecraft.network.protocol.Packet<?>> outgoing = (p, packet) -> packet;

    public static final class Hook<T> {
        /** 画像标签前缀；null = 不计时 */
        public final String kind;
        @SuppressWarnings("unchecked")
        private volatile Entry<T>[][] phases = new Entry[][]{new Entry[0], new Entry[0], new Entry[0]};

        Hook(String kind) {
            this.kind = kind;
        }

        public void register(T l) {
            register(Phase.DEFAULT, l);
        }

        public synchronized void register(Phase p, T l) {
            Entry<T>[][] next = phases.clone();
            Entry<T>[] cur = next[p.ordinal()];
            next[p.ordinal()] = Arrays.copyOf(cur, cur.length + 1);
            next[p.ordinal()][cur.length] = new Entry<>(l);
            phases = next;
        }

        /** 这个 Phase 当前的监听器（登记顺序）；计时 id 由 TickProfEvents 写 */
        public List<Entry<T>> entries(Phase p) {
            return List.of(phases[p.ordinal()]);
        }

        public void forEach(Phase p, Consumer<T> call) {
            Timing t = timing;
            for (Entry<T> e : phases[p.ordinal()]) {
                if (e.id < 0 || t == null || !t.on()) {
                    call.accept(e.listener);
                    continue;
                }
                long t0 = System.nanoTime();
                try {
                    call.accept(e.listener);
                } finally {
                    t.done(e.id, kind, t0);
                }
            }
        }

        /** 三个 Phase 依次（common mixin 用） */
        public void forEach(Consumer<T> call) {
            for (Phase p : Phase.values()) forEach(p, call);
        }

        /** 依次调用，第一个不等于 pass 的结果生效（Fabric 交互事件的语义） */
        public <R> R first(Phase p, Function<T, R> call, R pass) {
            for (Entry<T> e : phases[p.ordinal()]) {
                R r = call.apply(e.listener);
                if (r != pass) return r;
            }
            return pass;
        }

        public <R> R first(Function<T, R> call, R pass) {
            for (Phase p : Phase.values()) {
                R r = first(p, call, pass);
                if (r != pass) return r;
            }
            return pass;
        }

        /** 依次调用，有一个 false 即停并返回 false（Fabric ALLOW_* 的语义） */
        public boolean all(Phase p, Predicate<T> call) {
            for (Entry<T> e : phases[p.ordinal()]) if (!call.test(e.listener)) return false;
            return true;
        }

        public boolean all(Predicate<T> call) {
            for (Phase p : Phase.values()) if (!all(p, call)) return false;
            return true;
        }
    }

    public static final class Entry<T> {
        public final T listener;
        public int id = -1;

        Entry(T listener) {
            this.listener = listener;
        }
    }

    public interface SaveListener {
        void afterSave(MinecraftServer server, boolean flush, boolean force);
    }

    public interface AllowDamage {
        boolean allowDamage(LivingEntity entity, DamageSource source, float amount);
    }

    public interface AllowDeath {
        boolean allowDeath(LivingEntity entity, DamageSource source, float amount);
    }

    public interface AfterDamage {
        void afterDamage(LivingEntity entity, DamageSource source, float baseDamageTaken, float damageTaken, boolean blocked);
    }

    public interface UseItem {
        InteractionResult interact(Player player, Level world, InteractionHand hand);
    }

    public interface UseBlock {
        InteractionResult interact(Player player, Level world, InteractionHand hand, BlockHitResult hit);
    }

    public interface UseEntity {
        InteractionResult interact(Player player, Level world, InteractionHand hand, Entity entity, EntityHitResult hit);
    }

    public interface AttackEntity {
        InteractionResult interact(Player player, Level world, InteractionHand hand, Entity entity, EntityHitResult hit);
    }

    public interface AttackBlock {
        InteractionResult interact(Player player, Level world, InteractionHand hand, BlockPos pos, Direction direction);
    }

    public interface CommandSetup {
        void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext context, Commands.CommandSelection selection);
    }

    public static final Hook<Consumer<MinecraftServer>> TICK_START = new Hook<>("start"), TICK_END = new Hook<>("end"),
            STARTED = new Hook<>(null), STOPPING = new Hook<>(null), STOPPED = new Hook<>(null), DATAPACK_RELOADED = new Hook<>(null);
    public static final Hook<SaveListener> AFTER_SAVE = new Hook<>(null);
    public static final Hook<BiConsumer<ServerLevel, LevelChunk>> CHUNK_LOAD = new Hook<>(null), CHUNK_UNLOAD = new Hook<>(null),
            CHUNK_GENERATE = new Hook<>(null);
    public static final Hook<BiConsumer<BlockEntity, ServerLevel>> BE_LOAD = new Hook<>(null), BE_UNLOAD = new Hook<>(null);
    public static final Hook<BiConsumer<Entity, ServerLevel>> ENTITY_LOAD = new Hook<>(null), ENTITY_UNLOAD = new Hook<>(null);
    public static final Hook<AllowDamage> ALLOW_DAMAGE = new Hook<>(null);
    public static final Hook<AllowDeath> ALLOW_DEATH = new Hook<>(null);
    public static final Hook<AfterDamage> AFTER_DAMAGE = new Hook<>(null);
    public static final Hook<BiConsumer<LivingEntity, DamageSource>> AFTER_DEATH = new Hook<>(null);
    public static final Hook<Consumer<ServerPlayer>> JOIN = new Hook<>(null), LEAVE = new Hook<>(null);
    public static final Hook<Consumer<ServerPlayer>> AIR_SWING = new Hook<>(null), RIGHT_CLICK = new Hook<>(null);
    public static final Hook<UseItem> USE_ITEM = new Hook<>(null);
    public static final Hook<UseBlock> USE_BLOCK = new Hook<>(null);
    public static final Hook<UseEntity> USE_ENTITY = new Hook<>(null);
    public static final Hook<AttackEntity> ATTACK_ENTITY = new Hook<>(null);
    public static final Hook<AttackBlock> ATTACK_BLOCK = new Hook<>(null);
    public static final Hook<CommandSetup> COMMANDS = new Hook<>(null);
}
