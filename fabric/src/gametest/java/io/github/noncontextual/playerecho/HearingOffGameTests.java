package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.unit.UnitFixtures;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.brain.perception.HearingSwitch;
import io.github.noncontextual.playerecho.brain.perception.SoundTape;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * 听觉关掉（docs/design/hearing_off.md §6，作者 11-12「听觉全部关掉先」）。尸壳都静音（不出自己的声音），脚步声由测试按疾跑步频（每 6 tick、音量 0.15，
 * 同玩家脚步）在它脚下放。关着（11-12 至 12-16 的默认；12-16 起默认开，用例里显式关）：墙后的脚步既不让兵取它、也不让兵听到它，SoundTape 一条不记；开着（用例里 HearingSwitch.override = true）：
 * 与改前相同。喊话（小队呼救）不走听觉，关着时照常，见 HelpCallGameTests.ac_hearing_off_help_call
 */
public class HearingOffGameTests {
    /** 脚步间隔（tick）与音量：疾跑步频、玩家脚步音量 */
    private static final int STEP_EVERY = 6;
    private static final float STEP_VOLUME = 0.15f;

    private static void step(GameTestHelper ctx, Vec3 at) {
        ctx.getLevel().playSound(null, at.x, at.y, at.z, SoundEvents.HUSK_STEP, SoundSource.HOSTILE, STEP_VOLUME, 1f);
    }

    private static double bearing(ServerPlayer p, Vec3 at) {
        return Math.toDegrees(Math.atan2(-(at.x - p.getX()), at.z - p.getZ()));
    }

