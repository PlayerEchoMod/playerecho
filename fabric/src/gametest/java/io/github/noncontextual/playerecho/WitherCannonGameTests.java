package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.ui.PanelClick;
import io.github.noncontextual.playerecho.ui.PanelFlow;
import io.github.noncontextual.playerecho.ui.PanelPresets;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.GtBot;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.boss.AutoSkills;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.boss.JamatoBoss;
import io.github.noncontextual.playerecho.deploy.GateBatches;
import io.github.noncontextual.playerecho.weapons.ExplosionRules;
import io.github.noncontextual.playerecho.weapons.WitherCannon;
import io.github.noncontextual.playerecho.weapons.WitherCannonPattern;
import io.github.noncontextual.playerecho.platform.CommandResult;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.Set;

/**
 * 凋灵炮（design/wither_cannon.md，AC-CANNON-1…4）：三种图样在 arena_escape 中心各开火一次，查生成数、出发高度、落点半径与方块破坏；
 * 面板格 37 右键进设置、左键开火，没有冷却（再开火照样开）。每项独立 environment（runner 按 environment 串行，齐射互不干扰）
 */
public class WitherCannonGameTests {
    /** 地面 y 0–3 四层石头（同一 tick 落地的相邻弹头会打穿薄地面），中心站在 y 4 */
    private static final int C = 112, FLOOR_R = 52, TOP = 3;
    /** 落点允许超出图样半径的余量（弹坑、命中点取整）；炮弹对爆炸免疫，不再被推歪 */
    private static final double SLACK = 4;

