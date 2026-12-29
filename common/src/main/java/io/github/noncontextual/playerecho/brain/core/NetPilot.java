package io.github.noncontextual.playerecho.brain.core;

/**
 * 鞘翅兜底的驾驶（design/elytra_net_pilot.md）：一次兜底只认一个定下来的落点，按几段走——
 * CLEAR（头顶有遮挡：定一次往外飞出去的方向，平着飞、不改）→ CLIMB（斜着拉升、放烟花，到落点上方 ABOVE 格）→ CRUISE（朝落点平飞）
 * → APPROACH（按滑翔推演挑俯仰，落点进了「这样飞会落在哪」的范围才进）→ 着地；进场对不上（飞过头 / 太高太近）就 GO_AROUND：
 * 照当前航向直飞出去一段、不转，再重新定落点回来。
 * 硬要求（作者 11-14「无论如何都不要让我看到鞘翅原地转圈圈」「好歹斜着拉升拉起来再找降落点」）：不在转弯半径以内追一个点；
 * 每段有时限，整次有总时限、复飞次数和累计转角的上限，超了进 fallback（宿主改落起飞点 / 任何能站的地方，复飞关掉）。
 * fallback 是终局、不再重新上弦：飞过头不回头（照航向最陡地安全滑下去，宿主碰到任何能站的顶面都算落地）；进 fallback FINAL tick 后航向冻住。
 * 冻住时前面下面是虚空、身上还有烟花：一次兜底只一次，朝定下的落点（fallback 定的起飞点 / 地面）转过去，带烟花保持高度飞回去、按推演进场落（作者 11-15）。
 * 转圈的上限是不变量不是某一段的规则：速度方向带符号累计转角到 HARD_TURN 以后，任何让它继续往同一边转的航向都改成从另一边转过去（累计转角往回走），
 * 所以净绕的圈数有上限（宿主的守候、背龙也记进来）；来回穿过落点的 8 字不算原地绕，每一趟都是一次落地机会。
 * 输入是自己的位置、速度、朝向和宿主给的方块量（落点由宿主按看得见的定），输出是看的方向和要不要放烟花
 */
public final class NetPilot {
    public enum Phase { CLEAR, CLIMB, CRUISE, APPROACH, GO_AROUND }

    /** 宿主看得见的两样：头顶这一列近处第一块方块的底面高度（没有为 +∞）；从这里平着往哪个方向飞出去最快头顶是空的（找不到为 NaN） */
    public interface Sky {
        double cover(Vec3 body);
        double exit(Vec3 body, double preferYaw);
        default boolean overhead(Vec3 body) { return Double.isFinite(cover(body)); }
        /** 只在冻住、还没回过头的兵身上问（宿主每次都要扫方块）：沿 yaw 往前、连同脚下，滑得到的那一片里一块方块 / 液体都没有 */
        default boolean voidAhead(Vec3 body, double yaw) { return false; }
        /** 身上还有几发烟花；宿主不报为 0（不回头） */
        default int fireworks() { return 0; }
    }

    /** recommit：复飞那一段飞完了，宿主重新定落点（不要刚放弃的那个） */
    public record Steer(double yaw, double pitch, boolean rocket, Phase phase, boolean recommit) {}

