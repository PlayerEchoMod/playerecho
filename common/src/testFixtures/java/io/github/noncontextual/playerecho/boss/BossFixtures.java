package io.github.noncontextual.playerecho.boss;

import net.minecraft.core.UUIDUtil;
import io.github.noncontextual.playerecho.boss.FactionTemplate.Mode;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

public final class BossFixtures {
    private BossFixtures() {}

    public static int fired(AutoSkills.Driver subject, String ability) {
        return subject.fired.getOrDefault(ability, 0);
    }

    public static int leaderSkillUses(UUID leader) {
        for (BossSummons.Instance inst : BossSummons.ACTIVE.values()) {
            if (inst.over() || !inst.id.equals(leader)) continue;
            return inst.abilityStep + inst.driver.fired.values().stream().mapToInt(Integer::intValue).sum();
        }
        return 0;
    }

    public static String entranceMode(BossSummons.Spec subject) {
        return switch (subject.leaderMode()) {
            case FactionTemplate.Mode.PORTAL -> "gate";
            case FactionTemplate.Mode.AIRDROP -> "airdrop";
            case FactionTemplate.Mode.HORN -> "horn";
            default -> "instant";
        };
    }

    public static FactionDefs.EntrySheet memberSheet(BossSummons.Spec subject) {
        return subject.squad().entrance().sheet(subject.leaderMode());
    }

    public static int reserveCap(BossSummons.Spec subject) { return subject.allocation(true).values().stream().mapToInt(Integer::intValue).sum(); }

    public static UUID bossId() {
        return JamatoBoss.data().name() == null ? null : UUIDUtil.createOfflinePlayerUUID(JamatoBoss.data().name());
    }

    public static String spawn(MinecraftServer server, ServerLevel world, Vec3 at, float yaw, ServerPlayer target, ServerPlayer summoner) {
        var src = server.createCommandSourceStack().withLevel(world).withPosition(at)
                .withRotation(new net.minecraft.world.phys.Vec2(0, yaw));
        if (summoner != null) src = src.withEntity(summoner);
        String[] receipt = {""};
        BossSummons.summon("jamatop", src, at, target, false, message -> receipt[0] = message);
        return receipt[0];
    }
}
