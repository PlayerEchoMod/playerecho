package io.github.noncontextual.playerecho.boot;

import io.github.noncontextual.playerecho.boss.SummonStaging;
import io.github.noncontextual.playerecho.brain.data.PickupRequests;
import io.github.noncontextual.playerecho.brain.core.Situations;
import io.github.noncontextual.playerecho.brain.NeedDiagnostics;
import io.github.noncontextual.playerecho.world.LawFightPatches;
import io.github.noncontextual.playerecho.world.SpentLava;
import io.github.noncontextual.playerecho.dev.MovementDiagnostics;
import io.github.noncontextual.playerecho.dev.NavTrace;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitBossFacts;
import io.github.noncontextual.playerecho.army.Relations;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.CritFixCompat;
import io.github.noncontextual.playerecho.dev.DamageLog;
import io.github.noncontextual.playerecho.ui.DevTools;
import io.github.noncontextual.playerecho.ui.DevToolCommands;
import io.github.noncontextual.playerecho.dev.DeveloperCommands;
import io.github.noncontextual.playerecho.brain.core.Dbg;
import io.github.noncontextual.playerecho.dev.HumanStats;
import io.github.noncontextual.playerecho.dev.EndTrial;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.move.FlightRoutes;
import io.github.noncontextual.playerecho.deploy.GateJournal;
import io.github.noncontextual.playerecho.deploy.GateWave;
import io.github.noncontextual.playerecho.deploy.GlideCall;
import io.github.noncontextual.playerecho.deploy.GenerationCommit;
import io.github.noncontextual.playerecho.army.HornControl;
import io.github.noncontextual.playerecho.army.ArmyPearls;
import io.github.noncontextual.playerecho.army.ArmyGates;
import io.github.noncontextual.playerecho.ui.ArmyPanels;
import io.github.noncontextual.playerecho.army.ArmyBossFacts;
import io.github.noncontextual.playerecho.boss.BossBlockRule;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.dev.InputDiagnostics;
import io.github.noncontextual.playerecho.dev.ItemSourceTrace;
import io.github.noncontextual.playerecho.ui.JoinNotice;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderArmyFile;
import io.github.noncontextual.playerecho.army.LeaderClick;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.move.LeaderStands;
import io.github.noncontextual.playerecho.move.LeaderTrails;
import io.github.noncontextual.playerecho.world.MapSupplies;
import io.github.noncontextual.playerecho.weapons.MobOrbital;
import io.github.noncontextual.playerecho.unit.MtSense;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.army.NullCrew;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.ui.StrikeInteractions;
import io.github.noncontextual.playerecho.boss.AutoSkills;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.boss.GateSkillRunner;
import io.github.noncontextual.playerecho.boss.JamatoBoss;
import io.github.noncontextual.playerecho.weapons.OrbitalCannon;
import io.github.noncontextual.playerecho.deploy.PearlDeployment;
import io.github.noncontextual.playerecho.dev.PerfTicks;
import io.github.noncontextual.playerecho.ui.PlayerEchoCommands;
import io.github.noncontextual.playerecho.dev.RuntimeDiagnostics;
import io.github.noncontextual.playerecho.unit.PortalFollow;
import io.github.noncontextual.playerecho.unit.SoldierHost;
import io.github.noncontextual.playerecho.ui.SpecialItemText;
import io.github.noncontextual.playerecho.unit.SplashImpact;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.DeploymentReservations;
import io.github.noncontextual.playerecho.dev.StateProfRecorder;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.army.ArmyStealth;
import io.github.noncontextual.playerecho.unit.SupplyJobs;
import io.github.noncontextual.playerecho.move.Survival;
import io.github.noncontextual.playerecho.move.SwimControl;
import io.github.noncontextual.playerecho.dev.TapeRecorder;
import io.github.noncontextual.playerecho.world.TeamCache;
import io.github.noncontextual.playerecho.army.TeamFriendlyFire;
import io.github.noncontextual.playerecho.army.TeamVisibility;
import io.github.noncontextual.playerecho.dev.TickProf;
import io.github.noncontextual.playerecho.weapons.TntBombard;
import io.github.noncontextual.playerecho.army.TokenItems;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.army.TotemRecall;
import io.github.noncontextual.playerecho.unit.UnitCap;
import io.github.noncontextual.playerecho.dev.UnitDiagnostics;
import io.github.noncontextual.playerecho.ui.UxSettings;
import io.github.noncontextual.playerecho.weapons.WitherCannon;
import io.github.noncontextual.playerecho.world.SpokeNight;
import io.github.noncontextual.playerecho.world.DeathSound;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.CarpetFall;
import io.github.noncontextual.playerecho.world.SkinBundle;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.SituationRows;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import io.github.noncontextual.playerecho.platform.Hooks;
import com.google.gson.JsonObject;
import net.minecraft.server.MinecraftServer;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.brain.mech.InvPrint;

