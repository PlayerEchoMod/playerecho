package io.github.noncontextual.playerecho.brain.control;

/**
 * 执行仲裁的其余通道（O11 M5，docs/design/movement_fit_o11.md §2.7 11-20 复审修订「仲裁整帧输入，按通道认领」）：
 * 移动向量（前后 / 左右）、视角目标、快捷栏（数字键选格 / F）、右键按住。跳 / 疾跑 / 潜行在 {@link KeyArbiter}。
 * <ul>
 * <li>提议 {@code propose*}：带提议方名字和认领 {@link Claim}（技能认领系统已裁定的身体所有者，InputWriter 按 granted 的 Intent 给）。
 * 两个提议都带认领时，认领排在前面的那个留下（优先级只来自认领系统的比较，不另设整数优先级）；否则后到的覆盖先到的
 * （旧代码段在认领之前跑、不带认领，= 改前「最后一次赋值算数」）。</li>
 * <li>约束 {@link #require}：安全模块只交 MUST / MUST_NOT，压过提议，不管先后。MOVE_FORWARD 的 MUST_NOT = 不按 W（S 照按），
 * MOVE 的 MUST_NOT = 移动键全松；USE 的 MUST = 按住右键；LOOK / HOTBAR / USE 的 MUST_NOT = 不转头 / 不选格不按 F / 松右键。</li>
 * <li>{@link #load} = 宿主撤回到某一帧（BotInput.restore / backfill），值照那一帧，认领与约束清掉。视角的转动模型（AimModel）在仲裁之后由宿主套上（{@link #turned}）。</li>
 * </ul>
 * 纯计算，不读写 Minecraft；宿主 BotInput 每次改动后把结果抄回自己的帧字段，输入层每 tick 按这一帧施加一次
 */
public final class ChannelArbiter {
    public enum Ch { MOVE, MOVE_FORWARD, LOOK, HOTBAR, USE }

    /** 认领：身体此刻归谁（技能认领系统的捆）。outranks = 认领系统的排序里排在 other 前面 */
    public interface Claim {
        boolean outranks(Claim other);
    }

    private static final int N = Ch.values().length;

    private int forward, strafe;
    private boolean look;
    private float yaw, pitch;
    private int select = -1;
    private boolean swap;
    private boolean use;
    private boolean itemGesture;
    private final Claim[] claim = new Claim[N];
    private final String[] by = new String[N];
    /** 本 tick 被拒的提议：「提议方<留下的一方」（诊断，WieldLog） */
    private final String[] refused = new String[N];
    private final boolean[] must = new boolean[N], mustNot = new boolean[N];

    public ChannelArbiter() {
        clear();
    }

    /** 每 tick 开头（BotInput.release）：键全松、不转头、不选格，没有认领、没有约束；朝向值留着（不转头时不读） */
    public void clear() {
        load(0, 0, false, yaw, pitch, -1, false, false);
    }

    /** 撤回 / 回填到某一帧：值照那一帧，认领与约束清掉 */
    public void load(int forward, int strafe, boolean look, float yaw, float pitch, int select, boolean swap, boolean use) {
        itemGesture = false;
        sync(forward, strafe, look, yaw, pitch, select, swap, use);
        for (int i = 0; i < N; i++) {
            claim[i] = null;
            by[i] = refused[i] = null;
            must[i] = mustNot[i] = false;
        }
    }

    /**
     * 宿主的帧字段被直接改过（测试台直接写键、输入层结算段）：值照字段，认领与约束不动。宿主每次提议 / 约束前调，
     * 保证「最后一次赋值算数」对没经仲裁的写入也成立
     */
    public void sync(int forward, int strafe, boolean look, float yaw, float pitch, int select, boolean swap, boolean use) {
        this.forward = forward;
        this.strafe = strafe;
        this.look = look;
        this.yaw = yaw;
        this.pitch = pitch;
        this.select = select;
        this.swap = swap;
        this.use = use;
    }

