package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.boss.CustomFactions;
import io.github.noncontextual.playerecho.boss.CustomFactions.Edit;
import io.github.noncontextual.playerecho.boss.FactionTemplate;
import io.github.noncontextual.playerecho.boss.FactionTemplateLoader;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.unit.Position;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §8 编队列表：0–40 每队一格（每页 41），41 兵种替换，47 添加编队，底行 E0（预设 53 为保存个人覆盖）。
 * 草稿是整份 {@link Edit}：子页（位置列表、位置详情、替换表）拿同一份的嵌套草稿，确定只回填本层，53 才和覆盖一起写入。
 * 预设只开放人选、人数与兵种替换，42、43、47、51 锁定；自建可改名、图标、增删编队、删除。
 */
final class FactionEditor extends PanelEditor<Edit> {
    static final int PER_PAGE = 41, REPLACE = 41, LEADER_KIT = 44, SKILLS = 46, ADD = 47;

    private FactionEditor(int id, Inventory inv, ServerPlayer viewer, PanelDraft<Edit> draft, int page) {
        super(id, inv, viewer, draft, page);
    }

    private static void open(ServerPlayer p, PanelDraft<Edit> draft, int page) {
        show(p, PanelTitle.page("faction.squads"), (id, inv) -> new FactionEditor(id, inv, p, draft, page));
    }

    /** 目录 L / 自建 R：预设写个人覆盖，自建改结构；删除只给自建 */
    static void edit(ServerPlayer p, String id, Runnable back) {
        Supplier<Edit> reread = () -> CustomFactions.edit(p.getUUID(), id);
        Edit saved = reread.get();
        if (saved == null) {
            LeaderNotify.actionBar(p, PanelLore.tr("edit.stale"));
            back.run();
            return;
        }
        open(p, PanelDraft.edit(saved, reread, e -> CustomFactions.write(p.getUUID(), saved, e),
                saved.custom() ? e -> CustomFactions.write(p.getUUID(), e, null) : null, back), 0);
    }

    /** 复制或空白新建：首次 53 才落盘 */
    static void create(ServerPlayer p, Edit start, Runnable back) {
        open(p, PanelDraft.create(start, e -> CustomFactions.write(p.getUUID(), null, e, start.factions()), back), 0);
    }

    /** 选择模式 R：只读 */
    static void view(ServerPlayer p, String id, Runnable back) {
        Edit saved = CustomFactions.edit(p.getUUID(), id);
        if (saved == null) back.run();
        else open(p, PanelDraft.view(saved, null, back), 0);
    }

    @Override protected void reopen(int page) { open(viewer, draft, page); }

    private Edit e() { return draft.value(); }

    private boolean structural() { return !draft.readOnly() && e().custom(); }

    @Override protected int pages() { return Math.max(1, (e().template().squads().size() + PER_PAGE - 1) / PER_PAGE); }

    /** 子页拿的嵌套草稿：整份 Edit，确定回填本层后回到本页 */
    private PanelDraft<Edit> child() {
        int at = page;
        return draft.child(Function.identity(), (parent, c) -> c, () -> reopen(at));
    }

