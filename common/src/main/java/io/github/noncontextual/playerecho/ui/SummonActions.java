package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.boss.SummonRequests;
import io.github.noncontextual.playerecho.boss.SummonOutlook;
import io.github.noncontextual.playerecho.boss.FactionTemplateLoader;
import io.github.noncontextual.playerecho.boss.JamatoBoss;
import io.github.noncontextual.playerecho.brain.data.Difficulty;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.world.WorldState;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §9 操作页（3 行）：4 对象与预览、10 召唤或并入（唯一提交入口）、12–16 残部与撤下、18 返回、20 编队设置、22 效忠。
 * 效忠只记在本页，不写 Bot 或模板；并入时 12–16 全灰。提交前重算预计新增，和画出来的不同就只刷新；成功失败都留在本页，回执画在 4。
 */
public final class SummonActions extends PanelMenu {
    public static final int ROWS = 3, HEAD = 4, SUMMON = 10, TAKEOVER = 12, FRESH = 13, REMNANTS = 14, REMOVE = 16, BACK = 18, SIDE = 22, GROUP = 24, ORDERS = 20;
    private static final int[] ACTIONS = {SUMMON, TAKEOVER, FRESH, REMNANTS, REMOVE};

    private final SimpleContainer inv;
    private final SummonPanel.Target target;
    private final Runnable back;
    private final EnemyOrders orders;
    private boolean join;
    private BossSummons.Alliance alliance;
    private List<Component> receipt;
    private int shown;

    private SummonActions(int id, Inventory playerInv, ServerPlayer viewer, SimpleContainer inv, SummonPanel.Target target, Runnable back,
                          boolean join, BossSummons.Alliance alliance, List<Component> receipt, EnemyOrders orders) {
        super(MenuType.GENERIC_9x3, id, playerInv, inv, ROWS, viewer);
        this.inv = inv;
        this.target = target;
        this.back = back;
        this.join = join;
        this.alliance = alliance;
        this.receipt = receipt;
        this.orders = orders;
    }

    static void open(ServerPlayer p, SummonPanel.Target target, Runnable back) {
        String key = target.custom() ? target.raw().id() : target.kind().id();
        open(p, target, back, false, BossSummons.allianceOfKey(key), List.of(), new EnemyOrders());
    }

    private static void open(ServerPlayer p, SummonPanel.Target target, Runnable back, boolean join, BossSummons.Alliance alliance, List<Component> receipt, EnemyOrders orders) {
        show(p, PanelTitle.page("home.summon.name"), (id, inv) -> new SummonActions(id, inv, p, new SimpleContainer(ROWS * 9), target, back, join, alliance, receipt, orders));
    }

    private void reopen(List<Component> receipt) {
        open(viewer, target, back, join, alliance, receipt, orders);
    }

    private String targetKey() {
        return target.custom() ? target.raw().id() : target.kind().id();
    }

    private Role role() {
        return target.privateArmy() ? null : Role.of(viewer, target.kind());
    }

    /** 这一格做不了的原因；null = 能做 */
    private Component problem(int slot) {
        if (slot == SIDE) return null;
        if (slot == GROUP) return join ? PanelLore.tr("summon.join_locked") : null;
        if (slot == ORDERS) return ordersProblem(target.raw().effective(viewer.getUUID()));
        if (slot == SUMMON) return text(join ? SummonRequests.joinProblem(viewer, target.raw())
                : target.privateArmy() ? SummonRequests.customProblem(viewer, target.raw()) : role().summonProblem());
        if (join) return PanelLore.tr("summon.join_locked");
        if (target.privateArmy()) return slot != REMOVE ? PanelLore.tr("summon.preset_only")
                : BossSummons.isActive(target.raw().id()) ? null : PanelLore.tr("summon.absent");
        Role r = role();
        return text(switch (slot) {
            case TAKEOVER -> r.takeoverProblem();
            case FRESH, REMNANTS -> r.remnantsProblem();
            default -> r.removeProblem();
        });
    }

