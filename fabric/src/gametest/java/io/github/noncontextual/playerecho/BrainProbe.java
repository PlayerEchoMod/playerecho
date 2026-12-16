package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.UnitFixtures;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.brain.Brain;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.SkillClaims;
import io.github.noncontextual.playerecho.brain.SkillClaims.Resource;
import io.github.noncontextual.playerecho.brain.SkillGates;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.CommandParams;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.SituationTags;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.TargetFacts;
import io.github.noncontextual.playerecho.brain.skill.Continuation;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.level.ServerPlayer;

/**
 * GameTest 观察兵脑状态的唯一入口（v3_contracts §1.8）：断言写「兵该做什么」，状态一律经这里读；内部重构只改这个文件的实现。
 * <p>
 * 类型化读法按 C0 的现状实现：快照字段（需要、交战目标事实、命令参数、情境位）、门与持有表（SkillGates / SkillClaims）、大脑的挂载与上一 tick 授予。
 * 还表达不了的读法走 {@link #legacy}：从兵出发的点路径反射读，过渡期专用，M7 前清零；测试里不再自己 getDeclaredField，反射只在这一个文件。
 * <p>
 * 点路径：段 = 字段名或无参方法名加 ()，私有成员照读（沿父类找）；"brain" 作首段 = BrainSystem 里这名兵的大脑。
 * 中途遇到 null 抛 NullPointerException（同改前直接读的行为）。
 */
public final class BrainProbe {
    private final BotUnit unit;

    private BrainProbe(BotUnit unit) {
        this.unit = unit;
    }

    /** 这名假人对应的兵；不是兵抛 IllegalStateException */
    public static BrainProbe of(ServerPlayer bot) {
        BotUnit u = NullArmy.unitOf(bot);
        if (u == null) throw new IllegalStateException("BrainProbe: " + bot.getName().getString() + " is not a NULL soldier");
        return new BrainProbe(u);
    }

    /** 已拿到兵对象的测试用（同包）；null 抛 NullPointerException，同改前 unit.xxx 的行为 */
    static BrainProbe of(BotUnit unit) {
        return new BrainProbe(Objects.requireNonNull(unit, "BrainProbe: unit"));
    }

    // ---- 类型化读法（契约，§1.8）----

    /** 当前需要；还没建过快照为 null */
    public Need need() {
        Snapshot s = snap();
        return s == null ? null : s.need;
    }

    /**
     * 当前主技能 id：需要层 + 候选集选出的那个（Snapshot.primary，M5-A 起每 tick 都选）；当前需要没有声明候选时退回上一 tick 仲裁授予的第一捆的技能 id
     * （Brain.winner() 去掉 @band）；没决策过或没有授予为 null
     */
    public String primarySkill() {
        Snapshot s = snap();
        if (s != null && s.primary != null) return s.primary;
        Brain b = brain();
        if (b == null) return null;
        String w = b.winner();
        if (w == null || "-".equals(w)) return null;
        int at = w.lastIndexOf('@');
        return at < 0 ? w : w.substring(0, at);
    }

    /** 交战目标事实（Snapshot.targetFacts，C0 由 BotUnit 的零行为适配器填）；还没建过快照为 null */
    public TargetFacts target() {
        Snapshot s = snap();
        return s == null ? null : s.targetFacts;
    }

    /** 情境位集（C0 = Snapshot.needTags，M2 起并入 tags）；还没建过快照为 0 */
    public long tags() {
        Snapshot s = snap();
        return s == null ? 0 : s.needTags;
    }

    /** 情境位 tag 此刻成立；表里没有这个 id 抛 IllegalArgumentException（拼错了不该静默为假） */
    public boolean has(String tag) {
        int i = SituationTags.index(tag);
        if (i < 0) throw new IllegalArgumentException("BrainProbe: unknown situation tag '" + tag + "'");
        return (tags() >>> i & 1L) != 0;
    }

