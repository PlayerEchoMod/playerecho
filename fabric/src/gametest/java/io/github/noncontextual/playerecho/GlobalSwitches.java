package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.GtArmies;
import io.github.noncontextual.playerecho.ui.DevTools;
import io.github.noncontextual.playerecho.ui.JoinNotice;
import io.github.noncontextual.playerecho.army.BotJoinLines;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.unit.ElytraNet;
import io.github.noncontextual.playerecho.unit.UnitCap;
import io.github.noncontextual.playerecho.move.LeaderStands;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.input.InputGuard;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.input.MenuGuard;
import io.github.noncontextual.playerecho.dev.CritAudit;
import io.github.noncontextual.playerecho.world.MsptGuard;
import io.github.noncontextual.playerecho.brain.Brain;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.data.Difficulty;
import io.github.noncontextual.playerecho.brain.mt.Mt;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerLevel;
import io.github.noncontextual.playerecho.brain.core.Prof;

/**
 * GameTest 运行时会改的全局开关与探针（v3-gtiso）：一批测试（同一 environment）开场前记下，这批最后一项结束（通过 / 失败 / 超时）时还原，
 * 测试自己没还原、中途失败没走到还原那步的都不带进后面的批次。同一批的几项共用这些值（真全局），批内谁改了别的项也看得到。
 * 新增一个测试里会改的静态开关就在这里加一行；reset 里的「回默认值」只管前面批次留下的意外状态。
 */
final class GlobalSwitches {
    private record Switch<T>(String name, Supplier<T> get, Consumer<T> set) {}

    private record Saved<T>(Switch<T> sw, T value) {
        boolean restore() {
            if (Objects.equals(sw.get().get(), value)) return false;
            sw.set().accept(value);
            return true;
        }
    }

    private static final List<Switch<?>> ALL = new ArrayList<>();
    private static List<Saved<?>> saved;
    private static ServerLevel world;
    private static long timeOfDay;

    private static <T> void sw(String name, Supplier<T> get, Consumer<T> set) {
        ALL.add(new Switch<>(name, get, set));
    }

