package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.input.BotInput;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.Vec3;

/** p2 §3.9 BotPhysics：BotPlayer 无输入时 zza / xxa 每 tick 归零、被打的击退留在服务端、服务端跑 travel、兵驾驶的载具由服务端模拟 */
public class BotPhysicsGameTests {
    private static ServerPlayer spawn(GameTestHelper ctx, String name, Vec3 rel, float yaw) {
        return GtBots.spawn(ctx.getLevel().getServer(), name, ctx.absoluteVec(rel), yaw, 0, ctx.getLevel().dimension().identifier());
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_bot_phys_idle", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_bot_phys_idle(GameTestHelper ctx) {
        CritFixGameTests.floor(ctx);
        MinecraftServer server = ctx.getLevel().getServer();
        String name = "gt_bp_idle";
        ServerPlayer p = spawn(ctx, name, new Vec3(8.5, 1, 12.5), 0);
        int[] checked = {0};
        Vec3[] from = {null};
        ctx.failIfEver(() -> {
            if (ctx.getTick() < 5) return;
            ctx.assertTrue(BotInput.active(p) == null, "no input layer on the fixture");
            if (from[0] == null) from[0] = p.position();
            else {
                ctx.assertTrue(p.zza == 0 && p.xxa == 0, "stale movement input survived a tick: zza " + p.zza + " xxa " + p.xxa);
                checked[0]++;
            }
            p.zza = 1;
            p.xxa = 1;
            if (checked[0] < 20) return;
            double moved = p.position().distanceTo(from[0]);
            ctx.assertTrue(moved < 0.05, "an idle bot drifted " + moved);
            SoldierGameTests.log("AC-BOT-PHYS idle: zza/xxa cleared %d ticks in a row, drift %.4f", checked[0], moved);
            GtBots.kill(server, name);
            ctx.succeed();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_bot_phys_knockback", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_bot_phys_knockback(GameTestHelper ctx) {
        CritFixGameTests.floor(ctx);
        MinecraftServer server = ctx.getLevel().getServer();
        String a = "gt_bp_kb_a", t = "gt_bp_kb_t";
        ServerPlayer attacker = spawn(ctx, a, new Vec3(8.5, 1, 12.5), -90);
        ServerPlayer target = spawn(ctx, t, new Vec3(9.7, 1, 12.5), 90);
        ItemStack stick = new ItemStack(Items.STICK);
        stick.enchant(ctx.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.KNOCKBACK), 2);
        attacker.setItemInHand(InteractionHand.MAIN_HAND, stick);
        ctx.failIfEver(() -> {
            if (ctx.getTick() < 30) return;
            for (ServerPlayer p : new ServerPlayer[]{attacker, target})
                if (!p.connection.hasClientLoaded()) p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
            target.setDeltaMovement(Vec3.ZERO);
            attacker.attack(target);
            Vec3 v = target.getDeltaMovement();
            double h = v.horizontalDistance();
            SoldierGameTests.log("AC-BOT-PHYS knockback: target velocity after the hit %s (horizontal %.3f), hurtMarked %s", v, h, target.hurtMarked);
            ctx.assertTrue(target.getHealth() < target.getMaxHealth(), "the hit landed");
            ctx.assertTrue(h > 0.3 && v.x > 0, "the knockback stays on the server body instead of being restored: " + v);
            GtBots.kill(server, a);
            GtBots.kill(server, t);
            ctx.succeed();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_bot_phys_travel", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_bot_phys_travel(GameTestHelper ctx) {
        CritFixGameTests.floor(ctx);
        MinecraftServer server = ctx.getLevel().getServer();
        String name = "gt_bp_travel";
        ServerPlayer p = spawn(ctx, name, new Vec3(4.5, 5, 12.5), 0);
        var boat = EntityType.OAK_BOAT.create(ctx.getLevel(), EntitySpawnReason.COMMAND);
        boat.snapTo(ctx.absoluteVec(new Vec3(14.5, 1, 12.5)));
        ctx.getLevel().addFreshEntity(boat);
        double[] y0 = {p.getY()};
        int[] stage = {0};
        ctx.failIfEver(() -> {
            if (stage[0] == 0) {
                if (!p.onGround()) return;
                ctx.assertTrue(y0[0] - p.getY() > 3.5, "gravity ran on the server: fell " + (y0[0] - p.getY()));
                p.setDeltaMovement(0.6, 0, 0);
                y0[0] = p.getX();
                stage[0] = 1;
                return;
            }
            if (stage[0] == 1) {
                double pushed = p.getX() - y0[0];
                ctx.assertTrue(pushed > 0.2, "a pushed bot moved on the server: " + pushed);
                ctx.assertTrue(p.startRiding(boat, true, true) && boat.getControllingPassenger() == p, "the bot boards the boat");
                ctx.assertTrue(boat.isLocalInstanceAuthoritative(), "a boat the bot drives is simulated on the server");
                ctx.assertTrue(!p.isLocalInstanceAuthoritative(), "the bot itself stays non-authoritative, like Carpet's fake player");
                SoldierGameTests.log("AC-BOT-PHYS travel: pushed %.3f blocks along x in one server tick; bot-driven boat is server-simulated", pushed);
                p.stopRiding();
                boat.discard();
                GtBots.kill(server, name);
                ctx.succeed();
            }
        });
    }
}
