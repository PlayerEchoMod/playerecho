package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.NullIds;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.unit.LeaderDraws;
import io.github.noncontextual.playerecho.unit.MaceKit;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.CalloutAnswer;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.brain.core.OrderView;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * AC-SLICEE-CMD-1（作者 10-31「slicee 为什么不听指令」）：军队的 _slicee 走 NULL 兵路径、跑指挥官大脑，和指挥官一样执行姿态与命令。
 * 领袖 + 一名 _slicee（没有模板队要它 → 未编队：slicee，被动用旧聚合 @0p，其余命令指定 @0slicee）：①唯一、规格（kit、习惯层是 slicee 不是 commander）；②被动不主动打；
 * ③驻扎到点、到自己的站格；④巡逻按到点前进；⑤攻击后回到驻扎、驻扎点不变
 */
public class SliceeCmdGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_slicee_cmd_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 6000)
    public void ac_slicee_cmd_1(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        String slicee = GtFixtures.SLICEE.nick();
        // _slicee 是固定名，按真实档案生成；测试服离线，先放一条离线档案进名字缓存
        server.services().nameToIdCache().add(new NameAndId(NullIds.fresh(slicee), slicee));
        long[] mark = {0};
        int[] stage = {0}, seen = {0};
        LivingEntity[] wolf = {null};
        Husk[] c = {null};
        Vec3[] hold = {null};
        List<String> report = new ArrayList<>();
        LeaderOrderGameTests.army(ctx, 31101, "gt_slc_lead", new TroopFixture[0], (p, t) -> {
            // Q（带 sr.enemy、没动过手的假人）只在被动那两段在场附近：被动听到之前不放，免得先被打
            ServerPlayer q = stage[0] == 2 || stage[0] == 3 ? LeaderOrderGameTests.fake(ctx, "gt_slc_q", new Vec3(48.5, 1, 30.5), true) : null;
            BotUnit u = NullArmy.units().get(slicee);
            ServerPlayer sp = u == null ? null : server.getPlayerList().getPlayer(u.id);
            switch (stage[0]) {
                case 0 -> {
                    ctx.assertTrue(GtFixtures.spawn(ctx.getLevel(), ctx.absoluteVec(new Vec3(44.5, 1, 26.5)), 0f,
                            GtFixtures.SLICEE, p.getUUID(), false, -1), "AC-SLICEE-CMD-1: spawnPerson refused");
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    if (sp == null || ArmyFixtures.pending() > 0) {
                        ctx.assertTrue(t - mark[0] < 600, "AC-SLICEE-CMD-1: _slicee did not join");
                        return false;
                    }
                    // ① 唯一：再生成都被拒，全服恰 1 名
                    ctx.assertTrue(!GtFixtures.spawn(ctx.getLevel(), ctx.absoluteVec(new Vec3(46.5, 1, 26.5)), 0f,
                            GtFixtures.SLICEE, p.getUUID(), false, -1), "AC-SLICEE-CMD-1 ①: second spawnPerson accepted");
                    int named = 0;
                    for (ServerPlayer x : server.getPlayerList().getPlayers()) if (x.getName().getString().equalsIgnoreCase(slicee)) named++;
                    ctx.assertTrue(named == 1 && ArmyFixtures.pending() == 0 && ArmyFixtures.pendingFighters() == 0 && Dismissal.fighterNames().isEmpty()
                                    && NullArmy.personCount() == 1 && NullArmy.personCount() == 1 && NullArmy.count() == 0,
                            "AC-SLICEE-CMD-1 ①: not unique: players " + named + ", persons " + NullArmy.personCount() + ", maces " + NullArmy.personCount() + ", NULL " + NullArmy.count());
                    // 人物：没有模板队要它 → 未编队：slicee；大脑 = 指挥官（锤兵宿主），习惯层与 kit 按 slicee
                    ctx.assertTrue(LeaderOrderGameTests.army().squadOf(slicee) == Squad.personPool("slicee"), "AC-SLICEE-CMD-1 ①: _slicee in squad " + LeaderOrderGameTests.army().squadOf(slicee));
                    ctx.assertTrue(GtFixtures.SLICEE.bot().equals(u.spec.bot()) && TroopFixture.of(u) == null && MacePack.LIVE.containsKey(u.id),
                            "AC-SLICEE-CMD-1 ①: not a commander-brained person: spec " + u.spec + ", rank " + TroopFixture.of(u));
                    ctx.assertTrue(u.profile().equals(GtFixtures.SLICEE.profile()), "AC-SLICEE-CMD-1 ①: profile " + u.profile());
                    // 习惯：maceOpener 的 ground 中心是 slicee 的（指挥官那层 × 0.2，IntendedChangeTest），去掉每兵倍数后逐位比
                    ContentRegistry reg = ContentRegistry.get();
                    double mine = u.habits.profile().prefs("maceOpener", Map.of()).get("ground") / u.habits.profile().num("prefsUnit.maceOpener.ground", 1);
                    double sl = io.github.noncontextual.playerecho.army.PresetCatalog.profile("preset:person:slicee").prefs("maceOpener", Map.of()).get("ground"), cm = io.github.noncontextual.playerecho.army.PresetCatalog.profile("preset:troop:null_commander.spoke").prefs("maceOpener", Map.of()).get("ground");
                    ctx.assertTrue(Math.abs(mine - sl) < 1e-9 * Math.max(1, sl) && Math.abs(sl - cm) > 1e-6,
                            String.format(Locale.ROOT, "AC-SLICEE-CMD-1 ①: maceOpener.ground centre %.4f, slicee %.4f, commander %.4f", mine, sl, cm));
                    // kit：四件护甲都是 null:slicee 里的那件（带纹饰），且至少一件不在指挥官 kit 里（两套头盔相同，胸甲纹饰不同）
                    List<ItemStack> sk = Kits.effective(server, "person:slicee.null"), ck = Kits.effective(server, io.github.noncontextual.playerecho.army.TroopFixture.kit(io.github.noncontextual.playerecho.army.LeaderArmy.nullPreset(), "commander"));
                    List<String> notCmd = new ArrayList<>();
                    for (EquipmentSlot es : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
                        ctx.assertTrue(has(sk, sp.getItemBySlot(es)), "AC-SLICEE-CMD-1 ①: " + es + " " + sp.getItemBySlot(es) + " not from null:slicee");
                        if (!has(ck, sp.getItemBySlot(es))) notCmd.add(es.getName());
                    }
                    ctx.assertTrue(!notCmd.isEmpty(), "AC-SLICEE-CMD-1 ①: all four armour pieces are also in the commander kit");
                    report.add(String.format(Locale.ROOT, "① unique, 未编队：slicee, profile slicee (ground centre %.4f vs commander %.4f), null:slicee armour (not commander's: %s)", mine, cm, notCmd));
                    // ② 被动
                    var r = LeaderOrderGameTests.say(p, "playerecho army stance passive @0p");
                    ctx.assertTrue(r.result() == 1, "AC-SLICEE-CMD-1 ②: " + r.text());
                    ctx.assertTrue(r.text().indexOf("4z2e") < 0, "AC-SLICEE-CMD-1 ②: receipt still says 4z2e: " + r.text());
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    if (t - mark[0] < LeaderDraws.HEAR_MAX + 5 || q == null || q.tickCount < 2) {
                        ctx.assertTrue(t - mark[0] < 600, "AC-SLICEE-CMD-1 ②: Q did not join");
                        return false;
                    }
                    q.setInvulnerable(true);
                    wolf[0] = LeaderOrderGameTests.calm(ctx, EntityType.WOLF, new Vec3(44.5, 1, 30.5));
                    wolf[0].getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(1024);
                    wolf[0].setHealth(1024);
                    ctx.assertTrue(MaceKit.isEnemy(sp, q) && !CalloutAnswer.enemyOf(sp, q), "AC-SLICEE-CMD-1 ②: Q (sr.enemy, never hit) should be an enemy only under active");
                    ctx.assertTrue(!CalloutAnswer.enemyOf(sp, wolf[0]), "AC-SLICEE-CMD-1 ②: calm wolf attackable under passive");
                    stage[0] = 3;
                    mark[0] = t;
                }
                case 3 -> {
                    int tg = target(u);
                    ctx.assertTrue(tg != q.getId() && tg != wolf[0].getId(), "AC-SLICEE-CMD-1 ②: passive _slicee targeted " + (tg == q.getId() ? "Q" : "the wolf") + " at tick " + (t - mark[0]));
                    if (t - mark[0] < 300) return false;
                    wolf[0].discard();
                    LeaderOrderGameTests.fake(ctx, "gt_slc_q", new Vec3(48.5, 1, 30.5), false);
                    report.add("② passive: Q and calm wolf within 6 blocks untargeted 300 ticks");
                    // ③ 驻扎到 30 格外
                    Vec3 R = ctx.absoluteVec(new Vec3(12.5, 1, 44.5));
                    var r = LeaderOrderGameTests.say(p, String.format(Locale.ROOT, "playerecho army order area %.1f %.1f %.1f @0slicee", R.x, R.y, R.z));
                    ctx.assertTrue(r.result() == 1, "AC-SLICEE-CMD-1 ③: " + r.text());
                    stage[0] = 4;
                    mark[0] = t;
                }
                case 4 -> {
                    UnitOrders.Pts pts = LeaderOrderGameTests.army().points.get(slicee);
                    double d = pts == null || pts.slot == null ? 99 : LeaderOrderGameTests.horiz(sp.position(), LeaderOrderGameTests.v(pts.slot));
                    if (d > LeaderArmy.HOLD_ARRIVE) {
                        ctx.assertTrue(t - mark[0] <= 600, String.format(Locale.ROOT, "AC-SLICEE-CMD-1 ③: not at its hold cell after 600 ticks (%.1f blocks, follow %s)", d,
                                MacePack.LIVE.get(u.id) == null ? "-" : MacePack.LIVE.get(u.id).followWhy()));
                        return false;
                    }
                    ctx.assertTrue(BrainProbe.of(u).legacy("view",io.github.noncontextual.playerecho.brain.core.OrderView.class) != null && BrainProbe.of(u).legacy("view.fixed()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Leader.class) != null && BrainProbe.of(u).legacy("view.anchor()",io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.class) != OrderView.Anchor.LEADER, "AC-SLICEE-CMD-1 ③: hold anchor not fixed: " + BrainProbe.of(u).legacy("view",io.github.noncontextual.playerecho.brain.core.OrderView.class));
                    report.add(String.format(Locale.ROOT, "③ hold: at its own cell (%.1f blocks) after %d ticks", d, t - mark[0]));
                    // ④ 巡逻
                    Vec3 A = ctx.absoluteVec(new Vec3(20.5, 1, 40.5)), B = ctx.absoluteVec(new Vec3(50.5, 1, 40.5)), C = ctx.absoluteVec(new Vec3(35.5, 1, 64.5));
                    LeaderArmy.logging = true;
                    LeaderArmy.EVENTS.clear();
                    seen[0] = 0;
                    var r = LeaderOrderGameTests.say(p, String.format(Locale.ROOT, "playerecho army order patrol loop %.1f %.1f %.1f %.1f %.1f %.1f %.1f %.1f %.1f @0slicee",
                            A.x, A.y, A.z, B.x, B.y, B.z, C.x, C.y, C.z));
                    ctx.assertTrue(r.result() == 1, "AC-SLICEE-CMD-1 ④: " + r.text());
                    stage[0] = 5;
                    mark[0] = t;
                }
                case 5 -> {
                    StringBuilder seq = new StringBuilder("0");
                    int skips = 0;
                    for (String e : LeaderArmy.EVENTS) {
                        String[] f = e.split(" ");
                        if (!f[0].equals(String.valueOf(Squad.personPool("slicee")))) continue;
                        if (f[1].equals("skip")) skips++;
                        if (f[1].equals("reach") || f[1].equals("skip")) seq.append(f[2]);
                    }
                    ctx.assertTrue(skips == 0, "AC-SLICEE-CMD-1 ④: stuck skips with no obstacle: " + LeaderArmy.EVENTS);
                    if (seq.length() < 4) {
                        ctx.assertTrue(t - mark[0] <= 2400, "AC-SLICEE-CMD-1 ④: fewer than 3 advances in 2400 ticks: " + seq + " " + LeaderArmy.EVENTS);
                        return false;
                    }
                    for (int i = 0; i < seq.length(); i++) ctx.assertTrue(seq.charAt(i) - '0' == i % 3, "AC-SLICEE-CMD-1 ④: waypoint sequence " + seq);
                    report.add("④ patrol: waypoints " + seq + " in " + (t - mark[0]) + " ticks, 0 skips");
                    LeaderArmy.logging = false;
                    // ⑤ 驻扎在领袖身边，再攻击 25 格外的尸壳：攻击结束回到驻扎、点不变
                    var r = LeaderOrderGameTests.say(p, "playerecho army order area ~ ~ ~ @0slicee");
                    ctx.assertTrue(r.result() == 1, "AC-SLICEE-CMD-1 ⑤: " + r.text());
                    stage[0] = 6;
                    mark[0] = t;
                }
                case 6 -> {
                    UnitOrders.Pts pts = LeaderOrderGameTests.army().points.get(slicee);
                    double d = pts == null || pts.slot == null ? 99 : LeaderOrderGameTests.horiz(sp.position(), LeaderOrderGameTests.v(pts.slot));
                    if (d > LeaderArmy.HOLD_ARRIVE) {
                        ctx.assertTrue(t - mark[0] <= 900, "AC-SLICEE-CMD-1 ⑤: did not get back to the hold near the leader in 900 ticks");
                        return false;
                    }
                    hold[0] = LeaderOrderGameTests.holdPt(sp);
                    c[0] = SoldierGameTests.dummy(ctx, new Vec3(40.5, 1, 46.5));
                    c[0].getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(60);
                    c[0].setHealth(60);
                    var r = LeaderOrderGameTests.say(p, "playerecho army order attack " + c[0].getStringUUID() + " @0slicee");
                    UnitOrders.State st = LeaderOrderGameTests.sq(Squad.personPool("slicee")).state;
                    ctx.assertTrue(r.result() == 1 && st.temp() != null && st.temp().fallback().type().equals("hold"), "AC-SLICEE-CMD-1 ⑤: " + r.text() + " " + st);
                    stage[0] = 7;
                    mark[0] = t;
                }
                case 7 -> {
                    if (!c[0].isRemoved()) {
                        ctx.assertTrue(t - mark[0] < 900, "AC-SLICEE-CMD-1 ⑤: attack target 25 blocks out not killed in 900 ticks (target " + target(u) + ", husk hp " + c[0].getHealth() + ")");
                        return false;
                    }
                    UnitOrders.State st = LeaderOrderGameTests.sq(Squad.personPool("slicee")).state;
                    ctx.assertTrue(st.temp() == null && st.order().type().equals("hold") && st.order().dest() != null, "AC-SLICEE-CMD-1 ⑤: after the kill " + st);
                    ctx.assertTrue(hold[0] != null && hold[0].equals(LeaderOrderGameTests.holdPt(sp)), "AC-SLICEE-CMD-1 ⑤: hold point resampled " + hold[0] + " -> " + LeaderOrderGameTests.holdPt(sp));
                    report.add("⑤ attack: husk killed after " + (t - mark[0]) + " ticks, reverted to hold, point unchanged");
                    stage[0] = 8;
                    mark[0] = t;
                }
                case 8 -> {
                    double d = LeaderOrderGameTests.horiz(sp.position(), hold[0]);
                    if (d > LeaderOrderGameTests.roamLimit(u)) {
                        ctx.assertTrue(t - mark[0] < 400, String.format(Locale.ROOT, "AC-SLICEE-CMD-1 ⑤: not back at the hold point within 400 ticks (%.1f blocks)", d));
                        return false;
                    }
                    report.add("back at the hold point " + (t - mark[0]) + " ticks after the kill");
                    SoldierGameTests.log("AC-SLICEE-CMD-1 pass: %s", String.join("; ", report));
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    /** 锤兵宿主这一 tick 的目标实体编号，没有为 −1 */
    static int target(BotUnit u) {
        MacePack h = u == null ? null : MacePack.LIVE.get(u.id);
        return h == null || h.snap == null || h.snap.target() == null ? -1 : h.snap.target().id;
    }

    static boolean has(List<ItemStack> kit, ItemStack s) {
        if (s.isEmpty()) return false;
        for (ItemStack k : kit) if (ItemStack.isSameItemSameComponents(k, s)) return true;
        return false;
    }
}