    /**
     * AC-HEAR-OFF-1：兵没有目标、面朝 −z；东侧 2 格是一堵 3 格高的墙，尸壳在墙后、兵的正东 8 格，沿墙慢走、每 6 tick 一次脚步（8 格处响度
     * 0.15 × (1 − 8/16) = 0.075，开着时过得了 minGain 0.02）。听觉关着 200 tick：兵不取它、Ear 里从来没有它、SoundTape 一条不记；
     * 视线离脚步方位 ≤ 30° 的 tick 只记日志（闲着四处看会扫过去，不作判据）。
     * 开着时的「今天」也是不取：没有目标、不在追猎的兵不听声音（BotUnit.selectTarget，听到能不能取新敌人待作者裁定，TODO E / AC-4C-2），所以不另设开着的对照
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_hearing_off_unseen", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void ac_hearing_off_unseen_steps(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 4201);
        HearingSwitch.override = false;
        SoldierGameTests.arena(ctx, 6);
        for (int z = 4; z < 22; z++) for (int y = 1; y <= 3; y++) ctx.setBlock(new BlockPos(12, y, z), Blocks.STONE);
        Husk husk = SoldierGameTests.dummy(ctx, new Vec3(18.5, 1, 12.5));
        husk.setSilent(true);
        SoldierGameTests.spawn(ctx, new Vec3(10.5, 1, 12.5), 180f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] t = {-1, -1};  // 兵上线、SoundTape 计数起点
        int[] near = {0};
        double[] hz = {12.5};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = SoldierGameTests.unit(ctx)) == null) return;
                t[0] = ctx.getTick();
                t[1] = SoundTape.recorded();
            }
            ServerPlayer p = bot[0];
            BotUnit u = NullArmy.soldier(p.getUUID());
            long now = ctx.getTick() - t[0];
            if (hz[0] < 16) hz[0] += 0.05;
            Vec3 at = ctx.absoluteVec(new Vec3(18.5, 1, hz[0]));
            husk.snapTo(at.x, at.y, at.z, 0, 0);
            if (now % STEP_EVERY == 0) step(ctx, at);
            if (u.targeting.current() == husk.getId()) throw SoldierGameTests.error(ctx, "AC-HEAR-OFF-1: acquired the hidden husk by its footsteps at +%d", now);
            if (UnitFixtures.hears(u, husk.getId())) throw SoldierGameTests.error(ctx, "AC-HEAR-OFF-1: hearing off, yet the husk's footsteps were delivered at +%d", now);
            if (Math.abs(Mth.wrapDegrees(p.getYRot() - bearing(p, husk.position()))) <= 30) near[0]++;
            if (now >= 200) {
                long recorded = SoundTape.recorded() - t[1];
                SoldierGameTests.log("AC-HEAR-OFF-1: 200 ticks of footsteps behind the wall: no acquisition, nothing heard, tape +%d, yaw within 30° of the steps %d ticks",
                        recorded, near[0]);
                ctx.assertTrue(recorded == 0, "AC-HEAR-OFF-1: SoundTape recorded " + recorded + " sounds with hearing off");
                SoldierGameTests.finish(ctx);
            }
        });
    }

    /**
     * AC-HEAR-OFF-2 / AC-HEAR-ON-2：同 AC-4C-1 的两堵墙。尸壳先站在兵看得见的地方，兵取到它之后沿 +z 走到墙 2 后（z = 21）停下，从此每 6 tick 一次脚步；
     * 兵照 AC-4C-1 走到最后看见的位置附近（离尸壳约 6–8 格，隔墙）。看不见之后 160 tick：
     * 关着：Ear 里从来没有它、SoundTape 一条不记，视线朝实时位置（与最后看见的方位差 ≥ 30° 时、朝实时比朝最后看见近 10° 以上）的 tick 占比 &lt; 0.30（同 AC-4C-1 口径）；
     * 开着：与改前相同——脚步送达（hears 至少一次）；朝实时位置的占比只记日志（今天听到的位置会刷新记忆，兵可能转向脚步，不另设判据）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_hearing_off_known", structure = "fakesoldiers-gametest:arena", maxTicks = 1000)
    public void ac_hearing_off_known_target(GameTestHelper ctx) {
        knownTarget(ctx, false, 4202);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_hearing_on_known", structure = "fakesoldiers-gametest:arena", maxTicks = 1000)
    public void ac_hearing_on_known_target(GameTestHelper ctx) {
        knownTarget(ctx, true, 4202);
    }

    private static void knownTarget(GameTestHelper ctx, boolean hearing, long seed) {
        String tag = hearing ? "AC-HEAR-ON-2" : "AC-HEAR-OFF-2";
        SoldierGameTests.reset(ctx, seed);
        HearingSwitch.override = hearing;
        SoldierGameTests.arena(ctx, 6);
        for (int y = 1; y <= 3; y++) {
            for (int z = 8; z < 24; z++) ctx.setBlock(new BlockPos(14, y, z), Blocks.STONE);
            for (int x = 15; x < 26; x++) ctx.setBlock(new BlockPos(x, y, 17), Blocks.STONE);
        }
        Husk husk = SoldierGameTests.dummy(ctx, new Vec3(16.5, 1, 5.5));
        husk.setSilent(true);
        husk.setNoGravity(true);
        SoldierGameTests.spawn(ctx, new Vec3(4.5, 1, 9.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        double[] hz = {5.5};
        long[] t = {-1, -1, -1};  // 开始走、第一次看不见、SoundTape 计数起点
        Vec3[] lastSeen = {null};
        int[] n = {0, 0, 0, 0};  // 可比的 tick、朝实时、听到的 tick、首次听到（看不见后第几 tick，0 = 没有）
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            BotUnit u = NullArmy.soldier(p.getUUID());
            long now = ctx.getTick();
            if (t[0] < 0) {
                if (u.targeting.current() != husk.getId()) return;
                t[0] = now;
            }
            if (hz[0] < 21) hz[0] += 0.6;
            Vec3 at = ctx.absoluteVec(new Vec3(16.5, 1, hz[0]));
            husk.snapTo(at.x, at.y, at.z, 0, 0);
            boolean sees = p.hasLineOfSight(husk);
            if (t[1] < 0) {
                if (sees) {
                    lastSeen[0] = husk.position();
                    return;
                }
                if (lastSeen[0] == null) return;
                t[1] = now;
                t[2] = SoundTape.recorded();
            }
            long since = now - t[1];
            if (since % STEP_EVERY == 0) step(ctx, at);
            if (UnitFixtures.hears(u, husk.getId())) {
                n[2]++;
                if (n[3] == 0) n[3] = (int) Math.max(1, since);
            }
            if (!sees && husk.position().distanceTo(lastSeen[0]) >= 2) {
                double live = bearing(p, husk.position()), last = bearing(p, lastSeen[0]);
                if (Math.abs(Mth.wrapDegrees(live - last)) >= 30) {
                    n[0]++;
                    double dl = Math.abs(Mth.wrapDegrees(p.getYRot() - live)), ds = Math.abs(Mth.wrapDegrees(p.getYRot() - last));
                    if (dl + 10 < ds) n[1]++;
                }
            }
            if (since < 160) return;
            long recorded = SoundTape.recorded() - t[2];
            SoldierGameTests.log("%s: 160 ticks unseen with footsteps: heard %d ticks (first at +%d), live-look %d of %d comparable ticks, tape +%d, target %s",
                    tag, n[2], n[3], n[1], n[0], recorded, u.targeting.current() == husk.getId() ? "kept" : "dropped");
            if (hearing) {
                ctx.assertTrue(n[2] > 0, tag + ": hearing on, the husk's footsteps were never delivered");
            } else {
                ctx.assertTrue(n[2] == 0, tag + ": hearing off, yet the husk was heard in " + n[2] + " ticks");
                ctx.assertTrue(recorded == 0, tag + ": SoundTape recorded " + recorded + " sounds with hearing off");
                ctx.assertTrue(n[0] == 0 || n[1] < 0.30 * n[0], tag + ": looked at the live position in " + n[1] + " of " + n[0] + " comparable ticks");
            }
            SoldierGameTests.finish(ctx);
        });
    }
}
