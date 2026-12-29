package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.ui.SpecialItemText;
import io.github.noncontextual.playerecho.ui.SpecialItemsCatalog;
import io.github.noncontextual.playerecho.ui.StrikeInteractions;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.boss.CannonRods;
import io.github.noncontextual.playerecho.army.ArmyWeapons;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.world.SupplyMarks;

import io.github.noncontextual.playerecho.weapons.ExplosionRules;
import io.github.noncontextual.playerecho.weapons.MobOrbital;
import io.github.noncontextual.playerecho.weapons.OrbitalCannon;
import io.github.noncontextual.playerecho.weapons.WolfCannon;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** design/orbital_wolf_cannon_1124.md §5 */
public class OrbitalWolfCannonGameTests {
    private static final String ENV = "fakesoldiers-gametest:ac_";

    @GameTest(environment = ENV + "boss_wolf_gesture", structure = "fakesoldiers-gametest:arena", maxTicks = 650)
    public void ac_boss_wolf_gesture_uses_backpack_rod_in_combat(GameTestHelper ctx) {
        boolean[] equipped = {false};
        LeaderPanelGameTests.run(ctx, "gt_wolf_target", (target, tick) -> {
            var world = ctx.getLevel();
            var server = world.getServer();
            try {
                if (tick == 0) {
                    target.setGameMode(GameType.SURVIVAL);
                    target.setInvulnerable(true);
                    var r = CommandGameTests.run(CommandGameTests.asOp(target), "pecho summon FlameFrags target gt_wolf_target");
                    ctx.assertTrue(r.result() == 1, "summon failed: " + r.out().strings());
                }
                var boss = server.getPlayerList().getPlayerByName("FlameFrags");
                if (boss != null && boss.tickCount >= 15 && !equipped[0]) {
                    // C21：Bot 与真人同一条方块命中，瞄向空中（射程内没有方块）不放；瞄地上的目标有方块
                    ctx.assertTrue(CannonRods.aimedBlock(boss, boss.position().add(0, 60, 0), WolfCannon.RANGE) == null, "a Bot aiming at open sky has no block to fire at");
                    ctx.assertTrue(target.onGround() && CannonRods.aimedBlock(boss, target.position(), WolfCannon.RANGE) != null, "a Bot aiming at a grounded target hits a block");
                    var inv = boss.getInventory();
                    for (int i = 0; i < 36; i++) if (WolfCannon.isRod(inv.getItem(i))) inv.setItem(i, ItemStack.EMPTY);
                    inv.setItem(17, WolfCannon.rod(1));
                    equipped[0] = true;
                }
                if (boss != null && equipped[0]) {
                    var wolves = world.getEntitiesOfClass(Wolf.class, target.getBoundingBox().inflate(64),
                            wolf -> wolf.getOwner() == boss && wolf.getTags().contains(WolfCannon.TAG));
                    if (!wolves.isEmpty()) {
                        for (var wolf : wolves) wolf.discard();
                        for (int i = 0; i < 36; i++) ctx.assertTrue(!WolfCannon.isRod(boss.getInventory().getItem(i)), "firing spends the only loose rod");
                        ctx.assertTrue(wolves.size() == 1, "firing the real one-wolf rod creates exactly one wolf");
                        BossSummons.remove("flamefrags", server);
                        return true;
                    }
                }
                ctx.assertTrue(tick < 500, "summoned FlameFrags never fired his backpack rod in combat");
                return false;
            } catch (RuntimeException failed) {
                BossSummons.remove("flamefrags", server);
                throw failed;
            }
        });
    }

