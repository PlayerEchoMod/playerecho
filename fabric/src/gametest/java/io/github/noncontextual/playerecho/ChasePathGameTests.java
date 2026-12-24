package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.brain.core.Range;

import io.github.noncontextual.playerecho.input.Crosshair;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/**
 * 远处追敌的寻路（作者 11-19「远处寻路能力不够强，应该优先走敌人走过的路（经常选择挖上去而不是搭或者绕直接能走的远路）」）。
 * 场地 arena_open（80 × 80），地面 y = 0：东边一块台地（x 30..62、z 4..75，石头 y 1..6，台面站 y = 7），唯一能走上去的是 z 66..68 的一道台阶
 * （x 24..29 每格升 1）。兵在台地下；敌人（Carpet 假人，sr.enemy）在台面上。照报兵怎么上去的：挖了台地几块、在台地外放了几块、有没有走过台阶
 */
public class ChasePathGameTests {
    /** at most 16 characters: longer player names are respelled at spawn (c0da45f63) and getPlayerByName(FOE) would miss */
    static final String FOE = "gt_chase_foe";
    static final int PX0 = 30, PX1 = 62, PZ0 = 4, PZ1 = 75, TOP = 7, RAMP_Z0 = 66, RAMP_Z1 = 68, RAMP_X0 = 24;

    /** 台地与台阶，返回放的每一格（绝对坐标） */
    static Set<BlockPos> terrain(GameTestHelper ctx) {
        arena(ctx, 16);
        Set<BlockPos> out = new HashSet<>();
        for (int x = PX0; x <= PX1; x++)
            for (int z = PZ0; z <= PZ1; z++)
                for (int y = 1; y < TOP; y++) put(ctx, out, x, y, z);
        for (int k = 0; k < PX0 - RAMP_X0; k++)
            for (int z = RAMP_Z0; z <= RAMP_Z1; z++)
                for (int y = 1; y <= k + 1; y++) put(ctx, out, RAMP_X0 + k, y, z);
        return out;
    }

    private static void put(GameTestHelper ctx, Set<BlockPos> out, int x, int y, int z) {
        BlockPos rel = new BlockPos(x, y, z);
        ctx.setBlock(rel, Blocks.STONE);
        out.add(ctx.absolutePos(rel));
    }

    static int mined(GameTestHelper ctx, Set<BlockPos> was) {
        int n = 0;
        for (BlockPos b : was) if (ctx.getLevel().getBlockState(b).isAir()) n++;
        return n;
    }

    /** 台地、台阶以外（x 0..PX1、地面以上 1..15）多出来的方块 */
    static int placed(GameTestHelper ctx, Set<BlockPos> was) {
        int n = 0;
        for (int x = 0; x <= PX1 + 2; x++)
            for (int z = 0; z < 80; z++)
                for (int y = 1; y < 16; y++) {
                    BlockPos b = ctx.absolutePos(new BlockPos(x, y, z));
                    if (!was.contains(b) && !ctx.getLevel().getBlockState(b).isAir()) n++;
                }
        return n;
    }

    static boolean onRamp(Vec3 rel) {
        return rel.x >= RAMP_X0 - 0.5 && rel.x < PX0 && rel.z >= RAMP_Z0 - 0.5 && rel.z < RAMP_Z1 + 1.5;
    }

    static boolean onTop(Vec3 rel) {
        return rel.x >= PX0 && rel.y >= TOP - 0.1;
    }

    /** 手上那条路各种步骤的个数（WALK / ASCEND / BREAK / PILLAR / STAIR ...） */
    static String steps(Navigator nav) {
        Path fp = nav.plan.follow.path();
        if (fp == null) return nav.pathKind();
        Map<Moves.Kind, Integer> n = new EnumMap<>(Moves.Kind.class);
        for (Path.Step s : fp.steps()) n.merge(s.kind(), 1, Integer::sum);
        return nav.pathKind() + " " + fp.size() + n;
    }

    static void spawnFoe(GameTestHelper ctx, Vec3 rel, float yaw) {
        Vec3 at = ctx.absoluteVec(rel);
        GtBots.spawn(ctx.getLevel().getServer(), FOE, at, yaw, 0, ctx.getLevel().dimension().identifier());
    }

    static void killFoe(MinecraftServer server) {
        ServerPlayer p = server.getPlayerList().getPlayerByName(FOE);
        if (p == null) return;
        BotInput.remove(p.getUUID());
        GtBots.kill(server, FOE);
    }

