package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.unit.Placement;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.LeaderOrderSpec;
import java.util.Map;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.EntryActions;
import io.github.noncontextual.playerecho.deploy.GateBatches;
import io.github.noncontextual.playerecho.deploy.GateWave;
import io.github.noncontextual.playerecho.deploy.EntryRides;
import io.github.noncontextual.playerecho.deploy.EntryScene;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.TntDeployment;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.weapons.TntBombard;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.boss.JamatoBoss.Phase;
import io.github.noncontextual.playerecho.boss.FactionTemplate.Mode;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;

/** Boss 与指挥官的主动技能：入场、到点施放、部署命令 */
final class LeaderSkillDriver {
    private LeaderSkillDriver() {}

    static void tickFaction(MinecraftServer server, BossSummons.Instance inst, ServerPlayer self, int now) {
        if (self != null) inst.seenOnline = true;
        inst.ledger.observe();
        if (inst.toppingUp && inst.pendingBurst.isEmpty() && self != null && self.isAlive() && inst.stagedReserve.isEmpty()
                && inst.ledger.names().stream().noneMatch(StagedBots::stagedPending)) {
            BossSummons.dispatchRows(server, inst, self, self.blockPosition(), inst.spec.allocation(false));
            inst.toppingUp = !inst.pendingBurst.isEmpty();
            if (inst.toppingUp) return;
        }
        if (inst.spec.spawnLeader() && inst.seenOnline && (self == null || !self.isAlive())) {
            GateSkillRunner.leaderDied(server, inst);
            BossSummons.finish(server, inst, true);
            return;
        }
        if (!inst.pendingBurst.isEmpty()) {
            BossSummons.dispatchRows(server, inst, self, inst.burstCentre, inst.pendingBurst);
            if (!inst.pendingBurst.isEmpty()) return;
            inst.toppingUp = false;
        }
        BotUnit u = self == null ? null : NullArmy.unitOf(self);
        if (u != null && (!inst.privateArmy() || inst.subordinate()) && !inst.tokenIssued) {
            ItemStack tok = Tokens.issue(server, inst.army);
            if (!tok.isEmpty()) {
                boolean room = self.getInventory().add(tok);
                if (!room && inst.subordinate()) {
                    Tokens.heldWithoutItem(server, self, inst.army);
                    ModLog.LOG.info("[summon] {} 背包没有空格，从属军 {} 的信物只记归属", inst.leaderName, inst.army.faction);
                } else if (!room) self.getInventory().setItem(35, tok);
                inst.tokenIssued = true;
            }
        }
        if (u != null && inst.tokenIssued) BossSummons.refill(self);
        if (inst instanceof JamatoBoss.Boss jamato && !inst.privateArmy()) JamatoBoss.refresh(server, jamato, self, now);

        if (inst.phase != Phase.FIGHT) {
            switch (inst.phase) {
                case STAGE -> {
                    if ((!inst.spec.spawnLeader() || u != null) && inst.stagedReserve.isEmpty()
                            && inst.ledger.names().stream().noneMatch(StagedBots::stagedPending) || now > inst.stageUntil) {
                        SummonStaging.cancel(inst);
                        if (!inst.spec.spawnLeader()) {
                            enterMembers(server, inst, null, now);
                        } else if (inst.spec.leaderMode() == Mode.PORTAL) {
                            try { BossSummons.bossGate(server, inst, StrikeSettings.Placement.SURFACE); }
                            catch (IllegalArgumentException full) { ModLog.LOG.warn("[boss] {} 出场门开不了：{}", inst.spec.name(), full.getMessage()); }
                            inst.phase = Phase.BOSS_GATE;
                            inst.phaseAt = now;
                        } else if (self != null && u != null) {
                            if (arriveLeader(inst, self, u)) leaderArrived(inst, now);
                        } else if (now - inst.phaseAt > 600) {
                            ModLog.LOG.warn("[boss] {} 非门登场超时且本人未上线，收尾放弃", inst.spec.name());
                            BossSummons.finish(server, inst, false);
                        }
                    }
                    return;
                }
                case BOSS_GATE -> {
                    if (u != null && !u.command.held()) {
                        leaderArrived(inst, now);
                    } else if ((u == null || u.command.held()) && !inst.retried
                            && BossSummons.gateFailed(inst.bossBatch)) {
                        inst.retried = true;
                        try { BossSummons.bossGate(server, inst, StrikeSettings.Placement.AIR); }
                        catch (IllegalArgumentException full) { ModLog.LOG.warn("[boss] {} 浮空出场门开不了：{}", inst.spec.name(), full.getMessage()); }
                    } else if (inst.gateless || inst.retried && BossSummons.gateFailed(inst.bossBatch)) {
                        enterWithoutGate(inst, self, u, now);
                    } else if (now - inst.phaseAt > 1200) {
                        ModLog.LOG.warn("[boss] {} 一分钟没从门里出来，登场放弃", inst.spec.name());
                        BossSummons.finish(server, inst, false);
                    }
                    return;
                }
                case TROOPS -> {
                    // 领袖出场后统一等 3 秒（60 tick）再开始出兵
                    if (!inst.troopsOpened) {
                        if (!(inst instanceof JamatoBoss.Boss) && now - inst.phaseAt < 60) return;
                        if (self != null && (inst.ledger.names().stream().noneMatch(StagedBots::stagedPending) || now - inst.phaseAt > 600)) {
                            if (inst.spec.memberMode() == Mode.PORTAL) {
                                enterMembers(server, inst, self, now);
                            } else if (now - inst.phaseAt >= 160) {
                                enterMembers(server, inst, self, now);
                            } else {
                                BossSummons.itemFrame(inst, self, frame -> {
                                    FactionDefs.HornDef horn = FactionDefs.horn(inst.spec.army());
                                    int slot = SoloBots.hornSlot(self);
                                    if (!FactionDefs.deployFromTokenPanel(inst.spec.army())
                                            && (inst.spec.leaderMode() == Mode.HORN || inst.spec.memberMode() == Mode.AIRDROP)
                                            && slot >= 0 && !self.getCooldowns().isOnCooldown(self.getInventory().getItem(slot))
                                            && !SoloBots.blowHeldHorn(self, horn, slot, frame)) return;
                                    enterMembers(server, inst, self, now);
                                });
                            }
                        }
                        return;
                    }
                    if (inst.bossBatch != null && GateBatches.of(inst.bossBatch.job) != null && !inst.bossBatch.job.closingDown.closing
                            && (inst.waves.stream().allMatch(w -> w.closing() || !GateWave.live().contains(w)))) {
                        GateBatches.close(inst.bossBatch);
                    }
                    if (inst.waves.stream().noneMatch(GateWave.live()::contains) || now - inst.phaseAt > 2400) {
                        if (inst.bossBatch != null && GateBatches.of(inst.bossBatch.job) != null && !inst.bossBatch.job.closingDown.closing)
                            GateBatches.close(inst.bossBatch);
                        troopsFighting(server, inst, now);
                    }
                    return;
                }
                default -> { return; }
            }
        }

        if (!inst.spec.spawnLeader()) {
            if (inst.friendly() || FactionDefs.customArmy(inst.army.faction) && HandRecipes.fieldMember(server, inst) == null) BossSummons.detach(inst.key);
            else if (now % 20 == 0) {
                if (inst.wave > 0 && inst.wave <= waves(inst).size() && fieldedCount(inst) <= 2) {
                    int next = ++inst.wave;
                    BossSummons.dispatchRows(server, inst, null, inst.gate, waveRows(inst));
                    BossSummons.activeFree(inst.army);
                    BossSummons.plannedOrders(inst);
                    ServerPlayer summoner = inst.summoner == null ? null : server.getPlayerList().getPlayer(inst.summoner);
                    if (summoner != null) LeaderNotify.actionBar(summoner, FactionDefs.name(inst.spec.army()) + "：第 " + next + " 波入场");
                }
                HandRecipes.tickLeaderlessCombat(server, inst, now);
            }
            return;
        }
        if (self != null && self.isAlive() && NullArmy.unitOf(self) != null) GateSkillRunner.tick(server, inst, self, now);
        invokeLeaderSkills(server, inst, self);
    }

