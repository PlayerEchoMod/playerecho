package io.github.noncontextual.playerecho.ui;

import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.network.chat.Component;

/**
 * pecho_ui_1214 §1、§1.2 编辑页的草稿：打开时的原件、当前值、提交去向，随切页带走（同一个对象传给子页和重开的本页）。
 * D 是不可变值（record、深拷贝过的 JsonObject），改一项 = {@link #set} 一个新值。切子页不提交：子页拿 {@link #child}，53 只回填本层；
 * 45 / Esc 丢本层。EDIT 保存、删除前按 reread 复验：存档里的当前值不再等于原件 = 过期，不写。
 * 写入函数返回 null = 成功，否则是原因（草稿、原件、编号都不动）。
 */
public final class PanelDraft<D> {
    /** EDIT 已存条目；NEW 未落盘（无删除，首次保存才分配编号）；NESTED 回填父页；VIEW 只读（子页继承），可带「复制为自建」 */
    public enum Kind { EDIT, NEW, NESTED, VIEW }

    public final Kind kind;
    /** 45：回上一层，不提交 */
    public final Runnable back;
    private final D origin;
    private D value;
    private final Supplier<D> reread;
    private final Function<D, String> write, remove;
    private final BiFunction<D, String, String> copy;
    private Runnable done;

    private PanelDraft(Kind kind, D origin, Supplier<D> reread, Function<D, String> write, Function<D, String> remove,
                       BiFunction<D, String, String> copy, Runnable back) {
        this.kind = kind;
        this.origin = origin;
        this.value = origin;
        this.reread = reread;
        this.write = write;
        this.remove = remove;
        this.copy = copy;
        this.back = back;
        this.done = back;
    }

    /** 已存条目：reread 取存档当前值（null = 已删）；remove 为 null 时没有删除格 */
    public static <D> PanelDraft<D> edit(D saved, Supplier<D> reread, Function<D, String> write, Function<D, String> remove, Runnable back) {
        return new PanelDraft<>(Kind.EDIT, saved, reread, write, remove, null, back);
    }

    /** 新建：start 是复制来的或空白值，取消不留任何东西 */
    public static <D> PanelDraft<D> create(D start, Function<D, String> write, Runnable back) {
        return new PanelDraft<>(Kind.NEW, start, null, write, null, null, back);
    }

    /** 只读：copy 为 null 时 53 不画；否则 53 铁砧命名后以（值、新名）复制为自建 */
    public static <D> PanelDraft<D> view(D value, BiFunction<D, String, String> copy, Runnable back) {
        return new PanelDraft<>(Kind.VIEW, value, null, null, null, copy, back);
    }

    /** 子页的嵌套草稿：从本层当前值取一块，53 用 put 写回本层（不落盘）再回父页；本层只读则子页也只读 */
    public <C> PanelDraft<C> child(Function<D, C> get, BiFunction<D, C, D> put, Runnable reopenParent) {
        C part = get.apply(value);
        if (kind == Kind.VIEW) return view(part, null, reopenParent);
        return new PanelDraft<>(Kind.NESTED, part, null, c -> {
            value = put.apply(value, c);
            return null;
        }, null, null, reopenParent);
    }

    /** 保存成功后去哪（默认同 back，如 Bot 新建后回新条目所在页） */
    public PanelDraft<D> after(Runnable done) {
        this.done = done;
        return this;
    }

    public D value() {
        return value;
    }

    public D origin() {
        return origin;
    }

    public void set(D next) {
        if (kind != Kind.VIEW) value = next;
    }

    public boolean readOnly() {
        return kind == Kind.VIEW;
    }

    public boolean dirty() {
        return !Objects.equals(origin, value);
    }

    public boolean deletable() {
        return kind == Kind.EDIT && remove != null;
    }

    public boolean copyable() {
        return kind == Kind.VIEW && copy != null;
    }

    /** 打开后存档里的这条被改过或删了 */
    public boolean stale() {
        if (kind != Kind.EDIT) return false;
        D now = reread.get();
        return now == null || !now.equals(origin);
    }

    /** 53：写入或回填，成功后跑 {@link #after} 的去处；null = 成功 */
    public Component save() {
        if (readOnly()) return PanelLore.tr("edit.locked");
        if (stale()) return PanelLore.tr("edit.stale");
        String no = write.apply(value);
        if (no != null) return Component.literal(no);
        done.run();
        return null;
    }

    /** 存盘；存不了就提示原因并返回 false */
    public boolean saveOrTell(net.minecraft.server.level.ServerPlayer viewer) {
        Component no = save();
        if (no != null) io.github.noncontextual.playerecho.army.LeaderNotify.actionBar(viewer, no);
        return no == null;
    }

    /** 51 第二下：复验后删除，成功回上一层；null = 成功 */
    public Component delete() {
        if (!deletable()) return PanelLore.tr("edit.locked");
        if (stale()) return PanelLore.tr("edit.stale");
        String no = remove.apply(origin);
        if (no != null) return Component.literal(no);
        back.run();
        return null;
    }

    /** VIEW 的「复制为自建」；null = 成功（去处由 copy 自己打开新条目） */
    public Component copy(String name) {
        if (!copyable()) return PanelLore.tr("edit.locked");
        String no = copy.apply(value, name);
        return no == null ? null : Component.literal(no);
    }
}
