package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.deploy.DeploymentReservations;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.PearlDeployment;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.SupplyJobs;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.weapons.TntBombard;
import io.github.noncontextual.playerecho.platform.CommandResult;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.bot.Bots;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 解散、送走、收回待命区 */
public final class Dismissal {
    private Dismissal() {}

    static void voidAll(MinecraftServer server, String holder, String army) {
        int n = 0;
        // 只坠这支军队里 Bot 的 tokenBound 为 true 的（ontology §6）；留下的编队 / 命令身份不变；n 只数坠虚空的
        for (var it = NullArmy.UNITS.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, BotUnit> e = it.next();
            if (!e.getValue().tokenBound() || !army.equals(LeaderArmy.ofUnit(e.getValue()).faction)) continue;
            // NULL_STRIKE §信物触发首领留场
            if (e.getKey().equalsIgnoreCase(holder)) continue;
            ServerPlayer p = BotProfiles.online(server, e.getKey());
            if (p != null) {
                ServerLevel w = p.level();
                SupplyJobs.retire(p);
                p.teleportTo(p.getX(), w.getMinY() - 48, p.getZ());
                BotSpawning.DOOMED.add(new BotSpawning.Doomed(e.getKey(), new int[]{40}));
                n++;
            }
            BotInput.remove(e.getValue().id);
            BrainSystem.remove(e.getValue().id);
            NullArmy.BY_ID.remove(e.getValue().id);
            NullArmy.left(e.getKey(), e.getValue(), false);
            it.remove();
        }
        BotSpawning.PENDING.values().removeIf(pd -> army.equals(pd.army().faction) && !pd.spec().placement().standalone() && Players.traits(pd.spec()).tokenBound());
        int count = n;
        LeaderArmy fallen = LeaderArmy.byId(army);
        if (fallen != null) ArmyBossFacts.current().voided().accept(fallen);
        String label = fallen == null ? army : fallen.label();
        ModLog.LOG.info("[{}] {} 的 {} 被触发：{} 名坠入虚空", label, holder, Tokens.def(army).name(), count); // QUIETCAST1213
    }

    /**
     * 送走这一名（JamatoBoss.remove 送 boss 本人）：在兵表里的、等上线的、坠了虚空只等 DOOMED 倒计时的都算。信物坠虚空以后他已不在兵表里，
     * disband 不认得他，要等倒计时满 40 tick 才离线，这期间「已在场或待上线」挡住下一次召唤；倒计时留着还会把这 40 tick 里新召唤的他 kill 掉。
     * 返回有没有送走什么
     */
    public static boolean sendOff(MinecraftServer server, String name) {
        String key = name.toLowerCase(Locale.ROOT);
        boolean doomed = BotSpawning.DOOMED.removeIf(d -> d.name().equals(key));
        BotSpawning.Pending pending = BotSpawning.PENDING.remove(key);
        BotUnit unit = NullArmy.UNITS.remove(key);
        if (unit != null) {
            BotInput.remove(unit.id);
            BrainSystem.remove(unit.id);
            NullArmy.BY_ID.remove(unit.id);
            io.github.noncontextual.playerecho.brain.control.route.Reservations.get().release(unit.id);
            if (!unit.standalone()) LeaderArmy.ofUnit(unit).forget(key);
        }
        ServerPlayer p = BotProfiles.online(server, key);
        if (p == null) {
            if (pending != null) BotSpawning.CANCELLED_JOINS.put(key, server.getTickCount() + BotSpawning.SPAWN_TIMEOUT);
            return doomed || pending != null || unit != null;
        }
        if (!Bots.ours(p)) return doomed || pending != null || unit != null;
        EquipmentEscrow.restore(p);
        SupplyJobs.retire(p);
        Bots.despawn(p);
        return true;
    }

    /**
     * 解散一支军队（design/army_model.md §1、§2.3；作者 11-15「重新领信物，旧军解散」）：重领信物、管理员强制重发时调。
     * 这支军队的兵全部送走——在场的、待命的、等上线的，信物被触发后留下的那几种也带走（「留下」只针对图腾弹掉）；
     * 它的隐身批次、珍珠批次、地狱门行动、TNT 轰炸按各自现有的取消流程结束（召来随被召成员离场自己中断）；
     * 军队自己的命令与记录清空（LeaderArmy.clearForReissue）。军队对象不换，设置留下。不发新信物，那是调用方的下一步。
     * 返回送走了几名。事件：O(兵数 + 批次数)
     */
    public static int disband(MinecraftServer server, LeaderArmy army) {
        return disband(server, army, false);
    }

