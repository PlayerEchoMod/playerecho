package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitCap;
import io.github.noncontextual.playerecho.brain.core.Range;

import io.github.noncontextual.playerecho.input.Crosshair;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.perception.LosCache;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Opt-in comparison of real simultaneous low-health escape demands. Compatible with RC4 and RC5. */
public class AirEscapeLoadGameTests {
    private static final int WINDOW=240, TAIL=1100, SETUP_LIMIT=1200;
    private static final long SEED=181119;
    private static final String DIRECT="escape:directFlight";
    private static final Map<MinecraftServer,Run> ACTIVE=new IdentityHashMap<>();
    // 计时钩子经 TickClock 排在本模组大脑之后（静态块直接 register 时开发环境的模组初始化次序会让 END 早于大脑，ms/tick 漏掉兵决策）
    static {
        TickClock.start(s->{var r=ACTIVE.get(s); if(r!=null) r.beginTick(s.getTickCount());});
        TickClock.end(s->{var r=ACTIVE.get(s); if(r!=null) r.endTick(s.getTickCount());});
    }

    @GameTest(environment="fakesoldiers-gametest:ac_air_escape_load",structure="fakesoldiers-gametest:arena_escape",maxTicks=2600)
    public void ac_air_escape_load(GameTestHelper ctx) {
        if (System.getProperty("fakesoldiers.perfMace")==null || !explicitlySelected()) { ctx.succeed(); return; }
        int n=Integer.getInteger("fakesoldiers.perfMace",0);
        ctx.assertTrue(n==20 || n==300,"escape load supports -PperfMace=20 or 300");
        SoldierGameTests.reset(ctx,SEED);
        BrainSystem.lod=Boolean.getBoolean("playerecho.lod");
        InputSession.debug=false;
        InputSession.stats=false;
        SoldierGameTests.log("AC-ESCAPE-CONFIG %s",config());
        LeaderPanelGameTests.run(ctx,"gt_escape_load",new Run(ctx,n));
    }

    private static String config() {
        return "lodRequested="+System.getProperty("playerecho.lod")+" lod="+BrainSystem.lod+" lodFar="+BrainSystem.lodFar
                +" engageTiers="+BrainSystem.engageTiers+" stats="+InputSession.stats+" debug="+InputSession.debug
                +" searchCap="+io.github.noncontextual.playerecho.brain.data.NullTuning.SEARCH_CAP+" losBudget="+LosCache.budget;
    }

    private static boolean explicitlySelected() {
        String file=System.getProperty("fakesoldiers.gtOrder");
        if(file==null) return false;
        try(var lines=Files.lines(Path.of(file))) {
            return lines.map(String::trim).anyMatch("ac_air_escape_load"::equals);
        } catch(IOException e) { throw new UncheckedIOException(e); }
    }

    private static final class Lane {
        final Vec3 home;
        final int squad;
        Husk enemy;
        ServerPlayer player;
        BotUnit unit;
        int usedAtStart, firstOwner=-1, firstFlight=-1, firstFire=-1, firstSeparated=-1, firstLanded=-1;
        final List<Stage> stages=new ArrayList<>(4);
        double speed, jump;
        boolean dead;
        Lane(Vec3 home,int squad) { this.home=home; this.squad=squad; }
    }

    private record Stage(int tick,String order,String need,String escape,String lastEscape,String look,String use,String move,
                         boolean visible,double distance,float health,boolean ground,boolean glide,boolean using,int rocketStock,int used) {}

    private static final class Run implements LeaderPanelGameTests.Scenario {
        final GameTestHelper ctx;
        final Lane[] lanes;
        final int gridWidth, floorSize;
        final Map<Integer,Vec3> guidePositions=new TreeMap<>();
        final Map<Integer,ServerPlayer> guides=new HashMap<>();
        boolean guidesSpawned, ordersSent, threatsSpawned;
        final Set<ChunkPos> ownedChunks=new HashSet<>();
        final Set<UUID> assigned=new HashSet<>();
        final long[] starts=new long[TAIL], exec=new long[TAIL], spacing=new long[TAIL];
        final int[][] rows=new int[TAIL][6];
        int floorRow, issued, readySince=-1, from=-1, peakOnline, peakOwner, peakFlight, lastVisible;
        int groundSince=-1, contactHits;
        int[] setupSight;
        long previousStart;