    static {
        sw("BrainSystem.lod", () -> BrainSystem.lod, v -> BrainSystem.lod = v);
        sw("BrainSystem.engageTiers", () -> BrainSystem.engageTiers, v -> BrainSystem.engageTiers = v);
        sw("BrainSystem.lodFar", () -> BrainSystem.lodFar, v -> BrainSystem.lodFar = v);
        sw("Prof.profile", () -> Prof.profile, v -> Prof.profile = v);
        sw("Mt.threads", () -> Mt.threads, v -> Mt.threads = v);
        sw("Mt.on", () -> Mt.on, v -> Mt.on = v);
        sw("Mt.verify", () -> Mt.verify, v -> Mt.verify = v);
        sw("BrainSystem.recorder", () -> BrainSystem.recorder, v -> BrainSystem.recorder = v);
        // 状态画像手动开着没关（测试中途失败）：批结束收尾写文件；-PstateProf=force 时整轮一段，不动
        sw("StateProf.on", () -> io.github.noncontextual.playerecho.brain.StateProf.on, v -> {
            if ("force".equalsIgnoreCase(System.getProperty("playerecho.stateProf"))) return;
            if (v) io.github.noncontextual.playerecho.brain.StateProf.manualOn();
            else io.github.noncontextual.playerecho.brain.StateProf.manualOff();
        });
        sw("InputSession.debug", () -> InputSession.debug, v -> InputSession.debug = v);
        sw("InputSession.stats", () -> InputSession.stats, v -> InputSession.stats = v);
        sw("TerrainFixture.enabled", () -> TerrainFixture.enabled, v -> TerrainFixture.enabled = v);
        sw("NullArmy.formation", () -> NullArmy.formation, v -> NullArmy.formation = v);
        // 归属人落盘、跨测试留着（design/army_model.md §12 S2）：这批里带过信物的测试首领不带进后面的批次
        sw("Tokens.holders", io.github.noncontextual.playerecho.army.GtArmies::holders, io.github.noncontextual.playerecho.army.GtArmies::restoreHolders);
        sw("GtArmies.holdJoin", () -> GtArmies.holdJoin, v -> GtArmies.holdJoin = v);
        sw("GtArmies.syncJoin", () -> GtArmies.syncJoin, v -> GtArmies.syncJoin = v);
        sw("BotSpawning.JOINS_PER_TICK", () -> BotSpawning.JOINS_PER_TICK, v -> BotSpawning.JOINS_PER_TICK = v);
        sw("LeaderStands.ON", () -> LeaderStands.ON, v -> LeaderStands.ON = v);
        sw("UnitCap", UnitCap::get, UnitCap::set);
        sw("LeaderArmy.logging", () -> LeaderArmy.logging, v -> LeaderArmy.logging = v);
        sw("GtEvents.logging", () -> GtEvents.logging, v -> GtEvents.logging = v);
        sw("GtEvents.notifyLogging", () -> GtEvents.notifyLogging, v -> GtEvents.notifyLogging = v);
        sw("DevTools.itemDescriptions", () -> DevTools.itemDescriptions, v -> DevTools.itemDescriptions = v);
        sw("JoinNotice.enabled", () -> JoinNotice.enabled, v -> JoinNotice.enabled = v);
        sw("BotJoinLines.enabled", () -> BotJoinLines.enabled, v -> BotJoinLines.enabled = v);
        // Spoke 时期的滞留图腾（开发者面板开关，作者 11-15）：用到滞留图腾的测试自己打开，不带进后面的批次
        sw("DevTools.devAbilities", io.github.noncontextual.playerecho.ui.GtDev::devAbilities, io.github.noncontextual.playerecho.ui.GtDev::restoreDevAbilities);
        sw("GtInput.dragonStance", () -> GtInput.dragonStance, v -> GtInput.dragonStance = v);
        sw("Navigator.DRAGON_HOLD", () -> Navigator.DRAGON_HOLD, v -> Navigator.DRAGON_HOLD = v);
        sw("Navigator.BRIDGE_RUN", () -> Navigator.BRIDGE_RUN, v -> Navigator.BRIDGE_RUN = v);
        sw("InputGuard.OFF", () -> InputGuard.OFF, v -> InputGuard.OFF = v);
        sw("ElytraNet.ENABLED", () -> ElytraNet.ENABLED, v -> ElytraNet.ENABLED = v);
        sw("ElytraNet.CHAIN", () -> ElytraNet.CHAIN, v -> ElytraNet.CHAIN = v);
        sw("CritAudit.verbose", () -> CritAudit.verbose, v -> CritAudit.verbose = v);
        sw("MenuGuard.unknownForTests", () -> MenuGuard.unknownForTests, v -> MenuGuard.unknownForTests = v);
        sw("EntryTransportFault.rejectPlayer", () -> EntryTransportFault.rejectPlayer, v -> EntryTransportFault.rejectPlayer = v);
        sw("SharedNavigationProbe.active", () -> SharedNavigationProbe.active, v -> SharedNavigationProbe.active = v);
        sw("AirEscapeSourceProbe.unit", () -> AirEscapeSourceProbe.unit, v -> AirEscapeSourceProbe.unit = v);
        sw("MsptGuard.lagMs", () -> MsptGuard.lagMs, v -> MsptGuard.lagMs = v);
        sw("MsptGuard.probe", () -> MsptGuard.probe, v -> MsptGuard.probe = v);
        sw("MsptGuard.STATE.enabled", () -> MsptGuard.STATE.enabled, v -> MsptGuard.STATE.enabled = v);
        sw("MsptGuard.STATE.high", () -> MsptGuard.STATE.high, v -> MsptGuard.STATE.high = v);
        sw("MsptGuard.STATE.low", () -> MsptGuard.STATE.low, v -> MsptGuard.STATE.low = v);
        sw("MsptGuard.STATE.seconds", () -> MsptGuard.STATE.seconds, v -> MsptGuard.STATE.seconds = v);
        sw("GtInput.useProbe", () -> GtInput.useProbe, v -> GtInput.useProbe = v);
        sw("GtInput.maceDefenceLog", () -> GtInput.maceDefenceLog, v -> GtInput.maceDefenceLog = v);
        sw("GtInput.jumpProbe", () -> GtInput.jumpProbe, v -> GtInput.jumpProbe = v);
        sw("Brain.rProbe", () -> Brain.rProbe, v -> Brain.rProbe = v);
        sw("Brain.healProbe", () -> Brain.healProbe, v -> Brain.healProbe = v);
        sw("Brain.faultHook", () -> Brain.faultHook, v -> Brain.faultHook = v);
        sw("UnitDraw.bestBotForTests", () -> io.github.noncontextual.playerecho.brain.assign.UnitDraw.bestBotForTests,
                v -> io.github.noncontextual.playerecho.brain.assign.UnitDraw.bestBotForTests = v);
        sw("TierFrac.testMode", () -> io.github.noncontextual.playerecho.brain.assign.TierFrac.testMode,
                v -> io.github.noncontextual.playerecho.brain.assign.TierFrac.testMode = v);
        sw("Difficulty", Difficulty::current, Difficulty::set);
        sw("MaceDefence.enabled", () -> io.github.noncontextual.playerecho.brain.skill.reflex.MaceDefence.enabled,
                v -> io.github.noncontextual.playerecho.brain.skill.reflex.MaceDefence.enabled = v);
        sw("MaceAir.DEBUG", () -> io.github.noncontextual.playerecho.brain.skill.mace.MaceAir.DEBUG,
                v -> io.github.noncontextual.playerecho.brain.skill.mace.MaceAir.DEBUG = v);
        sw("AirSmash.PERFECT_CRIT", () -> io.github.noncontextual.playerecho.brain.skill.mace.AirSmash.PERFECT_CRIT,
                v -> io.github.noncontextual.playerecho.brain.skill.mace.AirSmash.PERFECT_CRIT = v);
        sw("AirSmash.CRIT_SPRINT_ON", () -> io.github.noncontextual.playerecho.brain.skill.mace.AirSmash.CRIT_SPRINT_ON,
                v -> io.github.noncontextual.playerecho.brain.skill.mace.AirSmash.CRIT_SPRINT_ON = v);
        sw("AirSmash.CRIT_LEAD_ON", () -> io.github.noncontextual.playerecho.brain.skill.mace.AirSmash.CRIT_LEAD_ON,
                v -> io.github.noncontextual.playerecho.brain.skill.mace.AirSmash.CRIT_LEAD_ON = v);
        sw("BowlRefuge.ENABLED", () -> io.github.noncontextual.playerecho.brain.skill.mobility.BowlRefuge.ENABLED,
                v -> io.github.noncontextual.playerecho.brain.skill.mobility.BowlRefuge.ENABLED = v);
        sw("ShulkerRestock.debug", () -> io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.debug,
                v -> io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.debug = v);
        sw("MainSlot.driftProbe", () -> io.github.noncontextual.playerecho.brain.skill.melee.MainSlot.driftProbe,
                v -> io.github.noncontextual.playerecho.brain.skill.melee.MainSlot.driftProbe = v);
        sw("MainSlot.decisionProbe", () -> io.github.noncontextual.playerecho.brain.skill.melee.MainSlot.decisionProbe,
                v -> io.github.noncontextual.playerecho.brain.skill.melee.MainSlot.decisionProbe = v);
        sw("LosCache.budget", () -> io.github.noncontextual.playerecho.brain.perception.LosCache.budget,
                v -> io.github.noncontextual.playerecho.brain.perception.LosCache.budget = v);
        sw("DescendProbe.VOID_TIMING", () -> io.github.noncontextual.playerecho.brain.mech.DescendProbe.VOID_TIMING,
                v -> io.github.noncontextual.playerecho.brain.mech.DescendProbe.VOID_TIMING = v);
        sw("VoidLanding.VOID_LAND_SCAN", () -> io.github.noncontextual.playerecho.brain.mech.VoidLanding.VOID_LAND_SCAN,
                v -> io.github.noncontextual.playerecho.brain.mech.VoidLanding.VOID_LAND_SCAN = v);
        sw("HearingSwitch.override", () -> io.github.noncontextual.playerecho.brain.perception.HearingSwitch.override,
                v -> io.github.noncontextual.playerecho.brain.perception.HearingSwitch.override = v);
        sw("CoarseLeg.ON", () -> io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseLeg.ON,
                v -> io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseLeg.ON = v);
        sw("ComposeDrive.marchProbe", () -> io.github.noncontextual.playerecho.brain.skill.idle.ComposeDrive.marchProbe,
                v -> io.github.noncontextual.playerecho.brain.skill.idle.ComposeDrive.marchProbe = v);
    }

    private GlobalSwitches() {}

    /** 一批的第一项开场前 */
    static void snapshot(ServerLevel w) {
        List<Saved<?>> out = new ArrayList<>(ALL.size());
        for (Switch<?> s : ALL) out.add(save(s));
        saved = out;
        world = w;
        timeOfDay = w.getDayTime();
    }

    private static <T> Saved<T> save(Switch<T> s) {
        return new Saved<>(s, s.get().get());
    }

    /** 这批最后一项结束后；返回被还原的开关名（日志用） */
    static List<String> restore() {
        List<String> changed = new ArrayList<>();
        if (saved == null) return changed;
        for (Saved<?> s : saved) if (s.restore()) changed.add(s.sw().name());
        if (world != null && world.getDayTime() != timeOfDay) {
            world.setDayTime(timeOfDay);
            changed.add("timeOfDay");
        }
        saved = null;
        world = null;
        return changed;
    }
}
