package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderClick;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.NullCrew;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.army.SquadScope;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.kits.KitIcons;
import io.github.noncontextual.playerecho.platform.CommandResult;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/** 编队菜单第 2 版：四种选择模式共用列表，成员与建队各自一层；写操作只走 LeaderDispatcher。 */
public final class SquadPanel extends PanelMenu {
    public enum View {
        ASSIGN("编队", 6), MEMBERS("编队成员", 6), NEW("创建编队", 6), NORMAL("选择 Bot", 6), TEMPLATES("模板建队", 6), CREW("队员登记", 6);
        final String title;
        public final int rows;
        View(String title, int rows) { this.title = title; this.rows = rows; }
    }
    public enum Mode { BROWSE, MOVE, PICK, MERGE }
    public enum Selection { ALL, NONE, POOLS }

    /**
     * 6 行；最后一行按守则 7：45 返回、48 / 50 翻页（49 页码）、53 确认。选编队页：46 全选、47 全不选、51 所有未编队（整页操作在最后一行，R15），
     * 列表从 0 号格起（没有摘要格，R17），最后一格写真行为（stance_v3 §10：「应用到编队」「出兵 N 名」…），说明写要应用的项与「已选 N 队」（R12）。
     * 编队浏览：46 队员登记、51 模板设置。成员页：46 解散、51 合并进…、52 看模板。编队界面不生成兵（作者 11-08「编队只管编队，不要管生成，只在生成界面补兵」）：
     * 成员页的「缺 …」格只从未编队池调，模板缺额的生成只在生成页「填入缺额」
     */
    public static final int HEADS = 45, PREV = PanelClick.PREV, NEXT = PanelClick.NEXT, PAGE_LABEL = PanelClick.PAGE, BACK6 = PanelClick.BACK, CONFIRM = PanelClick.CONFIRM,
            OWNED_ALL = 46, CLEAR = 47, POOLS_ONLY = 51, RECALL_MODE = 52,
            CREW_BTN = 46, TPL_MGR = 51, DISBAND_BTN = 46, ORDERS_BTN = 47, AUTOFILL_BTN = 49, MERGE_BTN = 51, VIEW_TPL = 52, CREW_HELP = 52, RENAME_BTN = 53,
            BACK4 = PanelClick.BACK, TPL_BACK = PanelClick.BACK;
    /**
     * 选编队界面（第二层箱子）要发的东西。confirm 不为 null = 可复用的第二层（TODO 4zae）：确认时把选中的编队交给回调，由调用方发自己的命令；
     * back 不为 null 时返回键回调用方那一层（不回首领面板）；action = 确认格的名字（最后一步写真行为，stance_v3 §10；null =「应用到编队」）；
     * what = 确认格说明里要应用的项（R12；null = 只写 label）
     */
    public record Pending(String kind, String order, String label, java.util.function.Consumer<Picked> confirm, Runnable back, String action, List<PanelCell.Line> what) {
        public Pending(String kind, String order, String label) {
            this(kind, order, label, null, null, null, null);
        }

        public Pending(String kind, String order, String label, java.util.function.Consumer<Picked> confirm, Runnable back) {
            this(kind, order, label, confirm, back, null, null);
        }

        public Pending(String kind, String order, String label, java.util.function.Consumer<Picked> confirm, Runnable back, String action) {
            this(kind, order, label, confirm, back, action, null);
        }

        Pending with(List<PanelCell.Line> what) {
            return new Pending(kind, order, label, confirm, back, action, List.copyOf(what));
        }
    }

    /** 第二层确认时选中的编队号（未编队池号 + 1–27）；all = 旗下全选 */
    public record Picked(Set<Integer> squads, boolean all) {
        public SquadScope scope() { return all ? SquadScope.ALL : SquadScope.of(squads); }
    }

    public static final class Ui {
        /** 这名玩家的首领界面对着的军队（StrikePanel.army）；每次取这份状态时对齐 */
        String faction = LeaderArmy.ROOT_KEYED;
        public final Set<String> picked = new LinkedHashSet<>();
        public final Set<Integer> squads = new TreeSet<>();
        /** pearl 选择模式里勾选的队员（pearl_crew §5） */
        final Set<UUID> crew = new LinkedHashSet<>();
        /** 队员登记视图：点过一次、等确认移除的队员 */
        UUID removing;
        public int page, squad = Squad.POOL_SOLDIER;
        public boolean owned;
        public boolean totemRecall = true;
        public Pending pending;
        public String mover;
        /** 每种两层任务上次确认的选择（守则 5：记住上次）：任务键 → 编队；全选另记 */
        final Map<String, Set<Integer>> remembered = new HashMap<>();
        public final Set<String> rememberedAll = new java.util.HashSet<>();
    }

    /** 任务键：同一种命令共用一份「上次的选择」 */
    static String key(Pending p) {
        return p.kind() + "/" + p.order() + "/" + (p.confirm() == null ? "" : p.label());
    }
    private static final Map<UUID, Ui> UI = new HashMap<>();
    public static Ui ui(ServerPlayer p) {
        Ui u = UI.computeIfAbsent(p.getUUID(), k -> new Ui());
        u.faction = StrikePanel.faction(p);
        return u;
    }
    public static void clear() { UI.clear(); }

    private final SimpleContainer inv;
    final View view;
    final Mode mode;
    private int pages = 1;
    final String[] heads = new String[HEADS];
    final int[] cells = new int[HEADS];
    final UUID[] crewAt = new UUID[HEADS];
    /** 成员页的模板缺额格（「缺 士兵」「缺 _slicee」）：点了从未编队池调 */
    private final boolean[] gapAt = new boolean[HEADS];

    private SquadPanel(int id, Inventory playerInv, ServerPlayer p, SimpleContainer inv, View view, Mode mode) {
        super(MenuType.GENERIC_9x6, id, playerInv, inv, 6, p);
        this.inv = inv;
        this.view = view;
        this.mode = mode;
        render();
    }
    private static void open(ServerPlayer p, View v, Mode m) {
        Ui u = ui(p);
        u.page = 0;
        PanelMenu.show(p, Component.literal(title(v, m, u)),
                (id, pi) -> new SquadPanel(id, pi, p, new SimpleContainer(PanelClick.SIZE), v, m));
    }
    /** 标题只写这一页做的操作（R16）：做什么写在确认格的说明里，不进标题 */
    public static String title(View v, Mode m, Ui u) {
        return switch (v) {
            case ASSIGN -> switch (m) {
                case BROWSE -> PanelTitle.SQUADS;
                case MOVE -> PanelTitle.MOVE_MEMBER;
                case PICK -> u.pending != null && u.pending.kind().equals("pearl") ? PanelTitle.PEARL_SQUADS : PanelTitle.PICK;
                case MERGE -> PanelTitle.MERGE;
            };
            case MEMBERS -> PanelTitle.MEMBERS;
            case NEW -> PanelTitle.NEW_SQUAD;
            case NORMAL -> PanelTitle.PICK_BOTS;
            case TEMPLATES -> PanelTitle.TEMPLATE_SQUAD;
            case CREW -> PanelTitle.CREW;
        };
    }
    public static void openMembers(ServerPlayer p, int squad) { ui(p).squad = squad; open(p, View.MEMBERS, Mode.BROWSE); }
    public static void openAssign(ServerPlayer p) { open(p, View.ASSIGN, Mode.BROWSE); }
    public static void openCrew(ServerPlayer p) { ui(p).removing = null; open(p, View.CREW, Mode.BROWSE); }
    /** 两层任务的选编队页：预选这种任务上次确认的选择（守则 5） */
    public static void openPick(ServerPlayer p, Pending pending) {
        Ui u = ui(p);
        String k = key(pending);
        openPick(p, pending, u.remembered.getOrDefault(k, Set.of()), u.rememberedAll.contains(k));
    }

    /** 可复用的第二层：预选这些编队（all = 旗下全选）再打开选编队界面 */
    public static void openPick(ServerPlayer p, Pending pending, Set<Integer> preselected, boolean all) {
        Ui u = ui(p);
        u.pending = pending;
        LeaderArmy army = StrikePanel.army(p);
        List<Integer> displayed = list(army, SquadOps.roster(army));
        select(u, all ? Selection.ALL : Selection.NONE, displayed);
        if (!all) for (int n : displayed) if (preselected.contains(n)) u.squads.add(n);
        open(p, View.ASSIGN, Mode.PICK);
    }

