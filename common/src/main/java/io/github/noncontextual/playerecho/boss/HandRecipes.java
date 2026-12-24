package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.kits.Abilities;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.deploy.BossGatePresets;
import io.github.noncontextual.playerecho.deploy.GateBatches;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.weapons.MobOrbital;
import io.github.noncontextual.playerecho.weapons.MobOrbitalConfig;
import io.github.noncontextual.playerecho.weapons.TntBombard;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

/** 领袖手搓打击：凑材料、开火、冷却 */
final class HandRecipes {
    private HandRecipes() {}

    static void tickLeaderlessCombat(MinecraftServer server, BossSummons.Instance inst, int now) {
        ServerPlayer field = fieldMember(server, inst);
        if (field == null) BossSummons.finish(server, inst, false);
        else desire(server, inst, field, BossSummons.syncDriver(server, inst, field), now);
    }

    static ServerPlayer fieldMember(MinecraftServer server, BossSummons.Instance inst) {
        for (String name : inst.army.members.keySet()) {
            BotUnit unit = NullArmy.units().get(name);
            if (unit == null || unit.command.held()) continue;
            ServerPlayer player = server.getPlayerList().getPlayer(unit.id);
            if (player != null && player.isAlive()) return player;
        }
        return null;
    }

    static void tryRecipes(MinecraftServer server, BossSummons.Instance inst, ServerPlayer self, ServerPlayer enemy, int now, int start) {
        List<String> recipes = inst.spec.recipes();
        for (int i = start; i < recipes.size(); i++) {
            String recipe = recipes.get(i);
            if (AutoSkills.isAbility(recipe) || now < inst.readyAt.getOrDefault(recipe, 0) || inst.army != null && !inst.army.skillReady(recipe, now)) continue;
            int cd = fireRecipe(server, inst, self, enemy, recipe, now);
            if (cd == HAND_RECIPE && NullArmy.unitOf(self) == null) {
                int done = SummonRequests.humanHandRecipe(server, inst, self, enemy, recipe, now);
                if (done > 0) { recordRecipe(inst, recipe, done, now); return; }
                continue;
            }
            if (cd == HAND_RECIPE) {
                int next = i + 1;
                inst.nextRecipe = next;
                BossSummons.itemFrame(inst, self, frame -> {
                    if (!enemy.isAlive() || !WorldScope.same(self, enemy) || !AutoSkills.legalTarget(server, inst.driver, self, enemy)) return;
                    if (inst.army != null && !inst.army.skillReady(recipe, server.getTickCount())) return;
                    int done = fireHandRecipe(server, inst, self, enemy, recipe, server.getTickCount(), frame);
                    if (done > 0) recordRecipe(inst, recipe, done, server.getTickCount());
                });
                return;
            }
            if (cd > 0) {
                recordRecipe(inst, recipe, cd, now);
                return;
            }
        }
    }

    static void recordRecipe(BossSummons.Instance inst, String recipe, int cooldown, int now) {
        double scale = JamatoBoss.data().cooldownFactor(inst.driver.enemies);
        inst.nextRecipe = -1;
        int ready = now + Math.max(60, (int) Math.round(cooldown * scale));
        inst.readyAt.put(recipe, ready);
        if (inst.army != null) inst.army.skillUsed(recipe, ready);
        inst.driver.restUntil = now + 60;
        inst.abilityStep++;
    }

    /** 与 JamatoBoss.desire 同规格：有敌则追打，全敌清空时优雅撤掉攻击令、就地驻扎 */
    static void desire(MinecraftServer server, BossSummons.Instance inst, ServerPlayer self, ServerPlayer enemy, int now) {
        Squad sq = inst.army.squads[inst.squad];
        UnitOrders.Temp temp = sq.state.temp();
        if (enemy != null && enemy.isAlive() && WorldScope.same(enemy, self)) {
            if (temp == null || !temp.target().equals(enemy.getUUID())) inst.army.attack(List.of(sq), enemy, now, false);
            inst.attacking = true;
            return;
        }
        if (!inst.attacking) return;
        inst.attacking = false;
        if (temp != null) inst.army.revert(server, sq);
        if (inst.march != null && inst.privateArmy()) return;
        // 无首领军队（如黑手党）没有首领可驻守，退回 free 自由活动，不能改成 hold 拴绳导致后续波次或远距离交战被锁成 defendOnly 不还手
        UnitOrders.Order fallback = inst.spec.spawnLeader()
                ? new UnitOrders.Order("hold", UnitOrders.Pt.at(self, self.getYRot()), null, inst.army.id())
                : new UnitOrders.Order("free", null, null, inst.army.id());
        sq.set(new UnitOrders.State(sq.state.stance(), fallback, null));
    }

