package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.core.ItemCategories.Ctx;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIssue;
import io.github.noncontextual.playerecho.kits.KitPacks;
import io.github.noncontextual.playerecho.kits.NullKits;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import java.util.List;

/** Spawn equipment and persistent kit identity. */
public final class SoldierEquipment {
    private final HabitView habits;
    private final UnitSpec spec;
    private final boolean leftHanded;
    private Loadout issued;
    private String kitClass = "sword";

    SoldierEquipment(HabitView habits, UnitSpec spec, long seed) {
        this.habits = habits;
        this.spec = spec;
        double lh = habits.required("leftHanded");
        this.leftHanded = lh >= 1 || lh > 0 && io.github.noncontextual.playerecho.brain.core.Rng.seeded(seed ^ 0x4C454654L).nextDouble() < lh;
    }

    private void applyHandedness(ServerPlayer p) {
        if (leftHanded && p.getMainArm() != net.minecraft.world.entity.HumanoidArm.LEFT) p.setMainArm(net.minecraft.world.entity.HumanoidArm.LEFT);
    }

    /** 这名兵领 id 这套 kit 时的主包：生效内容，领的正是规格里那套时加上规格的 addItems（出生、召回重整、补给目标量同用这一份） */
    public static List<ItemStack> kitItems(MinecraftServer s, String id, UnitSpec spec, java.util.UUID owner) {
        List<ItemStack> kit = Kits.effective(s, id, io.github.noncontextual.playerecho.world.WorldState.players().read(owner));
        return spec == null || spec.addItems() == null || id == null || !id.equals(spec.kit()) ? kit : Kits.withAddItems(s, kit, spec.addItems(), "kit/" + id);
    }

    public String kitClass() {
        return kitClass;
    }

    private static final String KIT_TAG = "pe.kit.";

    public String kit(ServerPlayer p) {
        for (String tag : p.getTags()) if (tag.startsWith(KIT_TAG)) return tag.substring(KIT_TAG.length());
        return spec.kit();
    }

    public record Loadout(String id, List<ItemStack> items, List<ItemStack> ender) {
        public Loadout {
            items = copy(items);
            ender = copy(ender);
        }

        @Override public List<ItemStack> items() { return copy(items); }
        @Override public List<ItemStack> ender() { return copy(ender); }

        private static List<ItemStack> copy(List<ItemStack> stacks) {
            return stacks == null ? null : stacks.stream().map(ItemStack::copy).toList();
        }

        public com.google.gson.JsonObject save(MinecraftServer server) {
            var raw = new com.google.gson.JsonObject();
            raw.addProperty("id", id);
            raw.add("items", Kits.savedStacks(server, items));
            if (ender != null) raw.add("ender", Kits.savedStacks(server, ender));
            return raw;
        }

        public void give(ServerPlayer player) {
            KitIssue.apply(player, items(), ender());
        }
    }

    public static Loadout freeze(MinecraftServer server, UnitSpec spec) {
        String id = spec.kit();
        var owner = spec.placement().partition();
        var items = kitItems(server, id, spec, owner);
        if (items == null) return null;
        items = KitPacks.roll(server, owner, id, items,
                io.github.noncontextual.playerecho.brain.core.GlobalRng.INSTANCE);
        var ender = Kits.effectiveEnder(server, id, io.github.noncontextual.playerecho.world.WorldState.players().read(owner));
        return new Loadout(id, items, ender);
    }

    public Loadout loadout() { return issued; }

    public void equip(ServerPlayer p, Loadout loadout) {
        issued = loadout;
        reissue(p);
    }

    public void reissue(ServerPlayer p) {
        Loadout loadout = issued;
        if (loadout == null) return;
        String id = loadout.id();
        loadout.give(p);
        for (String tag : List.copyOf(p.getTags())) if (tag.startsWith(KIT_TAG)) p.removeTag(tag);
        if (id != null) p.addTag(KIT_TAG + id);
        classify(loadout.items);
        // 出生时按大脑的同一份计划一次排好（v3_contracts §9：= 玩家上线前已整理好背包；所有兵同一条）
        settle(p, habits);
        applyHandedness(p);
        p.getInventory().setSelectedSlot(Math.max(0, SoldierHands.weaponSlot(p, habits)));
    }

    /** 补给恢复的本体不重发 kit（NullArmy.resumeSupply）：kitClass 是背包事实，按实际物品恢复 */
    public void restoreLoadout(ServerPlayer p, com.google.gson.JsonObject saved) {
        if (saved != null) {
            var server = p.level().getServer();
            issued = new Loadout(saved.get("id").getAsString(), Kits.restoreStacks(server, saved.getAsJsonArray("items")),
                    Kits.restoreStacks(server, saved.getAsJsonArray("ender")));
        }
    }

    public void resume(ServerPlayer p) {
        applyHandedness(p);
        classify(java.util.stream.IntStream.range(0, 36).mapToObj(i -> p.getInventory().getItem(i)).toList());
    }

    private void classify(List<ItemStack> kit) {
        kitClass = KitIssue.kitClass(kit);
    }

    /** design/item_categories.md §3.3 */
    public static void settle(ServerPlayer p, HabitView habit) {
        var inv = p.getInventory();
        var plan = new io.github.noncontextual.playerecho.brain.control.LoadoutPlan.Inv();
        ItemStack[] old = new ItemStack[36];
        for (int i = 0; i < 36; i++) {
            old[i] = inv.getItem(i).copy();
            plan.kinds[i] = io.github.noncontextual.playerecho.brain.perception.ItemFacts.kind(old[i]);
        }
        int flex = BotInput.hotbar(p, ItemCaps::block);
        plan.reserved = flex >= 0 ? flex : NullKits.BLOCK_SLOT;
        plan.offhand = io.github.noncontextual.playerecho.brain.perception.ItemFacts.kind(p.getOffhandItem());
        var m = new io.github.noncontextual.playerecho.brain.core.MaceView();
        new io.github.noncontextual.playerecho.brain.mech.MaceProbe().fill(m, p, p.getMainHandItem(), false);
        plan.mark(m);
        var ctx = new Ctx(habit, p.getFoodData().getFoodLevel(), true, false,
                Ctx.carried(plan.kinds, plan.offhand, m.wearingElytra));
        int[] perm = io.github.noncontextual.playerecho.brain.control.LoadoutPlan.plan(plan, ctx).perm();
        for (int i = 0; i < 36; i++) inv.setItem(i, perm[i] < 0 ? ItemStack.EMPTY : old[perm[i]]);
    }

}
