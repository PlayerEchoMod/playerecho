package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.PackFixture;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.boss.JamatoBoss;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.phys.Vec3;

/** protocols_1217 §6 导入即用：示例包 harbor（testFixtures/resources/datapacks/harbor）加载后，按领袖别名召唤，领袖上线、军队是数据包军队 */
public final class DatapackGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_bot_command", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void harborPackSummonsItsLeaderByAlias(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        var problems = PackFixture.load("harbor");
        ctx.assertTrue(problems.isEmpty(), "harbor pack loads: " + problems);
        var kind = JamatoBoss.resolve("Harbor");
        ctx.assertTrue(kind != null && kind.id().equals("harborcaptain"), "alias Harbor resolves to the harbor leader: " + (kind == null ? null : kind.id()));
        Vec3 at = ctx.absoluteVec(new Vec3(12.5, 1, 12.5));
        var src = server.createCommandSourceStack().withLevel(ctx.getLevel()).withPosition(at);
        String[] said = {""};
        boolean ok = kind.summon(src, at, null, m -> said[0] = m);
        ctx.assertTrue(ok, "summon Harbor: " + said[0]);
        ctx.succeedWhen(() -> {
            var leader = server.getPlayerList().getPlayerByName("HarborCaptain");
            ctx.assertTrue(leader != null, "HarborCaptain is online");
            var spec = BossSummons.spec("harborcaptain");
            ctx.assertTrue(spec != null && "harbor:port".equals(spec.army()), "summon plan belongs to harbor:port");
            BossSummons.remove("harborcaptain", server);
            PackFixture.clear();
        });
    }
}
