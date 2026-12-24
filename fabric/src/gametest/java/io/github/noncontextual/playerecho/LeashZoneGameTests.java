package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.LeaderDraws;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.brain.core.CommandMode;
import io.github.noncontextual.playerecho.brain.core.CommandParams;
import io.github.noncontextual.playerecho.brain.core.LeashZoneBand;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.ReturnCommitment;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.Locale;

/**
 * 牵引区（v3_contracts §7 作者裁定续，AC-LEASH-1 / 2 / 3）：驻扎 / 巡逻 / 自由活动各一组，同一套断言。全军、选目标、需要层、指令技能、原生输入整条路径；
 * 只有靶子（无 AI 的尸壳）由测试摆位，兵不被钉、不被代操作。
 * ①靶子在接敌线内 → 打（不是只自卫）；②靶子往外跑（每 tick 0.12 格），出牵引半径前一直是它、出了之后放掉 → 开归队、原因出界、置只自卫承诺；
 * ③归队途中在兵前方 1.6 格放一只 12 血的尸壳 → 被打掉血，承诺期间需要从不为打；归队的去处是区心（巡逻 = 路线上最近的点，不是路点）；
 * ④回到区心跟随半径内承诺解除；巡逻随后接着巡（指令参数再出现 PATROL）
 */
public class LeashZoneGameTests {
    enum Mode { HOLD, PATROL, FREE }

