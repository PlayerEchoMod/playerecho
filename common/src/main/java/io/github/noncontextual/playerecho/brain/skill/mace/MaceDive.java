package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.mobility.Descend;

/**
 * 滑翔顺路锤砸的钩子（docs/MACE.md §4.6、DESCEND §8）：Descend 的滑翔段每 tick 问一次。成立条件：glide ≥ 2、maceSmash ≥ 1；
 * 快捷栏有锤、胸甲在快捷栏（锤兵宿主让 Descend 把胸甲放进快捷栏空格）；目标看得见、在视线前方 60° 锥内、低于本兵 ≥ 4 格；
 * 习惯 glideSmash.use 每次滑翔抽一次。为真时 Descend 以 YIELD_DIVE 结束，EngageSlot 下一 tick 用 ElytraDive.startFromGlide 接手。
 */
public final class MaceDive implements Descend.DiveHook {
    private final HabitView habit;
    private final Rng rng;
    /** 这次滑翔抽过没有、抽中没有；交接标志（EngageSlot 读一次清零） */
    private boolean drawn, use, yielded;
    private DiveTransfer net, route;
    public enum Source { FOLLOW, DESCEND }
    public enum Yield { KEEP, PENDING, RELEASE }
    @FunctionalInterface public interface RouteFallback { void submit(Source source,Snapshot snapshot,io.github.noncontextual.playerecho.brain.core.IntentSink out); }
    private RouteFallback routeFallback;
    public MaceDive routeFallback(RouteFallback fallback){routeFallback=fallback;return this;}
    public void sourceFallback(DiveTransfer offer,Snapshot s,io.github.noncontextual.playerecho.brain.core.IntentSink out){
        if(route==offer&&routeFallback!=null)routeFallback.submit(routeSource,s,out);
    }
    @FunctionalInterface public interface RouteKeys { DiveTransfer.Key key(Source source,long born,Snapshot snapshot); }
    private RouteKeys routeKeys;
    private Source routeSource;
    private long routePoseAt=Long.MIN_VALUE, yieldedAt=Long.MIN_VALUE;
    private int yieldedTarget=-1;

    public MaceDive routeKeys(RouteKeys keys){routeKeys=keys;return this;}
    public DiveTransfer routeOffer(){return route;}
    public Source routeSource(){return routeSource;}
    public DiveTransfer transferOffer(){return route!=null?route:net;}
    public void clearTransfer(DiveTransfer offer){
        if(route==offer){route=null;routeSource=null;routePoseAt=Long.MIN_VALUE;}
        if(net==offer)net=null;
    }
    public void routePosePrepared(DiveTransfer offer,long now){if(route==offer)routePoseAt=now;}
    public DiveTransfer.Key routeKey(Snapshot s){return route==null||routeKeys==null?null:routeKeys.key(routeSource,route.key().rescue(),s);}
    public boolean routeValid(Snapshot s){return route!=null&&route.matches(routeKey(s),s.tick)&&netReady(s,habit)&&wanted(s);}
    public Yield follow(Snapshot s){return requestRoute(Source.FOLLOW,s);}
    private Yield requestRoute(Source source,Snapshot s){
        if(routeKeys==null)return dive(s)?Yield.RELEASE:Yield.KEEP;
        if(route!=null){
            if(routeSource!=source)return Yield.KEEP;
            if(!routeValid(s)){route.cancel();return Yield.KEEP;}
            if(route.committed())return Yield.RELEASE;
            boolean currentPose=source==Source.FOLLOW?routePoseAt==s.tick:routePoseAt>=s.tick-4;
            return route.receiver()!=null&&currentPose?Yield.PENDING:Yield.KEEP;
        }
        if(net!=null||!netReady(s,habit)||!wanted(s))return Yield.KEEP;
        var key=routeKeys.key(source,s.tick,s);
        if(key!=null){route=new DiveTransfer(key,s.tick);routeSource=source;}
        return Yield.KEEP;
    }
    @Override public boolean pending(Snapshot s){return routeKeys!=null&&requestRoute(Source.DESCEND,s)==Yield.PENDING;}


