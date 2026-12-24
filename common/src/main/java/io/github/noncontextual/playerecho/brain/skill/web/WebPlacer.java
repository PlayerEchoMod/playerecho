package io.github.noncontextual.playerecho.brain.skill.web;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.AtomFailMemory;
import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.PlaceAtom;
import io.github.noncontextual.playerecho.brain.core.PlaceProbe;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;

/**
 * 放网执行器（design/web_play.md §4，各用法共用一份）：选网 → 准星转到一个能把网放进目标格的面（AimModel，真转头）→ 准星真落在那一面、在触及内时右键
 * （原版 BlockItem 放块，输入层照客户端规则发包）→ 看见那一格出现蛛网 = 放下 → 切回原来那一格。
 * <ul>
 * <li>前提（每 tick）：许放方块（编队「放置」权限）、身上有蛛网（只在背包主区时由统一前奏取上来，见 {@link #moveItem}）、目标格是空的
 *   （空气 / 可替换）。目标格已经是蛛网 = 已达成；被方块占了 = 前提失败。</li>
 * <li>面：宿主 PlaceProbe.face 每 tick 找一个从眼睛直视得到、在触及内、没被活体挡着的邻面（地面优先）；没有时 approach 为真就朝目标格走
 *   （不疾跑，离目标格水平 stop 格就停，不把自己走进去），否则原地等。</li>
 * <li>右键：准星此刻会把方块放进目标格（PlaceProbe.placesNow）且手上是网、离上一次右键 ≥ CLICK_GAP tick。原子 place（PlaceAtom）管效果确认与失败记忆
 *   (PLACE, 目标格)：点过之后 patience 次没出现 = 失败。</li>
 * <li>时限：aimPatience tick 内没点出去（够不着、看不到面）= 失败。</li>
 * <li>收尾：放下或失败后把快捷栏切回开始时选着的那一格（至多 RESTORE tick），之后不再申请。</li>
 * </ul>
 * 纯决策，世界只经 PlaceProbe 读
 */
public final class WebPlacer {
    /** 两次右键至少隔几 tick（原版按住右键 4 tick 一次；单击可以更快，这里只防同一格连点两下） */
    static final int CLICK_GAP = 2;
    /** 收尾切回原格最多几 tick */
    static final int RESTORE = 2;

    public enum State { IDLE, AIM, RESTORE, DONE, FAILED }

    /** 放的是什么（选择器）：缺省蛛网；防爆挡块用 #block */
    private String item = ItemIds.COBWEB;

    public WebPlacer item(String selector) {
        item = selector;
        return this;
    }

    private State state = State.IDLE;
    private int gx, gy, gz;
    private long startAt, lastClick = Long.MIN_VALUE / 2, endAt;
    private int home = -1, aimPatience;
    private boolean approach, clicked;
    private double stop;
    private PlaceAtom atom;
    private String why = "-";
    /** 诊断：这一次的结果（放下 / 失败原因） */
    private boolean placed;
    private int clickGap = CLICK_GAP;
    public record Offset(int x, int y, int z) {}
    private java.util.List<Offset> pending = java.util.List.of();
    private int nextCell, baseX, baseY, baseZ;

    /** 第一格已由 start 指定，后续每一格都要在上一格实际出现后重新找面。 */
    public void queue(java.util.List<Offset> shape) {
        baseX = gx;
        baseY = gy;
        baseZ = gz;
        pending = shape;
        nextCell = 1;
    }

    public boolean advance(Snapshot s, PlaceProbe probe, int patience, AtomFailMemory fails, int failTicks) {
        if (!placed || patience <= 0 || nextCell >= pending.size() || !s.inv.has(item)) return false;
        Offset offset = pending.get(nextCell++);
        int x = baseX + offset.x(), y = baseY + offset.y(), z = baseZ + offset.z();
        if (probe.cell(x, y, z) != PlaceProbe.EMPTY || probe.face(x, y, z, s.self.eye) == null) return false;
        again(s, x, y, z, patience, fails, failTicks);
        return true;
    }

