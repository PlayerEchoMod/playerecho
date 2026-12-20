package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.ShulkerProbe;
import io.github.noncontextual.playerecho.unit.SupplyJobs;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.world.SupplyMarks;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.MsptGuard;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import java.util.List;

public class ShulkerRestockGameTests {
    private static final class Subject {
        String name, life;
        TroopFixture rank;

        void stage(GameTestHelper ctx, ServerPlayer leader, TroopFixture rank) {
            this.rank = rank;
            ctx.assertTrue(Staging.platform(leader) == null && GtFixtures.troop(GtStaging.world(leader), GtStaging.cell(leader),
                    0, rank, leader.getUUID(), true, TroopFixture.pool(rank)), "stage one " + rank.key);
            name = BotSpawning.lastSpawned;
            life = StagedBots.life(name);
        }

        BotUnit unit(GameTestHelper ctx, ServerPlayer leader) {
            var unit = NullArmy.units().get(name);
            if (unit != null) ctx.assertTrue(unit.incarnation.equals(life) && leader.getUUID().equals(unit.owner)
                    && GtFixtures.defaultTroop(unit, rank), "restock must follow the same Bot life");
            return unit;
        }
    }

    @GameTest(environment="fakesoldiers-gametest:ac_layer_box_dig_permission",structure="fakesoldiers-gametest:arena_open",maxTicks=800)
    public void placeOnlyDoesNotBeginAnUnrecoverableSupplyBox(GameTestHelper ctx) { guarded(ctx,3); }

    @GameTest(environment="fakesoldiers-gametest:ac_layer_box_place_permission",structure="fakesoldiers-gametest:arena_open",maxTicks=800)
    public void digOnlyDoesNotPlaceASupplyBox(GameTestHelper ctx) { guarded(ctx,4); }
    @GameTest(environment="fakesoldiers-gametest:ac_shulker_restock_mace",structure="fakesoldiers-gametest:arena_open",maxTicks=800)
    public void maceWraithReallyPlacesFetchesMinesAndRecoversItsSupplyBox(GameTestHelper ctx) { cycle(ctx,true); }

    @GameTest(environment="fakesoldiers-gametest:ac_shulker_restock_soldier",structure="fakesoldiers-gametest:arena_open",maxTicks=800)
    public void ordinarySoldierUsesTheSameRealSupplyPipeline(GameTestHelper ctx) { cycle(ctx,false); }

    @GameTest(environment="fakesoldiers-gametest:ac_shulker_restock_permission",structure="fakesoldiers-gametest:arena_open",maxTicks=800)
    public void terrainPermissionPreventsSupplyPlacementUntilEnabled(GameTestHelper ctx) { guarded(ctx,0); }

    /** AC-LAYER-BOX-1（作者 11-08）：只这名兵的编队「地形破坏」= 不允许时不摆盒，改回允许后照常一趟 */
    @GameTest(environment="fakesoldiers-gametest:ac_layer_box_squad_terrain",structure="fakesoldiers-gametest:arena_open",maxTicks=800)
    public void squadTerrainOffPreventsSupplyPlacementUntilAllowed(GameTestHelper ctx) { guarded(ctx,1); }

    /** AC-LAYER-BOX-1（作者 11-08）：编队仪态主手空手（管着手）时不摆盒，改回照常后照常一趟 */
    @GameTest(environment="fakesoldiers-gametest:ac_layer_box_hand_lock",structure="fakesoldiers-gametest:arena_open",maxTicks=800)
    public void postureHandLockPreventsSupplyPlacementUntilReleased(GameTestHelper ctx) { guarded(ctx,2); }

    @GameTest(environment="fakesoldiers-gametest:ac_shulker_restock_threat",structure="fakesoldiers-gametest:arena_open",maxTicks=800)
    public void actualEnemyInterruptsOwnMenuAndSupplyResumesAfterwards(GameTestHelper ctx) { cycle(ctx,false,true); }

    @GameTest(environment="fakesoldiers-gametest:ac_shulker_heal_mace",structure="fakesoldiers-gametest:arena_open",maxTicks=800)
    public void lowHealthMaceWraithReallyRetrievesEatsAndRecovers(GameTestHelper ctx) { healing(ctx,true); }

    @GameTest(environment="fakesoldiers-gametest:ac_shulker_heal_soldier",structure="fakesoldiers-gametest:arena_open",maxTicks=800)
    public void lowHealthSoldierReallyRetrievesEatsAndRecovers(GameTestHelper ctx) { healing(ctx,false); }

    @GameTest(environment="fakesoldiers-gametest:ac_shulker_components",structure="fakesoldiers-gametest:arena_open",maxTicks=800)
    public void customDataSurvivesNativeBoxSaveAndRealDropRecovery(GameTestHelper ctx) { cycle(ctx,false,false,1); }

    @GameTest(environment="fakesoldiers-gametest:ac_shulker_dimension_pause",structure="fakesoldiers-gametest:arena_open",maxTicks=1400)
    public void unavailableWorldDoesNotConsumeTheBoxInteractionDeadline(GameTestHelper ctx) { cycle(ctx,false,false,2); }

    /**
     * AC-DIG-TOOL-1 ③（作者 11-08「潜影盒我看也经常不拿镐子挖掉」）：真的 Wraith 放下自己的补给盒、取物、把盒子敲回来；镐只在背包主区（格 20）、
     * 快捷栏是重锤与圆石：敲盒的每一 tick（输入层在破坏方块、盒子还在原位）主手都是镐，0 次例外；镐真的挖过（耐久掉了），原盒捡回
     */
    @GameTest(environment="fakesoldiers-gametest:ac_shulker_box_pickaxe",structure="fakesoldiers-gametest:arena_open",maxTicks=800)
    public void wraithMinesItsSupplyBoxBackHoldingAPickaxe(GameTestHelper ctx) { cycle(ctx,true,false,3); }