    /** 群友 12-24：召唤面板点出来的 Wemmbu 不放轨道炮（命令召唤的会放） */
    @GameTest(environment = ENV + "panel_wemmbu_orbital", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void ac_panel_summoned_wemmbu_fires_his_orbital_rod(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_panel_wemmbu", (target, tick) -> {
            var server = ctx.getLevel().getServer();
            try {
                if (tick == 0) {
                    CommandGameTests.op(target, true);
                    target.setGameMode(GameType.SURVIVAL);
                    target.setInvulnerable(true);
                    CommandGameTests.run(target.createCommandSourceStack(), "pecho summon");
                    var card = target.containerMenu.slots.stream().filter(s -> s.getItem().getHoverName().getString().startsWith("Wemmbu")).findFirst().orElse(null);
                    ctx.assertTrue(card != null, "the catalog lists Wemmbu");
                    target.containerMenu.clicked(card.index, 0, net.minecraft.world.inventory.ClickType.PICKUP, target);
                    ctx.assertTrue(target.containerMenu instanceof io.github.noncontextual.playerecho.ui.SummonActions, "the card opens the summon page");
                    target.containerMenu.clicked(io.github.noncontextual.playerecho.ui.SummonActions.SUMMON, 0, net.minecraft.world.inventory.ClickType.PICKUP, target);
                    target.closeContainer();
                }
                var boss = server.getPlayerList().getPlayerByName("Wemmbu");
                if (boss != null && !tnts(ctx, target.blockPosition()).isEmpty()) {
                    for (var tnt : tnts(ctx, target.blockPosition())) tnt.discard();
                    BossSummons.removeAll(server);
                    return true;
                }
                ctx.assertTrue(tick < 500, "panel-summoned Wemmbu never fired: online=" + (boss != null));
                return false;
            } catch (RuntimeException failed) {
                BossSummons.removeAll(server);
                throw failed;
            }
        });
    }

    /** 图腾挪到第 10 格，竿拿在主手；生存模式（一次性损坏只在非创造） */
    private static ItemStack hold(ServerPlayer player, ItemStack rod) {
        player.setGameMode(GameType.SURVIVAL);
        if (Tokens.isToken(player.getMainHandItem())) player.getInventory().setItem(9, player.getMainHandItem().copy());
        player.setItemInHand(InteractionHand.MAIN_HAND, rod);
        return player.getMainHandItem();
    }

    /** §1：钓竿、纯文本自定义名（无样式，原版按斜体显示）、4/64、无附魔无光效、说明行、NBT 往返不丢 */
    private static void looksRight(GameTestHelper ctx, ItemStack rod, String name, String[] lore) {
        ctx.assertTrue(rod.is(Items.FISHING_ROD), name + ": fishing rod");
        var custom = rod.get(DataComponents.CUSTOM_NAME);
        ctx.assertTrue(Component.literal(name).equals(custom) && custom.getStyle().equals(Style.EMPTY), name + ": plain literal custom name with no style, got " + custom);
        ctx.assertTrue(Integer.valueOf(64).equals(rod.get(DataComponents.MAX_DAMAGE)) && rod.getDamageValue() == 60, name + ": 4 / 64 durability");
        ctx.assertTrue(rod.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY).isEmpty(), name + ": no enchantments");
        ctx.assertTrue(!rod.has(DataComponents.ENCHANTMENT_GLINT_OVERRIDE) && !rod.hasFoil(), name + ": no glint");
        var lines = LoreAsserts.raw(rod);
        ctx.assertTrue(lines != null && lines.lines().stream().map(Component::getString).toList().equals(List.of(lore)), name + ": lore " + lines);
        var ops = ctx.getLevel().registryAccess().createSerializationContext(NbtOps.INSTANCE);
        ItemStack back = ItemStack.CODEC.parse(ops, ItemStack.CODEC.encodeStart(ops, rod).getOrThrow()).getOrThrow();
        ctx.assertTrue(ItemStack.matches(rod, back), name + ": NBT round trip keeps every component");
        ctx.assertTrue(OrbitalCannon.isRod(back) == OrbitalCannon.isRod(rod) && WolfCannon.isRod(back) == WolfCannon.isRod(rod), name + ": still recognised after the round trip");
    }

    /** 在建筑上限下对天空：不是方块，提示且不消耗；返回之后对准的方块 */
    private static BlockPos aimMissThenFloor(GameTestHelper ctx, ServerPlayer player, ItemStack rod, Runnable use, String what) {
        var home = player.position();
        // raycast(…, 0, …) 读上一 tick 的位置与朝向：连同 last* 一起设
        player.snapTo(home.x, ctx.getLevel().getMaxY() - 2, home.z, 0, -90);
        ctx.assertTrue(player.pick(OrbitalCannon.RANGE, 0, false).getType() != HitResult.Type.BLOCK, "looking up from the build limit hits no block");
        use.run();
        ctx.assertTrue(player.getMainHandItem() == rod && rod.getCount() == 1 && rod.getDamageValue() == 60, what + ": a miss does not consume the rod");
        player.snapTo(home.x, home.y, home.z, 0, 30);
        var hit = player.pick(OrbitalCannon.RANGE, 0, false);
        ctx.assertTrue(hit instanceof BlockHitResult && hit.getType() == HitResult.Type.BLOCK, "looking down at the floor hits a block");
        return ((BlockHitResult) hit).getBlockPos();
    }

    private static List<PrimedTnt> tnts(GameTestHelper ctx, BlockPos target) {
        return ctx.getLevel().getEntitiesOfClass(PrimedTnt.class, new AABB(target).inflate(24, 400, 24), e -> e.getTags().contains(OrbitalCannon.TAG));
    }

    private record Seen(double dx, double y, double dz, double vx, double vy, double vz, int detonation, Object owner) {}

    /** 每 tick 记下新出现的 TNT（引信 + 年龄 = 生成时的引信；生成那 tick 的位置与速度）后丢掉，免得在测试场里爆 */
    private static void collect(GameTestHelper ctx, BlockPos target, Map<Integer, Seen> seen) {
        for (PrimedTnt t : tnts(ctx, target)) {
            var v = t.getDeltaMovement();
            seen.putIfAbsent(t.getId(), new Seen(t.getX() - (target.getX() + 0.5), t.getY(), t.getZ() - (target.getZ() + 0.5), v.x, v.y, v.z, t.getFuse() + t.tickCount, t.getOwner()));
            t.discard();
        }
    }

    /** §2 Stab：本 tick 在目标列 targetY-100..+10（界内）每格一发静止 TNT，引信 2 */
    @GameTest(environment = ENV + "orbital_stab_rod", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void stabShotFillsTheTargetColumnInOneTick(GameTestHelper ctx) {
        BlockPos[] target = {null};
        int[] fired = {-1};
        Map<Integer, Seen> seen = new TreeMap<>();
        LeaderPanelGameTests.run(ctx, "gt_orbital_stab", (player, tick) -> {
            if (tick < 3) return false;
            if (target[0] == null) {
                ItemStack rod = hold(player, OrbitalCannon.rod(OrbitalCannon.STAB));
                looksRight(ctx, rod, OrbitalCannon.STAB_NAME, OrbitalCannon.lore(OrbitalCannon.STAB));
                ctx.assertTrue(OrbitalCannon.mode(rod).equals(OrbitalCannon.STAB) && SpecialItemText.marked(rod), "custom data playerecho_orbital_cannon = stab");
                OrbitalCannon.last = null;
                target[0] = aimMissThenFloor(ctx, player, rod, () -> OrbitalCannon.use(player, rod, LeaderNotify::actionBar), "stab");
                ctx.assertTrue(OrbitalCannon.last == null, "a miss launches nothing");
                ctx.assertTrue(Tokens.carries(player, "null"), "unrelated token in inventory");
                StrikeInteractions.onUseItem(player, ctx.getLevel(), InteractionHand.MAIN_HAND);
                ctx.assertTrue(player.getMainHandItem().isEmpty(), "one-use: the rod breaks on a successful fire in survival");
                var world = ctx.getLevel();
                List<Integer> ys = OrbitalCannon.stabYs(world.getMinY(), world.getMaxY(), target[0].getY());
                var s = OrbitalCannon.last;
                ctx.assertTrue(s != null && s.mode.equals(OrbitalCannon.STAB) && s.planned == ys.size() && s.spawned == ys.size(), "all " + ys.size() + " TNT spawn in the firing tick, got " + (s == null ? null : s.spawned));
                collect(ctx, target[0], seen);
                ctx.assertTrue(seen.size() == ys.size(), "seen " + seen.size() + " of " + ys.size() + " in the firing tick");
                TreeMap<Integer, Integer> perY = new TreeMap<>();
                for (Seen t : seen.values()) {
                    ctx.assertTrue(Math.abs(t.dx()) < 1e-9 && Math.abs(t.dz()) < 1e-9, "all on the target column centre, off by " + t.dx() + "," + t.dz());
                    ctx.assertTrue(t.vx() == 0 && t.vy() == 0 && t.vz() == 0, "at rest, got " + t.vx() + "," + t.vy() + "," + t.vz());
                    ctx.assertTrue(t.detonation() == OrbitalCannon.STAB_FUSE, "fuse 2, got " + t.detonation());
                    ctx.assertTrue(t.owner() == player, "the shooter is the causing entity");
                    perY.merge((int) Math.floor(t.y()), 1, Integer::sum);
                }
                ctx.assertTrue(perY.keySet().equals(new java.util.TreeSet<>(ys)) && perY.values().stream().allMatch(n -> n == 1), "one per block from " + ys.get(0) + " to " + ys.get(ys.size() - 1) + ", got " + perY);
                fired[0] = tick;
                return false;
            }
            collect(ctx, target[0], seen);
            ctx.assertTrue(seen.size() == OrbitalCannon.last.planned, "nothing spawns after the firing tick, seen " + seen.size());
            return true;
        });
    }

    /** §2 Nuke，NUKE10_1213：本 tick 在目标上方 40 格同一点生成 601 发，中心静止 + 10 环 × 60 发水平放射（0.2..2.0，固定半径、左右偏 1°–5°），引信 80 */
    @GameTest(environment = ENV + "orbital_nuke_rod", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void nukeShotBurstsIndependentRingsFromOneSkyPoint(GameTestHelper ctx) {
        BlockPos[] target = {null};
        Map<Integer, Seen> seen = new TreeMap<>();
        LeaderPanelGameTests.run(ctx, "gt_orbital_nuke", (player, tick) -> {
            if (tick < 3) return false;
            if (target[0] == null) {
                ItemStack rod = hold(player, OrbitalCannon.rod(OrbitalCannon.NUKE));
                looksRight(ctx, rod, OrbitalCannon.NUKE_NAME, OrbitalCannon.lore(OrbitalCannon.NUKE));
                ctx.assertTrue(OrbitalCannon.mode(rod).equals(OrbitalCannon.NUKE) && SpecialItemText.marked(rod), "custom data playerecho_orbital_cannon = nuke");
                OrbitalCannon.last = null;
                target[0] = aimMissThenFloor(ctx, player, rod, () -> OrbitalCannon.use(player, rod, LeaderNotify::actionBar), "nuke");
                ctx.assertTrue(OrbitalCannon.last == null, "a miss launches nothing");
                OrbitalCannon.use(player, rod, LeaderNotify::actionBar);
                ctx.assertTrue(player.getMainHandItem().isEmpty(), "one-use: the rod breaks on a successful fire in survival");
                var s = OrbitalCannon.last;
                ctx.assertTrue(s != null && s.mode.equals(OrbitalCannon.NUKE) && s.planned == 601 && s.spawned == 601, "601 TNT in the firing tick, got " + (s == null ? null : s.spawned));
                collect(ctx, target[0], seen);
                ctx.assertTrue(seen.size() == 601, "seen " + seen.size() + " of 601 in the firing tick");
                int y = Math.min(ctx.getLevel().getMaxY() - 2, target[0].getY() + 40);
                TreeMap<Integer, Integer> perRing = new TreeMap<>();
                // 偏移超过半个间隔时，相邻两发会交换顺序。按实体生成 ID 还原各自的基准角。
                for (Seen t : seen.values()) {
                    ctx.assertTrue(Math.abs(t.dx()) < 1e-9 && Math.abs(t.dz()) < 1e-9 && Math.abs(t.y() - y) < 1e-9, "all at the sky origin (cx, " + y + ", cz), got " + t.dx() + "," + t.y() + "," + t.dz());
                    ctx.assertTrue(t.vy() == 0, "horizontal only, vy " + t.vy());
                    ctx.assertTrue(t.detonation() == 80, "fuse 80, got " + t.detonation());
                    ctx.assertTrue(t.owner() == player, "the shooter is the causing entity");
                    double speed = Math.hypot(t.vx(), t.vz());
                    int ring = (int) Math.round(speed / 0.2);
                    ctx.assertTrue(Math.abs(speed - 0.2 * ring) < 1e-9, "off ring " + ring + ": " + speed);
                    int j = perRing.merge(ring, 1, Integer::sum) - 1;
                    if (ring == 0) continue;
                    double angle = Math.toDegrees(Math.atan2(t.vz(), t.vx()));
                    double offset = Math.abs(Math.IEEEremainder(angle - 6 * j, 360));
                    ctx.assertTrue(offset >= 1 - 1e-9 && offset <= 5 + 1e-9, "ring " + ring + " slot " + j + " offset " + offset);
                }
                TreeMap<Integer, Integer> want = new TreeMap<>(Map.of(0, 1));
                for (int r = 1; r <= 10; r++) want.put(r, 60);
                ctx.assertTrue(perRing.equals(want), "rings 0 / 1..10 × 1 / 60, got " + perRing);
                return false;
            }
            collect(ctx, target[0], seen);
            ctx.assertTrue(seen.size() == 601, "nothing spawns after the firing tick, seen " + seen.size());
            return true;
        });
    }

    /** NUKE10_1213（BENCH，quarantine.txt）：一发 Nuke 从生成到引爆每 tick 的服务器用时，破坏地形开；同一点连放 ROUNDS 发 */
    @GameTest(environment = ENV + "orbital_nuke_perf", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void nukeExplosionTickTime(GameTestHelper ctx) {
        final int ROUNDS = 3;
        var server = ctx.getLevel().getServer();
        int sim0 = server.getPlayerList().getSimulationDistance();
        boolean orbital0 = ExplosionRules.orbitalTerrain;
        Runnable restore = () -> { server.getPlayerList().setSimulationDistance(sim0); ExplosionRules.orbitalTerrain = orbital0; };
        BlockPos[] target = {null};
        int[] round = {0}, fired = {-1}, gone = {-1};
        TreeMap<Integer, Long> nanos = new TreeMap<>();
        TreeMap<Integer, Integer> alive = new TreeMap<>();
        LeaderPanelGameTests.run(ctx, "gt_orbital_nuke_perf", (player, tick) -> {
            try {
                int now = server.getTickCount();
                long[] tt = server.getTickTimesNanos();
                nanos.put(now - 1, tt[(now - 1) % tt.length]);
                if (tick < 3) return false;
                var world = ctx.getLevel();
                if (target[0] == null) {
                    server.getPlayerList().setSimulationDistance(Math.max(10, sim0));
                    ExplosionRules.orbitalTerrain = true;
                    player.setGameMode(GameType.CREATIVE);
                    player.setInvulnerable(true);
                    target[0] = ctx.absolutePos(new BlockPos(10, 0, 10));
                }
                if (fired[0] < 0) {
                    if (gone[0] >= 0 && now < gone[0] + 10) return false;
                    var s = OrbitalCannon.launch(world, player, target[0], OrbitalCannon.NUKE);
                    ctx.assertTrue(s.spawned == 601, "601 TNT spawned, got " + s.spawned);
                    fired[0] = now;
                    gone[0] = -1;
                    return false;
                }
                int n = world.getEntitiesOfClass(PrimedTnt.class, new AABB(target[0]).inflate(96, 400, 96), e -> e.getTags().contains(OrbitalCannon.TAG)).size();
                alive.put(now, n);
                if (gone[0] < 0) {
                    if (n > 0) {
                        ctx.assertTrue(now - fired[0] <= 90, "round " + round[0] + ": " + n + " TNT still alive 90 ticks after firing");
                        return false;
                    }
                    gone[0] = now;
                    ctx.assertTrue(alive.getOrDefault(now - 1, -1) == 601, "round " + round[0] + ": all 601 explode in one tick, before that " + alive.get(now - 1) + " alive");
                }
                if (now < gone[0] + 3) return false;
                long[] flight = nanos.subMap(fired[0] + 5, gone[0] - 3).values().stream().mapToLong(Long::longValue).sorted().toArray();
                long[] before = nanos.subMap(fired[0] - 3, fired[0]).values().stream().mapToLong(Long::longValue).sorted().toArray();
                StringBuilder around = new StringBuilder();
                long peak = 0;
                for (int k = gone[0] - 2; k <= gone[0] + 1; k++) {
                    long v = nanos.getOrDefault(k, -1L);
                    peak = Math.max(peak, v);
                    around.append(String.format(java.util.Locale.ROOT, " %+d:%.1f", k - gone[0], v / 1e6));
                }
                SoldierGameTests.log("NUKE10-PERF round %d: 601 TNT, explosion tick %.1f ms (ticks around the drop to 0, ms:%s); spawn tick %.2f ms; flight median %.2f max %.2f ms (n=%d); before firing max %.2f ms; terrain=%b",
                        round[0] + 1, peak / 1e6, around, nanos.getOrDefault(fired[0], -1L) / 1e6, flight[flight.length / 2] / 1e6, flight[flight.length - 1] / 1e6, flight.length,
                        before.length == 0 ? -1 : before[before.length - 1] / 1e6, ExplosionRules.orbitalTerrain);
                fired[0] = -1;
                if (++round[0] < ROUNDS) return false;
                restore.run();
                return true;
            } catch (RuntimeException failed) {
                restore.run();
                throw failed;
            }
        });
    }

    @GameTest(environment = ENV + "wolf_cannon_rod", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void wolfCannonDropsFortyArmouredTamedBuffedWolves(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_wolf_cannon", (player, tick) -> {
            if (tick < 3) return false;
            var world = ctx.getLevel();
            ItemStack rod = hold(player, WolfCannon.rod(WolfCannon.DEFAULT_COUNT));
            looksRight(ctx, rod, WolfCannon.NAME, WolfCannon.lore(WolfCannon.DEFAULT_COUNT));
            var data = rod.get(DataComponents.CUSTOM_DATA).copyTag();
            ctx.assertTrue(data.getBooleanOr(WolfCannon.KEY, false) && data.getIntOr(WolfCannon.COUNT_KEY, 0) == 40 && SpecialItemText.marked(rod), "custom data wolf cannon = true, count = 40");
            var glinted = WolfCannon.rod(3);
            glinted.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            glinted.set(DataComponents.CUSTOM_NAME, Component.literal("x").withStyle(st -> st.withItalic(false)));
            OrbitalCannon.appearance(glinted, WolfCannon.NAME);
            looksRight(ctx, glinted, WolfCannon.NAME, WolfCannon.lore(3));
            BlockPos target = aimMissThenFloor(ctx, player, rod, () -> ArmyWeapons.useWolfCannon(player, rod), "wolf");
            AABB around = new AABB(target).inflate(12);
            ctx.assertTrue(world.getEntitiesOfClass(Wolf.class, around, e -> e.getTags().contains(WolfCannon.TAG)).isEmpty(), "a miss spawns no wolves");
            ctx.assertTrue(Tokens.carries(player, "null"), "unrelated token in inventory");
            StrikeInteractions.onUseItem(player, world, InteractionHand.MAIN_HAND);
            ctx.assertTrue(player.getMainHandItem().isEmpty(), "one-use: the rod breaks on a successful drop in survival");
            var wolves = world.getEntitiesOfClass(Wolf.class, around, e -> e.getTags().contains(WolfCannon.TAG));
            ctx.assertTrue(wolves.size() == 40, "40 wolves by default, got " + wolves.size());
            for (Wolf w : wolves) {
                ctx.assertTrue(w.isTame() && w.isOwnedBy(player), "tamed to the shooter");
                ctx.assertTrue(w.getBodyArmorItem().is(Items.WOLF_ARMOR), "wears vanilla wolf armor");
                var str = w.getEffect(MobEffects.STRENGTH);
                var spd = w.getEffect(MobEffects.SPEED);
                var fire = w.getEffect(MobEffects.FIRE_RESISTANCE);
                ctx.assertTrue(str != null && str.getAmplifier() == 1 && spd != null && spd.getAmplifier() == 1 && fire != null && fire.getAmplifier() == 0,
                        "Strength II, Speed II, Fire Resistance I");
                ctx.assertTrue(str.getDuration() > 2300 && str.getDuration() <= WolfCannon.BUFF_TICKS, "2-minute buffs, got " + str.getDuration());
                double r = Math.hypot(w.getX() - (target.getX() + 0.5), w.getZ() - (target.getZ() + 0.5));
                ctx.assertTrue(r >= WolfCannon.RING_MIN - 1e-6 && r <= WolfCannon.RING_MAX + 1e-6, "rings 2.0–5.5 around the target, r=" + r);
                ctx.assertTrue(world.noCollision(w), "not stuck in a block at " + w.blockPosition());
            }
            player.getInventory().clearContent();
            world.getServer().getCommands().performPrefixedCommand(CommandGameTests.asOp(player).withSuppressedOutput(), "pecho give orbital wolf 5");
            ItemStack given = ItemStack.EMPTY;
            for (int i = 0; i < player.getInventory().getContainerSize(); i++) if (WolfCannon.isRod(player.getInventory().getItem(i))) given = player.getInventory().getItem(i);
            ctx.assertTrue(WolfCannon.count(given) == 5, "/playerecho give orbital wolf 5 gives a 5-wolf rod");
            // WOLFCLEAN1213
            Wolf stray = net.minecraft.world.entity.EntityType.WOLF.create(world, net.minecraft.world.entity.EntitySpawnReason.MOB_SUMMONED);
            stray.snapTo(target.getX() + 0.5, target.getY() + 1, target.getZ() + 0.5, 0, 0);
            stray.addTag(WolfCannon.TAG);
            world.addFreshEntity(stray);
            player.getInventory().clearContent();
            player.setHealth(0);
            player.die(world.damageSources().genericKill());
            ctx.assertTrue(wolves.stream().allMatch(Wolf::isRemoved), "the shooter's cannon wolves leave when the shooter dies");
            ctx.assertTrue(!stray.isRemoved(), "a cannon wolf with no owner stays");
            stray.discard();
            return true;
        });
    }

    /** 实心 5×5×5 石头、中心挖空，返回还剩几块石头（完好 = 124） */
    private static int stoneCube(GameTestHelper ctx, BlockPos centre, boolean build) {
        int stone = 0;
        for (BlockPos p : BlockPos.betweenClosed(centre.offset(-2, -2, -2), centre.offset(2, 2, 2))) {
            if (build) ctx.setBlock(p, p.equals(centre) ? Blocks.AIR : Blocks.STONE);
            if (ctx.getBlockState(p).is(Blocks.STONE)) stone++;
        }
        return stone;
    }

    private static PrimedTnt lit(GameTestHelper ctx, BlockPos centre, boolean orbital) {
        var at = ctx.absoluteVec(net.minecraft.world.phys.Vec3.atBottomCenterOf(centre));
        PrimedTnt t = new PrimedTnt(ctx.getLevel(), at.x, at.y, at.z, null);
        t.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        t.setFuse(1);
        if (orbital) t.addTag(OrbitalCannon.TAG);
        ctx.getLevel().addFreshEntity(t);
        return t;
    }

    /**
     * 开发者面板「TNT 轨道炮破坏地形」（ExplosionRules.orbitalTerrain，TntEntityMixin）：关 = 带 OrbitalCannon.TAG 的 TNT 只伤实体、石头完好，
     * 同时不带标记的原版 TNT 照常炸；开 = 跟随 tntExplodes 炸方块，掉落物开关（关）照样管它。全局开关，结束还原
     */
    @GameTest(environment = ENV + "orbital_terrain_toggle", structure = "fakesoldiers-gametest:arena", maxTicks = 60)
    public void orbitalTerrainSwitchGatesOnlyOrbitalTnt(GameTestHelper ctx) {
        boolean orbital0 = ExplosionRules.orbitalTerrain, drops0 = ExplosionRules.drops;
        BlockPos keep = new BlockPos(4, 2, 4), vanilla = new BlockPos(13, 2, 4), breaks = new BlockPos(22, 2, 4);
        int[] plainLeft = {-1};
        Runnable restore = () -> { ExplosionRules.orbitalTerrain = orbital0; ExplosionRules.drops = drops0; };
        java.util.function.Consumer<Runnable> guarded = r -> {
            try { r.run(); } catch (RuntimeException failure) { restore.run(); throw failure; }
        };
        ctx.runAtTickTime(1, () -> guarded.accept(() -> {
            ExplosionRules.orbitalTerrain = false;
            ExplosionRules.drops = false;
            stoneCube(ctx, keep, true);
            stoneCube(ctx, vanilla, true);
            lit(ctx, keep, true);
            lit(ctx, vanilla, false);
        }));
        ctx.runAtTickTime(6, () -> guarded.accept(() -> {
            ctx.assertTrue(ctx.getLevel().getEntitiesOfClass(PrimedTnt.class, ctx.absoluteAABB(new AABB(0, 0, 0, 28, 6, 24)), e -> true).isEmpty(), "both TNT have exploded");
            int left = stoneCube(ctx, keep, false);
            ctx.assertTrue(left == 124, "switch off: orbital TNT breaks no stone, " + left + " / 124 left");
            plainLeft[0] = stoneCube(ctx, vanilla, false);
            ctx.assertTrue(plainLeft[0] < 124, "untagged vanilla TNT is untouched by the switch and still breaks stone, " + plainLeft[0] + " / 124 left");
            ExplosionRules.orbitalTerrain = true;
            stoneCube(ctx, breaks, true);
            lit(ctx, breaks, true);
        }));
        ctx.runAtTickTime(11, () -> guarded.accept(() -> {
            int left = stoneCube(ctx, breaks, false);
            ctx.assertTrue(left < 124, "switch on: orbital TNT follows tntExplodes and breaks stone, " + left + " / 124 left");
            var dropped = ctx.getLevel().getEntitiesOfClass(ItemEntity.class, ctx.absoluteAABB(new AABB(breaks).inflate(4)), e -> true);
            ctx.assertTrue(dropped.isEmpty(), "drops switch off also governs orbital TNT: " + dropped.size() + " item entities");
            restore.run();
            SoldierGameTests.log("AC-ORBITAL-TERRAIN: off keeps 124/124 stone, vanilla TNT left %d, on left %d", plainLeft[0], left);
            ctx.succeed();
        }));
    }

    private static int[] modes(List<ItemStack> stacks, int from, int to) {
        int[] n = new int[3];
        for (int i = from; i < Math.min(to, stacks.size()); i++) {
            ItemStack s = stacks.get(i);
            if (OrbitalCannon.isRod(s)) n[OrbitalCannon.NUKE.equals(OrbitalCannon.mode(s)) ? 1 : 0]++;
            else if (WolfCannon.isRod(s)) n[2]++;
        }
        return n;
    }

    /** 作者 11-24：特殊物品面板 6–8 格是三支新竿；Wemmbu 带 3 Stab + 3 Nuke + 一盒 27 支（14 + 13），FlameFrags 背包一支狼炮；两套升版；面板不把那盒或竿当具名物品重复列 */
    @GameTest(environment = ENV + "cannon_kits", structure = "fakesoldiers-gametest:arena", maxTicks = 20)
    public void cannonsInCatalogAndPersonKits(GameTestHelper ctx) {
        var server = ctx.getLevel().getServer();
        var entries = SpecialItemsCatalog.build(server);
        int mob = java.util.stream.IntStream.range(0, entries.size()).filter(i -> MobOrbital.isRod(entries.get(i).icon())).findFirst().orElseThrow();
        var cannons = entries.subList(mob + 1, mob + 4);
        ItemStack stab = cannons.get(0).icon(), nuke = cannons.get(1).icon(), wolf = cannons.get(2).icon();
        ctx.assertTrue(OrbitalCannon.isRod(stab) && OrbitalCannon.STAB.equals(OrbitalCannon.mode(stab)) && stab.getHoverName().getString().equals(OrbitalCannon.STAB_NAME), "Mob Orbital is followed by Stab Shot, got " + stab);
        ctx.assertTrue(OrbitalCannon.isRod(nuke) && OrbitalCannon.NUKE.equals(OrbitalCannon.mode(nuke)) && nuke.getHoverName().getString().equals(OrbitalCannon.NUKE_NAME), "next is Nuke Shot, got " + nuke);
        ctx.assertTrue(WolfCannon.isRod(wolf) && WolfCannon.count(wolf) == WolfCannon.DEFAULT_COUNT && wolf.getHoverName().getString().equals(WolfCannon.NAME), "next is Wolf Cannon, got " + wolf);
        ctx.assertTrue(cannons.stream().allMatch(e -> ItemStack.matches(e.issue().get(), e.icon())), "issued copies match the icons");
        long rods = entries.stream().filter(e -> OrbitalCannon.isRod(e.icon()) || WolfCannon.isRod(e.icon())).count();
        ctx.assertTrue(rods == 3, "the kit rods are not listed again as named items: " + rods + " cannon entries");
        ctx.assertTrue(entries.stream().noneMatch(e -> e.icon().getHoverName().getString().equals(OrbitalCannon.KIT_BOX_NAME)), "the Wemmbu cannon box is not listed as a named item");

        List<ItemStack> we = Kits.builtinDefault(server, "person:Wemmbu.kingdoms"), weEnder = Kits.builtinEnder(server, "person:Wemmbu.kingdoms");
        int[] loose = modes(we, 0, 41), mainLoose = modes(we, 0, 36);
        ctx.assertTrue(mainLoose[0] == OrbitalCannon.KIT_STAB && mainLoose[1] == OrbitalCannon.KIT_NUKE && loose[0] == mainLoose[0] && loose[1] == mainLoose[1],
                "Wemmbu: 3 Stab + 3 Nuke loose in main 0–35, got main " + mainLoose[0] + "/" + mainLoose[1] + " all " + loose[0] + "/" + loose[1]);
        ctx.assertTrue(weEnder == null || weEnder.stream().noneMatch(s -> OrbitalCannon.isRod(s) || s.is(Items.SHULKER_BOX)), "Wemmbu: no cannon overflow in the ender chest, got " + weEnder);
        List<ItemStack> boxes = new java.util.ArrayList<>();
        for (int i = 0; i < 36; i++) if (we.get(i).is(Items.SHULKER_BOX) && !SupplyMarks.boxContentsCopy(we.get(i)).isEmpty()) boxes.add(we.get(i));
        ctx.assertTrue(boxes.size() == 1, "Wemmbu: exactly one cannon box in main 0–35, got " + boxes.size());
        long weFree = we.subList(0, 36).stream().filter(ItemStack::isEmpty).count();
        ctx.assertTrue(weFree >= 5, "Wemmbu: main keeps ≥ 5 empty slots, got " + weFree);
        var inside = SupplyMarks.boxContentsCopy(boxes.get(0));
        int[] boxed = modes(inside, 0, inside.size());
        ctx.assertTrue(inside.size() == 27 && inside.stream().allMatch(OrbitalCannon::isRod) && boxed[0] == OrbitalCannon.BOX_STAB && boxed[1] == OrbitalCannon.BOX_NUKE,
                "Wemmbu box: 27 rods, 14 Stab + 13 Nuke, got " + inside.size() + " / " + boxed[0] + " / " + boxed[1]);
        ctx.assertTrue(boxes.get(0).get(DataComponents.CUSTOM_NAME) == null, "Wemmbu box has no custom name");

        List<ItemStack> ff = Kits.builtinDefault(server, "person:FlameFrags.law_war");
        int[] ffAll = modes(ff, 0, 41), ffMain = modes(ff, 9, 36);
        ctx.assertTrue(ffAll[2] == 1 && ffMain[2] == 1 && ffAll[0] + ffAll[1] == 0, "FlameFrags: one Wolf Cannon in the backpack, got " + ffAll[2] + " (backpack " + ffMain[2] + ")");
        ctx.assertTrue(Kits.builtinVersion("person:Wemmbu.kingdoms") >= 7 && Kits.builtinVersion("person:FlameFrags.law_war") >= 7, "both kits bumped so untouched saves refresh");
        long ffFree = ff.subList(0, 36).stream().filter(ItemStack::isEmpty).count();
        SoldierGameTests.log("AC-CANNON-KITS catalog 6-8 ok; Wemmbu main %d/%d + box 14/13, main free %d; FlameFrags wolf 1, main free %d",
                mainLoose[0], mainLoose[1], weFree, ffFree);
        ctx.succeed();
    }
}