    public static int disband(MinecraftServer server, LeaderArmy army, boolean keepTargets) {
        ArmyBossFacts.current().cancelStaging().accept(army);
        // 先结束隐身批次：成员的装备从托管里还回身上、人回到待命位置，再走下面的遣散
        StealthDeployment.disbanded(server, army.faction);
        NullStrike.closeArmy(army);
        TntBombard.disbanded(server, gates -> gates instanceof StrikeJob job && job.army == army);
        Set<String> names = new HashSet<>();
        for (var e : NullArmy.UNITS.entrySet()) if (!e.getValue().standalone() && LeaderArmy.ofUnit(e.getValue()) == army) names.add(e.getKey());
        for (var e : BotSpawning.PENDING.entrySet()) if (e.getValue().army() == army && !(e.getValue().spec().placement().standalone())) names.add(e.getKey());
        PearlDeployment.disbanded(server, army.faction, names);
        for (String name : names) {
            BotSpawning.Pending pending = BotSpawning.PENDING.remove(name);
            if (pending != null) {
                ServerPlayer joining = BotProfiles.online(server, name);
                if (joining == null) BotSpawning.CANCELLED_JOINS.put(name, server.getTickCount() + BotSpawning.SPAWN_TIMEOUT);
                else if (Bots.ours(joining)) retireDisbanded(joining);
            }
            BotUnit unit = NullArmy.UNITS.remove(name);
            if (unit == null) continue;
            BotInput.remove(unit.id);
            BrainSystem.remove(unit.id);
            NullArmy.BY_ID.remove(unit.id);
            ServerPlayer player = server.getPlayerList().getPlayer(unit.id);
            if (player == null) continue;
            // 托管里还不回去的装备（原格被别的东西占了）随这名兵一起离场：解散不因为一件装备停下
            retireDisbanded(player);
        }
        army.clearForReissue(keepTargets);
        LeaderArmy.orphan(army);
        WorldState.save();
        ModLog.LOG.info("[leader] {} 军队解散：送走 {} 名，批次与命令清空", army.faction, names.size());
        return names.size();
    }

    static void retireDisbanded(ServerPlayer player) {
        EquipmentEscrow.restore(player);
        SupplyJobs.retire(player);
        Bots.despawn(player);
    }

    /** design/mafia.md */
    public static boolean fishingHooked(ServerPlayer holder, ItemStack rod, ServerPlayer player) {
        String faction = Tokens.validArmy(rod);
        if (!Tokens.voidsOnHook(rod, faction)) return false;
        BotUnit unit = NullArmy.unitOf(player);
        if (unit == null || unit.standalone() || !player.isAlive()) return false;
        LeaderArmy army = LeaderArmy.ofUnit(unit);
        if (!faction.equals(army.faction) || !holder.getUUID().equals(army.holder())
                || ArmyBossFacts.current().leads().test(army) || !Tokens.carries(holder, faction)) return false;

        String name = player.getName().getString().toLowerCase(Locale.ROOT);
        NullArmy.UNITS.remove(name);
        NullArmy.BY_ID.remove(unit.id);
        BotInput.remove(unit.id);
        BrainSystem.remove(unit.id);
        NullArmy.left(name, unit, true);
        EquipmentEscrow.restore(player);
        SupplyJobs.retire(player);
        Staging.clearProtection(player);
        player.stopRiding();
        player.stopUsingItem();
        player.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        player.teleportTo(player.getX(), player.level().getMinY() - 65, player.getZ());
        BotSpawning.DOOMED.add(new BotSpawning.Doomed(name, new int[]{80}));
        return true;
    }

    /** 遣散每一支军队的兵（独立重锤手不在内，归 dismissFighters）：管理员命令、测试收尾 */
    public static int dismissAll(MinecraftServer server) {
        return dismiss(server, false, null);
    }

    /** 遣散这一支军队的兵（首领的「遣散」只动他下令的那支，design/army_model.md S2.8） */
    public static int dismissAll(MinecraftServer server, LeaderArmy army) {
        return dismiss(server, false, army);
    }

