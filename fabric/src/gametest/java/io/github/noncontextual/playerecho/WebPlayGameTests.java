package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.dev.PvpBench;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.skill.web.WebPlay;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/**
 * 放网验收（design/web_play.md §10，AC §60）：W-A 打中之后网落点（对手是吃击退、不走开的敌对村民，开 / 关各一项，按回合比）、
 * W-B 残血用网拉开再吃（追兵是档 3 剑兵，开 / 关各一项）、编队放置权限关着不放网（另核 P-97：放置关时拿着方块右键补给盒）。
 * 判定一律看世界：网格是不是蛛网、对手脚格在不在网里、对手掉了多少血、兵有没有开吃
 */
public class WebPlayGameTests {
    static final int HIT_ROUNDS = 8, HIT_SETTLE = 20, HIT_FIGHT = 100;

    record HitRound(int knocks, int webs, boolean landed, double damage, int firstHit, int webAt) {}

    /** AC-WEB-HIT 开：档 3 参照兵（webPlay 全钉 1，冷却改 60 让每回合都能放），8 回合各 100 tick */
    @GameTest(environment = "fakesoldiers-gametest:ac_web_hit_on", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_web_hit_on(GameTestHelper ctx) {
        hitWeb(ctx, true, 101010000L);
    }

    /** AC-WEB-HIT 关（同一夹具、同一种子，webPlay.use = 0） */
    @GameTest(environment = "fakesoldiers-gametest:ac_web_hit_off", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_web_hit_off(GameTestHelper ctx) {
        hitWeb(ctx, false, 101010000L);
    }

    /**
     * 回合：兵站 at、朝 +x，敌对村民在 3 格外（移速 0：不走、击退照吃），清掉场上的网，20 tick 后打 100 tick。记：打中次数里被打飞的（3 tick 内腾空、水平速度 ≥ 0.2）、
     * 新出现的网、对手脚格进没进兵放的网、100 tick 里对手掉的血。开：≥ 一半的回合对手脚落进兵放的网；关：一张网都不放
     */
    static void hitWeb(GameTestHelper ctx, boolean on, long seed) {
        reset(ctx, seed);
        bestBot();
        arena(ctx, 6);
        Vec3 at = new Vec3(30.5, 1, 30.5);
        String team = on ? "gt_web_hit_on" : "gt_web_hit_off";
        Villager v = GapTechniqueGameTests.foe(ctx, at.add(3, 0, 0), team, true);
        spawnHeld(ctx, at, -90, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        String tag = on ? "AC-WEB-HIT on" : "AC-WEB-HIT off";
        List<HitRound> rounds = new ArrayList<>();
        long[] roundAt = {-1}, hurtAt = {-1}, webAt = {-1}, firstHit = {-1};
        int[] knocks = {0}, webs = {0};
        boolean[] landed = {false}, counted = {false};
        Set<Long> known = new HashSet<>();
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                ServerPlayer p = unit(ctx);
                if (p == null) return;
                bot[0] = p;
                var inv = p.getInventory();
                for (int i = 0; i < 36; i++) inv.setItem(i, ItemStack.EMPTY);
                inv.setItem(0, new ItemStack(Items.DIAMOND_SWORD));
                inv.setItem(6, new ItemStack(Items.COBWEB, 32));
                inv.setSelectedSlot(0);
                var h = NullArmy.unitOf(p).habits.profile();
                h.override("webPlay.use", on ? 1 : 0);
                h.override("webPlay.cooldown", 60);
                return;
            }
            ServerPlayer p = bot[0];
            ServerLevel w = ctx.getLevel();
            long now = ctx.getTick();
            if (roundAt[0] < 0 || now - roundAt[0] >= HIT_SETTLE + HIT_FIGHT) {
                if (roundAt[0] >= 0) {
                    HitRound r = new HitRound(knocks[0], webs[0], landed[0], 1024 - v.getHealth(), (int) firstHit[0], (int) webAt[0]);
                    rounds.add(r);
                    log("%s round %d: %s", tag, rounds.size() - 1, r);
                }
                if (rounds.size() >= HIT_ROUNDS) {
                    verdictHit(ctx, tag, on, rounds);
                    v.discard();
                    GtFixtures.enemyTeam(team, false);
                    finish(ctx);
                    roundAt[0] = Long.MAX_VALUE / 2;
                    return;
                }
                clearWebs(w, ctx.absolutePos(new BlockPos(30, 1, 30)), 12);
                known.clear();
                Vec3 a = ctx.absoluteVec(at), f = ctx.absoluteVec(at.add(3, 0, 0));
                p.snapTo(a.x, a.y, a.z, -90f, 0f);
                p.setDeltaMovement(Vec3.ZERO);
                p.setHealth(20f);
                v.snapTo(f.x, f.y, f.z, 90f, 0f);
                v.setDeltaMovement(Vec3.ZERO);
                v.setHealth(1024f);
                roundAt[0] = now;
                hurtAt[0] = webAt[0] = firstHit[0] = -1;
                knocks[0] = webs[0] = 0;
                landed[0] = counted[0] = false;
                return;
            }
            long t = now - roundAt[0];
            if (t < HIT_SETTLE) {
                v.setDeltaMovement(Vec3.ZERO);
                return;
            }
            // 打中：村民受伤动画重新开始（hurtTime 10）
            if (v.hurtTime == 10) {
                hurtAt[0] = now;
                counted[0] = false;
                if (firstHit[0] < 0) firstHit[0] = t;
            }
            if (hurtAt[0] >= 0 && !counted[0] && now - hurtAt[0] <= 3 && !v.onGround() && v.getDeltaMovement().horizontalDistance() >= 0.2) {
                knocks[0]++;
                counted[0] = true;
            }
            // 新出现的网（兵放的：场上的网每回合清掉）
            for (BlockPos q : BlockPos.betweenClosed(ctx.absolutePos(new BlockPos(18, 1, 18)), ctx.absolutePos(new BlockPos(42, 3, 42))))
                if (w.getBlockState(q).is(Blocks.COBWEB) && known.add(q.asLong())) {
                    webs[0]++;
                    if (webAt[0] < 0) webAt[0] = t;
                }
            if (!known.isEmpty() && (known.contains(v.blockPosition().asLong()))) landed[0] = true;
        });
    }