    /** 各段时限（tick，按 Phase 序）；CRUISE 超时、APPROACH 超时进复飞 */
    static final int[] BUDGET = {60, 80, 140, 90, 60};
    /** 整次兜底的总时限（tick）、复飞上限、累计转角上限（度，按速度方向带符号累计）：超了进 fallback */
    public static final int GLOBAL = 200, MAX_GO = 2;
    public static final double TURN_CAP = 540;
    /** 累计转角的硬上限（度）：fallback 之后最多再往同一边转这么多减 TURN_CAP；速度方向跟着视线有几 tick 的滞后，实测落在 2 圈以内 */
    public static final double HARD_TURN = 630;
    /** 进 fallback 之后多久航向冻住（tick）：之后只照当前航向最陡地安全滑下去、不放烟花，碰到能站的就落（整次兜底的最后一道：GLOBAL + FINAL） */
    public static final int FINAL = 160;
    /**
     * 冻住以后前面下面是虚空时回头（作者 11-15「鞘翅飞到最后阶段、下面是虚空时不应该用烟花拉上来吗」）：冻住只滑是必死。
     */
    /** 冻住以后隔多久看一次前面下面（tick，宿主每看一次扫 ≤ 17 列）；回头这一段最多多久（tick） */
    static final int VOID_LOOK = 10, HOME_MAX = 240;
    /** 回头时对准落点之前最多转多少度：落点在转弯圈里永远对不准，转满就不追了（硬上限逼着绕远的那种 ≤ 360° 也装得下） */
    static final double HOME_TURN = 420;
    /** 回头时落点在这么近以内（格）不为保持高度放烟花（推着冲进进场）：只为往外拉升、或者已经低于那一层 */
    static final double ROCKET_CLEAR = 40;
    /** 巡航高出落点（格）；CLIMB 按「再升 6 tick」预计到这个高度就收 */
    static final double ABOVE = 4;
    /** 转弯塞不下（落点在 EXTEND × 转弯半径以内、又偏出 60° 以上）就先直飞，不追 */
    static final double EXTEND = 2.2;
    /** 进场前航向得对准到这么多度以内（度）；进场中修正上限、巡航转弯上限 */
    static final double GATE_OFF = 15, APPROACH_TURN = 35, CRUISE_TURN = 60;
    /** 进场时试的俯仰（度，负为抬头）：滑翔的下降角只有 6–12°，压头主要是加速，所以按推演挑而不是按几何角 */
    static final double[] PITCHES = {-25, -15, -8, -3, 0, 5, 12, 20, 30, 40};
    /** 推演着地时竖直速度不低于这个（原版滑翔 vy > −0.5 时摔落距离按 1 算，留一点余量） */
    static final double TOUCH_VY = -0.65;
    static final int HORIZON = 80;
    static final double AIM_TOL = 0.4;

    private Phase phase;
    private long phaseAt, start = Long.MIN_VALUE, fallbackAt = Long.MIN_VALUE;
    private double hold = Double.NaN, turned, lastHeading = Double.NaN, legX, legZ, legLen;
    private int goArounds, clears;
    private boolean fallback;
    /** 到了 HARD_TURN 以后定下的往回转方向（±1），0 = 没在往回转 */
    private double unwind;
    /** 四周都盖着（扇面里找不到能见天的方向，测试盒的屏障顶、下界顶、大洞穴）：不再进 CLEAR，在顶下面飞，高度按头顶限 */
    private boolean roofed;
    /** 这一次兜底钻过遮挡（进过 CLEAR） */
    private boolean wasCovered;
    /** 冻住以后的回头：0 = 没回，1 = 正在回，2 = 回过 / 放弃（一次兜底只一次，不会回第二次） */
    private int home;
    private long homeAt, voidLookAt = Long.MIN_VALUE / 2;
    private double homeTurn0;
    private boolean homeAligned, homeApproach;

    public Phase phase() { return phase; }
    public boolean fallback() { return fallback; }
    public int goArounds() { return goArounds; }
    public double turned() { return turned; }
    /** 冻住以后的回头：0 没回、1 正在回、2 回过 / 放弃 */
    public int home() { return home; }
    /** 航向已经冻住（fallback 用完了 FINAL）或累计转角到了硬上限：宿主别再加别的绕法（守候） */
    public boolean spent(long now) { return frozen(now) || Math.abs(turned) >= HARD_TURN - 180; }