    private Component ordersProblem(io.github.noncontextual.playerecho.boss.FactionTemplate template) {
        if (join) return PanelLore.tr("summon.join_locked");
        return EnemyOrders.available(template) ? null : Component.literal("该编制没有可设置的阵型或凋零炮");
    }

    private static Component text(String s) {
        return s == null ? null : Component.literal(s);
    }

    @Override protected void draw() {
        for (int i = 0; i < ROWS * 9; i++) inv.setItem(i, StrikePanel.filler());
        var look = SummonOutlook.outlook(target.raw(), viewer, join);
        shown = look.added();
        Component added = PanelLore.tr("summon.people", shown);
        var head = PanelCell.of(FactionTemplateCards.icon(viewer, look.template())).display().hideTooltipParts()
                .name(Component.literal(SummonPanel.cardTitle(target.raw())), ChatFormatting.AQUA)
                .kv(PanelLore.tr("summon.squads"), Component.literal(Integer.toString(look.template().squads().size())), PanelCell.Tone.VALUE)
                .kv(PanelLore.tr("summon.size"), PanelLore.tr("summon.people", look.template().size()), PanelCell.Tone.count(look.template().size()))
                .kv(PanelLore.tr("level.difficulty", Difficulty.current().label))
                .kv(PanelLore.tr("summon.added"), added, PanelCell.Tone.count(shown));
        if (!receipt.isEmpty()) head.block(receiptBlock());
        inv.setItem(HEAD, head.left(PanelLore.tr("summon.preview")).build());

        var army = join ? LeaderArmy.byId(FactionDefs.personalArmy(viewer.getUUID())) : null;
        inv.setItem(SUMMON, action(SUMMON, Items.ENDER_EYE, join ? "summon.join" : "summon.front")
                .kv(PanelLore.tr("summon.side"), PanelLore.tr(join ? "summon.join" : "summon.enemy"), PanelCell.Tone.VALUE)
                .kv(PanelLore.tr("summon.target"), Component.literal(join ? army == null ? "—" : army.label() : target.raw().name()), PanelCell.Tone.VALUE)
                .kv(PanelLore.tr("summon.added"), added, PanelCell.Tone.count(shown)).build());
        Role r = role();
        int remnants = r == null ? 0 : r.remnants();
        inv.setItem(TAKEOVER, affected(action(TAKEOVER, Items.TOTEM_OF_UNDYING, "summon.takeover"), remnants).build());
        inv.setItem(FRESH, affected(action(FRESH, Items.RECOVERY_COMPASS, "summon.fresh"), remnants).build());
        inv.setItem(REMNANTS, affected(action(REMNANTS, Items.IRON_SWORD, "summon.remnants"), remnants).build());
        inv.setItem(REMOVE, affected(action(REMOVE, Items.BARRIER, "summon.remove"), onField()).build());
        inv.setItem(BACK, PanelClick.backCell(PanelLore.tr("home.summon.name")).build());
        var side = PanelCell.of(Items.WHITE_BANNER).name(PanelLore.tr("summon.side"), ChatFormatting.AQUA)
                .mark(PanelLore.tr(join ? "summon.join" : "summon.enemy")).about(PanelLore.tr("summon.help.action"));
        Component no = problem(SIDE);
        if (no != null) side.unavailable(no);
        else side.left(PanelLore.tr("hint.next")).right(PanelLore.tr("hint.prev"));
        inv.setItem(SIDE, side.build());
        Item groupIcon = switch (alliance) {
            case RED -> Items.RED_BANNER;
            case BLUE -> Items.BLUE_BANNER;
            case GREEN -> Items.LIME_BANNER;
            case YELLOW -> Items.YELLOW_BANNER;
            case PURPLE -> Items.PURPLE_BANNER;
            case PLAYER -> Items.EMERALD;
            default -> Items.WHITE_BANNER;
        };
        var grp = PanelCell.of(join ? Items.GRAY_STAINED_GLASS_PANE : groupIcon)
                .name(Component.literal("阵营分组"), join ? ChatFormatting.GRAY : ChatFormatting.AQUA)
                .mark(Component.literal(alliance.label))
                .about(Component.literal("同组阵营互为友方；「友方（和我一队）」不打玩家与玩家军队"));
        if (join) grp.unavailable(PanelLore.tr("summon.join_locked"));
        else grp.left(PanelLore.tr("hint.next")).right(PanelLore.tr("hint.prev"));
        inv.setItem(GROUP, grp.build());
        var setup = StrikePanel.cell(join ? Items.GRAY_DYE : Items.ARMOR_STAND, "敌军编队设置", ChatFormatting.AQUA)
                .kv("已设置编队", Integer.toString(orders.size()), PanelCell.Tone.VALUE)
                .intro("仅本次新召唤生效，补员沿用原设置");
        Component locked = ordersProblem(look.template());
        if (locked != null) setup.unavailable(locked);
        else setup.left("设置阵型和凋零炮");
        inv.setItem(ORDERS, setup.build());
    }

