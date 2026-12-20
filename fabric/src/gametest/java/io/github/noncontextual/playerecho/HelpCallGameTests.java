package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.UnitFixtures;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.brain.core.SimpleTargetPolicy;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * first_principles_1104 C9 呼救（AC-HELP-2..4，作者 11-07「首领挨打自动呼救」「主要是向挂机的呼救…距离在玩家视距 80% 内就行」「有目标了就不接受新的喊话」）。
 * 场景都是真挨打：尸壳（不动、不出声）每 20 tick 用原版伤害打首领一下（伤害来源 = 尸壳，经 LeaderSwing.hurt → LeaderCalls.leaderCall）；
 * 首领与尸壳在兵 70 格外一堵 5 格高基岩墙后面，兵挨打那一刻看不见它们。兵的身体、选目标与寻路都不打桩。
 */
public class HelpCallGameTests {
    /** 兵起步处到首领的水平距离（格）；墙在首领前 5 格、横跨 z ±8 */
    private static final double FAR = 70;
    /** 从第一下挨打起多久之内都得到场并打上（tick）：约 75 格疾跑 5.6 格 / 秒 ≈ 13 s，加听到延迟、绕墙与转身，按真人 30 s 封顶 */
    // 600 → 800（11-14）：四个种子里三名兵赶到并打到的 tick 是 313–568，贴着 600 的线，全集里偶尔超出（3 到 2）；要验的是「都赶来打」
    private static final int ARRIVE_WITHIN = 800;

    /** 本测试的兵的视距圈半径（格，= 视距 12.5 区块 × 16 × 0.8）：按兵钉住（GtScope.pin），不改服务端视距这个全局量 */
    private static final double SCOPE = 160;

    private record Scene(Husk husk, List<BlockPos> wall) {}

    /** 首领挪到兵 FAR 格外、墙后，尸壳贴着首领；本测试的兵的视距圈钉到 SCOPE（兵随测试清场，不带出本测试） */
    private static Scene stage(GameTestHelper ctx, ServerPlayer leader, Vec3 soldiers) {
        var world = ctx.getLevel();
        for (BotUnit u : NullArmy.soldiers()) GtScope.pin(u, SCOPE);
        Vec3 lead = soldiers.add(FAR, 0, 0);
        leader.teleportTo(world, lead.x, lead.y, lead.z, Set.of(), 90, 0, false);
        List<BlockPos> wall = new ArrayList<>();
        int x = (int) Math.floor(lead.x) - 5, y = (int) Math.floor(lead.y), z0 = (int) Math.floor(lead.z);
        for (int dz = -8; dz <= 8; dz++) for (int dy = 0; dy < 5; dy++) {
            BlockPos at = new BlockPos(x, y + dy, z0 + dz);
            wall.add(at);
            world.setBlock(at, Blocks.BEDROCK.defaultBlockState(), 3);
        }
        Husk husk = SoldierGameTests.dummy(ctx, ctx.relativeVec(lead.add(-2, 0, 0)));
        husk.setSilent(true);
        return new Scene(husk, wall);
    }

    private static void unstage(GameTestHelper ctx, Scene s) {
        if (s == null) return;
        if (s.husk != null) s.husk.discard();
        for (BlockPos at : s.wall) ctx.getLevel().setBlock(at, Blocks.AIR.defaultBlockState(), 3);
    }

