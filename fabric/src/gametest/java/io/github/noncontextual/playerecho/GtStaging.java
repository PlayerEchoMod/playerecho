package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** 测试夹具的待命位置：按领队取（原地旁观待命与末地平台两种模式都能用；旧的无参 Staging.world() / nextCell() 只在末地平台模式下有值） */
final class GtStaging {
    private GtStaging() {}

    static ServerLevel world(ServerPlayer leader) {
        return Staging.world(leader.level());
    }

    static Vec3 cell(ServerPlayer leader) {
        return Staging.nextCell(leader);
    }

    /** 夹具需要真实落地后再统一下令。只退出旁观和周期性回切，保留无敌与命令 Hold。 */
    static void enablePhysics(ServerPlayer actor) {
        if (actor.removeTag(StrikeJob.DEPLOY_TAG)) Staging.survival(actor);
    }

    /** 兵还在待命（没出场）：原地旁观模式 = 旁观且挂着待命标签；末地平台模式 = 在平台那个世界 */
    static boolean standing(ServerPlayer p) {
        return Staging.localSpectator() ? p.isSpectator() && p.getTags().contains(StrikeJob.DEPLOY_TAG) : p.level() == Staging.world();
    }
}
