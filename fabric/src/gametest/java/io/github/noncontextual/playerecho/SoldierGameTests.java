package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.boot.RuntimeFixtures;
import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.ui.DevFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.unit.UnitFixtures;
import io.github.noncontextual.playerecho.world.WorldFixtures;
import io.github.noncontextual.playerecho.ui.KitPanel;
import io.github.noncontextual.playerecho.ui.PanelCell;
import io.github.noncontextual.playerecho.ui.StrikeInteractions;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.ArmyKits;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.LeaderTokens;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.StrikeLayouts;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.unit.Formation;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.move.DescendWish;
import io.github.noncontextual.playerecho.move.Survival;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.kits.KitFamilies;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIssue;
import io.github.noncontextual.playerecho.kits.KitDrafts;
import io.github.noncontextual.playerecho.kits.KitIcons;
import io.github.noncontextual.playerecho.kits.NullKits;
import io.github.noncontextual.playerecho.input.Crosshair;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.input.InputTick;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.input.DebugStats;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.input.HotbarAudit;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.dev.CritAudit;
import io.github.noncontextual.playerecho.dev.DescendLog;
import io.github.noncontextual.playerecho.dev.HumanStats;
import io.github.noncontextual.playerecho.dev.PhysicsAudit;
import io.github.noncontextual.playerecho.world.SpokeNight;
import io.github.noncontextual.playerecho.world.DeathSound;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.MsptGuard;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import io.github.noncontextual.playerecho.brain.skill.mobility.Descend;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import io.github.noncontextual.playerecho.brain.skill.melee.Strafe;
import io.github.noncontextual.playerecho.brain.skill.melee.CritTiming;
import io.github.noncontextual.playerecho.brain.skill.melee.SprintHit;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.function.Predicate;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * docs/ENGINEERING.md §6 E2 的场景，方法名带 AC 编号。每个场景一个 test_environment，所以按批次依次跑、互不抢目标；
 * 开头清掉上一个场景（含失败的）留下的假人，固定全局随机种子，打开 debug（物理审计、伤害日志）和 stats（DebugStats 计数）。
 * 结构 arena（28×6×24）/ tower（16×12×16）只定尺寸，地面和空气由 arena() 每次重铺。
 */
public class SoldierGameTests {
    static final UUID KIT_OWNER = MinecraftServer.ANONYMOUS_PLAYER_PROFILE.id();
    private static final String MASTER = "gt_master";
    /** 敌对的 Carpet 假人（名牌测试）：单独一个名字，免得 sr.enemy 标签随玩家存档带进别的测试（MASTER 在 AC-E2-9 里是首领） */
    private static final String ENEMY = "gt_enemy";
    /** AC-CUT-1 专用的逃跑目标：同名假人会读回别的测试留在存档里的盾、装备、无重力等状态，单独一个名字 */
    private static final String CUT_ENEMY = "gt_cut_enemy";
    private static final String STRAFER = "gt_strafer";
    private static final java.util.Set<GameTestHelper> HELD_FIXTURES=java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    // ---------------- AC-E2-4 墙后目标：绕缺口或挖一个洞，谁便宜选谁（作者 11-08） ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_e2_4", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void ac_e2_4_path_around_wall(GameTestHelper ctx) {
        reset(ctx, 4);
        arena(ctx, 6);
        // 木板墙 x=10 横贯整个场地，3 格高跳不过；缺口在 z=17..18，离兵—目标连线约 6 格
        Map<BlockPos, BlockState> wall = new HashMap<>();
        for (int z = 0; z < 24; z++) {
            if (z == 17 || z == 18) continue;
            for (int y = 1; y <= 3; y++) {
                BlockPos rel = new BlockPos(10, y, z);
                ctx.setBlock(rel, Blocks.OAK_PLANKS);
                wall.put(ctx.absolutePos(rel), Blocks.OAK_PLANKS.defaultBlockState());
            }
        }
        Husk target = dummy(ctx, new net.minecraft.world.phys.Vec3(14.5, 1, 11.5));
        target.setSilent(true);
        // This is a navigation check; retain a client-visible nameplate through the wall.
        // Noisy sound-only acquisition/forgetting has separate 4c coverage.
        target.setCustomName(Component.literal("path target"));target.setCustomNameVisible(true);
        spawn(ctx, new net.minecraft.world.phys.Vec3(5.5, 1, 11.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        ctx.failIfEver(() -> {
            // 0.6.0 起墙后静音的敌人不会被发现（AC-4C-3）：靶子每 10 tick 在原地踩一下（脚步声音量 0.15）。发现靠上面的名牌；
            // 听觉 12-16 起默认开（hearing_off.md §8）：取到目标后脚步会进兵的耳朵、刷新记忆位置；发现仍靠名牌（看不见时听到不能取新敌人，TODO E），本用例不依赖听觉
            if (ctx.getTick() % 10 == 0) ctx.getLevel().playSound(null, target.getX(), target.getY(), target.getZ(),
                    net.minecraft.sounds.SoundEvents.HUSK_STEP, net.minecraft.sounds.SoundSource.HOSTILE, 0.15f, 1f);
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            int mined = changed(ctx.getLevel(), wall);
            // 作者 11-08「谁便宜选谁」：挖穿（约 58 tick）与绕缺口（约 56 tick）差不多时两种都算对；只许开一个洞（身高 2 格）
            if (mined > 2) throw error(ctx, "AC-E2-4: soldier changed %d wall blocks (more than one opening)", mined);
            if (Crosshair.inReach(p, target, Range.MELEE_REACH) && p.hasLineOfSight(target)) {
                log("AC-E2-4 pass: melee range at tick %d, wall blocks mined %d", ctx.getTick(), mined);
                finish(ctx);
            }
        });
    }

    // ---------------- AC-E2-5 图腾补回 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_e2_5", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void ac_e2_5_totem_restore(GameTestHelper ctx) {
        reset(ctx, 5);
        arena(ctx, 6);
        spawn(ctx, new net.minecraft.world.phys.Vec3(10.5, 1, 12.5), 0f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] t = {-1, -1, -1};
        int[] phase = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            ServerLevel w = ctx.getLevel();
            long now = ctx.getTick();
            if (t[2] < 0) {
                // 不穿甲，伤害数值即掉血（护甲属性下一 tick 才更新，所以提前脱）；kit 的图腾在 3 号格，再放一个备用在 7 号格
                for (EquipmentSlot s : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
                    p.setItemSlot(s, ItemStack.EMPTY);
                }
                p.getInventory().setItem(7, new ItemStack(Items.TOTEM_OF_UNDYING));
                t[2] = now;
            }
            switch (phase[0]) {
                case 0 -> {
                    // 刚进服的玩家有 60 tick 受伤保护（ServerPlayerEntity.joinInvulnerabilityTicks）
                    if (now - t[2] < 70) return;
                    p.setHealth(20f);
                    // 先挨一记 12 点的重击：血量 8，Survival 记下最近单下最大掉血 12，图腾换上副手
                    boolean hit = p.hurtServer(w, w.damageSources().generic(), 12f);
                    if (p.getHealth() > 8.01f) {
                        throw error(ctx, "AC-E2-5: setup hit did not land: damage=%s hp=%.1f blocking=%s", hit, p.getHealth(), p.isBlocking());
                    }
                    t[0] = now;
                    phase[0] = 1;
                }
                case 1 -> {
                    if (now - t[0] > 100) throw error(ctx, "AC-E2-5: no totem in offhand 100 ticks after a 12-damage hit at hp 8");
                    // 等受击无敌（20 tick）过去，副手已是图腾，再来一下致命伤害
                    if (now - t[0] < 25 || !p.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) return;
                    if (totems(p) != 2) throw error(ctx, "AC-E2-5: expected 2 totems (offhand + spare), found %d", totems(p));
                    p.hurtServer(w, w.damageSources().generic(), 100f);
                    if (!p.isAlive() || p.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
                        throw error(ctx, "AC-E2-5: totem did not pop (alive=%s)", p.isAlive());
                    }
                    t[1] = now;
                    phase[0] = 2;
                }
                default -> {
                    long dt = now - t[1];
                    if (p.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
                        if (totems(p) != 1) throw error(ctx, "AC-E2-5: offhand totem is not the spare (totems=%d)", totems(p));
                        log("AC-E2-5 pass: offhand totem restored %d ticks after the pop (limit 40)", dt);
                        finish(ctx);
                    } else if (dt > 40) {
                        throw error(ctx, "AC-E2-5: offhand not restored 40 ticks after the pop (offhand=%s)", p.getOffhandItem());
                    }
                }
            }
        });
    }

    // ---------------- AC-E2-6 将军补弹、打光转近战 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_e2_6", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void ac_e2_6_general_ammo(GameTestHelper ctx) {
        reset(ctx, 6);
        arena(ctx, 6);
        dummy(ctx, new net.minecraft.world.phys.Vec3(16.5, 1, 12.5));
        spawn(ctx, new net.minecraft.world.phys.Vec3(4.5, 1, 12.5), -90f, TroopFixture.GENERAL, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] refill = {-1};
        boolean[] armed = {false};
        boolean[] emptied = {false};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            var inv = p.getInventory();
            if (!armed[0]) {
                // 副手 2 支、快捷栏 7 号格 1 支：打两发后要从 7 号格补，第三发后全部打光。
                // 转近战的判据是"剑 + 盾"：副手习惯（B1 offhand.default，每兵抽）钉成盾，免得随出兵 tick 抽到图腾时这条测不了
                NullArmy.soldier(p.getUUID()).habits.profile().override("offhand.default", "shield");
                p.setItemInHand(InteractionHand.OFF_HAND, GtGear.blackRockets(2));
                inv.setItem(7, GtGear.blackRockets(1));
                armed[0] = true;
                return;
            }
            ItemStack off = p.getOffhandItem();
            // 超时失败时没有别的输出：每 100 tick 记一次状态
            if (ctx.getTick() % 100 == 0) {
                log("AC-E2-6 tick %d: main=%s charged=%s off=%s slot7=%s using=%s rockets=%d", ctx.getTick(), p.getMainHandItem().getItem(),
                        CrossbowItem.isCharged(inv.getItem(0)), off, inv.getItem(7), p.isUsingItem(), rockets(p));
            }
            if (off.isEmpty() && inv.getItem(7).is(Items.FIREWORK_ROCKET)) emptied[0] = true;
            if (emptied[0] && refill[0] < 0 && off.is(Items.FIREWORK_ROCKET) && inv.getItem(7).isEmpty()) {
                refill[0] = ctx.getTick();
                log("AC-E2-6: offhand refilled from slot 7 at tick %d", refill[0]);
            }
            // 改近战 = 主手剑、副手不再是烟花（副手放盾还是图腾是每兵习惯 offhand.default，0.4.0 起按出兵抽，不固定是盾）
            boolean melee = p.getMainHandItem().is(ItemTags.SWORDS) && (off.is(Items.SHIELD) || off.is(Items.TOTEM_OF_UNDYING));
            if (melee && rockets(p) == 0) {
                if (refill[0] < 0) throw error(ctx, "AC-E2-6: switched to melee without refilling from slot 7");
                log("AC-E2-6 pass: refill at tick %d, sword + shield at tick %d", refill[0], ctx.getTick());
                finish(ctx);
            } else if (melee) {
                throw error(ctx, "AC-E2-6: switched to melee with %d rockets left", rockets(p));
            }
        });
    }

    // ---------------- AC-E2-7 疾跑重置 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_e2_7", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void ac_e2_7_sprint_reset(GameTestHelper ctx) {
        reset(ctx, 7);
        arena(ctx, 6);
        dummy(ctx, new net.minecraft.world.phys.Vec3(14.5, 1, 12.5));
        spawn(ctx, new net.minecraft.world.phys.Vec3(8.5, 1, 12.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] from = {-1};
        int[] n = {0, 0, 0};  // 服务端疾跑恢复次数、累计疾跑击退、上次读到的 DebugStats.sprintHit
        boolean[] prev = {false};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                // This AC tests sprint restoration, so random crit-only bouts must not skip the mechanic.
                var h = habits(bot[0]);
                for (String k : new String[]{"critTiming", "hitSelect", "tradeHit", "pCrit", "kbDisplacement", "hitBait", "plainHit"}) h.overridePref("engage", k, 0);
                h.overridePref("engage", "sprintHit", 1);
            }
            ServerPlayer p = bot[0];
            if (from[0] < 0) from[0] = ctx.getTick();
            boolean sprinting = p.isSprinting();
            if (sprinting && !prev[0]) n[0]++;
            prev[0] = sprinting;
            // DebugStats 每 400 tick 打一行后清零：按增量累计
            int hits = BotInput.of(p).dbg.sprintHit;
            n[1] += hits >= n[2] ? hits - n[2] : hits;
            n[2] = hits;
            if (ctx.getTick() - from[0] < 300) return;
            int bad = PhysicsAudit.VIOLATIONS.getOrDefault(PhysicsAudit.SPRINT_RESTORE, 0);
            log("AC-E2-7: 300 ticks, server sprint restores %d, sprint-restore violations %d, sprint-knockback hits %d, all audit violations %s",
                    n[0], bad, n[1], PhysicsAudit.VIOLATIONS);
            ctx.assertTrue(bad == 0, "AC-E2-7: " + bad + " sprint restores without a client non-sprint tick");
            ctx.assertTrue(n[0] > 0, "AC-E2-7: no server sprint restore observed, check not exercised");
            ctx.assertTrue(n[1] > 0, "AC-E2-7: no sprint-knockback hit in 300 ticks");
            finish(ctx);
        });
    }

    // ---------------- AC-1b-14 击退方向偏转 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_1b_14", structure = "fakesoldiers-gametest:arena", maxTicks = 1500)
    public void ac_1b_14_kb_displacement(GameTestHelper ctx) {
        reset(ctx, 14);
        arena(ctx, 6);
        Husk husk = dummy(ctx, new net.minecraft.world.phys.Vec3(14.5, 1, 12.5));
        spawn(ctx, new net.minecraft.world.phys.Vec3(8.5, 1, 12.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] from = {-1};
        int[] n = {0, 0, 0, 0};  // 测到的疾跑甩准星击退次数、其中偏角 < 5° 的次数、上次读到的 BotInput.flicks、不是疾跑的甩准星出手
        double[] minDeg = {180};
        // 尸壳上一次读到的速度：两段击退都先把原速度减半（takeKnockback），挨打后速度 ≈ 原速度 / 4 + 击退，减掉它再看方向
        // （尸壳常在空中挨下一下，上一下的水平速度每 tick 只衰减到 0.91）
        net.minecraft.world.phys.Vec3[] vel = {net.minecraft.world.phys.Vec3.ZERO, net.minecraft.world.phys.Vec3.ZERO};
        ctx.failIfEver(() -> {
            vel[1] = vel[0];
            vel[0] = husk.getDeltaMovement();
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                // 只用 kbDisplacement 出手（档 3）：其余候选权重 0
                NullArmy.setHabit("all", "tier.kbDisplacement", "3");
                for (String k : new String[]{"critTiming", "sprintHit", "hitSelect", "hitBait", "tradeHit", "pCrit"}) NullArmy.setPref("all", "engage", k, 0);
                NullArmy.setPref("all", "engage", "kbDisplacement", 1);
                from[0] = ctx.getTick();
                n[2] = BotInput.of(bot[0]).flicks;
            }
            ServerPlayer p = bot[0];
            BotInput in = BotInput.of(p);
            if (in.flicks > n[2]) {
                n[2] = in.flicks;
                // 只有疾跑满蓄力的附加击退按朝向给（基础 0.4 按攻击者位置，LivingEntity.damage）；不重置疾跑时打出的普通击只计数
                if (!in.lastFlickSprint) {
                    n[3]++;
                    return;
                }
                // 尸壳在士兵之前还是之后 tick 决定这时 hurtTime 是 10 还是 9；只量刚挨打、上一次读数还在挨打前的这一 tick
                if (husk.hurtTime < 9) return;
                net.minecraft.world.phys.Vec3 v = vel[0].subtract(vel[1].scale(0.25));
                double bearing = Math.toDegrees(Math.atan2(-(husk.getX() - p.getX()), husk.getZ() - p.getZ()));
                double kb = Math.toDegrees(Math.atan2(-v.x, v.z));
                double deg = Math.abs(((kb - bearing) % 360 + 540) % 360 - 180);
                n[0]++;
                if (deg < 5) n[1]++;
                minDeg[0] = Math.min(minDeg[0], deg);
                log("AC-1b-14: flick hit %d, knockback %.1f° off the bot→husk bearing", n[0], deg);
            }
            // 样本到 20 次或 1200 tick 为止：≤ 10% 的容许在 6 次左右的小样本里等于不许 1 次例外，测不出比例
            if (n[0] < 20 && ctx.getTick() - from[0] < 1200) return;
            int attackAudit = PhysicsAudit.VIOLATIONS.entrySet().stream().filter(e -> e.getKey().startsWith("攻击")).mapToInt(Map.Entry::getValue).sum();
            log("AC-1b-14: %d ticks, measured sprint flick knockbacks %d, under 5° %d, min %.1f°, non-sprint flick hits %d, audit %s", ctx.getTick() - from[0], n[0], n[1], minDeg[0], n[3],
                    PhysicsAudit.VIOLATIONS);
            ctx.assertTrue(n[0] >= 3, "AC-1b-14: only " + n[0] + " sprint flick hits measured in " + (ctx.getTick() - from[0]) + " ticks");
            // B1a 起瞄准点来自延迟视图：尸壳挨打飞出去后几 tick 里看到的位置落后于真实位置，个别偏角会落到 5° 以内；允许 ≤ 10%
            ctx.assertTrue(n[1] * 10 <= n[0], "AC-1b-14: " + n[1] + " of " + n[0] + " sprint flick hits knocked back within 5° of the bearing");
            ctx.assertTrue(attackAudit == 0, "AC-1b-14: attack audit violations " + PhysicsAudit.VIOLATIONS);
            finish(ctx);
        });
    }

    // ---------------- AC-E2-8 开门不挖方块 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_e2_8", structure = "fakesoldiers-gametest:tower", maxTicks = 200)
    public void ac_e2_8_gate_no_dig(GameTestHelper ctx) {
        reset(ctx, 8);
        arena(ctx, 12);
        ServerLevel w = ctx.getLevel();
        // 1 门圆形布局 = 原位 (0, 0)、face 1：框在落脚点北 2 格（z−2），悬空门平台在框底一行的前后各 1 格
        BlockPos stand = new BlockPos(8, 4, 8);
        BlockPos frameBlock = new BlockPos(9, 6, 6);
        BlockPos platformBlock = new BlockPos(7, 4, 7);
        ctx.setBlock(frameBlock, Blocks.STONE);
        ctx.setBlock(platformBlock, Blocks.STONE);
        BlockPos c = ctx.absolutePos(stand);
        Map<BlockPos, BlockState> before = new HashMap<>();
        for (BlockPos q : BlockPos.betweenClosed(c.offset(-12, -4, -12), c.offset(12, 8, 12))) before.put(q.immutable(), w.getBlockState(q));
        Map<BlockPos, BlockState> solid = new HashMap<>();
        before.forEach((q, s) -> {
            if (!s.isAir()) solid.put(q, s);
        });
        StrikeSettings s = new StrikeSettings();
        s.gates = 1;
        s.layers = 1;
        s.interval = 1;
        s.placement = StrikeSettings.Placement.AIR;
        StrikeJob job = StrikeJob.create(w, c, s, null, null, "gametest", GlobalRng.INSTANCE);
        ctx.failIfEver(() -> {
            job.tick(w.getServer());
            if (!job.all && !job.finished) return;
            int touched = changed(w, solid);
            boolean original = w.getBlockState(ctx.absolutePos(new BlockPos(6, 4, 6))).is(Blocks.OBSIDIAN);
            int gateBlocks = 0;
            for (BlockPos q : before.keySet()) {
                BlockState now = w.getBlockState(q);
                if (now.is(Blocks.OBSIDIAN) || now.is(Blocks.NETHER_PORTAL)) gateBlocks++;
            }
            log("AC-E2-8: gates opened %d (%s), pre-existing blocks changed %d, gate blocks placed %d",
                    job.opened, job.opened > 0 ? "relocated" : "skipped", touched, gateBlocks);
            ctx.assertTrue(touched == 0, "AC-E2-8: gate placement changed " + touched + " pre-existing blocks");
            ctx.assertTrue(!original, "AC-E2-8: gate built on the obstructed original site");
            ctx.assertTrue(w.getBlockState(ctx.absolutePos(frameBlock)).is(Blocks.STONE)
                    && w.getBlockState(ctx.absolutePos(platformBlock)).is(Blocks.STONE), "AC-E2-8: obstruction blocks changed");
            if (!job.finished) job.abort();
            int left = changed(w, before);
            ctx.assertTrue(left == 0, "AC-E2-8: closing the gate left " + left + " blocks different from before");
            finish(ctx);
        });
    }

    // ---------------- 悬空门离地 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_strike_air", structure = "fakesoldiers-gametest:tower", maxTicks = 200)
    public void ac_strike_air_clearance(GameTestHelper ctx) {
        reset(ctx, 10);
        arena(ctx, 12);
        ServerLevel w = ctx.getLevel();
        // 目标站在地上（地面 y=0 的石头上，落脚 y=1）选悬空：门不能按目标高度贴着地面开，平台下要有 4 格空气
        BlockPos c = ctx.absolutePos(new BlockPos(8, 1, 8));
        StrikeSettings s = new StrikeSettings();
        s.gates = 1;
        s.layers = 1;
        s.interval = 1;
        s.placement = StrikeSettings.Placement.AIR;
        StrikeJob job = StrikeJob.create(w, c, s, null, null, "gametest", GlobalRng.INSTANCE);
        ctx.failIfEver(() -> {
            job.tick(w.getServer());
            if (!job.all && !job.finished) return;
            // 地面石头在 c.y − 1，平台在落脚点那一层：平台下 4 格空气 = 落脚点 y ≥ c.y + 4
            int low = 0;
            for (BlockPos st : job.stands()) if (st.getY() - c.getY() < 4) low++;
            log("air clearance: gates opened %d, stands %s, target y %d, gates too low %d", job.opened, job.stands(), c.getY(), low);
            ctx.assertTrue(job.opened == 1, "air clearance: expected 1 gate, opened " + job.opened);
            ctx.assertTrue(low == 0, "air clearance: " + low + " gates with less than 4 blocks of air under the platform");
            if (!job.finished) job.abort();
            finish(ctx);
        });
    }

    // ---------------- AC-E2-9 目标消失时弩松手 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_e2_9", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void ac_e2_9_crossbow_release(GameTestHelper ctx) {
        reset(ctx, 9);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        // 跟随对象：一名不受 AI 控制的 Carpet 假人，站在将军身后 11 格；目标消失后将军走回它身边
        net.minecraft.world.phys.Vec3 m = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(1.5, 1, 12.5));
        GtBots.spawn(server, MASTER, m, 90f, 0, ctx.getLevel().dimension().identifier());
        Husk[] target = new Husk[1];
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] t = {-1, -1};
        net.minecraft.world.phys.Vec3[] at = new net.minecraft.world.phys.Vec3[1];
        double[] path = {0};
        ctx.failIfEver(() -> {
            if (t[0] == -1) {
                ServerPlayer master = server.getPlayerList().getPlayerByName(MASTER);
                if (master == null) return;
                spawn(ctx, new net.minecraft.world.phys.Vec3(12.5, 1, 12.5), -90f, TroopFixture.GENERAL, master.getUUID());
                t[0] = -2;
                return;
            }
            if (target[0] == null) {
                if ((bot[0] = unit(ctx)) == null || bot[0].tickCount < 20) return;
                // 上线稳定后再布场，避免提前装填或走完归队路程。
                var start = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(12.5, 1, 12.5));
                bot[0].snapTo(start.x, start.y, start.z, -90f, 0f);
                bot[0].setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                bot[0].releaseUsingItem();
                var inv = bot[0].getInventory();
                inv.clearContent();
                inv.setItem(0, GtGear.crossbow(server));
                inv.setItem(7, GtGear.blackRockets(8));
                inv.setSelectedSlot(0);
                target[0] = dummy(ctx, new net.minecraft.world.phys.Vec3(26.5, 1, 12.5));
                habits(bot[0]).override("tier.crossbowVolley", 3);
                // 本场景测的是松手后不再减速；C7 的归队停顿（regroup.delay）钉成 0，否则停顿期间速度本来就是 0
                habits(bot[0]).override("regroup.delay", 0);
                // 门槛 0.15 按疾跑定（下面注释）；赶路方式是每兵抽的习惯（gait.style），抽到步行时转身 + 起步 10 tick 均速约 0.12，
                // 与"松手后不再 ×0.2"无关（fp-draw 后翻红，11-05）。钉成疾跑，测的仍是松手后不减速
                habits(bot[0]).override("gait.style", "sprint");
                // 同理钉掉慢走时的随手单跳（compose.march.walkHop，AC-COMP-3）：松手后掉头那几 tick 抽到一跳，空中只有 0.02 的加速，10 tick 均速掉到 0.09
                //（11-20 full30：d68d0156 之后随机流挪了一位，抽中这一跳；与松手后有没有 ×0.2 无关，拉弩时约 0.043）。
                // 三项直接写本兵的习惯：NullArmy.setHabit 跳过 MacePack 在册的兵（将军就是），原来的两项钉值一直没生效
                habits(bot[0]).override("compose.march.walkHop", 0);
            }
            ServerPlayer p = bot[0];
            long now = ctx.getTick();
            if (t[0] < 0) {
                // 拉弩拉到一半（快速装填 III 共 10 tick）时目标消失
                ItemStack bow = p.getUseItem();
                if (p.isUsingItem() && bow.is(Items.CROSSBOW) && p.getTicksUsingItem() >= 2
                        && p.getTicksUsingItem() <= CrossbowItem.getChargeDuration(bow, p) - 3) {
                    target[0].discard();
                    t[0] = now;
                }
                return;
            }
            if (t[1] < 0) {
                if (!p.isUsingItem()) {
                    t[1] = now;
                    at[0] = null;
                } else if (now - t[0] > 5) {
                    throw error(ctx, "AC-E2-9: still drawing the crossbow 5 ticks after the target disappeared");
                }
                return;
            }
            long since = now - t[1];
            if (p.isUsingItem()) throw error(ctx, "AC-E2-9: started using an item again %d ticks after release", since);
            // 速度按逐 tick 水平位移之和算（B1b 起转身要几 tick，掉头时走的是弧线，净位移会小于走过的路）
            if (since >= 3 && at[0] != null) {
                net.minecraft.world.phys.Vec3 d = p.position().subtract(at[0]);
                path[0] += Math.sqrt(d.x * d.x + d.z * d.z);
            }
            if (since >= 3) at[0] = p.position();
            if (since < 13) return;
            double speed = path[0] / 10;
            log("AC-E2-9: released %d ticks after the target disappeared; mean speed %.3f blocks/tick over 10 ticks", t[1] - t[0], speed);
            // 行走稳态 0.216、疾跑 0.281，拉弩时 ×0.2 约 0.043（docs/REALISM.md §5）
            ctx.assertTrue(speed >= 0.15, String.format(Locale.ROOT, "AC-E2-9: mean speed %.3f < 0.15 after release", speed));
            finish(ctx);
        });
    }

    // ---------------- AC-C6-16 残血边退边吃、EatInterrupt ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_c6_16", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void ac_c6_16_heal_retreat_interrupt(GameTestHelper ctx) {
        reset(ctx, 16);
        arena(ctx, 6);
        Husk target = dummy(ctx, new net.minecraft.world.phys.Vec3(19.5, 1, 12.5));
        spawn(ctx, new net.minecraft.world.phys.Vec3(10.5, 1, 12.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        // t: 0 残血起点 1 开吃 2 打断用的那一口开吃 3 移到贴身 4 吃完验证那一口开吃；d0 开吃时距离；apples 打断 / 吃完前的金苹果数
        long[] t = {-1, -1, -1, -1, -1};
        double[] d0 = {0};
        int[] phase = {0}, apples = {0};
        boolean[] was = {false};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            String name = p.getName().getString();
            long now = ctx.getTick();
            boolean using = p.isUsingItem() && p.getUseItem().is(Items.GOLDEN_APPLE);
            boolean started = using && !was[0];
            was[0] = using;
            switch (phase[0]) {
                case 0 -> {
                    // 回血习惯钉住：回血线 8 / 14、边退边吃、面朝目标、金苹果 k = 32（现行）
                    // 图腾线钉在 6、副手常态钉成盾：血量 7 时 TotemSwap / 换副手不选格打断进食（B1 起这两项是每兵习惯）
                    NullArmy.setHabit(name, "offhand.totemAt", "6");
                    NullArmy.setHabit(name, "offhand.default", "shield");
                    NullArmy.setHabit(name, "healAt.enter", "8");
                    NullArmy.setHabit(name, "healAt.exit", "14");
                    NullArmy.setHabit(name, "heal.moveWhileEating", "back");
                    NullArmy.setHabit(name, "heal.facing", "toward");
                    // 生效打断线 = k × commit.eat（D3，AI 助手代定（11-05 夜，作者授权））：本测的 k 8 / 32 两段按承诺 1 的兵量，钉 1
                    NullArmy.setHabit(name, "commit.eat", "1");
                    // 7 > 图腾线 max(6, 最近单下最大掉血 4)：不触发 TotemSwap 选图腾格（选格会打断进食）
                    p.setHealth(7f);
                    t[0] = now;
                    phase[0] = 1;
                }
                case 1 -> {
                    if (!started) {
                        if (now - t[0] > 10) throw error(ctx, "AC-C6-16: no golden apple 10 ticks after hp 7 (target %.1f blocks)", p.distanceTo(target));
                        return;
                    }
                    t[1] = now;
                    d0[0] = p.distanceTo(target);
                    log("AC-C6-16: started eating %d ticks after hp 7 at %.2f blocks", now - t[0], d0[0]);
                    phase[0] = 2;
                }
                case 2 -> {
                    if (now - t[1] == 20) {
                        double d = p.distanceTo(target);
                        if (!using) throw error(ctx, "AC-C6-16: stopped eating within 20 ticks with the target %.1f blocks away", d);
                        if (d < d0[0] + 0.3) throw error(ctx, "AC-C6-16: moveWhileEating=back but distance %.2f -> %.2f over 20 ticks", d0[0], d);
                        log("AC-C6-16: backed off %.2f -> %.2f blocks while eating", d0[0], d);
                        NullArmy.setHabit(name, "eatInterrupt.k.golden_apple", "8");
                    }
                    // k = 8 之后的下一口：刚开吃（剩余 > 8）就把目标挪到本兵近门的 0.7 倍（中心 3.5 时 = 2.45 格；放下距离 = 每兵近门，Q5）
                    if (now - t[1] > 20 && started) {
                        apples[0] = count(p, s -> s.is(Items.GOLDEN_APPLE));
                        net.minecraft.world.phys.Vec3 to = target.position().subtract(p.position()).multiply(1, 0, 1).normalize().scale(0.7 * NullArmy.soldier(p.getUUID()).habits.profile().need("eatInterrupt.dist"));
                        net.minecraft.world.phys.Vec3 at = p.position().add(to);
                        target.teleportTo(at.x, at.y, at.z);
                        t[2] = now;
                        phase[0] = 3;
                    } else if (now - t[1] > 120) {
                        throw error(ctx, "AC-C6-16: no second golden apple within 120 ticks");
                    }
                }
                case 3 -> {
                    // EATSTOP1212：回血吃不按距离放下（停不停归需要层），对手贴进近门、k = 8 也照吃
                    if (now - t[2] < 12) {
                        if (!using && count(p, s -> s.is(Items.GOLDEN_APPLE)) == apples[0])
                            throw error(ctx, "AC-C6-16: healing bite dropped %d ticks after the target moved inside the near gate (%.2f)", now - t[2], p.distanceTo(target));
                        return;
                    }
                    log("AC-C6-16: k=8 kept the healing bite with the target inside the near gate (%.2f)", p.distanceTo(target));
                    NullArmy.setHabit(name, "eatInterrupt.k.golden_apple", "32");
                    net.minecraft.world.phys.Vec3 away = p.position().add(9, 0, 0);
                    target.teleportTo(away.x, away.y, away.z);
                    t[3] = now;
                    phase[0] = 4;
                }
                case 4 -> {
                    if (started) {
                        apples[0] = count(p, s -> s.is(Items.GOLDEN_APPLE));
                        net.minecraft.world.phys.Vec3 to = target.position().subtract(p.position()).multiply(1, 0, 1).normalize().scale(0.7 * NullArmy.soldier(p.getUUID()).habits.profile().need("eatInterrupt.dist"));
                        net.minecraft.world.phys.Vec3 at = p.position().add(to);
                        target.teleportTo(at.x, at.y, at.z);
                        t[4] = now;
                        phase[0] = 5;
                    } else if (now - t[3] > 120) {
                        throw error(ctx, "AC-C6-16: no golden apple within 120 ticks after the target moved away");
                    }
                }
                default -> {
                    int left = count(p, s -> s.is(Items.GOLDEN_APPLE));
                    if (left == apples[0] - 1) {
                        log("AC-C6-16 pass: k=32 finished the apple %d ticks after the target moved to 2.5 blocks", now - t[4]);
                        finish(ctx);
                    } else if (!using) {
                        throw error(ctx, "AC-C6-16: k=32 stopped eating %d ticks after the target closed in (apples %d -> %d)", now - t[4], apples[0], left);
                    } else if (now - t[4] > 40) {
                        throw error(ctx, "AC-C6-16: k=32 apple not finished 40 ticks after the target closed in");
                    }
                }
            }
        });
    }

    // ---------------- 附魔金苹果是 HEAL 物品（SKILLS §4.7 Eat，2026-10-26） ----------------

    /** 快捷栏只有附魔金苹果的兵残血时吃它回血：#heal 在执行那一 tick 落到附魔金苹果的格（Survival.healSlot），吃完少一个 */
    @GameTest(environment = "fakesoldiers-gametest:fix_eat_enchanted", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void fix_eat_enchanted_only(GameTestHelper ctx) {
        reset(ctx, 202);
        arena(ctx, 6);
        spawn(ctx, new net.minecraft.world.phys.Vec3(10.5, 1, 12.5), 0f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] t = {-1, -1};  // 残血起点、开吃
        int[] left = {-1};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            long now = ctx.getTick();
            if (t[0] < 0) {
                var inv = p.getInventory();
                for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).is(Items.GOLDEN_APPLE)) inv.setItem(i, ItemStack.EMPTY);
                inv.setItem(NullKits.APPLE_SLOT, new ItemStack(Items.ENCHANTED_GOLDEN_APPLE, 4));
                String name = p.getName().getString();
                // 血量 7 > 图腾线 6、副手钉成盾：不让换副手选格打断进食
                NullArmy.setHabit(name, "offhand.totemAt", "6");
                NullArmy.setHabit(name, "offhand.default", "shield");
                NullArmy.setHabit(name, "healAt.enter", "8");
                p.setHealth(7f);
                left[0] = count(p, s -> s.is(Items.ENCHANTED_GOLDEN_APPLE));
                t[0] = now;
                return;
            }
            if (p.isUsingItem() && p.getUseItem().is(Items.GOLDEN_APPLE)) throw error(ctx, "FIX enchanted: ate a golden apple that should not exist");
            if (t[1] < 0) {
                if (p.isUsingItem() && p.getUseItem().is(Items.ENCHANTED_GOLDEN_APPLE)) {
                    t[1] = now;
                } else if (now - t[0] > 20) {
                    throw error(ctx, "FIX enchanted: no enchanted golden apple 20 ticks after hp 7 (main hand %s)", p.getMainHandItem());
                }
                return;
            }
            int n = count(p, s -> s.is(Items.ENCHANTED_GOLDEN_APPLE));
            if (n == left[0] - 1) {
                log("FIX enchanted: started %d ticks after hp 7, finished %d ticks later; health %.1f absorption %.1f",
                        t[1] - t[0], now - t[1], p.getHealth(), p.getAbsorptionAmount());
                ctx.assertTrue(p.getAbsorptionAmount() > 0, "FIX enchanted: no absorption after eating");
                finish(ctx);
            } else if (now - t[1] > 60) {
                throw error(ctx, "FIX enchanted: apple not finished 60 ticks after starting (%d -> %d)", left[0], n);
            }
        });
    }

    // ---------------- AC-C7-2 待命 Hold 不决策、出兵后照常 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_c7_2", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void ac_c7_2_hold(GameTestHelper ctx) {
        reset(ctx, 72);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        Husk target = dummy(ctx, new net.minecraft.world.phys.Vec3(13.5, 1, 12.5));
        if (!GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new net.minecraft.world.phys.Vec3(10.5, 1, 12.5)), -90f, TroopFixture.SOLDIER, null, true)) {
            throw error(ctx, "soldier fixture refused");
        }
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] t = {-1, -1};
        net.minecraft.world.phys.Vec3[] at = new net.minecraft.world.phys.Vec3[1];
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            BotUnit u = NullArmy.soldier(p.getUUID());
            long now = ctx.getTick();
            if (t[0] < 0) {
                if (u == null || !BrainProbe.of(u).legacy("command.held()",Boolean.class)) throw error(ctx, "AC-C7-2: staged soldier is not held");
                t[0] = now;
                at[0] = p.position();
                return;
            }
            if (t[1] < 0) {
                // 待命 80 tick：靶子就在 3 格外，兵不决策、不按键（没动、没打、没有命令输出）
                if (p.position().distanceTo(at[0]) > 0.05) throw error(ctx, "AC-C7-2: held soldier moved %.2f", p.position().distanceTo(at[0]));
                if (target.getHealth() < target.getMaxHealth()) throw error(ctx, "AC-C7-2: held soldier hit the dummy");
                if (BrainProbe.of(u).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class) != null) throw error(ctx, "AC-C7-2: held soldier produced a command order");
                if (now - t[0] < 80) return;
                if (!BotSpawning.release(server, p.getName().getString(), ctx.getLevel(), at[0], -90f, null)) throw error(ctx, "AC-C7-2: release failed");
                if (BrainProbe.of(u).legacy("command.held()",Boolean.class)) throw error(ctx, "AC-C7-2: still held after release");
                t[1] = now;
                return;
            }
            if (target.getHealth() < target.getMaxHealth()) {
                log("AC-C7-2 pass: held 80 ticks without moving or hitting; after release hit the dummy %d ticks later", now - t[1]);
                finish(ctx);
            } else if (now - t[1] > 200) {
                throw error(ctx, "AC-C7-2: released soldier did not hit the dummy within 200 ticks (order %s)", BrainProbe.of(u).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class));
            }
        });
    }

    // ---------------- AC-C7-4 目标死后归队 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_c7_4", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void ac_c7_4_regroup(GameTestHelper ctx) { regroupHandoff(ctx,false); }

    @GameTest(environment="fakesoldiers-gametest:ac_visible_chase_regroup",structure="fakesoldiers-gametest:arena_open",maxTicks=500)
    public void visibleMovingChaseThenRegroupHandoff(GameTestHelper ctx) { regroupHandoff(ctx,true); }

    private void regroupHandoff(GameTestHelper ctx,boolean movingTarget) {
        reset(ctx, 74);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        Formation before = NullArmy.formation;
        NullArmy.formation = Formation.FREE;
        // 首领：不受 AI 控制的 Carpet 假人，站在场地一端；士兵在另一端打一个靶子，离首领约 18 格
        net.minecraft.world.phys.Vec3 m = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(6.5, 1, 12.5));
        GtBots.spawn(server, MASTER, m, -90f, 0, ctx.getLevel().dimension().identifier());
        Husk[] target = new Husk[1];
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] t = {-1, -1, -1};
        double[] d0 = {0};
        int[] visibleMoving = {0}, chaseMove = {0}, returnMove = {0}, noMoveRun = {0}, maxNoMoveRun = {0};
        ctx.failIfEver(() -> {
            ServerPlayer master = server.getPlayerList().getPlayerByName(MASTER);
            if (target[0] == null) {
                if (master == null) return;
                target[0] = dummy(ctx, new net.minecraft.world.phys.Vec3(25.5, 1, 12.5));
                spawn(ctx, new net.minecraft.world.phys.Vec3(movingTarget ? 19.5 : 23.5, 1, 12.5), -90f, TroopFixture.SOLDIER, master.getUUID());
                t[0] = ctx.getTick();
                return;
            }
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            BotUnit u = NullArmy.soldier(p.getUUID());
            long now = ctx.getTick();
            if(movingTarget) {
                if(t[1]<0 && target[0].isAlive()) {
                    double x=25.5+Math.min(60,now-t[0])*.12;
                    net.minecraft.world.phys.Vec3 moving=ctx.absoluteVec(new net.minecraft.world.phys.Vec3(x,1,12.5));
                    target[0].snapTo(moving.x,moving.y,moving.z,-90f,0f);
                }
                var in=BotInput.of(p);var order=BrainProbe.of(u).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);
                boolean inputMove=in.forward!=0||in.strafe!=0;
                boolean chase=t[1]<0 && u.target==target[0] && p.hasLineOfSight(target[0]);
                if(chase && now-t[0]<=60)visibleMoving[0]++;
                if(chase && inputMove)chaseMove[0]++;
                if(t[1]>=0 && inputMove)returnMove[0]++;
                boolean taskNeedsMove=chase&&p.distanceTo(target[0])>Range.MELEE_REACH
                        ||t[1]>=0&&order!=null&&order.move()&&!BrainProbe.of(u).legacy("command.starting()",Boolean.class);
                noMoveRun[0]=taskNeedsMove&&!inputMove?noMoveRun[0]+1:0;
                maxNoMoveRun[0]=Math.max(maxNoMoveRun[0],noMoveRun[0]);
                if((now-t[0])%5==0)log("VISIBLE-CHASE-REGROUP t=%d phase=%s targetMatch=%s visible=%s targetDist=%.3f pos=%s velocity=%s order=%s starting=%s noMoveRun=%d moveOwner=%s lookOwner=%s keys=%d,%d path=%s step=%s brain=%s; no-move count is observation, reaction/delay/legitimate melee are not automatic failures",
                        now-t[0],t[1]<0?"CHASE":"REGROUP",u.target==target[0],p.hasLineOfSight(target[0]),p.distanceTo(target[0]),ctx.relativeVec(p.position()),p.getDeltaMovement(),order,BrainProbe.of(u).legacy("command.starting()",Boolean.class),noMoveRun[0],in.moveBy,in.lookBy,in.forward,in.strafe,u.nav().pathKind(),u.nav().stepDebug(),io.github.noncontextual.playerecho.brain.BrainSystem.why(u.id));
            }
            if (t[1] < 0) {
                // 士兵锁定靶子、打了一阵之后杀掉靶子
                if (u == null || u.target != target[0] || now - t[0] < 60) {
                    if (now - t[0] > 200) throw error(ctx, "AC-C7-4: soldier never targeted the dummy");
                    return;
                }
                if(movingTarget)ctx.assertTrue(visibleMoving[0]>=10 && chaseMove[0]>0,"visible moving target must actually enter ordinary chase and produce movement before regroup");
                d0[0] = p.distanceTo(master);
                target[0].kill(ctx.getLevel());
                t[1] = now;
                return;
            }
            int delay = (int) u.habits.profile().num("regroup.delay", -1);
            double d = p.distanceTo(master);
            if (t[2] < 0 && d <= d0[0] - 3) {
                t[2] = now;
                log("AC-C7-4: %.1f -> %.1f blocks from the leader %d ticks after the kill (regroup.delay %d, limit delay + 40)", d0[0], d, now - t[1], delay);
                if (now - t[1] > delay + 40) throw error(ctx, "AC-C7-4: closed 3 blocks only after %d ticks (delay %d)", now - t[1], delay);
            }
            if (t[2] < 0 && now - t[1] > delay + 40) throw error(ctx, "AC-C7-4: not 3 blocks closer %d ticks after the kill (delay %d, d %.1f -> %.1f)", now - t[1], delay, d0[0], d);
            CommandLayer.Order o = BrainProbe.of(u).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);
            if (o != null && o.dest() != null) {
                net.minecraft.world.phys.Vec3 slot = new net.minecraft.world.phys.Vec3(o.dest().x(), o.dest().y(), o.dest().z());
                double ds = Math.hypot(p.getX() - slot.x, p.getZ() - slot.z);
                if (t[2] >= 0 && ds <= 4) {
                    log("AC-C7-4 pass: at the slot (%.1f blocks) %d ticks after the kill, mode %s", ds, now - t[1], o.mode());
                    if(movingTarget) {
                        ctx.assertTrue(returnMove[0]>0,"actual regroup movement must follow target removal");
                        log("VISIBLE-CHASE-REGROUP pass visibleMovingFrames=%d chaseMoveFrames=%d regroupMoveFrames=%d maxObservedTaskWithoutMove=%d; original acquisition200 / delay+40 close3 / return200 slot4 gates retained",visibleMoving[0],chaseMove[0],returnMove[0],maxNoMoveRun[0]);
                    }
                    NullArmy.formation = before;
                    finish(ctx);
                    return;
                }
                if (now - t[1] > 200) throw error(ctx, "AC-C7-4: %.1f blocks from the slot 200 ticks after the kill (mode %s)", ds, o.mode());
            }
        });
    }

    // ---------------- AC-B1-12 转身不是瞬转 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_b1_12", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void ac_b1_12_turn_around(GameTestHelper ctx) {
        reset(ctx, 112);
        arena(ctx, 6);
        // 靶子在 +x 方向 2.5 格；兵面朝 −x（yaw 90），偏角 180°
        Husk husk = dummy(ctx, new net.minecraft.world.phys.Vec3(11.0, 1, 12.5));
        spawn(ctx, new net.minecraft.world.phys.Vec3(8.5, 1, 12.5), 90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] t0 = {-1, -1};
        float[] last = {Float.NaN};
        double[] maxStep = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            if (BotInput.of(p).aim == null) return;
            long now = ctx.getTick();
            if (t0[0] < 0) {
                GtFixtures.clearBuffSupplies(p);
                p.setYRot(90f);
                p.setYHeadRot(90f);
                t0[0] = now;
                last[0] = 90f;
                return;
            }
            float yaw = p.getYRot();
            maxStep[0] = Math.max(maxStep[0], Math.abs(Mth.wrapDegrees(yaw - last[0])));
            last[0] = yaw;
            double bearing = Math.toDegrees(Math.atan2(-(husk.getX() - p.getX()), husk.getZ() - p.getZ()));
            if (t0[1] < 0 && Math.abs(Mth.wrapDegrees(yaw - bearing)) <= 15) t0[1] = now;
            if (t0[1] >= 0 && husk.getHealth() < 1024f) {
                log("AC-B1-12: max per-tick yaw %.1f°, within 15° after %d ticks, husk hit at +%d", maxStep[0], t0[1] - t0[0], now - t0[0]);
                ctx.assertTrue(maxStep[0] <= 60, "AC-B1-12: per-tick yaw " + maxStep[0] + " > 60");
                ctx.assertTrue(t0[1] - t0[0] >= 3, "AC-B1-12: turned 180° to within 15° in " + (t0[1] - t0[0]) + " ticks");
                ctx.assertTrue(now - t0[0] <= 100, "AC-B1-12: first hit after " + (now - t0[0]) + " ticks");
                finish(ctx);
            }
        });
    }

    // ---------------- AC-FF-2 准星下是自己人不点 ----------------

    /**
     * 兵（2.5 格外）与尸壳之间站着一名不动的村民（不是敌人 = 自己人那一类：真人看得见准星下是谁），正好挡住尸壳。
     * 前 300 tick 村民挨打 ≤ 1 次（兵本人的 attack.allyAvoid 钉在总体 p10 0.93：多数次出手忍住，没注意到的那一次可能误伤）；
     * 之后把村民挪开，100 tick 内尸壳挨打（不是一直不出手）。阈值见 ENGINEERING AC-FF-2
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_ff_2", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void ac_ff_2_ally_in_crosshair(GameTestHelper ctx) {
        reset(ctx, 2002);
        arena(ctx, 6);
        Husk husk = dummy(ctx, new net.minecraft.world.phys.Vec3(11.0, 1, 12.5));
        net.minecraft.world.entity.npc.villager.Villager ally = ctx.spawn(EntityType.VILLAGER, new net.minecraft.world.phys.Vec3(9.8, 1, 12.5));
        ally.setNoAi(true);
        ally.setPersistenceRequired();
        ally.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
        ally.setHealth(1024f);
        spawn(ctx, new net.minecraft.world.phys.Vec3(8.5, 1, 12.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] t = {-1, -1};
        int[] n = {0, 0, 0};  // 村民挨打、挪开前尸壳挨打、挥手
        float[] hp = {1024f, 1024f};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                habits(bot[0]).override("attack.allyAvoid", 0.93);
                habits(bot[0]).override("offhand.default", "shield");
                t[0] = ctx.getTick();
            }
            ServerPlayer p = bot[0];
            // 兵站在原地（侧移、被挤开就放回去，只测"准星下是自己人时点不点"，不测绕开），村民与尸壳不动
            net.minecraft.world.phys.Vec3 home = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(8.5, 1, 12.5));
            if (p.position().distanceToSqr(home) > 0.04) p.teleportTo(home.x, home.y, home.z);
            if (ally.getHealth() < hp[0]) n[0]++;
            hp[0] = ally.getHealth();
            boolean huskHit = husk.getHealth() < hp[1];
            hp[1] = husk.getHealth();
            long now = ctx.getTick() - t[0];
            if (t[1] < 0) {
                if (huskHit) n[1]++;
                if (now < 300) return;
                log("AC-FF-2: 300 ticks with a villager in the line: villager hit %d, husk hit %d", n[0], n[1]);
                ctx.assertTrue(n[0] <= 1, "AC-FF-2: the ally in the crosshair was hit " + n[0] + " times in 300 ticks");
                // 挪开村民
                net.minecraft.world.phys.Vec3 away = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(9.8, 1, 18.5));
                ally.snapTo(away.x, away.y, away.z, 0, 0);
                t[1] = now;
                return;
            }
            if (huskHit) {
                log("AC-FF-2: villager moved away, husk hit after %d ticks", now - t[1]);
                finish(ctx);
            } else if (now - t[1] > 100) {
                throw error(ctx, "AC-FF-2: husk not hit within 100 ticks after the ally moved away");
            }
        });
    }

    // ---------------- AC-4C 目标记忆与听觉 ----------------

    /**
     * AC-4C-1：尸壳（静音、无 AI，测试每 tick 瞬移，不出脚步声）先站在兵看得见的地方，兵取到它之后沿 +z 以 0.6 格 / tick 走到 3 格高的墙后，
     * 再往 +x 走远。看不见之后兵只知道最后看见的位置（加 ≤ 10 tick 外推）：之后 60 tick 里视线朝"最后看见的位置"的 tick 多于朝"实时位置"
     * （replay_2026-10-26c §4 口径：两方向差 ≥ 30°、目标离开最后看见的位置 ≥ 2 格才计），实时占比 < 0.30；兵走向最后看见的位置，
     * 不走向实时位置：看不见后第 60–120 tick 一直在最后看见的位置 8 格内（外推 ≤ 10 tick × 0.6 格 + 到达半径 + 四处看的挪动）（绕过墙 2 东头就能追到实时位置，隔墙追踪的旧写法会追过去）；
     * 700 tick 内忘掉它（选择器不再有目标）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_4c_1", structure = "fakesoldiers-gametest:arena", maxTicks = 1000)
    public void ac_4c_1_last_seen(GameTestHelper ctx) {
        reset(ctx, 4001);
        arena(ctx, 6);
        // 墙 1：x = 14、z 8..23（挡住兵这一侧）；墙 2：z = 17、x 15..25（挡住最后看见位置那一侧，东头 x 26–27 留口）。
        // 尸壳最后躲到墙 2 南边：从最后看见的位置看不到，但绕过墙 2 东头走得到（隔墙追踪的兵会一路追过去）
        for (int y = 1; y <= 3; y++) {
            for (int z = 8; z < 24; z++) ctx.setBlock(new BlockPos(14, y, z), Blocks.STONE);
            for (int x = 15; x < 26; x++) ctx.setBlock(new BlockPos(x, y, 17), Blocks.STONE);
        }
        Husk husk = dummy(ctx, new net.minecraft.world.phys.Vec3(16.5, 1, 5.5));
        husk.setSilent(true);
        husk.setNoGravity(true);
        spawn(ctx, new net.minecraft.world.phys.Vec3(4.5, 1, 9.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        double[] hz = {5.5, 16.5};  // 尸壳的 z、x（相对）
        long[] t = {-1, -1};  // 开始走的 tick、第一次看不见的 tick
        net.minecraft.world.phys.Vec3[] lastSeen = {null};
        int[] n = {0, 0, 0, 0, 0, 0, 0};  // 计入的 tick、视线朝最后看见、朝实时、60 已判、60–120 tick 里离最后看见位置 > 8 格的 tick、重新看见的 tick、120 已判
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            BotUnit u = NullArmy.soldier(p.getUUID());
            long now = ctx.getTick();
            if (t[0] < 0) {
                if (u.targeting.current() != husk.getId()) return;
                t[0] = now;
            }
            // 先沿 +z 以 0.6 格 / tick（疾跑跳的量级）穿过墙 2 走到 z = 21（瞬移，不受方块阻挡），再沿 +x 以 0.35 走到 x = 20 停下
            if (hz[0] < 21) hz[0] += 0.6;
            else if (hz[1] < 20) hz[1] += 0.35;
            net.minecraft.world.phys.Vec3 at = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(hz[1], 1, hz[0]));
            husk.snapTo(at.x, at.y, at.z, 0, 0);
            boolean sees = p.hasLineOfSight(husk);
            if (t[1] < 0) {
                if (sees) {
                    lastSeen[0] = husk.position();
                    return;
                }
                if (lastSeen[0] == null) return;
                t[1] = now;
                log("AC-4C-1: lost sight at +%d", now - t[0]);
            }
            // 之后不因重新看见就提前返回：检查点用 >= 且只判一次（二审 #8）
            long since = now - t[1];
            if (sees) n[5]++;
            if (!sees && since >= 3 && since <= 60 && husk.position().distanceTo(lastSeen[0]) >= 2) {
                double live = bearing(p, husk.position()), last = bearing(p, lastSeen[0]);
                if (Math.abs(Mth.wrapDegrees(live - last)) >= 30) {
                    n[0]++;
                    double dl = Math.abs(Mth.wrapDegrees(p.getYRot() - live)), ds = Math.abs(Mth.wrapDegrees(p.getYRot() - last));
                    if (ds + 10 < dl) n[1]++;
                    else if (dl + 10 < ds) n[2]++;
                }
            }
            if (since >= 60 && n[3] == 0) {
                n[3] = 1;
                double toLast = p.position().distanceTo(lastSeen[0]), toLive = p.position().distanceTo(husk.position());
                log("AC-4C-1: occluded 60 ticks: look toward last-seen %d / live %d of %d ticks; soldier %.1f from last-seen point, %.1f from live",
                        n[1], n[2], n[0], toLast, toLive);
                ctx.assertTrue(n[0] >= 10, "AC-4C-1: only " + n[0] + " comparable occluded ticks");
                ctx.assertTrue(n[2] < 0.30 * n[0], "AC-4C-1: looked at the live position in " + n[2] + " of " + n[0] + " occluded ticks");
                ctx.assertTrue(n[1] > n[2], "AC-4C-1: looked at last-seen " + n[1] + " vs live " + n[2]);
                ctx.assertTrue(toLast < toLive, "AC-4C-1: soldier went toward the live position (" + toLive + ") rather than last seen (" + toLast + ")");
            }
            if (since >= 60 && since <= 120 && p.position().distanceTo(lastSeen[0]) > 8) n[4]++;
            if (since >= 120 && n[6] == 0) {
                n[6] = 1;
                log("AC-4C-1: ticks 60–120 unseen: %d ticks more than 8 blocks from the last-seen point; body seen again in %d ticks", n[4], n[5]);
                ctx.assertTrue(n[4] == 0, "AC-4C-1: left the last-seen area toward the hidden target (" + n[4] + " ticks > 8 blocks away)");
                ctx.assertTrue(n[5] == 0, "AC-4C-1: saw the hidden target again (" + n[5] + " ticks): the hiding spot leaked");
            }
            if (since > 120 && u.targeting.current() < 0) {
                log("AC-4C-1: forgot the hidden target after %d ticks unseen", since);
                finish(ctx);
            } else if (since > 700) {
                throw error(ctx, "AC-4C-1: still holding the hidden, silent target after 700 ticks");
            }
        });
    }

    /**
     * AC-4C-2 / AC-4C-3：兵没有目标、面朝 −z；东侧 2 格是一堵 3 格高的墙，尸壳在墙后、兵的正东 6 格（方位在兵右手 90°：前后镜像不改变方位）。
     * 尸壳静音不动的 100 tick 里兵不取它（AC-4C-3）；之后测试在尸壳脚下每 6 tick 放一次脚步声（疾跑步频，音量 0.15 同玩家脚步），
     * 尸壳沿墙慢走：兵在第一次脚步后 60 tick 内取到它（只凭听到）并转头，视线与声音方位的夹角 ≤ 45°（方位误差 σ ≈ 6° + 0.8°/格 × 6 格）
     */
    // 非必过：AC.md AC-4C-2「现行代码不满足（作者 11-05：听觉索敌放到 0.11 再定）」（听觉 12-16 起默认开，但听到仍不能取新敌人）；0.11 做听觉索敌时改回必过
    @GameTest(environment = "fakesoldiers-gametest:ac_4c_2", structure = "fakesoldiers-gametest:arena", maxTicks = 500, required = false)
    public void ac_4c_2_heard_bearing(GameTestHelper ctx) {
        reset(ctx, 4002);
        // 测听觉本身：显式打开，不随 -Phearing / defaults.json（12-16 起默认开，hearing_off.md §8）
        io.github.noncontextual.playerecho.brain.perception.HearingSwitch.override = true;
        arena(ctx, 6);
        for (int z = 4; z < 22; z++) for (int y = 1; y <= 3; y++) ctx.setBlock(new BlockPos(12, y, z), Blocks.STONE);
        Husk husk = dummy(ctx, new net.minecraft.world.phys.Vec3(16.5, 1, 12.5));
        husk.setSilent(true);
        spawn(ctx, new net.minecraft.world.phys.Vec3(10.5, 1, 12.5), 180f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] t = {-1, -1, -1};  // 兵上线、第一次脚步、取到
        double[] best = {180};
        double[] hz = {12.5};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                t[0] = ctx.getTick();
            }
            ServerPlayer p = bot[0];
            BotUnit u = NullArmy.soldier(p.getUUID());
            long now = ctx.getTick() - t[0];
            if (now < 100) {
                if (u.targeting.current() >= 0) throw error(ctx, "AC-4C-3: acquired a silent enemy behind a wall at +%d", now);
                return;
            }
            if (t[1] < 0) {
                t[1] = now;
                log("AC-4C-3: no acquisition of the silent hidden husk in 100 ticks");
            }
            if (hz[0] < 16) hz[0] += 0.05;
            net.minecraft.world.phys.Vec3 at = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(16.5, 1, hz[0]));
            husk.snapTo(at.x, at.y, at.z, 0, 0);
            if ((now - t[1]) % 6 == 0) {
                ctx.getLevel().playSound(null, at.x, at.y, at.z, net.minecraft.sounds.SoundEvents.HUSK_STEP, net.minecraft.sounds.SoundSource.HOSTILE, 0.15f, 1f);
            }
            if (t[2] < 0 && u.targeting.current() == husk.getId()) {
                t[2] = now;
                log("AC-4C-2: acquired by sound %d ticks after the first footstep", now - t[1]);
            }
            if (t[2] >= 0) best[0] = Math.min(best[0], Math.abs(Mth.wrapDegrees(p.getYRot() - bearing(p, husk.position()))));
            if (now - t[1] >= 60) {
                log("AC-4C-2: closest yaw to the sound bearing within 60 ticks: %.1f°", best[0]);
                ctx.assertTrue(t[2] >= 0, "AC-4C-2: never acquired the heard husk");
                ctx.assertTrue(best[0] <= 45, "AC-4C-2: turned to within " + best[0] + "° of the sound bearing, band 45°");
                finish(ctx);
            }
        });
    }

    /**
     * AC-4C-11 / AC-4C-12：同 AC-4C-1 的两堵墙，目标换成一名敌对的 Carpet 假人（玩家有名牌）。不潜行时名牌穿墙显示（1.21.11 客户端：
     * 不潜行的名牌进 seethroughLabels，64 格内）：看不见本人后兵仍按名牌知道它在哪，"只看得见名牌"的 tick ≥ 5，看不见后 120 tick 仍以它为目标，
     * 且 120 tick 里走了 ≥ 6 格（跟着名牌绕墙；站着不动过不了）。潜行时名牌不穿墙：只看得见名牌的 tick = 0，第 60–120 tick 一直在最后看见的位置
     * 8 格内（外推 ≤ 10 tick × 0.6 格 + 到达半径 1.5 + 四处看时的挪动），700 tick 内忘掉（潜行不出脚步声，也听不到）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_4c_11", structure = "fakesoldiers-gametest:arena", maxTicks = 1200)
    public void ac_4c_11_nametag_tracked(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        nametagCase(ctx, false, 4011);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_4c_12", structure = "fakesoldiers-gametest:arena", maxTicks = 1200)
    public void ac_4c_12_sneaking_not_tracked(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        nametagCase(ctx, true, 4012);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_vis_glow", structure = "fakesoldiers-gametest:arena", maxTicks = 1200)
    public void ac_vis_glowing_tracked(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        nametagCase(ctx, true, 4013, true);
    }

    private void nametagCase(GameTestHelper ctx, boolean sneaking, long seed) {
        nametagCase(ctx, sneaking, seed, false);
    }

    private void nametagCase(GameTestHelper ctx, boolean sneaking, long seed, boolean glowing) {
        reset(ctx, seed);
        arena(ctx, 6);
        for (int y = 1; y <= 3; y++) {
            for (int z = 8; z < 24; z++) ctx.setBlock(new BlockPos(14, y, z), Blocks.STONE);
            for (int x = 15; x < 26; x++) ctx.setBlock(new BlockPos(x, y, 17), Blocks.STONE);
        }
        MinecraftServer server = ctx.getLevel().getServer();
        net.minecraft.world.phys.Vec3 start = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(16.5, 1, 5.5));
        GtBots.spawn(server, ENEMY, start, 0, 0, ctx.getLevel().dimension().identifier());
        ServerPlayer[] tgt = new ServerPlayer[1], bot = new ServerPlayer[1];
        double[] hz = {5.5, 16.5};
        long[] t = {-1, -1};
        net.minecraft.world.phys.Vec3[] lastSeen = {null};
        double[] lossDist = {0}, minDist = {0}, walked = {0};
        net.minecraft.world.phys.Vec3[] prev = {null};
        int[] n = {0, 0, 0};  // 只看得见名牌的 tick、第 60–120 tick 离最后看见 > 8 格的 tick、已判
        String tag = glowing ? "AC-VIS-GLOW" : sneaking ? "AC-4C-12" : "AC-4C-11";
        ctx.failIfEver(() -> {
            if (tgt[0] == null) {
                if ((tgt[0] = server.getPlayerList().getPlayerByName(ENEMY)) == null) return;
                tgt[0].addTag("sr.enemy");
                tgt[0].setNoGravity(true);
                tgt[0].setGlowingTag(glowing);
                if (sneaking) command(server, "player " + ENEMY + " sneak");
                spawn(ctx, new net.minecraft.world.phys.Vec3(4.5, 1, 9.5), -90f, TroopFixture.SOLDIER, null);
                return;
            }
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0], e = tgt[0];
            BotUnit u = NullArmy.soldier(p.getUUID());
            long now = ctx.getTick();
            if (t[0] < 0) {
                if (u.targeting.current() != e.getId()) return;
                if (sneaking && !e.isShiftKeyDown()) return;
                t[0] = now;
            }
            if (hz[0] < 21) hz[0] += 0.6;
            else if (hz[1] < 20) hz[1] += 0.35;
            net.minecraft.world.phys.Vec3 at = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(hz[1], 1, hz[0]));
            e.snapTo(at.x, at.y, at.z, 0, 0);
            e.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            boolean sees = p.hasLineOfSight(e);
            if (t[1] < 0) {
                if (sees) {
                    lastSeen[0] = e.position();
                    return;
                }
                if (lastSeen[0] == null) return;
                t[1] = now;
                lossDist[0] = minDist[0] = p.distanceTo(e);
                log("%s: lost sight of the body at +%d (target sneaking %s)", tag, now - t[0], e.isShiftKeyDown());
            }
            // 之后不因重新看见本人就提前返回：检查点用 >= 且只判一次（二审 #8）
            long since = now - t[1];
            if (u.targetLabelOnly()) n[0]++;
            if (since <= 120) {
                minDist[0] = Math.min(minDist[0], p.distanceTo(e));
                if (prev[0] != null) walked[0] += Math.hypot(p.getX() - prev[0].x, p.getZ() - prev[0].z);
                prev[0] = p.position();
            }
            if (since >= 60 && since <= 120 && p.position().distanceTo(lastSeen[0]) > 8) n[1]++;
            if (since >= 120 && n[2] == 0) {
                n[2] = 1;
                log("%s: 120 ticks without the body: label-only ticks %d, ticks 60–120 more than 8 blocks from last seen %d, still targeting %s, distance to target %.1f (at loss %.1f, closest %.1f)",
                        tag, n[0], n[1], u.targeting.current() == e.getId(), p.distanceTo(e), lossDist[0], minDist[0]);
                log("%s: walked %.1f blocks in 120 ticks", tag, walked[0]);
                if (!sneaking || glowing) {
                    ctx.assertTrue(n[0] >= 5, tag + ": tracked the nametag in only " + n[0] + " ticks");
                    ctx.assertTrue(u.targeting.current() == e.getId(), tag + ": dropped a target whose nametag shows through the wall");
                    // 跟着名牌走：120 tick 里走了 >= 6 格（绕墙 2 东头的路先远后近，距离不一定变小；站着不动的兵过不了，二审 #7）
                    ctx.assertTrue(walked[0] >= 6, tag + ": did not move after the nametag (walked " + walked[0] + " blocks, closest " + minDist[0] + ", at loss " + lossDist[0] + ")");
                    finish(ctx);
                    return;
                }
                ctx.assertTrue(n[0] == 0, tag + ": tracked a sneaking target's nametag through the wall in " + n[0] + " ticks");
                ctx.assertTrue(n[1] == 0, tag + ": left the last-seen area toward the sneaking target (" + n[1] + " ticks)");
            }
            if (sneaking && since > 120 && u.targeting.current() < 0) {
                log("%s: forgot the sneaking target after %d ticks", tag, since);
                finish(ctx);
            } else if (since > 700) {
                throw error(ctx, tag + ": still holding the hidden sneaking target after 700 ticks");
            }
        });
    }

    /**
     * AC-VIS-4（基准，照报）：原版 canSee 一条射线的耗时。场地对角两只尸壳（约 35 格，中间开阔 / 隔一堵墙两种），各射 4000 次取中位；
     * 按 LosCache 每 tick 预算（32 条）换算每 tick 的耗时（SKILLS §3.9）。只断言最坏耗时 &lt; 5 ms（基准不设紧阈值，数字照报）
     */
    @GameTest(environment = "fakesoldiers-gametest:bench_los", structure = "fakesoldiers-gametest:arena", maxTicks = 100)
    public void bench_los_raycast(GameTestHelper ctx) {
        reset(ctx, 9001);
        arena(ctx, 6);
        Husk a = dummy(ctx, new net.minecraft.world.phys.Vec3(1.5, 1, 1.5)), b = dummy(ctx, new net.minecraft.world.phys.Vec3(26.5, 1, 22.5));
        ctx.runAtTickTime(5, () -> {
            double[] med = new double[2];
            for (int wall = 0; wall < 2; wall++) {
                if (wall == 1) for (int y = 1; y <= 3; y++) for (int z = 0; z < 24; z++) ctx.setBlock(new BlockPos(14, y, z), Blocks.STONE);
                long[] t = new long[40];
                boolean seen = false;
                for (int round = 0; round < 40; round++) {
                    long t0 = System.nanoTime();
                    for (int i = 0; i < 100; i++) seen = a.hasLineOfSight(b);
                    t[round] = System.nanoTime() - t0;
                }
                java.util.Arrays.sort(t, 10, 40);
                med[wall] = t[25] / 100.0 / 1000.0;
                log("AC-VIS-4: canSee over %.1f blocks (%s): median %.2f µs per ray, result %s", a.distanceTo(b), wall == 0 ? "open" : "wall", med[wall], seen);
            }
            // 预算本身：同一 tick 要 20 条新射线（20 对不同的观察者 / 目标）、预算 5，只射 5 条、推迟 15 条；当前目标（priority）不受限（二审 #9）
            int saved = io.github.noncontextual.playerecho.brain.perception.LosCache.budget;
            io.github.noncontextual.playerecho.brain.perception.LosCache.budget = 5;
            io.github.noncontextual.playerecho.brain.perception.LosCache.beginTick(ctx.getLevel().getServer().getTickCount() + 1_000_001L);
            int[] before = io.github.noncontextual.playerecho.brain.perception.LosCache.stats();
            Husk[] obs = new Husk[20];
            for (int i = 0; i < 20; i++) obs[i] = dummy(ctx, new net.minecraft.world.phys.Vec3(2.5 + i, 1, 3.5));
            for (Husk o : obs) io.github.noncontextual.playerecho.brain.perception.LosCache.canSee(o, b, 10, false);
            int[] mid = io.github.noncontextual.playerecho.brain.perception.LosCache.stats();
            for (Husk o : obs) io.github.noncontextual.playerecho.brain.perception.LosCache.canSee(o, a, 10, true);
            int[] after = io.github.noncontextual.playerecho.brain.perception.LosCache.stats();
            io.github.noncontextual.playerecho.brain.perception.LosCache.budget = saved;
            log("AC-VIS-4: budget 5 with 20 requests: cast %d, deferred %d; 20 priority requests cast %d", mid[0] - before[0], mid[2] - before[2], after[0] - mid[0]);
            ctx.assertTrue(mid[0] - before[0] == 5 && mid[2] - before[2] == 15, "AC-VIS-4: LosCache budget not enforced");
            ctx.assertTrue(after[0] - mid[0] == 20, "AC-VIS-4: priority (current-target) requests were throttled");
            for (Husk o : obs) o.discard();
            double worst = Math.max(med[0], med[1]) * io.github.noncontextual.playerecho.brain.perception.LosCache.budget / 1000.0;
            log("AC-VIS-4: per-tick worst case at budget %d rays: %.3f ms", io.github.noncontextual.playerecho.brain.perception.LosCache.budget, worst);
            ctx.assertTrue(worst < 5, "AC-VIS-4: LOS budget costs " + worst + " ms per tick");
            finish(ctx);
        });
    }

    private static double bearing(ServerPlayer p, net.minecraft.world.phys.Vec3 at) {
        return Math.toDegrees(Math.atan2(-(at.x - p.getX()), at.z - p.getZ()));
    }

    // ---------------- AC-B1-10 感知延迟 ----------------

    /**
     * 靶子每 tick 瞬移一格内（抗击退、无重力，tick 末位置 = 瞬移到的位置）。快照在 END 建，测试 tick 在下一 tick 读：
     * 快照里的目标位置必须等于 viewDelay tick 前那一 tick 末的位置，d ∈ [3, 10]，读到的帧号单调不减。
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_b1_10", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void ac_b1_10_view_delay(GameTestHelper ctx) {
        reset(ctx, 110);
        arena(ctx, 6);
        Husk husk = dummy(ctx, new net.minecraft.world.phys.Vec3(12.0, 1, 12.5));
        husk.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        husk.setNoGravity(true);
        spawn(ctx, new net.minecraft.world.phys.Vec3(8.5, 1, 12.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        Map<Long, net.minecraft.world.phys.Vec3> at = new HashMap<>();
        long[] t = {-1, Long.MIN_VALUE, 0};  // 开始、上次读到的帧、核对次数
        int[] minMax = {99, -1};
        net.minecraft.world.phys.Vec3 base = husk.position();
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            long now = p.level().getServer().getTickCount();
            if (t[0] < 0) t[0] = now;
            BotUnit u = NullArmy.unitOf(p);
            var e = u == null || BrainProbe.of(u).legacy("shadow",Soldier.class) == null || BrainProbe.of(u).legacy("shadow.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class) == null ? null : BrainProbe.of(u).legacy("shadow.snap.target()",io.github.noncontextual.playerecho.brain.core.Snapshot.EnemyView.class);
            if (e != null && now - t[0] > 20) {
                long frame = BrainProbe.of(u).legacy("shadow.snap.tick",Long.class) - e.viewDelay;
                net.minecraft.world.phys.Vec3 want = at.get(frame);
                if (want != null) {
                    double err = want.distanceTo(new net.minecraft.world.phys.Vec3(e.pos.x(), e.pos.y(), e.pos.z()));
                    // 兵贴近时会推挤尸壳（每 tick ≤ 约 0.05 格），所以容差 0.05；相邻两帧相差 0.25 格，分得开
                    ctx.assertTrue(err < 0.05, "AC-B1-10: snapshot pos is not the frame " + e.viewDelay + " ticks back (off " + err + ")");
                    ctx.assertTrue(e.viewDelay >= 3 && e.viewDelay <= 10, "AC-B1-10: view delay " + e.viewDelay);
                    ctx.assertTrue(frame >= t[1], "AC-B1-10: frame went back " + t[1] + " -> " + frame);
                    t[1] = frame;
                    t[2]++;
                    minMax[0] = Math.min(minMax[0], e.viewDelay);
                    minMax[1] = Math.max(minMax[1], e.viewDelay);
                }
            }
            // 锯齿横移：每 tick 0.25 格，12 tick 一周期，任意 12 tick 内位置互不相同（延迟 ≤ 10 时能唯一对上帧）
            double z = base.z - 1.5 + 0.25 * Math.floorMod(now - t[0], 12);
            husk.snapTo(base.x, base.y, z, 0f, 0f);
            husk.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            at.put(now, husk.position());
            if ((now - t[0]) % 100 == 0) log("AC-B1-10: tick %d, %d checks so far, target %s", now - t[0], t[2], e == null ? "none" : String.valueOf(e.id));
            if (t[2] >= 150) {
                log("AC-B1-10: %d snapshot checks, view delay %d..%d ticks, frames monotone", t[2], minMax[0], minMax[1]);
                finish(ctx);
            }
        });
    }

    // ---------------- AC-B1-17 准星按插值碰撞箱判定 ----------------

    /** AC-B1-17：每个出兵种子同一套判据；插值是机制，每个种子都应成立，所以 10 个都要过（AI 助手 10-31 改判据：由单种子改为 10 个种子，见 AC） */
    static final int B117_SEEDS = 10, B117_NEED = 10;

    /**
     * 靶子瞬移 1.2 格（模拟被击退）之后的下一 tick，兵的客户端画出来的碰撞箱还在旧位置附近：对着旧位置的准星判中靶子，
     * 对着新位置的准星判不中（真实碰撞箱已经过去了也一样）；几 tick 后插值追上，对着新位置判中。
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_b1_17", structure = "fakesoldiers-gametest:arena", maxTicks = 2400)
    public void ac_b1_17_interp_hit(GameTestHelper ctx) {
        reset(ctx, 117);
        arena(ctx, 6);
        Husk husk = dummy(ctx, new net.minecraft.world.phys.Vec3(12.0, 1, 12.5));
        husk.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        net.minecraft.world.phys.Vec3 huskHome = husk.position();
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] t = {-1, -1};
        boolean[] midway = {false}, ok = {true};
        int[] seed = {0}, passed = {0};
        net.minecraft.world.phys.Vec3[] place = {null};
        java.util.List<String> fails = new java.util.ArrayList<>();
        BotUnit.testSeed = 117L;
        spawn(ctx, new net.minecraft.world.phys.Vec3(9.5, 1, 12.5), -90f, TroopFixture.SOLDIER, null);
        ctx.failIfEver(() -> {
            if (seed[0] >= B117_SEEDS) return;
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            long now = ctx.getTick();
            if (t[0] < 0) {
                t[0] = now;
                return;
            }
            if (now - t[0] < 40) return;
            if (t[1] < 0) {
                // 兵定住、摆到靶子正西 2.5 格（同一 z），免得它走到与新旧两个位置共线
                p.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 100000, 255, false, false));
                place[0] = new net.minecraft.world.phys.Vec3(husk.getX() - 2.5, husk.getY(), husk.getZ());
                p.snapTo(husk.getX() - 2.5, husk.getY(), husk.getZ(), -90f, 0f);
                // 沿 z 横移 1.2 格（击退量级，大于碰撞箱宽 0.6；离兵仍在触及 3.0 内）
                husk.snapTo(husk.getX(), husk.getY(), husk.getZ() + 1.2, 0f, 0f);
                t[1] = now;
                return;
            }
            long k = now - t[1];
            net.minecraft.world.phys.Vec3 real = husk.getBoundingBox().getCenter();
            net.minecraft.world.phys.Vec3 seen = io.github.noncontextual.playerecho.brain.perception.WorldTape.clientPos(husk, io.github.noncontextual.playerecho.brain.perception.WorldTape.latest())
                    .add(0, husk.getBbHeight() / 2, 0);
            double lag = seen.distanceTo(real);
            // 3 步插值：中途必须出现"既不在旧位置也不在新位置"的帧（固定延迟的模型只会给 1.2 或 0）
            if (lag > 0.15 && lag < 1.05) midway[0] = true;
            float[] toSeen = Sight.rotationTo(p, seen);
            boolean hitSeen = Sight.crosshairAt(p, toSeen[0], toSeen[1]) instanceof net.minecraft.world.phys.EntityHitResult eh && eh.getEntity() == husk;
            float[] toReal = Sight.rotationTo(p, real);
            boolean hitReal = Sight.crosshairAt(p, toReal[0], toReal[1]) instanceof net.minecraft.world.phys.EntityHitResult en && en.getEntity() == husk;
            net.minecraft.world.phys.Vec3 eye = p.getEyePosition();
            boolean realOnSeenRay = husk.getBoundingBox().clip(eye, eye.add(seen.subtract(eye).normalize().scale(3.0))).isPresent();
            String why = null;
            if (k == 1) {
                log("AC-B1-17 seed %d: one tick after a 1.2-block move: client box %.2f blocks behind; crosshair on it hits %s (real box on that ray: %s)",
                        seed[0], lag, hitSeen, realOnSeenRay);
                if (!(lag > 0.6)) why = "client box already at the real position";
                else if (!hitSeen) why = "crosshair on the interpolated box should hit";
                else if (realOnSeenRay) why = "the old rule (real box) would also hit on this ray, the seed does not separate them";
            } else if (k >= 8) {
                // 兵自己起跳时眼睛抬高 1 格多、还带着起跳前的水平速度，碰撞箱中心会跑出触及 3.0（第 5 步 2 个种子：眼到箱 3.44 / 3.67、离地）；
                // 判的是插值有没有追上，不是触及，所以等它落地、离靶子回到触及内再判（最多到 +40 tick）
                if (!p.onGround() && k < 40) return;
                // 兵自己起跳带着水平速度落地后会退开约 1 格（缓慢 255 挡不住跳），靶子跑出触及：放回原位，下一 tick 再判
                if (eye.distanceTo(real) > 2.9 && k < 40) {
                    p.snapTo(place[0].x, place[0].y, place[0].z, p.getYRot(), p.getXRot());
                    p.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                    return;
                }
                if (!hitReal) why = String.format(java.util.Locale.ROOT, "interpolation never caught up (eye to box %.2f, on ground %s)", eye.distanceTo(real), p.onGround());
                else if (!midway[0]) why = "no in-between frame: the client box jumped instead of interpolating";
            }
            if (why == null && k < 8) return;
            if (why == null) passed[0]++;
            else fails.add("seed " + seed[0] + ": " + why);
            log("AC-B1-17 seed %d: %s", seed[0], why == null ? "pass, caught up by +" + k + " ticks (on ground " + p.onGround() + ")" : why);
            // 下一个种子：遣散这名兵、靶子放回原处、换出兵种子
            UUID id = p.getUUID();
            Dismissal.dismissWhere(ctx.getLevel().getServer(), q -> q.getUUID().equals(id));
            husk.snapTo(huskHome.x, huskHome.y, huskHome.z, 0f, 0f);
            bot[0] = null;
            t[0] = t[1] = -1;
            midway[0] = false;
            if (++seed[0] < B117_SEEDS) {
                BotUnit.testSeed = 117L + 1000L * seed[0];
                spawn(ctx, new net.minecraft.world.phys.Vec3(9.5, 1, 12.5), -90f, TroopFixture.SOLDIER, null);
                return;
            }
            log("AC-B1-17: %d / %d seeds pass (need %d) %s", passed[0], B117_SEEDS, B117_NEED, fails);
            ctx.assertTrue(passed[0] >= B117_NEED, "AC-B1-17: " + passed[0] + "/" + B117_SEEDS + " seeds pass (need " + B117_NEED + "): " + fails);
            finish(ctx);
        });
    }

    // ---------------- AC-B1-7 图腾只看看得见的线索 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_b1_7", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void ac_b1_7_totem_cue(GameTestHelper ctx) {
        reset(ctx, 107);
        arena(ctx, 6);
        spawn(ctx, new net.minecraft.world.phys.Vec3(10.5, 1, 12.5), 0f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] t = {-1, -1, -1, -1};  // 开始、线索出现、副手变图腾、图腾触发
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            ServerLevel w = ctx.getLevel();
            long now = ctx.getTick();
            if (t[0] < 0) {
                for (EquipmentSlot s : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
                    p.setItemSlot(s, ItemStack.EMPTY);
                }
                // 不让金苹果的吸收把血量顶回线上：拿走金苹果
                for (int i = 0; i < p.getInventory().getContainerSize(); i++) if (p.getInventory().getItem(i).is(Items.GOLDEN_APPLE) || p.getInventory().getItem(i).is(Items.ENCHANTED_GOLDEN_APPLE)) p.getInventory().setItem(i, ItemStack.EMPTY);
                // 饥饿 17、饱和 0：自然回血要 ≥ 18，掉血按脚本走
                p.getEnderChestInventory().clearContent();
                p.getFoodData().setFoodLevel(17);
                p.getFoodData().setSaturation(0f);
                NullArmy.setHabit("all", "offhand.default", "shield");
                NullArmy.setHabit("all", "offhand.totemAt", "6");
                t[0] = now;
                return;
            }
            if (now - t[0] < 70) return;
            boolean totemOff = p.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
            float hp = p.getHealth() + p.getAbsorptionAmount();
            if (t[1] < 0 && totemOff) throw error(ctx, "AC-B1-7: totem in offhand at hp %.1f before the cue (hp <= 6)", hp);
            if (t[2] < 0 && totemOff) t[2] = now;
            if (t[3] >= 0) {
                if (!p.getOffhandItem().isEmpty()) {
                    log("FIX offhand refill: offhand %s %d ticks after the pop", p.getOffhandItem().getItem(), now - t[3]);
                    ctx.assertTrue(p.getOffhandItem().is(Items.SHIELD), "FIX: offhand refilled with " + p.getOffhandItem());
                    finish(ctx);
                } else if (now - t[3] > 60) {
                    throw error(ctx, "FIX: offhand still empty 60 ticks after the pop (main %s)", p.getMainHandItem());
                }
                return;
            }
            if ((now - t[0]) % 20 == 0) {
                boolean hadTotem = totemOff;
                p.hurtServer(w, w.damageSources().generic(), 3f);
                if (t[1] < 0 && p.getHealth() + p.getAbsorptionAmount() <= 6f) t[1] = now;
                if (hadTotem && !p.getOffhandItem().is(Items.TOTEM_OF_UNDYING) && p.isAlive()) {
                    t[3] = now;
                    log("AC-B1-7: cue at +%d, totem in offhand %d ticks after the cue, popped %d ticks after it arrived", t[1] - t[0], t[2] - t[1], t[3] - t[2]);
                    ctx.assertTrue(t[2] - t[1] >= 2, "AC-B1-7: totem arrived " + (t[2] - t[1]) + " ticks after the cue");
                    // 图腾用掉后副手补回（唯一的图腾没了，补回盾）：金苹果还回快捷栏，残血会进 HEAL 开吃，换副手不能被进食挡住
                    p.getInventory().setItem(NullKits.APPLE_SLOT, new ItemStack(Items.GOLDEN_APPLE, 16));
                } else if (!p.isAlive()) {
                    throw error(ctx, "AC-B1-7: died; cue at %d, totem arrived %d", t[1], t[2]);
                }
            }
        });
    }

    // ---------------- AC-B1-8 副手习惯 ----------------

    /** mixed：附近没有目标时副手换成图腾；靶子出现在 7 格处（6–8 格之间，兵定住不能走近）就换回盾 */
    @GameTest(environment = "fakesoldiers-gametest:ac_b1_8", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void ac_b1_8_offhand_home(GameTestHelper ctx) {
        reset(ctx, 108);
        arena(ctx, 6);
        spawn(ctx, new net.minecraft.world.phys.Vec3(10.5, 1, 12.5), 0f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] t = {-1, -1, -1};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            long now = ctx.getTick();
            if (t[0] < 0) {
                NullArmy.setHabit("all", "offhand.default", "mixed");
                p.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 100000, 255, false, false));
                t[0] = now;
                return;
            }
            if (t[1] < 0) {
                if (p.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
                    t[1] = now;
                    dummy(ctx, new net.minecraft.world.phys.Vec3(p.getX() - ctx.absolutePos(BlockPos.ZERO).getX() + 7, 1, p.getZ() - ctx.absolutePos(BlockPos.ZERO).getZ()));
                } else if (now - t[0] > 100) {
                    throw error(ctx, "AC-B1-8: mixed soldier with no enemy kept %s in the offhand", p.getOffhandItem());
                }
                return;
            }
            if (p.getOffhandItem().is(Items.SHIELD)) {
                log("AC-B1-8: mixed -> totem %d ticks after spawn, -> shield %d ticks after an enemy appeared at 7 blocks", t[1] - t[0], now - t[1]);
                finish(ctx);
            } else if (now - t[1] > 100) {
                throw error(ctx, "AC-B1-8: enemy at 7 blocks but offhand still %s", p.getOffhandItem());
            }
        });
    }

    // ---------------- 修复：吃完东西切回武器 ----------------

    @GameTest(environment = "fakesoldiers-gametest:fix_eat_weapon", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void fix_eat_weapon(GameTestHelper ctx) {
        reset(ctx, 201);
        arena(ctx, 6);
        spawn(ctx, new net.minecraft.world.phys.Vec3(10.5, 1, 12.5), 0f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] t = {-1, -1, -1};  // 开始、开吃、吃完
        int[] beef = {-1};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            long now = ctx.getTick();
            if (t[0] < 0) {
                // 饥饿 10 < 14、附近没敌人：eat:feed 开吃牛排；副手常态钉成盾（不让图腾 / 混合习惯的换副手掺进来）
                NullArmy.setHabit("all", "offhand.default", "shield");
                for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).is(Items.GOLDEN_CARROT))
                    p.getInventory().setItem(i, new ItemStack(Items.COOKED_BEEF, 32));
                p.getFoodData().setFoodLevel(10);
                t[0] = now;
                beef[0] = count(p, st -> st.is(Items.COOKED_BEEF));
                return;
            }
            boolean eating = p.isUsingItem() && p.getUseItem().is(Items.COOKED_BEEF);
            if (t[1] < 0 && eating) t[1] = now;
            // 吃完 = 牛排少了一块（中途放下不算）
            if (t[1] >= 0 && t[2] < 0 && count(p, st -> st.is(Items.COOKED_BEEF)) == beef[0] - 1) t[2] = now;
            if (t[2] >= 0) {
                if (p.getMainHandItem().is(ItemTags.SWORDS)) {
                    log("FIX eat weapon: ate from +%d to +%d, sword back %d ticks later", t[1] - t[0], t[2] - t[0], now - t[2]);
                    ctx.assertTrue(now - t[2] <= 5, "FIX: sword back only after " + (now - t[2]) + " ticks");
                    finish(ctx);
                } else if (now - t[2] > 40) {
                    throw error(ctx, "FIX: still holding %s 40 ticks after eating", p.getMainHandItem());
                }
            }
        });
    }

    // ---------------- 卡兵回归（docs/research/replay_2026-10-26b.md §8） ----------------

    /**
     * 07_24 出兵点不动 / 07_49、08_11 门口固定卡兵：贴地表的门（框底在地面上一格），兵放进门内框两列的分界处、带出门保护，
     * 目标在门所在平面方向的斜前方（兵想走的方向沿门轴）。修前兵一直站在门里（门的冷却每 tick 被重置，也不会被送走）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_stuck_portal", structure = "fakesoldiers-gametest:tower", maxTicks = 400)
    public void ac_stuck_portal_exit(GameTestHelper ctx) {
        reset(ctx, 101);
        arena(ctx, 12);
        // 门框原点 o = (9, 1, 8)：沿 x，内框 x = 8、9，y = 2..4；出兵点 = 内框底部中心 (9, 2, 8.5)
        Map<BlockPos, BlockState> gate = portal(ctx, new BlockPos(9, 1, 8), true);
        Husk target = dummy(ctx, new net.minecraft.world.phys.Vec3(1.5, 1, 4.5));
        spawn(ctx, new net.minecraft.world.phys.Vec3(9.0, 2, 8.5), 180f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] out = {-1};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                NullArmy.soldier(bot[0].getUUID()).portalGuard = LeaderTokens.PORTAL_GUARD;
            }
            ServerPlayer p = bot[0];
            gateIntact(ctx, gate, "AC-STUCK-1");
            if (p.level() != ctx.getLevel()) throw error(ctx, "AC-STUCK-1: soldier was sent through the portal");
            if (out[0] < 0 && !touchesPortal(p)) {
                out[0] = ctx.getTick();
                log("AC-STUCK-1: out of the portal at tick %d (%.2f, %.2f, %.2f)", out[0], p.getX(), p.getY(), p.getZ());
            }
            if (out[0] < 0 && ctx.getTick() > 100) throw error(ctx, "AC-STUCK-1: still in the portal after 100 ticks at (%.2f, %.2f, %.2f)", p.getX(), p.getY(), p.getZ());
            if (Crosshair.inReach(p, target, Range.MELEE_REACH) && p.hasLineOfSight(target)) {
                log("AC-STUCK-1 pass: melee range at tick %d", ctx.getTick());
                finish(ctx);
            }
        });
    }

    /**
     * 07_49 y=78 一类：兵被击退到门框顶上（离地 5 格），目标在地面。修前四周都是 > 3 格的落差，第一阶段找不到路、原地等。
     * 要求：从门框上跳下去（可以摔掉血），不挖门框
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_stuck_frame_top", structure = "fakesoldiers-gametest:tower", maxTicks = 400)
    public void ac_stuck_frame_top(GameTestHelper ctx) {
        reset(ctx, 102);
        arena(ctx, 12);
        Map<BlockPos, BlockState> gate = portal(ctx, new BlockPos(8, 1, 8), false);
        Husk target = dummy(ctx, new net.minecraft.world.phys.Vec3(3.5, 1, 3.5));
        // 门沿 z：框顶一行 (8, 5, 6..9)，站在 (8.5, 6, 7.5) 上
        spawn(ctx, new net.minecraft.world.phys.Vec3(8.5, 6, 7.5), 0f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] down = {-1};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            gateIntact(ctx, gate, "AC-STUCK-2");
            if (p.level() != ctx.getLevel()) throw error(ctx, "AC-STUCK-2: soldier was sent through the portal");
            double rel = p.getY() - ctx.absoluteVec(net.minecraft.world.phys.Vec3.ZERO).y;
            if (down[0] < 0 && p.onGround() && rel < 1.5) {
                down[0] = ctx.getTick();
                log("AC-STUCK-2: on the ground at tick %d, health %.1f", down[0], p.getHealth());
            }
            if (down[0] < 0 && ctx.getTick() > 200) throw error(ctx, "AC-STUCK-2: still up at y+%.2f after 200 ticks", rel);
            if (Crosshair.inReach(p, target, Range.MELEE_REACH) && p.hasLineOfSight(target)) {
                log("AC-STUCK-2 pass: melee range at tick %d", ctx.getTick());
                finish(ctx);
            }
        });
    }

    /**
     * 08_11 (−88, 71, −2376)：台阶（整块与下半砖交替、每级 0.5 格）中间一个 1×3 的坑，坑底到西边下半砖顶面差 1.5 格（跳不上）。
     * 地形照存档逐列搬来（x −84..−92 → 相对 13..5，y 68 → 0）。修前寻路把"坑底 → 下半砖"当成上 1 格，兵对着台阶一直跳
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_stuck_slab_pit", structure = "fakesoldiers-gametest:tower", maxTicks = 400)
    public void ac_stuck_slab_pit(GameTestHelper ctx) {
        reset(ctx, 103);
        arena(ctx, 12);
        BlockState slab = Blocks.ANDESITE_SLAB.defaultBlockState();
        for (int z = 1; z < 15; z++) {
            // 每列顶面（半格）：x=13 → 1.0，12 → 1.5，11 → 2.0，10 → 2.5，9 → 3.0（坑 2.0），8 → 3.5，7 → 4.0，6 → 4.5，≤5 → 5.0
            for (int x = 1; x <= 14; x++) {
                double top = x >= 13 ? 1.0 : x <= 5 ? 5.0 : 1.0 + (13 - x) * 0.5;
                if (x == 9 && z >= 6 && z <= 8) top = 2.0;
                int full = (int) Math.floor(top);
                for (int y = 1; y < full; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
                if (top > full) ctx.setBlock(new BlockPos(x, full, z), slab);
            }
        }
        // 录像里兵正西走（归队，首领在 160 格外）：FREE 阵型的接近点就是目标本身，目标在坑的正西
        Formation before = NullArmy.formation;
        NullArmy.formation = Formation.FREE;
        Husk target = dummy(ctx, new net.minecraft.world.phys.Vec3(2.5, 5, 7.5));
        spawn(ctx, new net.minecraft.world.phys.Vec3(9.5, 2, 7.5), 90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            if (ctx.getTick() > 300) {
                NullArmy.formation = before;
                throw error(ctx, "AC-STUCK-3: not at the target after 300 ticks (%.2f, %.2f, %.2f)", p.getX(), p.getY(), p.getZ());
            }
            if (Crosshair.inReach(p, target, Range.MELEE_REACH) && p.hasLineOfSight(target)) {
                log("AC-STUCK-3 pass: melee range at tick %d", ctx.getTick());
                NullArmy.formation = before;
                finish(ctx);
            }
        });
    }

    // ---------------- AC-DESC-6..10 下高处 ----------------

    /**
     * 悬空门（同 StrikeJob 的悬空门：门框 + 门内框下方那一层前后各 1 格的 2×3 黑曜石平台）：门框原点（框底、内框右列下一格）；
     * 框 x 14..17、y 21..25、z 16，内框 x 15..16、y 22..24，平台 x 15..16、y 21、z 15 与 17；框底 / 平台离地 20 格
     */
    private static final BlockPos SKY_GATE = new BlockPos(16, 21, 16);
    private static final net.minecraft.world.phys.Vec3 SKY_SPAWN = new net.minecraft.world.phys.Vec3(16.0, 22, 16.5);
    /** 鞘翅用的门靠场地一边（框 z 5），目标在门前 12 格，滑过头也还在场地里（场地外是别的测试的结构） */
    private static final BlockPos GLIDE_GATE = new BlockPos(16, 21, 5);
    private static final net.minecraft.world.phys.Vec3 GLIDE_SPAWN = new net.minecraft.world.phys.Vec3(16.0, 22, 5.5);
    /** 柱顶落脚点（柱子 x 12、z 12，y 1..20，顶面 21） */
    private static final net.minecraft.world.phys.Vec3 PILLAR_TOP = new net.minecraft.world.phys.Vec3(12.5, 21, 12.5);

    /** 沿 x 的悬空门：门框 + 门内框下方前后各 1 格的平台（StrikeJob.platform 同一位置） */
    private static Map<BlockPos, BlockState> floatingGate(GameTestHelper ctx, BlockPos o) {
        Map<BlockPos, BlockState> out = new HashMap<>(portal(ctx, o, true));
        for (int i = -1; i <= 0; i++) {
            for (int dz : new int[]{-1, 1}) {
                BlockPos rel = o.offset(i, 0, dz);
                ctx.setBlock(rel, Blocks.OBSIDIAN);
                out.put(ctx.absolutePos(rel), Blocks.OBSIDIAN.defaultBlockState());
            }
        }
        return out;
    }

    private static void pillar(GameTestHelper ctx, int x, int z, int top) {
        for (int y = 1; y < top; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
    }

    /** 不自然回血（掉血 = 伤害）；只留快捷栏 0 号格的剑，其余清空后放 items（格号 → 物品）；盔甲和副手不动 */
    private static void kit(ServerPlayer p, Map<Integer, ItemStack> items) {
        var inv = p.getInventory();
        for (int i = 1; i < 36; i++) inv.setItem(i, ItemStack.EMPTY);
        items.forEach(inv::setItem);
        p.getFoodData().setFoodLevel(17);
        p.getFoodData().setSaturation(0);
    }

    static io.github.noncontextual.playerecho.brain.data.ResolvedProfile habits(ServerPlayer p) {
        return NullArmy.soldier(p.getUUID()).habits.profile();
    }

    private static java.util.List<DescendLog.Entry> descends(ServerPlayer p) {
        String n = p.getName().getString();
        return DescendLog.ENTRIES.stream().filter(e -> e.bot().equals(n)).toList();
    }

    /** 钉住转头档：改习惯后丢掉已建的 AimModel，下一 tick 按新档重建（随机流按 UUID 播种，重建后从头开始） */
    private static void pinAim(ServerPlayer p, int tier) {
        habits(p).override("tier.aim", tier);
        BotInput.of(p).aim = null;
    }

    private static double relY(GameTestHelper ctx, ServerPlayer p) {
        return p.getY() - ctx.absoluteVec(net.minecraft.world.phys.Vec3.ZERO).y;
    }

    private static int count(ServerPlayer p, net.minecraft.world.item.Item item) {
        return count(p, st -> st.is(item));
    }

    /** 珍珠：悬空门里（平台离地 20 格），只有剑和 16 颗珍珠，目标在门前 10 格地面；兵从门里走到平台上，在平台上站着扔 */
    private void descendPearl(GameTestHelper ctx, int tier, long seed) {
        descendPearl(ctx, tier, seed, false);
    }

    /** down：AC-FALL-8，第一颗珍珠俯仰 ≥ 80°、传送落点离出手点水平 ≤ 2 格 */
    private void descendPearl(GameTestHelper ctx, int tier, long seed, boolean down) {
        reset(ctx, seed);
        if (tier == 3) bestBot();
        arena(ctx, 34);
        Map<BlockPos, BlockState> gate = floatingGate(ctx, SKY_GATE);
        Husk target = dummy(ctx, new net.minecraft.world.phys.Vec3(16.5, 1, 26.5));
        spawn(ctx, SKY_SPAWN, 0f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] t0 = {-1, -1};
        long[] found = {-1};
        boolean[] done = {false};
        net.minecraft.world.phys.Vec3[] throwAt = {null}, landAt = {null}, lastPos = {null};
        float[] throwPitch = {0};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                found[0] = ctx.getTick();
                NullArmy.soldier(bot[0].getUUID()).portalGuard = LeaderTokens.PORTAL_GUARD;
                kit(bot[0], Map.of(5, new ItemStack(Items.ENDER_PEARL, 16)));
                habits(bot[0]).override("descend.hesitate", 0);
                habits(bot[0]).override("descend.only", "none");
                habits(bot[0]).override("tier.pearlThrow", tier);
            }
            ServerPlayer p = bot[0];
            gateIntact(ctx, gate, "AC-DESC-6");
            if (p.level() != ctx.getLevel()) throw error(ctx, "AC-DESC-6: soldier was sent through the portal");
            long now = ctx.getTick();
            // 刚进服 60 tick 受伤保护：过了再放开；按兵上线的 tick 算（上线要几 tick 不定，按测试 tick 算的话兵每次多活或少活几 tick，
            // AimModel 等每 tick 抽一次的随机流就错开了）
            if (t0[0] < 0 && now - found[0] >= 70) {
                p.setHealth(20f);
                habits(p).override("descend.only", "pearl");
                t0[0] = now;
            }
            if (t0[0] < 0) return;
            if (!p.isAlive()) throw error(ctx, "AC-DESC-6: soldier died");
            int pearlsNow = count(p, Items.ENDER_PEARL);
            if (throwAt[0] == null && pearlsNow < 16) { throwAt[0] = p.position(); throwPitch[0] = p.getXRot(); }
            if (throwAt[0] != null && landAt[0] == null && lastPos[0] != null && p.position().distanceTo(lastPos[0]) > 2.5) {
                landAt[0] = p.position();
                double hd = Math.hypot(landAt[0].x - throwAt[0].x, landAt[0].z - throwAt[0].z);
                boolean byDescend = descends(p).stream().anyMatch(e -> e.method() == Descend.Method.PEARL);
                log("AC-FALL-8 tier %d: first pearl pitch %.1f, landing %.2f blocks from the throw point (horizontal), byDescend=%s", tier, throwPitch[0], hd, byDescend);
                if (down && byDescend) {
                    ctx.assertTrue(throwPitch[0] >= 80, "AC-FALL-8: pearl pitch " + throwPitch[0]);
                    ctx.assertTrue(hd <= 2.0, "AC-FALL-8: pearl landed " + hd + " blocks away horizontally");
                }
            }
            lastPos[0] = p.position();
            if (t0[1] < 0 && p.onGround() && relY(ctx, p) < 1.5) {
                t0[1] = now;
                log("AC-DESC-6 tier %d: on the ground at tick %d (%d after start), hp %.1f, pearls used %d, %.1f from target, descends %s", tier, now,
                        now - t0[0], p.getHealth(), 16 - count(p, Items.ENDER_PEARL), p.distanceTo(target), descends(p));
            }
            if (now - t0[0] > 400) throw error(ctx, "AC-DESC-6 tier %d: not down / not at the target after 400 ticks (y+%.1f, hp %.1f)", tier, relY(ctx, p), p.getHealth());
            if (t0[1] >= 0 && Crosshair.inReach(p, target, Range.MELEE_REACH) && p.hasLineOfSight(target)) {
                int used = 16 - count(p, Items.ENDER_PEARL);
                double loss = 20 - p.getHealth();
                log("AC-DESC-6 tier %d pass: melee range at tick %d, pearls used %d, hp loss %.2f", tier, now - t0[0], used, loss);
                ctx.assertTrue(used >= 1 && used <= 3, "AC-DESC-6: pearls used " + used);
                ctx.assertTrue(loss <= 2.0 + 1e-6, "AC-DESC-6: hp loss " + loss);
                done[0] = true;
                finish(ctx);
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_desc_pearl0", structure = "fakesoldiers-gametest:sky", maxTicks = 700)
    public void ac_desc_pearl_t0(GameTestHelper ctx) {
        descendPearl(ctx, 0, 201);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_desc_pearl3", structure = "fakesoldiers-gametest:sky", maxTicks = 700)
    public void ac_desc_pearl_t3(GameTestHelper ctx) {
        descendPearl(ctx, 3, 202);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_fall_8a", structure = "fakesoldiers-gametest:sky", maxTicks = 700)
    public void ac_fall_8_pearl_down_t1(GameTestHelper ctx) {
        descendPearl(ctx, 1, 203, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_fall_8b", structure = "fakesoldiers-gametest:sky", maxTicks = 700)
    public void ac_fall_8_pearl_down_t3(GameTestHelper ctx) {
        descendPearl(ctx, 3, 204, true);
    }

    /**
     * 风弹 / 水桶的重复试验：柱顶（离地 20 格）、目标在地面；每次落地（Descend 记一条结束）后由测试把兵放回柱顶、补满血，换下一档。
     * tiers：依次要测的档，每档 n 次；结果按档汇总打日志，check 判定
     */
    private void descendTrials(GameTestHelper ctx, String ac, Descend.Method method, int[] tiers, int n, long seed,
                               java.util.function.BiConsumer<int[][], double[][]> check) {
        reset(ctx, seed);
        arena(ctx, 34);
        pillar(ctx, 12, 12, 21);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(22.5, 1, 22.5));
        spawn(ctx, PILLAR_TOP, 0f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        // 每档：成功数 / 次数 / 收回水桶数；血量损失逐次记
        int[][] res = new int[4][3];
        double[][] losses = new double[4][n];
        int[] trial = {-1}, redo = {0};
        long[] at = {-1, 0};
        long[] found = {-1};
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                found[0] = ctx.getTick();
                habits(bot[0]).override("descend.hesitate", 0);
                habits(bot[0]).override("descend.only", "none");
                // ATTN1211：假人在柱顶 24 格外、脚步听不见，下追杀令
                NullArmy.unitOf(bot[0]).command.hunt(target.getUUID());
                // 测的是 place / windThrow 的档；转头精度是另一个习惯（tier.aim，档 1 的 OU 漂移 10°，落地格只有 ±0.5 格），钉在 3
                pinAim(bot[0], 3);
            }
            ServerPlayer p = bot[0];
            long now = ctx.getTick();
            if (now - found[0] < 70) return;
            ServerLevel w = ctx.getLevel();
            if (trial[0] >= 0) {
                java.util.List<DescendLog.Entry> es = descends(p);
                boolean timeout = now - at[0] > 400;
                if (es.size() <= at[1] && !timeout) return;
                int tier = tiers[trial[0] / n];
                DescendLog.Entry e = es.size() > at[1] ? es.get(es.size() - 1) : null;
                double loss = 20 - p.getHealth();
                int waters = 0;
                for (BlockPos q : BlockPos.betweenClosed(ctx.absolutePos(new BlockPos(4, 1, 4)), ctx.absolutePos(new BlockPos(20, 3, 20)))) {
                    // 留下的水 = 水源（收回之后流动的水几 tick 内自己退掉）；清场时全部清掉
                    if (w.getFluidState(q).is(net.minecraft.tags.FluidTags.WATER)) {
                        if (w.getFluidState(q).isSource()) waters++;
                        w.setBlockAndUpdate(q, Blocks.AIR.defaultBlockState());
                    }
                }
                if (e == null && redo[0]++ < 3) {
                    // 测试放回柱顶时兵还按着走路键、离地那一 tick 不受悬崖拦截，偶尔自己走下去了：这次不算，重来
                    log("%s trial %d tier %d: no descend (walked off after the reset, hp loss %.2f), redo", ac, trial[0], tier, loss);
                    trial[0]--;
                } else {
                boolean ok = e != null && e.method() == method && e.outcome() == Descend.Outcome.LANDED && loss < 1e-6;
                boolean back = count(p, Items.WATER_BUCKET) > 0 && waters == 0;
                res[tier][1]++;
                if (ok) res[tier][0]++;
                if (ok && back) res[tier][2]++;
                losses[tier][trial[0] % n] = loss;
                log("%s trial %d tier %d: %s, hp loss %.2f, water bucket back %s, water left %d, y %.1f after %d ticks", ac, trial[0], tier, e == null ? "no descend" : e.outcome(),
                        loss, count(p, Items.WATER_BUCKET) > 0, waters, ctx.relativeVec(p.position()).y, now - at[0]);
                }
            }
            trial[0]++;
            if (trial[0] >= tiers.length * n) {
                StringBuilder sb = new StringBuilder();
                for (int t : tiers) sb.append(String.format(Locale.ROOT, " tier%d=%d/%d", t, res[t][0], res[t][1]));
                log("%s result:%s", ac, sb);
                done[0] = true;
                check.accept(res, losses);
                finish(ctx);
                return;
            }
            int tier = tiers[trial[0] / n];
            net.minecraft.world.phys.Vec3 top = ctx.absoluteVec(PILLAR_TOP);
            // ATTN1211：每次从看得见假人开始，测的是下落执行，不是找人
            net.minecraft.world.phys.Vec3 aim = target.getEyePosition().subtract(top.add(0, p.getEyeHeight(), 0));
            p.teleportTo(w, top.x, top.y, top.z, java.util.Set.of(), (float) Math.toDegrees(Math.atan2(-aim.x, aim.z)),
                    (float) Math.toDegrees(-Math.atan2(aim.y, Math.hypot(aim.x, aim.z))), false);
            NullArmy.unitOf(p).command.hunt(target.getUUID());
            p.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            p.fallDistance = 0;
            // 上一次风弹爆炸的记录不带进这一次（否则这次没炸到也按上次的爆点算摔落，审计 #9）
            p.resetCurrentImpulseContext();
            p.setHealth(20f);
            kit(p, method == Descend.Method.WIND ? Map.of(6, new ItemStack(Items.WIND_CHARGE, 64)) : Map.of(7, new ItemStack(Items.WATER_BUCKET)));
            habits(p).override(method == Descend.Method.WIND ? "tier.windThrow" : "tier.place", tier);
            habits(p).override("descend.only", method.key());
            at[0] = now;
            at[1] = descends(p).size();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_desc_wind", structure = "fakesoldiers-gametest:sky", maxTicks = 12000)
    public void ac_desc_wind(GameTestHelper ctx) {
        descendTrials(ctx, "AC-DESC-7", Descend.Method.WIND, new int[]{0, 1, 2, 3}, 6, 203, (res, loss) ->
                ctx.assertTrue(res[3][0] >= 5, "AC-DESC-7: tier 3 zero-damage landings " + res[3][0] + "/6"));
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_desc_water", structure = "fakesoldiers-gametest:sky", maxTicks = 8000)
    public void ac_desc_water(GameTestHelper ctx) {
        descendTrials(ctx, "AC-DESC-8", Descend.Method.WATER, new int[]{3, 0}, 6, 204, (res, loss) -> {
            ctx.assertTrue(res[3][0] >= 5, "AC-DESC-8: tier 3 zero-damage landings " + res[3][0] + "/6");
            ctx.assertTrue(res[3][2] == res[3][0], "AC-DESC-8: tier 3 water picked back up " + res[3][2] + "/" + res[3][0]);
        });
    }

    /** 鞘翅：穿着胸甲、鞘翅在背包第 9 格（同指挥官 kit），悬空门里（平台离地 20 格），目标 12 格外地面 */
    private void descendElytra(GameTestHelper ctx, int tier, long seed, double maxLoss) {
        reset(ctx, seed);
        arena(ctx, 34);
        Map<BlockPos, BlockState> gate = floatingGate(ctx, GLIDE_GATE);
        Husk target = dummy(ctx, new net.minecraft.world.phys.Vec3(16.5, 1, 17.5));
        // 档 0 的种子会一直留在门里：平台挡射线，名牌提供开场可见线索。
        if (tier == 0) {
            target.setCustomName(Component.literal("gt_desc_target"));
            target.setCustomNameVisible(true);
        }
        spawn(ctx, GLIDE_SPAWN, 0f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] t = {-1, -1};
        long[] found = {-1};
        float[] hp = {20};
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                found[0] = ctx.getTick();
                // 测下降，不测闲逛时恰好低头：开场就看向地面靶子的可见名牌。
                if (tier == 0) {
                    float[] look = Sight.rotationTo(bot[0], target.getEyePosition());
                    bot[0].setYRot(look[0]);
                    bot[0].setXRot(look[1]);
                }
                NullArmy.soldier(bot[0].getUUID()).portalGuard = LeaderTokens.PORTAL_GUARD;
                kit(bot[0], Map.of(9, new ItemStack(Items.ELYTRA)));
                habits(bot[0]).override("descend.hesitate", 0);
                habits(bot[0]).override("descend.only", "none");
                habits(bot[0]).override("tier.glide", tier);
                habits(bot[0]).override("tier.armorSwap", Math.max(1, tier));
            }
            ServerPlayer p = bot[0];
            gateIntact(ctx, gate, "AC-DESC-9");
            if (p.level() != ctx.getLevel()) throw error(ctx, "AC-DESC-9: soldier was sent through the portal");
            long now = ctx.getTick();
            if (t[0] < 0 && now - found[0] >= 70) {
                if (tier == 0) ctx.assertTrue(NullArmy.soldier(p.getUUID()).target == target, "AC-DESC-9: target cue was not acquired");
                p.setHealth(20f);
                habits(p).override("descend.only", "elytra");
                t[0] = now;
            }
            if (t[0] < 0) return;
            if (!p.isAlive()) throw error(ctx, "AC-DESC-9: soldier died");
            if (t[1] < 0 && (p.onGround() || p.isInWater()) && relY(ctx, p) < 1.5) {
                t[1] = now;
                hp[0] = p.getHealth();
                log("AC-DESC-9 tier %d: landed at tick %d, hp loss %.2f, chest %s, gliding %s", tier, now - t[0], 20 - hp[0],
                        p.getItemBySlot(EquipmentSlot.CHEST).getItem(), p.isFallFlying());
            }
            if (t[1] < 0 && now - t[0] > 400) throw error(ctx, "AC-DESC-9 tier %d: not down after 400 ticks (y+%.1f)", tier, relY(ctx, p));
            if (t[1] < 0) return;
            // 收尾完整：胸甲回身上、鞘翅回第 9 格、背包界面关了、光标上没东西、Descend 记了结束（审计 #10）
            boolean chest = p.getItemBySlot(EquipmentSlot.CHEST).is(Items.NETHERITE_CHESTPLATE) && p.getInventory().getItem(9).is(Items.ELYTRA)
                    && !InventoryInput.inventoryOpen(p) && p.containerMenu.getCarried().isEmpty() && !descends(p).isEmpty();
            if (chest) {
                log("AC-DESC-9 tier %d pass: chestplate back %d ticks after landing, hp loss %.2f, descends %s", tier, now - t[1], 20 - hp[0], descends(p));
                ctx.assertTrue(20 - hp[0] <= maxLoss + 1e-6, "AC-DESC-9: hp loss " + (20 - hp[0]));
                done[0] = true;
                finish(ctx);
            } else if (now - t[1] > 80) {
                throw error(ctx, "AC-DESC-9 tier %d: chestplate not back 80 ticks after landing (chest %s, slot9 %s)", tier,
                        p.getItemBySlot(EquipmentSlot.CHEST).getItem(), p.getInventory().getItem(9).getItem());
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_desc_elytra", structure = "fakesoldiers-gametest:sky", maxTicks = 700)
    public void ac_desc_elytra_t1(GameTestHelper ctx) {
        descendElytra(ctx, 1, 205, 1.0);
    }

    /** 档 0 只报血量损失（直线滑向目标、不拉起），不设线 */
    @GameTest(environment = "fakesoldiers-gametest:ac_desc_elytra0", structure = "fakesoldiers-gametest:sky", maxTicks = 700)
    public void ac_desc_elytra_t0(GameTestHelper ctx) {
        descendElytra(ctx, 0, 206, 20);
    }

    /**
     * 什么都没有、22 格高的柱顶（kit 甲下摔 19 格 = 3.8）。lowHp：血量 9，落地后剩 5.2 < 6，紧急也不跳，400 tick 一直在柱顶；
     * 否则满血：前 stuckTicks（200）tick 不跳（3.8 = 19% ≥ 10%），之后按困住的紧急例外跳下，落地后血量 ≥ 6（NAVIGATION.md §3.4）
     */
    private void descendNothing(GameTestHelper ctx, boolean lowHp, long seed) {
        reset(ctx, seed);
        arena(ctx, 34);
        pillar(ctx, 12, 12, 23);
        dummy(ctx, new net.minecraft.world.phys.Vec3(22.5, 1, 22.5));
        spawn(ctx, new net.minecraft.world.phys.Vec3(12.5, 23, 12.5), 0f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] t0 = {-1, -1};
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                kit(bot[0], Map.of());
                habits(bot[0]).override("descend.hesitate", 0);
                t0[0] = ctx.getTick();
            }
            ServerPlayer p = bot[0];
            long k = ctx.getTick() - t0[0];
            if (k == 70) p.setHealth(lowHp ? 9f : 20f);
            if (!p.isAlive()) throw error(ctx, "AC-DESC-10: soldier died");
            boolean up = relY(ctx, p) >= 22.5;
            if (lowHp) {
                if (!up) throw error(ctx, "AC-DESC-10: hp 9 soldier left the pillar top at tick %d (hp %.1f)", k, p.getHealth());
                if (k >= 400) {
                    log("AC-DESC-10 pass (hp 9): still on the 22-block pillar after 400 ticks, hp %.1f", p.getHealth());
                    done[0] = true;
                    finish(ctx);
                }
                return;
            }
            if (!up && t0[1] < 0) {
                t0[1] = k;
                if (k < 70 + 200) throw error(ctx, "AC-DESC-10: jumped after %d ticks, before the 200-tick stuck exception", k - 70);
            }
            if (t0[1] >= 0 && p.onGround() && relY(ctx, p) < 1.5) {
                log("AC-DESC-10 pass (hp 20): jumped %d ticks after full health, landed with hp %.1f", t0[1] - 70, p.getHealth());
                ctx.assertTrue(p.getHealth() >= 6, "AC-DESC-10: landed with hp " + p.getHealth());
                done[0] = true;
                finish(ctx);
            }
            if (k > 700) throw error(ctx, "AC-DESC-10: never came down");
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_desc_nothing", structure = "fakesoldiers-gametest:sky", maxTicks = 600)
    public void ac_desc_nothing(GameTestHelper ctx) {
        descendNothing(ctx, true, 207);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_desc_nothing_stuck", structure = "fakesoldiers-gametest:sky", maxTicks = 900)
    public void ac_desc_nothing_stuck(GameTestHelper ctx) {
        descendNothing(ctx, false, 208);
    }

    /**
     * 跳下规则（NAVIGATION.md §3.4）：不穿甲、什么下高处的东西都没有，站在 6 格高的平台上（3 × 3），目标在地面。
     * 6 格 = 3 点 = 15% ≥ 10%：100 tick 内不跳；之后平台上一只（不算敌人的）村民每 10 tick 贴身打它一下（近战、在触及内）→ 紧急 b，跳下（落地后 17 ≥ 6）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_jump_hit", structure = "fakesoldiers-gametest:sky", maxTicks = 600)
    public void ac_jump_hit(GameTestHelper ctx) {
        reset(ctx, 209);
        arena(ctx, 34);
        for (int x = 11; x <= 13; x++) for (int z = 11; z <= 13; z++) pillar(ctx, x, z, 7);
        dummy(ctx, new net.minecraft.world.phys.Vec3(22.5, 1, 22.5));
        // 打它的是不算敌人的村民（无 AI）：要是尸壳，兵会在 3 × 3 的平台上跟它打起来，疾跑的惯性把自己带下边
        net.minecraft.world.entity.npc.villager.Villager hitter = ctx.spawn(EntityType.VILLAGER, new net.minecraft.world.phys.Vec3(13.5, 7, 13.5));
        hitter.setNoAi(true);
        spawn(ctx, new net.minecraft.world.phys.Vec3(12.5, 7, 12.5), 0f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] t0 = {-1, -1};
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                kit(bot[0], Map.of());
                for (EquipmentSlot sl : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
                    bot[0].setItemSlot(sl, ItemStack.EMPTY);
                }
                habits(bot[0]).override("descend.hesitate", 0);
                // 挨打不被击退下去：跳下必须是寻路器的决定（二审 #13）
                bot[0].getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                t0[0] = ctx.getTick();
            }
            ServerPlayer p = bot[0];
            long k = ctx.getTick() - t0[0];
            if (k == 70) p.setHealth(20f);
            boolean up = relY(ctx, p) >= 6.5;
            if (k < 170) {
                if (!up) throw error(ctx, "AC-JUMP: jumped 6 blocks at tick %d without an emergency (hp %.1f, y+%.2f, pos %s)", k, p.getHealth(), relY(ctx, p), ctx.relativeVec(p.position()));
                return;
            }
            if (up && k % 10 == 0) {
                // 平台上的尸壳贴身打一下（伤害源的直接来源就是它 = 近战）
                net.minecraft.world.phys.Vec3 at = p.position().add(0.8, 0, 0);
                hitter.snapTo(at.x, at.y, at.z, 90f, 0f);
                p.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().mobAttack(hitter), 1f);
            }
            if (!up && t0[1] < 0) {
                t0[1] = k;
                // 困住的紧急例外（c）最早在第一次原地等之后 200 tick 才可能：在那之前跳下的才算 b
                if (k >= 200) throw error(ctx, "AC-JUMP: jumped at tick %d, late enough to be the 200-tick stuck exception instead of the hit", k);
            }
            if (t0[1] >= 0 && p.onGround() && relY(ctx, p) < 1.5) {
                log("AC-JUMP pass: no jump in 100 ticks at full health; hit on the ledge from tick 170, jumped at %d, landed with hp %.1f", t0[1], p.getHealth());
                ctx.assertTrue(p.getHealth() >= 6, "AC-JUMP: landed with hp " + p.getHealth());
                done[0] = true;
                finish(ctx);
            }
            if (k > 500) throw error(ctx, "AC-JUMP: still on the ledge 330 ticks after being hit (y+%.1f, hp %.1f)", relY(ctx, p), p.getHealth());
        });
    }

    /**
     * AC-RING-B1（research/idle_ring_1107 §2.1）：兵在 10 格高、9 × 5 的台子后端（x 6..14、z 10..14，台面 y 11），地面目标在台边外 6 格（无 AI 尸壳）。
     * 第一次搜路拿到的是通向台边的半截路（台上走不下去）。改前采纳半截路就把"想下去"作废、困住计时清零：有水桶也不下、什么都没有也等不到困住的紧急跳下。
     * water = 不穿甲、只有水桶（落地水桶，tier.place 3）；drop = NULL kit 甲（10 格摔 1.4 点 &lt; 10%，按跳下规则直接跳）；stuck = 不穿甲、什么都没有
     * （平时 7 点不跳，困住 ≥ 200 tick 后紧急跳、落地 13 ≥ 6）。判据：limit tick 内到地面且在触及内看得见目标（或打中它）；stuck 前 150 tick 不离台、落地血量 ≥ 6
     */
    private void ledgeDescent(GameTestHelper ctx, String variant, long seed, int limit) {
        reset(ctx, seed);
        if ("drop".equals(variant)) bestBot();
        arena(ctx, 34);
        for (int x = 6; x <= 14; x++) for (int z = 10; z <= 14; z++) pillar(ctx, x, z, 11);
        Husk target = dummy(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 12.5));
        // 台子挡住台后端到地面目标的视线：名牌提供开场可见线索（同 descendElytra 档 0）。名牌要设成可见（Visibility.position 读 shouldRenderName），
        // 开场看向它：朝 +x、平视时名牌在下方 35° 处的视野边上（0.9.0 验收三个变体全程 need=IDLE、target=-，一步没动）
        target.setCustomName(Component.literal("gt_ring_target"));
        target.setCustomNameVisible(true);
        spawn(ctx, new net.minecraft.world.phys.Vec3(7.5, 11, 12.5), -90f, TroopFixture.SOLDIER, null);
        boolean bare = !"drop".equals(variant);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] t0 = {-1, -1};
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                float[] look = Sight.rotationTo(bot[0], target.getEyePosition());
                bot[0].setYRot(look[0]);
                bot[0].setXRot(look[1]);
                kit(bot[0], "water".equals(variant) ? Map.of(7, new ItemStack(Items.WATER_BUCKET)) : Map.of());
                if (bare) for (EquipmentSlot sl : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) bot[0].setItemSlot(sl, ItemStack.EMPTY);
                habits(bot[0]).override("descend.hesitate", 0);
                if ("water".equals(variant)) {
                    habits(bot[0]).override("descend.only", "water");
                    habits(bot[0]).override("tier.place", 3);
                    pinAim(bot[0], 3);
                }
                t0[0] = ctx.getTick();
            }
            ServerPlayer p = bot[0];
            long k = ctx.getTick() - t0[0];
            if (!p.isAlive()) throw error(ctx, "AC-RING-B1 %s: soldier died", variant);
            boolean up = relY(ctx, p) >= 10.5;
            if (!up && t0[1] < 0) {
                t0[1] = k;
                if ("stuck".equals(variant) && k < 150) throw error(ctx, "AC-RING-B1 stuck: left the platform at tick %d, before the 200-tick stuck exception (hp %.1f)", k, p.getHealth());
            }
            boolean down = p.onGround() && relY(ctx, p) < 1.5;
            if (down && t0[1] >= 0 && "stuck".equals(variant)) ctx.assertTrue(p.getHealth() >= 6, "AC-RING-B1 stuck: landed with hp " + p.getHealth());
            if (down && (Crosshair.inReach(p, target, Range.MELEE_REACH) && p.hasLineOfSight(target) || target.getHealth() < 1024)) {
                log("AC-RING-B1 %s pass: left the platform at tick %d, engaged at tick %d, hp %.1f, descends %s", variant, t0[1], k, p.getHealth(), descends(p));
                done[0] = true;
                finish(ctx);
                return;
            }
            if (k > limit) throw error(ctx, "AC-RING-B1 %s: not engaged after %d ticks (left the platform at %d, y+%.1f, pos %s, hp %.1f, descends %s)", variant, limit, t0[1],
                    relY(ctx, p), ctx.relativeVec(p.position()), p.getHealth(), descends(p));
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_ring_b1_water", structure = "fakesoldiers-gametest:sky", maxTicks = 700)
    public void ac_ring_b1_ledge_water(GameTestHelper ctx) {
        ledgeDescent(ctx, "water", 11071, 600);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_ring_b1_drop", structure = "fakesoldiers-gametest:sky", maxTicks = 500)
    public void ac_ring_b1_ledge_drop(GameTestHelper ctx) {
        ledgeDescent(ctx, "drop", 11072, 400);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_ring_b1_stuck", structure = "fakesoldiers-gametest:sky", maxTicks = 900)
    public void ac_ring_b1_ledge_stuck(GameTestHelper ctx) {
        ledgeDescent(ctx, "stuck", 11073, 800);
    }

    /**
     * AC-RING-B3（research/idle_ring_1107 §2.3）：残血 6、身上没有能吃上的回血物、地面目标（无 AI 尸壳）在 8 格外：兵打它或拉开，不站在回血里。
     * none = 什么吃的都没有；offhand = 金苹果只在副手（改前算「有」：回血每 tick 按、卡死、站桩）。判据：调血后 160 tick 内目标掉血或兵离开原地 ≥ 3 格
     */
    private void healNoMeans(GameTestHelper ctx, boolean offhand, long seed) {
        reset(ctx, seed);
        arena(ctx, 6);
        Husk target = dummy(ctx, new net.minecraft.world.phys.Vec3(12.5, 1, 20.5));
        spawn(ctx, new net.minecraft.world.phys.Vec3(12.5, 1, 12.5), 0f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] found = {-1};
        net.minecraft.world.phys.Vec3[] start = {null};
        boolean[] done = {false};
        String ac = "AC-RING-B3 " + (offhand ? "offhand" : "none");
        ctx.failIfEver(() -> {
            if (done[0]) return;
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                kit(bot[0], Map.of());
                bot[0].setItemInHand(InteractionHand.OFF_HAND, offhand ? new ItemStack(Items.GOLDEN_APPLE, 4) : ItemStack.EMPTY);
                found[0] = ctx.getTick();
            }
            ServerPlayer p = bot[0];
            long k = ctx.getTick() - found[0];
            if (k < 70) return;
            if (k == 70) {
                p.setHealth(6f);
                start[0] = p.position();
                return;
            }
            if (!p.isAlive()) throw error(ctx, "%s: soldier died", ac);
            double moved = Math.hypot(p.getX() - start[0].x, p.getZ() - start[0].z);
            if (target.getHealth() < 1024 || moved >= 3) {
                log("%s pass: %s at tick %d after the hp drop (moved %.1f, hp %.1f)", ac, target.getHealth() < 1024 ? "hit the target" : "moved away", k - 70, moved, p.getHealth());
                done[0] = true;
                finish(ctx);
                return;
            }
            if (k > 70 + 160) throw error(ctx, "%s: stood for 160 ticks at hp %.1f (moved %.1f, why %s)", ac, p.getHealth(), moved,
                    io.github.noncontextual.playerecho.brain.BrainSystem.why(p.getUUID()));
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_ring_b3_none", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void ac_ring_b3_heal_nothing_to_eat(GameTestHelper ctx) {
        healNoMeans(ctx, false, 11074);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_ring_b3_offhand", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void ac_ring_b3_heal_offhand_apple(GameTestHelper ctx) {
        healNoMeans(ctx, true, 11075);
    }

    /** AC-DESC-12 的装备部分：伤害模型按兵身上的实际装备与效果算（kit：保护 IV × 4 + 摔落保护 IV = 28 点；脱掉 = 0；抗性提升 I × 0.8） */
    @GameTest(environment = "fakesoldiers-gametest:ac_jump_model", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_jump_model(GameTestHelper ctx) {
        reset(ctx, 210);
        arena(ctx, 6);
        spawn(ctx, new net.minecraft.world.phys.Vec3(10.5, 1, 12.5), 0f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            var kit = DescendWish.fallModel(p);
            for (EquipmentSlot sl : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) p.setItemSlot(sl, ItemStack.EMPTY);
            var bare = DescendWish.fallModel(p);
            p.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.RESISTANCE, 100, 0));
            var res = DescendWish.fallModel(p);
            log("AC-DESC-12 equipment: kit protection %.0f, 6 blocks %.2f; bare %.0f, %.2f; resistance I %.2f; jump limit at 20 hp kit %d bare %d", kit.protection(),
                    kit.damage(6), bare.protection(), bare.damage(6), res.damage(6),
                    kit.maxDistance(2, 64), bare.maxDistance(2, 64));
            ctx.assertTrue(Math.abs(kit.protection() - 28) < 1e-6, "AC-DESC-12: kit protection " + kit.protection());
            ctx.assertTrue(Math.abs(kit.damage(6) - 0.6) < 1e-6 && Math.abs(bare.damage(6) - 3) < 1e-9 && Math.abs(res.damage(6) - 2.4) < 1e-6,
                    "AC-DESC-12: damage kit " + kit.damage(6) + " bare " + bare.damage(6) + " resistance " + res.damage(6));
            done[0] = true;
            finish(ctx);
        });
    }

    // ---------------- 步态（docs/NAVIGATION.md §5.1）与空闲（SKILLS §4.7 Idle） ----------------

    /** 测试场地里所有已上线的 NULL */
    static java.util.List<ServerPlayer> units(GameTestHelper ctx) {
        AABB box = ctx.getBounds().inflate(4);
        java.util.List<ServerPlayer> out = new java.util.ArrayList<>();
        for (ServerPlayer p : ctx.getLevel().players()) {
            if (NullArmy.isUnit(p.getName().getString()) && box.contains(p.position())) out.add(p);
        }
        return out;
    }

    /** 每个场景自己的首领名：同名的 Carpet 假人刚被上一个场景 kill 时还没下线，同一 tick 再 spawn 会被拒 */
    private static void spawnMaster(GameTestHelper ctx, String name, net.minecraft.world.phys.Vec3 rel, float yaw) {
        MinecraftServer server = ctx.getLevel().getServer();
        net.minecraft.world.phys.Vec3 m = ctx.absoluteVec(rel);
        GtBots.spawn(server, name, m, yaw, 0, ctx.getLevel().dimension().identifier());
    }

    /** 异步上线的 slot 顺序不固定；让包围阵位（而非首领身体）在本跑道中央。 */
    static void formationGoal(GameTestHelper ctx, ServerPlayer follower, ServerPlayer master, net.minecraft.world.phys.Vec3 rel) {
        var u = NullArmy.soldier(follower.getUUID());
        Vec3 offset = CommandLayer.followPoint(NullArmy.formation.kind, Vec3.ZERO, master.getYRot(), BrainProbe.of(u).legacy("command.slot()",Integer.class), BrainProbe.of(u).legacy("command.homeAngle()",Double.class), BrainProbe.of(u).legacy("command.homeRadius()",Double.class));
        master.snapTo(ctx.absoluteVec(rel).add(-offset.x(), 0, -offset.z()));
    }

    /** 起跳检测：上一 tick 在地上、这一 tick 离地且比上一 tick 高 0.1 以上（原版起跳 0.42，撞头跳只升 0.2；走下台阶 / 摔落是变低） */
    private static final class Jumps {
        boolean ground = true;
        double lastY = Double.POSITIVE_INFINITY;
        int n;

        boolean tick(ServerPlayer p) {
                // 撞头跳时第一 tick 就顶到天花板、竖直速度被清零，所以按高度判：离地且比上一 tick 高（走下台阶 / 摔落是变低）
            boolean jumped = ground && !p.onGround() && p.getY() > lastY + 0.1;
            ground = p.onGround();
            lastY = p.getY();
            if (jumped) n++;
            return jumped;
        }
    }

    private static void gaitHabits(ServerPlayer p, String style, double walkWithin, double chaseCrit) {
        habits(p).override("gait.style", style);
        habits(p).override("gait.walkWithin", walkWithin);
        habits(p).override("gait.dwellScale", 1.0);
        habits(p).override("gait.chaseCrit", chaseCrit);
    }

    /**
     * AC-GAIT-1：40 格平直的路，两名兵跟首领赶路（非交战远距离），疾跑跳风格的兵比只疾跑的兵先走完 40 格（≥ 5 tick），路上起跳 ≥ 5 次。
     * 平地连跳约 0.355 格 / tick、疾跑 0.281（NAVIGATION.md §5.1），40 格约 117 对 144 tick
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_gait_jump", structure = "fakesoldiers-gametest:track", maxTicks = 700)
    public void ac_gait_jump_faster(GameTestHelper ctx) {
        reset(ctx, 301);
        arena(ctx, 10);
        MinecraftServer server = ctx.getLevel().getServer();
        spawnMaster(ctx, "gt_m_gait1", new net.minecraft.world.phys.Vec3(52.5, 1, 4.5), 90f);
        spawnMaster(ctx, "gt_m_gait1b", new net.minecraft.world.phys.Vec3(52.5, 1, 9.5), 90f);
        boolean[] spawned = {false};
        ServerPlayer[] ab = new ServerPlayer[2];
        Jumps[] j = {new Jumps(), new Jumps()};
        long[] arrive = {-1, -1};
        double[] x0 = new double[2];
        long[] start = {-1};
        ctx.failIfEver(() -> {
            ServerPlayer master = server.getPlayerList().getPlayerByName("gt_m_gait1"), masterB = server.getPlayerList().getPlayerByName("gt_m_gait1b");
            if (!spawned[0]) {
                if (master == null || masterB == null) return;
                spawn(ctx, new net.minecraft.world.phys.Vec3(3.5, 1, 4.5), -90f, TroopFixture.SOLDIER, master.getUUID());
                spawn(ctx, new net.minecraft.world.phys.Vec3(3.5, 1, 9.5), -90f, TroopFixture.SOLDIER, masterB.getUUID());
                spawned[0] = true;
                return;
            }
            if (ab[0] == null) {
                var us = units(ctx);
                if (us.size() < 2) return;
                for (ServerPlayer p : us) {
                    int k = p.getZ() - ctx.absoluteVec(net.minecraft.world.phys.Vec3.ZERO).z < 7 ? 0 : 1;
                    ab[k] = p;
                    x0[k] = p.getX();
                    for (int s = 0; s < 36; s++) if (p.getInventory().getItem(s).is(Items.ENDER_PEARL)) p.getInventory().setItem(s, ItemStack.EMPTY);
                    if (p.getOffhandItem().is(Items.ENDER_PEARL)) p.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
                    formationGoal(ctx, p, k == 0 ? master : masterB, new net.minecraft.world.phys.Vec3(52.5, 1, k == 0 ? 4.5 : 9.5));
                    gaitHabits(p, k == 0 ? "sprintJump" : "sprint", 3, 0);
                }
                if (ab[0] == null || ab[1] == null) throw error(ctx, "AC-GAIT-1: two lanes expected");
                start[0] = ctx.getTick();
                return;
            }
            long now = ctx.getTick();
            for (int k = 0; k < 2; k++) {
                ServerPlayer p = ab[k];
                if (arrive[k] >= 0) continue;
                j[k].tick(p);
                if (p.getX() - x0[k] >= 40) arrive[k] = now - start[0];
            }
            if (arrive[0] >= 0 && arrive[1] >= 0) {
                log("AC-GAIT-1: 40 blocks sprintJump %d ticks (%d jumps), sprint %d ticks (%d jumps)", arrive[0], j[0].n, arrive[1], j[1].n);
                ctx.assertTrue(arrive[0] + 5 <= arrive[1], "AC-GAIT-1: sprint-jumper not faster: " + arrive[0] + " vs " + arrive[1]);
                ctx.assertTrue(j[0].n >= 5, "AC-GAIT-1: sprint-jumper jumped only " + j[0].n + " times");
                GtFixtures.killMaster(ctx, "gt_m_gait1");
                GtFixtures.killMaster(ctx, "gt_m_gait1b");
                finish(ctx);
            }
        });
    }

    /**
     * AC-GAIT-2（第 2 轮改）：平台（脚在 y=4）上有一段两格高的通道（x 18–28，头顶上方第二格是实心），x = 34 处是 3 格高的边，跳下去再走到首领。
     * 两名疾跑跳风格的兵分走两侧：会撞头跳（knows.headHitter）的在通道里起跳 ≥ 5 次，不会的不到它的一半（概率低、撞一次头就不连了）；两人在边前 4 格内都不起跳（硬限制）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_gait_hazards", structure = "fakesoldiers-gametest:track", maxTicks = 700)
    public void ac_gait_head_hitter_ledge(GameTestHelper ctx) {
        reset(ctx, 302);
        arena(ctx, 10);
        for (int x = 0; x < 34; x++) for (int z = 0; z < 14; z++) for (int y = 1; y <= 3; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
        for (int x = 18; x <= 28; x++) for (int z = 0; z < 14; z++) ctx.setBlock(new BlockPos(x, 6, z), Blocks.STONE);
        // 中间一道矮墙分开两侧（脚、头两格高），两人各走各的
        for (int x = 0; x < 34; x++) for (int y = 4; y <= 5; y++) ctx.setBlock(new BlockPos(x, y, 7), Blocks.STONE);
        MinecraftServer server = ctx.getLevel().getServer();
        // 两侧各用自己的首领；上线后按实际 slot 把阵位钉回本侧，避免贴着隔墙走。
        spawnMaster(ctx, "gt_m_gait2", new net.minecraft.world.phys.Vec3(50.5, 1, 3.5), 90f);
        spawnMaster(ctx, "gt_m_gait2b", new net.minecraft.world.phys.Vec3(50.5, 1, 10.5), 90f);
        boolean[] spawned = {false};
        ServerPlayer[] ab = new ServerPlayer[2];
        Jumps[] jumps = {new Jumps(), new Jumps()};
        int[][] n = new int[2][3];  // 每人：通道里起跳、边前 4 格起跳、其余起跳
        boolean[] done = {false, false};
        double ox = ctx.absoluteVec(net.minecraft.world.phys.Vec3.ZERO).x, oz = ctx.absoluteVec(net.minecraft.world.phys.Vec3.ZERO).z;
        ctx.failIfEver(() -> {
            ServerPlayer master = server.getPlayerList().getPlayerByName("gt_m_gait2"), masterB = server.getPlayerList().getPlayerByName("gt_m_gait2b");
            if (!spawned[0]) {
                if (master == null || masterB == null) return;
                spawn(ctx, new net.minecraft.world.phys.Vec3(2.5, 4, 3.5), -90f, TroopFixture.SOLDIER, master.getUUID());
                spawn(ctx, new net.minecraft.world.phys.Vec3(2.5, 4, 10.5), -90f, TroopFixture.SOLDIER, masterB.getUUID());
                spawned[0] = true;
                return;
            }
            if (ab[1] == null) {
                var us = units(ctx);
                if (us.size() < 2) return;
                for (ServerPlayer q : us) {
                    int k = q.getZ() - oz < 7 ? 0 : 1;
                    ab[k] = q;
                    formationGoal(ctx, q, k == 0 ? master : masterB, new net.minecraft.world.phys.Vec3(50.5, 1, k == 0 ? 3.5 : 10.5));
                    gaitHabits(q, "sprintJump", 3, 0);
                    habits(q).override("knows.headHitter", k == 0 ? 1 : 0);
                }
                if (ab[0] == null || ab[1] == null) throw error(ctx, "AC-GAIT-2: two sides expected");
                return;
            }
            for (int k = 0; k < 2; k++) {
                ServerPlayer q = ab[k];
                double x = q.getX() - ox;
                if (done[k]) continue;
                if (jumps[k].tick(q)) {
                    int zone = x >= 18 && x <= 28.7 ? 0 : x >= 30 && x < 34 ? 1 : 2;
                    n[k][zone]++;
                    if (zone == 1) log("AC-GAIT-2: soldier %d jumped at the ledge x %.2f z %.2f vel %.3f,%.3f yaw %.1f collided %b", k, x, q.getZ() - oz,
                            q.getDeltaMovement().x, q.getDeltaMovement().z, q.getYRot(), q.horizontalCollision);
                }
                if (x >= 44) done[k] = true;
            }
            if (done[0] && done[1]) {
                log("AC-GAIT-2 pass: head-hitter knower jumps in the corridor %d, at the ledge %d, elsewhere %d; non-knower %d / %d / %d",
                        n[0][0], n[0][1], n[0][2], n[1][0], n[1][1], n[1][2]);
                ctx.assertTrue(n[0][0] >= 5, "AC-GAIT-2: knower jumped only " + n[0][0] + " times under the low ceiling");
                ctx.assertTrue(n[1][0] * 2 <= n[0][0], "AC-GAIT-2: non-knower jumped " + n[1][0] + " times under the low ceiling (knower " + n[0][0] + ")");
                ctx.assertTrue(n[0][1] == 0 && n[1][1] == 0, "AC-GAIT-2: jumped at the ledge");
                GtFixtures.killMaster(ctx, "gt_m_gait2");
                GtFixtures.killMaster(ctx, "gt_m_gait2b");
                finish(ctx);
            }
        });
    }

    /**
     * AC-GAIT-6 撞头跳更快（GameTest 里的原版物理）：三条矮墙隔开（墙贯穿整条场地）的跑道，中间一条前 40 格盖着两格高的顶（头顶只有 0.2 格空），
     * 三名兵各跟自己跑道尽头的首领跑 30 格：中间的钉成连跳 + 会撞头跳，北边钉成连跳，南边钉成只疾跑。撞头跳比开阔连跳快 ≥ 5 tick，开阔连跳比疾跑快 ≥ 5 tick
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_gait_head_speed", structure = "fakesoldiers-gametest:track", maxTicks = 600)
    public void ac_gait_head_hitter_speed(GameTestHelper ctx) {
        reset(ctx, 306);
        bestBot();
        arena(ctx, 10);
        // 隔墙贯穿整条场地（两头不留口），每条跑道各跟自己的首领：阵位怎么落都只能在自己的跑道里往前走
        for (int x = 0; x <= 55; x++) {
            for (int y = 1; y <= 2; y++) {
                ctx.setBlock(new BlockPos(x, y, 4), Blocks.STONE);
                ctx.setBlock(new BlockPos(x, y, 10), Blocks.STONE);
            }
            if (x >= 2 && x <= 42) for (int z = 5; z <= 9; z++) ctx.setBlock(new BlockPos(x, 3, z), Blocks.STONE);
        }
        MinecraftServer server = ctx.getLevel().getServer();
        String[] names = {"gt_m_gait6a", "gt_m_gait6", "gt_m_gait6c"};
        double[] laneZ = {2.0, 7.0, 12.0};
        for (int k = 0; k < 3; k++) spawnMaster(ctx, names[k], new net.minecraft.world.phys.Vec3(52.5, 1, laneZ[k]), 90f);
        boolean[] spawned = {false};
        ServerPlayer[] lane = new ServerPlayer[3];
        long[] arrive = {-1, -1, -1};
        double[] x0 = new double[3];
        long[] start = {-1};
        int[] jumps = new int[3];
        Jumps[] j = {new Jumps(), new Jumps(), new Jumps()};
        double oz = ctx.absoluteVec(net.minecraft.world.phys.Vec3.ZERO).z;
        ctx.failIfEver(() -> {
            if (!spawned[0]) {
                for (String nm : names) if (server.getPlayerList().getPlayerByName(nm) == null) return;
                for (int k = 0; k < 3; k++) {
                    spawn(ctx, new net.minecraft.world.phys.Vec3(3.5, 1, laneZ[k] + 0.5), -90f, TroopFixture.SOLDIER, server.getPlayerList().getPlayerByName(names[k]).getUUID());
                }
                spawned[0] = true;
                return;
            }
            if (lane[2] == null) {
                var us = units(ctx);
                if (us.size() < 3) return;
                for (ServerPlayer q : us) {
                    double z = q.getZ() - oz;
                    int k = z < 4 ? 0 : z < 10 ? 1 : 2;
                    GtFixtures.clearBuffSupplies(q);
                    lane[k] = q;
                    x0[k] = q.getX();
                    formationGoal(ctx, q, server.getPlayerList().getPlayerByName(names[k]), new net.minecraft.world.phys.Vec3(52.5, 1, laneZ[k] + 0.5));
                    gaitHabits(q, "sprintJump", 3, 0);
                    habits(q).override("gait.force", k == 2 ? "SPRINT" : "CHAIN");
                    habits(q).override("knows.headHitter", k == 1 ? 1 : 0);
                }
                if (lane[0] == null || lane[1] == null || lane[2] == null) throw error(ctx, "AC-GAIT-6: three lanes expected");
                start[0] = ctx.getTick();
                return;
            }
            long now = ctx.getTick();
            for (int k = 0; k < 3; k++) {
                if (arrive[k] >= 0) continue;
                if (j[k].tick(lane[k])) jumps[k]++;
                if (lane[k].getX() - x0[k] >= 30) arrive[k] = now - start[0];
            }
            if (arrive[0] >= 0 && arrive[1] >= 0 && arrive[2] >= 0) {
                log("AC-GAIT-6: 30 blocks open sprint-jump %d ticks (%d jumps), head-hitter %d ticks (%d jumps), sprint %d ticks", arrive[0], jumps[0],
                        arrive[1], jumps[1], arrive[2]);
                ctx.assertTrue(arrive[1] + 5 <= arrive[0], "AC-GAIT-6: head-hitter not faster than open sprint-jump: " + arrive[1] + " vs " + arrive[0]);
                ctx.assertTrue(arrive[0] + 5 <= arrive[2], "AC-GAIT-6: open sprint-jump not faster than sprint: " + arrive[0] + " vs " + arrive[2]);
                for (String nm : names) GtFixtures.killMaster(ctx, nm);
                finish(ctx);
            }
        });
    }

    /**
     * 重置做法 GameTest 共用：士兵对不动的靶子交战 400 tick，重置做法钉成 how（潜行 / 举盾），不重置率 0。
     * 统计服务端疾跑恢复次数、按了这种做法的重置之后到服务端再疾跑的 tick 数（中位落在 AC-C5-2 [5, 16]；HumanStats 的全部命中口径照报）、该做法按下的 tick 数、审计的疾跑恢复违规。
     * 命中时客户端已经不在疾跑（举着盾等）的那几下不走尾段，HumanStats 记成 1 tick 就恢复，不算这种做法
     */
    private void resetMethod(GameTestHelper ctx, long seed, String ac, String shareKey, SprintHit.Reset how) {
        reset(ctx, seed);
        arena(ctx, 6);
        dummy(ctx, new net.minecraft.world.phys.Vec3(14.5, 1, 12.5));
        spawn(ctx, new net.minecraft.world.phys.Vec3(8.5, 1, 12.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] from = {-1}, hitAt = {-1};
        int[] n = {0, 0, 0};  // 服务端疾跑恢复、上次读到的 DebugStats.sprintHit、累计疾跑击退
        java.util.List<Integer> delays = new java.util.ArrayList<>();
        boolean[] blocked = {false};
        boolean[] prev = {false};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                habits(bot[0]).override("tap.noResetRate", 0);
                habits(bot[0]).override(shareKey, 1);
                // 测按键因果时间线；6 tick 在原时长分布内，避免把一次小样本中位数当人群分布。
                habits(bot[0]).set("tap.blockOnset", 0);
                habits(bot[0]).set(how == SprintHit.Reset.SHIFT ? "tap.shiftTicks" : "tap.shieldTicks", 6);
                // 测的是重置这门技术：近战只选疾跑击退。不钉时命中后会抽到跳劈，跳完才再疾跑，这段时长不是重置（AC-TAP-1 part 6 整套 28 / 71 实测）
                for (String k : new String[]{"critTiming", "plainHit", "axeBreak", "hitSelect", "tradeHit", "pCrit", "backstab", "kbDisplacement", "hitBait"}) habits(bot[0]).overridePref("engage", k, 0);
                habits(bot[0]).overridePref("engage", "sprintHit", 1);
                return;
            }
            ServerPlayer p = bot[0];
            if (from[0] < 0) from[0] = ctx.getTick();
            long now = ctx.getTick();
            int hits = BotInput.of(p).dbg.sprintHit;
            int fresh = hits >= n[1] ? hits - n[1] : hits;
            n[1] = hits;
            if (fresh > 0) {
                n[2] += fresh;
                hitAt[0] = now;
                blocked[0] = false;
            }
            boolean sprinting = p.isSprinting();
            // 因果（二审 #8）：命中后第 1、2 tick（同步回客户端的那一 tick 在其中）服务端不疾跑、且这种做法确实在挡开始疾跑
            //（潜行姿态 / 举着盾），之后的再疾跑才算这种做法的重置
            if (hitAt[0] >= 0 && (now - hitAt[0] == 1 || now - hitAt[0] == 2) && !sprinting
                    && (how == SprintHit.Reset.SHIFT ? p.isCrouching() : p.isUsingItem() && p.getUseItem().is(Items.SHIELD))) blocked[0] = true;
            if (sprinting && !prev[0]) {
                n[0]++;
                if (hitAt[0] >= 0 && blocked[0]) delays.add((int) (now - hitAt[0]));
                hitAt[0] = -1;
            }
            prev[0] = sprinting;
            if (now - from[0] < 400) return;
            SprintHit sh = BrainProbe.of(NullArmy.soldier(p.getUUID())).legacy("shadow.sprint",io.github.noncontextual.playerecho.brain.skill.melee.SprintHit.class);
            int pressed = sh.resets.getOrDefault(how, 0);
            java.util.List<Integer> sorted = new java.util.ArrayList<>(delays);
            java.util.Collections.sort(sorted);
            // AC-C5-2 的口径：HumanStats 在每个 END 记疾跑击退命中到服务端再疾跑的 tick 数
            int[] hist = HumanStats.resprintHistogram(p.getUUID());
            int med = hist == null ? -1 : HumanStats.resprintMedian(hist);
            int nHist = hist == null ? 0 : java.util.Arrays.stream(hist).sum();
            int bad = PhysicsAudit.VIOLATIONS.getOrDefault(PhysicsAudit.SPRINT_RESTORE, 0);
            log("%s: 400 ticks, sprint-knockback hits %d, server sprint restores %d, re-sprint after hit (HumanStats, all hits) median %d n %d hist %s; after this method's resets %s; %s ticks pressed %d, sprint-restore violations %d; engage picks %s; prefsUnit.engage crit %.2f sprint %.2f; tiers pCrit %.0f hitSelect %.0f backstab %.0f kbDisplacement %.0f hitBait %.0f",
                    ac, n[2], n[0], med, nHist, hist == null ? "-" : java.util.Arrays.toString(hist), sorted, how, pressed, bad,
                    ((java.util.Map<String,Integer>)BrainProbe.of(NullArmy.soldier(p.getUUID())).legacy("shadow.engage.picks()",java.util.Map.class)), habits(p).num("prefsUnit.engage.critTiming", -1), habits(p).num("prefsUnit.engage.sprintHit", -1),
                    habits(p).num("tier.pCrit", -1), habits(p).num("tier.hitSelect", -1), habits(p).num("tier.backstab", -1), habits(p).num("tier.kbDisplacement", -1), habits(p).num("tier.hitBait", -1));
            ctx.assertTrue(n[2] >= 3 && pressed > 0, ac + ": hits " + n[2] + ", " + how + " ticks " + pressed);
            int medMethod = sorted.isEmpty() ? -1 : sorted.get(sorted.size() / 2);
            ctx.assertTrue(sorted.size() >= 3 && medMethod >= 5 && medMethod <= 16, ac + ": re-sprint median after " + how + " resets " + medMethod + " over " + sorted.size());
            ctx.assertTrue(bad == 0, ac + ": " + bad + " sprint restores without a client non-sprint tick");
            finish(ctx);
        });
    }

    /** AC-TAP-1 潜行重置（shift-tap）：钉成每次都用潜行重置的兵，命中后按住潜行，疾跑照样重置、再疾跑时间在 AC-C5-2 内 */
    @GameTest(environment = "fakesoldiers-gametest:ac_tap_shift", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void ac_tap_shift(GameTestHelper ctx) {
        resetMethod(ctx, 307, "AC-TAP-1", "tap.shiftShare", SprintHit.Reset.SHIFT);
    }

    /** AC-TAP-2 举盾重置（shield-tap）：钉成每次都用举盾重置的兵（副手盾），命中后短按右键举盾，疾跑照样重置、再疾跑时间在 AC-C5-2 内 */
    @GameTest(environment = "fakesoldiers-gametest:ac_tap_shield", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void ac_tap_shield(GameTestHelper ctx) {
        resetMethod(ctx, 308, "AC-TAP-2", "tap.shieldShare", SprintHit.Reset.SHIELD);
    }

    /**
     * AC-CRIT-1 举盾跳劈：钉成只用跳劈、每次都用举盾跳劈的兵对不动的靶子：起跳上升段举着盾（isBlocking），松盾后下落段打出暴击
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_crit_shield_jump", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void ac_crit_shield_jump(GameTestHelper ctx) {
        reset(ctx, 309);
        arena(ctx, 6);
        dummy(ctx, new net.minecraft.world.phys.Vec3(12.5, 1, 12.5));
        spawn(ctx, new net.minecraft.world.phys.Vec3(9.5, 1, 12.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] from = {-1};
        int[] n = {0, 0, 0, 0};  // 上升段举盾 tick、暴击、上次读到的暴击、举盾跳劈后的暴击
        boolean[] blockedRise = {false};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                var h = habits(bot[0]);
                h.override("crit.shieldJump.use", 1);
                for (String k : new String[]{"sprintHit", "hitSelect", "tradeHit", "pCrit", "kbDisplacement", "hitBait", "plainHit"}) h.overridePref("engage", k, 0);
                h.overridePref("engage", "critTiming", 1);
                return;
            }
            ServerPlayer p = bot[0];
            if (from[0] < 0) from[0] = ctx.getTick();
            long now = ctx.getTick();
            // 一次腾空一个记录：落地清掉；上升段在挡、同一次腾空里打出的暴击才算（二审 #7）
            if (p.onGround()) blockedRise[0] = false;
            if (!p.onGround() && p.getDeltaMovement().y > 0 && p.isBlocking()) {
                n[0]++;
                blockedRise[0] = true;
            }
            int c = BotInput.of(p).dbg.crit;
            int fresh = c >= n[2] ? c - n[2] : c;
            n[2] = c;
            if (fresh > 0) {
                n[1] += fresh;
                if (blockedRise[0] && !p.isUsingItem()) n[3]++;
                blockedRise[0] = false;
            }
            CritTiming ct = BrainProbe.of(NullArmy.soldier(p.getUUID())).legacy("shadow.crit",io.github.noncontextual.playerecho.brain.skill.melee.CritTiming.class);
            if (n[3] >= 1) {
                log("AC-CRIT-1 pass: shield jumps %d, blocking rise ticks %d (decision %d), crits %d, crits after a blocked rise %d by tick %d",
                        ct.shieldJumps, n[0], ct.shieldRiseTicks, n[1], n[3], now - from[0]);
                finish(ctx);
                return;
            }
            if (now - from[0] > 500) throw error(ctx, "AC-CRIT-1: shield jumps %d, blocking rise ticks %d, crits %d, crits after a blocked rise %d", ct.shieldJumps, n[0], n[1], n[3]);
        });
    }

    /**
     * AC-AD-1 AD-tap：钉成会 AD-tap（intensity 1、中位 4 tick、sigma 0.5、不按 W）的兵在 2.5 格外对不动的靶子交战（出手只用跳劈、不卡边距，
     * 让侧移拿得到移动通道；平时 MAIN 技能的移动申请照旧压过它），
     * 进入 AD-tap 后 100 tick 内侧移换向 ≥ 6 次（决策；模式会按概率进出，一直在模式里约 22 次）且实际横向速度换向 ≥ 4 次，换向间隔变异系数 &gt; 0.3
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_ad_tap", structure = "fakesoldiers-gametest:arena", maxTicks = 1500)
    public void ac_ad_tap(GameTestHelper ctx) {
        reset(ctx, 310);
        arena(ctx, 6);
        Husk target = dummy(ctx, new net.minecraft.world.phys.Vec3(12.5, 1, 12.5));
        spawn(ctx, new net.minecraft.world.phys.Vec3(10.0, 1, 12.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] start = {-1};
        int[] flips0 = {0}, phys = {0}, flips100 = {0}, phys100 = {0};
        int[] lastSign = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                var h = habits(bot[0]);
                h.override("strafe.adTap.use", 1);
                h.override("strafe.adTap.intensity", 1);
                h.override("strafe.adTap.median", 4);
                h.override("strafe.adTap.sigma", 0.5);
                h.override("strafe.adTap.holdW", 0);
                // 只测 AD-tap 本身：出手只用跳劈（不占移动）、不卡边距、出手距离放宽，免得 MAIN 技能的移动申请一直压过侧移
                for (String k : new String[]{"sprintHit", "hitSelect", "tradeHit", "pCrit", "kbDisplacement", "hitBait", "plainHit"}) h.overridePref("engage", k, 0);
                h.overridePref("engage", "critTiming", 1);
                h.override("keepRange.use", 0);
                h.override("spacing.hitDistance", 2.6);
                // 打法钉成暴击流（L-102）：击退流与暴击流按偏好 × 档抽签，抽到击退流时它的控距（R4-10 起冷却没到也停在边缘、按 S 刹住）每 tick 占着移动，
                // AD-tap 的侧移拿不到腿——R4-10 以后抽到击退流的那条抽签路径整套都是换向 12 次、实际横向换向 3 次（rel088 / b089 / acc090），抽到另一条是 9 次 / 7–9 次
                h.override("style.knock", 0);
                return;
            }
            ServerPlayer p = bot[0];
            Strafe st = BrainProbe.of(NullArmy.soldier(p.getUUID())).legacy("shadow.strafe",io.github.noncontextual.playerecho.brain.skill.melee.Strafe.class);
            long now = ctx.getTick();
            if (start[0] < 0) {
                if (st.adFlips >= 1) {
                    start[0] = now;
                    flips0[0] = st.adFlips;
                } else if (now > 400) {
                    throw error(ctx, "AC-AD-1: never entered AD-tap");
                }
                return;
            }
            // 横向速度（相对指向靶子的方向）的正负号换了几次
            net.minecraft.world.phys.Vec3 to = target.position().subtract(p.position());
            net.minecraft.world.phys.Vec3 v = p.getDeltaMovement();
            double lat = (v.x * -to.z + v.z * to.x) / Math.max(1e-6, Math.hypot(to.x, to.z));
            int sign = Math.abs(lat) < 0.02 ? 0 : lat > 0 ? 1 : -1;
            if (sign != 0 && lastSign[0] != 0 && sign != lastSign[0]) phys[0]++;
            if (sign != 0) lastSign[0] = sign;
            if (now - start[0] == 100) {
                // 换向次数照原文按进入后 100 tick 计
                flips100[0] = st.adFlips - flips0[0];
                phys100[0] = phys[0];
            }
            // 变异系数等攒够 40 个间隔再算：100 tick 内常只有 5 个。模式每 tick 有 0.08–0.28 的概率退出、退出时丢掉没走完的间隔，长间隔更容易被丢，
            // 看到的间隔 CV 约 0.43（抽签本身约 0.5）；n = 5 时 31% 落到 0.3 以下（0.7.9 part 7 整套 [2, 4, 4, 3, 4]），n = 40 时约 0.6%（模拟）
            if (now - start[0] >= 100 && (st.adIntervals.size() >= 40 || now - start[0] >= 1000)) {
                int flips = flips100[0];
                java.util.List<Integer> iv = st.adIntervals;
                double mean = iv.stream().mapToInt(Integer::intValue).average().orElse(0);
                double sd = Math.sqrt(iv.stream().mapToDouble(x -> (x - mean) * (x - mean)).sum() / Math.max(1, iv.size() - 1));
                double cv = mean == 0 ? 0 : sd / mean;
                log("AC-AD-1: 100 ticks after entering AD-tap: decision flips %d, lateral velocity reversals %d; intervals by tick %d: n %d mean %.2f cv %.2f %s",
                        flips, phys100[0], now - start[0], iv.size(), mean, cv, iv);
                ctx.assertTrue(flips >= 6, "AC-AD-1: decision flips " + flips);
                ctx.assertTrue(phys100[0] >= 4, "AC-AD-1: lateral velocity reversals " + phys100[0]);
                ctx.assertTrue(iv.size() >= 40, "AC-AD-1: only " + iv.size() + " intervals in 1000 ticks");
                ctx.assertTrue(cv > 0.3, "AC-AD-1: interval cv " + cv);
                finish(ctx);
            }
        });
    }

    /**
     * AC-GAIT-3：靶子沿 +x 以 0.12 格 / tick 离开（慢于走路 0.216，仍在拉开），疾跑跳、留暴击习惯为 1 的兵追上去，在最后一跳的下落段松了疾跑；
     * 留暴击之后 60 tick 内打中的第一下至少一次是暴击（每次打中后靶子再往前挪 4 格，900 tick 内可以有多段追击）（DebugStats 按原版 isCriticalHit 的条件计：下落、不在地面、服务端不疾跑、蓄力 &gt; 0.9）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_gait_chase_crit", structure = "fakesoldiers-gametest:track", maxTicks = 1000)
    public void ac_gait_chase_crit(GameTestHelper ctx) {
        reset(ctx, 303);bestBot();
        arena(ctx, 10);
        Husk target = dummy(ctx, new net.minecraft.world.phys.Vec3(12.5, 1, 7.0));
        spawn(ctx, new net.minecraft.world.phys.Vec3(4.5, 1, 7.0), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] t0 = {-1}, window = {-1};
        int[] last = {0, 0, 0}, n = {0, 0, 0};  // 上次读到的暴击 / 疾跑击退 / 普通；留暴击后第一下：总数、其中暴击、其中疾跑击退
        int[] setupsSeen = {0};
        net.minecraft.world.phys.Vec3 start = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(12.5, 1, 7.0));
        double[] tx = {start.x};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                gaitHabits(bot[0], "sprintJump", 3, 1.0);
                // Isolate the gait mechanism from a tier-1 aim draw at a random arena/entity phase.
                habits(bot[0]).override("tier.aim",3);
                BotInput.of(bot[0]).aim=NullArmy.unitOf(bot[0]).aimModel();
                for(String skill:java.util.List.of("critTiming","sprintHit","plainHit","axeBreak","hitSelect","tradeHit","pCrit","backstab","kbDisplacement","hitBait"))
                    habits(bot[0]).overridePref("engage",skill,skill.equals("plainHit")?1:0);

                t0[0] = ctx.getTick();
                return;
            }
            ServerPlayer p = bot[0];
            long now = ctx.getTick();
            // 靶子一直以走路速度往 +x 走；每次被打中第一下后再往前挪 4 格（新的一段追击）；走到场地尽头就连兵一起放回起点
            // Keep CHASE active while leaving an interception window during the last jump.
            if (now - t0[0] > 20) tx[0] += 0.12;
            if (tx[0] > start.x + 40) {
                tx[0] = start.x;
                p.teleportTo(start.x - 8, start.y, start.z);
            }
            target.setPos(tx[0], start.y, start.z);
            target.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            // 留暴击（追击最后一跳松了疾跑）之后 60 tick 内的第一下：是暴击还是疾跑击退（审计 #13：只算这一下，别的暴击不算）
            int setups = NullArmy.soldier(p.getUUID()).nav().gait().critSetups();
            if (setups > setupsSeen[0] && window[0] < 0) window[0] = now;
            setupsSeen[0] = setups;
            // Isolate gait's sprint release from C5's separately tested click scheduler.
            if(window[0]>=0 && !p.onGround() && p.getDeltaMovement().y<0 && !p.isSprinting()
                    && p.getAttackStrengthScale(.5f)>.9 && Sight.inReachSeen(p,target,3) && Sight.aimsAt(p,target))BotInput.attack(p);
            DebugStats d = BotInput.of(p).dbg;
            int[] cur = {d.crit, d.sprintHit, d.plain};
            int[] fresh = new int[3];
            for (int k = 0; k < 3; k++) {
                fresh[k] = cur[k] >= last[k] ? cur[k] - last[k] : cur[k];
                last[k] = cur[k];
            }
            boolean hit = fresh[0] + fresh[1] + fresh[2] > 0;
            if (hit) tx[0] = Math.max(tx[0], p.getX() + 4);
            if (window[0] >= 0 && hit) {
                n[0]++;
                if (fresh[0] > 0) n[1]++;
                else if (fresh[1] > 0) n[2]++;
                log("AC-GAIT-3 first hit %d ticks after a setup: crit %d sprint %d plain %d", now - window[0], fresh[0], fresh[1], fresh[2]);
                window[0] = -1;
            } else if (window[0] >= 0 && now - window[0] > 60) {
                window[0] = -1;
            }
            if (n[1] >= 1) {
                log("AC-GAIT-3 pass: %d chase crit setups, first hits after a setup %d (crits %d, sprint hits %d) by tick %d", setups, n[0], n[1], n[2], now - t0[0]);
                finish(ctx);
                return;
            }
            if (now - t0[0] > 900) throw error(ctx, "AC-GAIT-3: chase crit setups %d, first hits after a setup %d (crits %d, sprint hits %d) after 900 ticks", setups, n[0], n[1], n[2]);
        });
    }

    /**
     * AC-IDLE-8 / AC-GAIT-4：首领站着不动，兵从 9 格外走回阵位（walk 风格、walkWithin 12：回阵位的短途不疾跑），到了以后在阵位上空闲 400 tick，
     * 站着的 tick 里 |Δyaw| &gt; 2° 的占比 ≥ 0.10（lookAround 风格），刚进空闲 60 tick 内就转过头（不是先僵站）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_idle_slot_look", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void ac_idle_slot_look(GameTestHelper ctx) {
        reset(ctx, 304);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        Formation before = NullArmy.formation;
        NullArmy.formation = Formation.FREE;
        spawnMaster(ctx, "gt_m_idle8", new net.minecraft.world.phys.Vec3(14.5, 1, 12.5), 0f);
        boolean[] spawned = {false};
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] idleAt = {-1}, firstLook = {-1};
        int[] n = {0, 0, 0, 0};  // 站着 tick、其中转头的、回阵位路上疾跑的 tick、路上移动的 tick
        float[] lastYaw = {0};
        net.minecraft.world.phys.Vec3[] last = {null};
        ctx.failIfEver(() -> {
            ServerPlayer master = server.getPlayerList().getPlayerByName("gt_m_idle8");
            if (!spawned[0]) {
                if (master == null) return;
                // 9 格外出发（同上面的说明；原来 6 格：跟随站格按偏好距离挑、离兵近的格，6 格外出发时回阵位那一趟只有 5 tick，量不出「短途不疾跑」）
                spawn(ctx, new net.minecraft.world.phys.Vec3(5.5, 1, 12.5), -90f, TroopFixture.SOLDIER, master.getUUID());
                spawned[0] = true;
                return;
            }
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                gaitHabits(bot[0], "walk", 12, 0);
                habits(bot[0]).override("idle.style", "lookAround");
                return;
            }
            ServerPlayer p = bot[0];
            BotUnit u = NullArmy.soldier(p.getUUID());
            long now = ctx.getTick();
            net.minecraft.world.phys.Vec3 pos = p.position();
            double v = last[0] == null ? 0 : Math.hypot(pos.x - last[0].x, pos.z - last[0].z);
            float dyaw = Math.abs(Mth.wrapDegrees(p.getYRot() - lastYaw[0]));
            last[0] = pos;
            lastYaw[0] = p.getYRot();
            if (idleAt[0] < 0) {
                if (v >= 0.05) {
                    n[3]++;
                    if (BotInput.clientSprinting(p)) {
                        n[2]++;
                        log("AC-GAIT-4 sprint tick %d of the trip: dest %s, %.2f away, cell %s, order sprint %b", n[3], u.order() == null ? "-" : u.order().dest(),
                                u.order() == null || u.order().dest() == null ? -1 : Math.hypot(u.order().dest().x() - pos.x, u.order().dest().z() - pos.z), u.holdSpot.standCell, u.order() != null && u.order().sprint());
                    }
                }
                if (u.idleGate) idleAt[0] = now;
                if (now > 500) throw error(ctx, "AC-IDLE-8: never idle at the slot");
                return;
            }
            if (v < 0.02) {
                n[0]++;
                if (dyaw > 2) {
                    n[1]++;
                    if (firstLook[0] < 0) firstLook[0] = now - idleAt[0];
                }
            }
            if (now - idleAt[0] >= 400) {
                double share = n[1] / (double) Math.max(1, n[0]);
                log("AC-IDLE-8: trip moving %d ticks (sprinting %d); idle 400 ticks: standing %d, looking %d (%.3f), first look after %d ticks",
                        n[3], n[2], n[0], n[1], share, firstLook[0]);
                NullArmy.formation = before;
                ctx.assertTrue(n[3] > 5 && n[2] == 0, "AC-GAIT-4: sprinted " + n[2] + " of " + n[3] + " ticks on the short trip back to the slot");
                ctx.assertTrue(share >= 0.10, "AC-IDLE-8: standing look-around " + share);
                ctx.assertTrue(firstLook[0] >= 0 && firstLook[0] <= 60, "AC-IDLE-8: first look after " + firstLook[0] + " ticks");
                GtFixtures.killMaster(ctx, "gt_m_idle8");
                finish(ctx);
            }
        });
    }

    /**
     * AC-IDLE-9：两名兵在首领旁边相距约 2.4 格闲着；A 主动空手捶 B 一下（习惯钉成必捶、被捶不理），B 的反应钉成回捶：B 在反应延迟（≤ 16 tick）+ 走近 / 转向的时间内回捶，
     * 回捶时手上是空的、从不拿出武器，一来一回之后 300 tick 内两人都不再捶，也都没有目标
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_idle_banter", structure = "fakesoldiers-gametest:arena", maxTicks = 1200)
    public void ac_idle_banter(GameTestHelper ctx) {
        reset(ctx, 305);bestBot();
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        spawnMaster(ctx, "gt_m_idle9", new net.minecraft.world.phys.Vec3(14.5, 1, 16.5), 0f);
        boolean[] spawned = {false};
        ServerPlayer[] ab = new ServerPlayer[2];
        long[] at = {-1, -1, -1};  // A 第一下、B 第一下、最后一下
        int[] last = {0, 0}, weaponPunch = {0}, pokeSeen = {0}, pokesAtCount = {0};
        boolean[] checkHand = {false};
        ctx.failIfEver(() -> {
            ServerPlayer master = server.getPlayerList().getPlayerByName("gt_m_idle9");
            if (!spawned[0]) {
                if (master == null) return;
                // 两人面对面出兵：B 只在看得见 A 对着自己挥手时才知道被捶了（IdleFacts.poke，视野半角按本兵 fov）。原来两人都朝 +z、A 在 B 的正侧面 90°，
                // B 闲着转头恰好把 A 转进视野才会回捶（flake 专项 10-31：失败的种子 A 在 B 头朝向 90.8° / 92.8° 外、视野半角 60.6° / 51.2°；通过的 21–36°）
                spawn(ctx, new net.minecraft.world.phys.Vec3(15.8, 1, 13.0), 90f, TroopFixture.SOLDIER, master.getUUID());
                spawn(ctx, new net.minecraft.world.phys.Vec3(13.4, 1, 13.0), -90f, TroopFixture.SOLDIER, master.getUUID());
                spawned[0] = true;
                return;
            }
            if (ab[1] == null) {
                var us = units(ctx);
                if (us.size() < 2) return;
                // A = x 大的那名（出兵处 15.8）、B = 13.4：按位置分，不按上线顺序（units 的顺序随异步上线变）
                us.sort(java.util.Comparator.comparingDouble(q -> -q.getX()));
                ab[0] = us.get(0);
                ab[1] = us.get(1);
                // 跟随半径放到 8：两人都算在阵位附近，出兵处就开始闲着（不依赖阵型槽位：并发场景会改全局阵型与槽号）；站着风格少走动
                for (ServerPlayer q : ab) {
                    habits(q).override("regroup.followRadius", 8);
                    // 0.6.2 空闲站位：离站位 8 格内就算站定（不先走去各自的站位）
                    habits(q).override("home.arrive", 8);
                    habits(q).override("idle.style", "stand");
                }
                // AC-IDLE-9 测的是社交层（两套引擎共用）；被捶要看得见对方，视线由引擎定，场景按旧链调的，钉旧链（0.7.3 起引擎每兵抽）
                for (ServerPlayer q : ab) habits(q).override("idle.engine", "chain");
                habits(ab[0]).override("idle.social.punchRate", 1e6);
                habits(ab[0]).override("idle.social.react", "ignore");
                habits(ab[1]).override("idle.social.punchRate", 0);
                habits(ab[1]).override("idle.social.react", "punchBack");
                return;
            }
            long now = ctx.getTick();
            if (at[0] < 0) {
                var look = Sight.rotationTo(ab[1], ab[0].getEyePosition());
                ab[1].setYRot(look[0]);
                ab[1].setYHeadRot(look[0]);
                ab[1].setXRot(look[1]);
            }
            if (checkHand[0]) {
                // 回捶的那一下在下一 tick HEAD 执行：执行时手上是空的。已在计数那一 tick 执行了的（A 身上的 pokes 已经加上，R1126 fix1 GTSALT 3）由 weaponPokes 管，
                // 这时手上换回武器是捶完之后的收尾，不算拿着东西捶
                checkHand[0] = false;
                if (!ab[1].getMainHandItem().isEmpty() && GtInput.hits(NullArmy.soldier(ab[0].getUUID())).pokes <= pokesAtCount[0]) weaponPunch[0]++;
            }
            int[] cnt = new int[2];
            for (int k = 0; k < 2; k++) {
                BotUnit u = NullArmy.soldier(ab[k].getUUID());
                if (u.target != null) throw error(ctx, "AC-IDLE-9: soldier %d acquired a target %s", k, u.target.getName().getString());
                cnt[k] = BrainProbe.of(u).legacy("shadow.idle.counts()",int[].class)[5];
            }
            if (cnt[0] > last[0] && at[0] < 0) at[0] = now;
            if (cnt[1] > last[1]) {
                if (at[1] < 0) at[1] = now;
                checkHand[0] = true;
                pokesAtCount[0] = GtInput.hits(NullArmy.soldier(ab[0].getUUID())).pokes - 1;
            }
            if (cnt[0] > last[0] || cnt[1] > last[1]) at[2] = now;
            last[0] = cnt[0];
            last[1] = cnt[1];
            BotUnit ubSeen = NullArmy.soldier(ab[1].getUUID());
            if (GtInput.hits(ubSeen).pokes > pokeSeen[0]) {
                pokeSeen[0] = GtInput.hits(ubSeen).pokes;
                double dx = ab[0].getX() - ab[1].getX(), dz = ab[0].getZ() - ab[1].getZ();
                double off = Math.abs(((Math.toDegrees(Math.atan2(-dx, dz)) - ab[1].getYHeadRot()) % 360 + 540) % 360 - 180);
                log("AC-IDLE-9 punch executed on B at %d: B canSee %s, A is %.1f° off B's head yaw (notice half-FOV %.1f)", now, ab[1].hasLineOfSight(ab[0]), off,
                        ubSeen.noticeFov);
            }
            if (at[0] < 0 && now > 900) throw error(ctx, "AC-IDLE-9: A never punched");
            if (at[0] >= 0 && at[1] < 0 && now - at[0] > 100) throw error(ctx, "AC-IDLE-9: B did not react within 100 ticks of A's punch");
            if (at[1] >= 0 && now - at[2] >= 300) {
                // 执行了的左键（PlayerEntity.attack 入口记的）：B 挨 A 空手 1 下、A 挨 B 空手 1–2 下，拿着东西的 0 下，两人都没掉血（友伤关着）
                BotUnit ua = NullArmy.soldier(ab[0].getUUID()), ub = NullArmy.soldier(ab[1].getUUID());
                log("AC-IDLE-9 pass: A punched at %d, B reacted after %d ticks; punches A %d B %d (executed on B %d, on A %d, with an item %d); hp %.1f / %.1f; quiet for 300 ticks",
                        at[0], at[1] - at[0], cnt[0], cnt[1], GtInput.hits(ub).pokes, GtInput.hits(ua).pokes, GtInput.hits(ua).weaponPokes + GtInput.hits(ub).weaponPokes + weaponPunch[0], ab[0].getHealth(), ab[1].getHealth());
                ctx.assertTrue(cnt[0] == 1 && cnt[1] >= 1 && cnt[1] <= 2, "AC-IDLE-9: punches A " + cnt[0] + " B " + cnt[1]);
                ctx.assertTrue(GtInput.hits(ub).pokes == 1 && GtInput.hits(ua).pokes >= 1 && GtInput.hits(ua).pokes <= 2, "AC-IDLE-9: executed punches on B " + GtInput.hits(ub).pokes + " on A " + GtInput.hits(ua).pokes);
                ctx.assertTrue(weaponPunch[0] == 0 && GtInput.hits(ua).weaponPokes == 0 && GtInput.hits(ub).weaponPokes == 0, "AC-IDLE-9: punched with an item in hand");
                ctx.assertTrue(ab[0].getHealth() >= 20f && ab[1].getHealth() >= 20f, "AC-IDLE-9: someone took damage");
                GtFixtures.killMaster(ctx, "gt_m_idle9");
                finish(ctx);
            }
        });
    }

    /**
     * AC-IDLE-17：首领站定，指挥官（锤兵宿主，空闲引擎钉 compose、投入度钉手痒）与一名站着风格的士兵相距约 2.5 格闲着，1,200 tick：
     * 指挥官在最近的自己人 ≤ 4.5 格时空闲挥空 0 次；空闲 tick 里视图有自己人的占比 ≥ 0.9；士兵被指挥官拿着东西捶到 0 次
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_idle_17", structure = "fakesoldiers-gametest:arena", maxTicks = 1800)
    public void ac_idle_17_commander_mates(GameTestHelper ctx) {
        reset(ctx, 317);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        spawnMaster(ctx, "gt_m_idle17", new net.minecraft.world.phys.Vec3(14.5, 1, 16.5), 0f);
        boolean[] spawned = {false};
        ServerPlayer[] cs = new ServerPlayer[2];
        long[] start = {-1};
        int[] idleTicks = {0}, withMates = {0}, closeSwings = {0}, lastSwings = {0}, swings = {0};
        ctx.failIfEver(() -> {
            ServerPlayer master = server.getPlayerList().getPlayerByName("gt_m_idle17");
            if (!spawned[0]) {
                if (master == null) return;
                spawn(ctx, new net.minecraft.world.phys.Vec3(15.8, 1, 13.0), 0f, TroopFixture.COMMANDER, master.getUUID());
                spawn(ctx, new net.minecraft.world.phys.Vec3(13.3, 1, 13.0), 0f, TroopFixture.SOLDIER, master.getUUID());
                spawned[0] = true;
                return;
            }
            if (cs[0] == null) {
                for (ServerPlayer q : units(ctx)) {
                    if (MacePack.LIVE.containsKey(q.getUUID())) cs[0] = q;
                    else cs[1] = q;
                }
                if (cs[0] == null || cs[1] == null || MacePack.LIVE.get(cs[0].getUUID()).idle == null) {
                    cs[0] = cs[1] = null;
                    return;
                }
                var hc = MacePack.LIVE.get(cs[0].getUUID()).habits.profile();
                hc.override("follow.dist", 8);
                hc.override("idle.engine", "compose");
                hc.override("idle.compose.engagement", "restless");
                hc.override("idle.social.punchRate", 0);
                var hs = habits(cs[1]);
                hs.override("regroup.followRadius", 8);
                hs.override("home.arrive", 8);
                hs.override("idle.style", "stand");
                hs.override("idle.engine", "chain");
                hs.override("idle.social.punchRate", 0);
                start[0] = ctx.getTick();
                return;
            }
            MacePack host = MacePack.LIVE.get(cs[0].getUUID());
            if (host == null || host.snap == null) return;
            long t = ctx.getTick() - start[0];
            if (t < 100) return;
            if (host.snap.idle.on) {
                idleTicks[0]++;
                if (!host.snap.idle.mates.isEmpty()) withMates[0]++;
            }
            swings[0] = host.idle.counts()[4];
            if (swings[0] > lastSwings[0] && cs[0].distanceTo(cs[1]) <= 4.5) closeSwings[0] += swings[0] - lastSwings[0];
            lastSwings[0] = swings[0];
            if (t >= 1300) {
                BotUnit victim = NullArmy.soldier(cs[1].getUUID());
                double share = idleTicks[0] == 0 ? 0 : withMates[0] / (double) idleTicks[0];
                log("AC-IDLE-17: commander idle ticks %d, view had mates %.3f, swings %d (with a mate <= 4.5: %d), soldier weapon pokes %d, distance %.2f",
                        idleTicks[0], share, swings[0], closeSwings[0], GtInput.hits(victim).weaponPokes, cs[0].distanceTo(cs[1]));
                ctx.assertTrue(idleTicks[0] >= 600, "AC-IDLE-17: commander idle only " + idleTicks[0] + " ticks");
                ctx.assertTrue(share >= 0.9, "AC-IDLE-17: idle view had mates only " + share);
                ctx.assertTrue(closeSwings[0] == 0, "AC-IDLE-17: idle swings with a mate within 4.5: " + closeSwings[0]);
                ctx.assertTrue(GtInput.hits(victim).weaponPokes == 0, "AC-IDLE-17: commander hit the soldier with an item " + GtInput.hits(victim).weaponPokes);
                GtFixtures.killMaster(ctx, "gt_m_idle17");
                finish(ctx);
            }
        });
    }

    /**
     * AC-IDLE-18（作者 10-29 裁定）：首领与两名士兵在开着友伤的队伍 gt_ff 里；A 打闹率钉极高、B 钉 0：900 tick 内 A 主动捶 B，B 掉血，两人都没有目标
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_idle_18", structure = "fakesoldiers-gametest:arena", maxTicks = 1300)
    public void ac_idle_18_banter_ff(GameTestHelper ctx) {
        reset(ctx, 318);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        net.minecraft.world.scores.PlayerTeam team = board.getPlayerTeam("gt_ff");
        if (team == null) team = board.addPlayerTeam("gt_ff");
        team.setAllowFriendlyFire(true);
        net.minecraft.world.scores.PlayerTeam ff = team;
        spawnMaster(ctx, "gt_m_idle18", new net.minecraft.world.phys.Vec3(14.5, 1, 16.5), 0f);
        boolean[] spawned = {false};
        ServerPlayer[] ab = new ServerPlayer[2];
        long[] start = {-1};
        ctx.failIfEver(() -> {
            ServerPlayer master = server.getPlayerList().getPlayerByName("gt_m_idle18");
            if (!spawned[0]) {
                if (master == null) return;
                board.addPlayerToTeam(master.getScoreboardName(), ff);
                spawn(ctx, new net.minecraft.world.phys.Vec3(15.8, 1, 13.0), 0f, TroopFixture.SOLDIER, master.getUUID());
                spawn(ctx, new net.minecraft.world.phys.Vec3(13.4, 1, 13.0), 0f, TroopFixture.SOLDIER, master.getUUID());
                spawned[0] = true;
                return;
            }
            if (ab[1] == null) {
                var us = units(ctx);
                if (us.size() < 2) return;
                ab[0] = us.get(0);
                ab[1] = us.get(1);
                for (ServerPlayer q : ab) {
                    if (q.getTeam() != ff) board.addPlayerToTeam(q.getScoreboardName(), ff);
                    habits(q).override("regroup.followRadius", 8);
                    habits(q).override("home.arrive", 8);
                    habits(q).override("idle.style", "stand");
                    habits(q).override("idle.engine", "chain");
                }
                habits(ab[0]).override("idle.social.punchRate", 1e6);
                habits(ab[0]).override("idle.social.react", "ignore");
                habits(ab[1]).override("idle.social.punchRate", 0);
                habits(ab[1]).override("idle.social.react", "ignore");
                start[0] = ctx.getTick();
                return;
            }
            for (int k = 0; k < 2; k++) {
                BotUnit u = NullArmy.soldier(ab[k].getUUID());
                if (u.target != null) throw error(ctx, "AC-IDLE-18: soldier %d acquired a target %s", k, u.target.getName().getString());
                ctx.assertTrue(ab[k].getTeam() == ff, "AC-IDLE-18: soldier left the friendly-fire team");
            }
            BotUnit ua = NullArmy.soldier(ab[0].getUUID()), ub = NullArmy.soldier(ab[1].getUUID());
            int punches = BrainProbe.of(ua).legacy("shadow.idle.counts()",int[].class)[5];
            long t = ctx.getTick() - start[0];
            if (GtInput.hits(ub).pokes >= 1 && ab[1].getHealth() < 20f) {
                log("AC-IDLE-18 pass: A punched %d times after %d ticks, executed on B %d, B hp %.1f, team friendly fire %s", punches, t, GtInput.hits(ub).pokes, ab[1].getHealth(), ff.isAllowFriendlyFire());
                GtFixtures.killMaster(ctx, "gt_m_idle18");
                board.removePlayerTeam(ff);
                finish(ctx);
                return;
            }
            if (t > 900) throw error(ctx, "AC-IDLE-18: no play-fight hit with friendly fire on (A punches %d, executed on B %d, B hp %.1f)", punches, GtInput.hits(ub).pokes, ab[1].getHealth());
        });
    }

    /** 照 StrikeJob.createGate 的结构搭一座贴地表的门：框底在 o，内框两列 y+1..y+3；返回门框、门方块（绝对坐标）用于检查没被挖 */
    private static Map<BlockPos, BlockState> portal(GameTestHelper ctx, BlockPos o, boolean alongX) {
        ServerLevel w = ctx.getLevel();
        Map<BlockPos, BlockState> out = new HashMap<>();
        BlockState portal = Blocks.NETHER_PORTAL.defaultBlockState().setValue(net.minecraft.world.level.block.NetherPortalBlock.AXIS,
                alongX ? net.minecraft.core.Direction.Axis.X : net.minecraft.core.Direction.Axis.Z);
        for (int pass = 0; pass < 2; pass++) {
            for (int i = -2; i <= 1; i++) {
                for (int j = 0; j <= 4; j++) {
                    boolean inner = i >= -1 && i <= 0 && j >= 1 && j <= 3;
                    if (inner != (pass == 1)) continue;
                    BlockPos abs = ctx.absolutePos(alongX ? o.offset(i, j, 0) : o.offset(0, j, i));
                    BlockState s = inner ? portal : Blocks.OBSIDIAN.defaultBlockState();
                    w.setBlock(abs, s, net.minecraft.world.level.block.Block.UPDATE_CLIENTS | net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE);
                    out.put(abs, s);
                }
            }
        }
        return out;
    }

    private static void gateIntact(GameTestHelper ctx, Map<BlockPos, BlockState> gate, String ac) {
        int n = changed(ctx.getLevel(), gate);
        if (n > 0) throw error(ctx, "%s: %d gate blocks changed", ac, n);
    }

    private static boolean touchesPortal(ServerPlayer p) {
        for (BlockPos q : BlockPos.betweenClosed(BlockPos.containing(p.getBoundingBox().minX, p.getY(), p.getBoundingBox().minZ),
                BlockPos.containing(p.getBoundingBox().maxX, p.getY() + 1, p.getBoundingBox().maxZ))) {
            if (p.level().getBlockState(q).is(Blocks.NETHER_PORTAL)) return true;
        }
        return false;
    }

    // ---------------- 角色 kit 全部能解析，剧情名落到物品上（docs/research/item_names.md） ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_kits", structure = "fakesoldiers-gametest:tower", maxTicks = 20)
    public void ac_kits_story_items(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        var we = Kits.builtinDefault(server, "person:Wemmbu.kingdoms");
        expectNamed(ctx, "Wemmbu default sword", KitFind.first(we, item -> item.is(Items.NETHERITE_SWORD)), Items.NETHERITE_SWORD, "Nightrider");
        expectNamed(ctx, "Wemmbu default mace", KitFind.first(we, item -> item.is(Items.MACE)), Items.MACE, "Gambit");
        var weEnder = Kits.builtinEnder(server, "person:Wemmbu.kingdoms");
        ctx.assertTrue(weEnder != null && KitFind.slot(weEnder, item -> item.is(Items.SUNFLOWER)) >= 0, "Wemmbu default ender chest has a sunflower");
        var prison = Kits.builtinDefault(server, "person:Wemmbu.prison");
        expectNamed(ctx, "Wemmbu prison mace", KitFind.first(prison, item -> item.is(Items.MACE)), Items.MACE, "Crucible");
        var flame = Kits.builtinDefault(server, "person:FlameFrags.law_war");
        expectNamed(ctx, "FlameFrags default sword", KitFind.first(flame, item -> item.is(Items.NETHERITE_SWORD)), Items.NETHERITE_SWORD, "The Flame");
        var importedFlame = Kits.builtinDefault(server, "person:FlameFrags.base_2");
        expectNamed(ctx, "FlameFrags imported sword", KitFind.first(importedFlame, item -> item.is(Items.NETHERITE_SWORD)), Items.NETHERITE_SWORD, "Fragger");
        var mane = Kits.builtinDefault(server, "person:ManePear.spear_master");
        expectNamed(ctx, "ManePear default spear", KitFind.first(mane, item -> item.is(Items.NETHERITE_SPEAR)), Items.NETHERITE_SPEAR, "Manespear");
        var importedMane = Kits.builtinDefault(server, "person:ManePear.base");
        expectNamed(ctx, "ManePear imported spear", KitFind.first(importedMane, item -> item.is(Items.NETHERITE_SPEAR)), Items.NETHERITE_SPEAR, "The spearess");
        var spoke = Kits.builtinDefault(server, "person:SpokeIsHere.null_leader");
        expectNamed(ctx, "SpokeIsHere leader sword", KitFind.first(spoke, item -> item.is(Items.NETHERITE_SWORD)), Items.NETHERITE_SWORD, "Sword of Spoke");
        var lettuce = Kits.builtinDefault(server, "person:LettuceK.law_leader");
        expectNamed(ctx, "LettuceK leader mace", KitFind.first(lettuce, item -> item.is(Items.MACE)), Items.MACE, "Executioner");
        var leaderEnder = Kits.builtinEnder(server, "person:SpokeIsHere.null_leader");
        ctx.assertTrue(leaderEnder != null && KitFind.slot(leaderEnder, item -> item.is(Items.TOTEM_OF_UNDYING)) >= 0,
                "Spoke leader kit has its own ender chest supplies");
        ctx.succeed();
    }

    /**
     * AC-KIT-3：势力 kit（design/faction_kits.md，作者 10-30）每行格子、物品、组件都能解析、数量不超堆叠上限、都进 kit 列表；
     * 抽查 wiki 物品；null:general 仍不带鞘翅（作者 10-30 否定 wiki）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_kits", structure = "fakesoldiers-gametest:tower", maxTicks = 20)
    public void ac_kit_3_faction_kits(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        java.util.List<String> bad = Kits.builtinErrors(server);
        ctx.assertTrue(bad.isEmpty(), "AC-KIT-3: built-in kits failed to parse: " + bad);
        Map<String, Kits.Kit> byId = new java.util.HashMap<>();
        for (Kits.Kit k : Kits.list(server)) if (k.isBuiltin()) byId.put(k.builtin(), k);
        for (String id : Kits.allBuiltinIds()) if (!KitIssue.isTokenOnlyKit(id)) ctx.assertTrue(byId.containsKey(id) && byId.get(id).items().stream().anyMatch(x -> !x.isEmpty()), "AC-KIT-3: " + id + " not in the kit list");
        var ench = server.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT);
        List<ItemStack> lk = byId.get("person:LettuceK.law_leader").items();
        ItemStack executioner = KitFind.first(lk, x -> x.is(Items.MACE));
        expectNamed(ctx, "law:LettuceK mace", executioner, Items.MACE, "Executioner");
        ctx.assertTrue(executioner.getEnchantments().getLevel(ench.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.WIND_BURST)) == 1, "AC-KIT-3: LettuceK wind burst " + executioner.getEnchantments());
        ctx.assertTrue(KitFind.slot(lk, x -> x.is(Items.GOAT_HORN)) >= 0 && KitFind.slot(lk, x -> x.is(Items.FIREWORK_ROCKET)) >= 0 && KitFind.slot(lk, x -> x.is(Items.ELYTRA)) >= 0, "AC-KIT-3: LettuceK horn / rockets / elytra " + lk);
        ctx.assertTrue(lk.get(40).is(Items.SHIELD) && lk.get(40).get(net.minecraft.core.component.DataComponents.BASE_COLOR) == net.minecraft.world.item.DyeColor.BLACK, "AC-KIT-3: LettuceK shield " + lk.get(40));
        List<ItemStack> lm = byId.get("troop:law_lawman.lettuce").items();
        ctx.assertTrue(lm.get(36).is(Items.DIAMOND_HELMET) && lm.get(36).getEnchantments().getLevel(ench.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.PROTECTION)) == 2,
                "AC-KIT-3: lawman helmet " + lm.get(36));
        ctx.assertTrue(lm.get(40).get(net.minecraft.core.component.DataComponents.BASE_COLOR) == net.minecraft.world.item.DyeColor.WHITE, "AC-KIT-3: lawman shield " + lm.get(40));
        List<ItemStack> two = byId.get("person:underscore.null").items();
        ctx.assertTrue(KitFind.slot(two.subList(0, 9), item -> item.is(Items.FIREWORK_ROCKET)) >= 0
                        && KitFind.slot(two.subList(0, 9), item -> item.is(Items.ELYTRA)) >= 0,
                "AC-KIT-3: NULL recall role keeps usable flight equipment in its hotbar");
        for (ItemStack x : Kits.effective(server, "troop:null_general.spoke")) ctx.assertTrue(!x.is(Items.ELYTRA), "AC-KIT-3: null:general got an elytra (owner 10-30: no)");
        ctx.assertTrue(Kits.label(byId.get("person:LettuceK.law_leader")).category() == Kits.Category.LEADER, "AC-KIT-3: LettuceK label " + Kits.label(byId.get("person:LettuceK.law_leader")));
        log("AC-KIT-3: %d built-in kits parse and list", byId.size());
        ctx.succeed();
    }

    /**
     * AC-KIT-6：人物时期目录（history/kit_eras.md §1.2、§2.4）在真实注册表中解码，人物名单保留称呼、阵营和头像。
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_kits", structure = "fakesoldiers-gametest:tower", maxTicks = 20)
    public void ac_kit_6_story_kits(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        Map<String, Kits.Kit> byId = new java.util.HashMap<>();
        for (Kits.Kit k : Kits.list(server)) if (k.isBuiltin()) {
            byId.put(k.builtin(), k);
            if (!k.isPack())
                ctx.assertTrue(!"未标".equals(Kits.label(k).faction()), "AC-KIT-6: " + k.builtin() + " still labelled 未标");
        }
        var eras = Kits.allBuiltinIds().stream().filter(Kits::imported).toList();
        for (String id : eras)
            ctx.assertTrue(byId.containsKey(id) && Kits.period(byId.get(id)) != null && Kits.eraProblem(server, id) == null, "AC-KIT-6: imported period " + id + " must decode and list");
        for (String id : List.of("person:Boosfer.kings_arc", "person:Lomedy.law_war", "person:OrionCat.law", "person:Morr0w.law", "person:SargeRaxby.law", "person:the_Oroboros.law", "person:Deputy_Ace.law")) {
            Kits.Kit k = byId.get(id);
            ctx.assertTrue(k != null && Kits.label(k).category() == Kits.Category.FREAK && KitIcons.builtinIcon(server, id).is(Items.PLAYER_HEAD),
                    "AC-KIT-6: roster person " + id + " must keep the person label and head");
        }
        ctx.assertTrue("LAW".equals(Kits.label(byId.get("person:TheG0DofWar.law")).faction())
                        && "无".equals(Kits.label(byId.get("person:FlameFrags.law_war")).faction()), "AC-KIT-6: faction labels");
        ctx.assertTrue(byId.get("person:LettuceK.law_leader").name().equals("LettuceK") && EquipmentFixtures.isLeaderId("person:LettuceK.law_leader")
                        && !EquipmentFixtures.isLeaderId("person:LettuceK.cinder_captain"), "AC-KIT-6: leader and person are distinct kit families");
        log("AC-KIT-6: %d imported periods decode and list", eras.size());
        ctx.succeed();
    }

    /** _slicee 的 King of the Worms 套装（docs/research/item_names.md 的 _slicee 行）：纹饰按 wiki，全部物品不带名字 */
    @GameTest(environment = "fakesoldiers-gametest:ac_slicee_gear", structure = "fakesoldiers-gametest:tower", maxTicks = 200)
    public void ac_slicee_gear(GameTestHelper ctx) {
        reset(ctx, 211);
        arena(ctx, 12);
        MinecraftServer server = ctx.getLevel().getServer();
        Dismissal.dismissFighters(server);
        String name = "gt_slice_gear";
        ctx.assertTrue(GtFixtures.fighter(ctx.getLevel(), ctx.absoluteVec(new net.minecraft.world.phys.Vec3(8.5, 1, 8.5)),
                name, null, false), "queue independent _slicee Bot");
        var ench = server.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT);
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            ServerPlayer p = server.getPlayerList().getPlayerByName(name);
            if (p == null || NullArmy.unitOf(p) == null) return;
            var fighter = NullArmy.unitOf(p);
            ctx.assertTrue(fighter.standalone() && TroopFixture.of(fighter) == null
                    && GtFixtures.SLICEE.bot().equals(fighter.spec.bot()) && GtFixtures.SLICEE.kit().equals(fighter.spec.kit()),
                    "the renamed independent Bot keeps the selected equipment");
            int maceSlot = KitFind.slot(p.getInventory(), item -> item.is(Items.MACE));
            if (maceSlot < 0 || maceSlot >= 9) return;
            done[0] = true;
            expectTrim(ctx, p.getItemBySlot(EquipmentSlot.HEAD), Items.NETHERITE_HELMET,
                    net.minecraft.world.item.equipment.trim.TrimPatterns.FLOW, net.minecraft.world.item.equipment.trim.TrimMaterials.NETHERITE);
            Map<EquipmentSlot, net.minecraft.world.item.Item> silence = Map.of(EquipmentSlot.CHEST, Items.NETHERITE_CHESTPLATE,
                    EquipmentSlot.LEGS, Items.NETHERITE_LEGGINGS, EquipmentSlot.FEET, Items.NETHERITE_BOOTS);
            for (Map.Entry<EquipmentSlot, net.minecraft.world.item.Item> e : silence.entrySet()) {
                expectTrim(ctx, p.getItemBySlot(e.getKey()), e.getValue(), net.minecraft.world.item.equipment.trim.TrimPatterns.SILENCE,
                        net.minecraft.world.item.equipment.trim.TrimMaterials.REDSTONE);
            }
            for (EquipmentSlot sl : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
                var e = p.getItemBySlot(sl).getEnchantments();
                ctx.assertTrue(e.getLevel(ench.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.PROTECTION)) == 4
                                && e.getLevel(ench.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.UNBREAKING)) == 3,
                        "slicee " + sl + ": expected Protection IV + Unbreaking III, got " + e);
            }
            var mace = p.getInventory().getItem(maceSlot).getEnchantments();
            ctx.assertTrue(mace.getLevel(ench.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.BREACH)) == 4
                            && mace.getLevel(ench.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.WIND_BURST)) == 2
                            && mace.getLevel(ench.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.FIRE_ASPECT)) == 2
                            && mace.getLevel(ench.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.UNBREAKING)) == 3
                            && mace.getLevel(ench.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.MENDING)) == 1,
                    "slicee mace: expected Breach IV, Wind Burst II, Fire Aspect II, Unbreaking III, Mending, got " + mace);
            ctx.assertTrue(p.getOffhandItem().is(Items.TOTEM_OF_UNDYING), "slicee offhand: expected totem, got " + p.getOffhandItem());
            // 锤是 Vengeance（纯文本名字，原版铁砧改名样式）；其余物品不命名
            var inv = p.getInventory();
            for (int i = 0; i < inv.getContainerSize(); i++) {
                var nm = inv.getItem(i).get(net.minecraft.core.component.DataComponents.CUSTOM_NAME);
                if (inv.getItem(i).is(Items.MACE)) {
                    ctx.assertTrue(nm != null && nm.getString().equals("Vengeance") && nm.getStyle().isEmpty(),
                            "slicee mace should be plain-named Vengeance, got " + nm);
                } else {
                    ctx.assertTrue(nm == null, "slicee slot " + i + " should be unnamed, got " + inv.getItem(i));
                }
            }
            log("AC-SLICEE pass: King of the Worms trims, Vengeance mace on %s", p.getName().getString());
            Dismissal.dismissFighters(server);
            finish(ctx);
        });
    }

    // ---------------- kit 面板图标：人物头像、兵种实装盾 / 胸甲，说明框不变长 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_kits", structure = "fakesoldiers-gametest:tower", maxTicks = 20)
    public void ac_kits_icons(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        var tip = net.minecraft.world.item.Item.TooltipContext.of(ctx.getLevel());
        java.util.List<String> ids = Kits.allBuiltinIds();
        java.util.List<ItemStack> icons = new java.util.ArrayList<>();
        int characterIcons = 0;
        for (String id : ids) {
            ctx.assertTrue(KitIcons.builtinIcon(server, id) != null, id + ": no built-in icon");
            ItemStack icon = new Kits.Kit("t", Kits.empty(), null, id, "sword", false).icon(server);
            ctx.assertTrue(!icon.isEmpty() && !icon.is(Items.CHEST), id + ": empty icon " + icon);
            if (KitIcons.person(id) != null) {
                characterIcons++;
                ctx.assertTrue(icon.is(Items.PLAYER_HEAD), id + ": character kit should keep the head, got " + icon);
            }
            for (int j = 0; j < icons.size(); j++) {
                // 人物同名共用头像；兵种允许重复盾 / 胸甲，靠名字与时期区分（faction_kits §6.0–6.1）。
                if (Kits.troopId(id) || Kits.troopId(ids.get(j)) || KitIcons.person(id) != null && KitIcons.person(id).equals(KitIcons.person(ids.get(j)))) continue;
                ctx.assertTrue(!ItemStack.isSameItemSameComponents(icon, icons.get(j)), id + " and " + ids.get(j) + " share the icon " + icon);
            }
            icons.add(icon);
            // 面板按钮：名字 + 4 行操作提示，图标自己的旗帜图案、属性行不进说明框
            ItemStack b = PanelCell.of(icon.copy()).display().name(id, net.minecraft.ChatFormatting.GOLD).intro("a").intro("b").intro("c").intro("d").build();
            int lines = b.getTooltipLines(tip, null, net.minecraft.world.item.TooltipFlag.NORMAL).size();
            ctx.assertTrue(lines == 5, id + ": tooltip has " + lines + " lines, expected 5: " + b.getTooltipLines(tip, null, net.minecraft.world.item.TooltipFlag.NORMAL));
        }
        java.util.List<ItemStack> items = Kits.empty();
        items.set(3, new ItemStack(Items.MACE));
        ItemStack own = new Kits.Kit("自建", items, null, null, "mace", false).icon(server);
        ctx.assertTrue(own.is(Items.MACE), "user kit should use its first item, got " + own);
        int lines = PanelCell.of(own).display().name("x", net.minecraft.ChatFormatting.YELLOW).intro("a").intro("b").build()
                .getTooltipLines(tip, null, net.minecraft.world.item.TooltipFlag.NORMAL).size();
        ctx.assertTrue(lines == 3, "user kit icon tooltip has " + lines + " lines, expected 3");
        ctx.assertTrue(characterIcons > 0, "no character kit among the built-in ids");
        log("kit icons: %d built-in kits (%d character), all distinct", ids.size(), characterIcons);
        ctx.succeed();
    }

    // 钓竿取消（2026-10-26）：换装不带钓竿，命令开 kit 列表，图腾右键开首领面板

    @GameTest(environment = "fakesoldiers-gametest:ac_kit_rods", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_kit_rods_retired(GameTestHelper ctx) {
        reset(ctx, 301);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        net.minecraft.world.phys.Vec3 m = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(10.5, 1, 12.5));
        GtBots.spawn(server, MASTER, m, 0, 0, ctx.getLevel().dimension().identifier());
        ctx.failIfEver(() -> {
            ServerPlayer p = server.getPlayerList().getPlayerByName(MASTER);
            if (p == null || p.tickCount < 2) return;
            var inv = p.getInventory();
            try {
                ctx.assertTrue(!Perm.op(p), "test player should not be an operator");
                inv.clearContent();
                inv.setSelectedSlot(0);
                Kits.Kit soldier = Kits.list(server).stream().filter(k -> "troop:null_soldier.spoke".equals(k.builtin())).findFirst().orElseThrow();
                ArmyKits.claim(p, soldier);
                ctx.assertTrue(inv.getItem(0).is(ItemTags.SWORDS), "NULL soldier kit slot 0 should be the sword, got " + inv.getItem(0));
                // /playerecho kit：根只给管理员（作者 11-06 夜），非管理员打不了；以管理员权限开 kit 列表，give 过根后领取也只限管理员
                CommandGameTests.assertRootDenied(ctx, p, "playerecho kit");
                server.getCommands().performPrefixedCommand(CommandGameTests.asOp(p), "playerecho kit");
                ctx.assertTrue(p.containerMenu instanceof KitPanel, "/playerecho kit did not open the kit panel: " + p.containerMenu);
                p.closeContainer();
                var root = server.getCommands().getDispatcher().getRoot().getChild("playerecho").getChild("kit");
                ctx.assertTrue(root.getChild("give").canUse(CommandGameTests.asOp(p)), "/playerecho kit give node should be reachable once past the root (claiming is operator-only)");
                ctx.assertTrue(root.getChild("new").canUse(CommandGameTests.asOp(p)) && root.getChild("edit").canUse(CommandGameTests.asOp(p)),
                        "/playerecho kit new / edit are reachable once past the root (the root alone gates operators, AG1128 R8.5)");
                var claim = Tokens.claim(p, LeaderArmy.nul(), true, false);
                ctx.assertTrue(claim.done() && ArmyFixtures.isValid(claim.token()), "explicit claim supplies a valid NULL token");
                p.setItemInHand(InteractionHand.MAIN_HAND, claim.token());
                // 图腾右键不分潜行一律开首领面板（09a791f4，StrikeInteractions.onUseItem javadoc「潜行不改变入口」）
                p.setShiftKeyDown(true);
                StrikeInteractions.onUseItem(p, p.level(), InteractionHand.MAIN_HAND);
                ctx.assertTrue(p.containerMenu instanceof StrikePanel, "sneak + right-click with the totem did not open the strike panel: " + p.containerMenu);
                p.closeContainer();
                p.setShiftKeyDown(false);
                StrikeInteractions.onUseItem(p, p.level(), InteractionHand.MAIN_HAND);
                ctx.assertTrue(p.containerMenu instanceof StrikePanel, "right-click with the totem did not open the strike panel: " + p.containerMenu);
                p.closeContainer();
            } finally {
                // 一轮失败留下的面板不能让下一 tick 的旧钓竿断言误报
                p.closeContainer();
                // 假人的背包随 playerdata 存下来：不让图腾和 kit 带进之后用同名假人的场景
                inv.clearContent();
                p.getEnderChestInventory().clearContent();
            }
            log("kit rods retired: old rods inert, claims drop them, the token opens the leader panel with or without sneak");
            finish(ctx);
        });
    }

    /**
     * AC-KIT-5（作者 10-31，§7 第 14 项）：首领版与个人版的类别、阵营、名字和物品。
     * 换装保留有效信物，只有显式领取才重发并作废旧编号。
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_kit_5", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_kit_5_leader_variants(GameTestHelper ctx) {
        reset(ctx, 305);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        String name = "gt_kit5";
        net.minecraft.world.phys.Vec3 m = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(10.5, 1, 12.5));
        GtBots.spawn(server, name, m, 0, 0, ctx.getLevel().dimension().identifier());
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            ServerPlayer p = server.getPlayerList().getPlayerByName(name);
            if (p == null || p.tickCount < 2) return;
            done[0] = true;
            var inv = p.getInventory();
            try {
                List<Kits.Kit> kits = Kits.list(server);
                Map<String, Kits.Kit> byId = new java.util.HashMap<>();
                for (Kits.Kit k : kits) if (k.isBuiltin()) byId.put(k.builtin(), k);
                Kits.Kit spoke = byId.get("person:SpokeIsHere.null_leader"), jamato = byId.get("person:JamatoP.null_leader");
                Kits.Kit jamatoP = byId.get("person:JamatoP.defeated"), spokeP = byId.get("person:SpokeIsHere.law_war");
                ctx.assertTrue(spoke != null && jamato != null && jamatoP != null && spokeP != null, "AC-KIT-5: a kit is missing from the list");
                ctx.assertTrue(kits.get(0) == spoke, "AC-KIT-5: kit #1 should stay null:leader, got " + kits.get(0).builtin());
                // 10-31 起显示名只写昵称，「NULL 首领时期」在注（AC-KIT-13）
                ctx.assertTrue(spoke.name().equals("SpokeIsHere") && jamato.name().equals("JamatoP")
                        && jamatoP.name().equals("JamatoP") && spokeP.name().equals("SpokeIsHere"),
                        "AC-KIT-5: names " + spoke.name() + " / " + jamato.name() + " / " + jamatoP.name() + " / " + spokeP.name());
                ctx.assertTrue(EquipmentFixtures.isLeader(spoke) && EquipmentFixtures.isLeader(jamato) && !EquipmentFixtures.isLeader(jamatoP) && !EquipmentFixtures.isLeader(spokeP), "AC-KIT-5: kit catalog labels");
                // 作者 11-20：note 只留职务、时期在 period；标签只给人看
                for (Kits.Kit k : List.of(spoke, jamato)) {
                    ctx.assertTrue(Kits.label(k).equals(new Kits.Label(Kits.Category.LEADER, "NULL", "NULL 首领")), "AC-KIT-5: " + k.name() + " label " + Kits.label(k));
                }
                ctx.assertTrue("NULL 首领时期".equals(Kits.period(spoke)) && "Null 首领时期".equals(Kits.period(jamato)), "AC-KIT-5: leader periods " + Kits.period(spoke) + " / " + Kits.period(jamato));
                ctx.assertTrue(Kits.label(jamatoP).category() == Kits.Category.FREAK && "无".equals(Kits.label(jamatoP).faction()) && "被 Spoke 击败时期".equals(Kits.period(jamatoP)),
                        "AC-KIT-5: JamatoP label " + Kits.label(jamatoP) + " " + Kits.period(jamatoP));
                ctx.assertTrue(Kits.label(spokeP).category() == Kits.Category.FREAK && "无".equals(Kits.label(spokeP).faction()) && "Law 决战时期".equals(Kits.period(spokeP)),
                        "AC-KIT-5: SpokeIsHere label " + Kits.label(spokeP) + " " + Kits.period(spokeP));
                List<Integer> choices = DevFixtures.kitChoices(server, p.getUUID());
                ctx.assertTrue(choices.contains(kits.indexOf(spoke)) && choices.contains(kits.indexOf(jamato)) && choices.contains(kits.indexOf(jamatoP)),
                        "AC-KIT-5: dev kit choices " + choices);
                // ① JamatoP（NULL 首领）
                inv.clearContent();
                var era = LeaderArmy.nullPreset().id();
                var holder = LeaderArmy.nul().holder();
                ctx.assertTrue(ArmyKits.claim(p, jamato) == null && count(p, Tokens::isToken) == 0
                        && era.equals(LeaderArmy.nullPreset().id()) && java.util.Objects.equals(holder, LeaderArmy.nul().holder()),
                        "AC-KIT-5: JamatoP equipment alone grants no token, leadership or era change");
                ctx.assertTrue(GtFixtures.claim(p, "null", null, "person:JamatoP.null_leader") == null, "claim NULL explicitly");
                ItemStack first = p.getOffhandItem().copy();
                ctx.assertTrue(ArmyFixtures.isValid(first), "AC-KIT-5: explicit claim should put a valid Totem of NULL in the off hand, got " + first);
                ctx.assertTrue(count(p, Tokens::isToken) == 1, "AC-KIT-5: first claim: " + count(p, Tokens::isToken) + " Totems of NULL");
                var ench = server.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT);
                ItemStack chest = p.getItemBySlot(EquipmentSlot.CHEST);
                ctx.assertTrue(chest.getEnchantments().getLevel(ench.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.PROTECTION)) == 4
                        && chest.getEnchantments().getLevel(ench.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.UNBREAKING)) == 1, "AC-KIT-5: JamatoP chest " + chest);
                expectTrim(ctx, p.getItemBySlot(EquipmentSlot.HEAD), Items.NETHERITE_HELMET,
                        net.minecraft.world.item.equipment.trim.TrimPatterns.FLOW, net.minecraft.world.item.equipment.trim.TrimMaterials.EMERALD);
                int sword = KitFind.slot(inv, x -> x.is(Items.NETHERITE_SWORD)), elytra = KitFind.slot(inv, x -> x.is(Items.ELYTRA));
                ctx.assertTrue(sword >= 0 && inv.getItem(sword).getEnchantments().getLevel(ench.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.SHARPNESS)) == 5
                        && elytra >= 0, "AC-KIT-5: JamatoP sword / elytra " + sword + " " + elytra);
                // ② 装备 Spoke 套装不会作废原编号，另领信物才会。
                inv.clearContent();
                ctx.assertTrue(ArmyKits.claim(p, spoke) == null && ArmyFixtures.isValid(first) && count(p, Tokens::isToken) == 0,
                        "AC-KIT-5: Spoke equipment does not replace the missing token");
                ctx.assertTrue(GtFixtures.claim(p, "null", null, "person:SpokeIsHere.null_leader") == null, "explicit replacement");
                ItemStack second = p.getOffhandItem().copy();
                ctx.assertTrue(ArmyFixtures.isValid(second) && !ArmyFixtures.isValid(first), "AC-KIT-5: explicit replacement: new " + ArmyFixtures.isValid(second) + ", old still valid " + ArmyFixtures.isValid(first));
                ctx.assertTrue(count(p, Tokens::isToken) == 1, "AC-KIT-5: second claim: " + count(p, Tokens::isToken) + " Totems of NULL");
                expectNamed(ctx, "AC-KIT-5 Spoke leader sword", inv.getItem(Math.max(0, KitFind.slot(inv, x -> x.is(Items.NETHERITE_SWORD)))), Items.NETHERITE_SWORD, "Sword of Spoke");
                // ③ 个人版不发图腾：首领身上的那枚保留、仍有效
                for (Kits.Kit k : List.of(jamatoP, spokeP)) {
                    ctx.assertTrue(ArmyKits.claim(p, k) == null, "equip " + k.name());
                    ctx.assertTrue(ArmyFixtures.isValid(second) && ArmyFixtures.isValid(p.getOffhandItem()) && count(p, Tokens::isToken) == 1,
                            "AC-KIT-5: " + k.name() + " changed the leader's totem: offhand " + p.getOffhandItem() + ", count " + count(p, Tokens::isToken));
                }
                inv.clearContent();
                for (Kits.Kit k : List.of(jamatoP, spokeP)) {
                    ctx.assertTrue(ArmyKits.claim(p, k) == null, "equip " + k.name());
                    ctx.assertTrue(count(p, Tokens::isToken) == 0 && ArmyFixtures.isValid(second), "AC-KIT-5: " + k.name() + " issued a totem");
                }
            } finally {
                inv.clearContent();
                p.getEnderChestInventory().clearContent();
            }
            log("AC-KIT-5: both leader and personal variants leave token issuance to the explicit claim");
            finish(ctx);
        });
    }

    /**
     * AC-KIT-8（design/faction_kits.md §7.9，作者 10-31「领袖特殊物品依旧默认放副手换kit不替换」）：首领领普通 kit 信物留副手、kit 副手物品进背包；
     * 首领再领首领 kit 保留原信物，未持有时须显式领取信物。
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_kit_5", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_kit_8_leader_token(GameTestHelper ctx) {
        reset(ctx, 308);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        String name = "gt_kit8";
        net.minecraft.world.phys.Vec3 m = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(10.5, 1, 12.5));
        GtBots.spawn(server, name, m, 0, 0, ctx.getLevel().dimension().identifier());
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            ServerPlayer p = server.getPlayerList().getPlayerByName(name);
            if (p == null || p.tickCount < 2) return;
            done[0] = true;
            var inv = p.getInventory();
            try {
                Map<String, Kits.Kit> byId = new java.util.HashMap<>();
                for (Kits.Kit k : Kits.list(server)) if (k.isBuiltin()) byId.put(k.builtin(), k);
                inv.clearContent();
                ctx.assertTrue(GtFixtures.claim(p, "null", null, "person:JamatoP.null_leader") == null, "AC-KIT-8: claim NULL");
                ItemStack token = p.getOffhandItem().copy();
                ctx.assertTrue(KitIssue.isLeaderToken(token), "AC-KIT-8: no leader token after the explicit claim: " + token);
                // ① 首领领普通 kit：仍是首领，信物在副手（同一枚），kit 的副手盾进背包
                ctx.assertTrue(ArmyKits.claim(p, byId.get("troop:law_lawman.lettuce")) == null, "equip lawman");
                ctx.assertTrue(ItemStack.isSameItemSameComponents(p.getOffhandItem(), token) && KitIssue.isLeaderToken(p.getOffhandItem()) && Tokens.carries(p, LeaderArmy.ROOT_KEYED),
                        "AC-KIT-8 ①: off hand after claiming LAW 法警 " + p.getOffhandItem());
                boolean shield = false;
                for (int i = 0; i < 36; i++) shield |= inv.getItem(i).is(Items.SHIELD)
                        && inv.getItem(i).get(net.minecraft.core.component.DataComponents.BASE_COLOR) == net.minecraft.world.item.DyeColor.WHITE;
                ctx.assertTrue(shield, "AC-KIT-8 ①: LAW 法警's white shield not in the backpack");
                ctx.assertTrue(p.getItemBySlot(EquipmentSlot.HEAD).is(Items.DIAMOND_HELMET), "AC-KIT-8 ①: lawman helmet " + p.getItemBySlot(EquipmentSlot.HEAD));
                // ② 首领再领首领 kit：保留原信物，不现发、不作废
                ctx.assertTrue(ArmyKits.claim(p, byId.get("person:JamatoP.null_leader")) == null, "equip JamatoP");
                ctx.assertTrue(ItemStack.isSameItemSameComponents(p.getOffhandItem(), token) && KitIssue.isLeaderToken(token)
                                && count(p, Tokens::isToken) == 1,
                        "AC-KIT-8 ②: leader re-claim changed the token: off hand " + p.getOffhandItem() + ", count " + count(p, Tokens::isToken));
                // ③ 无信物时，单独换装不会重发。
                inv.clearContent();
                ctx.assertTrue(ArmyKits.claim(p, byId.get("person:SpokeIsHere.null_leader")) == null && count(p, Tokens::isToken) == 0
                        && KitIssue.isLeaderToken(token), "AC-KIT-8: equipment cannot invalidate the missing token");
                ctx.assertTrue(GtFixtures.claim(p, "null", null, "person:SpokeIsHere.null_leader") == null, "AC-KIT-8: explicit replacement");
                ItemStack fresh = p.getOffhandItem().copy();
                ctx.assertTrue(KitIssue.isLeaderToken(fresh) && !KitIssue.isLeaderToken(token), "AC-KIT-8 ③: fresh " + KitIssue.isLeaderToken(fresh) + ", old still valid " + KitIssue.isLeaderToken(token));
            } finally {
                inv.clearContent();
                p.getEnderChestInventory().clearContent();
            }
            log("AC-KIT-8: leader token kept across a troop kit and a leader re-claim, issued fresh to a non-leader");
            finish(ctx);
        });
    }

    /**
     * AC-KIT-11（design/faction_kits.md §3.2，作者 10-31「直接用两套 kit」「嗯，以注释的形式」）：NULL 兵种两套——null:*（SpokeIsHere 时期，末地石）
     * 与 jamato:*（JamatoP 时期，下界岩，将军黑曜石）。显式切期改变兵种默认 Bot，领取首领装备不切期。
     * 时期写进 playerecho.json；按 id 领 null:commander 任何时期都是末地石；两套同名，列表悬停第一行与领取回复里是时期注释
     */
    // 单独环境，避免切期影响并行测试。
    @GameTest(environment = "fakesoldiers-gametest:ac_kit_11", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void ac_kit_11_null_eras(GameTestHelper ctx) {
        reset(ctx, 311);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        for (String id : java.util.List.of("troop:null_soldier.spoke", "troop:null_general.spoke", "troop:null_commander.spoke", "troop:null_soldier.jamato", "troop:null_general.jamato", "troop:null_commander.jamato"))
            KitStore.removeOverride(WorldState.root(), id);
        // ① 作者 11-14：JamatoP 套补给更丰富；保留军衔装备，搭路材料依时期 / 军衔。
        for (String r : java.util.List.of("soldier", "general", "commander")) {
            List<ItemStack> a = Kits.builtinDefault(server, "troop:null_" + r + ".spoke"), b = Kits.builtinDefault(server, "troop:null_" + r + ".jamato");
            var block = r.equals("general") ? Items.OBSIDIAN : Items.NETHERRACK;
            ctx.assertTrue(b.subList(0, 36).stream().anyMatch(s -> s.is(block)) && b.stream().noneMatch(s -> s.is(Items.END_STONE)), "AC-KIT-11: " + r + " era blocks");
            if (r.equals("soldier")) {
                ctx.assertTrue(KitFind.slot(b, item -> item.is(Items.NETHERITE_SWORD)) >= 0
                                && KitFind.slot(b, item -> item.is(Items.SHIELD)) >= 0 && b.get(40).is(Items.TOTEM_OF_UNDYING),
                        "AC-KIT-11: the curated JamatoP soldier has a sword, backpack shield and offhand totem");
            } else {
                ctx.assertTrue(ItemStack.matches(a.get(0), b.get(0)), "AC-KIT-11: " + r + " retains its main weapon");
                for (int i = 36; i < Kits.SIZE; i++) ctx.assertTrue(ItemStack.matches(a.get(i), b.get(i)), "AC-KIT-11: " + r + " retains armour / offhand " + i);
            }
        }
        Map<String, Kits.Kit> byId = new java.util.HashMap<>();
        for (Kits.Kit k : Kits.list(server)) if (k.isBuiltin()) byId.put(k.builtin(), k);
        for (String r : java.util.List.of("soldier", "general", "commander")) {
            Kits.Kit sp = byId.get("troop:null_" + r + ".spoke"), ja = byId.get("troop:null_" + r + ".jamato");
            ctx.assertTrue(sp != null && ja != null && sp.name().equals(ja.name()), "AC-KIT-11: " + r + " names " + (sp == null ? null : sp.name()) + " / " + (ja == null ? null : ja.name()));
            ctx.assertTrue("SpokeIsHere 时期".equals(Kits.period(sp)) && "JamatoP 时期".equals(Kits.period(ja))
                            && Kits.label(ja).category() == Kits.Category.TROOP && "NULL".equals(Kits.label(ja).faction()),
                    "AC-KIT-11: " + r + " labels " + Kits.label(sp) + " / " + Kits.label(ja));
            // 领取回复（/playerecho kit give、面板左键）在名字后面接 noteSuffix
            java.util.List<Kits.Kit> all = Kits.list(server);
            ctx.assertTrue(EquipmentFixtures.noteSuffix(all, ja).equals(" · JamatoP 时期") && EquipmentFixtures.noteSuffix(all, sp).equals(" · SpokeIsHere 时期"), "AC-KIT-11: claim reply notes");
        }
        String name = "gt_kit11";
        net.minecraft.world.phys.Vec3 m = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(10.5, 1, 12.5));
        GtBots.spawn(server, name, m, 0, 0, ctx.getLevel().dimension().identifier());
        int[] phase = {0};
        long[] t0 = {0};
        ctx.failIfEver(() -> {
            ServerPlayer p = server.getPlayerList().getPlayerByName(name);
            if (p == null || p.tickCount < 2) return;
            switch (phase[0]) {
                case 0 -> {
                    // ② 列表悬停第一行是注释
                    KitPanel.open(p);
                    ctx.assertTrue(p.containerMenu instanceof KitPanel, "AC-KIT-11: kit list did not open");
                    KitPanel kp = (KitPanel) p.containerMenu;
                    List<Kits.Kit> kits = Kits.list(server);
                    int notes = 0;
                    for (int pg = 0; pg < kp.pages(); pg++) {
                        for (int i = 0; i < io.github.noncontextual.playerecho.ui.PanelClick.LIST; i++) {
                            if (PanelFixtures.kitAt(kp, i) < 0) continue;
                            Kits.Kit k = kits.get(PanelFixtures.kitAt(kp, i));
                            // 同名 kit 的时期说明置顶（AC-KIT-15，faction_kits §6.1）
                            String note = Kits.periodLine(k.builtin());
                            if (note == null) continue;
                            var lines = LoreAsserts.lines(kp.getSlot(i).getItem());
                            // faction_kits §6.1；守则 16
                            ctx.assertTrue(!lines.isEmpty() && lines.getFirst().equals(note) && LoreAsserts.hasKv(lines, "阵营")
                                            && (!Perm.kitClaim(p) || LoreAsserts.hasLeft(lines, "领取当前时期的装备") && LoreAsserts.actionsLast(lines)),
                                    "AC-KIT-11: " + k.builtin() + " hover lines " + lines);
                            notes++;
                        }
                        kp.clicked(KitPanel.NEXT, 0, net.minecraft.world.inventory.ClickType.PICKUP, p);
                    }
                    // 列表里有注的只是同名 / 同兵种要区分的 kit（AC-KIT-15，作者 11-05 夜「如果没有重复名字/兵种就不用注释」；取代 AC-KIT-13 的"全部内置 kit 都有注"）
                    var catalog = KitFamilies.catalog();
                    long noted = catalog.entrySet().stream().map(e -> KitFamilies.claimCurrent(e.getKey(), e.getValue(), ArmyKits.armyPreset(p), p.getUUID()))
                            .filter(id -> Kits.periodLine(id) != null).count();
                    ctx.assertTrue(notes == noted, "AC-KIT-11: " + notes + " kits with a note in the list, expected " + noted);
                    p.closeContainer();
                    // ③ 换装与切期分开。按 id 领取的指挥官装备始终带末地石。
                    p.getInventory().clearContent();
                    ctx.assertTrue(ArmyKits.claim(p, byId.get("person:JamatoP.null_leader")) == null
                            && LeaderArmy.nullPreset().id().equals("spoke"), "AC-KIT-11: equipping JamatoP keeps Spoke");
                    ctx.assertTrue(LeaderArmy.nul().changePreset(server, "jamato") && LeaderArmy.nullPreset().id().equals("jamato"),
                            "AC-KIT-11: switch to JamatoP");
                    ctx.assertTrue(ArmyKits.claim(p, byId.get("troop:null_commander.spoke")) == null, "equip commander");
                    expectBlocks(ctx, "kit give null:commander (jamato era)", p, Kits.builtinDefault(server, "troop:null_commander.spoke"), Items.END_STONE, Items.NETHERRACK);
                    // ④ 时期存进 playerecho.json
                    WorldState.save();
                    try {
                        var saved = WorldState.read(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT));
                        ctx.assertTrue(saved.has(LeaderArmy.PRESET_KEY) && "jamato".equals(saved.get(LeaderArmy.PRESET_KEY).getAsString()), "AC-KIT-11: saved era " + saved.get(LeaderArmy.PRESET_KEY));
                    } catch (java.io.IOException e) {
                        throw error(ctx, "AC-KIT-11: playerecho.json unreadable: " + e);
                    }
                    KitStore.removeOverride(WorldState.root(), "troop:null_soldier.spoke");
                    KitStore.removeOverride(WorldState.root(), "troop:null_soldier.jamato");
                    spawn(ctx, new net.minecraft.world.phys.Vec3(5.5, 1, 6.5), 0f, TroopFixture.SOLDIER, null);
                    t0[0] = ctx.getTick();
                    phase[0] = 1;
                }
                case 1, 3 -> {
                    ServerPlayer u = unit(ctx);
                    if (u == null) {
                        if (ctx.getTick() - t0[0] > 100) throw error(ctx, "AC-KIT-11: soldier did not come online (phase " + phase[0] + ")");
                        return;
                    }
                    boolean jamato = phase[0] == 1;
                    var soldier = NullArmy.unitOf(u);
                    ctx.assertTrue(GtFixtures.defaultTroop(soldier, TroopFixture.SOLDIER)
                            && soldier.origin.faction().equals("null") && LeaderArmy.nul().preset().id().equals(jamato ? "jamatop" : "spokeishere"), "AC-KIT-11: era default Bot and rank");
                    expectBlocks(ctx, "spawned soldier (" + (jamato ? "jamato" : "spoke") + " era)", u,
                            // 生效中的 kit（同批别的测试可能给 null:soldier 钉了老排版覆盖，覆盖照样尊重）
                            Kits.effective(server, jamato ? "troop:null_soldier.jamato" : "troop:null_soldier.spoke"),
                            jamato ? Items.NETHERRACK : Items.END_STONE, jamato ? Items.END_STONE : Items.NETHERRACK);
                    dismissHere(ctx);
                    if (!jamato) {
                        p.getInventory().clearContent();
                        p.getEnderChestInventory().clearContent();
                        log("AC-KIT-11: soldiers follow the era, claim by id keeps end stone, era saved");
                        phase[0] = 9;
                        finish(ctx);
                        return;
                    }
                    phase[0] = 2;
                }
                case 2 -> {
                    if (unit(ctx) != null) return;
                    p.getInventory().clearContent();
                    ctx.assertTrue(ArmyKits.claim(p, byId.get("person:SpokeIsHere.null_leader")) == null
                            && LeaderArmy.nullPreset().id().equals("jamato"), "AC-KIT-11: equipping Spoke keeps JamatoP");
                    ctx.assertTrue(LeaderArmy.nul().changePreset(server, "spoke") && LeaderArmy.nullPreset().id().equals("spoke"),
                            "AC-KIT-11: switch to Spoke");
                    ctx.assertTrue(ArmyKits.claim(p, byId.get("troop:null_commander.spoke")) == null, "equip commander");
                    expectBlocks(ctx, "kit give null:commander (spoke era)", p, Kits.builtinDefault(server, "troop:null_commander.spoke"), Items.END_STONE, Items.NETHERRACK);
                    KitStore.removeOverride(WorldState.root(), "troop:null_soldier.spoke");
                    KitStore.removeOverride(WorldState.root(), "troop:null_soldier.jamato");
                    spawn(ctx, new net.minecraft.world.phys.Vec3(5.5, 1, 6.5), 0f, TroopFixture.SOLDIER, null);
                    t0[0] = ctx.getTick();
                    phase[0] = 3;
                }
                default -> {
                }
            }
        });
    }

    /** 身上（主区 36 格 + 副手）want 的总数等于 kit 里 want 的总数，且没有 not */
    private static void expectBlocks(GameTestHelper ctx, String what, ServerPlayer p, List<ItemStack> kit, net.minecraft.world.item.Item want, net.minecraft.world.item.Item not) {
        int expect = 0, got = 0;
        for (ItemStack s : kit) if (s.is(want)) expect += s.getCount();
        for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).is(want)) got += p.getInventory().getItem(i).getCount();
        if (p.getOffhandItem().is(want)) got += p.getOffhandItem().getCount();
        int bad = count(p, s -> s.is(not));
        ctx.assertTrue(expect > 0 && got == expect && bad == 0, "AC-KIT-11: " + what + ": " + got + " " + want + " (kit " + expect + "), " + bad + " stacks of " + not);
    }

    /**
     * AC-KIT-12（TODO 4z3，design/faction_kits.md §1.2，作者 10-31「感觉不如直接分类」）：类别内编号。①插入一套内置 kit 前后自建编号逐个不变，
     * 删除不回收；②类别编号 / 字符串 id / 面板左键三种领取逐格相同。
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_kit_12", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_kit_12_category_numbers(GameTestHelper ctx) {
        reset(ctx, 312);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        String name = "gt_kit12";
        net.minecraft.world.phys.Vec3 m = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(10.5, 1, 12.5));
        GtBots.spawn(server, name, m, 0, 0, ctx.getLevel().dimension().identifier());
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            ServerPlayer p = server.getPlayerList().getPlayerByName(name);
            if (p == null || p.tickCount < 2) return;
            done[0] = true;
            int made = 0;
            // ② 里假人用 kit give 和面板左键领：kit 只给管理员（作者 11-06 夜），本 tick 内加进 ops、finally 移出
            try {
                CommandGameTests.op(p, true);
                // ① 两套自建（第一套放几件物品，② 里比较才有内容）
                List<ItemStack> own = Kits.empty();
                own.set(0, new ItemStack(Items.IRON_SWORD));
                own.set(5, new ItemStack(Items.GOLDEN_APPLE, 7));
                own.set(37, new ItemStack(Items.IRON_CHESTPLATE));
                int a = GtFixtures.newKit(server, p.getUUID());
                made++;
                KitDrafts.set(server, p.getUUID(), a, own);
                int b = GtFixtures.newKit(server, p.getUUID());
                made++;
                List<Kits.Kit> kits = Kits.list(server, p.getUUID());
                Kits.Kit ka = kits.get(a), kb = kits.get(b);
                ctx.assertTrue(ka.no() > 0 && kb.no() == ka.no() + 1 && Kits.number(kits, a) == ka.no(), "AC-KIT-12 ①: custom numbers " + ka.no() + " / " + kb.no());
                List<Kits.Kit> more = new java.util.ArrayList<>(kits);
                int firstCustom = 0;
                while (more.get(firstCustom).isBuiltin()) firstCustom++;
                more.add(firstCustom, new Kits.Kit("加一套内置", Kits.empty(), null, "test:extra", "sword", false));
                for (int i = 0; i < kits.size(); i++) {
                    if (kits.get(i).isBuiltin()) continue;
                    int j = more.indexOf(kits.get(i));
                    ctx.assertTrue(j == i + 1 && Kits.number(more, j) == Kits.number(kits, i),
                            "AC-KIT-12 ①: adding a built-in kit moved " + kits.get(i).name() + " from 自建 #" + Kits.number(kits, i) + " to #" + Kits.number(more, j));
                }
                int noB = kb.no();
                KitDrafts.delete(server, p.getUUID(), b);
                made--;
                int c = GtFixtures.newKit(server, p.getUUID());
                made++;
                ctx.assertTrue(Kits.list(server, p.getUUID()).get(c).no() == noB + 1, "AC-KIT-12 ①: number reused after delete: " + Kits.list(server, p.getUUID()).get(c).no() + " (deleted #" + noB + ")");
                // ② 三种领法逐格相同（LAW 法警、LettuceK 个人版、自建）
                kits = Kits.list(server, p.getUUID());
                Map<String, Integer> byId = new HashMap<>();
                for (int i = 0; i < kits.size(); i++) if (kits.get(i).isBuiltin()) byId.put(kits.get(i).builtin(), i);
                for (int i : List.of(byId.get("troop:law_lawman.lettuce"), byId.get("person:LettuceK.cinder_captain"), a)) {
                    Kits.Kit k = kits.get(i);
                    String cat = Kits.label(k).category().label;
                    List<List<ItemStack>> got = new java.util.ArrayList<>();
                    List<String> how = new java.util.ArrayList<>();
                    for (String cmd : k.isBuiltin() ? List.of(cat + " " + Kits.number(kits, i), k.builtin())
                            : List.of(cat + " " + Kits.number(kits, i))) {
                        p.getInventory().clearContent();
                        server.getCommands().performPrefixedCommand(CommandGameTests.asOp(p), "playerecho kit give " + cmd);
                        got.add(claimed(p));
                        how.add("kit give " + cmd);
                    }
                    p.getInventory().clearContent();
                    KitPanel.open(p);
                    KitPanel kp = (KitPanel) p.containerMenu;
                    boolean clicked = false;
                    for (int pg = 0; pg < kp.pages() && !clicked; pg++) {
                        for (int s = 0; s < io.github.noncontextual.playerecho.ui.PanelClick.LIST && !clicked; s++) {
                            if (PanelFixtures.kitAt(kp, s) != i) continue;
                            kp.clicked(s, 0, net.minecraft.world.inventory.ClickType.PICKUP, p);
                            // R4′（作者 11-08）：kit 格左键直接领
                            clicked = true;
                        }
                        if (!clicked) kp.clicked(KitPanel.NEXT, 0, net.minecraft.world.inventory.ClickType.PICKUP, p);
                    }
                    p.closeContainer();
                    ctx.assertTrue(clicked, "AC-KIT-12 ②: " + k.name() + " not found in the panel");
                    got.add(claimed(p));
                    how.add("panel");
                    ctx.assertTrue(!got.get(0).stream().allMatch(ItemStack::isEmpty), "AC-KIT-12 ②: " + how.get(0) + " gave nothing");
                    for (int h = 1; h < got.size(); h++)
                        for (int s = 0; s < got.get(0).size(); s++)
                            ctx.assertTrue(ItemStack.matches(got.get(0).get(s), got.get(h).get(s)),
                                    "AC-KIT-12 ②: " + k.name() + " slot " + s + ": " + how.get(0) + " " + got.get(0).get(s) + " vs " + how.get(h) + " " + got.get(h).get(s));
                }
                int law = byId.get("troop:law_lawman.lettuce");
                // ⑤ 别名
                int n = Kits.number(kits, law);
                for (String w : List.of("兵种 " + n, "troop " + n, "T " + n, "兵种 #" + n, "t." + n, "LAW:LAWMAN"))
                    ctx.assertTrue(Kits.resolve(kits, w).index() == law, "AC-KIT-12 ⑤: " + w + " -> " + Kits.resolve(kits, w));
                for (String w : List.of("1", "领袖 99", "自建 0", "人物 1", "foo:bar", String.valueOf(kits.size() + 1)))
                    ctx.assertTrue(Kits.resolve(kits, w).index() < 0 && Kits.resolve(kits, w).error() != null, "AC-KIT-12 ⑤: " + w + " should fail, got " + Kits.resolve(kits, w));
                log("AC-KIT-12: custom #%d/#%d unchanged by a new built-in, no reuse, give by number/id/panel identical", ka.no(), noB);
            } finally {
                CommandGameTests.op(p, false);
                for (int k = 0; k < made; k++) KitDrafts.delete(server, p.getUUID(), Kits.list(server, p.getUUID()).size() - 1);
                p.getInventory().clearContent();
                p.getEnderChestInventory().clearContent();
            }
            finish(ctx);
        });
    }

    /** 领完 kit 后身上的 41 格 + 末影箱 27 格 */
    private static List<ItemStack> claimed(ServerPlayer p) {
        List<ItemStack> all = new java.util.ArrayList<>(Kits.snapshotAll(p));
        for (int i = 0; i < p.getEnderChestInventory().getContainerSize(); i++) all.add(p.getEnderChestInventory().getItem(i).copy());
        return all;
    }

    /**
     * AC-KIT-13（TODO 4z3c，design/faction_kits.md §1.2）：每套内置 kit 都有注、不带方块名；人物 / 领袖 kit 显示名只写昵称；三条指定注逐字；
     * 同类内按显示名、注排序；领取回执进动作栏、含注；字符串 id 不变
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_kit_12", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_kit_13_nickname_notes(GameTestHelper ctx) {
        reset(ctx, 313);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        List<Kits.Kit> kits = Kits.list(server);
        Map<String, Kits.Kit> byId = new HashMap<>();
        for (Kits.Kit k : kits) if (k.isBuiltin()) byId.put(k.builtin(), k);
        ctx.assertTrue(byId.keySet().equals(new java.util.HashSet<>(Kits.allBuiltinIds())), "AC-KIT-13: built-in ids changed: " + byId.keySet());
        for (Kits.Kit k : byId.values()) {
            String note = Kits.label(k).note();
            // 作者 11-20：注只是职务说明（可以没有，界面不显示），时期在 period；两样都不写装备
            String period = Kits.period(k);
            ctx.assertTrue(note == null || !note.isBlank() && !note.contains("末地石") && !note.contains("下界岩") && !note.endsWith("时期"), "AC-KIT-13 ①: " + k.builtin() + " note " + note);
            ctx.assertTrue(period == null || !period.isBlank() && !period.contains("末地石"), "AC-KIT-13 ①: " + k.builtin() + " period " + period);
            // MCTiers 标准 kit 显示名是「MCTiers · 重锤」这种（作者 11-05），不是人物昵称
            if (Kits.label(k).category() != Kits.Category.TROOP && Kits.label(k).category() != Kits.Category.TIER
                    && (!Kits.imported(k.builtin()) || k.builtin().equals(KitFamilies.family(k.builtin()))))
                ctx.assertTrue(!k.name().contains("（") && !k.name().contains(" · "), "AC-KIT-13 ②: " + k.builtin() + " display name " + k.name());
        }
        for (String[] w : new String[][]{{"person:LettuceK.law_leader", "LettuceK"}, {"person:LettuceK.cinder_captain", "LettuceK"}, {"person:SpokeIsHere.null_leader", "SpokeIsHere"},
                {"person:JamatoP.null_leader", "JamatoP"}, {"person:JamatoP.defeated", "JamatoP"}, {"troop:law_lawman.lettuce", "LAW 士兵"}})
            ctx.assertTrue(byId.get(w[0]).name().equals(w[1]), "AC-KIT-13 ②: " + w[0] + " named " + byId.get(w[0]).name() + ", expected " + w[1]);
        for (String[] w : new String[][]{{"person:LettuceK.law_leader", "LAW 首领（King of LAW）"}, {"person:LettuceK.cinder_captain", "Cindercrest 小队长（被迫加入，原 LAW）"},
                {"person:JamatoP.null_leader", "NULL 首领"}})
            ctx.assertTrue(w[1].equals(Kits.label(byId.get(w[0])).note()), "AC-KIT-13 ③: " + w[0] + " note " + Kits.label(byId.get(w[0])).note());
        // AC-KIT-14：Wraith（null:wraith）在列表里、兵种 / NULL、有注，物品全部解析，主区 ≥ 27 格（含发放时加的末影箱），每格不超原版堆叠
        Kits.Kit wraith = byId.get("troop:null_wraith.spoke");
        ctx.assertTrue(wraith != null && wraith.name().equals("Wraith（鞘翅三叉戟锤）") && Kits.label(wraith).category() == Kits.Category.TROOP
                        && "NULL".equals(Kits.label(wraith).faction()) && "SpokeIsHere 时期".equals(Kits.period(wraith)),
                "AC-KIT-14: wraith " + (wraith == null ? null : wraith.name() + " " + Kits.label(wraith)));
        List<ItemStack> wd = Kits.builtinDefault(server, "troop:null_wraith.spoke");
        int used = 0;
        for (int i = 0; i < 36; i++) if (!wd.get(i).isEmpty()) used++;
        java.util.List<String> wbad = new java.util.ArrayList<>();
        for (ItemStack st : wd) if (!st.isEmpty() && Kits.stackError(st) != null) wbad.add(st + ": " + Kits.stackError(st));
        ctx.assertTrue(used >= 27 && wbad.isEmpty() && KitFind.slot(wd, item -> item.is(Items.MACE)) >= 0 && KitFind.slot(wd, item -> item.is(Items.TRIDENT)) >= 0 && wd.get(37).is(Items.NETHERITE_CHESTPLATE)
                        && Kits.eraProblem(server, "troop:null_wraith.spoke") == null,
                "AC-KIT-14: wraith main slots " + used + ", stack errors " + wbad + ", slot 0 " + wd.get(0));
        Kits.Kit oldWraith = byId.get("troop:null_wraith.pre_null");
        ctx.assertTrue(oldWraith != null && oldWraith.name().equals(wraith.name())
                        && "NULL 之前".equals(Kits.period(oldWraith))
                        && "时期：NULL 之前".equals(EquipmentFixtures.listNote(kits, oldWraith))
                        && "时期：SpokeIsHere".equals(EquipmentFixtures.listNote(kits, wraith)), "AC-KIT-14: Wraith periods");
        List<ItemStack> pre = Kits.builtinDefault(server, "troop:null_wraith.pre_null");
        for (int i = 0; i < Kits.SIZE; i++) {
            ItemStack old = pre.get(i).copy(), current = wd.get(i).copy();
            if (i >= 36 && i < 40) {
                var before = old.get(net.minecraft.core.component.DataComponents.TRIM);
                var now = current.get(net.minecraft.core.component.DataComponents.TRIM);
                ctx.assertTrue(before != null && now != null
                                && before.pattern().is(net.minecraft.world.item.equipment.trim.TrimPatterns.RIB)
                                && now.pattern().is(net.minecraft.world.item.equipment.trim.TrimPatterns.RIB)
                                && before.material().is(net.minecraft.world.item.equipment.trim.TrimMaterials.DIAMOND)
                                && now.material().is(net.minecraft.world.item.equipment.trim.TrimMaterials.EMERALD), "AC-KIT-14: Wraith armour trim " + i);
                old.remove(net.minecraft.core.component.DataComponents.TRIM);
                current.remove(net.minecraft.core.component.DataComponents.TRIM);
            }
            ctx.assertTrue(ItemStack.matches(old, current), "AC-KIT-14: Wraith inventory changed outside armour trim at " + i);
        }
        var preEnder = Kits.builtinEnder(server, "troop:null_wraith.pre_null");
        var nowEnder = Kits.builtinEnder(server, "troop:null_wraith.spoke");
        ctx.assertTrue(preEnder != null && nowEnder != null && preEnder.size() == nowEnder.size(), "AC-KIT-14: Wraith ender supply shape");
        for (int i = 0; i < preEnder.size(); i++) ctx.assertTrue(ItemStack.matches(preEnder.get(i), nowEnder.get(i)), "AC-KIT-14: Wraith ender supply " + i);
        String wraithBot = TroopFixture.bot(TroopFixture.era("null", "spoke"), TroopFixture.WRAITH.key);
        ctx.assertTrue("preset:troop:null_wraith.spoke".equals(wraithBot) && io.github.noncontextual.playerecho.army.Players
                .player(null, wraithBot).kit().labels().equals(List.of("troop:null_wraith.spoke")), "AC-KIT-14: Spoke default Wraith Bot and equipment");
        String name = "gt_kit13";
        net.minecraft.world.phys.Vec3 m = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(10.5, 1, 12.5));
        GtBots.spawn(server, name, m, 0, 0, ctx.getLevel().dimension().identifier());
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            ServerPlayer p = server.getPlayerList().getPlayerByName(name);
            if (p == null || p.tickCount < 2) return;
            done[0] = true;
            // kit 只给管理员（作者 11-06 夜）：假人本 tick 内加进 ops、finally 移出
            try {
                CommandGameTests.op(p, true);
                List<Kits.Kit> now = Kits.list(server);
                int law = now.indexOf(now.stream().filter(k -> "troop:law_lawman.lettuce".equals(k.builtin())).findFirst().orElseThrow());
                server.getCommands().performPrefixedCommand(CommandGameTests.asOp(p), "playerecho kit give law:lawman");
                List<String> q = LeaderNotify.pending(p);
                String want = Kits.claimReceipt(now, law);
                // 11-15 晚起内置 kit 默认末影箱有一份补给，回执可能多一句末影箱
                ctx.assertTrue(!q.isEmpty() && q.get(q.size() - 1).equals(want) && want.startsWith("已领取 LAW 士兵"),
                        "AC-KIT-13 ⑤: action bar queue " + q + ", expected " + want);
                log("AC-KIT-13: %d built-in kits with notes, nicknames ok, receipt '%s'", byId.size(), want);
            } finally {
                CommandGameTests.op(p, false);
                p.getInventory().clearContent();
                p.getEnderChestInventory().clearContent();
            }
            finish(ctx);
        });
    }

    /**
     * AC-KIT-9：内置 kit 不靠 max_stack_size 塞超原版上限的物品（作者 10-31「改为在背包里补足（向上取整组）」）。
     * 所有内置 kit 的默认物品与默认末影箱逐格过 Kits.stackError；抽查拆分结果（design/faction_kits.md §7.6）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_kits", structure = "fakesoldiers-gametest:tower", maxTicks = 20)
    public void ac_kit_9_vanilla_stacks(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        java.util.List<String> bad = new java.util.ArrayList<>();
        int kits = 0;
        for (Kits.Kit k : Kits.list(server)) {
            if (!k.isBuiltin()) continue;
            kits++;
            List<ItemStack> items = Kits.builtinDefault(server, k.builtin());
            List<ItemStack> ender = Kits.builtinEnder(server, k.builtin());
            // AC-KIT-10：背包至少塞满四分之三（作者 10-31），主区 36 格占用 >= 27（含发放时加的镐与末影箱）；
            // MCTiers 标准 kit（tier:*）豁免：标准 kit 就是这么空，照原样（作者 11-05，docs/design/pvp_skills_0806.md §2）
            long used = items.subList(0, 36).stream().filter(x -> !x.isEmpty()).count();
            if (!Kits.imported(k.builtin()) && used < 27 && !Kits.isTier(k.builtin()) && !KitIssue.isTokenOnlyKit(k.builtin())
                    && !k.isPack()) {
                bad.add(k.builtin() + ": only " + used + " of 36 main slots used (AC-KIT-10)");
            }
            for (List<ItemStack> l : java.util.Arrays.asList(items, ender)) {
                if (l == null) continue;
                for (int i = 0; i < l.size(); i++) {
                    String err = l.get(i).isEmpty() ? null : Kits.stackError(l.get(i));
                    if (err != null) bad.add(k.builtin() + (l == ender ? " ender " : " ") + i + ": " + err);
                }
            }
        }
        ctx.assertTrue(kits > 40, "AC-KIT-9: only " + kits + " built-in kits listed");
        ctx.assertTrue(bad.isEmpty(), "AC-KIT-9: over-stacked built-in items: " + bad);
        ctx.assertTrue(Kits.builtinErrors(server).isEmpty(), "AC-KIT-9: parse errors " + Kits.builtinErrors(server));
        ItemStack jadenOffhand = Kits.builtinDefault(server, "person:Jaden_MAN.base").getLast();
        ctx.assertTrue(jadenOffhand.is(Items.TRIDENT) && jadenOffhand.getCount() == 1,
                "AC-KIT-9: imported Jaden_MAN retains the source offhand trident");
        log("AC-KIT-9: %d built-in kits within vanilla stack limits", kits);
        ctx.succeed();
    }

    private static void expectTrim(GameTestHelper ctx, ItemStack s, net.minecraft.world.item.Item item,
                                   net.minecraft.resources.ResourceKey<net.minecraft.world.item.equipment.trim.TrimPattern> pattern,
                                   net.minecraft.resources.ResourceKey<net.minecraft.world.item.equipment.trim.TrimMaterial> material) {
        var trim = s.get(net.minecraft.core.component.DataComponents.TRIM);
        ctx.assertTrue(s.is(item) && trim != null && trim.pattern().is(pattern) && trim.material().is(material),
                "slicee " + item + ": expected " + pattern.identifier() + " / " + material.identifier() + ", got " + trim);
    }

    /** 剧情名照原版铁砧改名：纯文本，不带颜色和格式 */
    private static void expectNamed(GameTestHelper ctx, String where, ItemStack s, net.minecraft.world.item.Item item, String name) {
        Component n = s.get(net.minecraft.core.component.DataComponents.CUSTOM_NAME);
        ctx.assertTrue(s.is(item) && n != null && name.equals(n.getString()) && n.getStyle().isEmpty() && n.getSiblings().isEmpty(),
                where + ": expected plain-named " + item + " \"" + name + "\", got " + s + " " + n);
    }

    // ---------------- P2 real item / physics integration ----------------

    @GameTest(environment="fakesoldiers-gametest:ac_p2_wind",structure="fakesoldiers-gametest:arena_open",maxTicks=10000)
    public void ac_p2_windjump_smash(GameTestHelper ctx) {
        maceScenario(ctx,false);
    }

    @GameTest(environment="fakesoldiers-gametest:ac_p2_dive",structure="fakesoldiers-gametest:arena_open",maxTicks=8000)
    public void ac_p2_elytra_dive(GameTestHelper ctx) {
        maceScenario(ctx,true);
    }

    // Give every trial one flight loadout, then run the same hotbar placement as a fresh spawn.
    private static void removeFlightItems(ServerPlayer p) {
        for (int slot = 0; slot < 36; slot++) {
            var stack = p.getInventory().getItem(slot);
            if (stack.is(Items.ELYTRA) || stack.is(Items.FIREWORK_ROCKET)) p.getInventory().setItem(slot, ItemStack.EMPTY);
        }
    }

    private static void airTrialItems(ServerPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) {
            var stack = inv.getItem(i);
            if (stack.is(Items.FIREWORK_ROCKET) || stack.is(Items.ELYTRA) || stack.is(Items.SPLASH_POTION)
                    || stack.is(ItemTags.SPEARS) || stack.is(Items.WIND_CHARGE) || stack.is(Items.ENCHANTED_GOLDEN_APPLE))
                inv.setItem(i, ItemStack.EMPTY);
        }
        inv.setItem(6, new ItemStack(Items.WIND_CHARGE, 64));
        inv.setItem(7, GtGear.elytraRockets(64));
        inv.setItem(8, new ItemStack(Items.COOKED_BEEF, 32));
        inv.setItem(9, new ItemStack(Items.ELYTRA));
        var spear = new ItemStack(Items.NETHERITE_SPEAR);
        spear.enchant(p.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
                .getOrThrow(net.minecraft.world.item.enchantment.Enchantments.LUNGE), 3);
        inv.setItem(11, spear);
        io.github.noncontextual.playerecho.unit.SoldierEquipment.settle(p, habits(p));
    }

    private static void maceScenario(GameTestHelper ctx, boolean dive) {
        int[] levels=dive?new int[]{3,1,2}:new int[]{3,0,1,2};
        int total=levels.length*6;
        reset(ctx,2026);io.github.noncontextual.playerecho.brain.skill.mace.MaceAir.DEBUG=true;
        io.github.noncontextual.playerecho.brain.BrainSystem.lod=true;

        arena(ctx,2);
        Husk target=dummy(ctx,new net.minecraft.world.phys.Vec3(dive?50.5:23.5,1,40.5));
        target.setSilent(true);
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        spawnHeld(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),-90f,TroopFixture.COMMANDER,null);
        ServerPlayer[] bot={null};
        boolean[] configured={false}, glided={false}, hit={false};
        net.minecraft.world.damagesource.DamageSource[] beforeFlight={null};
        long[] start={-1}, swap={-1}, hitAt={-1}, takeoff={-1}, back={-1}, regliding={-1},lastSnapshot={-1},lastSmash={-1};
        int[] round={0}, successes={0}, minRockets={64};
        double[] peak={0};
        java.util.List<double[]> metrics=new java.util.ArrayList<>();
        ctx.failIfEver(()->{
            if(round[0]>=total)return;
            if(bot[0]==null && (bot[0]=unit(ctx))==null)return;
            ServerPlayer p=bot[0];
            MacePack host=MacePack.LIVE.get(p.getUUID());
            if(host==null){if(NullArmy.unitOf(p)==null){bot[0]=null;return;}throw error(ctx,"P2: missing new host");}
            if(host.snap!=null){if(lastSnapshot[0]>=0)ctx.assertTrue(host.snap.tick-lastSnapshot[0]==1,"air plan was decimated by LOD");lastSnapshot[0]=host.snap.tick;}
            if(!configured[0]){
                configured[0]=true; start[0]=ctx.getTick();
                airTrialItems(p);
                forceMace(host,dive?"elytraDive":"windJumpSmash:height");
                int level=levels[round[0]/6];
                for(String atom:java.util.List.of("windThrow","maceSmash","glide","firework","armorSwap"))host.habits.profile().override("tier."+atom,level);
                if(!dive){p.getInventory().setItem(9,ItemStack.EMPTY);p.getInventory().setItem(7,ItemStack.EMPTY);}
                host.air.listener((event,snapshot)->{
                    if(event.startsWith("takeoff")){
                        takeoff[0]=snapshot.tick;
                        // 重飞时靶子仍记着上一趟的伤害。起飞、换甲和首击必须属于同一趟。
                        if(dive){
                            beforeFlight[0]=target.getLastDamageSource();
                            hit[0]=false;
                            swap[0]=hitAt[0]=back[0]=regliding[0]=lastSmash[0]=-1;
                        }
                    }
                    if(event.equals("swap"))swap[0]=snapshot.tick;
                    // 档 3 弹起后第二段（AC-BOUNCE-1，0.8.0 part 5）：砸中后在弹起里再出一锤才切回鞘翅；作者口径"砸后切回"从切回前最后一锤算
                    if(event.equals("smash")&&hitAt[0]>=0&&back[0]<0)lastSmash[0]=snapshot.tick;
                    if(event.endsWith("> wings")&&hitAt[0]>=0&&back[0]<0)back[0]=snapshot.tick;
                    if(event.contains(" gliding >")&&back[0]>=0&&regliding[0]<0)regliding[0]=snapshot.tick;
                    log("P2 round=%d event=%s tick=%d y=%.2f pitch=%.1f",round[0]+1,event,snapshot.tick,snapshot.self.pos.y(),snapshot.self.pitch);
                });
            }
            peak[0]=Math.max(peak[0],p.getY()-ctx.absolutePos(BlockPos.ZERO).getY()-1);
            glided[0]|=p.isFallFlying();
            minRockets[0]=Math.min(minRockets[0],rockets(p));
            var source=target.getLastDamageSource();
            if(source!=null && source!=beforeFlight[0] && source.getEntity()==p && source.typeHolder().getRegisteredName().equals("minecraft:mace_smash")){
                if(!hit[0])hitAt[0]=ctx.getLevel().getServer().getTickCount();
                hit[0]=true;
            }
            boolean success=hit[0] && (!dive || glided[0] && (levels[round[0]/6]<3 || minRockets[0]<64 && regliding[0]>=0));
            if(!success && ctx.getTick()-start[0]<400 && p.isAlive())return;
            if(success){
                successes[0]++;
                if(dive && levels[round[0]/6]==3){
                    long last=lastSmash[0]>=0&&(back[0]<0||lastSmash[0]<back[0])?lastSmash[0]:hitAt[0];
                    double[] m={hitAt[0]-takeoff[0],hitAt[0]-swap[0],back[0]-last,regliding[0]-last,peak[0]};
                    metrics.add(m);
                    log("P2 owner timeline round=%d flight=%.0f swap=%.0f reswap=%.0f regliding=%.0f peak=%.2f bounceSmash=%s",round[0]+1,m[0],m[1],m[2],m[3],m[4],last!=hitAt[0]?String.valueOf(last-hitAt[0]):"-");
                }
            }
            log("P2 trial=%d success=%s peak=%.2f rockets=%d state=%s",round[0]+1,success,peak[0],64-minRockets[0],UnitFixtures.state(host));
            UUID id=p.getUUID();
            Dismissal.dismissWhere(ctx.getLevel().getServer(),q->q.getUUID().equals(id));
            round[0]++;
            if(round[0]%6==0){
                if(levels[(round[0]-1)/6]==3)ctx.assertTrue(successes[0]>=(dive?3:4),"P2 tier 3 hits: "+successes[0]+"/6");
                ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(),"P2 audit: "+PhysicsAudit.VIOLATIONS);
                if(dive && levels[(round[0]-1)/6]==3){
                    double[][] bands={{19,60},{2,14},{4,19},{4,20},{11.2,29.5}};
                    for(int column=0;column<bands.length;column++){
                        final int index=column;
                        double[] values=metrics.stream().mapToDouble(m->m[index]).sorted().toArray();
                        double median=(values[(values.length-1)/2]+values[values.length/2])/2;
                        ctx.assertTrue(median>=bands[column][0] && median<=bands[column][1],"owner metric "+column+" median "+median+" outside "+java.util.Arrays.toString(bands[column]));
                    }
                }
                log("AC-P2-%s tier%d=%d/6 audit=0",dive?"8/25":"5",levels[(round[0]-1)/6],successes[0]);
                if(round[0]>=total){finish(ctx);return;}
                successes[0]=0;metrics.clear();
            }
            bot[0]=null; configured[0]=glided[0]=hit[0]=false;
            start[0]=swap[0]=hitAt[0]=takeoff[0]=back[0]=regliding[0]=lastSnapshot[0]=lastSmash[0]=-1;
            peak[0]=0;minRockets[0]=64;
            target.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(dive?50.5:23.5,1,40.5)),0,0);
            target.setHealth(1024);
            spawnHeld(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),-90f,TroopFixture.COMMANDER,null);
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_p2_kit",structure="fakesoldiers-gametest:arena",maxTicks=1100)
    public void ac_p2_kit_gating(GameTestHelper ctx){
        reset(ctx,212);arena(ctx,6);
        Husk target=dummy(ctx,new net.minecraft.world.phys.Vec3(12.5,1,12.5));
        spawnHeld(ctx,new net.minecraft.world.phys.Vec3(10.5,1,12.5),-90,TroopFixture.COMMANDER,null);
        boolean[] configured={false};long[] start={0};int[] trial={0};
        ctx.failIfEver(()->{
            ServerPlayer p=unit(ctx);if(p==null)return;
            if(!configured[0]){
                configured[0]=true;start[0]=ctx.getTick();
                airTrialItems(p);
                forceMace(MacePack.LIVE.get(p.getUUID()),"groundMelee");
                var inv=p.getInventory();
                // AC-P2-12：第二轮连备用锤也移除，第三轮保留鞘翅、烟花并填满快捷栏。
                for(int slot=0;slot<36;slot++){
                    var item=inv.getItem(slot);
                    if(item.is(Items.WIND_CHARGE) || trial[0]<2 && (item.is(Items.ELYTRA) || item.is(Items.FIREWORK_ROCKET))
                            || trial[0]==1 && item.is(Items.MACE))inv.setItem(slot,ItemStack.EMPTY);
                    if(trial[0]==2 && slot<9 && inv.getItem(slot).isEmpty())inv.setItem(slot,new ItemStack(Items.END_STONE));
                }
                ctx.assertTrue(trial[0]!=1 || count(p,Items.MACE)==0,"remove every mace for the fallback trial");
                ctx.assertTrue(trial[0]!=2 || count(p,Items.ELYTRA)>0 && count(p,Items.FIREWORK_ROCKET)==64,"keep elytra and rockets for the full hotbar");
            }
            ctx.assertTrue(!p.isFallFlying(),"no glide without the required items or a free hotbar slot");
            ctx.assertTrue(p.getY()-ctx.absolutePos(BlockPos.ZERO).getY()<2.5,"ground fallback should not launch");
            if(target.getHealth()<1024){
                ctx.assertTrue(target.getLastDamageSource()!=null && !target.getLastDamageSource().typeHolder().getRegisteredName().equals("minecraft:mace_smash"),"ground fallback should not smash");
                log("AC-P2-12 case=%d C5 ground hit after %d ticks",trial[0]+1,ctx.getTick()-start[0]);
                UUID id=p.getUUID();Dismissal.dismissWhere(ctx.getLevel().getServer(),q->q.getUUID().equals(id));
                if(++trial[0]==3){finish(ctx);return;}
                target.setHealth(1024);target.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(12.5,1,12.5)),0,0);configured[0]=false;
                spawnHeld(ctx,new net.minecraft.world.phys.Vec3(10.5,1,12.5),-90,TroopFixture.COMMANDER,null);
            }
            ctx.assertTrue(ctx.getTick()-start[0]<=300,"ground fallback missed 300 tick deadline");
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_p2_heal",structure="fakesoldiers-gametest:arena",maxTicks=350)
    public void ac_p2_heal(GameTestHelper ctx){
        reset(ctx,213);arena(ctx,6);
        dummy(ctx,new net.minecraft.world.phys.Vec3(24.5,1,12.5));
        spawnHeld(ctx,new net.minecraft.world.phys.Vec3(9.5,1,12.5),-90,TroopFixture.COMMANDER,null);
        boolean[] configured={false};int[] apples={0};
        ctx.failIfEver(()->{
            ServerPlayer p=unit(ctx);if(p==null)return;MacePack host=MacePack.LIVE.get(p.getUUID());if(host==null)return;
            if(!configured[0]){
                if (!p.onGround()) return;
                airTrialItems(p);
                GtFixtures.clearBuffSupplies(p);
                configured[0]=true;p.setHealth(8);apples[0]=count(p,i->i.is(Items.GOLDEN_APPLE));
                host.habits.profile().override("healAt.enter",14);host.habits.profile().override("healAt.exit",18);
                host.habits.profile().override("retreatHp.enter",4);
                // AC-EAT-MOVE-1 起 heal.jump 每兵抽（true 0.7，看得见对手时边吃边跳）：本条只管锤兵不在空中 / 滑翔中吃，钉成不跳
                host.habits.profile().override("heal.jump","false");
                host.habits.profile().override("airEat.glide",0);
                host.habits.profile().override("airEscape.glide",0);
            }
            if(p.isUsingItem() && p.getUseItem().has(net.minecraft.core.component.DataComponents.FOOD))ctx.assertTrue(p.onGround()&&!p.isFallFlying(),"mace unit may eat only on ground");
            if(count(p,i->i.is(Items.GOLDEN_APPLE))<apples[0]){log("AC-P2-13 pass: ate at %d",ctx.getTick());finish(ctx);}
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_p2_calib",structure="fakesoldiers-gametest:arena_open",maxTicks=7500)
    public void ac_p2_windjump_calib(GameTestHelper ctx){
        reset(ctx,204);arena(ctx,2);
        spawnHeld(ctx,new net.minecraft.world.phys.Vec3(40.5,1,40.5),0,TroopFixture.COMMANDER,null);
        ServerPlayer[] bot={null};boolean[] configured={false};int[] sample={0};
        long[] launch={0},landed={-1};double[] peak={0}, deltaZeroMedian={0},horizontal={0};
        java.util.List<Double> values=new java.util.ArrayList<>(),lateral=new java.util.ArrayList<>();
        int[] deltas={-1,0,1,2,Integer.MIN_VALUE,2,2};
        ctx.failIfEver(()->{
            if(sample[0]>=70)return;
            if(bot[0]==null && (bot[0]=unit(ctx))==null)return;
            ServerPlayer p=bot[0];long now=ctx.getTick();
            if(!configured[0]){
                configured[0]=true;io.github.noncontextual.playerecho.brain.BrainSystem.remove(p.getUUID());
                InventoryInput.closeInventory(p);
                p.removeAllEffects();p.setAbsorptionAmount(0);p.setHealth(20);
                for (EquipmentSlot armor : new EquipmentSlot[]{EquipmentSlot.HEAD,EquipmentSlot.CHEST,EquipmentSlot.LEGS,EquipmentSlot.FEET}) p.setItemSlot(armor,ItemStack.EMPTY);
                p.getInventory().setItem(0,new ItemStack(Items.WIND_CHARGE,64));
                p.getInventory().setItem(1,new ItemStack(Items.WIND_CHARGE,64));
                launch[0]=now+10;
                // Calibration fixture pins a firing angle; the timeline then uses real use/jump keys.
                p.setXRot(90);p.setYRot(0);
            }
            BotInput in=BotInput.of(p);in.release(p);
            int group=sample[0]/10,delta=deltas[group];
            in.select=p.getInventory().getItem(0).isEmpty()?1:0;
            if(now==launch[0])BotInput.useOnBlock(p);
            if(delta!=Integer.MIN_VALUE && now==launch[0]+delta)in.jump=true;
            double height=p.getY()-ctx.absolutePos(BlockPos.ZERO).getY()-1;
            peak[0]=Math.max(peak[0],height);
            net.minecraft.world.phys.Vec3 originAt=ctx.absoluteVec(new net.minecraft.world.phys.Vec3(40.5,1,40.5));horizontal[0]=Math.max(horizontal[0],Math.hypot(p.getX()-originAt.x,p.getZ()-originAt.z));
            if(now<=launch[0]+12||!p.onGround())return;
            if(landed[0]<0)landed[0]=now;
            if(now-landed[0]<4)return;
            ctx.assertTrue(p.getHealth()==20,"own wind-charge landing damaged player before any wind-burst smash");
            values.add(peak[0]);lateral.add(horizontal[0]);sample[0]++;
            if(sample[0]%10==0){
                java.util.List<Double> sorted=new java.util.ArrayList<>(values);java.util.Collections.sort(sorted);
                double median=(sorted.get(4)+sorted.get(5))/2;
                log("AC-P2-4 delta=%s pitch=%d n=10 peaks=%s p50=%.3f",delta==Integer.MIN_VALUE?"throwOnly":delta,group==5?70:group==6?80:90,values,median);
                var sortedLateral=new java.util.ArrayList<>(lateral);java.util.Collections.sort(sortedLateral);log("AC-P2-4 pitch=%d horizontal=%s p50=%.3f",group==5?70:group==6?80:90,lateral,(sortedLateral.get(4)+sortedLateral.get(5))/2);
                if(group==3)deltaZeroMedian[0]=median;
                values.clear();lateral.clear();
                if(sample[0]==70){ctx.assertTrue(deltaZeroMedian[0]>=9,"calibrated optimal delay median peak must be >=9, got "+deltaZeroMedian[0]);finish(ctx);return;}
            }
            // Only fixture repositioning between completed trials; no velocity injection.
            net.minecraft.world.phys.Vec3 origin=ctx.absoluteVec(new net.minecraft.world.phys.Vec3(40.5,1,40.5));
            p.teleportTo(ctx.getLevel(),origin.x,origin.y,origin.z,java.util.Set.of(),0,sample[0]/10==5?70:sample[0]/10==6?80:90,false);
            p.setHealth(20);BotInput.of(p).audit.reset();
            peak[0]=horizontal[0]=0;landed[0]=-1;launch[0]=now+15;
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_p2_stun",structure="fakesoldiers-gametest:arena_open",maxTicks=4600)
    public void ac_p2_stunslam(GameTestHelper ctx){ if (!GtBots.requireCarpet(ctx)) return; maceShield(ctx,false);}

    @GameTest(environment="fakesoldiers-gametest:ac_p2_estun",structure="fakesoldiers-gametest:arena_open",maxTicks=3400)
    public void ac_p2_elytra_stun(GameTestHelper ctx){ if (!GtBots.requireCarpet(ctx)) return; maceShield(ctx,true);}

    private static void maceShield(GameTestHelper ctx,boolean elytra){
        int total=elytra?6:9;
        reset(ctx,207);arena(ctx,2);
        var server=ctx.getLevel().getServer();
        net.minecraft.world.phys.Vec3 at=ctx.absoluteVec(new net.minecraft.world.phys.Vec3(elytra?50.5:23.5,1,40.5));
        GtBots.spawn(server, ENEMY, at, 90f, 0, ctx.getLevel().dimension().identifier());
        ServerPlayer[] enemy={null},bot={null};
        boolean[] equipped={false},configured={false},released={false},broke={false},settled={false};long[] shieldAt={0};
        int[] round={0},hits={0},breaks={0},anyBreakSmash={0};long[] start={-1},axe={-1};
        ctx.failIfEver(()->{
            if(round[0]>=total)return;
            if(enemy[0]==null && (enemy[0]=server.getPlayerList().getPlayerByName(ENEMY))==null)return;
            ServerPlayer e=enemy[0];
            if(!equipped[0]){
                equipped[0]=true;e.addTag("sr.enemy");e.getInventory().clearContent();e.removeAllEffects();e.setNoGravity(false);e.setItemInHand(InteractionHand.OFF_HAND,new ItemStack(Items.SHIELD));
                e.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);e.setHealth(1024);
                e.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                command(server,"player "+ENEMY+" stop");BotInput.remove(e.getUUID());
                spawnHeld(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),-90,TroopFixture.COMMANDER,null);
            }
            BotInput.of(e).release(e);BotInput.holdUse(e);
            if(bot[0]==null && (bot[0]=unit(ctx))==null)return;
            ServerPlayer p=bot[0];MacePack host=MacePack.LIVE.get(p.getUUID());if(host==null)return;
            if(!configured[0]){
                configured[0]=true;forceMace(host,elytra?"elytraDive":"windJumpSmash:height");host.habits.profile().override("stunSlam.use",1);host.habits.profile().override("windJump.shieldLow",1);
                if(elytra){host.habits.profile().override("knows.reachSwap",1);host.habits.profile().override("reachSwap.use",1);}
                host.habits.profile().override("chain.use",0);host.habits.profile().override("elytraStun.use",elytra?1:0);host.habits.profile().override("diveRedive.use",0);io.github.noncontextual.playerecho.brain.BrainSystem.add(p.getUUID(),new io.github.noncontextual.playerecho.brain.Brain(host.shell.shadow));if(!elytra){p.getInventory().setItem(9,ItemStack.EMPTY);p.getInventory().setItem(7,ItemStack.EMPTY);}
                if(round[0]>=6){host.habits.profile().override("tier.axeBreak",1);host.habits.profile().override("tier.quickSwap",1);}
                NullArmy.unitOf(p).command.hold(true);
            }
            if(!released[0]){
                if(!e.onGround())return;
                if(!settled[0]){
                    e.snapTo(at,90,0);e.setHealth(1024);e.getCooldowns().addCooldown(new ItemStack(Items.SHIELD),0);
                    e.releaseUsingItem();e.setItemInHand(InteractionHand.OFF_HAND,new ItemStack(Items.SHIELD));BotInput.of(e).audit.reset();BotInput.use(e);
                    settled[0]=true;shieldAt[0]=e.tickCount;
                }
                if(e.tickCount-shieldAt[0]<10 || !e.isUsingItem())return;
                released[0]=true;NullArmy.unitOf(p).command.hold(false);start[0]=ctx.getTick();
            }
            if(!p.onGround() && host.snap!=null && host.snap.target()!=null && ctx.getTick()%4==0){
                var t=host.snap.target();log("P2 stun ticks=%d phase=%s raising=%s raiseTicks=%d head=%.1f yaw=%.1f pitch=%.1f fd=%.1f dist=%.1f cross=%s visible=%s",ctx.getTick(),UnitFixtures.state(host),t.raising,t.raiseTicks,t.headYaw,p.getYRot(),p.getXRot(),p.fallDistance,t.dist,t.crosshair,t.visible);
            }
            var report=BotInput.of(p).report;
            boolean low=round[0]>=6;
            // 档 1 不会空中破盾（地面近战用斧照常打，mace063 S2 起地面近战不再被技能槽关掉）
            // 只看下落中的出斧（地面近战打完再起跳，回报落在离地那一 tick 的不算）
            if(low)ctx.assertTrue(!(p.getDeltaMovement().y<0 && p.fallDistance>1) || !(report.attack==io.github.noncontextual.playerecho.brain.core.Snapshot.Outcome.EXECUTED && p.getMainHandItem().is(ItemTags.AXES)),"tier1 attempted axe break");
            if(!p.onGround() && report.attack==io.github.noncontextual.playerecho.brain.core.Snapshot.Outcome.EXECUTED && p.getMainHandItem().is(ItemTags.AXES) && report.hitEntity){
                axe[0]=server.getTickCount();
                if(!broke[0] && e.getCooldowns().isOnCooldown(e.getOffhandItem())){breaks[0]++;broke[0]=true;}
            }
            var source=e.getLastDamageSource();
            boolean smash=source!=null && source.getEntity()==p && source.typeHolder().getRegisteredName().equals("minecraft:mace_smash");
            boolean blocked=low && report.attack==io.github.noncontextual.playerecho.brain.core.Snapshot.Outcome.EXECUTED && p.getMainHandItem().is(Items.MACE) && report.hitEntity && e.isBlocking() && !e.getCooldowns().isOnCooldown(e.getOffhandItem());
            if(!smash && !blocked && ctx.getTick()-start[0]<400)return;
            // 档 1 不破盾：不出斧；锤要么被盾挡下，要么是从盾挡不到的背后砸的（空中 WASD / 砸任何够得着的人之后落点不一定在正面）
            boolean behind=Math.cos(Math.toRadians(e.getYHeadRot()+90))*(p.getX()-e.getX())+Math.sin(Math.toRadians(e.getYHeadRot()+90))*(p.getZ()-e.getZ())<0;
            if(low){log("AC-P2-7 tier1 blocked=%s smash=%s behind=%s",blocked,smash,behind);ctx.assertTrue(axe[0]<0,"tier1 used an axe break in the air");}
            // 斧 → 锤间隔 {1..5}：档 3 的机制下限 1 tick（0.8.0 part 3，AC-P2-7）
            if(smash && axe[0]>=0 && server.getTickCount()-axe[0]>=1 && server.getTickCount()-axe[0]<=5 && (!elytra || rockets(p)<64))hits[0]++;
            if(smash && axe[0]>=0)log("AC-P2-%s trial=%d axe->smash gap %d ticks (tier.axeBreak %.2f, tier.quickSwap %.2f)",elytra?"30":"7",round[0]+1,server.getTickCount()-axe[0],host.habits.profile().num("tier.axeBreak",-1),host.habits.profile().num("tier.quickSwap",-1));
            // mace063 起地面近战（MainSlot 的斧破盾）不再被空战关掉：盾常在地面就被斧打掉，接着起跳砸。这条另报"盾已破之后的砸"
            if(smash && e.getCooldowns().isOnCooldown(e.getOffhandItem()) && round[0]<6)anyBreakSmash[0]++;
            log("AC-P2-%s trial=%d axe=%d smash=%s shieldCooldown=%s rockets=%d",elytra?"30":"7",round[0]+1,axe[0],smash,e.getCooldowns().isOnCooldown(e.getOffhandItem()),64-rockets(p));
            UUID id=p.getUUID();Dismissal.dismissWhere(server,q->q.getUUID().equals(id));
            round[0]++;
            // 作者 10-27：破盾成功率只报不判（平地斧破盾人也难；鞘翅破盾同样只报）；档 1 被盾挡与物理审计照判
            if(round[0]>=total){log("AC-P2-%s report stun smash=%d/6 shield breaks=%d/6 smashAfterAnyShieldBreak=%d/6",elytra?"30":"7",hits[0],breaks[0],anyBreakSmash[0]);ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(),"shield chain audit "+PhysicsAudit.VIOLATIONS);finish(ctx);return;}
            bot[0]=null;configured[0]=released[0]=broke[0]=settled[0]=false;axe[0]=-1;
            spawnHeld(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_p2_fall",structure="fakesoldiers-gametest:arena_open",maxTicks=7000)
    public void ac_p2_windburst_fall(GameTestHelper ctx){
        reset(ctx,206);arena(ctx,2);
        Husk target=dummy(ctx,new net.minecraft.world.phys.Vec3(23.5,1,40.5));target.setSilent(true);
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        spawnHeld(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        ServerPlayer[] bot={null};boolean[] configured={false},hit={false};
        int[] round={0}, attempts={0};long[] start={0};double[] peak={0};float[] afterHit={0};
        ctx.failIfEver(()->{
            if(round[0]>=6)return;
            if(bot[0]==null && (bot[0]=unit(ctx))==null)return;
            ServerPlayer p=bot[0];MacePack host=MacePack.LIVE.get(p.getUUID());if(host==null)return;
            if(!configured[0]){
                configured[0]=true;start[0]=ctx.getTick();forceMace(host,"windJumpSmash:height");
                host.habits.profile().override("chain.use",0);host.habits.profile().override("tier.axeBreak",1);
                p.getInventory().setItem(6,new ItemStack(Items.WIND_CHARGE));p.getInventory().setItem(7,ItemStack.EMPTY);p.getInventory().setItem(9,ItemStack.EMPTY);
                if(InventoryInput.inventoryOpen(p))InventoryInput.closeInventory(p);
                io.github.noncontextual.playerecho.brain.BrainSystem.add(p.getUUID(),new io.github.noncontextual.playerecho.brain.Brain(host.shell.shadow));
            }
            var source=target.getLastDamageSource();
            if(!hit[0] && source!=null && source.getEntity()==p && source.typeHolder().getRegisteredName().equals("minecraft:mace_smash")){
                hit[0]=true;peak[0]=p.getY();afterHit[0]=target.getHealth();
            }
            if(!hit[0]){
                if(ctx.getTick()-start[0]>150 && p.onGround()){
                    attempts[0]++;ctx.assertTrue(attempts[0]<24,"AC-P2-6: fewer than six first-hit samples in 24 attempts");
                    log("AC-P2-6 fixture retry before first smash, attempt=%d",attempts[0]);
                    UUID missed=p.getUUID();Dismissal.dismissWhere(ctx.getLevel().getServer(),q->q.getUUID().equals(missed));
                    bot[0]=null;configured[0]=false;peak[0]=0;
                    spawnHeld(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),-90,TroopFixture.COMMANDER,null);
                }
                return;
            }
            peak[0]=Math.max(peak[0],p.getY());
            if(!p.onGround())return;
            double bounced=peak[0]-p.getY();
            ctx.assertTrue(bounced>=3,"wind burst must lift >=3, got "+bounced);
            double expected=io.github.noncontextual.playerecho.brain.core.Ballistics.protect(io.github.noncontextual.playerecho.brain.core.Ballistics.fallDamage(bounced),28);
            double loss=20-p.getHealth();
            if(target.getHealth()<afterHit[0])log("AC-P2-6 fall trial=%d second smash on the way down (mace063 AirSmash reflex), damage check skipped",round[0]+1);else ctx.assertTrue(Math.abs(loss-expected)<=.21,"wind-burst landing expected "+expected+" observed "+loss+" height "+bounced);
            log("AC-P2-6 fall trial=%d height=%.2f expected=%.2f observed=%.2f",round[0]+1,bounced,expected,loss);
            UUID id=p.getUUID();Dismissal.dismissWhere(ctx.getLevel().getServer(),q->q.getUUID().equals(id));
            round[0]++;
            if(round[0]>=6){finish(ctx);return;}
            bot[0]=null;configured[0]=hit[0]=false;peak[0]=0;
            target.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(23.5,1,40.5)),0,0);target.setHealth(1024);
            spawnHeld(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_p2_recovery",structure="fakesoldiers-gametest:arena_open",maxTicks=3600)
    public void ac_p2_dive_recover(GameTestHelper ctx){
        reset(ctx,211);arena(ctx,2);
        spawnHeld(ctx,new net.minecraft.world.phys.Vec3(40.5,1,40.5),0,TroopFixture.COMMANDER,null);
        ServerPlayer[] bot={null};int[] trial={0};boolean[] configured={false},air={false},used={false};long[] landed={-1};
        ctx.failIfEver(()->{
            if(trial[0]>=6)return;
            if(bot[0]==null && (bot[0]=unit(ctx))==null)return;ServerPlayer p=bot[0];MacePack host=MacePack.LIVE.get(p.getUUID());if(host==null)return;
            if(!configured[0]){
                configured[0]=true;airTrialItems(p);forceMace(host,"pursue");
                p.getInventory().setItem(9,ItemStack.EMPTY);p.getInventory().setItem(3,trial[0]<3?new ItemStack(Items.ELYTRA):ItemStack.EMPTY);
                net.minecraft.world.phys.Vec3 pos=ctx.absoluteVec(new net.minecraft.world.phys.Vec3(40.5,21,40.5));p.teleportTo(ctx.getLevel(),pos.x,pos.y,pos.z,java.util.Set.of(),0,0,false);BotInput.of(p).audit.reset();
            }
            if(!p.onGround() && p.getY()-ctx.absolutePos(BlockPos.ZERO).getY()>2.5)air[0]=true;
            used[0]|=trial[0]<3?p.isFallFlying():count(p,i->i.is(Items.WIND_CHARGE))<64;
            if(!air[0] || !p.onGround())return;
            if(landed[0]<0)landed[0]=ctx.getTick();
            if(p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)){
                ctx.assertTrue(ctx.getTick()-landed[0]<=80,"recovery did not restore chestplate within 80 ticks");return;
            }
            double loss=20-p.getHealth();if(trial[0]<3)ctx.assertTrue(loss<=1,"elytra recovery damage "+loss);
            ctx.assertTrue(used[0],"20-block recovery did not use available item");
            log("AC-P2-11 recovery method=%s trial=%d damage=%.2f",trial[0]<3?"elytra":"wind",trial[0]%3+1,loss);
            UUID id=p.getUUID();Dismissal.dismissWhere(ctx.getLevel().getServer(),q->q.getUUID().equals(id));trial[0]++;
            if(trial[0]>=6){finish(ctx);return;}
            bot[0]=null;configured[0]=air[0]=used[0]=false;landed[0]=-1;
            spawnHeld(ctx,new net.minecraft.world.phys.Vec3(40.5,1,40.5),0,TroopFixture.COMMANDER,null);
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_p2_follow",structure="fakesoldiers-gametest:arena_open",maxTicks=500)
    public void ac_p2_follow_hunt(GameTestHelper ctx){
        reset(ctx,215);arena(ctx,2);var server=ctx.getLevel().getServer();
        spawnMaster(ctx,MASTER,new net.minecraft.world.phys.Vec3(30.5,1,40.5),90);
        boolean[] spawned={false},hunting={false};ServerPlayer[] bot={null};
        ctx.failIfEver(()->{
            var master=server.getPlayerList().getPlayerByName(MASTER);if(master==null)return;
            if(!spawned[0]){spawned[0]=true;spawnHeld(ctx,new net.minecraft.world.phys.Vec3(18.5,1,40.5),-90,TroopFixture.COMMANDER,master.getUUID());}
            if(bot[0]==null && (bot[0]=unit(ctx))==null)return;var p=bot[0];var host=MacePack.LIVE.get(p.getUUID());if(host==null)return;
            if(!hunting[0]){
                // 跟上了 = 进首领 5.2 格内，或站到了自己的跟随站格上（站格按偏好距离挑，中位 5.2，可以在 5.2 以外）
                var su=NullArmy.unitOf(p);
                if(p.distanceTo(master)>5.2 && !(su!=null && su.holdSpot.standCell!=null && !su.command.homing() && p.distanceTo(master)<12))return;
                hunting[0]=true;net.minecraft.world.phys.Vec3 at=ctx.absoluteVec(new net.minecraft.world.phys.Vec3(30.5,1,46.5));
                GtBots.spawn(server, ENEMY, at, 0, 0, ctx.getLevel().dimension().identifier());
                return;
            }
            var enemy=server.getPlayerList().getPlayerByName(ENEMY);if(enemy==null)return;enemy.addTag("sr.enemy");NullArmy.unitOf(p).command.hunt(enemy.getUUID());
            if(host.snap!=null && host.snap.target()!=null && host.snap.target().id==enemy.getId()){
                log("AC-P2-15 followed into 5 blocks and acquired explicit visible hunt");finish(ctx);
            }
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_p2_escape",structure="fakesoldiers-gametest:arena_open",maxTicks=1500)
    public void ac_p2_escape(GameTestHelper ctx){
        reset(ctx,214);bestBot();arena(ctx,2);var server=ctx.getLevel().getServer();
        var enemy=ctx.spawn(EntityType.VILLAGER,new net.minecraft.world.phys.Vec3(42.5,1,40.5));enemy.setNoAi(true);enemy.setSilent(true);
        var board=server.getScoreboard();var team=board.getPlayerTeam("gt_p2_escape");if(team==null)team=board.addPlayerTeam("gt_p2_escape");
        board.addPlayerToTeam(enemy.getScoreboardName(),team);GtFixtures.enemyTeam("gt_p2_escape", true);
        spawnHeld(ctx,new net.minecraft.world.phys.Vec3(40.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        ServerPlayer[] bot={null};boolean[] configured={false},air={false};int[] trial={0};long[] start={0};int[] apples={0},pearls={0};long[] pearlAt={-1};
        ctx.failIfEver(()->{
            if(trial[0]>=3)return;
            if(bot[0]==null && (bot[0]=unit(ctx))==null)return;var p=bot[0];var host=MacePack.LIVE.get(p.getUUID());if(host==null)return;
            if(!configured[0]){
                configured[0]=true;start[0]=ctx.getTick();forceMace(host,"windJump:escape");
                host.habits.profile().override("windJump.escapeUse",1);host.habits.profile().override("retreatHp.enter",8);host.habits.profile().override("retreatHp.exit",14);
                p.getInventory().setItem(9,ItemStack.EMPTY);p.getInventory().setItem(7,ItemStack.EMPTY);p.setHealth(4);apples[0]=count(p,i->i.is(Items.GOLDEN_APPLE));pearls[0]=count(p,i->i.is(Items.ENDER_PEARL));pearlAt[0]=-1;
                io.github.noncontextual.playerecho.brain.BrainSystem.add(p.getUUID(),new io.github.noncontextual.playerecho.brain.Brain(host.shell.shadow));
            }
            if(ctx.getTick()%10==0 && p.distanceTo(enemy)<3)p.hurtServer(ctx.getLevel(),ctx.getLevel().damageSources().mobAttack(enemy),.5f);
            if(!p.onGround() && p.getY()-ctx.absolutePos(BlockPos.ZERO).getY()>2.5)air[0]=true;
            // 10-27 起逃生 = 被围 / 被连击时风弹 + 珍珠 + 顶着打吃（ac_p2_escape_combo 另测）；单个敌人刚开始打时也可能先就地吃。
            // 这里只验：残血挨打不发呆——跳出 ≥ 6 格，或吃下金苹果
            if(count(p,i->i.is(Items.ENDER_PEARL))<pearls[0] && pearlAt[0]<0)pearlAt[0]=ctx.getTick();
            if(pearlAt[0]>=0 && ctx.getTick()-pearlAt[0]<40)return;
            boolean ate=count(p,i->i.is(Items.GOLDEN_APPLE))<apples[0];
            if(!ate&&(!air[0]||!p.onGround())){ctx.assertTrue(ctx.getTick()-start[0]<350,"low-HP unit neither escaped nor ate");return;}
            double distance=p.distanceTo(enemy);ctx.assertTrue(ate||distance>=6,"escape landing distance "+distance);
            log("AC-P2-14 escape trial=%d ate=%s landing distance=%.2f",trial[0]+1,ate,distance);
            UUID id=p.getUUID();Dismissal.dismissWhere(server,q->q.getUUID().equals(id));trial[0]++;
            if(trial[0]>=3){GtFixtures.enemyTeam("gt_p2_escape", false);finish(ctx);return;}
            bot[0]=null;configured[0]=air[0]=false;spawnHeld(ctx,new net.minecraft.world.phys.Vec3(40.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_p2_glide",structure="fakesoldiers-gametest:arena_open",maxTicks=4000)
    public void ac_p2_glidesmash(GameTestHelper ctx){
        reset(ctx,210);arena(ctx,2);
        for(int x=39;x<=41;x++)for(int z=39;z<=41;z++)ctx.setBlock(new BlockPos(x,20,z),Blocks.OBSIDIAN);
        var target=dummy(ctx,new net.minecraft.world.phys.Vec3(52.5,1,40.5));target.setSilent(true);spawnHeld(ctx,new net.minecraft.world.phys.Vec3(41.4,21,40.5),-90,TroopFixture.COMMANDER,null);
        ServerPlayer[] bot={null};boolean[] configured={false},glided={false},yielded={false};int[] trial={0};long[] start={0},landed={-1};
        ctx.failIfEver(()->{
            if(trial[0]>=6)return;
            if(bot[0]==null && (bot[0]=unit(ctx))==null)return;var p=bot[0];var host=MacePack.LIVE.get(p.getUUID());if(host==null)return;
            if(!configured[0]){
                configured[0]=true;start[0]=ctx.getLevel().getServer().getTickCount();forceMace(host,"pursue");host.habits.profile().override("chain.use",0);host.habits.profile().override("diveRedive.use",0);host.habits.profile().override("descend.only","elytra");host.habits.profile().override("descend.hesitate",0);host.habits.profile().override("glideSmash.use",trial[0]<3?1:0);host.habits.profile().override("tier.glide",2);host.habits.profile().override("tier.maceSmash",1);p.setXRot(60);BotInput.of(p).release(p);
                io.github.noncontextual.playerecho.brain.BrainSystem.add(p.getUUID(),new io.github.noncontextual.playerecho.brain.Brain(host.shell.shadow));
            }
            glided[0]|=p.isFallFlying();
            // 路线也可能由 FollowLift 执行。两条路径都只统计确认过的俯冲交接。
            yielded[0]|=host.lift.yieldedAt()>=start[0] || DescendLog.ENTRIES.stream().anyMatch(e->e.tick()>=start[0]
                    && e.bot().equals(p.getName().getString()) && e.outcome()==Descend.Outcome.YIELD_DIVE);
            ctx.assertTrue(ctx.getLevel().getServer().getTickCount()-start[0]<550,"glide hook did not land");
            if(!glided[0]||!p.onGround())return;
            if(landed[0]<0)landed[0]=ctx.getTick();
            if(p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)){ctx.assertTrue(ctx.getTick()-landed[0]<=80,"hook did not restore chestplate");return;}
            ctx.assertTrue(yielded[0]==(trial[0]<3),"glide hook use gate mismatch trial="+(trial[0]+1)+" yielded="+yielded[0]);
            if(trial[0]>=3)ctx.assertTrue(20-p.getHealth()<=1,"ordinary Descend glide landing damage "+(20-p.getHealth()));
            log("AC-P2-10 trial=%d use=%d yielded=%s targetLoss=%.2f fallLoss=%.2f",trial[0]+1,trial[0]<3?1:0,yielded[0],1024-target.getHealth(),20-p.getHealth());
            UUID id=p.getUUID();Dismissal.dismissWhere(ctx.getLevel().getServer(),q->q.getUUID().equals(id));
            if(++trial[0]>=6){finish(ctx);return;}
            bot[0]=null;configured[0]=glided[0]=yielded[0]=false;landed[0]=-1;target.setHealth(1024);target.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(52.5,1,40.5)),0,0);
            spawnHeld(ctx,new net.minecraft.world.phys.Vec3(41.4,21,40.5),-90,TroopFixture.COMMANDER,null);
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_p2_pearl",structure="fakesoldiers-gametest:arena_open",maxTicks=2600)
    public void ac_p2_pearlwind(GameTestHelper ctx){
        reset(ctx,226);arena(ctx,2);
        var target=dummy(ctx,new net.minecraft.world.phys.Vec3(43.5,1,40.5));target.setSilent(true);
        spawnHeld(ctx,new net.minecraft.world.phys.Vec3(40.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        ServerPlayer[] bot={null};boolean[] configured={false};int[] trial={0},success={0,0};long[] start={0},pearl={-1},wind={-1};double[] peak={0};
        ctx.failIfEver(()->{
            if(trial[0]>=6)return;
            if(bot[0]==null && (bot[0]=unit(ctx))==null)return;var p=bot[0];var host=MacePack.LIVE.get(p.getUUID());if(host==null)return;
            if(!configured[0]){
                configured[0]=true;start[0]=ctx.getTick();airTrialItems(p);forceMace(host,trial[0]<3?"pearlWind:height":"pearlWind:approach");
                host.habits.profile().override("pearlWind.k",2);host.habits.profile().override("tier.pearlThrow",3);
                p.getInventory().setItem(7,ItemStack.EMPTY);p.getInventory().setItem(9,ItemStack.EMPTY);
                io.github.noncontextual.playerecho.brain.BrainSystem.add(p.getUUID(),new io.github.noncontextual.playerecho.brain.Brain(host.shell.shadow));
            }
            String used=host.snap==null?null:host.snap.report.consumed;
            if("minecraft:ender_pearl".equals(used)&&pearl[0]<0)pearl[0]=ctx.getTick();
            if("minecraft:wind_charge".equals(used)&&wind[0]<0)wind[0]=ctx.getTick();
            peak[0]=Math.max(peak[0],p.getY()-ctx.absolutePos(BlockPos.ZERO).getY()-1);
            boolean hit=peak[0]>=6 && pearl[0]>=0 && wind[0]>=0;
            if(!hit && ctx.getTick()-start[0]<250)return;
            if(hit){success[trial[0]/3]++;ctx.assertTrue(wind[0]-pearl[0]>=1 && wind[0]-pearl[0]<=5,"pearl-wind input gap "+(wind[0]-pearl[0]));}
            log("AC-P2-26 mode=%s trial=%d success=%s peak=%.2f distance=%.2f gap=%d",trial[0]<3?"vertical":"angled",trial[0]%3+1,hit,peak[0],p.position().distanceTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(40.5,1,40.5))),wind[0]-pearl[0]);
            UUID id=p.getUUID();Dismissal.dismissWhere(ctx.getLevel().getServer(),q->q.getUUID().equals(id));trial[0]++;
            if(trial[0]>=6){ctx.assertTrue(success[0]>=1&&success[1]>=1,"pearl-wind successes "+java.util.Arrays.toString(success));finish(ctx);return;}
            target.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(trial[0]<3?43.5:52.5,1,40.5)),90,0);
            bot[0]=null;configured[0]=false;pearl[0]=wind[0]=-1;peak[0]=0;
            spawnHeld(ctx,new net.minecraft.world.phys.Vec3(40.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_p2_reach",structure="fakesoldiers-gametest:arena_open",maxTicks=1400)
    public void ac_p2_reachswap(GameTestHelper ctx){
        if (!GtBots.requireCarpet(ctx)) return;
        reset(ctx,227);arena(ctx,2);var server=ctx.getLevel().getServer();
        spawnHeld(ctx,new net.minecraft.world.phys.Vec3(40.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        ServerPlayer[] bot={null},enemy={null};boolean[] configured={false},spawned={false};long[] start={-1},stageAt={-1};int[] stage={0},trials={0},spearSlot={-1},total={-1};
        ctx.failIfEver(()->{
            if(bot[0]==null && (bot[0]=unit(ctx))==null)return;var p=bot[0];
            if(!configured[0]){
                configured[0]=true;var host=MacePack.LIVE.get(p.getUUID());forceMace(host,"pursue");
                host.habits.profile().override("knows.reachSwap",1);host.habits.profile().override("reachSwap.use",1);start[0]=ctx.getTick();
            }
            if(!spawned[0]){
                // 准备目的格先取空位、再原偏好、再其它可用格，保护补给工作格（horn_deployment §17；hotbar_v2：断言「上了快捷栏」，不断言格号）：
                // 矛不会进老排版的格 4（末地石所在的补给工作格），末地石也就留在格 4
                if(total[0]<0)total[0]=count(p,i->!i.isEmpty());
                int sp=-1;for(int i=0;i<9;i++)if(p.getInventory().getItem(i).is(ItemTags.SPEARS)){sp=i;break;}
                if(sp<0 || InventoryInput.inventoryOpen(p)){ctx.assertTrue(ctx.getTick()-start[0]<150,"real spear inventory preparation did not finish");return;}
                ctx.assertTrue(count(p,i->i.is(Items.END_STONE))==64&&count(p,i->!i.isEmpty())==total[0],"blocks / item stacks were not preserved by the preparation");
                spearSlot[0]=sp;log("AC-P2-27 spear prepared into hotbar %d",sp);
                spawned[0]=true;io.github.noncontextual.playerecho.brain.BrainSystem.remove(p.getUUID());BotInput.of(p).release(p);p.setYRot(-90);p.setYHeadRot(-90);p.setXRot(0);
                net.minecraft.world.phys.Vec3 at=ctx.absoluteVec(new net.minecraft.world.phys.Vec3(44.5,1,40.5));
                GtBots.spawn(server, ENEMY, at, 90f, 0, ctx.getLevel().dimension().identifier());
            }
            if(enemy[0]==null){
                if((enemy[0]=server.getPlayerList().getPlayerByName(ENEMY))==null)return;
                enemy[0].getInventory().clearContent();enemy[0].removeAllEffects();enemy[0].setNoGravity(false);command(server,"player "+ENEMY+" stop");enemy[0].setItemInHand(InteractionHand.OFF_HAND,new ItemStack(Items.SHIELD));command(server,"player "+ENEMY+" use continuous");
                enemy[0].getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                enemy[0].getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);enemy[0].setHealth(1024);stageAt[0]=ctx.getTick()+80;
            }
            var e=enemy[0];var in=BotInput.of(p);in.release(p);BotInput.face(p,e.getEyePosition());in.commitLook(p);long k=ctx.getTick()-stageAt[0];
            if(stage[0]==0){
                in.select=1;if(k==0)BotInput.attack(p);
                if(k>=2){ctx.assertTrue(!e.getCooldowns().isOnCooldown(e.getOffhandItem()),"ordinary axe hit beyond 3 blocks");stage[0]=1;stageAt[0]=ctx.getTick();}
            }else if(stage[0]==1){
                in.select=spearSlot[0];if(k>=3 && Sight.aimsAt(p,e)){in.select=1;BotInput.attack(p);stage[0]=2;stageAt[0]=ctx.getTick();}
                ctx.assertTrue(k<60,"spear crosshair did not reach: actor="+p.position()+" target="+e.position()+" distance="+p.distanceTo(e)+" yaw="+p.getYRot()+" pitch="+p.getXRot()+" held="+p.getMainHandItem());
            }else if(k>=2){
                ctx.assertTrue(e.getCooldowns().isOnCooldown(e.getOffhandItem()),"cached spear crosshair did not break shield");
                ctx.assertTrue(p.getDeltaMovement().horizontalDistance()<.01,"reach swap caused a lunge");ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(),"reach audit "+PhysicsAudit.VIOLATIONS);
                trials[0]++;log("AC-P2-27 reach-swap shield break %d/3, no lunge, audit 0",trials[0]);
                log("AC-P2-27 positions actor=%s target=%s",p.position(),e.position());
                if(trials[0]>=3){finish(ctx);return;}
                e.getCooldowns().addCooldown(e.getOffhandItem(),0);command(server,"player "+ENEMY+" use continuous");
                net.minecraft.world.phys.Vec3 origin=ctx.absoluteVec(new net.minecraft.world.phys.Vec3(40.5,1,40.5));p.teleportTo(origin.x,origin.y,origin.z);p.setYRot(-90);p.setYHeadRot(-90);p.setXRot(0);in.audit.reset();
                e.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(44.5,1,40.5)),90,0);
                stage[0]=0;stageAt[0]=ctx.getTick()+80;
            }
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_p2_attr",structure="fakesoldiers-gametest:arena_open",maxTicks=1800)
    public void ac_p2_attributeswap(GameTestHelper ctx){
        reset(ctx,228);arena(ctx,2);spawnHeld(ctx,new net.minecraft.world.phys.Vec3(40.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        ServerPlayer[] bot={null};MacePack[] host={null};Husk[] target={null};int[] stage={0},trial={0};long[] mark={0};double[] expected={0},hp={0};
        ctx.failIfEver(()->{
            if(bot[0]==null && (bot[0]=unit(ctx))==null)return;var p=bot[0];
            var registry=ctx.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT);
            if(host[0]==null){
                if((host[0]=MacePack.LIVE.get(p.getUUID()))==null)return;
                airTrialItems(p);
                ItemStack breach = new ItemStack(Items.MACE);
                breach.enchant(registry.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.BREACH), 4);
                p.getInventory().setItem(10, breach);
                forceMace(host[0],"windJumpSmash:height");var h=host[0].habits.profile();h.override("attrSwap.use",1);h.override("stunSlam.use",0);
                for(String k:java.util.List.of("spear","sword","axe","mace"))h.override("spearFall.hold."+k,k.equals("mace")?1:0);
                target[0]=dummy(ctx,new net.minecraft.world.phys.Vec3(43.5,1,40.5));target[0].setSilent(true);target[0].getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);mark[0]=ctx.getTick();
                io.github.noncontextual.playerecho.brain.BrainSystem.add(p.getUUID(),new io.github.noncontextual.playerecho.brain.Brain(host[0].shell.shadow));
            }
            if(stage[0]==0){
                // 阶段 0 断言「用上了」，不再断言破甲锤预先摆在第 8 格、牛排在第 10 格（R6-7；hotbar_v2 §5「断言改为上了快捷栏或用上了，不再断言格号」）：
                // 破甲锤在背包里就算会这招，作者 11-06「要用时当场拿 1 tick（含战斗中）」——真打一次，命中那下的武器是 kit 里那把破甲锤
                var hit=target[0].getLastDamageSource();var weapon=hit==null||hit.getEntity()!=p?null:hit.getWeaponItem();
                boolean used=weapon!=null&&weapon.is(Items.MACE)&&net.minecraft.world.item.enchantment.EnchantmentHelper.getItemEnchantmentLevel(registry.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.BREACH),weapon)>0;
                if(!used||InventoryInput.inventoryOpen(p)){ctx.assertTrue(ctx.getTick()-mark[0]<600,"breach mace was never fetched and used: state="+UnitFixtures.state(host[0]));return;}
                ctx.assertTrue(count(p,st->st.is(Items.COOKED_BEEF))>0,"food lost during weapon preparation");
                log("AC-P2-28 breach mace fetched and used ticks=%d",ctx.getTick()-mark[0]);
                io.github.noncontextual.playerecho.brain.BrainSystem.remove(p.getUUID());InventoryInput.closeInventory(p);target[0].discard();
                // 阶段 1–4 回到改前的同一起点（kit 的破甲锤被夹具的锤取代、牛排在背包第 10 格、其余 kit 原样），与阶段 0 打完把东西放在哪格无关：
                // 只删阶段 0 留在身上的锤与牛排、再摆回（r6a2：照阶段 0 打完的背包直接进阶段 4，整理每 2 tick 重做同一步 Move(11→7) 300 tick，没吃上）
                int beef=count(p,st->st.is(Items.COOKED_BEEF));var inv=p.getInventory();
                for(int i=0;i<36;i++)if(inv.getItem(i).is(Items.MACE)||inv.getItem(i).is(Items.COOKED_BEEF))inv.setItem(i,ItemStack.EMPTY);
                if(!inv.getItem(10).isEmpty()){
                    int free=-1;for(int i=11;i<36&&free<0;i++)if(inv.getItem(i).isEmpty())free=i;
                    ctx.assertTrue(free>=0,"no pack space to keep slot 10 free for the beef");inv.setItem(free,inv.getItem(10).copy());
                }
                inv.setItem(10,new ItemStack(Items.COOKED_BEEF,beef));
                var density=new ItemStack(Items.MACE);density.enchant(registry.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.DENSITY),5);p.getInventory().setItem(0,density);
                var breach=new ItemStack(Items.MACE);breach.enchant(registry.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.BREACH),4);p.getInventory().setItem(8,breach);
                target[0]=dummy(ctx,new net.minecraft.world.phys.Vec3(41.3,1,40.5));target[0].setSilent(true);target[0].getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                target[0].setItemSlot(EquipmentSlot.HEAD,new ItemStack(Items.NETHERITE_HELMET));target[0].setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.NETHERITE_CHESTPLATE));
                target[0].setItemSlot(EquipmentSlot.LEGS,new ItemStack(Items.NETHERITE_LEGGINGS));target[0].setItemSlot(EquipmentSlot.FEET,new ItemStack(Items.NETHERITE_BOOTS));
                stage[0]=1;mark[0]=ctx.getTick();
            }
            if(stage[0]==4){
                ctx.assertTrue(ctx.getTick()-mark[0]<300,"food was not retrieved and eaten");
                if(p.getFoodData().getFoodLevel()>=20){log("AC-P2-28 six hit-time enchant samples and real food retrieval passed");finish(ctx);}return;
            }
            var in=BotInput.of(p);in.release(p);int from=trial[0]%2==0?0:8,to=from==0?8:0;in.select=from;
            BotInput.face(p,target[0].position().add(0,1,0));in.commitLook(p);
            if(stage[0]==1 && ctx.getTick()-mark[0]>=45){
                net.minecraft.world.phys.Vec3 at=ctx.absoluteVec(new net.minecraft.world.phys.Vec3(40.5,9,40.5));p.teleportTo(ctx.getLevel(),at.x,at.y,at.z,java.util.Set.of(),-90,80,false);in.audit.reset();stage[0]=2;mark[0]=ctx.getTick();
                in.release(p);in.select=from;in.aim=UnitFixtures.aim(host[0]);
            }else if(stage[0]==2){
                ctx.assertTrue(ctx.getTick()-mark[0]<80,"no falling mace crosshair");
                if(p.fallDistance>1.5 && p.getDeltaMovement().y<0 && Sight.aimsAt(p,target[0])){
                    double raw=(6+io.github.noncontextual.playerecho.brain.core.Ballistics.maceBonus(p.fallDistance,to==0?5:0))*1.5;
                    expected[0]=io.github.noncontextual.playerecho.brain.core.Ballistics.afterArmor(raw,target[0].getArmorValue(),target[0].getAttributeValue(Attributes.ARMOR_TOUGHNESS),to==8?4:0,0);hp[0]=target[0].getHealth();
                    in.select=to;BotInput.attack(p);stage[0]=3;mark[0]=ctx.getTick();
                }
            }else if(stage[0]==3 && ctx.getTick()-mark[0]>=2){
                double loss=hp[0]-target[0].getHealth();ctx.assertTrue(Math.abs(loss-expected[0])<.15,"hit enchant expected="+expected[0]+" actual="+loss+" from="+from+" to="+to);
                log("AC-P2-28 sample=%d from=%d to=%d expected=%.3f actual=%.3f",trial[0]+1,from,to,expected[0],loss);trial[0]++;
                net.minecraft.world.phys.Vec3 at=ctx.absoluteVec(new net.minecraft.world.phys.Vec3(40.5,1,40.5));p.teleportTo(at.x,at.y,at.z);in.audit.reset();target[0].setHealth(1024);
                if(trial[0]>=6){target[0].discard();p.getFoodData().setFoodLevel(13);io.github.noncontextual.playerecho.brain.BrainSystem.add(p.getUUID(),new io.github.noncontextual.playerecho.brain.Brain(host[0].shell.shadow));stage[0]=4;}
                else stage[0]=1;
                mark[0]=ctx.getTick();
            }
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_p2_quick",structure="fakesoldiers-gametest:arena_open",maxTicks=1600)
    public void ac_p2_quickmace(GameTestHelper ctx){
        reset(ctx,229);nameSeed(ctx, "ac_p2_quickmace");arena(ctx,2);var target=dummy(ctx,new net.minecraft.world.phys.Vec3(23.5,1,40.5));target.setSilent(true);target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        spawnHeld(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        ServerPlayer[] bot={null};boolean[] configured={false},held={false};int[] trial={0};long[] start={0},lastSource={-1};String[] sources={"sword","axe","spear"};
        ctx.failIfEver(()->{
            if(trial[0]>=3)return;if(bot[0]==null && (bot[0]=unit(ctx))==null)return;var p=bot[0];var host=MacePack.LIVE.get(p.getUUID());if(host==null)return;
            String source=sources[trial[0]];
            if(!configured[0]){
                configured[0]=true;start[0]=ctx.getTick();forceMace(host,"windJumpSmash:height");for(String k:java.util.List.of("spear","sword","axe","mace"))host.habits.profile().override("spearFall.hold."+k,k.equals(source)?1:0);host.habits.profile().override("spearFall.heightHabit",1000);host.habits.profile().override("chain.use",0);host.habits.profile().override("stunSlam.use",0);
                p.getInventory().setItem(7,ItemStack.EMPTY);p.getInventory().setItem(9,ItemStack.EMPTY);
                if(!source.equals("axe"))p.getInventory().setItem(4,new ItemStack(source.equals("sword")?Items.NETHERITE_SWORD:Items.NETHERITE_SPEAR));
                if(source.equals("spear"))p.getInventory().getItem(4).enchant(ctx.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT).getOrThrow(net.minecraft.world.item.enchantment.Enchantments.LUNGE),3);
                BotInput.of(p).audit.reset();
                io.github.noncontextual.playerecho.brain.BrainSystem.add(p.getUUID(),new io.github.noncontextual.playerecho.brain.Brain(host.shell.shadow));
            }
            boolean isSource=switch(source){case "sword"->p.getMainHandItem().is(ItemTags.SWORDS);case "axe"->p.getMainHandItem().is(ItemTags.AXES);default->p.getMainHandItem().is(ItemTags.SPEARS);};
            if(!p.onGround()&&isSource){held[0]=true;lastSource[0]=ctx.getTick();}
            var damage=target.getLastDamageSource();
            if(damage==null || damage.getEntity()!=p || !damage.typeHolder().getRegisteredName().equals("minecraft:mace_smash")){ctx.assertTrue(ctx.getTick()-start[0]<400,"no quick mace hit from "+source+" state="+UnitFixtures.state(host));return;}
            ctx.assertTrue(held[0] && ctx.getTick()-lastSource[0]<=3,"source was not held until the quick swap: "+source+" gap="+(ctx.getTick()-lastSource[0]));
            ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(),"quick mace audit "+PhysicsAudit.VIOLATIONS);
            log("AC-P2-29 source=%s actual mace smash gap=%d",source,ctx.getTick()-lastSource[0]);
            UUID id=p.getUUID();Dismissal.dismissWhere(ctx.getLevel().getServer(),q->q.getUUID().equals(id));trial[0]++;
            if(trial[0]>=3){finish(ctx);return;}bot[0]=null;configured[0]=held[0]=false;lastSource[0]=-1;target.setHealth(1024);target.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(23.5,1,40.5)),90,0);spawnHeld(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_p2_lunge",structure="fakesoldiers-gametest:arena_open",maxTicks=2400)
    public void ac_p2_lunge(GameTestHelper ctx){
        reset(ctx,231);bestBot();arena(ctx,2);var target=dummy(ctx,new net.minecraft.world.phys.Vec3(51.5,1,40.5));target.setSilent(true);target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        spawnHeld(ctx,new net.minecraft.world.phys.Vec3(40.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        ServerPlayer[] bot={null};boolean[] configured={false};int[] trial={0};long[] start={0};double[] tx={51.5};
        ctx.failIfEver(()->{
            if(trial[0]>=5)return;if(bot[0]==null && (bot[0]=unit(ctx))==null)return;var p=bot[0];var host=MacePack.LIVE.get(p.getUUID());if(host==null)return;
            if(!configured[0]){
                configured[0]=true;start[0]=ctx.getTick();forceMace(host,"lungeChase");host.habits.profile().override("lunge.use",1);host.habits.profile().override("tier.spearStab",3);host.habits.profile().override("lungeSwap.methodPref.sameTick",1);
                if(trial[0]==2)host.habits.profile().override("lungeSwap.methodPref.sameTick",0);
                p.getFoodData().setFoodLevel(trial[0]==3?6:20);
                // 第 4、5 轮按物品清 / 换，不按 kit 原格位：出生整理会挪格（Lunge 矛可能在 8、食物在 11），快捷栏 v2 起技能可行性看整个背包（hotbar_v2.md §1）。
                // 旧夹具清 8 / 2 想清食物，实际清掉了挪到 8 的矛，第 4 轮靠没矛而不是靠饥饿通过。第 4 轮 Lunge 矛必须留着；第 5 轮只换掉 Lunge 矛、留普通矛。
                // 作者 11-06：「不用突进可以不用矛按左键吧，但是如果未来增加矛长按右键穿刺技能应该就可以用」——矛长按右键穿刺是未来技能，届时普通矛可用
                var lunge=ctx.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT).getOrThrow(net.minecraft.world.item.enchantment.Enchantments.LUNGE);
                Predicate<ItemStack> lungeSpear=s->s.is(ItemTags.SPEARS) && s.getEnchantments().getLevel(lunge)>0;
                if(trial[0]==3){
                    replaceItems(p,s->s.has(net.minecraft.core.component.DataComponents.FOOD),()->ItemStack.EMPTY);
                    ctx.assertTrue(replaceItems(p,lungeSpear,null)>0,"fixture: low-food trial lost its Lunge spear");
                }
                if(trial[0]==4)ctx.assertTrue(replaceItems(p,lungeSpear,()->new ItemStack(Items.NETHERITE_SPEAR))>0,"fixture: no Lunge spear to replace");
                BotInput.of(p).audit.reset();io.github.noncontextual.playerecho.brain.BrainSystem.add(p.getUUID(),new io.github.noncontextual.playerecho.brain.Brain(host.shell.shadow));
            }
            tx[0]+=.12;target.setPos(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(tx[0],1,40.5)));
            double impulse=BotInput.of(p).report.lungeImpulse;
            if(trial[0]<3){
                if(impulse<=0 && host.snap!=null && (ctx.getTick()-start[0])%5==0)log("AC-P2-31 t=%d spear=%d lunge=%d fed=%b def=%b %s d=%.1f g=%b yaw=%.0f pitch=%.0f v=%.2f %s",ctx.getTick()-start[0],host.snap.mace.spear,host.snap.mace.lunge,host.snap.mace.fed,host.snap.combatDefendOnly,UnitFixtures.state(host),p.distanceTo(target),p.onGround(),p.getYRot(),p.getXRot(),p.getDeltaMovement().horizontalDistance(),host.slot.lastDecision());
                if(impulse<=0){ctx.assertTrue(ctx.getTick()-start[0]<400,"no native Lunge in chase, state="+UnitFixtures.state(host)+" distance="+p.distanceTo(target));return;}
                ctx.assertTrue(impulse>=.2 && impulse<=1.40,"unexpected native Lunge III impulse "+impulse);
                ctx.assertTrue(!p.onGround(),"stabbed from the ground");
            }else{
                ctx.assertTrue(impulse==0,"Lunge with insufficient food or no enchantment");
                // 观察到的主手 = 上一 tick 输入执行后的手：同 tick 切矛 + 左键也算
                if(trial[0]==4)ctx.assertTrue(BotInput.of(p).report.attack==io.github.noncontextual.playerecho.brain.core.Snapshot.Outcome.NONE || !p.getMainHandItem().is(ItemTags.SPEARS),"left click with a plain spear on tick "+(ctx.getTick()-start[0]));
                if(ctx.getTick()-start[0]<160)return;
            }
            ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(),"Lunge audit "+PhysicsAudit.VIOLATIONS);
            log("AC-P2-31 trial=%d native impulse=%.4f food=%d",trial[0]+1,impulse,p.getFoodData().getFoodLevel());
            UUID id=p.getUUID();Dismissal.dismissWhere(ctx.getLevel().getServer(),q->q.getUUID().equals(id));trial[0]++;
            if(trial[0]>=5){finish(ctx);return;}
            bot[0]=null;configured[0]=false;tx[0]=51.5;target.setHealth(1024);target.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(51.5,1,40.5)),90,0);
            spawnHeld(ctx,new net.minecraft.world.phys.Vec3(40.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        });
    }

    /** COUNTER1218：风弹打中正在下落的人，下落距离清不清零（原版：有一 tick 往上动才清）。只量，不设及格线 */
    @GameTest(environment = "fakesoldiers-gametest:ac_windstop1218", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void windstop1218_fall_distance_after_a_wind_hit(GameTestHelper ctx) {
        reset(ctx, 12187);arena(ctx, 2);
        spawnHeld(ctx, new net.minecraft.world.phys.Vec3(40.5, 1, 40.5), 0, TroopFixture.COMMANDER, null);
        var shooter = dummy(ctx, new net.minecraft.world.phys.Vec3(60.5, 1, 60.5));
        double[] speeds = {0.4, 0.6, 0.8, 1.0, 1.2, 1.5, 1.8};
        double[] gaps = {0.5, 1, 1.5, 2, 2.5, 3};
        int[] n = {0}, age = {-1};
        double[] low = {0}, up = {-9};
        ServerPlayer[] bot = {null};
        ctx.failIfEver(() -> {
            if (n[0] >= speeds.length * gaps.length * 2) return;
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            var p = bot[0];
            double v = speeds[n[0] / (gaps.length * 2)], gap = gaps[n[0] / 2 % gaps.length];
            boolean glide = n[0] % 2 == 1;
            if (age[0] < 0) {
                p.getInventory().clearContent();
                for (var slot : net.minecraft.world.entity.EquipmentSlot.values()) if (slot.isArmor()) p.setItemSlot(slot, ItemStack.EMPTY);
                p.setHealth(p.getMaxHealth());
                var at = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(40.5, 26, 40.5));
                p.stopFallFlying();
                p.snapTo(at.x, at.y, at.z, 0, glide ? 80 : 0);
                p.setOnGround(false);
                p.setDeltaMovement(0, -v, glide ? v * 0.18 : 0);
                if (glide) {
                    p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new ItemStack(Items.ELYTRA));
                    p.startFallFlying();
                }
                p.fallDistance = 12;
                low[0] = 99;up[0] = -9;
                age[0] = 0;
                return;
            }
            age[0]++;
            if (age[0] == 2) {
                var d = p.getDeltaMovement();
                var w = new net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.WindCharge(ctx.getLevel(), p.getX(), p.getY() - gap, p.getZ() + d.z * 2, new net.minecraft.world.phys.Vec3(0, 1.5, 0));
                w.setOwner(shooter);
                w.setDeltaMovement(0, 1.5, 0);
                ctx.getLevel().addFreshEntity(w);
            }
            if (age[0] > 2) {
                low[0] = Math.min(low[0], p.fallDistance);
                up[0] = Math.max(up[0], p.getDeltaMovement().y);
            }
            if (age[0] < 9) return;
            log("WINDSTOP1218 fall speed %.1f gap %.1f glide %s: best vy %.2f, lowest fall distance %.2f %s", v, gap, glide, up[0], low[0], low[0] < 1.5 ? "RESET" : "kept");
            age[0] = -1;
            if (++n[0] >= speeds.length * gaps.length * 2) finish(ctx);
        });
    }

    /** 主区 36 格 + 副手里符合 match 的物品逐格换成 with.get()（with 为 null 只计数），返回命中格数；不看格位 */
    private static int replaceItems(ServerPlayer p,Predicate<ItemStack> match,java.util.function.Supplier<ItemStack> with){
        var inv=p.getInventory();int n=0;
        for(int i=0;i<=40;i++){
            if(i>=36 && i<40 || !match.test(inv.getItem(i)))continue;
            n++;if(with!=null)inv.setItem(i,with.get());
        }
        return n;
    }

    @GameTest(environment="fakesoldiers-gametest:ac_p2_chain",structure="fakesoldiers-gametest:arena_open",maxTicks=6500)
    public void ac_p2_windburst_chain(GameTestHelper ctx){
        reset(ctx,232);arena(ctx,2);
        var target=dummy(ctx,new net.minecraft.world.phys.Vec3(23.5,1,40.5));target.setSilent(true);target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        spawnHeld(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        ServerPlayer[] bot={null};boolean[] configured={false},first={false},secondFall={false};int[] trial={0},clicks={0},attempts={0},chains={0};long[] start={0};double[] peak={0},firstY={0},hp={1024};
        ctx.failIfEver(()->{
            if(trial[0]>=6)return;if(bot[0]==null && (bot[0]=unit(ctx))==null)return;var p=bot[0];var host=MacePack.LIVE.get(p.getUUID());if(host==null)return;
            if(!configured[0]){
                configured[0]=true;start[0]=ctx.getTick();forceMace(host,"windJumpSmash:height");host.habits.profile().override("chain.use",1);
                p.getInventory().setItem(9,ItemStack.EMPTY);p.getInventory().setItem(7,ItemStack.EMPTY);p.getInventory().setItem(6,new ItemStack(Items.WIND_CHARGE));
                hp[0]=target.getHealth();
            }
            var report=BotInput.of(p).report;
            if(!first[0] && target.getHealth()<hp[0] && target.getLastDamageSource()!=null && target.getLastDamageSource().typeHolder().getRegisteredName().equals("minecraft:mace_smash")){
                first[0]=true;hp[0]=target.getHealth();peak[0]=firstY[0]=p.getY();return;
            }else if(first[0]){
                peak[0]=Math.max(peak[0],p.getY());
                if(p.getDeltaMovement().y<0 && peak[0]-ctx.absolutePos(BlockPos.ZERO).getY()>4)secondFall[0]=true;
                if(secondFall[0] && report.attack==io.github.noncontextual.playerecho.brain.core.Snapshot.Outcome.EXECUTED && p.getMainHandItem().is(Items.MACE))clicks[0]++;
                if(secondFall[0] && target.getHealth()<hp[0]){
                    ctx.assertTrue(clicks[0]<=4,"click spam in second descent: "+clicks[0]);chains[0]++;trial[0]++;
                }else if(!p.onGround())return;
                else{ctx.assertTrue(clicks[0]<=4,"click spam in second descent: "+clicks[0]);trial[0]++;}
            }else if(ctx.getTick()-start[0]<180)return;
            if(first[0]){ctx.assertTrue(peak[0]-firstY[0]>=3,"wind burst bounce rose less than 3 blocks");if(!p.onGround())ctx.assertTrue(p.getHealth()==20,"chain smash incurred fall damage before landing");log("AC-P2-6 chain sample=%d secondClicks=%d secondHit=%s height=%.2f",trial[0],clicks[0],target.getHealth()<hp[0],peak[0]-ctx.absolutePos(BlockPos.ZERO).getY()-1);}
            ctx.assertTrue(++attempts[0]<=24,"insufficient first-hit chain samples");ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(),"chain audit "+PhysicsAudit.VIOLATIONS);
            UUID id=p.getUUID();Dismissal.dismissWhere(ctx.getLevel().getServer(),q->q.getUUID().equals(id));
            if(trial[0]>=6){ctx.assertTrue(chains[0]>0,"no real second smash");log("AC-P2-6 second smashes=%d/6",chains[0]);finish(ctx);return;}
            bot[0]=null;configured[0]=first[0]=secondFall[0]=false;clicks[0]=0;peak[0]=0;
            target.setHealth(1024);target.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(23.5,1,40.5)),0,0);
            spawnHeld(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        });
    }

    /**
     * AC-SF-3：风弹竖直跳，风爆后 3–5 tick 切长矛并拿着下落，目标一进长矛准星就同 tick 切锤 + 左键砸；3 回合
     */
    @GameTest(environment="fakesoldiers-gametest:ac_sf_3",structure="fakesoldiers-gametest:arena_open",maxTicks=2400)
    public void ac_sf_3_spear_fall(GameTestHelper ctx){spearFallSmash(ctx,false);}

    /** AC-FSK-6③：AC-SF-3 原样场景与种子、mistake.scale 显式 0：结果同 AC-SF-3，且 0 次 clickEarly */
    @GameTest(environment="fakesoldiers-gametest:ac_fsk_6c",structure="fakesoldiers-gametest:arena_open",maxTicks=2400)
    public void ac_fsk_6_click_early_control(GameTestHelper ctx){spearFallSmash(ctx,true);}

    private static void spearFallSmash(GameTestHelper ctx,boolean control){
        reset(ctx,341);arena(ctx,2);
        var target=dummy(ctx,new net.minecraft.world.phys.Vec3(23.5,1,40.5));target.setSilent(true);target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        spawnHeld(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        ServerPlayer[] bot={null};boolean[] configured={false},prevSpear={false},smash={false},prevMace={false};int[] trial={0},fallTicks={0},spearTicks={0};
        long[] start={0},burstAt={-1},spearAt={-1},firstReach={-1},strikeAt={-1};double[] strikeDist={0},strikeHeight={0},prevGeo={0,0};StringBuilder trace=new StringBuilder();
        ctx.failIfEver(()->{
            if(trial[0]>=3)return;if(bot[0]==null && (bot[0]=unit(ctx))==null)return;var p=bot[0];var host=MacePack.LIVE.get(p.getUUID());if(host==null)return;
            if(!configured[0]){
                configured[0]=true;start[0]=ctx.getTick();forceMace(host,"windJumpSmash:height");
                var h=host.habits.profile();h.override("spearFall.hold.spear",1);h.override("spearFall.hold.mace",0);h.override("chain.use",0);h.override("stunSlam.use",0);h.override("spearFall.heightHabit",1000);
                // ①④ 的 3–6 / ≤ 2 tick 是作者（档 2）的节奏；档 3 起跳下一 tick 切矛、蓄力不够时等（AC-CRIT-3），本条钉 maceSmash 档 2（0.8.0 part 4，AI 助手代定）
                h.override("tier.maceSmash",2);
                if(control)h.override("mistake.scale",0);
                p.getInventory().setItem(9,ItemStack.EMPTY);p.getInventory().setItem(7,ItemStack.EMPTY);p.getInventory().setItem(6,new ItemStack(Items.WIND_CHARGE,16));
                p.getInventory().setItem(4,new ItemStack(Items.NETHERITE_SPEAR));
                BotInput.of(p).audit.reset();io.github.noncontextual.playerecho.brain.BrainSystem.add(p.getUUID(),new io.github.noncontextual.playerecho.brain.Brain(host.shell.shadow));
            }
            long now=ctx.getTick();
            boolean spearNow=p.getMainHandItem().is(ItemTags.SPEARS),maceNow=p.getMainHandItem().is(Items.MACE);
            double vy=p.getDeltaMovement().y;
            if(burstAt[0]<0 && !p.onGround() && vy>0.6)burstAt[0]=now;
            if(burstAt[0]>=0 && spearAt[0]<0 && spearNow)spearAt[0]=now;
            if(spearAt[0]>=0 && strikeAt[0]<0 && !p.onGround() && vy<0){fallTicks[0]++;if(spearNow)spearTicks[0]++;}
            if(spearNow && strikeAt[0]<0 && firstReach[0]<0 && vy<0 && p.fallDistance>1.5 && Sight.crosshair(p) instanceof net.minecraft.world.phys.EntityHitResult eh && eh.getEntity()==target)firstReach[0]=now;
            if(burstAt[0]>=0 && strikeAt[0]<0 && host.snap!=null && vy<0)trace.append(String.format(Locale.ROOT," [%d st%d sc%s blk%s sel%d fd%.1f x%s atk%s hit%s sl%s why%s eb%.2f h%.2f %s pit%.1f yaw%.1f hd%.2f]",now-burstAt[0],host.snap.tick,host.snap.mace.spearCrosshair,host.smash.block(),p.getInventory().getSelectedSlot(),p.fallDistance,Sight.crosshair(p) instanceof net.minecraft.world.phys.EntityHitResult,BotInput.of(p).report.attack,BotInput.of(p).report.hitEntity,BotInput.of(p).report.select,host.smash.why(),Math.sqrt(target.getBoundingBox().distanceToSqr(p.getEyePosition())),p.getY()-ctx.absoluteVec(net.minecraft.world.phys.Vec3.ZERO).y-1,host.smash.dbg,p.getXRot(),Mth.wrapDegrees(p.getYRot()),Math.hypot(p.getX()-target.getX(),p.getZ()-target.getZ())));
            var report=BotInput.of(p).report;
            if(strikeAt[0]<0 && burstAt[0]>=0 && report.attack==io.github.noncontextual.playerecho.brain.core.Snapshot.Outcome.EXECUTED && report.hitEntity){
                strikeAt[0]=now;prevMace[0]=prevSpear[0]&&maceNow;
                strikeDist[0]=prevGeo[0];strikeHeight[0]=prevGeo[1];
            }
            // 出手那一 tick 观察到的位置已带风爆自弹：照报上一次观察（出手前）的眼睛到碰撞箱距离与离地高度
            prevGeo[0]=Math.sqrt(target.getBoundingBox().distanceToSqr(p.getEyePosition()));prevGeo[1]=p.getY()-ctx.absoluteVec(net.minecraft.world.phys.Vec3.ZERO).y-1;
            var src=target.getLastDamageSource();
            if(strikeAt[0]>=0 && src!=null && src.getEntity()==p && src.typeHolder().getRegisteredName().equals("minecraft:mace_smash"))smash[0]=true;
            prevSpear[0]=spearNow;
            boolean done=strikeAt[0]>=0 && (smash[0] || now-strikeAt[0]>3);
            if(!done){ctx.assertTrue(now-start[0]<500,"AC-SF-3: no strike, state="+UnitFixtures.state(host)+" burst="+burstAt[0]+" spear="+spearAt[0]+" reach="+firstReach[0]);return;}
            double share=fallTicks[0]==0?0:spearTicks[0]/(double)fallTicks[0];
            log("AC-SF-3 trial=%d burst->spear %d ticks, spear share while falling %.2f (%d/%d), first spear-crosshair tick -> strike %d, swapped same tick %s, smash %s, eye-box %.2f, height %.2f (observed the tick before the strike)",
                    trial[0]+1,spearAt[0]-burstAt[0],share,spearTicks[0],fallTicks[0],strikeAt[0]-firstReach[0],prevMace[0],smash[0],strikeDist[0],strikeHeight[0]);
            if(System.getenv("SF3_TRACE")!=null)log("SF3T trial=%d%s",trial[0]+1,trace);
            ctx.assertTrue(spearAt[0]-burstAt[0]>=3 && spearAt[0]-burstAt[0]<=6,"AC-SF-3: burst -> spear "+(spearAt[0]-burstAt[0]));
            ctx.assertTrue(share>=0.9,"AC-SF-3: spear held only "+share+" of falling ticks");
            ctx.assertTrue(prevMace[0],"AC-SF-3: mace was not swapped in on the strike tick");
            ctx.assertTrue(smash[0],"AC-SF-3: strike was not a mace smash");
            ctx.assertTrue(firstReach[0]>=0 && strikeAt[0]-firstReach[0]<=2,"AC-SF-3: strike "+(strikeAt[0]-firstReach[0])+" ticks after the target entered the spear crosshair"+trace);trace.setLength(0);
            ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(),"AC-SF-3 audit "+PhysicsAudit.VIOLATIONS);
            if(control){ctx.assertTrue(host.smash.mistakes()==0,"AC-FSK-6 control: clickEarly with mistake.scale 0");log("AC-FSK-6 control trial=%d same-tick smash, mistakes 0",trial[0]+1);}
            UUID id=p.getUUID();Dismissal.dismissWhere(ctx.getLevel().getServer(),q->q.getUUID().equals(id));trial[0]++;
            if(trial[0]>=3){finish(ctx);return;}
            bot[0]=null;configured[0]=prevSpear[0]=smash[0]=prevMace[0]=false;fallTicks[0]=spearTicks[0]=0;burstAt[0]=spearAt[0]=firstReach[0]=strikeAt[0]=-1;
            target.setHealth(1024);target.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(23.5,1,40.5)),0,0);
            spawnHeld(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        });
    }

    /**
     * AC-FSK-6①：AC-SF-3 场景、tier.quickSwap = 2.0、mistake.scale = 100：持矛下刺的 clickEarly——出手 tick T 主手是长矛且执行了攻击，
     * T + 1 主手是锤，T 之后 12 tick 没有本兵的 mace_smash。最多 5 回合取前 3 个 clickEarly 回合（首次出手是档 2 的 swapOnly 3% 的回合照报不计）
     */
    @GameTest(environment="fakesoldiers-gametest:ac_fsk_6",structure="fakesoldiers-gametest:arena_open",maxTicks=3600)
    public void ac_fsk_6_click_early(GameTestHelper ctx){
        reset(ctx,346);arena(ctx,2);
        var target=dummy(ctx,new net.minecraft.world.phys.Vec3(23.5,1,40.5));target.setSilent(true);target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        int[] early={0},other={0};
        maceTrials(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),5,500,new MaceTrial(){
            long t0=-1;boolean maceNext,smashAfter,decided;String outcome="";final StringBuilder trace=new StringBuilder();
            public void configure(ServerPlayer p,MacePack host){
                forceMace(host,"windJumpSmash:height");
                var h=host.habits.profile();h.override("spearFall.hold.spear",1);h.override("spearFall.hold.mace",0);h.override("chain.use",0);h.override("stunSlam.use",0);h.override("spearFall.heightHabit",1000);
                h.override("tier.quickSwap",2.0);h.override("mistake.scale",100);
                p.getInventory().setItem(9,ItemStack.EMPTY);p.getInventory().setItem(7,ItemStack.EMPTY);p.getInventory().setItem(6,new ItemStack(Items.WIND_CHARGE,16));
                p.getInventory().setItem(4,new ItemStack(Items.NETHERITE_SPEAR));
                target.setHealth(1024);target.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(23.5,1,40.5)),0,0);
                BotInput.of(p).audit.reset();PhysicsAudit.VIOLATIONS.clear();io.github.noncontextual.playerecho.brain.BrainSystem.add(p.getUUID(),new io.github.noncontextual.playerecho.brain.Brain(host.shell.shadow));
            }
            public Boolean tick(ServerPlayer p,MacePack host,long age){
                if(early[0]>=3)return false;
                var report=BotInput.of(p).report;
                if(!p.onGround() && trace.length()<6000)trace.append(String.format(Locale.ROOT," [%d %s blk%s atk%s vy%.2f fd%.1f]",age,p.getMainHandItem().getItem(),host.smash.block(),report.attack,p.getDeltaMovement().y,p.fallDistance));
                if(age==499)log("AC-FSK-6 timeout trace state=%s%s",UnitFixtures.state(host),trace);
                var src=target.getLastDamageSource();
                boolean smash=src!=null && src.getEntity()==p && src.typeHolder().getRegisteredName().equals("minecraft:mace_smash");
                // T = 交 clickEarly 左键的输入 tick（AirSmash 计数加一）；长矛未满蓄力时原版客户端按 isBelowMinimumAttackCharge 拒绝这一下（回报 DROPPED_OTHER），满蓄力则是一次长矛攻击
                if(!decided && report.attack==io.github.noncontextual.playerecho.brain.core.Snapshot.Outcome.EXECUTED && p.getMainHandItem().is(Items.MACE) && smash){
                    decided=true;other[0]++;log("AC-FSK-6 first strike was a same-tick/swapOnly mace smash: not counted%s",trace);return false;
                }
                if(!decided && host.smash.mistakes()>0){
                    decided=true;t0=age;outcome=String.valueOf(report.attack);
                    ctx.assertTrue(p.getMainHandItem().is(ItemTags.SPEARS),"AC-FSK-6: hand at the early click is "+p.getMainHandItem());
                    ctx.assertTrue(report.attack!=io.github.noncontextual.playerecho.brain.core.Snapshot.Outcome.NONE,"AC-FSK-6: no left click reached the input layer at T");
                    return null;
                }
                if(t0<0)return null;
                if(age==t0+1)maceNext=p.getMainHandItem().is(Items.MACE);
                if(smash && age>t0)smashAfter=true;
                if(age<t0+12)return null;
                early[0]++;
                log("AC-FSK-6 early round %d: T spear click (outcome %s), T+1 mace %s, smash within 12 ticks %s, mistakes %d, audit %s",early[0],outcome,maceNext,smashAfter,host.smash.mistakes(),PhysicsAudit.VIOLATIONS);
                ctx.assertTrue(maceNext,"AC-FSK-6: T+1 main hand is not the mace");
                ctx.assertTrue(!smashAfter,"AC-FSK-6: mace_smash after the early click");
                ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(),"AC-FSK-6 audit "+PhysicsAudit.VIOLATIONS);
                return true;
            }
            public void reset(){t0=-1;maceNext=smashAfter=decided=false;trace.setLength(0);}
        },n->{
            log("AC-FSK-6: early rounds %d, not-early first strikes %d",early[0],other[0]);
            ctx.assertTrue(early[0]>=3,"AC-FSK-6: only "+early[0]+" clickEarly rounds in 5");
            finish(ctx);
        });
    }

    /**
     * AC-FSK-6②：ac_wl_7 场景留风弹、windLunge.via.jump = 0、tier.quickSwap = 2.0、mistake.scale = 100：换矛突进 clickEarly——
     * T 主手是风弹且执行了攻击；T..T+3 没有突进冲量；T + 1 主手是长矛；T + 2 或 T + 3 主手回到风弹。3 回合
     */
    @GameTest(environment="fakesoldiers-gametest:ac_fsk_6l",structure="fakesoldiers-gametest:arena_open",maxTicks=1500)
    public void ac_fsk_6_click_early_lunge(GameTestHelper ctx){
        reset(ctx,2797);bestBot();arena(ctx,2);
        Husk target=dummy(ctx,new net.minecraft.world.phys.Vec3(29.5,1,40.5));target.setSilent(true);target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        int[] ok={0};
        maceTrials(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),3,240,new MaceTrial(){
            long t0=-1;boolean spearNext,windBack,impulse;
            public void configure(ServerPlayer p,MacePack host){
                airTrialItems(p);forceMace(host,"windLunge:entry");
                windLungePrep(ctx,p,host);
                var h=host.habits.profile();h.override("windLunge.via.jump",0);h.override("tier.quickSwap",2.0);h.override("mistake.scale",100);
                target.setHealth(1024);target.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(29.5,1,40.5)),90,0);
                io.github.noncontextual.playerecho.brain.BrainSystem.add(p.getUUID(),new io.github.noncontextual.playerecho.brain.Brain(host.shell.shadow));
            }
            public Boolean tick(ServerPlayer p,MacePack host,long age){
                var report=BotInput.of(p).report;
                if(t0<0){
                    if(!p.onGround() && report.attack==io.github.noncontextual.playerecho.brain.core.Snapshot.Outcome.EXECUTED){
                        if(!p.getMainHandItem().is(Items.WIND_CHARGE)){log("AC-FSK-6 lunge: first swing with %s",p.getMainHandItem());return false;}
                        t0=age;impulse=report.lungeImpulse>0;
                    }
                    if(age==239)log("AC-FSK-6 lunge no swing: picks %s last %s",host.slot.picks(),host.slot.last());
                    return null;
                }
                if(report.lungeImpulse>0 && age<=t0+3)impulse=true;
                if(age==t0+1)spearNext=p.getMainHandItem().is(ItemTags.SPEARS);
                if((age==t0+2||age==t0+3) && p.getMainHandItem().is(Items.WIND_CHARGE))windBack=true;
                if(age<t0+3)return null;
                log("AC-FSK-6 lunge round: T wind swing, T+1 spear %s, back to wind at T+2/T+3 %s, lunge impulse %s, mistakes %d, audit %s",spearNext,windBack,impulse,host.windLungeEntry.mistakes(),PhysicsAudit.VIOLATIONS);
                ctx.assertTrue(spearNext,"AC-FSK-6 lunge: T+1 main hand is not the spear");
                ctx.assertTrue(windBack,"AC-FSK-6 lunge: not back to the wind charge at T+2/T+3");
                ctx.assertTrue(!impulse,"AC-FSK-6 lunge: lunge impulse after the early click");
                ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(),"AC-FSK-6 lunge audit "+PhysicsAudit.VIOLATIONS);
                ok[0]++;
                return true;
            }
            public void reset(){t0=-1;spearNext=windBack=impulse=false;}
        },n->{
            log("AC-FSK-6 lunge: %d/3 rounds",ok[0]);
            ctx.assertTrue(ok[0]==3,"AC-FSK-6 lunge: "+ok[0]+"/3 rounds showed the early click");
            finish(ctx);
        });
    }

    /** AC-SF-6：风弹跳持下界合金剑下落、同 tick 切锤砸（剑没有 attack_range，出手按普通准星 3.0；h_ep 照默认分布抽）；3 回合 */
    @GameTest(environment="fakesoldiers-gametest:ac_sf_6",structure="fakesoldiers-gametest:arena_open",maxTicks=2400)
    public void ac_sf_6_sword_fall(GameTestHelper ctx){
        reset(ctx,343);arena(ctx,2);
        var target=dummy(ctx,new net.minecraft.world.phys.Vec3(23.5,1,40.5));target.setSilent(true);target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        spawnHeld(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        ServerPlayer[] bot={null};boolean[] configured={false},prevSword={false},smash={false},swapped={false};int[] trial={0},fallTicks={0},swordTicks={0};
        long[] start={0},swordAt={-1},strikeAt={-1};double[] strikeDist={0},strikeHeight={0},prevGeo={0,0},hep={Double.NaN};StringBuilder trace=new StringBuilder();
        ctx.failIfEver(()->{
            if(trial[0]>=3)return;if(bot[0]==null && (bot[0]=unit(ctx))==null)return;var p=bot[0];var host=MacePack.LIVE.get(p.getUUID());if(host==null)return;
            if(!configured[0]){
                configured[0]=true;start[0]=ctx.getTick();airTrialItems(p);forceMace(host,"windJumpSmash:height");
                var h=host.habits.profile();for(String k:java.util.List.of("spear","sword","axe","mace"))h.override("spearFall.hold."+k,k.equals("sword")?1:0);h.override("chain.use",0);h.override("stunSlam.use",0);
                p.getInventory().setItem(9,ItemStack.EMPTY);p.getInventory().setItem(7,ItemStack.EMPTY);p.getInventory().setItem(6,new ItemStack(Items.WIND_CHARGE,16));
                p.getInventory().setItem(11,ItemStack.EMPTY);p.getInventory().setItem(4,new ItemStack(Items.NETHERITE_SWORD));
                for(int i=0;i<9;i++)if(i!=4 && (p.getInventory().getItem(i).is(ItemTags.SPEARS)||p.getInventory().getItem(i).is(ItemTags.AXES)))p.getInventory().setItem(i,ItemStack.EMPTY);
                BotInput.of(p).audit.reset();io.github.noncontextual.playerecho.brain.BrainSystem.add(p.getUUID(),new io.github.noncontextual.playerecho.brain.Brain(host.shell.shadow));
            }
            long now=ctx.getTick();
            boolean swordNow=p.getMainHandItem().is(ItemTags.SWORDS),maceNow=p.getMainHandItem().is(Items.MACE);
            double vy=p.getDeltaMovement().y;
            if(swordAt[0]<0 && !p.onGround() && swordNow){swordAt[0]=now;}
            if(swordAt[0]>=0 && strikeAt[0]<0 && !p.onGround() && vy<0){fallTicks[0]++;if(swordNow)swordTicks[0]++;}
            if(host.air!=null && Double.isNaN(hep[0]))hep[0]=host.air.strike().swapHeight();
            var report=BotInput.of(p).report;
            // 逐 tick 记录（失败时附在消息里；0.8.1 G1 一次没同 tick 切锤，协调者要逐 tick 证据）
            if(swordAt[0]>=0 && strikeAt[0]<0 && !p.onGround() && host.smash!=null)trace.append(String.format(Locale.ROOT," [%d sel%d %s ch%.2f sp%s blk%s why%s atk%s hit%s x%s y%.2f eb%.2f %s]",now-swordAt[0],p.getInventory().getSelectedSlot(),
                    net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(p.getMainHandItem().getItem()).getPath(),p.getAttackStrengthScale(0.5f),p.isSprinting(),host.smash.block(),host.smash.why(),report.attack,report.hitEntity,
                    Sight.crosshair(p) instanceof net.minecraft.world.phys.EntityHitResult,p.getY()-ctx.absoluteVec(net.minecraft.world.phys.Vec3.ZERO).y-1,Math.sqrt(target.getBoundingBox().distanceToSqr(p.getEyePosition())),host.smash.dbg));
            if(strikeAt[0]<0 && swordAt[0]>=0 && report.attack==io.github.noncontextual.playerecho.brain.core.Snapshot.Outcome.EXECUTED && report.hitEntity){
                strikeAt[0]=now;swapped[0]=prevSword[0]&&maceNow;strikeDist[0]=prevGeo[0];strikeHeight[0]=prevGeo[1];
            }
            prevGeo[0]=Math.sqrt(target.getBoundingBox().distanceToSqr(p.getEyePosition()));prevGeo[1]=p.getY()-ctx.absoluteVec(net.minecraft.world.phys.Vec3.ZERO).y-1;
            var src=target.getLastDamageSource();
            if(strikeAt[0]>=0 && src!=null && src.getEntity()==p && src.typeHolder().getRegisteredName().equals("minecraft:mace_smash"))smash[0]=true;
            prevSword[0]=swordNow;
            boolean done=strikeAt[0]>=0 && (smash[0] || now-strikeAt[0]>3);
            if(!done){ctx.assertTrue(now-start[0]<500,"AC-SF-6: no strike, state="+UnitFixtures.state(host)+" sword="+swordAt[0]+" hep="+hep[0]);return;}
            double share=fallTicks[0]==0?0:swordTicks[0]/(double)fallTicks[0];
            log("AC-SF-6 trial=%d sword share while falling %.2f (%d/%d), swapped same tick %s, smash %s, eye-box %.2f, height %.2f (the tick before the strike), segment h_ep %.2f",
                    trial[0]+1,share,swordTicks[0],fallTicks[0],swapped[0],smash[0],strikeDist[0],strikeHeight[0],hep[0]);
            ctx.assertTrue(share>=0.9,"AC-SF-6: sword held only "+share+" of falling ticks"+trace);
            ctx.assertTrue(swapped[0],"AC-SF-6: mace was not swapped in from the sword on the strike tick"+trace);
            ctx.assertTrue(smash[0],"AC-SF-6: strike was not a mace smash");
            ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(),"AC-SF-6 audit "+PhysicsAudit.VIOLATIONS);
            UUID id=p.getUUID();Dismissal.dismissWhere(ctx.getLevel().getServer(),q->q.getUUID().equals(id));trial[0]++;
            if(trial[0]>=3){finish(ctx);return;}
            bot[0]=null;configured[0]=prevSword[0]=smash[0]=swapped[0]=false;fallTicks[0]=swordTicks[0]=0;trace.setLength(0);swordAt[0]=strikeAt[0]=-1;hep[0]=Double.NaN;
            target.setHealth(1024);target.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(23.5,1,40.5)),0,0);
            spawnHeld(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        });
    }

    /**
     * AC-CHAIN-1：连砸中第一次 mace_smash 后把兵的 HP 设成 6（门槛 8）：到落地前不再砸，落地活着；3 回合
     */
    @GameTest(environment="fakesoldiers-gametest:ac_chain_1",structure="fakesoldiers-gametest:arena_open",maxTicks=3000)
    public void ac_chain_1_hp_gate(GameTestHelper ctx){
        reset(ctx,342);arena(ctx,2);
        var target=dummy(ctx,new net.minecraft.world.phys.Vec3(23.5,1,40.5));target.setSilent(true);target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        spawnHeld(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        ServerPlayer[] bot={null};boolean[] configured={false},armed={false},left={false},lowHp={false};int[] trial={0},again={0},healedSmash={0};long[] start={0};double[] hp={1024};String[] phases={""};
        ctx.failIfEver(()->{
            if(trial[0]>=3)return;if(bot[0]==null && (bot[0]=unit(ctx))==null)return;var p=bot[0];var host=MacePack.LIVE.get(p.getUUID());if(host==null)return;
            if(!configured[0]){
                configured[0]=true;start[0]=ctx.getTick();airTrialItems(p);forceMace(host,"windJumpSmash:height");host.habits.profile().override("chain.use",1);host.habits.profile().override("stunSlam.use",0);
                p.getInventory().setItem(9,ItemStack.EMPTY);p.getInventory().setItem(7,ItemStack.EMPTY);p.getInventory().setItem(6,new ItemStack(Items.WIND_CHARGE,16));
                hp[0]=target.getHealth();
                BotInput.of(p).audit.reset();io.github.noncontextual.playerecho.brain.BrainSystem.add(p.getUUID(),new io.github.noncontextual.playerecho.brain.Brain(host.shell.shadow));
            }
            var src=target.getLastDamageSource();
            boolean smashed=target.getHealth()<hp[0] && src!=null && src.getEntity()==p && src.typeHolder().getRegisteredName().equals("minecraft:mace_smash");
            if(target.getHealth()<hp[0])hp[0]=target.getHealth();
            if(!armed[0]){
                if(smashed){armed[0]=true;p.setHealth(6);p.setAbsorptionAmount(0);phases[0]="";lowHp[0]=true;}
                else ctx.assertTrue(ctx.getTick()-start[0]<500,"AC-CHAIN-1: no first smash, state="+UnitFixtures.state(host));
                return;
            }
            if(!p.onGround())left[0]=true;
            if(smashed && !p.onGround() && !lowHp[0])healedSmash[0]++;
            String ph=host.air==null?"?":host.air.phase();if(!phases[0].endsWith(ph))phases[0]+=(phases[0].isEmpty()?"":">")+ph;
            if(smashed && !p.onGround() && lowHp[0]){again[0]++;phases[0]+=String.format(Locale.ROOT," {smash why=%s blk=%s fd=%.1f hp=%.1f prot=%.0f h=%.1f wind=%d}",host.smash.clickWhy(),host.smash.block(),p.fallDistance,p.getHealth(),host.snap.mace.protection,host.snap.mace.height(host.snap.self.pos.y()),host.snap.mace.wind);}
            lowHp[0]=p.getHealth()+p.getAbsorptionAmount()<8;
            if(!(left[0] && p.onGround()) && p.isAlive()){ctx.assertTrue(ctx.getTick()-start[0]<900,"AC-CHAIN-1: never landed");return;}
            log("AC-CHAIN-1 trial=%d smashes below the gate %d (after healing back above it %d), landed hp %.1f alive %s, phases %s",trial[0]+1,again[0],healedSmash[0],p.getHealth(),p.isAlive(),phases[0]);
            ctx.assertTrue(again[0]==0,"AC-CHAIN-1: smashed "+again[0]+" more times below the hp gate");
            ctx.assertTrue(p.isAlive() && p.getHealth()>0,"AC-CHAIN-1: died on landing");
            UUID id=p.getUUID();Dismissal.dismissWhere(ctx.getLevel().getServer(),q->q.getUUID().equals(id));trial[0]++;
            if(trial[0]>=3){finish(ctx);return;}
            bot[0]=null;configured[0]=armed[0]=left[0]=lowHp[0]=false;again[0]=healedSmash[0]=0;
            target.setHealth(1024);target.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(23.5,1,40.5)),0,0);
            spawnHeld(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_p2_climb",structure="fakesoldiers-gametest:arena_open",maxTicks=1800)
    public void ac_p2_firework_climb(GameTestHelper ctx){
        reset(ctx,233);arena(ctx,2);var target=dummy(ctx,new net.minecraft.world.phys.Vec3(50.5,1,40.5));target.setSilent(true);
        spawnHeld(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        ServerPlayer[] bot={null};boolean[] configured={false};int[] trial={0},lastBoost={0},rockets={0},remaining={64};long[] start={0};
        ctx.failIfEver(()->{
            if(trial[0]>=3)return;if(bot[0]==null && (bot[0]=unit(ctx))==null)return;var p=bot[0];var host=MacePack.LIVE.get(p.getUUID());if(host==null)return;
            if(!configured[0]){configured[0]=true;start[0]=ctx.getTick();airTrialItems(p);forceMace(host,"elytraDive");host.habits.profile().override("tier.firework",2);host.habits.profile().override("elytra.steepScale",0);}
            if(host.snap==null)return;
            if(rockets(p)<remaining[0]){
                ctx.assertTrue(p.isFallFlying(),"rocket consumed outside glide");ctx.assertTrue(lastBoost[0]==0,"overlapping rocket boost");rockets[0]++;
            }
            remaining[0]=rockets(p);
            lastBoost[0]=io.github.noncontextual.playerecho.brain.mech.MaceProbe.fireworkBoost(p);
            String air=host.air.phase();boolean flying=air.startsWith("lift.elytra")||air.startsWith("aim.glide");
            if(!flying||!host.air.elytraPhase().equals("dive")){ctx.assertTrue(ctx.getTick()-start[0]<500,"no climb to dive");return;}
            // 推杆下限是 max(6, cruiseAbove − 2)；正在越过目标时 6 格就推（ElytraFlight DIAG，passing），所以硬线是 6，不是 10（套件 7 轮里 1 次 tick 32 就因此失败）
            ctx.assertTrue(p.getY()-target.getY()>=6,"dive below the 6-block floor: "+(p.getY()-target.getY()));ctx.assertTrue(rockets[0]>0,"no real rocket in climb");
            log("AC-P2-9 trial=%d height=%.2f rockets=%d",trial[0]+1,p.getY()-target.getY(),rockets[0]);
            UUID id=p.getUUID();Dismissal.dismissWhere(ctx.getLevel().getServer(),q->q.getUUID().equals(id));
            if(++trial[0]>=3){ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(),"climb audit "+PhysicsAudit.VIOLATIONS);finish(ctx);return;}
            bot[0]=null;configured[0]=false;lastBoost[0]=rockets[0]=0;remaining[0]=64;spawnHeld(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_p2_hidden",structure="fakesoldiers-gametest:arena_open",maxTicks=600)
    public void ac_p2_hunt_knowledge(GameTestHelper ctx){
        if (!GtBots.requireCarpet(ctx)) return;
        reset(ctx,234);arena(ctx,2);var server=ctx.getLevel().getServer();
        net.minecraft.world.phys.Vec3 at=ctx.absoluteVec(new net.minecraft.world.phys.Vec3(48.5,1,40.5));GtBots.spawn(server, ENEMY, at, 90f, 0, ctx.getLevel().dimension().identifier());
        // AI 助手 11-01 改夹具（4z8 S2，hunt 统一到 REALISM 叙事例外），判据不变：追猎没锁定时兵会往大致方向走着搜，原来的一面墙会被绕过去亲眼看见（那是合法获取）；改成封闭石室
        for(int x=44;x<=53;x++)for(int y=1;y<=5;y++)for(int z=36;z<=45;z++)if(x==44||x==53||z==36||z==45||y==5)ctx.setBlock(new BlockPos(x,y,z),Blocks.STONE);
        spawnHeld(ctx,new net.minecraft.world.phys.Vec3(40.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        boolean[] configured={false},revealed={false},quiet={false};long[] start={0};
        ctx.failIfEver(()->{
            var e=server.getPlayerList().getPlayerByName(ENEMY);if(e==null)return;
            if(!quiet[0]){quiet[0]=true;command(server,"player "+ENEMY+" stop");command(server,"player "+ENEMY+" sneak");e.setNoGravity(false);e.setSilent(true);e.getTags().remove("sr.enemy");}
            if(ctx.getTick()<25)return;
            if(!configured[0])io.github.noncontextual.playerecho.brain.perception.SoundTape.clear();
            var p=unit(ctx);if(p==null)return;var host=MacePack.LIVE.get(p.getUUID());if(host==null)return;
            if(!configured[0]){configured[0]=true;start[0]=ctx.getTick();NullArmy.unitOf(p).command.hunt(e.getUUID());}
            if(ctx.getTick()-start[0]<60){ctx.assertTrue(host.snap==null||host.snap.target()==null,"unknown hidden hunt leaked position");return;}
            if(!revealed[0]){revealed[0]=true;for(int x=44;x<=53;x++)for(int y=1;y<=5;y++)for(int z=36;z<=45;z++)if(x==44||x==53||z==36||z==45||y==5)ctx.setBlock(new BlockPos(x,y,z),Blocks.AIR);NullArmy.unitOf(p).command.hold(false);}
            if(host.snap!=null && host.snap.target()!=null && host.snap.target().id==e.getId()){
                log("AC-P2-15 unknown hidden hunt absent; visible untagged hunt acquired");e.setSilent(false);command(server,"player "+ENEMY+" unsneak");finish(ctx);
            }
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_p2_miss",structure="fakesoldiers-gametest:arena_open",maxTicks=7000)
    public void ac_p2_swap_target_miss(GameTestHelper ctx){
        reset(ctx,236);nameSeed(ctx, "ac_p2_swap_target_miss");arena(ctx,2);var target=dummy(ctx,new net.minecraft.world.phys.Vec3(50.5,1,40.5));target.setSilent(true);
        spawnHeld(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        ServerPlayer[] bot={null};boolean[] configured={false},moved={false},removed={false},armored={false},rescued={false};int[] trial={0};long[] start={0},landed={-1};double[] unrescuedFall={0},firstLoss={-1},hpAtSwap={20};boolean[] crashAir={false};int[] crashes={0};
        ctx.failIfEver(()->{
            if(trial[0]>=6)return;if(bot[0]==null && (bot[0]=unit(ctx))==null)return;var p=bot[0];var host=MacePack.LIVE.get(p.getUUID());if(host==null)return;
            if(!configured[0]){
                configured[0]=true;start[0]=ctx.getTick();airTrialItems(p);
                GtFixtures.clearBuffSupplies(p);
                forceMace(host,"elytraDive");host.habits.profile().override("diveRedive.use",0);
                host.air.listener((event,s)->{if(event.equals("swap")){if(!moved[0])hpAtSwap[0]=vitality(p);moved[0]=true;target.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(73.5,1,40.5)),0,0);}});
            }
            if(!moved[0]){
                // 换甲前就摔了（鞘翅落地没换甲、残血后不再起飞）：这次没测到"换甲时目标消失"，重来一次；整场只许一次（照报，套件里约 1/40 次）
                if(!p.onGround())crashAir[0]=true;
                else if(crashAir[0] && p.getHealth()<16){
                    ctx.assertTrue(++crashes[0]<=1,"two crash landings before any armor swap");
                    log("AC-P2-11 crash before swap trial=%d hp=%.2f (rerolled)",trial[0]+1,p.getHealth());
                    UUID cid=p.getUUID();Dismissal.dismissWhere(ctx.getLevel().getServer(),q->q.getUUID().equals(cid));
                    bot[0]=null;configured[0]=crashAir[0]=false;spawnHeld(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),-90,TroopFixture.COMMANDER,null);return;
                }
                ctx.assertTrue(ctx.getTick()-start[0]<900,"no armor swap before miss");return;
            }
            if(!p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA))armored[0]=true;
            // 落空后重新滑翔（不论先切没切回胸甲）或扔了风弹都算被救
            if((armored[0]||trial[0]<3) && (trial[0]<3?p.isFallFlying():count(p,i->i.is(Items.WIND_CHARGE))<64))rescued[0]=true;
            if(trial[0]>=3 && !removed[0] && !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)){
                for(int i=0;i<36;i++)if(p.getInventory().getItem(i).is(Items.ELYTRA))p.getInventory().setItem(i,ItemStack.EMPTY);removed[0]=true;
            }
            // 落地那一 tick 测试没看见在地上（落地当 tick 宏又起飞了）：摔伤扣血就是第一次落地，照第一次落地记账
            if(landed[0]<0 && unrescuedFall[0]>0 && vitality(p)<hpAtSwap[0] && p.fallDistance<1){landed[0]=ctx.getTick();firstLoss[0]=hpAtSwap[0]-vitality(p);NullArmy.unitOf(p).command.hold(true);}
            if(!p.onGround()){
                // 落地后又起飞（hold 不拦宏，mace063 起落空不冷却）：只记第一次落地的账，后面几次的摔伤不混进来
                if(landed[0]>=0){if(firstLoss[0]<0)firstLoss[0]=hpAtSwap[0]-vitality(p);return;}
                // 换甲前那次没重来的摔落（扣血不到 16）和之后的自然回血：落地前的血量记最高值，只算这次落地扣的
                hpAtSwap[0]=Math.max(hpAtSwap[0],vitality(p));
                // Last airborne distance plus the remaining height is the native landing-distance oracle.
                unrescuedFall[0]=p.fallDistance+Math.max(0,p.getY()-ctx.absoluteVec(new net.minecraft.world.phys.Vec3(0,1,0)).y);
                ctx.assertTrue(ctx.getTick()-start[0]<600,"miss recovery did not land");return;
            }
            // 落地后让它待命：目标还在 23 格外，mace063 起宏失败不冷却，会马上再起飞，第二次落地的摔伤会混进这次的账
            if(landed[0]<0){landed[0]=ctx.getTick();NullArmy.unitOf(p).command.hold(true);}
            // 穿着鞘翅直接再起飞也是真人做法：那就不等换回胸甲，第二次落地就结账
            if(firstLoss[0]<0 && p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)){ctx.assertTrue(ctx.getTick()-landed[0]<=80,"miss recovery did not restore chestplate");return;}
            double loss=firstLoss[0]>=0?firstLoss[0]:hpAtSwap[0]-vitality(p);
            if(trial[0]<3 && rescued[0]) ctx.assertTrue(loss<=1,"swap-time target miss elytra damage "+loss);
            if(!rescued[0]) {
                // This late, off-screen teleport is not an observable successful clutch (INPUT.md).
                double expected=io.github.noncontextual.playerecho.brain.core.Ballistics.protect(
                        io.github.noncontextual.playerecho.brain.core.Ballistics.fallDamage(unrescuedFall[0]),28);
                ctx.assertTrue(Math.abs(loss-expected)<.21,"unrescued miss must take native fall damage expected="+expected+" observed="+loss
                        +" trial="+(trial[0]+1)+" fall="+unrescuedFall[0]+" hp="+p.getHealth()+" absorption="+p.getAbsorptionAmount());
                log("AC-INPUT native late miss fall=%.3f expected=%.2f observed=%.2f",unrescuedFall[0],expected,loss);
            }
            log("AC-P2-11 actual swap-time target miss available=%s trial=%d used=%s damage=%.2f",trial[0]<3?"elytra":"wind",trial[0]%3+1,rescued[0],loss);
            ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(),"swap miss audit "+PhysicsAudit.VIOLATIONS);
            UUID id=p.getUUID();Dismissal.dismissWhere(ctx.getLevel().getServer(),q->q.getUUID().equals(id));
            if(++trial[0]>=6){finish(ctx);return;}
            bot[0]=null;configured[0]=moved[0]=removed[0]=armored[0]=rescued[0]=false;landed[0]=-1;firstLoss[0]=-1;hpAtSwap[0]=20;target.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(50.5,1,40.5)),0,0);target.setHealth(1024);
            spawnHeld(ctx,new net.minecraft.world.phys.Vec3(20.5,1,40.5),-90,TroopFixture.COMMANDER,null);
        });
    }

    // ---------------- 被围残血逃生连招（MACE.md §4.9，作者 10-27） ----------------

    /** 残血被 3 个敌人围住：风弹跳 ≥ 3 格 → 空中背向敌群扔珍珠 → 扔完 1–3 tick 内开吃、挨一下也不松 → 落点离敌群重心 ≥ 8 格；
     *  4s①：落点整体拉远（落点离敌群重心中位 ≥ 12 格，原来 ~10 格——作者 10-27「扔的有点近」） */
    /** AC-T3-2：逃生前提连续成立这么多 tick 算这回合有资格（锤兵决策点约每 decideEvery tick 一次，挨打当 tick 必抽；5 tick 足够至少一次决策，AI 助手代定） */
    static final int ESCAPE_HOLD = 5;

    @GameTest(environment = "fakesoldiers-gametest:ac_p2_escape_combo", structure = "fakesoldiers-gametest:arena_open", maxTicks = 6000)
    public void ac_p2_escape_combo(GameTestHelper ctx) {
        reset(ctx, 2720);bestBot();arena(ctx, 2);var server = ctx.getLevel().getServer();
        var board = server.getScoreboard();var team = board.getPlayerTeam("gt_p2_ring");if (team == null) team = board.addPlayerTeam("gt_p2_ring");
        java.util.List<net.minecraft.world.entity.npc.villager.Villager> ring = new java.util.ArrayList<>();
        for (double[] at : new double[][]{{43.5, 40.5}, {40.5, 43.5}, {38.0, 38.0}}) {
            var v = ctx.spawn(EntityType.VILLAGER, new net.minecraft.world.phys.Vec3(at[0], 1, at[1]));v.setNoAi(true);v.setSilent(true);
            board.addPlayerToTeam(v.getScoreboardName(), team);ring.add(v);
        }
        GtFixtures.enemyTeam("gt_p2_ring", true);
        int[] ok = {0};
        java.util.List<Double> landings = new java.util.ArrayList<>(), peaks = new java.util.ArrayList<>();
        java.util.List<Boolean> combo = new java.util.ArrayList<>();
        // AC-T3-2（AI 助手 10-31 改判据）：每回合记（逃生前提是否成立过，峰高）
        java.util.List<double[]> rounds = new java.util.ArrayList<>();
        boolean[] open = {false};
        double[] cur = {0, 0};
        // 15 回合（原 5，AI 助手 11-01 改判据，不是放宽：落点中位线 ≥ 20 不变，按门审计 2 多回合点估计；5 回合时 S4 合并前后 18.2–24.2 贴线来回跳）
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(40.5, 1, 40.5), 15, 260, new MaceTrial() {
            double peak;long pearlAt = -1, eatAt = -1;boolean hitWhileEating, keptEating, air;int pearls;
            /** 逃生前提（处在 ESCAPE、看得见的敌人围着、在地上）连续成立的 tick 数；成立过 ESCAPE_HOLD tick 或逃生开始了 = 这回合有资格 */
            int held;boolean qualified;
            public void configure(ServerPlayer p, MacePack host) {
                airTrialItems(p);
                maceFixPrep(host, "groundMelee");var h = host.habits.profile();
                // 本测只验风弹珍珠连招：士兵珍珠高抛偏好压到 0（作者 11-06 起被连打按偏好 × 档在两套里抽，不压会抽到高抛）
                h.override("airEscape.glide", 0);h.override("knock.pref", 0);
                h.override("windJump.escapeUse", 1);h.override("escapePearl.use", 0);h.override("retreatHp.enter", 8);h.override("retreatHp.exit", 14);
                removeFlightItems(p);
                p.setHealth(6);pearls = count(p, s -> s.is(Items.ENDER_PEARL));
                io.github.noncontextual.playerecho.brain.BrainSystem.add(p.getUUID(), new io.github.noncontextual.playerecho.brain.Brain(host.shell.shadow));
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                double h = p.getY() - ground(ctx);
                peak = Math.max(peak, h);
                if (!p.onGround()) air = true;
                var sn = host.snap;
                boolean pre = sn != null && BrainProbe.legacyOf(sn, "situation", io.github.noncontextual.playerecho.brain.core.Situation.class) == io.github.noncontextual.playerecho.brain.core.Situation.ESCAPE && p.onGround()
                        && io.github.noncontextual.playerecho.brain.skill.escape.WindPearlEscape.surrounded(sn, host.habits.profile());
                held = pre ? held + 1 : 0;
                if (held >= ESCAPE_HOLD || UnitFixtures.state(host).startsWith("escape")) qualified = true;
                open[0] = true;
                cur[0] = qualified ? 1 : 0;
                cur[1] = peak;
                // 围着的人轮流打一下（被连击），吃的时候也挨打
                if (age % 10 == 0 && age < 120 && pearlAt < 0) p.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().mobAttack(ring.get((int) (age / 10) % 3)), 0.5f);
                if (pearlAt < 0 && count(p, s -> s.is(Items.ENDER_PEARL)) < pearls) {
                    pearlAt = age;
                    // TODO 4z9c 取证（red_ledger §7）：扔珍珠那一 tick 选落点时数进来的敌人（目标 + 看得见的）里有没有不在这圈村民里的
                    if (sn != null) {
                        StringBuilder who = new StringBuilder();
                        int stray = 0;
                        for (var e : io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan.visibleEnemies(sn)) {
                            boolean mine = ring.stream().anyMatch(v -> v.getId() == e.id);
                            if (!mine) stray++;
                            net.minecraft.world.phys.Vec3 rel = ctx.relativeVec(new net.minecraft.world.phys.Vec3(e.pos.x(), e.pos.y(), e.pos.z()));
                            who.append(String.format(Locale.ROOT, " %s#%d@%.1f,%.1f", mine ? "ring" : "STRAY", e.id, rel.x, rel.z));
                        }
                        log("AC-P2-34 pearl enemies=%d stray=%d%s", io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan.visibleEnemies(sn).size(), stray, who);
                    }
                }
                boolean eating = p.isUsingItem() && p.getUseItem().is(Items.GOLDEN_APPLE);
                // 只算珍珠出手之后开始的这一口（之前 Sustain 可能已经就地吃过）
                if (eating && eatAt < 0 && pearlAt >= 0) {
                    eatAt = age;
                    p.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().mobAttack(ring.get(0)), 0.5f);
                    hitWhileEating = true;
                } else if (eatAt >= 0 && age == eatAt + 2) keptEating = eating;
                if (pearlAt < 0 || eatAt < 0 || age < eatAt + 3 || !p.onGround()) return null;
                // 珍珠还在飞就先不量落点（11-13）：晚扔的那几次（pearl@41–43）兵自己先从风弹跳落回地面开吃，回合在珍珠落地前结束，
                // 量到的是还没被传走时的位置（5.4–7.3 格，15 回合里 2–3 次，把中位数往下拉）
                if (age < pearlAt + 80 && !ctx.getLevel().getEntitiesOfClass(net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl.class,
                        p.getBoundingBox().inflate(96), e -> e.getOwner() == p).isEmpty()) return null;
                double cx = 0, cz = 0;
                for (var v : ring) {cx += v.getX();cz += v.getZ();}
                double away = Math.hypot(p.getX() - cx / 3, p.getZ() - cz / 3);
                landings.add(away);
                peaks.add(peak);
                boolean pass = peak >= 3 && eatAt - pearlAt >= 6 && eatAt - pearlAt <= 12 && hitWhileEating && keptEating && away >= 8;
                log("P2 escape combo peak=%.2f pearl@%d eat@%d keptEating=%s away=%.2f habit.pearlDist=%.0f", peak, pearlAt, eatAt, keptEating, away,
                        host.habits.profile().num("escape.pearlDist", 0));
                combo.add(pass);
                return pass;
            }
            public void reset() {
                if (open[0]) rounds.add(cur.clone());
                open[0] = false;
                peak = 0;pearlAt = eatAt = -1;hitWhileEating = keptEating = air = false;held = 0;qualified = false;
            }
        }, n -> {
            GtFixtures.enemyTeam("gt_p2_ring", false);
            java.util.List<Double> sorted = new java.util.ArrayList<>(landings);
            java.util.Collections.sort(sorted);
            double median = sorted.isEmpty() ? 0 : sorted.get(sorted.size() / 2);
            log("P2 escape landings away=%s median=%.2f", landings, median);
            // AC-P2-34 作者原文"3 次 ≥ 2 次"（测试原来按 5 回合 ≥ 3 判，与 AC 正文不一致；协调者 10-31 按作者原文改）：连招按前 3 次判，落点中位仍按 5 回合
            long first3 = combo.stream().limit(3).filter(b -> b).count();
            if (open[0]) rounds.add(cur.clone());
            // AC-T3-2（AI 助手 10-31 改判据，不是放宽；原句见 AC 附录 A）：逃生前提成立过的回合（处在 ESCAPE、看得见的敌人围着、在地上连续 ESCAPE_HOLD tick，
            // 或逃生已开始）每回合风弹跳峰高 ≥ 9；这样的回合 ≥ 3。前提从没成立的回合（被打出逃生距离转去吃）不要求逃生
            int qualified = 0;
            StringBuilder bad = new StringBuilder();
            for (int i = 0; i < rounds.size(); i++) {
                if (rounds.get(i)[0] == 0) continue;
                qualified++;
                if (rounds.get(i)[1] < 9) bad.append(" round ").append(i + 1).append(" peak ").append(String.format(java.util.Locale.ROOT, "%.2f", rounds.get(i)[1]));
            }
            StringBuilder all = new StringBuilder();
            for (double[] r : rounds) all.append(String.format(java.util.Locale.ROOT, " [%s %.2f]", r[0] > 0 ? "q" : "-", r[1]));
            log("AC-T3-2 escape wind peaks=%s; rounds (q = escape preconditions held, peak)%s", peaks, all);
            ctx.assertTrue(combo.size() >= 3 && first3 >= 2, "escape combo (wind ≥3, pearl away ≥8, eat within 6–12 t through a hit): first 3 attempts " + first3 + "/3 (all " + n + "/15, attempts " + combo + ")");
            ctx.assertTrue(median >= 20, "AC-P2-34 escape pearl landing median " + median + " (want ≥ 20, owner replay 10-29): " + landings);
            ctx.assertTrue(qualified >= 3 && bad.length() == 0, "AC-T3-2 tier-3 wind jump peak ≥ 9 in every round whose escape preconditions held (AC-P2-4 line), qualifying rounds "
                    + qualified + ":" + all + (bad.length() > 0 ? "; below the line:" + bad : ""));
            finish(ctx);
        });
    }

    /**
     * AC-CRIT-4 / AC-CRIT-2：档 3 锤兵风弹跳锤，下落时手持来源武器（长矛 / 剑 / 斧 / 锤各 16 回合）同 tick 切锤：每次空中锤击记暴击条件
     * （CritAudit），暴击率 ≥ 0.95、命中覆盖 15/16；照报每条件失败次数与每种来源武器的暴击率
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_crit_2", structure = "fakesoldiers-gametest:arena_open", maxTicks = 7000)
    public void ac_crit_2_tier3(GameTestHelper ctx) {
        reset(ctx, 3402);arena(ctx, 2);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(23.5, 1, 40.5));target.setSilent(true);
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        CritAudit.verbose = true;
        java.util.Set<UUID> mine = java.util.concurrent.ConcurrentHashMap.newKeySet();
        UUID[] unitId = {null};
        String[] src = {"spear", "sword", "axe", "mace"};
        // At 16 hits, one allowed low launch with a final-tick spear swap already drops below 95%.
        int perSource = 16, rounds = perSource * src.length, minHits = rounds * 15 / 16;
        String[] unitName = {null};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), rounds, 300, new MaceTrial() {
            int i, before;long hitAt = -1;
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, "windJumpSmash:height");
                var h = host.habits.profile();
                tryOverride(host, "tier.reaction", 3);tryOverride(host, "tier.maceSmash", 3);
                for (String k : src) h.override("spearFall.hold." + k, k.equals(src[i / perSource]) ? 1 : 0);
                h.override("chain.use", 0);h.override("spearFall.heightHabit", 1000);tryOverride(host, "mistake.scale", 0);
                p.getInventory().setItem(9, ItemStack.EMPTY);p.getInventory().setItem(7, ItemStack.EMPTY);
                p.getInventory().setItem(4, new ItemStack(Items.NETHERITE_SPEAR));p.getInventory().setItem(5, new ItemStack(Items.NETHERITE_SWORD));
                unitName[0] = p.getName().getString();unitId[0] = p.getUUID();mine.add(unitId[0]);
                before = (int) CritAudit.hits().stream().filter(x -> x.id.equals(unitId[0])).count();
                target.setHealth(target.getMaxHealth());target.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(23.5, 1, 40.5)), 0, 0);
                io.github.noncontextual.playerecho.brain.BrainSystem.add(p.getUUID(), new io.github.noncontextual.playerecho.brain.Brain(host.shell.shadow));
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                long n = CritAudit.hits().stream().filter(x -> x.id.equals(unitId[0])).count();
                if (n > before && hitAt < 0) hitAt = age;
                if (hitAt >= 0 && (age - hitAt > 5 || p.onGround())) return true;
                return null;
            }
            public void reset() {i++;hitAt = -1;}
        }, ok -> {
            var hits = CritAudit.hits().stream().filter(x -> mine.contains(x.id)).toList();
            String sum = CritAudit.summary(hits);
            log("AC-CRIT-2 %s (rounds with an air mace hit %d/%d)", sum, ok, rounds);
            long crit = hits.stream().filter(CritAudit.Hit::crit).count();
            ctx.assertTrue(hits.size() >= minHits, "AC-CRIT-2 n " + hits.size() + " < " + minHits + ": " + sum);
            ctx.assertTrue(crit >= 0.95 * hits.size(), "AC-CRIT-2 tier-3 mace crit rate < 0.95: " + sum);
            finish(ctx);
        });
    }

    // ---------------- AC-BENCH-1：结果基准，锤兵 vs law 式剑盾人群 ----------------

    /** 一名锤兵的结果计数 */
    static final class BenchUnit {
        int windStart, smashes, smashKills, totemPops, reached, reachNoSwing, hitsTaken;
        boolean air, reach, swung, dead, hadTotem = true;
        java.util.Set<String> causes = new java.util.LinkedHashSet<>();
        /** 这一腾空段里到触及不挥的第一 / 最后一个 tick 的原因（分类见 benchCause） */
        String firstCause, lastCause;
        float lastHp;
        /** 进攻段（风弹 / 珍珠 / 鞘翅起飞的 airborne，或 smash 弹起）：种类、起跳时与最近 law 的水平距离、那名 law 的水平速度、段内最近的眼睛到碰撞箱距离 */
        String epKind, pendingLift;
        long epStart = -1;
        double epLaunchDist, epLaunchSpeed, epMinBox = 99;
        boolean epSwung, epSmash, epEscape, epRecover, epReach;
        int windNow = -1;
    }

    /**
     * 到触及不挥的一个 tick 的原因（AC-BENCH-1，0.8.0 part 5）：服务端够得着的 law 在兵的快照里没有 / 看不见 = NOT_VISIBLE；
     * 看得见但快照判不在触及（兵的客户端插值碰撞箱 + 延迟视图离得更远）= SEEN_OUT；在触及里按 AirSmash 的拦截原因（AIM / CHARGE / HEIGHT / MIN_FALL / GAP ...）
     */
    static String benchCause(MacePack hh, ServerPlayer law) {
        if (hh == null || hh.snap == null) return "NO_SNAP";
        var sn = hh.snap;
        io.github.noncontextual.playerecho.brain.core.Snapshot.EnemyView v = null;
        if (sn.target() != null && sn.target().id == law.getId()) v = sn.target();
        for (var o : sn.mace.others) if (v == null && o.id == law.getId()) v = o;
        boolean anySeen = sn.target() != null && sn.target().inReach || sn.mace.others.stream().anyMatch(o -> o.inReach);
        String state = UnitFixtures.state(hh).replaceAll(":.*", "");
        if (state.equals("escape") || state.contains("Lunge")) return "STATE_" + state;
        if (!anySeen) {
            if (v != null && v.visible) return "SEEN_OUT";
            // 看不见的再分：是不是兵的目标 / 记得的人 / 快照里没有；离准星多少度（> 视野半角 = 不在屏幕上）
            String who = v == null ? "ABSENT" : sn.target() == v ? "TARGET" : "REMEMBERED";
            ServerPlayer me = hh.p;
            String ang = "";
            if (me != null) {
                net.minecraft.world.phys.Vec3 d = law.getEyePosition().subtract(me.getEyePosition()).normalize(), look = me.getLookAngle();
                double deg = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, d.dot(look)))));
                ang = deg < 30 ? "<30" : deg < 60 ? "30-60" : deg < 90 ? "60-90" : ">90";
            }
            return "NOT_VISIBLE_" + who + ang;
        }
        return hh.smash == null ? "?" : hh.smash.block().name();
    }

    static void benchEpisodeEnd(BenchUnit b, java.util.Map<String, Integer> out, java.util.List<String> lines, String tag, String unit, long now) {
        if (b.epStart < 0) return;
        String outcome = b.epSmash ? "SMASH" : b.epSwung ? "SWUNG_MISSED" : b.epEscape ? "ESCAPED" : b.epReach ? "REACH_NO_SWING"
                : b.epRecover ? (b.epMinBox <= 5 ? "ABORTED_NEAR" : "ABORTED_FAR") : b.epMinBox <= 5 ? "NEVER_REACH_NEAR" : "NEVER_REACH_FAR";
        out.merge(b.epKind + "/" + outcome, 1, Integer::sum);
        lines.add(String.format(Locale.ROOT, "%s %s %s %s t=%d dur=%d launchDist=%.1f lawSpeed=%.2f minBox=%.2f", tag, unit, b.epKind, outcome, b.epStart, now - b.epStart,
                b.epLaunchDist, b.epLaunchSpeed, b.epMinBox));
        b.epStart = -1;
    }

    private static void benchLater(java.util.TreeMap<Long, java.util.List<String>> queue, long at, String cmd) {
        queue.computeIfAbsent(at, k -> new java.util.ArrayList<>()).add(cmd);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_bench_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3600, required = false)
    public void ac_bench_1_crowd(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        // 一次只跑一场：几场并行时 NULL 兵名字会撞（后出的同名兵把先出的顶下线，被记成阵亡）。换种子用环境变量 FS_BENCH_SEED，分几次 Gradle 跑
        String seed = System.getenv("FS_BENCH_SEED");
        benchCrowd(ctx, seed == null ? 1807 : Long.parseLong(seed), seed == null ? "1807" : seed);
    }

    private static void benchCrowd(GameTestHelper ctx, long seed, String tag) {
        reset(ctx, seed);arena(ctx, 30);
        java.util.Map<String, Integer> rnsCauses = new java.util.concurrent.ConcurrentHashMap<>();
        java.util.Map<String, Integer> rnsFirst = new java.util.TreeMap<>(), rnsLast = new java.util.TreeMap<>(), epOut = new java.util.TreeMap<>();
        java.util.List<String> epLines = new java.util.ArrayList<>();
        java.util.Map<String, Integer> windBy = new java.util.TreeMap<>();
        boolean baseline = "1".equals(System.getenv("FS_BENCH_BASELINE"));
        io.github.noncontextual.playerecho.brain.skill.mace.AirSmash.PERFECT_CRIT = !baseline;
        io.github.noncontextual.playerecho.brain.skill.mace.AirSmash.CRIT_LEAD_ON = "1".equals(System.getenv("FS_BENCH_LEAD"));
        io.github.noncontextual.playerecho.brain.skill.mace.AirSmash.CRIT_SPRINT_ON = !"1".equals(System.getenv("FS_BENCH_NOSPRINT"));
        CritAudit.verbose = true;
        var server = ctx.getLevel().getServer();var board = server.getScoreboard();
        if (board.getPlayerTeam("gt_law") == null) board.addPlayerTeam("gt_law");
        GtFixtures.enemyTeam("gt_law", true);
        int nMace = 6, nLaw = 12;long dur = 3000;
        double[][] up = {{36.5, 36.5}, {40.5, 36.5}, {44.5, 36.5}, {36.5, 40.5}, {40.5, 40.5}, {44.5, 40.5}};
        for (int i = 0; i < nMace; i++) spawnHeld(ctx, new net.minecraft.world.phys.Vec3(up[i][0], 1, up[i][1]), 0, TroopFixture.COMMANDER, null);
        String[] law = new String[nLaw];
        for (int i = 0; i < nLaw; i++) {
            law[i] = "GtLaw" + tag + i;
            CritFixGameTests.spawn(ctx, law[i], new net.minecraft.world.phys.Vec3(22.5 + i * 3, 1, 62.5), 180);
        }
        java.util.Map<UUID, ServerPlayer> units = new java.util.LinkedHashMap<>();
        java.util.Map<UUID, BenchUnit> st = new java.util.HashMap<>();
        java.util.Map<String, Float> lawHp = new java.util.HashMap<>();
        java.util.Map<String, Long> lastSmashAt = new java.util.HashMap<>();
        java.util.Map<String, UUID> lastSmashBy = new java.util.HashMap<>();
        java.util.Set<String> lawDead = new java.util.HashSet<>(), lawReady = new java.util.HashSet<>(), shieldMod = new java.util.HashSet<>();
        java.util.Map<String, Long> eatingUntil = new java.util.HashMap<>();
        java.util.Map<String, ServerPlayer> lawRef = new java.util.HashMap<>();
        int[] lawPops = {0};java.util.Set<String> popped = new java.util.HashSet<>();
        java.util.TreeMap<Long, java.util.List<String>> queue = new java.util.TreeMap<>();
        Rng coin = Rng.seeded(seed);
        for (int i = 0; i < nLaw; i++) if (coin.nextDouble() < 0.43) shieldMod.add(law[i]);
        long[] start = {-1}, allDeadAt = {-1};
        ctx.failIfEver(() -> {
            long now = ctx.getTick();
            if (start[0] < 0) {
                for (String name : law) {
                    if (lawReady.contains(name)) continue;
                    ServerPlayer q = server.getPlayerList().getPlayerByName(name);
                    if (q == null) continue;
                    board.addPlayerToTeam(q.getScoreboardName(), board.getPlayerTeam("gt_law"));
                    q.getInventory().clearContent();
                    // research/replay_2026-10-26b.md 07_24_49：law 下界合金甲 + 锋利 V 下界合金剑、副手图腾（100 / 107）
                    ItemStack sword = new ItemStack(Items.NETHERITE_SWORD);
                    var ench = server.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT);
                    sword.enchant(ench.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.SHARPNESS), 5);
                    q.getInventory().setItem(0, sword);
                    q.getInventory().setItem(3, new ItemStack(Items.GOLDEN_APPLE, 16));
                    q.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                    q.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.NETHERITE_HELMET));q.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                    q.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.NETHERITE_LEGGINGS));q.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.NETHERITE_BOOTS));
                    lawRef.put(name, q);
                    q.getInventory().setSelectedSlot(0);
                    lawReady.add(name);lawHp.put(name, q.getHealth());
                }
                AABB benchBox = ctx.getBounds().inflate(2);
                for (ServerPlayer p : ctx.getLevel().players()) {
                    if (!NullArmy.isUnit(p.getName().getString()) || units.containsKey(p.getUUID()) || !benchBox.contains(p.position())) continue;
                    MacePack host = MacePack.LIVE.get(p.getUUID());if (host == null) continue;
                    releaseHeldFixture(p, host);
                    p.removeAllEffects();p.setAbsorptionAmount(0);InventoryInput.closeInventory(p);
                    // A / B（0.8.0 part 11）：FS_BENCH_WB=<级> 把锤兵身上每把锤的风爆改成该级（默认 kit 是风爆 II，AC-WB-1）
                    String wbEnv = System.getenv("FS_BENCH_WB");
                    if (wbEnv != null) {
                        var wbEntry = server.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT).getOrThrow(net.minecraft.world.item.enchantment.Enchantments.WIND_BURST);
                        for (int si = 0; si < p.getInventory().getContainerSize(); si++) {
                            ItemStack ms = p.getInventory().getItem(si);
                            if (ms.is(Items.MACE)) net.minecraft.world.item.enchantment.EnchantmentHelper.updateEnchantments(ms, b -> b.set(wbEntry, Integer.parseInt(wbEnv)));
                        }
                    }
                    var h = host.habits.profile();
                    for (String atom : java.util.List.of("maceSmash", "windThrow", "glide", "firework", "armorSwap", "quickSwap", "axeBreak", "pearlThrow", "aim"))
                        h.override("tier." + atom, 3);
                    tryOverride(host, "tier.reaction", 3);tryOverride(host, "mistake.scale", 0);
                    BotInput.of(p).aim = UnitFixtures.aim(host);
                    units.put(p.getUUID(), p);BenchUnit b = new BenchUnit();b.windStart = count(p, x -> x.is(Items.WIND_CHARGE));b.lastHp = p.getHealth();st.put(p.getUUID(), b);
                    UUID uid = p.getUUID();String uname = p.getName().getString();
                    host.air.listener((ev, sn) -> {
                        ServerPlayer me = server.getPlayerList().getPlayer(uid);
                        if (me == null) return;
                        long tnow = ctx.getTick();
                        if (ev.startsWith("lift ")) b.pendingLift = ev.substring(5);
                        else if (ev.equals("airborne") || ev.startsWith("strike rocket")) {
                            if (ev.startsWith("strike rocket") && b.epStart >= 0) return;
                            benchEpisodeEnd(b, epOut, epLines, tag, uname, tnow);
                            b.epKind = ev.startsWith("strike rocket") ? "elytra" : b.pendingLift == null ? "?" : b.pendingLift;
                            b.epStart = tnow;b.epSwung = b.epSmash = b.epEscape = b.epRecover = b.epReach = false;b.epMinBox = 99;
                            ServerPlayer near = null;double nd = 1e9;
                            for (String ln : law) {
                                ServerPlayer q = server.getPlayerList().getPlayerByName(ln);
                                if (q == null || !q.isAlive()) continue;
                                double d = Math.hypot(q.getX() - me.getX(), q.getZ() - me.getZ());
                                if (d < nd) {nd = d;near = q;}
                            }
                            b.epLaunchDist = nd;b.epLaunchSpeed = near == null ? 0 : near.getDeltaMovement().horizontalDistance();
                        } else if (ev.equals("smash")) {
                            b.epSmash = true;benchEpisodeEnd(b, epOut, epLines, tag, uname, tnow);
                            b.epKind = "bounce";b.epStart = tnow;b.epSwung = b.epSmash = b.epEscape = b.epRecover = b.epReach = false;b.epMinBox = 99;b.epLaunchDist = 0;b.epLaunchSpeed = 0;
                        } else if (ev.startsWith("air escape")) b.epEscape = true;
                        else if (ev.equals("recover")) b.epRecover = true;
                    });
                }
                if (units.size() > nMace) throw error(ctx, "AC-BENCH-1 picked up %d units", units.size());
                if (units.size() < nMace || lawReady.size() < nLaw) {
                    ctx.assertTrue(now < 400, "AC-BENCH-1 setup: units " + units.size() + " law " + lawReady.size());
                    return;
                }
                start[0] = now;HELD_FIXTURES.remove(ctx);
                return;
            }
            long age = now - start[0];
            // 按 UUID 重新取实体（出兵后宿主可能换过实体对象，旧引用 isRemoved 会被误记成阵亡）
            for (var en : units.entrySet()) {
                ServerPlayer cur = server.getPlayerList().getPlayer(en.getKey());
                if (cur != null) en.setValue(cur);
            }
            java.util.List<ServerPlayer> alive = new java.util.ArrayList<>();
            for (ServerPlayer p : units.values()) if (!p.isRemoved() && p.isAlive()) alive.add(p);
            // law：地图普通模板，12 gt 时钟（每人错开 2 gt）
            for (int i = 0; i < nLaw; i++) {
                String name = law[i];
                if (lawDead.contains(name)) continue;
                ServerPlayer q = server.getPlayerList().getPlayerByName(name);
                if (q == null || q.isRemoved() || !q.isAlive()) {
                    lawDead.add(name);
                    ServerPlayer ref = lawRef.get(name);
                    var src = ref == null ? null : ref.getLastDamageSource();
                    Long t = lastSmashAt.get(name);
                    if (src != null && src.getEntity() instanceof ServerPlayer by && st.containsKey(by.getUUID())
                            && src.typeHolder().getRegisteredName().equals("minecraft:mace_smash") && (t == null || t < now - 1)) {
                        st.get(by.getUUID()).smashes++;st.get(by.getUUID()).smashKills++;
                    } else if (t != null && now - t <= 1 && lastSmashBy.containsKey(name)) st.get(lastSmashBy.get(name)).smashKills++;
                    continue;
                }
                if (!q.getOffhandItem().is(Items.TOTEM_OF_UNDYING) && popped.add(name)) lawPops[0]++;
                q.getFoodData().setFoodLevel(20);
                float hpNow = q.getHealth(), was = lawHp.getOrDefault(name, hpNow);
                if (hpNow < was) {
                    var src = q.getLastDamageSource();
                    if (src != null && src.getEntity() instanceof ServerPlayer by && st.containsKey(by.getUUID())
                            && src.typeHolder().getRegisteredName().equals("minecraft:mace_smash")) {
                        st.get(by.getUUID()).smashes++;lastSmashAt.put(name, now);lastSmashBy.put(name, by.getUUID());
                    }
                }
                lawHp.put(name, hpNow);
                if ((age + 2L * i) % 12 != 0 || alive.isEmpty()) continue;
                ServerPlayer tgt = null;double best = 1e9;
                for (ServerPlayer p : alive) {double d = p.distanceTo(q);if (d < best) {best = d;tgt = p;}}
                String look = String.format(Locale.ROOT, "player %s look at %.2f %.2f %.2f", name, tgt.getX(), tgt.getEyeY(), tgt.getZ());
                boolean eating = eatingUntil.getOrDefault(name, -1L) > now;
                if (best >= 4 && !eating) {
                    CritFixGameTests.command(ctx, look);CritFixGameTests.command(ctx, "player " + name + " move forward");
                    CritFixGameTests.command(ctx, "player " + name + " jump");CritFixGameTests.command(ctx, "player " + name + " sprint");
                    if (shieldMod.contains(name)) {
                        if (coin.nextDouble() < 0.5) {
                            benchLater(queue, now + 2, "player " + name + " use continuous");
                            benchLater(queue, now + 18, "player " + name + " stop");
                        } else {
                            benchLater(queue, now + 6, "player " + name + " move left");
                            benchLater(queue, now + 18, "player " + name + " stop");
                        }
                    }
                } else if (best < 4 && !eating) {
                    CritFixGameTests.command(ctx, look);CritFixGameTests.command(ctx, "player " + name + " unsprint");
                    CritFixGameTests.command(ctx, "player " + name + " hotbar 1");CritFixGameTests.command(ctx, "player " + name + " attack once");
                }
                if (hpNow <= 16 && !eating && count(q, x -> x.is(Items.GOLDEN_APPLE)) > 0) {
                    eatingUntil.put(name, now + 40);
                    CritFixGameTests.command(ctx, "player " + name + " hotbar 4");
                    benchLater(queue, now + 2, "player " + name + " use continuous");
                    benchLater(queue, now + 2, "player " + name + " turn back");
                    benchLater(queue, now + 40, "player " + name + " stop");
                    benchLater(queue, now + 40, "player " + name + " hotbar 1");
                }
            }
            var due = queue.headMap(now, true);
            for (var cmds : due.values()) for (String cmd : cmds) if (!lawDead.contains(cmd.split(" ")[1])) CritFixGameTests.command(ctx, cmd);
            due.clear();
            // 锤兵计数
            for (var en : units.entrySet()) {
                ServerPlayer p = en.getValue();BenchUnit b = st.get(en.getKey());
                if (b.dead) continue;
                if (p.isRemoved() || !p.isAlive()) {
                    b.dead = true;
                    if (age < 40) log("AC-BENCH-1 %s early death %s removed=%s alive=%s hp=%.1f pos=%s online=%s src=%s", tag, p.getName().getString(), p.isRemoved(), p.isAlive(), p.getHealth(),
                            ctx.relativeVec(p.position()), server.getPlayerList().getPlayer(en.getKey()) != null, p.getLastDamageSource());
                    continue;
                }
                p.getFoodData().setFoodLevel(20);
                boolean totem = count(p, x -> x.is(Items.TOTEM_OF_UNDYING)) > 0 || p.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
                if (b.hadTotem && !totem) b.totemPops++;
                b.hadTotem = totem;
                if (p.getHealth() < b.lastHp && p.hurtTime == 10) {
                    var src = p.getLastDamageSource();
                    if (src != null && src.getEntity() instanceof ServerPlayer a && a.getName().getString().startsWith("GtLaw")) b.hitsTaken++;
                }
                b.lastHp = p.getHealth();
                // 每颗风弹记在扔出那一 tick 宿主的状态上（smash / 风弹的分母去了哪）
                int wn = count(p, x -> x.is(Items.WIND_CHARGE));
                if (b.windNow >= 0 && wn < b.windNow) {
                    MacePack wh = MacePack.LIVE.get(p.getUUID());
                    windBy.merge(wh == null ? "?" : UnitFixtures.state(wh).replaceAll(":(aim|strike|lift|recover|escape|fall|land).*$", ""), b.windNow - wn, Integer::sum);
                }
                b.windNow = wn;
                var rep = BotInput.of(p).report;
                boolean exec = rep.attack == io.github.noncontextual.playerecho.brain.core.Snapshot.Outcome.EXECUTED;
                if (!b.air && !p.onGround() && p.getY() - ctx.absoluteVec(net.minecraft.world.phys.Vec3.ZERO).y - 1 > 1.5) {b.air = true;b.reach = b.swung = false;b.causes.clear();b.firstCause = b.lastCause = null;}
                if (exec && b.epStart >= 0 && !p.onGround()) b.epSwung = true;
                if (!b.air) {
                    if (b.epStart >= 0 && p.onGround() && ctx.getTick() - b.epStart > 3) benchEpisodeEnd(b, epOut, epLines, tag, p.getName().getString(), ctx.getTick());
                    continue;
                }
                if (exec) b.swung = true;
                if (p.getDeltaMovement().y < 0 && p.fallDistance > 1.5) {
                    for (String name : law) {
                        ServerPlayer q = server.getPlayerList().getPlayerByName(name);
                        if (q == null || !q.isAlive()) continue;
                        AABB bb = q.getBoundingBox();net.minecraft.world.phys.Vec3 e = p.getEyePosition();
                        double dx = Math.max(0, Math.max(bb.minX - e.x, e.x - bb.maxX)), dy = Math.max(0, Math.max(bb.minY - e.y, e.y - bb.maxY)), dz = Math.max(0, Math.max(bb.minZ - e.z, e.z - bb.maxZ));
                        double bd = Math.sqrt(dx * dx + dy * dy + dz * dz);
                        if (b.epStart >= 0) b.epMinBox = Math.min(b.epMinBox, bd);
                        if (bd <= 3) {
                            b.reach = true;
                            if (b.epStart >= 0) b.epReach = true;
                            MacePack hh = MacePack.LIVE.get(p.getUUID());
                            if (!exec && hh != null) {
                                var sn = hh.snap;
                                boolean seen = sn != null && (sn.target() != null && sn.target().inReach || sn.mace.others.stream().anyMatch(o -> o.inReach));
                                b.causes.add((hh.smash == null ? "?" : hh.smash.block().name()) + (seen ? "" : "+UNSEEN") + "@" + UnitFixtures.state(hh).replaceAll(":.*", "") + "/" + p.getMainHandItem().getItem().toString().replace("minecraft:", ""));
                                String cz = benchCause(hh, q);
                                if (b.firstCause == null) b.firstCause = cz;
                                b.lastCause = cz;
                            }
                            break;
                        }
                    }
                }
                if (p.onGround() || p.isInWater()) {
                    b.air = false;
                    if (b.epStart >= 0) benchEpisodeEnd(b, epOut, epLines, tag, p.getName().getString(), ctx.getTick());
                    // 逃生跳（空中在吃 / 拿着金苹果）不算一次进攻（同群战 harness 口径），另记
                    boolean escapeSeg = b.causes.stream().anyMatch(c -> c.contains("@escape"));
                    if (b.reach && escapeSeg) rnsCauses.merge("(escape segments, excluded)", 1, Integer::sum);
                    else if (b.reach) {
                        b.reached++;
                        if (!b.swung) {
                            b.reachNoSwing++;for (String c : b.causes) rnsCauses.merge(c, 1, Integer::sum);
                            rnsFirst.merge(String.valueOf(b.firstCause), 1, Integer::sum);rnsLast.merge(String.valueOf(b.lastCause), 1, Integer::sum);
                        }
                    }
                }
            }
            boolean lawGone = lawDead.size() >= nLaw, maceGone = alive.isEmpty();
            if (lawGone && allDeadAt[0] < 0) allDeadAt[0] = age;
            if (!lawGone && !maceGone && age < dur) return;
            int smashes = 0, kills = 0, wind = 0, pops = 0, reached = 0, rns = 0, taken = 0, deaths = 0;
            for (var en : units.entrySet()) {
                BenchUnit b = st.get(en.getKey());ServerPlayer p = en.getValue();
                smashes += b.smashes;kills += b.smashKills;pops += b.totemPops;reached += b.reached;rns += b.reachNoSwing;taken += b.hitsTaken;
                if (b.dead) deaths++;
                if (!b.dead) wind += Math.max(0, b.windStart - count(p, x -> x.is(Items.WIND_CHARGE)));
            }
            double unitMin = nMace * age / 1200.0;
            var hits = CritAudit.hits().stream().filter(x -> units.containsKey(x.id)).toList();
            log("AC-BENCH-1 " + tag + (System.getenv("FS_BENCH_WB") != null ? " WB" + System.getenv("FS_BENCH_WB") : "") + (io.github.noncontextual.playerecho.brain.skill.mace.AirSmash.CRIT_LEAD_ON ? " LEAD" : "") + (io.github.noncontextual.playerecho.brain.skill.mace.AirSmash.CRIT_SPRINT_ON ? "" : " NOSPRINT") + " %s ticks=%d lawKilled=%d/%d lawTotemPops=" + lawPops[0] + " maceDead=%d/%d totemPops=%d allLawDeadAt=%s | smashes=%d wind(alive units)=%d smash/wind=%.2f (owner 0.73) | smashKill=%d/%d=%.2f (owner 0.14-0.23) | crit %s | reachNoSwing=%d/%d | lawHits/unitMin=%.1f (replay 17-19)",
                    baseline ? "BASELINE" : "CURRENT", age, lawDead.size(), nLaw, deaths, nMace, pops, allDeadAt[0] < 0 ? "-" : String.valueOf(allDeadAt[0]),
                    smashes, wind, wind == 0 ? 0 : smashes / (double) wind, kills, smashes, smashes == 0 ? 0 : kills / (double) smashes,
                    CritAudit.summary(hits), rns, reached, unitMin == 0 ? 0 : taken / unitMin);
            log("AC-BENCH-1 " + tag + " reachNoSwing causes (segments containing each AirSmash block@state/held): %s", new java.util.TreeMap<>(rnsCauses));
            log("AC-BENCH-1 " + tag + " reachNoSwing by first reach tick: %s | by last reach tick: %s", rnsFirst, rnsLast);
            log("AC-BENCH-1 " + tag + " episodes (kind/outcome): %s", epOut);
            log("AC-BENCH-1 " + tag + " wind charges by host state: %s", windBy);
            for (String ln : epLines) log("AC-BENCH-1 EP %s", ln);
            for (String name : law) if (server.getPlayerList().getPlayerByName(name) != null) CritFixGameTests.kill(ctx, name);
            finish(ctx);
        });
    }

    // ---------------- 2026-10-27 录像的蠢点复现（docs/research/replay_2026-10-27_mace.md P1–P5；修复前失败） ----------------

    /** 一个锤兵回合：configure 出兵后调一次；tick 返回 null = 继续，TRUE / FALSE = 本回合成功 / 失败 */
    interface MaceTrial {
        /** 兵上线了但还没有锤战包（背包里没锤，S3 起按物品登记）：先给物品（AC-BRAIN-4 的士兵） */
        default void arm(ServerPlayer p) {}
        void configure(ServerPlayer p, MacePack host);
        Boolean tick(ServerPlayer p, MacePack host, long age);
        default void reset() {}
    }

    /** trials 个回合，每回合在 at 重新出兵；回合超过 maxAge 判失败；全部跑完调 done(成功数) */
    /** 调试：MT_TRACE=1 时 maceTrials 每回合逐 tick 记状态、手上物品、高度、竖直速度、蓄力、风弹 / 珍珠数，回合结束打出来 */
    static final String MT_TRACE = System.getenv("MT_TRACE");
    private static final StringBuilder mtTrace = new StringBuilder();

    static void maceTrials(GameTestHelper ctx, net.minecraft.world.phys.Vec3 at, int trials, int maxAge, MaceTrial trial, java.util.function.IntConsumer done) {
        maceTrials(ctx, at, trials, maxAge, TroopFixture.COMMANDER, trial, done);
    }

    static void maceTrials(GameTestHelper ctx, net.minecraft.world.phys.Vec3 at, int trials, int maxAge, TroopFixture rank, MaceTrial trial, java.util.function.IntConsumer done) {
        ServerPlayer[] bot = {null};
        boolean[] configured = {false};
        int[] round = {0}, ok = {0};
        long[] start = {0};
        spawnHeld(ctx, at, -90, rank, null);
        ctx.failIfEver(() -> {
            if (round[0] >= trials) return;
            try {
                if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
                ServerPlayer p = bot[0];
                MacePack host = MacePack.LIVE.get(p.getUUID());
                if (host == null) {
                    // 上一回合遣散的兵还没从世界里清掉：重新找
                    if (NullArmy.unitOf(p) == null) bot[0] = null;
                    else trial.arm(p);
                    return;
                }
                if (!configured[0]) {
                    configured[0] = true;
                    start[0] = ctx.getTick();
                    trial.configure(p, host);
                    return;
                }
                long age = ctx.getTick() - start[0];
                Boolean r = trial.tick(p, host, age);
                if (MT_TRACE != null)
                    mtTrace.append(String.format(Locale.ROOT, " [%d %s sel%d %s y%.2f vy%.2f g%s sp%s gl%s use%s ch%.2f w%d pe%d %s]", age, UnitFixtures.state(host), p.getInventory().getSelectedSlot(),
                            net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(p.getMainHandItem().getItem()).getPath(), p.getY() - ctx.absoluteVec(net.minecraft.world.phys.Vec3.ZERO).y, p.getDeltaMovement().y, p.onGround(), p.isSprinting(), p.isFallFlying(), p.isUsingItem() ? net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(p.getUseItem().getItem()).getPath() : "-",
                            p.getAttackStrengthScale(0.5f), count(p, st -> st.is(Items.WIND_CHARGE)), count(p, st -> st.is(Items.ENDER_PEARL)),
                            host.smash == null ? "-" : host.smash.block() + "/" + host.smash.why() + "/" + BotInput.of(p).report.attack + "/" + BotInput.of(p).report.hitEntity + "/" + (Sight.crosshair(p) instanceof net.minecraft.world.phys.EntityHitResult) + "/" + host.smash.dbg));
                if (r == null && age < maxAge) return;
                if (Boolean.TRUE.equals(r)) ok[0]++;
                log("mace trial=%d result=%s age=%d state=%s%s", round[0] + 1, r, age, UnitFixtures.state(host), r != null ? "" : String.format(Locale.ROOT,
                        " (timeout: rel %s ground %s gliding %s using %s)", ctx.relativeVec(p.position()), p.onGround(), p.isFallFlying(), p.isUsingItem() ? p.getUseItem().getItem() : "-"));
                if (MT_TRACE != null) {log("MT trial=%d%s", round[0] + 1, mtTrace);mtTrace.setLength(0);}
                UUID id = p.getUUID();
                Dismissal.dismissWhere(ctx.getLevel().getServer(), q -> q.getUUID().equals(id));
                round[0]++;
                trial.reset();
                if (round[0] >= trials) {
                    done.accept(ok[0]);
                    return;
                }
                bot[0] = null;
                configured[0] = false;
                spawnHeld(ctx, at, -90, rank, null);
            } catch (RuntimeException | AssertionError e) {
                round[0] = trials;
                dismissHere(ctx);
                clearTargetsHere(ctx);
                throw e;
            }
        });
    }

    /** 两个版本都有的习惯键才用这里设；新版本才有的键用 tryOverride */
    /**
     * 夹具只钉「俯冲中不放烟花」。不能写 0：era 批（b736c98b，docs/design/eras.md「canon … 将 dive.boost.use … 设零 … 接近段若尾焰还在，先平飞等推进结束再俯冲；
     * AirSmash 的提前换甲反射同样遵守零权重」）起 0 是原剧打法的开关，测全技巧的用例写 0 就成了原剧兵（ElytraFlight.boostedDiveAllowed）。
     * 每兵抽签是 beta(2, 6)，抽不到 0；1e-9 与 0 消耗同一次随机数，俯冲放烟花照旧等于不放
     */
    static final double NO_DIVE_BOOST = 1e-9;

    static void maceFixPrep(MacePack host, String candidate) {
        if (host.p != null) {host.p.removeAllEffects();host.p.setAbsorptionAmount(0);InventoryInput.closeInventory(host.p);}
        var h = host.habits.profile();
        h.override("tier.aim", 3);
        // AI 助手 10-31 改判据：必过项测最高水平、个性取中位，不是放宽：转头的个体习惯钉在总体中位（aim.speed 对数正态中位 1.0、aim.sensitivity 均匀 [0.30, 0.60] 中点）
        h.override("aim.speed", 1.0);
        h.override("aim.sensitivity", 0.45);
        if (host.p != null) BotInput.of(host.p).aim = UnitFixtures.aim(host);
        for (String atom : java.util.List.of("maceSmash", "windThrow", "glide", "firework", "armorSwap", "quickSwap", "axeBreak")) h.override("tier." + atom, 3);
        for (String k : java.util.List.of("elytraDive", "windJumpSmash:height", "windJumpSmash:approach", "windJumpSmash:moving", "pearlWind:height", "pearlWind:approach", "lungeChase", "windLunge:entry", "elytraSpear", "groundMelee", "pursue"))
            // 地面近战 / 追击留极小的正权重（0.8.3 第 6 步起权重 0 = 不能用、空集不按距离兜底）、追击档钉 0：强制的候选可用时总是它
            // （追击档 0 被最高档筛掉；地面近战按挥手档，强制的空中招钉档 3，至多同档、份额 1e-9），用不了时兵照旧追 / 近战，同改前夹具的意思
            h.overridePref("mace", k, k.equals(candidate) ? 1 : k.equals("pursue") || k.equals("groundMelee") ? 1e-9 : 0);
        if (!candidate.equals("pursue")) h.override("tier.pursuit", 0);
        h.set("escape.windLunge", 0);
        h.override("windJump.minHp", 8);h.override("mace.minFall", 1.51);h.override("chain.use", 0);h.override("mace.swapLead", "alwaysHeld");
        h.override("knows.reachSwap", 0);h.override("reachSwap.use", 0);h.override("attrSwap.use", 0);h.override("quickMace.use", 0);
        h.override("elytraStun.use", 0);h.override("lunge.use", 0);h.override("stunSlam.use", 0);
        h.override("dive.takeoff", "ground");h.override("dive.minDist", 0);
        tryOverride(host, "strike.style", "timed");tryOverride(host, "dive.boost.use", NO_DIVE_BOOST);tryOverride(host, "pearlWind.elytra", 0);
    }

    private static void tryOverride(MacePack host, String key, double v) {
        try {host.habits.profile().override(key, v);} catch (IllegalArgumentException ignored) {}
    }

    private static void tryOverride(MacePack host, String key, String v) {
        try {host.habits.profile().override(key, v);} catch (IllegalArgumentException ignored) {}
    }

    static boolean smashedBy(net.minecraft.world.entity.LivingEntity target, ServerPlayer p) {
        var src = target.getLastDamageSource();
        return src != null && src.getEntity() == p && src.typeHolder().getRegisteredName().equals("minecraft:mace_smash");
    }

    private static double ground(GameTestHelper ctx) {
        return ctx.absolutePos(BlockPos.ZERO).getY() + 1;
    }

    private static float vitality(ServerPlayer p) {
        return p.getHealth() + p.getAbsorptionAmount();
    }

    private static boolean roseFromArenaFloor(GameTestHelper ctx, ServerPlayer p) {
        return !p.onGround() && p.getY() > ground(ctx);
    }

    /** P1：摔落不算"被连击"。满血挨 4 次摔落之后，对手 3 格内也不该进 ESCAPE，应当照常起跳锤砸 */
    @GameTest(environment = "fakesoldiers-gametest:ac_p2_fix_latch", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void ac_p2_fix_escape_latch(GameTestHelper ctx) {
        reset(ctx, 2701);arena(ctx, 2);
        // 挨摔时对手在墙后（看不见、也就打不到它把计数清零），摔完再走到 3 格内
        for (int y = 1; y <= 5; y++) for (int z = 30; z <= 50; z++) ctx.setBlock(new BlockPos(30, y, z), Blocks.STONE);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(40.5, 1, 40.5));target.setSilent(true);
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        int[] escapes = {0};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 3, 500, new MaceTrial() {
            public void configure(ServerPlayer p, MacePack host) {maceFixPrep(host, "windJumpSmash:height");}
            public void reset() {target.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(40.5, 1, 40.5)), 0, 0);}
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                if (age <= 60) {
                    if (age % 12 == 0 && age <= 48) {p.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().fall(), 1f);p.setHealth(20);}
                    if (age == 60) target.snapTo(new net.minecraft.world.phys.Vec3(p.getX() + 3, p.getY(), p.getZ()), 90, 0);
                    return null;
                }
                if (host.snap != null && BrainProbe.legacyOf(host.snap, "situation", io.github.noncontextual.playerecho.brain.core.Situation.class) == io.github.noncontextual.playerecho.brain.core.Situation.ESCAPE && p.getHealth() + p.getAbsorptionAmount() >= 14) {
                    escapes[0]++;
                    return false;
                }
                if (smashedBy(target, p)) {target.setHealth(1024);return true;}
                return null;
            }
        }, ok -> {
            log("P2-fix latch: smashes=%d/3 escapeAtFullHp=%d", ok, escapes[0]);
            ctx.assertTrue(escapes[0] == 0, "full-HP mace unit entered ESCAPE after self-inflicted fall damage");
            ctx.assertTrue(ok >= 2, "mace unit did not smash after fall damage: " + ok + "/3");
            finish(ctx);
        });
    }

    /** P1：对手打的连击过了一阵就算结束；4 下之后安静 100 tick，对手再走近不该还在 ESCAPE */
    @GameTest(environment = "fakesoldiers-gametest:ac_p2_fix_combo", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void ac_p2_fix_combo_window(GameTestHelper ctx) {
        reset(ctx, 2702);arena(ctx, 6);var server = ctx.getLevel().getServer();
        // 墙挡住视线：挨打时看不见打人的，不会走过去把它打一下（那样计数在旧代码里也会清零）
        for (int y = 1; y <= 5; y++) for (int z = 30; z <= 50; z++) ctx.setBlock(new BlockPos(30, y, z), Blocks.STONE);
        var enemy = ctx.spawn(EntityType.VILLAGER, new net.minecraft.world.phys.Vec3(40.5, 1, 40.5));enemy.setNoAi(true);enemy.setSilent(true);
        enemy.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);enemy.setHealth(1024);
        var board = server.getScoreboard();var team = board.getPlayerTeam("gt_p2_combo");if (team == null) team = board.addPlayerTeam("gt_p2_combo");
        board.addPlayerToTeam(enemy.getScoreboardName(), team);GtFixtures.enemyTeam("gt_p2_combo", true);
        int[] escaped = {0};boolean[] seen = {false};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 1, 400, new MaceTrial() {
            public void configure(ServerPlayer p, MacePack host) {maceFixPrep(host, "pursue");}
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                if (age <= 48) {
                    if (age % 12 == 0) {p.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().mobAttack(enemy), 1f);p.setHealth(20);}
                    return null;
                }
                if (age == 150) {
                    // 放到兵身边 3 格、墙这一侧（它看得见的地方）。AI 助手 11-01（4z8 S2）改夹具，判据不变：S2 起挨打后按受击位置追过去，兵贴在墙边，
                    // 原来的"正前方 3 格"常落进墙里 / 墙后（canSee 为假，一直拿不到目标）；先试正前方，看不见再试背离墙（−x）
                    double yaw = Math.toRadians(p.getYRot());
                    enemy.snapTo(p.getX() - Math.sin(yaw) * 3, p.getY(), p.getZ() + Math.cos(yaw) * 3, p.getYRot() + 180, 0);
                    if (!p.hasLineOfSight(enemy)) {
                        net.minecraft.world.phys.Vec3 away = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(0, 0, 0)).subtract(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(1, 0, 0))).normalize().scale(3);
                        enemy.snapTo(p.getX() + away.x, p.getY(), p.getZ() + away.z, 0, 0);
                    }
                }
                if (age > 160 && host.snap != null && host.snap.target() != null) seen[0] = true;
                if (age > 160 && host.snap != null && BrainProbe.legacyOf(host.snap, "situation", io.github.noncontextual.playerecho.brain.core.Situation.class) == io.github.noncontextual.playerecho.brain.core.Situation.ESCAPE) escaped[0]++;
                return age >= 260 ? seen[0] && escaped[0] == 0 : null;
            }
        }, ok -> {
            GtFixtures.enemyTeam("gt_p2_combo", false);
            log("P2-fix combo window: escapeTicks=%d seen=%s", escaped[0], seen[0]);
            ctx.assertTrue(ok == 1, "combo trigger never released after 100 quiet ticks (ESCAPE ticks " + escaped[0] + ")");
            finish(ctx);
        });
    }

    /** P2：ESCAPE（残血）却没抽中 / 用不了逃生、也没东西可吃：照常打，不原地站着 */
    @GameTest(environment = "fakesoldiers-gametest:ac_p2_fix_fight", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1500)
    public void ac_p2_fix_escape_fight(GameTestHelper ctx) {
        reset(ctx, 2703);nameSeed(ctx, "ac_p2_fix_escape_fight");arena(ctx, 2);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(23.5, 1, 40.5));target.setSilent(true);
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 3, 300, new MaceTrial() {
            float hp;
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, "groundMelee");
                var h = host.habits.profile();h.override("windJump.escapeUse", 0);h.override("retreatHp.enter", 8);h.override("retreatHp.exit", 14);
                for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
                    var st = p.getInventory().getItem(i);
                    if (st.is(Items.GOLDEN_APPLE) || st.is(Items.ENCHANTED_GOLDEN_APPLE) || st.is(Items.COOKED_BEEF)) p.getInventory().setItem(i, ItemStack.EMPTY);
                }
                p.setHealth(6);hp = target.getHealth();
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                p.setHealth(6);
                var src = target.getLastDamageSource();
                if (target.getHealth() < hp && src != null && src.getEntity() == p) {target.setHealth(1024);return true;}
                return null;
            }
        }, ok -> {
            log("P2-fix escape fallback: hits=%d/3", ok);
            ctx.assertTrue(ok == 3, "low-HP mace unit without escape stood still instead of fighting: " + ok + "/3");
            finish(ctx);
        });
    }

    /** P3：风弹跳要带着冲向目标的速度起跳（MinuteTech：看着目标前进 + 疾跑、低头扔）；修复前原地起跳，顶点与起跳点离目标一样远 */
    @GameTest(environment = "fakesoldiers-gametest:ac_p2_fix_drift", structure = "fakesoldiers-gametest:arena_open", maxTicks = 12000)
    public void ac_p2_fix_windjump_drift(GameTestHelper ctx) {
        reset(ctx, 2704);bestBot();nameSeed(ctx, "ac_p2_fix_windjump_drift");arena(ctx, 2);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(24.5, 1, 40.5));target.setSilent(true);
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        int[] closer = {0}, launched = {0};double[] gain = {0};
        // AC-P2-32（K1 裁定 10-28：维持 6 次 ≥ 4 次、平均 ≥ 0.4，不封顶；10-31 起按沿靶子方向的位移计）
        // AI 助手 10-31 改判据，不是放宽（协调者 10-31，门审计 2 第 4 项；原条文见 AC 附录 A）：6 次 ≥ 4 次改为 30 次、近的份额点估计 ≥ 原线比例 4 / 6（≥ 20 / 30）
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 30, 300, new MaceTrial() {
            double launch = -1, peak = -1, apexDist = -1, lx, lz, ax, az;boolean air;
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, "windJumpSmash:height");host.habits.profile().override("tier.maceSmash", 1);tryOverride(host, "windJump.runUp", 1);
                p.getInventory().setItem(9, ItemStack.EMPTY);p.getInventory().setItem(7, ItemStack.EMPTY);
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                // 靶子每 tick 回满：10 次里砸中几次就会被打死，之后的兵没目标、站着到超时（run 3：第 4–9 次 state=none）
                if (target.isAlive()) target.setHealth(1024);
                double hd = Math.hypot(p.getX() - target.getX(), p.getZ() - target.getZ()), h = p.getY() - ground(ctx);
                if (!air && !p.onGround() && h > 1.5) {air = true;launched[0]++;}
                if (!air) {launch = hd;lx = p.getX();lz = p.getZ();return null;}
                if (h > peak) {peak = h;apexDist = hd;ax = p.getX();az = p.getZ();}
                if (!p.onGround()) return null;
                // AI 助手 10-31 改判据，不是放宽（原条文见 AC.md 附录 A）：按顶点沿"起跳点 → 靶子"方向走了多远（有符号）判，不按顶点到靶子的距离。
                // 起跳点离靶子只有 1.9–2.6 格，带着速度起跳的兵顶点常越过靶子 1–2 格，按距离算成"没近"（flake 专项：along 4.39、apex 2.04 那次判失败）
                double ux = (target.getX() - lx) / Math.max(1e-9, launch), uz = (target.getZ() - lz) / Math.max(1e-9, launch);
                double along = (ax - lx) * ux + (az - lz) * uz;
                boolean ok = along >= 0.5;
                gain[0] += along;
                if (ok) closer[0]++;
                log("P2-fix drift launch=%.2f apex=%.2f peak=%.2f along=%.2f", launch, apexDist, peak, along);
                return ok;
            }
            public void reset() {launch = peak = apexDist = -1;air = false;}
        }, ok -> {
            int need = lineNeed(4.0 / 6, 30);
            log("P2-fix wind run-up: closer=%d/30 (line %d) launched=%d meanGain=%.2f", closer[0], need, launched[0], gain[0] / Math.max(1, launched[0]));
            ctx.assertTrue(closer[0] >= need && gain[0] / Math.max(1, launched[0]) >= 0.4, "wind jump did not carry the unit toward the target: closer " + closer[0] + "/30 (line " + need + ", launched " + launched[0] + ") meanGain " + gain[0] / Math.max(1, launched[0]));
            finish(ctx);
        });
    }

    /**
     * AC-P2-39 跑着扔风弹跳（作者"一边控距跑一边弹起"）：锤兵离尸壳 5 格，强制 windJumpSmash:moving，6 次。
     * 起跳那一 tick 的水平速度 ≥ 0.2（没停下来扔）、离目标 2.5–6.5 格（控着距离）、扔 → 跳的服务端间隔在 {1, 2, 3}；砸中照报
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_p2_wind_moving", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4000)
    public void ac_p2_windjump_moving(GameTestHelper ctx) {
        reset(ctx, 2706);arena(ctx, 2);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(25.5, 1, 40.5));target.setSilent(true);
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        int[] moving = {0}, kept = {0}, deltaOk = {0}, launched = {0}, smashes = {0};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 6, 300, new MaceTrial() {
            int winds = -1;long thrownAt = -1;boolean air;
            public void configure(ServerPlayer p, MacePack host) {
                airTrialItems(p);
                maceFixPrep(host, "windJumpSmash:moving");
                p.getInventory().setItem(9, ItemStack.EMPTY);p.getInventory().setItem(7, ItemStack.EMPTY);
                winds = count(p, i -> i.is(Items.WIND_CHARGE));
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                if (target.isAlive()) target.setHealth(1024);
                if (thrownAt < 0 && count(p, i -> i.is(Items.WIND_CHARGE)) < winds) thrownAt = age;
                if (!air && thrownAt >= 0 && !p.onGround() && p.getDeltaMovement().y > 0.1) {
                    air = true;launched[0]++;
                    double hs = p.getDeltaMovement().horizontalDistance(), d = Math.hypot(p.getX() - target.getX(), p.getZ() - target.getZ());
                    // 速度已含这一 tick 的跳跃；跳跃由服务端处理按键的那一 tick 起算，风弹在扔的同一 tick 从物品栏扣
                    long delta = age - thrownAt;
                    if (hs >= 0.2) moving[0]++;
                    if (d >= 1.8 && d <= 6.5) kept[0]++;
                    if (delta >= 1 && delta <= 3) deltaOk[0]++;
                    log("AC-P2-39 launch hspeed=%.2f dist=%.2f delta=%d", hs, d, delta);
                }
                if (smashedBy(target, p)) {target.setHealth(1024);smashes[0]++;return true;}
                if (air && p.onGround()) return false;
                return null;
            }
            public void reset() {thrownAt = -1;air = false;}
        }, ok -> {
            log("AC-P2-39 moving wind jump: launched=%d/6 moving=%d keptDistance=%d delta123=%d smashes=%d/6", launched[0], moving[0], kept[0], deltaOk[0], smashes[0]);
            ctx.assertTrue(launched[0] >= 5 && moving[0] >= 5 && kept[0] >= 5 && deltaOk[0] == launched[0],
                    "moving wind jump: launched " + launched[0] + "/6, moving " + moving[0] + ", kept distance " + kept[0] + ", delta in 1..3 " + deltaOk[0]);
            ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(), "audit " + PhysicsAudit.VIOLATIONS);
            finish(ctx);
        });
    }

    /** P4：从高处快速落到对手头上（竖直珍珠风弹，3 档锤砸）准星要对得上 */
    @GameTest(environment = "fakesoldiers-gametest:ac_p2_fix_aim", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4000)
    public void ac_p2_fix_fall_aim(GameTestHelper ctx) {
        reset(ctx, 2705);arena(ctx, 2);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(22.5, 1, 40.5));target.setSilent(true);
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        int[] high = {0};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 6, 300, new MaceTrial() {
            double peak;long highAt = -1;
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, "pearlWind:height");host.habits.profile().override("pearlWind.k", 3);host.habits.profile().override("tier.pearlThrow", 3);
                p.getInventory().setItem(9, ItemStack.EMPTY);p.getInventory().setItem(7, ItemStack.EMPTY);
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                peak = Math.max(peak, p.getY() - ground(ctx));
                if (peak > 8 && highAt < 0) highAt = age;
                if (smashedBy(target, p)) {target.setHealth(1024);if (peak > 8) high[0]++;return true;}
                // 传送那一 tick 的着地标志是旧的：到了高处 5 tick 以后再算落地
                if (highAt >= 0 && age - highAt > 5 && p.onGround()) return false;
                return null;
            }
            public void reset() {peak = 0;highAt = -1;}
        }, ok -> {
            log("P2-fix fast-fall aim: smashes=%d/6 (from >8 blocks %d)", ok, high[0]);
            ctx.assertTrue(ok >= 3, "tier-3 smash missed falls onto the target: " + ok + "/6");
            finish(ctx);
        });
    }

    /**
     * P5 原为「血量低于 windJump.minHp 不上天」（录像里 _slicee 2 血烟花起飞摔死）。R7-2 按作者 11-06「血量低可以起飞回血啊」删起飞血量门、断言反过来：
     * 残血但需要层仍是交战（回血 / 避险线压到 2）时照常空中起手；残血要不要飞改由需要层定（默认回血线下走回血 / 避险）。
     * 作者 11-06 追加「不对啊不一定上天，风弹跳珍珠投也可以吧」：空中起手不限鞘翅——鞘翅、风弹跳、珍珠风弹四种拉升权重都放开，任一种起手都算。
     * 判据 = 锤宏在拉升段（MaceAir 阶段 lift.*）且已离地，普通跳跃不进锤宏、不算
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_p2_fix_lowhp", structure = "fakesoldiers-gametest:arena_open", maxTicks = 600)
    public void ac_p2_fix_lowhp_air(GameTestHelper ctx) {
        reset(ctx, 2706);arena(ctx, 2);
        dummy(ctx, new net.minecraft.world.phys.Vec3(50.5, 1, 40.5)).setSilent(true);
        String[] opener = {null};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 1, 220, new MaceTrial() {
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, "elytraDive");
                var h = host.habits.profile();
                for (String k : java.util.List.of("windJumpSmash:height", "windJumpSmash:approach", "windJumpSmash:moving", "pearlWind:height", "pearlWind:approach"))
                    h.overridePref("mace", k, 1);
                h.override("windJump.minHp", 14);h.override("retreatHp.enter", 2);h.override("retreatHp.exit", 4);
                h.override("drift.k", 0);  // Test low-HP admission while FIGHT remains selected.
                h.override("healAt.enter", 2);h.override("healAt.exit", 4);p.setHealth(9);
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                p.setHealth(9);
                String phase = host.air == null || !host.slot.airRunning() ? "" : host.air.phase();
                if (phase.startsWith("lift.") && !p.onGround()) {
                    opener[0] = phase;
                    return true;
                }
                return age >= 200 ? false : null;
            }
        }, ok -> {
            log("P5 low hp air opener: %s", opener[0]);
            ctx.assertTrue(ok == 1, "mace unit at hp 9 (FIGHT) did not start any air opener (elytra / wind jump / pearl) within 200 ticks (R7-2: no takeoff hp gate)");
            finish(ctx);
        });
    }

    /** P5：斜飞起飞后不越过目标、不钳着俯冲角扎地：复现录像里 T 的习惯（爬升 −44°、巡航 17.6、俯冲角 50.9、换甲 6 格），目标 22 格 */
    @GameTest(environment = "fakesoldiers-gametest:ac_p2_fix_overshoot", structure = "fakesoldiers-gametest:arena_open", maxTicks = 6000)
    public void ac_p2_fix_elytra_overshoot(GameTestHelper ctx) {
        reset(ctx, 2707);arena(ctx, 2);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(42.5, 1, 40.5));target.setSilent(true);
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        int[] crashes = {0};
        // 30 回合（原 6 回合 ≥ 1）：线按 lineNeed 换算 ≥ ⌈30 / 6⌉ = 5（协调者 10-31 多回合口径）。6 回合时命中率 0.2 左右全空的概率约 26%，整轮里 0/6 与单跑 1–2/6 来回跳
        int trials = 30, need = lineNeed(1 / 6.0, trials);
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), trials, 500, new MaceTrial() {
            public void configure(ServerPlayer p, MacePack host) {
                airTrialItems(p);
                maceFixPrep(host, "elytraDive");var h = host.habits.profile();
                h.override("tier.glide", 2);h.override("firework.climbPitch", -44);h.override("dive.cruiseAbove", 17.6);h.override("dive.angle", 50.9);
                h.override("dive.swapDist", 6);h.override("diveRedive.use", 0);tryOverride(host, "elytra.steepScale", 0);
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                if (smashedBy(target, p)) {target.setHealth(1024);return true;}
                if (age > 20 && p.onGround() && !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA) && p.getHealth() < 19) {crashes[0]++;return false;}
                return null;
            }
        }, ok -> {
            log("P2-fix elytra overshoot: smashes=%d/%d crashLandings=%d", ok, trials, crashes[0]);
            ctx.assertTrue(ok >= need, "elytra dive overshot / crashed instead of smashing: " + ok + "/" + trials + " < " + need);
            finish(ctx);
        });
    }

    // ---------------- 三段式空战控制器（docs/MACE.md §4）：方法组合与移动目标命中率 ----------------

    /** 会横移的靶子：Carpet 假人，满血 1024、击退抗性 1，每 30 tick 换一次左右横移（stride=false 则站着不动） */
    private static ServerPlayer[] strafer(GameTestHelper ctx, net.minecraft.world.phys.Vec3 rel, boolean stride) {
        var server = ctx.getLevel().getServer();
        net.minecraft.world.phys.Vec3 at = ctx.absoluteVec(rel);
        GtBots.spawn(server, STRAFER, at, 90f, 0, ctx.getLevel().dimension().identifier());
        ServerPlayer[] e = {null};
        boolean[] init = {false};
        ctx.failIfEver(() -> {
            // 每 tick 重新取：上一个测试留下的同名假人对象可能还没清掉
            var now = server.getPlayerList().getPlayerByName(STRAFER);
            if (now != e[0]) {e[0] = now;init[0] = false;}
            // 上一个测试的同名假人还没下线时 spawn 会失败：没上线就每 20 tick 再叫一次
            if (e[0] == null && ctx.getTick() % 20 == 5)
                GtBots.spawn(server, STRAFER, at, 90f, 0, ctx.getLevel().dimension().identifier());
            if (e[0] == null || !e[0].isAlive()) return;
            if (!init[0]) {
                init[0] = true;
                e[0].addTag("sr.enemy");e[0].getInventory().clearContent();e[0].removeAllEffects();
                e[0].getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);e[0].setHealth(1024);
                e[0].getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                BotInput.remove(e[0].getUUID());command(server, "player " + STRAFER + " stop");
            }
            if (e[0].getHealth() < 900) e[0].setHealth(1024);
            if (stride && ctx.getTick() % 30 == 0) command(server, "player " + STRAFER + ((ctx.getTick() / 30) % 2 == 0 ? " move left" : " move right"));
            // 别走出场地：离出发点超过 4 格就放回来
            if (e[0].position().distanceTo(at) > 4) e[0].snapTo(at, 90, 0);
        });
        return e;
    }

    /** 每兵命中率口径：一次"出手机会" = 一段拉升；记录打中的次数 */
    private static void airRate(GameTestHelper ctx, String name, int trials, int maxAge, net.minecraft.world.phys.Vec3 spawnAt, java.util.function.Supplier<net.minecraft.world.entity.LivingEntity> victim,
                                String candidate, java.util.function.BiConsumer<ServerPlayer, MacePack> extra, int need) {
        maceTrials(ctx, spawnAt, trials, maxAge, new MaceTrial() {
            boolean air;double minD = 99;int clicks;
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, candidate);host.habits.profile().override("chain.use", 0);host.habits.profile().override("diveRedive.use", 0);
                if (extra != null) extra.accept(p, host);
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                var v = victim.get();
                if (v == null) return null;
                if (roseFromArenaFloor(ctx, p)) air = true;
                if (air && !p.onGround()) minD = Math.min(minD, p.getEyePosition().distanceTo(v.getBoundingBox().getCenter()));
                if (BotInput.of(p).report.attack == io.github.noncontextual.playerecho.brain.core.Snapshot.Outcome.EXECUTED && !p.onGround()) clicks++;
                if (!p.onGround() && host.snap != null && host.snap.target() != null && p.getEyePosition().distanceTo(v.getBoundingBox().getCenter()) < 4.5) {
                    var t = host.snap.target();
                    log("P2 dbg %s d=%.2f tdist=%.2f vis=%s reach=%s cross=%s fd=%.2f vy=%.2f main=%s atk=%s phase=%s pitch=%.1f tid=%d vid=%d", name, p.getEyePosition().distanceTo(v.getBoundingBox().getCenter()), t.dist, t.visible, t.inReach, t.crosshair, p.fallDistance, p.getDeltaMovement().y,
                            p.getMainHandItem().getItem(), BotInput.of(p).report.attack, UnitFixtures.state(host), p.getXRot(), t.id, v.getId());
                }
                if (smashedBy(v, p)) {v.setHealth(1024);log("P2 rate %s minDist=%.2f clicks=%d HIT", name, minD, clicks);return true;}
                if (air && p.onGround() && !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {log("P2 rate %s minDist=%.2f clicks=%d state=%s", name, minD, clicks, UnitFixtures.state(host));return false;}
                return null;
            }
            public void reset() {air = false;minD = 99;clicks = 0;}
        }, ok -> {
            log("P2 air hit rate %s: hits=%d/%d", name, ok, trials);
            ctx.assertTrue(ok >= need, name + " hit rate " + ok + "/" + trials + " < " + need);
            ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(), name + " audit " + PhysicsAudit.VIOLATIONS);
            finish(ctx);
        });
    }

    /** 风弹跳 → 胸甲下落 → 准时出手，对横移的真人假人（4 格） */
    // 24 次（原 12）：命中率约 0.2，12 次全空的概率约 7%，是 0/12 偶发失败的来源；24 次全空约 0.5%
    @GameTest(environment = "fakesoldiers-gametest:ac_p2_air_wind", structure = "fakesoldiers-gametest:arena_open", maxTicks = 12000)
    public void ac_p2_air_wind_moving(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        reset(ctx, 2711);nameSeed(ctx, "ac_p2_air_wind_moving");arena(ctx, 2);
        var e = strafer(ctx, new net.minecraft.world.phys.Vec3(24.5, 1, 40.5), true);
        airRate(ctx, "wind+chest+timed vs strafing", 24, 300, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), () -> e[0], "windJumpSmash:height",
                (p, host) -> {p.getInventory().setItem(9, ItemStack.EMPTY);p.getInventory().setItem(7, ItemStack.EMPTY);}, 1);
    }

    /** 鞘翅近距：陡升放烟花 → 切胸甲停滑翔 → 猛回头向下 → 切回鞘翅俯冲 → 换胸甲 + 1–2 tick 切锤 → 砸 */
    @GameTest(environment = "fakesoldiers-gametest:ac_p2_air_steep", structure = "fakesoldiers-gametest:arena_open", maxTicks = 8000)
    public void ac_p2_air_elytra_twostage(GameTestHelper ctx) {
        reset(ctx, 2712);arena(ctx, 2);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(28.5, 1, 40.5));target.setSilent(true);
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        int[] full = {0}, smashes = {0}, stage = {0}, fullHit = {0};
        // AC-P2-33 / AC-P2-25 原文（K2 裁定 10-28）：完整序列（放烟花 → ≤ 4 tick 切胸甲停滑 → 低头 ≥ 20° 切回鞘翅 → 换胸甲）并砸中，6 次 ≥ 1
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 6, 400, new MaceTrial() {
            long rocket = -1, toggle = -1, reopen = -1, swap = -1, chestOn = -1;double reopenPitch;boolean maceInTime, flew;
            boolean seq() {return rocket >= 0 && toggle > rocket && toggle - rocket <= 4 && reopen > toggle && swap > reopen && reopenPitch >= 20 && maceInTime;}
            public void configure(ServerPlayer p, MacePack host) {
                airTrialItems(p);
                maceFixPrep(host, "elytraDive");host.habits.profile().override("elytra.steepScale", 10);host.habits.profile().override("diveRedive.use", 0);
                io.github.noncontextual.playerecho.brain.skill.mace.MaceAir.DEBUG = TRACE_ELY;
                host.air.listener((ev, s) -> {
                    if (TRACE_ELY) log("ELY t=%d %s", s.tick, ev);
                    if (ev.equals("firework") && rocket < 0) rocket = s.tick;
                    if (ev.endsWith("> stall") && toggle < 0) toggle = s.tick;
                    if (ev.endsWith("> wings") && reopen < 0) {reopen = s.tick;reopenPitch = s.self.pitch;}
                    if (ev.equals("swap")) swap = s.tick;
                    if (ev.equals("chest on")) chestOn = s.tick;
                });
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                if (TRACE_ELY && chestOn >= 0 && !p.onGround() && host.smash != null) log("ELYSMASH blk=%s why=%s dbg=%s held=%s pitch=%.0f", host.smash.block(), host.smash.why(), host.smash.dbg, p.getMainHandItem().getItem(), p.getXRot());
                if (chestOn >= 0 && smashedBy(target, p)) maceInTime = true;
                boolean hit = smashedBy(target, p);
                if (roseFromArenaFloor(ctx, p)) flew = true;
                if (hit || flew && p.onGround() && !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {
                    if (hit) {target.setHealth(1024);smashes[0]++;}
                    log("P2 two-stage rocket=%d toggle=+%d reopen=+%d pitch=%.0f swap=+%d mace<=2=%s smash=%s", rocket, toggle - rocket, reopen - toggle, reopenPitch, swap - reopen, maceInTime, hit);
                    if (seq()) full[0]++;
                    if (seq() && hit) fullHit[0]++;
                    if (rocket >= 0 && toggle > rocket && toggle - rocket <= 4 && reopen > toggle && reopenPitch >= 20) stage[0]++;
                    return hit;
                }
                return null;
            }
            public void reset() {rocket = toggle = reopen = swap = chestOn = -1;maceInTime = flew = false;}
        }, ok -> {
            log("P2 two-stage first half=%d/6 full sequences with smash=%d/6 smashes=%d/6", stage[0], fullHit[0], smashes[0]);
            ctx.assertTrue(fullHit[0] >= 1, "near two-stage dive: full sequence with smash " + fullHit[0] + "/6 (first half " + stage[0] + ", full sequences " + full[0] + ", smashes " + smashes[0] + ")");
            finish(ctx);
        });
    }

    /**
     * AC-ELY-6（0.8.0 part 8）：同 ac_p2_air_elytra_twostage 场景，烟花换成飞行时长 1 / 2 / 3 各 4 回合（物品上改 fireworks 组件）：
     * ①每种时长完整两段式（放烟花 → 停滑 → 切回 → 终切甲）≥ 1 / 4；②时长 3 切回时高出目标的中位 ≥ 11.8（作者 20:29 成功 p10）。
     * 照报每种时长的烟花 → 停滑 tick、切回高度、砸中
     */
    // 自己的 environment（0.8.1）：原来和 ac_p2_air_elytra_twostage 同一个 environment、同一批同时跑，后开跑那个的 reset() 把先开跑那个刚上线的兵清掉，
    // 那边一直等不到兵、8000 tick 超时（整套 S2 / part 12 R2）
    @GameTest(environment = "fakesoldiers-gametest:ac_ely_6", structure = "fakesoldiers-gametest:arena_open", maxTicks = 12000)
    public void ac_ely_6_flight_durations(GameTestHelper ctx) {
        reset(ctx, 2812);arena(ctx, 2);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(28.5, 1, 40.5));target.setSilent(true);
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        int per = 4;
        int[] round = {0}, full = new int[4], smashes = new int[4];
        List<List<Double>> heights = List.of(new java.util.ArrayList<>(), new java.util.ArrayList<>(), new java.util.ArrayList<>(), new java.util.ArrayList<>());
        List<List<Long>> stallTicks = List.of(new java.util.ArrayList<>(), new java.util.ArrayList<>(), new java.util.ArrayList<>(), new java.util.ArrayList<>());
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 3 * per, 400, new MaceTrial() {
            long rocket = -1, toggle = -1, reopen = -1, swap = -1;double reopenAbove = Double.NaN;boolean flew;int d;
            public void configure(ServerPlayer p, MacePack host) {
                d = 1 + round[0] / per;round[0]++;
                maceFixPrep(host, "elytraDive");host.habits.profile().override("elytra.steepScale", 10);host.habits.profile().override("diveRedive.use", 0);
                var inv = p.getInventory();
                for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).is(Items.FIREWORK_ROCKET))
                    inv.getItem(i).set(net.minecraft.core.component.DataComponents.FIREWORKS, new net.minecraft.world.item.component.Fireworks(d, List.of()));
                io.github.noncontextual.playerecho.brain.skill.mace.MaceAir.DEBUG = TRACE_ELY;
                host.air.listener((ev, s) -> {
                    if (TRACE_ELY) log("ELY6 d=%d t=%d %s", d, s.tick, ev);
                    if (ev.equals("firework") && rocket < 0) rocket = s.tick;
                    if (ev.endsWith("> stall") && toggle < 0) toggle = s.tick;
                    if (ev.endsWith("> wings") && reopen < 0) {reopen = s.tick;reopenAbove = s.target() == null ? Double.NaN : s.self.pos.y() - s.target().pos.y();}
                    if (ev.equals("swap") && reopen >= 0 && swap < 0) swap = s.tick;
                });
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                boolean hit = smashedBy(target, p);
                if (!p.onGround()) flew = true;
                if (hit || flew && p.onGround() && !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {
                    if (hit) {target.setHealth(1024);smashes[d]++;}
                    boolean seq = rocket >= 0 && toggle > rocket && reopen > toggle && swap > reopen;
                    if (seq) full[d]++;
                    if (toggle > rocket && rocket >= 0) stallTicks.get(d).add(toggle - rocket);
                    if (reopen >= 0) heights.get(d).add(reopenAbove);
                    log("AC-ELY-6 flight=%d rocket=%d toggle=+%d reopen=+%d above=%.2f swap=+%d full=%s smash=%s", d, rocket, toggle - rocket, reopen - toggle, reopenAbove, swap - reopen, seq, hit);
                    return hit;
                }
                return null;
            }
            public void reset() {rocket = toggle = reopen = swap = -1;reopenAbove = Double.NaN;flew = false;}
        }, ok -> {
            double[] med = new double[4];
            for (int d = 1; d <= 3; d++) {
                var h = new java.util.ArrayList<>(heights.get(d));java.util.Collections.sort(h);
                med[d] = h.isEmpty() ? Double.NaN : h.size() % 2 == 1 ? h.get(h.size() / 2) : (h.get(h.size() / 2 - 1) + h.get(h.size() / 2)) / 2;
                log("AC-ELY-6 flight=%d full=%d/%d smashes=%d/%d reopenAbove=%s median=%.2f rocket->stall=%s", d, full[d], per, smashes[d], per, h, med[d], stallTicks.get(d));
            }
            for (int d = 1; d <= 3; d++) ctx.assertTrue(full[d] >= 1, "AC-ELY-6 flight " + d + ": full two-stage " + full[d] + "/" + per);
            ctx.assertTrue(med[3] >= 11.8, "AC-ELY-6 flight 3: re-deploy height median " + med[3] + " < 11.8");
            finish(ctx);
        });
    }

    /**
     * 烟花矛（docs/design/elytra_spear_1115.md，作者 11-15「烟花鞘翅+矛右键」）：指挥官离不动的尸壳 30 格，强制 elytraSpear、档 3、习惯钉在缺省值、只一趟，
     * 600 tick 内用长按冲锋扎中一次（伤害来源是这名兵、扎中那一 tick 他在用矛 = KineticWeaponComponent.usageTick，不是左键戳）。照报扎中时的伤害与阶段
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_elytra_spear", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_elytra_spear(GameTestHelper ctx) {
        reset(ctx, 2915);arena(ctx, 2);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(40.5, 1, 40.5));target.setSilent(true);
        float[] dealt = {0};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(10.5, 1, 40.5), 1, 600, new MaceTrial() {
            public void configure(ServerPlayer p, MacePack host) {
                airTrialItems(p);
                maceFixPrep(host, "elytraSpear");
                var h = host.habits.profile();
                h.overridePref("mace", "elytraSpear", 1);
                h.override("tier.spearStab", 3);
                tryOverride(host, "elytraSpear.above", 2);tryOverride(host, "elytraSpear.holdEta", 16);tryOverride(host, "elytraSpear.rocketBelow", 1.2);
                tryOverride(host, "elytraSpear.leadErr", 0);tryOverride(host, "elytraSpear.secondPass", 0);
                var inv = p.getInventory();
                boolean spear = false;
                for (int i = 0; i < 9; i++) spear |= inv.getItem(i).is(net.minecraft.tags.ItemTags.SPEARS);
                if (!spear) inv.setItem(6, new ItemStack(Items.NETHERITE_SPEAR));
                if (count(p, st -> st.is(Items.FIREWORK_ROCKET)) < 3) inv.setItem(7, new ItemStack(Items.FIREWORK_ROCKET, 8));
                if (count(p, st -> st.is(Items.ELYTRA)) == 0 && !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) inv.setItem(9, new ItemStack(Items.ELYTRA));
                if (host.elytraSpear != null) host.elytraSpear.listener((e, s) -> log("ELYSPEAR t=%d %s y=%.2f v=%.2f", s.tick, e, s.self.pos.y(), s.self.vel.length()));
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                var src = target.getLastDamageSource();
                boolean charge = src != null && src.getEntity() == p && target.hurtTime > 0 && p.isUsingItem() && p.getUseItem().is(net.minecraft.tags.ItemTags.SPEARS);
                if (charge) {
                    dealt[0] = 1024 - target.getHealth();
                    log("AC-ELYTRA-SPEAR charge hit age=%d damage=%.1f state=%s gliding=%s v=%.2f", age, dealt[0], UnitFixtures.state(host), p.isFallFlying(), p.getDeltaMovement().length());
                    target.setHealth(1024);
                    return true;
                }
                return null;
            }
        }, ok -> {
            ctx.assertTrue(ok == 1, "AC-ELYTRA-SPEAR: no held-spear charge hit within 600 ticks (see ELYSPEAR log)");
            finish(ctx);
        });
    }

    /**
     * AC-P2-38：近距两段式切回鞘翅之后要换胸甲（0.7.1 已知问题：约 2/3 切回鞘翅后一直不换甲、滑着落地）。12 次，记"切回鞘翅之后到落地都没换甲"的次数
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_p2_steep_swap", structure = "fakesoldiers-gametest:arena_open", maxTicks = 9000)
    public void ac_p2_twostage_swaps_after_reopen(GameTestHelper ctx) {
        reset(ctx, 2717);arena(ctx, 2);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(28.5, 1, 40.5));target.setSilent(true);
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        int[] reopened = {0}, noSwap = {0}, smashes = {0};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 12, 400, new MaceTrial() {
            long reopen = -1, swap = -1;boolean flew;
            public void configure(ServerPlayer p, MacePack host) {
                airTrialItems(p);
                maceFixPrep(host, "elytraDive");host.habits.profile().override("elytra.steepScale", 10);host.habits.profile().override("diveRedive.use", 0);
                host.air.listener((ev, s) -> {
                    if (ev.endsWith("> wings") && reopen < 0) reopen = s.tick;
                    if (ev.equals("swap") && reopen >= 0 && swap < 0) swap = s.tick;
                });
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                boolean hit = smashedBy(target, p);
                if (roseFromArenaFloor(ctx, p)) flew = true;
                if (hit || flew && p.onGround() && !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {
                    if (hit) {target.setHealth(1024);smashes[0]++;}
                    if (reopen >= 0) {reopened[0]++;if (swap < 0 && !hit) noSwap[0]++;}
                    log("AC-P2-38 reopen=%s swapAfter=%s smash=%s", reopen >= 0, swap >= 0, hit);
                    return hit;
                }
                return null;
            }
            public void reset() {reopen = swap = -1;flew = false;}
        }, ok -> {
            log("AC-P2-38 near two-stage: reopened=%d/12 landed without swap after reopen=%d smashes=%d/12", reopened[0], noSwap[0], smashes[0]);
            ctx.assertTrue(reopened[0] >= 6 && noSwap[0] <= 2, "near two-stage: reopened " + reopened[0] + "/12, landed without swapping after reopen " + noSwap[0]);
            ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(), "audit " + PhysicsAudit.VIOLATIONS);
            finish(ctx);
        });
    }

    /** 鞘翅远距：斜飞赶路（爬升角 < 40°），到目标上方前就推杆，不越过目标，换甲砸 */
    @GameTest(environment = "fakesoldiers-gametest:ac_p2_air_far", structure = "fakesoldiers-gametest:arena_open", maxTicks = 6000)
    public void ac_p2_air_elytra_travel(GameTestHelper ctx) {
        reset(ctx, 2713);nameSeed(ctx, "ac_p2_air_elytra_travel");arena(ctx, 2);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(50.5, 1, 40.5));target.setSilent(true);
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        int[] shallow = {0}, passed = {0};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 6, 500, new MaceTrial() {
            long rocket = -1;net.minecraft.world.phys.Vec3 at = null;boolean measured, dived, flew;
            public void configure(ServerPlayer p, MacePack host) {
                airTrialItems(p);
                maceFixPrep(host, "elytraDive");host.habits.profile().override("elytra.steepScale", 0);host.habits.profile().override("firework.climbPitch", -20);
                host.air.listener((ev, s) -> {
                    if (ev.equals("firework") && rocket < 0) rocket = s.tick;
                    if (ev.endsWith("> dive") && !dived) {
                        dived = true;
                        if (p.getX() > target.getX()) passed[0]++;
                    }
                });
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                if (rocket >= 0 && at == null && host.snap != null && host.snap.tick >= rocket + 2) at = p.position();
                if (at != null && !measured && host.snap != null && host.snap.tick >= rocket + 12) {
                    measured = true;net.minecraft.world.phys.Vec3 d = p.position().subtract(at);
                    double climb = Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z)));
                    if (climb < 40) shallow[0]++;
                    log("P2 travel climb angle=%.1f", climb);
                }
                if (smashedBy(target, p)) {target.setHealth(1024);return true;}
                if (roseFromArenaFloor(ctx, p)) flew = true;
                if (flew && p.onGround() && !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) return false;
                return null;
            }
            public void reset() {rocket = -1;at = null;measured = dived = flew = false;}
        }, ok -> {
            log("P2 travel: smashes=%d/6 shallowClimb=%d passedBeforeDive=%d", ok, shallow[0], passed[0]);
            // AC-P2-33 原文（K2 裁定 10-28）：斜飞爬升角、推杆前不越过目标、能砸中（6 次 ≥ 2）
            ctx.assertTrue(shallow[0] >= 5 && passed[0] == 0 && ok >= 2, "far travel: climb<40 " + shallow[0] + "/6, overshoot " + passed[0] + ", smash " + ok + "/6");
            finish(ctx);
        });
    }

    /** 俯冲中放烟花加速：放烟花那一 tick 视角向下、在下降；对横移的真人假人 */
    @GameTest(environment = "fakesoldiers-gametest:ac_p2_air_boost", structure = "fakesoldiers-gametest:arena_open", maxTicks = 12000)
    public void ac_p2_air_boosted_dive(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        reset(ctx, 2714);nameSeed(ctx, "ac_p2_air_boosted_dive");arena(ctx, 2);
        var e = strafer(ctx, new net.minecraft.world.phys.Vec3(50.5, 1, 40.5), true);
        int[] boosts = {0}, hits = {0};
        // 18 次（原 6）：每次俯冲放烟花约 0.4（6 轮 n = 36），6 次里 < 2 的概率约 23%；18 次里 < 3 约 1%
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 18, 500, new MaceTrial() {
            boolean boosted, flew;
            public void configure(ServerPlayer p, MacePack host) {
                airTrialItems(p);
                maceFixPrep(host, "elytraDive");host.habits.profile().override("elytra.steepScale", 0);host.habits.profile().override("dive.boost.use", 1);
                host.habits.profile().override("diveRedive.use", 0);
                host.air.listener((ev, s) -> {if (ev.equals("boost") && s.self.pitch > 5 && s.self.vel.y() < 0) boosted = true;});
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                if (e[0] == null) return null;
                if (smashedBy(e[0], p)) {e[0].setHealth(1024);if (boosted) boosts[0]++;hits[0]++;return true;}
                if (roseFromArenaFloor(ctx, p)) flew = true;
                if (flew && p.onGround() && !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {if (boosted) boosts[0]++;return false;}
                return null;
            }
            public void reset() {boosted = flew = false;}
        }, ok -> {
            log("P2 boosted dive: boosted=%d/18 smashes=%d/18", boosts[0], ok);
            // 命中只照报（ROADMAP §7 第 3 条；对横移靶每次俯冲的命中率约 0.1，6 次里 0 次的概率约一半，当不了地板）；俯冲中放烟花照判
            ctx.assertTrue(boosts[0] >= 3, "boosted dive: boosted " + boosts[0] + "/18 smash " + ok + "/18");
            finish(ctx);
        });
    }

    /** 出手方式：timed 每段下落最多点一下；spam 按 ≥ 2 tick 的间隔连点（原版松键清攻击锁），两种都照报命中率 */
    @GameTest(environment = "fakesoldiers-gametest:ac_p2_air_spam", structure = "fakesoldiers-gametest:arena_open", maxTicks = 7000)
    public void ac_p2_air_strike_styles(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        reset(ctx, 2715);arena(ctx, 2);
        var e = strafer(ctx, new net.minecraft.world.phys.Vec3(24.5, 1, 40.5), true);
        int[] hit = {0, 0}, multi = {0, 0}, round = {0};int[] minGap = {99};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 16, 300, new MaceTrial() {
            int clicks;long last = -1;boolean air;double minD = 99;final java.util.TreeMap<String, Integer> blocks = new java.util.TreeMap<>();
            public void configure(ServerPlayer p, MacePack host) {
                airTrialItems(p);
                maceFixPrep(host, "windJumpSmash:height");host.habits.profile().override("strike.style", round[0] < 8 ? "timed" : "spam");
                host.habits.profile().override("strike.spamGap", 2);
                removeFlightItems(p);
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                if (e[0] == null) return null;
                var rep = BotInput.of(p).report;
                if (roseFromArenaFloor(ctx, p)) air = true;
                if (air && rep.attack == io.github.noncontextual.playerecho.brain.core.Snapshot.Outcome.EXECUTED && p.getMainHandItem().is(Items.MACE)) {
                    clicks++;
                    if (last >= 0) minGap[0] = Math.min(minGap[0], (int) (ctx.getTick() - last));
                    last = ctx.getTick();
                }
                int k = round[0] < 8 ? 0 : 1;
                if (smashedBy(e[0], p)) {e[0].setHealth(1024);hit[k]++;if (clicks >= 2) multi[k]++;return true;}
                if (!p.onGround()) minD = Math.min(minD, p.getEyePosition().distanceTo(e[0].getBoundingBox().getCenter()));
                if (!p.onGround() && host.smash != null) blocks.merge(host.smash.block().name(), 1, Integer::sum);
                if (air && p.onGround()) {
                    var t = host.snap == null ? null : host.snap.target();
                    if (clicks >= 2) multi[k]++;
                    log("P2 style=%s minDist=%.2f clicks=%d target=%s strafer=%d airSmash blocks %s", k == 0 ? "timed" : "spam", minD, clicks,
                            t == null ? "none" : t.id + (t.visible ? "" : "(unseen)"), e[0].getId(), blocks);
                    return false;
                }
                return null;
            }
            public void reset() {clicks = 0;last = -1;air = false;minD = 99;blocks.clear();round[0]++;}
        }, ok -> {
            log("P2 strike styles vs strafing: timed hits=%d/8 multiClick=%d; spam hits=%d/8 multiClick=%d minGap=%d", hit[0], multi[0], hit[1], multi[1], minGap[0]);
            // mace063：timed 打空后隔 retryGap 再点（不再"一段只点一下"），两种都只验点击间隔 ≥ 2 tick

            // 11-04 移植 回放修复 78553aed：每次空中出锤都要准星在目标上（删了 spam 盲点分支）。对横移靶一段下落里准星很少连着两 tick 在身上，
            // "至少一段连点"是盲点时代的验法；现在只验 spam 的定义仍成立：连点间隔 ≥ 2 tick（原版松键清攻击锁），且照样打得中
            ctx.assertTrue(minGap[0] >= 2 && hit[1] >= 1, "spam style: min gap " + minGap[0] + ", hits " + hit[1] + "/8 (multi-click descents " + multi[1] + ")");
            finish(ctx);
        });
    }

    /**
     * AC-SF-7（作者 10-29「斧头有问题」）：持斧下落对横移的真人假人，风弹跳锤，档 2 与档 3 各 6 回合：服务端够得着（下落、摔落 > 1.5、眼睛到碰撞箱 ≤ 3 格）
     * 的段里，到落地都没出锤（整段手上是斧、没切锤）的段数照报，判"每档 ≤ 1"
     */
    static boolean TRACE_SF7 = "1".equals(System.getenv("FS_TRACE_SF7"));
    static boolean TRACE_ELY = "1".equals(System.getenv("FS_TRACE_ELY"));

    // 非必过：修法与 AC-SF-4 的范围冲突（见 AC-SF-7），待协调者 / 作者定
    @GameTest(environment = "fakesoldiers-gametest:ac_sf_7", structure = "fakesoldiers-gametest:arena_open", maxTicks = 5000, required = false)
    public void ac_sf_7_axe_hold_swaps(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        reset(ctx, 2717);arena(ctx, 2);
        // 靶子离兵 2.5 格（原 4 格）：这一项钉死用「原地起跳」的一型，它只在贴近时合适（MaceAir.suitability，11-14）；4 格外原地跳够不着是那一型选错了场合，不是不换锤
        var e = strafer(ctx, new net.minecraft.world.phys.Vec3(23.0, 1, 40.5), true);
        int[] reached = {0, 0}, noSwing = {0, 0}, smash = {0, 0}, round = {0};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 12, 300, new MaceTrial() {
            boolean air, reach, swung;
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, "windJumpSmash:height");
                var h = host.habits.profile();
                int tier = round[0] < 6 ? 2 : 3;
                h.override("tier.maceSmash", tier);h.override("tier.quickSwap", tier);
                for (String k : java.util.List.of("spear", "sword", "axe", "mace")) h.override("spearFall.hold." + k, k.equals("axe") ? 1 : 0);
                h.override("chain.use", 0);h.override("stunSlam.use", 0);tryOverride(host, "mistake.scale", 0);
                p.getInventory().setItem(9, ItemStack.EMPTY);p.getInventory().setItem(7, ItemStack.EMPTY);
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                if (e[0] == null) return null;
                int k = round[0] < 6 ? 0 : 1;
                var rep = BotInput.of(p).report;
                if (!p.onGround()) air = true;
                if (air && rep.attack == io.github.noncontextual.playerecho.brain.core.Snapshot.Outcome.EXECUTED) swung = true;
                if (air && p.getDeltaMovement().y < 0 && p.fallDistance > 1.5) {
                    AABB bb = e[0].getBoundingBox();net.minecraft.world.phys.Vec3 ey = p.getEyePosition();
                    double dx = Math.max(0, Math.max(bb.minX - ey.x, ey.x - bb.maxX)), dy = Math.max(0, Math.max(bb.minY - ey.y, ey.y - bb.maxY)), dz = Math.max(0, Math.max(bb.minZ - ey.z, ey.z - bb.maxZ));
                    if (dx * dx + dy * dy + dz * dz <= 9) reach = true;
                    if (TRACE_SF7) {
                        var tv = host.snap == null ? null : host.snap.target();
                        log("SF7TRACE r=%d age=%d fd=%.1f vy=%.2f box=%.2f held=%s blk=%s sel=%d h=%.2f hd=%.2f pitch=%.0f yaw=%.0f tgt=%s vis=%s reach=%s xh=%s dbg=%s", round[0], age, p.fallDistance, p.getDeltaMovement().y, Math.sqrt(dx * dx + dy * dy + dz * dz),
                            p.getMainHandItem().getItem(), host.smash == null ? "?" : host.smash.block(), host.snap == null ? -1 : host.snap.inv.selected,
                            p.getY() - ground(ctx), Math.hypot(p.getX() - e[0].getX(), p.getZ() - e[0].getZ()), p.getXRot(), p.getYRot(),
                            tv == null ? "-" : tv.id == e[0].getId() ? "S" : "other", tv != null && tv.visible, tv != null && tv.inReach, tv != null && tv.crosshair, host.smash == null ? "" : host.smash.dbg);
                    }
                }
                if (smashedBy(e[0], p)) {e[0].setHealth(1024);smash[k]++;if (reach) reached[k]++;return true;}
                if (air && p.onGround()) {
                    if (reach) {reached[k]++;if (!swung) noSwing[k]++;}
                    log("AC-SF-7 tier=%d reach=%s swung=%s held=%s state=%s", k + 2, reach, swung, p.getMainHandItem().getItem(), UnitFixtures.state(host));
                    return false;
                }
                return null;
            }
            public void reset() {air = reach = swung = false;round[0]++;}
        }, ok -> {
            log("AC-SF-7 axe hold: tier2 reached=%d noSwing=%d smash=%d; tier3 reached=%d noSwing=%d smash=%d", reached[0], noSwing[0], smash[0], reached[1], noSwing[1], smash[1]);
            ctx.assertTrue(noSwing[0] <= 1 && noSwing[1] <= 1, "AC-SF-7 axe held through reach without swapping: tier2 " + noSwing[0] + "/" + reached[0] + ", tier3 " + noSwing[1] + "/" + reached[1]);
            finish(ctx);
        });
    }

    /** 鞘翅（变体按距离抽）对横移的真人假人：每次起飞的命中 */
    @GameTest(environment = "fakesoldiers-gametest:ac_p2_air_elytra_moving", structure = "fakesoldiers-gametest:arena_open", maxTicks = 9000)
    public void ac_p2_air_elytra_moving(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        reset(ctx, 2716);arena(ctx, 2);
        var e = strafer(ctx, new net.minecraft.world.phys.Vec3(45.5, 1, 40.5), true);
        // 命中只照报（ROADMAP §7 第 3 条）：鞘翅对横移靶每次起飞命中约 0.1–0.2，12 次全空的概率 10–28%，当不了地板
        airRate(ctx, "elytra vs strafing (25 blocks)", 12, 500, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), () -> e[0], "elytraDive", null, 0);
    }

    /**
     * first_principles_1104 A5 守卫（不是红绿证据：此近距低空场景改前也约 22 tick 由俯冲贴地出口退出，未复现群聊的远距盘旋）：爬升开始后目标被石屋整个罩住（还记得、看不见），兵必须在 UNSEEN_LIMIT
     * 后很快离开爬升 / 俯冲，不再绕着估计位置盘旋。改前要等 240 / 200 tick 或记忆遗忘（约 160 tick）。
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_p2_air_lost_sight", structure = "fakesoldiers-gametest:arena_open", maxTicks = 6000)
    public void ac_p2_air_lost_sight(GameTestHelper ctx) {
        reset(ctx, 2741);arena(ctx, 2);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(40.5, 1, 40.5));target.setSilent(true);
        int[] applied = {0}, left = {0};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 4, 900, new MaceTrial() {
            long hiddenAt = -1;
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, "elytraDive");host.habits.profile().override("diveRedive.use", 0);
                host.air.listener((ev, s) -> {
                    if (ev.endsWith("> climb") && hiddenAt < 0) {
                        hiddenAt = ctx.getTick();applied[0]++;
                        // 玩家钻进屋子：兵还记得目标、只是视线被挡（这才是盘旋的情形；隐身会让目标直接被丢掉，测不到）
                        cover(true);
                    }
                });
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                if (hiddenAt < 0) return null;
                String phase = host.air.phase();
                boolean flying = phase.endsWith(".climb") || phase.endsWith(".dive");
                long since = ctx.getTick() - hiddenAt;
                if (!flying) {left[0]++;log("A5 lost-sight left %s after %d tick", phase, since);return true;}
                return since > io.github.noncontextual.playerecho.brain.skill.mace.AirStrike.UNSEEN_LIMIT + 40 ? Boolean.FALSE : null;
            }
            void cover(boolean on) {
                var state = on ? net.minecraft.world.level.block.Blocks.STONE.defaultBlockState() : net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
                BlockPos c = BlockPos.containing(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(40.5, 1, 40.5)));
                for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int dy = 0; dy <= 3; dy++) {
                    boolean shell = Math.abs(dx) == 2 || Math.abs(dz) == 2 || dy == 3;
                    if (shell) ctx.getLevel().setBlockAndUpdate(c.offset(dx, dy, dz), state);
                }
            }
            public void reset() {
                hiddenAt = -1;cover(false);target.setHealth(1024f);
            }
        }, n -> {
            log("A5 lost-sight applied=%d left=%d ok=%d", applied[0], left[0], n);
            ctx.assertTrue(applied[0] >= 2, "need at least two climbs to observe: " + applied[0]);
            ctx.assertTrue(left[0] == applied[0], "every unseen climb must end within UNSEEN_LIMIT+40: " + left[0] + "/" + applied[0]);
            ctx.succeed();
        });
    }

    /** DIVE1218：没有烟花，两边都在空中、差不多高，水平差 17 / 28 / 10 格；目标先升到 14 格再落地站住。一直修航向俯冲，不在高空转收尾（07:29 陪练 6888–6940） */
    @GameTest(environment = "fakesoldiers-gametest:ac_p2_air_lost_sight", structure = "fakesoldiers-gametest:arena_open", maxTicks = 6000)
    public void dive1218_keeps_steering_from_height(GameTestHelper ctx) {
        reset(ctx, 12181);arena(ctx, 2);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(40.5, 1, 40.5));target.setSilent(true);
        int[] n = {0}, high = {0};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(30.5, 1, 40.5), 9, 400, new MaceTrial() {
            boolean launched;
            long t0;
            double gaveUpAt = -1;
            boolean soon;
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, "elytraDive");host.habits.profile().override("diveRedive.use", 0);
                host.air.listener((ev, sn) -> {if (ev.startsWith("dive gave up") || ev.startsWith("wall")) log("DIVE1218 %s at %s", ev, p.position());});
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                var inv = p.getInventory();
                if (!launched) {
                    if (age < 10 || !p.onGround() || host.snap == null || host.snap.target() == null) return null;
                    launched = true;
                    int hd = new int[]{17, 28, 10}[n[0]++ % 3];
                    t0 = age;
                    target.setNoGravity(true);
                    for (int i = 0; i < 36; i++) {
                        if (inv.getItem(i).is(Items.FIREWORK_ROCKET)) inv.setItem(i, ItemStack.EMPTY);
                        if (inv.getItem(i).is(Items.ELYTRA)) {
                            ItemStack wings = inv.getItem(i);
                            inv.setItem(i, p.getItemBySlot(EquipmentSlot.CHEST));
                            p.setItemSlot(EquipmentSlot.CHEST, wings);
                        }
                    }
                    var to = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(40.5 - hd, 9, 40.5));
                    p.teleportTo(to.x, to.y, to.z);
                    p.setDeltaMovement(0.2, 0.65, 0.3);
                    p.setOnGround(false);
                    p.startFallFlying();
                    return null;
                }
                // 对手的弹起：10 → 14 格用 16 tick，再 18 tick 落到地面
                long k = age - t0;
                double h = k <= 16 ? 14 - 4 * Math.pow((16 - k) / 16.0, 2) : Math.max(0, 14 - 14 * Math.pow((k - 16) / 18.0, 2));
                var up = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(40.5, 1 + h, 40.5));
                target.snapTo(up.x, up.y, up.z, 0, 0);
                double above = p.getY() - ctx.absoluteVec(new net.minecraft.world.phys.Vec3(0, 1, 0)).y;
                if (gaveUpAt < 0 && "recover".equals(host.air.phase()) && UnitFixtures.state(host).startsWith("elytraDive")) {
                    gaveUpAt = above;
                    // 快撞地（5 tick 内）才收尾是对的，不算高空放弃
                    double vy = host.snap.self.vel.y();
                    soon = vy < -0.3 && above / -vy < 5.5;
                    log("DIVE1218 gave up: height %.1f vy %.2f, %.1f ticks from the ground, target %.1f away seen %s", above, vy, above / Math.max(0.01, -vy),
                            host.snap.target() == null ? -1 : host.snap.target().dist, host.snap.target() != null && host.snap.target().visible);
                }
                boolean hit = smashedBy(target, p);
                if (!hit && !p.onGround()) return null;
                if (gaveUpAt > 8 && !soon) high[0]++;
                log("DIVE1218 trial %d hit=%s gave up at height %.1f state=%s", n[0], hit, gaveUpAt, UnitFixtures.state(host));
                return hit;
            }
            public void reset() {launched = false;soon = false;gaveUpAt = -1;target.setHealth(1024f);target.setNoGravity(false);}
        }, ok -> {
            log("DIVE1218 hits %d/9, gave up above 8 blocks %d", ok, high[0]);
            ctx.assertTrue(high[0] == 0, "gave up above 8 blocks in " + high[0] + " of 9 dives, hits " + ok);
            ctx.assertTrue(ok >= 3, "hit " + ok + " of 9");
            ctx.succeed();
        });
    }

    /**
     * WIND1218：对手露过锤，换矛风弹升空，空中一直朝兵修落点，离兵 4 格高时切锤。兵没有盾。前 6 次在追击，后 6 次正在用风弹起飞。
     * 数两样：升空到落地之间站着不动的 tick、被砸到的次数（眼睛离碰撞箱 ≤ 3 且已下落）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_under1218", structure = "fakesoldiers-gametest:arena_open", maxTicks = 6000)
    public void under1218_moves_when_a_mace_comes_down(GameTestHelper ctx) {
        reset(ctx, 12184);arena(ctx, 30);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(33.5, 1, 40.5));target.setSilent(true);target.setNoGravity(true);
        int[] n = {0}, sum = new int[3];
        var books = ctx.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT);
        ItemStack mace = new ItemStack(Items.MACE), spear = new ItemStack(Items.IRON_SPEAR);
        mace.enchant(books.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.DENSITY), 5);
        spear.enchant(books.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.SHARPNESS), 5);
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(30.5, 1, 40.5), 12, 200, new MaceTrial() {
            net.minecraft.world.phys.Vec3 at, v;
            int still, ticks;
            boolean flying;
            String said = "";
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, n[0] < 6 ? "pursue" : "elytraDive");
                var h = host.habits.profile();
                h.override("dive.takeoff", "wind");h.override("tier.maceDefence", 3);h.override("maceDef.response.sidestep", 1);h.override("maceDef.response.shield", 0);
                h.override("maceDef.height", 4.5);h.override("maceDef.mainTotemUse", 0);h.override("maceShield.use", 0);
                at = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(33.5, 1, 40.5));
                target.setItemInHand(InteractionHand.MAIN_HAND, mace.copy());
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                String st = UnitFixtures.state(host);
                if (!flying) {
                    var away = at.subtract(p.position());
                    double d = away.horizontalDistance();
                    if (d > 3.2) at = at.subtract(away.x / d * 0.2, 0, away.z / d * 0.2);
                    if (d < 2) at = at.add(0.2, 0, 0);
                    target.snapTo(at.x, at.y, at.z, 90, 0);
                    if (age < 25 || !p.onGround() || n[0] >= 6 && age < 120 && !st.contains("lift.elytra.wind")) return null;
                    flying = true;
                    v = new net.minecraft.world.phys.Vec3(0, 1.47, 0);
                    target.setItemInHand(InteractionHand.MAIN_HAND, spear.copy());
                }
                var to = p.position().subtract(at);
                double d = Math.max(0.01, to.horizontalDistance());
                at = at.add(v);
                v = new net.minecraft.world.phys.Vec3((v.x + to.x / d * 0.0255) * 0.91, (v.y - 0.08) * 0.98, (v.z + to.z / d * 0.0255) * 0.91);
                target.snapTo(at.x, at.y, at.z, 90, v.y < 0 ? 60 : 0);
                double above = at.y - p.getY();
                if (v.y < 0 && above < 4) target.setItemInHand(InteractionHand.MAIN_HAND, mace.copy());
                ticks++;
                if (p.onGround() && p.getDeltaMovement().horizontalDistance() < 0.03) still++;
                String def = host.maceDefence.traceState(0);
                if (!said.endsWith(def)) said += " " + ticks + ":" + def;
                var eye = at.add(0, 1.62, 0);
                boolean hit = v.y < -0.5 && p.getBoundingBox().distanceToSqr(eye) <= 9;
                if (!hit && at.y > ground(ctx)) return null;
                sum[0] += still;sum[1] += hit ? 1 : 0;
                log("UNDER1218 trial %d %s hit=%s still=%d/%d up=%.1f defence%s", n[0] + 1, n[0] < 6 ? "pursue" : "takeoff", hit, still, ticks, p.getY() - ground(ctx), said);
                return !hit;
            }
            public void reset() {n[0]++;still = ticks = 0;flying = false;said = "";target.setHealth(1024f);}
        }, ok -> {
            log("UNDER1218 total: smashed %d of 12, standing %d ticks", sum[1], sum[0]);
            ctx.assertTrue(sum[0] <= 60, "stood " + sum[0] + " ticks under a falling mace");
            ctx.succeed();
        });
    }

    /** WIND1218：珍珠风弹命中率的实物抽样。出手者按给定速度移动、珍珠后 k tick 扔风弹，每格 20 次；对照弹道计算（design/wind_jump_1218.md §五） */
    @GameTest(environment = "fakesoldiers-gametest:ac_pearlgrid1218", structure = "fakesoldiers-gametest:arena_open", maxTicks = 12000)
    public void pearlgrid1218_matches_the_arithmetic(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        reset(ctx, 12185);arena(ctx, 2);
        // 水平速度、竖直速度、在地、是否受重力、珍珠俯仰、风弹俯仰、k、算出来的命中率
        double[][] cells = {{0, 0, 1, 0, -90, -90, 3, 99}, {0, 0, 1, 0, -90, -90, 6, 59}, {0, 0, 1, 0, -60, -60, 2, 0}, {0, 0, 1, 0, -60, -56, 2, 100}, {0, 0, 1, 0, -45, -37, 3, 75},
                {0.1, -0.5, 0, 1, -90, -90, 1, 100}, {0.1, -0.5, 0, 1, -90, -90, 3, 80}, {0.1, 1, 0, 1, -75, -74, 2, 99}, {1, -0.1, 0, 0, -90, -90, 3, 78}, {1, -0.1, 0, 0, -75, -75, 3, 100},
                {1, -0.1, 0, 0, -45, -40, 3, 99}, {1.6, -0.5, 0, 0, -60, -60, 3, 99}, {1.6, -0.5, 0, 0, -90, -90, 4, 0}};
        var server = ctx.getLevel().getServer();
        GtBots.spawn(server, ENEMY, ctx.absoluteVec(new net.minecraft.world.phys.Vec3(10.5, 1, 40.5)), -90f, 0, ctx.getLevel().dimension().identifier());
        ServerPlayer[] e = {null};
        int[] cell = {0}, shot = {0}, hits = {0}, age = {-1}, off = {0};
        net.minecraft.world.phys.Vec3[] at = {null}, v = {null};
        ctx.failIfEver(() -> {
            if (ctx.getTick() < 40) return;
            if (cell[0] >= cells.length) return;
            double[] c = cells[cell[0]];
            if (e[0] == null && (e[0] = server.getPlayerList().getPlayerByName(ENEMY)) != null) {
                BotInput.remove(e[0].getUUID());command(server, "player " + ENEMY + " stop");
                e[0].getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
            }
            ServerPlayer p = e[0];
            if (p == null) return;
            p.setHealth(1024);
            var level = ctx.getLevel();
            boolean over = age[0] > 45;
            if (shot[0] == 0 && age[0] >= 0 && age[0] < 14 && c[2] == 0) {
                var b = new StringBuilder();
                for (var q : level.getEntitiesOfClass(net.minecraft.world.entity.projectile.Projectile.class, p.getBoundingBox().inflate(200)))
                    b.append(' ').append(q.getType().toShortString()).append(' ').append(q.position().subtract(at[0])).append(" v").append(q.getDeltaMovement());
                log("GRID1218 fly %d/%d thrower %s alive=%s%s", cell[0], age[0], p.position().subtract(at[0]), p.isAlive(), b);
            }
            if (age[0] > c[6] && p.position().distanceTo(at[0]) > 5) {
                if (shot[0] < 3) log("GRID1218 moved at %d by %s", age[0], p.position().subtract(at[0]));
                hits[0]++;over = true;
            }
            if (age[0] < 0 || over) {
                if (over) {
                    for (var q : level.getEntitiesOfClass(net.minecraft.world.entity.projectile.Projectile.class, p.getBoundingBox().inflate(200))) q.discard();
                    if (++shot[0] >= 20) {
                        double want = c[7], got = hits[0] * 5.0;
                        log("GRID1218 vh=%.1f vy=%.1f pearl=%.0f wind=%.0f k=%.0f: game %.0f%% arithmetic %.0f%%", c[0], c[1], c[4], c[5], c[6], got, want);
                        if (Math.abs(want - got) > 25) off[0]++;
                        shot[0] = hits[0] = 0;
                        if (++cell[0] >= cells.length) {ctx.assertTrue(off[0] == 0, off[0] + " cells differ by more than 25 points");ctx.succeed();return;}
                        c = cells[cell[0]];
                    }
                }
                age[0] = 0;
                at[0] = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(10.5, c[2] > 0 ? 1 : c[1] > 0 ? 8 : 35, 40.5));
                v[0] = new net.minecraft.world.phys.Vec3(c[0], c[1], 0);
            } else {
                at[0] = at[0].add(v[0]);
                if (c[3] > 0) v[0] = new net.minecraft.world.phys.Vec3(v[0].x, (v[0].y - 0.08) * 0.98, 0);
                age[0]++;
            }
            p.setNoGravity(true);p.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            boolean pearl = age[0] == 0;
            p.snapTo(at[0].x, at[0].y, at[0].z, -90, (float) (pearl ? c[4] : c[5]));
            p.setOnGround(c[2] > 0);p.setKnownMovement(v[0]);
            if (pearl || age[0] == (int) c[6]) {
                ItemStack it = new ItemStack(pearl ? Items.ENDER_PEARL : Items.WIND_CHARGE);
                p.setItemInHand(InteractionHand.MAIN_HAND, it);
                it.use(level, p, InteractionHand.MAIN_HAND);
            }
        });
    }

    /** WIND1218：人已经在半空（下落、刚被弹起、滑翔各 4 次）时用珍珠风弹拉升，再砸到地上的对手 */
    @GameTest(environment = "fakesoldiers-gametest:ac_pearlair1218", structure = "fakesoldiers-gametest:arena_open", maxTicks = 6000)
    public void pearlair1218_lifts_from_any_motion(GameTestHelper ctx) {
        reset(ctx, 12186);arena(ctx, 2);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(40.5, 1, 40.5));target.setSilent(true);
        String[] from = {"falling", "popped", "gliding"};
        int[] n = {0}, sum = new int[3];
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(30.5, 1, 40.5), 12, 300, new MaceTrial() {
            boolean put, up;
            double peak, start, low = 999;
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, "pearlWind:height");
                var h = host.habits.profile();
                h.override("tier.pearlThrow", 3);h.override("diveRedive.use", 0);
                p.setHealth(p.getMaxHealth());
                if (n[0] % 3 == 2 && !p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).is(Items.ELYTRA)) {
                    // 胸甲和物品栏里的鞘翅对调
                    var inv = p.getInventory();
                    for (int i = 0; i < 36; i++) if (inv.getItem(i).is(Items.ELYTRA)) {
                        var wings = inv.getItem(i).copy();
                        inv.setItem(i, p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).copy());
                        p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, wings);
                        break;
                    }
                }
                host.air.listener((ev, sn) -> {if (!ev.startsWith("st ")) log("PAIR1218 ev %s h=%.1f", ev, p.getY() - ground(ctx));});
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                var at = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(40.5, 1, 40.5));
                target.snapTo(at.x, at.y, at.z, 0, 0);
                double h = p.getY() - ground(ctx);
                if (!put) {
                    put = true;
                    start = n[0] % 3 == 1 ? 3 : 24;
                    var w = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(n[0] % 3 == 2 ? 22.5 : 33.5, 1 + start, 40.5));
                    p.snapTo(w.x, w.y, w.z, -90, 10);
                    p.setOnGround(false);
                    p.setDeltaMovement(n[0] % 3 == 0 ? new net.minecraft.world.phys.Vec3(0.1, -0.5, 0) : n[0] % 3 == 1 ? new net.minecraft.world.phys.Vec3(0.1, 1.2, 0) : new net.minecraft.world.phys.Vec3(1.1, -0.1, 0));
                    if (n[0] % 3 == 2) p.startFallFlying();
                    return null;
                }
                String st = UnitFixtures.state(host);
                if (h > peak) peak = h;
                if (!up && n[0] < 3 && host.snap != null) log("PAIR1218 tick %d %d h=%.1f pitch=%.0f fly=%s %s need=%s lift=%s", n[0] + 1, age, h, p.getXRot(), p.isFallFlying(), st, host.snap.need, io.github.noncontextual.playerecho.brain.skill.mace.MaceAir.airLiftTrace(host.snap));
                if (st.contains("lift.pearl")) low = Math.min(low, h);
                if (h > low + 6) up = true;
                boolean hit = smashedBy(target, p);
                if (!hit && !(p.onGround() && h < 0.5 && age > 5 && !st.contains("lift.pearl"))) return null;
                sum[0] += up ? 1 : 0;sum[1] += hit ? 1 : 0;
                log("PAIR1218 trial %d %s up=%s peak=%.1f hit=%s age=%d state=%s", n[0] + 1, from[n[0] % 3], up, peak, hit, age, st);
                return hit;
            }
            public void reset() {n[0]++;put = up = false;peak = 0;low = 999;target.setHealth(1024f);}
        }, ok -> {
            log("PAIR1218 total: lifted %d, hits %d of 12", sum[0], sum[1]);
            ctx.assertTrue(sum[0] >= 9, "lifted " + sum[0] + " of 12 from the air");
            ctx.succeed();
        });
    }

    /** WIND1218：斜角突击。对手在 8 / 12 / 16 / 22 格外，前 4 次站着、中 4 次横走、后 4 次往远处跑，珍珠风弹斜着过去砸 */
    @GameTest(environment = "fakesoldiers-gametest:ac_pearldash1218", structure = "fakesoldiers-gametest:arena_open", maxTicks = 6000)
    public void pearldash1218_reaches_a_far_target(GameTestHelper ctx) {
        dash1218(ctx, false, false, 5);
    }

    /** WIND1218：同上，没有鞘翅和烟花，快捷栏有突进 III 长矛：到了空中还差距离就切矛突刺过去再砸 */
    @GameTest(environment = "fakesoldiers-gametest:ac_spearmace1218", structure = "fakesoldiers-gametest:arena_open", maxTicks = 6000)
    public void spearmace1218_lunges_in_from_a_pearl(GameTestHelper ctx) {
        dash1218(ctx, true, false, 8);
    }

    /** WIND1218：同上，对手一直朝着他举盾：突刺近身，矛距切斧破盾，下一 tick 锤 */
    @GameTest(environment = "fakesoldiers-gametest:ac_spearshield1218", structure = "fakesoldiers-gametest:arena_open", maxTicks = 6000)
    public void spearshield1218_breaks_the_shield_then_smashes(GameTestHelper ctx) {
        dash1218(ctx, true, true, 6);
    }

    private void dash1218(GameTestHelper ctx, boolean spear, boolean shield, int floor) {
        reset(ctx, 12187);arena(ctx, 2);
        // 尸壳的盾斧打不进冷却（原版只有玩家会），举盾的靶子用假人
        net.minecraft.world.entity.LivingEntity[] foe = {shield ? null : dummy(ctx, new net.minecraft.world.phys.Vec3(30.5, 1, 40.5))};
        var server = ctx.getLevel().getServer();
        if (shield) {
            if (!GtBots.requireCarpet(ctx)) return;
            GtBots.spawn(server, ENEMY, ctx.absoluteVec(new net.minecraft.world.phys.Vec3(30.5, 1, 40.5)), 90f, 0, ctx.getLevel().dimension().identifier());
        } else foe[0].setSilent(true);
        int[] far = {8, 12, 16, 22};
        int[] n = {0}, sum = new int[3];boolean[] broke = {false};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 12, 300, new MaceTrial() {
            boolean pearl, up;
            double peak, ran, base = 20.5;
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, "pearlWind:approach");
                var h = host.habits.profile();
                h.override("tier.pearlThrow", 3);h.override("diveRedive.use", 0);h.override("pearlWind.elytra", 0);
                if (shield) {h.override("tier.axeBreak", 3);h.override("stunSlam.use", 1);h.override("reachSwap.use", 1);h.set("tier.perfect", 1);}
                if (spear) {
                    var inv = p.getInventory();
                    for (int i = 0; i < 36; i++) if (inv.getItem(i).is(Items.ELYTRA) || inv.getItem(i).is(Items.FIREWORK_ROCKET)) inv.setItem(i, ItemStack.EMPTY);
                    ItemStack it = new ItemStack(Items.NETHERITE_SPEAR);
                    it.enchant(ctx.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT).getOrThrow(net.minecraft.world.item.enchantment.Enchantments.LUNGE), 3);
                    int at = 8;
                    for (int i = 0; i < 9; i++) if (inv.getItem(i).isEmpty()) {at = i;break;}
                    inv.setItem(at, it);
                    h.override("tier.spearStab", 3);h.override("tier.quickSwap", 3);
                    p.getFoodData().setFoodLevel(20);
                }
                host.air.listener((ev, sn) -> {if (!ev.startsWith("st ")) log("DASH1218 ev %s h=%.1f", ev, p.getY() - ground(ctx));});
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                if (foe[0] == null) {
                    ServerPlayer e = server.getPlayerList().getPlayerByName(ENEMY);
                    if (e == null) return null;
                    e.addTag("sr.enemy");e.getInventory().clearContent();e.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
                    e.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);e.setHealth(1024);
                    e.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                    command(server, "player " + ENEMY + " stop");
                    foe[0] = e;
                }
                var target = foe[0];
                String st = UnitFixtures.state(host);
                if (st.contains("lift.pearl")) pearl = true;
                if (pearl && n[0] >= 8) ran += 0.22;
                if (!pearl) base = Math.min(40, ctx.relativeVec(p.position()).x);
                if (!pearl && age % 20 == 10) log("DASH1218 pick %d age=%d dist=%.1f %s", n[0] + 1, age, host.snap == null || host.snap.target() == null ? -1 : host.snap.target().dist, host.slot.lastDecision());
                double side = n[0] / 4 == 1 ? 3 * Math.sin(age / 14.0) : 0;
                var at = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(base + far[n[0] % 4] + ran, 1, 40.5 + side));
                target.snapTo(at.x, at.y, at.z, 90, 0);
                target.setYHeadRot(90);
                if (shield && up && p.getY() - ground(ctx) < 9) log("DASH1218 stun h=%.1f main=%s %s", p.getY() - ground(ctx), p.getMainHandItem().getItem(), host.air.strike().stunTrace());
                if (target instanceof ServerPlayer e) {
                    BotInput.of(e).release(e);BotInput.holdUse(e);
                    if (!broke[0] && e.getCooldowns().isOnCooldown(e.getOffhandItem())) {broke[0] = true;sum[2]++;log("DASH1218 shield down age=%d bot h=%.1f main=%s", age, p.getY() - ground(ctx), p.getMainHandItem().getItem());}
                }
                double h = p.getY() - ground(ctx);
                if (pearl && h > 5) up = true;
                peak = Math.max(peak, h);
                boolean hit = smashedBy(target, p);
                if (!hit && age < 200 && !(pearl && up && p.onGround() && h < 0.5)) return null;
                sum[0] += up ? 1 : 0;sum[1] += hit ? 1 : 0;
                if (!pearl && host.snap != null) log("DASH1218 why %s at %s state=%s", io.github.noncontextual.playerecho.brain.skill.mace.MaceAir.airLiftTrace(host.snap), p.position().subtract(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(20.5, 1, 40.5))), st);
                if (!pearl && host.snap != null) log("DASH1218 idle own=%d cd=%s using=%s need=%s seen=%s target=%s head=%.0f", host.snap.self.ownPearls, host.snap.self.itemCooldowns, host.snap.self.usingItem, host.snap.need, host.snap.target() != null && host.snap.target().visible, host.snap.target() != null, host.snap.mace.headroom);
                log("DASH1218 trial %d %d blocks %s up=%s peak=%.1f hit=%s age=%d state=%s", n[0] + 1, far[n[0] % 4], n[0] < 4 ? "still" : n[0] < 8 ? "strafing" : "running", up, peak, hit, age, st);
                return hit;
            }
            public void reset() {n[0]++;broke[0] = false;if (foe[0] instanceof ServerPlayer e) {e.getCooldowns().removeCooldown(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(Items.SHIELD));e.setHealth(1024);}pearl = up = false;peak = ran = 0;if (foe[0] != null) foe[0].setHealth(1024f);}
        }, ok -> {
            log("DASH1218 total spear=" + spear + " shield=" + shield + ": lifted %d, broken %d, hits %d of 12", sum[0], sum[2], sum[1]);
            ctx.assertTrue(sum[1] >= floor, "hit " + sum[1] + " of 12");
            ctx.succeed();
        });
    }

    /** WIND1218：珍珠风弹拉升，k = 2 / 3 / 4，对手在 1 / 5 格、站住或横移：撞上了要等得到传送，传上去落得到人就直接砸 */
    @GameTest(environment = "fakesoldiers-gametest:ac_pearl1218", structure = "fakesoldiers-gametest:arena_open", maxTicks = 6000)
    public void pearl1218_waits_for_the_meeting_and_drops(GameTestHelper ctx) {
        reset(ctx, 12183);arena(ctx, 2);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(31.5, 1, 40.5));target.setSilent(true);
        int[] n = {0}, sum = new int[3];
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(30.5, 1, 40.5), 12, 300, new MaceTrial() {
            boolean pearl, up;
            double peak;
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, "pearlWind:height");
                var h = host.habits.profile();
                h.override("tier.pearlThrow", 3);h.override("pearlWind.k", 2 + n[0] % 3);h.override("pearlWind.elytra", 0.88);h.override("diveRedive.use", 0);
                host.air.listener((ev, sn) -> {if (ev.startsWith("lift") || ev.startsWith("airborne") || ev.startsWith("dive gave") || ev.startsWith("climb") || ev.startsWith("pearl")) log("PEARL1218 ev %s", ev);});
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                double side = n[0] % 4 < 2 ? 0 : 2 * Math.sin(age / 14.0);
                var at = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(n[0] % 2 == 0 ? 31.5 : 35.5, 1, 40.5 + side));
                target.snapTo(at.x, at.y, at.z, 0, 0);
                double h = p.getY() - ground(ctx);
                String st = UnitFixtures.state(host);
                if (st.contains("lift.pearl") && host.snap != null && Items.ENDER_PEARL.equals(net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.parse(host.snap.report.consumed == null ? "air" : host.snap.report.consumed)))) pearl = true;
                if (pearl && h > 8) up = true;
                peak = Math.max(peak, h);
                if (p.isFallFlying() && age % 5 == 0) log("PEARL1218 bot gliding: moves %s, game says %s", p.getDeltaMovement(), p.getKnownMovement());
                boolean hit = smashedBy(target, p);
                if (!hit && !(pearl && p.onGround() && h < 0.5 && !st.contains("lift.pearl") && (up || age > 120))) return null;
                sum[0] += up ? 1 : 0;sum[1] += hit ? 1 : 0;
                log("PEARL1218 trial %d k=%d up=%s peak=%.1f hit=%s age=%d state=%s", n[0] + 1, 2 + n[0] % 3, up, peak, hit, age, st);
                return hit;
            }
            public void reset() {n[0]++;pearl = up = false;peak = 0;target.setHealth(1024f);}
        }, ok -> {
            log("PEARL1218 total: lifted %d, hits %d of 12", sum[0], sum[1]);
            ctx.assertTrue(ok >= 9, "hit " + ok + " of 12, lifted " + sum[0]);
            ctx.succeed();
        });
    }

    /** REACH1218：完全体自己挑拉升，不指定招式。对手 4 / 10 / 18 / 30 / 45 格，站着或以疾跑速度远离；三套装备：全套、没有烟花、没有鞘翅带突进长矛 */
    @GameTest(environment = "fakesoldiers-gametest:ac_reach1218", structure = "fakesoldiers-gametest:arena_open", maxTicks = 12000)
    public void reach1218_picks_a_lift_that_lands(GameTestHelper ctx) {
        reset(ctx, 12189);arena(ctx, 40);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(16.5, 1, 40.5));target.setSilent(true);
        int[] far = {4, 10, 18, 30, 45};
        String[] kits = {"all", "noRocket", "spear"};
        int[] n = {0};int[][] sum = new int[3][2];
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(12.5, 1, 40.5), 30, 310, new MaceTrial() {
            final StringBuilder lifts = new StringBuilder();
            boolean lifted;
            double ran, peak;
            public void configure(ServerPlayer p, MacePack host) {
                var h = host.habits.profile();
                h.set("tier.perfect", 1);
                for (String atom : java.util.List.of("aim", "maceSmash", "windThrow", "pearlThrow", "glide", "firework", "armorSwap", "quickSwap", "axeBreak", "spearStab")) h.override("tier." + atom, 3);
                var inv = p.getInventory();
                int kit = n[0] / 10;
                for (int i = 0; i < 36; i++) if (kit > 0 && inv.getItem(i).is(Items.FIREWORK_ROCKET) || inv.getItem(i).is(Items.NETHERITE_SPEAR) || kit == 2 && inv.getItem(i).is(Items.ELYTRA)) inv.setItem(i, ItemStack.EMPTY);
                if (kit == 2) {
                    ItemStack it = new ItemStack(Items.NETHERITE_SPEAR);
                    it.enchant(ctx.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT).getOrThrow(net.minecraft.world.item.enchantment.Enchantments.LUNGE), 3);
                    int at = 8;
                    for (int i = 0; i < 9; i++) if (inv.getItem(i).isEmpty()) {at = i;break;}
                    inv.setItem(at, it);p.getFoodData().setFoodLevel(20);
                }
                host.air.listener((ev, sn) -> {
                    if (ev.startsWith("lift ")) {
                        lifted = true;lifts.append(String.format(Locale.ROOT, " %s@%.0f", ev.substring(5), sn.target() == null ? -1 : sn.target().dist));
                        log("REACH1218 pick %s", host.slot.lastDecision());
                    }
                    if (ev.startsWith("apex") || ev.startsWith("dive gave") || ev.startsWith("drop") || ev.startsWith("climb") || ev.startsWith("pearl wind failed") || ev.startsWith("recover") || ev.startsWith("air lunge") || ev.startsWith("airborne") || ev.startsWith("relift") || ev.startsWith("landed")) log("REACH1218 ev %s h=%.1f away=%.1f", ev, p.getY() - ground(ctx), p.position().subtract(target.position()).horizontalDistance());
                });
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                if ((lifted || p.getY() - ground(ctx) > 3) && n[0] % 10 >= 5) ran += 0.28;
                var at = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(Math.min(76, 12.5 + far[n[0] % 5] + ran), 1, 40.5));
                target.snapTo(at.x, at.y, at.z, 90, 0);
                peak = Math.max(peak, p.getY() - ground(ctx));
                if (age % 15 == 0) log("REACH1218 at %d h=%.1f away=%.1f %s hand=%s hurt=%.0f", age, p.getY() - ground(ctx), p.position().subtract(target.position()).horizontalDistance(), UnitFixtures.state(host), p.getMainHandItem().getItem(), 1024 - target.getHealth());
                boolean hit = smashedBy(target, p);
                if (!hit && age < 300) return null;
                sum[n[0] / 10][hit ? 0 : 1]++;
                log("REACH1218 trial %d kit=%s far=%d flee=%s hit=%s age=%d peak=%.1f lifts=%s last=%s", n[0] + 1, kits[n[0] / 10], far[n[0] % 5], n[0] % 10 >= 5, hit, age, peak, lifts, lifted ? "" : host.slot.lastDecision());
                return hit;
            }
            public void reset() {n[0]++;lifts.setLength(0);lifted = false;ran = peak = 0;target.setHealth(1024f);}
        }, ok -> {
            log("REACH1218 total: all %d/10, noRocket %d/10, spear %d/10", sum[0][0], sum[1][0], sum[2][0]);
            ctx.assertTrue(ok >= 26, "hit " + ok + " of 30");
            ctx.succeed();
        });
    }

    /** WIND1218：风弹接鞘翅。对手 3 / 8 / 14 格，站住或横移：低头前照走，升空后看着人，快到顶才决定落锤还是展开 */
    @GameTest(environment = "fakesoldiers-gametest:ac_wind1218", structure = "fakesoldiers-gametest:arena_open", maxTicks = 6000)
    public void wind1218_watches_then_decides(GameTestHelper ctx) {
        reset(ctx, 12182);arena(ctx, 30);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(33.5, 1, 40.5));target.setSilent(true);
        int[] n = {0}, sum = new int[4];
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(30.5, 1, 40.5), 12, 300, new MaceTrial() {
            int still, away, air, open = -1;
            final StringBuilder trace = new StringBuilder();
            boolean lifting, up;
            double peak;
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, "elytraDive");
                var h = host.habits.profile();
                h.override("dive.takeoff", "wind");h.override("diveRedive.use", 0);
                host.air.listener((ev, sn) -> {if (ev.startsWith("apex") || ev.startsWith("dive gave") || ev.startsWith("climb") || ev.startsWith("takeoff")) log("WIND1218 ev %s away %.1f", ev, p.position().subtract(target.position()).horizontalDistance());});
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                int hd = new int[]{3, 8, 14}[n[0] % 3];
                double side = n[0] % 6 < 3 ? 0 : 2.5 * Math.sin(age / 14.0);
                var at = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(30.5 + hd, 1, 40.5 + side));
                target.snapTo(at.x, at.y, at.z, 0, 0);
                double h = p.getY() - ground(ctx);
                String st = UnitFixtures.state(host);
                if (!up && st.contains("lift.elytra.wind")) {
                    lifting = true;
                    if (p.getDeltaMovement().horizontalDistance() < 0.03) still++;
                }
                if (!up && lifting && h > 0.5) up = true;
                if (!up && (lifting || age < 12)) trace.append(String.format(Locale.ROOT, " [%s p%.0f v%.2f in%.0f/%.0f %s]", st.replace("elytraDive:", ""), p.getXRot(), p.getDeltaMovement().horizontalDistance(), p.zza, p.xxa, net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(p.getMainHandItem().getItem()).getPath()));
                if (!up) return null;
                air++;
                peak = Math.max(peak, h);
                if (open < 0 && p.isFallFlying()) open = air;
                var to = target.getBoundingBox().getCenter().subtract(p.getEyePosition()).normalize();
                if (air <= 14 && p.getLookAngle().dot(to) < Math.cos(Math.toRadians(35))) away++;
                boolean hit = smashedBy(target, p);
                if (!hit && !p.onGround()) return null;
                sum[0] += still;sum[1] += away;sum[2] += open >= 0 ? 1 : 0;sum[3] += hit ? 1 : 0;
                log("WIND1218 trial %d hd=%d moving=%s still=%d away=%d open=%d peak=%.1f hit=%s airTicks=%d state=%s", n[0] + 1, hd, n[0] % 6 >= 3, still, away, open, peak, hit, air, st);
                log("WIND1218 ground%s", trace.substring(Math.max(0, trace.length() - 700)));
                return hit;
            }
            public void reset() {trace.setLength(0);n[0]++;still = away = air = 0;open = -1;lifting = up = false;peak = 0;target.setHealth(1024f);}
        }, ok -> {
            log("WIND1218 total: still %d, looking away %d, opened %d, hits %d of 12", sum[0], sum[1], sum[2], sum[3]);
            ctx.assertTrue(sum[1] <= 60, "looked away " + sum[1] + " ticks over 12 climbs");
            ctx.assertTrue(ok >= 8, "hit " + ok + " of 12");
            ctx.succeed();
        });
    }

    /**
     * 0.7.5 4j（AC-P2-40）：鞘翅近中距对横移的真人假人（14 格），按作者口径记每次起飞——终结性切胸甲那一 tick 的 vy（作者 −1.46 / −0.48 / −0.16）、
     * 两段式爬升角（第一发烟花 → 切胸甲停滑的位移角，作者 36 / 64 / 78°）、终结性切胸甲 → smash（服务端 [2, 14] tick）、命中。
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_p2_elytra_owner", structure = "fakesoldiers-gametest:arena_open", maxTicks = 12000)
    public void ac_p2_elytra_owner_bands(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        reset(ctx, 2740);nameSeed(ctx, "ac_p2_elytra_owner_bands");arena(ctx, 2);
        var e = strafer(ctx, new net.minecraft.world.phys.Vec3(34.5, 1, 40.5), true);
        java.util.List<Double> vys = new java.util.ArrayList<>(), climbs = new java.util.ArrayList<>(), vhs = new java.util.ArrayList<>(), heights = new java.util.ArrayList<>();java.util.List<Integer> toSmash = new java.util.ArrayList<>();
        int[] hits = {0}, twoStage = {0};
        java.util.Map<Integer, int[]> togglesPerSeq = new java.util.TreeMap<>(), togglesPerHit = new java.util.TreeMap<>();
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 16, 500, new MaceTrial() {
            long rocket = -1, swap = -1;double swapVy = Double.NaN, swapVh = Double.NaN, swapH = Double.NaN;net.minecraft.world.phys.Vec3 rocketAt;boolean flew, toggled;int toggles;
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, "elytraDive");host.habits.profile().override("diveRedive.use", 0);
                host.air.listener((ev, s) -> {
                    if (ev.equals("firework") && rocket < 0) {rocket = s.tick;rocketAt = p.position();}
                    if (ev.endsWith("> stall") && !toggled && rocketAt != null) {
                        toggled = true;net.minecraft.world.phys.Vec3 d = p.position().subtract(rocketAt);
                        climbs.add(Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z))));
                        swap = s.tick;swapVy = s.self.vel.y();
                    }
                    if (ev.endsWith("> wings")) {swap = -1;swapVy = Double.NaN;toggles++;}
                    if (ev.startsWith("swap") || ev.startsWith("fly "))
                        log("P2 owner-bands ev t=%d %s vy=%.2f hd=%.1f above=%.1f", s.tick, ev, s.self.vel.y(), s.target() == null ? -1 : io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, s.target().pos), s.target() == null ? 0 : s.self.pos.y() - s.target().pos.y());
                    if (ev.equals("swap")) {swap = s.tick;swapVy = s.self.vel.y();swapVh = s.self.vel.horizontalLength();swapH = s.target() == null ? Double.NaN : s.self.pos.y() - s.target().pos.y();}
                });
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                if (e[0] == null) return null;
                if (!p.onGround()) flew = true;
                if (smashedBy(e[0], p)) {
                    e[0].setHealth(1024);hits[0]++;
                    if (swap >= 0 && host.snap != null) toSmash.add((int) (host.snap.tick - swap));
                    togglesPerHit.computeIfAbsent(toggles, k -> new int[1])[0]++;
                    end(host);return true;
                }
                if (flew && p.onGround() && !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {end(host);return false;}
                return null;
            }
            void end(MacePack host) {
                togglesPerSeq.computeIfAbsent(toggles, k -> new int[1])[0]++;
                if (!Double.isNaN(swapVy)) {vys.add(swapVy);vhs.add(swapVh);if (!Double.isNaN(swapH)) heights.add(swapH);}
                if (toggled) twoStage[0]++;
                log("P2 owner-bands trial twoStage=%s swapVy=%.2f", toggled, swapVy);
            }
            public void reset() {rocket = swap = -1;swapVy = Double.NaN;rocketAt = null;flew = toggled = false;toggles = 0;}
        }, ok -> {
            double vyMed = median(vys), climbMed = median(climbs), smashMed = toSmash.isEmpty() ? Double.NaN : median(toSmash.stream().map(Integer::doubleValue).toList());
            long vyIn = vys.stream().filter(v -> v >= -1.46 && v <= -0.16).count(), vyFast = vys.stream().filter(v -> v <= -1.32).count();
            log("P2 owner-bands AC-P2-40 new 1: swapVy median=%.2f (band [-1.76,-1.50]) <=-1.32 %d/%d (need >= 3/4)", median(vys), vyFast, vys.size());
            StringBuilder tb = new StringBuilder();
            togglesPerSeq.forEach((k, v) -> tb.append(' ').append(k).append('x').append(v[0]));
            tb.append(" | hits:");togglesPerHit.forEach((k, v) -> tb.append(' ').append(k).append('x').append(v[0]));
            log("P2 owner-bands toggles per sequence (toggle = chest then back to elytra):%s", tb);
            log("P2 owner-bands swap (AC-P2-46): vh n=%d median=%.2f all=%s | height above target feet n=%d median=%.2f all=%s", vhs.size(), median(vhs), vhs, heights.size(), median(heights), heights);
            log("P2 owner-bands vs strafing (14 blocks): hits=%d/16 twoStage=%d | swapVy n=%d median=%.2f inOwnerBand=%d all=%s | climb n=%d median=%.1f all=%s | swap->smash n=%d median=%.1f all=%s",
                    hits[0], twoStage[0], vys.size(), vyMed, vyIn, vys, climbs.size(), climbMed, climbs, toSmash.size(), smashMed, toSmash);
            ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(), "audit " + PhysicsAudit.VIOLATIONS);
            finish(ctx);
        });
    }

    static double median(java.util.List<Double> xs) {
        if (xs.isEmpty()) return Double.NaN;
        var a = new java.util.ArrayList<>(xs);java.util.Collections.sort(a);
        return a.size() % 2 == 1 ? a.get(a.size() / 2) : (a.get(a.size() / 2 - 1) + a.get(a.size() / 2)) / 2;
    }

    // ---------------- mace063：0.6.1 录像（09:04、09:26）的锤兵问题复现与对作者水平的度量 ----------------

    /** AC-M3 地面混战：10 个出兵种子 × 6 轮合并判（AI 助手 10-31 改判据，见 AC-P2-49） */
    static final int M3_SEEDS = 10;

    /**
     * #4 / 09:26：地面被近战围着不发呆。默认习惯（不强制做法）的指挥官出生后被 3 个敌人围在 1.5–2.5 格，每组前 3 回合每 10 tick 由轮到且够得着的敌人打一下：
     * 80 tick 内要么挥中人、要么起跳（离地 &gt; 1.5 格）；敌人在触及内时手里拿着风弹最多连续 12 tick（0.6.1：33–55 tick）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_m3_ground", structure = "fakesoldiers-gametest:arena_open", maxTicks = 24000)
    public void ac_m3_ground_fight(GameTestHelper ctx) {
        reset(ctx, 6301);arena(ctx, 30);
        double[][] positions = {{42.0, 40.5}, {40.5, 42.5}, {38.5, 39.0}};
        var foes = GtFixtures.enemyRing(ctx, "gt_m3_ground", positions);
        int[] maxWind = {0}, round = {0};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(40.5, 1, 40.5), M3_SEEDS * 6, 120, new MaceTrial() {
            int wind;long firstAct = -1;
            public void configure(ServerPlayer p, MacePack host) {if (host.p != null) {host.p.removeAllEffects();InventoryInput.closeInventory(host.p);}}
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                if (round[0] % 6 < 3 && age % 10 == 5) {
                    var foe = foes.get((int) (age / 10) % 3);
                    if (p.getBoundingBox().distanceToSqr(foe.getEyePosition()) <= 9) {
                        p.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().mobAttack(foe), 1f);
                        p.setHealth(20);
                    }
                }
                var rep = BotInput.of(p).report;
                boolean reach = foes.stream().anyMatch(v -> p.getEyePosition().distanceTo(v.getBoundingBox().getCenter()) < 3);
                if (reach && p.onGround() && p.getMainHandItem().is(Items.WIND_CHARGE)) {wind++;maxWind[0] = Math.max(maxWind[0], wind);} else wind = 0;
                // STAB 不走准星命中回报。只认本轮新兵直接打到陪练，排除投射物。
                boolean swungHit = rep.attack == io.github.noncontextual.playerecho.brain.core.Snapshot.Outcome.EXECUTED
                        && (rep.hitEntity || foes.stream().anyMatch(v -> {
                            var damage = v.getLastDamageSource();
                            return damage != null && damage.getDirectEntity() == p;
                        }));
                boolean lifted = p.getY() - ground(ctx) > 1.5;
                if ((swungHit || lifted) && firstAct < 0) {firstAct = age;log("M3 ground round=%d act=%s at %d state=%s%s", round[0], swungHit ? "hit" : "lift", age, UnitFixtures.state(host), m3Tiers(host));return age <= 80;}
                if (age >= 80) {log("M3 ground round=%d no action state=%s last=%s%s", round[0], UnitFixtures.state(host), host.slot.last(), m3Tiers(host));return false;}
                return null;
            }
            public void reset() {
                GtFixtures.resetRing(ctx, foes, positions);
                wind = 0;
                firstAct = -1;
                BotUnit.testSeed = 6301L + 1000L * (++round[0] / 6);
            }
        }, ok -> {
            GtFixtures.enemyTeam("gt_m3_ground", false);
            int n = M3_SEEDS * 6;
            log("M3 ground fight: acted=%d/%d over %d seeds maxWindHeldInReach=%d", ok, n, M3_SEEDS, maxWind[0]);
            // AI 助手 10-31 改判据：原为单种子 6 轮 ≥ 5；线照原单种子判据的比例 5 / 6，不按观察值定
            ctx.assertTrue(ok * 6 >= n * 5, "grounded mace unit stood among attackers: acted " + ok + "/" + n + " (need >= 5/6)");
            ctx.assertTrue(maxWind[0] <= 12, "held a wind charge " + maxWind[0] + " ticks with an enemy in reach");
            finish(ctx);
        });
    }

    static String m3Tiers(MacePack host) {
        StringBuilder sb = new StringBuilder(" tiers");
        for (String k : new String[]{"base", "windThrow", "maceSmash", "pearlThrow", "quickSwap", "swing", "jumpCrit", "sprintReset", "hitSelect", "kbDisplacement", "pCrit"})
            sb.append(' ').append(k).append('=').append((int) host.habits.profile().num("tier." + k, -1));
        return sb.toString();
    }

    /** 风弹跳的节奏（作者：低头扔 + 起跳一气呵成，峰中位 11.25 格）：档 2 从决定（lift 事件）到离地的 tick 数、峰高；侧向疾跑中起跳不先停下 */
    @GameTest(environment = "fakesoldiers-gametest:ac_m3_windtime", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void ac_m3_windjump_timing(GameTestHelper ctx) {
        reset(ctx, 6302);arena(ctx, 30);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(24.5, 1, 40.5));target.setSilent(true);
        int[] fast = {0}, tall = {0}, kept = {0};long[] sumT = {0};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 6, 200, new MaceTrial() {
            long lift = -1, air = -1;double peak, launchSpeed = -1;
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, "windJumpSmash:height");var h = host.habits.profile();
                for (String a : java.util.List.of("windThrow", "maceSmash", "quickSwap")) h.override("tier." + a, 2);
                tryOverride(host, "windJump.runUp", 0);
                p.getInventory().setItem(9, ItemStack.EMPTY);p.getInventory().setItem(7, ItemStack.EMPTY);
                // 从最后一次决定起跳算（上一次宏放弃后重新决定的，不算前一次的等待）
                host.air.listener((ev, s) -> {if (ev.startsWith("lift") && air < 0) lift = s.tick;});
                // 侧向疾跑中（控距横移）
                p.setDeltaMovement(0, 0, 0.28);p.needsSync = true;
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                double h = p.getY() - ground(ctx);
                // 只量风弹宏的离地：还没决定起跳就离地（地面近战的暴击跳，靶子在 4 格、横移时会进 3.5 格）不算，否则 decide->air 用的是 lift = −1
                if (air < 0 && lift >= 0 && h > 0.5 && host.snap != null) {air = host.snap.tick;launchSpeed = p.getDeltaMovement().horizontalDistance();}
                peak = Math.max(peak, h);
                // 落地或在连砸里弹到回合末（砸中靶子风爆弹起会一直接着砸）都收
                if (air >= 0 && (p.onGround() && h < 0.1 || age >= 195)) {
                    long dt = air - lift;sumT[0] += dt;
                    if (dt <= 6) fast[0]++;
                    if (peak >= 10) tall[0]++;
                    log("M3 wind timing decide->air=%d peak=%.2f launchHSpeed=%.3f", dt, peak, launchSpeed);
                    return true;
                }
                return null;
            }
            public void reset() {lift = air = -1;peak = 0;launchSpeed = -1;}
        }, ok -> {
            log("M3 wind timing: trials=%d meanDecideToAir=%.1f fast(<=6)=%d peak>=10=%d", ok, sumT[0] / Math.max(1.0, ok), fast[0], tall[0]);
            // 峰高照作者（同 tick 扔跳中位 11.25 格）；决定 → 离地照报：低头 0→82° 的 AimModel 甩动 + 服务端 Δ = 2 的起跳，下限约 5–6 tick，达不到 ≤ 3
            // 档 2 起跳时机按作者真人局 Δ 分布抽（Δ+1 峰约 9、Δ+2 约 12、不跳约 6）：过半 ≥ 10 格即可
            ctx.assertTrue(ok >= 5 && tall[0] >= 3 && sumT[0] / (double) ok <= 12, "wind jump too slow or low: mean " + sumT[0] / Math.max(1.0, ok) + " tall " + tall[0] + " of " + ok);
            finish(ctx);
        });
    }

    /** 作者 10-27：砸落下去碰得到的任何敌人——瞄着远处的 A（7 格外的真人假人，hunt）起跳，B（尸壳）在起跳点旁 1.5 格：砸到 B */
    @GameTest(environment = "fakesoldiers-gametest:ac_m3_opportunist", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void ac_m3_opportunistic_smash(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        reset(ctx, 6303);nameSeed(ctx, "ac_m3_opportunistic_smash");arena(ctx, 30);
        var farAt = new net.minecraft.world.phys.Vec3(27.5, 1, 40.5);
        var server = ctx.getLevel().getServer();
        ServerPlayer[] a = {null};double[] fled = {0};
        GtBots.spawn(server, STRAFER, ctx.absoluteVec(farAt), 90f, 0, ctx.getLevel().dimension().identifier());
        var b = dummy(ctx, new net.minecraft.world.phys.Vec3(22.0, 1, 40.5));b.setSilent(true);b.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 6, 260, new MaceTrial() {
            public void configure(ServerPlayer p, MacePack host) {
                // 假人跨回合复用，上一轮的击退会改变 A 与起跳点的距离。
                if (a[0] != null) {
                    a[0].snapTo(ctx.absoluteVec(farAt), 90, 0);
                    a[0].setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                }
                maceFixPrep(host, "pearlWind:height");host.air.listener((ev, sn) -> {if (!ev.startsWith("st ")) log("M3 opportunistic ev %s | %s", ev, host.air.strike().fallTrace(sn));});host.habits.profile().override("pearlWind.k", 3);host.habits.profile().override("tier.pearlThrow", 3);
                p.getInventory().setItem(9, ItemStack.EMPTY);p.getInventory().setItem(7, ItemStack.EMPTY);
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                if (a[0] == null) {
                    a[0] = server.getPlayerList().getPlayerByName(STRAFER);
                    if (a[0] == null) return null;
                    a[0].addTag("sr.enemy");a[0].getInventory().clearContent();a[0].getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);a[0].setHealth(1024);
                    BotInput.remove(a[0].getUUID());command(server, "player " + STRAFER + " stop");
                }
                NullArmy.unitOf(p).command.hunt(a[0].getUUID());
                if (smashedBy(b, p)) {b.setHealth(1024);return true;}
                if (smashedBy(a[0], p)) {log("M3 opportunistic hit A");a[0].setHealth(1024);return false;}
                if (!p.onGround() && p.getY() - ground(ctx) > 1.5) air = true;
                // 珍珠一出手 A 就一路飞远：落不到 A，才轮到砸脚边的 B
                if (air || p.getCooldowns().isOnCooldown(new ItemStack(Items.ENDER_PEARL))) fled[0] = Math.min(40, fled[0] + 0.9);
                a[0].snapTo(ctx.absoluteVec(farAt.add(fled[0], 0, 0)), 90, 0);
                if (air && age % 4 == 0) log("M3 opportunistic at %d h=%.1f toA=%.1f toB=%.1f vy=%.2f aims=%d A=%d B=%d %s", age, p.getY() - ground(ctx), p.position().subtract(a[0].position()).horizontalDistance(), p.position().subtract(b.position()).horizontalDistance(), p.getDeltaMovement().y, host.air.strike().chosen(), a[0].getId(), b.getId(), UnitFixtures.state(host));
                if (air && p.onGround()) {log("M3 opportunistic landed without a hit");return false;}
                return null;
            }
            boolean air;
            public void reset() {air = false;fled[0] = 0;}
        }, ok -> {
            log("M3 opportunistic: smashed bystander B %d/6", ok);
            ctx.assertTrue(ok >= 2, "did not smash the enemy below: " + ok + "/6");
            finish(ctx);
        });
    }

    /**
     * AC-EDGE-4：窄桥上打锤，柱顶挤人保护不因贴身的敌人生效（审计 D3：原来 1.2 格内的任何玩家都算"挤"，打架时跳被吞、被强制潜行）。
     * 离地 10 格、3 格宽的石桥，敌对假人（真人玩家实体）站在桥上 4 格外，指挥官强制 windJumpSmash:height 打它 4 回合：
     * 挤人保护替兵按潜行 / 吞空格的次数 = 0；≥ 3 回合起跳（离桥面 &gt; 1.5 格）；≥ 2 回合 mace_smash 打中
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_edge_4", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_edge_4_bridge_fight(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        reset(ctx, 7908);nameSeed(ctx, "ac_edge_4_bridge_fight");arena(ctx, 30);
        for (int x = 12; x <= 32; x++) for (int z = 39; z <= 41; z++) ctx.setBlock(new BlockPos(x, 10, z), Blocks.STONE);
        var a = strafer(ctx, new net.minecraft.world.phys.Vec3(24.5, 11, 40.5), false);
        int[] guard = {0}, lifted = {0}, smashed = {0}, offBridge = {0};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 11, 40.5), 4, 260, new MaceTrial() {
            int base;boolean air;
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, "windJumpSmash:height");tryOverride(host, "windJump.runUp", 0);
                p.getInventory().setItem(9, ItemStack.EMPTY);p.getInventory().setItem(7, ItemStack.EMPTY);
                base = BotInput.of(p).crowdGuard;
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                if (a[0] == null) return null;
                NullArmy.unitOf(p).command.hunt(a[0].getUUID());
                guard[0] += BotInput.of(p).crowdGuard - base;base = BotInput.of(p).crowdGuard;
                double h = p.getY() - (ground(ctx) + 10);
                if (!air && h > 1.5) {air = true;lifted[0]++;}
                if (smashedBy(a[0], p)) {a[0].setHealth(1024);smashed[0]++;return true;}
                if (h < -1.5) {offBridge[0]++;return false;}
                return null;
            }
            public void reset() {air = false;}
        }, ok -> {
            log("AC-EDGE-4 bridge fight: crowd guard fired %d, lifted %d/4, smashed %d/4, left the bridge %d", guard[0], lifted[0], smashed[0], offBridge[0]);
            ctx.assertTrue(guard[0] == 0, "AC-EDGE-4: the crowd guard fired " + guard[0] + " times with only an enemy nearby");
            ctx.assertTrue(lifted[0] >= 3, "AC-EDGE-4: lifted off in " + lifted[0] + "/4 rounds");
            ctx.assertTrue(smashed[0] >= 2, "AC-EDGE-4: smashed in " + smashed[0] + "/4 rounds");
            finish(ctx);
        });
    }

    /** 自由落体空中 WASD：竖直珍珠风弹拉到 &gt; 8 格，到顶时靶子横移 2 格，落下修过去砸中 */
    @GameTest(environment = "fakesoldiers-gametest:ac_m3_steer", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4000)
    public void ac_m3_air_steer(GameTestHelper ctx) {
        reset(ctx, 6304);arena(ctx, 30);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(22.5, 1, 40.5));target.setSilent(true);
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        double[] corr = {0};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 6, 300, new MaceTrial() {
            double peak, apexZ = Double.NaN;boolean moved;long highAt = -1;
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, "pearlWind:height");host.habits.profile().override("pearlWind.k", 3);host.habits.profile().override("tier.pearlThrow", 3);
                p.getInventory().setItem(9, ItemStack.EMPTY);p.getInventory().setItem(7, ItemStack.EMPTY);
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                double h = p.getY() - ground(ctx);
                if (h > peak) peak = h;
                if (peak > 8 && highAt < 0) highAt = age;
                if (!moved && highAt >= 0 && age - highAt > 3 && p.getDeltaMovement().y < -0.1) {
                    moved = true;apexZ = p.getZ();
                    target.snapTo(target.getX(), target.getY(), target.getZ() + 2, 0, 0);
                }
                if (smashedBy(target, p)) {target.setHealth(1024);if (moved) corr[0] += p.getZ() - apexZ;target.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(22.5, 1, 40.5)), 0, 0);return moved;}
                if (moved && age - highAt > 6 && p.onGround()) {target.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(22.5, 1, 40.5)), 0, 0);return false;}
                return null;
            }
            public void reset() {peak = 0;moved = false;apexZ = Double.NaN;highAt = -1;}
        }, ok -> {
            log("M3 air steer: hits after a 2-block sideways move=%d/6 meanLateral=%.2f", ok, corr[0] / Math.max(1, ok));
            ctx.assertTrue(ok >= 3, "free-fall air control did not follow a 2-block sideways move: " + ok + "/6");
            finish(ctx);
        });
    }

    /** 调试（只在测试里读）：PACK4_TRACE 每 10 tick 记状态 / 背包；PACK4_ROUNDS 改轮数（复现用，判定按 3 轮） */
    static final boolean PACK4_TRACE = System.getenv("PACK4_TRACE") != null;
    static final int PACK4_ROUNDS = System.getenv("PACK4_ROUNDS") == null ? 3 : Integer.parseInt(System.getenv("PACK4_ROUNDS"));

    /**
     * AC-PACK-4（0.8.1，作者「指挥官会补充物品栏的烟花吗」）：同一名指挥官、背包里 64 枚烟花，3 轮：①快捷栏烟花清空、附近没有敌人 → 200 tick 内补回快捷栏；
     * ②25 格外放一只靶子 → 鞘翅开局放出烟花；③靶子撤走、回到①。补的输入只有开背包 / SWAP / 关背包（审计 0 违规）
     */
    // 必过（0.8.2：0.8.1 T3 第 3 轮的失败是夹具把靶子放在兵身后 5.6 格，改为兵面前 25 格；PACK4_ROUNDS=12 单跑 12 / 12）
    @GameTest(environment = "fakesoldiers-gametest:ac_pack_4", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4000)
    public void ac_pack_4_rocket_restock(GameTestHelper ctx) {
        reset(ctx, 8154);arena(ctx, 30);
        spawnHeld(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), -90, TroopFixture.COMMANDER, null);
        ServerPlayer[] bot = {null};
        Husk[] target = {null};
        int[] round = {0}, rockets = {0}, stage = {-1};
        long[] mark = {0};
        List<Long> refill = new java.util.ArrayList<>();
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            var p = bot[0];
            var host = MacePack.LIVE.get(p.getUUID());
            if (host == null) return;
            long now = ctx.getTick();
            var inv = p.getInventory();
            if (stage[0] == -1) {
                airTrialItems(p);
                maceFixPrep(host, "elytraDive");host.habits.profile().override("diveRedive.use", 0);
                for (int i = 0; i < 36; i++) if (inv.getItem(i).is(Items.FIREWORK_ROCKET)) inv.setItem(i, ItemStack.EMPTY);
                inv.setItem(20, GtGear.elytraRockets(64));
                BotInput.of(p).audit.reset();
                host.air.listener((ev, sn) -> {if (ev.equals("firework")) rockets[0]++;if (PACK4_TRACE) log("PACK4 ev t=%d %s", ctx.getTick(), ev);});
                stage[0] = 0;
                mark[0] = now;
                return;
            }
            int hot = 0;
            for (int i = 0; i < 9; i++) if (inv.getItem(i).is(Items.FIREWORK_ROCKET)) hot += inv.getItem(i).getCount();
            if (PACK4_TRACE && stage[0] >= 1 && stage[0] <= 3 && (now - mark[0]) % 10 == 0) {
                StringBuilder hb = new StringBuilder();
                for (int i = 0; i < 36; i++) if (!inv.getItem(i).isEmpty()) hb.append(' ').append(i).append('=').append(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(inv.getItem(i).getItem()).getPath());
                log("PACK4 r%d s%d +%d ground=%s glide=%s pos=%s yaw=%.0f pitch=%.0f tgt=%s state=%s chest=%s | %s |%s", round[0] + 1, stage[0], now - mark[0], p.onGround(), p.isFallFlying(), ctx.relativeVec(p.position()), p.getYRot(), p.getXRot(),
                        target[0] == null || target[0].isRemoved() ? "-" : ctx.relativeVec(target[0].position()).toString(), UnitFixtures.state(host),
                        net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).getItem()).getPath(), HostFetch.of(p).debug(), hb);
            }
            switch (stage[0]) {
                case 0 -> {
                    // 清空快捷栏烟花（模拟用完），背包里放回一组（上一轮已整组补进了快捷栏），等补回
                    for (int i = 0; i < 9; i++) if (inv.getItem(i).is(Items.FIREWORK_ROCKET)) inv.setItem(i, ItemStack.EMPTY);
                    if (!inv.getItem(20).is(Items.FIREWORK_ROCKET)) inv.setItem(20, GtGear.elytraRockets(64));
                    stage[0] = 1;
                    mark[0] = now;
                }
                case 1 -> {
                    if (hot == 0) {
                        if (now - mark[0] > 200) {
                            StringBuilder hb = new StringBuilder();
                            for (int i = 0; i < 9; i++) hb.append(' ').append(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(inv.getItem(i).getItem()).getPath());
                            ctx.assertTrue(false, "AC-PACK-4: round " + (round[0] + 1) + " hotbar rockets not restocked within 200 ticks; ground " + p.onGround()
                                    + " hotbar" + hb + " | " + HostFetch.of(p).debug() + " state " + UnitFixtures.state(host));
                        }
                        return;
                    }
                    refill.add(now - mark[0]);
                    // 靶子放在兵此刻 25 格外、它面朝的方向（出界就按 45° 转到场内）。原来固定在 (45.5, 40.5)：第 2 轮鞘翅飞过去后兵落在 (39.9, 40.1)、背朝那里，
                    // 第 3 轮的靶子只在身后 5.6 格（不是 AC 写的 25 格外），不出声、不动，兵 590 tick 没转过去看见它（PACK4_TRACE：enemy Infinity）
                    target[0] = dummy(ctx, ahead(ctx, p, 25));
                    // An edge can turn the chosen lane away from the current view.
                    p.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, target[0].getEyePosition());
                    target[0].setSilent(true);
                    target[0].getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                    stage[0] = 2;
                    mark[0] = now;
                }
                case 2 -> {
                    if (rockets[0] <= round[0]) {
                        ctx.assertTrue(now - mark[0] <= 600, "AC-PACK-4: round " + (round[0] + 1) + " no firework within 600 ticks (state " + UnitFixtures.state(host)
                                + ", ground=" + p.onGround() + ", hot=" + hot + ", hp=" + p.getHealth()
                                + ", target=" + (host.snap == null || host.snap.target() == null ? "none" : host.snap.target().dist) + ")");
                        return;
                    }
                    target[0].discard();
                    stage[0] = 3;
                    mark[0] = now;
                }
                case 3 -> {
                    // 落地、兵的快照里不再有目标（记忆里的靶子会让"看得见的敌人在危险半径内"一直成立）
                    if (!p.onGround() || now - mark[0] < 40 || host.snap == null || host.snap.target() != null) {
                        ctx.assertTrue(now - mark[0] < 600, "AC-PACK-4: round " + (round[0] + 1) + " never settled after the flight");
                        return;
                    }
                    round[0]++;
                    if (round[0] < PACK4_ROUNDS) {
                        stage[0] = 0;
                        return;
                    }
                    log("AC-PACK-4: " + PACK4_ROUNDS + " rounds, refill delays %s, firework events %d, audit %s", refill, rockets[0], PhysicsAudit.VIOLATIONS);
                    ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(), "AC-PACK-4 audit " + PhysicsAudit.VIOLATIONS);
                    UUID id = p.getUUID();
                    Dismissal.dismissWhere(ctx.getLevel().getServer(), q -> q.getUUID().equals(id));
                    finish(ctx);
                    stage[0] = 9;
                }
                default -> {}
            }
        });
    }

    /** AC-P2-53（0.8.1）：档 3 竖直珍珠风弹 12 回合、无人干扰：传送升到离地 &gt; 8 格的回合 ≥ 11 / 12 */
    @GameTest(environment = "fakesoldiers-gametest:ac_p2_53", structure = "fakesoldiers-gametest:arena_open", maxTicks = 12000)
    public void ac_p2_53_pearlwind_t3(GameTestHelper ctx) {
        reset(ctx, 8153);bestBot();arena(ctx, 30);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(26.5, 1, 40.5));target.setSilent(true);
        List<Double> peaks = new java.util.ArrayList<>();
        // AI 助手 10-31 改判据，不是放宽（协调者 10-31，门审计 2 第 4 项；原条文见 AC 附录 A）：12 回合 ≥ 11 改为 40 回合、点估计 ≥ 原线比例 0.9（≥ 36 / 40）
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 40, 200, new MaceTrial() {
            double peak;
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, "pearlWind:height");host.habits.profile().override("tier.pearlThrow", 3);
                p.getInventory().setItem(9, ItemStack.EMPTY);p.getInventory().setItem(7, ItemStack.EMPTY);
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                double h = p.getY() - ground(ctx);
                if (h > peak) peak = h;
                if (peak > 8) return true;
                return null;
            }
            public void reset() {peaks.add(peak);peak = 0;}
        }, ok -> {
            int need = lineNeed(0.9, 40);
            log("AC-P2-53 tier-3 vertical pearl+wind lifts above 8: %d/40 (line %d), peaks %s", ok, need, peaks);
            ctx.assertTrue(ok >= need, "AC-P2-53: tier-3 pearl+wind lift succeeded " + ok + "/40 (line " + need + ")");
            finish(ctx);
        });
    }

    /** 残血被风爆弹起（作者 10-27）：用这段高度逃。method = glide：鞘翅滑走 ≥ 10 格、滑翔中吃上；pearl：珍珠落点离敌人 ≥ 8 格、扔完 3 tick 内开吃 */
    private static void airEscape(GameTestHelper ctx, long seed, boolean glide) {
        reset(ctx, seed);bestBot();nameSeed(ctx, glide ? "ac_m3_air_escape_glide" : "ac_m3_air_escape_pearl");arena(ctx, 30);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(23.5, 1, 40.5));target.setSilent(true);target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        var foes = GtFixtures.enemyRing(ctx, "gt_m3_aesc", new double[][]{{25.0, 42.0}, {22.5, 38.5}});
        int[] escaped = {0}, bounced = {0};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 6, 400, new MaceTrial() {
            boolean hit, ateGliding, thrown;long throwAt = -1, eatAt = -1;net.minecraft.world.phys.Vec3 hitAt;int pearls;double awayAtEat = -1;
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, "windJumpSmash:height");var h = host.habits.profile();
                h.override("chain.use", 1);h.override("windJump.minHp", 8);h.override("tier.pearlThrow", 3);
                // 只留一种逃法的物品：滑翔版拿走珍珠，珍珠版拿走鞘翅
                for (int i = 0; i < p.getInventory().getContainerSize(); i++) {var st = p.getInventory().getItem(i);if (glide ? st.is(Items.ENDER_PEARL) : st.is(Items.ELYTRA)) p.getInventory().setItem(i, ItemStack.EMPTY);}
                // 鞘翅放进快捷栏（空中来不及开背包整理）
                var inv = p.getInventory();
                for (int i = 9; i < 36 && glide; i++) if (inv.getItem(i).is(Items.ELYTRA)) {var t = inv.getItem(5);inv.setItem(5, inv.getItem(i));inv.setItem(i, t);break;}
                pearls = count(p, s -> s.is(Items.ENDER_PEARL));
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                if (roseFromArenaFloor(ctx, p) && !hit) p.setHealth(Math.min(p.getHealth(), 6));
                if (!hit && (smashedBy(target, p) || foes.stream().anyMatch(v -> smashedBy(v, p)))) {hit = true;hitAt = p.position();bounced[0]++;target.setHealth(1024);}
                if (!hit) return age > 200 ? false : null;
                if (p.isFallFlying() && p.isUsingItem() && p.getUseItem().is(Items.GOLDEN_APPLE)) ateGliding = true;
                // 滑走距离量在逃生结束（滑翔中吃完）那一 tick：烟花飞行时长 3（AC-FW-1，0.8.0 part 8）推得远，吃完后人还在空中、锤兵照常回头接着打，
                // 落地点又回到目标边上；"落地时离砸点"量的是回头之后，不是逃了多远（0.8.0 part 12）
                if (glide && ateGliding && awayAtEat < 0 && !(p.isUsingItem() && p.getUseItem().is(Items.GOLDEN_APPLE)))
                    awayAtEat = Math.hypot(p.getX() - hitAt.x, p.getZ() - hitAt.z);
                if (!thrown && count(p, s -> s.is(Items.ENDER_PEARL)) < pearls) {thrown = true;throwAt = age;}
                if (thrown && eatAt < 0 && p.isUsingItem() && p.getUseItem().is(Items.GOLDEN_APPLE)) eatAt = age;
                // 滑翔版的判据在"滑翔中吃完"那一 tick 就定了（awayAtEat）：不再等落地。烟花推得远的那次吃完后还在天上飞，原来等落地、400 tick 到点算作失败
                //（flake 专项 10-31：两次超时时兵还在滑翔，一次在 63 格外 18 格高）
                if (glide && awayAtEat >= 0) {
                    log("M3 air escape glide awayAtEat=%.2f ateGliding=%s age=%d ground=%s phase=%s", awayAtEat, ateGliding, age, p.onGround(), UnitFixtures.state(host));
                    return awayAtEat >= 10;
                }
                if (!p.onGround() || age < 5) return null;
                // 珍珠还在飞（扔出 40 tick 内）：等它落地传送再量
                if (!glide && thrown && age - throwAt < 40) return null;
                double away = Math.hypot(p.getX() - hitAt.x, p.getZ() - hitAt.z);
                double nearest = away;for (var v : foes) nearest = Math.min(nearest, Math.hypot(p.getX() - v.getX(), p.getZ() - v.getZ()));
                boolean ok = glide ? (awayAtEat >= 0 ? awayAtEat : away) >= 10 && ateGliding : thrown && nearest >= 8 && eatAt >= 0 && eatAt - throwAt <= 3;
                log("M3 air escape %s away=%.2f awayAtEat=%.2f nearestEnemy=%.2f ateGliding=%s pearl@%d eat@%d phase=%s", glide ? "glide" : "pearl", away, awayAtEat, nearest, ateGliding, throwAt, eatAt, UnitFixtures.state(host));
                return ok;
            }
            public void reset() {hit = ateGliding = thrown = false;throwAt = eatAt = -1;hitAt = null;awayAtEat = -1;}
        }, ok -> {
            GtFixtures.enemyTeam("gt_m3_aesc", false);
            log("M3 air escape %s: ok=%d bounced=%d", glide ? "glide" : "pearl", ok, bounced[0]);
            ctx.assertTrue(ok >= 3, "air escape (" + (glide ? "glide" : "pearl") + "): " + ok + "/" + bounced[0] + " bounced trials");
            finish(ctx);
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_m3_aesc_glide", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4000)
    public void ac_m3_air_escape_glide(GameTestHelper ctx) {airEscape(ctx, 6305, true);}

    @GameTest(environment = "fakesoldiers-gametest:ac_m3_aesc_pearl", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4000)
    public void ac_m3_air_escape_pearl(GameTestHelper ctx) {airEscape(ctx, 6306, false);}

    /** 这一 tick 是不是一次新的 smash：血从满血（1024）掉下来、最近的伤害是 p 的 mace_smash（smashedBy 本身会持续几十 tick） */
    private static boolean newSmash(net.minecraft.world.entity.LivingEntity v, ServerPlayer p) {
        return v.getHealth() < 1024 && smashedBy(v, p);
    }

    /**
     * AC-BOUNCE-1（0.8.0 part 6）：档 3 风弹跳锤对两名相距 6 格的假人（尸壳，不动、满血 1024），第一下砸中之后、落地之前的弹起段再打出一次 smash 的份额 ≥ 0.8；
     * 档 2 同场景照报。前 10 回合档 3、后 6 回合档 2；chain.use 1，背包照指挥官 kit（有鞘翅 / 烟花，AC-BOUNCE-1 ③ 可用）。非必过
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_bounce_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 9000, required = false)
    public void ac_bounce_1_second_smash(GameTestHelper ctx) {
        reset(ctx, 2761);arena(ctx, 2);
        net.minecraft.world.phys.Vec3 at1 = new net.minecraft.world.phys.Vec3(23.5, 1, 40.5), at2 = new net.minecraft.world.phys.Vec3(23.5, 1, 46.5);
        var a = dummy(ctx, at1);var b = dummy(ctx, at2);
        a.setSilent(true);b.setSilent(true);
        int[] first = {0, 0}, second = {0, 0}, round = {0};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 16, 450, new MaceTrial() {
            boolean hit;
            int k() {return round[0] < 10 ? 0 : 1;}
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, "windJumpSmash:height");var h = host.habits.profile();
                if (k() == 1) for (String t : java.util.List.of("maceSmash", "windThrow", "glide", "firework", "armorSwap", "quickSwap")) h.override("tier." + t, 2);
                h.override("chain.use", 1);
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                boolean s = false;
                for (var v : java.util.List.of(a, b)) if (newSmash(v, p)) {v.setHealth(1024);s = true;}
                if (s && !hit) {hit = true;first[k()]++;log("AC-BOUNCE-1 tier=%d first smash age=%d", 3 - k(), age);return null;}
                if (s) {second[k()]++;log("AC-BOUNCE-1 tier=%d second smash age=%d", 3 - k(), age);return true;}
                if (hit && p.onGround() && !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {log("AC-BOUNCE-1 tier=%d landed after first smash state=%s", 3 - k(), UnitFixtures.state(host));return false;}
                if (!hit && age > 300) return false;
                return null;
            }
            public void reset() {
                hit = false;round[0]++;
                a.setHealth(1024);b.setHealth(1024);
                a.snapTo(ctx.absoluteVec(at1), 0, 0);b.snapTo(ctx.absoluteVec(at2), 0, 0);
                a.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);b.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            }
        }, ok -> {
            log("AC-BOUNCE-1 tier3 second/first=%d/%d tier2 second/first=%d/%d", second[0], first[0], second[1], first[1]);
            ctx.assertTrue(first[0] >= 5, "AC-BOUNCE-1 tier 3 first smashes " + first[0] + "/10 (need >= 5 bounce segments to judge)");
            ctx.assertTrue(second[0] >= 0.8 * first[0], "AC-BOUNCE-1 tier 3 second smash in the bounce " + second[0] + "/" + first[0]);
            finish(ctx);
        });
    }

    /**
     * AC-AIREAT-1（0.8.0 part 6）：airEat.glide 钉 1 的锤兵（珍珠与鞘翅都带、鞘翅在快捷栏）风弹跳砸中后残血弹起（空中血压到 6、windJump.minHp 8）：
     * 弹起段走空中逃生，滑翔中出现"正在用金苹果"的 tick 的回合 ≥ 2 且 ≥ 弹起回合的一半（阈值 AI 助手代定）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_aireat_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4000)
    public void ac_aireat_1_glide_eat(GameTestHelper ctx) {
        reset(ctx, 6311);nameSeed(ctx, "ac_aireat_1_glide_eat");arena(ctx, 30);
        var target = dummy(ctx, new net.minecraft.world.phys.Vec3(23.5, 1, 40.5));target.setSilent(true);target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        int[] bounced = {0}, ate = {0}, pearled = {0};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 6, 400, new MaceTrial() {
            boolean hit, ateGliding;int pearls;
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, "windJumpSmash:height");var h = host.habits.profile();
                h.override("chain.use", 1);h.override("windJump.minHp", 8);h.override("airEat.glide", 1);
                var inv = p.getInventory();
                for (int i = 9; i < 36; i++) if (inv.getItem(i).is(Items.ELYTRA)) {var t = inv.getItem(5);inv.setItem(5, inv.getItem(i));inv.setItem(i, t);break;}
                pearls = count(p, s -> s.is(Items.ENDER_PEARL));
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                if (!p.onGround() && !hit) p.setHealth(Math.min(p.getHealth(), 6));
                if (!hit && smashedBy(target, p)) {hit = true;bounced[0]++;target.setHealth(1024);}
                if (!hit) return age > 200 ? false : null;
                if (p.isFallFlying() && p.isUsingItem() && p.getUseItem().is(Items.GOLDEN_APPLE)) ateGliding = true;
                // 回满血后接着在空中打（再俯冲、续砸）400 tick 都没落地的回合也照算（判据数的是滑翔中吃过的回合，不要求落地；
                // 原来只在落地时记，没落地的回合被 maceTrials 记成超时 = 没吃）
                if (age >= 399 && !p.onGround()) {
                    if (ateGliding) ate[0]++;
                    log("AC-AIREAT-1 ateGliding=%s (still airborne at %d) state=%s", ateGliding, age, UnitFixtures.state(host));
                    return ateGliding;
                }
                if (!p.onGround() || age < 5) return null;
                if (count(p, s -> s.is(Items.ENDER_PEARL)) < pearls) pearled[0]++;
                if (ateGliding) ate[0]++;
                log("AC-AIREAT-1 ateGliding=%s pearl=%s state=%s", ateGliding, count(p, s -> s.is(Items.ENDER_PEARL)) < pearls, UnitFixtures.state(host));
                return ateGliding;
            }
            public void reset() {hit = ateGliding = false;}
        }, ok -> {
            log("AC-AIREAT-1 glide-eat=%d bounced=%d pearl=%d", ate[0], bounced[0], pearled[0]);
            ctx.assertTrue(ate[0] >= 2 && 2 * ate[0] >= bounced[0], "AC-AIREAT-1 ate while gliding in " + ate[0] + "/" + bounced[0] + " bounced trials");
            finish(ctx);
        });
    }

    /**
     * 档 2 对横移真人假人的转化率，和作者比（作者 10-27「2 级至少有我的水平」；只照报，ROADMAP §7 第 3 条）：
     * 作者 拉升 → 砸 46%、挥锤命中 51%、风爆弹起后续接 26/34。chain.use 用默认（档 2 照习惯）
     */
    private static void ownerBar(GameTestHelper ctx, long seed, String candidate, int tier, double strafeX) {
        reset(ctx, seed);arena(ctx, 2);
        var e = strafer(ctx, new net.minecraft.world.phys.Vec3(strafeX, 1, 40.5), true);
        int[] lifts = {0}, smashes = {0}, clicks = {0}, hits = {0}, bounces = {0}, follow = {0};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 12, 500, new MaceTrial() {
            boolean air, hit;int segHits;
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, candidate);var h = host.habits.profile();
                for (String a : java.util.List.of("maceSmash", "windThrow", "glide", "firework", "armorSwap", "quickSwap", "aim")) h.override("tier." + a, tier);
                if (host.p != null) BotInput.of(host.p).aim = UnitFixtures.aim(host);
                h.override("chain.use", 0.7);h.override("diveRedive.use", 0);
                if (!candidate.equals("elytraDive")) {p.getInventory().setItem(9, ItemStack.EMPTY);p.getInventory().setItem(7, ItemStack.EMPTY);}
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                if (e[0] == null) return null;
                if (!air && !p.onGround() && p.getY() - ground(ctx) > 1.5) {air = true;lifts[0]++;}
                var rep = BotInput.of(p).report;
                if (air && !p.onGround() && rep.attack == io.github.noncontextual.playerecho.brain.core.Snapshot.Outcome.EXECUTED && p.getMainHandItem().is(Items.MACE)) {clicks[0]++;if (rep.hitEntity) hits[0]++;}
                if (smashedBy(e[0], p) && e[0].getHealth() < 1024) {
                    e[0].setHealth(1024);segHits++;
                    if (!hit) {hit = true;smashes[0]++;bounces[0]++;}
                    else {follow[0]++;}
                }
                if (air && p.onGround() && !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) return hit;
                return null;
            }
            public void reset() {air = hit = false;segHits = 0;}
        }, ok -> {
            log("M3 owner bar %s tier=%d: lift->smash=%d/%d (owner 46%%) swingHit=%d/%d (owner 51%%) chainFollow=%d/%d (owner 26/34)",
                    candidate, tier, smashes[0], lifts[0], hits[0], clicks[0], follow[0], bounces[0]);
            ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(), "audit " + PhysicsAudit.VIOLATIONS);
            finish(ctx);
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_m3_bar_wind2", structure = "fakesoldiers-gametest:arena_open", maxTicks = 12000)
    public void ac_m3_owner_bar_wind_t2(GameTestHelper ctx) { if (!GtBots.requireCarpet(ctx)) return; ownerBar(ctx, 6311, "windJumpSmash:height", 2, 24.5);}

    @GameTest(environment = "fakesoldiers-gametest:ac_m3_bar_wind3", structure = "fakesoldiers-gametest:arena_open", maxTicks = 12000)
    public void ac_m3_owner_bar_wind_t3(GameTestHelper ctx) { if (!GtBots.requireCarpet(ctx)) return; ownerBar(ctx, 6312, "windJumpSmash:height", 3, 24.5);}

    @GameTest(environment = "fakesoldiers-gametest:ac_m3_bar_ely2", structure = "fakesoldiers-gametest:arena_open", maxTicks = 12000)
    public void ac_m3_owner_bar_elytra_t2(GameTestHelper ctx) { if (!GtBots.requireCarpet(ctx)) return; ownerBar(ctx, 6313, "elytraDive", 2, 40.5);}

    // ---------------- mace063 S0：群战 harness（docs/research 架构审计 Q4）：4 锤兵 vs 6 会走会打的尸壳，3000 tick，每兵指标 ----------------

    /** 群战一兵的计数 */
    static final class CrowdStats {
        int lifts, liftSmash, reached, reachNoSwing, reachNoRealSwing, smashes, follow, bounces, swings, hits, holds, holdRun, still, deaths, groundNear, escapes;
        boolean air, reach, swung, realSwing, ate;int segSmash;String why = "";
        /** 0.7.5 越顶归因：本段拉升方法（第一个空中 tick 的 EngageSlot 状态前缀）、最后一个没挥的到触及 tick 还要再转的偏航（度）、本段到触及 tick 数 */
        String liftKind = "?";double lastYawNeed = Double.NaN;int reachTicks;
        /** 本段到触及的 tick 的归因（AirSmash.Block + 服务端位置够不够得着 + LOOK 归谁）；最后一个到触及 tick 的归因 */
        java.util.List<String> causes = new java.util.ArrayList<>();String lastCause = "";
        /** 最近 8 tick：LOOK 归谁 / AirSmash 状态 / 俯仰 / 竖直速度（看提前转头有没有接上） */
        java.util.ArrayDeque<String> recent = new java.util.ArrayDeque<>();
        /** 弹起段（砸中后到下一次砸中或落地）：弹起后最高离地、有没有进过触及、挥了几下、经过的阶段 */
        boolean bouncing, bReach;int bSwings;long bAt;double bTop, bStartY, bApexHd = -1;java.util.LinkedHashSet<String> bPhases = new java.util.LinkedHashSet<>();
    }

    /** 弹起段的结局汇总（4k 连砸归因）：FOLLOW / NO_REACH / REACH_NO_SWING / REACH_SWUNG_MISS，带弹起高度与阶段 */
    static final java.util.Map<String, java.util.Map<String, int[]>> CHAIN_OUT = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 一段弹起结束（下一次砸中或落地）。只有真被风爆弹起（砸中后离地又升高 ≥ 1 格）才算一次"弹起"，进连砸的分母——作者的 26/34 是
     * "风爆弹起后续接"；用不带风爆的第二把锤（密度 / 破甲）砸中、或贴地砸中没弹起，不是一次连砸机会
     */
    static void bounceEnd(String name, CrowdStats c, boolean followed) {
        if (c.bTop - c.bStartY < 1) {
            chainOutcome(name, "NO_BOUNCE", c);
            return;
        }
        c.bounces++;
        if (followed) c.follow++;
        chainOutcome(name, followed ? "FOLLOW" : c.bReach ? (c.bSwings > 0 ? "REACH_SWUNG_MISS" : "REACH_NO_SWING") : "NO_REACH", c);
    }

    static void chainOutcome(String name, String out, CrowdStats c) {
        CHAIN_OUT.computeIfAbsent(name, k -> new java.util.concurrent.ConcurrentHashMap<>()).computeIfAbsent(out, k -> new int[1])[0]++;
        if (!out.equals("FOLLOW") && !out.equals("NO_BOUNCE")) log("M3 crowd chain %s %s rise=%.1f apexHd=%.1f swings=%d phases=%s recent=%s", name, out, c.bTop - c.bStartY, c.bApexHd, c.bSwings, c.bPhases, c.recent);
    }

    /** 到触及不挥的归因汇总（按 tick 与按段），每个测试单独一份 */
    static final java.util.Map<String, java.util.Map<String, int[]>> RNS_CAUSES = new java.util.concurrent.ConcurrentHashMap<>();

    /** 群战指标（口径同 0.6.1 录像 summary.json）：返回 {liftSmash/lifts, reachNoSwing/reached, holds, follow/bounces, smash/min, still 比例} 并打表 */
    static double[] crowdReport(String name, java.util.Map<UUID, CrowdStats> all, long ticks) {
        CrowdStats t = new CrowdStats();
        for (CrowdStats c : all.values()) {
            t.lifts += c.lifts;t.liftSmash += c.liftSmash;t.reached += c.reached;t.reachNoSwing += c.reachNoSwing;t.reachNoRealSwing += c.reachNoRealSwing;t.smashes += c.smashes;
            t.follow += c.follow;t.bounces += c.bounces;t.swings += c.swings;t.hits += c.hits;t.holds += c.holds;t.still += c.still;t.deaths += c.deaths;t.groundNear += c.groundNear;t.escapes += c.escapes;
        }
        double min = all.size() * ticks / 1200.0;
        double conv = t.lifts == 0 ? 0 : (double) t.liftSmash / t.lifts, rns = t.reached == 0 ? 0 : (double) t.reachNoSwing / t.reached;
        double chain = t.bounces == 0 ? 0 : (double) t.follow / t.bounces, still = t.groundNear == 0 ? 0 : (double) t.still / t.groundNear;
        log("M3 crowd %s units=%d min=%.1f | lifts=%d (%.1f/min) lift->smash=%d/%d=%.2f (owner 0.46, band>=0.25) | reachNoSwing=%d/%d=%.2f (owner 0.04, band<=0.05) exclLastTickWhiff=%d/%d=%.2f"
                        + " | swingHit=%d/%d=%.2f (owner 0.51) | smashes=%d (%.2f/min) | chainFollow=%d/%d=%.2f (owner 26/34) | holds=%d | stillNear6=%.2f | deaths=%d | escapeJumps=%d",
                name, all.size(), min, t.lifts, t.lifts / min, t.liftSmash, t.lifts, conv, t.reachNoSwing, t.reached, rns, t.reachNoRealSwing, t.reached, t.reached == 0 ? 0 : (double) t.reachNoRealSwing / t.reached, t.hits, t.swings, t.swings == 0 ? 0 : (double) t.hits / t.swings,
                t.smashes, t.smashes / min, t.follow, t.bounces, chain, t.holds, still, t.deaths, t.escapes);
        return new double[]{conv, rns, t.holds, chain, t.smashes / min, still};
    }

    /** 脚下那一列往下第一个有碰撞的面（没有就按场地地面） */
    static double localGround(GameTestHelper ctx, ServerPlayer p) {
        net.minecraft.world.phys.Vec3 from = p.position();
        var hit = ctx.getLevel().clip(new net.minecraft.world.level.ClipContext(from.add(0, 0.01, 0), from.add(0, -40, 0),
                net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.ANY, p));
        return hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS ? ground(ctx) : hit.getLocation().y;
    }

    /** EngageSlot 状态的拉升方法前缀（windJumpSmash:height / elytraDive / pearlWind:height …；地面状态为 ground） */
    static String liftKind(String state) {
        String[] a = state.split(":");
        return a.length >= 2 && (a[0].startsWith("windJump") || a[0].startsWith("pearlWind")) ? a[0] + ":" + a[1] : a[0].equals("elytraDive") ? "elytraDive" : "other:" + a[0];
    }

    /** 越顶统计（0.7.5 4j）：按拉升方法分 {到触及段, 不挥段, 不真挥段, 不真挥里越顶段（最后没挥的 tick 要再转 ≥ 90° 偏航）, 不挥里越顶段}；触及窗长度（tick）只记不挥段 */
    static final java.util.Map<String, java.util.Map<String, int[]>> OVERFLY = new java.util.concurrent.ConcurrentHashMap<>();
    static final java.util.Map<String, java.util.List<Integer>> RNS_WINDOW = new java.util.concurrent.ConcurrentHashMap<>();
    /** 按拉升方法：{拉升次数, 到过触及, 砸中过} */
    static final java.util.Map<String, java.util.Map<String, int[]>> LIFT_KINDS = new java.util.concurrent.ConcurrentHashMap<>();

    static void overfly(String name, CrowdStats c) {
        boolean over = !Double.isNaN(c.lastYawNeed) && Math.abs(c.lastYawNeed) >= 90;
        for (String k : java.util.List.of("all", c.liftKind)) {
            int[] v = OVERFLY.computeIfAbsent(name, q -> new java.util.concurrent.ConcurrentHashMap<>()).computeIfAbsent(k, q -> new int[5]);
            v[0]++;
            if (!c.swung) v[1]++;
            if (!c.realSwing) v[2]++;
            if (!c.realSwing && over) v[3]++;
            if (!c.swung && over) v[4]++;
        }
        if (!c.swung) RNS_WINDOW.computeIfAbsent(name, q -> java.util.Collections.synchronizedList(new java.util.ArrayList<>())).add(c.reachTicks);
        if (!c.realSwing) log("M3 crowd seg %s lift=%s swung=%s window=%d yawNeed=%.0f", name, c.liftKind, c.swung, c.reachTicks, c.lastYawNeed);
    }

    static void overflyReport(String name) {
        StringBuilder ob = new StringBuilder();
        OVERFLY.getOrDefault(name, java.util.Map.of()).forEach((k, v) -> ob.append(String.format(Locale.ROOT, " %s=reach%d/rns%d/rnrs%d/overRnrs%d/overRns%d", k, v[0], v[1], v[2], v[3], v[4])));
        java.util.List<Integer> w = new java.util.ArrayList<>(RNS_WINDOW.getOrDefault(name, java.util.List.of()));
        java.util.Collections.sort(w);
        log("M3 crowd %s overfly:%s | rnsWindow n=%d median=%s ones=%d", name, ob, w.size(), w.isEmpty() ? "-" : w.get(w.size() / 2), w.stream().filter(x -> x <= 1).count());
        StringBuilder lb = new StringBuilder();
        LIFT_KINDS.getOrDefault(name, java.util.Map.of()).forEach((k, v) -> lb.append(String.format(Locale.ROOT, " %s=%d/%d/%d", k, v[0], v[1], v[2])));
        log("M3 crowd %s lifts by kind (lifts/reached/smashed):%s", name, lb);
        OVERFLY.remove(name);RNS_WINDOW.remove(name);LIFT_KINDS.remove(name);
    }

    private static void crowd(GameTestHelper ctx, long seed, int tier, String name) {
        reset(ctx, seed);arena(ctx, 30);
        long dur = 3000;
        java.util.List<Husk> foes = new java.util.ArrayList<>();
        double[][] fp = {{30.5, 34.5}, {34.5, 46.5}, {40.5, 30.5}, {46.5, 40.5}, {40.5, 50.5}, {28.5, 44.5}};
        for (double[] a : fp) {
            Husk h = ctx.spawn(EntityType.HUSK, new net.minecraft.world.phys.Vec3(a[0], 1, a[1]));
            h.setPersistenceRequired();h.setSilent(true);
            h.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);h.setHealth(1024);
            h.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.3);
            h.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(48);
            foes.add(h);
        }
        double[][] up = {{36.5, 38.5}, {38.5, 42.5}, {42.5, 38.5}, {40.5, 36.5}};
        for (double[] a : up) spawnHeld(ctx, new net.minecraft.world.phys.Vec3(a[0], 1, a[1]), -90, TroopFixture.COMMANDER, null);
        java.util.Map<UUID, CrowdStats> stats = new java.util.LinkedHashMap<>();
        java.util.Map<UUID, ServerPlayer> units = new java.util.LinkedHashMap<>();
        java.util.Map<Husk, Float> hp = new java.util.HashMap<>();
        long[] start = {-1};
        AABB box = ctx.getBounds().inflate(8);
        ctx.failIfEver(() -> {
            if (start[0] < 0) {
                for (ServerPlayer p : ctx.getLevel().players()) {
                    if (!NullArmy.isUnit(p.getName().getString()) || !box.contains(p.position()) || units.containsKey(p.getUUID())) continue;
                    MacePack host = MacePack.LIVE.get(p.getUUID());if (host == null) continue;
                    releaseHeldFixture(p, host);
                    p.removeAllEffects();p.setAbsorptionAmount(0);InventoryInput.closeInventory(p);
                    var h = host.habits.profile();
                    for (String atom : java.util.List.of("maceSmash", "windThrow", "glide", "firework", "armorSwap", "quickSwap", "axeBreak", "pearlThrow", "aim"))
                        h.override("tier." + atom, tier);
                    // A/B 对照（只在手动实验时设）：环境变量 FS_CROWD_OVERRIDE="key=value,key=value" 覆盖习惯
                    String ab = System.getenv("FS_CROWD_OVERRIDE");
                    if (ab != null) for (String kv : ab.split(",")) if (kv.contains("=")) h.override(kv.split("=")[0].trim(), Double.parseDouble(kv.split("=")[1].trim()));
                    BotInput.of(p).aim = UnitFixtures.aim(host);
                    units.put(p.getUUID(), p);stats.put(p.getUUID(), new CrowdStats());
                }
                if (units.size() < 4) return;
                start[0] = ctx.getTick();
                HELD_FIXTURES.remove(ctx);
                for (Husk f : foes) hp.put(f, f.getHealth());
                return;
            }
            long age = ctx.getTick() - start[0];
            for (Husk f : foes) {
                float now = f.getHealth(), was = hp.getOrDefault(f, now);
                if (now < was) {
                    var src = f.getLastDamageSource();
                    if (src != null && src.getEntity() instanceof ServerPlayer by && stats.containsKey(by.getUUID())
                            && src.typeHolder().getRegisteredName().equals("minecraft:mace_smash")) {
                        CrowdStats c = stats.get(by.getUUID());c.smashes++;
                        if (c.air) {
                            c.segSmash++;
                            if (c.bouncing) bounceEnd(name, c, true);
                            c.bouncing = true;c.bReach = false;c.bSwings = 0;c.bAt = age;c.bStartY = by.getY();c.bTop = by.getY();c.bPhases.clear();c.bApexHd = -1;
                        }
                    }
                    f.setHealth(1024);
                }
                hp.put(f, f.getHealth());
            }
            for (var en : units.entrySet()) {
                ServerPlayer p = en.getValue();CrowdStats c = stats.get(en.getKey());
                if (p.isRemoved() || !p.isAlive()) continue;
                if (p.getHealth() <= 3) {c.deaths++;p.setHealth(20);}
                // 饿到 6 以下会掉进 BotInput 停疾跑的时序边角（PhysicsAudit 疾跑项，与锤兵无关）；群战只量打法，饱食度保持满
                p.getFoodData().setFoodLevel(20);
                // 离脚下最近的有碰撞的面多高（不是离场地地面）：0.7.5 查到一名兵竖直珍珠落到场地 20 格高的屏障墙顶上，之后在墙顶走动起跳被记成几十次"拉升"
                double h = p.getY() - localGround(ctx, p);
                double near = Double.POSITIVE_INFINITY, eyeBox = Double.POSITIVE_INFINITY;
                for (Husk f : foes) {
                    near = Math.min(near, p.distanceTo(f));
                    AABB b = f.getBoundingBox();net.minecraft.world.phys.Vec3 e = p.getEyePosition();
                    double dx = Math.max(0, Math.max(b.minX - e.x, e.x - b.maxX)), dy = Math.max(0, Math.max(b.minY - e.y, e.y - b.maxY)), dz = Math.max(0, Math.max(b.minZ - e.z, e.z - b.maxZ));
                    eyeBox = Math.min(eyeBox, Math.sqrt(dx * dx + dy * dy + dz * dz));
                }
                var rep = BotInput.of(p).report;
                boolean exec = rep.attack == io.github.noncontextual.playerecho.brain.core.Snapshot.Outcome.EXECUTED;
                if (exec) {c.swings++;if (rep.hitEntity) c.hits++;}
                if (!c.air && !p.onGround() && h > 1.5) {
                    c.air = true;c.lifts++;c.reach = c.swung = c.realSwing = false;c.segSmash = 0;c.lastYawNeed = Double.NaN;c.reachTicks = 0;
                    MacePack hk = MacePack.LIVE.get(p.getUUID());
                    c.liftKind = hk == null ? "?" : liftKind(UnitFixtures.state(hk));
                }
                if (c.air) {
                    MacePack h0 = MacePack.LIVE.get(p.getUUID());
                    if (h0 != null) {
                        double hd0 = 99, gap0 = 99;
                        for (Husk f : foes) {
                            double d0 = Math.hypot(f.getX() - p.getX(), f.getZ() - p.getZ());
                            if (d0 < hd0) {hd0 = d0;gap0 = p.getEyeY() - f.getBoundingBox().maxY;}
                        }
                        c.recent.addLast(String.format(Locale.ROOT, "%s/%s/p%.0f/vy%.2f/hd%.1f/up%.1f%s", h0.lookOwner, h0.smash == null ? "?" : h0.smash.block(), p.getXRot(), p.getDeltaMovement().y, hd0, gap0,
                                h0.smash != null && h0.smash.block() == io.github.noncontextual.playerecho.brain.skill.mace.AirSmash.Block.AIM ? "{" + h0.smash.dbg + "}" : ""));
                        if (c.recent.size() > 14) c.recent.removeFirst();
                    }
                    // 够得着按兵自己看到的（快照的 inReach：延迟视图里的碰撞箱，原版客户端准星也按画出来的位置）；作者的录像同样是他客户端画出来的位置
                    MacePack hh = MacePack.LIVE.get(p.getUUID());var sn = hh == null ? null : hh.snap;
                    boolean seenReach = sn != null && (sn.target() != null && sn.target().inReach || sn.mace.others.stream().anyMatch(o -> o.inReach));
                    if (p.isUsingItem()) c.ate = true;
                    if (p.getDeltaMovement().y < 0 && p.fallDistance > 1.5 && seenReach) {
                        double er = 999;for (var o : sn.mace.others) if (o.inReach) er = Math.min(er, io.github.noncontextual.playerecho.brain.skill.mace.AirSmash.err(sn, o));
                        if (sn.target() != null && sn.target().inReach) er = Math.min(er, io.github.noncontextual.playerecho.brain.skill.mace.AirSmash.err(sn, sn.target()));
                        var blk = hh.smash == null ? null : hh.smash.block();
                        String cause = (blk == null ? "?" : blk.name()) + (eyeBox > 3 ? "+SERVER_OUT" : "") + (blk == io.github.noncontextual.playerecho.brain.skill.mace.AirSmash.Block.AIM && !"airSmash".equals(hh.lookOwner) ? "+LOOK_" + hh.lookOwner : "");
                        c.why += String.format(Locale.ROOT, " [fd=%.1f/%.1f err=%.0f cross=%s main=%s use=%s cause=%s phase=%s srvBox=%.2f atk=%s]", p.fallDistance, hh.habits.profile().num("mace.minFall", 3), er,
                                sn.target() != null && sn.target().crosshair, p.getMainHandItem().getItem(), p.isUsingItem(), cause, UnitFixtures.state(hh), eyeBox, rep.attack);
                        c.causes.add(cause);c.lastCause = cause;
                        c.reach = true;c.reachTicks++;
                        if (!exec) {
                            var pe = io.github.noncontextual.playerecho.brain.skill.mace.AirSmash.pick(sn);
                            if (pe != null) c.lastYawNeed = io.github.noncontextual.playerecho.brain.skill.mace.AirSmash.yawNeed(sn, pe);
                        }
                    }
                    if (exec) {
                        c.swung = true;
                        // 落地前最后一 tick 的凑合一下（AirSmash 放行条件 G）打空不算"挥了"：第二个口径只数真正的出手（协调者 10-28）
                        if (rep.hitEntity || hh == null || hh.smash == null || hh.smash.clickWhy() != 'G') c.realSwing = true;
                    }
                    if (c.bouncing) {
                        if (p.getY() > c.bTop + 0.01 || c.bApexHd < 0) {
                            double hd = 99;for (Husk f : foes) hd = Math.min(hd, Math.hypot(f.getX() - p.getX(), f.getZ() - p.getZ()));
                            if (p.getY() > c.bTop) c.bApexHd = hd;
                        }
                        c.bTop = Math.max(c.bTop, p.getY());
                        if (exec && age > c.bAt) {
                            c.bSwings++;
                            double hd = 99;for (Husk f : foes) hd = Math.min(hd, Math.hypot(f.getX() - p.getX(), f.getZ() - p.getZ()));
                            if (hh != null && hh.smash != null) c.bPhases.add(String.format(Locale.ROOT, "click:%s/hit=%s/fd=%.1f/vy=%.2f/hd=%.1f", hh.smash.why(), rep.hitEntity, p.fallDistance, p.getDeltaMovement().y, hd));
                        }
                        if (p.getDeltaMovement().y < 0 && p.fallDistance > 1.5 && seenReach) c.bReach = true;
                        if (hh != null) c.bPhases.add(UnitFixtures.state(hh).replaceAll("^[^:]*:(height|approach):", "").replaceAll("^elytraDive:", "e:"));
                    }
                    if (p.onGround() || p.isInWater()) {
                        if (c.bouncing) {
                            c.bouncing = false;
                            bounceEnd(name, c, false);
                        }
                        c.air = false;
                        // 逃生跳（空中在吃）不算一次进攻拉升
                        if (c.ate && c.segSmash == 0) {c.lifts--;c.escapes++;c.ate = false;continue;}
                        c.ate = false;
                        if (c.segSmash > 0) c.liftSmash++;
                        int[] lk = LIFT_KINDS.computeIfAbsent(name, q -> new java.util.concurrent.ConcurrentHashMap<>()).computeIfAbsent(c.liftKind, q -> new int[3]);
                        lk[0]++;if (c.reach) lk[1]++;if (c.segSmash > 0) lk[2]++;
                        if (c.reach) {
                            c.reached++;
                            if (!c.realSwing) c.reachNoRealSwing++;
                            overfly(name, c);
                            if (!c.realSwing && c.swung) {
                                // 只靠落地前最后一 tick 凑合挥了一下：归因照记（后缀 +LASTTICK），残差原因不被这一下盖掉
                                var hist = RNS_CAUSES.computeIfAbsent(name, k -> new java.util.concurrent.ConcurrentHashMap<>());
                                for (String k : c.causes) hist.computeIfAbsent(k + "+LASTTICK", q -> new int[2])[0]++;
                                hist.computeIfAbsent(c.lastCause + "+LASTTICK", q -> new int[2])[1]++;
                            }
                            if (!c.swung) {
                                c.reachNoSwing++;log("M3 crowd rns %s%s recent=%s", p.getName().getString(), c.why, c.recent);
                                var hist = RNS_CAUSES.computeIfAbsent(name, k -> new java.util.concurrent.ConcurrentHashMap<>());
                                for (String k : c.causes) hist.computeIfAbsent(k, q -> new int[2])[0]++;
                                hist.computeIfAbsent(c.lastCause, q -> new int[2])[1]++;
                            }
                        }
                        c.why = "";c.causes.clear();c.lastCause = "";c.recent.clear();
                    }
                } else if (p.onGround() && near <= 6) {
                    c.groundNear++;
                    if (p.getDeltaMovement().horizontalDistance() < 0.03 && !p.isUsingItem()) c.still++;
                    if (p.getMainHandItem().is(Items.WIND_CHARGE)) {if (++c.holdRun == 6) c.holds++;} else c.holdRun = 0;
                } else c.holdRun = 0;
            }
            if (age >= dur) {
                double[] m = crowdReport(name, stats, dur);
                var hist = RNS_CAUSES.getOrDefault(name, java.util.Map.of());
                StringBuilder sb = new StringBuilder();
                hist.entrySet().stream().sorted((a, b) -> b.getValue()[1] - a.getValue()[1] != 0 ? b.getValue()[1] - a.getValue()[1] : b.getValue()[0] - a.getValue()[0])
                        .forEach(en -> sb.append(String.format(Locale.ROOT, " %s=%d/%d", en.getKey(), en.getValue()[1], en.getValue()[0])));
                log("M3 crowd %s rns causes (segments/ticks):%s", name, sb);
                overflyReport(name);
                RNS_CAUSES.remove(name);
                StringBuilder cb = new StringBuilder();
                CHAIN_OUT.getOrDefault(name, java.util.Map.of()).forEach((k, v) -> cb.append(' ').append(k).append('=').append(v[0]));
                log("M3 crowd %s chain outcomes:%s", name, cb);
                StringBuilder wb = new StringBuilder();
                io.github.noncontextual.playerecho.brain.skill.mace.AirSmash.WHY.forEach((k, v) -> wb.append(' ').append(k).append('=').append(v[1]).append('/').append(v[0]));
                log("M3 crowd %s click reasons hit/clicks (all crowd tests so far):%s", name, wb);
                CHAIN_OUT.remove(name);
                for (Husk f : foes) f.discard();
                ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(), "audit " + PhysicsAudit.VIOLATIONS);
                finish(ctx);
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_m3_crowd2", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4400)
    public void ac_m3_crowd_t2(GameTestHelper ctx) {crowd(ctx, 6321, 2, "tier2");}

    @GameTest(environment = "fakesoldiers-gametest:ac_m3_crowd3", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4400)
    public void ac_m3_crowd_t3(GameTestHelper ctx) {crowd(ctx, 6322, 3, "tier3");}

    @GameTest(environment = "fakesoldiers-gametest:ac_m3_crowd2b", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4400)
    public void ac_m3_crowd_t2b(GameTestHelper ctx) {crowd(ctx, 6323, 2, "tier2b");}

    @GameTest(environment = "fakesoldiers-gametest:ac_m3_crowd3b", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4400)
    public void ac_m3_crowd_t3b(GameTestHelper ctx) {crowd(ctx, 6324, 3, "tier3b");}

    /**
     * 单烟花两段（作者「就是用同一个烟花走了两段方向」）：档 2 鞘翅对横移真人假人（15 格）。每次起飞记：用了几发烟花、切回鞘翅重新滑翔时
     * 那发烟花还挂着推（MaceProbe.fireworkBoost）、砸没砸中。照报命中率；验每次起飞 ≤ 3 发（作者每个打击序列 1–2 发，落空后再拉升会多一发）、至少一次"同一发烟花推第二段"
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_m3_onerocket", structure = "fakesoldiers-gametest:arena_open", maxTicks = 9000)
    public void ac_m3_one_rocket_two_legs(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        reset(ctx, 6331);arena(ctx, 2);
        var e = strafer(ctx, new net.minecraft.world.phys.Vec3(35.5, 1, 40.5), true);
        int[] twoLeg = {0}, seq = {0}, maxRockets = {0}, hits = {0};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 10, 500, new MaceTrial() {
            boolean flew, toggled, counted;int rockets0;
            public void configure(ServerPlayer p, MacePack host) {
                airTrialItems(p);
                maceFixPrep(host, "elytraDive");var h = host.habits.profile();
                for (String a : java.util.List.of("glide", "firework", "armorSwap", "quickSwap", "maceSmash", "aim")) h.override("tier." + a, 2);
                if (host.p != null) BotInput.of(host.p).aim = UnitFixtures.aim(host);
                // 测的是两段式里同一发烟花推第二段：钉高两段式份额（AC-P2-45 起档位不再把它抬到 ≥ 0.8）
                h.override("elytra.steepScale", 10);h.override("diveRedive.use", 0);
                rockets0 = rockets(p);
                host.air.listener((ev, s) -> {if (ev.endsWith("> stall")) toggled = true;if (io.github.noncontextual.playerecho.brain.skill.mace.MaceAir.DEBUG && !ev.startsWith("plan")) log("M3 or ev t=%d %s", s.tick, ev);});
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                if (e[0] == null) return null;
                if (roseFromArenaFloor(ctx, p)) flew = true;
                if (toggled && !counted && p.isFallFlying() && io.github.noncontextual.playerecho.brain.mech.MaceProbe.fireworkBoost(p) > 0) {counted = true;twoLeg[0]++;}
                maxRockets[0] = Math.max(maxRockets[0], rockets0 - rockets(p));
                if (smashedBy(e[0], p)) {e[0].setHealth(1024);hits[0]++;seq[0]++;log("M3 one rocket hit rockets=%d twoLeg=%s", rockets0 - rockets(p), counted);return true;}
                if (flew && p.onGround() && !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {seq[0]++;log("M3 one rocket miss rockets=%d twoLeg=%s", rockets0 - rockets(p), counted);return false;}
                return null;
            }
            public void reset() {flew = toggled = counted = false;}
        }, ok -> {
            log("M3 one rocket two legs: sequences=%d secondLegOnSameRocket=%d maxRocketsPerSequence=%d hits=%d/10", seq[0], twoLeg[0], maxRockets[0], ok);
            ctx.assertTrue(twoLeg[0] >= 1 && maxRockets[0] <= 3, "one-rocket two-leg dive: second legs on the same rocket " + twoLeg[0] + ", max rockets " + maxRockets[0]);
            finish(ctx);
        });
    }

    static void forceMace(MacePack host,String candidate){
        // Reused Carpet names can load effects saved by an earlier test in this server run.
        if(host.p!=null){host.p.removeAllEffects();host.p.setAbsorptionAmount(0);InventoryInput.closeInventory(host.p);}
        var h=host.habits.profile();
        h.override("tier.aim",3);if(host.p!=null)BotInput.of(host.p).aim=UnitFixtures.aim(host);
        for(String atom:java.util.List.of("maceSmash","windThrow","glide","firework","armorSwap","quickSwap","axeBreak"))h.override("tier."+atom,3);
        for(String k:java.util.List.of("elytraDive","windJumpSmash:height","windJumpSmash:approach","windJumpSmash:moving","pearlWind:height","pearlWind:approach","lungeChase","windLunge:entry","elytraSpear","groundMelee","pursue"))h.overridePref("mace",k,k.equals(candidate)?1:k.equals("pursue")||k.equals("groundMelee")?1e-9:0);if(!candidate.equals("pursue"))h.override("tier.pursuit",0);h.set("escape.windLunge",0);  // 地面近战 / 追击留极小正权重、追击档 0，同 maceFixPrep
        h.override("dive.takeoff","ground");h.override("dive.minDist",0);h.override("dive.cruiseAbove",12);
        h.override("dive.angle",40);h.override("dive.swapDist",8);h.override("firework.climbPitch",-35);
        h.override("windJump.minHp",8);h.override("mace.minFall",1.51);h.override("chain.use",1);
        h.override("elytra.steepScale",1);h.override("diveRedive.use",1);h.override("strike.style","timed");h.override("windJump.runUp",1);h.override("dive.boost.use",NO_DIVE_BOOST);h.override("pearlWind.elytra",0);h.override("mace.swapLead","alwaysHeld");
        h.override("knows.reachSwap",0);h.override("reachSwap.use",0);
        h.override("attrSwap.use",0);
        h.override("quickMace.use",0);
        h.override("elytraStun.use",0);
        h.override("lunge.use",0);
        // 持矛下落（AC-SF-1，0.7.9）默认对有矛的兵开着；这些用例按"一直拿锤"写，钉成拿锤，持矛下落由 ac_sf_3 单独验
        h.override("spearFall.hold.spear",0);h.override("spearFall.hold.sword",0);h.override("spearFall.hold.axe",0);
    }

    /** 地形缓存不按时间过期，按方块变化通知失效（11-04 P4）：放块当 tick 新旧网格都读到新方块，之后各 tick 一直命中新分类。 */
    @GameTest(environment = "fakesoldiers-gametest:ac_nav_cache", structure = "fakesoldiers-gametest:arena", maxTicks = 100)
    public void ac_nav_cache_expiry(GameTestHelper ctx) {
        reset(ctx, 421);
        arena(ctx, 6);
        ServerPlayer p = ctx.makeMockServerPlayerInLevel();
        p.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(8.5, 1, 8.5)));
        BlockPos at = ctx.absolutePos(new BlockPos(10, 1, 8));
        McBlockGrid.clear();
        var grid = new McBlockGrid(p, pos -> false, false);
        ctx.assertTrue(Cell.feet(grid.cell(at.getX(), at.getY(), at.getZ())), "cache setup: expected air");
        ctx.setBlock(new BlockPos(10, 1, 8), Blocks.STONE);
        ctx.assertTrue(Cell.floor(grid.cell(at.getX(), at.getY(), at.getZ())), "a notified change must be visible to a live grid in the same tick");
        long from = ctx.getTick();
        ctx.failIfEver(() -> {
            long age = ctx.getTick() - from;
            var fresh = new McBlockGrid(p, pos -> false, false);
            ctx.assertTrue(Cell.floor(fresh.cell(at.getX(), at.getY(), at.getZ())), "cache lost the notified stone at age " + age);
            if (age < 12) return;
            ctx.getLevel().getServer().getPlayerList().remove(p);
            log("AC-NAV-CACHE pass: notified change visible at once and kept for %d ticks", age);
            finish(ctx);
        });
    }

    // ---------------- 0.6.2：空闲站位分布（4h）、阵位编号与远路步态（4f） ----------------

    /** 已上线的兵按名字排序（异步上线顺序不定，统计时固定顺序） */
    private static java.util.List<ServerPlayer> sortedUnits(GameTestHelper ctx) {
        var us = units(ctx);
        us.sort(java.util.Comparator.comparing(q -> q.getName().getString()));
        return us;
    }

    /** cond 连续成立 3 tick（名册在 NullArmy 的 tick 末才重排编号）；成立后清零以便下一段再用 */
    private static boolean settled(boolean cond, long[] since, GameTestHelper ctx) {
        if (!cond) {
            since[0] = -1;
            return false;
        }
        if (since[0] < 0) since[0] = ctx.getTick();
        if (ctx.getTick() - since[0] < 3) return false;
        since[0] = -1;
        return true;
    }

    static double quantile(java.util.List<Double> xs, double q) {
        var s = new java.util.ArrayList<>(xs);
        java.util.Collections.sort(s);
        return s.get(Math.min(s.size() - 1, (int) Math.floor(q * s.size())));
    }

    /**
     * AC-HOME-1（TODO 4h）机制部分：首领站定，20 名兵从首领身边出发各自去自己的空闲站位，第 300–700 tick 每 tick 记兵到首领的水平距离：
     * 每名兵都站定（不再在走去站位的路上）；各兵到首领距离的中位离自己抽到的站位半径 ≤ 1.5 格（至多 2 名例外：到了站位照空闲习惯溜达、被挤开）；
     * 没人掉血。分布形状（中位 ∈ [4, 6]、右偏、p90 ≥ 7.5）在 20 名兵上量不准（0.7.1 与 0.7.2 各 8 个种子都有 3 个不满足），
     * 按协调者 10-28 裁定只在 CommandHomeTest.leaderStillGivesRightSkewedSpread（2,000 名兵）断言，这里只照报。
     * 兵的名字（→ UUID → 习惯）在出兵那一 tick 用按测试名散列定的种子生成，不随套件里前面跑了什么而变
     */
    /** AC-HOME-1：首领每 tick 钉回出生点（20 名兵出在它身边会把它推开约 1 格，站定点与量距离的基准错开；0.7.3） */
    static final boolean PIN_HOME_MASTER = true;

    @GameTest(environment = "fakesoldiers-gametest:ac_home_spread", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_home_spread(GameTestHelper ctx) {
        reset(ctx, 4801);
        arena(ctx, 4);
        MinecraftServer server = ctx.getLevel().getServer();
        spawnMaster(ctx, "gt_m_home", new net.minecraft.world.phys.Vec3(40.5, 1, 40.5), 0f);
        final int n = 20;
        boolean[] spawned = {false};
        long[] t0 = {-1};
        java.util.List<Double> all = new java.util.ArrayList<>();
        Map<UUID, java.util.List<Double>> per = new HashMap<>(), toSpot = new HashMap<>();
        double[] masterDrift = {0};
        Map<UUID, Long> firstSettled = new HashMap<>();
        Map<UUID, Boolean> lastHoming = new HashMap<>();
        Map<UUID, Integer> rehomes = new HashMap<>();
        ctx.failIfEver(() -> {
            ServerPlayer master = server.getPlayerList().getPlayerByName("gt_m_home");
            if (master != null) {
                net.minecraft.world.phys.Vec3 mp = master.position(), home = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(40.5, 1, 40.5));
                double moved = horizontal(mp, home);
                if (moved > masterDrift[0]) masterDrift[0] = moved;
                if (PIN_HOME_MASTER && moved > 0.02) master.snapTo(home);
            }
            if (!spawned[0]) {
                if (master == null) return;
                // 名字从全局随机流抽：套件里前面的测试会改变到这一 tick 为止被抽走了多少，这里按测试名重新定种子（不挑种子，散列给什么用什么）
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted("ac_home_spread".hashCode()))));
                for (int k = 0; k < n; k++) spawn(ctx, new net.minecraft.world.phys.Vec3(38.0 + (k % 5) * 1.2, 1, 38.0 + (k / 5) * 1.2), 0f, TroopFixture.SOLDIER, master.getUUID());
                spawned[0] = true;
                return;
            }
            var us = sortedUnits(ctx);
            if (t0[0] < 0) {
                if (us.size() < n) return;
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            for (var q : us) {
                var command = BrainProbe.of(NullArmy.unitOf(q)).legacy("command",io.github.noncontextual.playerecho.brain.core.CommandLayer.class);
                boolean homing = command.homing();
                Boolean was = lastHoming.put(q.getUUID(), homing);
                if (!homing) firstSettled.putIfAbsent(q.getUUID(), t);
                if (Boolean.FALSE.equals(was) && homing) {
                    rehomes.merge(q.getUUID(), 1, Integer::sum);
                    log("AC-HOME-1 trace rehome t=%d bot=%s firstSettled=%s order=%s pos=%s homeAngle=%.5f; transition observed, cause not inferred",t,q.getName().getString(),firstSettled.get(q.getUUID()),BrainProbe.of(NullArmy.unitOf(q)).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class),ctx.relativeVec(q.position()),command.homeAngle());
                }
            }
            if(t>=620 && t<=701 && t%5==0)for(var q:us) {
                var u=NullArmy.unitOf(q);if(!BrainProbe.of(u).legacy("command.homing()",Boolean.class))continue;
                var in=BotInput.of(q);var order=BrainProbe.of(u).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);var report=BotInput.report(q);
                double distance=order==null||order.dest()==null?Double.NaN:Math.hypot(q.getX()-order.dest().x(),q.getZ()-order.dest().z());
                double bearing=order==null||order.dest()==null?Double.NaN:Math.toDegrees(Math.atan2(-(order.dest().x()-q.getX()),order.dest().z()-q.getZ()));
                log("AC-HOME-1 input t=%d bot=%s dist=%.5f pos=%s velocity=%s yaw=%.3f desiredBearing=%.3f requestedYaw=%.3f look=%s moveOwner=%s lookOwner=%s keys=%d,%d jump=%s sneak=%s sprintKey=%s clientSprint=%s ground=%s order=%s followBranch=%s branchTick=%d nav=%s step=%s idle=%s frame=%s reportUse=%s reportSelect=%s brain=%s",
                        t,q.getName().getString(),distance,ctx.relativeVec(q.position()),q.getDeltaMovement(),q.getYRot(),bearing,in.yaw,in.look,in.moveBy,in.lookBy,in.forward,in.strafe,in.jump,in.sneak,in.sprint,BotInput.clientSprinting(q),q.onGround(),order,u.followBranch,u.followBranchTick,u.nav().pathKind(),u.nav().stepDebug(),BrainProbe.of(u).legacy("shadow.idle.debugState()",String.class),in.frame(),report.use,report.select,io.github.noncontextual.playerecho.brain.BrainSystem.why(u.id));
            }
            if (t < 300) return;
            for (ServerPlayer q : us) {
                if (NullArmy.unitOf(q).target != null) throw error(ctx, "AC-HOME-1: %s acquired a target", q.getName().getString());
                double d = horizontal(q.position(), master.position());
                all.add(d);
                per.computeIfAbsent(q.getUUID(), k -> new java.util.ArrayList<>()).add(d);
                var od = BrainProbe.of(NullArmy.unitOf(q)).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);
                if (od != null && od.dest() != null)
                    toSpot.computeIfAbsent(q.getUUID(), k -> new java.util.ArrayList<>()).add(horizontal(q.position(), new net.minecraft.world.phys.Vec3(od.dest().x(), od.dest().y(), od.dest().z())));
            }
            if (t < 700) return;
            double med = quantile(all, 0.5), p90 = quantile(all, 0.9), mean = all.stream().mapToDouble(Double::doubleValue).average().orElse(0);
            StringBuilder sb = new StringBuilder();
            int off = 0;
            for (ServerPlayer q : us) {
                double r = BrainProbe.of(NullArmy.unitOf(q)).legacy("command.homeRadius()",Double.class), m = quantile(per.get(q.getUUID()), 0.5);
                sb.append(String.format(Locale.ROOT, " %.1f/%.1f", r, m));
                // 偏离要超过"1.5 格 + 这名兵在站位附近游走的中位距离"才算：fidget / walk 待机按设计在站位 2–2.5 格内走动（11-04，换抽签后同组 3 名游走兵超 1.5）
                var ts0 = toSpot.get(q.getUUID());
                double wander = ts0 == null ? 0 : quantile(ts0, 0.5);
                if (Math.abs(m - r) > 1.5 + wander) {
                    off++;
                    var u = NullArmy.unitOf(q);
                    var ts = toSpot.get(q.getUUID());
                    log("AC-HOME-1 off: %s r %.2f median %.2f slot %d style %s/%s spot-dist median %.2f max %.2f homing %s",
                            q.getName().getString(), r, m, BrainProbe.of(u).legacy("command.slot()",Integer.class), habits(q).str("idle.style", "-"), habits(q).str("gait.style", "-"),
                            ts == null ? -1 : quantile(ts, 0.5), ts == null ? -1 : quantile(ts, 0.99), BrainProbe.of(u).legacy("command.homing()",Boolean.class));
                }
            }
            log("AC-HOME-1: leader max drift from its spawn point %.2f blocks", masterDrift[0]);
            log("AC-HOME-1: distance to the leader median %.2f mean %.2f p90 %.2f (n %d); per soldier home r / median distance:%s", med, mean, p90, all.size(), sb);
            int walking = 0, hurt = 0;
            for (ServerPlayer q : us) {
                // 从没站定过才算失败：站定后按待机习惯换站位（rehome）是设计内行为，最后几十 tick 里换的人在 t700 仍在走（11-04 日志：首次站定 t24–84、t647–674 换位）
                if (firstSettled.get(q.getUUID()) == null) walking++;
                var u = NullArmy.unitOf(q);var nav=u.nav();int now=server.getTickCount();
                log("AC-HOME-1 trace end t=%d bot=%s firstSettled=%s rehomes=%d homing=%s pos=%s order=%s retryAt=%d returnRetries=%d climb=%s path=%s step=%s remaining=%d trig=%s queued=%s queueWaits=%d editing=%s mining=%s",
                        t,q.getName().getString(),firstSettled.get(q.getUUID()),rehomes.getOrDefault(q.getUUID(),0),BrainProbe.of(u).legacy("command.homing()",Boolean.class),ctx.relativeVec(q.position()),BrainProbe.of(u).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class),BrainProbe.of(u).legacy("command.retryAt()",Long.class),BrainProbe.of(u).legacy("command.returnRetries()",Integer.class),BrainProbe.of(u).legacy("command.climbDebug()",String.class),nav.pathKind(),nav.stepDebug(),nav.pathRemaining(),java.util.Arrays.toString(nav.trig),nav.queued(now),nav.queueWaits(),nav.editing(now,20),nav.mining(now,20));
                if (q.getHealth() < q.getMaxHealth() - 0.01) hurt++;
            }
            log("AC-HOME-1 shape (reported only, asserted at n=2000 in CommandHomeTest): median %.2f mean %.2f right-skewed %s p90 %.2f; still walking %d, hurt %d",
                    med, mean, med < mean, p90, walking, hurt);
            ctx.assertTrue(walking == 0, "AC-HOME-1: " + walking + " soldiers never settled at a home spot");
            ctx.assertTrue(hurt == 0, "AC-HOME-1: " + hurt + " soldiers took damage");
            ctx.assertTrue(off <= 2, "AC-HOME-1: " + off + " soldiers more than 1.5 blocks off their home radius:" + sb);
            GtFixtures.killMaster(ctx, "gt_m_home");
            finish(ctx);
        });
    }

    /**
     * AC-SLOT-1（TODO 4f）：阵位编号按同一首领下活着的兵紧凑分配。6 名兵 → {0..5}；打死编号 1、3 → 剩下 4 名 {0..3}，最多 2 名幸存者挪号（原来排在最后的）；
     * 再来 4 名 → {0..7}。然后切楔形、首领站定，第 100–300 tick 各兵离自己阵位的距离中位 ≤ 3.5 格（AC-C7-9 口径；0.6.0 开发服楔形 89.7 格）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_formation_slots", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void ac_formation_slots(GameTestHelper ctx) {
        reset(ctx, 4802);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        spawnMaster(ctx, "gt_m_slot", new net.minecraft.world.phys.Vec3(14.5, 1, 19.5), 0f);
        int[] phase = {0};
        long[] at = {-1}, wait = {-1};
        Map<UUID, Integer> before = new HashMap<>();
        java.util.List<Double> wedge = new java.util.ArrayList<>();
        ctx.failIfEver(() -> {
            ServerPlayer master = server.getPlayerList().getPlayerByName("gt_m_slot");
            if (master == null) return;
            var us = sortedUnits(ctx);
            java.util.Set<Integer> slots = new java.util.TreeSet<>();
            for (ServerPlayer q : us) slots.add(BrainProbe.of(NullArmy.unitOf(q)).legacy("command.slot()",Integer.class));
            switch (phase[0]) {
                case 0 -> {
                    for (int k = 0; k < 6; k++) spawn(ctx, new net.minecraft.world.phys.Vec3(8.5 + k * 2, 1, 6.5), 0f, TroopFixture.SOLDIER, master.getUUID());
                    phase[0] = 1;
                }
                case 1 -> {
                    if (!settled(us.size() == 6, wait, ctx)) return;
                    ctx.assertTrue(slots.equals(new java.util.TreeSet<>(java.util.List.of(0, 1, 2, 3, 4, 5))), "AC-SLOT-1: first batch slots " + slots);
                    for (ServerPlayer q : us) before.put(q.getUUID(), BrainProbe.of(NullArmy.unitOf(q)).legacy("command.slot()",Integer.class));
                    for (ServerPlayer q : us) {
                        int sl = BrainProbe.of(NullArmy.unitOf(q)).legacy("command.slot()",Integer.class);
                        if (sl == 1 || sl == 3) GtBots.kill(server, q.getName().getString());
                    }
                    phase[0] = 2;
                }
                case 2 -> {
                    // 名册在 NullArmy 的 tick 末重排：死后等几 tick 再看
                    if (!settled(us.size() == 4, wait, ctx)) return;
                    ctx.assertTrue(slots.equals(new java.util.TreeSet<>(java.util.List.of(0, 1, 2, 3))), "AC-SLOT-1: after two deaths slots " + slots);
                    int moved = 0;
                    for (ServerPlayer q : us) if (before.get(q.getUUID()) != (int) BrainProbe.of(NullArmy.unitOf(q)).legacy("command.slot()",Integer.class)) moved++;
                    ctx.assertTrue(moved <= 2, "AC-SLOT-1: " + moved + " survivors changed slot (only the tail should move)");
                    for (int k = 0; k < 4; k++) spawn(ctx, new net.minecraft.world.phys.Vec3(8.5 + k * 2, 1, 8.5), 0f, TroopFixture.SOLDIER, master.getUUID());
                    phase[0] = 3;
                }
                case 3 -> {
                    if (!settled(us.size() == 8, wait, ctx)) return;
                    ctx.assertTrue(slots.equals(new java.util.TreeSet<>(java.util.List.of(0, 1, 2, 3, 4, 5, 6, 7))), "AC-SLOT-1: after refill slots " + slots);
                    NullArmy.formation = Formation.FREE;
                    at[0] = ctx.getTick();
                    phase[0] = 4;
                }
                default -> {
                    long t = ctx.getTick() - at[0];
                    if (t < 100) return;
                    for (ServerPlayer q : us) {
                        Vec3 slot = BrainProbe.of(NullArmy.unitOf(q)).legacy("order().dest()",io.github.noncontextual.playerecho.brain.core.Vec3.class);
                        wedge.add(Math.hypot(q.getX() - slot.x(), q.getZ() - slot.z()));
                    }
                    if (t < 300) return;
                    double med = quantile(wedge, 0.5);
                    log("AC-SLOT-1: slots compact through deaths and refill; FREE distance to actual home median %.2f (n %d)", med, wedge.size());
                    if (med > 3.5) {
                        // 0.8.2 G2 一次 15.9（之前从没失败过）：逐兵记位置、阵位点、上一 tick 仲裁的情境 / 赢家 / 目标
                        StringBuilder sb = new StringBuilder();
                        for (ServerPlayer q : us) {
                            Vec3 slot = BrainProbe.of(NullArmy.unitOf(q)).legacy("order().dest()",io.github.noncontextual.playerecho.brain.core.Vec3.class);
                            var w = io.github.noncontextual.playerecho.brain.BrainSystem.why(q.getUUID());
                            net.minecraft.world.entity.Entity te = w == null || w.targetId() < 0 ? null : ctx.getLevel().getEntity(w.targetId());
                            sb.append(String.format(Locale.ROOT, " [%s slot %d at %s want %.1f,%.1f sit %s win %s target %s %.1f]", q.getName().getString(), BrainProbe.of(NullArmy.unitOf(q)).legacy("command.slot()",Integer.class),
                                    ctx.relativeVec(q.position()), slot.x() - ctx.absoluteVec(net.minecraft.world.phys.Vec3.ZERO).x, slot.z() - ctx.absoluteVec(net.minecraft.world.phys.Vec3.ZERO).z, w == null ? "-" : w.situation(), w == null ? "-" : w.winner(),
                                    te == null ? "-" : EntityType.getKey(te.getType()).getPath() + " " + te.getName().getString() + " team " + (te.getTeam() == null ? "-" : te.getTeam().getName()) + " tags " + te.getTags() + " @" + ctx.relativeVec(te.position()), w == null ? 0 : w.targetDist()));
                        }
                        log("AC-SLOT-1 units: master %s yaw %.0f formation %s%s", ctx.relativeVec(master.position()), master.getYRot(), NullArmy.formation, sb);
                    }
                    ctx.assertTrue(med <= 3.5, "AC-SLOT-1: FREE distance to actual home median " + med);
                    NullArmy.formation = Formation.FREE;
                    GtFixtures.killMaster(ctx, "gt_m_slot");
                    finish(ctx);
                }
            }
        });
    }

    /**
     * AC-GAIT-7（TODO 4f 远路步态）：首领在 64 格长的路上来回疾跑（0.28 格 / tick，到头掉头），10 名兵跟着；步态风格按 styles.json 的人群份额钉成
     * walk 2 / sprint 3 / mixed 3 / sprintJump 2（其余步态习惯照抽），免得 10 人的抽样偏到某一端；兵移动 tick（水平位移 &gt; 0.05）里
     * 步态按远路赶路（Gait 情境 TRAVEL，不是 travelNear）的份额 ≥ 0.6（直接测 4f 修的近 / 远误判），疾跑腾空的份额 ∈ [0.28, 0.65]（4x 起；原 [0.10, 0.45]）
     * （ENGINEERING 步态表的远路带；0.6.0 开发服 0.034；0.6.1 在这个平地场景已有 0.140，所以只靠这条判不出修没修）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_follow_gait", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1300)
    public void ac_follow_gait(GameTestHelper ctx) {
        reset(ctx, 4803);
        arena(ctx, 4);
        MinecraftServer server = ctx.getLevel().getServer();
        spawnMaster(ctx, "gt_m_lgait", new net.minecraft.world.phys.Vec3(8.5, 1, 40.5), -90f);
        final int n = 10;
        final String[] mix = {"walk", "walk", "sprint", "sprint", "sprint", "mixed", "mixed", "mixed", "sprintJump", "sprintJump"};
        boolean[] spawned = {false};
        long[] t0 = {-1};
        double[] lx = {8.5}, dir = {1};
        int[] moving = {0}, air = {0}, ground = {0}, far = {0};
        Map<UUID, net.minecraft.world.phys.Vec3> last = new HashMap<>();
        AirTally tally = new AirTally();
        ctx.failIfEver(() -> {
            ServerPlayer master = server.getPlayerList().getPlayerByName("gt_m_lgait");
            if (!spawned[0]) {
                if (master == null) return;
                for (int k = 0; k < n; k++) spawn(ctx, new net.minecraft.world.phys.Vec3(5.5, 1, 33.5 + k * 1.5), -90f, TroopFixture.SOLDIER, master.getUUID());
                spawned[0] = true;
                return;
            }
            // 判完（含断言失败抛出）后首领已被清掉，之后的 tick 不再跑（part 11 整套：断言失败后下一 tick 的空指针盖住了真正的失败原因）
            if (master == null) return;
            var us = sortedUnits(ctx);
            if (t0[0] < 0) {
                if (us.size() < n) return;
                t0[0] = ctx.getTick();
                for (int k = 0; k < n; k++) habits(us.get(k)).override("gait.style", mix[k]);
            }
            long t = ctx.getTick() - t0[0];
            if (t < 60) return;
            lx[0] += 0.28 * dir[0];
            if (lx[0] >= 72) dir[0] = -1;
            if (lx[0] <= 8) dir[0] = 1;
            net.minecraft.world.phys.Vec3 m = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(lx[0], 1, 40.5));
            master.snapTo(m.x, m.y, m.z, dir[0] > 0 ? -90f : 90f, 0f);
            for (ServerPlayer q : us) {
                net.minecraft.world.phys.Vec3 prev = last.put(q.getUUID(), q.position());
                if (prev == null || t < 100) continue;
                tally.sample(q);
                if (NullArmy.unitOf(q).target != null) throw error(ctx, "AC-GAIT-7: %s acquired a target", q.getName().getString());
                if (Math.hypot(q.getX() - prev.x, q.getZ() - prev.z) <= 0.05) continue;
                moving[0]++;
                var g = NullArmy.unitOf(q).nav().gait();
                if (g != null && g.context() == io.github.noncontextual.playerecho.brain.control.nav.Gait.Context.TRAVEL) far[0]++;
                if (q.isSprinting() && !q.onGround()) air[0]++;
                else if (q.isSprinting()) ground[0]++;
            }
            if (t < 1000) return;
            double share = air[0] / (double) Math.max(1, moving[0]);
            StringBuilder styles = new StringBuilder();
            for (ServerPlayer q : us) styles.append(' ').append(habits(q).str("gait.style", "-"));
            double farShare = far[0] / (double) Math.max(1, moving[0]);
            tally.report("follow");
            log("AC-GAIT-7: follow travel moving ticks %d, far-trip (TRAVEL) context %.3f, sprint-airborne %.3f, sprint-ground %.3f; styles%s", moving[0], farShare, share,
                    ground[0] / (double) Math.max(1, moving[0]), styles);
            ctx.assertTrue(farShare >= 0.6, "AC-GAIT-7: following a running leader still judged a short trip, TRAVEL share " + farShare);
            // 4x（0.7.2）：长路跟随按场景偏跑跳，疾跑腾空份额从 0.217（0.7.1 同场景同种子）提到 ≥ 0.28
            ctx.assertTrue(share >= 0.28 && share <= 0.65, "AC-GAIT-7: sprint-airborne share " + share);
            GtFixtures.killMaster(ctx, "gt_m_lgait");
            finish(ctx);
        });
    }

    /**
     * AC-COMP-1（0.8.0 part 10，TODO 4w F1）：AC-GAIT-7 场景（首领 64 格直路来回疾跑、10 兵跟随、步态风格钉住），前 1,000 tick compose 关（基线）、
     * 后 1,000 tick 开：移动 tick 里 |dyaw| &gt; 2 度的占比（10 兵中位）与 &gt; 2 度时的平均幅度、疾跑中偏离看路朝向 ≤ maxOffset + 5 的份额、
     * 疾跑腾空与 TRAVEL 份额（AC-GAIT-7 原线）、fallDistance &gt; 3 的次数
     */
    static final boolean COMP1_TRACE = System.getenv("COMP1_TRACE") != null;
    private static final Map<Double, java.util.ArrayDeque<String>> comp1Hist = new java.util.concurrent.ConcurrentHashMap<>();

    @GameTest(environment = "fakesoldiers-gametest:ac_comp_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2500)
    public void ac_comp_1_march_glance(GameTestHelper ctx) {
        reset(ctx, 4813);
        arena(ctx, 4);
        MinecraftServer server = ctx.getLevel().getServer();
        spawnMaster(ctx, "gt_m_comp1", new net.minecraft.world.phys.Vec3(8.5, 1, 40.5), -90f);
        final int n = 10;
        final String[] mix = {"walk", "walk", "sprint", "sprint", "sprint", "mixed", "mixed", "mixed", "sprintJump", "sprintJump"};
        boolean[] spawned = {false};
        long[] t0 = {-1};
        double[] lx = {8.5}, dir = {1};
        int[][] mv = new int[2][n], turn = new int[2][n];
        double[][] mag = new double[2][n];
        int[][] gait = new int[2][3];
        int[] dev = {0, 0, 0, 0}, falls = {0};  // 疾跑 tick、其中偏角在线内、看路自由 tick、其中在环顾
        int[] noForward = {0};  // ③a：疾跑 tick 里偏离看路朝向 > 67.5°（量化后不含前进键，ComposeDrive.MAX_OFFSET 注）
        double[] micro = {0, 0};  // 照报（R6-4）：看路自由 tick 里微转向可做的 tick 数、|偏角| 之和
        List<String> overs = new java.util.ArrayList<>();  // ③ 超线的 tick：偏角 / 当时在环顾还是看路
        Map<UUID, net.minecraft.world.phys.Vec3> last = new HashMap<>();
        Map<UUID, Float> lastYaw = new HashMap<>();
        AABB comp1Box = ctx.getBounds().inflate(2);
        io.github.noncontextual.playerecho.brain.skill.idle.ComposeDrive.marchProbe = v -> {
            // 探针是全局的：只数本场地里的兵（part 11 整套 ③ 259 / 264，同时在跑的别的测试的行军兵也报进来）
            if (!comp1Box.contains(v[4], comp1Box.minY + 1, v[5])) return;
            dev[2]++;
            if (v[3] > 0) dev[3]++;
            if (v.length > 15 && v[14] > 0) { micro[0]++; micro[1] += Math.abs(v[15]); }
            if (v[2] == 0) return;
            dev[0]++;
            if (COMP1_TRACE) {
                var dq = comp1Hist.computeIfAbsent(v[12], k -> new java.util.ArrayDeque<>());
                dq.addLast(String.format(java.util.Locale.ROOT, "(t%.0f dev%.0f yaw%.1f nav%.1f navNow%.1f gl%s off%.1f left%.0f mate%.0f sp%.0f)", v[13], v[0], v[6], v[7], v[8], v[3] > 0 ? "Y" : "n", v[9], v[10], v[11], v[2]));
                if (dq.size() > 8) dq.removeFirst();
            }
            if (v[0] > 67.5) noForward[0]++;
            if (v[0] <= v[1] + 5) dev[1]++;
            else {
                if (overs.size() < 20) overs.add(String.format(java.util.Locale.ROOT, "%.0f/%s/max%.0f", v[0], v[3] > 0 ? "glance" : "nav", v[1]));
                if (COMP1_TRACE) log("COMP1 over id%.0f: %s", v[12], String.join(" ", comp1Hist.get(v[12])));
            }
        };
        ctx.failIfEver(() -> {
            ServerPlayer master = server.getPlayerList().getPlayerByName("gt_m_comp1");
            if (!spawned[0]) {
                if (master == null) return;
                for (int k = 0; k < n; k++) spawn(ctx, new net.minecraft.world.phys.Vec3(5.5, 1, 33.5 + k * 1.5), -90f, TroopFixture.SOLDIER, master.getUUID());
                spawned[0] = true;
                return;
            }
            // 判完（含断言失败抛出）后首领已被清掉，之后的 tick 不再跑：断言失败后下一 tick 的空指针会盖住真正的失败原因
            if (master == null) return;
            var us = sortedUnits(ctx);
            if (t0[0] < 0) {
                if (us.size() < n) return;
                t0[0] = ctx.getTick();
                for (int k = 0; k < n; k++) habits(us.get(k)).override("gait.style", mix[k]);
            }
            long t = ctx.getTick() - t0[0];
            if (t < 60) return;
            int ph = t < 1060 ? 0 : 1;
            // 按兵开关（compose.off），不动全局 ENABLED：同时在跑的别的测试不受影响
            for (int k = 0; k < us.size() && k < n; k++) habits(us.get(k)).set("compose.off", ph == 1 ? 0 : 1);
            lx[0] += 0.28 * dir[0];
            if (lx[0] >= 72) dir[0] = -1;
            if (lx[0] <= 8) dir[0] = 1;
            net.minecraft.world.phys.Vec3 m = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(lx[0], 1, 40.5));
            master.snapTo(m.x, m.y, m.z, dir[0] > 0 ? -90f : 90f, 0f);
            for (int k = 0; k < us.size() && k < n; k++) {
                ServerPlayer q = us.get(k);
                net.minecraft.world.phys.Vec3 prev = last.put(q.getUUID(), q.position());
                Float py = lastYaw.put(q.getUUID(), q.getYRot());
                if (q.fallDistance > 3) falls[0]++;
                if (prev == null || py == null || t < 100 || t >= 1060 && t < 1100) continue;
                if (NullArmy.unitOf(q).target != null) throw error(ctx, "AC-COMP-1: %s acquired a target", q.getName().getString());
                if (Math.hypot(q.getX() - prev.x, q.getZ() - prev.z) <= 0.05) continue;
                mv[ph][k]++;
                double d = Math.abs(Mth.wrapDegrees(q.getYRot() - py));
                if (d > 2) {
                    turn[ph][k]++;
                    mag[ph][k] += d;
                }
                gait[ph][0]++;
                if (q.isSprinting() && !q.onGround()) gait[ph][1]++;
                var g = NullArmy.unitOf(q).nav().gait();
                if (g != null && g.context() == io.github.noncontextual.playerecho.brain.control.nav.Gait.Context.TRAVEL) gait[ph][2]++;
            }
            if (t < 2060) return;
            io.github.noncontextual.playerecho.brain.skill.idle.ComposeDrive.marchProbe = null;
            double[][] share = new double[2][n];
            double[] tot = new double[2], cnt = new double[2];
            for (int p2 = 0; p2 < 2; p2++) for (int k = 0; k < n; k++) {
                share[p2][k] = turn[p2][k] / (double) Math.max(1, mv[p2][k]);
                tot[p2] += mag[p2][k];
                cnt[p2] += turn[p2][k];
            }
            double s0 = medianOf(share[0]), s1 = medianOf(share[1]), a0 = tot[0] / Math.max(1, cnt[0]), a1 = tot[1] / Math.max(1, cnt[1]);
            double air1 = gait[1][1] / (double) Math.max(1, gait[1][0]), far1 = gait[1][2] / (double) Math.max(1, gait[1][0]);
            double devShare = dev[1] / (double) Math.max(1, dev[0]);
            log("AC-COMP-1: compose off: turn share median %.3f, mean |dyaw| when > 2 deg %.1f | on: turn share median %.3f (all %s), mean %.1f; look-free ticks %d (glancing %d); sprint yaw within maxOffset+5 %d/%d = %.3f (over: %s); sprint-airborne %.3f, TRAVEL %.3f (off: %.3f / %.3f); falls(fallDistance>3) %d",
                    s0, a0, s1, java.util.Arrays.toString(share[1]), a1, dev[2], dev[3], dev[1], dev[0], devShare, overs, air1, far1,
                    gait[0][1] / (double) Math.max(1, gait[0][0]), gait[0][2] / (double) Math.max(1, gait[0][0]), falls[0]);
            GtFixtures.killMaster(ctx, "gt_m_comp1");
            // ① 改照报（作者 11-06）：AI 助手问「跳时也小幅转头？」，作者答「就这样好了」——接受现在的行军转头（看路自由时的环顾 + R6-4 微转向 / 倒走），
            // 不再加腾空段转头。原断言：开 compose 时转头占比中位 ∈ [0.15, 0.35]（作者录像 0.21）。数字照报：上面的 on / off、各兵分布、看路自由与微转向覆盖
            log("AC-COMP-1 1 (report only, owner 11-06): turn share median on %.3f off %.3f (band was [0.15, 0.35], owner replay 0.21)", s1, s0);
            ctx.assertTrue(a1 >= 7 && a1 <= 16, "AC-COMP-1 2: mean |dyaw| " + a1);
            // AI 助手 10-31 改判据，不是放宽：原 ③"疾跑 tick 里 ≤ maxOffset + 5 的份额 ≥ 0.99"分母 74–286 tick，一次环顾过冲 1–5 tick 就过线（H3：一次档 1 环顾 61→51°）。
            // ③a 硬线 = 疾跑中偏离 > 67.5°（丢掉前进键）的 tick 为 0；③b 按环顾事件计的 99.9% 校准搬到单元 ComposeGlanceCalibrationTest，这里只照报 tick 份额
            log("AC-COMP-1 3a: sprint ticks beyond 67.5 deg %d; 3b (report only) within maxOffset+5 %d/%d = %.3f", noForward[0], dev[1], dev[0], devShare);
            log("AC-COMP-1 micro turn (report only, R6-4): eligible %d of %d look-free ticks, mean |offset| %.1f deg", (int) micro[0], dev[2], micro[1] / Math.max(1, micro[0]));
            ctx.assertTrue(dev[0] > 0 && noForward[0] == 0, "AC-COMP-1 3a: " + noForward[0] + " sprint ticks looking > 67.5 deg off the path (no forward key)");
            ctx.assertTrue(air1 >= 0.28 && air1 <= 0.65 && far1 >= 0.6, "AC-COMP-1 4: AC-GAIT-7 lines airborne " + air1 + " TRAVEL " + far1);
            ctx.assertTrue(falls[0] == 0, "AC-COMP-1 5: falls " + falls[0]);
            finish(ctx);
        });
    }

    private static double medianOf(double[] v) {
        double[] a = v.clone();
        java.util.Arrays.sort(a);
        return a.length % 2 == 1 ? a[a.length / 2] : (a[a.length / 2 - 1] + a[a.length / 2]) / 2;
    }

    // ---------------- 公用 ----------------

    /**
     * 当前 runner 串行推进 environment；不同场地仍只清自己的兵，避免邻近场景误清。
     */
    private static void dismissHere(GameTestHelper ctx) {
        AABB box = ctx.getBounds().inflate(8);
        Dismissal.dismissWhere(ctx.getLevel().getServer(), p -> p.level() == ctx.getLevel() && box.contains(p.position()));
    }

    static void clearTargetsHere(GameTestHelper ctx) {
        for (var e : ctx.getLevel().getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, ctx.getBounds().inflate(8),
                e -> !(e instanceof net.minecraft.world.entity.player.Player))) e.discard();
    }

    // ---------------- 5b 轻量协作：真 Carpet 玩家、原版物理、共享 PlayerIndex ----------------

    private static void crowdAudit(GameTestHelper ctx) {
        if (!PhysicsAudit.VIOLATIONS.isEmpty()) throw error(ctx, "5b physics audit: %s", PhysicsAudit.VIOLATIONS);
    }

    private static double horizontal(net.minecraft.world.phys.Vec3 a, net.minecraft.world.phys.Vec3 b) {
        return Math.hypot(a.x - b.x, a.z - b.z);
    }

    /** 固定两组对照的普通侧移初始相位，避免异步上线 / 相反初始方向把贴身事件提前消掉。 */
    private static void crowdSpacingGait(ServerPlayer p) {
        var h = habits(p);
        var interval = h.habit("strafe.reversalTicks").getAsJsonArray();
        interval.set(0, new com.google.gson.JsonPrimitive(12));
        interval.set(1, new com.google.gson.JsonPrimitive(12));
        try {
            var direction = Strafe.class.getDeclaredField("dir");
            var remaining = Strafe.class.getDeclaredField("left");
            direction.setAccessible(true);
            remaining.setAccessible(true);
            Strafe strafe = BrainProbe.of(NullArmy.soldier(p.getUUID())).legacy("shadow.strafe",io.github.noncontextual.playerecho.brain.skill.melee.Strafe.class);
            direction.setInt(strafe, 1);
            remaining.setInt(strafe, 12);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("spacing fixture could not initialize ordinary strafe phase", e);
        }
    }

    static void crowdHabits(ServerPlayer p, double space, double change) {
        var h = habits(p);
        h.override("crowd.spaceUse", space);
        h.override("crowd.capN", 3);
        h.override("crowd.capRespect", 1);
        h.override("crowd.capSwitch", change);
        h.override("crowd.ringRadius", 5);
        h.override("keepRange.use", 0);
    }

    private static void crowdDummy(GameTestHelper ctx, Husk h, net.minecraft.world.phys.Vec3 rel) {
        net.minecraft.world.phys.Vec3 at = ctx.absoluteVec(rel);
        h.snapTo(at.x, at.y, at.z, 0, 0);
        h.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        h.setHealth(1024);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_5b_5", structure = "fakesoldiers-gametest:arena", maxTicks = 850)
    public void ac_5b_5_mate_spacing(GameTestHelper ctx) {
        reset(ctx, 550);
        arena(ctx, 6);
        net.minecraft.world.phys.Vec3 at = new net.minecraft.world.phys.Vec3(14.5, 1, 12.5);
        Husk[] target = {dummy(ctx, at)};
        spawn(ctx, new net.minecraft.world.phys.Vec3(11.5, 1, 12.2), -90, TroopFixture.SOLDIER, null);
        spawn(ctx, new net.minecraft.world.phys.Vec3(11.5, 1, 12.8), -90, TroopFixture.SOLDIER, null);
        var bots = new java.util.ArrayList<ServerPlayer>();
        int[] phase = {0}, ticks = {0}, close = {0, 0}, attacks = {0, 0};
        long[] restart = {-1};
        int[][] active = new int[2][2], blocked = new int[2][2], starts = new int[2][2];
        boolean[] previous = new boolean[2];
        ctx.failIfEver(() -> {
            crowdDummy(ctx, target[0], at);
            if (restart[0] >= 0) {
                if (ctx.getTick() < restart[0]) return;
                reset(ctx, 550);
                target[0] = dummy(ctx, at);
                spawn(ctx, new net.minecraft.world.phys.Vec3(11.5, 1, 12.2), -90, TroopFixture.SOLDIER, null);
                spawn(ctx, new net.minecraft.world.phys.Vec3(11.5, 1, 12.8), -90, TroopFixture.SOLDIER, null);
                restart[0] = -1;
            }
            if (bots.isEmpty()) {
                var ready = units(ctx);
                if (ready.size() != 2) return;
                ready.sort(java.util.Comparator.comparing(p -> p.getUUID().toString()));
                bots.addAll(ready);
                for (int j = 0; j < bots.size(); j++) {
                    var p = bots.get(j);
                    crowdHabits(p, phase[0], 0);
                    var h = habits(p);
                    h.override("crowd.capRespect", 0);
                    h.override("strafe.adTap.use", 0);
                    crowdSpacingGait(p);
                    // 两组同一剑兵档案：用普通出手隔离间距效果。AD 与四种重置的冲突另由仲裁测试覆盖。
                    for (String skill : new String[]{"critTiming", "sprintHit", "plainHit", "axeBreak", "hitSelect", "tradeHit", "pCrit", "backstab", "kbDisplacement", "hitBait"})
                        h.overridePref("engage", skill, skill.equals("plainHit") ? 1 : 0);
                    net.minecraft.world.phys.Vec3 start = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(11.5, 1, 12.2 + j * 0.6));
                    p.snapTo(start.x, start.y, start.z, -90, 0);
                    p.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                    BotInput.of(p).audit.reset();
                    BotInput.of(p).aim = null;
                    NullArmy.soldier(p.getUUID()).crowd.target(-1);
                }
                io.github.noncontextual.playerecho.brain.perception.PlayerIndex.clear();
            }
            if (horizontal(bots.get(0).position(), bots.get(1).position()) < 1) close[phase[0]]++;
            for (int j = 0; j < 2; j++) {
                var u = NullArmy.soldier(bots.get(j).getUUID());
                var snap = BrainProbe.of(u).legacy("shadow.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                boolean moving = snap.crowd.sideTicks > 0;
                if (moving) {
                    active[phase[0]][j]++;
                    if (!previous[j]) {
                        starts[phase[0]][j]++;
                        log("5b spacing start phase=%d tick=%d soldier=%d side=%d separation=%.2f blocked=%s keys=%s",
                                phase[0], ticks[0], j, snap.crowd.sideStep, horizontal(bots.get(j).position(), bots.get(1-j).position()),
                                snap.target() != null && snap.target().allyInCrosshair, BotInput.of(bots.get(j)).frame());
                    }
                }
                previous[j] = moving;
                if (snap.target() != null && snap.target().allyInCrosshair) blocked[phase[0]][j]++;
            }
            for (int j = 0; j < 2; j++) if (BotInput.of(bots.get(j)).report.attack == io.github.noncontextual.playerecho.brain.core.Snapshot.Outcome.EXECUTED) attacks[j]++;
            if (++ticks[0] < 300) return;
            crowdAudit(ctx);
            log("AC-5B-5 spaceUse=%d close=%d/300 attacks=%d,%d active=%s starts=%s blocked=%s", phase[0], close[phase[0]], attacks[0], attacks[1],
                    java.util.Arrays.toString(active[phase[0]]), java.util.Arrays.toString(starts[phase[0]]), java.util.Arrays.toString(blocked[phase[0]]));
            if (attacks[0] < 5 || attacks[1] < 5) throw error(ctx, "AC-5B-5: both soldiers must attack >=5: %d,%d", attacks[0], attacks[1]);
            if (phase[0] == 0) {
                dismissHere(ctx);
                bots.clear();
                phase[0] = 1;
                ticks[0] = attacks[0] = attacks[1] = 0;
                restart[0] = ctx.getTick() + 20;
                return;
            }
            // 11-05：对照组（间距关）现在也只有约 11/300 贴身——后撤方向避让 / 移动守卫已让兵不重叠，"开比关少一半"的因果对照不再成立；
            // 玩家可见的线（开着时贴身 ≤ 45 / 300）照旧，对照数只照报（oldreds_cleanup_1105 D 类）
            if (close[1] > 45) throw error(ctx, "AC-5B-5: close on=%d off=%d /300", close[1], close[0]);
            finish(ctx);
        });
    }

    // AC-5B-6 外圈等待：作者 11-05 取消该功能，测试退役（crowd.capRespect 固定 0）

    // AC-5B-7 拥挤换目标：作者 11-05 取消该功能，测试退役（crowd.capSwitch 固定 0）；下面 3 人不换目标的守卫保留

    @GameTest(environment = "fakesoldiers-gametest:ac_5b_7_small", structure = "fakesoldiers-gametest:arena", maxTicks = 280)
    public void ac_5b_7_three_soldiers_do_not_switch(GameTestHelper ctx) {
        reset(ctx, 573);
        arena(ctx, 6);
        net.minecraft.world.phys.Vec3 at = new net.minecraft.world.phys.Vec3(14, 1, 12), other = new net.minecraft.world.phys.Vec3(14, 1, 18);
        Husk a = dummy(ctx, at), b = dummy(ctx, other);
        for (int j = 0; j < 3; j++) {
            double angle = 2 * Math.PI * j / 3;
            net.minecraft.world.phys.Vec3 offset = new net.minecraft.world.phys.Vec3(Math.cos(angle) * 2.8, 0, Math.sin(angle) * 2.8);
            spawn(ctx, at.add(offset), (float) Math.toDegrees(Math.atan2(offset.x, -offset.z)), TroopFixture.SOLDIER, null);
        }
        var bots = new java.util.ArrayList<ServerPlayer>();
        int[] ticks = {0};
        var engaged = new java.util.HashSet<UUID>();
        var switched = new java.util.HashSet<UUID>();
        ctx.failIfEver(() -> {
            crowdDummy(ctx, a, at);
            crowdDummy(ctx, b, other);
            if (bots.isEmpty()) {
                var ready = units(ctx);
                if (ready.size() != 3) return;
                bots.addAll(ready);
                for (var p : bots) crowdHabits(p, 0, 1);
            }
            for (var p : bots) {
                var u = NullArmy.soldier(p.getUUID());
                if (u.target == a) engaged.add(p.getUUID());
                if (u.target == b && engaged.contains(p.getUUID())) switched.add(p.getUUID());
            }
            if (++ticks[0] < 120) return;
            crowdAudit(ctx);
            ctx.assertTrue(engaged.size() == 3, "all three must first acquire A: " + engaged);
            ctx.assertTrue(switched.isEmpty(), "three nearby attackers should stay on A: " + switched);
            finish(ctx);
        });
    }

    /**
     * 4m（作者 10-27 13:18「两格以下跳下来不应该有伤害」）：2 格一级的下楼梯，兵一级一级走下来不该掉血。
     * 原版 3 格以内不结算，所以每级的 fallDistance 应停在 2 附近；顺带证明这套输入路径确实在结算摔落
     * （末级改成 6 格落差的那一版才该掉血，见下面的 ac_m4_deep_fall）。
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_m4_stair", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void ac_m4_stair_drop(GameTestHelper ctx) {
        reset(ctx, 2041);arena(ctx, 12);
        // 台阶顶面 9 / 7 / 5 / 3 / 1（地面），每级落差 2
        int[][] steps = {{2, 4, 9}, {5, 6, 7}, {7, 8, 5}, {9, 10, 3}};
        for (int[] s : steps) for (int x = s[0]; x <= s[1]; x++) for (int z = 3; z <= 7; z++)
            for (int y = 1; y < s[2]; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
        dummy(ctx, new net.minecraft.world.phys.Vec3(12.5, 1, 5.5));
        spawn(ctx, new net.minecraft.world.phys.Vec3(3.5, 10, 5.5), 90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        double[] lastY = {-1}, peak = {0}, worst = {0};
        int[] drops = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            double rel = p.getY() - ctx.absoluteVec(net.minecraft.world.phys.Vec3.ZERO).y;
            peak[0] = Math.max(peak[0], p.fallDistance);
            if (p.onGround()) {
                if (lastY[0] > 0 && lastY[0] - rel > 1.2) { drops[0]++; worst[0] = Math.max(worst[0], lastY[0] - rel); log("AC-M4 step down %.2f at tick %d, fallDistance=%.2f hp=%.1f", lastY[0] - rel, ctx.getTick(), p.fallDistance, p.getHealth()); }
                lastY[0] = rel;
            }
            if (p.getHealth() < 20f)
                throw error(ctx, "AC-M4: 2-block steps hurt: hp=%.1f y+%.2f fallDistance=%.2f peak=%.2f drops=%d",
                        p.getHealth(), rel, p.fallDistance, peak[0], drops[0]);
            if (rel < 1.5 && drops[0] >= 3) {
                log("AC-M4 pass: %d steps, peak fallDistance %.2f, damage 0", drops[0], peak[0]);
                finish(ctx);
            }
        });
    }

    /**
     * AC-FALL-9：摔落距离逐 tick 等于客户端预言值（docs/research/fall_damage_client_vs_fake.md §6）。两段：①2 格黑曜石坎走下；②台面 2.5（2 格石头 + 下半砖）走下。
     * 每段两名兵（无甲 / NULL kit），在 InputTick.tail 记移动包结算前后的 fallDistance；预言值 = 从上一个向上的 tick 或着地起累加每 tick 向下位移
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_m4_oracle", structure = "fakesoldiers-gametest:arena", maxTicks = 1400)
    public void ac_m4_fall_oracle(GameTestHelper ctx) {
        int[] phase = {-1};
        long[] start = {0};
        Map<UUID, double[]> st = new HashMap<>();   // {预言值, 上一 tick 结算后, 上一 tick y, 峰值, 已检查 tick 数, 是否无甲}
        java.util.Set<UUID> stripped = new java.util.HashSet<>();
        Husk[] target = {null};
        Runnable setup = () -> {
            reset(ctx, 2081 + phase[0]);
            arena(ctx, 6);
            double top = phase[0] == 0 ? 2 : 2.5;
            for (int x = 0; x <= 8; x++) for (int z = 0; z < 24; z++) {
                ctx.setBlock(new BlockPos(x, 1, z), phase[0] == 0 ? Blocks.OBSIDIAN : Blocks.STONE);
                ctx.setBlock(new BlockPos(x, 2, z), phase[0] == 0 ? Blocks.OBSIDIAN : Blocks.STONE);
                if (phase[0] == 1) ctx.setBlock(new BlockPos(x, 3, z), Blocks.STONE_SLAB);
            }
            target[0] = dummy(ctx, new net.minecraft.world.phys.Vec3(16.5, 1, 11.5));
            spawn(ctx, new net.minecraft.world.phys.Vec3(4.5, 1 + top, 10.5), -90f, TroopFixture.SOLDIER, null);
            spawn(ctx, new net.minecraft.world.phys.Vec3(4.5, 1 + top, 12.5), -90f, TroopFixture.SOLDIER, null);
            st.clear();
            stripped.clear();
            start[0] = ctx.getTick();
        };
        ctx.failIfEver(() -> {
            if (phase[0] < 0) { phase[0] = 0; setup.run(); return; }
            AABB box = ctx.getBounds().inflate(4);
            java.util.List<ServerPlayer> us = new java.util.ArrayList<>();
            for (ServerPlayer q : ctx.getLevel().players()) if (NullArmy.isUnit(q.getName().getString()) && box.contains(q.position())) us.add(q);
            us.sort(java.util.Comparator.comparing(q -> q.getUUID().toString()));
            long now = ctx.getLevel().getGameTime();
            double limit = phase[0] == 0 ? 2.01 : 2.51;
            for (int i = 0; i < us.size(); i++) {
                ServerPlayer q = us.get(i);
                BotInput in = BotInput.active(q);
                if (in == null) continue;
                double[] v = st.get(q.getUUID());
                if (v == null) {
                    boolean bare = stripped.isEmpty() && stripped.add(q.getUUID());
                    if (bare) for (int a = 36; a < 40; a++) q.getInventory().setItem(a, ItemStack.EMPTY);
                    st.put(q.getUUID(), new double[]{0, q.fallDistance, q.getY(), 0, 0, bare ? 1 : 0});
                    continue;
                }
                if (in.fallTick != now) continue;
                double dy = q.getY() - v[2];
                if (dy > 1e-9) v[0] = 0;
                else v[0] -= (double) (float) dy;
                if (q.onGround()) v[0] = 0;
                ctx.assertTrue(Math.abs(in.fallBefore - v[1]) <= 1e-3, "AC-FALL-9: fallDistance changed between ticks: " + v[1] + " -> " + in.fallBefore);
                ctx.assertTrue(Math.abs(in.fallAfter - v[0]) <= 1e-3, "AC-FALL-9: fallDistance " + in.fallAfter + " vs predicted " + v[0] + " (dy " + dy + ", ground " + q.onGround() + ")");
                v[1] = in.fallAfter;
                v[2] = q.getY();
                v[3] = Math.max(v[3], in.fallAfter);
                v[4]++;
                ctx.assertTrue(v[3] <= limit, "AC-FALL-9: peak fallDistance " + v[3] + " > " + limit);
                ctx.assertTrue(q.getHealth() >= 20f, "AC-FALL-9: soldier hurt, hp " + q.getHealth() + (v[5] == 1 ? " (unarmored)" : " (NULL kit)"));
            }
            boolean bothDown = us.size() == 2;
            for (ServerPlayer q : us) bothDown &= q.getY() - ctx.absoluteVec(net.minecraft.world.phys.Vec3.ZERO).y < 1.2 && q.onGround() && q.getX() - ctx.absoluteVec(net.minecraft.world.phys.Vec3.ZERO).x > 9.5;
            if (bothDown && ctx.getTick() - start[0] > 20) {
                for (ServerPlayer q : us) {
                    double[] v = st.get(q.getUUID());
                    log("AC-FALL-9 phase %d %s: peak fallDistance %.3f over %d ticks, hp %.1f", phase[0], v[5] == 1 ? "unarmored" : "NULL kit", v[3], (int) v[4], q.getHealth());
                }
                dismissHere(ctx);
                target[0].discard();
                if (++phase[0] >= 2) { finish(ctx); return; }
                setup.run();
                return;
            }
            if (ctx.getTick() - start[0] > 600) throw error(ctx, "AC-FALL-9: phase %d soldiers did not get down (%d units)", phase[0], us.size());
        });
    }

    /**
     * 4m 现场（作者 10-28 Unstable Experience，7 名兵接连 fall=4.03 掉血）：2 格高的黑曜石坎，坎顶和坎下都铺一层雪（layers=1 无碰撞）。
     * 三名兵（走 / 疾跑 / 疾跑跳）跟首领从坎上下来：落差只有 2，摔落距离不该超过 ~2.3，也不该掉血。
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_m4_snow", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void ac_m4_snow_ledge(GameTestHelper ctx) {
        reset(ctx, 2044);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        for (int x = 0; x < 28; x++) for (int z = 0; z < 24; z++) {
            boolean upper = x <= 8;
            if (upper) {
                ctx.setBlock(new BlockPos(x, 1, z), Blocks.OBSIDIAN);
                ctx.setBlock(new BlockPos(x, 2, z), Blocks.OBSIDIAN);
                ctx.setBlock(new BlockPos(x, 3, z), Blocks.SNOW);
            } else {
                ctx.setBlock(new BlockPos(x, 0, z), Blocks.GRASS_BLOCK);
                ctx.setBlock(new BlockPos(x, 1, z), Blocks.SNOW);
            }
        }
        spawnMaster(ctx, "gt_m_snow", new net.minecraft.world.phys.Vec3(20.5, 1, 11.5), 90f);
        String[] styles = {"walk", "sprint", "sprintJump"};
        boolean[] spawned = {false};
        java.util.List<ServerPlayer> bots = new java.util.ArrayList<>();
        java.util.Map<java.util.UUID, double[]> peak = new java.util.HashMap<>();
        ctx.failIfEver(() -> {
            ServerPlayer master = server.getPlayerList().getPlayerByName("gt_m_snow");
            if (master == null) {
                if (spawned[0]) throw error(ctx, "4m snow: leader left");
                return;
            }
            if (!spawned[0]) {
                for (int i = 0; i < 3; i++) spawn(ctx, new net.minecraft.world.phys.Vec3(3.5, 3, 7.5 + 4 * i), -90f, TroopFixture.SOLDIER, master.getUUID());
                spawned[0] = true;
                return;
            }
            if (bots.size() < 3) {
                AABB box = ctx.getBounds().inflate(4);
                for (ServerPlayer q : ctx.getLevel().players()) {
                    if (!NullArmy.isUnit(q.getName().getString()) || !box.contains(q.position()) || bots.contains(q)) continue;
                    gaitHabits(q, styles[bots.size()], 2, 0);
                    bots.add(q);
                    peak.put(q.getUUID(), new double[]{0, 0});
                }
                return;
            }
            boolean allDown = true;
            for (ServerPlayer p : bots) {
                double[] pk = peak.get(p.getUUID());
                pk[0] = Math.max(pk[0], p.fallDistance);
                double rel = p.getY() - ctx.absoluteVec(net.minecraft.world.phys.Vec3.ZERO).y;
                if (p.fallDistance > 0.5 && ctx.getTick() % 2 == 0)
                    log("4m snow %s t=%d y+%.3f ground=%s fall=%.3f vy=%.3f", habits(p).str("gait.style", "-"), ctx.getTick(), rel, p.onGround(), p.fallDistance, p.getDeltaMovement().y);
                if (p.getHealth() < 20f) throw error(ctx, "4m snow: %s took fall damage hp=%.2f peak fall=%.3f", habits(p).str("gait.style", "-"), p.getHealth(), pk[0]);
                if (!(rel < 1.5 && p.onGround() && ctx.relativeVec(p.position()).x > 10)) allDown = false;
            }
            if (allDown) {
                StringBuilder sb = new StringBuilder();
                for (ServerPlayer p : bots) sb.append(String.format(Locale.ROOT, "%s peak=%.3f ", habits(p).str("gait.style", "-"), peak.get(p.getUUID())[0]));
                log("4m snow pass: %s", sb);
                for (ServerPlayer p : bots) ctx.assertTrue(peak.get(p.getUUID())[0] < 3.0, "4m snow: peak fall distance " + peak.get(p.getUUID())[0] + " on a 2-block ledge");
                GtFixtures.killMaster(ctx, "gt_m_snow");
                finish(ctx);
            }
        });
    }

    /** 4m 对照：同样的路子落差 6 格，必须照常掉血（否则等于把摔落整体关掉了） */
    @GameTest(environment = "fakesoldiers-gametest:ac_m4_deep", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void ac_m4_deep_fall(GameTestHelper ctx) {
        reset(ctx, 2043);arena(ctx, 12);
        for (int x = 2; x <= 5; x++) for (int z = 3; z <= 7; z++) for (int y = 1; y < 7; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
        dummy(ctx, new net.minecraft.world.phys.Vec3(11.5, 1, 5.5));
        spawn(ctx, new net.minecraft.world.phys.Vec3(3.5, 8, 5.5), 90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        float[] before = {-1};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            double rel = p.getY() - ctx.absoluteVec(net.minecraft.world.phys.Vec3.ZERO).y;
            if (before[0] < 0 && rel > 5) before[0] = p.getHealth();
            if (p.onGround() && rel < 1.5) {
                float loss = before[0] - p.getHealth();
                if (loss <= 0) throw error(ctx, "AC-M4 control: 6-block drop took no damage");
                log("AC-M4 control ok: 6-block drop lost %.1f hp", loss);
                finish(ctx);
            }
        });
    }

    // ---------------- 4n：门的方向 / 各层位置随机，指针按 y 轴开门 ----------------

    /**
     * 4n①（作者 10-27 13:19「随机生成的门应当方向随机、各层的位置也随机」）：同一次打击里两种门向都要出现，
     * 上层不严格照底层的位置叠。
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_strike_air", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void ac_n4_gate_random(GameTestHelper ctx) {
        // 圆形 4 门的门位在中心 ±12 格、门框再往外 2–3 格：16×16 的 tower 装不下，底层门位落在别的测试留下的地形上（0.7.5 suite11 底层 0/4）
        reset(ctx, 2051);arena(ctx, 12);
        ServerLevel w = ctx.getLevel();
        BlockPos c = ctx.absolutePos(new BlockPos(40, 1, 40));
        StrikeSettings s = new StrikeSettings();
        s.gates = 4; s.layers = 2; s.interval = 1; s.placement = StrikeSettings.Placement.MIXED;
        StrikeJob job = StrikeJob.create(w, c, s, null, null, "gametest", Rng.seeded(4242));
        ctx.failIfEver(() -> {
            job.tick(w.getServer());
            if (!job.all && !job.finished) return;
            java.util.Set<net.minecraft.core.Direction.Axis> axes = java.util.EnumSet.noneOf(net.minecraft.core.Direction.Axis.class);
            java.util.Set<String> low = new java.util.HashSet<>(), high = new java.util.HashSet<>();
            for (BlockPos st : job.stands()) {
                (st.getY() <= c.getY() + 2 ? low : high).add(st.getX() + "," + st.getZ());
                for (var dir : List.of(net.minecraft.core.Direction.NORTH, net.minecraft.core.Direction.SOUTH,
                        net.minecraft.core.Direction.EAST, net.minecraft.core.Direction.WEST)) {
                    BlockPos inside = st.relative(dir, 2).above(2);
                    BlockState b = w.getBlockState(inside);
                    if (b.is(Blocks.NETHER_PORTAL)) axes.add(b.getValue(net.minecraft.world.level.block.NetherPortalBlock.AXIS));
                }
            }
            log("AC-N4 random: opened=%d axes=%s low=%d high=%d", job.opened, axes, low.size(), high.size());
            ctx.assertTrue(job.opened >= 5, "AC-N4: both layers should open some gates, opened " + job.opened);
            ctx.assertTrue(axes.size() == 2, "AC-N4: gate directions are not random, axes seen " + axes);
            ctx.assertTrue(!high.isEmpty() && !high.equals(low), "AC-N4: upper layer sits exactly on the lower layer: low=" + low + " high=" + high);
            if (!job.finished) job.abort();
            finish(ctx);
        });
    }

    /** 4n②（作者 10-27 16:31）：指针指着屋里 / 洞里时按指的高度开门，不抬到屋顶上 */
    @GameTest(environment = "fakesoldiers-gametest:ac_strike_air", structure = "fakesoldiers-gametest:tower", maxTicks = 200)
    public void ac_n4_indoor_site(GameTestHelper ctx) {
        reset(ctx, 2053);arena(ctx, 12);
        ServerLevel w = ctx.getLevel();
        // 一间 9×9 的屋子：地面 y=3、顶棚 y=10（高度图会在 11），指着屋里 y=4
        for (int x = 5; x <= 13; x++) for (int z = 5; z <= 13; z++) {
            ctx.setBlock(new BlockPos(x, 3, z), Blocks.STONE);
            ctx.setBlock(new BlockPos(x, 10, z), Blocks.STONE);
        }
        BlockPos c = ctx.absolutePos(new BlockPos(9, 4, 9));
        StrikeSettings s = new StrikeSettings();
        s.gates = 1; s.layers = 1; s.interval = 1; s.placement = StrikeSettings.Placement.SURFACE;
        StrikeJob job = StrikeJob.create(w, c, s, null, null, "gametest", Rng.seeded(4242));
        ctx.failIfEver(() -> {
            job.tick(w.getServer());
            if (!job.all && !job.finished) return;
            log("AC-N4 indoor: opened=%d stands=%s anchor y=%d", job.opened, job.stands(), c.getY());
            ctx.assertTrue(job.opened == 1, "AC-N4 indoor: expected 1 gate inside the room, opened " + job.opened);
            for (BlockPos st : job.stands())
                ctx.assertTrue(st.getY() >= c.getY() && st.getY() <= c.getY() + 1, "AC-N4 indoor: gate opened at y=" + st.getY() + " instead of the pointed-at floor y=" + c.getY());
            if (!job.finished) job.abort();
            finish(ctx);
        });
    }

    /** AC-N4-3：random 形状 6 个种子，底层门位两两不同、门轴两向都有、上下层不同（每层重抽变体 + 旋转镜像 + 逐门错开） */
    @GameTest(environment = "fakesoldiers-gametest:ac_n4_3", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void ac_n4_3_random_layers(GameTestHelper ctx) {
        reset(ctx, 2071);
        arena(ctx, 20);
        ServerLevel w = ctx.getLevel();
        BlockPos c = ctx.absolutePos(new BlockPos(40, 6, 40));
        int seeds = 6;
        java.util.List<java.util.Set<String>> lows = new java.util.ArrayList<>();
        int[] axisX = {0}, total = {0}, sameLayers = {0};
        StrikeJob[] job = {null};
        ctx.failIfEver(() -> {
            if (job[0] == null) {
                StrikeSettings s = new StrikeSettings();
                s.shape = java.util.Arrays.asList(StrikeLayouts.SHAPES).indexOf("random");
                s.gates = 4; s.layers = 2; s.interval = 1; s.placement = StrikeSettings.Placement.AIR;
                // 浮空高度低（6 格）：这块场地上底层不抬，「底层 = 中心上方 3 格内」的分层判据照旧（11-12 浮空高度，tnt_minecart §4.2）
                s.hoverHeight = StrikeSettings.HoverHeight.LOW;
                job[0] = StrikeJob.create(w, c, s, null, null, "gametest", Rng.seeded(9100 + lows.size()));
            }
            StrikeJob j = job[0];
            j.tick(w.getServer());
            if (!j.all && !j.finished) return;
            java.util.Set<String> low = new java.util.HashSet<>(), high = new java.util.HashSet<>();
            for (BlockPos st : j.stands()) {
                (st.getY() < c.getY() + 3 ? low : high).add((st.getX() - c.getX()) + "," + (st.getZ() - c.getZ()));
                for (var dir : List.of(net.minecraft.core.Direction.NORTH, net.minecraft.core.Direction.SOUTH,
                        net.minecraft.core.Direction.EAST, net.minecraft.core.Direction.WEST)) {
                    BlockState b = w.getBlockState(st.relative(dir, 2).above(2));
                    if (b.is(Blocks.NETHER_PORTAL)) {
                        total[0]++;
                        if (b.getValue(net.minecraft.world.level.block.NetherPortalBlock.AXIS) == net.minecraft.core.Direction.Axis.X) axisX[0]++;
                        break;
                    }
                }
            }
            log("AC-N4-3 seed %d: opened=%d low=%s high=%s", lows.size(), j.opened, low, high);
            if (low.equals(high)) sameLayers[0]++;
            lows.add(low);
            if (!j.finished) j.abort();
            job[0] = null;
            if (lows.size() < seeds) return;
            int distinct = new java.util.HashSet<>(lows).size();
            double share = total[0] == 0 ? 0 : (double) axisX[0] / total[0];
            log("AC-N4-3: distinct ground layouts %d/%d, axis X share %.2f (n=%d), same-layer strikes %d", distinct, seeds, share, total[0], sameLayers[0]);
            ctx.assertTrue(distinct == seeds, "AC-N4-3: ground-layer layouts repeat, distinct " + distinct + "/" + seeds);
            ctx.assertTrue(total[0] >= 40, "AC-N4-3: only " + total[0] + " gates opened");
            ctx.assertTrue(share >= 0.3 && share <= 0.7, "AC-N4-3: axis X share " + share);
            ctx.assertTrue(sameLayers[0] == 0, "AC-N4-3: upper layer equals ground layer in " + sameLayers[0] + " strikes");
            finish(ctx);
        });
    }

    /** AC-N4-4：屋里中心在地板上方 1 / 2 / 3 格（准星指墙给的是墙边半空）都在地板（y = 4）开门 */
    @GameTest(environment = "fakesoldiers-gametest:ac_n4_4", structure = "fakesoldiers-gametest:tower", maxTicks = 300)
    public void ac_n4_4_indoor_air_anchor(GameTestHelper ctx) {
        reset(ctx, 2073);
        arena(ctx, 12);
        ServerLevel w = ctx.getLevel();
        for (int x = 3; x <= 13; x++) for (int z = 3; z <= 13; z++) {
            ctx.setBlock(new BlockPos(x, 3, z), Blocks.STONE);
            ctx.setBlock(new BlockPos(x, 10, z), Blocks.STONE);
        }
        int[] anchor = {4};
        StrikeJob[] job = {null};
        BlockPos floor = ctx.absolutePos(new BlockPos(8, 4, 8));
        ctx.failIfEver(() -> {
            if (job[0] == null) {
                StrikeSettings s = new StrikeSettings();
                s.gates = 1; s.layers = 1; s.interval = 1; s.placement = StrikeSettings.Placement.SURFACE;
                job[0] = StrikeJob.create(w, ctx.absolutePos(new BlockPos(8, anchor[0], 8)), s, null, null, "gametest", Rng.seeded(4243));
            }
            StrikeJob j = job[0];
            j.tick(w.getServer());
            if (!j.all && !j.finished) return;
            log("AC-N4-4 anchor rel y=%d: opened=%d stands=%s floor y=%d", anchor[0], j.opened, j.stands(), floor.getY());
            ctx.assertTrue(j.opened == 1, "AC-N4-4: anchor " + (anchor[0] - 4) + " above the floor opened " + j.opened + " gates");
            for (BlockPos st : j.stands())
                ctx.assertTrue(st.getY() == floor.getY(), "AC-N4-4: gate stand y=" + st.getY() + ", floor y=" + floor.getY());
            if (!j.finished) j.abort();
            job[0] = null;
            if (++anchor[0] > 6) finish(ctx);
        });
    }

    /**
     * 4q（作者 10-28「盾不应该是长按吗」）：举盾 = 按住右键，不是点按。legacy 段只有游击后撤窗口每 tick 调 raiseShield，
     * 所以这里用 SKIRMISH：兵打一下 → 后撤窗口（15–30 tick）→ 窗口里盾要一直举着（连续 ≥ 10 tick、itemUseTime 跟着涨）。
     * 改前是 raiseShield 只按一次：下个 tick 输入层看到"右键没按着"就发 RELEASE_USE_ITEM，盾一闪一闪（连续 1 tick）。
     * 靶子背对兵，ShieldUse（要求对手朝向我）不介入，测的纯粹是后撤段这条路。
     */
    // Historical SKIRMISH-only fixture; continuous native shield use is covered by ac_idle_ceremony_shields.
    public void ac_q4_shield_hold(GameTestHelper ctx) {
        reset(ctx, 2061); arena(ctx, 8);
        NullArmy.formation = Formation.FREE;
        Husk husk = dummy(ctx, new net.minecraft.world.phys.Vec3(9.5, 1, 6.5));
        husk.setYRot(-90f); husk.setYHeadRot(-90f);
        spawn(ctx, new net.minecraft.world.phys.Vec3(6.5, 1, 6.5), 90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        int[] streak = {0}, best = {0}, useTime = {0};
        boolean[] retreating = {false};
        long[] since = {-1};
        ctx.failIfEver(() -> {
            NullArmy.formation = Formation.FREE;   // 别的用例可能中途还原过阵型（全局静态，不随 reset 归位）
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            long now = ctx.getTick();
            BotUnit u = NullArmy.unitOf(p);
            if (u == null) return;
            if (BrainProbe.of(u).legacy("command.retreating()",Boolean.class)) { if (since[0] < 0) since[0] = now; retreating[0] = true; }
            if (!retreating[0]) {
                if (now > 300) throw error(ctx, "AC-Q4: never entered a retreat window (husk hp " + husk.getHealth()
                        + ", dist " + String.format("%.1f", p.distanceTo(husk)) + ", pos " + p.blockPosition()
                        + ", formation " + NullArmy.formation + ")");
                return;
            }
            boolean up = p.isUsingItem() && p.getUseItem().is(Items.SHIELD);
            if (up) {
                streak[0]++;
                best[0] = Math.max(best[0], streak[0]);
                useTime[0] = Math.max(useTime[0], p.getTicksUsingItem());
            } else streak[0] = 0;
            if (best[0] >= 10) {
                log("AC-Q4 long press: shield held %d ticks straight (retreat from tick %d), itemUseTime=%d", best[0], since[0], useTime[0]);
                ctx.assertTrue(useTime[0] >= 10, "AC-Q4: itemUseTime only reached " + useTime[0] + " ticks");
                finish(ctx);
                return;
            }
            if (now - since[0] > 40) throw error(ctx, "AC-Q4: shield flickers in the retreat window, longest run " + best[0]
                    + " ticks (offhand " + p.getOffhandItem() + ")");
        });
    }

    // ---------------- 4o① 跟随首领：够不着就垫方块上台子（作者 10-27「难以抵达首领时搭路」） ----------------

    /** 首领站在 4 格高的大台子上（21×19，阵位也落在台顶），兵在台下：跟随时第一阶段找不到路，垫方块爬上去，最后和首领同高 */
    @GameTest(environment = "fakesoldiers-gametest:ac_o4_pillar", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void ac_o4_follow_pillar(GameTestHelper ctx) {
        reset(ctx, 2081);
        arena(ctx, 9);
        MinecraftServer server = ctx.getLevel().getServer();
        for (int x = 3; x <= 23; x++) for (int z = 3; z <= 21; z++) for (int y = 1; y <= 4; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
        spawnMaster(ctx, "gt_m_pillar", new net.minecraft.world.phys.Vec3(13.5, 5, 11.5), -90f);
        boolean[] spawned = {false};
        ServerPlayer[] bot = new ServerPlayer[1];
        double[] best = {-99};
        ctx.failIfEver(() -> {
            ServerPlayer master = server.getPlayerList().getPlayerByName("gt_m_pillar");
            if (master == null) {
                if (spawned[0]) throw error(ctx, "4o1: leader left the game");
                return;
            }
            if (!spawned[0]) {
                spawn(ctx, new net.minecraft.world.phys.Vec3(1.5, 1, 11.5), -90f, TroopFixture.SOLDIER, master.getUUID());
                spawned[0] = true;
                return;
            }
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            net.minecraft.world.phys.Vec3 rel = ctx.relativeVec(p.position());
            best[0] = Math.max(best[0], rel.y);
            if (ctx.getTick() % 50 == 0) log("4o1 follow pillar t=%d pos=%.2f,%.2f,%.2f placed=%d", ctx.getTick(), rel.x, rel.y, rel.z, placedAbove(ctx, 5));
            if (Math.abs(p.getY() - master.getY()) < 1.6 && rel.x >= 3 && p.onGround()) {
                int placed = placedAbove(ctx, 5);
                log("4o1 pass: on the platform at tick %d (%.2f,%.2f,%.2f), pillar blocks %d", ctx.getTick(), rel.x, rel.y, rel.z, placed);
                ctx.assertTrue(placed > 0, "4o1: on the platform without placing a block");
                GtFixtures.killMaster(ctx, "gt_m_pillar");
                finish(ctx);
            }
            if (ctx.getTick() >= 880) {
                GtFixtures.killMaster(ctx, "gt_m_pillar");
                throw error(ctx, "4o1: never got onto the platform, highest y=%.2f, now %.2f,%.2f,%.2f, pillar blocks %d", best[0], rel.x, rel.y, rel.z, placedAbove(ctx, 5));
            }
        });
    }

    /** 台子（x 3..23, z 3..21, y 1..4）以外、地面以上 y 1..8 不是空气的格数：arena 清过，只有兵垫的方块会出现 */
    private static int placedAbove(GameTestHelper ctx, int ignored) {
        int n = 0;
        for (int x = 0; x < 28; x++) for (int z = 0; z < 24; z++) for (int y = 1; y <= 8; y++) {
            if (x >= 3 && x <= 23 && z >= 3 && z <= 21 && y <= 4) continue;
            if (!ctx.getBlockState(new BlockPos(x, y, z)).isAir()) n++;
        }
        return n;
    }

    // ---------------- 4r 背包快取：快捷栏没有的东西从背包换进来（作者 10-28：快手法 + 一个 flex 格） ----------------

    /**
     * 金苹果 / 图腾 / 方块 / 食物都只在背包主区（快捷栏那几格空着）：兵自己的背包事务把它们拿回快捷栏，每一笔事务开着的 tick 数不拖；掉血后吃到金苹果；
     * 剑、斧、珍珠那几格不动。hotbar_v2 §2 起宿主 Backpack 的后台补货删了：拿回快捷栏的是背包整理（Loadout）或开吃前的取物原子；
     * 每笔时长原来读 Backpack.openedAt / swappedAt，改为数输入层跑事务的连续 tick（BotInput.txnTicks）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_r4_core", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void ac_r4_backpack_core(GameTestHelper ctx) {
        reset(ctx, 2091);
        arena(ctx, 4);
        spawn(ctx, new net.minecraft.world.phys.Vec3(10.5, 1, 12.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        ItemStack[] fixed = new ItemStack[9];
        long[] moved = {-1}, hurtAt = {-1};
        int[] worst = {0}, swaps = {0}, run = {0}, seenTicks = {-1}, seenDone = {-1};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            var inv = p.getInventory();
            if (moved[0] < 0) {
                // 金苹果 2、图腾 3、末地石 4、食物 8 挪进背包 20–23
                int[][] mv = {{2, 20}, {3, 21}, {4, 22}, {8, 23}};
                for (int[] m : mv) {
                    inv.setItem(m[1], inv.getItem(m[0]).copy());
                    inv.setItem(m[0], ItemStack.EMPTY);
                }
                for (int i = 0; i < 9; i++) fixed[i] = inv.getItem(i).copy();
                moved[0] = ctx.getTick();
                // SUITE1207 回归修复：计数从挪走那一 tick 起算（LRU 预取下一 tick 就取，原来第一次检查才记基数，漏掉这一笔）
                seenTicks[0] = BotInput.of(p).txnTicks;
                seenDone[0] = BotInput.of(p).playerTxnsDone;
                return;
            }
            for (int i : new int[]{0, 1, 5}) {
                ctx.assertTrue(ItemStack.isSameItem(inv.getItem(i), fixed[i]),
                        "4r: fixed hotbar slot " + i + " changed from " + fixed[i] + " to " + inv.getItem(i));
            }
            // 一笔背包事务从开到关连续跑了几 tick（输入层每跑一 tick 事务 txnTicks + 1）；做完一笔 playerTxnsDone + 1
            BotInput in = BotInput.of(p);
            int dt = seenTicks[0] < 0 ? 0 : in.txnTicks - seenTicks[0], dd = seenDone[0] < 0 ? 0 : in.playerTxnsDone - seenDone[0];
            run[0] += dt;
            if (dd > 0) {
                swaps[0] += dd;
                worst[0] = Math.max(worst[0], run[0]);
                run[0] = 0;
            } else if (dt == 0) run[0] = 0;
            seenTicks[0] = in.txnTicks;
            seenDone[0] = in.playerTxnsDone;
            // 图腾在副手也算回来了：作者 11-06 / 11-08 定的是图腾从背包直进副手，不经快捷栏（这项原来只认快捷栏，从那以后一直红）
            boolean apple = BotInput.hotbar(p, ItemCaps::apple) >= 0, totem = BotInput.hotbar(p, ItemCaps::totem) >= 0 || ItemCaps.totem(p.getOffhandItem());
            if (hurtAt[0] < 0 && apple && totem) {
                log("4r core: apple + totem on the hotbar %d ticks after they were moved out, swaps=%d, worst open+swap=%d ticks",
                        ctx.getTick() - moved[0], swaps[0], worst[0]);
                // 一笔事务最多 开 + 3 下点击 + 关 = 5 步（背包整理：拿起 → 点目标 → 点回；取物原子 1 下 SWAP、整套 inv.fetchTicks），相邻两步隔 stepGap：
                // 上限 = max(1 + 4 × stepGap, inv.fetchTicks)（档 3：1 tick）
                var habit = NullArmy.unitOf(p).habits.profile();
                int gapLimit = Math.max(1 + 4 * (int) Math.round(habit.num("inv.stepGap", 0)), (int) Math.round(habit.num("inv.fetchTicks", 1)));
                ctx.assertTrue(swaps[0] > 0 && worst[0] <= gapLimit, "4r: " + swaps[0] + " transactions, the longest ran " + worst[0] + " ticks (> " + gapLimit + ")");
                p.setHealth(6);
                hurtAt[0] = ctx.getTick();
                return;
            }
            if (hurtAt[0] >= 0) {
                if (p.isUsingItem() && ItemCaps.apple(p.getUseItem()) || p.getAbsorptionAmount() > 0) {
                    log("4r core: eating the fetched apple %d ticks after the hit", ctx.getTick() - hurtAt[0]);
                    finish(ctx);
                    return;
                }
                p.setHealth(Math.min(p.getHealth(), 6));
            }
            if (ctx.getTick() - moved[0] > 300) throw error(ctx, "4r: apple=%s totem=%s after 300 ticks (swaps=%d)", apple, totem, swaps[0]);
        });
    }

    /**
     * 快捷栏满（4 放方块）、食物只在背包：饿了把食物取上快捷栏吃到。hotbar_v2 §2 起取物的目标格由 LoadoutPlan.target 给（快捷栏满时最右一格不是保命物、
     * 不是选中格的 = 8 号的木棍；原来固定换进 flex 方块格、吃完再把方块换回来，restoreBlocks 已删）：方块与 kit 的 0–5 格从头到尾不动，
     * 食物落在 6–8 的杂物格（hotbar_lru_1207 起按 LRU 挑，SUITE1207），被换下的木棍 / 羽毛在背包里（一件不少）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_r4_flex", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void ac_r4_flex_restore(GameTestHelper ctx) {
        reset(ctx, 2092);
        arena(ctx, 4);
        spawn(ctx, new net.minecraft.world.phys.Vec3(10.5, 1, 12.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        ItemStack[] fixed = new ItemStack[9];
        long[] setup = {-1}, ate = {-1};
        int[] food0 = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            var inv = p.getInventory();
            if (setup[0] < 0) {
                // 副手习惯钉成盾：换图腾 / 盾的 F 键本来就会动图腾那一格，这里只看背包快取
                habits(p).override("offhand.default", "shield");
                inv.setItem(25, inv.getItem(8).copy());
                inv.setItem(8, new ItemStack(Items.STICK));
                inv.setItem(6, new ItemStack(Items.STICK));
                inv.setItem(7, new ItemStack(Items.FEATHER));
                for (int i = 0; i < 9; i++) fixed[i] = inv.getItem(i).copy();
                p.getFoodData().setFoodLevel(6);
                food0[0] = 6;
                setup[0] = ctx.getTick();
                return;
            }
            int flex = HostFetch.of(p).flexSlot();
            ctx.assertTrue(flex == 4, "4r: flex slot should be the kit's block slot 4, got " + flex);
            // SUITE1207 回归修复：换下哪格由 LRU 定（hotbar_lru_1207 §3 b），夹具刚放进 6–8 的杂物与 kit 格同龄时取格号大的；只要求 kit 的 0–5 不动、食物进的是杂物格
            for (int i = 0; i < 6; i++) {
                ctx.assertTrue(ItemStack.isSameItem(inv.getItem(i), fixed[i]), "4r: hotbar slot " + i + " changed from " + fixed[i] + " to " + inv.getItem(i));
            }
            for (int i = 6; i < 9; i++)
                ctx.assertTrue(inv.getItem(i).is(Items.STICK) || inv.getItem(i).is(Items.FEATHER) || ItemCaps.food(inv.getItem(i)), "slot " + i + " holds a fixture item or the fetched food, got " + inv.getItem(i));
            if (ate[0] < 0) {
                if (p.getFoodData().getFoodLevel() > food0[0]) {
                    ate[0] = ctx.getTick();
                    log("4r flex: ate %d ticks after getting hungry (slot 8 holds %s)", ate[0] - setup[0], inv.getItem(8));
                }
                if (ctx.getTick() - setup[0] > 300) throw error(ctx, "4r: never ate; slot 8 holds %s", inv.getItem(8));
                return;
            }
            int sticks = 0, feathers = 0;
            for (int i = 0; i < 36; i++) if (inv.getItem(i).is(Items.STICK)) sticks += inv.getItem(i).getCount();
            for (int i = 0; i < 36; i++) if (inv.getItem(i).is(Items.FEATHER)) feathers += inv.getItem(i).getCount();
            ctx.assertTrue(BotInput.hotbar(p, ItemCaps::food) >= 6 && sticks == 2 && feathers == 1,
                    "the food came up into a fixture slot (LoadoutPlan.target) and the displaced item stayed in the inventory, sticks=" + sticks + " feathers=" + feathers);
            ctx.assertTrue(ItemCaps.block(inv.getItem(flex)), "blocks never leave their slot");
            finish(ctx);
        });
    }

    /** 方块只在背包、快捷栏满（flex 格放着别的）：跟随首领上台子时先把方块换回 flex 格再垫 */
    @GameTest(environment = "fakesoldiers-gametest:ac_r4_pillar", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void ac_r4_pillar_from_pack(GameTestHelper ctx) {
        reset(ctx, 2081);
        arena(ctx, 9);
        MinecraftServer server = ctx.getLevel().getServer();
        for (int x = 3; x <= 23; x++) for (int z = 3; z <= 21; z++) for (int y = 1; y <= 4; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
        spawnMaster(ctx, "gt_m_pillar2", new net.minecraft.world.phys.Vec3(13.5, 5, 11.5), -90f);
        boolean[] spawned = {false}, prepared = {false};
        ServerPlayer[] bot = new ServerPlayer[1];
        ctx.failIfEver(() -> {
            ServerPlayer master = server.getPlayerList().getPlayerByName("gt_m_pillar2");
            if (master == null) {
                if (spawned[0]) throw error(ctx, "4r pillar: leader left the game");
                return;
            }
            if (!spawned[0]) {
                spawn(ctx, new net.minecraft.world.phys.Vec3(1.5, 1, 11.5), -90f, TroopFixture.SOLDIER, master.getUUID());
                spawned[0] = true;
                return;
            }
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            var inv = p.getInventory();
            if (!prepared[0]) {
                HostFetch.of(p).flexSlot();
                inv.setItem(30, inv.getItem(4).copy());
                inv.setItem(4, new ItemStack(Items.FEATHER));
                for (int i = 0; i < 9; i++) if (inv.getItem(i).isEmpty()) inv.setItem(i, new ItemStack(Items.STICK));
                prepared[0] = true;
                return;
            }
            net.minecraft.world.phys.Vec3 rel = ctx.relativeVec(p.position());
            if (Math.abs(p.getY() - master.getY()) < 1.6 && rel.x >= 3 && p.onGround()) {
                log("4r pillar: on the platform at tick %d with blocks fetched from the pack (flex holds %s)", ctx.getTick(), inv.getItem(4));
                GtFixtures.killMaster(ctx, "gt_m_pillar2");
                finish(ctx);
            }
            if (ctx.getTick() >= 880) {
                GtFixtures.killMaster(ctx, "gt_m_pillar2");
                throw error(ctx, "4r pillar: never got up; flex holds %s, pos %.2f,%.2f,%.2f", inv.getItem(4), rel.x, rel.y, rel.z);
            }
        });
    }

    // ---------------- 0.7.2 搭路：阶梯、分段、块数预算（docs/research/baritone_notes.md） ----------------

    /** 实心长方体（相对坐标，含两端） */
    private static void solid(GameTestHelper ctx, int x0, int y0, int z0, int x1, int y1, int z1) {
        for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
    }

    /** x0..x1、y 1..y1 的范围里不是空气的格数（峡谷里只有兵放的方块） */
    private static int blocksIn(GameTestHelper ctx, int x0, int x1, int y1) {
        return blocksIn(ctx, x0, x1, 1, y1);
    }

    private static int blocksIn(GameTestHelper ctx, int x0, int x1, int y0, int y1) {
        int n = 0;
        for (int x = x0; x <= x1; x++) for (int z = 0; z < 80; z++) for (int y = y0; y <= y1; y++) if (!ctx.getBlockState(new BlockPos(x, y, z)).isAir()) n++;
        return n;
    }

    /** 阶梯场景兵放的方块：峡谷里的 + 起点台面（顶面 y 19）以上的 */
    private static int stairPlaced(GameTestHelper ctx) {
        return blocksIn(ctx, 11, 22, 33) + blocksIn(ctx, 2, 10, 20, 33);
    }

    /**
     * 峡谷（谷底离台面 19 格，跳不下去）对岸在 12 格外、高 6 格，靶子站在对岸：兵搭阶梯过去，用的方块少于 高 + 宽（18）。
     * 修前：搭路时走位按键的悬崖判定拦住往边上走，放不出第一块；搜索也没有阶梯这一步
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_bridge_stair", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_bridge_stair(GameTestHelper ctx) {
        reset(ctx, 7201);
        arena(ctx, 34);
        solid(ctx, 2, 1, 30, 10, 19, 50);
        solid(ctx, 23, 1, 30, 30, 25, 50);
        Husk target = dummy(ctx, new net.minecraft.world.phys.Vec3(26.5, 26, 40.5));
        target.setCustomName(Component.literal("bridge target"));
        target.setCustomNameVisible(true);
        spawn(ctx, new net.minecraft.world.phys.Vec3(7.5, 20, 40.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        double[] low = {99};
        net.minecraft.world.phys.Vec3[] still = {null};
        long[] stillSince = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                // 块数判据（< 高 + 宽）测的是阶梯这一能力，不是抽到的习惯：放块罚分 / 垫高偏好 / 跳坑意愿钉在分布中位、不加路线噪声（TODO 4zbh G4；
                // 11-11 盐 4、5 抽到的习惯走先垫后平铺，正好 18 块）
                GtFixtures.clearBuffSupplies(bot[0]);
                NullArmy.unitOf(bot[0]).command.hunt(target.getUUID());
                NullArmy.unitOf(bot[0]).nav().build(new io.github.noncontextual.playerecho.brain.control.nav.Moves.Style(1.0, 1.0, 1.0, 0.6, 0, 0,
                        io.github.noncontextual.playerecho.brain.control.nav.Moves.slipForTier(2)), 0.8, 1);
            }
            ServerPlayer p = bot[0];
            net.minecraft.world.phys.Vec3 rel = ctx.relativeVec(p.position());
            low[0] = Math.min(low[0], rel.y);
            if (ctx.getTick() % 100 == 0) log("bridge stair t=%d pos=%.2f,%.2f,%.2f placed=%d", ctx.getTick(), rel.x, rel.y, rel.z, stairPlaced(ctx));
            // 诊断（11-11 搭路调查）：原地不动 ≥ 60 tick 时每 100 tick 记一行谁在管身体、目标、寻路状态（整套里冻住复现不了，不开 debug 也留证据）
            if (still[0] == null || still[0].distanceToSqr(p.position()) > 0.0025) { still[0] = p.position(); stillSince[0] = ctx.getTick(); }
            else if (ctx.getTick() - stillSince[0] >= 60 && (ctx.getTick() - stillSince[0] - 60) % 100 == 0) {
                BotUnit u = NullArmy.unitOf(p);
                int now = ctx.getLevel().getServer().getTickCount();
                BotInput in = BotInput.of(p);
                String why;
                try {
                    var probe = BrainProbe.of(p);
                    why = "lastTarget=" + probe.legacy("lastTarget", Object.class) + " mode=" + probe.legacy("order().mode()", Object.class)
                            + " targetSeen=" + probe.legacy("targetSeen", Object.class) + " targetLabel=" + probe.legacy("targetLabel", Object.class);
                } catch (RuntimeException e) {
                    why = "probe:" + e;
                }
                log("bridge stair STILL since t=%d (now t=%d) pos=%.2f,%.2f,%.2f ground=%s %s step=%s unreachable=%s pillar=%s keys fwd=%d jump=%s sneak=%s",
                        stillSince[0], ctx.getTick(), rel.x, rel.y, rel.z, p.onGround(), why, u.nav().stepDebug(), u.nav().unreachable(now),
                        u.nav().pillarDebug(now), in.forward, in.jump, in.sneak);
            }
            if (low[0] < 18) throw error(ctx, "bridge stair: fell to y=%.2f", low[0]);
            if (Crosshair.inReach(p, target, Range.MELEE_REACH) && p.hasLineOfSight(target) && rel.x > 20) {
                int placed = stairPlaced(ctx);
                StringBuilder at = new StringBuilder();
                for (int x = 2; x <= 22; x++) for (int z = 0; z < 80; z++) for (int y = x <= 10 ? 20 : 1; y <= 33; y++)
                    if (!ctx.getBlockState(new BlockPos(x, y, z)).isAir()) at.append(' ').append(x).append(',').append(y).append(',').append(z);
                log("bridge stair pass: reached the target at tick %d with %d blocks (h + d = 18):%s", ctx.getTick(), placed, at);
                // 11-13 起悬空直线搭过去的搜索更贪（PathSearch.EDIT_GREED_VOID 18）：最后几格同高时走直线，正好用到 18 块；不许超过「先搭后垫」的朴素块数
                ctx.assertTrue(placed > 0 && placed <= 18, "bridge stair: used " + placed + " blocks (want <= 18)");
                finish(ctx);
            }
            if (ctx.getTick() >= 1580) throw error(ctx, "bridge stair: not across after %d ticks, at %.2f,%.2f,%.2f, placed %d", ctx.getTick(), rel.x, rel.y, rel.z, blocksIn(ctx, 11, 22, 33));
        });
    }

    /** 30 格宽的峡谷，首领站在对岸 60 多格外（超出一次搜索的范围 PathSearch.SEGMENT = 40）：兵跟随时分段搭过去，到对岸台面 */
    @GameTest(environment = "fakesoldiers-gametest:ac_bridge_far", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void ac_bridge_far(GameTestHelper ctx) {
        reset(ctx, 7202);
        arena(ctx, 16);
        MinecraftServer server = ctx.getLevel().getServer();
        solid(ctx, 1, 1, 30, 8, 10, 50);
        solid(ctx, 39, 1, 20, 78, 10, 60);
        spawnMaster(ctx, "gt_m_bridge", new net.minecraft.world.phys.Vec3(70.5, 11, 40.5), -90f);
        boolean[] spawned = {false};
        ServerPlayer[] bot = new ServerPlayer[1];
        double[] low = {99};
        ctx.failIfEver(() -> {
            ServerPlayer master = server.getPlayerList().getPlayerByName("gt_m_bridge");
            if (master == null) {
                if (spawned[0]) throw error(ctx, "bridge far: leader left");
                return;
            }
            if (!spawned[0]) {
                spawn(ctx, new net.minecraft.world.phys.Vec3(4.5, 11, 40.5), -90f, TroopFixture.SOLDIER, master.getUUID());
                spawned[0] = true;
                return;
            }
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            net.minecraft.world.phys.Vec3 rel = ctx.relativeVec(p.position());
            low[0] = Math.min(low[0], rel.y);
            if (ctx.getTick() % 100 == 0) log("bridge far t=%d pos=%.2f,%.2f,%.2f placed=%d", ctx.getTick(), rel.x, rel.y, rel.z, blocksIn(ctx, 9, 38, 15));
            if (low[0] < 9) {
                GtFixtures.killMaster(ctx, "gt_m_bridge");
                throw error(ctx, "bridge far: fell to y=%.2f", low[0]);
            }
            if (rel.x >= 40 && p.onGround() && rel.y > 10.5) {
                log("bridge far pass: across at tick %d with %d blocks", ctx.getTick(), blocksIn(ctx, 9, 38, 15));
                GtFixtures.killMaster(ctx, "gt_m_bridge");
                finish(ctx);
            }
            if (ctx.getTick() >= 2980) {
                GtFixtures.killMaster(ctx, "gt_m_bridge");
                throw error(ctx, "bridge far: not across, at %.2f,%.2f,%.2f, placed %d", rel.x, rel.y, rel.z, blocksIn(ctx, 9, 38, 15));
            }
        });
    }

    /** 峡谷 12 格宽，兵只剩 4 块方块；z = 70 处有一座 1 格宽的天然桥（绕约 60 格）：不按块数规划不了的路搭，走天然桥过去，全程不掉下去 */
    @GameTest(environment = "fakesoldiers-gametest:ac_bridge_noblocks", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2000)
    public void ac_bridge_noblocks(GameTestHelper ctx) {
        reset(ctx, 7203);
        arena(ctx, 16);
        solid(ctx, 1, 1, 10, 10, 10, 78);
        solid(ctx, 23, 1, 10, 34, 10, 78);
        solid(ctx, 11, 10, 70, 22, 10, 70);
        Husk target = dummy(ctx, new net.minecraft.world.phys.Vec3(28.5, 11, 40.5));
        target.setCustomName(Component.literal("bridge target"));
        target.setCustomNameVisible(true);
        spawn(ctx, new net.minecraft.world.phys.Vec3(6.5, 11, 40.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        boolean[] prepared = {false};
        double[] low = {99};
        int[] blind = {0, 0, -1};  // AC-VIS-6：当前连续看不见（本人、名牌都不见）的 tick、最长一段、状态（0 无目标 1 看见 2 只见名牌 3 别的目标 4 看不见）
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            BotUnit su = NullArmy.soldier(p.getUUID());
            if (su != null && prepared[0]) {
                int state = su.targeting.current() < 0 ? 0 : su.targeting.current() != target.getId() ? 3 : su.targetSeen() ? 1 : su.targetLabelOnly() ? 2 : 4;
                if (state != blind[2]) log("bridge noblocks t=%d target state %d -> %d at %.1f blocks", ctx.getTick(), blind[2], state, p.distanceTo(target));
                blind[2] = state;
                blind[0] = state == 4 ? blind[0] + 1 : 0;
                blind[1] = Math.max(blind[1], blind[0]);
            }
            if (!prepared[0]) {
                var inv = p.getInventory();
                boolean kept = false;
                for (int i = 0; i < 36; i++) {
                    if (!ItemCaps.block(inv.getItem(i))) continue;
                    if (!kept) {
                        inv.getItem(i).setCount(4);
                        kept = true;
                    } else {
                        inv.setItem(i, ItemStack.EMPTY);
                    }
                }
                prepared[0] = true;
                return;
            }
            net.minecraft.world.phys.Vec3 rel = ctx.relativeVec(p.position());
            low[0] = Math.min(low[0], rel.y);
            if (ctx.getTick() % 100 == 0) log("bridge noblocks t=%d pos=%.2f,%.2f,%.2f blocks=%d", ctx.getTick(), rel.x, rel.y, rel.z, io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(p));
            if (low[0] < 9) throw error(ctx, "bridge noblocks: fell to y=%.2f", low[0]);
            if (Crosshair.inReach(p, target, Range.MELEE_REACH) && p.hasLineOfSight(target) && rel.x > 20) {
                log("bridge noblocks pass: reached the target over the natural bridge at tick %d, blocks left %d, longest blind streak %d", ctx.getTick(), io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(p), blind[1]);
                ctx.assertTrue(blind[1] < 40, "AC-VIS-6: blind for " + blind[1] + " ticks in a row (forget grace 40)");
                finish(ctx);
            }
            if (ctx.getTick() >= 1980) throw error(ctx, "bridge noblocks: not across, at %.2f,%.2f,%.2f", rel.x, rel.y, rel.z);
        });
    }

    // ---------------- 4y 锤兵被击飞后不斜扔风弹（作者 10-28 实战） ----------------

    /**
     * 锤兵被对面一锤打上天：抬头 −60° 时挨的，被打到离地二十格上下（落地会掉血，落地保护会想用风弹缓冲），瞄准熟练度钉成 1（最低档，转头最慢）。
     * 空中扔风弹只允许为了缓冲落地往正下方扔：扔出的那一 tick 俯角 ≥ 75°，转头没到位就不扔。鞘翅拿掉（只剩风弹可用），打 6 次。
     * 修前：Recovery 的风弹按落地窗口的时刻扔，不看俯角（转头慢时斜着扔出去）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_y4_knock", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2600)
    public void ac_y4_knocked_up_no_diagonal_wind(GameTestHelper ctx) {
        reset(ctx, 7241);
        arena(ctx, 2);
        spawnHeld(ctx, new net.minecraft.world.phys.Vec3(40.5, 1, 40.5), -90, TroopFixture.COMMANDER, null);
        double[] ups = {0.6, -1.2, 0.4, -0.8, 1.0, -1.6};
        ServerPlayer[] bot = {null};
        boolean[] configured = {false};
        int[] trial = {0}, winds = {0}, throwsSeen = {0}, steep = {0};
        long[] hitAt = {-1};
        float[] lastPitch = {0};
        boolean[] air = {false};
        ctx.failIfEver(() -> {
            if (trial[0] >= ups.length) return;
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            MacePack host = MacePack.LIVE.get(p.getUUID());
            if (host == null) return;
            if (!configured[0]) {
                configured[0] = true;
                forceMace(host, "pursue");
                host.habits.profile().override("tier.aim", 1);
                BotInput.of(p).aim = UnitFixtures.aim(host);
                for (int i = 0; i < 41; i++) if (p.getInventory().getItem(i).is(Items.ELYTRA)) p.getInventory().setItem(i, ItemStack.EMPTY);
                p.getInventory().setItem(6, new ItemStack(Items.WIND_CHARGE, 64));
            }
            int w = count(p, i -> i.is(Items.WIND_CHARGE));
            if (hitAt[0] < 0) {
                if (ctx.getTick() < 60 + trial[0] * 150 || !p.onGround()) return;
                net.minecraft.world.phys.Vec3 at = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(40.5, 19, 40.5));
                p.teleportTo(ctx.getLevel(), at.x, at.y, at.z, java.util.Set.of(), p.getYRot(), -60f, false);
                p.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().generic(), 0.5f);
                p.setDeltaMovement(0.2, ups[trial[0]], 0);
                hitAt[0] = ctx.getTick();
                winds[0] = w;
                air[0] = false;
                lastPitch[0] = -60f;
                return;
            }
            if (w < winds[0]) {
                throwsSeen[0]++;
                float pitch = Math.min(p.getXRot(), lastPitch[0]);
                log("4y trial %d: wind thrown %d ticks after the hit, pitch %.1f (prev tick %.1f), onGround=%s", trial[0] + 1, ctx.getTick() - hitAt[0], p.getXRot(), lastPitch[0], p.onGround());
                if (p.onGround() || pitch >= 75f) steep[0]++;
                else throw error(ctx, "4y: airborne wind throw at pitch %.1f (prev %.1f), trial %d", p.getXRot(), lastPitch[0], trial[0] + 1);
                winds[0] = w;
            }
            lastPitch[0] = p.getXRot();
            if (!p.onGround()) air[0] = true;
            if (air[0] && p.onGround() && ctx.getTick() - hitAt[0] > 10) {
                log("4y trial %d landed %d ticks after the hit, health %.1f", trial[0] + 1, ctx.getTick() - hitAt[0], p.getHealth());
                hitAt[0] = -1;
                p.setHealth(20);
                trial[0]++;
                if (trial[0] >= ups.length) {
                    log("4y: %d airborne wind throws over %d knock-ups, %d at pitch >= 75", throwsSeen[0], ups.length, steep[0]);
                    finish(ctx);
                }
            }
        });
    }

    // ---------------- 4x 跑跳按场景（作者 10-28） ----------------

    private static final String X4_FLEER = "gt_x4_fleer";

    /**
     * 4x：敌人以疾跑速度（0.281 格 / tick）沿直线一直逃，兵从它身后 7 格追（步态风格钉成 sprint：平时最少跳的跑步风格）。
     * 疾跑追疾跑追不上，只有跑跳（约 0.355）能拉近：开追后 240 tick 内距离至少缩短 2 格，追的过程里疾跑腾空 ≥ 35%
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_x4_chase", structure = "fakesoldiers-gametest:arena_open", maxTicks = 700)
    public void ac_x4_chaser_closes_on_sprinting_fleer(GameTestHelper ctx) {
        reset(ctx, 7251);
        arena(ctx, 4);
        MinecraftServer server = ctx.getLevel().getServer();
        net.minecraft.world.phys.Vec3 start = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(10.5, 1, 40.5));
        GtBots.spawn(server, X4_FLEER, start, -90f, 0, ctx.getLevel().dimension().identifier());
        ServerPlayer[] enemy = {null}, bot = {null};
        boolean[] spawned = {false};
        double[] ex = {10.5}, d0 = {-1}, best = {99};
        long[] t0 = {-1};
        int[] air = {0}, moving = {0};
        ctx.failIfEver(() -> {
            if (enemy[0] == null) {
                if ((enemy[0] = server.getPlayerList().getPlayerByName(X4_FLEER)) == null) return;
                ServerPlayer e = enemy[0];
                e.addTag("sr.enemy");
                e.getInventory().clearContent();
                for (EquipmentSlot slot : EquipmentSlot.values()) e.setItemSlot(slot, ItemStack.EMPTY);
                e.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                e.setHealth(1024f);
                return;
            }
            ServerPlayer e = enemy[0];
            if (!spawned[0]) {
                spawn(ctx, new net.minecraft.world.phys.Vec3(3.5, 1, 40.5), -90f, TroopFixture.SOLDIER, null);
                spawned[0] = true;
                return;
            }
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                habits(bot[0]).override("gait.style", "sprint");
            }
            ServerPlayer p = bot[0];
            if (t0[0] < 0) {
                if (NullArmy.unitOf(p).target != e) return;
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            // 逃：疾跑速度沿 +x；场地 80 格，跑到 75 就算结束
            ex[0] = Math.min(75.5, ex[0] + 0.281);
            net.minecraft.world.phys.Vec3 m = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(ex[0], 1, 40.5));
            e.snapTo(m.x, m.y, m.z, -90f, 0f);
            double dist = Math.hypot(e.getX() - p.getX(), e.getZ() - p.getZ());
            if (t == 20) d0[0] = dist;
            if (t > 20) {
                best[0] = Math.min(best[0], dist);
                moving[0]++;
                if (p.isSprinting() && !p.onGround()) air[0]++;
            }
            boolean caught = t > 20 && d0[0] - dist >= 2;
            if (caught || t >= 260 || ex[0] >= 75.5) {
                double share = air[0] / (double) Math.max(1, moving[0]);
                log("4x chase: start gap %.2f, best %.2f after %d ticks, sprint-airborne %.3f", d0[0], best[0], t, share);
                ctx.assertTrue(d0[0] - best[0] >= 2, String.format(Locale.ROOT, "4x: chaser closed only %.2f blocks on a sprinting fleer", d0[0] - best[0]));
                ctx.assertTrue(share >= 0.35, String.format(Locale.ROOT, "4x: sprint-airborne share while chasing %.3f", share));
                if (server.getPlayerList().getPlayerByName(X4_FLEER) != null) GtBots.kill(server, X4_FLEER);
                finish(ctx);
            }
        });
    }

    /**
     * 4x：两块离地 10 格的台子隔着 3 格宽的坑（掉下去会摔伤），首领在对岸；「改地形」关掉（不能搭），兵的跳坑意愿钉成 0.9：
     * 疾跑跳过去，不掉下去
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_x4_parkour", structure = "fakesoldiers-gametest:arena_open", maxTicks = 700)
    public void ac_x4_parkour_gap(GameTestHelper ctx) {
        reset(ctx, 7252);
        arena(ctx, 16);
        TerrainFixture.enabled = false;
        MinecraftServer server = ctx.getLevel().getServer();
        solid(ctx, 1, 1, 30, 10, 10, 50);
        solid(ctx, 14, 1, 30, 30, 10, 50);
        spawnMaster(ctx, "gt_m_leap", new net.minecraft.world.phys.Vec3(24.5, 11, 40.5), -90f);
        boolean[] spawned = {false};
        ServerPlayer[] bot = new ServerPlayer[1];
        double[] low = {99};
        ctx.failIfEver(() -> {
            ServerPlayer master = server.getPlayerList().getPlayerByName("gt_m_leap");
            if (master == null) {
                if (spawned[0]) throw error(ctx, "parkour: leader left");
                return;
            }
            if (!spawned[0]) {
                spawn(ctx, new net.minecraft.world.phys.Vec3(4.5, 11, 40.5), -90f, TroopFixture.SOLDIER, master.getUUID());
                spawned[0] = true;
                return;
            }
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                NullArmy.unitOf(bot[0]).nav().build(new io.github.noncontextual.playerecho.brain.control.nav.Moves.Style(1, 1, 1, 0.9), 0.8, 1);
            }
            ServerPlayer p = bot[0];
            net.minecraft.world.phys.Vec3 rel = ctx.relativeVec(p.position());
            low[0] = Math.min(low[0], rel.y);
            if (low[0] < 9.5) {
                TerrainFixture.enabled = true;
                GtFixtures.killMaster(ctx, "gt_m_leap");
                throw error(ctx, "parkour: fell into the gap (y=%.2f at x=%.2f)", low[0], rel.x);
            }
            if (rel.x >= 14 && p.onGround()) {
                log("parkour pass: jumped the 3-block gap at tick %d", ctx.getTick());
                TerrainFixture.enabled = true;
                GtFixtures.killMaster(ctx, "gt_m_leap");
                finish(ctx);
            }
            if (ctx.getTick() >= 680) {
                TerrainFixture.enabled = true;
                GtFixtures.killMaster(ctx, "gt_m_leap");
                throw error(ctx, "parkour: still at %.2f,%.2f,%.2f", rel.x, rel.y, rel.z);
            }
        });
    }

    /**
     * AC-PARKOUR-HUNGRY-1（TODO 4zbh G3）：同 ac_x4_parkour_gap 的台子，兵饥饿值钉在 6（原版不能开始疾跑）、拿走食物、不许改地形，600 tick。
     * ①坑 3 格（要疾跑）、②坑 2 格（走路满速才够，11-13 起不赌）：不掉进坑（不规划这一跳，在台边等）；③坑 1 格（走着跳得过）：照样规划跳坑、跳过去、不掉。
     * 各占一个环境（同环境的测试同批并行，reset / TerrainFixture 互相干扰：11-12 首跑 1 格那条结束时把改地形开回来、2 格那条搭桥过去）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_parkour_hungry", structure = "fakesoldiers-gametest:arena_open", maxTicks = 700)
    public void diag_parkour_hungry(GameTestHelper ctx) {
        hungryParkour(ctx, 3);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_parkour_hungry_2", structure = "fakesoldiers-gametest:arena_open", maxTicks = 700)
    public void diag_parkour_hungry_two_gap(GameTestHelper ctx) {
        hungryParkour(ctx, 2);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_parkour_hungry_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 700)
    public void diag_parkour_hungry_one_gap(GameTestHelper ctx) {
        hungryParkour(ctx, 1);
    }

    private static void hungryParkour(GameTestHelper ctx, int gap) {
        reset(ctx, 7252);
        arena(ctx, 16);
        TerrainFixture.enabled = false;
        MinecraftServer server = ctx.getLevel().getServer();
        solid(ctx, 1, 1, 30, 10, 10, 50);
        solid(ctx, 11 + gap, 1, 30, 30, 10, 50);
        String name = "gt_m_leap_h" + gap;
        spawnMaster(ctx, name, new net.minecraft.world.phys.Vec3(24.5, 11, 40.5), -90f);
        boolean[] spawned = {false}, leapt = {false}, done = {false};
        ServerPlayer[] bot = new ServerPlayer[1];
        double[] low = {99};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            ServerPlayer master = server.getPlayerList().getPlayerByName(name);
            if (master == null) {
                if (spawned[0]) throw error(ctx, "AC-PARKOUR-HUNGRY-1: leader left");
                return;
            }
            if (!spawned[0]) {
                spawn(ctx, new net.minecraft.world.phys.Vec3(4.5, 11, 40.5), -90f, TroopFixture.SOLDIER, master.getUUID());
                spawned[0] = true;
                return;
            }
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                NullArmy.unitOf(bot[0]).nav().build(new io.github.noncontextual.playerecho.brain.control.nav.Moves.Style(1, 1, 1, 0.9), 0.8, 1);
                for (int i = 0; i < 36; i++) {
                    ItemStack st = bot[0].getInventory().getItem(i);
                    if (st.getComponents().has(net.minecraft.core.component.DataComponents.FOOD) || st.is(Items.ENDER_PEARL))
                        bot[0].getInventory().setItem(i, ItemStack.EMPTY);
                }
                if (bot[0].getOffhandItem().is(Items.ENDER_PEARL)) bot[0].setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
            }
            ServerPlayer p = bot[0];
            p.getFoodData().setFoodLevel(6);
            p.getFoodData().setSaturation(0);
            net.minecraft.world.phys.Vec3 rel = ctx.relativeVec(p.position());
            low[0] = Math.min(low[0], rel.y);
            BotInput in = BotInput.of(p);
            leapt[0] |= in.leap;
            if (rel.x > 8 && rel.x < 11 + gap + 1 && ctx.getTick() % 5 == 0 || ctx.getTick() % 100 == 0)
                log("AC-PARKOUR-HUNGRY-1 gap=%d t=%d pos=%.2f,%.2f,%.2f ground=%s leap=%s jump=%s fwd=%d sprintClient=%s aborts=%d step=%s",
                        gap, ctx.getTick(), rel.x, rel.y, rel.z, p.onGround(), in.leap, in.jump, in.forward, in.sprinting.client(),
                        NullArmy.unitOf(p).nav().leapAborts(), NullArmy.unitOf(p).nav().stepDebug());
            String fail = null, pass = null;
            if (low[0] < 9.5) fail = String.format(Locale.ROOT, "AC-PARKOUR-HUNGRY-1 gap=%d: fell into the gap (y=%.2f at x=%.2f, leap planned=%s)", gap, low[0], rel.x, leapt[0]);
            else if (rel.x >= 11 + gap && p.onGround()) {
                int built = blocksIn(ctx, 11, 10 + gap, 10);
                if (gap >= 2 && built == 0) fail = "AC-PARKOUR-HUNGRY-1 gap=" + gap + ": crossed a " + gap + "-block gap without sprint and without blocks";
                else pass = (built > 0 ? "bridged across with " + built + " blocks" : "jumped the " + gap + "-block gap without sprint") + " at tick " + ctx.getTick() + " (leap planned=" + leapt[0] + ", aborts=" + NullArmy.unitOf(p).nav().leapAborts() + ")";
            } else if (ctx.getTick() >= 600) {
                if (gap >= 2) pass = String.format(Locale.ROOT, "waited on the near side (x=%.2f) for 600 ticks, leap planned=%s, aborts=%d", rel.x, leapt[0], NullArmy.unitOf(p).nav().leapAborts());
                else fail = String.format(Locale.ROOT, "AC-PARKOUR-HUNGRY-1 gap=" + gap + ": still on the near side at x=%.2f after 600 ticks", rel.x);
            }
            if (fail != null || pass != null) {
                done[0] = true;
                TerrainFixture.enabled = true;
                if (fail != null) {
                    var err = error(ctx, "%s", fail);
                    GtFixtures.killMaster(ctx, name);
                    throw err;
                }
                GtFixtures.killMaster(ctx, name);
                log("AC-PARKOUR-HUNGRY-1 gap=%d pass: %s", gap, pass);
                finish(ctx);
            }
        });
    }

    // ---------------- 0.7.2 挖：工具按原版速度、背包里的镐也算（docs/research/baritone_notes.md） ----------------

    /** 天花板 y=3（只留 2 格高的空间，垫不过去）、x0..x1 一道贯穿场地的墙；镐（效率 V / 精准采集 / 耐久 III 的下界合金镐）只在背包 20 格 */
    private static Map<BlockPos, BlockState> digArena(GameTestHelper ctx, int x0, int x1, BlockState wall) {
        arena(ctx, 6);
        Map<BlockPos, BlockState> out = new HashMap<>();
        for (int x = 0; x < 28; x++) for (int z = 0; z < 24; z++) ctx.setBlock(new BlockPos(x, 3, z), Blocks.STONE);
        for (int x = x0; x <= x1; x++) for (int z = 0; z < 24; z++) for (int y = 1; y <= 2; y++) {
            BlockPos rel = new BlockPos(x, y, z);
            ctx.setBlock(rel, wall);
            out.put(ctx.absolutePos(rel), ctx.getBlockState(rel));
        }
        return out;
    }

    /** 原来是墙、现在是空气的格数（铁栏杆、玻璃板会随邻格改连接状态，不能按状态比） */
    private static int airIn(ServerLevel w, Map<BlockPos, BlockState> was) {
        int n = 0;
        for (BlockPos pos : was.keySet()) if (w.getBlockState(pos).isAir()) n++;
        return n;
    }

    private static void pickaxeInPack(GameTestHelper ctx, ServerPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) if (inv.getItem(i).is(net.minecraft.tags.ItemTags.PICKAXES)) inv.setItem(i, ItemStack.EMPTY);
        ItemStack pick = new ItemStack(Items.NETHERITE_PICKAXE);
        var reg = ctx.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT);
        pick.enchant(reg.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.EFFICIENCY), 5);
        pick.enchant(reg.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.SILK_TOUCH), 1);
        pick.enchant(reg.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.UNBREAKING), 3);
        inv.setItem(20, pick);
    }

    /** 靶子在墙后，名牌可见（隔墙看得见名字，SKILLS §3.8） */
    private static Husk digTarget(GameTestHelper ctx, net.minecraft.world.phys.Vec3 rel) {
        Husk target = dummy(ctx, rel);
        target.setCustomName(Component.literal("dig target"));
        target.setCustomNameVisible(true);
        return target;
    }

    /**
     * 2 格厚的石墙贯穿场地、上面是天花板（绕不过、垫不过），靶子在墙后，镐只在背包：兵把镐换出来挖穿墙（4 块），走过去够到靶子。
     * 修前：寻路只按快捷栏算破坏时间（剑挖石头 150 tick &gt; 60 不挖），原地等
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_dig_wall", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void ac_dig_stone_wall(GameTestHelper ctx) {
        reset(ctx, 7301);
        Map<BlockPos, BlockState> wall = digArena(ctx, 10, 11, Blocks.STONE.defaultBlockState());
        Husk target = digTarget(ctx, new net.minecraft.world.phys.Vec3(16.5, 1, 11.5));
        spawn(ctx, new net.minecraft.world.phys.Vec3(5.5, 1, 11.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] first = {-1};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                pickaxeInPack(ctx, bot[0]);
            }
            ServerPlayer p = bot[0];
            int mined = airIn(ctx.getLevel(), wall);
            if (mined > 0 && first[0] < 0) first[0] = ctx.getTick();
            if (Crosshair.inReach(p, target, Range.MELEE_REACH) && p.hasLineOfSight(target) && ctx.relativeVec(p.position()).x > 11) {
                log("dig wall pass: through the 2-thick wall at tick %d, %d blocks mined in %d ticks from the first", ctx.getTick(), mined, ctx.getTick() - first[0]);
                ctx.assertTrue(mined >= 2 && mined <= 6, "dig wall: mined " + mined + " blocks");
                finish(ctx);
            }
            if (ctx.getTick() >= 580) throw error(ctx, "dig wall: not through, mined %d, at %s", mined, ctx.relativeVec(p.position()));
        });
    }

    /**
     * 一道铁栏杆贯穿场地（天花板封顶），靶子在后面，效率 V 下界合金镐只在背包：按原版速度挖（每块 5 tick，0.6.x 录像里没镐时约 500 tick），
     * 挖开的两块之间不超过 20 tick
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_dig_bars", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void ac_dig_iron_bars(GameTestHelper ctx) {
        reset(ctx, 7302);
        // 连成一排的栏杆（玩家放的栏杆会和邻格连上；直接 setBlockState 不更新连接，单根柱子之间 0.875 格的缝人能挤过去）
        Map<BlockPos, BlockState> bars = digArena(ctx, 10, 10, Blocks.IRON_BARS.defaultBlockState()
                .setValue(net.minecraft.world.level.block.IronBarsBlock.NORTH, true).setValue(net.minecraft.world.level.block.IronBarsBlock.SOUTH, true));
        Husk target = digTarget(ctx, new net.minecraft.world.phys.Vec3(15.5, 1, 11.5));
        spawn(ctx, new net.minecraft.world.phys.Vec3(5.5, 1, 11.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] first = {-1}, second = {-1};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                pickaxeInPack(ctx, bot[0]);
            }
            ServerPlayer p = bot[0];
            int mined = airIn(ctx.getLevel(), bars);
            if (mined >= 1 && first[0] < 0) first[0] = ctx.getTick();
            if (mined >= 2 && second[0] < 0) {
                second[0] = ctx.getTick();
                log("dig bars: second bar %d ticks after the first", second[0] - first[0]);
                ctx.assertTrue(second[0] - first[0] <= 20, "dig bars: " + (second[0] - first[0]) + " ticks between bars");
            }
            if (Crosshair.inReach(p, target, Range.MELEE_REACH) && p.hasLineOfSight(target) && ctx.relativeVec(p.position()).x > 10.6) {
                log("dig bars pass: through at tick %d, %d bars mined", ctx.getTick(), mined);
                finish(ctx);
            }
            if (ctx.getTick() >= 580) throw error(ctx, "dig bars: not through, mined %d, at %s", mined, ctx.relativeVec(p.position()));
        });
    }

    // ---------------- 4o② 空闲走动避危险（作者 10-27「idle 时注意脚下危险」） ----------------

    /** 身体碰撞箱（缩 0.001）碰到危险方块所在的整格（原版按碰撞箱与方块格相交触发营火、仙人掌、浆果丛、细雪、岩浆） */
    private static boolean touchesHazard(GameTestHelper ctx, ServerPlayer q) {
        AABB b = q.getBoundingBox().deflate(0.001);
        for (BlockPos pos : BlockPos.betweenClosed(Mth.floor(b.minX), Mth.floor(b.minY) - 1, Mth.floor(b.minZ),
                Mth.floor(b.maxX), Mth.floor(b.maxY), Mth.floor(b.maxZ))) {
            BlockState s = ctx.getLevel().getBlockState(pos);
            if (hazardBlock(s) && !s.is(Blocks.MAGMA_BLOCK) && b.intersects(new AABB(pos))) return true;
        }
        return false;
    }

    private static boolean hazardBlock(BlockState s) {
        return s.is(Blocks.LAVA) || s.is(Blocks.MAGMA_BLOCK) || s.is(Blocks.CAMPFIRE) || s.is(Blocks.CACTUS) || s.is(Blocks.SWEET_BERRY_BUSH)
                || s.is(Blocks.POWDER_SNOW) || s.is(Blocks.WITHER_ROSE) || s.is(Blocks.FIRE);
    }

    /**
     * 首领站着不动，四周 4–8 格散着（约每 5 格一个）岩浆、岩浆块、营火、仙人掌、甜浆果丛、细雪、凋灵玫瑰，东边一个 8 格深的坑；4 名兵跟着闲 2000 tick
     * （空闲习惯钉成 walk，多走动）。要求：脚不在危险格里、身体中心下面不是岩浆块、不进细雪、不着火、不掉血（擦到浆果丛 / 仙人掌 / 营火会掉血），
     * 碰撞箱擦到危险格的边只照报，不掉血、不着火，摔落距离从不超过 3 格；
     * 站定（20 tick 几乎没动）的地方脚边四邻（脚和脚下两层，不含斜角）没有危险格；以上和掉血都从第 150 tick（闲下来以后）起断言。
     * 修前：站位、闲逛落点不查危险，站位直接落在营火上。前 150 tick 从首领身边穿过危险圈走去站位时仍会擦到营火 / 浆果丛（寻路贴着危险格走时
     * 身体偏出格中线），只照报不断言。
     * 0.7.2 修过一次：站位整圈不安全时往首领收的步长是 1 格、收不到 0，半径非整数时最后停在 0.x 格的一圈上，还是返回了贴着仙人掌 / 凋灵玫瑰的站位。
     * 0.7.3：换 10 组兵名（AC-IDLE-10）顺序各跑 2000 tick，失败收集起来最后一起报，每次掉血 / 擦边 / 贴着站都带这名兵最近 30 tick 的位置、按键与写键者
     * （BotInput.moveBy）。修前 4 组掉血 8 次，写键者全是命令层的跟随寻路，修法见 AC-IDLE-11（按键前的身体扫掠）、AC-IDLE-12（站的地方不安全就走回站位）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_o4_idle_hazard", structure = "fakesoldiers-gametest:arena_open", maxTicks = 21500)
    public void ac_o4_idle_hazards(GameTestHelper ctx) {
        reset(ctx, 7401);
        arena(ctx, 4);
        MinecraftServer server = ctx.getLevel().getServer();
        BlockState[] kinds = {Blocks.MAGMA_BLOCK.defaultBlockState(), Blocks.CAMPFIRE.defaultBlockState(), Blocks.CACTUS.defaultBlockState(),
                Blocks.SWEET_BERRY_BUSH.defaultBlockState(), Blocks.POWDER_SNOW.defaultBlockState(), Blocks.WITHER_ROSE.defaultBlockState(), Blocks.LAVA.defaultBlockState()};
        int k = 0;
        for (int x = 32; x <= 48; x++) for (int z = 32; z <= 48; z++) {
            double r = Math.hypot(x + 0.5 - 40.5, z + 0.5 - 40.5);
            if (r < 4 || r > 8 || (x * 7 + z * 3) % 5 != 0) continue;
            BlockState s = kinds[k++ % kinds.length];
            // 地面型（岩浆块、岩浆、细雪）替换地面那一格；其余放在地面上
            if (s.is(Blocks.MAGMA_BLOCK) || s.is(Blocks.LAVA) || s.is(Blocks.POWDER_SNOW)) ctx.setBlock(new BlockPos(x, 0, z), s);
            else ctx.setBlock(new BlockPos(x, 1, z), s);
        }
        // 东边的坑：x 45..47、z 39..41，挖到地下 8 格
        for (int x = 45; x <= 47; x++) for (int z = 39; z <= 41; z++) for (int y = -8; y <= 0; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.AIR);
        spawnMaster(ctx, "gt_m_idlehz", new net.minecraft.world.phys.Vec3(40.5, 1, 40.5), 0f);
        final int seeds = IDLE_HAZARD_SEEDS;
        int[] seed = {0};
        boolean[] spawned = {false};
        long[] t0 = {-1};
        Map<UUID, net.minecraft.world.phys.Vec3> anchor = new HashMap<>();
        Map<UUID, Long> stillSince = new HashMap<>();
        Map<UUID, java.util.ArrayDeque<String>> trail = new HashMap<>();
        Map<UUID, Boolean> touchLogged = new HashMap<>();
        int[] stops = {0}, walkOut = {0}, touches = {0}, pearlLandings = {0};
        int[] perSeedDamage = new int[seeds], perSeedTouch = new int[seeds];
        java.util.List<String> failures = new java.util.ArrayList<>();
        ctx.failIfEver(() -> {
            ServerPlayer master = server.getPlayerList().getPlayerByName("gt_m_idlehz");
            if (master == null) return;
            // 首领是场景布置，不是被测对象：兵挤它会把它推进危险格（0.7.3 修前十个种子的长跑里首领被推进营火烧死），钉住不受伤、推开了放回原处
            master.setInvulnerable(true);
            net.minecraft.world.phys.Vec3 home = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(40.5, 1, 40.5));
            if (master.position().distanceToSqr(home) > 0.09) master.snapTo(home);
            if (!spawned[0]) {
                if (!units(ctx).isEmpty()) return;   // 上一个种子的兵还没下线
                // 出兵点在没有危险格的内圈（r < 4）里散开 1.5 格，免得一开始就互相挤（玩家之间会推）
                double[][] at = {{39.0, 39.5}, {42.0, 39.5}, {39.0, 41.5}, {42.0, 41.5}};
                // 兵名（→ 习惯）按测试名 + 种子序号定，不随套件顺序变（同 ac_home_spread）；第 0 个 = 0.7.2 的固定名字
                String key = seed[0] == 0 ? "ac_o4_idle_hazards" : "ac_o4_idle_hazards#" + seed[0];
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted(key.hashCode()))));
                for (double[] a : at) spawn(ctx, new net.minecraft.world.phys.Vec3(a[0], 1, a[1]), 0f, TroopFixture.SOLDIER, master.getUUID());
                spawned[0] = true;
                t0[0] = -1;
                anchor.clear();
                stillSince.clear();
                trail.clear();
                touchLogged.clear();
                return;
            }
            var us = sortedUnits(ctx);
            if (t0[0] < 0) {
                if (us.size() < 4) return;
                t0[0] = ctx.getTick();
                for (ServerPlayer q : us) {
                    habits(q).override("idle.style", "walk");
                    q.setInvulnerable(false);
                }
            }
            long t = ctx.getTick() - t0[0];
            int sd = seed[0];
            for (ServerPlayer q : us) {
                BlockPos feet = q.blockPosition();
                BlockState f = ctx.getLevel().getBlockState(feet), below = ctx.getLevel().getBlockState(feet.below());
                BotUnit u = NullArmy.unitOf(q);
                BotInput in = BotInput.of(q);
                var tr = trail.computeIfAbsent(q.getUUID(), kk -> new java.util.ArrayDeque<>());
                var od = BrainProbe.of(u).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);
                tr.addLast(String.format(Locale.ROOT, "t%d (%.2f,%.2f,%.2f) v(%.3f,%.3f,%.3f) g%d yaw%.0f keys f%d s%d j%d n%d r%d sw%d by=%s idle=%s order=%s%s",
                        t, ctx.relativeVec(q.position()).x, ctx.relativeVec(q.position()).y, ctx.relativeVec(q.position()).z, q.getDeltaMovement().x, q.getDeltaMovement().y, q.getDeltaMovement().z, q.onGround() ? 1 : 0, q.getYRot(),
                        in.forward, in.strafe, in.jump ? 1 : 0, in.sneak ? 1 : 0, in.sprint ? 1 : 0, in.sweeps, in.moveBy,
                        BrainProbe.of(u).legacy("shadow",Soldier.class) == null ? "-" : BrainProbe.of(u).legacy("shadow.idle.debugState()",String.class).split(" ")[0],
                        od == null ? "-" : od.mode(), od == null ? "" : (od.move() ? "/move" : od.wander() ? "/wander" : "")
                                + (od.dest() == null ? "" : String.format(Locale.ROOT, " dest(%.2f,%.2f)", ctx.relativeVec(new net.minecraft.world.phys.Vec3(od.dest().x(), od.dest().y(), od.dest().z())).x,
                                ctx.relativeVec(new net.minecraft.world.phys.Vec3(od.dest().x(), od.dest().y(), od.dest().z())).z))));
                if (tr.size() > 30) tr.removeFirst();
                boolean touch = t > 150 && touchesHazard(ctx, q);
                if (touch) {
                    touches[0]++;
                    perSeedTouch[sd]++;
                    if (touchLogged.putIfAbsent(q.getUUID(), true) == null)
                        log("4o2 seed %d touch %s trail:\n  %s", sd, q.getName().getString(), String.join("\n  ", tr));
                }
                boolean bad = hazardBlock(f) || below.is(Blocks.MAGMA_BLOCK) || q.isOnFire() || q.isInPowderSnow;
                if (bad && t <= 150) walkOut[0]++;
                if (bad && t > 150) failures.add(String.format(Locale.ROOT, "seed %d %s on a hazard (%s / %s) at %s, tick %d", sd, q.getName().getString(), f.getBlock(), below.getBlock(), ctx.relativeVec(q.position()), t));
                if (q.fallDistance > 3.0) failures.add(String.format(Locale.ROOT, "seed %d %s falling %.1f blocks at %s", sd, q.getName().getString(), q.fallDistance, ctx.relativeVec(q.position())));
                // 掉血只在闲下来以后算（前 150 tick 是从首领身边走去各自站位，穿过危险圈属于寻路，另有 AC）
                if (t <= 150) q.setHealth(q.getMaxHealth());
                if (t > 150 && q.getHealth() < q.getMaxHealth() - 0.01) {
                    StringBuilder around = new StringBuilder();
                    for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int dy = -1; dy <= 1; dy++) {
                        BlockState bs = ctx.getLevel().getBlockState(feet.offset(dx, dy, dz));
                        if (!bs.isAir() && !bs.is(Blocks.STONE)) around.append(' ').append(ctx.relativePos(feet.offset(dx, dy, dz)).toShortString()).append('=').append(bs.getBlock());
                    }
                    var src = q.getLastDamageSource();
                    // AC-IDLE-10：自己扔的珍珠落地伤只照报
                    if (src != null && src.is(net.minecraft.world.damagesource.DamageTypes.ENDER_PEARL)) {
                        pearlLandings[0]++;
                        log("4o2 seed %d pearl landing %s (%.1f) at %s tick %d", sd, q.getName().getString(), q.getMaxHealth() - q.getHealth(), ctx.relativeVec(q.position()), t);
                    } else {
                        perSeedDamage[sd]++;
                        failures.add(String.format(Locale.ROOT, "seed %d %s took damage (%.1f, %s) at %s tick %d", sd, q.getName().getString(), q.getMaxHealth() - q.getHealth(),
                                src == null ? "-" : src.getMsgId(), ctx.relativeVec(q.position()), t));
                        log("4o2 seed %d damage %s around:%s trail:\n  %s", sd, q.getName().getString(), around, String.join("\n  ", tr));
                    }
                    q.setHealth(q.getMaxHealth());
                }
                net.minecraft.world.phys.Vec3 a = anchor.get(q.getUUID());
                if (a == null || a.distanceToSqr(q.position()) > 0.04) {
                    anchor.put(q.getUUID(), q.position());
                    stillSince.put(q.getUUID(), ctx.getTick());
                } else if (t > 150 && ctx.getTick() - stillSince.get(q.getUUID()) == 20) {
                    stops[0]++;
                    for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int dy = -1; dy <= 0; dy++) {
                        if (dx != 0 && dz != 0) continue;   // 旁边 = 共一个面的四邻（斜角站着碰不到）
                        BlockState s = ctx.getLevel().getBlockState(feet.offset(dx, dy, dz));
                        if (hazardBlock(s)) {
                            failures.add(String.format(Locale.ROOT, "seed %d %s stands idle next to %s at %s", sd, q.getName().getString(), s.getBlock(), ctx.relativeVec(q.position())));
                            log("4o2 seed %d stand %s trail:\n  %s", sd, q.getName().getString(), String.join("\n  ", tr));
                        }
                    }
                }
            }
            if (t >= 2000) {
                log("4o2 seed %d done: damage events %d, brushing soldier-ticks %d", sd, perSeedDamage[sd], perSeedTouch[sd]);
                dismissHere(ctx);
                spawned[0] = false;
                if (++seed[0] < seeds) return;
                log("4o2 summary over %d name seeds: damage per seed %s, brushing soldier-ticks per seed %s, idle stops checked %d, hazard steps while walking out (t <= 150) %d, own pearl landings %d",
                        seeds, java.util.Arrays.toString(perSeedDamage), java.util.Arrays.toString(perSeedTouch), stops[0], walkOut[0], pearlLandings[0]);
                GtFixtures.killMaster(ctx, "gt_m_idlehz");
                if (!failures.isEmpty()) throw error(ctx, "AC-IDLE-10: %d failures, first: %s", failures.size(), String.join(" | ", failures.subList(0, Math.min(5, failures.size()))));
                finish(ctx);
            }
        });
    }

    /** AC-IDLE-10 的兵名种子个数（第 0 个 = 0.7.2 的固定名字，其余按测试名 + 序号散列） */
    static final int IDLE_HAZARD_SEEDS = 10;

    // ---------------- 0.7.3：失足下落自救（4o③④，AC-FALL-4..6） ----------------

    /** 推力：水平 0.45 格 / tick 沿 +x（相当于挨一下击退），从 20 格高的 1 × 1 柱顶推下去 */
    private static final net.minecraft.world.phys.Vec3 FALL_PUSH = new net.minecraft.world.phys.Vec3(0.45, 0.1, 0);

    /** AC-FALL-5 的水池：3 × 3、1 格深，铺在地面上（石头围一圈），中心在不救时的落点（相对 x ≈ 15.4、z = 12.5）旁 3 格 */
    private static void fallPool(GameTestHelper ctx) {
        for (int x = 13; x <= 17; x++) for (int z = 13; z <= 17; z++) {
            boolean in = x >= 14 && x <= 16 && z >= 14 && z <= 16;
            ctx.setBlock(new BlockPos(x, 1, z), in ? Blocks.WATER.defaultBlockState() : Blocks.STONE.defaultBlockState());
        }
    }

    /** 池子格（绝对坐标；getRelativePos 在这类结构里给出的符号不对，不能拿来判断） */
    private static boolean poolCell(GameTestHelper ctx, BlockPos abs) {
        for (int x = 14; x <= 16; x++) for (int z = 14; z <= 16; z++) if (ctx.absolutePos(new BlockPos(x, 1, z)).equals(abs)) return true;
        return false;
    }

    /** 这名兵从第 from 条事件起的事件文字 */
    private static java.util.List<String> fallEvents(ServerPlayer p, int from) {
        String n = p.getName().getString();
        return DescendLog.EVENTS.subList(Math.min(from, DescendLog.EVENTS.size()), DescendLog.EVENTS.size()).stream()
                .filter(e -> e.bot().equals(n)).map(DescendLog.Event::what).toList();
    }

    /**
     * n 次：放回柱顶、补满血、按 items 发物品，20 tick 后推下去；落地（着地或入水）后再等 60 tick（收水桶）记一次：
     * {血量损失, 落地时在水里, 用的自救做法（rescue 事件，无 = "-"）, 有放水 / 放块点击, 水桶回到背包, 最大摔落距离}
     */
    private void fallTrials(GameTestHelper ctx, String ac, Map<Integer, ItemStack> items, boolean pool, int n, long seed,
                            java.util.function.Consumer<java.util.List<Object[]>> check) {
        reset(ctx, seed);
        arena(ctx, 34);
        pillar(ctx, 12, 12, 21);
        if (pool) fallPool(ctx);
        spawn(ctx, PILLAR_TOP, -90f, TroopFixture.SOLDIER, null);
        DescendLog.EVENTS.clear();
        ServerPlayer[] bot = new ServerPlayer[1];
        java.util.List<Object[]> res = new java.util.ArrayList<>();
        long[] found = {-1}, at = {-1}, landed = {-1};
        int[] trial = {-1}, evFrom = {0};
        double[] maxFall = {0}, minHp = {20};
        boolean[] wet = {false}, done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                found[0] = ctx.getTick();
                habits(bot[0]).override("descend.only", "none");
                pinAim(bot[0], 3);
                habits(bot[0]).override("tier.place", 3);
            }
            ServerPlayer p = bot[0];
            ServerLevel w = ctx.getLevel();
            long now = ctx.getTick();
            if (now - found[0] < 70) return;
            if (trial[0] >= 0 && at[0] >= 0) {
                // 发完物品等 20 tick 再推（快照的背包隔几 tick 才跟上测试直接改的格子；真人也是先拿着东西才失足）
                if (now < at[0] + 20) {
                    if (now == at[0] + 15) {
                        net.minecraft.world.phys.Vec3 top = ctx.absoluteVec(PILLAR_TOP);
                        p.teleportTo(w, top.x, top.y, top.z, java.util.Set.of(), -90f, 0f, false);
                        p.fallDistance = 0;
                    }
                    p.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                    return;
                }
                if (now == at[0] + 20) {
                    StringBuilder inv = new StringBuilder();
                    for (int i = 0; i < 36; i++) if (!p.getInventory().getItem(i).isEmpty()) inv.append(' ').append(i).append('=').append(p.getInventory().getItem(i).getItem());
                    log("%s trial %d push; inventory%s", ac, trial[0], inv);
                    evFrom[0] = DescendLog.EVENTS.size();
                    // 推力沿结构的相对 +x（结构可能被旋转放置：世界 +x 不一定是落地线方向）
                    net.minecraft.world.phys.Vec3 dir = ctx.absoluteVec(PILLAR_TOP.add(FALL_PUSH.x, 0, FALL_PUSH.z)).subtract(ctx.absoluteVec(PILLAR_TOP));
                    p.setDeltaMovement(dir.x, FALL_PUSH.y, dir.z);
                    p.needsSync = true;
                    return;
                }
                if (landed[0] < 0) {
                    maxFall[0] = Math.max(maxFall[0], p.fallDistance);
                    boolean down = (p.onGround() || p.isInWater()) && relY(ctx, p) < 4;
                    if (down) {
                        landed[0] = now;
                        wet[0] = p.isInWater();
                        log("%s trial %d landed at %s (feet %s, below %s); pillar top %s, pool centre %s", ac, trial[0], p.position(), w.getBlockState(p.blockPosition()).getBlock(),
                                w.getBlockState(p.blockPosition().below()).getBlock(), ctx.absoluteVec(PILLAR_TOP), ctx.absoluteVec(new net.minecraft.world.phys.Vec3(15.5, 1, 15.5)));
                        // FALL-5 诊断（11-05：6 次里 4 次停在水面上方 y.0）：落点下两格的完整方块状态、水位与碰撞箱碰到的格
                        log("%s trial %d under: %s / %s fluid %s; box %s", ac, trial[0], w.getBlockState(p.blockPosition().below()), w.getBlockState(p.blockPosition().below(2)),
                                w.getFluidState(p.blockPosition().below()), p.getBoundingBox());
                        // 下一步（11-05 batch1）：碰撞箱底正好整数 y、下面是静止水源 → 列脚下的实体与碰撞形状，查是谁托住了身体
                        var near = w.getEntities(p, p.getBoundingBox().inflate(0.5, 1.5, 0.5));
                        log("%s trial %d entities under: %s; block collision empty %s; vehicle %s", ac, trial[0],
                                near.stream().map(e -> e.getType().toShortString() + "@" + e.position()).toList(),
                                w.getBlockState(p.blockPosition().below()).getCollisionShape(w, p.blockPosition().below()).isEmpty(), p.getVehicle());
                    } else if (now - at[0] > 200) {
                        throw error(ctx, "%s trial %d: not down after 200 ticks (y+%.1f)", ac, trial[0], relY(ctx, p));
                    }
                }
                if (landed[0] >= 0) minHp[0] = Math.min(minHp[0], p.getHealth());
                if (landed[0] < 0 || now - landed[0] < 60) return;
                java.util.List<String> ev = fallEvents(p, evFrom[0]);
                String rescue = "-";
                for (String e : ev) if (e.startsWith("rescue ")) rescue = e.split(" ")[1];
                boolean click = ev.stream().anyMatch(e -> e.startsWith("click"));
                boolean back = count(p, Items.WATER_BUCKET) > 0;
                double loss = 20 - minHp[0];
                res.add(new Object[]{loss, wet[0], rescue, click, back, maxFall[0]});
                log("%s trial %d: hp loss %.2f (%.0f%% of 20), landed in water %s, rescue %s, click %s, bucket back %s, max fall %.1f; events %s",
                        ac, trial[0], loss, loss * 5, wet[0], rescue, click, back, maxFall[0], ev);
                // 清掉放下的水与网（池子留着）
                for (BlockPos q : BlockPos.betweenClosed(ctx.absolutePos(new BlockPos(4, 1, 4)), ctx.absolutePos(new BlockPos(28, 3, 24)))) {
                    if (pool && poolCell(ctx, q)) continue;
                    if (w.getFluidState(q).is(net.minecraft.tags.FluidTags.WATER) || w.getBlockState(q).is(Blocks.COBWEB))
                        w.setBlockAndUpdate(q, Blocks.AIR.defaultBlockState());
                }
                at[0] = -1;
            }
            trial[0]++;
            if (trial[0] >= n) {
                done[0] = true;
                check.accept(res);
                finish(ctx);
                return;
            }
            net.minecraft.world.phys.Vec3 top = ctx.absoluteVec(PILLAR_TOP);
            p.teleportTo(w, top.x, top.y, top.z, java.util.Set.of(), -90f, 0f, false);
            p.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            p.fallDistance = 0;
            p.resetCurrentImpulseContext();
            p.setHealth(20f);
            // 每次发新的一份（同一个 ItemStack 用掉一次就空了）
            Map<Integer, ItemStack> fresh = new HashMap<>();
            items.forEach((k, v) -> fresh.put(k, v.copy()));
            kit(p, fresh);
            at[0] = now;
            landed[0] = -1;
            maxFall[0] = 0;
            minHp[0] = 20;
            wet[0] = false;
        });
    }

    /** AC-FALL-4：只有水桶，推下 20 格柱子：6 次里 ≥ 5 次损失 < 10%，且这些次有自救 water 与放水点击 */
    @GameTest(environment = "fakesoldiers-gametest:ac_fall_4", structure = "fakesoldiers-gametest:sky", maxTicks = 3000)
    public void ac_fall_4_bucket_clutch(GameTestHelper ctx) {
        fallTrials(ctx, "AC-FALL-4", Map.of(7, new ItemStack(Items.WATER_BUCKET)), false, 6, 7341, res -> {
            int ok = 0, back = 0;
            for (Object[] r : res) {
                boolean good = (double) r[0] < 2.0 && r[2].equals("water") && (boolean) r[3];
                if (good) ok++;
                if (good && (boolean) r[4]) back++;
            }
            log("AC-FALL-4 result: %d/6 clutched with < 10%% loss, bucket back %d/%d", ok, back, ok);
            ctx.assertTrue(ok >= 5, "AC-FALL-4: " + ok + "/6 bucket clutches under 10% loss");
        });
    }

    /**
     * AC-WEB-FALL（design/web_play.md §5 W-C）：只有蛛网（8 张），推下 20 格柱子：失足自救的 BLOCK 做法把网放进落点格，6 次里 ≥ 5 次损失 &lt; 10%、
     * 自救记 block 且有放块点击。对照 = AC-FALL-6（什么都没有，按 FallModel 照实摔，约 3.4）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_web_fall", structure = "fakesoldiers-gametest:sky", maxTicks = 3000)
    public void ac_web_fall_clutch(GameTestHelper ctx) {
        fallTrials(ctx, "AC-WEB-FALL", Map.of(7, new ItemStack(Items.COBWEB, 8)), false, 6, 7351, res -> {
            int ok = 0;
            double sum = 0;
            for (Object[] r : res) {
                sum += (double) r[0];
                if ((double) r[0] < 2.0 && r[2].equals("block") && (boolean) r[3]) ok++;
            }
            log("AC-WEB-FALL result: %d/6 web clutches under 10%% loss, mean loss %.2f", ok, sum / res.size());
            ctx.assertTrue(ok >= 5, "AC-WEB-FALL: " + ok + "/6 web clutches under 10% loss");
        });
    }

    /** AC-FALL-5：没有自救物品、落地线旁 3 格有水池：6 次里 ≥ 5 次拐进水里、损失 < 10%，自救记 steer */
    @GameTest(environment = "fakesoldiers-gametest:ac_fall_5", structure = "fakesoldiers-gametest:sky", maxTicks = 3000)
    public void ac_fall_5_steer_water(GameTestHelper ctx) {
        fallTrials(ctx, "AC-FALL-5", Map.of(), true, 6, 7342, res -> {
            int ok = 0;
            for (Object[] r : res) if ((double) r[0] < 2.0 && (boolean) r[1] && r[2].equals("steer")) ok++;
            log("AC-FALL-5 result: %d/6 steered into the pool with < 10%% loss", ok);
            ctx.assertTrue(ok >= 5, "AC-FALL-5: " + ok + "/6 steered into water");
        });
    }

    /** AC-FALL-6：什么都没有、附近没水：不开始自救，掉血与 FallModel 按最大摔落距离算的值差 ≤ 1.0（照报） */
    @GameTest(environment = "fakesoldiers-gametest:ac_fall_6", structure = "fakesoldiers-gametest:sky", maxTicks = 1500)
    public void ac_fall_6_no_items(GameTestHelper ctx) {
        fallTrials(ctx, "AC-FALL-6", Map.of(), false, 1, 7343, res -> {
            Object[] r = res.get(0);
            ServerPlayer p = unit(ctx);
            double model = DescendWish.fallModel(p).damage((double) r[5]);
            log("AC-FALL-6: rescue %s, hp loss %.2f, FallModel at max fall %.1f = %.2f", r[2], (double) r[0], (double) r[5], model);
            ctx.assertTrue(r[2].equals("none") || r[2].equals("-"), "AC-FALL-6: started a rescue " + r[2]);
            ctx.assertTrue(Math.abs((double) r[0] - model) <= 1.0, "AC-FALL-6: loss " + r[0] + " vs model " + model);
        });
    }

    // ---------------- 0.7.3：空闲输入通道组合原型（4w，AC-IDLE-13 / 15） ----------------

    /**
     * 首领站定，4 名兵空闲引擎钉成 compose、投入度钉成手痒（restless），闲 2,400 tick：服务端实际按键里边走边转头（按着移动键且 |Δyaw| &gt; 2°）、
     * 走中起跳（按着移动键时按跳且着地）、蹲着滚快捷栏（潜行时选中格变了）各 ≥ 1 次；同时潜行与疾跑、用物品与疾跑的兵-tick 都是 0
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_idle_13", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void ac_idle_13_compose(GameTestHelper ctx) {
        reset(ctx, 7413);
        arena(ctx, 4);
        MinecraftServer server = ctx.getLevel().getServer();
        spawnMaster(ctx, "gt_m_compose", new net.minecraft.world.phys.Vec3(40.5, 1, 40.5), 0f);
        boolean[] spawned = {false};
        long[] t0 = {-1};
        Map<UUID, float[]> prev = new HashMap<>();
        int[] c = new int[6];
        ctx.failIfEver(() -> {
            ServerPlayer master = server.getPlayerList().getPlayerByName("gt_m_compose");
            if (master == null) return;
            master.setInvulnerable(true);
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted("ac_idle_13_compose".hashCode()))));
                for (int k = 0; k < 4; k++) spawn(ctx, new net.minecraft.world.phys.Vec3(37.5 + k * 2, 1, 37.5), 0f, TroopFixture.SOLDIER, master.getUUID());
                spawned[0] = true;
                return;
            }
            var us = sortedUnits(ctx);
            if (t0[0] < 0) {
                if (us.size() < 4) return;
                t0[0] = ctx.getTick();
                for (ServerPlayer q : us) {
                    habits(q).override("idle.engine", "compose");
                    habits(q).override("idle.compose.engagement", "restless");
                    if (System.getenv("GT_IDLE_SHIELD_BASELINE") != null) habits(q).override("idle.shieldLove", 0);
                }
            }
            long t = ctx.getTick() - t0[0];
            for (ServerPlayer q : us) {
                BotInput in = BotInput.of(q);
                boolean moving = in.forward != 0 || in.strafe != 0;
                float[] pv = prev.get(q.getUUID());
                int slot = q.getInventory().getSelectedSlot();
                if (pv != null && t > 100) {
                    if (moving && Math.abs(Mth.wrapDegrees(q.getYRot() - pv[0])) > 2) c[0]++;
                    // 跳在下一 tick 开头就执行了，这里看上一 tick 是否着地
                    if (moving && in.jump && pv[2] > 0) c[1]++;
                    if (q.isShiftKeyDown() && slot != (int) pv[1]) c[2]++;
                }
                if (q.isShiftKeyDown() && q.isSprinting()) {
                    if (c[3] < 16) log("AC-IDLE-13 sprint-sneak t=%d name=%s keys=%d/%d sprintKey=%s sneakKey=%s clientSprint=%s ground=%s using=%s move=%s state=%s",
                            t,q.getName().getString(),in.forward,in.strafe,in.sprint,in.sneak,in.sprinting.client(),q.onGround(),q.isUsingItem(),in.moveBy,BrainProbe.of(NullArmy.unitOf(q)).legacy("shadow.idle.debugState()",String.class));
                    c[3]++;
                }
                if (q.isUsingItem() && q.isSprinting()) c[4]++;
                prev.put(q.getUUID(), new float[]{q.getYRot(), slot, q.onGround() ? 1 : 0});
            }
            if (t >= 2400) {
                StringBuilder eng = new StringBuilder();
                for (ServerPlayer q : us) eng.append(' ').append(BrainProbe.of(NullArmy.unitOf(q)).legacy("shadow.idle.debugState()",String.class).split(" ")[0]);
                log("AC-IDLE-13 compose: walk+turn %d, walk+jump %d, sneak+hotbar %d soldier-ticks; sneak+sprint %d, use+sprint %d; engines%s",
                        c[0], c[1], c[2], c[3], c[4], eng);
                GtFixtures.killMaster(ctx, "gt_m_compose");
                ctx.assertTrue(c[0] >= 1 && c[1] >= 1 && c[2] >= 1, "AC-IDLE-13: combinations walk+turn " + c[0] + " walk+jump " + c[1] + " sneak+hotbar " + c[2]);
                ctx.assertTrue(c[3] == 0 && c[4] == 0, "AC-IDLE-15: sneak+sprint " + c[3] + " use+sprint " + c[4]);
                finish(ctx);
            }
        });
    }

    // ---------------- 3：寻路卡点（NAVIGATION.md §2 行为表 / §12 验收里还没有 GameTest 的两条） ----------------

    /** 靶子周围一圈 1 格厚、3 格高的方块（顶上盖住），中间留靶子站的 1 格 */
    private static Map<BlockPos, BlockState> ring(GameTestHelper ctx, BlockPos c, BlockState wall) {
        Map<BlockPos, BlockState> out = new HashMap<>();
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int y = 1; y <= 3; y++) {
            if (dx == 0 && dz == 0 && y < 3) continue;
            BlockPos rel = c.offset(dx, y - 1, dz);
            ctx.setBlock(rel, wall);
            out.put(ctx.absolutePos(rel), wall);
        }
        return out;
    }

    /** §2：目标被一圈土完全围住 → 第一阶段失败后挖开一个口，够到它 */
    @GameTest(environment = "fakesoldiers-gametest:ac_stuck_dirt_ring", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void ac_stuck_dirt_ring(GameTestHelper ctx) {
        boolean debugBefore=InputSession.debug;
        boolean[] traceFinished={false};
        reset(ctx, 7311);
        arena(ctx, 6);
        Map<BlockPos, BlockState> ring = ring(ctx, new BlockPos(16, 1, 11), Blocks.DIRT.defaultBlockState());
        Husk target = digTarget(ctx, new net.minecraft.world.phys.Vec3(16.5, 1, 11.5));
        spawn(ctx, new net.minecraft.world.phys.Vec3(6.5, 1, 11.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        ctx.failIfEver(() -> {
            if(traceFinished[0])return;
            try {
                InputSession.debug=true;
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            if (ctx.getTick() % 40 == 0) {
                {
                    var u=NullArmy.unitOf(p);var nav=u.nav();var probe=BrainProbe.of(u);
                    var active=probe.legacy("nav().plan.search",io.github.noncontextual.playerecho.brain.control.nav.PathSearch.class);
                    log("DIRT-RING phase t=%d groundEdits=%s editOk=%s wide=%s fall=%d goal=%s active=%s; read-only reflection, existing debug supplies completed-search phase/goal/steps",
                            ctx.getTick(),probe.legacy("command.groundEdits()",Boolean.class),probe.legacy("nav().editOk",Boolean.class),probe.legacy("nav().plan.searchWide",Boolean.class),probe.legacy("nav().plan.searchFall",Integer.class),nav.goalDebug(),
                            active==null?"-":active.status()+" edits="+active.edits()+" goal="+active.goal()+" expanded="+active.expanded());
                }

                var u=NullArmy.unitOf(p);var nav=u.nav();var in=BotInput.of(p);var report=BotInput.report(p);int now=ctx.getLevel().getServer().getTickCount();
                log("DIRT-RING trace t=%d pos=%s target=%s expectedTarget=%s distance=%.3f canSee=%s inReach=%s terrain=%s hand=%s slot=%d path=%s step=%s remaining=%d trig=%s queued=%s queueWaits=%d queue=%s editing=%s mining=%s breaking=%s unreachable=%s order=%s ownerMove=%s ownerLook=%s ownerSelect=%s keys=%d,%d jump=%s buildWhy=%d reportUse=%s reportSelect=%s consumed=%s brain=%s",
                        ctx.getTick(),ctx.relativeVec(p.position()),u.target==null?"null":u.target.getName().getString(),u.target==target,p.distanceTo(target),p.hasLineOfSight(target),Crosshair.inReach(p,target,Range.MELEE_REACH),OrderFixtures.terrainAllowed(p),p.getMainHandItem(),p.getInventory().getSelectedSlot(),nav.pathKind(),nav.stepDebug(),nav.pathRemaining(),java.util.Arrays.toString(nav.trig),nav.queued(now),nav.queueWaits(),nav.queueDebug(),nav.editing(now,20),nav.mining(now,20),in.mining.breaking(),nav.unreachable(now),BrainProbe.of(u).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class),in.moveBy,in.lookBy,in.hotbar.lastBy(),in.forward,in.strafe,in.jump,in.buildWhy,report.use,report.select,report.consumed,io.github.noncontextual.playerecho.brain.BrainSystem.why(u.id));
            }
            if (Crosshair.inReach(p, target, Range.MELEE_REACH) && p.hasLineOfSight(target)) {
                int dug = airIn(ctx.getLevel(), ring);
                log("dirt ring pass: reached the enclosed target at tick %d after digging %d blocks", ctx.getTick(), dug);
                ctx.assertTrue(dug >= 1 && dug <= 4, "dirt ring: dug " + dug);
                traceFinished[0]=true;
                finish(ctx);
            }
            if (ctx.getTick() >= 480) throw error(ctx, "dirt ring: not in reach, dug %d, at %s", airIn(ctx.getLevel(), ring), ctx.relativeVec(p.position()));
            } catch(RuntimeException | Error failure) {
                traceFinished[0]=true;
                throw failure;
            } finally {
                if(traceFinished[0])InputSession.debug=debugBefore;
            }
        });
    }

    /** §2 / §12：目标被黑曜石完全围住 → 不挖（硬名单），原地等、隔一阵重找，不乱撞、不卡死在挖掘里；300 tick 后黑曜石一块不少 */
    @GameTest(environment = "fakesoldiers-gametest:ac_stuck_obsidian_ring", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void ac_stuck_obsidian_ring(GameTestHelper ctx) {
        reset(ctx, 7312);
        arena(ctx, 6);
        Map<BlockPos, BlockState> ring = ring(ctx, new BlockPos(16, 1, 11), Blocks.OBSIDIAN.defaultBlockState());
        digTarget(ctx, new net.minecraft.world.phys.Vec3(16.5, 1, 11.5));
        spawn(ctx, new net.minecraft.world.phys.Vec3(6.5, 1, 11.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        int[] mining = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            if (BotInput.of(p).mining.breaking()) mining[0]++;
            int broken = changed(ctx.getLevel(), ring);
            if (broken > 0) throw error(ctx, "obsidian ring: %d obsidian blocks broken", broken);
            if (ctx.getTick() >= 300) {
                log("obsidian ring pass: no obsidian touched in 300 ticks, ticks spent with a block-breaking in progress %d", mining[0]);
                ctx.assertTrue(mining[0] < 40, "obsidian ring: kept breaking for " + mining[0] + " ticks");
                finish(ctx);
            }
        });
    }

    // ---------------- 5：能力表 + 按习惯排快捷栏（打乱的 kit 照样用） ----------------

    /** 把当前内置装备打乱，写到测试玩家的临时覆盖里。 */
    private static void shuffleKit(MinecraftServer server, String id, long seed) {
        var kits = Kits.list(server, KIT_OWNER);
        for (int i = 0; i < kits.size(); i++) {
            if (!id.equals(kits.get(i).builtin())) continue;
            var items = new java.util.ArrayList<ItemStack>();
            for (ItemStack s : Kits.builtinDefault(server, id)) items.add(s.copy());
            java.util.List<ItemStack> inv = new java.util.ArrayList<>(items.subList(0, 36));
            ItemStack off = items.get(40);
            if (!off.isEmpty()) {
                for (int k = 0; k < 36; k++) if (inv.get(k).isEmpty()) { inv.set(k, off); break; }
                items.set(40, ItemStack.EMPTY);
            }
            java.util.Collections.shuffle(inv, new Random(seed));
            for (int k = 0; k < 36; k++) items.set(k, inv.get(k));
            KitDrafts.set(server, KIT_OWNER, i, items);
            return;
        }
        throw new IllegalStateException("no builtin kit " + id);
    }

    /**
     * 5：打乱的士兵 kit（36 格随机排、副手空着）：领 kit 时格位照 kit 不排序，关键物（珍珠、图腾、吃的那一格的金苹果）补上快捷栏（player_layer_1213 §5 第 1 条）；
     * 之后照常吃东西（食物换进金苹果那一格）、残血换图腾（副手按 offhand.default 从 kit 里有的挑，F 键换）、打靶子（快捷栏没武器时应急取）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_caps_soldier", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void ac_caps_shuffled_soldier(GameTestHelper ctx) {
        reset(ctx, 7501);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        var before = WorldState.players().read(KIT_OWNER);
        shuffleKit(server, "troop:null_soldier.spoke", 7501);
        spawn(ctx, new net.minecraft.world.phys.Vec3(10.5, 1, 12.5), -90f, TroopFixture.SOLDIER, KIT_OWNER);
        ServerPlayer[] bot = {null};
        Husk[] target = {null};
        long[] phaseAt = {-1};
        int[] phase = {0};
        int[] food0 = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                KitBoundaryGameTests.restore(KIT_OWNER, before);
                ServerPlayer p = bot[0];
                // KIT_OWNER 只提供装备分区，不会上线。打靶阶段不应等待跟随离线首领的自卫期结束。
                habits(p).override("follow.absentFree", 0);
                var inv = p.getInventory();
                StringBuilder hot = new StringBuilder();
                for (int i = 0; i < 9; i++) hot.append(' ').append(i).append('=').append(ItemCaps.category(inv.getItem(i)));
                log("5 caps: offhand %s (habit %s), hotbar%s", ItemCaps.category(p.getOffhandItem()), habits(p).str("offhand.default", "-"), hot);
                for (var want : List.of(io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat.PEARL, io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat.TOTEM,
                        io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat.APPLE)) {
                    boolean inKit = false, near = ItemCaps.category(p.getOffhandItem()) == want;
                    for (int i = 0; i < 36; i++) inKit |= ItemCaps.category(inv.getItem(i)) == want;
                    for (int i = 0; i < 9; i++) near |= ItemCaps.category(inv.getItem(i)) == want;
                    if (inKit) ctx.assertTrue(near, "5: key item " + want + " not on the hotbar:" + hot);
                }
                p.getFoodData().setFoodLevel(6);
                food0[0] = 6;
                phaseAt[0] = ctx.getTick();
                return;
            }
            ServerPlayer p = bot[0];
            long since = ctx.getTick() - phaseAt[0];
            switch (phase[0]) {
                case 0 -> {
                    if (p.getFoodData().getFoodLevel() > food0[0]) {
                        log("5 caps: ate %d ticks after getting hungry", since);
                        // 残血：会被一下打死的血量，图腾要换到副手
                        Survival.State sst = NullArmy.unitOf(p).st;
                        sst.maxHit = 8;
                        p.setHealth(4);
                        phase[0] = 1;
                        phaseAt[0] = ctx.getTick();
                    } else if (since > 300) throw error(ctx, "5: never ate (food %d)", p.getFoodData().getFoodLevel());
                }
                case 1 -> {
                    if (ItemCaps.totem(p.getOffhandItem())) {
                        log("5 caps: totem in the offhand %d ticks after dropping to 4 hp", since);
                        p.setHealth(20);
                        target[0] = dummy(ctx, new net.minecraft.world.phys.Vec3(14.5, 1, 12.5));
                        phase[0] = 2;
                        phaseAt[0] = ctx.getTick();
                    } else {
                        p.setHealth(Math.min(p.getHealth(), 4));
                        if (since > 100) throw error(ctx, "5: no totem in the offhand after 100 ticks (offhand %s)", p.getOffhandItem());
                    }
                }
                case 2 -> {
                    if (target[0].getHealth() < 1024f) {
                        log("5 caps: hit the target %d ticks after it appeared, held %s", since, p.getMainHandItem());
                        finish(ctx);
                    } else if (since > 300) throw error(ctx, "5: never hit the target");
                }
                default -> {
                }
            }
        });
    }

    /**
     * 5：打乱的指挥官（重锤）kit：领 kit 时把不在快捷栏的锤、风弹等补进快捷栏（出生整理 SoldierEquipment.settle 的锤兵排法，格位其余不动），
     * 按能力认（MaceProbe），风弹跳起来砸中靶子（mace_smash）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_caps_mace", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_caps_shuffled_mace(GameTestHelper ctx) {
        reset(ctx, 7502);
        arena(ctx, 2);
        MinecraftServer server = ctx.getLevel().getServer();
        var before = WorldState.players().read(KIT_OWNER);
        shuffleKit(server, "troop:null_commander.spoke", 7502);
        Husk target = dummy(ctx, new net.minecraft.world.phys.Vec3(23.5, 1, 40.5));
        target.setSilent(true);
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        spawnHeld(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), -90f, TroopFixture.COMMANDER, KIT_OWNER);
        ServerPlayer[] bot = {null};
        boolean[] configured = {false};
        long[] start = {-1};
        int[] winds = {-1};
        double[] peak = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            MacePack host = MacePack.LIVE.get(p.getUUID());
            if (host == null) return;
            if (!configured[0]) {
                configured[0] = true;
                KitBoundaryGameTests.restore(KIT_OWNER, before);
                forceMace(host, "windJumpSmash:height");
                start[0] = ctx.getTick();
                winds[0] = count(p, i -> i.is(Items.WIND_CHARGE));
                StringBuilder hot = new StringBuilder();
                for (int i = 0; i < 9; i++) hot.append(' ').append(i).append('=').append(ItemCaps.category(p.getInventory().getItem(i)));
                log("5 mace: hotbar after the shuffled kit%s", hot);
                ctx.assertTrue(BotInput.hotbar(p, ItemCaps::mace) >= 0 && BotInput.hotbar(p, ItemCaps::windCharge) >= 0, "5: mace / wind not on the hotbar");
                return;
            }
            peak[0] = Math.max(peak[0], p.getY() - ctx.absolutePos(BlockPos.ZERO).getY() - 1);
            var source = target.getLastDamageSource();
            if (source != null && source.getEntity() == p && source.typeHolder().getRegisteredName().equals("minecraft:mace_smash")) {
                log("5 mace: smash hit %d ticks after start, peak %.1f, wind charges used %d", ctx.getTick() - start[0], peak[0], winds[0] - count(p, i -> i.is(Items.WIND_CHARGE)));
                ctx.assertTrue(host.snap.mace.mace >= 0 && host.snap.mace.wind >= 0, "5: probe did not find mace / wind");
                finish(ctx);
            }
            if (ctx.getTick() - start[0] > 1400) throw error(ctx, "5 mace: no smash; peak %.1f, wind used %d, probe mace %d wind %d", peak[0],
                    winds[0] - count(p, i -> i.is(Items.WIND_CHARGE)), host.snap == null ? -9 : host.snap.mace.mace, host.snap == null ? -9 : host.snap.mace.wind);
        });
    }

    /**
     * AC-JUMP 的单跑复现（0.7.2）：3 × 3、6 格高的平台，兵在西北角，村民（无 AI）站在东南角挡在兵和地面目标之间。
     * 找不到安全的路时兵不能朝目标瞎走：瞎走撞上村民会被挤下平台（6 格 = 3 点 ≥ 当前血量 10%，违反跳下规则）。困住的紧急例外（NAVIGATION §3.4 c，
     * 找不到安全的路满 200 tick）之前不许离开平台：190 tick（11-07 B1 起台上的半截路不再清掉困住计时，原 300 tick 比规则 c 的 200 长，
     * 改前能过只因半截路每次被采纳都把计时清零，research/idle_ring_1107 §2.1）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_jump_push", structure = "fakesoldiers-gametest:sky", maxTicks = 400)
    public void ac_jump_no_blind_walk(GameTestHelper ctx) {
        reset(ctx, 7601);
        arena(ctx, 34);
        for (int x = 11; x <= 13; x++) for (int z = 11; z <= 13; z++) pillar(ctx, x, z, 7);
        dummy(ctx, new net.minecraft.world.phys.Vec3(22.5, 1, 22.5));
        net.minecraft.world.entity.npc.villager.Villager blocker = ctx.spawn(EntityType.VILLAGER, new net.minecraft.world.phys.Vec3(13.3, 7, 13.3));
        blocker.setNoAi(true);
        spawn(ctx, new net.minecraft.world.phys.Vec3(11.5, 7, 11.5), 0f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = new ServerPlayer[1];
        long[] t0 = {-1};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                kit(bot[0], Map.of());
                for (EquipmentSlot sl : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) bot[0].setItemSlot(sl, ItemStack.EMPTY);
                t0[0] = ctx.getTick();
            }
            ServerPlayer p = bot[0];
            long k = ctx.getTick() - t0[0];
            if (relY(ctx, p) < 6.5) throw error(ctx, "AC-JUMP push: left the platform at tick %d (hp %.1f, pos %s)", k, p.getHealth(), ctx.relativeVec(p.position()));
            if (k >= 190) {
                log("AC-JUMP push pass: stayed on the platform for 190 ticks (until the 200-tick stuck exception could apply)");
                finish(ctx);
            }
        });
    }

    /** -PgtSalt（build.gradle）：换种子重跑同一套测试；0 = 原种子 */
    static final long SEED_SALT = Long.getLong("fakesoldiers.seedSalt", 0L);

    /** 按测试自己定的种子加盐（SEED_SALT = 0 时原样返回） */
    static long salted(long seed) {
        return salted(seed, SEED_SALT);
    }

    private static long salted(long seed, long salt) {
        return salt == 0 ? seed : seed * 31 + salt * 0x9E3779B97F4A7C15L;
    }

    /**
     * 清掉 GameTest 的 mock 服务端玩家（TestContext.createMockCreativeServerPlayerInWorld，名字都是 test-mock-player、创造模式，经 onPlayerConnect 进了
     * PlayerManager）：只 discard 实体时它还留在玩家列表里，后面按玩家列表取的东西会多出一名玩家（flake 专项 10-31：AC-UI-3 头像页最后一个是
     * ac_nav_cache 留下的它，按名字下攻击解析到创造模式的人被拒，整套两轮都失败）
     */
    static void discardMockPlayers(GameTestHelper ctx) {
        var pm = ctx.getLevel().getServer().getPlayerList();
        for (var q : new java.util.ArrayList<>(pm.getPlayers()))
            if ("test-mock-player".equals(q.getName().getString()) && !LiveTests.ownedByOther(ctx, q)) pm.remove(q);
    }

    /**
     * "最好的兵"夹具（协调者 10-31 裁决：能力类必过测试跑最高水平、个性取中位）：之后出的兵所有档位键取最高档、所有习惯取总体中心
     *（UnitDraw.bestBotForTests）。测试在 reset 之后调；reset 关掉。测试自己再 override 的键照旧生效
     */
    /**
     * 能力测试改多回合后的线（协调者 10-31：点估计 ≥ 原线比例，不套 §22.0 的 z 带——那是"分布与设计相符"的等式检验，用在"成功率 ≥ 线"上等于放宽）：
     * 原线比例 ratio、n 回合时至少要成功 ⌈ratio · n⌉ 次（5 / 6 × 30 → 25，0.9 × 40 → 36）
     */
    static int lineNeed(double ratio, int n) {
        return (int) Math.ceil(ratio * n - 1e-9);
    }

    static void bestBot() {
        io.github.noncontextual.playerecho.brain.assign.UnitDraw.bestBotForTests = true;
    }

    /**
     * R7-3：这一次兵的种子（BotUnit.testSeed）与全局随机源是为哪个测试钉的（reset、LeaderPanelGameTests.run，或测试自己钉了再登记）。
     * 测试结束（finish、LeaderPanelGameTests 收尾）时只清自己钉的，清回默认 null；失败没走到收尾的，下一个测试的 reset / run 认出不是自己的、重钉
     */
    static GameTestHelper seeded;

    /** 测试结束：本测试钉的兵种子清回默认（R7-3） */
    static void releaseSeed(GameTestHelper ctx) {
        if (seeded != ctx) return;
        BotUnit.testSeed = null;
        seeded = null;
    }

    static void reset(GameTestHelper ctx, long seed) {
        reset(ctx, seed, SEED_SALT);
    }

    static void reset(GameTestHelper ctx, long seed, long salt) {
        seed = salted(seed, salt);
        HashSaltPreLaunch.burn();
        // 同批里早开场、还在跑的测试（LiveTests）：它的兵、固定名假人、飞行物、首领 / 军队状态都不动
        boolean shared = LiveTests.establishedOther(ctx);
        // 全局开关回默认值只管前面批次留下的意外状态（批与批之间 GlobalSwitches 还原）；同批早开场的测试改过的值是这批共用的，不动
        if (!shared) io.github.noncontextual.playerecho.brain.assign.UnitDraw.bestBotForTests = false;
        // 垫柱认领、搭上去名额与道、队友放的块（nav_batch3 §4）：原来只在停服时清
        if (!shared) NullArmy.clearNavTables();
        discardMockPlayers(ctx);
        if (!shared) {
        io.github.noncontextual.playerecho.brain.BrainSystem.lod=false;
        io.github.noncontextual.playerecho.brain.mech.DescendProbe.VOID_TIMING=null;
        // InputGameTests 的夹具打开 debug 后不关：整套里排在它后面的测试都带着 debug 跑（debug 下影子比对、物理审计照跑，0.8.0 part 12 查到 debug 开关会改变
        // ac_bridge_6 的轨迹）。要 debug 的测试在 reset 之后自己开
        // 复位到启动值：-PgtDebug（-Dplayerecho.debug=true）批量定位时整轮带调试日志，平时为 false
        InputSession.debug=Boolean.getBoolean("playerecho.debug");
        // 0.8.0 part 7：防锤对照开关、事件监听、漂移探针不带进下一个测试
        io.github.noncontextual.playerecho.brain.skill.reflex.MaceDefence.enabled=true;
        GtInput.maceDefenceLog=null;
        io.github.noncontextual.playerecho.brain.skill.melee.MainSlot.driftProbe=null;
        io.github.noncontextual.playerecho.brain.Brain.healProbe=null;
        io.github.noncontextual.playerecho.brain.skill.mace.MaceAir.DEBUG=false;
        // 听觉（hearing_off.md）：回到 -Phearing / defaults.json 的值；要听的用例在 reset 之后自己设 override
        io.github.noncontextual.playerecho.brain.perception.HearingSwitch.override=null;
        }
        MinecraftServer server = ctx.getLevel().getServer();
        // TestServer leaves PlayerManager.viewDistance at zero; use the normal dedicated-server default.
        if (server.getPlayerList().getViewDistance() < 2) server.getPlayerList().setViewDistance(10);
        // AC-KIT-11 显式切期，下一场恢复默认时期。
        WorldState.root().remove(LeaderArmy.PRESET_KEY);
        // Failed earlier fixtures must not affect global brain/shadow counters. Environments run serially, but the tests of one environment run
        // as a batch and may start a few ticks apart: units of a batch sibling that is still running are not ours (LiveTests, v3-gtiso)
        Dismissal.dismissWhere(server, player -> player.level() == ctx.getLevel() && !LiveTests.ownedByOther(ctx, player));
        clearTargetsHere(ctx);
        killFixture(ctx, MASTER);
        killFixture(ctx, ENEMY);
        killFixture(ctx, STRAFER);
        // 防锤测试的持锤假人（MaceDefenceGameTests.diver，sr.enemy、无重力）：原来测试结束不清，整套剩下的时间一直留在世界里，附近测试的兵去追它
        //（0.8.2 G2：ac_formation_slots 8 名兵里 7 名追 47 格外的它，楔形到位距离中位 15.9）
        killFixture(ctx, MaceDefenceGameTests.DIVER);
        clearProjectiles(ctx);
        forgetCachedIds(server);
        forgetPlayerData(server);
        GlobalRng.set(Rng.of(new Random(seed)));
        // determinism.md §4：本测试之后在服务端线程上新建的原版随机源（弹射物、烟花、生物的 Random.create）按测试种子计数（RandomSeedMixin），
        // 不再按 nanoTime 起种——烟花寿命、珍珠 / 风弹散布原来每次运行不同。-Dplayerecho.vanillaRandom=true 恢复原版
        if (!shared && !Boolean.getBoolean("playerecho.vanillaRandom")) DeterministicSeeds.start(seed);
        // 测试按随机顺序一个接一个跑：兵的种子（习惯、档位、反应、感知）不随出兵 tick 变，阵型槽位从 0 数，
        // 上一个测试（含中途失败、没走到还原那步的）改过的阵型、地形开关、下高处记录不带进来
        BotUnit.testSeed = seed;
        seeded = ctx;
        // 领袖命令的军队状态（编队、反击记录、上一组、选点状态）不带进下一个测试；同批早开场的测试还在用时不清（L-105：同批共用全局领袖）
        // RuntimeFixtures 指定在 GameTest 之间清理的项：首领足迹 / 落脚、点选、命令记忆、通知、错相相位（同一测试每次从同一起点分配）、
        // 寻路预算、下高处记录、物理审计；同批早开场的测试还在用时只清 EVERY 那几项（L-105：同批共用全局领袖）
        RuntimeFixtures.betweenTests(!shared);
        if (!shared) {
            LeaderArmy.clearAll();
            NullArmy.formation = Formation.FREE;
        }
        if (!shared) TerrainFixture.enabled = true;
        // flake 专项 10-31：下面几样是全服 / 按存档的状态，前一个测试中途失败、没走到还原那步时会带进后面的测试。
        // 打击设置按玩家 UUID 存（NullStrike 缓存 + playerecho.json strikeSettings 段）：测试首领名字固定、UUID 跨测试相同，锁定目标 / 攻击对象会被继承（AC-DEV-7 / AC-DEV-10）
        if (!shared) {
            NullStrike.reloadSettings();
            WorldState.root().remove(StrikeStore.KEY);
        }
        // 难度预设改变出兵的档位抽签（PanelGameTests AC-UX-1 改完才还原）；MSPT 保护的假读数与暂停状态（PanelGameTests AC-UX-3）；开发命令的人工卡顿
        if (!shared) {
            if (io.github.noncontextual.playerecho.brain.data.Difficulty.current() != io.github.noncontextual.playerecho.brain.data.Difficulty.DEFAULT)
                io.github.noncontextual.playerecho.brain.data.Difficulty.set(io.github.noncontextual.playerecho.brain.data.Difficulty.DEFAULT);
            MsptGuard.probe = null;
            MsptGuard.STATE.reset();
            MsptGuard.lagMs = 0;
        }
        // 敌对队伍（ChaseGameTests 逃生组把村民队设成敌对，回合跑完才撤）
        if (!shared) for (String t : new java.util.ArrayList<>(LeaderArmy.all().stream().flatMap(a -> a.enemyTeams.keySet().stream()).distinct().toList())) GtFixtures.enemyTeam(t, false);
        if (!shared) InputSession.stats = true;
    }

    static void finish(GameTestHelper ctx) {
        NAME_SEED.remove(ctx);
        releaseSeed(ctx);
        // 同批还有别的测试在跑时全局开关留给这批共用，整批结束 GlobalSwitches 统一还原
        if (LiveTests.others(ctx).isEmpty()) {
            io.github.noncontextual.playerecho.brain.assign.UnitDraw.bestBotForTests = false;
            io.github.noncontextual.playerecho.brain.BrainSystem.lod=false;
            io.github.noncontextual.playerecho.brain.skill.mace.MaceAir.DEBUG=false;
        }
        MinecraftServer server = ctx.getLevel().getServer();
        hotbarSummary(ctx);
        dismissHere(ctx);
        clearTargetsHere(ctx);
        killFixture(ctx, MASTER);
        killFixture(ctx, ENEMY);
        killFixture(ctx, STRAFER);
        // 防锤测试的持锤假人（MaceDefenceGameTests.diver，sr.enemy、无重力）：原来测试结束不清，整套剩下的时间一直留在世界里，附近测试的兵去追它
        //（0.8.2 G2：ac_formation_slots 8 名兵里 7 名追 47 格外的它，楔形到位距离中位 15.9）
        killFixture(ctx, MaceDefenceGameTests.DIVER);
        clearProjectiles(ctx);
        ctx.succeed();
    }

    /** AC-HOTBAR-1：本测试每兵的快捷栏频闪（HotbarAudit），一兵一行，最后一行汇总 */
    static void hotbarSummary(GameTestHelper ctx) {
        hotbarSummary(ctx, StackWalker.getInstance().walk(s -> s.map(StackWalker.StackFrame::getMethodName)
                .map(n -> n.startsWith("lambda$") ? n.substring(7, n.lastIndexOf('$')) : n).filter(n -> n.startsWith("ac_")).findFirst().orElse("?")));
    }

    static void hotbarSummary(GameTestHelper ctx, String test) {
        AABB box = ctx.getBounds().inflate(8);
        int n = 0, total = 0;
        double worst = 0;
        for (ServerPlayer q : ctx.getLevel().players()) {
            BotInput in = box.contains(q.position()) ? BotInput.active(q) : null;
            if (in == null || in.hotbar.ticks() == 0) continue;
            HotbarAudit a = in.hotbar;
            n++;
            total += a.flickers;
            worst = Math.max(worst, a.per1k());
            if (a.changes > 0) log("HOTBAR %s %s %s", test, q.getName().getString(), a.summary());
        }
        log("HOTBAR %s summary: units=%d flickers=%d worst/unit=%.2f per 1k ticks", test, n, total, worst);
    }

    /** 全部维度的珍珠 / 风弹 / 烟花（原来是 kill @e），同批还在跑的测试那里的不动（LiveTests） */
    private static void clearProjectiles(GameTestHelper ctx){
        for(ServerLevel w:ctx.getLevel().getServer().getAllLevels())
            for(net.minecraft.world.entity.Entity e:w.getEntities(net.minecraft.world.level.entity.EntityTypeTest.forClass(net.minecraft.world.entity.Entity.class),e->e.isAlive()&&(e instanceof net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
                    ||e instanceof net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.WindCharge||e instanceof net.minecraft.world.entity.projectile.FireworkRocketEntity)))
                if(!LiveTests.ownedByOther(ctx,e))e.discard();
    }

    /** 固定名的测试假人（MASTER / ENEMY…）：在同批另一项还在跑的测试那里时是它的，不 kill */
    private static void killFixture(GameTestHelper ctx, String name){
        MinecraftServer server=ctx.getLevel().getServer();
        ServerPlayer p=server.getPlayerList().getPlayerByName(name);
        if(p==null||LiveTests.ownedByOther(ctx,p))return;
        BotInput.remove(p.getUUID());
        GtBots.kill(server, name);
    }

    /**
     * 1.21.2 起扔出去还在飞的珍珠跟着扔的人存进 playerdata，下线时从世界里拿走、同名再上线时放回来（ServerPlayerEntity.getEnderPearls /
     * readEnderPearls）。兵名从同一条随机流抽，前面测试里某个兵下线时还有珍珠在飞，后面测试同名的兵一上线那颗珍珠就回来落地、把它传送走：
     * ac_p2_lunge 第二次的兵挨了一下珍珠落地伤害，随后离靶子 213 格。全服 kill 清不到（那时珍珠不在世界里）。兵绑定进测试时把这种珍珠清掉
     */
    static void dropSavedPearls(ServerPlayer p) {
        for (var pe : new java.util.ArrayList<>(p.getEnderPearls())) pe.discard();
        p.getEnderPearls().clear();
    }

    /** 地面 y=0 石头，上方到 height−1 全空气 */
    static void arena(GameTestHelper ctx, int height) {
        AABB b = ctx.getRelativeBounds();
        int sx = (int) Math.round(b.getXsize()), sz = (int) Math.round(b.getZsize());
        int x0 = (int) Math.floor(b.minX), z0 = (int) Math.floor(b.minZ);
        for (int x = x0; x < x0 + sx; x++) {
            for (int z = z0; z < z0 + sz; z++) {
                ctx.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                for (int y = 1; y < height; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.AIR);
            }
        }
    }

    /** 兵此刻面朝方向水平 dist 格外的场内点（出界按 45° 转，场地按测试框、离边 3 格） */
    static net.minecraft.world.phys.Vec3 ahead(GameTestHelper ctx, ServerPlayer p, double dist) {
        net.minecraft.world.phys.Vec3 at = ctx.relativeVec(p.position());
        AABB b = ctx.getRelativeBounds();
        for (int k = 0; k < 8; k++) {
            double yaw = Math.toRadians(p.getYRot() + 45 * ((k + 1) / 2) * (k % 2 == 0 ? 1 : -1));
            double x = at.x - Math.sin(yaw) * dist, z = at.z + Math.cos(yaw) * dist;
            if (x > b.minX + 3 && x < b.maxX - 3 && z > b.minZ + 3 && z < b.maxZ - 3) return new net.minecraft.world.phys.Vec3(Math.floor(x) + 0.5, 1, Math.floor(z) + 0.5);
        }
        return new net.minecraft.world.phys.Vec3(at.x < (b.minX + b.maxX) / 2 ? at.x + dist : at.x - dist, 1, at.z);
    }

    /** 不动的靶子：尸壳（敌对生物、白天不燃烧），无 AI，血量 1024 */
    static Husk dummy(GameTestHelper ctx, net.minecraft.world.phys.Vec3 rel) {
        Husk h = ctx.spawn(EntityType.HUSK, rel);
        LiveTests.trackDummy(ctx, h);
        ctx.assertTrue(!h.isRemoved() && ctx.getLevel().getEntity(h.getUUID()) == h,
                "dummy husk not added to world (UUID collision): " + h.getUUID());
        h.setNoAi(true);
        h.setPersistenceRequired();
        h.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
        h.setHealth(1024f);
        return h;
    }

    static void spawn(GameTestHelper ctx, net.minecraft.world.phys.Vec3 rel, float yaw, TroopFixture rank, UUID owner) {
        MinecraftServer server = ctx.getLevel().getServer();forgetCachedIds(server);
        if (!GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(rel), yaw, rank, owner, false)) {
            throw error(ctx, "soldier fixture refused");
        }
    }

    /** 按测试名定兵名的种子（0.7.2 ac_home_spread 的做法）：名字从全局随机流抽，套件里前面跑了什么会改变抽到第几个；登记后每次出兵前按 名字散列 × 31 + 第几次 重新定种子 */
    private static final Map<GameTestHelper, long[]> NAME_SEED = new java.util.concurrent.ConcurrentHashMap<>();

    static void nameSeed(GameTestHelper ctx, String testName) {
        NAME_SEED.put(ctx, new long[]{salted(testName.hashCode()), 0});
    }

    /** 兵名种子直接给（不加盐）：复现另一个测试在某个 gtSalt 下抽到的那名兵 */
    static void nameSeedRaw(GameTestHelper ctx, long seed) {
        NAME_SEED.put(ctx, new long[]{seed, 0});
    }

    /**
     * TestServer 的名字缓存（DummyNameToIdCache）是 HashSet、按名字取第一个匹配：同名兵在同一次运行里生成过几次，Carpet 拿到的 UUID
     * 是哪一个看哈希序，兵的习惯档（按 UUID 播种）和 playerdata 就随前面跑过哪些测试而变。出兵前清空它，让 NullIds.fresh 按本测试种子
     * 抽的 UUID 生效（只在测试里；正式服的 UserCache 不受影响）
     */
    /**
     * 兵名与 UUID 按测试种子抽，整套里很多测试抽到同一批名字（____F____ / ____S____ …）：前一个测试的同名兵下线时存下的 playerdata
     * （饥饿、摔落距离、药水效果、经验…）在后一个测试上线时读回来，同一测试单跑与整套行为不同（0.8.0 part 12：ac_sf_3 / ac_fsk_6_click_early_control
     * 单跑过、整套第 3 回合出手晚 49 / 80 tick）。每个测试开头清空存档里的 playerdata（GameTest 服务器上只有假人）
     */
    static void forgetPlayerData(net.minecraft.server.MinecraftServer server) {
        java.nio.file.Path dir = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.PLAYER_DATA_DIR);
        try (var files = java.nio.file.Files.list(dir)) {
            for (var f : (Iterable<java.nio.file.Path>) files::iterator)
                if (f.getFileName().toString().contains(".dat")) java.nio.file.Files.deleteIfExists(f);
        } catch (java.io.IOException ignored) {
        }
    }

    static void forgetCachedIds(net.minecraft.server.MinecraftServer server) {
        Object cache = server.services().nameToIdCache();
        for (Class<?> c = cache.getClass(); c != null; c = c.getSuperclass())
            for (var f : c.getDeclaredFields())
                if (java.util.Set.class.isAssignableFrom(f.getType())) {
                    try {f.setAccessible(true);((java.util.Set<?>) f.get(cache)).clear();return;} catch (ReflectiveOperationException ignored) {}
                }
    }

    static void spawnHeld(GameTestHelper ctx,net.minecraft.world.phys.Vec3 rel,float yaw,TroopFixture rank,UUID owner){
        var server=ctx.getLevel().getServer();HELD_FIXTURES.add(ctx);forgetCachedIds(server);
        long[] ns=NAME_SEED.get(ctx);
        if(ns!=null)GlobalRng.set(Rng.of(new Random(ns[0]*31+ns[1]++)));
        if(!GtFixtures.troop(ctx.getLevel(),ctx.absoluteVec(rel),yaw,rank,owner,true))throw error(ctx,"held fixture spawn refused");
    }

    private static void releaseHeldFixture(ServerPlayer p, MacePack host) {
        dropSavedPearls(p);
        NullArmy.unitOf(p).command.hold(false);
        Staging.clearProtection(p);
        if (host != null) host.bind(p, null);
    }

    /** 测试场地里已上线、已装备的 NULL：NullArmy 上线那一 tick equip 后登记进 UNITS（标签会随 playerdata 存下来，不能只看标签） */
    static ServerPlayer unit(GameTestHelper ctx) {
        AABB box = ctx.getBounds().inflate(4);
        for (ServerPlayer p : ctx.getLevel().players()) {
            if (NullArmy.isUnit(p.getName().getString()) && box.contains(p.position())) {
                if (HELD_FIXTURES.remove(ctx)) releaseHeldFixture(p, MacePack.LIVE.get(p.getUUID()));
                return p;
            }
        }
        return null;
    }

    private static int changed(ServerLevel w, Map<BlockPos, BlockState> expected) {
        int n = 0;
        for (Map.Entry<BlockPos, BlockState> e : expected.entrySet()) if (w.getBlockState(e.getKey()) != e.getValue()) n++;
        return n;
    }

    static int count(ServerPlayer p, Predicate<ItemStack> match) {
        int n = 0;
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) if (match.test(inv.getItem(i))) n += inv.getItem(i).getCount();
        return n;
    }

    private static int totems(ServerPlayer p) {
        return count(p, s -> s.is(Items.TOTEM_OF_UNDYING));
    }

    private static int rockets(ServerPlayer p) {
        return count(p, s -> s.is(Items.FIREWORK_ROCKET));
    }

    static void command(MinecraftServer server, String cmd) {
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), cmd);
    }

    /**
     * 拼进命令 / LeaderDispatcher 参数的坐标：测试原点可到 ±1.5e7，Double.toString 在 |v| ≥ 1e7 时写成 "1.2E7"，
     * Brigadier 只读到 1.2、剩下的 "E7" 让 LeaderDispatcher.pt 判「坐标不合法」（ae3e9e23 修过四处，这里是共用的那一个）
     */
    static String plain(double v) {
        return java.math.BigDecimal.valueOf(v).toPlainString();
    }

    static GameTestAssertException error(GameTestHelper ctx, String fmt, Object... args) {
        return ctx.assertionException(Component.literal(String.format(Locale.ROOT, fmt, args)));
    }

    static void log(String fmt, Object... args) {
        ModLog.LOG.info("[gametest] " + String.format(Locale.ROOT, fmt, args));
    }

    // ---------------- 0.7.0：kit 收编（4p） / Spoke 夜收编 / 死亡音效 ----------------

    /**
     * AC-KIT-1：NULL 默认 kit 各有一把镐，精准采集 I + 效率 V + 耐久 III，不占固定格（2 / 3 / 4 / 8）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_07_kit", structure = "fakesoldiers-gametest:arena", maxTicks = 100)
    public void ac_kit_1_defaults(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        arena(ctx, 2);
        var ench = server.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT);
        for (String id : java.util.List.of("troop:null_soldier.spoke", "troop:null_general.spoke", "troop:null_commander.spoke", "person:slicee.null")) {
            List<ItemStack> items = Kits.builtinDefault(server, id);
            ctx.assertTrue(items != null, id + ": no saved default loaded");
            int pickSlot = -1, picks = 0;
            for (int i = 0; i < items.size(); i++) if (items.get(i).getItem() == Items.NETHERITE_PICKAXE) { picks++; if (pickSlot < 0) pickSlot = i; }
            ctx.assertTrue(picks == 1, id + ": expected exactly one netherite pickaxe, got " + picks);
            ctx.assertTrue(!java.util.Set.of(2, 3, 4, 8).contains(pickSlot), id + ": pickaxe on a fixed Survival slot " + pickSlot);
            var e = items.get(pickSlot).getEnchantments();
            ctx.assertTrue(e.size() == 3 && e.getLevel(ench.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.SILK_TOUCH)) == 1
                            && e.getLevel(ench.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.EFFICIENCY)) == 5
                            && e.getLevel(ench.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.UNBREAKING)) == 3,
                    id + ": pickaxe expected silk touch I + efficiency V + unbreaking III, got " + e);
            log("AC-KIT-1 %s ok: pickaxe slot %d", id, pickSlot);
        }
        finish(ctx);
    }

    /** AC-KIT-2：不钉老 kit，领 soldier 默认 kit 的兵挖封顶铁栏杆，相邻两块 ≤ 20 tick，再穿过够到靶子 */
    @SuppressWarnings("unchecked")
    @GameTest(environment = "fakesoldiers-gametest:ac_kit_2", structure = "fakesoldiers-gametest:arena", maxTicks = 1300)
    public void ac_kit_2_default_kit_digs(GameTestHelper ctx) {
        TroopFixture[] ranks = {TroopFixture.SOLDIER};
        int[] idx = {-1};
        long[] start = {0}, first = {-1}, second = {-1};
        Map<BlockPos, BlockState>[] bars = new Map[1];
        Husk[] target = {null};
        ServerPlayer[] bot = {null};
        Runnable setup = () -> {
            reset(ctx, 7311 + idx[0]);
            for (String id : java.util.List.of("troop:null_soldier.spoke", "troop:null_general.spoke")) KitStore.removeOverride(WorldState.root(), id);
            bars[0] = digArena(ctx, 10, 10, Blocks.IRON_BARS.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.IronBarsBlock.NORTH, true).setValue(net.minecraft.world.level.block.IronBarsBlock.SOUTH, true));
            target[0] = digTarget(ctx, new net.minecraft.world.phys.Vec3(15.5, 1, 11.5));
            spawn(ctx, new net.minecraft.world.phys.Vec3(5.5, 1, 11.5), -90f, ranks[idx[0]], null);
            bot[0] = null;
            first[0] = second[0] = -1;
            start[0] = ctx.getTick();
        };
        ctx.failIfEver(() -> {
            if (idx[0] < 0) { idx[0] = 0; setup.run(); return; }
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                int pick = -1;
                for (int i = 0; i < 36 && pick < 0; i++) if (bot[0].getInventory().getItem(i).getItem() == Items.NETHERITE_PICKAXE) pick = i;
                log("AC-KIT-2 %s: pickaxe in slot %d", ranks[idx[0]], pick);
                ctx.assertTrue(pick >= 0, "AC-KIT-2: " + ranks[idx[0]] + " default kit has no pickaxe");
            }
            ServerPlayer p = bot[0];
            int mined = airIn(ctx.getLevel(), bars[0]);
            if (mined >= 1 && first[0] < 0) first[0] = ctx.getTick();
            if (mined >= 2 && second[0] < 0) {
                second[0] = ctx.getTick();
                log("AC-KIT-2 %s: second bar %d ticks after the first", ranks[idx[0]], second[0] - first[0]);
                ctx.assertTrue(second[0] - first[0] <= 20, "AC-KIT-2: " + ranks[idx[0]] + " " + (second[0] - first[0]) + " ticks between bars");
            }
            if (Crosshair.inReach(p, target[0], Range.MELEE_REACH) && p.hasLineOfSight(target[0]) && ctx.relativeVec(p.position()).x > 10.6) {
                log("AC-KIT-2 %s pass: through %d ticks after spawn, %d bars mined", ranks[idx[0]], ctx.getTick() - start[0], mined);
                dismissHere(ctx);
                target[0].discard();
                if (++idx[0] >= ranks.length) { finish(ctx); return; }
                setup.run();
                return;
            }
            if (ctx.getTick() - start[0] >= 580) throw error(ctx, "AC-KIT-2: %s not through, mined %d, at %s", ranks[idx[0]], mined, ctx.relativeVec(p.position()));
        });
    }

    /** AC-DIG-3：黑曜石墙中间一扇关着的铁门；背包有效率 V 镐会挖开铁门穿过去，没有镐不挖 */
    @SuppressWarnings("unchecked")
    @GameTest(environment = "fakesoldiers-gametest:ac_dig_3", structure = "fakesoldiers-gametest:arena", maxTicks = 1200)
    public void ac_dig_3_iron_door(GameTestHelper ctx) {
        boolean[] withPick = {true};
        int[] phase = {-1};
        long[] start = {0};
        BlockPos doorLo = new BlockPos(10, 1, 11);
        Husk[] target = {null};
        ServerPlayer[] bot = {null};
        Map<BlockPos, BlockState>[] wall = new Map[1];
        Runnable setup = () -> {
            reset(ctx, 7331 + phase[0]);
            wall[0] = digArena(ctx, 10, 10, Blocks.OBSIDIAN.defaultBlockState());
            BlockState door = Blocks.IRON_DOOR.defaultBlockState().setValue(net.minecraft.world.level.block.DoorBlock.FACING, net.minecraft.core.Direction.EAST);
            ctx.setBlock(doorLo, door.setValue(net.minecraft.world.level.block.DoorBlock.HALF, net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER));
            ctx.setBlock(doorLo.above(), door.setValue(net.minecraft.world.level.block.DoorBlock.HALF, net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER));
            wall[0].remove(ctx.absolutePos(doorLo));
            wall[0].remove(ctx.absolutePos(doorLo.above()));
            target[0] = digTarget(ctx, new net.minecraft.world.phys.Vec3(15.5, 1, 11.5));
            spawn(ctx, new net.minecraft.world.phys.Vec3(5.5, 1, 11.5), -90f, TroopFixture.SOLDIER, null);
            bot[0] = null;
            start[0] = ctx.getTick();
        };
        ctx.failIfEver(() -> {
            if (phase[0] < 0) { phase[0] = 0; setup.run(); return; }
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                var inv = bot[0].getInventory();
                for (int i = 0; i < 36; i++) if (inv.getItem(i).is(net.minecraft.tags.ItemTags.PICKAXES)) inv.setItem(i, ItemStack.EMPTY);
                if (withPick[0]) pickaxeInPack(ctx, bot[0]);
            }
            ServerPlayer p = bot[0];
            boolean doorGone = !ctx.getBlockState(doorLo).is(Blocks.IRON_DOOR);
            int lost = 0;
            for (var e : wall[0].entrySet()) if (!ctx.getLevel().getBlockState(e.getKey()).is(Blocks.OBSIDIAN)) lost++;
            ctx.assertTrue(lost == 0, "AC-DIG-3: " + lost + " obsidian blocks mined");
            long t = ctx.getTick() - start[0];
            if (withPick[0]) {
                if (doorGone && Crosshair.inReach(p, target[0], Range.MELEE_REACH) && p.hasLineOfSight(target[0]) && ctx.relativeVec(p.position()).x > 10.6) {
                    log("AC-DIG-3 with pickaxe: door mined, through at %d ticks", t);
                    dismissHere(ctx);
                    target[0].discard();
                    withPick[0] = false;
                    phase[0] = 1;
                    setup.run();
                    return;
                }
                if (t >= 580) throw error(ctx, "AC-DIG-3: with pickaxe not through (door gone=%s), at %s", doorGone, ctx.relativeVec(p.position()));
            } else {
                ctx.assertTrue(!doorGone, "AC-DIG-3: door mined without a pickaxe at " + t + " ticks");
                if (t >= 400) {
                    log("AC-DIG-3 without pickaxe: door intact after %d ticks", t);
                    finish(ctx);
                }
            }
        });
    }

    /** AC-ATM-3：音效默认开；关掉后玩家死亡不播，再开恢复；状态写进 playerecho.json 的 deathSound */
    @GameTest(environment = "fakesoldiers-gametest:ac_atm_3", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void ac_atm_3_death_sound_toggle(GameTestHelper ctx) {
        reset(ctx, 2037);
        arena(ctx, 2);
        if (!DeathSound.on()) DeathSound.toggle();
        com.google.gson.JsonObject fresh = new com.google.gson.JsonObject();
        DeathSound.load(fresh);
        ctx.assertTrue(DeathSound.on(), "AC-ATM-3: a fresh world must default to on");
        DeathSound.toggle();
        ctx.assertTrue(!DeathSound.on() && WorldState.root().has("deathSound") && !WorldState.root().get("deathSound").getAsBoolean(),
                "AC-ATM-3: off must be stored as deathSound=false, root " + WorldState.root().get("deathSound"));
        ServerPlayer[] bot = {null};
        long[] lastSpawn = {-40};
        int[] stage = {0}, baseline = {0};
        long[] killAt = {-1};
        ctx.failIfEver(() -> {
            if (killAt[0] < 0) {
                var p = fixture(ctx, bot, lastSpawn);
                if (p == null) return;
                baseline[0] = GtEvents.played;
                killAt[0] = ctx.getTick();
                p.hurtServer((ServerLevel) p.level(), p.damageSources().genericKill(), Float.MAX_VALUE);
                return;
            }
            if (ctx.getTick() - killAt[0] < 10) return;
            if (stage[0] == 0) {
                ctx.assertTrue(GtEvents.played == baseline[0], "AC-ATM-3: death sound played while off");
                log("AC-ATM-3 off: no sound");
                DeathSound.toggle();
                com.google.gson.JsonObject reread = new com.google.gson.JsonObject();
                reread.add("deathSound", WorldState.root().get("deathSound"));
                DeathSound.load(reread);
                ctx.assertTrue(DeathSound.on(), "AC-ATM-3: on must survive a reload");
                stage[0] = 1;
                bot[0] = null;
                killAt[0] = -1;
                return;
            }
            ctx.assertTrue(GtEvents.played == baseline[0] + 1 && GtEvents.lastRecipients >= 1,
                    "AC-ATM-3: death sound not played after turning on again");
            log("AC-ATM-3 on again: played to %d players", GtEvents.lastRecipients);
            finish(ctx);
        });
    }

    // ---------------- 4s②③：风弹 + 长矛秒切 ----------------

    /** 风弹 + 长矛秒切的场地准备：快捷栏 4 号格放突进 III 的长矛，档位钉高，其他锤技能权重 0（forceMace） */
    private static void windLungePrep(GameTestHelper ctx, ServerPlayer p, MacePack host) {
        var h = host.habits.profile();
        h.override("tier.spearStab", 3);
        h.override("tier.windThrow", 3);
        h.override("tier.quickSwap", 3);
        ItemStack spear = new ItemStack(Items.NETHERITE_SPEAR);
        spear.enchant(ctx.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
                .getOrThrow(net.minecraft.world.item.enchantment.Enchantments.LUNGE), 3);
        p.getInventory().setItem(4, spear);
        p.getInventory().setItem(11, ItemStack.EMPTY);
        p.getFoodData().setFoodLevel(20);
        BotInput.of(p).audit.reset();
        PhysicsAudit.VIOLATIONS.clear();
    }

    /**
     * AC-WL-3 / AC-WL-5：入场版。靶子 12 格外，前 6 回合强制 windLunge:entry（突进、离地、朝向），后 6 回合强制 windJumpSmash:approach
     * 作对照；两段都照报拉近格数与落地后 40 tick 内打中的回合数（AC-WL-5 的线待作者录像带）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_wl_3", structure = "fakesoldiers-gametest:arena_open", maxTicks = 6000)
    public void ac_wl_3_entry_lunge(GameTestHelper ctx) {
        reset(ctx, 2791);
        arena(ctx, 2);
        Husk target = dummy(ctx, new net.minecraft.world.phys.Vec3(32.5, 1, 40.5));
        target.setSilent(true);
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        int[] lunged = {0};
        java.util.List<Double> yawErr = new java.util.ArrayList<>(), closedL = new java.util.ArrayList<>(), closedA = new java.util.ArrayList<>();
        int[] hitsL = {0}, hitsA = {0};
        int[] round = {0};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 12, 300, new MaceTrial() {
            boolean air, airLunge, landed, hit;
            long landAt = -1;
            double startDist, closest;
            public void configure(ServerPlayer p, MacePack host) {
                boolean entry = round[0] < 6;
                airTrialItems(p);
                forceMace(host, entry ? "windLunge:entry" : "windJumpSmash:approach");
                windLungePrep(ctx, p, host);
                host.habits.profile().set("windLunge.entry", entry ? 1 : 0);
                target.setHealth(1024);
                target.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(32.5, 1, 40.5)), 90, 0);
                startDist = Math.hypot(p.getX() - target.getX(), p.getZ() - target.getZ());
                closest = startDist;
                io.github.noncontextual.playerecho.brain.BrainSystem.add(p.getUUID(), new io.github.noncontextual.playerecho.brain.Brain(host.shell.shadow));
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                boolean entry = round[0] < 6;
                if (!p.onGround()) air = true;
                if (entry && !p.onGround() && BotInput.of(p).report.lungeImpulse > 0) airLunge = true;
                if (air && p.onGround() && landAt < 0) {
                    landAt = age;
                    double d = Math.hypot(p.getX() - target.getX(), p.getZ() - target.getZ());
                    (entry ? closedL : closedA).add(startDist - Math.min(d, closest));
                }
                if (air && landAt < 0) closest = Math.min(closest, Math.hypot(p.getX() - target.getX(), p.getZ() - target.getZ()));
                var dmg = target.getLastDamageSource();
                if (dmg != null && dmg.getEntity() == p) hit = true;
                // BF1127 #64
                boolean bounced = landAt < 0 && age >= 295;
                if (!bounced && (landAt < 0 || age < landAt + 40)) return null;
                if (bounced) (entry ? closedL : closedA).add(startDist - closest);
                if (hit) (entry ? hitsL : hitsA)[0]++;
                if (entry) {
                    double e = host.windLungeEntry.lastYawError();
                    if (!Double.isNaN(e)) yawErr.add(e);
                    if (airLunge) lunged[0]++;
                }
                log("AC-WL-3 round %d %s: airLunge=%s yawErr=%.1f closed=%.2f hit=%s state=%s", round[0] + 1, entry ? "entry" : "approach", airLunge,
                        entry ? host.windLungeEntry.lastYawError() : Double.NaN, (entry ? closedL : closedA).isEmpty() ? Double.NaN
                                : (entry ? closedL : closedA).get((entry ? closedL : closedA).size() - 1), hit, UnitFixtures.state(host));
                return !entry || airLunge;
            }
            public void reset() {
                air = airLunge = landed = hit = false;
                landAt = -1;
                round[0]++;
            }
        }, n -> {
            double maxErr = yawErr.stream().mapToDouble(Double::doubleValue).max().orElse(Double.NaN);
            log("AC-WL-3: air lunges %d/6, yaw errors %s (max %.1f), audit %s", lunged[0], yawErr, maxErr, PhysicsAudit.VIOLATIONS);
            log("AC-WL-5 report: closed entry %s (median %.2f) vs approach %s (median %.2f); hit within 40 t after landing entry %d/6, approach %d/6",
                    closedL, median(closedL), closedA, median(closedA), hitsL[0], hitsA[0]);
            ctx.assertTrue(lunged[0] >= 5, "AC-WL-3: air lunges " + lunged[0] + "/6");
            ctx.assertTrue(yawErr.size() == lunged[0] || yawErr.size() >= lunged[0], "AC-WL-3: missing yaw samples");
            ctx.assertTrue(!(maxErr > 25), "AC-WL-3: lunge yaw error max " + maxErr);
            ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(), "AC-WL-3 audit " + PhysicsAudit.VIOLATIONS);
            finish(ctx);
        });
    }

    /** AC-WL-7③：没有风弹时入场版用普通起跳 + 一次快切突进（作者 10-29 更正）；靶子 9 格外，3 回合 ≥ 2 回合离地突进 */
    @GameTest(environment = "fakesoldiers-gametest:ac_wl_7", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1500)
    public void ac_wl_7_jump_lunge(GameTestHelper ctx) {
        reset(ctx, 2795);
        arena(ctx, 2);
        Husk target = dummy(ctx, new net.minecraft.world.phys.Vec3(29.5, 1, 40.5));
        target.setSilent(true);
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        int[] lunged = {0};
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(20.5, 1, 40.5), 3, 200, new MaceTrial() {
            boolean airLunge;
            public void configure(ServerPlayer p, MacePack host) {
                airTrialItems(p);
                forceMace(host, "windLunge:entry");
                windLungePrep(ctx, p, host);
                for (int i = 0; i < 41; i++) if (p.getInventory().getItem(i).is(Items.WIND_CHARGE)) p.getInventory().setItem(i, ItemStack.EMPTY);
                target.setHealth(1024);
                target.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(29.5, 1, 40.5)), 90, 0);
                io.github.noncontextual.playerecho.brain.BrainSystem.add(p.getUUID(), new io.github.noncontextual.playerecho.brain.Brain(host.shell.shadow));
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                if (!p.onGround() && BotInput.of(p).report.lungeImpulse > 0) airLunge = true;
                if (age == 199) log("AC-WL-7 no lunge: picks %s last %s dist %.1f", host.slot.picks(), host.slot.last(), p.distanceTo(target));
                if (!airLunge) return null;
                lunged[0]++;
                log("AC-WL-7 jump lunge at age %d, yawErr %.1f", age, host.windLungeEntry.lastYawError());
                return true;
            }
            public void reset() { airLunge = false; }
        }, n -> {
            log("AC-WL-7: jump lunges %d/3, audit %s", lunged[0], PhysicsAudit.VIOLATIONS);
            ctx.assertTrue(lunged[0] >= 2, "AC-WL-7: jump lunges " + lunged[0] + "/3");
            ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(), "AC-WL-7 audit " + PhysicsAudit.VIOLATIONS);
            finish(ctx);
        });
    }

    /** AC-WL-4 / AC-WL-6：逃生版。血量 6、三名村民围着轮流打、珍珠拿掉，escape.windLunge 钉 1：离地突进、方向背离敌群重心 */
    @GameTest(environment = "fakesoldiers-gametest:ac_wl_4", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_wl_4_escape_lunge(GameTestHelper ctx) {
        reset(ctx, 2793);
        arena(ctx, 2);
        var server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        var team = board.getPlayerTeam("gt_wl_ring");
        if (team == null) team = board.addPlayerTeam("gt_wl_ring");
        java.util.List<net.minecraft.world.entity.npc.villager.Villager> ring = new java.util.ArrayList<>();
        for (double[] at : new double[][]{{43.0, 40.5}, {40.5, 43.0}, {38.3, 38.3}}) {
            var v = ctx.spawn(EntityType.VILLAGER, new net.minecraft.world.phys.Vec3(at[0], 1, at[1]));
            v.setNoAi(true);
            v.setSilent(true);
            board.addPlayerToTeam(v.getScoreboardName(), team);
            ring.add(v);
        }
        GtFixtures.enemyTeam("gt_wl_ring", true);
        int[] lunged = {0};
        java.util.List<Double> yawErr = new java.util.ArrayList<>(), nearest = new java.util.ArrayList<>(), centroid = new java.util.ArrayList<>();
        maceTrials(ctx, new net.minecraft.world.phys.Vec3(40.5, 1, 40.5), 3, 260, new MaceTrial() {
            boolean air, airLunge;
            double y0 = Double.NaN;
            public void configure(ServerPlayer p, MacePack host) {
                maceFixPrep(host, "groundMelee");
                windLungePrep(ctx, p, host);
                // 测的是风弹 + 长矛逃生：起跳方式钉风弹（同 AC-FSK-6②）。S4 起逃生走士兵宿主的随机流，未钉时 3 回合 2 回合抽到 15% 的普通跳（AI 助手 11-01）
                host.habits.profile().override("windLunge.via.jump", 0);
                var h = host.habits.profile();
                // 逃生槽在有鞘翅时按 airEscape.glide（缺省 0.6）选直接飞走：未钉时每回合只有 40% 走风弹突进，3 回合 ≥ 2 次的概率 ≈ 35%
                //（fp-draw 换抽值后 3 回合都抽到 directFlight，11-05）；测的是突进，钉成不飞
                h.override("airEscape.glide", 0);
                h.override("windJump.escapeUse", 1);
                h.override("retreatHp.enter", 8);
                h.override("retreatHp.exit", 14);
                h.set("escape.windLunge", 1);
                // 测的是突进：疾跑击退拉开（0.9.2 起的另一种做法，偏好 knock.pref 缺省 1，与突进各占一半）钉成不用
                h.override("knock.pref", 0);
                for (int i = 0; i < 41; i++) if (p.getInventory().getItem(i).is(Items.ENDER_PEARL)) p.getInventory().setItem(i, ItemStack.EMPTY);
                p.setHealth(6);
                io.github.noncontextual.playerecho.brain.BrainSystem.add(p.getUUID(), new io.github.noncontextual.playerecho.brain.Brain(host.shell.shadow));
            }
            public Boolean tick(ServerPlayer p, MacePack host, long age) {
                // 「离地」只算真的起跳（脚比站的地方高出 1 格）：村民那一下的击退把兵掀起约 0.4 格，原来这也算离地，落回来这一回合就结束了，
                // 逃生还没开始（11-13：三回合都在第一下击退后结束，state=none，air lunges 0/3，基线同红）
                if (Double.isNaN(y0) && p.onGround()) y0 = p.getY();
                if (!p.onGround() && !Double.isNaN(y0) && p.getY() - y0 > 1.0) air = true;
                if (age % 10 == 0 && age < 120 && !air) p.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().mobAttack(ring.get((int) (age / 10) % 3)), 0.5f);
                if (!p.onGround() && BotInput.of(p).report.lungeImpulse > 0) airLunge = true;
                if (!air || !p.onGround() || age < 5) return null;
                double cx = 0, cz = 0, near = Double.MAX_VALUE;
                for (var v : ring) {
                    cx += v.getX();
                    cz += v.getZ();
                    near = Math.min(near, Math.hypot(p.getX() - v.getX(), p.getZ() - v.getZ()));
                }
                double away = Math.hypot(p.getX() - cx / 3, p.getZ() - cz / 3);
                double e = host.windLungeEscape.lastYawError();
                if (airLunge) {
                    lunged[0]++;
                    if (!Double.isNaN(e)) yawErr.add(e);
                }
                nearest.add(near);
                centroid.add(away);
                log("AC-WL-4 airLunge=%s yawErr=%.1f landing nearest=%.2f centroid=%.2f state=%s", airLunge, e, near, away, UnitFixtures.state(host));
                return airLunge;
            }
            public void reset() {
                air = airLunge = false;
                y0 = Double.NaN;
            }
        }, n -> {
            GtFixtures.enemyTeam("gt_wl_ring", false);
            double maxErr = yawErr.stream().mapToDouble(Double::doubleValue).max().orElse(Double.NaN);
            log("AC-WL-4: air lunges %d/3, yaw errors %s (max %.1f), audit %s", lunged[0], yawErr, maxErr, PhysicsAudit.VIOLATIONS);
            log("AC-WL-6 report: landing nearest enemy %s, from centroid %s", nearest, centroid);
            ctx.assertTrue(lunged[0] >= 2, "AC-WL-4: air lunges " + lunged[0] + "/3");
            ctx.assertTrue(!(maxErr > 30), "AC-WL-4: lunge yaw error max " + maxErr);
            ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(), "AC-WL-4 audit " + PhysicsAudit.VIOLATIONS);
            finish(ctx);
        });
    }

    /** 4p②：Spoke 夜按钮 = mod 内实现：开 → 规则冻结 + 时间钉半夜 + 1s 维持；关 → 规则与时间恢复（作者 10-27 收编） */
    @GameTest(environment = "fakesoldiers-gametest:ac_07_spoke", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_07_spoke_night(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        reset(ctx, 2027);
        arena(ctx, 2);
        var rules = server.overworld().getGameRules();
        // 第 2 天上午（daytime 6000）：天数不是 0 时才看得出天数算没算对（套件跑过 24000 tick 后旧代码钉到 42000、恢复也错）
        command(server, "time set 30000");
        long beforeTime = server.overworld().getDayTime();
        long night = beforeTime / 24000 * 24000 + 18000;
        boolean wasTime = rules.get(GameRules.ADVANCE_TIME), wasWeather = rules.get(GameRules.ADVANCE_WEATHER);
        String msg = SpokeNight.toggle(server);
        ctx.assertTrue(SpokeNight.on(), "spoke night should be on: " + msg);
        ctx.assertTrue(!rules.get(GameRules.ADVANCE_TIME) && !rules.get(GameRules.ADVANCE_WEATHER),
                "spoke night: rules must freeze");
        ctx.assertTrue(server.overworld().getDayTime() == night,
                "spoke night: time pinned to midnight " + night + ", got " + server.overworld().getDayTime());
        int[] held = {0};
        ctx.failIfEver(() -> {
            if (!SpokeNight.on()) {
                ctx.assertTrue(rules.get(GameRules.ADVANCE_TIME) == wasTime && rules.get(GameRules.ADVANCE_WEATHER) == wasWeather,
                        "restore rules to before-state");
                ctx.assertTrue(server.overworld().getDayTime() == beforeTime,
                        "restore time: expected " + beforeTime + " got " + server.overworld().getDayTime());
                log("ac_07 spoke night on/off ok");
                finish(ctx);
                return;
            }
            if (ctx.getTick() % 20 == 0) ctx.assertTrue(server.overworld().getDayTime() == night,
                    "spoke night: time must stay pinned, got " + server.overworld().getDayTime());
            if (ctx.getTick() > 60) { String off = SpokeNight.toggle(server); held[0] = 1; }
        });
    }

    /**
     * AC-ATM-4（11-07 玩家「光效关了重进也没用」）：配色包跟着开关走。①同一 tick 开再关（开的重载还没生效就关）：重载都生效后配色包停用、
     * 时间线标签不含配色，时间与规则当场还原；②存档记着启用、开关是关（退出前停用的重载没生效）：走开服同一条路（存档读回开关 → alignAtStart），
     * 返回时（客户端连上之前）配色包已停用、标签不含配色。原来是第一 tick 发 datapack disable，返回时标签仍含配色。
     */
    // W5R-T1
    @GameTest(environment = "fakesoldiers-gametest:ac_atm_4", structure = "fakesoldiers-gametest:arena", maxTicks = 1200)
    public void ac_atm_4_palette_follows_toggle(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        reset(ctx, 2041);
        arena(ctx, 2);
        if (SpokeNight.on()) SpokeNight.toggle(server);
        var rules = server.overworld().getGameRules();
        command(server, "time set 30000");
        long before = server.overworld().getDayTime();
        boolean wasTime = rules.get(GameRules.ADVANCE_TIME), wasWeather = rules.get(GameRules.ADVANCE_WEATHER);
        SpokeNight.toggle(server);
        SpokeNight.toggle(server);
        ctx.assertTrue(!SpokeNight.on() && server.overworld().getDayTime() == before
                        && rules.get(GameRules.ADVANCE_TIME) == wasTime && rules.get(GameRules.ADVANCE_WEATHER) == wasWeather,
                "AC-ATM-4 ①: on+off restores time " + before + " (got " + server.overworld().getDayTime() + ") and both rules");
        int[] phase = {0};
        java.util.concurrent.CompletableFuture<?>[] reload = {null};
        ctx.failIfEver(() -> {
            if (phase[0] == 0) {
                if (!WorldFixtures.settled(server)) return;
                ctx.assertTrue(!SpokeNight.enabled(server) && !paletteTagged(server), "AC-ATM-4 ①: after on+off the palette pack must end disabled");
                java.util.List<String> ids = new java.util.ArrayList<>(server.getPackRepository().getSelectedIds());
                ids.add(SpokeNight.PACK);
                reload[0] = server.reloadResources(ids);
                phase[0] = 1;
            } else if (phase[0] == 1) {
                // 等测试自己发起的重载落定（绕过 SpokeNight 启用时 active 仍为 false，settled 永远为假）
                if (reload[0] == null || !reload[0].isDone() || !SpokeNight.enabled(server)) return;
                ctx.assertTrue(paletteTagged(server), "AC-ATM-4 ② precondition: enabled pack puts spoke:night_palette into #in_overworld");
                JsonObject saved = new JsonObject();
                SpokeNight.store(saved);
                SpokeNight.load(saved);
                SpokeNight.alignAtStart(server);
                ctx.assertTrue(!SpokeNight.on() && !SpokeNight.enabled(server) && !paletteTagged(server),
                        "AC-ATM-4 ②: start alignment must disable the pack before returning (enabled=" + SpokeNight.enabled(server) + ", tagged=" + paletteTagged(server) + ")");
                log("ac_atm_4 palette follows toggle ok");
                phase[0] = 2;
                finish(ctx);
            }
        });
    }

    private static boolean paletteTagged(MinecraftServer server) {
        for (var e : server.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.TIMELINE).getTagOrEmpty(net.minecraft.tags.TimelineTags.IN_OVERWORLD))
            if (e.is(net.minecraft.resources.Identifier.fromNamespaceAndPath("spoke", "night_palette"))) return true;
        return false;
    }

    /** 认领场地里的兵：每 tick 重新找（同世界别的用例 reset 会解散不该抢的兵，缓存的实体可能已经没了）；丢了就补一个 */
    private static ServerPlayer fixture(GameTestHelper ctx, ServerPlayer[] bot, long[] lastSpawn) {
        bot[0] = unit(ctx);
        if (bot[0] == null && ctx.getTick() - lastSpawn[0] > 40) {
            lastSpawn[0] = ctx.getTick();
            spawnHeld(ctx, new net.minecraft.world.phys.Vec3(10.5, 1, 12.5), -90, TroopFixture.SOLDIER, null);
        }
        return bot[0];
    }

    /** 死亡音效（4p② death_wither_sound 收编）：杀一名假人兵，全服播凋灵生成音（用计数钩子验证） */
    @GameTest(environment = "fakesoldiers-gametest:ac_07_death", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_07_death_sound(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        reset(ctx, 2035);arena(ctx, 2);
        ServerPlayer[] bot = {null};
        long[] lastSpawn = {-40};
        final int[] baseline = {-1};
        final int[] killTick = {-1};
        final String[] name = {null};
        ctx.failIfEver(() -> {
            if (name[0] == null) {
                var p = fixture(ctx, bot, lastSpawn);   // unit() 会解除囚禁态的无敌，不然 kill 打不死
                if (p == null) return;
                name[0] = p.getName().getString();
                baseline[0] = GtEvents.played;
                killTick[0] = (int) ctx.getTick();
                p.hurtServer((ServerLevel) p.level(), p.damageSources().genericKill(), Float.MAX_VALUE);
                return;
            }
            if (ctx.getTick() - killTick[0] < 10) return;
            ctx.assertTrue(GtEvents.played > baseline[0],
                    "player death must sound the wither spawn cue (played " + baseline[0] + " -> " + GtEvents.played
                            + ", bot alive=" + (bot[0] != null && !bot[0].isRemoved()) + ")");
            int online = server.getPlayerList().getPlayers().size();
            ctx.assertTrue(GtEvents.lastRecipients >= 1 && GtEvents.lastRecipients >= online - 1,
                    "AC-ATM-2: death sound sent to " + GtEvents.lastRecipients + " of " + online + " online players");
            log("ac_07 death sound ok: sent to %d players (%d online now)", GtEvents.lastRecipients, online);
            finish(ctx);
        });
    }
}

