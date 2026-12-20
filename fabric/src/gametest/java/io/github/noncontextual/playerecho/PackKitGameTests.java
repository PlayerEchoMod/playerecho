package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.SoloBots;
import io.github.noncontextual.playerecho.kits.KitFixtures;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitPacks;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.Map;

/** 审计 #21：数据包 kit 与同名内置 kit 共存；bot … kit 的 <命名空间>:<路径> 指数据包，preset:<id> 指内置，生成后各穿各的 */
public class PackKitGameTests {
    private static final String SAME = "mctiers:axe.standard", PACK = "Gtpackkit", BUILTIN = "Gtbuiltinkit";

    @GameTest(environment = "fakesoldiers-gametest:ac_pack_kit", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void packKitAndSameNamedBuiltinSpawnApart(GameTestHelper ctx) {
        int[] phase = {0};
        LeaderPanelGameTests.run(ctx, "gt_pack_kit", (player, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            try {
                if (phase[0] == 0) {
                    var items = new java.util.ArrayList<>(java.util.Collections.nCopies(Kits.SIZE, ItemStack.EMPTY));
                    items.set(0, new ItemStack(Items.STICK));
                    KitFixtures.publishPacks(Map.of(SAME, items));
                    var owner = player.getUUID();
                    ctx.assertTrue(Kits.spawnKit(server, KitPacks.kitId(SAME), owner).items().getFirst().is(Items.STICK), "pack ref spawns the pack kit");
                    ctx.assertTrue(Kits.spawnKit(server, KitPacks.kitId("preset:" + SAME), owner).items().stream().noneMatch(s -> s.is(Items.STICK)), "preset ref spawns the built-in");
                    var listed = Kits.list(server, owner).stream().filter(k -> SAME.equals(KitPacks.packRef(k.builtin()))).toList();
                    ctx.assertTrue(listed.size() == 2 && listed.stream().filter(Kits.Kit::isPack).count() == 1, "both listed: " + listed.size());
                    ctx.assertTrue(run(player, "pecho bot " + PACK + " spawn kit " + SAME) == 1, "pack kit accepted");
                    ctx.assertTrue(run(player, "pecho bot " + BUILTIN + " spawn kit preset:" + SAME) == 1, "built-in kit accepted");
                    phase[0] = 1;
                    return false;
                }
                ServerPlayer pack = online(server, PACK), builtin = online(server, BUILTIN);
                if (pack == null || builtin == null) return false;
                ctx.assertTrue(pack.getInventory().getNonEquipmentItems().stream().anyMatch(s -> s.is(Items.STICK)), "pack bot carries the pack kit");
                ctx.assertTrue(builtin.getInventory().getNonEquipmentItems().stream().noneMatch(s -> s.is(Items.STICK))
                        && builtin.getInventory().getNonEquipmentItems().stream().anyMatch(s -> !s.isEmpty()), "built-in bot carries the built-in kit");
                cleanup(server);
                return true;
            } catch (RuntimeException | AssertionError ex) {
                cleanup(server);
                throw ex;
            }
        });
    }

    private static void cleanup(net.minecraft.server.MinecraftServer server) {
        for (String n : List.of(PACK, BUILTIN)) SoloBots.kill(server, n);
        KitFixtures.publishPacks(Map.of());
    }

    private static ServerPlayer online(net.minecraft.server.MinecraftServer server, String name) {
        ServerPlayer p = server.getPlayerList().getPlayerByName(name);
        return p != null && NullArmy.unitOf(p) != null ? p : null;
    }

    private static int run(ServerPlayer player, String command) {
        return CommandGameTests.run(CommandGameTests.asOp(player), command).result();
    }
}