public class PlayerEcho {
    /** 装上（on）或卸下 brain 的调试日志槽 */
    private static void wireDebugLogs(boolean on) {
        io.github.noncontextual.playerecho.brain.Brain.needLog = on ? NeedDiagnostics::logUrgencies : null;
        io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.debug = on ? m -> ModLog.LOG.info("[restock] {} {}", io.github.noncontextual.playerecho.brain.Brain.tickingName(), m) : null;
        io.github.noncontextual.playerecho.brain.skill.command.CommandCommon.DEBUG = on ? m -> ModLog.LOG.info("{} {}", io.github.noncontextual.playerecho.brain.Brain.tickingName(), m) : null;
        io.github.noncontextual.playerecho.brain.skill.melee.SprintHit.DEBUG = on ? m -> ModLog.LOG.info("{} {}", io.github.noncontextual.playerecho.brain.Brain.tickingName(), m) : null;
        io.github.noncontextual.playerecho.brain.skill.sustain.BuffSplash.debug = on ? m -> ModLog.LOG.info("[splash] {} {}", io.github.noncontextual.playerecho.brain.Brain.tickingName(), m) : null;
        io.github.noncontextual.playerecho.brain.skill.escape.SprintKnockbackGap.debug = on ? m -> ModLog.LOG.info("[knock] {} {}", io.github.noncontextual.playerecho.brain.Brain.tickingName(), m) : null;
        io.github.noncontextual.playerecho.brain.Brain.slotSitLog = on ? SoldierHost::slotSitDiag : null;
        io.github.noncontextual.playerecho.brain.BrainFetch.fetchLog = on ? (h, m) -> ModLog.LOG.info("[fetch] {} {}", h.name(), m) : null;
        io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.shieldDebug = on ? m -> ModLog.LOG.info("[shield] {}", m) : null;
    }

