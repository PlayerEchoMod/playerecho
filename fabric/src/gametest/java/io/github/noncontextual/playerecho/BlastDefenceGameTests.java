package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.TntDeployment;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.weapons.TntBombard;
import io.github.noncontextual.playerecho.weapons.TntPlan;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.skill.reflex.BlastDefence;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/**
 * 防爆（design/blast_defence.md §9，docs/AC.md §58 AC-BLAST-*）：每项一个 environment。单兵的几项按组交替做 n 次「开」（技能开）与 n 次「关」（本兵习惯 blast.off = 1，
 * 同一夹具同一爆炸物），报每次的掉血；多兵的几项同样一组开、一组关。地面与墙用黑曜石（爆炸不改场地），每次重铺。兵血量上限 1024（只量掉血、不死），
 * 饥饿 17（不自然回血）。arena_open（80 × 80），地面 y = 0
 */
public class BlastDefenceGameTests {
    private static void log(String fmt, Object... args) {
        SoldierGameTests.log(fmt, args);
    }

    /** 黑曜石地面（y = 0）与 1–6 层空气，x0..x1 × z0..z1（含） */
    static void pad(GameTestHelper ctx, int x0, int z0, int x1, int z1) {
        for (int x = x0; x <= x1; x++)
            for (int z = z0; z <= z1; z++) {
                ctx.setBlock(new BlockPos(x, 0, z), Blocks.OBSIDIAN);
                for (int y = 1; y < 7; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.AIR);
            }
    }

    static void wall(GameTestHelper ctx, int x0, int z0, int x1, int z1, int h, Block b) {
        for (int x = Math.min(x0, x1); x <= Math.max(x0, x1); x++)
            for (int z = Math.min(z0, z1); z <= Math.max(z0, z1); z++)
                for (int y = 1; y <= h; y++) ctx.setBlock(new BlockPos(x, y, z), b);
    }

    /** 兵的通用准备：血量上限 1024、满血、饥饿 17 无饱和、防爆档、关掉组的开关 */
    static void prep(ServerPlayer p, int tier, boolean off) {
        BotUnit u = NullArmy.unitOf(p);
        p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
        p.setHealth(1024);
        p.getFoodData().setFoodLevel(17);
        p.getFoodData().setSaturation(0f);
        if (u == null) return;
        u.habits.profile().override("tier.blastDefence", tier);
        u.habits.profile().set("blast.off", off ? 1 : 0);
    }

    /** 决策记一行（监听是全服一个，同批别的防爆测试的兵也会记进来；只作诊断） */
    static void listen() {
        GtInput.blastDefenceLog = new BlastDefence.Listener() {
            @Override
            public void decided(long tick, BlastDefence.Choice c, double here, int left, double run) {
                log("AC-BLAST decided t=%d %s %s damage-here %.1f ticks-left %d run-damage %.1f", tick, io.github.noncontextual.playerecho.brain.Brain.tickingName(), c, here, left, run);
            }
        };
    }

    static BlastDefence skill(ServerPlayer p) {
        BotUnit u = NullArmy.unitOf(p);
        return u == null || u.shadow == null ? null : u.shadow.blastDefence;
    }

    static PrimedTnt tnt(ServerLevel w, Vec3 at, int fuse) {
        PrimedTnt t = new PrimedTnt(w, at.x, at.y, at.z, null);
        t.setDeltaMovement(Vec3.ZERO);
        t.setFuse(fuse);
        w.addFreshEntity(t);
        return t;
    }

    static MinecartTNT cart(ServerLevel w, Vec3 at, double vx, double vz) {
        MinecartTNT c = new MinecartTNT(EntityType.TNT_MINECART, w);
        c.snapTo(at.x, at.y, at.z, 0, 0);
        c.setDeltaMovement(vx, 0, vz);
        c.setPortalCooldown(800);
        w.addFreshEntity(c);
        return c;
    }

    /** 一次单兵试验的设置 */
    record Single(String tag, long seed, int tier, int n, Vec3 home, float yaw, Runnable fixture, Consumer<ServerPlayer> gear,
                  BiFunction<ServerLevel, Vec3, Entity> blast, int maxTicks) {}

    /** 一组的结果 */
    static final class Group {
        final boolean off;
        final List<Double> damage = new ArrayList<>();
        final List<Integer> lead = new ArrayList<>(), reaction = new ArrayList<>();
        final List<Double> moved = new ArrayList<>();
        int blockingAtBoom, mainShield, jumped;

        Group(boolean off) {
            this.off = off;
        }

        double mean() {
            return damage.stream().mapToDouble(Double::doubleValue).average().orElse(Double.NaN);
        }

        String line() {
            return String.format(Locale.ROOT, "%s: damage %s (mean %.2f), blocking at the blast %d, shield-raise lead %s, main-hand shield %d, jumped %d, max moved %s, reaction ticks %s",
                    off ? "off" : "on", fmt(damage), mean(), blockingAtBoom, lead, mainShield, jumped, fmt(moved), reaction);
        }
    }