    /**
     * boss1130 凋零炮 / TNT 矿车错开（docs/waves/BOSS1130.md「自动炮击」）。11-30 起凋零炮走 AutoSkills.suppress（统一能力引擎），
     * TNT 矿车仍走 HandRecipes.fireRecipe：炮放完写 driver.lastHeavy，矿车在 HEAVY_GAP 内不准备；TNT 门批次挂着时 driver.heavyBusy 为真，炮不放。
     * heavyBusy 按 LeaderSkillDriver.tickLeaderSkills 的接法挂 tntBusy；目标「够不着」按配方 unreachable 直接写进 driver，不等墙钟
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_boss1130_artillery", structure = "fakesoldiers-gametest:arena_escape", maxTicks = 540)
    public void automaticArtilleryWaitsForTheOtherRecipe(GameTestHelper ctx) {
        var world = ctx.getLevel();
        var server = world.getServer();
        var spec = BossSummons.spec("spokeishere");
        var army = LeaderArmy.nul();
        String era = army.preset().id();
        army.changePreset(server, spec.preset());
        Vec3 origin = ctx.absoluteVec(new Vec3(C + 0.5, 1, C + 0.5));
        var leader = GtBots.spawn(server, "gt_boss30_cannon", origin, 0, 0, world.dimension().identifier());
        var enemy = GtBots.spawn(server, "gt_boss30_target", origin.add(32, 0, 0), 0, 0, world.dimension().identifier());
        ctx.assertTrue(leader != null && enemy != null, "artillery fixture players are present");
        BossSummons.Instance instance;
        JamatoBoss.Recipe cannon = null;
        java.lang.reflect.Method fire, suppress, busy;
        java.lang.reflect.Constructor<?> context;
        java.lang.reflect.Field pending, heavyBusy;
        int heavyGap;
        try {
            var type = BossSummons.Instance.class;
            var ctor = type.getDeclaredConstructors()[0];
            ctor.setAccessible(true);
            instance = (BossSummons.Instance) ctor.newInstance(spec, army, world, leader.blockPosition(), null, null, 0f, era, enemy.getUUID(), null, null,
                    server.getTickCount() - 200);
            fire = Class.forName("io.github.noncontextual.playerecho.boss.HandRecipes").getDeclaredMethod("fireRecipe", MinecraftServer.class, type, ServerPlayer.class,
                    ServerPlayer.class, String.class, int.class);
            fire.setAccessible(true);
            busy = Class.forName("io.github.noncontextual.playerecho.boss.HandRecipes").getDeclaredMethod("tntBusy", type, ServerPlayer.class);
            busy.setAccessible(true);
            var rows = Class.forName("io.github.noncontextual.playerecho.boss.LeaderSkillDriver").getDeclaredMethod("abilityRows", type);
            rows.setAccessible(true);
            for (Object row : (java.util.List<?>) rows.invoke(null, instance))
                if (AutoSkills.SUPPRESS.equals(((JamatoBoss.Recipe) row).ability())) cannon = (JamatoBoss.Recipe) row;
            var gap = Class.forName("io.github.noncontextual.playerecho.boss.HandRecipes").getDeclaredField("HEAVY_GAP");
            gap.setAccessible(true);
            heavyGap = gap.getInt(null);
            var ctxType = Class.forName(AutoSkills.class.getName() + "$Ctx");
            context = ctxType.getDeclaredConstructors()[0];
            context.setAccessible(true);
            suppress = AutoSkills.class.getDeclaredMethod("suppress", ctxType, JamatoBoss.Recipe.class);
            suppress.setAccessible(true);
            pending = type.getDeclaredField("tntBatch");
            pending.setAccessible(true);
            heavyBusy = AutoSkills.Driver.class.getDeclaredField("heavyBusy");
            heavyBusy.setAccessible(true);
            heavyBusy.set(instance.driver, (java.util.function.BooleanSupplier) () -> {
                try {
                    return (boolean) busy.invoke(null, instance, leader);
                } catch (ReflectiveOperationException failure) {
                    throw new IllegalStateException(failure);
                }
            });
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
        ctx.assertTrue(cannon != null, "spokeishere's leader skills carry a witherCannon ability row");
        JamatoBoss.Recipe row = cannon;
        var driver = instance.driver;
        // 本用例测静默期之后的自动炮（召唤后首波静默由 quietCannon 管，另有用例）
        driver.cannonQuietUntil = server.getTickCount();
        // tactical 行发 AUTO_BARRAGE（c1f1e19e2），首波发数取自它，不取行里的 count
        int firstWave;
        try {
            var barrage = AutoSkills.class.getDeclaredField("AUTO_BARRAGE");
            barrage.setAccessible(true);
            firstWave = ((WitherCannonPattern.Template) barrage.get(null)).waves().getFirst().count();
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
        java.util.function.ToIntFunction<String> recipe = id -> {
            try {
                leader.snapTo(origin);
                enemy.snapTo(origin.add(32, 0, 0));
                return (int) fire.invoke(null, server, instance, leader, enemy, id, server.getTickCount());
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException(failure);
            }
        };
        java.util.function.Supplier<GateBatches.Batch> batchOf = () -> {
            try {
                return (GateBatches.Batch) pending.get(instance);
            } catch (IllegalAccessException failure) {
                throw new IllegalStateException(failure);
            }
        };
        java.util.function.BooleanSupplier busyNow = () -> {
            try {
                return ((java.util.function.BooleanSupplier) heavyBusy.get(driver)).getAsBoolean();
            } catch (IllegalAccessException failure) {
                throw new IllegalStateException(failure);
            }
        };
        java.util.function.BooleanSupplier automaticCannon = () -> {
            try {
                leader.snapTo(origin);
                enemy.snapTo(origin.add(32, 0, 0));
                int now = server.getTickCount();
                driver.unreachableSince = now - (int) row.required("unreachable");
                return (boolean) suppress.invoke(null, context.newInstance(server, driver, leader, enemy, JamatoBoss.data(), now), row);
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException(failure);
            }
        };
        int fireAt = 5;
        WitherCannon.Volley[] volley = {null};
        ctx.runAtTickTime(fireAt, () -> {
            var before = WitherCannon.last;
            ctx.assertTrue(automaticCannon.getAsBoolean() && driver.lastHeavy == server.getTickCount(), "the automatic cannon launches and stamps driver.lastHeavy");
            volley[0] = WitherCannon.last;
            ctx.assertTrue(volley[0] != before && volley[0] != null && volley[0].pattern == WitherCannonPattern.Pattern.HEMISPHERE
                    && volley[0].spawned == firstWave && !volley[0].done(), "the cannon has real projectiles in flight (data pattern and count)");
            ctx.assertTrue(recipe.applyAsInt("tntMinecart") == 0 && batchOf.get() == null, "in-flight skulls (inside HEAVY_GAP) defer TNT preparation");
        });
        ctx.runAtTickTime(fireAt + heavyGap - 1, () -> {
            ctx.assertTrue(volley[0].done(), "the volley lands within HEAVY_GAP, so the gap covers the whole flight");
            ctx.assertTrue(recipe.applyAsInt("tntMinecart") == 0, "TNT still waits out HEAVY_GAP after the last heavy shot");
        });
        ctx.runAtTickTime(fireAt + heavyGap, () -> {
            ctx.assertTrue(recipe.applyAsInt("tntMinecart") == spec.abilityCooldown(), "TNT can prepare once HEAVY_GAP has passed");
            var batch = batchOf.get();
            ctx.assertTrue(batch != null && !batch.job.all, "TNT is pending before its gates open");
            ctx.assertTrue(busyNow.getAsBoolean(), "the pending TNT gate batch makes the driver heavy-busy");
            ctx.assertTrue(!automaticCannon.getAsBoolean() && WitherCannon.last == volley[0],
                    "a pending TNT gate batch defers another cannon launch");
            batch.job.abort();
            army.changePreset(server, era);
            GtBots.kill(server, leader.getName().getString());
            GtBots.kill(server, enemy.getName().getString());
            ctx.succeed();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_cannon_disc", structure = "fakesoldiers-gametest:arena_escape", maxTicks = 600)
    public void ac_cannon_disc(GameTestHelper ctx) {
        volley(ctx, "gt_cannon_disc", WitherCannonPattern.Pattern.DISC, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_cannon_hemisphere", structure = "fakesoldiers-gametest:arena_escape", maxTicks = 600)
    public void ac_cannon_hemisphere(GameTestHelper ctx) {
        volley(ctx, "gt_cannon_hemi", WitherCannonPattern.Pattern.HEMISPHERE, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_cannon_multiround", structure = "fakesoldiers-gametest:arena_escape", maxTicks = 600)
    public void ac_cannon_multiround(GameTestHelper ctx) {
        volley(ctx, "gt_cannon_multi", WitherCannonPattern.Pattern.MULTIROUND, false);
    }

    /**
     * mobGriefing = true 但设置「不破坏方块」：地面完好；从面板开火（panel_rules 守则 3：主面板「凋零轨道炮」格只进它的设置 + 确认页，页里 53「开炮」才开火，开完回主面板）；
     * 没有冷却，紧接着再开火照样开（作者 11-07「去掉 cd 设计」）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_cannon_keep", structure = "fakesoldiers-gametest:arena_escape", maxTicks = 600)
    public void ac_cannon_keep_panel_cooldown(GameTestHelper ctx) {
        WitherCannon.Volley[] v = {null};
        boolean terrain0 = ExplosionRules.cannonTerrain;
        LeaderPanelGameTests.run(ctx, "gt_cannon_keep", (player, tick) -> {
            if (tick == 0) {
                setup(ctx, player, WitherCannonPattern.Pattern.DISC);
                ExplosionRules.cannonTerrain = true;
                StrikePanel.open(player);
                WitherCannon.Volley before = WitherCannon.last;
                player.containerMenu.clicked(StrikePanel.CANNON_CELL, 1, ClickType.PICKUP, player);
                ctx.assertTrue(player.containerMenu instanceof StrikePanel p && p.view() == StrikePanel.View.CANNON && WitherCannon.last == before,
                        "right-click opens the cannon editor without firing");
                ctx.assertTrue(player.containerMenu.getSlot(PanelClick.CONFIRM).getItem().getHoverName().getString().equals(PanelFlow.FIRE), "editor names its firing action");
                player.containerMenu.clicked(27, 1, ClickType.PICKUP, player);
                String faction=((StrikePanel)player.containerMenu).army().faction;
                var preset=PanelPresets.read(player.getUUID(),faction,"cannon",1);
                ctx.assertTrue(preset!=null && !preset.has("blocks") && PanelPresets.read(player.getUUID(),faction,"tnt",1)==null,
                        "cannon profile is separate from TNT and terrain rules");
                int countSlot=PanelFixtures.slot(StrikePanel.View.CANNON,StrikePanel.Control.CANNON_COUNT);
                player.containerMenu.clicked(countSlot,0,ClickType.PICKUP,player);
                LeaderPanelGameTests.rejectWorldWrites(ctx,()->player.containerMenu.clicked(27,1,ClickType.PICKUP,player));
                ctx.assertTrue(preset.equals(PanelPresets.read(player.getUUID(),faction,"cannon",1)), "failed overwrite preserves prior preset");
                player.containerMenu.clicked(27, 0, ClickType.PICKUP, player);
                ctx.assertTrue(WitherCannon.last == before && player.containerMenu.getSlot(27).getItem().getHoverName().getString().equals("✔ 预设 1"),
                        "saving and loading the cannon preset only selects the draft");
                var saved=player.containerMenu.getSlot(27).getItem();String savedLore=LoreAsserts.dump(saved);
                ctx.assertTrue("载入到本页草稿".equals(LoreAsserts.left(saved)) && "保存本页参数".equals(LoreAsserts.right(saved))
                        && LoreAsserts.kv(saved,"打击中心")!=null && LoreAsserts.kv(saved,"图样")!=null && LoreAsserts.kv(saved,LoreAsserts.kv(saved,"图样")+"弹头数")!=null,"saved cannon preset: "+savedLore);
                player.containerMenu.clicked(PanelClick.CONFIRM, 0, ClickType.PICKUP, player);
                v[0] = WitherCannon.last;
                ctx.assertTrue(v[0] != before && v[0] != null && v[0].leader.equals(player.getUUID()), "开炮 on the page fires");
                ctx.assertTrue(player.containerMenu instanceof StrikePanel p && p.view() == StrikePanel.View.MAIN, "after firing the panel returns to the main panel (rule 7)");

                checkSpawns(ctx, v[0], WitherCannonPattern.Pattern.DISC);
                var again = dispatch(player, "fire");
                ctx.assertTrue(again.ok() && WitherCannon.last != v[0], "no cooldown: an immediate second shot fires: " + again.text());
                ExplosionRules.cannonTerrain = false;
                return false;
            }
            try {
                boolean done = finished(ctx, v[0], tick, false);
                if (done) ExplosionRules.cannonTerrain = terrain0;
                return done;
            } catch (RuntimeException failure) {
                ExplosionRules.cannonTerrain = terrain0;
                throw failure;
            }
        });
    }

    /**
     * WCSTOP1213（design/wither_cannon.md §1）：设置页「停止打击」只停点它的人名下的打击——剩余连发波次取消、在飞弹头清掉；
     * 别人（这里是另一名 Bot 发射者）的弹头照常落地。主面板连发中左键走同一条 stop
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_cannon_stop", structure = "fakesoldiers-gametest:arena_escape", maxTicks = 600)
    public void ac_cannon_stop(GameTestHelper ctx) {
        WitherCannon.Volley[] theirs = {null};
        ServerPlayer[] other = {null};
        boolean terrain0 = ExplosionRules.cannonTerrain;
        LeaderPanelGameTests.run(ctx, "gt_cannon_stop", (player, tick) -> {
            var server = ctx.getLevel().getServer();
            try {
                if (tick == 0) {
                    ExplosionRules.cannonTerrain = false;
                    setup(ctx, player, WitherCannonPattern.Pattern.DISC);
                    ctx.assertTrue(dispatch(player, "set", "count", "disc", "100").ok(), "count");
                    var s = io.github.noncontextual.playerecho.deploy.NullStrike.settings(player, LeaderArmy.nul()).cannon;
                    s.extraWaves.clear();
                    s.extraWaves.add(new WitherCannonPattern.Wave(WitherCannonPattern.Pattern.DISC, 100, 0, s.diameter(), 60));
                    other[0] = GtBots.spawn(server, "gt_cannon_other", ctx.absoluteVec(new Vec3(C + 0.5, TOP + 1, C - FLOOR_R + 2.5)), 0, 0, ctx.getLevel().dimension().identifier());
                    ctx.assertTrue(other[0] != null, "second shooter present");

                    StrikePanel.open(player);
                    player.containerMenu.clicked(StrikePanel.CANNON_CELL, 1, ClickType.PICKUP, player);
                    int stop = PanelFixtures.slot(StrikePanel.View.CANNON, StrikePanel.Control.CANNON_STOP);
                    ctx.assertTrue(stop == PanelFixtures.slot(StrikePanel.View.TNT, StrikePanel.Control.TNT_STOP), "stop sits where the TNT page has its stop");
                    ctx.assertTrue(name(player, stop).equals("当前没有打击"), "idle stop cell: " + name(player, stop));

                    var r = dispatch(player, "fire");
                    ctx.assertTrue(r.ok() && WitherCannon.salvoActive(player.getUUID()), "two-wave salvo started: " + r.text());
                    WitherCannon.Volley mine = WitherCannon.last;
                    theirs[0] = WitherCannon.launch(ctx.getLevel(), other[0], ctx.absolutePos(new BlockPos(C, TOP + 1, C)), WitherCannonPattern.Pattern.DISC, 50);
                    var running = WitherCannon.running(player.getUUID());
                    ctx.assertTrue(running.salvos() == 1 && running.skulls() == 100, "running before stop: " + running);

                    player.containerMenu.clicked(StrikePanel.CANNON_CELL, 1, ClickType.PICKUP, player);
                    ctx.assertTrue(player.containerMenu instanceof StrikePanel p && p.view() == StrikePanel.View.CANNON, "back on the cannon page");
                    ctx.assertTrue(name(player, stop).equals("停止打击"), "live stop cell: " + name(player, stop));
                    player.containerMenu.clicked(stop, 0, ClickType.PICKUP, player);
                    ctx.assertTrue(!WitherCannon.running(player.getUUID()).any() && !WitherCannon.salvoActive(player.getUUID()), "stop cleared my strike: " + WitherCannon.running(player.getUUID()));
                    ctx.assertTrue(mine.expired == mine.spawned && mine.done(), "my in-flight warheads removed: " + mine.expired + " / " + mine.spawned);
                    long myWarheads = 0;
                    for (var e : ctx.getLevel().getAllEntities())
                        if (WitherCannon.isWarhead(e) && !e.isRemoved() && e instanceof net.minecraft.world.entity.projectile.Projectile pr && player.getUUID().equals(pr.getOwner() == null ? null : pr.getOwner().getUUID())) myWarheads++;
                    ctx.assertTrue(myWarheads == 0, "no warhead of mine left in the world: " + myWarheads);
                    ctx.assertTrue(WitherCannon.running(other[0].getUUID()).skulls() == 50, "the other shooter's strike keeps flying");
                    ctx.assertTrue(dispatch(player, "stop").text().equals("当前没有进行中的凋零轨道炮打击"), "second stop has nothing to stop");

                    ctx.assertTrue(dispatch(player, "fire").ok() && WitherCannon.salvoActive(player.getUUID()), "salvo again");
                    StrikePanel.open(player);
                    player.containerMenu.clicked(StrikePanel.CANNON_CELL, 0, ClickType.PICKUP, player);
                    ctx.assertTrue(!WitherCannon.running(player.getUUID()).any(), "main-panel left click during a salvo stops it the same way");
                    return false;
                }
                if (tick < 80) return false;
                ctx.assertTrue(!WitherCannon.running(player.getUUID()).any(), "no later wave of mine after stop");
                if (!theirs[0].done()) {
                    ctx.assertTrue(tick < 400, "other volley still flying: " + theirs[0].impacts.size() + " / " + theirs[0].spawned);
                    return false;
                }
                ctx.assertTrue(theirs[0].expired == 0 && theirs[0].impacts.size() == 50, "other shooter's warheads all landed: " + theirs[0].impacts.size());
                done(server, player, terrain0);
                return true;
            } catch (RuntimeException failure) {
                done(server, player, terrain0);
                throw failure;
            }
        });
    }

    /**
     * WCTARGET1213（design/wither_cannon.md §1）：打击中心「指定 Boss / 兵」列出 Boss 首领、具名兵与独立 Bot（不列普通 Bot），
     * 选中后存成实体中心并按它开炮
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_cannon_targets", structure = "fakesoldiers-gametest:arena_escape", maxTicks = 900)
    public void ac_cannon_targets(GameTestHelper ctx) {
        String named = "LettuceK";
        String fighter = "gt_cannon_solo";
        ServerPlayer[] plain = {null};
        boolean terrain0 = ExplosionRules.cannonTerrain;
        LeaderPanelGameTests.run(ctx, "gt_cannon_tgt", (player, tick) -> {
            var server = ctx.getLevel().getServer();
            try {
                if (tick == 0) {
                    ExplosionRules.cannonTerrain = false;
                    setup(ctx, player, WitherCannonPattern.Pattern.DISC);
                    ctx.assertTrue(dispatch(player, "set", "count", "disc", "20").ok(), "count");
                    io.github.noncontextual.playerecho.deploy.NullStrike.settings(player, LeaderArmy.nul()).cannon.extraWaves.clear();
                    plain[0] = GtBots.spawn(server, "gt_cannon_plain", ctx.absoluteVec(new Vec3(C + 0.5, TOP + 1, C + 20.5)), 0, 0, ctx.getLevel().dimension().identifier());
                    ctx.assertTrue(GtFixtures.fighter(ctx.getLevel(), ctx.absoluteVec(new Vec3(C - 20.5, TOP + 1, C + 0.5)),
                            fighter, player.getUUID(), false), "fighter queued");
                    String ref = "preset:person:LettuceK.law_leader";
                    var selected = GtBot.select(player.getUUID(), ref, null, null, null, null, 2);
                    ctx.assertTrue(server.getPlayerList().getPlayerByName(named) == null
                            && selected.member(ctx.getLevel(), ctx.absoluteVec(new Vec3(C + 20.5, TOP + 1, C + 0.5)),
                            0, Position.bot(ref, 1), true), "named person queued");
                    var boss = io.github.noncontextual.playerecho.ui.CannonTargets.list(server, java.util.List.of(plain[0].getUUID()), java.util.List.of());
                    ctx.assertTrue(boss.size() == 1 && boss.getFirst().group() == io.github.noncontextual.playerecho.ui.CannonTargets.Group.BOSS, "boss leaders are listed as Boss: " + boss);
                    return false;
                }
                ServerPlayer f = server.getPlayerList().getPlayerByName(fighter), n = server.getPlayerList().getPlayerByName(named);
                if (f == null || n == null || f.tickCount < 3 || n.tickCount < 3) {
                    ctx.assertTrue(tick < 600, "units did not join: fighter " + f + ", named " + n);
                    return false;
                }
                var member = NullArmy.unitOf(n);
                ctx.assertTrue(member != null && !member.standalone() && "preset:person:LettuceK.law_leader".equals(member.spec.bot())
                        && !member.spec.placement().leader() && TroopFixture.of(member) == null,
                        "the selected named Bot is a plain member, not the leader and not a troop: " + member.spec);
                var all = io.github.noncontextual.playerecho.ui.CannonTargets.list(server, java.util.List.of(), NullArmy.soldiers());
                java.util.Map<String, io.github.noncontextual.playerecho.ui.CannonTargets.Group> groups = new java.util.HashMap<>();
                for (var t : all) groups.put(t.body().getName().getString(), t.group());
                ctx.assertTrue(groups.get(f.getName().getString()) == io.github.noncontextual.playerecho.ui.CannonTargets.Group.STANDALONE, "fighter listed as standalone: " + groups);
                ctx.assertTrue(groups.get(named) == io.github.noncontextual.playerecho.ui.CannonTargets.Group.NAMED, "person listed as named: " + groups);
                ctx.assertTrue(!groups.containsKey("gt_cannon_plain") && !groups.containsKey(player.getName().getString()), "plain bots and players stay out: " + groups);

                StrikePanel.open(player);
                player.containerMenu.clicked(StrikePanel.CANNON_CELL, 1, ClickType.PICKUP, player);
                player.containerMenu.clicked(PanelFixtures.slot(StrikePanel.View.CANNON, StrikePanel.Control.CANNON_CENTRE), 0, ClickType.PICKUP, player);
                int units = find(player, "指定 Boss / Bot");
                ctx.assertTrue(units >= 0, "centre page offers Boss / Bot");
                player.containerMenu.clicked(units, 0, ClickType.PICKUP, player);
                int pick = find(player, named);
                ctx.assertTrue(pick >= 0 && find(player, f.getName().getString()) >= 0 && find(player, "gt_cannon_plain") < 0, "unit list shows named + standalone only");
                player.containerMenu.clicked(pick, 0, ClickType.PICKUP, player);
                ctx.assertTrue(player.containerMenu instanceof StrikePanel p && p.view() == StrikePanel.View.CANNON, "picking returns to the cannon page");
                WitherCannon.Volley before = WitherCannon.last;
                player.containerMenu.clicked(PanelClick.CONFIRM, 0, ClickType.PICKUP, player);
                var s = io.github.noncontextual.playerecho.deploy.NullStrike.settings(player, LeaderArmy.nul()).cannon;
                ctx.assertTrue(s.kind == io.github.noncontextual.playerecho.world.TargetKind.ENTITY && n.getUUID().equals(s.targetEntity), "saved as entity centre: " + s.kind + " " + s.targetEntity);
                ctx.assertTrue(WitherCannon.targetLabel(server, s).equals(named), "label " + WitherCannon.targetLabel(server, s));
                WitherCannon.Volley v = WitherCannon.last;
                ctx.assertTrue(v != before && v != null && v.spawned == 20 && Math.abs(v.centre.x - (n.blockPosition().getX() + 0.5)) < 1e-6
                        && Math.abs(v.centre.z - (n.blockPosition().getZ() + 0.5)) < 1e-6, "fired at the named soldier");
                WitherCannon.stop(player.getUUID());
                GtBots.kill(server, fighter);
                GtBots.kill(server, named);
                GtBots.kill(server, "gt_cannon_plain");
                ExplosionRules.cannonTerrain = terrain0;
                return true;
            } catch (RuntimeException failure) {
                WitherCannon.stop(player.getUUID());
                ExplosionRules.cannonTerrain = terrain0;
                throw failure;
            }
        });
    }

    private static void done(MinecraftServer server, ServerPlayer player, boolean terrain0) {
        io.github.noncontextual.playerecho.deploy.NullStrike.settings(player, LeaderArmy.nul()).cannon.extraWaves.clear();
        WitherCannon.stop(player.getUUID());
        GtBots.kill(server, "gt_cannon_other");
        ExplosionRules.cannonTerrain = terrain0;
    }

    private static String name(ServerPlayer player, int slot) {
        return player.containerMenu.getSlot(slot).getItem().getHoverName().getString();
    }

    /** 当前菜单里名字（去掉「✔ 」）等于 label 的第一格；没有 = −1 */
    private static int find(ServerPlayer player, String label) {
        for (int i = 0; i < Math.min(54, player.containerMenu.slots.size()); i++) {
            String n = name(player, i);
            if (n.equals(label) || n.equals("✔ " + label)) return i;
        }
        return -1;
    }

