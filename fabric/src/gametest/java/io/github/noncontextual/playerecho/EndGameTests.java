package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.ui.StrikeInteractions;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderClick;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.unit.DragonStance;
import io.github.noncontextual.playerecho.unit.ElytraNet;
import io.github.noncontextual.playerecho.unit.EndRing;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.dev.DescendLog;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.mech.VoidZones;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.enderdragon.phases.EnderDragonPhase;
import net.minecraft.world.entity.monster.EnderMan;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/** 0.8.2 末地（作者 10-30）：虚空自救（AC-END-1..5）、图腾锁龙与打龙（AC-END-6 / 7）、中立生物（AC-END-8） */
public class EndGameTests {
    /**
     * 平台 x 3..7、z 13..17，顶面相对 y 70；底部（等价虚空）相对 y 5，坑底石头相对 y 0。结构 void 高 80 格（sky 只有 34，顶上是测试框架的屏障，
     * 平台下只剩 26 格，比末地主岛到虚空的落差（约 60 格）短得多：首版在 sky 里珍珠组的可解窗口只有 6 tick）
     */
    private static final int PLAT_TOP = 70, VOID_REL = 5;
    private static final Vec3 EDGE = new Vec3(7.7, PLAT_TOP, 15.5);

    private static void platform(GameTestHelper ctx) {
        for (int x = 3; x <= 7; x++) for (int z = 13; z <= 17; z++) ctx.setBlock(new BlockPos(x, PLAT_TOP - 1, z), Blocks.STONE);
    }

    /** 一组：rank、物品（格号 → 物品，null = 原 kit 不动）、习惯钉法、回合数 */
    private record Group(String name, TroopFixture rank, Map<Integer, ItemStack> items, Consumer<io.github.noncontextual.playerecho.brain.data.ResolvedProfile> habits, int trials) {}

    private static Map<Integer, ItemStack> items(Object... kv) {
        Map<Integer, ItemStack> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((Integer) kv[i], (ItemStack) kv[i + 1]);
        return m;
    }

    private static io.github.noncontextual.playerecho.brain.data.ResolvedProfile profile(ServerPlayer p) {
        MacePack h = MacePack.LIVE.get(p.getUUID());
        return h != null ? h.habits.profile() : NullArmy.soldier(p.getUUID()).habits.profile();
    }

