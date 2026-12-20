package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.ui.DevFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import io.github.noncontextual.playerecho.ui.DevTools;
import io.github.noncontextual.playerecho.ui.JoinNotice;
import io.github.noncontextual.playerecho.ui.PanelSpec;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.ui.UxSettings;
import io.github.noncontextual.playerecho.boss.BossBlockRule;
import io.github.noncontextual.playerecho.army.BotJoinLines;
import io.github.noncontextual.playerecho.army.CommanderLetters;
import io.github.noncontextual.playerecho.army.HornControl;
import io.github.noncontextual.playerecho.army.Hostility;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderClick;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.TeamFriendlyFire;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitCap;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.weapons.ExplosionRules;
import io.github.noncontextual.playerecho.world.SpokeNight;
import io.github.noncontextual.playerecho.world.DeathSound;
import io.github.noncontextual.playerecho.input.Crosshair;
import io.github.noncontextual.playerecho.world.CarpetFall;
import io.github.noncontextual.playerecho.world.MsptGuard;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.access.Perm;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import io.github.noncontextual.playerecho.brain.core.Prof;

/** 首领面板与开发者工具（0.8.1，design/leader_vs_devtool.md，AC-DEV-1..4 / 7 / 8）与指挥官空闲散开（AC-HOME-2） */
public class DevGameTests {
    private static final int LEFT = 0, RIGHT = 1;

