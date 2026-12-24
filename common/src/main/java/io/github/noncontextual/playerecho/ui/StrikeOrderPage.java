package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderClick;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.OrderCommands;
import io.github.noncontextual.playerecho.army.SquadSelectors;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.LeaderOrderSpec;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Roster;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.army.SquadScope;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.kits.KitIcons;

import io.github.noncontextual.playerecho.platform.CommandResult;

import io.github.noncontextual.playerecho.brain.core.Ceremony;
import io.github.noncontextual.playerecho.ui.PanelCell.Tone;
import net.minecraft.ChatFormatting;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class StrikeOrderPage extends StrikePanel {
    StrikeOrderPage(int id, Inventory inv, ServerPlayer viewer, View view, int page) {
        super(id, inv, viewer, view, page);
    }

    static void dropDraft(UUID id) { FLOWS.remove(id); }
    static void clearPageState() { FLOWS.clear(); }

    /** 主面板的「区域」「跟随」：从选参数的那一页起 */
    static void openMove(ServerPlayer viewer, LeaderArmy army, StanceFlow.Page first) {
        StanceFlow f = new StanceFlow(StanceFlow.Top.MOVE, loadBase(viewer, StanceFlow.Top.MOVE), first);
        f.faction = army.faction;
        FLOWS.put(viewer.getUUID(), f);
        openFlow(viewer);
    }

    private static final Map<UUID, StanceFlow> FLOWS = new HashMap<>();

    /** 这名玩家正在走的属性页流程；不在流程里为 null */
    public static StanceFlow flow(ServerPlayer p) {
        return FLOWS.get(p.getUUID());
    }

    /** 选编队页（SquadPanel 的通用第二层）的任务：每个属性页一种，记住各自上次的选择（守则 5） */
    static SquadPanel.Pending flowPending(ServerPlayer p, StanceFlow.Top top, String action, java.util.function.Consumer<SquadPanel.Picked> done, Runnable back) {
        return new SquadPanel.Pending("stance3", top.key, top.label, done, back, action);
    }

    /** 这一页上次所选的编队：选编队页这次会话记住的，没有就用存档里记的（仪态 = ceremonySquads，预设 / 即时指令 = actionSquads） */
    static SquadScope rememberedScope(ServerPlayer p, StanceFlow.Top top) {
        SquadPanel.Ui u = SquadPanel.ui(p);
        String k = SquadPanel.key(flowPending(p, top, null, x -> {}, null));
        if (u.rememberedAll.contains(k)) return SquadSelectors.ALL_SQUADS;
        java.util.Set<Integer> s = u.remembered.get(k);
        if (s != null) return SquadScope.of(s);
        StrikeSettings st = NullStrike.settings(p, army(p));
        return parse(faction(p), top == StanceFlow.Top.POSTURE ? st.ceremonySquads : top == StanceFlow.Top.PRESET || top == StanceFlow.Top.INSTANT ? st.actionSquads : null);
    }

    /** 打开时的「现在」：上次所选编队里的第一个（编号小的先，未编队池在后）的真实状态；没选过 = 默认 */
    static StanceFlow.Draft loadBase(ServerPlayer p, StanceFlow.Top top) {
        LeaderArmy army = army(p);
        SquadScope scope = rememberedScope(p, top);
        String first = LeaderOrderSpec.get().stances.get(0).id();
        int n = -1;
        if (SquadSelectors.allSquadsSelected(army.faction, scope)) {
            List<Integer> all = SquadPanel.list(army, SquadOps.roster(army));
            for (int x : all) if (!Squad.isPool(x)) { n = x; break; }
            if (n < 0 && !all.isEmpty()) n = all.get(0);
        } else {
            List<Integer> ordered = Squad.ordered(scope.squads());
            if (!ordered.isEmpty()) n = ordered.get(0);
        }
        if (n < 0) return StanceFlow.Draft.defaults(first);
        Squad sq = army.squads[n];
        Map<UUID, String> primary = new java.util.LinkedHashMap<>();
        for (UUID id : army.primaryPick.primary(n)) primary.put(id, army.primaryPick.primaryName(p.level().getServer(), id));
        UnitOrders.Order o = sq.state.standing();
        StanceFlow.Follow follow = o.player() != null ? new StanceFlow.Follow(0, o.player(), o.playerName() == null ? o.player().toString() : o.playerName())
                : o.squad() > 0 ? new StanceFlow.Follow(o.squad(), null, null) : StanceFlow.Follow.LEADER;
        StanceFlow.Draft d = new StanceFlow.Draft(sq.state.stance(), primary, o.type(), follow, army.equip(n), army.ceremony(n));
        d.radius = o.radius();
        return d;
    }

    /** 主面板第 3 行的格：开一个新流程，草稿从上次所选编队的真实状态读入。 */
    public static void openTop(ServerPlayer p, StanceFlow.Top top) {
        StanceFlow f = new StanceFlow(top, loadBase(p, top));
        f.faction = faction(p);
        FLOWS.put(p.getUUID(), f);
        openFlow(p);
    }

    /** 首屏快捷入口已经确定命令，只跳过命令选择页。 */
    static void openShortcut(ServerPlayer p, StanceFlow.Top top, String id, String label) {
        StanceFlow f = new StanceFlow(top, loadBase(p, top));
        f.faction = faction(p);
        f.stance(id);
        FLOWS.put(p.getUUID(), f);
        openShortcutSquads(p, f, id, label, () -> openView(p, View.MAIN));
    }

    private static void openShortcutSquads(ServerPlayer p, StanceFlow f, String id, String label, Runnable back) {
        var pending = new SquadPanel.Pending("shortcut", id, label,
                picked -> applyFlow(p, picked.scope()),
                back, f.finalLabel());
        SquadPanel.openPick(p, pending.with(f.summary()));
    }

    /** 按流程现在所在的页打开对应的箱子 */
    static void openFlow(ServerPlayer p) {
        StanceFlow f = flow(p);
        if (f == null) {
            openView(p, View.MAIN);
            return;
        }
        switch (f.page()) {
            case TOP -> open(p, View.of(f.top), 0);
            case PRIMARY -> openPrimary(p, f);
            case AREA -> openArea(p, f);
            case PATROL -> openPatrol(p, f);
            case FOLLOW -> openFollow(p, f);
            case FOLLOW_RADIUS -> openFollowRadius(p, f);
            case FOLLOW_SQUAD -> openFollowSquad(p, f);
            case FOLLOW_PLAYER -> openFollowPlayer(p, f);
            case SUB -> openPostureSub(p, f);
            case FACING_PLAYER -> openFacingPlayer(p, f);
            case SQUADS -> openFlowSquads(p, f);
            default -> openView(p, View.MAIN);
        }
    }

    /** 照流程的走向换页；error 不为 null = 留在本页提示 */
    static void go(ServerPlayer p, StanceFlow.Step s) {
        if (!s.ok()) {
            LeaderNotify.actionBar(p, s.error());
            return;
        }
        if (s.to() == StanceFlow.Page.MAIN) openView(p, View.MAIN);
        else openFlow(p);
    }

    /** 属性页（顶页）上的一下 */
    @Override
    boolean clickPage(int slot, Control c, PanelClick.Click click) {
        StanceFlow f = flow(viewer);
        if (f == null || f.top != view.top()) {
            openView(viewer, View.MAIN);
            return true;
        }
        LeaderOrderSpec spec = LeaderOrderSpec.get();
        switch (c) {
            case PS_PRESET -> {
                int n = slot - PS_PRESET_ROW + 1;
                if (!f.faction.equals(faction(viewer))) {
                    LeaderNotify.actionBar(viewer, "当前军队已变化，请重新进入仪态页");
                    return false;
                }
                if (click.right()) {
                    if (!PanelPresets.save(viewer.getUUID(), f.faction, "ceremony", n, f.posturePreset())) {
                        LeaderNotify.actionBar(viewer, "仪态预设保存失败");
                        return false;
                    }
                } else {
                    var saved = PanelPresets.read(viewer.getUUID(), f.faction, "ceremony", n);
                    if (saved == null || !f.loadPosturePreset(saved)) {
                        LeaderNotify.actionBar(viewer, saved == null ? "空预设，右键保存当前草稿" : "仪态预设内容无效");
                        return false;
                    }
                }
                f.selectedPosturePreset = n;
                LeaderNotify.actionBar(viewer, click.right() ? "已保存仪态预设 " + n : "已载入仪态预设 " + n + PanelClick.UNCONFIRMED);
                return false;
            }
            case BACK -> { go(viewer, f.back()); return true; }
            case STEP -> {
                StanceFlow.Step s = f.ok();
                go(viewer, s);
                return s.ok();
            }
            case RESET -> {
                f.reset();
                LeaderNotify.actionBar(viewer, view.title + "：恢复默认" + PanelClick.UNCONFIRMED);
                return false;
            }

            case ST_OPTION -> { go(viewer, f.stance(spec.stances.get(groupIndex(c, slot)).id())); return true; }
            case ST_PRIMARY -> { go(viewer, f.enter(StanceFlow.Page.PRIMARY)); return true; }
            case PRESET_OPT -> { go(viewer, f.preset(StanceFlow.Preset.values()[groupIndex(c, slot)])); return true; }
            case SPLASH_OPT -> { go(viewer, f.instant()); return true; }
            default -> {
                StanceFlow.Field field = PS_FIELDS.get(c);
                if (field == null) return false;
                go(viewer, f.enter(StanceFlow.Page.SUB, field));
                return true;
            }
        }
    }

    /** 选编队页：最后一格 = 真执行（应用到编队 / 执行 / 下一步：在世界中…），说明写要应用的项与已选几队（R12）；返回回属性页、草稿留着 */
    static void openFlowSquads(ServerPlayer p, StanceFlow f) {
        if (f.firstPage != StanceFlow.Page.TOP) {
            boolean follow = f.firstPage == StanceFlow.Page.FOLLOW;
            openShortcutSquads(p, f, f.firstPage == StanceFlow.Page.AREA ? "area" : follow ? UnitOrders.FOLLOW : "patrol",
                    follow ? StanceFlow.Follow.LEADER.label() : LeaderOrderSpec.get().label(f.draft().move), () -> go(p, f.back()));
            return;
        }
        SquadScope scope = rememberedScope(p, f.top);
        boolean all = !scope.isEmpty() && SquadSelectors.allSquadsSelected(faction(p), scope);
        SquadPanel.Pending base = flowPending(p, f.top, f.finalLabel(), picked -> applyFlow(p, picked.scope()),
                () -> go(p, f.back()));
        SquadPanel.openPick(p, base.with(f.summary()), scope.squads(), all);
    }

    /** 选编队页确认：只发改过的项，成功回主面板；驻扎 / 自由活动 / 巡逻关界面进世界选点 */
    static void applyFlow(ServerPlayer p, SquadScope scope) {
        StanceFlow f = flow(p);
        if (f == null) {
            openView(p, View.MAIN);
            return;
        }
        var d = f.draft();
        if (d.touched.contains(StanceFlow.Field.PRIMARY) && !f.faction.equals(faction(p))) {
            LeaderNotify.actionBar(p, "当前军队已变更，请重新选择首要目标");
            p.closeContainer();
            return;
        }
        if (f.top == StanceFlow.Top.POSTURE && d.touched.contains(StanceFlow.Field.FACING) && d.keys.facing() == Ceremony.Facing.BLOCK) {
            var hit = p.pick(128, 1, false);
            if (hit instanceof net.minecraft.world.phys.BlockHitResult b && hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK)
                f.faceBlock(b.getBlockPos().getX(), b.getBlockPos().getY(), b.getBlockPos().getZ());
        }
        StanceFlow.Step s = f.apply(scope);
        if (!s.ok()) {
            LeaderNotify.actionBar(p, s.error());
            return;
        }
        if (s.to() == StanceFlow.Page.WORLD) {
            FLOWS.remove(p.getUUID());
            p.closeContainer();
            String sel = SquadSelectors.selector(faction(p), scope), label = SquadSelectors.squadsLabel(faction(p), scope);
            if (s.pick().equals("pos")) LeaderClick.beginArea(p, d.radius, faction(p), sel, label, BlockPreferencePage.alsoAll(p, scope));
            else LeaderClick.beginPick(p, s.pick(), s.order(), d.radius, faction(p), sel, label, BlockPreferencePage.alsoAll(p, scope));
            return;
        }
        LeaderDispatcher.Issuer is = LeaderDispatcher.Issuer.of(p);
        List<String> said = new ArrayList<>();
        for (LeaderDispatcher.Action a : s.send()) {
            CommandResult r = LeaderDispatcher.dispatch(is, a);
            if (!r.ok()) {
                LeaderDispatcher.notify(p, r);
                return;
            }
            said.add(r.text());
        }
        // 「全部编队」= 身上每支军队的全部编队（panel_tidy_1115）；跟随某一队的编号只对面板这支有意义，不发给别的军队
        if (!(f.top == StanceFlow.Top.MOVE && d.follow.squad() > 0)) for (String o : BlockPreferencePage.alsoAll(p, scope))
            for (LeaderDispatcher.Action a : s.send()) {
                if (a.path().equals("target")) continue;
                CommandResult r = LeaderDispatcher.dispatch(is, withFaction(a, o));
                said.add(LeaderArmy.of(o).label() + " " + r.text());
            }
        LeaderNotify.actionBar(p, String.join("；", said));
        StrikeSettings st = NullStrike.settings(p, army(p));
        if (f.top == StanceFlow.Top.POSTURE) st.ceremonySquads = SquadSelectors.squadsToken(faction(p), scope);
        if (f.top == StanceFlow.Top.PRESET || f.top == StanceFlow.Top.INSTANT) st.actionSquads = SquadSelectors.squadsToken(faction(p), scope);
        NullStrike.saveSettings(p);
        openView(p, View.MAIN);
    }

    /** 单选页（跟谁、仪态子属性、朝某玩家…）：没有确认格，选项自己往下走；返回交给流程 */
    private static void single(ServerPlayer p, StanceFlow f, String title, List<LeaderChoices.Choice> choices, boolean adaptive) {
        LeaderChoices.single(p, title, choices, () -> go(p, f.back()), adaptive);
    }

    /** 首要目标候选，与提交命令共用资格判断。 */
    public static List<ServerPlayer> otherTeams(ServerPlayer p) {
        LeaderArmy army = army(p);
        MinecraftServer server = p.level().getServer();
        List<ServerPlayer> out = new ArrayList<>();
        for (ServerPlayer q : server.getPlayerList().getPlayers()) {
            if (army.primaryPick.canNamePrimary(server, p, q)) out.add(q);
        }
        out.sort(Comparator.comparing(q -> q.getName().getString(), String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    /** 不是本 mod 兵的在线玩家（跟随某玩家 / 朝某玩家），不含自己 */
    static List<ServerPlayer> humans(ServerPlayer p) {
        List<ServerPlayer> out = new ArrayList<>();
        for (ServerPlayer q : p.level().getServer().getPlayerList().getPlayers()) {
            var tags = q.getTags();
            if (q == p || NullArmy.unitOf(q) != null || tags.contains(NullArmy.TAG) || tags.contains(NullArmy.FIGHTER_TAG)) continue;
            out.add(q);
        }
        out.sort(Comparator.comparing(q -> q.getName().getString(), String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    public static PanelCell.Line targetAffiliation(ServerPlayer q) {
        BotUnit unit = NullArmy.unitOf(q);
        if (unit != null && !unit.standalone()) return PanelCell.Line.kv("所属军队", LeaderArmy.ofUnit(unit).label(), Tone.VALUE);
        var armies = new java.util.StringJoiner("、");
        for (LeaderArmy army : LeaderArmy.all()) if (army.ledBy(q.getUUID())) armies.add(army.label());
        return PanelCell.Line.kv("所属军队", armies.length() == 0 ? "无" : armies.toString(), Tone.unset(armies.length() == 0));
    }

    /** 首要目标：其他队伍的玩家头像多选（6 行长列表）→「下一步：选编队」；「清空」是整页操作，放最后一行（R15） */
    static void openPrimary(ServerPlayer p, StanceFlow f) {
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        List<ServerPlayer> others = otherTeams(p);
        var candidates = new java.util.HashSet<UUID>();
        for (var q : others) candidates.add(q.getUUID());
        f.draft().primary.keySet().retainAll(candidates);
        for (ServerPlayer q : others) {
            UUID id = q.getUUID();
            String name = PanelHeads.name(q);
            choices.add(LeaderChoices.Choice.tick(PanelHeads.cell(KitIcons.playerHead(q), name, false, ChatFormatting.AQUA).left("切换首要目标")
                    .rows(List.of(targetAffiliation(q), PanelCell.Line.intro("目标在线、同维度且活着时，编队攻击离它最近的一名"))).build(), () -> f.draft().primary.containsKey(id), () -> {
                f.primary(id, name);
                LeaderNotify.actionBar(p, (f.draft().primary.containsKey(id) ? "已选 " : "取消 ") + name + PanelClick.UNCONFIRMED);
            }));
        }
        if (others.isEmpty()) choices.add(LeaderChoices.Choice.info(cell(Items.BARRIER, "没有可点名的在线玩家或 Bot", ChatFormatting.GRAY).intro("仅查看").build()));
        var next = new LeaderChoices.Choice(cell(Items.EMERALD, PanelFlow.NEXT_SQUADS, ChatFormatting.GREEN).left("选要设这些首要目标的编队").intro("一个都没勾 = 清空首要目标").build(),
                () -> go(p, f.ok()), null, PanelClick.Kind.ACTION, null);
        LeaderChoices.paged(p, PanelTitle.PRIMARY, choices, () -> go(p, f.back()), next,
                List.of(tick(Items.BUCKET, "清空", () -> f.draft().primary.isEmpty(), () -> {
                    f.primaryClear();
                    LeaderNotify.actionBar(p, "已清空首要目标" + PanelClick.UNCONFIRMED);
                }, "没有首要目标")), 0, PanelClick.ROWS);
    }

    static final int[] RADII = {0, 4, 8, 16, 24, 32, 48, 64};

    static void openArea(ServerPlayer p, StanceFlow f) {
        radii(p, f, PanelTitle.AREA, "半径 0 格", "站在原地不动，只打够得着的敌人", r -> r < OrderCommands.ROAM_RADIUS ? "列队守在圈里" : "在圈里走动",
                r -> OrderCommands.areaType(r).equals(f.draft().move), f::area);
    }

    static void openPatrol(ServerPlayer p, StanceFlow f) {
        radii(p, f, PanelTitle.PATROL_RADIUS, "默认", "追敌距离每个 Bot 不同，8–32 格，多数约 16 格", r -> "半径从路线上最近的点算", r -> "patrol".equals(f.draft().move), f::patrol);
    }

    static void openFollowRadius(ServerPlayer p, StanceFlow f) {
        radii(p, f, PanelTitle.FOLLOW_RADIUS, "默认", "贴身跟随，追敌距离由视距决定", r -> "跟随对象走出这个半径才跟上去", r -> true, f::followRadius);
    }

    /** 区域 / 巡逻 / 跟随共用的半径页（单选）：同一组半径、同一条追敌规则 */
    private static void radii(ServerPlayer p, StanceFlow f, String title, String zero, String zeroNote, java.util.function.IntFunction<String> note,
                              java.util.function.IntPredicate now, java.util.function.IntFunction<StanceFlow.Step> pick) {
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        for (int r : RADII)
            choices.add(tick(r == 0 ? Items.LIGHT_GRAY_DYE : Items.LEAD, r == 0 ? zero : "半径 " + r + " 格", () -> now.test(r) && f.draft().radius == r, () -> go(p, pick.apply(r)),
                    r == 0 ? new String[]{zeroNote} : new String[]{note.apply(r), "敌人进圈就打，追到离圈心 " + Math.round(io.github.noncontextual.playerecho.brain.core.LeashZoneBand.chase(r)) + " 格为止"}));
        single(p, f, title, choices, true);
    }

    private static String followRadiusLabel(int r) { return r == 0 ? "默认" : r + " 格"; }

    /** 跟随谁：首领 / 某编队 / 某玩家（单选：首领 → 选编队页；编队、玩家各进一层，点了 → 选编队页） */
    static void openFollow(ServerPlayer p, StanceFlow f) {
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        var d = f.draft();
        choices.add(tick(Items.TOTEM_OF_UNDYING, "首领", () -> UnitOrders.FOLLOW.equals(f.draft().move) && f.draft().follow.leader(), () -> go(p, f.followLeader()), "跟随你（出兵默认）"));
        PanelCell squad = cell(Items.CHEST, "某编队", ChatFormatting.AQUA).left("选编队");
        if (d.follow.squad() > 0) squad.kv("当前", "第 " + d.follow.squad() + " 队", Tone.VALUE);
        choices.add(LeaderChoices.Choice.tick(squad.build(),
                () -> f.draft().follow.squad() > 0, () -> go(p, f.enter(StanceFlow.Page.FOLLOW_SQUAD))));
        PanelCell player = cell(Items.PLAYER_HEAD, "某玩家", ChatFormatting.AQUA).left("选玩家").intro("玩家下线 / 换维度时停在原地，回来接着跟");
        if (d.follow.player() != null) player.kv("当前", d.follow.name(), Tone.VALUE);
        choices.add(LeaderChoices.Choice.tick(player.build(), () -> f.draft().follow.player() != null, () -> go(p, f.enter(StanceFlow.Page.FOLLOW_PLAYER))));
        choices.add(new LeaderChoices.Choice(cell(Items.COMPASS, "跟随半径", ChatFormatting.AQUA).left("选半径").kv("当前", followRadiusLabel(d.radius), Tone.VALUE).build(),
                () -> go(p, f.enter(StanceFlow.Page.FOLLOW_RADIUS)), null, PanelClick.Kind.ENTRY, null));
        single(p, f, PanelTitle.FOLLOW, choices, true);
    }

    static void openFollowSquad(ServerPlayer p, StanceFlow f) {
        LeaderArmy army = army(p);
        SquadTemplates.Roster r = SquadOps.roster(army);
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        for (int n : SquadPanel.list(army, r)) {
            if (Squad.isPool(n) || !army.hasMembers(n)) continue;
            choices.add(LeaderChoices.Choice.tick(SquadPanel.squadCell(army, r, n, "", false, false, "选中"), () -> f.draft().follow.squad() == n, () -> go(p, f.followSquad(n))));
        }
        if (choices.isEmpty()) choices.add(LeaderChoices.Choice.info(cell(Items.BARRIER, "所有编队都没有成员", ChatFormatting.GRAY).intro("仅查看").build()));
        LeaderChoices.paged(p, PanelTitle.FOLLOW_SQUAD, choices, () -> go(p, f.back()), null, List.of(), 0, PanelClick.ROWS);
    }

    static void openFollowPlayer(ServerPlayer p, StanceFlow f) {
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        for (ServerPlayer q : humans(p)) {
            UUID id = q.getUUID();
            String name = PanelHeads.name(q);
            choices.add(PanelHeads.pick(q, () -> id.equals(f.draft().follow.player()), () -> go(p, f.followPlayer(id, name)), "跟随这名玩家"));
        }
        if (choices.isEmpty()) choices.add(LeaderChoices.Choice.info(cell(Items.BARRIER, "没有其他在线玩家", ChatFormatting.GRAY).intro("仅查看").build()));
        single(p, f, PanelTitle.FOLLOW_PLAYER, choices, false);
    }

    /** 仪态的一个子属性页（单选）：点了就记进草稿、回仪态页（朝某玩家再进一层头像页） */
    static void openPostureSub(ServerPlayer p, StanceFlow f) {
        StanceFlow.Field field = f.field();
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        switch (field) {
            case MAIN, OFF -> {
                for (Ceremony.Hold h : Ceremony.Hold.values()) {
                    String note = h.item() ? "从 Bot 自己的背包里拿这类物品；没有则这只手空着" : h == Ceremony.Hold.DEFAULT ? "Bot 自己原来的行为" : "这只手不拿东西";
                    choices.add(tick(holdIcon(h), h.label(), () -> (field == StanceFlow.Field.MAIN ? f.draft().equip.main() : f.draft().equip.off()) == h,
                            () -> { if (field == StanceFlow.Field.MAIN) f.main(h); else f.off(h); go(p, f.done()); }, note));
                }
            }
            case LEFT, RIGHT -> {
                for (Ceremony.Press pr : Ceremony.Press.values())
                    choices.add(tick(pr == Ceremony.Press.NONE ? Items.LIGHT_GRAY_DYE : pr == Ceremony.Press.HOLD ? Items.LEVER : Items.STONE_BUTTON, pr.label(),
                            () -> (field == StanceFlow.Field.LEFT ? f.draft().keys.left() : f.draft().keys.right()) == pr,
                            () -> { if (field == StanceFlow.Field.LEFT) f.left(pr); else f.right(pr); go(p, f.done()); },
                            field == StanceFlow.Field.LEFT ? "与右键互斥；设了左键，右键就回到「无」" : "与左键互斥；举盾 = 右键长按 + 副手盾"));
            }
            case ARMOR -> {
                choices.add(tick(Items.IRON_CHESTPLATE, "穿", () -> !f.draft().equip.armorOff(), () -> { f.armor(false); go(p, f.done()); }, "把盔甲一件件穿回"));
                choices.add(tick(Items.LEATHER_CHESTPLATE, "脱", () -> f.draft().equip.armorOff(), () -> { f.armor(true); go(p, f.done()); }, "随机时间一件件脱进背包，一直脱着"));
            }
            case FACING -> {
                for (Ceremony.Facing fc : Ceremony.Facing.values()) {
                    if (fc == Ceremony.Facing.PLAYER) {
                        var k = f.draft().keys;
                        PanelCell c = cell(facingIcon(fc), fc.label(), ChatFormatting.AQUA).left("选玩家");
                        if (k.facing() == fc && k.facePlayerName() != null) c.kv("当前", k.facePlayerName(), Tone.VALUE);
                        choices.add(LeaderChoices.Choice.tick(c.build(), () -> f.draft().keys.facing() == fc, () -> go(p, f.enter(StanceFlow.Page.FACING_PLAYER))));
                        continue;
                    }
                    choices.add(tick(facingIcon(fc), fc.label(), () -> f.draft().keys.facing() == fc, () -> { f.facing(fc); go(p, f.done()); },
                            fc == Ceremony.Facing.BLOCK ? "应用时取你准星指着的方块" : fc == Ceremony.Facing.DEFAULT ? "不管水平朝向" : "朝这个方向"));
                }
            }
            case PITCH -> {
                for (int deg : PITCHES)
                    choices.add(tick(Items.SPYGLASS, Ceremony.pitchLabel(deg), () -> f.draft().keys.pitch() == deg, () -> { f.pitch(deg); go(p, f.done()); }));
            }
            case JUMP -> {
                for (Ceremony.Jump j : Ceremony.Jump.values())
                    choices.add(tick(j == Ceremony.Jump.OFF ? Items.BARRIER : j == Ceremony.Jump.DEFAULT ? Items.LIGHT_GRAY_DYE : Items.SLIME_BALL, j.label(), () -> f.draft().keys.jump() == j, () -> { f.jump(j); go(p, f.done()); },
                            j == Ceremony.Jump.OFF ? "禁止主动跳跃" : j == Ceremony.Jump.DEFAULT ? "照常（寻路要的跳照跳）" : "一直按住空格"));
            }
            case FORMATION -> {
                for (var shape : Ceremony.Formation.values())
                    choices.add(tick(Items.ARMOR_STAND, StanceFlow.formationLabel(shape), () -> f.draft().keys.formation() == shape,
                            () -> { f.formation(shape); go(p, f.done()); },
                            shape == Ceremony.Formation.SQUARE ? "可指定每排人数排成矩形" : "跟随首领时生效"));
            }
            case SPACING -> {
                for (int i = Ceremony.SPACING_MIN; i <= Ceremony.SPACING_MAX; i++) {
                    int n = i;
                    choices.add(tick(Items.LEAD, n + " 格", () -> f.draft().keys.spacing() == n,
                            () -> { f.spacing(n); go(p, f.done()); }, "默认站位不使用仪态间距"));
                }
            }
            case COLUMNS -> {
                for (int i = 0; i <= Ceremony.MAX_COLUMNS; i++) {
                    int n = i;
                    choices.add(tick(n == 0 ? Items.COMPASS : Items.IRON_BARS, StanceFlow.columnsLabel(n),
                            () -> f.draft().keys.columns() == n, () -> { f.columns(n); go(p, f.done()); },
                            n == 0 ? "方阵按总人数自动排列" : "仅方阵使用，末排居中"));
                }
            }
            case CROUCH -> {
                for (Ceremony.Crouch cr : Ceremony.Crouch.values())
                    choices.add(tick(cr == Ceremony.Crouch.OFF ? Items.BARRIER : cr == Ceremony.Crouch.DEFAULT ? Items.LIGHT_GRAY_DYE : Items.LEATHER_BOOTS, cr.label(), () -> f.draft().keys.crouch() == cr, () -> { f.crouch(cr); go(p, f.done()); },
                            cr == Ceremony.Crouch.OFF ? "禁止主动潜行" : cr == Ceremony.Crouch.TAP ? "一直点按（全军同拍）" : cr == Ceremony.Crouch.HOLD ? "一直按住潜行" : "照常（由 Bot 自己决定是否潜行）"));
            }
            default -> {
            }
        }
        single(p, f, PanelTitle.posture(field), choices, field != StanceFlow.Field.COLUMNS);
    }

    static void openFacingPlayer(ServerPlayer p, StanceFlow f) {
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        for (ServerPlayer q : p.level().getServer().getPlayerList().getPlayers()) {
            if (NullArmy.unitOf(q) != null || q.getTags().contains(NullArmy.FIGHTER_TAG)) continue;
            UUID id = q.getUUID();
            String name = PanelHeads.name(q);
            choices.add(PanelHeads.pick(q, () -> f.draft().keys.facing() == Ceremony.Facing.PLAYER && id.toString().equals(f.draft().keys.facePlayer()),
                    () -> { f.facePlayer(id, name); go(p, f.done()); }, "朝向这名玩家"));
        }
        single(p, f, PanelTitle.FACING_PLAYER, choices, false);
    }

    /** 俯仰的档：不管 → 平视 → 抬头 15…90 → 低头 90…15（每格 15°） */
    public static final int[] PITCHES;

    static {
        int n = Ceremony.PITCH_MAX / Ceremony.PITCH_STEP;
        PITCHES = new int[2 + 2 * n];
        PITCHES[0] = Ceremony.NO_PITCH;
        PITCHES[1] = 0;
        for (int i = 1; i <= n; i++) PITCHES[1 + i] = i * Ceremony.PITCH_STEP;
        for (int i = 0; i < n; i++) PITCHES[2 + n + i] = -(n - i) * Ceremony.PITCH_STEP;
    }

    static ItemStack holdIcon(Ceremony.Hold h) {
        return switch (h) {
            case DEFAULT -> new ItemStack(Items.LIGHT_GRAY_DYE);
            case EMPTY -> new ItemStack(Items.GLASS_PANE);
            case SWORD -> new ItemStack(Items.IRON_SWORD);
            case AXE -> new ItemStack(Items.IRON_AXE);
            case MACE -> new ItemStack(Items.MACE);
            case SPEAR -> new ItemStack(Items.NETHERITE_SPEAR);
            case BOW -> new ItemStack(Items.BOW);
            case CROSSBOW -> new ItemStack(Items.CROSSBOW);
            case SHIELD -> new ItemStack(Items.SHIELD);
            case TOTEM -> new ItemStack(Items.TOTEM_OF_UNDYING);
            case POTION -> new ItemStack(Items.POTION);
            case INVISIBILITY -> net.minecraft.world.item.alchemy.PotionContents.createItemStack(Items.SPLASH_POTION, net.minecraft.world.item.alchemy.Potions.LONG_INVISIBILITY);
            case FOOD -> new ItemStack(Items.COOKED_BEEF);
            case APPLE -> new ItemStack(Items.GOLDEN_APPLE);
            case BANNER -> new ItemStack(Items.WHITE_BANNER);
            case BLOCKS -> new ItemStack(Items.END_STONE);
            case HORN -> new ItemStack(Items.GOAT_HORN);
            case PEARL -> new ItemStack(Items.ENDER_PEARL);
            case WIND -> new ItemStack(Items.WIND_CHARGE);
            case FIREWORK -> new ItemStack(Items.FIREWORK_ROCKET);
            case TOOL -> new ItemStack(Items.IRON_PICKAXE);
        };
    }

    static ItemStack facingIcon(Ceremony.Facing f) {
        return new ItemStack(switch (f) {
            case DEFAULT -> Items.LIGHT_GRAY_DYE;
            case PLUS_X -> Items.RED_BANNER;
            case MINUS_X -> Items.ORANGE_BANNER;
            case PLUS_Z -> Items.BLUE_BANNER;
            case MINUS_Z -> Items.CYAN_BANNER;
            case LEADER -> Items.TOTEM_OF_UNDYING;
            case AWAY -> Items.ARMOR_STAND;
            case SAME -> Items.COMPASS;
            case BLOCK -> Items.TARGET;
            case PLAYER -> Items.PLAYER_HEAD;
        });
    }

    private static SquadScope parse(String faction, String last) {
        SquadScope scope = last == null ? null : SquadSelectors.parseSquads(faction, last);
        return scope == null ? SquadScope.NONE : scope;
    }

    /** 属性页的格（顶页）：选项打「✔」= 现在的值；单选页点选项直接往下走；仪态页改过的项当前值写「原值 → 新值」（PanelSpec），「下一步」没改动时灰掉 */
    @Override
    void renderPage() {
        StanceFlow f = flow(viewer);
        if (f == null || f.top != view.top()) return;
        var d = f.draft();
        LeaderOrderSpec spec = LeaderOrderSpec.get();
        switch (view) {
            case STANCE -> {
                for (int i = 0; i < spec.stances.size(); i++) {
                    var o = spec.stances.get(i);
                    boolean on = o.id().equals(d.stance);
                    put(i, option(icon(o.icon()), o.label(), on, (o.note() == null ? "" : o.note() + "\n") + "选中后选编队"));
                }
                put(ST_PRIMARY_CELL, cell(Items.TARGET, "首要目标", ChatFormatting.AQUA)
                        .intro("敌方玩家或 Bot，可多选；真死或下线后移除").intro("停火 + 首要目标 = 只打首要目标"));
            }
            case POSTURE -> {
                Item[] icons = {Items.IRON_SWORD, Items.SHIELD, Items.STONE_BUTTON, Items.LEVER, Items.IRON_CHESTPLATE, Items.COMPASS, Items.SPYGLASS, Items.SLIME_BALL, Items.LEATHER_BOOTS,
                        Items.ARMOR_STAND, Items.LEAD, Items.IRON_BARS};
                for (int n = 1; n <= PanelPresets.SLOTS; n++) {
                    var saved = PanelPresets.read(viewer.getUUID(), f.faction, "ceremony", n);
                    boolean active = saved != null && n == f.selectedPosturePreset;
                    List<PanelCell.Line> lines = saved == null ? List.of() : PresetDetails.posture(saved, f.draft());
                    put(PS_PRESET_ROW + n - 1, presetCell(cell(saved == null ? Items.GRAY_DYE : Items.FILLED_MAP,
                            (active ? "✔ " : "") + "预设 " + n, active ? ChatFormatting.GREEN : saved == null ? ChatFormatting.GRAY : ChatFormatting.AQUA).count(n).glint(active),
                            lines, active && !saved.equals(f.posturePreset())));
                }
                for (var e : PS_FIELDS.entrySet()) {
                    int at = slot(POSTURE_L, e.getKey());
                    StanceFlow.Field field = e.getValue();
                    Item item = field == StanceFlow.Field.MAIN ? holdIcon(d.equip.main()).getItem() : field == StanceFlow.Field.OFF ? holdIcon(d.equip.off()).getItem()
                            : field == StanceFlow.Field.FACING ? facingIcon(d.keys.facing()).getItem() : icons[StanceFlow.POSTURE_FIELDS.indexOf(field)];
                    put(at, cell(item, field.label, ChatFormatting.AQUA));
                }
            }
            case PRESET -> {
                for (var preset : StanceFlow.Preset.values()) {
                    put(preset.ordinal(), cell(presetIcon(preset), preset.label, ChatFormatting.AQUA).rows(preset.details));
                }
            }
            case INSTANT -> put(0, option(holdIcon(Ceremony.Hold.INVISIBILITY), "喷隐身", false,
                    "选中后选编队\n做一次就完：所选编队每名 Bot 喷一次隐身\n站得近的合用一瓶；没有药的 Bot 跳过"));
            default -> {
            }
        }
        if (view != View.POSTURE) return;
        put(resetCell(view), cell(Items.WATER_BUCKET, "恢复默认", ChatFormatting.YELLOW).intro("本页各项草稿设回默认").intro("仍要 下一步 → 选编队 → 应用"));
        int step = view.confirm();
        String next = PanelFlow.NEXT_SQUADS;
        // 改了什么在本页格上看得见（发光），这里只写最后一步；要应用的项写在选编队页的确认格（R12）
        if (!f.changed()) block(step, next, "本页没有改动");
        else put(step, cell(Items.EMERALD, next, ChatFormatting.GREEN).kv("最后一步", f.finalLabel(), Tone.VALUE));

    }


    private static PanelCell option(ItemStack icon, String name, boolean on, String note) {
        PanelCell c = cell(icon, (on ? "✔ " : "") + name, on ? ChatFormatting.GREEN : ChatFormatting.AQUA).glint(on);
        if (note != null) for (String l : note.split("\n")) c.intro(l);
        return c;
    }

    private static PanelCell option(Item icon, String name, boolean on, String note) {
        return option(new ItemStack(icon), name, on, note);
    }

    /** 控件图标的装备属性由通用按钮工厂移除。 */
    static ItemStack presetIcon(StanceFlow.Preset preset) {
        var icon = new ItemStack(preset == StanceFlow.Preset.STEALTH ? Items.ENDER_EYE : Items.IRON_CHESTPLATE);
        return icon;
    }
}