    private static void giveKit(ServerPlayer p, Map<Integer, ItemStack> items) {
        if (items == null) return;
        var inv = p.getInventory();
        for (int i = 1; i < 36; i++) inv.setItem(i, ItemStack.EMPTY);
        items.forEach((k, v) -> inv.setItem(k, v.copy()));
        if (p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA) || p.getItemBySlot(EquipmentSlot.CHEST).isEmpty())
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
    }

    /** 回合结果 {成功, 用的做法, 首次判虚空离推出几 tick, 胸甲换回, 说明} */
    private record Trial(boolean ok, String method, long seenAfter, boolean chestBack, String why) {}

    /**
     * AC-END-4：平台边推出去（水平 1.5 背离平台、竖直 0.6），按组各若干回合；成功 = 200 tick 内脚着地在平台顶面且活着、期间没低于底部。
     * 组内单兵、组与组依次跑（同一时间场上只有一名兵）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_end_1", structure = "fakesoldiers-gametest:void", maxTicks = 24000)
    public void ac_end_1_void_rescue(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 8201);
        SoldierGameTests.bestBot();
        SoldierGameTests.arena(ctx, 80);
        // 计时（照报）：voidTargets 地形列扫描每次耗时；VOID_NOCACHE=1 是改前的每 tick 全扫
        java.util.List<Long> timing = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        io.github.noncontextual.playerecho.brain.mech.DescendProbe.VOID_TIMING = timing;
        platform(ctx);
        ServerLevel w = ctx.getLevel();
        AABB tb = ctx.getBounds().inflate(8, 0, 8);
        double bottom = ctx.absoluteVec(new Vec3(0, VOID_REL, 0)).y, top = ctx.absoluteVec(new Vec3(0, PLAT_TOP, 0)).y;
        VoidZones.Zone zone = VoidZones.add(w, tb.minX, tb.minZ, tb.maxX, tb.maxZ, bottom, 24000);
        // AI 助手 10-31 改判据：必过项测最高水平、个性取中位，不是放宽（原条文见 AC 附录 A）：档位钉 3 之外，转头的个体习惯钉在总体中位
        //（aim.speed 对数正态中位 1.0、aim.sensitivity 均匀 [0.30, 0.60] 中点 0.45；flake 专项：转头慢的兵 aim.speed 1.144 时珍珠组 26 / 30）
        Consumer<io.github.noncontextual.playerecho.brain.data.ResolvedProfile> t3 = h -> {
            for (String a : List.of("glide", "armorSwap", "pearlThrow", "aim")) h.override("tier." + a, 3);
            h.override("aim.speed", 1.0);
            h.override("aim.sensitivity", 0.45);
        };
        List<Group> groups = List.of(
                new Group("elytra", TroopFixture.SOLDIER, items(7, new ItemStack(Items.ELYTRA), 8, new ItemStack(Items.FIREWORK_ROCKET, 8)),
                        t3.andThen(h -> {h.override("voidRescue.unit.elytra", 1.0);h.override("voidRescue.unit.pearl", 0.0);h.override("voidRescue.disabled", "pearl");}), 6),
                new Group("commander", TroopFixture.COMMANDER, null,
                        t3.andThen(h -> {h.override("voidRescue.unit.elytra", 1.0);h.override("voidRescue.unit.pearl", 0.0);h.override("voidRescue.disabled", "pearl");}), 30),
                new Group("pearl", TroopFixture.SOLDIER, items(8, new ItemStack(Items.ENDER_PEARL, 8)),
                        t3.andThen(h -> {h.override("voidRescue.unit.elytra", 1.0);h.override("voidRescue.unit.pearl", 1.0);}), 30),
                new Group("elytraNoRockets", TroopFixture.SOLDIER, items(7, new ItemStack(Items.ELYTRA), 8, new ItemStack(Items.ENDER_PEARL, 8)),
                        t3.andThen(h -> {h.override("voidRescue.unit.elytra", 1.0);h.override("voidRescue.unit.pearl", 1.0);}), 6),
                new Group("control", TroopFixture.SOLDIER, items(), t3, 3));
        Map<String, List<Trial>> res = new HashMap<>();
        int[] g = {0}, trial = {-1};
        long[] spawnedAt = {-1}, at = {-1}, pushAt = {-1}, landedAt = {-1}, seenAt = {-1};
        int[] evFrom = {0}, waited = {0};
        ServerPlayer[] bot = {null};
        boolean[] done = {false};
        Vec3 push = ctx.absoluteVec(EDGE.add(1, 0, 0)).subtract(ctx.absoluteVec(EDGE)).normalize().scale(1.5);
        ctx.failIfEver(() -> {
            if (done[0]) return;
            try {
                long now = ctx.getTick();
                Group gr = groups.get(g[0]);
                if (bot[0] == null) {
                    if (spawnedAt[0] < 0) {
                        GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted(("ac_end_1" + gr.name).hashCode()))));
                        SoldierGameTests.spawn(ctx, new Vec3(5.5, PLAT_TOP, 15.5), -90f, gr.rank, null);
                        spawnedAt[0] = now;
                        return;
                    }
                    if ((bot[0] = SoldierGameTests.unit(ctx)) == null) {
                        if (now - spawnedAt[0] > 200) throw SoldierGameTests.error(ctx, "AC-END-4 %s: unit did not join", gr.name);
                        return;
                    }
                    SoldierGameTests.dropSavedPearls(bot[0]);
                    gr.habits.accept(profile(bot[0]));
                    // 照报本兵抽到、测试没钉的转头习惯（档位钉 3；不同种子的兵差在这里）
                    var hp = profile(bot[0]);
                    SoldierGameTests.log("AC-END-4 %s soldier %s: aim.speed %.3f aim.sensitivity %.3f tier.aim %.1f tier.pearlThrow %.1f", gr.name, bot[0].getName().getString(),
                            hp.num("aim.speed", 1), hp.num("aim.sensitivity", Double.NaN), hp.num("tier.aim", Double.NaN), hp.num("tier.pearlThrow", Double.NaN));
                    BotInput.of(bot[0]).aim = null;
                    trial[0] = -1;
                    at[0] = -1;
                }
                ServerPlayer p = bot[0];
                if (now - spawnedAt[0] < 40) return;
                if (at[0] >= 0) {
                    if (now < at[0] + 20) {
                        // 传送后放着它自己落定 10 tick（一直清速度的话 move 位移为 0、着地标志不更新）
                        if (now < at[0] + 10) p.setDeltaMovement(Vec3.ZERO);
                        if (now == at[0] + 9) {
                            Vec3 e = ctx.absoluteVec(EDGE);
                            p.teleportTo(w, e.x, e.y, e.z, java.util.Set.of(), -90f, 0f, false);
                            p.fallDistance = 0;
                        }
                        return;
                    }
                    if (now == at[0] + 20 && !descend(p).startsWith("IDLE") && waited[0]++ < 200) {
                        // 上一回合没救回来（测试把它拉回平台）时 Descend 还在收尾（换回胸甲等）：等它回到 IDLE 再推，最多 200 tick
                        at[0]++;
                        return;
                    }
                    if (now == at[0] + 20) {
                        // 事件表封顶 10,000 条（满了以后 size 不再变）：一次只有一名兵，推之前清空
                        DescendLog.EVENTS.clear();
                        evFrom[0] = 0;
                        if (trial[0] == 0) {
                            BlockPos c = ctx.absolutePos(new BlockPos(5, PLAT_TOP, 15));
                            SoldierGameTests.log("AC-END-4 %s fixture: bot %s, platform centre column top %d (abs %s), floor column top %d, void line %.1f, platform top %.1f",
                                    gr.name, ctx.relativeVec(p.position()), w.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, c.getX(), c.getZ()), c,
                                    w.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, c.getX() + 12, c.getZ()), bottom, top);
                        }
                        p.setDeltaMovement(push.x, 0.6, push.z);
                        p.needsSync = true;
                        pushAt[0] = now;
                        landedAt[0] = seenAt[0] = -1;
                        return;
                    }
                    if (trial[0] <= 1 && now - pushAt[0] <= 8) {
                        var sd = descendView(p);
                        if (sd != null) SoldierGameTests.log("AC-END-4 %s +%d: rel %s v %s voidFall %s ticks %d safeAt %s pearl %s", gr.name, now - pushAt[0], ctx.relativeVec(p.position()), p.getDeltaMovement(),
                                sd.voidFall, sd.voidTicks, sd.safeAt == null ? null : ctx.relativeVec(new Vec3(sd.safeAt.x(), sd.safeAt.y(), sd.safeAt.z())), sd.voidPearl);
                        SoldierGameTests.log("AC-END-4 %s +%d: descend %s ground %s block above %s", gr.name, now - pushAt[0], descend(p), p.onGround(),
                                w.getBlockState(ctx.absolutePos(new BlockPos(5, 80, 15))).getBlock());
                    }
                    if (gr.name.equals("pearl")) {
                        double[] a = voidAim(p);
                        if (a != null && a[0] >= now - 1) {
                            Vec3 eye = p.getEyePosition(), aimAt = new Vec3(a[8], a[9], a[10]), dd = aimAt.subtract(eye);
                            BotInput in = BotInput.of(p);
                            SoldierGameTests.log("AIMTRACE trial %d +%d: want %.1f/%.1f snap %.1f/%.1f server %.1f/%.1f input %.1f/%.1f look %s | snapEye-serverEye %.2f,%.2f,%.2f | face-from-server-eye %.1f/%.1f solved %s moving %s",
                                    trial[0], now - pushAt[0], a[1], a[2], a[3], a[4], p.getYRot(), p.getXRot(), in.yaw, in.pitch, in.look,
                                    a[5] - eye.x, a[6] - eye.y, a[7] - eye.z, Math.toDegrees(Math.atan2(-dd.x, dd.z)), -Math.toDegrees(Math.atan2(dd.y, Math.hypot(dd.x, dd.z))),
                                    a[11] > 0, in.aim == null ? "-" : in.aim.moving());
                        }
                    }
                    List<String> ev = events(p, evFrom[0]);
                    if (seenAt[0] < 0 && ev.stream().anyMatch(x -> x.startsWith("void seen"))) seenAt[0] = now;
                    String method = "-";
                    for (String x : ev) if (x.startsWith("void elytra") || x.startsWith("void pearl ") || x.equals("void none")) method = x.split(" ")[1];
                    String why = null;
                    boolean ok = false;
                    if (p.getY() < bottom) why = String.format(Locale.ROOT, "fell below the void line (y+%.1f)", p.getY() - bottom);
                    else if (!p.isAlive() || p.getHealth() <= 0) why = "died";
                    else if (p.onGround() && now - pushAt[0] > 3 && p.getY() >= top - 0.5) {
                        // 在平台上连续站住才算（落上去又滑下去、再飞回来的那次不算前一次）
                        if (landedAt[0] < 0) landedAt[0] = now;
                        boolean chest = !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA);
                        if (chest && now - landedAt[0] >= 10 || now - landedAt[0] > 60) {
                            ok = true;
                            why = "landed hp " + String.format(Locale.ROOT, "%.1f", p.getHealth());
                        }
                    } else if (!p.onGround() || p.getY() < top - 0.5) landedAt[0] = -1;
                    if (why == null && now - pushAt[0] > 300) why = String.format(Locale.ROOT, "timeout at y+%.1f ground %s", p.getY() - top, p.onGround());
                    if (why == null) return;
                    boolean chest = !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA);
                    Trial tr = new Trial(ok, method, seenAt[0] < 0 ? -1 : seenAt[0] - pushAt[0], chest, why);
                    res.computeIfAbsent(gr.name, k -> new ArrayList<>()).add(tr);
                    SoldierGameTests.log("AC-END-4 %s trial %d: %s method %s, void seen +%d, chest back %s, %d ticks; events %s", gr.name, trial[0], tr.ok ? "OK" : "FAIL",
                            tr.method, tr.seenAfter, tr.chestBack, now - pushAt[0], ev.size() > 40 ? ev.subList(0, 40) + "…" : ev);
                    SoldierGameTests.log("AC-END-4 %s trial %d: %s", gr.name, trial[0], why);
                    at[0] = -1;
                }
                trial[0]++;
                if (trial[0] >= gr.trials) {
                    Dismissal.dismissWhere(w.getServer(), q -> q.level() == w);
                    bot[0] = null;
                    spawnedAt[0] = -1;
                    if (++g[0] < groups.size()) return;
                    done[0] = true;
                    VoidZones.remove(zone);
                    io.github.noncontextual.playerecho.brain.mech.DescendProbe.VOID_TIMING = null;
                    java.util.List<Long> ts = new java.util.ArrayList<>(timing);
                    java.util.Collections.sort(ts);
                    SoldierGameTests.log("AC-END-1 voidTargets column scan: n=%d median %.3f ms max %.3f ms (nocache=%s)", ts.size(),
                            ts.isEmpty() ? 0 : ts.get(ts.size() / 2) / 1e6, ts.isEmpty() ? 0 : ts.get(ts.size() - 1) / 1e6, System.getenv("VOID_NOCACHE") != null);
                    check(ctx, res);
                    SoldierGameTests.finish(ctx);
                    return;
                }
                Vec3 s0 = ctx.absoluteVec(new Vec3(5.5, PLAT_TOP, 15.5));
                p.teleportTo(w, s0.x, s0.y, s0.z, java.util.Set.of(), -90f, 0f, false);
                p.setDeltaMovement(Vec3.ZERO);
                p.fallDistance = 0;
                p.setHealth(p.getMaxHealth());
                giveKit(p, gr.items);
                at[0] = now;
                waited[0] = 0;
            } catch (RuntimeException | AssertionError e) {
                done[0] = true;
                VoidZones.remove(zone);
                throw e;
            }
        });
    }

    private static void check(GameTestHelper ctx, Map<String, List<Trial>> res) {
        StringBuilder sum = new StringBuilder();
        for (var e : res.entrySet()) {
            long ok = e.getValue().stream().filter(Trial::ok).count();
            Map<String, Integer> m = new HashMap<>();
            for (Trial t : e.getValue()) m.merge(t.method, 1, Integer::sum);
            sum.append(String.format(Locale.ROOT, " %s %d/%d methods %s seen %s;", e.getKey(), ok, e.getValue().size(), m,
                    e.getValue().stream().map(t -> String.valueOf(t.seenAfter)).toList()));
        }
        SoldierGameTests.log("AC-END-4 summary:%s", sum);
        List<String> fails = new ArrayList<>();
        need(res, "elytra", 5, fails);
        long chest = res.getOrDefault("elytra", List.of()).stream().filter(t -> t.ok && t.chestBack).count();
        long okE = res.getOrDefault("elytra", List.of()).stream().filter(Trial::ok).count();
        if (chest < okE) fails.add("elytra: chestplate not restored in " + (okE - chest) + " landings");
        // AI 助手 10-31 改判据，不是放宽（协调者 10-31，门审计 2 第 2 项；原条文见 AC 附录 A）：指挥官组 4 回合 ≥ 3、珍珠组 6 回合 ≥ 5
        // 改为各 30 回合，成功份额点估计 ≥ 原线比例 3 / 4、5 / 6（≥ 23 / 30、≥ 25 / 30，SoldierGameTests.lineNeed）
        need(res, "commander", SoldierGameTests.lineNeed(3.0 / 4, 30), fails);
        need(res, "pearl", SoldierGameTests.lineNeed(5.0 / 6, 30), fails);
        long pearlPick = res.getOrDefault("elytraNoRockets", List.of()).stream().filter(t -> t.method.equals("pearl")).count();
        if (pearlPick < 6) fails.add("elytraNoRockets: chose pearl " + pearlPick + "/6");
        long fell = res.getOrDefault("control", List.of()).stream().filter(t -> t.why.startsWith("fell")).count();
        if (fell < 3) fails.add("control: fell " + fell + "/3");
        if (!fails.isEmpty()) throw SoldierGameTests.error(ctx, "AC-END-4: %s", String.join("; ", fails));
    }

    private static void need(Map<String, List<Trial>> res, String g, int min, List<String> fails) {
        long ok = res.getOrDefault(g, List.of()).stream().filter(Trial::ok).count();
        if (ok < min) fails.add(g + " " + ok + "/" + res.getOrDefault(g, List.of()).size() + " (line " + min + ")");
    }

    private static double[] voidAim(ServerPlayer p) {
        MacePack h = MacePack.LIVE.get(p.getUUID());
        if (h != null) return h.descend == null ? null : h.descend.voidCrossing.voidAimDebug;
        BotUnit u = NullArmy.unitOf(p);
        return u == null || BrainProbe.of(u).legacy("shadow",Soldier.class) == null || BrainProbe.of(u).legacy("shadow.descend",io.github.noncontextual.playerecho.brain.skill.mobility.Descend.class) == null ? null : BrainProbe.of(u).legacy("shadow.descend.voidCrossing.voidAimDebug",double[].class);
    }

    private static String descend(ServerPlayer p) {
        MacePack h = MacePack.LIVE.get(p.getUUID());
        if (h != null) return h.descend == null ? "-" : h.descend.voidState();
        BotUnit u = NullArmy.unitOf(p);
        return u == null || BrainProbe.of(u).legacy("shadow",Soldier.class) == null || BrainProbe.of(u).legacy("shadow.descend",io.github.noncontextual.playerecho.brain.skill.mobility.Descend.class) == null ? "-" : BrainProbe.of(u).legacy("shadow.descend.voidState()",String.class);
    }

    private static io.github.noncontextual.playerecho.brain.core.DescendView descendView(ServerPlayer p) {
        MacePack h = MacePack.LIVE.get(p.getUUID());
        if (h != null) return h.snap == null ? null : h.snap.descend;
        BotUnit u = NullArmy.unitOf(p);
        return u == null || BrainProbe.of(u).legacy("shadow",Soldier.class) == null || BrainProbe.of(u).legacy("shadow.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class) == null ? null : BrainProbe.of(u).legacy("shadow.snap.descend",io.github.noncontextual.playerecho.brain.core.DescendView.class);
    }

    private static List<String> events(ServerPlayer p, int from) {
        String n = p.getName().getString();
        return DescendLog.EVENTS.subList(Math.min(from, DescendLog.EVENTS.size()), DescendLog.EVENTS.size()).stream()
                .filter(e -> e.bot().equals(n)).map(DescendLog.Event::what).toList();
    }

    // ---------------- AC-END-6 / 7：图腾锁龙、兵打得到龙 ----------------

    /**
     * 龙（阶段 HOVER，悬停不动；mob_griefing 关，不拆场地）身体底面在地面上 0.5 格。夹具每 tick 把龙的 hurtTime 设成 10：原版 hurtTime = 0 时
     * 翅膀会把附近的实体整个甩飞（launchLivingEntities，不分阶段），场地装不下；这里只验锁定与命中，扫飞由 AC-END-4 管
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_end_6", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1500)
    public void ac_end_6_dragon_lock(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 8206);
        SoldierGameTests.arena(ctx, 16);
        MinecraftServer server = ctx.getLevel().getServer();
        String name = "gt_end6";
        CritFixGameTests.spawn(ctx, name, new Vec3(6.5, 1, 6.5), 0);
        EnderDragon[] dragon = {null};
        int[] stage = {0};
        long[] mark = {0};
        float[] hp = {0};
        List<Float> drops = new ArrayList<>();
        ctx.failIfEver(() -> {
            if (stage[0] < 0) return;
            ServerPlayer p = server.getPlayerList().getPlayerByName(name);
            if (p == null || p.tickCount < 2) return;
            long now = ctx.getTick();
            try {
                if (dragon[0] != null) dragon[0].hurtTime = 10;
                switch (stage[0]) {
                    case 0 -> {
                        p.getInventory().clearContent();
                        var claim = Tokens.claim(p, LeaderArmy.nul(), true, false);
                        ctx.assertTrue(claim.done(), "AC-END-6: claim NULL token: " + claim.line());
                        p.setItemInHand(InteractionHand.MAIN_HAND, claim.token());
                        ctx.assertTrue(ArmyFixtures.isValid(p.getMainHandItem()), "AC-END-6: equipped token must be valid");
                        EnderDragon d = ctx.spawn(EntityType.ENDER_DRAGON, new Vec3(30.5, 1.5, 30.5));
                        d.getPhaseManager().setPhase(EnderDragonPhase.HOVERING);
                        d.setSilent(true);
                        dragon[0] = d;
                        stage[0] = 1;
                        mark[0] = now;
                    }
                    case 1 -> {
                        if (now - mark[0] < 10) return;
                        EnderDragon d = dragon[0];
                        StringBuilder parts = new StringBuilder();
                        for (var part : d.getSubEntities()) parts.append(' ').append(part.name).append(ctx.relativeVec(part.getBoundingBox().getCenter()));
                        SoldierGameTests.log("AC-END-6 dragon at %s parts%s", ctx.relativeVec(d.position()), parts);
                        // ① 攻击包那条：左键打到的是部件
                        var head = d.head;
                        // leader_commands §11 ④：锁定改为攻击指令；判据改为"对龙本体下了攻击"（AI 助手 10-31 改判据，不是放宽，原判据见 AC 附录 A）
                        // 11-02 起世界里的左键只在面板下了指令之后才有意义（LeaderClick.context 空）：同面板「攻击 → 全部编队」先进选目标状态
                        LeaderClick.beginPick(p, "entity", "attack", LeaderArmy.ROOT_KEYED, "all", "全部", java.util.List.of());
                        var r = StrikeInteractions.onAttackEntity(p, p.level(), InteractionHand.MAIN_HAND, head, null);
                        ctx.assertTrue(r == net.minecraft.world.InteractionResult.FAIL, "AC-END-6: attack on a dragon part was not handled: " + r);
                        ctx.assertTrue(LeaderArmy.nul().attacking(d.getUUID()), "AC-END-6: the attack order is not on the dragon " + d.getUUID());
                        ctx.assertTrue(d.getHealth() == d.getMaxHealth(), "AC-END-6: the click damaged the dragon");
                        // 潜行左键 = 取消（结束攻击，回退）；同一手势之后的包不再分类，下一手势隔 > 4 tick
                        stage[0] = 14;
                        mark[0] = now;
                    }
                    case 14 -> {
                        if (now - mark[0] < 6) return;
                        // 11-02 起结束攻击走面板 / 命令（世界里的潜行左键只取消选点）：同面板「攻击 → 结束」
                        CritFixGameTests.command(ctx, "playerecho dev as null army order attack end");
                        ctx.assertTrue(!LeaderArmy.nul().attacking(dragon[0].getUUID()), "AC-END-6: ending the attack did not end it");
                        stage[0] = 15;
                        mark[0] = now;
                    }
                    case 15 -> {
                        if (now - mark[0] < 6) return;
                        EnderDragon d = dragon[0];
                        Vec3 body = null;
                        for (var part : d.getSubEntities()) if (part.name.equals("body")) body = part.getBoundingBox().getCenter();
                        p.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, body);
                        LeaderClick.beginPick(p, "entity", "attack", LeaderArmy.ROOT_KEYED, "all", "全部", java.util.List.of());
                        p.connection.handleAnimate(new net.minecraft.network.protocol.game.ServerboundSwingPacket(InteractionHand.MAIN_HAND));
                        ctx.assertTrue(LeaderArmy.nul().attacking(d.getUUID()), "AC-END-6: sight click did not order an attack on the dragon");
                        // 后面的 AC-END-7 只看兵打不打得到龙：结束攻击，改用开发者的追猎直接设
                        for (Squad sq : LeaderArmy.nul().squads) LeaderArmy.nul().revert(server, sq);
                        SoldierGameTests.log("AC-END-6: attack-packet lock and sight lock (%.0f blocks) both resolve to the dragon", Math.sqrt(p.distanceToSqr(d)));
                        for (int i = 0; i < 3; i++) SoldierGameTests.spawn(ctx, new Vec3(8.5 + i, 1, 6.5), 0f, TroopFixture.SOLDIER, p.getUUID());
                        stage[0] = 2;
                        mark[0] = now;
                    }
                    case 2 -> {
                        if (NullArmy.soldiers().size() < 3) {
                            ctx.assertTrue(now - mark[0] < 200, "AC-END-7: soldiers did not join");
                            return;
                        }
                        // AC-END-7 只看可达性：追猎直接设（开发者路径，leader_commands §7），不经攻击指令的发现过程
                        for (BotUnit u : NullArmy.soldiers()) u.command.hunt(dragon[0].getUUID());
                        hp[0] = dragon[0].getHealth();
                        stage[0] = 3;
                        mark[0] = now;
                    }
                    case 3 -> {
                        EnderDragon d = dragon[0];
                        if (d.getHealth() < hp[0]) {
                            drops.add(hp[0] - d.getHealth());
                            hp[0] = d.getHealth();
                        }
                        if (now - mark[0] < 600) return;
                        List<String> where = new ArrayList<>();
                        for (BotUnit u : NullArmy.soldiers()) where.add(u.target == d ? "dragon" : String.valueOf(u.target));
                        long headHits = drops.stream().filter(x -> x > 4).count();
                        SoldierGameTests.log("AC-END-7: %d hits on the dragon in 600 ticks (drops %s; > 4 hp = head %d), soldier targets %s, hp %.1f",
                                drops.size(), drops, headHits, where, d.getHealth());
                        ctx.assertTrue(!drops.isEmpty(), "AC-END-7: no soldier hit the hovering dragon in 600 ticks; targets " + where);
                        stage[0] = -1;
                        d.discard();
                        io.github.noncontextual.playerecho.army.GtArmies.releaseHolder(p.getUUID());
                        CritFixGameTests.kill(ctx, name);
                        SoldierGameTests.finish(ctx);
                    }
                    default -> {}
                }
            } catch (RuntimeException | AssertionError e) {
                stage[0] = -1;
                if (dragon[0] != null) dragon[0].discard();
                io.github.noncontextual.playerecho.army.GtArmies.releaseHolder(p.getUUID());
                CritFixGameTests.kill(ctx, name);
                throw e;
            }
        });
    }

    // ---------------- AC-END-8：中立生物 ----------------

    /** 末影人（无 AI：不会被看激怒、不会瞬移）在 3 名士兵旁边：没生气 300 tick 0 命中；对其中一名生气后 300 tick 内被打中 */
    @GameTest(environment = "fakesoldiers-gametest:ac_end_8", structure = "fakesoldiers-gametest:arena", maxTicks = 1200)
    public void ac_end_8_neutral_enderman(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 8208);
        SoldierGameTests.arena(ctx, 6);
        EnderMan ender = ctx.spawn(EntityType.ENDERMAN, new Vec3(14.5, 1, 12.5));
        ender.setNoAi(true);
        ender.setPersistenceRequired();
        ender.setSilent(true);
        ender.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
        ender.setHealth(1024f);
        for (int i = 0; i < 3; i++) SoldierGameTests.spawn(ctx, new Vec3(8.5, 1, 10.5 + 2 * i), -90f, TroopFixture.SOLDIER, null);
        int[] stage = {0};
        long[] mark = {-1};
        int[] targeted = {0};
        ctx.failIfEver(() -> {
            if (stage[0] < 0) return;
            long now = ctx.getTick();
            var us = SoldierGameTests.units(ctx);
            if (us.size() < 3) {
                if (now > 200) throw SoldierGameTests.error(ctx, "AC-END-8: soldiers did not join");
                return;
            }
            if (mark[0] < 0) mark[0] = now;
            long t = now - mark[0];
            if (stage[0] == 0) {
                for (ServerPlayer q : us) if (NullArmy.unitOf(q).target == ender) targeted[0]++;
                if (t < 300) return;
                SoldierGameTests.log("AC-END-8 calm: hp %.0f / 1024, soldier-ticks targeting it %d", ender.getHealth(), targeted[0]);
                ctx.assertTrue(ender.getHealth() >= 1024f && targeted[0] == 0, "AC-END-8: calm enderman was attacked (hp " + ender.getHealth() + ", targeted " + targeted[0] + ")");
                ServerPlayer victim = us.get(0);
                ender.setPersistentAngerTarget(net.minecraft.world.entity.EntityReference.of(victim));
                ender.setTimeToRemainAngry(1200);
                ender.setTarget(victim);
                stage[0] = 1;
                mark[0] = now;
                return;
            }
            if (ender.getHealth() < 1024f) {
                SoldierGameTests.log("AC-END-8 angry: hit after %d ticks (hp %.0f)", t, ender.getHealth());
                stage[0] = -1;
                ender.discard();
                SoldierGameTests.finish(ctx);
                return;
            }
            if (t > 300) {
                stage[0] = -1;
                ender.discard();
                throw SoldierGameTests.error(ctx, "AC-END-8: angry enderman not hit within 300 ticks");
            }
        });
    }

    // ---------------- AC-END-14：记得的落脚点（end_campaign §2.3） ----------------

    /**
     * 结构 arena_open（80 × 64 × 80，测试框四周是屏障，放兵的点要在框内：void 结构只有 32 宽，首版放在框外，兵飞回时撞上框的屏障墙摔死）。
     * 平台 x 3..7、z 13..17，顶面相对 y 50；放兵的点：平台中心往 +x 42 格的虚空上方，比平台顶高 10 格；底部（等价虚空）相对 y 15，比平台低 35 格
     */
    private static final double FAR_DX = 42, FAR_ABOVE = 10;
    private static final int MEM_TOP = 50, MEM_VOID_REL = 15, MEM_TRIALS = 10;

    /**
     * AC-END-14：兵在平台上站 60 tick（记下落脚点），被放到离平台 42 格外的虚空上方（24 格扫描看不到平台）、速度清零下坠，身上快捷栏鞘翅 + 8 发烟花、
     * 胸甲穿着、没有珍珠。档 3 / 2 / 1 各 10 回合（tier.glide / armorSwap / aim 钉这一档，其余取"最好的兵"的中心习惯）。成功 = 放下后 400 tick 内
     * 脚在平台顶面连续着地 ≥ 10 tick、活着、期间没低于底部。线（AI 助手代定）：档 3 ≥ 9 / 10、档 2 ≥ 7 / 10、档 1 ≥ 4 / 10；照报每档用到记得的落脚点的回合数
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_end_14", structure = "fakesoldiers-gametest:arena_open", maxTicks = 24000)
    public void ac_end_14_remembered_foothold(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 8214);
        SoldierGameTests.bestBot();
        SoldierGameTests.arena(ctx, 64);
        for (int x = 3; x <= 7; x++) for (int z = 13; z <= 17; z++) ctx.setBlock(new BlockPos(x, MEM_TOP - 1, z), Blocks.STONE);
        ServerLevel w = ctx.getLevel();
        AABB tb = ctx.getBounds();
        double bottom = ctx.absoluteVec(new Vec3(0, MEM_VOID_REL, 0)).y, top = ctx.absoluteVec(new Vec3(0, MEM_TOP, 0)).y;
        VoidZones.Zone zone = VoidZones.add(w, tb.minX, tb.minZ, tb.maxX, tb.maxZ, bottom, 24000);
        int[] tiers = {3, 2, 1};
        int[] need = {9, 7, 4};
        int[] ok = new int[3], memUsed = new int[3], edges = new int[3], hurt = new int[3];
        List<String> lines = new ArrayList<>();
        int[] g = {0}, trial = {0}, stage = {0};
        long[] mark = {-1}, landedAt = {-1};
        boolean[] done = {false}, sawMemory = {false}, respawn = {false};
        int[] deaths = new int[3];
        ServerPlayer[] bot = {null};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            try {
                long now = ctx.getTick();
                int t = tiers[g[0]];
                if (bot[0] == null) {
                    if (mark[0] < 0) {
                        GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted(("ac_end_14_t" + t).hashCode()))));
                        SoldierGameTests.spawn(ctx, new Vec3(5.5, MEM_TOP, 15.5), -90f, TroopFixture.SOLDIER, null);
                        mark[0] = now;
                        return;
                    }
                    if ((bot[0] = SoldierGameTests.unit(ctx)) == null) {
                        if (now - mark[0] > 200) throw SoldierGameTests.error(ctx, "AC-END-14 tier %d: unit did not join", t);
                        return;
                    }
                    SoldierGameTests.dropSavedPearls(bot[0]);
                    var h = profile(bot[0]);
                    for (String a : List.of("glide", "armorSwap", "aim")) h.override("tier." + a, t);
                    h.override("aim.speed", 1.0);
                    h.override("aim.sensitivity", 0.45);
                    h.override("voidRescue.unit.elytra", 1.0);
                    h.override("voidRescue.unit.pearl", 0.0);
                    h.override("voidRescue.disabled", "pearl");
                    BotInput.of(bot[0]).aim = null;
                    if (!respawn[0]) trial[0] = 0;
                    respawn[0] = false;
                    stage[0] = 0;
                }
                ServerPlayer p = bot[0];
                switch (stage[0]) {
                    case 0 -> {
                        // 回到平台：放好东西、站 60 tick（Descend 上一回合的收尾也在这段做完）
                        Vec3 s0 = ctx.absoluteVec(new Vec3(5.5, MEM_TOP, 15.5));
                        p.teleportTo(w, s0.x, s0.y, s0.z, java.util.Set.of(), -90f, 0f, false);
                        p.setDeltaMovement(Vec3.ZERO);
                        p.fallDistance = 0;
                        p.setHealth(p.getMaxHealth());
                        giveKit(p, items(7, new ItemStack(Items.ELYTRA), 8, new ItemStack(Items.FIREWORK_ROCKET, 8)));
                        mark[0] = now;
                        stage[0] = 1;
                    }
                    case 1 -> {
                        if (now - mark[0] < 60 || !descend(p).startsWith("IDLE") && now - mark[0] < 260) return;
                        DescendLog.EVENTS.clear();
                        Vec3 far = ctx.absoluteVec(new Vec3(5.5 + FAR_DX, MEM_TOP + FAR_ABOVE, 15.5));
                        p.teleportTo(w, far.x, far.y, far.z, java.util.Set.of(), 90f, 0f, false);
                        p.setDeltaMovement(Vec3.ZERO);
                        p.needsSync = true;
                        p.fallDistance = 0;
                        mark[0] = now;
                        landedAt[0] = -1;
                        sawMemory[0] = false;
                        stage[0] = 2;
                    }
                    case 2 -> {
                        var sd = descendView(p);
                        if (sd != null && sd.safeMemory) sawMemory[0] = true;
                        Vec3 rel = ctx.relativeVec(p.position());
                        String why = null;
                        boolean success = false;
                        if (p.getY() < bottom) why = String.format(Locale.ROOT, "fell below the void line at rel %.1f %.1f", rel.x, rel.z);
                        else if (!p.isAlive() || p.getHealth() <= 0) why = "died";
                        else if (p.onGround() && now - mark[0] > 3 && Math.abs(p.getY() - top) < 0.5 && rel.x > 3 - 0.3 && rel.x < 8 + 0.3 && rel.z > 13 - 0.3 && rel.z < 18 + 0.3) {
                            // 站在平台上（碰撞箱压着平台顶面就算，含边上）；落点离边几格另照报
                            if (landedAt[0] < 0) landedAt[0] = now;
                            if (now - landedAt[0] >= 10) {
                                success = true;
                                boolean edge = rel.x < 4 || rel.x >= 7 || rel.z < 14 || rel.z >= 17;
                                if (edge) edges[g[0]]++;
                                if (p.getHealth() < p.getMaxHealth() - 0.5) hurt[g[0]]++;
                                why = String.format(Locale.ROOT, "landed at rel %.1f %.1f%s hp %.1f after %d ticks", rel.x, rel.z, edge ? " (edge)" : "", p.getHealth(), now - mark[0]);
                            }
                        } else landedAt[0] = -1;
                        if (why == null && now - mark[0] > 400) why = String.format(Locale.ROOT, "timeout at rel %.1f %.1f %.1f ground %s", rel.x, rel.y, rel.z, p.onGround());
                        if (why == null) return;
                        if (success) ok[g[0]]++;
                        if (sawMemory[0]) memUsed[g[0]]++;
                        List<String> ev = events(p, 0);
                        SoldierGameTests.log("AC-END-14 tier %d trial %d: %s, %s; memory goal %s; events %s", t, trial[0], success ? "OK" : "FAIL", why, sawMemory[0],
                                ev.size() > 12 ? ev.subList(0, 12) + "…" : ev);
                        stage[0] = 0;
                        // 死了（撞平台侧面）：这一回合记失败，同一档换一名兵接着跑剩下的回合
                        if (!p.isAlive()) {
                            deaths[g[0]]++;
                            Dismissal.dismissWhere(w.getServer(), q -> q.level() == w);
                            bot[0] = null;
                            mark[0] = -1;
                            respawn[0] = true;
                        }
                        if (++trial[0] < MEM_TRIALS) return;
                        lines.add(String.format(Locale.ROOT, "tier %d %d/%d (line %d, memory goal used %d, landed on an edge cell %d, landed hurt %d, died %d)", t, ok[g[0]], MEM_TRIALS, need[g[0]], memUsed[g[0]], edges[g[0]], hurt[g[0]], deaths[g[0]]));
                        Dismissal.dismissWhere(w.getServer(), q -> q.level() == w);
                        bot[0] = null;
                        mark[0] = -1;
                        // 上一档最后一回合死了时 respawn 还留着：不清的话下一档沿用 trial = 10，只跑 1 回合
                        respawn[0] = false;
                        if (++g[0] < tiers.length) return;
                        done[0] = true;
                        VoidZones.remove(zone);
                        SoldierGameTests.log("AC-END-14 summary: %s", String.join("; ", lines));
                        List<String> fails = new ArrayList<>();
                        for (int i = 0; i < tiers.length; i++) if (ok[i] < need[i]) fails.add("tier " + tiers[i] + " " + ok[i] + "/" + MEM_TRIALS + " (line " + need[i] + ")");
                        if (memUsed[0] == 0) fails.add("tier 3 never flew to a remembered foothold");
                        if (!fails.isEmpty()) throw SoldierGameTests.error(ctx, "AC-END-14: %s", String.join("; ", fails));
                        SoldierGameTests.finish(ctx);
                    }
                    default -> {}
                }
            } catch (RuntimeException | AssertionError e) {
                done[0] = true;
                VoidZones.remove(zone);
                throw e;
            }
        });
    }

    // ---------------- AC-END-15：龙扫过时碗内站位（end_campaign §2.4） ----------------

    /** 返回门：柱列相对 (40, 40)，碗底站立高度相对 y 20（碗底基岩 y 19、碗沿基岩 y 20、柱 y 20..23）；两条 1 宽的桥从碗沿往 ±x 伸 10 格；底部相对 y 5 */
    private static final int BOWL_X = 40, BOWL_Z = 40, BOWL_Y = 20, BOWL_VOID_REL = 5, BOWL_RUN = 600;

    private static void returnPortal(GameTestHelper ctx) {
        for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) {
            double r2 = dx * dx + dz * dz;
            BlockPos below = new BlockPos(BOWL_X + dx, BOWL_Y - 1, BOWL_Z + dz), at = below.above();
            if (r2 < 2.5 * 2.5) ctx.setBlock(below, Blocks.BEDROCK);
            else if (r2 < 3.5 * 3.5) {
                ctx.setBlock(below, Blocks.END_STONE);
                ctx.setBlock(at, Blocks.BEDROCK);
            }
        }
        for (int i = 0; i < 4; i++) ctx.setBlock(new BlockPos(BOWL_X, BOWL_Y + i, BOWL_Z), Blocks.BEDROCK);
        for (int i = 4; i <= 13; i++) {
            ctx.setBlock(new BlockPos(BOWL_X + i, BOWL_Y, BOWL_Z), Blocks.END_STONE);
            ctx.setBlock(new BlockPos(BOWL_X - i, BOWL_Y, BOWL_Z), Blocks.END_STONE);
        }
    }

    /**
     * AC-END-15（照报）：龙血量 1024，6 名士兵追猎它，起始 2 名在碗沿、4 名在桥上；掉到底部以下的放回桥头、每 tick 回满血。两个场景各先关 BowlRefuge 跑 600 tick
     * （改前）、再开着跑 600 tick：①栖息——龙钉在柱顶、阶段钉 SITTING_SCANNING；②冲撞——阶段钉 CHARGING_PLAYER，龙在桥与返回门上方
     * （碗底站立高度上 3.5 格）沿 x 来回飞（0.8 格 / tick，±24 格）。原版翅膀甩飞照常。照报碗内 / 碗沿 / 碗外兵-tick、甩飞、掉落、龙掉血、BowlRefuge 接管兵-tick。
     * 判据（AI 助手 11-01 改规则后）：栖息场景 BowlRefuge 不接管（接管兵-tick = 0）；冲撞场景改后碗沿 + 碗外占比低于改前
     */
    // 非必过（AI 助手 11-01）：BowlRefuge 默认关、待重做（end_campaign §2.4 状态行），重做时改回必过
    @GameTest(environment = "fakesoldiers-gametest:ac_end_15", structure = "fakesoldiers-gametest:arena_open", maxTicks = 6000, required = false)
    public void ac_end_15_bowl_refuge(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 8215);
        ServerLevel w = ctx.getLevel();
        returnPortal(ctx);
        AABB tb = ctx.getBounds().inflate(16, 0, 16);
        double bottom = ctx.absoluteVec(new Vec3(0, BOWL_VOID_REL, 0)).y;
        VoidZones.Zone zone = VoidZones.add(w, tb.minX, tb.minZ, tb.maxX, tb.maxZ, bottom, 6000);
        BlockPos origin = ctx.absolutePos(new BlockPos(BOWL_X, BOWL_Y, BOWL_Z));
        Vec3 perch = ctx.absoluteVec(new Vec3(BOWL_X + 0.5, BOWL_Y + 4, BOWL_Z + 0.5));
        Vec3[] starts = {new Vec3(BOWL_X + 3.5, BOWL_Y + 1, BOWL_Z + 1.5), new Vec3(BOWL_X - 2.5, BOWL_Y + 1, BOWL_Z - 0.5),
                new Vec3(BOWL_X + 6.5, BOWL_Y + 1, BOWL_Z + 0.5), new Vec3(BOWL_X + 9.5, BOWL_Y + 1, BOWL_Z + 0.5),
                new Vec3(BOWL_X - 5.5, BOWL_Y + 1, BOWL_Z + 0.5), new Vec3(BOWL_X - 8.5, BOWL_Y + 1, BOWL_Z + 0.5)};
        String[] names = {"perch off", "perch on", "charge off", "charge on"};
        EnderDragon[] dragon = {null};
        int[] run = {-1};
        long[] mark = {-1};
        double[] sweep = {-24, 0.8};
        // [run][碗内, 碗沿, 外侧, 甩飞, 掉落, 龙掉血 × 10, 接管]
        long[][] tally = new long[4][7];
        // 避难提交了移动之后，移动键实际归谁（unit-ticks，按档）：bowlRefuge = 真在走，其余 = 被别的技能拿走
        List<Map<String, Integer>> refugeMoveBy = new ArrayList<>();
        for (int r = 0; r < 4; r++) refugeMoveBy.add(new java.util.TreeMap<>());
        Map<java.util.UUID, Double> lastHv = new HashMap<>();
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            try {
                long now = ctx.getTick();
                if (dragon[0] != null && run[0] >= 0) {
                    EnderDragon d = dragon[0];
                    if (run[0] < 2) {
                        if (d.getPhaseManager().getCurrentPhase().getPhase() != EnderDragonPhase.SITTING_SCANNING) d.getPhaseManager().setPhase(EnderDragonPhase.SITTING_SCANNING);
                        d.snapTo(perch.x, perch.y, perch.z, d.getYRot(), 0f);
                        d.setDeltaMovement(Vec3.ZERO);
                    } else {
                        sweep[0] += sweep[1];
                        if (Math.abs(sweep[0]) > 24) sweep[1] = -sweep[1];
                        Vec3 at = ctx.absoluteVec(new Vec3(BOWL_X + 0.5 + sweep[0], BOWL_Y + 3.5, BOWL_Z + 0.5));
                        if (d.getPhaseManager().getCurrentPhase().getPhase() != EnderDragonPhase.CHARGING_PLAYER) d.getPhaseManager().setPhase(EnderDragonPhase.CHARGING_PLAYER);
                        d.getPhaseManager().getPhase(EnderDragonPhase.CHARGING_PLAYER).setTarget(at.add(Math.signum(sweep[1]) * 40, 0, 0));
                        // 龙模型的 yaw 朝飞行方向的反面：只影响部件位置
                        d.snapTo(at.x, at.y, at.z, sweep[1] > 0 ? 90f : -90f, 0f);
                        d.setDeltaMovement(sweep[1], 0, 0);
                    }
                }
                if (run[0] < 0) {
                    if (dragon[0] == null) {
                        EnderDragon d = ctx.spawn(EntityType.ENDER_DRAGON, new Vec3(BOWL_X + 0.5, BOWL_Y + 4, BOWL_Z + 0.5));
                        d.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                        d.setHealth(1024f);
                        d.setFightOrigin(origin);
                        d.getPhaseManager().setPhase(EnderDragonPhase.SITTING_SCANNING);
                        d.setSilent(true);
                        dragon[0] = d;
                        for (Vec3 st : starts) SoldierGameTests.spawn(ctx, st, 0f, TroopFixture.SOLDIER, null);
                        mark[0] = now;
                        return;
                    }
                    List<ServerPlayer> us = SoldierGameTests.units(ctx);
                    if (us.size() < starts.length) {
                        if (now - mark[0] > 200) throw SoldierGameTests.error(ctx, "AC-END-15: soldiers did not join (%d)", us.size());
                        return;
                    }
                    for (ServerPlayer q : us) NullArmy.unitOf(q).command.hunt(dragon[0].getUUID());
                    run[0] = 0;
                    io.github.noncontextual.playerecho.brain.skill.mobility.BowlRefuge.ENABLED = false;
                    mark[0] = now;
                    return;
                }
                List<ServerPlayer> us = SoldierGameTests.units(ctx);
                long[] tl = tally[run[0]];
                for (ServerPlayer q : us) {
                    if (!q.isAlive()) continue;
                    Vec3 rel = ctx.relativeVec(q.position());
                    double hd = Math.hypot(rel.x - (BOWL_X + 0.5), rel.z - (BOWL_Z + 0.5));
                    var hu = NullArmy.unitOf(q);
                    if (hu != null && BrainProbe.of(hu).legacy("shadow",Soldier.class) != null && BrainProbe.of(hu).legacy("shadow.bowl.active()",Boolean.class)) {
                        tl[6]++;
                        refugeMoveBy.get(run[0]).merge(String.valueOf(io.github.noncontextual.playerecho.input.BotInput.of(q).moveBy), 1, Integer::sum);
                    }
                    if (hd <= 2.5 && rel.y < BOWL_Y + 0.5) tl[0]++;
                    else if (hd <= 3.6) tl[1]++;
                    else tl[2]++;
                    double hv = Math.hypot(q.getDeltaMovement().x, q.getDeltaMovement().z), prev = lastHv.getOrDefault(q.getUUID(), 0.0);
                    if (prev < 0.5 && hv > 1.0) tl[3]++;
                    lastHv.put(q.getUUID(), hv);
                    if (q.getY() < bottom) {
                        tl[4]++;
                        Vec3 back = ctx.absoluteVec(new Vec3(BOWL_X + 12.5, BOWL_Y + 1, BOWL_Z + 0.5));
                        q.teleportTo(w, back.x, back.y, back.z, java.util.Set.of(), 90f, 0f, false);
                        q.setDeltaMovement(Vec3.ZERO);
                        q.fallDistance = 0;
                    }
                    q.setHealth(q.getMaxHealth());
                }
                tl[5] = (long) ((1024f - dragon[0].getHealth()) * 10);
                if (now - mark[0] < BOWL_RUN) return;
                SoldierGameTests.log("AC-END-15 %s: unit-ticks bowl %d rim %d outside %d, launches %d, void falls %d, dragon damage %.1f, refuge-active unit-ticks %d, move keys while active %s",
                        names[run[0]], tl[0], tl[1], tl[2], tl[3], tl[4], tl[5] / 10.0, tl[6], refugeMoveBy.get(run[0]));
                if (++run[0] < 4) {
                    io.github.noncontextual.playerecho.brain.skill.mobility.BowlRefuge.ENABLED = run[0] % 2 == 1;
                    for (int i = 0; i < us.size(); i++) {
                        ServerPlayer q = us.get(i);
                        Vec3 st = ctx.absoluteVec(starts[i % starts.length]);
                        q.teleportTo(w, st.x, st.y, st.z, java.util.Set.of(), 0f, 0f, false);
                        q.setDeltaMovement(Vec3.ZERO);
                    }
                    dragon[0].setHealth(1024f);
                    sweep[0] = -24;
                    sweep[1] = 0.8;
                    mark[0] = now;
                    return;
                }
                done[0] = true;
                double[] share = new double[4];
                StringBuilder sum = new StringBuilder();
                for (int r = 0; r < 4; r++) {
                    long[] x = tally[r];
                    long all = x[0] + x[1] + x[2];
                    share[r] = all == 0 ? 0 : (x[1] + x[2]) / (double) all;
                    sum.append(String.format(Locale.ROOT, " %s share %.3f dmg %.1f falls %d launches %d active %d;", names[r], share[r], x[5] / 10.0, x[4], x[3], x[6]));
                }
                SoldierGameTests.log("AC-END-15 summary:%s", sum);
                io.github.noncontextual.playerecho.brain.skill.mobility.BowlRefuge.ENABLED = true;
                VoidZones.remove(zone);
                dragon[0].discard();
                List<String> fails = new ArrayList<>();
                if (tally[1][6] > 0) fails.add("refuge took over " + tally[1][6] + " unit-ticks while the dragon perched");
                if (share[3] >= share[2]) fails.add(String.format(Locale.ROOT, "charge: rim+outside share did not drop (off %.3f, on %.3f)", share[2], share[3]));
                if (!fails.isEmpty()) throw SoldierGameTests.error(ctx, "AC-END-15: %s", String.join("; ", fails));
                SoldierGameTests.finish(ctx);
            } catch (RuntimeException | AssertionError e) {
                done[0] = true;
                io.github.noncontextual.playerecho.brain.skill.mobility.BowlRefuge.ENABLED = true;
                VoidZones.remove(zone);
                if (dragon[0] != null) dragon[0].discard();
                throw e;
            }
        });
    }

    /**
     * AC-HOTBAR-1 ②的末地场景（MACE.md §4.11b，照报）：返回门（碗底高 20 格、碗沿高一格、中柱）架在 20 格高处，首领钉在碗底中柱旁，
     * 6 名持锤指挥官从地面 10–13 格外跟随。600 tick 后照报每名的做法、用时、落空次数与是否报了到不了；不设线
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_hotbar_1_end", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000, required = false)
    public void ac_hotbar_1_end_portal(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 8602);
        SoldierGameTests.arena(ctx, 40);
        returnPortal(ctx);
        Vec3[] starts = new Vec3[6];
        for (int k = 0; k < starts.length; k++) {
            double a = k * Math.PI * 2 / starts.length + 0.3;
            double r = 10 + k % 4;
            starts[k] = new Vec3(BOWL_X + 0.5 + Math.cos(a) * r, 1, BOWL_Z + 0.5 + Math.sin(a) * r);
        }
        NavGameTests.liftFollow(ctx, "AC-HOTBAR-1 end portal", "gt_m_hot1e", new Vec3(BOWL_X + 2.5, BOWL_Y, BOWL_Z + 0.5), starts, false);
    }

    // ---------------- AC-END-16：门边作战平台（end_campaign §2.6） ----------------

    /**
     * AC-END-16（GameTest 部分）：AC-END-15 的返回门 + 两条 10 格 1 宽桥，龙钉在柱顶上方 30 格（够不着，HOLDING_PATTERN）；6 名士兵起始在两条桥的外端
     * （离中心 10–12 格）追猎它，掉到底部以下的放回桥头、每 tick 回满血。①改地形关 300 tick：照报环格搭了几格（应为 0）；②改地形开 1500 tick：
     * 照报第一次有一段宽 ≥ 3 层的 tick、整圈搭完的 tick、最后各段宽度与能站的环格数、门边环外新放的方块数（各搭各的窄桥）、掉落。
     * 判据：①0 格；②1500 tick 内至少一段宽 ≥ 3 层
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_end_16", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4000)
    public void ac_end_16_portal_ring(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 8216);
        ServerLevel w = ctx.getLevel();
        returnPortal(ctx);
        // R3-14：士兵有本测试自己的首领（钉在门柱顶上，不挡桥和环格），不再是无主兵（无主兵跟了并发测试遗留的首领，leaderDist 1100–1201）；开场同 R3-1 先清遗留首领
        String leaderName = "gt_end16";
        Vec3 leaderAt = new Vec3(BOWL_X + 0.5, BOWL_Y + 4, BOWL_Z + 0.5);
        LeaderPanelGameTests.sweepLeftovers(ctx, leaderName);
        CritFixGameTests.spawn(ctx, leaderName, leaderAt, 0);
        AABB tb = ctx.getBounds().inflate(16, 0, 16);
        double bottom = ctx.absoluteVec(new Vec3(0, BOWL_VOID_REL, 0)).y;
        VoidZones.Zone zone = VoidZones.add(w, tb.minX, tb.minZ, tb.maxX, tb.maxZ, bottom, 4000);
        BlockPos origin = ctx.absolutePos(new BlockPos(BOWL_X, BOWL_Y, BOWL_Z));
        Vec3 hover = ctx.absoluteVec(new Vec3(BOWL_X + 0.5, BOWL_Y + 30, BOWL_Z + 0.5));
        Vec3[] starts = {new Vec3(BOWL_X + 10.5, BOWL_Y + 1, BOWL_Z + 0.5), new Vec3(BOWL_X + 11.5, BOWL_Y + 1, BOWL_Z + 0.5),
                new Vec3(BOWL_X + 12.5, BOWL_Y + 1, BOWL_Z + 0.5), new Vec3(BOWL_X - 9.5, BOWL_Y + 1, BOWL_Z + 0.5),
                new Vec3(BOWL_X - 10.5, BOWL_Y + 1, BOWL_Z + 0.5), new Vec3(BOWL_X - 11.5, BOWL_Y + 1, BOWL_Z + 0.5)};
        int offTicks = 300, onTicks = 1500;
        EnderDragon[] dragon = {null};
        int[] run = {-1};
        long[] mark = {-1};
        // [首个宽 ≥ 3 的 tick（相对），整圈搭完的 tick，掉落]
        long[] got = {-1, -1, 0};
        int[] offPlaced = {-1};
        Map<UUID, Long> pitEntries = new HashMap<>();
        Set<UUID> rimArrivals = new HashSet<>();
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            try {
                long now = ctx.getTick();
                ServerPlayer leader = w.getServer().getPlayerList().getPlayerByName(leaderName);
                if (leader == null) {
                    if (dragon[0] != null) throw SoldierGameTests.error(ctx, "AC-END-16: fixture leader %s left", leaderName);
                    return;
                }
                Vec3 leaderAbs = ctx.absoluteVec(leaderAt);
                if (leader.position().distanceToSqr(leaderAbs) > 1e-4) {
                    leader.snapTo(leaderAbs);
                    leader.setDeltaMovement(Vec3.ZERO);
                }
                leader.setInvulnerable(true);
                if (dragon[0] != null) {
                    EnderDragon d = dragon[0];
                    if (d.getPhaseManager().getCurrentPhase().getPhase() != EnderDragonPhase.HOLDING_PATTERN) d.getPhaseManager().setPhase(EnderDragonPhase.HOLDING_PATTERN);
                    d.snapTo(hover.x, hover.y, hover.z, d.getYRot(), 0f);
                    d.setDeltaMovement(Vec3.ZERO);
                }
                if (run[0] < 0) {
                    if (dragon[0] == null) {
                        EnderDragon d = ctx.spawn(EntityType.ENDER_DRAGON, new Vec3(BOWL_X + 0.5, BOWL_Y + 30, BOWL_Z + 0.5));
                        d.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                        d.setHealth(1024f);
                        d.setFightOrigin(origin);
                        d.setSilent(true);
                        dragon[0] = d;
                        for (Vec3 st : starts) SoldierGameTests.spawn(ctx, st, 0f, TroopFixture.SOLDIER, leader.getUUID());
                        mark[0] = now;
                        return;
                    }
                    if (SoldierGameTests.units(ctx).size() < starts.length) {
                        if (now - mark[0] > 200) throw SoldierGameTests.error(ctx, "AC-END-16: soldiers did not join (%d)", SoldierGameTests.units(ctx).size());
                        return;
                    }
                    TerrainFixture.enabled = false;
                    run[0] = 0;
                    mark[0] = now;
                    return;
                }
                List<ServerPlayer> us = SoldierGameTests.units(ctx);
                for (ServerPlayer q : us) {
                    if (!q.isAlive()) continue;
                    var u = NullArmy.unitOf(q);
                    if ((now - mark[0]) % 100 == 0 && u != null) u.command.hunt(dragon[0].getUUID());
                    if (q.getY() < bottom) {
                        if (run[0] == 1) got[2]++;
                        Vec3 back = ctx.absoluteVec(new Vec3(BOWL_X + 12.5, BOWL_Y + 1, BOWL_Z + 0.5));
                        q.teleportTo(w, back.x, back.y, back.z, java.util.Set.of(), 90f, 0f, false);
                        q.setDeltaMovement(Vec3.ZERO);
                        q.fallDistance = 0;
                    }
                    q.setHealth(q.getMaxHealth());
                }
                int[] ring = EndRing.report(w);
                if (ring == null) throw SoldierGameTests.error(ctx, "AC-END-16: return portal not found");
                long t = now - mark[0];
                if (t % 20 == 0) {
                    var states = BrainProbe.legacyOf(EndRing.class, "STATES", java.util.Map.class);
                    var entries = BrainProbe.legacyOf(EndRing.class, "STEPS", java.util.Map.class);
                    Object state = states.get(w);
                    var site = state == null ? null : BrainProbe.legacyOf(state, "site", EndRing.Site.class);
                    for (ServerPlayer q : us) {
                        var u = NullArmy.unitOf(q);
                        if (u == null) continue;
                        var probe = BrainProbe.of(u);
                        Object entry = entries.get(q);
                        var entryDest = entry == null ? null : BrainProbe.legacyOf(entry, "dest", io.github.noncontextual.playerecho.brain.core.Vec3.class);
                        Object entryKey = entry == null ? null : BrainProbe.legacyOf(entry, "identity", Object.class);
                        Long entryTick = entry == null ? null : BrainProbe.legacyOf(entry, "last", Long.class);
                        if (site != null && q.onGround()) {
                            if (entryDest != null && Math.abs(q.getY() - site.sy()) < .1)
                                pitEntries.putIfAbsent(q.getUUID(), now);
                            double radius = Math.hypot(q.getX() - (site.ox() + .5), q.getZ() - (site.oz() + .5));
                            if (pitEntries.containsKey(q.getUUID()) && Math.abs(q.getY() - site.stand()) < .1
                                    && radius >= io.github.noncontextual.playerecho.brain.core.PortalRing.RIM_IN
                                    && radius < io.github.noncontextual.playerecho.brain.core.PortalRing.INNER && rimArrivals.add(q.getUUID()))
                                SoldierGameTests.log("AC-END-16 ENTRY-ARRIVED bot=%s pitTick=%d rimTick=%d elapsed=%d pos=%s ground=%s",
                                        q.getUUID(), pitEntries.get(q.getUUID()), now, now - pitEntries.get(q.getUUID()), ctx.relativeVec(q.position()), q.onGround());
                        }
                        SoldierGameTests.log("AC-END-16 STATE run=%d t=%d bot=%s pos=%s footY=%.4f ground=%s vy=%.4f site=%s standY=%s raw=%s view=%s seq=%d held=%s hunt=%s standing=%s holding=%s defend=%s target=%s need=%s command=%s primary=%s owner=%s branch=%s exactTrip=%s goal=%s asked=%s reuseGoal=%s adoptedSource=%s path=%s searches=%d ringCell=%s ringSince=%s entryDest=%s entryTick=%s entryKey=%s",
                                run[0], t, q.getUUID(), ctx.relativeVec(q.position()), q.getY(), q.onGround(), q.getDeltaMovement().y,
                                site, site == null ? null : site.stand(), u.order(), u.view.anchor(), u.view.seq(), u.command.held(), u.command.hunt(),
                                u.holdSpot.standing(), u.holdSpot.holdingCell(), u.combatScope.combatDefendOnly(), u.target == null ? null : u.target.getUUID(), probe.need(), probe.command(),
                                probe.primarySkill(), BotInput.of(q).moveBy, u.followBranch, BotInput.of(q).climbTrip, u.nav().goal(), u.nav().asked(), u.nav().reuseGoal(), u.nav().adoptedSource(), u.nav().pathKind(), u.nav().searches,
                                probe.legacy("buildSites.ringCell", BlockPos.class), probe.legacy("buildSites.ringSince", Integer.class), entryDest, entryTick, entryKey);
                    }
                }
                if (run[0] == 0) {
                    if (t < offTicks) return;
                    offPlaced[0] = ring[2] - ringBase();
                    SoldierGameTests.log("AC-END-16 terrain off %d ticks: ring cells standable %d / %d (placed %d), widest arc %d layers", offTicks, ring[2], ring[3], offPlaced[0], ring[0]);
                    TerrainFixture.enabled = true;
                    run[0] = 1;
                    mark[0] = now;
                    return;
                }
                if (got[0] < 0 && ring[0] >= io.github.noncontextual.playerecho.brain.core.PortalRing.MIN_WIDTH) got[0] = t;
                if (got[1] < 0 && ring[2] == ring[3]) got[1] = t;
                if (t < onTicks) return;
                done[0] = true;
                int outside = outsidePlaced(ctx);
                SoldierGameTests.log("AC-END-16 ENTRY-SUMMARY started=%s groundedOnRim=%s", pitEntries.keySet(), rimArrivals);
                SoldierGameTests.log("AC-END-16 terrain on %d ticks: first arc >= 3 layers t=%d, whole ring t=%d, widest arc %d layers, arcs >= 3 layers %d / %d, "
                                + "ring cells standable %d / %d, new blocks outside the ring within 14 of the centre %d, void falls %d",
                        onTicks, got[0], got[1], ring[0], ring[1], io.github.noncontextual.playerecho.brain.core.PortalRing.SEGMENTS, ring[2], ring[3], outside, got[2]);
                VoidZones.remove(zone);
                dragon[0].discard();
                List<String> fails = new ArrayList<>();
                if (offPlaced[0] != 0) fails.add("terrain off placed " + offPlaced[0] + " ring cells");
                if (outside != 0) fails.add("placed " + outside + " blocks outside the ring");
                if (got[0] < 0) fails.add("no arc reached 3 layers in " + onTicks + " ticks (widest " + ring[0] + ")");
                if (!fails.isEmpty()) throw SoldierGameTests.error(ctx, "AC-END-16: %s", String.join("; ", fails));
                CritFixGameTests.kill(ctx, leaderName);
                SoldierGameTests.finish(ctx);
            } catch (RuntimeException | AssertionError e) {
                done[0] = true;
                TerrainFixture.enabled = true;
                VoidZones.remove(zone);
                if (dragon[0] != null) dragon[0].discard();
                CritFixGameTests.kill(ctx, leaderName);
                throw e;
            }
        });
    }

    /** 搭之前就能站的环格（returnPortal 的两条桥在环里的那几格：离中心 4–7、z = 0） */
    private static int ringBase() {
        int n = 0;
        for (int[] c : io.github.noncontextual.playerecho.brain.core.PortalRing.CELLS) if (c[1] == 0) n++;
        return n;
    }

    /** 门边环外（离中心 7.5–14 格、碗沿那一层）不是 returnPortal 原有的方块数：兵各自搭出去的 */
    private static int outsidePlaced(GameTestHelper ctx) {
        int n = 0;
        for (int dx = -14; dx <= 14; dx++) for (int dz = -14; dz <= 14; dz++) {
            double r = Math.hypot(dx, dz);
            if (r <= io.github.noncontextual.playerecho.brain.core.PortalRing.OUTER || r > 14 || dz == 0 && Math.abs(dx) <= 13) continue;
            if (!ctx.getLevel().getBlockState(ctx.absolutePos(new BlockPos(BOWL_X + dx, BOWL_Y, BOWL_Z + dz))).isAir()) n++;
        }
        return n;
    }

    // ---------------- AC-END-17：栖息的龙打头、高处窄桥躲龙（end_campaign §2.7） ----------------

    static final boolean END17_TRACE = System.getenv("END17_TRACE") != null;

    /**
     * AC-END-17 ①：AC-END-15 的返回门外再铺一圈石头到离中心 8 格（同 LawFight 末地，碗沿那一层），龙钉在柱顶、阶段钉 SITTING_SCANNING、朝 +x；
     * 6 名士兵 + 2 名指挥官起始在龙两侧与身后（离中心 4–6 格）追猎它，掉到底部以下的放到 +x 桥头（离中心 12 格，在推飞区外；放回原位会一落地又被推下去）、每 tick 回满血。先关 DragonStance 跑 600 tick（改前），
     * 再开着跑 600 tick（改后），每段开始放回起点。照报在翅膀箱（外扩 1 格）里的兵-tick 占比、被甩飞次数（水平速度一 tick 内从 &lt; 0.5 到 &gt; 1.0）、
     * 掉落、龙掉血。判据：改后甩飞次数 &lt; 改前一半
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_end_17", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000, required = false)
    public void ac_end_17_perch_front(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 8217);
        ServerLevel w = ctx.getLevel();
        returnPortal(ctx);
        for (int dx = -8; dx <= 8; dx++) for (int dz = -8; dz <= 8; dz++) {
            int r2 = dx * dx + dz * dz;
            if (r2 >= 12.25 && r2 <= 64) ctx.setBlock(new BlockPos(BOWL_X + dx, BOWL_Y, BOWL_Z + dz), Blocks.END_STONE);
        }
        AABB tb = ctx.getBounds().inflate(16, 0, 16);
        double bottom = ctx.absoluteVec(new Vec3(0, BOWL_VOID_REL, 0)).y;
        VoidZones.Zone zone = VoidZones.add(w, tb.minX, tb.minZ, tb.maxX, tb.maxZ, bottom, 3000);
        BlockPos origin = ctx.absolutePos(new BlockPos(BOWL_X, BOWL_Y, BOWL_Z));
        Vec3 perch = ctx.absoluteVec(new Vec3(BOWL_X + 0.5, BOWL_Y + 4, BOWL_Z + 0.5));
        Vec3[] starts = {new Vec3(BOWL_X + 0.5, BOWL_Y + 1, BOWL_Z + 4.5), new Vec3(BOWL_X + 0.5, BOWL_Y + 1, BOWL_Z - 3.5),
                new Vec3(BOWL_X + 2.5, BOWL_Y + 1, BOWL_Z + 5.5), new Vec3(BOWL_X + 2.5, BOWL_Y + 1, BOWL_Z - 4.5),
                new Vec3(BOWL_X - 3.5, BOWL_Y + 1, BOWL_Z + 0.5), new Vec3(BOWL_X - 2.5, BOWL_Y + 1, BOWL_Z + 4.5),
                new Vec3(BOWL_X - 2.5, BOWL_Y + 1, BOWL_Z - 3.5), new Vec3(BOWL_X - 4.5, BOWL_Y + 1, BOWL_Z + 2.5)};
        TroopFixture[] ranks = {TroopFixture.SOLDIER, TroopFixture.SOLDIER, TroopFixture.SOLDIER, TroopFixture.SOLDIER, TroopFixture.SOLDIER, TroopFixture.SOLDIER,
                TroopFixture.COMMANDER, TroopFixture.COMMANDER};
        String[] names = {"off", "on"};
        EnderDragon[] dragon = {null};
        int[] run = {-1};
        long[] mark = {-1};
        // [run][翅膀箱兵-tick, 兵-tick, 甩飞, 掉落, 龙掉血 × 10]
        long[][] tally = new long[2][5];
        Map<java.util.UUID, Double> lastHv = new HashMap<>();
        Map<java.util.UUID, Vec3> home = new HashMap<>(), lastGround = new HashMap<>();
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            try {
                long now = ctx.getTick();
                if (dragon[0] != null) {
                    EnderDragon d = dragon[0];
                    if (d.getPhaseManager().getCurrentPhase().getPhase() != EnderDragonPhase.SITTING_SCANNING) d.getPhaseManager().setPhase(EnderDragonPhase.SITTING_SCANNING);
                    d.snapTo(perch.x, perch.y, perch.z, 90f, 0f);
                    d.setDeltaMovement(Vec3.ZERO);
                }
                if (run[0] < 0) {
                    if (dragon[0] == null) {
                        EnderDragon d = ctx.spawn(EntityType.ENDER_DRAGON, new Vec3(BOWL_X + 0.5, BOWL_Y + 4, BOWL_Z + 0.5));
                        d.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                        d.setHealth(1024f);
                        d.setFightOrigin(origin);
                        d.getPhaseManager().setPhase(EnderDragonPhase.SITTING_SCANNING);
                        d.setSilent(true);
                        dragon[0] = d;
                        for (int i = 0; i < starts.length; i++) SoldierGameTests.spawn(ctx, starts[i], 0f, ranks[i], null);
                        mark[0] = now;
                        return;
                    }
                    List<ServerPlayer> us = SoldierGameTests.units(ctx);
                    if (us.size() < starts.length) {
                        if (now - mark[0] > 200) throw SoldierGameTests.error(ctx, "AC-END-17: units did not join (%d)", us.size());
                        return;
                    }
                    for (int i = 0; i < us.size(); i++) home.put(us.get(i).getUUID(), ctx.absoluteVec(starts[i % starts.length]));
                    GtInput.dragonStance = false;
                    run[0] = 0;
                    mark[0] = now;
                    return;
                }
                List<ServerPlayer> us = SoldierGameTests.units(ctx);
                long[] tl = tally[run[0]];
                for (ServerPlayer q : us) {
                    if (!q.isAlive()) continue;
                    var u = NullArmy.unitOf(q);
                    if ((now - mark[0]) % 100 == 0 && u != null) u.command.hunt(dragon[0].getUUID());
                    tl[1]++;
                    if (DragonStance.inWing(q, dragon[0])) tl[0]++;
                    double hv = Math.hypot(q.getDeltaMovement().x, q.getDeltaMovement().z), prev = lastHv.getOrDefault(q.getUUID(), 0.0);
                    if (prev < 0.5 && hv > 1.0) tl[2]++;
                    lastHv.put(q.getUUID(), hv);
                    if (q.onGround()) lastGround.put(q.getUUID(), q.position());
                    if (q.getY() < bottom) {
                        tl[3]++;
                        if (END17_TRACE && tl[3] <= 12) {
                            var hu = NullArmy.unitOf(q);
                            StringBuilder wb = new StringBuilder();
                            for (var part : dragon[0].getSubEntities()) wb.append(part.name).append(ctx.relativeVec(part.getBoundingBox().getCenter())).append(' ');
                            SoldierGameTests.log("END17 fall %s %s: last ground %s branch %s parts %s", names[run[0]], q.getName().getString(),
                                    lastGround.containsKey(q.getUUID()) ? ctx.relativeVec(lastGround.get(q.getUUID())) : "-", hu == null ? "-" : hu.followBranch, wb);
                        }
                        Vec3 back = ctx.absoluteVec(new Vec3(BOWL_X + 12.5, BOWL_Y + 1, BOWL_Z + 0.5));
                        q.teleportTo(w, back.x, back.y, back.z, java.util.Set.of(), 90f, 0f, false);
                        q.setDeltaMovement(Vec3.ZERO);
                        q.fallDistance = 0;
                    }
                    q.setHealth(q.getMaxHealth());
                }
                tl[4] = (long) ((1024f - dragon[0].getHealth()) * 10);
                if (now - mark[0] < BOWL_RUN) return;
                SoldierGameTests.log("AC-END-17 perch %s: unit-ticks in a wing box %d / %d (%.3f), launches %d, void falls %d, dragon damage %.1f",
                        names[run[0]], tl[0], tl[1], tl[1] == 0 ? 0.0 : tl[0] / (double) tl[1], tl[2], tl[3], tl[4] / 10.0);
                if (++run[0] < 2) {
                    GtInput.dragonStance = true;
                    for (ServerPlayer q : us) {
                        Vec3 st = home.getOrDefault(q.getUUID(), ctx.absoluteVec(starts[0]));
                        q.teleportTo(w, st.x, st.y, st.z, java.util.Set.of(), 0f, 0f, false);
                        q.setDeltaMovement(Vec3.ZERO);
                    }
                    lastHv.clear();
                    dragon[0].setHealth(1024f);
                    mark[0] = now;
                    return;
                }
                done[0] = true;
                GtInput.dragonStance = true;
                VoidZones.remove(zone);
                dragon[0].discard();
                if (tally[1][2] * 2 >= tally[0][2])
                    throw SoldierGameTests.error(ctx, "AC-END-17 perch: launches did not halve (off %d, on %d)", tally[0][2], tally[1][2]);
                SoldierGameTests.finish(ctx);
            } catch (RuntimeException | AssertionError e) {
                done[0] = true;
                GtInput.dragonStance = true;
                VoidZones.remove(zone);
                if (dragon[0] != null) dragon[0].discard();
                throw e;
            }
        });
    }

    /**
     * AC-END-17 ②（照报）：离底部 35 格高的 1 宽桥（相对 x 10..34、z 40、顶面 y 46）连两块 5 × 5 平台，首领（钉住）站东台，6 名士兵从西台跟过去，到了东台就放回西台再走；
     * 龙阶段钉 CHARGING_PLAYER，在桥面上 3.5 格沿 x 来回飞（0.8 格 / tick，相对 x 14..30 之间掉头：翅膀推飞区水平外扩 6 格，不碰两头平台），翅膀甩飞照常。关 / 开窄桥躲龙（Navigator.DRAGON_HOLD）各 600 tick，
     * 照报掉落、过桥次数、躲龙站住的兵-tick
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_end_17b", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void ac_end_17_bridge_charge(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 8218);
        ServerLevel w = ctx.getLevel();
        MinecraftServer server = w.getServer();
        int top = 45;
        for (int x = 3; x <= 7; x++) for (int z = 38; z <= 42; z++) ctx.setBlock(new BlockPos(x, top, z), Blocks.STONE);
        for (int x = 37; x <= 41; x++) for (int z = 38; z <= 42; z++) ctx.setBlock(new BlockPos(x, top, z), Blocks.STONE);
        for (int x = 8; x <= 36; x++) ctx.setBlock(new BlockPos(x, top, 40), Blocks.STONE);
        AABB tb = ctx.getBounds().inflate(16, 0, 16);
        double bottom = ctx.absoluteVec(new Vec3(0, 10, 0)).y;
        VoidZones.Zone zone = VoidZones.add(w, tb.minX, tb.minZ, tb.maxX, tb.maxZ, bottom, 3000);
        Vec3 lead = new Vec3(39.5, top + 1, 40.5);
        String name = "gt_m_end17";
        Vec3 m0 = ctx.absoluteVec(lead);
        GtBots.spawn(server, name, m0, 90f, 0, w.dimension().identifier());
        EnderDragon[] dragon = {null};
        int[] run = {-1};
        long[] mark = {-1};
        double[] sweep = {14, 0.8};
        // [run][掉落, 过桥, 躲龙站住兵-tick]
        long[][] tally = new long[2][3];
        boolean[] done = {false};
        Runnable cleanup = () -> {
            Navigator.DRAGON_HOLD = !Navigator.NO_DRAGON_HOLD;
            VoidZones.remove(zone);
            if (dragon[0] != null) dragon[0].discard();
            if (server.getPlayerList().getPlayerByName(name) != null) GtBots.kill(server, name);
        };
        ctx.failIfEver(() -> {
            if (done[0]) return;
            try {
                long now = ctx.getTick();
                ServerPlayer m = server.getPlayerList().getPlayerByName(name);
                if (m == null) {
                    if (run[0] >= 0) throw SoldierGameTests.error(ctx, "AC-END-17 bridge: leader left");
                    return;
                }
                if (m.position().distanceToSqr(m0) > 1e-4) m.snapTo(m0);
                m.setDeltaMovement(Vec3.ZERO);
                m.setHealth(m.getMaxHealth());
                if (dragon[0] != null) {
                    EnderDragon d = dragon[0];
                    sweep[0] += sweep[1];
                    if (sweep[0] > 30 || sweep[0] < 14) sweep[1] = -sweep[1];
                    Vec3 at = ctx.absoluteVec(new Vec3(sweep[0], top + 4.5, 40.5));
                    if (d.getPhaseManager().getCurrentPhase().getPhase() != EnderDragonPhase.CHARGING_PLAYER) d.getPhaseManager().setPhase(EnderDragonPhase.CHARGING_PLAYER);
                    d.getPhaseManager().getPhase(EnderDragonPhase.CHARGING_PLAYER).setTarget(at.add(Math.signum(sweep[1]) * 40, 0, 0));
                    d.snapTo(at.x, at.y, at.z, sweep[1] > 0 ? 90f : -90f, 0f);
                    d.setDeltaMovement(sweep[1], 0, 0);
                }
                if (run[0] < 0) {
                    if (dragon[0] == null) {
                        EnderDragon d = ctx.spawn(EntityType.ENDER_DRAGON, new Vec3(sweep[0], top + 4.5, 40.5));
                        d.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                        d.setHealth(1024f);
                        d.setSilent(true);
                        dragon[0] = d;
                        for (int k = 0; k < 6; k++) SoldierGameTests.spawn(ctx, new Vec3(3.5 + (k % 3) * 2, top + 1, 38.5 + (k / 3) * 3), 270f, TroopFixture.SOLDIER, m.getUUID());
                        mark[0] = now;
                        return;
                    }
                    if (SoldierGameTests.units(ctx).size() < 6) {
                        if (now - mark[0] > 200) throw SoldierGameTests.error(ctx, "AC-END-17 bridge: soldiers did not join");
                        return;
                    }
                    Navigator.DRAGON_HOLD = false;
                    run[0] = 0;
                    mark[0] = now;
                    return;
                }
                long[] tl = tally[run[0]];
                for (ServerPlayer q : SoldierGameTests.units(ctx)) {
                    if (!q.isAlive()) continue;
                    Vec3 rel = ctx.relativeVec(q.position());
                    boolean fell = q.getY() < bottom, crossed = rel.x >= 37 && q.onGround() && Math.abs(rel.y - (top + 1)) < 0.6;
                    if (fell) tl[0]++;
                    if (crossed) tl[1]++;
                    if (fell || crossed) {
                        Vec3 back = ctx.absoluteVec(new Vec3(5.5, top + 1, 40.5));
                        q.teleportTo(w, back.x, back.y, back.z, java.util.Set.of(), 270f, 0f, false);
                        q.setDeltaMovement(Vec3.ZERO);
                        q.fallDistance = 0;
                    }
                    q.setHealth(q.getMaxHealth());
                }
                // 关着时不累计，开着那段的累计就是这一段的
                tl[2] = 0;
                for (ServerPlayer q : SoldierGameTests.units(ctx)) {
                    var u = NullArmy.unitOf(q);
                    if (u != null) tl[2] += u.nav().dragonHolds;
                }
                if (now - mark[0] < BOWL_RUN) return;
                SoldierGameTests.log("AC-END-17 bridge %s: void falls %d, crossings %d, dragon-hold unit-ticks %d", run[0] == 0 ? "off" : "on", tl[0], tl[1], tl[2]);
                if (++run[0] < 2) {
                    Navigator.DRAGON_HOLD = true;
                    for (ServerPlayer q : SoldierGameTests.units(ctx)) {
                        Vec3 back = ctx.absoluteVec(new Vec3(5.5, top + 1, 40.5));
                        q.teleportTo(w, back.x, back.y, back.z, java.util.Set.of(), 270f, 0f, false);
                        q.setDeltaMovement(Vec3.ZERO);
                    }
                    mark[0] = now;
                    return;
                }
                done[0] = true;
                cleanup.run();
                SoldierGameTests.finish(ctx);
            } catch (RuntimeException | AssertionError e) {
                done[0] = true;
                cleanup.run();
                throw e;
            }
        });
    }

    // ---------------- AC-END-19：带锤指挥官的鞘翅兜底（end_campaign §2.9） ----------------

    static final boolean NET_TRACE = System.getenv("NET_TRACE") != null;

    /** 一回合的击飞参数与附加状态（§2.9 状态表的行） */
    private record NetKnock(double angleOff, double speed, double vy, boolean secondHit, int secondAt, boolean screenOpen, boolean lowHp, boolean hotbarElytra, boolean rocketsInInv, boolean under, boolean farGlide) {}

    /**
     * 50 回合的击飞（翅膀推力 = 水平 4 / d 格 / tick、d 取 1.5–6.7 → 0.6–2.7，竖直 0.2；向上抛的回合竖直到 1.2），方向在平台边外法线 ±60° 内；
     * 每 3 回合一次空中再挨一下（15–35 tick 后，水平 1.0–2.0 随机方向，滑翔断掉）；另有回合背包开着、低血（4 血）、鞘翅在快捷栏
     */
    private static List<NetKnock> netKnocks(Random r, int n) {
        List<NetKnock> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double d = 1.5 + r.nextDouble() * 5.2;
            double vy = i % 4 == 1 ? 0.6 + r.nextDouble() * 0.6 : 0.2;
            out.add(new NetKnock(-60 + r.nextDouble() * 120, 4 / d, vy, i % 3 == 0, 15 + r.nextInt(21), i % 10 == 4, i % 10 == 7, i % 10 == 2, i % 10 == 6, false, false));
        }
        // 另 4 回合：从落脚点（平台）正下方 4 格处、不给速度开始往下掉（endtrial 种子 2：卡在环底下贴着顶飞）
        for (int i = 0; i < 4; i++) out.add(new NetKnock(0, 0, 0, false, 0, false, false, false, false, true, false));
        // 另 2 回合"飞远"（AI 助手 11-02 改判据）：已穿鞘翅在滑翔、离平台 40 格外、比平台高 10 格、背着平台飞，不放烟花——掉到平台以下才该被接回，单是飞远不接
        for (int i = 0; i < 2; i++) out.add(new NetKnock(0, 0, 0, false, 0, false, false, false, false, false, true));
        return out;
    }

    /**
     * AC-END-19（作者线）：5 × 5 平台顶面相对 y 50，`VoidZones` 底部相对 y 15。带锤指挥官（commander kit：鞘翅在背包 9 格、烟花快捷栏 7 格 64 发、胸甲穿着），
     * 前 25 回合 tier.glide / armorSwap / aim 钉 3、后 25 回合钉 0，每回合放回平台 +x 边、站 20 tick 后按 netKnocks 击飞。成功 = 600 tick 内站在
     * 底部以上的地面上、活着；掉到底部以下 = 掉进虚空。判据：掉进虚空 = 0（另报超时、触发 / 展开用时、烟花、再展开、状态表各行出现次数）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_end_19", structure = "fakesoldiers-gametest:arena_open", maxTicks = 40000)
    public void ac_end_19_elytra_net(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 8220);
        SoldierGameTests.arena(ctx, 64);
        for (int x = 3; x <= 7; x++) for (int z = 13; z <= 17; z++) ctx.setBlock(new BlockPos(x, MEM_TOP - 1, z), Blocks.STONE);
        ServerLevel w = ctx.getLevel();
        AABB tb = ctx.getBounds();
        double bottom = ctx.absoluteVec(new Vec3(0, MEM_VOID_REL, 0)).y;
        VoidZones.Zone zone = VoidZones.add(w, tb.minX, tb.minZ, tb.maxX, tb.maxZ, bottom, 40000);
        List<NetKnock> knocks = netKnocks(new Random(8220), 50);
        int[] underRes = new int[2];
        int[] trial = {0}, stage = {0};
        long[] mark = {-1};
        ServerPlayer[] bot = {null};
        boolean[] done = {false};
        // [tier 3, tier 0][成功, 虚空, 超时, 死亡（非虚空）]
        int[][] res = new int[2][4];
        int[] rows = new int[9];
        List<String> fails = new ArrayList<>();
        int entries0 = ElytraNet.ENTRIES.size();
        String[] traceState = {""};
        long[] traceReportTick = {Long.MIN_VALUE};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            try {
                long now = ctx.getTick();
                if (bot[0] == null || !bot[0].isAlive() || bot[0].isRemoved()) {
                    if (mark[0] < 0 || stage[0] != -1) {
                        GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted(("ac_end_19_" + trial[0]).hashCode()))));
                        SoldierGameTests.spawn(ctx, new Vec3(5.5, MEM_TOP, 15.5), 90f, TroopFixture.COMMANDER, null);
                        mark[0] = now;
                        stage[0] = -1;
                        bot[0] = null;
                        return;
                    }
                    if ((bot[0] = SoldierGameTests.unit(ctx)) == null) {
                        if (now - mark[0] > 200) throw SoldierGameTests.error(ctx, "AC-END-19: commander did not join");
                        return;
                    }
                    stage[0] = 0;
                }
                ServerPlayer p = bot[0];
                int tier = trial[0] < 25 ? 3 : trial[0] < 50 ? 0 : trial[0] % 2 == 0 ? 3 : 0, g = tier == 3 ? 0 : 1;
                NetKnock k = knocks.get(trial[0]);
                switch (stage[0]) {
                    case 0 -> {
                        var h = profile(p);
                        for (String a : List.of("glide", "armorSwap", "aim")) h.override("tier." + a, tier);
                        Vec3 s0 = ctx.absoluteVec(new Vec3(7.2, MEM_TOP, 15.5));
                        p.teleportTo(w, s0.x, s0.y, s0.z, java.util.Set.of(), -90f, 0f, false);
                        p.setDeltaMovement(Vec3.ZERO);
                        p.fallDistance = 0;
                        p.setHealth(p.getMaxHealth());
                        var inv = p.getInventory();
                        for (int i = 1; i < 36; i++) if (!ItemCaps.mace(inv.getItem(i))) inv.setItem(i, ItemStack.EMPTY);
                        inv.setItem(k.rocketsInInv() ? 20 : 7, new ItemStack(Items.FIREWORK_ROCKET, 64));
                        inv.setItem(k.hotbarElytra() ? 8 : 9, new ItemStack(Items.ELYTRA));
                        if (k.rocketsInInv()) rows[1]++;
                        p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                        mark[0] = now;
                        stage[0] = 1;
                    }
                    case 1 -> {
                        if (now - mark[0] < 20) return;
                        if (k.farGlide()) {
                            Vec3 f0 = ctx.absoluteVec(new Vec3(45.5, MEM_TOP + 10, 15.5));
                            p.teleportTo(w, f0.x, f0.y, f0.z, java.util.Set.of(), -90f, 0f, false);
                            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.ELYTRA));
                            p.getInventory().setItem(9, new ItemStack(Items.NETHERITE_CHESTPLATE));
                            p.setDeltaMovement(0.9, 0, 0);
                            p.startFallFlying();
                            rows[8]++;
                            mark[0] = now;
                            stage[0] = 2;
                            return;
                        }
                        if (k.under()) {
                            Vec3 u0 = ctx.absoluteVec(new Vec3(5.5, MEM_TOP - 5, 15.5));
                            p.teleportTo(w, u0.x, u0.y, u0.z, java.util.Set.of(), -90f, 0f, false);
                            p.setDeltaMovement(Vec3.ZERO);
                            mark[0] = now;
                            stage[0] = 2;
                            return;
                        }
                        // 击飞：平台 +x 边外法线（+x）偏 angleOff 度
                        double a = Math.toRadians(k.angleOff());
                        if (k.lowHp()) {
                            p.setHealth(4f);
                            rows[6]++;
                        }
                        if (k.screenOpen()) {
                            InventoryInput.openInventory(p);
                            rows[7]++;
                        }
                        if (k.hotbarElytra()) rows[5]++;
                        if (k.vy() > 0.4) rows[4]++;
                        p.setDeltaMovement(Math.cos(a) * k.speed(), k.vy(), Math.sin(a) * k.speed());
                        rows[0]++;
                        mark[0] = now;
                        stage[0] = 2;
                    }
                    case 2 -> {
                        long t = now - mark[0];
                        if (k.secondHit() && t == k.secondAt()) {
                            double a = new Random(trial[0] * 31L).nextDouble() * Math.PI * 2, v = 1.0 + (trial[0] % 5) * 0.25;
                            if (p.isFallFlying()) {
                                p.stopFallFlying();
                                rows[3]++;
                            } else rows[2]++;
                            p.setDeltaMovement(Math.cos(a) * v, 0.3, Math.sin(a) * v);
                        }
                        var unit = NullArmy.unitOf(p);
                        var mace = unit == null ? null : BrainProbe.of(unit).legacy("shadow.mace", MacePack.class);
                        if (mace != null && mace.snap != null) {
                            var input = BotInput.of(p);
                            var snap = mace.snap;
                            var request = BrainProbe.of(unit).legacy("shadow.mace.lift.fireworkRequest",
                                    io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest.class);
                            String chest = p.getItemBySlot(EquipmentSlot.CHEST).getItem().toString();
                            String net = ElytraNet.describe(p);
                            String netStep = net.split(" trigger ", 2)[0];
                            String state = trial[0] + ":" + p.getUUID() + ":" + mace.air.phase() + ":" + mace.slot.state()
                                    + ":" + mace.lift.state() + ":" + mace.continuation().mode() + ":" + mace.recovery.owned()
                                    + ":" + input.moveBy + ":" + input.lookBy + ":" + input.netActive + ":" + netStep + ":" + chest
                                    + ":" + p.isFallFlying() + ":" + p.onGround() + ":" + p.isAlive() + ":" + (snap.self.fireworkBoostLeft > 0)
                                    + ":" + request.pending() + ":" + request.submission();
                            boolean consumed = "minecraft:firework_rocket".equals(snap.report.consumed) && snap.tick != traceReportTick[0];
                            if (t % 20 == 0 || !state.equals(traceState[0]) || consumed) {
                                SoldierGameTests.log("AC-END-19 TRACE trial=%d tier=%d uuid=%s t=%d frame=%d pos=%s vel=%s actualYawPitch=%.1f/%.1f wantYaw=%.1f inputYawPitch=%.1f/%.1f owner=%s/%s netActive=%s air=%s slot=%s lift=%s continuation=%s recovery=%s chest=%s ground=%s glide=%s liftPending=%s liftSubmission=%d reportedUse=%s consumed=%s rocketStock=%d boost=%d net=%s",
                                        trial[0], tier, p.getUUID(), t, snap.tick, ctx.relativeVec(p.position()), p.getDeltaMovement(), p.getYRot(), p.getXRot(),
                                        input.wantYaw, input.yaw, input.pitch, input.moveBy, input.lookBy, input.netActive,
                                        mace.air.phase(), mace.slot.state(), mace.lift.state(), mace.continuation().mode(), mace.recovery.owned(), chest,
                                        p.onGround(), p.isFallFlying(), request.pending(), request.submission(), snap.report.use, snap.report.consumed,
                                        snap.mace.rocketStock, snap.self.fireworkBoostLeft, net);
                            }
                            traceState[0] = state;
                            if (consumed) traceReportTick[0] = snap.tick;
                        }
                        String out = null;
                        if (k.under() && (p.getY() < bottom || t > 5 && p.onGround())) underRes[p.getY() < bottom ? 1 : 0]++;
                        if (p.getY() < bottom) {
                            res[g][1]++;
                            out = "void";
                        } else if (!p.isAlive()) {
                            res[g][3]++;
                            out = "died";
                        } else if (t > 5 && p.onGround() && !p.isInWater()) {
                            res[g][0]++;
                            out = "ok";
                        } else if (t > 600) {
                            res[g][2]++;
                            out = "timeout";
                        }
                        if (out == null) return;
                        if (!out.equals("ok")) fails.add(String.format(Locale.ROOT, "trial %d tier %d %s (angle %.0f speed %.2f vy %.2f second %s screen %s lowHp %s hotbar %s) at %s",
                                trial[0], tier, out, k.angleOff(), k.speed(), k.vy(), k.secondHit(), k.screenOpen(), k.lowHp(), k.hotbarElytra(), ctx.relativeVec(p.position())));
                        if (NET_TRACE || !out.equals("ok")) {
                            // 大脑救援这一段走到哪（旧代码对照：ELYTRA_NET_OFF=1 时看它卡在哪一步）
                            StringBuilder ev = new StringBuilder();
                            String name = p.getName().getString();
                            for (DescendLog.Event e : DescendLog.EVENTS) if (e.bot().equals(name) && e.tick() >= w.getServer().getTickCount() - t - 2) ev.append(e.what()).append(" | ");
                            SoldierGameTests.log("AC-END-19 trial %d tier %d -> %s after %d ticks at %s; descend events: %s", trial[0], tier, out, t, ctx.relativeVec(p.position()),
                                    ev.length() == 0 ? "none" : ev);
                        }
                        if (out.equals("void") || out.equals("died")) {
                            Dismissal.dismissWhere(w.getServer(), q -> q.level() == w);
                            bot[0] = null;
                            mark[0] = -1;
                            stage[0] = 0;
                        } else stage[0] = 0;
                        if (++trial[0] < knocks.size()) return;
                        done[0] = true;
                        VoidZones.remove(zone);
                        int trig = 0, deployedN = 0, rockets = 0, react = 0, redeploy = 0;
                        for (int i = entries0; i < ElytraNet.ENTRIES.size(); i++) {
                            ElytraNet.Entry e = ElytraNet.ENTRIES.get(i);
                            if (e.tier() < 0) continue;
                            trig++;
                            if (e.deployed() >= 0) {
                                deployedN++;
                                react += (int) (e.deployed() - e.trigger());
                            }
                            rockets += e.rockets();
                        }
                        SoldierGameTests.log("AC-END-19 summary: tier 3 ok %d void %d timeout %d died %d; tier 0 ok %d void %d timeout %d died %d; net triggers %d, deployed %d "
                                        + "(mean trigger->glide %.1f ticks), rockets %d, hotbar misses %d; rows: knocked %d, second hit while falling %d, second hit while gliding %d, "
                                        + "thrown up %d, elytra in hotbar %d, low hp %d, screen open %d, rockets only in the inventory %d; started under the foothold ok %d void %d; far glides started %d",
                                res[0][0], res[0][1], res[0][2], res[0][3], res[1][0], res[1][1], res[1][2], res[1][3], trig, deployedN, deployedN == 0 ? 0.0 : react / (double) deployedN,
                                rockets, ElytraNet.hotbarMiss, rows[0], rows[2], rows[3], rows[4], rows[5], rows[6], rows[7], rows[1], underRes[0], underRes[1], rows[8]);
                        int voids = res[0][1] + res[1][1];
                        if (voids > 0) throw SoldierGameTests.error(ctx, "AC-END-19: %d void falls: %s", voids, String.join("; ", fails));
                        SoldierGameTests.finish(ctx);
                    }
                    default -> {}
                }
            } catch (RuntimeException | AssertionError e) {
                done[0] = true;
                VoidZones.remove(zone);
                throw e;
            }
        });
    }

    /**
     * AC-END-19 主世界（§2.9 不分维度）：地面石头相对 y 0、5 × 5 石柱顶面相对 y 63（落差 63），柱子 −x 侧地面铺一片岩浆（相对 x −6..2）。
     * 带锤指挥官（tier 3 / 0 交替）每回合放回柱顶边：①击飞（水平 0.8–2.2、竖直 0.2，朝 −x 岩浆侧或 +x）；②"风弹跳越边"（竖直 1.2、水平 0.4 越边）；
     * ③"砸后弹起越边"（竖直 0.6、水平 0.6）。各 6 回合。成功 = 落地活着（柱顶或地面）；判据：摔死 = 0、落岩浆 = 0
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_end_19b", structure = "fakesoldiers-gametest:arena_open", maxTicks = 20000)
    public void ac_end_19_overworld(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 8221);
        SoldierGameTests.arena(ctx, 72);
        ServerLevel w = ctx.getLevel();
        int top = 63;
        for (int x = 18; x <= 22; x++) for (int z = 18; z <= 22; z++) for (int y = 1; y < top; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
        for (int x = 4; x <= 16; x++) for (int z = 10; z <= 30; z++) ctx.setBlock(new BlockPos(x, 1, z), Blocks.LAVA);
        int n = 18;
        int[] trial = {0}, stage = {0};
        long[] mark = {-1};
        ServerPlayer[] bot = {null};
        boolean[] done = {false};
        int[] res = new int[5];
        List<String> fails = new ArrayList<>();
        int entries0 = ElytraNet.ENTRIES.size();
        ctx.failIfEver(() -> {
            if (done[0]) return;
            try {
                long now = ctx.getTick();
                if (bot[0] == null || bot[0].isRemoved()) {
                    if (stage[0] != -1) {
                        GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted(("ac_end_19b_" + trial[0]).hashCode()))));
                        SoldierGameTests.spawn(ctx, new Vec3(20.5, top, 20.5), 90f, TroopFixture.COMMANDER, null);
                        mark[0] = now;
                        stage[0] = -1;
                        return;
                    }
                    if ((bot[0] = SoldierGameTests.unit(ctx)) == null) {
                        if (now - mark[0] > 200) throw SoldierGameTests.error(ctx, "AC-END-19 overworld: commander did not join");
                        return;
                    }
                    stage[0] = 0;
                }
                ServerPlayer p = bot[0];
                int kind = trial[0] % 3, tier = trial[0] % 2 == 0 ? 3 : 0;
                boolean lavaSide = trial[0] % 4 < 2;
                switch (stage[0]) {
                    case 0 -> {
                        var h = profile(p);
                        for (String a : List.of("glide", "armorSwap", "aim")) h.override("tier." + a, tier);
                        Vec3 s0 = ctx.absoluteVec(new Vec3(lavaSide ? 18.3 : 22.7, top, 20.5));
                        p.teleportTo(w, s0.x, s0.y, s0.z, java.util.Set.of(), lavaSide ? 90f : -90f, 0f, false);
                        p.setDeltaMovement(Vec3.ZERO);
                        p.fallDistance = 0;
                        p.setHealth(p.getMaxHealth());
                        p.clearFire();
                        var inv = p.getInventory();
                        for (int i = 1; i < 36; i++) if (!ItemCaps.mace(inv.getItem(i))) inv.setItem(i, ItemStack.EMPTY);
                        inv.setItem(7, new ItemStack(Items.FIREWORK_ROCKET, 64));
                        inv.setItem(9, new ItemStack(Items.ELYTRA));
                        p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                        mark[0] = now;
                        stage[0] = 1;
                    }
                    case 1 -> {
                        if (now - mark[0] < 20) return;
                        double sx = lavaSide ? -1 : 1;
                        double hv = kind == 0 ? 0.8 + (trial[0] % 5) * 0.35 : kind == 1 ? 0.4 : 0.6, vy = kind == 0 ? 0.2 : kind == 1 ? 1.2 : 0.6;
                        p.setDeltaMovement(sx * hv, vy, (trial[0] % 3 - 1) * 0.2);
                        mark[0] = now;
                        stage[0] = 2;
                    }
                    case 2 -> {
                        long t = now - mark[0];
                        String out = null;
                        if (!p.isAlive()) {
                            var src = p.getLastDamageSource();
                            boolean lava = src != null && (src.is(net.minecraft.world.damagesource.DamageTypes.LAVA) || src.is(net.minecraft.world.damagesource.DamageTypes.IN_FIRE)
                                    || src.is(net.minecraft.world.damagesource.DamageTypes.ON_FIRE));
                            res[lava ? 2 : 1]++;
                            out = lava ? "lava" : "died " + (src == null ? "?" : src.getMsgId());
                        } else if (p.isInLava()) {
                            res[2]++;
                            out = "lava";
                        } else if (t > 5 && p.onGround()) {
                            res[0]++;
                            out = "ok";
                        } else if (t > 800) {
                            res[3]++;
                            out = "timeout";
                        }
                        if (out == null) return;
                        if (!out.equals("ok")) fails.add(String.format(Locale.ROOT, "trial %d kind %d tier %d %s at %s", trial[0], kind, tier, out, ctx.relativeVec(p.position())));
                        if (NET_TRACE || !out.equals("ok")) SoldierGameTests.log("AC-END-19 overworld trial %d kind %d tier %d -> %s after %d ticks at %s", trial[0], kind, tier, out, t, ctx.relativeVec(p.position()));
                        if (!out.equals("ok")) {
                            Dismissal.dismissWhere(w.getServer(), q -> q.level() == w);
                            bot[0] = null;
                        }
                        stage[0] = 0;
                        if (++trial[0] < n) return;
                        done[0] = true;
                        int trig = 0;
                        for (int i = entries0; i < ElytraNet.ENTRIES.size(); i++) if (ElytraNet.ENTRIES.get(i).tier() >= 0) trig++;
                        SoldierGameTests.log("AC-END-19 overworld summary: ok %d, fall deaths %d, lava %d, timeout %d; net triggers %d", res[0], res[1], res[2], res[3], trig);
                        if (res[1] + res[2] > 0) throw SoldierGameTests.error(ctx, "AC-END-19 overworld: %s", String.join("; ", fails));
                        SoldierGameTests.finish(ctx);
                    }
                    default -> {}
                }
            } catch (RuntimeException | AssertionError e) {
                done[0] = true;
                throw e;
            }
        });
    }

    /** AC-REPLAY-2：真实宿主、真实龙观察，等待 200 tick 后降龙并恢复接敌。 */
    @GameTest(environment = "fakesoldiers-gametest:ac_replay_2", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_replay_2_dragon_wait(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 110202);
        SoldierGameTests.bestBot();
        SoldierGameTests.arena(ctx, 50);
        EnderDragon dragon = ctx.spawn(EntityType.ENDER_DRAGON, new Vec3(30.5, 34, 30.5));
        dragon.getPhaseManager().setPhase(EnderDragonPhase.HOVERING);
        dragon.setSilent(true);
        SoldierGameTests.spawn(ctx, new Vec3(10.5, 1, 10.5), -45, TroopFixture.SOLDIER, null);
        SoldierGameTests.spawn(ctx, new Vec3(14.5, 1, 10.5), -45, TroopFixture.COMMANDER, null);
        long[] start = {-1};
        int[] phase = {0}, samples = {0}, resumed = {0};
        ctx.failIfEver(() -> {
            if (phase[0] == 2) return;
            dragon.hurtTime = 10;
            var bots = SoldierGameTests.units(ctx);
            if (bots.size() != 2) return;
            if (start[0] < 0) {
                for (var p : bots) NullArmy.unitOf(p).command.hunt(dragon.getUUID());
                start[0] = ctx.getTick();
            }
            long age = ctx.getTick() - start[0];
            if (age < 60) return;
            if (phase[0] == 0 && age < 260) {
                for (var p : bots) {
                    var u = NullArmy.unitOf(p);
                    var snap = BrainProbe.of(u).legacy("shadow.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                    ctx.assertTrue(u.target == dragon && snap.target() != null && snap.target().dragon, "dragon was not observed");
                    ctx.assertTrue(io.github.noncontextual.playerecho.brain.core.DragonWait.wanted(snap), "not waiting on high dragon: " + p.getName().getString());
                    BotInput in = BotInput.of(p);
                    ctx.assertTrue(in.forward == 0 && in.strafe == 0 && !in.jump, "attack movement while waiting: " + p.getName().getString());
                    if (BrainProbe.of(u).legacy("shadow.observesMace()",Boolean.class)) ctx.assertTrue(!BrainProbe.of(u).legacy("shadow.mace.slot.busy()",Boolean.class), "started a lift while waiting");
                    samples[0]++;
                }
                return;
            }
            if (phase[0] == 0) {
                phase[0] = 1;
                Vec3 low = ctx.absoluteVec(new Vec3(30.5, 1.5, 30.5));
                dragon.snapTo(low);
                dragon.getPhaseManager().setPhase(EnderDragonPhase.HOVERING);
                return;
            }
            for (var p : bots) {
                BotInput in = BotInput.of(p);
                if (in.forward != 0 || in.strafe != 0 || in.jump) resumed[0]++;
            }
            if (age < 360) return;
            ctx.assertTrue(samples[0] == 400, "wait samples " + samples[0]);
            ctx.assertTrue(resumed[0] > 0, "never resumed after the dragon descended");
            SoldierGameTests.log("AC-REPLAY-2: wait samples %d, movement/jump 0; resumed %d", samples[0], resumed[0]);
            phase[0] = 2;
            dragon.discard();
            SoldierGameTests.finish(ctx);
        });
    }
}
