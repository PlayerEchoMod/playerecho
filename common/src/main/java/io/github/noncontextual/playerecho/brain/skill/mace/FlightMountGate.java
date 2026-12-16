package io.github.noncontextual.playerecho.brain.skill.mace;

/** Shared by the native mounts and the full Brain/mount regression. Delegate activity cannot gate its source dispatcher. */
public final class FlightMountGate {
    private FlightMountGate() {}

    /**
     * 锤列两个 Engage 挂载（平时位 / 逃生位）的分流键（门表事实 SLOT_SIT，fix-designs C3 / C4）：锤宏在跑或空战接续在飞（持有载体续做）时
     * 保留开始时的值，不按新需要重判——门翻转会让被关的那个挂载放下续做（砸已起手：砸完弹起再逃）；没在续做时 = 此刻是否敌压逃生（ESCAPE_SIT）。
     * 每个宿主一份；还没取过值时按此刻的值
     */
    public static final class Sit {
        private int held = -1;

        public boolean of(boolean continuing, boolean escapeSit) {
            if (!continuing || held < 0) held = escapeSit ? 1 : 0;
            return held == 1;
        }

        /** 上次取到的值（诊断只读，不改保留值）：1 / 0，还没取过为 −1 */
        public int held() {
            return held;
        }
    }

    /** 持有载体续做：锤宏在跑（slot.busy），或空战来源的接续在飞 */
    public static boolean continuing(FlightContinuation c, boolean slotBusy) {
        return slotBusy || c != null && c.active() && c.from(FlightContinuation.Source.AIR);
    }
    /** avoiding = 分流键（Sit.of：续做中保留开始时的值，否则 = 敌压逃生；逃生位跟需要层走，v3_contracts §6 M5-A） */
    public static boolean engage(FlightContinuation c, boolean escapeMount, boolean avoiding, boolean continuing,
                                 boolean sustain, boolean lift, boolean loadout, boolean escape, boolean descend, boolean recovery) {
        boolean external = !loadout && !escape && !descend && !recovery;
        if (c.active()) return c.from(FlightContinuation.Source.AIR)
                && (c.takeoverPending() || external) && avoiding == escapeMount;
        if (c.ledgerPending()) return false;
        return EngageSlot.mountAllowed(escapeMount, avoiding, continuing, sustain, lift || !external);
    }
    public static boolean lift(FlightContinuation c, boolean loadout, boolean busy, boolean recovery, boolean descend, boolean sustain) {
        boolean external = !loadout && !busy && !recovery && !descend;
        if (c.active()) return c.from(FlightContinuation.Source.FOLLOW) && (c.takeoverPending() || external);
        return !c.ledgerPending() && external && !sustain;
    }
    public static boolean direct(FlightContinuation c) {
        return c.active() ? c.from(FlightContinuation.Source.DIRECT) : !c.ledgerPending();
    }
}
