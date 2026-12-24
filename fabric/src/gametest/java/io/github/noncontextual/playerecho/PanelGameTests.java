package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import static io.github.noncontextual.playerecho.ui.GtDev.tr;

import io.github.noncontextual.playerecho.ui.TerrainPanel;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.ui.DevFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.ui.StrikeDeploymentPage;
import io.github.noncontextual.playerecho.ui.StrikeTemplatePage;
import io.github.noncontextual.playerecho.ui.StrikeOrderPage;
import io.github.noncontextual.playerecho.ui.ActiveTargets;
import io.github.noncontextual.playerecho.ui.DeployShortcut;
import io.github.noncontextual.playerecho.ui.EntryPanel;
import io.github.noncontextual.playerecho.ui.KitEditor;
import io.github.noncontextual.playerecho.ui.KitEraPage;
import io.github.noncontextual.playerecho.ui.KitPanel;
import io.github.noncontextual.playerecho.ui.LeaderChoices;
import io.github.noncontextual.playerecho.ui.MobOrbitalPanel;
import io.github.noncontextual.playerecho.ui.PanelClick;
import io.github.noncontextual.playerecho.ui.PanelFlow;
import io.github.noncontextual.playerecho.ui.PanelSpec;
import io.github.noncontextual.playerecho.ui.PearlRodPanel;
import io.github.noncontextual.playerecho.ui.SpecialItemsPanel;
import io.github.noncontextual.playerecho.ui.SquadOrders;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.ui.StanceFlow;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.ui.BlockPreferencePage;
import io.github.noncontextual.playerecho.ui.StrikeDrafts;
import io.github.noncontextual.playerecho.ui.UxOps;
import io.github.noncontextual.playerecho.ui.UxSettings;
import io.github.noncontextual.playerecho.army.ArmyKits;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.Hostility;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderClick;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.SquadSelectors;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.LeaderOrderSpec;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.GateBatches;
import io.github.noncontextual.playerecho.deploy.GatePresets;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.unit.Formation;
import io.github.noncontextual.playerecho.unit.UnitCap;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.kits.KitFamilies;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIssue;
import io.github.noncontextual.playerecho.kits.KitDrafts;
import io.github.noncontextual.playerecho.kits.KitPacks;
import io.github.noncontextual.playerecho.kits.KitIcons;
import io.github.noncontextual.playerecho.world.TargetKind;
import io.github.noncontextual.playerecho.world.MsptGuard;
import io.github.noncontextual.playerecho.world.SkinBundle;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.access.Perm;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * 打击面板重排（TODO 4t，AC-UI-1..4）：首领是一名 Carpet 假人，测试直接调 screen handler 的 onSlotClick 点左 / 右键，
 * 和原版客户端点箱子格子走同一个服务端入口。
 */
public class PanelGameTests {
    private static final int LEFT = 0, RIGHT = 1;