    /**
     * AC-KIT-17③（11-07 审计 G4）：Wraith 主包没有经验瓶、穿着耐久 10% 的经验修补胸甲，盒里只有经验瓶 → 补给把一组瓶取进主包、收回原盒，
     * 修甲真的扔瓶把胸甲修上去。改前补给不认经验瓶（ShulkerProbe 只有 9 种），盒里的 256 瓶修甲永远拿不到
     */
    @GameTest(environment="fakesoldiers-gametest:ac_shulker_xp_mending",structure="fakesoldiers-gametest:arena_open",maxTicks=1400)
    public void wraithRestocksXpBottlesFromItsBoxWhenArmourNeedsMending(GameTestHelper ctx) {
        int[] stage={0}, startDamage={-1}; boolean[] sawXp={false}, placed={false};
        boolean terrain=TerrainFixture.enabled;
        var subject=new Subject();
        LeaderPanelGameTests.run(ctx,"gt_box_xp",(leader,tick)->{
            var server=ctx.getLevel().getServer();
            try {
                if(stage[0]==0) {
                    if(tick<3) return false;
                    TerrainFixture.enabled=true;
                    subject.stage(ctx,leader,TroopFixture.WRAITH); stage[0]=1; return false;
                }
                var unit=subject.unit(ctx,leader);
                if(unit==null) return false;
                var actor=server.getPlayerList().getPlayer(unit.id); if(actor==null) return false;
                if(stage[0]==1) {
                    ctx.assertTrue(BotSpawning.release(server,subject.name,ctx.getLevel(),leader.position().add(3,0,0),0,null),"release actual unit");
                    actor.getInventory().clearContent();
                    for(var slot:new net.minecraft.world.entity.EquipmentSlot[]{net.minecraft.world.entity.EquipmentSlot.HEAD,net.minecraft.world.entity.EquipmentSlot.LEGS,net.minecraft.world.entity.EquipmentSlot.FEET})
                        actor.setItemSlot(slot,ItemStack.EMPTY);
                    actor.getInventory().setItem(0,new ItemStack(Items.MACE));
                    actor.getInventory().setItem(1,new ItemStack(Items.NETHERITE_PICKAXE));
                    actor.getInventory().setItem(4,new ItemStack(Items.COBBLESTONE,32));
                    actor.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND,new ItemStack(Items.TOTEM_OF_UNDYING));
                    ItemStack chest=new ItemStack(Items.NETHERITE_CHESTPLATE);
                    chest.enchant(server.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT).getOrThrow(net.minecraft.world.item.enchantment.Enchantments.MENDING),1);
                    chest.setDamageValue((int)(chest.getMaxDamage()*0.9));
                    startDamage[0]=chest.getDamageValue();
                    actor.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST,chest);
                    ItemStack box=new ItemStack(Items.LIME_SHULKER_BOX);
                    box.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(List.of(new ItemStack(Items.EXPERIENCE_BOTTLE,64))));
                    actor.getInventory().setItem(9,box);
                    ctx.assertTrue(ShulkerProbe.mendingWanted(actor),"a mending chestplate at 10% wants mending");
                    stage[0]=2; return false;
                }
                var skill=BrainProbe.of(unit).legacy("shadow.restock",io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.class);
                if(skill!=null && skill.site()!=null) {
                    var at=skill.site();
                    placed[0]|=ctx.getLevel().getBlockState(BlockPos.containing(at.x(),at.y(),at.z())).getBlock() instanceof ShulkerBoxBlock;
                }
                sawXp[0]|=actor.getInventory().countItem(Items.EXPERIENCE_BOTTLE)>0;
                int damage=actor.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).getDamageValue();
                var boxes=Kits.snapshotAll(actor).stream().filter(SupplyMarks::box).toList();
                if(tick%100==0) ModLog.LOG.info("[box-xp] tick={} phase={} placed={} xp={} damage={}/{} boxes={} why={}",tick,skill==null?-1:skill.phase(),placed[0],
                        actor.getInventory().countItem(Items.EXPERIENCE_BOTTLE),damage,startDamage[0],boxes.size(),io.github.noncontextual.playerecho.brain.BrainSystem.why(actor.getUUID()));
                if(!placed[0]||!sawXp[0]||skill==null||skill.working()||boxes.size()!=1||damage>=startDamage[0]) return false;
                var left=boxes.get(0).get(DataComponents.CONTAINER).nonEmptyStream().toList();
                ctx.assertTrue(left.isEmpty(),"the XP stack left the actual container: "+left);
                SoldierGameTests.log("AC-KIT-17 PASS Wraith restocked XP bottles and mended %d -> %d",startDamage[0],damage);
                TerrainFixture.enabled=terrain; return true;
            } catch(RuntimeException failure) { TerrainFixture.enabled=terrain; throw failure; }
        });
    }

    /** first_principles_1104 S2-5（H1）：放盒后首领走开 40 格，兵 100 tick 内恢复跟随；supply.abandonPatience 后只把这一个任务标 abandoned，盒子与身份留在世界里 */
    @GameTest(environment="fakesoldiers-gametest:ac_shulker_away",structure="fakesoldiers-gametest:arena_open",maxTicks=1400)
    public void leaderWalkingFortyBlocksAwayAbandonsOnlyThisSupplyTrip(GameTestHelper ctx) { away(ctx,false); }

    /** S2-5：首领在盒子 10 格内短暂走开再回来，回收前提一直成立，兵照常收回原盒 */
    @GameTest(environment="fakesoldiers-gametest:ac_shulker_away_brief",structure="fakesoldiers-gametest:arena_open",maxTicks=1000)
    public void briefLeaderAbsenceWithinRangeStillRecoversTheBox(GameTestHelper ctx) { away(ctx,true); }

    /** H3（atoms_framework §7.4）：盒子拿不回（外力移走、不留掉落物）→ 该站点记进 AtomFailMemory(RESTOCK_SITE)，到期前第二趟换站点 */
    @GameTest(environment="fakesoldiers-gametest:ac_shulker_site_retry",structure="fakesoldiers-gametest:arena_open",maxTicks=1000)
    public void lostBoxSiteIsSkippedByTheNextSupplyTrip(GameTestHelper ctx) {
        int[] stage={0}, gen={-1}; BlockPos[] first={null};
        boolean terrain=TerrainFixture.enabled;
        var subject=new Subject();
        LeaderPanelGameTests.run(ctx,"gt_box_retry",(leader,tick)->{
            var server=ctx.getLevel().getServer();
            try {
                if(stage[0]==0) {
                    if(tick<3) return false;
                    TerrainFixture.enabled=true;
                    subject.stage(ctx,leader,TroopFixture.SOLDIER); stage[0]=1; return false;
                }
                var unit=subject.unit(ctx,leader);
                if(unit==null) return false;
                var actor=server.getPlayerList().getPlayer(unit.id); if(actor==null) return false;
                if(stage[0]==1) {
                    ctx.assertTrue(BotSpawning.release(server,subject.name,ctx.getLevel(),leader.position().add(3,0,0),0,null),"release actual unit");
                    actor.getInventory().clearContent();
                    actor.getInventory().setItem(0,new ItemStack(Items.NETHERITE_SWORD));
                    actor.getInventory().setItem(1,new ItemStack(Items.NETHERITE_PICKAXE));
                    actor.getInventory().setItem(4,new ItemStack(Items.COBBLESTONE,32));
                    actor.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND,new ItemStack(Items.TOTEM_OF_UNDYING));
                    ItemStack box=new ItemStack(Items.BLUE_SHULKER_BOX);
                    box.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(List.of(new ItemStack(Items.WIND_CHARGE,64))));
                    actor.getInventory().setItem(9,box);
                    // 钉住站位：两趟的候选格都按脚下算，兵不动时旧代码会原样选回同一格
                    var here=leader.position().add(3,0,0);
                    var hold=LeaderOrderGameTests.say(leader,String.format(java.util.Locale.ROOT,"playerecho army order area %.3f %.3f %.3f @all",here.x,here.y,here.z));
                    ctx.assertTrue(hold.result()==1,"hold so both trips start from the same feet");
                    stage[0]=2; return false;
                }
                var skill=BrainProbe.of(unit).legacy("shadow.restock",io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.class);
                if(skill==null) return false;
                if(stage[0]==2) {
                    if(skill.site()==null || skill.phase()<5) return false;
                    var at=skill.site(); var pos=BlockPos.containing(at.x(),at.y(),at.z());
                    if(!(ctx.getLevel().getBlockState(pos).getBlock() instanceof ShulkerBoxBlock)) return false;
                    ctx.getLevel().setBlockAndUpdate(pos,net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
                    first[0]=pos; gen[0]=skill.generation();
                    // 第二趟换一种资源：第一趟可能已把风弹取出（散装就不再补风弹）
                    ItemStack second=new ItemStack(Items.RED_SHULKER_BOX);
                    second.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(List.of(new ItemStack(Items.ENDER_PEARL,16))));
                    actor.getInventory().setItem(10,second); stage[0]=3; return false;
                }
                ctx.getLevel().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,new net.minecraft.world.phys.AABB(first[0]).inflate(4),it->SupplyMarks.box(it.getItem()))
                        .forEach(net.minecraft.world.entity.Entity::discard);
                if(!skill.working() || skill.generation()==gen[0] || skill.site()==null) {
                    if(tick%50==0) ModLog.LOG.info("[box-retry] tick={} phase={} gen={} site={} first={}",tick,skill.phase(),skill.generation(),skill.site(),first[0]);
                    return false;
                }
                var at=skill.site(); var pos=BlockPos.containing(at.x(),at.y(),at.z());
                var firstSite=new io.github.noncontextual.playerecho.brain.core.Vec3(first[0].getX(),first[0].getY(),first[0].getZ());
                ctx.assertTrue(io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.siteFailed(unit.atomFails,firstSite,server.getTickCount()),"the unrecovered site is in the failure memory");
                ctx.assertTrue(!pos.equals(first[0]),"the second trip picks a different site: first="+first[0]+" second="+pos);
                TerrainFixture.enabled=terrain; return true;
            } catch(RuntimeException failure) { TerrainFixture.enabled=terrain; throw failure; }
        });
    }

    private static void away(GameTestHelper ctx,boolean brief) {
        int[] stage={0}; long[] moveAt={-1}, resumedAt={-1}; BlockPos[] site={null}; net.minecraft.world.phys.Vec3[] home={null}; String[] jobId={null};
        boolean terrain=TerrainFixture.enabled;
        var subject=new Subject();
        LeaderPanelGameTests.run(ctx,brief?"gt_box_brief":"gt_box_away",(leader,tick)->{
            var server=ctx.getLevel().getServer();
            try {
                if(stage[0]==0) {
                    if(tick<3) return false;
                    // Walkable strip for the leader's 40-block walk (the panel floor is 20 x 24).
                    for(int x=0;x<60;x++) for(int z=6;z<15;z++) {
                        ctx.setBlock(new BlockPos(x,0,z),net.minecraft.world.level.block.Blocks.STONE);
                        for(int y=1;y<5;y++) ctx.setBlock(new BlockPos(x,y,z),net.minecraft.world.level.block.Blocks.AIR);
                    }
                    TerrainFixture.enabled=true;
                    subject.stage(ctx,leader,TroopFixture.SOLDIER); stage[0]=1; return false;
                }
                var unit=subject.unit(ctx,leader);
                if(unit==null) return false;
                var actor=server.getPlayerList().getPlayer(unit.id); if(actor==null) return false;
                if(stage[0]==1) {
                    ctx.assertTrue(BotSpawning.release(server,subject.name,ctx.getLevel(),leader.position().add(3,0,0),0,null),"release actual unit");
                    actor.getInventory().clearContent();
                    actor.getInventory().setItem(0,new ItemStack(Items.NETHERITE_SWORD));
                    actor.getInventory().setItem(1,new ItemStack(Items.NETHERITE_PICKAXE));
                    actor.getInventory().setItem(4,new ItemStack(Items.COBBLESTONE,32));
                    actor.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND,new ItemStack(Items.TOTEM_OF_UNDYING));
                    ItemStack box=new ItemStack(Items.BLUE_SHULKER_BOX);
                    box.set(DataComponents.CUSTOM_NAME,Component.literal("实际备用盒").withStyle(st->st.withItalic(false)));
                    box.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(List.of(new ItemStack(Items.WIND_CHARGE,64),new ItemStack(Items.DIAMOND,3))));
                    actor.getInventory().setItem(9,box); stage[0]=2; return false;
                }
                var skill=BrainProbe.of(unit).legacy("shadow.restock",io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.class);
                if(skill==null) return false;
                if(site[0]==null) {
                    if(skill.site()==null || skill.phase()<5) return false;
                    var at=skill.site(); var pos=BlockPos.containing(at.x(),at.y(),at.z());
                    if(!(ctx.getLevel().getBlockState(pos).getBlock() instanceof ShulkerBoxBlock)) return false;
                    site[0]=pos; moveAt[0]=tick; home[0]=leader.position();
                    var job=SupplyJobs.tasks(actor.getStringUUID(),unit.incarnation).stream().filter(j->j.active()&&j.site().equals(pos)).findFirst().orElse(null);
                    ctx.assertTrue(job!=null,"placed box has its durable active job"); jobId[0]=job.id();
                }
                long t=tick-moveAt[0];
                var boxAt=net.minecraft.world.phys.Vec3.atCenterOf(site[0]);
                if(brief) {
                    // Within 10 blocks of the box for 60 ticks, then back.
                    double off=t<8?t:t<68?8:Math.max(0,8-(t-68));
                    var want=home[0].add(-off,0,0);
                    if(leader.position().distanceToSqr(want)>1e-4) leader.snapTo(want);
                    var task=SupplyJobs.get(actor.getStringUUID(),unit.incarnation,jobId[0]);
                    ctx.assertTrue(task==null||task.active(),"a brief absence inside the recovery range never abandons the trip");
                    if(skill.working()||actor.getInventory().countItem(Items.WIND_CHARGE)!=64) {
                        if(t%100==0) ModLog.LOG.info("[box-brief] t={} phase={} dist={} leader={}",t,skill.phase(),actor.position().distanceTo(boxAt),leader.position().distanceTo(boxAt));
                        return false;
                    }
                    var boxes=Kits.snapshotAll(actor).stream().filter(SupplyMarks::box).toList();
                    ctx.assertTrue(boxes.size()==1 && boxes.get(0).get(DataComponents.CUSTOM_NAME).getString().equals("实际备用盒"),"recover exactly the original named native box");
                    ctx.assertTrue(ctx.getLevel().getBlockState(site[0]).isAir(),"the placed box is really mined back");
                    TerrainFixture.enabled=terrain; return true;
                }
                // 首领一步离开回收范围：原来每 tick 2 格走开，过 supply.recoverRange（24）要 10 tick，开盒阶段的兵在这之前拿完、敲回盒子（带镐 4 tick）
                // 就整趟做完、没有可放弃的（red_ledger ac_shulker_away：失败的轮次 t=8 已 recovered，22 轮 12 红）。要验的是「离开时这一趟还没做完」
                double off=40;
                var want=home[0].add(off,0,0);
                if(leader.position().distanceToSqr(want)>1e-4) leader.snapTo(want);
                if(resumedAt[0]<0 && !skill.active() && skill.returning()==null && actor.position().distanceTo(boxAt)>4) resumedAt[0]=t;
                if(t%50==0) ModLog.LOG.info("[box-away] t={} phase={} working={} active={} dist={} leaderToBox={} resumedAt={}",t,skill.phase(),skill.working(),skill.active(),actor.position().distanceTo(boxAt),leader.position().distanceTo(boxAt),resumedAt[0]);
                if(t==100) ctx.assertTrue(resumedAt[0]>=0,"within 100 ticks of the leader starting to walk away the unit follows instead of walking back to the box");
                int patience=(int)Math.round(unit.habits.profile().num("supply.abandonPatience",400));
                if(t<100+patience+60) return false;
                var task=SupplyJobs.get(actor.getStringUUID(),unit.incarnation,jobId[0]);
                ctx.assertTrue(task!=null && "abandoned".equals(SupplyJobs.text(task.raw(),"state")) && "away".equals(SupplyJobs.text(task.raw(),"reason")),"only this trip is abandoned after the unit's patience");
                ctx.assertTrue(SupplyJobs.tasks(actor.getStringUUID(),unit.incarnation).stream().noneMatch(SupplyJobs.Task::active),"no active job remains to be polled");
                ctx.assertTrue(!skill.working() && SupplyJobs.bodyLife(actor).equals(unit.incarnation),"the skill finished but the body's life tag was not retired");
                ctx.assertTrue(ctx.getLevel().getBlockEntity(site[0]) instanceof net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity placed && SupplyJobs.matches(placed,task),"the box stays in the world with its identity");
                TerrainFixture.enabled=terrain; return true;
            } catch(RuntimeException failure) { TerrainFixture.enabled=terrain; throw failure; }
        });
    }

    private static void healing(GameTestHelper ctx,boolean mace) {
        int[] stage={0}, used={0}; boolean[] placed={false}, opened={false}; BlockPos[] site={null};
        boolean terrain=TerrainFixture.enabled;
        var subject=new Subject();
        LeaderPanelGameTests.run(ctx,mace?"gt_box_heal_m":"gt_box_heal_s",(leader,tick)->{
            var server=ctx.getLevel().getServer();
            try {
                if(stage[0]==0) {
                    if(tick<3) return false;
                    TerrainFixture.enabled=true;
                    subject.stage(ctx,leader,mace ? TroopFixture.WRAITH : TroopFixture.SOLDIER); stage[0]=1; return false;
                }
                var unit=subject.unit(ctx,leader);
                if(unit==null) return false; var actor=server.getPlayerList().getPlayer(unit.id); if(actor==null) return false;
                if(stage[0]==1) {
                    ctx.assertTrue(BotSpawning.release(server,subject.name,ctx.getLevel(),leader.position().add(3,0,0),0,null),"release low-health unit");
                    actor.getInventory().clearContent();
                    actor.getInventory().setItem(0,new ItemStack(mace?Items.MACE:Items.NETHERITE_SWORD));
                    actor.getInventory().setItem(1,new ItemStack(Items.NETHERITE_PICKAXE)); actor.getInventory().setItem(4,new ItemStack(Items.COBBLESTONE,32));
                    actor.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND,new ItemStack(Items.TOTEM_OF_UNDYING));
                    ItemStack box=new ItemStack(Items.BLUE_SHULKER_BOX);
                    box.set(DataComponents.CUSTOM_NAME,Component.literal("治疗备用盒").withStyle(st->st.withItalic(false)));
                    box.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(List.of(new ItemStack(Items.TOTEM_OF_UNDYING),new ItemStack(Items.GOLDEN_APPLE),new ItemStack(Items.DIAMOND,3))));
                    actor.getInventory().setItem(9,box);
                    actor.setHealth(2); actor.setAbsorptionAmount(0); actor.getFoodData().setFoodLevel(10); actor.getFoodData().setSaturation(0);
                    used[0]=actor.getStats().getValue(net.minecraft.stats.Stats.ITEM_USED.get(Items.GOLDEN_APPLE));
                    stage[0]=2; return false;
                }
                var skill=BrainProbe.of(unit).legacy("shadow.restock",io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.class);
                if(skill!=null && skill.site()!=null) {
                    var at=skill.site(); site[0]=BlockPos.containing(at.x(),at.y(),at.z());
                    placed[0]|=ctx.getLevel().getBlockState(site[0]).getBlock() instanceof ShulkerBoxBlock;
                }
                // S2-6：档 3 开盒→取→关在一 tick 内做完，tick 末看不到盒子菜单；成功的容器事务同样是"真开过盒"的证据
                opened[0]|=actor.containerMenu instanceof net.minecraft.world.inventory.ShulkerBoxMenu||BotInput.of(actor).containerTxnsDone>0;
                if(tick%100==0) ModLog.LOG.info("[box-heal] mace={} tick={} hp={} food={} phase={} screen={}/{} cursor={} why={}",mace,tick,actor.getHealth(),actor.getFoodData().getFoodLevel(),skill==null?-1:skill.phase(),actor.containerMenu.getClass().getSimpleName(),InventoryInput.inventoryOpen(actor),actor.containerMenu.getCarried(),io.github.noncontextual.playerecho.brain.BrainSystem.why(actor.getUUID()));
                if(tick<130 && tick%4==0) {
                    var host=BrainProbe.of(unit).legacy("shadow",Soldier.class); var snap=host.snap;
                    ModLog.LOG.info("[box-heal-detail] mace={} t={} phase={} ownMenu={} otherMenu={} loose={} screen={} slotLock={} healSlot={} packBusy={} sustain={} eatStep={} active={} inputUi={} actual={} using={} useItem={} xhair={} sneak={}",mace,tick,skill==null?-1:skill.phase(),snap.restock.menuOwned,snap.restock.otherMenu,snap.restock.looseResource,snap.descend.screenOpen,snap.inv.slotLock,snap.inv.slotOf("#heal"),HostFetch.of(actor).busy(),host.sustain.active(snap.tick),host.sustain.current()==null?-1:host.sustain.current().step,skill!=null&&skill.active(),InventoryInput.inventoryOpen(actor),actor.containerMenu.getClass().getSimpleName(),actor.isUsingItem(),actor.getUseItem().getItem(),Sight.crosshair(actor) instanceof net.minecraft.world.phys.BlockHitResult bh&&bh.getType()!=net.minecraft.world.phys.HitResult.Type.MISS?ctx.getLevel().getBlockState(bh.getBlockPos()).getBlock().getDescriptionId():"none",actor.isShiftKeyDown());
                }
                int ate=actor.getStats().getValue(net.minecraft.stats.Stats.ITEM_USED.get(Items.GOLDEN_APPLE))-used[0];
                if(!placed[0]||!opened[0]||ate==0||skill==null||skill.working()) return false;
                ctx.assertTrue(ate==1 && actor.getHealth()>2 && actor.hasEffect(net.minecraft.world.effect.MobEffects.REGENERATION),"real consumed golden apple must grant vanilla regeneration and restore health");
                var boxes=Kits.snapshotAll(actor).stream().filter(SupplyMarks::box).toList();
                ctx.assertTrue(boxes.size()==1 && boxes.get(0).getHoverName().getString().equals("治疗备用盒"),"recover original healing supply box");
                var contents=boxes.get(0).get(DataComponents.CONTAINER).nonEmptyStream().toList();
                ctx.assertTrue(contents.size()==2 && contents.stream().anyMatch(it->it.is(Items.TOTEM_OF_UNDYING)&&it.getCount()==1) && contents.stream().anyMatch(it->it.is(Items.DIAMOND)&&it.getCount()==3),"low health must prioritize the apple, preserving boxed totem and diamonds");
                ctx.assertTrue(actor.containerMenu==actor.inventoryMenu && actor.containerMenu.getCarried().isEmpty() && ctx.getLevel().getBlockState(site[0]).isAir() && actor.getInventory().countItem(Items.COBBLESTONE)==32,"finish native UI and world recovery without losing unrelated material");
                TerrainFixture.enabled=terrain; return true;
            } catch(RuntimeException failure) {TerrainFixture.enabled=terrain;throw failure;}
        });
    }

    /** how：0 全军关，1 本队双项关，2 主手空手，3 禁挖允许放，4 允许挖禁放。 */
    private static void guarded(GameTestHelper ctx,int how) {
        int[] stage={0}, at={0}, squad={-1}; boolean terrain=TerrainFixture.enabled; boolean armyTerrain=LeaderArmy.nul().terrain;
        Runnable undo=()->{ if(squad[0]>=0) { LeaderArmy.nul().squadTerrain.remove(squad[0]); LeaderArmy.nul().squadDig.remove(squad[0]); LeaderArmy.nul().squadPlace.remove(squad[0]); LeaderArmy.nul().equips[squad[0]]=io.github.noncontextual.playerecho.brain.core.Ceremony.Equip.DEFAULT; } };
        var subject=new Subject();
        LeaderPanelGameTests.run(ctx,how==0?"gt_box_perm":how==1?"gt_box_sqterr":how==2?"gt_box_hand":how==3?"gt_box_dig":"gt_box_place",(leader,tick)->{
            var server=ctx.getLevel().getServer();
            try {
                if(stage[0]==0) {
                    if(tick<3) return false;
                    // MSPT 保护暂停生成时（上一批刚收尾）等它恢复，不算这条的失败
                    if(MsptGuard.throttled()) return false;
                    TerrainFixture.enabled=true; if(how==0) LeaderArmy.nul().terrain=false;
                    subject.stage(ctx,leader,TroopFixture.SOLDIER); stage[0]=1; return false;
                }
                var unit=subject.unit(ctx,leader);
                if(unit==null) return false; var actor=server.getPlayerList().getPlayer(unit.id); if(actor==null) return false;
                if(stage[0]==1) {
                    ctx.assertTrue(BotSpawning.release(server,subject.name,ctx.getLevel(),leader.position().add(3,0,0),0,null),"release guarded unit");
                    actor.getInventory().clearContent(); actor.getInventory().setItem(0,new ItemStack(Items.NETHERITE_SWORD)); actor.getInventory().setItem(1,new ItemStack(Items.NETHERITE_PICKAXE));
                    actor.getInventory().setItem(4,new ItemStack(Items.COBBLESTONE,32));
                    ItemStack box=new ItemStack(Items.BLUE_SHULKER_BOX);
                    box.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(List.of(new ItemStack(Items.WIND_CHARGE,64))));
                    actor.getInventory().setItem(9,box); at[0]=tick; stage[0]=2;
                    squad[0]=LeaderArmy.nul().squadOf(subject.name);
                    if(how==1) LeaderArmy.nul().squadTerrain.put(squad[0],false);
                    if(how==2) LeaderArmy.nul().equips[squad[0]]=io.github.noncontextual.playerecho.brain.core.Ceremony.Equip.DEFAULT.withMain(io.github.noncontextual.playerecho.brain.core.Ceremony.Hold.EMPTY);
                    if(how==3 || how==4) { LeaderArmy.nul().squadDig.put(squad[0],how==4); LeaderArmy.nul().squadPlace.put(squad[0],how==3); }
                    if(how!=0) ctx.assertTrue(LeaderArmy.nul().terrain && (how==2 || how==1 && !OrderFixtures.terrainAllowed(subject.name)
                            || how==3 && !LeaderArmy.digAllowed(actor) && LeaderArmy.placeAllowed(actor)
                            || how==4 && LeaderArmy.digAllowed(actor) && !LeaderArmy.placeAllowed(actor)),"fixture: only this squad is gated");
                    return false;
                }
                var skill=BrainProbe.of(unit).legacy("shadow.restock",io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.class);
                if(stage[0]==2) {
                    ctx.assertTrue(skill==null||!skill.working(),"disabled team terrain permission must prevent starting a placement job");
                    ctx.assertTrue(actor.getInventory().countItem(Items.BLUE_SHULKER_BOX)==1 && actor.getInventory().countItem(Items.WIND_CHARGE)==0,"disabled permission must preserve the sealed box and not fabricate loose supplies");
                    if(tick-at[0]<100) return false;
                    if(how==0) LeaderArmy.nul().terrain=true; else undo.run(); stage[0]=3; return false;
                }
                // PICKUP can yield to the next tick before the dropped box re-enters the inventory.
                if(actor.getInventory().countItem(Items.WIND_CHARGE)!=64||skill==null||skill.working()
                        ||actor.getInventory().countItem(Items.BLUE_SHULKER_BOX)==0) {
                    ctx.assertTrue(tick-at[0]<700,"after the gate is lifted a full supply trip runs and the original box returns: phase="
                            +(skill==null?"missing":skill.phase())+" boxes="+actor.getInventory().countItem(Items.BLUE_SHULKER_BOX)
                            +" wind="+actor.getInventory().countItem(Items.WIND_CHARGE)+" at="+ctx.relativeVec(actor.position()));
                    return false;
                }
                ctx.assertTrue(actor.getInventory().countItem(Items.BLUE_SHULKER_BOX)==1,"lifting the gate allows a full recoverable trip");
                TerrainFixture.enabled=terrain; LeaderArmy.nul().terrain=armyTerrain; undo.run(); return true;
            } catch(RuntimeException failure) { TerrainFixture.enabled=terrain; LeaderArmy.nul().terrain=armyTerrain; undo.run(); throw failure; }
        });
    }

    private static void cycle(GameTestHelper ctx,boolean mace) {
        cycle(ctx,mace,false);
    }

    private static void cycle(GameTestHelper ctx,boolean mace,boolean interrupt) {
        cycle(ctx,mace,interrupt,0);
    }

    private static void cycle(GameTestHelper ctx,boolean mace,boolean interrupt,int lifecycle) {
        int[] stage={0}; boolean[] placed={false}, opened={false}, mined={false}; BlockPos[] site={null};
        net.minecraft.world.entity.monster.zombie.Husk[] enemy={null}; int[] threatAt={-1}; boolean[] yielded={false}, returnedByNav={false};
        String token=java.util.UUID.randomUUID().toString(); boolean[] serialized={false}; int[] awayAt={-1}; net.minecraft.world.phys.Vec3[] home={null};
        int[] boxWithoutPick={0}, boxBreaking={0};
        boolean terrain=TerrainFixture.enabled;
        var subject=new Subject();
        LeaderPanelGameTests.run(ctx,lifecycle==3?"gt_box_pick":lifecycle==1?"gt_box_data":lifecycle==2?"gt_box_world":interrupt?"gt_box_threat":mace?"gt_box_mace":"gt_box_soldier",(leader,tick)->{
            var server=ctx.getLevel().getServer();
            try {
                if(stage[0]==0) {
                    if(tick<3) return false;
                    TerrainFixture.enabled=true;
                    subject.stage(ctx,leader,mace ? TroopFixture.WRAITH : TroopFixture.SOLDIER); stage[0]=1; return false;
                }
                var unit=subject.unit(ctx,leader);
                if(unit==null) return false;
                var actor=server.getPlayerList().getPlayer(unit.id); if(actor==null) return false;
                if(stage[0]==1) {
                    ctx.assertTrue(BotSpawning.release(server,subject.name,ctx.getLevel(),leader.position().add(3,0,0),0,null),"release actual unit");
                    SoldierGameTests.formationGoal(ctx, actor, leader, ctx.relativeVec(actor.position()));
                    actor.getEnderChestInventory().clearContent();
                    actor.getInventory().clearContent();
                    actor.getInventory().setItem(0,new ItemStack(mace?Items.MACE:Items.NETHERITE_SWORD));
                    actor.getInventory().setItem(lifecycle==3?20:1,new ItemStack(Items.NETHERITE_PICKAXE));
                    actor.getInventory().setItem(4,new ItemStack(Items.COBBLESTONE,32));
                    actor.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND,new ItemStack(Items.TOTEM_OF_UNDYING));
                    ItemStack box=new ItemStack(Items.BLUE_SHULKER_BOX);
                    box.set(DataComponents.CUSTOM_NAME,Component.literal("实际备用盒").withStyle(st->st.withItalic(false)));
                    box.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(List.of(new ItemStack(Items.WIND_CHARGE,64),new ItemStack(Items.DIAMOND,3))));
                    if(lifecycle==1) {
                        var data=new net.minecraft.nbt.CompoundTag(); data.putString("playerecho:restock",token); data.putInt("userFlag",7);
                        box.set(DataComponents.CUSTOM_DATA,net.minecraft.world.item.component.CustomData.of(data));
                    }
                    actor.getInventory().setItem(9,box); stage[0]=2;
                    // S2-6：档 3 的盒子菜单不会跨 tick 开着；敌人打断"开着的自有菜单"只在低档出现，取档 0 的上限节奏（inv.stepGap 5）
                    if(interrupt) unit.habits.profile().override("inv.stepGap",5);
                    return false;
                }
                var skill=BrainProbe.of(unit).legacy("shadow.restock",io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.class);
                if(skill!=null && skill.site()!=null) {
                    var at=skill.site(); site[0]=BlockPos.containing(at.x(),at.y(),at.z());
                    placed[0]|=ctx.getLevel().getBlockState(site[0]).getBlock() instanceof ShulkerBoxBlock;
                }
                // S2-6：档 3 开盒→取→关在一 tick 内做完，tick 末看不到盒子菜单；成功的容器事务同样是"真开过盒"的证据
                opened[0]|=actor.containerMenu instanceof net.minecraft.world.inventory.ShulkerBoxMenu||BotInput.of(actor).containerTxnsDone>0;
                if(lifecycle==1 && !serialized[0] && site[0]!=null && ctx.getLevel().getBlockEntity(site[0]) instanceof net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity box) {
                    var data=box.collectComponents().get(DataComponents.CUSTOM_DATA);
                    ctx.assertTrue(data!=null && token.equals(data.copyTag().getStringOr("playerecho:restock","")),"native placement carries custom data into the real block entity");
                    var saved=box.saveWithFullMetadata(ctx.getLevel().registryAccess());
                    var clone=net.minecraft.world.level.block.entity.BlockEntity.loadStatic(site[0],ctx.getLevel().getBlockState(site[0]),saved,ctx.getLevel().registryAccess());
                    ctx.assertTrue(clone instanceof net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity && data.equals(clone.collectComponents().get(DataComponents.CUSTOM_DATA)),"native block entity serialization preserves marker and unrelated user data");
                    serialized[0]=true;
                }
                if(lifecycle==2 && awayAt[0]<0 && placed[0] && skill!=null && skill.phase()>=5) {
                    var nether=server.getLevel(net.minecraft.world.level.Level.NETHER); ctx.assertTrue(nether!=null,"native secondary world exists");
                    for(int x=74;x<=86;x++) for(int z=74;z<=86;z++) for(int y=159;y<=163;y++) {
                        boolean boundary=x==74||x==86||z==74||z==86||y==159||y==163;
                        nether.setBlockAndUpdate(new BlockPos(x,y,z),(boundary?net.minecraft.world.level.block.Blocks.BARRIER:net.minecraft.world.level.block.Blocks.AIR).defaultBlockState());
                    }
                    home[0]=actor.position(); actor.closeContainer();
                    ctx.assertTrue(actor.teleportTo(nether,80.5,160,80.5,java.util.Set.of(),0,0,false),"actual dimension transfer away from the placed box");
                    awayAt[0]=tick; return false;
                }
                if(lifecycle==2 && awayAt[0]>=0 && actor.level()!=ctx.getLevel()) {
                    ctx.assertTrue(SupplyJobs.tasks(actor.getStringUUID(),unit.incarnation).stream().anyMatch(task->task.active()&&task.site().equals(site[0])),"an unobservable world must retain the original durable box job even while another world is eligible for new supplies");
                    ctx.assertTrue(actor.getInventory().countItem(Items.BLUE_SHULKER_BOX)==0 && actor.getInventory().countItem(Items.WIND_CHARGE)==0,"no source item or supply may be fabricated while away");
                    if(tick-awayAt[0]<650) return false;
                    var back=home[0];
                    ctx.assertTrue(actor.teleportTo(ctx.getLevel(),back.x,back.y,back.z,java.util.Set.of(),0,0,false),"actual return to the original world");
                    return false;
                }
                if(interrupt && threatAt[0]<0 && actor.containerMenu instanceof net.minecraft.world.inventory.ShulkerBoxMenu) {
                    enemy[0]=SoldierGameTests.dummy(ctx,ctx.relativeVec(actor.position().add(12,0,0)));
                    enemy[0].setInvulnerable(true); threatAt[0]=tick; return false;
                }
                if(interrupt && enemy[0]!=null) {
                    if(tick>threatAt[0]+2 && actor.containerMenu==actor.inventoryMenu && !skill.active()) yielded[0]=true;
                    if(tick<threatAt[0]+12 || actor.position().distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(site[0]))<36) {
                        ctx.assertTrue(actor.getInventory().countItem(Items.WIND_CHARGE)==0,"enemy interrupts before supply transfer");
                        ctx.assertTrue(tick-threatAt[0]<160,"fixture must draw the actual fighter beyond box interaction range");
                        return false;
                    }
                    ctx.assertTrue(yielded[0],"actual hostile perception closes the owned box and yields combat control");
                    var here=actor.position();
                    var hold=LeaderOrderGameTests.say(leader,String.format(java.util.Locale.ROOT,"playerecho army order area %.3f %.3f %.3f @all",here.x,here.y,here.z));
                    ctx.assertTrue(hold.result()==1,"hold at the post-combat location so ordinary follow cannot substitute for supply recovery");
                    enemy[0].discard(); enemy[0]=null;
                }
                returnedByNav[0]|=skill!=null && skill.returning()!=null;
                if(site[0]!=null && BotInput.of(actor).mining.breaking() && ctx.getLevel().getBlockState(site[0]).getBlock() instanceof ShulkerBoxBlock) {
                    boxBreaking[0]++;
                    if(!actor.getMainHandItem().is(Items.NETHERITE_PICKAXE)) {
                        boxWithoutPick[0]++;
                        ModLog.LOG.info("[box-tool] tick={} breaking the box with {}",tick,actor.getMainHandItem().getItem());
                    }
                }
                mined[0]|=Kits.snapshotAll(actor).stream().anyMatch(it->it.is(Items.NETHERITE_PICKAXE)&&it.getDamageValue()>0);
                if(tick%100==0) ModLog.LOG.info("[box-cycle] mace={} tick={} phase={} site={} placed={} opened={} mined={} wind={} box={} why={}",mace,tick,skill==null?-1:skill.phase(),site[0],placed[0],opened[0],mined[0],actor.getInventory().countItem(Items.WIND_CHARGE),Kits.snapshotAll(actor).stream().filter(SupplyMarks::box).count(),io.github.noncontextual.playerecho.brain.BrainSystem.why(actor.getUUID()));
                if(interrupt && tick%100==0) {
                    var snap=BrainProbe.of(unit).legacy("shadow.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                    ModLog.LOG.info("[box-interrupt] pos={} near={} allowed={} own={} range={} hpLow={} slotLock={} screen={} using={} ground={} boxReady={}",actor.position(),snap.restock.near,snap.restock.allowed,snap.restock.ownedBox,actor.blockInteractionRange(),snap.hpLow,snap.inv.slotLock,snap.descend.screenOpen,snap.self.usingItem,snap.self.onGround,snap.restock.boxReady);
                }
                if(!placed[0]||!opened[0]||!mined[0]||skill==null||skill.working()||actor.getInventory().countItem(Items.WIND_CHARGE)!=64) return false;
                var boxes=Kits.snapshotAll(actor).stream().filter(SupplyMarks::box).toList();
                ctx.assertTrue(boxes.size()==1 && boxes.get(0).get(DataComponents.CUSTOM_NAME).getString().equals("实际备用盒"),"recover exactly the original named native box");
                if(lifecycle==1) {
                    var data=boxes.get(0).get(DataComponents.CUSTOM_DATA);
                    ctx.assertTrue(serialized[0] && data!=null && token.equals(data.copyTag().getStringOr("playerecho:restock","")) && data.copyTag().getIntOr("userFlag",-1)==7,"real mining and pickup preserve marker plus the user's original data");
                }
                var items=boxes.get(0).get(DataComponents.CONTAINER).nonEmptyStream().toList();
                ctx.assertTrue(items.size()==1 && items.get(0).is(Items.DIAMOND) && items.get(0).getCount()==3,"only the needed stack may leave the actual container");
                ctx.assertTrue(ctx.getLevel().getBlockState(site[0]).isAir() && actor.getInventory().countItem(Items.COBBLESTONE)==32,"native recovery removes the placed box without spending or losing other blocks");
                ctx.assertTrue(!interrupt || yielded[0] && returnedByNav[0],"displaced trip yields to the real enemy and uses shared navigation to return");
                ModLog.LOG.info("[box-tool] done: box breaking ticks {}, without the pickaxe {}",boxBreaking[0],boxWithoutPick[0]);
                ctx.assertTrue(lifecycle!=3 || boxBreaking[0]>0 && boxWithoutPick[0]==0,"AC-DIG-TOOL-1: the box was broken "+boxWithoutPick[0]+" ticks without the pickaxe in hand (of "+boxBreaking[0]+")");
                TerrainFixture.enabled=terrain; return true;
            } catch(RuntimeException failure) { if(enemy[0]!=null) enemy[0].discard(); TerrainFixture.enabled=terrain; throw failure; }
        });
    }

    /**
     * M5-S（11-05 作者实机：Wraith 没拿镐、一直敲潜影盒敲不掉）：镐只在主背包（格 20），快捷栏只有剑与圆石。放盒取物后先用玩家背包事务把镐换进快捷栏，
     * 再用它把盒子敲掉、捡回原盒；镐真的挖过（耐久掉了）
     */
    @GameTest(environment="fakesoldiers-gametest:ac_shulker_tool_fetch",structure="fakesoldiers-gametest:arena_open",maxTicks=800)
    public void pickaxeOnlyInTheBackpackIsBroughtToTheHotbarAndBreaksTheBox(GameTestHelper ctx) { tool(ctx,false); }

    /**
     * M5-S：敲盒途中快捷栏被换走 6 tick（夹具每 tick 把选中格改成圆石那一格，与别的技能拿到快捷栏同一个可观察结果）：这几 tick 不拿圆石按左键
     * （[restock] 调试行里 held=true 时 selected 必须等于 want），换走结束后选回木镐把盒子敲掉，这一趟不放弃、不循环
     */
    @GameTest(environment="fakesoldiers-gametest:ac_shulker_hotbar_steal",structure="fakesoldiers-gametest:arena_open",maxTicks=800)
    public void hotbarStolenMidBreakDoesNotLoopAndTheBoxBreaksAfterwards(GameTestHelper ctx) { tool(ctx,true); }

    private static final java.util.regex.Pattern TRACE=java.util.regex.Pattern.compile("want=(-?\\d+) held=(true|false).* selected=(-?\\d+)");

    private static void tool(GameTestHelper ctx,boolean steal) {
        final int STEAL_TICKS=6, STOLEN=4;
        int[] stage={0}, stolen={0}, gen={-1}; boolean[] placed={false}, fetched={false}, mined={false}; BlockPos[] site={null};
        java.util.List<String> wrong=new java.util.concurrent.CopyOnWriteArrayList<>(); String[] name={null};
        var before=io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.debug;
        boolean terrain=TerrainFixture.enabled;
        Runnable restore=()->{ TerrainFixture.enabled=terrain; io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.debug=before; };
        var subject=new Subject();
        LeaderPanelGameTests.run(ctx,steal?"gt_box_steal":"gt_box_tool",(leader,tick)->{
            var server=ctx.getLevel().getServer();
            try {
                if(stage[0]==0) {
                    if(tick<3) return false;
                    TerrainFixture.enabled=true;
                    subject.stage(ctx,leader,TroopFixture.SOLDIER); stage[0]=1; return false;
                }
                var unit=subject.unit(ctx,leader);
                if(unit==null) return false;
                var actor=server.getPlayerList().getPlayer(unit.id); if(actor==null) return false;
                if(stage[0]==1) {
                    ctx.assertTrue(BotSpawning.release(server,subject.name,ctx.getLevel(),leader.position().add(3,0,0),0,null),"release actual unit");
                    actor.getInventory().clearContent();
                    actor.getInventory().setItem(0,new ItemStack(Items.NETHERITE_SWORD));
                    // 偷换组用木镐（敲潜影盒约 30 tick）：下手的窗口够长，换走几 tick 落在敲的中途
                    if(steal) actor.getInventory().setItem(1,new ItemStack(Items.WOODEN_PICKAXE));
                    else actor.getInventory().setItem(20,new ItemStack(Items.NETHERITE_PICKAXE));
                    actor.getInventory().setItem(STOLEN,new ItemStack(Items.COBBLESTONE,32));
                    actor.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND,new ItemStack(Items.TOTEM_OF_UNDYING));
                    ItemStack box=new ItemStack(Items.BLUE_SHULKER_BOX);
                    box.set(DataComponents.CUSTOM_NAME,Component.literal("实际备用盒").withStyle(st->st.withItalic(false)));
                    box.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(List.of(new ItemStack(Items.WIND_CHARGE,64),new ItemStack(Items.DIAMOND,3))));
                    actor.getInventory().setItem(9,box);
                    name[0]=actor.getName().getString();
                    // [restock] 调试行（本 tick 决定之后交出）：按住左键时选中的格必须就是要的那一格
                    io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.debug=line->{
                        if(before!=null) before.accept(line);
                        if(!name[0].equals(io.github.noncontextual.playerecho.brain.Brain.tickingName())) return;
                        var m=TRACE.matcher(line);
                        if(m.find() && "true".equals(m.group(2)) && !m.group(1).equals(m.group(3))) wrong.add(line);
                    };
                    stage[0]=2; return false;
                }
                var skill=BrainProbe.of(unit).legacy("shadow.restock",io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.class);
                if(skill!=null && skill.site()!=null) {
                    var at=skill.site(); site[0]=BlockPos.containing(at.x(),at.y(),at.z());
                    placed[0]|=ctx.getLevel().getBlockState(site[0]).getBlock() instanceof ShulkerBoxBlock;
                    if(gen[0]<0 && skill.working()) gen[0]=skill.generation();
                }
                var inv=actor.getInventory();
                for(int i=0;i<9;i++) fetched[0]|=inv.getItem(i).is(Items.NETHERITE_PICKAXE);
                mined[0]|=Kits.snapshotAll(actor).stream().anyMatch(it->(it.is(Items.NETHERITE_PICKAXE)||it.is(Items.WOODEN_PICKAXE))&&it.getDamageValue()>0);
                // 敲盒开始（BREAK = 8）后夹具换走选中格 STEAL_TICKS tick
                if(steal && skill!=null && skill.phase()==8 && stolen[0]<STEAL_TICKS && placed[0] && ctx.getLevel().getBlockState(site[0]).getBlock() instanceof ShulkerBoxBlock) {
                    inv.setSelectedSlot(STOLEN); stolen[0]++;
                }
                if(tick%50==0) ModLog.LOG.info("[box-tool] steal={} tick={} phase={} placed={} fetched={} mined={} stolen={} wrong={} wind={}",steal,tick,skill==null?-1:skill.phase(),placed[0],fetched[0],mined[0],stolen[0],wrong.size(),inv.countItem(Items.WIND_CHARGE));
                if(!placed[0]||!mined[0]||skill==null||skill.working()||inv.countItem(Items.WIND_CHARGE)!=64) return false;
                ctx.assertTrue(wrong.isEmpty(),"never held the attack button with a slot other than the chosen tool: "+wrong);
                ctx.assertTrue(skill.generation()==gen[0],"one trip, no abandon-and-restart loop: generation "+gen[0]+" -> "+skill.generation());
                if(steal) ctx.assertTrue(stolen[0]==STEAL_TICKS,"the hotbar was taken away mid-break for "+STEAL_TICKS+" ticks before the box broke: "+stolen[0]);
                else ctx.assertTrue(fetched[0],"the pickaxe was moved from the backpack into the hotbar");
                var boxes=Kits.snapshotAll(actor).stream().filter(SupplyMarks::box).toList();
                ctx.assertTrue(boxes.size()==1 && boxes.get(0).get(DataComponents.CUSTOM_NAME).getString().equals("实际备用盒"),"recover exactly the original named native box");
                ctx.assertTrue(ctx.getLevel().getBlockState(site[0]).isAir() && inv.countItem(Items.COBBLESTONE)==32,"the placed box is really mined back without losing other blocks");
                restore.run(); return true;
            } catch(RuntimeException failure) { restore.run(); throw failure; }
        });
    }
}
