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

    /**
     * 掉落物进入世界时（丢出、死亡掉落、容器被打掉、区块载入）：带信物编号键的设成不消失、不受伤害。两个标记都是原版实体自己的字段，随实体落盘。
     * 不受伤害挡住岩浆、火、仙人掌、爆炸；/kill 和掉出世界底部不归它管。成本：每个进世界的实体一次类型判断，掉落物多一次组件读取
     */
    public static void register() {
        Hooks.ENTITY_LOAD.register((entity, world) -> {
            if (!(entity instanceof ItemEntity item) || !Tokens.isToken(item.getItem())) return;
            item.setUnlimitedLifetime();
            item.setInvulnerable(true);
        });
    }

    /** 这个掉落物是受保护的信物。先看 register 写下的两个标记（两次字段读取），是了才读物品的标签——每个生物每 tick 对身边每个掉落物都会问 */
    public static boolean guarded(ItemEntity item) {
        return item.getAge() == NEVER_DESPAWN && item.isInvulnerable() && Tokens.isToken(item.getItem());
    }

    /**
     * 这支军队自己的兵捡得起它的信物（army_model_addendum_1115 §1，作者 11-15「不如丢给小兵」）。
     * 这名玩家实体捡不起这个掉落物：带本模组兵标记的假人只捡得起自己军队的有效信物——别的军队的、作废的、独立单位（陪练、独立重锤手）都不捡（B6）。
     * 生物（僵尸、狐狸、悦灵）由 guarded 在原版生物捡东西的循环里挡住
     */
    public static boolean refuses(ItemEntity item, Player player) {
        if (!guarded(item)) return false;
        if (player.getTags().contains(NullArmy.FIGHTER_TAG)) return true;
        if (!player.getTags().contains(NullArmy.TAG)) return false;
        if (!(player instanceof ServerPlayer sp)) return true;
        BotUnit u = NullArmy.unitOf(sp);
        String army = Tokens.validArmy(item.getItem());
        return u == null || u.standalone() || army == null || !army.equals(u.faction());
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

    /** 玩家右键把手上的东西递给悦灵（AllayEntity.interactMob）：有信物编号键的不递（B5：绕过「生物捡不起」） */
    public static boolean refusedToAllay(ItemStack held) {
        return Tokens.isToken(held);
    }

    /** 实体掉出世界底部、原版正要移除它（mixin/EntityMixin）：是有效信物的掉落物 → 记成待归还。装在潜影盒、收纳袋里一起掉下去的不算 */
    public static void fellIntoVoid(Entity entity) {
        if (entity instanceof ItemEntity item && item.level() instanceof ServerLevel world) Tokens.fellIntoVoid(world.getServer(), item.getItem());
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
