package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIssue;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static io.github.noncontextual.playerecho.SquadTemplateGameTests.Steps;
import static io.github.noncontextual.playerecho.SquadTemplateGameTests.in;
import static io.github.noncontextual.playerecho.SquadTemplateGameTests.ok;
import static io.github.noncontextual.playerecho.SquadTemplateGameTests.no;
import static io.github.noncontextual.playerecho.SquadTemplateGameTests.ranked;
import static io.github.noncontextual.playerecho.SquadTemplateGameTests.settled;
import static io.github.noncontextual.playerecho.SquadTemplateGameTests.sq;
import io.github.noncontextual.playerecho.SquadTemplateGameTests.Steps;

/**
 * Wraith 兵种（design/wraith.md §2）：AC-WRAITH-1 出兵与领袖编制、AC-WRAITH-3 编队。NULL 军领袖写 playerecho.json 的 nullPreset（LeaderArmy.PRESET_KEY），结束或失败时删掉（= 默认 SpokeIsHere）
 */
public class WraithGameTests {
    private static final TroopFixture W = TroopFixture.WRAITH;
    /** KitIssue.apply 填盔甲的顺序：kit 格 36–39 */
    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    static void preset(String e) {
        if (e == null) WorldState.root().remove(LeaderArmy.PRESET_KEY);
        else WorldState.root().addProperty(LeaderArmy.PRESET_KEY, e);
    }

    /** 同 SquadTemplateGameTests.run，开局 NULL 军领袖写 spokeishere，结束或失败清场时删掉 */
    static void run(GameTestHelper ctx, long seed, String lead, TroopFixture[] ranks, Steps steps) {
        MinecraftServer server = ctx.getLevel().getServer();
        preset("spokeishere");
        SquadTemplates.clear();
        LeaderOrderGameTests.army(ctx, seed, lead, ranks, (p, t) -> {
            try {
                boolean done = steps.run(ctx, p, t);
                if (done) tidy(server);
                return done;
            } catch (RuntimeException | AssertionError e) {
                tidy(server);
                throw e;
            }
        });
    }

    static void tidy(MinecraftServer server) {
        SquadTemplateGameTests.tidy(server);
        preset(null);
    }

    static List<String> wraiths() {
        List<String> l = new ArrayList<>();
        for (Map.Entry<String, BotUnit> e : NullArmy.units().entrySet()) if (TroopFixture.of(e.getValue()) == W) l.add(e.getKey());
        return l;
    }

    // ---------------- AC-WRAITH-1 ----------------