    static final int HAND_RECIPE = -1;
    /** faction_templates §统一自动化：重炮错开 */
    static final int HEAVY_GAP = 200;
    static int fireRecipe(MinecraftServer server, BossSummons.Instance inst, ServerPlayer self, ServerPlayer enemy, String recipe, int now) {
        double d = Math.sqrt(enemy.distanceToSqr(self));
        boolean enemyElevated = enemy.isFallFlying() || (enemy.getY() - self.getY() >= 5);
        return switch (recipe) {
            case "tntMinecart" -> {
                if (now < inst.driver.quietUntil || d < 8 || d > 64
                        || now - inst.driver.lastHeavy < HEAVY_GAP) yield 0;
                // C21：TNT 矿车只从门批次出，没有地狱门能力就不放
                if (!tntFires(inst.army.token()::allows) || tntGateBusy(inst, self)) yield 0;
                BossGatePresets.Preset preset = BossGatePresets.of(inst.spec.id(), BossGatePresets.Kind.BOMBARD_RING);
                StrikeSettings s = preset.toSettings();
                if (enemyElevated) s.hoverHeight = StrikeSettings.HoverHeight.VERY_HIGH;
                try {
                    inst.tntBatch = GateBatches.openAuto(server, null, inst.army, enemy.level(), enemy.blockPosition(), s,
                            GateBatches.AutoOrder.deploy(() -> {}, java.util.Set.of()).lingering(220).waiting(220), inst.face);
                    yield inst.spec.abilityCooldown();
                } catch (IllegalArgumentException full) {
                    ModLog.LOG.warn("[boss] {} TNT 矿车浮空门开不了：{}", inst.spec.name(), full.getMessage());
                    yield 0;
                }
            }
            case "mobOrbital", "hornReinforce", "hornRaid" -> HAND_RECIPE;
            default -> 0;
        };
    }

    /** 门批次的 TNT 矿车：要地狱门与 TNT 矿车两项能力 */
    static boolean tntFires(java.util.function.Predicate<String> allows) {
        return allows.test(Abilities.NETHER_GATE) && allows.test(Abilities.TNT_MINECART);
    }

    static boolean tntBusy(BossSummons.Instance inst, ServerPlayer self) {
        if (tntGateBusy(inst, self)) return true;
        var last = TntBombard.last(self.getUUID());
        return last != null && last.live() > 0;
    }

    static boolean tntGateBusy(BossSummons.Instance inst, ServerPlayer self) {
        return inst.tntBatch != null || TntBombard.running(self) || TntBombard.cooldownLeft(self) > 0;
    }

    static int fireHandRecipe(MinecraftServer server, BossSummons.Instance inst, ServerPlayer self,
                                      ServerPlayer enemy, String recipe, int now, BotInput.ItemFrame frame) {
        double d = Math.sqrt(enemy.distanceToSqr(self));
        return switch (recipe) {
            case "mobOrbital" -> {
                if (now < inst.driver.quietUntil || d < 10 || d > 96) yield 0;
                if (enemy.level().getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL) yield 0;
                int rodSlot = MobOrbital.loadedRod(self.getInventory().getNonEquipmentItems());
                if (rodSlot < 0) yield 0;
                MobOrbitalConfig cfg = MobOrbital.config(self.getInventory().getItem(rodSlot));
                Vec3 spawnOrigin = MobOrbital.above(enemy);
                String teamName = self.getTeam() == null ? null : self.getTeam().getName();
                if (!frame.swing(rodSlot, BotInput.ItemGesture.CONSUME, () -> MobOrbital.drop(enemy.level(), spawnOrigin, cfg, teamName) > 0)) yield 0;
                self.playSound(SoundEvents.FISHING_BOBBER_RETRIEVE, 1, 1);
                ModLog.LOG.info("[boss] {} Mob Orbital -> {}", inst.spec.name(), enemy.getName().getString());
                yield 600;
            }
            case "hornReinforce", "hornRaid" -> {
                boolean raid = recipe.endsWith("Raid");
                if (raid ? d < 18 || d > 64 : SoloBots.nearbyAllies(server, inst, self, 20) >= 10) yield 0;
                var reserve = SoloBots.reserveNames(server, inst, inst.spec.allocation(true)).stream().limit(6)
                        .map(name -> server.getPlayerList().getPlayerByName(name)).filter(java.util.Objects::nonNull).toList();
                if (reserve.isEmpty()) yield 0;
                if (!FactionDefs.deployFromTokenPanel(inst.spec.army())) {
                    FactionDefs.HornDef horn = FactionDefs.horn(inst.spec.army());
                    int slot = SoloBots.hornSlot(self);
                    if (slot < 0 || self.getCooldowns().isOnCooldown(self.getInventory().getItem(slot))) yield 0;
                    if (!SoloBots.blowHeldHorn(self, horn, slot, frame)) {
                        // Busy hands can persist across the 20-tick recipe cadence. Retry this operation while the target is still valid.
                        if (now % 20 != 19) inst.nextRecipe = inst.spec.recipes().indexOf(recipe);
                        yield 0;
                    }
                }
                var centre = raid ? enemy.position() : self.position();
                var ground = BossSummons.groundAt(inst.world, centre.x, centre.y, centre.z);
                var groups = new LinkedHashMap<FactionDefs.EntrySheet, List<ServerPlayer>>();
                for (var bot : reserve) {
                    String name = bot.getScoreboardName().toLowerCase(Locale.ROOT);
                    var seat = StagedBots.placement(name);
                    String row = inst.ledger != null ? inst.ledger.row(name)
                            : seat == null || seat.address() == null ? null : seat.address().row();
                    var squad = inst.spec.squad();
                    var arrival = row == null ? squad.entrance() : squad.entrances().getOrDefault(row, squad.entrance());
                    groups.computeIfAbsent(arrival.sheet(inst.spec.leaderMode()), ignored -> new ArrayList<>()).add(bot);
                }
                int sent = 0;
                for (var group : groups.entrySet())
                    sent += SoloBots.deployPicked(inst.world, BlockPos.containing(ground), group.getValue(), self, inst.spec.army(), group.getKey());
                yield sent > 0
                        ? (raid ? 900 : 700) : 0;
            }
            default -> 0;
        };
    }
}
