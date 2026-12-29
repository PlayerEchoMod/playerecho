package io.github.noncontextual.playerecho.brain.core;

import java.util.EnumMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * 一捆申请：同一 tick 必须一起生效的若干 (通道, 值)，仲裁时整捆拿或整捆不拿（§5.3）。
 * 值的类型：MOVE_PLANAR = Move；JUMP / SPRINT / SNEAK = Boolean；MOUSE_L / MOUSE_R = Button；
 * HOTBAR = 物品选择器字符串或 "F"；LOOK = 视角目标（由输入层解释）。
 */
public final class Intent {
    private final EnumMap<Channel, Object> values = new EnumMap<>(Channel.class);
    private final IntentOwner owner;
    private Band band;
    private int subPriority;
    private Predicate<Aim> sharedAim;

    public Intent acceptsAim(Predicate<Aim> compatible) {
        sharedAim = compatible;
        return this;
    }

    boolean accepts(Aim winner) {
        return sharedAim != null && sharedAim.test(winner);
    }
    /** 仲裁器自己补的申请（lookahead 松右键），被拒时不回调 owner */
    boolean synthetic;
    boolean keepsSelection;

    public Intent keepSelection() {
        keepsSelection = true;
        return this;
    }
    /** Arbiter.carry */
    boolean carried;
    /** The host must recheck hands and the interaction ray before this idle HOLD. */
    public boolean passiveShield;
    /** Owner-authorized charge or release for the projectile weapon in the selected slot or the off hand. */
    public String chargedItem;
    public boolean chargedOffhand;
    /**
     * 左键只挥空（仪式 v2 的左键动作，ceremony_v2 实现 2）：输入层执行这一下时再看准星，准星下是实体或方块就不点（绝不打到人、不开挖），
     * 手上是穿刺武器（刺击不看准星）也不点
     */
    public boolean airSwing;
    /** 仪态车道（CeremonyPosture）交的：主手钉住（Arbiter.pin）对它不起作用，快捷栏持有也让它（stance_v3 §4） */
    public boolean posture;
    /** 右键的本意就是开准星下这个方块（补给盒 OPEN、开门）：输入层的容器守卫不替它按潜行（first_principles_1104 S2-3） */
    public boolean openBlock;

    /** 保命换手（图腾选格、F 换进副手、防锤主手图腾）：快捷栏持有挡不住它（Arbiter.HOTBAR_HOLD） */
    public boolean urgentHand;

    /** 被拒的原因（Arbiter 写，诊断用）：shield 盾未举满、hotbar 快捷栏被持有、busy 通道已被更高的捆占用 */
    public String denyReason;

    /** COMPOSE1227 */
    public boolean deniedUse() {
        return denyReason != null || !has(Channel.MOUSE_R);
    }

    /** 仲裁器合成的松盾（出手 T−1，§5.5）；探针用 */
    public boolean isSynthetic() {
        return synthetic;
    }
    /** 举盾：举起后至少按住 Arbiter.SHIELD_DELAY tick（盾 blockDelay），期间低于 ESCAPE 的显式松右键不生效（AC-Q4-2） */
    public boolean minHold;
    /** minHold 的举盾至少按住几 tick，≤ Arbiter.SHIELD_HOLD_MAX */
    public int holdTicks = Arbiter.SHIELD_HOLD;
    /** 放下的盾至少放下 Arbiter.MIN_DOWN tick 才重举（常态 / 自保举盾，AC-Q4-2）：盾放下后马上又举就是点按右键 */
    public boolean noTap;
    /**
     * 计划内的离地（end_campaign §2.0）：下高处、跳坑、鞘翅 / 风弹飞行段等本来就要离地的移动键带上计划落点或飞行段，
     * 输入层的后果检查改为核对推演落点与它相符；没带的按普通移动检查
     */
    public enum Motor {
        DESCENT, CHECKED_DROP, IMPACT_JUMP, COMBAT, WALK_OFF, FLIGHT_CONTROL,
        ESCAPE_COURSE, ESCAPE_BOOST, ORBIT_COURSE, ORBIT_BOOST
    }

    private Motor motor;

    public Intent motor(Motor motor) {
        this.motor = motor;
        return this;
    }

    public Motor motor() { return motor; }

    private MoveGuard.Plan plan;

    private Intent(IntentOwner owner) {
        this.owner = Objects.requireNonNull(owner);
        this.band = owner.band();
        this.subPriority = owner.subPriority();
    }

    public static Intent of(IntentOwner owner) {
        return new Intent(owner);
    }

    public Intent put(Channel channel, Object value) {
        values.put(channel, Objects.requireNonNull(value));
        return this;
    }

    /** PEARL1226 */
    public Intent select(int slot) {
        return put(Channel.HOTBAR, new HotbarSlot(slot));
    }

    public Intent hotbar(Object selection) {
        return selection == null ? this : put(Channel.HOTBAR, selection);
    }

    private record Use(long tick, int slot, int used, Predicate<Snapshot> worth) {}
    private Use use;

    public Intent keepUsing(Snapshot s, Predicate<Snapshot> worth) {
        int slot = get(Channel.HOTBAR) instanceof HotbarSlot h ? h.slot() : s.inv.selected;
        use = new Use(s.tick, slot, s.self.useTicks, worth);
        return put(Channel.MOUSE_R, Button.HOLD);
    }

    public static void continueUse(Snapshot s, List<Intent> granted, List<Intent> next) {
        if (!s.self.activeConsumable || s.self.ate != null || s.self.useLeft <= 0 || s.mainHeld()) return;
        for (Intent it : next) if (it.has(Channel.HOTBAR) || it.has(Channel.MOUSE_L) || it.has(Channel.MOUSE_R)) return;
        for (Intent it : granted) {
            Use u = it.use;
            if (u != null && it.get(Channel.MOUSE_R) == Button.HOLD && s.tick == u.tick + 1
                    && s.inv.selected == u.slot && s.self.useTicks == u.used + 1 && u.worth.test(s)) {
                next.add(of(it.owner).band(Band.BASELINE).keepUsing(s, u.worth));
                return;
            }
        }
    }

    public Intent plan(MoveGuard.Plan plan) {
        this.plan = plan;
        return this;
    }

    public MoveGuard.Plan plan() {
        return plan;
    }

    public Intent band(Band band) {
        this.band = Objects.requireNonNull(band);
        return this;
    }

    public Intent subPriority(int subPriority) {
        this.subPriority = subPriority;
        return this;
    }

    public IntentOwner owner() {
        return owner;
    }

    public Band band() {
        return band;
    }

    public int subPriority() {
        return subPriority;
    }

    public Set<Channel> channels() {
        return values.keySet();
    }

    /** 去掉一个通道（主手钉住时把别的技能的换格摘掉，其余照交） */
    public Intent without(Channel channel) {
        values.remove(channel);
        return this;
    }

    public boolean has(Channel channel) {
        return values.containsKey(channel);
    }

    public Object get(Channel channel) {
        return values.get(channel);
    }

    @Override
    public String toString() {
        return "Intent" + values + "@" + band + "/" + subPriority;
    }
}
