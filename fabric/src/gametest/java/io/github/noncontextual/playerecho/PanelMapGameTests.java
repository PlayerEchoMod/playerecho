package io.github.noncontextual.playerecho;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.bot.BotConnection;
import io.github.noncontextual.playerecho.bot.BotListener;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitDrafts;
import io.github.noncontextual.playerecho.ui.EntryPanel;
import io.github.noncontextual.playerecho.ui.KitEditor;
import io.github.noncontextual.playerecho.ui.MobOrbitalPanel;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.ui.StrikeDeploymentPage;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.gamerules.GameRules;

/**
 * 把所有箱子面板点一遍，每个新标题记下一页的格子（-Dplayerecho.panelMap=输出文件；没写就跳过）。
 * 输出给 tools/panel_map 生成一张面板地图
 */
public final class PanelMapGameTests {
    private record Click(int slot, int button, ClickType action) {}
    private record Page(String title, String root, List<Click> path, List<String> trail) {}

    private static final Click[] CLICKS = {new Click(0, 0, ClickType.PICKUP), new Click(0, 1, ClickType.PICKUP), new Click(0, 0, ClickType.QUICK_MOVE), new Click(0, 1, ClickType.QUICK_MOVE)};

    /** 铁砧命名这一步 */
    private static final Click NAME = new Click(-1, 0, ClickType.PICKUP);

    private static void name(ServerPlayer p) {
        ((AnvilMenu) p.containerMenu).setItemName("示例");
        p.containerMenu.clicked(AnvilMenu.RESULT_SLOT, 0, ClickType.PICKUP, p);
    }

    /** 记下最近一次打开的界面标题 */
    private static final class Screen extends BotListener {
        String title;

        /** 同名的两页按类分开 */
        String key() {
            return title == null || player.containerMenu == player.inventoryMenu ? null : title.replaceAll("[0-9]+", "#") + "|" + player.containerMenu.getClass().getSimpleName();
        }

        Screen(ServerPlayer p) {
            super(p.level().getServer(), new BotConnection(), p, net.minecraft.server.network.CommonListenerCookie.createInitial(p.getGameProfile(), false));
        }

        @Override public void send(Packet<?> packet) {
            if (packet instanceof ClientboundOpenScreenPacket open) title = open.getTitle().getString();
        }
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_panel_map", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void everyPanelIsWrittenOut(GameTestHelper ctx) {
        String out = System.getProperty("playerecho.panelMap");
        if (out == null) {
            ctx.succeed();
            return;
        }
        LeaderPanelGameTests.run(ctx, "gt_panel_map", (player, tick) -> {
            if (tick < 3) return false;
            CommandGameTests.op(player, true);
            try {
                crawl(ctx, player, Path.of(out));
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            } finally {
                CommandGameTests.op(player, false);
            }
            return true;
        });
    }