        Run(GameTestHelper ctx,int count) {
            this.ctx=ctx;
            lanes=new Lane[count];
            gridWidth=(int)Math.ceil(Math.sqrt(count));
            floorSize=48+24*(gridWidth-1);
            for (int i=0;i<count;i++) {
                int x=i%gridWidth, z=i/gridWidth;
                int squad=1+x/4+(z/4)*((gridWidth+3)/4);
                lanes[i]=new Lane(ctx.absoluteVec(new Vec3(24.5+24*x,1,24.5+24*z)),squad);
                // A guide stands between the central four lanes of its region. Keep each local follow order in normal view range.
                int left=4*(x/4), top=4*(z/4);
                int right=Math.min(gridWidth-1,left+3), bottom=Math.min((count-1)/gridWidth,top+3);
                guidePositions.putIfAbsent(squad,new Vec3(24.5+12*(left+right),1,19.5+12*(top+bottom)));
            }
        }

        void beginTick(int tick) {
            int i=tick-from;
            if(i<0 || i>=TAIL) return;
            long now=System.nanoTime();
            starts[i]=now;
            if(previousStart!=0) spacing[i]=now-previousStart;
            previousStart=now;
        }

        void endTick(int tick) {
            int i=tick-from;
            if(i>=0 && i<TAIL && starts[i]!=0) exec[i]=System.nanoTime()-starts[i];
        }

