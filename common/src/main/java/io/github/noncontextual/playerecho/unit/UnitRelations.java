package io.github.noncontextual.playerecho.unit;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

import java.util.UUID;

public interface UnitRelations {
    boolean friendly(ServerPlayer player, BotUnit unit, Entity target);
    boolean friendly(ServerPlayer player, Entity target);
    boolean friendly(ServerPlayer player, Player master, UUID owner, Entity target);
    /** Conservative membership filter for the snapshot barrier. Null uses the existing roster-ordered query. */
    default java.util.function.Predicate<Player> possibleFriends(ServerPlayer player, BotUnit unit, Player master, UUID owner) {
        return null;
    }
    boolean friendlyOrSoldier(ServerPlayer player, Entity target);
    /** relations_1207 §2 五层；unit 为 null 时按 player 查 */
    Rel relation(ServerPlayer player, BotUnit unit, Entity target);
    /** 同上去掉「自己人」一层（调用方已用 friendly 排过）；宠物仍排除 */
    Rel hostility(ServerPlayer player, BotUnit unit, Entity target);
    /** 只看表（relations_1207 §2 第 3 层）：Stance 主动门槛里的中立生物 */
    boolean listed(ServerPlayer player, BotUnit unit, Entity target);
    boolean ownPet(ServerPlayer player, Entity target);
}
