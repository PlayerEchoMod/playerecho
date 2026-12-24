package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.boss.BossFixtures;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.unit.Placement;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.ui.HomeModel;
import io.github.noncontextual.playerecho.ui.EntryPanel;
import io.github.noncontextual.playerecho.ui.KitPanel;
import io.github.noncontextual.playerecho.ui.PlayerEchoCommands;
import io.github.noncontextual.playerecho.ui.SummonActions;
import io.github.noncontextual.playerecho.ui.SummonPanel;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.boss.SummonRequests;
import io.github.noncontextual.playerecho.boss.FactionTemplate;
import io.github.noncontextual.playerecho.boss.FactionTemplateLoader;
import io.github.noncontextual.playerecho.boss.JamatoBoss;
import io.github.noncontextual.playerecho.army.CommanderLetters;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.unit.UnitCap;
import io.github.noncontextual.playerecho.world.WorldState;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 0.8.0 改名 PlayerEcho 的命令验收（AC-NAME-1 / 2 / 4 / 5 / 6 / 8，docs/COMMANDS.md） */
public class CommandGameTests {
    /** 收集命令反馈的输出端 */
    static final class Capture implements CommandSource {
        final List<Component> lines = new ArrayList<>();

        @Override
        public void sendSystemMessage(Component message) {
            lines.add(message);
        }

        @Override
        public boolean acceptsSuccess() {
            return true;
        }

        @Override
        public boolean acceptsFailure() {
            return true;
        }

        @Override
        public boolean shouldInformAdmins() {
            return false;
        }

        List<String> strings() {
            List<String> out = new ArrayList<>();
            for (Component t : lines) out.add(t.getString());
            return out;
        }
    }

    record Run(int result, Capture out) {}

    static Run run(CommandSourceStack base, String cmd) {
        Capture c = new Capture();
        CommandSourceStack src = base.withSource(c);
        try {
            return new Run(src.getServer().getCommands().getDispatcher().execute(cmd, src), c);
        } catch (CommandSyntaxException e) {
            throw new AssertionError("/" + cmd + ": " + e.getMessage(), e);
        }
    }

    /**
     * 玩家 p 的命令源提到权限等级 2：/playerecho 根只给管理员（作者 11-06 夜），测领袖 / kit / 队员分支时用它过根；
     * 命令源有权限，面板自领仍按 p 本人判
     */
    static CommandSourceStack asOp(ServerPlayer p) {
        return p.createCommandSourceStack().withPermission(net.minecraft.server.permissions.LevelBasedPermissionSet.GAMEMASTER);
    }

