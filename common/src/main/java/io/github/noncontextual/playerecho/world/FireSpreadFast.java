package io.github.noncontextual.playerecho.world;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import net.minecraft.server.level.ServerPlayer;

/** 岩浆 / 火蔓延的「附近有没有玩家」快路开关与玩家视图（FireSpreadNear；作者 11-17「岩浆判定卡死」） */
public final class FireSpreadFast {
    private FireSpreadFast() {}

    public static final boolean ON = !"false".equals(SwitchRegistry.property("playerecho.fireSpreadFast"));

    static final FireSpreadNear.View<ServerPlayer> VIEW = new FireSpreadNear.View<>() {
        @Override public double x(ServerPlayer p) { return p.getX(); }
        @Override public double y(ServerPlayer p) { return p.getY(); }
        @Override public double z(ServerPlayer p) { return p.getZ(); }
        @Override public boolean spectator(ServerPlayer p) { return p.isSpectator(); }
    };

    public static FireSpreadNear<ServerPlayer> create() { return new FireSpreadNear<>(VIEW); }
}