    private static void crawl(GameTestHelper ctx, ServerPlayer p, Path out) throws java.io.IOException {
        Screen screen = new Screen(p);
        p.connection = screen;
        var server = p.level().getServer();
        var sample = Kits.list(server, p.getUUID()).stream().map(Kits.Kit::items).filter(l -> l != null && l.stream().filter(s -> !s.isEmpty()).count() > 25).findFirst().orElseThrow();
        KitDrafts.create(server, p.getUUID(), new KitDrafts.Draft("示例 Kit", sample, null, null, null, null));
        int kit = 0;
        var kits = Kits.list(server, p.getUUID());
        for (int i = 0; i < kits.size(); i++) if (!kits.get(i).isBuiltin()) kit = i;
        int own = kit;
        Map<String, Runnable> roots = new LinkedHashMap<>();
        roots.put("/pecho", () -> EntryPanel.open(p));
        roots.put("信物右键", () -> StrikePanel.open(p));
        roots.put("/pecho dev", () -> StrikePanel.openDev(p));
        roots.put("Kit 列表 → 自建 Kit", () -> KitEditor.open(p, own));
        roots.put("生物轨道炮", () -> MobOrbitalPanel.openMain(p));
        roots.put("生物轨道炮 → 物种", () -> MobOrbitalPanel.openSpecies(p, 0));
        roots.put("生物轨道炮 → 药水", () -> MobOrbitalPanel.openPotions(p, 0));
        roots.put("出兵 → 解除隐身", () -> StrikeDeploymentPage.openStealthCancel(p));
        roots.put("出兵 → 回收装备", () -> StrikeDeploymentPage.openRecovery(p));
        roots.put("编队 → 换队", () -> SquadPanel.openAssign(p));
        Map<String, JsonObject> pages = new LinkedHashMap<>();
        List<String> other = new ArrayList<>();
        ArrayDeque<Page> queue = new ArrayDeque<>();
        for (var r : roots.entrySet()) {
            leader(p);
            r.getValue().run();
            add(ctx, p, screen, new Page(screen.key(), r.getKey(), List.of(), List.of()), pages, queue);
        }
        long end = System.nanoTime() + 240_000_000_000L;
        int clicks = 0, errors = 0;
        while (!queue.isEmpty() && System.nanoTime() < end) {
            Page at = queue.removeFirst();
            if (!reach(p, screen, roots, at)) {
                SoldierGameTests.log("[panelmap] cannot reach %s by %s", at.title, at.trail);
                continue;
            }
            int cells = ((ChestMenu) p.containerMenu).getRowCount() * 9;
            int filled = 0;
            for (int slot = 0; slot < cells; slot++) if (!blank(p.containerMenu.getSlot(slot).getItem())) filled++;
            boolean list = filled > 36 && !(p.containerMenu instanceof KitEditor);
            for (int slot = 0; slot < cells; slot++) {
                if (list && slot >= 12 && slot < 45) continue;
                for (Click c : CLICKS) {
                    if (!at.title.equals(screen.key()) || !(p.containerMenu instanceof ChestMenu) || !p.containerMenu.getCarried().isEmpty()) {
                        if (!reach(p, screen, roots, at)) break;
                    }
                    ItemStack shown = p.containerMenu.getSlot(slot).getItem();
                    if (blank(shown)) break;
                    String name = shown.getHoverName().getString();
                    clicks++;
                    try {
                        p.containerMenu.clicked(slot, c.button, c.action, p);
                    } catch (RuntimeException e) {
                        errors++;
                        SoldierGameTests.log("[panelmap] %s %d %s: %s", at.title, slot, name, e);
                        p.closeContainer();
                        screen.title = null;
                        continue;
                    }
                    if (p.containerMenu == p.inventoryMenu) {
                        screen.title = null;
                        continue;
                    }
                    String title = screen.key();
                    boolean named = false;
                    if (title == null || title.equals(at.title) || pages.containsKey(title)) {
                        if (p.containerMenu instanceof KitEditor) screen.title = null;
                        continue;
                    }
                    if (!(p.containerMenu instanceof ChestMenu)) {
                        if (!other.contains(screen.title)) other.add(screen.title);
                        if (!(p.containerMenu instanceof AnvilMenu)) {
                            screen.title = null;
                            continue;
                        }
                        name(p);
                        if (!(p.containerMenu instanceof ChestMenu) || screen.title == null || pages.containsKey(screen.key())) continue;
                        title = screen.key();
                        named = true;
                    }
                    var path = new ArrayList<>(at.path);
                    path.add(new Click(slot, c.button, c.action));
                    if (named) path.add(NAME);
                    var trail = new ArrayList<>(at.trail);
                    trail.add((c.action == ClickType.QUICK_MOVE ? "Shift+" : "") + (c.button == 0 ? "左键「" : "右键「") + name + "」");
                    add(ctx, p, screen, new Page(title, at.root, path, trail), pages, queue);
                }
            }
        }
        JsonObject root = new JsonObject();
        JsonArray rows = new JsonArray();
        pages.values().forEach(rows::add);
        root.add("pages", rows);
        JsonArray rest = new JsonArray();
        other.forEach(rest::add);
        root.add("other", rest);
        Files.writeString(out, new com.google.gson.GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create().toJson(root), StandardCharsets.UTF_8);
        SoldierGameTests.log("[panelmap] %d pages, %d other, %d clicks, %d errors, %d left", pages.size(), other.size(), clicks, errors, queue.size());
        p.closeContainer();
    }

    private static boolean blank(ItemStack s) {
        return s.isEmpty() || s.is(Items.BLACK_STAINED_GLASS_PANE);
    }

