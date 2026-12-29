package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.kits.Abilities;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.army.BotProfiles;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.deploy.EntryRides;
import io.github.noncontextual.playerecho.deploy.StealthSites;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 单独行动的 Bot：报名、吹号角、单兵道具 */
final class SoloBots {
    private SoloBots() {}

    /** 出场点离地不超过一批门的高度窗口（6 格）：起跳、低飞、站在浅水里召唤也算 */
    static boolean nearGround(ServerLevel world, BlockPos at) {
        for (int d = 1; d <= 6; d++) {
            BlockPos below = at.below(d);
            if (!world.getBlockState(below).getCollisionShape(world, below).isEmpty()) return true;
        }
        return false;
    }

    static List<String> reserveNames(MinecraftServer server, BossSummons.Instance inst, Map<String, Integer> counts) {
        var requested = new LinkedHashMap<String, Integer>();
        for (var row : inst.spec.squad().positions()) {
            String base = Position.baseId(row.id());
            if (row.reserveOnly() && counts.containsKey(base))
                requested.put(row.id(), Math.min(counts.get(base), row.count()));
        }
        if (inst.ledger == null) return inst.army.standbyNames(inst.spec.squad().positions(), requested, inst.owner);
        return inst.ledger.staged(server, requested).stream()
                .map(bot -> bot.getScoreboardName().toLowerCase(Locale.ROOT)).toList();
    }

    static int hornSlot(ServerPlayer self) {
        var inv = self.getInventory();
        int slot = -1;
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (!st.is(Items.GOAT_HORN)) continue;
            if (SpokeSupplies.markedHorn(st)) { slot = i; break; }
            if (slot < 0) slot = i;
        }
        return slot;
    }

    static boolean blowHeldHorn(ServerPlayer self, FactionDefs.HornDef horn, int slot, BotInput.ItemFrame frame) {
        if (slot < 0 || self.getCooldowns().isOnCooldown(self.getInventory().getItem(slot))) return false;
        if (!frame.swing(slot, BotInput.ItemGesture.HOLD)) return false;
        var world = self.level();
        var id = net.minecraft.resources.Identifier.tryParse(horn.instrument());
        if (id != null) world.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.INSTRUMENT).get(id).ifPresent(i ->
                world.playSound(null, self.getX(), self.getY(), self.getZ(), i.value().soundEvent().value(), SoundSource.RECORDS, 16.0f, 1.0f));
        self.getCooldowns().addCooldown(self.getMainHandItem(), 140);
        return true;
    }

    /** 首批、增援与突袭共用同一套号角入场仪态。 */
    static int deployPicked(ServerLevel world, BlockPos centre, List<ServerPlayer> picked, ServerPlayer boss,
                                    String faction, FactionDefs.EntrySheet sheet) {
        return deployPicked(world, centre, picked, boss, faction, sheet, Float.NaN);
    }

    static int deployPicked(ServerLevel world, BlockPos centre, List<ServerPlayer> picked, ServerPlayer boss,
                            String faction, FactionDefs.EntrySheet sheet, float heading) {
        var horn = FactionDefs.horn(faction);
        if (picked.isEmpty()) return 0;
        if (sheet.path() == FactionDefs.EntryPath.HORN && horn.ride() instanceof FactionDefs.BurstRide burst
                && picked.size() > burst.perTick()) picked = picked.subList(0, burst.perTick());
        List<Vec3> sites = StealthSites.find(world, centre, picked.size(), boss == null ? picked.getFirst() : boss,
                new StealthSites.Spacing(horn.spacing(), horn.rings()));
        Vec3 centerVec = Vec3.atCenterOf(centre);
        if (sheet.path() == FactionDefs.EntryPath.HORN && horn.ride() != null) {
            var riders = new ArrayList<EntryRides.Rider>();
            for (int i = 0; i < Math.min(picked.size(), sites.size()); i++) {
                BotUnit u = NullArmy.unitOf(picked.get(i));
                if (u != null) riders.add(new EntryRides.Rider(picked.get(i), u, sites.get(i), heading));
            }
            return EntryRides.send(world, centerVec, riders, horn.ride());
        }
        int sent = 0;
        for (int i = 0; i < picked.size(); i++) {
            ServerPlayer bot = picked.get(i);
            BotUnit u = NullArmy.unitOf(bot);
            if (u == null) continue;
            // DEP1206 B2：落点一律经安全检查，排不下的留在待命区
            if (i >= sites.size()) break;
            Vec3 ground = sites.get(i);
            float yaw = (float) Ballistics.yawTo(centerVec.x - ground.x, centerVec.z - ground.z, Ballistics.YawFormat.TELEPORT);
            if (LeaderSkillDriver.arrive(world, bot, u, ground, yaw, faction, sheet)) sent++;
        }
        return sent;
    }

    static int nearbyAllies(MinecraftServer server, BossSummons.Instance inst, ServerPlayer self, double radius) {
        int near = 0;
        double r2 = radius * radius;
        for (String n : inst.army.members.keySet()) {
            ServerPlayer m = BotProfiles.online(server, n);
            if (m != null && m != self && m.isAlive() && WorldScope.same(m, self) && m.distanceToSqr(self) <= r2) near++;
        }
        return near;
    }

    /** 召唤模板领袖带 orbitalCannon / wolfCannon 技能：复用 AutoSkills.Driver 锁定组、静默期与多敌缩放，放竿与潜影盒补给走 CannonRods */
    static void tickSolo(MinecraftServer server, BossSummons.Instance inst, ServerPlayer self, int now) {
        if (inst.box.busy()) {
            if (inst.box.due(now))
                BossSummons.itemFrame(inst, self, frame -> CannonRods.tickBoxResupply(inst.box, self, server.getTickCount(), frame));
            return;
        }
        if (now % 10 != 0) return;
        ServerPlayer enemy = BossSummons.syncDriver(server, inst, self);
        BotUnit unit = NullArmy.unitOf(self);
        if (unit != null) unit.command.hunt(enemy == null ? null : enemy.getUUID());
        BossSummons.itemFrame(inst, self, frame -> {
            ServerPlayer target = enemy != null && enemy.isAlive() && WorldScope.same(self, enemy)
                    && AutoSkills.legalTarget(server, inst.driver, self, enemy) ? enemy : null;
            soloItemAction(server, inst, self, target, server.getTickCount(), frame);
        });
    }

    static void soloItemAction(MinecraftServer server, BossSummons.Instance inst, ServerPlayer self,
                                       ServerPlayer enemy, int now, BotInput.ItemFrame frame) {
        String ability = inst.spec.ability();
        if (inst.army != null && !inst.army.token().allows(ability)) return;
        if (Abilities.ORBITAL_CANNON.equals(ability) && CannonRods.resupply(inst.box, self, enemy, now, frame)) return;
        if (enemy == null || now < inst.driver.quietUntil || now < inst.driver.restUntil
                || now < inst.readyAt.getOrDefault(ability, 0)) return;
        if (!CannonRods.fire(server, self, enemy, ability, frame, inst.spec.name())) return;
        double cdScale = JamatoBoss.data().cooldownFactor(inst.driver.enemies);
        inst.readyAt.put(ability, now + Math.max(CannonRods.MIN_COOLDOWN, (int) Math.round(inst.spec.abilityCooldown() * cdScale)));
        inst.driver.restUntil = now + CannonRods.REST_TICKS;
        inst.abilityStep++;
    }
}
