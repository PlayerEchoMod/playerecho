package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.ui.StrikeDrafts;
import io.github.noncontextual.playerecho.army.CommanderLetters;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StealthSites;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.unit.UnitCap;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.world.MsptGuard;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.HashSet;

/** 700 人规模（TODO 4zah，research/scale_700_1107.md；验收 AC.md「AC-SCALE」） */
public class Scale700GameTests {
    /** AC-SCALE-STEALTH-1 ②：一批 700 人在平地上分簇拿满站位；要的远超全部簇时仍整批拒绝 */
    @GameTest(environment = "fakesoldiers-gametest:ac_scale_stealth_sites", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void stealthSitesSplitIntoClusters(GameTestHelper ctx) {
        String name = "gt_scale_body";
        CritFixGameTests.floor(ctx);
        CritFixGameTests.spawn(ctx, name, new Vec3(10.5, 1, 12.5), 0);
        var world = ctx.getLevel();
        BlockPos centre = ctx.absolutePos(new BlockPos(10, 30, 12));
        int half = 40;
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            ServerPlayer body = world.getServer().getPlayerList().getPlayerByName(name);
            if (done[0] || body == null || body.tickCount < 2) return;
            done[0] = true;
            var chunks = new HashSet<net.minecraft.world.level.ChunkPos>();
            for (int dx = -half; dx <= half; dx += 8) for (int dz = -half; dz <= half; dz += 8) chunks.add(new net.minecraft.world.level.ChunkPos(centre.offset(dx, 0, dz)));
            try {
                for (var c : chunks) world.setChunkForced(c.x, c.z, true);
                for (int dx = -half; dx <= half; dx++) for (int dz = -half; dz <= half; dz++) {
                    world.setBlockAndUpdate(centre.offset(dx, 0, dz), Blocks.GLASS.defaultBlockState());
                    for (int dy = 1; dy <= 4; dy++) world.setBlockAndUpdate(centre.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                }
                var top = centre.above();
                var around = StealthSites.find(world, top, 700, body, StealthSites.DEFAULT_SPACING);
                var ahead = StealthSites.front(world, Vec3.atBottomCenterOf(top), 700, body, StealthSites.DEFAULT_SPACING);
                for (var sites : java.util.List.of(around, ahead)) {
                    ctx.assertTrue(sites.size() == 700, "700 sites expected, got " + sites.size());
                    var columns = new HashSet<Long>();
                    for (Vec3 s : sites) {
                        ctx.assertTrue(Math.abs(s.y - (centre.getY() + 1)) < 1e-6 && Math.abs(s.x - centre.getX() - .5) <= half && Math.abs(s.z - centre.getZ() - .5) <= half,
                                "site off the platform: " + s);
                        ctx.assertTrue(columns.add(BlockPos.asLong((int) Math.floor(s.x), 0, (int) Math.floor(s.z))), "two sites share a column: " + s);
                    }
                }
                ctx.assertTrue(StealthSites.find(world, top, 99999, body, StealthSites.DEFAULT_SPACING).isEmpty(), "a batch larger than every cluster together must still be refused whole");
                SoldierGameTests.log("AC-SCALE-STEALTH-1: find 700 / front 700 on an 81 x 81 platform");
            } finally {
                for (int dx = -half; dx <= half; dx++) for (int dz = -half; dz <= half; dz++) world.setBlockAndUpdate(centre.offset(dx, 0, dz), Blocks.AIR.defaultBlockState());
                for (var c : chunks) world.setChunkForced(c.x, c.z, false);
                CritFixGameTests.kill(ctx, name);
            }
            ctx.succeed();
        });
    }

