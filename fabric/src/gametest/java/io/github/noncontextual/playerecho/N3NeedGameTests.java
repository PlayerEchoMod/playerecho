package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.SoldierHost;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.UUID;

/**
 * N3 需要层（docs/design/n3_need_layer.md §4，AC-N3-1..6）。残血夹具：血 7.5（逃逸线钉 8 以下 = lowHp、回血线钉 10 以下 = lowHealth，
 * 扛得住珍珠落地的 5 点）、快捷栏 剑 / 金苹果（/ 珍珠），胸甲换铁甲（没有鞘翅），副手空；靶子是不动的尸壳。需要读 BrainSystem.why 的 need 字段
 */
public class N3NeedGameTests {
    static final String ENV = "fakesoldiers-gametest:ac_n3_need";
    static final int APPLES = 16, PEARLS = 16;
    /** 换 kit 后背包整理要连续空闲几 tick 才压血（R6-9：一笔整理结束到下一笔应急拿武器开始之间有 1 tick 空着） */
    static final int LOADOUT_IDLE = 5;

    /** 清背包，快捷栏 0 剑、1 金苹果、2 珍珠（pearls 时）；没有鞘翅 / 风弹 */
    static void kit(ServerPlayer p, boolean pearls) {
        p.getInventory().clearContent();
        p.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
        p.getInventory().setItem(1, new ItemStack(Items.GOLDEN_APPLE, APPLES));
        if (pearls) p.getInventory().setItem(2, new ItemStack(Items.ENDER_PEARL, PEARLS));
        p.getInventory().setSelectedSlot(0);
        p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        p.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
    }

    /** 回血线 10 / 14、逃逸线 8 / 12、珍珠拉开必掷中；血压到 7.5 */
    static void lowHp(ServerPlayer p) {
        var h = NullArmy.unitOf(p).habits.profile();
        h.override("healAt.enter", 10);
        h.override("healAt.exit", 14);
        h.override("retreatHp.enter", 8);
        h.override("retreatHp.exit", 12);
        h.override("escapePearl.use", 1.0);
        p.setHealth(7.5f);
    }

    /**
     * 开吃空档的远门压到 2 格：敌人在 2 格外就能就地开吃（只测需要的取舍，不测拉开）；吃的时候不走。敌人在放下距离（eatInterrupt.dist）内就地吃完，
     * 靠承诺 1（生效打断线 = k × commit.eat，D3）：钉 commit.eat = 1
     */
    static void eatInPlace(ServerPlayer p) {
        var h = NullArmy.unitOf(p).habits.profile();
        h.override("gapGate.far", 2);
        h.override("heal.moveWhileEating", "none");
        h.override("commit.eat", 1);
    }

    static String need(ServerPlayer p) {
        var w = BrainSystem.why(p.getUUID());
        return w == null || w.need() == null ? "-" : w.need();
    }

    static boolean eating(ServerPlayer p) {
        return p.isUsingItem() && p.getUseItem().is(Items.GOLDEN_APPLE);
    }

    static int count(ServerPlayer p, net.minecraft.world.item.Item item) {
        return SoldierGameTests.count(p, s -> s.is(item));
    }

    /** 敌人跟到兵 dist 格（水平），兵往哪退都跟上 */
    static void follow(Husk husk, ServerPlayer p, double dist) {
        Vec3 bp = p.position(), hp = husk.position();
        Vec3 d = new Vec3(hp.x - bp.x, 0, hp.z - bp.z);
        if (Math.abs(d.horizontalDistance() - dist) < 0.3) return;
        Vec3 to = bp.add((d.horizontalDistance() < 1e-3 ? new Vec3(1, 0, 0) : d.normalize()).scale(dist));
        husk.snapTo(to.x, bp.y, to.z, husk.getYRot(), husk.getXRot());
    }