    public int pages() { return pages; }

    public void refresh() { render(); broadcastChanges(); }
    // 同首领面板一套点法（PanelClick）：这里的格都是选项 / 动作 / 入口，右键什么都不做，Shift + 左 = 左；空格（黑玻璃）不动
    @Override protected PanelClick.Kind kindAt(int slot) { return inv.getItem(slot).is(Items.BLACK_STAINED_GLASS_PANE) ? null : PanelClick.Kind.OPTION; }
    @Override protected boolean armyBound() { return true; }
    @Override protected boolean onClick(int slot, PanelClick.Click click) { return click(slot); }
    @Override protected void settle() { render(); sendAllDataToRemote(); }
    private LeaderArmy army() { return StrikePanel.army(viewer); }
    private String faction() { return army().faction; }
    private CommandResult send(LeaderDispatcher.Action a) {
        CommandResult r = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(viewer), a);
        LeaderDispatcher.notify(viewer, r);
        return r;
    }
    private boolean show(View v, Mode m) { open(viewer, v, m); return true; }
    private boolean members(int n) { ui(viewer).squad = n; return show(View.MEMBERS, Mode.BROWSE); }

    private boolean click(int slot) {
        Ui u = ui(viewer);
        if (slot == PREV || slot == NEXT) {
            if (pages > 1) u.page = PanelClick.turnPage(u.page, pages, slot);
            return false;
        }
        return switch (view) {
            case ASSIGN -> clickList(slot);
            case MEMBERS -> clickMembers(slot);
            case NEW -> slot == BACK6 ? show(View.ASSIGN, Mode.BROWSE)
                    : (slot == 0 || slot == 1) && firstEmpty() <= 0 ? refuse(NO_NUMBER)
                    : slot == 0 ? show(View.TEMPLATES, Mode.BROWSE)
                    : slot == 1 && startNormal();
            case NORMAL -> clickNormal(slot);
            case TEMPLATES -> clickTemplates(slot);
            case CREW -> clickCrew(slot);
        };
    }
    /** 点了做不了：动作栏写原因（「不可用：…」，和悬停第一行同一句，守则 15），面板不动 */
    private boolean refuse(String why) {
        LeaderNotify.result(viewer, false, StrikePanel.unavailable(why));
        return false;
    }

    public static final String NO_NUMBER = "没有空的编队编号：先解散或合并一队", CREW_OFFLINE = "队员离线，不能选";

    /** 选编队页最后一格做不了的原因（灰格悬停第一行与点击动作栏同一句）；能确认为 null */
    private String confirmProblem(Ui u) {
        if (pearlPick()) return u.squads.isEmpty() && u.crew.isEmpty() ? "先选编队或队员" : null;
        if (u.squads.isEmpty() || u.pending == null) return "先选编队";
        java.util.Set<Integer> selected = u.owned ? java.util.stream.IntStream.range(0, Squad.COUNT).boxed().collect(java.util.stream.Collectors.toSet()) : u.squads;
        if (TotemRecallPanel.picking(u)) return u.squads.stream().anyMatch(n -> !Squad.wraithPool(army().faction, n)) ? null : "所选编队不适用";
        if (u.pending.kind().equals("returnstage")) return stageReturnCount(u, selected) == 0 ? "所选编队没有已出兵的 Bot" : null;
        if (u.pending.kind().equals("withdraw")) return Dismissal.selectedForWithdrawal(army(), selected).isEmpty() ? "所选编队没有可遣散的 Bot" : null;
        if (u.pending.kind().equals("gate") || u.pending.kind().equals("stealth")) return StagedBots.stagedIn(army(), selected).isEmpty() ? "所选编队没有待命 Bot" : null;
        return null;
    }

    private int stageReturnCount(Ui u, Set<Integer> selected) {
        var server = viewer.level().getServer();
        if (!u.owned) return Dismissal.selectedForStageReturn(server, army(), selected).size();
        return StrikePanel.armies(viewer).stream().mapToInt(a -> Dismissal.selectedForStageReturn(server, a, selected).size()).sum();
    }

    /** 自由建队页确认格做不了的原因；能建为 null */
    private String normalProblem(Ui u) {
        return u.picked.isEmpty() ? "先选头像" : firstEmpty() < 1 ? NO_NUMBER : null;
    }
    private boolean startNormal() {
        ui(viewer).picked.clear();
        return show(View.NORMAL, Mode.BROWSE);
    }
    private boolean clickList(int slot) {
        Ui u = ui(viewer);
        if (slot == BACK6) {
            if (mode == Mode.MOVE || mode == Mode.MERGE) return show(View.MEMBERS, Mode.BROWSE);
            if (mode == Mode.PICK && u.pending != null && u.pending.back() != null) { u.pending.back().run(); return true; }
            if (pearlPick()) { PearlRodPanel.returnToRods(viewer); return true; }
            StrikePanel.openView(viewer, StrikePanel.View.MAIN);
            return true;
        }
        if (slot < HEADS && crewAt[slot] != null) {
            UUID id = crewAt[slot];
            ServerPlayer member = viewer.level().getServer().getPlayerList().getPlayer(id);
            if (member == null) return refuse(CREW_OFFLINE);
            boolean added = !u.crew.remove(id);
            if (added) u.crew.add(id);
            u.owned = false;
            LeaderNotify.actionBar(viewer, (added ? "已选 " : "取消 ") + member.getName().getString() + PanelClick.UNCONFIRMED);
            return false;
        }
        if (slot < HEADS) {
            int n = cells[slot];
            if (n == -2 && mode == Mode.BROWSE) return firstEmpty() > 0 ? show(View.NEW, Mode.BROWSE) : refuse(NO_NUMBER);
            if (n < 0 || !list(army(), SquadOps.roster(army())).contains(n)) return false;
            return switch (mode) {
                case BROWSE -> members(n);
                case PICK -> {
                    boolean added = !u.squads.remove(n);
                    if (added) u.squads.add(n);
                    u.owned = false;
                    LeaderNotify.actionBar(viewer, (added ? "已选 " : "取消 ") + SquadOps.label(n) + "（已选 " + u.squads.size() + " 队）");
                    yield false;
                }
                case MOVE -> moveOne(n);
                case MERGE -> mergeInto(n);
            };
        }
        if (mode == Mode.BROWSE) {
            if (slot == TPL_MGR) { StrikeTemplatePage.openTemplateList(viewer); return true; }
            if (slot == CREW_BTN) { openCrew(viewer); return true; }
        } else if (mode == Mode.PICK) {
            if (slot == RECALL_MODE && TotemRecallPanel.picking(u)) {
                u.totemRecall = !u.totemRecall;
                LeaderNotify.actionBar(viewer, "本次设置：" + SquadOrders.recallLabel(u.totemRecall) + PanelClick.UNCONFIRMED);
            }
            if (slot == OWNED_ALL) {
                select(u, Selection.ALL, list(army(), SquadOps.roster(army())));
                // 「旗下全选」含在线登记队员（作者 11-06）
                if (pearlPick()) for (NullCrew.Entry e : crewRow()) if (e.online() != null) u.crew.add(e.id());
                LeaderNotify.actionBar(viewer, "已全选" + PanelClick.UNCONFIRMED);
            }
            if (slot == CLEAR) { select(u, Selection.NONE, List.of()); LeaderNotify.actionBar(viewer, "已清空选择"); }
            if (slot == POOLS_ONLY) {
                select(u, Selection.POOLS, list(army(), SquadOps.roster(army())));
                LeaderNotify.actionBar(viewer, "已选所有未编队" + PanelClick.UNCONFIRMED);
            }
            if (slot == CONFIRM) {
                String no = confirmProblem(u);
                if (no == null && (!u.squads.isEmpty() || pearlPick() && !u.crew.isEmpty()) && u.pending != null) return confirmPick(u);
                return refuse(no != null ? no : "先选编队");
            }
        }
        return false;
    }

    /** 快捷选择替换整个集合，同时清掉不再适用的跨阵营全选标记。 */
    public static void select(Ui u, Selection choice, List<Integer> displayed) {
        u.squads.clear();
        u.crew.clear();
        u.owned = choice == Selection.ALL;
        if (choice == Selection.ALL) u.squads.addAll(displayed);
        else if (choice == Selection.POOLS) for (int n : displayed) if (Squad.isPool(n)) u.squads.add(n);
    }
    private boolean clickMembers(int slot) {
        Ui u = ui(viewer);
        if (slot == BACK6) return show(View.ASSIGN, Mode.BROWSE);
        if (slot == ORDERS_BTN) { SquadOrders.open(viewer, u.squad); return true; }
        if (slot == RENAME_BTN) return SquadRenamePanel.open(viewer, u.squad);
        if (slot < HEADS && heads[slot] != null && army().squadOf(heads[slot]) == u.squad) {
            u.mover = heads[slot];
            return show(View.ASSIGN, Mode.MOVE);
        }
        if (slot == DISBAND_BTN && !Squad.isPool(u.squad)) {
            if (send(LeaderDispatcher.Action.of(faction(), "disband", String.valueOf(u.squad))).ok()) return show(View.ASSIGN, Mode.BROWSE);
        }
        if (slot == MERGE_BTN && !Squad.isPool(u.squad)) return show(View.ASSIGN, Mode.MERGE);
        if (slot == AUTOFILL_BTN && SquadOps.custom(army().squads[u.squad])) {
            send(LeaderDispatcher.Action.of(faction(), "autofill", "toggle").at(String.valueOf(u.squad)));
            return show(View.MEMBERS, Mode.BROWSE);
        }
        if (slot < HEADS && gapAt[slot] && army().squads[u.squad].template == null) return refuse("这一格空着：没有模板的编队不补人");
        if (slot < HEADS && gapAt[slot] && army().squads[u.squad].template != null) {
            send(LeaderDispatcher.Action.of(faction(), "reinforce").at(String.valueOf(u.squad)));
            return false;
        }
        if (slot == VIEW_TPL && army().squads[u.squad].template != null) LeaderNotify.actionBar(viewer, "只读：模板内容在说明里");
        return false;
    }
    private boolean moveOne(int n) {
        Ui u = ui(viewer);
        if (u.mover == null || !army().members.containsKey(u.mover)) return false;
        String no = moverReason(n);
        if (no != null) return refuse(no);
        if (!send(LeaderDispatcher.Action.of(faction(), "assign", display(u.mover), Squad.isPool(n) ? "0" : String.valueOf(n))).ok()) return false;
        u.mover = null;
        return show(View.MEMBERS, Mode.BROWSE);
    }
    private String moverReason(int n) {
        Ui u = ui(viewer);
        if (u.mover == null || !army().members.containsKey(u.mover)) return "Bot 已不在场";
        if (army().squadOf(u.mover) == n) return "已在这一队";
        return moveReason(army().squads[n], SquadOps.roster(army()), u.mover);
    }
    private boolean mergeInto(int n) {
        Ui u = ui(viewer);
        String no = mergeReason(n);
        if (no != null) return refuse(no);
        int moved = 0, left = 0;
        for (String name : new ArrayList<>(army().members.keySet())) {
            if (army().squadOf(name) != u.squad) continue;
            if (moveReason(army().squads[n], SquadOps.roster(army()), name) != null) { left++; continue; }
            if (send(LeaderDispatcher.Action.of(faction(), "assign", display(name), String.valueOf(n))).ok()) moved++;
            else left++;
        }
        // 没有待上线预定时才清掉空来源队，避免把在途补兵的绑定丢掉。
        if (left == 0 && SquadOps.roster(army()).members(u.squad) == 0)
            send(LeaderDispatcher.Action.of(faction(), "disband", String.valueOf(u.squad)));
        LeaderNotify.actionBar(viewer, "已并入 " + moved + " 名，留在原队 " + left + " 名");
        return show(View.MEMBERS, Mode.BROWSE);
    }
    private String mergeReason(int n) {
        Ui u = ui(viewer);
        if (n == u.squad || Squad.isPool(n)) return "不能合并到来源队或未编队";
        SquadTemplates.Roster r = SquadOps.roster(army());
        for (String name : army().members.keySet())
            if (army().squadOf(name) == u.squad && moveReason(army().squads[n], r, name) == null) return null;
        return "没有符合空缺的成员";
    }
    private boolean clickNormal(int slot) {
        Ui u = ui(viewer);
        if (slot == BACK6) return show(View.NEW, Mode.BROWSE);
        if (slot < HEADS && heads[slot] != null) {
            boolean added = !u.picked.remove(heads[slot]);
            if (added) u.picked.add(heads[slot]);
            LeaderNotify.actionBar(viewer, (added ? "已选 " : "取消 ") + display(heads[slot]) + "（已选 " + u.picked.size() + " 名）");
            return false;
        }
        if (slot == CLEAR) { u.picked.clear(); LeaderNotify.actionBar(viewer, "已清空选择"); return false; }
        if (slot != CONFIRM) return false;
        if (normalProblem(u) != null) return refuse(normalProblem(u));
        int n = firstEmpty();
        boolean moved = false;
        for (String name : new ArrayList<>(u.picked)) if (army().members.containsKey(name))
            moved |= send(LeaderDispatcher.Action.of(faction(), "assign", display(name), String.valueOf(n))).ok();
        u.picked.clear();
        return moved && members(n);
    }
    private boolean clickTemplates(int slot) {
        if (slot == BACK6) return show(View.NEW, Mode.BROWSE);
        List<SquadTemplates.Template> l = SquadTemplates.of(viewer.getUUID(), faction());
        int n = firstEmpty();
        int template = ui(viewer).page * HEADS + slot;
        if (slot >= HEADS || template >= l.size()) return false;
        if (n < 1) return refuse("没有空的编队编号：先解散或合并一队");
        // 只占编号、绑定模板、从池里调合适的兵；缺的留作「缺 N」，到生成页补（作者 11-08）
        if (!send(LeaderDispatcher.Action.of(faction(), "squad", "new", l.get(template).name(), String.valueOf(n))).ok()) return false;
        return members(n);
    }
    private boolean confirmPick(Ui u) {
        String[] fs = selector(u);
        String label = LeaderDispatcher.groupLabel(fs[0], fs[1], squadsOf(u));
        Pending pd = u.pending;
        String k = key(pd);
        u.remembered.put(k, Set.copyOf(u.squads));
        if (u.owned) u.rememberedAll.add(k); else u.rememberedAll.remove(k);
        if (pd.confirm() != null) {
            pd.confirm().accept(new Picked(Set.copyOf(u.squads), u.owned));
            return true;
        }
        switch (pd.kind()) {
            case "returnstage" -> {
                var issuer = LeaderDispatcher.Issuer.of(viewer);
                if (!u.owned) send(new LeaderDispatcher.Action(fs[0], "returnstage", List.of(), fs[1]));
                else {
                    List<String> results = new ArrayList<>();
                    for (var a : StrikePanel.armies(viewer)) {
                        var result = LeaderDispatcher.dispatch(issuer, new LeaderDispatcher.Action(a.faction, "returnstage", List.of(), "all"));
                        results.add(StrikePanel.colon(StrikePanel.armyName(a)) + result.text());
                    }
                    LeaderNotify.actionBar(viewer, String.join(" / ", results));
                }
                StrikePanel.openView(viewer, StrikePanel.View.MAIN);
            }
            case "withdraw" -> {
                send(new LeaderDispatcher.Action(fs[0], "withdraw", List.of(), fs[1]));
                // 「全部」= 身上每支军队的全部（panel_tidy_1115）
                for (String f : BlockPreferencePage.alsoAll(viewer, u.owned ? SquadScope.ALL : SquadScope.NONE))
                    LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(viewer), new LeaderDispatcher.Action(f, "withdraw", List.of(), "all"));
                StrikePanel.openView(viewer, StrikePanel.View.MAIN);
            }
            case "pearl" -> PearlRodPanel.bindSelected(viewer, u.owned ? java.util.stream.IntStream.range(0, Squad.COUNT).boxed().collect(java.util.stream.Collectors.toSet()) : new java.util.HashSet<>(u.squads),
                    new LinkedHashSet<>(u.crew));
            case "stealth" -> StealthPanel.prepare(viewer, u.owned ? java.util.stream.IntStream.range(0, Squad.COUNT).boxed().collect(java.util.stream.Collectors.toSet()) : new java.util.HashSet<>(u.squads));
            default -> {
                viewer.closeContainer();
                LeaderClick.beginPick(viewer, pd.kind(), pd.order(), fs[0], fs[1], label, BlockPreferencePage.alsoAll(viewer, u.owned ? SquadScope.ALL : SquadScope.NONE));
            }
        }
        return true;
    }
    private boolean pearlPick() {
        Ui u = ui(viewer);
        return view == View.ASSIGN && mode == Mode.PICK && u.pending != null && u.pending.kind().equals("pearl");
    }
    /** 选编队界面的队员行：登记队员，在线的可选 */
    private List<NullCrew.Entry> crewRow() {
        return pearlPick() && LeaderArmy.ROOT_KEYED.equals(StrikePanel.faction(viewer))
                ? NullCrew.entries(viewer.level().getServer(), viewer.getUUID()) : List.of();
    }

    /** 队员登记视图（pearl_crew §4）：在线、非 bot、非首领的玩家，加上离线的已登记队员（离线的只能移除） */
    private List<NullCrew.Entry> crewCandidates() {
        MinecraftServer server = viewer.level().getServer();
        List<NullCrew.Entry> out = new ArrayList<>(NullCrew.entries(server, viewer.getUUID()));
        Set<UUID> listed = new java.util.HashSet<>();
        for (NullCrew.Entry e : out) listed.add(e.id());
        List<ServerPlayer> others = new ArrayList<>(server.getPlayerList().getPlayers());
        others.sort(Comparator.comparing(p -> p.getName().getString(), String.CASE_INSENSITIVE_ORDER));
        for (ServerPlayer p : others)
            if (p != viewer && !NullCrew.bot(p) && !listed.contains(p.getUUID())) out.add(new NullCrew.Entry(p.getUUID(), p.getName().getString(), p));
        return out;
    }
    private boolean clickCrew(int slot) {
        Ui u = ui(viewer);
        if (slot == BACK6) return show(View.ASSIGN, Mode.BROWSE);
        if (slot >= HEADS || crewAt[slot] == null) return false;
        UUID id = crewAt[slot];
        if (NullCrew.has(id)) {
            if (!id.equals(u.removing)) {
                u.removing = id;
                return refuse("再点一次：移除这名队员");
            }
            u.removing = null;
            LeaderNotify.actionBar(viewer, NullCrew.removeBy(viewer, id));
            return false;
        }
        u.removing = null;
        ServerPlayer target = viewer.level().getServer().getPlayerList().getPlayer(id);
        if (target == null) return refuse("对方离线，不能邀请");
        NullCrew.invite(viewer, target);
        return false;
    }

    public static final int CELL_EMPTY = -1, CREW_CELL = 1000;
    /**
     * 选编队排版：编队逐格排（值 = 列表下标）；队员（值 = CREW_CELL + 第几名）排在最后、另起一行（11-08 起没有「— 队员 —」类别牌，R14）。
     * 没有队员时逐格分页
     */
    public static List<int[]> pickLayout(int squads, int crew) {
        List<int[]> out = new ArrayList<>();
        int[] cur = null;
        int pos = HEADS;
        for (int i = 0; i < squads; i++) {
            if (pos >= HEADS) { cur = blankPage(); out.add(cur); pos = 0; }
            cur[pos++] = i;
        }
        if (crew > 0 && cur != null && pos % 9 != 0) pos += 9 - pos % 9;
        for (int k = 0; k < crew; k++) {
            if (cur == null || pos >= HEADS) { cur = blankPage(); out.add(cur); pos = 0; }
            cur[pos++] = CREW_CELL + k;
        }
        if (out.isEmpty()) out.add(blankPage());
        return out;
    }
    private static int[] blankPage() {
        int[] page = new int[HEADS];
        java.util.Arrays.fill(page, CELL_EMPTY);
        return page;
    }

    public static String[] selector(Ui u) {
        if (u.owned) return new String[]{null, "all"};
        List<String> t = new ArrayList<>();
        for (int n : Squad.ordered(u.squads)) t.add(Squad.token(u.faction == null ? LeaderArmy.ROOT_KEYED : u.faction, n));
        return new String[]{u.faction, String.join(",", t)};
    }
    private List<Squad> squadsOf(Ui u) {
        List<Squad> out = new ArrayList<>();
        for (int n : Squad.ordered(u.squads)) out.add(army().squads[n]);
        return out;
    }
    public static List<Integer> list(LeaderArmy army, SquadTemplates.Roster r) {
        List<Integer> out = new ArrayList<>();
        for (int n : Squad.poolNos(army.faction)) {
            String name = Squad.auxiliaryAccount(n);
            if (name == null || r.members(n) > 0 || army.members.containsKey(name.toLowerCase(java.util.Locale.ROOT))) out.add(n);
        }
        for (boolean template : new boolean[]{true, false})
            for (int n = 1; n <= Squad.NUMBERED; n++)
                if ((army.squads[n].template != null) == template && !SquadOps.empty(army, r, n)) out.add(n);
        return out;
    }
    /** 模板位校验也用于合并，每次成功分配后重读 roster，避免同一批成员挤进最后一个空位。 */
    public static String moveReason(Squad sq, SquadTemplates.Roster r, String name) {
        var seat = StagedBots.placement(name);
        return seat == null ? "成员已离场" : moveReason(sq, r, seat);
    }
    public static String moveReason(Squad sq, SquadTemplates.Roster r, io.github.noncontextual.playerecho.unit.Placement seat) {
        if (Squad.isPool(sq.no))
            return sq.no == r.pool(seat) ? null : "不是它的未编队位置";
        if (sq.template == null) return null;
        if (r.rows(sq).stream().noneMatch(row -> r.matches(sq, row, seat)))
            return seat.troop() ? "兵种不符" : "人物位不符";
        return SquadTemplates.vacancies(sq, r).stream().anyMatch(gap -> r.matches(sq, gap.row(), seat)) ? null : "已满";
    }
    private int firstEmpty() {
        SquadTemplates.Roster r = SquadOps.roster(army());
        for (int n = 1; n <= Squad.NUMBERED; n++) if (SquadOps.empty(army(), r, n)) return n;
        return -1;
    }
    private String display(String name) {
        BotUnit u = NullArmy.units().get(name);
        ServerPlayer p = u == null ? null : viewer.level().getServer().getPlayerList().getPlayer(u.id);
        return p == null ? name : p.getName().getString();
    }

    private void render() {
        for (int i = 0; i < 54; i++) inv.setItem(i, StrikePanel.filler());
        java.util.Arrays.fill(heads, null);
        java.util.Arrays.fill(cells, -1);
        java.util.Arrays.fill(crewAt, null);
        java.util.Arrays.fill(gapAt, false);
        switch (view) {
            case ASSIGN -> renderList();
            case CREW -> renderCrew();
            case MEMBERS, NORMAL -> renderHeads();
            case NEW -> {
                inv.setItem(0, StrikePanel.cell(Items.FILLED_MAP, "模板队", ChatFormatting.AQUA).left("选择模板").build());
                inv.setItem(1, StrikePanel.cell(Items.CHEST, "普通队", ChatFormatting.AQUA).left("多选头像").build());
            }
            case TEMPLATES -> renderTemplates();
        }
        navigation();
    }
    private void navigation() {
        Ui u = ui(viewer);
        if (view != View.NEW) PanelClick.renderPages(inv, view.rows, u.page, pages);
        inv.setItem(BACK6, back(pearlPick() ? PearlRodPanel.fromHand(viewer) ? "游戏" : "选择钓竿"
                : view == View.ASSIGN && mode == Mode.PICK && ui(viewer).pending != null && ui(viewer).pending.back() != null ? "上一层"
                : view == View.ASSIGN && (mode == Mode.BROWSE || mode == Mode.PICK) ? "首领面板" : "上一层"));
    }
    private void page(int total) {
        pages = Math.max(1, (total + HEADS - 1) / HEADS);
        ui(viewer).page = Math.clamp(ui(viewer).page, 0, pages - 1);
    }
    private void renderList() {
        Ui u = ui(viewer);
        LeaderArmy army = army();
        SquadTemplates.Roster r = SquadOps.roster(army);
        List<Integer> ns = list(army, r);
        List<Map.Entry<String, ServerPlayer>> roster = roster();
        if (mode == Mode.BROWSE) ns.add(-2);
        List<NullCrew.Entry> crew = crewRow();
        Set<UUID> registered = new java.util.HashSet<>();
        for (NullCrew.Entry e : crew) registered.add(e.id());
        u.crew.retainAll(registered);
        List<int[]> layout = pickLayout(ns.size(), crew.size());
        pages = layout.size();
        u.page = Math.clamp(u.page, 0, pages - 1);
        int[] at = layout.get(u.page);
        for (int i = 0; i < HEADS; i++) {
            if (at[i] == CELL_EMPTY) continue;
            if (at[i] >= CREW_CELL) {
                NullCrew.Entry e = crew.get(at[i] - CREW_CELL);
                crewAt[i] = e.id();
                inv.setItem(i, crewCell(e, u.crew.contains(e.id())));
                continue;
            }
            int n = ns.get(at[i]);
            cells[i] = n;
            if (n == -2) {
                int empty = firstEmpty(), free = 0;
                for (int j = 1; j <= Squad.NUMBERED; j++) if (SquadOps.empty(army, r, j)) free++;
                PanelCell add = StrikePanel.cell(empty > 0 ? Items.EMERALD : Items.GRAY_STAINED_GLASS_PANE, "＋ 新建编队", ChatFormatting.AQUA)
                        .kv("类型", "模板队或普通队", PanelCell.Tone.VALUE).kv("空编号", String.valueOf(free), PanelCell.Tone.count(free));
                inv.setItem(i, (empty > 0 ? add.left("新建") : add.unavailable(NO_NUMBER)).build());
                continue;
            }
            boolean on = mode == Mode.PICK && u.squads.contains(n);
            String reason = mode == Mode.MOVE ? moverReason(n)
                    : mode == Mode.MERGE ? mergeReason(n) : null;
            String prefix = reason != null ? "不可放入：" : on ? "✔ " : "";
            PanelCell card;
            if (Squad.isPool(n)) {
                int k = Squad.pools(army.faction).indexOf(Squad.poolInfo(army.faction, n));
                card = poolCard(viewer.level().getServer(), army, r, k, prefix, on, reason != null);
            } else card = squadCard(army, r, n, prefix, on, reason != null);
            card.prepend(PanelCell.text().intro(Squad.isPool(n) ? "尚未编入固定编队的待命与在场 Bot" : "固定编队成员与当前状态"));
            addLocation(card, n, roster);
            if (Squad.isPool(n)) {
                int idle = 0, busy = 0;
                for (Map.Entry<String, ServerPlayer> e : roster) if (army.squadOf(e.getKey()) == n) {
                    BotUnit unit = NullArmy.units().get(e.getKey());
                    Squad sq = army.squads[n];
                    UnitOrders.Pts pts = army.points.get(e.getKey());
                    if (unit != null && unit.idleGate && !unit.command.held() && unit.engagedTarget() == null
                            && sq.state.temp() == null && sq.state.order().type().equals("follow") && sq.state.order().squad() == 0
                            && (pts == null || !pts.travel)) idle++;
                    else busy++;
                }
                card.kv("空闲", String.valueOf(idle), PanelCell.Tone.count(idle)).kv("非空闲", String.valueOf(busy), PanelCell.Tone.count(busy));
                int waiting = r.members(n) - idle - busy;
                if (waiting > 0) card.kv("待上线", String.valueOf(waiting), PanelCell.Tone.VALUE);
            }
            if (reason != null) card.unavailable(reason);
            else card.left(switch (mode) {
                case BROWSE -> "打开";
                case PICK -> on ? "取消选中" : "选中";
                case MOVE -> "换到这一队";
                case MERGE -> "合并到这一队";
            });
            inv.setItem(i, card.build());
        }
        if (mode == Mode.BROWSE) {
            inv.setItem(TPL_MGR, StrikePanel.cell(Items.CARTOGRAPHY_TABLE, "模板设置", ChatFormatting.AQUA)
                    .kv("闲散 Bot 补缺", army.idlefill ? "开" : "关", PanelCell.Tone.of(army.idlefill)).left("打开").build());
            int crewN = NullCrew.ids().size();
            inv.setItem(CREW_BTN, StrikePanel.cell(Items.PLAYER_HEAD, "队员登记", ChatFormatting.AQUA).intro("登记的玩家可以由首领用珍珠投送")
                    .kv("已登记", crewN + " 人", PanelCell.Tone.count(crewN)).left("打开").build());
        } else if (mode == Mode.PICK) {
            inv.setItem(OWNED_ALL, StrikePanel.cell(Items.NETHER_STAR, "全选", ChatFormatting.GOLD).glint(u.owned)
                    .kv("范围", pearlPick() ? "你名下全部军队的队伍及未编队池，含在线队员" : "你名下全部军队的队伍及未编队池", PanelCell.Tone.VALUE).left("选中全部").build());
            inv.setItem(CLEAR, StrikePanel.cell(Items.BARRIER, "全不选", ChatFormatting.YELLOW).left("清空选择").build());
            inv.setItem(POOLS_ONLY, StrikePanel.cell(Items.HOPPER, "所有未编队", ChatFormatting.YELLOW).left("选中本军的所有未编队").build());
            if (TotemRecallPanel.picking(u)) inv.setItem(RECALL_MODE, StrikePanel.stateCell(Items.TOTEM_OF_UNDYING, "本次设置", SquadOrders.recallLabel(u.totemRecall),
                    PanelCell.Tone.of(u.totemRecall), u.totemRecall).intro("确认后才应用到所选编队").left("改为" + SquadOrders.recallLabel(!u.totemRecall)).build());
            inv.setItem(CONFIRM, confirmPickButton(u));
        }
    }
    /** 确认格说明（R12）：要应用的项（调用方给的 what，没给 = label） */
    private static PanelCell applies(PanelCell c, Pending p) {
        return p.what() == null ? c.kv("做什么", p.label(), PanelCell.Tone.VALUE) : c.rows(p.what());
    }
    /** 「已选 N 队」：全选时按列出的全部编队与未编队池数 */
    private PanelCell picked(PanelCell c, Ui u) {
        int n = u.owned ? list(army(), SquadOps.roster(army())).size() : u.squads.size();
        return c.kv("已选", n + " 队", PanelCell.Tone.count(n));
    }

    private ItemStack confirmPickButton(Ui u) {
        if (pearlPick()) return confirmPearlButton(u);
        if (u.squads.isEmpty() || u.pending == null)
            return StrikePanel.cell(Items.GRAY_STAINED_GLASS_PANE, action(u.pending), ChatFormatting.DARK_GRAY).unavailable(confirmProblem(u))
                    .kv("当前", "未选编队", PanelCell.Tone.PLAIN).build();
        String[] fs = selector(u);
        java.util.Set<Integer> selected = u.owned ? java.util.stream.IntStream.range(0, Squad.COUNT).boxed().collect(java.util.stream.Collectors.toSet()) : u.squads;
        if (TotemRecallPanel.picking(u)) {
            boolean eligible = u.squads.stream().anyMatch(n -> !Squad.wraithPool(army().faction, n));
            String action = PanelFlow.totem(u.totemRecall);
            PanelCell c = StrikePanel.cell(eligible ? Items.EMERALD : Items.GRAY_STAINED_GLASS_PANE, action, eligible ? ChatFormatting.GREEN : ChatFormatting.GRAY);
            if (eligible) c.left("应用并返回首领面板");
            else c.unavailable(confirmProblem(u));
            return picked(c.kv("范围", LeaderDispatcher.groupLabel(fs[0], fs[1], squadsOf(u)), PanelCell.Tone.VALUE)
                    .intro("仅 NULL 生效，Wraith、_slicee 不触发").intro("Wraith 未编队池不应用"), u).build();
        }
        if (u.pending.kind().startsWith("deploy-config-"))
            return picked(StrikePanel.cell(Items.EMERALD, PanelFlow.SAVE_SCOPE, ChatFormatting.GREEN).intro("只保存范围，不出兵").left("保存并返回出兵设置"), u).build();
        if (u.pending.kind().equals("returnstage")) {
            int count = stageReturnCount(u, selected);
            if (count == 0) return picked(StrikePanel.cell(Items.GRAY_STAINED_GLASS_PANE, PanelFlow.RETURN_STAGE, ChatFormatting.GRAY)
                    .unavailable("所选编队没有已出兵的 Bot"), u).build();
            return StrikePanel.cell(Items.ENDER_CHEST, PanelFlow.returnStage(count), ChatFormatting.AQUA)
                    .kv("范围", LeaderDispatcher.groupLabel(fs[0], fs[1], squadsOf(u)), PanelCell.Tone.VALUE).kv("补给", "恢复 Kit、生命与饱食", PanelCell.Tone.VALUE)
                    .left("确认并返回首领面板").build();
        }
        if (u.pending.kind().equals("withdraw")) {
            int count = Dismissal.selectedForWithdrawal(army(), selected).size();
            if (count == 0) return picked(StrikePanel.cell(Items.GRAY_STAINED_GLASS_PANE, PanelFlow.withdraw(0), ChatFormatting.GRAY).unavailable(confirmProblem(u)), u).build();
            return picked(StrikePanel.cell(Items.OAK_DOOR, PanelFlow.withdraw(count), ChatFormatting.YELLOW).intro("所选 Bot 退出游戏，保留模板").left("遣散并回到首领面板"), u).build();
        }
        if (u.pending.kind().equals("gate")) {
            var staged = StagedBots.stagedIn(army(), selected);
            if (staged.isEmpty()) return picked(StrikePanel.cell(Items.GRAY_STAINED_GLASS_PANE, PanelFlow.deploy(0), ChatFormatting.GRAY).unavailable(confirmProblem(u)), u).build();
            return picked(StrikePanel.cell(Items.NETHERITE_SWORD, PanelFlow.deploy(staged.size()), ChatFormatting.GREEN)
                    .intro("只送所选编队的待命 Bot").intro("没选的编队留在待命区").left("出兵并回到首领面板"), u).build();
        }
        if (u.pending.kind().equals("stealth")) {
            var staged = StagedBots.stagedIn(army(), selected);
            if (staged.isEmpty()) return picked(StrikePanel.cell(Items.GRAY_STAINED_GLASS_PANE, PanelFlow.assign(0), ChatFormatting.GRAY).unavailable(confirmProblem(u)), u).build();
            int pending = (int) staged.stream().filter(name -> !NullArmy.units().containsKey(name)).count();
            int deployed = Math.max(0, Dismissal.selectedForWithdrawal(army(), selected).size() - staged.size());
            return picked(StrikePanel.cell(Items.GOAT_HORN, PanelFlow.assign(staged.size()), ChatFormatting.GREEN)
                    .kv("待上线", pending + " 名", PanelCell.Tone.count(pending)).kv("忽略已出兵", deployed + " 名", PanelCell.Tone.count(deployed))
                    .intro("不包含后来补入的 Bot").left("分配并回到首领面板"), u).build();
        }
        PanelCell c = StrikePanel.cell(Items.EMERALD, action(u.pending), ChatFormatting.GREEN)
                .left(action(u.pending) + (action(u.pending).startsWith(PanelFlow.NEXT) ? "" : "并回到首领面板"));
        return picked(applies(c, u.pending).kv("对谁", LeaderDispatcher.groupLabel(fs[0], fs[1], squadsOf(u)), PanelCell.Tone.VALUE), u).build();
    }

    /** 选编队页最后一格的名字：调用方给的真行为（stance_v3 §10），没给 =「应用到编队」 */
    public static String action(Pending p) {
        return p == null || p.action() == null ? PanelFlow.APPLY : p.action();
    }
    /** 珍珠炮绑定 v2（pearl_crew §2）：只记编队号和队员，发射时才取当刻的待命兵 */
    private ItemStack confirmPearlButton(Ui u) {
        if (u.squads.isEmpty() && u.crew.isEmpty())
            return StrikePanel.cell(Items.GRAY_STAINED_GLASS_PANE, PanelFlow.BIND, ChatFormatting.DARK_GRAY).unavailable(confirmProblem(u))
                    .kv("当前", "未选编队或队员", PanelCell.Tone.PLAIN).build();
        Set<Integer> selected = u.owned ? java.util.stream.IntStream.range(0, Squad.COUNT).boxed().collect(java.util.stream.Collectors.toSet()) : u.squads;
        int staged = u.squads.isEmpty() ? 0 : StagedBots.stagedIn(army(), selected).size();
        PanelCell.Line line = pearlLine(u.squads.isEmpty() ? null : u.owned ? "旗下全部编队" : LeaderDispatcher.groupLabel(u.faction, selector(u)[1], squadsOf(u)), staged, u.crew.size());
        return StrikePanel.cell(Items.FISHING_ROD, PanelFlow.BIND, ChatFormatting.GREEN).left("绑定并回到首领面板")
                .rows(List.of(line)).intro("发射时取所选编队当刻的待命 Bot").build();
    }
    /** 珍珠绑定确认格的一行（作者 11-08 例）：「出 32 人：第 1、3 队 30 名 + 队员 2 名」；squads 为 null = 没选编队 */
    public static PanelCell.Line pearlLine(String squads, int staged, int crew) {
        String parts = squads == null ? "队员 " + crew + " 名" : squads + " " + staged + " 名" + (crew > 0 ? " + 队员 " + crew + " 名" : "");
        return PanelCell.Line.kv("出 " + (staged + crew) + " 人", parts, PanelCell.Tone.VALUE);
    }

    private ItemStack crewCell(NullCrew.Entry e, boolean on) {
        if (e.online() == null)
            return StrikePanel.cell(Items.GRAY_STAINED_GLASS_PANE, e.name(), ChatFormatting.DARK_GRAY).unavailable(CREW_OFFLINE).kv("分类", "队员", PanelCell.Tone.VALUE).build();
        PanelCell cell = PanelHeads.cell(KitIcons.playerHead(e.online()), PanelHeads.name(e.online()), on, ChatFormatting.YELLOW)
                .left(on ? "取消选中" : "选中").kv("分类", "队员", PanelCell.Tone.VALUE);
        if (WorldScope.same(e.online(), viewer)) {
            long d = Math.round(e.online().distanceTo(viewer));
            cell.kv("距离", d + " 格", PanelCell.Tone.count(d));
        } else cell.kv("维度", worldLabel(WorldScope.id(e.online())) + "（发射时须同一维度）", PanelCell.Tone.VALUE);
        return cell.build();
    }
    private void renderCrew() {
        Ui u = ui(viewer);
        List<NullCrew.Entry> all = crewCandidates();
        page(all.size());
        for (int i = 0; i < HEADS && u.page * HEADS + i < all.size(); i++) {
            NullCrew.Entry e = all.get(u.page * HEADS + i);
            boolean registered = NullCrew.has(e.id()), confirming = e.id().equals(u.removing);
            String act = registered ? confirming ? "再点一次确认移除" : "移除（点两次）" : "邀请（对方聊天栏确认，60 秒内有效）";
            String reg = registered ? "队员" : "未登记";
            ItemStack head = e.online() == null
                    ? StrikePanel.cell(Items.GRAY_STAINED_GLASS_PANE, e.name(), ChatFormatting.DARK_GRAY)
                    .kv("登记", reg, PanelCell.Tone.VALUE).kv("在线状态", "离线", PanelCell.Tone.VALUE).left(act).build()
                    : PanelHeads.cell(KitIcons.playerHead(e.online()), PanelHeads.name(e.online()), false, registered ? ChatFormatting.YELLOW : ChatFormatting.WHITE)
                    .left(act).kv("登记", reg, PanelCell.Tone.VALUE).kv("在线状态", "在线", PanelCell.Tone.VALUE).build();
            inv.setItem(i, head);
            crewAt[i] = e.id();
        }
        if (all.isEmpty()) inv.setItem(0, StrikePanel.cell(Items.BARRIER, "没有可邀请的玩家", ChatFormatting.GRAY).intro("在线、不是 Bot、不是首领的玩家才会列出").build());
        inv.setItem(CREW_HELP, StrikePanel.cell(Items.KNOWLEDGE_BOOK, "说明", ChatFormatting.AQUA).intro("仅查看")
                .intro("登记即同意由首领用珍珠投送").intro("队员不指挥 Bot；加入 sr_army 队伍后，Bot 不会攻击他").intro("本人退出 /playerecho crew leave").build());
    }

    private List<Map.Entry<String, ServerPlayer>> roster() {
        MinecraftServer server = viewer.level().getServer();
        List<Map.Entry<String, ServerPlayer>> l = new ArrayList<>();
        for (String name : army().members.keySet()) {
            BotUnit unit = NullArmy.units().get(name);
            ServerPlayer p = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
            if (p != null) l.add(Map.entry(name, p));
        }
        List<Integer> order = list(army(), SquadOps.roster(army()));
        l.sort(Comparator.<Map.Entry<String, ServerPlayer>>comparingInt(e -> order.indexOf(army().squadOf(e.getKey())))
                .thenComparingInt(e -> rankOrder(e.getKey())).thenComparing(e -> e.getValue().getName().getString(), String.CASE_INSENSITIVE_ORDER));
        return l;
    }
    private static int rankOrder(String name) {
        BotUnit u = NullArmy.units().get(name);
        int i = u == null || !u.spec.placement().troop() ? -1 : Squad.families(u.faction()).indexOf(Squad.family(u.spec.bot()));
        return i < 0 ? Squad.MAX_POOLS : i;
    }
    private void renderHeads() {
        Ui u = ui(viewer);
        List<Map.Entry<String, ServerPlayer>> all = roster();
        Set<String> present = new java.util.HashSet<>();
        for (Map.Entry<String, ServerPlayer> e : all) present.add(e.getKey());
        u.picked.retainAll(present);
        if (view == View.MEMBERS) all.removeIf(e -> army().squadOf(e.getKey()) != u.squad);
        List<ItemStack> stacks = new ArrayList<>();
        List<String> names = new ArrayList<>();
        List<Boolean> gaps = new ArrayList<>();
        for (Map.Entry<String, ServerPlayer> e : all) {
            String key = e.getKey(); ServerPlayer p = e.getValue(); BotUnit unit = NullArmy.units().get(key);
            boolean on = view == View.NORMAL && u.picked.contains(key);
            PanelCell cell = PanelHeads.cell(KitIcons.playerHead(p), PanelHeads.name(p), on, ChatFormatting.YELLOW)
                    .left(view == View.NORMAL ? on ? "取消选中" : "选中" : "换队");
            String kit = unit == null ? null : unit.equipment.kit(p);
            if (unit == null || !unit.spec.placement().troop()) {
                cell.kv("分类", unit != null && unit.spec.placement().auxiliary() ? "人物（外援）" : "人物", PanelCell.Tone.VALUE);
            }
            else cell.kv("兵种", Squad.familyLabel(Squad.family(unit.spec.bot())), PanelCell.Tone.VALUE);
            if (unit != null && Perm.op(viewer)) {
                cell.kv("Kit", kit, PanelCell.Tone.VALUE);
                double base = unit.habits.profile().num("tier.base", 1), lv = io.github.noncontextual.playerecho.army.Proficiencies.levelOf(base);
                // unit tier 能把内部值钉到 0–3 任意处；超出等级 1–5 的照实写内部值，不编一个等级 7 出来
                String level = lv == 0 || lv >= io.github.noncontextual.playerecho.army.Proficiencies.MIN_LEVEL && lv <= io.github.noncontextual.playerecho.army.Proficiencies.MAX_LEVEL
                        ? io.github.noncontextual.playerecho.army.Proficiencies.label(lv) : "内部值 " + LeaderClick.num(base) + "（超出 T" + io.github.noncontextual.playerecho.army.Proficiencies.MIN_LEVEL + "–T" + io.github.noncontextual.playerecho.army.Proficiencies.MAX_LEVEL + "，由命令单独设置）";
                cell.kv("熟练度等级", level, PanelCell.Tone.ofValue(level));
            }
            cell.kv("血量", LeaderClick.num(p.getHealth()) + "/" + LeaderClick.num(p.getMaxHealth()), PanelCell.Tone.VALUE);
            int squad = army().squadOf(key);
            String namedPool = namedPoolTitle(squad), team = namedPool != null ? namedPool : army().squads[squad].displayName();
            cell.kv("所在编队", team, PanelCell.Tone.ofValue(team));
            UnitOrders.Pts pts = army().points.get(key);
            String doing = unit != null && unit.engagedTarget() != null ? "交战" : unit != null && unit.command.held() ? "待命"
                    : pts != null && pts.travel ? "赶路" : SquadOps.orderLabel(army().squads[squad].state.order());
            cell.kv("正在做", doing, PanelCell.Tone.ofValue(doing));
            if (WorldScope.same(p, viewer)) {
                long d = Math.round(p.distanceTo(viewer));
                cell.kv("距离", d + " 格", PanelCell.Tone.count(d));
            } else cell.kv("维度", worldLabel(WorldScope.id(p)), PanelCell.Tone.VALUE);
            ItemStack head = cell.build();
            stacks.add(head); names.add(key); gaps.add(false);
        }
        Squad sq = army().squads[u.squad];
        if (view == View.MEMBERS && sq.template != null) {
            SquadTemplates.Roster r = SquadOps.roster(army());
            for (var vacancy : SquadTemplates.vacancies(sq, r)) {
                String rank = vacancy.row().aux() == null ? Squad.familyLabel(Squad.family(vacancy.row().bot())) : null;
                if (rank != null) {
                    stacks.add(StrikePanel.cell(Items.GRAY_STAINED_GLASS_PANE, "缺 " + rank, ChatFormatting.GRAY).kv("补兵", "从" + rank + "池调入", PanelCell.Tone.VALUE)
                            .kv("池里没有", "去生成界面补兵", PanelCell.Tone.VALUE).left("从未编队池调入").build()); names.add(null); gaps.add(true);
                    continue;
                }
                String id = vacancy.row().aux();
                if (id == null) continue;
                Integer at = r.person.get(id);
                boolean away = at != null && at != sq.no && !Squad.isPool(at);
                PanelCell gap = StrikePanel.cell(Items.GRAY_STAINED_GLASS_PANE, "缺 " + SquadTemplates.personName(id), ChatFormatting.GRAY);
                stacks.add((away ? gap.intro("仅查看").kv("所在", "第 " + at + " 队", PanelCell.Tone.VALUE)
                        : gap.kv("补兵", "从人物单人队调入", PanelCell.Tone.VALUE).kv("池里没有", "去生成界面补兵", PanelCell.Tone.VALUE).left("从未编队调入")).build());
                names.add(null); gaps.add(!away);
            }
        }
        page(stacks.size());
        for (int i = 0; i < HEADS && u.page * HEADS + i < stacks.size(); i++) {
            int j = u.page * HEADS + i;
            inv.setItem(i, stacks.get(j)); heads[i] = names.get(j); gapAt[i] = gaps.get(j);
        }
        if (view == View.NORMAL) {
            inv.setItem(CLEAR, StrikePanel.cell(Items.BARRIER, "全不选", ChatFormatting.YELLOW).left("清空已选头像").build());
            PanelCell confirm = StrikePanel.cell(u.picked.isEmpty() || firstEmpty() < 1 ? Items.GRAY_STAINED_GLASS_PANE : Items.EMERALD,
                    "确认建队（已选 " + u.picked.size() + " 人）", ChatFormatting.AQUA).kv("编号", firstEmpty() < 1 ? "已用完" : String.valueOf(firstEmpty()), PanelCell.Tone.VALUE);
            inv.setItem(CONFIRM, (normalProblem(u) != null ? confirm.unavailable(normalProblem(u)) : confirm.left("建队")).build());
        } else {
            inv.setItem(ORDERS_BTN, StrikePanel.cell(Items.COMPASS, "本队命令", ChatFormatting.AQUA).kv("范围", SquadOps.label(u.squad), PanelCell.Tone.VALUE).left("打开").build());
            if (!Squad.isPool(u.squad)) {
                inv.setItem(DISBAND_BTN, StrikePanel.cell(Items.SHEARS, "解散编队", ChatFormatting.YELLOW).kv("成员", "回到各兵种池", PanelCell.Tone.VALUE).left("解散").build());
                inv.setItem(MERGE_BTN, StrikePanel.cell(Items.SLIME_BALL, "合并进…", ChatFormatting.AQUA).kv("目标", "普通队或模板队", PanelCell.Tone.VALUE)
                        .kv("不符编制", "留在原队", PanelCell.Tone.VALUE).left("选择目标队").build());
                inv.setItem(RENAME_BTN, StrikePanel.cell(Items.NAME_TAG, "编队命名", ChatFormatting.AQUA).kv("编队", sq.displayName(), PanelCell.Tone.VALUE)
                        .kv("经验费用", "无", PanelCell.Tone.PLAIN).left("打开铁砧").build());
            }
            if (sq.template != null) {
                inv.setItem(AUTOFILL_BTN, StrikePanel.cell(Items.REDSTONE_TORCH, "自动补兵", ChatFormatting.AQUA).glint(sq.autofill)
                        .intro("只补这一队：每 2 分钟按缺额生成，从地狱门出来").kv("当前", sq.autofill ? "开" : "关", PanelCell.Tone.of(sq.autofill)).left("开 / 关").build());
                inv.setItem(VIEW_TPL, StrikeTemplatePage.templateKv(StrikePanel.cell(Items.FILLED_MAP, "看模板", ChatFormatting.AQUA).intro("仅查看"), army().faction, new SquadTemplates.Template(sq.template.tpl().name(), SquadTemplates.effective(sq)), 1, 1, false).build());
            }
        }
    }
    private void addLocation(PanelCell out, int n, List<Map.Entry<String, ServerPlayer>> roster) {
        Map<String, List<ServerPlayer>> byWorld = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, ServerPlayer> e : roster) if (army().squadOf(e.getKey()) == n)
            byWorld.computeIfAbsent(WorldScope.id(e.getValue()), k -> new ArrayList<>()).add(e.getValue());
        String here = WorldScope.id(viewer);
        if (byWorld.keySet().stream().anyMatch(world -> !world.equals(here)))
            out.kv("维度", String.join("、", byWorld.keySet().stream().map(SquadPanel::worldLabel).toList()), PanelCell.Tone.VALUE);
        for (Map.Entry<String, List<ServerPlayer>> e : byWorld.entrySet()) {
            if (!e.getKey().equals(here)) continue;
            double x = 0, y = 0, z = 0;
            for (ServerPlayer p : e.getValue()) { x += p.getX(); y += p.getY(); z += p.getZ(); }
            int count = e.getValue().size();
            double dx = x / count - viewer.getX(), dy = y / count - viewer.getY(), dz = z / count - viewer.getZ();
            out.kv("距离", Math.round(Math.sqrt(dx * dx + dy * dy + dz * dz)) + " 格", PanelCell.Tone.VALUE);
        }
    }
    static String worldLabel(String world) {
        return switch (world) {
            case "minecraft:overworld" -> "主世界";
            case "minecraft:the_nether" -> "下界";
            case "minecraft:the_end" -> "末地";
            default -> world;
        };
    }
    private void renderTemplates() {
        List<SquadTemplates.Template> l = SquadTemplates.of(viewer.getUUID(), faction());
        page(l.size());
        int start = ui(viewer).page * HEADS;
        for (int slot = 0; slot < HEADS && start + slot < l.size(); slot++) {
            int i = start + slot;
            inv.setItem(slot, StrikeTemplatePage.templateKv(StrikePanel.cell(Items.FILLED_MAP, "模板：" + l.get(i).name(), ChatFormatting.AQUA).left("用这个模板建队"),
                    army().faction, l.get(i), 1, 1, false).build());
        }
        if (l.isEmpty()) inv.setItem(0, StrikePanel.cell(Items.MAP, "没有模板", ChatFormatting.GRAY).kv("入口", "编队底行模板设置", PanelCell.Tone.VALUE).build());
    }

    private static ItemStack back(String to) {
        return PanelClick.backCell("回到" + to).build();
    }

    // ---------------- 队伍卡片（squad_menu_v2 §6） ----------------

    /**
     * 名称只标队号；模板、人数与编制只在正文出现。状态行复用 SquadOps，避免卡片和状态格各算一份缺额。
     */
    static ItemStack squadCell(LeaderArmy army, SquadTemplates.Roster r, int n, String prefix, boolean selected, boolean off, String leftClick) {
        PanelCell c = squadCard(army, r, n, prefix, selected, off);
        return (leftClick == null ? c : c.left(leftClick)).build();
    }

    private static PanelCell squadCard(LeaderArmy army, SquadTemplates.Roster r, int n, String prefix, boolean selected, boolean off) {
        Squad sq = army.squads[n];
        boolean empty = sq.template == null && r.members(n) == 0;
        String name = prefix + sq.displayName(); // 守则 16
        ChatFormatting color = selected ? ChatFormatting.GREEN : empty || off ? ChatFormatting.DARK_GRAY : ChatFormatting.AQUA;
        ItemStack head = namedPoolHead(army, n);
        Item icon = empty || off ? Items.GRAY_STAINED_GLASS_PANE : (sq.template == null ? Items.CHEST : Items.FILLED_MAP);
        PanelCell c = head != null ? headCard(head, namedPoolTitle(n), selected, color) : StrikePanel.cell(icon, name, color).count(n).glint(selected);
        return lore(c, army, r, sq);
    }

    /**
     * 未编队池统一显示一个物品。编号编队的队号由 squadCell 显示。
     */
    private static PanelCell poolCard(MinecraftServer server, LeaderArmy army, SquadTemplates.Roster r, int k, String prefix, boolean selected, boolean off) {
        Squad.Pool pool = Squad.pools(army.faction).get(k);
        int pl = pool.no();
        ItemStack head = namedPoolHead(army, pl);
        ItemStack icon = off ? new ItemStack(Items.GRAY_STAINED_GLASS_PANE) : io.github.noncontextual.playerecho.army.PresetCatalog.unitIcon(server, pool.family() == null ? null : new io.github.noncontextual.playerecho.army.Roster(army.faction, army.preset(), true).bot(pool.family()));
        PanelCell c = head != null ? headCard(head, namedPoolTitle(pl), selected, off ? ChatFormatting.DARK_GRAY : ChatFormatting.WHITE)
                : StrikePanel.cell(icon, prefix + pool.name(), selected ? ChatFormatting.GREEN : off ? ChatFormatting.DARK_GRAY : ChatFormatting.WHITE).glint(selected);
        return lore(c, army, r, army.squads[pl]);
    }

    /** 头像卡的标题（同 PanelHeads.cell）：选中打勾、绿名、光效 */
    private static PanelCell headCard(ItemStack head, String title, boolean selected, ChatFormatting color) {
        return PanelCell.of(head).name(selected ? "✔ " + title : title, selected ? ChatFormatting.GREEN : color).glint(selected);
    }

    static String namedPoolTitle(int squad) {
        String name = namedPoolName(squad);
        return name == null ? null : "未编队：" + name;
    }

    private static String namedPoolName(int squad) {
        var person = Squad.poolPerson(squad);
        return person != null ? person.name() : Squad.auxiliaryAccount(squad);
    }

    static ItemStack namedPoolHead(LeaderArmy army, int squad) {
        if (namedPoolName(squad) == null) return null;
        for (var entry : army.members.entrySet()) {
            if (entry.getValue() != squad) continue;
            var unit = NullArmy.units().get(entry.getKey());
            if (unit != null) return PanelHeads.skin(unit.spec.placement().partition(), unit.spec.skin());
        }
        var person = Squad.poolPerson(squad);
        var preview = person != null ? person.spec() : io.github.noncontextual.playerecho.army.Auxiliaries.choices().stream()
                .filter(p -> Squad.accountSlot(p.name()) == squad).findFirst().orElse(null);
        return PanelHeads.skin(preview == null ? null : preview.placement().partition(), preview == null ? null : preview.skin());
    }

    /** kit 式层级：分类、人数/缺额、状态；成员明细在队内与模板视图查看。 */
    private static PanelCell lore(PanelCell c, LeaderArmy army, SquadTemplates.Roster r, Squad sq) {
        List<PanelCell.Line> out = new ArrayList<>();
        if (!Squad.isPool(sq.no)) out.add(PanelCell.Line.kv("分类", sq.template == null ? "普通队" : "模板队", PanelCell.Tone.VALUE));
        if (Squad.isAuxiliaryPool(sq.no)) out.add(PanelCell.Line.kv("分类", "人物（外援）", PanelCell.Tone.VALUE));
        else if (Squad.poolPerson(sq.no) != null) out.add(PanelCell.Line.kv("分类", "人物", PanelCell.Tone.VALUE));
        SquadCards.Card card = SquadCards.card(army, sq, r);
        if (card == null) {
            if (!Squad.isPool(sq.no)) out.add(PanelCell.Line.kv("模板", "手动", PanelCell.Tone.VALUE)); // 守则 16
            out.add(PanelCell.Line.kv("人数", String.valueOf(r.members(sq.no)), PanelCell.Tone.count(r.members(sq.no))));
            out.addAll(SquadCards.stateLines(army, sq));
        } else out.addAll(card.rows());
        return c.rows(out);
    }
}