    /** 平台入口在装好 Hooks 的平台桥之后调（boot/fabric/FabricEntry） */
    public static void init() {
        io.github.noncontextual.playerecho.brain.core.ItemCategories.get();
        Situations.wire(() -> SituationRows.parse(ContentRegistry.get().situations), (snapshot, busy) -> PickupRequests.get().wantedNearby(snapshot, busy));
        io.github.noncontextual.playerecho.platform.CommonEvents.install();
        CarpetFall.controlledBy(p -> BotInput.active(p) != null);
        Hooks.observation = new RuntimeDiagnostics();
        Hooks.outgoing = io.github.noncontextual.playerecho.ui.English::outgoing;
        io.github.noncontextual.playerecho.army.TokenItems.wireDeaths(io.github.noncontextual.playerecho.boss.GateSkillRunner::died);
        InputBindings.installMovementReflexes();
        BotUnit.wireDeploymentFacts(StealthDeployment::following, io.github.noncontextual.playerecho.deploy.GateBatches::isGateBlock);
        Dbg.wire(InputSession::debugEnabled, () -> TickProf.count(TickProf.DBG_QUIET));
        Survival.wireBlockPreference(LeaderArmy::blockPreference);
        FlightRoutes.wireWindTier(NullArmy::windTier);
        Navigator.wireTrace(NavTrace.observer());
        BotUnit.wireGlide(GlideCall.unitTasks());
        BotUnit.wireDirectory(NullArmy.unitDirectory());
        SupplyJobs.wireIdentity(squad -> squad < io.github.noncontextual.playerecho.army.Squad.COUNT);
        BotUnit.wireRelations(Relations.unitPolicy());
        ArmyBossFacts.install(new ArmyBossFacts(BossSummons::leads, BossSummons::isBoss, BossSummons::isBossArmy,
                JamatoBoss::hasHostileArmies, JamatoBoss::hostileArmy, BossSummons::hostilePlayer, BossBlockRule::editAllowed,
                BossSummons::locks, BossSummons::tokenCarrier, BossSummons::targetGone, BossSummons::refill, JamatoBoss::popped,
                SummonStaging::cancelArmy, GateSkillRunner::voided, BossSummons::allied, BossSummons::march));
        io.github.noncontextual.playerecho.army.GenerationDraft.wireDevTemplates(io.github.noncontextual.playerecho.ui.StrikeCards::deployDevTemplate);
        BotUnit.wireBossFacts(new UnitBossFacts(JamatoBoss::lockFor,
                BossSummons::isBoss));
        BotUnit.wireObserver(new UnitDiagnostics());
        SoldierHost.wireObserver(new MovementDiagnostics());
        BotInput.wireHost(new InputBindings());
        BotInput.wireObserver(new InputDiagnostics());
        InputSession.installDebugLogs(PlayerEcho::wireDebugLogs);
        // 数据文件坏了在启动时就失败，而不是等第一个兵上线
        ContentRegistry content = ContentRegistry.get();
        ModLog.LOG.info("[content] {} skill parameter files, {} factions, {} configuration warnings",
                content.skills.size(), content.factionIds().size(), content.warnings.size());
        ModLog.LOG.info("[skins] {} bundled, {} without a Mojang skin", SkinBundle.get().size(), SkinBundle.get().missing().size());
        Hooks.TICK_END.register(PlayerEcho::tick);
        Hooks.COMMANDS.register((dispatcher, access, env) -> PlayerEchoCommands.register(dispatcher, access, env,
                () -> DeveloperCommands.node(DevToolCommands.PANEL, DevToolCommands.controls()), RuntimeState::reload));
        ItemSourceTrace.register();
        NullArmy.wireSpawnPreparation(DevTools::prepareSpawn);
        NullArmy.wireSpawnObserver(HumanStats.spawnObserver());
        io.github.noncontextual.playerecho.world.BotSaves.register();
        BotSpawning.register();
        ItemCaps.validToken = s -> Tokens.validArmy(s) != null;
        ItemCaps.token = Tokens::isToken;
        ItemCaps.markedItem = s -> Tokens.isToken(s) || DevTools.isTool(s);
        ItemCaps.writeMarkedLore = SpecialItemText::lines;
        ItemCaps.hasManagedLore = SpecialItemText::marked;
        ItemCaps.loreVisible = SpecialItemText::shown;
        ItemCaps.refreshManagedLore = SpecialItemText::refresh;
        ItemCaps.writeInitialLore = SpecialItemText::initial;
        McBlockGrid.digAllowed = LeaderArmy::digAllowed;
        McBlockGrid.placeAllowed = LeaderArmy::placeAllowed;
        McBlockGrid.fetchTicksOf = HostFetch::fetchTicks;
        io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.input = io.github.noncontextual.playerecho.input.InputSnapshotFacts.FACTS;
        io.github.noncontextual.playerecho.brain.perception.Visibility.clientless = io.github.noncontextual.playerecho.bot.Bots::serverSide;
        McBlockGrid.changeListener = (w, pos) -> io.github.noncontextual.playerecho.brain.control.route.Affordances.blockChanged(io.github.noncontextual.playerecho.brain.mt.WorldScope.id(w), pos.getX(), pos.getZ(), w.getServer().getTickCount());
        TotemRecall.register(DevTools::devAbility, BossSummons::jamatoRecall);
        // 首领出门的记录排在兵决策之前（AC-PORTAL-1）
        PortalFollow.networkGate = io.github.noncontextual.playerecho.deploy.GateNetwork::routes;
        PortalFollow.register();
        io.github.noncontextual.playerecho.deploy.GateNetwork.entrant = LeaderArmy::gateEntrant;
        io.github.noncontextual.playerecho.deploy.GateNetwork.personal = LeaderArmy::gateDestOf;
        io.github.noncontextual.playerecho.move.TravelIntent.gateOffers = io.github.noncontextual.playerecho.deploy.GateNetwork::offers;
        // 所有兵的决策：排在 NullArmy（首领、新兵上线）之后、NullStrike（出兵）之前，与 C1a 时 NULL 兵的位置相同
        Hooks.TICK_END.register(server -> {
            long t0 = System.nanoTime();
            MtSense.serverTick(server);
            TeamCache.tick();
            var threads = io.github.noncontextual.playerecho.brain.mt.Mt.threads;
            if (threads > 0) {
                io.github.noncontextual.playerecho.brain.perception.PlayerIndex.beginDecisions(server, BrainSystem.decisionRoster(), TeamCache.epoch(),
                        threads, TeamCache.LOOKUP, BrainSystem::drain);
                try {
                    BrainSystem.tick(server.getTickCount(), InputSession.debugEnabled());
                } finally {
                    io.github.noncontextual.playerecho.brain.perception.PlayerIndex.endDecisions();
                }
            } else {
                BrainSystem.tick(server.getTickCount(), InputSession.debugEnabled());
            }
            long brain = System.nanoTime() - t0;
            PerfTicks.recordBrainNanos(brain);
            TickProf.brain(brain);
        });
        Hooks.TICK_END.register(SupplyJobs::flush);
        Hooks.TICK_END.register(SplashImpact::flush);
        StrikeInteractions.register();
        Hooks.AIR_SWING.register(StrikeInteractions::airSwing);
        Hooks.RIGHT_CLICK.register(StrikeInteractions::rightClick);
        GateWave.configure(JamatoBoss::gateHeightWindow, BossSummons::isBossArmy);
        NullStrike.register(ArmyGates.roster(), StrikeInteractions::protect, server -> {
            BossSummons.tick(server);
            AutoSkills.tick(server);
        }, StrikeInteractions::present);
        LeaderNotify.register();
        LeaderClick.register();
        LeaderDispatcher.wirePresentation(new ArmyPanels());
        LeaderDispatcher.register();
        io.github.noncontextual.playerecho.weapons.WolfCannon.register();
        DevTools.register();
        PerfTicks.register();
        StateProfRecorder.register();
        io.github.noncontextual.playerecho.dev.SelfPlayTrace.install();
        io.github.noncontextual.playerecho.dev.BotTrace.install();
        // AC-END-9 末地测量（dev endtrial）：排在兵决策之后，读的是本 tick 决策完的状态
        EndTrial.register();
        SwimControl.register();
        io.github.noncontextual.playerecho.world.Migration.install(new io.github.noncontextual.playerecho.migrate.Migrations());
        // 玩家分区在本人进服时迁移（离线玩家下次上线；ontology §7）
        Hooks.JOIN.register(p -> { if (WorldState.players() != null) WorldState.players().read(p.getUUID()); });
        WorldState.register(SAVE_PARTICIPANTS);
        GateJournal.register();
        Hooks.TICK_END.register(server -> {
            SpokeNight.maintain(server);
            WorldState.tick(server);
        });
        Kits.register(new KitBindings());
        DeploymentReservations.wireRoster(StagedBots::life, Squad.COUNT);
        Staging.register(NullArmy.stagingRoster());
        PearlDeployment.register(ArmyPearls.roster(), Squad.COUNT);
        WitherCannon.register();
        // 轰炸落点的友 / 敌（tnt_friendly_avoid_1210 §2）：按首领看每个人的关系（Relations 唯一入口）
        TntBombard.register(LeaderDispatcher::hasCommandArmy, LeaderNotify::actionBar, leader -> p -> {
            io.github.noncontextual.playerecho.unit.Rel rel = Relations.of(leader, p);
            return rel.friendly() ? -1 : rel.hostile() ? 1 : 0;
        });
        // 防爆的共享爆炸物索引（design/blast_defence.md §7）：实体载入 / 卸载事件记候选
        Hooks.ENTITY_LOAD.register(io.github.noncontextual.playerecho.brain.perception.ExplosiveIndex::loaded);
        Hooks.ENTITY_UNLOAD.register(io.github.noncontextual.playerecho.brain.perception.ExplosiveIndex::unloaded);
        Hooks.ENTITY_LOAD.register(io.github.noncontextual.playerecho.brain.perception.Pickables::loaded);
        Hooks.ENTITY_UNLOAD.register(io.github.noncontextual.playerecho.brain.perception.Pickables::unloaded);
        MobOrbital.register();
        OrbitalCannon.register();
        NullCrew.register();
        EquipmentEscrow.register(new EquipmentRecoveryBindings());
        StealthDeployment.register(ArmyStealth.roster(), ArmyStealth.horns());
        io.github.noncontextual.playerecho.deploy.GhastFlight.register();
        io.github.noncontextual.playerecho.deploy.SilkDrop.register();
        HornControl.register();
        JoinNotice.register();
        LawFightPatches.register();
        Hooks.TICK_END.register(SpentLava::tick);
        TokenItems.register();
        // 单人游戏里换存档时 JVM 不重启，计数要跟着存档重置
        Hooks.STARTED.register(server -> {
            RuntimeState.started(server);
            NullArmy.resetDatapackSoldiers();
            TeamVisibility.applyDefaults(server.getScoreboard());
            io.github.noncontextual.playerecho.world.SkinLibrary.ensure(io.github.noncontextual.playerecho.world.SkinLibrary.dir());
        });
        CritFixCompat.register();
        Hooks.CHUNK_UNLOAD.register((world, chunk) -> McBlockGrid.chunkUnloaded(world, chunk.getPos().x, chunk.getPos().z));
        // 地图里现成的潜影盒 / 末影箱（MapSupplies，restock_gates_auto_1115 §四）：只随方块实体加载 / 卸载、区块卸载更新
        Hooks.BE_LOAD.register(MapSupplies::loaded);
        Hooks.BE_UNLOAD.register(MapSupplies::unloaded);
        Hooks.CHUNK_UNLOAD.register((world, chunk) -> MapSupplies.chunkUnloaded(world, chunk.getPos().x, chunk.getPos().z));
        Hooks.CHUNK_UNLOAD.register((world, chunk) -> io.github.noncontextual.playerecho.brain.mt.ChunkView.unloaded(world, chunk.getPos().x, chunk.getPos().z));
        // M0 探针（debug 类别 m0，默认关）：每 6000 tick 与关服时打 [holder-probe] 汇总
        if (io.github.noncontextual.playerecho.brain.HolderProbe.ON) Hooks.TICK_END.register(s -> io.github.noncontextual.playerecho.brain.HolderProbe.tick(s.getTickCount()));
        Hooks.DATAPACK_RELOADED.register(server -> InvPrint.reloaded());
        // 停服 / 换存档：所有运行期状态的收尾与清理按 RuntimeState 的登记顺序（AG1128 R6 S-T1）
        RuntimeState.install();
    }

