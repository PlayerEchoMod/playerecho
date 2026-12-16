package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.gtmixin.TestContextAccessor;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;

/**
 * 同批并发的 GameTest 互不清理（v3-gtiso，11-06 p3c 那轮 ac_mend_repair：同批两项开场差了几 tick，后开场那项 reset 里的全世界遣散
 * 把先开场那项的兵 kill 掉，L-105 同类）。一个 environment 的几项测试是一批同时跑的，开场可能差几 tick；各批之间串行。
 * 「别的测试的东西」= 同批里还没结束的测试的测试框（外扩 MARGIN 格）里的实体，加上它登记的场外区域（claim，如 WebEscape 的下界平台）。
 * 已结束（通过 / 失败 / 超时）的测试不再保护，前面批次留下的残兵照旧清掉。只在服务端线程用。
 */
public final class LiveTests {
    /** 开场几 tick 内的兵还在自己的测试框附近 */
    static final double MARGIN = 16;
    /** 测试 → 开场的服务端 tick */
    private static final Map<GameTestInfo, Integer> STARTED = new WeakHashMap<>();
    private static final Map<GameTestInfo, List<Claim>> CLAIMS = new WeakHashMap<>();

    private static final Map<GameTestInfo, List<Entity>> DUMMIES = new WeakHashMap<>();

    static void trackDummy(GameTestHelper ctx, Entity dummy) {
        DUMMIES.computeIfAbsent(state(ctx), k -> new ArrayList<>()).add(dummy);
    }

    private record Claim(ServerLevel world, AABB box) {}

    private LiveTests() {}

    public static void started(GameTestInfo state) {
        if (!anyLive(state)) GlobalSwitches.snapshot(state.getLevel());
        STARTED.put(state, state.getLevel().getServer().getTickCount());
    }

    /** 测试结束（通过 / 失败 / 超时都走 GameTestState.complete）：这批没有还在跑的了就还原全局开关 */
    public static void completed(GameTestInfo state) {
        // 原版只在整轮结束时汇总失败项；崩服或内存耗尽时汇总丢失，所以每项结束当场记一行
        Throwable err = state.getError();
        ModLog.LOG.info("[gametest] result {} {}{}", err == null ? "PASS" : "FAIL", state.id(),
                err == null ? "" : ": " + String.valueOf(err.getMessage()).replace('\n', ' '));
        // A failed test can leave its target alive when another arena reuses the same deterministic seed.
        var targets = DUMMIES.remove(state);
        if (targets != null) targets.forEach(Entity::discard);
        if (anyLive(state)) return;
        List<String> changed = GlobalSwitches.restore();
        if (!changed.isEmpty()) ModLog.LOG.info("[gametest] batch end after {}: restored {}", state.id(), changed);
    }

    private static boolean anyLive(GameTestInfo except) {
        for (GameTestInfo s : STARTED.keySet()) if (s != except && !s.isDone()) return true;
        return false;
    }

    static GameTestInfo state(GameTestHelper ctx) {
        return ((TestContextAccessor) ctx).fakesoldiers$state();
    }

    /** 同批里除自己之外还在跑的测试 */
    static List<GameTestInfo> others(GameTestHelper ctx) {
        GameTestInfo self = state(ctx);
        List<GameTestInfo> out = new ArrayList<>();
        for (GameTestInfo s : STARTED.keySet()) if (s != self && !s.isDone()) out.add(s);
        return out;
    }

    /** 测试场地在测试框外（别的维度、远处平台）时登记，同批别的测试的清理就不碰那里 */
    static void claim(GameTestHelper ctx, ServerLevel world, AABB box) {
        CLAIMS.computeIfAbsent(state(ctx), k -> new ArrayList<>()).add(new Claim(world, box));
    }

    /** e 在同批另一项还在跑的测试的测试框（外扩 MARGIN）或它登记的区域里 */
    static boolean ownedByOther(GameTestHelper ctx, Entity e) {
        for (GameTestInfo s : others(ctx)) {
            if (s.getLevel() == e.level() && s.getStructureBounds().inflate(MARGIN).contains(e.position())) return true;
            for (Claim c : CLAIMS.getOrDefault(s, List.of()))
                if (c.world() == e.level() && c.box().contains(e.position())) return true;
        }
        return false;
    }

    /**
     * 同批另一项还在跑、且比本项早至少一 tick 开场（它的兵 / 首领 / 军队状态可能已经立起来）。同一 tick 开场的几项各自照常清全局状态（那时谁都还没有兵）。
     * L-105：全局领袖、编队、首领足迹、敌对队伍、打击设置是同批共用的
     */
    static boolean establishedOther(GameTestHelper ctx) {
        int now = ctx.getLevel().getServer().getTickCount();
        Integer self = STARTED.get(state(ctx));
        int mine = self == null ? now : self;
        for (GameTestInfo s : others(ctx)) {
            Integer at = STARTED.get(s);
            if (at != null && at < mine) return true;
        }
        return false;
    }
}
