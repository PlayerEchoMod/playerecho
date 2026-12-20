package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.ui.DistForm.Param;
import io.github.noncontextual.playerecho.ui.DistForm.Shape;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §10 函数叶页：编辑一个 DistJson 值，53 只回填父草稿（{@link PanelDraft#child}），父页保存才写盘。
 * 内容区前 8 项是形状、第 9 项在其他形状里轮换（R 反向），随后 12 项是参数，L/R 一步、Shift ±10 步，点中即为选中项；
 * 39 取整、40 铁砧输入选中参数的单值、41 预览；46 恢复进入时的值、47 添加参数、51 删除选中的可选参数。
 */
final class DistPage extends PanelEditor<JsonElement> {
    static final int FIRST = 9, PER_PAGE = 12, INTEGER = 39, EXACT = 40, PREVIEW = 41, INHERIT = 46, ADD = 47, REMOVE = 51;

    private final Component label;
    private final DistForm form;

    private DistPage(int id, Inventory inv, ServerPlayer viewer, Component label, DistForm form, PanelDraft<JsonElement> draft, int page) {
        super(id, inv, viewer, draft, page);
        this.label = label;
        this.form = form;
    }

    /** label 为发起字段的名字；draft 由父页的 child 给出，值为 null 时按字段起点开 */
    static void open(ServerPlayer p, Component label, DistForm.Field field, PanelDraft<JsonElement> draft) {
        DistForm form = new DistForm(field, draft.value());
        if (draft.value() == null) draft.set(form.json());
        open(p, label, form, draft, 0);
    }

    private static void open(ServerPlayer p, Component label, DistForm form, PanelDraft<JsonElement> draft, int page) {
        show(p, PanelTitle.page("dist.title"), (id, inv) -> new DistPage(id, inv, p, label, form, draft, page));
    }

    @Override
    protected void reopen(int page) {
        open(viewer, label, form, draft, page);
    }

    private Component shapeName(Shape s) {
        return PanelLore.tr(s == Shape.TIER ? "fn.levels" : "dist." + s.id);
    }

    private Component range() {
        return Component.literal(StyleEditor.num(form.field.min()) + " – " + (Double.isInfinite(form.field.max()) ? "∞" : StyleEditor.num(form.field.max())));
    }

    @Override
    protected int pages() {
        return Math.max(1, (form.params().size() + PER_PAGE - 1) / PER_PAGE);
    }

    @Override
    protected void content() {
        Shape now = form.shape();
        for (Shape s : Shape.values()) {
            if (s.slot() == Shape.OTHER) continue;
            inv.setItem(PanelClick.cell(s.slot()), shapeCell(s, s == now).build());
        }
        List<Shape> others = form.others();
        Shape other = now.slot() == Shape.OTHER ? now : others.isEmpty() ? Shape.EXGAUSS : others.getFirst();
        PanelCell cycle = shapeCell(other, other == now).name(PanelLore.tr("dist.other"), ChatFormatting.AQUA).about(shapeName(other));
        if (!others.isEmpty() && !draft.readOnly()) cycle.right(PanelLore.tr("hint.prev"));
        inv.setItem(PanelClick.cell(Shape.OTHER), cycle.build());

        List<Param> params = form.params();
        Param selected = form.selected();
        for (int i = 0; i < PER_PAGE && page * PER_PAGE + i < params.size(); i++) {
            Param p = params.get(page * PER_PAGE + i);
            inv.setItem(PanelClick.cell(FIRST + i), paramCell(p, p.equals(selected)).build());
        }

        PanelCell integer = PanelCell.of(Items.LEVER).name(PanelLore.tr("dist.integer"), ChatFormatting.AQUA)
                .kv(PanelLore.tr("dist.integer"), PanelLore.tr(form.integer() ? "fn.on" : "fn.off"), PanelCell.Tone.of(form.integer()));
        if (form.field.integer()) integer.unavailable(PanelLore.tr("fn.forced"));
        else if (!now.integer) integer.unavailable(PanelLore.tr("fn.no_integer"));
        else integer.left(PanelLore.tr("dist.integer"));
        inv.setItem(INTEGER, integer.build());

        PanelCell exact = PanelCell.of(Items.NAME_TAG).name(PanelLore.tr("dist.exact"), ChatFormatting.AQUA);
        if (selected == null) exact.unavailable(PanelLore.tr("fn.pick"));
        else exact.kv(form.name(selected), value(selected), PanelCell.Tone.VALUE).left(PanelLore.tr("dist.exact"));
        inv.setItem(EXACT, exact.build());

        PanelCell preview = PanelCell.of(Items.PAPER).name(PanelLore.tr("dist.preview"), ChatFormatting.AQUA);
        for (Component line : form.preview()) preview.about(line);
        inv.setItem(PREVIEW, preview.build());

        if (draft.readOnly()) return;
        inv.setItem(INHERIT, PanelCell.of(Items.WATER_BUCKET).name(PanelLore.tr("choice.inherit"), ChatFormatting.AQUA)
                .kv(PanelLore.tr("fn.field"), label, PanelCell.Tone.VALUE)
                .kv(PanelLore.tr("fn.entry"), Component.literal(StyleEditor.show(draft.origin())), PanelCell.Tone.VALUE)
                .left(PanelLore.tr("choice.inherit")).build());
        PanelCell add = PanelCell.of(Items.ANVIL).name(PanelLore.tr("dist.add"), ChatFormatting.AQUA);
        inv.setItem(ADD, (now.grows() ? add.about(PanelLore.tr("fn.add." + now.id)).left(PanelLore.tr("dist.add")) : add.unavailable(PanelLore.tr("fn.fixed_keys"))).build());
        PanelCell remove = PanelCell.of(Items.SHEARS).name(PanelLore.tr("dist.remove"), ChatFormatting.AQUA);
        if (selected != null && selected.removable()) remove.kv(form.name(selected), value(selected), PanelCell.Tone.VALUE).left(PanelLore.tr("dist.remove"));
        else remove.unavailable(PanelLore.tr(selected == null ? "fn.pick" : "fn.required"));
        inv.setItem(REMOVE, remove.build());
    }

    private PanelCell shapeCell(Shape s, boolean current) {
        PanelCell cell = PanelCell.of(s.icon).name(shapeName(s), ChatFormatting.AQUA).about(PanelLore.tr("fn.formula." + s.id));
        if (current) cell.mark(PanelLore.tr("edit.selected")).glint(true);
        if (form.field.labels() == null && s != Shape.TIER) cell.kv(PanelLore.tr("fn.range"), range(), PanelCell.Tone.VALUE);
        if (!form.field.allows(s)) return cell.unavailable(PanelLore.tr("fn.blocked"));
        return draft.readOnly() || current && s.slot() != Shape.OTHER ? cell : cell.left(PanelLore.tr(s.slot() == Shape.OTHER ? "hint.next" : "hint.select", shapeName(s)));
    }

    private Component value(Param p) {
        JsonElement v = form.get(p);
        return v == null || v.isJsonNull() ? PanelLore.tr("dist.unset") : Component.literal(StyleEditor.show(v));
    }

    private PanelCell paramCell(Param p, boolean selected) {
        JsonElement v = form.get(p);
        boolean unset = v == null || v.isJsonNull();
        PanelCell cell = PanelCell.of(Items.PAPER).name(form.name(p), ChatFormatting.WHITE)
                .kv(PanelLore.tr("fn.value"), value(p), unset ? PanelCell.Tone.PLAIN : PanelCell.Tone.VALUE);
        if (selected) cell.mark(PanelLore.tr("edit.selected")).glint(true);
        if (p.removable()) cell.about(PanelLore.tr("fn.optional"));
        if (p.kind() != DistForm.Kind.LABEL) {
            cell.kv(PanelLore.tr("fn.step"), Component.literal(StyleEditor.num(form.step(p))), PanelCell.Tone.VALUE)
                    .kv(PanelLore.tr("fn.range"), switch (p.kind()) {
                        case VALUE -> range();
                        case PROB -> Component.literal("0 – 1");
                        case WEIGHT -> Component.literal("≥ 0");
                        default -> Component.literal("> 0");
                    }, PanelCell.Tone.VALUE);
        }
        if (draft.readOnly()) return cell;
        if (p.kind() == DistForm.Kind.LABEL) return cell.left(PanelLore.tr("hint.next")).right(PanelLore.tr("hint.prev"));
        String step = StyleEditor.num(form.step(p));
        return cell.left(Component.literal("+" + step)).right(Component.literal("−" + step)).shiftLeft(Component.literal("±10×" + step));
    }

    @Override
    protected PanelClick.Kind contentKind(int slot) {
        if (draft.readOnly()) return null;
        int at = PanelClick.index(slot);
        if (at >= 0 && at < Shape.OTHER) {
            Shape s = Shape.values()[at];
            return form.field.allows(s) && s != form.shape() ? PanelClick.Kind.ACTION : null;
        }
        if (at == Shape.OTHER) return form.others().isEmpty() ? null : PanelClick.Kind.STATE;
        if (at >= FIRST && at < FIRST + PER_PAGE) {
            Param p = paramAt(at);
            return p == null ? null : p.kind() == DistForm.Kind.LABEL ? PanelClick.Kind.STATE : PanelClick.Kind.COUNT;
        }
        return switch (slot) {
            case INTEGER -> form.shape().integer && !form.field.integer() ? PanelClick.Kind.ACTION : null;
            case EXACT -> form.selected() != null ? PanelClick.Kind.ACTION : null;
            case INHERIT -> PanelClick.Kind.ACTION;
            case ADD -> form.shape().grows() ? PanelClick.Kind.ACTION : null;
            case REMOVE -> form.selected() != null && form.selected().removable() ? PanelClick.Kind.ACTION : null;
            default -> null;
        };
    }

    private Param paramAt(int at) {
        int i = page * PER_PAGE + at - FIRST;
        List<Param> params = form.params();
        return i < params.size() ? params.get(i) : null;
    }

    @Override
    protected boolean onContent(int slot, PanelClick.Click c) {
        int at = PanelClick.index(slot);
        if (at >= 0 && at < Shape.OTHER) form.shape(Shape.values()[at]);
        else if (at == Shape.OTHER) form.cycleOther(c.dir());
        else if (at >= FIRST && at < FIRST + PER_PAGE) {
            Param p = paramAt(at);
            form.step(p, p.kind() == DistForm.Kind.LABEL ? c.dir() : c.step());
        } else switch (slot) {
            case INTEGER -> form.toggleInteger();
            case INHERIT -> form.reset(draft.origin());
            case REMOVE -> form.remove(form.selected());
            case EXACT -> {
                Param p = form.selected();
                JsonElement v = form.get(p);
                input(PanelLore.tr("dist.exact"), v instanceof JsonPrimitive ? StyleEditor.show(v) : "", t -> form.accepts(p, t), t -> form.exact(p, t));
                return true;
            }
            case ADD -> {
                input(PanelLore.tr("dist.add"), "", form::newKey, form::add);
                return true;
            }
            default -> { }
        }
        sync(slot == INHERIT);
        return false;
    }

    /** 铁砧输入单值；提交后回填本页草稿并重开 */
    private void input(Component title, String initial, java.util.function.Function<String, String> validate, java.util.function.Consumer<String> submit) {
        NameInputPanel.open(viewer, title, initial, validate, pl -> pl == viewer && Perm.op(viewer), t -> {
            submit.accept(t);
            sync(false);
            reopen(page);
        }, () -> reopen(page));
    }

    /** 每次改动后把当前形状的写法交给草稿；46 恢复的是原件本身（未编辑不改写） */
    private void sync(boolean restore) {
        draft.set(restore ? draft.origin() : form.json());
    }

    @Override
    protected Component problem() {
        return draft.dirty() ? form.problem() : null;
    }

    @Override
    protected List<Component> help() {
        List<Component> out = new ArrayList<>();
        out.add(PanelLore.tr("hint.field", PanelLore.tr("fn.field"), label));
        out.add(PanelLore.tr("hint.field", PanelLore.tr("fn.shape"), shapeName(form.shape())));
        if (form.field.note() != null) out.add(form.field.note());
        Component no = draft.dirty() ? form.problem() : null;
        if (no != null) out.add(no);
        return out;
    }
}
