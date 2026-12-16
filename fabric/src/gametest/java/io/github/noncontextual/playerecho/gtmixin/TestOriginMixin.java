package io.github.noncontextual.playerecho.gtmixin;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** TestServer chooses a new random origin even when its saved world is reused. */
@Mixin(GameTestServer.class)
public abstract class TestOriginMixin {
    @ModifyVariable(method = "startTests", at = @At("STORE"), ordinal = 0)
    private BlockPos playerecho$origin(BlockPos generated) {
        String value = System.getProperty("playerecho.testOrigin");
        if (value == null) return generated;
        String[] parts = value.split(",",-1);
        if (parts.length != 2) throw new IllegalArgumentException("testOrigin must be x,z");
        int x = Integer.parseInt(parts[0].trim()), z = Integer.parseInt(parts[1].trim());
        if (Math.abs((long)x)>14999992 || Math.abs((long)z)>14999992)
            throw new IllegalArgumentException("testOrigin must remain inside the vanilla test-origin range");
        return new BlockPos(x,generated.getY(),z);
    }
}
