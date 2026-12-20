package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.unit.LeaderDraws;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.CalloutAnswer;
import io.github.noncontextual.playerecho.unit.HoldSpot;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Mouse;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.core.Need;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static io.github.noncontextual.playerecho.LeaderOrderGameTests.anyTargets;
import static io.github.noncontextual.playerecho.LeaderOrderGameTests.army;
import static io.github.noncontextual.playerecho.LeaderOrderGameTests.calm;
import static io.github.noncontextual.playerecho.LeaderOrderGameTests.fake;
import static io.github.noncontextual.playerecho.LeaderOrderGameTests.horiz;
import static io.github.noncontextual.playerecho.LeaderOrderGameTests.say;
import static io.github.noncontextual.playerecho.LeaderOrderGameTests.sq;
import static io.github.noncontextual.playerecho.LeaderOrderGameTests.units;

/** 编队姿态 v3（docs/design/stance_v3.md §8 1–4 与坚守原地；AC-STANCE3-1..5） */
public class StanceV3GameTests {
    private static final int HEARD = LeaderDraws.HEAR_MAX + 5;

    private static <T extends LivingEntity> T tough(T e) {
        e.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
        e.setHealth(1024);
        return e;
    }

    /**
     * AC-STANCE3-1 被动：敌对怪路过不打；怪打了兵之后打它；首领先打一只猪：首领还在打的 5 秒（100 tick）内跟着打、猪不进反击记录，之后不再可打
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_stance3_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_stance3_1_passive(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        long[] mark = {0};
        int[] stage = {0};
        Husk[] husk = {null};
        LivingEntity[] pig = {null};
        List<String> report = new ArrayList<>();
        army(ctx, 31001, "gt_st3_1_lead", 4, (p, t) -> {
            switch (stage[0]) {
                case 0 -> {
                    if (mark[0] == 0) {
                        ctx.assertTrue(say(p, "playerecho army stance passive").result() == 1, "AC-STANCE3-1: stance passive");
                        mark[0] = Math.max(1, t);
                    }
                    if (t - mark[0] < HEARD) return false;
                    husk[0] = tough(calm(ctx, EntityType.HUSK, new Vec3(40.5, 1, 32.5)));
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    ServerPlayer sp = units(server).get(0);
                    ctx.assertTrue(!anyTargets(husk[0]) && !CalloutAnswer.enemyOf(sp, husk[0]), "AC-STANCE3-1 ①: passive went for a passing hostile mob");
                    if (t - mark[0] < 200) return false;
                    float hp = sp.getHealth();
                    ctx.assertTrue(husk[0].doHurtTarget(ctx.getLevel(), sp) && sp.getHealth() < hp, "fixture: the husk's real melee hurts a soldier");
                    ctx.assertTrue(LeaderArmy.nul().counter.has(husk[0].getUUID(), server.getTickCount()), "AC-STANCE3-1 ②: a mob that hurt a soldier enters the counter record");
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    if (!anyTargets(husk[0])) {
                        ctx.assertTrue(t - mark[0] <= 40, "AC-STANCE3-1 ②: passive did not go for the husk within 40 ticks after it hit");
                        return false;
                    }
                    report.add("husk after hit " + (t - mark[0]));
                    husk[0].discard();
                    pig[0] = tough(calm(ctx, EntityType.PIG, new Vec3(41.5, 1, 22.0)));
                    stage[0] = 3;
                    mark[0] = t;
                }
                case 3 -> {
                    // 打过怪的兵先放下它（离场了），再让首领出手
                    if (t - mark[0] < 40) return false;
                    ServerPlayer sp = units(server).get(0);
                    ctx.assertTrue(!CalloutAnswer.enemyOf(sp, pig[0]), "AC-STANCE3-1 ③: a calm pig attackable under passive before the leader hit it");
                    // AC-STANCE3-1 ③「首领用剑真打一只猪」：同 SimpleLeaderTargetGameTests（那边首领出手在 0.9.0 验收日志里有 [leader] … attacks 行），
                    // 剑在主手、信物移到副手；原来主手拿着信物出手，日志里没有这一下的 [leader] 行，「首领正在打的」没记上
                    p.setItemInHand(InteractionHand.OFF_HAND, p.getMainHandItem().copy());
                    p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
                    ctx.assertTrue(BotInput.active(p) == null, "fixture: the leader's own input is not taken over by the soldier input layer (LeaderSwing skips driven players)");
                    LeaderOrderGameTests.look(p, pig[0].getEyePosition());
                    ctx.assertTrue(p.distanceTo(pig[0]) < 3, "fixture: the leader reaches the pig");
                    p.attack(pig[0]);
                    ctx.assertTrue(LeaderArmy.nul().leaderTargets.has(pig[0].getUUID(), server.getTickCount()), "AC-STANCE3-1 ③: the leader's hit marks 首领正在打的");
                    ctx.assertTrue(!LeaderArmy.nul().counter.has(pig[0].getUUID(), server.getTickCount()), "AC-STANCE3-1 ③: 首领先打不算 — the leader's own hit wrote the counter record");
                    stage[0] = 4;
                    mark[0] = t;
                }
                case 4 -> {
                    long d = t - mark[0];
                    ServerPlayer sp = units(server).get(0);
                    if (d < LeaderArmy.LEADER_TTL - 5) {
                        ctx.assertTrue(CalloutAnswer.enemyOf(sp, pig[0]), "AC-STANCE3-1 ③: the pig the leader is hitting is not attackable at " + d);
                        if (anyTargets(pig[0]) && report.size() == 1) report.add("pig joined " + d);
                        return false;
                    }
                    if (d <= LeaderArmy.LEADER_TTL + 5) return false;
                    ctx.assertTrue(report.size() == 2, "AC-STANCE3-1 ③: nobody joined the leader on the pig within 5 s");
                    ctx.assertTrue(!CalloutAnswer.enemyOf(sp, pig[0]), "AC-STANCE3-1 ③: the pig still attackable " + d + " ticks after the leader's hit");
                    if (d < LeaderArmy.LEADER_TTL + 100) return false;
                    ctx.assertTrue(!anyTargets(pig[0]), "AC-STANCE3-1 ③: soldiers still on the pig 5 s after the leader stopped");
                    pig[0].discard();
                    SoldierGameTests.log("AC-STANCE3-1 pass: passing husk ignored 200 ticks, %s, pig not in the counter record", report);
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    /** AC-STANCE3-2 停火：被玩家砍不还手、不躲、也不打路过的怪；P 设为首要目标后只打它 */
    @GameTest(environment = "fakesoldiers-gametest:ac_stance3_2", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void ac_stance3_2_ceasefire(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        long[] mark = {0};
        int[] stage = {0}, avoid = {0};
        long[] firstTarget = {-1};
        Husk[] husk = {null};
        army(ctx, 31002, "gt_st3_2_lead", 4, (p, t) -> {
            ServerPlayer P = fake(ctx, "gt_st3_2_p", new Vec3(40.5, 1, 27.5), true);
            if (P == null || P.tickCount < 2) return false;
            P.setInvulnerable(true);
            if (husk[0] != null) ctx.assertTrue(!anyTargets(husk[0]), "AC-STANCE3-2: a ceasefire soldier went for a passing hostile mob");
            switch (stage[0]) {
                case 0 -> {
                    if (mark[0] == 0) {
                        ctx.assertTrue(say(p, "playerecho army stance ceasefire").result() == 1, "AC-STANCE3-2: stance ceasefire");
                        mark[0] = Math.max(1, t);
                    }
                    if (t - mark[0] < HEARD) return false;
                    husk[0] = tough(calm(ctx, EntityType.HUSK, new Vec3(46.5, 1, 30.5)));
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    long d = t - mark[0];
                    ServerPlayer sp = units(server).get(0);
                    if (d % 15 == 0) P.attack(sp);
                    ctx.assertTrue(!anyTargets(P) && !CalloutAnswer.enemyOf(sp, P), "AC-STANCE3-2 ①: a ceasefire soldier hit back at " + d);
                    for (BotUnit u : NullArmy.soldiers()) {
                        BrainProbe b = BrainProbe.of(u);
                        if (b.need() == Need.AVOID && !b.has("voidOrLethalFall") && !b.has("trapped")) avoid[0]++;
                    }
                    ctx.assertTrue(avoid[0] == 0, "AC-STANCE3-2 ①: a ceasefire soldier dodged / retreated (AVOID) at " + d);
                    if (d < 200) return false;
                    ctx.assertTrue(LeaderArmy.nul().counter.has(P.getUUID(), server.getTickCount()), "fixture: P's hits are in the counter record");
                    var r = say(p, "playerecho army target set gt_st3_2_p @all");
                    ctx.assertTrue(r.result() == 1 && LeaderArmy.nul().primaryPick.primary(Squad.POOL_SOLDIER).contains(P.getUUID()), "AC-STANCE3-2 ②: target set " + r.text());
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    // 普通索敌逐 tick，编队点名观察分四个 tick 错开。两者必须在同一验收窗口内同时成立。
                    boolean targeted = anyTargets(P);
                    if (targeted && firstTarget[0] < 0) firstTarget[0] = t - mark[0];
                    var squad = sq(Squad.POOL_SOLDIER);
                    var attack = squad.state.temp();
                    ctx.assertTrue(t - mark[0] <= 200, "AC-STANCE3-2: no simultaneous target and primary order, first target=" + firstTarget[0] + " " + squad.state);
                    if (attack != null)
                        ctx.assertTrue(attack.primary() && P.getUUID().equals(attack.target()), "wrong primary order: " + squad.state);
                    if (!targeted || attack == null) return false;
                    ctx.assertTrue(say(p, "playerecho army target clear @all").result() == 1 && squad.state.temp() == null
                            && LeaderArmy.nul().primaryPick.primary(Squad.POOL_SOLDIER).isEmpty(), "clearing the primary list ends the hunt");
                    husk[0].discard();
                    SoldierGameTests.log("AC-STANCE3-2 pass: 200 ticks of hits, no hit back, no AVOID, husk ignored; target at %d, primary hunt at %d ticks after target set", firstTarget[0], t - mark[0]);
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    /**
     * AC-STANCE3-3 首要目标：两个编队设首要目标 = X，X 在线同维度 → 两队都去打；不死图腾挡下的一击不算阵亡（还在集合里）；X 下线 → 从两队的集合里移除，
     * 攻击结束回移动命令（作者 11-07：下线 / 真阵亡即移除，不是暂停）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_stance3_3", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void ac_stance3_3_primary(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        long[] mark = {0};
        int[] stage = {0};
        java.util.UUID[] xid = {null};
        army(ctx, 31003, "gt_st3_3_lead", 4, (p, t) -> {
            LeaderArmy a = LeaderArmy.nul();
            switch (stage[0]) {
                case 0 -> {
                    ServerPlayer X = fake(ctx, "gt_st3_3_x", new Vec3(40.5, 1, 50.5), false);
                    if (X == null || X.tickCount < 2) return false;
                    X.setInvulnerable(true);
                    xid[0] = X.getUUID();
                    List<String> names = new ArrayList<>(a.members.keySet());
                    ctx.assertTrue(names.size() == 4, "fixture: four soldiers");
                    for (int i = 0; i < 4; i++) a.move(names.get(i), i < 2 ? 1 : 2);
                    ctx.assertTrue(say(p, "playerecho army stance passive @1,2").result() == 1, "AC-STANCE3-3: stance passive");
                    var r = say(p, "playerecho army target set gt_st3_3_x @1,2");
                    ctx.assertTrue(r.result() == 1 && a.primaryPick.primary(1).contains(X.getUUID()) && a.primaryPick.primary(2).contains(X.getUUID()), "AC-STANCE3-3: target set " + r.text());
                    ctx.assertTrue(say(p, "playerecho army target set gt_st3_3_lead @1").result() != 1, "AC-STANCE3-3: the leader himself must be refused");
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    ServerPlayer X = server.getPlayerList().getPlayer(xid[0]);
                    ctx.assertTrue(X != null, "fixture: X online");
                    boolean both = true;
                    for (int n : new int[]{1, 2}) both &= sq(n).state.temp() != null && sq(n).state.temp().target().equals(X.getUUID());
                    if (!both || !anyTargets(X)) {
                        ctx.assertTrue(t - mark[0] <= 400, "AC-STANCE3-3 ①: squads 1 and 2 did not hunt X within 400 ticks: " + sq(1).state + " / " + sq(2).state);
                        return false;
                    }
                    // 不死图腾挡下的一击不是阵亡
                    X.setInvulnerable(false);
                    X.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                    X.hurtServer(ctx.getLevel(), X.damageSources().generic(), 10000);
                    X.setInvulnerable(true);
                    ctx.assertTrue(X.isAlive() && a.primaryPick.primary(1).contains(X.getUUID()) && a.primaryPick.primary(2).contains(X.getUUID()),
                            "AC-STANCE3-3 ②: a totem pop removed X from the primary targets");
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    if (t - mark[0] == 5) CritFixGameTests.kill(ctx, "gt_st3_3_x");
                    if (t - mark[0] < 25) return false;
                    ctx.assertTrue(server.getPlayerList().getPlayer(xid[0]) == null, "fixture: X logged off");
                    ctx.assertTrue(a.primaryPick.primary(1).isEmpty() && a.primaryPick.primary(2).isEmpty(), "AC-STANCE3-3 ③: X still a primary target after logging off");
                    ctx.assertTrue(sq(1).state.temp() == null && sq(2).state.temp() == null && sq(1).state.order().type().equals("follow"),
                            "AC-STANCE3-3 ③: the hunt did not end back on the movement posture: " + sq(1).state + " / " + sq(2).state);
                    SoldierGameTests.log("AC-STANCE3-3 pass: both squads hunted X, totem pop kept it, logoff removed it and the squads went back to follow");
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    /**
     * AC-LAYER-PRIMARY-1（作者 11-08「首要目标只在牵引区里打」）：两名兵驻扎在出兵位置旁、被动、首要目标 X 在 ~46 格外（牵引半径 ≤ 32）：
     * 300 tick 内编队不发攻击指令（没有 temp）、没人以 X 为目标、兵不离驻扎点超过牵引半径 + 2；X 走进区里（驻扎点旁 5 格）→ 200 tick 内有兵打它，仍不发攻击指令
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_layer_primary_hold", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void ac_layer_primary_hold(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        long[] mark = {0};
        int[] stage = {0};
        java.util.UUID[] xid = {null};
        Map<String, Vec3> spot = new HashMap<>();
        army(ctx, 31009, "gt_lay_pri_lead", 2, (p, t) -> {
            LeaderArmy a = LeaderArmy.nul();
            switch (stage[0]) {
                case 0 -> {
                    ServerPlayer X = fake(ctx, "gt_lay_pri_x", new Vec3(40.5, 1, 70.5), false);
                    if (X == null || X.tickCount < 2) return false;
                    X.setInvulnerable(true);
                    xid[0] = X.getUUID();
                    for (String n : new ArrayList<>(a.members.keySet())) a.move(n, 1);
                    ctx.assertTrue(say(p, "playerecho army stance passive @1").result() == 1, "stance passive");
                    Vec3 at = ctx.absoluteVec(new Vec3(37.5, 1, 24.5));
                    var h = say(p, String.format(Locale.ROOT, "playerecho army order area %.3f %.3f %.3f @1", at.x, at.y, at.z));
                    ctx.assertTrue(h.result() == 1, "order area next to the soldiers " + h.text());
                    var r = say(p, "playerecho army target set gt_lay_pri_x @1");
                    ctx.assertTrue(r.result() == 1 && a.primaryPick.primary(1).contains(X.getUUID()), "target set " + r.text());
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    if (t - mark[0] < HEARD) return false;
                    boolean on = true;
                    for (ServerPlayer q : units(server)) {
                        Vec3 s = LeaderOrderGameTests.holdPt(q);
                        ctx.assertTrue(s != null, "fixture: hold point sampled for " + q.getName().getString());
                        spot.put(q.getName().getString(), s);
                        on &= horiz(s, q.position()) <= 1.5;
                    }
                    if (!on) {
                        ctx.assertTrue(t - mark[0] < HEARD + 300, "fixture: soldiers never reached their hold points");
                        return false;
                    }
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    ServerPlayer X = server.getPlayerList().getPlayer(xid[0]);
                    ctx.assertTrue(sq(1).state.temp() == null, "AC-LAYER-PRIMARY-1 ①: a holding squad was sent hunting: " + sq(1).state);
                    ctx.assertTrue(!anyTargets(X), "AC-LAYER-PRIMARY-1 ①: a soldier targets the primary outside its leash zone");
                    for (ServerPlayer q : units(server)) {
                        BotUnit u = NullArmy.unitOf(q);
                        double d = horiz(spot.get(q.getName().getString()), q.position());
                        ctx.assertTrue(d <= u.holdLeash + 2, String.format(Locale.ROOT, "AC-LAYER-PRIMARY-1 ①: %s left its leash zone (%.1f > %.1f)", q.getName().getString(), d, u.holdLeash));
                    }
                    if (t - mark[0] < 300) return false;
                    Vec3 in = spot.values().iterator().next().add(0, 0, 5);
                    X.teleportTo(in.x, in.y, in.z);
                    stage[0] = 3;
                    mark[0] = t;
                }
                case 3 -> {
                    ServerPlayer X = server.getPlayerList().getPlayer(xid[0]);
                    ctx.assertTrue(sq(1).state.temp() == null, "AC-LAYER-PRIMARY-1 ②: still no hunting order inside the zone: " + sq(1).state);
                    if (!anyTargets(X)) {
                        ctx.assertTrue(t - mark[0] <= 200, "AC-LAYER-PRIMARY-1 ②: nobody fought the primary target inside the leash zone within 200 ticks");
                        return false;
                    }
                    SoldierGameTests.log("AC-LAYER-PRIMARY-1 pass: no hunt for 300 ticks while X was outside, X targeted %d ticks after entering the zone", t - mark[0]);
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    /**
     * AC-STANCE3-4 跟随某玩家：order follow player X → 锚点跟着 X；X 去了别的维度时就地驻扎（不追），回来接着跟
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_stance3_4", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800)
    public void ac_stance3_4_follow_player(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        long[] mark = {0};
        int[] stage = {0};
        Map<String, Vec3> held = new HashMap<>(), prevPos = new HashMap<>();
        int[] settledTicks = {0};
        String world = ctx.getLevel().dimension().identifier().toString();
        army(ctx, 31004, "gt_st3_4_lead", 3, (p, t) -> {
            ServerPlayer X = fake(ctx, "gt_st3_4_x", new Vec3(60.5, 1, 24.5), false);
            if (stage[0] < 3 && (X == null || X.tickCount < 2)) return false;
            if (X != null) X.setInvulnerable(true);
            switch (stage[0]) {
                case 0 -> {
                    var r = say(p, "playerecho army order follow player gt_st3_4_x @all");
                    ctx.assertTrue(r.result() == 1 && X.getUUID().equals(sq(Squad.POOL_SOLDIER).state.order().player()), "AC-STANCE3-4: follow player " + r.text());
                    ctx.assertTrue(SquadOps.orderLabel(sq(Squad.POOL_SOLDIER).state.order()).equals("跟随 gt_st3_4_x"), "AC-STANCE3-4: label "
                            + SquadOps.orderLabel(sq(Squad.POOL_SOLDIER).state.order()));
                    Vec3 to = ctx.absoluteVec(new Vec3(60.5, 1, 60.5));
                    X.teleportTo(to.x, to.y, to.z);
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    boolean near = true, still = true;
                    for (ServerPlayer q : units(server)) {
                        near &= horiz(q.position(), X.position()) <= 8;
                        Vec3 last = prevPos.put(q.getName().getString(), q.position());
                        still &= last != null && horiz(last, q.position()) < 0.05;
                    }
                    settledTicks[0] = (near && still) ? settledTicks[0] + 1 : 0;
                    if (settledTicks[0] < 20) {
                        ctx.assertTrue(t - mark[0] <= 500, "AC-STANCE3-4 ①: soldiers did not settle near X within 500 ticks");
                        return false;
                    }
                    // X 去下界：兵就地驻扎
                    CritFixGameTests.command(ctx, "execute in minecraft:the_nether run tp gt_st3_4_x 0 120 0");
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    long d = t - mark[0];
                    if (d == 20) for (ServerPlayer q : units(server)) held.put(q.getName().getString(), q.position());
                    if (d > 20) for (ServerPlayer q : units(server)) {
                        Vec3 at = held.get(q.getName().getString());
                        ctx.assertTrue(at == null || horiz(at, q.position()) <= 4, "AC-STANCE3-4 ②: a soldier wandered " + Math.round(horiz(at, q.position()))
                                + " blocks while X was in another dimension");
                    }
                    if (d < 220) return false;
                    Vec3 back = ctx.absoluteVec(new Vec3(20.5, 1, 60.5));
                    CritFixGameTests.command(ctx, String.format(Locale.ROOT, "execute in %s run tp gt_st3_4_x %.2f %.2f %.2f", world, back.x, back.y, back.z));
                    stage[0] = 3;
                    mark[0] = t;
                }
                case 3 -> {
                    if (X == null || X.level() != ctx.getLevel()) {
                        ctx.assertTrue(t - mark[0] <= 40, "fixture: X back in the test world");
                        return false;
                    }
                    boolean near = true;
                    for (ServerPlayer q : units(server)) near &= horiz(q.position(), X.position()) <= 8;
                    if (!near) {
                        ctx.assertTrue(t - mark[0] <= 600, "AC-STANCE3-4 ③: soldiers did not resume following X within 600 ticks");
                        return false;
                    }
                    SoldierGameTests.log("AC-STANCE3-4 pass: followed X, held in place while X was in the nether, resumed %d ticks after it came back", t - mark[0]);
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    /**
     * AC-STANCE3-5 坚守原地（作者 11-07）：敌人站在近战触及外一点 → 不走过去（脚不离站点）；兵被推开 3 格 → 自己走回站点；坚守原地时不用珍珠 / 烟花 / 方块
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_stance3_5", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void ac_stance3_5_stand(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        long[] mark = {0};
        int[] stage = {0};
        Map<String, Vec3> spot = new HashMap<>();
        String[] who = {null};
        ctx.assertTrue(Mouse.standBlocks(new ItemStack(Items.ENDER_PEARL)) && Mouse.standBlocks(new ItemStack(Items.FIREWORK_ROCKET))
                && Mouse.standBlocks(new ItemStack(Items.COBBLESTONE)) && !Mouse.standBlocks(new ItemStack(Items.GOLDEN_APPLE))
                && !Mouse.standBlocks(new ItemStack(Items.BOW)), "AC-STANCE3-5: stand-blocked items");
        army(ctx, 31005, "gt_st3_5_lead", 2, (p, t) -> {
            ServerPlayer E = fake(ctx, "gt_st3_5_e", new Vec3(40.5, 1, 60.5), true);
            if (E == null || E.tickCount < 2) return false;
            E.setInvulnerable(true);
            switch (stage[0]) {
                case 0 -> {
                    if (mark[0] == 0) {
                        ctx.assertTrue(say(p, "playerecho army stance active").result() >= 0, "stance active");
                        var r = say(p, "playerecho army order area 0 @all");
                        ctx.assertTrue(r.result() == 1 && sq(Squad.POOL_SOLDIER).state.order().type().equals("stand"), "AC-STANCE3-5: order area 0 " + r.text());
                        mark[0] = Math.max(1, t);
                    }
                    if (t - mark[0] < HEARD) return false;
                    // 站点 = 下令那一刻脚下（存进驻扎点）；听到延迟里还在跟随的兵先走回去站好
                    boolean on = true;
                    for (ServerPlayer q : units(server)) {
                        Vec3 s = LeaderOrderGameTests.holdPt(q);
                        ctx.assertTrue(s != null, "AC-STANCE3-5: no stand spot sampled for " + q.getName().getString());
                        spot.put(q.getName().getString(), s);
                        on &= horiz(s, q.position()) <= HoldSpot.HOLD_FOLLOW_RADIUS;
                    }
                    if (!on) {
                        ctx.assertTrue(t - mark[0] < HEARD + 200, "AC-STANCE3-5: soldiers never settled on their stand spots");
                        return false;
                    }
                    ServerPlayer s0 = units(server).get(0);
                    who[0] = s0.getName().getString();
                    // 近战触及（3 格）外一点
                    Vec3 at = s0.position().add(0, 0, 4.6);
                    E.teleportTo(at.x, at.y, at.z);
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    for (ServerPlayer q : units(server)) {
                        Vec3 s = spot.get(q.getName().getString());
                        ctx.assertTrue(s != null && horiz(s, q.position()) <= HoldSpot.HOLD_FOLLOW_RADIUS,
                                "AC-STANCE3-5 ①: a standing soldier left its spot by " + (s == null ? "?" : String.format(Locale.ROOT, "%.2f", horiz(s, q.position()))));
                        ctx.assertTrue(!q.isFallFlying(), "AC-STANCE3-5 ①: a standing soldier took off");
                    }
                    if (t - mark[0] < 200) return false;
                    Vec3 far = ctx.absoluteVec(new Vec3(40.5, 1, 70.5));
                    E.teleportTo(far.x, far.y, far.z);
                    ServerPlayer s0 = server.getPlayerList().getPlayerByName(who[0]);
                    Vec3 push = spot.get(who[0]).add(3, 0, 0);
                    s0.teleportTo(push.x, push.y, push.z);
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    ServerPlayer s0 = server.getPlayerList().getPlayerByName(who[0]);
                    if (horiz(spot.get(who[0]), s0.position()) > HoldSpot.HOLD_FOLLOW_RADIUS) {
                        ctx.assertTrue(t - mark[0] <= 200, "AC-STANCE3-5 ②: the pushed soldier did not walk back to its spot within 200 ticks");
                        return false;
                    }
                    ctx.assertTrue(sq(Squad.POOL_SOLDIER).state.order().type().equals("stand"), "AC-STANCE3-5: still standing");
                    SoldierGameTests.log("AC-STANCE3-5 pass: enemy 4.6 blocks out not approached for 200 ticks, pushed soldier back on its spot %d ticks later", t - mark[0]);
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    /**
     * AC-LAYER-STAND-1（作者 11-08「坚守原地：不起飞、不挖」）：指挥官（锤兵，风弹 / 鞘翅）与 _________（鞘翅 + 烟花）坚守原地，各自挪到站格格心后四周围一圈 2 格高石头（头顶空着；跳照常，作者 stance_v3 §3），
     * 快捷栏有效率 V 下界合金镐、卡住兜底延迟钉 60，主动姿态、敌人在圈外 ~8 格：300 tick 内一块石头不少、从不滑翔、不高过站点 1.5 格、不离开站点那一格
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_layer_stand_boxed", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void ac_layer_stand_boxed(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        long[] mark = {0};
        int[] stage = {0};
        Map<String, net.minecraft.core.BlockPos> cell = new HashMap<>();
        Map<net.minecraft.core.BlockPos, net.minecraft.world.level.block.state.BlockState> ring = new HashMap<>();
        army(ctx, 31010, "gt_lay_stand_ld", new TroopFixture[]{TroopFixture.COMMANDER}, (p, t) -> {
            switch (stage[0]) {
                case 0 -> {
                    if (mark[0] == 0) {
                        ctx.assertTrue(GtFixtures.spawn(ctx.getLevel(), ctx.absoluteVec(new Vec3(44.5, 1, 24.5)), 0,
                                GtFixtures.UNDERSCORE, p.getUUID(), false, -1), "fixture: spawn _________");
                        mark[0] = Math.max(1, t);
                    }
                    if (units(server).size() < 2) {
                        ctx.assertTrue(t - mark[0] < 400, "fixture: _________ did not join");
                        return false;
                    }
                    ctx.assertTrue(say(p, "playerecho army stance active").result() >= 0, "stance active");
                    var r = say(p, "playerecho army order area 0 @all");
                    ctx.assertTrue(r.result() == 1, "order area 0 " + r.text());
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    if (t - mark[0] < HEARD) return false;
                    boolean on = true;
                    for (ServerPlayer q : units(server)) {
                        Vec3 s = LeaderOrderGameTests.holdPt(q);
                        ctx.assertTrue(s != null, "fixture: no stand spot for " + q.getName().getString());
                        // 允许在锚点一格内停稳，脚下可能是邻格。围住命令指定的格子。
                        cell.put(q.getName().getString(), net.minecraft.core.BlockPos.containing(s.x, q.getY(), s.z));
                        on &= horiz(s, q.position()) <= HoldSpot.HOLD_FOLLOW_RADIUS && q.onGround() && q.getDeltaMovement().horizontalDistanceSqr() < 1e-4;
                    }
                    if (!on) {
                        ctx.assertTrue(t - mark[0] < HEARD + 300, "fixture: soldiers never settled on their stand spots");
                        return false;
                    }
                    for (ServerPlayer q : units(server)) {
                        var feet = cell.get(q.getName().getString());
                        // 身体（宽 0.6）跨进邻格时石圈会砌进身体里，原版碰撞放它从石头里往上跳出、落在圈顶上（12-07 盐 11 / 33 的「rose 1.75」）：先挪到格心再砌
                        Vec3 mid = new Vec3(feet.getX() + 0.5, q.getY(), feet.getZ() + 0.5);
                        ctx.assertTrue(horiz(LeaderOrderGameTests.holdPt(q), mid) <= HoldSpot.HOLD_FOLLOW_RADIUS, "fixture: stand spot too far from its cell centre for " + q.getName().getString());
                        q.teleportTo(ctx.getLevel(), mid.x, mid.y, mid.z, java.util.Set.of(), q.getYRot(), q.getXRot(), false);
                        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int dy = 0; dy <= 1; dy++) {
                            if (dx == 0 && dz == 0) continue;
                            var at = feet.offset(dx, dy, dz);
                            ctx.getLevel().setBlock(at, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 3);
                            ring.put(at, ctx.getLevel().getBlockState(at));
                        }
                        DigGameTests.pickaxeInHotbar(ctx, q);
                        NullArmy.unitOf(q).nav().stuckDigTicks(60);
                    }
                    stage[0] = 2;
                }
                case 2 -> {
                    ServerPlayer E = fake(ctx, "gt_lay_stand_e", new Vec3(40.5, 1, 32.5), true);
                    if (E == null || E.tickCount < 2) return false;
                    E.setInvulnerable(true);
                    stage[0] = 3;
                    mark[0] = t;
                }
                case 3 -> {
                    int mined = DigGameTests.gone(ctx, ring);
                    ctx.assertTrue(mined == 0, "AC-LAYER-STAND-1: a standing soldier mined " + mined + " block(s) of its box");
                    for (ServerPlayer q : units(server)) {
                        var c = cell.get(q.getName().getString());
                        ctx.assertTrue(!q.isFallFlying(), "AC-LAYER-STAND-1: " + q.getName().getString() + " took off (gliding)");
                        ctx.assertTrue(q.getY() <= c.getY() + 1.5, String.format(Locale.ROOT, "AC-LAYER-STAND-1: %s rose %.2f above its spot", q.getName().getString(), q.getY() - c.getY()));
                        ctx.assertTrue(q.blockPosition().getX() == c.getX() && q.blockPosition().getZ() == c.getZ(), "AC-LAYER-STAND-1: " + q.getName().getString() + " left its stand cell");
                    }
                    if (t - mark[0] < 300) return false;
                    ctx.assertTrue(sq(LeaderArmy.nul().squadOf(GtFixtures.UNDERSCORE.nick())).state.order().type().equals("stand"), "still standing");
                    SoldierGameTests.log("AC-LAYER-STAND-1 pass: boxed standing commander and _________ mined nothing and never took off for 300 ticks");
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    private static double yawOffLeader(ServerPlayer q, ServerPlayer leader) {
        Vec3 to = leader.getEyePosition().subtract(q.getEyePosition());
        return Math.abs(net.minecraft.util.Mth.wrapDegrees(q.getYRot() - Math.toDegrees(Math.atan2(-to.x, to.z))));
    }

    /**
     * AC-STANCE3-4c 坚守原地 / 驻扎 + 仪态朝首领（作者 11-08「照朝向，只修腿」，docs/research/hold_gaze_1108.md）：首领在站点西 8 格，兵被推向首领 3 格 →
     * 200 tick 内走回站点，途中离站点 ≤ 3.5、离首领 ≥ 4.5，到站后仍朝首领；再驻扎到站点东 12 格（背对目的地）→ 300 tick 内到，途中离驻扎点不回涨 1.5 格以上
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_stance3_4c", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_stance3_4c_gaze_legs(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        LeaderArmy army = LeaderArmy.nul();
        io.github.noncontextual.playerecho.brain.core.Ceremony[] old = army.ceremoniesCopy();
        long[] mark = {0};
        int[] stage = {0}, stable = {0};
        Vec3[] spot = {null}, hold = {null};
        double[] best = {Double.MAX_VALUE};
        army(ctx, 31014, "gt_st3_4c_lead", 1, (p, t) -> {
            try {
                ServerPlayer q = units(server).isEmpty() ? null : units(server).get(0);
                if (q == null) return false;
                switch (stage[0]) {
                    case 0 -> {
                        if (mark[0] == 0) {
                            var r = say(p, "playerecho army order area 0 @all");
                            ctx.assertTrue(r.result() == 1, "AC-STANCE3-4c: order area 0 " + r.text());
                            mark[0] = Math.max(1, t);
                        }
                        if (t - mark[0] < HEARD) return false;
                        Vec3 s = LeaderOrderGameTests.holdPt(q);
                        ctx.assertTrue(s != null, "AC-STANCE3-4c: no stand spot");
                        if (horiz(s, q.position()) > HoldSpot.HOLD_FOLLOW_RADIUS) {
                            ctx.assertTrue(t - mark[0] < HEARD + 200, "AC-STANCE3-4c: soldier never settled on its stand spot");
                            return false;
                        }
                        spot[0] = s;
                        Vec3 lead = s.add(-8, 0, 0);
                        p.teleportTo(lead.x, lead.y, lead.z);
                        CeremonyOwnerRulingsGameTests.ceremony(ctx, p, "look", "all", "facing", "leader");
                        stage[0] = 1;
                        mark[0] = t;
                    }
                    case 1 -> {
                        stable[0] = yawOffLeader(q, p) < 8 ? stable[0] + 1 : 0;
                        if (stable[0] < 5) {
                            ctx.assertTrue(t - mark[0] < 120, "AC-STANCE3-4c: facing leader not reached, yaw off " + yawOffLeader(q, p));
                            return false;
                        }
                        // 推向首领那一侧：回站方向与视线夹角 180°
                        Vec3 push = spot[0].add(-3, 0, 0);
                        q.teleportTo(push.x, push.y, push.z);
                        stage[0] = 2;
                        mark[0] = t;
                    }
                    case 2 -> {
                        if (t - mark[0] < 2) return false;
                        double ds = horiz(spot[0], q.position()), dl = horiz(p.position(), q.position());
                        ctx.assertTrue(ds <= 3.5, String.format(Locale.ROOT, "AC-STANCE3-4c ①: walked away from the stand spot (%.2f)", ds));
                        ctx.assertTrue(dl >= 4.5, String.format(Locale.ROOT, "AC-STANCE3-4c ①: walked toward the leader (%.2f)", dl));
                        if (ds > HoldSpot.HOLD_FOLLOW_RADIUS) {
                            ctx.assertTrue(t - mark[0] <= 200, "AC-STANCE3-4c ①: not back on the stand spot within 200 ticks (" + ds + ")");
                            return false;
                        }
                        ctx.assertTrue(yawOffLeader(q, p) < 8, "AC-STANCE3-4c ①: facing leader lost on arrival, yaw off " + yawOffLeader(q, p));
                        SoldierGameTests.log("AC-STANCE3-4c ① pass: back on the stand spot %d ticks after the push, facing kept", t - mark[0]);
                        hold[0] = spot[0].add(12, 0, 0);
                        var r = say(p, String.format(Locale.ROOT, "playerecho army order area %.3f %.3f %.3f", hold[0].x, hold[0].y, hold[0].z));
                        ctx.assertTrue(r.result() == 1, "AC-STANCE3-4c ②: order area " + r.text());
                        stage[0] = 3;
                        mark[0] = t;
                    }
                    case 3 -> {
                        Vec3 h = LeaderOrderGameTests.holdPt(q);
                        ctx.assertTrue(t - mark[0] <= HEARD + 300, "AC-STANCE3-4c ②: not on the hold point within 300 ticks");
                        // 听到之前驻扎点还是站点
                        if (h == null || horiz(h, hold[0]) > 3) return false;
                        double d = horiz(h, q.position());
                        best[0] = Math.min(best[0], d);
                        ctx.assertTrue(d <= best[0] + 1.5, String.format(Locale.ROOT, "AC-STANCE3-4c ②: distance to the hold point rose from %.2f to %.2f", best[0], d));
                        if (d > HoldSpot.HOLD_IDLE_RADIUS) return false;
                        ctx.assertTrue(yawOffLeader(q, p) < 8, "AC-STANCE3-4c ②: facing leader lost on arrival, yaw off " + yawOffLeader(q, p));
                        SoldierGameTests.log("AC-STANCE3-4c ② pass: hold point 12 blocks behind the gaze reached %d ticks after the order", t - mark[0]);
                        army.ceremonies(old);
                        WorldState.save();
                        return true;
                    }
                    default -> {
                    }
                }
                return false;
            } catch (RuntimeException | Error failure) {
                army.ceremonies(old);
                WorldState.save();
                throw failure;
            }
        });
    }
}
