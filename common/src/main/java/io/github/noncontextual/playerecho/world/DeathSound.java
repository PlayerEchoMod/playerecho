package io.github.noncontextual.playerecho.world;

import com.google.gson.JsonObject;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * death_wither_sound 数据包的 mod 收编（作者 10-27）：任何玩家死，全服播凋灵生成音。
 * 照数据包 tick.mcfunction：`execute as @a[scores={ds.death=1..}] at @s run playsound
 * minecraft:entity.wither.spawn player @a ~ ~ ~ 1 1 1` —— 音量 1、音高 1、minVolume 1：
 * 原版 PlaySoundCommand 对超出可听距离的人改在他身旁 2 格、按 minVolume 播，所以全服都听得到（AC-ATM-2）。
 * 默认开；面板「音效」按钮开关，状态按存档存 WorldState 的 deathSound（AC-ATM-3）。
 */
public final class DeathSound {
    private static final String KEY = "deathSound";
    private static final float VOLUME = 1f, PITCH = 1f, MIN_VOLUME = 1f;

    /** 没存过的世界（开发者面板「默认值为」也读这里） */
    public static final boolean DEFAULT = true;

    public static void clearRuntime() {
        enabled = DEFAULT;
    }
    private static boolean enabled = DEFAULT;

    public static synchronized void load(JsonObject root) {
        enabled = root.has(KEY) ? root.get(KEY).getAsBoolean() : DEFAULT;
    }

    public static synchronized void store(JsonObject root) {
        root.addProperty(KEY, enabled);
    }

    public static boolean on() {
        return enabled;
    }

    public static synchronized String toggle() {
        enabled = !enabled;
        WorldState.save();
        return enabled ? "死亡音效已开：玩家死亡时全服播凋灵生成音" : "死亡音效已关";
    }

    public static void died(LivingEntity e) {
        if (!enabled || !(e instanceof ServerPlayer p)) return;   // 数据包记 deathCount 的是玩家（含假人），不是生物
        var server = p.level().getServer();
        if (server == null) return;
        var sound = BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.WITHER_SPAWN);
        Vec3 at = p.position();
        double range = Mth.square(SoundEvents.WITHER_SPAWN.getRange(VOLUME));
        long seed = p.getRandom().nextLong();
        for (ServerPlayer to : server.getPlayerList().getPlayers()) send(to, sound, at, range, seed);
    }

    private static void send(ServerPlayer to, net.minecraft.core.Holder<net.minecraft.sounds.SoundEvent> sound, Vec3 at, double range, long seed) {
        // PlaySoundCommand.execute：可听距离外的人改在他身旁 2 格、音量 minVolume
        Vec3 pos = at;
        float vol = VOLUME;
        if (to.distanceToSqr(at) > range) {
            Vec3 d = at.subtract(to.position());
            double len = d.length();
            if (len > 0) pos = to.position().add(d.scale(2.0 / len));
            vol = MIN_VOLUME;
        }
        to.connection.send(new ClientboundSoundPacket(sound, SoundSource.PLAYERS, pos.x, pos.y, pos.z, vol, PITCH, seed));
    }

    private DeathSound() {}
}
