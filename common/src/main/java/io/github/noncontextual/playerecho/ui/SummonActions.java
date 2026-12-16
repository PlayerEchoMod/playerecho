package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.boss.BossSummons;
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
 * pecho_ui_1214 §9 操作页（3 行）：4 对象与预览、10 召唤或并入（唯一提交入口）、12–16 残部与撤下、18 返回、22 效忠。
 * 效忠只记在本页，不写 Bot 或模板；并入时 12–16 全灰。提交前重算预计新增，和画出来的不同就只刷新；成功失败都留在本页，回执画在 4。
 */
public final class SummonActions extends PanelMenu {
    public static final int ROWS = 3, HEAD = 4, SUMMON = 10, TAKEOVER = 12, FRESH = 13, REMNANTS = 14, REMOVE = 16, BACK = 18, SIDE = 22, ROLEPLAY = 24;
    private static final int[] ACTIONS = {SUMMON, TAKEOVER, FRESH, REMNANTS, REMOVE, ROLEPLAY};

    private final SimpleContainer inv;
    private final SummonPanel.Target target;
    private final Runnable back;
    private boolean join;
    private List<Component> receipt;
    private int shown;

    private SummonActions(int id, Inventory playerInv, ServerPlayer viewer, SimpleContainer inv, SummonPanel.Target target, Runnable back,
                          boolean join, List<Component> receipt) {
        super(MenuType.GENERIC_9x3, id, playerInv, inv, ROWS, viewer);
        this.inv = inv;
        this.target = target;
        this.back = back;
        this.join = join;
        this.receipt = receipt;
    }

    static void open(ServerPlayer p, SummonPanel.Target target, Runnable back) {
        open(p, target, back, false, List.of());
    }

    private static void open(ServerPlayer p, SummonPanel.Target target, Runnable back, boolean join, List<Component> receipt) {
        show(p, PanelTitle.page("home.summon.name"), (id, inv) -> new SummonActions(id, inv, p, new SimpleContainer(ROWS * 9), target, back, join, receipt));
    }

    private void reopen(List<Component> receipt) {
        open(viewer, target, back, join, receipt);
    }

    private Role role() {
        return target.custom() ? null : Role.of(viewer, target.kind());
    }

    /** 这一格做不了的原因；null = 能做 */
    private Component problem(int slot) {
        if (slot == SIDE) return target.raw().solo() ? PanelLore.tr("summon.solo_enemy") : null;
        if (slot == ROLEPLAY) return target.raw().solo() ? PanelLore.tr("summon.solo_enemy") : text(Tokens.devProblem(viewer));
        if (slot == SUMMON) return text(join ? BossSummons.joinProblem(viewer, target.raw())
                : target.custom() ? BossSummons.customProblem(viewer, target.raw()) : role().summonProblem());
        if (join) return PanelLore.tr("summon.join_locked");
        if (target.custom()) return slot != REMOVE ? PanelLore.tr("summon.preset_only")
                : BossSummons.isActive(target.raw().id()) ? null : PanelLore.tr("summon.absent");
        Role r = role();
        return text(switch (slot) {
            case TAKEOVER -> r.takeoverProblem();
            case FRESH, REMNANTS -> r.remnantsProblem();
            default -> r.removeProblem();
        });
    }

    private static Component text(String s) {
        return s == null ? null : Component.literal(s);
    }