    /** 点过的格可能交掉信物、解散军队：每次回到入口前补上 */
    private static void leader(ServerPlayer p) {
        if (p.containerMenu != p.inventoryMenu) p.closeContainer();
        p.containerMenu.setCarried(ItemStack.EMPTY);
        p.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.FISHING_ROD));
        p.getInventory().setItem(20, new ItemStack(Items.FISHING_ROD));
        if (ArmyFixtures.isValid(p.getMainHandItem())) return;
        p.getInventory().clearContent();
        var claim = Tokens.claim(p, LeaderArmy.nul(), true, false);
        if (claim.done()) p.setItemInHand(InteractionHand.MAIN_HAND, claim.token());

    }

    private static boolean reach(ServerPlayer p, Screen screen, Map<String, Runnable> roots, Page at) {
        try {
            leader(p);
            roots.get(at.root).run();
            for (Click c : at.path) {
                if (c == NAME) name(p);
                else p.containerMenu.clicked(c.slot, c.button, c.action, p);
            }
            return p.containerMenu instanceof ChestMenu && at.title.equals(screen.key());
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static void add(GameTestHelper ctx, ServerPlayer p, Screen screen, Page page, Map<String, JsonObject> pages, ArrayDeque<Page> queue) {
        if (page.title == null || pages.containsKey(page.title) || !(p.containerMenu instanceof ChestMenu menu)) return;
        JsonObject o = new JsonObject();
        o.addProperty("title", screen.title);
        o.addProperty("root", page.root);
        o.addProperty("class", menu.getClass().getSimpleName());
        o.addProperty("rows", menu.getRowCount());
        JsonArray trail = new JsonArray();
        page.trail.forEach(trail::add);
        o.add("trail", trail);
        JsonArray cells = new JsonArray();
        var ops = ctx.getLevel().registryAccess().createSerializationContext(NbtOps.INSTANCE);
        for (int i = 0; i < menu.getRowCount() * 9; i++) {
            ItemStack s = menu.getSlot(i).getItem();
            if (blank(s)) continue;
            ItemStack copy = s.copy();
            var tag = new net.minecraft.nbt.CompoundTag();
            tag.putString("pe_page", page.title);
            tag.putInt("pe_slot", i);
            copy.set(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(tag));
            JsonObject cell = new JsonObject();
            cell.addProperty("slot", i);
            cell.addProperty("name", s.getHoverName().getString());
            cell.addProperty("item", ItemStack.CODEC.encodeStart(ops, copy).getOrThrow().toString());
            cells.add(cell);
        }
        o.add("cells", cells);
        pages.put(page.title, o);
        queue.add(page);
    }

    private static final int FAR = 20_000;

    /** -Dplayerecho.panelLayout=分组文件：每组一排，每页一个箱子 + 牌子，摆在远离测试场的新区块里并存盘 */
    @GameTest(environment = "fakesoldiers-gametest:ac_panel_map", structure = "fakesoldiers-gametest:arena", maxTicks = 4000)
    public void panelsBecomeChests(GameTestHelper ctx) throws java.io.IOException {
        String file = System.getProperty("playerecho.panelLayout");
        if (file == null) {
            ctx.succeed();
            return;
        }
        var level = ctx.getLevel();
        var server = level.getServer();
        int floor = level.getMinY() + 4;
        var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        JsonArray groups = com.google.gson.JsonParser.parseString(Files.readString(Path.of(file), StandardCharsets.UTF_8)).getAsJsonArray();
        int z = FAR, chests = 0, items = 0, widest = 0;
        for (var g : groups) widest = Math.max(widest, g.getAsJsonObject().getAsJsonArray("pages").size());
        for (int x = FAR - 8; x < FAR + widest * 4 + 8; x++)
            for (int at = FAR - 10; at < FAR + groups.size() * 7 + 6; at++) {
                level.setBlock(new BlockPos(x, floor - 1, at), Blocks.SMOOTH_STONE.defaultBlockState(), 2);
                for (int y = floor; y < floor + 5; y++) level.setBlock(new BlockPos(x, y, at), Blocks.AIR.defaultBlockState(), 2);
            }
        for (var g : groups) {
            JsonObject group = g.getAsJsonObject();
            for (int y = 0; y < 2; y++) for (int dx = -5; dx < -2; dx++) level.setBlock(new BlockPos(FAR + dx, floor + y, z - 1), Blocks.POLISHED_DEEPSLATE.defaultBlockState(), 2);
            sign(level, new BlockPos(FAR - 4, floor + 1, z), group.get("name").getAsString(), true);
            int x = FAR;
            for (var pg : group.getAsJsonArray("pages")) {
                JsonObject page = pg.getAsJsonObject();
                int rows = page.get("rows").getAsInt();
                boolean big = rows > 3;
                String title = page.get("title").getAsString();
                for (int y = 0; y < 2; y++) for (int dx = 0; dx < 2; dx++) level.setBlock(new BlockPos(x + dx, floor + y, z - 1), Blocks.SMOOTH_QUARTZ.defaultBlockState(), 2);
                BlockPos right = new BlockPos(x, floor, z), left = right.east();
                var chest = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.SOUTH);
                level.setBlock(right, chest.setValue(ChestBlock.TYPE, big ? ChestType.RIGHT : ChestType.SINGLE), 2);
                if (big) level.setBlock(left, chest.setValue(ChestBlock.TYPE, ChestType.LEFT), 2);
                ChestBlockEntity first = (ChestBlockEntity) level.getBlockEntity(right);
                ChestBlockEntity second = big ? (ChestBlockEntity) level.getBlockEntity(left) : null;
                for (ChestBlockEntity c : second == null ? List.of(first) : List.of(first, second)) {
                    c.applyComponents(DataComponentMap.builder().set(DataComponents.CUSTOM_NAME, Component.literal(title)).build(), DataComponentPatch.EMPTY);
                    c.setChanged();
                }
                Container box = big ? ChestBlock.getContainer((ChestBlock) Blocks.CHEST, level.getBlockState(right), level, right, true) : first;
                ctx.assertTrue(box != null && box.getContainerSize() == (big ? 54 : 27), title + ": chest size");
                for (var cl : page.getAsJsonArray("cells")) {
                    JsonObject cell = cl.getAsJsonObject();
                    try {
                        var tag = net.minecraft.nbt.TagParser.parseCompoundFully(cell.get("item").getAsString());
                        box.setItem(cell.get("slot").getAsInt(), ItemStack.CODEC.parse(ops, tag).getOrThrow());
                    } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
                        throw new RuntimeException(title + " " + cell.get("slot"), e);
                    }
                    items++;
                }
                box.setChanged();
                sign(level, right.above(), title, true);
                sign(level, left.above(), page.get("from").getAsString(), false);
                chests++;
                x += 4;
            }
            z += 7;
        }
        BlockPos spawn = new BlockPos(FAR - 1, floor, FAR - 5);
        server.setRespawnData(net.minecraft.world.level.storage.LevelData.RespawnData.of(level.dimension(), spawn, 0, 0));
        for (var rule : List.of(GameRules.ADVANCE_TIME, GameRules.ADVANCE_WEATHER, GameRules.SPAWN_MOBS, GameRules.SPAWN_MONSTERS, GameRules.SPAWN_PATROLS, GameRules.SPAWN_PHANTOMS, GameRules.SPAWN_WANDERING_TRADERS))
            level.getGameRules().set(rule, false, server);
        level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, server);
        level.setDayTime(6000);
        server.saveEverything(false, true, true);
        SoldierGameTests.log("[panelmap] built %d chests, %d items, spawn %s, world %s", chests, items, spawn.toShortString(),
                server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).toAbsolutePath().normalize());
        ctx.succeed();
    }

    /** 一行 18 个半角宽，汉字算 2，四行 */
    private static void sign(net.minecraft.server.level.ServerLevel level, BlockPos at, String text, boolean title) {
        level.setBlock(at, Blocks.OAK_WALL_SIGN.defaultBlockState().setValue(net.minecraft.world.level.block.WallSignBlock.FACING, Direction.SOUTH), 2);
        if (!(level.getBlockEntity(at) instanceof net.minecraft.world.level.block.entity.SignBlockEntity sign)) return;
        var lines = new ArrayList<String>();
        for (String part : text.split("\n")) {
            StringBuilder line = new StringBuilder();
            int width = 0;
            for (String word : part.split("(?<= )|(?<=[^\\x00-\\x7F])|(?=[^\\x00-\\x7F])")) {
                int w = word.chars().map(c -> c < 128 ? 1 : 2).sum();
                if (width + w > 18 && width > 0) {
                    lines.add(line.toString());
                    line.setLength(0);
                    width = 0;
                }
                line.append(word);
                width += w;
            }
            lines.add(line.toString());
        }
        var t = sign.getFrontText().setHasGlowingText(title);
        if (title) t = t.setColor(net.minecraft.world.item.DyeColor.WHITE);
        int top = lines.size() < 3 ? 1 : 0;
        for (int i = 0; i + top < 4 && i < lines.size(); i++) t = t.setMessage(i + top, Component.literal(lines.get(i)));
        sign.setText(t, true);
        sign.setWaxed(true);
    }
}