        @Override public boolean tick(ServerPlayer leader,int tick) {
            var world=ctx.getLevel();
            var server=world.getServer();
            try {
                if(from<0) {
                    ctx.assertTrue(tick<SETUP_LIMIT,"setup expired: issued="+issued+" online="+assigned.size()+" visible="+lastVisible);
                    if(floorRow<floorSize) {
                        int end=Math.min(floorSize,floorRow+8);
                        for(;floorRow<end;floorRow++) for(int x=0;x<floorSize;x++) {
                            var at=ctx.absolutePos(new BlockPos(x,0,floorRow));var chunk=new ChunkPos(at);
                            if(!world.getForceLoadedChunks().contains(chunk.toLong()) && ownedChunks.add(chunk)) world.setChunkForced(chunk.x,chunk.z,true);
                            world.setBlock(at,Blocks.STONE.defaultBlockState(),3);
                        }
                        return false;
                    }
                    if(!guidesSpawned) {
                        for(var entry:guidePositions.entrySet()) {
                            Vec3 local=entry.getValue();
                            if(entry.getKey()==1) {
                                var home=ctx.absoluteVec(local);
                                leader.teleportTo(world,home.x,home.y,home.z,Set.of(),0,0,false);
                            } else CritFixGameTests.spawn(ctx,guideName(entry.getKey()),local,0);
                        }
                        guidesSpawned=true;
                    }
                    for(int squad:guidePositions.keySet()) {
                        var guide=squad==1?leader:server.getPlayerList().getPlayerByName(guideName(squad));
                        if(guide==null || guide.tickCount<2) return false;
                        guides.put(squad,guide);
                    }
                    if(issued<lanes.length) {
                        int end=Math.min(issued+4,lanes.length);
                        for(;issued<end;issued++) {
                            Lane a=lanes[issued];
                            ctx.assertTrue(GtFixtures.troop(world,a.home,0,TroopFixture.SOLDIER,leader.getUUID(),false,a.squad),
                                    "native spawn refused at actor "+issued+" unitCap="+UnitCap.get());
                        }
                    }
                    bindNew(leader);
                    if(assigned.size()<lanes.length) return false;
                    if(!ordersSent) {
                        for(var entry:guidePositions.entrySet()) {
                            int squad=entry.getKey();
                            var result=LeaderOrderGameTests.say(leader,"playerecho army order follow player "+guides.get(squad).getName().getString()+" @"+squad);
                            ctx.assertTrue(result.result()==1,"group "+squad+" follow order: "+result.text());
                        }
                        ordersSent=true;
                    }
                    if(!threatsSpawned) {
                        int heard=0;
                        for(Lane a:lanes) if(guides.get(a.squad).getUUID().equals(a.unit.calloutAnswer.masterId())
                                && a.unit.followCombat.bounded() && !a.unit.followCombat.beyond() && a.player.onGround()) heard++;
                        if(heard!=lanes.length) {
                            groundSince=-1;
                            if(tick%100==0) SoldierGameTests.log("AC-ESCAPE-GROUPS t=%d online=%d localFollowers=%d guides=%d",tick,assigned.size(),heard,guides.size());
                            return false;
                        }
                        if(groundSince<0) groundSince=tick;
                        if(tick-groundSince<3) return false;
                        setupSight=LosCache.stats();
                        // Every own-lane enemy appears in the same setup frame, after all local follow orders take effect.
                        for(Lane a:lanes) {
                            a.player.setYRot(0); a.player.setXRot(0); a.player.setYHeadRot(0);
                            a.enemy=LeaderOrderGameTests.calm(ctx,EntityType.HUSK,ctx.relativeVec(a.home.add(0,0,2.5)));
                            a.enemy.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                            a.enemy.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                            a.enemy.setHealth(1024);
                            a.enemy.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(1);
                            var kb=a.player.getAttribute(Attributes.KNOCKBACK_RESISTANCE);
                            double original=kb.getBaseValue();
                            float hp=a.player.getHealth();
                            try {
                                kb.setBaseValue(1);
                                if(a.enemy.doHurtTarget(world,a.player) && a.player.getHealth()<hp && a.player.getLastHurtByMob()==a.enemy) contactHits++;
                            } finally { kb.setBaseValue(original); }
                        }
                        SoldierGameTests.log("AC-ESCAPE-CONTACT t=%d actors=%d nativeOwnHitsWithHealthLoss=%d",tick,lanes.length,contactHits);
                        ctx.assertTrue(contactHits==lanes.length,"own native Husk attack with actual HP loss: "+contactHits+"/"+lanes.length);
                        threatsSpawned=true;
                    }
                    lastVisible=0; int online=0, grounded=0, targets=0, matches=0, views=0, visible=0, livingThreats=0, inReach=0;
                    for(Lane a:lanes) if(a.player!=null) {
                        var p=a.player;
                        if (!p.isAlive() || server.getPlayerList().getPlayer(p.getUUID())!=p) continue;
                        online++;
                        var observation=a.unit.shadow==null || a.unit.shadow.snap==null?null:a.unit.shadow.snap.target();
                        if(p.onGround()) grounded++;
                        if(a.enemy.isAlive()) livingThreats++;
                        if(Crosshair.inReach(p,a.enemy,Range.MELEE_REACH)) inReach++;
                        if(a.unit.target!=null) targets++;
                        if(a.unit.target==a.enemy) matches++;
                        if(observation!=null) views++;
                        if(observation!=null && observation.visible) visible++;
                        if(a.enemy.isAlive() && a.unit.target==a.enemy && observation!=null && observation.id==a.enemy.getId() && observation.visible && p.onGround()) lastVisible++;
                    }
                    if((tick==100 || tick%200==0 || readySince>=0 && tick-readySince==20) && lanes[0].player!=null) {
                        var sight=LosCache.stats();
                        SoldierGameTests.log("AC-ESCAPE-SIGHT t=%d castDelta=%d hitDelta=%d deferredDelta=%d",tick,sight[0]-setupSight[0],sight[1]-setupSight[1],sight[2]-setupSight[2]);
                        setupSight=sight;
                        int sampled=0;
                        for(Lane lane:lanes) if(lane.unit.target!=lane.enemy) {
                            SoldierGameTests.log("AC-ESCAPE-SIGHT-PAIR t=%d unit=%s own=%d expectedMaster=%s beyond=%s defendOnly=%s %s",tick,lane.player.getUUID(),lane.enemy.getId(),
                                    guides.get(lane.squad).getUUID().equals(lane.unit.calloutAnswer.masterId()),lane.unit.followCombat.beyond(),lane.unit.followCombat.defendOnly(lane.enemy.getUUID()),LosCache.explain(lane.player,lane.enemy));
                            if(++sampled==2) break;
                        }
                        Lane a=lanes[0]; var snap=a.unit.shadow==null?null:a.unit.shadow.snap;
                        var obs=snap==null?null:snap.target();
                        SoldierGameTests.log("AC-ESCAPE-SETUP t=%d online=%d ground=%d livingThreats=%d ownInMeleeReach=%d targets=%d matches=%d snapshotTargets=%d visible=%d qualified=%d first=%d/%d observed=%d leaderDist=%.1f threatDist=%.1f leader=%s owner=%s order=%s need=%s",
                                tick,online,grounded,livingThreats,inReach,targets,matches,views,visible,lastVisible,a.enemy.getId(),
                                a.unit.target==null?-1:a.unit.target.getId(),obs==null?-1:obs.id,a.player.distanceTo(guides.get(a.squad)),a.player.distanceTo(a.enemy),
                                guides.get(a.squad).getUUID(),a.unit.owner,a.unit.order()==null?"none":a.unit.order().mode(),snap==null?"none":snap.need);
                    }
                    peakOnline=Math.max(peakOnline,online);
                    if(lastVisible!=lanes.length) { readySince=-1; return false; }
                    if(readySince<0) readySince=tick;
                    if(tick-readySince<20) return false;
                    for(Lane a:lanes) {
                        a.player.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(a.speed);
                        a.player.getAttribute(Attributes.JUMP_STRENGTH).setBaseValue(a.jump);
                        a.player.getInventory().setItem(4,new ItemStack(Items.GOLDEN_APPLE,4));
                        a.usedAtStart=used(a.player); a.player.setHealth(6);
                    }
                    from=server.getTickCount()+1;
                    ACTIVE.put(server,this);
                    return false;
                }
                int age=server.getTickCount()-from;
                if(age>=0 && age<TAIL) observe(age);
                if(age<TAIL) return false;
                int flown=0;
                for(Lane a:lanes) if(a.firstFlight>=0 && a.firstFire>=0 && a.firstSeparated>=0) flown++;
                Path path=save("measured");
                SoldierGameTests.log("AC-ESCAPE-LOAD actors=%d nativeFlightAndRocketAndSeparation=%d peakOnline=%d peakOwner=%d peakOwnedGlide=%d output=%s",
                        lanes.length,flown,peakOnline,peakOwner,peakFlight,path.toAbsolutePath());
                SoldierGameTests.log("AC-ESCAPE-TICK %s | %s",summary(0,WINDOW),summary(WINDOW,TAIL));
                ctx.assertTrue(flown==lanes.length,"not all actors executed escape with real glide, propulsion and separation: "+flown+"/"+lanes.length+" output="+path);
                cleanup();
                return true;
            } catch(RuntimeException | AssertionError e) {
                try { if(from<0) SoldierGameTests.log("AC-ESCAPE-LOAD setup failed; output=%s",save("setup_failed").toAbsolutePath()); } finally { cleanup(); }
                throw e;
            }
        }

