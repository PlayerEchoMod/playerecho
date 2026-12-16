package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.input.BotInput;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.platform.Platform;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.item.ItemEntity;
import java.util.Map;
import java.util.TreeMap;

/**
 * 诊断（默认关，零开销只剩一个布尔判断）：掉落物从哪来（AC-PICKUP-COMMANDED-1 的事实记录）。开着时每个进世界的掉落物实体（ENTITY_LOAD，
 * spawnEntity 同一调用栈里触发）按调用栈归一类计数：认得出的原版帧（开发环境的 Yarn 名；装好的 jar 里是中间名，归 "?"，看第一次的栈摘要）
 * + 栈里第一个本 mod 帧 + 物品。debug 类别 items 开机即开、每 200 tick 往日志打一次累计表；GameTest 直接置 on
 */
public final class ItemSourceTrace {
    public static volatile boolean on = io.github.noncontextual.playerecho.brain.core.DebugCat.ITEMS.on;
    private static final Map<String, int[]> COUNTS = new TreeMap<>();
    private static final Map<String, String> FIRST = new TreeMap<>();

    private ItemSourceTrace() {}

    /** 当前调用栈里 BotInput 之外最近的几个本 mod 帧（holdAttack 的调用方） */
    public static String caller() {
        StringBuilder b = new StringBuilder();
        int n = 0;
        for (StackTraceElement f : Thread.currentThread().getStackTrace()) {
            String c = f.getClassName();
            if (!c.startsWith("io.github.noncontextual.playerecho") || c.endsWith("ItemSourceTrace") || c.endsWith(".InputDiagnostics") || c.endsWith(".BotInput")) continue;
            if (n++ == 3) break;
            b.append(n == 1 ? "" : " < ").append(c.substring(c.lastIndexOf('.') + 1)).append('.').append(f.getMethodName()).append(':').append(f.getLineNumber());
        }
        return b.toString();
    }

    public static void register() {
        Hooks.ENTITY_LOAD.register((entity, world) -> {
            if (on && entity instanceof ItemEntity item && item.getAge() == 0) record(item);
        });
        if (io.github.noncontextual.playerecho.brain.core.DebugCat.ITEMS.on)
            Hooks.TICK_END.register(server -> {
                if (server.getTickCount() % 200 == 0) ModLog.LOG.info("[itemsrc] t{}{}", server.getTickCount(), report());
            });
    }

    public static synchronized void reset() {
        COUNTS.clear();
        FIRST.clear();
    }

    /** 加载器自己的事件帧与本模组的事件分发层（Hooks 与平台桥）不算来源 */
    private static final String LOADER = "neoforge".equals(Platform.I.loader()) ? "net.neoforged." : "net.fabricmc.fabric", DISPATCH = "io.github.noncontextual.playerecho.platform.";

    public static synchronized void record(ItemEntity e) {
        String cause = "?", mod = "-";
        StringBuilder frames = new StringBuilder();
        int shown = 0;
        for (StackTraceElement f : Thread.currentThread().getStackTrace()) {
            String c = f.getClassName(), m = f.getMethodName();
            if (c.startsWith("java.") || c.startsWith("jdk.") || c.endsWith("ItemSourceTrace") || c.startsWith(LOADER) || c.startsWith(DISPATCH)) continue;
            if (shown++ < 16) frames.append(c.substring(c.lastIndexOf('.') + 1)).append('.').append(m).append(" < ");
            if ("?".equals(cause)) {
                if ((c.endsWith(".Block") || c.endsWith(".AbstractBlock")) && m.startsWith("drop")) cause = "blockDrop";
                else if (c.endsWith(".LivingEntity") && (m.equals("drop") || m.equals("dropInventory") || m.equals("onDeath"))) cause = "death";
                else if (c.endsWith(".PlayerInventory") && (m.equals("offerOrDrop") || m.equals("dropAll"))) cause = "inventoryOverflow";
                else if (c.endsWith("PlayerEntity") && m.startsWith("drop")) cause = "playerDrop";
                else if (c.endsWith("ScreenHandler")) cause = "screenHandler";
            }
            if ("-".equals(mod) && c.startsWith("io.github.noncontextual.playerecho") && !c.contains("gtmixin") && !c.endsWith("GameTests"))
                mod = c.substring(c.lastIndexOf('.') + 1) + "." + m + ":" + f.getLineNumber();
        }
        if (BotInput.miningSource != null) mod += " held by " + BotInput.miningSource;
        String key = cause + " via " + mod + " item=" + BuiltInRegistries.ITEM.getKey(e.getItem().getItem()).getPath();
        int[] n = COUNTS.computeIfAbsent(key, k -> new int[2]);
        n[0]++;
        n[1] += e.getItem().getCount();
        FIRST.putIfAbsent(key, frames.toString());
    }

    /** 累计表：一类一行（实体数 / 物品数），每类附第一次的调用栈摘要 */
    public static synchronized String report() {
        StringBuilder b = new StringBuilder();
        for (var en : COUNTS.entrySet())
            b.append("\n  ").append(en.getValue()[0]).append(" entities / ").append(en.getValue()[1]).append(" items: ").append(en.getKey())
                    .append("\n    first: ").append(FIRST.get(en.getKey()));
        return b.isEmpty() ? " none" : b.toString();
    }
}
