package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.deploy.GlideCall;
import io.github.noncontextual.playerecho.deploy.PearlRecord;
import io.github.noncontextual.playerecho.deploy.PearlRodStorage;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.platform.Hooks;
import com.google.gson.JsonObject;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;

public final class HornControl {
    private static final String KEY = "hornSettings";
    private static final java.util.Map<java.util.UUID, Integer> LAST_BLOW = new java.util.HashMap<>();
    private static final java.util.Map<java.util.UUID, Integer> RIGHT = new java.util.HashMap<>(), LEFT = new java.util.HashMap<>();

    private HornControl() {}

    public static void register() {
        GlideCall.register(ArmyStealth.glideRoster());
        Hooks.TICK_END.register(server -> {
            if (server.getTickCount() % 20 == 0) for (var player : server.getPlayerList().getPlayers()) refresh(player);
        });
    }

    public static void rightClick(ServerPlayer player) {
        RIGHT.put(player.getUUID(), player.level().getServer().getTickCount());
    }

    /**
     * 号角与珍珠炮钓竿共用的左键手势过滤：右键后 rightGap tick 内的挥手不算左键；与上一个左键包间隔 ≤ GESTURE_GAP 属于同一手势。
     * 返回这是不是新手势的第一个包
     */
    public static boolean freshLeft(ServerPlayer player, boolean swing, int rightGap) {
        int now = player.level().getServer().getTickCount();
        Integer right = RIGHT.get(player.getUUID());
        if (swing && right != null && now - right <= rightGap) return false;
        Integer last = LEFT.put(player.getUUID(), now);
        return last == null || now - last > LeaderClick.GESTURE_GAP;
    }

    /** All marked-horn attacks are consumed; only a fresh explicit left gesture may request gear. */
    public static boolean leftClick(ServerPlayer player, boolean swing) {
        if (!SpokeSupplies.markedHorn(player.getMainHandItem())) return false;
        if (!freshLeft(player, swing, 1)) return true;
        LeaderArmy army = ToolTag.armyOrSay(player, player.getMainHandItem());
        if (army == null) return true;
        try { LeaderNotify.actionBar(player, StealthDeployment.requestReveal(player, army.faction)); }
        catch (RuntimeException malformed) {
            ModLog.dataFailure(io.github.noncontextual.playerecho.deploy.DeploymentClaims.BATCH_KEY, malformed);
            LeaderNotify.actionBar(player, "投送记录不可用，等待安全恢复");
        }
        return true;
    }

    public static JsonObject preferences(ServerPlayer player) {
        var root = WorldState.root();
        if (!(root.get(KEY) instanceof JsonObject)) root.add(KEY, new JsonObject());
        var all = root.getAsJsonObject(KEY);
        if (!(all.get(player.getStringUUID()) instanceof JsonObject)) all.add(player.getStringUUID(), new JsonObject());
        return all.getAsJsonObject(player.getStringUUID());
    }

    public static boolean savePreferences(ServerPlayer player, JsonObject before) {
        if (WorldState.save()) return true;
        WorldState.root().getAsJsonObject(KEY).add(player.getStringUUID(), before);
        return false;
    }

    /** 这支军队的号角此刻吹出来是哪种：有分配好还没送出的隐身批次 = 隐身投送，否则 = 召来 */
    public static String mode(ServerPlayer player, LeaderArmy army) {
        return StealthDeployment.ready(player, army.faction) > 0 && !StealthDeployment.binding(player, army.faction).equals(PearlRecord.text(preferences(player), "stealthAttempt"))
                ? "stealth" : "call";
    }