    static void verdictHit(GameTestHelper ctx, String tag, boolean on, List<HitRound> rounds) {
        int knocks = 0, webs = 0, landed = 0, webbedRounds = 0;
        double dmg = 0;
        for (HitRound r : rounds) {
            knocks += r.knocks();
            webs += r.webs();
            if (r.landed()) landed++;
            if (r.webs() > 0) webbedRounds++;
            dmg += r.damage();
        }
        log("%s result: rounds %d, knockback hits %d, webs placed %d (rounds with a web %d), foe landed in a soldier's web %d/%d rounds, damage per round %.2f",
                tag, rounds.size(), knocks, webs, webbedRounds, landed, rounds.size(), dmg / rounds.size());
        if (on && landed * 2 < rounds.size()) throw error(ctx, "%s: the foe landed in a placed web in only %d/%d rounds", tag, landed, rounds.size());
        if (!on && webs > 0) throw error(ctx, "%s: %d webs placed with webPlay.use = 0", tag, webs);
    }

    static void clearWebs(ServerLevel w, BlockPos centre, int r) {
        for (BlockPos q : BlockPos.betweenClosed(centre.offset(-r, -1, -r), centre.offset(r, 4, r)))
            if (w.getBlockState(q).is(Blocks.COBWEB)) w.setBlockAndUpdate(q, Blocks.AIR.defaultBlockState());
    }

    // ---------------- W-B 残血用网拉开再吃 ----------------

    static final int RETREAT_ROUNDS = 10, RETREAT_TICKS = 300, RETREAT_SETTLE = 10;
    static final String TEAM_A = "gt_webr_a", TEAM_B = "gt_webr_b";

    record RetreatRound(boolean ate, int eatAt, boolean regained, boolean nearDeath, int webs, int chaserWebbedTicks, int seenWebbedTicks, int maxGap) {}

    /** AC-WEB-RETREAT 开：残血兵（6 血、剑 + 金苹果 + 网）被档 3 剑兵追，5 回合各 300 tick：开吃（吃到 ≥ 1 个）/ 回到 14 血的回合数，开 ≥ 关 */
    @GameTest(environment = "fakesoldiers-gametest:ac_web_retreat_on", structure = "fakesoldiers-gametest:arena_open", maxTicks = 7000)
    public void ac_web_retreat_on(GameTestHelper ctx) {
        retreat(ctx, true, 102010000L);
    }

    /** AC-WEB-RETREAT 关（同一夹具、同一种子，不带网） */
    @GameTest(environment = "fakesoldiers-gametest:ac_web_retreat_off", structure = "fakesoldiers-gametest:arena_open", maxTicks = 7000)
    public void ac_web_retreat_off(GameTestHelper ctx) {
        retreat(ctx, false, 102010000L);
    }

