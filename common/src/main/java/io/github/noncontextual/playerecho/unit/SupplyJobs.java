package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.world.SupplyMarks;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.bot.Bots;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock;
import com.google.gson.JsonObject;
import com.google.gson.JsonElement;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import java.util.*;

/** Durable intent and identity only. Actual supplies stay in native inventory, block and item data. */
public final class SupplyJobs {
    static final String KEY="supplyJobs", LIFE="playerecho.supplyLife.";
    private static final Map<UUID,Preparation> PREPARING=new LinkedHashMap<>();
    private static final Map<String,Completion> FINISHING=new LinkedHashMap<>();
    private static final Map<String,Long> COMPLETED=new HashMap<>();
    private static final Map<UUID,Long> RESUME_AFTER=new HashMap<>();
    private static long retryAt;
    @FunctionalInterface
    public interface IdentityValidator {
        boolean valid(int squad);
    }

    private static IdentityValidator identity;

    public static void wireIdentity(IdentityValidator validator) {
        identity = validator;
    }

    private SupplyJobs() {}

    /** state: active / retired (life ended) / abandoned (this one trip given up, first_principles_1104 S2-5); only active is restored, resumed or polled. */
    public record Task(String id,String actor,String life,String world,BlockPos site,Vec3 approach,int source,int destination,int resource,JsonObject raw,UnitSpec spec) {
        public boolean active() { return "active".equals(text(raw,"state")); }
    }
    private static final com.google.gson.Gson CODEC = new com.google.gson.Gson();
    static final Set<String> STATES=Set.of("active","retired","abandoned");
    private record Preparation(ServerPlayer player,BotUnit unit,ShulkerRestock skill,int generation,ItemStack original,Task task) {}
    private record Completion(ServerPlayer player,Task task) {}

