package io.github.noncontextual.playerecho.mixin;

import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemCooldowns;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

@Mixin(ItemCooldowns.class)
public interface ItemCooldownsAccessor {
    @Accessor("tickCount") int playerecho$tickCount();
    @Accessor("cooldowns") Map<Identifier, Entry> playerecho$cooldowns();

    @Mixin(targets = "net.minecraft.world.item.ItemCooldowns$CooldownInstance")
    interface Entry {
        @Accessor("endTime") int playerecho$endTime();
    }
}
