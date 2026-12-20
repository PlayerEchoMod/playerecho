package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.Ceremony;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

public interface UnitDirectory {
    BotUnit player(ServerPlayer player);
    BotUnit id(UUID id);
    UUID leader(BotUnit unit);
    Formation formation();
    int crowd(UUID owner, String world, long now);
    int shout(BotUnit unit, ServerPlayer player, LivingEntity attack, long now);
    /** 亲眼看见敌人，把位置报给队友；返回投给了几名 */
    int report(BotUnit unit, ServerPlayer player, LivingEntity enemy, long now);
    boolean leaderImmune();
    int squad(BotUnit unit, String name);
    String sharedRouteFaction(String name);
    boolean followsLeaderAnchor(String orderType);
    boolean nullSquadOrder(String name, int heardSquad, int viewSequence);
    boolean currentSquadOrder(BotUnit unit, String name, int heardSquad, int viewSequence);
    long postureSequence();
    long postureSetFor(String name);
    Ceremony ceremonyFor(String name);
    Ceremony.Equip equipFor(String name);
    UnitOrders.ForcedOrder forcedFor(String name);
    void forcedDone(String name, long id);
    void observeGreeting(ServerPlayer player, Snapshot.IdleView view);
    /** Bot 定义的 tokenBound / totemRecall（ontology §6）：军队一侧查 Bot 表 */
    default boolean tokenBound(UnitSpec spec) { return false; }
    default boolean totemRecall(UnitSpec spec) { return false; }
}