    public static String text(JsonObject o,String key) {
        var v=o.get(key); return v!=null && v.isJsonPrimitive() && v.getAsJsonPrimitive().isString()?v.getAsString():"";
    }
    private static boolean integer(JsonObject o,String key,long min,long max) {
        var v=o.get(key); if(v==null || !v.isJsonPrimitive() || !v.getAsJsonPrimitive().isNumber()) return false;
        var n=v.getAsBigDecimal(); return n.compareTo(java.math.BigDecimal.valueOf(min))>=0 && n.compareTo(java.math.BigDecimal.valueOf(max))<=0 && n.stripTrailingZeros().scale()<=0;
    }
    public static Task parse(String id,String actor,String life,JsonObject o,IdentityValidator validator) {
        try {
            Task task = validatedTask(id,actor,life,o,validator);
            if (task == null) ModLog.dataFailure(taskPath(actor,life,id),new IllegalArgumentException("Invalid supply job"));
            return task;
        } catch (RuntimeException invalid) {
            ModLog.dataFailure(taskPath(actor,life,id),invalid);
            return null;
        }
    }
    private static String taskPath(String actor,String life,String id) {
        return KEY + "." + actor + "." + life + "." + id;
    }
    private static Task validatedTask(String id,String actor,String life,JsonObject o,IdentityValidator validator) {
        if(!SupplyMarks.uuid(id)||!SupplyMarks.uuid(actor)||!SupplyMarks.uuid(life)||!id.equals(text(o,"id"))||!actor.equals(text(o,"actor"))||!life.equals(text(o,"life"))
                || !STATES.contains(text(o,"state")) || net.minecraft.resources.Identifier.tryParse(text(o,"world"))==null
                || !integer(o,"x",-30000000,30000000)||!integer(o,"y",-2048,2048)||!integer(o,"z",-30000000,30000000)
                || !integer(o,"source",0,35)||!integer(o,"destination",0,8)||!integer(o,"resource",0,Integer.SIZE-1)
                || !ShulkerRestock.knownResource(o.get("resource").getAsInt())
                || !integer(o,"born",Long.MIN_VALUE,Long.MAX_VALUE)||!integer(o,"seed",Long.MIN_VALUE,Long.MAX_VALUE)
                || !integer(o,"squad",0,Integer.MAX_VALUE)) return null;
        if (!(o.get("spec") instanceof JsonObject spec)
                || "active".equals(text(o,"state")) && text(o,"resolved").isEmpty() && !(o.get("resolved") instanceof JsonObject tree && tree.has("tier"))
                || !(o.get("origin") instanceof JsonObject origin) || text(origin, "faction").isBlank()
                || text(o, "army").isBlank() || text(spec, "name").isBlank() || text(spec, "profile").isBlank() || text(spec, "kit").isBlank()
                || !(spec.get("habits") instanceof JsonObject habits)) return null;
        if (!validator.valid(o.get("squad").getAsInt())) return null;
        if(net.minecraft.resources.Identifier.tryParse(text(o,"item"))==null) return null;
        String owner=text(o,"owner"); if(!owner.isEmpty()&&!SupplyMarks.uuid(owner)) return null;
        for(String key:List.of("ax","ay","az")) if(!o.has(key)||!o.get(key).isJsonPrimitive()||!o.get(key).getAsJsonPrimitive().isNumber()) return null;
        double ax=o.get("ax").getAsDouble(),ay=o.get("ay").getAsDouble(),az=o.get("az").getAsDouble();
        if(!Double.isFinite(ax)||!Double.isFinite(ay)||!Double.isFinite(az)||Math.abs(ax)>30000000||Math.abs(az)>30000000||Math.abs(ay)>2048) return null;
        // 习惯值 = 数（数值习惯）或字符串（类别习惯，如 heal.jump = "false"，UnitSpec）；BF1210：只认数时带类别习惯的人物（LettuceK）补给记录永远读不回
        for(var entry:habits.entrySet()) if(!(entry.getValue() instanceof com.google.gson.JsonPrimitive v)||!(v.isString()||v.isNumber()&&Double.isFinite(v.getAsDouble()))) return null;
        if(spec.has("proficiency")&&text(spec,"proficiency").isBlank()) return null;
        if(spec.has("prefs")&&!(spec.get("prefs") instanceof JsonObject prefs&&prefs.entrySet().stream().allMatch(e->e.getValue() instanceof com.google.gson.JsonPrimitive v&&v.isNumber()&&Double.isFinite(v.getAsDouble())&&v.getAsDouble()>=0))) return null;
        return new Task(id,actor,life,text(o,"world"),new BlockPos(o.get("x").getAsInt(),o.get("y").getAsInt(),o.get("z").getAsInt()),new Vec3(ax,ay,az),o.get("source").getAsInt(),o.get("destination").getAsInt(),o.get("resource").getAsInt(),o,decodeSpec(spec));
    }
    /** 习惯树与装备存成一段文字：存档每次整份复制，字符串只复制引用。旧存档里是对象 */
    public static JsonObject tree(JsonObject o,String key) {
        var v=o.get(key);
        if(v instanceof JsonObject object) return object;
        return text(o,key).isEmpty()?null:com.google.gson.JsonParser.parseString(text(o,key)).getAsJsonObject();
    }
    private static JsonObject child(JsonObject parent,String key,boolean create,String actor) {
        var value=parent.get(key);
        if(value instanceof JsonObject object) return object;
        if (value != null) {
            String path = actor != null ? KEY + "." + actor + "." + key : key.equals(KEY) ? KEY : KEY + "." + key;
            ModLog.dataFailure(path,new IllegalArgumentException("Expected supply job object"));
            return null;
        }
        if (!create) return null;
        var object=new JsonObject(); parent.add(key,object); return object;
    }
    private static JsonObject tasks(String actor,String life,boolean create) {
        var root=child(WorldState.root(),KEY,create,null); if(root==null) return null;
        var owner=child(root,actor,create,null); return owner==null?null:child(owner,life,create,actor);
    }
    private static Task readTask(String actor,String life,String id,JsonElement value) {
        if (value instanceof JsonObject object) return parse(id,actor,life,object,identity);
        if (value != null) ModLog.dataFailure(taskPath(actor,life,id),
                new IllegalArgumentException("Expected supply job object"));
        return null;
    }
    public static Task get(String actor,String life,String id) {
        var list=tasks(actor,life,false); return list!=null?readTask(actor,life,id,list.get(id)):null;
    }
    public static List<Task> tasks(String actor,String life) {
        var list=tasks(actor,life,false); if(list==null) return List.of();
        var result=new ArrayList<Task>();
        for(var entry:list.entrySet()) {var task=readTask(actor,life,entry.getKey(),entry.getValue());if(task!=null) result.add(task);}
        return result;
    }
    /** 还要做的记录；每名兵每 tick 问一次，作废的不解析 */
    static List<Task> activeTasks(String actor,String life) {
        var list=tasks(actor,life,false); if(list==null) return List.of();
        var result=new ArrayList<Task>();
        for(var entry:list.entrySet()) if(entry.getValue() instanceof JsonObject o&&"active".equals(text(o,"state"))) {
            var task=readTask(actor,life,entry.getKey(),o);if(task!=null) result.add(task);
        }
        return result;
    }
    public static boolean matches(CustomData data,Task task) {
        var marker=SupplyMarks.marker(data); return marker!=null&&marker.id().equals(task.id())&&marker.actor().equals(task.actor())&&marker.life().equals(task.life());
    }
    public static boolean matches(ItemStack stack,Task task) {return SupplyMarks.carrier(stack)&&matches(stack.get(DataComponents.CUSTOM_DATA),task);}
    /** 放下的潜影盒或末影箱（末影箱补给，restock_gates_auto_1115 §一）：方块对得上记录里的物品、方块实体带着本趟标记 */
    public static boolean matches(net.minecraft.world.level.block.entity.BlockEntity box,Task task) {
        return (box instanceof net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity || box instanceof net.minecraft.world.level.block.entity.EnderChestBlockEntity)
                && net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(box.getBlockState().getBlock().asItem()).toString().equals(text(task.raw(),"item"))&&matches(box.components().get(DataComponents.CUSTOM_DATA),task);
    }
    static boolean ender(Task task) {return "minecraft:ender_chest".equals(text(task.raw(),"item"));}
    /**
     * 补给物本身回到了背包：潜影盒 = 身上有一格带本趟标记；末影箱一组好几个、整组都带标记，放下一个后剩下的还在身上，
     * 要按件数等于开始时那一组（count）才算挖回来了
     */
    static boolean back(ServerPlayer player,Task task) {
        int slots=0,count=0;
        for(int i=0;i<36;i++) {var item=player.getInventory().getItem(i);if(matches(item,task)) {slots++;count+=item.getCount();}}
        if(!ender(task)) return slots>0;
        var want=task.raw().get("count");
        return slots==1&&want!=null&&want.isJsonPrimitive()&&want.getAsJsonPrimitive().isNumber()&&count==want.getAsInt();
    }
    static boolean dropped(ServerPlayer player,Task task) {
        return !player.level().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,new net.minecraft.world.phys.AABB(task.site()).inflate(4),it->matches(it.getItem(),task)).isEmpty();
    }
    public static String bodyLife(ServerPlayer player) {
        return player.getTags().stream().filter(t->t.startsWith(LIFE)).map(t->t.substring(LIFE.length())).filter(SupplyMarks::uuid).findFirst().orElse("");
    }
    private static void bodyLife(ServerPlayer player,String life) {
        for(String tag:List.copyOf(player.getTags())) if(tag.startsWith(LIFE)) player.removeTag(tag);
        if(!life.isEmpty()) player.addTag(LIFE+life);
    }
    static Task prepare(ServerPlayer player,ShulkerRestock skill,ItemStack original) {
        var unit=BotUnit.directory.player(player); if(unit==null) return null;
        var current=player.getInventory().getItem(skill.destination()); var marker=SupplyMarks.marker(current);
        if(marker!=null) {var task=get(marker.actor(),marker.life(),marker.id()); return task!=null&&task.active()&&task.actor().equals(player.getStringUUID())&&task.life().equals(unit.incarnation)?task:null;}
        if(PREPARING.containsKey(player.getUUID())||SupplyMarks.marked(current)||!ItemStack.matches(current,original)) return null;
        var root=WorldState.root();
        if(root.has(KEY)&&child(root,KEY,false,null)==null) return null;
        var cp=skill.checkpoint(); var site=BlockPos.containing(cp.site().x(),cp.site().y(),cp.site().z());
        var o=new JsonObject(); String id=UUID.randomUUID().toString(),actor=player.getStringUUID(),life=unit.incarnation;
        o.addProperty("id",id);o.addProperty("actor",actor);o.addProperty("life",life);o.addProperty("state","active");o.addProperty("world",WorldScope.id(player));
        o.addProperty("x",site.getX());o.addProperty("y",site.getY());o.addProperty("z",site.getZ());
        o.addProperty("ax",cp.approach().x());o.addProperty("ay",cp.approach().y());o.addProperty("az",cp.approach().z());
        o.addProperty("source",cp.source());o.addProperty("destination",cp.destination());o.addProperty("resource",cp.resource());
        o.addProperty("item",net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(original.getItem()).toString());
        o.addProperty("count",original.getCount());
        identity(o,unit,player.getName().getString().toLowerCase(Locale.ROOT));
        var gear = unit.equipment.loadout();
        if (gear != null) o.addProperty("loadout", gear.save(player.level().getServer()).toString());
        var task=parse(id,actor,life,o,identity); if(task!=null) PREPARING.put(player.getUUID(),new Preparation(player,unit,skill,skill.generation(),original.copy(),task));
        return null;
    }
    /** 重建这名兵要用的身份：兵种、召唤者、出生 tick、种子、军队、编队、人物规格。军队写进记录，恢复时不按召唤者再算（design/army_model.md §4.4） */
    public static void identity(JsonObject o,BotUnit unit,String name) {
        o.addProperty("owner",unit.owner==null?"":unit.owner.toString());o.addProperty("born",unit.bornTick);o.addProperty("seed",unit.seedEpoch);
        o.addProperty("army",unit.faction());writeOrigin(o,unit.origin);
        o.addProperty("squad",unit.standalone()?0:BotUnit.directory.squad(unit,name));
        o.add("spec", specJson(unit.spec));
        o.addProperty("resolved", unit.habits.profile().habitTree().toString());
    }
    public static JsonObject specJson(UnitSpec s) {
        var spec = CODEC.toJsonTree(s).getAsJsonObject();
        if (s.prefs().isEmpty()) spec.remove("prefs");
        return spec;
    }

    static void finish(ServerPlayer player,Task task) {FINISHING.putIfAbsent(task.id(),new Completion(player,task));}
    static boolean completed(String id) {return COMPLETED.remove(id)!=null;}
    // RETREAT1212
    public static void dropTrips(ServerPlayer player, String life) {
        PREPARING.remove(player.getUUID());
        for(var task:tasks(player.getStringUUID(),life)) if(task.active()) abandon(task,"stage");
    }
    private static List<ItemStack> carried(ServerPlayer player,Task task) {
        var result=new ArrayList<ItemStack>(); for(int i=0;i<36;i++) {var item=player.getInventory().getItem(i);if(matches(item,task)) result.add(item);} return result;
    }
    private static boolean canComplete(ServerPlayer player,Task task) {
        var world=player.level();
        if(!WorldScope.id(world).equals(task.world())||!world.hasChunkAt(task.site())) return false;
        var box=world.getBlockEntity(task.site());
        return !(box!=null && matches(box,task))&&carried(player,task).size()==1&&back(player,task);
    }
    public static void flush(MinecraftServer server) {
        COMPLETED.entrySet().removeIf(e->server.getTickCount()-e.getValue()>200);
        if(server.getTickCount()<retryAt || PREPARING.isEmpty()&&FINISHING.isEmpty()) return;
        PREPARING.entrySet().removeIf(e->{var p=e.getValue();return server.getPlayerList().getPlayer(e.getKey())!=p.player()||BotUnit.directory.player(p.player())!=p.unit()||p.skill().generation()!=p.generation()||p.skill().phase()!=4||!ItemStack.matches(p.player().getInventory().getItem(p.task().destination()),p.original())||!WorldScope.id(p.player()).equals(p.task().world());});
        FINISHING.entrySet().removeIf(e->{var f=e.getValue();var task=get(f.task().actor(),f.task().life(),f.task().id());return task==null||!task.active()||!f.player().isAlive()||!bodyLife(f.player()).equals(task.life())||!canComplete(f.player(),task);});
        if(PREPARING.isEmpty()&&FINISHING.isEmpty()) return;
        if(!WorldState.saveSoon()) {retryAt=server.getTickCount()+20;return;}
        var ready=new ArrayList<Preparation>();var done=new ArrayList<Completion>();
        for(var pending:PREPARING.values()) {var list=tasks(pending.task().actor(),pending.task().life(),true);if(list!=null&&!list.has(pending.task().id())) {list.add(pending.task().id(),pending.task().raw());ready.add(pending);}}
        for(var pending:FINISHING.values()) {var list=tasks(pending.task().actor(),pending.task().life(),false);if(list!=null&&list.has(pending.task().id())) {list.remove(pending.task().id());done.add(pending);}}
        if(ready.isEmpty()&&done.isEmpty()) return;
        for(var pending:ready) {SupplyMarks.tag(pending.player().getInventory().getItem(pending.task().destination()),pending.task().id(),pending.task().actor(),pending.task().life());bodyLife(pending.player(),pending.task().life());pending.player().inventoryMenu.broadcastChanges();PREPARING.remove(pending.player().getUUID());}
        for(var pending:done) {for(var stack:carried(pending.player(),pending.task())) {var clean=SupplyMarks.clean(stack);var data=clean.get(DataComponents.CUSTOM_DATA);if(data==null)stack.remove(DataComponents.CUSTOM_DATA);else stack.set(DataComponents.CUSTOM_DATA,data);}pending.player().inventoryMenu.broadcastChanges();COMPLETED.put(pending.task().id(),(long)server.getTickCount());FINISHING.remove(pending.task().id());}
    }
    /** 习惯树和装备只在续做时用，一条约 150 KB；不再 active 的记录只留下认盒子要的身份 */
    private static void slim(JsonObject o) {
        o.remove("resolved");
        o.remove("loadout");
    }
    /** 读档时：旧存档里不再 active 的记录补瘦身，空的一生与空的兵删掉 */
    public static void compact() {
        if(!(WorldState.root().get(KEY) instanceof JsonObject all)) return;
        for(var actor:all.entrySet()) if(actor.getValue() instanceof JsonObject lives) {
            for(var life:lives.entrySet()) if(life.getValue() instanceof JsonObject list)
                for(var job:list.entrySet()) if(job.getValue() instanceof JsonObject o && !"active".equals(text(o,"state"))) slim(o);
            lives.entrySet().removeIf(life->life.getValue() instanceof JsonObject list && list.isEmpty());
        }
        all.entrySet().removeIf(actor->actor.getValue() instanceof JsonObject lives && lives.isEmpty());
    }
    public static void retire(ServerPlayer player) {
        String life=bodyLife(player); PREPARING.remove(player.getUUID());
        if(life.isEmpty()) return;
        BotInput.remove(player.getUUID());
        boolean changed=false; for(var task:tasks(player.getStringUUID(),life)) if(task.active()) {task.raw().addProperty("state","retired");slim(task.raw());changed=true;FINISHING.remove(task.id());}
        if(player.containerMenu!=player.inventoryMenu) for(var task:tasks(player.getStringUUID(),life)) {
            var world=player.level();
            if(!WorldScope.id(world).equals(task.world())||!world.hasChunkAt(task.site())) continue;
            var open=world.getBlockEntity(task.site());
            if(open!=null&&matches(open,task)&&ShulkerProbe.menuOn(player,open)){player.closeContainer();break;}
        }
        bodyLife(player,""); if(changed) WorldState.saveSoon();
    }
    /**
     * Give up one trip only (S2-5): mark this record abandoned with its reason. Unlike retire it keeps the body's life tag, other jobs
     * and BotInput; the placed box keeps its identity, so foreign-lookalike rejection and orphan rules treat it like any non-active job.
     */
    public static void writeOrigin(JsonObject o,Origin origin) {var born=new JsonObject();born.addProperty("faction",origin.faction());o.add("origin",born);}
    static boolean abandon(Task task,String reason) {
        var current=get(task.actor(),task.life(),task.id());
        if(current==null || !current.active()) return false;
        current.raw().addProperty("state","abandoned"); current.raw().addProperty("reason",reason);
        slim(current.raw());
        FINISHING.remove(task.id());
        WorldState.saveSoon();
        return true;
    }
    public static void resumeOnline(MinecraftServer server, java.util.function.Predicate<String> pending,
                             java.util.function.BiConsumer<ServerPlayer, Task> resume) {
        for(var player:server.getPlayerList().getPlayers()) {
            if(player.tickCount<2||!player.isAlive()||player.isRemoved()||!Bots.serverSide(player)||BotUnit.directory.player(player)!=null||pending.test(player.getName().getString())) continue;
            String life=bodyLife(player); if(life.isEmpty()) continue;
            cleanOrphans(player,life);
            if(server.getTickCount()<RESUME_AFTER.getOrDefault(player.getUUID(),0L)) continue;
            var jobs=tasks(player.getStringUUID(),life);var task=jobs.stream().filter(Task::active).findFirst().orElse(null);
            if(task!=null) {RESUME_AFTER.put(player.getUUID(),(long)server.getTickCount()+200);resume.accept(player,task);}
        }
    }
    private static boolean absent(SupplyMarks.Marker marker) {
        var current=WorldState.root().get(KEY);
        for(String key:List.of(marker.actor(),marker.life(),marker.id())) {
            if(current==null) return true;
            if(!(current instanceof JsonObject object)) return false;
            current=object.get(key);
        }
        return current==null;
    }
    private static void cleanOrphans(ServerPlayer player,String life) {
        Map<String,Integer> counts=new HashMap<>();
        for(int slot=0;slot<36;slot++) {var stack=player.getInventory().getItem(slot);var marker=SupplyMarks.marker(stack);if(marker!=null)counts.merge(marker.id(),stack.getCount(),Integer::sum);}
        for(int slot=0;slot<36;slot++) {
            var stack=player.getInventory().getItem(slot);var marker=SupplyMarks.marker(stack);
            if(marker!=null&&marker.actor().equals(player.getStringUUID())&&marker.life().equals(life)&&counts.get(marker.id())==1&&absent(marker)) {
                var data=SupplyMarks.clean(stack).get(DataComponents.CUSTOM_DATA);if(data==null)stack.remove(DataComponents.CUSTOM_DATA);else stack.set(DataComponents.CUSTOM_DATA,data);
            }
        }
    }
    private record Seat(JsonObject placement) {}

    private static UnitSpec decodeSpec(JsonObject o) {
        var stored = CODEC.fromJson(o, Seat.class).placement();
        if (stored == null || !(stored.get("reserve") instanceof com.google.gson.JsonPrimitive reserve) || !reserve.isBoolean()
                || !(stored.get("standalone") instanceof com.google.gson.JsonPrimitive solo) || !solo.isBoolean())
            throw new IllegalArgumentException("invalid unit placement");
        return CODEC.fromJson(o, UnitSpec.class);
    }

    public static void clearRuntime() {PREPARING.clear();FINISHING.clear();COMPLETED.clear();RESUME_AFTER.clear();retryAt=0;}
}