    /**
     * 每个滑翔 tick 记一次速度方向的转角和总时钟，不管这一 tick 是谁定的航向（宿主的守候、背龙不调 tick 也要调这个）：
     * 累计转角和 GLOBAL 是整次兜底的，不是驾驶那几 tick 的
     */
    public void track(long now, Vec3 vel, double lookYaw) {
        if (start == Long.MIN_VALUE) start = now;
        if (lastTrack == now) return;
        lastTrack = now;
        double hv = Math.hypot(vel.x(), vel.z());
        double head = hv > 0.05 ? Ballistics.yawTo(vel.x(), vel.z()) : lookYaw;
        if (!Double.isNaN(lastHeading) && hv > 0.3) turned += Angles.wrap(head - lastHeading);
        lastHeading = head;
    }
    private long lastTrack = Long.MIN_VALUE;

    private boolean frozen(long now) { return fallback && now - fallbackAt > FINAL; }

    /** 宿主连续好几 tick 预测都撞（不在 CLEAR 里）：当作有遮挡，定一个出去的方向 */
    public void obstructed(long now, Vec3 pos, double heading, Sky sky) {
        if (phase == Phase.CLEAR || clears >= 3 || roofed) return;
        clears++;
        clear(now, pos, heading, sky);
    }

    /** 宿主的总时限 / 次数到了以外也可以直接要 fallback（落点丢了又没有别的） */
    public void giveUp() { giveUp(start == Long.MIN_VALUE ? 0 : lastTrack); }
    /** 收翅后实际跌穿落点，沿本次驾驶重开拉升；总时钟、转角、复飞次数与fallback预算不清零。 */
    public void missedLanding(long now) { enter(Phase.CLIMB, now); }
    /** 测试用：这次兜底直接推到 fallback 用完 FINAL（航向冻住）的那一刻 */
    public void expire(long now) {
        if (start == Long.MIN_VALUE) start = now;
        fallback = true;
        fallbackAt = now - FINAL - 1;
    }
    private void giveUp(long now) { if (!fallback) { fallback = true; fallbackAt = now; } }

    /**
     * 巡航的俯仰（度，正 = 低头）：平飞 / 太高时往下 / 太低时往上，每兵一组（习惯 glideStyle，作者 11-15 晚「鞘翅角度比较单调」——录像 2026-11-15T15_18_29 里
     * 普通兵 43 段滑翔的俯仰中位全是 3°，原来写死 3 / 15 / −15）；wander = 平飞时慢慢晃的幅度（AR(1) 的稳态标准差，度）。无参构造 = 原来的固定值
     */
    private final double level, climb, dive, wander;
    private final java.util.Random wobbleRng;
    private double wobble;

    public NetPilot() {
        this(3, 15, 15, 0, 0);
    }

    public NetPilot(double level, double climb, double dive, double wander, long seed) {
        this.level = level;
        this.climb = climb;
        this.dive = dive;
        this.wander = Math.max(0, wander);
        this.wobbleRng = new java.util.Random(seed);
    }

    /** 平飞的俯仰：本兵的平飞角 + 慢晃（每 tick 一步：0.9 的自相关，稳态标准差 = wander） */
    private double levelPitch() {
        if (wander > 0) wobble = 0.9 * wobble + wander * Math.sqrt(1 - 0.81) * wobbleRng.nextGaussian();
        return level + wobble;
    }