    /**
     * 号角带军队标记，只对自己那支军队起作用（design/army_model.md §4.3、S4.5）；吹号是工具使用，不查信物（generation_1206 G3.3）。
     * 没有标记的旧号角 = NULL 军的想象号角
     */
    public static InteractionResult beforeUse(ServerPlayer player, InteractionHand hand, ItemStack stack) {
        if (!SpokeSupplies.markedHorn(stack)) return InteractionResult.PASS;
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.SUCCESS;
        refresh(player);
        LeaderArmy army = ToolTag.armyOrSay(player, stack);
        if (army == null) return InteractionResult.SUCCESS;
        String hornNo = army.token().refusal(io.github.noncontextual.playerecho.kits.Abilities.HORN);
        if (hornNo != null) { LeaderNotify.actionBar(player, hornNo); return InteractionResult.SUCCESS; }
        return player.getCooldowns().isOnCooldown(stack) ? InteractionResult.SUCCESS : InteractionResult.PASS;
    }

    public static void refresh(ServerPlayer player) {
        var inventories = java.util.List.<net.minecraft.world.Container>of(player.getInventory(), player.getEnderChestInventory());
        boolean changed = false;
        for (var inventory : inventories) for (int slot = 0; slot < inventory.getContainerSize(); slot++)
            changed |= PearlRodStorage.refreshItems(player, inventory.getItem(slot));
        if (changed) {
            for (var inventory : inventories) inventory.setChanged();
            player.containerMenu.broadcastChanges();
        }
    }

    /** Called only after vanilla accepts the blow and installs its own instrument cooldown. */
    public static void afterBlow(ServerPlayer player, InteractionHand hand, ItemStack stack) {
        if (hand != InteractionHand.MAIN_HAND || !SpokeSupplies.markedHorn(stack)) return;
        LeaderArmy army = ToolTag.army(stack);
        if (army == null) return;
        blow(player, army);
    }

    /** faction_templates §统一自动化 4：自动化替真人首领吹号——背包里有这支军队的号角就照手动吹号处理，不动手上 */
    public static boolean blowFromInventory(ServerPlayer player, LeaderArmy army) {
        var inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (SpokeSupplies.markedHorn(s) && ToolTag.army(s) == army) return blow(player, army);
        }
        return false;
    }

    private static boolean blow(ServerPlayer player, LeaderArmy army) {
        String hornNo = army.token().refusal(io.github.noncontextual.playerecho.kits.Abilities.HORN);
        if (hornNo != null) { LeaderNotify.actionBar(player, hornNo); return false; }
        int tick = player.level().getServer().getTickCount();
        if (LAST_BLOW.getOrDefault(player.getUUID(), Integer.MIN_VALUE) == tick) return false;
        LAST_BLOW.put(player.getUUID(), tick);
        army.skillUsed("hornReinforce", tick + 700);
        army.skillUsed("hornRaid", tick + 900);
        if (mode(player, army).equals("stealth")) {
            var prefs = preferences(player); var before = prefs.deepCopy();
            String binding = StealthDeployment.binding(player, army.faction);
            String msg = StealthDeployment.start(player, army.faction);
            if (StealthDeployment.transporting(army.faction)) {
                prefs.addProperty("stealthAttempt", binding);
                savePreferences(player, before);
            }
            LeaderNotify.actionBar(player, msg);
        }
        // 召来由 NULL 军符合待遇与装备条件的成员执行（GlideCall 只认 NULL 军；数据 deploy.horn.call）：别的军队的号角没有分配好的批次时只提示
        else if ((army == LeaderArmy.nul() || FactionDefs.personalArmy(army.faction)) && FactionDefs.horn(army.faction).call())
            LeaderNotify.actionBar(player, GlideCall.start(player, army.faction));
        else { LeaderNotify.actionBar(player, FactionDefs.horn(army.faction).ride() != null ? "先在出兵设置分配号角投送的待命编队" : "先在出兵设置分配隐身投送的待命编队"); refresh(player); return false; }
        refresh(player);
        return true;
    }

    /** 停服后（STOPPED），RuntimeState 按登记顺序调（AG1128 R6 S-T1） */
    public static void runtimeStopped(net.minecraft.server.MinecraftServer server) {
        LAST_BLOW.clear(); RIGHT.clear(); LEFT.clear();
    }
}
