package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.ui.LeaderChoices;
import io.github.noncontextual.playerecho.ui.MobOrbitalPanel;
import io.github.noncontextual.playerecho.ui.PanelClick;
import io.github.noncontextual.playerecho.ui.PanelFlow;
import io.github.noncontextual.playerecho.ui.PearlRodPanel;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.ui.StrikeInteractions;
import io.github.noncontextual.playerecho.army.ArmyWeapons;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.weapons.MobOrbital;
import io.github.noncontextual.playerecho.weapons.MobOrbitalConfig;
import io.github.noncontextual.playerecho.world.SkyDrop;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/** AC-MOB-ORBITAL-2…6（design/mob_orbital.md） */
public class MobOrbitalGameTests {
    /** 每项一个 environment：首领（NullArmy.leader）与有效图腾是全服唯一的，同一 environment 的测试同批并行时互相顶掉首领、作废对方图腾 */
    private static final String ENV = "fakesoldiers-gametest:ac_mob_orbital";

    /** AC-MOB-ORBITAL-2：空竿甩竿只提示；32 只坚守者的竿右键在目标上方 32 格同一 tick 挤成一团生成、向下散开、落地（摔伤照原版），竿一次性损坏 */
    @GameTest(environment = ENV + "_drop", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void rightClickDropsThirtyTwoWardensInABurst(GameTestHelper ctx) {
        List<UUID> dropped = new ArrayList<>();
        java.util.Set<UUID> landed = new java.util.HashSet<>();
        Vec3[] origin = {null};
        int[] dropAt = {-1};
        java.util.Set<net.minecraft.world.level.ChunkPos> forced = new java.util.HashSet<>();
        LeaderPanelGameTests.run(ctx, "gt_mob_orbital_drop", (player, tick) -> {
            var world = ctx.getLevel();
            if (origin[0] == null) {
                if (!ready(player, tick)) return false;
                ItemStack rod = hold(player, MobOrbital.rod());
                origin[0] = target(player);
                // 测试世界里没有玩家撑模拟距离：飞出结构附近的区块不跑实体，坚守者停在半空（0.9.0 二验 22 / 32，未落的速度不衰减、y 停在 10–25 格）
                var c0 = new net.minecraft.world.level.ChunkPos(net.minecraft.core.BlockPos.containing(origin[0]));
                for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
                    var c = new net.minecraft.world.level.ChunkPos(c0.x + dx, c0.z + dz);
                    if (forced.add(c)) world.setChunkForced(c.x, c.z, true);
                }
                ArmyWeapons.useMobOrbital(player, rod);
                ctx.assertTrue(!rod.isEmpty() && rod.getDamageValue() == 60 && count(ctx, origin[0]) == 0, "an empty rod (no default payload) spawns nothing and is not consumed");
                payload(rod, "minecraft:warden", 32);
                ArmyWeapons.useMobOrbital(player, rod);
                dropAt[0] = tick;
                var mobs = world.getEntitiesOfClass(LivingEntity.class, new AABB(origin[0], origin[0]).inflate(2), e -> e.getTags().contains(MobOrbital.DROP_TAG));
                ctx.assertTrue(mobs.size() == 32 && mobs.stream().allMatch(e -> e.getType() == EntityType.WARDEN),
                        "one right click spawns 32 wardens in the same tick, got " + mobs.size());
                for (var mob : mobs) {
                    ctx.assertTrue(mob.position().distanceTo(origin[0]) < 1e-6, "all packed at the drop point before spreading: " + mob.position());
                    ctx.assertTrue(mob.getDeltaMovement().y < 0 && Math.abs(mob.getDeltaMovement().length() - MobOrbitalConfig.BURST_SPEED) < 1e-6, "burst velocity downward at burst speed");
                    ctx.assertTrue(((Mob) mob).isPersistenceRequired(), "dropped mobs do not despawn for being far from players");
                    dropped.add(mob.getUUID());
                }
                ctx.assertTrue(rod.isEmpty(), "one-use like Ender Pearl Orbital: the rod breaks on a successful cast");
                return false;
            }
            for (UUID id : dropped) if (world.getEntity(id) instanceof LivingEntity mob && mob.onGround()) landed.add(id);
            // 300 tick 从投放算起（原先从测试开始算，首领就绪的等待会吃掉窗口；0.9.0 二验 3 只仍在离地 10–15 格下落）
            if (landed.size() < dropped.size() && tick - dropAt[0] < 300) return false;
            for (var c : forced) world.setChunkForced(c.x, c.z, false);
            forced.clear();
            if (landed.size() != 32) {
                // 诊断（0.9.0 验收 29 / 32，原因待查）：没落地的每只报相对位置、速度、是否还在、姿态、脚下方块
                List<String> air = new ArrayList<>();
                for (UUID id : dropped) if (!landed.contains(id)) {
                    var e = world.getEntity(id);
                    air.add(e == null ? id + " gone" : String.format(java.util.Locale.ROOT, "%s rel=%s v=%s alive=%b pose=%s below=%s",
                            id.toString().substring(0, 8), ctx.relativeVec(e.position()), e.getDeltaMovement(), e.isAlive(), e.getPose(),
                            world.getBlockState(e.blockPosition().below()).getBlock()));
                }
                ctx.assertTrue(false, "all 32 wardens land within 300 ticks of the drop (dropped at " + dropAt[0] + ", now " + tick + "), landed=" + landed.size() + " " + air);
            }
            double spread = 0;
            for (UUID id : dropped) {
                var mob = (LivingEntity) world.getEntity(id);
                ctx.assertTrue(mob != null && mob.isAlive(), "wardens survive the vanilla 32-block fall");
                spread = Math.max(spread, Math.hypot(mob.getX() - origin[0].x, mob.getZ() - origin[0].z));
                ctx.assertTrue(mob.getY() < origin[0].y - 20, "landed near the ground, y=" + mob.getY());
            }
            // 初速最远约 8 格，挤在一点的原版推挤再往外推（design/mob_orbital.md「挤压式爆开」）；设计没给上限，20 是写测试时的猜测（0.9.0 二验 29）。上限只防甩飞
            ctx.assertTrue(spread > 2 && spread < 48, "the burst spreads them out as they fall, max horizontal spread " + spread);
            discard(ctx, e -> dropped.contains(e.getUUID()));
            return true;
        });
    }