    public Steer tick(long now, Vec3 pos, Vec3 vel, double lookYaw, Vec3 site, int boost, Sky sky) {
        track(now, vel, lookYaw);
        double hv = Math.hypot(vel.x(), vel.z());
        double head = hv > 0.05 ? Ballistics.yawTo(vel.x(), vel.z()) : lookYaw;
        Steer s = plan(now, pos, vel, lookYaw, site, boost, sky, hv, head);
        // 转圈上限（不变量）：到了 HARD_TURN 还要往同一边转，就从另一边转过去（绕远、但累计转角往回走；直飞出去在小台子外面就是虚空）；
        // 冻住以后一律直飞、最陡地安全滑下去
        boolean frozen = frozen(now);
        if (frozen) {
            Steer h = home(now, pos, vel, site, boost, sky, hv, head, s);
            if (h == null) return new Steer(head, steepest(hv, vel.y(), site == null ? Double.NaN : pos.y() - site.y(), boost), false, s.phase(), s.recommit());
            // 回头那一转同样受下面的硬上限管（到了 HARD_TURN 从另一边转过去）
            s = h;
        }
        double want = Angles.wrap(s.yaw() - head);
        // 一旦到了上限就定下往回转的方向，直到转到驾驶要的航向（15° 内）才放开：只看「此刻超没超」会在上限两边来回切，左右抵消成直飞出去
        if (Math.abs(turned) >= HARD_TURN && unwind == 0) unwind = -Math.signum(turned);
        if (unwind != 0 && Math.abs(want) < 15) unwind = 0;
        if (unwind != 0 && want != 0 && Math.signum(want) != unwind)
            s = new Steer(head + unwind * Math.min(CRUISE_TURN, 360 - Math.abs(want)), s.pitch(), s.rocket(), s.phase(), s.recommit());
        return s;
    }

