package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.NullIds;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.CritFixCompat;
import io.github.noncontextual.playerecho.world.CarpetFall;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.Locale;

/**
 * Carpet Crit Fix 抵消层（AC-ENV-2..4）。默认运行时不加载该 mod（对照组）；./gradlew runGameTest -PcritFixJar=... 时加载，
 * -PcritFixCompat=false 再关掉抵消层做负对照（只照报）。直接给假人写输入，不经大脑；「地图 bot」是 Carpet 假人（spawnMapBot）。
 */
public class CritFixGameTests {
    static boolean jar() {
        return CritFixCompat.present();
    }

    private static boolean negativeControl() {
        return jar() && !CritFixCompat.active();
    }

    /** AC-ENV-2 ②：不受 BotInput 控制的 Carpet 假人从 4 格高处落下，落地前的 fallDistance（Crit Fix 在 = 它的加法，原版 Carpet = 0） */
    @GameTest(environment = "fakesoldiers-gametest:ac_env_2", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_env_2_map_bot_fall(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        CarpetFall.set(ctx.getLevel().getServer(), false);
        floor(ctx);
        String name = "gt_cf_map";
        spawnMapBot(ctx, name, new Vec3(8.5, 5, 12.5), -90);
        long[] start = {-1};
        double[] peak = {0};
        boolean[] airborne = {false};
        ctx.failIfEver(() -> {
            ServerPlayer p = ctx.getLevel().getServer().getPlayerList().getPlayerByName(name);
            if (p == null) return;
            if (start[0] < 0) start[0] = ctx.getTick();
            ctx.assertTrue(BotInput.active(p) == null, "map bot must not be controlled");
            if (!p.onGround()) airborne[0] = true;
            peak[0] = Math.max(peak[0], p.fallDistance);
            if (airborne[0] && p.onGround() || ctx.getTick() - start[0] > 120) {
                SoldierGameTests.log("AC-ENV-2 map bot: jar=%s compat=%s peak fallDistance before landing %.3f", jar(), CritFixCompat.active(), peak[0]);
                ctx.assertTrue(airborne[0], "map bot never left the ground");
                if (jar()) ctx.assertTrue(peak[0] > 0, "AC-ENV-2: Crit Fix no longer acts on map bots (peak " + peak[0] + ")");
                kill(ctx, name);
                ctx.succeed();
            }
        });
    }

    /** AC-ENV-3：受控兵的暴击按原版（疾跑不暴击、不疾跑下落暴击）；不受控的假人照报 */
    @GameTest(environment = "fakesoldiers-gametest:ac_env_3", structure = "fakesoldiers-gametest:arena", maxTicks = 260)
    public void ac_env_3_crit_vanilla(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        CarpetFall.set(ctx.getLevel().getServer(), false);
        floor(ctx);
        String a = "gt_cf_crit_a", b = "gt_cf_crit_b";
        spawn(ctx, a, new Vec3(6.5, 1, 6.5), -90);
        spawnMapBot(ctx, b, new Vec3(6.5, 1, 18.5), -90);
        long[] start = {-1};
        Villager[] v = new Villager[3];
        double[] dmg = new double[3];
        ctx.failIfEver(() -> {
            var pm = ctx.getLevel().getServer().getPlayerList();
            ServerPlayer pa = pm.getPlayerByName(a), pb = pm.getPlayerByName(b);
            if (pa == null || pb == null) return;
            if (start[0] < 0) {
                start[0] = ctx.getTick();
                pa.getInventory().clearContent();
                pb.getInventory().clearContent();
                v[0] = villager(ctx, new Vec3(7.8, 1, 6.5));
                v[1] = villager(ctx, new Vec3(7.8, 1, 9.5));
                v[2] = villager(ctx, new Vec3(7.8, 1, 18.5));
            }
            BotInput.of(pa).release(pa);
            long t = ctx.getTick() - start[0];
            // 80 tick：过了 Carpet 假人的加载期、空手冷却早已蓄满
            if (t == 80) dmg[0] = hit(pa, v[0], true);
            if (t == 100) dmg[1] = hit(pa, v[1], false);
            if (t == 120) dmg[2] = hit(pb, v[2], true);
            if (t == 122) {
                SoldierGameTests.log("AC-ENV-3 jar=%s compat=%s controlled sprinting %.2f, controlled not sprinting %.2f, map bot sprinting %.2f",
                        jar(), CritFixCompat.active(), dmg[0], dmg[1], dmg[2]);
                if (!negativeControl()) {
                    ctx.assertTrue(Math.abs(dmg[0] - 1.0) < 1e-3, "AC-ENV-3: controlled soldier crit while sprinting, damage " + dmg[0]);
                    ctx.assertTrue(Math.abs(dmg[1] - 1.5) < 1e-3, "AC-ENV-3: controlled soldier lost the vanilla falling crit, damage " + dmg[1]);
                }
                ctx.assertTrue(Math.abs(dmg[2] - (jar() ? 1.5 : 1.0)) < 1e-3, "AC-ENV-3: map bot damage " + dmg[2] + " (jar " + jar() + ")");
                for (Villager e : v) e.discard();
                kill(ctx, a);
                kill(ctx, b);
                ctx.succeed();
            }
        });
    }

    private static double hit(ServerPlayer p, Villager v, boolean sprinting) {
        float before = v.getHealth();
        p.setOnGround(false);
        p.fallDistance = 1.0;
        p.setSprinting(sprinting);
        p.attack(v);
        p.setSprinting(false);
        p.fallDistance = 0;
        return before - v.getHealth();
    }

    /** AC-ENV-4：平地起跳，第 10 / 11 个离地 tick 左键锤：不出 mace_smash、不自弹，fallDistance 峰值 ≤ 1.2523 */
    @GameTest(environment = "fakesoldiers-gametest:ac_env_4", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void ac_env_4_flat_jump_mace(GameTestHelper ctx) {
        floor(ctx);
        String name = "gt_cf_jump";
        spawn(ctx, name, new Vec3(8.5, 1, 12.5), -90);
        long[] start = {-1}, jumpAt = {-1}, clickAt = {-1};
        int[] round = {0}, air = {0};
        double[] peak = {0}, clickFall = {0}, vyAfter = {-9};
        boolean[] smash = {false, false};
        Husk[] husk = {null};
        ctx.failIfEver(() -> {
            ServerPlayer p = ctx.getLevel().getServer().getPlayerList().getPlayerByName(name);
            if (p == null) return;
            BotInput in = BotInput.of(p);
            if (start[0] < 0) {
                start[0] = ctx.getTick();
                p.getInventory().clearContent();
                ItemStack mace = new ItemStack(Items.MACE);
                mace.enchant(ctx.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.WIND_BURST), 1);
                p.getInventory().setItem(0, mace);
                BotInput.selectSlot(p, 0);
                husk[0] = ctx.spawn(EntityType.HUSK, new Vec3(9.5, 1, 12.5));
                husk[0].setNoAi(true);
                husk[0].getAttribute(Attributes.MAX_HEALTH).setBaseValue(200);
                husk[0].getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                husk[0].setHealth(200);
            }
            in.release(p);
            // 视角对着尸壳身体中心（场景布置，等同真人拿鼠标对准）
            Vec3 eye = p.getEyePosition(), c = husk[0].getBoundingBox().getCenter();
            double dx = c.x - eye.x, dy = c.y - eye.y, dz = c.z - eye.z;
            float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz)), pitch = (float) Math.toDegrees(-Math.atan2(dy, Math.hypot(dx, dz)));
            p.setYRot(yaw);
            p.setYHeadRot(yaw);
            p.setXRot(pitch);
            long t = ctx.getTick() - start[0];
            if (jumpAt[0] >= 0) {
                if (in.fallTick == ctx.getLevel().getGameTime()) peak[0] = Math.max(peak[0], Math.max(in.fallAfter, in.fallBefore));
                peak[0] = Math.max(peak[0], p.fallDistance);
                if (!p.onGround()) air[0]++;
                int want = round[0] == 0 ? 10 : 11;
                if (air[0] == want && clickAt[0] < 0) {
                    clickFall[0] = p.fallDistance;
                    BotInput.attack(p);
                    clickAt[0] = t;
                }
                if (clickAt[0] >= 0 && t > clickAt[0] && t <= clickAt[0] + 3) vyAfter[0] = Math.max(vyAfter[0], p.getDeltaMovement().y);
                var src = husk[0].getLastDamageSource();
                if (src != null && src.getEntity() == p && src.typeHolder().getRegisteredName().equals("minecraft:mace_smash")) smash[round[0]] = true;
                if (p.onGround() && air[0] > 0 && clickAt[0] >= 0 && t > clickAt[0] + 3) {
                    SoldierGameTests.log("AC-ENV-4 jar=%s compat=%s round %d (click at airborne tick %d): fallDistance at click %.3f, peak %.4f, smash %s, max vy after click %.3f, husk hp %.1f",
                            jar(), CritFixCompat.active(), round[0], want, clickFall[0], peak[0], smash[round[0]], vyAfter[0], husk[0].getHealth());
                    if (!negativeControl()) {
                        ctx.assertTrue(peak[0] <= 1.2523, "AC-ENV-4: flat jump fallDistance peak " + peak[0]);
                        ctx.assertTrue(!smash[round[0]], "AC-ENV-4: flat jump produced a mace smash");
                        ctx.assertTrue(vyAfter[0] <= 0.5, "AC-ENV-4: wind burst self-launch vy " + vyAfter[0]);
                    }
                    ctx.assertTrue(husk[0].getHealth() < 200, "AC-ENV-4: the mace never hit (test geometry)");
                    if (++round[0] >= 2) {
                        husk[0].discard();
                        kill(ctx, name);
                        ctx.succeed();
                        return;
                    }
                    jumpAt[0] = clickAt[0] = -1;
                    air[0] = 0;
                    peak[0] = 0;
                    vyAfter[0] = -9;
                    husk[0].setHealth(200);
                }
                if (p.onGround() && air[0] > 0 && clickAt[0] < 0) throw SoldierGameTests.error(ctx, "AC-ENV-4: landed before airborne tick %s (air %s)", want, air[0]);
                return;
            }
            // 第一回合在 90 tick 起跳（加载期 + 锤冷却 33 tick），第二回合离上一回合 ≥ 60 tick
            if (t >= 90 + round[0] * 60 && p.onGround()) {
                in.jump = true;
                jumpAt[0] = t;
                peak[0] = 0;
            }
        });
    }

    static void floor(GameTestHelper ctx) {
        for (int x = 0; x < 20; x++) for (int z = 0; z < 24; z++) {
            ctx.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            for (int y = 1; y < 8; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.AIR);
        }
    }

    static Villager villager(GameTestHelper ctx, Vec3 at) {
        Villager v = ctx.spawn(EntityType.VILLAGER, at);
        v.setNoAi(true);
        return v;
    }

    static void spawn(GameTestHelper ctx, String name, Vec3 rel, float yaw) {
        if (ctx.getLevel().getServer().getPlayerList().getPlayerByName(name) != null) kill(ctx, name);
        Vec3 at = ctx.absoluteVec(rel);
        GtBots.spawn(ctx.getLevel().getServer(), name, NullIds.fresh(name), at, yaw, 0, ctx.getLevel().dimension().identifier());
    }

    /** 不受控的地图 Carpet 假人（carpetFakeFall / Crit Fix 只管它）；调用方先 GtBots.requireCarpet */
    static void spawnMapBot(GameTestHelper ctx, String name, Vec3 rel, float yaw) {
        if (ctx.getLevel().getServer().getPlayerList().getPlayerByName(name) != null) kill(ctx, name);
        GtBots.spawnCarpet(ctx, name, NullIds.fresh(name), rel, yaw);
    }

    static void kill(GameTestHelper ctx, String name) {
        var p = ctx.getLevel().getServer().getPlayerList().getPlayerByName(name);
        if (p != null) BotInput.remove(p.getUUID());
        GtBots.kill(ctx.getLevel().getServer(), name);
    }

    static void command(GameTestHelper ctx, String command) {
        var server = ctx.getLevel().getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), command);
    }
}