    /**
     * AC-MOB-ORBITAL-3：手持竿左键 → 这根竿的设置页（panel_rules 守则 3：设置 + 确认页，改的是草稿，53「写入」才写回竿）；物种页每格设数量（左 +1 / 右 −1 / Shift ±10），
     * 子属性页（物种与数量 / 药水效果 / 单个效果）改的是副本，「确定（返回）」记进上一级（stance_v3 §10）；可混装；效果对整份载荷生效；甩竿按竿上的设置投放
     */
    @GameTest(environment = ENV + "_edit", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void rodLeftClickBindsMixedPayloadAndEffect(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_mob_orbital_edit", (player, tick) -> {
            if (!ready(player, tick)) return false;
            ItemStack rod = hold(player, MobOrbital.rod());
            ctx.assertTrue(ArmyWeapons.mobOrbitalLeftClick(player, false, MobOrbitalPanel::beginHeld) && player.containerMenu instanceof LeaderChoices, "left click with the rod in hand opens its settings chest");
            ctx.assertTrue(rod.getHoverName().getString().equals(MobOrbital.NAME) && rod.getHoverName().getStyle().applyTo(net.minecraft.network.chat.Style.EMPTY.withItalic(true)).isItalic()
                    && rod.getDamageValue() == 60 && rod.getMaxDamage() == 64, "named and worn exactly like Ender Pearl Orbital: italic custom name, 4/64");
            GtFixtures.click(player, MobOrbitalPanel.SLOT_SPECIES);
            int zombie = egg(ctx, player, Items.ZOMBIE_SPAWN_EGG);
            GtFixtures.click(player, zombie); GtFixtures.click(player, zombie); shift(player, zombie, false); GtFixtures.click(player, zombie); right(player, zombie);
            ctx.assertTrue(shows(player, zombie, net.minecraft.world.entity.EntityType.ZOMBIE.getDescription().getString(), "12"), "+1 +1 +10 +1 -1 = 12 on the draft, got " + LoreAsserts.dump(player.containerMenu.getSlot(zombie).getItem()));
            int creeper = egg(ctx, player, Items.CREEPER_SPAWN_EGG);
            GtFixtures.click(player, creeper); GtFixtures.click(player, creeper); GtFixtures.click(player, creeper);
            ctx.assertTrue(shows(player, creeper, net.minecraft.world.entity.EntityType.CREEPER.getDescription().getString(), "3"), "creepers 3 on the draft, got " + LoreAsserts.dump(player.containerMenu.getSlot(creeper).getItem()));
            ctx.assertTrue(MobOrbital.config(rod).empty(), "nothing is written to the rod before 写入 (rule 3): " + MobOrbital.config(rod).payload());
            ctx.assertTrue(name(player, PanelClick.CONFIRM).equals(PanelFlow.SUB_OK), "the species page confirm is 确定（返回）：" + name(player, PanelClick.CONFIRM));
            GtFixtures.click(player, PanelClick.CONFIRM);
            ctx.assertTrue(shows(player, MobOrbitalPanel.SLOT_SPECIES, "物种与数量", "15 只"), "确定（返回） keeps the species in the rod draft: " + LoreAsserts.dump(player.containerMenu.getSlot(MobOrbitalPanel.SLOT_SPECIES).getItem()));
            // 作者 11-15「按照原版真实喷溅药水能实现的属性」：选的是原版喷溅药水（加强力量 = 力量 II · 1:30），不再有自由等级 / 时长
            GtFixtures.click(player, MobOrbitalPanel.SLOT_POTIONS);
            int pick = MobOrbital.potions(ctx.getLevel().enabledFeatures()).indexOf("minecraft:strong_strength");
            ctx.assertTrue(pick >= 0, "strong strength is offered in the potion picker");
            for (int page = 0; page < pick / PanelClick.GRID; page++) GtFixtures.click(player, PanelClick.NEXT);
            GtFixtures.click(player, PanelClick.cell(pick % PanelClick.GRID));
            ctx.assertTrue(name(player, PanelClick.cell(pick % PanelClick.GRID)).startsWith("✔ "), "the picked potion is ticked on the draft: " + name(player, PanelClick.cell(pick % PanelClick.GRID)));
            ctx.assertTrue(name(player, PanelClick.CONFIRM).equals(PanelFlow.SUB_OK), "the potion page confirm is 确定（返回）");
            GtFixtures.click(player, PanelClick.CONFIRM);
            ctx.assertTrue(name(player, MobOrbitalPanel.SLOT_POTIONS).equals("喷溅药水") && LoreAsserts.current(player.containerMenu.getSlot(MobOrbitalPanel.SLOT_POTIONS).getItem()).startsWith("1 / "), "确定（返回） keeps the potion in the rod draft: " + LoreAsserts.dump(player.containerMenu.getSlot(MobOrbitalPanel.SLOT_POTIONS).getItem()));
            ctx.assertTrue(MobOrbital.config(rod).empty(), "still nothing on the rod before 写入");
            ctx.assertTrue(name(player, PanelClick.CONFIRM).equals(PanelFlow.WRITE), "the rod page confirm is 写入：" + name(player, PanelClick.CONFIRM));
            GtFixtures.click(player, PanelClick.CONFIRM);
            ctx.assertTrue(!(player.containerMenu instanceof LeaderChoices), "confirm from the hand closes the screen (no panel to return to)");
            ctx.assertTrue(MobOrbital.config(rod).payload().equals(Map.of("minecraft:zombie", 12, "minecraft:creeper", 3)), "confirm writes the mixed payload to the rod: " + MobOrbital.config(rod).payload());
            ctx.assertTrue(MobOrbital.config(rod).potions().equals(List.of("minecraft:strong_strength")), "confirm writes the strong strength splash potion: " + MobOrbital.config(rod).potions());
            var lore = LoreAsserts.raw(rod);
            ctx.assertTrue(lore != null && lore.lines().get(0).getString().startsWith("生物 ") && lore.lines().get(0).getString().contains("×12"), "item text follows the edit: " + lore);
            var origin = target(player);
            ArmyWeapons.useMobOrbital(player, rod);
            var mobs = ctx.getLevel().getEntitiesOfClass(LivingEntity.class, new AABB(origin, origin).inflate(2), e -> e.getTags().contains(MobOrbital.DROP_TAG));
            long zombies = mobs.stream().filter(e -> e.getType() == EntityType.ZOMBIE).count(), creepers = mobs.stream().filter(e -> e.getType() == EntityType.CREEPER).count();
            ctx.assertTrue(mobs.size() == 15 && zombies == 12 && creepers == 3, "cast releases the whole mixed payload together: zombies=" + zombies + " creepers=" + creepers);
            for (var mob : mobs) {
                var strong = mob.getEffect(MobEffects.STRENGTH);
                ctx.assertTrue(strong != null && strong.getAmplifier() == 1 && strong.getDuration() <= 1800 && strong.getDuration() > 1700,
                        "every mob gets what a direct hit of vanilla splash strong strength gives: Strength II for 1:30, got " + strong);
            }
            discard(ctx, e -> e.getTags().contains(MobOrbital.DROP_TAG) || e.getType() == EntityType.CHICKEN);
            return true;
        });
    }

    /** AC-MOB-ORBITAL-4：主面板「生物轨道炮」格（第 2 行第 3 格：作者 11-12 定 TNT 矿车轰炸排在地狱门右边，生物轨道炮顺移一格）真实点击 → 列出物品栏与末影箱里的 Mob Orbital → 选一根进设置页，确认只写进那一根、回主面板；面板不投放 */
    @GameTest(environment = ENV + "_panel", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void panelCellPicksARodAndBindsItsSettings(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_mob_orbital_panel", (player, tick) -> {
            if (!ready(player, tick)) return false;
            ItemStack held = hold(player, MobOrbital.rod());
            player.getEnderChestInventory().setItem(0, MobOrbital.rod());
            StrikePanel.open(player);
            ctx.assertTrue(PanelFixtures.layout(StrikePanel.View.MAIN)[StrikePanel.MOB_ORBITAL_CELL] == StrikePanel.Control.MOB_ORBITAL && StrikePanel.MOB_ORBITAL_CELL == 11, "生物轨道炮 at main row 2 col 3 (cell 11)");
            player.containerMenu.clicked(StrikePanel.MOB_ORBITAL_CELL, 1, ClickType.PICKUP, player);
            ctx.assertTrue(player.containerMenu instanceof StrikePanel sp && sp.view() == StrikePanel.View.MAIN, "right click on an entry cell does nothing (panel_rules 守则 2)");
            StrikePanel.open(player);
            player.containerMenu.clicked(StrikePanel.MOB_ORBITAL_CELL, 0, ClickType.PICKUP, player);
            var list = (LeaderChoices) player.containerMenu;
            int ender = -1, inventory = -1;
            for (int cell = 0; cell < 45; cell++) {
                var item = list.getSlot(cell).getItem();
                var lore = LoreAsserts.raw(item);
                if (!item.is(Items.FISHING_ROD) || lore == null) continue;
                if (lore.lines().stream().anyMatch(l -> l.getString().equals("位置：末影箱第1格"))) ender = cell;
                if (lore.lines().stream().anyMatch(l -> l.getString().startsWith("位置：物品栏"))) inventory = cell;
            }
            ctx.assertTrue(ender >= 0 && inventory >= 0, "both the held rod and the ender chest rod are listed");
            GtFixtures.click(player, ender);
            GtFixtures.click(player, MobOrbitalPanel.SLOT_SPECIES);
            int warden = egg(ctx, player, Items.WARDEN_SPAWN_EGG);
            GtFixtures.click(player, warden);
            GtFixtures.click(player, PanelClick.CONFIRM);
            ctx.assertTrue(MobOrbital.config(player.getEnderChestInventory().getItem(0)).empty() && shows(player, MobOrbitalPanel.SLOT_SPECIES, "物种与数量", "1 只"),
                    "确定（返回） from the species page keeps it in the draft only: " + LoreAsserts.dump(player.containerMenu.getSlot(MobOrbitalPanel.SLOT_SPECIES).getItem()));
            // 子属性页返回 = 这次改动不记（stance_v3 §10）
            GtFixtures.click(player, MobOrbitalPanel.SLOT_SPECIES);
            GtFixtures.click(player, egg(ctx, player, Items.WARDEN_SPAWN_EGG));
            GtFixtures.click(player, PanelClick.BACK);
            ctx.assertTrue(shows(player, MobOrbitalPanel.SLOT_SPECIES, "物种与数量", "1 只"), "back from the species page discards its edits: " + LoreAsserts.dump(player.containerMenu.getSlot(MobOrbitalPanel.SLOT_SPECIES).getItem()));
            GtFixtures.click(player, PanelClick.CONFIRM);
            ctx.assertTrue(player.containerMenu instanceof StrikePanel sp && sp.view() == StrikePanel.View.MAIN, "confirm from a panel-picked rod returns to the main panel (rule 7)");
            ctx.assertTrue(MobOrbital.config(player.getEnderChestInventory().getItem(0)).payload().equals(Map.of("minecraft:warden", 1)), "settings bound to the picked ender chest rod");
            ctx.assertTrue(MobOrbital.config(held).empty(), "the other rod is untouched");
            ctx.assertTrue(count(ctx, player.position()) == 0, "the panel never deploys");
            player.closeContainer();
            ItemStack picked = hold(player, player.getEnderChestInventory().getItem(0).copy());
            player.getEnderChestInventory().setItem(0, ItemStack.EMPTY);
            var origin = target(player);
            ArmyWeapons.useMobOrbital(player, picked);
            var mobs = ctx.getLevel().getEntitiesOfClass(LivingEntity.class, new AABB(origin, origin).inflate(2), e -> e.getTags().contains(MobOrbital.DROP_TAG));
            ctx.assertTrue(mobs.size() == 1 && mobs.get(0).getType() == EntityType.WARDEN, "casting the panel-bound rod delivers its payload");
            discard(ctx, e -> e.getTags().contains(MobOrbital.DROP_TAG));
            return true;
        });
    }

    /** AC-MOB-ORBITAL-5：没有有效 NULL 图腾不能开设置（投放不查信物，DEP1206 G3.3）；和平难度拒绝敌对物种、不扣耐久 */
    @GameTest(environment = ENV + "_deny", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void configuredRodWorksAcrossArmiesButEditingRequiresPermission(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_mob_orbital_deny", (player, tick) -> {
            if (!ready(player, tick)) return false;
            var server = ctx.getLevel().getServer();
            ItemStack rod = hold(player, MobOrbital.rod());
            payload(rod, "minecraft:warden", 1);
            ItemStack totem = player.getInventory().getItem(9).copy();
            player.getInventory().setItem(9, ItemStack.EMPTY);
            var origin = target(player);
            ctx.assertTrue(ArmyWeapons.mobOrbitalLeftClick(player, false, MobOrbitalPanel::beginHeld), "the rod still eats the left click");
            ctx.assertTrue(!(player.containerMenu instanceof LeaderChoices), "no totem: settings chest does not open");
            player.getInventory().setItem(9, totem);
            Difficulty before = ctx.getLevel().getDifficulty();
            server.setDifficulty(Difficulty.PEACEFUL, true);
            try {
                ArmyWeapons.useMobOrbital(player, rod);
                ctx.assertTrue(!rod.isEmpty() && count(ctx, origin) == 0, "peaceful: warden refused, rod not consumed");
            } finally {
                server.setDifficulty(before, true);
            }
            MobOrbitalPanel.beginHeld(player);
            ctx.assertTrue(player.containerMenu instanceof LeaderChoices, "matching token can edit");
            GtFixtures.click(player, MobOrbitalPanel.SLOT_CLEAR);
            player.getInventory().setItem(9, ItemStack.EMPTY);
            GtFixtures.click(player, PanelClick.CONFIRM);
            ctx.assertTrue(!MobOrbital.config(rod).empty(), "losing the token before confirmation must discard the draft");
            player.getInventory().setItem(9, totem);
            rod = hold(player, io.github.noncontextual.playerecho.kits.ArmyToolItem.tag(MobOrbital.rod(), "law"));
            payload(rod, "minecraft:pig", 1);
            MobOrbitalPanel.beginHeld(player);
            ctx.assertTrue(!(player.containerMenu instanceof LeaderChoices), "wrong army cannot edit a configured rod");
            StrikeInteractions.onUseItem(player, ctx.getLevel(), InteractionHand.MAIN_HAND);
            ctx.assertTrue(rod.isEmpty() && count(ctx, origin) == 1, "configured rod works across armies once");
            discard(ctx, e -> e.getTags().contains(MobOrbital.DROP_TAG));
            return true;
        });
    }

    /** AC-MOB-ORBITAL-6：Spoke（null:leader）默认 Kit 第一瓶抗火换成空载荷的 Mob Orbital，版本 5（11-08 v-room 全体 +1 后为 6）；甩竿只提示；珍珠炮选竿不列它 */
    @GameTest(environment = ENV + "_kit", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void spokeKitCarriesAnEmptyRodInsteadOfFireResistance(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_mob_orbital_kit", (player, tick) -> {
            if (!ready(player, tick)) return false;
            var server = ctx.getLevel().getServer();
            var items = Kits.builtinDefault(server, "person:SpokeIsHere.null_leader");
            // OR1126 H4
            var kitRod = KitFind.first(items, MobOrbital::isRod);
            ctx.assertTrue(MobOrbital.isRod(kitRod), "the Spoke kit holds a Mob Orbital rod: " + items);
            ctx.assertTrue(MobOrbital.config(kitRod).empty() && MobOrbital.config(kitRod).potions().isEmpty(), "kit rod carries no default payload");
            ctx.assertTrue(kitRod.getHoverName().getString().equals(MobOrbital.NAME) && kitRod.getDamageValue() == 60 && kitRod.getMaxDamage() == 64, "named, 4/64 like the pearl rod");
            int fire = 0;
            for (int i = 0; i < 36; i++) {
                var potion = items.get(i).get(DataComponents.POTION_CONTENTS);
                if (potion != null && potion.is(Potions.LONG_FIRE_RESISTANCE)) fire++;
            }
            ctx.assertTrue(fire == 1, "exactly one fire resistance potion replaced, the other stays; left=" + fire);
            ctx.assertTrue(Kits.builtinVersion("person:SpokeIsHere.null_leader") == 8, "null:SpokeIsHere builtin version 8 (5 = Mob Orbital rod, 6 = v-room, 7 = 8a355d96c, 8 = boss_kits bake a7dbba724)");
            ItemStack rod = hold(player, kitRod.copy());
            var origin = target(player);
            ArmyWeapons.useMobOrbital(player, rod);
            ctx.assertTrue(!rod.isEmpty() && count(ctx, origin) == 0, "casting the empty kit rod only shows the hint");
            player.getInventory().setItem(12, MobOrbital.rod());
            PearlRodPanel.openRods(player);
            if (player.containerMenu instanceof LeaderChoices menu)
                for (int cell = 0; cell < 45; cell++)
                    ctx.assertTrue(!menu.getSlot(cell).getItem().getHoverName().getString().equals(MobOrbital.NAME), "Pearl Orbital rod picker does not offer Mob Orbital");
            player.closeContainer();
            return true;
        });
    }

    /**
     * AC-MOB-ORBITAL-7（作者 11-15「按照原版真实喷溅药水能实现的属性」）：可选的只有原版注册表里带效果的药水，每瓶的效果 = 原版喷溅药水物品直接命中时给的
     * （另走一遍 PotionContentsComponent.forEachEffect 对照）；投下的生物身上正好是这些效果，同种效果按原版取等级高的；旧档的自由等级效果迁移成最接近的原版药水
     */
    @GameTest(environment = ENV + "_potions", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void onlyVanillaSplashPotionsAndTheirExactEffects(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_mob_orbital_potions", (player, tick) -> {
            if (!ready(player, tick)) return false;
            var catalog = MobOrbital.catalog();
            float scale = new ItemStack(Items.SPLASH_POTION).getOrDefault(DataComponents.POTION_DURATION_SCALE, 1f);
            for (var p : net.minecraft.core.registries.BuiltInRegistries.POTION.listElements().toList()) {
                String id = p.key().identifier().toString();
                List<MobOrbitalConfig.Effect> expect = new ArrayList<>();
                net.minecraft.world.item.alchemy.PotionContents.createItemStack(Items.SPLASH_POTION, p).get(DataComponents.POTION_CONTENTS).forEachEffect(e ->
                        expect.add(new MobOrbitalConfig.Effect(e.getEffect().getRegisteredName(), e.getAmplifier(), e.getDuration(), e.getEffect().value().isInstantenous())), scale);
                if (expect.isEmpty() || id.equals("minecraft:luck")) ctx.assertTrue(!catalog.containsKey(id), id + " has no effect or no brewing recipe and is not offered");
                else ctx.assertTrue(expect.equals(catalog.get(id)), id + " offers exactly the vanilla splash effects " + expect + ", got " + catalog.get(id));
            }
            ctx.assertTrue(catalog.keySet().stream().allMatch(id -> id.startsWith("minecraft:")) && catalog.containsKey("minecraft:long_strength")
                    && catalog.containsKey("minecraft:strong_turtle_master") && catalog.containsKey("minecraft:healing") && !catalog.containsKey("minecraft:awkward"), "vanilla potions only: " + catalog.keySet());
            ctx.assertTrue(catalog.values().stream().flatMap(List::stream).noneMatch(e -> e.id().equals("minecraft:glowing") || e.id().equals("minecraft:levitation")
                    || e.id().equals("minecraft:resistance") && e.amplifier() > 3), "no effect a vanilla splash potion cannot give (glowing, levitation, Resistance V)");
            var c = new MobOrbitalConfig();
            ctx.assertTrue(!c.addPotion("minecraft:glowing", catalog) && !c.addPotion("minecraft:water", catalog), "non-potions and effectless potions are refused");
            for (String id : List.of("minecraft:long_swiftness", "minecraft:turtle_master", "minecraft:strength", "minecraft:strong_strength", "minecraft:healing"))
                ctx.assertTrue(c.addPotion(id, catalog), "adds " + id);
            c.adjust("minecraft:pig", 1);
            var origin = target(player);
            ctx.assertTrue(MobOrbital.drop(ctx.getLevel(), origin, c, null) == 1, "one pig dropped");
            var pig = ctx.getLevel().getEntitiesOfClass(LivingEntity.class, new AABB(origin, origin).inflate(2), e -> e.getTags().contains(MobOrbital.DROP_TAG)).getFirst();
            for (var e : c.merged(catalog)) {
                if (e.instant()) continue;
                var got = pig.getEffect(MobOrbital.effect(e.id()).orElseThrow());
                ctx.assertTrue(got != null && got.getAmplifier() == e.amplifier() && got.getDuration() <= e.ticks() && got.getDuration() >= e.ticks() - 2, "pig has " + e + ", got " + got);
            }
            ctx.assertTrue(pig.getEffect(MobEffects.STRENGTH).getAmplifier() == 1 && pig.getEffect(MobEffects.SLOWNESS).getAmplifier() == 3
                    && pig.getEffect(MobEffects.RESISTANCE).getAmplifier() == 2 && pig.getActiveEffects().size() == 4,
                    "strength II wins over I; turtle master gives slowness IV + resistance III; healing is instant: " + pig.getActiveEffects());
            // 旧档（11-15 前的自由等级 / 时长行）读出来是最接近的原版药水；没有原版药水的效果丢掉
            String old = "{\"payload\":{\"minecraft:pig\":1},\"effects\":[{\"id\":\"minecraft:strength\",\"level\":3,\"seconds\":180},"
                    + "{\"id\":\"minecraft:speed\",\"level\":1,\"seconds\":-1},{\"id\":\"minecraft:glowing\",\"level\":1,\"seconds\":60},{\"id\":\"minecraft:resistance\",\"level\":5,\"seconds\":480}]}";
            ItemStack rod = MobOrbital.rod();
            var data = new net.minecraft.nbt.CompoundTag();
            data.putString(MobOrbital.KEY, old);
            rod.set(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(data));
            var migrated = MobOrbital.config(rod).potions();
            ctx.assertTrue(migrated.equals(List.of("minecraft:strong_strength", "minecraft:long_swiftness", "minecraft:strong_turtle_master")),
                    "old strength III → strong strength, infinite speed I → long swiftness, glowing dropped, resistance V → strong turtle master: " + migrated);
            discard(ctx, e -> e.getTags().contains(MobOrbital.DROP_TAG));
            return true;
        });
    }

    /** 首领已认定、创造模式（坚守者不打创造模式玩家，夹具不被打死） */
    private static boolean ready(ServerPlayer player, int tick) {
        if (tick < 3 || !player.getUUID().equals(NullArmy.leader())) return false;
        player.setGameMode(GameType.CREATIVE);
        return true;
    }

    /** 图腾挪到第 10 格，竿拿在主手、看向前方地面 */
    private static ItemStack hold(ServerPlayer player, ItemStack rod) {
        if (Tokens.isToken(player.getMainHandItem())) player.getInventory().setItem(9, player.getMainHandItem().copy());
        player.setItemInHand(InteractionHand.MAIN_HAND, rod);
        player.setYRot(0); player.setXRot(55);
        return player.getMainHandItem();
    }

    private static void payload(ItemStack rod, String species, int n) {
        var c = MobOrbital.config(rod);
        c.adjust(species, n);
        MobOrbital.write(rod, c);
    }

    private static Vec3 target(ServerPlayer player) {
        var hit = (BlockHitResult) player.pick(128, 1, false);
        return Vec3.atBottomCenterOf(hit.getBlockPos().above()).add(0, SkyDrop.HEIGHT, 0);
    }

    /** 物种页翻到这种生物蛋所在的页，返回它在页上的格；断言没有 boss 蛋 */
    private static int egg(GameTestHelper ctx, ServerPlayer player, Item egg) {
        for (int page = 0; page < 6; page++) {
            var menu = (LeaderChoices) player.containerMenu;
            for (int cell = 0; cell < 45; cell++) {
                var item = menu.getSlot(cell).getItem();
                ctx.assertTrue(!item.is(Items.ENDER_DRAGON_SPAWN_EGG) && !item.is(Items.WITHER_SPAWN_EGG), "bosses are not offered");
                if (item.is(egg)) return cell;
            }
            int before = menu.page();
            GtFixtures.click(player, PanelClick.NEXT);
            if (menu.page() == before) break;
        }
        ctx.assertTrue(false, "species page lists " + egg);
        return -1;
    }

    private static String name(ServerPlayer player, int slot) {
        return player.containerMenu.getSlot(slot).getItem().getHoverName().getString();
    }

    // 守则 16
    private static boolean shows(ServerPlayer player, int slot, String noun, String value) {
        return name(player, slot).equals(noun) && value.equals(LoreAsserts.current(player.containerMenu.getSlot(slot).getItem()));
    }

    private static void right(ServerPlayer player, int slot) {
        player.containerMenu.clicked(slot, 1, ClickType.PICKUP, player);
    }

    private static void shift(ServerPlayer player, int slot, boolean right) {
        player.containerMenu.clicked(slot, right ? 1 : 0, ClickType.QUICK_MOVE, player);
    }

    private static int count(GameTestHelper ctx, Vec3 origin) {
        return ctx.getLevel().getEntitiesOfClass(LivingEntity.class, new AABB(origin, origin).inflate(40), e -> e.getTags().contains(MobOrbital.DROP_TAG)).size();
    }

    private static void discard(GameTestHelper ctx, Predicate<Entity> which) {
        List<Entity> gone = new ArrayList<>();
        for (var e : ctx.getLevel().getAllEntities()) if (!(e instanceof ServerPlayer) && which.test(e)) gone.add(e);
        gone.forEach(Entity::discard);
    }
}
