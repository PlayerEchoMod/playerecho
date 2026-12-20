package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.brain.NeedDiagnostics;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.Formation;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.HostFetch;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import io.github.noncontextual.playerecho.brain.core.Prof;

/**
 * need_observe_phases：brain_model §10 N2 实施细则的多阶段观测（见 phases）。
 * need_observe_n1 —— brain_model §9 N1 只观察：CombatLoadGameTests 的地面近战场景缩小版（20 NULL 对 6 名站桩敌人），剖析开着跑 MEASURE tick，
 * 中途把一半兵打到残血引出回血；末尾打印需要分布、切换次数、平均保持时长与（当前需要, 挂载）不一致率表。只出数据，不设判据
 */
public class NeedObserveGameTests {
    private static final int WARM = 60, MEASURE = 400, HURT_AT = 200, UNITS = 20, ENEMIES = 6;

    @GameTest(environment = "fakesoldiers-gametest:ac_need_observe", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400, required = false)
    public void need_observe_n1(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 8411);
        SoldierGameTests.arena(ctx, 4);
        MinecraftServer server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        if (board.getPlayerTeam("gt_law") == null) board.addPlayerTeam("gt_law");
        GtFixtures.enemyTeam("gt_law", true);
        var originalFormation = NullArmy.formation;
        NullArmy.formation = Formation.FREE;
        for (int i = 0; i < UNITS; i++) {
            double a = i * Math.PI * 2 / UNITS, r = 4 + (i % 3) * 1.5;
            SoldierGameTests.spawn(ctx, new Vec3(40.5 + Math.cos(a) * r, 1, 40.5 + Math.sin(a) * r), 0f,
                    i % 5 == 0 ? TroopFixture.COMMANDER : TroopFixture.SOLDIER, null);
        }
        String[] law = new String[ENEMIES];
        for (int i = 0; i < ENEMIES; i++) {
            law[i] = "GtNd" + i;
            double a = i * Math.PI * 2 / ENEMIES, r = 18 + (i % 4) * 2.5;
            CritFixGameTests.spawn(ctx, law[i], new Vec3(40.5 + Math.cos(a) * r, 1, 40.5 + Math.sin(a) * r), 0);
        }
        Set<String> ready = new HashSet<>();
        long[] begin = {-1};
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            for (String name : law) {
                if (ready.contains(name)) continue;
                var p = server.getPlayerList().getPlayerByName(name);
                if (p == null || p.tickCount < 3) continue;
                board.addPlayerToTeam(p.getScoreboardName(), board.getPlayerTeam("gt_law"));
                p.getInventory().clearContent();
                p.getInventory().setItem(0, new ItemStack(Items.NETHERITE_SWORD));
                p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                p.setHealth(1024);
                ready.add(name);
            }
            if (begin[0] < 0) {
                if (ready.size() < ENEMIES || NullArmy.soldiers().size() < UNITS) {
                    ctx.assertTrue(ctx.getTick() < 1200, "need fixture did not finish joining: law " + ready.size() + " null " + NullArmy.soldiers().size());
                    return;
                }
                begin[0] = ctx.getTick();
                return;
            }
            long age = ctx.getTick() - begin[0];
            if (age % 20 == 0) for (String name : law) { var p = server.getPlayerList().getPlayerByName(name); if (p != null) p.setHealth(1024); }
            if (age == WARM) {
                NeedDiagnostics.reset();
                Prof.profile = true;
            }
            if (age == WARM + HURT_AT) {
                int i = 0;
                for (BotUnit u : NullArmy.soldiers()) {
                    var p = server.getPlayerList().getPlayer(u.id);
                    if (p != null && i++ % 2 == 0) p.setHealth(5);
                }
            }
            if (age < WARM + MEASURE) return;
            done[0] = true;
            Prof.profile = false;
            SoldierGameTests.log("NEED-OBSERVE N1 %dv%d alive=%d\n%s", UNITS, ENEMIES, NullArmy.soldiers().size(), NeedDiagnostics.report());
            Prof.PROF.clear();
            NullArmy.formation = originalFormation;
            for (String name : law) if (server.getPlayerList().getPlayerByName(name) != null) CritFixGameTests.kill(ctx, name);
            SoldierGameTests.finish(ctx);
        });
    }

    /** 跟随行军 → 补给缺口 → 交战 → 残血 → 驻扎（brain_model §10 N2 实施细则多阶段观测）：打印各阶段需要分布与不一致率 */
    @GameTest(environment = "fakesoldiers-gametest:ac_need_phases", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400, required = false)
    public void need_observe_phases(GameTestHelper ctx) {
        phases(ctx, "gt_need_phases", 8412);
    }

    private static final int PHASE_UNITS = 8, MARCH = 240, SUPPLY = 400, FIGHT = 200, LOW_HP = 200, GARRISON = 200;
    private static final String[] PHASE_NAMES = {"march", "supply", "fight", "lowHp", "garrison"};

    /** 一组兵的读数 */
    private static final class Group {
        final String name;
        int units, hits, supplied, eaters;
        long eatTickSum, supplyTickSum, followSamples;
        double followSum, followMax, garrisonDist;

        Group(String name) {
            this.name = name;
        }

        String line() {
            return String.format(Locale.ROOT, "[need-ab] %s units=%d hits=%d firstEat=%d/%d meanTick=%.1f follow mean=%.2f max=%.2f supplyDone=%d/%d meanTick=%.1f garrisonDist=%.2f",
                    name, units, hits, eaters, units, eaters == 0 ? Double.NaN : (double) eatTickSum / eaters, followSamples == 0 ? Double.NaN : followSum / followSamples, followMax,
                    supplied, units, supplied == 0 ? Double.NaN : (double) supplyTickSum / supplied, units == 0 ? Double.NaN : garrisonDist / units);
        }
    }

    /** 不动的尸壳与上一 tick 的血量（掉血时记给最近一次伤害来源那名兵的组） */
    private static final class Dummy {
        final Husk mob;
        float last;

        Dummy(Husk mob) {
            this.mob = mob;
            this.last = mob.getHealth();
        }
    }

    private static void phases(GameTestHelper ctx, String leaderName, long seed) {
        SoldierGameTests.reset(ctx, seed);
        MinecraftServer server = ctx.getLevel().getServer();
        boolean terrain = TerrainFixture.enabled;
        List<String> names = new ArrayList<>();
        List<Dummy> dummies = new ArrayList<>();
        Map<UUID, Group> groupOf = new HashMap<>();
        Map<UUID, Integer> firstEat = new HashMap<>(), supplyDone = new HashMap<>();
        Map<String, Group> groups = new LinkedHashMap<>();
        int[] stage = {0}, begin = {-1}, phase = {-1};
        Vec3[] home = {null}, hold = {null};
        int[] ends = {MARCH, MARCH + SUPPLY, MARCH + SUPPLY + FIGHT, MARCH + SUPPLY + FIGHT + LOW_HP, MARCH + SUPPLY + FIGHT + LOW_HP + GARRISON};
        LeaderPanelGameTests.run(ctx, leaderName, (leader, tick) -> {
            try {
                if (stage[0] == 0) {
                    if (tick < 3) return false;
                    SoldierGameTests.arena(ctx, 6);
                    for (int i = 0; i < PHASE_UNITS; i++) {
                        ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(13.5 + (i % 4) * 1.5, 1, 12.5 + (i / 4) * 2.0)), -90,
                                TroopFixture.SOLDIER, leader.getUUID(), false, 1), "spawn following soldier " + i);
                        names.add(BotSpawning.lastSpawned);
                    }
                    stage[0] = 1;
                    return false;
                }
                List<BotUnit> units = new ArrayList<>();
                List<ServerPlayer> actors = new ArrayList<>();
                for (String n : names) {
                    BotUnit u = NullArmy.units().get(n);
                    units.add(u);
                    actors.add(u == null ? null : server.getPlayerList().getPlayer(u.id));
                }
                if (stage[0] == 1) {
                    ctx.assertTrue(tick < 600, "need phases fixture did not finish joining");
                    for (int i = 0; i < units.size(); i++) {
                        var a = actors.get(i);
                        if (a == null || a.tickCount < 6 || units.get(i).shadow == null || HostFetch.of(a).busy()) return false;
                    }
                    for (int i = 0; i < units.size(); i++) {
                        var a = actors.get(i);
                        a.getInventory().clearContent();
                        a.getInventory().setItem(0, new ItemStack(Items.NETHERITE_SWORD));
                        a.getInventory().setItem(1, new ItemStack(Items.NETHERITE_PICKAXE));
                        a.getInventory().setItem(4, new ItemStack(Items.COBBLESTONE, 32));
                        a.getInventory().setSelectedSlot(0);
                        a.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                        Group grp = groups.computeIfAbsent("all", Group::new);
                        grp.units++;
                        groupOf.put(units.get(i).id, grp);
                    }
                    home[0] = leader.position();
                    begin[0] = tick;
                    stage[0] = 2;
                    return false;
                }
                int age = tick - begin[0];
                int now = 0;
                while (now < ends.length && age >= ends[now]) now++;
                if (now != phase[0]) {
                    if (phase[0] >= 0) {
                        Prof.profile = false;
                        SoldierGameTests.log("NEED-PHASE %s %s alive=%d\n%s", leaderName, PHASE_NAMES[phase[0]], actors.stream().filter(java.util.Objects::nonNull).count(), NeedDiagnostics.report());
                    }
                    phase[0] = now;
                    if (now == ends.length) {
                        for (int i = 0; i < units.size(); i++) {
                            var a = actors.get(i);
                            Group grp = units.get(i) == null ? null : groupOf.get(units.get(i).id);
                            if (a == null || grp == null) continue;
                            if (hold[0] != null) grp.garrisonDist += Math.hypot(a.getX() - hold[0].x, a.getZ() - hold[0].z);
                            Integer at = supplyDone.get(units.get(i).id);
                            if (at != null) {
                                grp.supplied++;
                                grp.supplyTickSum += at;
                            }
                            Integer eat = firstEat.get(units.get(i).id);
                            if (eat != null) {
                                grp.eaters++;
                                grp.eatTickSum += eat;
                            }
                        }
                        for (Group grp : groups.values()) SoldierGameTests.log("%s %s", leaderName, grp.line());
                        io.github.noncontextual.playerecho.brain.core.Prof.PROF.entrySet().stream().filter(e -> e.getKey().startsWith("gateSkip:FIGHT") || e.getKey().startsWith("gateSkip:HEAL"))
                                .sorted((x, y) -> Long.compare(y.getValue()[1], x.getValue()[1])).limit(20)
                                .forEach(e -> SoldierGameTests.log("[gate-skip] %s %d", e.getKey(), e.getValue()[1]));
                        Prof.PROF.clear();
                        for (Dummy d : dummies) if (!d.mob.isRemoved()) d.mob.discard();
                        TerrainFixture.enabled = terrain;
                        return true;
                    }
                    NeedDiagnostics.reset();
                    Prof.profile = true;
                    enter(ctx, now, leader, actors, dummies, hold);
                }
                if (now == 0) {
                    Vec3 want = home[0].add(Math.min(30, age * 0.15), 0, 0);
                    if (leader.position().distanceToSqr(want) > 1e-4) leader.snapTo(want);
                }
                for (int i = 0; i < units.size(); i++) {
                    var a = actors.get(i);
                    BotUnit u = units.get(i);
                    Group grp = u == null ? null : groupOf.get(u.id);
                    if (a == null || grp == null) continue;
                    if (now == 0 && age >= 40) {
                        double d = Math.hypot(a.getX() - leader.getX(), a.getZ() - leader.getZ());
                        grp.followSum += d;
                        grp.followSamples++;
                        grp.followMax = Math.max(grp.followMax, d);
                    }
                    if (now >= 1 && !supplyDone.containsKey(u.id) && BrainProbe.of(u).legacy("shadow",Soldier.class) != null && BrainProbe.of(u).legacy("shadow.restock",io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.class) != null && !BrainProbe.of(u).legacy("shadow.restock.working()",Boolean.class)
                            && a.getInventory().countItem(Items.WIND_CHARGE) >= 64) supplyDone.put(u.id, age - ends[0]);
                    if (now >= 3 && !firstEat.containsKey(u.id) && a.isUsingItem() && a.getUseItem().is(Items.GOLDEN_APPLE))
                        firstEat.put(u.id, age - ends[2]);
                }
                for (Dummy d : dummies) {
                    if (d.mob.isRemoved()) continue;
                    float hp = d.mob.getHealth();
                    var src = d.mob.getLastDamageSource();
                    if (hp < d.last && src != null && src.getEntity() != null) {
                        Group grp = groupOf.get(src.getEntity().getUUID());
                        if (grp != null) grp.hits++;
                    }
                    if (hp < 900) {
                        d.mob.setHealth(1024f);
                        hp = 1024f;
                    }
                    d.last = hp;
                }
                return false;
            } catch (RuntimeException failure) {
                Prof.profile = false;
                TerrainFixture.enabled = terrain;
                for (Dummy d : dummies) if (!d.mob.isRemoved()) d.mob.discard();
                throw failure;
            }
        });
    }

    /** 进入第 phase 阶段时布置场景：补给缺口 = 给装风弹的潜影盒（身上没有风弹）；交战 = 首领旁 4 个不动的尸壳；残血 = 生命 5 并给金苹果；驻扎 = 撤尸壳、下 hold 令 */
    private static void enter(GameTestHelper ctx, int phase, ServerPlayer leader, List<ServerPlayer> actors, List<Dummy> dummies, Vec3[] hold) {
        switch (phase) {
            case 1 -> {
                TerrainFixture.enabled = true;
                for (var a : actors) {
                    if (a == null) continue;
                    ItemStack box = new ItemStack(Items.BLUE_SHULKER_BOX);
                    box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.WIND_CHARGE, 64))));
                    a.getInventory().setItem(9, box);
                }
            }
            case 2 -> {
                Vec3 at = ctx.relativeVec(leader.position());
                double[][] off = {{5, 3}, {6, -3}, {3, 6}, {7, 0}};
                for (double[] o : off) dummies.add(new Dummy(SoldierGameTests.dummy(ctx, new Vec3(Math.floor(at.x + o[0]) + 0.5, 1, Math.floor(at.z + o[1]) + 0.5))));
            }
            case 3 -> {
                for (var a : actors) {
                    if (a == null) continue;
                    a.getInventory().setItem(2, new ItemStack(Items.GOLDEN_APPLE, 4));
                    a.setHealth(5);
                }
            }
            case 4 -> {
                for (Dummy d : dummies) if (!d.mob.isRemoved()) d.mob.discard();
                Vec3 at = ctx.relativeVec(leader.position());
                Vec3 dest = ctx.absoluteVec(new Vec3(Math.floor(at.x) + 0.5, 1, Math.min(70.5, Math.floor(at.z) + 20.5)));
                hold[0] = dest;
                var reply = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "order", "area",
                        SoldierGameTests.plain(dest.x), SoldierGameTests.plain(dest.y), SoldierGameTests.plain(dest.z)).at("1"));
                SoldierGameTests.log("NEED-PHASE hold order ok=%s %s", reply.ok(), reply.text());
            }
            default -> {
            }
        }
    }
}