    private Steer plan(long now, Vec3 pos, Vec3 vel, double lookYaw, Vec3 site, int boost, Sky sky, double hv, double head) {
        double d = 0, a = 0, b = head;
        if (site != null) {
            double dx = site.x() - pos.x(), dz = site.z() - pos.z();
            d = Math.hypot(dx, dz); a = pos.y() - site.y(); b = Ballistics.yawTo(dx, dz);
        }
        double cover = sky.cover(pos);
        // 头顶的遮挡只在挡着要爬的高度时才要先飞出去；更高的顶只限高度
        boolean needClear = Double.isFinite(cover) && !roofed && (site == null || cover < site.y() + ABOVE + 1.5);
        // 顶在落点之上（落点和自己都在同一片顶下面）才限高；顶在落点之下（台子底下）是要先飞出去的那种
        double above = site == null || !(cover > site.y() + 1.8) ? ABOVE : Math.max(0.5, Math.min(ABOVE, cover - 1.3 - site.y()));
        if (phase == null) {
            enter(Phase.CLIMB, now);
            hold = head;
            if (needClear) clear(now, pos, b, sky);
        }
        if (now - start > GLOBAL || Math.abs(turned) > TURN_CAP || goArounds > MAX_GO) giveUp(now);
        boolean recommit = false;
        // fallback 里各段不再按时限复飞 / 重新上弦：它的时限是 FINAL（冻住航向）
        if (now - phaseAt > BUDGET[phase.ordinal()] && !(fallback && (phase == Phase.CRUISE || phase == Phase.APPROACH))) {
            switch (phase) {
                case CLEAR -> {
                    // 往那边飞出不去：反过来再试一次，再不行就直接拉升
                    clears++;
                    hold = Double.isNaN(hold) ? head : Angles.wrap(hold + 180);
                    phaseAt = now;
                    if (clears > 2) enter(Phase.CLIMB, now);
                }
                case CRUISE, APPROACH -> {
                    if (now <= observeThrough) observeGoAround(now,"phase_timeout",site == null ? Double.NaN : d,
                            site == null ? Double.NaN : a,site == null ? Double.NaN : Math.abs(Angles.wrap(b-head)),null,hv,vel.y(),boost);
                    goAround(now, pos, head, hv);
                }
                case GO_AROUND -> { enter(Phase.CRUISE, now); recommit = true; }
                default -> enter(Phase.CRUISE, now);
            }
        }
        double held = Double.isNaN(hold) ? head : hold;
        if (phase == Phase.CLEAR) {
            // 头顶这一列空了还不算出来（台子上的洞）：往前 1.5 格那一列也得空
            Vec3 ahead = pos.add(Ballistics.direction(held, 0).scale(1.5));
            if (!needClear || !sky.overhead(pos) && !sky.overhead(ahead)) enter(Phase.CLIMB, now);
            // 顶下平着飞出去（抬头会顶到台底）；慢了补一发
            else return new Steer(held, -3, hv < 0.55, phase, recommit);
        }
        // 没有落点（虚空里什么都记不得、看不到）：照航向平滑、不放烟花，宿主每 20 tick 再找一次（拉升只会越飞越高、抬头看不到下面）
        if (site == null && phase != Phase.CLEAR) return new Steer(held, 8, false, phase, recommit);
        if (phase == Phase.CLIMB) {
            if (needClear && clears < 3) {
                clears++;
                clear(now, pos, head, sky);
                if (phase == Phase.CLEAR) return new Steer(hold, -3, hv < 0.55, phase, recommit);
            }
            if (site != null && a + Math.max(0, vel.y()) * 6 >= above && a >= Math.min(1.5, above)) enter(Phase.CRUISE, now);
            else {
                // 这一次兜底钻过遮挡、还比落点低：航向不变（回头就又钻回台子底下）；没钻过（小平台边上被打下去）落点在转弯半径外才朝它偏，近了照航向直着拉升出去、上去以后再转回来
                boolean underCover = wasCovered && a < 1;
                // 转弯半径按不推烟花算、至少 12 格：烟花推着时半径只有一两格，落点就在脚下时一边拉升一边朝它转就是绕着它的螺旋（离线推演 43 tick 1.7 圈）
                double yaw = site != null && !underCover && d > Math.max(12, EXTEND * turnRadius(hv, 0)) ? steer(head, b, CRUISE_TURN) : held;
                return new Steer(yaw, -30, true, phase, recommit);
            }
        }
        if (phase == Phase.GO_AROUND) {
            if (Math.hypot(pos.x() - legX, pos.z() - legZ) >= legLen) { enter(Phase.CRUISE, now); recommit = true; }
            else {
                boolean low = site != null && a < above - 1;
                return new Steer(held, low ? -20 : a > above + 2 ? 10 : 3, low && hv < 0.8, phase, recommit);
            }
        }
        // 塞不塞得下转弯同样按不推烟花的半径（推着时转得过来，但那是贴着落点的小圈）
        double off = Math.abs(Angles.wrap(b - head)), r = turnRadius(hv, 0);
        // 进场前要对准 GATE_OFF 才算够得着；进场后离得近方位变得快，偏到 90° 以内都照推演
        double[] win = off <= (phase == Phase.APPROACH ? 90 : GATE_OFF) ? window(hv, vel.y(), a, boost, d + 8) : null;
        boolean reach = win != null && win[0] - 1 <= d && d <= win[1] + 0.5;
        if (phase == Phase.CRUISE && a < 0.3 && !reach) {
            enter(Phase.CLIMB, now);
            hold = head;
            return new Steer(head, -30, true, phase, recommit);
        }
        if (phase == Phase.CRUISE && reach) enter(Phase.APPROACH, now);
        if (phase == Phase.APPROACH) {
            // 飞过头：不回头追，直飞复飞（小台子外面就是虚空，不能顺着往前落）
            if (off > 90 && d > 1.5 && !fallback) {
                observeGoAround(now,"passed_site",d,a,off,win,hv,vel.y(),boost);
                goAround(now, pos, head, hv);
                return new Steer(head, levelPitch(), false, phase, recommit);
            }
            if (off > 90 || win == null) {
                // 就在落点边上、或者已经贴着那一层：顺着落（fallback 里飞过头也是这里：不回头，照航向最陡地安全滑下去，碰到能站的就落）；
                // 推演够不着又不高：照当前航向拉升，高了再回来
                if (a >= -0.3 && (off > 90 || d <= 1.5)) return new Steer(head, fallback ? steepest(hv, vel.y(), a, boost) : 0, false, phase, recommit);
                if (a >= -0.3 && (d <= 4 || a < 0.5) || a >= above) return new Steer(steer(head, b, APPROACH_TURN), 5, false, phase, recommit);
                // 已经落到那一层下面（撞了台边、没落上）：从下面落不上去，照当前航向拉升，fallback 里也一样
                enter(Phase.CLIMB, now);
                hold = head;
                return new Steer(head, -30, true, phase, recommit);
            }
            if (d < win[0] - 1.5 && a >= 1.5 && !fallback) {
                observeGoAround(now,"inside_glide_window",d,a,off,win,hv,vel.y(),boost);
                goAround(now, pos, head, hv);
                return new Steer(head, levelPitch(), false, phase, recommit);
            }
            // 瞄落点中心再过去 0.2 格：身体前沿比脚先到格子的近边（半宽 0.3），瞄在中心之前，脚还没高过那一层就撞上格子侧面（推演里撞侧面再拉升绕一圈）
            return new Steer(steer(head, b, APPROACH_TURN), pitchFor(hv, vel.y(), a, boost, d + 0.2), false, phase, recommit);
        }
        // CRUISE：转弯塞不下先直飞（不在转弯半径里追点）；太高太近也先直飞着往下落
        double yaw = off > 60 && d < EXTEND * r ? head : steer(head, b, CRUISE_TURN);
        if (win != null && d < win[0] - 1) return new Steer(head, fallback ? steepest(hv, vel.y(), a, boost) : 0, false, phase, recommit);
        double pitch = a > above + 1.5 ? dive : a < above - 2 ? -climb : levelPitch();
        boolean rocket = a < above - 2 && hv < 0.7 && (win == null || d > 2 * win[1]);
        return new Steer(yaw, pitch, rocket, phase, recommit);
    }

