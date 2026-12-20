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

    /** 门技能（GateSkillRunner）这支军队放过几次 */
    public static int gateFired(io.github.noncontextual.playerecho.army.LeaderArmy army, io.github.noncontextual.playerecho.deploy.GateSkills.Skill skill) {
        return GateSkillRunner.fired(army.faction, skill);
    }

    /** 这支军队此刻开着的防空门：各门落脚点 */
    public static java.util.List<net.minecraft.core.BlockPos> antiAirStands(io.github.noncontextual.playerecho.army.LeaderArmy army) {
        return GateSkillRunner.antiAirOpen(army.faction).stream().flatMap(b -> b.job.stands().stream()).toList();
    }

    /** 这支军队此刻开着的防空门一共从门里出了几名兵 */
    public static int antiAirSpawned(io.github.noncontextual.playerecho.army.LeaderArmy army) {
        return GateSkillRunner.antiAirOpen(army.faction).stream().mapToInt(b -> b.job.spawned).sum();
    }

    public static void holdRaid(io.github.noncontextual.playerecho.army.LeaderArmy army) {
        var model = GateSkillRunner.model(army.faction);
        if (model != null) model.holdRaid(Integer.MAX_VALUE);
    }

    public static double raidMin() {
        return GateSkillRunner.RAID_MIN;
    }

    /** 首领的技能驱动此刻看到什么（查「没放技能」用） */
    public static String driverInfo(MinecraftServer server, UUID leader) {
        for (BossSummons.Instance inst : BossSummons.ACTIVE.values()) {
            if (inst.over() || !inst.id.equals(leader)) continue;
            ServerPlayer self = server.getPlayerList().getPlayer(leader);
            var enemies = self == null ? java.util.List.<ServerPlayer>of() : AutoSkills.enemies(server, inst.army, self, inst.spec.targetRadius());
            return "current=" + inst.driver.current + " enemies=" + enemies.stream().map(q -> q.getGameProfile().name()).toList()
                    + " army=" + (inst.army == null ? null : inst.army.faction) + " fired=" + inst.driver.fired + " step=" + inst.abilityStep
                    + " unit=" + (self != null && io.github.noncontextual.playerecho.army.NullArmy.unitOf(self) != null)
                    + " phase=" + inst.phase + " gate=" + gateState(inst)
                    + " dist=" + (self == null || inst.driver.current == null || server.getPlayerList().getPlayer(inst.driver.current) == null ? -1
                        : Math.round(Math.sqrt(server.getPlayerList().getPlayer(inst.driver.current).distanceToSqr(Vec3.atCenterOf(inst.anchor)))));
        }
        return "no active instance";
    }

    private static int gateFired(BossSummons.Instance inst) {
        if (inst.army == null) return 0;
        int n = 0;
        for (var skill : io.github.noncontextual.playerecho.deploy.GateSkills.Skill.values()) n += GateSkillRunner.fired(inst.army.faction, skill);
        return n;
    }

    private static String gateState(BossSummons.Instance inst) {
        try {
            var field = GateSkillRunner.class.getDeclaredField("STATES");
            field.setAccessible(true);
            var states = (java.util.Map<?, ?>) field.get(null);
            Object s = inst.army == null ? null : states.get(inst.army.faction);
            if (s == null) return "none";
            var owner = s.getClass().getDeclaredField("inst");
            owner.setAccessible(true);
            return owner.get(s) == inst ? "own" : "other";
        } catch (ReflectiveOperationException e) {
            return "?";
        }
    }

    public static int leaderSkillUses(UUID leader) {
        for (BossSummons.Instance inst : BossSummons.ACTIVE.values()) {
            if (inst.over() || !inst.id.equals(leader)) continue;
            // 门技能（补兵 / 弹出波 / 突袭 / 防空）由 GateSkillRunner 放，计数在它那一份里
            return inst.abilityStep + inst.driver.fired.values().stream().mapToInt(Integer::intValue).sum() + gateFired(inst);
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
