package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.weapons.ExplosionRules;
import io.github.noncontextual.playerecho.weapons.WitherCannonPattern;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.access.Perm;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import java.util.Optional;

public class CommandScopeGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_multiplayer_edit_scope", structure = "fakesoldiers-gametest:arena", maxTicks = 220)
    public void changingTokenHoldersPreservesArmyRulesAndSeparatesPersonalWeaponSettings(GameTestHelper ctx) {
        var server = ctx.getLevel().getServer();
        var nul = LeaderArmy.nul();
        var other = LeaderArmy.of("nether");
        var original = nul.file.json();
        var originalOther = other.file.json();
        var originalEra = WorldState.root().get(LeaderArmy.PRESET_KEY);
        boolean tnt = ExplosionRules.tntTerrain, orbital = ExplosionRules.orbitalTerrain, cannon = ExplosionRules.cannonTerrain, drops = ExplosionRules.drops;
        String bName = "gt_scope_b";
        LeaderPanelGameTests.run(ctx, "gt_scope_a", (a, tick) -> {
            if (tick == 0) {
                CritFixGameTests.spawn(ctx, bName, new Vec3(14.5, 1, 10.5), 0);
                return false;
            }
            ServerPlayer b = server.getPlayerList().getPlayerByName(bName);
            if (b == null || b.tickCount < 2) return false;
            var profile = new NameAndId(b.getGameProfile());
            var store = WorldState.root().getAsJsonObject(StrikeStore.KEY);
            var oldA = store == null || !store.has(a.getStringUUID()) ? null : store.get(a.getStringUUID()).deepCopy();
            var oldB = store == null || !store.has(b.getStringUUID()) ? null : store.get(b.getStringUUID()).deepCopy();
            try {
                ctx.assertTrue(!Perm.op(a) && !Perm.op(b), "fixture needs two unprivileged players");
                io.github.noncontextual.playerecho.army.TroopFixture.setEra(nul, "spoke");
                b.getInventory().clearContent();
                b.setItemInHand(InteractionHand.MAIN_HAND, Tokens.issue(server, other));
                ctx.assertTrue(set(a, nul, "army", "set", "squaddig", "1", "off"), "A controls NULL mining");
                ctx.assertTrue(set(a, nul, "army", "set", "squadplace", "1", "on"), "A controls NULL placement");
                ctx.assertTrue(set(b, other, "army", "set", "squaddig", "1", "on"), "B controls other mining");
                ctx.assertTrue(set(b, other, "army", "set", "squadplace", "1", "off"), "B controls other placement");
                ctx.assertTrue(set(a, nul, "cannon", "set", "count", "disc", "109"), "ordinary NULL holder sets personal count");
                ctx.assertTrue(set(a, nul, "tnt", "set", "batch", "1") && set(b, other, "tnt", "set", "batch", "2"), "both holders choose a TNT gate batch");
                ctx.assertTrue(!set(b, other, "cannon", "set", "count", "disc", "309"), "Nether Kingdom does not grant artillery to its holder");
                ctx.assertTrue(!set(b, nul, "cannon", "set", "count", "disc", "209"), "other holder cannot set NULL parameters");

                ItemStack nullToken = a.getMainHandItem().copy();
                a.setItemInHand(InteractionHand.MAIN_HAND, b.getMainHandItem().copy());
                b.setItemInHand(InteractionHand.MAIN_HAND, nullToken);
                ctx.assertTrue(!set(a, nul, "army", "set", "squaddig", "1", "on") && !set(b, other, "army", "set", "squaddig", "1", "off"),
                        "old holders lose their respective army privileges");
                ctx.assertTrue(!nul.digAllowed(1) && nul.placeAllowed(1) && other.digAllowed(1) && !other.placeAllowed(1),
                        "opposite squad rules remain with their armies after exchange");
                ctx.assertTrue(set(a, other, "army", "set", "squadplace", "1", "on") && set(b, nul, "army", "set", "squadplace", "1", "off"),
                        "new holders can change their own armies");
                ctx.assertTrue(!nul.digAllowed(1) && !nul.placeAllowed(1) && other.digAllowed(1) && other.placeAllowed(1),
                        "single-operation changes preserve the other operation");
                ctx.assertTrue(set(b, nul, "cannon", "set", "count", "disc", "209"), "B sets a different NULL count");
                ctx.assertTrue(set(a, other, "tnt", "set", "batch", "3") && set(b, nul, "tnt", "set", "batch", "4"), "new holders select different batches");
                ctx.assertTrue(WorldState.save(), "server commits both sets of preferences");
                try {
                    var disk = WorldState.read(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT));
                    ctx.assertTrue(StrikeStore.read(disk, a.getUUID(), nul.faction).tnt.batch == 1
                            && StrikeStore.read(disk, b.getUUID(), other.faction).tnt.batch == 2
                            && StrikeStore.read(disk, a.getUUID(), other.faction).tnt.batch == 3
                            && StrikeStore.read(disk, b.getUUID(), nul.faction).tnt.batch == 4,
                            "the real server save file has all four personal batch selections");
                } catch (java.io.IOException failure) {
                    throw new java.io.UncheckedIOException(failure);
                }
                NullStrike.reloadSettings();
                ctx.assertTrue(NullStrike.settings(a, nul).cannon.count(WitherCannonPattern.Pattern.DISC) == 109
                        && NullStrike.settings(b, nul).cannon.count(WitherCannonPattern.Pattern.DISC) == 209,
                        "a newly tokened leader uses a personal artillery profile after a cache reload");
                ctx.assertTrue(NullStrike.settings(a, nul).tnt.batch == 1 && NullStrike.settings(b, other).tnt.batch == 2
                        && NullStrike.settings(a, other).tnt.batch == 3 && NullStrike.settings(b, nul).tnt.batch == 4,
                        "four player and army TNT selections survive command writes and a cache reset");
                for (String ability : new String[]{"cannon", "tnt"})
                    ctx.assertTrue(!set(b, nul, ability, "set", "blocks", "keep"), "valid holder cannot override dev terrain with " + ability);

                server.getPlayerList().op(profile, Optional.of(LevelBasedPermissionSet.OWNER), Optional.empty());
                StrikePanel.openDev(b);
                GtFixtures.press(ctx, b, StrikePanel.Control.EXPLOSION, 0);
                GtFixtures.press(ctx, b, StrikePanel.Control.EXPLOSION_CANNON, 0);
                ctx.assertTrue(ExplosionRules.cannonTerrain != cannon && ExplosionRules.tntTerrain == tnt,
                        "administrator changes one live server rule");
                server.getPlayerList().deop(profile);
                GtFixtures.press(ctx, b, StrikePanel.Control.EXPLOSION_CANNON, 0);
                ctx.assertTrue(!(b.containerMenu instanceof StrikePanel) && ExplosionRules.cannonTerrain != cannon,
                        "even a valid leader cannot reuse an already-open dev screen after losing operator");
                ctx.assertTrue(!set(b, nul, "cannon", "set", "blocks", "follow") && ExplosionRules.cannonTerrain != cannon,
                        "a non-operator holder cannot restore the global rule through a leader command");
                return true;
            } finally {
                if (Perm.op(b)) server.getPlayerList().deop(profile);
                b.closeContainer();
                a.getInventory().clearContent();
                b.getInventory().clearContent();
                io.github.noncontextual.playerecho.army.GtArmies.releaseHolder(a.getUUID());
                io.github.noncontextual.playerecho.army.GtArmies.releaseHolder(b.getUUID());
                CritFixGameTests.kill(ctx, bName);
                NullStrike.reloadSettings();
                var current = WorldState.root().getAsJsonObject(StrikeStore.KEY);
                if (current != null) {
                    if (oldA == null) current.remove(a.getStringUUID()); else current.add(a.getStringUUID(), oldA);
                    if (oldB == null) current.remove(b.getStringUUID()); else current.add(b.getStringUUID(), oldB);
                }
                nul.file.read(original);
                other.file.read(originalOther);
                if (originalEra == null) WorldState.root().remove(LeaderArmy.PRESET_KEY);
                else WorldState.root().add(LeaderArmy.PRESET_KEY, originalEra);
                ExplosionRules.restoreForTests(tnt, orbital, cannon, drops);
                WorldState.save();
            }
        });
    }

    private static boolean set(ServerPlayer p, LeaderArmy army, String... args) {
        return LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(p), LeaderDispatcher.Action.of(army.faction, "faction", args)).ok();
    }

}