    @Override protected void draw() {
        for (int i = 0; i < ROWS * 9; i++) inv.setItem(i, StrikePanel.filler());
        var look = BossSummons.outlook(target.raw(), viewer, join);
        shown = look.added();
        Component added = PanelLore.tr("summon.people", shown);
        var head = PanelCell.of(FactionTemplateCards.icon(viewer, look.template())).display().hideTooltipParts()
                .name(Component.literal(target.raw().name()), ChatFormatting.AQUA)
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
        var rpNo = problem(ROLEPLAY);
        var rp = PanelCell.of(rpNo == null ? Items.GOLDEN_HELMET : Items.GRAY_STAINED_GLASS_PANE)
                .name(Component.literal("扮演该阵营首领"), rpNo == null ? ChatFormatting.GOLD : ChatFormatting.GRAY)
                .about(Component.literal("一键领取首领信物与装备，并将编队并入个人军"));
        String lkit = target.raw().leaderKit();
        if (lkit != null) rp.kv(Component.literal("首领装备"), Component.literal(lkit), PanelCell.Tone.VALUE);
        if (rpNo != null) rp.unavailable(rpNo);
        else rp.left(Component.literal("以此阵营身份上场"));
        inv.setItem(ROLEPLAY, rp.build());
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
        if (slot == HEAD || slot == BACK) return PanelClick.Kind.ENTRY;
        if (slot == SIDE) return PanelClick.Kind.STATE;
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
            case HEAD -> SummonRows.open(viewer, target.raw(), join, stay);
            case BACK -> back.run();
            case SIDE -> {
                join = !join;
                receipt = List.of();
                return false;
            }
            case SUMMON, TAKEOVER -> {
                if (BossSummons.outlook(target.raw(), viewer, join).added() != shown) {
                    LeaderNotify.actionBar(viewer, PanelLore.tr("summon.updated"));
                    return false;
                }
                submit(false);
                return false;
            }
            case FRESH -> confirm(viewer, PanelLore.tr("summon.fresh"), summary(role().remnants()), () -> problem(FRESH), () -> {
                submit(true);
                reopen(receipt);
            }, stay);
            case REMNANTS -> confirm(viewer, PanelLore.tr("summon.remnants"), summary(role().remnants()), () -> problem(REMNANTS), () -> {
                int n = NullArmy.disband(viewer.level().getServer(), role().army(), true);
                WorldState.markDirty();
                done(n);
            }, stay);
            case REMOVE -> confirm(viewer, PanelLore.tr("summon.remove"), summary(onField()), () -> problem(REMOVE), () -> {
                var server = viewer.level().getServer();
                done(target.custom() ? BossSummons.remove(target.raw().id(), server) : target.kind().remove(viewer.createCommandSourceStack(), msg -> { }));
            }, stay);
            case ROLEPLAY -> {
                roleplay();
                return false;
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
        var current = !target.custom() ? target.raw() : io.github.noncontextual.playerecho.boss.CustomFactions.list(viewer.getUUID()).stream()
                .filter(row -> row.id().equals(target.raw().id())).findFirst().orElse(null);
        BossSummons.Receipt r = join ? current == null ? new BossSummons.Receipt(0, 0, 0, "阵营已删除") : BossSummons.join(viewer, current, said::add)
                : target.custom() ? BossSummons.summonCustom(viewer, target.raw().id(), said::add)
                : BossSummons.preset(target.kind().id(), viewer.createCommandSourceStack(), viewer.position(), null, fresh, said::add);
        if (r.problem() != null && !said.contains(r.problem())) said.add(r.problem());
        var lines = new ArrayList<Component>();
        lines.add(PanelLore.tr("summon.partial", r.squads(), r.failed()));
        for (String s : said) lines.add(Component.literal(s));
        if (r.members() > 0) lines.add(PanelLore.tr("summon.queued"));
        receipt = List.copyOf(lines);
        LeaderNotify.actionBar(viewer, r.problem() == null ? lines.getFirst() : Component.literal(r.problem()));
    }

    /** 一键扮演阵营首领：发 leaderKit（若有）+ 确保持有 Totem of Dev + 并入编队到个人军 */
    private void roleplay() {
        var current = !target.custom() ? target.raw() : io.github.noncontextual.playerecho.boss.CustomFactions.list(viewer.getUUID()).stream()
                .filter(row -> row.id().equals(target.raw().id())).findFirst().orElse(null);
        if (current == null) {
            receipt = List.of(Component.literal("阵营已删除"));
            LeaderNotify.actionBar(viewer, receipt.getFirst());
            return;
        }
        var lines = new ArrayList<Component>();
        String ref = current.leaderKit();
        if (ref != null && !ref.isBlank()) {
            String key = ref.startsWith(io.github.noncontextual.playerecho.army.PresetCatalog.PRESET)
                    ? ref.substring(io.github.noncontextual.playerecho.army.PresetCatalog.PRESET.length()) : ref;
            var kit = io.github.noncontextual.playerecho.kits.Kits.spawnKit(viewer.level().getServer(), key, viewer.getUUID());
            if (kit != null) {
                String kitErr = io.github.noncontextual.playerecho.army.ArmyKits.claim(viewer, kit);
                lines.add(Component.literal(kitErr == null ? "已换装：" + kit.name() : "换装跳过：" + kitErr));
            }
        }
        String personal = FactionDefs.personalArmy(viewer.getUUID());
        if (!Tokens.carries(viewer, personal)) {
            if (Tokens.claimDev(viewer)) lines.add(Component.literal("已领取 " + Tokens.devName(viewer.getScoreboardName())));
        }
        var said = new ArrayList<String>();
        BossSummons.Receipt r = BossSummons.join(viewer, current, said::add);
        if (r.problem() == null && r.squads() > 0) {
            var army = LeaderArmy.byId(personal);
            if (army != null) army.represent(current.permissions(current.squads().getFirst()));
        }
        if (r.problem() != null && !said.contains(r.problem())) said.add(r.problem());
        lines.add(PanelLore.tr("summon.partial", r.squads(), r.failed()));
        for (String s : said) lines.add(Component.literal(s));
        if (r.members() > 0) lines.add(PanelLore.tr("summon.queued"));
        receipt = List.copyOf(lines);
        LeaderNotify.actionBar(viewer, r.problem() == null ? Component.literal("已以 " + current.name() + " 首领身份上场") : Component.literal(r.problem()));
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
    record Role(JamatoBoss.Summonable kind, boolean active, boolean solo, boolean otherLeader, LeaderArmy army, int remnants, boolean held, java.util.UUID owner) {
        static Role of(ServerPlayer viewer, JamatoBoss.Summonable k) {
            boolean active = BossSummons.isActive(k.id());
            var spec = BossSummons.spec(k.id());
            boolean solo = spec.solo();
            LeaderArmy army = solo ? null : LeaderArmy.of(spec.army());
            boolean otherLeader = !active && army != null && BossSummons.leads(army);
            int remnants = solo || otherLeader ? 0 : NullArmy.strength(army);
            boolean held = army != null && Tokens.carriedBy(viewer.level().getServer(), army) != null;
            return new Role(k, active, solo, otherLeader, army, remnants, held, viewer.getUUID());
        }

        private String capProblem() {
            var view = BossSummons.inspect(FactionTemplateLoader.builtin(kind.id()), army, owner, null);
            return view.available() == 0 && remnants + (solo ? 0 : 1) < view.template().size() ? "Bot 数量已达上限" : null;
        }

        String summonProblem() {
            if (SummonPanel.presetsProblem() != null) return SummonPanel.presetsProblem();
            if (active) return "已在场";
            if (otherLeader) return "同阵营已有首领在场";
            if (held) return "该阵营的信物由玩家持有";
            if (remnants > 0) return "残部在场（" + remnants + " 名），可接管并补齐或撤下后完整召唤";
            return capProblem();
        }

        String takeoverProblem() {
            if (SummonPanel.presetsProblem() != null) return SummonPanel.presetsProblem();
            if (solo) return "独立角色没有残部";
            if (active) return "已在场";
            if (otherLeader) return "同阵营已有首领在场";
            if (held) return "该阵营的信物由玩家持有";
            if (remnants == 0) return "没有残部在场";
            return capProblem();
        }

        String remnantsProblem() {
            if (solo) return "独立角色没有残部";
            if (active) return "首领在场：残部随首领，用「撤下该角色」";
            if (otherLeader) return "同阵营已有首领在场";
            if (remnants == 0) return "没有残部在场";
            return held ? "该阵营的信物在玩家手里，残部归他统领" : null;
        }

        String removeProblem() {
            return active ? null : "未在场";
        }
    }
}
