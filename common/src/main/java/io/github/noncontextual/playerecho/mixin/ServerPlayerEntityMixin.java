package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.platform.Hooks;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputTick;
import io.github.noncontextual.playerecho.world.DeathSound;
import io.github.noncontextual.playerecho.input.InputTable;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 输入层注入点：BotPlayer.tick 开头清零 zza / xxa 之后、doTick 里的 travel 之前（见 BotInput） */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerEntityMixin implements InputTable.Slot {
    /** perf_1106 P3d：BotInput.active 的缓存，免每次查 UUID 表 */
    @Unique
    private InputTable.Entry fakesoldiers$input;

    @Override
    public InputTable.Entry fakesoldiers$input() {
        return fakesoldiers$input;
    }

    @Override
    public void fakesoldiers$input(InputTable.Entry in) {
        fakesoldiers$input = in;
    }

    // 整 tick 画像（tick_profile.md）：playerTick 整段（含输入层头尾）与输入层头 / 尾分开计时；画像关着时只多一次静态判断
    @Inject(method = "doTick", at = @At("HEAD"))
    private void fakesoldiers$input(CallbackInfo ci) {
        ServerPlayer player = (ServerPlayer) (Object) this;
        long t = Hooks.observation.playerHeadStart(player);
        InputTick.beforeTick(player);
        Hooks.observation.playerHeadEnd(player, t);
    }

    @Inject(method = "doTick", at = @At("TAIL"))
    private void fakesoldiers$fall(CallbackInfo ci) {
        ServerPlayer player = (ServerPlayer) (Object) this;
        long t = Hooks.observation.playerTailStart();
        InputTick.afterTick(player);
        io.github.noncontextual.playerecho.brain.mech.ClientMotion.endDefer(player);
        Hooks.observation.playerTailEnd(player, t);
    }

    /**
     * 面板点一格换页时鼠标不回到屏幕中间（群友 11-15）：原版 openHandledScreen 先发一个关界面的包，客户端关掉界面、锁住鼠标，
     * 新界面打开时指针回正中。已开着的是本模组的面板时只在服务端收尾、不发那个包，客户端直接换界面，指针留在原处。
     * 原版容器（箱子等）照旧。
     */
    @Inject(method = "openMenu", at = @At("HEAD"))
    private void fakesoldiers$keepCursor(net.minecraft.world.MenuProvider factory,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<java.util.OptionalInt> cir) {
        ServerPlayer self = (ServerPlayer) (Object) this;
        // 先在服务端收尾，原版随后看到「没有开着的界面」就不发关界面的包
        if (self.containerMenu != self.inventoryMenu
                && self.containerMenu.getClass().getName().startsWith("io.github.noncontextual.playerecho.")) self.doCloseContainer();
    }

    /** DEVICON1213 */
    @WrapOperation(method = "openMenu", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/MenuProvider;createMenu(ILnet/minecraft/world/entity/player/Inventory;Lnet/minecraft/world/entity/player/Player;)Lnet/minecraft/world/inventory/AbstractContainerMenu;"))
    private net.minecraft.world.inventory.AbstractContainerMenu fakesoldiers$closeOnFailedMenu(net.minecraft.world.MenuProvider factory, int id,
            net.minecraft.world.entity.player.Inventory inventory, net.minecraft.world.entity.player.Player player,
            Operation<net.minecraft.world.inventory.AbstractContainerMenu> original) {
        try {
            return original.call(factory, id, inventory, player);
        } catch (RuntimeException e) {
            ServerPlayer self = (ServerPlayer) (Object) this;
            self.connection.send(new net.minecraft.network.protocol.game.ClientboundContainerClosePacket(self.containerMenu.containerId));
            throw e;
        }
    }

    @Inject(method = "attack", at = @At("HEAD"))
    private void fakesoldiers$auditAttack(Entity target, CallbackInfo ci) {
        Hooks.observation.attack((ServerPlayer) (Object) this, target);
    }

    /** 玩家死亡 → 全服播凋灵生成音（数据包 death_wither_sound 收编，见 DeathSound）。玩家重写了 onDeath，注在 LivingEntity 上不触发。 */
    @Inject(method = "die", at = @At("HEAD"))
    private void fakesoldiers$deathSound(DamageSource source, CallbackInfo ci) {
        io.github.noncontextual.playerecho.unit.SupplyJobs.retire((ServerPlayer) (Object) this);
        DeathSound.died((ServerPlayer) (Object) this);
    }

    /** 兵死亡：身上的信物在原版掉落和消失诅咒之前丢在原地（army_model_addendum_1115 B3：不看 keepInventory） */
    @Inject(method = "die", at = @At("HEAD"))
    private void fakesoldiers$soldierDropsToken(DamageSource source, CallbackInfo ci) {
        io.github.noncontextual.playerecho.army.TokenItems.died((ServerPlayer) (Object) this);
    }
}