    /**
     * AC-SCALE-COUNT-KEYS-1 ②：生成四格与模板指挥官格按数字键（SWAP button 0–6）直接设成 100–700；按 NULL 上限 / 指挥官字母收紧并告诉领袖；
     * 左右键 ±1、潜行 ±10 不变
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_scale_count_keys", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void numberKeysSetHeadcounts(GameTestHelper ctx) {
        String name = "gt_scale_keys";
        var server = ctx.getLevel().getServer();
        CritFixGameTests.floor(ctx);
        CritFixGameTests.spawn(ctx, name, new Vec3(10.5, 1, 12.5), 0);
        int cap0 = UnitCap.get();
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            ServerPlayer p = server.getPlayerList().getPlayerByName(name);
            if (done[0] || p == null || p.tickCount < 2) return;
            done[0] = true;
            try {
                p.getInventory().clearContent();
                ctx.assertTrue(GtFixtures.claim(p, "null", "spoke", "person:SpokeIsHere.null_leader") == null, "claim NULL and equip the leader");
                var totem = p.getOffhandItem().copy();
                p.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, net.minecraft.world.item.ItemStack.EMPTY);
                p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, totem);
                ctx.assertTrue(Tokens.carries(p, LeaderArmy.ROOT_KEYED), "leader needs a valid NULL totem");
                var s = NullStrike.settings(p);
                s.setCount(TroopFixture.SOLDIER.bot, 0); s.setCount(TroopFixture.GENERAL.bot, 0); s.setCount(TroopFixture.COMMANDER.bot, 0); s.setCount(TroopFixture.WRAITH.bot, 0);
                UnitCap.set(UnitCap.MAX);
                // panel_rules 守则 3：生成页改的是草稿（确认才写进设置），数量格的值从草稿读
                StrikePanel.openFeature(p, StrikePanel.View.ARMY);
                var h = (StrikePanel) p.containerMenu;
                var real = s;
                s = StrikeDrafts.draftSettings(p);
                java.util.function.BiConsumer<StrikePanel.Control, Integer> key = (c, button) ->
                        p.containerMenu.clicked(PanelFixtures.slot(StrikePanel.View.ARMY, c), button, net.minecraft.world.inventory.ClickType.SWAP, p);
                LeaderNotify.clear();
                key.accept(StrikePanel.Control.SOLDIERS, 2);
                ctx.assertTrue(s.count(TroopFixture.SOLDIER.bot) == 300, "key 3 sets soldiers to 300, got " + s.count(TroopFixture.SOLDIER.bot));
                key.accept(StrikePanel.Control.GENERALS, 0);
                ctx.assertTrue(s.count(TroopFixture.GENERAL.bot) == 100, "key 1 sets generals to 100, got " + s.count(TroopFixture.GENERAL.bot));
                key.accept(StrikePanel.Control.WRAITHS, 6);
                ctx.assertTrue(s.count(TroopFixture.WRAITH.bot) == 700, "key 7 sets wraiths to 700, got " + s.count(TroopFixture.WRAITH.bot));
                ctx.assertTrue(LeaderNotify.pending(p).stream().noneMatch(m -> m.contains("收紧")), "no clamp, no clamp note: " + LeaderNotify.pending(p));
                ctx.assertTrue(real.count(TroopFixture.SOLDIER.bot) == 0 && real.count(TroopFixture.GENERAL.bot) == 0, "the real generation counts stay until 确认 (rule 3)");
                h.clicked(PanelFixtures.slot(StrikePanel.View.ARMY, StrikePanel.Control.SOLDIERS), 0, net.minecraft.world.inventory.ClickType.PICKUP, p);
                ctx.assertTrue(s.count(TroopFixture.SOLDIER.bot) == 301, "left click still +1");
                h.clicked(PanelFixtures.slot(StrikePanel.View.ARMY, StrikePanel.Control.SOLDIERS), 1, net.minecraft.world.inventory.ClickType.QUICK_MOVE, p);
                ctx.assertTrue(s.count(TroopFixture.SOLDIER.bot) == 291, "shift right click still -10");
                key.accept(StrikePanel.Control.SOLDIERS, 7);
                key.accept(StrikePanel.Control.SOLDIERS, 40);
                ctx.assertTrue(s.count(TroopFixture.SOLDIER.bot) == 291, "keys 8 / 9 / F do nothing");
                LeaderNotify.clear();
                UnitCap.set(450);
                key.accept(StrikePanel.Control.SOLDIERS, 5);
                ctx.assertTrue(s.count(TroopFixture.SOLDIER.bot) == 450 && LeaderNotify.pending(p).stream().anyMatch(m -> m.contains("NULL 上限 450") && m.contains("600")),
                        "key 6 under cap 450 clamps to 450 and tells the leader: " + s.count(TroopFixture.SOLDIER.bot) + " " + LeaderNotify.pending(p));
                LeaderNotify.clear();
                int letters = BotSpawning.freeCommanderLetters(server);
                key.accept(StrikePanel.Control.COMMANDERS, 0);
                ctx.assertTrue(s.count(TroopFixture.COMMANDER.bot) == Math.min(letters, 100) && LeaderNotify.pending(p).stream().anyMatch(m -> m.contains("指挥官空字母 " + letters)),
                        "commanders clamp to the free letters " + letters + ": " + s.count(TroopFixture.COMMANDER.bot) + " " + LeaderNotify.pending(p));
                var lore = LoreAsserts.lines(p.containerMenu.getSlot(PanelFixtures.slot(StrikePanel.View.ARMY, StrikePanel.Control.SOLDIERS)).getItem());
                ctx.assertTrue("设为 100–700".equals(LoreAsserts.action(lore, "数字键 1–7")), "tooltip names the number keys (rule 2 hint lines): " + lore);
                // 模板：分配界面 → 模板管理 → 空模板
                for (var t : java.util.List.copyOf(SquadTemplates.of(p.getUUID(), StrikePanel.FACTION)))
                    LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(p), LeaderDispatcher.Action.of(StrikePanel.FACTION, "template", "delete", t.name()));
                SquadPanel.openAssign(p);
                p.containerMenu.clicked(SquadPanel.TPL_MGR, 0, net.minecraft.world.inventory.ClickType.PICKUP, p);
                int blank = p.containerMenu.slots.stream().filter(slot -> "空模板".equals(LoreAsserts.title(slot.getItem()))).findFirst().orElseThrow().index;
                p.containerMenu.clicked(blank, 0, net.minecraft.world.inventory.ClickType.PICKUP, p);
                ctx.assertTrue(p.containerMenu instanceof StrikePanel t && t.view() == StrikePanel.View.TEMPLATES, "template editor did not open: " + p.containerMenu);
                UnitCap.set(UnitCap.MAX);
                LeaderNotify.clear();
                p.containerMenu.clicked(PanelFixtures.slot(StrikePanel.View.TEMPLATES, StrikePanel.Control.TPL_COMMANDERS), 6, net.minecraft.world.inventory.ClickType.SWAP, p);
                var made = SquadTemplates.of(p.getUUID(), StrikePanel.FACTION);
                ctx.assertTrue(made.size() == 1 && made.getFirst().count(io.github.noncontextual.playerecho.army.TroopFixture.COMMANDER.bot) == CommanderLetters.MAX
                                && LeaderNotify.pending(p).stream().anyMatch(m -> m.contains("指挥官上限（A–Z） " + CommanderLetters.MAX)),
                        "template commanders clamp to 26: " + made + " " + LeaderNotify.pending(p));
                p.containerMenu.clicked(PanelFixtures.slot(StrikePanel.View.TEMPLATES, StrikePanel.Control.TPL_SOLDIERS), 3, net.minecraft.world.inventory.ClickType.SWAP, p);
                ctx.assertTrue(SquadTemplates.of(p.getUUID(), StrikePanel.FACTION).getFirst().count(io.github.noncontextual.playerecho.army.TroopFixture.SOLDIER.bot) == 400, "template soldiers key 4 = 400");
                for (var t : java.util.List.copyOf(SquadTemplates.of(p.getUUID(), StrikePanel.FACTION)))
                    LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(p), LeaderDispatcher.Action.of(StrikePanel.FACTION, "template", "delete", t.name()));
                SoldierGameTests.log("AC-SCALE-COUNT-KEYS-1: free letters %d", letters);
            } finally {
                UnitCap.set(cap0);
                LeaderNotify.clear();
                p.closeContainer();
                p.getInventory().clearContent();
                CritFixGameTests.kill(ctx, name);
            }
            ctx.succeed();
        });
    }

    /** AC-SCALE-MSPT-1 ③：MSPT 保护开着时已待命的照常出兵——2 座门、6 个待命盔甲架，分批式默认节拍与不开保护时相同 */
    @GameTest(environment = "fakesoldiers-gametest:ac_scale_mspt_deploy", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void throttleKeepsStagedDeploying(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 4311);
        SoldierGameTests.arena(ctx, 12);
        var w = ctx.getLevel();
        var server = w.getServer();
        if (NullStrike.job != null) DeploymentFixtures.abort();
        boolean enabled = MsptGuard.STATE.enabled;
        var probe = MsptGuard.probe;
        StrikeSettings s = new StrikeSettings();
        s.gates = 2; s.layers = 1; s.interval = 1; s.placement = StrikeSettings.Placement.SURFACE;
        StrikeJob job = StrikeJob.create(w, ctx.absolutePos(new BlockPos(40, 1, 44)), s, null, null, "gametest", io.github.noncontextual.playerecho.brain.core.Rng.seeded(4311));
        io.github.noncontextual.playerecho.deploy.GtGates.current(job);
        MsptGuard.STATE.reset();
        MsptGuard.STATE.enabled = true;
        MsptGuard.probe = () -> 60;
        var stands = new java.util.ArrayList<net.minecraft.world.entity.decoration.ArmorStand>();
        var out = new HashSet<net.minecraft.world.entity.Entity>();
        var exits = new java.util.TreeMap<Integer, Integer>();
        int[] stage = {0};
        Runnable cleanup = () -> {
            MsptGuard.probe = probe; MsptGuard.STATE.reset(); MsptGuard.STATE.enabled = enabled;
            if (NullStrike.job != null) DeploymentFixtures.abort();
            for (var a : stands) if (!a.isRemoved()) a.discard();
        };
        ctx.failIfEver(() -> {
            if (stage[0] == 9) return;
            try {
                for (var a : stands) if (!out.contains(a) && !a.getTags().contains(StrikeJob.DEPLOY_TAG)) { out.add(a); exits.merge(job.battle, 1, Integer::sum); }
                switch (stage[0]) {
                    case 0 -> {
                        if (!job.all || !MsptGuard.throttled()) return;
                        ctx.assertTrue(job.opened == 2, "expected 2 gates, opened " + job.opened);
                        for (int i = 0; i < 6; i++) {
                            Vec3 at = ctx.absoluteVec(new Vec3(4.5 + i, 1, 4.5));
                            var a = new net.minecraft.world.entity.decoration.ArmorStand(w, at.x, at.y, at.z);
                            a.addTag(StrikeJob.DEPLOY_TAG);
                            w.addFreshEntity(a);
                            stands.add(a);
                        }
                        ctx.assertTrue(NullStrike.deploy(server) == null, "deploy refused while throttled");
                        stage[0] = 1;
                    }
                    case 1 -> {
                        if (!job.roundDone) return;
                        var want = new java.util.TreeMap<>(java.util.Map.of(40, 2, 60, 2, 80, 2));
                        SoldierGameTests.log("AC-SCALE-MSPT-1 deploy while throttled: exits %s, done at %d, throttled %s", exits, job.battle, MsptGuard.throttled());
                        ctx.assertTrue(MsptGuard.throttled(), "the guard must have stayed on for the whole round");
                        ctx.assertTrue(exits.equals(want) && job.battle == 161, "throttled round must match the unthrottled schedule: " + exits + " done at " + job.battle);
                        stage[0] = 9;
                        cleanup.run();
                        SoldierGameTests.finish(ctx);
                    }
                    default -> {}
                }
            } catch (RuntimeException | AssertionError e) {
                stage[0] = 9;
                cleanup.run();
                throw e;
            }
        });
    }
}