    /** c 这一通道收不收 claim 的提议：已有的提议带着排在它前面的认领就不收 */
    private boolean admit(Ch c, Claim cl, String source) {
        int i = c.ordinal();
        if (claim[i] != null && cl != null && claim[i] != cl && claim[i].outranks(cl)) {
            refused[i] = source + "<" + by[i];
            return false;
        }
        claim[i] = cl;
        by[i] = source;
        return true;
    }

    /** 移动向量（forward / strafe ∈ −1..1）；返回收下了 */
    public boolean proposeMove(Claim cl, String source, int forward, int strafe) {
        if (!admit(Ch.MOVE, cl, source)) return false;
        this.forward = forward;
        this.strafe = strafe;
        return true;
    }

    /** 视角目标（转动模型之前的朝向）；look = false 撤掉转头 */
    public boolean proposeLook(Claim cl, String source, boolean look, float yaw, float pitch) {
        if (!admit(Ch.LOOK, cl, source)) return false;
        this.look = look;
        this.yaw = yaw;
        this.pitch = pitch;
        return true;
    }

    /** 数字键选格（−1 = 不选） */
    public boolean proposeSelect(Claim cl, String source, int slot) {
        if (!admit(Ch.HOTBAR, cl, source)) return false;
        select = slot;
        return true;
    }

    /** F（主副手互换） */
    public boolean proposeSwap(Claim cl, String source, boolean swap) {
        if (!admit(Ch.HOTBAR, cl, source)) return false;
        this.swap = swap;
        return true;
    }

    /** 右键按住 / 松开 */
    public boolean proposeUse(Claim cl, String source, boolean held) {
        if (!admit(Ch.USE, cl, source)) return false;
        use = held;
        return true;
    }

    /** 安全约束：这一 tick 必须 / 必须不 */
    public void require(Ch c, KeyArbiter.Need n, String source) {
        if (n == KeyArbiter.Need.MUST && c != Ch.MOVE_FORWARD && c != Ch.USE) throw new IllegalArgumentException("MUST " + c);
        int i = c.ordinal();
        if (n == KeyArbiter.Need.MUST) must[i] = true;
        else mustNot[i] = true;
        by[i] = source;
    }

    /** 视角的转动模型（AimModel）在仲裁之后算出的本 tick 实际朝向：只换值，认领不变 */
    public void turned(float yaw, float pitch) {
        this.yaw = yaw;
        this.pitch = pitch;
    }

    private boolean blocked(Ch c) {
        return mustNot[c.ordinal()];
    }

    /** O11 M5: a one-shot item gesture may use only hands left free by the resolved frame. */
    public boolean claimItemGesture(String source, int selectedBeforeKeys) {
        if (itemGesture || blocked(Ch.HOTBAR) || blocked(Ch.USE) || use() || swap
                || select >= 0 && select != selectedBeforeKeys) return false;
        itemGesture = true;
        by[Ch.HOTBAR.ordinal()] = source;
        by[Ch.USE.ordinal()] = source;
        return true;
    }

    // ---- 这一 tick 的结果：MUST_NOT > MUST > 提议

    public int forward() {
        if (blocked(Ch.MOVE)) return 0;
        int f = forward;
        if (must[Ch.MOVE_FORWARD.ordinal()]) f = 1;
        if (blocked(Ch.MOVE_FORWARD) && f > 0) f = 0;
        return f;
    }

    public int strafe() {
        return blocked(Ch.MOVE) ? 0 : strafe;
    }

    public boolean look() {
        return look && !blocked(Ch.LOOK);
    }

    public float yaw() {
        return yaw;
    }

    public float pitch() {
        return pitch;
    }

    public int select() {
        return blocked(Ch.HOTBAR) ? -1 : select;
    }

    public boolean swap() {
        return swap && !blocked(Ch.HOTBAR);
    }

    public boolean use() {
        return !blocked(Ch.USE) && (must[Ch.USE.ordinal()] || use);
    }

    /** 这一通道最后一次收下的提议方 / 约束方（诊断） */
    public String by(Ch c) {
        return by[c.ordinal()];
    }
    public String refused(Ch c) { return refused[c.ordinal()]; }
}
