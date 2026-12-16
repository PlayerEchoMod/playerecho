package io.github.noncontextual.playerecho.kits;

import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.weapons.MobOrbital;
import io.github.noncontextual.playerecho.world.DeploymentRod;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

/** design/army_model.md §4.3 */
public final class ArmyToolItem {
    public static final String KEY = "army";

    private ArmyToolItem() {}

    public static boolean isTool(ItemStack s) {
        return !s.isEmpty() && (SpokeSupplies.markedHorn(s) || DeploymentRod.marked(s) || MobOrbital.isRod(s));
    }

    /** 这件工具是哪支军队的；没有标记 = NULL 军 */
    public static String army(ItemStack tool) {
        CustomData data = tool.get(DataComponents.CUSTOM_DATA);
        return data == null ? ContentRegistry.NULL : data.copyTag().getStringOr(KEY, ContentRegistry.NULL);
    }

    /** 发工具时写标记（领首领 kit、特殊物品页）；NULL 军不写键 */
    public static ItemStack tag(ItemStack tool, String army) {
        if (ContentRegistry.NULL.equals(army)) return tool;
        var nbt = tool.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        nbt.putString(KEY, army);
        tool.set(DataComponents.CUSTOM_DATA, CustomData.of(nbt));
        return tool;
    }
}
