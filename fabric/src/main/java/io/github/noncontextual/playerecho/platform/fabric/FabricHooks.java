package io.github.noncontextual.playerecho.platform.fabric;

import io.github.noncontextual.playerecho.kits.ShulkerDrops;
import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.platform.Hooks.Phase;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.loot.v3.LootTableEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionResult;

import java.util.function.Function;

/**
 * 把 Fabric 事件喂进 Hooks（neoforge_port_p3_multiloader §3.1）：每个事件每个 Phase 挂一个监听器，在 PlayerEcho.init 之前装，
 * 所以本 mod 在 Fabric 事件里的位置与改前第一个监听器相同。FIRST / LAST 的 Fabric phase id 沿用改前的 perf_first / perf_last / pearl_recovery。
 * NeoForge 没有同位置事件的（AFTER_SAVE、方块实体 / 实体加载卸载、四个伤害事件）由 common mixin（mixin/Hook*Mixin）喂，这里不桥（§3.2）
 */
public final class FabricHooks {
    private FabricHooks() {}

    private static final Identifier FIRST = id("first"), LAST = id("last");

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(FabricPlatform.MOD_ID, path);
    }

    public static void install() {
        bridge(ServerTickEvents.START_SERVER_TICK, id("perf_first"), LAST, p -> s -> Hooks.TICK_START.forEach(p, l -> l.accept(s)));
        bridge(ServerTickEvents.END_SERVER_TICK, FIRST, id("perf_last"), p -> s -> Hooks.TICK_END.forEach(p, l -> l.accept(s)));
        bridge(ServerLifecycleEvents.SERVER_STARTED, FIRST, id("pearl_recovery"), p -> s -> Hooks.STARTED.forEach(p, l -> l.accept(s)));
        bridge(ServerLifecycleEvents.SERVER_STOPPING, FIRST, LAST, p -> s -> Hooks.STOPPING.forEach(p, l -> l.accept(s)));
        bridge(ServerLifecycleEvents.SERVER_STOPPED, FIRST, LAST, p -> s -> Hooks.STOPPED.forEach(p, l -> l.accept(s)));
        bridge(ServerLifecycleEvents.END_DATA_PACK_RELOAD, FIRST, LAST, p -> (s, r, ok) -> { if (ok) Hooks.DATAPACK_RELOADED.forEach(p, l -> l.accept(s)); });
        bridge(ServerChunkEvents.CHUNK_LOAD, FIRST, LAST, p -> (w, c) -> Hooks.CHUNK_LOAD.forEach(p, l -> l.accept(w, c)));
        bridge(ServerChunkEvents.CHUNK_UNLOAD, FIRST, LAST, p -> (w, c) -> Hooks.CHUNK_UNLOAD.forEach(p, l -> l.accept(w, c)));
        bridge(ServerChunkEvents.CHUNK_GENERATE, FIRST, LAST, p -> (w, c) -> Hooks.CHUNK_GENERATE.forEach(p, l -> l.accept(w, c)));
        bridge(ServerPlayConnectionEvents.JOIN, FIRST, LAST, p -> (handler, sender, server) -> Hooks.JOIN.forEach(p, l -> l.accept(handler.player)));
        bridge(ServerPlayerEvents.LEAVE, FIRST, LAST, p -> player -> Hooks.LEAVE.forEach(p, l -> l.accept(player)));
        bridge(UseItemCallback.EVENT, FIRST, LAST, p -> (pl, w, hand) -> ClientUse.sent(pl, w, hand, Hooks.USE_ITEM.first(p, l -> l.interact(pl, w, hand), InteractionResult.PASS)));
        bridge(UseBlockCallback.EVENT, FIRST, LAST, p -> (pl, w, hand, hit) -> Hooks.USE_BLOCK.first(p, l -> l.interact(pl, w, hand, hit), InteractionResult.PASS));
        bridge(UseEntityCallback.EVENT, FIRST, LAST,
                p -> (pl, w, hand, e, hit) -> Hooks.USE_ENTITY.first(p, l -> l.interact(pl, w, hand, e, hit), InteractionResult.PASS));
        bridge(AttackEntityCallback.EVENT, FIRST, LAST,
                p -> (pl, w, hand, e, hit) -> Hooks.ATTACK_ENTITY.first(p, l -> l.interact(pl, w, hand, e, hit), InteractionResult.PASS));
        bridge(AttackBlockCallback.EVENT, FIRST, LAST,
                p -> (pl, w, hand, pos, dir) -> Hooks.ATTACK_BLOCK.first(p, l -> l.interact(pl, w, hand, pos, dir), InteractionResult.PASS));
        bridge(CommandRegistrationCallback.EVENT, FIRST, LAST, p -> (d, ctx, sel) -> Hooks.COMMANDS.forEach(p, l -> l.register(d, ctx, sel)));
        LootTableEvents.MODIFY.register((key, table, source, registries) -> {
            if (source.isBuiltin() && ShulkerDrops.target(key.identifier())) table.apply(ShulkerDrops.function());
        });
    }

    private static <T> void bridge(Event<T> event, Identifier first, Identifier last, Function<Phase, T> make) {
        event.addPhaseOrdering(first, Event.DEFAULT_PHASE);
        event.addPhaseOrdering(Event.DEFAULT_PHASE, last);
        event.register(first, make.apply(Phase.FIRST));
        event.register(make.apply(Phase.DEFAULT));
        event.register(last, make.apply(Phase.LAST));
    }
}
