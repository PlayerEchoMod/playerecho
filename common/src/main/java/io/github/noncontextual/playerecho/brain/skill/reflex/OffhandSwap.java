package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.InvTxn;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;

/**
 * 换副手的按键序列：反应倒计时 → 数字键选中那一格 → 下一 tick 按 F；常态副手（BASELINE）改开背包换物（R1126 H1）。
 * TotemSwap 与 EquipmentNormalizer 共用一个倒计时，数到一半目标物从 home 变成图腾时接着数、不重新反应。
 * 同一 tick 只有一方推进它：TotemSwap 先跑，在 claimed 里声明图腾占手。
 */
public final class OffhandSwap {
    public static final String F = io.github.noncontextual.playerecho.brain.core.HotbarSlot.SWAP_HANDS;

    private final Dist reaction;
    private final EquipAttempt attempt = new EquipAttempt();
    private String before;
    private int wait = -1;
    private long urgentAt = Long.MIN_VALUE;
    /** 背包主区的那件直接进副手的取物（hotbar_v2 §2，图腾）：反应倒计时数完后交，做完或放下清空 */
    private io.github.noncontextual.playerecho.brain.control.Fetch fetch;
    /** fetch 是本 tick 才建的（还没被授予过） */
    private boolean fresh;
    /** 本 tick 图腾占手（要图腾，且图腾已在副手或快捷栏里有） */
    boolean claimed;

    private Dist refill = new Dist.Fixed(0);
    private boolean hadTotem;
    private long refillAt = Long.MIN_VALUE;

    public OffhandSwap(Dist reaction) {
        this.reaction = reaction;
    }

    /** REAL1225 §1 */
    public OffhandSwap refill(Dist ticks) {
        refill = ticks;
        return this;
    }

    void watch(SkillContext c) {
        boolean totem = io.github.noncontextual.playerecho.brain.core.ItemIds.TOTEM.equals(c.snap.inv.offhand);
        if (hadTotem && c.snap.inv.offhand == null) refillAt = c.snap.tick + (long) refill.sample(c.rng);
        hadTotem = totem;
    }

    boolean refilling(long now) {
        return now < refillAt;
    }

    void reset() {
        attempt.calm();
        drop();
    }

    private void drop() {
        attempt.reset();
        wait = -1;
        fetch = null;
    }

    // TOTEMWINDOW1228
    int protectionIn(Snapshot s, int slot) {
        if (slot >= 0 && slot == s.inv.selected) return 0;
        boolean menu = slot < 0 || s.handMain() != io.github.noncontextual.playerecho.brain.core.Ceremony.Hold.DEFAULT;
        int click = menu ? InvTxn.offset(Math.max(1, s.inv.fetchTicks), 1, 1) : 0;
        return Math.max(wait, urgentAt > s.tick ? (int) (urgentAt - s.tick) : 0) + click + 1;
    }

    boolean cooling(long now) {
        return attempt.cooling(now);
    }

    /** 不是保命的档（REFLEX 以下）：开背包换物、被拒重抽反应 */
    static boolean routine(Band band) {
        return band != Band.REFLEX;
    }

    private static Intent urgent(Intent it, boolean urgent) {
        it.urgentHand = urgent;
        return it;
    }

    /** 在取物（GameTest / 单测读） */
    public io.github.noncontextual.playerecho.brain.control.Fetch fetching() {
        return fetch;
    }

