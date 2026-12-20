package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.CalloutAnswer;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.world.TeamCache;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.CallOut;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** 领袖喊话与求援 */
final class LeaderCalls {
    private LeaderCalls() {}

    /** 首领呼救的冷却（每名首领一份，同 CallOut 的每攻击者冷却；首领不是 NULL 兵，没有自己的 CallOut） */
    static final Map<UUID, CallOut> LEADER_CALLS = new HashMap<>();
    /**
     * 小队喊话（docs/SKILLS.md §6.10；first_principles_1104 C9 呼救）：from 被敌人 attacker 打中，喊给同队（队友）里收得到呼救的兵（HelpCall.recipient：
     * 没有目标、不待命 / 托管、不是停火的编队、能打它、同维度、玩家视距 80% 内）；传的是喊话这一刻攻击者的位置。返回投给了几名。
     * 一套大脑 S2 起指挥官也听、也喊，S3 起指挥官喊的也投给士兵 / 将军
     */
    static int shout(BotUnit from, ServerPlayer p, LivingEntity attacker, long tick) {
        CallOut.Params cp = from.calloutParams();
        return helpCall(from.callOut, p, from.calloutAnswer.callViewer(p), attacker, tick, cp.cooldown(), cp.delay(), (u, q) -> TeamCache.teammate(p, q));
    }

    /** 报位置：from 亲眼看见 enemy，报给没有目标、自己的活动范围里能打它的队友；他们转头去看，亲眼看见了才打 */
    static int report(BotUnit from, ServerPlayer p, LivingEntity enemy, long tick) {
        int cooldown = from.calloutParams().cooldown();
        if (!from.callOut.mayReport(enemy.getId(), tick, cooldown)) return 0;
        int chunks = io.github.noncontextual.playerecho.brain.perception.Visibility.viewChunks(from.calloutAnswer.callViewer(p), p.level());
        var listeners = new ArrayList<CallOut.Listener>();
        for (BotUnit u : NullArmy.UNITS.values()) {
            ServerPlayer q = p.level().getServer().getPlayerList().getPlayer(u.id);
            if (q == null || q == p || !q.isAlive() || !TeamCache.teammate(p, q)) continue;
            if (!io.github.noncontextual.playerecho.brain.core.HelpCall.recipient(u.calloutAnswer.acceptsCall(enemy.getId()), u.command.held() || EquipmentEscrow.held(q),
                    u.holdSpot.ceasefire(), CalloutAnswer.enemyOf(q, enemy), WorldScope.same(q, p), Math.hypot(q.getX() - p.getX(), q.getZ() - p.getZ()), u.combatScope.scopeRadius(chunks))
                    || !u.targets.mayTake(q, enemy)) continue;
            listeners.add(new CallOut.Listener(vec(q.position()), u.callOut, u.calloutAnswer.callRng(), u.calloutParams().delay()));
        }
        return from.callOut.report(tick, enemy.getId(), vec(enemy.position()), listeners, cooldown);
    }

    /**
     * 首领挨打自动呼救（C9，作者 11-07）：leader 被敌人 attacker 打中（投射物记射手，LeaderSwing.hurt 已排除自己人），喊给跟这名首领的、收得到呼救的兵
     * （同 shout 的规则，任何小队命令）。同一名攻击者每 HelpCall.LEADER_COOLDOWN tick 最多一声；延迟按每名接收者自己的 callout.delay
     */
    static int leaderCall(ServerPlayer leader, LivingEntity attacker, long tick) {
        UUID id = leader.getUUID();
        CallOut box = LEADER_CALLS.computeIfAbsent(id, k -> new CallOut());
        return helpCall(box, leader, leader, attacker, tick, io.github.noncontextual.playerecho.brain.core.HelpCall.LEADER_COOLDOWN, null, (u, q) -> id.equals(u.calloutAnswer.masterId()));
    }

