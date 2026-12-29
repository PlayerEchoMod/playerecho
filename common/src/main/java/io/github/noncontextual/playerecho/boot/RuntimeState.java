package io.github.noncontextual.playerecho.boot;

import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.brain.control.nav.ReachCache;
import io.github.noncontextual.playerecho.brain.control.route.ExecLog;
import io.github.noncontextual.playerecho.brain.control.route.MoveIntentShadow;
import io.github.noncontextual.playerecho.brain.mech.BowlProbe;
import io.github.noncontextual.playerecho.brain.mech.DescendProbe;
import io.github.noncontextual.playerecho.brain.mech.PearlLanding;
import io.github.noncontextual.playerecho.brain.mt.Mt;
import io.github.noncontextual.playerecho.brain.perception.HearingSwitch;
import io.github.noncontextual.playerecho.deploy.DeploymentReservations;
import io.github.noncontextual.playerecho.dev.DamageLog;
import io.github.noncontextual.playerecho.dev.EndTrial;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.move.FlightPlanAdmission;
import io.github.noncontextual.playerecho.move.FlightRoutes;
import io.github.noncontextual.playerecho.move.LiftProbe;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.ui.DevTools;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.unit.AttentionProbe;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.RelayFollow;
import io.github.noncontextual.playerecho.unit.UnitCap;
import io.github.noncontextual.playerecho.world.CarpetFall;
import io.github.noncontextual.playerecho.world.DeathSound;
import io.github.noncontextual.playerecho.world.MsptGuard;
import io.github.noncontextual.playerecho.world.SpokeNight;
import io.github.noncontextual.playerecho.world.LawFightPatches;
import io.github.noncontextual.playerecho.world.SpentLava;
import io.github.noncontextual.playerecho.unit.BlastZones;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.dev.DescendLog;
import io.github.noncontextual.playerecho.deploy.GenerationCommit;
import io.github.noncontextual.playerecho.deploy.GlideCall;
import io.github.noncontextual.playerecho.army.ArmyBossFacts;
import io.github.noncontextual.playerecho.army.HornControl;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.move.Survival;
import io.github.noncontextual.playerecho.move.WaterExitTakeover;
import io.github.noncontextual.playerecho.input.Hands;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.dev.HumanStats;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIssue;
import io.github.noncontextual.playerecho.army.LeaderClick;
import io.github.noncontextual.playerecho.move.LeaderDeck;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.move.LeaderFooting;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.move.LeaderTrails;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.world.MapSupplies;
import io.github.noncontextual.playerecho.ui.MobOrbitalPanel;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.NullCrew;
import io.github.noncontextual.playerecho.army.NullIds;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.boss.AutoSkills;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.boss.FactionTemplateLoader;
import io.github.noncontextual.playerecho.boss.JamatoBoss;
import io.github.noncontextual.playerecho.weapons.OrbitalCannon;
import io.github.noncontextual.playerecho.deploy.PearlDeployment;
import io.github.noncontextual.playerecho.ui.PearlRodPanel;
import io.github.noncontextual.playerecho.dev.PhysicsAudit;
import io.github.noncontextual.playerecho.unit.PortalFollow;
import io.github.noncontextual.playerecho.dev.PvpSpar;
import io.github.noncontextual.playerecho.unit.SplashImpact;
import io.github.noncontextual.playerecho.deploy.GhastFlight;
import io.github.noncontextual.playerecho.deploy.SilkDrop;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.dev.StateProfRecorder;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.dev.TapeRecorder;
import io.github.noncontextual.playerecho.world.TeamCache;
import io.github.noncontextual.playerecho.weapons.TntBombard;
import io.github.noncontextual.playerecho.army.TotemRecall;
import io.github.noncontextual.playerecho.weapons.WitherCannon;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.mech.ClientMotion;
import io.github.noncontextual.playerecho.brain.mech.VanillaPackets;
import io.github.noncontextual.playerecho.dev.BenchRecorder;
import io.github.noncontextual.playerecho.dev.PlainNav;
import io.github.noncontextual.playerecho.dev.ScanProbe;
import io.github.noncontextual.playerecho.input.CritFixCompat;
import io.github.noncontextual.playerecho.platform.CommonEvents;
import io.github.noncontextual.playerecho.unit.CombatTally;
import io.github.noncontextual.playerecho.weapons.ExplosionRules;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.platform.Hooks;
import net.minecraft.server.MinecraftServer;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 运行期状态登记表（AG1128 R6 S-T1）：持有 static 可变状态的类在这里登记一次「停服时怎么收尾 / 清」，停服前（STOPPING：世界还在，写盘、丢实体）与
 * 停服后（STOPPED：世界已关，清内存）各按本表顺序跑一遍；单人换存档时 JVM 不重启，这张表就是换存档的清理。表外不再另挂 Hooks.STOPPING / STOPPED
 * （ArchitectureGuard：RuntimeStateGuardTest）。
 * 测试专用的开关（GlobalSwitches 的存 / 还原）不在这里。不清的（进程级诊断、启动后只读的注册表、开关）列在 RuntimeStateGuardTest 的基线里，各带一行理由
 */