    /** 生成首领假人、给它有效的 Totem of NULL（主手），开打击面板后交给 body；结束时清背包 */
    private static void withLeader(GameTestHelper ctx, String name, Consumer<ServerPlayer> body) {
        MinecraftServer server = ctx.getLevel().getServer();
        CritFixGameTests.floor(ctx);
        CritFixGameTests.spawn(ctx, name, new Vec3(10.5, 1, 12.5), 0);
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            ServerPlayer p = server.getPlayerList().getPlayerByName(name);
            if (p == null || p.tickCount < 2) return;
            done[0] = true;
            try {
                p.getInventory().clearContent();
                ctx.assertTrue(GtFixtures.claim(p, "null", "spoke", "person:SpokeIsHere.null_leader") == null, "claim NULL and equip the leader");
                ItemStack totem = p.getOffhandItem().copy();
                ctx.assertTrue(ArmyFixtures.isValid(totem), "the explicitly claimed NULL token goes in the off hand");
                p.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
                p.setItemInHand(InteractionHand.MAIN_HAND, totem);
                StrikePanel.open(p);
                body.accept(p);
                p.closeContainer();
            } finally {
                p.getInventory().clearContent();
                p.getEnderChestInventory().clearContent();
                CritFixGameTests.kill(ctx, name);
            }
            ctx.succeed();
        });
    }

    /**
     * 第 2 期（leader_commands §2.3）：面板点下一步后先进选编队界面（默认空选）。旧测试按"名下全部"立即生效写的，经这里显式全选再点最后一格
     * （stance_v3 §10：「应用到编队」/「执行」/「下一步：在世界中…」）。不是选编队界面时什么也不做
     */
    static void through(ServerPlayer p) {
        if (p.containerMenu instanceof SquadPanel sp && PanelFixtures.view(sp) == SquadPanel.View.ASSIGN && PanelFixtures.mode(sp) == SquadPanel.Mode.PICK) {
            sp.clicked(SquadPanel.OWNED_ALL, 0, ClickType.PICKUP, p);
            sp.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, p);
        }
    }

    /** 不在主面板就打开主面板（不取消选点状态，同 StrikePanel.openView） */
    private static void onMain(ServerPlayer p) {
        if (!(p.containerMenu instanceof StrikePanel sp && sp.view() == StrikePanel.View.MAIN)) StrikePanel.openView(p, StrikePanel.View.MAIN);
    }

    /**
     * 移动命令（stance_v3 §7、§10；作者 11-08 晚单选）：主面板 → 点 order（区域 = 再选半径，跟随 = 跟谁页点「首领」）= 进选编队页；停在选编队页。
     * 坚守原地 / 跟随在选编队页「应用到编队」直接下令；驻扎 / 自由活动 / 巡逻是「下一步：在世界中…」（关界面进选点）
     */
    static void movePicker(ServerPlayer p, String order) {
        onMain(p);
        p.containerMenu.clicked(PanelFixtures.slot(StrikePanel.View.MAIN, PanelFixtures.movementControl(order)), 0, ClickType.PICKUP, p);
        int area = PanelFixtures.areaChoice(order);
        if (area >= 0 && p.containerMenu instanceof LeaderChoices radius) radius.clicked(radius.slot(area), 0, ClickType.PICKUP, p);
        if (order.equals(UnitOrders.FOLLOW) && p.containerMenu instanceof LeaderChoices who) who.clicked(who.slot(0), 0, ClickType.PICKUP, p);
    }

    /** 移动命令给名下全部编队（movePicker + 全选 + 最后一格） */
    static void move(ServerPlayer p, String order) {
        movePicker(p, order);
        through(p);
    }

    /** 交战姿态（stance_v3 §7；作者 11-08 晚单选）：主面板 → 交战姿态页 → 点 stance = 直接进选编队页；停在选编队页 */
    static void stancePicker(ServerPlayer p, String stance) {
        onMain(p);
        p.containerMenu.clicked(StrikePanel.STANCE_CELL, 0, ClickType.PICKUP, p);
        int i = LeaderOrderSpec.get().stances.indexOf(LeaderOrderSpec.get().stance(stance));
        if (i < 0) throw new IllegalArgumentException("no stance " + stance);
        p.containerMenu.clicked(GtFixtures.choice(p, i), 0, ClickType.PICKUP, p);
    }

    /** 交战姿态给名下全部编队；「应用到编队」后回主面板 */
    static void stance(ServerPlayer p, String stance) {
        stancePicker(p, stance);
        through(p);
    }

    /** 模板管理只从编队分配界面的模板管理格进（squad_templates §7.1） */
    private static StrikePanel openTemplates(GameTestHelper ctx, ServerPlayer p) {
        SquadPanel.openAssign(p);
        ctx.assertTrue(p.containerMenu instanceof SquadPanel, "assign screen did not open: " + p.containerMenu);
        p.containerMenu.clicked(SquadPanel.TPL_MGR, LEFT, ClickType.PICKUP, p);
        ctx.assertTrue(p.containerMenu instanceof LeaderChoices, "template list did not open");
        p.containerMenu.clicked(GtFixtures.choice(p, 0), LEFT, ClickType.PICKUP, p);
        return GtFixtures.panel(ctx, p);
    }

    /**
     * 切交战姿态（stance_v3 §7、§10）：主面板交战姿态格 → 交战姿态页选 want →「下一步：选编队」→ 全选 →「应用到编队」；应用后回主面板
     */
    private static StrikePanel stance(GameTestHelper ctx, ServerPlayer p, String want) {
        StrikePanel.open(p);
        stancePicker(p, want);
        ctx.assertTrue(p.containerMenu instanceof SquadPanel sp && PanelFixtures.mode(sp) == SquadPanel.Mode.PICK
                && SquadPanel.action(SquadPanel.ui(p).pending).equals(PanelFlow.APPLY), "交战姿态 下一步 opens the squad picker ending in 应用到编队：" + p.containerMenu);
        through(p);
        StrikePanel h = GtFixtures.panel(ctx, p);
        ctx.assertTrue(h.view() == StrikePanel.View.MAIN, "应用到编队 returns to the main GtFixtures.panel(§10), open " + h.view());
        StrikePanel.open(p);
        return GtFixtures.panel(ctx, p);
    }

    private static String name(ItemStack s) {
        Component t = s.get(DataComponents.CUSTOM_NAME);
        return t == null ? "" : t.getString();
    }

    /** 守则 16 的 2B */
    private static boolean stanceShows(ItemStack st, String value) {
        return name(st).equals("交战姿态") && value.equals(LoreAsserts.current(st));
    }

    private static ItemStack at(StrikePanel h, StrikePanel.Control c) {
        return h.getSlot(PanelFixtures.slot(h.view(), c)).getItem();
    }

    /** 子属性页（单选，作者 11-08 晚）：没有确认格，点选项 = 记进上一级的草稿、回上一级 */
    private static StrikePanel choose(GameTestHelper ctx, ServerPlayer player, StrikePanel.Control control, int index) {
        var panel = GtFixtures.panel(ctx, player);
        panel.clicked(PanelFixtures.slot(panel.view(), control), LEFT, ClickType.PICKUP, player);
        ctx.assertTrue(player.containerMenu instanceof LeaderChoices, "choice menu missing for " + control);
        LeaderChoices sub = (LeaderChoices) player.containerMenu;
        ctx.assertTrue(sub.getSlot(sub.confirmSlot()).getItem().is(net.minecraft.world.item.Items.BLACK_STAINED_GLASS_PANE), "single-choice sub-property page has no confirm cell");
        sub.clicked(sub.slot(index), LEFT, ClickType.PICKUP, player);
        return GtFixtures.panel(ctx, player);
    }

    /** 主面板 → 交战姿态页 → 首要目标格 → 头像多选页（stance_v3 §7：其他队伍的在线玩家，「清空」在最后一行，6 行长列表） */
    static LeaderChoices openPrimary(GameTestHelper ctx, ServerPlayer p) {
        StrikePanel.open(p);
        GtFixtures.panel(ctx, p).clicked(StrikePanel.STANCE_CELL, LEFT, ClickType.PICKUP, p);
        ctx.assertTrue(GtFixtures.panel(ctx, p).view() == StrikePanel.View.STANCE, "the 交战姿态 cell opens the 交战姿态 page");
        p.containerMenu.clicked(StrikePanel.ST_PRIMARY_CELL, LEFT, ClickType.PICKUP, p);
        ctx.assertTrue(p.containerMenu instanceof LeaderChoices, "首要目标 did not open the heads page: " + p.containerMenu);
        return (LeaderChoices) p.containerMenu;
    }

    /** 头像页里这名玩家的格（本页）；没有为 -1 */
    static int headCell(LeaderChoices h, String name) {
        for (int i = 0; i < h.backSlot(); i++) {
            String nm = name(h.getSlot(i).getItem());
            if (nm.equals(name) || nm.equals("✔ " + name)) return i;
        }
        return -1;
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_ui_1", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_ui_1_right_click_settings(GameTestHelper ctx) {
        withLeader(ctx, "gt_ui_lead1", p -> {
            var h = GtFixtures.panel(ctx, p);
            ctx.assertTrue(h.view() == StrikePanel.View.MAIN && h.getRowCount() == 6, "main layout");
            Object job = NullStrike.job;
            // OR1126 H3
            h = GtFixtures.click(ctx, p, StrikePanel.Control.GATE, RIGHT);
            ctx.assertTrue(h.view() == StrikePanel.View.MAIN && NullStrike.job == job, "right-click on the gate cell does nothing, open " + h.view());
            h = GtFixtures.click(ctx, p, StrikePanel.Control.GATE, LEFT);
            ctx.assertTrue(h.view() == StrikePanel.View.PORTAL && NullStrike.job == job, "the 地狱门 page must not open gates before 确认");
            ctx.assertTrue(name(at(h, StrikePanel.Control.CENTRE)).equals("开门中心") && LoreAsserts.current(at(h, StrikePanel.Control.CENTRE)) != null,
                    "centre must have one selector: " + LoreAsserts.dump(at(h, StrikePanel.Control.CENTRE)));
            GtFixtures.click(ctx, p, StrikePanel.Control.BACK, LEFT);
            for (var control : new StrikePanel.Control[]{StrikePanel.Control.STAGE, StrikePanel.Control.DEPLOY, StrikePanel.Control.CANNON}) {
                int before = NullArmy.count();
                h = GtFixtures.click(ctx, p, control, RIGHT);
                var expected = control == StrikePanel.Control.STAGE ? StrikePanel.View.ARMY : control == StrikePanel.Control.DEPLOY ? StrikePanel.View.DEPLOYMENT : StrikePanel.View.CANNON;
                ctx.assertTrue(h.view() == expected && NullArmy.count() == before, control + " right click edits " + expected);
                h = GtFixtures.click(ctx, p, StrikePanel.Control.BACK, LEFT);
                ctx.assertTrue(h.view() == StrikePanel.View.MAIN, "back returns main without executing");
            }
            GtEvents.logging = true; GtEvents.LOG.clear();
            // stance_v3 §7、§10：交战姿态格进它的页（单选，没有确认格）；首要目标头像页（多选）什么都不发
            h = GtFixtures.click(ctx, p, StrikePanel.Control.STANCE, RIGHT);
            ctx.assertTrue(h.view() == StrikePanel.View.MAIN, "right-click on 交战姿态 does nothing");
            h = GtFixtures.click(ctx, p, StrikePanel.Control.STANCE, LEFT);
            ctx.assertTrue(h.view() == StrikePanel.View.STANCE && h.getRowCount() == StrikePanel.View.STANCE.rows, "交战姿态 opens its own page with adaptive rows, open " + h.view());
            ctx.assertTrue(h.getSlot(StrikePanel.View.STANCE.confirm()).getItem().is(net.minecraft.world.item.Items.BLACK_STAINED_GLASS_PANE), "single-choice page: no confirm cell");
            h.clicked(StrikePanel.ST_PRIMARY_CELL, LEFT, ClickType.PICKUP, p);
            ctx.assertTrue(p.containerMenu instanceof LeaderChoices && OrderFixtures.pick(p) == null && GtEvents.LOG.isEmpty(), "首要目标 page must not issue command");
            LeaderChoices heads = (LeaderChoices) p.containerMenu;
            heads.clicked(heads.backSlot(), LEFT, ClickType.PICKUP, p);
            h = GtFixtures.panel(ctx, p);
            ctx.assertTrue(h.view() == StrikePanel.View.STANCE && GtEvents.LOG.isEmpty(), "back from 首要目标 goes one level up, open " + h.view());
            h = GtFixtures.click(ctx, p, StrikePanel.Control.BACK, LEFT);
            ctx.assertTrue(h.view() == StrikePanel.View.MAIN && GtEvents.LOG.isEmpty(), "back from the 交战姿态 page returns to the main panel without dispatch");
            GtEvents.logging = false;
        });
    }

    /**
     * AC-UI-1b 主面板地狱门格。作者 11-15（restock_gates_auto_1115 二，取代 11-08 的「门开着点了直接关门」）：「点哪一格开关哪批，外界左键不再确认 / 关闭」——
     * 主面板这一格左键只进地狱门页；页上第 5 行的批次格点一下开这一批、再点关这一批（快捷栏上方回执「已关门」），开着的批次格亮、名字「：开」；
     * 开第 2 批不关第 1 批
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_ui_1", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_ui_1b_gate_cell_closes(GameTestHelper ctx) {
        withLeader(ctx, "gt_ui_lead1b", p -> {
            var s = NullStrike.settings(p);
            int gates0 = s.gates, layers0 = s.layers;
            var previousPresets=WorldState.root().get(GatePresets.KEY);
            s.gates = 1; s.layers = 1;
            int b1 = StrikePanel.BATCH_ROW, b2 = StrikePanel.BATCH_ROW + 1;
            try {
                var h = GtFixtures.panel(ctx, p);
                h = GtFixtures.click(ctx, p, StrikePanel.Control.GATE, LEFT);
                ctx.assertTrue(h.view() == StrikePanel.View.PORTAL && NullStrike.job == null, "the main gate cell only opens the gate page, open " + h.view());
                ctx.assertTrue(PanelFixtures.cells(h)[b1] == StrikePanel.Control.GATE_BATCH && h.getSlot(b1).getItem().getHoverName().getString().equals("第 1 批")
                                && "关".equals(LoreAsserts.current(h.getSlot(b1).getItem())), // 守则 16 的 2B
                        "row 5 holds the batch cells: " + LoreAsserts.dump(h.getSlot(b1).getItem()));
                int preset = StrikePanel.GATE_PRESET_ROW;
                ctx.assertTrue(preset == 27 && b1 == 36 && PanelFixtures.cells(h)[preset] == StrikePanel.Control.GATE_PRESET,
                        "fourth row saves or loads, fifth operates batches");
                ItemStack empty = h.getSlot(preset+8).getItem();
                ctx.assertTrue("尚未保存，无法载入".equals(LoreAsserts.left(empty)) && "保存上面三行参数到本格".equals(LoreAsserts.right(empty)),"empty gate preset explains both buttons: "+LoreAsserts.dump(empty));
                int countSlot=PanelFixtures.slot(StrikePanel.View.PORTAL,StrikePanel.Control.GATES);
                h.clicked(countSlot,LEFT,ClickType.PICKUP,p);
                h.clicked(preset,RIGHT,ClickType.PICKUP,p);
                var root=WorldState.root();
                String faction=h.army().faction;
                ctx.assertTrue(GatePresets.get(root,p.getUUID(),faction,1).get("gates").getAsInt()==2 && s.gates==1
                        && NullStrike.job==null, "right click saved the edited draft without applying it or opening a gate");
                h.clicked(countSlot,LEFT,ClickType.PICKUP,p);
                var current=h;
                LeaderPanelGameTests.rejectWorldWrites(ctx,()->current.clicked(preset,RIGHT,ClickType.PICKUP,p));
                ctx.assertTrue(GatePresets.get(root,p.getUUID(),faction,1).get("gates").getAsInt()==2,"failed overwrite retains old preset");
                h.clicked(preset,RIGHT,ClickType.PICKUP,p);
                h.clicked(countSlot,RIGHT,ClickType.PICKUP,p);
                h.clicked(preset,LEFT,ClickType.PICKUP,p);
                ctx.assertTrue(StrikeDrafts.draftSettings(p).gates==3 && s.gates==1 && NullStrike.job==null
                        && h.getSlot(preset).getItem().getHoverName().getString().equals("✔ 预设 1"),
                        "left click loaded the overwritten preset into the draft alone");
                ItemStack saved=h.getSlot(preset).getItem();
                ctx.assertTrue("载入本格参数到上面三行".equals(LoreAsserts.left(saved)) && "保存上面三行参数到本格".equals(LoreAsserts.right(saved))
                        && "3".equals(LoreAsserts.kv(saved,"门数")) && LoreAsserts.kv(saved,"关门顺序")!=null,"saved gate preset: "+LoreAsserts.dump(saved));
                ctx.assertTrue(GatePresets.get(root,p.getUUID(),"law",1)==null
                        && GatePresets.get(root,new java.util.UUID(0,12),faction,1)==null,"other armies and players own separate slots");
                h.clicked(b1, LEFT, ClickType.PICKUP, p);
                h = GtFixtures.panel(ctx, p);
                GateBatches.Batch one = GateBatches.manual(p.getUUID(), LeaderArmy.nul(), 1);
                ctx.assertTrue(one != null && BrainProbe.legacyOf(one.job,"gateCount",Integer.class)==3 && s.gates==3,"fifth row actually opened the loaded three-gate batch");
                ctx.assertTrue(one != null && NullStrike.job == one.job && h.view() == StrikePanel.View.PORTAL, "clicking batch cell 1 opens batch 1 and stays on the page");
                ctx.assertTrue(h.getSlot(b1).getItem().getHoverName().getString().equals("✔ 第 1 批") && "开".equals(LoreAsserts.current(h.getSlot(b1).getItem())),
                        "the open batch cell is lit: " + LoreAsserts.dump(h.getSlot(b1).getItem())); // 守则 16 的 2B
                h.clicked(b2, LEFT, ClickType.PICKUP, p);
                h = GtFixtures.panel(ctx, p);
                ctx.assertTrue(GateBatches.manual(p.getUUID(), LeaderArmy.nul(), 2) != null && !one.job.finished, "opening batch 2 leaves batch 1 open");
                h.clicked(countSlot,LEFT,ClickType.PICKUP,p);
                GtEvents.notifyLogging = true; GtEvents.notifications.clear();
                h.clicked(b1, LEFT, ClickType.PICKUP, p);
                h = GtFixtures.panel(ctx, p);
                ctx.assertTrue(s.gates==3,"closing a batch leaves uncommitted gate parameters alone");
                ctx.assertTrue(one.job.finished && GateBatches.manual(p.getUUID(), LeaderArmy.nul(), 1) == null && GateBatches.manual(p.getUUID(), LeaderArmy.nul(), 2) != null, "clicking the lit cell closes that batch only");
                ctx.assertTrue(GtEvents.notifications.stream().anyMatch(l -> l.endsWith("已关门")), "action-bar receipt: " + GtEvents.notifications);
                for (GateBatches.Batch x : GateBatches.all()) NullStrike.close(x.job);
            } finally {
                for (GateBatches.Batch x : GateBatches.all()) if (p.getUUID().equals(x.owner)) x.job.abort();
                if (previousPresets==null) WorldState.root().remove(GatePresets.KEY);
                else WorldState.root().add(GatePresets.KEY,previousPresets);
                s.gates = gates0; s.layers = layers0;
                WorldState.save();
                GtEvents.notifyLogging = false; GtEvents.notifications.clear();
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_ui_2", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_ui_2_subpanel_values(GameTestHelper ctx) {
        withLeader(ctx, "gt_ui_lead2", p -> {
            var settings = NullStrike.settings(p); settings.gates = 20;
            int shape0 = settings.shape;
            var kind0 = settings.kind;
            // design/panel_rules.md 守则 3、6：地狱门页是设置 + 确认页，点了只改草稿（现在 → 改成），设置不动；子属性选择箱选中回本页、草稿留着新值（守则 7 补充）
            var h = GtFixtures.click(ctx, p, StrikePanel.Control.GATE, LEFT);
            ctx.assertTrue(h.view() == StrikePanel.View.PORTAL, "地狱门 opens its page, open " + h.view());
            h = GtFixtures.click(ctx, p, StrikePanel.Control.GATES, LEFT);
            ctx.assertTrue(StrikeDrafts.draftSettings(p).gates == 21 && settings.gates == 20, "increment gate count in the draft only");
            ctx.assertTrue(LoreAsserts.text(at(h, StrikePanel.Control.GATES)).contains("当前：20 座 → 21 座"), "draft change shown: " + LoreAsserts.dump(at(h, StrikePanel.Control.GATES)));
            h = GtFixtures.click(ctx, p, StrikePanel.Control.GATES, RIGHT);
            ctx.assertTrue(StrikeDrafts.draftSettings(p).gates == 20, "decrement gate count");
            h = GtFixtures.click(ctx, p, PanelFixtures.slot(StrikePanel.View.PORTAL, StrikePanel.Control.GATES), LEFT, true);
            ctx.assertTrue(StrikeDrafts.draftSettings(p).gates == 30, "shift = ±10 on count cells (守则 2), got " + StrikeDrafts.draftSettings(p).gates);
            h = choose(ctx, p, StrikePanel.Control.SHAPE, 1);
            ctx.assertTrue(h.view() == StrikePanel.View.PORTAL && StrikeDrafts.draftSettings(p).shape == 1, "shape picker sets the draft and returns to the 地狱门 page");
            h = choose(ctx, p, StrikePanel.Control.CENTRE, 1);
            ctx.assertTrue(StrikeDrafts.draftSettings(p).kind == TargetKind.CROSSHAIR, "crosshair centre selection");
            h = choose(ctx, p, StrikePanel.Control.CENTRE, 0);
            ctx.assertTrue(StrikeDrafts.draftSettings(p).kind == TargetKind.SELF, "self centre selection");
            ctx.assertTrue(settings.gates == 20 && settings.shape == shape0 && settings.kind == kind0 && NullStrike.job == null, "nothing happens before 确认");
            h = GtFixtures.click(ctx, p, StrikePanel.Control.BACK, LEFT);
            ctx.assertTrue(h.view() == StrikePanel.View.MAIN && settings.gates == 20, "back discards the draft");
            h = GtFixtures.click(ctx, p, StrikePanel.Control.STAGE, RIGHT);
            int count = settings.count(TroopFixture.SOLDIER.bot);
            h = GtFixtures.click(ctx, p, StrikePanel.Control.SOLDIERS, LEFT);
            ctx.assertTrue(StrikeDrafts.draftSettings(p).count(TroopFixture.SOLDIER.bot) == count + 1 && settings.count(TroopFixture.SOLDIER.bot) == count, "increment soldiers in the draft");
            h = GtFixtures.click(ctx, p, StrikePanel.Control.SOLDIERS, RIGHT);
            ctx.assertTrue(StrikeDrafts.draftSettings(p).count(TroopFixture.SOLDIER.bot) == count, "decrement soldiers");
            GtFixtures.click(ctx, p, StrikePanel.Control.BACK, LEFT);
            h = GtFixtures.click(ctx, p, StrikePanel.Control.DEPLOY, RIGHT);
            ctx.assertTrue(h.view() == StrikePanel.View.DEPLOYMENT, "出兵 opens its page");
            CritFixGameTests.command(ctx, "team add gt_ui_red");
            try {
                // 交战设置在主面板自己一格（原来是姿态格的右键，守则 1）；第一格进敌对队伍
                StrikePanel.open(p);
                p.containerMenu.clicked(StrikePanel.ENGAGE_CELL, LEFT, ClickType.PICKUP, p);
                ctx.assertTrue(p.containerMenu instanceof LeaderChoices, "交战设置 did not open");
                p.containerMenu.clicked(GtFixtures.choice(p, 0), LEFT, ClickType.PICKUP, p);
                int slot = -1;
                // 守则 16
                for (int i = 0; i < 45; i++) if (name(p.containerMenu.getSlot(i).getItem()).equals("gt_ui_red")) slot = i;
                ctx.assertTrue(slot >= 0, "team absent from selector");
                boolean hostile = LeaderArmy.all().stream().anyMatch(a -> a.enemyTeams.containsKey("gt_ui_red"));
                p.containerMenu.clicked(slot, LEFT, ClickType.PICKUP, p);
                ctx.assertTrue(LeaderArmy.all().stream().anyMatch(a -> a.enemyTeams.containsKey("gt_ui_red")) != hostile, "hostility must change");
                // 三态（作者 11-15「表里还需要加一个优先目标」）：右键往回切，回到原来的状态
                p.containerMenu.clicked(slot, 1, ClickType.PICKUP, p);
                ctx.assertTrue(LeaderArmy.all().stream().anyMatch(a -> a.enemyTeams.containsKey("gt_ui_red")) == hostile, "hostility toggles back");
            } finally { CritFixGameTests.command(ctx, "team remove gt_ui_red"); }
        });
    }

    /** 测试侧的期望顺序（首要目标头像页，stance_v3 §7）：其他队伍的在线玩家，不含自己、本队、本 mod 的兵，按名字（不分大小写） */
    private static List<UUID> expectedOrder(MinecraftServer server, ServerPlayer self) {
        LeaderArmy army = LeaderArmy.nul();
        List<ServerPlayer> l = new ArrayList<>();
        for (ServerPlayer q : server.getPlayerList().getPlayers()) {
            if (q == self || !q.isAlive() || q.isRemoved() || q.isCreative() || q.isSpectator()
                    || self.isAlliedTo(q) || army.friend(server, q)) continue;
            l.add(q);
        }
        l.sort(Comparator.comparing(q -> q.getName().getString(), String.CASE_INSENSITIVE_ORDER));
        List<UUID> ids = new ArrayList<>();
        for (ServerPlayer q : l) ids.add(q.getUUID());
        return ids;
    }

    private static String nameOf(MinecraftServer server, UUID id) {
        ServerPlayer q = server.getPlayerList().getPlayer(id);
        return q == null ? "?" : q.getName().getString();
    }

    /**
     * AC-UI-3（stance_v3 §7 改写：原攻击目标头像页 → 交战姿态 · 首要目标头像页）：头像从 0 号格起按名字排，一页 45 格，「清空」在最后一行（R15，11-08）；
     * 只有一页时翻页格不出现（黑色玻璃板、点了不动），多页时 ◀ ▶ 写「第 n / m 页」；末页勾一名 →「确定（返回）」回交战姿态页 → 下一步 → 全选 → 应用 = 只发 target set
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_ui_3", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void ac_ui_3_head_pages(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        String lead = "gt_ui_lead3";
        // 本测试不走 reset：前面测试留下的 mock 玩家会排进头像页（见 SoldierGameTests.discardMockPlayers）
        SoldierGameTests.discardMockPlayers(ctx);
        CritFixGameTests.floor(ctx);
        CritFixGameTests.spawn(ctx, lead, new Vec3(10.5, 1, 12.5), 0);
        List<String> crowd = new ArrayList<>();
        long[] start = {-1};
        int[] phase = {0};
        int per = PanelClick.GRID;
        ctx.failIfEver(() -> {
            ServerPlayer p = server.getPlayerList().getPlayerByName(lead);
            if (p == null || p.tickCount < 2) return;
            if (start[0] < 0) start[0] = ctx.getTick();
            long t = ctx.getTick() - start[0];
            try {
                if (phase[0] == 0) {
                    p.getInventory().clearContent();
                    ctx.assertTrue(GtFixtures.claim(p, "null", "spoke", "person:SpokeIsHere.null_leader") == null, "claim NULL and equip the leader");
                    ItemStack totem = p.getOffhandItem().copy();
                    p.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
                    p.setItemInHand(InteractionHand.MAIN_HAND, totem);
                    LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(p), new LeaderDispatcher.Action("null", "target", List.of("clear"), "all"));
                    // 单页仍保留页码和翻页位置，翻页按钮灰掉，点击不翻页。
                    List<UUID> before = expectedOrder(server, p);
                    LeaderChoices h = openPrimary(ctx, p);
                    ctx.assertTrue(PanelFixtures.rows(h) == PanelClick.ROWS, "AC-UI-3: the heads page is a 6-row long list");
                    ctx.assertTrue(before.size() <= per, "AC-UI-3 fixture: " + before.size() + " other-team players before the crowd spawned");
                    ctx.assertTrue(h.footerSlot(0) == 46 && name(h.getSlot(h.footerSlot(0)).getItem()).endsWith("清空"), "AC-UI-3: 清空 sits in the bottom row: " + name(h.getSlot(46).getItem()));
                    ctx.assertTrue(name(h.getSlot(PanelClick.PAGE).getItem()).equals(PanelClick.pageLabel(0, 1).getString()), "AC-UI-3: single-page label");
                    for (int slot : new int[]{PanelClick.PREV, PanelClick.NEXT}) {
                        ItemStack s = h.getSlot(slot).getItem();
                        ctx.assertTrue(s.is(net.minecraft.world.item.Items.GRAY_DYE), "AC-UI-3: disabled single-page navigation " + slot + " is " + s + " '" + name(s) + "'");
                        h.clicked(slot, LEFT, ClickType.PICKUP, p);
                        ctx.assertTrue(p.containerMenu == h && h.page() == 0, "AC-UI-3: single page click moved to page " + h.page());
                    }
                    ctx.assertTrue(headCell(h, p.getName().getString()) < 0, "AC-UI-3: the leader himself is not listed");
                    p.closeContainer();
                    for (int i = 0; i <= per; i++) {
                        // 名字大小写混排，检验按名字不分大小写排序；人数够翻到第 2 页
                        String n = (i % 2 == 0 ? "gt_UI_c" : "gt_ui_c") + String.format("%02d", per - i);
                        crowd.add(n);
                        CritFixGameTests.spawn(ctx, n, new Vec3(1.5 + i % 9, 1, 1.5 + i / 9), 0);
                    }
                    phase[0] = 1;
                    return;
                }
                if (phase[0] == 1) {
                    for (String n : crowd) if (server.getPlayerList().getPlayerByName(n) == null) return;
                    List<UUID> order = expectedOrder(server, p);
                    int n = order.size(), cells = n, pages = (cells + per - 1) / per;
                    LeaderChoices h = openPrimary(ctx, p);
                    ctx.assertTrue(n >= per && pages >= 2, "AC-UI-3: " + n + " other-team players, pages " + pages);
                    for (int i = 0; i < per; i++)
                        ctx.assertTrue(name(h.getSlot(h.slot(i)).getItem()).equals(nameOf(server, order.get(i))), "AC-UI-3: page 1 head " + i + " out of order: " + name(h.getSlot(h.slot(i)).getItem()));
                    ctx.assertTrue(h.footerSlot(0) == 46 && name(h.getSlot(46).getItem()).endsWith("清空"), "AC-UI-3: while paging 清空 stays at 46");
                    ctx.assertTrue(name(h.getSlot(PanelClick.PAGE).getItem()).equals(PanelClick.pageLabel(0, pages).getString()), "AC-UI-3: multi-page label");
                    ctx.assertTrue(LoreAsserts.text(h.getSlot(PanelClick.NEXT).getItem()).contains(PanelClick.pageLabel(0, pages).getString()), "AC-UI-3: page label " + LoreAsserts.dump(h.getSlot(PanelClick.NEXT).getItem()));
                    for (int k = 1; k < pages; k++) h.clicked(PanelClick.NEXT, LEFT, ClickType.PICKUP, p);
                    ctx.assertTrue(h.page() == pages - 1 && LoreAsserts.text(h.getSlot(PanelClick.PREV).getItem()).contains(PanelClick.pageLabel(pages - 1, pages).getString()),
                            "AC-UI-3: after next, page " + h.page() + " label " + LoreAsserts.dump(h.getSlot(PanelClick.PREV).getItem()));
                    h.clicked(PanelClick.PREV, LEFT, ClickType.PICKUP, p);
                    ctx.assertTrue(h.page() == pages - 2, "AC-UI-3: prev went to page " + h.page());
                    h.clicked(PanelClick.NEXT, LEFT, ClickType.PICKUP, p);
                    int last = cells - per * (pages - 1), shown = 0;
                    for (int i = 0; i < per; i++) {
                        ItemStack s = h.getSlot(h.slot(i)).getItem();
                        if (!s.is(net.minecraft.world.item.Items.BLACK_STAINED_GLASS_PANE)) shown++;
                        if (i < last) ctx.assertTrue(name(s).equals(nameOf(server, order.get(per * (pages - 1) + i))), "AC-UI-3: last page head " + i + " out of order: " + name(s));
                    }
                    ctx.assertTrue(shown == last, "AC-UI-3: last page shows " + shown + " heads, expected " + last);
                    UUID pick = order.get(n - 1);
                    String pickName = nameOf(server, pick);
                    LeaderArmy army = LeaderArmy.nul();
                    GtEvents.logging = true;
                    GtEvents.LOG.clear();
                    // 头像多选只打勾（留在本页、当场画「✔」），「下一步：选编队」进选编队页；应用到编队才发命令
                    h.clicked(h.slot(last - 1), LEFT, ClickType.PICKUP, p);
                    ctx.assertTrue(p.containerMenu == h && name(h.getSlot(h.slot(last - 1)).getItem()).equals("✔ " + pickName) && GtEvents.LOG.isEmpty(),
                            "AC-UI-3: a head click only ticks: " + name(h.getSlot(h.slot(last - 1)).getItem()));
                    ctx.assertTrue(name(h.getSlot(h.confirmSlot()).getItem()).equals(PanelFlow.NEXT_SQUADS), "AC-UI-3: the heads page confirm is 下一步：选编队");
                    h.clicked(h.confirmSlot(), LEFT, ClickType.PICKUP, p);
                    ctx.assertTrue(p.containerMenu instanceof SquadPanel && StrikeOrderPage.flow(p).draft().primary.containsKey(pick) && GtEvents.LOG.isEmpty(),
                            "AC-UI-3: 下一步 opens the squad picker with the head in the draft: " + p.containerMenu);
                    through(p);
                    ctx.assertTrue(GtEvents.LOG.equals(List.of("null target set " + pick + " @all")), "AC-UI-3: only the changed 首要目标 is sent: " + GtEvents.LOG);
                    ctx.assertTrue(java.util.Arrays.stream(army.squads).anyMatch(sq -> army.primaryPick.primary(sq.no).contains(pick)), "AC-UI-3: picking a page-" + pages + " head did not set it as 首要目标");
                    ctx.assertTrue(GtFixtures.panel(ctx, p).view() == StrikePanel.View.MAIN, "AC-UI-3: after 应用到编队 the main panel is open (§10)");
                    LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(p), new LeaderDispatcher.Action("null", "target", List.of("clear"), "all"));
                    GtEvents.logging = false;
                    SoldierGameTests.log("AC-UI-3: %d other-team players -> %d pages of %d, 清空 in the bottom row, last page %d cells, ticking from the last page sets the 首要目标", n, pages, per, last);
                    p.closeContainer();
                    for (String c : crowd) CritFixGameTests.kill(ctx, c);
                    p.getInventory().clearContent();
                    p.getEnderChestInventory().clearContent();
                    CritFixGameTests.kill(ctx, lead);
                    ctx.succeed();
                    phase[0] = 2;
                }
                if (t > 200) throw SoldierGameTests.error(ctx, "AC-UI-3: crowd never spawned");
            } catch (RuntimeException | AssertionError e) {
                GtEvents.logging = false;
                for (String c : crowd) CritFixGameTests.kill(ctx, c);
                p.getInventory().clearContent();
                CritFixGameTests.kill(ctx, lead);
                throw e;
            }
        });
    }

    /** AC-UI-4：几张面板合起来，每种控件恰好出现一处（stance_v3 §7：第 3 行编队五格与首要目标入口也是）；改地形在外层；没有 legacy */
    @GameTest(environment = "fakesoldiers-gametest:ac_ui_4", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_ui_4_controls_once(GameTestHelper ctx) {
        withLeader(ctx, "gt_ui_lead4", p -> {
            StrikePanel.Control[] existing = {
                    StrikePanel.Control.STANCE, StrikePanel.Control.MOVE_AREA, StrikePanel.Control.MOVE_FOLLOW,
                    StrikePanel.Control.MOVE_PATROL, StrikePanel.Control.POSTURE, StrikePanel.Control.PRESET, StrikePanel.Control.INSTANT,
                    StrikePanel.Control.ST_PRIMARY, StrikePanel.Control.CENTRE,
                    StrikePanel.Control.SHAPE, StrikePanel.Control.GATES, StrikePanel.Control.LAYERS, StrikePanel.Control.INTERVAL, StrikePanel.Control.PLACEMENT,
                    StrikePanel.Control.SOLDIERS, StrikePanel.Control.GENERALS, StrikePanel.Control.COMMANDERS, StrikePanel.Control.POSITION,
                    StrikePanel.Control.ARMY_TERRAIN, StrikePanel.Control.REINFORCE, StrikePanel.Control.TOTEM_RECALL,
                    StrikePanel.Control.GATE, StrikePanel.Control.STAGE, StrikePanel.Control.DEPLOY, StrikePanel.Control.WITHDRAW,
                    StrikePanel.Control.STATUS};
            ctx.assertTrue(existing.length > 20, "fixture controls");
            Map<StrikePanel.Control, Integer> places = new EnumMap<>(StrikePanel.Control.class);
            Map<StrikePanel.Control, StrikePanel.View> where = new EnumMap<>(StrikePanel.Control.class);
            for (StrikePanel.View v : StrikePanel.View.values()) {
                StrikePanel.Control[] l = PanelFixtures.layout(v);
                ctx.assertTrue(l.length == v.rows * 9, "layout size " + v);
                StrikePanel.Control prev = null;
                for (StrikePanel.Control c : l) {
                    // 组（选项、队伍行）按组计：一段连续格子算一处
                    boolean group = c == StrikePanel.Control.POSITION || c == StrikePanel.Control.ST_OPTION || c == StrikePanel.Control.TEAM;
                    if (c != null && !(group && c == prev)) {
                        places.merge(c, 1, Integer::sum);
                        where.put(c, v);
                    }
                    prev = c;
                }
            }
            for (StrikePanel.Control c : existing) ctx.assertTrue(places.getOrDefault(c, 0) == 1, "AC-UI-4: " + c + " appears " + places.getOrDefault(c, 0) + " times across the panels");
            // 0.8.1（作者 10-30，AC-DEV-1）：改地形在开发者工具，不在首领面板（legacy 开关随一套大脑 S3 删除）
            ctx.assertTrue(where.get(StrikePanel.Control.ARMY_TERRAIN) == StrikePanel.View.MAIN, "AC-UI-4: the 地形破坏 cell must be on main");
            // 每张面板实际画出来：布局里每个控件格都不是填充玻璃（头像组、队伍行允许空格），名字里没有 legacy
            StrikePanel h = GtFixtures.panel(ctx, p);
            List<String> seen = new ArrayList<>();
            for (StrikePanel.View v : new StrikePanel.View[]{StrikePanel.View.MAIN, StrikePanel.View.PORTAL, StrikePanel.View.ARMY, StrikePanel.View.DEPLOYMENT, StrikePanel.View.STANCE,
                    StrikePanel.View.POSTURE, StrikePanel.View.TEMPLATES}) {
                // 大动作左键进各自的页（panel_rules 守则 3；右键什么都不做，守则 2）
                if (v == StrikePanel.View.PORTAL) h = GtFixtures.click(ctx, p, StrikePanel.Control.GATE, LEFT);
                if (v == StrikePanel.View.ARMY) {
                    h = GtFixtures.click(ctx, p, StrikePanel.Control.BACK, LEFT);
                    h = GtFixtures.click(ctx, p, StrikePanel.Control.STAGE, RIGHT);
                }
                if (v == StrikePanel.View.DEPLOYMENT) {
                    h = GtFixtures.click(ctx, p, StrikePanel.Control.BACK, LEFT);
                    h = GtFixtures.click(ctx, p, StrikePanel.Control.DEPLOY, RIGHT);
                }
                // 编队的属性页（stance_v3 §7）：主面板第 3 行的格进各自的页，返回 = 回主面板
                if (v.top() != null) {
                    h = GtFixtures.click(ctx, p, StrikePanel.Control.BACK, LEFT);
                    h = GtFixtures.click(ctx, p, v == StrikePanel.View.STANCE ? StrikePanel.Control.STANCE : StrikePanel.Control.POSTURE, LEFT);
                }
                if (v == StrikePanel.View.TEMPLATES) h = openTemplates(ctx, p);
                ctx.assertTrue(h.view() == v, "AC-UI-4: expected " + v + ", open " + h.view());
                StrikePanel.Control[] l = PanelFixtures.layout(v);
                for (int i = 0; i < l.length; i++) {
                    String nm = name(h.getSlot(i).getItem());
                    ctx.assertTrue(!nm.toLowerCase(java.util.Locale.ROOT).contains("legacy"), "AC-UI-4: legacy shown in " + v);
                    if (l[i] == null || l[i] == StrikePanel.Control.TEAM) continue;
                    // Spoke 时期没有滞留图腾格（开发者面板没开，作者 11-15）
                    if (v == StrikePanel.View.MAIN && h instanceof StrikePanel sp && PanelFixtures.cells(sp)[i] == null) continue;
                    if (v == StrikePanel.View.DEPLOYMENT) {
                        var settings = StrikeDrafts.draftSettings(p);
                        boolean stealth = settings.transport == StrikeSettings.Transport.STEALTH;
                        if (!stealth && (l[i] == StrikePanel.Control.STEALTH_TARGET || l[i] == StrikePanel.Control.STEALTH_CANCEL
                                || l[i] == StrikePanel.Control.STEALTH_COUNT)) continue;
                        if (stealth && l[i] == StrikePanel.Control.DEPLOY_MODE) continue;
                        if ((stealth || settings.deploy == StrikeSettings.Deploy.SURGE)
                                && (l[i] == StrikePanel.Control.DEPLOY_WAVE || l[i] == StrikePanel.Control.DEPLOY_GAP)) continue;
                    }
                    // 只有一页时翻页格不出现；人物格只排到人物数为止
                    if (l[i] == StrikePanel.Control.TPL_POSITION) continue;
                    ctx.assertTrue(!nm.isBlank(), "AC-UI-4: " + v + " slot " + i + " (" + l[i] + ") renders a filler");
                    seen.add(v + ":" + l[i]);
                }
            }
            SoldierGameTests.log("AC-UI-4: 24 existing controls each placed once (leader / portal / army / developer tool), army terrain on main, legacy in the developer tool; rendered %d control slots", seen.size());
        });
    }

    /**
     * AC-UI-5 / AC-UI-6（作者 10-31 Q10–Q12，stance_v3 §7 改写）：主面板没有首要目标头像、开门中心、翻页；行序按 stance_v3 §7；首要目标经「交战姿态」页、开门中心经「地狱门」页可达；
     * 子面板只有一层；交战姿态格名字写全军交战姿态（不一致时写「不一致」），交战姿态页选值 → 下一步 → 选编队 → 应用到编队
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_ui_5", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void ac_ui_5_flat_main(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        String lead = "gt_ui_lead5", foe = "gt_ui_foe5";
        CritFixGameTests.floor(ctx);
        CritFixGameTests.spawn(ctx, lead, new Vec3(10.5, 1, 12.5), 0);
        CritFixGameTests.spawn(ctx, foe, new Vec3(14.5, 1, 12.5), 0);
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            ServerPlayer p = server.getPlayerList().getPlayerByName(lead), f = server.getPlayerList().getPlayerByName(foe);
            if (p == null || f == null || p.tickCount < 2 || f.tickCount < 2) return;
            done[0] = true;
            LeaderArmy army = LeaderArmy.nul();
            String saved = army.file.json().toString();
            TargetKind kind0 = null;
            try {
                p.getInventory().clearContent();
                ctx.assertTrue(GtFixtures.claim(p, "null", "spoke", "person:SpokeIsHere.null_leader") == null, "claim NULL and equip the leader");
                ItemStack totem = p.getOffhandItem().copy();
                p.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
                p.setItemInHand(InteractionHand.MAIN_HAND, totem);
                kind0 = NullStrike.settings(p).kind;
                ctx.assertTrue(Tokens.carries(p, LeaderArmy.ROOT_KEYED), "AC-UI-5 fixture: leader has no valid Totem of NULL");
                // ① 主面板没有首要目标、开门中心；它们各在一张子页
                StrikePanel.Control[] main = PanelFixtures.layout(StrikePanel.View.MAIN);
                for (StrikePanel.Control c : new StrikePanel.Control[]{StrikePanel.Control.ST_PRIMARY, StrikePanel.Control.CENTRE})
                    ctx.assertTrue(java.util.Arrays.stream(main).noneMatch(x -> x == c), "AC-UI-5 ①: " + c + " still on the main panel");
                ctx.assertTrue(PanelFixtures.home(StrikePanel.Control.ST_PRIMARY) == StrikePanel.View.STANCE, "AC-UI-5 ①: 首要目标 lives in " + PanelFixtures.home(StrikePanel.Control.ST_PRIMARY));
                ctx.assertTrue(PanelFixtures.home(StrikePanel.Control.CENTRE) == StrikePanel.View.PORTAL, "centre selector on the 地狱门 page");
                // ② 行序：stance_v3 §7 主面板（作者 11-07）
                java.util.function.IntFunction<java.util.Set<StrikePanel.Control>> row = r -> {
                    java.util.Set<StrikePanel.Control> set = java.util.EnumSet.noneOf(StrikePanel.Control.class);
                    for (int i = r * 9; i < r * 9 + 9; i++) if (main[i] != null) set.add(main[i]);
                    return set;
                };
                ctx.assertTrue(row.apply(0).equals(java.util.EnumSet.of(StrikePanel.Control.STAGE, StrikePanel.Control.DEPLOY, StrikePanel.Control.RETURN_STAGE, StrikePanel.Control.WITHDRAW,
                                StrikePanel.Control.SQUADS, StrikePanel.Control.STATUS))
                        && main[7] == StrikePanel.Control.SQUADS && main[8] == StrikePanel.Control.STATUS, "AC-UI-5 ②: row 1 " + row.apply(0));
                // 作者 11-12「tnt 矿车排在地狱门右边好了」
                ctx.assertTrue(main[9] == StrikePanel.Control.GATE && main[10] == StrikePanel.Control.TNT && main[11] == StrikePanel.Control.MOB_ORBITAL
                        && main[12] == StrikePanel.Control.CANNON && main[StrikePanel.TOTEM_RECALL_CELL] == StrikePanel.Control.TOTEM_RECALL && row.apply(1).size() == 5,
                        "AC-UI-5 ②: row 2 地狱门 · TNT 矿车轰炸 · 生物轨道炮 · 凋零轨道炮 · 滞留图腾 " + row.apply(1));
                ctx.assertTrue(main[StrikePanel.STANCE_CELL] == StrikePanel.Control.STANCE
                        && main[StrikePanel.POSTURE_CELL] == StrikePanel.Control.POSTURE && main[StrikePanel.PRESET_CELL] == StrikePanel.Control.PRESET
                        && main[StrikePanel.INSTANT_CELL] == StrikePanel.Control.INSTANT && row.apply(3).size() == 4, "row 4 has non-movement squad settings");
                ctx.assertTrue(main[StrikePanel.ENGAGE_CELL] == StrikePanel.Control.ENGAGE && main[StrikePanel.BLOCKS_CELL] == StrikePanel.Control.BLOCKS
                        && main[StrikePanel.TERRAIN_CELL] == StrikePanel.Control.ARMY_TERRAIN && main[StrikePanel.PATROL_CELL] == StrikePanel.Control.PATROL_PARTICLES
                        && row.apply(5).size() == 4, "army settings and patrol particles in row 6");
                ctx.assertTrue(row.apply(4).equals(java.util.EnumSet.copyOf(java.util.List.of(StrikePanel.MOVEMENT_CONTROLS))), "all movement commands occupy row 5");
                // 作者 11-15：第 2、3 行都是技能，编队与信息在第 1 行最右
                ctx.assertTrue(row.apply(2).isEmpty() && main[StrikePanel.SQUADS_CELL] == StrikePanel.Control.SQUADS && main[StrikePanel.INFO_CELL] == StrikePanel.Control.STATUS,
                        "AC-UI-5 ②: row 3 is free for skills; squads and info end row 1 " + row.apply(2));
                // ⑤ 子面板只有一层：不再含主面板的入口格
                for (StrikePanel.View v : new StrikePanel.View[]{StrikePanel.View.PORTAL, StrikePanel.View.ARMY, StrikePanel.View.DEPLOYMENT, StrikePanel.View.STANCE,
                        StrikePanel.View.POSTURE, StrikePanel.View.PRESET, StrikePanel.View.INSTANT})
                    for (StrikePanel.Control c : PanelFixtures.layout(v))
                        ctx.assertTrue(c == null || !java.util.List.of(StrikePanel.Control.GATE, StrikePanel.Control.STAGE, StrikePanel.Control.DEPLOY, StrikePanel.Control.STANCE,
                                StrikePanel.Control.POSTURE).contains(c), "AC-UI-5 ⑤: " + v + " holds " + c);

                GtEvents.logging = true;
                GtEvents.notifyLogging = true;
                // ③ 首要目标（作者 11-08 晚）：交战姿态页 → 首要目标头像页勾对方（只打勾、不发命令）→「下一步：选编队」→ 全选 → 应用 = 1 条分发 → 回主面板
                LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(p), new LeaderDispatcher.Action("null", "target", List.of("clear"), "all"));
                GtEvents.LOG.clear();
                LeaderChoices heads = openPrimary(ctx, p);
                int fi = headCell(heads, foe);
                ctx.assertTrue(fi >= 0, "AC-UI-5 ③: target head not shown: " + fi);
                int bar0 = GtEvents.notifications.size();
                heads.clicked(fi, LEFT, ClickType.PICKUP, p);
                ctx.assertTrue(GtEvents.LOG.isEmpty() && army.primaryPick.primary(Squad.POOL_SOLDIER).isEmpty() && p.containerMenu == heads
                        && name(heads.getSlot(fi).getItem()).equals("✔ " + foe), "AC-UI-5 ③: ticking a head must not order yet " + GtEvents.LOG);
                heads.clicked(heads.confirmSlot(), LEFT, ClickType.PICKUP, p);
                StrikePanel h;
                ctx.assertTrue(p.containerMenu instanceof SquadPanel sp && PanelFixtures.mode(sp) == SquadPanel.Mode.PICK
                        && name(sp.getSlot(SquadPanel.CONFIRM).getItem()).startsWith(PanelFlow.APPLY) && GtEvents.LOG.isEmpty(), "AC-UI-5 ③: 下一步 opens the squad picker: " + p.containerMenu);
                through(p);
                ctx.assertTrue(GtEvents.LOG.equals(List.of("null target set " + f.getStringUUID() + " @all")), "AC-UI-5 ③: apply log " + GtEvents.LOG);
                h = GtFixtures.panel(ctx, p);
                ctx.assertTrue(army.primaryPick.primary(Squad.POOL_SOLDIER).contains(f.getUUID()) && h.view() == StrikePanel.View.MAIN && GtEvents.notifications.size() > bar0,
                        "AC-UI-5 ③: primary " + army.primaryPick.primary(Squad.POOL_SOLDIER) + " view " + h.view() + " bar " + GtEvents.notifications.subList(bar0, GtEvents.notifications.size()));
                heads = openPrimary(ctx, p);
                ctx.assertTrue(name(heads.getSlot(headCell(heads, foe)).getItem()).equals("✔ " + foe), "AC-UI-5 ③: the page reopens with the real 首要目标 ticked");
                // 返回一律回上一级、不记：头像页 → 交战姿态页 → 主面板
                heads.clicked(heads.backSlot(), LEFT, ClickType.PICKUP, p);
                ctx.assertTrue(GtFixtures.panel(ctx, p).view() == StrikePanel.View.STANCE, "AC-UI-5 ③: heads back went to " + p.containerMenu);
                h = GtFixtures.click(ctx, p, StrikePanel.Control.BACK, LEFT);
                ctx.assertTrue(h.view() == StrikePanel.View.MAIN, "AC-UI-5 ③: back went to " + h.view());
                LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(p), new LeaderDispatcher.Action("null", "target", List.of("clear"), "all"));
                // ④ 地狱门页里的开门中心（守则 3、6：只改草稿，不发命令；返回丢掉草稿）
                h = GtFixtures.click(ctx, p, StrikePanel.Control.GATE, LEFT);
                GtEvents.LOG.clear();
                h = choose(ctx, p, StrikePanel.Control.CENTRE, 1);
                ctx.assertTrue(StrikeDrafts.draftSettings(p).kind == TargetKind.CROSSHAIR && GtEvents.LOG.isEmpty() && h.view() == StrikePanel.View.PORTAL,
                        "AC-UI-5 ④: crosshair " + StrikeDrafts.draftSettings(p).kind + " " + GtEvents.LOG);
                h = choose(ctx, p, StrikePanel.Control.CENTRE, 0);
                ctx.assertTrue(StrikeDrafts.draftSettings(p).kind == TargetKind.SELF && GtEvents.LOG.isEmpty(), "AC-UI-5 ④: self " + StrikeDrafts.draftSettings(p).kind + " " + GtEvents.LOG);
                ctx.assertTrue(NullStrike.settings(p).kind == kind0, "AC-UI-5 ④: real centre changed before 开门");
                h = GtFixtures.click(ctx, p, StrikePanel.Control.BACK, LEFT);
                ctx.assertTrue(h.view() == StrikePanel.View.MAIN, "AC-UI-5 ④: back went to " + h.view());
                // ② 驻扎、自由活动没有原地版：选编队后「下一步：在世界中点目的地」= 进选点状态、无分发
                for (String order : new String[]{"hold", "free"}) {
                    StrikePanel.open(p);
                    GtEvents.LOG.clear();
                    movePicker(p, order);
                    ctx.assertTrue(p.containerMenu instanceof SquadPanel sp && name(sp.getSlot(SquadPanel.CONFIRM).getItem()).startsWith(PanelFlow.NEXT_DEST),
                            "AC-UI-5 ②: " + order + " squad picker ends in " + PanelFlow.NEXT_DEST + ": " + p.containerMenu);
                    through(p);
                    ctx.assertTrue(GtEvents.LOG.isEmpty() && OrderFixtures.pick(p) != null, "AC-UI-5 ②: " + order + " dispatched " + GtEvents.LOG + " pick " + OrderFixtures.pick(p));
                    LeaderClick.cancelPick(p, "gt");
                }

                // AC-UI-6 交战姿态格（没有兵：按全部编队算）：名字写全军交战姿态、图标随之换
                // @all 那组编队 = 本阵营实有的编队（2fd400c7 起不含退役槽位与别的阵营的人物队），面板「没有兵按全部编队」用同一组
                List<Squad> all = SquadSelectors.squadSet(army.faction, SquadSelectors.ALL_SQUADS).stream().map(n -> army.squads[n]).toList();
                for (Squad sq : all) army.stance(java.util.List.of(sq), "active");
                StrikePanel.open(p);
                h = GtFixtures.panel(ctx, p);
                ItemStack st = at(h, StrikePanel.Control.STANCE);
                ctx.assertTrue(stanceShows(st, "主动交战") && st.is(net.minecraft.world.item.Items.IRON_SWORD), "AC-UI-6: all active shows " + name(st) + " " + st);
                GtEvents.LOG.clear();
                h = stance(ctx, p, "passive");
                st = at(h, StrikePanel.Control.STANCE);
                boolean allPassive = all.stream().allMatch(sq -> sq.state.stance().equals("passive"));
                ctx.assertTrue(allPassive && stanceShows(st, "被动交战") && st.is(net.minecraft.world.item.Items.SHIELD)
                        && GtEvents.LOG.equals(List.of("null stance passive @all")), "AC-UI-6: to passive " + name(st) + " " + GtEvents.LOG);
                // stance_v3 §2：三档 主动 · 被动 · 停火
                h = stance(ctx, p, "ceasefire");
                ctx.assertTrue(all.stream().allMatch(sq -> sq.state.stance().equals("ceasefire")) && stanceShows(at(h, StrikePanel.Control.STANCE), "停火"),
                        "AC-UI-6: to ceasefire " + name(at(h, StrikePanel.Control.STANCE)));
                h = stance(ctx, p, "active");
                ctx.assertTrue(all.stream().allMatch(sq -> sq.state.stance().equals("active")), "AC-UI-6: back to active");
                // 「不一致」按面板同一口径（有成员的编队；都没成员按 @all 那组）：同服其他测试的兵会让部分编队有成员，改的编队必须在这一口径里
                var counted = java.util.Arrays.stream(army.squads).filter(sq -> !army.membersOf(p.level().getServer(), sq.no).isEmpty()).toList();
                if (counted.isEmpty()) counted = all;
                ctx.assertTrue(counted.size() >= 2, "AC-UI-6: mixed needs two counted squads, have " + counted.size());
                army.stance(java.util.List.of(counted.get(counted.size() - 1)), "passive");
                StrikePanel.open(p);
                h = GtFixtures.panel(ctx, p);
                ctx.assertTrue(stanceShows(at(h, StrikePanel.Control.STANCE), "不一致"), "AC-UI-6: mixed shows " + name(at(h, StrikePanel.Control.STANCE)) + " counted " + counted.size());
                GtEvents.LOG.clear();
                h = stance(ctx, p, "active");
                ctx.assertTrue(all.stream().allMatch(sq -> sq.state.stance().equals("active")) && GtEvents.LOG.stream().anyMatch(l -> l.contains("stance active")), "AC-UI-6: mixed → active " + GtEvents.LOG);
                SoldierGameTests.log("AC-UI-5: main panel rows per stance_v3 §7, 首要目标 and gate centre reached through one-level sub-pages (tick + 确定（返回）); AC-UI-6: 交战姿态 active -> passive -> ceasefire -> active, mixed -> active");
                p.closeContainer();
            } finally {
                GtEvents.logging = false;
                GtEvents.notifyLogging = false;
                army.file.read(com.google.gson.JsonParser.parseString(saved).getAsJsonObject());
                if (kind0 != null) NullStrike.settings(p).kind = kind0;
                p.getInventory().clearContent();
                p.getEnderChestInventory().clearContent();
                CritFixGameTests.kill(ctx, lead);
                CritFixGameTests.kill(ctx, foe);
            }
            ctx.succeed();
        });
    }

    // ---------------- 0.8.0 part 9 易用性包（docs/AC.md §16c，AC-UX-*） ----------------

    private static CommandGameTests.Run cmd(ServerPlayer p, String c) {
        MinecraftServer server = p.level().getServer();
        return CommandGameTests.run(server.createCommandSourceStack().withLevel(p.level()).withEntity(p).withPosition(p.position()), c);
    }

    /** 逐格检查的页（panel_rules 守则 10：6 行，编队的属性页按内容定行数，stance_v3 §7；「设置存档」页已删） */
    private static final StrikePanel.View[] VIEWS = {StrikePanel.View.MAIN, StrikePanel.View.PORTAL, StrikePanel.View.ARMY, StrikePanel.View.DEPLOYMENT,
            StrikePanel.View.TEMPLATES, StrikePanel.View.DEV, StrikePanel.View.DIFFICULTY, StrikePanel.View.EXPLOSION, StrikePanel.View.STANCE, StrikePanel.View.POSTURE,
            StrikePanel.View.CANNON, StrikePanel.View.BOSS_BLOCKS};
    // 预设 / 即时指令只有一个选项时不出选项页（R4′，作者 11-08）：主面板格直接进选编队页，不在逐格检查里

    /** 按玩家点的路径进到这一页（大动作 / 入口格左键；编队的属性页 = 主面板第 3 行的格） */
    private static StrikePanel reach(GameTestHelper ctx, ServerPlayer p, StrikePanel.View v) {
        if (v.dev()) StrikePanel.openDev(p);
        else StrikePanel.open(p);
        StrikePanel h = GtFixtures.panel(ctx, p);
        return switch (v) {
            case PORTAL -> GtFixtures.click(ctx, p, StrikePanel.Control.GATE, LEFT);
            case ARMY -> GtFixtures.click(ctx, p, StrikePanel.Control.STAGE, RIGHT);
            case DEPLOYMENT -> GtFixtures.click(ctx, p, StrikePanel.Control.DEPLOY, RIGHT);
            case CANNON -> GtFixtures.click(ctx, p, StrikePanel.Control.CANNON, RIGHT);
            case TEMPLATES -> openTemplates(ctx, p);
            case DIFFICULTY -> GtFixtures.click(ctx, p, StrikePanel.Control.DIFFICULTY, LEFT);
            case EXPLOSION -> GtFixtures.click(ctx, p, StrikePanel.Control.EXPLOSION, LEFT);
            case BOSS_BLOCKS -> GtFixtures.click(ctx, p, StrikePanel.Control.BOSS_BLOCKS, LEFT);
            case STANCE -> GtFixtures.click(ctx, p, StrikePanel.Control.STANCE, LEFT);
            case POSTURE -> GtFixtures.click(ctx, p, StrikePanel.Control.POSTURE, LEFT);
            default -> h;
        };
    }

    private static String state(ServerPlayer p) {
        return StrikeStore.toJson(NullStrike.settings(p)) + "|" + NullArmy.formation + "|" + LeaderArmy.nul().terrain + "|" + io.github.noncontextual.playerecho.brain.data.Difficulty.current();
    }

    /**
     * AC-UX-1.2 / 1.3 / 1.7 / 2.1 / 2.2 / 2.3 / 4.1 / 4.2：难度按钮与子面板、命令与面板同源、五张面板每格的说明三行、
     * 当前 / 默认取实时值、说明里的命令与点击同结果、存档槽保存 / 载入 / 覆盖。结束时恢复测试前的设置
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_ux_panel", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void ac_ux_panel(GameTestHelper ctx) {
        withLeader(ctx, "gt_ux_panel", p -> {
            StrikeSettings before = StrikeStore.fromJson(StrikeStore.toJson(NullStrike.settings(p)));
            Formation f0 = NullArmy.formation;
            boolean terr0 = LeaderArmy.nul().terrain;
            var diff0 = io.github.noncontextual.playerecho.brain.data.Difficulty.current();
            MinecraftServer server = p.level().getServer();
            var opEntry = new net.minecraft.server.players.NameAndId(p.getGameProfile());
            try {
                // 0.8.1：难度 / 存档槽在开发者工具（管理员）
                server.getPlayerList().op(opEntry, java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER), java.util.Optional.empty());
                StrikePanel.openDev(p);
                // AC-UX-1.2 / 1.3（panel_rules 守则 1、8 改写）：开发者工具的难度格只进难度页（原来左键循环、右键详情，一格两件事）；
                // 难度页五个预设原来点了没反应，现在左键 = 设成这一档（立即生效、留在本页，17 难度）
                io.github.noncontextual.playerecho.brain.data.Difficulty.set(io.github.noncontextual.playerecho.brain.data.Difficulty.Preset.VETERAN);
                StrikePanel h = GtFixtures.panel(ctx, p);
                h = GtFixtures.click(ctx, p, StrikePanel.Control.DIFFICULTY, RIGHT);
                ctx.assertTrue(h.view() == StrikePanel.View.DEV && io.github.noncontextual.playerecho.brain.data.Difficulty.current().id.equals("veteran"), "AC-UX-1.3: right-click on an entry cell does nothing (守则 2)");
                h = GtFixtures.click(ctx, p, StrikePanel.Control.DIFFICULTY, LEFT);
                ctx.assertTrue(h.view() == StrikePanel.View.DIFFICULTY && h.getRowCount() == 6, "AC-UX-1.3: difficulty cell opened " + h.view());
                var presets = io.github.noncontextual.playerecho.brain.data.Difficulty.Preset.values();
                for (int i = presets.length - 1; i >= 0; i--) {
                    h = GtFixtures.click(ctx, p, i, LEFT, false);
                    var cur = io.github.noncontextual.playerecho.brain.data.Difficulty.current();
                    ctx.assertTrue(cur == presets[i] && h.view() == StrikePanel.View.DIFFICULTY, "AC-UX-1.2: preset " + i + " gave " + cur.id + " on " + h.view());
                    ctx.assertTrue(DevFixtures.uxJson().get("difficulty").getAsString().equals(cur.id), "AC-UX-1.2: ux json " + DevFixtures.uxJson());
                    ctx.assertTrue(name(h.getSlot(i).getItem()).startsWith("✔ "), "AC-UX-1.2: chosen preset not marked: " + name(h.getSlot(i).getItem()));
                }
                h = GtFixtures.click(ctx, p, PanelFixtures.slot(StrikePanel.View.DIFFICULTY, StrikePanel.Control.BACK), LEFT, false);
                ctx.assertTrue(h.view() == StrikePanel.View.DEV, "AC-UX-1.3: back went to " + h.view());
                ctx.assertTrue(name(at(h, StrikePanel.Control.DIFFICULTY)).equals("难度")
                        && io.github.noncontextual.playerecho.brain.data.Difficulty.current().label.equals(LoreAsserts.current(at(h, StrikePanel.Control.DIFFICULTY))),
                        "AC-UX-1.2: button shows " + LoreAsserts.dump(at(h, StrikePanel.Control.DIFFICULTY)));
                // AC-UX-1.7
                cmd(p, "playerecho config difficulty elite");
                String viaCmd = DevFixtures.uxJson().toString();
                io.github.noncontextual.playerecho.brain.data.Difficulty.set(io.github.noncontextual.playerecho.brain.data.Difficulty.Preset.VETERAN);
                h = GtFixtures.click(ctx, p, StrikePanel.Control.DIFFICULTY, LEFT);
                h = GtFixtures.click(ctx, p, io.github.noncontextual.playerecho.brain.data.Difficulty.Preset.ELITE.ordinal(), LEFT, false);
                ctx.assertTrue(viaCmd.equals(DevFixtures.uxJson().toString()), "AC-UX-1.7: command " + viaCmd + " vs panel " + DevFixtures.uxJson());

                // AC-UX-2.1：五张面板逐格
                int cells = 0;
                for (StrikePanel.View v : VIEWS) {
                    h = reach(ctx, p, v);
                    ctx.assertTrue(h.view() == v, "AC-UX-2.1: expected " + v + " open " + h.view());
                    StrikePanel.Control[] l = v == StrikePanel.View.ARMY
                            ? StrikePanel.genLayout(List.of(new StrikePanel.Section(LeaderArmy.nul(), 0)), p) : PanelFixtures.layout(v);
                    for (int i = 0; i < l.length; i++) {
                        ItemStack st = h.getSlot(i).getItem();
                        if (st.is(net.minecraft.world.item.Items.BLACK_STAINED_GLASS_PANE)) continue;
                        cells++;
                        String lo = LoreAsserts.text(st);
                        ctx.assertTrue(!lo.contains("命令："), "AC-UX-2.1: " + v + " slot " + i + " (" + l[i] + ") still shows a 命令 line (owner 10-30): " + lo);
                        var spec = l[i] == null ? null : PanelSpec.table(v).get(l[i]);
                        if (spec != null && spec.current() != null)
                            checkDisplayedValue(ctx, p, h, l[i], i);
                    }
                }
                StrikePanel.open(p);
                // AC-UX-2.2（地狱门页的草稿从当前设置读入）
                cmd(p, "playerecho dev as null config gates 11");
                h = GtFixtures.click(ctx, p, StrikePanel.Control.GATE, LEFT);
                String gl = LoreAsserts.text(at(h, StrikePanel.Control.GATES));
                ctx.assertTrue(name(at(h, StrikePanel.Control.GATES)).equals("门数") && "11 座".equals(LoreAsserts.current(at(h, StrikePanel.Control.GATES)))
                        && gl.contains("默认值为 " + new StrikeSettings().gates), "AC-UX-2.2: gates lore " + LoreAsserts.dump(at(h, StrikePanel.Control.GATES)));
                // AC-UX-2.3：点一次 → 记录设置值 → 反向点回去 → 执行命令 → 值相同。
                // 设置 + 确认页（地狱门、生成，panel_rules 守则 3、6）上点击只改草稿：比的是「点击后的草稿值」与「执行命令后的真实设置」
                for (StrikePanel.Control c : new StrikePanel.Control[]{StrikePanel.Control.GATES, StrikePanel.Control.SOLDIERS}) {
                    StrikePanel.open(p);
                    h = c == StrikePanel.Control.GATES ? GtFixtures.click(ctx, p, StrikePanel.Control.GATE, LEFT) : GtFixtures.click(ctx, p, StrikePanel.Control.STAGE, RIGHT);
                    h = GtFixtures.click(ctx, p, c, LEFT);
                    java.util.function.ToIntFunction<StrikeSettings> field = c == StrikePanel.Control.GATES ? s -> s.gates : s -> s.count(TroopFixture.SOLDIER.bot);
                    int after = field.applyAsInt(StrikeDrafts.draftSettings(p));
                    String command = "pecho config " + (c == StrikePanel.Control.GATES ? "gates " : "soldiers ") + after;
                    ctx.assertTrue(command != null && after != field.applyAsInt(NullStrike.settings(p)), "AC-UX-2.3: " + c + " no command / draft not changed: " + command);
                    h = GtFixtures.click(ctx, p, c, RIGHT);
                    ctx.assertTrue(field.applyAsInt(StrikeDrafts.draftSettings(p)) != after, "AC-UX-2.3: " + c + " reverse click did not change the draft");
                    cmd(p, command);
                    ctx.assertTrue(field.applyAsInt(NullStrike.settings(p)) == after, "AC-UX-2.3: " + c + " command '" + command + "' gives " + field.applyAsInt(NullStrike.settings(p)) + " vs click " + after);
                }
                {
                    var army = LeaderArmy.nul();
                    boolean defaultTerrain = army.terrain;
                    var beforeDig = new java.util.HashMap<>(army.squadDig);
                    var beforePlace = new java.util.HashMap<>(army.squadPlace);
                    try {
                        LeaderPanelGameTests.terrainFlow(ctx, p, !defaultTerrain, -1);
                        ctx.assertTrue(army.terrain == defaultTerrain, "AC-UX-2.3: 全选 preserves the army terrain default");
                        for (int n : SquadPanel.list(army, SquadOps.roster(army)))
                            ctx.assertTrue(army.digAllowed(n) != defaultTerrain && army.placeAllowed(n) != defaultTerrain,
                                    "AC-UX-2.3: 全选 sets the existing squad's digging and placement: " + n);
                    } finally {
                        army.squadDig.clear(); army.squadDig.putAll(beforeDig);
                        army.squadPlace.clear(); army.squadPlace.putAll(beforePlace);
                    }
                    // 难度：难度页预设格（DIFF_PICK 每格登记自己那一档的命令）
                    StrikePanel.openDev(p);
                    h = GtFixtures.click(ctx, p, StrikePanel.Control.DIFFICULTY, LEFT);
                    int elite = io.github.noncontextual.playerecho.brain.data.Difficulty.Preset.ELITE.ordinal();
                    h = GtFixtures.click(ctx, p, elite, LEFT, false);
                    String after = state(p);
                    String command = "pecho config difficulty elite";
                    h = GtFixtures.click(ctx, p, 0, LEFT, false);
                    ctx.assertTrue(!state(p).equals(after), "AC-UX-2.3: difficulty other preset did not change the state");
                    cmd(p, command);
                    ctx.assertTrue(state(p).equals(after), "AC-UX-2.3: difficulty command '" + command + "' gives " + state(p) + " vs click " + after);
                }
                StrikePanel.openDev(p);
                h = GtFixtures.panel(ctx, p);

                // AC-UX-4.1 / 4.2：「设置存档」页进不去、按守则 8 删掉（panel_rules 实现说明）；存档槽保存 / 载入 / 覆盖改用命令验
                for (int k = 1; k <= 3; k++) {
                    var root = WorldState.root();
                    if (root.has(UxSettings.SLOTS) && root.getAsJsonObject(UxSettings.SLOTS).has(p.getUUID().toString()))
                        root.getAsJsonObject(UxSettings.SLOTS).getAsJsonObject(p.getUUID().toString()).remove(String.valueOf(k));
                }
                cmd(p, "playerecho dev as null config gates 5");
                cmd(p, "playerecho dev as null config soldiers 9");
                cmd(p, "playerecho config difficulty elite");
                String a = state(p);
                cmd(p, "playerecho config slot save 1 gt");
                ctx.assertTrue(UxSettings.slot(WorldState.root(), p.getUUID(), 1) != null, "AC-UX-4.2: slot save did not save");
                cmd(p, "playerecho dev as null config gates 3");
                cmd(p, "playerecho dev as null config soldiers 2");
                cmd(p, "playerecho config difficulty recruit");
                String b = state(p);
                cmd(p, "playerecho config slot load 1");
                ctx.assertTrue(state(p).equals(a), "AC-UX-4.1: load gives " + state(p) + " vs saved " + a);
                ctx.assertTrue(UxSettings.summary(UxSettings.slot(WorldState.root(), p.getUUID(), 1)).contains("5 门"), "AC-UX-4.2: load overwrote the slot");
                cmd(p, "playerecho dev as null config gates 3");
                cmd(p, "playerecho config slot save 1 gt");
                ctx.assertTrue(UxSettings.summary(UxSettings.slot(WorldState.root(), p.getUUID(), 1)).contains("3 门"), "AC-UX-4.2: save did not overwrite");
                SoldierGameTests.log("AC-UX panel: difficulty cycle / sub-panel / command parity ok; tooltip cells checked %d; gates lore %s; slots ok (a=%s b=%s)", cells,
                        gl.replace('\n', '|'), a, b);
            } finally {
                DeploymentFixtures.replaceSettings(p, before);
                NullArmy.formation = f0;
                LeaderArmy.nul().terrain = terr0;
                LeaderArmy.nul().squadTerrain.clear();
                UxSettings.setDifficulty(diff0);
                server.getPlayerList().deop(opEntry);
            }
        });
    }

    /**
     * AC-UX-3.1 / 3.2 / 3.4：探针换成可控值。60 ms 持续 4 s 仍不暂停、第 5 s 暂停（暂停时行动照常推进、只拒新生成，见 ac_ux_mspt_gate）；40 ms 持续 10 s 仍暂停；30 ms 持续 5 s 恢复；关掉保护后 200 ms 持续 10 s 不暂停
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_ux_mspt", structure = "fakesoldiers-gametest:arena", maxTicks = 1400)
    public void ac_ux_mspt(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        double[] probe = {10};
        MsptGuard.probe = () -> probe[0];
        MsptGuard.STATE.reset();
        MsptGuard.STATE.enabled = true;
        long[] t0 = {-1};
        boolean[] throttledAt4 = {false}, throttledAt5 = {false}, held = {false}, recovered = {false};
        int[] units = {-1};
        ctx.failIfEver(() -> {
            if (t0[0] < 0) t0[0] = server.getTickCount() - Math.floorMod(server.getTickCount(), MsptGuard.SAMPLE_EVERY);
            long s = (server.getTickCount() - t0[0]) / 20;
            if (s < 1) probe[0] = 10;
            else if (s <= 6) probe[0] = 60;
            else if (s <= 16) probe[0] = 40;
            else if (s <= 22) probe[0] = 30;
            else probe[0] = 200;
            if (s == 4 && server.getTickCount() % 20 == 10) throttledAt4[0] = MsptGuard.throttled();
            if (s == 6 && server.getTickCount() % 20 == 10) {
                throttledAt5[0] = MsptGuard.throttled();
                units[0] = NullArmy.count();
            }
            if (s == 16 && server.getTickCount() % 20 == 10) held[0] = MsptGuard.throttled();
            if (s == 22 && server.getTickCount() % 20 == 10) {
                recovered[0] = !MsptGuard.throttled();
                cmdServer(ctx, "playerecho config mspt off");
            }
            if (s >= 34) {
                boolean offOk = !MsptGuard.throttled();
                MsptGuard.probe = null;
                cmdServer(ctx, "playerecho config mspt on");
                SoldierGameTests.log("AC-UX-3 mspt: at4s=%s at6s=%s (units %d) hold40=%s recovered30=%s off200=%s", throttledAt4[0], throttledAt5[0], units[0], held[0], recovered[0], offOk);
                ctx.assertTrue(!throttledAt4[0], "AC-UX-3.1: throttled after 4 s");
                ctx.assertTrue(throttledAt5[0], "AC-UX-3.1: not throttled after 5+ s at 60 ms");
                ctx.assertTrue(held[0], "AC-UX-3.2: 40 ms released the throttle");
                ctx.assertTrue(recovered[0], "AC-UX-3.2: 30 ms for 5 s did not recover");
                ctx.assertTrue(offOk, "AC-UX-3.4: mspt off still throttles at 200 ms");
                ctx.succeed();
            }
        });
    }

    /**
     * AC-UX-3.1 后半（11-07 改，AC-SCALE-MSPT-1：只停新生成）：开着门、场上有兵时探针 60 ms 持续 5 s → 暂停；之后 100 tick 行动照常推进
     * （StrikeJob.ticked 增加 ≥ 90）、在场兵数不减、「生成」被拒且兵数不增；探针回 10 ms 5 s 恢复后「生成」不再因保护被拒
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_ux_mspt_gate", structure = "fakesoldiers-gametest:arena", maxTicks = 1200)
    public void ac_ux_mspt_gate(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        String name = "gt_ux_mspt";
        CritFixGameTests.floor(ctx);
        CritFixGameTests.spawn(ctx, name, new Vec3(10.5, 1, 12.5), 0);
        double[] probe = {10};
        int[] phase = {0}, mark = {0}, ticked0 = {0}, units0 = {0}, minUnits = {Integer.MAX_VALUE}, cap0 = {UnitCap.get()};
        boolean[] advanced = {false};
        ctx.failIfEver(() -> {
            ServerPlayer p = server.getPlayerList().getPlayerByName(name);
            if (p == null || p.tickCount < 2) return;
            switch (phase[0]) {
                case 0 -> {
                    Dismissal.dismissAll(server);
                    MsptGuard.probe = () -> probe[0];
                    MsptGuard.STATE.reset();
                    MsptGuard.STATE.enabled = true;
                    UnitCap.set(UnitCap.MAX);
                    SoldierGameTests.log("AC-UX-3.1 gate: demo %s", cmd(p, "playerecho demo").out().strings());
                    mark[0] = server.getTickCount();
                    phase[0] = 1;
                }
                case 1 -> {
                    // 等门开着、场上至少 3 名
                    if (NullStrike.job != null && NullArmy.count() >= 3) {
                        probe[0] = 60;
                        mark[0] = server.getTickCount();
                        phase[0] = 2;
                    } else if (server.getTickCount() - mark[0] > 400) {
                        ctx.assertTrue(false, "AC-UX-3.1: no open gate with >= 3 units after 400 ticks (job=" + (NullStrike.job != null) + ", units=" + NullArmy.count() + ")");
                    }
                }
                case 2 -> {
                    if (MsptGuard.throttled()) {
                        ticked0[0] = NullStrike.job == null ? -1 : NullStrike.job.ticked;
                        units0[0] = NullArmy.count();
                        mark[0] = server.getTickCount();
                        phase[0] = 3;
                    } else if (server.getTickCount() - mark[0] > 200) ctx.assertTrue(false, "AC-UX-3.1: 60 ms for 10 s did not throttle");
                }
                case 3 -> {
                    minUnits[0] = Math.min(minUnits[0], NullArmy.count());
                    if (server.getTickCount() - mark[0] >= 100) {
                        int t = NullStrike.job == null ? -2 : NullStrike.job.ticked;
                        SoldierGameTests.log("AC-UX-3.1 gate: throttled 100 ticks: job ticked %d -> %d, units %d -> min %d", ticked0[0], t, units0[0], minUnits[0]);
                        ctx.assertTrue(ticked0[0] >= 0 && t - ticked0[0] >= 90, "AC-UX-3.1: strike job must keep advancing while throttled " + ticked0[0] + " -> " + t);
                        ctx.assertTrue(minUnits[0] >= units0[0], "AC-UX-3.1: unit count dropped while throttled " + units0[0] + " -> " + minUnits[0]);
                        int before = NullArmy.count();
                        String refused = GenerationDraft.stage(p);
                        ctx.assertTrue(refused.contains("暂停生成") && NullArmy.count() == before, "AC-UX-3.1: generation must be refused while throttled: " + refused);
                        probe[0] = 10;
                        mark[0] = server.getTickCount();
                        phase[0] = 4;
                    }
                }
                case 4 -> {
                    if (!MsptGuard.throttled() && !GenerationDraft.stage(p).contains("暂停生成")) advanced[0] = true;
                    if (advanced[0] || server.getTickCount() - mark[0] > 200) {
                        SoldierGameTests.log("AC-UX-3.1 gate: after recovery generation allowed=%s", advanced[0]);
                        MsptGuard.probe = null;
                        DeploymentFixtures.abort();
                        Dismissal.dismissAll(server);
                        cmd(p, "playerecho demo restore");
                        UnitCap.set(cap0[0]);
                        CritFixGameTests.kill(ctx, name);
                        ctx.assertTrue(advanced[0], "AC-UX-3.1: generation still refused after recovery");
                        ctx.succeed();
                        phase[0] = 5;
                    }
                }
                default -> {}
            }
        });
    }

    private static void cmdServer(GameTestHelper ctx, String c) {
        CommandGameTests.run(ctx, c);
    }

    /**
     * AC-UX-5.1 / 5.2 / 5.3：上限余量不足时 demo 被拒且设置不变；放开上限后 demo：300 tick 内门开着（1 座）、NULL 7 名、难度新兵、改地形关；
     * demo restore 后打击设置、阵型、难度、改地形回到演示前
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_ux_demo", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void ac_ux_demo(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        var oldDig = new java.util.TreeMap<>(LeaderArmy.nul().squadDig);
        var oldPlace = new java.util.TreeMap<>(LeaderArmy.nul().squadPlace);
        String name = "gt_ux_demo";
        CritFixGameTests.floor(ctx);
        CritFixGameTests.spawn(ctx, name, new Vec3(10.5, 1, 12.5), 0);
        int[] phase = {0}, startTick = {0}, cap0 = {UnitCap.get()};
        String[] before = {null};
        ctx.failIfEver(() -> {
            ServerPlayer p = server.getPlayerList().getPlayerByName(name);
            if (p == null || p.tickCount < 2) return;
            switch (phase[0]) {
                case 0 -> {
                    Dismissal.dismissAll(server);
                    LeaderArmy.nul().squadDig.put(1,false); LeaderArmy.nul().squadPlace.put(1,true);
                    before[0] = state(p);
                    UnitCap.set(5);
                    var r = cmd(p, "playerecho demo");
                    ctx.assertTrue(state(p).equals(before[0]) && NullStrike.job == null, "AC-UX-5.3: refused demo changed settings / opened a gate: " + r.out().strings());
                    ctx.assertTrue(String.join(" ", r.out().strings()).contains("余量"), "AC-UX-5.3: no reason given: " + r.out().strings());
                    UnitCap.set(UnitCap.MAX);
                    var ok = cmd(p, "playerecho demo");
                    SoldierGameTests.log("AC-UX-5 demo: %s", ok.out().strings());
                    startTick[0] = server.getTickCount();
                    phase[0] = 1;
                }
                case 1 -> {
                    int n = NullArmy.count();
                    if (n >= UxOps.DEMO_UNITS && NullStrike.job != null || server.getTickCount() - startTick[0] > 300) {
                        SoldierGameTests.log("AC-UX-5.1 demo after %d ticks: job=%s gates=%d units=%d difficulty=%s terrain=%s",
                                server.getTickCount() - startTick[0], NullStrike.job != null, NullStrike.settings(p).gates, n,
                                io.github.noncontextual.playerecho.brain.data.Difficulty.current().id, LeaderArmy.nul().terrain);
                        ctx.assertTrue(NullStrike.job != null && NullStrike.settings(p).gates == 1, "AC-UX-5.1: gate not open / gates != 1");
                        ctx.assertTrue(n == UxOps.DEMO_UNITS, "AC-UX-5.1: NULL count " + n + " != 7");
                        ctx.assertTrue(io.github.noncontextual.playerecho.brain.data.Difficulty.current() == io.github.noncontextual.playerecho.brain.data.Difficulty.Preset.RECRUIT, "AC-UX-5.1: difficulty not recruit");
                        ctx.assertTrue(!LeaderArmy.nul().terrain, "AC-UX-5.1: terrain still on");
                        ctx.assertTrue(LeaderArmy.nul().squadDig.isEmpty() && LeaderArmy.nul().squadPlace.isEmpty(), "demo must disable independent placement overrides too");
                        DeploymentFixtures.abort();
                        Dismissal.dismissAll(server);
                        cmd(p, "playerecho demo restore");
                        ctx.assertTrue(state(p).equals(before[0]), "AC-UX-5.2: restore gives " + state(p) + " vs " + before[0]);
                        ctx.assertTrue(!LeaderArmy.nul().digAllowed(1) && LeaderArmy.nul().placeAllowed(1), "restore both independent permission tables from the demo backup");
                        LeaderArmy.nul().squadDig.clear(); LeaderArmy.nul().squadDig.putAll(oldDig);
                        LeaderArmy.nul().squadPlace.clear(); LeaderArmy.nul().squadPlace.putAll(oldPlace);
                        UnitCap.set(cap0[0]);
                        CritFixGameTests.kill(ctx, name);
                        ctx.succeed();
                        phase[0] = 2;
                    }
                }
                default -> {}
            }
        });
    }

    // ---------------- 按钮提示清单与去重（作者 10-30，AC-UX-2.4） ----------------

    /** 一个格子的提示：名字 + 说明各行 */
    static List<String> tooltip(ItemStack s) {
        List<String> out = new ArrayList<>();
        out.add(name(s));
        var l = LoreAsserts.raw(s);
        if (l != null) for (Component t : l.lines()) out.add(t.getString());
        return out;
    }

    /** 比较用：去掉空白与分隔符，全角 / 半角减号统一 */
    private static String norm(String line) {
        return line.replace('−', '-').replaceAll("[\\s，,·、。：:（）()]", "");
    }

    /** AC-UX-2.4 的问题清单：说明有"命令："行、两行归一后相同、点击说明分成几行时某行又挤了几条（·）、当前值同时写在名字里 */
    static List<String> tooltipProblems(List<String> tip) {
        return tooltipProblems(tip, false);
    }

    /**
     * onePerLine = kit 列表（作者 10-31「物品注释最好一行一个就像原版的附魔那样 XX YYY」）：说明框每行一条，点击说明可以多行，
     * 但一行里不许用「 · 」「；」「，」串几条；kit 的注（第一行说明）只查「 · 」「；」（协调者给的 char:LettuceK 注原文带括号里的逗号）
     */
    static List<String> tooltipProblems(List<String> tip, boolean onePerLine) {
        List<String> bad = new ArrayList<>();
        if (onePerLine) {
            // 守则 16
            boolean pastIntro = false;
            for (int i = 1; i < tip.size(); i++) {
                String l = tip.get(i);
                if (l.isEmpty()) pastIntro = true;
                if (l.contains(" · ") || l.contains("；") || pastIntro && l.contains("，")) bad.add("一行多条：" + l);
                if (l.contains("命令：")) bad.add("命令行：" + l);
            }
            for (int i = 1; i < tip.size(); i++) for (int j = 1; j < i; j++) if (!tip.get(i).isBlank() && norm(tip.get(i)).equals(norm(tip.get(j)))) bad.add("重复行：" + tip.get(i));
            return bad;
        }
        java.util.Set<String> seen = new java.util.HashSet<>();
        int clicks = 0;
        for (int i = 0; i < tip.size(); i++) {
            String l = tip.get(i);
            if (i > 0 && l.contains("命令：")) bad.add("命令行：" + l);
            if (i > 0 && !l.isBlank() && !seen.add(norm(l))) bad.add("重复行：" + l);
            if (i > 0 && (l.contains("左键") || l.contains("右键") || l.startsWith("点击"))) clicks++;
            if (i > 0 && l.startsWith("当前：")) {
                String cur = l.substring(3).split(" {2,}")[0].trim();
                if (!cur.isEmpty() && tip.get(0).contains("：" + cur)) bad.add("名字与当前值重复：" + tip.get(0) + " / " + l);
            }
        }
        // 点击说明可以一行一条（作者 10-31「物品注释最好一行一个就像原版的附魔那样 XX YYY」）；分成几行时每行只能是一条，不能再用 · 挤几条
        if (clicks > 1) for (int i = 1; i < tip.size(); i++) {
            String l = tip.get(i);
            if ((l.contains("左键") || l.contains("右键") || l.startsWith("点击")) && l.contains("·")) bad.add("点击说明 " + clicks + " 行且有一行挤了几条：" + l);
        }
        return bad;
    }

    /**
     * 作者 10-30「说明有重复的字」：导出首领面板（含两张子面板）、开发者工具（含难度、存档槽）、kit 列表每个按钮的完整提示到
     * build/run/gameTest/panel_tooltips.txt，再逐格查 AC-UX-2.4（无"命令："、无重复行、点击说明只一行、当前值不在名字里重复）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_ux_panel", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void ac_ux_2_4_tooltips(GameTestHelper ctx) {
        withLeader(ctx, "gt_ux_tips", p -> {
            ctx.assertTrue(tooltipProblems(List.of("移动命令：区域", "左键：选编队，再在世界中选点")).isEmpty(), "movement titles are operation names");
            ctx.assertTrue(!tooltipProblems(List.of("区域", "命令：/pecho leader null order area")).isEmpty(), "command disclosure in lore must still be rejected");
            MinecraftServer server = p.level().getServer();
            var opEntry = new net.minecraft.server.players.NameAndId(p.getGameProfile());
            StringBuilder dump = new StringBuilder();
            List<String> problems = new ArrayList<>();
            try {
                server.getPlayerList().op(opEntry, java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER), java.util.Optional.empty());
                cmd(p, "playerecho config slot save 1 gt");
                for (StrikePanel.View v : VIEWS) {
                    StrikePanel h = reach(ctx, p, v);
                    ctx.assertTrue(h.view() == v, "AC-UX-2.4: expected " + v + " open " + h.view());
                    StrikePanel.Control[] l = PanelFixtures.layout(v);
                    dump.append("## ").append(v.title).append('\n');
                    for (int i = 0; i < l.length; i++) {
                        ItemStack st = h.getSlot(i).getItem();
                        if (st.is(net.minecraft.world.item.Items.BLACK_STAINED_GLASS_PANE)) continue;
                        List<String> tip = tooltip(st);
                        dump.append(v).append(' ').append(i).append(' ').append(l[i]).append(" | ").append(String.join(" / ", tip)).append('\n');
                        for (String b : tooltipProblems(tip)) problems.add(v + " " + i + " " + l[i] + ": " + b);
                        for (String b : unavailableProblems(st, true)) problems.add(v + " " + i + " " + l[i] + ": " + b);
                    }
                }
                p.closeContainer();
                KitPanel.open(p);
                ctx.assertTrue(p.containerMenu instanceof KitPanel, "AC-UX-2.4: kit list did not open");
                var kp = p.containerMenu;
                dump.append("## kit 列表\n");
                for (int i = 0; i < 54; i++) {
                    ItemStack st = kp.getSlot(i).getItem();
                    if (st.is(net.minecraft.world.item.Items.BLACK_STAINED_GLASS_PANE)) continue;
                    List<String> tip = tooltip(st);
                    dump.append("KIT ").append(i).append(" | ").append(String.join(" / ", tip)).append('\n');
                    for (String b : tooltipProblems(tip, true)) problems.add("KIT " + i + ": " + b);
                    for (String b : unavailableProblems(st, false)) problems.add("KIT " + i + ": " + b);
                }
                try {
                    java.nio.file.Files.writeString(java.nio.file.Path.of("panel_tooltips.txt"), dump.toString());
                } catch (java.io.IOException e) {
                    throw new RuntimeException(e);
                }
                SoldierGameTests.log("AC-UX-2.4: %d problems%s", problems.size(), problems.isEmpty() ? "" : ": " + String.join(" ; ", problems));
                ctx.assertTrue(problems.isEmpty(), "AC-UX-2.4: " + problems.size() + " tooltip problems, first: " + (problems.isEmpty() ? "" : problems.get(0)));
            } finally {
                server.getPlayerList().deop(opEntry);
            }
        });
    }

    /**
     * AG1128 R7b（U-G1 类型化 lore）的说明快照：打开能直接开的面板页，逐格记物品、数量、光效、名字与每行说明的分段颜色（「{颜色}文字」），
     * -Dplayerecho.loreSnapshot.compare=true 时与 golden/lore_snapshot.txt 逐行比（单独跑：页里有全局军队状态，同批前面的测试会改它）；否则只记录。-PgoldenRecord 重录；-Dplayerecho.loreSnapshot.out=路径 另写一份
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_ux_panel", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void ac_ux_lore_snapshot(GameTestHelper ctx) {
        withLeader(ctx, "gt_lore_snap", p -> {
            MinecraftServer server = p.level().getServer();
            var opEntry = new net.minecraft.server.players.NameAndId(p.getGameProfile());
            Squad squad = LeaderArmy.nul().squads[1];
            var savedTemplate = squad.template;
            String savedName = squad.name;
            List<String> dump = new ArrayList<>();
            try {
                server.getPlayerList().op(opEntry, java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER), java.util.Optional.empty());
                squad.name = null;
                squad.template = new Squad.Binding(p.getUUID(), new SquadTemplates.Template("快照模板", java.util.List.of(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 2), Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "general").bot, 1))));
                for (StrikePanel.View v : VIEWS) snapshot(dump, "VIEW " + v, p, () -> reach(ctx, p, v), false);
                Map<String, Runnable> pages = new java.util.LinkedHashMap<>();
                pages.put("hostility", () -> io.github.noncontextual.playerecho.ui.ActiveTargets.openHostility(p, io.github.noncontextual.playerecho.army.Hostility.Kind.TEAM));
                pages.put("terrain", () -> TerrainPanel.open(p));
                pages.put("blockPreference", () -> BlockPreferencePage.openBlockPreference(p));
                pages.put("stealthCancel", () -> StrikeDeploymentPage.openStealthCancel(p));
                pages.put("templateList", () -> StrikeTemplatePage.openTemplateList(p));
                pages.put("kitList", () -> KitPanel.open(p));
                pages.put("kitEditor", () -> KitEditor.open(p, 0));
                pages.put("specialItems", () -> SpecialItemsPanel.open(p));
                pages.put("entry", () -> EntryPanel.open(p));
                pages.put("summon", () -> io.github.noncontextual.playerecho.ui.SummonPanel.open(p));
                pages.put("squadMembers1", () -> SquadPanel.openMembers(p, 1));
                pages.put("squadMembers2", () -> SquadPanel.openMembers(p, 2));
                pages.put("squadAssign", () -> SquadPanel.openAssign(p));
                pages.put("squadCrew", () -> SquadPanel.openCrew(p));
                pages.put("squadOrders1", () -> SquadOrders.open(p, 1));
                pages.put("activeTargets", () -> ActiveTargets.open(p, 0));
                for (Hostility.Kind k : Hostility.Kind.values()) pages.put("hostility" + k, () -> ActiveTargets.openHostility(p, k));
                pages.put("pearlRods", () -> PearlRodPanel.openRods(p));
                pages.put("orbitalMain", () -> MobOrbitalPanel.openMain(p));
                pages.put("orbitalRods", () -> MobOrbitalPanel.openRods(p));
                pages.put("orbitalSpecies", () -> MobOrbitalPanel.openSpecies(p, 0));
                pages.put("orbitalPotions", () -> MobOrbitalPanel.openPotions(p, 0));
                pages.put("recovery", () -> StrikeDeploymentPage.openRecovery(p));
                for (var e : pages.entrySet()) snapshot(dump, e.getKey(), p, e.getValue(), e.getKey().equals("summon"));
            } finally {
                squad.template = savedTemplate;
                squad.name = savedName;
                server.getPlayerList().deop(opEntry);
            }
            try {
                String out = System.getProperty("playerecho.loreSnapshot.out");
                if (out != null) java.nio.file.Files.write(java.nio.file.Path.of(out), dump, java.nio.charset.StandardCharsets.UTF_8);
                java.nio.file.Path dir = DecisionTape.dir();
                if (dir == null) {
                    SoldierGameTests.log("ac_ux_lore_snapshot: no golden dir; %d lines recorded only", dump.size());
                    return;
                }
                java.nio.file.Path golden = dir.resolve("lore_snapshot.txt");
                if (DecisionTape.recordMode()) {
                    java.nio.file.Files.write(golden, dump, java.nio.charset.StandardCharsets.UTF_8);
                    SoldierGameTests.log("ac_ux_lore_snapshot: recorded %d lines to %s", dump.size(), golden);
                    return;
                }
                if (!Boolean.getBoolean("playerecho.loreSnapshot.compare")) {
                    SoldierGameTests.log("ac_ux_lore_snapshot: %d lines; compare with -Dplayerecho.loreSnapshot.compare=true (run alone)", dump.size());
                    return;
                }
                if (!java.nio.file.Files.exists(golden)) {
                    SoldierGameTests.log("ac_ux_lore_snapshot: TODO no golden at %s; %d lines not compared", golden, dump.size());
                    return;
                }
                List<String> want = java.nio.file.Files.readAllLines(golden, java.nio.charset.StandardCharsets.UTF_8);
                List<String> diff = new ArrayList<>();
                for (int i = 0; i < Math.max(want.size(), dump.size()); i++) {
                    String w = i < want.size() ? want.get(i) : "<none>", g = i < dump.size() ? dump.get(i) : "<none>";
                    if (!w.equals(g)) diff.add((i + 1) + "\n  want " + w + "\n  got  " + g);
                }
                if (!diff.isEmpty()) java.nio.file.Files.write(java.nio.file.Path.of("lore_snapshot_got.txt"), dump, java.nio.charset.StandardCharsets.UTF_8);
                ctx.assertTrue(diff.isEmpty(), "lore snapshot: " + diff.size() + " lines differ (lore_snapshot_got.txt), first: " + (diff.isEmpty() ? "" : diff.get(0)));
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
        });
    }

    /** unordered：格序每次开服不同的页（召唤面板的卡按 JamatoBoss.kinds() 的顺序），去掉格号后排序再记 */
    private static void snapshot(List<String> dump, String label, ServerPlayer p, Runnable open, boolean unordered) {
        try {
            open.run();
        } catch (RuntimeException e) {
            dump.add("## " + label + " ERROR " + e.getClass().getSimpleName());
            p.closeContainer();
            return;
        }
        var menu = p.containerMenu;
        dump.add("## " + label + " " + menu.getClass().getSimpleName());
        List<String> rows = new ArrayList<>();
        for (int i = 0; i < menu.slots.size(); i++) {
            var slot = menu.slots.get(i);
            if (slot.container == p.getInventory()) continue;
            ItemStack st = slot.getItem();
            if (st.isEmpty() || st.is(Items.BLACK_STAINED_GLASS_PANE)) continue;
            StringBuilder b = new StringBuilder().append(unordered ? "" : i + " ").append(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(st.getItem()).getPath());
            if (st.getCount() > 1) b.append(" x").append(st.getCount());
            if (Boolean.TRUE.equals(st.get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE))) b.append(" *");
            Component name = st.get(DataComponents.CUSTOM_NAME);
            b.append(" | ").append(name == null ? "-" : styled(name));
            var lore = LoreAsserts.raw(st);
            if (lore != null) for (Component t : lore.lines()) b.append(" / ").append(styled(t));
            rows.add(b.toString());
        }
        if (unordered) rows.sort(null);
        dump.addAll(rows);
        p.closeContainer();
    }

    /** 一行说明按样式分段：颜色变了才写「{颜色}」 */
    static String styled(Component c) {
        StringBuilder b = new StringBuilder();
        String[] last = {null};
        c.visit((style, s) -> {
            if (s.isEmpty()) return java.util.Optional.<Object>empty();
            String col = style.getColor() == null ? "-" : style.getColor().serialize();
            if (!col.equals(last[0])) b.append('{').append(col).append('}');
            last[0] = col;
            b.append(s);
            return java.util.Optional.<Object>empty();
        }, net.minecraft.network.chat.Style.EMPTY);
        return b.toString();
    }

    /**
     * panel_rules 守则 15（作者 11-17「导致某个按钮按不了的提示词……放在第一行」「白字也行？」）：写了「不可用」的那行必须是说明第一行、灰标签黄原因（作者 11-26）、以「不可用：」开头；
     * greyCells = 首领面板 / 开发者面板：灰玻璃格都是点了不生效的格，第一行必须是这一行
     */
    static List<String> unavailableProblems(ItemStack s, boolean greyCells) {
        List<String> bad = new ArrayList<>();
        var l = LoreAsserts.raw(s);
        List<Component> lines = l == null ? List.of() : l.lines();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).getString();
            if (!line.startsWith("不可用")) continue;
            if (i > 0) bad.add("不可用 不在第一行：" + line);
            if (!line.startsWith(StrikePanel.UNAVAILABLE)) bad.add("不可用 没有冒号前缀：" + line);
            // 守则 15
            if (!LoreAsserts.unavailableStyled(lines.get(i))) bad.add("不可用 不是灰标签黄原因：" + line + " " + lines.get(i).getStyle().getColor());
        }
        if (greyCells && s.is(net.minecraft.world.item.Items.GRAY_STAINED_GLASS_PANE) && (lines.isEmpty() || !lines.get(0).getString().startsWith(StrikePanel.UNAVAILABLE)))
            bad.add("灰格第一行不是不可用原因：" + (lines.isEmpty() ? "（无说明）" : lines.get(0).getString()));
        return bad;
    }

    /**
     * 守则 15 的作者原例（出兵按钮没配好出兵编队）：主面板「出兵」格第一行 =「不可用：」+ 原因、灰标签黄原因，左键点了动作栏是同一句；
     * 生成格（数量为 0 时）同样
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_ux_panel", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_ux_unavailable_first_line(GameTestHelper ctx) {
        withLeader(ctx, "gt_ux_unavail", p -> {
            StrikeSettings before = StrikeStore.fromJson(StrikeStore.toJson(NullStrike.settings(p)));
            try {
                String why = DeployShortcut.problem(p, LeaderArmy.nul());
                ctx.assertTrue(why != null, "fresh leader should have no saved deploy scope");
                StrikePanel h = GtFixtures.panel(ctx, p);
                ItemStack deploy = at(h, StrikePanel.Control.DEPLOY);
                List<String> tip = tooltip(deploy);
                ctx.assertTrue(tip.size() > 1 && tip.get(1).equals(StrikePanel.unavailable(why)), "deploy first lore line: " + tip);
                ctx.assertTrue(unavailableProblems(deploy, true).isEmpty(), "deploy: " + unavailableProblems(deploy, true));
                GtFixtures.click(ctx, p, StrikePanel.Control.DEPLOY, LEFT);
                List<String> said = LeaderNotify.pending(p);
                ctx.assertTrue(!said.isEmpty() && said.get(said.size() - 1).equals(tip.get(1)), "deploy click action bar " + said + " vs hover " + tip.get(1));
                cmd(p, "playerecho dev as null config soldiers 0");
                cmd(p, "playerecho dev as null config generals 0");
                cmd(p, "playerecho dev as null config commanders 0");
                StrikePanel.open(p);
                h = GtFixtures.panel(ctx, p);
                ItemStack stage = at(h, StrikePanel.Control.STAGE);
                List<String> st = tooltip(stage);
                if (st.size() > 1 && st.get(1).startsWith(StrikePanel.UNAVAILABLE)) {
                    ctx.assertTrue(unavailableProblems(stage, true).isEmpty(), "stage: " + unavailableProblems(stage, true));
                    GtFixtures.click(ctx, p, StrikePanel.Control.STAGE, LEFT);
                    List<String> s2 = LeaderNotify.pending(p);
                    ctx.assertTrue(!s2.isEmpty() && s2.get(s2.size() - 1).equals(st.get(1)), "stage click action bar " + s2 + " vs hover " + st.get(1));
                }
                SoldierGameTests.log("AC-UNAVAILABLE: deploy %s | stage %s", tip.get(1), st.size() > 1 ? st.get(1) : "-");
            } finally {
                DeploymentFixtures.replaceSettings(p, before);
            }
        });
    }

    static void checkDisplayedValue(GameTestHelper ctx, ServerPlayer p, StrikePanel h, StrikePanel.Control control, int slot) {
        var spec = PanelSpec.table(h.view()).get(control);
        int index = switch (control) {
            case RANK -> slot;
            case POSITION -> slot - io.github.noncontextual.playerecho.army.Roster.of(LeaderArmy.nul(), p).kinds().size();
            default -> 0;
        };
        var c = new PanelSpec.Ctx(p, index, h);
        String current = spec.current().apply(c);
        var stack = h.getSlot(slot).getItem();
        // 头像卡（panel_rules 守则 14）：名字是所选 Bot 的称呼，人数按字段另起一行
        if (control == StrikePanel.Control.POSITION)
            ctx.assertTrue(LoreAsserts.text(stack).contains("生成数量：" + current), "missing count line " + control + ": " + LoreAsserts.dump(stack));
        else if (current == null) {
            ctx.assertTrue(LoreAsserts.current(stack) == null, "no value, no 当前 line " + control + ": " + LoreAsserts.dump(stack));
            return;
        } else {
            // 守则 16 的 2B
            ctx.assertTrue(!name(stack).contains("：" + current) && current.equals(LoreAsserts.current(stack)), "missing current value " + control + ": " + LoreAsserts.dump(stack));
        }
        if (spec.def() != null && !(h.view() == StrikePanel.View.ARMY && java.util.Set.of(StrikePanel.Control.SOLDIERS, StrikePanel.Control.GENERALS, StrikePanel.Control.COMMANDERS, StrikePanel.Control.WRAITHS).contains(control))) {
            String def = spec.def().apply(c);
            ctx.assertTrue(LoreAsserts.text(stack).contains("默认值为 " + def), "default reference (PANELTEXT1212) " + control);
        }
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_ui_text", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void ac_ui_text_operation_source_and_rows(GameTestHelper ctx) {
        withLeader(ctx, "gt_ui_text", p -> {
            int checked = 0;
            for (StrikePanel.View view : StrikePanel.View.values()) {
                StrikePanel.openView(p, view);
                var h = GtFixtures.panel(ctx, p);
                var layout = PanelFixtures.layout(view);
                for (int i = 0; i < layout.length; i++) {
                    ItemStack stack = h.getSlot(i).getItem();
                    if (layout[i] == null || stack.is(net.minecraft.world.item.Items.BLACK_STAINED_GLASS_PANE)) continue;
                    var lc = LoreAsserts.raw(stack);
                    if (lc == null) continue;
                    var gestures = new java.util.HashSet<String>();
                    for (Component line : lc.lines()) {
                        String value = line.getString();
                        ctx.assertTrue(!value.contains("\n"), view + " " + layout[i] + " embeds multiple rows: " + value);
                        ctx.assertTrue(!value.contains("/pecho") && !value.contains("命令："), view + " leaks command: " + value);
                        ctx.assertTrue(!value.contains("配色常驻"), "stale palette description");
                        // 守则 16 的 2B
                        if (value.startsWith("当前：")) ctx.assertTrue(!name(stack).contains("：" + value.substring(3)), "current value repeated in the title " + layout[i] + ": " + LoreAsserts.dump(stack));
                        // 守则 15、16
                        var color = LoreAsserts.leadColor(line);
                        boolean styled = value.isEmpty() || (value.startsWith(StrikePanel.UNAVAILABLE) ? LoreAsserts.unavailableStyled(line)
                                : value.startsWith(Kits.PERIOD_LINE) ? LoreAsserts.periodStyled(line)
                                : value.startsWith("▶ ") ? color != null && java.util.Set.of(net.minecraft.ChatFormatting.YELLOW, net.minecraft.ChatFormatting.AQUA, net.minecraft.ChatFormatting.LIGHT_PURPLE).stream()
                                        .anyMatch(f -> color.equals(net.minecraft.network.chat.TextColor.fromLegacyFormat(f)))
                                : java.util.Objects.equals(color, net.minecraft.network.chat.TextColor.fromLegacyFormat(net.minecraft.ChatFormatting.GRAY)));
                        ctx.assertTrue(!Boolean.TRUE.equals(line.getStyle().isItalic()) && styled, "lore style " + view + " " + layout[i] + ": " + value + " " + color);
                        // 守则 16
                        int dash = value.indexOf(" - ");
                        if (value.startsWith("▶ ") && dash > 0) ctx.assertTrue(gestures.add(value.substring(2, dash)), view + " " + layout[i] + " repeats " + value.substring(2, dash) + ": " + LoreAsserts.dump(stack));
                        ctx.assertTrue(!value.startsWith("左键 ") && !value.startsWith("右键 ") && !value.startsWith("左键：") && !value.startsWith("右键："), view + " " + layout[i] + " old-style click hint: " + value);
                    }
                    checked++;
                }
            }
            StrikePanel.open(p);
            var h = GtFixtures.panel(ctx, p);
            ItemStack move = at(h, StrikePanel.Control.MOVE_FOLLOW);
            ctx.assertTrue(name(move).equals("移动命令：" + LeaderOrderSpec.get().order("follow").label()), "movement command cell title " + name(move));
            var rows = LoreAsserts.lines(move);
            // 守则 16
            ctx.assertTrue(!LoreAsserts.intro(move).isEmpty() && LoreAsserts.intro(move).getFirst().contains("直到修改为止")
                    && "选择跟随目标，再选编队".equals(LoreAsserts.left(move)) && LoreAsserts.right(move) == null, "movement tooltip " + rows);
            ctx.assertTrue(checked > 60, "too few rendered controls " + checked);
            SoldierGameTests.log("AC-UI-TEXT-1 checked %d controls across %d views; 移动命令=%s", checked, StrikePanel.View.values().length, rows);
        });
    }

    /**
     * AC-KIT-4：列表每家族一格。右键进时期页，非管理员在时期页不能编辑。
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_kits", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void ac_kit_4_kit_list(GameTestHelper ctx) {
        withLeader(ctx, "gt_kit_list", p -> {
            MinecraftServer server = p.level().getServer();
            // 补自建 kit 到至少 46 套且至少 1 套自建（10-31 起内置已有 50 套，不补就没有自建），翻页、"自建"筛选与自建颜色都走到
            int made = 0;
            while (Kits.list(server, p.getUUID()).size() < KitPanel.PER_PAGE + 1 || Kits.list(server, p.getUUID()).stream().allMatch(Kits.Kit::isBuiltin)) {
                GtFixtures.newKit(server, p.getUUID());
                made++;
            }
            // pecho_ui_1214 §1：/pecho 的 Kit 目录只给管理员；非管理员点格的拒绝在 kitList 里单测
            CommandGameTests.op(p, true);
            try {
                kitList(ctx, p, server);
            } finally {
                CommandGameTests.op(p, false);
                for (int k = 0; k < made; k++) KitDrafts.delete(server, p.getUUID(), Kits.list(server, p.getUUID()).size() - 1);
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_kit_era_page", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void ac_kit_era_page(GameTestHelper ctx) {
        withLeader(ctx, "gt_kit_era", p -> {
            var server = p.level().getServer();
            // pecho_ui_1214 §1：Kit 目录只给管理员；时期页本身不设门槛，管理员进来后撤权，时期页按当时权限拒领、拒编辑
            CommandGameTests.op(p, true);
            try {
                KitPanel.open(p);
                var panel = (KitPanel) p.containerMenu;
                int familySlot = kitFamilySlot(p, panel, "person:Wemmbu"), familyPage = panel.page();
                panel.clicked(familySlot, RIGHT, ClickType.PICKUP, p);
                ctx.assertTrue(p.containerMenu instanceof KitEraPage, "right-click opens the era page");
                var eras = (KitEraPage) p.containerMenu;
                CommandGameTests.op(p, false);
                eras.clicked(PanelClick.NEXT, LEFT, ClickType.PICKUP, p);
                eras.clicked(PanelClick.PREV, LEFT, ClickType.PICKUP, p);
                int currentSlot = GtFixtures.eraSlot(ctx, eras, "person:Wemmbu.kingdoms");
                var first = eras.getSlot(currentSlot).getItem();
                ctx.assertTrue(eras.page() == 0 && currentSlot == PanelClick.cell(0) && "是".equals(LoreAsserts.kv(first, "当前")), "default era is the first cell");
                ctx.assertTrue(first.is(Items.GRAY_STAINED_GLASS_PANE)
                        && LoreAsserts.lines(first).getFirst().equals(StrikePanel.unavailable(Perm.KIT_DENIED)), "permission refusal is the first lore line");
                eras.clicked(currentSlot, RIGHT, ClickType.PICKUP, p);
                ctx.assertTrue(p.containerMenu == eras, "a non-operator cannot edit");

                CommandGameTests.op(p, true);
                eras.clicked(PanelClick.NEXT, LEFT, ClickType.PICKUP, p);
                String key = KitFamilies.ordered(KitFamilies.catalog().get("person:Wemmbu"), "person:Wemmbu.kingdoms").get(PanelClick.GRID);
                int eraSlot = GtFixtures.eraSlot(ctx, eras, key);
                ctx.assertTrue(eras.page() == 1 && eraSlot == PanelClick.cell(0), "second page starts with the next era");
                Kits.Kit expected = Kits.builtinEntry(server, key, new com.google.gson.JsonObject());
                ctx.assertTrue(expected != null, "second-page era decodes: " + key);
                eras.clicked(eraSlot, RIGHT, ClickType.QUICK_MOVE, p);
                ctx.assertTrue(p.containerMenu instanceof KitEditor, "shift-right opens the era ender chest editor");
                GtFixtures.click(p, PanelClick.BACK);
                ctx.assertTrue(p.containerMenu instanceof KitEraPage reopened && reopened.page() == 1, "editor goes back to the same era page");
                var returned = (KitEraPage) p.containerMenu;
                p.getInventory().clearContent();
                p.getEnderChestInventory().clearContent();
                returned.clicked(GtFixtures.eraSlot(ctx, returned, key), LEFT, ClickType.PICKUP, p);
                var actual = Kits.snapshot(p);
                for (int i = 0; i < 40; i++)
                    ctx.assertTrue(ItemStack.matches(expected.items().get(i), actual.get(i)), "claimed " + key + " inventory slot " + i);
                ctx.assertTrue(returned.page() == 0 && GtFixtures.eraSlot(ctx, returned, key) == PanelClick.cell(0),
                        "claiming from page two moves the chosen period to the start");
                GtFixtures.click(p, PanelClick.BACK);
                ctx.assertTrue(p.containerMenu instanceof KitPanel reopened && reopened.page() == familyPage, "era page goes back to the original kit list page");
            } finally {
                CommandGameTests.op(p, false);
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_kit_era_page", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void person_era_claim_sets_default(GameTestHelper ctx) {
        withLeader(ctx, "gt_era_default", p -> {
            String family = "person:SargeLAW", alternative = "person:SargeLAW.bot";
            var root = WorldState.root();
            var original = root.get(KitStore.ERA_PREFERENCES);
            var snapshot = original == null ? null : original.deepCopy();
            var server = p.level().getServer();
            CommandGameTests.op(p, true);
            try {
                p.getInventory().clearContent();
                KitPanel.open(p);
                var panel = (KitPanel) p.containerMenu;
                int card = kitFamilySlot(p, panel, family);
                panel.clicked(card, LEFT, ClickType.PICKUP, p);
                var shield = p.getOffhandItem();
                String armyEra = LeaderArmy.nullPreset().id();
                var layers = shield.get(DataComponents.BANNER_PATTERNS);
                ctx.assertTrue(shield.is(Items.SHIELD) && layers != null && layers.layers().size() == 1,
                        "the builtin default must give the LAW banner shield in the offhand");
                panel.clicked(card, RIGHT, ClickType.PICKUP, p);
                var eras = (KitEraPage) p.containerMenu;
                eras.clicked(GtFixtures.eraSlot(ctx, eras, alternative), LEFT, ClickType.PICKUP, p);
                ctx.assertTrue(p.getOffhandItem().is(Items.TOTEM_OF_UNDYING), "the imported era gives its own loadout");
                ctx.assertTrue(LeaderArmy.nullPreset().id().equals(armyEra) && Tokens.heldArmies(p).isEmpty(),
                        "remembering an equipment variant cannot change army era or issue a token");
                int current = GtFixtures.eraSlot(ctx, eras, alternative);
                ctx.assertTrue(current == PanelClick.cell(0) && "是".equals(LoreAsserts.kv(eras.getSlot(current).getItem(), "当前")),
                        "the claimed era is now shown first as current");

                var path = server.getWorldPath(LevelResource.ROOT).resolve(WorldState.FILE);
                var saved = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
                ctx.assertTrue(alternative.equals(KitStore.preferredEra(saved, p.getUUID(), family)),
                        "the selected era is saved to the world for the claimant");
                var ids = KitFamilies.catalog().get(family);
                ctx.assertTrue(KitFamilies.defaultKit(family).equals(KitFamilies.claimCurrent(family, ids, ArmyKits.armyPreset(p), UUID.randomUUID())),
                        "another player still gets the builtin default");

                GtFixtures.click(p, PanelClick.BACK);
                var reopened = (KitPanel) p.containerMenu;
                p.getInventory().clearContent();
                reopened.clicked(kitFamilySlot(p, reopened, family), LEFT, ClickType.PICKUP, p);
                ctx.assertTrue(p.getOffhandItem().is(Items.TOTEM_OF_UNDYING), "left-clicking the person card gives the remembered era");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            } finally {
                CommandGameTests.op(p, false);
                if (snapshot == null) root.remove(KitStore.ERA_PREFERENCES);
                else root.add(KitStore.ERA_PREFERENCES, snapshot);
                WorldState.save();
            }
        });
    }

    private static int kitFamilySlot(ServerPlayer p, KitPanel panel, String family) {
        var kits = Kits.list(p.level().getServer(), p.getUUID());
        String pack = KitPacks.packId(family), want = KitFamilies.family(pack != null ? pack : family);
        for (int page = 0; page < panel.pages(); page++) {
            for (int slot = 0; slot < PanelClick.LIST; slot++) {
                int index = PanelFixtures.kitAt(panel, slot, kits);
                if (index >= 0 && want.equals(KitFamilies.family(kits.get(index).builtin()))) return slot;
            }
            panel.clicked(PanelClick.NEXT, LEFT, ClickType.PICKUP, p);
        }
        throw new IllegalStateException("Missing kit family " + family);
    }

    /**
     * AC-KIT-HEADS（作者 11-17「pecho kit 里凡是领袖/玩家全部用头像，同一个玩家区别鼠标放上去可以看到什么时期」，design/faction_kits.md §6.1）：
     * 列表里每名玩家只有一个头像（profile 名字与包里的贴图）；当前时期在浅蓝非斜体的第一行说明里；
     * 兵种与标准 kit 的图标不是头
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_kits", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void ac_kit_heads(GameTestHelper ctx) {
        withLeader(ctx, "gt_kit_heads", p -> {
            // pecho_ui_1214 §1：翻页要管理员
            CommandGameTests.op(p, true);
            try {
                kitHeads(ctx, p);
            } finally {
                CommandGameTests.op(p, false);
            }
        });
    }

    private static void kitHeads(GameTestHelper ctx, ServerPlayer p) {
        {
            MinecraftServer server = p.level().getServer();
            List<Kits.Kit> kits = Kits.list(server, p.getUUID());
            p.closeContainer();
            KitPanel.open(p);
            ctx.assertTrue(p.containerMenu instanceof KitPanel, "AC-KIT-HEADS: kit list did not open");
            KitPanel kp = (KitPanel) p.containerMenu;
            java.util.Set<String> people = new java.util.HashSet<>();
            java.util.Map<String, ItemStack> icons = new java.util.HashMap<>();
            for (int pg = 0; pg < kp.pages(); pg++) {
                for (int i = 0; i < io.github.noncontextual.playerecho.ui.PanelClick.LIST; i++) {
                    int index = PanelFixtures.kitAt(kp, i, kits);
                    if (index < 0) continue;
                    Kits.Kit k = kits.get(index);
                    if (!k.isBuiltin()) continue;
                    ItemStack s = kp.getSlot(i).getItem();
                    icons.put(KitFamilies.family(k.builtin()), s.copy());
                    String who = KitIcons.person(k.builtin());
                    // pecho_ui_1214 §1：管理员领不了的格（仅发信物）是写明原因的灰玻璃，只准这一种
                    if (s.is(Items.GRAY_STAINED_GLASS_PANE)) {
                        ctx.assertTrue(KitIssue.isTokenOnlyKit(k.builtin()) && LoreAsserts.lines(s).getFirst().startsWith(StrikePanel.UNAVAILABLE),
                                "AC-KIT-HEADS: only token-only kits are refused cells: " + k.builtin() + " " + LoreAsserts.lines(s));
                        continue;
                    }
                    if (who == null) {
                        ctx.assertTrue(!s.is(Items.PLAYER_HEAD), "AC-KIT-HEADS: troop / standard kit " + k.builtin() + " shows a head");
                        if (Kits.troopId(k.builtin())) {
                            ItemStack gear = k.items().stream().filter(item -> {
                                var patterns = item.get(DataComponents.BANNER_PATTERNS);
                                return item.is(Items.SHIELD) && (item.has(DataComponents.BASE_COLOR)
                                        || patterns != null && !patterns.layers().isEmpty());
                            }).findFirst().orElse(k.items().get(37));
                            ctx.assertTrue(s.is(gear.getItem()) && java.util.Objects.equals(s.get(DataComponents.BANNER_PATTERNS), gear.get(DataComponents.BANNER_PATTERNS))
                                            && java.util.Objects.equals(s.get(DataComponents.BASE_COLOR), gear.get(DataComponents.BASE_COLOR))
                                            && java.util.Objects.equals(s.get(DataComponents.TRIM), gear.get(DataComponents.TRIM)),
                                    "AC-KIT-HEADS: " + k.builtin() + " lost its equipped icon / banner / trim");
                        }
                        continue;
                    }
                    var profile = s.get(DataComponents.PROFILE);
                    ctx.assertTrue(s.is(Items.PLAYER_HEAD) && profile != null && KitFamilies.playerName(who).equals(profile.partialProfile().name()),
                            "AC-KIT-HEADS: " + k.builtin() + " icon " + s + " is not " + who + "'s head");
                    var bundled = SkinBundle.get().headProfile(who, SkinBundle.era(profile.partialProfile()));
                    if (bundled != null) ctx.assertTrue(profile.partialProfile().properties().get("textures").equals(bundled.properties().get("textures")),
                            "AC-KIT-HEADS: " + k.builtin() + " head does not carry the bundled skin of " + who);
                    var lore = LoreAsserts.raw(s);
                    Component periodLine = lore == null ? null : lore.lines().stream().filter(l -> l.getString().startsWith("时期：")).findFirst().orElse(null);
                    String period = periodLine == null ? null : periodLine.getString();
                    // 守则 16；faction_kits §6.1
                    List<String> texts = LoreAsserts.lines(s);
                    ctx.assertTrue(Kits.label(k).faction().equals(LoreAsserts.kv(s, "阵营")), "AC-KIT-HEADS: faction key-value missing: " + k.builtin() + " " + texts);
                    if (periodLine != null) {
                        var style = periodLine.getStyle();
                        ctx.assertTrue(texts.getFirst().equals(period) && style.getColor() != null
                                        && style.getColor().getValue() == ChatFormatting.AQUA.getColor() && !style.isItalic(),
                                "AC-KIT-HEADS: the period line is the first line, aqua and non-italic: " + k.builtin() + " " + texts);
                    }
                    ctx.assertTrue(people.add(KitFamilies.family(k.builtin())), "AC-KIT-HEADS: repeat family " + k.builtin());
                }
                kp.clicked(KitPanel.NEXT, LEFT, ClickType.PICKUP, p);
            }
            for (String id : List.of("person:SpokeIsHere.null_leader", "person:JamatoP.null_leader", "person:LettuceK.law_leader", "person:Saparata.cinder_leader", "person:ClownPierce.nether_leader", "person:Boosfer.kings_arc", "person:slicee.null"))
                ctx.assertTrue(icons.containsKey(KitFamilies.family(id)) && icons.get(KitFamilies.family(id)).is(Items.PLAYER_HEAD), "AC-KIT-HEADS: " + id + " missing or not a head: " + icons.get(KitFamilies.family(id)));
            ctx.assertTrue(icons.get(KitFamilies.family("troop:null_soldier.spoke")).is(Items.SHIELD) && icons.get(KitFamilies.family("troop:law_lawman.lettuce")).is(Items.SHIELD)
                            && icons.get(KitFamilies.family("troop:null_wraith.spoke")).is(Items.NETHERITE_CHESTPLATE), "AC-KIT-HEADS: shield / chestplate icon rule");
            SoldierGameTests.log("AC-KIT-HEADS: %d distinct people with heads", people.size());
        }
    }

    private static void kitList(GameTestHelper ctx, ServerPlayer p, MinecraftServer server) {
        {
            List<Kits.Kit> kits = Kits.list(server, p.getUUID());
            String claimHint = "▶ " + tr("hint.left", tr("kit.claim"));
            p.closeContainer();
            KitPanel.open(p);
            ctx.assertTrue(p.containerMenu instanceof KitPanel, "AC-KIT-4: kit list did not open");
            KitPanel kp = (KitPanel) p.containerMenu;
            var ordered = Kits.order(kits, null);
            int want = Math.ceilDiv(ordered.size() + 1, io.github.noncontextual.playerecho.ui.PanelClick.GRID); // 第一格是首领套
            ctx.assertTrue(kp.pages() == want, "AC-KIT-4: " + kp.pages() + " pages for " + kits.size() + " kits, expected " + want);
            List<Integer> seen = new ArrayList<>();
            var categories = new java.util.HashMap<String, Integer>();
            var shownCategories = new java.util.HashMap<Integer, String>();
            for (int pg = 0; pg < kp.pages(); pg++) {
                for (int i = 0; i < io.github.noncontextual.playerecho.ui.PanelClick.LIST; i++) {
                    int index = PanelFixtures.kitAt(kp, i, kits);
                    if (index < 0) continue;
                    seen.add(index);
                    var category = PanelFixtures.groupAt(kp, i);
                    shownCategories.put(index, category);
                    // 名字按分组上色（ontology §2.1）：person 金、troop 青、mctiers 蓝、数据包与自建 白（作者 10-31）
                    Kits.Kit k = kits.get(index);
                    var nm = kp.getSlot(i).getItem().get(net.minecraft.core.component.DataComponents.CUSTOM_NAME);
                    // 只有自建 kit 带编号（作者 11-01「kit 列表不用显示编号（除了自定义的可以）」）
                    String wantName = k.isBuiltin() ? Kits.builtinName(KitFamilies.family(k.builtin())) : Kits.ref(kits, index) + " " + k.name();
                    ctx.assertTrue(nm != null && nm.getString().startsWith(wantName), "AC-KIT-13: button named " + (nm == null ? null : nm.getString()) + ", expected " + wantName);
                    // 时期行在操作说明之前（faction_kits §6.1）；非管理员且领取开关关时不提示领取（AC-KIT-15③）
                    var lore = LoreAsserts.raw(kp.getSlot(i).getItem());
                    List<String> lines = lore == null ? List.of() : lore.lines().stream().map(net.minecraft.network.chat.Component::getString).toList();
                    // 守则 16；faction_kits §6.1
                    ItemStack card = kp.getSlot(i).getItem();
                    String note = Kits.periodLine(k.builtin());
                    // pecho_ui_1214 §1：领不了的格（如仅发信物的首领）灰玻璃、首行写原因，不画领取点法
                    boolean refused = !lines.isEmpty() && lines.getFirst().startsWith(StrikePanel.UNAVAILABLE);
                    int periodAt = refused ? 1 : 0;
                    ctx.assertTrue((note == null || lines.get(periodAt).equals(note))
                                    && !LoreAsserts.intro(card).isEmpty()
                                    && (!k.isBuiltin() || (k.isPack()
                                        ? k.builtin().substring(KitPacks.PACK.length()).equals(LoreAsserts.kv(card, "来源"))
                                        : Kits.label(k).faction().equals(LoreAsserts.kv(card, "阵营"))))
                                    && (!refused || card.is(Items.GRAY_STAINED_GLASS_PANE))
                                    && (Perm.kitClaim(p) && !refused) == lines.contains(claimHint),
                            "AC-KIT-13: " + k.name() + " hover lines " + lines + ", period " + note);
                    if (note != null) {
                        var style = lore.lines().get(periodAt).getStyle();
                        ctx.assertTrue(style.getColor() != null && style.getColor().getValue() == ChatFormatting.AQUA.getColor() && !style.isItalic(),
                                "AC-KIT-13: period must be aqua and non-italic: " + k.name());
                    }
                    net.minecraft.ChatFormatting wantColor = switch (category) {
                        case "person" -> net.minecraft.ChatFormatting.GOLD;
                        case "troop" -> net.minecraft.ChatFormatting.AQUA;
                        case "mctiers" -> net.minecraft.ChatFormatting.BLUE;
                        default -> net.minecraft.ChatFormatting.WHITE;
                    };
                    ctx.assertTrue(nm != null && net.minecraft.network.chat.TextColor.fromLegacyFormat(wantColor).equals(nm.getStyle().getColor()),
                            "AC-KIT-4: " + k.name() + " (" + category + ") colored " + (nm == null ? null : nm.getStyle().getColor()) + ", expected " + wantColor);
                    categories.merge(category, 1, Integer::sum);
                }
                kp.clicked(KitPanel.NEXT, LEFT, ClickType.PICKUP, p);
            }
            ctx.assertTrue(kp.pages() >= 2 && kp.page() == 0, "AC-KIT-4: " + kp.pages() + " pages, after paging through on page " + kp.page());
            List<String> families = seen.stream().map(kits::get).map(k -> k.isBuiltin() ? KitFamilies.family(k.builtin()) : "#" + k.no()).toList();
            var missing = new java.util.HashSet<>(ordered.stream().map(kits::get)
                    .map(k -> k.isBuiltin() ? KitFamilies.family(k.builtin()) : "#" + k.no()).toList());
            missing.removeAll(families);
            ctx.assertTrue(missing.isEmpty() && families.size() == ordered.size() && new java.util.HashSet<>(families).size() == families.size(),
                    "AC-KIT-4: missing " + missing + ", saw " + families.size() + " cards for " + ordered.size() + " families");
            var groups = io.github.noncontextual.playerecho.army.PresetCatalog.Entry.GROUPS;
            for (int i = 1; i < seen.size(); i++) {
                int a = groups.indexOf(shownCategories.get(seen.get(i - 1))), b = groups.indexOf(shownCategories.get(seen.get(i)));
                ctx.assertTrue(a <= b, "AC-KIT-4: order breaks at " + kits.get(seen.get(i - 1)).name() + " -> " + kits.get(seen.get(i)).name());
            }
            ctx.assertTrue("person".equals(shownCategories.get(seen.get(0))), "AC-KIT-4: first entry is " + kits.get(seen.get(0)).name());
            // AC-KIT-13④：同组内按归格的键（内置 XXX、数据包 group；不分大小写）再按显示名
            for (int i = 1; i < seen.size(); i++) {
                Kits.Kit a = kits.get(seen.get(i - 1)), b = kits.get(seen.get(i));
                if (!java.util.Objects.equals(shownCategories.get(seen.get(i - 1)), shownCategories.get(seen.get(i)))) continue;
                String an = a.isBuiltin() ? KitPacks.foldKey(a.builtin()) : "", bn = b.isBuiltin() ? KitPacks.foldKey(b.builtin()) : "";
                int familyOrder = String.CASE_INSENSITIVE_ORDER.compare(an, bn);
                ctx.assertTrue(familyOrder < 0 || familyOrder == 0 && String.CASE_INSENSITIVE_ORDER.compare(a.name(), b.name()) <= 0,
                        "AC-KIT-13: in-group order breaks at " + an + " -> " + bn);
            }
            // 筛选：左键依次 person / troop / mctiers / 数据包 / 自建 / 在用中，再回到全部
            int filters = PanelFixtures.filterCount();
            for (int f = 1; f <= filters; f++) {
                kp.clicked(KitPanel.FILTER, LEFT, ClickType.PICKUP, p);
                int at = f % filters;
                if (at > groups.size()) continue;
                String only = at == 0 ? null : groups.get(at - 1);
                int n = 0;
                for (int i = 0; i < io.github.noncontextual.playerecho.ui.PanelClick.LIST; i++) {
                    int index = PanelFixtures.kitAt(kp, i, kits);
                    if (index < 0) continue;
                    n++;
                    var shown = shownCategories.get(index);
                    if (only != null) ctx.assertTrue(only.equals(shown), "AC-KIT-4: filter " + only + " shows " + kits.get(index).name());
                }
                int matching = only == null ? seen.size() : categories.getOrDefault(only, 0);
                // pecho_ui_1214 §4.1：「全部」第一页头部插入 Totem of Dev 行，再分页
                boolean dev = only == null;
                ItemStack head = kp.getSlot(PanelClick.cell(0)).getItem();
                ctx.assertTrue(dev == (head.is(Items.TOTEM_OF_UNDYING) && head.getHoverName().getString().equals(tr("kit.dev"))),
                        "AC-KIT-4: filter " + only + " Dev row at the head: " + head);
                long expect = Math.min(KitPanel.PER_PAGE - (dev ? 1 : 0), matching);
                ctx.assertTrue(n == expect, "AC-KIT-4: filter " + only + " shows " + n + " expected " + expect);
            }
            // 兵种筛选下领 LAW 法警
            kp.clicked(KitPanel.FILTER, LEFT, ClickType.PICKUP, p);
            kp.clicked(KitPanel.FILTER, LEFT, ClickType.PICKUP, p);
            int slot = -1;
            for (int i = 0; i < io.github.noncontextual.playerecho.ui.PanelClick.LIST; i++) {
                int index = PanelFixtures.kitAt(kp, i, kits);
                if (index >= 0 && "troop:law_lawman.lettuce".equals(kits.get(index).builtin())) slot = i;
            }
            ctx.assertTrue(slot >= 0, "AC-KIT-4: LAW 法警 not on the troop page");
            // pecho_ui_1214 §1：军队模式以外的目录只给管理员，非管理员点格只提示
            CommandGameTests.op(p, false);
            kp.clicked(slot, RIGHT, ClickType.PICKUP, p);
            ctx.assertTrue(p.containerMenu == kp && LeaderNotify.pending(p).stream().anyMatch(m -> m.contains(Perm.OPS_ONLY)),
                    "AC-KIT-4: a non-operator is refused by the kit list: " + LeaderNotify.pending(p));
            CommandGameTests.op(p, true);
            kp.clicked(slot, RIGHT, ClickType.PICKUP, p);
            ctx.assertTrue(p.containerMenu instanceof KitEraPage, "AC-KIT-4: right-click opens the era page");
            var eras = (KitEraPage) p.containerMenu;
            CommandGameTests.op(p, false);
            eras.clicked(GtFixtures.eraSlot(ctx, eras, "troop:law_lawman.lettuce"), RIGHT, ClickType.PICKUP, p);
            ctx.assertTrue(p.containerMenu == eras, "AC-KIT-4: a non-operator cannot edit an era");
            CommandGameTests.op(p, true);
            eras.clicked(PanelClick.BACK, LEFT, ClickType.PICKUP, p);
            kp = (KitPanel) p.containerMenu;
            kp.clicked(slot, LEFT, ClickType.PICKUP, p);
            ctx.assertTrue(p.containerMenu == kp, "AC-KIT-4: after claiming the kit list stays open: " + p.containerMenu);

            ctx.assertTrue(p.getInventory().getItem(0).is(net.minecraft.world.item.Items.DIAMOND_SWORD) && p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD).is(net.minecraft.world.item.Items.DIAMOND_HELMET),
                    "AC-KIT-4: claiming LAW 法警 gave " + p.getInventory().getItem(0) + " / " + p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD));
            // 管理员看的列表才有左键领取行（Perm.kitClaim，作者 11-06 夜）
            KitPanel list = (KitPanel) p.containerMenu;
            ItemStack opCard = list.getSlot(kitFamilySlot(p, list, "troop:law_lawman.lettuce")).getItem();
            ctx.assertTrue(opCard != null && LoreAsserts.lines(opCard).contains(claimHint), "AC-KIT-13: operator hover lines for LAW 法警 " + (opCard == null ? null : LoreAsserts.dump(opCard)));
            KitPanel.open(p);
            KitPanel packs = (KitPanel) p.containerMenu;
            String id = "pe_test:fruit";
            int fruit = kitFamilySlot(p, packs, id);
            ctx.assertTrue(id.equals(LoreAsserts.kv(packs.getSlot(fruit).getItem(), "来源")), "AC-KIT-4: pack reference missing");
            packs.clicked(fruit, RIGHT, ClickType.PICKUP, p);
            ctx.assertTrue(p.containerMenu instanceof KitEraPage, "AC-KIT-4: pack details unavailable");
            var details = (KitEraPage) p.containerMenu;
            int item = GtFixtures.eraSlot(ctx, details, KitPacks.packId(id));
            details.clicked(item, RIGHT, ClickType.PICKUP, p);
            details.clicked(item, RIGHT, ClickType.QUICK_MOVE, p);
            ctx.assertTrue(p.containerMenu == details, "AC-KIT-4: pack items and ender must stay read-only even for OP");
            SoldierGameTests.log("AC-KIT-4: %d kits, %d cards on %d pages, filters and read-only pack ok, LAW 法警 claimed", kits.size(), seen.size(), want);
        }
    }
}