    @Override protected void content() {
        var shown = e().effective();
        var squads = e().template().squads();
        for (int i = 0; i < PER_PAGE && page * PER_PAGE + i < squads.size(); i++) {
            int at = page * PER_PAGE + i;
            inv.setItem(i, squadCard(viewer, e(), shown, at).left(PanelLore.tr("faction.squads")).build());
        }
        inv.setItem(REPLACE, PanelCell.of(Items.WHITE_BANNER).name(PanelLore.tr("faction.replace"), ChatFormatting.AQUA)
                .about(PanelLore.tr("faction.help.replace")).left(PanelLore.tr("faction.replace")).build());
        if (structural()) {
            String lkit = e().template().leaderKit();
            var kitCell = PanelCell.of(Items.GOLDEN_HELMET).name(Component.literal("首领装备（扮演用）"), ChatFormatting.AQUA)
                    .kv(Component.literal("当前"), Component.literal(lkit == null ? "未指定" : lkit), lkit == null ? PanelCell.Tone.MUTED : PanelCell.Tone.VALUE)
                    .left(Component.literal("选择 Kit"));
            if (lkit != null) kitCell.right(Component.literal("清除"));
            inv.setItem(LEADER_KIT, kitCell.build());
            int skCount = e().template().factionSkills().size();
            inv.setItem(SKILLS, PanelCell.of(Items.NETHER_STAR).name(Component.literal("阵营技能"), ChatFormatting.AQUA)
                    .kv(Component.literal("已启用"), Component.literal(skCount + " 项"), PanelCell.Tone.count(skCount))
                    .left(Component.literal("配置技能")).build());
            var add = PanelCell.of(Items.ARMOR_STAND).name(PanelLore.tr("faction.add"), ChatFormatting.AQUA)
                    .kv(PanelLore.tr("faction.count"), Component.literal(squads.size() + " / " + Squad.NUMBERED), PanelCell.Tone.VALUE);
            inv.setItem(ADD, (squads.size() >= Squad.NUMBERED ? add.unavailable(PanelLore.tr("faction.full")) : add.left(PanelLore.tr("faction.add"))).build());
        } else if (!draft.readOnly()) for (int slot : new int[]{ICON, RENAME, LEADER_KIT, SKILLS, DELETE, ADD})
            inv.setItem(slot, PanelCell.of(Items.GRAY_STAINED_GLASS_PANE).name(PanelLore.tr("edit.unavailable"), ChatFormatting.GRAY)
                    .unavailable(PanelLore.tr("faction.preset_only")).build());
    }

    @Override protected void draw() {
        super.draw();
        if (draft.readOnly() || e().custom()) return;
        var save = PanelCell.of(Items.EMERALD).name(PanelLore.tr("faction.override"), ChatFormatting.AQUA);
        if (draft.dirty()) save.mark(PanelLore.tr("edit.changed"));
        inv.setItem(SAVE, save.left(PanelLore.tr("faction.override")).build());
    }

    @Override protected PanelClick.Kind contentKind(int slot) {
        if (slot < PER_PAGE) return page * PER_PAGE + slot < e().template().squads().size() ? PanelClick.Kind.ENTRY : null;
        if (slot == REPLACE) return PanelClick.Kind.ENTRY;
        if (slot == LEADER_KIT && structural()) return PanelClick.Kind.EDITABLE;
        if (slot == SKILLS && structural()) return PanelClick.Kind.ENTRY;
        return slot == ADD && structural() ? PanelClick.Kind.ACTION : null;
    }

    @Override protected boolean onContent(int slot, PanelClick.Click c) {
        if (slot < PER_PAGE) {
            FactionSquadPage.open(viewer, child(), page * PER_PAGE + slot);
            return true;
        }
        if (slot == REPLACE) {
            FactionReplacePage.open(viewer, child());
            return true;
        }
        if (slot == LEADER_KIT && structural()) {
            if (c.right()) {
                draft.set(e().with(e().template().withLeaderKit(null)));
                return false;
            }
            int at = page;
            KitPanel.pick(viewer, PanelPick.admin(e().template().leaderKit(), ref -> {
                draft.set(e().with(e().template().withLeaderKit(ref)));
                reopen(at);
            }), () -> reopen(at));
            return true;
        }
        if (slot == SKILLS && structural()) {
            FactionSkillsPage.open(viewer, child());
            return true;
        }
        var squads = new ArrayList<>(e().template().squads());
        if (squads.size() >= Squad.NUMBERED) {
            LeaderNotify.actionBar(viewer, PanelLore.tr("faction.full"));
            return false;
        }
        squads.add(FactionTemplateLoader.emptySquad());
        draft.set(e().with(e().template().withSquads(squads)));
        FactionSquadPage.open(viewer, child(), squads.size() - 1);
        return true;
    }

    @Override protected boolean hasIcon() { return e().custom(); }

    @Override protected ItemStack shownIcon() { return FactionPanel.icon(viewer, e().template()); }

    @Override protected void icon(String iconId) { draft.set(e().with(e().template().withIcon(iconId))); }

    @Override protected boolean hasName() { return e().custom(); }

    @Override protected String name() { return e().template().name(); }

    @Override protected void name(String next) { draft.set(e().with(e().template().withName(next))); }

    @Override protected List<Component> deleteLore() { return List.of(Component.literal(name())); }

    @Override protected List<Component> help() {
        return List.of(PanelLore.tr("faction.help.squads"), PanelLore.tr("position.limit"));
    }

    // ---------------- 子页共用 ----------------