    @GameTest(environment = "fakesoldiers-gametest:ac_leash_hold", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3200)
    public void holdLeashEngagesDropsAndReturnsDefendOnly(GameTestHelper ctx) {
        run(ctx, Mode.HOLD, 31401);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_leash_patrol", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3200)
    public void patrolLeashEngagesDropsReturnsToTheRouteAndResumes(GameTestHelper ctx) {
        run(ctx, Mode.PATROL, 31402);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_leash_free", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3200)
    public void freeLeashEngagesDropsAndReturnsDefendOnly(GameTestHelper ctx) {
        run(ctx, Mode.FREE, 31403);
    }

    /** 靶子：无 AI、1024 血、不吃击退、无敌（位置只由测试摆） */
    private static Husk post(GameTestHelper ctx, net.minecraft.world.phys.Vec3 abs) {
        Husk h = SoldierGameTests.dummy(ctx, ctx.relativeVec(abs));
        h.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        h.setInvulnerable(true);
        h.setSilent(true);
        return h;
    }

    /** 归队路上的贴身尸壳：无 AI、12 血、不吃击退（同 FollowCombatScopeGameTests） */
    private static Husk mob(GameTestHelper ctx, net.minecraft.world.phys.Vec3 abs) {
        Husk m = ctx.spawn(EntityType.HUSK, ctx.relativeVec(abs));
        m.setNoAi(true);
        m.setHealth(12);
        m.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        return m;
    }

    private static void place(Husk h, net.minecraft.world.phys.Vec3 abs) {
        h.snapTo(abs.x, abs.y, abs.z, h.getYRot(), h.getXRot());
        h.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
    }

    private static net.minecraft.world.phys.Vec3 v(Vec3 c) {
        return new net.minecraft.world.phys.Vec3(c.x(), c.y(), c.z());
    }

    private static double horiz(ServerPlayer q, Vec3 c) {
        return Math.hypot(q.getX() - c.x(), q.getZ() - c.z());
    }

    private static void run(GameTestHelper ctx, Mode mode, long seed) {
        MinecraftServer server = ctx.getLevel().getServer();
        String key = mode.name().toLowerCase(Locale.ROOT);
        int[] stage = {0};
        long[] mark = {0}, retAt = {-1};
        double[] off = {0};
        boolean[] hit = {false};
        Vec3[] from = {null};
        net.minecraft.world.phys.Vec3[] released = {null};
        Husk[] target = {null}, defence = {null};
        LeaderOrderGameTests.army(ctx, seed, "gt_leash_" + key, 1, (lead, t) -> {
            var units = LeaderOrderGameTests.units(server);
            ServerPlayer q = units.isEmpty() ? null : units.get(0);
            BotUnit u = q == null ? null : NullArmy.unitOf(q);
            if (u == null || q.tickCount < 6) return false;
            try {
                LeashZoneBand band = u.targets.leash;
                ReturnCommitment ret = u.returns;
                BrainProbe probe = BrainProbe.of(u);
                ctx.assertTrue(t < 3100, "AC-LEASH " + key + " timeout stage " + stage[0] + " need " + N3NeedGameTests.need(q) + " ret " + ret
                        + " target " + u.target + " zone " + band.centre() + "/" + band.radius());
                // 承诺期间需要从不为打（贴身攻击者只还手，v3_contracts §7）
                if (retAt[0] >= 0 && ret.defending())
                    ctx.assertTrue(probe.need() != Need.FIGHT, "AC-LEASH " + key + ": need became FIGHT during the defend-only return (" + ret + ")");
                switch (stage[0]) {
                    case 0 -> {
                        if (HostFetch.of(q).busy()) return false;
                        q.getInventory().clearContent();
                        q.getInventory().setItem(0, new ItemStack(Items.NETHERITE_SWORD));
                        q.getInventory().setSelectedSlot(0);
                        q.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
                        var h = u.habits.profile();
                        // 自由活动的漫步半径压到 2：漫步不走出牵引区（漫步半径与牵引半径的关系待作者定，见 v3_contracts §7 牵引区差异清单），
                        // 且放掉目标时兵（离活动点 ≥ 牵引 − 3 ≥ 5）离漫步目的地一定超过跟随半径，执行命令成立（同驻扎、巡逻）
                        h.override("free.roamRadius", 2);
                        // 归队前停顿 10 tick：贴身尸壳在停顿中也该被还手
                        h.override("regroup.delay", 10);
                        String order = switch (mode) {
                            case HOLD -> "playerecho army order area ~ ~ ~";
                            case FREE -> "playerecho army order area ~ ~ ~ 20";
                            case PATROL -> {
                                net.minecraft.world.phys.Vec3 a = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(24.5, 1, 20.5)), b = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(56.5, 1, 20.5));
                                yield String.format(Locale.ROOT, "playerecho army order patrol line %.1f %.1f %.1f %.1f %.1f %.1f radius 8", a.x, a.y, a.z, b.x, b.y, b.z);
                            }
                        };
                        var said = LeaderOrderGameTests.say(lead, order);
                        ctx.assertTrue(said.result() > 0, "AC-LEASH " + key + ": order rejected: " + said.text());
                        mark[0] = t;
                        stage[0] = 1;
                    }
                    case 1 -> {
                        // 到位、区生效、兵在接敌线内且不在只自卫
                        if (t - mark[0] < LeaderDraws.HEAR_MAX + 5 || !band.active() || u.combatScope.combatDefendOnly()) return false;
                        Vec3 c = band.centre();
                        double want = mode == Mode.FREE ? 30 : mode == Mode.PATROL ? 16 : u.holdLeash;
                        ctx.assertTrue(Math.abs(band.radius() - want) < 1e-9, "AC-LEASH " + key + ": radius " + band.radius() + ", want " + want);
                        if (Math.sqrt(q.distanceToSqr(v(c))) > band.enter() - 1) return false;
                        off[0] = Math.min(band.enter() - 2, 6);
                        target[0] = post(ctx, v(c).add(0, 0, off[0]));
                        SoldierGameTests.log("AC-LEASH %s zone centre %s leash %.2f pickup %.2f soldier %s", key, ctx.relativeVec(v(c)), band.radius(), band.enter(),
                                ctx.relativeVec(q.position()));
                        mark[0] = t;
                        stage[0] = 2;
                    }
                    case 2 -> {
                        // ①接敌线内 → 打：靶子跟着区心摆（巡逻的区心随兵沿路线走）
                        Vec3 c = band.centre();
                        place(target[0], v(c).add(0, 0, off[0]));
                        if (u.target == target[0] && !u.combatScope.combatDefendOnly()) {
                            SoldierGameTests.log("AC-LEASH %s engaged inside the pickup line after %d ticks (facts %s)", key, t - mark[0], u.targets.facts());
                            from[0] = c;
                            mark[0] = t;
                            stage[0] = 3;
                            return false;
                        }
                        ctx.assertTrue(t - mark[0] <= 120, "AC-LEASH " + key + ": enemy inside the pickup line not engaged within 120 ticks; target=" + u.target);
                    }
                    case 3 -> {
                        // ②往外跑：出外线前一直是它，出了外线放掉
                        off[0] = Math.min(off[0] + 0.12, band.radius() + 4);
                        place(target[0], v(from[0]).add(0, 0, off[0]));
                        boolean engaged = u.target == target[0] && !u.combatScope.combatDefendOnly();
                        if (engaged) return false;
                        // 放掉时靶子或兵自己（追出了牵引区，规则同样放手）要到线附近：只看靶子会把「兵先出线」当成过早放掉（S1 复核：兵追到 24.0、靶子 21.6）
                        double self = Math.sqrt(q.distanceToSqr(v(band.centre())));
                        ctx.assertTrue(Math.max(off[0], self) > band.radius() - 1, String.format(Locale.ROOT, "AC-LEASH %s: dropped %.2f from the centre (soldier %.2f), inside the leash %.2f", key, off[0], self, band.radius()));
                        SoldierGameTests.log("AC-LEASH %s dropped at %.2f (leash %.2f), soldier %.2f from the centre", key, off[0], band.radius(),
                                Math.sqrt(q.distanceToSqr(v(band.centre()))));
                        mark[0] = t;
                        stage[0] = 4;
                    }
                    case 4 -> {
                        off[0] = Math.min(off[0] + 0.12, band.radius() + 4);
                        place(target[0], v(from[0]).add(0, 0, off[0]));
                        ctx.assertTrue(u.target != target[0] || u.combatScope.combatDefendOnly(), "AC-LEASH " + key + ": the enemy beyond the leash was taken again");
                        if (!ret.defending()) {
                            ctx.assertTrue(t - mark[0] <= 40, "AC-LEASH " + key + ": no defend-only return within 40 ticks of the drop; ret " + ret + " need " + N3NeedGameTests.need(q));
                            return false;
                        }
                        ctx.assertTrue(ret.reason() == ReturnCommitment.Reason.OUT_OF_SCOPE, "AC-LEASH " + key + ": the return must be out of scope, got " + ret);
                        retAt[0] = t;
                        // 归队走 / 跑钉成走（L-102，11-07 回归修复 C6）：回程的步态是每兵抽的（TRAVEL 情境多半跑跳），抽到跑跳时 0.28 格 / tick 几 tick 就把
                        // 1.6 格外的攻击者甩出触及、1 档瞄准还没转过来；S2 与 int3 同种子抽到的不同（S2 跑跳、int3 走）。跑着要不要回身还手是机制题，另报作者
                        u.habits.profile().override("gait.force", "WALK");
                        // ③贴身攻击者放在兵往区心走的方向上 1.6 格
                        net.minecraft.world.phys.Vec3 to = v(band.centre()).subtract(q.position()).multiply(1, 0, 1);
                        net.minecraft.world.phys.Vec3 dir = to.lengthSqr() < 1e-6 ? new net.minecraft.world.phys.Vec3(0, 0, -1) : to.normalize();
                        defence[0] = mob(ctx, q.position().add(dir.scale(1.6)));
                        // 「贴身攻击者」要真打兵一下（作者裁定：边走边还手只对打自己的；关了 AI 的怪不打人，不算攻击者，11-05 夜 AI 助手改夹具）
                        q.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().mobAttack(defence[0]), 1f);
                        // 打完清掉兵挨的击退（fix-designs R3-8，AI 助手代定（11-05 夜，作者授权））：真怪会跟上来贴着；无 AI 的尸壳被击退拉开后不会再贴，测的就不是贴身还手了
                        q.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                        q.needsSync = true;
                        SoldierGameTests.log("AC-LEASH %s return began %d ticks after the drop (%s), defence at %s", key, t - mark[0], ret, ctx.relativeVec(defence[0].position()));
                        stage[0] = 5;
                    }
                    case 5 -> {
                        off[0] = Math.min(off[0] + 0.12, band.radius() + 4);
                        place(target[0], v(from[0]).add(0, 0, off[0]));
                        if (defence[0] != null && (!defence[0].isAlive() || defence[0].getHealth() < 12)) hit[0] = true;
                        if (defence[0] != null && defence[0].isAlive() && t - retAt[0] > 100) defence[0].discard();
                        CommandParams k = probe.command();
                        // 归队的去处是区心（巡逻 = 路线上离兵最近的点），不是阵位 / 路点
                        // （换需要那一 tick 的参数是需要层就地改的 REGROUP、锚点仍是阵位，命令层下一 tick 才接手：跳过头 2 tick）
                        if (t - retAt[0] >= 2 && k != null && k.mode() == CommandMode.REGROUP && k.anchor() != null && band.centre() != null)
                            ctx.assertTrue(Math.hypot(k.anchor().x() - band.centre().x(), k.anchor().z() - band.centre().z()) <= 1.0,
                                    "AC-LEASH " + key + ": regroup heads to " + k.anchor() + " instead of the zone centre " + band.centre());
                        if (ret.defending()) {
                            ctx.assertTrue(t - retAt[0] <= 600, "AC-LEASH " + key + ": did not get back to the centre within 600 ticks, " + horiz(q, band.centre()) + " away");
                            return false;
                        }
                        // ④承诺在回到区心跟随半径内时解除
                        double d = horiz(q, band.centre());
                        ctx.assertTrue(d <= u.returnArrive() + 0.6, String.format(Locale.ROOT, "AC-LEASH %s: commitment released %.2f from the centre (arrive %.2f)", key, d, u.returnArrive()));
                        ctx.assertTrue(hit[0], "AC-LEASH " + key + ": the close attacker during the return was never hit back");
                        SoldierGameTests.log("AC-LEASH %s back at the centre (%.2f) %d ticks after the return began; defence hit", key, d, t - retAt[0]);
                        if (defence[0] != null && defence[0].isAlive()) defence[0].discard();
                        released[0] = q.position();
                        mark[0] = t;
                        stage[0] = 6;
                    }
                    case 6 -> {
                        place(target[0], v(from[0]).add(0, 0, off[0]));
                        ctx.assertTrue(u.target != target[0], "AC-LEASH " + key + ": the enemy beyond the leash was taken after the return");
                        if (mode != Mode.PATROL) {
                            target[0].discard();
                            return true;
                        }
                        // 巡逻：回到路线上以后接着巡
                        CommandParams k = probe.command();
                        if (k != null && k.mode() == CommandMode.PATROL) {
                            SoldierGameTests.log("AC-LEASH patrol resumed %d ticks after returning to the route at %s", t - mark[0], ctx.relativeVec(released[0]));
                            target[0].discard();
                            return true;
                        }
                        ctx.assertTrue(t - mark[0] <= 800, "AC-LEASH patrol did not resume the route within 800 ticks; command " + k);
                    }
                    default -> {
                    }
                }
                return false;
            } catch (RuntimeException | AssertionError e) {
                if (target[0] != null && !target[0].isRemoved()) target[0].discard();
                if (defence[0] != null && !defence[0].isRemoved()) defence[0].discard();
                throw e;
            }
        });
    }
}
