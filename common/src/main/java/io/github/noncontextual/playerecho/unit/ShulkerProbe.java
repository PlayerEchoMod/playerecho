package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.kits.EnderSupply;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.NullKits;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import io.github.noncontextual.playerecho.world.MapSupplies;
import io.github.noncontextual.playerecho.world.SupplyMarks;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/** Observes only carried supplies, a checked nearby site and this operation's actual placed block entity. */
public final class ShulkerProbe {
    /**
     * Existing resource ids0..7 keep their journal meaning; flight fuel is a separate demand from any crossbow rocket.
     * XP_BOTTLE（11-07 审计 G4）：经验瓶只在穿着带修补、耐久不满 mendRepair.stopAbove 的护甲时才算缺（{@link #mendingWanted}），不修甲不开盒取瓶
     */
    public static final int FLIGHT_FIREWORK = 8, XP_BOTTLE = 9, RESOURCE_COUNT = 10;
    /** 潜影盒全量扫描的补给品类（含原 0..9 + 矿车/铁轨/箭） */
    public static final int[] SHULKER_KINDS = {0, 1, 2, 3, 4, 5, 6, 7, FLIGHT_FIREWORK, XP_BOTTLE,
            EnderSupply.TNT_CART, EnderSupply.RAIL, EnderSupply.ARROW};
    /** history/kit_eras.md §3.5；潜影盒扫描只到 RESOURCE_COUNT。 */
    public static final int ENDER_POTION = ShulkerRestock.ENDER_POTION, ENDER_GAPPLE = ShulkerRestock.ENDER_GAPPLE, ENDER_GOLDEN = ShulkerRestock.ENDER_GOLDEN, KINDS = EnderSupply.ARROW + 1;
    /** SA1210 §4：存放一趟的资源号紧接在补的类之后 */
    static { if (ShulkerRestock.STASH != KINDS) throw new IllegalStateException("STASH must be ShulkerProbe.KINDS"); }
    /** SA1210 §4：能存进末影箱（补给扫描 tick 算，之间沿用） */
    private boolean stashable;
    /** 末影箱补的类与顺序（{@link EnderSupply#KINDS}） */
    public static final int[] ENDER_KINDS = EnderSupply.KINDS;
    private final java.util.Map<Integer,ItemStack> candidates=new java.util.HashMap<>();
    private ItemStack expected=ItemStack.EMPTY, returned=ItemStack.EMPTY;
    private int generation=-1;
    private long scanAt=Long.MIN_VALUE/2;
    private ServerLevel world;
    private BlockPos site;
    private net.minecraft.world.level.block.entity.BlockEntity placed;
    private SupplyJobs.Task job;
    /** 这一趟是末影箱（放的、开的、敲的都是末影箱，取的是自己的末影箱库存） */
    private boolean ender;
    /** 末影箱补给的「该不该补」缓存：背包版本号与末影箱内容的指纹都没变就沿用上次的结论（不每次扫描都重算） */
    private int enderVersion=Integer.MIN_VALUE, enderPrint;
    private int enderKind=-1;
    /** kit 里末影箱补的各类件数，按 kit id 缓存（{@link #kitCounts(net.minecraft.server.MinecraftServer,String)}） */
    private String kitId;
    private int[] kitCounts;
    /** 这一趟用的地图现成箱子（restock_gates_auto_1115 §四）：开着的界面认它 */
    private net.minecraft.world.level.block.entity.BlockEntity mapBlock;

    private void clear() {placed=null;expected=returned=ItemStack.EMPTY;world=null;site=null;job=null;generation=-1;ender=false;}

    boolean ownsMenu(ServerPlayer p, ShulkerRestock skill) {
        if (skill!=null && skill.mapTrip()) return skill.active() && mapBlock!=null && !mapBlock.isRemoved() && WorldScope.same(p, mapBlock.getLevel()) && menuOn(p,mapBlock);
        if (skill==null || !skill.active() || !skill.working() || generation!=skill.generation()
                || !WorldScope.same(p, world) || site==null || placed==null || job==null || !world.hasChunkAt(site)) return false;
        var unit=BotUnit.directory.player(p);
        if(unit==null)return false;
        var current=SupplyJobs.get(p.getStringUUID(),unit.incarnation,job.id());
        return current!=null && current.active() && current.world().equals(WorldScope.id(world))
                && current.site().equals(site) && world.getBlockEntity(site)==placed && SupplyJobs.matches(placed,current)
                && menuOn(p,placed);
    }

    /** 开着的界面就是这个方块的：潜影盒的盒子菜单，或末影箱的 9×3 菜单（库存是自己的末影箱、开着的正是这个末影箱方块） */
    static boolean menuOn(ServerPlayer p,net.minecraft.world.level.block.entity.BlockEntity block) {
        if(p.containerMenu instanceof ShulkerBoxMenu menu) return menu.getSlot(0).container==block;
        return block instanceof EnderChestBlockEntity chest && p.containerMenu instanceof ChestMenu menu
                && menu.getContainer()==p.getEnderChestInventory() && p.getEnderChestInventory().isActiveChest(chest);
    }

    public static boolean matches(int kind,ItemStack stack) {
        if (stack.isEmpty()) return false;
        return switch(kind) {
            case 0 -> ItemCaps.totem(stack) && !ItemCaps.token.test(stack);
            case 1 -> ItemCaps.apple(stack) || ItemCaps.enchantedApple(stack);
            case 2 -> ItemCaps.food(stack);
            case 3 -> ItemCaps.firework(stack);
            case FLIGHT_FIREWORK -> ItemCaps.flightFirework(stack);
            case 4 -> ItemCaps.pearl(stack);
            case 5 -> ItemCaps.windCharge(stack) || stack.is(Items.BREEZE_ROD);
            case 6 -> io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.longInvisibility(stack);
            case XP_BOTTLE -> stack.is(net.minecraft.world.item.Items.EXPERIENCE_BOTTLE);
            case ENDER_POTION -> ItemCaps.potion(stack);
            case ENDER_GAPPLE -> ItemCaps.enchantedApple(stack);
            case ENDER_GOLDEN -> ItemCaps.apple(stack);
            case EnderSupply.RESERVE_BOX -> {
                var contents = stack.get(DataComponents.CONTAINER);
                yield SupplyMarks.box(stack) && contents != null && contents.nonEmptyStream().findAny().isPresent();
            }
            case EnderSupply.TNT_CART -> stack.is(Items.TNT_MINECART);
            case EnderSupply.RAIL -> stack.is(Items.RAIL);
            case EnderSupply.ARROW -> stack.is(Items.ARROW) || stack.is(Items.TIPPED_ARROW);
            case ShulkerRestock.STASH -> false;
            default -> ItemCaps.block(stack);
        };
    }

