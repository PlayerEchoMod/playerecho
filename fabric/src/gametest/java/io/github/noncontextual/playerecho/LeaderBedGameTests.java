package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.Vec3;

public class LeaderBedGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_leader_beds",structure="fakesoldiers-gametest:arena_escape",maxTicks=1000)
    public void twoFollowersShareOneBed(GameTestHelper ctx) {
        class Run implements LeaderPanelGameTests.Scenario {
            final ServerLevel world = ctx.getLevel();
            final BlockPos origin = ctx.absolutePos(new BlockPos(10,1,10));
            final BlockPos near = origin.east(8), far = origin.east(47);
            final long oldTime = world.getDayTime();
            final java.util.Map<java.util.UUID,Object> tasks = new java.util.HashMap<>();
            int start = -1, sleepingTicks, woke = -1;

            void bed(BlockPos head) {
                var state = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.EAST);
                int flags = Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_CLIENTS;
                world.setBlock(head.west(), state.setValue(BedBlock.PART, BedPart.FOOT), flags);
                world.setBlock(head, state.setValue(BedBlock.PART, BedPart.HEAD), flags);
            }

            public boolean tick(ServerPlayer leader, int tick) {
                try {
                    if (tick == 0) {
                        for (int x=-5;x<=50;x++) for (int z=-5;z<=5;z++) {
                            world.setBlockAndUpdate(origin.offset(x,-1,z),Blocks.STONE.defaultBlockState());
                            for (int y=0;y<=2;y++) world.setBlockAndUpdate(origin.offset(x,y,z),Blocks.AIR.defaultBlockState());
                        }
                        bed(origin); bed(far);
                        world.setDayTime(16000);
                        leader.snapTo(Vec3.atBottomCenterOf(origin.south()));
                        for (int z : new int[]{-2,2}) ctx.assertTrue(GtFixtures.troop(world,
                                Vec3.atBottomCenterOf(origin.offset(5,0,z)),0,TroopFixture.SOLDIER,leader.getUUID(),false),"spawn follower");
                    }
                    ctx.assertTrue(tick < 930,"bed scenario timed out, sleep="+sleepingTicks+" wake="+woke);
                    var units = NullArmy.units().values().stream().filter(u -> leader.getUUID().equals(u.owner)).toList();
                    if (units.size()!=2) return false;
                    int sleeping=0, following=0;
                    for (var u : units) {
                        var p=world.getServer().getPlayerList().getPlayer(u.id);
                        if (p==null || u.movementTask(p)==null) return false;
                        Object task=u.movementTask(p);
                        tasks.putIfAbsent(u.id,task);
                        ctx.assertTrue(task==tasks.get(u.id),"original squad order changed");
                        if (p.isSleeping()) {
                            ctx.assertTrue(p.getSleepingPos().filter(near::equals).isPresent(),"slept outside the shared bed");
                            sleeping++;
                        }
                        if (woke>=0 && !p.isSleeping() && !u.beds.travelling() && p.distanceTo(leader)<7) following++;
                    }
                    ctx.assertTrue(sleeping<=1 && !world.getBlockState(far).getValue(BedBlock.OCCUPIED),"exclusive bed or 32-block boundary violated");
                    if (start<0) {
                        leader.startSleepInBed(origin);
                        ctx.assertTrue(leader.isSleeping(),"leader could not start vanilla sleep");
                        start=tick;
                    } else if (tick==start+50) bed(near);
                    if (woke<0) {
                        ctx.assertTrue(leader.isSleeping(),"leader awoke before the wake-up control");
                        sleepingTicks=sleeping==1?sleepingTicks+1:0;
                        if (sleepingTicks==10) {
                            ctx.assertTrue(world.getBlockState(near).getValue(BedBlock.OCCUPIED),"native bed occupancy missing");
                            leader.stopSleepInBed(true,true);
                            leader.snapTo(Vec3.atBottomCenterOf(origin.east(23)));
                            woke=tick;
                        }
                    } else if (following==2) {
                        ctx.assertTrue(!world.getBlockState(near).getValue(BedBlock.OCCUPIED),"bed stayed occupied");
                        world.setDayTime(oldTime);
                        return true;
                    }
                    return false;
                } catch (RuntimeException ex) {
                    world.setDayTime(oldTime);
                    throw ex;
                }
            }
        }
        LeaderPanelGameTests.run(ctx,"gt_leaderbed",new Run());
    }
}
