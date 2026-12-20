package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.ui.PearlRodPanel;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.deploy.EntryConcealment;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.PearlDeployment;
import io.github.noncontextual.playerecho.world.DeploymentRod;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public class EntryConcealmentGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_wraith_entry_gate", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void gateLifeAndFailure(GameTestHelper ctx) {
        int[] phase = {0};
        LeaderPanelGameTests.run(ctx, "gt_invis_gate", (leader, tick) -> {
            var server = ctx.getLevel().getServer();
            if (phase[0] == 0) {
                if (tick < 3) return false;
                var settings = NullStrike.settings(leader); settings.setCount(TroopFixture.WRAITH.bot, 1); settings.setCount(TroopFixture.COMMANDER.bot, 1);
                ctx.assertTrue(GenerationDraft.stage(leader).startsWith("已生成 2 名"), "stage Wraith and ordinary commander");
                phase[0] = 1; return false;
            }
            var units = NullArmy.units().entrySet().stream().filter(e -> leader.getUUID().equals(e.getValue().owner)).toList();
            if (units.size() != 2) return false;
            var row = units.stream().filter(e -> GtFixtures.defaultTroop(e.getValue(), TroopFixture.WRAITH)).findFirst().orElseThrow();
            var unit = row.getValue(); var player = server.getPlayerList().getPlayer(unit.id);
            var other = units.stream().filter(e -> GtFixtures.defaultTroop(e.getValue(), TroopFixture.COMMANDER)).findFirst().orElseThrow();
            var commander = server.getPlayerList().getPlayer(other.getValue().id);
            ctx.assertTrue(BrainProbe.of(unit).legacy("command.held()",Boolean.class) && !player.hasEffect(MobEffects.INVISIBILITY), "staging does not spend entry invisibility (held=" + BrainProbe.of(unit).legacy("command.held()",Boolean.class) + ", effect=" + player.getEffect(MobEffects.INVISIBILITY) + ", tick=" + tick + ", age=" + player.tickCount + ")");
            player.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 321));
            var source = player.position(); var world = player.level();
            EntryTransportFault.rejectPlayer = player.getUUID();
            ctx.assertTrue(!BotSpawning.release(server, row.getKey(), ctx.getLevel(), leader.position(), 0, null), "actual rejected teleport fails release");
            ctx.assertTrue(player.level() == world && player.position().equals(source) && BrainProbe.of(unit).legacy("command.held()",Boolean.class) && player.isInvulnerable()
                    && player.getEffect(MobEffects.INVISIBILITY).getDuration() == 321, "failed entry restores exact old effect and keeps staging");
            ctx.assertTrue(BotSpawning.release(server, row.getKey(), ctx.getLevel(), leader.position(), 0, null), "real entry succeeds");
            ctx.assertTrue(player.level() == ctx.getLevel() && !BrainProbe.of(unit).legacy("command.held()",Boolean.class) && !player.isInvulnerable()
                    && player.getEffect(MobEffects.INVISIBILITY).getDuration() == 9600, "arrival has eight minutes before next world tick");
            player.removeEffect(MobEffects.INVISIBILITY);
            player.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 123));
            var saved = net.minecraft.world.level.storage.TagValueOutput.createWithContext(net.minecraft.util.ProblemReporter.DISCARDING, ctx.getLevel().registryAccess());
            player.saveWithoutId(saved);
            for (var tag : java.util.List.copyOf(player.getTags())) player.removeTag(tag);
            player.load(net.minecraft.world.level.storage.TagValueInput.create(net.minecraft.util.ProblemReporter.DISCARDING, ctx.getLevel().registryAccess(), saved.buildResult()));
            BotSpawning.release(server, row.getKey(), ctx.getLevel(), leader.position(), 0, null);
            ctx.assertTrue(player.getEffect(MobEffects.INVISIBILITY).getDuration() == 9600, "every entry conceals the Wraith again, same life included (deploy_1206 裁决 6)");
            BotSpawning.release(server, other.getKey(), ctx.getLevel(), leader.position(), 0, null);
            ctx.assertTrue(!commander.hasEffect(MobEffects.INVISIBILITY), "ordinary commander must not inherit Wraith entry");
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_wraith_entry_pearl", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void pearlConcealsAtSource(GameTestHelper ctx) {
        int[] phase = {0};
        LeaderPanelGameTests.run(ctx, "gt_invis_pearl", (leader, tick) -> {
            if (phase[0] == 0) {
                if (tick < 3) return false;
                NullStrike.settings(leader).setCount(TroopFixture.WRAITH.bot, 1);
                ctx.assertTrue(GenerationDraft.stage(leader).startsWith("已生成 1 名"), "stage Wraith");
                phase[0] = 1; return false;
            }
            var unit = NullArmy.units().values().stream().filter(u -> leader.getUUID().equals(u.owner)).findFirst().orElse(null);
            if (unit == null) return false;
            var player = ctx.getLevel().getServer().getPlayerList().getPlayer(unit.id);
            ctx.assertTrue(!player.hasEffect(MobEffects.INVISIBILITY), "no entry effect before firing");
            var source = player.level();
            leader.getInventory().setItem(9, new ItemStack(Items.FISHING_ROD));
            PearlRodPanel.openRods(leader);
            leader.containerMenu.clicked(GtFixtures.choice(leader, 0), 0, ClickType.PICKUP, leader);
            var pick = (SquadPanel) leader.containerMenu;
            pick.clicked(PanelFixtures.squadCellIndex(pick, Squad.POOL_WRAITH), 0, ClickType.PICKUP, leader);
            pick.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, leader);
            leader.closeContainer();
            var rod = leader.getInventory().getItem(9);
            ctx.assertTrue(!DeploymentRod.binding(rod).isEmpty(), "bind actual Wraith pool");
            leader.getInventory().setItem(10, leader.getMainHandItem().copy());
            leader.getInventory().setItem(9, ItemStack.EMPTY); leader.setItemInHand(InteractionHand.MAIN_HAND, rod);
            leader.setYRot(0); leader.setXRot(55);
            PearlDeployment.use(leader, rod);
            ctx.assertTrue(rod.isEmpty() && PearlDeployment.inFlight() == 1, "real one-use pearl deployment");
            ctx.assertTrue(player.level() == source && BrainProbe.of(unit).legacy("command.held()",Boolean.class)
                    && player.getEffect(MobEffects.INVISIBILITY).getDuration() == 9600, "Wraith is concealed at source before its pearl can land");
            player.removeEffect(MobEffects.INVISIBILITY);
            EntryConcealment.begin(player, unit);
            ctx.assertTrue(player.getEffect(MobEffects.INVISIBILITY).getDuration() == 9600, "a later entry conceals the Wraith again (deploy_1206 裁决 6)");
            return true;
        });
    }
}
