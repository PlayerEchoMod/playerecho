package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InventoryInput;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * 护甲补位（SKILLS.md §5.6 护甲一条，AC-ARMOR-1..3；11-07 玩家群「很多 null 的包里有刚刚打死 bot 的装备，但是装备爆了也不会换上」）：
 * 头盔格空着（夹具拿掉 = 头盔爆了）、背包里有头盔 → 安全时真开背包穿上最好的那顶；贴着敌人时不开背包、敌人没了再穿；穿着鞘翅的兵胸甲格不动
 */
public class ArmorReequipGameTests {
    /** 拿掉头盔，背包 20 放一顶铁头盔、21 一顶钻石头盔（钻石该先穿） */
    private static void breakHelmet(ServerPlayer p) {
        p.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
        p.getInventory().setItem(20, new ItemStack(Items.IRON_HELMET));
        p.getInventory().setItem(21, new ItemStack(Items.DIAMOND_HELMET));
    }

    private static boolean dropsNear(GameTestHelper ctx, ServerPlayer p) {
        return !ctx.getLevel().getEntitiesOfClass(ItemEntity.class, p.getBoundingBox().inflate(4), e -> true).isEmpty();
    }

    private static boolean helmets(ServerPlayer p) {
        return SoldierGameTests.count(p, s -> s.is(Items.DIAMOND_HELMET)) == 1 && SoldierGameTests.count(p, s -> s.is(Items.IRON_HELMET)) == 1;
    }

