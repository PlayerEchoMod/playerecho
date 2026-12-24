package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.platform.Hooks;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * 信物不在任何人身上时的那几条（design/army_model.md §2.1 总则 5，作者 11-15「首领死了兵留下」「信物的每个状态都要有着落」）：
 * 掉在地上的信物毁不掉、不消失；只有真人玩家捡得起；掉进虚空回到归属人身上。
 * 不这样，状态表要多出「信物已不存在但编号还有效」的一组行，首领在岩浆边死一次，军队就只能解散重来。
 * 给 mixin 用的入口都在这个类里（mixin 包看不到包内可见的 Tokens）
 */
public final class TokenItems {
    /** 原版「永不消失」的掉落物年龄（ItemEntity.setNeverDespawn 写的值；到这个值就不再增长，随实体落盘） */
    private static final int NEVER_DESPAWN = -32768;

    private TokenItems() {}

    /** 掉落物遵循普通物品规则：正常消失、可被岩浆/火焰/爆炸破坏、掉入虚空正常销毁，不设永不消失或无敌 */
    public static void register() {
    }

    /** 掉落物不再做特殊保护（普通物品逻辑） */
    public static boolean guarded(ItemEntity item) {
        return false;
    }

    /** 掉落物遵循普通物品拾取逻辑 */
    public static boolean refuses(ItemEntity item, Player player) {
        return false;
    }

    /** 原版拾取之后（mixin/ItemEntityMixin，onPlayerCollision 结尾）：兵捡走了信物（掉落物已移除）→ 这支军队的信物在它身上。只对受保护的掉落物、兵 */
    public static void pickedUp(ItemEntity item, Player player) {
        if (!item.isRemoved() || !player.getTags().contains(NullArmy.TAG) || !(player instanceof ServerPlayer sp)
                || !(sp.level() instanceof ServerLevel world)) return;
        String army = Tokens.validArmy(item.getItem());
        if (army != null) LeaderTokens.tokenBorne(world.getServer(), sp, army);
    }

    /** Bot 死亡事件的下游（启动层装上：门技能按死亡事件记剩余数，ontology §9.1） */
    private static java.util.function.Consumer<ServerPlayer> deaths = p -> {};

    public static void wireDeaths(java.util.function.Consumer<ServerPlayer> sink) {
        deaths = sink;
    }

    /** ServerPlayerEntityMixin.die 开头 */
    public static void died(ServerPlayer player) {
        soldierLeaves(player);
        deaths.accept(player);
    }

    /** 兵死亡（ServerPlayerEntityMixin.onDeath 开头，原版掉落与消失诅咒之前）或离场：信物掉在原地 */
    public static void soldierLeaves(ServerPlayer player) {
        LeaderTokens.dropTokens(player);
    }

    /** 遵循普通物品逻辑：不再拦截递给悦灵 */
    public static boolean refusedToAllay(ItemStack held) {
        return false;
    }

    /** 掉落物掉入虚空遵循普通物品逻辑：直接销毁，不退回玩家身上 */
    public static void fellIntoVoid(Entity entity) {
    }

    /** 玩家离开服务器之前（mixin/PlayerLeftMixin；背包还在）：判一次「下线时带着信物」，首领下线时同步让本军待机观察者下线 */
    public static void playerLeft(ServerPlayer player) {
        LeaderTokens.dropTokens(player);
        var server = player.level().getServer();
        Tokens.playerLeft(server, player);
        if (server != null && server.isRunning() && !player.getTags().contains(NullArmy.TAG)) {
            var leftId = player.getUUID();
            for (LeaderArmy army : LeaderArmy.all()) {
                if (leftId.equals(army.leader)) {
                    server.execute(() -> Dismissal.dismissStaged(server, army));
                }
            }
        }
    }
}