    static void invokeLeaderSkills(MinecraftServer server, BossSummons.Instance inst, ServerPlayer self) {
        var unit = self == null ? null : NullArmy.unitOf(self);
        if (unit == null || !self.isAlive() || EntryRides.riding(self)) return;
        if (!unit.hasLeaderSkills()) {
            unit.leaderSkills(player -> {
                int tick = server.getTickCount();
                if (inst.phase != Phase.FIGHT || BossSummons.ACTIVE.get(inst.key) != inst) return;
                if (inst instanceof JamatoBoss.Boss jamato) JamatoBoss.skills(server, jamato, player, tick);
                else if (!inst.spec.ability().isEmpty()) SoloBots.tickSolo(server, inst, player, tick);
                else templateSkills(server, inst, player, tick);
            });
        }
        unit.tickLeaderSkills(self);
    }

    /** 贴地、浮空两次都开不出首领门（水里、岩浆里、末地）：首领上待命平台后直接落地，兵照常跟着出；600 tick 还落不了地才放弃 */
    private static void enterWithoutGate(BossSummons.Instance inst, ServerPlayer self, BotUnit unit, int now) {
        if (!inst.gateless) {
            inst.gateless = true;
            inst.phaseAt = now;
            ModLog.LOG.warn("[boss] {} 这里开不出门，改为直接入场", inst.spec.name());
            var server = inst.world.getServer();
            ServerPlayer summoner = inst.summoner == null ? null : server.getPlayerList().getPlayer(inst.summoner);
            if (summoner != null) LeaderNotify.actionBar(summoner, "这里开不出地狱门，" + inst.spec.name() + " 直接入场");
            if (self == null && !inst.ledger.owns(inst.leaderName)) SummonRequests.stage(inst, inst.leaderUnit);
        } else if (self != null && unit != null && arriveLeader(inst, self, unit)) {
            leaderArrived(inst, now);
        } else if (now - inst.phaseAt > 600) {
            ModLog.LOG.warn("[boss] {} 直接入场也没成，登场放弃", inst.spec.name());
            BossSummons.finish(inst.world.getServer(), inst, false);
        }
    }

