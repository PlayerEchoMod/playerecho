package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.army.HornControl;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.deploy.DeploymentClaims;
import io.github.noncontextual.playerecho.deploy.DeploymentReservations;
import io.github.noncontextual.playerecho.deploy.PearlRecord;
import io.github.noncontextual.playerecho.deploy.RevealReaction;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.deploy.StealthSites;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.StealthArrival;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import java.util.Set;

/** Native movement only: the fixture moves the target and supplies one external knockback, never walks the bot. */
public class StealthApproachGameTests {
    private static final String TARGET = "gt_st_target";

    private static BotUnit unit(ServerPlayer owner) {
        return NullArmy.units().values().stream().filter(u -> owner.getUUID().equals(u.owner)).findFirst().orElse(null);
    }

    private static void spawn(GameTestHelper ctx, ServerPlayer owner) {
        var server = ctx.getLevel().getServer();
        ctx.assertTrue(Staging.platform(owner) == null, "real staging platform");
        ctx.assertTrue(GtFixtures.troop(GtStaging.world(owner), GtStaging.cell(owner), 0,
                TroopFixture.SOLDIER, owner.getUUID(), true, 4), "real staged life");
        CritFixGameTests.spawn(ctx, TARGET, new Vec3(10.5, 1, 5.5), 0);
    }

    /** Squads and TARGET are server-global; a RESTART prepare stage or a timed-out case leaves its staged life in squad 4
     *  (prepareBatch rejects foreign members) and TARGET online (spawn's kill + respawn in one tick never logs it back in). */
    static void clearResidue(GameTestHelper ctx) {
        Dismissal.withdraw(ctx.getLevel().getServer(), LeaderArmy.nul(), java.util.stream.IntStream.range(0, Squad.COUNT).boxed().collect(java.util.stream.Collectors.toSet()));
        if (ctx.getLevel().getServer().getPlayerList().getPlayerByName(TARGET) != null) CritFixGameTests.kill(ctx, TARGET);
    }

    private static void configure(ServerPlayer owner, ServerPlayer target) {
        var preferences = HornControl.preferences(owner);
        preferences.addProperty("targetKind", "player");
        preferences.addProperty("targetPlayer", target.getStringUUID());
    }

