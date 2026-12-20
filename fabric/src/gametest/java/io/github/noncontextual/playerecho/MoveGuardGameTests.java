package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputGuard;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.mech.VoidZones;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/** 输入层的后果检查（end_campaign §2.0，AC-MOVE-GUARD-1） */
public class MoveGuardGameTests {
    /** 下层桥的脚高、桥 x 范围与 z、等价虚空的底部（相对坐标） */
    private static final int Y = 40, X0 = 4, X1 = 14, Z = 16, VOID_REL = 5;
    private static final String MASTER = "gt_m_guard1";
    static final int SOLDIERS = env("MG_SOLDIERS", 20), TRIALS = env("MG_TRIALS", 10);

    private static int env(String k, int d) {
        String v = System.getenv(k);
        return v == null ? d : Integer.parseInt(v);
    }
    /** 一回合最多几 tick（到不了上层算超时，照报） */
    static final int TRIAL_TICKS = 400;

    /**
     * 作者描述的地形（11-01「方块前面是虚空，左边是高一格」）：1 格宽的下层桥沿 +x 走到 x = 14 为止，正前方与两侧是虚空（脚下这排外侧一直空到底部）；
     * 桥头左边（−z）(14, 40, 15) 高一格，上层路从那里往 −z 接到首领的平台。首领站在上层平台上（钉住），阵位都在台上，路线必须在桥头侧向跳上台阶。
     * 20 名默认抽签的士兵依次各走 10 回合（回合 = 传回桥起点，走到上层站住为成功；掉下桥面 3 格以下为掉落，立刻拉回；超时照报）。
     * 线：掉落 0。环境变量 MOVE_GUARD_OFF=1 关掉后果检查跑同一夹具（改前对照，只照报不判）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_move_guard_1", structure = "fakesoldiers-gametest:void", maxTicks = 60000)
    public void ac_move_guard_1_step_edge(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 8501);
        boolean off = InputGuard.OFF_DEFAULT;
        InputGuard.OFF = off;
        SoldierGameTests.arena(ctx, 80);
        if (System.getenv("MG_DEBUG") != null) InputSession.debug = true;
        for (int x = X0; x <= X1; x++) ctx.setBlock(new BlockPos(x, Y - 1, Z), Blocks.STONE);
        ctx.setBlock(new BlockPos(X1, Y, Z - 1), Blocks.STONE);
        for (int z = Z - 3; z <= Z - 2; z++) ctx.setBlock(new BlockPos(X1, Y, z), Blocks.STONE);
        // 首领的平台够大（15 × 13），阵位落在哪个方向都在台上
        for (int x = X1 - 6; x <= X1 + 8; x++) for (int z = Z - 16; z <= Z - 4; z++) ctx.setBlock(new BlockPos(x, Y, z), Blocks.STONE);
        ServerLevel w = ctx.getLevel();
        StringBuilder map = new StringBuilder();
        for (int y = Y - 1; y <= Y; y++) for (int z = Z - 2; z <= Z + 1; z++) {
            map.append(" y").append(y).append("z").append(z).append(':');
            for (int x = X1 - 2; x <= X1 + 2; x++) map.append(w.getBlockState(ctx.absolutePos(new BlockPos(x, y, z))).isAir() ? '.' : '#');
        }
        SoldierGameTests.log("AC-MOVE-GUARD-1 fixture x%d..%d:%s; block(14,39,16) abs %s, vec abs %s", X1 - 2, X1 + 2, map,
                ctx.absolutePos(new BlockPos(X1, Y - 1, Z)), ctx.absoluteVec(new Vec3(X1, Y - 1, Z)));
        MinecraftServer server = w.getServer();
        AABB tb = ctx.getBounds().inflate(8, 0, 8);
        double bottom = ctx.absoluteVec(new Vec3(0, VOID_REL, 0)).y;
        VoidZones.Zone zone = VoidZones.add(w, tb.minX, tb.minZ, tb.maxX, tb.maxZ, bottom, 60000);
        Vec3 goal = new Vec3(X1 + 1.5, Y + 1, Z - 10 + 0.5), start = new Vec3(X0 + 0.5, Y, Z + 0.5);
        Vec3 m0 = ctx.absoluteVec(goal);
        GtBots.spawn(server, MASTER, m0, 0, 0, w.dimension().identifier());
        int[] soldier = {0}, trial = {-1}, falls = {0}, ok = {0}, timeouts = {0}, blocks = {0}, sims = {0};
        long[] spawnedAt = {-1}, trialAt = {-1}, nanos = {0};
        Vec3[] masterAt = {null};
        ServerPlayer[] bot = {null};
        boolean[] done = {false};
        List<String> fallLog = new ArrayList<>(), samples = new ArrayList<>();
        StringBuilder perSoldier = new StringBuilder();
        int[] soldierFalls = {0}, soldierOk = {0};
        java.util.ArrayDeque<String> hist = new java.util.ArrayDeque<>();
        ctx.failIfEver(() -> {
            if (done[0]) return;
            try {
                long now = ctx.getTick();
                ServerPlayer m = server.getPlayerList().getPlayerByName(MASTER);
                if (m == null) {
                    if (now > 200) throw SoldierGameTests.error(ctx, "AC-MOVE-GUARD-1: leader missing");
                    return;
                }
                m.setInvulnerable(true);
                if (masterAt[0] != null) {
                    m.snapTo(masterAt[0]);
                    m.setDeltaMovement(Vec3.ZERO);
                    m.fallDistance = 0;
                }
                if (bot[0] == null) {
                    if (spawnedAt[0] < 0) {
                        GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted(("ac_move_guard_1#" + soldier[0]).hashCode()))));
                        SoldierGameTests.spawn(ctx, start, -90f, TroopFixture.SOLDIER, m.getUUID());
                        spawnedAt[0] = now;
                        return;
                    }
                    if ((bot[0] = SoldierGameTests.unit(ctx)) == null) {
                        if (now - spawnedAt[0] > 200) throw SoldierGameTests.error(ctx, "AC-MOVE-GUARD-1: soldier %d did not join", soldier[0]);
                        return;
                    }
                    SoldierGameTests.dropSavedPearls(bot[0]);
                    var u = NullArmy.soldier(bot[0].getUUID());
                    masterAt[0] = m0;
                    var h = u.habits.profile();
                    SoldierGameTests.log("AC-MOVE-GUARD-1 soldier %d %s: tier.base %.1f tier.aim %.1f aim.speed %.3f gait %s", soldier[0], bot[0].getName().getString(),
                            h.num("tier.base", Double.NaN), h.num("tier.aim", Double.NaN), h.num("aim.speed", Double.NaN), h.str("gait.style", "-"));
                    trial[0] = -1;
                    trialAt[0] = -1;
                    soldierFalls[0] = soldierOk[0] = 0;
                }
                ServerPlayer p = bot[0];
                if (now - spawnedAt[0] < 40) return;
                if (trialAt[0] >= 0) {
                    Vec3 r = ctx.relativeVec(p.position());
                    BotInput bi = BotInput.of(p);
                    hist.addLast(String.format(Locale.ROOT, "+%d %.2f,%.2f,%.2f v%.2f,%.2f,%.2f g%s want f%d s%d j%s r%s by %s yaw%.0f applied f%d spr%s blocks%d gated%d plan %s guard %s",
                            now - trialAt[0], r.x, r.y, r.z, p.getDeltaMovement().x, p.getDeltaMovement().y, p.getDeltaMovement().z, p.onGround(), bi.forward, bi.strafe, bi.jump, bi.sprint,
                            bi.moveBy, p.getYRot(), bi.appliedForward, p.isSprinting(), bi.guard.blocks, bi.guard.gated, bi.guard.plan == null ? "-" : bi.guard.plan.why(), bi.guard.last));
                    if (hist.size() > 30) hist.pollFirst();
                    String end = null;
                    if (r.y < Y - 3) {
                        falls[0]++;
                        soldierFalls[0]++;
                        end = "fall";
                        fallLog.add(String.format(Locale.ROOT, "s%d t%d %s at %.2f,%.2f,%.2f +%d", soldier[0], trial[0], p.getName().getString(), r.x, r.y, r.z, now - trialAt[0]));
                        SoldierGameTests.log("AC-MOVE-GUARD-1 FALL trace s%d t%d: %s", soldier[0], trial[0], String.join(" | ", hist));
                    } else if (p.onGround() && r.y >= Y + 0.9 && r.z <= Z - 1.5) {
                        ok[0]++;
                        soldierOk[0]++;
                        end = "ok";
                    } else if (now - trialAt[0] > TRIAL_TICKS) {
                        timeouts[0]++;
                        end = String.format(Locale.ROOT, "timeout at %.2f,%.2f,%.2f nav %s order %s", r.x, r.y, r.z, NullArmy.unitOf(p).nav().stepDebug(),
                                BrainProbe.of(NullArmy.soldier(p.getUUID())).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class));
                    }
                    if (end == null) return;
                    if (!end.equals("ok")) SoldierGameTests.log("AC-MOVE-GUARD-1 soldier %d trial %d: %s (%d ticks)", soldier[0], trial[0], end, now - trialAt[0]);
                    trialAt[0] = -1;
                }
                trial[0]++;
                if (trial[0] >= TRIALS) {
                    BotInput in = BotInput.of(p);
                    blocks[0] += in.guard.blocks;
                    sims[0] += in.guard.sims;
                    nanos[0] += in.guard.nanos;
                    for (String l : in.guard.recent) if (samples.size() < 12) samples.add(p.getName().getString() + " " + l);
                    perSoldier.append(String.format(Locale.ROOT, " s%d ok%d fall%d block%d;", soldier[0], soldierOk[0], soldierFalls[0], in.guard.blocks));
                    Dismissal.dismissWhere(server, q -> q.level() == w);
                    bot[0] = null;
                    spawnedAt[0] = -1;
                    masterAt[0] = null;
                    if (++soldier[0] < SOLDIERS) return;
                    done[0] = true;
                    VoidZones.remove(zone);
                    InputGuard.OFF = InputGuard.OFF_DEFAULT;
                    SoldierGameTests.log("AC-MOVE-GUARD-1 %s: soldiers %d x trials %d: ok %d, falls %d, timeouts %d; guard blocks %d, sims %d, %.1f us/sim",
                            off ? "GUARD OFF (control)" : "guard on", SOLDIERS, TRIALS, ok[0], falls[0], timeouts[0], blocks[0], sims[0], sims[0] == 0 ? 0 : nanos[0] / 1e3 / sims[0]);
                    SoldierGameTests.log("AC-MOVE-GUARD-1 per soldier:%s", perSoldier);
                    SoldierGameTests.log("AC-MOVE-GUARD-1 falls: %s", fallLog);
                    for (String l : samples) SoldierGameTests.log("AC-MOVE-GUARD-1 block sample: %s", l);
                    if (server.getPlayerList().getPlayerByName(MASTER) != null) GtBots.kill(server, MASTER);
                    if (!off && falls[0] != 0) throw SoldierGameTests.error(ctx, "AC-MOVE-GUARD-1: %d falls: %s", falls[0], fallLog);
                    SoldierGameTests.finish(ctx);
                    return;
                }
                Vec3 s0 = ctx.absoluteVec(start);
                p.teleportTo(w, s0.x, s0.y, s0.z, java.util.Set.of(), -90f, 0f, false);
                p.setDeltaMovement(Vec3.ZERO);
                p.fallDistance = 0;
                p.setHealth(p.getMaxHealth());
                // 不带方块：路线只能侧向跳上台阶（带方块的兵会另搭一条桥绕开，而且搭出来的块留到下一回合）
                var inv = p.getInventory();
                for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).getItem() instanceof net.minecraft.world.item.BlockItem) inv.setItem(i, net.minecraft.world.item.ItemStack.EMPTY);
                hist.clear();
                trialAt[0] = now;
            } catch (RuntimeException | AssertionError e) {
                done[0] = true;
                VoidZones.remove(zone);
                InputGuard.OFF = InputGuard.OFF_DEFAULT;
                if (server.getPlayerList().getPlayerByName(MASTER) != null) GtBots.kill(server, MASTER);
                throw e;
            }
        });
    }
}