    /**
     * SpokeIsHere：Wraith 3 → 兵设置出兵后恰 3 名 rank WRAITH、kit null:wraith（盔甲逐件同生效 kit）、指挥官大脑、在未编队·Wraith；
     * JamatoP：生成页没有 Wraith 格（编制里没有）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_wraith_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_wraith_1(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        run(ctx, 41001, "gt_wraith1_lead", SquadTemplateGameTests.NONE, new Steps()
                .once("spoke stage", p -> {
                    ok(ctx, p, "config soldiers 0");
                    ok(ctx, p, "config generals 0");
                    ok(ctx, p, "config commanders 0");
                    ok(ctx, p, "config slicee false");
                    ok(ctx, p, "config wraith 3");
                    LeaderOrderGameTests.Said s = ok(ctx, p, "army stage");
                    ctx.assertTrue(s.text().contains("已生成 3 名"), "AC-WRAITH-1: spoke stage reply " + s.text());
                })
                .then("online", 600, (p, dt) -> settled() && wraiths().size() == 3)
                .once("spoke check", p -> {
                    List<ItemStack> kit = Kits.effective(server, "troop:null_wraith.spoke");
                    int armor = 0;
                    for (int i = 0; i < 4; i++) if (!kit.get(36 + i).isEmpty()) armor++;
                    ctx.assertTrue(armor > 0, "AC-WRAITH-1: null:wraith has no armour to compare");
                    for (String n : wraiths()) {
                        BotUnit u = NullArmy.units().get(n);
                        ServerPlayer q = server.getPlayerList().getPlayer(u.id);
                        ctx.assertTrue(GtFixtures.defaultTroop(u, TroopFixture.WRAITH) && MacePack.LIVE.containsKey(u.id) && u.profile().equals("preset:troop:null_wraith"),
                                "AC-WRAITH-1: " + n + " spec " + u.spec + " mace group " + MacePack.LIVE.containsKey(u.id) + " profile " + u.profile());
                        ctx.assertTrue(LeaderArmy.nul().squadOf(n) == Squad.POOL_WRAITH, "AC-WRAITH-1: " + n + " in squad " + LeaderArmy.nul().squadOf(n));
                        for (int i = 0; i < 4; i++)
                            ctx.assertTrue(ItemStack.isSameItemSameComponents(q.getItemBySlot(ARMOR[i]), kit.get(36 + i)),
                                    "AC-WRAITH-1: " + n + " " + ARMOR[i] + " " + q.getItemBySlot(ARMOR[i]) + " vs kit " + kit.get(36 + i));
                    }
                    SoldierGameTests.log("AC-WRAITH-1 spoke: 3 Wraith, commander brain, profile wraith, armour = null:wraith, pool %d", Squad.POOL_WRAITH);
                    Dismissal.dismissAll(server);
                    preset("jamatop");
                })
                .then("gone", 200, (p, dt) -> NullArmy.units().isEmpty() && ArmyFixtures.pending() == 0)
                // rc.4 的「这个时期出不了 Wraith，生成整次被拒」已随时期取消（ontology §2、§9.5：玩家生成页自己选行，任何 Bot 都可放进编队；c1f6fb207 删了拒绝）。
                // 剩下的是生成页按领袖编制画格：JamatoP 的编制没有 Wraith，生成页不画 Wraith 格
                .once("jamato check", p -> {
                    // 生成页是设置 + 确认页（panel_rules 守则 3）：草稿从真实设置读入
                    StrikePanel.openFeature(p, StrikePanel.View.ARMY);
                    StrikePanel h = GtFixtures.panel(ctx, p);
                    ctx.assertTrue(java.util.Arrays.stream(PanelFixtures.cells(h)).noneMatch(c -> c == StrikePanel.Control.WRAITHS || c == StrikePanel.Control.RANK),
                            "AC-WRAITH-1: the JamatoP generation panel must omit all three Spoke-only Wraith roles");
                    p.closeContainer();
                    SoldierGameTests.log("AC-WRAITH-1 pass: spoke 3 Wraith; JamatoP generation page has no Wraith cells");
                }));
    }

    // ---------------- AC-WRAITH-3 ----------------

    /**
     * @0w 只命令 Wraith 池；模板 wraith 2 建队从 Wraith 池调人，不够按模板生成；解散回 Wraith 池
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_wraith_3", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800)
    public void ac_wraith_3(GameTestHelper ctx) {
        TroopFixture[] three = {W, W, W};
        run(ctx, 41003, "gt_wraith3_lead", three, new Steps()
                .then("pooled", 200, (p, dt) -> settled() && ranked(Squad.POOL_WRAITH, W).size() == 3)
                .once("@0w", p -> {
                    ok(ctx, p, "config idlefill off");
                    ok(ctx, p, "army stance passive @0w");
                    ctx.assertTrue(sq(Squad.POOL_WRAITH).state.stance().equals("passive"), "AC-WRAITH-3: Wraith pool stance " + sq(Squad.POOL_WRAITH).state);
                    for (int n : Squad.POOLS)
                        if (n != Squad.POOL_WRAITH) ctx.assertTrue(sq(n).state.stance().equals("active"), "AC-WRAITH-3: @0w reached pool " + n + " " + sq(n).state);
                    ok(ctx, p, GtFixtures.template("W", Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "wraith").bot, 2)));
                    LeaderOrderGameTests.Said s = ok(ctx, p, "squad new W 5");
                    ctx.assertTrue(s.text().contains("从未编队调 2 名") && ranked(5, W).size() == 2 && ranked(Squad.POOL_WRAITH, W).size() == 1 && Staging.count() == 0,
                            "AC-WRAITH-3: squad new W 5 " + s.text() + " squad 5 " + ranked(5, W) + " pool " + ranked(Squad.POOL_WRAITH, W));
                    ok(ctx, p, GtFixtures.template("W2", Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "wraith").bot, 3)));
                    // 编队命令只从池里调（作者 11-08）：缺的 2 名由生成命令 faction stage fill 补
                    s = ok(ctx, p, "squad new W2 6");
                    ctx.assertTrue(s.text().contains("从未编队调 1 名") && s.text().contains("人数 1/3") && s.text().contains(SquadOps.GO_GENERATE) && Staging.count() == 0 && ranked(Squad.POOL_WRAITH, W).isEmpty(),
                            "AC-WRAITH-3: squad new W2 6 " + s.text() + " staged " + Staging.count());
                    s = ok(ctx, p, "army stage fill 6");
                    ctx.assertTrue(Staging.count() == 2, "AC-WRAITH-3: stage fill 6 " + s.text() + " staged " + Staging.count());
                })
                .then("online", 600, (p, dt) -> settled() && ranked(6, W).size() == 3)
                .once("disband", p -> {
                    ok(ctx, p, "squad disband 5");
                    ctx.assertTrue(ranked(Squad.POOL_WRAITH, W).size() == 2 && ranked(5, W).isEmpty() && sq(5).template == null,
                            "AC-WRAITH-3: disband 5 -> pool " + ranked(Squad.POOL_WRAITH, W) + " squad 5 " + ranked(5, W));
                    SoldierGameTests.log("AC-WRAITH-3 pass: @0w only the Wraith pool; W 2 pulled from the pool; W2 3 pulled 1 + staged 2; disband -> pool 2");
                }));
    }
}
