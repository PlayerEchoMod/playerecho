package io.github.noncontextual.playerecho.input;

import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.component.UseEffects;

/** Applies client movement scaling before vanilla travel. */
public final class MovementAxes {
    private MovementAxes() {}

    public static boolean useAllowsSprint(ServerPlayer p) {
        return !p.isUsingItem() || p.getUseItem().getOrDefault(DataComponents.USE_EFFECTS, UseEffects.DEFAULT).canSprint();
    }

    public static void apply(ServerPlayer p, int fwd, int str) {
        float x = str, y = fwd;
        float len = Mth.sqrt(x * x + y * y);
        if (len > 0) {
            x /= len;
            y /= len;
            float k = 0.98f;
            if (p.isUsingItem() && !p.isPassenger()) {
                k *= p.getUseItem().getOrDefault(DataComponents.USE_EFFECTS, UseEffects.DEFAULT).speedMultiplier();
            }
            if (p.isCrouching() || p.isVisuallyCrawling()) k *= (float) p.getAttributeValue(Attributes.SNEAKING_SPEED);
            x *= k;
            y *= k;
            // applyDirectionalMovementSpeedFactors：方向单位化后乘 min(1, 长度 × sqrt(1 + (短/长)²))
            float l = Mth.sqrt(x * x + y * y);
            if (l > 1e-6f) {
                float ax = Math.abs(x / l), ay = Math.abs(y / l);
                float r = ay > ax ? ax / ay : ay / ax;
                float m = Math.min(1f, l * Mth.sqrt(1f + r * r)) / l;
                x *= m;
                y *= m;
            } else {
                x = 0;
                y = 0;
            }
        }
        // 服务端 tickMovementInput 还会再乘 0.98，客户端那次已经算在上面
        p.xxa = x / 0.98f;
        p.zza = y / 0.98f;
    }
}