    /** 把玩家加进 / 移出 ops 名单（kit、珍珠队员只给管理员，作者 11-06 夜）；加了的测试必须在 finally 里移出 */
    static void op(ServerPlayer p, boolean on) {
        var entry = new net.minecraft.server.players.NameAndId(p.getGameProfile());
        var players = p.level().getServer().getPlayerList();
        if (on) players.op(entry, java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER), java.util.Optional.empty());
        else players.deop(entry);
    }

    /** 非管理员打 /playerecho、/pecho 与旧根：解析就失败（根要管理员），什么也不执行 */
    static void assertRootDenied(GameTestHelper ctx, ServerPlayer p, String... cmds) {
        var dispatcher = p.level().getServer().getCommands().getDispatcher();
        for (String root : List.of(io.github.noncontextual.playerecho.platform.CommandBuilders.ROOT, PlayerEchoCommands.ALIAS))
            ctx.assertTrue(!dispatcher.getRoot().getChild(root).canUse(p.createCommandSourceStack()), "non-operator must not see /" + root);
        for (String c : cmds) {
            boolean refused;
            try { dispatcher.execute(c, p.createCommandSourceStack()); refused = false; }
            catch (CommandSyntaxException expected) { refused = true; }
            ctx.assertTrue(refused, "non-operator /" + c + " must fail to parse");
        }
    }

    static Run run(GameTestHelper ctx, String cmd) {
        return run(ctx.getLevel().getServer().createCommandSourceStack().withLevel(ctx.getLevel()), cmd);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_name_1", structure = "fakesoldiers-gametest:arena", maxTicks = 60)
    public void ac_name_1_alias_redirect(GameTestHelper ctx) {
        Run a = run(ctx, "pecho unit list"), b = run(ctx, "playerecho unit list");
        ctx.assertTrue(a.result() == b.result(), "AC-NAME-1: pecho army list " + a.result() + " vs playerecho army list " + b.result());
        ctx.assertTrue(a.out().strings().equals(b.out().strings()), "AC-NAME-1: feedback differs " + a.out().strings() + " vs " + b.out().strings());
        Run h = run(ctx, "pecho"), h2 = run(ctx, "playerecho help");
        ctx.assertTrue(!h.out().lines.isEmpty() && h.out().strings().equals(h2.out().strings()), "AC-NAME-1: console /pecho must show help");
        SoldierGameTests.log("AC-NAME-1 pass: alias redirects and console help");
        ctx.succeed();
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_name_2", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_name_2_root_permissions(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        String name = "gt_name_kit";
        CritFixGameTests.floor(ctx);
        CritFixGameTests.spawn(ctx, name, new Vec3(10.5, 1, 12.5), 0);
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            ServerPlayer p = server.getPlayerList().getPlayerByName(name);
            if (p == null || p.tickCount < 2) return;
            done[0] = true;
            try {
                assertRootDenied(ctx, p, "pecho", "playerecho", "pecho kit", "playerecho kit", "playerecho crew leave", "playerecho army");
                op(p, true);
                try {
                    var selection = io.github.noncontextual.playerecho.army.BotSelection.parse(
                            p.createCommandSourceStack(), "kit tier 2 tier 3 tag team team blue");
                    ctx.assertTrue(selection.error() == null && selection.options().tier() == 3
                            && "team".equals(selection.options().tag()) && "blue".equals(selection.options().team()),
                            "kit category and tag may match option names: " + selection.error());
                    Run root = run(p.createCommandSourceStack(), "pecho");
                    ctx.assertTrue(root.out().lines.isEmpty() && p.containerMenu instanceof EntryPanel, "/pecho must open the menu without chat output");
                    var entry = p.containerMenu;
                    entry.clicked(HomeModel.Dest.KIT.slot, 1, ClickType.PICKUP, p);
                    ctx.assertTrue(p.containerMenu == entry, "right click must leave the entry menu open");
                    entry.clicked(HomeModel.Dest.KIT.slot, 0, ClickType.PICKUP, p);
                    ctx.assertTrue(p.containerMenu instanceof KitPanel, "kit entry opens the kit list without a leader token");
                    run(p.createCommandSourceStack(), "playerecho");
                    p.containerMenu.clicked(HomeModel.Dest.SUMMON.slot, 0, ClickType.PICKUP, p);
                    ctx.assertTrue(p.containerMenu instanceof SummonPanel, "summon entry opens the summon catalog");
                    var summon = p.containerMenu;
                    summon.clicked(io.github.noncontextual.playerecho.ui.PanelList.BACK, 1, ClickType.PICKUP, p);
                    ctx.assertTrue(p.containerMenu == summon, "rule 2: right click on the summon catalog's back cell must do nothing");
                    summon.clicked(io.github.noncontextual.playerecho.ui.PanelList.BACK, 0, ClickType.PICKUP, p);
                    ctx.assertTrue(p.containerMenu instanceof EntryPanel, "left click goes back to the entry panel");
                    p.closeContainer();
                    ctx.assertTrue(!run(p.createCommandSourceStack(), "pecho help").out().lines.isEmpty(), "explicit help still writes to chat");
                } finally {
                    op(p, false);
                }
                var kit = server.getCommands().getDispatcher().getRoot().getChild("playerecho").getChild("kit");
                ctx.assertTrue(kit.canUse(asOp(p)) && kit.getChild("give").canUse(asOp(p)), "/playerecho kit give node should be reachable once past the root (claiming is operator-only)");
                // AG1128 R8.5：子节点不再重判根已判过的管理员（COMMANDS.md §1）；非管理员在根就被拒（上面 assertRootDenied）
                ctx.assertTrue(kit.getChild("new").canUse(asOp(p)) && kit.getChild("edit").canUse(asOp(p)),
                        "/playerecho kit new / edit are reachable once past the root");
            } finally {
                CritFixGameTests.kill(ctx, name);
            }
            ctx.succeed();
        });
    }

    /** 说明里任一行含 text（翻译件的原因按片段核对） */
    static boolean says(net.minecraft.world.item.ItemStack stack, String text) {
        return LoreAsserts.lines(stack).stream().anyMatch(line -> line.contains(text));
    }

    /** pecho_ui_1214 §9 召唤操作页：目录左键进操作页；只撤下残部先过范围确认，只送走这一军的残部；撤权后点按被拒 */
    @GameTest(environment = "fakesoldiers-gametest:ac_summon_role_page", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void ac_summon_role_page(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        String name = "gt_summon_role";
        CritFixGameTests.floor(ctx);
        CritFixGameTests.spawn(ctx, name, new Vec3(10.5, 1, 12.5), 0);
        LeaderArmy nul = LeaderArmy.of(JamatoBoss.data().army()), law = LeaderArmy.of(BossSummons.spec("lettucek").army());
        int[] phase = {0};
        int[] at = {0};
        ctx.failIfEver(() -> {
            if (phase[0] >= 3) return;
            ServerPlayer p = server.getPlayerList().getPlayerByName(name);
            if (p == null || p.tickCount < 2) return;
            int tick = server.getTickCount();
            if (phase[0] == 0) {
                java.util.UUID owner = java.util.UUID.randomUUID();
                for (int i = 0; i < 2; i++)
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(4.5 + i, 1, 4.5)), 0,
                            TroopFixture.SOLDIER, owner, false, 4, nul), "fixture: a NULL remnant");
                ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(14.5, 1, 4.5)), 0,
                        java.util.Arrays.stream(TroopFixture.roster(law.faction)).filter(r -> TroopFixture.inEra(r, law.preset())).findFirst().orElseThrow(), owner, false, 4, law),
                        "fixture: a LAW soldier (first rank of the LAW roster in its era)");
                phase[0] = 1;
                at[0] = tick;
                return;
            }
            if (phase[0] == 1) {
                if (tick - at[0] < 5) return;
                ctx.assertTrue(NullArmy.strength(nul) == 2 && NullArmy.strength(law) == 1, "fixture: 2 NULL remnants and 1 LAW soldier, got " + NullArmy.strength(nul) + " / " + NullArmy.strength(law));
                op(p, true);
                run(p.createCommandSourceStack(), "pecho summon");
                ctx.assertTrue(p.containerMenu instanceof SummonPanel, "/pecho summon opens the summon catalog");
                var panel = p.containerMenu;
                int card = GtFixtures.menuSlot(p, FactionTemplateLoader.builtin("jamatop").name());
                ctx.assertTrue(card >= 0 && card < io.github.noncontextual.playerecho.ui.PanelClick.LIST, "the summon catalog has a JamatoP card");
                panel.clicked(card, 0, ClickType.PICKUP, p);
                ctx.assertTrue(p.containerMenu instanceof SummonActions, "left click on the card opens its action page: " + p.containerMenu);
                var page = p.containerMenu;
                ctx.assertTrue(NullArmy.strength(nul) == 2, "opening the action page does nothing to the army");
                ctx.assertTrue(page.getSlot(SummonActions.SUMMON).getItem().is(net.minecraft.world.item.Items.GRAY_STAINED_GLASS_PANE)
                        && says(page.getSlot(SummonActions.SUMMON).getItem(), "残部"), "with remnants, plain summon is grey and says why");
                ctx.assertTrue(says(page.getSlot(SummonActions.REMOVE).getItem(), "未在场"), "remove is grey: not on the field");
                ctx.assertTrue(!page.getSlot(SummonActions.TAKEOVER).getItem().is(net.minecraft.world.item.Items.GRAY_STAINED_GLASS_PANE)
                        && !page.getSlot(SummonActions.REMNANTS).getItem().is(net.minecraft.world.item.Items.GRAY_STAINED_GLASS_PANE), "takeover and remnants-only are available");
                page.clicked(SummonActions.REMNANTS, 0, ClickType.PICKUP, p);
                ctx.assertTrue(p.containerMenu instanceof SummonActions.Confirm && NullArmy.strength(nul) == 2, "remnants-only opens the range confirmation first");
                p.containerMenu.clicked(SummonActions.Confirm.OK, 0, ClickType.PICKUP, p);
                ctx.assertTrue(p.containerMenu instanceof SummonActions, "after the action the page returns to the action page");
                phase[0] = 2;
                at[0] = tick;
                return;
            }
            if (tick - at[0] < 5) return;
            ctx.assertTrue(NullArmy.strength(nul) == 0 && NullArmy.strength(law) == 1, "only the NULL remnants left: " + NullArmy.strength(nul) + " / " + NullArmy.strength(law));
            ctx.assertTrue(BossSummons.jamato() == null, "remnants-only does not summon the boss");
            var page = p.containerMenu;
            ctx.assertTrue(page instanceof SummonActions, "still on the action page");
            op(p, false);
            page.clicked(SummonActions.SUMMON, 0, ClickType.PICKUP, p);
            ctx.assertTrue(p.containerMenu == page && BossSummons.jamato() == null, "after losing op the click is refused and stays on the page");
            p.closeContainer();
            Dismissal.disband(server, law);
            CritFixGameTests.kill(ctx, name);
            phase[0] = 3;
            SoldierGameTests.log("AC-SUMMON-ROLE pass: role page, remnants only, non-op grey");
            ctx.succeed();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_faction_template_death", structure = "fakesoldiers-gametest:arena", maxTicks = 650)
    public void standbyStaysBackWhenLeaderDiesOnArrival(GameTestHelper ctx) {
        var server = ctx.getLevel().getServer();
        var law = LeaderArmy.of("law");
        var held = new java.util.HashMap<String, String>();
        LeaderPanelGameTests.run(ctx, "gt_reserve_death", (player, tick) -> {
            if (tick == 0) {
                player.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                ctx.assertTrue(run(asOp(player), "pecho summon LettuceK").result() == 1, "accepted the LAW summon");
                return false;
            }
            if (held.isEmpty()) {
                var leader = server.getPlayerList().getPlayerByName("LettuceK");
                var unit = leader == null ? null : NullArmy.unitOf(leader);
                if (unit == null || unit.command.held()) return false;
                var spec = BossSummons.spec("lettucek");
                ctx.assertTrue(unit.spec.placement().leader() && unit.spec.placement().matches(spec.squad().commander(), spec.squad().commander().value().bot(), player.getUUID(), false), "the leader row grants the two extra totems");
                NullArmy.summonMembers(law, "LettuceK").forEach((name, member) -> {
                    if (member.staged()) held.put(name, member.life());
                });
                ctx.assertTrue(held.size() > 16, "the first wave and reserve are still in staging at leader arrival");
                // P-117：模板首领 = law:LettuceK + addItems 两个普通图腾；召回重整（equip 重发）后还是 2 个，补给目标量也按 2 个算，玩家那套仍是 0
                ctx.assertTrue(FactionLawGameTests.plainTotems(leader) == 2, "the template LettuceK carries 2 plain totems: " + FactionLawGameTests.plainTotems(leader));
                for (int i = 0; i < leader.getInventory().getContainerSize(); i++)
                    if (leader.getInventory().getItem(i).is(net.minecraft.world.item.Items.TOTEM_OF_UNDYING)) leader.getInventory().setItem(i, net.minecraft.world.item.ItemStack.EMPTY);
                var first = unit.equipment.loadout();
                ctx.assertTrue(first != null, "birth must retain the issued kit");
                unit.equipment.reissue(leader);
                ctx.assertTrue(unit.equipment.loadout() == first, "recall must reuse the frozen loadout");
                ctx.assertTrue(FactionLawGameTests.plainTotems(leader) == 2, "re-kitting the template LettuceK gives the 2 totems back: " + FactionLawGameTests.plainTotems(leader));
                String kit = unit.equipment.kit(leader);
                int target = io.github.noncontextual.playerecho.unit.ShulkerProbe.kitCounts(server, kit,
                        io.github.noncontextual.playerecho.unit.SoldierEquipment.kitItems(server, kit, unit.spec, unit.owner))[io.github.noncontextual.playerecho.kits.EnderSupply.TOTEM];
                int playerKit = io.github.noncontextual.playerecho.unit.ShulkerProbe.kitCounts(server, "person:LettuceK.law_leader", io.github.noncontextual.playerecho.kits.Kits.effective(server, "person:LettuceK.law_leader"))[io.github.noncontextual.playerecho.kits.EnderSupply.TOTEM];
                ctx.assertTrue("person:LettuceK.law_leader".equals(kit) && target == 2 && playerKit == 0, "restock target: template " + kit + " = " + target + " totems, player kit = " + playerKit);
                leader.kill(ctx.getLevel());
                return false;
            }
            if (BossSummons.isActive("lettucek")) return false;
            // ontology §9.1：首领死亡时剩余冻结为此刻的在场人数；旁观待命的不算在场，不再出兵
            var roster = NullArmy.summonMembers(law, "LettuceK");
            long stillStaged = held.keySet().stream().filter(n -> roster.containsKey(n) && roster.get(n).staged()).count();
            ctx.assertTrue(stillStaged == 0, "standby Bots do not deploy after the leader dies: held " + held.size() + " still staged " + stillStaged);
            BossSummons.remove("lettucek", server);
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_faction_template_top_up", structure = "fakesoldiers-gametest:arena", maxTicks = 650)
    public void resummonTopsUpTwoRemnants(GameTestHelper ctx) {
        var server = ctx.getLevel().getServer();
        var law = LeaderArmy.of("law");
        var spec = BossSummons.spec("lettucek");
        var remnants = new java.util.HashMap<String, String>();
        // protocols_1217 §2 + ontology §9.4：在场 = 各行 field，预备里只有待命的那部分上线（staged 照写，否则公式）
        int standby = standby(spec.squad().positions());
        int present = spec.squad().positions().stream().filter(r -> !r.id().endsWith(Position.RESERVE)).mapToInt(Position::count).sum() + standby;
        boolean[] summoned = {false};
        LeaderPanelGameTests.run(ctx, "gt_reserve_topup", (player, tick) -> {
            if (tick == 0) {
                player.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                // 同批别的测试失败时留下的 LettuceK 从属军（sub:…/lettucek/…）占着固定名，先遣散
                Dismissal.dismissWhere(server, q -> {
                    var u = NullArmy.unitOf(q);
                    var a = u == null ? null : LeaderArmy.ofUnit(u);
                    return a != null && a != law && a.faction.contains("/lettucek/");
                });
                var rank = TroopFixture.byKey("law", "lawman");
                for (int i = 0; i < 2; i++) {
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),
                            player.position().add(5 + i, 0, 0), 0, rank, null, false, 4, law), "stage the fixture remnant");
                    remnants.put(BotSpawning.lastSpawned, StagedBots.life(BotSpawning.lastSpawned));
                }
                return false;
            }
            if (!summoned[0]) {
                if (!remnants.keySet().stream().allMatch(NullArmy.units()::containsKey)) return false;
                var result = run(asOp(player), "pecho summon LettuceK");
                // 前一个测试失败时留下的 LAW 固定名要 40 tick 才下线，等它走完再判
                if (result.result() == 0 && tick < 300 && result.out().strings().stream().anyMatch(line -> line.contains("已在场或待上线"))) return false;
                ctx.assertTrue(result.result() == 1 && result.out().strings().stream().anyMatch(line -> line.contains("补齐到满编")),
                        "the command announces the top-up: " + result.result() + " " + result.out().strings() + " law strength " + NullArmy.strength(law));
                summoned[0] = true;
                return false;
            }
            if (tick % 100 == 0) SoldierGameTests.log("top-up: staged %d of %d, strength %d of %d, pending %d", StagedBots.stagedCount(law), standby, NullArmy.strength(law), present, StagedBots.stagedPending(law, null));
            if (StagedBots.stagedCount(law) != standby || NullArmy.strength(law) != present || StagedBots.stagedPending(law, null) != 0) return false;
            var roster = NullArmy.summonMembers(law, "LettuceK");
            var row = spec.squad().positions().stream().filter(p -> p.id().equals("m1")).findFirst().orElseThrow();
            ctx.assertTrue(remnants.size() == 2 && roster.keySet().containsAll(remnants.keySet()), "both names remain enlisted");
            remnants.forEach((name, life) -> {
                var member = roster.get(name);
                ctx.assertTrue(life.equals(member.life()) && member.placement().matches(row, row.bot(), player.getUUID(), false)
                        && !member.staged(), "adopted the original lawman life into the main row: " + name);
            });
            ctx.assertTrue(roster.values().stream().map(NullArmy.SummonMember::life).distinct().count() == present - 1
                    && roster.values().stream().filter(m -> m.placement().reserve() && m.staged()).count() == standby,
                    "each life fills one slot and the reserve remains separate");
            BossSummons.remove("lettucek", server);
            return true;
        });
    }

    /** 召唤运行时的行已拆成在场行与预备行（id + RESERVE）：按编制行合回去再套 ontology §9.4 公式 */
    static int standby(List<Position> rows) {
        var field = new java.util.HashMap<String, Integer>();
        var reserve = new java.util.HashMap<String, Integer>();
        for (var r : rows) {
            if (r.leads()) continue;
            if (r.id().endsWith(Position.RESERVE)) reserve.merge(Position.baseId(r.id()), r.count(), Integer::sum);
            else field.merge(r.id(), r.field(), Integer::sum);
        }
        int n = 0;
        for (var e : reserve.entrySet()) {
            int f = field.getOrDefault(e.getKey(), 0);
            n += Math.max(0, Math.min(e.getValue(), (int) Math.ceil(1.5 * f) - f));
        }
        return n;
    }

    private record PresetBaseline(String id, int attached, int entrance, int reserve,
                                  FactionTemplate.Mode leaderMode, FactionTemplate.Mode memberMode) {}

    private static final List<PresetBaseline> PRESET_BASELINES = List.of(
            new PresetBaseline("arachn1d", 77, 56, 21, FactionTemplate.Mode.HORN, FactionTemplate.Mode.WITH_LEADER),
            new PresetBaseline("yungyx", 83, 62, 21, FactionTemplate.Mode.HORN, FactionTemplate.Mode.WITH_LEADER),
            new PresetBaseline("ashswagg", 44, 44, 0, null, FactionTemplate.Mode.STEALTH),
            new PresetBaseline("clownpierce", 66, 48, 18, FactionTemplate.Mode.PORTAL, FactionTemplate.Mode.PORTAL),
            new PresetBaseline("jamatop", 54, 40, 14, FactionTemplate.Mode.PORTAL, FactionTemplate.Mode.PORTAL),
            new PresetBaseline("lettucek", 310, 158, 152, FactionTemplate.Mode.HORN, FactionTemplate.Mode.WITH_LEADER),
            new PresetBaseline("saparata", 69, 50, 19, FactionTemplate.Mode.INSTANT, FactionTemplate.Mode.AIRDROP),
            new PresetBaseline("spokeishere", 52, 36, 16, FactionTemplate.Mode.PORTAL, FactionTemplate.Mode.PORTAL),
            new PresetBaseline("theoathbinder", 78, 58, 20, FactionTemplate.Mode.HORN, FactionTemplate.Mode.WITH_LEADER));
    // Wemmbu、FlameFrags 走 /pecho bot 生成独立 Bot，没有召唤模板（ontology §「原剧领袖」）

    @GameTest(environment = "fakesoldiers-gametest:ac_faction_presets_enemy", structure = "fakesoldiers-gametest:arena", maxTicks = 9500)
    public void hostilePresetBaselines(GameTestHelper ctx) {
        runPresetBaselines(ctx, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_faction_presets_dev", structure = "fakesoldiers-gametest:arena", maxTicks = 9500)
    public void devPresetBaselines(GameTestHelper ctx) {
        runPresetBaselines(ctx, true);
    }

    private static void runPresetBaselines(GameTestHelper ctx, boolean dev) {
        var server = ctx.getLevel().getServer();
        String name = dev ? "gt_ftpl_dev" : "gt_ftpl_enemy";
        String foeName = dev ? "gt_ftpl_d_foe" : "gt_ftpl_e_foe";
        int[] index = {0}, launched = {-1}, battleAt = {-1}, revealAt = {-1};
        var mismatches = new java.util.ArrayList<String>();
        LeaderPanelGameTests.run(ctx, name, (player, tick) -> {
            if (tick == 0) {
                player.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                player.getInventory().clearContent();
                CritFixGameTests.spawn(ctx, foeName, new Vec3(15.5, 1, 12.5), 0);
                if (dev) {
                    op(player, true);
                    ctx.assertTrue(io.github.noncontextual.playerecho.army.Tokens.claimDev(player), "claim the personal army");
                }
                return false;
            }
            var foe = server.getPlayerList().getPlayerByName(foeName);
            if (foe == null) return false;
            if (index[0] >= PRESET_BASELINES.size()) {
                CritFixGameTests.kill(ctx, foeName);
                ctx.assertTrue(mismatches.isEmpty(), "preset first wave, standby and reserve: " + mismatches);
                return true;
            }
            var expected = PRESET_BASELINES.get(index[0]);
            var spec = BossSummons.spec(expected.id());
            ctx.assertTrue(spec != null, "the preset loads: " + expected.id());
            var preset = FactionTemplateLoader.builtin(expected.id());
            var army = dev ? LeaderArmy.of(io.github.noncontextual.playerecho.kits.FactionDefs.personalArmy(player.getUUID()))
                    : LeaderArmy.of(spec.army());
            // generation_1206 G2.4：Dev 召进来的首领带从属军，这一队在从属军里
            var troops = dev && spec.spawnLeader() ? LeaderArmy.subordinate(army, player.getUUID(), expected.id() + "/1") : army;
            if (launched[0] < 0) {
                foe.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                foe.setInvulnerable(true);
                var squad = spec.squad();
                var leaderMode = squad.commander() == null ? null : squad.arrival(squad.commander()).mode();
                ctx.assertTrue(leaderMode == expected.leaderMode() && squad.entrance().mode() == expected.memberMode(),
                        preset.name() + " preserves its leader and member entrance modes");
                if (dev) {
                    String problem = SummonRequests.submitDevTemplate(player, army, preset).problem();
                    ctx.assertTrue(problem == null, preset.name() + ": " + problem);
                } else {
                    var outcome = run(asOp(player), "pecho summon " + preset.name());
                    ctx.assertTrue(outcome.result() == 1, preset.name() + ": " + outcome.out().strings());
                }
                launched[0] = tick;
                return false;
            }
            var boss = spec.spawnLeader() ? server.getPlayerList().getPlayerByName(spec.leaderName()) : null;
            if (battleAt[0] >= 0) {
                ctx.assertTrue(boss != null && boss.isAlive(), preset.name() + " stays alive for its skill baseline");
                foe.teleportTo(boss.getX() + 38, boss.getY() + 2, boss.getZ());
                if (BossFixtures.leaderSkillUses(boss.getUUID()) == 0) {
                    if ((tick - battleAt[0]) % 100 == 0) SoldierGameTests.log("%s waits for a skill: %s", preset.name(), BossFixtures.driverInfo(server, boss.getUUID()));
                    ctx.assertTrue(tick - battleAt[0] < 420, preset.name() + " used a configured leader skill: " + BossFixtures.driverInfo(server, boss.getUUID()));
                    return false;
                }
                foe.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                if (dev) disbandDev(server, army, troops);
                else BossSummons.remove(expected.id(), server);
                battleAt[0] = launched[0] = -1;
                index[0]++;
                return false;
            }
            var leader = boss == null ? null : NullArmy.unitOf(boss);
            int arrived = troops == null ? leader == null ? 0 : 1
                    : (int) NullArmy.summonMembers(troops, "").values().stream().filter(bot -> !bot.staged()).count();
            int staged = troops == null ? 0 : StagedBots.stagedCount(troops);
            boolean ready = arrived >= expected.entrance() && (!spec.spawnLeader() || leader != null && leader.hasLeaderSkills() && !leader.command.held());
            if (!ready) {
                ctx.assertTrue(tick - launched[0] < 950, preset.name() + " arrived " + arrived + " and staged " + staged);
                return false;
            }
            // 预备 = 模板各行 count − field；召唤运行时的预备行只剩待命那部分（GateSkillRunner.deployRows）
            int standby = standby(spec.squad().positions());
            int reserve = preset.squads().stream().flatMap(q -> q.positions().stream()).filter(r -> !r.leads()).mapToInt(Position::reserve).sum();
            if (arrived != expected.entrance() || staged != standby || reserve != expected.reserve() || expected.entrance() + reserve != expected.attached())
                mismatches.add(preset.name() + " arrived " + arrived + " staged " + staged + " of " + standby + " reserve " + reserve);
            if (dev) ctx.assertTrue(player.getUUID().equals(army.leader), "the holder remains the personal-army leader");
            if (dev && spec.spawnLeader()) ctx.assertTrue(troops.root() == army && boss.getUUID().equals(troops.holder()),
                    preset.name() + " leads its own subordinate army under the holder");
            var actualKits = new java.util.HashMap<String, Integer>();
            var lives = new HashSet<String>();
            var seats = new HashSet<Placement.Address>();
            var instances = new HashSet<java.util.UUID>();
            for (var unit : NullArmy.units().values()) {
                if (troops == null ? unit != leader : LeaderArmy.ofUnit(unit) != troops) continue;
                var placement = unit.spec.placement();
                var address = placement.address();
                ctx.assertTrue(address != null && spec.id().equals(address.template()) && address.instance() != null
                        && address.squad() == 1 && seats.add(address) && lives.add(unit.incarnation),
                        "each preset slot has a unique address and life: " + address);
                instances.add(address.instance());
                var row = spec.squad().positions().stream().filter(p -> p.id().equals(address.row())).findFirst().orElseThrow();
                ctx.assertTrue(address.index() < row.count() && placement.reserve() == row.reserveOnly()
                        && placement.reserve() == unit.command.held() && (unit == leader) == row.leads()
                        && placement.standalone() == (troops == null)
                        && row.bot().equals(unit.spec.bot())
                        && TroopFixture.of(unit) == TroopFixture.execution(spec.army(), placement),
                        "Bot, rank, treatment and reserve match " + address + ": row " + row + " placement " + placement + " held " + unit.command.held()
                                + " bot " + unit.spec.bot() + " troop " + TroopFixture.of(unit) + "/" + TroopFixture.execution(spec.army(), placement));
                // Dev 召来的首领在自己的从属军里；模板行里没有首领，Kit 只数成员
                if (unit != leader) actualKits.merge(unit.spec.kit(), 1, Integer::sum);
            }
            ctx.assertTrue(instances.size() == 1 && lives.size() == expected.entrance() + standby, "one complete summon instance: " + instances.size() + " instances, " + lives.size() + " lives of " + (expected.entrance() + standby));
            ctx.assertTrue(actualKits.equals(expectedKits(spec.squad().positions())), preset.name() + " matches the exact preset Kits: " + actualKits + " want " + expectedKits(spec.squad().positions()));
            // DEP1206 第 3 轮：每位领袖按自己文件里的 entry 入场——隐身时长照单子，号角入场的兵最后穿上甲（现身）
            var memberSheet = BossFixtures.memberSheet(spec);
            var deployed = NullArmy.units().values().stream().filter(bot -> troops != null && LeaderArmy.ofUnit(bot) == troops && !bot.command.held()
                    && bot != leader && (TroopFixture.of(bot) == null || !TroopFixture.of(bot).wraith())).map(bot -> server.getPlayerList().getPlayer(bot.id)).filter(java.util.Objects::nonNull).toList();
            int sheetTicks = memberSheet.invisibility(spec.army());
            if (revealAt[0] < 0) {
                // 短隐身（LAW / Cinder 落地 10 s）到这里可能已过，只核「没有」与「长」两头
                if (sheetTicks == 0 || sheetTicks >= 1200)
                    ctx.assertTrue(deployed.stream().allMatch(bot -> bot.hasEffect(net.minecraft.world.effect.MobEffects.INVISIBILITY) == sheetTicks > 0),
                            preset.name() + " members' entry invisibility follows the leader's entry sheet (" + sheetTicks + ")");
                if (spec.spawnLeader()) ctx.assertTrue(!leader.command.held() && (spec.leaderSheet().invisibility(spec.army()) > 0
                        || !boss.hasEffect(net.minecraft.world.effect.MobEffects.INVISIBILITY)), preset.name() + " leader left staging by his entry sheet");
                revealAt[0] = tick;
            }
            if (memberSheet.path() == io.github.noncontextual.playerecho.kits.FactionDefs.EntryPath.HORN
                    && !deployed.stream().allMatch(bot -> !bot.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).isEmpty())) {
                ctx.assertTrue(tick - revealAt[0] < 600, preset.name() + " horn-entered members reveal (put armour on)");
                return false;
            }
            revealAt[0] = -1;
            if (spec.spawnLeader()) {
                boss.setInvulnerable(true);
                // generation_1206 G2.4：从属军跟着首领，增援要首领离开自己的兵（jamatop.json gate.reinforce radius 16）
                if (troops != army) boss.teleportTo(boss.getX() - 24, boss.getY(), boss.getZ());
                foe.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
                foe.setInvulnerable(true);
                foe.setNoGravity(true);
                if (army != null) io.github.noncontextual.playerecho.army.Hostility.set(army, io.github.noncontextual.playerecho.army.Hostility.Kind.PLAYER,
                        foe.getStringUUID(), io.github.noncontextual.playerecho.army.Hostility.Level.ENEMY, foeName);
                battleAt[0] = tick;
                return false;
            }
            if (dev) disbandDev(server, army, troops);
            else BossSummons.remove(expected.id(), server);
            launched[0] = -1;
            index[0]++;
            return false;
        });
    }

    private static void disbandDev(net.minecraft.server.MinecraftServer server, LeaderArmy army, LeaderArmy troops) {
        if (troops != army) Dismissal.disband(server, troops, true);
        Dismissal.disband(server, army, true);
    }

    /** 召唤运行时的行（在场 + 待命）：首领行不算，和模板一样 */
    static Map<String, Integer> expectedKits(List<Position> rows) {
        var counts = new java.util.HashMap<String, Integer>();
        for (var row : rows) {
            if (row.leads()) continue;
            var kit = Players.player(null, row.bot()).kit();
            if (!kit.fixed()) throw new IllegalArgumentException("expected a fixed kit for " + row.id());
            counts.merge(kit.labels().getFirst(), row.count(), Integer::sum);
        }
        return counts;
    }

    /** generation_1206 G2.4：Dev 召预设 → 首领带从属军；从属军、总指挥与他的兵互不为敌，与敌军照常互为敌人；总指挥军解散后从属军独立 */
    @GameTest(environment = "fakesoldiers-gametest:ac_dev_subordinate_army", structure = "fakesoldiers-gametest:arena", maxTicks = 1200)
    public void devPresetLeaderBringsASubordinateArmy(GameTestHelper ctx) {
        var server = ctx.getLevel().getServer();
        var preset = FactionTemplateLoader.builtin("saparata");
        var spec = BossSummons.spec(preset.id());
        var enemy = LeaderArmy.of("gt_sub_enemy");
        String[] fixtures = {null, null};
        int originalCap = io.github.noncontextual.playerecho.unit.UnitCap.get();
        LeaderPanelGameTests.run(ctx, "gt_sub_cmd", (holder, tick) -> {
            var army = LeaderArmy.of(io.github.noncontextual.playerecho.kits.FactionDefs.personalArmy(holder.getUUID()));
            String subId = io.github.noncontextual.playerecho.kits.FactionDefs.subordinateArmy(holder.getUUID(), preset.id() + "/1");
            if (tick == 0) {
                holder.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                holder.getInventory().clearContent();
                op(holder, true);
                ctx.assertTrue(io.github.noncontextual.playerecho.army.Tokens.claimDev(holder), "claim the personal army");
                var draft = new StrikeSettings();
                draft.positions.add(Position.bot(Players.DEFAULT_BOT, 1));
                ctx.assertTrue(GenerationDraft.stageNew(holder, draft, draft, army).text().startsWith("已生成 1 名"), "the commander's own Bot");
                fixtures[0] = BotSpawning.lastSpawned;
                ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), holder.position().add(-14, 0, 0), 0,
                        TroopFixture.SOLDIER, null, false, 4, enemy), "the enemy army's soldier");
                fixtures[1] = BotSpawning.lastSpawned;
                enemy.hostility.declareHostile(army.faction);
                io.github.noncontextual.playerecho.unit.UnitCap.set(NullArmy.count() + 8);
                String refusal = SummonRequests.submitDevTemplate(holder, army, preset).problem();
                ctx.assertTrue(refusal == null, "submit the preset to the personal army: " + refusal);
                return false;
            }
            var sub = LeaderArmy.byId(subId);
            var boss = server.getPlayerList().getPlayerByName(spec.leaderName());
            var leader = boss == null ? null : NullArmy.unitOf(boss);
            var own = fixtures[0] == null ? null : NullArmy.units().get(fixtures[0].toLowerCase(java.util.Locale.ROOT));
            var foe = fixtures[1] == null ? null : NullArmy.units().get(fixtures[1].toLowerCase(java.util.Locale.ROOT));
            var ownBot = own == null ? null : server.getPlayerList().getPlayer(own.id);
            var foeBot = foe == null ? null : server.getPlayerList().getPlayer(foe.id);
            if (ownBot != null) ownBot.setInvulnerable(true);
            if (ownBot != null && own.command.held() && !StagedBots.stagedPending(fixtures[0]))
                io.github.noncontextual.playerecho.deploy.StealthDeployment.arriveFromStaging(ownBot, own, ctx.getLevel(), holder.position().add(3, 0, 0), 0, 0, io.github.noncontextual.playerecho.kits.FactionDefs.DREAM.invisibilityTicks());
            if (foeBot != null) foeBot.setInvulnerable(true);
            if (sub == null || leader == null || leader.command.held() || !boss.getUUID().equals(sub.leader) || ownBot == null || own.command.held() || foeBot == null) {
                ctx.assertTrue(tick < 1000, "the preset leader arrives leading its subordinate army");
                return false;
            }
            var members = NullArmy.units().values().stream().filter(u -> !u.standalone() && LeaderArmy.ofUnit(u) == sub && !u.command.held())
                    .map(u -> server.getPlayerList().getPlayer(u.id)).filter(java.util.Objects::nonNull).toList();
            if (members.size() < 2) {
                ctx.assertTrue(tick < 1000, "members arrive with the leader: " + members.size());
                return false;
            }
            try {
                ctx.assertTrue(io.github.noncontextual.playerecho.kits.FactionDefs.subordinateArmy(sub.faction) && !io.github.noncontextual.playerecho.kits.FactionDefs.personalArmy(sub.faction)
                        && sub.root() == army, "the subordinate army hangs under the commander's army: " + sub.faction);
                ctx.assertTrue(boss.getUUID().equals(io.github.noncontextual.playerecho.army.Tokens.holder(sub.faction)), "the subordinate army's token went to the leader bot");
                ctx.assertTrue(holder.getUUID().equals(army.leader), "the commander still leads the personal army");
                ctx.assertTrue(leader.spec.placement().leader() && spec.squad().commander().value().bot().equals(leader.spec.bot())
                        && Players.DEFAULT_BOT.equals(own.spec.bot()) && !own.spec.placement().leader() && own.spec.placement().account() == null,
                        "the subordinate leader and the commander's own Bot retain their distinct treatments");
                for (var member : members) {
                    String who = member.getScoreboardName();
                    ctx.assertTrue(!io.github.noncontextual.playerecho.unit.MaceKit.isEnemy(member, holder) && !io.github.noncontextual.playerecho.unit.MaceKit.isEnemy(member, ownBot)
                            && !io.github.noncontextual.playerecho.unit.MaceKit.isEnemy(ownBot, member), who + " and the commander's side do not attack each other");
                    ctx.assertTrue(io.github.noncontextual.playerecho.unit.MaceKit.isEnemy(member, foeBot) && io.github.noncontextual.playerecho.unit.MaceKit.isEnemy(foeBot, member),
                            who + " and the enemy army fight");
                }
                ctx.assertTrue(io.github.noncontextual.playerecho.unit.MaceKit.isEnemy(ownBot, foeBot), "control: the commander's soldier fights the enemy army");
                Dismissal.disband(server, army, true);
                ctx.assertTrue(OrderFixtures.parent(sub) == null && sub.root() == sub && !sub.sameHolder(army), "the commander's disbanding leaves an independent army");
            } finally {
                Dismissal.disband(server, sub, true);
                Dismissal.disband(server, army, true);
                Dismissal.disband(server, enemy, true);
                io.github.noncontextual.playerecho.army.GtArmies.forget(sub.faction);
                io.github.noncontextual.playerecho.army.GtArmies.forget(enemy.faction);
                io.github.noncontextual.playerecho.unit.UnitCap.set(originalCap);
            }
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_faction_template_horn", structure = "fakesoldiers-gametest:arena", maxTicks = 850)
    public void devLettuceKBlowsTheHornToSendItsOwnReserve(GameTestHelper ctx) {
        var server = ctx.getLevel().getServer();
        String foeName = "gt_ftpl_horn_foe";
        // 号角只放可配的预备：夹具去掉杂兵行（200 / 在场 50），只留法警行；上线待命的人数按 ontology §9.4 公式
        var builtin = FactionTemplateLoader.builtin("lettucek");
        var law = builtin.withSquad(0, builtin.squads().getFirst().withPositions(builtin.squads().getFirst().positions().stream()
                .filter(row -> !"preset:troop:law_grunt.lettuce".equals(row.value().bot())).toList()));
        var reserve = new java.util.HashMap<String, String>();
        boolean[] foeReady = {false};
        int[] strength0 = {-1};
        // ontology §9.4：待命目标 = min(剩余 − 在场, ⌈1.5 × 维持在场⌉ − 在场)；法警行总数 30、在场 14 → 7
        var lawman = law.squads().getFirst().positions().stream().filter(row -> "m1".equals(row.id())).findFirst().orElseThrow();
        int standby = Math.max(0, Math.min(lawman.count() - lawman.field(), (int) Math.ceil(1.5 * lawman.field()) - lawman.field()));
        LeaderPanelGameTests.run(ctx, "gt_ftpl_horn", (holder, tick) -> {
            var army = LeaderArmy.of(io.github.noncontextual.playerecho.kits.FactionDefs.personalArmy(holder.getUUID()));
            if (tick == 0) {
                holder.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                holder.getInventory().clearContent();
                op(holder, true);
                ctx.assertTrue(io.github.noncontextual.playerecho.army.Tokens.claimDev(holder), "claim the personal army");
                String refusal = SummonRequests.submitDevTemplate(holder, army, law).problem();
                ctx.assertTrue(refusal == null, "submit the LAW template to the personal army: " + refusal);
                return false;
            }
            var boss = server.getPlayerList().getPlayerByName("LettuceK");
            var leader = boss == null ? null : NullArmy.unitOf(boss);
            if (leader == null || !leader.hasLeaderSkills()) return false;
            var foe = server.getPlayerList().getPlayerByName(foeName);
            if (foe == null) {
                var arrived = LeaderArmy.subordinate(army, holder.getUUID(), law.id() + "/1");
                var rows = new java.util.TreeMap<String, Integer>();
                NullArmy.summonMembers(arrived, "LettuceK").forEach((name, member) -> rows.merge(member.placement().address().row()
                        + (member.staged() ? " staged" : " field") + (member.placement().reserve() ? " reserve" : ""), 1, Integer::sum));
                ctx.assertTrue(StagedBots.stagedCount(arrived) == standby, "the LAW standby target stayed back on arrival: expected " + standby + " staged " + StagedBots.stagedCount(arrived) + " rows " + rows);
                var sub = LeaderArmy.subordinate(army, holder.getUUID(), law.id() + "/1");
                NullArmy.summonMembers(sub, "LettuceK").forEach((name, member) -> {
                    if (!member.staged()) return;
                    ctx.assertTrue(member.placement().reserve() && "m1".equals(io.github.noncontextual.playerecho.unit.Position.baseId(member.placement().address().row())),
                            "the horn draws only from the configured reserve");
                    reserve.put(name, member.life());
                });
                ctx.assertTrue(reserve.size() == standby, "every standby life was recorded: " + reserve.size());
                strength0[0] = NullArmy.strength(sub);
                var spot = ctx.relativeVec(boss.position().add(30, 0, 0));
                CritFixGameTests.spawn(ctx, foeName, spot, 0);
                return false;
            }
            if (!foeReady[0]) {
                foe.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
                foe.setInvulnerable(true);
                io.github.noncontextual.playerecho.army.Hostility.set(army, io.github.noncontextual.playerecho.army.Hostility.Kind.PLAYER,
                        foe.getStringUUID(), io.github.noncontextual.playerecho.army.Hostility.Level.ENEMY, foeName);
                foeReady[0] = true;
            }
            foe.teleportTo(boss.getX() + 30, boss.getY(), boss.getZ());
            var troops = LeaderArmy.subordinate(army, holder.getUUID(), law.id() + "/1");
            int held = StagedBots.stagedCount(troops);
            if (held == standby) return false;
            var current = NullArmy.summonMembers(troops, "LettuceK");
            ctx.assertTrue(reserve.entrySet().stream().allMatch(e -> current.containsKey(e.getKey())
                    && e.getValue().equals(current.get(e.getKey()).life()))
                    && reserve.keySet().stream().filter(n -> !current.get(n).staged()).count() == standby - held,
                    "the horn deployed standby lives, not new ones");
            ctx.assertTrue(held < standby && NullArmy.strength(troops) == strength0[0], "the horn deployed standby Bots without spawning more: held " + held
                    + " of " + standby + ", strength " + NullArmy.strength(troops) + " was " + strength0[0]);
            ctx.assertTrue(holder.getUUID().equals(army.leader) && troops.root() == army && boss.getUUID().equals(troops.holder()),
                    "LettuceK leads its subordinate army under the holder");
            disbandDev(server, army, troops);
            CritFixGameTests.kill(ctx, foeName);
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_name_4", structure = "fakesoldiers-gametest:arena", maxTicks = 60)
    public void ac_name_4_help_output(GameTestHelper ctx) {
        Run r = run(ctx, "playerecho help");
        var root = ctx.getLevel().getServer().getCommands().getDispatcher().getRoot().getChild("playerecho");
        Set<String> clickable = new HashSet<>();
        String group = null;
        for (Component t : r.out().lines) {
            String s = t.getString();
            if (s.startsWith("[") && s.endsWith("]")) group = s.substring(1, s.length() - 1);
            else if (group != null && t.getStyle().getClickEvent() instanceof ClickEvent.SuggestCommand sc) {
                ctx.assertTrue(sc.command().startsWith("/playerecho "), "AC-NAME-4: click fills " + sc.command());
                clickable.add(group);
            }
        }
        // 旧写法（CMDV2-1213 §2）不进帮助
        for (var c : root.getChildren())
            ctx.assertTrue(Set.of("leader", "l", "set", "orbital").contains(c.getName()) || clickable.contains(c.getName()), "AC-NAME-4: help has no clickable line for group " + c.getName() + " (" + clickable + ")");
        for (String cmd : List.of("bot <名字> spawn", "dev spawn <原型>"))
            ctx.assertTrue(r.out().strings().stream().anyMatch(line -> line.contains("/playerecho " + cmd + " ") && line.contains("tier <")),
                    "AC-NAME-4: missing player tier range for " + cmd);
        // CMDP0-1213：help <组> 只列这一组
        Run one = run(ctx, "playerecho help army");
        List<String> heads = one.out().strings().stream().filter(x -> x.startsWith("[") && x.endsWith("]")).toList();
        ctx.assertTrue(heads.equals(List.of("[army]")) && one.out().lines.size() < r.out().lines.size(), "AC-NAME-4: help army shows only [army]: " + heads);
        ctx.assertTrue(run(ctx, "playerecho help nosuchgroup").result() == 0, "AC-NAME-4: an unknown group is refused");
        SoldierGameTests.log("AC-NAME-4 pass: help lists %d groups, %d lines", clickable.size(), r.out().lines.size());
        ctx.succeed();
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_name_6", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void ac_name_6_unitcap(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 806);
        SoldierGameTests.arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        int oldCap = UnitCap.get();
        int before = NullArmy.count();
        int cap = before + 2;
        try {
            Run set = run(ctx, "playerecho config unitcap " + cap);
            ctx.assertTrue(set.result() == 1 && UnitCap.get() == cap, "AC-NAME-6: unitcap set to " + UnitCap.get());
            ctx.assertTrue(Integer.valueOf(cap).equals(savedCap(server)), "AC-NAME-6: playerecho.json unitCap = " + savedCap(server));
            for (String bad : List.of("playerecho config unitcap 0", "playerecho config unitcap " + (UnitCap.MAX + 1))) {
                var parse = server.getCommands().getDispatcher().parse(bad, server.createCommandSourceStack());
                ctx.assertTrue(Commands.getParseException(parse) != null, "AC-NAME-6: /" + bad + " was accepted");
            }
            ctx.assertTrue(UnitCap.get() == cap, "AC-NAME-6: rejected values changed the cap to " + UnitCap.get());
            Run q = run(ctx, "playerecho config unitcap");
            ctx.assertTrue(q.out().strings().toString().contains("unitcap = " + cap), "AC-NAME-6: status " + q.out().strings());
            CommandSourceStack at = server.createCommandSourceStack().withLevel(ctx.getLevel()).withPosition(ctx.absoluteVec(new Vec3(12.5, 1, 12.5)));
            Run spawn = run(at, "playerecho unit spawn soldier 5");
            ctx.assertTrue(spawn.result() == 2 && NullArmy.count() == cap, "AC-NAME-6: spawned " + spawn.result() + " with cap " + cap
                    + " (before " + before + ", now " + NullArmy.count() + ")");
            SoldierGameTests.log("AC-NAME-6 pass: cap %d saved, 0 / MAX+1 rejected, spawn 5 -> %d", cap, spawn.result());
        } finally {
            run(ctx, "playerecho config unitcap " + oldCap);
        }
        ctx.assertTrue(UnitCap.get() == oldCap, "AC-NAME-6: cap not restored");
        int[] wait = {0};
        ctx.failIfEver(() -> {
            // 等兵上线后由 finish 解散（还在上线的兵 kill 不到）
            if (++wait[0] < 60) return;
            SoldierGameTests.finish(ctx);
        });
    }

    /** AC-NAME-12：指挥官名只用 A–Z，`army spawn commander 27` 生成 26 名、拒绝 1 名并说明（TODO 23） */
    @GameTest(environment = "fakesoldiers-gametest:ac_name_12", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void ac_name_12_commander_letters(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 812);
        SoldierGameTests.arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        int free = BotSpawning.freeCommanderLetters(server);
        int oldCap = UnitCap.get();
        Run[] made = new Run[1];
        try {
            run(ctx, "playerecho config unitcap " + Math.min(UnitCap.MAX, NullArmy.count() + 27));
            made[0] = run(at(server, ctx), "playerecho unit spawn commander 27");
        } finally {
            run(ctx, "playerecho config unitcap " + oldCap);
        }
        Run spawn = made[0];
        List<String> out = spawn.out().strings();
        ctx.assertTrue(free == CommanderLetters.MAX, "AC-NAME-12: " + (CommanderLetters.MAX - free) + " letters already taken before the test");
        ctx.assertTrue(spawn.result() == free, "AC-NAME-12: spawned " + spawn.result() + " with " + free + " free letters; " + out);
        ctx.assertTrue(BotSpawning.commandersFull(server), "AC-NAME-12: letters not full after spawning " + spawn.result());
        String refused = "拒绝 " + (27 - free) + " 名：" + CommanderLetters.FULL;
        ctx.assertTrue(out.stream().anyMatch(s -> s.contains(refused)), "AC-NAME-12: no refusal summary '" + refused + "' in " + out);
        ctx.assertTrue(out.stream().anyMatch(s -> s.equals("[PlayerEcho] " + CommanderLetters.FULL)), "AC-NAME-12: no refusal error in " + out);
        ctx.failIfEver(() -> {
            Set<String> online = new HashSet<>();
            for (ServerPlayer p : server.getPlayerList().getPlayers())
                if (p.getName().getString().matches("____[A-Z]____")) online.add(p.getName().getString());
            if (online.size() < CommanderLetters.MAX) {
                if (ctx.getTick() > 600) throw SoldierGameTests.error(ctx, "AC-NAME-12: only " + online.size() + " letter commanders online: " + online);
                return;
            }
            ctx.assertTrue(online.size() == CommanderLetters.MAX && BotSpawning.commandersFull(server), "AC-NAME-12: online " + online);
            if (NullArmy.count() < UnitCap.get()) {
                Run again = run(at(server, ctx), "playerecho unit spawn commander");
                ctx.assertTrue(again.result() == 0 && again.out().strings().stream().anyMatch(s -> s.contains(CommanderLetters.FULL)),
                        "AC-NAME-12: spawn after joining " + again.result() + " " + again.out().strings());
            }
            SoldierGameTests.log("AC-NAME-12 pass: spawn 27 -> %d, refused %d, %d letter commanders online, single spawn refused", spawn.result(), 27 - free, online.size());
            SoldierGameTests.finish(ctx);
        });
    }

    private static CommandSourceStack at(MinecraftServer server, GameTestHelper ctx) {
        return server.createCommandSourceStack().withLevel(ctx.getLevel()).withPosition(ctx.absoluteVec(new Vec3(12.5, 1, 12.5)));
    }

    private static Integer savedCap(MinecraftServer server) {
        try {
            var f = server.getWorldPath(LevelResource.ROOT).resolve(WorldState.FILE);
            var o = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(f)).getAsJsonObject();
            return o.has(UnitCap.KEY) ? o.get(UnitCap.KEY).getAsInt() : null;
        } catch (java.io.IOException | RuntimeException e) {
            return null;
        }
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_name_8", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void ac_name_8_why(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 808);
        SoldierGameTests.arena(ctx, 6);
        Husk target = SoldierGameTests.dummy(ctx, new Vec3(13.5, 1, 12.5));
        SoldierGameTests.spawn(ctx, new Vec3(10.5, 1, 12.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null) return;
            if (target.getHealth() >= target.getMaxHealth()) {
                if (ctx.getTick() > 400) throw SoldierGameTests.error(ctx, "AC-NAME-8: soldier never hit the dummy");
                return;
            }
            String name = bot[0].getName().getString();
            Run r = run(ctx, "playerecho unit " + name + " why");
            List<String> s = r.out().strings();
            String[] heads = {"宿主", "赢家", "授予", "目标", "原因"};
            // 前 5 行固定（宿主 / 赢家 / 授予 / 目标 / 原因），之后可以有诊断附加行（锤兵跟随、后果检查 InputGuard，11-01 起）
            ctx.assertTrue(r.result() == 1 && s.size() >= 5, "AC-NAME-8: why returned " + r.result() + ", " + s.size() + " lines " + s);
            for (int i = 0; i < heads.length; i++) ctx.assertTrue(s.get(i).startsWith(heads[i]), "AC-NAME-8: line " + i + " = " + s.get(i));
            ctx.assertTrue(s.get(3).contains(target.getName().getString()), "AC-NAME-8: target line " + s.get(3));
            ctx.assertTrue(s.get(1).contains("@") && !s.get(1).endsWith("无"), "AC-NAME-8: winner line " + s.get(1));
            Run all = run(ctx, "playerecho unit all why");
            ctx.assertTrue(all.result() == 0, "AC-NAME-8: unit all why returned " + all.result());
            SoldierGameTests.log("AC-NAME-8 pass: %s", String.join(" | ", s));
            SoldierGameTests.finish(ctx);
        });
    }
}
