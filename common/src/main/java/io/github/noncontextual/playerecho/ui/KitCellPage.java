package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.kits.KitRandom;
import io.github.noncontextual.playerecho.kits.KitDrafts;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §4.4 第 2 层 单格设置：Kit 背包页 Shift + 右键一格进来，一页放下不嵌套；53 回填 Kit 草稿，Kit 页保存才写盘。
 * 4 这一格的物品；19 出现概率、21 数量范围、23 替换候选（加权）、25 剩余耐久，L 进叶页、R 清除；37 / 39 / 41 参与随机附魔、纹饰与染色、替换，L 切换；46 清除本格全部设置。
 * 叶页的起点是这件物品原样（总是出现、原数量、只有它自己、原耐久），回填时与起点相同就不存。键与执行见 {@link KitRandom#CELLS}。
 */
final class KitCellPage extends PanelEditor<JsonObject> {
    private static final int ITEM = 13, CHANCE = 19, AMOUNT = 21, SWAP = 23, WEAR = 25, CLEAR = 46;
    private static final int[] SWITCHES = {37, 39, 41};
    private static final String[] SWITCH_KEYS = {KitRandom.ENCHANTS, KitRandom.TRIMS, KitRandom.SWAP};
    private static final String[] SWITCH_NAMES = {"kitb.cell.enchant", "kitb.cell.trim", "kitb.cell.join"};
    private static final Item[] SWITCH_ICONS = {Items.ENCHANTING_TABLE, Items.SENTRY_ARMOR_TRIM_SMITHING_TEMPLATE, Items.ARMOR_STAND};

    private final ItemStack item;

    private KitCellPage(int id, Inventory inv, ServerPlayer viewer, PanelDraft<JsonObject> draft, ItemStack item) {
        super(id, inv, viewer, draft, 0);
        this.item = item;
    }

    /** kit = Kit 背包页的草稿；back 回背包页（取消、确定都回） */
    static void open(ServerPlayer p, PanelDraft<KitDrafts.Draft> kit, int slot, Runnable back) {
        display(p, kit.child(d -> d.cell(slot), (d, c) -> d.withCell(slot, c), back), kit.value().items().get(slot).copy());
    }

    private static void display(ServerPlayer p, PanelDraft<JsonObject> draft, ItemStack item) {
        show(p, PanelTitle.page("kitb.cell.title"), (id, inv) -> new KitCellPage(id, inv, p, draft, item));
    }

    @Override
    protected void reopen(int page) {
        display(viewer, draft, item);
    }

    private String id() {
        return BuiltInRegistries.ITEM.getKey(item.getItem()).toString();
    }

    /** 叶页的起点：这件物品原样 */
    private JsonElement start(String key) {
        return switch (key) {
            case KitRandom.CHANCE -> bernoulli();
            case KitRandom.AMOUNT -> DistForm.num(item.getCount());
            case KitRandom.WEAR -> DistForm.num(item.isDamageableItem() ? 1 - (double) item.getDamageValue() / item.getMaxDamage() : 1);
            default -> {
                JsonObject p = new JsonObject(), o = new JsonObject();
                p.addProperty(id(), 1);
                o.addProperty("dist", "categorical");
                o.add("p", p);
                yield o;
            }
        };
    }

    private static JsonObject bernoulli() {
        JsonObject o = new JsonObject();
        o.addProperty("dist", "bernoulli");
        o.addProperty("p", 1);
        return o;
    }

    private JsonObject with(JsonObject cell, String key, JsonElement v) {
        JsonObject next = cell.deepCopy();
        if (v == null || v.equals(start(key))) next.remove(key);
        else next.add(key, v.deepCopy());
        return next;
    }

    private boolean usable(String key) {
        return switch (key) {
            case KitRandom.AMOUNT -> item.getMaxStackSize() > 1;
            case KitRandom.WEAR -> item.isDamageableItem();
            default -> true;
        };
    }

    @Override
    protected void content() {
        JsonObject cell = draft.value();
        inv.setItem(ITEM, PanelCell.of(item.copy()).display().about(PanelLore.tr("kitb.cell.about")).build());
        leaf(CHANCE, Items.LAPIS_LAZULI, "kitb.cell.chance", KitRandom.CHANCE, "kitb.cell.always", cell);
        leaf(AMOUNT, Items.BUNDLE, "kitb.cell.count", KitRandom.AMOUNT, "kitb.cell.same_count", cell);
        leaf(SWAP, Items.IRON_CHESTPLATE, "kitb.cell.replace", KitRandom.SWAP, "kitb.cell.no_swap", cell);
        leaf(WEAR, Items.ANVIL, "kitb.cell.durability", KitRandom.WEAR, "kitb.cell.same_wear", cell);
        for (int i = 0; i < SWITCHES.length; i++) {
            String key = SWITCH_KEYS[i] + ".enabled";
            boolean on = !cell.has(key) || cell.get(key).getAsBoolean();
            Component name = PanelLore.tr(SWITCH_NAMES[i]);
            PanelCell c = PanelCell.of(SWITCH_ICONS[i]).name(name, ChatFormatting.AQUA).glint(on)
                    .kv(name, PanelLore.tr(on ? "kitb.cell.on" : "kitb.cell.off"), PanelCell.Tone.of(on));
            if (cell.has(key)) c.mark(PanelLore.tr("edit.changed"));
            if (!draft.readOnly()) c.left(PanelLore.tr("hint.change", name));
            inv.setItem(SWITCHES[i], c.build());
        }
        if (draft.readOnly()) return;
        PanelCell clear = PanelCell.of(Items.WATER_BUCKET).name(PanelLore.tr("kitb.cell.clear"), ChatFormatting.AQUA);
        if (cell.isEmpty()) clear.mark(PanelLore.tr("edit.inherit"));
        inv.setItem(CLEAR, clear.left(PanelLore.tr("kitb.cell.clear")).build());
    }

    private void leaf(int slot, Item icon, String nameKey, String key, String unsetKey, JsonObject cell) {
        Component name = PanelLore.tr(nameKey);
        PanelCell c = PanelCell.of(icon).name(name, ChatFormatting.AQUA);
        if (!usable(key)) {
            inv.setItem(slot, c.unavailable(PanelLore.tr(key.equals(KitRandom.AMOUNT) ? "kitb.cell.unstackable" : "kitb.cell.undamageable")).build());
            return;
        }
        if (cell.has(key)) c.mark(PanelLore.tr("edit.changed")).kv(name, Component.literal(StyleEditor.show(cell.get(key))), PanelCell.Tone.VALUE);
        else c.kv(name, PanelLore.tr(unsetKey), PanelCell.Tone.PLAIN);
        if (!draft.readOnly()) {
            c.left(PanelLore.tr("hint.edit", name));
            if (cell.has(key)) c.right(PanelLore.tr("hint.clear", name));
        }
        inv.setItem(slot, c.build());
    }

    private String keyAt(int slot) {
        return switch (slot) {
            case CHANCE -> KitRandom.CHANCE;
            case AMOUNT -> KitRandom.AMOUNT;
            case SWAP -> KitRandom.SWAP;
            case WEAR -> KitRandom.WEAR;
            default -> null;
        };
    }

    @Override
    protected PanelClick.Kind contentKind(int slot) {
        if (draft.readOnly()) return null;
        String key = keyAt(slot);
        if (key != null) return usable(key) ? PanelClick.Kind.EDITABLE : null;
        for (int s : SWITCHES) if (s == slot) return PanelClick.Kind.STATE;
        return slot == CLEAR ? PanelClick.Kind.ACTION : null;
    }

    @Override
    protected boolean onContent(int slot, PanelClick.Click c) {
        if (slot == CLEAR) {
            draft.set(new JsonObject());
            return false;
        }
        for (int i = 0; i < SWITCHES.length; i++) {
            if (SWITCHES[i] != slot) continue;
            String key = SWITCH_KEYS[i] + ".enabled";
            JsonObject next = draft.value().deepCopy();
            if (next.has(key)) next.remove(key);
            else next.addProperty(key, false);
            draft.set(next);
            return false;
        }
        String key = keyAt(slot);
        if (c.right()) {
            draft.set(with(draft.value(), key, null));
            return false;
        }
        Runnable back = () -> reopen(page);
        Component name = PanelLore.tr(switch (key) {
            case KitRandom.CHANCE -> "kitb.cell.chance";
            case KitRandom.AMOUNT -> "kitb.cell.count";
            case KitRandom.WEAR -> "kitb.cell.durability";
            default -> "kitb.cell.replace";
        });
        if (key.equals(KitRandom.SWAP)) {
            WeightPage.open(viewer, WeightPage.categorical(WeightPage.items(name, it -> it == Items.AIR ? null : BuiltInRegistries.ITEM.getKey(it).toString(), k -> k)),
                    draft, d -> d.has(key) ? d.get(key) : start(key), (d, v) -> with(d, key, v), null, back);
            return true;
        }
        DistForm.Field field = switch (key) {
            case KitRandom.CHANCE -> DistForm.Field.probability();
            case KitRandom.AMOUNT -> DistForm.Field.number(1, item.getMaxStackSize(), true);
            default -> DistForm.Field.ratio();
        };
        DistPage.open(viewer, name, field, draft.child(d -> d.has(key) ? d.get(key) : start(key), (d, v) -> with(d, key, v), back));
        return true;
    }

    @Override
    protected List<Component> help() {
        return List.of(PanelLore.tr("kitb.cell.about"), PanelLore.tr("kitb.cell.order"), PanelLore.tr("weight.target"));
    }
}
