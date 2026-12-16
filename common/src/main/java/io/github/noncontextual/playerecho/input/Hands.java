package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.brain.core.Band;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * 宿主代码动手的唯一出口（ArchitectureGuardTest.handsOnlyViaHands）：主手选格、把副手那件换到手上、要副手空出弹药。
 * 选格和 F 落在调用方所在那一段的档；副手放什么只由 EquipmentNormalizer（brain/skill/reflex/OffhandHome）决定，宿主只提申请。
 */
public final class Hands {
    private static final Map<UUID, Clear> CLEARS = new ConcurrentHashMap<>();

    /** 副手不放 ammo（弩上弦要从背包装）：at 起 keep tick 内有效，band = 换手的档 */
    public record Clear(String by, Predicate<ItemStack> ammo, Band band, long at, int keep) {
        boolean live(long now) {
            return now - at <= keep;
        }
    }

    private Hands() {}

    /** 主手拿快捷栏第 slot 格。同一申请方这一 tick 刚要过副手空出、副手还拿着弹药时不按：换副手要用快捷栏，自己的选格不能把它饿死 */
    public static void hold(ServerPlayer p, String by, int slot) {
        if (!waiting(CLEARS.get(p.getUUID()), by, p.getOffhandItem(), tick(p))) BotInput.proposeHold(p, by, slot);
    }

    /** 直接提议选格（不走 hold 的副手退让，供 ElytraNet 急救切鞘翅/胸甲使用） */
    public static void select(ServerPlayer p, String by, int slot) {
        BotInput.of(p).proposeSelect(by, slot);
    }

    static boolean waiting(Clear c, String by, ItemStack offhand, long now) {
        return c != null && c.at == now && c.by.equals(by) && c.ammo.test(offhand);
    }

    /** 副手那件换到手上：slot ≥ 0 先选那一格（同一 tick 按 F，数字键先生效），slot &lt; 0 与当前选中格互换 */
    public static void swapOffhandToHand(ServerPlayer p, String by, int slot) {
        if (slot >= 0) BotInput.proposeHold(p, by, slot);
        BotInput.of(p).proposeSwap(by, 1);
    }

    /** 要副手不放 ammo；每 tick 还要就再交 */
    public static void clearOffhand(ServerPlayer p, String by, Predicate<ItemStack> ammo, Band band, int keep) {
        CLEARS.put(p.getUUID(), new Clear(by, ammo, band, tick(p), keep));
    }

    /** 建快照读：还有效的副手空出申请的档，没有为 null */
    public static Band offhandClear(ServerPlayer p) {
        Clear c = CLEARS.get(p.getUUID());
        if (c != null && c.live(tick(p))) return c.band;
        if (c != null) CLEARS.remove(p.getUUID(), c);
        return null;
    }

    public static void clear() {
        CLEARS.clear();
    }

    private static long tick(ServerPlayer p) {
        return p.level().getServer().getTickCount();
    }
}
