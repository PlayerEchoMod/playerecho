package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.world.CarpetFall;
import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.platform.Platform;
import io.github.noncontextual.playerecho.bot.Bots;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

/**
 * 第三方 mod Carpet Crit Fix（id carpet_crit_attack_fix，LawFight 地图的锤 bot 依赖它，作者不能移除）的抵消层（AC-ENV-2..4）：
 * 它在 Entity.tick 尾部给 Carpet bot加 |vy| 的下落距离、并把暴击条件放宽（docs/research/flat_wind_burst_1029.md §5.1）。
 * 只对受 BotInput 控制的兵撤掉：mixin 包里 CritFixTick{Record,Restore}Mixin 夹住它的 TAIL 回调，CritFixAttackMixin 把暴击布尔重算成原版。
 * 地图 bot（没有 BotInput 的 Carpet bot）照旧吃它的改动；服务器设置 carpetFakeFall 开着时例外，所有 Carpet bot都撤（CarpetFall）。
 */
public final class CritFixCompat {
    /** 负对照开关（-Dfakesoldiers.critFixCompat=false）；没装该 mod 时整层不动 */
    private static final boolean ON = !"false".equals(SwitchRegistry.property("fakesoldiers.critFixCompat"))
            && Platform.I.isModLoaded(Platform.CARPET_CRIT_FIX_ID);
    private static Entity pending;
    private static double recorded;
    /** 撤销过的次数（GameTest / 日志） */
    public static long undone;

    public static void clearRuntime() {
        pending = null;
        recorded = 0;
        undone = 0;
    }

    public static void register() {
        Hooks.STARTED.register(server -> {
            if (present()) ModLog.LOG.info("检测到 Carpet Crit Fix：本 mod bot的摔落距离与暴击条件按原版结算（抵消层{}），地图自带的 bot不受影响",
                    ON ? "开" : "被 -Dfakesoldiers.critFixCompat=false 关掉");
        });
    }

    public static boolean present() {
        return Platform.I.isModLoaded(Platform.CARPET_CRIT_FIX_ID);
    }

    public static boolean active() {
        return ON;
    }

    /** 受本 mod 输入层控制的兵（地图 bot 不算） */
    public static boolean controlled(Entity e) {
        return ON && e instanceof ServerPlayer p && BotInput.active(p) != null;
    }

    /** 抵消层的作用对象：受控兵；carpetFakeFall 开着时扩到所有 Carpet bot（AC-ENV-9） */
    public static boolean undoTarget(Entity e) {
        return controlled(e) || ON && CarpetFall.fakeFall() && Bots.carpetFake(e);
    }

    /** Entity.tick TAIL，priority 900：在 Crit Fix 的回调之前记下 */
    public static void record(Entity e) {
        if (undoTarget(e)) {
            pending = e;
            recorded = e.fallDistance;
        } else {
            pending = null;
        }
    }

    /** Entity.tick TAIL，priority 1100：在它之后还原 */
    public static void restore(Entity e) {
        if (pending != e) return;
        pending = null;
        if (e.fallDistance != recorded) {
            e.fallDistance = recorded;
            undone++;
        }
    }

    private CritFixCompat() {}
}