    /** AC-ARMOR-1：附近没人 → 200 tick 内真开背包穿上钻石头盔（不是铁的），铁头盔留在背包，件数不变、不掉东西 */
    @GameTest(environment = "fakesoldiers-gametest:ac_armor_reequip_safe", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void ac_armor_reequip_when_safe(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 9121);
        SoldierGameTests.arena(ctx, 6);
        SoldierGameTests.spawn(ctx, new Vec3(12.5, 1, 12.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] t0 = {-1};
        int[] txnBase = {0};
        boolean[] opened = {false};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = SoldierGameTests.unit(ctx)) == null) return;
                return;
            }
            ServerPlayer p = bot[0];
            if (t0[0] < 0) {
                // 出生整理先做完，再弄坏头盔
                if (InventoryInput.inventoryBusy(p) || NullArmy.unitOf(p).shadow.mace.loadout.active() || p.tickCount < 20) return;
                breakHelmet(p);
                txnBase[0] = BotInput.of(p).playerTxnsDone;
                t0[0] = ctx.getTick();
                return;
            }
            opened[0] |= InventoryInput.inventoryOpen(p) || BotInput.of(p).playerTxnsDone > txnBase[0];
            ItemStack head = p.getItemBySlot(EquipmentSlot.HEAD);
            if (!head.isEmpty() && !InventoryInput.inventoryOpen(p)) {
                ctx.assertTrue(head.is(Items.DIAMOND_HELMET), "AC-ARMOR-1: wore " + head + " instead of the diamond helmet");
                ctx.assertTrue(opened[0], "AC-ARMOR-1: the helmet went on without opening the inventory");
                ctx.assertTrue(helmets(p) && p.containerMenu.getCarried().isEmpty() && !dropsNear(ctx, p), "AC-ARMOR-1: items not conserved");
                ctx.assertTrue(NullArmy.unitOf(p).target == null, "AC-ARMOR-1: fixture must have no target");
                SoldierGameTests.log("AC-ARMOR-1 pass: diamond helmet on %d ticks after the break", ctx.getTick() - t0[0]);
                SoldierGameTests.finish(ctx);
                return;
            }
            if (ctx.getTick() - t0[0] > 200) throw SoldierGameTests.error(ctx, "AC-ARMOR-1: helmet slot still empty 200 ticks after the break");
        });
    }

    /** AC-ARMOR-2：靶子贴着（2 格，看得见）→ 100 tick 里不开背包、头盔格一直空；靶子没了 → 300 tick 内穿上钻石头盔 */
    @GameTest(environment = "fakesoldiers-gametest:ac_armor_reequip_enemy", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void ac_armor_reequip_waits_for_the_enemy(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 9122);
        SoldierGameTests.arena(ctx, 6);
        SoldierGameTests.spawn(ctx, new Vec3(10.5, 1, 12.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        Husk[] target = {null};
        long[] t0 = {-1}, gone = {-1};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = SoldierGameTests.unit(ctx)) == null) return;
                target[0] = SoldierGameTests.dummy(ctx, new Vec3(12.5, 1, 12.5));
                return;
            }
            ServerPlayer p = bot[0];
            BotUnit u = NullArmy.unitOf(p);
            long now = ctx.getTick();
            if (t0[0] < 0) {
                if (u.target == null || InventoryInput.inventoryBusy(p) || u.shadow.mace.loadout.active()) {
                    if (now > 200) throw SoldierGameTests.error(ctx, "AC-ARMOR-2: fixture: never targeted the dummy");
                    return;
                }
                breakHelmet(p);
                t0[0] = now;
                return;
            }
            if (gone[0] < 0) {
                target[0].setHealth(1024f);
                ctx.assertTrue(p.getItemBySlot(EquipmentSlot.HEAD).isEmpty(),
                        "AC-ARMOR-2: put the helmet on with the target " + String.format("%.1f", p.distanceTo(target[0])) + " blocks away");
                if (now - t0[0] < 100) return;
                ctx.assertTrue(p.distanceTo(target[0]) < 6, "AC-ARMOR-2: fixture: the target must stay within 6 blocks (" + p.distanceTo(target[0]) + ")");
                target[0].discard();
                gone[0] = now;
                SoldierGameTests.log("AC-ARMOR-2: waited %d ticks next to the target with the helmet slot empty", now - t0[0]);
                return;
            }
            ItemStack head = p.getItemBySlot(EquipmentSlot.HEAD);
            if (head.is(Items.DIAMOND_HELMET) && !InventoryInput.inventoryOpen(p)) {
                ctx.assertTrue(helmets(p) && p.containerMenu.getCarried().isEmpty() && !dropsNear(ctx, p), "AC-ARMOR-2: items not conserved");
                SoldierGameTests.log("AC-ARMOR-2 pass: diamond helmet on %d ticks after the target went away", now - gone[0]);
                SoldierGameTests.finish(ctx);
                return;
            }
            if (now - gone[0] > 300) throw SoldierGameTests.error(ctx, "AC-ARMOR-2: helmet not worn 300 ticks after the target went away (head %s)", head);
        });
    }

    /**
     * AC-ARMOR-3：穿着鞘翅的兵（胸甲格 = 鞘翅）背包里另有钻石胸甲，头盔格空着 → 头盔照补；胸甲格之后 100 tick 一直是鞘翅，钻石胸甲留在背包
     * （补位只补空格，不把鞘翅换成胸甲；鞘翅 / 胸甲的互换照原来的鞘翅规则）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_armor_reequip_elytra", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void ac_armor_reequip_keeps_the_elytra(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 9123);
        SoldierGameTests.arena(ctx, 6);
        SoldierGameTests.spawn(ctx, new Vec3(12.5, 1, 12.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] t0 = {-1}, on = {-1};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = SoldierGameTests.unit(ctx)) == null) return;
                return;
            }
            ServerPlayer p = bot[0];
            long now = ctx.getTick();
            if (t0[0] < 0) {
                if (InventoryInput.inventoryBusy(p) || NullArmy.unitOf(p).shadow.mace.loadout.active() || p.tickCount < 20) return;
                p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.ELYTRA));
                p.getInventory().setItem(22, new ItemStack(Items.DIAMOND_CHESTPLATE));
                breakHelmet(p);
                t0[0] = now;
                return;
            }
            ctx.assertTrue(p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA), "AC-ARMOR-3: the chest slot changed to " + p.getItemBySlot(EquipmentSlot.CHEST));
            ctx.assertTrue(SoldierGameTests.count(p, s -> s.is(Items.DIAMOND_CHESTPLATE)) == 1 && !dropsNear(ctx, p), "AC-ARMOR-3: the spare chestplate must stay in the pack");
            if (on[0] < 0) {
                if (p.getItemBySlot(EquipmentSlot.HEAD).is(Items.DIAMOND_HELMET) && !InventoryInput.inventoryOpen(p)) {
                    on[0] = now;
                    SoldierGameTests.log("AC-ARMOR-3: helmet on %d ticks after the break, still wearing the elytra", now - t0[0]);
                } else if (now - t0[0] > 200) throw SoldierGameTests.error(ctx, "AC-ARMOR-3: helmet not worn within 200 ticks while wearing the elytra");
                return;
            }
            if (now - on[0] >= 100) {
                SoldierGameTests.log("AC-ARMOR-3 pass: elytra kept for 100 ticks after the helmet went on");
                SoldierGameTests.finish(ctx);
            }
        });
    }
}
