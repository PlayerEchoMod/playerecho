package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.ui.StrikeOrderPage;
import io.github.noncontextual.playerecho.ui.ActiveTargets;
import io.github.noncontextual.playerecho.ui.LeaderChoices;
import io.github.noncontextual.playerecho.ui.PanelHeads;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.army.ArmyTeams;
import io.github.noncontextual.playerecho.army.Hostility;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderClick;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.LeaderTokens;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Relations;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.GateBatches;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.GateDeploy;
import io.github.noncontextual.playerecho.unit.MaceKit;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.CalloutAnswer;
import io.github.noncontextual.playerecho.platform.CommandResult;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import java.util.Locale;

/**
 * 多支军队（design/army_model.md S2）：一个循环管所有军队；带几件信物就是几支军队的首领；自己人和队伍按归属人；兵认信物不认人；
 * 遣散、出兵、地狱门按军队。每个测试里的对照组 = 同一场景里只差一个条件的另一组（设计 §7 的规矩，不留运行时开关）
 */
public class MultiArmyGameTests {
    /** 第二名真人（外部假人）与第二支军队的夹具收尾：这些兵不归 LeaderPanelGameTests 的收尾管（它只遣散 NULL 军的编队） */
    private static void end(GameTestHelper ctx, List<String> soldiers, String army, String... players) {
        MinecraftServer server = ctx.getLevel().getServer();
        if (NullStrike.job != null) DeploymentFixtures.abort();
        Dismissal.dismissWhere(server, q -> soldiers.contains(q.getName().getString().toLowerCase(Locale.ROOT)));
        for (String p : players) {
            var q = server.getPlayerList().getPlayerByName(p);
            if (q != null) io.github.noncontextual.playerecho.army.GtArmies.releaseHolder(q.getUUID());
            CritFixGameTests.kill(ctx, p);
        }
        if (army != null) io.github.noncontextual.playerecho.army.GtArmies.forget(army);
    }