    /**
     * 冻住以后：前面下面是虚空（宿主扫，VOID_LOOK tick 一次）、还有烟花时开始回头，朝落点转过去、低于落点 + ABOVE 就按 CLIMB 的 −30° 放烟花拉升（近了有限制，见下），否则平飞，
     * 推演够得着就照进场挑俯仰、不放烟花。回头只有一次：对准以后又飞过头、对准之前转满 HOME_TURN、超过 HOME_MAX、没进场就烟花用完，都结束回头、照冻住滑（不再回）。
     * 返回 null = 照冻住
     */
    private Steer home(long now, Vec3 pos, Vec3 vel, Vec3 site, int boost, Sky sky, double hv, double head, Steer s) {
        if (home == 2 || site == null) return null;
        if (home == 0) {
            if (now - voidLookAt < VOID_LOOK) return null;
            voidLookAt = now;
            if (sky.fireworks() <= 0 || !sky.voidAhead(pos, head)) return null;
            home = 1; homeAt = now; homeTurn0 = turned;
        }
        double dx = site.x() - pos.x(), dz = site.z() - pos.z(), d = Math.hypot(dx, dz), a = pos.y() - site.y(), b = Ballistics.yawTo(dx, dz);
        double off = Math.abs(Angles.wrap(b - head));
        if (off <= GATE_OFF) homeAligned = true;
        double[] win = off <= (homeApproach ? 90 : GATE_OFF) ? window(hv, vel.y(), a, boost, d + 8) : null;
        if (win != null && win[0] - 1 <= d && d <= win[1] + 0.5) homeApproach = true;
        if (homeAligned && off > 90 && d > 1.5 || !homeAligned && Math.abs(turned - homeTurn0) > HOME_TURN || now - homeAt > HOME_MAX
                || !homeApproach && sky.fireworks() <= 0) {
            home = 2;
            return null;
        }
        if (homeApproach) {
            if (win != null) return new Steer(steer(head, b, APPROACH_TURN), pitchFor(hv, vel.y(), a, boost, d + 0.2), false, s.phase(), s.recommit());
            // 进场里推演够不着了：贴着那一层、就在边上就顺着落；否则是又低了，接着带烟花拉升回去
            if (a >= -0.3 && d <= 1.5) return new Steer(head, 0, false, s.phase(), s.recommit());
            homeApproach = false;
        }
        boolean low = a < ABOVE;
        // 一发烟花推完能飞 30–40 格：落点在 ROCKET_CLEAR 以内时推着烟花转回去，进场时还推着，推演里只剩一个俯仰落得上，冲过 5 × 5 的台子
        // （离线推演第一版：120 次 53 次没落上）。所以还没对准、低、又近、落点在身后：先照航向带烟花拉升（往外飞），升够了再转；
        // 落点已经在前半边就不往外拉（那是朝着它推），平滑转过去等进窗口；近了只为低于那一层放烟花
        boolean climbOut = !homeAligned && low && d < ROCKET_CLEAR && off > 90;
        // 转弯塞不下（落点在 EXTEND × 不推烟花的转弯半径以内、又偏出 60° 以上）：照航向直飞出去，够远了再转（就在跟前转是绕着它的小圈）
        double yaw = climbOut || off > 60 && d < EXTEND * turnRadius(hv, 0) ? head : steer(head, b, CRUISE_TURN);
        if (!climbOut && win != null && d <= 2 * win[1]) {
            // 对准了、近了：已经低于那一层才拉升；太高太近照航向最陡地滑（飞过头就结束回头）；其余平滑等落点进窗口
            if (a < 0.3) return new Steer(yaw, -30, true, s.phase(), s.recommit());
            if (d < win[0] - 1) return new Steer(head, steepest(hv, vel.y(), a, boost), false, s.phase(), s.recommit());
            return new Steer(yaw, 3, false, s.phase(), s.recommit());
        }
        boolean rocket = low && (climbOut || d >= ROCKET_CLEAR || a < 0.3);
        return new Steer(yaw, rocket ? -30 : 0, rocket, s.phase(), s.recommit());
    }