    private PanelCell action(int slot, Item icon, String key) {
        Component no = problem(slot);
        return no == null ? PanelCell.of(icon).name(PanelLore.tr(key), ChatFormatting.GOLD).left(PanelLore.tr(key))
                : PanelCell.of(Items.GRAY_STAINED_GLASS_PANE).name(PanelLore.tr(key), ChatFormatting.GRAY).unavailable(no);
    }

    private static PanelCell affected(PanelCell cell, int n) {
        return cell.kv(PanelLore.tr("summon.affected"), PanelLore.tr("summon.people", n), PanelCell.Tone.count(n));
    }

    /** 撤下该角色或阵营会送走的人数 */
    private int onField() {
        Role r = role();
        return r != null && r.army() != null && r.active() ? NullArmy.strength(r.army()) : BossSummons.fielded(target.raw().id());
    }

    private List<Component> receiptBlock() {
        var out = new ArrayList<Component>();
        out.add(PanelLore.desc(PanelLore.tr("summon.receipt"), ChatFormatting.AQUA));
        for (Component line : receipt) out.add(PanelLore.desc(line, ChatFormatting.WHITE));
        return out;
    }

    @Override protected PanelClick.Kind kindAt(int slot) {
        if (slot == HEAD || slot == BACK || slot == ORDERS) return PanelClick.Kind.ENTRY;
        if (slot == SIDE || slot == GROUP) return PanelClick.Kind.STATE;
        for (int a : ACTIONS) if (a == slot) return PanelClick.Kind.ACTION;
        return null;
    }

    @Override protected boolean opOnly(int slot, PanelClick.Click click) {
        return slot != BACK;
    }

    @Override protected String refusal(int slot, PanelClick.Click click) {
        Component no = slot == HEAD || slot == BACK ? null : problem(slot);
        if (no == null) return null;
        LeaderNotify.actionBar(viewer, no);
        return "";
    }

    @Override protected void settle() {
        draw();
        sendAllDataToRemote();
    }

