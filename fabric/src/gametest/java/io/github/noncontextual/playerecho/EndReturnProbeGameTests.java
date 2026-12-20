package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

/**
 * 群友 11-05 报告：打死末影龙后从末地返回门回来，兵「像指令丢了一样一动不动」、遣散不掉、/kill 后 AI 也没了。
 * 兵进末地 → 站上末地传送门方块被原版送回主世界。修前（11-05 实测）：实体移出世界后卡在末地、仍在玩家列表、模组把它当成离队删出名单，
 * 遣散 0 名。验收：120 tick 内回到主世界、仍是 BotPlayer、仍是 NullArmy 的兵；遣散 1 名后实体不在。过程照记 [END-RETURN] 行
 */
public class EndReturnProbeGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_end_return_probe", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void end_return_probe(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 7701);
        SoldierGameTests.arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        ServerLevel end = server.getLevel(Level.END);
        SoldierGameTests.spawn(ctx, new Vec3(8.5, 1, 8.5), 0, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        String[] name = {null};
        Object[] before = {null};
        int[] stage = {0}, at = {0};
        Vec3[] back = {null};
        ctx.failIfEver(() -> {
            int t = (int) ctx.getTick();
            if (bot[0] == null) {
                if ((bot[0] = SoldierGameTests.unit(ctx)) == null) return;
                name[0] = bot[0].getName().getString();
                before[0] = bot[0];
                SoldierGameTests.log("[END-RETURN] spawned %s class=%s", name[0], bot[0].getClass().getName());
            }
            ServerPlayer now = server.getPlayerList().getPlayerByName(name[0]);
            switch (stage[0]) {
                case 0 -> {
                    // 送进末地：主岛外一块自建平台，脚下放末地传送门方块（原版在末地踩到它 = 返回主世界）
                    BlockPos base = new BlockPos(200, 64, 200);
                    for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) end.setBlockAndUpdate(base.offset(dx, -1, dz), Blocks.OBSIDIAN.defaultBlockState());
                    server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
                            "execute in minecraft:the_end run tp " + name[0] + " 200.5 64 200.5");
                    stage[0] = 1; at[0] = t;
                }
                case 1 -> {
                    if (t - at[0] < 40) return;
                    SoldierGameTests.log("[END-RETURN] in end? world=%s class=%s sameObject=%s unit=%s",
                            now == null ? "-" : now.level().dimension().identifier(), now == null ? "-" : now.getClass().getName(),
                            now == before[0], now != null && NullArmy.unitOf(now) != null);
                    end.setBlockAndUpdate(new BlockPos(201, 64, 200), Blocks.END_PORTAL.defaultBlockState());
                    server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
                            "execute in minecraft:the_end run tp " + name[0] + " 201.5 64 200.5");
                    stage[0] = 2; at[0] = t;
                }
                case 2 -> {
                    if ((t - at[0]) % 20 == 0 || t - at[0] == 5 || t - at[0] == 40 || t - at[0] == 120)
                        SoldierGameTests.log("[END-RETURN] t+%d present=%s world=%s class=%s sameObject=%s removed=%s unit=%s pos=%s",
                                t - at[0], now != null, now == null ? "-" : now.level().dimension().identifier(),
                                now == null ? "-" : now.getClass().getName(), now == before[0], now != null && now.isRemoved(),
                                now != null && NullArmy.unitOf(now) != null, now == null ? "-" : now.position());
                    if (t - at[0] < 120) return;
                    ctx.assertTrue(now != null && !now.isRemoved() && now.level().dimension() == Level.OVERWORLD,
                            "END-RETURN: the unit did not come back to the overworld (" + (now == null ? "gone" : now.level().dimension().identifier() + " removed=" + now.isRemoved()) + ")");
                    ctx.assertTrue(io.github.noncontextual.playerecho.bot.Bots.ours(now) && now.getUUID().equals(((ServerPlayer) before[0]).getUUID()), "END-RETURN: the respawned body is not a BotPlayer with the same UUID: " + now.getClass().getName());
                    ctx.assertTrue(NullArmy.unitOf(now) != null, "END-RETURN: the respawned body is no longer a NullArmy unit");
                    back[0] = now.position();
                    // 回来以后叫它走：命令跟随一个点（没有首领时用召回的方式，记录 200 tick 内的位移）
                    stage[0] = 3; at[0] = t;
                }
                case 3 -> {
                    if (t - at[0] < 200) return;
                    Vec3 p = now == null ? null : now.position();
                    SoldierGameTests.log("[END-RETURN] moved in 200 ticks: %s (from %s to %s)",
                            back[0] == null || p == null ? "-" : String.format("%.2f", p.distanceTo(back[0])), back[0], p);
                    // 夹具的兵没有首领、不在编队里，按编队遣散本来就选不到它；按名字遣散这一名
                    String r = "dismissed " + Dismissal.dismissWhere(server, pl -> pl.getName().getString().equals(name[0]));
                    stage[0] = 4; at[0] = t;
                    SoldierGameTests.log("[END-RETURN] withdraw -> %s", r);
                }
                case 4 -> {
                    if (t - at[0] < 40) return;
                    SoldierGameTests.log("[END-RETURN] after withdraw: present=%s class=%s unit=%s",
                            now != null, now == null ? "-" : now.getClass().getName(), now != null && NullArmy.unitOf(now) != null);
                    boolean still = now != null;
                    if (still) server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), "kill " + name[0]);
                    ctx.assertTrue(!still, "END-RETURN: the unit is still present after being dismissed");
                    ctx.succeed();
                }
                default -> {}
            }
        });
    }
}