public final class RuntimeState {
    private RuntimeState() {}

    enum Phase { PROCESS, STARTED, STOPPING, STOPPED, RELOADED }

    record Owner(String name, Phase phase, Consumer<MinecraftServer> clear) {}

    static final List<Owner> OWNERS = new ArrayList<>();
    static final java.util.Map<String, String> DELEGATES = new java.util.LinkedHashMap<>();

    private static void managedBy(String name, String owner) {
        if (DELEGATES.putIfAbsent(name, owner) != null) throw new IllegalArgumentException("duplicate runtime owner " + name);
    }

    private static void started(String name, Runnable c) {
        OWNERS.add(new Owner(name, Phase.STARTED, s -> c.run()));
    }

    private static void started(String name, Consumer<MinecraftServer> c) {
        OWNERS.add(new Owner(name, Phase.STARTED, c));
    }

    private static void reloaded(String name, Runnable c) {
        OWNERS.add(new Owner(name, Phase.RELOADED, s -> c.run()));
    }

    private static void stoppedAndReloaded(String name, Runnable c) {
        stopped(name, c);
        reloaded(name, c);
    }

    private static void stopping(String name, Consumer<MinecraftServer> c) {
        OWNERS.add(new Owner(name, Phase.STOPPING, c));
    }

    private static void stopped(String name, Consumer<MinecraftServer> c) {
        OWNERS.add(new Owner(name, Phase.STOPPED, c));
    }

    private static void stopped(String name, Runnable c) {
        OWNERS.add(new Owner(name, Phase.STOPPED, s -> c.run()));
    }

    private static void processLifetime(Class<?> owner) {
        OWNERS.add(new Owner(owner.getSimpleName(), Phase.PROCESS, server -> {}));
    }

