package io.github.noncontextual.playerecho.brain.control.nav;

/** 窄桥同向跟随只保留身体与刹车余量；迎面按先后避让。 */
public final class BridgeFlow {
    private BridgeFlow() {}

    public static boolean waitAhead(double along, double lateral, double closing, boolean opposing, boolean later) {
        if (along <= 0.05 || lateral >= 0.75) return false;
        if (opposing) return !later && along < 2.5;
        double gap = Math.min(1.6, 0.8 + Math.max(0, closing) / (1 - 0.546));
        return along < gap;
    }

    /**
     * 同向前车值不值得等（first_principles_1104 S2-4）：前车在动（水平速度 &gt; stillSpeed）或自己也在排队才等；
     * 前车静止未满 stillPatience 先等着，满了就不再等（调用方侧挪或照走，原版推挤）。迎面不经这里，仍按先后避让
     */
    public static boolean worthWaiting(double aheadSpeed, boolean aheadQueued, int aheadStill, double stillSpeed, int stillPatience) {
        return aheadSpeed > stillSpeed || aheadQueued || aheadStill < stillPatience;
    }

    /** 前车这一 tick 算静止：不在动、也不在排队（排队的前车在等它自己的前车，不算挡路） */
    public static boolean still(double aheadSpeed, boolean aheadQueued, double stillSpeed) {
        return aheadSpeed <= stillSpeed && !aheadQueued;
    }
}
