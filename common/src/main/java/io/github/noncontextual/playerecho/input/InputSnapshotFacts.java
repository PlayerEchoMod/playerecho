package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;

public final class InputSnapshotFacts {
    private InputSnapshotFacts() {}

    /** 建快照读的输入层事实（SnapshotBuilder.input；PlayerEcho 启动时装） */
    public static final SnapshotBuilder.InputFacts FACTS = new SnapshotBuilder.InputFacts() {
        @Override
        public boolean navHandBusy(ServerPlayer p, long tick) {
            return BotInput.navHandBusy(p, tick);
        }

        @Override
        public boolean crosshairInteractive(ServerPlayer p) {
            return BotInput.crosshairInteractive(p);
        }

        @Override
        public boolean crosshairInteractive(ServerPlayer p, BlockHitResult hit) {
            return BotInput.crosshairInteractive(p, hit);
        }

        @Override
        public boolean clientSprinting(ServerPlayer p) {
            return BotInput.clientSprinting(p);
        }

        @Override
        public boolean glideStalled(ServerPlayer p) {
            return BotInput.motionFact(p).glideStalled();
        }

        @Override
        public boolean idleShieldHands(ServerPlayer p) {
            return InputSnapshotFacts.idleShieldHands(p);
        }
    };

    static boolean idleShieldHands(ServerPlayer p) {
        var shield = p.getOffhandItem();
        if (p.containerMenu != p.inventoryMenu || !ItemCaps.shield(shield)
                || p.getCooldowns().isOnCooldown(shield) || !ItemCaps.passiveShieldHand(p.getMainHandItem())) return false;
        return !p.isUsingItem() || p.getUsedItemHand() == InteractionHand.OFF_HAND && ItemCaps.shield(p.getUseItem());
    }
}
