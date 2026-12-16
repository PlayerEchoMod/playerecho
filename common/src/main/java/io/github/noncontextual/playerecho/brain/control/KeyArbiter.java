package io.github.noncontextual.playerecho.brain.control;

/**
 * 执行仲裁（O11 M5，docs/design/movement_fit_o11.md §2.7 11-20 复审修订）：跳 / 疾跑 / 潜行三个键各只由这里定；
 * 移动向量、视角、快捷栏、右键在 {@link ChannelArbiter}（同一套提议 / 约束，另按认领排序）。
 * <ul>
 * <li>提议 {@link #propose} / {@link #proposeJump}：步态 / 跟路（M6）、按认领系统已裁定的技能意图（InputWriter）。不带整数优先级：
 * 认领在 InputWriter 写键之前已由技能认领系统裁定，同一 tick 里后到的提议覆盖先到的（= 改前「最后一次赋值算数」）。</li>
 * <li>约束 {@link #require}：安全模块（让位、跳坑作废、菜单防误开、龙息蹲守、换气、垫柱前站稳……）只交 MUST / MUST_NOT，不按键；
 * MUST_NOT 压过 MUST，二者都压过提议。输入层 apply 里的 LedgeGuard / InputGuard / 换气反射是同一层约束，在 BotInput 的结算段里施加。</li>
 * <li>带方向的跳（走 Walk.walk 的都带：上一级、撞墙就跳、步态跳）着地时过起跳闸 {@link #gate}：宿主按这一 tick 的键做原版运动模拟
 * （M6 JumpSim，三档速度都落在这一步要去的格上才跳；取代 11-20 的朝向 15° / 横向速度 0.05 角度条件）。原版 LivingEntity.jump 疾跑时沿 yaw
 * 加 0.2 格 / tick，朝向没对上就起跳会把兵甩出窄地侧面（fix/d1-exec，ac_d1_stair3）。不带方向的跳（爬梯、游泳、岩浆、鞘翅、技能按的跳）不过闸。</li>
 * </ul>
 * 纯计算，不读写 Minecraft（宿主 BotInput 每 tick 调）
 */
public final class KeyArbiter {
    public enum Key { JUMP, SPRINT, SNEAK }

    public enum Need { MUST, MUST_NOT }

    /** 撞着墙、沿跳的方向还在走（> 这个值，格 / tick）= 贴着侧墙擦过去，不是被挡住，不跳。AI 助手 11-20 初值，待 O11 拟合 */
    public static final double SCRAPE = 0.03;
    /** 对齐闸至多连着拦几 tick（朝向被别的技能占着、贴墙滑时不在台阶前卡死）。AI 助手 11-20 初值，待 O11 拟合 */
    public static final int WAIT = 8;

    private final boolean[] proposed = new boolean[3], must = new boolean[3], mustNot = new boolean[3], released = new boolean[3];
    private final String[] by = new String[3];
    private boolean directed;
    /** 跳要去的点相对脚的向量（未单位化）；ry = NaN 不知道高差 */
    private double dx, dz, dy = Double.NaN;
    private int held;
    public KeyArbiter() {
        clear();
    }

    /** 每 tick 开头（BotInput.release）：没有提议、没有约束 */
    public void clear() {
        for (int i = 0; i < 3; i++) {
            proposed[i] = must[i] = mustNot[i] = released[i] = false;
            by[i] = null;
        }
        directed = false;
    }

    /** 宿主回填 / 撤回到某一帧（BotInput.restore / backfill / 清空）：提议照那一帧，约束清掉（那一帧之后的写入整体撤回），跳不带方向 */
    public void load(boolean jump, boolean sprint, boolean sneak) {
        clear();
        proposed[Key.JUMP.ordinal()] = jump;
        proposed[Key.SPRINT.ordinal()] = sprint;
        proposed[Key.SNEAK.ordinal()] = sneak;
    }

