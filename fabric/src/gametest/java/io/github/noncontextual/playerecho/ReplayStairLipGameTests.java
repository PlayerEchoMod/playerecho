package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.world.CarpetFall;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.Locale;

/** Motion control for the 15 November fall. Neither the falling Bot's original inputs nor the identity of the builder was recorded. */
public class ReplayStairLipGameTests {
    private static final String ACTOR="gt_stair_lip";
    // Replay source coordinates. All 17 updates in the extracted box were air -> end stone.
    private static final int[][] CHANGES={
            {1971,396,197,-388},{1975,393,197,-384},{1978,399,197,-383},{1985,393,196,-389},
            {1992,395,197,-384},{1995,396,198,-382},{1999,394,197,-385},{2008,398,197,-384},
            {2025,394,196,-389},{2025,397,197,-389},{2030,399,197,-386},{2040,399,197,-384},
            {2040,401,198,-386},{2047,401,198,-385},{2052,399,198,-383},{2053,401,198,-384},{2057,399,197,-385}
    };

    private static BlockPos cell(int x,int y,int z) { return new BlockPos(x-387,y-100,z+391); }
    private static Vec3 local(double x,double y,double z) { return new Vec3(x-387,y-100,z+391); }

    @GameTest(environment="fakesoldiers-gametest:ac_replay_stair_lip",structure="fakesoldiers-gametest:b6_stair_lip",maxTicks=240)
    public void ac_replay_stair_lip(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        new Run(ctx).start();
    }

    private static final class Run {
        final GameTestHelper ctx;
        final boolean oldFall;
        final Vec3 start, gap, landing;
        int origin=-1, changed;
        double peak;
        boolean airborne, belowLip, landed;

        Run(GameTestHelper ctx) {
            this.ctx=ctx;
            oldFall=CarpetFall.fakeFall();
            start=ctx.absoluteVec(local(392.5449,196,-384.5754));
            gap=ctx.absoluteVec(local(393.58,196,-384.73));
            landing=ctx.absoluteVec(local(398.9809,104,-385.6345));
        }

        void start() {
            ctx.assertTrue(at(392,195,-385,Blocks.END_STONE) && at(393,195,-385,Blocks.AIR)
                    && at(393,197,-384,Blocks.AIR) && at(399,103,-386,Blocks.JUNGLE_LEAVES),"recorded lip, empty adjacent column and leaf landing");
            try {
                CarpetFall.set(ctx.getLevel().getServer(),true);
                CritFixGameTests.spawnMapBot(ctx,ACTOR,ctx.relativeVec(start),-90);
                ctx.failIfEver(()->{
                    try { tick(); }
                    catch(RuntimeException | AssertionError failure) { cleanup(); throw failure; }
                });
            } catch(RuntimeException | AssertionError failure) { cleanup(); throw failure; }
        }

        boolean at(int x,int y,int z,net.minecraft.world.level.block.Block block) {
            return ctx.getLevel().getBlockState(ctx.absolutePos(cell(x,y,z))).is(block);
        }

        void tick() {
            int tick=(int)ctx.getTick();
            ctx.assertTrue(tick<210,"fall motion timed out; airborne="+airborne+" peak="+peak+" belowLip="+belowLip+" landed="+landed);
            var p=ctx.getLevel().getServer().getPlayerList().getPlayerByName(ACTOR);
            if(p==null) return;
            if(origin<0) {
                if(!p.onGround() || p.tickCount<4) return;
                ctx.assertTrue(p.position().distanceTo(start)<.05,"actor must begin on the recorded end stone");
                // Make the long fall survivable without changing jumping, gravity, collision or the damage event.
                p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(256);
                p.setHealth(256);
                origin=tick;
            }
            int replay=1970+tick-origin;
            while(changed<CHANGES.length && CHANGES[changed][0]==replay) {
                int[] event=CHANGES[changed++];
                ctx.assertTrue(at(event[1],event[2],event[3],Blocks.AIR),"recorded block already occupied at "+replay);
                ctx.setBlock(cell(event[1],event[2],event[3]),Blocks.END_STONE);
            }
            if(replay==1981) {
                ctx.assertTrue(p.onGround() && at(393,197,-384,Blocks.END_STONE),"recorded neighbouring block must precede takeoff");
                steer(p,gap);
                command("move forward");
                command("jump");
            }
            if(replay>1981 && !landed) {
                double rise=p.getY()-start.y;
                peak=Math.max(peak,rise);
                if(!p.onGround()) {
                    airborne=true;
                    if(!belowLip && rise<-.5) {
                        ctx.assertTrue(Math.hypot(p.getX()-gap.x,p.getZ()-gap.z)<1.25,"first descent below lip must be at the recorded opening");
                        belowLip=true;
                    }
                    // Feedback on native position and inertia gives ordinary look / walk inputs.
                    // The gap and landing are recorded. The control policy is synthetic.
                    steer(p,belowLip?landing:gap);
                } else if(airborne) {
                    var hit=p.getLastDamageSource();
                    ctx.assertTrue(peak>=.9 && peak<=1.5 && belowLip,"one native jump must crest and descend into the recorded gap; peak="+peak);
                    ctx.assertTrue(Math.hypot(p.getX()-landing.x,p.getZ()-landing.z)<=2.5 && Math.abs(p.getY()-landing.y)<=2,
                            "land near the observed leaf shelf; offset="+p.position().subtract(landing));
                    var box=p.getBoundingBox();
                    boolean leaves=false;
                    for(int x=(int)Math.floor(box.minX+1e-6);x<=Math.floor(box.maxX-1e-6);x++)
                        for(int z=(int)Math.floor(box.minZ+1e-6);z<=Math.floor(box.maxZ-1e-6);z++)
                            leaves|=ctx.getLevel().getBlockState(BlockPos.containing(x,p.getY()-.01,z)).is(Blocks.JUNGLE_LEAVES);
                    ctx.assertTrue(leaves,"native landing footprint must overlap the recorded leaf shelf");
                    ctx.assertTrue(hit!=null && hit.is(DamageTypes.FALL) && p.getHealth()<256,"native fall must cause health loss");
                    SoldierGameTests.log("AC-STAIR-LIP t=%d peak=%.3f landingOffset=%s health=%.2f",replay,peak,p.position().subtract(landing),p.getHealth());
                    command("stop"); landed=true;
                }
            }
            if(landed && replay>=2063) {
                ctx.assertTrue(changed==CHANGES.length,"all recorded block updates must be applied");
                cleanup(); ctx.succeed();
            }
        }

        void steer(ServerPlayer p,Vec3 target) {
            var v=p.getDeltaMovement();
            double dx=target.x-p.getX()-4*v.x, dz=target.z-p.getZ()-4*v.z;
            if(Math.hypot(dx,dz)<.03) return;
            command(String.format(Locale.ROOT,"look at %.4f %.4f %.4f",p.getX()+dx,p.getEyeY(),p.getZ()+dz));
        }

        void command(String action) { CritFixGameTests.command(ctx,"player "+ACTOR+" "+action); }
        void cleanup() {
            CritFixGameTests.kill(ctx,ACTOR);
            if(CarpetFall.fakeFall()!=oldFall) CarpetFall.set(ctx.getLevel().getServer(),oldFall);
        }
    }
}