    /** 「跟随规则」= 开发者面板「凋零轨道炮破坏地形」开着时的行为（12-12 起默认开；存档可能关着）：测试期间打开、结束还原；同一 environment 的测试同批跑 */
    private static void volley(GameTestHelper ctx, String name, WitherCannonPattern.Pattern pattern, boolean expectDamage) {
        WitherCannon.Volley[] v = {null};
        boolean terrain0 = ExplosionRules.cannonTerrain;
        LeaderPanelGameTests.run(ctx, name, (player, tick) -> {
            if (tick == 0) {
                ExplosionRules.cannonTerrain = false;
                setup(ctx, player, pattern);
                var r = dispatch(player, "fire");
                ctx.assertTrue(r.ok() && r.text().startsWith("凋零轨道炮：" + pattern.label + " " + pattern.defaultCount + " 发"), "fire: " + r.text());
                v[0] = WitherCannon.last;
                checkSpawns(ctx, v[0], pattern);
                int tagged = 0;
                for (var entity : ctx.getLevel().getAllEntities()) if (WitherCannon.isWarhead(entity)) {
                    ctx.assertTrue(!entity.getTags().contains("playerecho.cannon_keep"), "new warheads never carry a local override");
                    entity.addTag("playerecho.cannon_keep");
                    tagged++;
                }
                ctx.assertTrue(tagged == v[0].spawned, "exercise old persisted warhead tags");
                ExplosionRules.cannonTerrain = true;
                return false;
            }
            try {
                boolean done = finished(ctx, v[0], tick, expectDamage);
                if (done) ExplosionRules.cannonTerrain = terrain0;
                return done;
            } catch (RuntimeException failure) {
                ExplosionRules.cannonTerrain = terrain0;
                throw failure;
            }
        });
    }