    static FactionTemplate.Squad squad(Edit e, int squad) {
        return squad < e.template().squads().size() ? e.template().squads().get(squad) : null;
    }

    static Position row(Edit e, int squad, String id) {
        var s = squad(e, squad);
        if (s != null) for (var p : s.positions()) if (p.id().equals(id)) return p;
        return null;
    }

    static FactionDefs.Era era(Edit e, int squad) {
        return FactionDefs.era(e.template().army(), squad(e, squad).era());
    }

    /** 覆盖后的这一行；人数为 0 或被移除时为 null */
    static Position effective(FactionTemplate shown, int squad, String id) {
        for (var p : shown.squads().get(squad).positions()) if (p.id().equals(id)) return p;
        return null;
    }

    /** 实际人选：个人覆盖的 bot、覆盖后的行、原行默认 */
    static String ref(Edit e, FactionTemplate shown, int squad, Position raw) {
        var patch = e.row(squad, raw.id());
        if (patch != null && patch.get("bot") instanceof JsonPrimitive bot) return bot.getAsString();
        var eff = effective(shown, squad, raw.id());
        return Positions.ref(eff != null ? eff : raw, era(e, squad));
    }

    static Component source(Edit e, FactionTemplate shown, int squad, Position raw) {
        var patch = e.row(squad, raw.id());
        if (patch != null && patch.has("bot")) return PanelLore.tr("position.patched");
        if (raw.value().bot() != null) return PanelLore.tr("position.explicit");
        var eff = effective(shown, squad, raw.id());
        if (eff == null && (patch == null || !patch.has("count"))) return PanelLore.tr("position.removed");
        return PanelLore.tr(eff != null && eff.value().bot() != null ? "position.replaced" : "position.default");
    }

    static int count(FactionTemplate shown, int squad, String id) {
        var eff = effective(shown, squad, id);
        return eff == null ? 0 : eff.count();
    }

    static Component treatment(Edit e, int squad, Position raw) {
        if (raw.leads()) return PanelLore.tr("faction.leader");
        if (raw.aux() != null) return PanelLore.tr("position.aux");
        if (raw.troop() == null) return PanelLore.tr("position.empty");
        return troop(Position.Troop.parse(era(e, squad).faction(), raw.troop()));
    }

    static Component troop(Position.Troop key) {
        var rank = NullArmy.Rank.byKey(key.faction(), key.rank());
        return Component.literal(FactionDefs.name(key.faction()) + "/" + (rank == null ? key.rank() : rank.label));
    }

    static ItemStack rowIcon(ServerPlayer viewer, Edit e, FactionTemplate shown, int squad, Position raw) {
        if (raw.troop() != null && raw.value().bot() == null) {
            var era = era(e, squad);
            var key = Position.Troop.parse(era.faction(), raw.troop());
            return Kits.unitIcon(viewer.level().getServer(), key.rank(), Positions.period(raw, era));
        }
        return FactionTemplateCards.botIcon(viewer, ref(e, shown, squad, raw));
    }

    static Component mode(FactionTemplate.Mode mode) {
        return PanelLore.tr("position." + switch (mode) {
            case PORTAL -> "portal";
            case STEALTH -> "stealth";
            case AIRDROP -> "airdrop";
            case HORN -> "horn";
            case INSTANT -> "instant";
            case WITH_LEADER -> "with_leader";
        });
    }

    static Component after(FactionTemplate.After after) {
        return PanelLore.tr(after == FactionTemplate.After.ATTACK ? "position.attack" : "position.follow");
    }

