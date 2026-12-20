package io.github.noncontextual.playerecho.kits;

import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** 面板里改 Kit：草稿、保存、新建、归档、删除 */
public final class KitDrafts {
    private KitDrafts() {}

    /** 自建 kit 的归档标签：只用于目录筛选，随原行读写，不参与解析与分享 */
    public record Archive(Kits.Category category, List<String> factions) {
        public Archive {
            if (category == Kits.Category.CUSTOM) throw new IllegalArgumentException("archive category");
            factions = List.copyOf(factions);
        }
    }

    /**
     * 新建草稿：首次保存才分配编号；plan = 随机方案引用或 null；cells = 单格设置（KitRandom.CELLS 的一项，随背包区保存，不改原对象）。
     * 物品按 ItemStack.matches 比较（编辑页的脏检查与过期复验）
     */
    public record Draft(String name, List<ItemStack> items, List<ItemStack> ender, String icon, Archive archive, String plan, JsonObject cells) {
        public Draft(String name, List<ItemStack> items, List<ItemStack> ender, String icon, Archive archive, String plan) {
            this(name, items, ender, icon, archive, plan, new JsonObject());
        }

        public Draft withItems(List<ItemStack> next) { return new Draft(name, next, ender, icon, archive, plan, cells); }
        public Draft withEnder(List<ItemStack> next) { return new Draft(name, items, next, icon, archive, plan, cells); }
        public Draft withName(String next) { return new Draft(next, items, ender, icon, archive, plan, cells); }
        public Draft withIcon(String next) { return new Draft(name, items, ender, next, archive, plan, cells); }
        public Draft withArchive(Archive next) { return new Draft(name, items, ender, icon, next, plan, cells); }

        /** 一格的单独设置；空对象 = 去掉 */
        public Draft withCell(int slot, JsonObject cell) {
            JsonObject next = cells.deepCopy();
            if (cell == null || cell.isEmpty()) next.remove(Integer.toString(slot));
            else next.add(Integer.toString(slot), cell.deepCopy());
            return new Draft(name, items, ender, icon, archive, plan, next);
        }

        public JsonObject cell(int slot) {
            return cells.get(Integer.toString(slot)) instanceof JsonObject cell ? cell.deepCopy() : new JsonObject();
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Draft d && java.util.Objects.equals(name, d.name) && Kits.sameItems(items, d.items) && Kits.sameItems(ender, d.ender)
                    && java.util.Objects.equals(icon, d.icon) && java.util.Objects.equals(archive, d.archive) && java.util.Objects.equals(plan, d.plan)
                    && cells.equals(d.cells);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(name, icon, archive, plan);
        }
    }

    /** 编辑页草稿的起点：内置 / Dev 用生效内容，自建带名字、图标与归档 */
    public static Draft draft(MinecraftServer server, UUID owner, Kits.Kit kit) {
        JsonObject root = WorldState.players().read(owner);
        Kits.Kit now = Kits.spawnKit(server, Kits.spawnRef(kit), owner);
        if (now == null) return null;
        return new Draft(now.name(), now.items(), now.ender(), now.iconId(), now.isBuiltin() ? null : archive(root, now.no()), null,
                KitRandom.cells(root, Kits.spawnRef(kit)));
    }

    /**
     * 编辑页 53（pecho_ui_1214 §4.1）：按身份（内置 id / custom:N）只写这一区，两区独立；自建同一次写入名字、图标与归档，
     * 内置与 Dev 写个人覆盖。信物与绑定批次的钓竿不存
     */
    public static boolean save(MinecraftServer server, UUID owner, String ref, boolean ender, Draft draft) {
        List<ItemStack> section = ender ? draft.ender() : draft.items();
        int size = ender ? Kits.ENDER_SIZE : Kits.SIZE;
        List<ItemStack> clean = section == null ? null : new ArrayList<>(size);
        if (clean != null) for (int i = 0; i < size; i++) clean.add(KitIssue.keep(i < section.size() ? section.get(i) : ItemStack.EMPTY));
        return WorldState.players().edit(owner, root -> {
            if (!ender) KitRandom.putCells(root, ref, draft.cells(), clean);
            if (!ref.startsWith(Kits.CUSTOM_REF)) {
                if (ender) KitStore.putEnder(root, ref, clean == null ? null : Kits.encode(server, clean));
                else KitStore.putOverride(root, ref, Kits.encode(server, clean));
                return true;
            }
            Kits.Kit now = Kits.custom(server, root, ref);
            if (now == null) return false;
            List<ItemStack> items = ender ? now.items() : clean;
            Kits.writeCustom(server, root, new Kits.Kit(draft.name(), items, ender ? clean : now.ender(), null, KitIssue.kitClass(items), false, now.no(), draft.icon()));
            JsonArray rows = root.getAsJsonArray("kits");
            JsonObject row = rows.get(KitStore.rowIndex(rows, now.no())).getAsJsonObject();
            if (draft.icon() == null) row.remove(KitIcons.ICON);
            else row.addProperty(KitIcons.ICON, draft.icon());
            putArchive(row, draft.archive());
            return true;
        });
    }