    /** 地面、靶子（实体中心）、首领挪到爆区外；图样走分发器，旧炮击地形命令被拒绝 */
    private static void setup(GameTestHelper ctx, ServerPlayer player, WitherCannonPattern.Pattern pattern) {
        for (int x = C - FLOOR_R; x <= C + FLOOR_R; x++)
            for (int z = C - FLOOR_R; z <= C + FLOOR_R + 12; z++)
                for (int y = 0; y <= TOP; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
        Vec3 lead = ctx.absoluteVec(new Vec3(C + 0.5, TOP + 1, C + FLOOR_R + 8.5));
        player.teleportTo(ctx.getLevel(), lead.x, lead.y, lead.z, Set.of(), 180, 0, false);
        ArmorStand stand = ctx.spawn(EntityType.ARMOR_STAND, new Vec3(C + 0.5, TOP + 1, C + 0.5));
        ctx.assertTrue(dispatch(player, "centre", "entity", stand.getStringUUID()).ok(), "entity centre");
        ctx.assertTrue(dispatch(player, "set", "pattern", pattern.id).ok(), "pattern");
        ctx.assertTrue(dispatch(player, "set", "count", pattern.id, String.valueOf(pattern.defaultCount)).ok(), "count");
        ctx.assertTrue(!dispatch(player, "set", "blocks", "keep").ok() && !dispatch(player, "set", "blocks", "follow").ok(), "obsolete local cannon overrides are refused");
    }

    private static CommandResult dispatch(ServerPlayer player, String... args) {
        String[] all = new String[args.length + 1];
        all[0] = "cannon";
        System.arraycopy(args, 0, all, 1, args.length);
        return LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(player), LeaderDispatcher.Action.of("null", "faction", all));
    }

