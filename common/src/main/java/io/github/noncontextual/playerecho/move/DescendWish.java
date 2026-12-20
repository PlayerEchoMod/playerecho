package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/** 想不想往下走、往下跳的信号 */
public final class DescendWish {
    private final Navigator nav;

    DescendWish(Navigator nav) {
        this.nav = nav;
    }

    /** "想下去"（docs/DESCEND.md §3）最近一次置位的 tick 与当时的目的地 */
    Vec3 descendGoal;
    void wantDescend(ServerPlayer p, int now) {
        nav.descendAt = now;
        if (Navigator.MI_ON) ShadowHost.initiated(p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.NAVIGATOR, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Act.GIVE_UP, "descendWanted");
        descendGoal = nav.lastDest;
        if (InputSession.debug) ModLog.LOG.info("[nav] {} wants to descend to {}", p.getName().getString(),
                descendGoal == null ? "-" : descendGoal.toString());
    }

    /** 寻路器想下去（找不到安全的路、目标在下方；或绕远路下山）且还在原处：给 Descend（docs/DESCEND.md §3） */
    public boolean descendWanted(int now, ServerPlayer p) {
        // 现在要去的地方也还在下方（首领回到同一高度、目标上来了就不下去，审计 #7）
        if (nav.lastDest == null || nav.lastDest.y >= p.getY() - Navigator.P().maxFall()) return false;
        // 目标在脚下 DEEP_BELOW 格以外、路还在找：不等搜索跑完就让 Descend 去（作者 11-15 录像回放：离地 150 格的台面上 50 名兵共用搜索额度，一次搜索几千 tick 跑不完，
        // 搜完之前没人"想下去"，全站着等；真人看一眼脚下就扔珍珠了）。搜出能走的路时 descendAt 照旧作废、Descend 不再开始
        if (nav.plan.search != null && nav.lastDest.y < p.getY() - DEEP_BELOW) return true;
        // 「想下去」在没路的等待期间一直有效（等待长度由 M0 定；原来 giveUpTicks 后重找会再记一次）
        return nav.descendAt != Integer.MIN_VALUE && now - nav.descendAt <= GroundIntent.holdTicks() + 40;
    }

    static final double DEEP_BELOW = 24;
    public String descendDebug(int now) { return NavDebug.descend(nav, now); }

    /** "想下去"时的目的地：现在要去的地方 */
    public Vec3 descendGoal() {
        return nav.lastDest != null ? nav.lastDest : descendGoal;
    }

    /** 宿主每 tick：紧急信号（a / b）与身上有没有能用的下高处做法（Descend 最近一次选做法的结果） */
    public void dropSignals(boolean emergency, boolean descendTool) {
        nav.emergencySignal = emergency;
        nav.descendTool = descendTool;
    }

    /** 这名兵此刻的摔落伤害模型：属性取实际值（含装备修饰），附魔保护点数取实际装备，抗性提升取当前效果 */
    public static io.github.noncontextual.playerecho.brain.core.FallModel fallModel(ServerPlayer p) {
        ServerLevel w = p.level();
        var res = p.getEffect(net.minecraft.world.effect.MobEffects.RESISTANCE);
        return new io.github.noncontextual.playerecho.brain.core.FallModel(p.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.SAFE_FALL_DISTANCE),
                p.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.FALL_DAMAGE_MULTIPLIER),
                net.minecraft.world.item.enchantment.EnchantmentHelper.getDamageProtection(w, p, w.damageSources().fall()), res == null ? 0 : res.getAmplifier() + 1);
    }

    /** 副手能挡一次致命摔落：判类只经 ItemCaps（信物不算，D-T6） */
    public static boolean totem(ServerPlayer p) {
        return ItemCaps.totem(p.getOffhandItem());
    }

    /** 普通落点上按跳下规则肯跳的最大高度（血量 = 当前血量，不算吸收），最多 riskFall 格 */
    int jumpLimit(ServerPlayer p, boolean emergency) {
        return fallModel(p).maxDistance(nav.rule.budget(p.getHealth(), emergency, totem(p)), Navigator.P().riskFall());
    }
}
