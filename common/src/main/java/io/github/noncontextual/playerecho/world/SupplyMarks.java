package io.github.noncontextual.playerecho.world;

import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.ShulkerBoxBlock;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

public final class SupplyMarks {
    private SupplyMarks() {}

    private static final String MARK = "playerecho:supply";

    public record Marker(String id, String actor, String life, boolean hadData) {}

    public static boolean box(ItemStack stack) {
        return stack.getItem() instanceof net.minecraft.world.item.BlockItem item && item.getBlock() instanceof ShulkerBoxBlock;
    }

    public static List<ItemStack> boxContentsCopy(ItemStack box) {
        return box.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).stream()
                .map(ItemStack::copy).collect(Collectors.toCollection(ArrayList::new));
    }

    /** 补给记录能挂上的物品：潜影盒，或末影箱（末影箱补给） */
    public static boolean carrier(ItemStack stack) {
        return box(stack) || stack.is(Items.ENDER_CHEST);
    }

    public static Marker marker(CustomData component) {
        if(component==null) return null;
        var data=component.copyTag().getCompound(MARK).orElse(null); if(data==null || data.getIntOr("v",0)!=1) return null;
        String id=data.getStringOr("id",""), actor=data.getStringOr("actor",""), life=data.getStringOr("life","");
        return uuid(id)&&uuid(actor)&&uuid(life)?new Marker(id,actor,life,data.getBooleanOr("hadData",false)):null;
    }
    public static Marker marker(ItemStack stack) {return carrier(stack)?marker(stack.get(DataComponents.CUSTOM_DATA)):null;}
    public static boolean marked(ItemStack stack) {
        var data=stack.get(DataComponents.CUSTOM_DATA); return carrier(stack)&&data!=null&&data.copyTag().contains(MARK);
    }
    public static ItemStack clean(ItemStack stack) {
        ItemStack copy=stack.copy(); var marker=marker(copy); if(marker==null) return copy;
        var data=copy.get(DataComponents.CUSTOM_DATA).copyTag(); data.remove(MARK);
        if(data.isEmpty()&&!marker.hadData()) copy.remove(DataComponents.CUSTOM_DATA);
        else copy.set(DataComponents.CUSTOM_DATA,CustomData.of(data));
        return copy;
    }
    /** 方块实体 / 物品的自定义数据去掉补给标记（SA1210 §3 留下的末影箱）：剩下空且原来没有自定义数据为 null */
    public static CustomData without(CustomData component) {
        var marker=marker(component); if(marker==null) return component;
        var data=component.copyTag(); data.remove(MARK);
        return data.isEmpty()&&!marker.hadData() ? null : CustomData.of(data);
    }
    public static void tag(ItemStack stack,String id,String actor,String life) {
        var before=stack.get(DataComponents.CUSTOM_DATA); var data=before==null?new CompoundTag():before.copyTag();
        var marker=new CompoundTag(); marker.putInt("v",1); marker.putString("id",id); marker.putString("actor",actor); marker.putString("life",life); marker.putBoolean("hadData",before!=null);
        data.put(MARK,marker); stack.set(DataComponents.CUSTOM_DATA,CustomData.of(data));
    }
    public static boolean uuid(String value) {
        try {return UUID.fromString(value).toString().equals(value);} catch(IllegalArgumentException invalid) {return false;}
    }
}
