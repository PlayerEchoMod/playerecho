package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.ui.KitPanel;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Tokens;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** kit 列表的垃圾桶（design/panel_rules.md 守则 13，作者 11-17）：点击都走 KitPanel.onSlotClick，同原版客户端发来的包 */
public class KitTrashGameTests {
    /** 玩家背包第 index 格在这个界面里的格号 */
    private static int slotOf(AbstractContainerMenu panel, Inventory inv, int index) {
        for (Slot s : panel.slots) if (s.container == inv && s.getContainerSlot() == index) return s.index;
        throw new IllegalStateException("no slot for inventory index " + index);
    }

    private static List<ItemStack> snapshot(AbstractContainerMenu panel) {
        List<ItemStack> out = new ArrayList<>();
        for (Slot s : panel.slots) out.add(s.getItem().copy());
        return out;
    }

    private static boolean same(List<ItemStack> a, List<ItemStack> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!ItemStack.matches(a.get(i), b.get(i))) return false;
        return true;
    }

    private static int count(Inventory inv, Item item) {
        int n = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).is(item)) n += inv.getItem(i).getCount();
        return n;
    }

    private static String last(ServerPlayer p) {
        var q = LeaderNotify.pending(p);
        return q.isEmpty() ? "" : q.get(q.size() - 1);
    }

    /**
     * ① 空手点垃圾桶：只提示，界面与背包逐格不变。② 从自己背包拿起一组圆石（真点击），鼠标上有东西时点筛选格：不执行、提示、东西还在鼠标上。
     * ③ 点垃圾桶：鼠标空了，背包里另一组圆石数量不变（没被放回背包），世界里没有掉落物，关界面后也没回来。提示都走动作栏
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_kit_trash", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void trashDestroysOnlyTheCursorStack(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String name = "gt_trash_item";
        LeaderPanelGameTests.run(ctx, name, (p, tick) -> {
            if (tick < 3) return false;
            var inv = p.getInventory();
            try {
                if (phase[0] == 0) {
                    inv.clearContent();
                    inv.setItem(3, new ItemStack(Items.COBBLESTONE, 16));
                    inv.setItem(4, new ItemStack(Items.COBBLESTONE, 32));
                    KitPanel.open(p);
                    ctx.assertTrue(p.containerMenu instanceof KitPanel, "fixture: the kit list is open");
                    var panel = (KitPanel) p.containerMenu;
                    ItemStack icon = panel.getSlot(KitPanel.TRASH).getItem();
                    ctx.assertTrue(icon.is(Items.LAVA_BUCKET) && icon.getHoverName().getString().equals("垃圾桶"), "slot 53 is the trash (a lava bucket): " + icon);
                    MessageLog.track(name);
                    // ① 空手点
                    var before = snapshot(panel);
                    panel.clicked(KitPanel.TRASH, 0, ClickType.PICKUP, p);
                    ctx.assertTrue(last(p).contains("先用鼠标拿起"), "empty-handed click only explains how to use it: " + LeaderNotify.pending(p));
                    ctx.assertTrue(p.containerMenu == panel && panel.getCarried().isEmpty() && same(before, snapshot(panel)),
                            "empty-handed click changes neither the panel nor the inventory");
                    at[0] = tick;
                    phase[0] = 1;
                    return false;
                }
                var panel = (KitPanel) p.containerMenu;
                if (phase[0] == 1) {
                    if (tick - at[0] < 2) return false;
                    // ② 真点击从背包拿起第 4 格
                    panel.clicked(slotOf(panel, inv, 4), 0, ClickType.PICKUP, p);
                    ctx.assertTrue(panel.getCarried().is(Items.COBBLESTONE) && panel.getCarried().getCount() == 32 && inv.getItem(4).isEmpty(),
                            "a left click on an own inventory slot picks the stack up: cursor " + panel.getCarried());
                    String filter = panel.getSlot(KitPanel.FILTER).getItem().getHoverName().getString();
                    panel.clicked(KitPanel.FILTER, 0, ClickType.PICKUP, p);
                    ctx.assertTrue(last(p).contains("鼠标上有物品") && panel.getSlot(KitPanel.FILTER).getItem().getHoverName().getString().equals(filter)
                            && panel.getCarried().getCount() == 32, "with something on the cursor another panel cell does nothing: " + LeaderNotify.pending(p));
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (tick - at[0] < 2) return false;
                    // ③ 点垃圾桶
                    panel.clicked(KitPanel.TRASH, 0, ClickType.PICKUP, p);
                    ctx.assertTrue(panel.getCarried().isEmpty(), "the cursor is empty after the trash click");
                    ctx.assertTrue(inv.getItem(3).is(Items.COBBLESTONE) && inv.getItem(3).getCount() == 16 && count(inv, Items.COBBLESTONE) == 16,
                            "the other stack is untouched and nothing went back into the inventory: " + count(inv, Items.COBBLESTONE));
                    ctx.assertTrue(last(p).startsWith("已销毁") && last(p).contains("×32"), "the action bar says what was destroyed: " + LeaderNotify.pending(p));
                    at[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                if (tick - at[0] < 5) return false;
                var drops = ctx.getLevel().getEntitiesOfClass(ItemEntity.class, ctx.getBounds().inflate(16), e -> e.getItem().is(Items.COBBLESTONE));
                ctx.assertTrue(drops.isEmpty(), "no dropped item in the world: " + drops.size());
                p.closeContainer();
                ctx.assertTrue(count(inv, Items.COBBLESTONE) == 16 && p.containerMenu.getCarried().isEmpty(), "closing the list brings nothing back: " + count(inv, Items.COBBLESTONE));
                ctx.assertTrue(!MessageLog.MSGS.isEmpty() && MessageLog.MSGS.stream().allMatch(MessageLog.Msg::overlay), "every notice went to the action bar: " + MessageLog.MSGS);
                MessageLog.stop();
                return true;
            } catch (RuntimeException failed) {
                MessageLog.stop();
                throw failed;
            }
        });
    }

    /** 两组对照共用的状态：首领、归属人（换成「前任」）、档案、兵、别人此刻领会走哪一支、地上和第三人身上有没有信物 */
    private static List<String> state(GameTestHelper ctx, LeaderArmy a, UUID former, String formerName, String soldierName, ServerPlayer watcher) {
        var server = ctx.getLevel().getServer();
        var soldier = server.getPlayerList().getPlayerByName(soldierName);
        var u = soldier == null ? null : NullArmy.unitOf(soldier);
        var plan = Tokens.plan(watcher, a);
        var team = server.getScoreboard().getPlayersTeam(formerName);
        int ground = ctx.getLevel().getEntitiesOfClass(ItemEntity.class, ctx.getBounds().inflate(16), e -> ArmyFixtures.isValid(e.getItem())).size();
        return List.of(
                "leader=" + (a.leader == null ? "none" : a.leader.equals(former) ? "former" : "other"),
                "holder=" + (former.equals(a.holder()) ? "former" : String.valueOf(a.holder())),
                "carried=" + Tokens.carried(a.faction), "away=" + Tokens.carriedAway(a.faction), "returning=" + ArmyFixtures.returning(a.faction),
                "soldier=" + (soldier != null && soldier.isAlive() && NullArmy.units().containsKey(soldierName)),
                "soldierArmy=" + (u != null && LeaderArmy.ofUnit(u) == a), "strength=" + NullArmy.strength(a),
                "plan=" + plan.branch() + " " + plan.line(),
                "formerTeam=" + (team == null ? null : team.getName()),
                "ground=" + ground, "watcherCarries=" + Tokens.carries(watcher, a.faction));
    }

    /**
     * 扔信物 = 首领死亡（守则 13）。对照组：B 带着 NULL 信物、军里 1 名兵，B 死亡（信物随消失诅咒消失）→ 记下状态；
     * A 领信物（接管）成为首领，在 kit 列表里把信物拿到鼠标上点垃圾桶 → 同样的状态（首领清空、归属人仍是前任、档案没人带着、兵还在且仍属这支军队、
     * 第三人 C 此刻领 = 接管同样的人数、地上没有信物），动作栏「你不再是 NULL 的首领，兵留在原地」
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_kit_trash_token", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void trashingTheTokenEqualsTheLeaderDying(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String name = "gt_trash_a", dier = "gt_trash_b", watcher = "gt_trash_c", army = LeaderArmy.ROOT_KEYED;
        List<String> names = new ArrayList<>();
        UUID[] dierId = {null};
        List<List<String>> died = new ArrayList<>();
        LeaderPanelGameTests.run(ctx, name, (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            var world = ctx.getLevel();
            var inv = leader.getInventory();
            LeaderArmy a = LeaderArmy.nul();
            Runnable finish = () -> TokenStateGameTests.end(ctx, names, List.of(), dierId[0] == null ? List.of() : List.of(dierId[0]), dier, watcher);
            try {
                if (phase[0] == 0) {
                    CritFixGameTests.spawn(ctx, dier, new Vec3(15.5, 1, 10.5), 0);
                    CritFixGameTests.spawn(ctx, watcher, new Vec3(5.5, 1, 10.5), 0);
                    phase[0] = 1;
                    return false;
                }
                var b = server.getPlayerList().getPlayerByName(dier);
                var c = server.getPlayerList().getPlayerByName(watcher);
                if (phase[0] == 1) {
                    if (b == null || c == null || b.tickCount < 5 || c.tickCount < 5) return false;
                    dierId[0] = b.getUUID();
                    b.getInventory().clearContent();
                    c.getInventory().clearContent();
                    // 放在背包里，不在手上：他受致命伤时图腾不会触发，人会死
                    b.getInventory().setItem(9, inv.removeItemNoUpdate(inv.getSelectedSlot()));
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (tick - at[0] < 3) return false;
                    ctx.assertTrue(b.getUUID().equals(a.leader) && b.getUUID().equals(a.holder()), "fixture: B leads the NULL army");
                    ctx.assertTrue(GtFixtures.troop(world, ctx.absoluteVec(new Vec3(15.5, 1, 14.5)), 0,
                            TroopFixture.SOLDIER, b.getUUID(), false, 4, a), "fixture: a soldier");
                    names.add(BotSpawning.lastSpawned);
                    phase[0] = 3;
                    return false;
                }
                var soldier = server.getPlayerList().getPlayerByName(names.get(0));
                if (phase[0] == 3) {
                    // 刚上线的玩家有 60 tick 的出生保护，打不死
                    if (soldier == null || NullArmy.unitOf(soldier) == null || soldier.tickCount < 10 || b.tickCount < 70) return false;
                    b.hurtServer(world, world.damageSources().generic(), 1000f);
                    at[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (phase[0] == 4) {
                    if (tick - at[0] < 5) return false;
                    ctx.assertTrue(b == null, "death group: B died");
                    died.add(state(ctx, a, dierId[0], dier, names.get(0), c));
                    // 之后谁领新信物谁接管
                    var claim = Tokens.claim(leader, a, false, false);
                    ctx.assertTrue(claim.done() && claim.branch() == Tokens.Branch.TAKEOVER, "A claims the token after the death: a takeover, " + claim.branch());
                    inv.setItem(0, claim.token());
                    at[0] = tick;
                    phase[0] = 5;
                    return false;
                }
                if (phase[0] == 5) {
                    if (tick - at[0] < 3) return false;
                    ctx.assertTrue(leader.getUUID().equals(a.leader) && leader.getUUID().equals(a.holder()), "fixture: A leads now");
                    ctx.assertTrue(soldier != null && ArmyFixtures.leads(leader, NullArmy.unitOf(soldier)), "fixture: the soldier stayed and follows A");
                    KitPanel.open(leader);
                    var panel = (KitPanel) leader.containerMenu;
                    MessageLog.track(name);
                    panel.clicked(slotOf(panel, inv, 0), 0, ClickType.PICKUP, leader);
                    ctx.assertTrue(ArmyFixtures.isValid(panel.getCarried()) && Tokens.carries(leader, army), "the token is on the cursor (still carried)");
                    panel.clicked(KitPanel.TRASH, 0, ClickType.PICKUP, leader);
                    String want = "已销毁 " + a.label() + " 信物：你不再是 " + a.label() + " 的首领，Bot 留在原地";  // 作者 11-17「别用 "兵"」：泛称改 Bot
                    ctx.assertTrue(panel.getCarried().isEmpty() && !Tokens.carries(leader, army), "the token is gone");
                    ctx.assertTrue(last(leader).equals(want), "the action bar names the army: " + LeaderNotify.pending(leader));
                    at[0] = tick;
                    phase[0] = 6;
                    return false;
                }
                if (tick - at[0] < 5) return false;
                var trashed = state(ctx, a, leader.getUUID(), name, names.get(0), c);
                ctx.assertTrue(a.leader == null, "after the trash nobody leads");
                ctx.assertTrue(trashed.equals(died.get(0)), "trashing the token leaves the same state as the leader dying:\n trash " + trashed + "\n death " + died.get(0));
                ctx.assertTrue(MessageLog.MSGS.stream().anyMatch(m -> m.overlay() && m.text().contains("你不再是")), "the notice went to the action bar: " + MessageLog.MSGS);
                finish.run();
                return true;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }
}
