package io.github.noncontextual.playerecho;

import net.minecraft.core.UUIDUtil;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.army.GtBot;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIssue;
import io.github.noncontextual.playerecho.kits.KitDrafts;
import io.github.noncontextual.playerecho.ui.KitEraPage;
import io.github.noncontextual.playerecho.ui.PanelClick;
import io.github.noncontextual.playerecho.ui.SpecialItemsPanel;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.Placement;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.world.WorldState;

import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.Items;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * GameTest 公共夹具（AG1128 R10，U-G5）：作者替身、填方块、点格子、取面板。读说明只走 LoreAsserts。
 * 测试类里别再写私有的 master / killMaster / fill / click / lore / panel（TestHygieneGuardTest.fixtureCopiesOnlyShrink）。
 */
final class GtFixtures {
    static java.util.List<Villager> enemyRing(GameTestHelper ctx, String team, double[][] at) {
        var board = ctx.getLevel().getServer().getScoreboard();
        var tm = board.getPlayerTeam(team);
        if (tm == null) tm = board.addPlayerTeam(team);
        var out = new java.util.ArrayList<Villager>();
        for (double[] a : at) {
            var v = ctx.spawn(EntityType.VILLAGER, new Vec3(a[0], 1, a[1]));
            v.setNoAi(true);
            v.setSilent(true);
            v.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
            v.setHealth(1024);
            board.addPlayerToTeam(v.getScoreboardName(), tm);
            out.add(v);
        }
        enemyTeam(team, true);
        return out;
    }

    /** 多轮共用同一组陪练，上一轮的击退不能改变下一轮的包围位置。 */
    static void resetRing(GameTestHelper ctx, java.util.List<Villager> ring, double[][] positions) {
        for (int i = 0; i < ring.size(); i++) {
            Vec3 at = ctx.absoluteVec(new Vec3(positions[i][0], 1, positions[i][1]));
            var v = ring.get(i);
            v.snapTo(at.x, at.y, at.z, 0, 0);
            v.setDeltaMovement(Vec3.ZERO);
            v.setHealth(v.getMaxHealth());
        }
    }

    // 空手无甲的目标可能让残血 Bot 继续进攻。用可见装备建立威胁，保留实际的战术选择。
    static java.util.List<Villager> pearlThreats(GameTestHelper ctx, String team, double[][] at) {
        var ring = enemyRing(ctx, team, at);
        for (var v : ring) {
            v.setItemSlot(EquipmentSlot.MAINHAND, Items.NETHERITE_SWORD.getDefaultInstance());
            v.setItemSlot(EquipmentSlot.HEAD, Items.NETHERITE_HELMET.getDefaultInstance());
            v.setItemSlot(EquipmentSlot.CHEST, Items.NETHERITE_CHESTPLATE.getDefaultInstance());
            v.setItemSlot(EquipmentSlot.LEGS, Items.NETHERITE_LEGGINGS.getDefaultInstance());
            v.setItemSlot(EquipmentSlot.FEET, Items.NETHERITE_BOOTS.getDefaultInstance());
        }
        return ring;
    }

    /** 新建一套空自建 Kit（同 Kit 目录 47 空白草稿的首次保存），返回 Kits.list 下标；失败为 -1 */
    static int newKit(MinecraftServer server, UUID owner) {
        int no = KitDrafts.create(server, owner, new KitDrafts.Draft("自建 Kit", Kits.empty(), null, null, null, null));
        var kits = Kits.list(server, owner);
        for (int i = 0; no > 0 && i < kits.size(); i++) if (!kits.get(i).isBuiltin() && kits.get(i).no() == no) return i;
        return -1;
    }

    static void enemyTeam(String team, boolean hostile) {
        for (String id : io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().factionIds()) LeaderArmy.of(id);
        for (var army : LeaderArmy.all())
            io.github.noncontextual.playerecho.army.Hostility.set(army, io.github.noncontextual.playerecho.army.Hostility.Kind.TEAM, team,
                    hostile ? io.github.noncontextual.playerecho.army.Hostility.Level.ENEMY : io.github.noncontextual.playerecho.army.Hostility.Level.NEUTRAL, null);
    }