    /** 当前视图里持有资源 r 的技能键（含宿主事实 host），按持有表顺序；没有门（还没建脑）为空集 */
    public Set<String> holders(Resource r) {
        SkillGates g = gates();
        if (g == null) return Set.of();
        SkillClaims.Facts f = facts(g);
        Set<String> out = new LinkedHashSet<>();
        for (SkillClaims.Holds h : SkillClaims.holds())
            if (h.resources().contains(r) && f.is(h.fact())) out.add(h.skill());
        return Collections.unmodifiableSet(out);
    }

    /**
     * 技能 skillId 此刻报的续做规则（Skill.continues，C0 由 ownsCarrier / maintains / commitment 推出）；skillId 可以是技能键（门与持有表用的，
     * 如 lift、slot）或 Skill.id()。这名兵没挂这个技能为 null
     */
    public Continuation continuation(String skillId) {
        Brain b = brain();
        if (b == null) return null;
        List<SkillRun> runs = read(b, "runs");
        List<SkillContext> contexts = read(b, "contexts");
        Skill keyed = keyedSkill(skillId);
        for (int i = 0; i < runs.size(); i++) {
            Skill s = runs.get(i).skill;
            if (matches(s, skillId, keyed)) return s.continues(contexts.get(i));
        }
        return null;
    }

    /** 命令参数（Snapshot.command，C0 由 CommandLayer.Order 适配器填）；还没建过快照为 null */
    public CommandParams command() {
        Snapshot s = snap();
        return s == null ? null : s.command;
    }

    /**
     * 归队（v3_contracts §7，Snapshot.ret = 这名兵的 ReturnCommitment）：需要层开的那一段（active / reason / since）与只自卫承诺（defending）；
     * 还没建过快照为 null
     */
    public io.github.noncontextual.playerecho.brain.core.ReturnCommitment returns() {
        Snapshot s = snap();
        return s == null ? null : s.ret;
    }

    /**
     * 技能 skillId 在跑：持有表里它的占用来源有一个为真，包含 selfblind 条目，或上一 tick 仲裁授予了它的捆
     * （没有占用来源的技能，如近战技法）。skillId 同 {@link #continuation}
     */
    public boolean running(String skillId) {
        SkillGates g = gates();
        if (g != null) {
            SkillClaims.Facts f = facts(g);
            for (SkillClaims.Holds h : SkillClaims.holdsOf(skillId)) if (f.is(h.fact())) return true;
        }
        Brain b = brain();
        if (b == null) return false;
        List<String> grants = read(b, "grants");
        if (grants.contains(skillId)) return true;
        Skill keyed = keyedSkill(skillId);
        return keyed != null && grants.contains(keyed.id());
    }

    /** 推进契约判过几次卡死（SkillGates.stalls，键 = 技能键）；没有门为 0 */
    public long stalls(String skillId) {
        SkillGates g = gates();
        return g == null ? 0 : g.stalls(skillId);
    }

    /** 上次决策里这个输入通道由哪个技能取得。 */
    String channelOwner(Channel channel) {
        return Objects.requireNonNull(brain(), "no brain for " + unit.id).channelOwner(channel);
    }

    // ---- 过渡期反射（M7 前清零）----

    /** 从这名兵出发按点路径读（例 "shadow.mace.lift.state()"、"command.held()"、"brain.runs"），结果转成 type（基本类型按包装类） */
    public <T> T legacy(String path, Class<T> type) {
        Object at;
        String rest;
        if (path.equals("brain") || path.startsWith("brain.")) {
            at = brain();
            if (at == null) throw new NullPointerException("BrainProbe.legacy(" + path + "): no brain registered for " + unit.id);
            rest = path.length() == 5 ? "" : path.substring(6);
        } else {
            at = unit;
            rest = path;
        }
        return cast(path, rest.isEmpty() ? at : walk(at, rest, path), type);
    }

