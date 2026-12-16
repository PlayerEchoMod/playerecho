package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import java.util.Set;
import net.minecraft.server.level.ServerPlayer;

/** 测试侧：隐身投送 prepareBatch / start 的返回文字打进日志（定位准备阶段失败） */
final class StealthTrace {
    private StealthTrace() {}

    static String prep(ServerPlayer leader, Set<Integer> squads) {
        String r = StealthDeployment.prepareBatch(leader, ContentRegistry.NULL, squads);
        SoldierGameTests.log("[stealth] prepareBatch %s -> %s", squads, r);
        return r;
    }

    static String start(ServerPlayer leader) {
        String r = StealthDeployment.start(leader, ContentRegistry.NULL);
        SoldierGameTests.log("[stealth] start -> %s", r);
        return r;
    }
}