    /** 每 tick 记左键出手（SoldierHost 的 clickProbes，每个用例一份），测试结束移除自己那一份 */
    static final class Swings {
        private java.util.function.BiConsumer<UUID, String> probe;
        int n;

        void watch(UUID me) {
            probe = (id, owner) -> {
                if (id.equals(me)) n++;
            };
            GtInput.clickProbes.add(probe);
        }

        void restore() {
            if (probe != null) GtInput.clickProbes.remove(probe);
        }
    }

    /** AC-N3-1：残血、敌人 3 格、有珍珠与金苹果、未在吃 → 先珍珠（避险），落地后吃（回血），之后才交战（打） */
    @GameTest(environment = "fakesoldiers-gametest:ac_n3_1_pearl_then_eat_then", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void n3_1_pearl_then_eat_then_fight(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 31001);
        SoldierGameTests.arena(ctx, 6);
        Vec3 at = new Vec3(20.5, 1, 30.5);
        Husk husk = SoldierGameTests.dummy(ctx, at.add(3, 0, 0));
        husk.setSilent(true);
        SoldierGameTests.spawnHeld(ctx, at, -90, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] start = {-1}, pearlAt = {-1}, eatAt = {-1}, healedAt = {-1}, swingAt = {-1};
        int[] swingsBeforePearl = {0}, swingsBeforeHealed = {0};
        boolean[] avoid = {false};
        Swings swings = new Swings();
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                ServerPlayer p = SoldierGameTests.unit(ctx);
                if (p == null) return;
                bot[0] = p;
                start[0] = ctx.getTick();
                kit(p, true);
                lowHp(p);
                swings.watch(p.getUUID());
                return;
            }
            ServerPlayer p = bot[0];
            long t = ctx.getTick() - start[0];
            if (need(p).startsWith("AVOID")) avoid[0] = true;
            if (pearlAt[0] < 0) {
                follow(husk, p, 3);
                swingsBeforePearl[0] = swings.n;
                if (count(p, Items.ENDER_PEARL) < PEARLS) pearlAt[0] = t;
            }
            if (pearlAt[0] >= 0 && eatAt[0] < 0 && eating(p)) eatAt[0] = t;
            // 吃下第一个苹果后回满血：回血满足，接下来是打
            if (eatAt[0] >= 0 && healedAt[0] < 0 && !p.isUsingItem() && count(p, Items.GOLDEN_APPLE) < APPLES) {
                swingsBeforeHealed[0] = swings.n;
                p.setHealth(20);
                healedAt[0] = t;
            }
            if (healedAt[0] >= 0 && swingAt[0] < 0 && swings.n > swingsBeforeHealed[0]) swingAt[0] = t;
            boolean done = swingAt[0] >= 0;
            if (!done && t < 900) {
                ctx.assertTrue(pearlAt[0] >= 0 || t < 100, "AC-N3-1: no pearl within 100 ticks (need " + need(p) + ", avoid seen " + avoid[0] + ")");
                return;
            }
            swings.restore();
            SoldierGameTests.log("AC-N3-1 pearl@%d eat@%d healed@%d swing@%d swingsBeforePearl=%d swingsPearlToHealed=%d avoidSeen=%s",
                    pearlAt[0], eatAt[0], healedAt[0], swingAt[0], swingsBeforePearl[0], swingsBeforeHealed[0] - swingsBeforePearl[0], avoid[0]);
            // 11-05 晚：珍珠逃生同时是回血的「拉开再吃」（brain_model §5，MountRole 可跨需要），珍珠在 AVOID 或 HEAL 下扔出都对；断言改为顺序：先珍珠、再吃、回血前不出手
            ctx.assertTrue(pearlAt[0] >= 0 && eatAt[0] > pearlAt[0] && swingsBeforeHealed[0] == 0, "AC-N3-1: expected pearl, then eat, no swing before healed");
            ctx.assertTrue(pearlAt[0] >= 0 && eatAt[0] > pearlAt[0], "AC-N3-1: pearl then eat expected (pearl@" + pearlAt[0] + " eat@" + eatAt[0] + ")");
            ctx.assertTrue(swingsBeforeHealed[0] == swingsBeforePearl[0], "AC-N3-1: swung " + (swingsBeforeHealed[0] - swingsBeforePearl[0]) + " times between the pearl and the end of eating");
            ctx.assertTrue(done, "AC-N3-1: no swing after eating within 900 ticks (need " + need(p) + ")");
            husk.discard();
            SoldierGameTests.finish(ctx);
        });
    }

    /**
     * AC-N3-2：同 AC-N3-1 的残血与珍珠，敌人先在 16 格外（开吃），吃过一半时贴到 3 格并算被连击（连续受击触发线钉 0：comboed 恒成立，
     * 避险 1.5 > 回血在吃 1.0 + 余量 0.1）：承诺强度高的兵（commit.eat 1）吃完再珍珠；低的（commit.eat 0）放下苹果先珍珠
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_n3_2_high_commitment_fin", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void n3_2_high_commitment_finishes_the_apple(GameTestHelper ctx) {
        commitment(ctx, 31002, 1.0);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_n3_2_low_commitment_drop", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void n3_2_low_commitment_drops_the_apple(GameTestHelper ctx) {
        commitment(ctx, 31012, 0.0);
    }

    private static void commitment(GameTestHelper ctx, long seed, double commit) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.arena(ctx, 6);
        Vec3 at = new Vec3(10.5, 1, 30.5);
        Husk husk = SoldierGameTests.dummy(ctx, at.add(16, 0, 0));
        husk.setSilent(true);
        SoldierGameTests.spawnHeld(ctx, at, -90, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] start = {-1}, closeAt = {-1}, pearlAt = {-1}, eatenAt = {-1};
        int[] apples = {-1};
        String tag = "AC-N3-2 commit.eat=" + commit;
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                ServerPlayer p = SoldierGameTests.unit(ctx);
                if (p == null) return;
                bot[0] = p;
                start[0] = ctx.getTick();
                kit(p, true);
                lowHp(p);
                var h = NullArmy.unitOf(p).habits.profile();
                h.override("commit.eat", commit);
                h.override("escapeExtraTrigger.hitsInRow", 0);
                return;
            }
            ServerPlayer p = bot[0];
            long t = ctx.getTick() - start[0];
            if (closeAt[0] < 0) {
                follow(husk, p, 16);
                ctx.assertTrue(t < 300, tag + ": never ate past half with the enemy far (need " + need(p) + ")");
                if (!eating(p) || p.getUseItemRemainingTicks() >= 16) return;
                closeAt[0] = t;
                apples[0] = count(p, Items.GOLDEN_APPLE);
            }
            if (pearlAt[0] < 0) follow(husk, p, 3);
            if (eatenAt[0] < 0 && count(p, Items.GOLDEN_APPLE) < apples[0]) eatenAt[0] = t;
            if (pearlAt[0] < 0 && count(p, Items.ENDER_PEARL) < PEARLS) pearlAt[0] = t;
            if (pearlAt[0] < 0 && t - closeAt[0] < 200) return;
            SoldierGameTests.log("%s close@%d eaten@%d pearl@%d need=%s", tag, closeAt[0], eatenAt[0], pearlAt[0], need(p));
            // 作者 11-08「满血不扔，血低才扔」：承诺强的吃完这口后血量回到逃逸线 / 回血线之上，被连击也不再扔珍珠（改前判据要它吃完再扔）；
            // 测的仍是承诺锁：先吃完、没在吃到一半时扔
            if (commit > 0.5)
                ctx.assertTrue(eatenAt[0] >= 0 && (pearlAt[0] < 0 || eatenAt[0] <= pearlAt[0]), tag + ": high commitment must finish the apple before any pearl (eaten@" + eatenAt[0] + " pearl@" + pearlAt[0] + ")");
            else ctx.assertTrue(pearlAt[0] >= 0, tag + ": no pearl within 200 ticks of the enemy closing in (need " + need(p) + ")");
            if (commit <= 0.5)
                ctx.assertTrue(eatenAt[0] < 0 || eatenAt[0] > pearlAt[0], tag + ": low commitment must drop the apple and pearl first (eaten@" + eatenAt[0] + " pearl@" + pearlAt[0] + ")");
            husk.discard();
            SoldierGameTests.finish(ctx);
        });
    }

    /**
     * AC-N3-6：跟随首领、到阵位后视距圈内出现敌人 → 当前需要变成打（命令挂起，§5 第 5 行），把它打死；之后回到阵位（命令恢复），
     * 归位后当前需要不再是打。首领站着不动（跟随不移动 = 闲置或执行命令都算归队前的需要）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_n3_6_follow_fight_then_r", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1300)
    public void n3_6_follow_fight_then_regroup(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 31006);
        var server = ctx.getLevel().getServer();
        String[] name = {null}, before = {null};
        int[] phase = {0}, settled = {0}, fightTicks = {0};
        Husk[] mob = {null};
        LeaderPanelGameTests.run(ctx, "gt_n3_follow", (leader, tick) -> {
            try {
                ctx.assertTrue(tick < 1200, "AC-N3-6 timeout phase=" + phase[0] + " fightTicks=" + fightTicks[0]);
                if (phase[0] == 0) {
                    SoldierGameTests.arena(ctx, 6);
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(13.5, 1, 12.5)), -90,
                            TroopFixture.SOLDIER, leader.getUUID(), false, 1), "spawn following soldier");
                    name[0] = BotSpawning.lastSpawned;
                    phase[0] = 1;
                    return false;
                }
                var unit = NullArmy.units().get(name[0]);
                var actor = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
                if (actor == null || actor.tickCount < 6 || BrainProbe.of(unit).legacy("shadow",Soldier.class) == null || HostFetch.of(actor).busy()) return false;
                if (phase[0] == 1) {
                    actor.getInventory().clearContent();
                    actor.getInventory().setItem(0, new ItemStack(Items.NETHERITE_SWORD));
                    actor.getInventory().setSelectedSlot(0);
                    actor.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
                    phase[0] = 2;
                    return false;
                }
                boolean home = BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class) != null && !BrainProbe.of(unit).legacy("order().move()",Boolean.class) && BrainProbe.of(unit).legacy("order().dest()",io.github.noncontextual.playerecho.brain.core.Vec3.class) != null && !unit.followCombat.returning()
                        && Math.hypot(actor.getX() - BrainProbe.of(unit).legacy("order().dest()",io.github.noncontextual.playerecho.brain.core.Vec3.class).x(), actor.getZ() - BrainProbe.of(unit).legacy("order().dest()",io.github.noncontextual.playerecho.brain.core.Vec3.class).z()) <= unit.habits.profile().num("regroup.followRadius", 2.5);
                settled[0] = home ? settled[0] + 1 : 0;
                String need = need(actor);
                if (phase[0] == 2) {
                    if (settled[0] < 20) return false;
                    before[0] = need;
                    ctx.assertTrue(!need.startsWith("FIGHT"), "AC-N3-6: FIGHT before any enemy (" + need + ")");
                    Husk h = ctx.spawn(EntityType.HUSK, ctx.relativeVec(actor.position().add(4, 0, 0)));
                    h.setNoAi(true);
                    h.setPersistenceRequired();
                    h.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                    h.setHealth(6);
                    mob[0] = h;
                    phase[0] = 3;
                    return false;
                }
                if (phase[0] == 3) {
                    if (need.startsWith("FIGHT")) fightTicks[0]++;
                    if (mob[0].isAlive()) return false;
                    ctx.assertTrue(fightTicks[0] > 0, "AC-N3-6: the enemy died but FIGHT was never the current need");
                    phase[0] = 4;
                    return false;
                }
                if (settled[0] < 20) return false;
                ctx.assertTrue(!need.startsWith("FIGHT"), "AC-N3-6: still FIGHT after regrouping (" + need + ")");
                SoldierGameTests.log("AC-N3-6 before=%s fightTicks=%d after=%s", before[0], fightTicks[0], need);
                return true;
            } catch (RuntimeException failure) {
                if (mob[0] != null && mob[0].isAlive()) mob[0].discard();
                throw failure;
            }
        });
    }

    /**
     * AC-N3-3（v3_contracts §6 M5-A 改）：残血、敌人 3 格、没有珍珠 / 鞘翅 / 风弹 → 避险照样可行（不耗道具的疾跑击退 / 步行后撤），当前需要是避险、
     * 先拉开（离开起点 ≥ 3 格、没扔珍珠）再吃。改前：需要层记 AVOID 不可行、原地吃、位移 ≤ 1.5 格（brain_v3_target §9「无道具时疾跑击退与步行后撤是唯一候选」取代）。
     * 夹具（fix-designs R4-5）：不钉 eatInPlace（commit.eat = 1 是旧「原地吃」AC 的遗留，与先拉开再吃冲突）；等情境 hasTarget 成立再压残血，计时从压血那一刻算。
     * R6-9：换完 kit 还要等背包整理空闲（loadout 不在做事务、背包界面关着，连续 IDLE tick）再压血：换 kit 后按排法整理（axeFirst 先把剑 0 挪进背包、
     * 再应急拿回 1）与拉开的取物抢背包，int3h 疾跑击退在剑还在背包那一 tick 失败
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_n3_3_no_escape_gear_eats", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void n3_3_no_escape_gear_gaps_then_eats(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 31003);
        SoldierGameTests.arena(ctx, 6);
        Vec3 at = new Vec3(20.5, 1, 30.5);
        Husk husk = SoldierGameTests.dummy(ctx, at.add(3, 0, 0));
        husk.setSilent(true);
        SoldierGameTests.spawnHeld(ctx, at, -90, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] spawned = {-1}, start = {-1}, eatAt = {-1}, idle = {0};
        Vec3[] from = {null};
        double[] moved = {0};
        String[] gap = {null};
        boolean[] avoid = {false};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                ServerPlayer p = SoldierGameTests.unit(ctx);
                if (p == null) return;
                bot[0] = p;
                spawned[0] = ctx.getTick();
                kit(p, false);
                return;
            }
            ServerPlayer p = bot[0];
            if (start[0] < 0) {
                idle[0] = NullArmy.unitOf(p).shadow.mace.loadout.active() || InventoryInput.inventoryOpen(p) ? 0 : idle[0] + 1;
                if (!BrainProbe.of(p).has("hasTarget") || idle[0] < LOADOUT_IDLE) {
                    ctx.assertTrue(ctx.getTick() - spawned[0] < 200, "AC-N3-3: the husk 3 blocks away never became the target (hasTarget "
                            + BrainProbe.of(p).has("hasTarget") + ") or the loadout never went idle after the kit (idle " + idle[0] + " ticks)");
                    return;
                }
                lowHp(p);
                start[0] = ctx.getTick();
                return;
            }
            long t = ctx.getTick() - start[0];
            if (t == 20) from[0] = p.position();
            if (t < 20) return;
            if (need(p).startsWith("AVOID")) {
                avoid[0] = true;
                String main = BrainProbe.of(p).primarySkill();
                if (gap[0] == null && main != null && (main.startsWith("gap:") || main.equals("retreatGap"))) gap[0] = main;
            }
            if (eatAt[0] < 0 && eating(p)) eatAt[0] = t;
            if (eatAt[0] < 0) {
                Vec3 d = p.position().subtract(from[0]);
                moved[0] = Math.max(moved[0], Math.hypot(d.x, d.z));
            }
            boolean ateOne = eatAt[0] >= 0 && !p.isUsingItem() && count(p, Items.GOLDEN_APPLE) < APPLES;
            if (!ateOne && t < 400) return;
            SoldierGameTests.log("AC-N3-3 avoidSeen=%s gap=%s eat@%d movedBeforeEating=%.2f need=%s", avoid[0], gap[0], eatAt[0], moved[0], need(p));
            ctx.assertTrue(avoid[0], "AC-N3-3: AVOID never became the current need (no-item gap techniques keep it feasible)");
            ctx.assertTrue(gap[0] != null, "AC-N3-3: no item-free gap technique (sprint knockback / walking retreat) was chosen under AVOID");
            ctx.assertTrue(count(p, Items.ENDER_PEARL) == 0, "AC-N3-3: fixture has no pearls");
            ctx.assertTrue(moved[0] >= 3, "AC-N3-3: moved only " + moved[0] + " blocks before eating (gap first)");
            ctx.assertTrue(ateOne, "AC-N3-3: did not finish an apple within 400 ticks (need " + need(p) + ")");
            husk.discard();
            SoldierGameTests.finish(ctx);
        });
    }

    /**
     * AC-N3-4：穿经验修补钻石甲（胸甲耐久 10%）、主背包 64 经验瓶、没有敌人 → 当前需要是回血且带 armorLow、扔瓶修甲；修到全部 &gt; 90% 后
     * 在 4 格外放一个敌人，300 tick 内出手（修甲先于交战，修完照常打）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_n3_4_mend_before_fight", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1300)
    public void n3_4_mend_before_fight(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 31004);
        SoldierGameTests.arena(ctx, 6);
        Vec3 at = new Vec3(20.5, 1, 30.5);
        SoldierGameTests.spawnHeld(ctx, at, -90, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] start = {-1}, healAt = {-1}, bottleAt = {-1}, repairedAt = {-1}, swingAt = {-1};
        int[] bottles = {0}, atRepair = {0};
        Husk[] husk = {null};
        Swings swings = new Swings();
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                ServerPlayer p = SoldierGameTests.unit(ctx);
                if (p == null) return;
                bot[0] = p;
                start[0] = ctx.getTick();
                MendRepairGameTests.gear(ctx, p, 0.10f);
                bottles[0] = MendRepairGameTests.bottles(p);
                swings.watch(p.getUUID());
                return;
            }
            ServerPlayer p = bot[0];
            long t = ctx.getTick() - start[0];
            String need = need(p);
            if (healAt[0] < 0 && need.startsWith("HEAL") && need.contains("armorLow")) healAt[0] = t;
            if (bottleAt[0] < 0 && MendRepairGameTests.bottles(p) < bottles[0]) bottleAt[0] = t;
            if (repairedAt[0] < 0) {
                ctx.assertTrue(t <= 600, "AC-N3-4: armor not repaired within 600 ticks: " + MendRepairGameTests.fractions(p) + " need " + need + " heal@" + healAt[0]
                        + " bottle@" + bottleAt[0] + " blocked=" + BrainProbe.of(NullArmy.unitOf(p)).legacy("shadow.mend.blockedBy()",String.class));
                if (MendRepairGameTests.min(p) <= 0.90) return;
                repairedAt[0] = t;
                atRepair[0] = swings.n;
                husk[0] = SoldierGameTests.dummy(ctx, ctx.relativeVec(p.position()).add(4, 0, 0));
                husk[0].setSilent(true);
            }
            if (swingAt[0] < 0 && swings.n > atRepair[0]) swingAt[0] = t;
            if (swingAt[0] < 0 && t - repairedAt[0] < 300) return;
            swings.restore();
            SoldierGameTests.log("AC-N3-4 heal(armorLow)@%d bottle@%d repaired@%d swing@%d swingsBeforeRepair=%d", healAt[0], bottleAt[0], repairedAt[0], swingAt[0], atRepair[0]);
            ctx.assertTrue(healAt[0] >= 0, "AC-N3-4: the current need was never HEAL with armorLow");
            ctx.assertTrue(bottleAt[0] >= 0 && bottleAt[0] < repairedAt[0], "AC-N3-4: no bottle thrown before the armor was repaired");
            ctx.assertTrue(swingAt[0] >= 0, "AC-N3-4: no swing within 300 ticks of the enemy appearing (need " + need + ")");
            husk[0].discard();
            SoldierGameTests.finish(ctx);
        });
    }

    /** AC-N3-5：回血需要下不出近战（敌人 2.5 格、没有珍珠，攻击计数 0），回血满足（回满血）后才出手 */
    @GameTest(environment = "fakesoldiers-gametest:ac_n3_5_no_melee_while_heal", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void n3_5_no_melee_while_healing(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 31005);
        SoldierGameTests.arena(ctx, 6);
        Vec3 at = new Vec3(20.5, 1, 30.5);
        Husk husk = SoldierGameTests.dummy(ctx, at.add(2.5, 0, 0));
        husk.setSilent(true);
        SoldierGameTests.spawnHeld(ctx, at, -90, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] start = {-1}, healedAt = {-1}, swingAt = {-1};
        int[] healTicks = {0}, healSwings = {0}, seen = {0}, atHealed = {0};
        Swings swings = new Swings();
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                ServerPlayer p = SoldierGameTests.unit(ctx);
                if (p == null) return;
                bot[0] = p;
                start[0] = ctx.getTick();
                kit(p, false);
                lowHp(p);
                eatInPlace(p);
                swings.watch(p.getUUID());
                return;
            }
            ServerPlayer p = bot[0];
            long t = ctx.getTick() - start[0];
            boolean heal = need(p).startsWith("HEAL");
            int fresh = swings.n - seen[0];
            seen[0] = swings.n;
            if (heal) {
                healTicks[0]++;
                healSwings[0] += fresh;
            }
            if (healedAt[0] < 0 && !p.isUsingItem() && count(p, Items.GOLDEN_APPLE) < APPLES) {
                p.setHealth(20);
                healedAt[0] = t;
                atHealed[0] = swings.n;
            }
            if (healedAt[0] >= 0 && swingAt[0] < 0 && swings.n > atHealed[0]) swingAt[0] = t;
            if (swingAt[0] < 0 && t < 600) return;
            swings.restore();
            SoldierGameTests.log("AC-N3-5 healTicks=%d swingsWhileHeal=%d healed@%d swing@%d", healTicks[0], healSwings[0], healedAt[0], swingAt[0]);
            ctx.assertTrue(healTicks[0] >= 20, "AC-N3-5: fixture never held the HEAL need (" + healTicks[0] + " ticks)");
            ctx.assertTrue(healSwings[0] == 0, "AC-N3-5: " + healSwings[0] + " melee swings while the current need was HEAL");
            ctx.assertTrue(swingAt[0] >= 0, "AC-N3-5: no swing within 600 ticks after healing (need " + need(p) + ")");
            husk.discard();
            SoldierGameTests.finish(ctx);
        });
    }

    /** F5-1218：回血 / 避险时对手绕到背后并跟着，估计位置一直跟着它（误差 < 1 格）、不换目标、视角不被「回头找人」拿走 */
    @GameTest(environment = "fakesoldiers-gametest:ac_overhead_behind", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void n3_7_knows_where_the_opponent_behind_is_while_healing(GameTestHelper ctx) {
        behindWhile(ctx, 31007, false);
    }

    /** F5-1218：同上，有珍珠、不原地吃：只数它在移动（每 tick > 0.1 格）且对手在背后的 tick */
    @GameTest(environment = "fakesoldiers-gametest:ac_overhead_behind", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void n3_8_knows_where_the_opponent_behind_is_while_running(GameTestHelper ctx) {
        behindWhile(ctx, 31008, true);
    }

    private static void behindWhile(GameTestHelper ctx, long seed, boolean run) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.arena(ctx, 6);
        Vec3 at = new Vec3(20.5, 1, 30.5);
        Husk husk = SoldierGameTests.dummy(ctx, at.add(2.5, 0, 0));
        husk.setSilent(true);
        SoldierGameTests.spawnHeld(ctx, at, -90, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] start = {-1};
        int[] n = {0, 0, 0, 0}; // 背后 tick、位置不知道、视角给了 ORIENT、画面里也看不见
        double[] worst = {0};
        Vec3[] last = {null};
        var past = new java.util.ArrayDeque<Vec3>();
        var census = new java.util.TreeMap<String, Integer>();
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                ServerPlayer p = SoldierGameTests.unit(ctx);
                if (p == null) return;
                bot[0] = p;
                start[0] = ctx.getTick();
                kit(p, run);
                p.setInvulnerable(true);
                lowHp(p);
                if (!run) eatInPlace(p);
                return;
            }
            ServerPlayer p = bot[0];
            var u = io.github.noncontextual.playerecho.army.NullArmy.unitOf(p);
            p.removeAllEffects();
            lowHp(p);
            if (count(p, Items.GOLDEN_APPLE) < APPLES) p.getInventory().add(new net.minecraft.world.item.ItemStack(Items.GOLDEN_APPLE));
            String need = need(p).replaceAll("\\[.*", "");
            census.merge(need, 1, Integer::sum);
            Vec3 f = p.getForward().multiply(1, 0, 1).normalize();
            Vec3 flat = husk.position().subtract(p.position()).multiply(1, 0, 1).normalize();
            if (run && count(p, Items.ENDER_PEARL) < PEARLS) p.getInventory().add(new net.minecraft.world.item.ItemStack(Items.ENDER_PEARL));
            boolean moving = last[0] != null && p.position().subtract(last[0]).horizontalDistance() > 0.1;
            last[0] = p.position();
            if (flat.dot(f) < 0 && (!run || moving) && (need.equals("HEAL") || need.equals("AVOID"))) {
                n[0]++;
                if (u.memory.id() != husk.getId() || !u.memory.known()) n[1]++;
                else {
                    var b = u.memory.belief(ctx.getLevel().getServer().getTickCount());
                    Vec3 g = new Vec3(b.x(), b.y(), b.z());
                    worst[0] = Math.max(worst[0], past.stream().mapToDouble(v -> v.distanceTo(g)).min().orElse(0));
                }
                if ("ORIENT".equals(io.github.noncontextual.playerecho.input.BotInput.of(p).lookBy)) n[2]++;
                if (!u.targetSeen()) n[3]++;
            }
            past.addLast(husk.position());
            if (past.size() > 6) past.removeFirst();
            Vec3 to = p.position().subtract(f.scale(3)).subtract(husk.position()).multiply(1, 0, 1);
            Vec3 step = to.length() > 0.28 ? to.normalize().scale(0.28) : to;
            husk.snapTo(husk.getX() + step.x, husk.getY(), husk.getZ() + step.z, 0, 0);
            if (ctx.getTick() - start[0] < 400) return;
            SoldierGameTests.log("F5-1218 " + (run ? "running" : "healing") + ": needs %s, behind %d (not on screen %d), unknown %d, looked back %d, worst error %.2f", census, n[0], n[3], n[1], n[2], worst[0]);
            ctx.assertTrue(n[0] >= (run ? 1 : 20), "the opponent was behind for only " + n[0] + " ticks, needs " + census);
            ctx.assertTrue(n[1] == 0 && n[2] == 0 && worst[0] < 1, "behind " + n[0] + ", unknown " + n[1] + ", looked back " + n[2] + ", worst error " + worst[0]);
            husk.discard();
            SoldierGameTests.finish(ctx);
        });
    }
}
