package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.SupplyJobs;
import io.github.noncontextual.playerecho.world.SupplyMarks;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;

/** Read-only, test-only box identity trail. No calls mutate inventories, chunks or the task journal. */
final class FlightSupplyBoxObservation {
    private FlightSupplyBoxObservation() {}
    private static void item(JsonArray list,String location,ItemStack stack) {
        if(!SupplyMarks.box(stack))return;
        var row=new JsonObject();row.addProperty("at",location);row.addProperty("item",stack.getItem().toString());
        row.addProperty("count",stack.getCount());row.addProperty("name",stack.getHoverName().getString());
        row.addProperty("components",stack.getComponents().toString());list.add(row);
    }
    static String describe(ServerPlayer actor,BlockPos site,String life) {
        var result=new JsonObject();var boxes=new JsonArray();
        for(int i=0;i<36;i++)item(boxes,"actor.inventory."+i,actor.getInventory().getItem(i));
        for(var slot:EquipmentSlot.values())item(boxes,"actor.equipment."+slot,actor.getItemBySlot(slot));
        item(boxes,"actor.cursor",actor.containerMenu.getCarried());result.add("boxes",boxes);
        var tasks=new JsonArray();for(var task:SupplyJobs.tasks(actor.getStringUUID(),life))tasks.add(task.raw().deepCopy());result.add("tasks",tasks);
        var world=actor.level();var drops=new JsonArray();
        AABB region=site==null?actor.getBoundingBox().inflate(16):new AABB(site).inflate(16);
        for(var entity:world.getEntitiesOfClass(ItemEntity.class,region,it->SupplyMarks.box(it.getItem()))) {
            var row=new JsonObject();row.addProperty("uuid",entity.getStringUUID());row.addProperty("pos",entity.position().toString());
            row.addProperty("stack",entity.getItem().toString());row.addProperty("components",entity.getItem().getComponents().toString());drops.add(row);
        }
        result.add("dropped",drops);
        var others=new JsonArray();
        for(var player:world.getServer().getPlayerList().getPlayers()) {
            if(player==actor||player.level()!=world||!region.intersects(player.getBoundingBox()))continue;
            for(int i=0;i<36;i++)item(others,player.getName().getString()+".inventory."+i,player.getInventory().getItem(i));
            for(var slot:EquipmentSlot.values())item(others,player.getName().getString()+".equipment."+slot,player.getItemBySlot(slot));
            item(others,player.getName().getString()+".cursor",player.containerMenu.getCarried());
        }
        result.add("nearbyPlayers",others);
        if(site!=null) {
            result.addProperty("site",site.toString());boolean loaded=world.hasChunkAt(site);result.addProperty("siteLoaded",loaded);
            if(loaded) {
                result.addProperty("siteState",world.getBlockState(site).toString());
                if(world.getBlockEntity(site) instanceof net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity box)
                    result.addProperty("siteComponents",box.collectComponents().toString());
            }
        }
        return result.toString();
    }
}