    /** 连放不同格时由背包操作节奏限速；同一格仍由 PlaceAtom 确认。 */
    public WebPlacer stepGap(int extra) {
        clickGap = Math.max(1, 1 + extra);
        return this;
    }

    public State state() {
        return state;
    }

    /** 在放（瞄准 / 收尾） */
    public boolean busy() {
        return state == State.AIM || state == State.RESTORE;
    }

    /** 在瞄准（还没放下） */
    public boolean aiming() {
        return state == State.AIM;
    }

    public boolean clicked() {
        return clicked;
    }

    public boolean placed() {
        return placed;
    }

    public String why() {
        return why;
    }

    public int x() {
        return gx;
    }

    public int y() {
        return gy;
    }

    public int z() {
        return gz;
    }

    /**
     * 开始往 (x, y, z) 放一张网。approach = 够不着时朝它走；stop = 走到离目标格中心水平这么近就停；aimPatience = 多少 tick 内没点出去算失败；
     * fails / failTicks = 失败记忆（PLACE, 格；记录口径，前提 = 支撑格、有没有能点的面，failTicks 作半衰期，backoff_audit_1207 §6.7 a16）
     */
    public void start(Snapshot s, int x, int y, int z, boolean approach, double stop, int aimPatience, AtomFailMemory fails, int failTicks) {
        gx = x;
        gy = y;
        gz = z;
        this.approach = approach;
        this.stop = stop;
        this.aimPatience = aimPatience;
        startAt = s.tick;
        home = s.inv.selected;
        clicked = placed = false;
        why = "-";
        atom = new PlaceAtom(Moves.pack(x, y, z), 2 * CLICK_GAP + 2, fails, failTicks, null, null).premised();
        state = State.AIM;
    }

    /**
     * 刚放下一张（在收尾、还没切回）就接着放下一格（W-B 把追兵头格也网上）：开始时选着的那一格留着，放完一起切回；aimPatience 重新计
     */
    public void again(Snapshot s, int x, int y, int z, int aimPatience, AtomFailMemory fails, int failTicks) {
        int keep = home;
        start(s, x, y, z, false, 0, aimPatience, fails, failTicks);
        home = keep;
    }

    /** 换目标格（对手落地后改成它脚下那一格）：同一次放网，计时不重来 */
    public void retarget(int x, int y, int z, AtomFailMemory fails, int failTicks) {
        if (state != State.AIM || x == gx && y == gy && z == gz || clicked) return;
        gx = x;
        gy = y;
        gz = z;
        atom = new PlaceAtom(Moves.pack(x, y, z), 2 * CLICK_GAP + 2, fails, failTicks, null, null).premised();
    }

    /** 放弃（目标没了、需要换了）：在瞄准就进收尾 */
    public void cancel(long now, String reason) {
        if (state == State.AIM) finish(now, false, reason);
    }

    /** 招式物品：在瞄准、网只在背包主区 → 先取上来（hotbar_v2 §2） */
    public String moveItem(Snapshot s) {
        return state == State.AIM ? Fetch.need(s, item) : null;
    }

