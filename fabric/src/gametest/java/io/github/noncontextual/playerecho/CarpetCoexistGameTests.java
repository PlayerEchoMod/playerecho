package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import net.minecraft.core.UUIDUtil;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.world.CarpetFall;
import io.github.noncontextual.playerecho.bot.Bots;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** p2 §3.6 / §3.9 CarpetCoexist：地图 Carpet 假人照旧被认出、不被兵的送走逻辑误杀，carpetFakeFall 只作用于它 */
public class CarpetCoexistGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_carpet_coexist_dismiss", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void ac_carpet_coexist_dismiss(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        SoldierGameTests.reset(ctx, 9811);
        SoldierGameTests.arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        String map = "gt_cc_map";
        GtBots.spawnCarpet(ctx, map, UUIDUtil.createOfflinePlayerUUID(map), new Vec3(4.5, 1, 4.5), 0);
        SoldierGameTests.spawn(ctx, new Vec3(12.5, 1, 12.5), 0, TroopFixture.SOLDIER, null);
        int[] stage = {0};
        long[] at = {0};
        ctx.failIfEver(() -> {
            ServerPlayer fake = server.getPlayerList().getPlayerByName(map);
            ctx.assertTrue(fake != null, "the map Carpet fake must stay online");
            if (stage[0] == 0) {
                ServerPlayer unit = SoldierGameTests.unit(ctx);
                if (unit == null) return;
                ctx.assertTrue(Bots.carpetFake(fake) && !Bots.ours(fake) && Bots.serverSide(fake) && CarpetFall.uncontrolled(fake),
                        "a /player spawn fake is a Carpet fake, not ours: " + fake.getClass().getName());
                ctx.assertTrue(Bots.ours(unit) && !Bots.carpetFake(unit) && NullArmy.unitOf(fake) == null, "the soldier is a BotPlayer and the fake is no unit");
                Bots.despawn(fake);
                ctx.assertTrue(Dismissal.dismissWhere(server, q -> ctx.getBounds().inflate(4).contains(q.position())) == 1, "only the soldier is dismissed, the map fake is no unit");
                at[0] = ctx.getTick();
                stage[0] = 1;
                return;
            }
            if (ctx.getTick() - at[0] < 5) return;
            ctx.assertTrue(SoldierGameTests.unit(ctx) == null, "the dismissed soldier left");
            SoldierGameTests.log("AC-CARPET-COEXIST: map fake %s survived Bots.despawn and dismissAll", fake.getClass().getName());
            GtBots.kill(server, map);
            ctx.succeed();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_carpet_coexist_fall", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void ac_carpet_coexist_fall(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        CritFixGameTests.floor(ctx);
        MinecraftServer server = ctx.getLevel().getServer();
        boolean old = CarpetFall.fakeFall();
        CarpetFall.set(server, true);
        String map = "gt_cc_fall_map", bot = "gt_cc_fall_bot";
        GtBots.spawnCarpet(ctx, map, UUIDUtil.createOfflinePlayerUUID(map), new Vec3(5.5, 6, 12.5), 0);
        GtBots.spawn(server, bot, ctx.absoluteVec(new Vec3(12.5, 6, 12.5)), 0, 0, ctx.getLevel().dimension().identifier());
        double[] peak = {0, 0};
        ctx.failIfEver(() -> {
            var pm = server.getPlayerList();
            ServerPlayer m = pm.getPlayerByName(map), b = pm.getPlayerByName(bot);
            if (m == null || b == null) return;
            ctx.assertTrue(Bots.carpetFake(m) && Bots.ours(b) && BotInput.active(b) == null, "one uncontrolled fake of each kind");
            peak[0] = Math.max(peak[0], m.fallDistance);
            peak[1] = Math.max(peak[1], b.fallDistance);
            if (!(m.onGround() && b.onGround() && ctx.getTick() > 20)) return;
            SoldierGameTests.log("AC-CARPET-COEXIST fall: peak fallDistance map fake %.3f, BotPlayer %.3f", peak[0], peak[1]);
            CarpetFall.set(server, old);
            GtBots.kill(server, map);
            GtBots.kill(server, bot);
            ctx.assertTrue(peak[0] > 3, "carpetFakeFall still acts on the map Carpet fake: " + peak[0]);
            ctx.assertTrue(peak[1] == 0, "carpetFakeFall leaves the BotPlayer alone: " + peak[1]);
            ctx.succeed();
        });
    }
}
