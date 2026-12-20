package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.dev.PvpSpar;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.GameType;
import java.util.List;

public class SparStartGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_spar_start", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void acSparStartCommands(GameTestHelper ctx) {
        int[] phase = {0}, changed = {0};
        ServerPlayer[] bot = {null};
        LeaderPanelGameTests.run(ctx, "gt_spar_start", (player, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            try {
                if (phase[0] == 0) {
                    dirty(player);
                    run(player, "playerecho dev spar unknown");
                    unchanged(ctx, player);
                    player.gameMode.changeGameModeForPlayer(GameType.CREATIVE);
                    run(player, "playerecho dev spar player preset:null:soldier kit mctiers smp tier 3");
                    unchanged(ctx, player);
                    player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
                    run(player, "playerecho dev spar player preset:null:soldier kit mctiers smp tier 3");
                    unchanged(ctx, player);
                    phase[0] = 1;
                    return false;
                }
                if (phase[0] == 1 || phase[0] == 4) {
                    bot[0] = server.getPlayerList().getPlayers().stream()
                            .filter(p -> NullArmy.unitOf(p) != null && NullArmy.unitOf(p).standalone()).findFirst().orElse(null);
                    if (!player.getMainHandItem().is(Items.NETHERITE_SWORD) && !player.getMainHandItem().is(Items.DIAMOND_SWORD)) return false;
                    ctx.assertTrue(bot[0] != null, "actual spar bot joined before replacing kit");
                    full(ctx, player); full(ctx, bot[0]);
                    if (phase[0] == 1) {
                        for (var p : List.of(player, bot[0])) {
                            ctx.assertTrue(p.hasEffect(MobEffects.STRENGTH) && p.getEffect(MobEffects.STRENGTH).getAmplifier() == 1, "kit strength II on both sides");
                            ctx.assertTrue(p.hasEffect(MobEffects.SPEED) && p.getEffect(MobEffects.SPEED).getAmplifier() == 1, "kit speed II on both sides");
                            ctx.assertTrue(p.hasEffect(MobEffects.FIRE_RESISTANCE), "SMP kit fire resistance");
                        }
                        player.setHealth(3);
                        player.getInventory().setItem(0, ItemStack.EMPTY);
                        changed[0] = tick;
                        phase[0] = 2;
                    } else {
                        ctx.assertTrue(player.getActiveEffects().isEmpty() && bot[0].getActiveEffects().isEmpty(), "sword kit clears the previous buffs for both sides");
                        run(player, "playerecho dev spar stop");
                        return true;
                    }
                    return false;
                }
                if (phase[0] == 2 && tick - changed[0] >= 2) {
                    ctx.assertTrue(player.getHealth() < player.getMaxHealth() && player.getInventory().getItem(0).isEmpty(), "no repeated healing or kit refill during the round");
                    run(player, "playerecho dev spar stop");
                    phase[0] = 3;
                }
                if (phase[0] == 3 && (bot[0] == null || server.getPlayerList().getPlayer(bot[0].getUUID()) == null)) {
                    dirty(player);
                    run(player, "playerecho dev spar player preset:null:soldier kit mctiers sword tier 3");
                    unchanged(ctx, player);
                    phase[0] = 4;
                }
                return false;
            } catch (RuntimeException ex) {
                run(player, "playerecho dev spar stop");
                throw ex;
            }
        });
    }

    /** wins 2：赢一回合后换新对手、双方回原位、重发 Kit；再赢一回合就结束，不再生成 */
    @GameTest(environment = "fakesoldiers-gametest:ac_spar_rounds", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void sparGoesOnUntilSomeoneHasWonEnoughRounds(GameTestHelper ctx) {
        int[] round = {0}, ended = {0};
        java.util.UUID[] last = {null};
        net.minecraft.world.phys.Vec3[] home = {null};
        LeaderPanelGameTests.run(ctx, "gt_spar_rounds", (player, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            try {
                if (round[0] == 0) {
                    dirty(player);
                    home[0] = player.position();
                    run(player, "playerecho dev spar player preset:null:soldier wins 2 kit mctiers sword tier t3");
                    round[0] = 1;
                    return false;
                }
                var bot = server.getPlayerList().getPlayers().stream()
                        .filter(p -> NullArmy.unitOf(p) != null && NullArmy.unitOf(p).standalone() && p.isAlive()).findFirst().orElse(null);
                if (round[0] == 3) {
                    if (tick - ended[0] < 200) return false;
                    ctx.assertTrue(bot == null, "two wins end the match: no third opponent");
                    return true;
                }
                if (bot == null || bot.getUUID().equals(last[0]) || !player.getMainHandItem().is(Items.DIAMOND_SWORD) && !player.getMainHandItem().is(Items.NETHERITE_SWORD)) return false;
                full(ctx, player);
                ctx.assertTrue(player.position().distanceTo(home[0]) < 3, "the round starts where the match started: " + player.position() + " vs " + home[0]);
                last[0] = bot.getUUID();
                bot.hurtServer(bot.level(), bot.level().damageSources().genericKill(), Float.MAX_VALUE);
                player.teleportTo(player.getX() - 5, player.getY(), player.getZ());
                dirty(player);
                ended[0] = tick;
                round[0]++;
                return false;
            } catch (RuntimeException ex) {
                run(player, "playerecho dev spar stop");
                throw ex;
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_spar_buffs", structure = "fakesoldiers-gametest:arena", maxTicks = 100)
    public void acSparKitBuffContents(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_spar_buffs", (player, tick) -> {
            if (tick < 3) return false;
            var box = new ItemStack(Items.SHULKER_BOX);
            box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(
                    PotionContents.createItemStack(Items.SPLASH_POTION, Potions.LONG_STRENGTH),
                    PotionContents.createItemStack(Items.SPLASH_POTION, Potions.STRONG_STRENGTH),
                    PotionContents.createItemStack(Items.POTION, Potions.LONG_SWIFTNESS),
                    PotionContents.createItemStack(Items.SPLASH_POTION, Potions.POISON),
                    PotionContents.createItemStack(Items.SPLASH_POTION, Potions.STRONG_HEALING))));
            var kit = List.of(box, PotionContents.createItemStack(Items.SPLASH_POTION, Potions.SWIFTNESS));
            var before = box.copy();
            dirty(player);
            PvpSpar.prepare(player, kit);
            full(ctx, player);
            ctx.assertTrue(player.getActiveEffects().size() == 2 && !player.hasEffect(MobEffects.POISON), "only positive timed potion buffs, no instant healing effect");
            ctx.assertTrue(player.getEffect(MobEffects.STRENGTH).getAmplifier() == 1, "strongest kit buff wins across box contents");
            ctx.assertTrue(player.getEffect(MobEffects.SPEED).getDuration() == Potions.LONG_SWIFTNESS.value().getEffects().getFirst().getDuration(), "same-level buff uses the longer kit duration");
            ctx.assertTrue(ItemStack.isSameItemSameComponents(before, box) && box.getCount() == before.getCount(), "buff initialization consumes no kit potions");
            // Pending old exhaustion must not immediately drain the newly filled saturation.
            player.getFoodData().tick(player);
            ctx.assertTrue(player.getFoodData().getSaturationLevel() == 20, "old exhaustion cleared");
            return true;
        });
    }

    private static void run(ServerPlayer player, String command) {
        CommandGameTests.run(CommandGameTests.asOp(player), command);
    }

    private static void dirty(ServerPlayer player) {
        player.getInventory().clearContent();
        player.getInventory().setSelectedSlot(0);
        player.getInventory().setItem(0, new ItemStack(Items.DIRT));
        player.setHealth(4);
        player.setAbsorptionAmount(7);
        player.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, 1200));
        player.addEffect(new MobEffectInstance(MobEffects.STRENGTH, 1200, 3));
        player.getFoodData().setFoodLevel(5);
        player.getFoodData().setSaturation(0);
        player.getFoodData().addExhaustion(30);
    }

    private static void unchanged(GameTestHelper ctx, ServerPlayer player) {
        ctx.assertTrue(player.getMainHandItem().is(Items.DIRT) && player.getHealth() == 4 && player.hasEffect(MobEffects.BLINDNESS), "rejected/waiting startup does not replace the player's kit or state");
    }

    private static void full(GameTestHelper ctx, ServerPlayer player) {
        ctx.assertTrue(player.getHealth() == player.getMaxHealth() && player.getAbsorptionAmount() == 0 && !player.hasEffect(MobEffects.BLINDNESS), "fresh health and no stale effects");
        ctx.assertTrue(player.getFoodData().getFoodLevel() == 20 && player.getFoodData().getSaturationLevel() == 20, "full food and saturation");
    }
}
