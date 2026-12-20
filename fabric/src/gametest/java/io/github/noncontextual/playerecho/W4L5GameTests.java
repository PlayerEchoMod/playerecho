package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.input.BotInput;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * W4 L5（docs/coding_loop.md「W4 设计 v2」W4-H）：r1 14:10 锤兵 Y 拿着锤在原地 333 tick 离地 25 次、0 次挥，作者在它头上 7–20 格用风弹弹跳。
 * 复现：锤兵（指挥官）在平地上，敌人钉在水平 7.5 格外、脚下 7–20 格之间来回弹（每 40 tick 一个来回，不还手、不落地）。
 * 记输入头的起跳来源（BotInput.headJumpBy），对低跳检查触地位置是否有进展。
 */
public class W4L5GameTests {
    static final int HOP_TICKS = 400;
    /** 原地空跳：离地后 30 tick 内最高只比起跳点高这么多、也没滑翔 */
    static final double HOP_RISE = 4;
    /** 判据：HOP_TICKS 内原地空跳不超过这么多次（r1 是 333 tick 25 次） */
    static final int HOP_MAX = 4;
    static final int ACQUIRE = 60;
    static final int GroundFirstFrames = io.github.noncontextual.playerecho.brain.core.GroundFirst.AIR_TICKS;