    /** 生成数 = 设置数；全在中心上方、出发高度 = 中心 + 32 再随机抬 0–12（多轮另加层高） */
    private static void checkSpawns(GameTestHelper ctx, WitherCannon.Volley v, WitherCannonPattern.Pattern pattern) {
        ctx.assertTrue(v != null && v.pattern == pattern, "volley recorded");
        ctx.assertTrue(v.spawned == pattern.defaultCount && v.spawns.size() == pattern.defaultCount, pattern + " spawned " + v.spawned + " of " + pattern.defaultCount);
        double centreY = ctx.absolutePos(new BlockPos(C, TOP + 1, C)).getY();
        ctx.assertTrue(v.centre.y == centreY && v.baseY == centreY + WitherCannon.DROP_HEIGHT, "base " + v.baseY + " = centre " + centreY + " + 32");
        Set<Double> heights = new java.util.HashSet<>();
        for (Vec3 s : v.spawns) heights.add(s.y - v.baseY);
        double top = 12 + (pattern == WitherCannonPattern.Pattern.MULTIROUND ? WitherCannonPattern.MULTI_LAYERS[WitherCannonPattern.MULTI_LAYERS.length - 1] : 0);
        ctx.assertTrue(heights.size() > 100 && heights.stream().allMatch(h -> h >= 0 && h <= top), pattern + " start heights scattered within 0-" + top);
        long distinct = v.spawns.stream().map(s -> Math.round(s.x * 100) + "," + Math.round(s.y * 100) + "," + Math.round(s.z * 100)).distinct().count();
        ctx.assertTrue(distinct == v.spawns.size(), "every warhead at its own point");
    }

