package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.world.SupplyMarks;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.stats.Stats;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownSplashPotion;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;

public class WraithInvisibilityGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_ut1206_wraith_renew", structure = "fakesoldiers-gametest:arena_open", maxTicks = 800)
    public void wraithDisengagesBeforeRenewingInvisibility(GameTestHelper ctx) {
        int[] phase = {0}, began = {0}, uses = {0};
        boolean[] inReach = {false};
        Husk[] enemy = {null};
        LeaderPanelGameTests.run(ctx, "gt_ut1206_wraith", (leader, tick) -> {
            var server = ctx.getLevel().getServer();
            if (phase[0] == 0) {
                if (tick < 3) return false;
                SoldierGameTests.arena(ctx, 30);
                NullStrike.settings(leader).setCount(TroopFixture.WRAITH.bot, 1);
                ctx.assertTrue(GenerationDraft.stage(leader).startsWith("已生成 1 名"), "stage Wraith");
                phase[0] = 1;
                return false;
            }
            var row = NullArmy.units().entrySet().stream().filter(e -> leader.getUUID().equals(e.getValue().owner)).findFirst().orElse(null);
            if (row == null) return false;
            var player = server.getPlayerList().getPlayer(row.getValue().id);
            if (player == null) return false;
            int used = player.getStats().getValue(Stats.ITEM_USED.get(Items.SPLASH_POTION));
            if (phase[0] == 1) {
                var start = ctx.absoluteVec(new net.minecraft.world.phys.Vec3(23.5, 1, 25.5));
                ctx.assertTrue(BotSpawning.release(server, row.getKey(), ctx.getLevel(), start, -90, null), "release Wraith");
                player.getInventory().clearContent();
                player.getInventory().setItem(0, new ItemStack(Items.NETHERITE_SWORD));
                player.getInventory().setItem(1, PotionContents.createItemStack(Items.SPLASH_POTION, Potions.LONG_INVISIBILITY));
                player.getInventory().setItem(2, new ItemStack(Items.COOKED_BEEF, 8));
                player.removeEffect(MobEffects.INVISIBILITY);
                player.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 600));
                enemy[0] = SoldierGameTests.dummy(ctx, ctx.relativeVec(start.add(2, 0, 0)));
                enemy[0].setInvulnerable(true);
                uses[0] = used;
                began[0] = tick;
                phase[0] = 2;
                return false;
            }
            var effect = player.getEffect(MobEffects.INVISIBILITY);
            var probe = BrainProbe.of(row.getValue());
            double distance = player.distanceTo(enemy[0]);
            inReach[0] |= distance < 3 && probe.need() == io.github.noncontextual.playerecho.brain.core.Need.FIGHT;
            int elapsed = tick - began[0];
            if (elapsed % 50 == 0 || used > uses[0] && effect != null && effect.getDuration() > 600) {
                SoldierGameTests.log("UT1206-RENEW t=%d d=%.2f need=%s used=%d remaining=%d closeFight=%s why=%s", elapsed, distance,
                        probe.need(), used - uses[0], effect == null ? 0 : effect.getDuration(), inReach[0],
                        probe.legacy("shadow.invisibility.blockedBy()", String.class));
            }
            if (used > uses[0] && effect != null && effect.getDuration() > 600) {
                ctx.assertTrue(inReach[0], "observed close-range combat before renewal");
                ctx.assertTrue(distance > 4 && !enemy[0].hasEffect(MobEffects.INVISIBILITY), "Wraith separated and only the Wraith became invisible");
                ctx.assertTrue(elapsed < 600, "renewed before the original effect expired: " + elapsed);
                return true;
            }
            ctx.assertTrue(elapsed < 660, "no renewal in 660 ticks: close fight=" + inReach[0] + ", used=" + (used - uses[0]));
            return false;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_wraith_potion_caps", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void hotbarCapabilityAndOrdinaryCommanderIsolation(GameTestHelper ctx) {
        int[] phase = {0}, since = {0}, baseline = {0}, commanderBaseline = {0};
        LeaderPanelGameTests.run(ctx, "gt_wraith_caps", (leader, tick) -> {
            var server = ctx.getLevel().getServer();
            if (phase[0] == 0) {
                if (tick < 3) return false;
                var settings = NullStrike.settings(leader); settings.setCount(TroopFixture.WRAITH.bot, 1); settings.setCount(TroopFixture.COMMANDER.bot, 1);
                ctx.assertTrue(GenerationDraft.stage(leader).startsWith("已生成 2 名"), "stage two capabilities");
                phase[0] = 1; return false;
            }
            var units = NullArmy.units().entrySet().stream().filter(e -> leader.getUUID().equals(e.getValue().owner)).toList();
            if (units.size() != 2) return false;
            var row = units.stream().filter(e -> GtFixtures.defaultTroop(e.getValue(), TroopFixture.WRAITH)).findFirst().orElseThrow();
            var other = units.stream().filter(e -> GtFixtures.defaultTroop(e.getValue(), TroopFixture.COMMANDER)).findFirst().orElseThrow();
            var player = server.getPlayerList().getPlayer(row.getValue().id);
            var commander = server.getPlayerList().getPlayer(other.getValue().id);
            if (phase[0] == 1) {
                BotSpawning.release(server, row.getKey(), ctx.getLevel(), leader.position().add(3, 0, 0), 0, null);
                BotSpawning.release(server, other.getKey(), ctx.getLevel(), leader.position().add(-3, 0, 0), 0, null);
                player.getInventory().clearContent(); commander.getInventory().clearContent();
                ctx.assertTrue(!MacePack.carries(player), "this scenario must exercise the ordinary soldier mount group");
                player.getInventory().setItem(0, PotionContents.createItemStack(Items.SPLASH_POTION, Potions.LONG_NIGHT_VISION));
                player.getInventory().setItem(1, PotionContents.createItemStack(Items.POTION, Potions.LONG_INVISIBILITY));
                commander.getInventory().setItem(0, PotionContents.createItemStack(Items.SPLASH_POTION, Potions.LONG_INVISIBILITY));
                player.removeEffect(MobEffects.INVISIBILITY); commander.removeEffect(MobEffects.INVISIBILITY);
                baseline[0] = player.getStats().getValue(Stats.ITEM_USED.get(Items.SPLASH_POTION));
                commanderBaseline[0] = commander.getStats().getValue(Stats.ITEM_USED.get(Items.SPLASH_POTION));
                since[0] = tick; phase[0] = 2;
            } else if (phase[0] == 2 && tick - since[0] >= 160) {
                ctx.assertTrue(player.getStats().getValue(Stats.ITEM_USED.get(Items.SPLASH_POTION)) == baseline[0]
                        && commander.getStats().getValue(Stats.ITEM_USED.get(Items.SPLASH_POTION)) == commanderBaseline[0]
                        && !player.hasEffect(MobEffects.INVISIBILITY) && !commander.hasEffect(MobEffects.INVISIBILITY), "wrong potions and disabled capability do not throw or grant invisibility");
                player.getInventory().setItem(5, PotionContents.createItemStack(Items.SPLASH_POTION, Potions.LONG_INVISIBILITY));
                phase[0] = 3;
            } else if (phase[0] == 3 && player.hasEffect(MobEffects.INVISIBILITY)) {
                // A teammate can legitimately catch the splash; unchanged usage and bottle prove no self-cast.
                ctx.assertTrue(player.getStats().getValue(Stats.ITEM_USED.get(Items.SPLASH_POTION)) == baseline[0] + 1
                        && player.getInventory().getItem(5).isEmpty() && player.getInventory().getItem(0).getCount() == 1
                        && player.getInventory().getItem(1).getCount() == 1
                        && commander.getStats().getValue(Stats.ITEM_USED.get(Items.SPLASH_POTION)) == commanderBaseline[0]
                        && commander.getInventory().getItem(0).getCount() == 1, "only the correct hotbar splash is used, independent of mace equipment: used=" + player.getStats().getValue(Stats.ITEM_USED.get(Items.SPLASH_POTION))
                        + " baseline=" + baseline[0] + " hotbar5=" + player.getInventory().getItem(5) + " wrong0=" + player.getInventory().getItem(0)
                        + " wrong1=" + player.getInventory().getItem(1) + " commanderUsed=" + commander.getStats().getValue(Stats.ITEM_USED.get(Items.SPLASH_POTION))
                        + " commanderPotion=" + commander.getInventory().getItem(0) + " commanderEffect=" + commander.getEffect(MobEffects.INVISIBILITY));
                return true;
            }
            return false;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_wraith_self_splash", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void inventoryExpiryAndActualTotemPop(GameTestHelper ctx) {
        int[] phase = {0}, baseline = {0}, popped = {0}, effectAt = {0}, supplyBottles = {0};
        boolean[] screen = {false}, projectile = {false};
        LeaderPanelGameTests.run(ctx, "gt_wraith_splash", (leader, tick) -> {
            var server = ctx.getLevel().getServer();
            if (phase[0] == 0) {
                if (tick < 3) return false;
                NullStrike.settings(leader).setCount(TroopFixture.WRAITH.bot, 1);
                ctx.assertTrue(GenerationDraft.stage(leader).startsWith("已生成 1 名"), "stage Wraith");
                phase[0] = 1; return false;
            }
            var row = NullArmy.units().entrySet().stream().filter(e -> leader.getUUID().equals(e.getValue().owner)).findFirst().orElse(null);
            if (row == null) return false;
            var unit = row.getValue(); var player = server.getPlayerList().getPlayer(unit.id);
            int used = player.getStats().getValue(Stats.ITEM_USED.get(Items.SPLASH_POTION));
            if (phase[0] == 1) {
                ctx.assertTrue(BotSpawning.release(server, row.getKey(), ctx.getLevel(), leader.position().add(3, 0, 0), 0, null), "release Wraith");
                ctx.assertTrue(MacePack.carries(player), "test must retain real Wraith mace brain");
                for (int slot = 0; slot < 36; slot++) if (player.getInventory().getItem(slot).is(Items.SPLASH_POTION)) player.getInventory().setItem(slot, ItemStack.EMPTY);
                player.getInventory().setItem(16, PotionContents.createItemStack(Items.SPLASH_POTION, Potions.LONG_INVISIBILITY));
                player.getInventory().setItem(17, PotionContents.createItemStack(Items.SPLASH_POTION, Potions.LONG_INVISIBILITY));
                player.getInventory().setItem(8, new ItemStack(Items.STONE, 32));
                player.getInventory().setSelectedSlot(0);
                player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                player.removeEffect(MobEffects.INVISIBILITY);
                player.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 100));
                supplyBottles[0] = carriedBottles(player);
                // 断言要在 tick 末看到真开着的背包界面：S2-6 起档 3 背包事务 1 tick 开关、看不到，按低档节奏（每步隔 2 tick）
                BotInput.of(player).stepGapForTests = 2;
                baseline[0] = used; phase[0] = 2; return false;
            }
            if (tick % 100 == 0) ModLog.LOG.info("[wraith-splash-diag] phase={} tick={} used={} baseline={} pos={} hp={} effect={} screen={}/{} cursor={} slot16={} slot17={} why={}",
                    phase[0], tick, used, baseline[0], player.position(), player.getHealth(), player.getEffect(MobEffects.INVISIBILITY),
                    player.containerMenu.getClass().getSimpleName(), InventoryInput.inventoryOpen(player), player.containerMenu.getCarried(),
                    player.getInventory().getItem(16), player.getInventory().getItem(17), io.github.noncontextual.playerecho.brain.BrainSystem.why(player.getUUID()));
            screen[0] |= InventoryInput.inventoryOpen(player);
            projectile[0] |= !ctx.getLevel().getEntitiesOfClass(ThrownSplashPotion.class, player.getBoundingBox().inflate(8), p -> p.getOwner() == player).isEmpty();
            var effect = player.getEffect(MobEffects.INVISIBILITY);
            if (phase[0] == 2 && used > baseline[0] && effect != null && effect.getDuration() > 200) {
                // 不再要求看到背包界面开着：隐身药现在按招式偏好常驻快捷栏（11-06 快捷栏按偏好），在手边就不用开背包取
                ctx.assertTrue(projectile[0] && used == baseline[0] + 1, "real projectile and exactly one used bottle precede invisibility (screen=" + screen[0] + ", projectile=" + projectile[0] + ", used=" + (used - baseline[0]) + ")");
                ctx.assertTrue(player.containerMenu.getCarried().isEmpty(), "inventory transaction leaves no cursor stack");
                effectAt[0] = tick; phase[0] = 3;
            } else if (phase[0] == 3 && tick - effectAt[0] >= 30) {
                ctx.assertTrue(used == baseline[0] + 1, "successful hit must not keep throwing");
                popped[0] = player.getStats().getValue(Stats.ITEM_USED.get(Items.TOTEM_OF_UNDYING));
                player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                player.setHealth(20); player.setAbsorptionAmount(0);
                ctx.assertTrue(player.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().generic(), 1000), "real lethal hit");
                ctx.assertTrue(player.isAlive() && !player.hasEffect(MobEffects.INVISIBILITY)
                        && player.getStats().getValue(Stats.ITEM_USED.get(Items.TOTEM_OF_UNDYING)) == popped[0] + 1, "vanilla totem must actually pop and clear invisibility");
                player.setHealth(20); phase[0] = 4;
            } else if (phase[0] == 4 && used == baseline[0] + 2 && effect != null && effect.getDuration() > 200) {
                effectAt[0] = tick; phase[0] = 5;
            } else if (phase[0] == 5 && tick - effectAt[0] >= 60) {
                ctx.assertTrue(used == baseline[0] + 2, "one new totem event causes one new real self-splash");
                if (BrainProbe.of(unit).legacy("shadow.restock.working()",Boolean.class)) return false;
                // 11-08 背包留 5 格后 Wraith 背包有空格，补给后整理（Loadout）会接着排快捷栏：低档节奏下一笔要几 tick、东西在光标上，等它关了背包再数（件数守恒照查）
                if (InventoryInput.inventoryOpen(player) || !player.containerMenu.getCarried().isEmpty()) {
                    ctx.assertTrue(tick - effectAt[0] < 260, "inventory transactions settle after the supply trip (cursor " + player.containerMenu.getCarried() + ")");
                    return false;
                }
                int stones = 0, bottles = 0;
                for (int slot = 0; slot < 36; slot++) {
                    var stack = player.getInventory().getItem(slot);
                    if (stack.is(Items.STONE)) stones += stack.getCount();
                    if (stack.is(Items.SPLASH_POTION)) bottles += stack.getCount();
                }
                ctx.assertTrue(stones == 32 && carriedBottles(player) == supplyBottles[0] - 2 && player.containerMenu.getCarried().isEmpty(), "two real bottles consumed across loose and recovered-box supplies, displaced stack preserved: stones="+stones+" looseBottles="+bottles+" totalBottles="+carriedBottles(player)+" initial="+supplyBottles[0]);
                return true;
            }
            return false;
        });
    }

    private static int carriedBottles(net.minecraft.server.level.ServerPlayer player) {
        int count=0;
        for (var stack:Kits.snapshotAll(player)) {
            if(stack.is(Items.SPLASH_POTION)) count+=stack.getCount();
            var contents=stack.get(net.minecraft.core.component.DataComponents.CONTAINER);
            if(SupplyMarks.box(stack) && contents!=null) count+=contents.nonEmptyStream().filter(it->it.is(Items.SPLASH_POTION)).mapToInt(ItemStack::getCount).sum();
        }
        return count;
    }
}