        private static String guideName(int squad) { return "gt_escape_g"+squad; }

        private void bindNew(ServerPlayer leader) {
            var server=ctx.getLevel().getServer();
            if(assigned.size()==issued) return;
            for(ServerPlayer p:server.getPlayerList().getPlayers()) {
                if(assigned.contains(p.getUUID())) continue;
                var u=NullArmy.unitOf(p);
                if(u==null || !leader.getUUID().equals(u.owner)) continue;
                Lane match=null;
                for(int i=0;i<issued;i++) if(lanes[i].player==null && lanes[i].home.distanceToSqr(p.position())<9) {match=lanes[i];break;}
                if(match==null) continue;
                match.unit=u; match.player=p; assigned.add(p.getUUID());
                p.snapTo(match.home.x,match.home.y,match.home.z,0,0);
                p.setYHeadRot(0); p.setDeltaMovement(Vec3.ZERO);
                // Hold the starting grid until the simultaneous stimulus; leave native gravity and ground contact active.
                var speed=p.getAttribute(Attributes.MOVEMENT_SPEED);
                var jump=p.getAttribute(Attributes.JUMP_STRENGTH);
                match.speed=speed.getBaseValue(); match.jump=jump.getBaseValue();
                speed.setBaseValue(0); jump.setBaseValue(0);
                p.getInventory().clearContent();
                p.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.NETHERITE_CHESTPLATE));
                p.setItemSlot(EquipmentSlot.OFFHAND,new ItemStack(Items.TOTEM_OF_UNDYING));
                p.getInventory().setItem(2,new ItemStack(Items.ELYTRA));
                p.getInventory().setItem(3,new ItemStack(Items.FIREWORK_ROCKET,8));
                var h=u.habits.profile();
                for(String key:new String[]{"glide","firework","quickSwap","armorSwap"}) h.override("tier."+key,3);
                h.override("airEscape.glide",1);h.override("airEat.glide",1);h.override("travel.preferFlight",0);h.override("idle.style","stand");
            }
        }

        private void observe(int age) {
            int[] row=rows[age];
            var players=ctx.getLevel().getServer().getPlayerList();
            for(Lane a:lanes) {
                var p=a.player;
                if(players.getPlayer(p.getUUID())!=p || !p.isAlive()) { a.dead=true;continue; }
                row[0]++;
                var shadow=a.unit.shadow;
                var e=shadow==null || shadow.snap==null?null:shadow.snap.target();
                if(e!=null && e.visible && e.dist<8 && p.getHealth()+p.getAbsorptionAmount()<8) row[1]++;
                boolean owns=shadow!=null && shadow.escape!=null && DIRECT.equals(shadow.escape.state());
                String look=BotInput.of(p).lookBy;
                if(owns && DIRECT.equals(look)) {
                    row[2]++;
                    if(a.firstOwner<0) a.firstOwner=age;
                    if(p.isFallFlying()) { row[3]++; if(a.firstFlight<0) a.firstFlight=age; }
                }
                if(p.isFallFlying()) row[4]++;
                if((age==0 || age==4 || age==12 || age==25) && a.firstSeparated<0 && shadow!=null && shadow.snap!=null) {
                    var snap=shadow.snap;
                    var input=BotInput.of(p);
                    var order=a.unit.order();
                    a.stages.add(new Stage(age,order==null?"none":order.mode().name(),String.valueOf(snap.need),
                            shadow.escape==null?null:shadow.escape.state(),shadow.escape==null?null:shadow.escape.last(),
                            look,input.holdBy,input.moveBy,e!=null && e.visible,e==null?-1:e.dist,p.getHealth(),p.onGround(),
                            p.isFallFlying(),p.isUsingItem(),snap.mace.rocketStock,used(p)-a.usedAtStart));
                }
                if(a.firstOwner>=0 && a.firstFire<0 && used(p)>a.usedAtStart && owns) a.firstFire=age;
                if(a.firstFlight>=0 && a.firstFire>=0 && a.firstSeparated<0 && p.distanceTo(a.enemy)>=12 && p.position().distanceTo(a.home)>=8) a.firstSeparated=age;
                if(a.firstSeparated>=0 && a.firstLanded<0 && p.onGround() && !p.isFallFlying() && !owns) a.firstLanded=age;
                if(a.firstLanded>=0) row[5]++;
            }
            peakOwner=Math.max(peakOwner,row[2]);peakFlight=Math.max(peakFlight,row[3]);
        }

        private Path save(String phase) {
            try {
                var server=ctx.getLevel().getServer();
                Path path=server.getWorldPath(LevelResource.ROOT).resolve("escape_load_"+lanes.length+"_"+System.currentTimeMillis());
                Files.createDirectories(path);
                var lines=new ArrayList<String>();
                lines.add("tick,exec_ns,start_spacing_ns,online_alive,visible_low,escape_look_owner,owned_gliding,all_gliding,landed_so_far");
                if(from>=0) for(int i=0;i<TAIL;i++) {
                    int[] v=rows[i];lines.add(i+","+exec[i]+","+spacing[i]+","+v[0]+","+v[1]+","+v[2]+","+v[3]+","+v[4]+","+v[5]);
                }
                Files.write(path.resolve("ticks.csv"),lines);
                lines.clear();lines.add("lane,uuid,first_owner,first_owned_glide,first_native_rocket,first_sep,first_landed,dead_or_offline,name,native_rockets_any_owner");
                for(int i=0;i<lanes.length;i++) {var a=lanes[i];lines.add(i+","+(a.player==null?"":a.player.getUUID())+","+a.firstOwner+","+a.firstFlight+","+a.firstFire+","+a.firstSeparated+","+a.firstLanded+","+a.dead+","+(a.player==null?"":a.player.getName().getString())+","+(from<0?-1:used(a.player)-a.usedAtStart));}
                Files.write(path.resolve("actors.csv"),lines);
                lines.clear();
                lines.add("lane,tick,order,need,escape,last_escape,look,use,move,visible,distance,hp,on_ground,gliding,using,rocket_stock,native_used");
                for(int i=0;i<lanes.length;i++) if(lanes[i].firstSeparated<0) for(Stage v:lanes[i].stages)
                    lines.add(i+","+v.tick+","+v.order+","+v.need+","+v.escape+","+v.lastEscape+","+v.look+","+v.use+","+v.move+","+v.visible+","+v.distance+","+v.health+","+v.ground+","+v.glide+","+v.using+","+v.rocketStock+","+v.used);
                Files.write(path.resolve("incomplete_stages.csv"),lines);
                lines.clear();lines.add(config());lines.add("phase="+phase+" requested="+lanes.length+" guides="+guides.size()+" seed="+SEED+" peakOnline="+peakOnline+" peakOwner="+peakOwner+" peakOwnedGlide="+peakFlight+" readyVisible="+lastVisible);
                if(from>=0) {
                    lines.add(summary(0,WINDOW));
                    lines.add(summary(WINDOW,TAIL));
                }
                Files.write(path.resolve("summary.txt"),lines);
                return path;
            } catch(IOException e) { throw new UncheckedIOException(e); }
        }

        private String summary(int begin,int end) {
            long[] values=Arrays.stream(exec,begin,end).filter(v->v>0).sorted().toArray();
            if(values.length==0) return "no measured ticks";
            return String.format(Locale.ROOT,"ticks=[%d,%d) n=%d mean_ms=%.3f p50_ms=%.3f p95_ms=%.3f p99_ms=%.3f max_ms=%.3f over50=%d",
                    begin,end,values.length,Arrays.stream(values).average().orElse(0)/1e6,percentile(values,.5),percentile(values,.95),percentile(values,.99),
                    values[values.length-1]/1e6,Arrays.stream(values).filter(v->v>50_000_000L).count());
        }

        private static double percentile(long[] sorted,double q) { return sorted[(int)Math.ceil(q*sorted.length)-1]/1e6; }
        private static int used(ServerPlayer p) { return p.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET)); }
        private void cleanup() {
            var world=ctx.getLevel();ACTIVE.remove(world.getServer(),this);
            for(Lane a:lanes) if(a.enemy!=null) a.enemy.discard();
            for(int squad:guidePositions.keySet()) if(squad!=1 && world.getServer().getPlayerList().getPlayerByName(guideName(squad))!=null) CritFixGameTests.kill(ctx,guideName(squad));
            for(ChunkPos c:ownedChunks) world.setChunkForced(c.x,c.z,false);
        }
    }
}
