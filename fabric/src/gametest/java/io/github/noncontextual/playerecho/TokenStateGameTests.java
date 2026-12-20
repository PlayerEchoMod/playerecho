package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.army.ArmyTeams;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 信物的状态（design/army_model.md §2.2 状态表、S3.2–S3.5）：信物在哪 → 谁是首领 → 档案里记着什么。
 * 对照组都在同一个测试里，只差一个条件
 */
public class TokenStateGameTests {
    static void end(GameTestHelper ctx, List<String> soldiers, List<String> armies, List<UUID> holders, String... players) {
        MinecraftServer server = ctx.getLevel().getServer();
        MessageLog.stop();
        Dismissal.dismissWhere(server, q -> soldiers.contains(q.getName().getString().toLowerCase(Locale.ROOT)));
        for (String p : players) {
            var q = server.getPlayerList().getPlayerByName(p);
            if (q != null) {
                q.closeContainer();
                q.getInventory().clearContent();
                q.getEnderChestInventory().clearContent();
                io.github.noncontextual.playerecho.army.GtArmies.releaseHolder(q.getUUID());
            }
            CritFixGameTests.kill(ctx, p);
        }
        for (UUID holder : holders) io.github.noncontextual.playerecho.army.GtArmies.releaseHolder(holder);
        for (String army : armies) io.github.noncontextual.playerecho.army.GtArmies.forget(army);
    }