    /**
     * 呼救的投递（一条规则，两个喊的人）：冷却先查；半径 = viewer（玩家）视距的 80%（FollowCombatScope.radius，跟随视距圈同一个数）；
     * army 选出喊的人这一方的兵，再按 HelpCall.recipient 筛；每名接收者按自己的 callout.delay 与呼救随机流抽延迟
     */
    static int helpCall(CallOut caller, ServerPlayer from, ServerPlayer viewer, LivingEntity attacker, long tick, int cooldown,
                                io.github.noncontextual.playerecho.brain.core.Dist delay, java.util.function.BiPredicate<BotUnit, ServerPlayer> army) {
        io.github.noncontextual.playerecho.brain.core.MtGuard.check("LeaderCalls.helpCall");
        if (!caller.mayShout(attacker.getId(), tick, cooldown)) return 0;
        long start = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        net.minecraft.server.level.ServerLevel w = from.level();
        int chunks = io.github.noncontextual.playerecho.brain.perception.Visibility.viewChunks(viewer, w);
        MinecraftServer server = w.getServer();
        NullArmy.LISTENERS.clear();
        for (BotUnit u : NullArmy.UNITS.values()) {
            ServerPlayer q = server.getPlayerList().getPlayer(u.id);
            if (q == null || q == from || !q.isAlive() || !army.test(u, q)) continue;
            double dx = q.getX() - from.getX(), dz = q.getZ() - from.getZ();
            // 停火的编队不应呼救（作者 11-07）
            if (!io.github.noncontextual.playerecho.brain.core.HelpCall.recipient(u.calloutAnswer.acceptsCall(attacker.getId()), u.command.held() || EquipmentEscrow.held(q),
                    u.holdSpot.ceasefire(), CalloutAnswer.enemyOf(q, attacker), WorldScope.same(q, from), Math.sqrt(dx * dx + dz * dz), u.combatScope.scopeRadius(chunks))) continue;
            NullArmy.LISTENERS.add(new CallOut.Listener(vec(q.position()), u.callOut, u.calloutAnswer.callRng(), u.calloutParams().delay()));
        }
        // 半径已按每名接收者筛过，投递不再按半径挡
        var params = new CallOut.Params(Double.POSITIVE_INFINITY, delay, cooldown);
        var at = vec(from.position());
        var attackerAt = vec(attacker.position());
        var draft = caller.draft(tick, at, attacker.getId(), attackerAt, NullArmy.LISTENERS, params);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("sys:helpCallPrepare", start);
        start = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        int sent = draft == null ? 0 : draft.commit();
        if (sent < 0) sent = caller.shout(tick, at, attacker.getId(), attackerAt, NullArmy.LISTENERS, params);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("sys:helpCallCommit", start);
        return sent;
    }

    /**
     * 首领 leader 出手打了 other（attacker = false）或被 other 打了（attacker = true）：跟这名首领的每个兵（同维度、离 other 在 assistRange
     * + 滞回内）在这一刻做一次视线检查，看得见首领或 other 才记下（§6.10 首领目标先验只用兵亲眼见到的交手）。每次事件每兵至多 2 条射线
     */
    static void leaderEvent(ServerPlayer leader, LivingEntity other, boolean attacker) {
        MinecraftServer server = leader.level().getServer();
        int now = server.getTickCount();
        // 对方打了领袖：反击记录（§3）；领袖打了对方：只记「首领正在打的」100 tick，不进反击记录（stance_v3 §2「首领先打不算」）
        if (!(other instanceof Player pl && (!Relations.targetablePlayer(pl)))) for (LeaderArmy a : LeaderArmy.all())
            if (leader.getUUID().equals(a.leader)) (attacker ? a.counter : a.leaderTargets).hit(other.getUUID(), now);
        // 护主（first_principles_1104 C1 / 群聊 #17 #18）：首领挨打同样逐兵做视线检查、亲眼看见才记下攻击者；是否转火由兵的目标选择决定
        // （保留中的目标优先，空着的兵才来护主——不让全军扎堆同一个人，TODO 4z5a）
        for (BotUnit u : NullArmy.UNITS.values()) {
            if (u.command.held() || !leader.getUUID().equals(u.calloutAnswer.masterId()) || u.calloutAnswer.sawRecently(attacker, other.getId(), now)) continue;
            ServerPlayer q = server.getPlayerList().getPlayer(u.id);
            if (q == null || !WorldScope.same(q, leader) || q == other || q.distanceTo(other) > u.calloutAnswer.assistDrop()) continue;
            // 首领打人：看见首领在挥刀就知道他打谁；首领挨打：只看见首领受伤不知道是谁打的，必须亲眼看见攻击者（I3；C1 合入时漏了这一分支，
            // SimpleLeaderTarget「incoming leader damage must not fan out a remote attacker」接手时绿、C1 后红，11-05）
            if (attacker ? io.github.noncontextual.playerecho.brain.perception.LosCache.sees(q, other) : io.github.noncontextual.playerecho.brain.perception.LosCache.sees(q, leader) || io.github.noncontextual.playerecho.brain.perception.LosCache.sees(q, other)) u.calloutAnswer.sawLeaderFight(attacker, other.getId(), other.position(), now);
        }
        // C9 首领挨打自动呼救：看没看见都喊（语音呼救），收到的兵跑过来、亲眼看见攻击者才采纳（CALLOUT）；上面看见的照旧走 LEADER
        if (attacker) leaderCall(leader, other, now);
    }

    static Vec3 vec(net.minecraft.world.phys.Vec3 v) {
        return new Vec3(v.x, v.y, v.z);
    }
}
