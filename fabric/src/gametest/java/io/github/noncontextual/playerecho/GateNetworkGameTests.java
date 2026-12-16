package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.deploy.GtGates;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.deploy.GateBatches;
import io.github.noncontextual.playerecho.deploy.GateRoute;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.world.TargetKind;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** gate_network_1210 §6：作者的 Saparata 用例缩小版——身边一批门去向 TRACK(远处的玩家)，走进来的从目标附近多扇门分散出来；去向不可达时不传送 */
public class GateNetworkGameTests {
    static final int WALKERS = 16;

    @GameTest(environment = "fakesoldiers-gametest:ac_gate_network", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void gate_network_track_spreads_exits(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_gate_net", new Trial(ctx)::tick);
    }

    /** gate_network_1210 §1.1：停服存档 → 开服重建（同一进程里调 GateSave 的两头）：门方块不动，批次号、去向、门数都回来 */
    @GameTest(environment = "fakesoldiers-gametest:ac_gate_save", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void gate_network_survives_save(GameTestHelper ctx) {
        int[] phase = {0};
        StrikeJob[] job = {null};
        LeaderPanelGameTests.run(ctx, "gt_gate_save", (leader, tick) -> {
            ctx.assertTrue(tick < 550, "gate save stalled in phase " + phase[0]);
            var army = LeaderArmy.nul();
            if (phase[0] == 0) {
                var s = NullStrike.settings(leader, army);
                s.kind = TargetKind.ENTITY;
                s.targetEntity = leader.getUUID();
                s.shape = 0;
                s.gates = 4;
                s.layers = 1;
                s.interval = 0;
                s.density = StrikeSettings.Density.NORMAL;
                s.placement = StrikeSettings.Placement.SURFACE;
                String r = NullStrike.start(leader, army, List.of(), 1);
                GateBatches.Batch b = GateBatches.manual(leader.getUUID(), army, 1);
                ctx.assertTrue(b != null, "open batch 1: " + r);
                job[0] = b.job;
                phase[0]++;
            } else if (phase[0] == 1) {
                if (!job[0].all) return false;
                job[0].network = false;
                int gates = job[0].gateCount();
                List<BlockPos> portal = GtGates.portalBlocks(job[0], 0);
                io.github.noncontextual.playerecho.deploy.GateSave.stopping(ctx.getLevel().getServer());
                ctx.assertTrue(GateBatches.of(job[0]) == null && job[0].finished, "stop: batch put down");
                for (BlockPos c : portal) ctx.assertTrue(ctx.getLevel().getBlockState(c).is(Blocks.NETHER_PORTAL), "stop: portal blocks stay in the world " + c);
                io.github.noncontextual.playerecho.deploy.GateSave.recover(ctx.getLevel().getServer());
                GateBatches.Batch back = GateBatches.manual(leader.getUUID(), army, 1);
                ctx.assertTrue(back != null && back.job != job[0], "start: batch 1 is back");
                ctx.assertTrue(back.job.gateCount() == gates && back.job.all, "start: " + back.job.gateCount() + "/" + gates + " gates");
                ctx.assertTrue(!back.job.network, "start: network switch (off) kept");
                for (int i = 0; i < gates; i++) ctx.assertTrue(back.job.exitUsable(i), "start: gate " + i + " usable");
                ctx.assertTrue(back.job.gateAt(ctx.getLevel(), portal.getFirst()) == 0, "start: the portal cell maps to its gate");
                SoldierGameTests.log("GATE-SAVE: %d gates back in batch 1, network %s", gates, back.job.network);
                var foe = new net.minecraft.world.entity.monster.zombie.Zombie(EntityType.ZOMBIE, ctx.getLevel());
                foe.setNoAi(true);
                foe.snapTo(leader.position().add(6, 0, 0));
                ctx.getLevel().addFreshEntity(foe);
                var reply = io.github.noncontextual.playerecho.army.LeaderDispatcher.dispatch(io.github.noncontextual.playerecho.army.LeaderDispatcher.Issuer.of(leader),
                        io.github.noncontextual.playerecho.army.LeaderDispatcher.Action.of("null", "faction", "gate", "dest", "track", foe.getStringUUID(), "attack", "all"));
                ctx.assertTrue(reply.ok() && army.gateDest != null && army.gateDest.kind() == GateRoute.Kind.TRACK, "dest track+attack: " + reply.text());
                var self = io.github.noncontextual.playerecho.army.LeaderDispatcher.dispatch(io.github.noncontextual.playerecho.army.LeaderDispatcher.Issuer.of(leader),
                        io.github.noncontextual.playerecho.army.LeaderDispatcher.Action.of("null", "faction", "gate", "dest", "track", leader.getScoreboardName(), "attack", "all"));
                ctx.assertTrue(!self.ok() && army.gateDest.track().equals(foe.getStringUUID()), "a refused attack leaves the destination as it was: " + self.text());
                army.gateDest = null;
                SoldierGameTests.log("GATE-ROUTE-ATTACK: %s", reply.text());
                foe.discard();
                NullStrike.close(back.job);
                return true;
            }
            return false;
        });
    }

    private static final class Trial {
        final GameTestHelper ctx;
        final ServerLevel w;
        final List<Entity> spawned = new ArrayList<>();
        final List<Pig> walkers = new ArrayList<>();
        ServerPlayer sap;
        StrikeJob near, far;
        net.minecraft.world.level.ChunkPos cityChunk;
        Pig stuck;
        BlockPos stuckAt, wreckCell;
        int phase, at;

        Trial(GameTestHelper ctx) {
            this.ctx = ctx;
            this.w = ctx.getLevel();
        }

        boolean tick(ServerPlayer leader, int tick) {
            try {
                return step(leader, tick);
            } catch (RuntimeException e) {
                cleanup();
                throw e;
            }
        }

        private boolean step(ServerPlayer leader, int tick) {
            ctx.assertTrue(tick < 850, "gate network stalled in phase " + phase);
            var army = LeaderArmy.nul();
            if (phase == 0) {
                BlockPos home = leader.blockPosition().offset(10, 0, 0), city = leader.blockPosition().offset(72, 0, 0);
                // GTGATE1212（gate_network_1210.md §13.1）
                if (cityChunk == null) {
                    cityChunk = new net.minecraft.world.level.ChunkPos(city);
                    for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) w.setChunkForced(cityChunk.x + dx, cityChunk.z + dz, true);
                    return false;
                }
                clear(home);
                clear(city);
                Pig marker = new Pig(EntityType.PIG, w);
                marker.setNoAi(true);
                marker.snapTo(Vec3.atBottomCenterOf(home));
                w.addFreshEntity(marker);
                spawned.add(marker);
                sap = ctx.makeMockServerPlayerInLevel();
                sap.setGameMode(GameType.CREATIVE);
                sap.teleportTo(city.getX() + 0.5, city.getY(), city.getZ() + 0.5);
                near = open(leader, army, marker.getUUID(), 4, 1);
                Pig cityMarker = new Pig(EntityType.PIG, w);
                cityMarker.setNoAi(true);
                cityMarker.snapTo(Vec3.atBottomCenterOf(city));
                w.addFreshEntity(cityMarker);
                spawned.add(cityMarker);
                far = open(leader, army, cityMarker.getUUID(), 8, 2);
                phase++;
            } else if (phase == 1) {
                if (!near.all || !far.all) return false;
                ctx.assertTrue(near.opened >= 3 && far.opened >= 6, "gates opened: near " + near.opened + " far " + far.opened);
                for (int i = 0; i < WALKERS; i++) {
                    Pig p = new Pig(EntityType.PIG, w);
                    p.setNoAi(true);
                    BlockPos cell = GtGates.portalBlocks(near, i % near.opened).getFirst();
                    p.snapTo(Vec3.atBottomCenterOf(cell));
                    w.addFreshEntity(p);
                    walkers.add(p);
                }
                at = tick;
                phase++;
            } else if (phase == 2) {
                if (tick - at < 60) return false;
                Map<Integer, Integer> used = new HashMap<>();
                int arrived = 0;
                // GN1210-v2 §12.1 #3：生物进网络门随机出到全服别的网络门（近处 4 扇 + 城里 8 扇，编号 0–3 / 100–107）
                for (Pig p : walkers) {
                    int best = -1;
                    double bd = Double.MAX_VALUE;
                    for (int i = 0; i < far.gateCount(); i++) {
                        double d = p.position().distanceToSqr(far.exitPos(i));
                        if (d < bd) { bd = d; best = 100 + i; }
                    }
                    for (int i = 0; i < near.gateCount(); i++) {
                        double d = p.position().distanceToSqr(near.exitPos(i));
                        if (d < bd) { bd = d; best = i; }
                    }
                    if (bd < 4) { arrived++; used.merge(best, 1, Integer::sum); }
                }
                int max = used.values().stream().mapToInt(Integer::intValue).max().orElse(0);
                SoldierGameTests.log("GATE-NET random: %d/%d arrived, exits %s", arrived, WALKERS, used);
                ctx.assertTrue(arrived == WALKERS, "all walkers came out of another network gate: " + arrived + "/" + WALKERS + " " + used);
                ctx.assertTrue(used.size() >= 4, "spread over >= 4 exits: " + used);
                ctx.assertTrue(max <= WALKERS * 3 / 8, "no exit takes more than 3/8: " + used);
                near.network = false;
                stuck = new Pig(EntityType.PIG, w);
                stuck.setNoAi(true);
                stuckAt = GtGates.portalBlocks(near, 0).getFirst();
                stuck.snapTo(Vec3.atBottomCenterOf(stuckAt));
                w.addFreshEntity(stuck);
                walkers.add(stuck);
                at = tick;
                phase++;
            } else if (phase == 3) {
                if (tick - at < 40) return false;
                boolean intoNetwork = false;
                for (int i = 0; i < far.gateCount(); i++) intoNetwork |= stuck.level() == w && stuck.position().distanceToSqr(far.exitPos(i)) < 4;
                ctx.assertTrue(!intoNetwork, "network off: a plain nether portal, not routed into the network (" + stuck.position() + ")");
                SoldierGameTests.log("GATE-NET off: not routed into the network");
                wreckCell = GtGates.portalBlocks(far, 0).getFirst();
                for (BlockPos c : GtGates.portalBlocks(far, 0)) if (c.getY() < wreckCell.getY()) wreckCell = c;
                wreckCell = wreckCell.below();
                ctx.assertTrue(frame(wreckCell), "gate 0 stands on its frame before the hit: " + w.getBlockState(wreckCell));
                w.setBlock(GtGates.portalBlocks(far, 0).getFirst(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                at = tick;
                phase++;
            } else if (phase == 4) {
                if (frame(wreckCell)) {
                    ctx.assertTrue(tick - at < 120, "wrecked gate frame still standing after " + (tick - at) + " ticks");
                    return false;
                }
                ctx.assertTrue(!far.exitUsable(0) && far.exitUsable(1), "only the hit gate is gone");
                SoldierGameTests.log("GATE-NET wreck: frame removed %d ticks after the hit", tick - at);
                cleanup();
                return true;
            }
            return false;
        }

        private StrikeJob open(ServerPlayer leader, LeaderArmy army, java.util.UUID target, int gates, int slot) {
            var s = NullStrike.settings(leader, army);
            s.kind = TargetKind.ENTITY;
            s.targetEntity = target;
            s.shape = 0;
            s.gates = gates;
            s.layers = 1;
            s.interval = 0;
            s.density = StrikeSettings.Density.NORMAL;
            s.placement = StrikeSettings.Placement.SURFACE;
            String r = NullStrike.start(leader, army, List.of(), slot);
            GateBatches.Batch b = GateBatches.manual(leader.getUUID(), army, slot);
            ctx.assertTrue(b != null, "open batch " + slot + ": " + r);
            return b.job;
        }

        private boolean frame(BlockPos c) {
            var b = w.getBlockState(c);
            return b.is(Blocks.OBSIDIAN) || b.is(Blocks.CRYING_OBSIDIAN);
        }

        private void clear(BlockPos c) {
            int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
            for (int x = -17; x <= 17; x++) for (int z = -17; z <= 17; z++) {
                w.setBlock(c.offset(x, -1, z), Blocks.STONE.defaultBlockState(), flags);
                for (int y = 0; y < 6; y++) w.setBlock(c.offset(x, y, z), Blocks.AIR.defaultBlockState(), flags);
            }
        }

        private void cleanup() {
            if (near != null) NullStrike.close(near);
            if (far != null) NullStrike.close(far);
            for (Entity e : spawned) e.discard();
            for (Entity e : walkers) e.discard();
            if (sap != null) w.getServer().getPlayerList().remove(sap);
            if (cityChunk != null) for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) w.setChunkForced(cityChunk.x + dx, cityChunk.z + dz, false);
        }
    }
}
