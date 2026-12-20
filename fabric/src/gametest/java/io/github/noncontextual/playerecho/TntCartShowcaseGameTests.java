package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.GtBot;
import io.github.noncontextual.playerecho.army.NullIds;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.unit.Position;

import io.github.noncontextual.playerecho.boss.FactionTemplateLoader;
import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.kits.McTiers;

import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.unit.Placement;
import io.github.noncontextual.playerecho.dev.PvpBench;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.ChatFormatting;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** 作者 11-30「我想看到这个技能真正发挥作用」：带全套矿车料的兵对一群冲上来的近战兵，量矿车的实际战果（只观察，不断言战果） */
public class TntCartShowcaseGameTests {
    private static final int LENGTH = 2400;

    private static void member(GameTestHelper ctx, String ref, String name, String kit, Vec3 at, float yaw) {
        var bot = GtBot.select(null, ref, name, kit, null, null, 3);
        ctx.assertTrue(bot.member(ctx.getLevel(), ctx.absoluteVec(at), yaw, Position.bot(ref, 1), true), "stage " + name);
        var placement = StagedBots.placement(name);
        ctx.assertTrue(placement != null && ref.equals(placement.bot()) && placement.account() == null && !placement.leader()
                && !placement.standalone(), "explicit Bot without a leader or personal seat: " + name);
    }

    private static void solo(GameTestHelper ctx, String ref, String name, String kit, Vec3 at, float yaw) {
        String style = SwitchRegistry.property("playerecho.benchProfile");
        var bot = GtBot.select(null, ref, name, kit, style == null || style.isBlank() ? null : style, null, 3);
        ctx.assertTrue(bot.solo(ctx.getLevel(), ctx.absoluteVec(at), yaw, true, NullIds::fresh), "stage opponent " + name);
        var seat = StagedBots.placement(name);
        ctx.assertTrue(seat != null && seat.standalone() && ref.equals(seat.bot()), "independent opponent " + name);
    }

    private static void assertLeader(GameTestHelper ctx, ServerPlayer actor, String id) {
        var unit = NullArmy.unitOf(actor);
        var template = FactionTemplateLoader.builtin(id);
        var row = template.squads().getFirst().commander();
        var seat = unit.spec.placement();
        var at = seat.address();
        // Solo leaders have no army seat. LAW resolves the commander treatment through its rank alias.
        ctx.assertTrue(at != null && id.equals(at.template()) && row.id().equals(at.row()) && at.index() == 0
                && seat.equals(io.github.noncontextual.playerecho.army.Positions.placement(null, row, row.value().bot(), at, false))
                && TroopFixture.of(unit) == TroopFixture.execution(unit.origin.faction(), seat)
                && unit.incarnation.equals(StagedBots.life(actor.getScoreboardName())), "summoned leader " + id + " " + seat);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_selfplay_tnt_cart", structure = "fakesoldiers-gametest:arena_open", maxTicks = LENGTH + 400)
    public void tntCartSquadAgainstMeleeRush(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 11304);
        SoldierGameTests.arena(ctx, 6);
        // 作者 11-30「矿车主要是利用地形高低差打伤害」：矿车方站在 3 格高的台上，冲锋方在台下
        for (int x = 2; x <= 22; x++) for (int z = 14; z <= 66; z++) for (int y = 1; y <= 3; y++)
            ctx.setBlock(new net.minecraft.core.BlockPos(x, y, z), net.minecraft.world.level.block.Blocks.STONE);
        var world = ctx.getLevel();
        var server = world.getServer();
        PvpBench.team(server, "cartA", ChatFormatting.RED);
        PvpBench.team(server, "rushB", ChatFormatting.BLUE);
        List<String> carts = new ArrayList<>(), rush = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            String n = "cartWraith" + i;
            carts.add(n);
            member(ctx, "preset:troop:null_soldier.spoke", n, "troop:null_wraith_cart.spoke", new Vec3(16.5, 4, 22.5 + i * 7), -90);
        }
        String[] names = {"cartSmoke", "cartFlame", "cartSarge"};
        String[] bots = {"preset:person:smokebomb_.base", "preset:person:FlameFrags.law_war", "preset:person:SargeLAW.bot"};
        for (int i = 0; i < names.length; i++) {
            carts.add(names[i]);
            solo(ctx, bots[i], names[i], i == 1 ? "person:FlameFrags.cart" : null, new Vec3(12.5, 4, 36.5 + i * 8), -90);
        }
        for (int i = 0; i < 6; i++) {
            String n = "rushSword" + i;
            rush.add(n);
            solo(ctx, Players.DEFAULT_BOT, n, McTiers.kitId("sword"), new Vec3(64.5, 1, 22.5 + i * 7), 90);
        }
        long[] began = {-1};
        int[] carts0 = new int[carts.size()];
        UnitTracker[] track = {null};
        ctx.failIfEver(() -> {
            if (began[0] < 0) {
                for (String n : carts) { ServerPlayer p = PvpBench.online(server, n); if (p == null || p.tickCount < 25) return; }
                for (String n : rush) { ServerPlayer p = PvpBench.online(server, n); if (p == null || p.tickCount < 25) return; }
                for (int i = 0; i < carts.size(); i++) {
                    ServerPlayer p = PvpBench.online(server, carts.get(i));
                    PvpBench.release(p);
                    server.getScoreboard().addPlayerToTeam(p.getScoreboardName(), server.getScoreboard().getPlayerTeam("cartA"));
                    ServerPlayer foe = PvpBench.online(server, rush.get(i % rush.size()));
                    NullArmy.unitOf(p).command.hunt(foe.getUUID());
                    carts0[i] = p.getStats().getValue(Stats.ITEM_USED.get(Items.TNT_MINECART));
                }
                for (int i = 0; i < rush.size(); i++) {
                    ServerPlayer p = PvpBench.online(server, rush.get(i));
                    PvpBench.configure(p, "rushB", PvpBench.online(server, carts.get(i % carts.size())).getUUID());
                    PvpBench.release(p);
                }
                if (UnitTracker.wanted()) track[0] = UnitTracker.start(ctx, null, 20, Set.of());
                began[0] = ctx.getTick();
                return;
            }
            long age = ctx.getTick() - began[0];
            if (age % 20 == 0 && age <= 400) for (String n : carts) {
                ServerPlayer p = PvpBench.online(server, n);
                if (p == null || !p.isAlive()) continue;
                var snap = BrainProbe.of(NullArmy.unitOf(p)).legacy("shadow.snap", io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                var t = snap == null ? null : snap.target();
                SoldierGameTests.log("CART-DIAG t=%d %s equipped=%s ground=%s using=%s defendOnly=%s target=%s dist=%.1f vel=%.2f primary=%s",
                        age, n, snap != null && io.github.noncontextual.playerecho.brain.skill.ranged.TntCart.equipped(snap), p.onGround(), p.isUsingItem(),
                        snap != null && snap.combatDefendOnly, t == null ? "-" : t.visible, t == null ? -1 : t.dist, t == null ? 0 : t.estVel.horizontalLength(),
                        BrainProbe.of(NullArmy.unitOf(p)).primarySkill());
            }
            if (age % 600 == 0 || age >= LENGTH) {
                int placed = 0, aliveA = 0, aliveB = 0;
                for (int i = 0; i < carts.size(); i++) {
                    ServerPlayer p = PvpBench.online(server, carts.get(i));
                    if (p != null && p.isAlive()) { aliveA++; placed += p.getStats().getValue(Stats.ITEM_USED.get(Items.TNT_MINECART)) - carts0[i]; }
                }
                for (String n : rush) { ServerPlayer p = PvpBench.online(server, n); if (p != null && p.isAlive()) aliveB++; }
                SoldierGameTests.log("TNT-SHOWCASE t=%d cartsPlaced(alive)=%d cartTeamAlive=%d/%d rushAlive=%d/%d", age, placed, aliveA, carts.size(), aliveB, rush.size());
            }
            if (age >= LENGTH) {
                for (int i = 0; i < carts.size(); i++) {
                    ServerPlayer p = PvpBench.online(server, carts.get(i));
                    SoldierGameTests.log("TNT-SHOWCASE-PER %s placed=%d alive=%s", carts.get(i), p == null ? -1 : p.getStats().getValue(Stats.ITEM_USED.get(Items.TNT_MINECART)) - carts0[i], p != null && p.isAlive());
                }
                if (track[0] != null) track[0].stop("ac_selfplay_tnt_cart");
                for (String n : carts) PvpBench.dismiss(server, n);
                for (String n : rush) PvpBench.dismiss(server, n);
                SoldierGameTests.finish(ctx);
            }
        });
    }

