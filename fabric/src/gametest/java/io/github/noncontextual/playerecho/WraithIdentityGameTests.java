package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.NullIds;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;

/** G2（first_principles_1104 S3-3）：新生成的 Wraith 用自己的名字池与皮肤，不再是 NULL 的随机名与纯黑皮肤 */
public class WraithIdentityGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_g2_wraith_identity", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void newWraithNameAndSkinDifferFromNull(GameTestHelper ctx) {
        var root = WorldState.root();
        var oldEra = root.has(LeaderArmy.PRESET_KEY) ? root.get(LeaderArmy.PRESET_KEY).deepCopy() : null;
        Runnable restore = () -> { if (oldEra == null) root.remove(LeaderArmy.PRESET_KEY); else root.add(LeaderArmy.PRESET_KEY, oldEra.deepCopy()); };
        boolean[] spawned = {false};
        LeaderPanelGameTests.run(ctx, "gt_g2_wraith", (leader, tick) -> {
            var server = ctx.getLevel().getServer();
            try {
                if (!spawned[0]) {
                    if (tick < 3) return false;
                    root.addProperty(LeaderArmy.PRESET_KEY, "spoke");
                    ctx.assertTrue(!wraithNames().isEmpty(), "name_rules.json carries the Wraith name pool");
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), leader.position().add(2, 0, 0), 0,
                            TroopFixture.WRAITH, leader.getUUID(), true), "spawn a real Wraith");
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), leader.position().add(-2, 0, 0), 0,
                            TroopFixture.SOLDIER, leader.getUUID(), true), "spawn a real NULL soldier for comparison");
                    spawned[0] = true; return false;
                }
                BotUnit wraith = null, soldier = null;
                for (var u : NullArmy.units().values()) {
                    if (!leader.getUUID().equals(u.owner)) continue;
                    if (GtFixtures.defaultTroop(u, TroopFixture.WRAITH)) wraith = u;
                    else if (GtFixtures.defaultTroop(u, TroopFixture.SOLDIER)) soldier = u;
                }
                if (wraith == null || soldier == null) return false;
                var wBody = server.getPlayerList().getPlayer(wraith.id);
                var sBody = server.getPlayerList().getPlayer(soldier.id);
                if (wBody == null || sBody == null || wBody.tickCount < 2 || sBody.tickCount < 2) return false;
                String name = wBody.getGameProfile().name();
                ctx.assertTrue(wraithNames().stream().anyMatch(name::startsWith), "Wraith name comes from its own pool, not the NULL soldier rule: " + name);
                var wProfile = wBody.getGameProfile(); var sProfile = sBody.getGameProfile();
                ctx.assertTrue(NullIds.isWraith(wBody.getUUID()) && !NullIds.isNull(wBody.getUUID()), "Wraith identity uses its own UUID mark");
                ctx.assertTrue(!ArmyFixtures.nullSkin(wProfile), "Wraith must not carry or fall back to the NULL black skin");
                ctx.assertTrue(ArmyFixtures.nullSkin(sProfile) && NullIds.isNull(sBody.getUUID()), "NULL soldier keeps the NULL skin");
                // 离线测试服的 NULL 身体可能没有签名皮肤（两边都为空）；只在士兵确实带签名皮肤时比较
                ctx.assertTrue(sProfile.properties().get("textures").isEmpty() || !wProfile.properties().get("textures").equals(sProfile.properties().get("textures")),
                        "Wraith and NULL bodies send different skin properties");
                SoldierGameTests.log("AC-G2 PASS wraith=%s soldier=%s", name, sProfile.name());
                restore.run();
                return true;
            } catch (RuntimeException failure) {
                restore.run();
                throw failure;
            }
        });
    }

    /** Wraith 兵种 Bot 缺省起名规则 troop:null_wraith.made 的名字池 */
    private static java.util.List<String> wraithNames() {
        return ((io.github.noncontextual.playerecho.army.NameRules.Pool) io.github.noncontextual.playerecho.army.NameRules.rules().get("troop:null_wraith.made")).names().labels();
    }
}
