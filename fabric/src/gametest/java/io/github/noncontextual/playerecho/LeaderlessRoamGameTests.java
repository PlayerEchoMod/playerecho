package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.brain.core.OrderView;
import io.github.noncontextual.playerecho.unit.BotUnit;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * LR1210（docs/design/leaderless_roam_1210.md，作者 12-10「死亡后跟随首领的 Bot 在首领的死亡地点附近可行动点自由活动」）：
 * 首领带 6 名跟随的兵到 (40, 40)，信物离身（没人带着 → 军队没有首领）后走开到 (70, 10)；600 tick 内兵按自由活动的视图在 (40, 40) 附近漫步
 * （离那里不超过本兵 free.roamRadius + 6、至少 4 名累计走了 ≥ 3 格、没人去追首领）；信物回到首领身上 10 tick 内全部回到跟随首领的视图。
 * 运行目录写 leaderless_roam.csv（每 20 tick 每兵的位置与视图）
 */
public class LeaderlessRoamGameTests {
    static final int N = 6, ROAM = 600;

    @GameTest(environment = "fakesoldiers-gametest:ac_leaderless_roam", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void followersRoamWhereTheLeaderWasLastSeen(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        List<String> names = new ArrayList<>();
        ItemStack[] token = {ItemStack.EMPTY};
        Vec3 centre = new Vec3(40.5, 1, 40.5), away = new Vec3(70.5, 1, 10.5);
        Map<String, double[]> last = new HashMap<>();
        Map<String, Double> walked = new HashMap<>();
        StringBuilder csv = new StringBuilder("t,phase,unit,x,z,toCentre,toLeader,anchor,station\n");
        LeaderPanelGameTests.run(ctx, "gt_lr_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            LeaderArmy a = LeaderArmy.nul();
            Runnable finish = () -> {
                try { java.nio.file.Files.writeString(server.getServerDirectory().resolve("leaderless_roam.csv"), csv); } catch (java.io.IOException ignored) { }
                TokenStateGameTests.end(ctx, names, List.of(), List.of());
            };
            try {
                if (phase[0] == 0) {
                    SoldierGameTests.arena(ctx, 6);
                    leader.teleportTo(ctx.absoluteVec(centre).x, ctx.absoluteVec(centre).y, ctx.absoluteVec(centre).z);
                    for (int k = 0; k < N; k++) {
                        double ang = k * Math.PI * 2 / N;
                        ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),
                                ctx.absoluteVec(new Vec3(centre.x + Math.cos(ang) * 4, 1, centre.z - 6 + Math.sin(ang) * 3)), 0,
                                TroopFixture.SOLDIER, leader.getUUID(), false, 1, a), "fixture: soldier " + k);
                        names.add(BotSpawning.lastSpawned);
                    }
                    CritFixGameTests.command(ctx, "playerecho dev as null army order follow @all");
                    phase[0] = 1;
                    return false;
                }
                List<ServerPlayer> ps = new ArrayList<>();
                for (String n : names) {
                    var p = server.getPlayerList().getPlayerByName(n);
                    if (p != null && NullArmy.unitOf(p) != null) ps.add(p);
                }
                if (phase[0] == 1) {
                    if (ps.size() < N || ps.get(0).tickCount < 120) return false;
                    ctx.assertTrue(leader.getUUID().equals(a.leader), "fixture: he leads");
                    for (ServerPlayer p : ps) ctx.assertTrue(NullArmy.unitOf(p).view.anchor() == OrderView.Anchor.LEADER, "fixture: " + p.getName().getString() + " follows the leader");
                    int slot = -1;
                    for (int i = 0; i < leader.getInventory().getContainerSize(); i++) if (a.faction.equals(Tokens.validArmy(leader.getInventory().getItem(i)))) slot = i;
                    ctx.assertTrue(slot >= 0, "fixture: the leader carries the token");
                    token[0] = leader.getInventory().removeItemNoUpdate(slot);
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                Vec3 lp = ctx.relativeVec(leader.position());
                Vec3 cAbs = ctx.absoluteVec(centre);
                if (tick % 20 == 0) for (ServerPlayer p : ps) {
                    Vec3 r = ctx.relativeVec(p.position());
                    BotUnit u = NullArmy.unitOf(p);
                    csv.append(tick).append(',').append(phase[0]).append(',').append(p.getName().getString()).append(',')
                            .append(String.format(java.util.Locale.ROOT, "%.2f,%.2f,%.2f,%.2f", r.x, r.z, Math.hypot(r.x - centre.x, r.z - centre.z), Math.hypot(r.x - lp.x, r.z - lp.z)))
                            .append(',').append(u.view.anchor()).append(',').append(u.view.station()).append('\n');
                }
                if (phase[0] == 2) {
                    if (tick - at[0] < 5) return false;
                    ctx.assertTrue(a.leader == null, "nobody carries the token: the army has no leader");
                    leader.teleportTo(ctx.absoluteVec(away).x, ctx.absoluteVec(away).y, ctx.absoluteVec(away).z);
                    at[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                if (phase[0] == 3) {
                    for (ServerPlayer p : ps) {
                        String n = p.getName().getString();
                        double[] q = last.get(n);
                        if (q != null) walked.merge(n, Math.hypot(p.getX() - q[0], p.getZ() - q[1]), Double::sum);
                        last.put(n, new double[]{p.getX(), p.getZ()});
                    }
                    if (tick - at[0] < ROAM) return false;
                    ctx.assertTrue(ps.size() == N, "every soldier is still alive: " + ps.size());
                    int moved = 0;
                    for (ServerPlayer p : ps) {
                        BotUnit u = NullArmy.unitOf(p);
                        String n = p.getName().getString();
                        ctx.assertTrue(u.view.anchor() == OrderView.Anchor.SELF && u.view.station() == OrderView.Station.WANDER && u.view.fixed() != null,
                                n + " roams (view " + u.view.anchor() + "/" + u.view.station() + ")");
                        double d = Math.hypot(p.getX() - cAbs.x, p.getZ() - cAbs.z);
                        ctx.assertTrue(d <= u.roamRadius() + 6, n + " stays near where the leader was last seen: " + Math.round(d) + " > roamRadius " + Math.round(u.roamRadius()) + " + 6");
                        moved += walked.getOrDefault(n, 0.0) >= 3 ? 1 : 0;
                    }
                    ctx.assertTrue(moved >= 4, "at least 4 of 6 walked >= 3 blocks while roaming: " + moved + " " + walked);
                    leader.getInventory().add(token[0]);
                    at[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (tick - at[0] < 10) return false;
                ctx.assertTrue(leader.getUUID().equals(a.leader), "the token is back: he leads again");
                for (ServerPlayer p : ps) ctx.assertTrue(NullArmy.unitOf(p).view.anchor() == OrderView.Anchor.LEADER,
                        p.getName().getString() + " follows the leader again within 10 ticks");
                finish.run();
                return true;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }
}