    static void foeLook(GameTestHelper ctx, Vec3 rel) {
        Vec3 a = ctx.absoluteVec(rel);
        command(ctx.getLevel().getServer(), String.format(Locale.ROOT, "player %s look at %.2f %.2f %.2f", FOE, a.x, a.y + 1.6, a.z));
    }

    static void tough(ServerPlayer e) {
        e.addTag("sr.enemy");
        e.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
        e.setHealth(1024f);
    }

    /** 每回合的记账：路换了就记一行（tick、位置、路上的步骤）；挖台地 / 放块 / 走过台阶 */
    static final class Watch {
        final StringBuilder log = new StringBuilder();
        String last = "";
        boolean ramp;
        int changes;

        void tick(GameTestHelper ctx, ServerPlayer p, long t) {
            Vec3 rel = ctx.relativeVec(p.position());
            if (onRamp(rel)) ramp = true;
            BotUnit u = NullArmy.unitOf(p);
            String s = steps(u.nav()) + (u.targetSeen() ? " seen" : " unseen") + " target " + u.targeting.current();
            if (!s.equals(last) && changes < 40) {
                changes++;
                log.append(String.format(Locale.ROOT, "\n  t%d (%.1f,%.1f,%.1f) %s", t, rel.x, rel.y, rel.z, s));
            }
            last = s;
        }
    }