    static boolean arriveLeader(BossSummons.Instance inst, ServerPlayer self, BotUnit unit) {
        Vec3 spot = BossSummons.groundAt(inst.world, inst.out.x(), inst.out.y(), inst.out.z());
        return arrive(inst.world, self, unit, spot, inst.out.yaw(), inst.spec.army(), inst.spec.leaderSheet());
    }

    /** 从待命区按入场单子到落点：号角单子走隐身 / 空降（参数读本阵营号角），其余直接登场（DEP1206 第 3 轮） */
    static boolean arrive(ServerLevel world, ServerPlayer bot, BotUnit unit, Vec3 ground, float yaw, String faction, FactionDefs.EntrySheet sheet) {
        if (sheet.path() != FactionDefs.EntryPath.HORN) return placeInstant(world, bot, unit, ground, yaw, sheet.invisibility(faction));
        var horn = FactionDefs.horn(faction);
        if (horn.ride() != null) return EntryRides.send(world, ground.add(Vec3.directionFromRotation(0, yaw)),
                List.of(new EntryRides.Rider(bot, unit, ground)), horn.ride()) > 0;
        return StealthDeployment.arriveAtGround(bot, unit, world, ground, yaw, horn.airdrop() ? horn.dropHeight() : 0,
                horn.slowFallTicks(), sheet.invisibility(faction));
    }

    static boolean placeInstant(ServerLevel world, ServerPlayer self, BotUnit unit, Vec3 spot, float yaw, int invisibilityTicks) {
        if (!EntryActions.relocate(self, world, spot, yaw)) return false;
        EntryActions.conceal(self, unit, invisibilityTicks);
        EntryActions.leaveStaging(self, unit);
        Staging.clearProtection(self);
        return true;
    }

    static void leaderArrived(BossSummons.Instance inst, int now) {
        if (inst.spec.leaderSheet().path() == FactionDefs.EntryPath.HORN)
            EntryScene.begin(inst, inst.world, Vec3.atCenterOf(inst.anchor), FactionDefs.horn(inst.spec.army()).ride());
        if (inst instanceof JamatoBoss.Boss jamato) jamato.outAt = now;
        if (inst.privateArmy() && !inst.friendly() && inst.army.leader == null) {
            inst.army.leader = inst.id;
            WorldState.markDirty();
        }
        inst.phase = Phase.TROOPS;
        inst.phaseAt = now;
    }

    static void enterMembers(MinecraftServer server, BossSummons.Instance inst, ServerPlayer leader, int now) {
        inst.troopsOpened = true;
        inst.wave = 1;
        var rows = inst.ledger.entrance(waveRows(inst));
        BossSummons.dispatchRows(server, inst, leader, leader == null ? inst.gate : inst.anchor, rows);
        if (inst.pendingBurst.isEmpty() && inst.waves.isEmpty()) troopsFighting(server, inst, now);
        else {
            inst.phase = Phase.TROOPS;
            inst.phaseAt = now;
        }
    }

    /** 编制文件写的分波，只用于没有首领的敌军 */
    private static List<Map<String, Integer>> waves(BossSummons.Instance inst) {
        return inst.spec.spawnLeader() || inst.friendly() ? List.of() : inst.spec.squad().waves();
    }

    private static int fieldedCount(BossSummons.Instance inst) {
        int n = 0;
        for (String name : inst.ledger.names()) {
            var u = NullArmy.units().get(name);
            if (u != null && !u.command.held()) n++;
        }
        return n;
    }

    /** 这一波派谁；写明的几波之后（或写的位置都没人）= 整队 */
    private static Map<String, Integer> waveRows(BossSummons.Instance inst) {
        var full = inst.spec.allocation(false);
        var waves = waves(inst);
        if (inst.wave < 1 || inst.wave > waves.size()) return full;
        var out = new java.util.LinkedHashMap<String, Integer>();
        waves.get(inst.wave - 1).forEach((id, most) -> {
            int n = Math.min(most, full.getOrDefault(id, 0));
            if (n > 0) out.put(id, n);
        });
        return out.isEmpty() ? full : out;
    }

