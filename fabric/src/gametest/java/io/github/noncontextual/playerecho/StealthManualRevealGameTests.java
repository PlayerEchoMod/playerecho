package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.army.HornControl;
import io.github.noncontextual.playerecho.army.LeaderClick;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.deploy.DeploymentClaims;
import io.github.noncontextual.playerecho.deploy.PearlRecord;
import io.github.noncontextual.playerecho.deploy.RevealReaction;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class StealthManualRevealGameTests {
    private static List<BotUnit> units(ServerPlayer owner) {
        return NullArmy.units().values().stream().filter(u -> owner.getUUID().equals(u.owner)).toList();
    }
    private static void spawn(GameTestHelper ctx, ServerPlayer owner, int count) {
        var server = ctx.getLevel().getServer();
        ctx.assertTrue(Staging.platform(owner) == null, "real staging platform");
        for (int i = 0; i < count; i++) ctx.assertTrue(GtFixtures.troop(GtStaging.world(owner), GtStaging.cell(owner), 0,
                TroopFixture.SOLDIER, owner.getUUID(), true, 4), "real staged unit");
    }
    private static JsonObject batch(String id) { return WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).getAsJsonObject(id); }
    private static void swing(ServerPlayer owner) { owner.connection.handleAnimate(new ServerboundSwingPacket(InteractionHand.MAIN_HAND)); }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_manual_reveal", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void noAutomaticRevealRightClickFilterFailureRetryAndRandomStagger(GameTestHelper ctx) {
        int[] phase = {0}, landed = {-1}, mark = {0}, requested = {-1};
        String[] id = {null}, committed = {null}; boolean[] stagger = {false};
        Map<java.util.UUID, List<EquipmentEscrow.Entry>> gear = new HashMap<>();
        Map<java.util.UUID, List<ItemStack>> rest = new HashMap<>();
        Set<java.util.UUID> checked = new java.util.HashSet<>();
        LeaderPanelGameTests.run(ctx, "gt_st_manual", (owner, tick) -> {
            var server = ctx.getLevel().getServer();
            if (phase[0] == 0) {
                if (tick < 3) return false;
                spawn(ctx, owner, 3); phase[0] = 1; return false;
            }
            var roster = units(owner);
            if (roster.size() != 3) return false;
            if (phase[0] == 1) {
                roster.forEach(GtFixtures::disableArrivalBuffs);
                ctx.assertTrue(StealthTrace.prep(owner, Set.of(4)).startsWith("已分配")
                        && StealthTrace.start(owner).startsWith("已提交"), "manual self-mode batch");
                for (var u : roster) {
                    var body = server.getPlayerList().getPlayer(u.id);
                    id[0] = EquipmentEscrow.data(body).task();
                    gear.put(u.id, EquipmentEscrow.data(body).items().stream().map(e -> new EquipmentEscrow.Entry(e.slot(), e.stack().copy())).toList());
                    rest.put(u.id, Kits.snapshotAll(body));
                }
                ctx.assertTrue(!batch(id[0]).has(io.github.noncontextual.playerecho.deploy.StealthDeployment.AUTO_GEAR)
                        && PearlRecord.members(batch(id[0])).stream().noneMatch(m -> m.has("reveal") || m.has("manualDelay")), "no automatic timing field or random reaction exists before a click");
                StealthTestClicks.arm(owner); phase[0] = 2; return false;
            }
            if (phase[0] == 2) {
                if (roster.stream().anyMatch(u -> GtStaging.standing(server.getPlayerList().getPlayer(u.id)))) return false;
                if (landed[0] < 0) landed[0] = tick;
                ctx.assertTrue(roster.stream().allMatch(u -> EquipmentEscrow.held(server.getPlayerList().getPlayer(u.id)))
                        && !batch(id[0]).has("revealRequested"), "manual reveal must wait for the click");
                if (tick - landed[0] < 300) return false;
                owner.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 1, owner.getYRot(), owner.getXRot()));
                swing(owner);
                ctx.assertTrue(!batch(id[0]).has("revealRequested"), "actual native right-click plus same-tick swing does not reveal");
                phase[0] = 3; return false;
            }
            if (phase[0] == 3) {
                swing(owner);
                ctx.assertTrue(!batch(id[0]).has("revealRequested"), "the next-tick right-click swing is filtered too");
                phase[0] = 4; return false;
            }
            if (phase[0] == 4) {
                StealthSaveFault.arm(1);
                try { swing(owner); } finally { StealthSaveFault.arm(0); }
                ctx.assertTrue(!batch(id[0]).has("revealRequested") && PearlRecord.members(batch(id[0])).stream().noneMatch(m -> m.has("manualDelay"))
                        && roster.stream().allMatch(u -> EquipmentEscrow.held(server.getPlayerList().getPlayer(u.id))), "failed request write rolls back every random delay without touching real gear");
                mark[0] = tick; phase[0] = 5; return false;
            }
            if (phase[0] == 5) {
                if (tick - mark[0] <= LeaderClick.GESTURE_GAP) return false;
                swing(owner);
                ctx.assertTrue(batch(id[0]).has("revealRequested"), "fresh native left-click commits reveal command");
                committed[0] = batch(id[0]).toString();
                swing(owner);
                ctx.assertTrue(batch(id[0]).toString().equals(committed[0]), "duplicate left-click never resamples or changes committed command");
                var delays = PearlRecord.members(batch(id[0])).stream().map(m -> m.get("manualDelay").getAsInt()).toList();
                ctx.assertTrue(delays.stream().allMatch(d -> d >= 2 && d <= 16) && delays.stream().distinct().count() == 3, "each member receives a short random stagger only after explicit command");
                requested[0] = tick; phase[0] = 6; return false;
            }
            if (phase[0] == 6)
            // 显装只在每兵第一次被看到托管清空的那一 tick 验：东西回兵自己的背包、盔甲不当场穿（ceremony_v2 11-07，隐身期间维持 脱甲 + 空手），
            // 全身与出发前同一批东西、不丢不重（原「原格穿回」已作废，只剩中止 / 崩服恢复用）
            for (var u : roster) {
                var body = server.getPlayerList().getPlayer(u.id);
                if (checked.contains(u.id) || EquipmentEscrow.held(body)) continue;
                var expected = new java.util.ArrayList<>(rest.get(u.id));
                for (var e : gear.get(u.id)) expected.add(e.stack());
                StealthDeploymentGameTests.assertRevealedIntoPack(ctx, body, expected,
                        gear.get(u.id).stream().filter(e -> e.slot() >= 36 && e.slot() <= 39).map(EquipmentEscrow.Entry::stack).toList(), u.id.toString());
                checked.add(u.id);
            }
            long hidden = roster.stream().filter(u -> EquipmentEscrow.held(server.getPlayerList().getPlayer(u.id))).count();
            if (hidden > 0 && hidden < 3) stagger[0] = true;
            if (hidden > 0) {
                ctx.assertTrue(tick - requested[0] <= RevealReaction.MAX_TICKS + 2, "all reactions must remain short");
                return false;
            }
            if (phase[0] == 6) {
                ctx.assertTrue(stagger[0] && tick - requested[0] >= RevealReaction.MIN_TICKS && !DeploymentFixtures.active(), "real original gear is visibly staggered after left-click, never simultaneous automatic arrival reveal");
                ctx.assertTrue(roster.stream().allMatch(u -> checked.contains(u.id)), "escrowed gear returned to the pack once: every unit seen at its reveal tick");
                phase[0] = 7;
            }
            // 先穿盔甲后拿盾（群友 11-13、作者点头）：显装后每 tick 看——盔甲没穿齐之前两只手都空；穿齐之后手上的东西回来
            boolean allDressed = true;
            for (var u : roster) {
                var body = server.getPlayerList().getPlayer(u.id);
                long want = gear.get(u.id).stream().filter(e -> e.slot() >= 36 && e.slot() <= 39).count();
                long worn = java.util.stream.IntStream.rangeClosed(36, 39).filter(i -> !body.getInventory().getItem(i).isEmpty()).count();
                boolean hands = !body.getMainHandItem().isEmpty() || !body.getOffhandItem().isEmpty();
                ctx.assertTrue(worn >= want || !hands, "armour first: " + body.getName().getString() + " holds " + body.getMainHandItem() + " / " + body.getOffhandItem()
                        + " with only " + worn + " of " + want + " armour pieces on (tick " + tick + ")");
                boolean hadHands = gear.get(u.id).stream().anyMatch(e -> e.slot() < 36 || e.slot() == 40);
                if (worn < want || hadHands && !hands) allDressed = false;
            }
            return allDressed;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_manual_block", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void blockLeftClickRequestsWithoutMiningAndRejectsMissingAuthority(GameTestHelper ctx) { attack(ctx, false); }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_manual_entity", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void entityLeftClickRequestsWithoutDamageAndRejectsMissingAuthority(GameTestHelper ctx) { attack(ctx, true); }

    private static void attack(GameTestHelper ctx, boolean entity) {
        int[] phase = {0}, mark = {0}; String[] id = {null}; Villager[] victim = {null};
        LeaderPanelGameTests.run(ctx, entity ? "gt_st_m_entity" : "gt_st_m_block", (owner, tick) -> {
            var server = ctx.getLevel().getServer();
            if (phase[0] == 0) {
                if (tick == 0) StealthApproachGameTests.clearResidue(ctx);
                if (tick < 3) return false;
                spawn(ctx, owner, 1);
                victim[0] = CritFixGameTests.villager(ctx, new Vec3(11.5, 1, 10.5));
                phase[0] = 1; return false;
            }
            var roster = units(owner); if (roster.size() != 1) return false;
            var bot = server.getPlayerList().getPlayer(roster.getFirst().id);
            var block = owner.blockPosition().below().north();
            if (phase[0] == 1) {
                if (!entity) {
                    HornControl.preferences(owner).addProperty("targetKind", "crosshair");
                    LeaderOrderGameTests.look(owner, Vec3.atCenterOf(block));
                }
                ctx.assertTrue(StealthTrace.prep(owner, Set.of(4)).startsWith("已分配")
                        && StealthTrace.start(owner).startsWith("已提交"), "start native attack-input case");
                id[0] = EquipmentEscrow.data(bot).task(); StealthTestClicks.arm(owner); phase[0] = 2; return false;
            }
            if (phase[0] == 2) {
                if (GtStaging.standing(bot)) return false;
                float health = victim[0].getHealth(); var before = ctx.getLevel().getBlockState(block);
                int tokenSlot = java.util.stream.IntStream.range(0, 36).filter(i -> ArmyFixtures.isValid(owner.getInventory().getItem(i))).findFirst().orElseThrow();
                var token = owner.getInventory().getItem(tokenSlot); owner.getInventory().setItem(tokenSlot, ItemStack.EMPTY);
                try { input(owner, victim[0], block, entity); }
                finally { owner.getInventory().setItem(tokenSlot, token); }
                ctx.assertTrue(!batch(id[0]).has("revealRequested") && victim[0].getHealth() == health
                        && ctx.getLevel().getBlockState(block).equals(before), "marked horn with no authority cannot request, damage or mine");
                mark[0] = tick; phase[0] = 3; return false;
            }
            if (phase[0] == 3) {
                if (tick - mark[0] <= LeaderClick.GESTURE_GAP) return false;
                float health = victim[0].getHealth(); var before = ctx.getLevel().getBlockState(block);
                input(owner, victim[0], block, entity); swing(owner);
                ctx.assertTrue(batch(id[0]).has("revealRequested") && victim[0].getHealth() == health
                        && ctx.getLevel().getBlockState(block).equals(before), "actual authorized attack packet is consumed as a reveal command, no native damage/mining");
                phase[0] = 4; return false;
            }
            if (EquipmentEscrow.held(bot)) return false;
            ctx.assertTrue(!BrainProbe.of(roster.getFirst()).legacy("command.held()",Boolean.class) && !DeploymentFixtures.active(), "native attack input completes real equipment recovery");
            victim[0].discard(); return true;
        });
    }

    private static void input(ServerPlayer owner, Villager victim, net.minecraft.core.BlockPos block, boolean entity) {
        if (entity) {
            LeaderOrderGameTests.look(owner, victim.getEyePosition());
            owner.connection.handleInteract(ServerboundInteractPacket.createAttackPacket(victim, false));
        } else {
            LeaderOrderGameTests.look(owner, Vec3.atCenterOf(block));
            owner.connection.handlePlayerAction(new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, block, Direction.UP, 1));
        }
    }
}