    /** 每 tick 一次；返回这一 tick 交没交意图 */
    public boolean tick(Snapshot s, IntentOwner run, IntentSink out, PlaceProbe probe) {
        long now = s.tick;
        if (state == State.RESTORE) return restore(s, run, out, now);
        if (state != State.AIM) return false;
        int c = probe.cell(gx, gy, gz);
        boolean hasWeb = s.inv.has(item);
        if (!probe.placeAllowed()) {
            finish(now, false, "noPermission");
            return restore(s, run, out, now);
        }
        boolean[] press = {false};
        Vec3 face = c == PlaceProbe.EMPTY ? probe.face(gx, gy, gz, s.self.eye) : null;
        // backoff_audit_1207 §6.7 a16
        PlaceAtom.View v = new PlaceAtom.View(c != PlaceProbe.EMPTY, hasWeb, false, AtomFailMemory.sig(probe.cell(gx, gy - 1, gz), face == null ? 0 : 1));
        boolean held = ItemIds.COBWEB.equals(item) ? ItemIds.COBWEB.equals(selected(s)) : s.inv.slotOf(item) == s.inv.selected;
        atom.tick(v, (int) now, () -> {
            if (!held || face == null || now - lastClick < clickGap || !probe.placesNow(gx, gy, gz)) return false;
            lastClick = now;
            clicked = press[0] = true;
            return true;
        });
        AtomResult r = atom.result();
        if (r != null) {
            // 目标格一上来就是网（别人放的 / 自己上次放的）也算达成
            boolean ok = r.done() || c == (ItemIds.COBWEB.equals(item) ? PlaceProbe.WEB : PlaceProbe.BLOCKED);
            finish(now, ok, ok ? "placed" : r.toString());
            return restore(s, run, out, now);
        }
        if (!clicked && now - startAt > aimPatience) {
            atom.fail("notAimed", (int) now);
            finish(now, false, face == null ? "noFace" : "notAimed");
            return restore(s, run, out, now);
        }
        if (Fetch.need(s, item) != null) return false;
        Vec3 look = face != null ? face : new Vec3(gx + 0.5, gy, gz + 0.5);
        Intent it = Intent.of(run).put(Channel.HOTBAR, item).put(Channel.LOOK, Aim.steady(look)).put(Channel.MOUSE_L, Button.RELEASE)
                .put(Channel.MOUSE_R, press[0] ? Button.CLICK : Button.RELEASE);
        double hd = Math.hypot(gx + 0.5 - s.self.pos.x(), gz + 0.5 - s.self.pos.z());
        if (face == null && approach && hd > stop && s.self.onGround) it.put(Channel.MOVE_PLANAR, new Move(1, 0)).put(Channel.SPRINT, Boolean.FALSE);
        else it.put(Channel.MOVE_PLANAR, Move.NONE).put(Channel.SPRINT, Boolean.FALSE);
        out.submit(it);
        return true;
    }

    private void finish(long now, boolean ok, String reason) {
        placed = ok;
        why = reason;
        state = State.RESTORE;
        endAt = now;
    }

    /** 切回开始时选着的那一格（本来就是网那一格、或已经切回去了就结束） */
    private boolean restore(Snapshot s, IntentOwner run, IntentSink out, long now) {
        if (home < 0 || s.inv.selected == home || now - endAt >= RESTORE || ItemIds.COBWEB.equals(item) && ItemIds.COBWEB.equals(home < 9 ? s.inv.hotbarItems[home] : null)) {
            state = placed ? State.DONE : State.FAILED;
            return false;
        }
        out.submit(Intent.of(run).put(Channel.HOTBAR, new HotbarSlot(home)).put(Channel.MOUSE_R, Button.RELEASE));
        return true;
    }

    /** 回到空闲（下一次 start 之前） */
    public void reset() {
        state = State.IDLE;
        pending = java.util.List.of();
        atom = null;
    }

    static String selected(Snapshot s) {
        int k = s.inv.selected;
        return k >= 0 && k < 9 ? s.inv.hotbarItems[k] : null;
    }

    /** 抽水反制（WebDrain）：切空桶瞄准水源，click=true 时同捆右键收水；无空桶返回 false */
    static boolean drain(Snapshot s, IntentOwner run, Vec3 water, boolean click, IntentSink out) {
        int slot = s.inv.slotOf(ItemIds.BUCKET);
        if (slot < 0) return false;
        boolean fire = click && s.inv.selected == slot;
        Intent it = Intent.of(run)
                .put(Channel.HOTBAR, new HotbarSlot(slot))
                .put(Channel.LOOK, Aim.steady(water));
        if (fire) it.put(Channel.MOUSE_R, Button.CLICK);
        out.submit(it);
        return fire;
    }

    static boolean canDrain(Snapshot s) {
        return s.inv.slotOf(ItemIds.BUCKET) >= 0;
    }
}