    /** 遣散独立重锤手（在场与正在上线的） */
    public static int dismissFighters(MinecraftServer server) {
        return dismiss(server, true, null);
    }

    private static void despawn(MinecraftServer server, String name, BotUnit unit) {
        Bots.despawn(BotProfiles.online(server, name));
        BotInput.remove(unit.id);
        BrainSystem.remove(unit.id);
        NullArmy.BY_ID.remove(unit.id);
        NullArmy.left(name, unit, false);
    }

    /** army = null：不按军队筛 */
    static int dismiss(MinecraftServer server, boolean fighters, LeaderArmy army) {
        int n = 0;
        for (var it = NullArmy.UNITS.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, BotUnit> e = it.next();
            if (e.getValue().standalone() != fighters || army != null && LeaderArmy.ofUnit(e.getValue()) != army) continue;
            ServerPlayer escrowOwner = server.getPlayerList().getPlayer(e.getValue().id);
            if (escrowOwner != null && !EquipmentEscrow.restore(escrowOwner)) continue;
            if (escrowOwner != null) SupplyJobs.retire(escrowOwner);
            despawn(server, e.getKey(), e.getValue());
            it.remove();
            n++;
        }
        BotSpawning.PENDING.values().removeIf(pd -> (pd.spec().placement().standalone()) == fighters && (army == null || pd.army() == army));
        return n;
    }