    @GameTest(environment = "fakesoldiers-gametest:ac_config_scope", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void ac_config_scope_real_button_restores_isolated_preferences(GameTestHelper ctx) {
        int[] stage={0}, oldCap={UnitCap.get()};
        var oldDig = new java.util.TreeMap<>(LeaderArmy.nul().squadDig);
        var oldPlace = new java.util.TreeMap<>(LeaderArmy.nul().squadPlace);
        io.github.noncontextual.playerecho.brain.core.Ceremony[] oldIdle=LeaderArmy.nul().ceremoniesCopy();
        UUID[] actorId={null};String[] life={null};
        UnitOrders.State[] oldOrder={null};Husk[] enemy={null};
        withBot(ctx,"gt_config_scope",true,(p,t)->{
            try {
                if(stage[0]==0) {
                    ctx.assertTrue(WorldState.configurationScope().equals("存档隔离"),"GameTest runs pin isolated (-Dplayerecho.configScopeDefault=isolated); the production default (shared, owner 11-18) is ConfigurationScopeTest");
                    ctx.assertTrue(GtFixtures.troop(p.level(),p.position().add(3,0,0),0,
                            TroopFixture.SOLDIER,p.getUUID(), false),"spawn a real unit before switching settings");
                    stage[0]=1;return false;
                }
                var u=NullArmy.units().values().stream().filter(unit->p.getUUID().equals(unit.owner)).findFirst().orElse(null);
                if(u==null)return false;
                if(actorId[0]==null){actorId[0]=u.id;life[0]=u.incarnation;u.command.hold(true);}
                var root=WorldState.root();var probe=new com.google.gson.JsonObject();root.add("configScopeProbe",probe);
                var army=LeaderArmy.nul();var squad=army.squads[1];oldOrder[0]=squad.state;
                enemy[0]=SoldierGameTests.dummy(ctx,new Vec3(18.5,1,10.5));
                var attack=new UnitOrders.Temp("attack",1,enemy[0].getUUID(),"scope target",null,squad.state.order());
                squad.state=new UnitOrders.State(squad.state.stance(),squad.state.order(),attack);
                UnitCap.set(23);DevFixtures.settings(p).count=7;
                army.squadDig.put(1,false); army.squadPlace.put(1,true);
                java.util.Arrays.fill(army.ceremonies, Ceremony.DEFAULT.withRight(Ceremony.Press.HOLD));
                HornControl.preferences(p).addProperty("targetKind","self");
                StrikePanel.openDev(p);var panel=(StrikePanel)p.containerMenu;
                // 守则 16 的 2B
                ctx.assertTrue(at(panel,StrikePanel.Control.CONFIG_SCOPE).getHoverName().getString().equals("配置")
                        && "存档隔离".equals(LoreAsserts.current(at(panel,StrikePanel.Control.CONFIG_SCOPE))),"show the actual isolated value: "+LoreAsserts.dump(at(panel,StrikePanel.Control.CONFIG_SCOPE)));
                // panel_rules 守则 2：状态格右键 = 上一个值；两个值的开关右键也切换
                GtFixtures.click(ctx, p, StrikePanel.Control.CONFIG_SCOPE, RIGHT);
                ctx.assertTrue(WorldState.configurationScope().equals("存档共享"),"right click on a two-value state cell switches it (rule 2)");
                ctx.assertTrue(WorldState.root()==root && root.get("configScopeProbe")==probe,"keep live journal object references");
                ctx.assertTrue(LeaderArmy.nul()==army && army.squads[1]==squad && squad.state.temp()==attack,"keep the actual pending attack command and army instance");
                ctx.assertTrue("存档共享".equals(LoreAsserts.current(at(panel,StrikePanel.Control.CONFIG_SCOPE))),"refresh the button value after switching: "+LoreAsserts.dump(at(panel,StrikePanel.Control.CONFIG_SCOPE)));
                UnitCap.set(34);DevFixtures.settings(p).count=9;
                army.squadDig.put(1,true); army.squadPlace.put(1,false);
                java.util.Arrays.fill(army.ceremonies, Ceremony.DEFAULT.withCrouch(Ceremony.Crouch.TAP));
                HornControl.preferences(p).addProperty("targetKind","crosshair");
                long beforeNight=p.level().getServer().overworld().getDayTime();
                if(!SpokeNight.on())SpokeNight.toggle(p.level().getServer());
                ctx.assertTrue(WorldState.save(),"persist the changed shared settings");
                String totem=WorldState.root().get("totemId").toString();
                GtFixtures.click(ctx, p, StrikePanel.Control.CONFIG_SCOPE, LEFT);
                ctx.assertTrue(UnitCap.get()==23 && DevFixtures.settings(p).count==7,"restore this world's isolated Dev preferences");
                ctx.assertTrue(!army.digAllowed(1) && army.placeAllowed(1),"restore independent permissions through the real configuration button");
                ctx.assertTrue(army.ceremony(1).equals(Ceremony.DEFAULT.withRight(Ceremony.Press.HOLD)),"restore isolated army ceremony through actual shared-profile adoption without replacing its army");
                ctx.assertTrue(HornControl.preferences(p).get("targetKind").getAsString().equals("self"),"restore this world's isolated horn target");
                ctx.assertTrue(!SpokeNight.on() && p.level().getServer().overworld().getDayTime()==beforeNight,"night settings restore this world's own time");
                ctx.assertTrue(LeaderArmy.nul()==army && squad.state.temp()==attack,"scope changes must not cancel the pending attack");
                ctx.assertTrue(WorldState.configurationScope().equals("存档隔离"),"leave the real instance in isolated mode");
                var actor=p.level().getServer().getPlayerList().getPlayer(u.id);
                ctx.assertTrue(actor!=null && actorId[0].equals(u.id) && life[0].equals(u.incarnation) && NullArmy.unitOf(actor)==u,
                        "configuration switching must retain the actual soldier and life");
                ctx.assertTrue(totem.equals(WorldState.root().get("totemId").toString()) && ArmyFixtures.isValid(p.getMainHandItem()),"preserve the world's actual valid totem identity");
                squad.state=oldOrder[0];army.ceremonies(oldIdle);enemy[0].discard();root.remove("configScopeProbe");
                army.squadDig.clear(); army.squadDig.putAll(oldDig); army.squadPlace.clear(); army.squadPlace.putAll(oldPlace);
                UnitCap.set(oldCap[0]);return true;
            } catch(RuntimeException failure) {
                if(WorldState.configurationScope().equals("存档共享"))WorldState.toggleConfigurationScope();
                if(oldOrder[0]!=null)LeaderArmy.nul().squads[1].state=oldOrder[0];
                LeaderArmy.nul().ceremonies(oldIdle);
                LeaderArmy.nul().squadDig.clear(); LeaderArmy.nul().squadDig.putAll(oldDig);
                LeaderArmy.nul().squadPlace.clear(); LeaderArmy.nul().squadPlace.putAll(oldPlace);
                if(enemy[0]!=null)enemy[0].discard();WorldState.root().remove("configScopeProbe");
                UnitCap.set(oldCap[0]);throw failure;
            }
        });
    }

    /**
     * 作者 11-17「我看二元开关不应该设置成两个呀，重新整理一下 dev 面板！」（panel_rules 守则 14）：开发者面板上每个两值设置恰好一格；
     * 左键点一次值翻转、存档（WorldState.root，save 时写入）里的值跟着变、名字「：开 / 关」与发光跟着变，再点一次翻回。
     * 作者 11-17「爆炸破坏点进去分为 破坏掉落物开关，tnt 矿车破坏开关……凋零轨道炮破坏开关」：爆炸破坏是一格入口，子面板四个开关同样各一格、点两下来回。
     * 配置（共享 / 隔离）会整份换设置，由 ac_config_scope 验两种点法
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_dev_switches", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void ac_dev_switches_one_cell_each(GameTestHelper ctx) {
        boolean mspt0 = MsptGuard.STATE.enabled, fall0 = CarpetFall.fakeFall(), dbg0 = InputSession.debug, desc0 = DevTools.itemDescriptions, join0 = JoinNotice.enabled, quiet0 = BotJoinLines.enabled,
                tnt0 = ExplosionRules.tntTerrain, orbital0 = ExplosionRules.orbitalTerrain, cannon0 = ExplosionRules.cannonTerrain, drops0 = ExplosionRules.drops;
        var abilities0 = io.github.noncontextual.playerecho.ui.GtDev.devAbilities();
        boolean bossPlace0 = BossBlockRule.PLACE.enabled, bossDig0 = BossBlockRule.DIG.enabled;
        var repertoire0 = io.github.noncontextual.playerecho.brain.assign.Repertoire.stored();
        withBot(ctx, "gt_dev_sw", true, (p, t) -> {
            MinecraftServer server = p.level().getServer();
            boolean spoke0 = SpokeNight.on(), sound0 = DeathSound.on();
            // 队内伤害：点击会写下显式的全服值并改每支队伍；不还原会让后面 ac_team_friendly_fire 的「存档没变」误判
            var ff0 = new com.google.gson.JsonObject();
            TeamFriendlyFire.store(ff0);
            var flags0 = new java.util.HashMap<String, Boolean>();
            for (var team : server.getScoreboard().getPlayerTeams()) flags0.put(team.getName(), team.isAllowFriendlyFire());
            try {
                var root = WorldState.root();
                java.util.function.Function<String, com.google.gson.JsonObject> obj = k -> root.get(k) instanceof com.google.gson.JsonObject o ? o : new com.google.gson.JsonObject();
                java.util.function.BiFunction<com.google.gson.JsonObject, String, String> val = (o, k) -> o != null && o.has(k) ? o.get(k).getAsString() : "absent";
                record Sw(StrikePanel.Control c, Supplier<Object> live, Supplier<String> saved, boolean onOff) {}
                java.util.function.Function<String, String> dev = k -> val.apply(obj.apply("devSettings"), k);
                List<Sw> all = List.of(
                        new Sw(StrikePanel.Control.MSPT, () -> MsptGuard.STATE.enabled, () -> val.apply(obj.apply(UxSettings.KEY).getAsJsonObject("mspt"), "enabled"), true),
                        new Sw(StrikePanel.Control.CARPETFALL, CarpetFall::fakeFall, () -> val.apply(root, CarpetFall.KEY), true),
                        new Sw(StrikePanel.Control.ITEM_DESCRIPTIONS, () -> DevTools.itemDescriptions, () -> val.apply(obj.apply("devSettings"), "itemDescriptions"), true),
                        // 调试只在本次开服有效（AG1128 S-T7）：不写进存档，「存档值」读到的必须是没有这个键
                        new Sw(StrikePanel.Control.DEBUG, () -> InputSession.debug, () -> dev.apply("debug").equals("absent") ? String.valueOf(InputSession.debug) : "persisted " + dev.apply("debug"), true),
                        new Sw(StrikePanel.Control.FRIENDLY_FIRE, () -> TeamFriendlyFire.state(server.getScoreboard()) == TeamFriendlyFire.State.OPEN, () -> val.apply(obj.apply("devSettings"), "friendlyFire"), true),
                        new Sw(StrikePanel.Control.SPOKE, SpokeNight::on, () -> val.apply(obj.apply("atmosphere"), "active"), true),
                        new Sw(StrikePanel.Control.SOUND, DeathSound::on, () -> val.apply(root, "deathSound"), true),
                        new Sw(StrikePanel.Control.DEV_RECALL, () -> DevTools.devAbility("totemRecall"),
                                () -> String.valueOf(obj.apply("devSettings").has("abilities") && obj.apply("devSettings").getAsJsonArray("abilities").contains(new com.google.gson.JsonPrimitive("totemRecall"))), true),
                        new Sw(StrikePanel.Control.JOIN_NOTICE, () -> JoinNotice.enabled, () -> val.apply(obj.apply("devSettings"), "joinNotice"), true),
                        new Sw(StrikePanel.Control.QUIET_JOIN, () -> BotJoinLines.enabled, () -> val.apply(obj.apply("devSettings"), "quietBotJoin"), true),
                        new Sw(StrikePanel.Control.QUIET_DEATH, () -> BotJoinLines.deathQuiet, () -> val.apply(obj.apply("devSettings"), "quietBotDeath"), true),
                        new Sw(StrikePanel.Control.REPERTOIRE, () -> io.github.noncontextual.playerecho.brain.assign.Repertoire.stored().id(), () -> val.apply(obj.apply(UxSettings.KEY), "repertoire"), false));
                StrikePanel.openDev(p);
                StrikePanel.Control[] l = PanelFixtures.layout(StrikePanel.View.DEV);
                // 队内伤害「部分开启」不是两值里的一个：先点一下统一成全关，再从这里翻
                if (TeamFriendlyFire.state(server.getScoreboard()) == TeamFriendlyFire.State.MIXED) GtFixtures.click(ctx, p, StrikePanel.Control.FRIENDLY_FIRE, LEFT);
                var valueColors = new java.util.HashMap<StrikePanel.Control, java.util.Map<Boolean, net.minecraft.network.chat.TextColor>>();
                for (Sw sw : all) {
                    ctx.assertTrue(count(l, sw.c()) == 1, sw.c() + " occupies " + count(l, sw.c()) + " cells on the dev GtFixtures.panel(one setting, one cell)");
                    Object before = sw.live().get();
                    for (int k = 1; k <= 2; k++) {
                        StrikePanel h = GtFixtures.click(ctx, p, sw.c(), LEFT);
                        Object now = sw.live().get();
                        ctx.assertTrue(k == 1 ? !now.equals(before) : now.equals(before), sw.c() + " left click " + k + ": " + before + " -> " + now);
                        String disk = sw.saved().get();
                        ctx.assertTrue(disk.equals(String.valueOf(now)), sw.c() + " saved value " + disk + " does not follow the live value " + now + " after click " + k);
                        ItemStack st = at(h, sw.c());
                        if (sw.onOff()) {
                            boolean on = (Boolean) now;
                            // 守则 14、16
                            ctx.assertTrue(!st.getHoverName().getString().contains("：") && (on ? "开" : "关").equals(LoreAsserts.current(st)) && st.hasFoil() == on,
                                    sw.c() + " shows " + LoreAsserts.dump(st) + " glint " + st.hasFoil() + " while " + (on ? "on" : "off"));
                            valueColors.computeIfAbsent(sw.c(), x -> new java.util.HashMap<>()).put(on, LoreAsserts.kvColor(st, "当前"));
                        }
                    }
                    if (sw.onOff()) {
                        var colors = valueColors.get(sw.c());
                        ctx.assertTrue(colors.size() == 2 && colors.get(true) != null && !colors.get(true).equals(colors.get(false)),
                                sw.c() + " uses different colors for its enabled and disabled values: " + colors);
                    }
                }
                ctx.assertTrue(count(l, StrikePanel.Control.EXPLOSION) == 1, "one explosion entry cell");
                StrikePanel e = GtFixtures.click(ctx, p, StrikePanel.Control.EXPLOSION, LEFT);
                ctx.assertTrue(e.view() == StrikePanel.View.EXPLOSION, "explosion entry opened " + e.view());
                StrikePanel.Control[] el = PanelFixtures.layout(StrikePanel.View.EXPLOSION);
                List<Sw> blast = List.of(
                        new Sw(StrikePanel.Control.EXPLOSION_DROPS, () -> ExplosionRules.drops, () -> dev.apply("explosionDrops"), true),
                        new Sw(StrikePanel.Control.EXPLOSION_TNT, () -> ExplosionRules.tntTerrain, () -> dev.apply("explosionTntTerrain"), true),
                        new Sw(StrikePanel.Control.EXPLOSION_ORBITAL, () -> ExplosionRules.orbitalTerrain, () -> dev.apply("explosionOrbitalTerrain"), true),
                        new Sw(StrikePanel.Control.EXPLOSION_CANNON, () -> ExplosionRules.cannonTerrain, () -> dev.apply("explosionCannonTerrain"), true));
                for (Sw sw : blast) {
                    ctx.assertTrue(count(el, sw.c()) == 1, sw.c() + " occupies " + count(el, sw.c()) + " cells on the explosion page");
                    Object before = sw.live().get();
                    for (int k = 1; k <= 2; k++) {
                        StrikePanel h = GtFixtures.click(ctx, p, sw.c(), LEFT);
                        boolean now = (Boolean) sw.live().get();
                        ctx.assertTrue(k == 1 ? !before.equals(now) : before.equals(now), sw.c() + " left click " + k + ": " + before + " -> " + now);
                        ctx.assertTrue(sw.saved().get().equals(String.valueOf(now)), sw.c() + " saved value " + sw.saved().get() + " vs live " + now);
                        ItemStack st = at(h, sw.c());
                        ctx.assertTrue(!st.getHoverName().getString().contains("：") && (now ? "开" : "关").equals(LoreAsserts.current(st)) && st.hasFoil() == now, sw.c() + " shows " + LoreAsserts.dump(st) + " glint " + st.hasFoil());
                    }
                    // 守则 2：两个值的开关右键也切换
                    GtFixtures.click(ctx, p, sw.c(), RIGHT);
                    ctx.assertTrue(!before.equals(sw.live().get()), sw.c() + " right click switches");
                    GtFixtures.click(ctx, p, sw.c(), RIGHT);
                }
                // 三个破坏开关管各自的来源（TntBombard / OrbitalCannon / WitherCannon 调各自的 type）
                ExplosionRules.restoreForTests(false, true, true, false);
                ctx.assertTrue(ExplosionRules.tntType(net.minecraft.world.level.Level.ExplosionInteraction.TNT) == net.minecraft.world.level.Level.ExplosionInteraction.NONE
                        && ExplosionRules.orbitalType(net.minecraft.world.level.Level.ExplosionInteraction.TNT) == net.minecraft.world.level.Level.ExplosionInteraction.TNT
                        && ExplosionRules.cannonType(net.minecraft.world.level.Level.ExplosionInteraction.MOB) == net.minecraft.world.level.Level.ExplosionInteraction.MOB, "TNT minecart off keeps orbital and cannon on");
                ExplosionRules.restoreForTests(tnt0, orbital0, cannon0, drops0);
                StrikePanel back = GtFixtures.click(ctx, p, StrikePanel.Control.BACK, LEFT);
                ctx.assertTrue(back.view() == StrikePanel.View.DEV, "back from the explosion page went to " + back.view());
                var bossPage = GtFixtures.click(ctx, p, StrikePanel.Control.BOSS_BLOCKS, LEFT);
                ctx.assertTrue(bossPage.view() == StrikePanel.View.BOSS_BLOCKS, "open the boss block page");
                for (var sw : List.of(
                        new Sw(StrikePanel.Control.BOSS_PLACE, () -> BossBlockRule.PLACE.enabled, () -> dev.apply("bossPlaceBlocks"), true),
                        new Sw(StrikePanel.Control.BOSS_DIG, () -> BossBlockRule.DIG.enabled, () -> dev.apply("bossDigBlocks"), true))) {
                    boolean initially = (Boolean) sw.live().get();
                    for (int button : new int[]{LEFT, RIGHT}) {
                        var shown = at(GtFixtures.click(ctx, p, sw.c(), button), sw.c());
                        boolean enabled = (Boolean) sw.live().get();
                        ctx.assertTrue(enabled == (button == LEFT ? !initially : initially)
                                && sw.saved().get().equals(String.valueOf(enabled))
                                && !shown.getHoverName().getString().contains("：") && (enabled ? "开" : "关").equals(LoreAsserts.current(shown)) && shown.hasFoil() == enabled,
                                sw.c() + " click " + button + " must update both the saved value and the visible button");
                        boolean independent = sw.c() == StrikePanel.Control.BOSS_PLACE ? BossBlockRule.DIG.enabled == bossDig0 : BossBlockRule.PLACE.enabled == bossPlace0;
                        ctx.assertTrue(independent, "the other boss block switch is independent");
                    }
                }
                ctx.assertTrue(GtFixtures.click(ctx, p, StrikePanel.Control.BACK, LEFT).view() == StrikePanel.View.DEV, "return from the boss block page");
                SoldierGameTests.log("AC-DEV-SWITCHES: %d two-value settings one cell each, flip and flip back with the saved value following; explosion entry with four switches", all.size());
            } finally {
                MsptGuard.STATE.enabled = mspt0;
                if (CarpetFall.fakeFall() != fall0) CarpetFall.set(server, fall0);
                InputSession.debug = dbg0;
                DevTools.itemDescriptions = desc0;
                JoinNotice.enabled = join0;
                BotJoinLines.enabled = quiet0;
                ExplosionRules.restoreForTests(tnt0, orbital0, cannon0, drops0);
                io.github.noncontextual.playerecho.ui.GtDev.restoreDevAbilities(abilities0);
                BossBlockRule.PLACE.enabled = bossPlace0;
                BossBlockRule.DIG.enabled = bossDig0;
                io.github.noncontextual.playerecho.brain.assign.Repertoire.set(repertoire0);
                if (SpokeNight.on() != spoke0) SpokeNight.toggle(server);
                if (DeathSound.on() != sound0) DeathSound.toggle();
                var ff = new com.google.gson.JsonObject();
                ff.add("devSettings", ff0);
                TeamFriendlyFire.load(ff);
                for (var e : flags0.entrySet()) {
                    var team = server.getScoreboard().getPlayerTeam(e.getKey());
                    if (team != null) team.setAllowFriendlyFire(e.getValue());
                }
                WorldState.save();
            }
            return true;
        });
    }

    /** 生成假人、给有效 Totem of NULL（主手），可选设为管理员，交给 body（body 返回 true = 完成；可跨 tick） */
    private static void withBot(GameTestHelper ctx, String name, boolean op, java.util.function.BiFunction<ServerPlayer, Long, Boolean> body) {
        MinecraftServer server = ctx.getLevel().getServer();
        CritFixGameTests.floor(ctx);
        CritFixGameTests.spawn(ctx, name, new Vec3(10.5, 1, 12.5), 0);
        long[] t0 = {-1};
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            ServerPlayer p = server.getPlayerList().getPlayerByName(name);
            if (p == null || p.tickCount < 2) return;
            boolean fin = false;
            try {
                if (t0[0] < 0) {
                    t0[0] = ctx.getTick();
                    p.getInventory().clearContent();
                    ctx.assertTrue(GtFixtures.claim(p, "null", "spoke", "person:SpokeIsHere.null_leader") == null, "claim NULL and equip the test leader");
                    ItemStack totem = p.getOffhandItem().copy();
                    ctx.assertTrue(ArmyFixtures.isValid(totem), "explicit claim supplies the NULL token");
                    p.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
                    p.setItemInHand(InteractionHand.MAIN_HAND, totem);
                    if (op) server.getPlayerList().op(new NameAndId(p.getGameProfile()), java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER), java.util.Optional.empty());
                    if (op) ctx.assertTrue(Perm.op(p), "fixture: the bot is not an operator after addToOperators");
                }
                fin = body.apply(p, ctx.getTick() - t0[0]);
            } catch (RuntimeException | AssertionError e) {
                fin = true;
                cleanup(ctx, server, p, name, op);
                throw e;
            }
            if (fin) {
                done[0] = true;
                cleanup(ctx, server, p, name, op);
                ctx.succeed();
            }
        });
    }

    private static void cleanup(GameTestHelper ctx, MinecraftServer server, ServerPlayer p, String name, boolean op) {
        p.closeContainer();
        if (op) server.getPlayerList().deop(new NameAndId(p.getGameProfile()));
        Dismissal.dismissWhere(server, q -> q.level() == ctx.getLevel());
        Dismissal.dismissFighters(server);
        for (String t : DevFixtures.teams(server)) if (t.startsWith("pe_")) server.getScoreboard().removePlayerTeam(server.getScoreboard().getPlayerTeam(t));
        p.getInventory().clearContent();
        CritFixGameTests.kill(ctx, name);
    }

    private static CommandGameTests.Run cmd(ServerPlayer p, String c) {
        MinecraftServer server = p.level().getServer();
        return CommandGameTests.run(server.createCommandSourceStack().withLevel(p.level()).withEntity(p).withPosition(p.position()), c);
    }

    private static ItemStack at(StrikePanel h, StrikePanel.Control c) {
        return h.getSlot(PanelFixtures.slot(h.view(), c)).getItem();
    }

    private static int count(StrikePanel.Control[] l, StrikePanel.Control c) {
        int n = 0;
        for (StrikePanel.Control x : l) if (x == c) n++;
        return n;
    }

    /**
     * AG1128 R2 / S-T7：调试、计数、LOD 只在本次开服有效。启动后才切的调试，brain 的调试日志槽也跟着装上 / 卸下（改前只在启动时按 -D 接一次）；
     * 存盘不写这三个键；读到同名额外字段也不改本次会话值
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_debug_session", structure = "fakesoldiers-gametest:arena", maxTicks = 40)
    public void ac_debug_session_only(GameTestHelper ctx) {
        boolean dbg0 = InputSession.debug, stats0 = InputSession.stats, lod0 = io.github.noncontextual.playerecho.brain.BrainSystem.lod;
        Runnable restore = () -> {
            InputSession.debug = dbg0;
            InputSession.stats = stats0;
            io.github.noncontextual.playerecho.brain.BrainSystem.lod = lod0;
        };
        java.util.function.Consumer<Runnable> guarded = r -> {
            try {
                r.run();
            } catch (RuntimeException | Error e) {
                restore.run();
                throw e;
            }
        };
        ctx.runAtTickTime(1, () -> guarded.accept(() -> InputSession.debug = true));
        ctx.runAtTickTime(3, () -> guarded.accept(() -> {
            ctx.assertTrue(io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.debug != null && io.github.noncontextual.playerecho.brain.BrainFetch.fetchLog != null,
                    "debug turned on after start: the brain debug log hooks are wired");
            InputSession.stats = true;
            io.github.noncontextual.playerecho.brain.BrainSystem.lod = !lod0;
            WorldState.save();
            var dev = WorldState.root().get("devSettings") instanceof com.google.gson.JsonObject o ? o : new com.google.gson.JsonObject();
            ctx.assertTrue(!dev.has("debug") && !dev.has("stats") && !dev.has("lod"), "debug / stats / lod reached the save: " + dev.keySet());
            var copy = WorldState.root().deepCopy();
            var extra = copy.get("devSettings") instanceof com.google.gson.JsonObject o ? o : new com.google.gson.JsonObject();
            extra.addProperty("debug", false);
            extra.addProperty("stats", false);
            extra.addProperty("lod", lod0);
            copy.add("devSettings", extra);
            DevTools.load(copy);
            ctx.assertTrue(InputSession.debug && InputSession.stats && io.github.noncontextual.playerecho.brain.BrainSystem.lod == !lod0,
                    "loading a save that still carries debug / stats / lod changed the session values");
            DevTools.load(WorldState.root());
            InputSession.debug = false;
        }));
        ctx.runAtTickTime(5, () -> guarded.accept(() -> {
            ctx.assertTrue(io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.debug == null && io.github.noncontextual.playerecho.brain.BrainFetch.fetchLog == null,
                    "debug turned off: the hooks are unwired");
            restore.run();
            ctx.succeed();
        }));
    }

    /** AC-DEV-1：首领面板外层没有难度 / 存档槽 / 演示，这三项在开发者工具各一次；首领面板该有的都在、都画出来 */
    @GameTest(environment = "fakesoldiers-gametest:ac_dev_1", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_dev_1_leader_panel_lean(GameTestHelper ctx) {
        withBot(ctx, "gt_dev1", false, (p, t) -> {
            StrikePanel.Control[] main = PanelFixtures.layout(StrikePanel.View.MAIN), dev = PanelFixtures.layout(StrikePanel.View.DEV);
            ctx.assertTrue(p.level().getServer().getCommands().getDispatcher().getRoot().getChild("playerecho").getChild("dev").getChild("terrain") == null, "global terrain command must be absent");
            ctx.assertTrue(count(main, StrikePanel.Control.ARMY_TERRAIN) == 1 && count(dev, StrikePanel.Control.ARMY_TERRAIN) == 0, "terrain permission belongs only to the army panel");
            for (StrikePanel.Control c : new StrikePanel.Control[]{StrikePanel.Control.DIFFICULTY, StrikePanel.Control.SLOTS, StrikePanel.Control.DEMO}) {
                ctx.assertTrue(count(main, c) == 0, "AC-DEV-1: " + c + " still on the leader panel");
                ctx.assertTrue(count(dev, c) == (c == StrikePanel.Control.DIFFICULTY ? 1 : 0), "only difficulty remains on the toggle-only Dev panel: " + c);
                for (StrikePanel.View v : StrikePanel.View.values()) if (!v.dev()) ctx.assertTrue(count(PanelFixtures.layout(v), c) == 0, "AC-DEV-1: " + c + " in " + v);
            }
            // 主面板（stance_v3 §7）：第 3 行编队五格；首要目标在交战姿态页，我的位置 / 准星在地狱门页
            for (StrikePanel.Control c : new StrikePanel.Control[]{StrikePanel.Control.STANCE, StrikePanel.Control.SQUADS, StrikePanel.Control.MOVE_FOLLOW, StrikePanel.Control.POSTURE,
                    StrikePanel.Control.PRESET, StrikePanel.Control.INSTANT, StrikePanel.Control.ENGAGE, StrikePanel.Control.BLOCKS,
                    StrikePanel.Control.STATUS, StrikePanel.Control.GATE, StrikePanel.Control.STAGE, StrikePanel.Control.DEPLOY, StrikePanel.Control.WITHDRAW,
                    StrikePanel.Control.PATROL_PARTICLES})
                ctx.assertTrue(count(main, c) == 1, "AC-DEV-1: leader panel lacks " + c);
            StrikePanel.Control[] stance = PanelFixtures.layout(StrikePanel.View.STANCE), portal = PanelFixtures.layout(StrikePanel.View.PORTAL);
            ctx.assertTrue(count(stance, StrikePanel.Control.ST_PRIMARY) == 1 && count(main, StrikePanel.Control.ST_PRIMARY) == 0, "AC-DEV-1: 首要目标 entry not on the 交战姿态 page");
            ctx.assertTrue(count(portal, StrikePanel.Control.CENTRE) == 1, "AC-DEV-1: gate centre not in portal settings");
            StrikePanel.open(p);
            StrikePanel h = GtFixtures.panel(ctx, p);
            ctx.assertTrue(h.view() == StrikePanel.View.MAIN, "opened " + h.view());
            for (int i = 0; i < main.length; i++) {
                // Spoke 时期没有滞留图腾格（开发者面板没开）：按这张面板自己的格
                if (main[i] == null || PanelFixtures.cells(h)[i] == null) continue;
                ItemStack st = h.getSlot(i).getItem();
                ctx.assertTrue(!st.is(net.minecraft.world.item.Items.BLACK_STAINED_GLASS_PANE), "AC-DEV-1: leader panel slot " + i + " (" + main[i] + ") renders a filler");
                ctx.assertTrue(!LoreAsserts.text(st).contains("命令："), "AC-DEV-1: " + main[i] + " still shows a 命令 line (owner 10-30)");
            }
            SoldierGameTests.log("AC-DEV-1: leader panel without difficulty / slots / demo / terrain; toggle-only developer tool keeps difficulty and removes slot/demo actions");
            return true;
        });
    }

    /** AC-DEV-2：开发者工具的权限、说明三行、左右键与说明里的命令同结果；难度 / 存档槽子面板从开发者工具进出 */
    @GameTest(environment = "fakesoldiers-gametest:ac_dev_2", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_dev_2_devtool_panel(GameTestHelper ctx) {
        int cap0 = UnitCap.get();
        boolean mspt0 = MsptGuard.STATE.enabled, fall0 = CarpetFall.fakeFall(), dbg0 = InputSession.debug;
        withBot(ctx, "gt_dev2", false, (p, t) -> {
            MinecraftServer server = p.level().getServer();
            try {
                // 非管理员拿工具右键：不开
                p.setItemInHand(InteractionHand.MAIN_HAND, DevTools.tool());
                DevTools.onUseItem(p, p.level(), InteractionHand.MAIN_HAND);
                ctx.assertTrue(!(p.containerMenu instanceof StrikePanel sp && sp.view().dev()), "AC-DEV-2: non-operator opened the developer tool");
                server.getPlayerList().op(new NameAndId(p.getGameProfile()), java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER), java.util.Optional.empty());
                DevTools.onUseItem(p, p.level(), InteractionHand.MAIN_HAND);
                StrikePanel h = GtFixtures.panel(ctx, p);
                ctx.assertTrue(h.view() == StrikePanel.View.DEV, "AC-DEV-2: tool opened " + h.view());
                p.closeContainer();
                cmd(p, "playerecho dev panel");
                h = GtFixtures.panel(ctx, p);
                ctx.assertTrue(h.view() == StrikePanel.View.DEV, "AC-DEV-2: dev panel command opened " + h.view());
                // 作者 11-18「让 /pecho dev 能达到 /pecho dev panel 的效果」：不带子命令的 dev（两个根）打开同一个面板
                for (String bare : new String[]{"pecho dev", "playerecho dev"}) {
                    p.closeContainer();
                    cmd(p, bare);
                    StrikePanel b = GtFixtures.panel(ctx, p);
                    ctx.assertTrue(b != h && b.view() == StrikePanel.View.DEV && b.getRowCount() == h.getRowCount(), "AC-DEV-2: /" + bare + " opened " + b.view());
                    for (int i = 0; i < b.getRowCount() * 9; i++)
                        ctx.assertTrue(ItemStack.matches(b.getSlot(i).getItem(), h.getSlot(i).getItem()), "AC-DEV-2: /" + bare + " slot " + i + " differs from dev panel");
                    h = b;
                }
                StrikePanel.Control[] l = PanelFixtures.layout(StrikePanel.View.DEV);
                ctx.assertTrue(h.getRowCount() == 6 && l.length == 54, "Dev panel is a large chest (panel_rules 守则 10)");
                int cells = 0;
                for (int i = 0; i < l.length; i++) {
                    ItemStack st = h.getSlot(i).getItem();
                    if (l[i] == null || st.is(net.minecraft.world.item.Items.BLACK_STAINED_GLASS_PANE)) continue;
                    cells++;
                    String lo = LoreAsserts.text(st);
                    ctx.assertTrue(!lo.contains("命令："), "AC-DEV-2: dev slot " + i + " (" + l[i] + ") still shows a 命令 line: " + lo);
                    var spec = PanelSpec.DEV.get(l[i]);
                    if (spec.current() != null) PanelGameTests.checkDisplayedValue(ctx, p, h, l[i], i);
                }
                Supplier<String> state = () -> UnitCap.get() + "|" + MsptGuard.STATE.enabled + "|" + CarpetFall.fakeFall() + "|" + InputSession.debug;
                UnitCap.set(20);
                for (StrikePanel.Control c : new StrikePanel.Control[]{StrikePanel.Control.MSPT, StrikePanel.Control.CARPETFALL,
                        StrikePanel.Control.DEBUG}) {
                    h = GtFixtures.click(ctx, p, c, LEFT);
                    String after = state.get();
                    String command = switch (c) {
                        case MSPT -> "pecho config mspt " + (MsptGuard.STATE.enabled ? "on" : "off");
                        case CARPETFALL -> "pecho config carpetfall " + (CarpetFall.fakeFall() ? "on" : "off");
                        case DEBUG -> "pecho dev debug " + (InputSession.debug ? "on" : "off");
                        default -> throw new AssertionError(c);
                    };
                    ctx.assertTrue(command != null, "AC-DEV-2: " + c + " no command");
                    // 守则 2：两个值的开关右键 = 上一个值 = 切回去
                    h = GtFixtures.click(ctx, p, c, RIGHT);
                    ctx.assertTrue(!state.get().equals(after), "AC-DEV-2: " + c + " right GtFixtures.click(previous value) did not switch back");
                    cmd(p, command);
                    ctx.assertTrue(state.get().equals(after), "AC-DEV-2: " + c + " command '" + command + "' gives " + state.get() + " vs click " + after);
                }
                // 守则 1：难度格只是入口（右键什么都不做，左键进难度页）；守则 8：难度页五个预设能点（左键 = 设成这一档）
                h = GtFixtures.click(ctx, p, StrikePanel.Control.DIFFICULTY, RIGHT);
                ctx.assertTrue(h.view() == StrikePanel.View.DEV, "right click on the difficulty entry does nothing (rule 2), went to " + h.view());
                h = GtFixtures.click(ctx, p, StrikePanel.Control.DIFFICULTY, LEFT);
                ctx.assertTrue(h.view() == StrikePanel.View.DIFFICULTY, "AC-DEV-2: difficulty sub-panel " + h.view());
                var diffBefore = io.github.noncontextual.playerecho.brain.data.Difficulty.current();
                var presets = io.github.noncontextual.playerecho.brain.data.Difficulty.Preset.values();
                var pick = presets[(diffBefore.ordinal() + 1) % presets.length];
                h.clicked(PanelFixtures.slot(StrikePanel.View.DIFFICULTY, StrikePanel.Control.DIFF_PICK) + pick.ordinal(), LEFT, ClickType.PICKUP, p);
                ctx.assertTrue(io.github.noncontextual.playerecho.brain.data.Difficulty.current() == pick, "a preset cell sets that preset (rule 8: no dead cells), now " + io.github.noncontextual.playerecho.brain.data.Difficulty.current());
                ctx.assertTrue(GtFixtures.panel(ctx, p).view() == StrikePanel.View.DIFFICULTY, "choosing a preset stays on the difficulty page");
                UxSettings.setDifficulty(diffBefore);
                h = GtFixtures.click(ctx, p, StrikePanel.Control.BACK, LEFT);
                ctx.assertTrue(h.view() == StrikePanel.View.DEV, "AC-DEV-2: back from difficulty went to " + h.view());
                // 守则 8：进不去的「设置存档」页删掉（存档槽命令照旧）
                ctx.assertTrue(java.util.Arrays.stream(StrikePanel.View.values()).noneMatch(v -> v.name().equals("SLOTS")), "the unreachable slot page is removed");
                SoldierGameTests.log("AC-DEV-2: tool / command open the developer tool for operators only; %d cells with tooltips; three binary toggles match retained commands", cells);
            } finally {
                UnitCap.set(cap0);
                MsptGuard.STATE.enabled = mspt0;
                if (CarpetFall.fakeFall() != fall0) CarpetFall.set(server, fall0);
                InputSession.debug = dbg0;
                server.getPlayerList().deop(new NameAndId(p.getGameProfile()));
            }
            return true;
        });
    }

    private static List<ServerPlayer> unitsIn(MinecraftServer server, String team) {
        List<ServerPlayer> out = new ArrayList<>();
        for (BotUnit u : NullArmy.soldiers()) {
            ServerPlayer q = server.getPlayerList().getPlayer(u.id);
            if (q != null && q.getTeam() != null && q.getTeam().getName().equals(team)) out.add(q);
        }
        return out;
    }

    /** AC-DEV-3：快速生成 3 名精锐士兵进新建队伍；再给同一 Bot 单换 Law 士兵 kit 出 1 名；说明里的命令与点击同结果 */
    @GameTest(environment = "fakesoldiers-gametest:ac_dev_3", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void ac_dev_3_quick_spawn(GameTestHelper ctx) {
        String[] team = {null};
        int[] stage = {0};
        long[] mark = {0};
        int[] lawKit = {-1};
        String[] command = {null};
        var diff0 = io.github.noncontextual.playerecho.brain.data.Difficulty.current();
        withBot(ctx, "gt_dev3", true, (p, t) -> {
            MinecraftServer server = p.level().getServer();
            switch (stage[0]) {
                case 0 -> {
                    StrikePanel.openDev(p);
                    var d = DevFixtures.settings(p);
                    d.kind = 0;
                    d.kit = -1;
                    d.tier = 3;
                    d.count = 3;
                    d.crosshair = false;
                    DevFixtures.newTeam(p);
                    team[0] = d.pickTeam;
                    d.spawnTeam = team[0];
                    command[0] = "playerecho " + DevFixtures.spawnCommand(server, d);
                    SoldierGameTests.log("AC-DEV-3 spawn says: %s", DevFixtures.spawn(p));
                    ctx.assertTrue(io.github.noncontextual.playerecho.brain.data.Difficulty.current() == diff0, "AC-DEV-3: global difficulty changed by the spawn");
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    List<ServerPlayer> in = unitsIn(server, team[0]);
                    if (in.size() < 3) {
                        if ((t - mark[0]) % 50 == 0) {
                            StringBuilder sb = new StringBuilder();
                            for (BotUnit u : NullArmy.soldiers()) { var q = server.getPlayerList().getPlayer(u.id); sb.append(' ').append(q == null ? "offline" : q.getName().getString() + "@" + (q.getTeam() == null ? "-" : q.getTeam().getName())); }
                            SoldierGameTests.log("AC-DEV-3 t+%d soldiers:%s", t - mark[0], sb);
                        }
                        ctx.assertTrue(t - mark[0] < 200, "AC-DEV-3: only " + in.size() + " / 3 spawned soldiers in " + team[0]);
                        return false;
                    }
                    StringBuilder tiers = new StringBuilder();
                    for (ServerPlayer q : in) tiers.append(' ').append(SoldierGameTests.habits(q).num("tier.aim", -1)).append('/').append(SoldierGameTests.habits(q).num("tier.reaction", -1));
                    SoldierGameTests.log("AC-DEV-3: 3 elite soldiers in %s, tier.aim/reaction%s; command %s", team[0], tiers, command[0]);
                    ctx.assertTrue(io.github.noncontextual.playerecho.brain.data.Difficulty.current() == diff0, "AC-DEV-3: global difficulty changed after the join");
                    ctx.assertTrue(in.size() == 3 && in.stream().allMatch(q -> GtFixtures.defaultTroop(NullArmy.unitOf(q), TroopFixture.SOLDIER))
                            && command[0].contains("player default"), "the command names the same default Bot as the panel");
                    var kits = Kits.list(server, p.getUUID());
                    for (int i = 0; i < kits.size(); i++) if ("troop:law_lawman.lettuce".equals(kits.get(i).builtin())) lawKit[0] = i;
                    ctx.assertTrue(lawKit[0] >= 0, "AC-DEV-3: LAW equipment is available");
                    var d = DevFixtures.settings(p);
                    d.kit = lawKit[0];
                    d.count = 1;
                    d.spawnTeam = null;
                    d.tier = 0;
                    DevFixtures.spawn(p);
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    var kit = Kits.list(server, p.getUUID()).get(lawKit[0]);
                    ServerPlayer got = null;
                    for (BotUnit u : NullArmy.soldiers()) {
                        ServerPlayer q = server.getPlayerList().getPlayer(u.id);
                        if (q != null && (q.getTeam() == null || !q.getTeam().getName().equals(team[0]))) got = q;
                    }
                    if (got == null) {
                        ctx.assertTrue(t - mark[0] < 200, "AC-DEV-3: the Law-kit soldier did not join");
                        return false;
                    }
                    var changed = NullArmy.unitOf(got);
                    var original = NullArmy.unitOf(unitsIn(server, team[0]).getFirst());
                    ctx.assertTrue(GtFixtures.defaultTroop(changed, TroopFixture.SOLDIER) && "troop:law_lawman.lettuce".equals(changed.spec.kit())
                                    && original.spec.bot().equals(changed.spec.bot()) && original.spec.profile().equals(changed.spec.profile())
                                    && original.spec.proficiency().equals(changed.spec.proficiency()),
                            "changing kit preserves the selected Bot, soldier treatment, style and proficiency");
                    Set<net.minecraft.world.item.Item> armor = new HashSet<>();
                    for (int i = 36; i < 40; i++) armor.add(kit.items().get(i).getItem());
                    var chest = got.getItemBySlot(EquipmentSlot.CHEST).getItem();
                    ctx.assertTrue(armor.contains(chest), "AC-DEV-3: chest " + chest + " not from the chosen kit " + kit.name() + " " + armor);
                    cmd(p, command[0]);
                    stage[0] = 3;
                    mark[0] = t;
                }
                case 3 -> {
                    int n = unitsIn(server, team[0]).size();
                    if (n < 6) {
                        ctx.assertTrue(t - mark[0] < 200, "AC-DEV-3: command spawned " + (n - 3) + " / 3 into " + team[0]);
                        return false;
                    }
                    ctx.assertTrue(n == 6 && unitsIn(server, team[0]).stream().allMatch(q -> GtFixtures.defaultTroop(NullArmy.unitOf(q), TroopFixture.SOLDIER)),
                            "panel and command spawned the same Bot and treatment");
                    SoldierGameTests.log("AC-DEV-3: kit " + Kits.list(server, p.getUUID()).get(lawKit[0]).name() + " applied; command '%s' gave 3 more in %s", command[0], team[0]);
                    return true;
                }
                default -> {
                    return true;
                }
            }
            return false;
        });
    }

    /** AC-DEV-4：新建队伍、8 格内 bot 编入、准星实体编入、自己编入；地图队伍的敌对在首领面板（交战设置 → 地图队伍），开发者面板没有敌对行 */
    @GameTest(environment = "fakesoldiers-gametest:ac_dev_4", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void ac_dev_4_team_assign(GameTestHelper ctx) {
        int[] stage = {0};
        long[] mark = {0};
        String[] teams = {null, null};
        withBot(ctx, "gt_dev4", true, (p, t) -> {
            MinecraftServer server = p.level().getServer();
            switch (stage[0]) {
                case 0 -> {
                    var d = DevFixtures.settings(p);
                    d.kind = 0;
                    d.count = 2;
                    d.tier = 0;
                    d.kit = -1;
                    d.spawnTeam = null;
                    d.crosshair = false;
                    DevFixtures.spawn(p);
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    List<ServerPlayer> near = DevFixtures.botsNear(p);
                    if (near.size() < 2) {
                        ctx.assertTrue(t - mark[0] < 200, "AC-DEV-4: bots did not join");
                        return false;
                    }
                    StrikePanel.openDev(p);
                    DevFixtures.newTeam(p);
                    teams[0] = DevFixtures.settings(p).pickTeam;
                    ctx.assertTrue(teams[0] != null && teams[0].startsWith("pe_"), "AC-DEV-4: new team " + teams[0]);
                    DevFixtures.join(p, DevFixtures.botsNear(p));
                    for (ServerPlayer q : near)
                        ctx.assertTrue(q.getTeam() != null && q.getTeam().getName().equals(teams[0]), "AC-DEV-4: " + q.getName().getString() + " not in " + teams[0]);
                    DevFixtures.newTeam(p);
                    teams[1] = DevFixtures.settings(p).pickTeam;
                    ctx.assertTrue(!teams[1].equals(teams[0]), "AC-DEV-4: second team reused the name");
                    ServerPlayer first = near.get(0);
                    p.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, first.getEyePosition().add(0, -0.3, 0));
                    var aimed = DevFixtures.crosshairEntity(p);
                    ctx.assertTrue(aimed != null, "retained assignment primitive must find the actual crosshair target");
                    DevFixtures.join(p, List.of(aimed));
                    ctx.assertTrue(first.getTeam() != null && first.getTeam().getName().equals(teams[1]), "AC-DEV-4: crosshair bot not moved to " + teams[1]);
                    DevFixtures.join(p, List.of(p));
                    ctx.assertTrue(p.getTeam() != null && p.getTeam().getName().equals(teams[1]), "AC-DEV-4: self not in " + teams[1]);
                    // 作者 11-17「敌对队伍不应该是首领面板的吗」：开发者面板没有敌对行；首领面板 交战设置 → 地图队伍 页改同一张敌人表（中立 → 敌对 → 优先）
                    ctx.assertTrue(java.util.Arrays.stream(StrikePanel.Control.values()).noneMatch(c -> c.name().equals("DEV_HOSTILE")), "the dev panel hostility row is gone");
                    Hostility.Level before = Hostility.levelFor(p, Hostility.Kind.TEAM, teams[0]);
                    io.github.noncontextual.playerecho.ui.ActiveTargets.openHostility(p, io.github.noncontextual.playerecho.army.Hostility.Kind.TEAM);
                    int slot = -1;
                    for (int i = 0; i < p.containerMenu.slots.size() && slot < 0; i++)
                        if (p.containerMenu.getSlot(i).getItem().getHoverName().getString().equals(teams[0]) && before.label.equals(LoreAsserts.current(p.containerMenu.getSlot(i).getItem()))) slot = i;
                    ctx.assertTrue(slot >= 0, "AC-DEV-4: the leader panel team page lacks " + teams[0]);
                    p.containerMenu.clicked(slot, LEFT, ClickType.PICKUP, p);
                    ctx.assertTrue(Hostility.levelFor(p, Hostility.Kind.TEAM, teams[0]) == before.next(false), "team page left click goes one level on: " + before + " -> " + Hostility.levelFor(p, Hostility.Kind.TEAM, teams[0]));
                    p.containerMenu.clicked(slot, RIGHT, ClickType.PICKUP, p);
                    ctx.assertTrue(Hostility.levelFor(p, Hostility.Kind.TEAM, teams[0]) == before, "team page right click goes back");
                    OrderFixtures.setFor(p, Hostility.Kind.TEAM, teams[0], Hostility.Level.NEUTRAL, null);
                    SoldierGameTests.log("AC-DEV-4: %s / %s created; near bots, crosshair bot, self assigned; team hostility on the leader panel team page", teams[0], teams[1]);
                    p.closeContainer();
                    server.getScoreboard().removePlayerFromTeam(p.getScoreboardName());
                    return true;
                }
                default -> {
                    return true;
                }
            }
            return false;
        });
    }

    /**
     * AC-DEV-7 / 9（leader_commands §11 ④⑫⑭ 改判据后重跑，AI 助手 10-31 改判据，不是放宽；原判据见 AC 附录 A）：首领主手拿有效 Totem of NULL，
     * 经原版攻击包对 3 格外的尸壳左键：尸壳不掉血，名下全部对它下了攻击，在场 3 名士兵 200 tick 内打中它、其间不打别的；
     * 下一个手势潜行左键 = 取消（攻击结束、回到跟随我）；尸壳带发光；不潜行对空挥手不改状态；潜行对方块挥手取消、方块不被挖；作废图腾照常伤害
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_dev_7", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void ac_dev_7_leader_tool_lock(GameTestHelper ctx) {
        int[] stage = {0};
        long[] mark = {0};
        Husk[] husk = {null};
        withBot(ctx, "gt_dev7", false, (p, t) -> {
            MinecraftServer server = p.level().getServer();
            LeaderArmy army = LeaderArmy.nul();
            var swing = new net.minecraft.network.protocol.game.ServerboundSwingPacket(InteractionHand.MAIN_HAND);
            switch (stage[0]) {
                case 0 -> {
                    // 前面的编队指令不带进来：本场常驻指令为出兵默认的跟随我
                    LeaderArmy.clearAll();
                    LeaderDispatcher.clearMemory();
                    for (int i = 0; i < 3; i++) SoldierGameTests.spawn(ctx, new Vec3(6.5 + i, 1, 8.5), 0f, TroopFixture.SOLDIER, p.getUUID());
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    if (NullArmy.soldiers().size() < 3) {
                        ctx.assertTrue(t - mark[0] < 200, "AC-DEV-7: soldiers did not join");
                        return false;
                    }
                    if (t - mark[0] < 80) return false;
                    Vec3 at = p.position().add(0, 0, 2.2);
                    husk[0] = SoldierGameTests.dummy(ctx, ctx.relativeVec(at));
                    husk[0].getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                    husk[0].setSilent(true);
                    p.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, husk[0].getEyePosition());
                    LeaderClick.beginPick(p, "entity", "attack", "null", "0s", "未编队士兵", java.util.List.of());
                    float hp = husk[0].getHealth();
                    p.connection.handleInteract(ServerboundInteractPacket.createAttackPacket(husk[0], false));
                    p.connection.handleAnimate(swing);
                    ctx.assertTrue(husk[0].getHealth() == hp, "AC-DEV-7: the click dealt damage " + hp + " -> " + husk[0].getHealth());
                    ctx.assertTrue(army.attacking(husk[0].getUUID()), "AC-DEV-7: no attack order on the husk");
                    ctx.assertTrue(husk[0].hasEffect(net.minecraft.world.effect.MobEffects.GLOWING), "AC-DEV-9: attacked husk does not glow");
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    for (BotUnit u : NullArmy.soldiers()) {
                        var tgt = u.target;
                        ctx.assertTrue(tgt == null || tgt == husk[0], "AC-DEV-7: a soldier targeted " + tgt);
                    }
                    if (husk[0].getHealth() >= husk[0].getMaxHealth()) {
                        ctx.assertTrue(t - mark[0] < 200, "AC-DEV-7: soldiers did not hit the husk within 200 ticks of the attack order");
                        return false;
                    }
                    SoldierGameTests.log("AC-DEV-7: husk hit by the army %d ticks after the attack order (hp %.1f)", t - mark[0], husk[0].getHealth());
                    // 下一个手势（隔 > 4 tick）：潜行左键不改变攻击
                    stage[0] = 3;
                    mark[0] = t;
                }
                case 3 -> {
                    if (t - mark[0] < 6) return false;
                    p.setShiftKeyDown(true);
                    p.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, husk[0].getEyePosition());
                    p.connection.handleInteract(ServerboundInteractPacket.createAttackPacket(husk[0], true));
                    p.setShiftKeyDown(false);
                    ctx.assertTrue(army.attacking(husk[0].getUUID()), "AC-DEV-7: sneak click changed the attack");
                    ctx.assertTrue(army.squads[Squad.POOL_SOLDIER].state.order().type().equals("follow") && army.squads[Squad.POOL_SOLDIER].state.temp() != null, "AC-DEV-7: sneak changed state " + army.squads[Squad.POOL_SOLDIER].state);
                    stage[0] = 4;
                    mark[0] = t;
                }
                case 4 -> {
                    if (t - mark[0] < 6) return false;
                    // 再下攻击；不潜行对空挥手（256 格内没有方块）不改状态
                    p.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, husk[0].getEyePosition());
                    p.connection.handleInteract(ServerboundInteractPacket.createAttackPacket(husk[0], false));
                    ctx.assertTrue(army.attacking(husk[0].getUUID()), "AC-DEV-9: re-attack failed");
                    stage[0] = 5;
                    mark[0] = t;
                }
                case 5 -> {
                    if (t - mark[0] < 6) return false;
                    p.setXRot(-90f);
                    ctx.assertTrue(Crosshair.aimsAtNothing(p), "fixture: looking straight up should aim at nothing");
                    p.connection.handleAnimate(swing);
                    ctx.assertTrue(army.attacking(husk[0].getUUID()), "AC-DEV-9: a non-sneak air swing changed the attack");
                    stage[0] = 6;
                    mark[0] = t;
                }
                case 6 -> {
                    if (t - mark[0] < 6) return false;
                    // 潜行对方块挥手不下令；方块不被挖
                    p.setShiftKeyDown(true);
                    p.setXRot(90f);
                    var floor = p.blockPosition().below();
                    var st = p.level().getBlockState(floor);
                    p.connection.handleAnimate(swing);
                    p.setShiftKeyDown(false);
                    ctx.assertTrue(army.attacking(husk[0].getUUID()), "AC-DEV-9: a sneak swing at a block changed the attack");
                    ctx.assertTrue(p.level().getBlockState(floor) == st, "AC-DEV-9: the block under the leader changed");
                    ctx.assertTrue(!army.squads[Squad.POOL_SOLDIER].state.order().type().equals("free"), "AC-DEV-9: sneak at a block gave free roam");
                    // 作废的图腾照常攻击
                    Tokens.issue(server, LeaderArmy.nul());
                    ctx.assertTrue(!ArmyFixtures.isValid(p.getMainHandItem()), "fixture: totem should now be invalid");
                    Dismissal.dismissWhere(server, q -> q.level() == ctx.getLevel());
                    husk[0].setHealth(husk[0].getMaxHealth());
                    husk[0].invulnerableTime = 0;
                    stage[0] = 7;
                    mark[0] = t;
                }
                case 7 -> {
                    if (t - mark[0] < 15) return false;
                    p.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, husk[0].getEyePosition());
                    p.connection.handleInteract(ServerboundInteractPacket.createAttackPacket(husk[0], false));
                    ctx.assertTrue(husk[0].getHealth() < husk[0].getMaxHealth(), "AC-DEV-7: an invalid totem's left-click should attack normally");
                    husk[0].discard();
                    return true;
                }
                default -> {
                    return true;
                }
            }
            return false;
        });
    }

    /** AC-DEV-10（§11 ④ 改判据：锁定 = 下了攻击指令，AI 助手 10-31 改判据，不是放宽）：经挥手包对准星方向 40 格外看得见的尸壳 → 攻击它；中间砌墙后同样的挥手不攻击、不下驻扎 */
    @GameTest(environment = "fakesoldiers-gametest:ac_dev_10", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void ac_dev_10_sight_lock(GameTestHelper ctx) {
        SoldierGameTests.arena(ctx, 8);
        Husk[] husk = {null};
        long[] mark = {-1};
        withBot(ctx, "gt_dev10", false, (p, t) -> {
            if (t == 0) {
                husk[0] = SoldierGameTests.dummy(ctx, new Vec3(10.5, 1, 52.5));
                return false;
            }
            if (t < 5) return false;
            LeaderArmy army = LeaderArmy.nul();
            if (mark[0] < 0) {
                LeaderClick.beginPick(p, "entity", "attack", "null", "0s", "未编队士兵", java.util.List.of());
                p.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, husk[0].getEyePosition().add(0, -0.4, 0));
                p.connection.handleAnimate(new net.minecraft.network.protocol.game.ServerboundSwingPacket(InteractionHand.MAIN_HAND));
                double d = Math.sqrt(husk[0].distanceToSqr(p.getEyePosition()));
                ctx.assertTrue(army.attacking(husk[0].getUUID()), "AC-DEV-10: husk " + Math.round(d) + " blocks away in view not attacked");
                for (Squad sq : army.squads) army.revert(p.level().getServer(), sq);
                for (int x = 7; x <= 14; x++) for (int y = 1; y <= 5; y++) ctx.setBlock(new net.minecraft.core.BlockPos(x, y, 32), net.minecraft.world.level.block.Blocks.STONE);
                mark[0] = t;
                SoldierGameTests.log("AC-DEV-10: husk %.1f blocks away attacked through the swing packet", d);
                return false;
            }
            if (t - mark[0] < 6) return false;
            LeaderClick.beginPick(p, "entity", "attack", "null", "0s", "未编队士兵", java.util.List.of());
            p.connection.handleAnimate(new net.minecraft.network.protocol.game.ServerboundSwingPacket(InteractionHand.MAIN_HAND));
            ctx.assertTrue(!army.attacking(husk[0].getUUID()), "AC-DEV-10: attacked a husk behind a wall");
            ctx.assertTrue(army.squads[Squad.POOL_SOLDIER].state.order().type().equals("follow") && army.squads[Squad.POOL_SOLDIER].state.order().dest() == null,
                    "AC-DEV-10: wall swing changed the standing order " + army.squads[Squad.POOL_SOLDIER].state);
            SoldierGameTests.log("AC-DEV-10: behind a wall not attacked; wall swing does not order hold");
            husk[0].discard();
            return true;
        });
    }

    /**
     * AC-HOME-2：首领站在平地，6 名士兵 + 4 名指挥官跟随、无目标，第 400–1,200 tick 每 20 tick 采样每名兵到最近队友的水平距离：
     * ①指挥官最近队友距离中位 ≥ 士兵中位 × 0.7；②指挥官两两 &lt; 1.5 格的占比 ≤ 士兵两两 &lt; 1.5 格占比 + 0.10；③指挥官到首领距离中位 ∈ [3, 8]
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_home_2", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1700)
    public void ac_home_2_commander_spread(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 8102);
        SoldierGameTests.arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        String name = "gt_m_home2";
        Vec3 home = new Vec3(40.5, 1, 40.5);
        Vec3 abs = ctx.absoluteVec(home);
        GtBots.spawn(server, name, abs, 0, 0, ctx.getLevel().dimension().identifier());
        boolean[] spawned = {false};
        long[] t0 = {-1};
        List<Double> cmdNear = new ArrayList<>(), solNear = new ArrayList<>(), cmdLead = new ArrayList<>();
        int[] cmdPairs = {0, 0}, solPairs = {0, 0};
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) return;
            if (m.position().distanceToSqr(abs) > 4e-4) m.snapTo(abs);
            if (!spawned[0]) {
                for (int k = 0; k < 10; k++) {
                    double a = k * Math.PI * 2 / 10;
                    SoldierGameTests.spawn(ctx, new Vec3(40.5 + Math.cos(a) * 6, 1, 40.5 + Math.sin(a) * 6), 0f, k < 6 ? TroopFixture.SOLDIER : TroopFixture.COMMANDER, m.getUUID());
                }
                spawned[0] = true;
                return;
            }
            List<ServerPlayer> sol = new ArrayList<>(), com = new ArrayList<>();
            for (BotUnit u : NullArmy.soldiers()) {
                ServerPlayer q = server.getPlayerList().getPlayer(u.id);
                if (q == null) continue;
                (TroopFixture.of(u) == TroopFixture.COMMANDER ? com : sol).add(q);
            }
            if (t0[0] < 0) {
                if (sol.size() + com.size() < 10) return;
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            if (t >= 400 && t <= 1200 && t % 20 == 0) {
                List<ServerPlayer> all = new ArrayList<>(sol);
                all.addAll(com);
                for (ServerPlayer q : all) {
                    double best = Double.POSITIVE_INFINITY;
                    for (ServerPlayer o : all) if (o != q) best = Math.min(best, Math.hypot(q.getX() - o.getX(), q.getZ() - o.getZ()));
                    (com.contains(q) ? cmdNear : solNear).add(best);
                    if (com.contains(q)) cmdLead.add(Math.hypot(q.getX() - m.getX(), q.getZ() - m.getZ()));
                }
                pairs(com, cmdPairs);
                pairs(sol, solPairs);
            }
            if (t < 1200) return;
            double cm = med(cmdNear), sm = med(solNear), cl = med(cmdLead);
            double cc = cmdPairs[0] / (double) Math.max(1, cmdPairs[1]), sc = solPairs[0] / (double) Math.max(1, solPairs[1]);
            SoldierGameTests.log("AC-HOME-2: nearest-mate distance commanders p10/p50/p90 %s | soldiers %s; pairs <1.5 commanders %.3f soldiers %.3f; commander-leader median %.2f",
                    q3(cmdNear), q3(solNear), cc, sc, cl);
            if (server.getPlayerList().getPlayerByName(name) != null) GtBots.kill(server, name);
            ctx.assertTrue(cm >= 0.7 * sm, "AC-HOME-2 1: commander nearest-mate median " + cm + " < 0.7 x soldiers " + sm);
            ctx.assertTrue(cc <= sc + 0.10, "AC-HOME-2 2: commander close-pair share " + cc + " vs soldiers " + sc);
            ctx.assertTrue(cl >= 3 && cl <= 8, "AC-HOME-2 3: commander-leader median " + cl);
            SoldierGameTests.finish(ctx);
        });
    }

    private static void pairs(List<ServerPlayer> l, int[] acc) {
        for (int i = 0; i < l.size(); i++)
            for (int j = i + 1; j < l.size(); j++) {
                acc[1]++;
                if (Math.hypot(l.get(i).getX() - l.get(j).getX(), l.get(i).getZ() - l.get(j).getZ()) < 1.5) acc[0]++;
            }
    }

    private static double med(List<Double> xs) {
        if (xs.isEmpty()) return Double.NaN;
        List<Double> s = new ArrayList<>(xs);
        s.sort(null);
        return s.get(s.size() / 2);
    }

    private static String q3(List<Double> xs) {
        if (xs.isEmpty()) return "-";
        List<Double> s = new ArrayList<>(xs);
        s.sort(null);
        return String.format(Locale.ROOT, "%.2f/%.2f/%.2f (n %d)", s.get((int) (0.1 * (s.size() - 1))), s.get(s.size() / 2), s.get((int) Math.ceil(0.9 * (s.size() - 1))), s.size());
    }
    /**
     * 性能剖析（0.8.1，录像审计 audit_0743 §3：50 名指挥官 + 地图 bot 时 52–64 ms / tick）：40 名 NULL 兵（26 名指挥官 + 14 名士兵）+ 10 只敌对尸壳（不动、高血），
     * 第 200–800 tick 打开 Prof.profile，照报每 tick 服务端平均耗时与各段 / 各技能的 µs / tick（不设线）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_perf_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600, required = false)
    public void ac_perf_1_mace_load(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 8111);
        SoldierGameTests.arena(ctx, 20);
        MinecraftServer server = ctx.getLevel().getServer();
        String name = "gt_m_perf1";
        Vec3 abs = ctx.absoluteVec(new Vec3(40.5, 1, 40.5));
        GtBots.spawn(server, name, abs, 0, 0, ctx.getLevel().dimension().identifier());
        boolean[] spawned = {false};
        long[] t0 = {-1}, wall = {0};
        double[] mspt = {0};
        int[] samples = {0};
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) return;
            if (!spawned[0]) {
                // 指挥官最多 26 名（A–Z，作者 11-06 晚）：其余 14 名出士兵，总数仍 40（11-13 起 40 名指挥官的夹具被拒，quarantine ac_perf_1）
                for (int k = 0; k < 40; k++) {
                    double a = k * Math.PI * 2 / 40;
                    SoldierGameTests.spawn(ctx, new Vec3(40.5 + Math.cos(a) * 8, 1, 40.5 + Math.sin(a) * 8), 0f,
                            k < CommanderLetters.MAX ? TroopFixture.COMMANDER : TroopFixture.SOLDIER, m.getUUID());
                }
                for (int k = 0; k < 10; k++) {
                    double a = k * Math.PI * 2 / 10;
                    var h = SoldierGameTests.dummy(ctx, new Vec3(40.5 + Math.cos(a) * 16, 1, 40.5 + Math.sin(a) * 16));
                    h.setSilent(true);
                }
                spawned[0] = true;
                return;
            }
            if (t0[0] < 0) {
                if (NullArmy.soldiers().size() < 40 && ctx.getTick() < 600) return;
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            if (t == 200) {
                io.github.noncontextual.playerecho.brain.core.Prof.PROF.clear();
                io.github.noncontextual.playerecho.brain.core.Prof.profile = true;
                wall[0] = System.nanoTime();
            }
            if (t > 200 && t <= 800) {
                mspt[0] += server.getAverageTickTimeNanos() / 1e6;
                samples[0]++;
            }
            if (t < 800) return;
            io.github.noncontextual.playerecho.brain.core.Prof.profile = false;
            double secs = (System.nanoTime() - wall[0]) / 1e9;
            List<java.util.Map.Entry<String, long[]>> rows = new ArrayList<>(io.github.noncontextual.playerecho.brain.core.Prof.PROF.entrySet());
            rows.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
            StringBuilder sb = new StringBuilder();
            for (var e : rows) sb.append(String.format(Locale.ROOT, " %s=%.0fus/tick(%.1fus/call)", e.getKey(), e.getValue()[0] / 1e3 / 600, e.getValue()[0] / 1e3 / Math.max(1, e.getValue()[1])));
            SoldierGameTests.log("AC-PERF-1: %d units, server avg %.2f ms/tick over 600 ticks (wall %.1f s); brain sections:%s", NullArmy.soldiers().size(),
                    mspt[0] / Math.max(1, samples[0]), secs, sb);
            if (server.getPlayerList().getPlayerByName(name) != null) GtBots.kill(server, name);
            SoldierGameTests.finish(ctx);
        });
    }
}
