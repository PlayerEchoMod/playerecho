package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.TargetMemory;
import io.github.noncontextual.playerecho.brain.perception.HitCue;
import io.github.noncontextual.playerecho.brain.perception.Seen;
import io.github.noncontextual.playerecho.brain.perception.LosCache;
import io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder;
import io.github.noncontextual.playerecho.brain.perception.Visibility;
import io.github.noncontextual.playerecho.mixin.LivingEntityAccessor;
import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import java.util.UUID;

/** Client-visible inputs and the shared cache, using unconnected players to avoid combat noise. */
public class VisibilityGameTests {
    @GameTest(environment = "fakesoldiers-gametest:visibility", structure = "fakesoldiers-gametest:arena")
    public void seen_pearl_flight(GameTestHelper ctx) {
        var observer = serverPlayer(ctx, ctx.getLevel(), "vis_pearl");
        var owner = serverPlayer(ctx, ctx.getLevel(), "vis_throw");
        at(ctx, observer, 5.5, 1, 12.5);
        at(ctx, owner, 15.5, 1, 12.5);
        var pearl = new net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl(
                ctx.getLevel(), owner, new ItemStack(Items.ENDER_PEARL));
        pearl.setPos(owner.getEyePosition());
        pearl.setDeltaMovement(1.2, 0.9, 0);
        var memory = new TargetMemory(new TargetMemory.Params(10, 120, 3, 1.5));
        memory.track(owner.getId());
        var vision = new Seen(61, 45);
        observer.setYRot(90);
        HitCue.flyingPearl(observer, owner, vision, memory, 1);
        ctx.assertTrue(!memory.known(), "off screen");
        observer.setYRot(-90);
        var wall = new BlockPos(10, 2, 12);
        ctx.setBlock(wall, Blocks.STONE);
        HitCue.flyingPearl(observer, owner, vision, memory, 2);
        ctx.assertTrue(!memory.known(), "blocked by stone");
        ctx.setBlock(wall, Blocks.AIR);
        HitCue.flyingPearl(observer, owner, vision, memory, 3);
        ctx.assertTrue(memory.known() && !memory.seen() && memory.belief(3).x() > observer.getX() + 48, "visible escape");
        ctx.succeed();
    }

    @GameTest(environment = "fakesoldiers-gametest:visibility", structure = "fakesoldiers-gametest:arena")
    public void seen_inventory_cooldowns(GameTestHelper ctx) {
        var p = new ServerPlayer(ctx.getLevel().getServer(), ctx.getLevel(),
                new GameProfile(UUID.randomUUID(), "vis_cooldown"), ClientInformation.createDefault()) {
            @Override protected net.minecraft.world.item.ItemCooldowns createItemCooldowns() {
                return new net.minecraft.world.item.ItemCooldowns();
            }
        };
        at(ctx, p, 5.5, 1, 12.5);
        var wind = new ItemStack(Items.WIND_CHARGE);
        var pearl = new ItemStack(Items.ENDER_PEARL);
        p.getInventory().setItem(2, wind);
        p.getInventory().setItem(12, pearl);
        p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        p.getCooldowns().addCooldown(wind, 11);
        p.getCooldowns().addCooldown(pearl, 38);
        p.getCooldowns().addCooldown(p.getOffhandItem(), 8);
        p.getCooldowns().tick();
        var s = new Snapshot();
        new SnapshotBuilder().build(s, ctx.getLevel().getServer().getTickCount(), p, null, false, 0, new Snapshot.ActionReport(), 3);
        ctx.assertTrue(s.self.cooldownTicks(ItemIds.WIND) == 10 && s.self.cooldownTicks(ItemIds.PEARL) == 37
                && s.self.cooldownTicks(ItemIds.SHIELD) == 7, s.self.itemCooldowns.toString());
        ctx.succeed();
    }

    @GameTest(environment = "fakesoldiers-gametest:visibility", structure = "fakesoldiers-gametest:arena")
    public void glass_and_bars(GameTestHelper ctx) {
        blocks(ctx, true, Blocks.GLASS, Blocks.GLASS_PANE, Blocks.WHITE_STAINED_GLASS, Blocks.TINTED_GLASS,
                Blocks.IRON_BARS, Blocks.OAK_FENCE, Blocks.OAK_LEAVES);
    }