    /** 在场独立重锤手的名字（小写） */
    public static List<String> fighterNames() {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, BotUnit> e : NullArmy.UNITS.entrySet()) if (e.getValue().standalone()) out.add(e.getKey());
        return out;
    }

    /** 这个名字是在场的独立重锤手（不分大小写） */
    public static boolean isFighter(String name) {
        BotUnit u = NullArmy.UNITS.get(name.toLowerCase(Locale.ROOT));
        return u != null && u.standalone();
    }

    /** 只遣散在线且位置满足 inside 的 NULL */
    public static int dismissWhere(MinecraftServer server, java.util.function.Predicate<ServerPlayer> inside) {
        int n = 0;
        for (var it = NullArmy.UNITS.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, BotUnit> e = it.next();
            ServerPlayer p = BotProfiles.online(server, e.getKey());
            if (p == null || !inside.test(p)) continue;
            if (!EquipmentEscrow.restore(p)) continue;
            SupplyJobs.retire(p);
            despawn(server, e.getKey(), e.getValue());
            it.remove();
            n++;
        }
        return n;
    }

    /** 这支军队这些编队里的兵（在场的、等上线的）。编队号是各军共用的整数，所以两边都按军队筛 */
    public static java.util.Set<String> selectedForWithdrawal(LeaderArmy army, java.util.Set<Integer> squads) {
        java.util.Set<String> names = new java.util.HashSet<>();
        for (var e : NullArmy.UNITS.entrySet())
            if (!e.getValue().standalone() && LeaderArmy.ofUnit(e.getValue()) == army && army.members.containsKey(e.getKey()) && squads.contains(army.squadOf(e.getKey()))) names.add(e.getKey());
        for (var e : BotSpawning.PENDING.entrySet()) if (e.getValue().army() == army && e.getValue().squad()[0] >= 0 && squads.contains(e.getValue().squad()[0])) names.add(e.getKey());
        return names;
    }

    public static java.util.Set<String> selectedForStageReturn(MinecraftServer server, LeaderArmy army, java.util.Set<Integer> squads) {
        var selected = new java.util.TreeSet<String>();
        for (var member : army.members.entrySet()) {
            if (!squads.contains(member.getValue())) continue;
            BotUnit unit = NullArmy.UNITS.get(member.getKey());
            if (unit == null || LeaderArmy.ofUnit(unit) != army || unit.standalone() || unit.command.held() && !StealthDeployment.awaitingReveal(member.getKey()) && !DeploymentReservations.reserved(member.getKey())) continue;
            var player = server.getPlayerList().getPlayer(unit.id);
            if (player != null && player.isAlive() && !player.isRemoved()) selected.add(member.getKey());
        }
        return selected;
    }

    static CommandResult returnToStage(MinecraftServer server, ServerPlayer leader, LeaderArmy army, java.util.Set<Integer> squads) {
        var selected = selectedForStageReturn(server, army, squads);
        if (selected.isEmpty()) return CommandResult.no("所选编队没有已出兵且在线的 Bot");
        var skipped = new java.util.LinkedHashMap<String, Integer>();
        int returned = 0;
        // RETREAT1212
        var glide = ArmyStealth.cancelGlideOnOrder(squads.stream().map(n -> army.squads[n]).toList());
        WorldState.markDirty();
        glide.commit();
        PearlDeployment.detach(server, selected);
        for (String name : selected) {
            BotUnit unit = NullArmy.UNITS.get(name);
            var player = server.getPlayerList().getPlayer(unit.id);
            StealthDeployment.release(server, name);
            EquipmentEscrow.restore(player);
            SupplyJobs.dropTrips(player, unit.incarnation);
            if (player.containerMenu != player.inventoryMenu) player.closeContainer();
            ItemStack carried = player.containerMenu.getCarried();
            if (!carried.isEmpty()) { player.getInventory().placeItemBackInInventory(carried); player.containerMenu.setCarried(ItemStack.EMPTY); }
            BotInput.of(player).release(player);
            String reason;
            if (!Staging.returnToPlatform(player, leader == null ? player : leader)) reason = "待命位置不可达";
            else {
                TotemRecall.restore(player, unit);
                returned++;
                continue;
            }
            skipped.merge(reason, 1, Integer::sum);
        }
        String text = "已送回待命区 " + returned + " 名";
        for (var e : skipped.entrySet()) text += "；" + e.getKey() + " " + e.getValue() + " 名";
        if (returned == 0) return CommandResult.no(text);
        WorldState.markDirty();
        return CommandResult.ok(text);
    }

    public static CommandResult withdraw(MinecraftServer server, LeaderArmy army, java.util.Set<Integer> squads) {
        java.util.Set<String> names = selectedForWithdrawal(army, squads);
        for (String name : names) {
            ServerPlayer player = BotProfiles.online(server, name);
            if (player != null && !EquipmentEscrow.restore(player)) return CommandResult.no("装备槽位有冲突，请先清空后再遣散");
        }
        PearlDeployment.detach(server, names);
        int n = 0;
        for (String name : names) {
            BotSpawning.Pending pending = BotSpawning.PENDING.remove(name);
            if (pending != null) {
                ServerPlayer joining = BotProfiles.online(server, name);
                if (joining == null) BotSpawning.CANCELLED_JOINS.put(name, server.getTickCount() + BotSpawning.SPAWN_TIMEOUT);
                else Bots.despawn(joining);
            }
            BotUnit unit = NullArmy.UNITS.remove(name);
            if (unit != null) {
                BotInput.remove(unit.id);
                BrainSystem.remove(unit.id);
                NullArmy.BY_ID.remove(unit.id);
                ServerPlayer player = server.getPlayerList().getPlayer(unit.id);
                if (player != null) {SupplyJobs.retire(player);Bots.despawn(player);}
            }
            army.forget(name);
            if (unit != null || pending != null) n++;
        }
        WorldState.save();
        return CommandResult.ok("已遣散 " + n + " 名 Bot");
    }

    /** 遣散这支军队所有待机中的待命兵（含末地观察者假人与未上线的待命请求）；不碰已出场的在场兵 */
    public static int dismissStaged(MinecraftServer server, LeaderArmy army) {
        if (server == null || army == null) return 0;
        List<String> names = new ArrayList<>();
        for (var e : NullArmy.UNITS.entrySet()) {
            BotUnit u = e.getValue();
            if (u.standalone() || LeaderArmy.ofUnit(u) != army || !u.command.held()) continue;
            ServerPlayer p = server.getPlayerList().getPlayer(u.id);
            if (p != null && EquipmentEscrow.held(p)) continue;
            names.add(e.getKey());
        }
        for (var e : BotSpawning.PENDING.entrySet()) {
            BotSpawning.Pending pd = e.getValue();
            if (pd.staged() && pd.army() == army && !pd.spec().placement().standalone()) {
                names.add(e.getKey());
            }
        }
        int sent = 0;
        for (String name : names) {
            BotSpawning.PENDING.remove(name);
            if (sendOff(server, name)) sent++;
        }
        return sent;
    }
}