    static JsonObject saved(GameTestHelper ctx) {
        try {
            var path = ctx.getLevel().getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve(WorldState.FILE);
            return com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(path)).getAsJsonObject();
        } catch (java.io.IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static boolean onNullTeam(MinecraftServer server, String name) {
        var team = server.getScoreboard().getPlayersTeam(name);
        return team != null && ArmyTeams.TEAM.equals(team.getName());
    }

    /**
     * S3.2：「带着」只定义一次。信物依次放到鼠标上、自带合成格 → 一直是首领，5 tick 内没有任何通知、队伍不变；
     * 末影箱、背包里的潜影盒、箱子 → 没有首领，归属人不变，档案记成没人带着；另一名玩家从箱子取出 → 他成为首领；
     * 他带着下线 → 没有在线首领、档案仍记着他带着，写出再读回不丢。对照：信物在主背包时的同一组断言
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_token_places", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void whereTheTokenIsDecidesWhoLeads(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String other = "gt_place_b", army = LeaderArmy.ROOT_KEYED;
        BlockPos chestAt = new BlockPos(13, 1, 13);
        UUID[] otherId = {null};
        LeaderPanelGameTests.run(ctx, "gt_place_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            var inv = leader.getInventory();
            LeaderArmy a = LeaderArmy.nul();
            Runnable finish = () -> {
                ctx.setBlock(chestAt, Blocks.AIR);
                end(ctx, List.of(), List.of(), otherId[0] == null ? List.of() : List.of(otherId[0]), other);
            };
            try {
                if (phase[0] == 0) {
                    CritFixGameTests.spawn(ctx, other, new Vec3(15.5, 1, 10.5), 0);
                    phase[0] = 1;
                    return false;
                }
                var second = server.getPlayerList().getPlayerByName(other);
                if (phase[0] < 8 && (second == null || second.tickCount < 5)) return false;
                if (phase[0] == 1) {
                    second.getInventory().clearContent();
                    otherId[0] = second.getUUID();
                    // 对照：信物在主背包（主手）
                    ctx.assertTrue(leader.getUUID().equals(a.leader) && leader.getUUID().equals(a.holder()) && Tokens.carried(army) && onNullTeam(server, leader.getScoreboardName()),
                            "control: with the token in the inventory he is the leader, the holder, recorded as carrying, on the army team");
                    ctx.assertTrue(Tokens.plan(second, a).branch() == Tokens.Branch.REFUSED, "control: while he carries it nobody else can claim this faction");
                    MessageLog.track(leader.getName().getString());
                    leader.containerMenu.setCarried(inv.removeItemNoUpdate(inv.getSelectedSlot()));
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (tick - at[0] < 5) return false;
                if (phase[0] == 2) {
                    ctx.assertTrue(Tokens.heldArmies(leader).equals(List.of(army)) && leader.getUUID().equals(a.leader) && Tokens.carried(army),
                            "on the cursor: still carried, still the leader");
                    ctx.assertTrue(MessageLog.MSGS.isEmpty() && onNullTeam(server, leader.getScoreboardName()), "on the cursor: no notice in 5 ticks, same team: " + MessageLog.MSGS);
                    var grid = leader.inventoryMenu.getCraftSlots();
                    grid.setItem(0, leader.containerMenu.getCarried().copy());
                    leader.containerMenu.setCarried(ItemStack.EMPTY);
                    at[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                if (phase[0] == 3) {
                    ctx.assertTrue(Tokens.carries(leader, army) && leader.getUUID().equals(a.leader) && Tokens.carried(army),
                            "in the 2x2 crafting grid: still carried, still the leader");
                    ctx.assertTrue(Tokens.plan(second, a).branch() == Tokens.Branch.REFUSED, "in the crafting grid: still refused to others");
                    ctx.assertTrue(MessageLog.MSGS.isEmpty() && onNullTeam(server, leader.getScoreboardName()), "in the crafting grid: no notice in 5 ticks, same team: " + MessageLog.MSGS);
                    var grid = leader.inventoryMenu.getCraftSlots();
                    leader.getEnderChestInventory().setItem(0, grid.removeItemNoUpdate(0));
                    at[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (phase[0] == 4) {
                    ctx.assertTrue(!Tokens.carries(leader, army) && a.leader == null && leader.getUUID().equals(a.holder()) && !Tokens.carried(army),
                            "in the ender chest: nobody leads, the holder is unchanged, recorded as not carried");
                    ctx.assertTrue(onNullTeam(server, leader.getScoreboardName()), "in the ender chest: the holder keeps his team");
                    ctx.assertTrue(Tokens.plan(second, a).branch() == Tokens.Branch.TAKEOVER, "in the ender chest: someone else may claim, and that means a takeover (owner 11-15: 别人领 = 接管)");
                    ItemStack box = new ItemStack(Items.SHULKER_BOX);
                    box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(leader.getEnderChestInventory().removeItemNoUpdate(0))));
                    inv.setItem(5, box);
                    at[0] = tick;
                    phase[0] = 5;
                    return false;
                }
                if (phase[0] == 5) {
                    ctx.assertTrue(!Tokens.carries(leader, army) && a.leader == null && leader.getUUID().equals(a.holder()) && !Tokens.carried(army),
                            "inside a shulker box in the inventory: not carried, nobody leads, the holder is unchanged");
                    ItemStack token = inv.removeItemNoUpdate(5).get(DataComponents.CONTAINER).copyOne();
                    ctx.assertTrue(ArmyFixtures.isValid(token), "fixture: the token came back out of the box");
                    ctx.setBlock(chestAt, Blocks.CHEST);
                    ((ChestBlockEntity) ctx.getLevel().getBlockEntity(ctx.absolutePos(chestAt))).setItem(0, token);
                    at[0] = tick;
                    phase[0] = 6;
                    return false;
                }
                if (phase[0] == 6) {
                    ctx.assertTrue(a.leader == null && leader.getUUID().equals(a.holder()) && !Tokens.carried(army), "in a chest: nobody leads, the holder is unchanged");
                    ctx.assertTrue(Tokens.plan(second, a).branch() == Tokens.Branch.TAKEOVER, "in a chest: someone else may claim (a takeover, the soldiers stay)");
                    var chest = (ChestBlockEntity) ctx.getLevel().getBlockEntity(ctx.absolutePos(chestAt));
                    second.getInventory().setItem(0, chest.removeItemNoUpdate(0));
                    at[0] = tick;
                    phase[0] = 7;
                    return false;
                }
                if (phase[0] == 7) {
                    ctx.assertTrue(second.getUUID().equals(a.leader) && second.getUUID().equals(a.holder()) && Tokens.carried(army) && !Tokens.carriedAway(army),
                            "another player who takes it out of the chest becomes the leader and the holder");
                    ctx.assertTrue(onNullTeam(server, second.getScoreboardName()) && !onNullTeam(server, leader.getScoreboardName()), "the new holder is on the army team, the former one left it");
                    // 他带着信物下线
                    CritFixGameTests.kill(ctx, other);
                    at[0] = tick;
                    phase[0] = 8;
                    return false;
                }
                ctx.assertTrue(server.getPlayerList().getPlayerByName(other) == null, "fixture: the second player is offline");
                ctx.assertTrue(a.leader == null && otherId[0].equals(a.holder()) && Tokens.carried(army) && Tokens.carriedAway(army),
                        "the holder went offline carrying it: no online leader, still recorded as carried by him");
                var open = Tokens.plan(leader, a);
                ctx.assertTrue(open.branch() == Tokens.Branch.TAKEOVER, "TOKOFF1213: while he is offline carrying it anyone may claim it as a takeover: " + open.line());
                JsonObject file = saved(ctx);
                ctx.assertTrue(file.getAsJsonObject(Tokens.OWNERSHIP).get("carried").getAsBoolean(), "carried-at-logout is written to the world file: " + file.get(Tokens.OWNERSHIP));
                var keep = new JsonObject();
                Tokens.store(keep);
                Tokens.load(file, BossSummons::ownsToken);
                boolean back = otherId[0].equals(a.holder()) && Tokens.carried(army) && Tokens.carriedAway(army);
                Tokens.load(keep, BossSummons::ownsToken);
                ctx.assertTrue(back, "read back from the file: still carried by the offline holder");
                finish.run();
                return true;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }

    /**
     * S3.5：一个编号只认一枚。首领带着信物，第二名玩家背包里出现同编号的一枚 → 被清掉并提示，首领不变；首领自己多出的一枚只留一枚；
     * 甲的信物同一 tick 到了乙身上（甲放进箱子、乙取走）→ 乙的那枚不被当成副本；乙带着下线后别人拿到副本同样被清。
     * 对照：① 不同编号的另一支军队的信物不受影响；② 归属人下线但「带着」不是下线那一刻确认过的→ 别人带着的那一枚算数，不清
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_token_duplicate", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void onlyOneItemPerNumberIsEverValid(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String other = "gt_dup_b", second = "gt_dup", army = LeaderArmy.ROOT_KEYED;
        UUID[] otherId = {null};
        ItemStack[] copy = {null};
        LeaderPanelGameTests.run(ctx, "gt_dup_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            var inv = leader.getInventory();
            LeaderArmy a = LeaderArmy.nul();
            Runnable finish = () -> end(ctx, List.of(), List.of(second), otherId[0] == null ? List.of() : List.of(otherId[0]), other);
            try {
                if (phase[0] == 0) {
                    CritFixGameTests.spawn(ctx, other, new Vec3(15.5, 1, 10.5), 0);
                    phase[0] = 1;
                    return false;
                }
                var b = server.getPlayerList().getPlayerByName(other);
                if (phase[0] < 5 && (b == null || b.tickCount < 5)) return false;
                if (phase[0] == 1) {
                    ctx.assertTrue(leader.getUUID().equals(a.leader) && leader.getUUID().equals(a.holder()), "fixture: the first player leads the NULL army");
                    otherId[0] = b.getUUID();
                    copy[0] = leader.getMainHandItem().copy();
                    b.getInventory().clearContent();
                    b.getInventory().setItem(4, Tokens.claim(b, LeaderArmy.of(second), false, false).token());
                    at[0] = tick;
                    phase[0] = 10;
                    return false;
                }
                if (tick - at[0] < 3) return false;
                if (phase[0] == 10) {
                    // 分两 tick 给：同一 tick 的两条动作栏通知只留后一条（他当上另一支军队首领的那条会盖掉「复制品已清除」）
                    b.getInventory().setItem(3, copy[0].copy());
                    MessageLog.track(other);
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    ctx.assertTrue(b.getInventory().getItem(3).isEmpty() && !Tokens.carries(b, army), "a second item with the same number in another player's inventory is removed");
                    ctx.assertTrue(MessageLog.MSGS.stream().anyMatch(m -> m.text().contains("复制") && m.text().contains(leader.getName().getString())),
                            "he is told it was a copy and who carries the real one: " + MessageLog.MSGS);
                    ctx.assertTrue(leader.getUUID().equals(a.leader) && leader.getUUID().equals(a.holder()) && ArmyFixtures.isValid(leader.getMainHandItem()), "the leader is unchanged and keeps his");
                    ctx.assertTrue(second.equals(Tokens.validArmy(b.getInventory().getItem(4))) && b.getUUID().equals(LeaderArmy.of(second).leader),
                            "control: a token with another army's number is untouched");
                    // 首领自己多出一枚
                    inv.setItem(20, copy[0].copy());
                    at[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                if (phase[0] == 3) {
                    int n = 0;
                    for (int i = 0; i < inv.getContainerSize(); i++) if (ArmyFixtures.isValid(inv.getItem(i))) n++;
                    ctx.assertTrue(n == 1 && inv.getItem(20).isEmpty(), "an extra copy on the leader himself is removed, one is kept: " + n);
                    // 甲的信物同一 tick 到了乙身上
                    b.getInventory().setItem(3, inv.removeItemNoUpdate(inv.getSelectedSlot()));
                    at[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (phase[0] == 4) {
                    ctx.assertTrue(ArmyFixtures.isValid(b.getInventory().getItem(3)) && b.getUUID().equals(a.leader) && b.getUUID().equals(a.holder()),
                            "a token that left the holder and reached another player in the same tick is not treated as a copy");
                    CritFixGameTests.kill(ctx, other);
                    at[0] = tick;
                    phase[0] = 5;
                    return false;
                }
                if (phase[0] == 5) {
                    ctx.assertTrue(server.getPlayerList().getPlayerByName(other) == null && Tokens.carriedAway(army) && otherId[0].equals(a.holder()), "fixture: the holder went offline carrying it");
                    MessageLog.track(leader.getName().getString());
                    inv.setItem(20, copy[0].copy());
                    at[0] = tick;
                    phase[0] = 6;
                    return false;
                }
                if (phase[0] == 6) {
                    ctx.assertTrue(inv.getItem(20).isEmpty() && a.leader == null && otherId[0].equals(a.holder()) && Tokens.carried(army),
                            "while the holder is offline carrying it, a copy in someone else's inventory is removed and nobody leads");
                    ctx.assertTrue(MessageLog.MSGS.stream().anyMatch(m -> m.text().contains("复制") && m.text().contains(other)), "he is told the real one is with the offline holder: " + MessageLog.MSGS);
                    // 对照 ②：档案里没有「下线那一刻确认过」（没来得及判）→ 别人带着的那一枚算数
                    var root = new JsonObject();
                    Tokens.store(root);
                    root.getAsJsonObject(Tokens.OWNERSHIP).remove("carried");
                    Tokens.load(root, BossSummons::ownsToken);
                    ctx.assertTrue(Tokens.carried(army) && !Tokens.carriedAway(army), "fixture: unconfirmed possession is distinct from a confirmed logout");
                    inv.setItem(20, copy[0].copy());
                    at[0] = tick;
                    phase[0] = 7;
                    return false;
                }
                ctx.assertTrue(ArmyFixtures.isValid(inv.getItem(20)) && leader.getUUID().equals(a.leader) && leader.getUUID().equals(a.holder()),
                        "control: when the offline holder's carrying was never confirmed, the item someone else carries counts and he becomes the holder");
                finish.run();
                return true;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }

    private static ItemEntity plainTotem(GameTestHelper ctx, Vec3 rel) {
        Vec3 at = ctx.absoluteVec(rel);
        ItemEntity e = new ItemEntity(ctx.getLevel(), at.x, at.y, at.z, new ItemStack(Items.TOTEM_OF_UNDYING), 0, 0, 0);
        e.setPickUpDelay(0);
        ctx.getLevel().addFreshEntity(e);
        return e;
    }

    private static List<ItemEntity> tokensOnTheGround(GameTestHelper ctx) {
        return ctx.getLevel().getEntitiesOfClass(ItemEntity.class, ctx.getBounds().inflate(16), e -> ArmyFixtures.isValid(e.getItem()));
    }

    /**
     * 首领死亡，信物带消失诅咒照原版消失（作者 11-15 晚「带诅咒，死亡即消失」，取代 S3.3 的掉落）；兵数不变。
     * 地上的信物不会消失，岩浆和爆炸毁不掉。尸壳捡不走，另一名真人捡起后成为首领。
     * 对照：同一处的普通不死图腾被尸壳捡走、在岩浆里烧掉、被爆炸炸掉
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_token_death_drop", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void aDeadLeadersTokenStaysOnTheGroundForARealPlayer(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String other = "gt_drop_b", army = LeaderArmy.ROOT_KEYED;
        UUID[] otherId = {null};
        List<String> names = new ArrayList<>();
        Husk[] husk = {null};
        ItemEntity[] token = {null}, control = {null};
        ItemStack[] thrown = {null};
        BlockPos lava = new BlockPos(4, 1, 16);
        Vec3 huskAt = new Vec3(4.5, 1, 4.5), blastAt = new Vec3(16.5, 1, 3.5);
        LeaderPanelGameTests.run(ctx, "gt_drop_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            var world = ctx.getLevel();
            var inv = leader.getInventory();
            LeaderArmy a = LeaderArmy.nul();
            Runnable finish = () -> {
                for (BlockPos p : BlockPos.betweenClosed(lava.offset(-1, 0, -1), lava.offset(1, 1, 1))) ctx.setBlock(p.immutable(), Blocks.AIR);
                if (husk[0] != null) husk[0].discard();
                for (ItemEntity e : world.getEntitiesOfClass(ItemEntity.class, ctx.getBounds().inflate(16), e -> true)) e.discard();
                end(ctx, names, List.of(), otherId[0] == null ? List.of() : List.of(otherId[0]), other);
            };
            try {
                if (phase[0] == 0) {
                    CritFixGameTests.spawn(ctx, other, new Vec3(15.5, 1, 10.5), 0);
                    phase[0] = 1;
                    return false;
                }
                var b = server.getPlayerList().getPlayerByName(other);
                if (phase[0] < 5 && (b == null || b.tickCount < 5)) return false;
                if (phase[0] == 1) {
                    otherId[0] = b.getUUID();
                    b.getInventory().clearContent();
                    // 放在背包里，不在手上：他受致命伤时图腾不会触发，人会死
                    b.getInventory().setItem(9, inv.removeItemNoUpdate(inv.getSelectedSlot()));
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (tick - at[0] < 3) return false;
                    ctx.assertTrue(b.getUUID().equals(a.leader) && b.getUUID().equals(a.holder()), "fixture: the second player leads the NULL army");
                    ctx.assertTrue(GtFixtures.troop(world, ctx.absoluteVec(new Vec3(15.5, 1, 14.5)), 0,
                            TroopFixture.SOLDIER, b.getUUID(), false, 4, a), "fixture: a soldier");
                    names.add(BotSpawning.lastSpawned);
                    phase[0] = 3;
                    return false;
                }
                var soldier = server.getPlayerList().getPlayerByName(names.get(0));
                if (phase[0] == 3) {
                    if (soldier == null || NullArmy.unitOf(soldier) == null || soldier.tickCount < 10) return false;
                    ctx.assertTrue(GtFixtures.defaultTroop(NullArmy.unitOf(soldier), TroopFixture.SOLDIER)
                            && LeaderArmy.ofUnit(NullArmy.unitOf(soldier)) == a, "the original soldier belongs to the holder's army");
                    husk[0] = ctx.spawn(EntityType.HUSK, huskAt);
                    husk[0].setNoAi(true);
                    husk[0].setInvulnerable(true);
                    husk[0].setPersistenceRequired();
                    husk[0].setCanPickUpLoot(true);
                    husk[0].setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
                    control[0] = plainTotem(ctx, huskAt);
                    at[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (phase[0] == 4) {
                    if (!husk[0].getMainHandItem().is(Items.TOTEM_OF_UNDYING)) {
                        ctx.assertTrue(tick - at[0] < 60, "control: the husk never picked up a plain totem at its feet");
                        return false;
                    }
                    // 刚上线的玩家有 60 tick 的出生保护，打不死
                    if (b.tickCount < 70) return false;
                    ctx.assertTrue(control[0].isRemoved(), "control: a plain totem at the husk's feet is picked up");
                    husk[0].setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
                    thrown[0] = b.getInventory().getItem(9).copy();
                    b.hurtServer(world, world.damageSources().generic(), 1000f);
                    at[0] = tick;
                    phase[0] = 5;
                    return false;
                }
                if (phase[0] == 5) {
                    if (tick - at[0] < 5) return false;
                    var found = tokensOnTheGround(ctx);
                    ctx.assertTrue(server.getPlayerList().getPlayerByName(other) == null && found.isEmpty(), "the dead leader's cursed token vanished with him: " + found.size());
                    // 地上的信物（同一枚扔出去的样子）
                    Vec3 drop = ctx.absoluteVec(new Vec3(15.5, 1, 10.5));
                    token[0] = new ItemEntity(world, drop.x, drop.y, drop.z, thrown[0]);
                    world.addFreshEntity(token[0]);
                    ctx.assertTrue(a.leader == null && otherId[0].equals(a.holder()) && !Tokens.carried(army), "nobody leads, the dead leader is still the holder, nobody is recorded as carrying");
                    ctx.assertTrue(NullArmy.units().containsKey(names.get(0)) && soldier != null && soldier.isAlive(), "the soldier stays");
                    ctx.assertTrue(token[0].getAge() == -32768 && token[0].isInvulnerable(), "the dropped token never despawns and cannot be damaged: age " + token[0].getAge());
                    // 原来这里断言兵捡不起；作者 11-15「不如丢给小兵」后这支军队自己的兵捡得起（ac_token_to_soldier 里测），这里只测生物与环境
                    Vec3 to = ctx.absoluteVec(huskAt);
                    token[0].setPos(to.x, to.y, to.z);
                    token[0].setDeltaMovement(Vec3.ZERO);
                    at[0] = tick;
                    phase[0] = 6;
                    return false;
                }
                if (phase[0] == 6) {
                    if (tick - at[0] < 40) return false;
                    ctx.assertTrue(!token[0].isRemoved() && husk[0].getMainHandItem().isEmpty(), "a mob that picks things up does not pick the token up");
                    ctx.assertTrue(token[0].getAge() == -32768, "40 ticks later its age has not moved: " + token[0].getAge());
                    for (BlockPos p : BlockPos.betweenClosed(lava.offset(-1, 0, -1), lava.offset(1, 0, 1))) ctx.setBlock(p.immutable(), Blocks.GLASS);
                    ctx.setBlock(lava, Blocks.LAVA);
                    Vec3 in = ctx.absoluteVec(new Vec3(lava.getX() + 0.5, lava.getY() + 0.2, lava.getZ() + 0.5));
                    token[0].setPos(in.x, in.y, in.z);
                    token[0].setDeltaMovement(Vec3.ZERO);
                    control[0] = plainTotem(ctx, new Vec3(lava.getX() + 0.5, lava.getY() + 0.2, lava.getZ() + 0.5));
                    at[0] = tick;
                    phase[0] = 7;
                    return false;
                }
                if (phase[0] == 7) {
                    if (tick - at[0] < 60) return false;
                    ctx.assertTrue(control[0].isRemoved(), "control: a plain totem burns up in lava");
                    ctx.assertTrue(!token[0].isRemoved() && ArmyFixtures.isValid(token[0].getItem()), "the token survives lava");
                    for (BlockPos p : BlockPos.betweenClosed(lava.offset(-1, 0, -1), lava.offset(1, 1, 1))) ctx.setBlock(p.immutable(), Blocks.AIR);
                    Vec3 to = ctx.absoluteVec(blastAt);
                    token[0].clearFire();
                    token[0].setPos(to.x, to.y, to.z);
                    token[0].setDeltaMovement(Vec3.ZERO);
                    control[0] = plainTotem(ctx, blastAt);
                    at[0] = tick;
                    phase[0] = 8;
                    return false;
                }
                if (phase[0] == 8) {
                    if (tick - at[0] < 10) return false;
                    Vec3 to = ctx.absoluteVec(blastAt);
                    world.explode(null, to.x, to.y + 0.4, to.z, 1.5f, Level.ExplosionInteraction.NONE);
                    at[0] = tick;
                    phase[0] = 9;
                    return false;
                }
                if (phase[0] == 9) {
                    if (tick - at[0] < 5) return false;
                    ctx.assertTrue(control[0].isRemoved(), "control: a plain totem is destroyed by an explosion");
                    ctx.assertTrue(!token[0].isRemoved() && ArmyFixtures.isValid(token[0].getItem()), "the token survives an explosion");
                    token[0].setPickUpDelay(0);
                    token[0].playerTouch(leader);
                    ctx.assertTrue(token[0].isRemoved() && Tokens.carries(leader, army), "a real player picks the token up");
                    at[0] = tick;
                    phase[0] = 10;
                    return false;
                }
                if (tick - at[0] < 3) return false;
                ctx.assertTrue(leader.getUUID().equals(a.leader) && leader.getUUID().equals(a.holder()) && Tokens.carried(army), "whoever picks it up becomes the leader");
                ctx.assertTrue(NullArmy.units().containsKey(names.get(0)) && soldier != null && soldier.isAlive() && ArmyFixtures.leads(leader, NullArmy.unitOf(soldier)),
                        "the soldier is still there and now belongs to him");
                finish.run();
                return true;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }

    /**
     * S3.3：盾信物不会坏（阵营文件 token.item.unbreakable）。测试阵营 gt_shield 的信物是一面黑底黄花的盾：按数据造出来，按编号认（不看物品种类），
     * 受 400 点耐久损耗后仍在、仍有效。对照：同一种普通盾在这之前就坏了
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_token_shield_unbreakable", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void aShieldTokenIsBuiltFromDataAndNeverBreaks(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String id = "gt_shield";
        LeaderPanelGameTests.run(ctx, "gt_shield_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            var inv = leader.getInventory();
            Runnable finish = () -> end(ctx, List.of(), List.of(id), List.of());
            try {
                LeaderArmy s = LeaderArmy.of(id);
                if (phase[0] == 0) {
                    ItemStack shield = Tokens.claim(leader, s, false, false).token();
                    ctx.assertTrue(shield.is(Items.SHIELD) && "The Shield of Tests".equals(shield.getHoverName().getString()), "the token is the item the faction file names: " + shield);
                    ctx.assertTrue(shield.get(DataComponents.BASE_COLOR) == net.minecraft.world.item.DyeColor.BLACK
                            && shield.get(DataComponents.BANNER_PATTERNS).layers().size() == 1
                            && shield.get(DataComponents.BANNER_PATTERNS).layers().get(0).color() == net.minecraft.world.item.DyeColor.YELLOW, "black shield with one yellow charge");
                    ctx.assertTrue(shield.has(DataComponents.UNBREAKABLE) && !shield.isDamageableItem(), "the shield token is unbreakable");
                    ctx.assertTrue(id.equals(Tokens.validArmy(shield)) && Tokens.isToken(shield) && !Tokens.opensPanel(shield, false) && Tokens.opensPanel(shield, true), "it is a token by its number; it does not open the panel on plain use");
                    ItemStack plain = new ItemStack(Items.SHIELD);
                    leader.setItemInHand(InteractionHand.OFF_HAND, shield);
                    inv.setItem(9, plain);
                    for (int i = 0; i < 40; i++) {
                        shield.hurtAndBreak(10, ctx.getLevel(), leader, item -> { });
                        if (!plain.isEmpty()) plain.hurtAndBreak(10, ctx.getLevel(), leader, item -> { });
                    }
                    ctx.assertTrue(plain.isEmpty(), "control: a plain shield breaks before 400 points of wear");
                    ctx.assertTrue(!shield.isEmpty() && shield.getDamageValue() == 0 && id.equals(Tokens.validArmy(leader.getOffhandItem())), "after 400 points of wear the shield token is intact and valid");
                    at[0] = tick;
                    phase[0] = 1;
                    return false;
                }
                if (tick - at[0] < 3) return false;
                ctx.assertTrue(leader.getUUID().equals(s.leader) && leader.getUUID().equals(LeaderArmy.nul().leader), "carrying the shield token he leads that army as well as the NULL army");
                ctx.assertTrue("GT 盾军".equals(s.label()), "the army's label comes from the faction file: " + s.label());
                finish.run();
                return true;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }

    /**
     * S3.4：信物的掉落物掉出世界底部 → 归属人在线且活着，下一 tick 回到他背包、全服只有这一枚；归属人死着 → 等他活过来才还，
     * 这期间「待归还」写在存档里；掉落物换维度（传送门走的那条路）不触发归还。对照：普通物品掉出世界底部就没了
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_token_void_return", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void aTokenThatFallsIntoTheVoidReturnsToItsHolder(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String army = LeaderArmy.ROOT_KEYED;
        ItemEntity[] token = {null}, control = {null};
        net.minecraft.world.entity.Entity[] moved = {null};
        LeaderPanelGameTests.run(ctx, "gt_void_a", (leader, tick) -> {
            if (tick < 3) return false;
            var world = ctx.getLevel();
            var inv = leader.getInventory();
            LeaderArmy a = LeaderArmy.nul();
            double below = world.getMinY() - 70;
            Runnable finish = () -> {
                leader.setHealth(20f);
                leader.deathTime = 0;
                if (moved[0] != null) moved[0].discard();
                for (ItemEntity e : world.getEntitiesOfClass(ItemEntity.class, ctx.getBounds().inflate(16), e -> true)) e.discard();
                end(ctx, List.of(), List.of(), List.of());
            };
            java.util.function.Supplier<ItemEntity> drop = () -> {
                int slot = -1;
                for (int i = 0; i < inv.getContainerSize() && slot < 0; i++) if (ArmyFixtures.isValid(inv.getItem(i))) slot = i;
                ctx.assertTrue(slot >= 0, "fixture: the holder carries the token");
                ItemEntity e = leader.drop(inv.removeItemNoUpdate(slot), false);
                e.setPickUpDelay(32767);
                return e;
            };
            try {
                if (phase[0] == 0) {
                    ctx.assertTrue(leader.getUUID().equals(a.leader), "fixture: he leads");
                    token[0] = drop.get();
                    at[0] = tick;
                    phase[0] = 1;
                    return false;
                }
                if (tick - at[0] < 3) return false;
                if (phase[0] == 1) {
                    ctx.assertTrue(a.leader == null && leader.getUUID().equals(a.holder()) && !ArmyFixtures.returning(army), "fixture: the token lies on the ground");
                    token[0].setPos(token[0].getX(), below, token[0].getZ());
                    control[0] = new ItemEntity(world, token[0].getX() + 1, below, token[0].getZ(), new ItemStack(Items.TOTEM_OF_UNDYING), 0, 0, 0);
                    world.addFreshEntity(control[0]);
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    ctx.assertTrue(control[0].isRemoved(), "control: a plain item that falls out of the world is gone");
                    int n = 0;
                    for (int i = 0; i < inv.getContainerSize(); i++) if (ArmyFixtures.isValid(inv.getItem(i))) n++;
                    ctx.assertTrue(token[0].isRemoved() && n == 1 && tokensOnTheGround(ctx).isEmpty(), "the token is back in its holder's inventory, exactly one in the world: " + n);
                    ctx.assertTrue(leader.getUUID().equals(a.leader) && !ArmyFixtures.returning(army), "he leads again and nothing is pending");
                    // 归属人死着：不还，待归还落盘
                    token[0] = drop.get();
                    at[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                if (phase[0] == 3) {
                    leader.setHealth(0f);
                    token[0].setPos(token[0].getX(), below, token[0].getZ());
                    at[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (phase[0] == 4) {
                    ctx.assertTrue(token[0].isRemoved() && !Tokens.carries(leader, army) && ArmyFixtures.returning(army), "while the holder is dead the token is not handed back; it is pending");
                    JsonObject file = saved(ctx);
                    ctx.assertTrue(file.getAsJsonObject(Tokens.OWNERSHIP).get("returning").getAsBoolean(), "pending return is written to the world file: " + file.get(Tokens.OWNERSHIP));
                    var keep = new JsonObject();
                    Tokens.store(keep);
                    Tokens.load(file, BossSummons::ownsToken);
                    boolean back = ArmyFixtures.returning(army);
                    Tokens.load(keep, BossSummons::ownsToken);
                    ctx.assertTrue(back, "read back from the file: still pending");
                    leader.setHealth(20f);
                    leader.deathTime = 0;
                    at[0] = tick;
                    phase[0] = 5;
                    return false;
                }
                if (phase[0] == 5) {
                    ctx.assertTrue(Tokens.carries(leader, army) && !ArmyFixtures.returning(army) && leader.getUUID().equals(a.leader), "once he is alive again he gets it back");
                    // 换维度：原版对非玩家实体是「在目的地造一个新的、移除旧的」，不是掉出世界
                    token[0] = drop.get();
                    var nether = world.getServer().getLevel(Level.NETHER);
                    moved[0] = token[0].teleport(new TeleportTransition(nether, new Vec3(8.5, 80, 8.5), Vec3.ZERO, 0f, 0f, TeleportTransition.DO_NOTHING));
                    at[0] = tick;
                    phase[0] = 6;
                    return false;
                }
                ctx.assertTrue(token[0].isRemoved() && moved[0] instanceof ItemEntity there && !there.isRemoved() && ArmyFixtures.isValid(there.getItem()),
                        "after changing dimension there is one token item, in the other world");
                ctx.assertTrue(!ArmyFixtures.returning(army) && !Tokens.carries(leader, army) && tokensOnTheGround(ctx).isEmpty(), "changing dimension does not trigger a return");
                finish.run();
                return true;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }
}