    /** 按引用选 Bot：同一 XXX 的多条在总览里折成一格，先展开那一格再点这一条 */
    static void chooseBotRef(GameTestHelper ctx, ServerPlayer player, String ref) {
        String family = new io.github.noncontextual.playerecho.army.PresetCatalog.Entry(ref, ref, "troop").family();
        for (int step = 0; step < 60; step++) {
            if (!(player.containerMenu instanceof io.github.noncontextual.playerecho.ui.PanelList<?> list)) break;
            int exact = -1, fold = -1;
            for (int slot = 0; slot < io.github.noncontextual.playerecho.ui.PanelClick.LIST; slot++) {
                String r = io.github.noncontextual.playerecho.ui.PanelFixtures.shownRef(list, slot);
                if (r == null) continue;
                if (r.equals(ref) && exact < 0) exact = slot;
                else if (fold < 0 && io.github.noncontextual.playerecho.ui.PanelFixtures.folded(list, slot) && family.equals(new io.github.noncontextual.playerecho.army.PresetCatalog.Entry(r, r, "troop").family())) fold = slot;
            }
            if (exact >= 0 && !io.github.noncontextual.playerecho.ui.PanelFixtures.folded(list, exact)) {
                click(player, exact);
                return;
            }
            click(player, exact >= 0 ? exact : fold >= 0 ? fold : 50);
        }
        ctx.fail("Missing Bot " + ref);
    }

    static void chooseBot(GameTestHelper ctx, ServerPlayer player, String label) {
        for (int page = 0; page < 30; page++) {
            int slot = menuSlot(player, label);
            if (slot >= 0) {
                boolean fold = player.containerMenu instanceof io.github.noncontextual.playerecho.ui.PanelList<?> list
                        && io.github.noncontextual.playerecho.ui.PanelFixtures.folded(list, slot);
                click(player, slot);
                // 点开的是折叠格：展开后同名的第一条就是它
                if (fold && (slot = menuSlot(player, label)) >= 0) click(player, slot);
                return;
            }
            click(player, 50);
        }
        ctx.fail("Missing Bot " + label);
    }

    // Keep the 41-slot inventory and health comparisons independent of voluntary arrival consumption.
    static void disableArrivalBuffs(BotUnit unit) {
        unit.habits.profile().override("arrival.buffs", 0);
    }

    // Keep movement and weapon trials free of self-buffs, including potions fetched from reserve.
    static void clearBuffSupplies(ServerPlayer player) {
        player.getEnderChestInventory().clearContent();
        var inv = player.getInventory();
        for (int i = 0; i < 36; i++) if (inv.getItem(i).is(net.minecraft.world.item.Items.SPLASH_POTION))
            inv.setItem(i, ItemStack.EMPTY);
    }

    static final Account UNDERSCORE = new Account("underscore", "preset:person:underscore.null");
    static final Account SLICEE = new Account("slicee", "preset:person:slicee.null");

    record Account(String slot, String bot) {
        Position row() {
            return Position.bot(bot, 1).rename(slot);
        }

        String nick() { return Players.bot(null, bot).nick(); }

        String kit() {
            var kit = Players.player(null, bot).kit();
            if (!kit.fixed()) throw new IllegalArgumentException("Expected fixed kit for " + bot);
            return kit.labels().getFirst();
        }

        String profile() { return PresetCatalog.styles().get(Players.bot(null, bot).styleRef().id()).root(); }
    }

    // 只验证跨越或落脚时，别让随机编队点把 Bot 引到验收范围外。
    static void followRadius(ServerPlayer actor, double radius) {
        NullArmy.unitOf(actor).command.homeForTests(new io.github.noncontextual.playerecho.brain.core.CommandLayer.Home(radius, 0.4, 0.6, 60, 0));
    }

    // 跟飞落点由 Goals.ringLanding 在 2–5 格环内选择，着地后别再去圈外站队。
    static void landingFormation(ServerPlayer actor) {
        if (NullArmy.unitOf(actor).command.homePreferred() > 5) followRadius(actor, 5);
    }

    static boolean defaultTroop(BotUnit unit, TroopFixture rank) {
        var origin = unit.origin;
        return TroopFixture.of(unit) == rank && unit.spec.placement().troop() && unit.spec.bot() != null
                && unit.spec.bot().equals(TroopFixture.bot(LeaderArmy.of(origin.faction()).preset(), rank.key));
    }

    // Let the game apply the squad template, owner overrides and era default before resolving the Bot.
    static boolean troop(ServerLevel world, Vec3 at, float yaw, TroopFixture rank, UUID owner, boolean staged) {
        return troop(world, at, yaw, rank, owner, staged, -1);
    }

    static boolean troop(ServerLevel world, Vec3 at, float yaw, TroopFixture rank, UUID owner, boolean staged, int squad) {
        return troop(world, at, yaw, rank, owner, staged, squad, LeaderArmy.forOwner(owner));
    }

    static boolean troop(ServerLevel world, Vec3 at, float yaw, TroopFixture rank, UUID owner, boolean staged, int squad, LeaderArmy army) {
        return BotSpawning.spawn(world.getServer().createCommandSourceStack().withSuppressedOutput(), world, at, yaw,
                rank.bot, owner, null, staged, squad, army);
    }

