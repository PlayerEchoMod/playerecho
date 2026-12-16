package io.github.noncontextual.playerecho;

import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;

/**
 * determinism.md §3：-Dplayerecho.hashSalt=n 时在本线程先取 n 次身份哈希，同一构建里挪动身份哈希序列（模拟「无关的代码改动」）；不设为 0 次。
 * preLaunch 在游戏类加载之前、在启动线程上挪一次：注册表条目、枚举、物品的身份哈希多在启动线程上第一次取；服务端线程上的那一段由
 * SoldierGameTests.reset 每个测试开头再挪一次。本类只用 JDK，不碰游戏类（preLaunch 时加载游戏类会躲过 mixin）
 */
public final class HashSaltPreLaunch implements PreLaunchEntrypoint {
    static volatile int sink;

    @Override
    public void onPreLaunch() {
        burn();
    }

    static void burn() {
        for (int i = Integer.getInteger("playerecho.hashSalt", 0); i > 0; i--) sink += System.identityHashCode(new Object());
    }
}
