package io.github.noncontextual.playerecho.boot;

import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.NullIds;
import io.github.noncontextual.playerecho.unit.SupplyJobs;
import io.github.noncontextual.playerecho.army.Tokens;
import com.mojang.authlib.GameProfile;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

final class KitBindings implements Kits.Host {
    @Override public boolean kitInUse(java.util.UUID owner, com.google.gson.JsonObject root, int no) {
        return io.github.noncontextual.playerecho.army.EntryStore.kitInUse(owner, root, no);
    }

    @Override public void retireSupplies(ServerPlayer player) { SupplyJobs.retire(player); }

    @Override public String tokenArmy(ItemStack stack) { return Tokens.validArmy(stack); }

    @Override public boolean isRegisteredUnit(ServerPlayer player) { return player.getTags().contains(NullArmy.TAG); }

    @Override public GameProfile personProfile(String name) { return NullIds.kitProfile(name); }

}
