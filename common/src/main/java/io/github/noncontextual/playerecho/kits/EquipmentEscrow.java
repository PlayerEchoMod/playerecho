package io.github.noncontextual.playerecho.kits;

import io.github.noncontextual.playerecho.world.DeploymentRod;
import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.world.SupplyMarks;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import java.util.ArrayList;
import java.util.List;

/** Actual stacks live with their player, atomically alongside that player's inventory snapshot. */
public final class EquipmentEscrow {
    public static final String KEY = "playerechoEquipmentEscrow";
    public static final String RECOVERY_KEY = "playerechoEquipmentRecovery";
    private static final EquipmentSlot[] EQUIPMENT = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND};

    public interface Holder {
        Data playerecho$getEscrow();
        public void playerecho$setEscrow(Data data);
        List<Recovery> playerecho$getRecovery();
        public void playerecho$setRecovery(List<Recovery> recovery);
    }

    public record Entry(int slot, ItemStack stack) {
        static final Codec<Entry> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.intRange(0, 40).fieldOf("slot").forGetter(Entry::slot),
                ItemStack.CODEC.fieldOf("stack").forGetter(Entry::stack)).apply(i, Entry::new));
    }

    public record Data(String task, String life, List<Entry> items) {
        public static final Codec<Data> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("task").forGetter(Data::task), Codec.STRING.fieldOf("life").forGetter(Data::life),
                Entry.CODEC.listOf().fieldOf("items").forGetter(Data::items)).apply(i, Data::new));
        public Data { items = List.copyOf(items); }
    }

    public record Recovery(Data gear, String owner) {
        public static final Codec<Recovery> CODEC = RecordCodecBuilder.create(i -> i.group(
                Data.CODEC.fieldOf("gear").forGetter(Recovery::gear),
                Codec.STRING.optionalFieldOf("owner", "").forGetter(Recovery::owner)).apply(i, Recovery::new));
    }

    private EquipmentEscrow() {}

    public interface RecoveryContext {
        String pendingLife(String name);
        boolean hasUnit(ServerPlayer player);
        void releaseDeployment(ServerPlayer player);
        String batchOwner(String task);
        boolean mayReclaim(ServerPlayer leader, ServerPlayer player, String owner);
    }

    private static RecoveryContext context;

    public static void register(RecoveryContext recoveryContext) {
        context = recoveryContext;
        Hooks.JOIN.register(EquipmentEscrow::recover);
    }

    public static void recover(ServerPlayer player) {
        String incoming = context.pendingLife(player.getName().getString());
        if (incoming != null && archiveBeforeRekit(player, incoming)) return;
        boolean recovering = held(player);
        if (restore(player) && recovering && !context.hasUnit(player)) {
            context.releaseDeployment(player);
        }
    }

    public static Data data(ServerPlayer player) { return ((Holder) player).playerecho$getEscrow(); }
    public static boolean held(ServerPlayer player) { return data(player) != null; }

    public static List<Recovery> recovery(ServerPlayer player) { return ((Holder) player).playerecho$getRecovery(); }

    /** Move actual ownership before a new Kit can overwrite the prior incarnation's equipment. */
    public static boolean archiveBeforeRekit(ServerPlayer player, String incomingLife) {
        Data old = data(player);
        if (old == null || old.life().equals(incomingLife)) return false;
        archive(player);
        return true;
    }

    private static void archive(ServerPlayer player) {
        Data old = data(player);
        String owner = context.batchOwner(old.task());
        var archived = new ArrayList<>(recovery(player));
        archived.add(new Recovery(old, owner));
        ((Holder) player).playerecho$setRecovery(List.copyOf(archived));
        ((Holder) player).playerecho$setEscrow(null);
    }

    public static List<Entry> snapshot(ServerPlayer player) {
        var items = new ArrayList<Entry>();
        int main = player.getInventory().getSelectedSlot();
        if (!get(player, main).isEmpty()) items.add(new Entry(main, get(player, main).copy()));
        for (int slot = 36; slot <= 40; slot++) if (!get(player, slot).isEmpty()) items.add(new Entry(slot, get(player, slot).copy()));
        return items;
    }

    public static void hide(ServerPlayer player, String task, String life) {
        if (held(player)) throw new IllegalStateException("equipment already held");
        player.releaseUsingItem();
        var items = new ArrayList<Entry>();
        int main = player.getInventory().getSelectedSlot();
        for (int slot : new int[]{main, 36, 37, 38, 39, 40}) {
            ItemStack stack = get(player, slot);
            if (!stack.isEmpty()) { items.add(new Entry(slot, stack)); set(player, slot, ItemStack.EMPTY); }
        }
        ((Holder) player).playerecho$setEscrow(new Data(task, life, items));
        player.inventoryMenu.broadcastChanges();
    }

    /** Conflicting new items stay in place; the original stack remains owned by this player's escrow. */
    public static boolean restore(ServerPlayer player) {
        Data data = data(player);
        if (data == null) return true;
        var pending = new ArrayList<Entry>();
        for (Entry entry : data.items()) {
            if (!get(player, entry.slot()).isEmpty()) pending.add(entry);
            else set(player, entry.slot(), entry.stack());
        }
        ((Holder) player).playerecho$setEscrow(pending.isEmpty() ? null : new Data(data.task(), data.life(), pending));
        player.inventoryMenu.broadcastChanges();
        return pending.isEmpty();
    }

    /** 原格被占的那几件：先背包空格，放不下的进回收存档（首领可回收），不留在托管里卡住显装 */
    private static void displace(ServerPlayer player, Data data, List<Entry> blocked) {
        var overflow = new ArrayList<Entry>();
        int selected = player.getInventory().getSelectedSlot();
        for (Entry entry : blocked) {
            int to = freePack(player, selected);
            if (to >= 0) player.getInventory().setItem(to, entry.stack());
            else overflow.add(entry);
        }
        ((Holder) player).playerecho$setEscrow(null);
        if (overflow.isEmpty()) return;
        var archived = new ArrayList<>(recovery(player));
        archived.add(new Recovery(new Data(data.task(), data.life(), overflow), context.batchOwner(data.task())));
        ((Holder) player).playerecho$setRecovery(List.copyOf(archived));
    }

    /**
     * handsLast（群友 11-13、作者点头「先穿盔甲后拿盾」）：手上的两件（副手格、选中的快捷栏格）也先放进背包空格，不当场回手——
     * 兵穿完盔甲、仪态把手交还后照常自己拿出来。盔甲先占空格，手上的后占；背包没空格的那件照原格还。有交战目标时调用方不开它（武器当场回手）
     */
    public static boolean restoreArmorToPack(ServerPlayer player, boolean[] armour, boolean handsLast) {
        Data data = data(player);
        if (data == null) return true;
        var pending = new ArrayList<Entry>();
        int selected = player.getInventory().getSelectedSlot();
        var ordered = new ArrayList<>(data.items());
        // 盔甲先占背包空格（稳定排序：各自之间的先后不变）
        ordered.sort(java.util.Comparator.comparingInt(e -> e.slot() >= 36 && e.slot() <= 39 ? 0 : 1));
        for (Entry entry : ordered) {
            boolean piece = entry.slot() >= 36 && entry.slot() <= 39;
            boolean hand = handsLast && (entry.slot() == 40 || entry.slot() == selected);
            if (hand && get(player, entry.slot()).isEmpty()) {
                // 选中格那件（剑）先放别的空快捷栏格、再背包：放进背包后不一定有人再拿出来（ac_faction_law_ponder 11-15 夜：背包有空以后一名兵的剑一直在背包里）
                int to = entry.slot() == 40 ? freePack(player, selected) : freeHotbarFirst(player, selected);
                if (to >= 0) {
                    player.getInventory().setItem(to, entry.stack());
                    continue;
                }
            }
            if (piece && get(player, entry.slot()).isEmpty()) {
                int to = freePack(player, selected);
                if (to >= 0) {
                    player.getInventory().setItem(to, entry.stack());
                    armour[0] = true;
                    continue;
                }
            }
            if (!get(player, entry.slot()).isEmpty()) pending.add(entry);
            else set(player, entry.slot(), entry.stack());
        }
        displace(player, data, pending);
        player.getInventory().setChanged();
        player.inventoryMenu.broadcastChanges();
        return true;
    }

    private static final String HORN_PACK = "bossHornPack";

    /** Keep all six visible slots empty even if the kit filled the pack. Displaced stacks return as the Bot dresses. */
    public static void unpackHornGear(ServerPlayer player) {
        Data gear = data(player);
        var inv = player.getInventory();
        int selected = inv.getSelectedSlot();
        int needed = gear.items().size();
        for (int i = 0; i < 36; i++) if (i != selected && inv.getItem(i).isEmpty()) needed--;
        if (needed > 0) {
            var displaced = new ArrayList<Entry>();
            for (int slot = 35; displaced.size() < needed; slot--) {
                ItemStack stack = inv.getItem(slot);
                if (stack.isEmpty()) continue;
                displaced.add(new Entry(slot, stack));
                inv.setItem(slot, ItemStack.EMPTY);
            }
            var reserve = new ArrayList<>(recovery(player));
            reserve.add(new Recovery(new Data(HORN_PACK, gear.life(), displaced), ""));
            ((Holder) player).playerecho$setRecovery(List.copyOf(reserve));
        }
        restoreArmorToPack(player, new boolean[1], true);
    }

    public static void returnHornPack(ServerPlayer player, String life) {
        var reserve = recovery(player);
        for (var row : reserve) {
            if (!HORN_PACK.equals(row.gear().task()) || !life.equals(row.gear().life())) continue;
            var inv = player.getInventory();
            int done = 0;
            for (var entry : row.gear().items()) {
                int slot = inv.getItem(entry.slot()).isEmpty() ? entry.slot() : freePack(player, inv.getSelectedSlot());
                if (slot < 0) break;
                inv.setItem(slot, entry.stack());
                done++;
            }
            if (done == 0) return;
            var remaining = new ArrayList<>(reserve);
            remaining.remove(row);
            var items = row.gear().items();
            if (done < items.size()) remaining.add(new Recovery(new Data(HORN_PACK, life, items.subList(done, items.size())), ""));
            ((Holder) player).playerecho$setRecovery(List.copyOf(remaining));
            inv.setChanged();
            player.inventoryMenu.broadcastChanges();
            return;
        }
    }

    /** 不是选中格的空快捷栏格，没有就是背包主区第一个空格；都没有为 −1 */
    private static int freeHotbarFirst(ServerPlayer player, int selected) {
        for (int i = 0; i < 9; i++) if (i != selected && player.getInventory().getItem(i).isEmpty()) return i;
        for (int i = 9; i < 36; i++) if (player.getInventory().getItem(i).isEmpty()) return i;
        return -1;
    }

    /** 背包主区第一个空格，没有就是不是选中格的空快捷栏格；都没有为 −1 */
    private static int freePack(ServerPlayer player, int selected) {
        for (int i = 9; i < 36; i++) if (player.getInventory().getItem(i).isEmpty()) return i;
        for (int i = 0; i < 9; i++) if (i != selected && player.getInventory().getItem(i).isEmpty()) return i;
        return -1;
    }

    public static void transfer(ServerPlayer oldPlayer, ServerPlayer newPlayer, boolean alive) {
        if ((!alive || data(newPlayer) != null) && data(oldPlayer) != null) archive(oldPlayer);
        var archived = new ArrayList<>(recovery(newPlayer));
        archived.addAll(recovery(oldPlayer));
        ((Holder) newPlayer).playerecho$setRecovery(List.copyOf(archived));
        ((Holder) oldPlayer).playerecho$setRecovery(List.of());
        if (data(newPlayer) == null) {
            ((Holder) newPlayer).playerecho$setEscrow(data(oldPlayer));
            ((Holder) oldPlayer).playerecho$setEscrow(null);
        }
        if (alive) recover(newPlayer);
    }

    private static boolean authorized(ServerPlayer leader, ServerPlayer player, Recovery recovery) {
        return context.mayReclaim(leader, player, recovery.owner());
    }

    public static int recoveryCount(ServerPlayer leader) {
        int count = 0;
        for (var player : leader.level().getServer().getPlayerList().getPlayers()) count += recoveryCount(leader, player);
        return count;
    }

    public static int recoveryCount(ServerPlayer leader, ServerPlayer player) {
        return recovery(player).stream().filter(r -> authorized(leader, player, r)).mapToInt(r -> r.gear().items().size()).sum();
    }

    /** 有旧装备可由 leader 回收的在线角色名 */
    public static List<String> reclaimable(ServerPlayer leader) {
        if (leader == null) return List.of();
        return leader.level().getServer().getPlayerList().getPlayers().stream().filter(p -> recoveryCount(leader, p) > 0).map(p -> p.getName().getString()).toList();
    }

    /** Inventory and recovery storage change in the same player's native snapshot. */
    public static String reclaim(ServerPlayer leader, ServerPlayer player) {
        var eligible = recovery(player).stream().filter(r -> authorized(leader, player, r)).toList();
        if (eligible.isEmpty()) return "没有可回收的旧装备";
        if (held(player)) return "这名 Bot 的装备还由隐身投送保管，请稍后回收";
        var planned = new ArrayList<ItemStack>();
        for (int slot = 0; slot < 36; slot++) planned.add(player.getInventory().getItem(slot));
        int count = 0;
        for (Recovery recovery : eligible) for (Entry entry : recovery.gear().items()) {
            if (!pack(planned, entry.stack(), player.getInventory().getSelectedSlot())) return "Bot 的背包和潜影盒放不下，旧装备仍保留，等你回收";
            count++;
        }
        for (int slot = 0; slot < 36; slot++) player.getInventory().setItem(slot, planned.get(slot));
        var remaining = new ArrayList<>(recovery(player)); remaining.removeAll(eligible);
        ((Holder) player).playerecho$setRecovery(List.copyOf(remaining));
        player.getInventory().setChanged(); player.inventoryMenu.broadcastChanges();
        return "已回收 " + count + " 件旧装备至 " + player.getName().getString() + " 背包";
    }

    private static boolean pack(List<ItemStack> planned, ItemStack item, int selected) {
        for (int i = 0; i < 36; i++) {
            int slot = (i + 9) % 36;
            if (slot != selected && planned.get(slot).isEmpty()) { planned.set(slot, item); return true; }
        }
        if (SupplyMarks.box(item) || item.has(DataComponents.CONTAINER)) return false;
        for (int slot = 0; slot < 36; slot++) {
            ItemStack box = planned.get(slot);
            if (box.getCount() != 1 || !SupplyMarks.box(box) || DeploymentRod.containsBound(box)) continue;
            var contents = SupplyMarks.boxContentsCopy(box);
            while (contents.size() < 27) contents.add(ItemStack.EMPTY);
            for (int inside = 0; inside < Math.min(27, contents.size()); inside++) if (contents.get(inside).isEmpty()) {
                var replacement = box.copy(); contents.set(inside, item);
                replacement.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(contents));
                planned.set(slot, replacement); return true;
            }
        }
        return false;
    }

    public static ItemStack get(ServerPlayer player, int slot) {
        return slot < 36 ? player.getInventory().getItem(slot) : player.getItemBySlot(EQUIPMENT[slot - 36]);
    }

    private static void set(ServerPlayer player, int slot, ItemStack stack) {
        if (slot < 36) player.getInventory().setItem(slot, stack); else player.setItemSlot(EQUIPMENT[slot - 36], stack);
    }
}
