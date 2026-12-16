package io.github.noncontextual.playerecho.world;

import io.github.noncontextual.playerecho.bot.Bots;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.platform.Platform;
import com.google.gson.JsonObject;
import java.util.function.Predicate;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;

/**
 * 服务器设置 carpetFakeFall（默认关，按存档存 playerecho.json）：开着时所有不受本 mod 输入层控制的 Carpet bot按真人客户端的方式结算下落距离
 * （AC-ENV-5..11，设计 docs/design/carpet_fall_design.md）。真人靠移动包走 onPlayerMove → handleFall，假人没有移动包，服务端 move 又不对玩家调 fall，
 * 所以 Carpet bot的 fallDistance 恒为 0。这里在 Entity.move 尾部（CarpetFakeFallMixin）用这次 move 的实际位移照 onPlayerMove 那两步补上：
 * handleFall(位移, onGround)，本次向上则 onLanding()。受控兵已经走 ClientMotion 回放的移动包，不再走这里；PLAYER 类型的 move 就是那个回放。
 * handleFall 会虚调用 Carpet 覆写的 fall，后者又调 handleFall：作用域标记让 CarpetFallMixin 改走原版 super.fall。
 * 开着且装了 Carpet Crit Fix 时，抵消层（CritFixCompat）扩到所有 Carpet bot，否则又是双算。
 */
public final class CarpetFall {
    public static final String KEY = "carpetFakeFall";
    private static boolean enabled;
    private static Entity scope;
    private static Predicate<ServerPlayer> controlled = player -> false;
    /** 写过的 WARN 行数（GameTest 读） */
    public static int warned;

    private CarpetFall() {}

    public static void clearRuntime() {
        enabled = false;
        scope = null;
        warned = 0;
    }

    public static void controlledBy(Predicate<ServerPlayer> detector) {
        controlled = detector;
    }

    public static synchronized void load(JsonObject root) {
        enabled = root.has(KEY) && root.get(KEY).getAsBoolean();
    }

    public static synchronized void store(JsonObject root) {
        root.addProperty(KEY, enabled);
    }

    /** 开服读完存档后：设置开着且有 Crit Fix 时写 WARN */
    public static void started() {
        if (enabled) warnCritFix();
    }

    public static boolean fakeFall() {
        return enabled;
    }

    /** 切换设置并存档；切到关时把不受控 Carpet bot的 fallDistance 清零，防止残留值在下次落地或出手时被结算 */
    public static synchronized String set(MinecraftServer server, boolean on) {
        boolean was = enabled;
        enabled = on;
        WorldState.save();
        reconfigured(server,was);
        return describe();
    }

    public static void reconfigured(MinecraftServer server,boolean was) {
        if (enabled && !was) warnCritFix();
        if (!enabled && server != null) {
            for (ServerPlayer p : server.getPlayerList().getPlayers()) if (uncontrolled(p)) p.fallDistance = 0;
        }
    }

    public static String describe() {
        return "carpetFakeFall " + (enabled ? "开" : "关") + "：" + (enabled ? "所有不受控的 Carpet 假人按原版累计下落距离、吃摔伤" : "Carpet 假人按 Carpet 原样（不累计下落距离）")
                + "；Carpet Crit Fix " + (Platform.I.isModLoaded(Platform.CARPET_CRIT_FIX_ID) ? "已加载" : "未加载");
    }

    private static void warnCritFix() {
        if (!Platform.I.isModLoaded(Platform.CARPET_CRIT_FIX_ID)) return;
        warned++;
        ModLog.LOG.warn("carpetFakeFall 开着，Carpet Crit Fix 对所有 Carpet bot的下落累加与暴击放宽已被撤销；该 jar 现在没有作用，可以移除");
    }

    /** 不受本 mod 输入层控制的 Carpet bot（地图 bot、/player spawn 的假人） */
    public static boolean uncontrolled(Entity e) {
        return Bots.carpetFake(e) && !controlled.test((ServerPlayer) e);
    }

    /** CarpetFallMixin：handleFall 是从这里进去的，Carpet 的 fall 覆写改走原版 */
    public static boolean inVanillaScope(Entity e) {
        return scope == e;
    }

    /** Entity.move TAIL：照 ServerPlayNetworkHandler.onPlayerMove 的 handleFall + 向上 onLanding，输入换成这次 move 的实际位移 */
    public static void moved(Entity e, MoverType type, Vec3 before) {
        if (!enabled || type == MoverType.PLAYER || scope == e || !uncontrolled(e)) return;
        ServerPlayer p = (ServerPlayer) e;
        Vec3 d = p.position().subtract(before);
        scope = p;
        try {
            p.doCheckFallDamage(d.x, d.y, d.z, p.onGround());
        } finally {
            scope = null;
        }
        if (d.y > 0) p.resetFallDistance();
    }
}
