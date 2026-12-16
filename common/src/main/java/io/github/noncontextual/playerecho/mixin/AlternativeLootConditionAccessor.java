package io.github.noncontextual.playerecho.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;
import net.minecraft.world.level.storage.loot.predicates.CompositeLootItemCondition;
import net.minecraft.world.level.storage.loot.predicates.LootItemCondition;

/** InvPrint.protectionCacheable 查附魔保护条件的组成（all_of / any_of 的子条件） */
@Mixin(CompositeLootItemCondition.class)
public interface AlternativeLootConditionAccessor {
    @Accessor("terms")
    List<LootItemCondition> playerecho$terms();
}