    static boolean spawn(ServerLevel world, Vec3 at, float yaw, Account account, UUID owner, boolean staged, int squad) {
        return BotSpawning.spawnNamed(world.getServer().createCommandSourceStack().withSuppressedOutput(), world, at, yaw, account.row(), owner, staged, squad, LeaderArmy.forOwner(owner));
    }

    static boolean duelist(ServerLevel world, Vec3 at, float yaw, int tier) {
        var row = Position.bot(TroopFixture.SOLDIER.bot, 1);
        var bot = row.bot();
        return GtBot.select(null, bot, null, null, null, null, tier).member(world, at, yaw, row, true);
    }

    static boolean fighter(ServerLevel world, Vec3 at, String name, UUID owner, boolean staged) {
        var bot = GtBot.select(owner, SLICEE.bot(), name, null, null, null, 0);
        return bot.solo(world, at, 0, staged, UUIDUtil::createOfflinePlayerUUID);
    }

    // A scenario polls its own request, even when other tests are joining in the same tick.
    static final class Held {
        private String name;

        BotUnit poll(GameTestHelper ctx, UUID owner, Vec3 rel) {
            if (name == null) {
                ctx.assertTrue(troop(ctx.getLevel(), ctx.absoluteVec(rel), 0, TroopFixture.SOLDIER,
                        owner, true, Squad.POOL_SOLDIER, LeaderArmy.nul()), "queue held soldier");
                name = BotSpawning.lastSpawned;
            }
            return NullArmy.units().get(name);
        }
    }

    // Reload compares the two committed draws synchronously, without joining either body.
    static final class BirthHabits {
        final HabitDraw.Result habits;

        BirthHabits(BotSpawning.Birth birth) {
            habits = birth.habits();
        }
    }

    static BirthHabits soldier(UUID id, UUID owner) {
        var server = WorldState.server();
        var army = LeaderArmy.nul();
        var row = Position.bot(TroopFixture.SOLDIER.bot, 1);
        var born = BotSpawning.resolvePosition(server, army, owner, row,
                new Placement.Address(null, null, 0, row.id(), 0), false, false, false);
        if (born == null) throw new IllegalStateException("Cannot resolve soldier for reload");
        var birth = BotSpawning.freeze(server, id, born);
        if (birth == null) throw new IllegalStateException("Cannot freeze soldier for reload");
        return new BirthHabits(birth);
    }

    static String claim(ServerPlayer player, String faction, String era, String kit) {
        var army = LeaderArmy.of(faction);
        ItemStack token = ItemStack.EMPTY;
        if (!Tokens.carries(player, faction)) {
            var result = Tokens.claim(player, army, true, false);
            if (!result.done()) return result.line();
            token = result.token();
        }
        // era：领袖 id，或 rc.4 的时期 id（spoke / jamato……，换成那位领袖）
        if (era != null) army.changePreset(player.level().getServer(), TroopFixture.era(faction, era).id());
        var equipment = Kits.spawnKit(player.level().getServer(), kit, player.getUUID());
        var items = new java.util.ArrayList<>(equipment.items());
        items.replaceAll(s -> Tokens.isToken(s) ? ItemStack.EMPTY : s);
        KitIssue.apply(player, items, equipment.ender(), token, faction);
        return null;
    }
    private GtFixtures() {}

    static ServerPlayer master(GameTestHelper ctx, String name, Vec3 rel) {
        return master(ctx, name, rel, 0);
    }

    static ServerPlayer master(GameTestHelper ctx, String name, Vec3 rel, float yaw) {
        return GtBots.spawn(ctx.getLevel().getServer(), name, ctx.absoluteVec(rel), yaw, 0, ctx.getLevel().dimension().identifier());
    }

    static void killMaster(GameTestHelper ctx, String name) {
        MinecraftServer server = ctx.getLevel().getServer();
        if (server.getPlayerList().getPlayerByName(name) != null) GtBots.kill(server, name);
    }

