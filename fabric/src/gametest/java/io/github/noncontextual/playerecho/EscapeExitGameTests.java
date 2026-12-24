package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.HashSet;
import java.util.Set;

/** The observer places the pen before triggering low health. The soldier performs the launch and every subsequent movement. */
public class EscapeExitGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_escape_only_exit_left", structure="fakesoldiers-gametest:arena_escape", maxTicks=700)
    public void nativeTakeoffThroughOnlyLeftExit(GameTestHelper ctx) { run(ctx, 1, 8); }

    @GameTest(environment="fakesoldiers-gametest:ac_escape_only_exit_right", structure="fakesoldiers-gametest:arena_escape", maxTicks=700)
    public void nativeTakeoffThroughOnlyRightExit(GameTestHelper ctx) { run(ctx, -1, 8); }

    @GameTest(environment="fakesoldiers-gametest:ac_escape_only_exit_last_rocket", structure="fakesoldiers-gametest:arena_escape", maxTicks=700)
    public void ordinarySoldierEscapesFromTheGroundOnItsOnlyRocket(GameTestHelper ctx) { run(ctx, 1, 1); }

    @GameTest(environment="fakesoldiers-gametest:ac_escape_two_exits_seeds", structure="fakesoldiers-gametest:arena_escape", maxTicks=3600)
    public void independentSoldiersUseBothExitsOfTheSameChamber(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 181119);
        LeaderPanelGameTests.run(ctx, "gt_exit_both", new LeaderPanelGameTests.Scenario() {
            static final int ROUNDS=8;
            int round, began, east, west;
            Scenario trial;

            @Override public boolean tick(ServerPlayer leader, int tick) {
                if (trial==null) {
                    long seed=181119L+1000L*round;
                    BotUnit.testSeed=seed;
                    io.github.noncontextual.playerecho.brain.core.GlobalRng.set(io.github.noncontextual.playerecho.brain.core.Rng.of(new java.util.Random(seed)));
                    trial=new Scenario(ctx, 1, 8, true);
                    began=tick;
                    SoldierGameTests.log("AC-ESCAPE-TWO-EXITS start round=%d seed=%d",round+1,seed);
                }
                if (!trial.tick(leader,tick-began)) return false;
                if (trial.crossingSide>0) east++; else west++;
                SoldierGameTests.log("AC-ESCAPE-TWO-EXITS completed round=%d side=%s east=%d west=%d",
                        round+1,trial.crossingSide>0?"east":"west",east,west);
                var id=trial.soldierId;
                ctx.assertTrue(Dismissal.dismissWhere(ctx.getLevel().getServer(),p->p.getUUID().equals(id))==1,"remove only the finished soldier before the next trial");
                trial=null;
                if (++round < ROUNDS) return false;
                ctx.assertTrue(east>0 && west>0,"eight native successful escapes must include both symmetric exits: east="+east+" west="+west);
                return true;
            }
        });
    }

    private static void run(GameTestHelper ctx, int side, int stock) {
        SoldierGameTests.reset(ctx, 181119);
        String name = stock == 1 ? "gt_exit_last" : "gt_exit_" + (side > 0 ? "l" : "r");
        LeaderPanelGameTests.run(ctx, name, new Scenario(ctx, side, stock));
    }

    private static final class Scenario implements LeaderPanelGameTests.Scenario {
        final GameTestHelper ctx;
        final int mirror, stock;
        final boolean dual;
        int crossingSide;
        java.util.UUID soldierId;
        final Set<ChunkPos> ownedChunks = new HashSet<>();
        final java.util.ArrayDeque<String> lastFrames = new java.util.ArrayDeque<>();
        Husk threat;
        Vec3 origin, previous;
        int phase, frontX, frontZ, exitX, exitZ, startTick, initialRockets, gliding, ownedFrames;
        boolean crossed, launchedInside;

        Scenario(GameTestHelper ctx, int mirror, int stock) { this(ctx,mirror,stock,false); }

        Scenario(GameTestHelper ctx, int mirror, int stock, boolean dual) {
            this.ctx=ctx; this.mirror=mirror; this.stock=stock; this.dual=dual;
        }

        @Override public boolean tick(ServerPlayer leader, int tick) {
            try {
                var world = ctx.getLevel();
                if (phase == 0) {
                    if (tick < 3) return false;
                    for (int x=70; x<=150; x++) for (int z=70; z<=150; z++) {
                        BlockPos at=ctx.absolutePos(new BlockPos(x,0,z));
                        ChunkPos chunk=new ChunkPos(at);
                        if (!world.getForceLoadedChunks().contains(chunk.toLong()) && ownedChunks.add(chunk)) world.setChunkForced(chunk.x,chunk.z,true);
                        world.setBlock(at,Blocks.STONE.defaultBlockState(),3);
                    }
                    if (dual) {
                        // Both walls are present before every spawn, with east and west open in all eight trials.
                        for (int x=101;x<=119;x++) for (int y=1;y<25;y++) for (int z:new int[]{101,119})
                            ctx.setBlock(new BlockPos(x,y,z),Blocks.STONE);
                    }
                    Vec3 home=ctx.absoluteVec(new Vec3(110.5,1,100.5));
                    leader.teleportTo(world,home.x,home.y,home.z,Set.of(),0,0,false);
                    ctx.assertTrue(GtFixtures.troop(world,
                            ctx.absoluteVec(new Vec3(110.5,1,110.5)),0,TroopFixture.SOLDIER,leader.getUUID(),false), "ordinary soldier must spawn");
                    phase=1;
                    return false;
                }
                var unit=NullArmy.units().values().stream().filter(u -> leader.getUUID().equals(u.owner)).findFirst().orElse(null);
                var actor=unit==null?null:world.getServer().getPlayerList().getPlayer(unit.id);
                ctx.assertTrue(tick<220 || phase>=3, "single-exit fixture failed to acquire a visible enemy, phase="+phase);
                if (actor==null || actor.tickCount<3) return false;
                if (phase==1) {
                    soldierId=actor.getUUID();
                    actor.getInventory().clearContent();
                    actor.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.NETHERITE_CHESTPLATE));
                    actor.getInventory().setItem(2,new ItemStack(Items.ELYTRA));
                    actor.getInventory().setItem(3,new ItemStack(Items.FIREWORK_ROCKET,stock));
                    var h=unit.habits.profile();
                    for (String key:new String[]{"glide","firework","quickSwap","armorSwap"}) h.override("tier."+key,3);
                    h.override("airEscape.glide",1); h.override("airEat.glide",1); h.override("travel.preferFlight",0);
                    h.override("idle.style","stand");
                    double yaw=Math.toRadians(actor.getYRot());
                    Vec3 enemyStart=dual?new Vec3(110.5,1,114.5):ctx.relativeVec(actor.position().add(-Math.sin(yaw)*4,0,Math.cos(yaw)*4));
                    threat=LeaderOrderGameTests.deadly(ctx,EntityType.HUSK,enemyStart);
                    phase=2;
                    return false;
                }
                if (phase==2) {
                    if (dual) {
                        // Normalize only pre-trigger initial conditions. After the HP trigger every movement is native.
                        Vec3 start=ctx.absoluteVec(new Vec3(110.5,1,110.5));
                        Vec3 enemyPos=ctx.absoluteVec(new Vec3(110.5,1,114.5));
                        float facing=(float)Math.toDegrees(Math.atan2(start.x-enemyPos.x,enemyPos.z-start.z));
                        actor.snapTo(start.x,start.y,start.z,facing,0);
                        actor.setYHeadRot(facing);
                        actor.setDeltaMovement(Vec3.ZERO);
                        threat.snapTo(enemyPos);
                        threat.setDeltaMovement(Vec3.ZERO);
                    }
                    var enemy=BrainProbe.of(unit).legacy("shadow.snap.target()",Snapshot.EnemyView.class);
                    if (unit.target!=threat || enemy==null || !enemy.visible || !actor.onGround()) return false;
                    origin=previous=actor.position();
                    Vec3 to=threat.position().subtract(origin);
                    frontX=Math.abs(to.x)>Math.abs(to.z)?(int)Math.signum(to.x):0;
                    frontZ=frontX==0?(int)Math.signum(to.z):0;
                    exitX=frontZ*mirror; exitZ=-frontX*mirror;
                    BlockPos base=actor.blockPosition();
                    if (!dual) for (int a=-9;a<=9;a++) for (int b=-9;b<=9;b++) {
                        if (Math.abs(a)!=9 && b!=-9) continue;
                        for (int y=0;y<24;y++) world.setBlock(base.offset(a*frontX+b*exitX,y,a*frontZ+b*exitZ),Blocks.STONE.defaultBlockState(),3);
                    }
                    actor.getInventory().setItem(4,new ItemStack(Items.GOLDEN_APPLE,4));
                    actor.setHealth(6);
                    if (stock==1) {
                        var snap=BrainProbe.of(unit).legacy("shadow.snap",Snapshot.class);
                        ctx.assertTrue(!actor.isFallFlying() && snap.self.fireworkBoostLeft==0 && looseRockets(actor)==1,
                                "the grounded soldier must have one real rocket and no inherited boost");
                    }
                    initialRockets=used(actor); startTick=tick; phase=3;
                    return false;
                }
                Vec3 current=actor.position();
                double dx=current.x-origin.x, dz=current.z-origin.z, lateral=dx*exitX+dz*exitZ, depth=dx*frontX+dz*frontZ;
                int rockets=used(actor)-initialRockets;
                int age=tick-startTick;
                var trace=BrainProbe.of(unit);
                var snap=trace.legacy("shadow.snap",Snapshot.class);
                var input=BotInput.of(actor);
                var damage=actor.getLastDamageSource();
                var motion=actor.getDeltaMovement();
                String frame=String.format(java.util.Locale.ROOT,
                        "mirror=%d t=%d pos(exit/front/up)=%.2f/%.2f/%.2f v(exit/front/up)=%.3f/%.3f/%.3f yaw/pitch=%.1f/%.1f hp=%.1f need=%s target=%d visible=%s pressed=%s ground=%s glide=%s rockets=%d boost=%d collide(h/v)=%s/%s wallDamage=%s owners(look/move/use)=%s/%s/%s",
                        mirror,age,lateral,depth,current.y-origin.y,motion.x*exitX+motion.z*exitZ,motion.x*frontX+motion.z*frontZ,motion.y,
                        actor.getYRot(),actor.getXRot(),actor.getHealth(),snap.need,snap.target()==null?-1:snap.target().id,
                        snap.target()!=null&&snap.target().visible,io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.pressured(snap),
                        actor.onGround(),actor.isFallFlying(),rockets,snap.self.fireworkBoostLeft,actor.horizontalCollision,actor.verticalCollision,
                        damage!=null&&damage.is(DamageTypes.FLY_INTO_WALL),input.lookBy,input.moveBy,input.holdBy);
                if (lastFrames.size()==8) lastFrames.removeFirst();
                lastFrames.addLast(frame);
                if (age<=50 && age%5==0 || age>50 && age%20==0) {
                    String source="shadow.mace.directFlight.flight.";
                    SoldierGameTests.log("AC-ESCAPE-FRAME %s slotLock=%s using=%s aimModel=%s planAt=%s choices=%s angle=%s/%s",
                            frame,snap.inv.slotLock,actor.isUsingItem(),snap.lift.flightTurnTicks!=null,
                            trace.legacy(source+"planner.lastDemand",Long.class),trace.legacy(source+"planner.cached",java.util.List.class),
                            trace.legacy(source+"yaw",Double.class),trace.legacy(source+"climb",Double.class));
                }
                ctx.assertTrue(actor.isAlive() && current.distanceTo(previous)<6, "native escape must preserve continuous living motion");
                previous=current;
                ctx.assertTrue(damage==null || !damage.is(DamageTypes.FLY_INTO_WALL), "rocketed into the chamber wall");
                if ("escape:directFlight".equals(BotInput.of(actor).lookBy)) ownedFrames++;
                if (actor.isFallFlying()) {
                    if (dual) ctx.assertTrue(!actor.horizontalCollision,"native gliding collided with the chamber");
                    gliding++;
                    if (!crossed && (dual?Math.abs(lateral):lateral)<8.5 && Math.abs(depth)<8.5) launchedInside=true;
                }
                if (!crossed && (dual?Math.abs(lateral):lateral)>=9.5) {
                    crossingSide=lateral>0?1:-1;
                    crossed=true;
                    ctx.assertTrue(launchedInside && actor.isFallFlying() && Math.abs(depth)<8.5 && current.y-origin.y<23,
                            "must cross the actual open face in native flight below the walls, not walk out or fly over: depth="+depth+" y="+(current.y-origin.y));
                }
                boolean escaped=crossed && crossingSide*lateral>=14 && rockets>0 && gliding>=5 && ownedFrames>0 && actor.distanceTo(threat)>=12;
                if (escaped || tick-startTick>=200) {
                    SoldierGameTests.log("AC-ESCAPE-ONLY-EXIT mirror=%d age=%d lateral=%.2f depth=%.2f gap=%.2f glide=%d owner=%d rockets=%d crossed=%s",
                            mirror,tick-startTick,lateral,depth,actor.distanceTo(threat),gliding,ownedFrames,rockets,crossed);
                    ctx.assertTrue(escaped, "only side exit requires a native launch inside, passage, real propulsion and separation");
                    if (stock==1) {
                        int remaining=looseRockets(actor);
                        SoldierGameTests.log("AC-ESCAPE-LAST-ROCKET nativeUsed=%d remaining=%d exit=%.2f",rockets,remaining,lateral);
                        ctx.assertTrue(rockets==1 && remaining==0,"must escape on exactly its single native rocket");
                    }
                    cleanup();
                    return true;
                }
                return false;
            } catch (RuntimeException | AssertionError failure) {
                for (String frame:lastFrames) SoldierGameTests.log("AC-ESCAPE-FAIL-TRACE %s",frame);
                cleanup();
                throw failure;
            }
        }

        private static int looseRockets(ServerPlayer p) {
            var cursor=p.containerMenu.getCarried();
            return p.getInventory().countItem(Items.FIREWORK_ROCKET)+(cursor.is(Items.FIREWORK_ROCKET)?cursor.getCount():0);
        }

        private static int used(ServerPlayer p) { return p.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET)); }

        private void cleanup() {
            if (threat!=null) threat.discard();
            for (ChunkPos c:ownedChunks) ctx.getLevel().setChunkForced(c.x,c.z,false);
        }
    }
}
