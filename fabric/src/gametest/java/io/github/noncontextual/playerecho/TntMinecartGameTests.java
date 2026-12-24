package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.deploy.GtGates;
import io.github.noncontextual.playerecho.ui.StrikeTntPage;
import io.github.noncontextual.playerecho.ui.LeaderChoices;
import io.github.noncontextual.playerecho.ui.PanelClick;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.ui.StrikeDrafts;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.deploy.GateBatches;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.deploy.TntDeployment;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.weapons.ExplosionRules;
import io.github.noncontextual.playerecho.weapons.TntBombard;
import io.github.noncontextual.playerecho.weapons.TntPlan;
import io.github.noncontextual.playerecho.platform.CommandResult;
import io.github.noncontextual.playerecho.brain.core.Rng;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * AC-TNT-MINECART-1（design/tnt_minecart.md §2）：一圈贴紧的悬空门开在 (40, 4, 40) 上方，首领在 (6, 4, 6)；
 * 矿车从被抽中的门的出射点、按计划的速度喷出，在目标附近炸；地形破坏关 = 方块一格不变、开 = 有方块被炸；
 * 站在目标处的自己的兵挨炸（作者 11-12 题 1），不还手打首领、不互打；同时存活 ≤ 64；冷却挡住第二次；没开门什么都不喷。
 * 场地 arena_open（80 × 80），地面 y 0–3 四层石头。每项独立 environment。
 * 各 environment 的测试会同时跑（11-12 实测），全服只有一个 NullStrike.job、一个地形破坏开关：门由测试自己开、自己推进、自己关，
 * 轰炸按这圈门开始（TntDeployment.fire(leader, job, seed)）；要走面板 / 命令的两项只在同一 tick 里临时换上 NullStrike.job 再换回
 */
public class TntMinecartGameTests {
    private static final int C = 40, TOP = 3;
    /** 目标处的水平余量：贴紧 4 座门的站格在中心 ±6 格内，矿车从门前平台上方 1.5 格喷出 */
    private static final double IMPACT_RADIUS = 9;