    private static boolean inventory(ServerPlayer player, List<ItemStack> expected) {
        var actual = Kits.snapshotAll(player);
        return java.util.stream.IntStream.range(0, expected.size()).allMatch(i -> ItemStack.matches(expected.get(i), actual.get(i)));
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_approach", structure = "fakesoldiers-gametest:arena", maxTicks = 1000)
    public void targetYawNativeApproachResetAndFollow(GameTestHelper ctx) {
        int[] phase = {0}, started = {0}, moved = {0}, stopped = {-1}, displaced = {-1}, followed = {0}, requested = {-1};
        Vec3[] source = {null}, previous = {null}, afterReveal = {null};
        @SuppressWarnings("unchecked") List<ItemStack>[] original = new List[]{null}, targetInventory = new List[]{null};
        java.util.UUID[] ownerId = {null};
        Object[] targetTeam = {null};
        LeaderPanelGameTests.run(ctx, "gt_st_approach", (owner, tick) -> {
            var server = ctx.getLevel().getServer();
            if (phase[0] == 0) {
                if (tick < 3) return false;
                spawn(ctx, owner); phase[0] = 1; return false;
            }
            var u = unit(owner); var target = server.getPlayerList().getPlayerByName(TARGET);
            if (u == null || target == null || target.tickCount < 3) return false;
            var bot = server.getPlayerList().getPlayer(u.id);
            if (phase[0] == 1) {
                GtFixtures.disableArrivalBuffs(u);
                source[0] = bot.position(); original[0] = Kits.snapshotAll(bot);
                targetInventory[0] = Kits.snapshotAll(target); targetTeam[0] = target.getTeam(); ownerId[0] = u.owner;
                configure(owner, target);
                LeaderOrderGameTests.say(owner, "playerecho army order area ~ ~ ~ @all");
                ctx.assertTrue(StealthTrace.prep(owner, Set.of(4)).startsWith("已分配")
                        && StealthTrace.start(owner).startsWith("已提交"), "submit specified target approach");
                started[0] = tick; phase[0] = 2; return false;
            }
            if (phase[0] == 2) {
                if (tick - started[0] == 40) {
                    var at = ctx.absoluteVec(new Vec3(10.5, 1, 19.5));
                    target.teleportTo(ctx.getLevel(), at.x, at.y, at.z, Set.of(), 180, 75, false);
                }
                if (GtStaging.standing(bot)) {
                    ctx.assertTrue(bot.position().distanceToSqr(source[0]) < 1e-6 && EquipmentEscrow.held(bot)
                            && bot.hasEffect(net.minecraft.world.effect.MobEffects.INVISIBILITY), "five seconds concealed at source");
                    return false;
                }
                var front = target.position().add(0, 0, -16);
                ctx.assertTrue(bot.position().distanceToSqr(front) <= 25 && bot.distanceToSqr(target) > 100
                        && EquipmentEscrow.held(bot), "actual landing follows latest target yaw, ignoring pitch and blower");
                previous[0] = bot.position(); phase[0] = 3; return false;
            }
            if (phase[0] == 3) {
                double step = bot.position().distanceToSqr(previous[0]);
                ctx.assertTrue(step < 2, "no post-deployment warp or scripted relocation");
                if (step > 1e-5) moved[0]++;
                previous[0] = bot.position();
                if (EquipmentEscrow.held(bot)) {
                    ctx.assertTrue(bot.getMainHandItem().isEmpty() && bot.getOffhandItem().isEmpty(), "hands stay empty through native approach");
                    var frame = BotInput.of(bot).frame();
                    ctx.assertTrue(!frame.useHeld() && !frame.swap() && frame.select() < 0, "no naked item use or hand changes");
                    if (StealthArrival.near(bot.getX(), bot.getY(), bot.getZ(), target.getX(), target.getY(), target.getZ())
                            && bot.onGround() && bot.getDeltaMovement().horizontalDistanceSqr() <= 1e-4) {
                        if (stopped[0] < 0) stopped[0] = tick;
                        if (displaced[0] < 0 && tick - stopped[0] >= 10) {
                            bot.setDeltaMovement(new Vec3(.18, 0, 0)); displaced[0] = tick;
                        }
                    }
                    if (displaced[0] > 0 && tick - displaced[0] >= 80 && requested[0] < 0) {
                        StealthTestClicks.reveal(owner); requested[0] = tick;
                    }
                    return false;
                }
                ctx.assertTrue(moved[0] > 10 && displaced[0] > 0 && requested[0] > 0
                        && tick - requested[0] >= RevealReaction.MIN_TICKS,
                        "real native approach and no automatic reveal before the explicit left-click");
                // 显装：东西回背包、盔甲不当场穿（ceremony_v2 11-07；原「原格穿回」作废），全身与出发前同一批东西
                StealthDeploymentGameTests.assertRevealedIntoPack(ctx, bot, original[0], original[0].subList(36, 40), "approach");
                ctx.assertTrue(!BrainProbe.of(u).legacy("command.held()",Boolean.class) && ownerId[0].equals(u.owner)
                        && LeaderArmy.nul().members.containsValue(4), "reveal releases the unit without owner/squad transfer");
                afterReveal[0] = bot.position();
                var next = ctx.absoluteVec(new Vec3(10.5, 1, 9.5));
                target.teleportTo(ctx.getLevel(), next.x, next.y, next.z, Set.of(), 180, 0, false);
                phase[0] = 4; return false;
            }
            if (bot.position().distanceToSqr(afterReveal[0]) > 4) followed[0]++;
            if (followed[0] < 10) return false;
            ctx.assertTrue(StealthDeployment.following(bot, u) == target && inventory(target, targetInventory[0])
                    && target.getTeam() == targetTeam[0], "post-reveal FOLLOW targets the specified player and preserves its vanilla state");
            try {
                var cache = StealthDeployment.class.getDeclaredField("FOLLOW"); cache.setAccessible(true);
                ((java.util.Map<?, ?>) cache.get(null)).clear();
                var root = StealthDeployment.class.getDeclaredField("followEpoch"); root.setAccessible(true); root.setInt(null, -1);
            } catch (ReflectiveOperationException failure) { throw new RuntimeException(failure); }
            ctx.assertTrue(StealthDeployment.following(bot, u) == target && u.portalLead().equals(target.getUUID())
                    && !DeploymentReservations.reserved(bot.getName().getString()),
                    "cold same-life FOLLOW preserves the specified player's portal identity without reserving a deployment slot");
            var completed = WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).entrySet().stream()
                    .filter(e -> e.getValue().isJsonObject()).map(e -> e.getValue().getAsJsonObject())
                    .filter(b -> PearlRecord.members(b).stream().anyMatch(m -> bot.getStringUUID().equals(PearlRecord.text(m, "actor"))
                            && PearlRecord.done(m) && m.has("follow") && m.get("follow").getAsBoolean())).findFirst().orElseThrow();
            // Fault the batch boundary only: an interrupted unfinished peer cannot revoke this already completed member.
            completed.addProperty("interrupted", true);
            try {
                var root = StealthDeployment.class.getDeclaredField("followEpoch"); root.setAccessible(true); root.setInt(null, -1);
            } catch (ReflectiveOperationException failure) { throw new RuntimeException(failure); }
            ctx.assertTrue(StealthDeployment.following(bot, u) == target && u.portalLead().equals(target.getUUID()),
                    "completed member FOLLOW survives an interrupted batch and actual cold cache reconstruction");
            completed.remove("interrupted");
            LeaderOrderGameTests.say(owner, "playerecho army order follow @all");
            ctx.assertTrue(StealthDeployment.following(bot, u) == null, "new issued order cancels persisted follow before heard delay");
            CritFixGameTests.kill(ctx, TARGET);
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_approach_loss", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void targetDimensionLossDuringApproachRestoresEscrow(GameTestHelper ctx) { abort(ctx, 0); }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_approach_owner", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void authorityLossDuringApproachRestoresEscrow(GameTestHelper ctx) { abort(ctx, 1); }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_approach_logout", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void targetDisappearsDuringApproachRestoresEscrow(GameTestHelper ctx) { abort(ctx, 2); }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_approach_new_order", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void newIssuedOrderDuringApproachRestoresBeforeReveal(GameTestHelper ctx) { abort(ctx, 3); }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_approach_bad_journal", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void malformedOwnerCannotUnregisterApproachingLife(GameTestHelper ctx) { abort(ctx, 4); }

    private static void abort(GameTestHelper ctx, int loss) {
        int[] phase = {0}; Vec3[] source = {null}; ItemStack[] token = {null};
        @SuppressWarnings("unchecked") List<ItemStack>[] original = new List[]{null};
        LeaderPanelGameTests.run(ctx, loss == 1 ? "gt_st_a_owner" : "gt_st_a_dim", (owner, tick) -> {
            var server = ctx.getLevel().getServer();
            if (phase[0] == 0) {
                if (tick < 3) return false;
                spawn(ctx, owner); phase[0] = 1; return false;
            }
            var u = unit(owner); var target = server.getPlayerList().getPlayerByName(TARGET);
            if (u == null || phase[0] < 3 && (target == null || target.tickCount < 3)) return false;
            var bot = server.getPlayerList().getPlayer(u.id);
            if (phase[0] == 1) {
                configure(owner, target); source[0] = bot.position(); original[0] = Kits.snapshotAll(bot);
                ctx.assertTrue(StealthTrace.prep(owner, Set.of(4)).startsWith("已分配")
                        && StealthTrace.start(owner).startsWith("已提交"), "submit approach lifecycle case");
                phase[0] = 2; return false;
            }
            if (phase[0] == 2) {
                if (GtStaging.standing(bot)) return false;
                ctx.assertTrue(EquipmentEscrow.held(bot) && BrainProbe.of(u).legacy("command.held()",Boolean.class), "case starts after actual landing while escrowed");
                if (loss == 1) { token[0] = owner.getMainHandItem(); owner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY); }
                else if (loss == 0) target.teleportTo(server.getLevel(net.minecraft.world.level.Level.NETHER), 0.5, 80, 0.5, Set.of(), 0, 0, false);
                else if (loss == 2) CritFixGameTests.kill(ctx, TARGET);
                else if (loss == 3) LeaderOrderGameTests.say(owner, "playerecho army order area ~ ~ ~ @all");
                else {
                    var batch = WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).getAsJsonObject(EquipmentEscrow.data(bot).task());
                    batch.addProperty("owner", "not-a-uuid");
                    ctx.assertTrue(StealthDeployment.approach(bot, u) == null && NullArmy.unitOf(bot) == u,
                            "malformed owner is denied without throwing out through prepare or removing the life");
                }
                phase[0] = 3; return false;
            }
            if (loss == 1 && phase[0] == 3) {
                // 没有在线首领不满 600 tick：批次只是暂停（design/army_model.md S3.6）；把「最后一次有首领」拨到 600 tick 之前，之后才中断
                ctx.assertTrue(EquipmentEscrow.held(bot) && DeploymentFixtures.active(), "a batch whose leader just lost the token is paused, not aborted");
                LeaderArmy.nul().lastHeld -= LeaderArmy.GRACE; phase[0] = 4; return false;
            }
            if (EquipmentEscrow.held(bot)) return false;
            ctx.assertTrue(inventory(bot, original[0]) && GtStaging.standing(bot)
                    // 原地旁观待命（4fa76fcbf 起默认）的待命点跟着参照人（首领没了就按兵自己）走，不回原坐标；末地平台模式仍回原格
                    && (Staging.localSpectator() || bot.position().distanceToSqr(source[0]) < 1e-6) && BrainProbe.of(u).legacy("command.held()",Boolean.class) && !DeploymentFixtures.active(),
                    "target loss/authority loss returns same body and exact real items, no revealed pursuit: items " + inventory(bot, original[0]) + " standing " + GtStaging.standing(bot)
                            + " moved " + bot.position().distanceTo(source[0]) + " held " + BrainProbe.of(u).legacy("command.held()",Boolean.class) + " active " + DeploymentFixtures.active());
            if (loss == 1) owner.setItemInHand(InteractionHand.MAIN_HAND, token[0]);
            CritFixGameTests.kill(ctx, TARGET); return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_approach_unsafe", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void noSafeFrontRejectsWithoutTouchingBodyOrItems(GameTestHelper ctx) {
        int[] phase = {0};
        LeaderPanelGameTests.run(ctx, "gt_st_a_unsafe", (owner, tick) -> {
            var server = ctx.getLevel().getServer();
            if (phase[0] == 0) {
                if (tick == 0) clearResidue(ctx);
                if (tick < 3) return false;
                spawn(ctx, owner); phase[0] = 1; return false;
            }
            var u = unit(owner); var target = server.getPlayerList().getPlayerByName(TARGET);
            if (u == null || target == null || target.tickCount < 3) return false;
            var bot = server.getPlayerList().getPlayer(u.id);
            var source = bot.position(); var original = Kits.snapshotAll(bot);
            configure(owner, target);
            target.teleportTo(ctx.getLevel(), target.getX(), target.getY() + 30, target.getZ(), Set.of(), 0, 0, false);
            ctx.assertTrue(StealthTrace.prep(owner, Set.of(4)).startsWith("已分配")
                    && StealthTrace.start(owner).contains("安全站位不足") && bot.position().equals(source)
                    && inventory(bot, original) && !EquipmentEscrow.held(bot) && BrainProbe.of(u).legacy("command.held()",Boolean.class), "no unsupported fallback placement");
            CritFixGameTests.kill(ctx, TARGET); return true;
        });
    }
    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_approach_timeout", structure = "fakesoldiers-gametest:arena", maxTicks = 2800)
    public void neverSettlesStillNeedsExplicitLeftClick(GameTestHelper ctx) {
        int[] phase = {0}, landed = {0}, requested = {-1}; Vec3[] source = {null};
        @SuppressWarnings("unchecked") List<ItemStack>[] original = new List[]{null};
        LeaderPanelGameTests.run(ctx, "gt_st_a_timeout", (owner, tick) -> {
            var server = ctx.getLevel().getServer();
            if (phase[0] == 0) {
                if (tick == 0) clearResidue(ctx);
                if (tick < 3) return false;
                spawn(ctx, owner); phase[0] = 1; return false;
            }
            var u = unit(owner); var target = server.getPlayerList().getPlayerByName(TARGET);
            if (u == null || target == null || target.tickCount < 3) return false;
            var bot = server.getPlayerList().getPlayer(u.id);
            if (phase[0] == 1) {
                GtFixtures.disableArrivalBuffs(u);
                configure(owner, target); source[0] = bot.position(); original[0] = Kits.snapshotAll(bot);
                ctx.assertTrue(StealthTrace.prep(owner, Set.of(4)).startsWith("已分配")
                        && StealthTrace.start(owner).startsWith("已提交"), "submit never-settled approach");
                phase[0] = 2; return false;
            }
            if (phase[0] == 2) {
                if (GtStaging.standing(bot)) return false;
                landed[0] = tick; phase[0] = 3;
            }
            if (EquipmentEscrow.held(bot)) {
                ctx.assertTrue(BrainProbe.of(u).legacy("command.held()",Boolean.class), "cannot reveal merely because approach has run for a long time");
                if (tick % 10 == 0) {
                    var a = ctx.absoluteVec(new Vec3(4.5, 1, 4.5));
                    var b = ctx.absoluteVec(new Vec3(15.5, 1, 19.5));
                    var far = bot.position().distanceToSqr(a) > bot.position().distanceToSqr(b) ? a : b;
                    target.teleportTo(ctx.getLevel(), far.x, far.y, far.z, Set.of(), 0, 0, false);
                }
                if (tick - landed[0] >= 2400 + 40 && requested[0] < 0) {
                    ctx.assertTrue(!StealthArrival.near(bot.getX(), bot.getY(), bot.getZ(), target.getX(), target.getY(), target.getZ()),
                            "test requests manual reveal while bot has not settled");
                    StealthTestClicks.reveal(owner); requested[0] = tick;
                }
                return false;
            }
            StealthDeploymentGameTests.assertRevealedIntoPack(ctx, bot, original[0], original[0].subList(36, 40), "approach-timeout");
            ctx.assertTrue(requested[0] > 0 && tick - requested[0] >= RevealReaction.MIN_TICKS
                    && !BrainProbe.of(u).legacy("command.held()",Boolean.class) && bot.level() == ctx.getLevel()
                    && StealthDeployment.following(bot, u) == target && !DeploymentFixtures.active(),
                    "explicit left-click reveals during approach; elapsed deployment time never restores equipment by itself");
            CritFixGameTests.kill(ctx, TARGET); return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_approach_capacity", structure = "fakesoldiers-gametest:arena", maxTicks = 80)
    public void frontSearchHasCapacityForFiftyDistinctBodies(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_st_a_capacity", (owner, tick) -> {
            if (tick < 3) return false;
            var sites = StealthSites.front(ctx.getLevel(), ctx.absoluteVec(new Vec3(10.5, 1, 13.5)), 50, owner, StealthSites.DEFAULT_SPACING);
            ctx.assertTrue(sites.size() == 50 && sites.stream().distinct().count() == 50,
                    "sixteen-block anchor search must not impose a forty-nine-cell batch limit");
            return true;
        });
    }

}