    void fill(Snapshot.RestockView v,ServerPlayer p,ShulkerRestock skill) {fill(v,p,skill,0);}

    /** invVersion = 快照的背包版本号（Snapshot.InventoryView.version）：末影箱「该不该补」只在它变了时重算 */
    void fill(Snapshot.RestockView v,ServerPlayer p,ShulkerRestock skill,int invVersion) {
        v.sources=java.util.List.of(); v.nextScan=-1; v.menuId=v.takeSlot=v.tool=v.toolFrom=-1; v.working=skill!=null&&skill.working(); v.clearing=false;
        v.ender=false; v.takes=java.util.List.of(); v.deposits=java.util.List.of(); v.containerRoom=-1; v.stashable=stashable;
        moved(p,skill);
        v.mapSite=v.mapStand=null; v.mapResource=-1; v.mapEnder=v.mapGone=false; v.mapDistance=Double.NaN;
        v.candidate=v.supportAim=v.boxAim=null;
        v.allowed=McBlockGrid.digAllowed.test(p) && McBlockGrid.placeAllowed.test(p); v.near=false; v.available=true; v.prepared=false;
        v.sourceValid=v.boxReady=v.ownedBox=v.menuOwned=v.looseResource=v.recovered=v.canPlace=v.canTouch=v.siteBlocked=false;
        v.otherMenu=p.containerMenu!=p.inventoryMenu;
        v.attackLocked=BotInput.attackLocked(p);
        v.boxDistance=v.leaderToBox=Double.NaN;
        if (skill==null) return;
        long now=p.level().getServer().getTickCount();
        v.clearing=skill.clearing(now);
        var gave=skill.takeAbandon();
        if(gave!=null) {
            // Only this job is given up: the box and its identity stay; abandoned records are not active for restore, resume or polling.
            // A box already back in the inventory is left to the existing carried-box completion, which cleans its identity.
            boolean carried=job!=null && SupplyJobs.back(p,job);
            // 失败站点（H3）已由技能在放弃时记进 AtomFailMemory(RESTOCK_SITE)，site() 到期前跳过它
            if(job!=null && !carried) {
                // SA1210 §3：取完留下的末影箱去掉本趟标记，成为普通现成末影箱（谁开都是自己那份）
                if(ShulkerRestock.LEFT.equals(gave.reason()) && world!=null && site!=null && world.hasChunkAt(site)) {
                    var there=world.getBlockEntity(site);
                    if(there instanceof EnderChestBlockEntity && SupplyJobs.matches(there,job)) unmark(there);
                }
                SupplyJobs.abandon(job,gave.reason());
                // 末影箱一组都带着标记：放弃了这一趟，身上剩下的那组去掉标记，下一趟才能重新登记（放下的那个连同标记留在原地）
                if(SupplyJobs.ender(job)) for(int i=0;i<36;i++) {var stack=p.getInventory().getItem(i);if(SupplyJobs.matches(stack,job)) {var data=SupplyMarks.clean(stack).get(DataComponents.CUSTOM_DATA);if(data==null)stack.remove(DataComponents.CUSTOM_DATA);else stack.set(DataComponents.CUSTOM_DATA,data);}}
            }
            clear();
        }
        if(job!=null && SupplyJobs.completed(job.id())) {v.recovered=true;clear();return;}
        if(job!=null) {
            var current=SupplyJobs.get(job.actor(),job.life(),job.id());
            if(current==null || !current.active() || !job.world().equals(WorldScope.id(p))) {skill.park(now);clear();}
            else job=current;
        }
        if (!skill.working()) {
            clear();
            var unit=BotUnit.directory.player(p);
            if(unit!=null) for(var task:SupplyJobs.activeTasks(p.getStringUUID(),unit.incarnation)) {
                if(!task.world().equals(WorldScope.id(p))||!p.level().hasChunkAt(task.site())) continue;
                // 末影箱：身上剩下的那组本来就带标记，按件数回齐才算「在身上」（SupplyJobs.back）；方块还在就回去开 / 敲（脱战后挖回）
                var there=p.level().getBlockEntity(task.site());boolean block=there!=null&&SupplyJobs.matches(there,task);
                boolean carried=SupplyJobs.back(p,task)&&!block;
                boolean dropped=SupplyJobs.dropped(p,task);if(!carried&&!block&&!dropped)continue;
                job=task;world=p.level();site=task.site();ender=SupplyJobs.ender(task);
                skill.restore(new ShulkerRestock.Checkpoint(carried||dropped?9:5,task.source(),task.destination(),task.resource(),skill.generation()+1,
                        new Vec3(site.getX(),site.getY(),site.getZ()),task.approach(),now,Long.MIN_VALUE/2,0,0,-1));
                generation=skill.generation();break;
            }
        }
        if (!skill.working()) {
            mapBlock=null;
            // 现成箱子不放不挖（restock_gates_auto_1115 §四）：没有放置 / 挖掘许可也照样找；自己放的那一路仍要许可
            boolean own=v.allowed;
            if (!own && !MapSupplies.ON) {v.nextScan=-1;return;}
            if (now<scanAt) {v.nextScan=scanAt;return;}
            scanAt=now+ShulkerRestock.SCAN; v.nextScan=scanAt;
            var sources=new java.util.ArrayList<Snapshot.RestockView.Source>(); candidates.clear();
            int destination=destination(p);
            int missing=missing(p);
            int due=enderDue(p,invVersion);
            stashable=v.stashable=enderEmpty(p)>0 && (enderSource(p)>=0 || MapSupplies.ON && enderNear(p));
            if(missing==0 && due<0 && stashDue(p)) due=ShulkerRestock.STASH;
            if(MapSupplies.ON && (missing!=0 || due>=0)) mapSource(v,p,missing,due,now);
            if(!own) return;
            for(int kind:SHULKER_KINDS) {
                if((missing>>kind&1)==0) continue;
                int wanted=kind;
                for(int slot=0;slot<36;slot++) {
                    ItemStack stack=p.getInventory().getItem(slot);
                    var contents=stack.get(DataComponents.CONTAINER);
                    if(!SupplyMarks.box(stack) || SupplyMarks.marked(stack) || contents==null || !contents.nonEmptyStream().anyMatch(item->matches(wanted,item))) continue;
                    sources.add(new Snapshot.RestockView.Source(slot,slot<9 ? slot : destination,kind));
                    candidates.putIfAbsent(slot,stack.copy()); break;
                }
            }
            if(due>=0) {
                int slot=enderSource(p);
                if(slot>=0) {sources.add(new Snapshot.RestockView.Source(slot,slot<9 ? slot : destination,due));candidates.putIfAbsent(slot,p.getInventory().getItem(slot).copy());}
            }
            if(sources.isEmpty()) return;
            // 缺什么、身上有装着它的盒 = 情境（supplyDue，作者裁定①）；落点是手段，只进技能可行性（M5-S：改前找不到落点连缺什么也不报）
            v.sources=java.util.List.copyOf(sources);
            BlockPos found=site(p,fails(p),now);
            if(found==null) return;
            v.near=true;
            v.candidate=new Vec3(found.getX(),found.getY(),found.getZ());
            v.supportAim=new Vec3(found.getX()+.5,found.getY(),found.getZ()+.5);
            return;
        }
        if(skill.mapTrip()) {mapView(v,p,skill);return;}
        if(generation!=skill.generation()) {
            generation=skill.generation(); expected=candidates.getOrDefault(skill.source(),ItemStack.EMPTY).copy(); placed=null; returned=ItemStack.EMPTY;
            world=p.level(); site=BlockPos.containing(skill.site().x(),skill.site().y(),skill.site().z());
            ender=expected.is(Items.ENDER_CHEST);
        }
        if(job!=null) ender=SupplyJobs.ender(job);
        v.ender=ender;
        if(job==null && skill.phase()==4) {
            job=SupplyJobs.prepare(p,skill,expected);
            if(job!=null) expected=p.getInventory().getItem(skill.destination()).copy();
        }
        if(!WorldScope.same(p, world) || site==null || !world.hasChunkAt(site)) {v.available=false;v.allowed=false;return;}
        var center=net.minecraft.world.phys.Vec3.atCenterOf(site);
        v.boxDistance=p.position().distanceTo(center);
        var self=BotUnit.directory.player(p); var order=self==null?null:self.order();
        if(order!=null && (order.mode()==io.github.noncontextual.playerecho.brain.core.CommandLayer.Mode.FOLLOW||order.mode()==io.github.noncontextual.playerecho.brain.core.CommandLayer.Mode.REGROUP)) {
            var leader=self.command.leader();
            if(leader==null) leader=self.command.rememberedLeader(WorldScope.id(world));
            if(leader!=null) v.leaderToBox=Math.sqrt(center.distanceToSqr(leader.x(),leader.y(),leader.z()));
        }
        v.near=p.position().distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(site))<=Math.pow(p.blockInteractionRange(),2);
        v.sourceValid=!expected.isEmpty()&&ItemStack.matches(expected,p.getInventory().getItem(skill.source()));
        v.boxReady=!expected.isEmpty()&&ItemStack.matches(expected,p.getInventory().getItem(skill.destination()));
        v.prepared=job!=null && SupplyJobs.matches(p.getInventory().getItem(skill.destination()),job);
        var current=world.getBlockEntity(site);
        if(job!=null && current!=null && SupplyJobs.matches(current,job)) placed=current;
        v.ownedBox=placed!=null && current==placed;
        if (v.ownedBox) v.allowed=McBlockGrid.digAllowed.test(p);
        v.supportAim=new Vec3(site.getX()+.5,site.getY(),site.getZ()+.5);
        v.boxAim=new Vec3(site.getX()+.5,site.getY()+.5,site.getZ()+.5);
        if(v.ownedBox) {
            returned=new ItemStack(world.getBlockState(site).getBlock().asItem()); returned.applyComponents(placed.collectComponents());
        }
        if(placed!=null && menuOn(p,placed)) {
            var menu=p.containerMenu;
            v.menuOwned=true; v.menuId=menu.containerId;
            for(int i=0;i<27;i++) if(matches(skill.resource(),menu.getSlot(i).getItem())) {v.takeSlot=i;break;}
        }
        if(v.ownedBox) v.containerRoom=ender ? enderEmpty(p) : empty((ShulkerBoxBlockEntity)placed);
        // 放下的那一 tick 技能还在「放置」，下一步就开箱，要取的清单这时就得给
        boolean opening=v.ownedBox && (skill.phase()==4 || skill.phase()==5);
        if(opening && skill.resource()==ShulkerRestock.STASH) v.deposits=stashSlots(p,v.containerRoom);
        if(ender && opening) v.takes=enderTakes(p);
        else if(!ender && opening && skill.resource()==EnderSupply.TNT_CART) {
            int free=freeSlots(p);
            int take=Math.min(4, Math.max(1, free));
            var ops=new java.util.ArrayList<io.github.noncontextual.playerecho.brain.core.InvOp>(take);
            for(int k=0;k<take;k++) ops.add(io.github.noncontextual.playerecho.brain.core.InvOp.takeShulkerResource(EnderSupply.TNT_CART));
            v.takes=java.util.List.copyOf(ops);
        } else if(!ender && opening && skill.resource()!=ShulkerRestock.STASH) v.takes=boxTakes(p,(ShulkerBoxBlockEntity)placed);
        v.otherMenu=p.containerMenu!=p.inventoryMenu && !v.menuOwned;
        v.looseResource=loose(p,skill.resource());
        if(job!=null && !v.ownedBox && skill.phase()>=5) {
            int carried=0;for(int i=0;i<36;i++) if(SupplyJobs.matches(p.getInventory().getItem(i),job)) carried++;
            if(carried==1 && SupplyJobs.back(p,job)) SupplyJobs.finish(p,job);
            if(carried>0||SupplyJobs.dropped(p,job)) {
                var cp=skill.checkpoint();
                if(cp.phase()!=9)skill.restore(new ShulkerRestock.Checkpoint(9,cp.source(),cp.destination(),cp.resource(),cp.generation(),cp.site(),cp.approach(),cp.started(),cp.sent(),cp.next(),cp.quietUntil(),cp.unavailableAt()));
                if(carried>1&&!ender)v.available=false;
            } else {
                // 站点上还有盒子（别人的 / 被换成无标记的同款）= 暂时拿不回，只停一下；站点空了 = 盒子丢了，这一站点记失败（H3）
                var at=job.site(); var w=world!=null?world:p.level();
                // 站点区块没加载时不读（同步加载），也不算盒子丢了
                if(at==null || w.hasChunkAt(at) && !(w.getBlockEntity(at) instanceof ShulkerBoxBlockEntity || w.getBlockEntity(at) instanceof EnderChestBlockEntity)) ShulkerRestock.failSite(fails(p),skill.site(),now);
                var d=ShulkerRestock.debug;
                if(d!=null) {
                    // 盒子去哪了（11-06 ac_flight_supply_mixed 形状 B）：附近谁包里有这一趟的盒子
                    StringBuilder holders=new StringBuilder();
                    for(var o:w.getPlayers(q->q!=p && q.distanceToSqr(p)<256)) for(int i=0;i<36;i++)
                        if(SupplyJobs.matches(o.getInventory().getItem(i),job)) {holders.append(o.getName().getString()).append('@').append(i).append(' ');break;}
                    d.accept("lost box site="+at+" blockThere="+(at!=null && w.hasChunkAt(at) && w.getBlockEntity(at) instanceof ShulkerBoxBlockEntity)+" heldBy=["+holders.toString().trim()+"]");
                }
                skill.park(now);clear();return;
            }
        }
        // 选址时排除了压着自己的格，之后兵还在走、停下时正好压进放盒格：原版拒绝放置，右键空按到推进契约 100 tick 硬结束（作者 11-20 录像 M）
        v.siteBlocked=!v.ownedBox && p.getBoundingBox().intersects(new AABB(site));
        var hit=Sight.crosshair(p);
        if(hit instanceof BlockHitResult block && block.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK) {
            v.canPlace=McBlockGrid.placeAllowed.test(p) && block.getBlockPos().equals(site.below()) && block.getDirection()==Direction.UP && world.isEmptyBlock(site) && !v.siteBlocked;
            v.canTouch=v.ownedBox && block.getBlockPos().equals(site);
        }
        if(v.ownedBox) tools(v,p,world.getBlockState(site),now,ender);
    }

    /**
     * design/item_categories.md §3
     * 结论按背包版本号与末影箱指纹缓存，两者都没变不重算。返回记进这一趟的资源号（第一类缺的），不缺为 −1
     */
    private int enderDue(ServerPlayer p,int invVersion) {
        var chest=p.getEnderChestInventory();
        int print=0; for(int i=0;i<chest.getContainerSize();i++) {var st=chest.getItem(i);print=print*31+(st.isEmpty()?0:net.minecraft.core.registries.BuiltInRegistries.ITEM.getId(st.getItem())*67+st.getCount());}
        if(invVersion!=enderVersion || print!=enderPrint) {
            enderVersion=invVersion; enderPrint=print; enderKind=-1;
            int[] kit=kitCounts(p);
            if(kit!=null) enderKind=EnderSupply.due(kit,kind->count(p,kind),kind->{
                for(int i=0;i<chest.getContainerSize();i++) if(matches(kind,chest.getItem(i))) return true;
                return false;
            });
        }
        return enderKind;
    }

    /** 自己放末影箱这一路：身上有没标记的末影箱、有带精准采集的镐（没有精准采集挖末影箱只掉黑曜石：这名 Bot 不做）。返回末影箱所在格，没有为 −1 */
    private static int enderSource(ServerPlayer p) {
        if(silkPick(p)<0) return -1;
        for(int i=0;i<36;i++) {var st=p.getInventory().getItem(i);if(st.is(Items.ENDER_CHEST) && !SupplyMarks.marked(st)) return i;}
        return -1;
    }

    /**
     * 潜影盒补给的「缺」：某类身上一件散的都没有（鞘翅烟花要有鞘翅、经验瓶要修甲），按资源号的位。
     * 长效隐身（资源 6，SA1210 §9.2）：主包少于本兵的 supply.invisKeep（= ItemValue INVIS_POTION 满值件数）就缺，不续隐身的兵不缺
     */
    private static int missing(ServerPlayer p) {
        int bits=0; boolean glider=hasGlider(p);
        for(int kind:SHULKER_KINDS) {
            // WSUP1212
            if(kind==FLIGHT_FIREWORK&&!glider || kind==XP_BOTTLE&&!mendingWanted(p) || loose(p,kind)) continue;
            bits|=1<<kind;
        }
        return bits;
    }

    /**
     * 地图里现成的箱子（restock_gates_auto_1115 §四）：MapSupplies 表里 16 格内、离 Bot 最近的一个能用的——末影箱（自己的末影箱里有缺的，due ≥ 0）
     * 或潜影盒（里面有缺的类）；带补给标记的（别的 Bot 这一趟放下的）、失败记忆里的、开不了的、旁边没有站的格的不算。只在扫描 tick 查
     */
    private void mapSource(Snapshot.RestockView v,ServerPlayer p,int missing,int due,long now) {
        var w=p.level(); var from=p.position(); var fails=fails(p);
        double best=Double.POSITIVE_INFINITY; BlockPos site=null, stand=null; int kind=-1; boolean chest=false;
        for(BlockPos pos:MapSupplies.near(w,from,MapSupplies.RANGE)) {
            double d=from.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(pos));
            if(d>=best) continue;
            var be=w.getBlockEntity(pos);
            int k;
            if(be instanceof EnderChestBlockEntity) {
                if(due<0 || w.getBlockState(pos.above()).isRedstoneConductor(w,pos.above())) continue;
                k=due;
            } else if(be instanceof ShulkerBoxBlockEntity box) {
                k=firstIn(box,missing);
                if(k<0 || !shulkerOpenable(w,pos)) continue;
            } else continue;
            // 进行中的补给记录放下的箱子（还要回来挖）不算；放弃 / 作废记录留下的当普通现成箱子（SA1210 §1）
            var marker=SupplyMarks.marker(be.components().get(DataComponents.CUSTOM_DATA));
            if(marker!=null) { var owner=SupplyJobs.get(marker.actor(),marker.life(),marker.id()); if(owner!=null && owner.active()) continue; }
            if(ShulkerRestock.siteFailed(fails,new Vec3(pos.getX(),pos.getY(),pos.getZ()),now)) continue;
            BlockPos at=standFor(p,pos);
            if(at==null) continue;
            best=d; site=pos; stand=at; kind=k; chest=be instanceof EnderChestBlockEntity;
        }
        if(site==null) return;
        v.mapSite=new Vec3(site.getX(),site.getY(),site.getZ());
        v.mapStand=new Vec3(stand.getX()+.5,stand.getY(),stand.getZ()+.5);
        v.mapResource=kind; v.mapEnder=chest; v.mapDistance=Math.sqrt(best);
    }

    /** 盒里第一个缺的类（资源号从小到大），没有为 −1 */
    private static int firstIn(ShulkerBoxBlockEntity box,int missing) {
        for(int kind:SHULKER_KINDS) {
            if((missing>>kind&1)==0) continue;
            for(int i=0;i<box.getContainerSize();i++) if(matches(kind,box.getItem(i))) return kind;
        }
        return -1;
    }

    /** 盒盖那一面（朝向的邻格）没有碰撞箱：原版开盒要盖子能弹出来 */
    private static boolean shulkerOpenable(ServerLevel w,BlockPos pos) {
        var state=w.getBlockState(pos);
        if(!state.hasProperty(ShulkerBoxBlock.FACING)) return false;
        BlockPos lid=pos.relative(state.getValue(ShulkerBoxBlock.FACING));
        return w.getBlockState(lid).getCollisionShape(w,lid).isEmpty();
    }

    /**
     * 走过去站哪一格：已经在触及内就是脚下这一格；否则箱子周围（水平 2 格内、上下 1 格）脚、头空着、脚下实心、离箱子格心在触及内的格里离 Bot 最近的；没有为 null
     */
    private static BlockPos standFor(ServerPlayer p,BlockPos box) {
        var center=net.minecraft.world.phys.Vec3.atCenterOf(box);
        double reach=p.blockInteractionRange()-.5;
        if(p.position().distanceToSqr(center)<=reach*reach) return p.blockPosition();
        var w=p.level(); BlockPos best=null; double bestD=Double.POSITIVE_INFINITY;
        for(int dy=-1;dy<=1;dy++) for(int dx=-2;dx<=2;dx++) for(int dz=-2;dz<=2;dz++) {
            if(dx==0&&dz==0) continue;
            BlockPos at=box.offset(dx,dy,dz);
            if(new net.minecraft.world.phys.Vec3(at.getX()+.5,at.getY(),at.getZ()+.5).distanceToSqr(center)>reach*reach) continue;
            double d=p.position().distanceToSqr(at.getX()+.5,at.getY(),at.getZ()+.5);
            if(d>=bestD) continue;
            if(!w.getBlockState(at).getCollisionShape(w,at).isEmpty() || !w.getBlockState(at.above()).getCollisionShape(w,at.above()).isEmpty()
                    || !w.getBlockState(at.below()).isFaceSturdy(w,at.below(),Direction.UP)) continue;
            best=at; bestD=d;
        }
        return best;
    }

    /**
     * 这一趟现成箱子的视图：箱子还在（同一个方块实体类型）、离多远、在不在触及内、准星在不在它上面、它的界面是不是开着；开箱那一下要取的组（takes）。
     * 不放不挖：许可只看能不能开（allowed 恒真）
     */
    private void mapView(Snapshot.RestockView v,ServerPlayer p,ShulkerRestock skill) {
        var w=p.level(); var at=skill.site();
        v.allowed=true; v.available=true;
        if(at==null) {v.mapGone=true;return;}
        BlockPos pos=BlockPos.containing(at.x(),at.y(),at.z());
        var be=w.hasChunkAt(pos) ? w.getBlockEntity(pos) : null;
        if(!(be instanceof EnderChestBlockEntity || be instanceof ShulkerBoxBlockEntity) || mapBlock!=null && be!=mapBlock) {v.mapGone=true;mapBlock=null;return;}
        mapBlock=be; v.ender=v.mapEnder=be instanceof EnderChestBlockEntity;
        var center=net.minecraft.world.phys.Vec3.atCenterOf(pos);
        v.mapSite=at; v.mapDistance=v.boxDistance=p.position().distanceTo(center);
        v.near=p.position().distanceToSqr(center)<=Math.pow(p.blockInteractionRange(),2);
        v.boxAim=new Vec3(center.x,center.y,center.z);
        var hit=Sight.crosshair(p);
        v.canTouch=hit instanceof BlockHitResult block && block.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK && block.getBlockPos().equals(pos);
        if(menuOn(p,be)) {v.menuOwned=true;v.menuId=p.containerMenu.containerId;}
        v.otherMenu=p.containerMenu!=p.inventoryMenu && !v.menuOwned;
        if(!v.otherMenu && v.near) v.takes=v.ender ? enderTakes(p) : boxTakes(p,(ShulkerBoxBlockEntity)be);
        v.containerRoom=v.ender ? enderEmpty(p) : empty((ShulkerBoxBlockEntity)be);
        if(!v.otherMenu && v.near && skill.resource()==ShulkerRestock.STASH) v.deposits=stashSlots(p,v.containerRoom);
    }

    private static int freeSlots(ServerPlayer p) {
        int free=0; for(int i=0;i<36;i++) if(p.getInventory().getItem(i).isEmpty()) free++;
        return free;
    }

    /** 潜影盒（自己放的、地图里现成的）开箱那一下：每个缺的类取盒里第一组；总组数不超过空格数减背包留的 5 格 */
    private static java.util.List<io.github.noncontextual.playerecho.brain.core.InvOp> boxTakes(ServerPlayer p,ShulkerBoxBlockEntity box) {
        int free=freeSlots(p);
        int room=Math.max(1,free-Snapshot.InventoryView.RESERVE), bits=missing(p);
        var ops=new java.util.ArrayList<io.github.noncontextual.playerecho.brain.core.InvOp>();
        for(int kind:SHULKER_KINDS) {
            if(ops.size()>=room) break;
            if((bits>>kind&1)==0) continue;
            for(int i=0;i<box.getContainerSize();i++) if(matches(kind,box.getItem(i))) {ops.add(io.github.noncontextual.playerecho.brain.core.InvOp.takeShulkerResource(kind));break;}
        }
        return java.util.List.copyOf(ops);
    }

    /** 开箱那一下取哪几组：每类从末影箱前往后一组组 shift 点，身上到 kit 数就停（最多多出最后一组）；总组数不超过空格数减背包留的 5 格 */
    private java.util.List<io.github.noncontextual.playerecho.brain.core.InvOp> enderTakes(ServerPlayer p) {
        int[] kit=kitCounts(p); if(kit==null) return java.util.List.of();
        var chest=p.getEnderChestInventory();
        int free=freeSlots(p);
        var ops=new java.util.ArrayList<io.github.noncontextual.playerecho.brain.core.InvOp>();
        int[] stacks=new int[chest.getContainerSize()];
        for(int kind:ENDER_KINDS) {
            for(int i=0;i<stacks.length;i++) stacks[i]=matches(kind,chest.getItem(i)) ? chest.getItem(i).getCount() : 0;
            int n=EnderSupply.takes(count(p,kind),kit[kind],stacks,Math.max(1,free-Snapshot.InventoryView.RESERVE)-ops.size());
            for(int k=0;k<n;k++) ops.add(io.github.noncontextual.playerecho.brain.core.InvOp.takeShulkerResource(kind));
        }
        return java.util.List.copyOf(ops);
    }

    /** 身上（36 格 + 副手）这一类的件数（风弹类把旋风棒按 1 根 = 4 风弹折算，与 WindCraft 闭环） */
    private static int count(ServerPlayer p,int kind) {
        int n=unitCount(kind,p.getOffhandItem());
        for(int i=0;i<36;i++) n+=unitCount(kind,p.getInventory().getItem(i));
        return n;
    }

    private static int unitCount(int kind, ItemStack st) {
        if (!matches(kind, st)) return 0;
        return kind == 5 && st.is(Items.BREEZE_ROD) ? st.getCount() * 4 : st.getCount();
    }

    /** 本兵 kit 里末影箱补的各类件数（{@link #kitCounts(net.minecraft.server.MinecraftServer,String)}）；不是军队兵或 kit 读不到为 null */
    private int[] kitCounts(ServerPlayer p) {
        var unit=BotUnit.directory.player(p); if(unit==null) return null;
        String id=unit.equipment.kit(p);
        if(id==null) return null;
        if(id.equals(kitId)) return kitCounts;
        kitId=id;
        return kitCounts=kitCounts(p.level().getServer(),id,SoldierEquipment.kitItems(p.level().getServer(),id,unit.spec,unit.spec.placement().partition()));
    }

    /** 同上，主包按给定内容算（带模板 addItems 的首领，{@link SoldierEquipment#kitItems}） */
    public static int[] kitCounts(net.minecraft.server.MinecraftServer server,String id,java.util.List<net.minecraft.world.item.ItemStack> items) {
        if(items==null) return null;
        int[] counts=new int[KINDS]; var ender=Kits.enderSupply(server,id);
        for(int kind:ENDER_KINDS) {
            for(int i=0;i<items.size();i++) if((i<36||i==40) && matches(kind,items.get(i))) counts[kind]+=items.get(i).getCount();
            for(var st:ender) if(matches(kind,st)) counts[kind]+=st.getCount();
        }
        if (Kits.imported(id)) {
            var importedEnder = Kits.builtinEnder(server, id);
            if (importedEnder != null) for (var stack : importedEnder)
                if (matches(EnderSupply.RESERVE_BOX, stack)) counts[EnderSupply.RESERVE_BOX] += stack.getCount();
        }
        return counts;
    }

    /** 自己末影箱的空格数（服务端内存，不读世界） */
    static int enderEmpty(ServerPlayer p) {
        var chest=p.getEnderChestInventory(); int n=0;
        for(int i=0;i<chest.getContainerSize();i++) if(chest.getItem(i).isEmpty()) n++;
        return n;
    }

    static int empty(ShulkerBoxBlockEntity box) {
        int n=0; for(int i=0;i<box.getContainerSize();i++) if(box.getItem(i).isEmpty()) n++;
        return n;
    }

    /** 现成箱子表里 16 格内有末影箱（SA1210 §4 能不能存；只在扫描 tick 查） */
    private static boolean enderNear(ServerPlayer p) {
        ServerLevel w=p.level();
        for(BlockPos pos:MapSupplies.near(w,p.position(),MapSupplies.RANGE)) if(w.getBlockEntity(pos) instanceof EnderChestBlockEntity) return true;
        return false;
    }

    /** 本兵续隐身（习惯 invisibility.renew）：长效隐身喷溅不存 */
    private static boolean keepsInvisibility(ServerPlayer p) {
        var unit=BotUnit.directory.player(p);
        return unit!=null && unit.habits.profile().required("invisibility.renew")>0;
    }

    /**
     * SA1210 §4：要不要走一趟存放——能存、背包空格 ≤ supply.stashBelow、身上有多出 kit 数的组
     */
    private boolean stashDue(ServerPlayer p) {
        if(!stashable) return false;
        var unit=BotUnit.directory.player(p);
        double below=unit==null ? io.github.noncontextual.playerecho.brain.core.HabitNumbers.builtInDefault("supply.stashBelow") : unit.habits.profile().required("supply.stashBelow");
        int free=freeSlots(p);
        return free<=below && !stashSlots(p,1).isEmpty();
    }

    /**
     * 存放一趟要存的背包格（9–35，快捷栏不动）：末影箱补的各类里身上多于 kit 数的部分，整组存、存完不低于 kit 数；
     * 续隐身的兵不存长效隐身喷溅；最多 limit 组
     */
    java.util.List<Integer> stashSlots(ServerPlayer p,int limit) {
        int[] kit=kitCounts(p); if(kit==null || limit<=0) return java.util.List.of();
        boolean keep=keepsInvisibility(p);
        var out=new java.util.ArrayList<Integer>();
        for(int kind:ENDER_KINDS) {
            int have=count(p,kind);
            for(int i=9;i<36 && out.size()<limit;i++) {
                var st=p.getInventory().getItem(i);
                if(!matches(kind,st) || keep && io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.longInvisibility(st) || out.contains(i)) continue;
                int n=unitCount(kind,st);
                if(have-n<kit[kind]) continue;
                out.add(i); have-=n;
            }
        }
        return java.util.List.copyOf(out);
    }

    /** SA1210 §1 调试：补给界面开着前后背包按物品 id 的件数差（restock 类别开着才记） */
    private java.util.Map<String,Integer> seen;

    private void moved(ServerPlayer p,ShulkerRestock skill) {
        var d=ShulkerRestock.debug;
        if(d==null || skill==null) {seen=null;return;}
        boolean open=p.containerMenu instanceof ShulkerBoxMenu || p.containerMenu instanceof ChestMenu;
        if(open && seen==null) seen=tally(p);
        else if(!open && seen!=null) {
            var now=tally(p); var took=new java.util.TreeMap<String,Integer>(); var stored=new java.util.TreeMap<String,Integer>();
            var keys=new java.util.TreeSet<String>(seen.keySet()); keys.addAll(now.keySet());
            for(String k:keys) {int dn=now.getOrDefault(k,0)-seen.getOrDefault(k,0); if(dn>0) took.put(k,dn); else if(dn<0) stored.put(k,-dn);}
            d.accept(p.getName().getString()+" moved resource="+skill.resource()+" took="+took+" stored="+stored);
            seen=null;
        }
    }

    private static java.util.Map<String,Integer> tally(ServerPlayer p) {
        var out=new java.util.HashMap<String,Integer>();
        for(int i=0;i<36;i++) {var st=p.getInventory().getItem(i); if(!st.isEmpty()) out.merge(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(st.getItem()).getPath(),st.getCount(),Integer::sum);}
        return out;
    }

    /** 去掉方块实体上的补给标记（SA1210 §3） */
    static void unmark(net.minecraft.world.level.block.entity.BlockEntity be) {
        var data=be.components().get(DataComponents.CUSTOM_DATA);
        if(SupplyMarks.marker(data)==null) return;
        var rest=be.components().filter(t->t!=DataComponents.CUSTOM_DATA);
        var kept=SupplyMarks.without(data);
        if(kept!=null) rest=net.minecraft.core.component.DataComponentMap.builder().addAll(rest).set(DataComponents.CUSTOM_DATA,kept).build();
        be.setComponents(rest); be.setChanged();
    }

    /** 带精准采集的镐所在格（36 格），没有为 −1 */
    public static int silkPick(ServerPlayer p) {
        for(int i=0;i<36;i++) {var st=p.getInventory().getItem(i);if(st.is(net.minecraft.tags.ItemTags.PICKAXES) && silk(p,st)) return i;}
        return -1;
    }

    private static boolean silk(ServerPlayer p,ItemStack st) {
        return net.minecraft.world.item.enchantment.EnchantmentHelper.getItemEnchantmentLevel(p.level().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
                .getOrThrow(net.minecraft.world.item.enchantment.Enchantments.SILK_TOUCH),st)>0;
    }

    /**
     * 敲盒用哪一格（M5-S，11-05 实机 Wraith 没拿镐敲不掉盒子）：快捷栏里挖完最快的一格（同耗时不换，留在选中的格）；主背包里有算上取物开销
     * （inv.fetchTicks，同 MiningInput.selectTool）还更快的，报它那一格，由技能用取物原子换进来（目标格 LoadoutPlan.target）。
     * 长矛不用（按左键是戳不是挖）。在用的格告诉 HostFetch（是寻路取来的工具就推迟换回，同寻路挖掘）
     */
    private static void tools(Snapshot.RestockView v,ServerPlayer p,net.minecraft.world.level.block.state.BlockState state,long now,boolean ender) {
        var inv=p.getInventory();
        // 末影箱只用带精准采集的镐敲：别的工具敲掉只掉黑曜石，末影箱就没了
        java.util.function.IntToDoubleFunction progress=i->inv.getItem(i).has(DataComponents.PIERCING_WEAPON) || ender && !silk(p,inv.getItem(i)) ? 0 : ItemCaps.digSpeed(p,inv.getItem(i),state);
        v.tool=io.github.noncontextual.playerecho.brain.control.nav.MiningChoice.best(inv.getSelectedSlot(),9,0,progress).slot();
        var all=io.github.noncontextual.playerecho.brain.control.nav.MiningChoice.best(v.tool,36,HostFetch.fetchTicks(p),progress);
        if(all.slot()>=9) v.toolFrom=all.slot();
        if(v.tool>=0) HostFetch.of(p).mined(v.tool,now);
    }

    private static final net.minecraft.world.entity.EquipmentSlot[] ARMOR={net.minecraft.world.entity.EquipmentSlot.HEAD,net.minecraft.world.entity.EquipmentSlot.CHEST,net.minecraft.world.entity.EquipmentSlot.LEGS,net.minecraft.world.entity.EquipmentSlot.FEET};

    /** 修甲有活干：穿着的某件带经验修补的护甲耐久比例 ≤ mendRepair.stopAbove（与 MendRepair 修到哪停同一个数；口径同 ItemFacts.mend） */
    public static boolean mendingWanted(ServerPlayer p) {
        double stop=io.github.noncontextual.playerecho.brain.skill.sustain.MendRepair.Params.of(
                io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().skill("mendRepair").json).stopAbove();
        for(var slot:ARMOR) {
            ItemStack st=p.getItemBySlot(slot);
            if(st.isEmpty()||!st.isDamageableItem()||st.getMaxDamage()<=0) continue;
            if(!net.minecraft.world.item.enchantment.EnchantmentHelper.has(st,net.minecraft.world.item.enchantment.EnchantmentEffectComponents.REPAIR_WITH_XP)) continue;
            if(1.0-(double)st.getDamageValue()/st.getMaxDamage()<=stop) return true;
        }
        return false;
    }

    static boolean hasGlider(ServerPlayer p) {
        if(ItemCaps.glider(p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST))) return true;
        for(int i=0;i<36;i++) if(ItemCaps.glider(p.getInventory().getItem(i))) return true;
        return false;
    }

    /** 本兵要留在主包的长效隐身件数：续隐身 = 习惯 supply.invisKeep，否则 0 */
    private static boolean loose(ServerPlayer p,int kind) {
        for(int i=0;i<36;i++) if(matches(kind,p.getInventory().getItem(i))) return true;
        return false;
    }

    private static int destination(ServerPlayer p) {
        for(int i=0;i<9;i++) if(p.getInventory().getItem(i).isEmpty()) return i;
        int flex=HostFetch.of(p).flexSlot(); return flex>=0 ? flex : NullKits.BLOCK_SLOT;
    }

    /** 本兵的原子失败记忆（与 Brain 的 SkillContext.fails 同一份）；不是军队兵为 null */
    private static io.github.noncontextual.playerecho.brain.core.AtomFailMemory fails(ServerPlayer p) {
        var unit=BotUnit.directory.player(p); return unit==null ? null : unit.atomFails;
    }

    /**
     * H3：失败站点（AtomFailMemory RESTOCK_SITE，键不分维度）到期前跳过。放盒格按 ShulkerRestock.pickSite：先挑别的玩家捡不到掉落的格
     * （11-06：盒子放在首领脚边，敲掉后首领先捡走 = 补给丢失），隔一格的候选还要看得见支撑面（准星能落在上面）
     */
    private static BlockPos site(ServerPlayer p,io.github.noncontextual.playerecho.brain.core.AtomFailMemory fails,long now) {
        var world=p.level(); var feet=p.blockPosition();
        var others=world.getPlayers(o->o!=p && !o.isSpectator() && o.isAlive() && o.distanceToSqr(p)<64);
        int[][] offsets=ShulkerRestock.SITE_OFFSETS;
        int pick=ShulkerRestock.pickSite(i->{
            BlockPos at=feet.offset(offsets[i][0],0,offsets[i][1]);
            if(ShulkerRestock.siteFailed(fails,new Vec3(at.getX(),at.getY(),at.getZ()),now)) return false;
            if(!world.hasChunkAt(at) || !world.getWorldBorder().isWithinBounds(at) || !world.isEmptyBlock(at) || !world.isEmptyBlock(at.above())
                    || !world.getBlockState(at.below()).isFaceSturdy(world,at.below(),Direction.UP)) return false;
            AABB body=new AABB(at).expandTowards(0,.5,0);
            if(p.getBoundingBox().intersects(body) || !world.getEntities(p,body).isEmpty() || !world.noCollision(p,body)) return false;
            return i<8 || sees(p,at);
        },i->{
            BlockPos at=feet.offset(offsets[i][0],0,offsets[i][1]);
            for(var o:others) if(ShulkerRestock.otherCanPick(at.getX(),at.getY(),at.getZ(),o.getX(),o.getY(),o.getZ())) return true;
            return false;
        });
        return pick<0 ? null : feet.offset(offsets[pick][0],0,offsets[pick][1]);
    }

    /** 从眼睛看支撑方块顶面中心，第一下碰到的就是它的顶面（PLACE 的准星判据 canPlace 同一条） */
    private static boolean sees(ServerPlayer p,BlockPos at) {
        var to=new net.minecraft.world.phys.Vec3(at.getX()+.5,at.getY()-.01,at.getZ()+.5);
        var hit=p.level().clip(new net.minecraft.world.level.ClipContext(p.getEyePosition(),to,net.minecraft.world.level.ClipContext.Block.OUTLINE,net.minecraft.world.level.ClipContext.Fluid.NONE,p));
        return hit.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK && hit.getBlockPos().equals(at.below()) && hit.getDirection()==Direction.UP
                && p.getEyePosition().distanceToSqr(hit.getLocation())<=Math.pow(p.blockInteractionRange(),2);
    }
}