    public DiveTransfer netOffer(){return net;}
    public void offerNet(DiveTransfer offer){
        if(net!=null&&net!=offer)net.cancel();
        if(route!=null)route.cancel();
        net=offer;
    }
    public void clearNet(DiveTransfer offer){if(net==offer)net=null;}

    /** Recheck the receiver's current body and equipment, not the sender's old inventory scan. */
    public static boolean netReady(Snapshot s,HabitView habit){
        var m=s.mace;var t=s.target();
        return !s.combatDefendOnly&&!s.self.onGround&&!s.self.inWater&&s.self.gliding&&m.probed&&m.wearingElytra&&m.elytraUsable
                &&m.mace>=0&&m.chestHotbar>=0&&!m.inventoryBusy&&s.inv.cursorEmpty&&s.inv.slotLock<=0
                &&MaceKit.tier(habit,"glide")>=1&&MaceKit.tier(habit,"maceSmash")>=1
                &&s.situation!=io.github.noncontextual.playerecho.brain.core.Situation.HEAL
                &&s.situation!=io.github.noncontextual.playerecho.brain.core.Situation.ESCAPE&&t!=null&&t.visible;
    }

    public MaceDive(HabitView habit, Rng rng) {
        this.habit = habit;
        this.rng = rng;
    }

    public void reset() { drawn = false; }

    @Override
    public boolean dive(Snapshot s) {
        if(routeKeys!=null)return requestRoute(Source.DESCEND,s)==Yield.RELEASE;
        if (!wanted(s)) return false;
        yieldedAt=s.tick;yieldedTarget=s.target().id;
        yielded = true;
        return true;
    }

    boolean wanted(Snapshot s) {
        MaceView m = s.mace;
        if(s.combatDefendOnly)return false;
        if (!s.self.gliding) {
            drawn = false;
            return false;
        }
        if (!drawn) {
            drawn = true;
            use = rng.nextDouble() < habit.required("glideSmash.use");
        }
        if (!use || !m.probed || m.mace < 0 || m.chestHotbar < 0) return false;
        if (MaceKit.tier(habit, "glide") < 2 || MaceKit.tier(habit, "maceSmash") < 1) return false;
        Snapshot.EnemyView t = s.target();
        if (t == null || !t.visible || s.self.pos.y() - t.pos.y() < 4 || !ElytraFlight.diveLands(s)) return false;
        Vec3 look = Ballistics.direction(s.self.yaw, s.self.pitch), to = t.eye.sub(s.self.eye);
        double len = to.length();
        return len > 1e-6 && (look.x() * to.x() + look.y() * to.y() + look.z() * to.z()) / len >= Math.cos(Math.toRadians(60));
    }

    /**
     * 外壳的鞘翅兜底（end_campaign §2.9 第 5 条）在滑翔稳住后让出：不再抽 glideSmash.use、不看档，条件由外壳判过（龙够得着、高度够 mace.minFall、
     * 烟花还够一次自救、锤与胸甲在快捷栏）；EngageSlot 下一 tick 照"滑翔顺路锤砸"接手俯冲
     */
    public void offer() {
        yieldedAt=Long.MIN_VALUE;yieldedTarget=-1;
        yielded = true;
    }

    /** Compatibility requests still recheck the next decision's target; production sources use the retained-owner protocol. */
    public boolean takeYield(Snapshot s){
        boolean valid=yielded&&s.target()!=null&&s.target().visible&&s.self.gliding
                &&s.mace.mace>=0&&s.mace.chestHotbar>=0
                &&(yieldedTarget<0||s.target().id==yieldedTarget&&s.tick-yieldedAt>=0&&s.tick-yieldedAt<=4);
        yielded=false;return valid;
    }

    /** Descend 刚让出、鞘翅在身上：交给 ElytraDive（读一次清零） */
    public boolean takeYield() {
        boolean y = yielded;
        yielded = false;
        return y;
    }
}