    /** 全部落地后：每颗都记到落点、都在图样半径 + 余量内；方块破坏按预期 */
    private static boolean finished(GameTestHelper ctx, WitherCannon.Volley v, int tick, boolean expectDamage) {
        if (!v.done()) {
            ctx.assertTrue(tick < 500, "volley still flying at tick " + tick + ": impacts " + v.impacts.size() + " / " + v.spawned);
            return false;
        }
        ctx.assertTrue(v.expired == 0 && v.impacts.size() == v.spawned, "all warheads impacted: " + v.impacts.size() + " / " + v.spawned + ", expired " + v.expired);
        double limit = WitherCannonPattern.landingRadius(v.pattern, WitherCannon.DROP_HEIGHT) + SLACK, worst = 0;
        for (Vec3 hit : v.impacts) worst = Math.max(worst, Math.hypot(hit.x - v.centre.x, hit.z - v.centre.z));
        ctx.assertTrue(worst <= limit, v.pattern + " farthest impact " + worst + " > " + limit);
        int broken = 0, r = (int) Math.ceil(limit);
        for (int x = C - r; x <= C + r; x++)
            for (int z = C - r; z <= C + r; z++)
                if (!ctx.getLevel().getBlockState(ctx.absolutePos(new BlockPos(x, TOP, z))).is(Blocks.STONE)) broken++;
        ctx.assertTrue(expectDamage ? broken > 0 : broken == 0, (expectDamage ? "mobGriefing=true + follow must break blocks" : "no block damage expected") + ", broken " + broken);
        return true;
    }
}