    @GameTest(environment = "fakesoldiers-gametest:visibility", structure = "fakesoldiers-gametest:arena")
    public void stone_wall(GameTestHelper ctx) {
        blocks(ctx, false, Blocks.STONE);
    }

    private static void blocks(GameTestHelper ctx, boolean expected, Block... blocks) {
        Player observer = player(ctx, 5.5, 1, 12.5), target = player(ctx, 15.5, 1, 12.5);
        for (Block block : blocks) {
            for (int y = 1; y <= 4; y++) for (int z = 10; z <= 14; z++) ctx.setBlock(new BlockPos(10, y, z), block);
            LosCache.clear();
            ctx.assertTrue(LosCache.canSee(observer, target, 4, true) == expected, "visibility through " + block);
            ctx.assertTrue(LosCache.stats()[0] == 1, "must use exactly one ray through " + block);
        }
        if (expected) {
            ctx.setBlock(new BlockPos(10, 2, 12), Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.OPEN, true));
            LosCache.clear();
            ctx.assertTrue(LosCache.canSee(observer, target, 4, true), "open trapdoor is a see-through visual approximation");
        }
        ctx.succeed();
    }

    @GameTest(environment = "fakesoldiers-gametest:visibility", structure = "fakesoldiers-gametest:arena")
    public void invisible_armor_and_hands(GameTestHelper ctx) {
        Player observer = player(ctx, 5.5, 1, 12.5), target = player(ctx, 15.5, 1, 12.5);
        target.setInvisible(true);
        target.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        ctx.assertTrue(LosCache.canSee(observer, target, 4, true), "invisible armor must remain visible nearby");
        at(ctx, target, 65.5, 1, 12.5);
        ctx.assertTrue(!LosCache.canSee(observer, target, 4, true), "invisible armor must have reduced range even with a positive cache");
        target.setInvisible(false);
        ctx.assertTrue(Visibility.detectable(observer, target), "normal player at the same distance must be detectable");
        target.setInvisible(true);
        target.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
        target.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
        at(ctx, target, 15.5, 1, 12.5);
        ctx.assertTrue(Visibility.detectable(observer, target), "held items render while invisible");
        ctx.assertTrue(!Visibility.position(observer, target, 61, 45), "invisibility must hide the nametag");
        ctx.succeed();
    }

    @GameTest(environment = "fakesoldiers-gametest:visibility", structure = "fakesoldiers-gametest:arena")
    public void invisible_particles(GameTestHelper ctx) {
        Player observer = player(ctx, 5.5, 1, 12.5), target = player(ctx, 7.5, 1, 12.5);
        target.setInvisible(true);
        var swirls = LivingEntityAccessor.fakesoldiers$potionSwirls();
        target.getEntityData().set(swirls, List.of(new MobEffectInstance(MobEffects.INVISIBILITY, 200).getParticleOptions()));
        ctx.assertTrue(LosCache.canSee(observer, target, 4, true), "nearby invisible particles provide a position");
        ctx.assertTrue(!Visibility.body(observer, target, 4, true), "particles must not provide body cues");
        at(ctx, target, 13.5, 1, 12.5);
        ctx.assertTrue(!LosCache.canSee(observer, target, 4, true), "fully invisible player beyond short range");
        at(ctx, target, 7.5, 1, 12.5);
        target.getEntityData().set(swirls, List.of());
        ctx.assertTrue(!LosCache.canSee(observer, target, 4, true), "hidden particles provide no visual input");
        ctx.succeed();
    }

    @GameTest(environment = "fakesoldiers-gametest:visibility", structure = "fakesoldiers-gametest:arena")
    public void friendly_invisibles(GameTestHelper ctx) {
        Player observer = player(ctx, 5.5, 1, 12.5), target = player(ctx, 25.5, 1, 12.5);
        var scoreboard = ctx.getLevel().getScoreboard();
        var team = scoreboard.addPlayerTeam("vis_" + observer.getId());
        try {
            scoreboard.addPlayerToTeam(observer.getScoreboardName(), team);
            scoreboard.addPlayerToTeam(target.getScoreboardName(), team);
            target.setInvisible(true);
            team.setSeeFriendlyInvisibles(false);
            ctx.assertTrue(!Visibility.detectable(observer, target), "friendly invisibles disabled");
            team.setSeeFriendlyInvisibles(true);
            ctx.assertTrue(Visibility.detectable(observer, target), "friendly invisibles enabled: translucent teammate");
        } finally {
            scoreboard.removePlayerTeam(team);
        }
        ctx.succeed();
    }

    @GameTest(environment = "fakesoldiers-gametest:visibility", structure = "fakesoldiers-gametest:arena")
    public void glowing_wall_and_vertical_fov(GameTestHelper ctx) {
        ServerPlayer observer = serverPlayer(ctx, ctx.getLevel(), "vis_glow");
        at(ctx, observer, 5.5, 1, 12.5);
        Player target = player(ctx, 15.5, 1, 12.5);
        target.setShiftKeyDown(true);
        target.setGlowingTag(true);
        for (int y = 1; y <= 4; y++) ctx.setBlock(new BlockPos(10, y, 12), Blocks.STONE);
        ctx.assertTrue(Visibility.position(observer, target, 61, 45), "glowing position passes through a wall");
        ctx.assertTrue(!Visibility.body(observer, target, 4, true), "glowing does not reveal body cues through walls");
        target.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_SWORD));
        target.setYHeadRot(75);
        target.swinging = true;
        Snapshot snapshot = new Snapshot();
        var builder = new SnapshotBuilder();
        long now = ctx.getLevel().getServer().getTickCount();
        builder.build(snapshot, now, observer, target, false, 0, new Snapshot.ActionReport(), 3, null, true);
        ctx.assertTrue(snapshot.targets.isEmpty(), "without a position cue the wall hides the target");
        var outline = new io.github.noncontextual.playerecho.brain.core.Vec3(target.getX(), target.getY(), target.getZ());
        builder.build(snapshot, now, observer, target, false, 0, new Snapshot.ActionReport(), 3, outline, true);
        ctx.assertTrue(snapshot.targets.size() == 1, "the visible outline supplies a position");
        var enemy = snapshot.targets.getFirst();
        ctx.assertTrue(enemy.remembered && outline.equals(enemy.pos) && !enemy.visible && !enemy.blocking && !enemy.raising && enemy.mainHandClass == null && enemy.headYaw == 0,
                "wall outline snapshot must not leak weapon or body cues");
        at(ctx, target, 15.5, 22, 12.5);
        ctx.assertTrue(!Visibility.position(observer, target, 61, 45), "glowing above vertical FOV must be off screen");
        observer.setXRot(-65);
        ctx.assertTrue(Visibility.position(observer, target, 61, 45), "looking up brings the outline onto screen");
        ctx.succeed();
    }

    @GameTest(environment = "fakesoldiers-gametest:visibility", structure = "fakesoldiers-gametest:arena", maxTicks = 60)
    public void blindness_and_darkness(GameTestHelper ctx) {
        Player observer = player(ctx, 5.5, 1, 12.5), target = player(ctx, 15.5, 1, 12.5);
        target.setGlowingTag(true);
        ctx.assertTrue(LosCache.canSee(observer, target, 4, true), "setup must prime positive cache");
        observer.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, 200));
        ctx.assertTrue(Visibility.fogRange(observer) == 5, "blindness fog end is five blocks");
        ctx.assertTrue(!LosCache.canSee(observer, target, 4, true) && !Visibility.position(observer, target, 61, 45), "blindness caps body, nametag and glow despite cache");
        at(ctx, target, 8.5, 1, 12.5);
        ctx.assertTrue(Visibility.detectable(observer, target), "blindness still allows nearby targets");
        observer.removeAllEffects();
        MobEffectInstance darkness = new MobEffectInstance(MobEffects.DARKNESS, 200);
        observer.addEffect(darkness);
        at(ctx, target, 25.5, 1, 12.5);
        ctx.runAtTickTime(30, () -> {
            ctx.assertTrue(Math.abs(Visibility.fogRange(observer) - 15) < 0.001, "full darkness fog end is fifteen blocks (client fade simulated on server)");
            ctx.assertTrue(!Visibility.detectable(observer, target), "darkness caps visual distance");
            ctx.succeed();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:visibility", structure = "fakesoldiers-gametest:arena")
    public void fluid_and_snow_fog(GameTestHelper ctx) {
        Player observer = player(ctx, 5.5, 1, 12.5), target = player(ctx, 15.5, 1, 12.5);
        BlockPos eye = BlockPos.containing(observer.getEyePosition());
        ctx.getLevel().setBlockAndUpdate(eye, Blocks.WATER.defaultBlockState());
        ctx.assertTrue(Visibility.fogRange(observer) >= 23.9 && Visibility.fogRange(observer) <= 24.1, "initial water fog uses quarter visibility");
        ctx.assertTrue(LosCache.canSee(observer, target, 4, true), "water is translucent");
        ctx.getLevel().setBlockAndUpdate(eye, Blocks.LAVA.defaultBlockState());
        ctx.assertTrue(Visibility.fogRange(observer) == 1 && !Visibility.detectable(observer, target), "lava caps sight to one block");
        observer.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 200));
        ctx.assertTrue(Visibility.fogRange(observer) == 5, "fire resistance extends lava fog to five blocks");
        ctx.getLevel().setBlockAndUpdate(eye, Blocks.POWDER_SNOW.defaultBlockState());
        ctx.assertTrue(Visibility.fogRange(observer) == 2 && !Visibility.detectable(observer, target), "powder snow caps sight to two blocks");
        ctx.getLevel().setBlockAndUpdate(eye, Blocks.AIR.defaultBlockState());
        ctx.setBlock(new BlockPos(10, 2, 12), Blocks.LAVA);
        LosCache.clear();
        ctx.assertTrue(!LosCache.canSee(observer, target, 4, true), "lava between players is opaque");
        ctx.succeed();
    }

    @GameTest(environment = "fakesoldiers-gametest:visibility", structure = "fakesoldiers-gametest:arena", maxTicks = 130)
    public void water_adaptation_without_targets(GameTestHelper ctx) {
        ServerPlayer observer = serverPlayer(ctx, ctx.getLevel(), "vis_water");
        at(ctx, observer, 5.5, 1, 12.5);
        new SnapshotBuilder().build(new Snapshot(), ctx.getLevel().getServer().getTickCount(), observer, null, false, 0,
                new Snapshot.ActionReport(), 3);
        ctx.getLevel().setBlockAndUpdate(BlockPos.containing(observer.getEyePosition()), Blocks.WATER.defaultBlockState());
        ctx.runAtTickTime(101, () -> {
            ctx.assertTrue(Visibility.fogRange(observer) > 57 && Visibility.fogRange(observer) < 59,
                    "water adaptation must advance without acquiring or testing a target");
            ctx.succeed();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:visibility", structure = "fakesoldiers-gametest:arena")
    public void flags_tracking_and_cache(GameTestHelper ctx) {
        ServerPlayer observer = serverPlayer(ctx, ctx.getLevel(), "vis_observer");
        var options = ClientInformation.createDefault();
        observer.updateOptions(new ClientInformation(options.language(), 2, options.chatVisibility(), options.chatColors(),
                options.modelCustomisation(), options.mainHand(), options.textFilteringEnabled(), options.allowsListing(), options.particleStatus()));
        at(ctx, observer, 5.5, 1, 12.5);
        Player target = player(ctx, 15.5, 1, 12.5);
        ctx.assertTrue(LosCache.canSee(observer, target, 4, true), "prime cache");
        int rays = LosCache.stats()[0];
        at(ctx, target, 17.5, 1, 12.5);
        ctx.assertTrue(!LosCache.needsCast(observer, target, 4), "same pair must not recast after moving within the same tick");
        LosCache.canSee(observer, target, 4, true);
        ctx.assertTrue(LosCache.stats()[0] == rays, "at most one ray per pair per tick");
        at(ctx, target, 45.5, 1, 12.5);
        target.setGlowingTag(true);
        ctx.assertTrue(!Visibility.position(observer, target, 61, 45) && !LosCache.canSee(observer, target, 4, true), "client view distance clamps all channels to tracking range");
        at(ctx, target, 15.5, 1, 12.5);
        target.setHealth(0);
        ctx.assertTrue(!LosCache.canSee(observer, target, 4, true) && !Visibility.position(observer, target, 61, 45), "dead targets fail before cached geometry and glow");
        Player spectator = ctx.makeMockPlayer(GameType.SPECTATOR);
        ctx.assertTrue(!Visibility.eligible(observer, spectator), "spectators are never visible targets");
        var otherWorld = ctx.getLevel().getServer().getLevel(Level.NETHER);
        ctx.assertTrue(otherWorld != null, "nether world available for dimension check");
        ctx.assertTrue(!Visibility.eligible(observer, serverPlayer(ctx, otherWorld, "vis_other")), "different dimensions are never visible");
        ctx.succeed();
    }

    /**
     * P-115（design/p115_body_los.md §4）：离地 1 格的基岩门楣挡住眼睛线，只露出靠近观察者那一侧的脚。触及内看得见、看得见的是脚、补射 3 条；
     * 3 格外不补射、看不见；门楣下补满成墙看不见；非当前目标的判定预算用完时不补射
     */
    @GameTest(environment = "fakesoldiers-gametest:visibility", structure = "fakesoldiers-gametest:arena")
    public void p115_hidden_and_reach(GameTestHelper ctx) {
        for (int z = 8; z <= 16; z++) ctx.setBlock(new BlockPos(12, 2, z), Blocks.BEDROCK);
        Player observer = player(ctx, 10.95, 1, 12.5), target = player(ctx, 13.5, 1, 12.5);
        LosCache.clear();
        ctx.assertTrue(LosCache.canSee(observer, target, 4, true), "P-115: feet exposed under the lintel within reach must be visible (" + LosCache.explain(observer, target) + ")");
        ctx.assertTrue(LosCache.exposed(observer, target) == Snapshot.EnemyView.BODY_LOW, "P-115: the visible part is the feet, got " + LosCache.exposed(observer, target));
        ctx.assertTrue(LosCache.stats()[0] == 1 && LosCache.stats()[3] == 3, "P-115: one judgement, eye ray + 3 body rays, got " + java.util.Arrays.toString(LosCache.stats()));
        at(ctx, observer, 9.9, 1, 12.5);
        LosCache.clear();
        ctx.assertTrue(!LosCache.canSee(observer, target, 4, true), "P-115: body beyond reach must stay hidden");
        ctx.assertTrue(LosCache.stats()[3] == 0, "P-115: no body ray beyond reach, got " + LosCache.stats()[3]);
        at(ctx, observer, 10.95, 1, 12.5);
        int saved = LosCache.budget;
        try {
            LosCache.budget = 1;
            LosCache.clear();
            LosCache.beginTick(ctx.getLevel().getServer().getTickCount() + 2_000_001L);
            ctx.assertTrue(!LosCache.canSee(observer, target, 4, false) && LosCache.stats()[3] == 0, "P-115: body rays must stay within the per-tick budget");
        } finally {
            LosCache.budget = saved;
        }
        for (int z = 8; z <= 16; z++) ctx.setBlock(new BlockPos(12, 1, z), Blocks.BEDROCK);
        LosCache.clear();
        ctx.assertTrue(!LosCache.canSee(observer, target, 4, true), "P-115: fully hidden behind a wall must stay hidden");
        ctx.assertTrue(LosCache.stats()[3] <= Visibility.bodyCap, "P-115: at most " + Visibility.bodyCap + " body rays, got " + LosCache.stats()[3]);
        for (int z = 8; z <= 16; z++) for (int y = 1; y <= 2; y++) ctx.setBlock(new BlockPos(12, y, z), Blocks.AIR);
        LosCache.clear();
        ctx.assertTrue(LosCache.canSee(observer, target, 4, true) && LosCache.exposed(observer, target) == Visibility.EYE && LosCache.stats()[3] == 0,
                "P-115: an open eye line casts no body ray");
        ctx.succeed();
    }

    /**
     * P-115 开销（C2，照报）：300 名观察者同一 tick 判同一目标——一半围在离地 1 格的门楣前，一半围在 2 深的坑边，都在 1–3.2 格内（眼睛线大多被挡）。
     * 同一 JVM 里交替关 / 开身体线，报条数与耗时（各 60 轮中位）；只断言身体线 ≤ 3 × 判定数、开了不会比关着看见的少
     */
    @GameTest(environment = "fakesoldiers-gametest:visibility", structure = "fakesoldiers-gametest:arena")
    public void p115_body_cost(GameTestHelper ctx) {
        for (int z = 4; z <= 20; z++) ctx.setBlock(new BlockPos(12, 2, z), Blocks.BEDROCK);
        for (int x = 26; x <= 34; x++) for (int z = 8; z <= 16; z++) for (int y = 1; y <= 2; y++)
            ctx.setBlock(new BlockPos(x, y, z), x == 30 && z == 12 ? Blocks.AIR : Blocks.STONE);
        Player lintel = player(ctx, 13.5, 1, 12.5), pit = player(ctx, 30.5, 1, 12.5);
        var rng = new java.util.Random(115);
        Player[] obs = new Player[300];
        for (int i = 0; i < obs.length; i++) {
            double r = 1 + 2.2 * rng.nextDouble(), a = Math.PI * 2 * rng.nextDouble();
            obs[i] = i % 2 == 0 ? player(ctx, 12 - r * Math.abs(Math.cos(a)) - 0.3, 1, 12.5 + r * Math.sin(a))
                    : player(ctx, 30.5 + Math.max(1.0, r) * Math.cos(a), 3, 12.5 + Math.max(1.0, r) * Math.sin(a));
        }
        // 同一 JVM 里交替测：身体线关（bodyCap 0 = 改前，只有眼睛线）/ 开，各 80 轮，前 20 轮预热不计
        int cap = Visibility.bodyCap;
        long[][] t = new long[2][60];
        int[][] rays = new int[2][];
        int[] seen = new int[2], lintelSeen = new int[2];
        try {
            for (int round = 0; round < 80; round++) {
                for (int on = 0; on < 2; on++) {
                    Visibility.bodyCap = on == 0 ? 0 : cap;
                    LosCache.clear();
                    int n = 0, nl = 0;
                    long t0 = System.nanoTime();
                    for (int i = 0; i < obs.length; i++) if (LosCache.canSee(obs[i], i % 2 == 0 ? lintel : pit, 4, true)) {
                        n++;
                        if (i % 2 == 0) nl++;
                    }
                    long dt = System.nanoTime() - t0;
                    if (round >= 20) t[on][round - 20] = dt;
                    rays[on] = LosCache.stats();
                    seen[on] = n;
                    lintelSeen[on] = nl;
                }
            }
        } finally {
            Visibility.bodyCap = cap;
        }
        double[] ms = new double[2];
        for (int on = 0; on < 2; on++) {
            java.util.Arrays.sort(t[on]);
            ms[on] = t[on][t[on].length / 2] / 1e6;
            SoldierGameTests.log("P115-COST body rays %s: %d judgements, eye rays %d, body rays %d, visible %d (lintel %d / %d, pit %d / %d); median %.3f ms per round = %.2f µs per judgement",
                    on == 0 ? "off" : "on", obs.length, rays[on][0], rays[on][3], seen[on], lintelSeen[on], obs.length / 2, seen[on] - lintelSeen[on], obs.length / 2,
                    ms[on], ms[on] * 1000 / obs.length);
        }
        SoldierGameTests.log("P115-COST added %.3f ms per round (%.2f µs per body ray); 300 soldiers judging their current target every 4 ticks ≈ +%.3f ms per tick in this worst case",
                ms[1] - ms[0], rays[1][3] == 0 ? 0 : (ms[1] - ms[0]) * 1000 / rays[1][3], (ms[1] - ms[0]) / 4);
        ctx.assertTrue(rays[1][3] <= cap * obs.length && rays[0][3] == 0, "P-115: body rays over the cap or cast while off");
        ctx.assertTrue(seen[1] >= seen[0], "P-115: body rays must never hide a target the eye ray sees");
        ctx.succeed();
    }

    private static Player player(GameTestHelper ctx, double x, double y, double z) {
        viewDistance(ctx);
        Player p = ctx.makeMockPlayer(GameType.SURVIVAL);
        // Give observers distinct, stable visibility habits within this test.
        p.setUUID(UUID.randomUUID());
        at(ctx, p, x, y, z);
        return p;
    }

    private static ServerPlayer serverPlayer(GameTestHelper ctx, net.minecraft.server.level.ServerLevel world, String name) {
        viewDistance(ctx);
        return new ServerPlayer(ctx.getLevel().getServer(), world, new GameProfile(UUID.randomUUID(), name), ClientInformation.createDefault());
    }

    private static void viewDistance(GameTestHelper ctx) {
        var players = ctx.getLevel().getServer().getPlayerList();
        if (players.getViewDistance() < 2) players.setViewDistance(10);
    }

    private static void at(GameTestHelper ctx, Player p, double x, double y, double z) {
        Vec3 at = ctx.absoluteVec(new Vec3(x, y, z));
        p.snapTo(at.x, at.y, at.z, -90, 0);
        p.setNoGravity(true);
    }
}