    static {
        processLifetime(ArmyBossFacts.class);
        processLifetime(EquipmentEscrow.class);
        processLifetime(FactionDefs.class);
        processLifetime(FactionTemplateLoader.class);
        processLifetime(Survival.class);
        processLifetime(io.github.noncontextual.playerecho.brain.core.ModLog.class);

        // ---- 停服前：顺序同 R6 前各模块 register() 的挂载顺序 ----
        stopping("NullStrike", server -> NullStrike.runtimeStopping(server, () -> {
            BossSummons.forget();
            AutoSkills.clear();
        }));
        stopping("WorldState", WorldState::runtimeStopping);
        stopping("Staging", Staging::runtimeStopping);
        stopping("GhastFlight", GhastFlight::runtimeStopping);
        stopping("SilkDrop", SilkDrop::runtimeStopping);
        stopping("TntBombard", TntBombard::runtimeStopping);
        stopping("ExplosiveIndex", s -> io.github.noncontextual.playerecho.brain.perception.ExplosiveIndex.clear());
        stopping("Pickables", s -> io.github.noncontextual.playerecho.brain.perception.Pickables.clear());
        stopping("OrbitalCannon", OrbitalCannon::runtimeStopping);
        stopping("SelfPlayTrace", s -> io.github.noncontextual.playerecho.dev.SelfPlayTrace.close());
        stopping("BotTrace", s -> io.github.noncontextual.playerecho.dev.BotTrace.close());
        // ---- 停服后：顺序同 R6 前的挂载顺序（模块各自的在前，PlayerEcho 那一大段在后） ----
        stopped("TotemRecall", TotemRecall::runtimeStopped);
        stopped("WorldState", WorldState::runtimeStopped);
        stopped("BotSaves", io.github.noncontextual.playerecho.world.BotSaves::close);
        stopped("Migration", s -> io.github.noncontextual.playerecho.world.Migration.worldClosed());
        stopped("Kits", KitIssue::runtimeStopped);
        // before PackDefs: datapack PNG skins are handed to the live signer
        OWNERS.add(new Owner("SignedSkins", Phase.STARTED, io.github.noncontextual.playerecho.world.SignedSkins::started));
        OWNERS.add(new Owner("PackDefs", Phase.STARTED, server -> io.github.noncontextual.playerecho.army.PackDefs.reload(server,
                FactionTemplateLoader.reservedAliases())));
        OWNERS.add(new Owner("PackDefs", Phase.RELOADED, server -> io.github.noncontextual.playerecho.army.PackDefs.reload(server,
                FactionTemplateLoader.reservedAliases())));
        stopped("PackDefs", io.github.noncontextual.playerecho.army.PackDefs::clear);
        stopped("Staging", Staging::runtimeStopped);
        stopped("PearlRodPanel", PearlRodPanel::runtimeStopped);
        stopped("PearlDeployment", PearlDeployment::runtimeStopped);
        stopped("MobOrbitalPanel", MobOrbitalPanel::runtimeStopped);
        stopped("NullCrew", NullCrew::runtimeStopped);
        stopped("StealthDeployment", StealthDeployment::runtimeStopped);
        stopped("EntryScene", io.github.noncontextual.playerecho.deploy.EntryScene::runtimeStopped);
        stopped("GlideCall", GlideCall::runtimeStopped);
        stopped("HornControl", HornControl::runtimeStopped);
        stopped("LawFightPatches", LawFightPatches::runtimeStopped);
        stopped("SpentLava", SpentLava::runtimeStopped);
        stopped("MapSupplies", MapSupplies::clear);
        stopped("SkinLibrary", io.github.noncontextual.playerecho.world.SkinLibrary::clear);
        stopped("SignedSkins", io.github.noncontextual.playerecho.world.SignedSkins::stopped);
        stopped("InvPrint", s -> io.github.noncontextual.playerecho.brain.mech.InvPrint.dump("server stopped"));
        stopped("HolderProbe", s -> io.github.noncontextual.playerecho.brain.HolderProbe.dump("server stopped"));
        stopped("TapeRecorder", TapeRecorder::stop);
        stopped("StateProfRecorder", StateProfRecorder::serverStopped);
        stopped("BotInput", BotInput::clear);
        stopped("BrainSystem", io.github.noncontextual.playerecho.brain.BrainSystem::clear);
        stopped("NeedDiagnostics", io.github.noncontextual.playerecho.brain.NeedDiagnostics::reset);
        stopped("TeamCache", TeamCache::tick);
        stopped("MacePack", MacePack::clearLive);
        stopped("HumanStats", HumanStats::clear);
        stopped("McBlockGrid", io.github.noncontextual.playerecho.brain.mech.McBlockGrid::clear);
        stopped("Affordances", io.github.noncontextual.playerecho.brain.control.route.Affordances::clear);
        stopped("WaterExitTakeover", WaterExitTakeover::clearBudget);
        stopped("NullArmy", NullArmy::clear);
        stopped("LeaderNotify", LeaderNotify::clear);
        stopped("PortalFollow", PortalFollow::clear);
        stopped("GateNetwork", io.github.noncontextual.playerecho.deploy.GateNetwork::clear);
        // ---- R6 补上的（摸底 3_state_config.md §2.3「停服时不清」）：换存档后不留上一个存档的作业、镜像、按 UUID 的记录 ----
        stopped("CoarseRoute", io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseRoute::clearAll);
        stopped("LeaderDeck", LeaderDeck::clear);
        stopped("WitherCannon", WitherCannon::clear);
        stopped("UnderscoreCannon", io.github.noncontextual.playerecho.boss.UnderscoreCannon::clear);
        stopped("CannonRods", io.github.noncontextual.playerecho.boss.CannonRods::clear);
        stopped("GateSkillRunner", io.github.noncontextual.playerecho.boss.GateSkillRunner::clear);
        stopped("HostFetch", HostFetch::clear);
        stopped("Hands", Hands::clear);
        stopped("PvpSpar", PvpSpar::clear);
        stopped("SoloBots", io.github.noncontextual.playerecho.army.SoloBots::clear);
        stopped("SplashImpact", SplashImpact::clear);
        stopped("BlastZones", BlastZones::clear);
        stopped("VoidZones", io.github.noncontextual.playerecho.brain.mech.VoidZones::clear);
        stopped("PearlTeleports", io.github.noncontextual.playerecho.brain.perception.PearlTeleports::clear);
        stopped("PearlTrace", io.github.noncontextual.playerecho.brain.mech.PearlTrace::clear);
        stopped("NullIds", NullIds::clear);
        stopped("GenerationCommit", GenerationCommit::clear);
        stopped("LeaderTrails", LeaderTrails::clear);
        stopped("LeaderFooting", LeaderFooting::clear);
        stopped("LeaderClick", LeaderClick::clear);
        stopped("LeaderDispatcher", LeaderDispatcher::clearMemory);
        stopped("Stagger", io.github.noncontextual.playerecho.brain.core.Stagger::reset);
        stopped("NavBudget", io.github.noncontextual.playerecho.brain.control.nav.NavBudget::reset);
        stopped("IdleFacts", io.github.noncontextual.playerecho.unit.IdleFacts::reset);
        stopped("DescendLog", DescendLog::clear);
        stopped("PhysicsAudit", PhysicsAudit::clear);

        started("InputSession", InputSession::resetSessionSwitches);
        stopped("Tokens", Tokens::clearRuntime);
        stopped("SquadPanel", SquadPanel::clear);
        stopped("StrikePanel", StrikePanel::clearRuntime);
        stopped("BowlProbe", BowlProbe::clear);
        stopped("DescendProbe", PearlLanding::clear);
        stopped("MoveIntentShadow", () -> MoveIntentShadow.clear());
        stopped("ExecLog", ExecLog::reset);
        stopped("FlightPlanAdmission", FlightPlanAdmission::clear);
        stopped("FlightRoutes", FlightRoutes::clearRuntime);
        stopped("LiftProbe", LiftProbe::clearCache);
        stopped("MsptGuard", MsptGuard::clearRuntime);
        stopped("SpokeNight", SpokeNight::clearRuntime);
        stopped("DeathSound", DeathSound::clearRuntime);
        stopped("OnlineSkins", io.github.noncontextual.playerecho.world.OnlineSkins::clearRuntime);
        started("AccountSkins", io.github.noncontextual.playerecho.world.AccountSkins::start);
        stopped("AccountSkins", io.github.noncontextual.playerecho.world.AccountSkins::clearRuntime);
        stopped("CarpetFall", CarpetFall::clearRuntime);
        stopped("Mt", Mt::clearRuntime);
        stopped("WorkerChunks", io.github.noncontextual.playerecho.brain.mt.WorkerChunks::clearRuntime);
        stopped("HearingSwitch", HearingSwitch::clearRuntime);
        stopped("RelayFollow", RelayFollow::clear);
        stopped("BotUnit", BotUnit::clearCantReturnNotices);
        stopped("DamageLog", DamageLog::endTick);
        stopped("EndTrial", EndTrial::clearRuntime);
        stopped("DevTools", DevTools::clearRuntime);
        stopped("UnitCap", UnitCap::clearRuntime);
        stopped("GlobalRng", GlobalRng::reset);
        stopped("ClientMotion", ClientMotion::clearRuntime);
        stopped("VanillaPackets", VanillaPackets::clearRuntime);
        stopped("CommonEvents", CommonEvents::clearRuntime);
        stopped("CritFixCompat", CritFixCompat::clearRuntime);
        stopped("ExplosionRules", ExplosionRules::clearRuntime);
        stopped("PlainNav", PlainNav::clearRuntime);
        stopped("BenchRecorder", BenchRecorder::clearRuntime);
        stopped("ScanProbe", ScanProbe::clearRuntime);
        stopped("CombatTally", CombatTally::clearRuntime);
        stoppedAndReloaded("DeploymentReservations", DeploymentReservations::invalidate);
        stoppedAndReloaded("AttentionProbe", AttentionProbe::clearCaches);
        stoppedAndReloaded("ContentRegistry", ContentRegistry::clearDerived);
        reloaded("ReachCache", ReachCache::clear);

        managedBy("TokenBanners", "Tokens"); // TOKBANNER1213
        managedBy("BuiltinKits", "Kits");
        managedBy("AutoSkills", "NullStrike");
        managedBy("BossSummons", "NullStrike");
        managedBy("SummonStaging", "NullStrike");
        managedBy("JamatoBoss", "NullStrike");
        managedBy("GateBatches", "NullStrike");
        managedBy("GateWave", "NullStrike");
        managedBy("SquadTemplates", "WorldState");
        managedBy("TeamFriendlyFire", "WorldState");
        managedBy("Difficulty", "WorldState");
        managedBy("Repertoire", "WorldState");
        managedBy("NavProf", "BrainSystem");
        managedBy("WorldTape", "BrainSystem");
        managedBy("SoundTape", "BrainSystem");
        managedBy("LosCache", "BrainSystem");
        managedBy("Visibility", "BrainSystem");
        managedBy("PlayerIndex", "BrainSystem");
        managedBy("MobIndex", "BrainSystem");
        managedBy("ChunkView", "BrainSystem");
        managedBy("Digest", "BrainSystem");
        managedBy("ReachCache", "McBlockGrid");
        managedBy("LeaderBeds", "NullArmy");
        managedBy("EdgeYield", "BotInput");
        managedBy("SupplyJobs", "NullArmy");
        managedBy("Navigator", "NullArmy");
        managedBy("LeaderGreeting", "NullArmy");
        managedBy("EndRing", "NullArmy");
        managedBy("ElytraNet", "NullArmy");
        managedBy("LeaderArmy", "NullArmy");
        managedBy("NetLandingSites", "ElytraNet");
        managedBy("LeaderStands", "NullArmy");
        managedBy("AllyBlocks", "NullArmy");
        managedBy("Reservations", "LeaderArmy");
        managedBy("StateProf", "StateProfRecorder");
        managedBy("TickProf", "StateProfRecorder");
        managedBy("UxOps", "StrikePanel");
        managedBy("StrikeDeploymentPage", "StrikePanel");
        managedBy("StrikeOrderPage", "StrikePanel");
        managedBy("StrikeTemplatePage", "StrikePanel");
        managedBy("JoinNotice", "DevTools");
        managedBy("BotJoinLines", "DevTools");
        managedBy("Attention", "AttentionProbe");
        managedBy("ArmyHostility", "LeaderArmy");
        managedBy("BotSpawning", "NullArmy");
        managedBy("LeaderCalls", "NullArmy");
        managedBy("LeaderTokens", "NullArmy");
        managedBy("PearlLanding", "DescendProbe");
        managedBy("VoidLanding", "DescendProbe");
        managedBy("Mouse", "BotInput");
        managedBy("Sight", "BotInput");
        managedBy("KitPacks", "Kits");
        managedBy("ClimbQueue", "Navigator");
        managedBy("BlockPreferencePage", "StrikePanel");
        managedBy("StrikeDrafts", "StrikePanel");
        managedBy("SummonLedger", "NullStrike");
    }

    static void install() {
        Hooks.DATAPACK_RELOADED.register(RuntimeState::reload);
        Hooks.STOPPING.register(s -> run(Phase.STOPPING, s));
        Hooks.STOPPED.register(s -> run(Phase.STOPPED, s));
    }

    static void started(MinecraftServer server) {
        run(Phase.STARTED, server);
    }

    static void reload(MinecraftServer server) {
        if (server != null) run(Phase.RELOADED, server);
    }

    /** 一项失败不挡后面的项 */
    static void run(Phase phase, MinecraftServer server) {
        for (Owner o : OWNERS) {
            if (o.phase != phase) continue;
            try {
                o.clear.accept(server);
            } catch (RuntimeException e) {
                ModLog.LOG.error("[runtime-state] {} {} failed", phase, o.name, e);
            }
        }
    }

}