    /** 进 CLEAR：扇面里定一次出去的方向；一个方向都没有就是四周都盖着，记 roofed、留在 CLIMB 里贴着顶下飞 */
    private void clear(long now, Vec3 pos, double prefer, NetPilot.Sky sky) {
        double exit = sky.exit(pos, prefer);
        if (Double.isNaN(exit)) { roofed = true; return; }
        wasCovered = true;
        enter(Phase.CLEAR, now);
        hold = exit;
    }

    /** The tower replay renews this observation for one server tick; detached fixtures retain no callbacks. */
    public record GoAroundObservation(long tick, Phase from, long phaseAge, String reason, double distance,
                                      double height, double headingError, double windowMin, double windowMax,
                                      double horizontalSpeed, double verticalSpeed, int boost) {}
    private long observeThrough = Long.MIN_VALUE;
    private GoAroundObservation observation;

    public void observeGoAroundThrough(long tick) { observeThrough = tick; }

    public GoAroundObservation takeGoAround(long now) {
        GoAroundObservation out = observation;
        if (out == null) return null;
        observation = null;
        return out.tick() == now ? out : null;
    }

    private void observeGoAround(long now, String reason, double distance, double height, double headingError,
                                 double[] window, double horizontalSpeed, double verticalSpeed, int boost) {
        if (now <= observeThrough) observation = new GoAroundObservation(now,phase,now-phaseAt,reason,distance,height,
                headingError,window == null ? Double.NaN : window[0],window == null ? Double.NaN : window[1],
                horizontalSpeed,verticalSpeed,boost);
    }

    private void goAround(long now, Vec3 pos, double head, double hv) {
        goArounds++;
        enter(Phase.GO_AROUND, now);
        hold = head;
        legX = pos.x(); legZ = pos.z();
        legLen = Math.max(12, EXTEND * turnRadius(hv, 0));
    }

    private void enter(Phase p, long now) {
        phase = p;
        phaseAt = now;
    }

    /**
     * 按速度方向转向：看的方向比速度方向偏 90° 时速度方向每 tick 约转 6°（原版每 tick 向看的方向混 10%）；
     * 烟花推着时速度每 tick 向「看的方向 × 1.5」混一半，几 tick 就转过来
     */
    static double turnRadius(double hv, int boost) {
        return boost > 0 ? Math.max(1.5, hv / 0.45) : Math.max(2.5, hv / 0.105);
    }