    @GameTest(environment = "fakesoldiers-gametest:ac_tnt_minecart_keep", structure = "fakesoldiers-gametest:arena_open", maxTicks = 700)
    public void ac_tnt_minecart_spawn_keep(GameTestHelper ctx) {
        volley(ctx, "gt_tnt_keep", false, 9101);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_tnt_minecart_terrain", structure = "fakesoldiers-gametest:arena_open", maxTicks = 700)
    public void ac_tnt_minecart_terrain_on(GameTestHelper ctx) {
        volley(ctx, "gt_tnt_terrain", true, 9102);
    }

    /** 出射点与速度按计划、爆在目标附近、地形开关 */
    private static void volley(GameTestHelper ctx, String name, boolean terrain, long seed) {
        Fixture f = new Fixture(ctx);
        f.run(name, (leader, tick) -> {
            ctx.assertTrue(LiveTests.others(ctx).isEmpty(), "fixture: run this global TNT terrain scenario alone in its own filtered JVM");
            if (tick == 0) {
                f.setup(leader, 4, 1, StrikeSettings.Placement.AIR, TOP + 1);
                return false;
            }
            if (f.run == null) {
                if (!f.ringReady(tick)) return false;
                f.snapshot();
                // 发射时与爆炸时用相反全局值，避免把权限快照藏回 Run。
                f.blastTerrain(!terrain);
                f.conflictingTerrain(terrain);
                TntPlan.Settings t = NullStrike.settings(leader).tnt;
                t.waves = 2; t.gap = 20; t.gates = TntPlan.GATES_HALF; t.carts = 1; t.speed = TntPlan.SPEED_AUTO; t.spread = 10;
                var legacy = new com.google.gson.JsonObject();
                legacy.addProperty("blocks", terrain ? "keep" : "break");
                StrikeStore.readTnt(legacy, t);
                var r = f.fire(leader, seed);
                ctx.assertTrue(r.ok() && f.run != null && r.text().startsWith("TNT 矿车轰炸：2 波 × 2 座门 × 1 辆 = 4 辆"), "fire: " + r.text());
                f.blastTerrain(terrain);
                for (var shot : f.run.shots) if (ctx.getLevel().getEntity(shot.cart()) instanceof MinecartTNT cart)
                    cart.addTag("playerecho.tnt_keep");
                return false;
            }
            // 真实落地爆炸前保留旧标签，并让军队 / 编队的地形值始终与 dev 相反。
            f.conflictingTerrain(terrain);
            for (var shot : f.run.shots) if (ctx.getLevel().getEntity(shot.cart()) instanceof MinecartTNT cart)
                cart.addTag("playerecho.tnt_keep");
            f.checkLive();
            TntBombard.Run r = f.run;
            if (!r.finished() || r.impacts.size() + r.duds + r.expired + r.lost < r.spawned) {
                ctx.assertTrue(tick - f.start < 400, "bombardment still running at +" + (tick - f.start) + ": spawned " + r.spawned + ", impacts " + r.impacts.size()
                        + ", stopped " + r.stopped);
                return false;
            }
            ctx.assertTrue(r.stopped == null, "ran to the end, not stopped: " + r.stopped);
            ctx.assertTrue(r.spawned == 4 && r.skipped == 0, "spawned " + r.spawned + " / 4, skipped " + r.skipped);
            // 出射点 = 被抽中那座门的出射点；那一波抽到的门里有它；速度 = 计划（方向在散布内、不超过原版上限、水平）
            for (TntBombard.Shot s : r.shots) {
                ctx.assertTrue(s.fuse() == -1, "carts are not primed (owner 11-12 second ruling): fuse " + s.fuse());
                ctx.assertTrue(r.schedule.drawn.get(s.wave()).contains(s.gate()), "shot from gate " + s.gate() + " not drawn in wave " + s.wave());
                // 地形破坏开着时门可能被自己的矿车炸熄（之后 nozzle 为 null），只核对还完好的门
                Vec3 nozzle = f.job.nozzle(s.gate(), s.target());
                ctx.assertTrue(nozzle == null && !f.job.intact(s.gate()) || nozzle != null && nozzle.distanceToSqr(s.from()) < 1e-6, "shot from " + s.from() + " instead of gate nozzle " + nozzle);
                double dx = s.target().x - s.from().x, dz = s.target().z - s.from().z;
                if (Math.hypot(dx, dz) > 0.5)
                    ctx.assertTrue(TntPlan.angleDeg(s.velocity().x, s.velocity().z, dx, dz) <= 10 + 1e-6, "direction outside the 10° spread: " + s);
                double v = s.velocity().horizontalDistance();
                ctx.assertTrue(v <= TntPlan.AXIS_CAP + 1e-9 && v >= TntPlan.AUTO_MIN - 1e-9 && s.velocity().y == 0, "velocity " + s.velocity() + " outside the auto range [0.15, 0.4] or not horizontal");
            }
            // 只靠摔落：落在相邻门的平台上的那辆是哑弹（100 tick 后移除），其余都炸；没有不见了的
            ctx.assertTrue(r.expired == 0 && r.lost == 0 && r.impacts.size() >= 1 && r.impacts.size() + r.duds == 4,
                    "every cart exploded or was a dud: impacts " + r.impacts.size() + ", duds " + r.duds + ", expired " + r.expired + ", lost " + r.lost);
            double worst = 0;
            for (TntBombard.Impact hit : r.impacts) worst = Math.max(worst, Math.hypot(hit.pos().x - f.target.x, hit.pos().z - f.target.z));
            ctx.assertTrue(worst <= IMPACT_RADIUS, "farthest explosion " + worst + " from the target (> " + IMPACT_RADIUS + ")");
            int changed = f.changed();
            SoldierGameTests.log("AC-TNT-MINECART-1 %s: shots %s, impacts %s, worst %.2f, blocks changed %d, max live %d", name, r.shots, r.impacts, worst, changed, r.maxLive);
            ctx.assertTrue(terrain ? changed > 0 : changed == 0, (terrain ? "terrain on: blocks must be destroyed" : "terrain off: no block may change") + ", changed " + changed);
            return true;
        });
    }

    /** 作者 11-12 题 1：站在目标处的自己的兵挨炸（原版不分敌我）；爆炸没有攻击者，兵不还手打首领、不互打 */
    @GameTest(environment = "fakesoldiers-gametest:ac_tnt_minecart_friendly", structure = "fakesoldiers-gametest:arena_open", maxTicks = 800)
    public void ac_tnt_minecart_friendly_fire(GameTestHelper ctx) {
        Fixture f = new Fixture(ctx);
        List<String> names = new ArrayList<>();
        Map<String, Boolean> hurt = new HashMap<>();
        boolean[] onTarget = {false};
        f.run("gt_tnt_friendly", (leader, tick) -> {
            var server = ctx.getLevel().getServer();
            if (tick == 0) {
                f.setup(leader, 4, 1, StrikeSettings.Placement.AIR, TOP + 1);
                for (int i = 0; i < 2; i++) {
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(C - 1 + 2 * i + 0.5, TOP + 1, C + 0.5)), 0,
                            TroopFixture.SOLDIER, leader.getUUID(), false, Squad.POOL_SOLDIER), "soldier " + i);
                    names.add(BotSpawning.lastSpawned);
                }
                return false;
            }
            List<ServerPlayer> units = new ArrayList<>();
            for (String n : names) {
                var u = NullArmy.units().get(n);
                ServerPlayer p = u == null ? null : server.getPlayerList().getPlayer(u.id);
                if (p != null) units.add(p);
            }
            if (f.run == null) {
                if (!f.ringReady(tick) || units.size() < 2 || units.stream().anyMatch(p -> p.tickCount < 20)) {
                    ctx.assertTrue(tick < 300, "fixture not ready: units " + units.size());
                    return false;
                }
                for (ServerPlayer p : units) {
                    p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                    p.setHealth(1024);
                    // 防爆（design/blast_defence.md §5）会让本军离开轰炸区；这一项量的是「原版不分敌我」，兵留在目标上
                    NullArmy.unitOf(p).habits.profile().set("blast.off", 1);
                    // 出车时兵在伤害半径外（避友 tnt_friendly_avoid_1210 §2 会推迟压在自己人头上的车），车全喷出后再挪到落点
                    Vec3 at = ctx.absoluteVec(new Vec3(C + 0.5, TOP + 1, C + 0.5 - 30 + units.indexOf(p)));
                    p.teleportTo(ctx.getLevel(), at.x, at.y, at.z, Set.of(), 0, 0, false);
                }
                TntPlan.Settings t = NullStrike.settings(leader).tnt;
                t.waves = 1; t.gap = 20; t.gates = 4; t.carts = 1; t.speed = TntPlan.SPEED_AUTO; t.spread = 0;
                // 地形破坏关：自己的矿车不把门炸熄（这一项只测伤害归属）
                var r = f.fireKeep(leader, 9103);
                ctx.assertTrue(r.ok(), "fire: " + r.text());
                return false;
            }
            if (!onTarget[0] && f.run.spawned >= 4) {
                onTarget[0] = true;
                for (ServerPlayer p : units) {
                    Vec3 at = ctx.absoluteVec(new Vec3(C + 0.5, TOP + 1, C + 0.5 + units.indexOf(p)));
                    p.teleportTo(ctx.getLevel(), at.x, at.y, at.z, Set.of(), 0, 0, false);
                }
                // 坚守原地：兵留在落点上（不跟回首领）
                var stand = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "order", "area", "0").at("0s"));
                ctx.assertTrue(stand.ok(), "stand order: " + stand.text());
            }
            ctx.assertTrue(onTarget[0] || tick - f.start < 200, "carts never launched: spawned " + f.run.spawned + ", held " + f.run.holdTicks);
            long now = server.getTickCount();
            var ls = leader.getLastDamageSource();
            ctx.assertTrue(ls == null || !(ls.getEntity() instanceof ServerPlayer a && NullArmy.unitOf(a) != null), "a soldier hit the leader: " + ls);
            ctx.assertTrue(!LeaderArmy.nul().counter.has(leader.getUUID(), now), "the leader was entered into the retaliation table");
            for (ServerPlayer p : units) {
                var src = p.getLastDamageSource();
                if (onTarget[0] && p.hurtTime > 0 && src != null && src.is(DamageTypeTags.IS_EXPLOSION)) {
                    hurt.put(p.getName().getString(), true);
                    ctx.assertTrue(src.getEntity() == null, "vanilla TNT minecart explosions have no attacker: " + src.getEntity());
                }
                BotUnit u = NullArmy.unitOf(p);
                ctx.assertTrue(u == null || u.target != leader, p.getName().getString() + " turned on its own leader");
                ctx.assertTrue(u == null || !(u.target instanceof ServerPlayer sp && NullArmy.unitOf(sp) != null),
                        p.getName().getString() + " turned on another soldier: " + (u == null ? null : u.target));
                ctx.assertTrue(!LeaderArmy.nul().counter.has(p.getUUID(), now), "a soldier was entered into the retaliation table");
            }
            if (!onTarget[0] || tick - f.start < 140) return false;
            SoldierGameTests.log("AC-TNT-MINECART-1 friendly fire: hurt %s of %s, impacts %d, lost %d, leader health %.1f", hurt.keySet(), names, f.run.impacts.size(), f.run.lost, leader.getHealth());
            ctx.assertTrue(hurt.size() == names.size(), "own soldiers at the target must take explosion damage (owner 11-12 answer 1): hurt " + hurt.keySet());
            return true;
        });
    }

    /** 256 辆上限按比例收紧、同时存活 ≤ 64、冷却挡住第二次 */
    @GameTest(environment = "fakesoldiers-gametest:ac_tnt_minecart_caps", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1500)
    public void ac_tnt_minecart_caps_cooldown(GameTestHelper ctx) {
        Fixture f = new Fixture(ctx);
        f.run("gt_tnt_caps", (leader, tick) -> {
            if (tick == 0) {
                f.setup(leader, 8, 1, StrikeSettings.Placement.AIR, TOP + 1);
                return false;
            }
            if (f.run == null) {
                if (!f.ringReady(tick)) return false;
                TntPlan.Settings t = NullStrike.settings(leader).tnt;
                t.waves = 16; t.gap = 5; t.gates = 128; t.carts = 4; t.speed = TntPlan.SPEED_AUTO; t.spread = 30;
                var r = f.fireKeep(leader, 9104);
                // 够高的门数看推算（11-12 第二轮实测 8 座里 7 座够高：16 × 7 × 2 = 224），收紧照每波 ⌊256 ÷ 16⌋ = 16 辆
                int high = f.run == null ? -1 : f.run.survey.capable().size();
                ctx.assertTrue(r.ok() && high > 0 && f.run.plan.tightened() == (16 * high * 4 > TntPlan.TOTAL_CAP) && f.run.plan.cartsPerGate() == Math.max(1, Math.min(4, 16 / high)) && f.run.plan.total() <= TntPlan.TOTAL_CAP
                        && r.text().contains(f.run.plan.summary()), "tightened plan shown: " + r.text());
                return false;
            }
            f.checkLive();
            TntBombard.Run r = f.run;
            if (!r.finished()) {
                ctx.assertTrue(tick - f.start < 1100, "still bombarding at +" + (tick - f.start));
                return false;
            }
            ctx.assertTrue(r.stopped == null, "ran to the end, not stopped: " + r.stopped);
            ctx.assertTrue(r.spawned + r.skipped == r.plan.total(), "spawned " + r.spawned + " + skipped " + r.skipped + " of " + r.plan.total());
            ctx.assertTrue(r.maxLive <= TntPlan.LIVE_CAP && f.maxSeen <= TntPlan.LIVE_CAP, "live carts above 64: run " + r.maxLive + ", world " + f.maxSeen);
            SoldierGameTests.log("AC-TNT-MINECART-1 caps: spawned %d, skipped %d, max live %d (world %d), ended +%d (last wave due +%d)",
                    r.spawned, r.skipped, r.maxLive, f.maxSeen, r.endTick - r.startTick, r.plan.durationTicks());
            var again = TntDeployment.fire(leader, f.job, 1);
            ctx.assertTrue(!again.ok() && again.text().startsWith("冷却中") && TntBombard.last(leader.getUUID()) == r, "cooldown must block a second run: " + again.text());
            int left = TntBombard.cooldownLeft(leader);
            ctx.assertTrue(left > 190 && left <= TntPlan.COOLDOWN_EXTRA, "cooldown left " + left + " right after the end (end + 200)");
            return true;
        });
    }

    /** 没开门：命令被拒、一辆不喷；主面板格左键只提示、右键照样能编辑参数（UI 线的可编辑动作格） */
    @GameTest(environment = "fakesoldiers-gametest:ac_tnt_minecart_no_ring", structure = "fakesoldiers-gametest:arena_open", maxTicks = 200)
    public void ac_tnt_minecart_no_ring(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_tnt_noring", (leader, tick) -> {
            if (tick == 0) {
                TntBombard.resetForTests(leader.getUUID());
                // 全服那一圈门在这一 tick 里临时拿走（别的测试可能开着），做完换回
                StrikeJob other = NullStrike.job;
                io.github.noncontextual.playerecho.deploy.GtGates.current(null);
                try {
                    var r = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "faction", "tnt", "fire"));
                    ctx.assertTrue(!r.ok() && r.text().contains("先开地狱门"), "no ring: " + r.text());
                    ctx.assertTrue(TntBombard.last(leader.getUUID()) == null && !TntBombard.running(leader), "nothing started");
                    StrikePanel.open(leader);
                    var panel = (StrikePanel) leader.containerMenu;
                    var cell = panel.getSlot(StrikePanel.TNT_CELL).getItem();
                    String reason = LoreAsserts.unavailable(cell);
                    ctx.assertTrue(reason != null && reason.startsWith("先开地狱门"), "the cell says why it can't run: " + LoreAsserts.dump(cell));
                    panel.clicked(StrikePanel.TNT_CELL, 0, ClickType.PICKUP, leader);
                    ctx.assertTrue(leader.containerMenu instanceof StrikePanel p && p.view() == StrikePanel.View.MAIN && !TntBombard.running(leader), "left click only hints, stays on the main panel");
                    leader.containerMenu.clicked(StrikePanel.TNT_CELL, 1, ClickType.PICKUP, leader);
                    ctx.assertTrue(leader.containerMenu instanceof StrikePanel p && p.view() == StrikePanel.View.TNT, "right click still opens the edit page");
                    leader.closeContainer();
                } finally {
                    io.github.noncontextual.playerecho.deploy.GtGates.current(other);
                }
                return false;
            }
            if (tick < 40) return false;
            int carts = ctx.getLevel().getEntitiesOfClass(MinecartTNT.class, ctx.getBounds(), e -> true).size();
            ctx.assertTrue(carts == 0, carts + " TNT minecarts spawned without a ring");
            return true;
        });
    }

    /** 面板（UI 线：可编辑动作格，同地狱门 / 凋零轨道炮）：右键进编辑页，「保存」只存参数回主面板；左键按参数轰炸，轰炸中左键停止 */
    @GameTest(environment = "fakesoldiers-gametest:ac_tnt_minecart_panel", structure = "fakesoldiers-gametest:arena_open", maxTicks = 400)
    public void ac_tnt_minecart_panel(GameTestHelper ctx) {
        Fixture f = new Fixture(ctx);
        f.run("gt_tnt_panel", (leader, tick) -> {
            if (tick == 0) {
                f.setup(leader, 4, 1, StrikeSettings.Placement.AIR, TOP + 1);
                return false;
            }
            if (!f.ringReady(tick)) return false;
            TntPlan.Settings t = NullStrike.settings(leader).tnt;
            t.waves = 15; t.gap = 100; t.gates = TntPlan.GATES_HALF; t.carts = 1;
            // 当前批次故意指向另一圈未开好的门；面板选择必须把预览与实际发射一起指向第 2 批。
            StrikeJob other = NullStrike.job;
            StrikeJob first = StrikeJob.create(ctx.getLevel(), ctx.absolutePos(new BlockPos(20, TOP + 1, 20)),
                    new StrikeSettings(), leader.getUUID(), null, "batch1", Rng.seeded(4041));
            var batch1 = GateBatches.addManual(ctx.getLevel().getServer(), first, leader.getUUID(), 1);
            var batch2 = GateBatches.addManual(ctx.getLevel().getServer(), f.job, leader.getUUID(), 2);
            io.github.noncontextual.playerecho.deploy.GtGates.current(first);
            try {
                StrikePanel.open(leader);
                var cell = leader.containerMenu.getSlot(StrikePanel.TNT_CELL).getItem();
                String cellLore = LoreAsserts.dump(cell);
                // 守则 16
                ctx.assertTrue(LoreAsserts.lines(cell).contains(StrikeTntPage.TNT_FRIENDLY_FIRE) && LoreAsserts.left(cell) != null && LoreAsserts.right(cell) != null,
                        "main cell lists both clicks and the friendly-fire warning: " + cellLore);
                leader.containerMenu.clicked(StrikePanel.TNT_CELL, 1, ClickType.PICKUP, leader);
                ctx.assertTrue(leader.containerMenu instanceof StrikePanel p && p.view() == StrikePanel.View.TNT && !TntBombard.running(leader), "right click opens the edit page without bombarding");
                var confirm = leader.containerMenu.getSlot(PanelClick.CONFIRM).getItem();
                ctx.assertTrue(confirm.getHoverName().getString().equals("开始轰炸"), "the edit page names its firing action");
                String lore = LoreAsserts.dump(confirm);
                ctx.assertTrue(LoreAsserts.lines(confirm).contains(StrikeTntPage.TNT_FRIENDLY_FIRE) && LoreAsserts.kv(confirm, "够高的门") != null, "the description says plainly that it hurts own soldiers: " + lore);
                leader.containerMenu.clicked(PanelFixtures.slot(StrikePanel.View.TNT, StrikePanel.Control.TNT_BATCH), 0, ClickType.PICKUP, leader);
                ctx.assertTrue(leader.containerMenu instanceof LeaderChoices, "batch selection opens without opening or closing any gates");
                int batch = GtFixtures.menuSlot(leader, TntPlan.batchLabel(2));
                ctx.assertTrue(batch >= 0, "batch selection offers the second batch");
                GtFixtures.click(leader, batch);
                ctx.assertTrue(leader.containerMenu instanceof StrikePanel p && p.view() == StrikePanel.View.TNT
                        && StrikeDrafts.draftSettings(leader).tnt.batch == 2, "select the already-open second batch in the same draft");
                leader.containerMenu.clicked(PanelFixtures.slot(StrikePanel.View.TNT, StrikePanel.Control.TNT_WAVES), 0, ClickType.PICKUP, leader);
                int preset = GtFixtures.menuSlot(leader, "预设 1");
                ctx.assertTrue(preset >= 0, "the first preset is available");
                GtFixtures.click(leader, preset, 1);
                leader.containerMenu.clicked(PanelFixtures.slot(StrikePanel.View.TNT, StrikePanel.Control.TNT_WAVES), 1, ClickType.PICKUP, leader);
                GtFixtures.click(leader, preset);
                ctx.assertTrue(!TntBombard.running(leader) && StrikeDrafts.draftSettings(leader).tnt.waves == 16
                        && t.waves == 15, "preset load restores draft only");
                var saved = leader.containerMenu.getSlot(preset).getItem();
                String savedLore = LoreAsserts.dump(saved);
                ctx.assertTrue("载入到本页草稿".equals(LoreAsserts.left(saved)) && "保存本页参数".equals(LoreAsserts.right(saved))
                        && "第 2 批".equals(LoreAsserts.kv(saved,"使用门批次")) && "16".equals(LoreAsserts.kv(saved,"波数")),"saved TNT preset: "+savedLore);
                ctx.assertTrue(StrikeDrafts.draftSettings(leader).tnt.batch == 2, "reopening keeps the saved batch rather than the current gate job");
                ctx.assertTrue(TntDeployment.selectedJob(leader, LeaderArmy.nul(), StrikeDrafts.draftSettings(leader).tnt) == f.job,
                        "editor preview resolves the same selected second batch");
                leader.containerMenu.clicked(PanelClick.CONFIRM, 0, ClickType.PICKUP, leader);
                ctx.assertTrue(leader.containerMenu instanceof StrikePanel p && p.view()==StrikePanel.View.MAIN && t.waves==16,
                        "launch saves the draft and returns to main");
                ctx.assertTrue(TntBombard.running(leader) && TntBombard.last(leader.getUUID()).plan.waves() == 16
                        && TntBombard.last(leader.getUUID()).job == f.job, "left click bombards the saved second batch, never the current first batch");
                leader.containerMenu.clicked(StrikePanel.TNT_CELL, 1, ClickType.PICKUP, leader);
                int stop = PanelFixtures.slot(StrikePanel.View.TNT, StrikePanel.Control.TNT_STOP);
                var active = leader.containerMenu.getSlot(stop).getItem();
                ctx.assertTrue((f.job.army.label() + "：" + TntPlan.batchLabel(2)).equals(LoreAsserts.kv(active, "使用门批次"))
                        && LoreAsserts.kv(active, "剩余") != null, "running card describes actual batch and waves: " + LoreAsserts.dump(active));
                GtFixtures.click(leader, stop);
                ctx.assertTrue(!TntBombard.running(leader) && TntBombard.last(leader.getUUID()).stopped != null, "active job card stops the run directly");
                var missing = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "faction", "tnt", "set", "batch", "3"));
                ctx.assertTrue(missing.ok(), "save an unopened batch without silently selecting another one");
                var refused = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "faction", "tnt", "fire"));
                ctx.assertTrue(!refused.ok() && refused.text().contains("第 3 批") && !TntBombard.running(leader), "unopened selection is refused before cooldown/fallback: " + refused.text());
                t.batch = 2;
                GateBatches.close(batch2);
                ctx.assertTrue(TntDeployment.selectedJob(leader, LeaderArmy.nul(), t) == null && TntDeployment.blockedReason(leader, LeaderArmy.nul()).contains("第 2 批"),
                        "a closing selected batch never falls back to the first batch");
                var obsolete = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "faction", "tnt", "set", "blocks", "break"));
                ctx.assertTrue(!obsolete.ok() && obsolete.text().contains("开发者面板"), "legacy local terrain command cannot mutate dev or local state");
                leader.closeContainer();
            } finally {
                GateBatches.close(batch1);
                if (!f.job.closingDown.closing && !f.job.finished) GateBatches.close(batch2);
                first.abort();
                io.github.noncontextual.playerecho.deploy.GtGates.current(other);
            }
            return true;
        });
    }

    /** 单门落差约 10 格：在地面炸，威力在 [4, 4 + 1.5 × min(落差 ÷ 10, 5)]（作者 11-12「全靠高度和更高的引爆」） */
    @GameTest(environment = "fakesoldiers-gametest:ac_tnt_minecart_drop_power", structure = "fakesoldiers-gametest:arena_open", maxTicks = 400)
    public void ac_tnt_minecart_drop_power(GameTestHelper ctx) {
        Fixture f = new Fixture(ctx);
        f.run("gt_tnt_drop", (leader, tick) -> {
            if (tick == 0) {
                f.setup(leader, 1, 1, StrikeSettings.Placement.AIR, TOP + 9);
                return false;
            }
            if (f.run == null) {
                if (!f.ringReady(tick)) return false;
                TntPlan.Settings t = NullStrike.settings(leader).tnt;
                t.waves = 1; t.gap = 20; t.gates = TntPlan.GATES_HALF; t.carts = 1; t.speed = TntPlan.SPEED_DEFAULT; t.spread = 0;
                var r = f.fire(leader, 9105);
                ctx.assertTrue(r.ok(), "fire: " + r.text());
                return false;
            }
            TntBombard.Run r = f.run;
            if (r.impacts.size() + r.duds + r.expired + r.lost < r.spawned || !r.finished()) {
                ctx.assertTrue(tick - f.start < 300, "cart still flying at +" + (tick - f.start));
                return false;
            }
            TntBombard.Probe probe = r.survey.probes().getFirst();
            ctx.assertTrue(r.spawned == 1 && r.impacts.size() == 1 && r.shots.getFirst().fuse() == -1, "one unprimed cart exploded: impacts " + r.impacts.size() + ", duds " + r.duds);
            ctx.assertTrue(probe.capable() && probe.drop() >= 9 && probe.drop() <= 12, "probed drop " + probe.drop());
            TntBombard.Impact hit = r.impacts.getFirst();
            double ground = ctx.absolutePos(new BlockPos(C, TOP + 1, C)).getY();
            SoldierGameTests.log("AC-TNT-MINECART-1 drop: probed drop %.2f, impact %s power %.2f (max %.2f)", probe.drop(), hit.pos(), hit.power(), TntPlan.maxPower(probe.drop()));
            ctx.assertTrue(Math.abs(hit.pos().y - ground) < 1.0, "exploded at the ground (y " + ground + "), not at " + hit.pos());
            ctx.assertTrue(hit.power() >= TntPlan.BASE_POWER - 1e-4 && hit.power() <= TntPlan.maxPower(probe.drop() + 0.5) + 1e-4,
                    "power " + hit.power() + " outside [4, " + TntPlan.maxPower(probe.drop() + 0.5) + "]");
            return true;
        });
    }

    /** 混合放置：贴地表那层的门不够高、这一次跳过（0 辆从它喷），悬空那层的门照喷 */
    @GameTest(environment = "fakesoldiers-gametest:ac_tnt_minecart_surface_skipped", structure = "fakesoldiers-gametest:arena_open", maxTicks = 400)
    public void ac_tnt_minecart_surface_skipped(GameTestHelper ctx) {
        Fixture f = new Fixture(ctx);
        f.run("gt_tnt_mixed", (leader, tick) -> {
            if (tick == 0) {
                f.setup(leader, 1, 2, StrikeSettings.Placement.MIXED, TOP + 1);
                return false;
            }
            if (f.run == null) {
                if (!f.ringReady(tick)) return false;
                TntPlan.Settings t = NullStrike.settings(leader).tnt;
                t.waves = 2; t.gap = 5; t.gates = 128; t.carts = 1; t.speed = TntPlan.SPEED_AUTO; t.spread = 0;
                var r = f.fireKeep(leader, 9106);
                ctx.assertTrue(r.ok(), "fire: " + r.text());
                return false;
            }
            TntBombard.Run r = f.run;
            if (!r.finished()) {
                ctx.assertTrue(tick - f.start < 100, "still bombarding");
                return false;
            }
            List<BlockPos> stands = f.job.stands();
            double ground = ctx.absolutePos(new BlockPos(C, TOP + 1, C)).getY();
            List<Integer> surface = new ArrayList<>(), capable = r.survey.capable();
            for (int i = 0; i < stands.size(); i++) if (stands.get(i).getY() <= ground) surface.add(i);
            SoldierGameTests.log("AC-TNT-MINECART-1 mixed: stands %s, probes %s, capable %s", stands, r.survey.probes(), capable);
            ctx.assertTrue(f.job.opened == 2 && !surface.isEmpty() && !capable.isEmpty(), "fixture: one surface and one hovering gate, capable " + capable);
            for (int g : surface) ctx.assertTrue(!capable.contains(g), "surface gate " + g + " counted as high enough");
            for (TntBombard.Shot s : r.shots) ctx.assertTrue(!surface.contains(s.gate()), "a cart came out of the surface gate " + s.gate());
            ctx.assertTrue(r.spawned == 2, "both waves used the hovering gate: spawned " + r.spawned);
            return true;
        });
    }

    /** 只有贴地表的门：不开始，「轰炸」格只提示没有够高的门（守则 8） */
    @GameTest(environment = "fakesoldiers-gametest:ac_tnt_minecart_surface_only", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void ac_tnt_minecart_surface_only(GameTestHelper ctx) {
        Fixture f = new Fixture(ctx);
        f.run("gt_tnt_surface", (leader, tick) -> {
            if (tick == 0) {
                f.setup(leader, 4, 1, StrikeSettings.Placement.SURFACE, TOP + 1);
                return false;
            }
            if (!f.ringReady(tick)) return false;
            var r = TntDeployment.fire(leader, f.job, 9107);
            ctx.assertTrue(!r.ok() && r.text().equals(TntBombard.NO_HIGH_GATE), "surface-only ring: " + r.text());
            ctx.assertTrue(TntBombard.last(leader.getUUID()) == null && !TntBombard.running(leader), "nothing started");
            StrikeJob other = NullStrike.job;
            io.github.noncontextual.playerecho.deploy.GtGates.current(f.job);
            try {
                StrikePanel.open(leader);
                var cell = leader.containerMenu.getSlot(StrikePanel.TNT_CELL).getItem();
                ctx.assertTrue(TntBombard.NO_HIGH_GATE.equals(LoreAsserts.unavailable(cell)), "main cell shows the hint: " + LoreAsserts.dump(cell));
                leader.containerMenu.clicked(StrikePanel.TNT_CELL, 0, ClickType.PICKUP, leader);
                ctx.assertTrue(!TntBombard.running(leader) && leader.containerMenu instanceof StrikePanel p && p.view() == StrikePanel.View.MAIN, "left click only hints");
                leader.containerMenu.clicked(StrikePanel.TNT_CELL, 1, ClickType.PICKUP, leader);
                ctx.assertTrue(leader.containerMenu instanceof StrikePanel p && p.view() == StrikePanel.View.TNT, "right click opens the edit page (settings stay editable)");
                var confirm = leader.containerMenu.getSlot(PanelClick.CONFIRM).getItem();
                // 编辑页右下角是「开始轰炸」（按草稿执行，panel_rules「TNT 矿车轰炸」行，b213b9cb），没有够高的门时只提示、不轰炸
                ctx.assertTrue(confirm.getHoverName().getString().equals("开始轰炸")
                        && LoreAsserts.intro(confirm).contains("现在轰炸会被拒：" + TntBombard.NO_HIGH_GATE), "fire cell carries the hint: " + LoreAsserts.dump(confirm));
                leader.containerMenu.clicked(PanelClick.CONFIRM, 0, ClickType.PICKUP, leader);
                ctx.assertTrue(!TntBombard.running(leader), "fire cell is refused without a high gate");
                leader.closeContainer();
            } finally {
                io.github.noncontextual.playerecho.deploy.GtGates.current(other);
            }
            int carts = ctx.getLevel().getEntitiesOfClass(MinecartTNT.class, ctx.getBounds(), e -> true).size();
            ctx.assertTrue(carts == 0, carts + " carts from a surface-only ring");
            return true;
        });
    }

    /** 落在低 2 格的台阶上：不炸，停住 100 tick 后移除，不留物品（design §2.0 第 6 条） */
    @GameTest(environment = "fakesoldiers-gametest:ac_tnt_minecart_dud", structure = "fakesoldiers-gametest:arena_open", maxTicks = 500)
    public void ac_tnt_minecart_dud(GameTestHelper ctx) {
        Fixture f = new Fixture(ctx);
        f.run("gt_tnt_dud", (leader, tick) -> {
            if (tick == 0) {
                f.setup(leader, 1, 1, StrikeSettings.Placement.AIR, TOP + 9);
                return false;
            }
            if (f.run == null) {
                if (!f.ringReady(tick)) return false;
                TntPlan.Settings t = NullStrike.settings(leader).tnt;
                t.waves = 1; t.gap = 20; t.gates = TntPlan.GATES_HALF; t.carts = 1; t.speed = TntPlan.SPEED_DEFAULT; t.spread = 0;
                var r = f.fire(leader, 9108);
                ctx.assertTrue(r.ok() && f.run.spawned == 1, "fire: " + r.text());
                // 开始以后（够高已判过）在落点铺一片台阶：顶面比出射点低 1.5 格 → 摔不够 3 格
                Vec3 from = f.run.shots.getFirst().from();
                BlockPos ledge = BlockPos.containing(from.x, from.y - 2, from.z);
                for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
                    BlockPos q = ledge.offset(dx, 0, dz);
                    if (ctx.getLevel().getBlockState(q).isAir()) ctx.getLevel().setBlockAndUpdate(q, Blocks.STONE.defaultBlockState());
                }
                return false;
            }
            TntBombard.Run r = f.run;
            if (r.impacts.size() + r.duds + r.expired + r.lost < r.spawned) {
                ctx.assertTrue(tick - f.start < 300, "dud not removed at +" + (tick - f.start));
                return false;
            }
            AABB box = ctx.getBounds();
            int carts = ctx.getLevel().getEntitiesOfClass(MinecartTNT.class, box, e -> true).size();
            int items = ctx.getLevel().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, box, e -> true).size();
            SoldierGameTests.log("AC-TNT-MINECART-1 dud: impacts %d, duds %d, removed at +%d, carts left %d, items %d", r.impacts.size(), r.duds, tick - f.start, carts, items);
            ctx.assertTrue(r.impacts.isEmpty() && r.duds == 1, "no explosion, one dud: impacts " + r.impacts.size() + ", duds " + r.duds);
            ctx.assertTrue(tick - f.start >= TntPlan.DUD_TICKS, "removed only after resting " + TntPlan.DUD_TICKS + " ticks");
            ctx.assertTrue(carts == 0 && items == 0, "nothing left behind: carts " + carts + ", items " + items);
            return true;
        });
    }

    // ---------------- 浮空高度（AC-GATE-HOVER-1）与被破坏的门（AC-GATE-INTACT-1），design/tnt_minecart.md §4 ----------------

    /** 悬空 8 座、平地：开门时按浮空高度标准（10）抬过，轰炸推算全部够高、落差都 ≥ 10 */
    @GameTest(environment = "fakesoldiers-gametest:ac_gate_hover_flat", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void ac_gate_hover_flat(GameTestHelper ctx) {
        hover(ctx, "gt_hover_flat", StrikeSettings.Placement.AIR, 8, 1, false);
    }

    /** 悬空 8 座、斜坡（地面每 4 格高 1 格）：同上 */
    @GameTest(environment = "fakesoldiers-gametest:ac_gate_hover_slope", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void ac_gate_hover_slope(GameTestHelper ctx) {
        hover(ctx, "gt_hover_slope", StrikeSettings.Placement.AIR, 8, 1, true);
    }

    /** 混合 4 座 × 2 层：贴地表那层不抬、不够高；悬空那层全部够高 */
    @GameTest(environment = "fakesoldiers-gametest:ac_gate_hover_mixed", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void ac_gate_hover_mixed(GameTestHelper ctx) {
        hover(ctx, "gt_hover_mixed", StrikeSettings.Placement.MIXED, 4, 2, false);
    }

    private static void hover(GameTestHelper ctx, String name, StrikeSettings.Placement placement, int gates, int layers, boolean slope) {
        Fixture f = new Fixture(ctx);
        f.run(name, (leader, tick) -> {
            if (tick == 0) {
                // 斜坡：地面顶面 y = 4 + x / 4（x 0–79），中心在 x = 40 的地面上（y = 14）；铺在 setup 平整场地之后、门开出来之前
                f.setup(leader, gates, layers, placement, slope ? 4 + C / 4 : TOP + 1);
                if (slope) for (int x = 0; x < 80; x++) for (int z = 0; z < 80; z++)
                    for (int y = TOP + 1; y < 4 + x / 4; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
                return false;
            }
            if (!f.ringReady(tick)) return false;
            var survey = TntBombard.survey(f.job, NullStrike.settings(leader).tnt, ctx.getLevel().getServer());
            List<BlockPos> stands = f.job.stands();
            List<Integer> hovering = new ArrayList<>();
            double ground = ctx.absolutePos(new BlockPos(C, TOP + 1, C)).getY();
            for (int i = 0; i < stands.size(); i++)
                if (placement != StrikeSettings.Placement.MIXED || stands.get(i).getY() > ground + 2) hovering.add(i);
            SoldierGameTests.log("AC-GATE-HOVER-1 %s: opened %d, hovering %s, probes %s", name, f.job.opened, hovering, survey.probes());
            ctx.assertTrue(f.job.opened == gates * layers, name + ": all gates open, opened " + f.job.opened);
            List<Integer> capable = survey.capable();
            for (int g : hovering) {
                ctx.assertTrue(capable.contains(g), name + ": hovering gate " + g + " not high enough for the bombardment");
                for (TntBombard.Probe p : survey.probes()) if (p.gate() == g)
                    ctx.assertTrue(p.drop() >= StrikeSettings.HoverHeight.STANDARD.drop - 1e-6, name + ": gate " + g + " drop " + p.drop() + " < 10");
            }
            if (placement == StrikeSettings.Placement.MIXED) {
                ctx.assertTrue(hovering.size() == gates && capable.size() == gates, name + ": high gates " + capable.size() + " / " + stands.size() + " (surface gates stay low)");
                for (int i = 0; i < stands.size(); i++) if (!hovering.contains(i))
                    ctx.assertTrue(Math.abs(stands.get(i).getY() - ground) <= 1, "surface gate " + i + " not lifted: " + stands.get(i));
            } else ctx.assertTrue(capable.size() == stands.size(), name + ": high gates " + capable.size() + " / " + stands.size());
            return true;
        });
    }

    /**
     * 拆门（AC-GATE-INTACT-1）：挖掉第 0 座门一格重要框 → 原版熄门、门方块没了 → 之后的轰炸波不再从它喷、出兵不从它出；
     * 挖掉第 1 座门一个角 → 门照旧亮着、照样用（重要框的定义与原版一致）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_gate_intact_break", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_gate_intact_break(GameTestHelper ctx) {
        Fixture f = new Fixture(ctx);
        int[] brokeAt = {-1}, stage = {0}, pick = {-1, -1};
        List<net.minecraft.world.entity.decoration.ArmorStand> stands = new ArrayList<>();
        f.run("gt_gate_break", (leader, tick) -> {
            var w = ctx.getLevel();
            var server = w.getServer();
            if (tick == 0) {
                f.setup(leader, 4, 1, StrikeSettings.Placement.AIR, TOP + 1);
                return false;
            }
            if (f.run == null) {
                if (!f.ringReady(tick)) return false;
                TntPlan.Settings t = NullStrike.settings(leader).tnt;
                t.waves = 4; t.gap = 10; t.gates = 128; t.carts = 1; t.speed = TntPlan.SPEED_AUTO; t.spread = 0;
                var high = TntBombard.survey(f.job, t, server).capable();
                ctx.assertTrue(high.size() >= 2, "need two high gates: " + high);
                pick[0] = high.get(0);
                pick[1] = high.get(1);
                // 门 B：挖掉一个角（不是重要框）
                BlockPos corner = null;
                for (BlockPos q : GtGates.frameBlocks(f.job, pick[1], false)) if (!GtGates.frameBlocks(f.job, pick[1], true).contains(q)) { corner = q; break; }
                w.setBlockAndUpdate(corner, Blocks.AIR.defaultBlockState());
                var r = f.fireKeep(leader, 9201);
                ctx.assertTrue(r.ok() && f.run.survey.capable().containsAll(java.util.List.of(pick[0], pick[1])), "fire: " + r.text());
                return false;
            }
            TntBombard.Run r = f.run;
            if (brokeAt[0] < 0 && tick - f.start >= 2) {
                // 第一波喷完后由玩家（开门人）挖掉门 A 的一格重要框（侧边中间）：走玩家挖方块的同一条路（tryBreakBlock）
                BlockPos side = GtGates.frameBlocks(f.job, pick[0], true).get(1);
                ctx.assertTrue(leader.gameMode.destroyBlock(side) && w.getBlockState(side).isAir(), "the player broke a frame block of gate A");
                brokeAt[0] = r.shots.size();
                return false;
            }
            if (brokeAt[0] >= 0 && stage[0] == 0) {
                boolean portalGone = GtGates.portalBlocks(f.job, pick[0]).stream().noneMatch(q -> w.getBlockState(q).is(Blocks.NETHER_PORTAL));
                boolean cornerLit = GtGates.portalBlocks(f.job, pick[1]).stream().allMatch(q -> w.getBlockState(q).is(Blocks.NETHER_PORTAL));
                ctx.assertTrue(portalGone, "vanilla put out gate A after an important frame block was broken");
                ctx.assertTrue(cornerLit && f.job.intact(pick[1]), "a missing corner keeps gate B lit and intact");
                ctx.assertTrue(!f.job.intact(pick[0]) && f.job.intactCount() == 3, "gate A counted destroyed: intact " + f.job.intactCount());
                stage[0] = 1;
            }
            if (stage[0] == 1) {
                if (!r.finished()) return false;
                for (int k = brokeAt[0]; k < r.shots.size(); k++)
                    ctx.assertTrue(r.shots.get(k).gate() != pick[0], "a cart came out of destroyed gate A after it broke: " + r.shots.get(k));
                ctx.assertTrue(r.brokenSkips == 3, "gate A skipped in each later wave: " + r.brokenSkips);
                // 出兵：6 个带 ns.deploy 的盔甲架，按开门人的设置分批送；没有一个落在第 0 座门
                for (int i = 0; i < 6; i++) {
                    var st = ctx.spawn(net.minecraft.world.entity.EntityType.ARMOR_STAND, new Vec3(8.5 + i, TOP + 1, 8.5));
                    st.addTag(StrikeJob.DEPLOY_TAG);
                    stands.add(st);
                }
                String no = f.job.deploying.deploy(server, null);
                ctx.assertTrue(no == null, "deploy: " + no);
                stage[0] = 2;
                return false;
            }
            if (stage[0] == 2) {
                if (!f.job.roundDone) {
                    ctx.assertTrue(tick - f.start < 800, "deploy round not finished");
                    return false;
                }
                Vec3 dead = Vec3.atBottomCenterOf(GtGates.spawnOf(f.job, pick[0]));
                int atDead = 0, sent = 0;
                for (var st : stands) {
                    if (!st.getTags().contains(StrikeJob.DEPLOY_TAG)) sent++;
                    if (st.position().distanceToSqr(dead) < 1.0) atDead++;
                }
                SoldierGameTests.log("AC-GATE-INTACT-1 break: shots %d (broke after %d), skipped at destroyed %d, deployed %d, at destroyed gate %d", r.shots.size(), brokeAt[0], r.brokenSkips, sent, atDead);
                // 别的测试的 ns.deploy 实体也可能被同时取走（出兵取全服带标签的），只要求本测试的盔甲架有人出门、没有一个从坏门出
                ctx.assertTrue(sent >= 1 && atDead == 0, "deployed " + sent + " / 6, " + atDead + " came out of the destroyed gate");
                for (var st : stands) st.discard();
                return true;
            }
            return false;
        });
    }

    /** 门全被拆：轰炸、出兵都只提示「门都被破坏了：重新开门」，主面板 TNT 格说明同一句 */
    @GameTest(environment = "fakesoldiers-gametest:ac_gate_intact_all", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void ac_gate_intact_all(GameTestHelper ctx) {
        Fixture f = new Fixture(ctx);
        f.run("gt_gate_all", (leader, tick) -> {
            var w = ctx.getLevel();
            if (tick == 0) {
                f.setup(leader, 4, 1, StrikeSettings.Placement.AIR, TOP + 1);
                return false;
            }
            if (!f.ringReady(tick)) return false;
            if (tick > 200) return true;
            if (f.job.intactCount() > 0) {
                for (int i = 0; i < f.job.gateCount(); i++) w.setBlockAndUpdate(GtGates.frameBlocks(f.job, i, true).getFirst(), Blocks.AIR.defaultBlockState());
                return false;
            }
            var r = TntDeployment.fire(leader, f.job, 9202);
            ctx.assertTrue(!r.ok() && r.text().equals(TntBombard.ALL_DESTROYED), "bombardment refused: " + r.text());
            var st = ctx.spawn(net.minecraft.world.entity.EntityType.ARMOR_STAND, new Vec3(8.5, TOP + 1, 8.5));
            st.addTag(StrikeJob.DEPLOY_TAG);
            String no = f.job.deploying.deploy(w.getServer(), null);
            st.discard();
            ctx.assertTrue(TntBombard.ALL_DESTROYED.equals(no), "deploy refused: " + no);
            StrikeJob other = NullStrike.job;
            io.github.noncontextual.playerecho.deploy.GtGates.current(f.job);
            try {
                StrikePanel.open(leader);
                var cell = leader.containerMenu.getSlot(StrikePanel.TNT_CELL).getItem();
                String lore = LoreAsserts.dump(cell);
                // 守则 15、16
                ctx.assertTrue(TntBombard.ALL_DESTROYED.equals(LoreAsserts.unavailable(cell)) && LoreAsserts.kv(cell, "完好") != null && LoreAsserts.kv(cell, "完好").startsWith("0 / 4"), "TNT cell says so: " + lore);
                leader.containerMenu.clicked(StrikePanel.TNT_CELL, 0, ClickType.PICKUP, leader);
                ctx.assertTrue(!TntBombard.running(leader), "left click only hints");
                leader.closeContainer();
            } finally {
                io.github.noncontextual.playerecho.deploy.GtGates.current(other);
            }
            return true;
        });
    }

    /**
     * 地形破坏开着、两层贴紧悬空门（design §4.4 B，AI 助手代定 11-12）：本圈轰炸的矿车不破坏本圈门的方块——计划的矿车全部喷出、
     * 没有一辆因门坏跳过、轰炸完 8 座门都完好，地形照炸；之后一颗普通的点燃 TNT 放在门边照样把门炸熄
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_gate_intact_own_tnt", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_gate_intact_own_tnt(GameTestHelper ctx) {
        Fixture f = new Fixture(ctx);
        int[] stage = {0}, tntAt = {-1};
        f.run("gt_gate_own_tnt", (leader, tick) -> {
            var w = ctx.getLevel();
            if (tick == 0) {
                f.setup(leader, 4, 2, StrikeSettings.Placement.AIR, TOP + 1);
                return false;
            }
            if (f.run == null) {
                if (!f.ringReady(tick)) return false;
                f.snapshot();
                f.blastTerrainOn();
                TntPlan.Settings t = NullStrike.settings(leader).tnt;
                t.waves = 8; t.gap = 10; t.gates = 128; t.carts = 2; t.speed = TntPlan.SPEED_AUTO; t.spread = 20;
                boolean saved = LeaderArmy.nul().terrain;
                LeaderArmy.nul().terrain = true;
                var r = f.fire(leader, 9203);
                LeaderArmy.nul().terrain = saved;
                ctx.assertTrue(r.ok() && ExplosionRules.tntTerrain, "fire with dev terrain on: " + r.text());
                return false;
            }
            TntBombard.Run r = f.run;
            if (stage[0] == 0) {
                if (!r.finished() || r.live() > 0) {
                    ctx.assertTrue(tick - f.start < 600, "still bombarding");
                    return false;
                }
                int ground = f.changed();
                SoldierGameTests.log("AC-GATE-INTACT-1 own TNT (B): spawned %d / %d, skipped at destroyed gates %d, gates intact %d / %d, blocks changed %d",
                        r.spawned, r.plan.total(), r.brokenSkips, f.job.intactCount(), f.job.gateCount(), ground);
                ctx.assertTrue(f.job.gateCount() == 8 && r.spawned == r.plan.total() && r.brokenSkips == 0 && r.skipped == 0,
                        "all planned carts fired: spawned " + r.spawned + " / " + r.plan.total() + ", skipped at destroyed gates " + r.brokenSkips + ", skipped " + r.skipped);
                ctx.assertTrue(f.job.intactCount() == 8, "own carts left the ring intact: " + f.job.intactCount() + " / 8");
                for (int i = 0; i < 8; i++)
                    for (BlockPos q : GtGates.frameBlocks(f.job, i, false)) ctx.assertTrue(w.getBlockState(q).is(Blocks.OBSIDIAN), "frame of gate " + i + " at " + q);
                ctx.assertTrue(ground > 0, "terrain still damaged with the switch on");
                // 普通 TNT：点燃放在第 0 座门的出兵格（紧挨门方块）
                Vec3 at = Vec3.atBottomCenterOf(GtGates.spawnOf(f.job, 0));
                var tnt = new net.minecraft.world.entity.item.PrimedTnt(w, at.x, at.y, at.z, null);
                tnt.setFuse(2);
                w.addFreshEntity(tnt);
                tntAt[0] = tick;
                stage[0] = 1;
                return false;
            }
            if (tick - tntAt[0] < 6) return false;
            ctx.assertTrue(!f.job.intact(0), "ordinary primed TNT next to gate 0 put it out");
            SoldierGameTests.log("AC-GATE-INTACT-1 ordinary TNT: gate 0 intact %s, ring intact %d / 8", f.job.intact(0), f.job.intactCount());
            return true;
        });
    }

    /** 一圈贴紧的悬空门（本测试自己开、自己推进、自己关）+ 地面 + 首领位置；轰炸记录与世界里同时存活的矿车数 */
    private static final class Fixture {
        final GameTestHelper ctx;
        StrikeJob job;
        Vec3 target;
        /** 开发者面板「TNT 矿车破坏地形」测试前的值；null = 本测试没动它 */
        private Boolean blastTerrain0;
        private Boolean armyTerrain0;
        private Map<Integer, Boolean> squadTerrain0;
        TntBombard.Run run;
        int start, maxSeen, tick;
        private final Map<BlockPos, BlockState> before = new HashMap<>();

        Fixture(GameTestHelper ctx) {
            this.ctx = ctx;
        }

        /** LeaderPanelGameTests.run 外面包一层：每 tick 先推进本测试的门，结束 / 出错都关门 */
        void run(String name, LeaderPanelGameTests.Scenario scenario) {
            LeaderPanelGameTests.run(ctx, name, (leader, t) -> {
                tick = t;
                try {
                    if (job != null && !job.finished) job.tick(ctx.getLevel().getServer());
                    boolean done = scenario.tick(leader, t);
                    if (done) close(leader);
                    return done;
                } catch (RuntimeException e) {
                    close(leader);
                    throw e;
                }
            });
        }

        /**
         * 测破坏地形时的行为：把开发者面板「TNT 矿车破坏地形」临时打开（12-12 起默认开；存档可能关着），结束时还原。
         * 开关在爆炸那一刻读，同一 environment 的测试同批跑
         */
        void blastTerrainOn() {
            blastTerrain(true);
        }

        void blastTerrain(boolean on) {
            if (blastTerrain0 == null) blastTerrain0 = ExplosionRules.tntTerrain;
            ExplosionRules.tntTerrain = on;
        }

        void conflictingTerrain(boolean dev) {
            if (armyTerrain0 == null) {
                armyTerrain0 = LeaderArmy.nul().terrain;
                squadTerrain0 = new HashMap<>(LeaderArmy.nul().squadTerrain);
            }
            LeaderArmy.nul().terrain = !dev;
            LeaderArmy.nul().squadTerrain.put(0, !dev);
        }

        private void close(ServerPlayer leader) {
            if (blastTerrain0 != null) ExplosionRules.tntTerrain = blastTerrain0;
            blastTerrain0 = null;
            if (armyTerrain0 != null) {
                LeaderArmy.nul().terrain = armyTerrain0;
                LeaderArmy.nul().squadTerrain.clear();
                LeaderArmy.nul().squadTerrain.putAll(squadTerrain0);
                armyTerrain0 = null;
            }
            TntBombard.stop(ctx.getLevel().getServer(), leader.getUUID());
            if (job != null && !job.finished) job.abort();
        }

        /** centreY = 开门中心的高度（悬空门开在中心高度、至少离地 4 格） */
        void setup(ServerPlayer leader, int gates, int layers, StrikeSettings.Placement placement, int centreY) {
            TntBombard.resetForTests(leader.getUUID());
            for (int x = 0; x < 80; x++) for (int z = 0; z < 80; z++) {
                for (int y = 0; y <= TOP; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
                for (int y = TOP + 1; y < 24; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.AIR);
            }
            Vec3 lead = ctx.absoluteVec(new Vec3(6.5, TOP + 1, 6.5));
            leader.teleportTo(ctx.getLevel(), lead.x, lead.y, lead.z, Set.of(), 0, 0, false);
            StrikeSettings s = new StrikeSettings();
            s.gates = gates; s.layers = layers; s.interval = 1; s.placement = placement; s.density = StrikeSettings.Density.PACKED;
            BlockPos c = ctx.absolutePos(new BlockPos(C, centreY, C));
            job = StrikeJob.create(ctx.getLevel(), c, s, leader.getUUID(), null, "gametest", Rng.seeded(4040));
            target = job.target(ctx.getLevel().getServer());
        }

        boolean ringReady(int tick) {
            ctx.assertTrue(tick < 200, "ring never opened: opened " + job.opened);
            return job.all && job.opened > 0;
        }

        /** 地形破坏关着开始（只在开始这一 tick 设，轰炸开始时读一次）：自己的矿车不炸熄门 */
        CommandResult fireKeep(ServerPlayer leader, long seed) {
            boolean saved = LeaderArmy.nul().terrain;
            LeaderArmy.nul().terrain = false;
            try {
                return fire(leader, seed);
            } finally {
                LeaderArmy.nul().terrain = saved;
            }
        }

        CommandResult fire(ServerPlayer leader, long seed) {
            var r = TntDeployment.fire(leader, job, seed);
            run = TntBombard.last(leader.getUUID());
            start = tick;
            return r;
        }

        /** 门开好以后、轰炸前的地面与空中方块（门框不算：轰炸前就在） */
        void snapshot() {
            ServerLevel w = ctx.getLevel();
            for (BlockPos q : BlockPos.betweenClosed(ctx.absolutePos(new BlockPos(C - 16, 0, C - 16)), ctx.absolutePos(new BlockPos(C + 16, 16, C + 16))))
                before.put(q.immutable(), w.getBlockState(q));
        }

        int changed() {
            int n = 0;
            for (var e : before.entrySet()) if (ctx.getLevel().getBlockState(e.getKey()) != e.getValue()) n++;
            return n;
        }

        /** 本测试场地里本次轰炸的矿车（别的测试的矿车不在这个盒子里） */
        void checkLive() {
            AABB box = ctx.getBounds();
            int live = ctx.getLevel().getEntitiesOfClass(MinecartTNT.class, box, TntBombard::isOurs).size();
            maxSeen = Math.max(maxSeen, live);
            ctx.assertTrue(live <= TntPlan.LIVE_CAP, live + " live bombardment carts (cap 64)");
        }
    }
}
