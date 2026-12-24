package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.ui.KitPanel;
import io.github.noncontextual.playerecho.ui.SpecialItemsPanel;
import io.github.noncontextual.playerecho.army.ArmyKits;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderClick;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderOrderSpec;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.DeploymentClaims;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.PearlRecord;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.kits.ArmyToolItem;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 没有在线首领时、切时期、领取（design/army_model.md §2.1 总则 3、§2.3、S3.6–S3.8）。对照组都在同一个测试里，只差一个条件
 */
public class TokenClaimGameTests {
    private static JsonObject batch(String id) {
        return WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).getAsJsonObject(id);
    }

    private static List<BotUnit> squad(int no) {
        LeaderArmy a = LeaderArmy.nul();
        return NullArmy.units().entrySet().stream().filter(e -> a.members.containsKey(e.getKey()) && a.squadOf(e.getKey()) == no).map(java.util.Map.Entry::getValue).toList();
    }

    private static void staged(GameTestHelper ctx, ServerPlayer owner, int squad, int count) {
        var server = ctx.getLevel().getServer();
        for (int i = 0; i < count; i++) ctx.assertTrue(GtFixtures.troop(GtStaging.world(owner), GtStaging.cell(owner), 0,
                TroopFixture.SOLDIER, owner.getUUID(), true, squad), "fixture: a staged soldier in squad " + squad);
    }

    /** 把他身上那枚 NULL 信物丢在脚下，捡不起来（测试自己决定什么时候捡） */
    static ItemEntity drop(GameTestHelper ctx, ServerPlayer p) {
        var inv = p.getInventory();
        int slot = -1;
        for (int i = 0; i < inv.getContainerSize() && slot < 0; i++) if (ArmyFixtures.isValid(inv.getItem(i))) slot = i;
        ctx.assertTrue(slot >= 0, "fixture: he carries the NULL token");
        ItemEntity e = p.drop(inv.removeItemNoUpdate(slot), false);
        e.setPickUpDelay(32767);
        return e;
    }

    static void pickUp(GameTestHelper ctx, ItemEntity item, ServerPlayer p) {
        item.setPickUpDelay(0);
        item.playerTouch(p);
        ctx.assertTrue(item.isRemoved() && Tokens.carries(p, LeaderArmy.ROOT_KEYED), "fixture: he picked the token up");
    }

    /** 这一批的成员都已到位（离开了待命维度）、装备还在托管里 */
    private static boolean landed(GameTestHelper ctx, List<BotUnit> members) {
        var server = ctx.getLevel().getServer();
        return members.stream().allMatch(u -> {
            var body = server.getPlayerList().getPlayer(u.id);
            return body != null && !GtStaging.standing(body) && EquipmentEscrow.held(body);
        });
    }

    private static String start(GameTestHelper ctx, ServerPlayer owner, int squad) {
        var server = ctx.getLevel().getServer();
        String prep = StealthTrace.prep(owner, Set.of(squad)), go = StealthTrace.start(owner);
        ctx.assertTrue(prep.startsWith("已分配") && go.startsWith("已开始"), "fixture: a stealth batch for squad " + squad + ": " + prep + " / " + go);
        return EquipmentEscrow.data(server.getPlayerList().getPlayer(squad(squad).get(0).id)).task();
    }

    private static boolean interrupted(String id) {
        return batch(id).has("interrupted");
    }

    /**
     * S3.6：没有在线首领时命令原样不动，等首领输入的批次不满 600 tick 只暂停、满了才中断。
     * ① 等左键的隐身批次，信物丢在地上 100 tick：批次还在，没人能下令；捡回后可以左键。
     * ② 信物丢在地上 700 tick：驻扎的编队仍是同一条命令、同一个点；另一批隐身出兵到 590 tick 还在，满 600 tick 中断、装备归还、兵在场；
     *    捡回后没有「已恢复为跟随你」。
     * ③ 首领带着信物下线满 600 tick：同样中断。
     * 对照：信物一直带着的那一段，批次一直在等左键
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_token_uncarried_orders", structure = "fakesoldiers-gametest:arena", maxTicks = 2600)
    public void withoutAnOnlineLeaderOrdersStayAndWaitingBatchesPauseThenAbort(GameTestHelper ctx) {
        int[] phase = {0}, at = {0}, seq = {0};
        String other = "gt_unc_b", army = LeaderArmy.ROOT_KEYED;
        String[] id = {null};
        UUID[] otherId = {null};
        ItemEntity[] token = {null};
        UnitOrders.Order[] hold = {null};
        List<String> names = new ArrayList<>();
        LeaderPanelGameTests.run(ctx, "gt_unc_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            LeaderArmy a = LeaderArmy.nul();
            long now = server.getTickCount();
            Runnable finish = () -> {
                for (ItemEntity e : ctx.getLevel().getEntitiesOfClass(ItemEntity.class, ctx.getBounds().inflate(16), e -> true)) e.discard();
                TokenStateGameTests.end(ctx, names, List.of(), otherId[0] == null ? List.of() : List.of(otherId[0]), other);
            };
            try {
                if (phase[0] == 0) {
                    ctx.assertTrue(Staging.platform(leader) == null, "fixture: staging platform");
                    CritFixGameTests.spawn(ctx, other, new Vec3(15.5, 1, 10.5), 0);
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(6.5, 1, 14.5)), 0,
                            TroopFixture.SOLDIER, leader.getUUID(), false, 5, a), "fixture: a soldier in squad 5");
                    names.add(BotSpawning.lastSpawned);
                    for (int no : new int[]{4, 6, 7}) staged(ctx, leader, no, 2);
                    phase[0] = 1;
                    return false;
                }
                var b = server.getPlayerList().getPlayerByName(other);
                if (phase[0] == 1) {
                    if (b == null || b.tickCount < 5 || squad(4).size() != 2 || squad(6).size() != 2 || squad(7).size() != 2 || squad(5).size() != 1) return false;
                    otherId[0] = b.getUUID();
                    b.getInventory().clearContent();
                    for (int no : new int[]{4, 6, 7}) for (BotUnit u : squad(no)) names.add(server.getPlayerList().getPlayer(u.id).getName().getString().toLowerCase(java.util.Locale.ROOT));
                    Vec3 p = ctx.absoluteVec(new Vec3(5.5, 1, 15.5));
                    var r = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), new LeaderDispatcher.Action("null", "order",
                            List.of("area", LeaderClick.num(p.x), LeaderClick.num(p.y), LeaderClick.num(p.z), "4"), "5"));
                    ctx.assertTrue(r.ok() && a.squads[5].state.order().type().equals("hold") && a.squads[5].state.order().dest() != null, "fixture: squad 5 holds a point: " + r.text());
                    hold[0] = a.squads[5].state.order();
                    seq[0] = a.squads[5].seq;
                    id[0] = start(ctx, leader, 4);
                    StealthTestClicks.arm(leader);
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (!landed(ctx, squad(4))) return false;
                    at[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                if (phase[0] == 3) {
                    if (tick - at[0] < 60) return false;
                    // 对照：信物一直带着，批次一直在等左键
                    ctx.assertTrue(!interrupted(id[0]) && !batch(id[0]).has("revealRequested") && landed(ctx, squad(4)), "control: while the token is carried the batch keeps waiting for the left click");
                    token[0] = drop(ctx, leader);
                    at[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (phase[0] == 4) {
                    if (tick - at[0] < 100) return false;
                    ctx.assertTrue(a.leader == null && leader.getUUID().equals(a.holder()), "fixture: the token has been on the ground for 100 ticks");
                    ctx.assertTrue(!interrupted(id[0]) && landed(ctx, squad(4)), "① 100 ticks without a leader: the waiting batch is still there, the soldiers still hidden");
                    var r = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), new LeaderDispatcher.Action("null", "order", List.of("area", "~", "~", "~", "4"), "5"));
                    ctx.assertTrue(!r.ok() && a.squads[5].seq == seq[0], "① nobody can give orders while nobody carries the token: " + r.text());
                    pickUp(ctx, token[0], leader);
                    at[0] = tick;
                    phase[0] = 5;
                    return false;
                }
                if (phase[0] == 5) {
                    if (tick - at[0] < LeaderClick.GESTURE_GAP + 3) return false;
                    ctx.assertTrue(leader.getUUID().equals(a.leader) && !interrupted(id[0]), "① he leads again and the batch is still waiting");
                    leader.connection.handleAnimate(new ServerboundSwingPacket(InteractionHand.MAIN_HAND));
                    ctx.assertTrue(batch(id[0]).has("revealRequested"), "① after picking the token back up he can give the left click");
                    phase[0] = 6;
                    return false;
                }
                if (phase[0] == 6) {
                    if (DeploymentFixtures.active()) return false;
                    id[0] = start(ctx, leader, 6);
                    phase[0] = 7;
                    return false;
                }
                if (phase[0] == 7) {
                    if (!landed(ctx, squad(6))) return false;
                    MessageLog.track(leader.getName().getString());
                    token[0] = drop(ctx, leader);
                    at[0] = tick;
                    phase[0] = 8;
                    return false;
                }
                if (phase[0] == 8) {
                    if (tick - at[0] < 590) return false;
                    ctx.assertTrue(!interrupted(id[0]) && landed(ctx, squad(6)), "② 590 ticks without a leader: the batch is only paused");
                    phase[0] = 9;
                    return false;
                }
                if (phase[0] == 9) {
                    if (tick - at[0] < 620) return false;
                    ctx.assertTrue(interrupted(id[0]), "② after 600 ticks without a leader the waiting batch is interrupted");
                    for (BotUnit u : squad(6)) {
                        var body = server.getPlayerList().getPlayer(u.id);
                        ctx.assertTrue(body != null && body.isAlive() && !EquipmentEscrow.held(body) && u.command.held() && GtStaging.standing(body),
                                "② its soldiers have their gear back and are on standby again: " + (body == null ? null : body.getName().getString()));
                    }
                    phase[0] = 10;
                    return false;
                }
                if (phase[0] == 10) {
                    if (tick - at[0] < 700) return false;
                    ctx.assertTrue(a.squads[5].state.order().same(hold[0]) && a.squads[5].seq == seq[0] && squad(5).size() == 1,
                            "② 700 ticks without a leader: the squad still has the same order at the same point: " + a.squads[5].state);
                    pickUp(ctx, token[0], leader);
                    at[0] = tick;
                    phase[0] = 11;
                    return false;
                }
                if (phase[0] == 11) {
                    if (tick - at[0] < 10) return false;
                    ctx.assertTrue(leader.getUUID().equals(a.leader) && a.squads[5].state.order().same(hold[0]) && a.squads[5].seq == seq[0], "② picking the token back up changes no order");
                    ctx.assertTrue(MessageLog.MSGS.stream().noneMatch(m -> m.text().contains("已恢复为跟随你")), "② and there is no 'resumed following you' notice: " + MessageLog.MSGS);
                    MessageLog.stop();
                    StealthTestClicks.arm(leader);
                    id[0] = start(ctx, leader, 7);
                    phase[0] = 12;
                    return false;
                }
                if (phase[0] == 12) {
                    if (!landed(ctx, squad(7)) || b == null) return false;
                    // 信物交给另一名玩家，他带着下线
                    var inv = leader.getInventory();
                    for (int i = 0; i < inv.getContainerSize(); i++) if (ArmyFixtures.isValid(inv.getItem(i))) b.getInventory().setItem(0, inv.removeItemNoUpdate(i));
                    at[0] = tick;
                    phase[0] = 13;
                    return false;
                }
                if (phase[0] == 13) {
                    if (tick - at[0] < 5) return false;
                    ctx.assertTrue(b != null && b.getUUID().equals(a.leader) && !interrupted(id[0]), "fixture: the batch follows the token to its new carrier");
                    CritFixGameTests.kill(ctx, other);
                    at[0] = tick;
                    phase[0] = 14;
                    return false;
                }
                if (phase[0] == 14) {
                    if (tick - at[0] < 590) return false;
                    ctx.assertTrue(b == null && a.leader == null && Tokens.carried(army) && !interrupted(id[0]), "③ the holder has been offline carrying the token for 590 ticks: the batch is only paused");
                    phase[0] = 15;
                    return false;
                }
                if (tick - at[0] < 620) return false;
                ctx.assertTrue(interrupted(id[0]) && squad(7).stream().allMatch(u -> !EquipmentEscrow.held(server.getPlayerList().getPlayer(u.id))),
                        "③ after 600 ticks with the holder offline the batch is interrupted and the gear returned");
                ctx.assertTrue(a.squads[5].state.order().same(hold[0]) && a.squads[5].seq == seq[0], "③ the squad's order is still the same");
                finish.run();
                return true;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }

    private static Kits.Kit kit(GameTestHelper ctx, String builtin) {
        return Kits.list(ctx.getLevel().getServer()).stream().filter(k -> builtin.equals(k.builtin())).findFirst().orElseThrow();
    }

    /**
     * 打开 kit 列表，翻到这套 kit 所在的页，返回它的格子。Kit 目录按 XXX 折叠（ontology §2、key_map_1217 §8），首领 kit 并进人物家族：
     * 列表格不是这套时，右键这一族打开它的全部套装页（KitEraPage），在那一页里找；左键那一格 = 领取这一套
     */
    private static int kitSlot(GameTestHelper ctx, ServerPlayer player, String builtin) {
        var kits = Kits.list(ctx.getLevel().getServer(), player.getUUID());
        String family = io.github.noncontextual.playerecho.kits.KitFamilies.family(builtin);
        KitPanel.open(player);
        var panel = (KitPanel) player.containerMenu;
        int fold = -1;
        for (int page = 0; page < panel.pages() && fold < 0; page++) {
            for (int slot = 0; slot < io.github.noncontextual.playerecho.ui.PanelClick.LIST && fold < 0; slot++) {
                int index = PanelFixtures.kitAt(panel, slot, kits);
                if (index < 0) continue;
                String shown = kits.get(index).builtin();
                if (builtin.equals(shown)) return slot;
                if (shown != null && family.equals(io.github.noncontextual.playerecho.kits.KitFamilies.family(shown))) fold = slot;
            }
            if (fold < 0) panel.clicked(KitPanel.NEXT, 0, ClickType.PICKUP, player);
        }
        if (fold >= 0) {
            panel.clicked(fold, 1, ClickType.PICKUP, player);
            if (player.containerMenu instanceof io.github.noncontextual.playerecho.ui.KitEraPage family_) {
                String first = PanelFixtures.kitAt(family_, io.github.noncontextual.playerecho.ui.PanelClick.cell(0));
                for (int page = 0; page < 30; page++) {
                    for (int slot = 0; slot < io.github.noncontextual.playerecho.ui.PanelClick.LIST; slot++) if (builtin.equals(PanelFixtures.kitAt(family_, slot))) return slot;
                    family_.clicked(io.github.noncontextual.playerecho.ui.PanelClick.NEXT, 0, ClickType.PICKUP, player);
                    if (java.util.Objects.equals(first, PanelFixtures.kitAt(family_, io.github.noncontextual.playerecho.ui.PanelClick.cell(0)))) break;
                }
            }
        }
        ctx.fail("kit must be visible in the list or its family page: " + builtin);
        return -1;
    }

    private static void claimNull(GameTestHelper ctx, ServerPlayer player, Tokens.Branch branch) {
        var claim = Tokens.claim(player, LeaderArmy.nul(), false, false);
        ctx.assertTrue(claim.done() && claim.branch() == branch, "explicit NULL claim: " + claim.line());
        ctx.assertTrue(player.getOffhandItem().isEmpty(), "the recipient has an empty off hand");
        player.setItemInHand(InteractionHand.OFF_HAND, claim.token());
    }

    private static String number(ItemStack token) {
        return token.getOrDefault(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.EMPTY).copyTag().getStringOr("null_totem", "");
    }

    private static ItemStack tokenOf(ServerPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) if (ArmyFixtures.isValid(inv.getItem(i))) return inv.getItem(i);
        return ItemStack.EMPTY;
    }

    private static String soldier(GameTestHelper ctx, double x, double z, ServerPlayer owner, TroopFixture rank, int squad) {
        ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(x, 1, z)), 0,
                rank, owner.getUUID(), false, squad, LeaderArmy.nul()), "fixture: a " + rank.key);
        return BotSpawning.lastSpawned;
    }

    private static boolean online(GameTestHelper ctx, String name) {
        var p = ctx.getLevel().getServer().getPlayerList().getPlayerByName(name);
        return p != null && NullArmy.unitOf(p) != null && p.tickCount >= 5;
    }

    /**
     * S3.7：领取另一位领袖（rc.4 的时期）的首领装备只换装。显式换领袖后原编号与在场 Wraith 不变，信物说明第一行「领袖 …」更新。
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_token_era_lore", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void onlyAnExplicitEraChangeUpdatesTokenLore(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String[] id = {null}, life = {null};
        List<String> names = new ArrayList<>();
        LeaderPanelGameTests.run(ctx, "gt_eralore_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            LeaderArmy a = LeaderArmy.nul();
            Runnable finish = () -> {
                leader.closeContainer();
                a.changePreset(server, "spokeishere");
                CommandGameTests.op(leader, false);
                TokenStateGameTests.end(ctx, names, List.of(), List.of());
            };
            try {
                if (phase[0] == 0) {
                    ctx.assertTrue(a.preset().id().equals("spokeishere"), "fixture: the NULL army starts in the Spoke era: " + a.preset().id());
                    names.add(soldier(ctx, 14.5, 12.5, leader, TroopFixture.WRAITH, 4));
                    phase[0] = 1;
                    return false;
                }
                if (phase[0] == 1) {
                    if (!online(ctx, names.get(0)) || !leader.getUUID().equals(a.leader)) return false;
                    CommandGameTests.op(leader, true);
                    ItemStack token = tokenOf(leader);
                    id[0] = number(token);
                    life[0] = StagedBots.life(names.getFirst());
                    var lore = LoreAsserts.raw(token).lines();
                    ctx.assertTrue(lore.size() == 4 && lore.get(0).getString().equals("领袖 SpokeIsHere"), "the token's first lore line is its army's leader: " + lore);
                    // 对照：同一时期的首领 kit，一次点击、只换装备
                    String same = ArmyKits.claim(leader, kit(ctx, "person:SpokeIsHere.null_leader"));
                    ctx.assertTrue(same == null && a.preset().id().equals("spokeishere") && number(tokenOf(leader)).equals(id[0]) && !leader.getMainHandItem().isEmpty(),
                            "control: the same era's leader kit takes one click and only changes equipment: " + same);
                    leader.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(net.minecraft.world.item.Items.DIRT));
                    GtFixtures.click(leader, kitSlot(ctx, leader, "person:JamatoP.null_leader"));
                    ctx.assertTrue(!leader.getMainHandItem().is(net.minecraft.world.item.Items.DIRT)
                            && a.preset().id().equals("spokeishere") && number(tokenOf(leader)).equals(id[0])
                            && leader.getUUID().equals(a.holder()), "one click equips JamatoP and keeps the Spoke token");
                    ctx.assertTrue(a.changePreset(server, "jamatop") && a.preset().id().equals("jamatop")
                            && number(tokenOf(leader)).equals(id[0]), "explicit era change preserves the token number");

                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (tick - at[0] < 3) return false;
                var lore = LoreAsserts.raw(tokenOf(leader)).lines();
                ctx.assertTrue(lore.size() == 4 && lore.get(0).getString().equals("领袖 JamatoP"), "the token's first lore line follows the leader: " + lore);
                ctx.assertTrue(leader.getUUID().equals(a.leader) && life[0].equals(StagedBots.life(names.getFirst())) && online(ctx, names.get(0)),
                        "he still leads and the Wraith that was on the field stays");
                finish.run();
                return true;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }

    /**
     * S3.8：信物在在线的甲身上，乙可换装，信物格与命令拒绝乙接管并提示甲的名字。拒领不改背包与兵力。
     * 甲带着信物下线（TOKOFF1213）：乙领 = 接管，兵留下，甲的旧信物作废。管理员命令带 force 对在线的甲：接管，甲的旧信物下一 tick 被清掉。
     * 对照：信物在地上时领取成功
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_token_first_come", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void whoeverCarriesTheTokenCannotBeDisplacedByAClaim(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String holder = "gt_fc_h", third = "gt_fc_c", army = LeaderArmy.ROOT_KEYED;
        UUID[] holderId = {null}, thirdId = {null};
        ItemStack[] old = {null};
        ItemEntity[] ground = {null};
        List<String> names = new ArrayList<>();
        LeaderPanelGameTests.run(ctx, "gt_fc_a", (asker, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            LeaderArmy a = LeaderArmy.nul();
            Runnable finish = () -> {
                CommandGameTests.op(asker, false);
                for (ItemEntity e : ctx.getLevel().getEntitiesOfClass(ItemEntity.class, ctx.getBounds().inflate(16), e -> true)) e.discard();
                List<UUID> ids = new ArrayList<>();
                if (holderId[0] != null) ids.add(holderId[0]);
                if (thirdId[0] != null) ids.add(thirdId[0]);
                TokenStateGameTests.end(ctx, names, List.of(), ids, holder, third);
            };
            try {
                if (phase[0] == 0) {
                    CritFixGameTests.spawn(ctx, holder, new Vec3(15.5, 1, 10.5), 0);
                    phase[0] = 1;
                    return false;
                }
                var h = server.getPlayerList().getPlayerByName(holder);
                if (phase[0] < 4 && (h == null || h.tickCount < 5)) return false;
                if (phase[0] == 1) {
                    holderId[0] = h.getUUID();
                    h.getInventory().clearContent();
                    old[0] = tokenOf(asker).copy();
                    h.getInventory().setItem(9, asker.getInventory().removeItemNoUpdate(asker.getInventory().getSelectedSlot()));
                    CommandGameTests.op(asker, true);
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (tick - at[0] < 3) return false;
                    ctx.assertTrue(h.getUUID().equals(a.leader) && h.getUUID().equals(a.holder()), "fixture: the other player carries the token and leads");
                    names.add(soldier(ctx, 15.5, 14.5, h, TroopFixture.SOLDIER, 4));
                    phase[0] = 3;
                    return false;
                }
                if (phase[0] == 3) {
                    if (!online(ctx, names.get(0))) return false;
                    // 在线一组
                    ctx.assertTrue(ArmyKits.claim(asker, kit(ctx, "person:SpokeIsHere.null_leader")) == null && tokenOf(asker).isEmpty()
                            && h.getUUID().equals(a.holder()) && Tokens.carries(h, army),
                            "equipment is available without displacing the carrier");
                    var before = Kits.snapshotAll(asker);
                    var viaToken = Tokens.claim(asker, a, true, false);
                    var viaCommand = CommandGameTests.run(CommandGameTests.asOp(asker), "playerecho give totem null confirm");
                    ctx.assertTrue(!viaToken.done() && viaToken.branch() == Tokens.Branch.REFUSED && viaToken.line().contains(holder) && !viaToken.line().contains("已下线"), "online: the token entry is refused: " + viaToken.line());
                    ctx.assertTrue(viaCommand.result() == 0 && viaCommand.out().strings().stream().anyMatch(s -> s.contains(holder)), "online: the command is refused: " + viaCommand.out().strings());
                    ctx.assertTrue(Tokens.plan(asker, LeaderArmy.nul()).branch() == Tokens.Branch.REFUSED, "online: the token cell says so before the click");
                    var after = Kits.snapshotAll(asker);
                    boolean untouched = before.size() == after.size();
                    for (int i = 0; untouched && i < before.size(); i++) untouched = ItemStack.matches(before.get(i), after.get(i));
                    ctx.assertTrue(untouched && Tokens.carries(h, army) && NullArmy.units().containsKey(names.get(0)) && NullArmy.strength(a) == 1,
                            "online: the refused player got nothing, the carrier keeps his token and his soldier");
                    CritFixGameTests.kill(ctx, holder);
                    at[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (phase[0] == 4) {
                    if (tick - at[0] < 5) return false;
                    ctx.assertTrue(h == null && Tokens.carriedAway(army), "fixture: the carrier went offline with the token");
                    // 下线一组（TOKOFF1213）
                    ctx.assertTrue(Tokens.plan(asker, a).branch() == Tokens.Branch.TAKEOVER, "offline: the token entry says takeover");
                    asker.getInventory().clearContent();
                    claimNull(ctx, asker, Tokens.Branch.TAKEOVER);
                    ctx.assertTrue(!tokenOf(asker).isEmpty() && !number(tokenOf(asker)).equals(number(old[0])), "offline takeover issues a new token");
                    ctx.assertTrue(NullArmy.units().containsKey(names.get(0)) && NullArmy.strength(a) == 1 && Tokens.validArmy(old[0]) == null,
                            "offline: a takeover, the soldier stays and the offline carrier's token is void");
                    at[0] = tick;
                    phase[0] = 5;
                    return false;
                }
                if (phase[0] == 5) {
                    if (tick - at[0] < 3) return false;
                    ctx.assertTrue(asker.getUUID().equals(a.leader) && asker.getUUID().equals(a.holder()), "offline: the claimer now leads");
                    CritFixGameTests.spawn(ctx, third, new Vec3(5.5, 1, 10.5), 0);
                    names.add(soldier(ctx, 8.5, 14.5, asker, TroopFixture.SOLDIER, 4));
                    phase[0] = 6;
                    return false;
                }
                var c = server.getPlayerList().getPlayerByName(third);
                if (phase[0] == 6) {
                    if (c == null || c.tickCount < 5 || !online(ctx, names.get(1))) return false;
                    thirdId[0] = c.getUUID();
                    c.getInventory().clearContent();
                    old[0] = tokenOf(asker).copy();
                    var forced = CommandGameTests.run(CommandGameTests.asOp(c), "playerecho give totem force");
                    ctx.assertTrue(forced.result() == 1 && !tokenOf(c).isEmpty() && NullArmy.units().containsKey(names.get(1)), "force against an online carrier: a takeover, his soldiers stay, the new token is on the operator");
                    at[0] = tick;
                    phase[0] = 7;
                    return false;
                }
                if (phase[0] == 7) {
                    if (tick - at[0] < 3) return false;
                    boolean any = false;
                    for (int i = 0; i < asker.getInventory().getContainerSize(); i++) any |= Tokens.isToken(asker.getInventory().getItem(i));
                    ctx.assertTrue(!any, "the former carrier's old token is removed on the next tick");
                    ctx.assertTrue(c.getUUID().equals(a.leader) && c.getUUID().equals(a.holder()), "the operator leads");
                    // 对照：信物在地上
                    ground[0] = drop(ctx, c);
                    at[0] = tick;
                    phase[0] = 8;
                    return false;
                }
                if (phase[0] == 8) {
                    if (tick - at[0] < 3) return false;
                    ctx.assertTrue(a.leader == null && !Tokens.carried(army), "fixture: the token lies on the ground");
                    claimNull(ctx, asker, Tokens.Branch.TAKEOVER);
                    ctx.assertTrue(!tokenOf(asker).isEmpty() && Tokens.validArmy(ground[0].getItem()) == null,
                            "claiming while the old token is on the ground invalidates it");
                    at[0] = tick;
                    phase[0] = 9;
                    return false;
                }
                if (tick - at[0] < 3) return false;
                ctx.assertTrue(asker.getUUID().equals(a.leader) && asker.getUUID().equals(a.holder()), "control: the claimer leads");
                finish.run();
                return true;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }

    private static JsonObject prepared() {
        for (var row : WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).entrySet())
            if (row.getValue() instanceof JsonObject record && PearlRecord.text(record, "kind").equals("stealth") && PearlRecord.text(record, "state").equals("prepared")) return record;
        return null;
    }

    /**
     * S3.8 + 补稿 §7（作者 11-15）：无人携带时接管保留在场、待命、待上线的成员，命令回默认。
     * 领装备不改变信物、批次、门或时期。只有持有人在信物格确认重发才解散，清空背包后本人重领仍是接管。
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_token_reclaim_disbands", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void claimingAgainDisbandsTheOldArmy(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String other = "gt_reclaim_b";
        UUID[] otherId = {null};
        ItemStack[] old = {null};
        String[] queued = {null};
        JsonObject[] record = {null};
        BlockPos chestAt = new BlockPos(13, 1, 13);
        List<String> names = new ArrayList<>();
        LeaderPanelGameTests.run(ctx, "gt_reclaim_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            LeaderArmy a = LeaderArmy.nul();
            Runnable finish = () -> {
                ctx.setBlock(chestAt, Blocks.AIR);
                if (NullStrike.job != null) DeploymentFixtures.abort();
                a.squads[5].name = null;
                a.changePreset(server, "spokeishere");
                CommandGameTests.op(leader, false);
                var b = server.getPlayerList().getPlayerByName(other);
                if (b != null) { b.closeContainer(); CommandGameTests.op(b, false); }
                TokenStateGameTests.end(ctx, names, List.of(), otherId[0] == null ? List.of() : List.of(otherId[0]), other);
            };
            try {
                if (phase[0] == 0) {
                    ctx.assertTrue(Staging.platform(leader) == null && a.preset().id().equals("spokeishere"), "fixture: staging platform, Spoke era");
                    CritFixGameTests.spawn(ctx, other, new Vec3(15.5, 1, 10.5), 0);
                    a.squads[5].name = "GT 保留";
                    names.add(soldier(ctx, 6.5, 14.5, leader, TroopFixture.SOLDIER, 5));
                    staged(ctx, leader, 4, 1);
                    phase[0] = 1;
                    return false;
                }
                var b = server.getPlayerList().getPlayerByName(other);
                if (b == null || b.tickCount < 5) return false;
                if (phase[0] == 1) {
                    if (squad(5).size() != 1 || squad(4).size() != 1 || !online(ctx, names.get(0))) return false;
                    otherId[0] = b.getUUID();
                    b.getInventory().clearContent();
                    CommandGameTests.op(b, true);
                    names.add(server.getPlayerList().getPlayer(squad(4).get(0).id).getName().getString().toLowerCase(java.util.Locale.ROOT));
                    String prep = StealthTrace.prep(leader, Set.of(4));
                    record[0] = prepared();
                    ctx.assertTrue(prep.startsWith("已分配") && record[0] != null, "fixture: a prepared stealth batch: " + prep);
                    String gate = NullStrike.start(leader, a);
                    ctx.assertTrue(NullStrike.job != null && NullStrike.job.army == a, "fixture: an open gate: " + gate);
                    // 对照：带着信物的人领同一套首领 kit，一名兵都没少
                    String same = ArmyKits.claim(leader, kit(ctx, "person:SpokeIsHere.null_leader"));
                    ctx.assertTrue(same == null && NullArmy.strength(a) == 2 && NullStrike.job != null && PearlRecord.text(record[0], "state").equals("prepared"),
                            "control: the carrier claiming his leader kit loses no soldier, no gate, no batch: " + same);
                    old[0] = tokenOf(leader).copy();
                    ctx.setBlock(chestAt, Blocks.CHEST);
                    var chest = (ChestBlockEntity) ctx.getLevel().getBlockEntity(ctx.absolutePos(chestAt));
                    var inv = leader.getInventory();
                    for (int i = 0; i < inv.getContainerSize(); i++) if (ArmyFixtures.isValid(inv.getItem(i))) chest.setItem(0, inv.removeItemNoUpdate(i));
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (tick - at[0] < 3) return false;
                    ctx.assertTrue(a.leader == null && leader.getUUID().equals(a.holder()) && !Tokens.carried(a.faction), "fixture: the token is in a chest");
                    // 排队上线的一名：登记了、假人还没连上
                    queued[0] = soldier(ctx, 7.5, 15.5, leader, TroopFixture.SOLDIER, 5);
                    ctx.assertTrue(NullArmy.strength(a) == 3 && !NullArmy.units().containsKey(queued[0]), "fixture: one on the field, one on standby, one still joining");
                    String pending = StagedBots.pendingLife(queued[0]);
                    // 只换装备的入口（命令与换装共用）；装备列表左键会接管，见 kit_token_oneclick_1216
                    ctx.assertTrue(ArmyKits.claim(b, kit(ctx, "person:JamatoP.null_leader")) == null, "equipment-only claim");
                    a.squads[5].set(new UnitOrders.State(a.squads[5].state.stance(), new UnitOrders.Order("stand", null, null, 0), null));
                    ctx.assertTrue(NullArmy.strength(a) == 3 && NullStrike.job != null && a.preset().id().equals("spokeishere") && tokenOf(b).isEmpty() && Tokens.validArmy(old[0]) != null,
                            "equipment leaves the unclaimed army and gate intact");
                    b.getInventory().clearContent();
                    SpecialItemsPanel.open(b);
                    GtFixtures.click(b, SpecialItemsPanel.TOTEM);
                    ctx.assertTrue(NullArmy.strength(a) == 3 && NullArmy.units().containsKey(names.get(0)) && NullArmy.units().containsKey(names.get(1))
                            && pending != null && pending.equals(StagedBots.pendingLife(queued[0])), "explicit takeover retains all three lives");
                    ctx.assertTrue(Tokens.validArmy(old[0]) == null && !tokenOf(b).isEmpty() && a.preset().id().equals("spokeishere"),
                            "takeover replaces the token without switching era");
                    b.closeContainer();
                    ctx.assertTrue("GT 保留".equals(a.squads[5].name) && LeaderArmy.nul() == a && LeaderOrderSpec.get().defOrder().equals(a.squads[5].state.order().type()),
                            "squad names stay, the army object is the same, the orders are back to the default (follow the new leader)");
                    at[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                if (phase[0] == 3) {
                    if (tick - at[0] < 60) return false;
                    ctx.assertTrue(NullArmy.units().containsKey(queued[0]), "the soldier that was still joining came online into the taken-over army");
                    ctx.assertTrue(server.getPlayerList().getPlayerByName(names.get(0)) != null && b.getUUID().equals(a.leader) && b.getUUID().equals(a.holder()), "the old soldiers are still there and the claimer leads");
                    ctx.assertTrue(!a.enrolled(leader) && !a.ledBy(leader.getUUID()), "the former holder is an outsider now");
                    names.add(queued[0]);
                    Dismissal.disband(server, a);
                    // 另一组：带着的人点特殊物品页的信物格两次
                    names.add(soldier(ctx, 15.5, 14.5, b, TroopFixture.SOLDIER, 5));
                    phase[0] = 4;
                    return false;
                }
                if (phase[0] == 4) {
                    if (!online(ctx, names.get(3))) return false;
                    old[0] = tokenOf(b).copy();
                    KitPanel.open(b);
                    GtFixtures.click(b, KitPanel.SPECIAL);
                    GtFixtures.click(b, io.github.noncontextual.playerecho.ui.PanelClick.cell(0));
                    ctx.assertTrue(b.containerMenu instanceof SpecialItemsPanel, "fixture: the special items page");
                    GtFixtures.click(b, SpecialItemsPanel.TOTEM);
                    ctx.assertTrue(NullArmy.units().containsKey(names.get(3)) && number(tokenOf(b)).equals(number(old[0])), "token cell, first click: nothing changes");
                    GtFixtures.click(b, SpecialItemsPanel.TOTEM);
                    ctx.assertTrue(!NullArmy.units().containsKey(names.get(3)) && Tokens.validArmy(old[0]) == null && !tokenOf(b).isEmpty() && !number(tokenOf(b)).equals(number(old[0])),
                            "token cell, second click by the carrier himself: the army is disbanded and a new token issued");
                    b.closeContainer();
                    at[0] = tick;
                    phase[0] = 5;
                    return false;
                }
                if (phase[0] == 5) {
                    if (tick - at[0] < 3) return false;
                    names.add(soldier(ctx, 15.5, 15.5, b, TroopFixture.SOLDIER, 5));
                    phase[0] = 6;
                    return false;
                }
                if (phase[0] == 6) {
                    if (!online(ctx, names.get(4))) return false;
                    // 另一组：信物被清掉（/clear）之后本人重领
                    b.getInventory().clearContent();
                    at[0] = tick;
                    phase[0] = 7;
                    return false;
                }
                if (tick - at[0] < 3) return false;
                ctx.assertTrue(a.leader == null && !Tokens.carried(a.faction), "fixture: the token no longer exists");
                claimNull(ctx, b, Tokens.Branch.TAKEOVER);
                ctx.assertTrue(NullArmy.units().containsKey(names.get(4)) && !tokenOf(b).isEmpty(),
                        "after /clear a single claim returns control and keeps the soldier");
                finish.run();
                return true;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }

    /**
     * S3.8：图腾弹掉后的重领不解散。NULL 图腾在首领手上被触发：普通兵坠虚空，Wraith 与 _slicee 留下；之后另一名玩家显式领取 NULL 信物，
     * 只点一次就领到，留下的两名仍在场、认他为首领
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_token_reclaim_after_pop", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void afterThePopAClaimOnlyIssuesATokenAndTheSurvivorsFollowTheClaimer(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String other = "gt_pop2_b";
        UUID[] otherId = {null};
        List<String> names = new ArrayList<>();
        List<String> lives = new ArrayList<>();
        LeaderPanelGameTests.run(ctx, "gt_pop2_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            var world = ctx.getLevel();
            LeaderArmy a = LeaderArmy.nul();
            Runnable finish = () -> {
                var b = server.getPlayerList().getPlayerByName(other);
                if (b != null) CommandGameTests.op(b, false);
                TokenStateGameTests.end(ctx, names, List.of(), otherId[0] == null ? List.of() : List.of(otherId[0]), other);
            };
            try {
                if (phase[0] == 0) {
                    CritFixGameTests.spawn(ctx, other, new Vec3(15.5, 1, 10.5), 0);
                    names.add(soldier(ctx, 6.5, 14.5, leader, TroopFixture.SOLDIER, 4));
                    names.add(soldier(ctx, 8.5, 14.5, leader, TroopFixture.WRAITH, 4));
                    ctx.assertTrue(GtFixtures.spawn(world, ctx.absoluteVec(new Vec3(10.5, 1, 14.5)), 0,
                            GtFixtures.SLICEE, leader.getUUID(), false, -1), "fixture: _slicee");
                    names.add(GtFixtures.SLICEE.nick().toLowerCase(java.util.Locale.ROOT));
                    phase[0] = 1;
                    return false;
                }
                var b = server.getPlayerList().getPlayerByName(other);
                if (b == null || b.tickCount < 5) return false;
                if (phase[0] == 1) {
                    if (!online(ctx, names.get(0)) || !online(ctx, names.get(1)) || !online(ctx, names.get(2)) || leader.tickCount < 70) return false;
                    for (String name : names) lives.add(StagedBots.life(name));
                    var slicee = NullArmy.units().get(names.get(2));
                    ctx.assertTrue(GtFixtures.defaultTroop(NullArmy.units().get(names.get(0)), TroopFixture.SOLDIER)
                            && GtFixtures.defaultTroop(NullArmy.units().get(names.get(1)), TroopFixture.WRAITH)
                            && TroopFixture.of(slicee) == null
                            && slicee.spec.placement().matches(GtFixtures.SLICEE.row(), GtFixtures.SLICEE.bot(), leader.getUUID(), false),
                            "soldier, Wraith and auxiliary have distinct treatments");
                    otherId[0] = b.getUUID();
                    b.getInventory().clearContent();
                    CommandGameTests.op(b, true);
                    ItemStack token = leader.getMainHandItem().copy();
                    leader.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    leader.setItemInHand(InteractionHand.OFF_HAND, token);
                    leader.setHealth(1f);
                    leader.hurtServer(world, world.damageSources().generic(), 50f);
                    ctx.assertTrue(leader.isAlive() && leader.getOffhandItem().isEmpty(), "fixture: the NULL token popped in its carrier's hand");
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (tick - at[0] < 12) return false;
                    ctx.assertTrue(!NullArmy.units().containsKey(names.get(0)) && NullArmy.units().containsKey(names.get(1)) && NullArmy.units().containsKey(names.get(2)),
                            "fixture: the ordinary soldier fell into the void, the Wraith and _slicee stay");
                    ctx.assertTrue(Tokens.plan(b, a).branch() == Tokens.Branch.ISSUE, "with no token left a claim only issues one");
                    claimNull(ctx, b, Tokens.Branch.ISSUE);
                    ctx.assertTrue(!tokenOf(b).isEmpty() && NullArmy.strength(a) == 2, "one claim keeps both survivors");
                    at[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                if (tick - at[0] < 5) return false;
                ctx.assertTrue(b.getUUID().equals(a.leader) && b.getUUID().equals(a.holder()), "the claimer leads the NULL army");
                for (int i = 1; i <= 2; i++) {
                    BotUnit u = NullArmy.units().get(names.get(i));
                    ctx.assertTrue(u != null && u.incarnation.equals(lives.get(i)) && online(ctx, names.get(i)) && b.getUUID().equals(NullArmy.obeyed(u)) && NullArmy.commands(b, u) && !ArmyFixtures.leads(leader, u),
                            "the survivor " + names.get(i) + " is still on the field and obeys the claimer, not the former leader");
                }
                finish.run();
                return true;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }

    /** 他身上（主背包 36 格 + 盔甲 + 副手，不看潜影盒里）满足 what 的物品件数 */
    private static int count(ServerPlayer p, java.util.function.Predicate<ItemStack> what) {
        int n = 0;
        for (ItemStack s : Kits.snapshotAll(p)) if (!s.isEmpty() && what.test(s)) n += s.getCount();
        return n;
    }

    private static String where(ServerPlayer p, net.minecraft.world.item.Item item) {
        List<String> out = new ArrayList<>();
        var all = Kits.snapshotAll(p);
        for (int i = 0; i < all.size(); i++) if (all.get(i).is(item)) out.add(i + ":" + Tokens.validArmy(all.get(i)) + "/" + ArmyToolItem.army(all.get(i)) + "/" + EquipmentFixtures.hornVariant(all.get(i)));
        return out.toString();
    }

    /** Claim each army explicitly. Re-equipping a holder must preserve one token and replace the matching shield and horn. */
    @GameTest(environment = "fakesoldiers-gametest:ac_leader_kit_no_dupes", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void aLeaderKitNeverHandsOutTheTokenOrTheHornTwice(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        final String law = "law", nether = "nether", nul = LeaderArmy.ROOT_KEYED;
        LeaderPanelGameTests.run(ctx, "gt_lkit_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            Runnable finish = () -> {
                LeaderArmy.nul().changePreset(server, "spoke");
                TokenStateGameTests.end(ctx, List.of(), List.of(law, nether), List.of(leader.getUUID()));
            };
            try {
                if (tick - at[0] < 3) return false;
                int nullTokens = count(leader, s -> nul.equals(Tokens.validArmy(s))), lawTokens = count(leader, s -> law.equals(Tokens.validArmy(s))),
                        netherTokens = count(leader, s -> nether.equals(Tokens.validArmy(s))),
                        plainShields = count(leader, s -> s.is(net.minecraft.world.item.Items.SHIELD) && Tokens.validArmy(s) == null),
                        nullHorns = count(leader, s -> s.is(net.minecraft.world.item.Items.GOAT_HORN) && nul.equals(ArmyToolItem.army(s))),
                        lawHorns = count(leader, s -> s.is(net.minecraft.world.item.Items.GOAT_HORN) && law.equals(ArmyToolItem.army(s))),
                        plainHorns = count(leader, s -> s.is(net.minecraft.world.item.Items.GOAT_HORN) && !SpokeSupplies.markedHorn(s));
                String seen = "shields " + where(leader, net.minecraft.world.item.Items.SHIELD) + " horns " + where(leader, net.minecraft.world.item.Items.GOAT_HORN);
                switch (phase[0]) {
                    case 0 -> {
                        String no = ArmyKits.claim(leader, kit(ctx, "person:SpokeIsHere.null_leader"));
                        ctx.assertTrue(no == null, "fixture: the Spoke leader kit is claimed: " + no);
                    }
                    case 1 -> {
                        List<ItemStack> spoke = Kits.effective(server, "person:SpokeIsHere.null_leader");
                        int kitShields = 0;
                        for (ItemStack s : spoke) if (s.is(net.minecraft.world.item.Items.SHIELD)) kitShields += s.getCount();
                        ctx.assertTrue(nullTokens == 1 && nullHorns == 1 && plainHorns == 0 && plainShields == kitShields,
                                "Spoke: one NULL totem, one marked NULL horn, the kit's own " + kitShields + " shield(s): tokens " + nullTokens + " horns " + nullHorns + "+" + plainHorns + " plain shields " + plainShields + " " + seen);
                        String no = GtFixtures.claim(leader, law, null, "person:LettuceK.law_leader");
                        ctx.assertTrue(no == null, "fixture: explicit LAW claim with LettuceK equipment: " + no);
                    }
                    case 2, 3 -> {
                        String when = phase[0] == 2 ? "LettuceK (new token)" : "LettuceK again (equipment only)";
                        // 副手已是 NULL 图腾（Spoke 那次放进去的）：LAW 信物进背包，kit 的盾不再另发
                        ctx.assertTrue(lawTokens == 1 && plainShields == 0 && Tokens.validArmy(leader.getOffhandItem()) != null,
                                when + ": one shield, the valid LAW token; a token stays in the off hand: LAW tokens " + lawTokens + " plain shields " + plainShields + " " + seen);
                        ctx.assertTrue(lawHorns == 1 && plainHorns == 0 && "ponder".equals(EquipmentFixtures.hornVariant(Kits.snapshotAll(leader).stream()
                                        .filter(s -> s.is(net.minecraft.world.item.Items.GOAT_HORN) && law.equals(ArmyToolItem.army(s))).findFirst().orElse(ItemStack.EMPTY))),
                                when + ": one Ponder horn tagged for LAW and no untagged horn: LAW horns " + lawHorns + " plain " + plainHorns + " " + seen);
                        // generation_1206 G3.2：领 kit 只留信物，别的军队的工具（NULL 号角）清掉
                        ctx.assertTrue(nullTokens == 1 && nullHorns == 0, when + ": the NULL totem stays once and the NULL horn is cleared (G3.2): " + nullTokens + " / " + nullHorns + " " + seen);
                        String no = phase[0] == 2 ? GtFixtures.claim(leader, law, null, "person:LettuceK.law_leader")
                                : GtFixtures.claim(leader, nether, null, "person:ClownPierce.nether_leader");
                        ctx.assertTrue(no == null, "fixture: the next leader kit is claimed: " + no);
                    }
                    default -> {
                        ctx.assertTrue(netherTokens == 1 && lawTokens == 1 && nullTokens == 1 && plainShields == 0,
                                "ClownPierce: its token replaces the kit's shield; each army's token once: nether " + netherTokens + " LAW " + lawTokens + " NULL " + nullTokens + " plain shields " + plainShields + " " + seen);
                        finish.run();
                        return true;
                    }
                }
                at[0] = tick;
                phase[0]++;
                return false;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }
}
