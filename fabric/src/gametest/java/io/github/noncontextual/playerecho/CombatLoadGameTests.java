package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.Formation;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import io.github.noncontextual.playerecho.brain.core.Prof;

/**
 * first_principles_1104 F0 / owner 11-04 "是不是寻找目标消耗太多性能"：ground melee load, 50 NULL (40 soldiers + 10 commanders)
 * against N idle hostile fake players. Server tick wall time per tick plus BrainSystem section profile; behaviour untouched.
 */
public class CombatLoadGameTests {
    private static final int WARM = 60, MEASURE = 400;
    private static final Map<MinecraftServer, long[]> RUN = new IdentityHashMap<>();
    private static final Map<MinecraftServer, long[]> STARTED = new IdentityHashMap<>();
    // 计时钩子经 TickClock 排在本模组大脑之后（静态块直接 register 时开发环境的模组初始化次序会让 END 早于大脑，ms/tick 漏掉兵决策）
    static {
        TickClock.start(s -> { if (RUN.containsKey(s)) STARTED.put(s, new long[]{System.nanoTime()}); });
        TickClock.end(s -> {
            long[] out = RUN.get(s), t = STARTED.get(s);
            if (out == null || t == null) return;
            int i = (int) out[MEASURE];
            if (i < MEASURE) { out[i] = System.nanoTime() - t[0]; out[MEASURE]++; }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_combat_load_100", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400, required = false)
    public void combat_load_50v100(GameTestHelper ctx) { run(ctx, 100); }

    @GameTest(environment = "fakesoldiers-gametest:ac_combat_load_10", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400, required = false)
    public void combat_load_50v10(GameTestHelper ctx) { run(ctx, 10); }

    private static void run(GameTestHelper ctx, int enemies) {
        SoldierGameTests.reset(ctx, 8303 + enemies);
        SoldierGameTests.arena(ctx, 4);
        MinecraftServer server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        if (board.getPlayerTeam("gt_law") == null) board.addPlayerTeam("gt_law");
        GtFixtures.enemyTeam("gt_law", true);
        var originalFormation = NullArmy.formation;
        NullArmy.formation = Formation.FREE;
        for (int i = 0; i < 50; i++) {
            double a = i * Math.PI * 2 / 50, r = 4 + (i % 3) * 1.5;
            SoldierGameTests.spawn(ctx, new Vec3(40.5 + Math.cos(a) * r, 1, 40.5 + Math.sin(a) * r), 0f,
                    i % 5 == 0 ? TroopFixture.COMMANDER : TroopFixture.SOLDIER, null);
        }
        String[] law = new String[enemies];
        for (int i = 0; i < enemies; i++) {
            law[i] = "GtCl" + i;
            double a = i * Math.PI * 2 / enemies, r = 18 + (i % 4) * 2.5;
            CritFixGameTests.spawn(ctx, law[i], new Vec3(40.5 + Math.cos(a) * r, 1, 40.5 + Math.sin(a) * r), 0);
        }
        Set<String> ready = new HashSet<>();
        long[] begin = {-1};
        ctx.failIfEver(() -> {
            for (String name : law) {
                if (ready.contains(name)) continue;
                var p = server.getPlayerList().getPlayerByName(name);
                if (p == null || p.tickCount < 3) continue;
                board.addPlayerToTeam(p.getScoreboardName(), board.getPlayerTeam("gt_law"));
                p.getInventory().clearContent();
                p.getInventory().setItem(0, new ItemStack(Items.NETHERITE_SWORD));
                p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                p.setHealth(1024);
                ready.add(name);
            }
            if (begin[0] < 0) {
                if (ready.size() < enemies || NullArmy.soldiers().size() < 50) {
                    ctx.assertTrue(ctx.getTick() < 1200, "load fixture did not finish joining: law " + ready.size() + " null " + NullArmy.soldiers().size());
                    return;
                }
                begin[0] = ctx.getTick();
                return;
            }
            long age = ctx.getTick() - begin[0];
            if (age % 20 == 0) for (String name : law) { var p = server.getPlayerList().getPlayerByName(name); if (p != null) p.setHealth(1024); }
            if (age == WARM) {
                Prof.PROF.clear();
                Prof.profile = true;
                RUN.put(server, new long[MEASURE + 1]);
            }
            long[] out = RUN.get(server);
            if (age <= WARM || out == null || out[MEASURE] < MEASURE) return;
            Prof.profile = false;
            RUN.remove(server);
            STARTED.remove(server);
            long[] t = Arrays.copyOf(out, MEASURE);
            Arrays.sort(t);
            int over50 = 0;
            for (long v : t) if (v > 50_000_000L) over50++;
            List<Map.Entry<String, long[]>> rows = new ArrayList<>(Prof.PROF.entrySet());
            rows.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
            StringBuilder sb = new StringBuilder();
            for (var e : rows.subList(0, Math.min(18, rows.size())))
                sb.append(String.format(Locale.ROOT, " %s=%.0fus/tick(%.1fus/call)", e.getKey(), e.getValue()[0] / 1e3 / MEASURE, e.getValue()[0] / 1e3 / Math.max(1, e.getValue()[1])));
            SoldierGameTests.log("COMBAT-LOAD 50mixv%d alive=%d tick ms p50=%.2f p95=%.2f p99=%.2f max=%.2f over50=%d/%d; sections:%s", enemies, NullArmy.soldiers().size(),
                    t[MEASURE / 2] / 1e6, t[(int) (MEASURE * .95)] / 1e6, t[(int) (MEASURE * .99)] / 1e6, t[MEASURE - 1] / 1e6, over50, MEASURE, sb);
            NullArmy.formation = originalFormation;
            for (String name : law) if (server.getPlayerList().getPlayerByName(name) != null) CritFixGameTests.kill(ctx, name);
            SoldierGameTests.finish(ctx);
        });
    }
}