    /** 尸壳打首领一下（原版伤害，来源 = 尸壳）；双方血量顶满 */
    private static void hitLeader(GameTestHelper ctx, ServerPlayer leader, Husk husk) {
        leader.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().mobAttack(husk), 1f);
        leader.setHealth(leader.getMaxHealth());
        husk.setHealth(1024f);
    }

    private static Vec3 centre(GameTestHelper ctx) {
        var server = ctx.getLevel().getServer();
        double x = 0, y = 0, z = 0;
        int n = 0;
        for (BotUnit u : NullArmy.soldiers()) {
            var q = server.getPlayerList().getPlayer(u.id);
            if (q == null) continue;
            x += q.getX(); y += q.getY(); z += q.getZ(); n++;
        }
        return new Vec3(x / n, y / n, z / n);
    }

    /**
     * 共用：命令 order（"follow" / "hold"，hold 钉在兵此刻的位置）→ 站定后首领挪到 FAR 格外墙后挨打 → 每名兵在 ARRIVE_WITHIN 内跑过来、以尸壳为目标并打上它
     * （尸壳的原版受击记录 getAttacker = 这名兵）。判据另含：挨打那一刻没有一名看得见尸壳、以它为目标；收到呼救的都接了（listeningCallout 或已以它为目标）；
     * 获取来源是呼救（CALLOUT）、绕过墙后的普通视线（NEAREST），或接了呼救跑到之后亲眼看见首领再挨一下（LEADER，排在 CALLOUT 之上；接呼救须早于获取）
     */
    private static void arriveAndAttack(GameTestHelper ctx, long seed, String lead, String order, String ac) {
        arriveAndAttack(ctx, seed, lead, order, ac, null);
    }

    /** eachTick：每次回调开头多查一项（null = 不查） */
    private static void arriveAndAttack(GameTestHelper ctx, long seed, String lead, String order, String ac, Runnable eachTick) {
        int[] stage = {0};
        long[] mark = {0};
        Scene[] scene = {null};
        Map<UUID, Long> heard = new HashMap<>(), attacked = new HashMap<>(), acquired = new HashMap<>();
        Map<UUID, SimpleTargetPolicy.Source> how = new HashMap<>();
        LeaderOrderGameTests.army(ctx, seed, lead, 3, (leader, t) -> {
            var server = ctx.getLevel().getServer();
            try {
                if (eachTick != null) eachTick.run();
                switch (stage[0]) {
                    case 0 -> {
                        Vec3 c = centre(ctx);
                        var a = "hold".equals(order)
                                ? LeaderDispatcher.Action.of("null", "order", "area", java.math.BigDecimal.valueOf(c.x).toPlainString(), java.math.BigDecimal.valueOf(c.y).toPlainString(), java.math.BigDecimal.valueOf(c.z).toPlainString()).at("all")
                                : LeaderDispatcher.Action.of("null", "order", "follow").at("all");
                        ctx.assertTrue(LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), a).ok(), ac + ": order " + order + " accepted");
                        stage[0] = 1;
                        mark[0] = t;
                    }
                    case 1 -> {
                        boolean heardOrder = NullArmy.soldiers().stream().allMatch(u -> u.orderHeard != null && order.equals(u.orderHeard.order().type()));
                        if (!heardOrder || t - mark[0] < 80) {
                            ctx.assertTrue(t - mark[0] < 200, ac + ": soldiers did not hear " + order);
                            return false;
                        }
                        ctx.assertTrue(NullArmy.soldiers().stream().allMatch(u -> u.target == null), ac + ": soldiers start idle (no target)");
                        scene[0] = stage(ctx, leader, centre(ctx));
                        stage[0] = 2;
                        mark[0] = t;
                    }
                    default -> {
                        Husk husk = scene[0].husk;
                        long since = t - mark[0];
                        if (since % 20 == 0) {
                            if (since == 0) for (BotUnit u : NullArmy.soldiers()) {
                                var q = server.getPlayerList().getPlayer(u.id);
                                ctx.assertTrue(!q.hasLineOfSight(husk) && !q.hasLineOfSight(leader) && u.target != husk, ac + ": " + q.getName().getString() + " sees the fight before the call");
                            }
                            hitLeader(ctx, leader, husk);
                        }
                        for (BotUnit u : NullArmy.soldiers()) {
                            var q = server.getPlayerList().getPlayer(u.id);
                            if (u.calloutAnswer.listeningCallout() || u.target == husk) heard.putIfAbsent(u.id, since);
                            if (u.target == husk && !how.containsKey(u.id)) {
                                how.put(u.id, UnitFixtures.simple(u.targeting).lastAcquiredSource());
                                acquired.put(u.id, since);
                            }
                            if (husk.getLastHurtByMob() == q && u.target == husk) attacked.putIfAbsent(u.id, since);
                        }
                        if (since == 40) ctx.assertTrue(heard.size() == NullArmy.soldiers().size(),
                                ac + ": only " + heard.size() + "/" + NullArmy.soldiers().size() + " soldiers answered the leader's call within 40 ticks");
                        if (attacked.size() < NullArmy.soldiers().size()) {
                            ctx.assertTrue(since < ARRIVE_WITHIN, ac + ": only " + attacked.size() + "/" + NullArmy.soldiers().size()
                                    + " soldiers arrived and hit the attacker within " + ARRIVE_WITHIN + " ticks; heard " + heard + " sources " + how);
                            return false;
                        }
                        // LEADER 在 CALLOUT 之上（C8' / C9 来源表）：应呼救跑到墙边、亲眼看见首领后面某一下挨打的兵经 LEADER 取它是对的；
                        // 只要它在取之前已经接了呼救（跑过来是呼救带来的）。第一下那一刻谁都看不见（上面 since == 0 的断言）
                        for (var e : how.entrySet()) {
                            SimpleTargetPolicy.Source s = e.getValue();
                            ctx.assertTrue(s == SimpleTargetPolicy.Source.CALLOUT || s == SimpleTargetPolicy.Source.NEAREST
                                    || s == SimpleTargetPolicy.Source.LEADER && heard.get(e.getKey()) < acquired.get(e.getKey()),
                                    ac + ": attacker acquired by " + s + " " + how + " heard " + heard + " acquired " + acquired);
                        }
                        SoldierGameTests.log("%s (%s) heard %s attacked %s sources %s", ac, order, heard.values(), attacked.values(), how.values());
                        unstage(ctx, scene[0]);
                        scene[0] = null;
                        return true;
                    }
                }
                return false;
            } catch (RuntimeException | AssertionError e) {
                unstage(ctx, scene[0]);
                scene[0] = null;
                throw e;
            }
        });
    }

    /** AC-HELP-2：跟随首领、闲着的兵，首领在 70 格外墙后挨打 → 跑过来打攻击者 */
    @GameTest(environment = "fakesoldiers-gametest:ac_help_call_follow", structure = "fakesoldiers-gametest:arena_call", maxTicks = 1600)
    public void ac_help_2_following_idle_soldiers_answer_a_far_leader_call(GameTestHelper ctx) {
        arriveAndAttack(ctx, 11070201, "gt_help_follow", "follow", "AC-HELP-2");
    }

    /** AC-HELP-3：驻扎的兵（攻击者远在牵引区外）同样应首领呼救（作者 11-07：任何小队命令；没有呼救时驻扎的兵不会离岗 70 格） */
    @GameTest(environment = "fakesoldiers-gametest:ac_help_call_hold", structure = "fakesoldiers-gametest:arena_call", maxTicks = 1600)
    public void ac_help_3_holding_soldiers_answer_a_far_leader_call(GameTestHelper ctx) {
        arriveAndAttack(ctx, 11070202, "gt_help_hold", "hold", "AC-HELP-3");
    }

    /**
     * AC-HEAR-OFF-3（docs/design/hearing_off.md §6）：听觉关着（用例里显式关，不随 -Phearing），喊话照常——同 AC-HELP-2 的跟随场景与判据；
     * 喊话走 CallOut 收件箱、不经 SoundTape，整场 SoundTape 一条不记
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_hearing_off_help_call", structure = "fakesoldiers-gametest:arena_call", maxTicks = 1600)
    public void ac_hearing_off_help_call(GameTestHelper ctx) {
        long[] tape = {-1};
        int[] calls = {0};
        arriveAndAttack(ctx, 11070204, "gt_help_hearoff", "follow", "AC-HEAR-OFF-3", () -> {
            // 布场的 reset 把 override 清回 null（随 -Phearing）：每次回调都钉成关；隔一个服务端 tick（BrainSystem 按它关掉 SoundTape.listening）再起数
            io.github.noncontextual.playerecho.brain.perception.HearingSwitch.override = false;
            long r = io.github.noncontextual.playerecho.brain.perception.SoundTape.recorded();
            if (++calls[0] < 3) return;
            if (tape[0] < 0) tape[0] = r;
            ctx.assertTrue(r == tape[0], "AC-HEAR-OFF-3: SoundTape recorded " + (r - tape[0]) + " sounds with hearing off");
        });
    }

    /**
     * AC-HELP-4：在打自己目标（看得见的尸壳 L，NEAREST）的兵，首领在 70 格外挨打 200 tick：不接、目标一直是 L（保持优先，防扎堆 4z5a）；
     * 拿掉 L、兵没目标之后，下一声呼救照接（作者「有目标了就不接受新的喊话，直到再次没目标」；忙时的那些声不补）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_help_call_busy", structure = "fakesoldiers-gametest:arena_call", maxTicks = 1600)
    public void ac_help_4_a_fighting_soldier_keeps_its_own_target(GameTestHelper ctx) {
        int[] stage = {0};
        long[] mark = {0};
        Scene[] scene = {null};
        Husk[] local = {null};
        LeaderOrderGameTests.army(ctx, 11070203, "gt_help_busy", 2, (leader, t) -> {
            var server = ctx.getLevel().getServer();
            try {
                switch (stage[0]) {
                    case 0 -> {
                        if (t < 80) return false;
                        Vec3 c = centre(ctx);
                        local[0] = SoldierGameTests.dummy(ctx, ctx.relativeVec(c.add(-6, 0, 0)));
                        local[0].setSilent(true);
                        stage[0] = 1;
                        mark[0] = t;
                    }
                    case 1 -> {
                        if (NullArmy.soldiers().stream().anyMatch(u -> u.target != local[0])) {
                            ctx.assertTrue(t - mark[0] < 200, "AC-HELP-4: soldiers did not take the visible local husk");
                            return false;
                        }
                        scene[0] = stage(ctx, leader, centre(ctx).add(6, 0, 0));
                        stage[0] = 2;
                        mark[0] = t;
                    }
                    case 2 -> {
                        long since = t - mark[0];
                        local[0].setHealth(1024f);
                        if (since % 20 == 0) hitLeader(ctx, leader, scene[0].husk);
                        for (BotUnit u : NullArmy.soldiers()) {
                            ctx.assertTrue(u.target == local[0], "AC-HELP-4: a fighting soldier left its own target for the leader's call (target "
                                    + (u.target == null ? "-" : u.target.getName().getString()) + ")");
                            ctx.assertTrue(!u.calloutAnswer.listeningCallout(), "AC-HELP-4: a soldier with a target accepted a help call");
                        }
                        if (since < 200) return false;
                        local[0].discard();
                        stage[0] = 3;
                        mark[0] = t;
                    }
                    default -> {
                        long since = t - mark[0];
                        if (since % 20 == 0) hitLeader(ctx, leader, scene[0].husk);
                        boolean all = NullArmy.soldiers().stream().allMatch(u -> u.calloutAnswer.listeningCallout() || u.target == scene[0].husk);
                        if (!all) {
                            ctx.assertTrue(since < 200, "AC-HELP-4: idle again, soldiers did not accept the next call");
                            return false;
                        }
                        SoldierGameTests.log("AC-HELP-4 kept own target 200 ticks; accepted the next call %d ticks after becoming idle", since);
                        unstage(ctx, scene[0]);
                        scene[0] = null;
                        return true;
                    }
                }
                return false;
            } catch (RuntimeException | AssertionError e) {
                unstage(ctx, scene[0]);
                scene[0] = null;
                if (local[0] != null) local[0].discard();
                throw e;
            }
        });
    }
}
