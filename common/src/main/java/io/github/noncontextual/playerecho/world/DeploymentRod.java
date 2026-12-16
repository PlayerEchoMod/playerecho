package io.github.noncontextual.playerecho.world;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

public final class DeploymentRod {
    public static final String BINDING = "playerecho_pearl_rod";
    public static final String CANNON = "playerecho_pearl_cannon";

    private DeploymentRod() {}

    public static String binding(ItemStack stack) {
        if (!stack.is(Items.FISHING_ROD)) return "";
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getStringOr(BINDING, "");
    }

    public static boolean marked(ItemStack stack) {
        return !binding(stack).isEmpty() || stack.is(Items.FISHING_ROD)
                && stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getBooleanOr(CANNON, false);
    }

    public static boolean containsBound(ItemStack stack) {
        return !binding(stack).isEmpty() || SupplyMarks.box(stack) && SupplyMarks.boxContentsCopy(stack).stream().anyMatch(item -> !binding(item).isEmpty());
    }
}