    static List<JamatoBoss.Recipe> abilityRows(BossSummons.Instance inst) {
        var out = new ArrayList<JamatoBoss.Recipe>();
        if (inst.spec.spawnLeader() || inst.friendly())
            for (var skill : inst.spec.squad().skills()) if (AutoSkills.isAbility(skill.id())) out.add(JamatoBoss.recipe(skill));
        return out;
    }

    /** 模板首领技能的唯一入口：Boss 召唤与玩家自动化都从这里进 */
    static void templateSkills(MinecraftServer server, BossSummons.Instance inst, ServerPlayer self, int now) {
        tickLeaderSkills(server, inst, self, now);
    }

    static void tickLeaderSkills(MinecraftServer server, BossSummons.Instance inst, ServerPlayer self, int now) {
        // TNT 矿车浮空地狱门全部开齐后，立即触发原版 TntBombard 从全阵列门内喷射矿车
        if (inst.tntBatch != null) {
            if (GateBatches.of(inst.tntBatch.job) == null || inst.tntBatch.job.finished) {
                inst.tntBatch = null;
            } else if (inst.tntBatch.job.all && inst.tntBatch.job.gateCount() > 0 && !inst.tntBatch.job.closingDown.closing) {
                var res = TntDeployment.fire(self, inst.tntBatch.job, inst.world.random.nextLong());
                if (res.ok()) ModLog.LOG.info("[boss] {} TNT 矿车下界门轰炸启动：{}", inst.spec.name(), res);
                inst.tntBatch = null;
            }
        }
        // faction_templates §统一自动化 1：开门 / 凋零炮 / 反锤门等能力行走 AutoSkills 同一个判定 + 分派（JamatoP 同款），只换成本模板的技能行
        List<JamatoBoss.Recipe> rows = abilityRows(inst);
        if (!rows.isEmpty()) {
            inst.driver.heavyBusy = () -> HandRecipes.tntBusy(inst, self);
            AutoSkills.step(server, inst.driver, self, JamatoBoss.data().withRecipes(rows));
        }
        if (inst.nextRecipe >= 0) {
            int start = inst.nextRecipe;
            inst.nextRecipe = -1;
            ServerPlayer enemy = inst.driver.current == null ? null : server.getPlayerList().getPlayer(inst.driver.current);
            if (enemy != null && WorldScope.same(self, enemy) && AutoSkills.legalTarget(server, inst.driver, self, enemy))
                HandRecipes.tryRecipes(server, inst, self, enemy, now, start);
            return;
        }
        if (now % 20 != 0) return;
        ServerPlayer enemy = BossSummons.syncDriver(server, inst, self);
        if (!inst.friendly() && inst.army != null && inst.spec.squad().after() == FactionTemplate.After.ATTACK) // SOLONPE1213
            HandRecipes.desire(server, inst, self, enemy, now);
        if (enemy != null && now >= inst.driver.restUntil) HandRecipes.tryRecipes(server, inst, self, enemy, now, 0);
    }

    static void troopsFighting(MinecraftServer server, BossSummons.Instance inst, int now) {
        EntryScene.end(inst);
        var expected = waveRows(inst);
        if (inst.spec.spawnLeader()) expected.put(inst.spec.squad().commander().id(), 1);
        inst.ledger.report(server, inst.stagedReserve, expected, false);
        if (inst.privateArmy()) {
            for (String member : inst.ledger.names()) {
                var unit = NullArmy.units().get(member);
                if (unit != null && !unit.command.held() && !(inst.subordinate() && unit.id.equals(inst.id))) inst.army.move(member, inst.squad);
            }
            Squad squad = inst.army.squads[inst.squad];
            boolean follow = inst.friendly() || inst.march != null || inst.spec.squad().after() == FactionTemplate.After.FOLLOW;
            squad.set(new UnitOrders.State(follow ? LeaderOrderSpec.get().defStance() : "active",
                    new UnitOrders.Order(follow ? "follow" : "free", null, null, inst.army.id()), null));
        }
        BossSummons.plannedOrders(inst);
        inst.phase = Phase.FIGHT;
        inst.phaseAt = now;
        inst.driver.restUntil = now + 60;
        inst.driver.quietUntil = now + 80;
        AutoSkills.quietCannon(inst.driver, now);
        if (inst instanceof JamatoBoss.Boss jamato) {
            jamato.troopsAt = now;
            jamato.troopGates = inst.waves.stream().mapToInt(w -> w.gates).sum();
            inst.driver.restUntil = 0;
        }
    }
}
