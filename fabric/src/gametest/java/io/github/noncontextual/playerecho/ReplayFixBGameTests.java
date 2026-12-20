package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * O11 replay-fix-b item 6 reproduction (r1 t6406-8358: oFwk1MOeSZIP ate 62 golden apples at full HP).
 * Worn mending armour (armorLow keeps the heal need), no XP bottles (mending repair cannot run), golden apples, no enemy.
 * Start at 12 HP so the first bite is legitimate; a bite that starts at full HP is the loop.
 */
public class ReplayFixBGameTests {
    static final int WATCH = 600;

    @GameTest(environment = "fakesoldiers-gametest:ac_mend_repair", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void rfb_heal_stops_at_full_hp(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 112106);
        SoldierGameTests.arena(ctx, 6);
        SoldierGameTests.spawnHeld(ctx, new Vec3(20.5, 1, 30.5), -90, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] start = {-1};
        int[] full = {0}, bites = {0};
        boolean[] using = {false};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                ServerPlayer p = SoldierGameTests.unit(ctx);
                if (p == null) return;
                bot[0] = p;
                start[0] = ctx.getTick();
                MendRepairGameTests.gear(ctx, p, 0.10f);
                for (int i = 0; i < 36; i++) {
                    ItemStack st = p.getInventory().getItem(i);
                    if (st.is(Items.EXPERIENCE_BOTTLE) || st.is(Items.GOLDEN_APPLE) || st.is(Items.ENCHANTED_GOLDEN_APPLE)) p.getInventory().setItem(i, ItemStack.EMPTY);
                }
                p.getInventory().setItem(2, new ItemStack(Items.GOLDEN_APPLE, 32));
                p.setHealth(12);
                return;
            }
            ServerPlayer p = bot[0];
            long t = ctx.getTick() - start[0];
            boolean apple = p.isUsingItem() && p.getUseItem().is(Items.GOLDEN_APPLE);
            if (apple && !using[0]) {
                bites[0]++;
                if (p.getHealth() >= p.getMaxHealth()) full[0]++;
                SoldierGameTests.log("RFB6 t=%d bite #%d hp=%.1f abs=%.1f chest=%.2f fullHpBites=%d", t, bites[0], p.getHealth(), p.getAbsorptionAmount(),
                        MendRepairGameTests.fraction(p.getItemBySlot(EquipmentSlot.CHEST)), full[0]);
            }
            using[0] = apple;
            ctx.assertTrue(full[0] < 2, "RFB6: " + full[0] + " golden apples started at full HP (bites " + bites[0] + ", t=" + t + ", abs=" + p.getAbsorptionAmount() + ")");
            if (t >= WATCH) {
                SoldierGameTests.log("RFB6 done: bites=%d fullHpBites=%d", bites[0], full[0]);
                SoldierGameTests.finish(ctx);
            }
        });
    }
}
