package io.github.noncontextual.playerecho.kits;

import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.storage.loot.functions.CopyComponentsFunction;
import net.minecraft.world.level.storage.loot.functions.LootItemFunction;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;

/**
 * Keep opaque item data on the native shulker drop, alongside vanilla's copied name and contents; the ender chest supply needs the same on its silk-touch drop.
 * The platform layer applies {@link #function()} to the built-in tables {@link #target} accepts.
 */
public final class ShulkerDrops {
    private ShulkerDrops() {}

    public static boolean target(Identifier id) {
        return id.getNamespace().equals("minecraft")
                && (id.getPath().equals("blocks/shulker_box") || id.getPath().equals("blocks/ender_chest") || id.getPath().startsWith("blocks/") && id.getPath().endsWith("_shulker_box"));
    }

    public static LootItemFunction.Builder function() {
        return CopyComponentsFunction.copyComponentsFromBlockEntity(LootContextParams.BLOCK_ENTITY).include(DataComponents.CUSTOM_DATA);
    }
}
