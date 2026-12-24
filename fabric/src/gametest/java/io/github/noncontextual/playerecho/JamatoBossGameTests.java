package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.boss.BossFixtures;
import io.github.noncontextual.playerecho.boss.AutoSkills;
import io.github.noncontextual.playerecho.boss.BossBlockRule;
import io.github.noncontextual.playerecho.boss.JamatoBoss;
import io.github.noncontextual.playerecho.army.Hostility;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.LeaderTokens;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.GateBatches;
import io.github.noncontextual.playerecho.deploy.GateSkills;
import io.github.noncontextual.playerecho.deploy.GateWave;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.unit.ElytraNet;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.weapons.WitherCannon;
import io.github.noncontextual.playerecho.weapons.WitherCannonPattern;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * JamatoP boss 第一版（docs/design/boss_jamatop_1116.md「验收」；他占的是 NULL 军）：召唤 → 玩家面前一扇门里走出来、10 扇随机门出完 34 士兵 + 3 将军 + 1 指挥官 + _________、门都关了；
 * 远处的敌人 → 突袭或增援；信物弹掉 → 全军坠虚空；拿锤朝他落下 → 路线上开门、出一名指挥官；对照：-Dplayerecho.boss=false 时命令拒绝
 */
public class JamatoBossGameTests {
    private static boolean watchTab;
    private static Boolean initialHat, updatedHat;

    public static void observeTab(net.minecraft.network.protocol.Packet<?> packet) {
        if (!watchTab || !(packet instanceof net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket list)) return;
        var actions = list.actions();
        for (var entry : list.entries()) {
            if (entry.profile() == null || !"JamatoP".equalsIgnoreCase(entry.profile().name())) continue;
            if (actions.contains(net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER)) initialHat=entry.showHat();
            else if (actions.contains(net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket.Action.UPDATE_HAT)) updatedHat=entry.showHat();
        }
    }

    interface Step {
        /** 返回 true = 测试通过；他倒下以后 boss 为 null */
        boolean tick(ServerPlayer boss, JamatoBoss.Boss b, int t);
    }

    /** 召唤一名 boss（arena_open 中间、朝 +z），等他打起来（FIGHT）后每 tick 交给 step；收尾撤掉他和他的兵 */
    static void run(GameTestHelper ctx, int fightBy, Step step) { run(ctx, fightBy, false, step); }

    /** grass = 草方块上长满矮草（作者 11-17 草地上召唤：只开出 JamatoP 那扇门，出兵门全部「没有可开门的位置」） */
    private static void run(GameTestHelper ctx, int fightBy, boolean grass, Step step) {
        run(ctx, fightBy, grass, io.github.noncontextual.playerecho.brain.control.route.Goals.BOSS_SCOPE, step);
    }