    /** 编辑页 51：内置与 Dev 撤销这一区的个人覆盖；自建只有末影箱区可取消箱定义（删条目走 EntryStore.delete） */
    public static boolean reset(MinecraftServer server, UUID owner, String ref, boolean ender) {
        return WorldState.players().edit(owner, root -> {
            if (!ref.startsWith(Kits.CUSTOM_REF)) {
                if (ender) KitStore.putEnder(root, ref, null);
                else {
                    KitStore.removeOverride(root, ref);
                    KitRandom.putCells(root, ref, new JsonObject(), List.of());
                }
                return true;
            }
            Kits.Kit now = ender ? Kits.custom(server, root, ref) : null;
            if (now == null) return false;
            Kits.writeCustom(server, root, new Kits.Kit(now.name(), now.items(), null, null, now.kitClass(), false, now.no(), now.iconId()));
            return true;
        });
    }

    /** 一次写入名字、两区物品、图标、归档和方案绑定，返回编号；失败为 0，编号不消耗 */
    public static int create(MinecraftServer server, UUID owner, Draft draft) {
        if (draft.name() == null || draft.name().isBlank()) return 0;
        List<ItemStack> items = new ArrayList<>(Kits.SIZE), ender = draft.ender() == null ? null : new ArrayList<>(Kits.ENDER_SIZE);
        for (int i = 0; i < Kits.SIZE; i++) items.add(KitIssue.keep(i < draft.items().size() ? draft.items().get(i) : ItemStack.EMPTY));
        if (ender != null) for (int i = 0; i < Kits.ENDER_SIZE; i++) ender.add(KitIssue.keep(i < draft.ender().size() ? draft.ender().get(i) : ItemStack.EMPTY));
        int[] no = {0};
        boolean saved = WorldState.players().edit(owner, root -> {
            do {
                no[0] = KitStore.takeNo(root);
            } while (no[0] > 0 && Kits.host.kitInUse(owner, root, no[0]));
            if (no[0] == 0) return false;
            Kits.writeCustom(server, root, new Kits.Kit(draft.name(), items, ender, null, KitIssue.kitClass(items), false, no[0], draft.icon()));
            JsonObject row = root.getAsJsonArray("kits").get(KitStore.rowIndex(root.getAsJsonArray("kits"), no[0])).getAsJsonObject();
            if (draft.icon() != null) row.addProperty(KitIcons.ICON, draft.icon());
            putArchive(row, draft.archive());
            KitRandom.putCells(root, Kits.CUSTOM_REF + no[0], draft.cells(), items);
            if (draft.plan() != null) {
                JsonObject bindings = root.get(KitRandom.KEY) instanceof JsonObject b ? b : new JsonObject();
                bindings.addProperty(Kits.CUSTOM_REF + no[0], draft.plan());
                root.add(KitRandom.KEY, bindings);
            }
            return true;
        });
        return saved ? no[0] : 0;
    }

    public static Archive archive(JsonObject root, int no) {
        JsonArray rows = root.get("kits") instanceof JsonArray r ? r : new JsonArray();
        int index = KitStore.rowIndex(rows, no);
        if (index < 0 || !(rows.get(index) instanceof JsonObject row)) return null;
        // putArchive 允许只归阵营不归类别
        Kits.Category category = row.get("category") instanceof JsonPrimitive c ? Kits.Category.of(c.getAsString()) : null;
        List<String> factions = row.get("faction") instanceof JsonArray f ? f.asList().stream().map(JsonElement::getAsString).toList() : List.of();
        return category == null && factions.isEmpty() ? null : new Archive(category, factions);
    }

    public static boolean setArchive(UUID owner, int no, Archive archive) {
        return WorldState.players().edit(owner, root -> {
            if (!(root.get("kits") instanceof JsonArray rows) || KitStore.rowIndex(rows, no) < 0) return false;
            putArchive(rows.get(KitStore.rowIndex(rows, no)).getAsJsonObject(), archive);
            return true;
        });
    }