    /**
     * 测试已经拿在手里的内部对象（多半是 legacy 读出来的）再往下读；from 是 Class 时首段按它的静态成员读。
     * 只给辅助方法里拿不到兵的地方用，能从兵出发的一律用 {@link #legacy}
     */
    public static <T> T legacyOf(Object from, String path, Class<T> type) {
        Objects.requireNonNull(from, () -> "BrainProbe.legacyOf(" + path + "): from is null");
        return cast(path, walk(from, path, path), type);
    }

    void refuseVolleyRisk() {
        Object volley = legacy("volley", Object.class);
        try {
            field(volley.getClass(), "allyRisk").setDouble(volley, 0);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Cannot set the volley risk fixture", e);
        }
    }

    // ---- 实现 ----

    private Snapshot snap() {
        return unit.shadow == null ? null : unit.shadow.snap;
    }

    private SkillGates gates() {
        return unit.shadow == null ? null : UnitFixtures.gates(unit.shadow);
    }

    /** 记录本次决策申请及获准的手部通道；快照时刻用来区分 LOD 跳过的 tick。 */
    String handDecision() {
        Brain b = brain();
        if (b == null || b.snap() == null) return "no decision";
        List<io.github.noncontextual.playerecho.brain.core.Intent> intents = read(b, "intents");
        var slot = io.github.noncontextual.playerecho.brain.core.Channel.HOTBAR;
        var use = io.github.noncontextual.playerecho.brain.core.Channel.MOUSE_R;
        var asks = new java.util.ArrayList<String>();
        for (var it : intents) {
            if (!it.has(slot) && !it.has(use)) continue;
            String id = it.owner() instanceof SkillRun r ? r.skill.id() : it.owner().getClass().getSimpleName();
            asks.add(id + "(" + it.get(slot) + "," + it.get(use) + ")");
        }
        return "decision=" + b.snap().tick + " asks=" + asks + " slotOwner=" + b.channelOwner(slot) + " useOwner=" + b.channelOwner(use);
    }

    /** 上一 tick 的左键：各技能的 MOUSE_L 申请（+ 授予 / − 被拒）与仲裁输出（同 Brain.mountLine 的 L 段）；没决策过为 "-" */
    public String mouseL() {
        Brain b = brain();
        if (b == null) return "-";
        io.github.noncontextual.playerecho.brain.core.Arbiter a = read(b, "arbiter");
        java.util.List<io.github.noncontextual.playerecho.brain.core.Intent> its = read(b, "intents"), g = a.granted();
        StringBuilder sb = new StringBuilder();
        for (var it : its) if (it.has(io.github.noncontextual.playerecho.brain.core.Channel.MOUSE_L))
            sb.append(g.contains(it) ? '+' : '-').append(it.owner() instanceof io.github.noncontextual.playerecho.brain.skill.SkillRun r ? r.skill.id() : String.valueOf(it.owner()))
                    .append('=').append(it.get(io.github.noncontextual.playerecho.brain.core.Channel.MOUSE_L)).append(' ');
        return sb.append("out=").append(a.get(io.github.noncontextual.playerecho.brain.core.Channel.MOUSE_L)).toString();
    }

    /** 当前目标的快照视图（Snapshot.target()）；还没建过快照或没目标为 null */
    public Snapshot.EnemyView targetView() {
        Snapshot s = snap();
        return s == null ? null : s.target();
    }

    private Brain brain() {
        Map<UUID, Brain> all = staticRead(BrainSystem.class, "BRAINS");
        return all.get(unit.id);
    }

    private static SkillClaims.Facts facts(SkillGates g) {
        return read(g, "facts");
    }

    /** 技能键 → 门登记的技能实例（SkillGates.skills 表）；没有为 null */
    private Skill keyedSkill(String key) {
        SkillGates g = gates();
        if (g == null) return null;
        Map<String, ? extends Skill> skills = read(g, "skills");
        return skills.get(key);
    }

