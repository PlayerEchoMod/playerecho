package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.HornControl;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.army.ToolTag;
import io.github.noncontextual.playerecho.deploy.DeploymentClaims;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.kits.ArmyToolItem;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import io.github.noncontextual.playerecho.world.DeploymentRod;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.weapons.MobOrbital;
import io.github.noncontextual.playerecho.weapons.OrbitalCannon;
import io.github.noncontextual.playerecho.weapons.WolfCannon;
import io.github.noncontextual.playerecho.world.WorldState;
import java.util.Arrays;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

/** Describes current item behavior; new abilities add text only when their handler is connected. */
public final class SpecialItemText {
    private SpecialItemText() {}

    public static boolean marked(ItemStack stack) {
        if (DeploymentRod.marked(stack) || MobOrbital.isRod(stack) || OrbitalCannon.isRod(stack) || WolfCannon.isRod(stack) || SpokeSupplies.markedHorn(stack) || DevTools.isTool(stack)) return true;
        if (stack.is(net.minecraft.world.item.Items.SALMON_BUCKET)) return stack.getOrDefault(DataComponents.BUCKET_ENTITY_DATA,
                net.minecraft.world.item.component.CustomData.EMPTY).copyTag().getBooleanOr(SpokeSupplies.DRY_FISH, false);
        // 信物：带编号键的任何物品（是什么物品由阵营文件定，Tokens）
        return Tokens.isToken(stack);
    }

    public static void refreshOnline(net.minecraft.server.MinecraftServer server) {
        if (server != null) for (var player : server.getPlayerList().getPlayers()) HornControl.refresh(player);
    }

    public static boolean refresh(net.minecraft.server.level.ServerPlayer player, ItemStack stack) {
        if (!marked(stack)) return false;
        var beforeLore = stack.get(DataComponents.LORE);
        var beforeData = stack.get(DataComponents.CUSTOM_DATA);
        if (DevTools.isTool(stack)) devTool(stack);
        else if (Tokens.isToken(stack)) token(stack);
        else if (MobOrbital.isRod(stack)) lines(stack, MobOrbital.lore(MobOrbital.config(stack)));
        else if (OrbitalCannon.isRod(stack)) lines(stack, OrbitalCannon.lore(OrbitalCannon.mode(stack)));
        else if (WolfCannon.isRod(stack)) lines(stack, WolfCannon.lore(WolfCannon.count(stack)));
        else if (DeploymentRod.marked(stack)) {
            String id = DeploymentRod.binding(stack);
            if (id.isEmpty()) unboundRod(stack);
            else {
                // Defaults and startup construction must not manufacture a world or binding record.
                var all = WorldState.server() == null ? null : DeploymentClaims.pearlsOrNull();
                if (all instanceof com.google.gson.JsonObject object && object.get(id) instanceof com.google.gson.JsonObject binding)
                    boundRod(stack, PearlRodPanel.describe(binding));
                else boundRod(stack, 0);
            }
        } else if (SpokeSupplies.markedHorn(stack)) {
            // 号角的说明按它标记的那支军队写（没有标记 = NULL 军）
            // 说明按拿着它的人此刻能不能替号角标记的那支军队吹：不是那支的首领 → 缺谁的信物；是 → 那支军队有没有号角（roles_boundaries 规则 4）
            LeaderArmy army = player != null && WorldState.server() != null ? ToolTag.led(player, stack) : null;
            String hornNo = army == null ? null : army.token().refusal(io.github.noncontextual.playerecho.kits.Abilities.HORN);
            if (army == null) unavailableHorn(stack);
            else if (hornNo != null) lines(stack, hornNo);
            else horn(stack, StealthDeployment.ready(player, army.faction), HornControl.mode(player, army).equals("stealth"),
                    StealthDeployment.active(player), StealthPanel.targetLabel(player));
        } else fish(stack);
        return !java.util.Objects.equals(beforeLore, stack.get(DataComponents.LORE))
                || !java.util.Objects.equals(beforeData, stack.get(DataComponents.CUSTOM_DATA));
    }

    public static void initial(ItemCaps.InitialLore kind, ItemStack stack) {
        switch (kind) {
            case FISH -> fish(stack);
            case HORN -> horn(stack);
            case UNBOUND_PEARL_ROD -> unboundRod(stack);
        }
    }

    static void devTool(ItemStack stack) {
        lines(stack, "主手右键 开发者工具", "权限 管理员");
    }

    /** 信物的说明行：文案在阵营文件的 token.item.lore（Tokens.lore） */
    public static void token(ItemStack stack) {
        lines(stack, Tokens.lore(stack));
    }

    private static final String ROD_BOUND_HEAD = "绑定 ";
    private static final String[] ROD_UNBOUND = {"主手左键 选编队绑定", "绑定后主手右键方块 投送", "一次性 成功投送后损坏"};
    private static final String[] ROD_BOUND_TAIL = {"主手右键方块 投送", "主手左键 重新选编队", "一次性 成功投送后损坏"};
    // pearl crew（bd657e57）之前：出兵设置绑定、名单人数

