package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.CritFixCompat;
import io.github.noncontextual.playerecho.world.LawFightPatches;

import io.github.noncontextual.playerecho.world.CarpetFall;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.CommandBlockEntity;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import java.util.function.Consumer;

/**
 * 全体 Carpet 假人原版摔落设置（AC-ENV-5..11，`carpetFakeFall`）与 LawFight 下落窗口键名修补（AC-LAW-1）。
 * 不受控假人只用 Carpet 自己的 `/player` 命令动，不经本 mod。默认运行时只有 Carpet；-PcritFixJar=... 时同一组测试在 Crit Fix 在场下再跑一遍。
 * 设置是全局的：每个测试自己的 environment（单独一批、不与别的测试同时跑），开头设好、结束（含失败）关掉。
 */
public class CarpetFallGameTests {
    /** 一次走下台子的读数：空中各 tick 与客户端预言值的最大差、峰值、落地前一 tick 的 fallDistance、落地总距离、落地后血量与 fallDistance、抵消层撤销次数 */
    record Walk(double maxDiff, double peakFd, double peakOracle, double beforeLanding, double landingTotal, float hpAfter, double fdAfter, long undone) {}

    /**
     * 不受控假人从 height 格高的石台向东走下，落在 landing 上；落地后 5 tick 回调。
     * 客户端预言值：从上一个 dy &gt; 0 或落地的 tick 起，累加所有 dy &lt; 0 的 (float)|dy|（onPlayerMove → handleFall 的口径）；
     * 落地总距离 = 预言值加上落地那 tick 的一段（这一段在同一次 handleFall 里加完就结算、清零，tick 末读不到）。
     */
    static void walkOff(GameTestHelper ctx, String name, int height, Block landing, boolean setting, Consumer<Walk> done) {
        if (!GtBots.requireCarpet(ctx)) return;
        MinecraftServer server = ctx.getLevel().getServer();
        CarpetFall.set(server, setting);
        long undone0 = CritFixCompat.undone;
        CritFixGameTests.floor(ctx);
        for (int x = 2; x <= 6; x++) for (int z = 10; z <= 14; z++) for (int y = 1; y <= height; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
        for (int x = 7; x <= 12; x++) for (int z = 10; z <= 14; z++) ctx.setBlock(new BlockPos(x, 0, z), landing);
        CritFixGameTests.spawnMapBot(ctx, name, new Vec3(4.5, height + 1, 12.5), -90);
        long[] start = {-1}, landedAt = {-1};
        double[] prevY = {Double.NaN}, oracle = {0}, maxDiff = {0}, peakFd = {0}, peakOracle = {0}, before = {0}, total = {0};
        boolean[] air = {false};
        ctx.failIfEver(() -> {
            ServerPlayer p = server.getPlayerList().getPlayerByName(name);
            if (p == null) return;
            if (start[0] < 0) start[0] = ctx.getTick();
            ctx.assertTrue(BotInput.active(p) == null, "uncontrolled fake must not be controlled");
            long t = ctx.getTick() - start[0];
            // 40 tick：过了 Carpet 假人的加载期
            if (t == 40) CritFixGameTests.command(ctx, "player " + name + " move forward");
            if (t < 40) {
                prevY[0] = p.getY();
                return;
            }
            double dy = p.getY() - prevY[0];
            prevY[0] = p.getY();
            if (landedAt[0] < 0) {
                if (dy > 0) oracle[0] = 0;
                else if (dy < 0) oracle[0] += (float) -dy;
                if (!p.onGround()) {
                    air[0] = true;
                    before[0] = p.fallDistance;
                    maxDiff[0] = Math.max(maxDiff[0], Math.abs(p.fallDistance - oracle[0]));
                    peakFd[0] = Math.max(peakFd[0], p.fallDistance);
                    peakOracle[0] = Math.max(peakOracle[0], oracle[0]);
                } else if (air[0]) {
                    landedAt[0] = t;
                    total[0] = oracle[0];
                    CritFixGameTests.command(ctx, "player " + name + " stop");
                }
            }
            if (landedAt[0] >= 0 && t == landedAt[0] + 5) {
                Walk w = new Walk(maxDiff[0], peakFd[0], peakOracle[0], before[0], total[0], p.getHealth(), p.fallDistance, CritFixCompat.undone - undone0);
                SoldierGameTests.log("carpetFall walk-off %s: height %d onto %s, jar=%s compat=%s setting=%s: max |fd - oracle| %.4f, peak fd %.4f, peak oracle %.4f, fd before landing %.4f, landing total %.4f, hp after %.1f, fd after %.4f, compat undone %d",
                        name, height, landing.getDescriptionId(), CritFixGameTests.jar(), CritFixCompat.active(), CarpetFall.fakeFall(),
                        w.maxDiff(), w.peakFd(), w.peakOracle(), w.beforeLanding(), w.landingTotal(), w.hpAfter(), w.fdAfter(), w.undone());
                CritFixGameTests.kill(ctx, name);
                try {
                    done.accept(w);
                } finally {
                    CarpetFall.set(server, false);
                }
                ctx.succeed();
                return;
            }
            if (t > 300) {
                CarpetFall.set(server, false);
                throw SoldierGameTests.error(ctx, "carpetFall walk-off %s: never landed (air %s)", name, air[0]);
            }
        });
    }

    private static boolean negativeControl() {
        return CritFixGameTests.jar() && !CritFixCompat.active();
    }

    /** 带 jar 且抵消层开时，设置开的场景里抵消层必须作用于不受控假人（AC-ENV-9） */
    private static void undoneIfJar(GameTestHelper ctx, Walk w, String ac) {
        if (CritFixGameTests.jar() && CritFixCompat.active()) ctx.assertTrue(w.undone() > 0, ac + ": Crit Fix compat never undid anything on the uncontrolled fake");
    }

    /** AC-ENV-5：设置开，2 格坎走下：空中逐 tick 等于预言值、落地总距离 2.000、不掉血 */
    @GameTest(environment = "fakesoldiers-gametest:ac_env_5", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void ac_env_5_two_block(GameTestHelper ctx) {
        walkOff(ctx, "gt_cfall_two", 2, Blocks.STONE, true, w -> {
            if (negativeControl()) return;
            ctx.assertTrue(w.maxDiff() <= 1e-3, "AC-ENV-5: |fallDistance - oracle| up to " + w.maxDiff());
            ctx.assertTrue(w.landingTotal() >= 1.999 && w.landingTotal() <= 2.001, "AC-ENV-5: landing total " + w.landingTotal());
            ctx.assertTrue(w.hpAfter() == 20f, "AC-ENV-5: hp " + w.hpAfter());
            undoneIfJar(ctx, w, "AC-ENV-9 (AC-ENV-5)");
        });
    }

    /** AC-ENV-6：设置开，4 格台走下：落地总距离 4.000、血量 19、落地后 fallDistance 0 */
    @GameTest(environment = "fakesoldiers-gametest:ac_env_6", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void ac_env_6_four_block(GameTestHelper ctx) {
        walkOff(ctx, "gt_cfall_four", 4, Blocks.STONE, true, w -> {
            if (negativeControl()) return;
            ctx.assertTrue(w.maxDiff() <= 1e-3, "AC-ENV-6: |fallDistance - oracle| up to " + w.maxDiff());
            ctx.assertTrue(w.landingTotal() >= 3.999 && w.landingTotal() <= 4.001, "AC-ENV-6: landing total " + w.landingTotal());
            ctx.assertTrue(w.hpAfter() == 19f, "AC-ENV-6: hp after a 4-block fall " + w.hpAfter());
            ctx.assertTrue(w.fdAfter() == 0, "AC-ENV-6: fallDistance after landing " + w.fdAfter());
            undoneIfJar(ctx, w, "AC-ENV-9 (AC-ENV-6)");
        });
    }

    /** AC-ENV-6 附：落点换成干草块，倍率 0.2 → 不掉血 */
    @GameTest(environment = "fakesoldiers-gametest:ac_env_6_hay", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void ac_env_6_hay(GameTestHelper ctx) {
        walkOff(ctx, "gt_cfall_hay", 4, Blocks.HAY_BLOCK, true, w -> {
            if (negativeControl()) return;
            ctx.assertTrue(w.landingTotal() >= 3.999 && w.landingTotal() <= 4.001, "AC-ENV-6 hay: landing total " + w.landingTotal());
            ctx.assertTrue(w.hpAfter() == 20f, "AC-ENV-6 hay: hp " + w.hpAfter());
        });
    }

    /** AC-ENV-8：设置关，4 格台走下：默认运行时 fallDistance 全程 0、不掉血；带 jar 时 &gt; 0、不掉血；抵消层不碰不受控假人 */
    @GameTest(environment = "fakesoldiers-gametest:ac_env_8", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void ac_env_8_setting_off(GameTestHelper ctx) {
        walkOff(ctx, "gt_cfall_off4", 4, Blocks.STONE, false, w -> {
            if (CritFixGameTests.jar()) ctx.assertTrue(w.peakFd() > 0, "AC-ENV-8: Crit Fix no longer adds to the uncontrolled fake (peak " + w.peakFd() + ")");
            else ctx.assertTrue(w.peakFd() == 0, "AC-ENV-8: setting off but the uncontrolled fake accumulated " + w.peakFd());
            ctx.assertTrue(w.hpAfter() == 20f, "AC-ENV-8: setting off, hp " + w.hpAfter());
            ctx.assertTrue(w.undone() == 0, "AC-ENV-8: compat undid " + w.undone() + " on an uncontrolled fake with the setting off");
        });
    }

    /** AC-ENV-7：设置开，不受控假人平地起跳，离地第 10 / 11 tick 用 Carpet 的 attack 锤：不出 mace_smash、不自弹、峰值 ≤ 1.2523 */
    @GameTest(environment = "fakesoldiers-gametest:ac_env_7", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void ac_env_7_flat_jump_mace(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        MinecraftServer server = ctx.getLevel().getServer();
        CarpetFall.set(server, true);
        CritFixGameTests.floor(ctx);
        String name = "gt_cfall_jump";
        CritFixGameTests.spawnMapBot(ctx, name, new Vec3(8.5, 1, 12.5), -90);
        long[] start = {-1}, clickAt = {-1}, jumpAt = {-1};
        int[] round = {0}, air = {0};
        double[] peak = {0}, vyAfter = {-9};
        boolean[] smash = {false, false};
        Husk[] husk = {null};
        ctx.failIfEver(() -> {
            ServerPlayer p = server.getPlayerList().getPlayerByName(name);
            if (p == null) return;
            try {
                ctx.assertTrue(BotInput.active(p) == null, "uncontrolled fake must not be controlled");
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
                // 视角对着尸壳身体中心（场景布置）
                Vec3 eye = p.getEyePosition(), c = husk[0].getBoundingBox().getCenter();
                double dx = c.x - eye.x, dy = c.y - eye.y, dz = c.z - eye.z;
                float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz)), pitch = (float) Math.toDegrees(-Math.atan2(dy, Math.hypot(dx, dz)));
                p.setYRot(yaw);
                p.setYHeadRot(yaw);
                p.setXRot(pitch);
                long t = ctx.getTick() - start[0];
                if (jumpAt[0] >= 0) {
                    peak[0] = Math.max(peak[0], p.fallDistance);
                    if (!p.onGround()) air[0]++;
                    int want = round[0] == 0 ? 10 : 11;
                    if (air[0] == want && clickAt[0] < 0) {
                        CritFixGameTests.command(ctx, "player " + name + " attack once");
                        clickAt[0] = t;
                    }
                    if (clickAt[0] >= 0 && t > clickAt[0] && t <= clickAt[0] + 3) vyAfter[0] = Math.max(vyAfter[0], p.getDeltaMovement().y);
                    var src = husk[0].getLastDamageSource();
                    if (src != null && src.getEntity() == p && src.typeHolder().getRegisteredName().equals("minecraft:mace_smash")) smash[round[0]] = true;
                    if (p.onGround() && air[0] > 0 && clickAt[0] >= 0 && t > clickAt[0] + 3) {
                        SoldierGameTests.log("AC-ENV-7 jar=%s compat=%s setting=%s round %d (attack command at airborne tick %d): peak %.4f, smash %s, max vy after click %.3f, husk hp %.1f",
                                CritFixGameTests.jar(), CritFixCompat.active(), CarpetFall.fakeFall(), round[0], want, peak[0], smash[round[0]], vyAfter[0], husk[0].getHealth());
                        if (!negativeControl()) {
                            ctx.assertTrue(peak[0] > 0, "AC-ENV-7: the setting is on but the jump accumulated nothing");
                            ctx.assertTrue(peak[0] <= 1.2523, "AC-ENV-7: flat jump fallDistance peak " + peak[0]);
                            ctx.assertTrue(!smash[round[0]], "AC-ENV-7: flat jump produced a mace smash");
                            ctx.assertTrue(vyAfter[0] <= 0.5, "AC-ENV-7: wind burst self-launch vy " + vyAfter[0]);
                        }
                        ctx.assertTrue(husk[0].getHealth() < 200, "AC-ENV-7: the mace never hit (test geometry)");
                        if (++round[0] >= 2) {
                            husk[0].discard();
                            CritFixGameTests.kill(ctx, name);
                            CarpetFall.set(server, false);
                            ctx.succeed();
                            return;
                        }
                        jumpAt[0] = clickAt[0] = -1;
                        air[0] = 0;
                        peak[0] = 0;
                        vyAfter[0] = -9;
                        husk[0].setHealth(200);
                    }
                    if (p.onGround() && air[0] > 0 && clickAt[0] < 0) throw SoldierGameTests.error(ctx, "AC-ENV-7: landed before airborne tick %s (air %s)", want, air[0]);
                    return;
                }
                // 第一回合在 90 tick 起跳（加载期 + 锤冷却），第二回合离上一回合 ≥ 60 tick
                if (t >= 90 + round[0] * 60 && p.onGround()) {
                    CritFixGameTests.command(ctx, "player " + name + " jump");
                    jumpAt[0] = t;
                    peak[0] = 0;
                }
            } catch (RuntimeException | AssertionError e) {
                CarpetFall.set(server, false);
                throw e;
            }
        });
    }

    /** AC-ENV-10：设置开，不受控假人的暴击规则是原版（蓄满疾跑 1.0、蓄满不疾跑 1.5、未蓄满不暴击） */
    @GameTest(environment = "fakesoldiers-gametest:ac_env_10", structure = "fakesoldiers-gametest:arena", maxTicks = 260)
    public void ac_env_10_crit(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        MinecraftServer server = ctx.getLevel().getServer();
        CarpetFall.set(server, true);
        CritFixGameTests.floor(ctx);
        String name = "gt_cfall_crit";
        CritFixGameTests.spawnMapBot(ctx, name, new Vec3(6.5, 1, 6.5), -90);
        long[] start = {-1};
        Villager[] v = new Villager[3];
        double[] dmg = new double[3];
        ctx.failIfEver(() -> {
            ServerPlayer p = server.getPlayerList().getPlayerByName(name);
            if (p == null) return;
            if (start[0] < 0) {
                start[0] = ctx.getTick();
                p.getInventory().clearContent();
                for (int i = 0; i < 3; i++) v[i] = CritFixGameTests.villager(ctx, new Vec3(7.8, 1, 6.5 + 3 * i));
            }
            long t = ctx.getTick() - start[0];
            // 80 tick：过了加载期、空手冷却早已蓄满
            if (t == 80) dmg[0] = hit(p, v[0], true, false);
            if (t == 100) dmg[1] = hit(p, v[1], false, false);
            if (t == 120) dmg[2] = hit(p, v[2], false, true);
            if (t == 122) {
                SoldierGameTests.log("AC-ENV-10 jar=%s compat=%s setting=%s uncontrolled: charged sprinting %.3f, charged not sprinting %.3f, uncharged not sprinting %.3f",
                        CritFixGameTests.jar(), CritFixCompat.active(), CarpetFall.fakeFall(), dmg[0], dmg[1], dmg[2]);
                CarpetFall.set(server, false);
                for (Villager e : v) e.discard();
                CritFixGameTests.kill(ctx, name);
                if (!negativeControl()) {
                    ctx.assertTrue(Math.abs(dmg[0] - 1.0) < 1e-3, "AC-ENV-10: crit while sprinting, damage " + dmg[0]);
                    ctx.assertTrue(Math.abs(dmg[1] - 1.5) < 1e-3, "AC-ENV-10: lost the vanilla falling crit, damage " + dmg[1]);
                    // 未蓄满：原版约 0.208（冷却 0.1 → 0.2 + 0.1² × 0.8），被放宽成暴击时 × 1.5 ≈ 0.312
                    ctx.assertTrue(dmg[2] > 0 && dmg[2] < 0.26, "AC-ENV-10: uncharged hit damage " + dmg[2]);
                }
                ctx.succeed();
            }
        });
    }

    private static double hit(ServerPlayer p, Villager v, boolean sprinting, boolean uncharged) {
        float before = v.getHealth();
        if (uncharged) p.resetOnlyAttackStrengthTicker();
        p.setOnGround(false);
        p.fallDistance = 1.0;
        p.setSprinting(sprinting);
        p.attack(v);
        p.setSprinting(false);
        p.fallDistance = 0;
        return before - v.getHealth();
    }

    /** AC-ENV-11：命令开关、写进 playerecho.json、关时空中的不受控假人 fallDistance 归 0；AC-ENV-9：关 → 开有 Crit Fix 时 WARN 恰好一次 */
    @GameTest(environment = "fakesoldiers-gametest:ac_env_11", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void ac_env_11_command(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        MinecraftServer server = ctx.getLevel().getServer();
        CarpetFall.set(server, false);
        CritFixGameTests.floor(ctx);
        int warned0 = CarpetFall.warned;
        int expectWarn = CritFixGameTests.jar() ? 1 : 0;
        CritFixGameTests.command(ctx, "playerecho config carpetfall on");
        ctx.assertTrue(CarpetFall.fakeFall(), "AC-ENV-11: /playerecho set carpetfall on did not turn the setting on");
        ctx.assertTrue(savedValue(server) == Boolean.TRUE, "AC-ENV-11: playerecho.json carpetFakeFall after on = " + savedValue(server));
        ctx.assertTrue(CarpetFall.warned - warned0 == expectWarn, "AC-ENV-9: WARN lines on off -> on " + (CarpetFall.warned - warned0) + " (jar " + CritFixGameTests.jar() + ")");
        CritFixGameTests.command(ctx, "playerecho config carpetfall on");
        ctx.assertTrue(CarpetFall.warned - warned0 == expectWarn, "AC-ENV-9: on -> on wrote another WARN");
        String d = CarpetFall.describe();
        ctx.assertTrue(d.contains("开") && d.contains("Crit Fix " + (CritFixGameTests.jar() ? "已加载" : "未加载")), "AC-ENV-11: status text " + d);
        String name = "gt_cfall_cmd";
        CritFixGameTests.spawnMapBot(ctx, name, new Vec3(8.5, 12, 12.5), -90);
        long[] start = {-1};
        ctx.failIfEver(() -> {
            ServerPlayer p = server.getPlayerList().getPlayerByName(name);
            if (p == null) return;
            if (start[0] < 0) start[0] = ctx.getTick();
            if (!p.onGround() && p.fallDistance > 0.5) {
                double fd = p.fallDistance;
                CritFixGameTests.command(ctx, "playerecho config carpetfall off");
                SoldierGameTests.log("AC-ENV-11 jar=%s: off in the air at fallDistance %.3f -> %.3f, saved %s, WARN lines %d",
                        CritFixGameTests.jar(), fd, p.fallDistance, savedValue(server), CarpetFall.warned - warned0);
                CritFixGameTests.kill(ctx, name);
                ctx.assertTrue(!CarpetFall.fakeFall(), "AC-ENV-11: off did not turn the setting off");
                ctx.assertTrue(p.fallDistance == 0, "AC-ENV-11: off left fallDistance " + p.fallDistance + " on an airborne uncontrolled fake");
                ctx.assertTrue(savedValue(server) == Boolean.FALSE, "AC-ENV-11: playerecho.json carpetFakeFall after off = " + savedValue(server));
                ctx.succeed();
                return;
            }
            if (ctx.getTick() - start[0] > 120) {
                CarpetFall.set(server, false);
                throw SoldierGameTests.error(ctx, "AC-ENV-11: the uncontrolled fake never got fallDistance > 0.5 in the air (fd %s)", p.fallDistance);
            }
        });
    }

    private static Boolean savedValue(MinecraftServer server) {
        try {
            var f = server.getWorldPath(LevelResource.ROOT).resolve(WorldState.FILE);
            var o = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(f)).getAsJsonObject();
            return o.has("carpetFakeFall") ? o.get("carpetFakeFall").getAsBoolean() : null;
        } catch (java.io.IOException | RuntimeException e) {
            return null;
        }
    }

    /** AC-LAW-1：下落窗口命令改读 fall_distance；改后的命令在 1.21.11 记得到分，原文记不到 */
    @GameTest(environment = "fakesoldiers-gametest:ac_law_1", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_law_1_fall_key(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        CritFixGameTests.floor(ctx);
        BlockPos rel = new BlockPos(3, 1, 3);
        ctx.setBlock(rel, Blocks.COMMAND_BLOCK);
        CommandBlockEntity cb = ctx.getBlockEntity(rel, CommandBlockEntity.class);
        String from = "/execute as FlameFrags store result score @s Falling run data get entity @s FallDistance";
        cb.getCommandBlock().setCommand(from);
        BlockPos lawPos = new BlockPos(-169, -46, -2395);
        ctx.assertTrue(LawFightPatches.patch(cb, lawPos), "AC-LAW-1: the original FlameFrags fall-window command was not rewritten");
        String to = cb.getCommandBlock().getCommand();
        ctx.assertTrue(to.equals(from.replace("FallDistance", "fall_distance")), "AC-LAW-1: rewritten to " + to);
        ctx.assertTrue(!LawFightPatches.patch(cb, lawPos), "AC-LAW-1: an already rewritten command was patched again");
        CritFixGameTests.spawn(ctx, "FlameFrags", new Vec3(8.5, 1, 12.5), -90);
        CritFixGameTests.command(ctx, "scoreboard objectives add Falling dummy");
        long[] start = {-1};
        ctx.failIfEver(() -> {
            ServerPlayer p = server.getPlayerList().getPlayerByName("FlameFrags");
            if (p == null) return;
            if (start[0] < 0) start[0] = ctx.getTick();
            if (ctx.getTick() - start[0] < 20) return;
            var obj = server.getScoreboard().getObjective("Falling");
            CritFixGameTests.command(ctx, "scoreboard players set FlameFrags Falling -1");
            p.fallDistance = 3.7;
            CritFixGameTests.command(ctx, from.substring(1));
            var sOld = server.getScoreboard().getPlayerScoreInfo(p, obj);
            int old = sOld == null ? Integer.MIN_VALUE : sOld.value();
            p.fallDistance = 3.7;
            CritFixGameTests.command(ctx, to.substring(1));
            var sNew = server.getScoreboard().getPlayerScoreInfo(p, obj);
            int now = sNew == null ? Integer.MIN_VALUE : sNew.value();
            p.fallDistance = 0;
            SoldierGameTests.log("AC-LAW-1: fallDistance 3.7 -> score with the original command %d (unchanged = -1), with the rewritten command %d", old, now);
            CritFixGameTests.kill(ctx, "FlameFrags");
            ctx.assertTrue(now == 3, "AC-LAW-1: rewritten command stored " + now);
            ctx.succeed();
        });
    }
}
