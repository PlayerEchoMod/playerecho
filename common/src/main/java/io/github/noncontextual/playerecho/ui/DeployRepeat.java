package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.deploy.DeploymentClaims;
import io.github.noncontextual.playerecho.deploy.PearlRecord;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.kits.ArmyToolItem;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.world.DeploymentRod;
import com.google.gson.JsonObject;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

/** 首领面板出兵格（NULL 与 Dev 同一格）：左键 = 上一次，Shift+左键 = 换入场方式（DEP1206 B3，deploy_1206 草稿 v1） */
final class DeployRepeat {
    private DeployRepeat() {}

    /** 这支军队能用的入场方式（面板出兵格只列触发为面板左键、扔竿、吹号的那几张） */
    static List<StrikeSettings.Transport> usable(LeaderArmy army) {
        return java.util.Arrays.stream(StrikeSettings.Transport.values())
                .filter(t -> army.token().refusal(StrikeSettings.transportAbility(t)) == null).toList();
    }

    /** 洞穴王国 / 灵魂守护者等载具与爆兵入场不隐身，界面不叫「隐身投送」 */
    static String label(String faction, StrikeSettings.Transport t) {
        if (t != StrikeSettings.Transport.STEALTH) return t.label;
        var ride = FactionDefs.horn(faction).ride();
        return ride instanceof FactionDefs.BurstRide ? "成群投送" : ride != null ? "号角投送" : t.label;
    }

    /** Shift+左键：换到下一张；返回动作栏那一句 */
    static String cycle(ServerPlayer viewer, LeaderArmy army, StrikeSettings settings) {
        var usable = usable(army);
        if (usable.size() < 2) return StrikePanel.unavailable(usable.isEmpty() ? "这支军队没有可用的出兵方式" : "这支军队只有" + label(army.faction, usable.getFirst()) + "一种出兵方式");
        int at = usable.indexOf(settings.transport);
        settings.transport = usable.get((at + 1) % usable.size());
        io.github.noncontextual.playerecho.deploy.NullStrike.saveSettings(viewer);
        return "出兵方式：" + label(army.faction, settings.transport);
    }

    /** 上一次的编队里此刻待命区没有兵的那几队，动作栏写成「；跳过：…（不在待命区）」；都在为空串 */
    static String skipped(LeaderArmy army, DeployShortcut.Scope scope) {
        var gone = new LinkedHashMap<Integer, String>();
        scope.squads().forEach((n, id) -> { if (StagedBots.stagedIn(army, Set.of(n)).isEmpty()) gone.put(n, id); });
        return gone.isEmpty() ? "" : "；跳过：" + DeployShortcut.label(army.faction, new DeployShortcut.Scope(gone)) + "（不在待命区）";
    }

    /** 珍珠 / 隐身左键做不了的原因（悬停第一行与动作栏同一句，未加「不可用：」前缀）；能做为 null */
    static String problem(ServerPlayer viewer, LeaderArmy army, StrikeSettings.Transport transport) {
        if (transport == StrikeSettings.Transport.GATE) return null;
        var scope = DeployShortcut.read(viewer, army, transport);
        if (scope == null) return transport == StrikeSettings.Transport.PEARL ? "还没有上一次的珍珠编队，右键绑定投送竿" : "还没有上一次的号角分配，右键分配";
        if (!DeployShortcut.validScope(army, scope)) return "编队已变化，右键重新选择";
        if (skipped(army, scope).length() > 0 && scope.squads().keySet().stream().allMatch(n -> StagedBots.stagedIn(army, Set.of(n)).isEmpty()))
            return "上一次的编队都不在待命区";
        if (transport == StrikeSettings.Transport.PEARL && emptyRod(viewer, army) < 0) return "背包里没有空的" + army.label() + "投送竿";
        return null;
    }

    /** 左键：珍珠 = 背包里一根空的本军投送竿绑上一次的编队并放进主手；隐身 = 号角装上上一次的分配 */
    static String repeat(ServerPlayer viewer, LeaderArmy army, StrikeSettings.Transport transport) {
        String no = problem(viewer, army, transport);
        if (no != null) return StrikePanel.unavailable(no);
        var scope = DeployShortcut.read(viewer, army, transport);
        String skip = skipped(army, scope);
        if (transport == StrikeSettings.Transport.STEALTH) return StealthDeployment.prepareBatch(viewer, army.faction, scope.squads().keySet()) + skip;
        int slot = emptyRod(viewer, army);
        var inv = viewer.getInventory();
        ItemStack rod = inv.getItem(slot);
        if (!PearlRodPanel.bindSlot(viewer, army, slot, scope.squads().keySet())) return "绑定失败，钓竿未动";
        int hand = inv.getSelectedSlot();
        if (slot != hand) {
            ItemStack held = inv.getItem(hand);
            inv.setItem(hand, inv.getItem(slot));
            inv.setItem(slot, held);
        }
        return "已把投送竿绑上一次的编队并放进主手：" + DeployShortcut.label(army.faction, scope) + skip + "；右键方块投送";
    }

    /** 背包主区与快捷栏里一根这支军队的、没有在用的投送竿（没有绑定，或绑定已用过 / 已作废）；没有为 −1 */
    static int emptyRod(ServerPlayer viewer, LeaderArmy army) {
        var inv = viewer.getInventory();
        for (int slot = 0; slot < 36; slot++) {
            ItemStack stack = inv.getItem(slot);
            if (!DeploymentRod.marked(stack) || !army.faction.equals(ArmyToolItem.army(stack))) continue;
            String id = DeploymentRod.binding(stack);
            if (id.isEmpty() || !(DeploymentClaims.pearlsOrNull() instanceof JsonObject all)
                    || !(all.get(id) instanceof JsonObject record) || !PearlRecord.text(record, "state").equals("bound")) return slot;
        }
        return -1;
    }

    /** 号角 / 竿分配成功后记下这次的编队，下次左键照它来 */
    static void remember(ServerPlayer viewer, LeaderArmy army, StrikeSettings.Transport transport, java.util.Collection<Integer> squads) {
        DeployShortcut.save(viewer, army, transport, DeployShortcut.capture(army, Set.copyOf(squads)));
    }

    static boolean itemTransport(LeaderArmy army, StrikeSettings.Transport transport) {
        return transport == StrikeSettings.Transport.PEARL
                || transport == StrikeSettings.Transport.STEALTH && !FactionDefs.deployFromTokenPanel(army.faction);
    }
}