    public static void unboundRod(ItemStack stack) {
        lines(stack, unboundRodLines());
    }

    public static void boundRod(ItemStack stack, int count) {
        boundRod(stack, count + " 名待命 Bot");
    }

    public static void boundRod(ItemStack stack, String target) {
        lines(stack, boundRodLines(target));
    }

    public static String[] boundRodLines(String target) {
        String[] text = new String[ROD_BOUND_TAIL.length + 1];
        text[0] = ROD_BOUND_HEAD + target;
        System.arraycopy(ROD_BOUND_TAIL, 0, text, 1, ROD_BOUND_TAIL.length);
        return text;
    }

    public static String[] unboundRodLines() {
        return ROD_UNBOUND.clone();
    }

    public static void horn(ItemStack stack) {
        horn(stack, 0, false, false, "我的位置");
    }

    public static void horn(ItemStack stack, int ready, boolean stealth, boolean active, String target) {
        FactionDefs.HornDef def = FactionDefs.horn(ArmyToolItem.army(stack));
        lines(stack, def.call() || !def.auto() ? hornLines(ready, stealth, active, target) : autoHornLines(def, ready, stealth, target));
    }

    static String[] autoHornLines(FactionDefs.HornDef def, int ready, boolean stealth, String target) {
        String detail = def.ride() instanceof FactionDefs.GhastRide ghast ? "骑快乐恶魂入场，每只坐 " + ghast.riders() + " 人" : def.ride() != null ? "吊着蛛丝从上方垂下" : def.airdrop() ? "高空空降（" + def.dropHeight() + " 格 + 缓降，鞘翅除外）" : "分散落点，到位后自己穿甲";
        String mode = def.ride() != null ? "号角" : "隐身";
        if (stealth && ready > 0) return new String[]{"右键 " + mode + "投送（" + ready + " 名）", "目标：" + target, detail};
        if (ready > 0) return new String[]{mode + "待命：" + ready + " 名", "出兵设置 重新分配后可再次投送"};
        return new String[]{"右键 " + mode + "投送：未分配", "出兵设置 可分配待命编队"};
    }

    public static String[] hornLines(int ready, boolean stealth, boolean active, String target) {
        if (stealth && ready > 0) return new String[]{"右键 隐身投送（" + ready + " 名）", "目标：" + target + "｜左键 穿甲", "再吹一次 召来 _________"};
        if (active) return new String[]{"右键 召来 _________", "左键 穿甲"};
        if (ready > 0) return new String[]{"右键 召来 _________", "隐身待命：" + ready + " 名｜左键 穿甲", "出兵设置 重新分配后可再次投送"};
        return new String[]{"右键 召来 _________", "左键 穿甲｜隐身投送：未分配", "出兵设置 可分配待命编队"};
    }

    static void unavailableHorn(ItemStack stack) {
        lines(stack, LeaderArmy.ROOT_KEYED.equals(ArmyToolItem.army(stack)) ? "需要有效首领信物" : ToolTag.refusal(stack), "出兵设置 可分配待命编队");
    }

    static final String FISH_PROTECTION = "免疫常规伤害";

    public static void fish(ItemStack stack) {
        lines(stack, "放出后可离水生存", FISH_PROTECTION);
    }

    private static java.util.List<Component> styled(String... lines) {
        return Arrays.stream(lines).map(line -> (Component) Component.literal(line)
                .withStyle(style -> style.withItalic(false).withColor(ChatFormatting.GRAY))).toList();
    }

    /** 现在往物品上写说明（管理员可以整体关掉，DevTools.itemDescriptions） */
    public static boolean shown() {
        return WorldState.server() == null || DevTools.itemDescriptions;
    }

    public static void lines(ItemStack stack, String... lines) {
        if (!marked(stack)) return;
        var component = stack.get(DataComponents.LORE);
        var current = component == null ? java.util.List.<Component>of() : component.lines();
        var kept = new java.util.ArrayList<>(current);
        var original = stack.getOrDefault(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.EMPTY).copyTag();
        var data = original.copy();
        String owned = data.getStringOr(ItemCaps.MANAGED_LORE_KEY, "");
        if (!owned.isEmpty()) {
            var previous = styled(owned.split("\n", -1));
            int at = java.util.Collections.lastIndexOfSubList(kept, previous);
            if (at >= 0) kept.subList(at, at + previous.size()).clear();
        }
        boolean shown = shown();
        if (shown) {
            kept.addAll(styled(lines));
            data.putString(ItemCaps.MANAGED_LORE_KEY, String.join("\n", lines));
        } else data.remove(ItemCaps.MANAGED_LORE_KEY);
        if (kept.isEmpty()) {
            if (component != null) stack.remove(DataComponents.LORE);
        } else {
            var next = new ItemLore(kept);
            if (!java.util.Objects.equals(component, next)) stack.set(DataComponents.LORE, next);
        }
        if (!original.equals(data)) {
            if (data.isEmpty()) stack.remove(DataComponents.CUSTOM_DATA);
            else stack.set(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(data));
        }
    }
}
