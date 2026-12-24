package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.kits.Abilities;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.deploy.GateRules;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.PearlDeployment;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.world.SettingKey;
import io.github.noncontextual.playerecho.ui.PanelCell.Tone;
import net.minecraft.ChatFormatting;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class StrikeDeploymentPage extends StrikePanel {
    StrikeDeploymentPage(int id, Inventory inv, ServerPlayer viewer, int page) {
        super(id, inv, viewer, View.DEPLOYMENT, page);
    }

    /** 出兵页隐身投送目标的草稿：{种类, 玩家 UUID}；没改过为 null（= 现在的偏好） */
    private static final Map<UUID, String[]> STEALTH_DRAFT = new HashMap<>();

    static void dropDraft(UUID id) { STEALTH_DRAFT.remove(id); }
    static void clearDrafts() { STEALTH_DRAFT.clear(); }

    @Override
    boolean clickPage(int slot, Control c, PanelClick.Click click) {
        switch (c) {
            case STEALTH_TARGET -> {
                String[] d = STEALTH_DRAFT.get(viewer.getUUID());
                StealthPanel.openTarget(viewer, d == null ? StealthPanel.targetKind(viewer) : d[0], d == null ? StealthPanel.targetPlayer(viewer) : d[1],
                        (kind, target) -> {
                            STEALTH_DRAFT.put(viewer.getUUID(), new String[]{kind, target});
                            LeaderNotify.actionBar(viewer, "隐身投送目标：" + stealthTargetLabel(viewer, false) + PanelClick.UNCONFIRMED);
                            openView(viewer, View.DEPLOYMENT);
                        }, () -> openView(viewer, View.DEPLOYMENT));
                return true;
            }
            case EQUIPMENT_RECOVERY -> { openRecovery(viewer); return true; }
            case STEALTH_CANCEL -> { openStealthCancel(viewer); return true; }
            case DEPLOY_RUN -> { return saveDraft(); }
            case DEPLOY_SCOPE -> { DeployShortcut.choose(viewer); return true; }
            case DEPLOY_ROD -> {
                // 隐身方式下这一格 = 把待命编队分配给号角（AC-DEPLOY-SAVED-1「号角手动使用路径保留」），不投送
                if (StrikeDrafts.draftSettings(viewer).transport == StrikeSettings.Transport.STEALTH)
                    SquadPanel.openPick(viewer, new SquadPanel.Pending("stealth", "", "隐身投送", null, () -> openView(viewer, View.DEPLOYMENT)));
                else PearlRodPanel.openRods(viewer);
                return true;
            }
            default -> { return false; }
        }
    }

    @Override
    boolean editDraft(Control c, PanelClick.Click click, int slot) {
        StrikeSettings d = StrikeDrafts.draftSettings(viewer);
        int step = click.step(), dir = click.dir();
        switch (c) {
            case TRANSPORT -> {
                var all = StrikeSettings.Transport.values();
                int index = Math.floorMod(d.transport.ordinal() + dir, all.length);
                for (int n = 0; n < all.length && army.token().refusal(StrikeSettings.transportAbility(all[index])) != null; n++)
                    index = Math.floorMod(index + dir, all.length);
                if (army.token().refusal(StrikeSettings.transportAbility(all[index])) != null) break;
                d.switchTransport(all[index]);
            }
            case DEPLOY_MODE -> {
                // 这支军队的门（珍珠方式：珍珠）能选的几种里轮换；只有一种的阵营没有这一格（renderDeployment）
                List<StrikeSettings.Deploy> all = d.cadences(GateRules.forFaction(army.faction));
                d.deploy = all.get(Math.floorMod(all.indexOf(d.cadence(GateRules.forFaction(army.faction))) + dir, all.size()));
            }
            case DEPLOY_WAVE -> d.deployWave += step;
            case DEPLOY_GAP -> d.deployGap += step;
            default -> {
                return false;
            }
        }
        d.clamp();
        return true;
    }

    private boolean saveDraft() {
        if (!applyDeployment(StrikeDrafts.draftSettings(viewer))) return false;
        String next = switch (NullStrike.settings(viewer, army).transport) {
                    case GATE -> "设好出兵范围后，左键首领面板的「出兵」";
                    case PEARL -> "主手持已绑定的投送竿，右键方块投送";
                    case STEALTH -> "先分配待命 Bot，再" + stealthLaunch(army.faction);
        };
        return showSaved(next);
    }

    private boolean applyDeployment(StrikeSettings d) {
        StrikeSettings s = NullStrike.settings(viewer, army);
        List<LeaderDispatcher.Action> acts = new ArrayList<>();
        if (d.transport != s.transport) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.TRANSPORT, d.transport.name()));
        acts.add(null);   // 换方式会换回该方式记住的节奏，节奏三项按换完之后比
        // 出兵设置对身上每支军队（panel_tidy_1115）：它没有的投送方式、节奏不发给它
        if (!dispatchAll(acts.subList(0, acts.size() - 1)) || !fanSettings(acts, armies, (o, a) -> Abilities.offered(o.faction, StrikeSettings.transportAbility(d.transport)))) return false;
        s = NullStrike.settings(viewer, army);
        acts.clear();
        if (d.transport != StrikeSettings.Transport.STEALTH) {
            if (d.deploy != s.deploy) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.DEPLOY, d.deploy.name().toLowerCase(java.util.Locale.ROOT)));
            if (d.deployWave != s.deployWave) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.DEPLOY_WAVE, String.valueOf(d.deployWave)));
            if (d.deployGap != s.deployGap) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.DEPLOY_GAP, String.valueOf(d.deployGap)));
        }
        if (!dispatchAll(acts) || !fanSettings(acts, armies, (o, a) -> Abilities.offered(o.faction, StrikeSettings.transportAbility(d.transport))
                && (!a.args().contains(SettingKey.DEPLOY.command) || d.cadences(GateRules.forFaction(o.faction)).contains(d.deploy)))) return false;
        String[] t = STEALTH_DRAFT.get(viewer.getUUID());
        if (t != null && !StealthPanel.applyTarget(viewer, t[0], t[1])) {
            LeaderNotify.actionBar(viewer, "保存失败，隐身投送目标未改");
            return false;
        }
        return true;
    }

    static String stealthTargetLabel(ServerPlayer p, boolean real) {
        String[] d = STEALTH_DRAFT.get(p.getUUID());
        if (real || d == null) return StealthPanel.targetLabel(p);
        String label = StealthPanel.kindLabel(d[0]);
        if (d[0].equals("player")) {
            try {
                var t = p.level().getServer().getPlayerList().getPlayer(UUID.fromString(d[1]));
                if (t != null) label = t.getName().getString();
            } catch (IllegalArgumentException ignored) {
                return label;
            }
        }
        return label;
    }

    public static String itemDeployHint(StrikeSettings.Transport t, Abilities.Token token) {
        if (token.refusal(StrikeSettings.transportAbility(t)) != null)
            return token.refusal(StrikeSettings.transportAbility(t)) + "；右键编辑改为" + java.util.Arrays.stream(StrikeSettings.Transport.values())
                    .filter(other -> token.refusal(StrikeSettings.transportAbility(other)) == null).map(other -> other.label).collect(java.util.stream.Collectors.joining("或"));
        return switch (t) {
            case GATE -> null;
            case PEARL -> "珍珠方式用已绑定的投送竿右键方块投送，或右键编辑改为地狱门出兵";
            case STEALTH -> FactionDefs.deployFromTokenPanel(token.faction()) ? null : "隐身方式：" + stealthLaunch(token.faction())
                    + (Abilities.offered(token.faction(), Abilities.NETHER_GATE) ? "，或右键编辑改为地狱门出兵" : "");
        };
    }

    private static String stealthLaunch(String faction) {
        return FactionDefs.deployFromTokenPanel(faction) ? "左键首领面板的「出兵」" : "主手右键" + FactionDefs.horn(faction).label() + "投送";
    }

    /** 解除隐身分配（出兵页的入口）：它自己的确认页，确认 = 解除 → 主面板；做什么、多少名写在确认格的说明里（R12、R17） */
    public static void openStealthCancel(ServerPlayer p) {
        int n = StealthDeployment.ready(p, army(p).faction);
        ItemStack confirm = (n > 0 ? cell(Items.SHEARS, PanelFlow.RELEASE, ChatFormatting.GREEN).left("解除并回到首领面板")
                .intro("解除 " + n + " 名已分配的隐身投送").intro("解除后这些待命 Bot 不再绑定隐身批次").intro("号角恢复召来")
                : cell(Items.GRAY_STAINED_GLASS_PANE, PanelFlow.RELEASE, ChatFormatting.DARK_GRAY).unavailable("没有待命的隐身批次").kv("当前", "没有已分配的", Tone.PLAIN)).build();
        LeaderChoices.open(p, PanelTitle.RELEASE, List.of(), () -> openView(p, View.DEPLOYMENT), new LeaderChoices.Choice(confirm, () -> {
            String r = StealthDeployment.cancelPrepared(p, army(p).faction);
            LeaderNotify.actionBar(p, r);
            if (r.startsWith("已")) openView(p, View.MAIN);
        }), 0);
    }

    @Override
    void renderPage() {
        StrikeSettings s = StrikeDrafts.draftSettings(viewer);
        MinecraftServer server = viewer.level().getServer();
        StrikeSettings.Deploy cadence = s.cadence(GateRules.forFaction(army.faction));
        boolean stealth = s.transport == StrikeSettings.Transport.STEALTH, pearl = s.transport == StrikeSettings.Transport.PEARL;
        int waiting = stagedCount(army);
        long out = NullArmy.units().values().stream().filter(u -> !u.standalone() && LeaderArmy.ofUnit(u) == army && !u.command.held()).count();
        // 这个阵营没有的投送方式不画（§6.3「不适用的格不画，位置不动」）：只有一种方式时没有「投送方式」格；没有珍珠也没有号角时没有竿 / 号角格和回收装备格
        String f = army.faction;
        boolean hasGate = Abilities.offered(f, Abilities.NETHER_GATE), hasPearl = Abilities.offered(f, Abilities.PEARL_ORBITAL),
                hasHorn = Abilities.offered(f, Abilities.HORN);
        if ((hasGate ? 1 : 0) + (hasPearl ? 1 : 0) + (hasHorn ? 1 : 0) > 1)
            put(slot(DEPLOY_L, Control.TRANSPORT), cell(Items.ENDER_PEARL, "投送方式", ChatFormatting.LIGHT_PURPLE));
        if (!stealth) {
            // 节奏只有一种的阵营（下界王国固定成对）不画节奏格；每批人数、批次间隔只有分批用
            if (s.cadences(GateRules.forFaction(army.faction)).size() > 1) put(slot(DEPLOY_L, Control.DEPLOY_MODE), cell(switch (cadence) {
                case SURGE -> Items.PISTON;
                case PAIRS -> Items.RAIL;
                default -> Items.REPEATER;
            }, "出兵节奏", ChatFormatting.AQUA));
            if (cadence == StrikeSettings.Deploy.BATCH) {
                put(slot(DEPLOY_L, Control.DEPLOY_WAVE), cell(Items.PAPER, "每批人数", ChatFormatting.AQUA).count(s.deployWave).intro("每座门每批送几名"));
                put(slot(DEPLOY_L, Control.DEPLOY_GAP), cell(Items.CLOCK, "批次间隔", ChatFormatting.AQUA).count(Math.min(99, s.deployGap)).intro("20 tick = 1 秒"));
            }
        } else {
            // 号角叫什么、到位后怎么整备、有没有召来：这支军队的号角数据（阵营文件 deploy.horn）
            FactionDefs.HornDef horn = FactionDefs.horn(f);
            String targetLabel = horn.ride() instanceof FactionDefs.BurstRide ? "成群投送目标" : horn.ride() != null ? "号角投送目标" : "隐身投送目标";
            put(slot(DEPLOY_L, Control.STEALTH_TARGET), cell(Items.COMPASS, targetLabel, ChatFormatting.AQUA));
            int ready = StealthDeployment.ready(viewer, army.faction);
            put(slot(DEPLOY_L, Control.STEALTH_CANCEL), cell(Items.SHEARS, "解除分配", ChatFormatting.YELLOW).kv("已分配", ready + " 名", Tone.count(ready))
                    .intro(horn.call() ? "解除后号角恢复召来" : "解除后取消本批投送"));
            put(slot(DEPLOY_L, Control.STEALTH_COUNT), cell(Items.NAME_TAG, "已分配", ChatFormatting.GRAY)
                    .intro(stealthLaunch(f)).intro(horn.auto() ? "落点分散，到位后自己穿甲" : "左键" + horn.label() + " 随机错峰穿甲"));
        }
        int recoverable = EquipmentEscrow.recoveryCount(viewer);

        if (pearl) block(slot(DEPLOY_L, Control.DEPLOY_SCOPE), "出兵范围", "珍珠方式按竿绑定的编队投送，在「绑定珍珠竿与范围」更改");
        else if (stealth) {
            // 出兵范围是地狱门的格：这个阵营没有地狱门就不画（§6.3），有的才灰掉写原因
            if (hasGate) block(slot(DEPLOY_L, Control.DEPLOY_SCOPE), "出兵范围", "隐身方式按号角已分配的编队投送，在「分配号角投送」「解除分配」更改");
        } else put(slot(DEPLOY_L, Control.DEPLOY_SCOPE), cell(Items.CHEST, "出兵范围", ChatFormatting.AQUA)
                .intro("选择编队后单独确认保存").intro("只保存范围，不出兵").intro("只用于地狱门出兵"));
        if (pearl) put(slot(DEPLOY_L, Control.DEPLOY_ROD), cell(Items.FISHING_ROD, "绑定珍珠竿与范围", ChatFormatting.AQUA)
                .intro("绑定后记住这根竿和编队").intro("主手持竿右键方块投送").intro("实际投送使用当时准星方块"));
        else if (stealth) {
            boolean token = FactionDefs.deployFromTokenPanel(f);
            put(slot(DEPLOY_L, Control.DEPLOY_ROD), cell(token ? Items.FISHING_ROD : Items.GOAT_HORN, token ? "分配隐身投送" : "分配号角投送", ChatFormatting.AQUA)
                    .intro("分配所选编队的待命 Bot").intro(stealthLaunch(f)));
        }
        else if (hasPearl || hasHorn) block(slot(DEPLOY_L, Control.DEPLOY_ROD), "珍珠竿 / 号角", "只在珍珠或隐身方式下使用");
        int rec = slot(DEPLOY_L, Control.EQUIPMENT_RECOVERY);
        if (recoverable > 0) put(rec, cell(Items.CHEST, "回收装备", ChatFormatting.YELLOW));
        else if (hasPearl || hasHorn) block(rec, "回收装备", "没有可回收的旧装备");
        int run = PanelClick.CONFIRM;
        put(run, cell(Items.LIME_DYE, PanelFlow.SAVE, ChatFormatting.GREEN).intro("只保存参数，不出兵或绑定")
                .kv(PanelLore.row(countStat("待命", waiting, " 名"), countStat("投送中", PearlDeployment.inFlight(), " 名"), countStat("已出兵", out, " 名"))));
    }

    /** 回收装备（出兵页的入口，stance_v3 §10）：选一名角色（打勾），最后一格「回收」= 回收并回主面板；没回收成功留在本页 */
    public static void openRecovery(ServerPlayer leader) {
        var choices = new ArrayList<LeaderChoices.Choice>();
        java.util.UUID[] pick = {null};
        for (var player : leader.level().getServer().getPlayerList().getPlayers()) {
            int count = EquipmentEscrow.recoveryCount(leader, player);
            if (count == 0) continue;
            java.util.UUID id = player.getUUID();
            if (pick[0] == null) pick[0] = id;
            choices.add(tick(Items.CHEST, player.getName().getString(), () -> id.equals(pick[0]), () -> pick[0] = id,
                    "待回收 " + count + " 件，放回该角色背包或现有潜影盒", "不覆盖新装备"));
        }
        var confirm = new LeaderChoices.Choice(cell(Items.CHEST, PanelFlow.RECOVER, ChatFormatting.GREEN).left("回收所选角色的旧装备并回到首领面板").build(), () -> {
            var player = pick[0] == null ? null : leader.level().getServer().getPlayerList().getPlayer(pick[0]);
            if (player == null) { LeaderNotify.actionBar(leader, "先选角色"); return; }
            String result = EquipmentEscrow.reclaim(leader, player);
            LeaderNotify.actionBar(leader, result);
            if (result.startsWith("已")) openView(leader, View.MAIN); else openRecovery(leader);
        }, null, PanelClick.Kind.ACTION, null);
        LeaderChoices.open(leader, PanelTitle.RECOVER, choices, () -> openView(leader, View.DEPLOYMENT), confirm, 0);
    }
}
