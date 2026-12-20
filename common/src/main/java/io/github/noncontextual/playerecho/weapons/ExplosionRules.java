package io.github.noncontextual.playerecho.weapons;

import io.github.noncontextual.playerecho.brain.data.JsonReq;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import net.minecraft.world.level.Level;

/**
 * 我方炮击爆炸的全服开关，在开发者面板「爆炸破坏」页（作者 11-15 晚「两样都搬进开发者面板」；11-17「爆炸破坏点进去分为 破坏掉落物开关，
 * tnt 矿车破坏开关，tnt 轨道炮破坏开关，凋零轨道炮破坏开关」，panel_rules 守则 14）。代码里会炸方块的有三种：TNT 矿车轰炸（TntBombard）、
 * TNT 轨道炮（OrbitalCannon，带 OrbitalCannon.TAG 的点燃 TNT）与凋零轨道炮的弹头（WitherCannon，含 JamatoP 自动放的）；生物轨道炮不爆炸。
 * 破坏地形按来源各一个（开 = 跟随原版规则：TNT 看 tntExplodes、凋零头看 mobGriefing；关 = 只伤实体不动方块）；
 * 掉落物一个（被炸方块变不变成掉落物，只在破坏地形开着时有意义）。三个破坏地形默认开、掉落物默认关（作者 12-12「爆炸破坏默认前三个开，最后一格关」；11-18 曾全部默认关）。
 * 存 devSettings.explosionTntTerrain / explosionOrbitalTerrain / explosionCannonTerrain / explosionDrops；旧存档只有 explosionTerrain 时破坏开关都取它；存过的值照读，缺键才用默认。
 */
public final class ExplosionRules {
    private ExplosionRules() {}

    /** 没存过的世界用的值（开发者面板「默认值为」也读这里） */
    public static final boolean DEFAULT_TERRAIN = true, DEFAULT_DROPS = false;
    public static boolean tntTerrain = DEFAULT_TERRAIN, orbitalTerrain = DEFAULT_TERRAIN, cannonTerrain = DEFAULT_TERRAIN, drops = DEFAULT_DROPS;
    /** 我们的爆炸正在 createExplosion 里（同一线程同步执行完） */
    private static boolean ours;

    public static void clearRuntime() {
        load(null);
        end();
    }

    public static Level.ExplosionInteraction tntType(Level.ExplosionInteraction vanilla) {
        return tntTerrain ? vanilla : Level.ExplosionInteraction.NONE;
    }

    public static Level.ExplosionInteraction orbitalType(Level.ExplosionInteraction vanilla) {
        return orbitalTerrain ? vanilla : Level.ExplosionInteraction.NONE;
    }

    public static Level.ExplosionInteraction cannonType(Level.ExplosionInteraction vanilla) {
        return cannonTerrain ? vanilla : Level.ExplosionInteraction.NONE;
    }

    public static void begin(boolean mine) {
        ours = mine;
    }

    public static void end() {
        ours = false;
    }

    /** ExplosionImpl.destroyBlocks 里的 Block.dropStack 要不要照常掉 */
    public static boolean dropAllowed() {
        return !ours || drops;
    }

    public static void load(JsonObject dev) {
        tntTerrain = orbitalTerrain = cannonTerrain = DEFAULT_TERRAIN;
        drops = DEFAULT_DROPS;
        if (dev == null) return;
        Boolean old = JsonReq.boolOr(dev, "explosionTerrain", null), tnt = JsonReq.boolOr(dev, "explosionTntTerrain", null), orbital = JsonReq.boolOr(dev, "explosionOrbitalTerrain", null), cannon = JsonReq.boolOr(dev, "explosionCannonTerrain", null), d = JsonReq.boolOr(dev, "explosionDrops", null);
        if (old != null) tntTerrain = orbitalTerrain = cannonTerrain = old;
        if (tnt != null) tntTerrain = tnt;
        if (orbital != null) orbitalTerrain = orbital;
        if (cannon != null) cannonTerrain = cannon;
        if (d != null) drops = d;
    }

    public static void store(JsonObject dev) {
        dev.addProperty("explosionTntTerrain", tntTerrain);
        dev.addProperty("explosionOrbitalTerrain", orbitalTerrain);
        dev.addProperty("explosionCannonTerrain", cannonTerrain);
        dev.addProperty("explosionDrops", drops);
    }

    public static String toggleTnt(Runnable refreshAfterFailure) {
        tntTerrain = !tntTerrain;
        if (!WorldState.save()) {
            tntTerrain = !tntTerrain;
            return saveFailure("TNT 矿车破坏地形", refreshAfterFailure);
        }
        return "TNT 矿车破坏地形：" + (tntTerrain ? "开（跟随规则）" : "关（不破坏方块）");
    }

    public static String toggleOrbital(Runnable refreshAfterFailure) {
        orbitalTerrain = !orbitalTerrain;
        if (!WorldState.save()) {
            orbitalTerrain = !orbitalTerrain;
            return saveFailure("TNT 轨道炮破坏地形", refreshAfterFailure);
        }
        return "TNT 轨道炮破坏地形：" + (orbitalTerrain ? "开（跟随规则）" : "关（不破坏方块）");
    }

    public static String toggleCannon(Runnable refreshAfterFailure) {
        cannonTerrain = !cannonTerrain;
        if (!WorldState.save()) {
            cannonTerrain = !cannonTerrain;
            return saveFailure("凋零轨道炮破坏地形", refreshAfterFailure);
        }
        return "凋零轨道炮破坏地形：" + (cannonTerrain ? "开（跟随规则）" : "关（不破坏方块）");
    }

    public static String toggleDrops(Runnable refreshAfterFailure) {
        drops = !drops;
        if (!WorldState.save()) {
            drops = !drops;
            return saveFailure("爆炸掉落物", refreshAfterFailure);
        }
        return "爆炸掉落物：" + (drops ? "开" : "关");
    }

    private static String saveFailure(String label, Runnable refreshAfterFailure) {
        refreshAfterFailure.run();
        return label + "保存失败，已恢复原设置";
    }

    public static void restoreForTests(boolean tnt, boolean orbital, boolean cannon, boolean d) {
        tntTerrain = tnt;
        orbitalTerrain = orbital;
        cannonTerrain = cannon;
        drops = d;
    }
}
