package io.github.noncontextual.playerecho.platform;

import java.util.Set;

/**
 * 普通安装不加载的 mixin（mixin_audit_1120 (3)）：MixinGatePlugin 在 shouldApplyMixin 里按这里判断。纯 Java（单元测试直接调，插件阶段还没有游戏类）。
 * <ul>
 * <li>tickprof 整组（16 类）：开发环境，或显式带了 -Dplayerecho.tickProf（auto / force；off 不算）。代价：不带参数启动时 StateProf 拿不到整 tick 画像，要重启加参数</li>
 * <li>区块请求与 Level 写入开发断言：-Dplayerecho.mtGuard=true（GameTest 运行在 build.gradle 里带上）</li>
 * <li>Crit Fix 兼容三类：装了 carpet_crit_attack_fix（同 CritFixCompat；没装时本来就是空操作）</li>
 * <li>Carpet 类（CarpetFallMixin @Pseudo、tickprof 里两个 @Pseudo、只对 Carpet 假人生效的 CarpetFakeFallMixin）：装了 carpet</li>
 * </ul>
 * 审计 / 伤害日志类暂不门控（作者待定）
 */
public final class MixinGate {
    public interface Env {
        boolean dev();

        boolean modLoaded(String id);

        String property(String key);
    }

    static final Set<String> CRIT_FIX = Set.of("CritFixTickRecordMixin", "CritFixTickRestoreMixin", "CritFixAttackMixin");
    static final Set<String> CARPET = Set.of("CarpetFallMixin", "CarpetFakeFallMixin", "TpCarpetMixin", "TpCarpetServerMixin");

    private MixinGate() {}

    public static boolean apply(String mixinClassName, Env env) {
        String simple = mixinClassName.substring(mixinClassName.lastIndexOf('.') + 1);
        if (mixinClassName.contains(".mixin.tickprof.") && !tickProf(env.dev(), env.property("playerecho.tickProf"))) return false;
        if (simple.equals("MtChunkGuardMixin") || simple.equals("MtLevelWriteGuardMixin"))
            return "true".equalsIgnoreCase(env.property("playerecho.mtGuard"));
        if (CRIT_FIX.contains(simple)) return env.modLoaded(Platform.CARPET_CRIT_FIX_ID);
        if (CARPET.contains(simple)) return env.modLoaded("carpet");
        return true;
    }

    /** tickprof 那组 mixin 加载了没有（TickProf.ENABLED 同此） */
    public static boolean tickProf(boolean dev, String mode) {
        return dev || mode != null && !"off".equalsIgnoreCase(mode);
    }
}
