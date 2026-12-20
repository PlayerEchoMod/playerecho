package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.stats.Stats;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import java.util.Set;

/**
 * W4-A 隐身静止（r3 Lich / Shade / Haunt）：隐身已过、烟花用光的锤兵在首领身边放下补给盒，续隐身在开盒前先喷，
 * 之后首领走远、下跟随。判据：首领挪走后 FOLLOW_WINDOW tick 内兵离首领近 FOLLOW_GAIN 格
 */
public class W4InvisGameTests {
    static final int FOLLOW_WINDOW = 600, SETUP_LIMIT = 900;
    static final double FOLLOW_GAIN = 30;

    @GameTest(environment = "fakesoldiers-gametest:ac_w4_invis_supply", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2000)
    public void aWraithThatBoxesUpAndSplashesFollowsTheLeaderAway(GameTestHelper ctx) {
        boolean oldTerrain = LeaderArmy.nul().terrain, oldFixture = TerrainFixture.enabled;
        Runnable restore = () -> { LeaderArmy.nul().terrain = oldTerrain; TerrainFixture.enabled = oldFixture; };
        int[] phase = {0}, began = {0}, splashBase = {0}, movedAt = {-1};
        boolean[] placed = {false};
        double[] start = {0}, best = {Double.MAX_VALUE};
        String[] name = {null}, last = {""};
        LeaderPanelGameTests.run(ctx, "gt_w4_invis", (leader, tick) -> {
            try {
                var world = ctx.getLevel();
                var server = world.getServer();
                var source = ctx.absoluteVec(new Vec3(5.5, 1, 40.5));
                var far = ctx.absoluteVec(new Vec3(73.5, 1, 40.5));
                ctx.assertTrue(tick < SETUP_LIMIT + FOLLOW_WINDOW, "bounded window");
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    SoldierGameTests.arena(ctx, 42);
                    LeaderArmy.nul().terrain = true;
                    TerrainFixture.enabled = true;
                    var near = ctx.absoluteVec(new Vec3(10.5, 1, 40.5));
                    leader.teleportTo(world, near.x, near.y, near.z, Set.of(), 90, 0, false);
                    ctx.assertTrue(GtFixtures.spawn(world, source, -90, GtFixtures.UNDERSCORE, leader.getUUID(), false, -1), "spawn");
                    name[0] = GtFixtures.UNDERSCORE.nick();
                    phase[0] = 1;
                    return false;
                }
                var unit = NullArmy.units().get(name[0]);
                var actor = server.getPlayerList().getPlayerByName(name[0]);
                if (unit == null || actor == null || actor.tickCount < 3) return false;
                var inv = actor.getInventory();
                if (phase[0] == 1) {
                    inv.clearContent();
                    actor.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                    actor.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                    inv.setItem(0, new ItemStack(Items.MACE));
                    inv.setItem(1, new ItemStack(Items.NETHERITE_PICKAXE));
                    inv.setItem(2, new ItemStack(Items.ELYTRA));
                    inv.setItem(8, new ItemStack(Items.COOKED_BEEF, 64));
                    var reserve = new ItemStack(Items.LIME_SHULKER_BOX);
                    reserve.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(GtGear.elytraRockets(64))));
                    inv.setItem(10, reserve);
                    inv.setItem(11, PotionContents.createItemStack(Items.SPLASH_POTION, Potions.LONG_INVISIBILITY));
                    inv.setItem(12, PotionContents.createItemStack(Items.SPLASH_POTION, Potions.LONG_INVISIBILITY));
                    actor.removeEffect(MobEffects.INVISIBILITY);
                    unit.habits.profile().override("invisibility.renew", 1);
                    unit.habits.profile().override("idle.style", "stand");
                    var hold = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "order", "area",
                            java.math.BigDecimal.valueOf(source.x).toPlainString(), java.math.BigDecimal.valueOf(source.y).toPlainString(), java.math.BigDecimal.valueOf(source.z).toPlainString()).at("all"));
                    ctx.assertTrue(hold.ok(), "calm HOLD");
                    began[0] = tick;
                    splashBase[0] = actor.getStats().getValue(Stats.ITEM_USED.get(Items.SPLASH_POTION));
                    phase[0] = 2;
                    return false;
                }
                var probe = BrainProbe.of(unit);
                var skill = probe.legacy("shadow.restock", io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.class);
                if (skill != null && skill.site() != null) {
                    var at = skill.site();
                    placed[0] |= world.getBlockState(BlockPos.containing(at.x(), at.y(), at.z())).getBlock() instanceof ShulkerBoxBlock;
                }
                int splashes = actor.getStats().getValue(Stats.ITEM_USED.get(Items.SPLASH_POTION)) - splashBase[0];
                var effect = actor.getEffect(MobEffects.INVISIBILITY);
                double d = Math.hypot(actor.getX() - leader.getX(), actor.getZ() - leader.getZ());
                String line = "phase=" + phase[0] + " need=" + probe.need() + " primary=" + probe.primarySkill() + " restock=" + (skill == null ? "-" : skill.phase() + "/" + skill.checkpoint().site())
                        + " placed=" + placed[0] + " splashes=" + splashes + " invis=" + (effect == null ? 0 : effect.getDuration())
                        + " invBlk=" + probe(probe, "shadow.invisibility.blockedBy()") + " order=" + (unit.order() == null ? "-" : unit.order().mode()) + " main=" + actor.getMainHandItem().getItem()
                        + " ground=" + actor.onGround();
                if ((tick - began[0]) % 20 == 0 || !line.equals(last[0]))
                    SoldierGameTests.log("W4-INVIS t%d pos=%s d=%.1f %s", tick - began[0], ctx.relativeVec(actor.position()), d, line);
                last[0] = line;
                if (phase[0] == 2) {
                    ctx.assertTrue(tick - began[0] < SETUP_LIMIT, "box placed and invisibility renewed within " + SETUP_LIMIT + ": " + line);
                    if (!placed[0] || splashes < 1) return false;
                    leader.teleportTo(world, far.x, far.y, far.z, Set.of(), 90, 0, false);
                    var follow = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "order", "follow").at("all"));
                    ctx.assertTrue(follow.ok(), "FOLLOW");
                    movedAt[0] = tick;
                    start[0] = Math.hypot(actor.getX() - far.x, actor.getZ() - far.z);
                    best[0] = start[0];
                    SoldierGameTests.log("W4-INVIS leader moved %.1f away at t%d", start[0], tick - began[0]);
                    phase[0] = 3;
                    return false;
                }
                best[0] = Math.min(best[0], d);
                if (start[0] - best[0] >= FOLLOW_GAIN) {
                    SoldierGameTests.log("W4-INVIS done %d ticks after the leader moved, gain %.1f", tick - movedAt[0], start[0] - best[0]);
                    restore.run();
                    return true;
                }
                ctx.assertTrue(tick - movedAt[0] < FOLLOW_WINDOW, "follows " + FOLLOW_GAIN + " blocks within " + FOLLOW_WINDOW + " ticks: best " + best[0] + " from " + start[0] + " | " + line);
                return false;
            } catch (RuntimeException | Error failure) {
                restore.run();
                throw failure;
            }
        });
    }

    private static String probe(BrainProbe b, String path) {
        try {
            return String.valueOf(b.legacy(path, Object.class));
        } catch (RuntimeException e) {
            return "?";
        }
    }
}
