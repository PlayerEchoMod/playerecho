package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.deploy.GlideCall;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.deploy.StealthSites;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import com.google.gson.JsonObject;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public final class ArmyStealth {
    private ArmyStealth() {}

    public static StealthDeployment.StealthRoster roster() {
        return new StealthDeployment.StealthRoster() {
            @Override public boolean ledBy(String faction, UUID player) {
                LeaderArmy army = LeaderArmy.byId(faction);
                return army != null && army.ledBy(player);
            }

            @Override public UUID leader(String faction) {
                LeaderArmy army = LeaderArmy.byId(faction);
                return army == null ? null : army.leader;
            }

            @Override public boolean leaderGone(String faction, int tick) {
                LeaderArmy army = LeaderArmy.byId(faction);
                return army == null || army.leaderGone(tick);
            }

            @Override public boolean allowsHorn(String faction) {
                LeaderArmy army = LeaderArmy.byId(faction);
                return army != null && army.token().refusal(io.github.noncontextual.playerecho.kits.Abilities.HORN) == null;
            }

            @Override public String refusal(String faction) {
                return LeaderArmy.of(faction).token().refusal(io.github.noncontextual.playerecho.kits.Abilities.HORN);
            }

            @Override public boolean carries(ServerPlayer player, String faction) {
                return Tokens.carries(player, faction);
            }

            @Override public Set<String> staged(String faction, Set<Integer> squads) {
                return StagedBots.stagedIn(LeaderArmy.of(faction), squads);
            }

            @Override public BotUnit named(String name) { return NullArmy.units().get(name); }

            @Override public BotUnit actor(ServerPlayer player) { return NullArmy.unitOf(player); }

            @Override public String unitRefusal(BotUnit unit) { return NullArmy.unitRefusal(unit); }

            @Override public boolean commands(ServerPlayer player, BotUnit unit) { return NullArmy.commands(player, unit); }

            @Override public boolean listed(BotUnit unit, String name) {
                return LeaderArmy.ofUnit(unit).members.containsKey(name);
            }

            @Override public StealthDeployment.IssuedOrder issuedOrder(String faction, String name) {
                LeaderArmy army = LeaderArmy.of(faction);
                int squad = army.members.get(name);
                return new StealthDeployment.IssuedOrder(squad, army.squads[squad].seq);
            }

            @Override public boolean sameOrder(BotUnit unit, String name, int squad, int sequence) {
                LeaderArmy army = LeaderArmy.ofUnit(unit);
                return squad >= 0 && squad < Squad.COUNT && Objects.equals(squad, army.members.get(name))
                        && sequence == army.squads[squad].seq;
            }

            @Override public StealthDeployment.DropRules dropRules(String faction) {
                var horn = FactionDefs.horn(faction);
                return new StealthDeployment.DropRules(new StealthSites.Spacing(horn.spacing(), horn.rings()), horn.auto(), horn.dropHeight(), horn.slowFallTicks(), horn.invisibilityTicks(), horn.ride());
            }
        };
    }

    static GlideCall.RecallRoster glideRoster() {
        return new GlideCall.RecallRoster() {
            @Override public java.util.List<String> candidates(String faction) {
                var army = LeaderArmy.of(faction);
                return army.members.keySet().stream().filter(name -> {
                    var unit = actor(name);
                    return unit != null && LeaderArmy.ofUnit(unit) == army
                            && unit.spec.actions().contains(GlideCall.ACTION);
                }).toList();
            }

            @Override public GlideCall.Order order(String faction, String name) {
                var army = LeaderArmy.of(faction);
                var squad = army.members.get(name);
                return squad == null ? null : new GlideCall.Order(army.squads[squad].identity, army.squads[squad].seq);
            }

            @Override public BotUnit actor(String name) { return NullArmy.units().get(name); }

            @Override public boolean listed(String faction, String name) { return LeaderArmy.of(faction).members.containsKey(name); }

            @Override public UUID leader(String faction) { return LeaderArmy.of(faction).leader; }

            @Override public boolean leaderGone(String faction, int tick) { return LeaderArmy.of(faction).leaderGone(tick); }

            @Override public String startRefusal(ServerPlayer player, String faction) {
                return LeaderArmy.of(faction).token().refusal(io.github.noncontextual.playerecho.kits.Abilities.HORN);
            }

            @Override public void prepareOrder(String faction, BotUnit unit, ServerPlayer player, int tick) {
                unit.attackTick(player, LeaderArmy.of(faction), -1, null, tick);
            }

            @Override public void notify(ServerPlayer player, String message) { LeaderNotify.actionBar(player, message); }
        };
    }

    static GlideCall.OrderCancellation cancelGlideOnOrder(java.util.List<Squad> selected) {
        return new GlideCall.OrderCancellation((faction, name) -> {
            LeaderArmy army = LeaderArmy.of(faction);
            return selected.contains(army.squads[army.squadOf(name)]);
        });
    }

    public static StealthDeployment.Horn horns() {
        return new StealthDeployment.Horn() {
            @Override public JsonObject preferences(ServerPlayer player) { return HornControl.preferences(player); }

            @Override public void refresh(ServerPlayer player) { HornControl.refresh(player); }

            @Override public boolean marked(ItemStack stack) { return SpokeSupplies.markedHorn(stack); }

            @Override public void notify(ServerPlayer player, String message) { LeaderNotify.actionBar(player, message); }
        };
    }
}