    /** 位置列表与详情共用的一行说明：行 id、主队/预备、待遇、实际 Bot、来源、数量、入场 */
    static PanelCell rowCard(ServerPlayer viewer, Edit e, FactionTemplate shown, int squad, Position raw) {
        var s = squad(e, squad);
        int n = count(shown, squad, raw.id());
        var cell = PanelCell.of(rowIcon(viewer, e, shown, squad, raw)).display().hideTooltipParts()
                .name(FactionTemplateCards.botName(viewer, ref(e, shown, squad, raw)), ChatFormatting.AQUA)
                .kv(PanelLore.tr("position.id"), Component.literal(raw.id()), PanelCell.Tone.VALUE)
                .kv(PanelLore.tr("position.treatment"), treatment(e, squad, raw), PanelCell.Tone.VALUE)
                .kv(PanelLore.tr("position.bot"), Component.literal(java.util.Objects.requireNonNullElse(ref(e, shown, squad, raw), "—")), PanelCell.Tone.VALUE)
                .kv(PanelLore.tr("position.source"), source(e, shown, squad, raw), PanelCell.Tone.VALUE)
                .kv(PanelLore.tr("position.count"), Component.literal(Integer.toString(n)), PanelCell.Tone.count(n))
                .kv(PanelLore.tr("position.arrival"), s.entrances().containsKey(raw.id()) ? mode(s.arrival(raw).mode())
                        : PanelLore.tr("position.inherit"), PanelCell.Tone.VALUE)
                .about(PanelLore.tr(raw.value().reserve() ? "position.reserve" : "position.main"));
        if (n == 0) cell.about(PanelLore.tr("position.hidden"));
        return cell;
    }

    static PanelCell squadCard(ServerPlayer viewer, Edit e, FactionTemplate shown, int squad) {
        var s = squad(e, squad);
        var effective = shown.squads().get(squad);
        int main = 0, reserve = 0;
        for (var row : effective.positions()) {
            if (row.value().reserve()) reserve += row.count();
            else main += row.count();
        }
        var leader = s.commander();
        String era = s.era() == null ? null : era(e, squad).label();
        return PanelCell.of(leader == null ? new ItemStack(Items.WHITE_BANNER) : FactionTemplateCards.botIcon(viewer, ref(e, shown, squad, leader)))
                .display().hideTooltipParts().name(PanelLore.tr("faction.squad", squad + 1), ChatFormatting.AQUA)
                .kv(PanelLore.tr("faction.leader"), leader == null ? PanelLore.tr("position.none")
                        : Component.literal(FactionTemplateCards.botName(viewer, ref(e, shown, squad, leader))), PanelCell.Tone.VALUE)
                .kv(PanelLore.tr("position.era"), era == null ? PanelLore.tr("position.none") : Component.literal(era), PanelCell.Tone.VALUE)
                .kv(PanelLore.tr("position.main"), Component.literal(Integer.toString(main)), PanelCell.Tone.count(main))
                .kv(PanelLore.tr("position.reserve"), Component.literal(Integer.toString(reserve)), PanelCell.Tone.count(reserve))
                .kv(PanelLore.tr("position.entrance"), mode(s.entrance().mode()), PanelCell.Tone.VALUE)
                .kv(PanelLore.tr("position.after"), after(s.after()), PanelCell.Tone.VALUE);
    }

    /** 选 Bot：预设写人选补丁，自建改行；回 back */
    static void chooseBot(ServerPlayer p, PanelDraft<Edit> draft, int squad, String id, Runnable back) {
        var raw = row(draft.value(), squad, id);
        if (raw == null) {
            back.run();
            return;
        }
        BotPanel.pick(p, PanelPick.admin(ref(draft.value(), draft.value().effective(), squad, raw), ref -> {
            draft.set(bot(draft.value(), squad, id, ref));
            back.run();
        }), back);
    }

    static Edit bot(Edit e, int squad, String id, String ref) {
        if (!e.custom()) return e.patch(squad, id, "bot", ref == null ? null : new JsonPrimitive(ref));
        var raw = row(e, squad, id);
        return e.withSquad(squad, settle(squad(e, squad).update(raw.choose(ref))));
    }

    /** 没有首领后，「随首领」的队入场和行入场改回直接登场 / 跟随队入场 */
    static FactionTemplate.Squad settle(FactionTemplate.Squad s) {
        if (s.commander() != null) return s;
        var modes = new java.util.LinkedHashMap<>(s.entrances());
        modes.values().removeIf(m -> m.mode() == FactionTemplate.Mode.WITH_LEADER);
        var entrance = s.entrance().mode() == FactionTemplate.Mode.WITH_LEADER ? FactionTemplateLoader.entrance(FactionTemplate.Mode.INSTANT) : s.entrance();
        return new FactionTemplate.Squad(s.era(), s.positions(), entrance, modes, s.after());
    }

    /** 本队第一个没用过的 p1、p2… */
    static String freeId(FactionTemplate.Squad s) {
        for (int i = 1; ; i++) {
            String id = "p" + i;
            if (s.positions().stream().noneMatch(p -> p.id().equals(id))) return id;
        }
    }
}
