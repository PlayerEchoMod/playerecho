package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.ArmyKits;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIssue;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 信物换手、被触发、领 kit（design/army_model.md S2.2、S2.7、S2.10）。对照组都在同一个测试里：只差「被触发的那一枚是不是信物」
 *「这个人有没有捡信物」「身上有没有信物」
 */
public class TokenChangeGameTests {
    private static void end(GameTestHelper ctx, List<String> soldiers, List<String> armies, String... players) {
        MinecraftServer server = ctx.getLevel().getServer();
        Dismissal.dismissWhere(server, q -> soldiers.contains(q.getName().getString().toLowerCase(Locale.ROOT)));
        for (String p : players) {
            var q = server.getPlayerList().getPlayerByName(p);
            if (q != null) {
                q.getInventory().clearContent();
                io.github.noncontextual.playerecho.army.GtArmies.releaseHolder(q.getUUID());
            }
            CritFixGameTests.kill(ctx, p);
        }
        for (String army : armies) io.github.noncontextual.playerecho.army.GtArmies.forget(army);
    }

    private static String soldier(GameTestHelper ctx, double x, double z, ServerPlayer owner, LeaderArmy army) {
        ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(x, 1, z)), 0,
                TroopFixture.SOLDIER, owner.getUUID(), false, 4, army), "fixture: soldier for " + army.faction);
        return BotSpawning.lastSpawned;
    }

    /**
     * S2.2：坠虚空按被触发的那一枚判。① 信物在背包里、副手的普通图腾弹掉，同一 tick 信物被挪进末影箱：军队不坠虚空；
     * ② 身上另有一支军队的信物，NULL 图腾在副手弹掉：NULL 军坠虚空、编号清空，另一支不动。①② 互为对照：差别只在被触发的那一枚是不是信物
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_token_pop_exact", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void onlyTheTokenThatPoppedVoidsItsArmy(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String id = "gt_pop";
        List<String> names = new ArrayList<>();
        LeaderPanelGameTests.run(ctx, "gt_pop_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            var world = ctx.getLevel();
            var inv = leader.getInventory();
            var chest = leader.getEnderChestInventory();
            try {
                LeaderArmy a = LeaderArmy.nul(), b = LeaderArmy.of(id);
                if (phase[0] == 0) {
                    names.add(soldier(ctx, 6.5, 8.5, leader, a));
                    phase[0] = 1;
                    return false;
                }
                var pa = server.getPlayerList().getPlayerByName(names.get(0));
                if (phase[0] == 1) {
                    if (pa == null || NullArmy.unitOf(pa) == null || pa.tickCount < 10 || leader.tickCount < 70) return false;
                    ItemStack token = leader.getMainHandItem().copy();
                    ctx.assertTrue(ArmyFixtures.isValid(token), "fixture: the leader holds the NULL token");
                    leader.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    inv.setItem(9, token);
                    leader.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                    leader.setHealth(1f);
                    leader.hurtServer(world, world.damageSources().generic(), 50f);
                    ctx.assertTrue(leader.isAlive() && leader.getOffhandItem().isEmpty() && ArmyFixtures.isValid(inv.getItem(9)), "fixture: the plain totem in the off hand popped, the token did not");
                    // 同一 tick 信物离开背包（进末影箱）：旧判法看到「信物不见了 + 用过图腾的次数涨了」就当成信物触发
                    chest.setItem(0, inv.removeItemNoUpdate(9));
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (tick - at[0] < 12) return false;
                    ctx.assertTrue(NullArmy.units().containsKey(names.get(0)) && pa != null && pa.isAlive(), "① a plain totem popping does not void the army, even when the token leaves the inventory in the same tick");
                    ctx.assertTrue(ArmyFixtures.isValid(chest.getItem(0)) && WorldState.root().has("totemId") && a.leader == null, "① the token is still the army's valid token, only not carried");
                    leader.setItemInHand(InteractionHand.OFF_HAND, chest.removeItemNoUpdate(0));
                    inv.setItem(9, Tokens.claim(leader, b, false, false).token());
                    at[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                if (phase[0] == 3) {
                    if (tick - at[0] < 5) return false;
                    ctx.assertTrue(leader.getUUID().equals(a.leader) && leader.getUUID().equals(b.leader), "fixture: he leads both armies");
                    names.add(soldier(ctx, 14.5, 8.5, leader, b));
                    at[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                var pb = server.getPlayerList().getPlayerByName(names.get(1));
                if (phase[0] == 4) {
                    if (pb == null || NullArmy.unitOf(pb) == null || pb.tickCount < 10 || tick - at[0] < 30) return false;
                    leader.setHealth(1f);
                    leader.hurtServer(world, world.damageSources().generic(), 50f);
                    ctx.assertTrue(leader.isAlive() && leader.getOffhandItem().isEmpty(), "fixture: the NULL token in the off hand popped");
                    ctx.assertTrue(!WorldState.root().has("totemId"), "② the popped army's token number is cleared at once");
                    at[0] = tick;
                    phase[0] = 5;
                    return false;
                }
                if (tick - at[0] < 12) return false;
                ctx.assertTrue(!NullArmy.units().containsKey(names.get(0)), "② the NULL army falls into the void when its own token pops");
                ctx.assertTrue(NullArmy.units().containsKey(names.get(1)) && pb != null && pb.isAlive(), "② the other army he leads is untouched");
                ctx.assertTrue(Tokens.heldArmies(leader).equals(List.of(id)) && leader.getUUID().equals(b.leader) && a.leader == null,
                        "② he still leads the other army and no longer the NULL army: " + Tokens.heldArmies(leader));
                end(ctx, names, List.of(id));
                return true;
            } catch (RuntimeException failed) {
                end(ctx, names, List.of(id));
                throw failed;
            }
        });
    }

    /**
     * S2.7：敌人夺走信物。乙在 NULL 军的反击记录、首领正在打的和一条攻击令里，他名下另一支军队正攻击 NULL 的兵；乙把图腾带上身之后 20 tick 内：
     * NULL 军不再记着他、攻击令取消、没有 NULL 兵以他为目标，他另一支军队指向 NULL 兵的攻击令也取消。对照：丙同样在反击记录里、没有捡信物 → 记录还在
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_token_holder_change", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void takingTheTokenStopsTheArmyChasingItsNewHolder(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String second = "gt_take_b", third = "gt_take_c", id = "gt_take";
        List<String> names = new ArrayList<>();
        LeaderPanelGameTests.run(ctx, "gt_take_a", (leaderA, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            long now = server.getTickCount();
            try {
                LeaderArmy a = LeaderArmy.nul(), b = LeaderArmy.of(id);
                if (phase[0] == 0) {
                    CritFixGameTests.spawn(ctx, second, new Vec3(14.5, 1, 14.5), 0);
                    CritFixGameTests.spawn(ctx, third, new Vec3(16.5, 1, 4.5), 0);
                    phase[0] = 1;
                    return false;
                }
                var leaderB = server.getPlayerList().getPlayerByName(second);
                var bystander = server.getPlayerList().getPlayerByName(third);
                if (leaderB == null || bystander == null || leaderB.tickCount < 5 || bystander.tickCount < 5) return false;
                if (phase[0] == 1) {
                    leaderB.getInventory().clearContent();
                    bystander.getInventory().clearContent();
                    for (var p : List.of(leaderB, bystander)) {
                        p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                        p.setHealth(1024);
                    }
                    leaderB.setItemInHand(InteractionHand.MAIN_HAND, Tokens.claim(leaderB, b, false, false).token());
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (tick - at[0] < 5) return false;
                    ctx.assertTrue(leaderB.getUUID().equals(b.holder()) && leaderA.getUUID().equals(a.holder()), "fixture: two holders");
                    names.add(soldier(ctx, 8.5, 12.5, leaderA, a));
                    names.add(soldier(ctx, 4.5, 4.5, leaderB, b));
                    phase[0] = 3;
                    return false;
                }
                var pa = server.getPlayerList().getPlayerByName(names.get(0));
                var pb = server.getPlayerList().getPlayerByName(names.get(1));
                if (pa == null || pb == null) return false;
                BotUnit ua = NullArmy.unitOf(pa), ub = NullArmy.unitOf(pb);
                if (ua == null || ub == null) return false;
                if (phase[0] == 3) {
                    if (pa.tickCount < 20 || pb.tickCount < 20) return false;
                    a.counter.hit(leaderB.getUUID(), now);
                    a.counter.hit(bystander.getUUID(), now);
                    a.leaderTargets.hit(leaderB.getUUID(), now);
                    var namesSet = MultiArmyGameTests.primary(leaderA, a, "5", "set", leaderB.getStringUUID(), pb.getStringUUID(), bystander.getStringUUID());
                    ctx.assertTrue(namesSet.ok() && a.primaryPick.primary(5).equals(java.util.Set.of(leaderB.getUUID(), pb.getUUID(), bystander.getUUID())),
                            "squad 5 records both kinds of online player under their actual UUIDs");
                    var missing = MultiArmyGameTests.primary(leaderA, a, "5", "set", "00000000-0000-4000-8000-000000000015");
                    ctx.assertTrue(!missing.ok() && a.primaryPick.primary(5).size() == 3, "primary cannot bind an offline UUID");
                    String offline = "00000000-0000-4000-8000-000000000015";
                    for (String state : List.of("enemy", "neutral")) {
                        var registration = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leaderA),
                                LeaderDispatcher.Action.of(a.faction, "faction", "enemy", "set", "player", offline, state));
                        ctx.assertTrue(registration.ok() && a.enemyPlayers.containsKey(java.util.UUID.fromString(offline)) == state.equals("enemy"),
                                "the independent enemy register still supports offline UUID " + state);
                    }
                    var r = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leaderA), new LeaderDispatcher.Action("null", "order", List.of("attack", leaderB.getStringUUID()), "4"));
                    ctx.assertTrue(r.ok() && a.squads[4].state.temp() != null, "fixture: the NULL army is ordered to attack the second leader: " + r.text());
                    at[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (phase[0] == 4) {
                    leaderB.setHealth(1024);
                    if (ua.target != leaderB) {
                        ctx.assertTrue(tick - at[0] < 200, "fixture: the NULL soldier never took the second leader as its target: " + ua.target);
                        return false;
                    }
                    // 他名下另一支军队对 NULL 的兵下了攻击令（下一 tick 就该因为成了自己人被取消）
                    var r = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leaderB), new LeaderDispatcher.Action(id, "order", List.of("attack", pa.getStringUUID()), "4"));
                    ctx.assertTrue(r.ok() && b.squads[4].state.temp() != null, "fixture: his own army is ordered to attack a NULL soldier: " + r.text());
                    // 夺走图腾
                    leaderB.getInventory().setItem(9, leaderA.getMainHandItem().copy());
                    leaderA.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    at[0] = tick;
                    phase[0] = 5;
                    return false;
                }
                leaderB.setHealth(1024);
                if (tick - at[0] < 20) return false;
                ctx.assertTrue(leaderB.getUUID().equals(a.holder()) && leaderB.getUUID().equals(a.leader), "fixture: the token changed holder");
                ctx.assertTrue(!a.counter.has(leaderB.getUUID(), now) && !a.leaderTargets.has(leaderB.getUUID(), now), "the army no longer has its new holder on record for retaliation");
                ctx.assertTrue(a.squads[4].state.temp() == null, "the attack order on him is dropped");
                ctx.assertTrue(ua.target != leaderB, "20 ticks later no soldier of the army targets him: " + ua.target);
                ctx.assertTrue(b.squads[4].state.temp() == null, "his other army's attack order on a soldier of this army is dropped");
                ctx.assertTrue(a.counter.has(bystander.getUUID(), now), "control: a third player who did not take the token is still on record");
                ctx.assertTrue(a.primaryPick.primary(5).equals(java.util.Set.of(bystander.getUUID())),
                        "new holder and his other army's Bot are removed, the independent target belongs to squad 5");
                ctx.assertTrue(!MultiArmyGameTests.primary(leaderA, a, "5", "clear").ok() && a.primaryPick.primary(5).contains(bystander.getUUID()),
                        "former holder cannot clear the inherited list");
                var heads = PanelGameTests.openPrimary(ctx, leaderB);
                ctx.assertTrue(StrikePanel.army(leaderB) == b, "main-hand token selects the second army while both tokens are carried");
                int pick = PanelGameTests.headCell(heads, bystander.getName().getString());
                ctx.assertTrue(pick >= 0, "ordinary Carpet player can be selected by the new holder");
                heads.clicked(pick, 0, net.minecraft.world.inventory.ClickType.PICKUP, leaderB);
                heads.clicked(heads.confirmSlot(), 0, net.minecraft.world.inventory.ClickType.PICKUP, leaderB);
                PanelGameTests.through(leaderB);
                ctx.assertTrue(b.primaryPick.primary(4).contains(bystander.getUUID()) && a.primaryPick.primary(4).isEmpty()
                        && a.primaryPick.primary(5).equals(java.util.Set.of(bystander.getUUID())), "all squads of the selected army do not include an additional held army");
                ctx.assertTrue(MultiArmyGameTests.primary(leaderB, a, "5", "clear").ok() && a.primaryPick.primary(5).isEmpty(), "new holder can clear inherited targets");
                end(ctx, names, List.of(id), second, third);
                return true;
            } catch (RuntimeException failed) {
                end(ctx, names, List.of(id), second, third);
                throw failed;
            }
        });
    }

    /**
     * S2.10：领 kit 保留身上所有信物。三件有效信物（一件在副手），领一套 36 格全满的 kit、再领首领 kit：三件都还在原来的格子、都有效，没有任何信物成为掉落物；
     * 除信物占着的格外逐格与 kit 相同。对照：身上没有信物的人领同一套 → 逐格相同
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_kit_keeps_tokens", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void claimingAKitKeepsEveryTokenWhereItIs(GameTestHelper ctx) {
        int[] phase = {0};
        String other = "gt_keep_b", second = "gt_keep_x", third = "gt_keep_y";
        LeaderPanelGameTests.run(ctx, "gt_keep_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            var inv = leader.getInventory();
            Runnable finish = () -> {
                for (ItemEntity e : ctx.getLevel().getEntitiesOfClass(ItemEntity.class, leader.getBoundingBox().inflate(12), e -> true)) e.discard();
                end(ctx, List.of(), List.of(second, third), other);
            };
            try {
                if (phase[0] == 0) {
                    CritFixGameTests.spawn(ctx, other, new Vec3(16.5, 1, 6.5), 0);
                    phase[0] = 1;
                    return false;
                }
                var plain = server.getPlayerList().getPlayerByName(other);
                if (plain == null || plain.tickCount < 5) return false;
                List<ItemStack> kit = new ArrayList<>();
                for (int i = 0; i < 36; i++) kit.add(new ItemStack(Items.COBBLESTONE, i + 1));
                kit.add(new ItemStack(Items.IRON_HELMET));
                kit.add(new ItemStack(Items.IRON_CHESTPLATE));
                kit.add(new ItemStack(Items.IRON_LEGGINGS));
                kit.add(new ItemStack(Items.IRON_BOOTS));
                kit.add(new ItemStack(Items.SHIELD));
                // 对照：身上没有信物的人领这一套 → 逐格相同
                plain.getInventory().clearContent();
                KitIssue.apply(plain, kit, null);
                for (int i = 0; i < 36; i++) ctx.assertTrue(ItemStack.matches(plain.getInventory().getItem(i), kit.get(i)), "control: slot " + i + " of a player without tokens equals the kit");
                ctx.assertTrue(plain.getOffhandItem().is(Items.SHIELD) && plain.getItemBySlot(EquipmentSlot.HEAD).is(Items.IRON_HELMET), "control: off hand and armour equal the kit");
                // 三件信物：NULL 在副手，另两支一件在快捷栏第 3 格、一件在背包第 9 格
                ItemStack nul = leader.getMainHandItem().copy();
                ItemStack t2 = Tokens.claim(leader, LeaderArmy.of(second), false, false).token();
                ItemStack t3 = Tokens.claim(leader, LeaderArmy.of(third), false, false).token();
                inv.clearContent();
                leader.setItemInHand(InteractionHand.OFF_HAND, nul);
                inv.setItem(3, t2);
                inv.setItem(9, t3);
                ctx.assertTrue(Tokens.heldArmies(leader).size() == 3, "fixture: three valid tokens: " + Tokens.heldArmies(leader));
                KitIssue.apply(leader, kit, null);
                check(ctx, leader, kit, second, third, "after a full 36-slot kit");
                // 被信物占住的三格里的 kit 物品没有空格可放：丢在脚下。丢的只会是 kit 物品
                var drops = ctx.getLevel().getEntitiesOfClass(ItemEntity.class, leader.getBoundingBox().inflate(8), e -> true);
                ctx.assertTrue(drops.stream().noneMatch(e -> Tokens.isToken(e.getItem())), "no token is ever dropped");
                ctx.assertTrue(drops.size() == 3, "the three kit items displaced by tokens are dropped at his feet: " + drops.size());
                // 再领首领 kit：带着 NULL 的信物 → 只换装备，三件信物原样
                String era = LeaderArmy.nullPreset().id();
                ctx.assertTrue(ArmyKits.claim(leader, Kits.spawnKit(server, "person:JamatoP.null_leader", leader.getUUID())) == null
                        && LeaderArmy.nullPreset().id().equals(era), "another era's equipment cannot switch the army");
                ctx.assertTrue(ItemStack.isSameItemSameComponents(leader.getOffhandItem(), nul) && ArmyFixtures.isValid(leader.getOffhandItem()), "after a leader kit the NULL token is the same one, still in the off hand");
                ctx.assertTrue(second.equals(Tokens.validArmy(inv.getItem(3))) && third.equals(Tokens.validArmy(inv.getItem(9))) && Tokens.heldArmies(leader).size() == 3,
                        "after a leader kit the other two tokens are still valid and in their slots: " + Tokens.heldArmies(leader));
                ctx.assertTrue(ctx.getLevel().getEntitiesOfClass(ItemEntity.class, leader.getBoundingBox().inflate(8), e -> Tokens.isToken(e.getItem())).isEmpty(), "still no token on the ground");
                finish.run();
                return true;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }

    private static void check(GameTestHelper ctx, ServerPlayer leader, List<ItemStack> kit, String second, String third, String when) {
        var inv = leader.getInventory();
        ctx.assertTrue(ArmyFixtures.isValid(leader.getOffhandItem()), when + ": the NULL token is still in the off hand");
        ctx.assertTrue(second.equals(Tokens.validArmy(inv.getItem(3))) && third.equals(Tokens.validArmy(inv.getItem(9))), when + ": the other two tokens are still in slots 3 and 9");
        for (int i = 0; i < 36; i++) if (i != 3 && i != 9)
            ctx.assertTrue(ItemStack.matches(inv.getItem(i), kit.get(i)), when + ": slot " + i + " equals the kit: " + inv.getItem(i));
        ctx.assertTrue(leader.getItemBySlot(EquipmentSlot.HEAD).is(Items.IRON_HELMET) && leader.getItemBySlot(EquipmentSlot.FEET).is(Items.IRON_BOOTS), when + ": armour equals the kit");
    }
}
