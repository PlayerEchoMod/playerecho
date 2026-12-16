package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.bot.BotListener;
import io.github.noncontextual.playerecho.bot.BotPlayer;
import io.github.noncontextual.playerecho.bot.Bots;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Files;
import java.util.UUID;

/** p2 §3.9 BotLifecycle：BotPlayer 同步上线、死亡即下线并存档、同 UUID 再上线读回档（末地出口重生仍是 BotPlayer、UUID 不变由 EndReturnProbeGameTests 守：要受控兵，原地不动的裸 BotPlayer 和 Carpet 假人一样不触发门） */
public class BotLifecycleGameTests {
    private static ServerPlayer spawn(GameTestHelper ctx, String name, Vec3 rel) {
        return GtBots.spawn(ctx.getLevel().getServer(), name, ctx.absoluteVec(rel), 0, 0, ctx.getLevel().dimension().identifier());
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_bot_life_join_die", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_bot_life_join_die(GameTestHelper ctx) {
        CritFixGameTests.floor(ctx);
        MinecraftServer server = ctx.getLevel().getServer();
        String name = "gt_bl_join";
        ServerPlayer p = spawn(ctx, name, new Vec3(8.5, 1, 12.5));
        ctx.assertTrue(p instanceof BotPlayer && Bots.ours(p) && !Bots.carpetFake(p) && Bots.serverSide(p), "BotSpawner returns a BotPlayer: " + p);
        ctx.assertTrue(server.getPlayerList().getPlayerByName(name) == p && ctx.getLevel().getPlayerByUUID(p.getUUID()) == p, "online in the player list and the level on the spawn tick");
        ctx.assertTrue(p.connection instanceof BotListener, "fake listener installed: " + p.connection.getClass().getName());
        ctx.assertTrue(p.position().distanceTo(ctx.absoluteVec(new Vec3(8.5, 1, 12.5))) < 1e-6, "placed at the spawn point: " + p.position());
        UUID id = p.getUUID();
        var file = server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(id + ".dat");
        long[] diedAt = {-1};
        ctx.failIfEver(() -> {
            long t = ctx.getTick();
            if (diedAt[0] < 0) {
                if (t < 10) return;
                if (!p.connection.hasClientLoaded()) p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
                ctx.assertTrue(p.hurtServer(ctx.getLevel(), p.damageSources().genericKill(), Float.MAX_VALUE), "the lethal hit landed");
                ctx.assertTrue(server.getPlayerList().getPlayer(id) == p, "death leaves the list only at the next tick gap, as Carpet's kill did");
                diedAt[0] = t;
                return;
            }
            if (t - diedAt[0] < 2) return;
            ctx.assertTrue(server.getPlayerList().getPlayer(id) == null && p.isRemoved(), "a dead bot is gone from the player list");
            ctx.assertTrue(Files.exists(file), "playerdata written on logout: " + file);
            SoldierGameTests.log("AC-BOT-LIFE join/die: %s left %d ticks after death, playerdata %s", name, t - diedAt[0], file.getFileName());
            ctx.succeed();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_bot_life_relog", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_bot_life_relog(GameTestHelper ctx) {
        CritFixGameTests.floor(ctx);
        MinecraftServer server = ctx.getLevel().getServer();
        String name = "gt_bl_relog";
        ServerPlayer first = spawn(ctx, name, new Vec3(6.5, 1, 12.5));
        UUID id = first.getUUID();
        first.addTag("gt_bl_saved");
        GtBots.kill(server, name);
        int[] stage = {0};
        ctx.failIfEver(() -> {
            if (stage[0] == 0) {
                if (server.getPlayerList().getPlayer(id) != null) return;
                ServerPlayer again = spawn(ctx, name, new Vec3(10.5, 1, 12.5));
                ctx.assertTrue(again instanceof BotPlayer && again != first && again.getUUID().equals(id), "same offline UUID comes back as a new BotPlayer");
                ctx.assertTrue(again.getTags().contains("gt_bl_saved"), "playerdata read back: tags " + again.getTags());
                ctx.assertTrue(again.position().distanceTo(ctx.absoluteVec(new Vec3(10.5, 1, 12.5))) < 1e-6, "the new spawn point wins over the saved position: " + again.position());
                SoldierGameTests.log("AC-BOT-LIFE relog: %s tags %s", name, again.getTags());
                GtBots.kill(server, name);
                stage[0] = 1;
                return;
            }
            if (server.getPlayerList().getPlayer(id) == null) ctx.succeed();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_boss1130_void", structure = "fakesoldiers-gametest:arena", maxTicks = 40)
    public void anAbsorbingBotDiesOnceItCrossesTheNativeVoidDamageLine(GameTestHelper ctx) {
        var level = ctx.getLevel();
        var players = level.getServer().getPlayerList();
        var bot = spawn(ctx, "gt_boss30_void", new Vec3(8.5, 3, 12.5));
        var id = bot.getUUID();
        ctx.runAtTickTime(10, () -> {
            if (!bot.connection.hasClientLoaded()) bot.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
            bot.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 200, 3));
            bot.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 200, 1));
            bot.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.ENCHANTED_GOLDEN_APPLE, 64));
            bot.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
            bot.startUsingItem(InteractionHand.MAIN_HAND);
            ctx.assertTrue(bot.getAbsorptionAmount() == 16 && bot.isUsingItem(), "modifier and active use must be in place");
            bot.snapTo(bot.getX(), level.getMinY() - 63, bot.getZ());
            bot.checkBelowWorld();
            ctx.assertTrue(bot.isAlive(), "the build floor is not the lethal void boundary");
            bot.snapTo(bot.getX(), level.getMinY() - 65, bot.getZ());
            bot.checkBelowWorld();
        });
        ctx.runAtTickTime(14, () -> {
            ctx.assertTrue(players.getPlayer(id) == null && bot.isRemoved(), "the lethal void hit completes the Bot death lifecycle");
            ctx.succeed();
        });
    }
}