    /**
     * item 在快捷栏第 slot 格；slot &lt; 0 = 只在背包主区：反应数完后取物直接进副手（Fetch.toOffhand，hotbar_v2 §2）。
     * 常态副手与宿主申请（routine 档）一律开背包换物、不动选格（R1126 H1）；REFLEX 照旧数字键选中再按 F。
     * urgent = 残血换图腾（TotemSwap 按 TotemDemand 判的）：唯一的紧急资格，换装窗口升级与快捷栏豁免（Intent.urgentHand）都只认它，空副手补盾 / 满血补图腾不算
     */
    void step(SkillContext c, String item, int slot, IntentOwner owner, Band band, boolean urgent, IntentSink out) {
        long now = c.snap.tick;
        if (!java.util.Objects.equals(before, c.snap.inv.offhand)) {
            before = c.snap.inv.offhand;
            attempt.reset();
        }
        if (urgent) attempt.escalate();
        else attempt.calm();
        if (cooling(now)) {
            drop();
            return;
        }
        if (fetch != null) {
            if (!fetch.finished()) {
                attempt.start(now, urgent);
                out.submit(fetch.intent(owner).band(band));
                fresh = false;
                return;
            }
            // R1126 H1 r4：在途那笔做完后要换的是另一件（补图腾）就接着换，不重抽反应
            boolean chain = !routine(band) && !item.equals(fetch.why());
            fetch = null;
            wait = chain ? 0 : -1;
        }
        if (wait < 0) {
            // 线索出现为第 0 tick，第 r tick 选格。
            // TOTEMWINDOW1228
            int delay = urgent && urgentAt >= now ? (int) (urgentAt - now) : (int) reaction.sample(c.rng);
            if (urgent) urgentAt = now + delay;
            wait = delay - 1;
            if (wait >= 0) return;
            wait = 0;
        }
        if (wait > 0) {
            wait--;
            return;
        }
        // The reaction can elapse in a menu, but unusable keys must not starve its inventory transaction.
        if (c.snap.descend.screenOpen || !c.snap.inv.cursorEmpty) return;
        if (slot < 0) {
            fetch = io.github.noncontextual.playerecho.brain.control.Fetch.toOffhand(c.snap, item, c.habit, null);
            fresh = true;
            if (fetch != null) {
                attempt.start(now, urgent);
                out.submit(fetch.intent(owner).band(band));
            }
            return;
        }
        // 主手归姿态车道（仪态设了主手 / 要扔喷隐身）：数字键选中那格会换掉手上的东西、F 又把副手原来那件塞进主手——仪态高于保命（作者 11-08），
        // 改成开背包在那一格上按 F（快捷栏那格直接与副手互换），选中格不动；那一件就在手上（仪态要的就是它）时不动它
        boolean posture = c.snap.handMain() != io.github.noncontextual.playerecho.brain.core.Ceremony.Hold.DEFAULT;
        if (posture && slot == c.snap.inv.selected) return;
        attempt.start(now, urgent);
        if (posture || routine(band)) {
            fetch = io.github.noncontextual.playerecho.brain.control.Fetch.of(36 + slot, io.github.noncontextual.playerecho.brain.control.Fetch.OFFHAND,
                    io.github.noncontextual.playerecho.brain.control.Fetch.ticks(c.habit), item, null);
            fresh = true;
            out.submit(fetch.intent(owner).band(band));
            return;
        }
        if (c.snap.inv.selected != slot) {
            // 类别选择器（#…）按物品 id 选不中，按格号选并锁格（同物品 id 选择器的选格锁）
            Object key = item.startsWith("#") ? io.github.noncontextual.playerecho.brain.core.HotbarSlot.locked(slot) : item;
            out.submit(urgent(Intent.of(owner).band(band).put(Channel.HOTBAR, key), urgent));
            return;
        }
        out.submit(urgent(Intent.of(owner).band(band).put(Channel.HOTBAR, F), urgent));
        wait = -1;
    }

    /**
     * 被拒的捆没生效。REFLEX：F 被拒回到"待按 F"，下一 tick 重试、不重抽反应；选格被拒时 wait 本来就是 0。
     * routine 档（R1126 H1）：还没交出去过的换物被拒就丢掉、重抽反应；已在做的那笔不丢
     */
    void denied(Intent intent) {
        Object v = intent.get(Channel.HOTBAR);
        if (!routine(intent.band())) {
            if (fresh && fetch != null && v == fetch.txn()) fetch = null;
            if (F.equals(v)) wait = 0;
            return;
        }
        if (fetch == null || v != fetch.txn() || !fresh) return;
        fetch = null;
        wait = -1;
    }
}
