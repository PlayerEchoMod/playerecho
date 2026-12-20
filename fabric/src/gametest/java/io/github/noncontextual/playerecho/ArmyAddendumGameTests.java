package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.army.ArmyKits;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.Hostility;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderOrderSpec;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Relations;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.unit.MaceKit;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.CalloutAnswer;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.move.DescendWish;
import io.github.noncontextual.playerecho.kits.Kits;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.allay.Allay;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * 军队模型补稿 1115（docs/design/army_model_addendum_1115.md）：兵拿着信物（§1、§2）、别人领 = 接管（§7）、敌人表三层（§6、§8）。
 * 对照都在同一个测试里，只差一个条件
 */
public class ArmyAddendumGameTests {
    private static String soldier(GameTestHelper ctx, double x, double z, ServerPlayer owner, int squad, LeaderArmy army) {
        ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(x, 1, z)), 0,
                TroopFixture.SOLDIER, owner.getUUID(), false, squad, army), "fixture: a soldier for " + army.faction);
        return BotSpawning.lastSpawned;
    }

    private static ServerPlayer online(GameTestHelper ctx, String name) {
        var p = ctx.getLevel().getServer().getPlayerList().getPlayerByName(name);
        return p != null && NullArmy.unitOf(p) != null && p.tickCount >= 10 ? p : null;
    }

    /** 这名玩家（或兵）背包里这支军队的有效信物的格号；没有为 −1 */
    private static int tokenSlot(ServerPlayer p, String army) {
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) if (army.equals(Tokens.validArmy(inv.getItem(i)))) return i;
        return -1;
    }

    /** 他把信物扔在 at（相对坐标）：掉落物立刻可以被捡 */
    private static ItemEntity throwAt(GameTestHelper ctx, ServerPlayer p, Vec3 at) {
        int slot = tokenSlot(p, LeaderArmy.ROOT_KEYED);
        ctx.assertTrue(slot >= 0, "fixture: he carries the NULL token");
        ItemEntity e = p.drop(p.getInventory().removeItemNoUpdate(slot), false);
        Vec3 to = ctx.absoluteVec(at);
        e.setPos(to.x, to.y, to.z);
        e.setDeltaMovement(Vec3.ZERO);
        e.setPickUpDelay(0);
        return e;
    }

    private static List<ItemEntity> numberedOnTheGround(GameTestHelper ctx) {
        return ctx.getLevel().getEntitiesOfClass(ItemEntity.class, ctx.getBounds().inflate(16), e -> Tokens.isToken(e.getItem()));
    }

    private static Kits.Kit kit(ServerPlayer player, String builtin) {
        return Kits.list(player.level().getServer(), player.getUUID()).stream()
                .filter(k -> builtin.equals(k.builtin())).findFirst().orElseThrow();
    }

    /**
     * §1 第 1 行（作者 11-15「不如丢给小兵」）：首领把 NULL 图腾扔给自己的兵 → 兵捡起、背包里有、不进手；军队没有归属人、首领成了外人：
     * 不在成员表、不是兵的自己人、他打兵进反击记录。兵被打死 → 信物掉在原地（不随消失诅咒消失），能捡东西的尸壳 40 tick 捡不走；
     * 首领捡起 → 又是首领和归属人，反击记录里没有他。对照：扔之前他打兵不进反击记录
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_token_to_soldier", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void aTokenThrownToOwnSoldierMakesTheThrowerAnOutsider(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        List<String> names = new ArrayList<>();
        Husk[] husk = {null};
        LeaderPanelGameTests.run(ctx, "gt_tts_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            var world = ctx.getLevel();
            LeaderArmy a = LeaderArmy.nul();
            Runnable finish = () -> {
                if (husk[0] != null) husk[0].discard();
                for (ItemEntity e : world.getEntitiesOfClass(ItemEntity.class, ctx.getBounds().inflate(16), e -> true)) e.discard();
                a.counter.reset();
                TokenStateGameTests.end(ctx, names, List.of(), List.of());
            };
            try {
                if (phase[0] == 0) {
                    names.add(soldier(ctx, 12.5, 12.5, leader, 4, a));
                    phase[0] = 1;
                    return false;
                }
                var s = online(ctx, names.get(0));
                if (phase[0] == 1) {
                    if (s == null || s.tickCount < 70 || leader.tickCount < 70) return false;
                    ctx.assertTrue(leader.getUUID().equals(a.holder()) && a.enrolled(leader), "fixture: he leads and is the holder");
                    s.hurtServer(world, world.damageSources().playerAttack(leader), 1f);
                    ctx.assertTrue(!a.counter.has(leader.getUUID(), server.getTickCount()), "control: while he carries the token his hit is not recorded");
                    s.setHealth(s.getMaxHealth());
                    ItemEntity e = throwAt(ctx, leader, ctx.relativeVec(s.position()));
                    e.playerTouch(s);
                    ctx.assertTrue(e.isRemoved() && tokenSlot(s, a.faction) >= 0, "his own soldier picks the token up");
                    ctx.assertTrue(!a.faction.equals(Tokens.validArmy(s.getOffhandItem())) && !a.faction.equals(Tokens.validArmy(s.getMainHandItem())),
                            "the token is not in the soldier's hands");
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (tick - at[0] < 30) return false;
                    int slot = tokenSlot(s, a.faction);
                    ctx.assertTrue(slot >= 0 && slot != 40 && slot != s.getInventory().getSelectedSlot(), "30 ticks later the token is still in the pack, never in a hand: slot " + slot);
                    ctx.assertTrue(a.holder() == null && a.leader == null && names.get(0).equals(ArmyFixtures.bearer(a.faction)) && !Tokens.unowned(a.faction),
                            "the army has no holder, the soldier is recorded as the bearer, and it is not 'never owned'");
                    ctx.assertTrue(!a.enrolled(leader) && !Relations.friendly(s, leader), "the former leader is an outsider");
                    s.hurtServer(world, world.damageSources().playerAttack(leader), 1f);
                    ctx.assertTrue(a.counter.has(leader.getUUID(), server.getTickCount()), "his hit on the soldier now goes into the counter record (he gets hit back)");
                    husk[0] = ctx.spawn(EntityType.HUSK, ctx.relativeVec(s.position()));
                    husk[0].setNoAi(true);
                    husk[0].setInvulnerable(true);
                    husk[0].setPersistenceRequired();
                    husk[0].setCanPickUpLoot(true);
                    husk[0].setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
                    s.hurtServer(world, world.damageSources().fellOutOfWorld(), 1000f);
                    at[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                if (phase[0] == 3) {
                    if (tick - at[0] < 40) return false;
                    var ground = numberedOnTheGround(ctx);
                    ctx.assertTrue(ground.size() == 1 && Tokens.validArmy(ground.get(0).getItem()) != null, "the killed bearer dropped the token where it died: " + ground.size());
                    ctx.assertTrue(husk[0].getMainHandItem().isEmpty() && !ground.get(0).isRemoved(), "a husk that picks things up does not take it in 40 ticks");
                    ctx.assertTrue(ArmyFixtures.bearer(a.faction) == null, "the bearer is forgotten");
                    ground.get(0).setPickUpDelay(0);
                    ground.get(0).playerTouch(leader);
                    ctx.assertTrue(ground.get(0).isRemoved() && Tokens.carries(leader, a.faction), "fixture: he picks it up");
                    at[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (tick - at[0] < 3) return false;
                ctx.assertTrue(leader.getUUID().equals(a.leader) && leader.getUUID().equals(a.holder()) && a.enrolled(leader), "whoever picks it up leads again");
                ctx.assertTrue(!a.counter.has(leader.getUUID(), server.getTickCount()), "and he is taken out of the counter record");
                finish.run();
                return true;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }

    /**
     * B6：别的军队的兵站在 NULL 信物上捡不起；独立单位同样。对照：NULL 自己的兵捡得起
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_token_other_army", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void anotherArmysSoldierCannotPickTheTokenUp(GameTestHelper ctx) {
        int[] phase = {0};
        String id = "gt_tok_b";
        List<String> names = new ArrayList<>();
        LeaderPanelGameTests.run(ctx, "gt_toa_a", (leader, tick) -> {
            if (tick < 3) return false;
            var world = ctx.getLevel();
            LeaderArmy a = LeaderArmy.nul();
            Runnable finish = () -> {
                for (ItemEntity e : world.getEntitiesOfClass(ItemEntity.class, ctx.getBounds().inflate(16), e -> true)) e.discard();
                TokenStateGameTests.end(ctx, names, List.of(id), List.of());
            };
            try {
                if (phase[0] == 0) {
                    names.add(soldier(ctx, 6.5, 12.5, leader, 4, LeaderArmy.of(id)));
                    names.add(soldier(ctx, 14.5, 12.5, leader, 4, a));
                    phase[0] = 1;
                    return false;
                }
                var other = online(ctx, names.get(0));
                var own = online(ctx, names.get(1));
                if (other == null || own == null) return false;
                ItemEntity e = throwAt(ctx, leader, ctx.relativeVec(other.position()));
                e.playerTouch(other);
                ctx.assertTrue(!e.isRemoved() && tokenSlot(other, a.faction) < 0, "a soldier of another army does not pick the NULL token up");
                e.playerTouch(own);
                ctx.assertTrue(e.isRemoved() && tokenSlot(own, a.faction) >= 0, "control: the NULL army's own soldier does");
                finish.run();
                return true;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }

    /**
     * §1 第 3 行与作者 11-15 晚的改定（NULL 图腾只在兵背包里、不进手，排在它自己的普通图腾后面）：拿着信物的兵带两枚普通图腾，
     * 两次致命伤弹掉的都是普通图腾，每次之后军队还在、兵还在、信物还有效；第三次致命伤打死它，信物掉在地上，军队照样不坠虚空
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_token_soldier_pop", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void aBearersTotemPopNeverVoidsTheArmy(GameTestHelper ctx) {
        int[] phase = {0}, at = {0}, pops = {0};
        List<String> names = new ArrayList<>();
        LeaderPanelGameTests.run(ctx, "gt_tsp_a", (leader, tick) -> {
            if (tick < 3) return false;
            var world = ctx.getLevel();
            LeaderArmy a = LeaderArmy.nul();
            Runnable finish = () -> {
                for (ItemEntity e : world.getEntitiesOfClass(ItemEntity.class, ctx.getBounds().inflate(16), e -> true)) e.discard();
                TokenStateGameTests.end(ctx, names, List.of(), List.of());
            };
            try {
                if (phase[0] == 0) {
                    names.add(soldier(ctx, 12.5, 12.5, leader, 4, a));
                    names.add(soldier(ctx, 6.5, 12.5, leader, 4, a));
                    phase[0] = 1;
                    return false;
                }
                var s = online(ctx, names.get(0));
                if (phase[0] == 1) {
                    if (s == null || online(ctx, names.get(1)) == null || s.tickCount < 70) return false;
                    var inv = s.getInventory();
                    for (int i = 0; i < inv.getContainerSize(); i++) if (ItemCaps.totem(inv.getItem(i))) inv.setItem(i, ItemStack.EMPTY);
                    inv.setItem(20, new ItemStack(Items.TOTEM_OF_UNDYING));
                    s.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                    ItemEntity e = throwAt(ctx, leader, ctx.relativeVec(s.position()));
                    e.playerTouch(s);
                    ctx.assertTrue(e.isRemoved() && tokenSlot(s, a.faction) >= 0, "fixture: the soldier carries the NULL token and two ordinary totems");
                    ctx.assertTrue(!ItemCaps.totem(s.getInventory().getItem(tokenSlot(s, a.faction))), "the token is not a totem to the soldier's skills");
                    // AG1128 R2 / D-T6：跳崖预算的「副手有图腾」也不把信物算进去（同一 tick 里换进副手再换回，兵来不及反应）
                    int ts = tokenSlot(s, a.faction);
                    ItemStack held = s.getOffhandItem(), token = inv.getItem(ts);
                    s.setItemInHand(InteractionHand.OFF_HAND, token);
                    inv.setItem(ts, held);
                    boolean tokenCounted = DescendWish.totem(s);
                    inv.setItem(ts, token);
                    s.setItemInHand(InteractionHand.OFF_HAND, held);
                    ctx.assertTrue(!tokenCounted, "the jump budget counts an off-hand token as a totem");
                    ctx.assertTrue(DescendWish.totem(s), "control: an ordinary off-hand totem still counts");
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (tick - at[0] < 20) return false;
                    // 致命伤要打在手上有普通图腾的时候：等兵自己的换图腾（TotemSwap）把背包里那枚补进副手，100 tick 没补就由测试放进去——
                    // 这里测的是信物永远不进手，不是换图腾的快慢
                    ctx.assertTrue(Tokens.validArmy(s.getOffhandItem()) == null && Tokens.validArmy(s.getMainHandItem()) == null, "the token never reaches a hand");
                    if (pops[0] < 2) {
                        if (!s.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
                            if (tick - at[0] < 100) return false;
                            var inv = s.getInventory();
                            for (int i = 0; i < 36 && !s.getOffhandItem().is(Items.TOTEM_OF_UNDYING); i++)
                                if (ItemCaps.totem(inv.getItem(i))) s.setItemInHand(InteractionHand.OFF_HAND, inv.removeItemNoUpdate(i));
                            ctx.assertTrue(s.getOffhandItem().is(Items.TOTEM_OF_UNDYING), "fixture: an ordinary totem left in the pack for the second pop");
                        }
                        s.setHealth(1f);
                        s.hurtServer(world, world.damageSources().generic(), 1000f);
                        pops[0]++;
                        ctx.assertTrue(s.isAlive() && NullArmy.units().containsKey(names.get(0)), "after pop " + pops[0] + " the bearer is alive");
                        at[0] = tick;
                        return false;
                    }
                    ctx.assertTrue(tokenSlot(s, a.faction) >= 0 && ArmyFixtures.bearer(a.faction) != null, "after two pops the token is still valid in the pack");
                    ctx.assertTrue(NullArmy.strength(a) == 2 && NullArmy.units().containsKey(names.get(1)), "neither pop voided the army");
                    var inv = s.getInventory();
                    for (int i = 0; i < inv.getContainerSize(); i++) if (ItemCaps.totem(inv.getItem(i))) inv.setItem(i, ItemStack.EMPTY);
                    s.hurtServer(world, world.damageSources().generic(), 1000f);
                    at[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                if (tick - at[0] < 15) return false;
                ctx.assertTrue(NullArmy.units().containsKey(names.get(1)) && online(ctx, names.get(1)) != null, "the bearer's death did not void the army: the other soldier stays");
                ctx.assertTrue(numberedOnTheGround(ctx).size() == 1 && Tokens.validArmy(numberedOnTheGround(ctx).get(0).getItem()) != null, "the token lies on the ground, still valid");
                finish.run();
                return true;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }

    /**
     * §1 第 6 行：拿着信物的兵被遣散 → 信物在它最后的位置成为掉落物，不跟着它离场
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_token_soldier_leaves", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void aDismissedBearerLeavesTheTokenBehind(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        Vec3[] last = {null};
        List<String> names = new ArrayList<>();
        LeaderPanelGameTests.run(ctx, "gt_tsl_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            LeaderArmy a = LeaderArmy.nul();
            Runnable finish = () -> {
                for (ItemEntity e : ctx.getLevel().getEntitiesOfClass(ItemEntity.class, ctx.getBounds().inflate(16), e -> true)) e.discard();
                TokenStateGameTests.end(ctx, names, List.of(), List.of());
            };
            try {
                if (phase[0] == 0) {
                    names.add(soldier(ctx, 12.5, 12.5, leader, 4, a));
                    phase[0] = 1;
                    return false;
                }
                var s = online(ctx, names.get(0));
                if (phase[0] == 1) {
                    if (s == null) return false;
                    ItemEntity e = throwAt(ctx, leader, ctx.relativeVec(s.position()));
                    e.playerTouch(s);
                    ctx.assertTrue(e.isRemoved(), "fixture: the soldier carries the token");
                    last[0] = s.position();
                    Dismissal.dismissAll(server, a);
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (tick - at[0] < 10) return false;
                var ground = numberedOnTheGround(ctx);
                ctx.assertTrue(server.getPlayerList().getPlayerByName(names.get(0)) == null, "fixture: the soldier left");
                ctx.assertTrue(ground.size() == 1 && Tokens.validArmy(ground.get(0).getItem()) != null && ground.get(0).position().distanceTo(last[0]) < 3,
                        "the token lies where the soldier was: " + ground.size());
                ctx.assertTrue(ArmyFixtures.bearer(a.faction) == null, "no bearer is recorded any more");
                finish.run();
                return true;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }

    /**
     * §7（作者 11-15「对」）：甲的信物在地上，乙显式领取 NULL 信物 → 一次点击；兵数不变、每个编队的命令是出兵默认（跟随乙）、编队的姿态不变；
     * 乙成为首领，甲是外人；甲捡起地上那枚旧的 → 被清掉。对照：领之前编队的命令是坚守原地
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_token_takeover", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void anotherPlayersClaimIsATakeover(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String other = "gt_tko_b";
        UUID[] otherId = {null};
        ItemEntity[] old = {null};
        String[] stance = {null};
        List<String> names = new ArrayList<>();
        LeaderPanelGameTests.run(ctx, "gt_tko_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            LeaderArmy a = LeaderArmy.nul();
            Runnable finish = () -> {
                for (ItemEntity e : ctx.getLevel().getEntitiesOfClass(ItemEntity.class, ctx.getBounds().inflate(16), e -> true)) e.discard();
                var b = server.getPlayerList().getPlayerByName(other);
                if (b != null) CommandGameTests.op(b, false);
                TokenStateGameTests.end(ctx, names, List.of(), otherId[0] == null ? List.of() : List.of(otherId[0]), other);
            };
            try {
                if (phase[0] == 0) {
                    CritFixGameTests.spawn(ctx, other, new Vec3(16.5, 1, 6.5), 0);
                    names.add(soldier(ctx, 12.5, 12.5, leader, 4, a));
                    names.add(soldier(ctx, 8.5, 12.5, leader, 5, a));
                    phase[0] = 1;
                    return false;
                }
                var b = server.getPlayerList().getPlayerByName(other);
                if (b == null || b.tickCount < 5 || online(ctx, names.get(0)) == null || online(ctx, names.get(1)) == null) return false;
                if (phase[0] == 1) {
                    otherId[0] = b.getUUID();
                    b.getInventory().clearContent();
                    CommandGameTests.op(b, true);
                    a.squads[4].set(new UnitOrders.State(a.squads[4].state.stance(), new UnitOrders.Order("stand", null, null, 0), null));
                    stance[0] = a.squads[4].state.stance();
                    old[0] = throwAt(ctx, leader, new Vec3(4.5, 1, 4.5));
                    old[0].setPickUpDelay(32767);
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (tick - at[0] < 3) return false;
                    ctx.assertTrue(a.leader == null && leader.getUUID().equals(a.holder()) && "stand".equals(a.squads[4].state.order().type()), "fixture: the token is on the ground, squad 4 stands");
                    ctx.assertTrue(Tokens.plan(b, a).branch() == Tokens.Branch.TAKEOVER, "the token cell says takeover before the click");
                    String era = a.preset().id();
                    ctx.assertTrue(ArmyKits.claim(b, kit(b, "person:JamatoP.null_leader")) == null && tokenSlot(b, a.faction) < 0
                            && a.preset().id().equals(era) && leader.getUUID().equals(a.holder()) && ArmyFixtures.isValid(old[0].getItem()),
                            "equipment alone cannot take over, change era or invalidate the dropped token");
                    var claim = Tokens.claim(b, a, true, false);
                    ctx.assertTrue(claim.done() && claim.branch() == Tokens.Branch.TAKEOVER, "one explicit claim: " + claim.line());
                    b.setItemInHand(InteractionHand.OFF_HAND, claim.token());
                    ctx.assertTrue(tokenSlot(b, a.faction) >= 0, "the new holder carries the token");
                    ctx.assertTrue(NullArmy.strength(a) == 2 && NullArmy.units().containsKey(names.get(0)) && NullArmy.units().containsKey(names.get(1)), "every soldier stays");
                    ctx.assertTrue(LeaderOrderSpec.get().defOrder().equals(a.squads[4].state.order().type()) && stance[0].equals(a.squads[4].state.stance()),
                            "squad orders are back to the default, stances unchanged");
                    ctx.assertTrue(Tokens.validArmy(old[0].getItem()) == null, "the token on the ground is void");
                    at[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                if (phase[0] == 3) {
                    if (tick - at[0] < 5) return false;
                    ctx.assertTrue(b.getUUID().equals(a.leader) && b.getUUID().equals(a.holder()), "the claimer leads");
                    for (String n : names) ctx.assertTrue(ArmyFixtures.leads(b, NullArmy.units().get(n)) && !ArmyFixtures.leads(leader, NullArmy.units().get(n)), n + " now belongs to the claimer");
                    ctx.assertTrue(!a.enrolled(leader), "the former holder is an outsider");
                    old[0].setPickUpDelay(0);
                    old[0].playerTouch(leader);
                    at[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (tick - at[0] < 3) return false;
                boolean any = false;
                for (int i = 0; i < leader.getInventory().getContainerSize(); i++) any |= Tokens.isToken(leader.getInventory().getItem(i));
                ctx.assertTrue(!any && b.getUUID().equals(a.holder()), "the old token he picked up is cleared and the takeover holds");
                finish.run();
                return true;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }

    /** B5：玩家把信物递给悦灵 → 被拒绝，信物留在手上。对照：递一个普通物品，悦灵收下 */
    @GameTest(environment = "fakesoldiers-gametest:ac_token_allay", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void anAllayIsNotHandedTheToken(GameTestHelper ctx) {
        Allay[] allay = {null};
        LeaderPanelGameTests.run(ctx, "gt_tal_a", (leader, tick) -> {
            if (tick < 3) return false;
            try {
                allay[0] = ctx.spawn(EntityType.ALLAY, new Vec3(11.5, 1, 10.5));
                allay[0].setNoAi(true);
                ItemStack token = leader.getMainHandItem();
                ctx.assertTrue(ArmyFixtures.isValid(token), "fixture: the token is in his main hand");
                leader.interactOn(allay[0], InteractionHand.MAIN_HAND);
                ctx.assertTrue(ArmyFixtures.isValid(leader.getMainHandItem()) && allay[0].getMainHandItem().isEmpty(), "the allay is not handed the token");
                ItemStack plain = leader.getInventory().removeItemNoUpdate(leader.getInventory().getSelectedSlot());
                leader.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COBBLESTONE));
                leader.interactOn(allay[0], InteractionHand.MAIN_HAND);
                ctx.assertTrue(allay[0].getMainHandItem().is(Items.COBBLESTONE), "control: a plain item is handed over");
                leader.getInventory().add(plain);
                return true;
            } finally {
                if (allay[0] != null) allay[0].discard();
            }
        });
    }

    /**
     * §8.2 / §8.5 三层：① 自己人永远不打；② 表里 敌对 / 中立；③ 姿态。路人玩家（表外 = 中立）在主动姿态下不被打，打了兵被还手；
     * 把另一名路人设成「敌对」→ 没动手也是可打的；旧「优先」按敌对读取且不参与距离排序；首领自己进了一个设成敌对的地图队伍 → 兵不打他。
     * §6：甲（NULL）把地图队伍设成敌对，另一支军队的兵不打那个队伍的人
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_enemy_table_layers", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void theEnemyTableHasThreeLayers(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String passer = "gt_etl_p", listed = "gt_etl_q", team = "gt_etl_red", id = "gt_etl_b";
        List<String> names = new ArrayList<>();
        LeaderPanelGameTests.run(ctx, "gt_etl_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            var world = ctx.getLevel();
            var sb = server.getScoreboard();
            LeaderArmy a = LeaderArmy.nul();
            Runnable finish = () -> {
                a.counter.reset();
                a.enemyPlayers.clear();
                a.enemyPlayerNames.clear();
                a.enemyTeams.remove(team);
                if (sb.getPlayerTeam(team) != null) sb.removePlayerTeam(sb.getPlayerTeam(team));
                TokenStateGameTests.end(ctx, names, List.of(id), List.of(), passer, listed);
            };
            try {
                if (phase[0] == 0) {
                    CritFixGameTests.spawn(ctx, passer, new Vec3(14.5, 1, 14.5), 0);
                    CritFixGameTests.spawn(ctx, listed, new Vec3(10.5, 1, 11.5), 0);
                    names.add(soldier(ctx, 10.5, 13.5, leader, 4, a));
                    names.add(soldier(ctx, 10.5, 6.5, leader, 4, LeaderArmy.of(id)));
                    phase[0] = 1;
                    return false;
                }
                var p = server.getPlayerList().getPlayerByName(passer);
                var q = server.getPlayerList().getPlayerByName(listed);
                var s = online(ctx, names.get(0));
                var other = online(ctx, names.get(1));
                if (p == null || q == null || s == null || other == null || s.tickCount < 70) return false;
                if (phase[0] == 1) {
                    p.getInventory().clearContent();
                    q.getInventory().clearContent();
                    ctx.assertTrue(Hostility.of(a, p) == Hostility.Level.NEUTRAL && !CalloutAnswer.enemyOf(s, p), "a passer-by is neutral: not attacked unprovoked");
                    p.setHealth(p.getMaxHealth());
                    s.hurtServer(world, world.damageSources().playerAttack(p), 1f);
                    Hostility.set(a, Hostility.Kind.PLAYER, q.getStringUUID(), Hostility.Level.ENEMY, listed);
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (tick - at[0] < 3) return false;
                    ctx.assertTrue(a.counter.has(p.getUUID(), server.getTickCount()) && CalloutAnswer.enemyOf(s, p), "the neutral passer-by who hit a soldier is hit back");
                    ctx.assertTrue(Hostility.of(a, q) == Hostility.Level.ENEMY && MaceKit.isEnemy(s, q), "a player listed as enemy is an enemy without having done anything");
                    var unit = NullArmy.unitOf(s);
                    var policy = BrainProbe.of(unit).legacy("targeting.simple", io.github.noncontextual.playerecho.brain.core.SimpleTargetPolicy.class);
                    int now = server.getTickCount(), scanPhase = unit.phase;
                    if (io.github.noncontextual.playerecho.brain.core.SimpleTargetPolicy.scanRadius(now, scanPhase, 16) <= 0) return false;
                    var actorAt = ctx.absoluteVec(new Vec3(10.5, 1, 13.5));
                    s.setPos(actorAt.x, actorAt.y, actorAt.z);
                    LeaderOrderGameTests.look(s, q.getEyePosition());
                    policy.relocated();
                    unit.calloutAnswer.sawLeaderFight(false, p.getId(), p.position(), now);
                    ctx.assertTrue(unit.targetPick.selectTarget(s) == q, "real host: nearer spatial candidate beats farther witnessed leader/attacker");
                    LeaderOrderGameTests.look(s, p.getEyePosition());
                    policy.select(now, () -> p.getId(), i -> false, () -> -1, () -> -1);
                    unit.calloutAnswer.sawLeaderFight(false, q.getId(), q.position(), now);
                    ctx.assertTrue(unit.targetPick.selectTarget(s) == p, "real host: valid current survives a nearer leader/event candidate");
                    var refused = StrikePanel.dispatchEach(leader, "faction", "enemy", "set", "player", q.getStringUUID(), "priority");
                    ctx.assertTrue(refused != null && !refused.ok()
                            && a.enemyPlayers.get(q.getUUID()) == Hostility.Level.ENEMY,
                            "the actual command rejects new priority settings without changing the table");
                    var listedTable = StrikePanel.dispatchEach(leader, "faction", "enemy", "list");
                    ctx.assertTrue(listedTable != null && listedTable.ok() && !listedTable.text().contains("优先"), "enemy list has no priority");
                    // ① 自己人压过表：首领进了一个设成敌对的地图队伍
                    var red = sb.addPlayerTeam(team);
                    Hostility.set(a, Hostility.Kind.TEAM, team, Hostility.Level.ENEMY, null);
                    sb.addPlayerToTeam(leader.getScoreboardName(), red);
                    sb.addPlayerToTeam(p.getScoreboardName(), red);
                    at[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                if (tick - at[0] < 3) return false;
                ctx.assertTrue(!CalloutAnswer.enemyOf(s, leader), "his own soldier never attacks him even in a team listed as enemy");
                ctx.assertTrue(MaceKit.isEnemy(s, p) && !MaceKit.isEnemy(other, p), "the NULL table lists the team; the other army's soldier does not treat its member as an enemy");
                ctx.assertTrue(Hostility.level(LeaderArmy.of(id), Hostility.Kind.TEAM, team) == Hostility.Level.NEUTRAL, "one army's table does not change another's");
                finish.run();
                return true;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }

    /** 旧优先 / 地空标记不能改变距离顺序，首领来源也不压过更近的合法候选。 */
    @GameTest(environment = "fakesoldiers-gametest:ac_enemy_table_layers", structure = "fakesoldiers-gametest:arena", maxTicks = 20)
    public void legacyPriorityDoesNotRankAcquisition(GameTestHelper ctx) {
        var scan = new io.github.noncontextual.playerecho.brain.core.SimpleTargetPolicy.Scan();
        scan.begin(10_000);
        scan.offer(1, 4);
        scan.offer(2, 900);
        scan.offer(3, 1);
        ctx.assertTrue(scan.size() == 3 && scan.id(0) == 3 && scan.id(1) == 1 && scan.id(2) == 2, "candidates use distance order");
        scan.reset();
        scan.begin(10_000);
        scan.offer(2, 4);
        scan.offer(1, 4);
        ctx.assertTrue(scan.size() == 2 && scan.id(0) == 1 && scan.id(1) == 2, "ties use entity id, independent of discovery order");
        ctx.succeed();
    }
}