    /** 2 wraith_spear + 5 wraith_cart vs 召唤出来的 LettuceK（含真实草皮/微坡地形），检验实战矿车发挥与胜负 */
    @GameTest(environment = "fakesoldiers-gametest:ac_selfplay_tnt_cart_lettuce", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3600)
    public void wraithCartAndSpearVsLettuceK(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 12094);
        SoldierGameTests.arena(ctx, 6);
        // 铺真实主世界草皮 + 稀疏短草与 1 格土坡，验证实机主世界地形不再拦矿车点火/落轨
        for (int x = 10; x <= 70; x++) {
            for (int z = 14; z <= 66; z++) {
                ctx.setBlock(new net.minecraft.core.BlockPos(x, 0, z), net.minecraft.world.level.block.Blocks.GRASS_BLOCK);
                if ((x + z) % 5 == 0) ctx.setBlock(new net.minecraft.core.BlockPos(x, 1, z), net.minecraft.world.level.block.Blocks.SHORT_GRASS);
            }
        }
        var world = ctx.getLevel();
        var server = world.getServer();
        PvpBench.team(server, "wraithSquad", ChatFormatting.DARK_PURPLE);
        PvpBench.team(server, "lawBoss", ChatFormatting.BLUE);
        List<String> wraiths = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            String n = "plainSpear" + i;
            wraiths.add(n);
            member(ctx, "preset:troop:null_wraith_spear.spoke", n, null, new Vec3(22.5, 1, 30.5 + i * 8), -90);
        }
        for (int i = 0; i < 5; i++) {
            String n = "plainCart" + i;
            wraiths.add(n);
            member(ctx, "preset:troop:null_wraith_cart.spoke", n, null, new Vec3(18.5, 1, 22.5 + i * 7), -90);
        }
        // 此组用普通 Bot 加两个图腾，对照下组的真实模板召唤。
        member(ctx, "preset:person:LettuceK.law_leader", "LettuceK", null, new Vec3(54.5, 1, 38.5), 90);

        long[] began = {-1};
        int[] carts0 = new int[wraiths.size()];
        ctx.failIfEver(() -> {
            if (began[0] < 0) {
                for (String n : wraiths) { ServerPlayer p = PvpBench.online(server, n); if (p == null || p.tickCount < 25) return; }
                ServerPlayer boss = PvpBench.online(server, "LettuceK");
                if (boss == null || boss.tickCount < 25) return;
                // 给 LettuceK 补上模板首领的 2 个普通图腾
                boss.getInventory().add(new net.minecraft.world.item.ItemStack(Items.TOTEM_OF_UNDYING));
                boss.getInventory().add(new net.minecraft.world.item.ItemStack(Items.TOTEM_OF_UNDYING));
                PvpBench.release(boss);
                server.getScoreboard().addPlayerToTeam(boss.getScoreboardName(), server.getScoreboard().getPlayerTeam("lawBoss"));
                for (int i = 0; i < wraiths.size(); i++) {
                    ServerPlayer p = PvpBench.online(server, wraiths.get(i));
                    PvpBench.release(p);
                    server.getScoreboard().addPlayerToTeam(p.getScoreboardName(), server.getScoreboard().getPlayerTeam("wraithSquad"));
                    NullArmy.unitOf(p).command.hunt(boss.getUUID());
                    carts0[i] = p.getStats().getValue(Stats.ITEM_USED.get(Items.TNT_MINECART));
                }
                NullArmy.unitOf(boss).command.hunt(PvpBench.online(server, wraiths.getFirst()).getUUID());
                began[0] = ctx.getTick();
                return;
            }
            long age = ctx.getTick() - began[0];
            ServerPlayer boss = PvpBench.online(server, "LettuceK");
            boolean bossAlive = boss != null && boss.isAlive();
            if (age % 300 == 0 || !bossAlive || age >= 3000) {
                int placed = 0, aliveW = 0;
                for (int i = 0; i < wraiths.size(); i++) {
                    ServerPlayer p = PvpBench.online(server, wraiths.get(i));
                    if (p != null && p.isAlive()) aliveW++;
                    if (p != null) placed += p.getStats().getValue(Stats.ITEM_USED.get(Items.TNT_MINECART)) - carts0[i];
                }
                SoldierGameTests.log("LETTUCE-MATCH t=%d bossAlive=%s bossHp=%.1f wraithAlive=%d/7 cartsPlaced=%d",
                        age, bossAlive, boss == null ? -1f : boss.getHealth(), aliveW, placed);
                if (!bossAlive || aliveW == 0 || age >= 3000) {
                    for (int i = 0; i < wraiths.size(); i++) {
                        ServerPlayer p = PvpBench.online(server, wraiths.get(i));
                        SoldierGameTests.log("LETTUCE-PER %s placed=%d alive=%s", wraiths.get(i),
                                p == null ? -1 : p.getStats().getValue(Stats.ITEM_USED.get(Items.TNT_MINECART)) - carts0[i], p != null && p.isAlive());
                    }
                    for (String n : wraiths) PvpBench.dismiss(server, n);
                    PvpBench.dismiss(server, "LettuceK");
                    ctx.assertTrue(!bossAlive, "2 wraith_spear + 5 wraith_cart should defeat LettuceK");
                    SoldierGameTests.finish(ctx);
                }
            }
        });
    }

    /** 2 wraith_spear + 5 wraith_cart vs 真实 BossSummons 召唤的 LettuceK（原版地形：起伏土坡 + 浅河水面 + 树干/树叶 + 石堆 + 草丛） */
    @GameTest(environment = "fakesoldiers-gametest:ac_selfplay_tnt_cart_summoned", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4800)
    public void wraithCartAndSpearVsSummonedLettuceK(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 12097);
        SoldierGameTests.arena(ctx, 6);
        // 构造真实原版主世界地形：起伏草坡（Y=0..2）、一条 4 格宽浅河（含水方块与河岸斜坡）、几棵橡树与石堆、短草
        for (int x = 10; x <= 70; x++) {
            for (int z = 14; z <= 66; z++) {
                // 中间 z=34..37 开一条斜向浅溪（x=28..50），检验水中拉弓/拉弩/游泳上岸不再卡死
                boolean river = x >= 28 && x <= 50 && Math.abs((z - 36) - (x - 39) / 6) <= 1;
                if (river) {
                    ctx.setBlock(new net.minecraft.core.BlockPos(x, 0, z), net.minecraft.world.level.block.Blocks.WATER);
                    continue;
                }
                int hill = 0;
                if (x >= 26 && x <= 48 && z >= 44 && z <= 56) hill = (x >= 30 && x <= 44 && z >= 47 && z <= 53) ? 2 : 1;
                else if (x >= 32 && x <= 46 && z >= 20 && z <= 30) hill = 1;
                for (int y = 0; y < hill; y++) {
                    ctx.setBlock(new net.minecraft.core.BlockPos(x, y, z), net.minecraft.world.level.block.Blocks.DIRT);
                }
                ctx.setBlock(new net.minecraft.core.BlockPos(x, hill, z), net.minecraft.world.level.block.Blocks.GRASS_BLOCK);
                if ((x + z) % 5 == 0) {
                    ctx.setBlock(new net.minecraft.core.BlockPos(x, hill + 1, z), net.minecraft.world.level.block.Blocks.SHORT_GRASS);
                }
            }
        }
        // 放 3 棵橡树（原木 + 3×3 树冠）和 2 处原石掩体，检验真实遮挡与弹道/寻路
        for (int[] tree : new int[][]{{31, 1, 25}, {44, 2, 50}, {38, 1, 45}}) {
            int tx = tree[0], ty = tree[1], tz = tree[2];
            for (int y = 1; y <= 4; y++) ctx.setBlock(new net.minecraft.core.BlockPos(tx, ty + y, tz), net.minecraft.world.level.block.Blocks.OAK_LOG);
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                ctx.setBlock(new net.minecraft.core.BlockPos(tx + dx, ty + 3, tz + dz), net.minecraft.world.level.block.Blocks.OAK_LEAVES);
                ctx.setBlock(new net.minecraft.core.BlockPos(tx + dx, ty + 4, tz + dz), net.minecraft.world.level.block.Blocks.OAK_LEAVES);
            }
            ctx.setBlock(new net.minecraft.core.BlockPos(tx, ty + 5, tz), net.minecraft.world.level.block.Blocks.OAK_LEAVES);
        }
        for (int[] rock : new int[][]{{35, 1, 30}, {46, 1, 41}}) {
            ctx.setBlock(new net.minecraft.core.BlockPos(rock[0], rock[1], rock[2]), net.minecraft.world.level.block.Blocks.COBBLESTONE);
            ctx.setBlock(new net.minecraft.core.BlockPos(rock[0] + 1, rock[1], rock[2]), net.minecraft.world.level.block.Blocks.COBBLESTONE);
        }
        var world = ctx.getLevel();
        var server = world.getServer();
        var src = server.createCommandSourceStack().withSuppressedOutput();
        PvpBench.team(server, "wraithSquad", ChatFormatting.DARK_PURPLE);
        List<String> wraiths = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            String n = "raidSpear" + i;
            wraiths.add(n);
            member(ctx, "preset:troop:null_wraith_spear.spoke", n, null, new Vec3(22.5, 1, 30.5 + i * 8), -90);
        }
        for (int i = 0; i < 5; i++) {
            String n = "raidCart" + i;
            wraiths.add(n);
            member(ctx, "preset:troop:null_wraith_cart.spoke", n, null, new Vec3(18.5, 1, 22.5 + i * 7), -90);
        }

        var bossKind = io.github.noncontextual.playerecho.boss.JamatoBoss.resolve("LettuceK");
        ctx.assertTrue(bossKind != null, "LettuceK summonable must exist");
        boolean[] summoned = {false}, done = {false};
        long[] began = {-1};
        int[] carts0 = new int[wraiths.size()];
        int[] peakLaw = {0};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            if (!summoned[0]) {
                for (String n : wraiths) { ServerPlayer p = PvpBench.online(server, n); if (p == null || p.tickCount < 25) return; }
                ServerPlayer anchorTarget = PvpBench.online(server, wraiths.getFirst());
                for (int i = 0; i < wraiths.size(); i++) {
                    ServerPlayer p = PvpBench.online(server, wraiths.get(i));
                    PvpBench.release(p);
                    server.getScoreboard().addPlayerToTeam(p.getScoreboardName(), server.getScoreboard().getPlayerTeam("wraithSquad"));
                    carts0[i] = p.getStats().getValue(Stats.ITEM_USED.get(Items.TNT_MINECART));
                }
                boolean ok = bossKind.summon(src.withLevel(world), ctx.absoluteVec(new Vec3(54.5, 1, 38.5)), anchorTarget, true,
                        msg -> SoldierGameTests.log("SUMMON-LETTUCEK %s", msg));
                ctx.assertTrue(ok, "BossSummons LettuceK should succeed");
                summoned[0] = true;
                return;
            }
            ServerPlayer boss = PvpBench.online(server, "LettuceK");
            if (began[0] < 0) {
                if (boss == null) return;
                assertLeader(ctx, boss, "lettucek");
                began[0] = ctx.getTick();
                for (String n : wraiths) {
                    ServerPlayer p = PvpBench.online(server, n);
                    if (p != null) NullArmy.unitOf(p).command.hunt(boss.getUUID());
                }
                return;
            }
            long age = ctx.getTick() - began[0];
            boolean bossAlive = boss != null && boss.isAlive();
            int lawOthers = 0;
            for (ServerPlayer pl : server.getPlayerList().getPlayers()) {
                if (pl.isAlive() && !wraiths.contains(pl.getGameProfile().name()) && !"LettuceK".equals(pl.getGameProfile().name())) {
                    lawOthers++;
                }
            }
            if (lawOthers > peakLaw[0]) peakLaw[0] = lawOthers;
            if (age % 300 == 0 || !bossAlive || age >= 4200) {
                int placed = 0, aliveW = 0;
                for (int i = 0; i < wraiths.size(); i++) {
                    ServerPlayer p = PvpBench.online(server, wraiths.get(i));
                    if (p != null && p.isAlive()) aliveW++;
                    if (p != null) placed += p.getStats().getValue(Stats.ITEM_USED.get(Items.TNT_MINECART)) - carts0[i];
                }
                SoldierGameTests.log("SUMMONED-LETTUCE-MATCH t=%d bossAlive=%s bossHp=%.1f lawMinions=%d(peak=%d) wraithAlive=%d/7 cartsPlaced=%d",
                        age, bossAlive, boss == null ? -1f : boss.getHealth(), lawOthers, peakLaw[0], aliveW, placed);
                if (!bossAlive || aliveW == 0 || age >= 4200) {
                    done[0] = true;
                    for (int i = 0; i < wraiths.size(); i++) {
                        ServerPlayer p = PvpBench.online(server, wraiths.get(i));
                        SoldierGameTests.log("SUMMONED-LETTUCE-PER %s placed=%d alive=%s", wraiths.get(i),
                                p == null ? -1 : p.getStats().getValue(Stats.ITEM_USED.get(Items.TNT_MINECART)) - carts0[i], p != null && p.isAlive());
                    }
                    int lawKilled = Math.max(0, peakLaw[0] - lawOthers) + (bossAlive ? 0 : 1);
                    for (String n : wraiths) PvpBench.dismiss(server, n);
                    bossKind.remove(src, msg -> SoldierGameTests.log("SUMMON-REMOVE %s", msg));
                    ctx.assertTrue(placed >= 15, "Wraith cart squad should deploy >=15 carts on vanilla terrain, got " + placed);
                    ctx.assertTrue(!bossAlive || lawKilled >= 8, "7 Wraiths should either kill LettuceK or inflict >=8 LAW kills, got " + lawKilled);
                    ctx.assertTrue(aliveW >= 5, "Wraith squad should maintain >=5/7 alive on vanilla terrain, got " + aliveW);
                    SoldierGameTests.finish(ctx);
                }
            }
        });
    }

    /** 8 wraith_cart vs 真实 BossSummons 召唤的 LettuceK 兵团（间隔 30 格，原版地形） */
    @GameTest(environment = "fakesoldiers-gametest:ac_selfplay_tnt_cart_eight", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4800)
    public void eightWraithCartsVsSummonedLettuceK(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 12099);
        SoldierGameTests.arena(ctx, 6);
        for (int x = 10; x <= 70; x++) {
            for (int z = 14; z <= 66; z++) {
                boolean river = x >= 28 && x <= 50 && Math.abs((z - 36) - (x - 39) / 6) <= 1;
                if (river) {
                    ctx.setBlock(new net.minecraft.core.BlockPos(x, 0, z), net.minecraft.world.level.block.Blocks.WATER);
                    continue;
                }
                int hill = 0;
                if (x >= 26 && x <= 48 && z >= 44 && z <= 56) hill = (x >= 30 && x <= 44 && z >= 47 && z <= 53) ? 2 : 1;
                else if (x >= 32 && x <= 46 && z >= 20 && z <= 30) hill = 1;
                for (int y = 0; y < hill; y++) ctx.setBlock(new net.minecraft.core.BlockPos(x, y, z), net.minecraft.world.level.block.Blocks.DIRT);
                ctx.setBlock(new net.minecraft.core.BlockPos(x, hill, z), net.minecraft.world.level.block.Blocks.GRASS_BLOCK);
                if ((x + z) % 5 == 0) ctx.setBlock(new net.minecraft.core.BlockPos(x, hill + 1, z), net.minecraft.world.level.block.Blocks.SHORT_GRASS);
            }
        }
        for (int[] tree : new int[][]{{31, 1, 25}, {44, 2, 50}, {38, 1, 45}}) {
            int tx = tree[0], ty = tree[1], tz = tree[2];
            for (int y = 1; y <= 4; y++) ctx.setBlock(new net.minecraft.core.BlockPos(tx, ty + y, tz), net.minecraft.world.level.block.Blocks.OAK_LOG);
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                ctx.setBlock(new net.minecraft.core.BlockPos(tx + dx, ty + 3, tz + dz), net.minecraft.world.level.block.Blocks.OAK_LEAVES);
                ctx.setBlock(new net.minecraft.core.BlockPos(tx + dx, ty + 4, tz + dz), net.minecraft.world.level.block.Blocks.OAK_LEAVES);
            }
            ctx.setBlock(new net.minecraft.core.BlockPos(tx, ty + 5, tz), net.minecraft.world.level.block.Blocks.OAK_LEAVES);
        }
        for (int[] rock : new int[][]{{35, 1, 30}, {46, 1, 41}}) {
            ctx.setBlock(new net.minecraft.core.BlockPos(rock[0], rock[1], rock[2]), net.minecraft.world.level.block.Blocks.COBBLESTONE);
            ctx.setBlock(new net.minecraft.core.BlockPos(rock[0] + 1, rock[1], rock[2]), net.minecraft.world.level.block.Blocks.COBBLESTONE);
        }
        var world = ctx.getLevel();
        var server = world.getServer();
        var src = server.createCommandSourceStack().withSuppressedOutput();
        PvpBench.team(server, "wraithSquad", ChatFormatting.DARK_PURPLE);
        List<String> wraiths = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            String n = "eightCart" + i;
            wraiths.add(n);
            member(ctx, "preset:troop:null_wraith_cart.spoke", n, null, new Vec3(20.5, 1, 20.5 + i * 5.0), -90);
        }
        var bossKind = io.github.noncontextual.playerecho.boss.JamatoBoss.resolve("LettuceK");
        ctx.assertTrue(bossKind != null, "LettuceK summonable must exist");
        boolean[] summoned = {false}, done = {false};
        long[] began = {-1};
        int[] carts0 = new int[wraiths.size()];
        int[] peakLaw = {0};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            if (!summoned[0]) {
                for (String n : wraiths) { ServerPlayer p = PvpBench.online(server, n); if (p == null || p.tickCount < 25) return; }
                ServerPlayer anchorTarget = PvpBench.online(server, wraiths.getFirst());
                for (int i = 0; i < wraiths.size(); i++) {
                    ServerPlayer p = PvpBench.online(server, wraiths.get(i));
                    PvpBench.release(p);
                    server.getScoreboard().addPlayerToTeam(p.getScoreboardName(), server.getScoreboard().getPlayerTeam("wraithSquad"));
                    carts0[i] = p.getStats().getValue(Stats.ITEM_USED.get(Items.TNT_MINECART));
                }
                // 间隔 30 格：20.5 -> 50.5
                boolean ok = bossKind.summon(src.withLevel(world), ctx.absoluteVec(new Vec3(50.5, 1, 38.5)), anchorTarget, true,
                        msg -> SoldierGameTests.log("SUMMON-8CART %s", msg));
                ctx.assertTrue(ok, "BossSummons LettuceK should succeed");
                summoned[0] = true;
                return;
            }
            ServerPlayer boss = PvpBench.online(server, "LettuceK");
            if (began[0] < 0) {
                if (boss == null) return;
                assertLeader(ctx, boss, "lettucek");
                began[0] = ctx.getTick();
                for (String n : wraiths) {
                    ServerPlayer p = PvpBench.online(server, n);
                    if (p != null) NullArmy.unitOf(p).command.hunt(boss.getUUID());
                }
                return;
            }
            long age = ctx.getTick() - began[0];
            boolean bossAlive = boss != null && boss.isAlive();
            int lawOthers = 0;
            for (ServerPlayer pl : server.getPlayerList().getPlayers()) {
                if (pl.isAlive() && !wraiths.contains(pl.getGameProfile().name()) && !"LettuceK".equals(pl.getGameProfile().name())) {
                    lawOthers++;
                }
            }
            if (lawOthers > peakLaw[0]) peakLaw[0] = lawOthers;
            if (age % 300 == 0 || !bossAlive || age >= 4200) {
                int placed = 0, aliveW = 0;
                for (int i = 0; i < wraiths.size(); i++) {
                    ServerPlayer p = PvpBench.online(server, wraiths.get(i));
                    if (p != null && p.isAlive()) aliveW++;
                    if (p != null) placed += p.getStats().getValue(Stats.ITEM_USED.get(Items.TNT_MINECART)) - carts0[i];
                }
                SoldierGameTests.log("8CART-MATCH t=%d bossAlive=%s bossHp=%.1f lawMinions=%d(peak=%d) wraithAlive=%d/8 cartsPlaced=%d",
                        age, bossAlive, boss == null ? -1f : boss.getHealth(), lawOthers, peakLaw[0], aliveW, placed);
                if (!bossAlive || aliveW == 0 || age >= 4200) {
                    done[0] = true;
                    for (int i = 0; i < wraiths.size(); i++) {
                        ServerPlayer p = PvpBench.online(server, wraiths.get(i));
                        SoldierGameTests.log("8CART-PER %s placed=%d alive=%s", wraiths.get(i),
                                p == null ? -1 : p.getStats().getValue(Stats.ITEM_USED.get(Items.TNT_MINECART)) - carts0[i], p != null && p.isAlive());
                    }
                    int lawKilled = Math.max(0, peakLaw[0] - lawOthers) + (bossAlive ? 0 : 1);
                    for (String n : wraiths) PvpBench.dismiss(server, n);
                    bossKind.remove(src, msg -> SoldierGameTests.log("8CART-REMOVE %s", msg));
                    ctx.assertTrue(placed >= 20, "8 cart Wraiths should deploy >=20 carts, got " + placed);
                    ctx.assertTrue(!bossAlive || lawKilled >= 10, "8 cart Wraiths should defeat LettuceK or inflict >=10 LAW kills, got " + lawKilled);
                    SoldierGameTests.finish(ctx);
                }
            }
        });
    }

    /** Wemmbu + LettuceK(40人兵团) + 6 Wraith(wraith_cart) 三方原版地形大混战 */
    @GameTest(environment = "fakesoldiers-gametest:ac_selfplay_tnt_cart_wemmbu", structure = "fakesoldiers-gametest:arena_open", maxTicks = 5200)
    public void wemmbuLettuceKSixWraithBrawl(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 120915);
        SoldierGameTests.arena(ctx, 6);
        for (int x = 10; x <= 70; x++) {
            for (int z = 14; z <= 66; z++) {
                boolean river = x >= 28 && x <= 50 && Math.abs((z - 36) - (x - 39) / 6) <= 1;
                if (river) {
                    ctx.setBlock(new net.minecraft.core.BlockPos(x, 0, z), net.minecraft.world.level.block.Blocks.WATER);
                    continue;
                }
                int hill = 0;
                if (x >= 26 && x <= 48 && z >= 44 && z <= 56) hill = (x >= 30 && x <= 44 && z >= 47 && z <= 53) ? 2 : 1;
                else if (x >= 32 && x <= 46 && z >= 20 && z <= 30) hill = 1;
                for (int y = 0; y < hill; y++) ctx.setBlock(new net.minecraft.core.BlockPos(x, y, z), net.minecraft.world.level.block.Blocks.DIRT);
                ctx.setBlock(new net.minecraft.core.BlockPos(x, hill, z), net.minecraft.world.level.block.Blocks.GRASS_BLOCK);
                if ((x + z) % 5 == 0) ctx.setBlock(new net.minecraft.core.BlockPos(x, hill + 1, z), net.minecraft.world.level.block.Blocks.SHORT_GRASS);
            }
        }
        var world = ctx.getLevel();
        var server = world.getServer();
        var src = server.createCommandSourceStack().withSuppressedOutput();
        PvpBench.team(server, "wraithSquad", ChatFormatting.DARK_PURPLE);
        List<String> wraiths = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            String n = "brawlCart" + i;
            wraiths.add(n);
            member(ctx, "preset:troop:null_wraith_cart.spoke", n, null, new Vec3(18.5, 1, 22.5 + i * 6.0), -90);
        }
        var lettuceKind = io.github.noncontextual.playerecho.boss.JamatoBoss.resolve("LettuceK");
        var wemmbuKind = io.github.noncontextual.playerecho.boss.JamatoBoss.resolve("Wemmbu");
        ctx.assertTrue(lettuceKind != null && wemmbuKind != null, "LettuceK and Wemmbu summonables must exist");
        boolean[] summoned = {false}, done = {false};
        long[] began = {-1};
        int[] carts0 = new int[wraiths.size()];
        int[] echest0 = new int[wraiths.size()];
        int[] peakLaw = {0};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            if (!summoned[0]) {
                for (String n : wraiths) { ServerPlayer p = PvpBench.online(server, n); if (p == null || p.tickCount < 25) return; }
                ServerPlayer anchor = PvpBench.online(server, wraiths.getFirst());
                for (int i = 0; i < wraiths.size(); i++) {
                    ServerPlayer p = PvpBench.online(server, wraiths.get(i));
                    PvpBench.release(p);
                    server.getScoreboard().addPlayerToTeam(p.getScoreboardName(), server.getScoreboard().getPlayerTeam("wraithSquad"));
                    carts0[i] = p.getStats().getValue(Stats.ITEM_USED.get(Items.TNT_MINECART));
                    echest0[i] = p.getStats().getValue(Stats.ITEM_USED.get(Items.ENDER_CHEST))
                            + p.getStats().getValue(Stats.ITEM_USED.get(Items.RED_SHULKER_BOX));
                }
                ctx.assertTrue(lettuceKind.summon(src.withLevel(world), ctx.absoluteVec(new Vec3(54.5, 1, 38.5)), anchor, true,
                        msg -> SoldierGameTests.log("BRAWL-LETTUCE %s", msg)), "summon LettuceK");
                ctx.assertTrue(wemmbuKind.summon(src.withLevel(world), ctx.absoluteVec(new Vec3(36.5, 1, 18.5)), anchor, false,
                        msg -> SoldierGameTests.log("BRAWL-WEMMBU %s", msg)), "summon Wemmbu");
                summoned[0] = true;
                return;
            }
            ServerPlayer lettuce = PvpBench.online(server, "LettuceK");
            ServerPlayer wemmbu = PvpBench.online(server, "Wemmbu");
            if (began[0] < 0) {
                if (lettuce == null || wemmbu == null) return;
                assertLeader(ctx, lettuce, "lettucek");
                // Wemmbu 不再是召唤领袖（protocols_1217 §8：army none 改为独立 Bot，summon 保留为别名）
                var w = NullArmy.unitOf(wemmbu);
                ctx.assertTrue(w != null && io.github.noncontextual.playerecho.army.SoloBots.is(wemmbu) && wemmbuKind.id().equals(w.spec.bot()), "Wemmbu is the standalone Bot " + wemmbuKind.id() + ": " + (w == null ? null : w.spec));
                began[0] = ctx.getTick();
                for (String n : wraiths) {
                    ServerPlayer p = PvpBench.online(server, n);
                    if (p != null) NullArmy.unitOf(p).command.hunt(lettuce.getUUID());
                }
                return;
            }
            long age = ctx.getTick() - began[0];
            boolean lAlive = lettuce != null && lettuce.isAlive();
            boolean wAlive = wemmbu != null && wemmbu.isAlive();
            int lawOthers = 0;
            for (ServerPlayer pl : server.getPlayerList().getPlayers()) {
                String nm = pl.getGameProfile().name();
                if (pl.isAlive() && !wraiths.contains(nm) && !"LettuceK".equals(nm) && !"Wemmbu".equals(nm)) lawOthers++;
            }
            if (lawOthers > peakLaw[0]) peakLaw[0] = lawOthers;
            int aliveW = 0, placed = 0, echests = 0;
            for (int i = 0; i < wraiths.size(); i++) {
                ServerPlayer p = PvpBench.online(server, wraiths.get(i));
                if (p != null && p.isAlive()) aliveW++;
                if (p != null) {
                    placed += p.getStats().getValue(Stats.ITEM_USED.get(Items.TNT_MINECART)) - carts0[i];
                    echests += p.getStats().getValue(Stats.ITEM_USED.get(Items.ENDER_CHEST))
                            + p.getStats().getValue(Stats.ITEM_USED.get(Items.RED_SHULKER_BOX)) - echest0[i];
                }
            }
            int factionsAlive = (aliveW > 0 ? 1 : 0) + (wAlive ? 1 : 0) + ((lAlive || lawOthers > 0) ? 1 : 0);
            if (age % 300 == 0 || factionsAlive <= 1 || age >= 4600) {
                SoldierGameTests.log("BRAWL t=%d wemmbu=%s(hp=%.1f) lettuce=%s(hp=%.1f) law=%d/%d wraith=%d/6 carts=%d echests=%d",
                        age, wAlive, wemmbu == null ? -1f : wemmbu.getHealth(), lAlive, lettuce == null ? -1f : lettuce.getHealth(),
                        lawOthers, peakLaw[0], aliveW, placed, echests);
                if (factionsAlive <= 1 || age >= 4600) {
                    done[0] = true;
                    for (int i = 0; i < wraiths.size(); i++) {
                        ServerPlayer p = PvpBench.online(server, wraiths.get(i));
                        SoldierGameTests.log("BRAWL-WRAITH %s alive=%s carts=%d echest=%d", wraiths.get(i),
                                p != null && p.isAlive(),
                                p == null ? -1 : p.getStats().getValue(Stats.ITEM_USED.get(Items.TNT_MINECART)) - carts0[i],
                                p == null ? -1 : p.getStats().getValue(Stats.ITEM_USED.get(Items.ENDER_CHEST))
                                        + p.getStats().getValue(Stats.ITEM_USED.get(Items.RED_SHULKER_BOX)) - echest0[i]);
                    }
                    for (String n : wraiths) PvpBench.dismiss(server, n);
                    lettuceKind.remove(src, msg -> {});
                    wemmbuKind.remove(src, msg -> {});
                    SoldierGameTests.finish(ctx);
                }
            }
        });
    }

    // ---- tnt_friendly_avoid_1210 §4.2：射爆场上停着的 TNT 矿车 ----

    /** 车在 3 名敌人旁边（不在射手对目标的射线上）、射手在 31 格外拿火焰弓：射爆，敌人吃爆炸，射手不吃 */
    @GameTest(environment = "fakesoldiers-gametest:ac_tnt_detonate", structure = "fakesoldiers-gametest:arena_open", maxTicks = 700)
    public void detonatesRestingCartBesideEnemies(GameTestHelper ctx) {
        detonateScene(ctx, 12101, new Vec3(45.5, 1, 31.5), true);
    }

    /** 对照：车旁没有敌人（离敌 29 格）不射 */
    @GameTest(environment = "fakesoldiers-gametest:ac_tnt_detonate_control", structure = "fakesoldiers-gametest:arena_open", maxTicks = 700)
    public void leavesRestingCartWithNoEnemyNear(GameTestHelper ctx) {
        detonateScene(ctx, 12102, new Vec3(70.5, 1, 31.5), false);
    }

    private static void detonateScene(GameTestHelper ctx, long seed, Vec3 cartAt, boolean expect) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.arena(ctx, 6);
        var world = ctx.getLevel();
        var server = world.getServer();
        var src = server.createCommandSourceStack().withSuppressedOutput();
        PvpBench.team(server, "detA", ChatFormatting.RED);
        PvpBench.team(server, "detB", ChatFormatting.BLUE);
        String shooter = "detShooter" + (expect ? "" : "C");
        List<String> foes = new ArrayList<>();
        solo(ctx, Players.DEFAULT_BOT, shooter, McTiers.kitId("sword"), new Vec3(40.5, 1, 62.5), 180);
        for (int i = 0; i < 3; i++) {
            String n = "detFoe" + (expect ? "" : "C") + i;
            foes.add(n);
            solo(ctx, Players.DEFAULT_BOT, n, McTiers.kitId("sword"), new Vec3(39.5 + 2 * i, 1, 31.5), 0);
        }
        long[] began = {-1};
        boolean[] cartSkill = {false}, foeBlasted = {false}, shooterBlasted = {false};
        ctx.failIfEver(() -> {
            ServerPlayer me = PvpBench.online(server, shooter);
            if (began[0] < 0) {
                if (me == null || me.tickCount < 25) return;
                for (String n : foes) { ServerPlayer p = PvpBench.online(server, n); if (p == null || p.tickCount < 25) return; }
                for (String n : foes) {
                    ServerPlayer p = PvpBench.online(server, n);
                    PvpBench.configure(p, "detB", null);
                    // 站着不动的靶子：空手、移速与跳跃归零（待命兵会被收进旁观，不能当靶）
                    p.getInventory().clearContent();
                    p.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED).setBaseValue(0);
                    p.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.JUMP_STRENGTH).setBaseValue(0);
                    PvpBench.release(p);
                }
                PvpBench.configure(me, "detA", PvpBench.online(server, foes.get(1)).getUUID());
                var bow = new net.minecraft.world.item.ItemStack(Items.BOW);
                bow.enchant(world.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
                        .getOrThrow(net.minecraft.world.item.enchantment.Enchantments.FLAME), 1);
                me.getInventory().add(bow);
                me.getInventory().add(new net.minecraft.world.item.ItemStack(Items.ARROW, 32));
                Vec3 c = ctx.absoluteVec(cartAt);
                server.getCommands().performPrefixedCommand(src, String.format(java.util.Locale.ROOT, "summon minecraft:tnt_minecart %.2f %.2f %.2f", c.x, c.y, c.z));
                PvpBench.release(me);
                began[0] = ctx.getTick();
                return;
            }
            long age = ctx.getTick() - began[0];
            if (me != null && "tntCart".equals(BrainProbe.of(NullArmy.unitOf(me)).primarySkill())) cartSkill[0] = true;
            for (String n : foes) {
                ServerPlayer p = PvpBench.online(server, n);
                var ls = p == null ? null : p.getLastDamageSource();
                if (p != null && p.hurtTime > 0 && ls != null && ls.is(net.minecraft.tags.DamageTypeTags.IS_EXPLOSION)) foeBlasted[0] = true;
            }
            var mls = me == null ? null : me.getLastDamageSource();
            if (me != null && me.hurtTime > 0 && mls != null && mls.is(net.minecraft.tags.DamageTypeTags.IS_EXPLOSION)) shooterBlasted[0] = true;
            int carts = world.getEntitiesOfClass(net.minecraft.world.entity.vehicle.minecart.MinecartTNT.class, ctx.getBounds()).size();
            boolean done = expect ? carts == 0 && age > 20 || age >= 500 : age >= 400;
            if (!done) return;
            SoldierGameTests.log("TNT-DETONATE expect=%s age=%d cartsLeft=%d tntCartSkill=%s foeBlasted=%s shooterBlasted=%s", expect, age, carts, cartSkill[0], foeBlasted[0], shooterBlasted[0]);
            ctx.assertTrue(!shooterBlasted[0], "the shooter was caught in its own detonation");
            if (expect) {
                ctx.assertTrue(carts == 0, "the cart beside the enemies is still there after " + age + " ticks");
                ctx.assertTrue(cartSkill[0], "the cart went off but not through the detonate option (tntCart never primary)");
                ctx.assertTrue(foeBlasted[0], "no enemy took explosion damage");
            } else {
                ctx.assertTrue(carts == 1, "the control cart (no enemy near) was set off: carts left " + carts);
                ctx.assertTrue(!cartSkill[0], "chose the detonate option with no enemy near the cart");
            }
            PvpBench.dismiss(server, shooter);
            for (String n : foes) PvpBench.dismiss(server, n);
            SoldierGameTests.finish(ctx);
        });
    }
}