    /** 提议按 / 松一个键（后到的覆盖先到的） */
    public void propose(Key k, String source, boolean press) {
        int i = k.ordinal();
        proposed[i] = press;
        by[i] = source;
        if (k == Key.JUMP) directed = false;
    }

    /** 带方向的跳（方向 = 走向的点相对脚，不必是单位向量）：着地时过起跳闸 */
    public void proposeJump(String source, double dirX, double dirZ) {
        proposeJump(source, dirX, Double.NaN, dirZ);
    }

    /** 带方向、带高差的跳（(dirX, dirY, dirZ) = 这一步要去的点相对脚；dirY NaN = 不知道） */
    public void proposeJump(String source, double dirX, double dirY, double dirZ) {
        propose(Key.JUMP, source, true);
        directed = Math.hypot(dirX, dirZ) > 1e-6;
        if (directed) {
            dx = dirX;
            dz = dirZ;
            dy = dirY;
        }
    }

    /** 安全约束：这一 tick 这个键必须按 / 必须不按 */
    public void require(Key k, Need n, String source) {
        int i = k.ordinal();
        if (n == Need.MUST) must[i] = true;
        else mustNot[i] = true;
        by[i] = source;
    }

    /**
     * 仪态的「禁止主动跳 / 潜行」（Ceremony Jump.OFF / Crouch.OFF）：在结算段末尾生效（{@link #settle}），压过结算段里后加的键
     * （换气反射、水下上浮、后果检查）；不改 {@link #on} 的结果。宿主（BotInput 结算段）每次结算都读仪态后给一次（off = false 撤掉上一次的），由这里定
     */
    public void release(Key k, boolean off) {
        released[k.ordinal()] = off;
    }

    /** 结算段末尾：value = 结算段到此为止的键，仪态 release 了就松开 */
    public boolean settle(Key k, boolean value) {
        return value && !released[k.ordinal()];
    }

    /** 这一 tick 的结果：MUST_NOT > MUST > 提议 */
    public boolean on(Key k) {
        int i = k.ordinal();
        return !mustNot[i] && (must[i] || proposed[i]);
    }

    /** 本 tick 生效的跳带方向（宿主撤回重写时把方向带回去，BotInput.restore） */
    public boolean directed() {
        return directed && proposed[Key.JUMP.ordinal()];
    }

    public double dirX() {
        return dx;
    }

    public double dirZ() {
        return dz;
    }

    /** 起跳模拟的结论：落在要去的格上 / 落点偏了但不掉下去（偏出走向、挂边、落在身后）/ 会掉下路、摔伤或掉进虚空 */
    public static final int OK = 0, SOFT = 1, HARD = 2;

    /** 起跳模拟（宿主给：按这一 tick 的键与身体推演，(rx, ry, rz) = 要去的点相对脚），返回 OK / SOFT / HARD */
    public interface Check {
        int verdict(double rx, double ry, double rz);
    }

    public String by(Key k) {
        return by[k.ordinal()];
    }

    /**
     * 本 tick 的跳按不按（输入层 apply 时调一次）：带方向、着地的跳要过起跳模拟 check（只在这时才调，模拟有开销），撞墙时还要不是贴墙擦过；
     * 拦了记一 tick，连着 WAIT tick 后放行——只放 SOFT（朝向被别的技能占着时不在台阶前卡死）；HARD（会掉下路 / 摔伤）一直不跳。vx, vz = 当前水平速度
     */
    public boolean gate(boolean jump, boolean onGround, double vx, double vz, boolean collided, Check check) {
        if (!jump || !directed || !onGround) {
            held = 0;
            return jump;
        }
        double len = Math.hypot(dx, dz);
        int v = collided && (vx * dx + vz * dz) / len > SCRAPE ? SOFT : check == null ? OK : check.verdict(dx, dy, dz);
        if (v == OK || v == SOFT && held >= WAIT) {
            held = 0;
            return true;
        }
        held++;
        return false;
    }
}