    private static double steer(double head, double want, double limit) {
        return head + Math.max(-limit, Math.min(limit, Angles.wrap(want - head)));
    }

    /**
     * 沿航线一直保持这个俯仰滑下去，落到落点那一层时水平走了多远（NaN = HORIZON 内没落到、落地竖直速度太大，或已经比 far 远）。
     * 推演用原版的滑翔一步和还在推的烟花（boost tick）
     */
    static double touchdown(double hv, double vy, double above, double pitch, int boost, double far) {
        // 已经在那一层之下：从上面落不到
        double[] r = touch(hv, vy, above, pitch, boost, far);
        return r == null ? Double.NaN : r[0];
    }

    /** 同 touchdown，另给着地要几 tick：{水平距离, tick}；落不到为 null */
    private static double[] touch(double hv, double vy, double above, double pitch, int boost, double far) {
        if (above < 0) return null;
        double[] v = {0, vy, hv};
        double x = 0, y = above;
        Vec3 look = Ballistics.direction(0, pitch);
        for (int t = 0; t < HORIZON; t++) {
            Ballistics.glideStep(v, look);
            if (y + v[1] <= 0) {
                if (v[1] < TOUCH_VY) return null;
                double f = v[1] < 0 ? y / -v[1] : 0;
                return new double[]{x + v[2] * f, t + f};
            }
            x += v[2];
            y += v[1];
            if (x > far) return null;
            // THRUST1228
            Ballistics.carryFirework(v, look, t + 1, boost);
        }
        return null;
    }

    /** 各俯仰推演的着地距离的最近 / 最远；一个都落不到为 null */
    static double[] window(double hv, double vy, double above, int boost, double far) {
        double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
        for (double p : PITCHES) {
            double x = touchdown(hv, vy, above, p, boost, far);
            if (Double.isNaN(x)) continue;
            lo = Math.min(lo, x);
            hi = Math.max(hi, x);
        }
        return lo > hi ? null : new double[]{lo, hi};
    }

    /** 着地最近的那个俯仰（落地竖直速度够慢的里面最陡的）；一个都落不到时 12°（下降角最大的稳态之一） */
    static double steepest(double hv, double vy, double above, int boost) {
        // 已经贴着或低于那一层（或者根本没有落点）：没有「往下落到它」这回事，照没烟花时的滑翔俯仰
        if (!(above > 0.3)) return 8;
        double best = 12, near = Double.POSITIVE_INFINITY;
        for (double p : PITCHES) {
            double x = touchdown(hv, vy, Math.max(0, above), p, boost, HORIZON * 3);
            if (!Double.isNaN(x) && x < near) { near = x; best = p; }
        }
        return best;
    }

    /**
     * 进场俯仰：着地离 want AIM_TOL 格以内的俯仰里挑着地最快的（抬头 −25° 也能对上距离，但那是慢慢飘过去，ac_net_deck_walk 里一次飘了 80 tick）；
     * 一个都不在里面时挑离 want 最近的。AIM_TOL 不能放宽：起飞点多半是台边那一格，从台里往外进场时落远 1 格就是虚空（放到 1 格的那一遍 AC-END-19 档 0 掉了 3 回合；只挑最近的那版和 0.4 各一遍为 0；只这几遍，没有逐回合核原因）
     */
    static double pitchFor(double hv, double vy, double above, int boost, double want) {
        double best = 0, err = Double.POSITIVE_INFINITY, fast = Double.NaN, ticks = Double.POSITIVE_INFINITY;
        for (double p : PITCHES) {
            double[] r = touch(hv, vy, above, p, boost, want + 8);
            if (r == null) continue;
            double e = Math.abs(r[0] - want);
            if (e < err) { err = e; best = p; }
            if (e <= AIM_TOL && r[1] < ticks) { ticks = r[1]; fast = p; }
        }
        return Double.isNaN(fast) ? best : fast;
    }
}
