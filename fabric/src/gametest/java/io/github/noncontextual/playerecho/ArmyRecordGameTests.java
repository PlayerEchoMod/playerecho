package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.SupplyJobs;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;

/**
 * 兵记下自己的军队（design/army_model.md §4.4、S1.1）：登记生成的那一刻定下，之后召唤者当不当首领都不变；补给记录带着军队。
 * 对照：同一状态下按召唤者算（LeaderArmy.forOwner）给出的是 NULL 军——改之前兵在上线时就是这样被算进 NULL 军的。
 * 同一个场景里顺带两件：信物状态一张表（S1.2 的 heldArmies）；领袖（rc.4 的时期，ontology §1.1）跟军队走——NULL 军领袖是 JamatoP 时，另一支军队仍是自己的领袖。
 * 时期取消后兵种行不再按时期取默认 Bot（ontology §7），两名兵各用显式 Bot；出生时冻结，之后换领袖不重抽（ontology §1.2）
 */
public class ArmyRecordGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_army_record", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void soldierKeepsTheArmyItWasRegisteredInto(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String[] names = new String[2];
        String other = "gt_rec_b", id = "gt_rec";
        var root = WorldState.root();
        var oldEra = root.has(LeaderArmy.PRESET_KEY) ? root.get(LeaderArmy.PRESET_KEY).deepCopy() : null;
        Runnable end = () -> {
            if (oldEra == null) root.remove(LeaderArmy.PRESET_KEY); else root.add(LeaderArmy.PRESET_KEY, oldEra);
            end(ctx, names, other, id);
        };
        LeaderPanelGameTests.run(ctx, "gt_rec_a", (leaderA, tick) -> {
            if (tick < 3) return false;
            var world = ctx.getLevel();
            var server = world.getServer();
            try {
                if (phase[0] == 0) {
                    LeaderArmy.of(id);
                    CritFixGameTests.spawn(ctx, other, new Vec3(30.5, 1, 14.5), 0);
                    phase[0] = 1;
                    return false;
                }
                LeaderArmy a = LeaderArmy.nul(), b = LeaderArmy.byId(id);
                var leaderB = server.getPlayerList().getPlayerByName(other);
                if (leaderB == null || leaderB.tickCount < 5) return false;
                if (phase[0] == 1) {
                    leaderB.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
                    leaderB.getInventory().clearContent();
                    leaderB.setItemInHand(InteractionHand.MAIN_HAND, Tokens.claim(leaderB, b, true, false).token());
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (tick - at[0] < 5) return false;
                    ctx.assertTrue(leaderB.getUUID().equals(b.leader) && LeaderArmy.forOwner(leaderB.getUUID()) == b, "fixture: B leads the second army: " + b.leader);
                    // NULL 军换成 JamatoP；第二支军队没定过领袖，是军队文件里的第一位
                    root.addProperty(LeaderArmy.PRESET_KEY, "jamatop");
                    ctx.assertTrue(a.preset().id().equals("jamatop") && b.preset().id().equals("spokeishere"), "fixture: the two armies have different leaders: " + a.preset().id() + " / " + b.preset().id());
                    ctx.assertTrue(BotSpawning.spawn(server.createCommandSourceStack().withSuppressedOutput(), world, ctx.absoluteVec(new Vec3(14.5, 1, 20.5)), 0,
                            "preset:troop:null_soldier.jamato", leaderA.getUUID(), null, false, 4, LeaderArmy.forOwner(leaderA.getUUID())), "army A soldier");
                    names[0] = BotSpawning.lastSpawned;
                    ctx.assertTrue(GtFixtures.troop(world, ctx.absoluteVec(new Vec3(26.5, 1, 20.5)), 0,
                            TroopFixture.SOLDIER, leaderB.getUUID(), false, 4), "army B soldier");
                    names[1] = BotSpawning.lastSpawned;
                    // 登记之后、上线之前：B 交出信物，这支军队的首领和上一任首领都清掉。之后按召唤者再也找不回这支军队
                    leaderB.getInventory().clearContent();
                    b.leader = null;
                    ArmyFixtures.forget(id);
                    ctx.assertTrue(!NullArmy.units().containsKey(names[1]), "fixture: the second army's soldier is registered but not enlisted yet");
                    ctx.assertTrue(LeaderArmy.forOwner(leaderB.getUUID()) == a, "control: by its summoner the soldier would now be a NULL-army soldier");
                    at[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                var pa = server.getPlayerList().getPlayerByName(names[0]);
                var pb = server.getPlayerList().getPlayerByName(names[1]);
                if (pa == null || pb == null || pa.tickCount < 10 || pb.tickCount < 10 || tick - at[0] < 25) return false;
                BotUnit ua = NullArmy.unitOf(pa), ub = NullArmy.unitOf(pb);
                if (ua == null || ub == null) return false;
                ctx.assertTrue(b.leader == null && b.holder() == null && LeaderArmy.forOwner(leaderB.getUUID()) == a,
                        "control: the second army still has no leader and the summoner still maps to the NULL army: " + b.leader + " / " + b.holder());
                ctx.assertTrue(LeaderArmy.ofUnit(ub) == b, "the soldier belongs to the army it was registered into: " + LeaderArmy.ofUnit(ub).faction);
                ctx.assertTrue(LeaderArmy.ofUnit(ua) == a, "control: the NULL-army soldier is unaffected: " + LeaderArmy.ofUnit(ua).faction);
                ctx.assertTrue(b.members.containsKey(names[1]) && b.squadOf(names[1]) == 4 && !a.members.containsKey(names[1]) && a.members.containsKey(names[0]),
                        "it joined the squad reserved for it in its own army's roster: " + a.members.keySet() + " / " + b.members.keySet());
                ctx.assertTrue(pb.getTeam() != null && !pa.isAlliedTo(pb), "and not the NULL army's scoreboard team: "
                        + (pb.getTeam() == null ? null : pb.getTeam().getName()));
                // 补给记录：写出、经文本再读回，军队不丢；这一版之前的记录没有这个键 = NULL 军；记录的军队不存在时不恢复
                JsonObject written = new JsonObject();
                SupplyJobs.identity(written, ub, names[1]);
                JsonObject read = JsonParser.parseString(written.toString()).getAsJsonObject();
                ctx.assertTrue(id.equals(SupplyJobs.text(read, "army")) && NullArmy.supplyArmy(read) == b && read.get("squad").getAsInt() == 4,
                        "the supply record carries the soldier's army and its squad in that army: " + read);
                JsonObject nul = new JsonObject();
                SupplyJobs.identity(nul, ua, names[0]);
                ctx.assertTrue(NullArmy.supplyArmy(JsonParser.parseString(nul.toString()).getAsJsonObject()) == a, "control: a NULL-army soldier's record reads back as the NULL army");
                // 兵种表已删，记录里不再有 rank：兵是谁只看 spec 里的 Bot 与位置（ontology §1.2）
                ctx.assertTrue(SupplyJobs.specJson(ub.spec).equals(read.getAsJsonObject("spec")) && !read.has("rank"),
                        "the supply snapshot preserves the actual Bot, partition and position: " + read.getAsJsonObject("spec"));
                read.addProperty("army", "gt_rec_gone");
                boolean refused = false;
                try {
                    NullArmy.supplyArmy(read);
                } catch (IllegalArgumentException unknown) {
                    refused = true;
                }
                ctx.assertTrue(refused, "a record naming an army that no longer exists is not handed to another army");
                // 各兵按自己的 Bot 出生，之后换领袖不重抽
                ctx.assertTrue(ua.spec.placement().troop() && ub.spec.placement().troop()
                        && TroopFixture.of(ua).key.equals("soldier") && TroopFixture.of(ub).key.equals("soldier")
                        && "preset:troop:null_soldier.jamato".equals(ua.spec.bot()) && "preset:troop:null_soldier.spoke".equals(ub.spec.bot()),
                        "each registration freezes its own explicit soldier Bot");
                double fa = ua.habits.profile().num("idle.fidgetScale", -1), fb = ub.habits.profile().num("idle.fidgetScale", -1);
                ctx.assertTrue(fb == 1, "the second army's soldier was drawn with its own Bot's style (spoke): fidget scale " + fb);
                ctx.assertTrue(fa == 0.1, "control: the NULL-army soldier registered in the same tick was drawn with the jamato Bot's style: fidget scale " + fa);
                ctx.assertTrue("troop:null_soldier.spoke".equals(ub.spec.kit()) && "troop:null_soldier.jamato".equals(ua.spec.kit()),
                        "each soldier received the equipment of its selected Bot");
                ctx.assertTrue(TroopFixture.inEra(TroopFixture.WRAITH, b.preset()) && !TroopFixture.inEra(TroopFixture.WRAITH, a.preset()) && !TroopFixture.inEra(TroopFixture.WRAITH, LeaderArmy.nullPreset()),
                        "a leader's squads are asked of the army; without an army in hand the answer is the NULL army's");
                ctx.assertTrue(b.setPreset("jamatop") && !b.setPreset("jamatop") && b.preset().id().equals("jamatop"), "the second army changes its leader by itself");
                var savedArmy = root.getAsJsonObject(LeaderArmy.KEY).getAsJsonObject(id);
                ctx.assertTrue(savedArmy.has("preset") && savedArmy.get("preset").getAsString().equals("jamatop") && root.get(LeaderArmy.PRESET_KEY).getAsString().equals("jamatop")
                        && !(root.getAsJsonObject(LeaderArmy.KEY).get("null") instanceof JsonObject n && n.has("preset")),
                        "its leader is saved on its own record; the NULL army's stays at the root key: " + savedArmy);
                root.addProperty(LeaderArmy.PRESET_KEY, "spokeishere");
                ctx.assertTrue(b.preset().id().equals("jamatop") && a.preset().id().equals("spokeishere") && NullArmy.unitRefusal(ua) == null && NullArmy.unitRefusal(ub) == null,
                        "control: changing the NULL army's leader does not change the second army's");
                ctx.assertTrue("preset:troop:null_soldier.spoke".equals(ub.spec.bot()) && ub.habits.profile().num("idle.fidgetScale", -1) == 1, "a soldier already in the field keeps the profile it was drawn with");
                // 信物状态一张表（S1.2）：一名玩家身上的有效信物各指挥哪支军队，按背包格的顺序；作废的和普通图腾不算。同一 tick 内放上再拿走，军队看不到
                var inv = leaderA.getInventory();
                var nullToken = inv.getItem(0).copy();
                var stale = Tokens.issue(server, b);
                var token = Tokens.issue(server, b);
                ctx.assertTrue(ArmyFixtures.isValid(nullToken) && "null".equals(Tokens.validArmy(nullToken)) && id.equals(Tokens.validArmy(token)) && !ArmyFixtures.isValid(token),
                        "each token is valid for the army whose record carries its number: " + Tokens.validArmy(nullToken) + " / " + Tokens.validArmy(token));
                ctx.assertTrue(Tokens.validArmy(stale) == null && Tokens.validArmy(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.TOTEM_OF_UNDYING)) == null,
                        "control: a superseded token and a plain totem are valid for no army");
                inv.setItem(9, token.copy());
                inv.setItem(10, stale.copy());
                inv.setItem(11, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.TOTEM_OF_UNDYING));
                ctx.assertTrue(Tokens.heldArmies(leaderA).equals(java.util.List.of("null", id)) && "null".equals(Tokens.heldArmy(leaderA)) && Tokens.carries(leaderA, LeaderArmy.ROOT_KEYED),
                        "a player carrying two valid tokens holds both armies, in inventory order: " + Tokens.heldArmies(leaderA));
                inv.setItem(0, token.copy());
                inv.setItem(9, nullToken.copy());
                ctx.assertTrue(Tokens.heldArmies(leaderA).equals(java.util.List.of(id, "null")) && id.equals(Tokens.heldArmy(leaderA)) && Tokens.carries(leaderA, LeaderArmy.ROOT_KEYED),
                        "the order follows the slots: " + Tokens.heldArmies(leaderA));
                inv.setItem(0, nullToken.copy());
                for (int slot = 9; slot <= 11; slot++) inv.setItem(slot, net.minecraft.world.item.ItemStack.EMPTY);
                ctx.assertTrue(Tokens.heldArmies(leaderA).equals(java.util.List.of("null")), "control: with one token it is one army: " + Tokens.heldArmies(leaderA));
                end.run();
                return true;
            } catch (RuntimeException failed) {
                end.run();
                throw failed;
            }
        });
    }

    /** 夹具的收尾只管 NULL 军的编队：第二支军队的兵在这里送走，再把那支军队从表里拿掉 */
    private static void end(GameTestHelper ctx, String[] names, String other, String id) {
        var server = ctx.getLevel().getServer();
        Dismissal.dismissWhere(server, q -> {
            String n = q.getName().getString().toLowerCase(java.util.Locale.ROOT);
            return n.equals(names[0]) || n.equals(names[1]);
        });
        io.github.noncontextual.playerecho.army.GtArmies.forget(id);
        CritFixGameTests.kill(ctx, other);
    }
}
