package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.boss.BossBlockRule;
import io.github.noncontextual.playerecho.boss.BuiltinDefaults;
import io.github.noncontextual.playerecho.brain.assign.Repertoire;
import io.github.noncontextual.playerecho.army.BotJoinLines;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.TeamFriendlyFire;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.weapons.ExplosionRules;

import io.github.noncontextual.playerecho.world.SpokeNight;

import io.github.noncontextual.playerecho.world.DeathSound;

import io.github.noncontextual.playerecho.world.CarpetFall;
import io.github.noncontextual.playerecho.world.MsptGuard;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.ui.PanelCell.Tone;
import net.minecraft.ChatFormatting;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;

final class StrikeDevPage extends StrikePanel {
    /** generation_1206 G4.4 */
    static final String REPERTOIRE_WIP = "原剧 / 全技能仍在完善中";

    StrikeDevPage(int id, Inventory inv, ServerPlayer viewer, int page) {
        super(id, inv, viewer, View.DEV, page);
    }

    @Override
    boolean clickPage(int slot, Control c, PanelClick.Click click) {
        MinecraftServer server = viewer.level().getServer();
        String msg;
        switch (c) {
            case DIFFICULTY -> { return switchTo(View.DIFFICULTY); }
            case EXPLOSION -> { return switchTo(View.EXPLOSION); }
            case BOSS_BLOCKS -> { return switchTo(View.BOSS_BLOCKS); }
            case REPERTOIRE -> msg = UxSettings.setRepertoire(Repertoire.next());
            case CREDITS -> {
                Credits.tell(viewer);
                LeaderNotify.actionBar(viewer, "鸣谢已列在聊天栏");
                return false;
            }
            case MSPT -> msg = UxSettings.setMsptEnabled(!MsptGuard.STATE.enabled);
            case CARPETFALL -> msg = CarpetFall.set(server, !CarpetFall.fakeFall());
            case SPOKE, SOUND -> {
                // 与命令同一条分发（AC-CMD-3：点击与等价命令同记录、同状态）
                notifyResult(c, LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(viewer), action(c, slot, click)));
                return false;
            }
            case DEV_RECALL -> msg = DevTools.toggleDevAbility("totemRecall", "Spoke 滞留图腾");
            case DEV_TOTEM -> {
                if (Tokens.claimDev(viewer)) {
                    LeaderNotify.actionBar(viewer, "已领取 " + Tokens.devName(viewer.getScoreboardName()));
                    viewer.closeContainer();
                    return true;
                }
                LeaderNotify.actionBar(viewer, unavailable(devTotemProblem(viewer)));
                return false;
            }
            case JOIN_NOTICE -> msg = JoinNotice.toggle();
            case QUIET_JOIN -> msg = DevTools.toggleQuietJoin();
            case QUIET_DEATH -> msg = DevTools.toggleQuietDeath();
            case LEADER -> {
                LeaderNotify.actionBar(viewer, "只读");
                return false;
            }
            case CONFIG_SCOPE -> msg = WorldState.toggleConfigurationScope();
            case MIGRATE_LEGACY -> msg = WorldState.migrateLegacyConfigs(viewer.getUUID());
            case DEFAULTS -> {
                DefaultsPage.open(viewer, () -> openDev(viewer));
                return true;
            }
            case FRIENDLY_FIRE -> msg = TeamFriendlyFire.toggle(server);
            case ITEM_DESCRIPTIONS -> msg = DevTools.toggleItemDescriptions(server);
            case DEBUG -> {
                InputSession.debug = !InputSession.debug;
                msg = "调试：" + (InputSession.debug ? "开" : "关");
            }
            default -> {
                return false;
            }
        }
        if (msg != null) LeaderNotify.actionBar(viewer, msg);
        return false;
    }

    @Override
    void renderPage() {
        var diff = io.github.noncontextual.playerecho.brain.data.Difficulty.current();
        put(slot(DEV_L, Control.DIFFICULTY), cell(StrikeDifficultyPage.diffIcons()[diff.ordinal()], "难度", ChatFormatting.GOLD).intro(StrikeDifficultyPage.SCOPE));
        PanelCell repertoire = cell(Items.MACE, "打法", ChatFormatting.AQUA)
                .intro("只影响之后生成的 NULL 指挥官与 _slicee").intro("与难度互不影响").intro(REPERTOIRE_WIP);
        repertoire.kv("点击切换到", Repertoire.next().label(), Tone.VALUE);
        for (var option : Repertoire.OPTIONS) repertoire.kv(option.label(), option.note(), Tone.VALUE);
        put(slot(DEV_L, Control.REPERTOIRE), repertoire);
        PanelCell mspt = devToggle(Items.CLOCK, "MSPT 保护", MsptGuard.STATE.enabled);
        for (String d : msptDetail()) mspt.intro(d);
        put(slot(DEV_L, Control.MSPT), mspt);
        put(slot(DEV_L, Control.CARPETFALL), devToggle(Items.FEATHER, "Carpet 假人摔伤", CarpetFall.fakeFall()).kv("开", "Carpet 假人会摔伤，暴击条件与原版相同", Tone.VALUE));
        put(slot(DEV_L, Control.CONFIG_SCOPE), cell(Items.WRITABLE_BOOK, "配置", ChatFormatting.AQUA)
                .kv("共享", "沿用本实例的共享设置", Tone.VALUE).kv("隔离", "恢复本存档原有设置", Tone.VALUE));
        put(slot(DEV_L, Control.MIGRATE_LEGACY), cell(Items.CHEST, "迁移旧版配置", ChatFormatting.GOLD)
                .intro("手动迁移旧版存档、凋零轨道炮 / TNT 预设和个人 Kit")
                .kv("备份", "迁前自动保留 .legacy.bak / .bak", Tone.VALUE)
                .kv("合并", "补迁旧 kit 与覆盖，不覆盖新版已有项", Tone.VALUE));
        put(slot(DEV_L, Control.DEFAULTS), cell(Items.WATER_BUCKET, "恢复默认", ChatFormatting.YELLOW)
                .intro("你改过的召唤编制、兵种替换、内置 Kit 和出兵设置，逐项改回默认")
                .kv("已修改", BuiltinDefaults.changed(viewer.getUUID()).size() + " 项", Tone.VALUE));
        put(slot(DEV_L, Control.ITEM_DESCRIPTIONS), devToggle(Items.WRITTEN_BOOK, "道具说明", DevTools.itemDescriptions).intro("特殊物品悬停时的说明").kv("范围", "全服", Tone.VALUE));
        put(slot(DEV_L, Control.DEBUG), devToggle(Items.SPYGLASS, "调试", InputSession.debug).intro("调试日志（重复行限频）；物理诊断用 /playerecho dev diag"));
        var friendlyFire = TeamFriendlyFire.state(viewer.level().getServer().getScoreboard());
        put(slot(DEV_L, Control.FRIENDLY_FIRE), devToggle(Items.SHIELD, "队内伤害",
                friendlyFire == TeamFriendlyFire.State.OPEN).kv("范围", "全部计分板队伍", Tone.VALUE));
        PanelCell credits = cell(Items.WRITTEN_BOOK, "鸣谢", ChatFormatting.GOLD);
        for (String l : Credits.lines()) credits.intro(l);
        put(slot(DEV_L, Control.CREDITS), credits);
        boolean night = SpokeNight.on(), sound = DeathSound.on(), recall = DevTools.devAbility("totemRecall");
        put(slot(DEV_L, Control.SPOKE), devToggle(night ? Items.BLUE_STAINED_GLASS : Items.GRAY_STAINED_GLASS, "光效", night)
                .kv("开", "固定晴朗午夜；深蓝夜空重进世界后生效", Tone.VALUE).kv("关", "恢复原时间与天气循环；配色重进世界后还原", Tone.VALUE).kv("范围", "全服", Tone.VALUE));
        put(slot(DEV_L, Control.SOUND), devToggle(Items.WITHER_SKELETON_SKULL, "死亡音效", sound).intro("玩家死亡时播凋灵生成声").kv("范围", "全服", Tone.VALUE));
        put(slot(DEV_L, Control.DEV_RECALL), devToggle(Items.TOTEM_OF_UNDYING, "Spoke 滞留图腾", recall).intro("原剧只有 JamatoP 时期有").kv("开", "Spoke 时期也有", Tone.VALUE));
        put(slot(DEV_L, Control.DEV_TOTEM), cell(Items.TOTEM_OF_UNDYING, Tokens.devName(null), ChatFormatting.AQUA)
                .unavailable(Tokens.devProblem(viewer)).intro("领取指挥个人军队的图腾").about(PanelLore.tr("kit.single")));
        put(slot(DEV_L, Control.EXPLOSION), cell(Items.TNT, "爆炸破坏", ChatFormatting.AQUA).intro("本模组 TNT 矿车、TNT 轨道炮、凋零轨道炮的地形破坏与掉落物").intro("普通 TNT 与原版爆炸不受影响")
                .kv(switchStat("TNT 矿车", ExplosionRules.tntTerrain)).kv(switchStat("TNT 轨道炮", ExplosionRules.orbitalTerrain))
                .kv(switchStat("凋零轨道炮", ExplosionRules.cannonTerrain)).kv(switchStat("掉落物", ExplosionRules.drops)).kv("范围", "全服", Tone.VALUE));
        put(slot(DEV_L, Control.BOSS_BLOCKS), cell(Items.IRON_PICKAXE, "Boss 战 Bot 方块破坏", ChatFormatting.AQUA).intro("控制 Boss 战中 Boss 及其 Bot 的放置与挖掘权限")
                .kv(switchStat("放置", BossBlockRule.PLACE.enabled)).kv(switchStat("挖掘", BossBlockRule.DIG.enabled)).kv("范围", "Boss 及其 Bot", Tone.VALUE));
        put(slot(DEV_L, Control.JOIN_NOTICE), devToggle(Items.OAK_SIGN, "进入世界提示", JoinNotice.enabled).intro("管理员每个版本第一次进世界时，聊天栏发两行入口提示").kv("范围", "管理员", Tone.VALUE));
        put(slot(DEV_L, Control.QUIET_JOIN), devToggle(Items.PLAYER_HEAD, "简化 Bot 进服提示", BotJoinLines.enabled)
                .kv("开", "Bot 进服、被解散退出不进聊天栏，召唤者动作栏显示生成进度", Tone.VALUE).kv("关", "恢复原版的加入 / 退出消息", Tone.VALUE).kv("范围", "本模组的 Bot", Tone.VALUE));
        put(PanelClick.BACK, PanelClick.backCell("回到主面板"));
        put(slot(DEV_L, Control.QUIET_DEATH), devToggle(Items.SKELETON_SKULL, "简化 Bot 阵亡退出提示", BotJoinLines.deathQuiet)
                .kv("开", "Bot 阵亡、信物触发坠入虚空后的退出不进聊天栏", Tone.VALUE).kv("关", "恢复原版的退出消息", Tone.VALUE).kv("范围", "本模组的 Bot", Tone.VALUE));
        var team = viewer.getTeam();
        put(slot(DEV_L, Control.LEADER), cell(Items.NAME_TAG, "计分板队伍", ChatFormatting.GRAY).intro("查看你当前所在的计分板队伍")
                .kv("队伍", team == null ? "无" : team.getName(), Tone.unset(team == null)));
    }

    /** generation_1206 G5.5 */
    static String devTotemProblem(ServerPlayer viewer) {
        String no = Tokens.devProblem(viewer);
        return no == null ? "领取失败" : no;
    }

    /** 爆炸破坏子面板（panel_rules 守则 14）：一个开关一格；开 = 跟随规则（凋零头看 mobGriefing、TNT 看 tntExplodes），关 = 只伤实体、不破坏方块 */
    private static String[] msptDetail() {
        String d = MsptGuard.describe();
        return MsptGuard.STATE.enabled && d.startsWith("开（") && d.endsWith("）") ? new String[]{d.substring(2, d.length() - 1)} : new String[0];
    }
}