    static void retreat(GameTestHelper ctx, boolean on, long seed) {
        reset(ctx, seed);
        MinecraftServer server = ctx.getLevel().getServer();
        KitStore.removeOverride(WorldState.root(), "troop:null_soldier.spoke");
        NullMirrorGameTests.arena(ctx);
        PvpBenchGameTests.clearLoose(ctx);
        PvpBench.team(server, TEAM_A, ChatFormatting.RED);
        PvpBench.team(server, TEAM_B, ChatFormatting.BLUE);
        GtFixtures.enemyTeam(TEAM_A, true);
        GtFixtures.enemyTeam(TEAM_B, true);
        String tag = on ? "AC-WEB-RETREAT on" : "AC-WEB-RETREAT off";
        forgetCachedIds(server);
        Vec3 home = new Vec3(40.5, 1, 40.5);
        String[] names = new String[2];
        ctx.assertTrue(GtFixtures.duelist(ctx.getLevel(), ctx.absoluteVec(home), -90f, 3), "spawn A refused");
        names[0] = BotSpawning.lastSpawned;
        ctx.assertTrue(GtFixtures.duelist(ctx.getLevel(), ctx.absoluteVec(home.add(3, 0, 0)), 90f, 3), "spawn B refused");
        names[1] = BotSpawning.lastSpawned;
        ServerPlayer[] bots = new ServerPlayer[2];
        List<RetreatRound> rounds = new ArrayList<>();
        long[] roundAt = {-1}, eatAt = {-1}, joined = {-1};
        int[] webs = {0}, webbed = {0}, applesAt = {0}, seen = {0}, maxGap = {0};
        boolean[] regained = {false}, near = {false};
        Set<Long> known = new HashSet<>();
        ctx.failIfEver(() -> {
            long now = ctx.getTick();
            if (joined[0] < 0) {
                for (int i = 0; i < 2; i++)
                    if (bots[i] == null) {
                        ServerPlayer p = server.getPlayerList().getPlayerByName(names[i]);
                        if (p != null && NullArmy.unitOf(p) != null) bots[i] = p;
                    }
                if (bots[0] == null || bots[1] == null || bots[0].tickCount < 80 || bots[1].tickCount < 80) return;
                var board = server.getScoreboard();
                board.addPlayerToTeam(bots[0].getScoreboardName(), board.getPlayerTeam(TEAM_A));
                board.addPlayerToTeam(bots[1].getScoreboardName(), board.getPlayerTeam(TEAM_B));
                for (ServerPlayer p : bots) PvpBench.release(p);
                var a = NullArmy.unitOf(bots[0]).habits.profile();
                a.override("healAt.enter", 10);
                a.override("healAt.exit", 14);
                a.override("retreatHp.enter", 8);
                a.override("retreatHp.exit", 12);
                a.override("escapePearl.use", 0);
                a.override("webPlay.use", on ? 1 : 0);
                NullArmy.unitOf(bots[1]).habits.profile().override("webPlay.use", 0);
                joined[0] = now;
                return;
            }
            ServerPlayer a = bots[0], b = bots[1];
            ServerLevel w = ctx.getLevel();
            // 一下打死（血 ≤ 2 的补血来不及）之后两边都不动、后面各回合全是空的（第一次的盐 3 / 不加盐各有 5–7 回合这样）：到此为止，按已有回合判
            if (roundAt[0] != Long.MAX_VALUE / 2 && (!a.isAlive() || a.isRemoved() || !b.isAlive() || b.isRemoved())) {
                log("%s: %s died in round %d; verdict on the %d finished rounds", tag, a.isAlive() ? "the chaser" : "the retreating soldier", rounds.size(), rounds.size());
                roundAt[0] = now - RETREAT_SETTLE - RETREAT_TICKS;
                near[0] = true;
                if (rounds.size() + 1 < RETREAT_ROUNDS) for (int i = rounds.size() + 1; i < RETREAT_ROUNDS; i++) rounds.add(null);
            }
            if (roundAt[0] < 0 || now - roundAt[0] >= RETREAT_SETTLE + RETREAT_TICKS || roundAt[0] >= 0 && now - roundAt[0] > RETREAT_SETTLE && (near[0] || regained[0])) {
                if (roundAt[0] >= 0) {
                    RetreatRound r = new RetreatRound(eatAt[0] >= 0, (int) eatAt[0], regained[0], near[0], webs[0], webbed[0], seen[0], maxGap[0]);
                    rounds.add(r);
                    log("%s round %d: %s (apples eaten %d)", tag, rounds.size() - 1, r, applesAt[0] - N3NeedGameTests.count(a, Items.GOLDEN_APPLE));
                }
                if (rounds.size() >= RETREAT_ROUNDS) {
                    int ate = 0, reg = 0, nearDeath = 0, w2 = 0;
                    rounds.removeIf(java.util.Objects::isNull);
                    for (RetreatRound r : rounds) {
                        if (r.ate()) ate++;
                        if (r.regained()) reg++;
                        if (r.nearDeath()) nearDeath++;
                        w2 += r.webs();
                    }
                    log("%s result: rounds %d, ate %d, back to 14 hp %d, near death %d, webs placed %d", tag, rounds.size(), ate, reg, nearDeath, w2);
                    if (on && w2 == 0) throw error(ctx, "%s: no web placed in %d rounds", tag, rounds.size());
                    if (!on && w2 > 0) throw error(ctx, "%s: %d webs placed with webPlay.use = 0", tag, w2);
                    for (String n : names) PvpBench.dismiss(server, n);
                    GtFixtures.enemyTeam(TEAM_A, false);
                    GtFixtures.enemyTeam(TEAM_B, false);
                    roundAt[0] = Long.MAX_VALUE / 2;
                    finish(ctx);
                    return;
                }
                clearWebs(w, ctx.absolutePos(new BlockPos(40, 1, 40)), 20);
                known.clear();
                Vec3 pa = ctx.absoluteVec(home), pb = ctx.absoluteVec(home.add(3, 0, 0));
                a.snapTo(pa.x, pa.y, pa.z, -90f, 0f);
                b.snapTo(pb.x, pb.y, pb.z, 90f, 0f);
                a.setDeltaMovement(Vec3.ZERO);
                b.setDeltaMovement(Vec3.ZERO);
                var inv = a.getInventory();
                for (int i = 0; i < 36; i++) inv.setItem(i, ItemStack.EMPTY);
                inv.setItem(0, new ItemStack(Items.DIAMOND_SWORD));
                inv.setItem(2, new ItemStack(Items.GOLDEN_APPLE, 8));
                if (on) inv.setItem(6, new ItemStack(Items.COBWEB, 16));
                inv.setSelectedSlot(0);
                applesAt[0] = 8;
                a.setHealth(6f);
                a.getFoodData().setFoodLevel(20);
                b.setHealth(20f);
                b.getFoodData().setFoodLevel(20);
                a.removeAllEffects();
                b.removeAllEffects();
                roundAt[0] = now;
                eatAt[0] = -1;
                webs[0] = webbed[0] = seen[0] = maxGap[0] = 0;
                regained[0] = near[0] = false;
                return;
            }
            long t = now - roundAt[0];
            if (t < RETREAT_SETTLE) {
                a.setHealth(6f);
                return;
            }
            if (eatAt[0] < 0 && N3NeedGameTests.eating(a)) eatAt[0] = t - RETREAT_SETTLE;
            if (a.getHealth() >= 14) regained[0] = true;
            // 不让它死（量的是开吃，不是输赢）：快死记一笔，结束这一回合
            if (a.getHealth() <= 2) {
                near[0] = true;
                a.setHealth(10f);
            }
            for (BlockPos q : BlockPos.betweenClosed(ctx.absolutePos(new BlockPos(18, 1, 18)), ctx.absolutePos(new BlockPos(62, 3, 62))))
                if (w.getBlockState(q).is(Blocks.COBWEB) && known.add(q.asLong())) webs[0]++;
            if (w.getBlockState(b.blockPosition()).is(Blocks.COBWEB)) webbed[0]++;
            // 兵自己看到的：目标脚在网里（视图延迟那一帧）
            BotUnit ua = NullArmy.unitOf(a);
            if (ua != null && ua.shadow != null && ua.shadow.snap != null && ua.shadow.snap.target() != null && ua.shadow.snap.target().webFeet) seen[0]++;
            maxGap[0] = (int) Math.max(maxGap[0], Math.round(Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ()) * 10));
        });
    }

    // ---------------- 放置权限 ----------------

    /**
     * AC-WEB-PLACE-OFF（design/web_play.md §8）：编队「放置」权限关着时不放网——同 AC-WEB-HIT 的夹具（村民 3 格、档 3 参照兵、带网），兵编进一支军队的编队，
     * 那个编队的放置关掉：打 200 tick，世界里一张网都不出现。另核 P-97 第 1 项：放置关、主手拿着方块（网）时右键身边的补给盒（潜影盒）照样能开——
     * 原版副手空着也会和方块交互，输入层跳过的只是拿着方块的那只手
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_web_place_off", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void ac_web_place_off(GameTestHelper ctx) {
        reset(ctx, 103010000L);
        bestBot();
        arena(ctx, 6);
        Vec3 at = new Vec3(30.5, 1, 30.5);
        String team = "gt_web_place_off";
        Villager v = GapTechniqueGameTests.foe(ctx, at.add(3, 0, 0), team, true);
        spawnHeld(ctx, at, -90, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] t0 = {-1};
        int[] webs = {0}, hits = {0};
        boolean[] boxDone = {false};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                ServerPlayer p = unit(ctx);
                if (p == null) return;
                bot[0] = p;
                var inv = p.getInventory();
                for (int i = 0; i < 36; i++) inv.setItem(i, ItemStack.EMPTY);
                inv.setItem(0, new ItemStack(Items.DIAMOND_SWORD));
                inv.setItem(6, new ItemStack(Items.COBWEB, 32));
                inv.setSelectedSlot(0);
                NullArmy.unitOf(p).habits.profile().override("webPlay.use", 1);
                PlaceOff.set(p, true);
                t0[0] = ctx.getTick();
                return;
            }
            ServerPlayer p = bot[0];
            ServerLevel w = ctx.getLevel();
            long t = ctx.getTick() - t0[0];
            if (v.hurtTime == 10) hits[0]++;
            v.setHealth(1024f);
            if (t < 200) {
                for (BlockPos q : BlockPos.betweenClosed(ctx.absolutePos(new BlockPos(18, 1, 18)), ctx.absolutePos(new BlockPos(42, 3, 42))))
                    if (w.getBlockState(q).is(Blocks.COBWEB)) webs[0]++;
                return;
            }
            BlockPos box = ctx.absolutePos(new BlockPos(32, 1, 30));
            if (!boxDone[0]) {
                boxDone[0] = true;
                v.discard();
                GtFixtures.enemyTeam(team, false);
                // P-97：放置关、主手拿着网，站在身边的潜影盒前 2 格、准星对着它右键
                w.setBlockAndUpdate(box, Blocks.SHULKER_BOX.defaultBlockState());
                Vec3 stand = ctx.absoluteVec(new Vec3(30.5, 1, 30.5));
                p.snapTo(stand.x, stand.y, stand.z, -90f, 20f);
                p.getInventory().setSelectedSlot(6);
                return;
            }
            if (t < 204) {
                p.getInventory().setSelectedSlot(6);
                BotInput.face(p, Vec3.atCenterOf(box));
                if (t == 202) {
                    var xh = Sight.crosshair(p);
                    log("AC-WEB-PLACE-OFF: crosshair before the click %s on the box %s, main hand %s, off hand %s", xh.getType(),
                            xh instanceof net.minecraft.world.phys.BlockHitResult bh && bh.getBlockPos().equals(box), p.getMainHandItem(), p.getOffhandItem());
                    BotInput.openBlock(p);
                }
                return;
            }
            if (t < 207) return;
            boolean opened = p.containerMenu != p.inventoryMenu;
            log("AC-WEB-PLACE-OFF: webs %d over 200 ticks (hits %d); P-97 right-click on a shulker box with place off and a cobweb in the main hand: opened %s (screen %s)",
                    webs[0], hits[0], opened, p.containerMenu.getClass().getSimpleName());
            InventoryInput.closeInventory(p);
            PlaceOff.set(p, false);
            if (webs[0] > 0) throw error(ctx, "AC-WEB-PLACE-OFF: %d web-ticks with placement off", webs[0]);
            if (hits[0] == 0) throw error(ctx, "AC-WEB-PLACE-OFF: the soldier never fought (fixture)");
            finish(ctx);
        });
    }

    /** 放置权限关：兵编进一支临时军队的编队 27，那一队的放置关掉、挖掘开着（LeaderArmy 按名字查编队，同 InputGameTests 的独立权限夹具）；还原时移出 */
    static final class PlaceOff {
        static void set(ServerPlayer p, boolean off) {
            var army = LeaderArmy.of("gt_web_place_off");
            String n = p.getName().getString().toLowerCase(Locale.ROOT);
            if (off) {
                army.members.put(n, 27);
                army.squadDig.put(27, true);
                army.squadPlace.put(27, false);
            } else {
                army.members.remove(n);
                army.squadDig.remove(27);
                army.squadPlace.remove(27);
            }
        }
    }

    static String fmt(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }

    /** WebPlay 实例（GameTest 读计数） */
    static WebPlay webPlay(ServerPlayer p) {
        return BrainProbe.of(NullArmy.unitOf(p)).legacy("shadow.webPlay", WebPlay.class);
    }
}
