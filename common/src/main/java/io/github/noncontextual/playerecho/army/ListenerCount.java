package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.core.ModLog;

/**
 * P4c #3（perf_p4.md「P4c 实现记录」）：EntityTrackerMixin.noViewer 只在「确定是空操作」时跳过 stopTracking(player)（-Dplayerecho.perfListenerCount，默认开；
 * false = 每次都调，改前）。
 * <p>
 * 原版 1.21.11 EntityTracker.stopTracking(player) = `if (listeners.remove(player.networkHandler)) { entry.stopTracking(player); 空了就 untrackEntity }`：
 * 网络处理器不在 listeners 里时什么都不做。listeners 只在两处改：updateTrackedStatus 里的 `listeners.add`、stopTracking(player) 里的
 * `listeners.remove`（ServerChunkLoadingManager 只读：hasTrackingPlayer / forEachEntityTrackedBy；本 mod 不碰）。
 * 每个处理器记一个数 = 含有它的「未退役」追踪器个数：add 成功 +1、remove 成功 −1、追踪器 stopTracking()（实体卸载，追踪器从表里拿掉）时
 * 对其中每个处理器 −1 并标退役，退役追踪器上的增减不再计。所以数 = 0 且追踪器未退役 ⇒ 处理器不在它的 listeners 里 ⇒ remove 返回 false，跳过逐位相同。
 * 漏看的增减（别的 mod 直接改 listeners）只会让数偏高（少省）或在某次 −1 时变负；变负即 broken，之后永远不跳。
 */
public final class ListenerCount {
    public static boolean on = !"false".equalsIgnoreCase(SwitchRegistry.property("playerecho.perfListenerCount"));
    /** 计数出现负数（有没看到的 add），从此不再跳过 */
    public static boolean broken;

    /** 网络处理器上的计数（ServerPlayNetworkHandler 由 ListenerCountMixin 实现） */
    public interface Holder {
        public int playerecho$listening();

        public void playerecho$listening(int n);

        /**
         * 这个处理器计不计数（mixin_audit_1120 (1) 第 2 条）：只给假人（玩家类不是原版 ServerPlayerEntity 本身）计，真人的增删不记、noop 对真人恒为 false。
         * 可跳过的 stopTracking 全在兵挪动时对地图假人观察者那一侧（EntityTrackerMixin），真人计数只是白算
         */
        default boolean playerecho$counted() {
            return true;
        }
    }

    private ListenerCount() {}

    /** listeners.add(handler) 之后：changed = add 的返回值 */
    public static void added(Object handler, boolean changed, boolean retired) {
        if (changed && !retired && handler instanceof Holder h && h.playerecho$counted()) h.playerecho$listening(h.playerecho$listening() + 1);
    }

    /** listeners.remove(handler) 之后：changed = remove 的返回值 */
    public static void removed(Object handler, boolean changed, boolean retired) {
        if (changed && !retired && handler instanceof Holder h && h.playerecho$counted()) dec(h);
    }

    /** 追踪器退役（stopTracking()）：此刻 listeners 里的每个处理器 −1；调用方保证每个追踪器只退役一次 */
    public static void retire(Iterable<?> listeners) {
        for (Object o : listeners) if (o instanceof Holder h && h.playerecho$counted()) dec(h);
    }

    /** stopTracking(player) 对这个追踪器一定是空操作 */
    public static boolean noop(Object handler, boolean retired) {
        return on && !broken && !retired && handler instanceof Holder h && h.playerecho$counted() && h.playerecho$listening() == 0;
    }

    private static void dec(Holder h) {
        int n = h.playerecho$listening() - 1;
        if (n < 0) {
            if (!broken) ModLog.LOG.warn("[perf] ListenerCount broken: a listeners.remove succeeded that no counted add explains; the no-op skips are off from now on");
            broken = true;
            n = 0;
        }
        h.playerecho$listening(n);
    }
}