    @GameTest(environment = "fakesoldiers-gametest:ac_w4_hop_bounce", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void maceUnderABouncingEnemyDoesNotHopInPlace(GameTestHelper ctx) {
        hop(ctx, 4171122, false, 7.5, 7, 13, 0);
    }

    /** 同上，敌人在 8 格高的台子上弹（台面以上 0–12 格），台壁在兵前方 4 格、没有路上去（r1 Y 面前是陡坡，作者在坡上弹） */
    @GameTest(environment = "fakesoldiers-gametest:ac_w4_hop_wall", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void maceUnderAnEnemyBouncingOnALedgeDoesNotHopInPlace(GameTestHelper ctx) {
        hop(ctx, 4171124, true, 7.5, 8, 12, 8);
    }

    /**
     * 作者 11-22 看完 r1：「Y 不会用风弹 / 珍珠风弹。且用完烟花后才出现了 W4-7」。同上，烟花全收走、背包里有风弹和珍珠，敌人在水平 4 格、头上 10–20 格悬着弹；
     * 400 tick 内要用掉至少一枚风弹或珍珠（拉升手段在场就该能被选上；选多少不在本项）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_w4_hop_wind", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void maceWithoutRocketsLiftsWithWindOrPearl(GameTestHelper ctx) {
        hop(ctx, 4171123, true, 4, 10, 10, 0);
    }

    static int count(ServerPlayer p, net.minecraft.world.item.Item item) {
        int n = 0;
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).is(item)) n += inv.getItem(i).getCount();
        return n;
    }

    static String hotbar(ServerPlayer p) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 9; i++) {
            var st = p.getInventory().getItem(i);
            sb.append(i).append(':').append(st.isEmpty() ? "-" : net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(st.getItem()).getPath()).append(st.getCount() > 1 ? "x" + st.getCount() : "").append(' ');
        }
        return sb.toString().trim();
    }

    private static String probe(ServerPlayer p, String path) {
        try {
            return String.valueOf(BrainProbe.of(p).legacy(path, Object.class));
        } catch (RuntimeException e) {
            return "?";
        }
    }

    private static void hop(GameTestHelper ctx, long seed, boolean noRockets, double hd, double lo, double amp, int ledge) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.bestBot();
        SoldierGameTests.arena(ctx, 30);
        for (int x = 25; x <= 55; x++) for (int z = 24; z <= 36; z++) for (int y = 1; y <= ledge; y++)
            ctx.setBlock(new net.minecraft.core.BlockPos(x, y, z), net.minecraft.world.level.block.Blocks.STONE);
        var server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        if (board.getPlayerTeam("gt_law") == null) board.addPlayerTeam("gt_law");
        GtFixtures.enemyTeam("gt_law", true);
        String target = "GtW4Hop";
        Vec3 home = new Vec3(40.5, 1, 40.5);
        SoldierGameTests.spawn(ctx, home, 180f, TroopFixture.COMMANDER, null);
        ServerPlayer[] bot = {null};
        boolean[] spawned = {false};
        long[] start = {-1};
        int[] swings = {0}, lastSwing = {0};
        double[] lift = {Double.NaN, 0};
        Vec3[] previous = {null}, takeoff = {null};
        int[] liftAt = {-1}, items = {0};
        String[] lastLine = {""};
        boolean[] glided = {false}, wasGround = {true};
        String[] by = {null}, prevBy = {null};
        Map<String, int[]> bySource = new TreeMap<>();
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null) return;
            var p = bot[0];
            if (!spawned[0]) {
                spawned[0] = true;
                CritFixGameTests.spawn(ctx, target, new Vec3(40.5, 1 + Math.max(lo, ledge), 40.5 - hd), 0);
                return;
            }
            var t = server.getPlayerList().getPlayerByName(target);
            if (t == null || t.tickCount < 3) return;
            if (start[0] < 0) {
                board.addPlayerToTeam(t.getScoreboardName(), board.getPlayerTeam("gt_law"));
                t.getInventory().clearContent();
                t.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                t.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                t.setHealth(1024);
                t.setInvulnerable(true);
                if (noRockets) {
                    var inv = p.getInventory();
                    for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).is(Items.FIREWORK_ROCKET)) inv.setItem(i, ItemStack.EMPTY);
                    if (count(p, Items.WIND_CHARGE) == 0) inv.add(new ItemStack(Items.WIND_CHARGE, 16));
                    if (count(p, Items.ENDER_PEARL) == 0) inv.add(new ItemStack(Items.ENDER_PEARL, 16));
                }
                items[0] = count(p, Items.WIND_CHARGE) + count(p, Items.ENDER_PEARL);
                var h = NullArmy.unitOf(p).habits.profile();
                SoldierGameTests.log("W4-LIFT start rockets=%d wind=%d pearl=%d tiers windThrow=%s pearlThrow=%s glide=%s firework=%s opener wind=%s pearl=%s elytra=%s hotbar=[%s]",
                        count(p, Items.FIREWORK_ROCKET), count(p, Items.WIND_CHARGE), count(p, Items.ENDER_PEARL), h.num("tier.windThrow", -1), h.num("tier.pearlThrow", -1),
                        h.num("tier.glide", -1), h.num("tier.firework", -1), h.num("mace.opener.windJump", -1), h.num("mace.opener.pearlWind", -1), h.num("mace.opener.elytra", -1), hotbar(p));
                start[0] = ctx.getTick();
                return;
            }
            long age = ctx.getTick() - start[0];
            double ph = (age % 40) / 40.0;
            // 先在地上站 ACQUIRE tick 让它认出目标（悬在头顶 60° 以上不在视野里），之后才弹
            t.snapTo(ctx.absoluteVec(new Vec3(40.5, age < ACQUIRE ? 1 + ledge : 1 + lo + amp * Math.sin(Math.PI * ph), 40.5 - hd)));
            t.setDeltaMovement(Vec3.ZERO);
            if (age % 20 == 0) p.setHealth(p.getMaxHealth());
            // 只数敌人升空以后用掉的（地上那 ACQUIRE tick 里用的不算）
            if (age == ACQUIRE + GroundFirstFrames) items[0] = count(p, Items.WIND_CHARGE) + count(p, Items.ENDER_PEARL);
            MacePack pack = MacePack.LIVE.get(p.getUUID());
            String line = String.format(Locale.ROOT, "need=%s primary=%s slot=%s picks=%s m.wind=%s/%s m.pearl=%s/%s m.fw=%s head=%s onGround=%s tgt=%s targetAir=%s hotbar=[%s]",
                    BrainProbe.of(p).need(), BrainProbe.of(p).primarySkill(), pack == null || pack.slot == null ? "-" : pack.slot.state(), pack == null || pack.slot == null ? "-" : pack.slot.picks(),
                    probe(p, "shadow.snap.mace.wind"), probe(p, "shadow.snap.mace.winds"), probe(p, "shadow.snap.mace.pearl"), probe(p, "shadow.snap.mace.pearls"), probe(p, "shadow.snap.mace.firework"),
                    probe(p, "shadow.snap.mace.headroom"), p.onGround(), NullArmy.unitOf(p).target == null ? "-" : NullArmy.unitOf(p).target.getName().getString(), probe(p, "targetAir"), hotbar(p));
            if (age % 20 == 0 || !line.equals(lastLine[0])) SoldierGameTests.log("W4-LIFT t%d y=%.2f %s", age, p.getY() - ctx.absoluteVec(Vec3.ZERO).y, line);
            lastLine[0] = line;
            if (p.swingTime == 1 && lastSwing[0] != (int) age) { swings[0]++; lastSwing[0] = (int) age; }
            String head = BotInput.of(p).headJumpBy;
            if (head != null) by[0] = head;
            boolean ground = p.onGround();
            if (wasGround[0] && !ground && liftAt[0] < 0 && age >= ACQUIRE) {
                liftAt[0] = (int) age;
                takeoff[0] = previous[0];
                lift[0] = p.getY();
                lift[1] = p.getY();
                glided[0] = false;
                prevBy[0] = by[0] == null ? "none" : by[0];
            }
            if (liftAt[0] >= 0) {
                lift[1] = Math.max(lift[1], p.getY());
                glided[0] |= p.isFallFlying();
                if (ground && age > liftAt[0] || age - liftAt[0] >= 30) {
                    Vec3 moved = p.position().subtract(takeoff[0]);
                    boolean idle = !prevBy[0].equals("none") && !glided[0] && lift[1] - lift[0] < HOP_RISE
                            && moved.y < 1 && moved.horizontalDistance() < p.getBbWidth();
                    int[] c = bySource.computeIfAbsent(prevBy[0], k -> new int[2]);
                    c[0]++;
                    if (idle) c[1]++;
                    SoldierGameTests.log("W4-HOP t%d by=%s rise=%.2f moved=%s glide=%s idle=%s primary=%s need=%s", liftAt[0], prevBy[0], lift[1] - lift[0], moved, glided[0], idle,
                            BrainProbe.of(p).primarySkill(), BrainProbe.of(p).need());
                    liftAt[0] = -1;
                }
            }
            if (ground) by[0] = null;
            wasGround[0] = ground;
            previous[0] = p.position();
            if (age < HOP_TICKS + ACQUIRE) return;
            int idle = 0, all = 0;
            StringBuilder sb = new StringBuilder();
            for (var e : bySource.entrySet()) {
                all += e.getValue()[0];
                idle += e.getValue()[1];
                sb.append(String.format(Locale.ROOT, " %s=%d/%d", e.getKey(), e.getValue()[1], e.getValue()[0]));
            }
            int used = items[0] - count(p, Items.WIND_CHARGE) - count(p, Items.ENDER_PEARL);
            SoldierGameTests.log("W4-HOP summary noRockets=%s ticks=%d leaves=%d idle=%d swings=%d windPearlUsed=%d by(idle/all):%s", noRockets, HOP_TICKS, all, idle, swings[0], used, sb);
            CritFixGameTests.kill(ctx, target);
            if (noRockets && used <= 0) throw SoldierGameTests.error(ctx, "W4-H: no wind charge or pearl used in %d ticks with no rockets:%s", HOP_TICKS, sb);
            if (idle > HOP_MAX) throw SoldierGameTests.error(ctx, "W4-H: %d hops in place in %d ticks (> %d):%s", idle, HOP_TICKS, HOP_MAX, sb);
            SoldierGameTests.finish(ctx);
        });
    }
}