    static void putArchive(JsonObject row, Archive archive) {
        row.remove("category");
        row.remove("faction");
        if (archive == null) return;
        if (archive.category() != null) row.addProperty("category", archive.category().name().toLowerCase(java.util.Locale.ROOT));
        JsonArray factions = new JsonArray();
        archive.factions().forEach(factions::add);
        row.add("faction", factions);
    }

    /** 整套写入；只有落盘成功才发布修改。 */
    public static boolean set(MinecraftServer server, UUID owner, int index, List<ItemStack> items) {
        List<Kits.Kit> kits = Kits.list(server, owner);
        if (index < 0 || index >= kits.size()) return false;
        List<ItemStack> clean = new ArrayList<>(Kits.SIZE);
        for (int i = 0; i < Kits.SIZE; i++) clean.add(KitIssue.keep(i < items.size() ? items.get(i) : ItemStack.EMPTY));
        Kits.Kit k = kits.get(index);
        return Kits.persist(owner, root -> {
            if (k.isBuiltin()) {
                KitStore.putOverride(root, k.builtin(), Kits.encode(server, clean));
            } else {
                Kits.writeCustom(server, root, new Kits.Kit(k.name(), clean, k.ender(), null, KitIssue.kitClass(clean), false, k.no(), k.iconId()));
            }
        });
    }

    /** null = 撤销末影箱覆盖；有默认末影箱时恢复默认。 */
    public static boolean setEnder(MinecraftServer server, UUID owner, int index, List<ItemStack> ender) {
        List<Kits.Kit> kits = Kits.list(server, owner);
        if (index < 0 || index >= kits.size()) return false;
        List<ItemStack> clean = ender == null ? null : new ArrayList<>(Kits.ENDER_SIZE);
        if (clean != null) for (int i = 0; i < Kits.ENDER_SIZE; i++) clean.add(KitIssue.keep(i < ender.size() ? ender.get(i) : ItemStack.EMPTY));
        Kits.Kit k = kits.get(index);
        return Kits.persist(owner, root -> {
            if (k.isBuiltin()) {
                KitStore.putEnder(root, k.builtin(), Kits.encode(server, clean));
            } else {
                Kits.writeCustom(server, root, new Kits.Kit(k.name(), k.items(), clean, null, k.kitClass(), false, k.no(), k.iconId()));
            }
        });
    }

    public static boolean restoreDefault(MinecraftServer server, UUID owner, int index) {
        List<Kits.Kit> kits = Kits.list(server, owner);
        if (index < 0 || index >= kits.size() || !kits.get(index).isBuiltin()) return false;
        return Kits.persist(owner, root -> KitStore.removeOverride(root, kits.get(index).builtin()));
    }

    public static boolean delete(MinecraftServer server, UUID owner, int index) {
        List<Kits.Kit> kits = Kits.list(server, owner);
        if (index < 0 || index >= kits.size() || kits.get(index).isBuiltin()) return false;
        var kit = kits.get(index);
        return WorldState.players().edit(owner, root -> {
            JsonArray rows = root.getAsJsonArray("kits");
            int row = KitStore.rowIndex(rows, kit.no());
            if (row < 0 || Kits.host.kitInUse(owner, root, kit.no())) return false;
            rows.remove(row);
            if (root.get(KitRandom.KEY) instanceof JsonObject random) random.remove(Kits.spawnRef(kit));
            KitRandom.putCells(root, Kits.spawnRef(kit), new JsonObject(), List.of());
            return true;
        });
    }

    public static boolean deleteCorrupt(UUID owner, Kits.CorruptCustom selected) {
        return WorldState.players().edit(owner, root -> {
            if (!(root.get("kits") instanceof JsonArray rows) || selected.index >= rows.size()
                    || !selected.snapshot.equals(rows.get(selected.index))) return false;
            int no = selected.snapshot instanceof JsonObject row ? KitStore.customNumber(row.get(KitStore.NO)) : 0;
            if (no > 0 && Kits.host.kitInUse(owner, root, no)) return false;
            rows.remove(selected.index);
            if (no > 0 && KitStore.rowIndex(rows, no) < 0 && root.get(KitRandom.KEY) instanceof JsonObject random)
                random.remove("custom:" + no);
            if (no > 0 && KitStore.rowIndex(rows, no) < 0) KitRandom.putCells(root, "custom:" + no, new JsonObject(), List.of());
            return true;
        });
    }
}
