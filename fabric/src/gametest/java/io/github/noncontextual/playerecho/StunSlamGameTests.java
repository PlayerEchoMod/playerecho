package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.dev.PvpBench;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.ChatFormatting;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 0.9.4 F8 空中斧破盾接锤（design/shield_axe_093.md F8，AC-STUN-SLAM-1） */
public class StunSlamGameTests {
    private static void log(String fmt, Object... args) {
        SoldierGameTests.log(fmt, args);
    }

    static final String ENEMY = "gt_ss_enemy";

    /** 举盾靶：Carpet 假人，下界合金 + 保护 IV、击退抗性 1、血 1024，副手盾、每 tick 朝着兵；raise = 按住右键举盾 */
    static ServerPlayer[] target(GameTestHelper ctx, Vec3 rel, ServerPlayer[] bot, boolean[] raise) {
        var server = ctx.getLevel().getServer();
        Vec3 at = ctx.absoluteVec(rel);
        Runnable spawn = () -> GtBots.spawn(server, ENEMY, at, 90f, 0, ctx.getLevel().dimension().identifier());
        spawn.run();
        ServerPlayer[] e = {null};
        var reg = ctx.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT);
        ctx.failIfEver(() -> {
            var now = server.getPlayerList().getPlayerByName(ENEMY);
            if (now == null) {
                if (ctx.getTick() % 20 == 5) spawn.run();
                e[0] = null;
                return;
            }
            if (now != e[0]) {
                now.addTag("sr.enemy");
                now.getInventory().clearContent();
                now.removeAllEffects();
                now.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                now.setHealth(1024);
                now.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                var prot = reg.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.PROTECTION);
                for (var a : new Object[][]{{EquipmentSlot.HEAD, Items.NETHERITE_HELMET}, {EquipmentSlot.CHEST, Items.NETHERITE_CHESTPLATE},
                        {EquipmentSlot.LEGS, Items.NETHERITE_LEGGINGS}, {EquipmentSlot.FEET, Items.NETHERITE_BOOTS}}) {
                    ItemStack s = new ItemStack((net.minecraft.world.item.Item) a[1]);
                    s.enchant(prot, 4);
                    now.setItemSlot((EquipmentSlot) a[0], s);
                }
                now.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
                SoldierGameTests.command(server, "player " + ENEMY + " stop");
                BotInput.remove(now.getUUID());
                e[0] = now;
            }
            for (EquipmentSlot es : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND})
                now.getItemBySlot(es).setDamageValue(0);
            now.snapTo(at, now.getYRot(), 0);
            now.setDeltaMovement(Vec3.ZERO);
            ServerPlayer p = bot[0];
            if (p != null) {
                float yaw = (float) Math.toDegrees(Math.atan2(-(p.getX() - now.getX()), p.getZ() - now.getZ()));
                now.setYRot(yaw);
                now.setYHeadRot(yaw);
                now.setYBodyRot(yaw);
            }
            BotInput.of(now).release(now);
            if (raise[0]) BotInput.holdUse(now);
            else if (now.isUsingItem()) now.releaseUsingItem();
        });
        return e;
    }

    /** 一次下落的记录 */
    record Trial(int group, boolean broke, int gap, double damage, int airAxe) {}

    /**
     * AC-STUN-SLAM-1：档 3 风弹跳砸的指挥官（maceFixPrep，强制 windJumpSmash:height、不连砸、没有长矛射程切斧），靶在 3 格外一直正对它举盾。
     * 组 0 完全体（tier.perfect、stunSlam.use 1）n = 10；组 1 不会（stunSlam.use 0，锤砸在举着的盾上）n = 10；组 2 完全体对不举盾的靶 n = 6（空中从不出斧）；
     * 组 3 档 3（不钉完全体，下一 tick 0.85）n = 10。每回合一次风弹跳下落
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_stun_slam_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 16000)
    public void ac_stun_slam_1(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        SoldierGameTests.reset(ctx, 9411);
        SoldierGameTests.arena(ctx, 30);
        int[] sizes = {10, 10, 6, 10};
        int total = 0;
        for (int n : sizes) total += n;
        ServerPlayer[] bot = {null};
        boolean[] raise = {true};
        ServerPlayer[] tgt = target(ctx, new Vec3(23.5, 1, 40.5), bot, raise);
        List<Trial> trials = new ArrayList<>();
        int[] round = {0};
        SoldierGameTests.maceTrials(ctx, new Vec3(20.5, 1, 40.5), total, 260, new SoldierGameTests.MaceTrial() {
            long axeAt = -1, smashAt = -1;
            boolean broke, air;
            double dmg;
            float last = 1024;
            int airAxe;

            int group() {
                int r = round[0], g = 0;
                while (g < sizes.length - 1 && r >= sizes[g]) r -= sizes[g++];
                return g;
            }

            public void configure(ServerPlayer p, MacePack host) {
                bot[0] = p;
                SoldierGameTests.maceFixPrep(host, "windJumpSmash:height");
                var h = host.habits.profile();
                int g = group();
                h.override("stunSlam.use", g == 1 ? 0 : 1);
                h.set("tier.perfect", g == 3 ? 0 : 1);
                h.override("windJump.shieldLow", 1);
                // 鞘翅 / 推进烟花拿掉：只走风弹跳（同 ac_p2_stunslam）
                for (int i = 0; i < 36; i++) {
                    ItemStack s = p.getInventory().getItem(i);
                    if (s.is(Items.ELYTRA) || s.is(Items.FIREWORK_ROCKET)) p.getInventory().setItem(i, ItemStack.EMPTY);
                }
                raise[0] = g != 2;
                ServerPlayer e = tgt[0];
                if (e != null) {
                    e.getCooldowns().addCooldown(new ItemStack(Items.SHIELD), 0);
                    e.setHealth(1024);
                    last = 1024;
                }
            }

            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                ServerPlayer e = tgt[0];
                if (e == null) return null;
                var report = BotInput.of(p).report;
                long now = ctx.getTick();
                double h = p.getY() - ctx.absoluteVec(Vec3.ZERO).y - 1;
                if (h > 1.5) air = true;
                boolean axe = p.getMainHandItem().is(ItemTags.AXES);
                if (!p.onGround() && report.attack == Snapshot.Outcome.EXECUTED && axe) {
                    airAxe++;
                    if (report.hitEntity && axeAt < 0) {
                        axeAt = now;
                        broke = e.getCooldowns().isOnCooldown(e.getOffhandItem());
                    }
                }
                float hp = e.getHealth();
                if (hp < last) {
                    dmg += last - hp;
                    if (smashAt < 0 && SoldierGameTests.smashedBy(e, p)) smashAt = now;
                }
                e.setHealth(1024);
                last = e.getHealth();
                if (air && p.onGround()) {
                    int gap = axeAt >= 0 && smashAt >= axeAt ? (int) (smashAt - axeAt) : -1;
                    trials.add(new Trial(group(), broke, gap, dmg, airAxe));
                    log("AC-STUN-SLAM-1 group=%d trial=%d broke=%s gap=%d damage=%.2f airAxeClicks=%d", group(), round[0] + 1, broke, gap, dmg, airAxe);
                    return true;
                }
                return null;
            }

            public void reset() {
                if (trials.size() <= round[0]) {
                    trials.add(new Trial(group(), broke, axeAt >= 0 && smashAt >= axeAt ? (int) (smashAt - axeAt) : -1, dmg, airAxe));
                    log("AC-STUN-SLAM-1 group=%d trial=%d timeout broke=%s damage=%.2f", group(), round[0] + 1, broke, dmg);
                }
                round[0]++;
                axeAt = smashAt = -1;
                broke = air = false;
                dmg = 0;
                airAxe = 0;
            }
        }, ok -> {
            StringBuilder sb = new StringBuilder();
            double[] mean = new double[sizes.length];
            int[] chains = new int[sizes.length], axes = new int[sizes.length];
            for (int g = 0; g < sizes.length; g++) {
                int n = 0, broke = 0;
                java.util.TreeMap<Integer, Integer> gaps = new java.util.TreeMap<>();
                for (Trial t : trials) {
                    if (t.group() != g) continue;
                    n++;
                    mean[g] += t.damage();
                    axes[g] += t.airAxe();
                    if (t.broke()) broke++;
                    if (t.broke() && t.gap() > 0) {
                        chains[g]++;
                        gaps.merge(t.gap(), 1, Integer::sum);
                    }
                }
                mean[g] /= Math.max(1, n);
                sb.append(String.format(Locale.ROOT, " | group %d n=%d shield broken by the axe %d, break->smash chains %d, gap distribution %s, mean damage per descent %.2f, airborne axe clicks %d",
                        g, n, broke, chains[g], gaps, mean[g], axes[g]));
            }
            log("AC-STUN-SLAM-1 summary%s", sb);
            ctx.assertTrue(axes[2] == 0, "axe selected mid-fall against a target that does not block: " + axes[2]);
            ctx.assertTrue(chains[0] >= 1, "perfect stun slam never chained axe -> smash");
            ctx.assertTrue(mean[0] > 2 * Math.max(0.5, mean[1]), String.format(Locale.ROOT, "stun slam damage %.2f not well above smashing the shield %.2f", mean[0], mean[1]));
            raise[0] = false;
            SoldierGameTests.finish(ctx);
        });
    }

    static final String TEAM_A = "gt_ss_a", TEAM_B = "gt_ss_b";

    /**
     * F8 与 F7 对上（只报不判，不调参）：A = 完全体破盾锤的指挥官（强制 windJumpSmash:height），B = 会主手举盾的档 3 指挥官（拿掉风弹 / 珍珠 / 鞘翅 / 烟花，只在地面），
     * 各进一个敌对队伍、互相锁定，打 1200 tick：每次 A 的下落记 B 有没有举起主手盾、A 的斧有没有把盾打掉、锤落没落到、B 掉多少血
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_stun_slam_vs_shield", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_stun_slam_vs_shield(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 9412);
        SoldierGameTests.arena(ctx, 30);
        var server = ctx.getLevel().getServer();
        PvpBench.team(server, TEAM_A, ChatFormatting.RED);
        PvpBench.team(server, TEAM_B, ChatFormatting.BLUE);
        GtFixtures.enemyTeam(TEAM_A, true);
        GtFixtures.enemyTeam(TEAM_B, true);
        SoldierGameTests.forgetCachedIds(server);
        String[] names = new String[2];
        ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(20.5, 1, 40.5)), -90f, TroopFixture.COMMANDER, null, true), "spawn A refused");
        names[0] = BotSpawning.lastSpawned;
        ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(24.5, 1, 40.5)), 90f, TroopFixture.COMMANDER, null, true), "spawn B refused");
        names[1] = BotSpawning.lastSpawned;
        ServerPlayer[] bots = new ServerPlayer[2];
        long[] st = {0, -1};
        // 每次 A 的下落：B 举盾（主手）、盾被斧打掉、锤落到、B 掉血
        int[] descents = {0}, raised = {0}, broken = {0}, smashed = {0}, blockedSmash = {0};
        double[] lost = {0};
        boolean[] air = {false}, segRaised = {false}, segBroken = {false}, segSmash = {false};
        float[] lastHp = {0};
        ctx.failIfEver(() -> {
            long now = ctx.getTick();
            if (st[0] == 2) return;
            for (int i = 0; i < 2; i++)
                if (bots[i] == null) {
                    ServerPlayer p = server.getPlayerList().getPlayerByName(names[i]);
                    if (p != null && NullArmy.unitOf(p) != null && MacePack.LIVE.get(p.getUUID()) != null) bots[i] = p;
                }
            if (bots[0] == null || bots[1] == null) return;
            ServerPlayer a = bots[0], b = bots[1];
            if (st[0] == 0) {
                var board = server.getScoreboard();
                board.addPlayerToTeam(a.getScoreboardName(), board.getPlayerTeam(TEAM_A));
                board.addPlayerToTeam(b.getScoreboardName(), board.getPlayerTeam(TEAM_B));
                MacePack ha = MacePack.LIVE.get(a.getUUID());
                SoldierGameTests.maceFixPrep(ha, "windJumpSmash:height");
                ha.habits.profile().override("stunSlam.use", 1);
                ha.habits.profile().set("tier.perfect", 1);
                for (ServerPlayer q : bots)
                    for (int i = 0; i < 36; i++) {
                        ItemStack s = q.getInventory().getItem(i);
                        if (s.is(Items.ELYTRA) || s.is(Items.FIREWORK_ROCKET)) q.getInventory().setItem(i, ItemStack.EMPTY);
                    }
                MaceShieldGameTests.groundOnly(b);
                MaceShieldGameTests.giveShield(b);
                BotUnit ub = NullArmy.unitOf(b);
                ub.habits.profile().override("tier.maceDefence", 3);
                ub.habits.profile().override("maceShield.use", 1);
                for (ServerPlayer q : bots) PvpBench.release(q);
                NullArmy.unitOf(a).command.hunt(b.getUUID());
                ub.command.hunt(a.getUUID());
                st[0] = 1;
                st[1] = now;
                lastHp[0] = b.getHealth() + b.getAbsorptionAmount();
                return;
            }
            // 两边都不许死（只看交换）：每 tick 回满
            float hp = b.getHealth() + b.getAbsorptionAmount();
            boolean dropped = hp < lastHp[0];
            if (dropped && air[0]) lost[0] += lastHp[0] - hp;
            b.setHealth(b.getMaxHealth());
            a.setHealth(a.getMaxHealth());
            lastHp[0] = b.getHealth() + b.getAbsorptionAmount();
            double h = a.getY() - ctx.absoluteVec(Vec3.ZERO).y - 1;
            if (!air[0] && h > 2.5) {
                air[0] = true;
                segRaised[0] = segBroken[0] = segSmash[0] = false;
            }
            if (air[0]) {
                if (MaceShieldGameTests.raisingMain(b)) segRaised[0] = true;
                if (b.getCooldowns().isOnCooldown(new ItemStack(Items.SHIELD))) segBroken[0] = true;
                if (dropped && SoldierGameTests.smashedBy(b, a)) segSmash[0] = true;
                if (a.onGround()) {
                    air[0] = false;
                    descents[0]++;
                    if (segRaised[0]) raised[0]++;
                    if (segBroken[0]) broken[0]++;
                    if (segSmash[0]) smashed[0]++;
                    if (segRaised[0] && !segBroken[0] && !segSmash[0]) blockedSmash[0]++;
                    log("AC-STUN-SLAM vs F7 descent %d: B raised main-hand shield=%s, axe disabled it=%s, smash landed=%s", descents[0], segRaised[0], segBroken[0], segSmash[0]);
                }
            }
            if (now - st[1] < 1200) return;
            st[0] = 2;
            log("AC-STUN-SLAM vs F7 summary: descents %d, B raised %d, shield disabled by the axe %d, smashes landed %d, raised and not smashed %d, B health lost during descents %.1f",
                    descents[0], raised[0], broken[0], smashed[0], blockedSmash[0], lost[0]);
            for (String n : names) PvpBench.dismiss(server, n);
            GtFixtures.enemyTeam(TEAM_A, false);
            GtFixtures.enemyTeam(TEAM_B, false);
            ctx.assertTrue(descents[0] >= 1, "attacker never came down on the defender");
            SoldierGameTests.finish(ctx);
        });
    }
}