    @Override protected boolean onClick(int slot, PanelClick.Click click) {
        Runnable stay = () -> reopen(receipt);
        switch (slot) {
            case ORDERS -> orders.open(viewer, target.raw().effective(viewer.getUUID()), stay);
            case HEAD -> SummonRows.open(viewer, target.raw(), join, stay);
            case BACK -> back.run();
            case SIDE -> {
                join = !join;
                receipt = List.of();
                return false;
            }
            case GROUP -> {
                alliance = alliance.step(click.right() ? -1 : 1);
                BossSummons.setAlliance(targetKey(), alliance);
                LeaderNotify.actionBar(viewer, "阵营分组：" + alliance.label);
                return false;
            }
            case SUMMON, TAKEOVER -> {
                if (SummonOutlook.outlook(target.raw(), viewer, join).added() != shown) {
                    LeaderNotify.actionBar(viewer, PanelLore.tr("summon.updated"));
                    return false;
                }
                submit(false);
                return false;
            }
            case FRESH -> {
                submit(true);
                return false;
            }
            case REMNANTS -> {
                int n = Dismissal.disband(viewer.level().getServer(), role().army(), true);
                WorldState.markDirty();
                done(n);
                return true;
            }
            case REMOVE -> {
                var server = viewer.level().getServer();
                done(target.custom() ? BossSummons.remove(target.raw().id(), server) : target.kind().remove(viewer.createCommandSourceStack(), msg -> { }));
                return true;
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private PanelCell summary(int n) {
        return affected(PanelCell.of(Items.PAPER).name(Component.literal(target.raw().name()), ChatFormatting.GOLD), n);
    }

    private void done(int sent) {
        var line = PanelLore.tr("summon.removed", target.raw().name(), sent);
        LeaderNotify.actionBar(viewer, line);
        reopen(List.of(line));
    }

    /** 唯一提交：敌军走预设逐队 / 自建重取模板，并入走本人个人军队；结果记成回执 */
    private void submit(boolean fresh) {
        var said = new ArrayList<String>();
        // 并入同敌军一样按 id 重读自建阵营：开着这页时它可能被删或改过
        var current = target.custom() ? SummonRequests.enemyTemplate(viewer, target.raw().id())
                : FactionTemplateLoader.builtin(target.kind().id());
        if (!join && orders.size() > 0 && (current == null || !orders.matches(current.effective(viewer.getUUID())))) {
            LeaderNotify.actionBar(viewer, "模板已变化，请重新打开召唤页");
            return;
        }
        SummonRequests.Receipt r = join ? current == null ? new SummonRequests.Receipt(0, 0, 0, "阵营已删除") : SummonRequests.join(viewer, current, said::add)
                : target.custom() ? SummonRequests.summonCustom(viewer, target.raw().id(), said::add, orders.snapshot())
                : BossSummons.preset(target.kind().id(), viewer.createCommandSourceStack(), viewer.position(), null, fresh, said::add, orders.snapshot());
        if (!join && r.problem() == null) BossSummons.setAlliance(targetKey(), alliance);
        if (r.problem() != null && !said.contains(r.problem())) said.add(r.problem());
        var lines = new ArrayList<Component>();
        lines.add(PanelLore.tr("summon.partial", r.squads(), r.failed()));
        for (String s : said) lines.add(Component.literal(s));
        if (r.members() > 0) lines.add(PanelLore.tr("summon.queued"));
        receipt = List.copyOf(lines);
        LeaderNotify.actionBar(viewer, r.problem() == null ? lines.getFirst() : Component.literal(r.problem()));
    }

    /** 范围确认（3 行）：4 操作摘要、18 返回原页、26 复验后执行 */
    static void confirm(ServerPlayer p, Component action, PanelCell summary, Supplier<Component> problem, Runnable run, Runnable cancel) {
        show(p, PanelTitle.page("summon.confirm"), (id, inv) -> new Confirm(id, inv, p, new SimpleContainer(ROWS * 9), action, summary, problem, run, cancel));
    }

    public static final class Confirm extends PanelMenu {
        public static final int SUMMARY = 4, CANCEL = 18, OK = 26;
        private final SimpleContainer inv;
        private final Component action;
        private final PanelCell summary;
        private final Supplier<Component> problem;
        private final Runnable run, cancel;

        private Confirm(int id, Inventory playerInv, ServerPlayer viewer, SimpleContainer inv, Component action, PanelCell summary,
                        Supplier<Component> problem, Runnable run, Runnable cancel) {
            super(MenuType.GENERIC_9x3, id, playerInv, inv, ROWS, viewer);
            this.inv = inv;
            this.action = action;
            this.summary = summary.about(action);
            this.problem = problem;
            this.run = run;
            this.cancel = cancel;
        }

        @Override protected void draw() {
            for (int i = 0; i < ROWS * 9; i++) inv.setItem(i, StrikePanel.filler());
            inv.setItem(SUMMARY, summary.build().copy());
            inv.setItem(CANCEL, PanelClick.backCell(PanelLore.tr("nav.back")).build());
            Component no = problem.get();
            var ok = PanelCell.of(Items.BARRIER).name(PanelLore.tr("summon.confirm"), no == null ? ChatFormatting.GOLD : ChatFormatting.GRAY).about(action);
            inv.setItem(OK, (no == null ? ok.left(action) : ok.unavailable(no)).build());
        }

        @Override protected PanelClick.Kind kindAt(int slot) {
            return slot == CANCEL ? PanelClick.Kind.ENTRY : slot == OK ? PanelClick.Kind.ACTION : null;
        }

        @Override protected boolean opOnly(int slot, PanelClick.Click click) {
            return slot == OK;
        }

        @Override protected String refusal(int slot, PanelClick.Click click) {
            Component no = slot == OK ? problem.get() : null;
            if (no == null) return null;
            LeaderNotify.actionBar(viewer, no);
            return "";
        }

        @Override protected void settle() {
            draw();
            sendAllDataToRemote();
        }

        @Override protected boolean onClick(int slot, PanelClick.Click click) {
            (slot == OK ? run : cancel).run();
            return true;
        }
    }

    /** 预设一个角色此刻的状态：目录卡片与操作页同一份 */
    record Role(JamatoBoss.Summonable kind, boolean active, boolean otherLeader, LeaderArmy army, int remnants, boolean held, java.util.UUID owner) {
        static Role of(ServerPlayer viewer, JamatoBoss.Summonable k) {
            boolean active = BossSummons.isActive(k.id());
            var spec = BossSummons.spec(k.id());
            LeaderArmy army = LeaderArmy.of(spec.army());
            boolean otherLeader = !active && army != null && BossSummons.leads(army);
            int remnants = otherLeader ? 0 : NullArmy.strength(army);
            boolean held = army != null && Tokens.carriedBy(viewer.level().getServer(), army) != null;
            return new Role(k, active, otherLeader, army, remnants, held, viewer.getUUID());
        }

        private String capProblem() {
            var view = SummonOutlook.inspect(FactionTemplateLoader.builtin(kind.id()), army, owner, null);
            return view.available() == 0 && remnants + 1 < view.template().size() ? "Bot 数量已达上限" : null;
        }

        String summonProblem() {
            if (SummonPanel.presetsProblem() != null) return SummonPanel.presetsProblem();
            if (active) return SummonRequests.canReinforce(kind.id(), owner) ? capProblem() : "已在场";
            if (otherLeader) return "这支军队已有首领在场";
            if (held) return "这支军队的信物在玩家手里";
            if (remnants > 0) return "还有 " + remnants + " 名残部在场。请先选择保留残部或移除残部";
            return capProblem();
        }

        String takeoverProblem() {
            if (SummonPanel.presetsProblem() != null) return SummonPanel.presetsProblem();
            if (active) return "已在场";
            if (otherLeader) return "这支军队已有首领在场";
            if (held) return "这支军队的信物在玩家手里";
            if (remnants == 0) return "没有残部在场";
            return capProblem();
        }

        String remnantsProblem() {
            if (active) return "首领还在场，请使用「移除这个首领或整支军队」";
            if (otherLeader) return "这支军队已有首领在场";
            if (remnants == 0) return "没有残部在场";
            return held ? "这支军队的信物在玩家手里，残部由那名玩家指挥" : null;
        }

        String removeProblem() {
            return active ? null : "未在场";
        }
    }
}