    private static boolean matches(Skill s, String id, Skill keyed) {
        if (keyed != null && (s == keyed || s.underlying() == keyed.underlying())) return true;
        return id.equals(s.id()) || id.equals(s.underlying().id());
    }

    @SuppressWarnings("unchecked")
    private static <T> T read(Object target, String field) {
        return (T) get(target, field(target.getClass(), field));
    }

    @SuppressWarnings("unchecked")
    private static <T> T staticRead(Class<?> owner, String field) {
        return (T) get(null, field(owner, field));
    }

    private static Object walk(Object from, String rest, String path) {
        Object at = from;
        String done = from instanceof Class<?> c ? c.getSimpleName() : "";
        boolean statics = from instanceof Class<?>;
        for (String seg : rest.split("\\.")) {
            if (at == null) throw new NullPointerException("BrainProbe(" + path + "): '" + done + "' is null");
            Class<?> owner = statics ? (Class<?>) at : at.getClass();
            Object self = statics ? null : at;
            if (seg.endsWith("()")) {
                Method m = method(owner, seg.substring(0, seg.length() - 2));
                try {
                    at = m.invoke(self);
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                } catch (InvocationTargetException e) {
                    throw rethrow(e);
                }
            } else at = get(self, field(owner, seg));
            statics = false;
            done = done.isEmpty() ? seg : done + "." + seg;
        }
        return at;
    }

    private static final Map<String, AccessibleObject> MEMBERS = new ConcurrentHashMap<>();

    /** 沿父类找声明字段（私有照读）；找不到抛 IllegalStateException 带路径，方便重构后改这里的别名 */
    private static Field field(Class<?> owner, String name) {
        return (Field) MEMBERS.computeIfAbsent(owner.getName() + "#" + name, k -> {
            for (Class<?> c = owner; c != null; c = c.getSuperclass())
                for (Field f : c.getDeclaredFields())
                    if (f.getName().equals(name)) return open(f);
            throw new IllegalStateException("BrainProbe: no field '" + name + "' on " + owner.getName());
        });
    }

    /** 沿父类与接口找方法（私有、包内、接口默认方法照调） */
    private static Method method(Class<?> owner, String name, Class<?>... params) {
        return (Method) MEMBERS.computeIfAbsent(owner.getName() + "#" + name + "(" + params.length + ")", k -> {
            for (Class<?> c = owner; c != null; c = c.getSuperclass()) {
                try {
                    return open(c.getDeclaredMethod(name, params));
                } catch (NoSuchMethodException ignored) {
                }
            }
            try {
                return open(owner.getMethod(name, params));
            } catch (NoSuchMethodException e) {
                throw new IllegalStateException("BrainProbe: no method '" + name + "' with " + params.length + " parameters on " + owner.getName());
            }
        });
    }

    private static <A extends AccessibleObject> A open(A m) {
        m.trySetAccessible();
        return m;
    }

    private static Object get(Object self, Field f) {
        try {
            return f.get(self);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private static RuntimeException rethrow(InvocationTargetException e) {
        Throwable c = e.getCause();
        if (c instanceof RuntimeException r) return r;
        if (c instanceof Error err) throw err;
        return new IllegalStateException(c);
    }

    private static final Map<Class<?>, Class<?>> BOXES = Map.of(boolean.class, Boolean.class, int.class, Integer.class, long.class, Long.class,
            double.class, Double.class, float.class, Float.class, short.class, Short.class, byte.class, Byte.class, char.class, Character.class);

    @SuppressWarnings("unchecked")
    private static <T> T cast(String path, Object value, Class<T> type) {
        Class<?> box = type.isPrimitive() ? BOXES.get(type) : type;
        if (value != null && !box.isInstance(value))
            throw new ClassCastException("BrainProbe(" + path + "): " + value.getClass().getName() + " is not " + type.getName());
        return (T) value;
    }
}
