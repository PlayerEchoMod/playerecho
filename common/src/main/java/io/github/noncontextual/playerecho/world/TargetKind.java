package io.github.noncontextual.playerecho.world;

import java.util.UUID;
import net.minecraft.server.MinecraftServer;

public enum TargetKind {
    PLAYER, SELF, CROSSHAIR, ENTITY;

    /** 面板上显示的打击中心 / 开门中心 */
    public String label(MinecraftServer server, UUID player, String name, UUID entity) {
        return switch (this) {
            case PLAYER -> {
                var t = player == null ? null : server.getPlayerList().getPlayer(player);
                yield t == null ? (name == null ? "玩家" : name) + "（离线）" : t.getName().getString();
            }
            case SELF -> "我的位置";
            case CROSSHAIR -> "准星方块";
            case ENTITY -> {
                var t = EntityLookup.find(server, entity);
                yield t == null ? "（锁定的实体已不在）" : t.getName().getString();
            }
        };
    }
}