    private static final WorldState.Participants SAVE_PARTICIPANTS = new WorldState.Participants() {
        @Override
        public void load(JsonObject document, MinecraftServer server) {
            Tokens.load(document, BossSummons::ownsToken);
            loadConfiguration(document, server, false);
        }

        @Override
        public void reload(JsonObject document, MinecraftServer server) {
            boolean oldFall = CarpetFall.fakeFall();
            loadConfiguration(document, server, true);
            CarpetFall.reconfigured(server, oldFall);
            NullStrike.reloadSettings();
            RuntimeState.reload(server);
            WorldState.invalidateDocumentViews();
            SpecialItemText.refreshOnline(server);
        }

        private void loadConfiguration(JsonObject document, MinecraftServer server, boolean preserveOrders) {
            SpokeNight.load(document);
            SpokeNight.applyConfiguration(document, server);
            DeathSound.load(document);
            CarpetFall.load(document);
            UnitCap.load(document);
            UxSettings.load(document);
            if (preserveOrders) LeaderArmy.reconfigure(document);
            else LeaderArmyFile.load(document);
            SquadTemplates.load(document);
            DevTools.load(document);
        }

        @Override
        public int upgradeLegacyGeneration(JsonObject settings) {
            return io.github.noncontextual.playerecho.migrate.LegacyGeneration.upgrade(settings);
        }

        @Override
        public void store(JsonObject document) {
            Tokens.store(document);
            SpokeNight.store(document);
            DeathSound.store(document);
            CarpetFall.store(document);
            UnitCap.store(document);
            UxSettings.store(document);
            LeaderArmy.store(document);
            SquadTemplates.store(document);
            DevTools.store(document);
        }

        @Override
        public void started(MinecraftServer server) {
            // 配色包按开关对齐、等重载生效（客户端第一 tick 后才连上来，进世界拿到的就是对齐后的时间线标签）
            SpokeNight.alignAtStart(server);
            LeaderClick.clear();
            LeaderNotify.clear();
            LeaderDispatcher.clearMemory();
            SquadPanel.clear();
            CarpetFall.started();
        }

        @Override
        public void recover(MinecraftServer server) {
            io.github.noncontextual.playerecho.unit.SupplyJobs.compact();
            GateJournal.recover(server);
            io.github.noncontextual.playerecho.deploy.GateSave.recover(server);
            GenerationCommit.recover();
        }

        @Override
        public void beforeClose() {
            UxSettings.load(new JsonObject());
            SquadTemplates.clear();
        }

        @Override
        public void afterClose() {
            TeamFriendlyFire.clear();
        }
    };

    private static void tick(MinecraftServer server) {
        InputSession.refreshDebugLogs();
        DamageLog.endTick();
        TapeRecorder.tick(server);
        // 首领足迹排在兵决策（BrainSystem.tick）之前：跟随者读到的是首领本 tick 的位置
        LeaderTrails.tick(server);
        // 跟随站格按首领重算（足迹记完之后、兵决策之前，docs/design/stand_cells.md）
        LeaderStands.tick(server);
        if (server.getTickCount() % 20 == 0) NullArmy.precacheDatapackSoldiers(server);
    }

}
