package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.Holder;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.phys.Vec3;
import java.util.Locale;
import java.util.UUID;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/**
 * pvp_skills_0806 §1 BuffSplash 验收：真兵、真背包事务、真投掷，效果看原版状态效果 / 血量，用量看原版 USED 统计。
 * 每回合先清掉 kit 里的全部喷溅药，只放本测试要的那几瓶到主背包（取药走 invTxn）。每个测试用自己的 test_environment
 */
public class BuffSplashGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_buff_shallow_bank", structure = "fakesoldiers-gametest:arena", maxTicks = 560)
    public void ac_buff_shallow_bank_spends_only_when_strength_can_land(GameTestHelper ctx) {
        reset(ctx, 80611);
        bestBot();
        arena(ctx, 18);
        var rel = new Vec3(8.5, 15.65, 11.5);
        var feet = ctx.absoluteVec(rel);
        for (int x = 7; x <= 9; x++) for (int z = 10; z <= 12; z++) for (int y = 1; y <= 15; y++)
            ctx.setBlock(x, y, z, net.minecraft.world.level.block.Blocks.WATER);
        ctx.setBlock(14, 14, 11, net.minecraft.world.level.block.Blocks.STONE);
        spawn(ctx, new Vec3(8.5, 1, 11.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] start = {-1};
        int[] base = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            p.snapTo(feet.x, feet.y, feet.z, p.getYRot(), p.getXRot());
            p.setDeltaMovement(Vec3.ZERO);
            p.setKnownMovement(Vec3.ZERO);
            p.setNoGravity(true);
            if (start[0] < 0) {
                potions(p, Potions.STRONG_STRENGTH);
                p.removeEffect(MobEffects.STRENGTH);
                dummy(ctx, new Vec3(14.5, 15, 11.5));
                base[0] = used(p);
                start[0] = ctx.getTick();
            }
            long t = ctx.getTick() - start[0];
            if (t <= 100) ctx.assertTrue(used(p) == base[0], "BuffSplash must save the bottle over the deep bed");
            if (t == 100) {
                ctx.assertTrue(p.isInWater(), "the real soldier is at the water surface");
                ctx.setBlock(8, 14, 11, net.minecraft.world.level.block.Blocks.STONE);
            }
            if (t > 100 && p.hasEffect(MobEffects.STRENGTH)) {
                ctx.assertTrue(used(p) == base[0] + 1, "BuffSplash delivers the saved bottle at the shallow bank");
                finish(ctx);
            } else if (t > 350) throw error(ctx, "saved strength bottle never landed (%s)", why(p));
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_splash_water_surface", structure = "fakesoldiers-gametest:arena", maxTicks = 270)
    public void ac_splash_water_surface_needs_a_reachable_impact(GameTestHelper ctx) {
        var feet = ctx.absoluteVec(new Vec3(10.5, 15.65, 10.5));
        var poolBottom = ctx.absoluteVec(new Vec3(10.5, 1.45, 10.5));
        int[] base = {0};
        Husk[] nearby = {null};
        LeaderPanelGameTests.run(ctx, "gt_water_potion", (p, tick) -> {
            if (tick == 0) {
                for (int x = 9; x <= 11; x++) for (int z = 9; z <= 11; z++) for (int y = 1; y <= 15; y++)
                    ctx.setBlock(x, y, z, net.minecraft.world.level.block.Blocks.WATER);
                p.setNoGravity(true);
                base[0] = used(p);
            }
            Vec3 at = tick <= 145 ? feet : poolBottom;
            p.snapTo(at.x, at.y, at.z, 0, 90);
            p.setDeltaMovement(Vec3.ZERO);
            p.setKnownMovement(Vec3.ZERO);
            p.setSwimming(false);
            BotInput.of(p).release(p);
            if (tick == 70 || tick == 90 || tick == 120 || tick == 165) {
                ctx.assertTrue(p.isInWater() && !p.isSwimming(), "standing at the surface still needs the water check");
                if (tick == 165) ctx.assertTrue(p.isUnderWater(), "head and feet must be underwater at the bottom of the deep pool");
                p.removeEffect(MobEffects.FIRE_RESISTANCE);
                p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, PotionContents.createItemStack(Items.SPLASH_POTION, Potions.FIRE_RESISTANCE));
                BotInput.proposeUse(p, "selfSplash");
            }
            if (tick == 85) {
                ctx.assertTrue(used(p) == base[0] && p.getMainHandItem().is(Items.SPLASH_POTION), "the distant bed cannot splash the swimmer");
                nearby[0] = ctx.spawn(net.minecraft.world.entity.EntityType.HUSK, new Vec3(10.5, 13.0, 10.5));
                nearby[0].setNoAi(true);
                nearby[0].setNoGravity(true);
            }
            if (tick == 115) {
                ctx.assertTrue(used(p) == base[0] + 1 && p.hasEffect(MobEffects.FIRE_RESISTANCE), "a close projectile-hittable entity breaks a real flask in range");
                nearby[0].discard();
                ctx.setBlock(10, 14, 10, net.minecraft.world.level.block.Blocks.STONE);
            }
            if (tick == 145) {
                ctx.assertTrue(used(p) == base[0] + 2 && p.hasEffect(MobEffects.FIRE_RESISTANCE), "the nearby shallow bed delivers a real splash");
                ctx.setBlock(10, 14, 10, net.minecraft.world.level.block.Blocks.WATER);
            }
            if (tick == 190) {
                ctx.assertTrue(used(p) == base[0] + 3 && p.hasEffect(MobEffects.FIRE_RESISTANCE), "a fully submerged throw at the deep pool bottom delivers a real splash");
                return true;
            }
            return false;
        });
    }

    /** 隔离末影箱补给，避免按出生 kit 补回喷溅药；样本放到主背包 20 起 */
    @SafeVarargs
    private static void potions(ServerPlayer p, Holder<Potion>... kinds) {
        GtFixtures.clearBuffSupplies(p);
        var inv = p.getInventory();
        for (int k = 0; k < kinds.length; k++) inv.setItem(20 + k, PotionContents.createItemStack(Items.SPLASH_POTION, kinds[k]));
    }

    private static int used(ServerPlayer p) {
        return p.getStats().getValue(Stats.ITEM_USED.get(Items.SPLASH_POTION));
    }

    private static String why(ServerPlayer p) {
        BotUnit u = NullArmy.unitOf(p);
        var b = u == null || BrainProbe.of(u).legacy("shadow",Soldier.class) == null ? null : BrainProbe.of(u).legacy("shadow.buff",io.github.noncontextual.playerecho.brain.skill.sustain.BuffSplash.class);
        return b == null ? "no skill" : "blocked=" + b.blockedBy() + " failures=" + b.failures() + " need=" + BrainProbe.of(u).need();
    }

    /** ① 喷溅力量 + 敌人在 6 格内 → 200 tick 内身上有力量 */
    @GameTest(environment = "fakesoldiers-gametest:ac_buff_strength", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void ac_buff_strength_when_engaged(GameTestHelper ctx) {
        reset(ctx, 80601);
        bestBot();
        arena(ctx, 6);
        spawn(ctx, new Vec3(8.5, 1, 11.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] start = {-1};
        int[] base = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            long now = ctx.getTick();
            if (start[0] < 0) {
                potions(p, Potions.STRONG_STRENGTH);
                p.removeEffect(MobEffects.STRENGTH);
                dummy(ctx, new Vec3(14.5, 1, 11.5));
                base[0] = used(p);
                start[0] = now;
                return;
            }
            long t = now - start[0];
            if (p.hasEffect(MobEffects.STRENGTH)) {
                ctx.assertTrue(used(p) > base[0], "strength came from a real splash");
                log("AC-BUFF-1 strength at t=%d", t);
                finish(ctx);
                return;
            }
            if (t > 200) throw error(ctx, "AC-BUFF-1: no strength after 200 ticks (%s)", why(p));
        });
    }

    /** ② 点燃兵、手边没有水桶（有的话倒水更省）→ 100 tick 内有抗火 */
    @GameTest(environment = "fakesoldiers-gametest:ac_buff_fire", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void ac_buff_fire_resistance_when_burning(GameTestHelper ctx) {
        reset(ctx, 80602);
        bestBot();
        arena(ctx, 6);
        spawn(ctx, new Vec3(10.5, 1, 11.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] start = {-1};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            long now = ctx.getTick();
            if (start[0] < 0) {
                potions(p, Potions.LONG_FIRE_RESISTANCE);
                var inv = p.getInventory();
                for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).is(Items.WATER_BUCKET)) inv.setItem(i, ItemStack.EMPTY);
                p.removeEffect(MobEffects.FIRE_RESISTANCE);
                p.setRemainingFireTicks(200);
                start[0] = now;
                return;
            }
            long t = now - start[0];
            if (p.hasEffect(MobEffects.FIRE_RESISTANCE)) {
                log("AC-BUFF-2 fire resistance at t=%d", t);
                finish(ctx);
                return;
            }
            if (t > 100) throw error(ctx, "AC-BUFF-2: no fire resistance after 100 ticks (onFire=%s %s)", p.isOnFire(), why(p));
        });
    }

    /**
     * ③ 血量 6、敌人在近处 → 100 tick 内血量上升且治疗药少一瓶。饥饿压到 17、饱和 0（原版自然回血要 ≥ 18），血量上升只能来自药或吃；
     * 金苹果照留（验血 ≤ 8 先丢治疗、不先吃），拿走珍珠免得珍珠拉开抢走这一段
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_buff_heal", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void ac_buff_heal_at_low_health(GameTestHelper ctx) {
        reset(ctx, 80603);
        bestBot();
        arena(ctx, 6);
        spawn(ctx, new Vec3(10.5, 1, 11.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] start = {-1};
        int[] heal = {0};
        java.util.function.Predicate<ItemStack> healing = s -> {
            var dose = SnapshotBuilder.dose(s);
            return dose != null && dose.healing() > 0;
        };
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            long now = ctx.getTick();
            if (start[0] < 0) {
                if (p.isUsingItem()) return;
                potions(p, Potions.STRONG_HEALING, Potions.STRONG_HEALING);
                var inv = p.getInventory();
                for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).is(Items.ENDER_PEARL)) inv.setItem(i, ItemStack.EMPTY);
                p.getFoodData().setFoodLevel(17);
                p.getFoodData().setSaturation(0);
                Husk h = dummy(ctx, new Vec3(13.5, 1, 11.5));
                h.setSilent(true);
                p.setHealth(6f);
                heal[0] = count(p, healing);
                start[0] = now;
                return;
            }
            long t = now - start[0];
            int left = count(p, healing);
            if (p.getHealth() > 6f && left < heal[0]) {
                ctx.assertTrue(left == heal[0] - 1, "exactly one healing potion used, left " + left + " of " + heal[0]);
                log("AC-BUFF-3 healed to %.1f at t=%d", p.getHealth(), t);
                finish(ctx);
                return;
            }
            if (t > 100) throw error(ctx, "AC-BUFF-3: hp %.1f, healing %d of %d after 100 ticks (eating=%s %s)", p.getHealth(), left, heal[0], p.isUsingItem(), why(p));
        });
    }

    /**
     * 喷不喝（作者 11-08「kit 药水都换成喷的，不要喝的」）：血量 6、敌人在近处，身上只有一瓶喷溅治疗 II 和一瓶饮用治疗 II（金苹果、珍珠拿走，饥饿 17）→
     * 100 tick 内扔出喷溅治疗那一刻低头 ≥ 60°（扔在自己脚下）、血量上升；饮用药一瓶不少、原版 USED（饮用药水）不变 = 没喝
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_buff_heal_feet", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void ac_buff_heal_splashes_at_the_feet_never_drinks(GameTestHelper ctx) {
        reset(ctx, 80611);
        bestBot();
        arena(ctx, 6);
        spawn(ctx, new Vec3(10.5, 1, 11.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] start = {-1};
        int[] base = {0, 0, 0};
        float[] pitch = {Float.NaN}, prev = {0};
        java.util.function.Predicate<ItemStack> drink = s -> s.is(Items.POTION);
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            long now = ctx.getTick();
            if (start[0] < 0) {
                if (p.isUsingItem()) return;
                potions(p, Potions.STRONG_HEALING);
                var inv = p.getInventory();
                for (int i = 0; i < inv.getContainerSize(); i++)
                    if (inv.getItem(i).is(Items.ENDER_PEARL) || inv.getItem(i).is(Items.GOLDEN_APPLE) || inv.getItem(i).is(Items.ENCHANTED_GOLDEN_APPLE) || drink.test(inv.getItem(i)))
                        inv.setItem(i, ItemStack.EMPTY);
                inv.setItem(21, PotionContents.createItemStack(Items.POTION, Potions.STRONG_HEALING));
                p.getFoodData().setFoodLevel(17);
                p.getFoodData().setSaturation(0);
                Husk h = dummy(ctx, new Vec3(13.5, 1, 11.5));
                h.setSilent(true);
                p.setHealth(6f);
                base[0] = used(p);
                base[1] = p.getStats().getValue(Stats.ITEM_USED.get(Items.POTION));
                base[2] = count(p, drink);
                start[0] = now;
                return;
            }
            long t = now - start[0];
            // 统计在扔的那一 tick 涨；这一 tick 观察时视角可能已被别的技能抬起，取上一 tick 与这一 tick 的大者
            if (Float.isNaN(pitch[0]) && used(p) > base[0]) pitch[0] = Math.max(prev[0], p.getXRot());
            prev[0] = p.getXRot();
            ctx.assertTrue(p.getStats().getValue(Stats.ITEM_USED.get(Items.POTION)) == base[1] && count(p, drink) == base[2],
                    "AC-SPLASH-DRINK-1: the drinkable healing potion was drunk (t=" + t + ")");
            if (!Float.isNaN(pitch[0]) && p.getHealth() > 6f) {
                ctx.assertTrue(used(p) == base[0] + 1, "exactly one splash thrown, used " + (used(p) - base[0]));
                ctx.assertTrue(pitch[0] >= 60f, "thrown at its own feet: pitch " + pitch[0]);
                log("AC-SPLASH-DRINK-1 splashed at pitch %.1f, healed to %.1f at t=%d, drinkable untouched", pitch[0], p.getHealth(), t);
                finish(ctx);
                return;
            }
            if (t > 100) throw error(ctx, "AC-SPLASH-DRINK-1: hp %.1f, splash used %d after 100 ticks (pitch %s, %s)", p.getHealth(), used(p) - base[0], pitch[0], why(p));
        });
    }

    /** ④ 无敌人、满血、在首领旁 → 300 tick 内不丢任何药（四种都在背包里） */
    @GameTest(environment = "fakesoldiers-gametest:ac_buff_no_waste", structure = "fakesoldiers-gametest:arena_open", maxTicks = 700)
    public void ac_buff_no_waste_when_calm(GameTestHelper ctx) {
        reset(ctx, 80604);
        bestBot();
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        String name = "gt_m_buff";
        Vec3 lead = new Vec3(32.5, 1, 40.5), post = new Vec3(35.5, 1, 40.5);
        Vec3 m0 = ctx.absoluteVec(lead);
        GtBots.spawn(server, name, m0, -90f, 0, ctx.getLevel().dimension().identifier());
        boolean[] spawned = {false};
        long[] start = {-1};
        int[] base = {0, 0};
        UUID[] soldier = {null};
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (spawned[0]) throw error(ctx, "AC-BUFF-4: leader left");
                return;
            }
            m.snapTo(m0.x, m0.y, m0.z, -90, 0);
            if (!spawned[0]) {
                spawn(ctx, post, 90f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            if (soldier[0] == null) {
                ServerPlayer q = unit(ctx);
                if (q == null || NullArmy.unitOf(q) == null) return;
                soldier[0] = q.getUUID();
            }
            ServerPlayer p = server.getPlayerList().getPlayer(soldier[0]);
            if (p == null) throw error(ctx, "AC-BUFF-4: soldier left");
            long now = ctx.getTick();
            if (start[0] < 0) {
                potions(p, Potions.STRONG_HEALING, Potions.LONG_FIRE_RESISTANCE, Potions.STRONG_STRENGTH, Potions.STRONG_SWIFTNESS);
                p.setHealth(p.getMaxHealth());
                p.clearFire();
                base[0] = used(p);
                base[1] = count(p, s -> s.is(Items.SPLASH_POTION));
                start[0] = now;
                return;
            }
            long t = now - start[0];
            if (used(p) != base[0] || count(p, s -> s.is(Items.SPLASH_POTION)) != base[1]) {
                GtBots.kill(server, name);
                throw error(ctx, "AC-BUFF-4: wasted a potion at t=%d (used %d -> %d, potions %d -> %d, dist to leader %.1f)", t, base[0], used(p),
                        base[1], count(p, s -> s.is(Items.SPLASH_POTION)), p.distanceTo(m));
            }
            if (t >= 300) {
                log("AC-BUFF-4 no potion used in 300 ticks (dist to leader %.1f)", p.distanceTo(m));
                GtBots.kill(server, name);
                finish(ctx);
            }
        });
    }
}