    private static String soldier(GameTestHelper ctx, double x, double z, ServerPlayer owner, int squad, LeaderArmy army, boolean staged) {
        ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(x, 1, z)), 0,
                TroopFixture.SOLDIER, owner.getUUID(), staged, squad, army), "fixture: soldier for " + army.faction);
        return BotSpawning.lastSpawned;
    }

    private static CommandResult order(ServerPlayer by, String faction, String squad, String... args) {
        return LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(by), new LeaderDispatcher.Action(faction, "order", List.of(args), squad));
    }

    private static String team(ServerPlayer p) {
        return p.getTeam() == null ? null : p.getTeam().getName();
    }

    /** S2.1：第二支军队的编队命令、巡逻、20 tick 清理都在推进；别的军队的兵不出现在它的任何编队里。对照：NULL 军的编队同时照常推进 */
    @GameTest(environment = "fakesoldiers-gametest:ac_army_second_orders", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void secondArmySquadsAdvanceLikeTheFirst(GameTestHelper ctx) {
        int[] phase = {0}, at = {0}, ends = {0};
        String other = "gt_ord_b", id = "gt_ord";
        List<String> names = new java.util.ArrayList<>();
        LeaderPanelGameTests.run(ctx, "gt_ord_a", (leaderA, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            try {
                if (phase[0] == 0) {
                    LeaderArmy.of(id);
                    CritFixGameTests.spawn(ctx, other, new Vec3(16.5, 1, 6.5), 0);
                    phase[0] = 1;
                    return false;
                }
                LeaderArmy a = LeaderArmy.nul(), b = LeaderArmy.byId(id);
                var leaderB = server.getPlayerList().getPlayerByName(other);
                if (leaderB == null || leaderB.tickCount < 5) return false;
                if (phase[0] == 1) {
                    leaderB.getInventory().clearContent();
                    leaderB.setItemInHand(InteractionHand.MAIN_HAND, Tokens.claim(leaderB, b, true, false).token());
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (tick - at[0] < 5) return false;
                    ctx.assertTrue(leaderA.getUUID().equals(a.leader) && leaderB.getUUID().equals(b.leader), "fixture: each army has its leader");
                    names.add(soldier(ctx, 6.5, 8.5, leaderA, 4, a, false));
                    names.add(soldier(ctx, 14.5, 8.5, leaderB, 4, b, false));
                    names.add(soldier(ctx, 14.5, 10.5, leaderB, 5, b, false));
                    phase[0] = 3;
                    return false;
                }
                var pa = server.getPlayerList().getPlayerByName(names.get(0));
                var pb = server.getPlayerList().getPlayerByName(names.get(1));
                var pc = server.getPlayerList().getPlayerByName(names.get(2));
                if (pa == null || pb == null || pc == null || NullArmy.unitOf(pa) == null || NullArmy.unitOf(pb) == null || NullArmy.unitOf(pc) == null) return false;
                Vec3 holdA = ctx.absoluteVec(new Vec3(6.5, 1, 18.5)), holdB = ctx.absoluteVec(new Vec3(14.5, 1, 18.5));
                Vec3 w1 = ctx.absoluteVec(new Vec3(10.5, 1, 6.5)), w2 = ctx.absoluteVec(new Vec3(10.5, 1, 14.5));
                if (phase[0] == 3) {
                    if (pa.tickCount < 20 || pb.tickCount < 20 || pc.tickCount < 20) return false;
                    // 别的军队的兵不在这支军队的任何编队里（squadOf 对不认识的名字返回 0：不按军队筛的话 NULL 兵会出现在第二支的第 0 队）
                    for (int n = 0; n < Squad.COUNT; n++) {
                        for (var m : b.membersOf(server, n)) ctx.assertTrue(LeaderArmy.ofUnit(m.u()) == b, "the second army's squad " + n + " lists another army's soldier " + m.name());
                        for (var m : b.bySquad(server)[n]) ctx.assertTrue(LeaderArmy.ofUnit(m.u()) == b, "bySquad[" + n + "] of the second army lists another army's soldier " + m.name());
                    }
                    ctx.assertTrue(b.membersOf(server, 4).size() == 1 && b.membersOf(server, 5).size() == 1 && a.membersOf(server, 4).size() == 1,
                            "each soldier is listed once, in its own army's squad");
                    var rb = order(leaderB, id, "4", "area", LeaderClick.num(holdB.x), LeaderClick.num(holdB.y), LeaderClick.num(holdB.z));
                    var ra = order(leaderA, "null", "4", "area", LeaderClick.num(holdA.x), LeaderClick.num(holdA.y), LeaderClick.num(holdA.z));
                    var rp = order(leaderB, id, "5", "patrol", "line", LeaderClick.num(w1.x), LeaderClick.num(w1.y), LeaderClick.num(w1.z),
                            LeaderClick.num(w2.x), LeaderClick.num(w2.y), LeaderClick.num(w2.z));
                    ctx.assertTrue(ra.ok() && rb.ok() && rp.ok(), "both leaders' squad orders are accepted: " + ra.text() + " / " + rb.text() + " / " + rp.text());
                    ctx.assertTrue(b.squads[4].state.order().type().equals("hold") && b.squads[5].state.order().route() != null && a.squads[5].state.order().route() == null,
                            "the orders landed on the second army's squads and not on the NULL army's squad of the same number");
                    // 清理：名册里一个不在场的名字，20 tick 内被移出
                    b.members.put("gt_ord_ghost", 6);
                    at[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (tick - at[0] == 45) ctx.assertTrue(!b.members.containsKey("gt_ord_ghost") && b.members.containsKey(names.get(1)),
                        "the second army's 20-tick sweep drops a member who is not present and keeps the one who is: " + b.members.keySet());
                boolean heldB = pb.position().distanceTo(holdB) < 3, heldA = pa.position().distanceTo(holdA) < 3;
                // 走到第一个路点后朝第二个走（1），走到第二个再折返（2）
                int wp = b.squads[5].wp;
                if (ends[0] == 0 && wp == 1 || ends[0] == 1 && wp == 0) ends[0]++;
                boolean patrolled = ends[0] == 2;
                if (tick - at[0] < 46 || !(heldA && heldB && patrolled)) {
                    ctx.assertTrue(tick - at[0] < 600, "squads did not carry their orders out: second army hold " + heldB + " (" + pb.position() + "), patrol " + patrolled
                            + " (" + pc.position() + "); control NULL hold " + heldA + " (" + pa.position() + ")");
                    return false;
                }
                end(ctx, names, id, other);
                return true;
            } catch (RuntimeException failed) {
                end(ctx, names, id, other);
                throw failed;
            }
        });
    }

    /**
     * S2.3：背包里两件信物 = 两支军队的首领；没写阵营的命令（左键手势发出的就是这种）只发给主手那件信物的军队；主手不是信物、又带着两件时被拒并要求写阵营。
     * 对照：只带一件时没写阵营的命令照常执行
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_army_multi_lead", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void carryingTwoTokensLeadsTwoArmiesAndTheMainHandPicksOne(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String id = "gt_multi";
        List<String> names = new java.util.ArrayList<>();
        LeaderPanelGameTests.run(ctx, "gt_multi_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            var inv = leader.getInventory();
            try {
                LeaderArmy a = LeaderArmy.nul(), b = LeaderArmy.of(id);
                if (phase[0] == 0) {
                    ctx.assertTrue(leader.getUUID().equals(a.leader) && b.leader == null, "control: one token, one army: " + a.leader + " / " + b.leader);
                    inv.setItem(9, Tokens.claim(leader, b, true, false).token());
                    at[0] = tick;
                    phase[0] = 1;
                    return false;
                }
                if (phase[0] == 1) {
                    if (tick - at[0] < 3) return false;
                    ctx.assertTrue(leader.getUUID().equals(a.leader) && leader.getUUID().equals(b.leader) && leader.getUUID().equals(b.holder()),
                            "a player carrying two tokens leads both armies: " + a.leader + " / " + b.leader);
                    ctx.assertTrue(LeaderDispatcher.armies(LeaderDispatcher.Issuer.of(leader)).equals(List.of("null", id)), "and may command both");
                    names.add(soldier(ctx, 6.5, 8.5, leader, 4, a, false));
                    names.add(soldier(ctx, 14.5, 8.5, leader, 4, b, false));
                    phase[0] = 2;
                    return false;
                }
                var pa = server.getPlayerList().getPlayerByName(names.get(0));
                var pb = server.getPlayerList().getPlayerByName(names.get(1));
                if (pa == null || pb == null || NullArmy.unitOf(pa) == null || NullArmy.unitOf(pb) == null) return false;
                ctx.assertTrue(LeaderArmy.ofUnit(NullArmy.unitOf(pa)) == a && LeaderArmy.ofUnit(NullArmy.unitOf(pb)) == b, "fixture: one soldier in each army");
                ItemStack nul = leader.getMainHandItem().copy(), second = inv.getItem(9).copy();
                ctx.assertTrue("null".equals(Tokens.validArmy(nul)) && id.equals(Tokens.validArmy(second)), "fixture: NULL token in the main hand, the other in the pack");
                var husk = SoldierGameTests.dummy(ctx, new Vec3(10.5, 1, 16.5));
                // 主手 = NULL 的信物：没写阵营的命令只到 NULL 军
                var r1 = order(leader, null, "4", "area", "0");
                ctx.assertTrue(r1.ok() && a.squads[4].state.order().type().equals("stand") && !b.squads[4].state.order().type().equals("stand"),
                        "with the NULL token in the main hand an order without a faction reaches only the NULL army: " + r1.text());
                var k1 = order(leader, null, "4", "attack", husk.getStringUUID());
                ctx.assertTrue(k1.ok() && a.squads[4].state.temp() != null && b.squads[4].state.temp() == null,
                        "and so does the attack order a left click sends: " + k1.text());
                // 主手换成第二支的信物：同一条命令只到第二支
                leader.setItemInHand(InteractionHand.MAIN_HAND, second);
                inv.setItem(9, nul);
                var r2 = order(leader, null, "4", "area", "~", "~", "~");
                ctx.assertTrue(r2.ok() && b.squads[4].state.order().type().equals("hold") && a.squads[4].state.standing().type().equals("stand"),
                        "with the second army's token in the main hand the same kind of order reaches only that army: " + r2.text());
                var k2 = order(leader, null, "4", "attack", husk.getStringUUID());
                ctx.assertTrue(k2.ok() && b.squads[4].state.temp() != null, "the left-click attack order follows the main hand too: " + k2.text());
                // 主手不是信物、带着两件：拒绝，要求写阵营；写了阵营就执行
                leader.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
                inv.setItem(10, second);
                var r3 = order(leader, null, "4", "follow");
                ctx.assertTrue(!r3.ok() && r3.text().contains("写阵营") && a.squads[4].state.standing().type().equals("stand") && b.squads[4].state.standing().type().equals("hold"),
                        "carrying two tokens with neither in the main hand, an order without a faction is refused and changes nothing: " + r3.text());
                var r4 = order(leader, id, "4", "follow");
                ctx.assertTrue(r4.ok() && b.squads[4].state.standing().type().equals("follow") && a.squads[4].state.standing().type().equals("stand"),
                        "naming the faction works without the main hand: " + r4.text());
                // 对照：只带一件、主手不是信物 → 没写阵营照常执行
                inv.setItem(10, ItemStack.EMPTY);
                var r5 = order(leader, null, "4", "follow");
                ctx.assertTrue(r5.ok() && a.squads[4].state.standing().type().equals("follow"), "control: carrying one token, an order without a faction needs no main hand: " + r5.text());
                husk.discard();
                leader.setItemInHand(InteractionHand.MAIN_HAND, inv.removeItemNoUpdate(9));
                end(ctx, names, id);
                return true;
            } catch (RuntimeException failed) {
                end(ctx, names, id);
                throw failed;
            }
        });
    }

    /**
     * S2.4 / S2.5：同一个归属人的两支军队互为自己人、同队，互相声明敌对不生效，不能对另一支的兵下攻击令。把一件信物交给第二名玩家之后（对照 = 交出之前的同一组断言）：
     * 两支不是自己人、在两个队伍、颜色不同，声明的敌对生效，攻击令被接受；两名首领用原版 /team 同队后两边的兵又互为自己人
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_army_same_leader", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void armiesOfOneHolderAreFriendsAndShareATeam(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String other = "gt_same_b", id = "gt_same", allies = "gt_same_allies";
        List<String> names = new java.util.ArrayList<>();
        Runnable finish = () -> {
            var sb = ctx.getLevel().getServer().getScoreboard();
            if (sb.getPlayerTeam(allies) != null) sb.removePlayerTeam(sb.getPlayerTeam(allies));
            end(ctx, names, id, other);
        };
        LeaderPanelGameTests.run(ctx, "gt_same_a", (leaderA, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            var sb = server.getScoreboard();
            try {
                LeaderArmy a = LeaderArmy.nul(), b = LeaderArmy.of(id);
                if (phase[0] == 0) {
                    CritFixGameTests.spawn(ctx, other, new Vec3(16.5, 1, 6.5), 0);
                    leaderA.getInventory().setItem(9, Tokens.claim(leaderA, b, true, false).token());
                    at[0] = tick;
                    phase[0] = 1;
                    return false;
                }
                var leaderB = server.getPlayerList().getPlayerByName(other);
                if (leaderB == null || leaderB.tickCount < 5) return false;
                if (phase[0] == 1) {
                    if (tick - at[0] < 5) return false;
                    leaderB.getInventory().clearContent();
                    ctx.assertTrue(leaderA.getUUID().equals(a.holder()) && leaderA.getUUID().equals(b.holder()), "fixture: one holder for both armies");
                    names.add(soldier(ctx, 6.5, 8.5, leaderA, 4, a, false));
                    names.add(soldier(ctx, 14.5, 8.5, leaderA, 4, b, false));
                    phase[0] = 2;
                    return false;
                }
                var pa = server.getPlayerList().getPlayerByName(names.get(0));
                var pb = server.getPlayerList().getPlayerByName(names.get(1));
                if (pa == null || pb == null || NullArmy.unitOf(pa) == null || NullArmy.unitOf(pb) == null) return false;
                if (phase[0] == 2) {
                    if (pa.tickCount < 10 || pb.tickCount < 10) return false;
                    ctx.assertTrue(Relations.friendly(pa, pb) && Relations.friendly(pb, pa) && Relations.friendly(pb, leaderA), "soldiers of two armies with one holder are friends, and so is he");
                    // 成员表本身（不经记分板同队那条快路径）：同归属人的另一支军队的兵在本军的自己人里
                    ctx.assertTrue(a.enrolled(pb) && b.enrolled(pa) && b.enrolled(leaderA), "each army counts the other's soldiers as its own people, apart from any scoreboard team");
                    ctx.assertTrue(ArmyTeams.TEAM.equals(team(pa)) && ArmyTeams.TEAM.equals(team(pb)) && ArmyTeams.TEAM.equals(team(leaderA)),
                            "all of them are in the team of his first army: " + team(pa) + " / " + team(pb) + " / " + team(leaderA));
                    b.hostility.declareHostile("null");
                    ctx.assertTrue(!MaceKit.isEnemy(pa, pb) && !MaceKit.isEnemy(pb, pa), "a hostility declaration between two armies of one holder has no effect");
                    var no = order(leaderA, "null", "4", "attack", pb.getStringUUID());
                    ctx.assertTrue(!no.ok() && a.squads[4].state.temp() == null, "he cannot order an attack on his other army's soldier: " + no.text());
                    ctx.assertTrue(!StrikeOrderPage.otherTeams(leaderA).contains(pb)
                            && !primary(leaderA, a, "4", "set", pb.getStringUUID()).ok(),
                            "cannot name a Bot controlled by another token held by the same player");
                    // 交出第二支的信物
                    leaderB.setItemInHand(InteractionHand.MAIN_HAND, leaderA.getInventory().removeItemNoUpdate(9));
                    at[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                if (phase[0] == 3) {
                    if (tick - at[0] < 5) return false;
                    ctx.assertTrue(leaderB.getUUID().equals(b.leader) && leaderB.getUUID().equals(b.holder()) && leaderA.getUUID().equals(a.holder()), "fixture: the second army changed holder");
                    ctx.assertTrue(!a.enrolled(pb) && !b.enrolled(pa) && !b.enrolled(leaderA), "control: once the holders differ neither army counts the other's soldiers or leader as its own");
                    ctx.assertTrue(!Relations.friendly(pa, pb) && !Relations.friendly(pb, pa) && !Relations.friendly(pb, leaderA) && Relations.friendly(pb, leaderB),
                            "with different holders the two armies are not friends; the soldier now knows its new holder and not the old one");
                    ctx.assertTrue(ArmyTeams.TEAM.equals(team(pa)) && ArmyTeams.TEAM.equals(team(leaderA)) && ArmyTeams.teamName(id).equals(team(pb))
                            && ArmyTeams.teamName(id).equals(team(leaderB)), "each holder and his soldiers are in his own team: " + team(pa) + " / " + team(leaderA) + " / " + team(pb) + " / " + team(leaderB));
                    ctx.assertTrue(MaceKit.isEnemy(pa, pb) && MaceKit.isEnemy(pb, pa), "the declared hostility takes effect once the holders differ");
                    OrderFixtures.clearHostile(b);
                    ctx.assertTrue(!MaceKit.isEnemy(pa, pb), "without a declaration two leaders' armies are neutral");
                    var yes = order(leaderA, "null", "4", "attack", pb.getStringUUID());
                    ctx.assertTrue(yes.ok() && a.squads[4].state.temp() != null, "he can now order an attack on the other leader's soldier: " + yes.text());
                    order(leaderA, "null", "4", "attack", "end");
                    ctx.assertTrue(primary(leaderA, a, "4", "set", pb.getName().getString()).ok()
                            && a.primaryPick.primary(4).equals(java.util.Set.of(pb.getUUID())), "a rival mod Bot can be named by its online name");
                    for (var bot : List.of(pa, pb)) {
                        bot.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(1024);
                        bot.setHealth(1024);
                    }
                    at[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (phase[0] == 4) {
                    var damage = pb.getLastDamageSource();
                    var hunt = a.squads[4].state.temp();
                    if (hunt == null || !hunt.target().equals(pb.getUUID()) || NullArmy.unitOf(pa).target != pb
                            || damage == null || damage.getEntity() != pa || pb.getHealth() >= 1024) {
                        ctx.assertTrue(tick - at[0] < 220, "named rival Bot was not actually acquired and hit by this squad");
                        return false;
                    }
                    ctx.assertTrue(primary(leaderA, a, "4", "clear").ok(), "clear the stored target before staging the panel edit");
                    ActiveTargets.openHostility(leaderA, Hostility.Kind.PLAYER);
                    var enemies = (LeaderChoices) leaderA.containerMenu;
                    // 玩家头像卡（panel_rules 11-19）：标题只写账号名，关系另起一行「关系：…」
                    int row = PanelGameTests.headCell(enemies, PanelHeads.name(pb));
                    ctx.assertTrue(row >= 0 && LoreAsserts.text(enemies.getSlot(row).getItem()).contains(b.label())
                            && LoreAsserts.text(enemies.getSlot(row).getItem()).contains("关系：" + Hostility.Level.NEUTRAL.label), "enemy register displays the online rival Bot, its army and the neutral relation");
                    enemies.clicked(row, 0, net.minecraft.world.inventory.ClickType.PICKUP, leaderA);
                    ctx.assertTrue(a.enemyPlayers.containsKey(pb.getUUID()) && a.primaryPick.primary(4).isEmpty(), "enemy registration leaves the squad hunt list separate");
                    var heads = PanelGameTests.openPrimary(ctx, leaderA);
                    int bot = PanelGameTests.headCell(heads, pb.getName().getString());
                    ctx.assertTrue(bot >= 0 && LoreAsserts.text(heads.getSlot(bot).getItem()).contains(b.label()),
                            "actual target picker displays the rival Bot with its army");
                    heads.clicked(bot, 0, net.minecraft.world.inventory.ClickType.PICKUP, leaderA);
                    heads.clicked(heads.confirmSlot(), 0, net.minecraft.world.inventory.ClickType.PICKUP, leaderA);
                    // 两名首领用原版 /team 进同一个（不是本模组建的）队伍
                    var t = sb.addPlayerTeam(allies);
                    sb.addPlayerToTeam(leaderA.getScoreboardName(), t);
                    sb.addPlayerToTeam(leaderB.getScoreboardName(), t);
                    at[0] = tick;
                    phase[0] = 5;
                    return false;
                }
                if (tick - at[0] < 45) return false;
                ctx.assertTrue(allies.equals(team(pa)) && allies.equals(team(pb)) && Relations.friendly(pa, pb) && Relations.friendly(pb, leaderA),
                        "after both leaders join one vanilla team their soldiers follow them into it and are friends again: " + team(pa) + " / " + team(pb));
                ctx.assertTrue(leaderA.containerMenu instanceof SquadPanel, "the old picker is still open");
                PanelGameTests.through(leaderA);
                ctx.assertTrue(a.primaryPick.primary(4).isEmpty() && !primary(leaderA, a, "4", "set", pb.getStringUUID()).ok(),
                        "panel confirmation and UUID command both recheck a target that has since become friendly");
                ctx.assertTrue(a.enemyPlayers.containsKey(pb.getUUID()) && !CalloutAnswer.enemyOf(pa, pb),
                        "a pre-existing enemy register entry cannot make a current teammate attackable");
                var clearEnemy = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leaderA),
                        LeaderDispatcher.Action.of(a.faction, "faction", "enemy", "set", "player", pb.getStringUUID(), "neutral"));
                ctx.assertTrue(clearEnemy.ok() && !a.enemyPlayers.containsKey(pb.getUUID()), "may remove an entry after the player becomes friendly");
                finish.run();
                return true;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }

    static CommandResult primary(ServerPlayer player, LeaderArmy army, String squad, String... args) {
        return LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(player), new LeaderDispatcher.Action(army.faction, "target", List.of(args), squad));
    }

    /**
     * S2.6：兵认信物不认人。信物在地上（归属人还是甲）：跟随的兵没有人可跟，甲打它不进反击记录。乙捡走之后：兵跟乙，甲打它进反击记录，乙能分配甲留下的待命兵、甲不能。
     * 对照：从没发过信物的军队里，兵仍认召唤它的人
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_army_obeys_token", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void soldiersObeyTheTokenNotTheSummoner(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String other = "gt_obey_b", id = "gt_obey";
        List<String> names = new java.util.ArrayList<>();
        net.minecraft.world.entity.item.ItemEntity[] dropped = {null};
        Runnable finish = () -> {
            if (dropped[0] != null && !dropped[0].isRemoved()) dropped[0].discard();
            end(ctx, names, id, other);
        };
        LeaderPanelGameTests.run(ctx, "gt_obey_a", (leaderA, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            var world = ctx.getLevel();
            try {
                LeaderArmy a = LeaderArmy.nul(), c = LeaderArmy.of(id);
                if (phase[0] == 0) {
                    CritFixGameTests.spawn(ctx, other, new Vec3(16.5, 1, 6.5), 0);
                    names.add(soldier(ctx, 6.5, 8.5, leaderA, 4, a, false));
                    names.add(soldier(ctx, 8.5, 8.5, leaderA, 5, a, true));
                    // 对照：一支从没发过信物的军队，兵由乙直接生成
                    phase[0] = 1;
                    return false;
                }
                var leaderB = server.getPlayerList().getPlayerByName(other);
                if (leaderB == null || leaderB.tickCount < 5) return false;
                if (phase[0] == 1) {
                    leaderB.getInventory().clearContent();
                    names.add(soldier(ctx, 14.5, 8.5, leaderB, 4, c, false));
                    phase[0] = 2;
                    return false;
                }
                var p = server.getPlayerList().getPlayerByName(names.get(0));
                var staged = server.getPlayerList().getPlayerByName(names.get(1));
                var q = server.getPlayerList().getPlayerByName(names.get(2));
                if (p == null || staged == null || q == null) return false;
                BotUnit u = NullArmy.unitOf(p), us = NullArmy.unitOf(staged), uq = NullArmy.unitOf(q);
                if (u == null || us == null || uq == null) return false;
                long now = server.getTickCount();
                if (phase[0] == 2) {
                    if (p.tickCount < 20 || q.tickCount < 20 || staged.tickCount < 20) return false;
                    ctx.assertTrue(leaderA.getUUID().equals(u.calloutAnswer.masterId()) && leaderA.getUUID().equals(NullArmy.obeyed(u)), "fixture: the soldier follows the holder who carries the token");
                    ctx.assertTrue(c.holder() == null && leaderB.getUUID().equals(uq.calloutAnswer.masterId()) && leaderB.getUUID().equals(NullArmy.obeyed(uq)) && Relations.friendly(q, leaderB),
                            "control: in an army that never had a token the soldier still obeys its summoner: " + uq.calloutAnswer.masterId());
                    // 甲把信物丢在地上
                    dropped[0] = leaderA.drop(leaderA.getMainHandItem().copy(), false);
                    leaderA.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    dropped[0].setPickUpDelay(32767);
                    at[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                if (phase[0] == 3) {
                    if (tick - at[0] < 10) return false;
                    ctx.assertTrue(a.leader == null && leaderA.getUUID().equals(a.holder()), "with the token on the ground nobody leads; the holder is still the last carrier");
                    ctx.assertTrue(u.calloutAnswer.masterId() == null, "the soldier has nobody to follow while the token lies on the ground (it does not fall back to its summoner): " + u.calloutAnswer.masterId());
                    ctx.assertTrue(Relations.friendly(p, leaderA), "the holder is still a friend");
                    LeaderTokens.memberHurt(p, world.damageSources().playerAttack(leaderA));
                    ctx.assertTrue(!a.counter.has(leaderA.getUUID(), now), "the holder hitting his soldier is not recorded for retaliation");
                    ctx.assertTrue(StealthDeployment.prepareBatch(leaderA, ContentRegistry.NULL, java.util.Set.of(5)).contains("没有首领权限"), "without the token he cannot assign his staged soldier");
                    // 乙捡走
                    dropped[0].setPickUpDelay(0);
                    dropped[0].playerTouch(leaderB);
                    ctx.assertTrue(dropped[0].isRemoved() && Tokens.carries(leaderB, LeaderArmy.ROOT_KEYED), "fixture: the second player picked the token up");
                    at[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (tick - at[0] < 10) return false;
                ctx.assertTrue(leaderB.getUUID().equals(a.leader) && leaderB.getUUID().equals(a.holder()), "whoever picks the token up leads the army");
                ctx.assertTrue(leaderB.getUUID().equals(u.calloutAnswer.masterId()) && leaderB.getUUID().equals(NullArmy.obeyed(u)), "the soldier summoned by the first player now follows the second: " + u.calloutAnswer.masterId());
                ctx.assertTrue(!Relations.friendly(p, leaderA) && Relations.friendly(p, leaderB), "its summoner is an outsider now");
                LeaderTokens.memberHurt(p, world.damageSources().playerAttack(leaderA));
                ctx.assertTrue(a.counter.has(leaderA.getUUID(), now), "the summoner hitting it is recorded for retaliation");
                ctx.assertTrue(StealthDeployment.prepareBatch(leaderA, ContentRegistry.NULL, java.util.Set.of(5)).contains("没有首领权限"), "the summoner cannot assign the staged soldier he left behind");
                String assigned = StealthDeployment.prepareBatch(leaderB, ContentRegistry.NULL, java.util.Set.of(5));
                ctx.assertTrue(assigned.startsWith("已分配") && StealthDeployment.ready(leaderB, ContentRegistry.NULL) == 1, "the new leader can assign the staged soldier the first player summoned: " + assigned);
                StealthDeployment.cancelPrepared(leaderB, ContentRegistry.NULL);
                ctx.assertTrue(leaderB.getUUID().equals(uq.calloutAnswer.masterId()), "control: the soldier of the army without a token is unaffected");
                leaderB.getInventory().clearContent();
                finish.run();
                return true;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }

    /**
     * S2.8：遣散和地狱门出兵只动下令的那支军队。两支都有待命兵：第二支的门只数 / 只送第二支的；遣散第一支，第二支的兵还在。
     * 对照：第一支的待命兵数在第二支出兵的口径里不变
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_army_dismiss_scope", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void dismissAndGateDeployStayInsideTheirArmy(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String other = "gt_scope_b", id = "gt_scope";
        var lives = new java.util.HashMap<String, String>();
        List<String> names = new java.util.ArrayList<>();
        LeaderPanelGameTests.run(ctx, "gt_scope_a", (leaderA, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            try {
                LeaderArmy a = LeaderArmy.nul(), b = LeaderArmy.of(id);
                if (phase[0] == 0) {
                    CritFixGameTests.spawn(ctx, other, new Vec3(16.5, 1, 6.5), 0);
                    phase[0] = 1;
                    return false;
                }
                var leaderB = server.getPlayerList().getPlayerByName(other);
                if (leaderB == null || leaderB.tickCount < 5) return false;
                if (phase[0] == 1) {
                    leaderB.getInventory().clearContent();
                    leaderB.setItemInHand(InteractionHand.MAIN_HAND, Tokens.claim(leaderB, b, true, false).token());
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (tick - at[0] < 5) return false;
                    names.add(soldier(ctx, 6.5, 8.5, leaderA, 4, a, true));
                    names.add(soldier(ctx, 6.5, 10.5, leaderA, 4, a, false));
                    names.add(soldier(ctx, 14.5, 8.5, leaderB, 4, b, true));
                    names.add(soldier(ctx, 14.5, 10.5, leaderB, 4, b, false));
                    for (String name : names) lives.put(name, StagedBots.pendingLife(name));
                    ctx.assertTrue(!lives.containsValue(null) && new java.util.HashSet<>(lives.values()).size() == 4,
                            "four distinct pending lives in the two armies");
                    // 登记了、还没上线：等上线的待命兵按军队数（两支都用第 4 队这个编号）
                    ctx.assertTrue(StagedBots.gatePending(a, java.util.Set.of(4)) == 1 && StagedBots.gatePending(b, java.util.Set.of(4)) == 1 && StagedBots.gatePending(null, java.util.Set.of(4)) == 2,
                            "soldiers still joining are counted for their own army's squad 4, not for every army's: " + StagedBots.gatePending(a, java.util.Set.of(4)) + " / " + StagedBots.gatePending(b, java.util.Set.of(4)));
                    ctx.assertTrue(StagedBots.stagedIn(b, java.util.Set.of(4)).equals(java.util.Set.of(names.get(2))) && StagedBots.stagedIn(a, java.util.Set.of(4)).equals(java.util.Set.of(names.get(0))),
                            "each army's staged list for squad 4 holds its own soldier only");
                    phase[0] = 3;
                    return false;
                }
                ServerPlayer[] ps = new ServerPlayer[4];
                for (int i = 0; i < 4; i++) {
                    ps[i] = server.getPlayerList().getPlayerByName(names.get(i));
                    if (ps[i] == null || NullArmy.unitOf(ps[i]) == null || ps[i].tickCount < 10) return false;
                }
                lives.forEach((name, life) -> ctx.assertTrue(life.equals(StagedBots.life(name)), "registration survives login: " + name));
                // 第二支的门（全部编队）：只数、只认第二支的待命兵。对照：第一支的待命兵在这个口径里一名都没有，自己的口径里还是 1
                ctx.assertTrue(GateDeploy.eligible(ps[2], b, null) && !GateDeploy.eligible(ps[0], b, null) && GateDeploy.eligible(ps[0], a, null) && !GateDeploy.eligible(ps[2], a, null),
                        "a gate of one army takes only that army's staged soldiers");
                ctx.assertTrue(StrikeJob.deployableCount(server, b, null) == 1 && StrikeJob.deployableCount(server, a, null) == 1 && StrikeJob.deployableCount(server, null, null) == 2,
                        "deployable counts go by army: " + StrikeJob.deployableCount(server, b, null) + " / " + StrikeJob.deployableCount(server, a, null));
                ctx.assertTrue(StagedBots.stagedCount(a) == 1 && StagedBots.stagedCount(b) == 1, "staged counts go by army");
                // 遣散第一支（首领的命令，不写阵营 = 主手那件信物的军队）
                var r = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leaderA), LeaderDispatcher.Action.of(null, "faction", "dismiss"));
                ctx.assertTrue(r.ok(), "dismiss accepted: " + r.text());
                ctx.assertTrue(!NullArmy.units().containsKey(names.get(0)) && !NullArmy.units().containsKey(names.get(1)), "the first army's soldiers are dismissed");
                ctx.assertTrue(lives.get(names.get(2)).equals(b.life(names.get(2))) && lives.get(names.get(3)).equals(b.life(names.get(3))) && StagedBots.stagedCount(b) == 1,
                        "the second army's soldiers, staged and in the field, are still there: " + NullArmy.units().keySet());
                end(ctx, names, id, other);
                return true;
            } catch (RuntimeException failed) {
                end(ctx, names, id, other);
                throw failed;
            }
        });
    }

    /**
     * 地狱门分批（docs/design/restock_gates_auto_1115.md 二，作者 11-15「最多允许九批，每一批都相当于原来能做到的」——取代 S2.9 的「全服只有一个、别的军队的门让出」）：
     * 乙开了门，甲再开 → 两批都开着，乙的那批不被关；甲的门在出兵时乙照样能再开一批（第 2 批）；乙出兵走自己的门，不因为开着甲的门被拒。
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_army_gate_yield", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void gatesOfTwoArmiesStayOpenSideBySide(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String other = "gt_gate_b", id = "gt_gate";
        LeaderPanelGameTests.run(ctx, "gt_gate_a", (leaderA, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            try {
                LeaderArmy a = LeaderArmy.nul(), b = LeaderArmy.of(id);
                if (phase[0] == 0) {
                    CritFixGameTests.spawn(ctx, other, new Vec3(16.5, 1, 6.5), 0);
                    phase[0] = 1;
                    return false;
                }
                var leaderB = server.getPlayerList().getPlayerByName(other);
                if (leaderB == null || leaderB.tickCount < 5) return false;
                if (phase[0] == 1) {
                    leaderB.getInventory().clearContent();
                    leaderB.setItemInHand(InteractionHand.MAIN_HAND, Tokens.claim(leaderB, b, true, false).token());
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (tick - at[0] < 5) return false;
                String first = NullStrike.start(leaderB, b);
                StrikeJob jb = NullStrike.job;
                ctx.assertTrue(jb != null && jb.army == b && GateBatches.manual(leaderB.getUUID(), b, 1) != null, "the second army opens its own gate as batch 1: " + first);
                var open = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leaderA), LeaderDispatcher.Action.of("null", "faction", "gate", "open"));
                StrikeJob ja = NullStrike.job;
                ctx.assertTrue(open.ok() && ja != null && ja.army == a && !jb.finished && NullStrike.jobOf(b) == jb && NullStrike.jobOf(a) == ja,
                        "the first army's gate opens beside it, the second army's stays open: " + open.text());
                ja.send = true;
                String second = NullStrike.start(leaderB, b, List.of(), 2);
                ctx.assertTrue(GateBatches.manual(leaderB.getUUID(), b, 2) != null && !ja.finished, "a sending gate of another army does not stop a new batch: " + second);
                var deploy = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leaderB), LeaderDispatcher.Action.of(id, "faction", "deploy"));
                ctx.assertTrue(!deploy.text().contains("先开自己的门"), "the second army deploys through its own batch: " + deploy.text());
                ja.send = false;
                for (GateBatches.Batch x : GateBatches.all()) NullStrike.close(x.job);
                ctx.assertTrue(GateBatches.all().isEmpty() && NullStrike.job == null, "closing every batch leaves no gate (close order defaults to all at once)");
                end(ctx, List.of(), id, other);
                return true;
            } catch (RuntimeException failed) {
                for (GateBatches.Batch x : GateBatches.all()) if (leaderA.getUUID().equals(x.owner) || x.job.army.faction().equals(id)) x.job.abort();
                end(ctx, List.of(), id, other);
                throw failed;
            }
        });
    }
}