    /**
     * 照报（不必过）：敌人一直钉在台面边上（没走过路，没有可沿的轨迹），兵在台地下 z = gtCliffZ（-Dplayerecho.gtCliffZ，默认 22；台阶在 z 66..68），
     * 记兵最后怎么上去：挖台地（BREAK）、在外面垫 / 搭（PILLAR / STAIR / BRIDGE），还是绕到台阶走上去。只量取舍，不判对错
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_chase_cliff_static", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1300, required = false)
    public void ac_chase_cliff_static(GameTestHelper ctx) {
        reset(ctx, 11191);
        MinecraftServer server = ctx.getLevel().getServer();
        killFoe(server);
        Set<BlockPos> was = terrain(ctx);
        int cz = Integer.getInteger("playerecho.gtCliffZ", 22);
        Vec3 pin = new Vec3(34.5, TOP, cz + 0.5);
        spawnFoe(ctx, pin, 90f);
        boolean[] spawned = {false};
        ServerPlayer[] bot = {null};
        long[] t0 = {-1};
        Watch w = new Watch();
        ctx.failIfEver(() -> {
            ServerPlayer e = server.getPlayerList().getPlayerByName(FOE);
            if (e == null) return;
            Vec3 a = ctx.absoluteVec(pin);
            if (e.position().distanceToSqr(a) > 1e-4) e.snapTo(a);
            if (!spawned[0]) {
                tough(e);
                spawn(ctx, new Vec3(18.5, 1, cz + 0.5), -90f, TroopFixture.SOLDIER, null);
                spawned[0] = true;
                return;
            }
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            if (t0[0] < 0) t0[0] = ctx.getTick();
            long t = ctx.getTick() - t0[0];
            ServerPlayer p = bot[0];
            w.tick(ctx, p, t);
            Vec3 rel = ctx.relativeVec(p.position());
            boolean up = onTop(rel) && p.onGround();
            if (!up && t < 1200) return;
            int m = mined(ctx, was), pl = placed(ctx, was);
            String how = !up ? "NOT UP" : w.ramp && m == 0 ? "RAMP" : m > 0 ? "DUG" : pl > 0 ? "BUILT" : "?";
            log("AC-CHASE-CLIFF-STATIC cliffZ=%d: %s at t %d, mined %d, placed %d, ramp %s, at %s, A* %d%s", cz, how, t, m, pl, w.ramp, rel,
                    NullArmy.unitOf(p).nav().searches, w.log);
            killFoe(server);
            finish(ctx);
        });
    }

    /** 兵站在一格宽、6 格高的圆石桥上，敌人在桥下：跳下去只掉几点血，10 秒内要下来打，不许在桥上来回走。敌人先站在前方地面让兵锁定，再走到桥下，之后每 60 tick 在桥的正下方和旁边 2 格之间换位置 */
    @GameTest(environment = "fakesoldiers-gametest:ac_chase_bridge_below", structure = "fakesoldiers-gametest:arena_open", maxTicks = 600)
    public void ac_chase_bridge_below(GameTestHelper ctx) {
        reset(ctx, 12201);
        MinecraftServer server = ctx.getLevel().getServer();
        killFoe(server);
        arena(ctx, 16);
        for (int z = 34; z <= 46; z++) ctx.setBlock(new BlockPos(40, 6, z), Blocks.COBBLESTONE);
        spawnFoe(ctx, new Vec3(40.5, 1, 52.5), 180f);
        boolean[] spawned = {false};
        ServerPlayer[] bot = {null};
        long[] t0 = {-1};
        Watch w = new Watch();
        ctx.failIfEver(() -> {
            ServerPlayer e = server.getPlayerList().getPlayerByName(FOE);
            if (e == null) return;
            // 锁定前站在桥头外面，锁定后每 tick 0.25 格走到桥下
            double z = t0[0] < 0 ? 52.5 : Math.max(40.5, 52.5 - 0.25 * (ctx.getTick() - t0[0]));
            Vec3 a = ctx.absoluteVec(new Vec3(z > 40.5 || ctx.getTick() / 60 % 2 == 0 ? 40.5 : 38.5, 1, z));
            if (e.position().distanceToSqr(a) > 1e-4) e.snapTo(a);
            if (!spawned[0]) {
                tough(e);
                spawn(ctx, new Vec3(40.5, TOP, 37.5), 0f, TroopFixture.SOLDIER, null);
                spawned[0] = true;
                return;
            }
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            if (t0[0] < 0) {
                if (NullArmy.unitOf(p).targeting.current() != e.getId()) return;
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            w.tick(ctx, p, t);
            Vec3 rel = ctx.relativeVec(p.position());
            boolean down = p.onGround() && rel.y < 2;
            if (!down && t < 250) return;
            log("AC-CHASE-BRIDGE-BELOW down %s at t %d hp %.1f at %s%s\n%s", down, t, p.getHealth(), rel, w.log, io.github.noncontextual.playerecho.input.LedgeGuard.recent(p).replace(" || ", "\n  "));
            killFoe(server);
            ctx.assertTrue(down, "the soldier stays on the bridge over its enemy");
            finish(ctx);
        });
    }

    /**
     * 珍珠追敌照报（作者 11-19「珍珠追敌技能不足」，不必过）：默认 kit 的士兵（有珍珠、方块、镐）追一名钉住 / 逃跑的敌人，-Dplayerecho.gtPearlCase 选情形：
     * gap = 同高、中间一道 8 格宽 20 格深的沟；cliff = 敌人在 12 格高的台上；below = 敌人在 20 格下的低地（兵脚下是悬崖）；flee = 平地上敌人疾跑逃开。
     * 记：扔了几颗珍珠、被珍珠传送几次、每次落点离敌人多远、最后离敌人多远、有没有够到
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_chase_pearl_probe", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900, required = false)
    public void ac_chase_pearl_probe(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        reset(ctx, 11193);
        MinecraftServer server = ctx.getLevel().getServer();
        killFoe(server);
        String kind = System.getProperty("playerecho.gtPearlCase", "gap");
        arena(ctx, 40);
        Vec3 botAt, foeAt;
        switch (kind) {
            case "cliff" -> {
                for (int x = 30; x < 80; x++) for (int z = 0; z < 80; z++) for (int y = 1; y <= 12; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
                botAt = new Vec3(18.5, 1, 40.5);
                foeAt = new Vec3(33.5, 13, 40.5);
            }
            case "below" -> {
                for (int x = 0; x < 30; x++) for (int z = 0; z < 80; z++) for (int y = 1; y <= 20; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
                // 兵离崖边 3.5 格时崖边挡住视线（眼高 1.62、下方 20 格：要离崖边 ≥ 43 格的地面才看得见），敌人看不见；-Dplayerecho.gtPearlBelowX=29.5 站到崖边上
                botAt = new Vec3(Double.parseDouble(System.getProperty("playerecho.gtPearlBelowX", "26.5")), 21, 40.5);
                foeAt = new Vec3(40.5, 1, 40.5);
            }
            case "flee" -> {
                botAt = new Vec3(10.5, 1, 40.5);
                foeAt = new Vec3(22.5, 1, 40.5);
            }
            default -> {
                // 地面抬到 y 20（站 y 21），x 30..37 挖成深沟
                for (int x = 0; x < 80; x++) for (int z = 0; z < 80; z++) for (int y = 1; y <= 20; y++)
                    if (x < 30 || x > 37) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
                botAt = new Vec3(20.5, 21, 40.5);
                foeAt = new Vec3(42.5, 21, 40.5);
            }
        }
        spawnFoe(ctx, foeAt, 90f);
        boolean[] spawned = {false};
        ServerPlayer[] bot = {null};
        long[] t0 = {-1};
        Set<java.util.UUID> pearls = new HashSet<>();
        StringBuilder events = new StringBuilder();
        Vec3[] last = {null};
        int[] tp = {0};
        ctx.failIfEver(() -> {
            ServerPlayer e = server.getPlayerList().getPlayerByName(FOE);
            if (e == null) return;
            if (!spawned[0]) {
                tough(e);
                spawn(ctx, botAt, -90f, TroopFixture.SOLDIER, null);
                spawned[0] = true;
                return;
            }
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            if (t0[0] < 0) t0[0] = ctx.getTick();
            long t = ctx.getTick() - t0[0];
            ServerPlayer p = bot[0];
            if (kind.equals("flee")) {
                if (t == 10) {
                    foeLook(ctx, new Vec3(79.5, 1, 40.5));
                    command(server, "player " + FOE + " move forward");
                    command(server, "player " + FOE + " sprint");
                }
                if (ctx.relativeVec(e.position()).x > 76) command(server, "player " + FOE + " stop");
            } else {
                Vec3 a = ctx.absoluteVec(foeAt);
                if (e.position().distanceToSqr(a) > 1e-4) e.snapTo(a);
            }
            for (var pe : ctx.getLevel().getEntitiesOfClass(net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl.class, p.getBoundingBox().inflate(64), x -> x.getOwner() == p))
                if (pearls.add(pe.getUUID())) events.append(String.format(Locale.ROOT, "\n  t%d throw from %s pitch %.0f", t, ctx.relativeVec(p.position()), p.getXRot()));
            Vec3 now = p.position();
            if (last[0] != null && now.distanceTo(last[0]) > 4) {
                tp[0]++;
                events.append(String.format(Locale.ROOT, "\n  t%d teleport to %s, %.1f from foe", t, ctx.relativeVec(now), now.distanceTo(e.position())));
            }
            last[0] = now;
            if (t % 40 == 0) {
                BotUnit u = NullArmy.unitOf(p);
                log("AC-CHASE-PEARL-TRACE %s t%d at %s target %s seen %s path %s %s", kind, t, ctx.relativeVec(now), u.targeting.current(), u.targetSeen(),
                        steps(u.nav()), u.nav().descendWish.descendDebug(ctx.getLevel().getServer().getTickCount()));
            }
            boolean reach = Crosshair.inReach(p, e, Range.MELEE_REACH) && p.hasLineOfSight(e);
            if (!reach && t < 800) return;
            log("AC-CHASE-PEARL-PROBE %s: %s at t %d, pearls %d, teleports %d, foe dist %.1f, bot %s, pearls left %d%s", kind, reach ? "REACHED" : "NOT REACHED", t,
                    pearls.size(), tp[0], p.distanceTo(e), ctx.relativeVec(now), p.getInventory().countItem(net.minecraft.world.item.Items.ENDER_PEARL), events);
            killFoe(server);
            finish(ctx);
        });
    }

    /**
     * B3-2（o11_batch3_interfaces §B3-2）：追敌经 M0。两块黑曜石岸（y 9）中间 13 格空、底下 9 格高的地面；兵在西岸、只有珍珠（没方块、没鞘翅），
     * 敌人钉在东岸、看得见。兵要扔珍珠过去（选路 M0 用途 CHASE，FollowLift 在打的需要下认领载体）、着地在东岸
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_chase_m0_gap", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_chase_m0_gap(GameTestHelper ctx) {
        gapChase(ctx, false);
    }

    /**
     * B3-2 后续（o11_batch3_interfaces §B3-2「11-21 二次落地」）：同一场地，兵拿锤 + 剑 + 珍珠 + 风弹（锤战视图，EngageSlot 平时位）。
     * 珍珠过岸后（交接 §2.8）要打中敌人
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_chase_m0_gap_mace", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_chase_m0_gap_mace(GameTestHelper ctx) {
        gapChase(ctx, true);
    }

    private static void gapChase(GameTestHelper ctx, boolean mace) {
        reset(ctx, 11221);
        MinecraftServer server = ctx.getLevel().getServer();
        killFoe(server);
        arena(ctx, 32);
        for (int[] bank : new int[][]{{8, 19}, {33, 58}})
            for (int x = bank[0]; x <= bank[1]; x++) for (int z = 33; z <= 47; z++) ctx.setBlock(new BlockPos(x, 9, z), Blocks.OBSIDIAN);
        Vec3 botAt = new Vec3(15.5, 10, 40.5), foeAt = new Vec3(40.5, 10, 40.5);
        String tag = mace ? "AC-CHASE-M0-GAP-MACE" : "AC-CHASE-M0-GAP";
        spawnFoe(ctx, foeAt, 90f);
        boolean[] spawned = {false}, armed = {false};
        ServerPlayer[] bot = {null};
        long[] t0 = {-1}, crossAt = {-1}, hitAt = {-1};
        int[] pearlsAt = {-1};
        float[] foeHp = {-1};
        ctx.failIfEver(() -> {
            ServerPlayer e = server.getPlayerList().getPlayerByName(FOE);
            if (e == null) return;
            Vec3 a = ctx.absoluteVec(foeAt);
            if (e.position().distanceToSqr(a) > 1e-4) e.snapTo(a);
            if (!spawned[0]) {
                tough(e);
                spawn(ctx, botAt, -90f, TroopFixture.SOLDIER, null);
                spawned[0] = true;
                return;
            }
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            BotUnit u = NullArmy.unitOf(p);
            if (!armed[0]) {
                p.getInventory().clearContent();
                p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, net.minecraft.world.item.ItemStack.EMPTY);
                p.getInventory().setItem(0, new net.minecraft.world.item.ItemStack(mace ? net.minecraft.world.item.Items.MACE : net.minecraft.world.item.Items.IRON_SWORD));
                if (mace) p.getInventory().setItem(1, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_SWORD));
                if (mace) p.getInventory().setItem(3, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.WIND_CHARGE, 16));
                p.getInventory().setItem(2, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.ENDER_PEARL, 8));
                for (String atom : new String[]{"pearlThrow", "aim", "quickSwap", "windThrow"}) u.habits.profile().override("tier." + atom, 3);
                pearlsAt[0] = p.getStats().getValue(net.minecraft.stats.Stats.ITEM_USED.get(net.minecraft.world.item.Items.ENDER_PEARL));
                foeHp[0] = e.getHealth();
                t0[0] = ctx.getTick();
                armed[0] = true;
                return;
            }
            long t = ctx.getTick() - t0[0];
            Vec3 rel = ctx.relativeVec(p.position());
            int thrown = p.getStats().getValue(net.minecraft.stats.Stats.ITEM_USED.get(net.minecraft.world.item.Items.ENDER_PEARL)) - pearlsAt[0];
            if (t % 40 == 0) log("%s t%d at %s target %d seen %s thrown %d lift %s chase %s mode %s foeHp %.0f", tag, t, rel, u.targeting.current(), u.targetSeen(), thrown,
                    u.shadow.mace.lift.state(), u.shadow.snap.lift.chase, MacePack.modeOf(p.getUUID()), e.getHealth());
            boolean across = rel.x >= 32.5 && Math.abs(rel.y - 10) < 0.3 && p.onGround();
            if (across && crossAt[0] < 0) crossAt[0] = t;
            if (crossAt[0] >= 0 && hitAt[0] < 0 && e.getHealth() < foeHp[0]) hitAt[0] = t;
            if (crossAt[0] >= 0 && (mace ? hitAt[0] >= 0 : t - crossAt[0] >= 20)) {
                log("%s crossed at t %d, hit at t %d, pearls thrown %d, foe dist %.1f", tag, crossAt[0], hitAt[0], thrown, p.distanceTo(e));
                ctx.assertTrue(thrown >= 1, "it crossed by pearl: thrown " + thrown);
                ctx.assertTrue(mace || p.distanceTo(e) < 12, "it keeps chasing on the far bank: " + p.distanceTo(e));
                killFoe(server);
                finish(ctx);
                return;
            }
            if (t >= 800) {
                killFoe(server);
                throw error(ctx, "%s: %s in 800 ticks (at %s, thrown %d, crossed %d, lift %s)", tag, crossAt[0] < 0 ? "did not cross" : "did not hit after crossing",
                        rel, thrown, crossAt[0], u.shadow.mace.lift.state());
            }
        });
    }
}
