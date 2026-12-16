package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.PortalFollow;
import io.github.noncontextual.playerecho.unit.UnitRank;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.platform.Hooks;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Return a living unit to staging only after vanilla has completed its totem resurrection. */
public final class TotemRecall {
    private record Pending(ServerPlayer body, BotUnit unit, String squadIdentity) {}
    private static final Map<UUID, Pending> PENDING = new LinkedHashMap<>();

    private TotemRecall() {}

    private static java.util.function.Predicate<String> devAbility = key -> false;

    private static java.util.function.Predicate<LeaderArmy> jamato = army -> false;

    public static void register(java.util.function.Predicate<String> enabled, java.util.function.Predicate<LeaderArmy> recall) {
        jamato = recall;
        devAbility = enabled;
        Hooks.TICK_END.register(TotemRecall::flush);
    }

    public static void consumed(ServerPlayer player, ItemStack used) {
        if (!troopTotem(used)) return;
        BotUnit unit = NullArmy.unitOf(player);
        Squad squad = enabledSquad(player, unit);
        if (squad != null && !hasReserve(player)) PENDING.put(player.getUUID(), new Pending(player, unit, squad.identity));
    }

    private static Squad enabledSquad(ServerPlayer player, BotUnit unit) {
        if (unit == null || unit.standalone() || unit.command.held() || EquipmentEscrow.held(player)) return null;
        // 兵自己那支军队的编队开关；这个阵营没有滞留图腾这项能力（阵营文件 abilities）就没有这件事
        LeaderArmy army = LeaderArmy.ofUnit(unit);
        if (!available(army) || !eligible(unit.rank, unit.spec.placement(), army.faction)) return null;
        Integer n = army.members.get(player.getName().getString().toLowerCase(java.util.Locale.ROOT));
        return n != null && army.squads[n].totemRecall ? army.squads[n] : null;
    }

    public static boolean available(LeaderArmy army) {
        return army.allowsSkill("totemRecall")
                && (!army.skillEra().devGated("totemRecall") || jamato.test(army)
                    || devAbility.test("totemRecall"));
    }

    /** 信物触发后本就留场的位（阵营文件 survivesToken，AC-STAGING-TOTEM-2）开着编队开关也不召回 */
    public static boolean eligible(UnitRank rank, io.github.noncontextual.playerecho.unit.Placement seat, String faction) {
        return !rank.wraith() && !seat.standalone() && (seat.troop() || seat.account() != null && !seat.auxiliary())
                && !seat.survivesToken(faction);
    }

    // Count direct reserves after vanilla consumes the item; boxed reserves do not delay recall (P-89).
    private static boolean hasReserve(ServerPlayer player) {
        return troopTotem(player.getOffhandItem()) || player.getInventory().getNonEquipmentItems().stream().anyMatch(TotemRecall::troopTotem);
    }

    private static boolean troopTotem(ItemStack stack) {
        return stack.is(Items.TOTEM_OF_UNDYING) && !Tokens.isToken(stack);
    }

    private static void flush(MinecraftServer server) {
        if (PENDING.isEmpty()) return;
        var batch = new ArrayList<>(PENDING.values());
        PENDING.clear();
        for (Pending request : batch) {
            ServerPlayer player = request.body();
            BotUnit unit = request.unit();
            if (server.getPlayerList().getPlayer(player.getUUID()) != player || !player.isAlive() || NullArmy.unitOf(player) != unit) continue;
            Squad squad = enabledSquad(player, unit);
            if (squad == null || !squad.identity.equals(request.squadIdentity())) continue;
            UUID owner = NullArmy.obeyed(unit);
            var leader = owner == null ? null : server.getPlayerList().getPlayer(owner);
            if (!Staging.returnToPlatform(player, leader == null ? player : leader)) continue;
            restore(player, unit);
        }
    }

    static void restore(ServerPlayer player, BotUnit unit) {
        Staging.hold(player);
        unit.command.hold(true);
        PortalFollow.returnedToStaging(player);
        unit.relocated(player);
        unit.shadow.returnedToStaging();
        unit.endStealthStance();
        player.releaseUsingItem();
        player.stopFallFlying();
        player.setDeltaMovement(Vec3.ZERO);
        player.fallDistance = 0;
        player.resetCurrentImpulseContext();
        for (var pearl : new ArrayList<>(player.getEnderPearls())) pearl.discard();
        player.getEnderPearls().clear();
        player.removeAllEffects();
        player.setAbsorptionAmount(0);
        player.clearFire();
        player.setAirSupply(player.getMaxAirSupply());
        unit.equipment.reissue(player);
        player.setHealth(player.getMaxHealth());
        player.getFoodData().setFoodLevel(20);
        player.getFoodData().setSaturation(5);
    }

    /** 停服后（STOPPED），RuntimeState 按登记顺序调（AG1128 R6 S-T1） */
    public static void runtimeStopped(net.minecraft.server.MinecraftServer server) {
        PENDING.clear();
    }
}