    static String fmt(List<Double> l) {
        StringBuilder b = new StringBuilder("[");
        for (double d : l) b.append(b.length() > 1 ? ", " : "").append(String.format(Locale.ROOT, "%.1f", d));
        return b.append(']').toString();
    }

    /**
     * 单兵：开 / 关两组交替各 n 次。每次：重铺夹具、把兵钉回原位 30 tick（满血、面朝 yaw），然后放爆炸物，直到它没了再等 10 tick，量掉血。
     * done 读两组结果做断言
     */
    static void single(GameTestHelper ctx, Single c, Consumer<Group[]> done) {
        SoldierGameTests.reset(ctx, c.seed);
        SoldierGameTests.arena(ctx, 24);
        SoldierGameTests.spawn(ctx, c.home, c.yaw, TroopFixture.SOLDIER, null);
        listen();
        ServerPlayer[] bot = {null};
        Group[] g = {new Group(false), new Group(true)};
        int[] phase = {0}, age = {0}, trial = {0}, raiseAt = {-1}, react0 = {0};
        Entity[] live = {null};
        double[] hp0 = {0}, moved = {0};
        boolean[] blocking = {false}, main = {false}, jump = {false};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            if (NullArmy.unitOf(p) == null || p.tickCount < 20) return;
            if (trial[0] >= 2 * c.n) return;
            Group cur = g[trial[0] % 2];
            Vec3 home = ctx.absoluteVec(c.home);
            age[0]++;
            switch (phase[0]) {
                case 0 -> {
                    if (age[0] == 1) {
                        c.fixture.run();
                        c.gear.accept(p);
                    }
                    prep(p, c.tier, cur.off);
                    p.snapTo(home.x, home.y, home.z, c.yaw, 0);
                    p.setYHeadRot(c.yaw);
                    p.setDeltaMovement(Vec3.ZERO);
                    p.releaseUsingItem();
                    if (age[0] >= 30) {
                        phase[0] = 1;
                        age[0] = 0;
                        BlastDefence b = skill(p);
                        react0[0] = b == null ? 0 : b.reactionTicks();
                        hp0[0] = p.getHealth();
                        raiseAt[0] = -1;
                        moved[0] = 0;
                        jump[0] = false;
                        live[0] = c.blast.apply(ctx.getLevel(), home);
                    }
                }
                case 1 -> {
                    if (raiseAt[0] < 0 && p.isUsingItem() && p.getUseItem().is(Items.SHIELD)) raiseAt[0] = age[0];
                    moved[0] = Math.max(moved[0], Math.hypot(p.getX() - home.x, p.getZ() - home.z));
                    if (!p.onGround() && p.getDeltaMovement().y > 0.3) jump[0] = true;
                    if (live[0] != null && !live[0].isRemoved()) {
                        blocking[0] = p.isBlocking();
                        main[0] = p.isUsingItem() && p.getUsedItemHand() == InteractionHand.MAIN_HAND && p.getUseItem().is(Items.SHIELD);
                        if (!cur.off && age[0] >= 60 && age[0] % 2 == 0) {
                            var view = BrainProbe.of(NullArmy.unitOf(p)).legacy("shadow.snap", io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                            log("AC-BLAST %s hand trial=%d age=%d using=%s %s left=%d main=%s off=%s food=%d hp=%.1f | snap using=%s active=%s | choice=%s useHeld=%s", c.tag, trial[0], age[0],
                                    p.isUsingItem(), p.getUseItem().getItem(), p.getUseItemRemainingTicks(), p.getMainHandItem().getItem(), p.getOffhandItem().getItem(), p.getFoodData().getFoodLevel(), p.getHealth(),
                                    view.self.usingItem, view.self.activeItem, skill(p) == null ? null : skill(p).choice(), io.github.noncontextual.playerecho.input.BotInput.of(p).frame());
                        }
                        if (age[0] > c.maxTicks) throw new AssertionError(c.tag + ": explosive still there after " + age[0] + " ticks");
                        return;
                    }
                    cur.lead.add(raiseAt[0] < 0 ? -1 : age[0] - raiseAt[0]);
                    phase[0] = 2;
                    age[0] = 0;
                    if (blocking[0]) cur.blockingAtBoom++;
                    if (main[0]) cur.mainShield++;
                    if (jump[0]) cur.jumped++;
                }
                default -> {
                    if (age[0] < 10) return;
                    BlastDefence b = skill(p);
                    cur.damage.add(hp0[0] - p.getHealth());
                    cur.moved.add(moved[0]);
                    cur.reaction.add(b == null ? -1 : b.reactionTicks() - react0[0]);
                    log("AC-BLAST %s trial %d (%s): damage %.2f, moved %.1f, blocking at the blast %s", c.tag, trial[0], cur.off ? "off" : "on",
                            hp0[0] - p.getHealth(), moved[0], blocking[0]);
                    trial[0]++;
                    phase[0] = 0;
                    age[0] = 0;
                    if (trial[0] >= 2 * c.n) {
                        log("AC-BLAST %s summary | %s | %s", c.tag, g[0].line(), g[1].line());
                        done.accept(g);
                        SoldierGameTests.finish(ctx);
                    }
                }
            }
        });
    }

    // ---------------------------------------------------------------- 单兵

    /** 三面墙（凹室，1 格宽、3 格深，出口朝 +z），兵在最里面朝外；点燃的 TNT 在出口外 3 格 */
    static Runnable alcove(GameTestHelper ctx, int x, int z) {
        return () -> {
            pad(ctx, x - 10, z - 10, x + 10, z + 10);
            wall(ctx, x - 1, z - 1, x + 1, z - 1, 3, Blocks.OBSIDIAN);
            wall(ctx, x - 1, z, x - 1, z + 2, 3, Blocks.OBSIDIAN);
            wall(ctx, x + 1, z, x + 1, z + 2, 3, Blocks.OBSIDIAN);
        };
    }

    /** AC-BLAST-1 ①：凹室里（跑不出去）副手盾、档 3，TNT 3 格（引信 80）→ 转向它、炸之前举满 5 tick；对照组掉血 */
    @GameTest(environment = "fakesoldiers-gametest:ac_blast_wall_shield", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void ac_blast_wall_shield(GameTestHelper ctx) {
        single(ctx, new Single("wall_shield", 9901, 3, 3, new Vec3(20.5, 1, 20.5), 0, alcove(ctx, 20, 20), BlastDefenceGameTests::offhandShield,
                (w, home) -> tnt(w, home.add(0, 0, 3), 80), 200), g -> {
            ctx.assertTrue(g[0].blockingAtBoom == g[0].damage.size(), "on: blocking at every blast " + g[0].line());
            ctx.assertTrue(g[0].lead.stream().allMatch(l -> l >= 5), "on: raised >= 5 ticks before the blast " + g[0].lead);
            ctx.assertTrue(g[0].mean() < 0.25 * g[1].mean(), "on: damage well under off " + g[0].line() + " / " + g[1].line());
        });
    }

    /** AC-BLAST-1 ②：空地上同样的 TNT → 跑出伤害半径，掉血 ≈ 0 */
    @GameTest(environment = "fakesoldiers-gametest:ac_blast_open_run", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void ac_blast_open_run(GameTestHelper ctx) {
        // 跑和盾都可行时按每兵习惯抽：这一项量「跑」，钉 blast.shieldPref = 0（举盾的那一支由 ①③ 量）
        single(ctx, new Single("open_run", 9902, 3, 3, new Vec3(40.5, 1, 40.5), 0, () -> pad(ctx, 22, 22, 58, 58), p -> {
                    offhandShield(p);
                    NullArmy.unitOf(p).habits.profile().override("blast.shieldPref", 0);
                },
                (w, home) -> tnt(w, home.add(0, 0, 3), 80), 200), g -> {
            ctx.assertTrue(g[0].mean() <= 1.0, "on: ran out of the damaging radius " + g[0].line());
            ctx.assertTrue(g[1].mean() > 2, "off: the fixture hurts " + g[1].line());
        });
    }

    /** AC-BLAST-1 ③：凹室，盾只在快捷栏（副手图腾，习惯 offhand.default = totem）→ 主手切盾举 */
    @GameTest(environment = "fakesoldiers-gametest:ac_blast_main_hand", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void ac_blast_main_hand(GameTestHelper ctx) {
        single(ctx, new Single("main_hand", 9903, 3, 3, new Vec3(20.5, 1, 20.5), 0, alcove(ctx, 20, 20), BlastDefenceGameTests::hotbarShield,
                (w, home) -> tnt(w, home.add(0, 0, 3), 80), 200), g -> {
            ctx.assertTrue(g[0].mainShield == g[0].damage.size(), "on: main-hand shield at every blast " + g[0].line());
            ctx.assertTrue(g[0].lead.stream().allMatch(l -> l >= 5), "on: raised >= 5 ticks before the blast " + g[0].lead);
            ctx.assertTrue(g[0].mean() < 0.25 * g[1].mean(), "on: damage well under off " + g[0].line() + " / " + g[1].line());
        });
    }

    /** AC-BLAST-1 ④：没有盾、7 × 7 封闭小屋（跑不出 8 格），TNT 在 2 格外（引信 40）→ 退到远处 / 起跳，掉血比站着少 */
    @GameTest(environment = "fakesoldiers-gametest:ac_blast_corner", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_blast_corner(GameTestHelper ctx) {
        Runnable room = () -> {
            pad(ctx, 30, 30, 50, 50);
            wall(ctx, 36, 36, 44, 36, 3, Blocks.OBSIDIAN);
            wall(ctx, 36, 44, 44, 44, 3, Blocks.OBSIDIAN);
            wall(ctx, 36, 36, 36, 44, 3, Blocks.OBSIDIAN);
            wall(ctx, 44, 36, 44, 44, 3, Blocks.OBSIDIAN);
        };
        single(ctx, new Single("corner", 9904, 3, 3, new Vec3(40.5, 1, 40.5), 0, room, BlastDefenceGameTests::noShield,
                (w, home) -> tnt(w, home.add(0, 0, 2), 40), 120), g -> {
            ctx.assertTrue(g[0].mean() < g[1].mean(), "on: less damage than standing still " + g[0].line() + " / " + g[1].line());
        });
    }

    /**
     * AC-BLAST-4（作者 11-13「在脚前面爆炸物之间放个方块」，design/blast_defence.md §4b）：没有盾、7 × 7 封闭小屋（跑不出去）、快捷栏有方块，
     * TNT 在 3 格外（引信 40）→ 档 3 在自己和 TNT 之间放块：每次都放下了、掉血不到站着的一半
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_blast_block", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_blast_block(GameTestHelper ctx) {
        Runnable room = () -> {
            pad(ctx, 30, 30, 50, 50);
            wall(ctx, 36, 36, 44, 36, 3, Blocks.OBSIDIAN);
            wall(ctx, 36, 44, 44, 44, 3, Blocks.OBSIDIAN);
            wall(ctx, 36, 36, 36, 44, 3, Blocks.OBSIDIAN);
            wall(ctx, 44, 36, 44, 44, 3, Blocks.OBSIDIAN);
        };
        int[] walls0 = {-1};
        ServerPlayer[] who = {null};
        single(ctx, new Single("block", 9911, 3, 3, new Vec3(40.5, 1, 39.5), 0, room, p -> {
            noShield(p);
            p.getInventory().setItem(4, new ItemStack(Items.COBBLESTONE, 16));
            who[0] = p;
            BlastDefence b = skill(p);
            if (walls0[0] < 0 && b != null) walls0[0] = b.wallsPlaced;
        }, (w, home) -> tnt(w, home.add(0, 0, 3), 40), 120), g -> {
            BlastDefence b = skill(who[0]);
            int walls = b == null ? 0 : b.wallsPlaced - Math.max(0, walls0[0]);
            log("AC-BLAST block walls placed %d over %d on-trials | %s | %s", walls, g[0].damage.size(), g[0].line(), g[1].line());
            ctx.assertTrue(walls >= g[0].damage.size(), "on: a block placed in every trial, got " + walls + " " + g[0].line());
            ctx.assertTrue(g[0].mean() < 0.5 * g[1].mean(), "on: under half of standing still " + g[0].line() + " / " + g[1].line());
        });
    }

    /** AC-BLAST-1 ⑥：苦力怕（不动、无敌、点燃）在 2 格外膨胀 */
    @GameTest(environment = "fakesoldiers-gametest:ac_blast_creeper", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_blast_creeper(GameTestHelper ctx) {
        single(ctx, new Single("creeper", 9905, 3, 3, new Vec3(40.5, 1, 40.5), 0, () -> pad(ctx, 22, 22, 58, 58), BlastDefenceGameTests::offhandShield,
                (w, home) -> {
                    Creeper c = EntityType.CREEPER.create(w, EntitySpawnReason.COMMAND);
                    c.snapTo(home.x, home.y, home.z + 2, 180, 0);
                    c.setNoAi(true);
                    c.setInvulnerable(true);
                    w.addFreshEntity(c);
                    c.ignite();
                    return c;
                }, 120), g -> {
            ctx.assertTrue(g[0].mean() < 0.5 * g[1].mean(), "on: well under off " + g[0].line() + " / " + g[1].line());
        });
    }

    /** AC-BLAST-1 ⑦：15 格外的 TNT → 不反应（申请通道的 tick 数 0），两组都不掉血 */
    @GameTest(environment = "fakesoldiers-gametest:ac_blast_distant", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_blast_distant(GameTestHelper ctx) {
        single(ctx, new Single("distant", 9906, 3, 2, new Vec3(40.5, 1, 40.5), 0, () -> pad(ctx, 22, 22, 58, 58), BlastDefenceGameTests::offhandShield,
                (w, home) -> tnt(w, home.add(0, 0, 15), 40), 120), g -> {
            ctx.assertTrue(g[0].reaction.stream().allMatch(r -> r == 0), "no reaction to a distant blast " + g[0].line());
            ctx.assertTrue(g[0].mean() < 0.01 && g[1].mean() < 0.01, "nobody hurt at 15 blocks");
        });
    }

    static void offhandShield(ServerPlayer p) {
        clearProtection(p);
        p.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
    }

    static void hotbarShield(ServerPlayer p) {
        clearProtection(p);
        BotUnit u = NullArmy.unitOf(p);
        if (u != null) u.habits.profile().override("offhand.default", "totem");
        p.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
        ctxSafeShield(p);
    }

    static void noShield(ServerPlayer p) {
        clearProtection(p);
        BotUnit u = NullArmy.unitOf(p);
        if (u != null) u.habits.profile().override("offhand.default", "totem");
        p.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
    }

    /** 背包里所有盾 / 图腾拿掉（副手由夹具定） */
    static void clearProtection(ServerPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) if (inv.getItem(i).is(Items.SHIELD) || inv.getItem(i).is(Items.TOTEM_OF_UNDYING)) inv.setItem(i, ItemStack.EMPTY);
    }

    static void ctxSafeShield(ServerPlayer p) {
        if (MaceShieldGameTests.giveShield(p) < 0) throw new AssertionError("no free hotbar slot for the shield");
    }

    // ---------------------------------------------------------------- 多兵

    /** n 名无主的兵（敌方视角：没有本军轰炸区的知识），站成 2 × 4，面朝 yaw */
    static List<String> squad(GameTestHelper ctx, Vec3 centre, float yaw, int n) {
        var server = ctx.getLevel().getServer();
        List<String> names = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Vec3 at = centre.add((i % 4) * 1.5 - 2.25, 0, (i / 4) * 1.5 - 0.75);
            SoldierGameTests.spawn(ctx, at, yaw, TroopFixture.SOLDIER, null);
            names.add(BotSpawning.lastSpawned);
        }
        return names;
    }

    static List<ServerPlayer> players(GameTestHelper ctx, List<String> names) {
        var server = ctx.getLevel().getServer();
        List<ServerPlayer> out = new ArrayList<>();
        for (String n : names) {
            var u = NullArmy.units().get(n);
            ServerPlayer p = u == null ? null : server.getPlayerList().getPlayer(u.id);
            if (p != null) out.add(p);
        }
        return out;
    }

    /** 多兵一组：重铺、钉回原位 30 tick，放爆炸物（返回它们），等全没了再 10 tick；开 / 关两组 */
    static void squadTrials(GameTestHelper ctx, String tag, long seed, int n, Vec3 centre, float yaw, int trials, Runnable fixture,
                            BiFunction<ServerLevel, Vec3, List<Entity>> blast, Consumer<double[][]> done) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.arena(ctx, 24);
        List<String> names = squad(ctx, centre, yaw, n);
        listen();
        int[] phase = {0}, age = {0}, trial = {0};
        List<Entity> live = new ArrayList<>();
        double[][] total = new double[2][trials];
        double[] hp0 = new double[n];
        Vec3[] home = new Vec3[n];
        double[][] spread = new double[2][trials];
        int[] shieldInside = {0};
        ctx.failIfEver(() -> {
            List<ServerPlayer> ps = players(ctx, names);
            if (ps.size() < n || ps.stream().anyMatch(p -> p.tickCount < 20 || NullArmy.unitOf(p) == null)) {
                ctx.assertTrue(age[0]++ < 400, "squad not ready");
                return;
            }
            if (trial[0] >= 2 * trials) return;
            boolean off = trial[0] % 2 == 1;
            int k = trial[0] / 2;
            age[0]++;
            switch (phase[0]) {
                case 0 -> {
                    if (age[0] == 1) fixture.run();
                    for (int i = 0; i < n; i++) {
                        ServerPlayer p = ps.get(i);
                        prep(p, 3, off);
                        Vec3 at = ctx.absoluteVec(centre.add((i % 4) * 1.5 - 2.25, 0, (i / 4) * 1.5 - 0.75));
                        home[i] = at;
                        p.snapTo(at.x, at.y, at.z, yaw, 0);
                        p.setYHeadRot(yaw);
                        p.setDeltaMovement(Vec3.ZERO);
                    }
                    if (age[0] >= 30) {
                        phase[0] = 1;
                        age[0] = 0;
                        for (int i = 0; i < n; i++) hp0[i] = ps.get(i).getHealth();
                        live.clear();
                        live.addAll(blast.apply(ctx.getLevel(), ctx.absoluteVec(centre)));
                    }
                }
                case 1 -> {
                    if (live.stream().anyMatch(e -> !e.isRemoved())) {
                        // 「站在中间举盾」：开组的兵举着盾、而水平 8 格内还有 ≥ 3 辆在飞的矿车（轰炸里只挡一个方向）
                        if (!off)
                            for (ServerPlayer p : ps) {
                                if (!p.isBlocking()) continue;
                                long around = live.stream().filter(e -> !e.isRemoved() && Math.hypot(e.getX() - p.getX(), e.getZ() - p.getZ()) < 8).count();
                                if (around >= 3) {
                                    shieldInside[0]++;
                                    var sk = skill(p);
                                    var why = io.github.noncontextual.playerecho.brain.BrainSystem.why(p.getUUID());
                                    log("AC-BLAST %s shield-in-the-middle %s age=%d carts8=%d choice=%s dir=%s onGround=%b vy=%.2f grants=%s", tag, p.getName().getString(), age[0], around,
                                            sk == null ? "-" : sk.choice(), sk == null ? "-" : String.format(Locale.ROOT, "%.2f,%.2f", sk.runDir()[0], sk.runDir()[1]),
                                            p.onGround(), p.getDeltaMovement().y, why == null ? "-" : why.grants());
                                }
                            }
                        ctx.assertTrue(age[0] < 400, tag + ": explosives still live after 400 ticks");
                        return;
                    }
                    phase[0] = 2;
                    age[0] = 0;
                }
                default -> {
                    if (age[0] < 10) return;
                    double sum = 0, far = 0;
                    for (int i = 0; i < n; i++) {
                        sum += hp0[i] - ps.get(i).getHealth();
                        far += Math.hypot(ps.get(i).getX() - home[i].x, ps.get(i).getZ() - home[i].z);
                    }
                    total[off ? 1 : 0][k] = sum;
                    spread[off ? 1 : 0][k] = far / n;
                    log("AC-BLAST %s trial %d (%s): total damage %.1f over %d soldiers, mean distance moved %.1f", tag, k, off ? "off" : "on", sum, n, far / n);
                    trial[0]++;
                    phase[0] = 0;
                    age[0] = 0;
                    if (trial[0] >= 2 * trials) {
                        log("AC-BLAST %s summary | on total %s moved %s | off total %s moved %s | shield-in-the-middle ticks (on) %d", tag,
                                java.util.Arrays.toString(total[0]), java.util.Arrays.toString(spread[0]), java.util.Arrays.toString(total[1]),
                                java.util.Arrays.toString(spread[1]), shieldInside[0]);
                        done.accept(new double[][]{total[0], total[1], spread[0], spread[1], {shieldInside[0]}});
                        SoldierGameTests.finish(ctx);
                    }
                }
            }
        });
    }

    static double sum(double[] a) {
        double s = 0;
        for (double v : a) s += v;
        return s;
    }

    /** AC-BLAST-2 ①：TNT 矿车从「门」（12 格高、8 格外，朝队伍 0.25 格 / tick）落向 8 名敌方兵（面朝门）→ 散开；总掉血对照 */
    @GameTest(environment = "fakesoldiers-gametest:ac_blast_cart_group", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void ac_blast_cart_group(GameTestHelper ctx) {
        squadTrials(ctx, "cart_group", 9907, 8, new Vec3(40.5, 1, 40.5), 180, 2, () -> pad(ctx, 18, 18, 62, 62),
                (w, c) -> {
                    List<Entity> l = new ArrayList<>();
                    l.add(cart(w, c.add(0, 12, -6), 0, 0.25));
                    return l;
                }, r -> {
                    ctx.assertTrue(sum(r[0]) < sum(r[1]), "on: less total damage than off");
                    // 散开不断言：带盾的兵跑不出 1 HP 线（矿车威力 5–6、半径 10–12，落地约 25 tick）时按 §4 举盾（挡下全部伤害），不一定散开；位移照报

                });
    }

    /** AC-BLAST-2 ③：30 辆矿车同时从四面「门」落向 8 名带盾的兵 → 离开落区，没有人站在中间举盾 */
    @GameTest(environment = "fakesoldiers-gametest:ac_blast_cart_rain", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void ac_blast_cart_rain(GameTestHelper ctx) {
        squadTrials(ctx, "cart_rain", 9908, 8, new Vec3(40.5, 1, 40.5), 180, 1, () -> pad(ctx, 14, 14, 66, 66),
                (w, c) -> {
                    List<Entity> l = new ArrayList<>();
                    Rng r = Rng.seeded(9908);
                    for (int i = 0; i < 30; i++) {
                        double a = r.nextDouble() * 2 * Math.PI, d = 6 + r.nextDouble() * 2;
                        Vec3 at = c.add(Math.sin(a) * d, 12 + r.nextDouble() * 3, -Math.cos(a) * d);
                        double v = 0.15 + r.nextDouble() * 0.15;
                        l.add(cart(w, at, -Math.sin(a) * v, Math.cos(a) * v));
                    }
                    for (Entity e : ctx.getLevel().players()) if (NullArmy.unitOf((ServerPlayer) e) != null) offhandShield((ServerPlayer) e);
                    return l;
                }, r -> {
                    ctx.assertTrue(r[4][0] == 0, "nobody stands shielding in the middle: " + (int) r[4][0] + " ticks");
                    ctx.assertTrue(sum(r[0]) < sum(r[1]), "on: less total damage than off");
                });
    }

    // ---------------------------------------------------------------- 本军轰炸区

    /**
     * AC-BLAST-3：首领的 4 名兵坚守在轰炸目标上（同 ac_tnt_minecart_friendly_fire 的门圈），开始轰炸 → 第一辆落地前离开轰炸区；结束后回到站点（6 格内）。
     * 先跑开（技能开），再跑关（blast.off），报两次的总掉血
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_blast_friendly_zone", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3200)
    public void ac_blast_friendly_zone(GameTestHelper ctx) {
        final int C = 40, TOP = 3;
        List<String> names = new ArrayList<>();
        StrikeJob[] job = {null};
        TntBombard.Run[] run = {null};
        int[] stage = {0}, start = {0}, firstImpact = {-1}, endAt = {-1};
        double[] hp0 = new double[4], dmg = {0, 0};
        int[] outsideAtImpact = {0, 0}, back = {0}, clear = {0};
        double[] zoneR = {0}, zoneP = {0};
        LeaderPanelGameTests.run(ctx, "gt_blast_zone", (leader, tick) -> {
            var server = ctx.getLevel().getServer();
            if (job[0] != null && !job[0].finished) job[0].tick(server);
            if (tick == 0) {
                listen();
                TntBombard.resetForTests(leader.getUUID());
                for (int x = 0; x < 80; x++) for (int z = 0; z < 80; z++) {
                    for (int y = 0; y <= TOP; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
                    for (int y = TOP + 1; y < 24; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.AIR);
                }
                Vec3 lead = ctx.absoluteVec(new Vec3(6.5, TOP + 1, 6.5));
                leader.teleportTo(ctx.getLevel(), lead.x, lead.y, lead.z, Set.of(), 0, 0, false);
                StrikeSettings s = new StrikeSettings();
                s.gates = 4; s.layers = 1; s.interval = 1; s.placement = StrikeSettings.Placement.AIR; s.density = StrikeSettings.Density.PACKED;
                // 门开在目标上方 12 格（悬空），矿车落约 12 格：同作者说的「从门上方落下」
                job[0] = StrikeJob.create(ctx.getLevel(), ctx.absolutePos(new BlockPos(C, TOP + 13, C)), s, leader.getUUID(), null, "gametest", Rng.seeded(4041));
                for (int i = 0; i < 4; i++) {
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(C - 2 + i + 0.5, TOP + 1, C + 0.5)), 0,
                            TroopFixture.SOLDIER, leader.getUUID(), false, Squad.POOL_SOLDIER), "soldier " + i);
                    names.add(BotSpawning.lastSpawned);
                }
                return false;
            }
            List<ServerPlayer> units = players(ctx, names);
            Vec3 target = job[0].target(server);
            switch (stage[0]) {
                case 0, 3 -> {
                    boolean off = stage[0] == 3;
                    if (!(job[0].all && job[0].opened > 0) || units.size() < 4 || units.stream().anyMatch(p -> p.tickCount < 20)) {
                        ctx.assertTrue(tick < 400 || off, "fixture not ready");
                        return false;
                    }
                    for (int i = 0; i < 4; i++) {
                        ServerPlayer p = units.get(i);
                        prep(p, 3, off);
                        Vec3 at = ctx.absoluteVec(new Vec3(C + 0.5 + (i % 2), TOP + 1, C + 0.5 + i / 2));
                        p.teleportTo(ctx.getLevel(), at.x, at.y, at.z, Set.of(), 0, 0, false);
                        hp0[i] = p.getHealth();
                    }
                    var stand = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "order", "area", "0").at("0s"));
                    ctx.assertTrue(stand.ok(), "stand order: " + stand.text());
                    TntPlan.Settings t = NullStrike.settings(leader).tnt;
                    t.waves = 2; t.gap = 20; t.gates = 4; t.carts = 1; t.speed = TntPlan.SPEED_AUTO; t.spread = 10;
                    TntBombard.resetForTests(leader.getUUID());
                    var r = TntDeployment.fire(leader, job[0], 9909 + stage[0]);
                    ctx.assertTrue(r.ok(), "fire: " + r.text());
                    run[0] = TntBombard.last(leader.getUUID());
                    start[0] = tick;
                    firstImpact[0] = -1;
                    endAt[0] = -1;
                    stage[0]++;
                    TntBombard.DangerZone z = TntBombard.dangerZone(leader.getUUID(), server);
                    zoneR[0] = z == null ? 0 : z.scatter();
                    zoneP[0] = z == null ? 0 : z.power();
                    log("AC-BLAST-3 %s: zone scatter %.1f, power %.1f", off ? "off" : "on", z == null ? -1 : z.scatter(), z == null ? -1 : z.power());
                    return false;
                }
                case 1, 4 -> {
                    boolean off = stage[0] == 4;
                    if (!off && firstImpact[0] < 0 && run[0].impacts.isEmpty()) {
                        StringBuilder tr = new StringBuilder();
                        for (ServerPlayer p : units)
                        {
                            double ally = 99;
                            for (ServerPlayer q : units) if (q != p) ally = Math.min(ally, p.distanceTo(q));
                            var sk = skill(p);
                            tr.append(String.format(Locale.ROOT, " [%.1f sp=%b v=%.2f %s %s dir=%s yaw=%.0f want=%.0f l=%b f=%d yd=%d ed=%d sn=%b sel=%s g=%s hc=%b ally=%.1f use=%s move=%s look=%s]", Math.hypot(p.getX() - target.x, p.getZ() - target.z), p.isSprinting(),
                                    p.getDeltaMovement().horizontalDistance(), BrainProbe.of(p).primarySkill(), sk == null ? "-" : sk.choice(),
                                    sk == null ? "-" : String.format(Locale.ROOT, "%.2f,%.2f", sk.runDir()[0], sk.runDir()[1]), p.getYRot(), BotInput.of(p).wantYaw, BotInput.of(p).look, BotInput.of(p).forward, BotInput.of(p).yieldDiag, BotInput.of(p).edgeDiag, p.isShiftKeyDown(), BotInput.of(p).selectBy, io.github.noncontextual.playerecho.brain.BrainSystem.why(p.getUUID()) == null ? "-" : io.github.noncontextual.playerecho.brain.BrainSystem.why(p.getUUID()).grants().stream().filter(x -> x.contains("blast")).toList(), p.horizontalCollision, ally, p.isUsingItem() ? p.getUseItem().getItem().toString() : "-", BotInput.of(p).moveBy, BotInput.of(p).lookBy));
                        }
                        log("AC-BLAST-3 trace +%d%s", tick - start[0], tr);
                    }
                    if (firstImpact[0] < 0 && !run[0].impacts.isEmpty()) {
                        firstImpact[0] = tick;
                        int out = 0;
                        StringBuilder d = new StringBuilder();
                        for (ServerPlayer p : units) {
                            // 「离开」= 在这名兵自己的轰炸区半径外：散布 + 按它的甲算的安全距离（档 3 ignoreHp 1，设计稿 §5）
                            double h = Math.hypot(p.getX() - target.x, p.getZ() - target.z);
                            var sn = NullArmy.unitOf(p).shadow.snap;
                            double r = zoneR[0] + io.github.noncontextual.playerecho.brain.core.Blast.safeDistance(zoneP[0], 1, sn.blast.difficulty, sn.self.armor, sn.self.toughness,
                                    sn.blast.epf, sn.self.resistance);
                            d.append(String.format(Locale.ROOT, " %.1f/%.1f", h, r));
                            // P-125（12-12）：断言 = 第一辆落地时在散布半径外；散布 + ZONE_CLEAR（blast_defence.md §5）与 1 HP 线只报
                            if (h > zoneR[0]) out++;
                            if (h > zoneR[0] + io.github.noncontextual.playerecho.brain.skill.reflex.BlastDefence.ZONE_CLEAR) clear[0]++;
                        }
                        outsideAtImpact[off ? 1 : 0] = out;
                        log("AC-BLAST-3 %s: first impact at +%d, soldiers' distance from the target / own zone radius%s", off ? "off" : "on", tick - start[0], d);
                    }
                    if (run[0].finished() && run[0].live() == 0) {
                        if (endAt[0] < 0) endAt[0] = tick;
                        if (tick - endAt[0] < 200) return false;
                        double sum = 0;
                        int home = 0;
                        for (int i = 0; i < units.size(); i++) {
                            sum += hp0[i] - units.get(i).getHealth();
                            if (Math.hypot(units.get(i).getX() - target.x, units.get(i).getZ() - target.z) < 6) home++;
                        }
                        dmg[off ? 1 : 0] = sum;
                        if (!off) back[0] = home;
                        log("AC-BLAST-3 %s: total damage %.1f, back within 6 blocks of the target 200 ticks after the end: %d / 4", off ? "off" : "on", sum, home);
                        stage[0] = off ? 5 : 3;
                    }
                    ctx.assertTrue(tick - start[0] < 1200, "bombardment did not finish");
                    return false;
                }
                default -> {
                    log("AC-BLAST-3 summary: total damage on %.1f / off %.1f; outside the scatter at the first impact on %d / off %d (scatter + 4, both runs: %d); returned %d / 4",
                            dmg[0], dmg[1], outsideAtImpact[0], outsideAtImpact[1], clear[0], back[0]);
                    TntBombard.stop(server, leader.getUUID());
                    if (job[0] != null && !job[0].finished) job[0].abort();
                    ctx.assertTrue(outsideAtImpact[0] == 4, "on: all four were outside the scatter when the first cart landed");
                    ctx.assertTrue(dmg[0] <= 0, "on: the bombardment hurt nobody");
                    ctx.assertTrue(back[0] >= 3, "on: returned to the stand spot after the bombardment");
                    ctx.assertTrue(dmg[0] <= dmg[1], "on: no more damage than standing in the target");
                    return true;
                }
            }
        });
    }
}