    /**
     * bossScope = 这一项里 Goals.BOSS_SCOPE 的值（跑完还原）。B3-2 起默认开；只验锁定选人 / 被打反应、场景按旧豁免摆（兵钉在 Boss 圈外）的几项钉 false，
     * 圈的语义由 bossScopeFlagBoundsTheMinionsButNotHim 验
     */
    static void run(GameTestHelper ctx, int fightBy, boolean grass, boolean bossScope, Step step) {
        var server = ctx.getLevel().getServer();
        boolean scopeBefore = io.github.noncontextual.playerecho.brain.control.route.Goals.BOSS_SCOPE;
        io.github.noncontextual.playerecho.brain.control.route.Goals.BOSS_SCOPE = bossScope;
        io.github.noncontextual.playerecho.boss.BossSummons.remove("jamatop", server);
        // arena_open 只有一块石头：出兵门散在 8–20 格的环上，要一整片地面（80 × 80 石头，上面清空 8 格）
        for (int x = 0; x < 80; x++) for (int z = 0; z < 80; z++) {
            ctx.setBlock(new net.minecraft.core.BlockPos(x, 0, z), grass ? net.minecraft.world.level.block.Blocks.GRASS_BLOCK : net.minecraft.world.level.block.Blocks.STONE);
            for (int y = 1; y <= 8; y++) ctx.setBlock(new net.minecraft.core.BlockPos(x, y, z), net.minecraft.world.level.block.Blocks.AIR);
            if (grass) ctx.setBlock(new net.minecraft.core.BlockPos(x, 1, z), (x + z) % 7 == 0 ? net.minecraft.world.level.block.Blocks.DANDELION : net.minecraft.world.level.block.Blocks.SHORT_GRASS);
        }
        // 上一项测试撤下的 JamatoP 要下一 tick 才离线（「已在场或待上线」）：等他走了再召唤，最多 100 tick
        int[] t = {0}, wait = {0};
        boolean[] done = {false}, fought = {false}, summoned = {false};
        JamatoBoss.Boss[] last = {null};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            if (!summoned[0]) {
                String msg = BossFixtures.spawn(server, ctx.getLevel(), ctx.absoluteVec(new Vec3(40.5, 1, 40.5)), 0, null, null);
                summoned[0] = BossSummons.jamato() != null;
                if (!summoned[0] && ++wait[0] > 100) {
                    done[0] = true;
                    ctx.assertTrue(false, "the boss is summoned: " + msg);
                }
                return;
            }
            int now = t[0]++;
            JamatoBoss.Boss b = BossSummons.jamato();
            // OR1126 H8
            if (b != null) last[0] = b;
            else if (last[0] != null && last[0].phase == JamatoBoss.Phase.OVER && NullArmy.strength(last[0].army) == 0) b = last[0];
            try {
                ctx.assertTrue(b != null, "the boss state is there");
                // 打起来以后他可以倒下（OVER）：之后 boss 为 null，step 只看军队
                if (b.phase == JamatoBoss.Phase.FIGHT) fought[0] = true;
                if (!fought[0]) {
                    ctx.assertTrue(now < fightBy, "the entrance finished within " + fightBy + " ticks (phase " + b.phase + ")");
                    return;
                }
                ServerPlayer boss = server.getPlayerList().getPlayer(BossFixtures.bossId());
                ctx.assertTrue(boss != null || b.phase == JamatoBoss.Phase.OVER, "the boss is online while he fights");
                if (step.tick(boss, b, now)) {
                    done[0] = true;
                    io.github.noncontextual.playerecho.brain.control.route.Goals.BOSS_SCOPE = scopeBefore;
                    io.github.noncontextual.playerecho.boss.BossSummons.remove("jamatop", server);
                    ctx.succeed();
                }
            } catch (RuntimeException failed) {
                done[0] = true;
                io.github.noncontextual.playerecho.brain.control.route.Goals.BOSS_SCOPE = scopeBefore;
                io.github.noncontextual.playerecho.boss.BossSummons.remove("jamatop", server);
                throw failed;
            }
        });
    }

    private static int deployed(LeaderArmy army) {
        int n = 0;
        for (BotUnit u : NullArmy.units().values()) if (!u.standalone() && LeaderArmy.ofUnit(u) == army && !u.command.held()) n++;
        return n;
    }

    private static int units(LeaderArmy army) {
        int n = 0;
        for (BotUnit u : NullArmy.units().values()) if (!u.standalone() && LeaderArmy.ofUnit(u) == army) n++;
        return n;
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_boss_jamatop_entrance", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000)
    public void bossWalksOutOfTheGateAndHisArmyFollows(GameTestHelper ctx) {
        watchTab = true;
        initialHat = null;
        updatedHat = null;
        run(ctx, 800, (boss, b, t) -> {
            watchTab = false;
            boolean modelHat = boss.isModelPartShown(net.minecraft.world.entity.player.PlayerModelPart.HAT);
            // p2 §3.4：BotSpawner 在 placeNewPlayer 前开模型部件，ADD_PLAYER 自带帽子层，不再补发 UPDATE_HAT
            ctx.assertTrue(Boolean.TRUE.equals(initialHat) && modelHat && !Boolean.FALSE.equals(updatedHat),
                    "real join hats: initial="+initialHat+", native model="+modelHat+", standalone update="+updatedHat);
            ctx.assertTrue(b.outAt >= 0 && b.army.leader != null && b.army.leader.equals(boss.getUUID()), "he walked out of the gate and leads his army with his token");
            ctx.assertTrue(boss.hasEffect(net.minecraft.world.effect.MobEffects.STRENGTH) && boss.hasEffect(net.minecraft.world.effect.MobEffects.RESISTANCE),
                    "the entrance effects are on him");
            int sent = deployed(b.army) - 1;
            ctx.assertTrue(sent >= 38, "34 soldiers + 3 generals + 1 commander + _________ came out: " + sent);
            // 预备队：召唤时一次生成（在场 39 + 首批待命 13）+ JamatoP 本人；打起来以后不再生成
            ctx.assertTrue(b.reserve.isEmpty() && units(b.army) <= b.reserveTotal + 1 && units(b.army) >= b.reserveTotal - 1,
                    "field plus the staged target were spawned at summon (ontology §9.1): " + units(b.army) + " of " + (b.reserveTotal + 1));
            ctx.assertTrue(b.troopGates == (int) JamatoBoss.data().entry().num("gates", 10), "the soldiers came out of the gateSkills gates: " + b.troopGates);
            ctx.assertTrue(!GateBatches.autos(b.army).isEmpty() && GateBatches.autos(b.army).stream().allMatch(GateBatches.Batch::kept), "the entrance gates stay as a network (gate_network_1210 §1.1)");
            boolean placeBefore = BossBlockRule.PLACE.enabled, digBefore = BossBlockRule.DIG.enabled;
            try {
                BossBlockRule.PLACE.enabled = false;
                BossBlockRule.DIG.enabled = false;
                int bossSide = 0;
                for (var player : ctx.getLevel().getServer().getPlayerList().getPlayers()) {
                    var unit = NullArmy.unitOf(player);
                    if (unit == null || unit.standalone() || LeaderArmy.ofUnit(unit) != b.army) continue;
                    ctx.assertTrue(!LeaderArmy.placeAllowed(player) && !LeaderArmy.digAllowed(player), "restricted Boss Bot " + player.getName().getString());
                    bossSide++;
                }
                ctx.assertTrue(bossSide >= sent + 1 && !LeaderArmy.digAllowed(boss) && !LeaderArmy.placeAllowed(boss), "Boss and his fielded troops covered: " + bossSide);
            } finally {
                BossBlockRule.PLACE.enabled = placeBefore;
                BossBlockRule.DIG.enabled = digBefore;
            }
            // 他自己的习惯（jamatop.json habits）：不带锤也主手举盾、吃东西时不跳（作者 11-16）
            var h = NullArmy.unitOf(boss).habits.profile();
            ctx.assertTrue(h.num("maceShield.use", 0) == 2 && "false".equals(h.str("heal.jump", "?")),
                    "his own habits from jamatop.json: maceShield.use " + h.num("maceShield.use", 0) + ", heal.jump " + h.str("heal.jump", "?"));
            return true;
        });
    }

    /** 作者 11-17：草地上召唤只开出 JamatoP 那扇门（矮草不是空气，门框 / 站格判不过） */
    @GameTest(environment = "fakesoldiers-gametest:ac_boss_jamatop_entrance_grass", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000)
    public void onGrasslandTheTroopGatesOpenToo(GameTestHelper ctx) {
        run(ctx, 800, true, (boss, b, t) -> {
            int sent = deployed(b.army) - 1;
            ctx.assertTrue(b.troopGates == (int) JamatoBoss.data().entry().num("gates", 10), "on grass the soldiers came out of the gateSkills gates: " + b.troopGates);
            ctx.assertTrue(sent >= 38, "34 soldiers + 3 generals + 1 commander + _________ came out on grass: " + sent);
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_boss_cannon_288", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void theRealBossFires288NativeWarheadsFromHisHemisphereRecipe(GameTestHelper ctx) {
        String foeName = "gt_boss_cannon";
        Vec3 bossAnchor = ctx.absoluteVec(new Vec3(40.5, 1, 40.5));
        Vec3[] perch = {null};
        int[] row = {-1}, issued = {-1}, firedAt = {-1}, readyAt = {-1};
        WitherCannon.Volley[] before = {null}, first = {null};
        Runnable[] restoreEdits = {() -> {}};
        run(ctx, 800, (boss, b, t) -> {
            try {
                var server = ctx.getLevel().getServer();
                int now = server.getTickCount();
                var data = JamatoBoss.data();
                boss.setInvulnerable(true);
                Vec3 bossBefore = boss.position();
                boss.snapTo(bossAnchor);
                boss.setDeltaMovement(Vec3.ZERO);
                if (issued[0] < 0) {
                    var army = b.army;
                    boolean dig = BossBlockRule.DIG.enabled, place = BossBlockRule.PLACE.enabled;
                    boolean terrain = army.terrain;
                    var oldTerrain = java.util.Map.copyOf(army.squadTerrain);
                    var oldDig = java.util.Map.copyOf(army.squadDig);
                    var oldPlace = java.util.Map.copyOf(army.squadPlace);
                    restoreEdits[0] = () -> {
                        BossBlockRule.DIG.enabled = dig;
                        BossBlockRule.PLACE.enabled = place;
                        army.terrain = terrain;
                        army.squadTerrain.clear(); army.squadTerrain.putAll(oldTerrain);
                        army.squadDig.clear(); army.squadDig.putAll(oldDig);
                        army.squadPlace.clear(); army.squadPlace.putAll(oldPlace);
                    };
                    BossBlockRule.DIG.enabled = BossBlockRule.PLACE.enabled = false;
                    army.terrain = false;
                    army.squadTerrain.clear(); army.squadDig.clear(); army.squadPlace.clear();
                    for (int n = 0; n < Squad.COUNT; n++) ctx.assertTrue(!army.digAllowed(n) && !army.placeAllowed(n), "only the cannon fixture army cannot alter the shooting lane");
                    ctx.assertTrue(!LeaderArmy.digAllowed(boss) && !LeaderArmy.placeAllowed(boss), "the Boss edit gates also protect the shooting lane");
                    ctx.assertTrue(ctx.getLevel().getBlockState(net.minecraft.core.BlockPos.containing(bossAnchor).below()).is(net.minecraft.world.level.block.Blocks.STONE)
                            && ctx.getLevel().noCollision(boss, boss.getBoundingBox()), "the fixed boss anchor is an existing clear stone-floor position");
                    for (int i = 0; i < data.recipes().size(); i++) if (AutoSkills.SUPPRESS.equals(data.recipes().get(i).ability())) row[0] = i;
                    ctx.assertTrue(row[0] >= 0 && BossFixtures.fired(b.driver, AutoSkills.SUPPRESS) == 0, "the real boss starts with an unused cannon recipe");
                    ctx.assertTrue(b.driver.cannonQuietUntil == b.troopsAt + (int) data.top().num("cannonQuiet", 3000), "cannon quiet comes from the actual entrance completion");
                    ctx.assertTrue(b.driver.quietUntil < b.driver.cannonQuietUntil, "the cannon quiet is separate from the shared skill quiet");
                    // gate_network_1210 §11.1: the 2.5 min wait itself is unit-tested (AutoSkillsGrudgeTest); shorten it here to keep the fixture in its timeout
                    b.driver.cannonQuietUntil = now + 200;
                    before[0] = WitherCannon.last;
                    var feet = net.minecraft.core.BlockPos.containing(bossAnchor.add(10, 8, 0));
                    perch[0] = Vec3.atBottomCenterOf(feet);
                    for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
                        ctx.getLevel().setBlock(feet.offset(x, -1, z), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 3);
                    CritFixGameTests.spawn(ctx, foeName, ctx.relativeVec(perch[0]), 90);
                    issued[0] = now;
                    SoldierGameTests.log("BOSS-CANNON entrance=%d quietUntil=%d observed=%d bossAnchor=%s target=%s", b.troopsAt, b.driver.quietUntil, now, bossAnchor, perch[0]);
                    return false;
                }
                var foe = server.getPlayerList().getPlayerByName(foeName);
                if (foe == null) { ctx.assertTrue(now - issued[0] < 100, "the high enemy joins"); return false; }
                foe.setInvulnerable(true);
                foe.snapTo(perch[0]);
                foe.setDeltaMovement(Vec3.ZERO);
                int count = BossFixtures.fired(b.driver, AutoSkills.SUPPRESS);
                double raidMin = BossFixtures.raidMin();
                double dy = foe.getY() - boss.getY(), distanceSquared = foe.distanceToSqr(boss);
                boolean visible = boss.hasLineOfSight(foe), ordinary = !foe.isCreative() && !foe.isSpectator();
                if (!visible) {
                    var hit = ctx.getLevel().clip(new net.minecraft.world.level.ClipContext(boss.getEyePosition(), foe.getEyePosition(),
                            net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, boss));
                    SoldierGameTests.log("BOSS-CANNON OCCLUSION colliderType=%s block=%s state=%s eye=%s foeEye=%s", hit.getType(), hit.getBlockPos(), ctx.getLevel().getBlockState(hit.getBlockPos()), boss.getEyePosition(), foe.getEyePosition());
                }
                boolean high = dy > data.desireDy(), inside = distanceSquared < raidMin * raidMin;
                if (now % 20 == 0 || !boss.isAlive() || b.phase != JamatoBoss.Phase.FIGHT || !foe.isAlive() || !ordinary || !visible || !high || !inside)
                    SoldierGameTests.log("BOSS-CANNON STAGE tick=%d phase=%s bossAlive=%s bossBefore=%s bossPinned=%s bossGround=%s foeAlive=%s creative=%s spectator=%s foe=%s visible=%s dy=%.3f requiredDy=%.3f distance=%.3f raidMin=%.3f current=%s enemies=%d unreachableSince=%d quietUntil=%d fired=%d ready=%d",
                            now, b.phase, boss.isAlive(), bossBefore, boss.position(), boss.onGround(), foe.isAlive(), foe.isCreative(), foe.isSpectator(), foe.position(),
                            visible, dy, data.desireDy(), Math.sqrt(distanceSquared), raidMin, b.driver.current, b.driver.enemies, b.driver.unreachableSince, b.driver.quietUntil, count, b.driver.ready.getOrDefault(row[0], -1));
                ctx.assertTrue(boss.isAlive() && b.phase == JamatoBoss.Phase.FIGHT, "the actual boss remains alive in FIGHT");
                ctx.assertTrue(foe.isAlive(), "the actual high enemy remains alive");
                ctx.assertTrue(ordinary, "the high enemy remains in ordinary survival mode");
                ctx.assertTrue(visible, "the boss can see the actual high enemy");
                ctx.assertTrue(high, "the high enemy exceeds desire.dy: " + dy + " > " + data.desireDy());
                ctx.assertTrue(inside, "the high enemy stays inside the actual raid minimum: " + Math.sqrt(distanceSquared) + " < " + raidMin);
                int quiet = Math.max(b.driver.quietUntil, b.driver.cannonQuietUntil);
                if (now < quiet) ctx.assertTrue(count == 0, "no cannon volley during the real quiet window");
                if (first[0] == null) {
                    if (count == 0) {
                        ctx.assertTrue(now < Math.max(quiet, issued[0] + 200) + 400, "the unchanged driver eventually fires at its high enemy");
                        return false;
                    }
                    ctx.assertTrue(count == 1 && foe.getUUID().equals(b.driver.current), "the real driver fires once at the actual high enemy");
                    var v = WitherCannon.last;
                    ctx.assertTrue(v != null && v != before[0] && v.leader.equals(boss.getUUID()) && v.world == ctx.getLevel(), "a fresh native volley belongs to the actual boss");
                    ctx.assertTrue(v.pattern == WitherCannonPattern.Pattern.HEMISPHERE && v.fired == 288 && v.spawned == 288 && v.spawns.size() == 288,
                            "boss recipe must launch a hemisphere of288, got " + v.pattern + "/" + v.fired + "/" + v.spawned);
                    var flights = BrainProbe.legacyOf(WitherCannon.class, "FLIGHTS", java.util.Map.class);
                    for (Object flight : flights.values()) if (BrainProbe.legacyOf(flight, "volley", WitherCannon.Volley.class) == v) {
                        firedAt[0] = BrainProbe.legacyOf(flight, "born", Integer.class);
                        break;
                    }
                    ctx.assertTrue(firedAt[0] >= quiet, "actual native flight was born after quiet");
                    int cooldown = (int) Math.round(data.recipes().get(row[0]).num("cooldown", 600) * data.cooldownFactor(b.driver.enemies));
                    readyAt[0] = b.driver.ready.getOrDefault(row[0], -1);
                    ctx.assertTrue(readyAt[0] == firedAt[0] + cooldown, "the actual volley carries the unchanged scaled cooldown");
                    first[0] = v;
                    SoldierGameTests.log("BOSS-CANNON fired=%d ready=%d pattern=%s planned=%d spawned=%d owner=%s target=%s", firedAt[0], readyAt[0], v.pattern, v.fired, v.spawned, v.leader, foe.getUUID());
                }
                if (now < readyAt[0]) {
                    ctx.assertTrue(foe.getUUID().equals(b.driver.current), "the same high enemy remains the real driver's current target");
                    ctx.assertTrue(count == 1 && WitherCannon.last == first[0], "no second volley while the same visible high enemy remains inside the actual cooldown");
                    return false;
                }
                SoldierGameTests.log("BOSS-CANNON PASS first=%d observedThrough=%d ready=%d", firedAt[0], now, readyAt[0]);
                restoreEdits[0].run();
                CritFixGameTests.kill(ctx, foeName);
                return true;
            } catch (RuntimeException | AssertionError failure) {
                restoreEdits[0].run();
                CritFixGameTests.kill(ctx, foeName);
                throw failure;
            }
        });
    }

    /** 突袭（ontology §9.2 重设计）：不出兵，两侧各开一批门进门网；兵借门一跳拉近到索敌目标 12 格以上就算借到 */
    @GameTest(environment = "fakesoldiers-gametest:ac_boss_jamatop_relay", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3600)
    public void aRaidRelaysSoldiersThroughTheGateNetwork(GameTestHelper ctx) {
        String foe = "gt_relay_foe";
        int[] at = {-1}, raidAt = {-1}, rides = {0};
        Vec3[] pin = {null};
        java.util.Map<java.util.UUID, Vec3> last = new java.util.LinkedHashMap<>();
        run(ctx, 900, (boss, b, t) -> {
            var server = ctx.getLevel().getServer();
            if (at[0] < 0) {
                CritFixGameTests.spawn(ctx, foe, new Vec3(40.5, 1, 77.5), 180);
                at[0] = t;
                return false;
            }
            ServerPlayer f = server.getPlayerList().getPlayerByName(foe);
            if (f == null) { ctx.assertTrue(t - at[0] < 100, "the far foe joins"); return false; }
            f.setInvulnerable(true);
            // 远程开门放出来之前把它保持在离首领约 50 格（首领会追；20 格内、96 格外都不放）；放出来之后钉在原地等门网
            if (raidAt[0] < 0) {
                Vec3 far = null;
                for (double x : new double[]{3.5, 40.5, 76.5}) for (double z : new double[]{3.5, 40.5, 76.5}) {
                    Vec3 abs = ctx.absoluteVec(new Vec3(x, 1, z));
                    if (far == null || Math.abs(abs.distanceTo(boss.position()) - 50) < Math.abs(far.distanceTo(boss.position()) - 50)) far = abs;
                }
                double d = f.distanceTo(boss);
                if (d < 26 || d > 90) f.teleportTo(far.x, far.y, far.z);
            } else if (pin[0] != null) f.teleportTo(pin[0].x, pin[0].y, pin[0].z);
            if (raidAt[0] < 0) {
                if ((t - at[0]) % 100 == 0) SoldierGameTests.log("RELAY-DIAG t=%d current=%s target=%s dist=%.1f fired=%s ready=%s restUntil=%d quiet=%d phase=%s",
                        t, b.driver.current, b.driver.target, f.distanceTo(boss), b.driver.fired, b.driver.ready, b.driver.restUntil, b.driver.quietUntil, b.phase);
                ctx.assertTrue(t - at[0] < 1500, "a raid within 1500 ticks of a foe kept 20+ blocks away");
                if (BossFixtures.gateFired(b.army, GateSkills.Skill.RAID) == 0) return false;
                raidAt[0] = t;
                pin[0] = f.position();
                SoldierGameTests.log("RELAY raid at=%d boss=%s foe=%s", t, boss.position(), f.position());
            }
            ctx.assertTrue(boss != null, "the boss is alive during the relay");
            java.util.List<ServerPlayer> movers = new java.util.ArrayList<>(java.util.List.of(boss));
            for (BotUnit u : NullArmy.units().values()) {
                if (u.standalone() || LeaderArmy.ofUnit(u) != b.army) continue;
                ServerPlayer p = server.getPlayerList().getPlayer(u.id);
                if (p != null && p != boss) movers.add(p);
            }
            for (ServerPlayer p : movers) {
                if (!p.isAlive()) continue;
                Vec3 was = last.put(p.getUUID(), p.position());
                if (was != null && was.distanceTo(p.position()) > 12 && was.distanceTo(f.position()) - p.distanceTo(f) > 12) {
                    rides[0]++;
                    SoldierGameTests.log("RELAY ride t=%d %s %s -> %s foeDist=%.1f", t, p.getGameProfile().name(), was, p.position(), p.distanceTo(f));
                }
            }
            if (rides[0] >= 1) { SoldierGameTests.log("RELAY PASS rides=%d after=%d", rides[0], t - raidAt[0]); CritFixGameTests.kill(ctx, foe); return true; }
            if (t - raidAt[0] > 1200) { CritFixGameTests.kill(ctx, foe); ctx.assertTrue(false, "the boss or a soldier rode the gate network to the foe within 1200 ticks: " + rides[0]); }
            return false;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_boss_jamatop_fight", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4800)
    public void aFarEnemyDrawsARaidAndThePoppedTokenVoidsTheArmy(GameTestHelper ctx) {
        String foe = "gt_boss_foe";
        int[] at = {-1}, popped = {-1}, hit = {-1}, first = {-1};
        run(ctx, 900, (boss, b, t) -> {
            var server = ctx.getLevel().getServer();
            if (at[0] < 0) {
                CritFixGameTests.spawn(ctx, foe, new Vec3(40.5, 1, 77.5), 180);
                at[0] = t;
                return false;
            }
            // 本场锁定（作者 11-19）以后全军去追它：无敌，活到图腾弹出波与信物那几步（原来兵不出跟随视距圈，碰巧没人追到它）
            ServerPlayer held = server.getPlayerList().getPlayerByName(foe);
            if (held != null) held.setInvulnerable(true);
            if (popped[0] < 0) {
                ctx.assertTrue(first[0] >= 0 || t - at[0] < 600, "a raid or a reinforcement within 600 ticks of a foe 30 blocks away");
                if (BossFixtures.gateFired(b.army, GateSkills.Skill.RAID) == 0) return false;
                if (first[0] < 0) {
                    first[0] = t;
                    ctx.assertTrue(BossFixtures.gateFired(b.army, GateSkills.Skill.RAID) == 1, "a far target draws one raid (two batches of exit gates, nobody spawned)");
                }
                // 突袭冷却 1 分钟（ontology §9.2）
                if (t - first[0] < io.github.noncontextual.playerecho.deploy.GateSkills.RAID_COOLDOWN) {
                    ctx.assertTrue(BossFixtures.gateFired(b.army, GateSkills.Skill.RAID) == 1, "no second raid inside its cooldown");
                    return false;
                }
                // 一枚普通图腾弹掉 → 图腾弹出波（6 扇门）；等它放出来再弹信物
                if (hit[0] < 0) {
                    int ord = 0;
                    for (int i = 0; i < boss.getInventory().getContainerSize(); i++) if (boss.getInventory().getItem(i).is(net.minecraft.world.item.Items.TOTEM_OF_UNDYING) && !Tokens.isToken(boss.getInventory().getItem(i))) ord++;
                    SoldierGameTests.log("BOSS-POP off=%s token=%s ordinary in inventory=%d", boss.getOffhandItem(), Tokens.isToken(boss.getOffhandItem()), ord);
                    ctx.assertTrue(ItemCaps.totem(boss.getOffhandItem()) && !Tokens.isToken(boss.getOffhandItem()), "an ordinary totem (not the token) is in his off hand first");
                    boss.hurtServer(ctx.getLevel(), boss.damageSources().generic(), 1000f);
                    ctx.assertTrue(boss.isAlive(), "the ordinary totem saved him");
                    hit[0] = t;
                    return false;
                }
                if (BossFixtures.gateFired(b.army, GateSkills.Skill.POP_WAVE) == 0) {
                    ctx.assertTrue(t - hit[0] < 40, "an ordinary totem pop opened the pop wave within 2 seconds");
                    return false;
                }
                if (t - hit[0] < 20) return false;
                ItemStack token = ItemStack.EMPTY;
                for (int i = 0; i < boss.getInventory().getContainerSize(); i++)
                    if (JamatoBoss.bossToken(boss.getInventory().getItem(i))) token = boss.getInventory().getItem(i);
                if (token.isEmpty() && JamatoBoss.bossToken(boss.getOffhandItem())) token = boss.getOffhandItem();
                ctx.assertTrue(!token.isEmpty(), "the boss carries the NULL token");
                ServerPlayer f = server.getPlayerList().getPlayerByName(foe);
                ctx.assertTrue(f != null, "the foe is online");
                Tokens.Plan plan = Tokens.plan(f, LeaderArmy.nul());
                ctx.assertTrue(plan.branch() == Tokens.Branch.REFUSED && plan.line().contains("JamatoP"), "while he leads NULL nobody else can claim it, and it says he has it: " + plan.line());
                LeaderTokens.tokenPopped(boss, token);
                popped[0] = t;
                return false;
            }
            if (t - popped[0] < 5) return false;
            // 作者 11-27 / 11-30：Boss 自己的信物触发只送走军队，他本人留下接着打（NULL_STRIKE §信物触发首领留场）
            ctx.assertTrue(units(b.army) == 1 && NullArmy.unitOf(boss) != null && boss.isAlive(),
                    "the popped token sends the NULL army into the void and JamatoP stays: " + units(b.army) + " left");
            CritFixGameTests.kill(ctx, foe);
            return true;
        });
    }

    /**
     * 作者 11-19「Boss 和 Boss 的小兵应当锁定那个目标敌人，哪怕超出视野」：打起来以后来一名敌人，关在石头壳里（谁都看不见）、在他作战欲望的距离内；
     * 他选中它以后，更近处再站一名看得见的敌人。阶段一：选中的不换人，他本人（作战欲望要亲自上）和出了池的兵都以壳里那名为目标；
     * 阶段二：本军每兵的跟随视距圈缩到 6 格（壳在圈外），锁照旧。两名敌人无敌、钉住不动
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_boss_lock_unseen", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void bossAndHisTroopsKeepTheLockedEnemyOutOfSight(GameTestHelper ctx) {
        String foeName = "gt_boss_lock", decoyName = "gt_boss_decoy";
        Vec3 foeRel = new Vec3(40.5, 1, 58.5), decoyRel = new Vec3(34.5, 1, 44.5);
        int[] at = {-1}, decoyAt = {-1}, narrowAt = {-1};
        java.util.List<BotUnit> narrowed = new java.util.ArrayList<>();
        // 壳不能被挖开 / 搭开：本场 Boss 军不挖不放（BossBlockRule），收尾还原
        boolean placeBefore = BossBlockRule.PLACE.enabled, digBefore = BossBlockRule.DIG.enabled;
        Runnable restore = () -> {
            for (var u : narrowed) GtScope.pin(u, Double.NaN);
            BossBlockRule.PLACE.enabled = placeBefore;
            BossBlockRule.DIG.enabled = digBefore;
            CritFixGameTests.kill(ctx, foeName);
            CritFixGameTests.kill(ctx, decoyName);
        };
        run(ctx, 900, false, false, (boss, b, t) -> {
            var server = ctx.getLevel().getServer();
            try {
                if (at[0] < 0) {
                    BossBlockRule.PLACE.enabled = false;
                    BossBlockRule.DIG.enabled = false;
                    for (int x = 39; x <= 41; x++) for (int y = 1; y <= 3; y++) for (int z = 57; z <= 59; z++)
                        ctx.setBlock(new net.minecraft.core.BlockPos(x, y, z), x == 40 && z == 58 && y < 3 ? net.minecraft.world.level.block.Blocks.AIR : net.minecraft.world.level.block.Blocks.STONE);
                    CritFixGameTests.spawn(ctx, foeName, foeRel, 180);
                    at[0] = t;
                    return false;
                }
                var foe = pin(server, foeName, ctx.absoluteVec(foeRel));
                if (foe == null) {
                    ctx.assertTrue(t - at[0] < 100, "the boxed enemy joins");
                    return false;
                }
                ctx.assertTrue(boss != null && boss.isAlive() && b.phase == JamatoBoss.Phase.FIGHT, "the boss is still fighting");
                if (decoyAt[0] < 0) {
                    // 壳里那名是唯一的敌人：判定选中它（不看视线），之后才放更近的
                    if (!foe.getUUID().equals(b.driver.current)) {
                        ctx.assertTrue(t - at[0] < 200, "the boss picks the only enemy: current=" + b.driver.current);
                        return false;
                    }
                    CritFixGameTests.spawn(ctx, decoyName, decoyRel, 0);
                    decoyAt[0] = t;
                    return false;
                }
                var decoy = pin(server, decoyName, ctx.absoluteVec(decoyRel));
                if (decoy == null) {
                    ctx.assertTrue(t - decoyAt[0] < 100, "the visible decoy joins");
                    return false;
                }
                ctx.assertTrue(!boss.hasLineOfSight(foe), "the boxed enemy stays out of the boss's sight");
                int since = t - decoyAt[0];
                if (since < 200) return false;
                // 锁定组（作者 11-19「一组人」）：壳里那名一直在组里；诱饵只在比它更靠近他时入组。每兵打组里离自己最近的那名
                int[] lock = lockTally(server, b, boss);
                int bossTarget = NullArmy.unitOf(boss).targeting.current();
                double dist = boss.distanceTo(foe);
                SoldierGameTests.log("BOSS-LOCK t=%d phase=%s current=%s group=%s foe=%d decoy=%d boss->%d dist=%.1f attacking=%s onNearest=%d/%d",
                        since, narrowAt[0] < 0 ? "near" : "narrow", b.driver.current, b.driver.group, foe.getId(), decoy.getId(), bossTarget, dist, b.attacking, lock[0], lock[1]);
                ctx.assertTrue(b.driver.group.contains(foe.getUUID()), "the boxed enemy stays in the lock group: " + b.driver.group);
                ctx.assertTrue(lock[1] >= 34, "the troops are out: " + lock[1]);
                ctx.assertTrue(lock[0] * 4 >= lock[1] * 3, "at least three quarters of the fielded troops target their nearest group member: " + lock[0] + "/" + lock[1]);
                var mine = NullArmy.unitOf(boss).lockedOn;
                ctx.assertTrue(mine != null && b.driver.group.contains(mine) && bossTarget == server.getPlayerList().getPlayer(mine).getId(),
                        "the boss himself targets his locked group member at any distance: " + bossTarget + " locked " + mine + " dist " + dist);
                if (narrowAt[0] < 0) {
                    // 阶段二：壳在每兵的跟随视距圈外
                    for (var player : server.getPlayerList().getPlayers()) {
                        var u = NullArmy.unitOf(player);
                        if (u == null || u.standalone() || LeaderArmy.ofUnit(u) != b.army) continue;
                        GtScope.pin(u, 6);
                        narrowed.add(u);
                    }
                    narrowAt[0] = t;
                    return false;
                }
                if (t - narrowAt[0] < 100) return false;
                restore.run();
                return true;
            } catch (RuntimeException | AssertionError failure) {
                restore.run();
                throw failure;
            }
        });
    }

    /**
     * 作者 11-20 Boss 裁决的视距圈一半（movement_fit_o11 §9 第 8 条，Goals.BOSS_SCOPE）：唯一的敌人关在 18 格外的石壳里、被锁定；小兵的跟随视距圈收到 6 格。
     * 开关关着（现状）：锁定豁免视距圈，四分之三以上的小兵照打它；开关打开：小兵不再追圈外的锁定目标（打它的 ≤ 10%），且小兵都按跟随视距圈管着；Boss 本人照旧锁着它
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_boss_scope_flag", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void bossScopeFlagBoundsTheMinionsButNotHim(GameTestHelper ctx) {
        String foeName = "gt_boss_scope";
        Vec3 foeRel = new Vec3(40.5, 1, 58.5);
        int[] at = {-1}, narrowAt = {-1}, flagAt = {-1};
        Vec3[] bossAt = {null};
        java.util.List<BotUnit> narrowed = new java.util.ArrayList<>();
        boolean placeBefore = BossBlockRule.PLACE.enabled, digBefore = BossBlockRule.DIG.enabled;
        Runnable restore = () -> {
            for (var u : narrowed) GtScope.pin(u, Double.NaN);
            BossBlockRule.PLACE.enabled = placeBefore;
            BossBlockRule.DIG.enabled = digBefore;
            CritFixGameTests.kill(ctx, foeName);
        };
        // W4T-7b (waves/W4.md §W4T-7)
        run(ctx, 900, false, false, (boss, b, t) -> {
            var server = ctx.getLevel().getServer();
            try {
                if (at[0] < 0) {
                    BossBlockRule.PLACE.enabled = false;
                    BossBlockRule.DIG.enabled = false;
                    for (int x = 39; x <= 41; x++) for (int y = 1; y <= 3; y++) for (int z = 57; z <= 59; z++)
                        ctx.setBlock(new net.minecraft.core.BlockPos(x, y, z), x == 40 && z == 58 && y < 3 ? net.minecraft.world.level.block.Blocks.AIR : net.minecraft.world.level.block.Blocks.STONE);
                    CritFixGameTests.spawn(ctx, foeName, foeRel, 180);
                    at[0] = t;
                    return false;
                }
                var foe = pin(server, foeName, ctx.absoluteVec(foeRel));
                if (foe == null) {
                    ctx.assertTrue(t - at[0] < 100, "the boxed enemy joins");
                    return false;
                }
                ctx.assertTrue(boss != null && boss.isAlive() && b.phase == JamatoBoss.Phase.FIGHT, "the boss is still fighting");
                // 他本人追锁定目标不限距离，会走到壳边上把圈带过去：钉住他（圈心留在离壳 18 格处）
                if (bossAt[0] == null) bossAt[0] = boss.position();
                boss.snapTo(bossAt[0]);
                boss.setDeltaMovement(Vec3.ZERO);
                if (narrowAt[0] < 0) {
                    if (!foe.getUUID().equals(b.driver.current)) {
                        ctx.assertTrue(t - at[0] < 200, "the boss picks the only enemy: current=" + b.driver.current);
                        return false;
                    }
                    // 小兵（不含他本人）的跟随视距圈收到 6 格：壳在圈外
                    for (var player : server.getPlayerList().getPlayers()) {
                        var u = NullArmy.unitOf(player);
                        if (u == null || u.standalone() || LeaderArmy.ofUnit(u) != b.army || player == boss) continue;
                        GtScope.pin(u, 6);
                        narrowed.add(u);
                    }
                    narrowAt[0] = t;
                    return false;
                }
                int[] tally = scopeTally(server, b, boss, foe);
                int bossTarget = NullArmy.unitOf(boss).targeting.current();
                if (flagAt[0] < 0) {
                    if (t - narrowAt[0] < 200) return false;
                    SoldierGameTests.log("BOSS-SCOPE off: onFoe=%d/%d bounded=%d boss->%d foe=%d", tally[0], tally[1], tally[2], bossTarget, foe.getId());
                    ctx.assertTrue(tally[1] >= 34, "the troops are out: " + tally[1]);
                    ctx.assertTrue(tally[0] * 4 >= tally[1] * 3, "flag off (unchanged): the lock exempts the follow circle, three quarters target the boxed enemy: " + tally[0] + "/" + tally[1]);
                    io.github.noncontextual.playerecho.brain.control.route.Goals.BOSS_SCOPE = true;
                    flagAt[0] = t;
                    return false;
                }
                if (t - flagAt[0] < 150) return false;
                SoldierGameTests.log("BOSS-SCOPE on: onFoe=%d/%d bounded=%d boss->%d foe=%d bossToFoe=%.1f", tally[0], tally[1], tally[2], bossTarget, foe.getId(), boss.distanceTo(foe));
                ctx.assertTrue(tally[2] * 4 >= tally[1] * 3, "the minions follow the boss under the follow circle: " + tally[2] + "/" + tally[1]);
                ctx.assertTrue(tally[0] * 10 <= tally[1], "flag on: minions stop chasing the locked enemy beyond the circle around the boss: " + tally[0] + "/" + tally[1]);
                ctx.assertTrue(bossTarget == foe.getId(), "the boss himself still targets the locked enemy at any distance: " + bossTarget);
                restore.run();
                return true;
            } catch (RuntimeException | AssertionError failure) {
                restore.run();
                throw failure;
            }
        });
    }

    /** 出了池的小兵（不含他本人）里打着 foe 的、总数、被跟随视距圈管着的（以他为心） */
    private static int[] scopeTally(net.minecraft.server.MinecraftServer server, JamatoBoss.Boss b, ServerPlayer boss, ServerPlayer foe) {
        int[] out = new int[3];
        for (var player : server.getPlayerList().getPlayers()) {
            var u = NullArmy.unitOf(player);
            if (u == null || u.standalone() || LeaderArmy.ofUnit(u) != b.army || u.command.held() || player == boss) continue;
            out[1]++;
            if (u.targeting.current() == foe.getId()) out[0]++;
            var c = u.followCombat.centre();
            if (u.followCombat.bounded() && c != null && Math.hypot(c.x() - boss.getX(), c.z() - boss.getZ()) < 4) out[2]++;
        }
        return out;
    }

    /** 敌人钉在原地、无敌（不在线为 null） */
    /**
     * 作者 11-19「JamatoP 本人也一直追」：唯一的敌人站在 36 格外、高 8 格的平台上（原作战欲望 reach 24 / dy 6 都不追）。
     * 他锁定它以后 200 tick 内水平方向至少走近 8 格，他那一队攻击着它；之后技能照放（锁定后任一配方或门技能又放过一次）。
     * §9 起门技能归 GateSkillRunner（不在 driver.fired 里），凋零炮首次锁定 2.5 分钟后才放；锁定后能放的是突袭（目标远、冷却 1200 tick），所以窗口放到 1300 tick
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_boss_lock_chase", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void heChasesAFarHighEnemyAndStillCasts(GameTestHelper ctx) {
        String foeName = "gt_boss_far";
        Vec3 foeRel = new Vec3(40.5, 9, 76.5);
        int[] at = {-1}, lockAt = {-1}, walked = {-1}, base = {0};
        double[] start = {Double.NaN};
        Runnable restore = () -> CritFixGameTests.kill(ctx, foeName);
        run(ctx, 900, (boss, b, t) -> {
            var server = ctx.getLevel().getServer();
            try {
                if (at[0] < 0) {
                    for (int x = 39; x <= 41; x++) for (int z = 75; z <= 77; z++)
                        ctx.setBlock(new net.minecraft.core.BlockPos(x, 8, z), net.minecraft.world.level.block.Blocks.STONE);
                    CritFixGameTests.spawn(ctx, foeName, foeRel, 180);
                    at[0] = t;
                    return false;
                }
                var foe = pin(server, foeName, ctx.absoluteVec(foeRel));
                if (foe == null) {
                    ctx.assertTrue(t - at[0] < 100, "the far enemy joins");
                    return false;
                }
                ctx.assertTrue(boss != null && boss.isAlive() && b.phase == JamatoBoss.Phase.FIGHT, "the boss is still fighting");
                double flat = Math.hypot(foe.getX() - boss.getX(), foe.getZ() - boss.getZ()), dy = foe.getY() - boss.getY();
                if (lockAt[0] < 0) {
                    if (!b.driver.group.contains(foe.getUUID())) {
                        ctx.assertTrue(t - at[0] < 200, "the far enemy enters the lock group: " + b.driver.group);
                        return false;
                    }
                    ctx.assertTrue(flat > 24 && dy > JamatoBoss.data().desireDy(), "it starts beyond the old reach 24 and above desire.dy: flat " + flat + " dy " + dy);
                    lockAt[0] = t;
                    start[0] = flat;
                    base[0] = skillsFired(b);
                    return false;
                }
                int fired = skillsFired(b);
                if (walked[0] < 0) {
                    if (t - lockAt[0] < 200) return false;
                    SoldierGameTests.log("BOSS-CHASE start=%.1f now=%.1f dy=%.1f attacking=%s locked=%s fired=%d", start[0], flat, dy, b.attacking, NullArmy.unitOf(boss).lockedOn, fired);
                    ctx.assertTrue(foe.getUUID().equals(NullArmy.unitOf(boss).lockedOn), "he locks the far high enemy himself: " + NullArmy.unitOf(boss).lockedOn);
                    ctx.assertTrue(b.attacking, "his squad attacks it");
                    ctx.assertTrue(flat <= start[0] - 8, "he walked toward it: " + start[0] + " -> " + flat);
                    walked[0] = t;
                }
                if (fired <= base[0]) {
                    ctx.assertTrue(t - lockAt[0] < 1300, "his skills still fire while he chases: recipes " + b.driver.fired + " gate skills " + gateSkills(b) + " (at lock " + base[0] + ")");
                    return false;
                }
                SoldierGameTests.log("BOSS-CHASE fired after lock: recipes %s gate skills %s", b.driver.fired, gateSkills(b));
                restore.run();
                return true;
            } catch (RuntimeException | AssertionError failure) {
                restore.run();
                throw failure;
            }
        });
    }

    /**
     * B3-2（o11_batch3_interfaces §B3-2，movement_fit_o11 §9 第 8 条）：Boss 追敌经 M0、用道具赶路。唯一的敌人钉在 51 格外、9 格高的黑曜石柱顶（3 × 3），
     * 不许他放 / 挖方块：走路上不去。锁定后 900 tick 内他站上柱顶（离敌人水平 ≤ 4、同高），路上用过鞘翅或珍珠；缓慢 IV 照旧
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_boss_chase_items", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void heChasesAFarEnemyWithItems(GameTestHelper ctx) {
        chaseHighFoe(ctx, "gt_boss_items", null, 900);
    }

    /**
     * follow_combat_1208 §8：同一场景，锁定后把他放到柱脚（foot，相对坐标）——鞘翅落空后的落地处。400 tick 内上柱顶：柱脚靠柱壁那一侧不是头顶，
     * 起飞格就在旁边（贴面 / 贴角各一项；各占一个环境：同一批里两名 Boss 会互相 remove）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_boss_pillar_face", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void heClimbsFromTheFootOfThePillarFace(GameTestHelper ctx) {
        chaseHighFoe(ctx, "gt_boss_foot_f", new Vec3(78.35, 1, 76.5), 400);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_boss_pillar_corner", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void heClimbsFromTheFootOfThePillarCorner(GameTestHelper ctx) {
        chaseHighFoe(ctx, "gt_boss_foot_c", new Vec3(78.4, 1, 78.6), 400);
    }

    private static void chaseHighFoe(GameTestHelper ctx, String foeName, Vec3 foot, int within) {
        Vec3 foeRel = new Vec3(76.5, 10, 76.5);
        int[] at = {-1}, lockAt = {-1}, pearls0 = {-1};
        boolean[] glided = {false};
        boolean placeBefore = BossBlockRule.PLACE.enabled, digBefore = BossBlockRule.DIG.enabled;
        Runnable restore = () -> {
            BossBlockRule.PLACE.enabled = placeBefore;
            BossBlockRule.DIG.enabled = digBefore;
            CritFixGameTests.kill(ctx, foeName);
        };
        run(ctx, 900, (boss, b, t) -> {
            var server = ctx.getLevel().getServer();
            try {
                if (at[0] < 0) {
                    BossBlockRule.PLACE.enabled = false;
                    BossBlockRule.DIG.enabled = false;
                    // 柱脚用例只测从地面起飞上柱。突袭会把出口门建在柱顶目标旁。
                    if (foot != null) {
                        BossFixtures.holdRaid(b.army);
                    }
                    for (int x = 75; x <= 77; x++) for (int z = 75; z <= 77; z++) for (int y = 1; y <= 9; y++)
                        ctx.setBlock(new net.minecraft.core.BlockPos(x, y, z), net.minecraft.world.level.block.Blocks.OBSIDIAN);
                    CritFixGameTests.spawn(ctx, foeName, foeRel, 180);
                    at[0] = t;
                    return false;
                }
                var foe = pin(server, foeName, ctx.absoluteVec(foeRel));
                if (foe == null) {
                    ctx.assertTrue(t - at[0] < 100, "the far enemy joins");
                    return false;
                }
                ctx.assertTrue(boss != null && boss.isAlive() && b.phase == JamatoBoss.Phase.FIGHT, "the boss is still fighting");
                var slow = boss.getEffect(net.minecraft.world.effect.MobEffects.SLOWNESS);
                ctx.assertTrue(slow != null && slow.getAmplifier() == 3, "he keeps slowness IV");
                int used = boss.getStats().getValue(net.minecraft.stats.Stats.ITEM_USED.get(net.minecraft.world.item.Items.ENDER_PEARL));
                if (lockAt[0] < 0) {
                    if (!foe.getUUID().equals(NullArmy.unitOf(boss).lockedOn)) {
                        ctx.assertTrue(t - at[0] < 300, "he locks the far enemy: " + NullArmy.unitOf(boss).lockedOn);
                        return false;
                    }
                    lockAt[0] = t;
                    pearls0[0] = used;
                    if (foot != null) {
                        boss.stopFallFlying();
                        boss.snapTo(ctx.absoluteVec(foot));
                        io.github.noncontextual.playerecho.input.BotInput.of(boss).relocated(boss);
                        boss.setDeltaMovement(Vec3.ZERO);
                    }
                    return false;
                }
                glided[0] |= boss.isFallFlying();
                double flat = Math.hypot(foe.getX() - boss.getX(), foe.getZ() - boss.getZ()), dy = foe.getY() - boss.getY();
                if ((t - lockAt[0]) % 40 == 0)
                    SoldierGameTests.log("BOSS-CHASE-ITEMS t%d flat=%.1f dy=%.1f glided=%s pearls=%d ground=%s lift=%s", t - lockAt[0], flat, dy, glided[0], used - pearls0[0],
                            boss.onGround(), NullArmy.unitOf(boss).shadow.mace.lift.state());
                if (flat <= 4 && Math.abs(dy) < 1 && boss.onGround()) {
                    SoldierGameTests.log("BOSS-CHASE-ITEMS reached at t%d glided=%s pearls=%d", t - lockAt[0], glided[0], used - pearls0[0]);
                    ctx.assertTrue(glided[0] || used > pearls0[0], "he got up with elytra or pearls");
                    restore.run();
                    return true;
                }
                ctx.assertTrue(t - lockAt[0] < within, "he reaches the far high enemy within " + within + " ticks: flat " + flat + " dy " + dy + " glided " + glided[0]);
                return false;
            } catch (RuntimeException | AssertionError failure) {
                restore.run();
                throw failure;
            }
        });
    }

    /**
     * 作者 11-19「一组人」：没点名，A（前方 30 格）先入组；B 站到他身后 6 格（比 A 更靠近他）→ 组 = {A, B}，兵各打组里离自己近的那名（两名都有人打）；
     * A 阵亡后组里只剩 B，兵都打 B
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_boss_lock_group", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void aNearerEnemyJoinsTheGroupAndTheDeadOneLeaves(GameTestHelper ctx) {
        String aName = "gt_boss_ga", bName = "gt_boss_gb";
        Vec3 aRel = new Vec3(40.5, 1, 70.5);
        Vec3[] bAbs = {null};
        java.util.UUID[] aId = {null};
        int[] at = {-1}, bAt = {-1}, joinAt = {-1}, killAt = {-1};
        Runnable restore = () -> {
            CritFixGameTests.kill(ctx, aName);
            CritFixGameTests.kill(ctx, bName);
        };
        run(ctx, 900, false, false, (boss, b, t) -> {
            var server = ctx.getLevel().getServer();
            try {
                if (at[0] < 0) {
                    CritFixGameTests.spawn(ctx, aName, aRel, 180);
                    at[0] = t;
                    return false;
                }
                ctx.assertTrue(boss != null && boss.isAlive() && b.phase == JamatoBoss.Phase.FIGHT, "the boss is still fighting");
                var a = killAt[0] < 0 ? pin(server, aName, ctx.absoluteVec(aRel)) : null;
                if (killAt[0] < 0 && a == null) {
                    ctx.assertTrue(t - at[0] < 100, "A joins");
                    return false;
                }
                if (bAt[0] < 0) {
                    if (!b.driver.group.contains(a.getUUID())) {
                        ctx.assertTrue(t - at[0] < 200, "the boss picks A first: " + b.driver.group);
                        return false;
                    }
                    ctx.assertTrue(b.driver.group.size() == 1, "A alone in the group: " + b.driver.group);
                    aId[0] = a.getUUID();
                    bAbs[0] = new Vec3(boss.getX(), boss.getY(), boss.getZ() - 6);
                    CritFixGameTests.spawn(ctx, bName, ctx.relativeVec(bAbs[0]), 0);
                    bAt[0] = t;
                    return false;
                }
                var bb = pin(server, bName, bAbs[0]);
                if (bb == null) {
                    ctx.assertTrue(t - bAt[0] < 100, "B joins");
                    return false;
                }
                if (joinAt[0] < 0) {
                    if (!b.driver.group.contains(bb.getUUID())) {
                        ctx.assertTrue(t - bAt[0] < 100, "B, nearer to him than A, enters the group: " + b.driver.group);
                        return false;
                    }
                    ctx.assertTrue(b.driver.group.contains(aId[0]) && b.driver.group.size() == 2, "A stays when B joins: " + b.driver.group);
                    joinAt[0] = t;
                    return false;
                }
                if (killAt[0] < 0) {
                    if (t - joinAt[0] < 100) return false;
                    int[] n = lockTally(server, b, boss, a, bb);
                    SoldierGameTests.log("BOSS-GROUP group=%s onNearest=%d/%d onA=%d onB=%d", b.driver.group, n[0], n[1], n[2], n[3]);
                    ctx.assertTrue(n[1] >= 34, "the troops are out: " + n[1]);
                    ctx.assertTrue(n[0] * 4 >= n[1] * 3, "at least three quarters target their nearest group member: " + n[0] + "/" + n[1]);
                    ctx.assertTrue(n[2] >= 1 && n[3] >= 1, "the troops split between A and B: A " + n[2] + " B " + n[3]);
                    a.setInvulnerable(false);
                    // 同 ac_boss_target_scope：加入保护期内的玩家先标记已加载，才吃得下致死伤害
                    if (!a.connection.hasClientLoaded())
                        a.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());
                    var lethal = a.damageSources().genericKill();
                    boolean took = a.hurtServer(ctx.getLevel(), lethal, Float.MAX_VALUE);
                    // 兵死后当场回满血并下线（BotPlayer.die），所以只看伤害吃没吃下；死没死由组里还有没有它判
                    ctx.assertTrue(took, "the lethal hit on A landed");
                    killAt[0] = t;
                    return false;
                }
                if (t - killAt[0] < 60) {
                    ctx.assertTrue(!b.driver.group.contains(aId[0]), "the dead A left the group at once: " + b.driver.group);
                    return false;
                }
                ctx.assertTrue(b.driver.group.equals(java.util.Set.of(bb.getUUID())), "only B is left: " + b.driver.group);
                int[] n = lockTally(server, b, boss, bb);
                SoldierGameTests.log("BOSS-GROUP after A: onB=%d/%d", n[2], n[1]);
                ctx.assertTrue(n[2] * 4 >= n[1] * 3, "at least three quarters target B now: " + n[2] + "/" + n[1]);
                restore.run();
                return true;
            } catch (RuntimeException | AssertionError failure) {
                restore.run();
                throw failure;
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_boss_lock_react_ignore", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void lockedIgnoreDoesNotHitBack(GameTestHelper ctx) {
        lockReact(ctx, io.github.noncontextual.playerecho.brain.core.LockReact.Mode.IGNORE, "ig");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_boss_lock_react_retaliate", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void lockedRetaliateHitsBackThenReturns(GameTestHelper ctx) {
        lockReact(ctx, io.github.noncontextual.playerecho.brain.core.LockReact.Mode.RETALIATE, "rt");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_boss_lock_react_nearest", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void lockedNearestKeepsTheCloseEnemyUntilItLeaves(GameTestHelper ctx) {
        lockReact(ctx, io.github.noncontextual.playerecho.brain.core.LockReact.Mode.NEAREST, "nr");
    }

    /**
     * 作者 11-19 锁定期间被近身打中的三种偏好：锁定目标 A 在他前方 12 格；一名兵 X 钉在他身后 34 格，敌人 E 贴着 X（1.5 格，比 A 离他远，不入组）拿铁剑
     * 每 15 tick 打 X 一下，共 3 下（h0、+15、+30）；之后 E 不再打、仍贴着到 h0 + 130，再退到 12 格外。
     * IGNORE：X 一直打 A；RETALIATE：挨打期间改打 E，h0 + 130（最后一下后 100 tick，超过 HIT_FROM_KEEP）回 A；NEAREST：挨打期间改打 E，h0 + 130 还打 E，E 退开 40 tick 内回 A
     */
    private static void lockReact(GameTestHelper ctx, io.github.noncontextual.playerecho.brain.core.LockReact.Mode mode, String tag) {
        String aName = "gt_lra_" + tag, eName = "gt_lre_" + tag;
        Vec3 aRel = new Vec3(40.5, 1, 52.5), xRel = new Vec3(40.5, 1, 6.5), eNear = new Vec3(42.0, 1, 6.5), eFar = new Vec3(40.5, 1, 18.5);
        BotUnit[] x = {null};
        io.github.noncontextual.playerecho.brain.core.LockReact.Mode[] before = {null};
        int[] at = {-1}, eAt = {-1}, h0 = {-1}, onE = {0}, firstE = {-1};
        Runnable restore = () -> {
            if (x[0] != null) x[0].lockReact = before[0];
            CritFixGameTests.kill(ctx, aName);
            CritFixGameTests.kill(ctx, eName);
        };
        boolean ignore = mode == io.github.noncontextual.playerecho.brain.core.LockReact.Mode.IGNORE, nearest = mode == io.github.noncontextual.playerecho.brain.core.LockReact.Mode.NEAREST;
        run(ctx, 900, false, false, (boss, b, t) -> {
            var server = ctx.getLevel().getServer();
            try {
                if (at[0] < 0) {
                    CritFixGameTests.spawn(ctx, aName, aRel, 180);
                    at[0] = t;
                    return false;
                }
                ctx.assertTrue(boss != null && boss.isAlive() && b.phase == JamatoBoss.Phase.FIGHT, "the boss is still fighting");
                var a = pin(server, aName, ctx.absoluteVec(aRel));
                if (a == null) {
                    ctx.assertTrue(t - at[0] < 100, "A joins");
                    return false;
                }
                if (x[0] == null) {
                    if (!b.driver.group.contains(a.getUUID())) {
                        ctx.assertTrue(t - at[0] < 200, "A enters the lock group: " + b.driver.group);
                        return false;
                    }
                    x[0] = troopNear(server, b, boss, ctx.absoluteVec(xRel));
                    ctx.assertTrue(x[0] != null, "a fielded soldier");
                    before[0] = x[0].lockReact;
                    x[0].lockReact = mode;
                    CritFixGameTests.spawn(ctx, eName, eNear, 0);
                    eAt[0] = t;
                    return false;
                }
                var xp = server.getPlayerList().getPlayer(x[0].id);
                ctx.assertTrue(xp != null && xp.isAlive(), "X is alive");
                xp.snapTo(ctx.absoluteVec(xRel));
                xp.setDeltaMovement(Vec3.ZERO);
                xp.setHealth(xp.getMaxHealth());
                boolean away = h0[0] >= 0 && t - h0[0] >= 130;
                var e = pin(server, eName, ctx.absoluteVec(away ? eFar : eNear));
                if (e == null) {
                    ctx.assertTrue(t - eAt[0] < 100, "E joins");
                    return false;
                }
                ctx.assertTrue(!b.driver.group.contains(e.getUUID()), "E, farther from him than A, stays out of the lock group: " + b.driver.group);
                int cur = x[0].targeting.current();
                if (h0[0] < 0) {
                    // 先确认 X 锁着 A 再开打
                    if (cur != a.getId()) {
                        ctx.assertTrue(t - eAt[0] < 200, "X targets the locked A before the hits: " + cur + " (A " + a.getId() + ", E " + e.getId()
                                + ", lock " + BrainProbe.legacyOf(x[0], "bossLockNow", Object.class) + " A uuid " + a.getUUID() + ", mode " + x[0].lockReact
                                + ", dist A " + String.format(java.util.Locale.ROOT, "%.1f", xp.distanceTo(a)) + " E " + String.format(java.util.Locale.ROOT, "%.1f", xp.distanceTo(e))
                                + ", sight A " + io.github.noncontextual.playerecho.brain.perception.LosCache.explain(xp, a) + ", group " + b.driver.group + ")");
                        return false;
                    }
                    e.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
                    h0[0] = t;
                }
                int since = t - h0[0];
                if (since <= 30 && since % 15 == 0) {
                    e.resetOnlyAttackStrengthTicker();
                    e.attack(xp);
                }
                if (since <= 45) {
                    if (cur == e.getId()) { onE[0]++; if (firstE[0] < 0) firstE[0] = since; }
                    if (since < 45) return false;
                    SoldierGameTests.log("BOSS-REACT %s hits window: onE=%d first=%d cur=%d a=%d e=%d", mode, onE[0], firstE[0], cur, a.getId(), e.getId());
                    if (ignore) ctx.assertTrue(onE[0] == 0 && cur == a.getId(), "IGNORE keeps A through the hits: onE " + onE[0] + " cur " + cur);
                    else ctx.assertTrue(onE[0] > 0, mode + " turns on the close attacker while it hits: cur " + cur);
                    return false;
                }
                if (since < 130) return false;
                if (since == 130) {
                    SoldierGameTests.log("BOSS-REACT %s +130 (E still close, 100 ticks after the last hit): cur=%d a=%d e=%d", mode, cur, a.getId(), e.getId());
                    if (nearest) ctx.assertTrue(cur == e.getId(), "NEAREST keeps the close attacker while it stays close: " + cur);
                    else ctx.assertTrue(cur == a.getId(), mode + " is back on A once the hit record lapsed: " + cur);
                    return false;
                }
                if (since < 170) {
                    if (cur == a.getId() && nearest) {
                        SoldierGameTests.log("BOSS-REACT NEAREST back on A %d ticks after E left", since - 130);
                        restore.run();
                        return true;
                    }
                    return false;
                }
                ctx.assertTrue(cur == a.getId(), mode + " targets A after E left close range: " + cur);
                restore.run();
                return true;
            } catch (RuntimeException | AssertionError failure) {
                restore.run();
                throw failure;
            }
        });
    }

    /**
     * 出了池的兵（不含他本人）里打着组里离自己最近（或比最近的只远 MELEE_REACH 以内：lockFor 的换人滞回）那名的人数、总人数、打 a 的、打 b 的
     */
    private static int[] lockTally(net.minecraft.server.MinecraftServer server, JamatoBoss.Boss b, ServerPlayer boss, ServerPlayer... named) {
        int[] out = new int[2 + named.length];
        for (var player : server.getPlayerList().getPlayers()) {
            var u = NullArmy.unitOf(player);
            if (u == null || u.standalone() || LeaderArmy.ofUnit(u) != b.army || u.command.held() || player == boss) continue;
            out[1]++;
            double near = Double.POSITIVE_INFINITY, mine = Double.NaN;
            for (java.util.UUID id : b.driver.group) {
                var q = server.getPlayerList().getPlayer(id);
                if (q == null || q.level() != player.level()) continue;
                double d = q.distanceTo(player);
                near = Math.min(near, d);
                if (q.getId() == u.targeting.current()) mine = d;
            }
            if (mine <= near + Range.MELEE_REACH + 0.5) out[0]++;
            for (int i = 0; i < named.length; i++) if (named[i] != null && u.targeting.current() == named[i].getId()) out[2 + i]++;
        }
        return out;
    }

    /** 出了池的一名兵（不是他本人）：离 at 最近的那名 */
    private static BotUnit troopNear(net.minecraft.server.MinecraftServer server, JamatoBoss.Boss b, ServerPlayer boss, Vec3 at) {
        BotUnit best = null;
        double bd = Double.POSITIVE_INFINITY;
        for (var player : server.getPlayerList().getPlayers()) {
            var u = NullArmy.unitOf(player);
            if (u == null || u.standalone() || LeaderArmy.ofUnit(u) != b.army || u.command.held() || player == boss) continue;
            double d = player.distanceToSqr(at);
            if (d < bd) { bd = d; best = u; }
        }
        return best;
    }

    /** 他放过的技能总数：配方（AutoSkills）+ 门技能（GateSkillRunner，ontology §9.2） */
    private static int skillsFired(JamatoBoss.Boss b) {
        return b.driver.fired.values().stream().mapToInt(Integer::intValue).sum() + gateSkills(b).values().stream().mapToInt(Integer::intValue).sum();
    }

    private static java.util.Map<String, Integer> gateSkills(JamatoBoss.Boss b) {
        var out = new java.util.LinkedHashMap<String, Integer>();
        for (var skill : GateSkills.Skill.values()) out.put(skill.key, BossFixtures.gateFired(b.army, skill));
        return out;
    }

    static ServerPlayer pin(net.minecraft.server.MinecraftServer server, String name, Vec3 abs) {
        var p = server.getPlayerList().getPlayerByName(name);
        if (p == null) return null;
        p.setInvulnerable(true);
        p.snapTo(abs);
        p.setDeltaMovement(Vec3.ZERO);
        return p;
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_boss_anti_mace", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800)
    public void aMaceDropOnHimMeetsAGateAndACommander(GameTestHelper ctx) {
        maceDrop(ctx, "gt_boss_mace", 12, -1);
    }

    /**
     * 宽敞室内（作者 11-19「JamatoP 在宽敞室内不放防空门」）：打起来以后整片场地（80 × 80）在地面上方 11 格封顶（室内净高 11 格），
     * 敌方假人在他头顶 8 格拿锤落下 → 同样落地前在他路线上开门、出一名指挥官
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_boss_anti_mace_indoor", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800)
    public void aMaceDropOnHimIndoorsMeetsAGateAndACommander(GameTestHelper ctx) {
        maceDrop(ctx, "gt_boss_mace_in", 8, 12);
    }

    /** 室内净高 9 格（y = 10 封顶）、头顶 7 格落下：浮空门（平台下空 4 格 + 门框 5 格）刚好放得下的最低净高 */
    @GameTest(environment = "fakesoldiers-gametest:ac_boss_anti_mace_low", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800)
    public void aMaceDropOnHimUnderANineBlockCeilingMeetsAGate(GameTestHelper ctx) {
        maceDrop(ctx, "gt_boss_mace_lo", 7, 10);
    }

    /**
     * R1（作者 11-21「只要我飞起来他们能朝我水平移动就行」，movement_fit_o11 §9 第 9 条）：打起来以后敌方假人穿鞘翅在他东 20 格、12 格高处绕小圈滑翔
     * → 他的兵 300 tick 内朝滑翔者水平靠近（平均水平距离至少缩短 4 格）。现行代码已经这样，这一项守住它
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_boss_air_chase", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800)
    public void histroopsMoveHorizontallyTowardAGlider(GameTestHelper ctx) {
        String foe = "gt_boss_fly";
        int[] at = {-1}, from = {-1};
        double[] d0 = {0};
        Vec3[] centre = {null};
        run(ctx, 900, (boss, b, t) -> {
            var server = ctx.getLevel().getServer();
            ServerPlayer p = server.getPlayerList().getPlayerByName(foe);
            if (at[0] < 0) {
                Vec3 rel = ctx.relativeVec(boss.position());
                CritFixGameTests.spawn(ctx, foe, new Vec3(rel.x + 20, rel.y + 12, rel.z), 0);
                centre[0] = boss.position().add(20, 12, 0);
                at[0] = t;
                return false;
            }
            if (p == null || p.tickCount < 2) {
                ctx.assertTrue(t - at[0] < 100, "the gliding foe came online");
                return false;
            }
            if (from[0] < 0) {
                p.setInvulnerable(true);
                p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new ItemStack(Items.ELYTRA));
                p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.FIREWORK_ROCKET));
                b.driver.target = p.getUUID();
                from[0] = t;
            }
            double a = (t - from[0]) * 0.25;
            p.snapTo(centre[0].add(Math.cos(a) * 3, 0, Math.sin(a) * 3));
            p.setDeltaMovement(-Math.sin(a) * 0.75, 0, Math.cos(a) * 0.75);
            p.setOnGround(false);
            p.startFallFlying();
            double sum = 0;
            int n = 0;
            for (BotUnit u : NullArmy.units().values()) {
                if (LeaderArmy.ofUnit(u) != b.army || u.command.held()) continue;
                ServerPlayer q = server.getPlayerList().getPlayer(u.id);
                if (q == null || q == boss) continue;
                sum += Math.hypot(q.getX() - centre[0].x, q.getZ() - centre[0].z);
                n++;
            }
            ctx.assertTrue(n > 0, "the boss has troops out");
            double mean = sum / n;
            if (t - from[0] == 20) d0[0] = mean;
            if (t - from[0] < 320) return false;
            ctx.assertTrue(mean <= d0[0] - 4, String.format("troops closed in horizontally on the glider: mean %.1f -> %.1f", d0[0], mean));
            SoldierGameTests.log("AC-BOSS-AIR-CHASE R1 %d troops mean horizontal distance %.1f -> %.1f (gliding=%s)", n, d0[0], mean, p.isFallFlying());
            CritFixGameTests.kill(ctx, foe);
            return true;
        });
    }

    /**
     * 防空门（ontology §9.2 antiAir）：室内净高 17 格（y = 18 封顶），敌方假人穿鞘翅、不拿锤，在他头顶 12 格绕半径 4 格的圈滑翔 →
     * 在推算落点上方开一座浮空门，不出 Bot，开 ANTI_AIR_OPEN（10 秒）后关。突袭（§9.2：目标一远就开门）先按住，免得场上的兵借门两秒打死滑翔者
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_boss_anti_air_glide", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800)
    public void aGliderCirclingOverHimIndoorsMeetsAnAntiAirGate(GameTestHelper ctx) {
        String foe = "gt_boss_glide";
        int[] at = {-1};
        boolean[] seen = {false};
        AntiAirCheck check = new AntiAirCheck();
        Vec3[] centre = {null};
        run(ctx, 900, (boss, b, t) -> {
            var server = ctx.getLevel().getServer();
            ServerPlayer p = server.getPlayerList().getPlayerByName(foe);
            if (at[0] < 0) {
                BossFixtures.holdRaid(b.army);
                Vec3 rel = ctx.relativeVec(boss.position());
                for (int x = 0; x < 80; x++) for (int z = 0; z < 80; z++)
                    ctx.setBlock(new net.minecraft.core.BlockPos(x, 18, z), net.minecraft.world.level.block.Blocks.STONE);
                CritFixGameTests.spawn(ctx, foe, new Vec3(rel.x + 4, rel.y + 12, rel.z), 0);
                centre[0] = boss.position().add(0, 12, 0);
                at[0] = t;
                return false;
            }
            if (!foeOnline(ctx, p, seen, t - at[0], "gliding")) return false;
            if (p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).getItem() != Items.ELYTRA) {
                p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new ItemStack(Items.ELYTRA));
                p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.FIREWORK_ROCKET));
                b.driver.target = p.getUUID();
                b.driver.current = p.getUUID();
            }
            double a = (t - at[0]) * 0.25;
            p.snapTo(centre[0].add(Math.cos(a) * 4, 0, Math.sin(a) * 4));
            p.setDeltaMovement(-Math.sin(a), 0, Math.cos(a));
            p.setOnGround(false);
            p.startFallFlying();
            ctx.assertTrue(!ItemCaps.mace(p.getMainHandItem()), "the glider holds no mace");
            if (!check.opened()) ctx.assertTrue(t - at[0] < 400, "an anti-air gate opened for the glider circling overhead (gliding=" + p.isFallFlying() + ")");
            if (!check.step(ctx, boss, b, t)) return false;
            CritFixGameTests.kill(ctx, foe);
            return true;
        });
    }

    /** 敌方假人在 boss 头顶 height 格拿锤落下；roof ≥ 0 时出手前在 y = roof 封顶（室内）：落地前开出防空门，不出 Bot，10 秒后关（ontology §9.2） */
    private static void maceDrop(GameTestHelper ctx, String foe, int height, int roof) {
        int[] at = {-1};
        boolean[] seen = {false};
        AntiAirCheck check = new AntiAirCheck();
        run(ctx, 900, (boss, b, t) -> {
            var server = ctx.getLevel().getServer();
            ServerPlayer p = server.getPlayerList().getPlayerByName(foe);
            if (at[0] < 0) {
                BossFixtures.holdRaid(b.army);
                Vec3 rel = ctx.relativeVec(boss.position());
                if (roof >= 0) for (int x = 0; x < 80; x++) for (int z = 0; z < 80; z++)
                    ctx.setBlock(new net.minecraft.core.BlockPos(x, roof, z), net.minecraft.world.level.block.Blocks.STONE);
                CritFixGameTests.spawn(ctx, foe, new Vec3(rel.x + 1, rel.y + height, rel.z), 0);
                at[0] = t;
                return false;
            }
            if (!foeOnline(ctx, p, seen, t - at[0], "mace")) return false;
            if (!ItemCaps.mace(p.getMainHandItem())) {
                p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.MACE));
                b.driver.target = p.getUUID();
                b.driver.current = p.getUUID();
            }
            if (!check.opened()) ctx.assertTrue(!p.onGround() || t - at[0] < 4, "a gate opened on his way down before he landed");
            if (!check.step(ctx, boss, b, t)) return false;
            CritFixGameTests.kill(ctx, foe);
            return true;
        });
    }

    /**
     * 敌方假人上线并保持活着到检查结束：场上的兵会正当地打他（§9.2 门不出兵，但在场的兵照常索敌），测试只看门，所以每 tick 无敌 + 满血。
     * 没上线与上线后没了分开报（后者 = 被打死或掉线，不是登录超时）
     */
    private static boolean foeOnline(GameTestHelper ctx, ServerPlayer p, boolean[] seen, int since, String what) {
        if (p == null) {
            ctx.assertTrue(!seen[0], "the " + what + " foe was online and is gone before the check (killed or disconnected)");
            ctx.assertTrue(since < 100, "the " + what + " foe came online");
            return false;
        }
        seen[0] = true;
        p.setInvulnerable(true);
        p.setHealth(p.getMaxHealth());
        return p.tickCount >= 2;
    }

    /** 防空门的三件事：开在推算落点附近（他身边 NEAR 格内的落点上方，门本身再偏几格）、门里不出 Bot、开 ANTI_AIR_OPEN 后关 */
    private static final class AntiAirCheck {
        int opened = -1, fired = -1;
        boolean midway;

        boolean opened() { return fired >= 0; }

        /** true = 检查完 */
        boolean step(GameTestHelper ctx, ServerPlayer boss, JamatoBoss.Boss b, int t) {
            var stands = BossFixtures.antiAirStands(b.army);
            if (opened < 0) {
                if (fired < 0) {
                    if (BossFixtures.gateFired(b.army, GateSkills.Skill.ANTI_AIR) == 0) return false;
                    fired = t;
                }
                // 门框按 tick 搭起来：开门那一刻还没有落脚点
                if (stands.isEmpty()) {
                    ctx.assertTrue(t - fired < 60, "the anti-air gate that fired stands within 60 ticks");
                    return false;
                }
                for (var s : stands)
                    ctx.assertTrue(Math.hypot(s.getX() + 0.5 - boss.getX(), s.getZ() + 0.5 - boss.getZ()) <= 10,
                            "the anti-air gate stands near the predicted impact by him: gate " + s.toShortString() + " boss " + boss.blockPosition().toShortString());
                opened = t;
                return false;
            }
            int open = GateSkills.ANTI_AIR_OPEN;
            if (t - fired < open - 10) {
                ctx.assertTrue(BossFixtures.antiAirSpawned(b.army) == 0, "the anti-air gate sends no Bot");
                return false;
            }
            if (!midway) {
                ctx.assertTrue(!stands.isEmpty() && BossFixtures.antiAirSpawned(b.army) == 0, "the anti-air gate stays open almost " + open + " ticks and sent no Bot");
                midway = true;
            }
            if (t - fired < open + 20) return false;
            ctx.assertTrue(stands.isEmpty(), "the anti-air gate closed about " + open + " ticks after opening: still " + stands);
            ctx.assertTrue(BossFixtures.gateFired(b.army, GateSkills.Skill.ANTI_AIR) == 1, "no second anti-air gate within the cooldown: " + BossFixtures.gateFired(b.army, GateSkills.Skill.ANTI_AIR));
            return true;
        }
    }

    /**
     * 秒换图腾（作者 11-15「boss 最好秒换图腾，我怕他换不出来直接死了」）：每 2 tick 一下致命伤害，他身上有几枚普通图腾就挺过几下，下一下弹的是信物、
     * 他还活着；之后全军坠虚空、他本人留下（作者 11-27 / 11-30，同 aFarEnemyDrawsARaidAndThePoppedTokenVoidsTheArmy）。伤害一次比一次大：受击无敌帧里同样大的一下不算数
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_boss_totem_swap", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void quickLethalHitsPopEveryTotemThenTheToken(GameTestHelper ctx) {
        int[] plan = {-1}, hits = {0}, last = {-1};
        run(ctx, 900, (boss, b, t) -> {
            if (plan[0] < 0) {
                int n = ItemCaps.totem(boss.getOffhandItem()) ? 1 : 0;
                boolean token = JamatoBoss.bossToken(boss.getOffhandItem());
                for (int i = 0; i < 36; i++) {
                    if (ItemCaps.totem(boss.getInventory().getItem(i))) n++;
                    token |= JamatoBoss.bossToken(boss.getInventory().getItem(i));
                }
                ctx.assertTrue(n >= 1 && token, "he carries ordinary totems (" + n + ") and the NULL token");
                plan[0] = n + 1;
                last[0] = t;
                return false;
            }
            if (hits[0] < plan[0]) {
                if (t - last[0] < 2) return false;
                ctx.assertTrue(boss.isAlive() && units(b.army) > 0, "he is still alive with his army before hit " + (hits[0] + 1) + " of " + plan[0]);
                if (hits[0] < plan[0] - 1) ctx.assertTrue(ItemCaps.totem(boss.getOffhandItem()), "an ordinary totem is in his off hand before hit " + (hits[0] + 1));
                else ctx.assertTrue(JamatoBoss.bossToken(boss.getOffhandItem()), "the token comes last, already in his off hand");
                boss.hurtServer(ctx.getLevel(), boss.damageSources().generic(), 1000f * (1 << hits[0]));
                ctx.assertTrue(boss.isAlive(), "hit " + (hits[0] + 1) + " popped a totem and he survived");
                hits[0]++;
                last[0] = t;
                return false;
            }
            if (t - last[0] < 5) return false;
            ctx.assertTrue(units(b.army) == 1 && NullArmy.unitOf(boss) != null && boss.isAlive(),
                    "after the token popped the army went into the void and JamatoP stays: " + units(b.army) + " left");
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_boss_target_scope", structure = "fakesoldiers-gametest:arena", maxTicks = 240)
    public void explicitBotAndLocalFallbackAreEncounterOnly(GameTestHelper ctx) {
        var world = ctx.getLevel();
        var server = world.getServer();
        var army = LeaderArmy.nul();
        var opponent = LeaderArmy.of("gt_boss_opponents");
        String observerName = "gt_jam_view", nearName = "gt_jam_near";
        io.github.noncontextual.playerecho.boss.BossSummons.remove("jamatop", server);
        var original = army.file.json();
        var originalOpponent = opponent.file.json();
        CritFixGameTests.spawn(ctx, observerName, new Vec3(8.5, 1, 8.5), 0);
        CritFixGameTests.spawn(ctx, nearName, new Vec3(10.5, 1, 8.5), 0);
        ctx.assertTrue(GtFixtures.troop(world, ctx.absoluteVec(new Vec3(20.5, 1, 8.5)), 0,
                TroopFixture.SOLDIER, null, false, 1, opponent), "spawn opposing army soldier");
        String soldierName = BotSpawning.lastSpawned;
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            var observer = server.getPlayerList().getPlayerByName(observerName);
            var near = server.getPlayerList().getPlayerByName(nearName);
            var target = server.getPlayerList().getPlayerByName(soldierName);
            if (observer == null || near == null || near.tickCount < ChaseGameTests.JOIN_WAIT || target == null || NullArmy.unitOf(target) == null) return;
            done[0] = true;
            var at = observer.position();
            try {
                // 等上线保护结束时敌军 Bot 会移动，重新布置远近两名候选。
                near.setPos(at.x + 2, at.y, at.z);
                target.setPos(at.x + 12, at.y, at.z);
                for (var mode : java.util.List.of(net.minecraft.world.level.GameType.CREATIVE, net.minecraft.world.level.GameType.SPECTATOR)) {
                    near.setGameMode(mode);
                    BossFixtures.spawn(server, world, at, 0, near, observer);
                    ctx.assertTrue(BossSummons.jamato() == null, "reject " + mode + " before starting an encounter");
                }
                near.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
                army.allies.add(near.getUUID());
                BossFixtures.spawn(server, world, at, 0, near, observer);
                ctx.assertTrue(BossSummons.jamato() == null, "reject allied Carpet player");
                army.allies.remove(near.getUUID());
                var originalPrimary = java.util.UUID.randomUUID();
                army.primaryPick.primary.computeIfAbsent(1, ignored -> new java.util.LinkedHashSet<>()).add(originalPrimary);
                army.activeTargets.add("minecraft:zombie");
                String result = BossFixtures.spawn(server, world, at, 0, target, observer);
                var b = BossSummons.jamato();
                ctx.assertTrue(b != null && target.getUUID().equals(b.driver.target), "lock opposing army Bot: " + result);
                var candidates = AutoSkills.enemies(server, army, observer, 96);
                ctx.assertTrue(candidates.contains(near) && candidates.contains(target), "Carpet player and enrolled enemy soldier both qualify");
                ctx.assertTrue(AutoSkills.pick(server, b.driver, observer, candidates) == target, "explicit Bot wins over nearer Carpet player");
                var previousPos = target.position();
                target.teleportTo(server.getLevel(net.minecraft.world.level.Level.NETHER), at.x, 90, at.z, java.util.Set.of(), 0, 0, false);
                candidates = AutoSkills.enemies(server, army, observer, 96);
                ctx.assertTrue(!candidates.contains(target) && AutoSkills.pick(server, b.driver, observer, candidates) == near
                        && target.getUUID().equals(b.driver.target), "different dimension keeps the lock and engages the local opponent");
                target.teleportTo(world, previousPos.x, previousPos.y, previousPos.z, java.util.Set.of(), 0, 0, false);
                ctx.assertTrue(AutoSkills.pick(server, b.driver, observer, candidates) == target, "returning opponent resumes lock");
                army.allies.add(target.getUUID());
                ctx.assertTrue(AutoSkills.pick(server, b.driver, observer, AutoSkills.enemies(server, army, observer, 96)) == near
                        && b.driver.target == null, "allegiance change releases lock permanently");
                army.allies.remove(target.getUUID());
                ctx.assertTrue(AutoSkills.pick(server, b.driver, observer, AutoSkills.enemies(server, army, observer, 96)) == near, "without a lock use nearest enemy");

                b.driver.target = java.util.UUID.randomUUID();
                ctx.assertTrue(AutoSkills.pick(server, b.driver, observer, AutoSkills.enemies(server, army, observer, 96)) == near
                        && b.driver.target == null, "offline UUID releases the lock");
                b.driver.target = near.getUUID();
                b.driver.track(near);
                if (!near.connection.hasClientLoaded())
                    near.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());
                var lethal = near.damageSources().genericKill();
                ctx.assertTrue(!near.isInvulnerableTo(world, lethal), "fixture is vulnerable, loaded=" + near.connection.hasClientLoaded() + " teleporting=" + near.isChangingDimension());
                boolean damaged = near.hurtServer(world, lethal, Float.MAX_VALUE);
                ctx.assertTrue(damaged, "lethal damage must be accepted after player join protection, age=" + near.tickCount + " health=" + near.getHealth());
                ctx.assertTrue(b.driver.target == null && b.driver.current == null, "actual player death immediately clears lock and tracking");
                Hostility.set(army, Hostility.Kind.PLAYER, observer.getStringUUID(), Hostility.Level.ENEMY, observerName);
                for (int pass = 0; pass < 2; pass++) {
                    ctx.assertTrue(WorldState.save(), "write encounter state");
                    var root = WorldState.read(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT));
                    var savedArmy = root.getAsJsonObject(LeaderArmy.KEY).getAsJsonObject(army.faction);
                    var saved = savedArmy.getAsJsonObject("enemyPlayers");
                    ctx.assertTrue(savedArmy.getAsJsonObject("primary").getAsJsonArray("1").contains(new com.google.gson.JsonPrimitive(originalPrimary.toString()))
                            && savedArmy.getAsJsonArray("activeTargets").contains(new com.google.gson.JsonPrimitive("minecraft:zombie")), "existing primary and hostile mob survive, pass " + pass);
                    ctx.assertTrue(saved != null && saved.has(observer.getStringUUID()) && !saved.has(target.getStringUUID()) && !saved.has(near.getStringUUID()),
                            "manual wartime edit survives while ordinary encounter opponents stay out of the file, pass " + pass);
                    if (pass == 0) io.github.noncontextual.playerecho.boss.BossSummons.remove("jamatop", server);
                }
                ctx.assertTrue(!BossSummons.hostilePlayer(army, near), "encounter hostility disappears on remove");
            } catch (java.io.IOException ex) {
                throw new java.io.UncheckedIOException(ex);
            } finally {
                io.github.noncontextual.playerecho.boss.BossSummons.remove("jamatop", server);
                Dismissal.sendOff(server, soldierName);
                CritFixGameTests.kill(ctx, observerName);
                CritFixGameTests.kill(ctx, nearName);
                army.file.read(original);
                opponent.file.read(originalOpponent);
                WorldState.save();
            }
            ctx.succeed();
        });
    }

    /** 一张地图只有一支 NULL 军（作者 11-15「只能有一个，看先后」）：有人带着 NULL 信物时召唤拒绝、说出是谁；撤下之后 NULL 军空出来、时期回到召唤前 */
    @GameTest(environment = "fakesoldiers-gametest:ac_boss_null_taken", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void aCarriedNullTokenRefusesTheBossAndRemoveFreesTheArmy(GameTestHelper ctx) {
        var server = ctx.getLevel().getServer();
        String holder = "gt_boss_holder";
        io.github.noncontextual.playerecho.boss.BossSummons.remove("jamatop", server);
        String eraBefore = LeaderArmy.nul().preset().id();
        CritFixGameTests.spawn(ctx, holder, new Vec3(10.5, 1, 10.5), 0);
        int[] t = {0};
        boolean[] done = {false};
        boolean[] awaitingPlayer = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            ServerPlayer p = server.getPlayerList().getPlayerByName(holder);
            if (p == null || p.tickCount < 2) return;
            int now = t[0]++;
            try {
                if (awaitingPlayer[0]) {
                    var army = LeaderArmy.nul();
                    if (!p.getUUID().equals(army.leader) || !p.getUUID().equals(Tokens.holder(army.faction))) return;
                    var savedArmy = army.file.json();
                    boolean placeBefore = BossBlockRule.PLACE.enabled, digBefore = BossBlockRule.DIG.enabled;
                    try {
                        // 同一支 NULL 军现在由玩家的有效信物接管。用一名成员核验行动权限。
                        army.members.put("gt_postboss", 1);
                        army.squadPlace.put(1, true);
                        army.squadDig.put(1, true);
                        BossBlockRule.PLACE.enabled = false;
                        BossBlockRule.DIG.enabled = false;
                        ctx.assertTrue(LeaderArmy.placeAllowed("gt_postboss") && LeaderArmy.digAllowed("gt_postboss"), "the new player leader's Bot can place and dig");
                    } finally {
                        army.file.read(savedArmy);
                        BossBlockRule.PLACE.enabled = placeBefore;
                        BossBlockRule.DIG.enabled = digBefore;
                        p.getInventory().clearContent();
                        io.github.noncontextual.playerecho.army.GtArmies.releaseHolder(p.getUUID());
                        army.leader = null;
                    }
                    done[0] = true;
                    CritFixGameTests.kill(ctx, holder);
                    ctx.succeed();
                    return;
                }
                if (now == 0) p.setItemInHand(InteractionHand.MAIN_HAND, Tokens.claim(p, LeaderArmy.nul(), true, false).token());
                if (now < 3) return;
                String msg = BossFixtures.spawn(server, ctx.getLevel(), ctx.absoluteVec(new Vec3(10.5, 1, 10.5)), 0, null, null);
                ctx.assertTrue(!msg.startsWith("JamatoP") && msg.contains(holder) && BossSummons.jamato() == null, "refused while " + holder + " carries the NULL token: " + msg);
                // 对照：他放下信物（清背包）后可以召唤；撤下后 NULL 军没有归属人、时期回到召唤前
                p.getInventory().clearContent();
                io.github.noncontextual.playerecho.army.GtArmies.releaseHolder(p.getUUID());
                LeaderArmy.nul().leader = null;
                String ok = BossFixtures.spawn(server, ctx.getLevel(), ctx.absoluteVec(new Vec3(10.5, 1, 10.5)), 0, null, p);
                ctx.assertTrue(ok.startsWith("JamatoP") && LeaderArmy.nul().preset().id().equals("jamatop"), "control: with the token put away the boss comes and NULL turns jamato: " + ok);
                ctx.assertTrue(BossSummons.jamato().driver.target == null && p.getUUID().equals(BossSummons.jamato().player), "summoner positions the entrance without a targeting lock");
                var army = LeaderArmy.nul();
                var other = LeaderArmy.of("gt_boss_opponents");
                var savedOther = other.file.json();
                boolean placeBefore = BossBlockRule.PLACE.enabled, digBefore = BossBlockRule.DIG.enabled;
                try {
                    other.members.put(holder, 1);
                    other.squadPlace.put(1, true);
                    other.squadDig.put(1, true);
                    BossBlockRule.PLACE.enabled = false;
                    BossBlockRule.DIG.enabled = false;
                    ctx.assertTrue(LeaderArmy.placeAllowed(p) && LeaderArmy.digAllowed(p), "player side retains both permissions during the fight");
                    io.github.noncontextual.playerecho.boss.BossSummons.remove("jamatop", server);
                    ctx.assertTrue(BossSummons.jamato() == null && Tokens.holder(LeaderArmy.ROOT_KEYED) == null && army.preset().id().equals(eraBefore),
                            "remove frees the NULL army and puts its era back");
                    p.setItemInHand(InteractionHand.MAIN_HAND, Tokens.claim(p, army, true, false).token());
                    awaitingPlayer[0] = true;
                } finally {
                    other.file.read(savedOther);
                    BossBlockRule.PLACE.enabled = placeBefore;
                    BossBlockRule.DIG.enabled = digBefore;
                }
            } catch (RuntimeException failed) {
                done[0] = true;
                io.github.noncontextual.playerecho.boss.BossSummons.remove("jamatop", server);
                CritFixGameTests.kill(ctx, holder);
                throw failed;
            }
        });
    }

    /** 对照：-Dplayerecho.boss=false 时命令拒绝、什么都不生成 */
    @GameTest(environment = "fakesoldiers-gametest:ac_boss_off", structure = "fakesoldiers-gametest:arena", maxTicks = 40)
    public void theSwitchRefusesTheCommand(GameTestHelper ctx) {
        var server = ctx.getLevel().getServer();
        String was = System.getProperty("playerecho.boss");
        System.setProperty("playerecho.boss", "false");
        try {
            io.github.noncontextual.playerecho.boss.BossSummons.remove("jamatop", server);
            int batches = GateBatches.all().size();
            String msg = BossFixtures.spawn(server, ctx.getLevel(), ctx.absoluteVec(new Vec3(10.5, 1, 10.5)), 0, null, null);
            ctx.assertTrue(!msg.startsWith("JamatoP") && BossSummons.jamato() == null && GateBatches.all().size() == batches,
                    "the switch refuses and nothing opens: " + msg);
        } finally {
            if (was == null) System.clearProperty("playerecho.boss");
            else System.setProperty("playerecho.boss", was);
        }
        ctx.succeed();
    }

    // ---------------- replay_fix_1121 §B（o11/replay-fix-b） ----------------

    /**
     * B2：整局总数 = 编制 count（将军 5、指挥官 3）。§9（ontology §9.1、§9.4）起总数是军队这一行能出的命数，不是开场全部生成：
     * 开场在场 = field，待命 = min(总数 − 在场, ⌈1.5 × field⌉ − field)，阵亡才从剩余里补。所以这里核：编制行的总数是 5 / 3，
     * 打起来后 300 tick 内出现过的不同的命：将军 5（field = count）、指挥官 = field + 待命（1 + 1 = 2），任何一行都不超过总数
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_rfb_boss_totals", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void rfbWholeFightTotalsAreFiveGeneralsThreeCommanders(GameTestHelper ctx) {
        int[] from = {-1};
        String[] keys = {"soldier", "general", "commander"};
        @SuppressWarnings("unchecked") java.util.Set<String>[] seen = new java.util.Set[]{new java.util.HashSet<>(), new java.util.HashSet<>(), new java.util.HashSet<>()};
        run(ctx, 900, (boss, b, t) -> {
            var rows = io.github.noncontextual.playerecho.boss.BossSummons.spec("jamatop").plan().positions();
            int[] count = new int[3], expect = new int[3];
            for (var row : rows) for (int i = 0; i < 3; i++) if (keys[i].equals(TroopFixture.key(row))) {
                count[i] += row.count();
                int field = row.field(), staged = Math.max(0, Math.min(row.count() - field, (int) Math.ceil(1.5 * field) - field));
                expect[i] += field + staged;
            }
            if (from[0] < 0) {
                ctx.assertTrue(count[1] == 5 && count[2] == 3, "the JamatoP squad's totals are generals 5 / commanders 3: " + count[1] + " / " + count[2]);
                from[0] = t;
            }
            var lives = new java.util.HashSet<String>();
            for (BotUnit u : NullArmy.units().values()) {
                if (u.standalone() || LeaderArmy.ofUnit(u) != b.army || !u.spec.placement().troop()) continue;
                ctx.assertTrue(lives.add(u.incarnation) && GtFixtures.defaultTroop(u, TroopFixture.of(u)), "count each configured troop life once: " + u.spec);
                for (int i = 0; i < 3; i++) if (keys[i].equals(TroopFixture.of(u).key)) seen[i].add(u.incarnation);
            }
            for (int i = 0; i < 3; i++) ctx.assertTrue(seen[i].size() <= count[i], keys[i] + " lives never exceed the row total " + count[i] + ": " + seen[i].size());
            if (t - from[0] < 300) return false;
            SoldierGameTests.log("RFB-B2 lives soldier=%d general=%d commander=%d (totals %s, field+staged %s)", seen[0].size(), seen[1].size(), seen[2].size(),
                    java.util.Arrays.toString(count), java.util.Arrays.toString(expect));
            ctx.assertTrue(seen[1].size() == expect[1] && seen[2].size() == expect[2],
                    "generals / commanders out or standing by: " + seen[1].size() + " / " + seen[2].size() + ", want field + staged " + expect[1] + " / " + expect[2]);
            return true;
        });
    }

    /**
     * B2（录像 r2 13:55:33）：开着门、还没出兵的波占下的待命兵，别的波不能再算；出兵时这一波调到的就是它占下的。
     * §9（ontology）后编制没有单独的预备行（rc.4 的 r1 并进 m1：count 34 / field 22），待命 = m1 行里 held 的兵（维持待命数按 §9.4 公式）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_rfb_boss_claim", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800)
    public void rfbAWaveClaimsItsStandbyUntilItDeploys(GameTestHelper ctx) {
        GateWave[] w = {null};
        int[] want = {-1};
        var claimed = new java.util.LinkedHashMap<String, String>();
        run(ctx, 900, (boss, b, t) -> {
            if (w[0] != null) return deployed(ctx, w[0], want[0], claimed, b, t);
            java.util.UUID instance = NullArmy.unitOf(boss).spec.placement().address().instance();
            java.util.function.Supplier<java.util.List<String>> standby = () -> io.github.noncontextual.playerecho.army.LeaderArmy.claimHeld(java.util.Map.of("m1", 99),
                    NullArmy.units().keySet(), (row, name) -> {
                        var seat = NullArmy.units().get(name).spec.placement();
                        return LeaderArmy.ofUnit(NullArmy.units().get(name)) == b.army && seat.address() != null
                                && row.equals(io.github.noncontextual.playerecho.unit.Position.baseId(seat.address().row()));
                    });
            var names = standby.get();
            for (String name : names) {
                var unit = NullArmy.units().get(name);
                ctx.assertTrue(unit.command.held() && GtFixtures.defaultTroop(unit, TroopFixture.SOLDIER) && instance.equals(unit.spec.placement().address().instance()),
                        "only held soldiers from this summon's soldier row can join the wave: " + name + " " + unit.spec);
                claimed.put(name, unit.incarnation);
            }
            want[0] = names.size();
            ctx.assertTrue(want[0] > 0, "standby soldiers of the m1 row at FIGHT: " + want[0]);
            StrikeSettings s = GateWave.batchSettings(StrikeSettings.Placement.SURFACE, 2);
            w[0] = GateWave.open(ctx.getLevel().getServer(), b.army, boss, java.util.List.of(boss.blockPosition().offset(6, 0, 0)), java.util.List.of(s),
                    names, 0, "rfb", 20, Integer.MAX_VALUE);
            ctx.assertTrue(w[0] != null && names.stream().allMatch(GateWave::selected)
                    && claimed.values().stream().distinct().count() == want[0], "the wave claims each original life once");
            int left = standby.get().size();
            SoldierGameTests.log("RFB-B2 claim want=%d left=%d", want[0], left);
            ctx.assertTrue(left == 0, "a second wave sees no free soldier while the first one is opening: " + left);
            return false;
        });
    }

    /** 这一波出完兵：调走的就是它占下的那几条命，一名不差 */
    private static boolean deployed(GameTestHelper ctx, GateWave w, int want, java.util.Map<String, String> claimed, JamatoBoss.Boss b, int t) {
        if (w.gates == 0 && GateWave.live().contains(w)) {
            ctx.assertTrue(t < 1500, "the test wave stages");
            return false;
        }
        SoldierGameTests.log("RFB-B2 staged gates=%d sent=%d want=%d", w.gates, w.sent, want);
        claimed.forEach((name, life) -> ctx.assertTrue(life.equals(b.army.life(name))
                && !Squad.isPool(b.army.squadOf(name)), "the wave pulled the same life out of reserve: " + name));
        ctx.assertTrue(w.sent == want, "the wave deploys what it claimed: " + w.sent + " of " + want);
        return true;
    }

    /**
     * B1 / B4（录像 r1 t6877–7200、r2 t13118）：满血（或碎图腾回满）后不为回血再吃、不飞离，照常追身边的锁定目标。
     * 敌人钉在他前方 8 格地面（无敌）；先打掉一枚普通图腾，回满后 600 tick 内：离敌水平距离不超过满血那一刻 + RFB_GROW（不再拉远），
     * RFB_BACK tick 内回到 RFB_NEAR 以内、之后不超过 RFB_FAR；满血开吃不超过 1 口。
     * 回血阶段的脱身珍珠（escape:windPearl，20–31 格）是 HEAL 选的手段，不算离开（W3-13，docs/coding_loop.md「W3 L5 落地」）
     */
    static final double RFB_FAR = 24, RFB_NEAR = 8, RFB_GROW = 2;
    /** replay_fix_1121 B1 / B4，W3-13 */
    static final int RFB_BACK = 200;

    @GameTest(environment = "fakesoldiers-gametest:ac_rfb_boss_chase", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void rfbAfterHealingFullHeKeepsChasing(GameTestHelper ctx) {
        String foeName = "gt_rfb_foe";
        int[] at = {-1}, popAt = {-1}, fullAt = {-1}, fullBites = {0};
        double[] far = {0}, atFull = {Double.NaN};
        int[] backAt = {-1};
        boolean[] using = {false};
        Vec3[] foeAbs = {null};
        run(ctx, 900, (boss, b, t) -> {
            var server = ctx.getLevel().getServer();
            try {
                if (at[0] < 0) {
                    foeAbs[0] = boss.position().add(0, 0, 8);
                    CritFixGameTests.spawn(ctx, foeName, ctx.relativeVec(foeAbs[0]), 180);
                    at[0] = t;
                    return false;
                }
                var foe = pin(server, foeName, foeAbs[0]);
                if (foe == null) {
                    ctx.assertTrue(t - at[0] < 100, "the enemy joins");
                    return false;
                }
                ctx.assertTrue(boss != null && boss.isAlive(), "the boss is alive");
                if (popAt[0] < 0) {
                    if (t - at[0] < 60) return false;
                    boss.hurtServer(ctx.getLevel(), boss.damageSources().generic(), 1000f);
                    ctx.assertTrue(boss.isAlive(), "an ordinary totem saved him");
                    popAt[0] = t;
                    return false;
                }
                boolean apple = boss.isUsingItem() && (boss.getUseItem().is(net.minecraft.world.item.Items.GOLDEN_APPLE) || boss.getUseItem().is(net.minecraft.world.item.Items.ENCHANTED_GOLDEN_APPLE));
                if (fullAt[0] < 0) {
                    if (boss.getHealth() < boss.getMaxHealth()) {
                        ctx.assertTrue(t - popAt[0] < 800, "he heals back to full after the totem pop");
                        using[0] = apple;
                        return false;
                    }
                    fullAt[0] = t;
                }
                if (apple && !using[0] && boss.getHealth() >= boss.getMaxHealth()) fullBites[0]++;
                using[0] = apple;
                double flat = Math.hypot(foe.getX() - boss.getX(), foe.getZ() - boss.getZ());
                if (Double.isNaN(atFull[0])) atFull[0] = flat;
                ctx.assertTrue(flat <= Math.max(atFull[0], RFB_NEAR) + RFB_GROW, "after full HP he does not pull further away: flat " + flat + " vs " + atFull[0] + " at full");
                BotUnit bu = NullArmy.unitOf(boss);
                String prim = bu == null ? null : BrainProbe.of(bu).primarySkill();
                boolean ranged = "crossbowStyle".equals(prim) || "bowShot".equals(prim);
                boolean engaged = flat <= RFB_NEAR || (ranged && bu.target == foe && flat <= RFB_FAR);
                if (backAt[0] < 0 && engaged) backAt[0] = t - fullAt[0];
                ctx.assertTrue(backAt[0] >= 0 || t - fullAt[0] <= RFB_BACK, "back within range of the enemy " + RFB_BACK + " ticks after full HP: flat " + flat + " primary=" + prim);
                if (backAt[0] >= 0) far[0] = Math.max(far[0], flat);
                if ((t - fullAt[0]) % 40 == 0)
                    SoldierGameTests.log("RFB-B4 t%d back=%d flat=%.1f max=%.1f hp=%.1f abs=%.1f glide=%s fullBites=%d need=%s", t - fullAt[0], backAt[0], flat, far[0], boss.getHealth(),
                            boss.getAbsorptionAmount(), boss.isFallFlying(), fullBites[0], (NullArmy.unitOf(boss).shadow == null ? null : NullArmy.unitOf(boss).shadow.snap.need));
                ctx.assertTrue(fullBites[0] <= 1, "no apples for healing at full HP: " + fullBites[0]);
                ctx.assertTrue(far[0] <= RFB_FAR, "once back he stays on the enemy: max flat " + far[0] + " since t" + backAt[0]);
                if (t - fullAt[0] < 600) return false;
                CritFixGameTests.kill(ctx, foeName);
                return true;
            } catch (RuntimeException | AssertionError failure) {
                CritFixGameTests.kill(ctx, foeName);
                throw failure;
            }
        });
    }

    // ---------------- W4-A ----------------

    /** W4-A 逐决策记录的一行：需要、primary、目标、命令层、目标板、M0、LOD；读不到的段写 ? */
    static String idleLine(ServerPlayer p, BotUnit u) {
        BrainProbe b = BrainProbe.of(u);
        StringBuilder sb = new StringBuilder();
        sb.append("need=").append(b.need()).append(" primary=").append(b.primarySkill());
        sb.append(" tgt=").append(u.target == null ? "-" : u.target.getName().getString()).append(" cur=").append(probe(b, "targeting.current()")).append(" src=").append(probe(b, "targeting.source()"));
        sb.append(" hunt=").append(probe(b, "huntUnknown")).append(" lock=").append(u.lockedOn);
        var o = u.order();
        sb.append(" order=").append(o == null ? "-" : o.mode() + (o.move() ? "+" : "") + (o.dest() == null ? "@-" : String.format("@%.0f,%.0f,%.0f", o.dest().x(), o.dest().y(), o.dest().z())));
        sb.append(" ret=").append(b.returns() == null ? "-" : b.returns().active() + "/" + b.returns().reason());
        sb.append(" homing=").append(u.command.homing()).append(" cant=").append(u.command.returnTries.cantReturn()).append(" retryAt=").append(u.command.retryAt()).append(" retries=").append(u.command.returnRetries());
        var g = io.github.noncontextual.playerecho.brain.control.route.Goals.goalOf(u);
        sb.append(" goal=").append(g == null ? "-" : g.source() + String.format("@%.0f,%.0f,%.0f", g.at().x(), g.at().y(), g.at().z())).append(" setAt=").append(u.goals.setAt());
        sb.append(" m0=").append(probe(b, "shadow.m0Purpose")).append(" far=").append(probe(b, "shadow.far()")).append(" light=").append(probe(b, "shadow.light()"));
        sb.append(" decided=").append(probe(b, "brain.snap().tick")).append(" fb=").append(probe(b, "followBranch"));
        sb.append(" lift=").append(probe(b, "shadow.mace.lift.state()")).append(" yielded=").append(probe(b, "shadow.flightIntake.travel.yielded()")).append(" dest=").append(probe(b, "shadow.m0Dest"))
                .append(" net=").append(ElytraNet.active(p)).append(" ground=").append(p.onGround()).append(" glide=").append(p.isFallFlying());
        return sb.toString();
    }

    private static String probe(BrainProbe b, String path) {
        try {
            return String.valueOf(b.legacy(path, Object.class));
        } catch (RuntimeException e) {
            return "?";
        }
    }

    /**
     * W4-A（r1 G / _________ 离 Boss 与作者 110–217 格站着几分钟，没有 [m0] 也没有 [stall]）：Boss 打起来、唯一的敌人关在离他 18 格的石壳里，
     * 一名将军挪到离 Boss 150 格的平地上（64 格内没有真人，远档 LOD），有一条地面路连回来。800 tick 内它离 Boss 要近 40 格以上
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_w4_idle_far", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2600)
    public void aGeneralFarFromTheBossWalksBack(GameTestHelper ctx) {
        idleFar(ctx, false, false);
    }

    /** 同上，将军落在四周 2 格高墙的坑里（r1 G 落进玻璃楼边 2 格高的平台缝） */
    @GameTest(environment = "fakesoldiers-gametest:ac_w4_idle_pit", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2600)
    public void aGeneralInAPitFarFromTheBossGetsOut(GameTestHelper ctx) {
        idleFar(ctx, true, false);
    }

    /** 同上，带锤 + 鞘翅 + 烟花的兵挪到远处平台外的虚空上方（r1 G 06:22:48、r3 Lich / Shade 的 elytranet 虚空自救落地后不动） */
    @GameTest(environment = "fakesoldiers-gametest:ac_w4_idle_net", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2600)
    public void aMaceSoldierRescuedFromTheVoidFarFromTheBossWalksBack(GameTestHelper ctx) {
        idleFar(ctx, false, true);
    }

    /**
     * W4-A R2 L1：同上，兵站在远处平台东沿、被甩进东边挖出的虚空，ElytraNet 接管（r3 Lich / Shade 的 elytranet void 落地）。
     * 判据是 M0 的门（lift 空闲、没在交接、有赶路用途）在落地后 IDLE_REARM tick 内重新成立；走不走得回来另由地面寻路管
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_w4_idle_knock", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2600)
    public void aMaceSoldierKnockedIntoTheVoidAndNetRescuedWalksBack(GameTestHelper ctx) {
        idleFar(ctx, false, true, true);
    }

    /**
     * W4-A 隐身：同 ac_w4_idle_far，挪出去的是一名锤兵（Wraith 优先），挪的那一 tick 给它长效隐身（r3 Lich / Shade / Haunt 自喷隐身后站几分钟）。
     * invisLeft = 隐身剩余 tick：9600 = 刚喷完；150 = 低于 refreshBelow（200），续药在挂着
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_w4_idle_invis", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2600)
    public void anInvisibleMaceSoldierFarFromTheBossWalksBack(GameTestHelper ctx) {
        idleFar(ctx, false, false, false, 9600);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_w4_idle_invis_low", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2600)
    public void aMaceSoldierWhoseInvisibilityRunsOutFarFromTheBossWalksBack(GameTestHelper ctx) {
        idleFar(ctx, false, false, false, 150);
    }

    /**
     * W4-A 补给 + 续隐身：r3 Lich / Shade 的前序——隐身已过、烟花用光，放下潜影盒后续隐身先喷，盒子没开，人走开后站几分钟。
     * 挪出去的锤兵：续隐身打开、身上没隐身、主背包 2 瓶长效隐身、烟花全收走、主背包一只装烟花的潜影盒
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_w4_idle_supply", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3400)
    public void aMaceSoldierWhoBoxesUpAndSplashesFarFromTheBossWalksBack(GameTestHelper ctx) {
        idleFar(ctx, false, false, false, IDLE_SUPPLY);
    }

    /**
     * W4-A 视距圈：同 ac_w4_idle_far，圈半径钉 204.8（作者视距 16；测试服的圈只有 26 格，149 格外直接判出界归队）。
     * r1 G / _________ 离 Boss 110–217 格、r3 静止的几名离首领（玩家）36–160 格，都在 204.8 内
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_w4_idle_scope", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2600)
    public void aGeneralInsideTheLiveViewCircleFarFromTheBossWalksBack(GameTestHelper ctx) {
        idleFar(ctx, false, false, false, IDLE_SCOPE);
    }

    static final int IDLE_FAR_X = 190, IDLE_FAR_WINDOW = 800, IDLE_PIN = 80, IDLE_REARM = 100, IDLE_SUPPLY = -1, IDLE_SUPPLY_AT = 600, IDLE_SCOPE = -2;
    static final double IDLE_SCOPE_RADIUS = 16 * 16 * .8;
    static final double IDLE_FAR_GAIN = 40;
    // W4T-7 (waves/W4.md §W4T-7)
    static final int IDLE_NET_PREMISE = 200;
    static final double IDLE_NET_REACH = 40;

    private static void idleFar(GameTestHelper ctx, boolean pit, boolean rescue) {
        idleFar(ctx, pit, rescue, false);
    }

    private static void idleFar(GameTestHelper ctx, boolean pit, boolean rescue, boolean knock) {
        idleFar(ctx, pit, rescue, knock, 0);
    }

    private static void idleFar(GameTestHelper ctx, boolean pit, boolean rescue, boolean knock, int invis) {
        String foeName = invis == IDLE_SCOPE ? "gt_w4_scope" : invis == IDLE_SUPPLY ? "gt_w4_sup" : invis > 0 ? "gt_w4_inv" : knock ? "gt_w4_knock" : rescue ? "gt_w4_net" : pit ? "gt_w4_pit" : "gt_w4_far";
        String tag = invis == IDLE_SCOPE ? "scope" : invis == IDLE_SUPPLY ? "supply" : invis > 0 ? "invis" + invis : knock ? "knock" : rescue ? "net" : pit ? "pit" : "road";
        int[] netAt = {-1};
        Vec3 foeRel = new Vec3(40.5, 1, 58.5);
        int[] at = {-1}, movedAt = {-1}, pinAt = {-1};
        Vec3[] bossAt = {null}, pinPos = {null};
        BotUnit[] who = {null};
        double[] start = {0}, best = {Double.MAX_VALUE};
        String[] last = {""};
        boolean placeBefore = BossBlockRule.PLACE.enabled, digBefore = BossBlockRule.DIG.enabled;
        Runnable restore = () -> {
            BossBlockRule.PLACE.enabled = placeBefore;
            BossBlockRule.DIG.enabled = digBefore;
            if (who[0] != null) GtScope.pin(who[0], Double.NaN);
            CritFixGameTests.kill(ctx, foeName);
        };
        run(ctx, 900, (boss, b, t) -> {
            var server = ctx.getLevel().getServer();
            try {
                if (at[0] < 0) {
                    for (int x = 39; x <= 41; x++) for (int y = 1; y <= 3; y++) for (int z = 57; z <= 59; z++)
                        ctx.setBlock(new net.minecraft.core.BlockPos(x, y, z), x == 40 && z == 58 && y < 3 ? net.minecraft.world.level.block.Blocks.AIR : net.minecraft.world.level.block.Blocks.BEDROCK);
                    // 连回场地的地面路（z 37–43）与远处的 21 × 21 平台
                    for (int x = 80; x <= IDLE_FAR_X + 10; x++) for (int z = 30; z <= 50; z++) {
                        if (!(z >= 37 && z <= 43 || x >= IDLE_FAR_X - 10)) continue;
                        ctx.setBlock(new net.minecraft.core.BlockPos(x, 0, z), net.minecraft.world.level.block.Blocks.STONE);
                        for (int y = 1; y <= 6; y++) ctx.setBlock(new net.minecraft.core.BlockPos(x, y, z), net.minecraft.world.level.block.Blocks.AIR);
                    }
                    // 平台东边挖到世界底的虚空（测试服是超平坦，没有天然虚空）
                    if (knock || rescue) for (int x = IDLE_FAR_X + 11; x <= IDLE_FAR_X + 50; x++) for (int z = 15; z <= 65; z++) for (int y = -7; y <= 0; y++)
                        ctx.setBlock(new net.minecraft.core.BlockPos(x, y, z), net.minecraft.world.level.block.Blocks.AIR);
                    if (pit) for (int x = IDLE_FAR_X - 3; x <= IDLE_FAR_X + 2; x++) for (int z = 37; z <= 42; z++) {
                        if (x == IDLE_FAR_X - 3 || x == IDLE_FAR_X + 2 || z == 37 || z == 42)
                            for (int y = 1; y <= 2; y++) ctx.setBlock(new net.minecraft.core.BlockPos(x, y, z), net.minecraft.world.level.block.Blocks.STONE);
                    }
                    CritFixGameTests.spawn(ctx, foeName, foeRel, 180);
                    at[0] = t;
                    return false;
                }
                var foe = pin(server, foeName, ctx.absoluteVec(foeRel));
                if (foe == null) {
                    ctx.assertTrue(t - at[0] < 100, "the boxed enemy joins");
                    return false;
                }
                ctx.assertTrue(boss != null && boss.isAlive() && b.phase == JamatoBoss.Phase.FIGHT, "the boss is still fighting");
                if (bossAt[0] == null) bossAt[0] = boss.position();
                boss.snapTo(bossAt[0]);
                boss.setDeltaMovement(Vec3.ZERO);
                if (who[0] == null) {
                    if (t - at[0] < 200) return false;
                    BotUnit wraith = null;
                    if (invis > 0) for (var player : server.getPlayerList().getPlayers()) {
                        var u = NullArmy.unitOf(player);
                        if (u != null && !u.standalone() && LeaderArmy.ofUnit(u) == b.army && !u.command.held() && player != boss && u.habits.profile().num("invisibility.renew", 0) > 0) { wraith = u; break; }
                    }
                    for (var player : server.getPlayerList().getPlayers()) {
                        var u = NullArmy.unitOf(player);
                        if (u == null || u.standalone() || LeaderArmy.ofUnit(u) != b.army || u.command.held() || player == boss) continue;
                        if (wraith != null && u != wraith) continue;
                        var inv = player.getInventory();
                        if (invis != 0 && invis != IDLE_SCOPE && wraith == null && !inv.contains(st -> st.is(net.minecraft.world.item.Items.MACE))) continue;
                        if (invis == IDLE_SUPPLY) {
                            if (!inv.contains(st -> st.is(net.minecraft.world.item.Items.MACE)) || !inv.contains(st -> st.is(net.minecraft.world.item.Items.ELYTRA))) continue;
                            u.habits.profile().set("invisibility.renew", 1);
                            player.removeEffect(net.minecraft.world.effect.MobEffects.INVISIBILITY);
                            player.getEnderChestInventory().clearContent();
                            for (int i = 0; i < inv.getContainerSize(); i++) {
                                var st = inv.getItem(i);
                                if (st.is(net.minecraft.world.item.Items.FIREWORK_ROCKET) || st.is(net.minecraft.world.item.Items.SPLASH_POTION) || st.getItem() instanceof net.minecraft.world.item.BlockItem bi && bi.getBlock() instanceof net.minecraft.world.level.block.ShulkerBoxBlock)
                                    inv.setItem(i, net.minecraft.world.item.ItemStack.EMPTY);
                            }
                            var box = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.LIME_SHULKER_BOX);
                            box.set(net.minecraft.core.component.DataComponents.CONTAINER, net.minecraft.world.item.component.ItemContainerContents.fromItems(java.util.List.of(GtGear.elytraRockets(64))));
                            int put = 0;
                            for (int i = 9; i < 36 && put < 3; i++) if (inv.getItem(i).isEmpty()) {
                                inv.setItem(i, put == 0 ? box : net.minecraft.world.item.alchemy.PotionContents.createItemStack(net.minecraft.world.item.Items.SPLASH_POTION, net.minecraft.world.item.alchemy.Potions.LONG_INVISIBILITY));
                                put++;
                            }
                            int free = 0;
                            for (int i = 0; i < 36; i++) if (inv.getItem(i).isEmpty()) free++;
                            SoldierGameTests.log("W4-IDLE %s picked %s put=%d free=%d", tag, player.getName().getString(), put, free);
                        }
                        if (invis > 0) {
                            player.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.INVISIBILITY, invis));
                            SoldierGameTests.log("W4-IDLE %s picked %s wraith=%s potions=%d", tag, player.getName().getString(), wraith != null,
                                    inv.countItem(net.minecraft.world.item.Items.SPLASH_POTION));
                        }
                        if (invis == IDLE_SCOPE) {
                            if (TroopFixture.of(u) != TroopFixture.GENERAL) continue;
                            GtScope.pin(u, IDLE_SCOPE_RADIUS);
                        }
                        if (invis == 0 && (rescue ? !(inv.contains(st -> st.is(net.minecraft.world.item.Items.MACE)) && inv.contains(st -> st.is(net.minecraft.world.item.Items.ELYTRA))
                                && inv.contains(st -> st.is(net.minecraft.world.item.Items.FIREWORK_ROCKET))) : TroopFixture.of(u) != TroopFixture.GENERAL)) continue;
                        // W5R-T4：FollowLift 在起飞 / 等起手时击飞，它自己开翼飞回陆地，不进 ElytraNet（part_07.log:1721-1748）；等它空闲再挑
                        if (knock) {
                            BrainProbe kb = BrainProbe.of(u);
                            if (!"idle".equals(probe(kb, "shadow.mace.lift.state()")) || !"false".equals(probe(kb, "shadow.flightIntake.travel.pendingLift()"))) continue;
                        }
                        who[0] = u;
                        Vec3 to = ctx.absoluteVec(invis == IDLE_SUPPLY ? new Vec3(52.5, 1, 40.5) : knock ? new Vec3(IDLE_FAR_X + 9.5, 1, 39.5) : rescue ? new Vec3(IDLE_FAR_X + 24.5, 26, 39.5) : new Vec3(IDLE_FAR_X - 0.5, 1, 39.5));
                        player.snapTo(to);
                        player.setDeltaMovement(knock ? new Vec3(1.6, 0.6, 0) : Vec3.ZERO);
                        if (knock) player.needsSync = true;
                        start[0] = Math.hypot(to.x - boss.getX(), to.z - boss.getZ());
                        movedAt[0] = t;
                        SoldierGameTests.log("W4-IDLE %s moved %s %s %.1f blocks from the boss lodFar=%s", tag, player.getName().getString(), player.getUUID(), start[0], io.github.noncontextual.playerecho.brain.BrainSystem.lodFar);
                        break;
                    }
                    ctx.assertTrue(who[0] != null || t - at[0] < 400, rescue ? "a mace soldier with elytra and rockets is out" : "a general is out");
                    return false;
                }
                var p = server.getPlayerList().getPlayer(who[0].id);
                ctx.assertTrue(p != null && p.isAlive(), "the general is alive");
                int age = t - movedAt[0];
                // 补给变体：先在 Boss 身边 12 格放盒 / 续隐身，IDLE_SUPPLY_AT tick 后 Boss 挪到远处平台，从那一刻起量走近
                if (invis == IDLE_SUPPLY && age == IDLE_SUPPLY_AT) {
                    bossAt[0] = ctx.absoluteVec(new Vec3(IDLE_FAR_X - 0.5, 1, 39.5));
                    boss.snapTo(bossAt[0]);
                    start[0] = Math.hypot(p.getX() - bossAt[0].x, p.getZ() - bossAt[0].z);
                    best[0] = start[0];
                    SoldierGameTests.log("W4-IDLE %s boss moved %.1f blocks away", tag, start[0]);
                }
                // 救援变体：飞行（lift）一开始就把人钉在空中 PIN tick，让推进契约判 lift 卡死（r1 / r3 的 [stall] lift held … 60），之后放开
                if (rescue && !knock && pinAt[0] < 0 && "followLift".equals(BrainProbe.of(who[0]).primarySkill())) { pinAt[0] = age; pinPos[0] = p.position(); }
                if (rescue && !knock && pinAt[0] >= 0 && age - pinAt[0] < IDLE_PIN) { p.snapTo(pinPos[0]); p.setDeltaMovement(Vec3.ZERO); }
                if (rescue && !knock) {
                    if (netAt[0] < 0 && ElytraNet.active(p)) { netAt[0] = age; SoldierGameTests.log("W4-IDLE %s net took over t%d d=%.1f", tag, age, Math.hypot(p.getX() - boss.getX(), p.getZ() - boss.getZ())); }
                    ctx.assertTrue(netAt[0] >= 0 || age < IDLE_NET_PREMISE, "fixture: premise not met - ElytraNet never took over the soldier dropped over the void within " + IDLE_NET_PREMISE + " ticks");
                }
                double d = Math.hypot(p.getX() - boss.getX(), p.getZ() - boss.getZ());
                best[0] = Math.min(best[0], d);
                String line = idleLine(p, who[0]);
                if (invis != 0) {
                    BrainProbe ib = BrainProbe.of(who[0]);
                    var effect = p.getEffect(net.minecraft.world.effect.MobEffects.INVISIBILITY);
                    line += " invis=" + (effect == null ? 0 : effect.getDuration()) + " invBlk=" + probe(ib, "shadow.invisibility.blockedBy()") + " invAct=" + probe(ib, "shadow.invisibility.active(brain.snap().tick)")
                            + " restock=" + probe(ib, "shadow.restock.phase()") + " vel=" + String.format("%.2f", p.getDeltaMovement().horizontalDistance());
                }
                String key = line.replaceAll(" (decided|setAt|retryAt)=\\S+", "");
                if (age % 20 == 0 || !key.equals(last[0]))
                    SoldierGameTests.log("W4-IDLE %s t%d pos=%.1f,%.1f,%.1f d=%.1f %s", tag, age, p.getX(), p.getY(), p.getZ(), d, line);
                last[0] = key;
                if (knock) {
                    // 判据（W4-A 的 M0 门）：网落地后 IDLE_REARM tick 内 lift 空闲、没在交接、M0 有赶路用途（下一次决策在跑）
                    boolean net = ElytraNet.active(p);
                    if (net && netAt[0] < 0) netAt[0] = age;
                    if (netAt[0] < 0 || net) pinAt[0] = age;
                    ctx.assertTrue(netAt[0] >= 0 || age < 200, "ElytraNet takes over the knocked soldier");
                    if (netAt[0] >= 0 && !net) {
                        BrainProbe kb = BrainProbe.of(who[0]);
                        boolean armed = "idle".equals(probe(kb, "shadow.mace.lift.state()")) && "false".equals(probe(kb, "shadow.flightIntake.travel.yielded()"))
                                && !"null".equals(probe(kb, "shadow.m0Purpose"));
                        SoldierGameTests.log("W4-IDLE %s landed+%d %s", tag, age - pinAt[0], idleLine(p, who[0]));
                        if (armed) {
                            SoldierGameTests.log("W4-IDLE %s done rearmed %d ticks after landing", tag, age - pinAt[0]);
                            restore.run();
                            return true;
                        }
                        ctx.assertTrue(age - pinAt[0] < IDLE_REARM, "M0 decides again within " + IDLE_REARM + " ticks of the net landing: " + idleLine(p, who[0]));
                    }
                    return false;
                }
                if (rescue && netAt[0] >= 0 && best[0] <= IDLE_NET_REACH) {
                    SoldierGameTests.log("W4-IDLE %s done t%d from %.1f to %.1f (net t%d, pin t%d)", tag, age, start[0], best[0], netAt[0], pinAt[0]);
                    restore.run();
                    return true;
                }
                if (!rescue && start[0] - best[0] >= IDLE_FAR_GAIN && !(invis == IDLE_SUPPLY && age < IDLE_SUPPLY_AT)) {
                    SoldierGameTests.log("W4-IDLE %s done t%d gain=%.1f", tag, age, start[0] - best[0]);
                    restore.run();
                    return true;
                }
                ctx.assertTrue(age < IDLE_FAR_WINDOW + (invis == IDLE_SUPPLY ? IDLE_SUPPLY_AT : 0) + (rescue ? IDLE_PIN + Math.max(0, pinAt[0]) : 0), rescue
                        ? "the rescued soldier walks back within " + IDLE_NET_REACH + " of the boss: best " + best[0] + " from " + start[0] + " (net t" + netAt[0] + ", pin t" + pinAt[0] + ")"
                        : "the general gets " + IDLE_FAR_GAIN + " blocks closer to the boss within " + IDLE_FAR_WINDOW + " ticks: best " + best[0] + " from " + start[0]);
                return false;
            } catch (RuntimeException | AssertionError failure) {
                restore.run();
                throw failure;
            }
        });
    }
}