    /** 相对坐标的长方体，经 ctx.setBlock：触发邻居更新 */
    static void fillUpdate(GameTestHelper ctx, int x0, int y0, int z0, int x1, int y1, int z1, BlockState s) {
        for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) ctx.setBlock(new BlockPos(x, y, z), s);
    }

    static void fillUpdate(GameTestHelper ctx, int x0, int y0, int z0, int x1, int y1, int z1, Block b) {
        fillUpdate(ctx, x0, y0, z0, x1, y1, z1, b.defaultBlockState());
    }

    /** 相对坐标的长方体，level.setBlock(UPDATE_CLIENTS)：不通知邻居（水不流、沙不落、相邻方块不改形状） */
    static void fillQuiet(GameTestHelper ctx, int x0, int y0, int z0, int x1, int y1, int z1, BlockState s) {
        for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++)
            ctx.getLevel().setBlock(ctx.absolutePos(new BlockPos(x, y, z)), s, Block.UPDATE_CLIENTS);
    }

    static void fillQuiet(GameTestHelper ctx, int x0, int y0, int z0, int x1, int y1, int z1, Block b) {
        fillQuiet(ctx, x0, y0, z0, x1, y1, z1, b.defaultBlockState());
    }

    /** 玩家当前打开的界面里左键点一格 */
    static void click(ServerPlayer p, int slot) {
        click(p.containerMenu, p, slot, 0);
    }

    static void click(ServerPlayer p, int slot, int button) {
        click(p.containerMenu, p, slot, button);
    }

    static void click(AbstractContainerMenu menu, ServerPlayer p, int slot) {
        click(menu, p, slot, 0);
    }

    static void click(AbstractContainerMenu menu, ServerPlayer p, int slot, int button) {
        menu.clicked(slot, button, ClickType.PICKUP, p);
    }

    /** 不断言的版本（没开 StrikePanel 就 ClassCastException） */
    static StrikePanel panel(ServerPlayer p) {
        return (StrikePanel) p.containerMenu;
    }

    static StrikePanel panel(GameTestHelper ctx, ServerPlayer p) {
        return panel(ctx, p, "expected a StrikePanel");
    }

    static StrikePanel panel(GameTestHelper ctx, ServerPlayer p, String what) {
        ctx.assertTrue(p.containerMenu instanceof StrikePanel, what + ": got " + p.containerMenu.getClass().getSimpleName());
        return (StrikePanel) p.containerMenu;
    }

    /** 按控件点（格位从 StrikePanel.slot 查，不写死）；点完界面可能已关，不再断言 */
    static void press(GameTestHelper ctx, ServerPlayer p, StrikePanel.Control c, int button) {
        StrikePanel h = panel(ctx, p, "before " + c);
        int slot = PanelFixtures.slot(h.view(), c);
        ctx.assertTrue(slot >= 0, "control " + c + " is on " + h.view());
        h.clicked(slot, button, ClickType.PICKUP, p);
    }

    /** 按控件点，返回点完后仍开着的面板 */
    static StrikePanel click(GameTestHelper ctx, ServerPlayer p, StrikePanel.Control c, int button) {
        press(ctx, p, c, button);
        return panel(ctx, p, "after " + c);
    }

    static StrikePanel click(GameTestHelper ctx, ServerPlayer p, int slot, int button, boolean sneak) {
        panel(ctx, p).clicked(slot, button, sneak ? ClickType.QUICK_MOVE : ClickType.PICKUP, p);
        return panel(ctx, p);
    }

    /** 当前界面里标题（去掉「✔ 」）等于 title 的那格；没有 = EMPTY */
    static ItemStack menuItem(ServerPlayer p, String title) {
        int slot = menuSlot(p, title);
        return slot < 0 ? ItemStack.EMPTY : p.containerMenu.getSlot(slot).getItem();
    }

    /** 选择箱第 i 个选项的格号；别的界面原样返回 i */
    static int choice(ServerPlayer p, int i) {
        return p.containerMenu instanceof io.github.noncontextual.playerecho.ui.LeaderChoices c ? c.slot(i) : i;
    }

    static int menuSlot(ServerPlayer p, String title) {
        for (int slot = 0; slot < p.containerMenu.slots.size(); slot++) {
            ItemStack st = p.containerMenu.getSlot(slot).getItem();
            if (!st.isEmpty() && st.getHoverName().getString().replace("✔ ", "").equals(title)) return slot;
        }
        return -1;
    }

    static int eraSlot(GameTestHelper ctx, KitEraPage page, String key) {
        for (int slot = 0; slot < PanelClick.LIST; slot++) {
            if (key.equals(PanelFixtures.kitAt(page, slot))) return slot;
        }
        throw ctx.assertionException(Component.literal("kit era missing from page " + page.page() + ": " + key));
    }

    static int specialItemSlot(GameTestHelper ctx, ServerPlayer player, Predicate<ItemStack> matches) {
        for (int slot = 0; slot < io.github.noncontextual.playerecho.ui.PanelClick.LIST; slot++) {
            ItemStack item = player.containerMenu.getSlot(slot).getItem();
            if (!item.isEmpty() && matches.test(item)) return slot;
        }
        throw ctx.assertionException(Component.literal("special item missing from the first page"));
    }

    static String template(String name, io.github.noncontextual.playerecho.unit.Position... rows) {
        return "squad template set " + name + " " + io.github.noncontextual.playerecho.unit.Position.json(java.util.List.of(rows));
    }
}
