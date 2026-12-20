package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitDrafts;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 可编辑的 _slicee 重锤手 kit（person:_slicee）：面板改过（存档 kitOverrides）后，新生成的重锤手领改过的那套；
 * NULL 指挥官同样领改过的 null:commander。覆盖只在本场景内有效：两名兵装备完立即恢复默认，别的场景（ac_slicee_gear、P2 指挥官场景）看到的仍是默认 kit。
 * environment 独占一个，runner 串行推进 environment，覆盖不会漏进并行场景。
 */
public class SliceeKitGameTests {
    private static final String COMMANDER = "troop:null_commander.spoke";

    @GameTest(environment = "fakesoldiers-gametest:ac_slicee_kit", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_slicee_kit_override(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        if (server.getPlayerList().getViewDistance() < 2) server.getPlayerList().setViewDistance(10);
        arena(ctx, 6);
        Dismissal.dismissFighters(server);
        dismissHere(ctx);
        restore(server);

        int si = index(ctx, server, "person:slicee.null"), ci = index(ctx, server, COMMANDER);
        Kits.Kit def = Kits.list(server, SoldierGameTests.KIT_OWNER).get(si);
        ctx.assertTrue(def.name().equals("_slicee") && !def.edited(), "person:_slicee should be the unedited built-in, got " + def.name());
        ctx.assertTrue(def.items().get(0).is(Items.MACE) && def.items().get(36).is(Items.NETHERITE_HELMET),
                "person:_slicee default should be the Vengeance + King of the Worms loadout, got " + def.items());
        // 面板编辑关闭时走的就是 KitDrafts.set / setEnder：换头盔、空格放标记物、末影箱放标记物
        List<ItemStack> slicee = new ArrayList<>(def.items());
        slicee.set(36, new ItemStack(Items.DIAMOND_HELMET));
        slicee.set(3, new ItemStack(Items.HEART_OF_THE_SEA));
        List<ItemStack> ender = new ArrayList<>();
        for (int i = 0; i < Kits.ENDER_SIZE; i++) ender.add(ItemStack.EMPTY);
        ender.set(0, new ItemStack(Items.NAUTILUS_SHELL));
        List<ItemStack> commander = new ArrayList<>(Kits.list(server, SoldierGameTests.KIT_OWNER).get(ci).items());
        commander.set(36, new ItemStack(Items.GOLDEN_HELMET));
        commander.set(3, new ItemStack(Items.ECHO_SHARD));
        KitDrafts.set(server, SoldierGameTests.KIT_OWNER, si, slicee);
        KitDrafts.setEnder(server, SoldierGameTests.KIT_OWNER, si, ender);
        KitDrafts.set(server, SoldierGameTests.KIT_OWNER, ci, commander);
        ctx.assertTrue(Kits.list(server, SoldierGameTests.KIT_OWNER).get(si).edited() && Kits.list(server, SoldierGameTests.KIT_OWNER).get(ci).edited(), "overrides were not stored");

        if (!GtFixtures.fighter(ctx.getLevel(), ctx.absoluteVec(new Vec3(6.5, 1, 6.5)), "gt_kit_mace", SoldierGameTests.KIT_OWNER, false)) {
            restore(server);
            throw error(ctx, "fighter refused");
        }
        if (!GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(14.5, 1, 14.5)), 0f,
                TroopFixture.COMMANDER, SoldierGameTests.KIT_OWNER, false)) {
            restore(server);
            throw error(ctx, "commander refused");
        }
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            ServerPlayer fighter = null, cmd = null;
            AABB box = ctx.getBounds().inflate(4);
            for (ServerPlayer q : ctx.getLevel().players()) {
                if (!box.contains(q.position())) continue;
                var unit = NullArmy.unitOf(q);
                if (unit == null || !SoldierGameTests.KIT_OWNER.equals(unit.owner)) continue;
                if (unit.standalone() && GtFixtures.SLICEE.bot().equals(unit.spec.bot())) fighter = q;
                else if (GtFixtures.defaultTroop(unit, TroopFixture.COMMANDER)) cmd = q;
            }
            if (fighter == null || cmd == null) {
                if (ctx.getTick() > 150) {
                    restore(server);
                    throw error(ctx, "units did not come online: fighter=%s commander=%s", fighter, cmd);
                }
                return;
            }
            done[0] = true;
            // 两名都已在上线那一 tick 装备完：先恢复默认，断言失败也不把覆盖留给后面的场景
            restore(server);
            try {
                ctx.assertTrue(fighter.getItemBySlot(EquipmentSlot.HEAD).is(Items.DIAMOND_HELMET),
                        "slicee should wear the edited helmet, got " + fighter.getItemBySlot(EquipmentSlot.HEAD));
                ctx.assertTrue(fighter.getInventory().getItem(3).is(Items.HEART_OF_THE_SEA),
                        "slicee slot 3 should hold the marker, got " + fighter.getInventory().getItem(3));
                int slot = KitFind.slot(fighter.getInventory(), item -> item.is(Items.MACE));
                ItemStack mace = slot >= 0 && slot < 9 ? fighter.getInventory().getItem(slot) : ItemStack.EMPTY;
                Component name = mace.get(DataComponents.CUSTOM_NAME);
                ctx.assertTrue(mace.is(Items.MACE) && name != null && name.getString().equals("Vengeance"),
                        "slicee should still have Vengeance on the hotbar, got " + mace);
                ctx.assertTrue(fighter.getItemBySlot(EquipmentSlot.CHEST).is(Items.NETHERITE_CHESTPLATE),
                        "slicee chest should be unchanged, got " + fighter.getItemBySlot(EquipmentSlot.CHEST));
                ctx.assertTrue(fighter.getEnderChestInventory().getItem(0).is(Items.NAUTILUS_SHELL),
                        "slicee ender chest should come from the kit, got " + fighter.getEnderChestInventory().getItem(0));
                ctx.assertTrue(cmd.getItemBySlot(EquipmentSlot.HEAD).is(Items.GOLDEN_HELMET),
                        "commander should wear the edited helmet, got " + cmd.getItemBySlot(EquipmentSlot.HEAD));
                ctx.assertTrue(cmd.getInventory().getItem(3).is(Items.ECHO_SHARD),
                        "commander slot 3 should hold the marker, got " + cmd.getInventory().getItem(3));
                ctx.assertTrue(cmd.getInventory().getItem(0).is(Items.MACE), "commander slot 0 should keep the mace, got " + cmd.getInventory().getItem(0));
                var restored = Kits.list(server, SoldierGameTests.KIT_OWNER).get(si);
                List<ItemStack> back = restored.items();
                // 11-15 晚起内置 kit 默认末影箱有一份补给（Kits.enderRefill）：恢复默认后是默认那份，不再是空
                ctx.assertTrue(!restored.edited() && back.get(36).is(Items.NETHERITE_HELMET) && back.get(11).is(Items.NETHERITE_PICKAXE),
                        "restore default should drop the person:_slicee override (default slot 11 = 4p pickaxe, AC-KIT-1), got slot 11 " + back.get(11) + ", ender " + restored.ender());
                ctx.assertTrue(!Kits.list(server, SoldierGameTests.KIT_OWNER).get(ci).edited(), "restore default should drop the null:commander override");
            } finally {
                // 重锤手的末影箱随 playerdata 存下来，默认 kit 不设末影箱、不会清它
                fighter.getEnderChestInventory().clearContent();
                Dismissal.dismissFighters(server);
                dismissHere(ctx);
            }
            ModLog.LOG.info("[gametest] AC-SLICEE-KIT pass: {} and {} spawned from the edited kits", fighter.getName().getString(),
                    cmd.getName().getString());
            ctx.succeed();
        });
    }

    private static int index(GameTestHelper ctx, MinecraftServer server, String id) {
        List<Kits.Kit> kits = Kits.list(server, SoldierGameTests.KIT_OWNER);
        for (int i = 0; i < kits.size(); i++) if (id.equals(kits.get(i).builtin())) return i;
        throw error(ctx, "no built-in kit %s", id);
    }

    /** 两套 kit 的背包、末影箱都恢复默认（面板的「恢复默认」「不设末影箱」） */
    private static void restore(MinecraftServer server) {
        List<Kits.Kit> kits = Kits.list(server, SoldierGameTests.KIT_OWNER);
        for (int i = 0; i < kits.size(); i++) {
            String id = kits.get(i).builtin();
            if (!"person:slicee.null".equals(id) && !COMMANDER.equals(id)) continue;
            KitDrafts.restoreDefault(server, SoldierGameTests.KIT_OWNER, i);
            KitDrafts.setEnder(server, SoldierGameTests.KIT_OWNER, i, null);
        }
    }

    private static void dismissHere(GameTestHelper ctx) {
        AABB box = ctx.getBounds().inflate(8);
        Dismissal.dismissWhere(ctx.getLevel().getServer(), p -> p.level() == ctx.getLevel() && box.contains(p.position()));
    }

    /** 地面 y=0 石头，上方到 height−1 全空气 */
    private static void arena(GameTestHelper ctx, int height) {
        AABB b = ctx.getRelativeBounds();
        int sx = (int) Math.round(b.getXsize()), sz = (int) Math.round(b.getZsize());
        int x0 = (int) Math.floor(b.minX), z0 = (int) Math.floor(b.minZ);
        for (int x = x0; x < x0 + sx; x++) {
            for (int z = z0; z < z0 + sz; z++) {
                ctx.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                for (int y = 1; y < height; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.AIR);
            }
        }
    }

    private static net.minecraft.gametest.framework.GameTestAssertException error(GameTestHelper ctx, String fmt, Object... args) {
        return ctx.assertionException(Component.literal(String.format(Locale.ROOT, fmt, args)));
    }
}
