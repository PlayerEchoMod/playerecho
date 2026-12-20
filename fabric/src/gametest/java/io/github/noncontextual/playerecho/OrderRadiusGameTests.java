package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.NullArmy;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 移动指令的半径：①区域带坐标、半径 0：走到那里再站住，领袖走开不跟；②跟随半径 12：领袖走开 8 格不跟上去，再走开 20 格才跟；
 * ③跟随半径 12 时不打离领袖 20 格的敌人，半径 64 时打
 */
public class OrderRadiusGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_order_radius", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void ordersHonourTheRadius(GameTestHelper ctx) {
        var server = ctx.getLevel().getServer();
        int[] stage = {0};
        long[] mark = {0};
        LivingEntity[] husk = {null};
        LeaderOrderGameTests.army(ctx, 121901, "gt_radius_lead", 4, (p, t) -> {
            long dt = t - mark[0];
            switch (stage[0]) {
                case 0 -> {
                    if (t < 40) return false;
                    Vec3 post = ctx.absoluteVec(new Vec3(20.5, 1, 45.5));
                    say(ctx, p, String.format(Locale.ROOT, "area %.1f %.1f %.1f 0 @all", post.x, post.y, post.z));
                }
                case 1 -> {
                    double far = farthest(server, ctx.absoluteVec(new Vec3(20.5, 1, 45.5)));
                    if (far > 6 && dt < 600) return false;
                    ctx.assertTrue(far <= 6, "area 0 with a point: farthest soldier " + far + " after " + dt);
                    say(ctx, p, "follow radius 12 @all");
                }
                case 2 -> {
                    if (farthest(server, p.position()) > 8 && dt < 900) return false;
                    if (dt < 200) return false;
                    ctx.assertTrue(farthest(server, p.position()) <= 8, "follow radius 12: did not come to the leader");
                    move(p, 0, 8);
                }
                case 3 -> {
                    if (dt < 200) return false;
                    double near = nearest(server, p.position());
                    ctx.assertTrue(near >= 2.5, "leader moved 8 blocks inside radius 12, a soldier walked up to " + near);
                    move(p, 0, 20);
                }
                case 4 -> {
                    double far = farthest(server, p.position());
                    if (far > 13 && dt < 400) return false;
                    ctx.assertTrue(far <= 13, "leader left the radius: farthest soldier " + far);
                    husk[0] = LeaderOrderGameTests.calm(ctx, EntityType.HUSK, ctx.relativeVec(p.position().add(-20, 0, 0)));
                    husk[0].setHealth(husk[0].getMaxHealth());
                }
                case 5 -> {
                    ctx.assertTrue(targeting(husk[0]).isEmpty(), "radius 12 but fighting 20 blocks out: " + targeting(husk[0]));
                    if (dt < 200) return false;
                    say(ctx, p, "follow radius 64 @all");
                }
                case 6 -> {
                    boolean fought = !targeting(husk[0]).isEmpty() || husk[0].getHealth() < husk[0].getMaxHealth();
                    if (!fought && dt < 300) return false;
                    ctx.assertTrue(fought, "control: radius 64 should let them fight at 20 blocks");
                    husk[0].discard();
                    return true;
                }
            }
            SoldierGameTests.log("AC-ORDER-RADIUS stage %d after %d ticks, near %.1f far %.1f", stage[0], dt, nearest(server, p.position()), farthest(server, p.position()));
            stage[0]++;
            mark[0] = t;
            return false;
        });
    }

    private static void say(GameTestHelper ctx, ServerPlayer p, String order) {
        var r = LeaderOrderGameTests.say(p, "playerecho army order " + order);
        ctx.assertTrue(r.result() == 1, order + ": " + r.text());
    }

    private static void move(ServerPlayer p, double dx, double dz) {
        p.teleportTo(p.getX() + dx, p.getY(), p.getZ() + dz);
    }

    private static double farthest(net.minecraft.server.MinecraftServer server, Vec3 at) {
        return LeaderOrderGameTests.units(server).stream().mapToDouble(q -> LeaderOrderGameTests.horiz(q.position(), at)).max().orElse(99);
    }

    private static double nearest(net.minecraft.server.MinecraftServer server, Vec3 at) {
        return LeaderOrderGameTests.units(server).stream().mapToDouble(q -> LeaderOrderGameTests.horiz(q.position(), at)).min().orElse(0);
    }

    private static List<String> targeting(LivingEntity e) {
        List<String> out = new ArrayList<>();
        for (var u : NullArmy.soldiers()) if (u.target == e) out.add(u.id.toString());
        return out;
    }
}
